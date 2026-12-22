package trinity;

import com.google.gson.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static trinity.Util.*;

/** All resources are temporary and synthetic. Does not contact a real renderer. */
public final class ProfileSettingsTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void reject(NativeClient client,String path,JsonObject settings,int revision,int expected)throws Exception{
        try{
            client.post(path,obj("revision",revision,"settings",settings));
            throw new AssertionError("Unexpected profile edit");
        }catch(Problem e){check(e.code==expected,"Unexpected rejection code "+e.code);}
    }
    private static JsonObject first(JsonObject reply){return reply.getAsJsonArray("profiles").get(0).getAsJsonObject();}
    private static JsonObject video(JsonObject state){
        for(JsonElement element:state.getAsJsonArray("workflows")){
            JsonObject workflow=element.getAsJsonObject();
            if("video-to-video".equals(str(workflow,"mode","")))return workflow;
        }
        throw new AssertionError("Missing video workflow");
    }
    private static void restyleHealth(ModelProfiles store,NativeClient client)throws Exception{
        // A synthetic checkpoint outside the installed-model catalog is deliberately unavailable.
        JsonObject setup=obj("mode","video-to-video","renderer","local","ai_restyle",true,"strength",.35,
                "model","test-absent.safetensors","route","local","width",512,"height",512,"steps",12,"cfg",7);
        JsonObject saved=store.save(obj("name","Video example","revision",num(store.list(),"revision",-1),
                "settings",setup),Collections.emptyList());
        JsonArray rows=saved.getAsJsonArray("profiles");
        String id=str(rows.get(rows.size()-1).getAsJsonObject(),"id","");
        JsonObject health=client.get("api/profiles/"+id+"/health").getAsJsonObject();
        JsonObject offline=video(health);
        check(!bool(health.getAsJsonObject("engine"),"online",true) && !bool(offline,"ai_restyle",true)
                && bool(offline,"ready",false) && !bool(offline,"blocked",true),
                "Offline profile must explicitly disable AI restyling but allow full-length grading");
        check(Trinity.VERSION.equals(str(health,"version","")) && health.has("disk_free_mb"),
                "Selecting a profile must keep the Studio health fields");

        // Simulate the pinned renderer becoming ready. No local model or GPU is needed.
        JsonObject ready=obj("engine",obj("online",true),"workflows",new JsonObject[]{
                obj("mode","video-to-video","ready",true,"detail","Selected model available")});
        JsonObject online=video(Studio.describeHealth(ready,"local",1000));
        check(bool(online,"ai_restyle",false) && "Selected model available".equals(str(online,"detail","")),
                "A ready saved model must enable the desktop and browser restyle controls");
        check(!bool(video(client.get("api/java").getAsJsonObject()),"ai_restyle",true),
                "Built-in grading alone must never advertise AI restyle");
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("model-edit-");
        Path shared=root.resolve("profiles");
        String old=System.setProperty("trinity.profiles",shared.toString());
        String models=System.setProperty("trinity.models",root.resolve("empty").toString());
        try{
            ModelProfiles store=new ModelProfiles(shared);
            List<Path> images=new ArrayList<>();
            for(int i=0;i<3;i++){
                BufferedImage picture=new BufferedImage(112,112,BufferedImage.TYPE_INT_RGB);
                for(int y=0;y<112;y++)for(int x=0;x<112;x++)
                    picture.setRGB(x,y,Math.abs(x-54-i*2)<30 && Math.abs(y-58)<36?0xe25121+i*8:0x192950);
                Path file=root.resolve(i+".png");
                ImageIO.write(picture,"png",file.toFile());images.add(file);
            }
            JsonObject initial=obj("mode","text-to-image","renderer","local","model","example.safetensors","route","local",
                    "seed",21,"width",256,"height",256,"steps",14,"cfg",7);
            JsonObject saved=store.save(obj("name","Copper sign","training","subject","revision",0,"settings",initial),images);
            String id=str(first(saved),"id","");
            JsonObject learned=store.lookup(id).getAsJsonObject("subject");
            for(Path file:images)Files.delete(file);
            String path="api/profiles/"+id+"/settings";
            JsonObject updated=obj("mode","text-to-image","renderer","local","width",512,"height",320,
                    "seed",0,"steps",30,"cfg",6.5,"subject_redraw",61);
            try(Trinity host=new Trinity(root.resolve("run"),0)){
                host.start();
                try(NativeClient c=new NativeClient(host.url())){
                    try{c.get(path);throw new AssertionError("Settings edited by GET");}
                    catch(Problem e){check(e.code==405,"Require explicit POST");}
                    for(String key:new String[]{"model","route","source_profile","checkpoint","input_id","prompt","training","examples","color_mix"}){
                        JsonObject bad=updated.deepCopy();bad.addProperty(key,"invalid");reject(c,path,bad,1,400);
                    }
                    for(Object n:new Object[]{0,9,86,500,33.2,"30",false}){
                        JsonObject bad=updated.deepCopy();bad.add("subject_redraw",obj("n",n).get("n"));reject(c,path,bad,1,400);
                    }
                    JsonObject different=updated.deepCopy();different.addProperty("renderer","java");reject(c,path,different,1,409);
                    different=updated.deepCopy();different.addProperty("mode","image-to-image");reject(c,path,different,1,409);
                    check(store.list().equals(saved),"Rejected changes never mutate the store");
                    JsonObject next=c.post(path,obj("revision",1,"settings",updated));
                    JsonObject row=first(next),s=row.getAsJsonObject("settings");
                    check(num(next,"revision",-1)==2 && !row.has("subject") && !row.has("appearance") &&
                            "Copper sign".equals(str(row,"name","")) && id.equals(str(row,"id","")) &&
                            num(row,"examples",0)==3,"Only the requested settings changed");
                    check(num(s,"subject_redraw",-1)==61 && num(s,"seed",-1)==0 &&
                            num(s,"width",-1)==512 && s.get("cfg").getAsDouble()==6.5 &&
                            "example.safetensors".equals(str(s,"model","")) && "local".equals(str(s,"route","")),
                            "Exact model and route survive offline editing");
                    reject(c,path,updated,1,409);
                    check(store.list().equals(next),"Stale update kept the new version");
                    updated.remove("seed");updated.addProperty("subject_redraw",10);
                    JsonObject original=c.post(path,obj("revision",2,"settings",updated));
                    String route="api/profiles/"+id+"/variant";
                    JsonObject alternative=updated.deepCopy();
                    alternative.addProperty("subject_redraw",80);
                    alternative.addProperty("seed",0);
                    JsonObject request=obj("revision",3,"name","Bright copper","settings",alternative);
                    try{c.get(route);throw new AssertionError("Variant via GET");}
                    catch(Problem e){check(e.code==405,"Variant requires POST");}
                    for(String field:new String[]{"examples","training","prompt","subject","model","source_profile","route"}){
                        JsonObject bad=request.deepCopy();
                        bad.addProperty(field,"no");
                        try{c.post(route,bad);throw new AssertionError("Unexpected variant fields");}
                        catch(Problem e){check(e.code==400,"Reject extra variant fields");}
                    }
                    for(String field:new String[]{"model","route","prompt","checkpoint","color_mix"}){
                        JsonObject bad=request.deepCopy();
                        bad.getAsJsonObject("settings").addProperty(field,"no");
                        try{c.post(route,bad);throw new AssertionError("Unexpected variant settings");}
                        catch(Problem e){check(e.code==400,"Reject changed identity and invalid settings");}
                    }
                    JsonObject duplicate=request.deepCopy();duplicate.addProperty("name","copper SIGN");
                    try{c.post(route,duplicate);throw new AssertionError("Duplicate variant name");}
                    catch(Problem e){check(e.code==409,"Variant name conflict");}
                    check(store.list().equals(original),"Bad variations cannot change the store");
                    JsonObject made=c.post(route,request);
                    JsonObject added=made.getAsJsonArray("profiles").get(1).getAsJsonObject();
                    String variant=str(added,"id","");
                    check(num(added,"guide_width",0)==120 && num(added,"guide_height",0)==120 &&
                            !added.getAsJsonObject("settings").has("guide_width"),"A variation retains the learned aspect independently of output size");
                    check(!id.equals(variant) && variant.length()==32 && first(original).equals(first(made)) &&
                            !added.has("subject") && !added.has("appearance") && num(added,"examples",0)==3 &&
                            str(added,"training","").equals("subject") && num(made,"revision",0)==4,
                            "A variation adds exactly one new private model");
                    JsonObject detail=new ModelProfiles(shared).lookup(variant);
                    JsonObject configuration=detail.getAsJsonObject("settings");
                    check(learned.equals(detail.get("subject")) && num(configuration,"subject_redraw",-1)==80 &&
                            num(configuration,"seed",-1)==0 && "local".equals(str(configuration,"route","")) &&
                            "example.safetensors".equals(str(configuration,"model","")),"Independent model and settings after restart");
                    request.addProperty("name","Stale variant");
                    try{c.post(route,request);throw new AssertionError("Stale variant");}
                    catch(Problem e){check(e.code==409,"Stale variant rejected");}
                    check(store.list().equals(made),"No side effects on stale variant");
                    c.post("api/profiles/"+variant+"/delete",obj("revision",4));
                    check(first(store.list()).equals(first(original)),"Deletion kept the original");
                    restyleHealth(store,c);
                }
            }
            JsonObject reopened=new ModelProfiles(shared).lookup(id);
            check(learned.equals(reopened.get("subject")) && !reopened.getAsJsonObject("settings").has("seed") &&
                    num(reopened.getAsJsonObject("settings"),"subject_redraw",-1)==10,"Learning survives restart and random seed");
            System.out.println("Profile settings, offline model binding, private guide, concurrency, ranges and video restyle health passed.");
        }finally{
            if(old==null)System.clearProperty("trinity.profiles");else System.setProperty("trinity.profiles",old);
            if(models==null)System.clearProperty("trinity.models");else System.setProperty("trinity.models",models);
            try(java.util.stream.Stream<Path> files=Files.walk(root)){
                for(Path p:files.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
    }
}
