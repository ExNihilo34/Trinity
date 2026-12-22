package trinity;

import com.google.gson.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import static trinity.Util.*;

public final class SubjectRenderTest {
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static void reject(Runnable work){
        try{work.run();throw new AssertionError("Expected rejection");}
        catch(Problem e){check(e.code==400 || e.code==409,"Unexpected rejection");}
    }
    private static void submitInvalid(NativeClient client,JsonObject settings,String key,Object value)throws Exception{
        JsonObject request=settings.deepCopy();
        request.add(key,obj("v",value).get("v"));
        try{client.post("api/jobs",request);throw new AssertionError("Accepted "+key);}
        catch(Problem e){check(e.code==400 || e.code==409,"Rejected invalid job");}
    }
    private static void restore(String key,String previous){
        if(previous==null)System.clearProperty(key);else System.setProperty(key,previous);
    }
    private static void privateDerivatives(NativeClient client,String original)throws Exception{
        JsonObject example=client.post("api/jobs/"+original+"/example",obj());
        check(bool(example,"private_source",false) && !example.has("prompt") && !example.has("path"),
                "Staging a private result reveals no draft or path");
        String sampleId=str(example,"id","");
        JsonObject blocked=obj("mode","image-to-image","renderer","java","prompt","Vivid","width",128,"height",128);
        submitInvalid(client,blocked,"input_id",sampleId);
        client.post("api/profiles/discard",obj("examples",new String[]{sampleId}));
        JsonObject source=client.post("api/jobs/"+original+"/source",obj());
        check(bool(source,"private_source",false),"The saved guide should remain private");
        JsonObject edit=obj("mode","image-to-image","renderer","java","prompt","Vivid","width",128,"height",128,
                "input_id",str(source,"id",""));
        submitInvalid(client,edit,"renderer","comfy");
        WorkerPool pool=WorkerPool.instance();
        String before=pool.profileRoute();
        try{
            pool.mode("auto");
            submitInvalid(client,edit,"renderer","local");
            String child=str(client.post("api/jobs",edit),"id","");
            long deadline=System.nanoTime()+30000000000L;
            while(true){
                JsonObject job=client.get("api/jobs/"+child).getAsJsonObject();
                check(bool(job,"private_source",false) && !job.has("profile_id"),"Inherited protection without a profile");
                String state=str(job,"status","");
                if(state.equals("completed"))break;
                check(!state.matches("failed|cancelled") && System.nanoTime()<deadline,str(job,"detail","Edit failed"));
                Thread.sleep(40);
            }
            JsonObject next=client.post("api/jobs/"+child+"/source",obj());
            check(bool(next,"private_source",false),"Keep protection across edits");
            edit.addProperty("input_id",str(next,"id",""));
            edit.addProperty("mode","image-to-video");
            submitInvalid(client,edit,"renderer","local");
            submitInvalid(client,edit,"renderer","comfy");
            submitInvalid(client,edit,"private_source",false);
        }finally{pool.mode(before);}
    }
    private static BufferedImage preview(JsonObject reply,int width,int height)throws Exception{
        check(reply.size()==4 && num(reply,"width",0)==width && num(reply,"height",0)==height &&
                num(reply,"seed",-1)>=0 && reply.has("png"),"Only dimensions, seed and PNG");
        byte[] bytes=Base64.getDecoder().decode(str(reply,"png",""));
        check(bytes.length<800000,"Bounded guide PNG");
        return ImageIO.read(new java.io.ByteArrayInputStream(bytes));
    }
    private static BufferedImage verifyPreview(NativeClient client,String profile,Path root)throws Exception{
        String route="api/profiles/"+profile+"/preview";
        try{client.get(route);throw new AssertionError("Preview via GET");}
        catch(Problem expected){check(expected.code==405,"Preview requires POST");}
        for(JsonObject invalid:new JsonObject[]{obj(),obj("width",64,"height",63),obj("width",1544,"height",64),
                obj("width",100,"height",128),obj("width","128","height",128),
                obj("width",128,"height",128,"seed",-1),obj("width",128,"height",128,"seed",2147483648L),
                obj("width",128,"height",128,"seed",5.25),obj("width",128,"height",128,"renderer","comfy")}){
            try{client.post(route,invalid);throw new AssertionError("Accepted invalid preview");}
            catch(Problem e){check(e.code==400,"Preview validation");}
        }
        JsonObject wide=client.post(route,obj("width",1536,"height",64,"seed",0));
        BufferedImage tiny=preview(wide,1536,64);
        check(num(wide,"seed",-1)==0 && tiny.getWidth()==480 && tiny.getHeight()==20,"Wide guide and seed zero");
        JsonObject tall=client.post(route,obj("width",768,"height",1536));
        BufferedImage portrait=preview(tall,768,1536);
        check(portrait.getWidth()==240 && portrait.getHeight()==480,"Tall bounded preview");
        check(tall.equals(client.post(route,obj("width",768,"height",1536,"seed",num(tall,"seed",-1)))),"Repeat preview");
        JsonObject small=client.post(route,obj("width",256,"height",256,"seed",7));
        BufferedImage result=preview(small,256,256);
        check(result.getWidth()==256 && result.getHeight()==256,"Do not enlarge small previews");
        check(client.get("api/jobs").getAsJsonObject().getAsJsonArray("jobs").size()==0,"Preview creates no jobs");
        for(String folder:new String[]{"scratch","output"})try(java.util.stream.Stream<Path> files=Files.list(root.resolve(folder))){
            check(!files.findAny().isPresent(),"No private preview artifacts");
        }
        return result;
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("trinity-guide-");
        String profiles=System.setProperty("trinity.profiles",root.resolve("profiles").toString());
        String models=System.setProperty("trinity.models",root.resolve("models").toString());
        try{
            JsonObject settings=obj("mode","text-to-image","renderer","java","width",256,"height",256,"seed",7);
            String profile;
            try(Trinity host=new Trinity(root.resolve("one"),0)){
                host.start();
                try(NativeClient client=new NativeClient(host.url())){
                    JsonArray ids=new JsonArray();
                    for(int i=0;i<3;i++){
                        Path example=root.resolve(i+".png");
                        BufferedImage image=new BufferedImage(180,180,BufferedImage.TYPE_INT_RGB);
                        for(int y=0;y<180;y++)for(int x=0;x<180;x++)
                            image.setRGB(x,y,Math.abs(x-86-4*i)<36 && Math.abs(y-90)<29?0xe85027+i*12:0x264582);
                        ImageIO.write(image,"png",example.toFile());
                        ids.add(client.uploadExample(example));
                        Files.delete(example);
                    }
                    JsonObject reply=client.post("api/profiles",obj("name","Copper block","revision",0,"settings",settings,
                            "examples",ids,"training","subject"));
                    JsonObject row=reply.getAsJsonArray("profiles").get(0).getAsJsonObject();
                    check("subject".equals(str(row,"training","")) && !row.has("subject") && num(row,"examples",0)==3,"Private guide summary");
                    profile=str(row,"id","");
                    SwingUtilities.invokeAndWait(()->{
                        try(NativeDesktop desktop=new NativeDesktop(host.url(),root)){
                            NativeStudio app=desktop.studio;
                            NativeProfiles form=new NativeProfiles(client,settings,app::applyProfile);
                            form.install(reply,"",null);
                            form.training.setSelectedIndex(1);
                            form.samples.addElement(root.resolve("a.png"));form.install(reply,"",null);
                            check(!form.save.isEnabled(),"Need two subject examples");
                            form.samples.addElement(root.resolve("b.png"));form.install(reply,"",null);
                            check(form.save.isEnabled(),"Two examples enable save");
                            app.applyProfile(row);
                            JsonObject body=obj("prompt","Keep this draft private");
                            app.bindProfile(body);
                            check(app.sampleOnly() && !body.has("prompt") && !body.has("color_mix") &&
                                    !body.has("subject_redraw") && app.query().isEmpty(),"No prompt or reference on Java");
                            JsonObject local=row.deepCopy();
                            local.getAsJsonObject("settings").addProperty("renderer","local");
                            local.getAsJsonObject("settings").addProperty("route","local");
                            app.applyProfile(local);
                            app.colorMix.setValue(59);
                            body=obj();app.bindProfile(body);
                            check(!app.sampleOnly() && app.subject() && app.query().isEmpty() &&
                                    num(body,"subject_redraw",0)==59 && !body.has("color_mix"),"Redraw control and no web");
                            app.detachProfile();check(!app.subject(),"Detached subject");
                        }catch(Exception failure){throw new AssertionError(failure);}
                    });
                }
            }
            try(Trinity host=new Trinity(root.resolve("two"),0)){
                host.start();
                try(NativeClient client=new NativeClient(host.url())){
                    BufferedImage guidePixels=verifyPreview(client,profile,root.resolve("two"));
                    String rename="api/profiles/"+profile+"/rename";
                    JsonObject result=client.post(rename,obj("name","  COPPER BLOCK  ","revision",1));
                    JsonObject renamed=result.getAsJsonArray("profiles").get(0).getAsJsonObject();
                    check(num(result,"revision",-1)==2 && "COPPER BLOCK".equals(str(renamed,"name","")) &&
                            profile.equals(str(renamed,"id","")) && !renamed.has("subject"),"Private, stable case-only rename");
                    try{client.post(rename,obj("name","Another name","revision",1));throw new AssertionError("Stale rename");}
                    catch(Problem e){check(e.code==409,"Stale rename rejected");}
                    try{client.post(rename,obj("name","New label","revision",2,"settings",settings));throw new AssertionError("Profile rewrite");}
                    catch(Problem e){check(e.code==400,"Only rename, no other edits");}
                    JsonObject body=settings.deepCopy();body.addProperty("profile_id",profile);
                    submitInvalid(client,body,"mode","image-to-image");
                    submitInvalid(client,body,"renderer","comfy");
                    submitInvalid(client,body,"input_id",profile);
                    submitInvalid(client,body,"width",1600);
                    submitInvalid(client,body,"subject_redraw",40);
                    submitInvalid(client,body,"color_mix",0);
                    String id=str(client.post("api/jobs",body),"id","");
                    client.post("api/profiles/"+profile+"/delete",obj("revision",2));
                    long deadline=System.nanoTime()+30000000000L;
                    while(true){
                        JsonObject job=client.get("api/jobs/"+id).getAsJsonObject();
                        check(!job.has("subject") && !job.has("settings") && !job.toString().contains("directions"),"No coefficients in job");
                        String state=str(job,"status","");
                        if(state.equals("completed")){
                            check(profile.equals(str(job,"profile_id","")),"History retains the profile ID after cleanup");
                            JsonObject recipe=job.getAsJsonObject("recipe");
                            check("subject".equals(str(job,"training","")) && "java".equals(str(recipe,"renderer","")) &&
                                    "java".equals(str(recipe,"model","")) && "java".equals(str(recipe,"route","")) &&
                                    num(recipe,"width",-1)==256 && num(recipe,"seed",-1)==7 && !recipe.has("subject_redraw") &&
                                    !recipe.has("prompt") && !recipe.has("subject"),"Safe and accurate subject settings");
                            check(!NativeStudio.reusable(job) && NativeStudio.displayPrompt(job).equals("Subject variation") &&
                                    str(job,"prompt","?").isEmpty(),"A sample label should never be reused as a prompt");
                            break;
                        }
                        check(!state.matches("failed|cancelled") && System.nanoTime()<deadline,str(job,"detail","Failure"));
                        Thread.sleep(40);
                    }
                    BufferedImage output=ImageIO.read(root.resolve("two/output/Trinity-"+id+"-1.png").toFile());
                    for(int y=0;y<256;y++)for(int x=0;x<256;x++)
                        check(output.getRGB(x,y)==guidePixels.getRGB(x,y),"Seeded sample must match the selected preview");
                    privateDerivatives(client,id);
                    try{client.post("api/profiles/"+profile+"/preview",obj("width",256,"height",256));
                        throw new AssertionError("Deleted guide still accessible");}
                    catch(Problem expected){check(expected.code==404,"Deleted guide unavailable");}
                    check((output.getRGB(128,128)>>16&255)>180 && (output.getRGB(12,12)&255)>100 &&
                            (output.getRGB(128,12)>>16&255)<80,"Recovered learned object and background");
                }
            }
            JsonObject request=obj("mode","text-to-image","renderer","local","poolMode","local","localModel","test");
            JsonObject guide=obj();
            for(Object invalid:new Object[]{9,86,"40",0.5,true})
                reject(()->{JsonObject r=request.deepCopy();r.add("subject_redraw",obj("v",invalid).get("v"));ProfileRender.subjectRequest(r,guide);});
            request.addProperty("subject_redraw",65);
            ProfileRender.subjectRequest(request,guide);
            JsonObject redraw=ProfileRender.redraw(guide,request);
            check("text-to-image".equals(str(request,"mode","")) && "image-to-image".equals(str(redraw,"mode","")) &&
                    redraw.get("strength").getAsDouble()==.65 && str(redraw,"localModel","").equals("test"),"Conditioned model snapshot");
            request.addProperty("poolMode","auto");reject(()->ProfileRender.redraw(guide,request));
            request.addProperty("poolMode","remote");reject(()->ProfileRender.redraw(guide,request));
            System.out.println("Subject example training, restart, private render, native controls, saved pixels and local routing passed.");
        }finally{
            restore("trinity.profiles",profiles);restore("trinity.models",models);
            try(java.util.stream.Stream<Path> files=Files.walk(root)){
                for(Path p:files.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
    }
}