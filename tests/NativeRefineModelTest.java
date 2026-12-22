package trinity;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import javax.swing.SwingUtilities;
import static trinity.Util.*;

/** Local synthetic catalog and health fixtures. No renderer, media files, or external server. */
public final class NativeRefineModelTest {
    private static final String FIRST="11111111111111111111111111111111", SECOND="22222222222222222222222222222222",
            OTHER="33333333333333333333333333333333";
    private static final String FILE="test.safetensors";
    private static NativeRefine form;
    private static void check(boolean valid){if(!valid)throw new AssertionError();}
    private static JsonObject entry(String id,boolean comfy){
        return obj("id",id,"name","Same checkpoint","training","color","settings",obj("mode","text-to-image",
                "renderer",comfy?"comfy":"local","route",comfy?"comfy":"local","model",FILE,"steps",2,"color_mix",14));
    }
    private static void layout(Container c){
        c.doLayout();
        for(Component child:c.getComponents())if(child instanceof Container)layout((Container)child);
    }
    private static void edt(Runnable action)throws Exception{SwingUtilities.invokeAndWait(action);}
    private static void until(BooleanSupplier condition)throws Exception{
        AtomicBoolean ready=new AtomicBoolean();
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
        do{
            edt(()->ready.set(condition.getAsBoolean()));
            if(ready.get())return;
            Thread.sleep(15);
        }while(System.nanoTime()<limit);
        throw new AssertionError("Timed out waiting for a local model check");
    }
    private static void unavailable(){
        check(!form.apply.isEnabled());
        try{form.request();throw new AssertionError("Used an unchecked model");}
        catch(Problem p){check(p.code==409);}
    }
    private static void retained(String id,JsonObject draft){
        JsonObject next=form.request();
        check(next.remove("model_profile_id").getAsString().equals(id));
        check(next.equals(draft));
    }
    public static void main(String[] args)throws Exception{
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        ExecutorService pool=Executors.newFixedThreadPool(3);
        CountDownLatch checking=new CountDownLatch(1),release=new CountDownLatch(1),returned=new CountDownLatch(1);
        AtomicBoolean fail=new AtomicBoolean(),missing=new AtomicBoolean(),removed=new AtomicBoolean();
        AtomicInteger unexpected=new AtomicInteger();
        server.setExecutor(pool);
        server.createContext("/api/",exchange->{
            String path=exchange.getRequestURI().getPath();
            boolean delayed=path.equals("/api/profiles/"+FIRST+"/health");
            try{
                JsonObject reply;
                int status=200;
                if(!exchange.getRequestMethod().equals("GET"))unexpected.incrementAndGet();
                if(path.equals("/api/profiles")){
                    reply=obj("profiles",removed.get()?Arrays.asList(entry(FIRST,false)):
                            Arrays.asList(entry(FIRST,false),entry(SECOND,false),entry(OTHER,true)));
                }else{
                    if(delayed){
                        checking.countDown();
                        try{release.await(8,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}
                    }else if(!path.equals("/api/profiles/"+SECOND+"/health") && !path.equals("/api/health"))unexpected.incrementAndGet();
                    if(fail.get())status=409;
                    reply=obj("engine",obj("online",!delayed,"checkpoints",Arrays.asList(missing.get()?"different":FILE)),
                            "workflows",Arrays.asList(obj("mode","image-to-image","ready",true)));
                }
                byte[] bytes=reply.toString().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status,bytes.length);exchange.getResponseBody().write(bytes);
            }finally{exchange.close();if(delayed)returned.countDown();}
        });
        server.start();
        try(NativeClient client=new NativeClient("http://127.0.0.1:"+server.getAddress().getPort()+"/")){
            BufferedImage source=new BufferedImage(384,256,BufferedImage.TYPE_INT_RGB);
            source.setRGB(100,100,0x123456);
            JsonObject draft=obj();
            edt(()->{
                form=new NativeRefine(source,"A lighthouse in the fog",false);
                form.amount.setValue(39);form.avoid.setText("lettering");form.seed.setText("8");
                form.loadProfiles(client);check(!form.saved.isEnabled());
                draft.add("before",form.request());
            });
            until(()->form.saved.isEnabled());
            JsonObject before=draft.getAsJsonObject("before");
            edt(()->{
                check(form.saved.getItemCount()==3 && form.request().equals(before));
                check(!form.saved.getItemAt(1).equals(form.saved.getItemAt(2)));
                for(int w:new int[]{600,950}){
                    form.root.setSize(w,492);
                    for(int pass=0;pass<4;pass++)layout(form.root);
                    check(form.saved.getWidth()>=340 && form.reload.getWidth()>=form.reload.getPreferredSize().width);
                    check(form.saved.getHeight()>20 && form.settings.getVerticalScrollBar().isVisible());
                }
                form.saved.setSelectedIndex(1);unavailable();
            });
            check(checking.await(5,TimeUnit.SECONDS));
            edt(()->{form.saved.setSelectedIndex(2);unavailable();});
            until(()->form.apply.isEnabled());
            edt(()->{
                retained(SECOND,before);
                WorkerPool workers=WorkerPool.instance();
                try{
                    workers.mode("auto");
                    try{form.request();throw new AssertionError("Used a model with a mismatched route");}
                    catch(Problem p){check(p.code==409);}
                }finally{workers.mode("local");}
            });
            release.countDown();check(returned.await(5,TimeUnit.SECONDS));
            Thread.sleep(100);
            edt(()->{retained(SECOND,before);fail.set(true);form.reload.doClick(0);unavailable();});
            until(()->form.message.getText().startsWith("Model unavailable"));
            edt(()->{unavailable();fail.set(false);removed.set(true);form.reload.doClick(0);});
            until(()->form.message.getText().startsWith("This model is unavailable"));
            edt(()->{unavailable();removed.set(false);form.reload.doClick(0);});
            until(()->form.apply.isEnabled());
            edt(()->{
                retained(SECOND,before);
                form.model.setSelectedIndex(1);
                check(form.saved.getItemCount()==2 && !form.request().has("model_profile_id"));
                missing.set(true);form.saved.setSelectedIndex(1);
            });
            until(()->form.message.getText().startsWith("Model unavailable"));
            edt(()->{unavailable();missing.set(false);form.reload.doClick(0);});
            until(()->form.apply.isEnabled());
            edt(()->{
                JsonObject expected=before.deepCopy();expected.addProperty("renderer","comfy");
                retained(OTHER,expected);
                check(source.getRGB(100,100)==0xff123456);
            });
            check(unexpected.get()==0);
        }finally{release.countDown();server.stop(0);pool.shutdownNow();}
        System.out.println("Async Refine model checks, late replies, stale catalog, identical labels and draft retention passed.");
    }
}
