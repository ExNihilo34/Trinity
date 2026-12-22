package trinity;

import com.google.gson.*;
import java.util.*;
import java.util.regex.Pattern;
import static trinity.Util.*;

/** Only fixed, built-in local nodes are available. Prompt text is always a string. */
final class ComfyWorkflow {
    static final List<String> MODES = Collections.unmodifiableList(Arrays.asList(
            "text-to-image", "image-to-image", "image-to-video", "video-to-video"));
    private static final List<String> SD = Arrays.asList("v1-5-pruned-emaonly-fp16.safetensors",
            "v1-5-pruned-emaonly.safetensors", "v1-5-pruned.safetensors",
            "sd_xl_base_1.0.safetensors", "sd_xl_base_1.0_0.9vae.safetensors");
    private static final Pattern MODEL = Pattern.compile("(?i)(?!.*\\.\\.)[a-z0-9_][a-z0-9_.() +\\-]{0,179}\\.safetensors");
    private static final String WAN = "wan2.2_ti2v_5B_fp16.safetensors";
    private static final String UMT5 = "umt5_xxl_fp8_e4m3fn_scaled.safetensors";
    private static final String WAN_VAE = "wan2.2_vae.safetensors";
    private static final String[] DESCRIPTIONS = {
        "Creates an image with a local SD 1.5 or SDXL checkpoint.",
        "Center-crops and restyles a still with SD 1.5 or SDXL.",
        "Animates a still with Wan 2.2 TI2V 5B.",
        "Restyles a full short shot with Wan."
    };
    private final JsonObject info;
    private final JsonObject graph = obj();
    private ComfyWorkflow(JsonObject info) { this.info = info; }

    static JsonObject defaults(String mode) {
        switch (mode) {
            case "text-to-image": return obj("width",1024,"height",1024,"steps",20,"cfg",7);
            case "image-to-image": return obj("width",512,"height",512,"steps",20,"cfg",7,"strength",0.55);
            case "image-to-video": return obj("width",512,"height",320,"steps",20,"cfg",5,"frames",33,"fps",12);
            case "video-to-video": return obj("width",512,"height",320,"steps",20,"cfg",5,"strength",0.4,"frames",9,"fps",12);
            default: throw new Problem(400, "Select a supported image or video workflow.");
        }
    }

    private static JsonObject node(JsonObject info, String name) {
        JsonElement entry = info.get(name);
        if (entry == null || !entry.isJsonObject()) throw new Problem(409, "ComfyUI is missing the built-in " + name + " node.");
        JsonObject spec = entry.getAsJsonObject();
        String module = spec.has("python_module") ? str(spec, "python_module", "") : "nodes";
        if (!module.matches("nodes|comfy_extras\\.[A-Za-z0-9_.]+")
                || (spec.has("api_node") && bool(spec, "api_node", true)))
            throw new Problem(409, "Use the built-in local " + name + " node in ComfyUI.");
        return spec;
    }

    private static JsonArray field(JsonObject spec, String name) {
        for (String group : new String[]{"input","required"}) {
            if (!spec.has(group) || !spec.get(group).isJsonObject()) return new JsonArray();
            spec = spec.getAsJsonObject(group);
        }
        return spec.has(name) && spec.get(name).isJsonArray() ? spec.getAsJsonArray(name) : new JsonArray();
    }

    private static boolean tagged(JsonArray a, String tag) {
        return !a.isEmpty() && a.get(0).isJsonPrimitive() && tag.equals(a.get(0).getAsString());
    }

    /** Supports both legacy filename arrays and ComfyUI COMBO option lists. */
    private static List<String> installed(JsonObject info, String loader, String key) {
        JsonArray entry = field(node(info, loader), key);
        JsonElement values = null;
        if (tagged(entry, "COMBO") && entry.size() > 1 && entry.get(1).isJsonObject())
            values = entry.get(1).getAsJsonObject().get("options");
        else if (!entry.isEmpty()) values = entry.get(0);
        if (values == null || !values.isJsonArray()) throw new Problem(409, "Check the model list for " + loader + " in ComfyUI.");
        List<String> result = new ArrayList<>();
        for (JsonElement item : values.getAsJsonArray()) {
            if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isString() && MODEL.matcher(item.getAsString()).matches())
                result.add(item.getAsString());
        }
        return result;
    }

    static List<String> checkpoints(JsonObject info) {
        try { return installed(info, "CheckpointLoaderSimple", "ckpt_name"); }
        catch (Problem missing) { return Collections.emptyList(); }
    }

    private static String choose(List<String> candidates, String requested, String folder) {
        if (requested.isEmpty()) {
            for (String preferred : SD) if (candidates.contains(preferred)) return preferred;
            throw new Problem(409, "Choose an installed SD 1.5 or SDXL .safetensors file from ComfyUI models/checkpoints.");
        }
        if (!MODEL.matcher(requested).matches()) throw new Problem(400, "Choose a checkpoint name without a directory or URL.");
        if (!candidates.contains(requested)) throw new Problem(409, "Missing " + requested + " in ComfyUI models/" + folder + ".");
        return requested;
    }

    static JsonArray catalog(JsonObject info, List<String> choices) {
        JsonArray workflows = new JsonArray();
        for (String mode : MODES) {
            boolean ready = false, blocked = true;
            String detail = "Start ComfyUI on this computer.";
            if (info != null) {
                String input = mode.equals("text-to-image") ? null : mode.equals("video-to-video") ? "clip.mp4" : "still.png";
                JsonObject probe = obj("mode", mode, "prompt", "Check", "seed", 0);
                try {
                    build(probe, input, info);
                    ready = true;
                    blocked = false;
                    detail = DESCRIPTIONS[MODES.indexOf(mode)];
                } catch (Problem e) {
                    detail = e.getMessage();
                    if (!choices.isEmpty() && !mode.equals("image-to-video")) {
                        probe.addProperty("checkpoint", choices.get(0));
                        try { build(probe, input, info); blocked = false; }
                        catch (Problem missing) { detail = missing.getMessage(); }
                    }
                }
            }
            workflows.add(obj("mode",mode,"configured",true,"ready",ready,"blocked",blocked,
                    "detail",detail,"defaults",defaults(mode)));
        }
        return workflows;
    }

    private static JsonObject settings(String mode, JsonObject data) {
        JsonObject result = defaults(mode);
        for (String key : result.keySet()) {
            if (!data.has(key)) continue;
            JsonElement value = data.get(key);
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw badSize();
            result.add(key, value);
        }
        int width = num(result,"width",-1), height = num(result,"height",-1), steps = num(result,"steps",-1);
        int frames = num(result,"frames",result.has("frames") ? -1 : 1), fps = num(result,"fps",result.has("fps") ? -1 : 1);
        double cfg = result.get("cfg").getAsDouble();
        double strength = result.has("strength") ? result.get("strength").getAsDouble() : 1;
        int unit = mode.equals("image-to-video") ? 32 : 8;
        if (width < 64 || height < 64 || width > 1536 || height > 1536 || width % unit != 0 || height % unit != 0
                || steps < 1 || steps > 80 || !(cfg >= 0 && cfg <= 30) || !(strength >= .01 && strength <= 1)
                || frames < 1 || frames > 81 || fps < 1 || fps > 60) throw badSize();
        if (mode.endsWith("-video") && (width * height > 921600 || width * height * frames > 32000000))
            throw new Problem(400, "Use smaller video dimensions or fewer frames.");
        if (mode.equals("image-to-video") && (frames < 5 || frames % 4 != 1))
            throw new Problem(400, "Wan needs 5, 9, 13, 17 or another frame count in increments of four.");
        return result;
    }

    private static Problem badSize() { return new Problem(400, "Check the workflow dimensions and sampling settings."); }

    private JsonArray add(String kind, Object... inputs) {
        node(info, kind);
        String id = Integer.toString(graph.size()+1);
        graph.add(id, obj("class_type",kind,"inputs",obj(inputs)));
        return link(id, 0);
    }
    private static JsonArray link(String id, int port) {
        JsonArray ref = new JsonArray();
        ref.add(id);
        ref.add(port);
        return ref;
    }

    static JsonObject build(JsonObject data, String input, JsonObject info) {
        String mode = str(data, "mode", "");
        JsonObject s = settings(mode, data);
        int width = num(s,"width",0), height = num(s,"height",0), seed = num(data, "seed", -1);
        String prompt = str(data,"prompt",""), avoid = str(data,"negative_prompt","");
        String checkpoint = str(data,"checkpoint","");
        boolean clipInput = mode.equals("video-to-video"), wan = mode.equals("image-to-video") || clipInput;
        if (seed < 0 || prompt.trim().isEmpty() || prompt.codePointCount(0,prompt.length()) > 2000
                || avoid.codePointCount(0,avoid.length()) > 2000) throw new Problem(400, "Check the prompt and random seed.");
        String extension = clipInput ? "mp4" : "png|jpe?g";
        if (mode.equals("text-to-image") ? input != null : input == null || !input.matches("(?i)[a-z0-9_-]{1,150}\\.(" + extension + ")"))
            throw new Problem(400, "Select a local source of the correct type.");

        ComfyWorkflow g = new ComfyWorkflow(info);
        JsonArray model, clip, vae, latent;
        if (wan) {
            if (!checkpoint.isEmpty()) throw new Problem(400, "Wan uses separate diffusion, encoder and VAE files.");
            String diffusion = choose(installed(info,"UNETLoader","unet_name"),WAN,"diffusion_models");
            List<String> encoders=installed(info,"CLIPLoader","clip_name");
            String full="umt5_xxl_fp16.safetensors";
            String encoder=choose(encoders,encoders.contains(full)?full:UMT5,"text_encoders");
            String decoder = choose(installed(info,"VAELoader","vae_name"),WAN_VAE,"vae");
            JsonArray network = g.add("UNETLoader","unet_name",diffusion,"weight_dtype","default");
            model = g.add("ModelSamplingSD3","model",network,"shift",clipInput?1.0:8.0);
            clip = g.add("CLIPLoader","clip_name",encoder,"type","wan","device",encoder.equals(full)?"default":"cpu");
            vae = g.add("VAELoader","vae_name",decoder);
            if(clipInput){
                JsonArray source=g.add("LoadVideo","file",input);
                JsonArray batch=g.add("GetVideoComponents","video",source);
                latent=g.add("VAEEncode","pixels",batch,"vae",vae);
            }else{
                JsonArray image=g.add("LoadImage","image",input);
                latent=g.add("Wan22ImageToVideoLatent","vae",vae,"width",width,"height",height,
                    "length",s.get("frames"),"batch_size",1,"start_image",image);
            }
        } else {
            String name = choose(installed(info,"CheckpointLoaderSimple","ckpt_name"),checkpoint,"checkpoints");
            model = g.add("CheckpointLoaderSimple","ckpt_name",name);
            clip = link(model.get(0).getAsString(),1);
            vae = link(model.get(0).getAsString(),2);
            if (input == null) latent = g.add("EmptyLatentImage","width",width,"height",height,"batch_size",1);
            else {
                JsonArray image = g.add("LoadImage","image",input);
                JsonArray pixels = g.add("ImageScale","image",image,"width",width,"height",height,
                        "upscale_method","bilinear","crop","center");
                latent = g.add("VAEEncode","pixels",pixels,"vae",vae);
            }
        }
        JsonArray positive = g.add("CLIPTextEncode","clip",clip,"text",prompt);
        JsonArray negative = g.add("CLIPTextEncode","clip",clip,"text",avoid);
        JsonArray samples = g.add("KSampler","model",model,"positive",positive,"negative",negative,
                "latent_image",latent,"seed",seed,"steps",s.get("steps"),"cfg",s.get("cfg"),
                "sampler_name","euler","scheduler",wan ? "simple" : "normal",
                "denoise",s.has("strength") ? s.get("strength") : 1.0);
        JsonArray decoded = g.add("VAEDecode","samples",samples,"vae",vae);
        if (mode.endsWith("-video")) {
            if(clipInput)decoded=g.add("ImageFromBatch","image",decoded,"batch_index",0,"length",num(data,"shotCount",num(s,"frames",9)));
            JsonArray video = g.add("CreateVideo","images",decoded,"fps",clipInput && data.has("shotRate")?data.get("shotRate"):s.get("fps"));
            boolean nested = tagged(field(node(info,"SaveVideo"),"format"),"COMFY_DYNAMICCOMBO_V3");
            g.add("SaveVideo","video",video,"filename_prefix","Trinity","format","mp4",
                    nested ? "format.codec" : "codec","auto");
        } else g.add("SaveImage","images",decoded,"filename_prefix","Trinity");
        return g.graph;
    }
}
