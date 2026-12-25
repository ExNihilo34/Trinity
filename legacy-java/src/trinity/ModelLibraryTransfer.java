package trinity;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** One user-initiated operation. Model bytes are never executed and never replace an existing file. */
final class ModelLibraryTransfer {
    enum Phase { RESTORING, DOWNLOADING, VERIFYING }
    interface Progress {
        void update(Phase phase, long bytes);
    }
    interface Source {
        void copy(ModelLibrary.Entry entry, long offset, OutputStream target) throws IOException;
    }
    /** Only these messages and fixed UI strings can be shown to users. */
    static class Failure extends IOException {
        Failure(String message) { super(message); }
    }
    static final class InvalidFile extends Failure {
        InvalidFile(String message) { super(message); }
    }
    static final long RESERVE = 256L << 20;
    static final String LOCK = ".trinity-models.lock";
    private enum State { ACTIVE, PAUSED, CANCELLED, PUBLISHING }
    private final AtomicReference<State> state = new AtomicReference<>(State.ACTIVE);
    private volatile Process curl;
    private BasicFileAttributes verified;
    BasicFileAttributes verified() { return verified; }

    void cancel() { stop(State.CANCELLED); }
    void pause() { stop(State.PAUSED); }
    boolean paused() { return state.get() == State.PAUSED; }
    private void stop(State reason) {
        if (!state.compareAndSet(State.ACTIVE, reason)) return;
        Process process = curl;
        if (process != null) process.destroyForcibly();
    }
    private void check() {
        if (state.get() != State.ACTIVE || Thread.currentThread().isInterrupted()) throw new CancellationException();
    }
    // The atomic transition is the point at which a late cancel can no longer undo a move.
    void publish(Path source, Path destination, CopyOption... options) throws IOException {
        check();
        if (!state.compareAndSet(State.ACTIVE, State.PUBLISHING)) throw new CancellationException();
        try { Files.move(source, destination, options); }
        finally { state.set(State.ACTIVE); }
    }

    static long free(Path folder) throws IOException {
        Path path = folder.toAbsolutePath();
        while (path != null && !Files.exists(path, LinkOption.NOFOLLOW_LINKS)) path = path.getParent();
        if (path == null) throw new Failure("The model drive is unavailable.");
        return Files.getFileStore(path).getUsableSpace();
    }
    /** Serialize writers across Trinity versions sharing one model folder. Closing the channel releases the lock. */
    static FileChannel lock(Path folder) throws IOException {
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS))
            throw new Failure("Check the local model folder and its permissions.");
        Path file = folder.resolve(LOCK);
        FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS);
        boolean held = false;
        try {
            try { held = channel.tryLock() != null; }
            catch (OverlappingFileLockException busy) { /* Another window in this process. */ }
            if (!held) throw new Failure("Another model operation is in progress. Wait, then refresh.");
            return channel;
        } finally {
            if (!held) channel.close();
        }
    }

    /**
     * Keep two possible checkpoint names per pinned digest. Never reopen a pre-existing file for writing.
     * On resume, copy the saved prefix into a NEW sibling, flush it and retire the older copy. A crash
     * during that short copy leaves the longer of the two files available for the next attempt.
     */
    static final class Parts {
        final Path saved, next;
        final long offset, needed, peak;
        private final BasicFileAttributes stamp;
        Parts(Path folder, ModelLibrary.Entry entry) throws IOException {
            Path a = folder.resolve(".trinity-" + entry.hash + ".a.part");
            Path b = folder.resolve(".trinity-" + entry.hash + ".b.part");
            BasicFileAttributes first = inspect(a), second = inspect(b);
            long left = first == null ? 0 : first.size(), right = second == null ? 0 : second.size();
            saved = left >= right ? a : b;
            next = left >= right ? b : a;
            stamp = left >= right ? first : second;
            offset = Math.max(left, right);
            // Peak additional space is the larger of prefix replay and the remaining download.
            peak = offset >= entry.size ? 0 : Math.max(offset, entry.size - offset) + RESERVE;
            // A crash during replay may leave a redundant shorter copy. Account for its space.
            needed = Math.max(0, peak - Math.min(left, right));
        }
        private static BasicFileAttributes inspect(Path path) throws IOException {
            try {
                BasicFileAttributes attr = attributes(path);
                if (!attr.isRegularFile()) throw new Failure("Move the unexpected download entry out of the model folder.");
                return attr;
            } catch (NoSuchFileException missing) { return null; }
        }
        void requireUnchanged(Parts expected) throws Failure {
            if (expected != null && (offset != expected.offset || (offset > 0 &&
                    (!saved.equals(expected.saved) || !sameFile(stamp, expected.stamp)))))
                throw new Failure("The saved download changed. Review its progress and try again.");
        }
        void discard() throws IOException {
            Files.deleteIfExists(next);
            Files.deleteIfExists(saved);
        }
    }
    static void discard(Path folder, ModelLibrary.Entry entry, Parts expected) throws IOException {
        try (FileChannel ignored = lock(folder)) {
            Parts current = new Parts(folder, entry);
            current.requireUnchanged(expected);
            current.discard();
        }
    }

    Path install(Path folder, ModelLibrary.Entry entry, Progress progress) throws IOException {
        return installConfirmed(folder, entry, progress, null);
    }
    Path installConfirmed(Path folder, ModelLibrary.Entry entry, Progress progress, Parts expected) throws IOException {
        if (!ModelLibrary.ENTRIES.contains(entry)) throw new IllegalArgumentException("Unknown model.");
        return install(folder, entry, progress, expected, this::download);
    }
    Path install(Path folder, ModelLibrary.Entry entry, Progress progress, Source source) throws IOException {
        return install(folder, entry, progress, null, source);
    }
    Path install(Path folder, ModelLibrary.Entry entry, Progress progress, Parts expected, Source source) throws IOException {
        check();
        Files.createDirectories(folder);
        try (FileChannel ignored = lock(folder)) {
            Path target = folder.resolve(entry.file);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                verify(target, entry, progress);
                return target;
            }
            Parts parts = new Parts(folder, entry);
            // A "Finish" click must never silently become a network download.
            parts.requireUnchanged(expected);
            if (parts.offset > entry.size) throw new Failure("The saved download is too large. Discard it and try again.");
            check();
            Files.deleteIfExists(parts.next);
            if (parts.peak > 0 && free(folder) < parts.peak)
                throw new Failure("Free up space on the model drive, then try again.");
            Path candidate = parts.saved;
            try {
                if (parts.offset < entry.size) {
                    candidate = parts.next;
                    receive(parts, entry, source, progress);
                }
                check();
                verify(candidate, entry, progress);
                // Sibling move on the same drive with no replace option, even if a file appeared during verification.
                publish(candidate, target);
                return target;
            } catch (InvalidFile bad) {
                Files.deleteIfExists(candidate);
                throw new Failure("The downloaded data failed verification. Download a fresh copy.");
            } catch (IOException | CancellationException problem) {
                if (state.get() == State.CANCELLED) parts.discard();
                else if (Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS) && Files.size(candidate) == 0)
                    Files.deleteIfExists(candidate);
                check();
                throw problem;
            }
        }
    }
    private void receive(Parts parts, ModelLibrary.Entry entry, Source source, Progress progress) throws IOException {
        try (FileChannel sink = FileChannel.open(parts.next, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS)) {
            OutputStream stream = Channels.newOutputStream(sink);
            if (parts.offset > 0) {
                try (InputStream previous = Files.newInputStream(parts.saved, LinkOption.NOFOLLOW_LINKS)) {
                    BoundedOutput replay = new BoundedOutput(stream, 0, parts.offset, Phase.RESTORING, progress);
                    pump(previous, replay);
                    replay.complete();
                }
                sink.force(true);
            }
            check();
            Files.deleteIfExists(parts.saved);
            BoundedOutput bytes = new BoundedOutput(stream, parts.offset, entry.size, Phase.DOWNLOADING, progress);
            check();
            source.copy(entry, parts.offset, bytes);
            bytes.complete();
            sink.force(true);
        }
    }

    /** Enforce the byte count in Java even if a provider ignores curl's range or size constraints. */
    private final class BoundedOutput extends OutputStream {
        final OutputStream stream;
        final long limit;
        final Phase phase;
        final Progress progress;
        long position;
        BoundedOutput(OutputStream stream, long start, long limit, Phase phase, Progress progress) {
            this.stream = stream;
            this.position = start;
            this.limit = limit;
            this.phase = phase;
            this.progress = progress;
            progress.update(phase, start);
        }
        public void write(int value) throws IOException { write(new byte[]{(byte)value}, 0, 1); }
        public void write(byte[] data, int start, int count) throws IOException {
            check();
            if (count > limit - position) throw new InvalidFile("The transfer exceeded its expected size.");
            stream.write(data, start, count);
            position += count;
            progress.update(phase, position);
            check();
        }
        void complete() throws IOException {
            check();
            if (position != limit) throw new Failure("The transfer stopped early. Resume to continue.");
        }
    }
    private void pump(InputStream data, OutputStream target) throws IOException {
        byte[] bytes = new byte[128 * 1024];
        for (int n; (n = data.read(bytes)) != -1;) target.write(bytes, 0, n);
    }

    static List<String> arguments(Path executable, ModelLibrary.Entry entry, long offset) {
        List<String> args = new ArrayList<>(Arrays.asList(executable.toString(),
                "-q", "--fail", "--silent", "--location", "--proto", "=https", "--proto-redir", "=https",
                "--max-redirs", "6", "--connect-timeout", "30", "--speed-limit", "1024", "--speed-time", "90",
                "--max-time", "7200", "--max-filesize", Long.toString(entry.size)));
        if (offset > 0) Collections.addAll(args, "--continue-at", Long.toString(offset));
        args.add(entry.url());
        return args;
    }
    static void requireSuccess(int code, long offset) throws Failure {
        switch (code) {
            case 0: return;
            case 6: case 7: case 28:
                throw new Failure("Couldn’t reach the model host. Check your connection and try again.");
            case 22:
                throw new Failure("The model host declined the request. Check Source or try later.");
            case 35: case 60:
                throw new Failure("Couldn’t establish a secure connection. Check the system clock and network.");
            case 33:
                if (offset > 0) throw new Failure("Server cannot resume. Discard the saved portion to restart.");
                break;
        }
        throw new Failure("Download interrupted. Check your connection and try again.");
    }
    private void download(ModelLibrary.Entry entry, long offset, OutputStream target) throws IOException {
        String system = System.getenv("SystemRoot");
        if (system == null || !Files.isRegularFile(Paths.get(system, "System32", "curl.exe")))
            throw new Failure("Windows curl is required to download models.");
        Path executable = Paths.get(system, "System32", "curl.exe");
        ProcessBuilder command = new ProcessBuilder(arguments(executable, entry, offset));
        command.environment().keySet().removeIf(key -> !key.matches("(?i)SystemRoot|WINDIR|TEMP|TMP"));
        command.directory(executable.getParent().toFile());
        command.redirectError(new File("NUL"));
        check();
        Process process = command.start();
        curl = process;
        Thread onExit = new Thread(process::destroyForcibly, "Stop Trinity model transfer");
        try {
            Runtime.getRuntime().addShutdownHook(onExit);
            check();
            process.getOutputStream().close();
            try (InputStream data = process.getInputStream()) { pump(data, target); }
            check();
            if (!process.waitFor(10, TimeUnit.SECONDS)) throw new Failure("Download timed out. Check your connection.");
            requireSuccess(process.exitValue(), offset);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
            try { Runtime.getRuntime().removeShutdownHook(onExit); }
            catch (IllegalStateException closing) { /* JVM shutdown has already started. */ }
            curl = null;
            process.getInputStream().close();
            check();
        }
    }

    static BasicFileAttributes attributes(Path file) throws IOException {
        return Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }
    static boolean sameFile(BasicFileAttributes first, BasicFileAttributes second) {
        return first != null && second != null && first.isRegularFile() && second.isRegularFile() &&
                first.size() == second.size() && first.lastModifiedTime().equals(second.lastModifiedTime()) &&
                first.creationTime().equals(second.creationTime()) && Objects.equals(first.fileKey(), second.fileKey());
    }
    void verify(Path file, ModelLibrary.Entry entry, Progress progress) throws IOException {
        verified = null;
        check();
        BasicFileAttributes before = attributes(file);
        if (!before.isRegularFile() || before.size() != entry.size)
            throw new InvalidFile("Model size mismatch. Move the incomplete file aside before downloading again.");
        MessageDigest hash;
        try { hash = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException failure) { throw new Failure("SHA-256 is unavailable."); }
        byte[] bytes = new byte[1024 * 1024];
        long size = 0;
        progress.update(Phase.VERIFYING, 0);
        try (InputStream data = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            for (int n; (n = data.read(bytes)) != -1;) {
                check();
                size += n;
                if (size > entry.size) throw new InvalidFile("The model changed during verification.");
                hash.update(bytes, 0, n);
                progress.update(Phase.VERIFYING, size);
            }
        }
        check();
        StringBuilder actual = new StringBuilder();
        for (byte b : hash.digest()) actual.append(String.format(Locale.ROOT, "%02x", b & 255));
        if (!sameFile(before, attributes(file))) throw new Failure("The model changed during verification. Retry the check.");
        if (size != entry.size || !entry.hash.contentEquals(actual))
            throw new InvalidFile("Checksum mismatch. Move the damaged file aside before downloading again.");
        check();
        verified = before;
    }
}
