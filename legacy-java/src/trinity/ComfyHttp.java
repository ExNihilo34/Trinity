package trinity;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static java.nio.charset.StandardCharsets.*;
import static trinity.Util.*;

/**
 * Fixed-host ComfyUI transport. No proxy, cookies, automatic retries, redirects
 * or credentials. Closing the socket also interrupts stalled Java 8 writes.
 */
final class ComfyHttp implements AutoCloseable {
    static final int UPLOAD_LIMIT = 128 << 20, DOWNLOAD_LIMIT = 256 << 20;
    private final int port;
    private final AtomicBoolean cancel;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "ComfyUI request deadline");
        thread.setDaemon(true);
        return thread;
    });

    ComfyHttp(AtomicBoolean cancel) {
        this.cancel = cancel;
        String configured = System.getProperty("trinity.comfyPort", "8188");
        if (!configured.matches("[1-9][0-9]{0,4}") || Integer.parseInt(configured) > 65535)
            throw new Problem(400, "Choose a ComfyUI port from 1 to 65535.");
        port = Integer.parseInt(configured);
    }

    void check() {
        if (cancel.get() || Thread.currentThread().isInterrupted()) throw stopped();
    }
    private static Problem stopped() { return new Problem(409, "Media generation stopped."); }
    private static Problem invalid() { return new Problem(502, "Unexpected or incomplete reply from local ComfyUI."); }

    JsonObject api(String path, JsonObject data, int seconds) {
        byte[] json = data == null ? new byte[0] : GSON.toJson(data).getBytes(UTF_8);
        return request(path, "application/json", json, null, new byte[0], null, seconds);
    }

    void upload(Path file, String name, String mime) {
        String boundary = "Trinity" + UUID.randomUUID().toString().replace("-", "");
        String first = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"image\"; filename=\"" + name
                + "\"\r\nContent-Type: " + mime + "\r\n\r\n";
        byte[] last = ("\r\n--" + boundary + "--\r\n").getBytes(US_ASCII);
        JsonObject reply = request("/upload/image", "multipart/form-data; boundary=" + boundary,
                first.getBytes(US_ASCII), file, last, null, 90);
        if (!"input".equals(str(reply,"type","")) || !"".equals(str(reply,"subfolder",null)) || !name.equals(str(reply,"name","")))
            throw new Problem(502, "ComfyUI did not confirm the source file. Try uploading it again.");
    }

    void download(String name, String folder, Path file) throws IOException {
        String path = "/view?filename=" + URLEncoder.encode(name, "UTF-8")
                + "&subfolder=" + URLEncoder.encode(folder, "UTF-8") + "&type=output";
        request(path, "", new byte[0], null, new byte[0], file, 90);
    }

    private JsonObject request(String path, String type, byte[] first, Path upload, byte[] last,
                               Path output, int seconds) {
        boolean posting = first.length > 0;
        boolean stopping = path.endsWith("/cancel");
        if (!stopping) check();
        try (Socket socket = new Socket(Proxy.NO_PROXY)) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
            ScheduledFuture<?> timeout = timer.scheduleWithFixedDelay(() -> {
                if (System.nanoTime() >= deadline || (!stopping && cancel.get())) {
                    try { socket.close(); } catch (IOException ignored) { }
                }
            }, 100, 100, TimeUnit.MILLISECONDS);
            try {
                socket.connect(new InetSocketAddress("127.0.0.1", port), 900);
                socket.setSoTimeout(seconds * 1000);
                long size = upload == null ? 0 : Files.size(upload);
                if (upload != null && (size < 32 || size > UPLOAD_LIMIT)) throw new Problem(413, "Use a source file up to 128 MiB.");
                String header = (posting ? "POST " : "GET ") + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port
                        + "\r\nConnection: close\r\nAccept-Encoding: identity\r\n";
                if (posting) header += "Content-Type: " + type + "\r\nContent-Length: " + (first.length + size + last.length) + "\r\n";
                OutputStream out = socket.getOutputStream();
                out.write((header + "\r\n").getBytes(US_ASCII));
                out.write(first);
                if (upload != null) {
                    try (InputStream src = Files.newInputStream(upload, LinkOption.NOFOLLOW_LINKS)) {
                        if (copy(src, out, size) != size) throw new Problem(400, "Source file changed during upload.");
                    }
                }
                out.write(last);
                out.flush();
                Body body = new Body(socket.getInputStream(), output == null ? 32 << 20 : DOWNLOAD_LIMIT);
                if (output != null) {
                    if (!(body.type.equals("image/png") || body.type.equals("video/mp4")
                            || body.type.equals("application/octet-stream"))) throw invalid();
                    try (OutputStream target = Files.newOutputStream(output, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                        if (copy(body,target,DOWNLOAD_LIMIT) < 32) throw invalid();
                    }
                    return null;
                }
                if (!body.type.equals("application/json")) throw invalid();
                return json(path, body);
            } finally { timeout.cancel(false); }
        } catch (IOException e) {
            if (!stopping) check();
            if (path.equals("/prompt"))
                throw new Problem(503, "ComfyUI did not confirm submission. Check its queue before trying again.");
            throw new Problem(503, "Cannot reach ComfyUI on 127.0.0.1:" + port + ". Check that it is running locally.");
        } catch (IllegalStateException | JsonParseException | NumberFormatException e) {
            throw invalid();
        }
    }

    private long copy(InputStream in, OutputStream out, long limit) throws IOException {
        byte[] buf = new byte[65536];
        long size = 0;
        for (int n; (n = in.read(buf)) != -1;) {
            check();
            size += n;
            if (size > limit) throw new Problem(413, "Media file is too large.");
            out.write(buf, 0, n);
        }
        return size;
    }

    /** Discard unrelated node descriptions, source filenames, prompts, system arguments and logs. */
    private static JsonObject json(String path, InputStream body) throws IOException {
        Reader text = new InputStreamReader(body, UTF_8.newDecoder());
        if (!(path.equals("/object_info") || path.equals("/system_stats") || path.startsWith("/history/")))
            return parse(text);
        JsonReader reader = new JsonReader(text);
        reader.setStrictness(Strictness.STRICT);
        JsonObject result = obj();
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            if (result.has(name)) throw invalid();
            if (path.equals("/system_stats") && name.equals("system")) {
                result.add(name, select(reader, "ram_free"));
            } else if (path.equals("/system_stats") && name.equals("devices")) {
                JsonArray devices = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) {
                    if (devices.isEmpty()) devices.add(select(reader, "type|vram_free"));
                    else reader.skipValue();
                }
                reader.endArray();
                result.add(name, devices);
            } else if (path.equals("/object_info") && name.matches("CheckpointLoaderSimple|CLIPLoader|VAELoader|UNETLoader|SaveVideo")) {
                result.add(name, select(reader,"python_module|api_node|input"));
            } else if (path.equals("/object_info") && name.matches("CLIPTextEncode|EmptyLatentImage|KSampler|VAEDecode|SaveImage|LoadImage|ImageScale|VAEEncode|CreateVideo|LoadVideo|Video Slice|GetVideoComponents|ImageFromBatch|Wan22ImageToVideoLatent|ModelSamplingSD3")) {
                result.add(name, select(reader,"python_module|api_node"));
            } else if (path.equals("/history/" + name)) {
                result.add(name, select(reader,"status|outputs"));
            } else reader.skipValue();
        }
        reader.endObject();
        if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid();
        return result;
    }

    private static JsonObject select(JsonReader reader, String pattern) throws IOException {
        JsonObject kept = obj();
        reader.beginObject();
        while (reader.hasNext()) {
            String field = reader.nextName();
            if (kept.has(field)) throw invalid();
            if (field.equals("status") && field.matches(pattern)) kept.add(field, select(reader, "status_str|completed"));
            else if (field.matches(pattern)) kept.add(field, JsonParser.parseReader(reader));
            else reader.skipValue();
        }
        reader.endObject();
        return kept;
    }

    /** HTTP/1.1 responses with an explicit byte count or chunked framing. */
    private static final class Body extends FilterInputStream {
        private boolean chunks, first = true;
        private long left = -1, allowance;
        private String type = "";
        Body(InputStream raw, int limit) throws IOException {
            super(new BufferedInputStream(raw));
            allowance = limit;
            String status = line();
            if (!status.matches("HTTP/1\\.[01] [0-9]{3}( .*)?")) throw invalid();
            int code = Integer.parseInt(status.substring(9, 12));
            if (code != 200) throw new Problem(502, "ComfyUI returned HTTP " + code + ". Check its version, model files and supported nodes.");
            for (int count = 0; ; count++) {
                String header = line();
                if (header.isEmpty()) break;
                int pos = header.indexOf(':');
                if (count > 64 || pos < 1) throw invalid();
                String value = header.substring(pos + 1).trim();
                switch (header.substring(0,pos).toLowerCase(Locale.ROOT)) {
                    case "content-type":
                        if (!type.isEmpty()) throw invalid();
                        type = value.split(";",2)[0].toLowerCase(Locale.ROOT).trim();
                        break;
                    case "content-length":
                        if (left != -1 || !value.matches("[0-9]{1,10}")) throw invalid();
                        left = Long.parseLong(value);
                        break;
                    case "transfer-encoding":
                        if (chunks || !value.equalsIgnoreCase("chunked")) throw invalid();
                        chunks = true;
                        break;
                    case "content-encoding":
                        if (!value.equalsIgnoreCase("identity")) throw invalid();
                        break;
                }
            }
            if (chunks == (left >= 0) || left > limit) throw invalid();
            if (chunks) left = 0;
        }
        String line() throws IOException {
            StringBuilder text = new StringBuilder();
            for (int c; (c = in.read()) != -1;) {
                if (c == '\n') return text.toString().trim();
                if (text.length() >= 8192) throw invalid();
                text.append((char)c);
            }
            throw new EOFException();
        }
        @Override public int read(byte[] buffer, int offset, int count) throws IOException {
            if (count == 0) return 0;
            if (chunks && left == 0) {
                if (!first && !line().isEmpty()) throw invalid();
                first = false;
                String value = line().split(";",2)[0].trim();
                if (!value.matches("[0-9a-fA-F]{1,10}")) throw invalid();
                left = Long.parseLong(value, 16);
                if (left > allowance) throw invalid();
                if (left == 0) chunks = false;
            }
            if (left == 0) return -1;
            int n = in.read(buffer, offset, (int)Math.min(left,count));
            if (n < 0) throw new EOFException();
            left -= n;
            allowance -= n;
            return n;
        }
        @Override public int read() throws IOException {
            byte[] single = new byte[1];
            return read(single,0,1) < 0 ? -1 : single[0] & 255;
        }
        @Override public int available() { return 0; }
    }
    @Override public void close() { timer.shutdownNow(); }
}
