package trinity;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import com.google.gson.*;
import static trinity.Util.*;

public final class HighResolutionTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        boolean largest=args.length>0&&args[0].equals("--max");
        Path tmp=Files.createTempDirectory("trinity-export-check-");
        try{
            AtomicBoolean stop=new AtomicBoolean();
            Path image=tmp.resolve("img.png"),movie=tmp.resolve("movie.mp4"),source=tmp.resolve("source.mp4");
            check(Arrays.equals(HighResolution.dimensions(1920,1080,7680,true),new int[]{7680,4320}));
            check(Arrays.equals(HighResolution.dimensions(1080,1920,15360,false),new int[]{8640,15360}));
            Video.run(Arrays.asList("-f","lavfi","-i","testsrc2=size=320x180:rate=12:duration=0.25",
                    "-f","lavfi","-i","sine=duration=0.25","-c:v","libx264","-c:a","aac",source.toString()),stop);
            Path still=tmp.resolve("still.png");Video.lastFrame(source,still,stop);
            int target=largest?15360:960;
            String actual=HighResolution.encode(still,image,false,target,0,false,stop,System.out::println);
            try(DataInputStream data=new DataInputStream(Files.newInputStream(image))){
                data.skipBytes(16);check(data.readInt()==target&&data.readInt()==target*9/16);
            }
            String v=HighResolution.encode(source,movie,true,target/2,2,true,stop,System.out::println);
            StringBuilder details=new StringBuilder();
            Video.execute(true,Arrays.asList("-protocol_whitelist","file","-show_entries",
                "stream=width,height,codec_type,nb_frames","-of","json","-i",movie.toString()),stop,30,
                in->details.append(new String(Request.bytes(in,8192),"UTF-8")));
            JsonArray streams=JsonParser.parseString(details.toString()).getAsJsonObject().getAsJsonArray("streams");
            JsonObject track=streams.get(0).getAsJsonObject();
            check(streams.size()==2 && num(track,"width",0)==target/2 && num(track,"height",0)==target*9/32
                && "3".equals(str(track,"nb_frames",""))&& "audio".equals(str(streams.get(1).getAsJsonObject(),"codec_type","")));
            try{HighResolution.encode(source,movie,true,1920,0,true,stop,s->{});throw new AssertionError();}catch(Problem expected){}
            System.out.println("Export checked "+actual+" PNG and "+v+" H.264 with audio, frame count and overwrite protection.");
        }finally{
            try(java.util.stream.Stream<Path> all=Files.walk(tmp)){
                for(Path f:all.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(f);
            }
        }
    }
}
