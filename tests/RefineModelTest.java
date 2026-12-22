package trinity;

import com.google.gson.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import static trinity.Util.*;

/** Synthetic renderer records the final specification. No AI model or connection is used. */
public final class RefineModelTest {
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static void reject(Studio server,JsonObject spec,String field,Object value){
        JsonObject bad=spec.deepCopy();bad.add(field,obj("v",value).get("v"));
        try{server.submit(bad);throw new AssertionError("Accepted "+field);}
        catch(Problem e){check(e.code==400 || e.code==409 || e.code==404,"Useful rejection");}
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("refinement-model-");
        String previous=System.setProperty("trinity.profiles",root.resolve("profiles").toString());
        try{
            Path source=root.resolve("sample.png");
            BufferedImage training=new BufferedImage(128,128,BufferedImage.TYPE_INT_RGB);
            for(int y=0;y<128;y++)for(int x=0;x<128;x++)training.setRGB(x,y,0xd80000+x*256);
            ImageIO.write(training,"png",source.toFile());
            JsonObject setup=obj("mode","text-to-image","renderer","comfy","model","Study.safetensors","route","comfy",
                    "width",640,"height",640,"cfg",11,"seed",17,"steps",50);
            ModelProfiles store=new ModelProfiles(root.resolve("profiles"));
            JsonObject list=store.save(obj("settings",setup,"name","Red","revision",0),Collections.singletonList(source));
            String id=str(list.getAsJsonArray("profiles").get(0).getAsJsonObject(),"id","");
            JsonObject selected=store.lookup(id);
            check(selected.has("appearance"),"The source profile was color trained");
            // Simulate an already-paired route in the binder only, without starting a listener.
            JsonObject peer=obj("id",id,"settings",obj("renderer","local","mode","image-to-image",
                    "model","Private.safetensors","route","remote"));
            JsonObject remote=obj("renderer","local","mode","image-to-image","poolMode","remote");
            JsonObject peerIdentity=ProfileRender.refinementModel(remote,peer);
            ProfileRender.bind(remote,peerIdentity);
            check("Private.safetensors".equals(str(remote,"requiredModel","")) &&
                    "Private.safetensors".equals(str(remote,"poolModel","")) && !remote.has("localModel"),
                    "Required peer model remains pinned without a local fallback");
            remote.addProperty("poolMode","auto");
            try{ProfileRender.bind(remote,peerIdentity);throw new AssertionError("Changed route was allowed");}
            catch(Problem expected){check(expected.code==409,"Sharing route conflict");}
            JsonObject localSubject=obj("id",id,"subject",obj(),"settings",obj("renderer","local","mode","text-to-image",
                    "model","Local.safetensors","route","local","subject_redraw",70));
            JsonObject localIdentity=ProfileRender.refinementModel(remote,localSubject);
            check(!localIdentity.has("subject") && !localIdentity.getAsJsonObject("settings").has("subject_redraw"),
                    "Saved subject data and levels are not part of the refinement model");
            AtomicReference<JsonObject> renderer=new AtomicReference<>();
            try(Studio server=new Studio(root,(spec,input,audio,result,stop,note)->{
                renderer.set(spec.deepCopy());
                BufferedImage out=new BufferedImage(128,128,BufferedImage.TYPE_INT_RGB);
                out.setRGB(0,0,0x2888ca);
                ImageIO.write(out,"png",result.toFile());return null;
            })){
                byte[] pixels=Files.readAllBytes(source);
                String input=str(server.upload("image/png",pixels.length,new ByteArrayInputStream(pixels)),"id","");
                JsonObject request=obj("renderer","comfy","mode","image-to-image","model_profile_id",id,
                        "input_id",input,"prompt","A blue harbor","seed",0,"cfg",5.5,"steps",8,
                        "strength",.45,"width",128,"height",128);
                JsonObject identity=ProfileRender.refinementModel(request,selected);
                check(!identity.has("appearance") && !identity.has("subject") && identity.getAsJsonObject("settings").size()==4,
                        "Identity only");
                reject(server,request,"profile_id",id);
                reject(server,request,"renderer","local");
                reject(server,request,"mode","image-to-video");
                reject(server,request,"color_mix",75);
                reject(server,request,"subject_redraw",33);
                reject(server,request,"checkpoint","Changed.safetensors");
                reject(server,request,"model_profile_id","missing");
                check(renderer.get()==null,"No renderer for invalid requests");
                JsonObject job=server.submit(request);
                String key=str(job,"id","");
                store.remove(id,1);
                long deadline=System.nanoTime()+15000000000L;
                while(!"completed".equals(str(job,"status",""))){
                    check(System.nanoTime()<deadline && !str(job,"status","").matches("failed|cancelled"),"Refinement failed");
                    Thread.sleep(20);job=server.job(key,false);
                }
                JsonObject invoked=renderer.get();
                check(id.equals(str(job,"model_profile_id","")) && !job.has("profile_id"),"Correct history mode");
                JsonObject recipe=job.getAsJsonObject("recipe");
                check("none".equals(str(job,"training","")) && "Study.safetensors".equals(str(recipe,"model","")) &&
                        num(recipe,"steps",-1)==8 && !recipe.has("input_id") && !recipe.has("prompt") &&
                        !recipe.has("color_mix") && !recipe.has("profile_id"),"Independent refinement history");
                recipe.addProperty("steps",77);
                check(num(server.job(key,false).getAsJsonObject("recipe"),"steps",-1)==8,"Read-only history snapshot");
                check("Study.safetensors".equals(str(invoked,"checkpoint","")) && num(invoked,"steps",0)==8 &&
                        num(invoked,"seed",-1)==0 && num(invoked,"width",0)==128 && invoked.get("cfg").getAsDouble()==5.5 &&
                        invoked.get("strength").getAsDouble()==.45,"Model pinned with independent request settings");
                check((ImageIO.read(root.resolve("output/Trinity-"+key+"-1.png").toFile()).getRGB(0,0)&0xffffff)==0x2888ca,
                        "Color training was not reapplied");
                reject(server,request,"model_profile_id",id);
            }
            System.out.println("Refine model binding, independent settings, retained source colors, removal and conflicts passed.");
        }finally{
            if(previous==null)System.clearProperty("trinity.profiles");else System.setProperty("trinity.profiles",previous);
            try(java.util.stream.Stream<Path> files=Files.walk(root)){
                for(Path p:files.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
    }
}