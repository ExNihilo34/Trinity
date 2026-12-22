package trinity;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.swing.*;
import static trinity.Util.*;

/** Synthetic summaries and private loopback responses. No training data, rendering or model requests. */
public final class NativeProfileSafetyTest {
    private static final String A="11111111111111111111111111111111",B="22222222222222222222222222222222";
    private static final String C="33333333333333333333333333333333";
    private static final JsonObject FIRST=row(A,"Active"),SECOND=row(B,"Other");
    private static JsonObject row(String id,String title){
        return obj("id",id,"name",title,"trained",true,"training","subject","examples",2,
                "settings",obj("mode","text-to-image","renderer","java","width",512,"height",384,
                        "model","java","route","java","seed",22,"steps",20,"cfg",7));
    }
    private static JsonObject catalog(int version,JsonObject... rows){return obj("revision",version,"profiles",rows);}
    private static JsonObject picture(String id){
        return obj("id",id,"mode","text-to-image","status","completed","results",new JsonObject[]{obj("kind","image")});
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static <T>T ui(Callable<T> task)throws Exception{
        FutureTask<T> f=new FutureTask<>(task);SwingUtilities.invokeAndWait(f);return f.get();
    }
    private static void await(NativeProfiles editor)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(System.nanoTime()<deadline){
            if(ui(editor.list::isEnabled))return;
            Thread.sleep(10);
        }
        throw new AssertionError("Profile response timed out");
    }
    private static final class Fixture implements AutoCloseable {
        final HttpServer server;
        final AtomicReference<Throwable> failed=new AtomicReference<>();
        final AtomicInteger deletions=new AtomicInteger(),saves=new AtomicInteger();
        volatile JsonObject current,reply;
        Fixture()throws Exception{
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/",e->{
                JsonObject result;
                try{
                    String path=e.getRequestURI().toString();
                    check("1".equals(e.getRequestHeaders().getFirst("X-Trinity")),"Missing request header");
                    if("GET".equals(e.getRequestMethod())){
                        check(path.equals("/api/profiles"),"Unexpected query");
                        result=current;
                    }else{
                        check("POST".equals(e.getRequestMethod()),"Unexpected request");
                        JsonObject body=parse(new InputStreamReader(e.getRequestBody(),StandardCharsets.UTF_8));
                        if(path.equals("/api/profiles/"+A+"/delete")){
                            check(body.equals(obj("revision",4)),"Delete includes unrelated fields");
                            deletions.incrementAndGet();result=reply;
                        }else if(path.equals("/api/jobs/"+A+"/example") || path.equals("/api/jobs/"+B+"/example")){
                            check(body.size()==0,"Unexpected image request");
                            result=obj("id",path.contains(A)?A:B,"kind","image");
                        }else{
                            check(path.equals("/api/profiles"),"Unexpected write");
                            check(body.equals(obj("name","My draft","revision",5,"training","subject","examples",new String[]{A,B},
                                    "settings",obj("mode","text-to-image","renderer","java","width",512,"height",384,"seed",22))),
                                    "Saving after deletion reused the deleted ID or lost draft fields");
                            saves.incrementAndGet();result=reply;
                        }
                    }
                }catch(Throwable t){failed.set(t);result=obj("error","Simulated failure");}
                byte[] bytes=result.toString().getBytes(StandardCharsets.UTF_8);
                try{e.sendResponseHeaders(failed.get()==null?200:400,bytes.length);e.getResponseBody().write(bytes);}
                finally{e.close();}
            });
            server.start();
        }
        String url(){return "http://127.0.0.1:"+server.getAddress().getPort()+"/";}
        void verify(){if(failed.get()!=null)throw new AssertionError(failed.get());}
        public void close(){server.stop(0);verify();}
    }
    private static void retained(NativeProfiles form){
        check(form.name.getText().equals("My draft") && form.samples.size()==2 && form.training.getSelectedIndex()==1,
                "Lost a name, training method or examples");
        check(form.files.getSelectedIndex()==1 && form.filter.getText().equals("Active"),"Lost selection or filter");
        check(form.name.isEnabled() && form.save.isEnabled(),"Draft unusable");
    }
    private static void saveChecks(Fixture f,NativeProfiles form)throws Exception{
        f.current=catalog(5,SECOND);
        JsonObject added=row(C,"My draft");
        JsonObject changed=added.deepCopy();changed.getAsJsonObject("settings").addProperty("seed",111);
        JsonObject count=added.deepCopy();count.addProperty("examples",4);
        JsonObject bad=added.deepCopy();bad.addProperty("settings","invalid");
        JsonObject wrongId=added.deepCopy();wrongId.addProperty("id",B);
        for(JsonObject invalid:new JsonObject[]{catalog(5,SECOND,added),catalog(6,SECOND),catalog(6,SECOND,changed),
                catalog(6,SECOND,count),catalog(6,SECOND,bad),catalog(6,SECOND,wrongId),catalog(6,SECOND,row(C,"Other name")),
                catalog(6,FIRST,added),obj("revision",6,"profiles","malformed")}){
            f.reply=invalid;
            int before=f.saves.get();
            SwingUtilities.invokeAndWait(()->form.save.doClick(0));await(form);f.verify();
            check(f.saves.get()==before+1,"Missing save attempt");
            SwingUtilities.invokeAndWait(()->retained(form));
        }
        f.reply=catalog(6,SECOND,added);
        SwingUtilities.invokeAndWait(()->{
            form.save.doClick(0);
            form.name.setText("Newer draft");
        });
        await(form);f.verify();
        SwingUtilities.invokeAndWait(()->{
            check(form.name.getText().equals("Newer draft") && form.samples.size()==2,"Late reply cleared newer edits");
            form.name.setText("My draft");
        });
        SwingUtilities.invokeAndWait(()->form.save.doClick(0));await(form);f.verify();
        SwingUtilities.invokeAndWait(()->{
            check(added.equals(form.list.getSelectedValue()),"Verified save not selected");
            check(form.name.getText().isEmpty() && form.samples.isEmpty() && form.filter.getText().isEmpty(),"Saved draft not cleared");
        });
    }
    private static void scenario(Fixture f,NativeClient client,boolean draft,boolean change)throws Exception{
        NativeClient inert=new NativeClient("http://127.0.0.1:1/");inert.close();
        AtomicBoolean consent=new AtomicBoolean();
        NativeStudio studio=ui(()->new NativeStudio(inert));
        try{
            f.current=catalog(4,FIRST,SECOND);
            int before=f.deletions.get();
            NativeProfiles form=ui(()->{
                studio.applyProfile(FIRST);
                NativeProfiles editor=new NativeProfiles(client,studio.profileSettings(),p->{throw new AssertionError("Activated a profile");},
                        (action,question)->{
                            if(action.equals("Delete profile")){
                                check(question.contains("active in Studio") && question.contains("detach"),"No warning on active deletion");
                                check(question.contains("draft name")==draft,"Incorrect draft warning");
                                return consent.get();
                            }
                            check(action.equals("Train and save"),"Unexpected action");return true;
                        });
                studio.connectProfiles(editor);editor.install(f.current,A,null);
                editor.filter.setText("Active");
                if(draft){
                    editor.name.setText("My draft");editor.training.setSelectedIndex(1);
                    JsonObject jobs=obj("jobs",new JsonObject[]{picture(A),picture(B)});
                    for(Object item:NativeRecentExamples.choices(jobs,Collections.emptyList()))editor.samples.addElement(item);
                    editor.files.setSelectedIndex(1);
                }
                editor.delete.doClick(0);
                check(studio.profileId().equals(A) && editor.delete.isEnabled(),"Cancelled deletion detached Studio");
                return editor;
            });
            check(f.deletions.get()==before,"Cancelled write");
            consent.set(true);
            for(JsonObject invalid:new JsonObject[]{catalog(4,SECOND),catalog(5,FIRST,SECOND),catalog(5)}){
                f.reply=invalid;
                SwingUtilities.invokeAndWait(()->form.delete.doClick(0));await(form);f.verify();
                SwingUtilities.invokeAndWait(()->{
                    check(studio.profileId().equals(A) && FIRST.equals(form.list.getSelectedValue()),"Unverified deletion changed Studio");
                    if(draft)retained(form);
                });
            }
            f.reply=catalog(5,SECOND);
            SwingUtilities.invokeAndWait(()->{
                form.delete.doClick(0);
                if(change)studio.applyProfile(SECOND);
            });
            await(form);f.verify();check(f.deletions.get()==before+4,"Wrong deletion count");
            SwingUtilities.invokeAndWait(()->{
                check(studio.profileId().equals(change?B:"") && studio.subject()==change,"Detached the wrong Studio profile");
                check(num(studio.profileSettings(),"seed",-1)==22 && !studio.busy(),"Lost form values or rendered");
                check(!form.update.isVisible() && !form.variant.isVisible() && form.list.isSelectionEmpty(),"Active actions remained");
                if(draft)retained(form);
                else check(form.save.isEnabled() && form.name.isEnabled(),"Can't save current setup");
            });
            if(draft && !change)saveChecks(f,form);
        }finally{SwingUtilities.invokeAndWait(studio::close);}
    }
    public static void main(String[] args)throws Exception{
        try(Fixture f=new Fixture();NativeClient client=new NativeClient(f.url())){
            scenario(f,client,false,false);scenario(f,client,true,false);scenario(f,client,true,true);
        }
        System.out.println("Confirmed active profile deletion, draft recovery, changed selection and unverified saves passed.");
    }
}
