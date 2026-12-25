package trinity;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;

/** Offline by default. --live adds DreamShaper to an existing model folder without selecting it. */
public final class ModelLibraryTest {
    static final ModelLibraryTransfer.Progress QUIET = (checking, bytes) -> {};
    static final byte[] ABC = "abc".getBytes(StandardCharsets.US_ASCII);
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    interface Action { void run() throws Exception; }
    static void fails(Action action, Class<?> expected) throws Exception {
        try { action.run(); throw new AssertionError("Expected " + expected.getSimpleName()); }
        catch (Exception failure) { if (!expected.isInstance(failure)) throw failure; }
    }
    static void noPart(Path folder) throws Exception {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.part")) {
            check(!files.iterator().hasNext());
        }
    }
    // Check the real verified bytes without ever writing the live preference.
    static void testSelection(Path model, ModelLibrary.Entry entry) throws Exception {
        Path scratch = Files.createTempDirectory(model.getParent().getParent(), "model-choice-test-");
        Path link = scratch.resolve(entry.file);
        Path preference = scratch.resolve(ModelLibrary.CHOICE);
        Path fallback = scratch.resolve(ModelLibrary.ENTRIES.get(0).file);
        try {
            Files.createLink(link, model);
            check(ModelLibrary.selected(fallback).equals(fallback));
            Files.write(preference, ABC);
            ModelLibrary.select(scratch, entry, new ModelLibraryTransfer(), QUIET);
            check(ModelLibrary.selected(fallback).equals(link));
            ModelLibraryTransfer stop = new ModelLibraryTransfer();
            stop.cancel();
            fails(() -> ModelLibrary.select(scratch, entry, stop, QUIET), CancellationException.class);
            check(ModelLibrary.selected(fallback).equals(link));
            Files.delete(link);
            check(ModelLibrary.selected(fallback).equals(link));
        } finally {
            Files.deleteIfExists(link);
            Files.deleteIfExists(preference);
            Files.deleteIfExists(scratch.resolve(ModelLibraryTransfer.LOCK));
            Files.deleteIfExists(scratch);
        }
    }
    static void test(Path folder) throws Exception {
        Set<String> names = new HashSet<>();
        for (ModelLibrary.Entry item : ModelLibrary.ENTRIES) {
            check(names.add(item.file));
            check(item.url().startsWith("https://huggingface.co/") && item.url().contains("/resolve/" + item.revision));
            check(item.hash.equals(ModelLibrary.sha256(folder.resolve(item.file))));
            check(item.size == ModelLibrary.expectedSize(folder.resolve(item.file)));
            check(item.license.startsWith("https://") && item.size > 2_000_000_000L);
        }
        check(names.size() >= 3);
        check(ModelLibrary.sha256(folder.resolve("custom.safetensors")) == null);
        check(ModelLibrary.expectedSize(folder.resolve("custom.safetensors")) == -1);
        ModelLibrary.Entry entry = new ModelLibrary.Entry("Sample", "", "test/sample",
                "1234567890123456789012345678901234567890", "sample.safetensors", 3,
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", "");
        Path base = folder.resolve(ModelLibrary.ENTRIES.get(0).file);
        Path target = folder.resolve(entry.file);
        check(ModelLibrary.selected(base).equals(base));
        Path choice = folder.resolve(ModelLibrary.CHOICE);
        Files.write(choice, "../outside.safetensors".getBytes(StandardCharsets.US_ASCII));
        check(ModelLibrary.selected(base).equals(base));
        ModelLibrary.Entry alternate = ModelLibrary.ENTRIES.get(1);
        Path file = folder.resolve(alternate.file);
        Files.write(choice, Arrays.copyOf(alternate.file.getBytes(StandardCharsets.US_ASCII), 129));
        check(ModelLibrary.selected(base).equals(base));
        Files.write(choice, alternate.file.getBytes(StandardCharsets.US_ASCII));
        check(ModelLibrary.selected(base).equals(file));
        Files.write(file, ABC);
        check(ModelLibrary.selected(base).equals(file));
        fails(() -> ModelLibrary.select(folder, alternate, new ModelLibraryTransfer(), QUIET), IOException.class);
        fails(() -> ModelLibrary.select(folder, entry, new ModelLibraryTransfer(), QUIET), IllegalArgumentException.class);
        Files.delete(file);
        Files.delete(choice);
        fails(() -> ModelLibrary.select(folder, alternate, new ModelLibraryTransfer(), QUIET), IOException.class);
        check(!Files.exists(choice));
        ModelLibraryTransfer worker = new ModelLibraryTransfer();
        fails(() -> worker.install(folder, entry, QUIET, (e,n,out) -> out.write(new byte[4])), IOException.class);
        fails(() -> worker.install(folder, entry, QUIET, (e,n,out) -> out.write(new byte[3])), IOException.class);
        check(!Files.exists(target));
        noPart(folder);
        ModelLibraryTransfer stop = new ModelLibraryTransfer();
        fails(() -> stop.install(folder, entry, (phase,n) -> {
            if (phase == ModelLibraryTransfer.Phase.VERIFYING) stop.cancel();
        }, (e,n,out) -> out.write(ABC)), CancellationException.class);
        noPart(folder);
        check(!Files.exists(target));
        ModelLibraryTransfer.Source local = (e,offset,out) -> out.write(ABC);
        List<Long> points = new ArrayList<>();
        check(worker.install(folder, entry, (checking,n) -> points.add(n), local).equals(target));
        check(points.equals(Arrays.asList(0L, 3L, 0L, 3L)));
        check(ModelLibraryTransfer.sameFile(worker.verified(), ModelLibraryTransfer.attributes(target)));
        noPart(folder);
        worker.install(folder, entry, QUIET, (temp,e,p) -> { throw new AssertionError(); });
        Files.write(target, new byte[3]);
        fails(() -> worker.install(folder, entry, QUIET, local), IOException.class);
        check(Arrays.equals(Files.readAllBytes(target), new byte[3]));
        Files.delete(target);
    }
    public static void main(String[] args) throws Exception {
        Path folder = Files.createTempDirectory("trinity-models-");
        try { test(folder); } finally {
            Files.deleteIfExists(folder.resolve(ModelLibraryTransfer.LOCK));
            Files.deleteIfExists(folder);
        }
        System.out.println("Catalog, transfer limits, progress, cancellation, verification and safe installation passed.");
        if (args.length == 2 && "--live".equals(args[0])) {
            Path models = Paths.get(args[1]).toAbsolutePath().normalize();
            if (!Files.isDirectory(models) || !models.getFileName().toString().equals("models"))
                throw new IllegalArgumentException("Expected a model directory.");
            Path base = models.resolve(ModelLibrary.ENTRIES.get(0).file);
            Path previous = ModelLibrary.selected(base);
            ModelLibrary.Entry item = ModelLibrary.ENTRIES.get(1);
            int[] percent = {-1};
            Path result = new ModelLibraryTransfer().install(models, item, (phase, bytes) -> {
                int bucket = (int)(bytes * 10 / item.size);
                if (bucket != percent[0]) {
                    System.out.println(phase + " " + bucket * 10 + "%");
                    percent[0] = bucket;
                }
            });
            check(Files.size(result) == item.size && previous.equals(ModelLibrary.selected(base)));
            testSelection(result, item);
            check(previous.equals(ModelLibrary.selected(base)));
            System.out.println(item.name + " installed and verified. Selection unchanged.");
        }
    }
}
