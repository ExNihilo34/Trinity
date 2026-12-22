package trinity;

import com.google.gson.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.ImageIO;
import static trinity.Util.*;

/** Real loopback HTTP jobs using the Java renderer, a synthetic grayscale ramp and local codecs. */
public final class ConnectedTest {
    private static final int FRAMES=9, SEGMENTS=3, FPS=12, COUNT=1+(FRAMES-1)*SEGMENTS;
    private static final double SECONDS=COUNT/(double)FPS;
    private final String base;
    private ConnectedTest(Trinity service) { base=service.url()+"api/"; }

    private static void check(boolean test,String label) {
        if (!test) throw new AssertionError(label);
    }

    private byte[] request(String path,String type,byte[] body,int expected) throws Exception {
        HttpURLConnection http=(HttpURLConnection)new URL(base+path).openConnection(Proxy.NO_PROXY);
        http.setConnectTimeout(3000);
        http.setReadTimeout(30000);
        http.setInstanceFollowRedirects(false);
        try {
            if (body!=null) {
                http.setRequestProperty("X-Trinity","1");
                http.setRequestProperty("Content-Type",type);
                http.setFixedLengthStreamingMode(body.length);
                http.setDoOutput(true);
                try (OutputStream stream=http.getOutputStream()) { stream.write(body); }
            }
            int status=http.getResponseCode();
            check(status==expected,path+" expected HTTP "+expected+" got "+status);
            try (InputStream stream=status>=400 ? http.getErrorStream() : http.getInputStream()) {
                return Request.bytes(stream,8<<20);
            }
        } finally { http.disconnect(); }
    }

    private static JsonObject json(byte[] bytes) throws Exception {
        return parse(new StringReader(new String(bytes,StandardCharsets.UTF_8)));
    }
    private String upload(String mime,byte[] data) throws Exception {
        JsonObject result=json(request("uploads",mime,data,201));
        String id=str(result,"id","");
        check(id.matches("[0-9a-f]{32}") && mime.startsWith(str(result,"kind","none")+"/"),"upload");
        return id;
    }
    private JsonObject submit(JsonObject spec,int status) throws Exception {
        return json(request("jobs","application/json",GSON.toJson(spec).getBytes(StandardCharsets.UTF_8),status));
    }
    private void reject(JsonObject spec,String key,Object value) throws Exception {
        JsonObject bad=spec.deepCopy();
        bad.add(key,GSON.toJsonTree(value));
        check(!str(submit(bad,400),"error","").isEmpty(),"explanation for invalid "+key);
    }

    private Path render(JsonObject spec,String style,String sound,Path file) throws Exception {
        String id=str(submit(spec,202),"id","");
        check(id.matches("[0-9a-f]{32}"),"job accepted");
        long deadline=System.nanoTime()+90000000000L;
        while (System.nanoTime()<deadline) {
            JsonObject job=json(request("jobs/"+id,null,null,200));
            String state=str(job,"status","");
            if ("completed".equals(state)) {
                JsonObject meta=job.getAsJsonObject("video");
                check(style.equals(str(meta,"style","")) && sound.equals(str(meta,"audio","")),"style and audio");
                verifyTiming(meta);
                JsonArray results=job.getAsJsonArray("results");
                String path="results/"+id+"/0";
                check(results.size()==1 && ("/api/"+path).equals(str(results.get(0).getAsJsonObject(),"url","")),"one movie");
                Files.write(file,request(path,null,null,200),StandardOpenOption.CREATE_NEW);
                JsonObject video=Video.probe(file,false);
                verifyTiming(video);
                check(bool(video,"audio",false),"encoded audio stream");
                check(Math.abs(Video.probe(file,true).get("seconds").getAsDouble()-SECONDS)<.003,"audio duration");
                return file;
            }
            check(state.matches("queued|running|checking"),"unexpected "+state+" "+str(job,"detail",""));
            Thread.sleep(80);
        }
        throw new AssertionError("Timed out waiting for video");
    }
    private static void verifyTiming(JsonObject video) {
        check(num(video,"frames",0)==COUNT,"shared frames must occur once");
        check(num(video,"width",0)==256 && num(video,"height",0)==144,"dimensions preserved");
        check(Math.abs(video.get("fps").getAsDouble()-FPS)<.001,"frame rate");
        check(Math.abs(video.get("seconds").getAsDouble()-SECONDS)<.001,"duration");
    }

    // Average each frame to one RGB pixel. A rightward pan on a horizontal grayscale ramp
    // should grow steadily brighter across both boundaries, without restarting the pan.
    private static byte[] decode(Path file,boolean audio) throws Exception {
        List<String> args=new ArrayList<>();
        Video.input(args,file);
        if (audio) Collections.addAll(args,"-map","0:a:0","-ac","1","-ar","48000","-f","s16le","pipe:1");
        else Collections.addAll(args,"-map","0:v:0","-vf","scale=1:1:flags=area","-pix_fmt","rgb24","-f","rawvideo","pipe:1");
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        Video.execute(false,args,new AtomicBoolean(),30,in -> data.write(Request.bytes(in,1<<20)));
        return data.toByteArray();
    }
    private static void checkMotion(Path connected,Path graded) throws Exception {
        byte[] original=decode(connected,false), blue=decode(graded,false);
        check(original.length==COUNT*3 && blue.length==COUNT*3,"decoded frames");
        for(int i=0;i<COUNT;i++) {
            int p=3*i;
            check(Math.abs((original[p]&255)-(original[p+2]&255))<8,"neutral source");
            check((blue[p+2]&255)-(blue[p]&255)>75,"Matrix blue throughout");
            if(i>0) {
                int change=(original[p]&255)-(original[p-3]&255);
                check(change>=-3 && change<10,"continuous motion across segment "+i);
            }
        }
        check((original[original.length-3]&255)-(original[0]&255)>30,"camera moved");
    }

    // AAC is re-encoded when grading. Compare aligned decoded PCM, not compressed bytes.
    private static void checkScore(Path connected,Path graded) throws Exception {
        byte[] a=decode(connected,true), b=decode(graded,true);
        int samples=(int)Math.round(48000*SECONDS);
        check(a.length>=samples*2 && b.length>=samples*2,"decoded duration");
        double aa=0,bb=0,ab=0;
        for (int i=0;i<samples*2;i+=2) {
            int x=a[i+1]<<8 | (a[i]&255), y=b[i+1]<<8 | (b[i]&255);
            aa+=(double)x*x; bb+=(double)y*y; ab+=(double)x*y;
        }
        check(Math.sqrt(aa/samples)>450 && Math.sqrt(bb/samples)>450,"audible instrumental score");
        double similarity=ab/Math.sqrt(aa*bb);
        check(similarity>.96,"source audio preserved in sync");
        System.out.printf(Locale.ROOT,"Connected jobs passed. %d segments, %d frames, %.3f s, PCM correlation %.5f.%n",
                SEGMENTS,COUNT,SECONDS,similarity);
    }

    private void run(Path folder) throws Exception {
        BufferedImage image=new BufferedImage(256,144,BufferedImage.TYPE_INT_RGB);
        for(int x=0;x<256;x++) for(int y=0;y<144;y++) image.setRGB(x,y,x*0x10101);
        ByteArrayOutputStream png=new ByteArrayOutputStream();
        ImageIO.write(image,"png",png);
        String picture=upload("image/png",png.toByteArray());
        JsonObject animation=obj("renderer","java","mode","image-to-video","prompt","dramatic pan right, original",
                "seed",113,"width",256,"height",144,"input_id",picture,"frames",FRAMES,
                "segments",SEGMENTS,"fps",FPS,"stabilize",true,"sound","score");
        reject(animation,"segments",0);
        reject(animation,"segments",13);
        reject(animation,"segments",1.5);
        reject(animation,"frames",1);
        JsonObject auto=animation.deepCopy();
        auto.addProperty("sound","auto");
        reject(auto,"audio_id",picture);
        reject(auto,"audio_id","00000000000000000000000000000000");
        Path connected=render(animation,"Natural","score",folder.resolve("connected.mp4"));
        String clip=upload("video/mp4",Files.readAllBytes(connected));
        JsonObject grade=obj("renderer","java","mode","video-to-video","prompt","Matrix blue",
                "strength",.9,"input_id",clip,"stabilize",true,"sound","original");
        reject(grade,"segments",2);
        Path graded=render(grade,"Matrix blue","original",folder.resolve("graded.mp4"));
        check(json(request("jobs",null,null,200)).getAsJsonArray("jobs").size()==2,"invalid jobs do not queue");
        checkMotion(connected,graded);
        checkScore(connected,graded);
    }

    public static void main(String[] args) throws Exception {
        Path work=Files.createTempDirectory("trinity-connected-");
        String prior=System.setProperty("trinity.models",work.toString());
        try (Trinity service=new Trinity(work,0)) {
            service.start();
            new ConnectedTest(service).run(work);
        } finally {
            if(prior==null)System.clearProperty("trinity.models"); else System.setProperty("trinity.models",prior);
            try(java.util.stream.Stream<Path> tree=Files.walk(work)) {
                for(Path file:tree.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.deleteIfExists(file);
            }
        }
    }
}
