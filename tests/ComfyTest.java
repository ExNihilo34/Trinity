package trinity;

import com.google.gson.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static java.nio.charset.StandardCharsets.*;
import static trinity.Util.*;

/** Self-contained protocol fixture. No live ComfyUI, model files or personal source media. */
public final class ComfyTest {
    private static final String SD = "v1-5-pruned-emaonly.safetensors";
    private static final byte[] PNG = Arrays.copyOf("\u0089PNG\r\n\032\n".getBytes(ISO_8859_1), 256);
    private static final byte[] MP4 = Arrays.copyOf("0000ftypisom".getBytes(ISO_8859_1), 128);
    private final JsonObject info = obj();
    private volatile JsonObject graph;
    private volatile String mode, uploaded;
    private volatile boolean cancelled, unsafe, pending;
    private volatile int submissions;
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static JsonObject loader(String field, String file) {
        return obj("input",obj("required",obj(field,Arrays.asList(Arrays.asList(file)))));
    }
    private ComfyTest() {
        for (String name : ("CLIPTextEncode|EmptyLatentImage|KSampler|VAEDecode|SaveImage|LoadImage|ImageScale|VAEEncode|"
                + "CreateVideo|LoadVideo|Video Slice|GetVideoComponents|ImageFromBatch|Wan22ImageToVideoLatent|ModelSamplingSD3").split("\\|"))
            info.add(name,obj("python_module","nodes"));
        info.add("CheckpointLoaderSimple",obj("input",obj("required",obj("ckpt_name",
                Arrays.asList("COMBO",obj("options",Arrays.asList(SD,"../ignored.safetensors")))))));
        info.add("UNETLoader",loader("unet_name","wan2.2_ti2v_5B_fp16.safetensors"));
        info.add("CLIPLoader",loader("clip_name","umt5_xxl_fp8_e4m3fn_scaled.safetensors"));
        info.add("VAELoader",loader("vae_name","wan2.2_vae.safetensors"));
        info.add("SaveVideo",obj("input",obj("required",obj("format",Arrays.asList("COMFY_DYNAMICCOMBO_V3",obj())))));
    }

    private static void send(HttpExchange x, String type, byte[] bytes, boolean chunks) throws IOException {
        x.getResponseHeaders().set("Content-Type",type);
        x.sendResponseHeaders(200,chunks ? 0 : bytes.length);
        x.getResponseBody().write(bytes);
    }

    private void serve(HttpExchange x) throws IOException {
        try {
            String path = x.getRequestURI().getPath();
            boolean video = mode != null && mode.endsWith("-video");
            JsonObject data;
            switch (path) {
                case "/system_stats":
                    data = obj("system",obj("ram_free",10L << 30,"argv",Arrays.asList("not shown")),
                            "devices",Arrays.asList(obj("type","cuda","vram_free",5L<<30)));
                    break;
                case "/object_info": data = info; break;
                case "/upload/image":
                    byte[] body = new byte[Integer.parseInt(x.getRequestHeaders().getFirst("Content-Length"))];
                    new DataInputStream(x.getRequestBody()).readFully(body);
                    String raw = new String(body,ISO_8859_1);
                    int start = raw.indexOf("filename=\"")+10;
                    uploaded = raw.substring(start,raw.indexOf('\"',start));
                    check(uploaded.startsWith("trinity_") && !raw.contains("source-name"));
                    data = obj("type","input","name",uploaded,"subfolder","");
                    break;
                case "/prompt":
                    graph = parse(new InputStreamReader(x.getRequestBody(),UTF_8)).getAsJsonObject("prompt");
                    submissions++;
                    data = obj("prompt_id","job-1");
                    break;
                case "/history/job-1":
                    String file = (unsafe ? "../" : "") + (video ? "Trinity_01.mp4" : "Trinity_01.png");
                    JsonObject item = obj("filename",file,"type","output","subfolder","");
                    data = pending ? obj() : obj("job-1",obj("outputs",obj(String.valueOf(graph.size()),
                            obj(video ? "videos" : "images",Arrays.asList(item))),"status",obj("completed",true)));
                    break;
                case "/view":
                    check(x.getRequestURI().getQuery().endsWith("type=output"));
                    send(x,video ? "video/mp4" : "image/png",video ? MP4 : PNG,video);
                    return;
                case "/api/jobs/job-1/cancel": cancelled = true; data = obj("cancelled",true); break;
                default: throw new AssertionError("Unexpected request.");
            }
            send(x,"application/json; charset=utf-8",GSON.toJson(data).getBytes(UTF_8),path.equals("/object_info"));
        } finally { x.close(); }
    }

    private JsonObject inputs(String kind) {
        for (Map.Entry<String,JsonElement> e : graph.entrySet()) {
            JsonObject node = e.getValue().getAsJsonObject();
            if (str(node,"class_type","").equals(kind)) return node.getAsJsonObject("inputs");
        }
        throw new AssertionError("Missing " + kind);
    }
    private void run(Path temp) throws Exception {
        JsonObject health = Comfy.health();
        check(bool(health.getAsJsonObject("engine"),"online",false));
        check(health.getAsJsonObject("engine").getAsJsonArray("checkpoints").size()==1);
        check(!health.toString().contains("not shown"));
        check(health.getAsJsonArray("workflows").size()==4);
        for (JsonElement e : health.getAsJsonArray("workflows")) {
            JsonObject row = e.getAsJsonObject();
            check(bool(row,"ready",false));
            mode = str(row,"mode","");
            boolean video = mode.endsWith("-video"), movie = mode.equals("video-to-video");
            Path source = mode.equals("text-to-image") ? null : temp.resolve(movie ? "source-name.mp4" : "source-name.png");
            if (source != null) Files.write(source,movie ? MP4 : PNG);
            Path output = temp.resolve("new" + (video ? ".mp4" : ".png"));
            String prompt = "A hill with \"class_type\":\"LoadVideo\"";
            JsonObject setup=obj("mode",mode,"seed",42,"prompt",prompt);
            Comfy.render(setup,source,output,new AtomicBoolean(),s -> {});
            if(!video)check(SD.equals(str(setup,"resolvedCheckpoint","")));
            check(Arrays.equals(Files.readAllBytes(output),video ? MP4 : PNG));
            Files.delete(output);
            check(str(inputs("CLIPTextEncode"),"text","").equals(prompt));
            check(num(inputs("KSampler"),"seed",-1)==42);
            if (source != null) check(str(inputs(movie?"LoadVideo":"LoadImage"),movie?"file":"image","").equals(uploaded));
            if (video) check(inputs("SaveVideo").has("format.codec"));
            if (movie) {
                check(inputs("ModelSamplingSD3").get("shift").getAsDouble()==1.0);
                check(inputs("VAEEncode").has("pixels") && num(inputs("ImageFromBatch"),"length",0)==9);
                check(inputs("KSampler").get("denoise").getAsDouble()==0.4);
            }
            if (mode.equals("image-to-video")) check(inputs("Wan22ImageToVideoLatent").has("start_image"));
        }
        check(submissions == 4);
        mode = "text-to-image";
        Path target = temp.resolve("test.png");
        JsonObject request = obj("mode",mode,"seed",0,"prompt","Lake");
        info.add("KSampler",obj("api_node",true));
        try { Comfy.render(request,null,target,new AtomicBoolean(),s -> {}); throw new AssertionError(); }
        catch (Problem p) { check(submissions==4 && p.code==409); }
        info.add("KSampler",obj());
        unsafe = true;
        try { Comfy.render(request,null,target,new AtomicBoolean(),s -> {}); throw new AssertionError(); }
        catch (Problem p) { check(!Files.exists(target) && p.code==502); }
        unsafe = false;
        pending = true;
        AtomicBoolean stop = new AtomicBoolean();
        try { Comfy.render(request,null,target,stop,s -> { if (s.startsWith("Waiting")) stop.set(true); }); throw new AssertionError(); }
        catch (Problem p) { check(cancelled && p.code==409); }
    }
    public static void main(String[] args) throws Exception {
        String saved = System.getProperty("trinity.comfyPort");
        Path temp = Files.createTempDirectory("comfy-check-");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),4);
        ComfyTest test = new ComfyTest();
        try {
            server.createContext("/",test::serve);
            server.start();
            System.setProperty("trinity.comfyPort",Integer.toString(server.getAddress().getPort()));
            try { test.run(temp); } finally { server.stop(0); }
            check(!bool(Comfy.health().getAsJsonObject("engine"),"online",true));
            System.out.println("Four local ComfyUI workflows, validation, targeted cancellation and offline checks passed.");
        } finally {
            if (saved==null) System.clearProperty("trinity.comfyPort");
            else System.setProperty("trinity.comfyPort",saved);
            for (String name : Arrays.asList("source-name.png","source-name.mp4","new.png","new.mp4","test.png"))
                Files.deleteIfExists(temp.resolve(name));
            Files.deleteIfExists(temp);
        }
    }
}
