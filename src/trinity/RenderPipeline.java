package trinity;

import com.google.gson.JsonObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import static trinity.Util.*;

/** The Java worker owns the job, segment timeline, generated files and codec lifecycle. */
final class RenderPipeline {
    private final List<Path> scratch=new ArrayList<>();
    private final Path output;
    private final AtomicBoolean cancelled;
    private final Consumer<String> progress;
    private final long deadline=System.nanoTime()+TimeUnit.HOURS.toNanos(1);
    private RenderPipeline(Path file,AtomicBoolean stop,Consumer<String> report) {
        output=file;cancelled=stop;progress=report;
    }
    private Path piece(String suffix) {
        Path p=output.resolveSibling("piece-"+UUID.randomUUID().toString().replace("-","")+suffix);
        scratch.add(p);return p;
    }
    static JsonObject run(JsonObject spec,Path source,Path soundtrack,Path target,AtomicBoolean stop,Consumer<String> report) throws Exception {
        RenderPipeline worker=new RenderPipeline(target,stop,report);
        try{return worker.process(spec,source,soundtrack);}
        finally{for(Path p:worker.scratch)try{Files.deleteIfExists(p);}catch(IOException ignored){}}
    }
    private Path still(Path input) throws Exception {
        if(input==null || !input.toString().endsWith(".webp"))return input;
        Path target=piece(".png");
        byte[] head=new byte[21];
        try(DataInputStream in=new DataInputStream(Files.newInputStream(input))){in.readFully(head);}
        if(head[15]=='X' && (head[20]&2)!=0)throw new Problem(415,"Choose a single still WebP, PNG or JPEG.");
        Video.run(Arrays.asList("-protocol_whitelist","file","-f","webp_pipe","-max_pixels","25000000","-i",
                input.toString(),"-map_metadata","-1","-frames:v","1","-update","1",target.toString()),cancelled);
        return target;
    }
    private void render(JsonObject spec,Path source,Path target,Consumer<String> note)throws Exception{
        Video.check(cancelled);
        boolean ai="comfy".equals(str(spec,"renderer",""));
        if(System.nanoTime()>deadline)throw new Problem(408,"The render job reached one hour.");
        if(!bool(spec,"ai_restyle",false))StudioCodec.run(spec,source,target,cancelled,note);
        Video.check(cancelled);
        if(ai)Comfy.render(spec,source,target,cancelled,note,deadline);
        Video.check(cancelled);
    }
    private JsonObject process(JsonObject spec,Path input,Path track)throws Exception{
        String mode=str(spec,"mode","");
        if("local".equals(str(spec,"renderer",""))){
            if(mode.endsWith("-to-video"))
                return DiffusionVideo.run(spec,mode.equals("image-to-video")?still(input):input,track,output,cancelled,progress);
            WorkerPool.instance().render(spec,still(input),output,cancelled,progress);
            return null;
        }
        if("video-to-video".equals(mode)){
            Path grade=input;
            if(bool(spec,"ai_restyle",false))grade=restyle(spec,input);
            return Video.finish(Collections.singletonList(grade),input,track,output,spec,cancelled,progress);
        }
        Path original=still(input);
        if(!"image-to-video".equals(mode)){
            render(spec,original,output,progress);
            return null;
        }
        boolean ai="comfy".equals(str(spec,"renderer",""));
        int count=num(spec,"segments",1),frames=num(spec,"frames",33),seed=num(spec,"seed",0);
        List<Path> clips=new ArrayList<>();
        Path source=original;
        boolean direct=!ai && count==1 && track==null && "silent".equals(str(spec,"sound","auto")) && !bool(spec,"stabilize",true);
        // Java draws every frame from the same still and absolute camera timeline.
        // Share one decode and encoder across whole adjacent segments, retaining
        // the existing 81-frame limit per worker. ComfyUI needs a fresh anchor
        // and seed for every segment, so its requests stay independent.
        int perWorker=ai || frames<2 ? 1 : Math.max(1,80/(frames-1));
        for(int i=0;i<count;i+=perWorker){
            int group=Math.min(perWorker,count-i);
            final String prefix=count==1?"":(group==1?"Segment "+(i+1):
                    "Segments "+(i+1)+"–"+(i+group))+" of "+count+"  ·  ";
            Consumer<String> status=s -> progress.accept(prefix+s);
            JsonObject segment=spec.deepCopy();
            if(ai)segment.addProperty("seed",(seed+i)&Integer.MAX_VALUE);
            else{
                // The shared frame is emitted only once inside a group. Video.finish
                // drops the first frame of each subsequent group as before.
                segment.addProperty("frames",1+group*(frames-1));
                segment.addProperty("startFrame",i*(frames-1));
                segment.addProperty("totalFrames",1+count*(frames-1));
            }
            Path clip=direct?output:piece(".mp4");
            render(segment,source,clip,status);
            if(direct)return obj("frames",frames,"seconds",frames/(double)num(spec,"fps",12),"fps",spec.get("fps"),
                 "width",spec.get("width"),"height",spec.get("height"),"audio","silent","style","Natural","nativePreview",true);
            clips.add(clip);
            if(ai && i+1<count){
                source=piece(".png");
                Video.lastFrame(clip,source,cancelled);
            }
        }
        return Video.finish(clips,null,track,output,spec,cancelled,progress);
    }
    private Path restyle(JsonObject spec,Path input)throws Exception{
        progress.accept("Checking shot timing and dimensions…");
        JsonObject meta=Video.probe(input,false,cancelled);
        int frames=num(meta,"frames",0);
        double fps=meta.get("fps").getAsDouble();
        if(frames<5 || frames>81 || !(fps>=1 && fps<=60))
            throw new Problem(400,"AI restyle takes a 5–81 frame shot at 1–60 fps. Use full grading for longer clips.");
        List<String> timestamps=new ArrayList<>(Arrays.asList("-select_streams","v:0","-show_entries","frame=best_effort_timestamp_time","-of","csv=p=0"));
        Video.input(timestamps,input);
        Video.execute(true,timestamps,cancelled,30,in -> {
            BufferedReader reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII));
            double start=0;
            int index=0;
            for(String line;(line=reader.readLine())!=null;){
                String value=line.split(",",-1)[0].trim();
                if(value.isEmpty())continue;
                double time=Double.parseDouble(value);
                if(index==0)start=time;
                if(!Double.isFinite(time) || Math.abs((time-start)-index/fps)>.002)
                    throw new Problem(400,"AI restyle requires a constant frame rate. Choose full grading for this clip.");
                index++;
            }
            if(index!=frames)throw new Problem(415,"The shot frame count is inconsistent.");
        });
        int w=num(meta,"width",0),h=num(meta,"height",0),padded=1+4*((frames+2)/4);
        double scale=512.0/Math.max(w,h);
        int scaledWidth=Math.max(2,2*(int)Math.round(w*scale/2)),scaledHeight=Math.max(2,2*(int)Math.round(h*scale/2));
        int width=Math.max(64,32*((scaledWidth+31)/32)),height=Math.max(64,32*((scaledHeight+31)/32));
        int x=(width-scaledWidth)/2,y=(height-scaledHeight)/2;
        String filter="scale="+scaledWidth+":"+scaledHeight+",setsar=1,pad="+width+":"+height+":"+x+":"+y
                +",fillborders=left="+x+":right="+x+":top="+y+":bottom="+y+":mode=smear,tpad=stop_mode=clone:stop="+(padded-frames);
        Path paddedFile=piece(".mp4");
        List<String> args=new ArrayList<>();
        Video.input(args,input);
        Collections.addAll(args,"-map","0:v:0","-an","-vf",filter,"-map_metadata","-1","-pix_fmt","yuv420p","-c:v","libx264",
                "-frames:v",String.valueOf(padded),"-crf","14",paddedFile.toString());
        Video.run(args,cancelled);
        JsonObject shot=spec.deepCopy();
        shot.addProperty("width",width);shot.addProperty("height",height);shot.addProperty("frames",padded);
        shot.addProperty("fps",(int)Math.round(fps));shot.addProperty("shotRate",fps);shot.addProperty("shotCount",frames);
        Path clip=piece(".mp4");
        render(shot,paddedFile,clip,progress);
        if(num(Video.probe(clip,false,cancelled),"frames",0)!=frames)throw new Problem(502,"Wan returned a different frame count. Try a shorter shot.");
        return clip;
    }
}
