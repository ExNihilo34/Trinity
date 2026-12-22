package trinity;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import javax.swing.*;
import static trinity.Util.*;

/** Profile updates use synthetic summaries and a loopback fixture. No model, files or rendering. */
public final class NativeProfileSettingsTest {
    private static final String A="11111111111111111111111111111111",B="22222222222222222222222222222222";
    private static final String C="33333333333333333333333333333333";
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static JsonObject row(String renderer,String training,Integer level){
        JsonObject settings=obj("mode","text-to-image","renderer",renderer,"route",renderer,
                "model","java".equals(renderer)?"java":"example.safetensors","width",768,"height",512,
                "steps",20,"cfg",7,"seed",0);
        if(level!=null)settings.addProperty("subject".equals(training)?"subject_redraw":"color_mix",level);
        boolean trained=!"none".equals(training);
        return obj("id",A,"name","Amber case","training",training,"trained",trained,"examples",trained?3:0,"settings",settings);
    }
    private static JsonObject second(){
        JsonObject other=row("java","none",null);other.addProperty("id",B);other.addProperty("name","Other");return other;
    }
    private static JsonObject catalog(int version,JsonObject selected){
        return obj("revision",version,"profiles",new JsonObject[]{second(),selected});
    }
    private static JsonObject settings(JsonObject profile){return profile.getAsJsonObject("settings");}
    private static <T> T onUi(Callable<T> work)throws Exception{
        FutureTask<T> task=new FutureTask<>(work);
        SwingUtilities.invokeAndWait(task);return task.get();
    }
    private static void waitForList(NativeProfiles form)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(System.nanoTime()<until){
            if(onUi(form.list::isEnabled))return;
            Thread.sleep(10);
        }
        throw new AssertionError("Request did not complete");
    }
    private static void layout(Container c){
        c.doLayout();
        for(Component child:c.getComponents())if(child instanceof Container)layout((Container)child);
    }
    private static void paint(NativeProfiles ui,int width,int height){
        ui.root.setSize(width,height);
        for(int i=0;i<4;i++)layout(ui.root);
        BufferedImage image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=image.createGraphics();
        try{ui.root.printAll(g);}finally{g.dispose();}
        for(JButton b:new JButton[]{ui.update,ui.variant,ui.save,ui.rename,ui.delete,ui.use}){
            Rectangle bounds=SwingUtilities.convertRectangle(b.getParent(),b.getBounds(),ui.root);
            check(b.isVisible() && bounds.width>=b.getPreferredSize().width && bounds.x>=0 &&
                    bounds.x+bounds.width<=width && bounds.y>=0 && bounds.y+bounds.height<=height,
                    "Button outside the dialog at "+width+" "+b.getText());
        }
        check(ui.settingsScroll.getViewport().getHeight()>65,"Settings viewport collapsed");
        check(ui.update.getY()+ui.update.getHeight()<=ui.variant.getY() &&
                ui.variant.getY()+ui.variant.getHeight()<=ui.save.getY(),"Overlapping save actions");
    }
    private static void levels(){
        NativeClient inert=new NativeClient("http://127.0.0.1:1/");inert.close();
        NativeStudio studio=new NativeStudio(inert);
        try{
            for(String kind:new String[]{"subject","color"}){
                boolean subject=kind.equals("subject");
                for(Integer level:new Integer[]{null,subject?10:0,subject?85:100}){
                    JsonObject profile=row("local",kind,level);
                    studio.applyProfile(profile);
                    int expected=level==null?(subject?40:100):level;
                    check(studio.colorMix.getValue()==expected,"Restore saved slider or legacy default");
                    JsonObject job=obj();
                    studio.bindProfile(job);
                    check(num(job,subject?"subject_redraw":"color_mix",-1)==expected && job.size()==2,
                            "Keep ordinary job payload");
                    JsonObject draft=studio.profileSettings();
                    check(!draft.has("subject_redraw") && !draft.has("color_mix"),"Do not copy a trained level on Save as new");
                }
            }
            JsonObject plain=row("java","subject",null);
            studio.applyProfile(plain);
            JsonObject job=obj("prompt","Example");studio.bindProfile(job);
            check(job.equals(obj("profile_id",A)),"Java subject has no redraw setting");
            NativeProfiles menu=new NativeProfiles(inert,studio.profileSettings(),p->{});
            studio.connectProfiles(menu);menu.install(catalog(1,plain),A,null);
            check(menu.update.isVisible() && !menu.update.isEnabled() && menu.update.getToolTipText().contains("already"),
                    "No-op update should be disabled");
            check(menu.variant.isEnabled(),"Unchanged settings can still be saved as a trained copy");
            NativeProfiles standalone=new NativeProfiles(inert,obj("mode","text-to-image","renderer","java"),p->{});
            standalone.install(catalog(1,plain),A,null);
            check(!standalone.update.isVisible(),"No update without an active profile");
            check(!standalone.variant.isVisible(),"No trained copy without an active profile");
            JsonObject untrained=row("java","none",null);studio.applyProfile(untrained);
            NativeProfiles basic=new NativeProfiles(inert,studio.profileSettings(),p->{});
            studio.connectProfiles(basic);basic.install(catalog(2,untrained),A,null);
            check(!basic.variant.isVisible() && basic.save.isEnabled(),"Keep plain Save as new for untrained profiles");
        }finally{studio.close();}
    }
    private static void shortcut(NativeProfiles form){
        Object name=form.root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(KeyStroke.getKeyStroke("control U"));
        check(name!=null,"Missing update shortcut");form.root.getActionMap().get(name).actionPerformed(null);
    }
    private static void draft(NativeProfiles ui){
        check(ui.name.getText().equals("Unfinished draft") && ui.samples.size()==1 &&
                ui.samples.firstElement().equals(Paths.get("no-such-training-file.png")),"Draft was disturbed");
        check(ui.training.getSelectedIndex()==1 && !ui.save.isEnabled(),"A one-picture subject draft needs another image");
    }

    private static final class Fixture implements AutoCloseable {
        final HttpServer server;
        final AtomicInteger writes=new AtomicInteger();
        final AtomicInteger creates=new AtomicInteger();
        final AtomicInteger variants=new AtomicInteger();
        final AtomicReference<Throwable> error=new AtomicReference<>();
        final JsonObject original=row("local","subject",68);
        final JsonObject changed=row("local","subject",71);
        final JsonObject saved=row("local","subject",39);
        final JsonObject palette=row("comfy","color",0);
        Fixture()throws Exception{
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/",exchange->{
                JsonObject reply;
                int status=200;
                try{
                    String path=exchange.getRequestURI().toString();
                    check("1".equals(exchange.getRequestHeaders().getFirst("X-Trinity")),"Missing local header");
                    if("GET".equals(exchange.getRequestMethod())){
                        check(path.equals("/api/profiles"),"Only profile refresh is allowed");
                        reply=catalog(5,changed);
                    }else{
                        check(exchange.getRequestMethod().equals("POST"),"Unexpected method");
                        JsonObject input=parse(new InputStreamReader(exchange.getRequestBody(),StandardCharsets.UTF_8));
                        JsonObject s=settings(input);
                        check(!s.has("model") && !s.has("route") && !s.has("prompt") && !s.has("input_id"),"Unexpected private data");
                        if(path.equals("/api/profiles/"+A+"/variant")){
                            int attempt=variants.incrementAndGet();
                            boolean subject=attempt<=3;
                            JsonObject source=subject?original:row("comfy","color",53);
                            JsonObject copy=(subject?saved:palette).deepCopy();
                            copy.addProperty("id",C);copy.addProperty("name","Twilight");
                            JsonObject expected=settings(copy).deepCopy();expected.remove("model");expected.remove("route");
                            check(input.equals(obj("name","Twilight","revision",20,"settings",expected)),
                                    "A variation should only send its new name, revision and editor settings");
                            if(attempt==1){
                                status=409;reply=obj("error","The saved list changed.");
                            }else{
                                if(attempt==2)copy.addProperty("training","none");
                                reply=obj("revision",21,"profiles",new JsonObject[]{copy,second(),source});
                            }
                        }else if(path.equals("/api/profiles")){
                            check(!s.has("subject_redraw") && !s.has("color_mix") &&
                                    A.equals(str(s,"source_profile","")) && input.getAsJsonArray("examples").isEmpty(),
                                    "Save as new must not inherit levels or example IDs");
                            creates.incrementAndGet();JsonObject other=second();other.addProperty("name","Separate");
                            reply=obj("revision",7,"profiles",new JsonObject[]{saved,other});
                        }else{
                            check(path.equals("/api/profiles/"+A+"/settings"),"Unexpected write or upload");
                            int n=writes.incrementAndGet();
                            JsonObject expected=settings(n<=2?saved:palette).deepCopy();
                            expected.remove("model");expected.remove("route");
                            check(input.equals(obj("revision",n==1?4:n==2?5:10,"settings",expected)),
                                    "Only revision and allowed settings are sent");
                            if(n==1){status=409;reply=obj("error","Saved settings changed.");}
                            else if(n==2)reply=catalog(6,saved);
                            else if(n==3){
                                JsonObject wrong=palette.deepCopy();
                                settings(wrong).addProperty("model","unexpected.safetensors");
                                reply=catalog(11,wrong);
                            }else reply=catalog(11,palette);
                        }
                    }
                }catch(Throwable failure){
                    error.set(failure);status=400;reply=obj("error","Fixture rejected request.");
                }
                byte[] bytes=GSON.toJson(reply).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status,bytes.length);
                try(OutputStream out=exchange.getResponseBody()){out.write(bytes);}
            });
            server.start();
        }
        String url(){return "http://127.0.0.1:"+server.getAddress().getPort()+"/";}
        public void close(){
            server.stop(0);
            if(error.get()!=null)throw new AssertionError(error.get());
        }
    }
    private static void updates(Fixture server,NativeClient client)throws Exception{
        NativeStudio app=onUi(()->new NativeStudio(client));
        AtomicBoolean accept=new AtomicBoolean();
        AtomicReference<String> review=new AtomicReference<>();
        NativeProfiles initial=onUi(()->{
            app.applyProfile(server.original);app.colorMix.setValue(39);
            NativeProfiles ui=new NativeProfiles(client,app.profileSettings(),p->{},(title,summary)->{
                check(title.equals("Update saved settings"),"Explicit action");review.set(summary);return accept.get();
            });
            app.connectProfiles(ui);ui.install(catalog(4,server.original),A,null);
            ui.name.setText("Unfinished draft");ui.samples.addElement(Paths.get("no-such-training-file.png"));
            ui.training.setSelectedIndex(1);
            check(ui.update.isEnabled(),"Existing profile update is separate from training requirements");
            paint(ui,632,400);paint(ui,910,630);paint(ui,1360,810);
            ui.filter.setText("Other");check(!ui.update.isEnabled(),"Cannot update hidden active profile");
            ui.list.setSelectedIndex(0);check(!ui.update.isEnabled(),"Cannot update a different profile");
            ui.filter.setText("");ui.list.setSelectedIndex(1);
            shortcut(ui);
            check(review.get().contains("68%") && review.get().contains("39%") && review.get().contains("AI redraw"),
                    "Review must show the level change");
            check(ui.update.isEnabled() && server.writes.get()==0,"Cancel without a write");
            draft(ui);accept.set(true);ui.update.doClick(0);check(!ui.update.isEnabled(),"Disable duplicate updates");
            return ui;
        });
        waitForList(initial);
        onUi(()->{
            draft(initial);check(!initial.update.isEnabled(),"Require refresh after stale server revision");
            initial.refresh();return null;
        });
        waitForList(initial);
        NativeProfiles retry=onUi(()->{
            draft(initial);check(!initial.update.isEnabled() && initial.update.getToolTipText().contains("changed"),
                    "Do not override settings edited since application");
            shortcut(initial);check(server.writes.get()==1,"Shortcut cannot override stale settings");
            app.applyProfile(server.changed);app.colorMix.setValue(39);
            NativeProfiles ui=new NativeProfiles(client,app.profileSettings(),p->{},(title,summary)->true);
            app.connectProfiles(ui);ui.install(catalog(5,server.changed),A,null);
            ui.name.setText("Unfinished draft");ui.samples.addElement(Paths.get("no-such-training-file.png"));
            ui.training.setSelectedIndex(1);
            ui.update.doClick(0);return ui;
        });
        waitForList(retry);
        onUi(()->{
            draft(retry);check(retry.list.getSelectedValue().equals(server.saved) && !retry.update.isEnabled(),
                    "Updated snapshot and stable selection");
            NativeProfiles reopened=new NativeProfiles(client,app.profileSettings(),p->{});
            app.connectProfiles(reopened);reopened.install(catalog(6,server.saved),A,null);
            check(!reopened.update.isEnabled() && reopened.update.getToolTipText().contains("already"),
                    "Studio retained its updated baseline");
            check(app.colorMix.getValue()==39,"No reset of the active form");
            reopened.name.setText("Separate");reopened.save.doClick(0);
            app.close();return null;
        });
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(server.creates.get()==0 && System.nanoTime()<until)Thread.sleep(10);
        check(server.creates.get()==1,"Save as new still works");
        AtomicInteger applied=new AtomicInteger();
        for(int pass=0;pass<2;pass++){
            NativeProfiles palette=onUi(()->{
                JsonObject baseline=row("comfy","color",53);
                JsonObject s=settings(baseline).deepCopy();
                s.addProperty("checkpoint","example.safetensors");s.addProperty("source_profile",A);
                s.addProperty("prompt","Private example draft");s.addProperty("input_id",B);
                NativeProfiles ui=new NativeProfiles(client,s,p->{},(title,summary)->summary.contains("Color mix"));
                ui.editActive(baseline,0,p->applied.incrementAndGet());
                ui.install(catalog(10,baseline),A,null);ui.update.doClick(0);return ui;
            });
            waitForList(palette);
            check(applied.get()==pass,"Ignore replaced models, accept a verified palette");
        }
        check(server.writes.get()==4,"Expected stale, success, bad response and color update");
    }
    private static void variations(Fixture server,NativeClient client)throws Exception{
        AtomicInteger confirmationCount=new AtomicInteger();
        AtomicBoolean accept=new AtomicBoolean();
        AtomicReference<Runnable> insideReview=new AtomicReference<>(()->{});
        for(int pass=1;pass<=4;pass++){
            final int attempt=pass;
            boolean subject=pass<4;
            JsonObject baseline=subject?server.original:row("comfy","color",53);
            NativeProfiles ui=onUi(()->{
                JsonObject draft=settings(baseline).deepCopy();
                draft.addProperty("source_profile",A);draft.addProperty("checkpoint","example.safetensors");
                draft.addProperty("prompt","Unused prompt");draft.addProperty("input_id",B);
                NativeProfiles form=new NativeProfiles(client,draft,p->{throw new AssertionError("Automatically applied a variation");},
                        (action,summary)->{
                            check(action.equals("Save trained variation"),"Explicit variation confirmation");
                            check(summary.contains("Twilight") && summary.contains("Amber case") &&
                                    summary.contains("independent copy") && summary.contains("Deleting the original") &&
                                    summary.contains(subject?"AI redraw 39%":"Color mix 0%") && (!subject || summary.contains("private")) &&
                                    !summary.contains("Unused prompt"),"Review the model, values and training privacy");
                            confirmationCount.incrementAndGet();insideReview.get().run();return accept.get();
                        });
                form.editActive(baseline,subject?39:0,p->{throw new AssertionError("Mutated the active profile");});
                form.install(catalog(20,baseline),A,null);
                check(form.variant.isEnabled(),"Compatible active trained profile");
                if(attempt==1){
                    for(String title:new String[]{"","Amber case"," otHER ","../bad"}){
                        form.name.setText(title);form.variant.doClick(0);
                    }
                    check(confirmationCount.get()==0,"Reject duplicate, blank or invalid names before confirmation");
                    form.samples.addElement(Paths.get("not-an-upload.png"));
                    check(!form.variant.isEnabled(),"No new examples alongside a variation");
                    form.clear.doClick(0);
                    check(form.samples.isEmpty() && form.variant.isEnabled(),"Clear all re-enables variations");
                    form.filter.setText("Other");check(!form.variant.isEnabled(),"No copy hidden by filter");
                    form.list.setSelectedIndex(0);
                    check(!form.variant.isEnabled(),"Never copy the wrong profile");
                    form.filter.setText("");form.list.setSelectedIndex(1);
                    check(form.variant.isEnabled(),"Select the active profile again");
                    form.name.setText("Twilight");
                    form.variant.doClick(0);
                    check(confirmationCount.get()==1 && server.variants.get()==0,"Cancel must not save");
                    accept.set(true);
                    insideReview.set(()->form.name.setText("Changed during review"));
                    form.variant.doClick(0);
                    check(server.variants.get()==0,"Name changed during confirmation");
                    insideReview.set(()->{});
                    form.install(catalog(20,server.changed),A,null);
                    check(!form.variant.isEnabled(),"Changed subject settings must be reviewed first");
                    form.install(catalog(20,baseline),A,null);
                    check(form.variant.isEnabled(),"Original profile restored");
                }
                form.name.setText("  Twilight  ");
                form.variant.doClick(0);form.variant.doClick(0);
                check(!form.variant.isEnabled() && !form.save.isEnabled() && !form.update.isEnabled(),"Block duplicate actions while saving");
                return form;
            });
            waitForList(ui);
            onUi(()->{
                check(server.variants.get()==attempt,"One request per explicit save");
                if(attempt<3){
                    check(!ui.variant.isEnabled() && ui.name.getText().trim().equals("Twilight") &&
                            baseline.equals(ui.list.getSelectedValue()),"Stale or invalid reply must retain the draft");
                }else{
                    JsonObject selected=ui.list.getSelectedValue();
                    check(C.equals(str(selected,"id","")) && "Twilight".equals(str(selected,"name","")) &&
                            ui.name.getText().isEmpty() && !ui.variant.isEnabled(),"Select verified new ID without applying");
                    check(settings(selected).equals(settings(subject?server.saved:server.palette)),"Keep current trained level");
                    ui.list.setSelectedIndex(2);
                    check(ui.list.getSelectedValue().equals(baseline) && ui.variant.isEnabled(),"Original available and active");
                    check(ui.save.getText().equals("Save as new"),"Preserve normal save");
                }
                return null;
            });
        }
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(NativeProfileSettingsTest::levels);
        try(Fixture server=new Fixture();NativeClient client=new NativeClient(server.url())){
            updates(server,client);
            variations(server,client);
        }
        System.out.println("Profile review, trained variations, stale guards, slider persistence, draft safety and layout passed.");
    }
}
