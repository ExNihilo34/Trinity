package trinity;

import java.awt.Component;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import javax.swing.SwingUtilities;

/** Only fixed, single-file SD 1.5 checkpoints are eligible for the local renderer. */
final class ModelLibrary {
    static final String CHOICE = "trinity-selection.txt";
    private static final String RAIL = "https://huggingface.co/spaces/CompVis/stable-diffusion-license";
    static final class Entry {
        final String name, description, repo, revision, file, hash, license;
        final long size;
        Entry(String name, String description, String repo, String revision, String file,
              long size, String hash, String license) {
            if (!repo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+") || !revision.matches("[0-9a-f]{40}") ||
                    !file.matches("[A-Za-z0-9_-]+[.]safetensors") || !hash.matches("[0-9a-f]{64}") ||
                    size < 1 || size > 3_000_000_000L) throw new IllegalArgumentException();
            this.name = name;
            this.description = description;
            this.repo = repo;
            this.revision = revision;
            this.file = file;
            this.size = size;
            this.hash = hash;
            this.license = license;
        }
        String source() { return "https://huggingface.co/" + repo + "/blob/" + revision + "/" + file; }
        String url() { return source().replace("/blob/", "/resolve/"); }
        String terms() { return license.equals(RAIL) ? "OpenRAIL-M" : "Creator terms"; }
    }
    static final List<Entry> ENTRIES = Collections.unmodifiableList(Arrays.asList(
        new Entry("Stable Diffusion 1.5", "General purpose · Default model",
            "Comfy-Org/stable-diffusion-1.5", "88ab1c3fe1ac966875589a4539aecafcdd3ede59",
            "v1-5-pruned-emaonly-fp16.safetensors", 2132696762L,
            "e9476a13728cd75d8279f6ec8bad753a66a1957ca375a1464dc63b37db6e3916", RAIL),
        new Entry("DreamShaper 8", "Illustrations, fantasy and concept art",
            "Lykon/DreamShaper", "228d79cb20811466f5c5710aa91f05dabd0b8a14",
            "DreamShaper_8_pruned.safetensors", 2132625894L,
            "879db523c30d3b9017143d56705015e15a2cb5628762c11d086fed9538abd7fd",
            "https://civitai.com/models/4384/dreamshaper"),
        new Entry("Interior Design SuperM v2", "Rooms, furnishings and interiors",
            "Comfy-Org/stable-diffusion-1.5", "9cfd069101959ca3828bf9c04a4419870832b74f",
            "interiordesignsuperm_v2.safetensors", 2132625644L,
            "febd4483167b22ba467689dcc6289e63a6ebf484425be2c0a6e1b1f6ebbd7adf", RAIL)
    ));

    private static Entry find(String name) {
        for (Entry entry : ENTRIES) if (entry.file.equals(name)) return entry;
        return null;
    }
    static String sha256(Path file) {
        Entry entry = find(file.getFileName().toString());
        return entry == null ? null : entry.hash;
    }
    static long expectedSize(Path file) {
        Entry entry = find(file.getFileName().toString());
        return entry == null ? -1L : entry.size;
    }
    static Path selected(Path base) {
        Path choice = base.resolveSibling(CHOICE);
        try {
            if (!Files.isRegularFile(choice, LinkOption.NOFOLLOW_LINKS)) return base;
            try (InputStream input = Files.newInputStream(choice, LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = new byte[129];
                int count = 0;
                while (count < bytes.length) {
                    int read = input.read(bytes, count, bytes.length - count);
                    if (read < 0) break;
                    count += read;
                }
                if (count < bytes.length) {
                    Entry entry = find(new String(bytes, 0, count, StandardCharsets.US_ASCII).trim());
                    // Keep the user's explicit choice even when its file needs to be reinstalled.
                    if (entry != null) return base.resolveSibling(entry.file);
                }
            }
        } catch (IOException ignored) { /* Keep the default if the preference is unreadable. */ }
        return base;
    }
    static void select(Path folder, Entry entry, ModelLibraryTransfer transfer,
                       ModelLibraryTransfer.Progress progress) throws IOException {
        if (!ENTRIES.contains(entry)) throw new IllegalArgumentException();
        // Selection is strictly local, even if the file disappears while the dialog is open.
        try (FileChannel ignored = ModelLibraryTransfer.lock(folder)) {
            Path model = folder.resolve(entry.file);
            transfer.verify(model, entry, progress);
            Path temp = Files.createTempFile(folder, ".selection-", ".tmp");
            try {
                Files.write(temp, entry.file.getBytes(StandardCharsets.US_ASCII), StandardOpenOption.WRITE,
                        LinkOption.NOFOLLOW_LINKS);
                if (!ModelLibraryTransfer.sameFile(transfer.verified(), ModelLibraryTransfer.attributes(model)))
                    throw new ModelLibraryTransfer.Failure("The model changed. Refresh and select it again.");
                transfer.publish(temp, folder.resolve(CHOICE), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temp); }
        }
    }

    /** An inexpensive scan. Size is only a hint. Use and Verify always read and hash the whole file. */
    static final class Inventory {
        final Entry selected;
        final long free;
        final boolean engine, folderExists;
        final List<Item> items = new ArrayList<>();

        Inventory(Path folder) throws IOException {
            selected = find(ModelLibrary.selected(folder.resolve(ENTRIES.get(0).file)).getFileName().toString());
            folderExists = Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS);
            if (!folderExists && Files.exists(folder, LinkOption.NOFOLLOW_LINKS))
                throw new ModelLibraryTransfer.Failure("Check the model folder and its permissions.");
            free = ModelLibraryTransfer.free(folder);
            Path engineFolder = folder.resolveSibling("engine");
            engine = Files.isRegularFile(engineFolder.resolve("sd-cli.exe"), LinkOption.NOFOLLOW_LINKS)
                    && Files.isRegularFile(engineFolder.resolve("ggml-vulkan.dll"), LinkOption.NOFOLLOW_LINKS)
                    && Files.isRegularFile(engineFolder.resolve("stable-diffusion.dll"), LinkOption.NOFOLLOW_LINKS);
            for (Entry entry : ENTRIES) items.add(new Item(folder, entry));
        }
    }

    static final class Item {
        final Entry entry;
        final BasicFileAttributes file;
        final ModelLibraryTransfer.Parts partial;
        final String issue;

        Item(Path folder, Entry entry) {
            this.entry = entry;
            BasicFileAttributes existing = null;
            ModelLibraryTransfer.Parts saved = null;
            String problem = null;
            try {
                try { existing = ModelLibraryTransfer.attributes(folder.resolve(entry.file)); }
                catch (NoSuchFileException absent) { /* No installed file. */ }
                if (existing != null && !existing.isRegularFile()) problem = "Unexpected file type";
                else if (existing != null && existing.size() != entry.size) problem = "Wrong file size";
                else if (existing == null) {
                    saved = new ModelLibraryTransfer.Parts(folder, entry);
                    if (saved.offset > entry.size) problem = "Discard oversized download";
                }
            } catch (IOException failure) { problem = "Check folder permissions"; }
            file = existing;
            partial = saved;
            issue = problem;
        }
    }
    static void open(Component parent, Runnable refresh) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> open(parent, refresh));
            return;
        }
        ModelLibraryWindow.open(parent, refresh);
    }
    private ModelLibrary() {}
}
