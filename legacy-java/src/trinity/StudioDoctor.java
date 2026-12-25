package trinity;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Read-only preflight. It never binds a port, contacts a helper or prints private paths. */
final class StudioDoctor {
    private StudioDoctor() {}

    static boolean check(Path data, PrintStream out) {
        boolean ok = true;
        for (String page : new String[]{"index.html", "app.js", "style.css"}) {
            if (StudioDoctor.class.getResource("/web/" + page) == null) {
                out.println("Missing browser asset " + page);
                ok = false;
            }
        }
        for (String executable : new String[]{Video.ffmpeg(), Video.ffprobe()}) {
            boolean found = available(executable);
            out.println(Paths.get(executable).getFileName() + (found ? " ready" : " missing or unresponsive. Restore the bin folder."));
            ok &= found;
        }
        try {
            if (!Files.isDirectory(data) || !data.toFile().canWrite()) throw new IOException();
            long free = Files.getFileStore(data).getUsableSpace();
            out.printf(Locale.ROOT, "Working drive has %.1f GiB free.%n", free / 1073741824.0);
            if (free < (512L << 20)) {
                out.println("Allow at least 512 MiB of space before generating.");
                ok = false;
            }
        } catch (IOException ex) {
            out.println("Choose an existing writable folder for Trinity.");
            ok = false;
        }
        boolean installed = Diffusion.health().getAsJsonObject("engine").get("online").getAsBoolean();
        out.println(installed ? "Local AI found. The checkpoint is verified on first use."
                : "Local AI is optional. Open Models or run Install Local AI.");
        out.println(ok ? "Studio checks passed." : "Review the items above before starting Trinity.");
        return ok;
    }

    static boolean available(String command) {
        Process tool = null;
        try {
            tool = new ProcessBuilder(command, "-version").redirectErrorStream(true)
                    .redirectOutput(new java.io.File(java.io.File.separatorChar == '\\' ? "NUL" : "/dev/null")).start();
            return tool.waitFor(8, TimeUnit.SECONDS) && tool.exitValue() == 0;
        } catch (IOException ex) {
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (tool != null && tool.isAlive()) tool.destroyForcibly();
        }
    }
}
