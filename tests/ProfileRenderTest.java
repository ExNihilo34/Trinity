package trinity;

import com.google.gson.*;
import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import static trinity.Util.*;

public final class ProfileRenderTest {
    private static void check(boolean v,String name){if(!v)throw new AssertionError(name);}
    private static JsonObject get(NativeClient c,String key)throws Exception{return c.get("api/"+key).getAsJsonObject();}
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("trinity-profile-flow-");
        String previous=System.setProperty("trinity.profiles",dir.resolve("shared").toString());
        String modelRoot=System.setProperty("trinity.models",dir.resolve("models").toString());
        try{
            Path example=dir.resolve("study.png");
            BufferedImage image=new BufferedImage(128,128,BufferedImage.TYPE_INT_RGB);
            for(int y=0;y<128;y++)for(int x=0;x<128;x++)image.setRGB(x,y,((x+127)<<16)+(x<<8)+10);
            ImageIO.write(image,"png",example.toFile());
            String profile;
            JsonObject settings=obj("mode","text-to-image","renderer","java","seed",0,"width",256,"height",160);
            try(Trinity host=new Trinity(dir.resolve("first"),0)){
                host.start();
                try(NativeClient c=new NativeClient(host.url())){
                    check(num(get(c,"profiles"),"revision",-1)==0,"Clean storage");
                    String id=c.upload(example,false);
                    JsonObject saved=c.post("api/profiles",obj("revision",0,"name","Red sun","settings",settings,"examples",new String[]{id}));
                    check(!saved.toString().contains("appearance") && !saved.toString().contains(id),"Private coefficients and uploads");
                    JsonObject entry=saved.getAsJsonArray("profiles").get(0).getAsJsonObject();
                    profile=str(entry,"id","");
                    check(bool(entry,"trained",false) && profile.length()==32,"Trained model persisted");
                    try{c.post("api/profiles/"+profile+"/preview",obj("width",256,"height",256));
                        throw new AssertionError("Unexpected subject preview for a palette");}
                    catch(Problem expected){check(expected.code==400,"Color profiles have no subject preview");}
                    String preview="api/profiles/"+profile+"/preview";
                    for(JsonObject bad:new JsonObject[]{obj(),obj("color_mix",1,"seed",0),obj("color_mix",-1),
                            obj("color_mix",101),obj("color_mix","50"),obj("color_mix",true),obj("color_mix",3.25)}){
                        try{c.post(preview,bad);throw new AssertionError("Accepted invalid preview input");}
                        catch(Problem expected){check(expected.code==400,"Validate color strength");}
                    }
                    AppearanceModel learned=AppearanceModel.fit(Collections.singletonList(image));
                    String original="";
                    for(int percentage:new int[]{0,37,100}){
                        JsonObject test=c.post(preview,obj("color_mix",percentage));
                        check(test.size()==5 && num(test,"color_mix",-1)==percentage && num(test,"width",0)==384 &&
                                num(test,"height",0)==240,"Only expected preview fields");
                        if(percentage==0)original=str(test,"before_png","");
                        check(original.equals(str(test,"before_png","")),"Constant comparison picture");
                        String result=str(test,"png","");
                        check(result.equals(original)==(percentage==0),"Visible learned changes");
                        BufferedImage src=ImageIO.read(new java.io.ByteArrayInputStream(Base64.getDecoder().decode(original)));
                        BufferedImage out=ImageIO.read(new java.io.ByteArrayInputStream(Base64.getDecoder().decode(result)));
                        check(src.getWidth()==384 && src.getHeight()==240 && out.getWidth()==384 && out.getHeight()==240,"Preview size");
                        BufferedImage expected=learned.transform(src,percentage/100.0);
                        check(Arrays.equals(expected.getRGB(0,0,384,240,null,0,384),
                                out.getRGB(0,0,384,240,null,0,384)),"Exact learned transform");
                        check((src.getRGB(0,235)&0xffffff)==0 && (src.getRGB(383,235)&0xffffff)==0xffffff,"Calibration range");
                    }
                    check(get(c,"profiles").equals(saved),"Preview leaves profile unchanged");
                    check(get(c,"jobs").getAsJsonArray("jobs").size()==0,"No automatic render");
                    JsonObject variant=settings.deepCopy();
                    variant.addProperty("source_profile",profile);variant.addProperty("width",320);
                    JsonObject savedAgain=c.post("api/profiles",obj("revision",1,"name","Same model","settings",variant));
                    JsonObject other=savedAgain.getAsJsonArray("profiles").get(1).getAsJsonObject();
                    check(!bool(other,"trained",true) && !other.toString().contains("source_profile"),"Settings-only copy");
                    check(num(other.getAsJsonObject("settings"),"width",0)==320,"Saved the revised width");
                    try{
                        c.post("api/profiles/"+str(other,"id","")+"/variant",obj("name","No model","revision",2,"settings",settings));
                        throw new AssertionError("Untrained profile presented as trained");
                    }catch(Problem expected){check(expected.code==400,"Only trained profiles have learned variations");}
                    try{c.post("api/profiles/"+str(other,"id","")+"/rename",obj("name","Red SUN","revision",2));
                        throw new AssertionError("Duplicate name accepted");}
                    catch(Problem e){check(e.code==409,"Duplicate profile names rejected");}
                    c.post("api/profiles/"+str(other,"id","")+"/delete",obj("revision",2));
                    SwingUtilities.invokeAndWait(()->{
                        try(NativeDesktop desktop=new NativeDesktop(host.url(),dir)){
                            NativeStudio studio=desktop.studio;studio.applyProfile(entry);
                            JsonObject draft=studio.profileSettings();
                            check(profile.equals(studio.profileId()) && num(draft,"seed",-1)==0 &&
                                    num(draft,"width",0)==256 && str(draft,"renderer","").equals("java"),"Desktop selected the saved model");
                            check(!draft.has("negative_prompt") && !draft.has("prompt"),"Private draft");
                            check(profile.equals(str(draft,"source_profile","")),"Active model retained for new profiles");
                            studio.colorMix.setValue(43);
                            JsonObject mix=obj();studio.bindProfile(mix);
                            check(num(mix,"color_mix",0)==43 && profile.equals(str(mix,"profile_id","")),"Trained mix");
                            studio.detachProfile();check(studio.profileId().isEmpty(),"Detached");
                        }catch(Exception ex){throw new AssertionError(ex);}
                    });
                }
            }
            Files.delete(example);
            try(Trinity host=new Trinity(dir.resolve("second"),0)){
                host.start();
                try(NativeClient c=new NativeClient(host.url())){
                    check(get(c,"profiles").getAsJsonArray("profiles").size()==1,"After restart");
                    JsonObject body=settings.deepCopy();body.addProperty("prompt","A blue mountain lake");
                    body.addProperty("profile_id",profile);
                    body.addProperty("color_mix",101);
                    try{c.post("api/jobs",body);throw new AssertionError("Invalid color mix admitted");}
                    catch(Problem expected){check(expected.code==400,"Color mix validation");}
                    JsonObject color=settings.deepCopy();color.addProperty("color_mix",85);
                    c.post("api/profiles/"+profile+"/settings",obj("revision",3,"settings",color));
                    body.remove("color_mix");
                    String id=str(c.post("api/jobs",body),"id","");
                    JsonObject alternate=color.deepCopy();
                    alternate.addProperty("color_mix",33);
                    JsonObject branched=c.post("api/profiles/"+profile+"/variant",
                            obj("revision",4,"name","Faint red","settings",alternate));
                    JsonObject copy=branched.getAsJsonArray("profiles").get(1).getAsJsonObject();
                    String second=str(copy,"id","");
                    check(!second.equals(profile) && !copy.has("appearance") && num(copy.getAsJsonObject("settings"),"color_mix",-1)==33,
                            "An independent color variation exposes only the chosen settings");
                    JsonObject deleted=c.post("api/profiles/"+profile+"/delete",obj("revision",5));
                    check(deleted.getAsJsonArray("profiles").size()==1,"Removed only original");
                    JsonObject comparison=c.post("api/profiles/"+second+"/preview",obj("color_mix",33));
                    check(!str(comparison,"png","").equals(str(comparison,"before_png","")),"Training survived original deletion");
                    check(c.post("api/profiles/"+second+"/delete",obj("revision",6)).getAsJsonArray("profiles").size()==0,
                            "Remove the remaining variation independently");
                    long deadline=System.nanoTime()+60000000000L;
                    while(true){
                        JsonObject row=get(c,"jobs/"+id);
                        String status=str(row,"status","");
                        if(status.equals("completed")){
                            JsonObject recipe=row.getAsJsonObject("recipe");
                            check("color".equals(str(row,"training","")) && num(recipe,"color_mix",0)==85 &&
                                    num(recipe,"seed",-1)==0 && !recipe.has("appearance"),"Effective history settings survive deletion");
                            break;
                        }
                        check(!status.matches("cancelled|failed") && System.nanoTime()<deadline,str(row,"detail","Job failed"));
                        Thread.sleep(60);
                    }
                    Path output=dir.resolve("second/output/Trinity-"+id+"-1.png");
                    BufferedImage pixels=ImageIO.read(output.toFile());
                    long shift=0;
                    for(int y=0;y<160;y++)for(int x=0;x<256;x++){
                        int rgb=pixels.getRGB(x,y);shift+=(rgb>>16&255)-(rgb&255);
                    }
                    check(shift>256L*160*35,"The queued render retained its learned red palette");
                    try{c.post("api/jobs",body);throw new AssertionError("Missing profile used");}
                    catch(Problem | java.io.IOException expected){}
                }
            }
            System.out.println("Training, profile selection, persistence, pinned render, observed pixels and removal passed.");
        }finally{
            if(previous==null)System.clearProperty("trinity.profiles");else System.setProperty("trinity.profiles",previous);
            if(modelRoot==null)System.clearProperty("trinity.models");else System.setProperty("trinity.models",modelRoot);
            try(java.util.stream.Stream<Path> paths=Files.walk(dir)){
                for(Path p:paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
    }
}
