package trinity;

import com.google.gson.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static trinity.Util.*;

/** Full Java-only round trip, through the HTTP boundary and the isolated JVM media worker. */
public final class StudioTest {
    private static String base;
    private static void check(boolean yes, String step) { if(!yes) throw new AssertionError(step); }
    private static byte[] call(String path,String type,byte[] body,String range,int code) throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL(base+path).openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(3000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(false);
        if(range!=null) c.setRequestProperty("Range",range);
        if(body!=null) {
            c.setRequestProperty("Content-Type",type);
            if(!path.startsWith("missing/"))c.setRequestProperty("X-Trinity","1");
            c.setFixedLengthStreamingMode(body.length);
            c.setDoOutput(true);
            try(OutputStream out=c.getOutputStream()){out.write(body);}
        }
        try{
            int got=c.getResponseCode();
            if(got!=code) throw new AssertionError(path+" expected "+code+" got "+got);
            if(got>=400)return null;
            try(InputStream in=c.getInputStream()){return Request.bytes(in,12<<20);}
        }finally{c.disconnect();}
    }
    private static JsonObject json(String path,JsonObject body,int expected) throws Exception {
        byte[] bytes=call(path,"application/json",body==null?null:GSON.toJson(body).getBytes(StandardCharsets.UTF_8),null,expected);
        return bytes==null?null:parse(new StringReader(new String(bytes,StandardCharsets.UTF_8)));
    }
    private static String upload(byte[] data,boolean video) throws Exception {
        byte[] answer=call("uploads",video?"video/mp4":"image/png",data,null,201);
        return str(parse(new StringReader(new String(answer,StandardCharsets.UTF_8))),"id","");
    }
    private static JsonObject waitFor(String id,String wanted) throws Exception {
        long end=System.nanoTime()+90000000000L;
        while(System.nanoTime()<end) {
            JsonObject answer=json("jobs/"+id,null,200);
            String status=str(answer,"status","");
            if(status.equals(wanted))return answer;
            if(status.matches("failed|completed|cancelled"))throw new AssertionError("Unexpected "+status+": "+answer.get("detail"));
            Thread.sleep(80);
        }
        throw new AssertionError("Timed out waiting for "+wanted);
    }
    private static byte[] process(String mode,String description,byte[] input,boolean examples) throws Exception {
        boolean video=mode.endsWith("-video");
        JsonObject spec=obj("renderer","java","mode",mode,"prompt",description,"seed",1327,
                "width",examples? (video?640:960) : 256,"height",examples? (video?400:600) : 160);
        if (video) {
            spec.addProperty("frames",examples?36:6);
            spec.addProperty("sound","auto");
        }
        if(mode.equals("image-to-image")){
            spec.addProperty("curve","contrast");
            spec.addProperty("filter","sharpen");
            spec.addProperty("amount",60);
            spec.addProperty("gamma",1.1);
        }
        if(input!=null)spec.addProperty("input_id",upload(input,mode.startsWith("video")));
        String id=str(json("jobs",spec,202),"id","");
        check(id.matches("[0-9a-f]{32}"),"Job accepted");
        JsonObject finished=waitFor(id,"completed");
        String source="jobs/"+id+"/source";
        if(video)json("jobs/"+id+"/example",obj(),415);
        json(source,null,405);
        json(source,obj("path","forbidden"),400);
        JsonObject reused=json(source,obj(),201);
        check(str(reused,"id","").matches("[a-f0-9]{32}") && !id.equals(str(reused,"id","")),"Independent source ID");
        check(str(reused,"kind","").equals(mode.endsWith("-video")?"video":"image"),"Correct source media kind");
        check(finished.getAsJsonArray("results").size()==1,"One result");
        String path="results/"+id+"/0";
        check(("/api/"+path).equals(str(finished.getAsJsonArray("results").get(0).getAsJsonObject(),
                "url","")),"Result URL resolves directly on the Java gateway");
        byte[] bytes=call(path,null,null,null,200);
        check(bytes.length>1000,"Nonempty media");
        check(Arrays.equals(Arrays.copyOfRange(bytes,5,17),call(path,null,null,"bytes=5-16",206)),"Range");
        check(Arrays.equals(Arrays.copyOfRange(bytes,bytes.length-12,bytes.length),call(path,null,null,"bytes=-12",206)),"Suffix");
        call(path,null,null,"bytes=999999999-",416);
        if (!video) {
            java.awt.image.BufferedImage image=ImageIO.read(new ByteArrayInputStream(bytes));
            check(image.getWidth()==num(spec,"width",0) && image.getHeight()==num(spec,"height",0),"PNG dimensions");
            byte[] mnem=call("projects/"+id+".mnem",null,null,null,200);
            JsonObject doc=parse(new StringReader(new String(mnem,StandardCharsets.UTF_8)));
            check(str(doc,"format","").equals("mnemosyne-project"),"Project signature");
            int active=mode.equals("image-to-image")?1:0;
            check(num(doc,"active",-1)==active && doc.getAsJsonArray("layers").size()==active+1,"Project layer count");
            if(active==1) {
                check(!bool(doc.getAsJsonArray("layers").get(0).getAsJsonObject(),"visible",true),"Original hidden");
                if(examples)Files.write(Paths.get("examples","whale-edit.mnem"),mnem);
            }
        }else{
            call("projects/"+id+".mnem",null,null,null,404);
            Path temp=Files.createTempFile("studio-readback-",".mp4");
            try{
                Files.write(temp,bytes);
                JsonObject stream=Video.probe(temp,false);
                check(bool(stream,"audio",false),"Audible output track");
                check(num(stream,"frames",0)==num(spec,"frames",0),"MP4 length");
                check(num(stream,"width",0)==num(spec,"width",0),"MP4 width");
                String expected=mode.equals("video-to-video")?"original":"score";
                check(str(finished.getAsJsonObject("video"),"audio","").equals(expected),"Audio mode");
            }finally{Files.deleteIfExists(temp);}
        }
        if(examples)Files.write(Files.createDirectories(Paths.get("examples")).resolve(mode+(video?".mp4":".png")),bytes);
        System.out.println("Java "+mode+" passed, "+bytes.length+" bytes.");
        return bytes;
    }
    public static void main(String[] args) throws Exception {
        boolean examples=args.length==1 && args[0].equals("--examples");
        Path work=Files.createTempDirectory("studio-test-");
        String old=System.setProperty("trinity.models",work.toString());
        try {
            try (Trinity service=new Trinity(work,0)) {
                service.start();base=service.url()+"api/";
                check(!service.hasRenders(),"An idle studio should close without a render warning");
                JsonObject health=json("java",null,200);
                check(!bool(health,"demo",true)&&health.getAsJsonArray("workflows").size()==4,"Local engine");
                json("jobs",obj("mode","text-to-image","prompt","test","renderer",obj()),400);
                json("jobs",obj("mode","text-to-image","prompt","A person riding a spaceship","renderer","java"),400);
                json("jobs",obj("mode","image-to-video","prompt","test"),400);
                json("jobs",obj("mode","text-to-image","prompt","test","host","example.invalid"),400);
                json("jobs",obj("mode","text-to-image","prompt","test","width",63),400);
                json("jobs",obj("mode","text-to-image","prompt","test","seed",-1),400);
                json("jobs",obj("mode","text-to-image","prompt","test","black",201,"white",100),400);
                json("jobs",obj("mode","text-to-image","prompt","test","gamma",0),400);
                json("jobs",obj("mode","text-to-image","prompt","test","filter","unknown"),400);
                json("jobs",obj("mode","text-to-image","prompt","test","renderer","comfy","amount",50),400);
                call("uploads","image/png",new byte[32],null,415);
                call("uploads","video/mp4",new byte[32],null,415);
                byte[] truncated=new byte[32];
                System.arraycopy("ftyp".getBytes("US-ASCII"),0,truncated,4,4);
                call("uploads","video/mp4",truncated,null,415);
                call("uploads","audio/mp4",truncated,null,415);
                byte[] first=process("text-to-image","A blue whale gliding through space, violet galaxy and stars",null,examples);
                byte[] edited=process("image-to-image","Warm vintage film print",first,examples);
                check(!Arrays.equals(first,edited),"Image processing");
                byte[] clip=process("image-to-video","Slow zoom in with fireflies and sparkles",edited,examples);
                byte[] graded=process("video-to-video","Neon cyan and purple outlines",clip,examples);
                check(!Arrays.equals(clip,graded),"Video processing");
                String job=str(json("jobs",obj("mode","image-to-video","renderer","java","prompt","snow","input_id",upload(first,false),
                    "width",768,"height",512,"frames",81),202),"id","");
                json("jobs/"+job+"/cancel",obj(),200);
                waitFor(job,"cancelled");
                call("results/"+job+"/0",null,null,null,404);
                check(json("jobs",null,200).getAsJsonArray("jobs").size()==5,"Session job count");
            }
            try(java.util.stream.Stream<Path> files=Files.list(work.resolve("output"))){
                check(files.count()==4,"Persisted outputs");
            }
            try(java.util.stream.Stream<Path> scratch=Files.list(work.resolve("scratch"))){
                check(scratch.count()==0,"Temporary inputs removed");
            }
            System.out.println("Four desktop workflows, input restrictions, playback, ranges, cancellation and cleanup passed.");
        }finally{
            if(old==null)System.clearProperty("trinity.models");else System.setProperty("trinity.models",old);
            try(java.util.stream.Stream<Path> all=Files.walk(work)){
                for(Path file:all.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(file);
            }
        }
    }
}
