package trinity;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import com.google.gson.JsonObject;
import static trinity.Util.*;

public final class DiffusionVideoTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        Path work=Files.createTempDirectory("trinity local video ");
        try{
            Path input=work.resolve("input.mp4"),output=work.resolve("output.mp4"),key=work.resolve("source.png");
            AtomicBoolean stop=new AtomicBoolean();
            Video.run(Arrays.asList("-f","lavfi","-i","testsrc2=size=192x128:rate=12:duration=0.5",
                "-f","lavfi","-i","sine=duration=0.5","-c:v","libx264","-c:a","aac",input.toString()),stop);
            Video.lastFrame(input,key,stop);
            AtomicInteger calls=new AtomicInteger();
            DiffusionVideo.Painter paint=(o,in,out,flag,note)->{
                check("image-to-image".equals(str(o,"mode","")) && num(o,"seed",0)==15);
                calls.incrementAndGet();Files.copy(in,out);
            };
            JsonObject edit=obj("mode","video-to-video","renderer","local","ai_restyle",true,
                    "seed",15,"prompt","A warm print","strength",.35,"sound","auto");
            JsonObject result=DiffusionVideo.process(edit,input,null,output,stop,s->{},paint);
            check(calls.get()==6 && num(result,"frames",0)==6 && "original".equals(str(result,"audio","")));
            check(bool(Video.probe(output,false),"audio",false));
            Path film=work.resolve("animated.mp4");
            JsonObject motion=obj("mode","image-to-video","renderer","local","seed",15,"prompt","Pan left",
                "frames",5,"fps",12,"width",192,"height",128,"segments",2,"sound","silent","stabilize",false);
            JsonObject animation=DiffusionVideo.process(motion,key,null,film,stop,s->{},paint);
            check(calls.get()==7 && num(animation,"frames",0)==9);
            try{DiffusionVideo.process(edit,input,null,work.resolve("unused.mp4"),stop,s->{},
                (o,in,out,flag,note)->flag.set(true));throw new AssertionError();}
            catch(Problem issue){check(issue.code==409);}
            try(java.util.stream.Stream<Path> files=Files.list(work)){check(files.count()==4);}
            System.out.println("Diffusion video routing, 6 guided frames, original audio, Java motion, cancellation and cleanup passed.");
        }finally{
            try(java.util.stream.Stream<Path> files=Files.walk(work)){
                for(Path p:files.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
    }
}
