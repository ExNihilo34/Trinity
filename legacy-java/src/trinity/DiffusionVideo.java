package trinity;

import com.google.gson.JsonObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.*;
import java.util.function.Consumer;

import static trinity.Util.*;

/** One diffusion pass followed by Java motion, or an image-guided pass per source frame. */
final class DiffusionVideo {
    private DiffusionVideo(){}
    interface Painter {
        void paint(JsonObject spec,Path source,Path destination,AtomicBoolean stop,Consumer<String> progress) throws Exception;
    }
    static JsonObject run(JsonObject spec,Path input,Path track,Path output,AtomicBoolean stop,Consumer<String> progress) throws Exception {
        return process(spec,input,track,output,stop,progress,WorkerPool.instance()::render);
    }
    private static JsonObject settings(JsonObject spec,int width,int height) {
        JsonObject base=spec.deepCopy();
        base.addProperty("mode","image-to-image");
        if(!base.has("strength"))base.addProperty("strength",.35);
        if(!base.has("steps"))base.addProperty("steps",12);
        double scale=Math.min(1,512.0/Math.max(width,height));
        base.addProperty("width",Math.max(64,8*(int)Math.round((width*scale)/8)));
        base.addProperty("height",Math.max(64,8*(int)Math.round((height*scale)/8)));
        return base;
    }
    private static void constantRate(Path path,int frames,double fps,AtomicBoolean stop)throws Exception{
        List<String> seek=new ArrayList<>(Arrays.asList("-select_streams","v:0","-show_entries",
                "frame=best_effort_timestamp_time","-of","csv=p=0"));
        Video.input(seek,path);
        Video.execute(true,seek,stop,30,in -> {
            BufferedReader reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII));
            int index=0;
            double first=0;
            for(String line;(line=reader.readLine())!=null;){
                String s=line.split(",",-1)[0].trim();
                if(s.isEmpty())continue;
                double t;
                try{t=Double.parseDouble(s);}catch(NumberFormatException e){throw new Problem(415,"Choose a shot with frame timestamps.");}
                if(index==0)first=t;
                if(!Double.isFinite(t) || Math.abs(t-first-index/fps)>.002)
                    throw new Problem(400,"Use a constant frame rate for local AI. A full color grade supports variable timing.");
                index++;
            }
            if(index!=frames)throw new Problem(415,"Choose a shot with consistent frame timing.");
        });
    }
    static JsonObject process(JsonObject spec,Path input,Path track,Path output,AtomicBoolean stop,Consumer<String> progress,Painter model)throws Exception{
        Video.check(stop);
        if(input==null)throw new Problem(400,"Select a source for the movie.");
        if(Files.exists(output,LinkOption.NOFOLLOW_LINKS))throw new Problem(409,"The destination already exists.");
        Path dir=Files.createTempDirectory(output.toAbsolutePath().getParent(),"diffusion-");
        try{
            if("image-to-video".equals(str(spec,"mode",""))){
                JsonObject edit=settings(spec,num(spec,"width",512),num(spec,"height",320));
                Path key=dir.resolve("scene.png");
                progress.accept("Restyling the source image with local diffusion…");
                model.paint(edit,input,key,stop,progress);
                Video.check(stop);
                JsonObject motion=spec.deepCopy();
                motion.addProperty("renderer","java");
                progress.accept("Animating the new illustration…");
                JsonObject result=RenderPipeline.run(motion,key,track,output,stop,progress);
                result.addProperty("method","diffusion-still-java-motion");
                return result;
            }
            if(!"video-to-video".equals(str(spec,"mode","")) || !bool(spec,"ai_restyle",false))
                throw new Problem(400,"Select AI restyle to process each frame.");
            JsonObject meta=Video.probe(input,false,stop);
            int frames=num(meta,"frames",0);
            double fps=meta.get("fps").getAsDouble();
            if(frames<2 || frames>24 || fps<1 || fps>60.001)
                throw new Problem(400,"Local AI restyles 2–24 frames at 1–60 fps. Use a color grade for a longer movie.");
            constantRate(input,frames,fps,stop);
            JsonObject edit=settings(spec,num(meta,"width",0),num(meta,"height",0));
            String resize="scale="+num(edit,"width",0)+":"+num(edit,"height",0)+":flags=lanczos,setsar=1";
            List<String> extract=new ArrayList<>();
            Video.input(extract,input);
            Collections.addAll(extract,"-map","0:v:0","-an","-vf",resize,"-fps_mode","passthrough","-map_metadata","-1",
                    "-frames:v",Integer.toString(frames),"-start_number","1",dir.resolve("source-%02d.png").toString());
            Video.run(extract,stop);
            List<JsonObject> slots=WorkerPool.instance().lanes(edit);
            int count=Math.min(frames,slots.size());
            ExecutorService pool=Executors.newFixedThreadPool(count,r->{
                Thread t=new Thread(r,"Trinity frame renderer");t.setDaemon(true);return t;
            });
            AtomicBoolean abort=new AtomicBoolean();
            CompletionService<Void> workers=new ExecutorCompletionService<>(pool);
            try{
                for(int n=0;n<count;n++){
                    final int start=n;
                    workers.submit(()->{
                        for(int i=start+1;i<=frames;i+=count){
                            Video.check(stop);Video.check(abort);
                            String number=String.format(Locale.ROOT,"%02d.png",i);
                            Path frame=dir.resolve("source-"+number),painted=dir.resolve("styled-"+number);
                            String prefix="Restyling frame "+i+" of "+frames;
                            progress.accept(prefix+"…");
                            // Every lane uses one pinned checkpoint, seed and original frame sequence.
                            model.paint(slots.get(start).deepCopy(),frame,painted,abort,s->progress.accept(prefix+"  ·  "+s));
                            Video.check(stop);Video.check(abort);
                            if(!Files.isRegularFile(painted,LinkOption.NOFOLLOW_LINKS))throw new Problem(502,"The model skipped a frame.");
                        }
                        return null;
                    });
                }
                int finished=0;
                while(finished<count){
                    Video.check(stop);
                    Future<Void> done=workers.poll(150,TimeUnit.MILLISECONDS);
                    if(done!=null){done.get();finished++;}
                }
            }catch(ExecutionException e){
                if(e.getCause() instanceof Exception)throw (Exception)e.getCause();
                throw new IOException("Frame processing failed.");
            }finally{
                abort.set(true);pool.shutdown();
                if(!pool.awaitTermination(20,TimeUnit.SECONDS))pool.shutdownNow();
            }
            Path silent=dir.resolve("restyled.mp4");
            Video.run(Arrays.asList("-protocol_whitelist","file","-f","image2","-framerate",Video.decimal(fps),
                    "-start_number","1","-i",dir.resolve("styled-%02d.png").toString(),"-frames:v",Integer.toString(frames),
                    "-an","-c:v","libx264","-crf","14","-pix_fmt","yuv420p",silent.toString()),stop);
            if(num(Video.probe(silent,false,stop),"frames",0)!=frames)throw new Problem(502,"The frame count changed while encoding.");
            JsonObject result=Video.finish(Collections.singletonList(silent),input,track,output,spec,stop,progress);
            result.addProperty("method","diffusion-per-frame");
            return result;
        }finally{
            try(DirectoryStream<Path> all=Files.newDirectoryStream(dir)){
                for(Path file:all)Files.deleteIfExists(file);
            }
            Files.deleteIfExists(dir);
        }
    }
}
