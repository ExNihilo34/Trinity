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

/** Synthetic local response fixture only. No file, model or generation calls. */
public final class NativeColorPreviewTest {
    private static final String ID="11111111111111111111111111111111";
    private static final int GREEN=0xff209a55,BLUE=0xff1566e3;
    private static void check(boolean ok,String text){if(!ok)throw new AssertionError(text);}
    private static void reject(Runnable task){
        try{task.run();throw new AssertionError("Expected rejection");}catch(Problem expected){}
    }
    private static <T>T ui(Callable<T> task)throws Exception{
        FutureTask<T> future=new FutureTask<>(task);
        SwingUtilities.invokeAndWait(future);return future.get();
    }
    private static void edt(Runnable task)throws Exception{SwingUtilities.invokeAndWait(task);}
    private static void await(BooleanSupplier done)throws Exception{
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(System.nanoTime()<limit){
            if(ui(done::getAsBoolean))return;
            Thread.sleep(15);
        }
        throw new AssertionError("Timed out waiting for the color preview");
    }
    private static void key(JComponent target,String stroke){
        Object action=target.getInputMap(target instanceof NativeCompare.Divider?JComponent.WHEN_FOCUSED:
                JComponent.WHEN_IN_FOCUSED_WINDOW).get(KeyStroke.getKeyStroke(stroke));
        check(action!=null,"Shortcut "+stroke);
        target.getActionMap().get(action).actionPerformed(null);
    }
    private static JsonObject profile(String training,String renderer){
        return obj("id",ID,"name","Blue coast","trained",!training.equals("none"),"training",training,"examples",2,
                "settings",obj("mode","text-to-image","renderer",renderer,"route",renderer,
                        "model",renderer.equals("java")?"java":"fixture.safetensors","width",512,"height",512,
                        "steps",20,"cfg",7,"color_mix",53));
    }
    private static String png(int width,int height,int color)throws IOException{
        BufferedImage image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        Graphics g=image.getGraphics();g.setColor(new Color(color));g.fillRect(0,0,width,height);g.dispose();
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(MemoryCacheImageOutputStream out=new MemoryCacheImageOutputStream(bytes)){
            check(ImageIO.write(image,"png",out),"PNG writer");
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }
    private static void decode(JsonObject sample)throws IOException{
        BufferedImage[] pair=NativeColorPreview.decode(sample,53);
        check(pair[0].getRGB(10,20)==GREEN && pair[1].getRGB(10,20)==BLUE,"Sample ordering");
        for(String field:new String[]{"width","height","color_mix"}){
            JsonObject invalid=sample.deepCopy();invalid.addProperty(field,1);
            reject(()->NativeColorPreview.decode(invalid,53));
        }
        String good=str(sample,"png","");
        for(String field:new String[]{"before_png","png"}){
            for(String bad:new String[]{"data:image/png;base64,"+good,"",good.substring(0,88),png(192,120,GREEN),
                    png(384,239,GREEN),new String(new char[700001])}){
                JsonObject value=sample.deepCopy();value.addProperty(field,bad);
                reject(()->NativeColorPreview.decode(value,53));
            }
        }
        reject(()->NativeColorPreview.decode(sample,54));
        for(int bad:new int[]{-1,101})reject(()->new NativeColorPreview(null,profile("color","java"),bad,()->true,n->{}));
        JsonObject unsafe=profile("color","java");unsafe.addProperty("id","../bad");
        reject(()->new NativeColorPreview(null,unsafe,10,()->true,n->{}));
    }
    private static void layout(Container c){
        c.doLayout();for(Component child:c.getComponents())if(child instanceof Container)layout((Container)child);
    }
    private static int pixel(BufferedImage image,NativeColorPreview preview,int offset){
        Point p=SwingUtilities.convertPoint(preview.view,preview.view.getWidth()/2+offset,preview.view.getHeight()/2,preview.root);
        return image.getRGB(p.x,p.y);
    }
    private static void paint(NativeColorPreview preview,int width,int height){
        preview.root.setSize(width,height);
        for(int pass=0;pass<4;pass++)layout(preview.root);
        check(preview.mix.getWidth()>180 && preview.view.getWidth()>300 && preview.view.getHeight()>95,"Compact preview area");
        for(JButton b:new JButton[]{preview.apply,preview.cancel}){
            Rectangle r=SwingUtilities.convertRectangle(b.getParent(),b.getBounds(),preview.root);
            check(r.x>=0 && r.y>=0 && r.width>=b.getPreferredSize().width && r.x+r.width<=width && r.y+r.height<=height,
                    "Button clipped "+b.getText());
        }
        BufferedImage screen=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=screen.createGraphics();
        try{
            preview.root.printAll(g);
            check(pixel(screen,preview,-41)==GREEN && pixel(screen,preview,41)==BLUE,"Before and after should be readable");
            key(preview.view,"HOME");preview.root.printAll(g);
            check(pixel(screen,preview,-41)==BLUE,"Keyboard result only");
            key(preview.view,"END");preview.root.printAll(g);
            check(pixel(screen,preview,41)==GREEN,"Keyboard original only");
        }finally{g.dispose();preview.view.moveDivider(50);}
    }
    public static void main(String[] args)throws Exception{
        JsonObject response=obj("width",384,"height",240,"color_mix",53,"before_png",png(384,240,GREEN),"png",png(384,240,BLUE));
        decode(response);
        AtomicReference<Throwable> error=new AtomicReference<>();
        AtomicInteger requests=new AtomicInteger(),last=new AtomicInteger();
        AtomicBoolean fail=new AtomicBoolean(),hold=new AtomicBoolean();
        CountDownLatch release=new CountDownLatch(1),arrived=new CountDownLatch(1);
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            try{
                String path=exchange.getRequestURI().getPath();
                JsonObject reply;
                int status=200;
                if(path.equals("/api/health") || path.equals("/api/java") || path.equals("/api/local") ||
                        path.equals("/api/profiles/"+ID+"/health")){
                    check(exchange.getRequestMethod().equals("GET"),"Unexpected method");
                    reply=obj("engine",obj("online",true),"workflows",new JsonObject[0]);
                }else{
                    check(path.equals("/api/profiles/"+ID+"/preview") && "POST".equals(exchange.getRequestMethod()),"Unexpected route");
                    check("1".equals(exchange.getRequestHeaders().getFirst("X-Trinity")),"Missing local marker");
                    JsonObject body=parse(new InputStreamReader(exchange.getRequestBody(),StandardCharsets.UTF_8));
                    int mix=num(body,"color_mix",-1);
                    check(body.size()==1 && mix>=0 && mix<=100,"Unexpected payload");
                    last.set(mix);requests.incrementAndGet();
                    if(hold.getAndSet(false)){arrived.countDown();check(release.await(6,TimeUnit.SECONDS),"Held request timed out");}
                    reply=response.deepCopy();reply.addProperty("color_mix",mix);
                    if(mix==0)reply.add("png",reply.get("before_png"));
                    if(fail.getAndSet(false)){status=409;reply=obj("error","No matching profile.");}
                }
                byte[] bytes=reply.toString().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status,bytes.length);exchange.getResponseBody().write(bytes);
            }catch(Throwable failure){error.set(failure);}finally{exchange.close();}
        });
        server.start();
        try(NativeClient client=new NativeClient("http://127.0.0.1:"+server.getAddress().getPort()+"/")){
            NativeStudio app=ui(()->new NativeStudio(client));
            NativeColorPreview preview=ui(()->{
                for(String training:new String[]{"none","subject"}){
                    app.applyProfile(profile(training,"java"));
                    check(!app.previewColor.isVisible(),"Hidden without color training");reject(app::prepareColorPreview);
                }
                app.applyProfile(profile("color","java"));
                for(int w:new int[]{790,1400,2300}){
                    app.root.setSize(w,680);for(int i=0;i<3;i++)layout(app.root);
                    check(app.previewColor.isVisible() && app.previewColor.isEnabled() &&
                            app.previewColor.getWidth()>=app.previewColor.getPreferredSize().width,"Visible color control");
                }
                check(!app.previewSubject.isVisible() && requests.get()==0,"Profile selection must not post");
                NativeColorPreview form=app.prepareColorPreview();
                form.start();form.start();return form;
            });
            await(preview.apply::isEnabled);
            check(requests.get()==1 && last.get()==53,"Initial preview mix");
            edt(()->{
                paint(preview,440,388);paint(preview,780,650);paint(preview,1280,835);
                hold.set(true);
                preview.mix.setValueIsAdjusting(true);
                for(int i=1;i<=33;i++)preview.mix.setValue(i);
                preview.mix.setValueIsAdjusting(false);
                check(!preview.apply.isEnabled(),"Old result during drag");
            });
            check(arrived.await(5,TimeUnit.SECONDS),"Missing new mix");
            check(last.get()==33 && requests.get()==2,"Coalesce drag");
            edt(()->{preview.mix.setValue(0);key(preview.root,"control ENTER");});
            release.countDown();await(preview.apply::isEnabled);
            check(last.get()==0 && requests.get()==3,"Skip stale comparison");
            edt(()->{
                check(app.colorMix.getValue()==53 && preview.percent.getText().equals("0%"),"No automatic adoption");
                key(preview.root,"control ENTER");
                JsonObject next=obj();app.bindProfile(next);
                check(next.equals(obj("profile_id",ID,"color_mix",0)) && !app.busy(),"Only change the mix");
            });
            NativeColorPreview retry=ui(()->{
                fail.set(true);NativeColorPreview form=app.prepareColorPreview();form.start();return form;
            });
            await(retry.retry::isVisible);edt(()->{check(!retry.apply.isEnabled(),"Invalid result");key(retry.root,"control R");});
            await(retry.apply::isEnabled);edt(()->retry.mix.setValue(100));await(retry.apply::isEnabled);
            edt(()->{key(retry.root,"ESCAPE");check(app.colorMix.getValue()==0,"Cancel changed the draft");});
            NativeColorPreview stale=ui(()->{
                NativeColorPreview form=app.prepareColorPreview();form.start();app.detachProfile();return form;
            });
            await(()->!stale.mix.isEnabled());
            edt(()->{
                check(!stale.apply.isEnabled() && !app.previewColor.isVisible(),"Detached profile stale");
                stale.dismiss();
                for(String engine:new String[]{"local","comfy"}){
                    JsonObject profile=profile("color",engine);profile.getAsJsonObject("settings").addProperty("mode","image-to-image");
                    app.applyProfile(profile);
                    check(app.previewColor.isVisible() && app.previewColor.isEnabled(),"Edit profile preview");
                    app.prepareColorPreview().dismiss();
                }
                app.close();
            });
            if(error.get()!=null)throw new AssertionError(error.get());
        }finally{release.countDown();server.stop(0);}
        System.out.println("Color comparison, mix acceptance, coalescing, keyboard, compact/wide layout and validation passed.");
    }
}
