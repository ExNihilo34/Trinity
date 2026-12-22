package trinity;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import trinity.ModelLibraryTransfer.*;
import static trinity.ModelLibraryTest.*;

/** Synthetic transfer sources only. No calls to curl or real model folders. */
public final class ModelLibraryResumeTest {
    private static final ModelLibrary.Entry SAMPLE = new ModelLibrary.Entry("Sample", "", "test/sample",
            "1234567890123456789012345678901234567890", "sample.safetensors", 3,
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", "");
    private static final Source NEVER = (entry, offset, sink) -> {
        throw new AssertionError("Unexpected network attempt");
    };
    private final Path folder, target;
    ModelLibraryResumeTest(Path folder) {
        this.folder = folder;
        this.target = folder.resolve(SAMPLE.file);
    }
    private Parts parts() throws IOException { return new Parts(folder, SAMPLE); }
    private void installed() throws Exception {
        check(Arrays.equals(ABC, Files.readAllBytes(target)));
        noPart(folder);
        Files.delete(target);
    }
    private void resumeAfterInterruption() throws Exception {
        // Interruptions include a clean early EOF and a transport exception.
        fails(() -> new ModelLibraryTransfer().install(folder, SAMPLE, QUIET,
                (e, offset, sink) -> sink.write(ABC, 0, 1)), Failure.class);
        Parts first = parts();
        check(first.offset == 1 && first.needed == 2 + ModelLibraryTransfer.RESERVE);
        ModelLibraryTransfer wait = new ModelLibraryTransfer();
        fails(() -> wait.install(folder, SAMPLE, (phase, bytes) -> {
            if (phase == Phase.RESTORING) wait.pause();
        }, NEVER), CancellationException.class);
        check(wait.paused() && parts().offset == 1);
        fails(() -> new ModelLibraryTransfer().install(folder, SAMPLE, QUIET, (e, offset, sink) -> {
            check(offset == 1);
            sink.write(ABC, 1, 1);
            throw new IOException("Simulated broken connection");
        }), IOException.class);
        Parts second = parts();
        check(second.offset == 2 && Arrays.equals(Files.readAllBytes(second.saved), Arrays.copyOf(ABC, 2)));
        fails(() -> ModelLibraryTransfer.discard(folder, SAMPLE, first), Failure.class);
        // A crash during prefix replay leaves two copies. Resume from the longer one.
        Files.write(second.next, new byte[]{9});
        check(parts().needed == second.needed - 1);
        List<String> track = new ArrayList<>();
        new ModelLibraryTransfer().install(folder, SAMPLE, (phase, n) -> track.add(phase + " " + n),
                second, (e, offset, sink) -> {
                    check(offset == 2);
                    sink.write(ABC[2]);
                });
        check(track.equals(Arrays.asList("RESTORING 0", "RESTORING 2", "DOWNLOADING 2",
                "DOWNLOADING 3", "VERIFYING 0", "VERIFYING 3")));
        installed();
    }
    private void finishOffline() throws Exception {
        ModelLibraryTransfer interrupted = new ModelLibraryTransfer();
        fails(() -> interrupted.install(folder, SAMPLE, (phase, n) -> {
            if (phase == Phase.VERIFYING) interrupted.pause();
        }, (e, offset, sink) -> sink.write(ABC)), CancellationException.class);
        Parts full = parts();
        check(full.offset == 3 && full.needed == 0 && !Files.exists(target));
        new ModelLibraryTransfer().install(folder, SAMPLE, QUIET, full, NEVER);
        installed();
        // Stale Finish after another window cleaned up must not start a fresh transfer.
        fails(() -> new ModelLibraryTransfer().install(folder, SAMPLE, QUIET, full, NEVER), Failure.class);
        noPart(folder);
        check(!Files.exists(target));
    }
    private void rejectCorruption() throws Exception {
        Files.write(parts().saved, new byte[]{0});
        fails(() -> new ModelLibraryTransfer().install(folder, SAMPLE, QUIET,
                (e, offset, sink) -> sink.write(ABC, 1, 2)), Failure.class);
        noPart(folder);
        check(!Files.exists(target));
        Files.write(parts().saved, new byte[]{ABC[0]});
        // A source that ignores the byte range must not overrun the declared size.
        fails(() -> new ModelLibraryTransfer().install(folder, SAMPLE, QUIET,
                (e, offset, sink) -> sink.write(ABC)), Failure.class);
        noPart(folder);
        check(!Files.exists(target));
        Files.write(parts().saved, new byte[4]);
        fails(() -> new ModelLibraryTransfer().install(folder, SAMPLE, QUIET, NEVER), Failure.class);
        ModelLibraryTransfer.discard(folder, SAMPLE, parts());
        noPart(folder);
        Path unexpected = parts().saved;
        Files.createDirectory(unexpected);
        fails(() -> new ModelLibraryTransfer().install(folder, SAMPLE, QUIET, NEVER), Failure.class);
        check(Files.isDirectory(unexpected));
        Files.delete(unexpected);
    }
    private void concurrentWriters() throws Exception {
        CountDownLatch received = new CountDownLatch(1), resume = new CountDownLatch(1);
        ModelLibraryTransfer first = new ModelLibraryTransfer();
        FutureTask<Path> job = new FutureTask<>(() -> first.install(folder, SAMPLE, QUIET, (e, offset, sink) -> {
            sink.write(ABC[0]);
            received.countDown();
            try { check(resume.await(5, TimeUnit.SECONDS)); }
            catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
            sink.write(ABC, 1, 2);
        }));
        Thread worker = new Thread(job, "Synthetic transfer");
        worker.start();
        try {
            check(received.await(5, TimeUnit.SECONDS));
            fails(() -> new ModelLibraryTransfer().install(folder, SAMPLE, QUIET, NEVER), Failure.class);
            fails(() -> ModelLibraryTransfer.discard(folder, SAMPLE, parts()), Failure.class);
            first.pause();
        } finally { resume.countDown(); }
        try { job.get(5, TimeUnit.SECONDS); throw new AssertionError("Expected pause"); }
        catch (ExecutionException stopped) { check(stopped.getCause() instanceof CancellationException); }
        check(parts().offset == 1);
        ModelLibraryTransfer cancel = new ModelLibraryTransfer();
        fails(() -> cancel.install(folder, SAMPLE, (phase, n) -> {
            if (phase == Phase.DOWNLOADING && n > 1) cancel.cancel();
        }, (e, offset, sink) -> sink.write(ABC[1])), CancellationException.class);
        noPart(folder);
        check(!Files.exists(target));
    }
    private void fileRaces() throws Exception {
        fails(() -> new ModelLibraryTransfer().install(folder, SAMPLE, (phase, n) -> {
            if (phase == Phase.VERIFYING && n == 0) {
                try { Files.write(target, new byte[]{99}, StandardOpenOption.CREATE_NEW); }
                catch (IOException error) { throw new AssertionError(error); }
            }
        }, (e, offset, sink) -> sink.write(ABC)), FileAlreadyExistsException.class);
        check(Arrays.equals(Files.readAllBytes(target), new byte[]{99}));
        ModelLibraryTransfer.discard(folder, SAMPLE, parts());
        check(Arrays.equals(Files.readAllBytes(target), new byte[]{99}));
        Files.delete(target);
        Path preference = folder.resolve(ModelLibrary.CHOICE);
        Path next = Files.write(folder.resolve(".next.txt"), new byte[]{42});
        ModelLibraryTransfer cancelled = new ModelLibraryTransfer();
        cancelled.cancel();
        fails(() -> cancelled.publish(next, preference, StandardCopyOption.REPLACE_EXISTING), CancellationException.class);
        check(Files.exists(next) && !Files.exists(preference));
        Files.delete(next);
    }
    private void cancellationAndLocalChecks() throws Exception {
        ModelLibraryTransfer pause = new ModelLibraryTransfer();
        pause.pause();
        fails(() -> pause.install(folder, SAMPLE, QUIET, NEVER), CancellationException.class);
        noPart(folder);
        Files.write(target, ABC);
        ModelLibraryTransfer verify = new ModelLibraryTransfer();
        verify.verify(target, SAMPLE, QUIET);
        check(verify.verified() != null);
        fails(() -> verify.verify(target, SAMPLE, (phase, n) -> {
            if (n == 0) {
                try { Files.write(target, new byte[]{1}); }
                catch (IOException error) { throw new AssertionError(error); }
            }
        }), Failure.class);
        check(verify.verified() == null);
        Files.write(target, ABC);
        fails(() -> verify.verify(target, SAMPLE, (phase, n) -> {
            if (n == SAMPLE.size) verify.cancel();
        }), CancellationException.class);
        check(verify.verified() == null && Arrays.equals(Files.readAllBytes(target), ABC));
        Files.delete(target);
    }
    private void command() throws Exception {
        Path fake = folder.resolve("curl.exe");
        ModelLibrary.Entry model = ModelLibrary.ENTRIES.get(0);
        List<String> args = ModelLibraryTransfer.arguments(fake, model, 987654321L);
        check(args.get(1).equals("-q") && args.contains("--fail") && args.contains("--silent"));
        check(args.get(args.indexOf("--continue-at") + 1).equals("987654321"));
        check(args.get(args.indexOf("--proto") + 1).equals("=https"));
        check(args.get(args.indexOf("--proto-redir") + 1).equals("=https"));
        check(args.get(args.size() - 1).equals(model.url()));
        check(!ModelLibraryTransfer.arguments(fake, model, 0).contains("--continue-at"));
        ModelLibraryTransfer.requireSuccess(0, 0);
        for (int code : new int[]{6, 7, 22, 28, 33, 35, 60, 99})
            fails(() -> ModelLibraryTransfer.requireSuccess(code, 1), Failure.class);
    }
    public static void main(String[] args) throws Exception {
        Path folder = Files.createTempDirectory("trinity-resume-");
        ModelLibraryResumeTest test = new ModelLibraryResumeTest(folder);
        try {
            test.command();
            test.resumeAfterInterruption();
            test.finishOffline();
            test.rejectCorruption();
            test.concurrentWriters();
            test.fileRaces();
            test.cancellationAndLocalChecks();
        } finally {
            Files.deleteIfExists(folder.resolve(ModelLibraryTransfer.LOCK));
            Files.deleteIfExists(folder);
        }
        System.out.println("Resume, offline finish, pause, cancellation, range limits, corruption and writer races passed.");
    }
}
