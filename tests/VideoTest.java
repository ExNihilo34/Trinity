package trinity;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.ImageIO;
import static trinity.Util.*;

/** Only synthetic files, generated and removed inside a private scratch directory. */
public final class VideoTest {
    private static final AtomicBoolean stop = new AtomicBoolean();
    private static void check(boolean ok,String note) { if (!ok) throw new AssertionError(note); }
    private static void generate(Path path,String fixture,String... args) throws Exception {
        List<String> cmd=new ArrayList<>(Arrays.asList("-f","lavfi","-i",fixture));
        Collections.addAll(cmd,args);
        cmd.add(path.toAbsolutePath().toString());
        Video.run(cmd,stop);
    }
    private static JsonObject finish(Path input,Path output,String prompt,String sound) throws Exception {
        return Video.finish(Collections.singletonList(input),input,null,output,
                obj("prompt",prompt,"strength",1,"sound",sound),stop,s -> {});
    }
    private static void expectFailure(RunnableChecked job) throws Exception {
        try { job.run(); throw new AssertionError("Expected failure"); } catch (Problem expected) { }
    }
    private interface RunnableChecked { void run() throws Exception; }
    private static void tests(Path folder) throws Exception {
        Path hd=folder.resolve("1080p60.mp4"),graded=folder.resolve("1080p60-graded.mp4");
        generate(hd,"color=blue:s=1920x1080:r=60","-frames:v","12","-c:v","libx264");
        JsonObject fast=finish(hd,graded,"Natural","score");
        check(num(fast,"width",0)==1920 && num(fast,"height",0)==1080 && num(fast,"frames",0)==12 &&
            num(fast,"fps",0)==60 && bool(Video.probe(graded,false),"audio",false),"1080p60 with music");
        Path tooFast=folder.resolve("above60.mp4");
        generate(tooFast,"color=gray:s=128x72:r=61","-frames:v","12","-c:v","libx264");
        expectFailure(() -> Video.probe(tooFast,false));
        Path sample=folder.resolve("clip one.mp4"),full=folder.resolve("score.mp4"),shot=folder.resolve("frame.png");
        generate(sample,"color=gray:s=128x72:r=30000/1001","-frames:v","33","-c:v","libx264");
        JsonObject info=Video.probe(sample,false);
        check(num(info,"frames",0)==33 && !bool(info,"audio",true),"input metadata");
        List<String> progress=new ArrayList<>();
        JsonObject first=Video.finish(Collections.singletonList(sample),sample,null,full,
                obj("prompt","electric neon","strength",.93),stop,progress::add);
        check(!progress.isEmpty() && str(first,"style","").equals("Matrix blue") && str(first,"audio","").equals("score"),"blue and score");
        check(num(first,"frames",0)==33 && Math.abs(first.get("fps").getAsDouble()-30000./1001)<.0001,"fractional frame rate");
        check(Math.abs(first.get("seconds").getAsDouble()-33*1001./30000)<.001,"picture duration");
        check(Math.abs(Video.probe(full,true).get("seconds").getAsDouble()-first.get("seconds").getAsDouble())<.003,"score timing");
        Video.lastFrame(full,shot,stop);
        int rgb=ImageIO.read(shot.toFile()).getRGB(2,2);
        check((rgb&255)-(rgb>>16&255)>80,"actual blue grade");
        Path copy=folder.resolve("original.mp4");
        JsonObject warm=finish(full,copy,"warm","auto");
        check(str(warm,"audio","").equals("original") && str(warm,"style","").equals("Amber"),"keep audible original");
        Path restyle=folder.resolve("ai-restyle.mp4");
        JsonObject restored=Video.finish(Collections.singletonList(sample),full,null,restyle,
                obj("ai_restyle",true,"sound","original","prompt","noir","strength",.4),stop,s -> {});
        check(str(restored,"style","").equals("Natural") && bool(Video.probe(restyle,false),"audio",false),"restore sound from source without double-grading");
        Path joined=folder.resolve("joined.mp4"),track=folder.resolve("short.wav");
        generate(track,"sine=frequency=440:duration=0.21");
        JsonObject result=Video.finish(Arrays.asList(sample,sample,sample),null,track,joined,
                obj("mode","image-to-video","prompt","orange"),stop,s -> {});
        check(num(result,"frames",0)==97 && str(result,"audio","").equals("soundtrack"),"shared frame and looping soundtrack");
        check(Math.abs(result.get("seconds").getAsDouble()-97*1001./30000)<.003,"joined timing");
        check(Math.abs(Video.probe(joined,true).get("seconds").getAsDouble()-result.get("seconds").getAsDouble())<.003,"loop timing");
        Path silent=folder.resolve("silent.mp4");
        finish(joined,silent,"noir","silent");
        check(!bool(Video.probe(silent,false),"audio",true),"silent");
        Path flicker=folder.resolve("pulse.mp4"),stable=folder.resolve("stable.mp4");
        generate(flicker,"nullsrc=s=128x72:r=24:d=1,geq=lum='90+60*mod(N,2)':cb=128:cr=128","-c:v","libx264","-crf","0");
        finish(flicker,stable,"natural","silent");
        List<Integer> levels=new ArrayList<>();
        List<String> read=new ArrayList<>();
        Video.input(read,stable);
        Collections.addAll(read,"-vf","scale=1:1","-pix_fmt","gray","-f","rawvideo","pipe:1");
        Video.execute(false,read,stop,30,in -> { for(int n;(n=in.read())>=0;) levels.add(n); });
        check(levels.size()==24 && Collections.max(levels)-Collections.min(levels)<5,"exposure reversal " + levels);
        Path vfr=folder.resolve("variable.mp4"),retimed=folder.resolve("timed.mp4");
        generate(vfr,"nullsrc=s=128x72:r=24:d=1","-vf","select='not(eq(mod(n,4),2))',geq=lum='90+60*mod(N,2)':cb=128:cr=128","-fps_mode","passthrough","-c:v","libx264","-bf","0");
        JsonObject timing=finish(vfr,retimed,"vivid","score");
        check(Math.abs(timing.get("seconds").getAsDouble()-1)<.003 && num(timing,"frames",0)==18,"variable rate " + timing);
        read.clear(); levels.clear();
        Video.input(read,retimed);
        Collections.addAll(read,"-map","0:v:0","-vf","scale=1:1","-fps_mode","passthrough","-pix_fmt","gray","-f","rawvideo","pipe:1");
        Video.execute(false,read,stop,30,in -> { for(int n;(n=in.read())>=0;) levels.add(n); });
        check(levels.size()==18 && Collections.max(levels)-Collections.min(levels)<5,"variable-rate exposure " + levels);
        Path webm=folder.resolve("live.webm"),webcopy=folder.resolve("webcopy.mp4");
        generate(webm,"testsrc2=s=128x72:r=24:d=1","-c:v","libvpx-vp9","-live","1");
        JsonObject browser=finish(webm,webcopy,"cinema","score");
        check(num(browser,"frames",0)==24,"browser WebM");
        Path quiet=folder.resolve("quiet.mp4"),music=folder.resolve("music.mp4");
        generate(quiet,"color=blue:s=128x72:r=24:d=1","-f","lavfi","-i","anullsrc=r=48000:d=1","-c:a","aac","-c:v","libx264");
        check("score".equals(str(finish(quiet,music,"no filter","auto"),"audio","")),"score for silent track");
        Path missing=folder.resolve("missing.mp4");
        expectFailure(() -> finish(sample,missing,"natural","original"));
        expectFailure(() -> finish(sample,full,"warm","auto"));
        expectFailure(() -> Video.lastFrame(sample,shot,stop));
        expectFailure(() -> Video.probe(shot,false));
        expectFailure(() -> Video.finish(Collections.singletonList(sample),sample,null,missing,obj(),stop,s -> stop.set(true)));
        check(!Files.exists(missing),"cancel cleanup");
        stop.set(false);
    }

    public static void main(String[] args) throws Exception {
        Path folder=Files.createTempDirectory("trinity-video-test-");
        try {
            tests(folder);
            System.out.println("Trinity video tests passed.");
        } finally {
            try(DirectoryStream<Path> files=Files.newDirectoryStream(folder)) {
                for(Path path:files) Files.deleteIfExists(path);
            }
            Files.deleteIfExists(folder);
        }
    }
}
