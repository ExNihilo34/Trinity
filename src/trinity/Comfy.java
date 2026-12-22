package trinity;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static trinity.Util.*;

/** Direct, local ComfyUI renderer. A render owns one prompt. It never interrupts the whole server. */
final class Comfy {
    private Comfy() { }
    static JsonObject defaults(String mode) { return ComfyWorkflow.defaults(mode); }

    private static Long mb(JsonObject data, String key) {
        try {
            JsonElement value = data.get(key);
            if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                long bytes = value.getAsBigDecimal().longValueExact();
                if (bytes >= 0) return bytes >> 20;
            }
        } catch (ArithmeticException | NumberFormatException ignored) { }
        return null;
    }

    private static JsonObject stats(ComfyHttp http) {
        JsonObject data = http.api("/system_stats", null, 4);
        if (!data.has("system") || !data.get("system").isJsonObject() || !data.has("devices") || !data.get("devices").isJsonArray())
            throw new Problem(502, "The local service does not provide ComfyUI system information.");
        JsonArray devices = data.getAsJsonArray("devices");
        JsonObject device = devices.isEmpty() ? obj() : devices.get(0).getAsJsonObject();
        String hardware;
        switch (str(device,"type","").toLowerCase(Locale.ROOT)) {
            case "cuda": hardware = "CUDA"; break;
            case "mps": hardware = "Apple Metal"; break;
            case "cpu": hardware = "CPU"; break;
            case "xpu": hardware = "XPU"; break;
            default: hardware = null;
        }
        return obj("online",true,"device",hardware,"detail","Local ComfyUI is ready.",
                "ram_free_mb",mb(data.getAsJsonObject("system"),"ram_free"),"vram_free_mb",mb(device,"vram_free"));
    }

    static JsonObject health() {
        try (ComfyHttp http = new ComfyHttp(new AtomicBoolean())) {
            JsonObject engine = stats(http);
            JsonObject info = http.api("/object_info", null, 12);
            List<String> choices = ComfyWorkflow.checkpoints(info);
            engine.add("checkpoints", GSON.toJsonTree(choices));
            return obj("engine",engine,"workflows",ComfyWorkflow.catalog(info, choices));
        } catch (Problem e) {
            return obj("engine",obj("online",false,"detail",e.getMessage(),"device",null,"ram_free_mb",null,
                    "vram_free_mb",null,"checkpoints",new JsonArray()),"workflows",ComfyWorkflow.catalog(null, Collections.emptyList()));
        }
    }

    private static String extension(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot);
    }

    private static void inspect(Path file, String ext, boolean source) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) < 32 ||
                Files.size(file) > (source ? ComfyHttp.UPLOAD_LIMIT : ComfyHttp.DOWNLOAD_LIMIT))
            throw new Problem(413,"Check the file size. Sources allow 128 MiB and results allow 256 MiB.");
        byte[] prefix = new byte[12];
        try (DataInputStream in = new DataInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS))) {
            in.readFully(prefix);
        }
        String head = new String(prefix, ISO_8859_1);
        boolean ok = ext.equals(".png") && head.startsWith("\u0089PNG\r\n\032\n")
                || ext.matches("\\.jpe?g") && head.startsWith("\u00ff\u00d8\u00ff")
                || ext.equals(".mp4") && head.startsWith("ftyp",4)
                && head.substring(8).matches("isom|iso[2456]|mp4[12]|avc1|M4V |MSNV|dash|cmfc");
        if (!ok) throw new Problem(source ? 415 : 502, "The file does not match the requested media format.");
    }

    private static JsonObject result(JsonObject entry, String sink, String ext) {
        JsonElement outputs = entry.get("outputs");
        JsonElement saved = outputs != null && outputs.isJsonObject() ? outputs.getAsJsonObject().get(sink) : null;
        if (saved != null && saved.isJsonObject()) {
            for (String field : new String[]{"images","videos","gifs"}) {
                JsonElement files = saved.getAsJsonObject().get(field);
                if (files == null || !files.isJsonArray()) continue;
                for (JsonElement file : files.getAsJsonArray()) {
                    if (!file.isJsonObject()) continue;
                    JsonObject item = file.getAsJsonObject();
                    String name = str(item,"filename","");
                    if (!"output".equals(str(item,"type","")) || !name.toLowerCase(Locale.ROOT).endsWith(ext)) continue;
                    String folder = str(item,"subfolder","");
                    if (name.contains("..") || !name.matches("[a-zA-Z0-9_-][a-zA-Z0-9_ .()-]{1,199}")
                            || folder.contains("..") || folder.length() > 256 ||
                            (!folder.isEmpty() && !folder.matches("[a-zA-Z0-9_-]+(?:/[a-zA-Z0-9_-]+)*")))
                        throw new Problem(502,"ComfyUI returned an unsafe output path.");
                    return item;
                }
            }
        }
        throw new Problem(502, "ComfyUI returned no saved " + ext + " file. Check the output node.");
    }

    private static void stop(ComfyHttp http, String job) {
        try { http.api("/api/jobs/" + job + "/cancel", obj(), 3); }
        catch (Problem unsupported) { /* Older versions may continue working. Never use /interrupt. */ }
    }

    static void render(JsonObject spec, Path input, Path output, AtomicBoolean cancel, Consumer<String> progress) throws Exception {
        render(spec,input,output,cancel,progress,System.nanoTime()+TimeUnit.HOURS.toNanos(1));
    }

    static void render(JsonObject spec,Path input,Path output,AtomicBoolean cancel,Consumer<String> progress,long deadline) throws Exception {
        String mode = str(spec,"mode","");
        boolean video = mode.endsWith("-video");
        String ext = video ? ".mp4" : ".png";
        String mime = "", upload = null;
        try (ComfyHttp http = new ComfyHttp(cancel)) {
            http.check();
            if (input != null) {
                String kind = extension(input);
                if (!(mode.equals("video-to-video") ? kind.equals(".mp4") : kind.matches("\\.(png|jpe?g)")))
                    throw new Problem(415,"Choose a PNG or JPEG still, or an MP4 for video restyling.");
                inspect(input,kind,true);
                mime = kind.equals(".mp4") ? "video/mp4" : kind.equals(".png") ? "image/png" : "image/jpeg";
                upload = "trinity_" + UUID.randomUUID().toString().replace("-","") + kind;
            }
            if (!ext.equals(extension(output)) || (Files.exists(output, LinkOption.NOFOLLOW_LINKS) &&
                    (!Files.isRegularFile(output, LinkOption.NOFOLLOW_LINKS) || Files.size(output) != 0)))
                throw new Problem(409, "Choose a new output file with the correct extension.");
            progress.accept("Checking local ComfyUI models and memory.");
            JsonObject engine = stats(http);
            if (num(engine,"ram_free_mb",Integer.MAX_VALUE) < (video ? 4096 : 1024))
                throw new Problem(409, "Free some system memory before rendering.");
            Path parent = output.toAbsolutePath().getParent();
            if ((Files.getFileStore(parent).getUsableSpace() >> 20) < (video ? 1024 : 512))
                throw new Problem(507,"Free some disk space on the media drive before rendering.");
            JsonObject graph = ComfyWorkflow.build(spec, upload, http.api("/object_info", null, 12));
            // Read the resolved checkpoint from our validated graph, including automatic selection.
            if(!video)for(JsonElement value:graph.asMap().values()){
                JsonObject node=value.getAsJsonObject();
                if("CheckpointLoaderSimple".equals(str(node,"class_type",""))){
                    spec.addProperty("resolvedCheckpoint",str(node.getAsJsonObject("inputs"),"ckpt_name",""));
                    break;
                }
            }
            if (input != null) {
                progress.accept("Sending the source to local ComfyUI.");
                http.upload(input, upload, mime);
            }
            progress.accept("Submitting the local workflow.");
            String job = str(http.api("/prompt", obj("prompt",graph), 60),"prompt_id","");
            if (!job.matches("[A-Za-z0-9_-]{1,96}"))
                throw new Problem(502, "ComfyUI did not confirm a job ID. Check its queue before trying again.");
            JsonObject item;
            try {
                progress.accept("Waiting for the local ComfyUI queue and render.");
                while (true) {
                    http.check();
                    if (System.nanoTime() >= deadline) {
                        stop(http, job);
                        throw new Problem(504, "The one-hour render limit was reached. Check the ComfyUI queue.");
                    }
                    JsonObject history = http.api("/history/" + job, null, 10);
                    if (history.has(job)) {
                        JsonObject entry = history.getAsJsonObject(job);
                        JsonObject status = entry.has("status") ? entry.getAsJsonObject("status") : obj();
                        if (str(status,"status_str","").matches("error|failed|interrupted"))
                            throw new Problem(502,"ComfyUI stopped this render. Check model compatibility and free memory.");
                        if (bool(status,"completed", true)) {
                            item = result(entry, Integer.toString(graph.size()), ext);
                            break;
                        }
                    }
                    for (int k = 0; k < 12; k++) { http.check(); Thread.sleep(100); }
                }
            } catch (InterruptedException interrupted) {
                stop(http, job);
                Thread.currentThread().interrupt();
                throw new Problem(409,"Media generation stopped.");
            } catch (Problem failure) {
                if (cancel.get() || Thread.currentThread().isInterrupted()) stop(http, job);
                throw failure;
            }
            http.check();
            progress.accept("Saving the local result.");
            Path part = Files.createTempFile(parent, ".comfy-", ".part");
            try {
                http.download(str(item,"filename",""),str(item,"subfolder",""),part);
                inspect(part, ext, false);
                http.check();
                Files.move(part,output,StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(part); }
        } catch (IOException e) {
            throw new Problem(500,"Could not read the source or save the result. Check local permissions and free space.");
        }
    }
}
