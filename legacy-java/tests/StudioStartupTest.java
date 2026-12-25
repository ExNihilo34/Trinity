package trinity;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

public final class StudioStartupTest {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("trinity-startup-");
        try {
            ByteArrayOutputStream log = new ByteArrayOutputStream();
            if (!StudioDoctor.check(dir, new PrintStream(log))) throw new AssertionError(log.toString());
            if (log.toString().contains(dir.toString()) || Files.exists(dir.resolve("scratch")))
                throw new AssertionError("Diagnostic must leave the profile untouched");
            if (StudioDoctor.available(dir.resolve("missing.exe").toString())) throw new AssertionError();
            try (Trinity app = new Trinity(dir, 0)) {
                app.start();
                try (Trinity duplicate = new Trinity(dir, 0)) {
                    throw new AssertionError("Duplicate profile accepted");
                } catch (Problem busy) {
                    if (busy.code != 409) throw busy;
                }
            }
            try (Trinity retry = new Trinity(dir, 0)) { retry.start(); }
            System.out.println("Read-only diagnostics, profile lock and reopen passed.");
        } finally {
            try (java.util.stream.Stream<Path> files = Files.walk(dir)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toArray(Path[]::new))
                    Files.deleteIfExists(file);
            }
        }
    }
}
