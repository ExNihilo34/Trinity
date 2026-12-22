package trinity;

import com.google.gson.*;
import java.awt.Desktop;
import java.awt.EventQueue;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

import static trinity.Util.*;

/** The native window communicates exclusively with its own loopback gateway. */
final class NativeClient implements AutoCloseable {
    private final String base;
    private final ExecutorService pool = Executors.newFixedThreadPool(4, task -> {
        Thread thread = new Thread(task, "Trinity desktop request");
        thread.setDaemon(true);
        return thread;
    });

    NativeClient(String base) {
        if (!base.matches("http://127\\.0\\.0\\.1:[1-9][0-9]{0,4}/") || URI.create(base).getPort()>65535)
            throw new IllegalArgumentException("Use Trinity's local server address.");
        this.base = base;
    }
    static String value(JsonObject record, String field) { return str(record, field, ""); }
    static String compact(String text, int max) {
        String one = text.substring(0, Math.min(text.length(), max + 30)).replaceAll("\\s+", " ").trim();
        if(one.length()<=max)return one;
        int end=Math.max(0,max-1);
        if(end>0 && Character.isHighSurrogate(one.charAt(end-1)))end--;
        return one.substring(0,end)+"…";
    }
    static boolean confidential(String s){
        return s.matches("(?is).*(?:\\bbearer\\s+\\S{8,}|(?:password|api[_ -]?key|token|secret)\\s*[:=]).*");
    }
    static String mediaId(JsonObject record) throws IOException {
        String id = value(record, "id");
        if (!id.matches("[a-f0-9]{32}")) throw new IOException();
        return id;
    }

    <T> void async(Callable<T> task, Consumer<T> success, Consumer<String> failure) {
        if (pool.isShutdown()) return;
        pool.execute(() -> {
            try {
                final T result = task.call();
                EventQueue.invokeLater(() -> { if (!pool.isShutdown()) success.accept(result); });
            } catch (Exception error) {
                String message;
                if (error instanceof Problem) message = error.getMessage();
                else if (error instanceof SocketTimeoutException) message = "Trinity took too long to respond. Refresh before trying again.";
                else if (error instanceof FileSystemException) message = "Check the file, available space and folder permissions.";
                else message = "Trinity could not complete that action. Check the local server and try again.";
                EventQueue.invokeLater(() -> { if (!pool.isShutdown()) failure.accept(message); });
            }
        });
    }

    void browser(Consumer<String> error){
        async(() -> {Desktop.getDesktop().browse(URI.create(base));return true;},ignored -> {},
                ignored -> error.accept("Open "+base+" in your browser."));
    }
    private HttpURLConnection connect(String path) throws IOException {
        if ((!path.matches("api/[A-Za-z0-9_/-]+") && !path.matches("api/projects/[0-9a-f]{32}\\.mnem"))
                || path.contains("//")) throw new IOException();
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(3000);
        c.setReadTimeout(120000);
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        if (path.startsWith("api/")) c.setRequestProperty("X-Trinity", "1");
        return c;
    }
    private static InputStream response(HttpURLConnection c) throws IOException {
        int status = c.getResponseCode();
        if (status / 100 == 2) return c.getInputStream();
        String reason = "";
        try (InputStream in = c.getErrorStream()) {
            if (in != null) {
                byte[] data = Request.bytes(in, 65536);
                reason = value(parse(new StringReader(new String(data, StandardCharsets.UTF_8))), "error");
            }
        } catch (IOException | RuntimeException ignored) { }
        if (reason.isEmpty() || confidential(reason))
            reason = "The local server could not process this request (HTTP " + status + ").";
        throw new Problem(status, compact(reason, 300));
    }
    private static JsonElement json(HttpURLConnection c) throws IOException {
        try (InputStream in = response(c);
             InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader);
        }
    }
    JsonElement get(String path) throws IOException {
        HttpURLConnection c = connect(path);
        try { return json(c); }
        finally { c.disconnect(); }
    }
    JsonObject post(String path, JsonObject data) throws IOException {
        return send("POST",path,data);
    }
    private JsonObject send(String method,String path,JsonObject data) throws IOException {
        byte[] bytes = GSON.toJson(data).getBytes(StandardCharsets.UTF_8);
        HttpURLConnection c = connect(path);
        try {
            c.setRequestMethod(method);
            c.setRequestProperty("Content-Type","application/json");
            c.setFixedLengthStreamingMode(bytes.length);
            c.setDoOutput(true);
            try (OutputStream out = c.getOutputStream()) { out.write(bytes); }
            return json(c).getAsJsonObject();
        } finally { c.disconnect(); }
    }
    static String fileType(Path file, boolean video) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (video && name.endsWith(".mp4")) return "video/mp4";
        if (video && name.endsWith(".webm")) return "video/webm";
        if (!video && name.endsWith(".webp")) return "image/webp";
        if (!video && name.endsWith(".png")) return "image/png";
        if (!video && (name.endsWith(".jpg") || name.endsWith(".jpeg"))) return "image/jpeg";
        throw new Problem(400, video ? "Choose a local MP4 or WebM video." : "Choose a local PNG, JPEG or WebP image.");
    }
    static void local(Path path) {
        String full = path.toAbsolutePath().normalize().toString();
        if (full.startsWith("\\\\") || full.startsWith("//") || Files.isSymbolicLink(path))
            throw new Problem(400, "Choose a file on this computer.");
    }
    static String audioType(Path path) {
        String name=path.getFileName().toString().toLowerCase(Locale.ROOT);
        if(name.endsWith(".wav"))return "audio/wav";
        if(name.endsWith(".mp3"))return "audio/mpeg";
        if(name.endsWith(".m4a"))return "audio/mp4";
        throw new Problem(400,"Choose an MP3, WAV or M4A file.");
    }
    String upload(Path file,boolean video) throws IOException {
        return upload(file,video,false);
    }
    String upload(Path file,boolean video,boolean restricted) throws IOException {
        return upload(file,fileType(file,video),false,restricted);
    }
    String uploadAudio(Path file)throws IOException {return upload(file,audioType(file));}
    String uploadExample(Path file)throws IOException{return upload(file,fileType(file,false),true);}
    private String upload(Path file,String type) throws IOException {return upload(file,type,false);}
    private String upload(Path file,String type,boolean example) throws IOException {
        return upload(file,type,example,false);
    }
    private String upload(Path file,String type,boolean example,boolean restricted) throws IOException {
        local(file);
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(file))
            throw new Problem(400,type.startsWith("audio/")?"The song is unavailable. Choose the soundtrack again.":
                    "The source is unavailable. Choose the image or video again.");
        long size=Files.size(file);
        boolean video=type.startsWith("video/");
        if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || size < 1 || size > ((video?1024L:128L)<<20))
            throw new Problem(413,video?"Choose a non-empty video up to 1 GiB.":"Choose a non-empty file up to 128 MiB.");
        HttpURLConnection c = connect("api/uploads");
        try {
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type",type);
            if(example)c.setRequestProperty("X-Trinity-Example","1");
            if(restricted)c.setRequestProperty("X-Trinity-Local-Only","1");
            c.setFixedLengthStreamingMode(size);
            c.setDoOutput(true);
            try (OutputStream out = c.getOutputStream()) { Files.copy(file, out); }
            JsonObject uploaded=json(c).getAsJsonObject();
            if(restricted && !bool(uploaded,"private_source",false))
                throw new Problem(409,"Trinity could not confirm private handling. Reopen Studio and try again.");
            return mediaId(uploaded);
        } finally { c.disconnect(); }
    }

    /** Derive the path from the checked job id. Never follow a filename or URL from a job. */
    private HttpURLConnection result(String id, int index) throws IOException {
        if (!id.matches("[0-9a-f]{32}") || index<0 || index>7) throw new IOException();
        return connect("api/results/"+id+"/"+index);
    }
    BufferedImage preview(String id, int index) throws IOException {
        HttpURLConnection c = result(id,index);
        try (InputStream in = response(c);
             MemoryCacheImageInputStream data = new MemoryCacheImageInputStream(in)) {
            if (c.getContentLengthLong() > (64L<<20)) throw new Problem(413,"This picture is too large to preview. Use Save as.");
            Iterator<ImageReader> readers = ImageIO.getImageReaders(data);
            if (!readers.hasNext()) throw new Problem(415,"This image cannot be previewed. Use Save as.");
            ImageReader reader = readers.next();
            try {
                reader.setInput(data,true,true);
                long pixels=(long)reader.getWidth(0)*reader.getHeight(0);
                Runtime runtime=Runtime.getRuntime();
                long available=runtime.maxMemory()-runtime.totalMemory()+runtime.freeMemory();
                if (pixels>25000000 || pixels*8+Math.max(0,c.getContentLengthLong())+(48L<<20)>available)
                    throw new Problem(413,"This picture is too large to preview. Use Save as.");
                return reader.read(0);
            } finally { reader.dispose(); }
        } finally { c.disconnect(); }
    }

    private Path download(String id, int index, boolean video, boolean project, Path folder) throws IOException {
        if(project && (video || index!=0 || !id.matches("[0-9a-f]{32}")))throw new IOException();
        Path temp = Files.createTempFile(folder,"Trinity-",project?".mnem":video ? ".mp4" : ".png");
        boolean done = false;
        try {
            HttpURLConnection c = project?connect("api/projects/"+id+".mnem"):result(id,index);
            try (InputStream in = response(c); OutputStream out = Files.newOutputStream(temp)) {
                if(project && !"application/octet-stream".equalsIgnoreCase(c.getContentType()))
                    throw new Problem(415,"Trinity did not return a Mnemosyne project.");
                byte[] buffer = new byte[65536];
                long n = 0;
                for (int count; (count=in.read(buffer))!=-1;) {
                    n+=count;
                    if (n>((project?48L:video?1024L:256L)<<20)) throw new Problem(413,"The output exceeds the file size limit.");
                    out.write(buffer,0,count);
                }
                if (n<12 || (c.getContentLengthLong()>=0 && n!=c.getContentLengthLong()))
                    throw new Problem(502, "The download was incomplete. Try saving again.");
            } finally { c.disconnect(); }
            try (DataInputStream in = new DataInputStream(Files.newInputStream(temp))) {
                if(project){
                    byte[] expected="{\"format\":\"mnemosyne-project\",\"version\":1,".getBytes(StandardCharsets.UTF_8);
                    byte[] actual=new byte[expected.length];in.readFully(actual);
                    if(!Arrays.equals(actual,expected))throw new Problem(415,"Unrecognized Mnemosyne project.");
                }else{
                    long head = in.readLong();
                    if (video ? (int)head!=0x66747970 : head!=0x89504e470d0a1a0aL)
                        throw new Problem(415,"The output format does not match this file.");
                }
            }
            done = true;
            return temp;
        } finally { if (!done) Files.deleteIfExists(temp); }
    }
    Path save(String id, int index, boolean video, Path file, boolean replace) throws IOException {
        return save(id,index,video,false,file,replace);
    }
    Path save(String id, int index, boolean video, boolean project, Path file, boolean replace) throws IOException {
        local(file);
        if (!file.toString().toLowerCase(Locale.ROOT).endsWith(project?".mnem":video ? ".mp4" : ".png"))
            throw new Problem(400,"Choose a matching file extension.");
        Path temp = download(id,index,video,project,file.toAbsolutePath().getParent());
        try {
            if (replace) return Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);
            return Files.move(temp,file);
        } finally { Files.deleteIfExists(temp); }
    }
    void play(String id, int index) throws IOException {
        Path file = download(id,index,true,false,Paths.get(System.getProperty("java.io.tmpdir")));
        file.toFile().deleteOnExit();
        try { Desktop.getDesktop().open(file.toFile()); }
        catch (Exception e) { throw new Problem(500,"No video player opened. Save the MP4 and choose a player."); }
    }
    void openRenders(Path data) throws IOException {
        Path root=data.toAbsolutePath().normalize();
        Path renders=root.resolve("output");
        local(root);local(renders);
        if(!Files.isDirectory(renders,LinkOption.NOFOLLOW_LINKS)
                || !renders.toRealPath().equals(root.toRealPath().resolve("output")))
            throw new Problem(400,"Open output inside the Trinity data folder.");
        try{Desktop.getDesktop().open(renders.toFile());}
        catch(Exception e){throw new Problem(500,"Open output inside the Trinity data folder.");}
    }
    @Override public void close() { pool.shutdownNow(); }
}
