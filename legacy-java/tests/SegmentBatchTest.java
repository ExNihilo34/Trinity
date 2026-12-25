package trinity;

import com.google.gson.JsonObject;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import static trinity.Util.*;

/** Compare connected Java animation with the same continuous shot, using only a generated ramp. */
public final class SegmentBatchTest {
    private static final int FPS=12, WIDTH=256, HEIGHT=144, STRIDE=32*18;

    private static void check(boolean passed,String detail){
        if(!passed)throw new AssertionError(detail);
    }
    private static JsonObject settings(int segments,int frames){
        return obj("mode","image-to-video","renderer","java","prompt","Pan right, original",
                "width",WIDTH,"height",HEIGHT,"seed",73,"fps",FPS,"frames",frames,
                "segments",segments,"stabilize",true,"sound","score");
    }
    private static byte[] render(Path image,Path video,int segments,int frames,int rendered) throws Exception {
        AtomicBoolean stop=new AtomicBoolean();
        AtomicInteger count=new AtomicInteger();
        JsonObject spec=settings(segments,frames);
        JsonObject result=RenderPipeline.run(spec,image,null,video,stop,s->{
            if(s.contains("Rendering frame "))count.incrementAndGet();
        });
        check(num(spec,"frames",0)==frames && num(spec,"segments",0)==segments,"Request was changed");
        check(count.get()==rendered,"Unexpected worker frame count: "+count.get());
        int expected=1+segments*(frames-1);
        check(num(result,"frames",0)==expected && num(result,"fps",0)==FPS,"Wrong frame count or rate");
        check(Math.abs(result.get("seconds").getAsDouble()-expected/(double)FPS)<.001,"Wrong movie duration");
        check(str(result,"audio","").equals("score"),"Missing soundtrack");
        check(Math.abs(Video.probe(video,true).get("seconds").getAsDouble()-expected/(double)FPS)<.003,"Audio drift");
        List<String> arguments=new ArrayList<>();
        Video.input(arguments,video);
        Collections.addAll(arguments,"-map","0:v:0","-fps_mode","passthrough","-vf","scale=32:18:flags=area",
                "-pix_fmt","gray","-f","rawvideo","pipe:1");
        ByteArrayOutputStream pixels=new ByteArrayOutputStream();
        Video.execute(false,arguments,stop,30,in->pixels.write(Request.bytes(in,1<<20)));
        byte[] data=pixels.toByteArray();
        check(data.length==expected*STRIDE,"Repeated or missing overlap frame");
        double first=0,previous=0;
        for(int i=0;i<expected;i++){
            double mean=0;
            for(int j=0;j<STRIDE;j++)mean+=data[i*STRIDE+j]&255;
            mean/=STRIDE;
            if(i==0)first=mean;
            else check(mean-previous>=-3 && mean-previous<8,"Camera jumped at frame "+i);
            previous=mean;
        }
        check(previous-first>30,"Camera did not pan");
        return data;
    }

    public static void main(String[] args)throws Exception {
        Path folder=Files.createTempDirectory("trinity-batch-");
        Path image=folder.resolve("ramp.png"),one=folder.resolve("one.mp4"),many=folder.resolve("many.mp4");
        Path longer=folder.resolve("longer.mp4"),cancelled=folder.resolve("cancelled.mp4");
        try{
            BufferedImage ramp=new BufferedImage(WIDTH,HEIGHT,BufferedImage.TYPE_INT_RGB);
            for(int y=0;y<HEIGHT;y++)for(int x=0;x<WIDTH;x++)ramp.setRGB(x,y,x*0x10101);
            ImageIO.write(ramp,"png",image.toFile());
            byte[] continuous=render(image,one,1,73,73);
            byte[] connected=render(image,many,12,7,73);
            check(Arrays.equals(continuous,connected),"Connected motion diverged from the same one-piece camera path");
            // Eight segments reach the 81-frame ceiling. The remaining two share one boundary frame.
            render(image,longer,10,11,81+21);
            AtomicBoolean stop=new AtomicBoolean();
            try{
                RenderPipeline.run(settings(12,7),image,null,cancelled,stop,s->{
                    if(s.contains("Rendering frame "))stop.set(true);
                });
                throw new AssertionError("Cancelled animation completed");
            }catch(Problem expected){
                check(expected.code==409 && stop.get() && !Files.exists(cancelled),"Cancelled animation was published");
            }
            try(DirectoryStream<Path> scratch=Files.newDirectoryStream(folder,"piece-*")){
                check(!scratch.iterator().hasNext(),"Temporary segment left behind");
            }
            System.out.println("Connected Java motion, single and multiple batches, timing, audio and cancellation passed.");
        }finally{
            try(DirectoryStream<Path> files=Files.newDirectoryStream(folder)){
                for(Path path:files)Files.deleteIfExists(path);
            }
            Files.deleteIfExists(folder);
        }
    }
}
