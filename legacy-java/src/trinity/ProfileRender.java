package trinity;

import com.google.gson.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageInputStream;
import static trinity.Util.*;

/** A queued job owns its own snapshot. Profiles never grant network or helper access. */
final class ProfileRender {
    private ProfileRender(){}
    static JsonObject identify(JsonObject input,JsonObject previous){
        JsonObject settings=input.deepCopy();
        String mode=str(settings,"mode",""),renderer=str(settings,"renderer","");
        if(!StudioSpec.MODES.contains(mode) || !renderer.matches("local|comfy|java"))
            throw new Problem(400,"Select a workflow and renderer.");
        for(String name:settings.keySet())if(!name.matches("mode|renderer|width|height|steps|cfg|seed|strength|frames|fps|segments|stabilize|ai_restyle|checkpoint"))
            throw new Problem(400,"Unrecognized profile setting.");
        if(mode.equals("video-to-video") && !renderer.equals("java") && !bool(settings,"ai_restyle",false))
            throw new Problem(400,"Choose AI restyle to save a video model.");
        JsonObject probe=settings.deepCopy();
        probe.addProperty("prompt","Mountain lake");
        if(!mode.equals("text-to-image"))probe.addProperty("input_id","00000000000000000000000000000000");
        JsonObject normalized=StudioSpec.validate(probe);
        for(String key:new String[]{"width","height","steps","cfg"})
            if(!settings.has(key))settings.add(key,normalized.get(key));
        String model="java",route=renderer;
        if(previous!=null){
            JsonObject original=previous.getAsJsonObject("settings");
            if(!mode.equals(str(original,"mode","")) || !renderer.equals(str(original,"renderer","")))
                throw new Problem(409,"The selected workflow has changed. Detach the old profile first.");
            model=str(original,"model","");
            route=str(original,"route","");
        }else if("local".equals(renderer)){
            WorkerPool pool=WorkerPool.instance();
            synchronized(pool){route=pool.profileRoute();model=pool.profileModel();}
            if(!route.equals("remote") && !bool(Diffusion.health(model).getAsJsonObject("engine"),"online",false))
                throw new Problem(409,"Install the selected local model in Models first.");
        }else if("comfy".equals(renderer)){
            if(mode.endsWith("-to-video"))model="wan";
            else{
                JsonArray files=Comfy.health().getAsJsonObject("engine").getAsJsonArray("checkpoints");
                List<String> names=new ArrayList<>();
                if(files!=null)for(JsonElement v:files)names.add(v.getAsString());
                model=ComfyWorkflow.choose(names,str(settings,"checkpoint",""),"checkpoints");
            }
        }
        settings.remove("checkpoint");
        settings.addProperty("model",model);settings.addProperty("route",route);
        return settings;
    }
    // A refinement already has its own picture. Reuse just the model identity.
    // Never apply a saved palette a second time or replace the source with a learned guide.
    static JsonObject refinementModel(JsonObject input,JsonObject saved){
        JsonObject original=saved.getAsJsonObject("settings");
        String renderer=str(original,"renderer","");
        if(!"image-to-image".equals(str(input,"mode","")) || !str(original,"mode","").endsWith("-to-image")
                || !renderer.matches("local|comfy") || !renderer.equals(str(input,"renderer","")))
            throw new Problem(409,"Choose a still image profile that matches the refinement renderer.");
        if(input.has("profile_id") || input.has("subject_redraw") || input.has("color_mix"))
            throw new Problem(400,"Choose one model for this refinement. Its training is not reapplied.");
        JsonObject identity=obj();
        for(String key:new String[]{"mode","renderer","model","route"})identity.add(key,original.get(key));
        return obj("id",str(saved,"id",""),"settings",identity,"model_only",true);
    }
    static void subjectRequest(JsonObject in,JsonObject profile){
        if(!"text-to-image".equals(str(in,"mode","")) || in.has("input_id") ||
                !str(in,"renderer","").matches("local|java"))
            throw new Problem(409,"Use a trained subject with Text to image on this computer, without a reference.");
        if(in.has("subject_redraw")){
            JsonElement redraw=in.remove("subject_redraw");
            if(!"local".equals(str(in,"renderer","")) || !redraw.isJsonPrimitive() ||
                    !redraw.getAsJsonPrimitive().isNumber() || !redraw.getAsString().matches("[1-7][0-9]|8[0-5]"))
                throw new Problem(400,"Choose a Local AI redraw between 10 and 85 percent.");
            profile.add("subject_redraw",redraw);
        }
    }
    // Cache only the unmodified synthetic source. Never retain the user's result.
    private static String originalSample;
    private static synchronized String sample()throws IOException{
        if(originalSample==null)originalSample=png(PaletteSample.scene());
        return originalSample;
    }

    /** Generate an on-demand guide at display resolution. No renderer, output file or ImageIO disk cache. */
    static JsonObject preview(JsonObject profile,JsonObject input)throws IOException{
        if(profile.has("appearance")){
            JsonElement amount=input.get("color_mix");
            if(input.size()!=1 || amount==null || !amount.isJsonPrimitive() || !amount.getAsJsonPrimitive().isNumber() ||
                    !amount.getAsString().matches("0|[1-9][0-9]?|100"))
                throw new Problem(400,"Send only a whole color mix from 0 to 100.");
            int mix=amount.getAsInt();
            AppearanceModel model=AppearanceModel.fromJson(profile.getAsJsonObject("appearance"));
            String before=sample();
            return obj("width",PaletteSample.WIDTH,"height",PaletteSample.HEIGHT,"color_mix",mix,
                    "before_png",before,"png",mix==0?before:png(model.transform(PaletteSample.scene(),mix/100.0)));
        }
        if(!profile.has("subject"))throw new Problem(400,"Choose a trained subject or color profile first.");
        for(String key:input.keySet())
            if(!key.matches("seed|width|height"))throw new Problem(400,"Send only dimensions and an optional seed.");
        int width=num(input,"width",-1),height=num(input,"height",-1);
        if(width<64 || height<64 || width>1536 || height>1536 || width%8!=0 || height%8!=0)
            throw new Problem(400,"Use multiples of 8 between 64 and 1536 pixels for both dimensions.");
        int seed=input.has("seed")?num(input,"seed",-1):java.util.concurrent.ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE);
        if(seed<0)throw new Problem(400,"Choose a whole seed from 0 to 2147483647 or leave it blank.");
        double ratio=Math.min(1,480.0/Math.max(width,height));
        BufferedImage guide=SubjectModel.fromJson(profile.getAsJsonObject("subject"))
                .generate((int)Math.round(width*ratio),(int)Math.round(height*ratio),seed);
        return obj("width",width,"height",height,"seed",seed,"png",png(guide));
    }
    private static String png(BufferedImage guide)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(javax.imageio.stream.MemoryCacheImageOutputStream memory=new javax.imageio.stream.MemoryCacheImageOutputStream(bytes)){
            if(!ImageIO.write(guide,"png",memory))throw new IOException();
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }
    static void guide(JsonObject profile,JsonObject spec,Path path,AtomicBoolean stop)throws IOException{
        Video.check(stop);
        BufferedImage sample=SubjectModel.fromJson(profile.getAsJsonObject("subject"))
                .generate(num(spec,"width",0),num(spec,"height",0),num(spec,"seed",0));
        Video.check(stop);
        try(OutputStream out=Files.newOutputStream(path,StandardOpenOption.CREATE_NEW,LinkOption.NOFOLLOW_LINKS)){
            if(!ImageIO.write(sample,"png",out))throw new IOException();
        }
        Video.check(stop);
    }
    static JsonObject redraw(JsonObject profile,JsonObject spec){
        if(!"local".equals(str(spec,"poolMode","")) || spec.has("poolTarget") ||
                !"local".equals(str(spec,"renderer","")))throw new Problem(409,"Set Computers to local only first.");
        JsonObject conditioned=spec.deepCopy();
        conditioned.addProperty("mode","image-to-image");
        conditioned.addProperty("strength",num(profile,"subject_redraw",40)/100.0);
        return conditioned;
    }
    static void bind(JsonObject spec,JsonObject profile){
        JsonObject s=profile.getAsJsonObject("settings");
        String renderer=str(s,"renderer",""),mode=str(s,"mode",""),model=str(s,"model",""),route=str(s,"route","");
        String target=str(spec,"mode","");
        if(profile.has("subject")){
            if(!"text-to-image".equals(target) || !renderer.matches("local|java") || !renderer.equals(route))
                throw new Problem(409,"Set Computers to local only for subject training.");
            if(num(spec,"width",0)>1536 || num(spec,"height",0)>1536)
                throw new Problem(400,"Choose up to 1536 pixels per side for a trained subject.");
        }
        boolean reference=mode.equals("text-to-image") && target.equals("image-to-image");
        boolean grade=renderer.equals("java") && mode.equals("video-to-video") && "grade".equals(str(spec,"renderer",""));
        if((!target.equals(mode) && !reference) || (!grade && !renderer.equals(str(spec,"renderer",""))))
            throw new Problem(409,"Reselect this profile for its original workflow and renderer.");
        if(renderer.equals("local")){
            if(!str(spec,"poolMode","").equals(route))
                throw new Problem(409,"Sharing has changed. Review Computers before using this model profile.");
            if(!route.equals("remote") && !bool(Diffusion.health(model).getAsJsonObject("engine"),"online",false))
                throw new Problem(409,"The saved model is unavailable. Check Models before rendering.");
            if(!route.equals("remote"))spec.addProperty("localModel",model);
            spec.addProperty("poolModel",model);
            spec.addProperty("requiredModel",model);
        }else if(renderer.equals("comfy") && mode.endsWith("-to-image")){
            if(spec.has("checkpoint") && !str(spec,"checkpoint","").equals(model))
                throw new Problem(409,"Checkpoint changed. Reselect or detach your profile.");
            spec.addProperty("checkpoint",model);
        }
    }
    static void apply(JsonObject profile,Path png,AtomicBoolean stop)throws Exception{
        Video.check(stop);
        AppearanceModel model=AppearanceModel.fromJson(profile.getAsJsonObject("appearance"));
        BufferedImage source;
        try(InputStream in=Files.newInputStream(png,LinkOption.NOFOLLOW_LINKS);
                MemoryCacheImageInputStream memory=new MemoryCacheImageInputStream(in)){
            ImageReader reader=ImageIO.getImageReadersByFormatName("png").next();
            try{
                reader.setInput(memory,true,true);
                int w=reader.getWidth(0),h=reader.getHeight(0);
                if(w<1 || h<1 || w>4096 || h>4096)throw new Problem(413,"Choose a smaller result for the trained look.");
                source=reader.read(0);
            }finally{reader.dispose();}
        }
        Video.check(stop);
        BufferedImage result=model.transform(source,num(profile,"color_mix",100)/100.0);
        Video.check(stop);
        try(OutputStream out=Files.newOutputStream(png,StandardOpenOption.TRUNCATE_EXISTING,LinkOption.NOFOLLOW_LINKS)){
            if(!ImageIO.write(result,"png",out))throw new IOException();
        }
    }
}
