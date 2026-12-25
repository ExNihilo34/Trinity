package trinity;

import com.google.gson.JsonObject;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import static trinity.Util.*;

/** Normal build checks run offline without a GPU. --live writes new example files to an empty directory. */
public final class DiffusionTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    static JsonObject spec(String mode,String text){
        JsonObject s=obj("renderer","local","mode",mode,"prompt",text,"seed",84,
                "negative_prompt","text, watermark, signature","width",512,"height",320);
        if(!mode.equals("text-to-image"))s.addProperty("input_id","0123456789abcdef0123456789abcdef");
        return s;
    }
    static void reject(JsonObject s,String key,Object value){
        JsonObject copy=s.deepCopy();
        copy.add(key,GSON.toJsonTree(value));
        try{StudioSpec.validate(copy);throw new AssertionError(key);}
        catch(Problem p){check(p.code==400);}
    }
    public static void main(String[] args)throws Exception{
        JsonObject still=spec("text-to-image","a lighthouse"),edit=spec("image-to-image","night"),
                motion=spec("image-to-video","slow zoom"),movie=spec("video-to-video","blue");
        check(num(StudioSpec.validate(still),"steps",0)==16);
        check(StudioSpec.validate(edit).get("strength").getAsDouble()==.5);
        check(StudioSpec.validate(motion).get("strength").getAsDouble()==.35);
        check("grade".equals(str(StudioSpec.validate(movie),"renderer","")));
        movie.addProperty("ai_restyle",true);
        JsonObject shot=StudioSpec.validate(movie);
        check(num(shot,"steps",0)==12 && shot.get("strength").getAsDouble()==.35);
        check("local".equals(str(shot,"renderer","")));
        reject(still,"width",1544);reject(still,"checkpoint","else.safetensors");
        reject(still,"localModel","else.safetensors");reject(edit,"curve","contrast");
        reject(movie,"strength",.9);reject(motion,"strength",.09);
        check(!Diffusion.plain("<lora:example:1>").contains("<"));
        for(String text:new String[]{"--output","@path"}){
            try{Diffusion.plain(text);throw new AssertionError();}catch(Problem p){check(p.code==400);}
        }
        BufferedImage crop=Diffusion.fit(new BufferedImage(48,80,1),80,48);
        check(crop.getWidth()==80 && crop.getHeight()==48);
        crop.setRGB(0,0,0xffffff);crop.setRGB(79,47,0xff00ff);
        BufferedImage padded=Diffusion.pad(crop);
        check(padded.getWidth()==128 && padded.getHeight()==64);
        check(padded.getRGB(0,0)==crop.getRGB(0,0) && padded.getRGB(127,63)==crop.getRGB(79,47));
        check(Diffusion.health().getAsJsonArray("workflows").size()==4);
        try{Diffusion.render(still,null,Paths.get("never.png"),new AtomicBoolean(true),s->{});throw new AssertionError();}
        catch(Problem p){check(p.code==409);}
        System.out.println("SD 1.5 spec, health, source sizing, prompt handling, cancellation and limits passed.");
        if(args.length==2 && "--live".equals(args[0]))live(Paths.get(args[1]).toAbsolutePath());
    }
    private static void live(Path out)throws Exception{
        Files.createDirectory(out);
        Path png=out.resolve("sd-landscape.png"),edit=out.resolve("sd-edit.png");
        Path mp4=out.resolve("sd-motion.mp4"),clip=out.resolve("shot.mp4"),paint=out.resolve("sd-frames.mp4");
        long start=System.nanoTime();
        AtomicBoolean stop=new AtomicBoolean();
        Consumer<String> progress=s->System.out.printf(Locale.ROOT,"%.1fs %s%n",(System.nanoTime()-start)/1e9,s);
        JsonObject base=spec("text-to-image","a red lighthouse above waves on a rocky island at sunset, dramatic clouds, detailed oil painting");
        RenderPipeline.run(StudioSpec.validate(base),null,null,png,stop,progress);
        check(StudioCodec.image(png).getWidth()==512);
        JsonObject picture=spec("image-to-image","a lighthouse above crashing waves near the coast, moonlight, atmospheric blue, glowing stars, colorful detailed fantasy painting");
        picture.addProperty("strength",.65);
        RenderPipeline.run(StudioSpec.validate(picture),png,null,edit,stop,progress);
        check(StudioCodec.image(edit).getHeight()==320 && !Arrays.equals(Files.readAllBytes(png),Files.readAllBytes(edit)));
        JsonObject motion=spec("image-to-video","a lighthouse by the sea at sunset, oil painting, slow zoom in, fireflies");
        motion.addProperty("sound","score");motion.addProperty("frames",49);
        JsonObject a=RenderPipeline.run(StudioSpec.validate(motion),png,null,mp4,stop,progress);
        check("diffusion-still-java-motion".equals(str(a,"method","")));
        check(num(Video.probe(mp4,false),"frames",0)==49 && bool(Video.probe(mp4,false),"audio",false));
        Video.run(Arrays.asList("-i",mp4.toString(),"-vf","fps=1,scale=384:240","-frames:v","4",
                "-c:v","libx264","-an",clip.toString()),stop);
        JsonObject film=spec("video-to-video","a coastal lighthouse, textured blue watercolor on paper");
        film.addProperty("ai_restyle",true);film.addProperty("sound","silent");
        JsonObject b=RenderPipeline.run(StudioSpec.validate(film),clip,null,paint,stop,progress);
        check("diffusion-per-frame".equals(str(b,"method","")) && num(Video.probe(paint,false),"frames",0)==4);
        Path cancelled=out.resolve("cancelled.png");
        try{
            Diffusion.render(StudioSpec.validate(base),null,cancelled,stop,s->{
                if(s.contains("Step "))stop.set(true);
            });
            throw new AssertionError("Expected cancellation during sampling");
        }catch(Problem p){check(p.code==409);}
        check(!Files.exists(cancelled));
        try(java.util.stream.Stream<Path> items=Files.list(out)){check(items.count()==5);}
        progress.accept("Four live SD 1.5 workflows and mid-render cancellation passed.");
    }
}
