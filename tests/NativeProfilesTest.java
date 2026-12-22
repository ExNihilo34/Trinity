package trinity;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.atomic.*;
import javax.imageio.ImageIO;
import javax.swing.*;
import static trinity.Util.*;

/** Synthetic, loopback-only profile tests. No real models, settings or example images. */
public final class NativeProfilesTest {
    private static final String A="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", B="bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final JsonObject SETTINGS=obj("mode","text-to-image","renderer","local","width",768,
            "height",512,"steps",24,"cfg",6.5,"seed",0);
    private static void check(boolean condition,String error){
        if(!condition)throw new AssertionError(error);
    }
    private static JsonObject row(String id,String name,int n){
        JsonObject s=SETTINGS.deepCopy();
        s.addProperty("route","remote");s.addProperty("model","sd_xl_base_1.0.safetensors");
        return obj("id",id,"name",name,"trained",n>0,"examples",n,"settings",s);
    }
    private static JsonObject catalog(int revision,JsonObject... profiles){
        return obj("revision",revision,"profiles",profiles);
    }
    private static void layout(Container parent){
        parent.doLayout();
        for(Component c:parent.getComponents())if(c instanceof Container)layout((Container)c);
    }
    private static void paint(NativeProfiles form,int width,int height){
        form.root.setSize(width,height);
        for(int i=0;i<4;i++)layout(form.root);
        BufferedImage screenshot=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics=screenshot.createGraphics(), smooth=NativeTheme.smooth(graphics);
        try{form.root.printAll(smooth);}finally{smooth.dispose();graphics.dispose();}
        // Java 8 can paint a cell's dark background without laying out the
        // child labels. Check for actual light text inside both row borders.
        for(int row=0;row<2;row++){
            Rectangle box=SwingUtilities.convertRectangle(form.list,form.list.getCellBounds(row,row),form.root);
            int ink=0;
            for(int x=box.x+7;x<box.x+box.width-7;x++)for(int y=box.y+5;y<box.y+box.height-5;y++){
                int rgb=screenshot.getRGB(x,y);
                if(((rgb>>>8)&255)>145 && (rgb&255)>175)ink++;
            }
            check(ink>40,"Profile label missing at "+width);
        }
        boolean editing=form.renameField.isEnabled();
        JButton[] buttons=editing?new JButton[]{form.confirmRename,form.cancelRename}:
                new JButton[]{form.save,form.use,form.rename,form.delete,form.choose};
        for(JButton b:buttons){
            Rectangle box=SwingUtilities.convertRectangle(b.getParent(),b.getBounds(),form.root);
            check(box.width>=b.getPreferredSize().width && box.x>=0 && box.x+box.width<=width,
                    "Button does not fit at "+width+" · "+b.getText()+" "+box);
        }
        if(editing)check(form.renameField.getWidth()>=108 && form.renameField.getHeight()>=28,"Rename field too narrow");
        check(form.name.getWidth()>190 && form.list.getWidth()>180,"Editor and list fit");
        check(form.filter.getWidth()>=135 && form.filter.getHeight()>=23,"Visible quick filter");
        if(width==648)check(form.settingsScroll.getVerticalScrollBar().isVisible(),"Compact settings scroll");
        String preview=System.getProperty("trinity.profileTestPreview");
        if(preview!=null)try{ImageIO.write(screenshot,"png",Paths.get(preview,"profiles-"+width+".png").toFile());}
        catch(IOException error){throw new AssertionError(error);}
    }
    private static void components(){
        JsonObject inherited=SETTINGS.deepCopy();
        inherited.addProperty("source_profile",B);
        inherited.add("appearance",obj("example",true));
        NativeProfiles ui=new NativeProfiles(null,inherited,p->{});
        check(NativeProfiles.describe(inherited).contains("Same model as active profile"),"Explain model inheritance");
        JsonObject clean=NativeProfiles.filtered(inherited);
        check(B.equals(str(clean,"source_profile","")) && !clean.has("appearance"),"Identity only, without learned colors");
        check(NativeProfiles.filtered(obj("source_profile","../bad"))==null,"Reject a malformed inheritance ID");
        check(!ui.save.isEnabled(),"Await revision before saving");
        JsonObject plain=row(A,"Winter light",0), trained=row(B,"Evening palette",3);
        ui.install(catalog(4,plain,trained),B,null);
        check(ui.list.getSelectedIndex()==1 && ui.use.isEnabled(),"Reselect stable ID");
        check(NativeProfiles.describe(trained.getAsJsonObject("settings")).contains("Helpers only"),"Helper route");
        String movie=NativeProfiles.describe(obj("mode","video-to-video","renderer","comfy","ai_restyle",true));
        check(movie.contains("AI restyle") && !movie.contains("0 × 0"),"Video uses no fabricated dimensions");
        ui.name.setText("Keep this draft");ui.samples.addElement(Paths.get("example.png"));
        ui.install(catalog(5,trained,plain),B,null);
        check(ui.name.getText().equals("Keep this draft") && ui.samples.size()==1,"Refresh keeps draft");
        check(ui.list.getSelectedIndex()==0,"Selection retained on reorder");
        paint(ui,648,440);paint(ui,910,630);paint(ui,1350,770);
        ui.install(catalog(6,row("../bad","Invalid",0)),"",null);
        check(ui.list.getModel().getSize()==2 && ui.samples.size()==1,"Bad response kept the previous view");
        ui.install(catalog(6,plain),"",null);
        check(!ui.save.isEnabled() && !ui.use.isEnabled() && !ui.delete.isEnabled(),"A removed profile cannot redirect actions");
        ui.list.setSelectedIndex(0);
        check(ui.use.isEnabled(),"An explicit selection still works");
        NativeProfiles video=new NativeProfiles(null,obj("mode","image-to-video","renderer","comfy"),p->{});
        video.install(catalog(0),"",null);
        check(!video.choose.isEnabled() && video.save.isEnabled(),"Training only for stills");
        NativeProfiles invalid=new NativeProfiles(null,null,p->{});
        invalid.install(catalog(1,plain),"",null);
        check(!invalid.save.isEnabled() && invalid.use.isEnabled(),"Saved profiles work without valid current settings");
        AtomicReference<JsonObject> chosen=new AtomicReference<>();
        NativeProfiles consumer=new NativeProfiles(null,SETTINGS,chosen::set,(title,message)->false);
        consumer.install(catalog(2,plain,trained),B,null);
        consumer.name.setText("In progress");
        consumer.use.doClick(0);
        check(chosen.get()==null && consumer.name.getText().equals("In progress"),"Respect refusal to discard draft");
        consumer.name.setText("");
        consumer.use.doClick(0);
        check(chosen.get().equals(trained),"Apply includes trained metadata and settings");
        chosen.get().getAsJsonObject("settings").addProperty("seed",23);
        check(num(consumer.list.getSelectedValue().getAsJsonObject("settings"),"seed",-1)==0,"Apply is an independent snapshot");
    }
    private static void awaitIdle(NativeProfiles form)throws Exception{
        for(int i=0;i<250;i++){
            AtomicBoolean done=new AtomicBoolean();
            SwingUtilities.invokeAndWait(()->done.set(form.save.isEnabled()));
            if(done.get())return;
            Thread.sleep(20);
        }
        throw new AssertionError("Profile response timed out");
    }
    private static void key(NativeProfiles form,String stroke){
        Object action=form.root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(KeyStroke.getKeyStroke(stroke));
        check(action!=null,"Missing keyboard action for "+stroke);
        form.root.getActionMap().get(action).actionPerformed(null);
    }
    private static boolean hasLabel(Container root,String text){
        for(Component c:root.getComponents()){
            if(c instanceof JLabel && text.equals(((JLabel)c).getText()))return true;
            if(c instanceof Container && hasLabel((Container)c,text))return true;
        }
        return false;
    }
    private static void sampleKey(NativeProfiles ui,String stroke){
        Object key=ui.files.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke(stroke));
        check(key!=null,"Missing image shortcut "+stroke);
        ui.files.getActionMap().get(key).actionPerformed(null);
    }
    private static void sampleSelection(){
        NativeProfiles ui=new NativeProfiles(null,SETTINGS,p->{throw new AssertionError("Applied a saved profile");});
        JsonObject saved=row(A,"Hills",0);
        ui.install(catalog(4,saved,subject("Copper case")),A,null);
        ui.name.setText("Separate draft");
        Path a=Paths.get("one","a.png"),b=Paths.get("two","a.png"),c=Paths.get("c.png"),
                d=Paths.get("d.png"),e=Paths.get("e.png");
        for(Path path:new Path[]{a,b,c,d,e})ui.samples.addElement(path);
        ui.training.setSelectedIndex(1);
        check(!ui.remove.isEnabled() && ui.clear.isEnabled() && !ui.first.isEnabled(),"Disable selection actions until highlighted");
        for(int width:new int[]{648,910,1350}){
            paint(ui,width,width==648?440:630);
            ui.settingsScroll.getVerticalScrollBar().setValue(Integer.MAX_VALUE);
            for(JButton action:new JButton[]{ui.remove,ui.clear,ui.first}){
                Rectangle box=SwingUtilities.convertRectangle(action.getParent(),action.getBounds(),ui.root);
                check(box.width>=action.getPreferredSize().width && box.x>=width/2 && box.x+box.width<=width,
                        "Training image control clipped "+action.getText()+" at "+width);
            }
        }
        ui.files.setSelectedIndices(new int[]{1,3});
        check(ui.remove.isEnabled() && !ui.first.isEnabled(),"Multiple selection actions");
        check(hasLabel(ui.root,"5 of 12  ·  2 highlighted"),"Report selections even outside the visible image list");
        key(ui,"F2");sampleKey(ui,"DELETE");
        check(ui.samples.size()==5 && !ui.remove.isEnabled() && !ui.clear.isEnabled(),"Image draft locked during rename");
        key(ui,"ESCAPE");ui.remove.doClick(0);
        check(ui.samples.size()==3 && ui.samples.get(0).equals(a) && ui.samples.get(1).equals(c) && ui.samples.get(2).equals(e),
                "Noncontiguous removal must preserve other images and order");
        sampleKey(ui,"DELETE");check(ui.samples.size()==3,"Delete should not remove unrelated files after a change");
        ui.files.setSelectedIndex(2);sampleKey(ui,"alt HOME");
        check(ui.samples.get(0).equals(e) && ui.samples.get(1).equals(a) && ui.samples.get(2).equals(c),
                "Choose subject framing without losing order");
        JLabel item=(JLabel)ui.files.getCellRenderer().getListCellRendererComponent(ui.files,e,0,true,true);
        check(item.getText().startsWith("1") && item.getText().contains("Framing") && item.getText().contains("e.png"),"First image label");
        sampleKey(ui,"DELETE");
        check(ui.samples.size()==2 && ui.samples.get(0).equals(a) && ui.save.isEnabled(),"First image removal");
        ui.files.setSelectedIndex(1);sampleKey(ui,"DELETE");
        check(ui.samples.size()==1 && !ui.save.isEnabled(),"Enforce minimum subject images after removal");
        ui.training.setSelectedIndex(0);
        check(ui.save.isEnabled() && !ui.first.isEnabled(),"Single color example");
        ui.clear.doClick(0);
        check(ui.samples.isEmpty() && !ui.clear.isEnabled() && !ui.remove.isEnabled() && ui.save.isEnabled(),"Clear all images");
        check(ui.name.getText().equals("Separate draft") && saved.equals(ui.list.getSelectedValue()),"Changed unrelated profile state");
    }
    private static void searchAcrossFields(){
        NativeProfiles ui=new NativeProfiles(null,SETTINGS,p->{throw new AssertionError("Filtering applied a profile");});
        JsonObject sun=row(A,"Café d'été",3),shore=subject("Piñata – Côte"),wide=row("cccccccccccccccccccccccccccccccc","Café loft",0);
        JsonObject color=sun.getAsJsonObject("settings"),subject=shore.getAsJsonObject("settings"),interior=wide.getAsJsonObject("settings");
        color.addProperty("model","v1-5-pruned-emaonly-fp16.safetensors");
        color.addProperty("width",1024);color.addProperty("height",768);
        subject.addProperty("model","DreamShaper_8_pruned.safetensors");
        interior.addProperty("model","interiordesignsuperm_v2.safetensors");
        interior.addProperty("width",1280);interior.addProperty("height",720);
        interior.addProperty("route","auto");
        JsonObject catalog=catalog(3,sun,shore,wide);
        JsonObject original=catalog.deepCopy();
        ui.install(catalog,B,null);
        ui.name.setText("Separate draft");ui.training.setSelectedIndex(1);
        ui.samples.addElement(Paths.get("first.png"));ui.samples.addElement(Paths.get("second.png"));
        for(String query:new String[]{"COTE 512 subject local pinata 768","768x512 DreamShaper 8",
                "  768 x 512   composition PIÑATA ","trained / dreamshaper_8_PRUNED.safetensors – 768 × 512",
                "TEXT-to-IMAGE 8 côTe dream-shaper LOCAL","DreamShaper8Pruned 768×512"}){
            ui.filter.setText(query);
            check(ui.list.getModel().getSize()==1 && shore.equals(ui.list.getSelectedValue()),"Find subject by "+query);
        }
        ui.filter.setText("512x768 DreamShaper8");
        check(ui.list.getModel().getSize()==0 && !ui.use.isEnabled(),"Do not confuse portrait and landscape");
        ui.filter.setText("CAFE");
        check(ui.list.getModel().getSize()==2 && ui.list.isSelectionEmpty(),"Hidden selection in accent-insensitive results");
        paint(ui,648,440);paint(ui,1320,770);
        ui.filter.setText("1024x768 1.5 palette stable été diffusion");
        check(ui.list.getModel().getSize()==1 && sun.equals(ui.list.getModel().getElementAt(0)) &&
                ui.list.isSelectionEmpty(),"Color, model name and size");
        ui.filter.setText("720 superm v2 settings only balanced 1280 interior design");
        check(ui.list.getModel().getSize()==1 && wide.equals(ui.list.getModel().getElementAt(0)) &&
                !ui.use.isEnabled(),"Interior model name and route");
        ui.filter.setText("subject 1280x720");
        check(ui.list.getModel().getSize()==0 && !ui.moveTop.isEnabled(),"All terms must match the same profile");
        ui.filter.setText("cafe\u0301 / 1024");
        Object action=ui.filter.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("DOWN"));
        check(action!=null,"Missing keyboard focus shortcut");
        ui.filter.getActionMap().get(action).actionPerformed(null);
        check(sun.equals(ui.list.getSelectedValue()),"Down focuses a match without activating it");
        ui.install(catalog(4,wide,shore,sun),A,null);
        check(sun.equals(ui.list.getSelectedValue()) && ui.filter.getText().equals("cafe\u0301 / 1024"),"Refresh keeps the exact query");
        key(ui,"ESCAPE");
        check(ui.filter.getText().isEmpty() && ui.list.getSelectedIndex()==2 && original.equals(catalog),"Keep selection and source data");
        check(ui.name.getText().equals("Separate draft") && ui.samples.size()==2 &&
                ui.training.getSelectedIndex()==1,"Preserve draft examples and training dropdown");
    }
    private static void quickFilter(){
        JsonObject draft=SETTINGS.deepCopy();draft.addProperty("source_profile",B);
        NativeProfiles ui=new NativeProfiles(null,draft,p->{});
        JsonObject plain=row(A,"Morning hills",0),trained=subject("Copper case");
        ui.install(catalog(2,plain,trained),B,null);
        ui.name.setText("Separate draft");
        ui.samples.addElement(Paths.get("first.png"));ui.samples.addElement(Paths.get("second.png"));
        ui.training.setSelectedIndex(1);
        for(String query:new String[]{"COPPER","Local AI","subject","composition","sd xl copper","base_1.0 case"}){
            ui.filter.setText(query);
            check(ui.list.getModel().getSize()==1,"Find by "+query);
            unchangedDraft(ui,"Copper case");
        }
        key(ui,"control F");check(ui.filter.getSelectedText()!=null,"Ctrl+F selects filter");
        ui.filter.setText("helpers only settings");
        check(ui.list.getModel().getSize()==1 && ui.list.isSelectionEmpty(),"Never act on a replacement row");
        check(ui.save.isEnabled() && !ui.rename.isEnabled() && !ui.delete.isEnabled(),"Filtered selection actions");
        ui.install(catalog(3,trained,plain),B,null);
        check(ui.list.isSelectionEmpty() && ui.filter.getText().equals("helpers only settings"),"Refresh retains active filter");
        ui.filter.setText("no matches");
        check(ui.list.getModel().getSize()==0 && ui.save.isEnabled(),"Hidden active profile still exists");
        key(ui,"ESCAPE");unchangedDraft(ui,"Copper case");
        ui.filter.setText("copper");key(ui,"F2");
        ui.renameField.setText("Morning hills");ui.confirmRename.doClick(0);
        check(ui.renameField.isEnabled(),"Duplicates checked across hidden profiles");
        key(ui,"ESCAPE");
        ui.filter.setText("Morning");ui.filter.postActionEvent();
        check(A.equals(str(ui.list.getSelectedValue(),"id","")),"Enter selects a match without applying");
        ui.clearFilter.doClick(0);
        check(ui.list.getSelectedIndex()==1 && ui.filter.getText().isEmpty(),"Clear preserves last explicit selection");
        ui.install(catalog(4,trained),A,null);
        check(!ui.delete.isEnabled() && !ui.rename.isEnabled() && ui.list.isSelectionEmpty(),"Removed ID after refresh");
        ui.filter.setText("case");ui.filter.setText("");
        check(ui.list.isSelectionEmpty(),"Typing cannot select a replacement after removal");
        NativeClient idle=new NativeClient("http://127.0.0.1:1/");idle.close();
        NativeStudio app=new NativeStudio(idle);
        app.applyProfile(trained);app.colorMix.setValue(73);
        JsonObject before=app.profileSettings();
        app.profileRenamed(plain);
        check(hasLabel(app.root,"Profile  ·  Copper case"),"Renaming a different ID must not affect Studio");
        app.profileRenamed(subject("New case"));
        check(hasLabel(app.root,"Profile  ·  New case") && app.colorMix.getValue()==73 &&
                before.equals(app.profileSettings()),"Rename preserves unsaved Studio edits");
        app.close();
    }
    private static JsonObject subject(String name){
        JsonObject record=row(B,name,4);
        record.addProperty("training","subject");
        record.getAsJsonObject("settings").addProperty("route","local");
        return record;
    }
    private static void unchangedDraft(NativeProfiles ui,String title){
        check(ui.name.getText().equals("Separate draft") && ui.training.getSelectedIndex()==1 &&
                ui.samples.size()==2 && ui.samples.get(0).equals(Paths.get("first.png")) &&
                ui.samples.get(1).equals(Paths.get("second.png")),"Rename affected a training draft");
        check(ui.list.getSelectedValue().equals(subject(title)),"Selected subject or model changed");
    }
    private static void renameApi()throws Exception{
        JsonObject plain=row(A,"Winter light",0);
        AtomicInteger calls=new AtomicInteger();
        AtomicInteger renames=new AtomicInteger();
        AtomicReference<Throwable> failed=new AtomicReference<>();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            JsonObject reply;
            int status=200;
            try{
                String path=exchange.getRequestURI().toString();
                check("1".equals(exchange.getRequestHeaders().getFirst("X-Trinity")),"Missing request marker");
                if(exchange.getRequestMethod().equals("GET")){
                    check(path.equals("/api/profiles"),"Only refresh may use GET");
                    reply=catalog(9,plain,subject("CASE"));
                }else{
                    check(exchange.getRequestMethod().equals("POST") && path.equals("/api/profiles/"+B+"/rename"),
                            "Unexpected request during rename");
                    JsonObject input=parse(new InputStreamReader(exchange.getRequestBody(),StandardCharsets.UTF_8));
                    int call=calls.incrementAndGet();
                    String title=call==1?"CASE":"Amber case";
                    int expected=call==1?7:call==2?8:9;
                    check(input.equals(obj("revision",expected,"name",title)),"Rename must send only revision and name");
                    if(call==1)reply=catalog(8,subject(title),plain);
                    else if(call==2){status=409;reply=obj("error","Profile list changed.");}
                    else if(call==3)reply=catalog(9,subject(title),plain);
                    else if(call==4)reply=catalog(10,row(B,title,0),plain);
                    else reply=catalog(10,subject(title),plain);
                }
            }catch(Throwable error){failed.set(error);status=400;reply=obj("error","Test failure");}
            byte[] bytes=GSON.toJson(reply).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status,bytes.length);
            try(OutputStream output=exchange.getResponseBody()){output.write(bytes);}
        });
        server.start();
        try(NativeClient client=new NativeClient("http://127.0.0.1:"+server.getAddress().getPort()+"/")){
            NativeProfiles[] handle=new NativeProfiles[1];
            SwingUtilities.invokeAndWait(()->{
                JsonObject draft=SETTINGS.deepCopy();draft.addProperty("source_profile",B);
                NativeProfiles ui=new NativeProfiles(client,draft,p->{throw new AssertionError("Unexpected profile use");});
                handle[0]=ui;
                ui.renamed=profile->{check(B.equals(str(profile,"id","")),"Rename callback ID");renames.incrementAndGet();};
                check(!ui.rename.isEnabled(),"Rename should start disabled");
                ui.install(catalog(7,plain,subject("Case")),B,null);
                ui.name.setText("Separate draft");
                ui.samples.addElement(Paths.get("first.png"));ui.samples.addElement(Paths.get("second.png"));
                ui.training.setSelectedIndex(1);
                key(ui,"F2");
                check(ui.renameField.isEnabled() && ui.renameField.getText().equals("Case") &&
                        !ui.save.isEnabled() && !ui.use.isEnabled() && !ui.delete.isEnabled(),"Isolated rename editor");
                paint(ui,648,440);paint(ui,910,630);paint(ui,1350,770);
                for(String invalid:new String[]{"","example/name","   WINTER LIGHT   "}){
                    ui.renameField.setText(invalid);ui.confirmRename.doClick(0);
                    check(ui.renameField.isEnabled(),"Invalid or duplicate rename was accepted");
                }
                key(ui,"ESCAPE");
                unchangedDraft(ui,"Case");
                ui.rename.doClick(0);ui.renameField.setText(" Case ");ui.renameField.postActionEvent();
                check(ui.rename.isEnabled() && calls.get()==0,"No-op rename issued a request");
                key(ui,"F2");ui.renameField.setText(" CASE ");ui.renameField.postActionEvent();
                check(!ui.confirmRename.isEnabled() && !ui.cancelRename.isEnabled(),"Prevent two writes");
                key(ui,"ESCAPE");
            });
            NativeProfiles ui=handle[0];
            awaitIdle(ui);
            SwingUtilities.invokeAndWait(()->{
                unchangedDraft(ui,"CASE");
                check(ui.list.getSelectedIndex()==0,"Wrong selection after reordered rename reply");
            });
            for(int attempt=2;attempt<=5;attempt++){
                SwingUtilities.invokeAndWait(()->{
                    ui.rename.doClick(0);ui.renameField.setText(" Amber case ");ui.confirmRename.doClick(0);
                });
                awaitIdle(ui);
                if(attempt==2){
                    SwingUtilities.invokeAndWait(()->unchangedDraft(ui,"CASE"));
                    SwingUtilities.invokeAndWait(ui::refresh);awaitIdle(ui);
                }
                boolean accepted=attempt==5;
                SwingUtilities.invokeAndWait(()->unchangedDraft(ui,accepted?"Amber case":"CASE"));
            }
            if(failed.get()!=null)throw new AssertionError(failed.get());
            check(calls.get()==5,"Unexpected writes, stale update or missed retry");
            check(renames.get()==2,"Only verified renames update Studio");
        }finally{server.stop(0);}
    }
    private static void api(Path image)throws Exception{
        AtomicReference<JsonObject> state=new AtomicReference<>(catalog(4,row(A,"Winter light",0)));
        AtomicReference<JsonObject> applied=new AtomicReference<>();
        AtomicReference<Throwable> failed=new AtomicReference<>();
        AtomicInteger uploads=new AtomicInteger(), saves=new AtomicInteger(), deletes=new AtomicInteger();
        AtomicBoolean consent=new AtomicBoolean(false);
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/",exchange->{
            JsonObject reply;
            try{
                check("1".equals(exchange.getRequestHeaders().getFirst("X-Trinity")),"Missing local header");
                String route=exchange.getRequestURI().getPath();
                if("GET".equals(exchange.getRequestMethod())){
                    check(route.equals("/api/profiles"),"Unexpected GET");reply=state.get();
                }else if(route.equals("/api/uploads")){
                    check("1".equals(exchange.getRequestHeaders().getFirst("X-Trinity-Example")),"Private training upload");
                    uploads.incrementAndGet();check(ImageIO.read(exchange.getRequestBody())!=null,"Expected PNG");
                    reply=obj("id",B);
                }else{
                    JsonObject input=parse(new InputStreamReader(exchange.getRequestBody(),StandardCharsets.UTF_8));
                    check(num(input,"revision",-1)==num(state.get(),"revision",-2),"Wrong revision");
                    if(route.equals("/api/profiles")){
                        saves.incrementAndGet();
                        JsonObject expected=SETTINGS.deepCopy();
                        expected.addProperty("source_profile",A);
                        check(input.getAsJsonObject("settings").equals(expected),"No prompts, paths, learned colors or upload IDs");
                        if("Summer light".equals(str(input,"name",""))){
                            check(input.getAsJsonArray("examples").get(0).getAsString().equals(B),"Use upload ID");
                            state.set(catalog(6,row(A,"Winter light",0),row(B,"Summer light",1)));
                        }else{
                            check("Midnight sky".equals(str(input,"name","")),"Plain profile name");
                            check(input.getAsJsonArray("examples").size()==0,"No training when no files were chosen");
                            state.set(catalog(8,row(A,"Winter light",0),row(B,"Midnight sky",0)));
                        }
                    }else{
                        check(route.equals("/api/profiles/"+B+"/delete"),"Unexpected write");
                        deletes.incrementAndGet();state.set(catalog(7,row(A,"Winter light",0)));
                    }
                    reply=state.get();
                }
            }catch(Throwable t){failed.set(t);reply=obj("error","Test failure");}
            byte[] bytes=GSON.toJson(reply).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(failed.get()==null?200:400,bytes.length);
            try(OutputStream out=exchange.getResponseBody()){out.write(bytes);}
        });
        server.start();
        try(NativeClient client=new NativeClient("http://127.0.0.1:"+server.getAddress().getPort()+"/")){
            NativeProfiles[] handle=new NativeProfiles[1];
            SwingUtilities.invokeAndWait(()->{
                JsonObject input=SETTINGS.deepCopy();
                input.addProperty("source_profile",A);
                input.add("appearance",obj("example",true));
                input.addProperty("prompt","Synthetic drafting text");input.addProperty("input_id",A);
                input.addProperty("route","remote");input.addProperty("model","example.safetensors");
                handle[0]=new NativeProfiles(client,input,applied::set,(action,message)->consent.get());
                input.addProperty("steps",77);
                handle[0].refresh();
            });
            NativeProfiles form=handle[0];awaitIdle(form);
            SwingUtilities.invokeAndWait(()->{
                form.name.setText("Summer light");
                form.samples.addElement(image.resolveSibling("removed-first.png"));
                form.samples.addElement(image);
                form.samples.addElement(image.resolveSibling("removed-last.png"));
                form.files.setSelectedIndices(new int[]{0,2});form.remove.doClick(0);
                check(form.samples.size()==1 && form.samples.firstElement().equals(image),"Check surviving examples before upload");
                form.save.doClick(0);
                check(form.save.isEnabled(),"No requests when training is declined");
                consent.set(true);
                state.set(catalog(5,row(A,"Winter light",0)));
                form.save.doClick(0);
            });
            awaitIdle(form);
            check(uploads.get()==0 && saves.get()==0,"No upload for a stale revision");
            SwingUtilities.invokeAndWait(form::refresh);awaitIdle(form);
            SwingUtilities.invokeAndWait(()->{
                check(form.samples.size()==1 && form.name.getText().equals("Summer light"),"Failed save retained draft");
                form.save.doClick(0);
            });
            awaitIdle(form);
            check(uploads.get()==1 && saves.get()==1,"One training request");
            SwingUtilities.invokeAndWait(()->{
                check(form.name.getText().isEmpty() && form.samples.isEmpty(),"Successful save clears draft");
                check(B.equals(str(form.list.getSelectedValue(),"id","")),"New profile selected");
                consent.set(false);form.delete.doClick(0);
                check(form.delete.isEnabled(),"Delete cancelled");
                consent.set(true);form.delete.doClick(0);
            });
            awaitIdle(form);
            SwingUtilities.invokeAndWait(()->{
                form.name.setText(" WINTER LIGHT ");form.save.doClick(0);
                check(form.save.isEnabled(),"Duplicate names rejected before upload");
                form.name.setText("Midnight sky");form.save.doClick(0);
            });
            awaitIdle(form);
            check(uploads.get()==1 && saves.get()==2,"Settings-only profile without more uploads");
            SwingUtilities.invokeAndWait(()->{form.list.setSelectedIndex(0);form.use.doClick(0);});
            check(deletes.get()==1 && A.equals(str(applied.get(),"id","")),"Apply selected profile after delete");
            if(failed.get()!=null)throw new AssertionError(failed.get());
        }finally{server.stop(0);}
    }
    public static void main(String[] args)throws Exception{
        System.setProperty("java.awt.headless","true");
        check(NativeProfiles.checkedName("  Blue  ").equals("Blue"),"Trimmed name");
        for(String s:new String[]{"", "folder/name", "a=b", new String(new char[65]).replace('\0','b')}){
            try{NativeProfiles.checkedName(s);throw new AssertionError("Accepted invalid name");}catch(Problem expected){}
        }
        SwingUtilities.invokeAndWait(NativeProfilesTest::components);
        SwingUtilities.invokeAndWait(NativeProfilesTest::quickFilter);
        SwingUtilities.invokeAndWait(NativeProfilesTest::searchAcrossFields);
        SwingUtilities.invokeAndWait(NativeProfilesTest::sampleSelection);
        renameApi();
        Path folder=Files.createTempDirectory("trinity-profiles-unit-"), image=folder.resolve("example.png");
        try{
            Files.write(image,new byte[30]);
            try{NativeProfiles.validateImage(image);throw new AssertionError("Invalid image");}catch(Problem expected){}
            ImageIO.write(new BufferedImage(18,24,BufferedImage.TYPE_INT_RGB),"png",image.toFile());
            NativeProfiles.validateImage(image);
            api(image);
        }finally{Files.deleteIfExists(image);Files.deleteIfExists(folder);}
        System.out.println("NativeProfilesTest passed");
    }
}
