package trinity;

import com.google.gson.*;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import static trinity.Util.*;

final class StudioSpec {
    static final List<String> MODES=Collections.unmodifiableList(Arrays.asList(
            "text-to-image","image-to-image","image-to-video","video-to-video"));
    static final int JAVA_EDGE=4096, AI_EDGE=1536, MOTION_EDGE=1920, MOTION_PIXELS=1920*1080;
    static int maxEdge(boolean motion,boolean comfy,boolean local){
        return comfy?AI_EDGE:motion?MOTION_EDGE:local?AI_EDGE:JAVA_EDGE;
    }
    static boolean motionFits(boolean wan,int w,int h,int frames) {
        long pixels=(long)w*h;
        return wan ? pixels<=921600 && pixels*frames<=32000000 : pixels<=MOTION_PIXELS;
    }
    static String motionLimit(boolean wan) {
        return wan ? "Use up to 921,600 pixels per Wan frame and 32 million per segment." :
                "Use up to 1920 × 1080, 1080 × 1920 or 2,073,600 pixels per frame.";
    }
    private static final Pattern CHECKPOINT = Pattern.compile("(?i)(?!.*\\.\\.)[a-z0-9_][a-z0-9_.() +\\-]{0,179}\\.safetensors");
    private static final String[] GUIDES = {
        "Illustrated scenes from keywords. Try mountains, forest, coast, city, galaxy or a blue whale in space. Add sunset, moonlight, aurora, rain or snow.",
        "Use a photo effect such as vintage, monochrome, ink sketch, neon, warm or cool. Change strength controls the blend.",
        "Try a slow zoom, pan left, pan right or a still camera with rain, fireflies or snow. Choose a soundtrack or silence.",
        "Grade the complete video. Try Matrix blue, Noir, Amber, Cinema, Vivid or Natural."
    };
    private StudioSpec() {}

    static JsonObject defaults(String mode) {
        boolean video=mode.endsWith("-to-video");
        JsonObject spec=obj("width",512,"height",video?320:512,"steps",20,"cfg",7);
        if(video) {
            spec.addProperty("fps",12);
            spec.addProperty("frames",33);
        }
        if(mode.equals("image-to-image") || mode.equals("video-to-video")) spec.addProperty("strength",0.75);
        return spec;
    }

    static JsonObject health() {
        JsonArray workflows=new JsonArray();
        for (int i=0;i<MODES.size();i++) {
            String mode=MODES.get(i);
            workflows.add(obj("mode",mode,"configured",true,"ready",true,"blocked",false,
                "detail",GUIDES[i],"defaults",defaults(mode)));
        }
        Object ram=null;
        java.lang.management.OperatingSystemMXBean os=java.lang.management.ManagementFactory.getOperatingSystemMXBean();
        if(os instanceof com.sun.management.OperatingSystemMXBean)
            ram=((com.sun.management.OperatingSystemMXBean)os).getFreePhysicalMemorySize()>>20;
        return obj("engine",obj("online",true,"detail","Java illustrations and photo effects. Choose SD 1.5 or ComfyUI for diffusion.",
                "device","Java 8 · CPU","scene_terms",ScenePreset.terms(),"checkpoints",new JsonArray(),"ram_free_mb",ram,"vram_free_mb",null),
                "workflows",workflows);
    }

    private static int bounded(JsonObject o,String key,int min,int max) {
        int n=num(o,key,-1);
        if (n<min || n>max) throw new Problem(400,"Set "+key+" between "+min+" and "+max+".");
        return n;
    }
    private static void decimal(JsonObject o,String key,double min,double max) {
        JsonElement v=o.get(key);
        if(v==null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber() ||
              !Double.isFinite(v.getAsDouble()) || v.getAsDouble()<min || v.getAsDouble()>max)
            throw new Problem(400,"Set "+key+" between "+min+" and "+max+".");
    }
    static String prompt(JsonObject o,String key) {
        String text=str(o,key,"").trim();
        if ((!key.equals("negative_prompt") && text.isEmpty()) || text.length()>2000 || text.indexOf(0)>=0 ||
                text.matches("(?is).*(?:\\bbearer\\s+\\S{8,}|(?:password|api[_ -]?key|token|secret)\\s*[:=]).*"))
            throw new Problem(400,"Use up to 2,000 characters and keep credentials out of prompts.");
        return text;
    }

    static JsonObject validate(JsonObject in) {return validate(in,false);}
    // Only the server can select the trained Java sampler. It never consumes the draft prompt.
    static JsonObject validate(JsonObject in,boolean sample) {
        String mode=str(in,"mode",""), renderer=str(in,"renderer","comfy");
        boolean comfy="comfy".equals(renderer),local="local".equals(renderer);
        if (!MODES.contains(mode) || (!comfy && !local && !"java".equals(renderer)))
            throw new Problem(400,"Select an available workflow and renderer.");
        boolean movie=mode.equals("video-to-video"), video=mode.endsWith("-to-video");
        boolean wan=comfy && mode.equals("image-to-video");
        JsonObject o=local?Diffusion.defaults(mode):comfy?Comfy.defaults(mode).deepCopy():defaults(mode);
        for (Map.Entry<String,JsonElement> e:in.entrySet()) {
            String name=e.getKey();
            if (!name.matches("mode|renderer|prompt|negative_prompt|width|height|steps|cfg|seed|strength|frames|fps|checkpoint|input_id|filter|amount|black|white|gamma|curve|audio_id|sound|segments|stabilize|ai_restyle")
                || !e.getValue().isJsonPrimitive()) throw new Problem(400,"Unrecognized media setting.");
            if ((comfy || local || movie) && name.matches("filter|amount|black|white|gamma|curve"))
                throw new Problem(400,"Use a Java still or image animation for Mnemosyne adjustments.");
            if(name.matches("renderer|prompt|negative_prompt|input_id|mode|checkpoint|audio_id|sound") && !e.getValue().getAsJsonPrimitive().isString())
                throw new Problem(400,"Use text for "+name+".");
            if(name.matches("ai_restyle|stabilize") && !e.getValue().getAsJsonPrimitive().isBoolean())
                throw new Problem(400,"Use true or false for "+name+".");
            if(!video && name.matches("frames|fps|segments|stabilize|audio_id|sound") || movie && name.equals("segments") ||
                    !movie && name.equals("ai_restyle") || name.equals("checkpoint") && video)
                throw new Problem(400,"This setting does not apply to the selected workflow.");
            o.add(name,e.getValue());
        }
        if(video){
            String sound=str(o,"sound","auto");
            if(!sound.matches("auto|score|original|silent") || !movie && sound.equals("original") ||
                    o.has("audio_id") && (!sound.equals("auto") || !str(o,"audio_id","").matches("[a-f0-9]{32}")))
                throw new Problem(400,"Choose one available soundtrack.");
            o.addProperty("sound",sound);
            if(!o.has("stabilize"))o.addProperty("stabilize",true);
            if(movie){
                boolean ai=bool(o,"ai_restyle",false);
                if(ai && !comfy && !local)throw new Problem(400,"Choose SD 1.5 or ComfyUI for AI restyling.");
                if(!in.has("strength"))o.addProperty("strength",ai?(local?.35:.4):.8);
                if(ai)decimal(o,"strength",.1,.85);
                if(!ai)renderer="grade";
            }
        }
        o.addProperty("renderer",renderer);
        if(!comfy && !local) {
            if(o.has("black")) bounded(o,"black",0,254);
            if(o.has("white")) bounded(o,"white",1,255);
            if(o.has("gamma")) decimal(o,"gamma",0.1,5);
            if(o.has("amount")) bounded(o,"amount",0,100);
            if(num(o,"black",0)>=num(o,"white",255)) throw new Problem(400,"The white point must be above the black point.");
            if(o.has("filter") && !str(o,"filter","").matches("none|sharpen|blur|motion|grain|pixelate|edges|emboss|posterize|threshold"))
                throw new Problem(400,"Choose a Mnemosyne filter from the list.");
            if(o.has("curve") && !str(o,"curve","").matches("linear|contrast|fade|lift|darken"))
                throw new Problem(400,"Choose a tone curve from the list.");
        }
        o.addProperty("prompt",sample?"":prompt(in,"prompt"));
        o.addProperty("negative_prompt",prompt(in,"negative_prompt"));
        if(!sample && "java".equals(renderer) && "text-to-image".equals(mode) &&
                ScenePreset.label(str(o,"prompt",""),str(o,"negative_prompt","")).isEmpty())
            throw new Problem(400,"This illustration tool only draws preset scenes. Choose Local AI for your own subject, or try a scene from the examples.");
        boolean needsFile=!mode.equals("text-to-image");
        if(needsFile!=in.has("input_id") || needsFile && !str(o,"input_id","").matches("[a-f0-9]{32}"))
            throw new Problem(400,"Use the source file required for the chosen mode.");
        if(o.has("checkpoint") && (!comfy || wan || !CHECKPOINT.matcher(str(o,"checkpoint","")).matches()))
            throw new Problem(400,"Select an installed ComfyUI checkpoint.");
        if(!o.has("seed")) o.addProperty("seed",ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE));
        bounded(o,"seed",0,Integer.MAX_VALUE);
        int limit=movie?AI_EDGE:maxEdge(video,comfy,local);
        int w=bounded(o,"width",64,limit), h=bounded(o,"height",64,limit), step=wan?32:8;
        if(w%step!=0 || h%step!=0) throw new Problem(400,"Use multiples of "+step+" for both dimensions.");
        bounded(o,"steps",1,80);
        decimal(o,"cfg",0,30);
        if(local && mode.equals("image-to-video"))decimal(o,"strength",.1,.85);
        else if(mode.equals("image-to-image") || mode.equals("video-to-video")) decimal(o,"strength",0.01,1);
        else o.remove("strength");
        if(video && !movie){
            int frames=bounded(o,"frames",wan?5:1,81);
            int fps=bounded(o,"fps",1,60);
            if(!o.has("segments"))o.addProperty("segments",1);
            int segments=bounded(o,"segments",1,12);
            if(1+(frames-1)*segments>600*fps || (frames==1 && segments>1))
                throw new Problem(400,"Limit the animation to ten minutes with at least two frames per segment.");
            if(wan && frames%4!=1) throw new Problem(400,"Wan requires 5, 9, 13 or more frames in steps of four.");
            if(!motionFits(wan,w,h,frames))throw new Problem(400,motionLimit(wan));
        } else { o.remove("frames"); o.remove("fps"); }
        return o;
    }
}
