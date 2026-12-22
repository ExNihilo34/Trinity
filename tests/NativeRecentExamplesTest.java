package trinity;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import javax.swing.*;
import static trinity.Util.*;

/** In-memory recent jobs, one synthetic local file, and a loopback-only training fixture. */
public final class NativeRecentExamplesTest {
    private static final String A="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",B="bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String X="11111111111111111111111111111111",Y="22222222222222222222222222222222",
            LOCAL="33333333333333333333333333333333";
    private static final JsonObject SETTINGS=obj("mode","text-to-image","renderer","java","width",512,"height",512,"seed",11);
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static <T>T ui(Callable<T> task)throws Exception{
        FutureTask<T> future=new FutureTask<>(task);SwingUtilities.invokeAndWait(future);return future.get();
    }
    private static void edt(Runnable run)throws Exception{SwingUtilities.invokeAndWait(run);}
    private static void await(BooleanSupplier done)throws Exception{
        long stop=System.nanoTime()+TimeUnit.SECONDS.toNanos(7);
        while(System.nanoTime()<stop){
            if(ui(done::getAsBoolean))return;
            Thread.sleep(15);
        }
        throw new AssertionError("Timed out");
    }
    private static JsonObject job(String id,String status,String mode,String kind){
        return obj("id",id,"status",status,"mode",mode,"renderer","java","private_source",A.equals(id),
                "prompt",A.equals(id)?"Private landscape":"Lake","width",256,"height",144,"seed",32,
                "results",new JsonObject[]{obj("kind",kind,"url","ignored","filename","ignored")});
    }
    private static JsonObject jobs(){
        JsonObject privateStill=job(A,"completed","text-to-image","image");
        return obj("jobs",new JsonObject[]{job(B,"failed","image-to-image","image"),job("../invalid","completed","text-to-image","image"),
                privateStill,privateStill,job(X,"completed","image-to-video","video"),job(Y,"completed","image-to-image","video"),
                job(LOCAL,"running","image-to-image","image"),job(B,"completed","image-to-image","image")});
    }
    private static void layout(Container view){
        view.doLayout();for(Component child:view.getComponents())if(child instanceof Container)layout((Container)child);
    }
    private static void paint(NativeRecentExamples ui,int width,int height){
        ui.root.setSize(width,height);for(int i=0;i<3;i++)layout(ui.root);
        BufferedImage screen=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=screen.createGraphics();try{ui.root.printAll(g);}finally{g.dispose();}
        for(JButton button:new JButton[]{ui.refresh,ui.add,ui.cancel}){
            Rectangle r=SwingUtilities.convertRectangle(button.getParent(),button.getBounds(),ui.root);
            check(r.width>=button.getPreferredSize().width && r.x>=0 && r.y>=0 &&
                    r.x+r.width<=width && r.y+r.height<=height,"Button clipped "+button.getText());
        }
        Point p=SwingUtilities.convertPoint(ui.preview,ui.preview.getWidth()/2,ui.preview.getHeight()/2,ui.root);
        check(screen.getRGB(p.x,p.y)==0xff128edd,"Preview missing");
        Rectangle row=SwingUtilities.convertRectangle(ui.list,ui.list.getCellBounds(0,0),ui.root);
        int ink=0;
        for(int y=row.y+4;y<row.y+row.height-4;y++)for(int x=row.x+5;x<row.x+row.width-5;x++)
            if((screen.getRGB(x,y)&255)>175)ink++;
        check(ink>35,"Invisible list labels");
    }
    private static void shortcut(NativeRecentExamples form,String stroke){
        Object key=form.root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(KeyStroke.getKeyStroke(stroke));
        check(key!=null,"Keyboard action "+stroke);form.root.getActionMap().get(key).actionPerformed(null);
    }
    private static final class Fixture implements AutoCloseable{
        final HttpServer server;
        final AtomicInteger posts=new AtomicInteger(),trained=new AtomicInteger(),discards=new AtomicInteger();
        final AtomicReference<Throwable> failure=new AtomicReference<>();
        final AtomicBoolean fail=new AtomicBoolean(true);
        Fixture(byte[] png)throws IOException{
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/",exchange->{
                try{
                    String path=exchange.getRequestURI().toString();
                    check("1".equals(exchange.getRequestHeaders().getFirst("X-Trinity")),"Local marker");
                    JsonObject reply;int code=200;
                    if(exchange.getRequestMethod().equals("GET")){
                        if(path.equals("/api/jobs"))reply=jobs();
                        else if(path.equals("/api/profiles"))reply=obj("revision",4,"profiles",new JsonArray());
                        else{
                            check(path.equals("/api/results/"+A+"/0") || path.equals("/api/results/"+B+"/0"),"Unexpected preview lookup");
                            exchange.sendResponseHeaders(200,png.length);exchange.getResponseBody().write(png);return;
                        }
                    }else{
                        check(exchange.getRequestMethod().equals("POST"),"Unexpected write");
                        posts.incrementAndGet();
                        if(path.equals("/api/uploads")){
                            check("1".equals(exchange.getRequestHeaders().getFirst("X-Trinity-Example")),"Private local file upload");
                            check(ImageIO.read(exchange.getRequestBody())!=null,"Synthetic PNG expected");
                            reply=obj("id",LOCAL);
                        }else{
                            JsonObject body=parse(new InputStreamReader(exchange.getRequestBody(),StandardCharsets.UTF_8));
                            if(path.equals("/api/jobs/"+A+"/example") || path.equals("/api/jobs/"+B+"/example")){
                                check(body.size()==0,"No prompt, filename or paths");
                                if(path.contains(A) && fail.getAndSet(false)){code=404;reply=obj("error","Session picture expired.");}
                                else reply=obj("id",path.contains(A)?X:Y,"kind","image");
                            }else if(path.equals("/api/profiles/discard")){
                                check(body.equals(obj("examples",new String[]{Y,LOCAL})),"Discard only temporary copies");discards.incrementAndGet();reply=obj();
                            }else{
                                check(path.equals("/api/profiles"),"Unexpected write path");
                                check(body.equals(obj("revision",4,"name","Coast","training","subject","settings",SETTINGS,
                                        "examples",new String[]{Y,LOCAL,X})),"Ordered private example IDs only");
                                trained.incrementAndGet();
                                reply=obj("revision",5,"profiles",new JsonObject[]{obj("id",B,"name","Coast","training","subject",
                                        "trained",true,"examples",3,"settings",SETTINGS)});
                            }
                        }
                    }
                    byte[] bytes=reply.toString().getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(code,bytes.length);exchange.getResponseBody().write(bytes);
                }catch(Throwable err){failure.set(err);}finally{exchange.close();}
            });server.start();
        }
        String url(){return "http://127.0.0.1:"+server.getAddress().getPort()+"/";}
        public void close(){server.stop(0);if(failure.get()!=null)throw new AssertionError(failure.get());}
    }
    private static void scenarios(Path file,Fixture server,NativeClient client)throws Exception{
        AtomicBoolean consent=new AtomicBoolean();
        NativeProfiles form=ui(()->{
            NativeProfiles editor=new NativeProfiles(client,SETTINGS,j->{},(title,summary)->{
                check(title.equals("Train and save") && summary.contains("2 from Recent jobs"),"Explicit confirmation");
                return consent.get();
            });
            editor.install(obj("revision",4,"profiles",new JsonArray()),"",null);
            editor.samples.addElement(file);editor.training.setSelectedIndex(1);editor.name.setText("Coast");
            check(editor.recent.isEnabled() && !editor.save.isEnabled(),"One local image before subject training");
            return editor;
        });
        NativeRecentExamples picker=ui(()->{NativeRecentExamples p=form.prepareRecent();p.load();return p;});
        await(picker.list::isEnabled);
        edt(()->{
            check(picker.list.getModel().getSize()==2 && picker.list.getModel().getElementAt(0).privateSource,"Filter, deduplicate and allow private results");
            picker.list.setSelectionInterval(0,1);
        });
        await(()->picker.preview.picture!=null);
        edt(()->{
            paint(picker,496,339);paint(picker,1120,720);
            shortcut(picker,"control ENTER");
            check(form.samples.size()==3 && form.save.isEnabled(),"Combine sources");
            check(NativeRecentExamples.choices(jobs(),Collections.list(form.samples.elements())).isEmpty(),"No duplicate session entries");
            form.files.setSelectedIndex(2);form.first.doClick(0);
            check(form.samples.get(1).equals(file) && form.samples.get(2).toString().startsWith("Private"),"Mixed reordering");
            form.save.doClick(0);check(server.posts.get()==0,"No copy or upload before confirmation");
            consent.set(true);form.save.doClick(0);check(!form.recent.isEnabled(),"Lock while preparing");
        });
        await(form.save::isEnabled);
        edt(()->{
            check(server.discards.get()==1 && server.trained.get()==0 && form.samples.size()==3,"Cleanup and retain on expired job");
            form.save.doClick(0);
        });
        await(form.list::isEnabled);
        edt(()->{
            check(form.samples.isEmpty() && server.trained.get()==1,"Successful training clears only the draft");
            for(int i=0;i<11;i++)form.samples.addElement(Paths.get("placeholder"+i+".png"));
        });
        NativeRecentExamples capped=ui(()->{NativeRecentExamples p=form.prepareRecent();p.load();return p;});
        await(capped.list::isEnabled);
        edt(()->{
            capped.list.setSelectionInterval(0,1);check(!capped.add.isEnabled(),"Combined limit");
            capped.list.setSelectedIndex(0);
        });
        await(()->capped.preview.picture!=null);
        edt(()->{
            capped.add.doClick(0);
            check(form.samples.size()==12 && !form.recent.isEnabled(),"Twelve maximum");
            form.files.setSelectedIndex(11);form.remove.doClick(0);check(form.recent.isEnabled(),"Room after removing");
        });
        NativeRecentExamples cancel=ui(()->{NativeRecentExamples p=form.prepareRecent();p.load();return p;});
        await(cancel.list::isEnabled);
        edt(()->cancel.list.setSelectedIndex(0));
        await(()->cancel.preview.picture!=null);
        edt(()->{shortcut(cancel,"ESCAPE");check(form.samples.size()==11,"Cancel kept selections");});
    }
    public static void main(String[] args)throws Exception{
        Path file=Files.createTempFile("trinity-example-",".png");
        try{
            BufferedImage image=new BufferedImage(64,64,BufferedImage.TYPE_INT_RGB);
            Graphics g=image.getGraphics();g.setColor(new Color(0x128edd));g.fillRect(0,0,64,64);g.dispose();
            ImageIO.write(image,"png",file.toFile());
            try(Fixture server=new Fixture(Files.readAllBytes(file));NativeClient client=new NativeClient(server.url())){
                scenarios(file,server,client);
            }
            check(Files.exists(file),"Original removed");
        }finally{Files.deleteIfExists(file);}
        System.out.println("Private session examples, selection, order, compact layout, limits, explicit consent and cleanup passed.");
    }
}
