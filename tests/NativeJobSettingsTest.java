package trinity;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import javax.swing.*;
import static trinity.Util.*;

/** Synthetic, read-only history. Catalog checks go to this test's loopback service. */
public final class NativeJobSettingsTest {
    private static final String ID="11111111111111111111111111111111",OTHER="22222222222222222222222222222222";
    private static void check(boolean valid,String reason){if(!valid)throw new AssertionError(reason);}
    private static JsonObject profile(String mode,String engine,String training){
        String model=engine.equals("java")?"java":engine.equals("comfy") && mode.endsWith("-to-video")?"wan":"fog.safetensors";
        JsonObject values=obj("mode",mode,"renderer",engine,"route",engine,"model",model,
                "width",512,"height",512,"steps",24,"cfg",6,"seed",43);
        if(mode.equals("image-to-video")){
            values.addProperty("frames",17);values.addProperty("fps",8);values.addProperty("segments",1);
        }
        if(mode.equals("image-to-image") || mode.equals("video-to-video"))values.addProperty("strength",.45);
        if(mode.equals("video-to-video") && !engine.equals("java"))values.addProperty("ai_restyle",true);
        boolean trained=!training.equals("none");
        return obj("id",ID,"training",training,"trained",trained,"examples",trained?3:0,"settings",values,"name","Seascape");
    }
    private static JsonObject job(JsonObject profile){
        JsonObject s=profile.getAsJsonObject("settings").deepCopy();
        String mode=str(s,"mode",""),training=str(profile,"training",""),engine=str(s,"renderer","");
        s.addProperty("seed",0);s.addProperty("steps",12);s.addProperty("cfg",5.5);
        if(!mode.equals("video-to-video")){s.addProperty("width",640);s.addProperty("height",384);}
        else{s.remove("width");s.remove("height");}
        if(mode.equals("image-to-video")){
            s.addProperty("frames",21);s.addProperty("fps",16);s.addProperty("segments",2);
            if(engine.equals("local"))s.addProperty("strength",.44);
        }
        if(s.has("strength"))s.addProperty("strength",.37);
        if(mode.endsWith("-to-video"))s.addProperty("stabilize",false);
        // Capture with the production history formatter to keep contract checks in sync.
        JsonObject bound=profile.deepCopy();
        if(training.equals("subject")){bound.add("subject",obj());bound.addProperty("subject_redraw",29);}
        if(training.equals("color")){bound.add("appearance",obj());bound.addProperty("color_mix",0);}
        if(engine.equals("local")){s.add("poolModel",s.get("model"));s.add("poolMode",s.get("route"));}
        if(engine.equals("comfy"))s.add("resolvedCheckpoint",s.get("model"));
        if(mode.equals("video-to-video") && engine.equals("java"))s.addProperty("renderer","grade");
        return obj("status","completed","mode",mode,"renderer",str(s,"renderer",""),"recipe",RenderRecipe.capture(s,bound),"profile_id",ID,"training",training,
                "prompt","Old job prompt","id",OTHER);
    }
    private static JTextArea prompt(Container p){
        for(Component c:p.getComponents()){
            if(c instanceof JTextArea && "Describe a scene, lighting and style…".equals(c.getAccessibleContext().getAccessibleName()))return (JTextArea)c;
            if(c instanceof Container){
                JTextArea result=prompt((Container)c);
                if(result!=null)return result;
            }
        }
        return null;
    }
    private static void checkStudio(){
        NativeClient client=new NativeClient("http://127.0.0.1:1/");client.close();
        NativeStudio studio=new NativeStudio(client);
        try{
            JsonObject saved=profile("text-to-image","local","subject");
            JsonObject original=saved.deepCopy(),prior=job(saved);
            JTextArea text=prompt(studio.root);text.setText("Current draft");
            check(studio.loadRecipe(prior,saved),"Full subject profile should be available");
            check(saved.equals(original),"Saved profile was mutated");
            check(text.getText().equals("Current draft") && studio.subject() && !studio.busy() && studio.query().isEmpty(),"Draft or search changed");
            JsonObject settings=studio.profileSettings();
            check(num(settings,"width",0)==640 && num(settings,"height",0)==384 && num(settings,"seed",-1)==0 &&
                    num(settings,"steps",0)==12 && settings.get("cfg").getAsDouble()==5.5,"Did not restore job values");
            JsonObject next=obj();studio.bindProfile(next);
            check(next.equals(obj("profile_id",ID,"subject_redraw",29)),"Wrong subject level");
            NativeProfiles menu=new NativeProfiles(client,settings,row->{});
            studio.connectProfiles(menu);menu.install(obj("revision",1,"profiles",new JsonObject[]{original}),ID,null);
            check(menu.update.isEnabled(),"Latest saved profile should stay the update baseline");
            for(String key:new String[]{"mode","renderer","route","model"}){
                JsonObject other=saved.deepCopy();other.getAsJsonObject("settings").addProperty(key,"different");
                check(!studio.loadRecipe(prior,other),"Accepted mismatched "+key);
            }
            for(String key:new String[]{"id","training"}){
                JsonObject other=saved.deepCopy();other.addProperty(key,"different");
                check(!studio.loadRecipe(prior,other),"Accepted mismatched "+key);
            }
            JsonObject malformed=prior.deepCopy();malformed.getAsJsonObject("recipe").addProperty("width",90000);
            check(!studio.loadRecipe(malformed,saved),"Applied invalid size");
            check(studio.profileSettings().equals(settings),"A rejected load changed the draft");
            JsonObject reference=profile("image-to-image","local","subject");
            check(!studio.loadRecipe(job(reference),saved),"Restored a converted workflow");
            JsonObject color=profile("text-to-image","comfy","color");
            check(!studio.loadRecipe(job(profile("image-to-image","comfy","color")),color),"Web-converted image workflow");
            check(studio.loadRecipe(job(color),color) && studio.colorMix.getValue()==0,"Could not restore 0% color");
            check(text.getText().equals("Current draft") && !studio.busy(),"Prompt changed after switch");
            JsonObject motion=profile("image-to-video","local","none");
            check(studio.loadRecipe(job(motion),motion),"Load animation");
            settings=studio.profileSettings();
            check(num(settings,"frames",0)==21 && num(settings,"fps",0)==16 && num(settings,"segments",0)==2 &&
                    !bool(settings,"stabilize",true) && settings.get("strength").getAsDouble()==.37,"Animation values");
            for(String engine:new String[]{"java","local","comfy"}){
                JsonObject video=profile("video-to-video",engine,"none");
                check(studio.loadRecipe(job(video),video),"Video "+engine);
                settings=studio.profileSettings();
                check(settings.get("strength").getAsDouble()==.37 && !bool(settings,"stabilize",true)
                        && !settings.has("seed") && !settings.has("width") && engine.equals(str(settings,"renderer",""))
                        && bool(settings,"ai_restyle",false)!=engine.equals("java"),"Video settings "+engine);
            }
            JsonObject result=obj("id",OTHER,"renderer","java","status","completed","private_source",true,
                    "seed",31,"results",new JsonObject[]{obj("kind","image")});
            studio.display(result,new BufferedImage(64,64,BufferedImage.TYPE_INT_RGB));studio.reuse(1,()->true);
            text.setText("Use this picture");
            JsonObject edit=profile("image-to-image","comfy","none");
            check(studio.privateSource() && !studio.loadRecipe(job(edit),edit),"Shared private source");
            edit=profile("image-to-image","local","none");
            check(studio.loadRecipe(job(edit),edit) && studio.privateSource() && text.getText().equals("Use this picture"),
                    "Existing source and prompt should be retained");
            WorkerPool.instance().mode("auto");
            check(!studio.loadRecipe(job(edit),edit),"Accepted changed route");
        }finally{WorkerPool.instance().mode("local");studio.close();}
    }
    private static void layout(Container view){
        view.doLayout();
        for(Component child:view.getComponents())if(child instanceof Container)layout((Container)child);
    }
    private static void edt(Runnable action)throws Exception{SwingUtilities.invokeAndWait(action);}
    private static void until(BooleanSupplier ready)throws Exception{
        AtomicBoolean done=new AtomicBoolean();
        long stop=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        do{
            edt(()->done.set(ready.getAsBoolean()));
            if(done.get())return;
            Thread.sleep(15);
        }while(System.nanoTime()<stop);
        throw new AssertionError("Profile check did not finish");
    }
    private static void display(NativeJobSettings form){
        for(int width:new int[]{440,720}){
            form.root.setSize(width,365);
            for(int i=0;i<4;i++)layout(form.root);
            BufferedImage image=new BufferedImage(width,365,BufferedImage.TYPE_INT_RGB);
            Graphics2D g=image.createGraphics();
            try{form.root.printAll(g);}finally{g.dispose();}
            for(JButton b:new JButton[]{form.refresh,form.dismiss,form.load}){
                Rectangle bounds=SwingUtilities.convertRectangle(b.getParent(),b.getBounds(),form.root);
                check(bounds.width>=b.getPreferredSize().width && bounds.x>=0 && bounds.x+bounds.width<=width
                        && bounds.y+bounds.height<=365,"Clipped control "+b.getText());
            }
            check(form.details.getWidth()>320 && form.details.getHeight()>110,"Settings viewport");
        }
        String summary=form.details.getText();
        check(summary.contains("fog.safetensors") && summary.contains("Local only") && summary.contains("29%")
                && !summary.contains("Old job prompt") && !summary.contains(ID),"Incorrect disclosure");
    }
    public static void main(String[] args)throws Exception{
        edt(NativeJobSettingsTest::checkStudio);
        JsonObject saved=profile("text-to-image","local","subject"),prior=job(saved);
        AtomicReference<JsonObject> current=new AtomicReference<>(saved),loaded=new AtomicReference<>();
        AtomicBoolean fail=new AtomicBoolean(),unexpected=new AtomicBoolean();
        AtomicInteger calls=new AtomicInteger();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            try{
                if(!exchange.getRequestMethod().equals("GET") || !exchange.getRequestURI().getPath().equals("/api/profiles"))unexpected.set(true);
                JsonObject row=current.get();
                JsonObject catalog=obj("revision",calls.incrementAndGet(),"profiles",row==null?new JsonObject[0]:new JsonObject[]{row});
                byte[] bytes=catalog.toString().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(fail.get()?503:200,bytes.length);exchange.getResponseBody().write(bytes);
            }finally{exchange.close();}
        });
        server.start();
        try(NativeClient client=new NativeClient("http://127.0.0.1:"+server.getAddress().getPort()+"/")){
            AtomicReference<NativeJobSettings> window=new AtomicReference<>();
            edt(()->{
                for(boolean refinement:new boolean[]{false,true}){
                    JsonObject readOnly=prior.deepCopy();readOnly.remove("profile_id");
                    if(refinement)readOnly.addProperty("model_profile_id",ID);
                    NativeJobSettings inspect=new NativeJobSettings(client,readOnly,()->"",loaded::set);
                    inspect.start();check(!inspect.load.isEnabled() && !inspect.refresh.isEnabled(),"No attached profile");
                    inspect.close();
                }
                NativeJobSettings form=new NativeJobSettings(client,prior,()->"",loaded::set);
                display(form);window.set(form);form.start();
            });
            NativeJobSettings form=window.get();
            until(form.load::isEnabled);
            check(loaded.get()==null && calls.get()==1,"Automatic restore or query");
            JsonObject renamed=saved.deepCopy();renamed.addProperty("name","New profile name");current.set(renamed);
            edt(()->form.load.doClick(0));until(form.load::isEnabled);
            check(loaded.get()==null,"Changed profile silently loaded");
            current.set(null);edt(()->form.load.doClick(0));until(form.refresh::isEnabled);
            edt(()->check(!form.load.isEnabled(),"Deleted profile loaded"));
            current.set(saved);fail.set(true);edt(()->form.refresh.doClick(0));until(form.refresh::isEnabled);
            edt(()->check(!form.load.isEnabled(),"Server error must disable loading"));
            fail.set(false);edt(()->form.refresh.doClick(0));until(form.load::isEnabled);
            edt(()->{
                Object action=form.root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(KeyStroke.getKeyStroke("control ENTER"));
                form.root.getActionMap().get(action).actionPerformed(null);
            });
            until(()->loaded.get()!=null);
            check(loaded.get().equals(saved) && !unexpected.get(),"Should only read the catalog and deliver its latest row");
            loaded.set(null);
            edt(()->{
                NativeJobSettings closed=new NativeJobSettings(client,prior,()->"",loaded::set);
                window.set(closed);closed.start();
            });
            until(()->window.get().load.isEnabled());
            int previous=calls.get();
            edt(()->{
                window.get().load.doClick(0);
                Object close=window.get().root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(KeyStroke.getKeyStroke("ESCAPE"));
                window.get().root.getActionMap().get(close).actionPerformed(null);
            });
            until(()->calls.get()>previous);
            Thread.sleep(100);
            edt(()->check(!window.get().load.isEnabled() && loaded.get()==null,"Closed review applied a delayed response"));
        }finally{server.stop(0);}
        System.out.println("Job settings, catalog checks, private media, training, draft restoration and review-only cases passed.");
    }
}
