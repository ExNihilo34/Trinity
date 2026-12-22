package trinity;

import com.google.gson.JsonObject;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import static trinity.Util.*;

/** Deterministic lifecycle tests. No listener, network, real models or personal files. */
public final class StudioLifecycleTest {
    private static byte[] png;
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    interface Action {void run()throws Exception;}
    private static void expect(int code,Action action)throws Exception {
        try {action.run();throw new AssertionError("Expected "+code);}
        catch(Problem problem){check(problem.code==code,"Unexpected status "+problem.code);}
    }
    private static long count(Path folder)throws IOException {
        try(Stream<Path> children=Files.list(folder)){return children.count();}
    }
    private static String id(JsonObject item){return str(item,"id","");}
    private static String stage(Studio studio)throws IOException{
        return id(studio.upload("image/png",png.length,new ByteArrayInputStream(png)));
    }
    private static JsonObject request(String source){
        return obj("mode","image-to-image","renderer","java","prompt","Vintage","input_id",source);
    }
    private static void await(CountDownLatch latch)throws Exception {
        check(latch.await(5,TimeUnit.SECONDS),"Test worker did not start");
    }
    private static void terminal(Studio studio,String id,String wanted)throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(System.nanoTime()<end){
            JsonObject job=studio.job(id,false);
            String state=str(job,"status","");
            if(wanted.equals(state))return;
            check(state.matches("running|checking|queued"),"Unexpected "+state+" for "+wanted);
            Thread.sleep(5);
        }
        throw new AssertionError("Timed out waiting for "+wanted);
    }
    private static void lifecycle(Path data)throws Exception {
        CountDownLatch started=new CountDownLatch(1);
        AtomicInteger calls=new AtomicInteger();
        try(Studio studio=new Studio(data,(spec,input,audio,output,stop,progress)->{
            int call=calls.incrementAndGet();
            check(Files.isRegularFile(input),"Source disappeared during a job");
            Files.write(output,png);
            Files.write(StudioCodec.underlying(output),png);
            if(call==1){
                started.countDown();
                while(!stop.get())Thread.sleep(5);
                throw new Problem(409,"Renderer stopped");
            }
            if(call==2)throw new IOException("untrusted renderer details");
            return null;
        })){
            List<String> files=new ArrayList<>();
            for(int i=0;i<16;i++)files.add(stage(studio));
            expect(415,()->studio.upload("image/png",32,new ByteArrayInputStream(new byte[32])));
            expect(400,()->studio.upload("image/png",png.length+1,new ByteArrayInputStream(png)));
            check(count(data.resolve("scratch"))==16,"Failed upload evicted a previous source");
            String active=id(studio.submit(request(files.get(0))));
            await(started);
            List<String> queued=new ArrayList<>();
            for(int i=1;i<=7;i++)queued.add(id(studio.submit(request(files.get(i)))));
            check(num(studio.job(queued.get(6),false),"ahead",-1)==7,"Wrong position at the back of the queue");
            check(num(studio.job(queued.get(0),false),"render_ms",-1)==0,"Queue time counted as rendering");
            expect(429,()->studio.submit(request(files.get(8))));
            for(String job:queued){
                studio.job(job,true);studio.job(job,true);
                terminal(studio,job,"cancelled");
            }
            // Repeated queued cancellations must neither pin files nor displace a running job.
            for(int i=0;i<128;i++){
                String item=id(studio.submit(request(files.get(1))));
                studio.job(item,true);
            }
            check(studio.list().getAsJsonArray("jobs").size()==50,"History size");
            check(calls.get()==1,"Cancelled work reached the renderer");
            String replacement=stage(studio);
            expect(400,()->studio.submit(request(files.get(1))));
            check("running".equals(str(studio.job(active,false),"status","")),"Running task lost");
            studio.job(active,true);
            terminal(studio,active,"cancelled");
            JsonObject cancelled=studio.job(active,false);
            check(!cancelled.has("ahead") && num(cancelled,"render_ms",-1)>0,"Missing active time after cancel");
            Thread.sleep(10);
            check(cancelled.equals(studio.job(active,false)),"Terminal times must stop advancing");
            check(count(data.resolve("output"))==0,"Cancelled output committed");
            String failed=id(studio.submit(request(replacement)));
            terminal(studio,failed,"failed");
            check(!studio.job(failed,false).toString().contains("untrusted"),"Leaked worker error");
            check(count(data.resolve("scratch"))==16,"Failed render scratch retained");
            String good=id(studio.submit(request(files.get(0))));
            terminal(studio,good,"completed");
            check(studio.job(good,true).getAsJsonArray("results").size()==1,"Late cancel changed a complete job");
        }
        check(count(data.resolve("output"))==1 && count(data.resolve("scratch"))==0,"Closed data cleanup");
    }
    private static void concurrentClose(Path data)throws Exception {
        CountDownLatch active=new CountDownLatch(1),reading=new CountDownLatch(1),stopping=new CountDownLatch(1);
        Studio studio=new Studio(data,(spec,input,audio,output,stop,progress)->{
            active.countDown();
            while(!stop.get())Thread.sleep(5);
            stopping.countDown();
            return null;
        });
        ExecutorService background=Executors.newFixedThreadPool(2);
        try{
            String input=stage(studio);
            String running=id(studio.submit(request(input)));
            await(active);
            String queued=id(studio.submit(request(input)));
            InputStream body=new ByteArrayInputStream(png){
                @Override public int read(byte[] b,int off,int len) {
                    reading.countDown();
                    try{await(stopping);}catch(Exception e){throw new AssertionError(e);}
                    return super.read(b,off,len);
                }
            };
            Future<?> upload=background.submit(()->{
                expect(503,()->studio.upload("image/png",png.length,body));
                return null;
            });
            await(reading);
            Future<?> close=background.submit(studio::close);
            close.get(7,TimeUnit.SECONDS);
            upload.get(3,TimeUnit.SECONDS);
            studio.close();
            terminal(studio,running,"cancelled");terminal(studio,queued,"cancelled");
            expect(503,()->studio.submit(request(input)));
            expect(503,()->stage(studio));
            check(count(data.resolve("scratch"))==0,"Closing with an upload leaked files");
            check(count(data.resolve("output"))==1,"Shutdown changed completed results");
        } finally {studio.close();background.shutdownNow();}
    }
    private static void recovery(Path data)throws Exception{
        Path stage=data.resolve("scratch");
        Path owned=Files.createDirectory(stage.resolve("diffusion-1234567890123"));
        Files.write(owned.resolve("scene.png"),png);
        Path nested=Files.createDirectory(owned.resolve("diffusion-1234567890124"));
        Files.write(nested.resolve("source.png"),png);
        Path unknown=Files.createDirectory(stage.resolve(".trinity-video-1234567890124"));
        Files.write(unknown.resolve("result.mp4"),new byte[1]);
        Files.write(unknown.resolve("keep.txt"),new byte[1]);
        Path old=Files.write(stage.resolve(".comfy-1234567890123.part"),new byte[1]);
        Path keep=Files.write(stage.resolve("holiday.png"),png);
        try(Studio ignored=new Studio(data)){
            check(!Files.exists(owned) && !Files.exists(old),"Interrupted scratch not recovered");
            check(count(unknown)==2 && Files.exists(keep),"Unexpected file removal");
            check(count(data.resolve("output"))==2,"Recovery changed output");
        }
    }
    private static void realWorker(Path data)throws Exception {
        try(Studio studio=new Studio(data)){
            // A truncated image can have a valid signature. Exercise the real isolated decoder,
            // then verify the next render still proceeds and a retained output remains intact.
            String broken=id(studio.upload("image/png",16,new ByteArrayInputStream(png)));
            String invalid=id(studio.submit(request(broken)));
            String next=id(studio.submit(obj("mode","text-to-image","renderer","java","prompt","mountain lake",
                    "width",256,"height",160,"seed",7)));
            terminal(studio,invalid,"failed");terminal(studio,next,"completed");
            Path image=data.resolve("output").resolve("Trinity-"+next+"-1.png");
            check(ImageIO.read(image.toFile()).getWidth()==256,"Worker did not recover");
        }
        check(count(data.resolve("output"))==2,"A previous result was lost");
        check(count(data.resolve("scratch"))==0,"Real worker cleanup");
    }
    public static void main(String[] args)throws Exception {
        Path data=Files.createTempDirectory("trinity-lifecycle-");
        try {
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(16,16,BufferedImage.TYPE_INT_RGB),"png",bytes);
            png=bytes.toByteArray();
            lifecycle(data);concurrentClose(data);realWorker(data);recovery(data);
            AtomicBoolean stop=new AtomicBoolean(true);
            expect(409,()->Video.probe(data.resolve("missing.mp4"),false,stop));
            expect(409,()->StudioCodec.run(obj(),null,data.resolve("never.png"),stop,s->{}));
            System.out.println("Queue limits, cancellation, shutdown, upload rollback, recovery and media preservation passed.");
        } finally {
            try(Stream<Path> all=Files.walk(data)){
                for(Path p:all.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
    }
}
