package trinity;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import javax.swing.*;
import static trinity.Util.*;

/** In-memory PNGs and a loopback fixture. Never reads examples or starts a renderer. */
public final class NativeSubjectPreviewTest {
    private static final String ID="1234567890abcdef1234567890abcdef";
    private static final int PINK=0xffd51b94;
    private static final int WINDOW=JComponent.WHEN_IN_FOCUSED_WINDOW;

    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static void reject(Runnable action){
        try{action.run();}catch(Problem expected){return;}
        throw new AssertionError("Expected a validation error");
    }
    private static <T> T ui(Callable<T> action)throws Exception{
        FutureTask<T> task=new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }
    private static void await(BooleanSupplier done)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(System.nanoTime()<until){
            if(ui(done::getAsBoolean))return;
            Thread.sleep(10);
        }
        throw new AssertionError("Timed out awaiting preview");
    }
    private static void key(JComponent target,String key){
        Object action=target.getInputMap(WINDOW).get(KeyStroke.getKeyStroke(key));
        check(action!=null,"Missing "+key);
        target.getActionMap().get(action).actionPerformed(null);
    }
    private static JsonObject profile(String renderer,Integer seed){
        JsonObject s=obj("mode","text-to-image","renderer",renderer,"route",renderer,"width",768,
                "height",512,"steps",20,"cfg",7,"model",renderer.equals("java")?"java":"example.safetensors");
        if(seed!=null)s.addProperty("seed",seed);
        return obj("id",ID,"name","An example subject","training","subject","trained",true,"examples",3,"settings",s);
    }
    private static String png(int w,int h)throws IOException{
        BufferedImage image=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        Graphics g=image.getGraphics();
        g.setColor(new Color(PINK));g.fillRect(0,0,w,h);g.dispose();
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(MemoryCacheImageOutputStream output=new MemoryCacheImageOutputStream(bytes)){
            check(ImageIO.write(image,"png",output),"PNG writer");
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }
    private static void validate(String png)throws IOException{
        JsonObject request=NativeSubjectPreview.request("768 × 512","   ");
        check(request.equals(obj("width",768,"height",512)),"Blank seed must be absent");
        check(num(NativeSubjectPreview.request("1536 × 64","2147483647"),"seed",-1)==Integer.MAX_VALUE,"Max seed");
        for(String bad:new String[]{"-1","2147483648","1.5","invalid"})
            reject(()->NativeSubjectPreview.request("768 × 512",bad));
        for(String bad:new String[]{"Custom size…","2048 × 512","512 × 1544","64 × 31","75 × 96"})
            reject(()->NativeSubjectPreview.request(bad,""));
        JsonObject good=obj("width",768,"height",512,"seed",0,"png",png);
        check(NativeSubjectPreview.decode(good,request).picture.getWidth()==480,"Bounded image decode");
        reject(()->NativeSubjectPreview.decode(good,NativeSubjectPreview.request("768 × 512","1")));
        for(String bad:new String[]{"data:image/png;base64,"+png,png(481,320),png(480,480),png.substring(0,50)}){
            JsonObject value=good.deepCopy();value.addProperty("png",bad);
            reject(()->NativeSubjectPreview.decode(value,request));
        }
        for(String field:new String[]{"width","height","seed"}){
            JsonObject value=good.deepCopy();value.addProperty(field,-1);
            reject(()->NativeSubjectPreview.decode(value,request));
        }
    }
    private static void layout(Container c){
        c.doLayout();for(Component child:c.getComponents())if(child instanceof Container)layout((Container)child);
    }
    private static void labels(Container c){
        for(Component child:c.getComponents())if(child.isVisible()){
            if(child instanceof JLabel)check(child.getWidth()>=child.getPreferredSize().width,
                    "Clipped label "+((JLabel)child).getText());
            if(child instanceof Container)labels((Container)child);
        }
    }
    private static void studio(NativeStudio app){
        for(int width:new int[]{790,1366,2240}){
            app.root.setSize(width,width==790?600:900);
            for(int i=0;i<3;i++)layout(app.root);
            check(app.previewSubject.getWidth()>=app.previewSubject.getPreferredSize().width &&
                    app.previewSubject.getHeight()>=28,"Studio preview action clipped");
        }
    }
    private static void paint(NativeSubjectPreview view,int w,int h){
        view.root.setSize(w,h);
        for(int i=0;i<3;i++)layout(view.root);
        labels(view.root);
        BufferedImage screen=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=screen.createGraphics();
        try{view.root.printAll(g);}finally{g.dispose();}
        for(JButton b:new JButton[]{view.apply,view.cancel,view.another}){
            Rectangle r=SwingUtilities.convertRectangle(b.getParent(),b.getBounds(),view.root);
            check(r.width>=b.getPreferredSize().width && r.x>=0 && r.x+r.width<=w &&
                    r.y>=0 && r.height>20 && r.y+r.height<=h,"Action clipped at "+w+" × "+h+" "+b.getText());
        }
        check(view.view.getHeight()>90 && view.view.getWidth()>300,"Insufficient guide space");
        Point mid=SwingUtilities.convertPoint(view.view,view.view.getWidth()/2,view.view.getHeight()/2,view.root);
        check(screen.getRGB(mid.x,mid.y)==PINK,"Guide missing at "+w+" × "+h);
        check(view.seedLabel.getWidth()>=view.seedLabel.getPreferredSize().width,"Seed clipped");
    }
    private static final class Fixture implements AutoCloseable {
        final HttpServer server;
        final AtomicReference<Throwable> failure=new AtomicReference<>();
        final AtomicInteger posts=new AtomicInteger();
        final AtomicReference<JsonObject> sent=new AtomicReference<>();
        final AtomicBoolean failNext=new AtomicBoolean();
        final AtomicBoolean holdNext=new AtomicBoolean();
        final CountDownLatch release=new CountDownLatch(1);
        Fixture(String png)throws IOException{
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/",exchange->{
                try{
                    String route=exchange.getRequestURI().toString();
                    JsonObject response;
                    int status=200;
                    if(route.matches("/api/(java|local|profiles/"+ID+"/health)")){
                        check("GET".equals(exchange.getRequestMethod()),"Unexpected health action");
                        response=obj("engine",obj("online",true),"workflows",new JsonObject[]{
                                obj("mode","text-to-image","ready",true,"blocked",false)});
                    }else{
                        check(route.equals("/api/profiles/"+ID+"/preview"),"Unexpected preview route");
                        check("POST".equals(exchange.getRequestMethod()),"Preview is a POST");
                        check("1".equals(exchange.getRequestHeaders().getFirst("X-Trinity")),"Missing local request marker");
                        JsonObject request=parse(new InputStreamReader(exchange.getRequestBody(),StandardCharsets.UTF_8));
                        check(num(request,"width",-1)==768 && num(request,"height",-1)==512,"Wrong dimensions");
                        check(request.size()==(request.has("seed")?3:2),"Unexpected private metadata");
                        sent.set(request);
                        int number=posts.incrementAndGet();
                        if(holdNext.getAndSet(false))check(release.await(5,TimeUnit.SECONDS),"Held request timed out");
                        if(failNext.getAndSet(false)){status=409;response=obj("error","Refresh this profile.");}
                        else response=obj("width",768,"height",512,"seed",num(request,"seed",100+number),"png",png);
                    }
                    byte[] bytes=GSON.toJson(response).getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(status,bytes.length);
                    exchange.getResponseBody().write(bytes);
                }catch(Throwable error){failure.set(error);}
                finally{exchange.close();}
            });
            server.start();
        }
        String url(){return "http://127.0.0.1:"+server.getAddress().getPort()+"/";}
        public void close(){
            release.countDown();server.stop(0);
            if(failure.get()!=null)throw new AssertionError(failure.get());
        }
    }
    private static void scenarios(Fixture fixture,NativeClient client)throws Exception{
        NativeStudio app=ui(()->new NativeStudio(client));
        NativeSubjectPreview java=ui(()->{
            check(!app.previewSubject.isVisible(),"Hidden without subject");
            key(app.root,"control shift I");
            JsonObject color=profile("local",null);color.addProperty("training","color");
            app.applyProfile(color);
            check(!app.previewSubject.isVisible(),"Unexpected color preview");
            reject(app::prepareSubjectGuide);
            app.applyProfile(profile("java",null));
            check(app.previewSubject.isVisible() && app.previewSubject.isEnabled(),"Java preview unavailable");
            studio(app);
            NativeSubjectPreview preview=app.prepareSubjectGuide();
            check(fixture.posts.get()==0,"Profile selection started a preview");
            preview.start();preview.start();
            check(!preview.apply.isEnabled() && !preview.another.isEnabled(),"Stale actions while waiting");
            return preview;
        });
        await(()->java.apply.isEnabled());
        check(fixture.posts.get()==1 && !fixture.sent.get().has("seed"),"Duplicate or nonrandom request");
        ui(()->{
            paint(java,440,396);paint(java,718,745);paint(java,1340,810);
            check(!app.profileSettings().has("seed"),"Preview changed Studio");
            key(java.root,"control R");
            check(!java.apply.isEnabled() && java.view.picture==null,"Prior guide not released");
            return null;
        });
        await(()->java.apply.isEnabled());
        NativeSubjectPreview local=ui(()->{
            check(fixture.posts.get()==2 && !fixture.sent.get().has("seed"),"Fresh random seed");
            key(java.root,"control ENTER");
            check(num(app.profileSettings(),"seed",-1)==102 && java.view.picture==null,"Explicit seed adoption");
            app.applyProfile(profile("local",0));
            check(app.previewSubject.isVisible() && app.previewSubject.isEnabled(),"Local AI preview unavailable");
            studio(app);
            fixture.failNext.set(true);
            NativeSubjectPreview view=app.prepareSubjectGuide();
            view.start();return view;
        });
        await(()->local.retry.isVisible());
        ui(()->{
            check(!local.apply.isEnabled() && local.message.getText().contains("Refresh"),"Missing local error");
            check(num(fixture.sent.get(),"seed",-1)==0,"Zero seed lost");
            local.retry.doClick(0);return null;
        });
        await(()->local.apply.isEnabled());
        ui(()->{
            check(num(fixture.sent.get(),"seed",-1)==0,"Retry changed request");
            local.another.doClick(0);return null;
        });
        await(()->local.apply.isEnabled());
        NativeSubjectPreview stale=ui(()->{
            check(!fixture.sent.get().has("seed"),"Another seed should be random");
            key(local.root,"ESCAPE");
            key(local.root,"control ENTER");
            check(num(app.profileSettings(),"seed",-1)==0 && local.view.picture==null,"Dismiss must discard");
            NativeSubjectPreview next=app.prepareSubjectGuide();
            next.start();return next;
        });
        await(()->stale.apply.isEnabled());
        NativeSubjectPreview late=ui(()->{
            app.applyProfile(profile("local",42));
            key(stale.root,"control ENTER");
            check(stale.view.picture==null && num(app.profileSettings(),"seed",-1)==42,"Stale seed applied");
            stale.dismiss();
            NativeSubjectPreview next=app.prepareSubjectGuide();
            fixture.holdNext.set(true);
            next.start();return next;
        });
        await(()->!fixture.holdNext.get());
        NativeSubjectPreview last=ui(()->{
            late.dismiss();
            fixture.release.countDown();
            NativeSubjectPreview next=app.prepareSubjectGuide();next.start();return next;
        });
        await(()->last.apply.isEnabled());
        ui(()->{
            check(!late.apply.isEnabled() && late.view.picture==null,"Late callback restored dismissed guide");
            last.dismiss();app.detachProfile();
            check(!app.previewSubject.isVisible(),"Control remained after detach");
            for(String route:new String[]{"remote","auto","comfy"}){
                JsonObject invalid=profile("local",null);
                invalid.getAsJsonObject("settings").addProperty("route",route);
                reject(()->new NativeSubjectPreview(client,invalid,"768 × 512","",true,()->true,k->{}));
            }
            app.close();return null;
        });
    }
    public static void main(String[] args)throws Exception{
        String picture=png(480,320);
        validate(picture);
        try(Fixture fixture=new Fixture(picture);NativeClient client=new NativeClient(fixture.url())){
            scenarios(fixture,client);
        }
        System.out.println("Subject preview requests, guide validation, explicit seed use, dismissal, layout and stale replies passed.");
    }
}
