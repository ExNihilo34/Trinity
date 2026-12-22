package trinity;

import com.google.gson.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import static java.nio.charset.StandardCharsets.UTF_8;
import static trinity.Util.*;

/** Real isolated training workers and independent stores. All media is synthetic. */
public final class ModelProfilesTest {
    private interface Attempt{void run()throws Exception;}
    private static void check(boolean value){if(!value)throw new AssertionError();}
    private static void reject(int code,Attempt test)throws Exception{
        try{test.run();}catch(Problem expected){
            if(code!=expected.code)throw new AssertionError("Expected "+code+", got "+expected.code,expected);
            return;
        }
        throw new AssertionError("Expected rejection");
    }
    private static JsonObject settings(String mode,String engine,String route,String model){
        return obj("mode",mode,"renderer",engine,"route",route,"model",model,
                "width",512,"height",512,"steps",20,"cfg",7.5);
    }
    private static JsonObject request(int revision,String name,JsonObject settings){
        return obj("revision",revision,"name",name,"settings",settings);
    }
    private static JsonObject draft(int revision,String name){
        return request(revision,name,settings("text-to-image","java","java","java"));
    }
    private static JsonObject row(JsonObject data,int index){
        return data.getAsJsonArray("profiles").get(index).getAsJsonObject();
    }
    private static BufferedImage picture(){
        BufferedImage picture=new BufferedImage(79,53,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<53;y++)for(int x=0;x<79;x++){
            int v=40+2*x;
            picture.setRGB(x,y,(v+40)<<16 | v<<8 | (v-30));
        }
        return picture;
    }
    private static void train(Path dir)throws Exception{
        Path root=dir.resolve("learned");
        Path png=dir.resolve("private-example-one.png"),jpg=dir.resolve("private-example-two.jpg");
        check(ImageIO.write(picture(),"png",png.toFile()));
        check(ImageIO.write(picture(),"jpg",jpg.toFile()));
        ModelProfiles first=new ModelProfiles(root),second=new ModelProfiles(root);
        check(num(first.list(),"revision",-1)==0);
        JsonObject body=draft(0,"  Warm studio  ");
        JsonObject listing=first.save(body,Arrays.asList(png,jpg));
        check(num(listing,"revision",-1)==1 && !listing.toString().contains("appearance"));
        JsonObject item=row(listing,0);
        String id=str(item,"id","");
        check(id.matches("[0-9a-f]{32}") && str(item,"name","").equals("Warm studio"));
        check(bool(item,"trained",false) && num(item,"examples",-1)==2);
        check(str(item,"training","").equals("color"));
        check(!item.getAsJsonObject("settings").has("seed"));
        Path data=root.resolve("profiles-v1.json");
        String saved=new String(Files.readAllBytes(data),UTF_8);
        check(!saved.contains("private-example") && !saved.contains("prompt") &&
                !saved.contains("input_id") && !saved.contains("negative_prompt") && saved.length()<4096);
        check(Files.exists(png) && Files.exists(jpg));
        Files.delete(png);Files.delete(jpg);
        JsonObject stored=second.lookup(id);
        AppearanceModel learned=AppearanceModel.fromJson(stored.getAsJsonObject("appearance"));
        BufferedImage neutral=new BufferedImage(1,1,BufferedImage.TYPE_INT_RGB);
        neutral.setRGB(0,0,0x808080);
        int result=learned.transform(neutral,1).getRGB(0,0);
        check((result>>16&255)>(result&255)+45);
        stored.remove("appearance");
        item.getAsJsonObject("settings").addProperty("width",0);
        check(second.lookup(id).has("appearance") && num(row(first.list(),0).getAsJsonObject("settings"),"width",0)==512);
        reject(409,()->first.save(draft(1,"WARM STUDIO"),Collections.emptyList()));
        reject(409,()->second.save(draft(0,"Stale"),Collections.singletonList(png)));
        reject(409,()->second.remove(id,0));
        check(saved.equals(new String(Files.readAllBytes(data),UTF_8)));
        JsonObject empty=second.remove(id,1);
        check(num(empty,"revision",-1)==2 && empty.getAsJsonArray("profiles").isEmpty());
        reject(404,()->first.lookup(id));
        check(learned.transform(neutral,1).getRGB(0,0)==result);
    }
    private static JsonObject subject(int revision,String name,JsonObject settings){
        JsonObject body=request(revision,name,settings);
        body.addProperty("training","subject");
        return body;
    }
    private static void privacy(JsonObject listing){
        check(listing.size()==2);
        for(JsonElement e:listing.getAsJsonArray("profiles")){
            JsonObject row=e.getAsJsonObject();
            boolean guide="subject".equals(str(row,"training","none"));
            check(row.size()==(guide?8:6) && !row.has("appearance") && !row.has("subject"));
            check(row.has("guide_width")==guide && row.has("guide_height")==guide);
            if(guide){
                int w=num(row,"guide_width",-1),h=num(row,"guide_height",-1);
                check(Math.max(w,h)==120 && Math.min(w,h)>=30);
            }
            check(row.has("id") && row.has("name") && row.has("settings") &&
                    row.has("examples") && row.has("trained") && row.has("training"));
            check(bool(row,"trained",false)==!str(row,"training","").equals("none"));
        }
        check(!listing.toString().contains("directions") && !listing.toString().contains("private-example"));
    }
    private static BufferedImage sample(int width,int height,int shift){
        BufferedImage image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<height;y++)for(int x=0;x<width;x++){
            int dx=x-width/2-shift,dy=y-height/2;
            int color=Math.abs(dx)<22 && Math.abs(dy)<19?(186+shift)<<16 | 0x412a:0xdce9f2;
            image.setRGB(x,y,color);
        }
        return image;
    }
    private static void nearLimit(Path dir,JsonObject template,List<Path> examples)throws Exception{
        Path root=Files.createDirectory(dir.resolve("large")),file=root.resolve("profiles-v1.json");
        // Build a real, valid near-limit store without training dozens of copies.
        JsonArray all=new JsonArray();
        for(int i=0;i<36;i++){
            JsonObject item=template.deepCopy();
            item.addProperty("id",String.format(Locale.ROOT,"%032x",i+1));
            item.addProperty("name","Subject "+i);
            all.add(item);
        }
        try(Writer output=Files.newBufferedWriter(file,UTF_8)){
            GSON.toJson(obj("schema",2,"revision",36,"profiles",all),output);
        }
        long size=Files.size(file);
        check(size>4100000 && size<=4194304);
        ModelProfiles store=new ModelProfiles(root);
        JsonObject listing=store.list();
        privacy(listing);
        check(listing.getAsJsonArray("profiles").size()==36 && listing.toString().length()<20000);
        JsonObject body=subject(36,"Overflow",settings("text-to-image","java","java","java"));
        reject(413,()->store.save(body,examples));
        check(Files.size(file)==size && num(store.list(),"revision",-1)==36);
        JsonObject reduced=store.remove(str(row(listing,0),"id",""),36);
        privacy(reduced);
        check(num(reduced,"revision",-1)==37 && Files.size(file)<size);
    }
    private static void subjects(Path dir)throws Exception{
        Path root=Files.createDirectory(dir.resolve("subjects")),data=root.resolve("profiles-v1.json");
        // A pre-subject file containing both a settings preset and a color model.
        JsonObject java=settings("text-to-image","java","java","java");
        JsonObject colors=AppearanceModel.fit(Collections.singletonList(picture())).toJson();
        String oldId="00000000000000000000000000000001",colorId="00000000000000000000000000000002";
        JsonArray old=new JsonArray();
        old.add(obj("id",oldId,"name","Plain","settings",java,"trained",false,"examples",0));
        old.add(obj("id",colorId,"name","Tint","settings",java,"trained",true,"examples",1,"appearance",colors));
        byte[] legacy=GSON.toJson(obj("schema",1,"revision",13,"profiles",old)).getBytes(UTF_8);
        Files.write(data,legacy);
        ModelProfiles store=new ModelProfiles(root);
        JsonObject previous=store.list();
        privacy(previous);
        check(str(row(previous,0),"training","").equals("none"));
        check(str(row(previous,1),"training","").equals("color"));
        check(Arrays.equals(legacy,Files.readAllBytes(data)));
        Path first=dir.resolve("private-example-box-a.png"),second=dir.resolve("private-example-box-b.jpg");
        check(ImageIO.write(sample(120,96,-4),"png",first.toFile()));
        check(ImageIO.write(sample(120,120,4),"jpg",second.toFile()));
        List<Path> examples=Arrays.asList(first,second);
        JsonObject body=subject(13,"Case",java);
        for(String dimension:new String[]{"width","height"}){
            JsonObject oversized=body.deepCopy();
            oversized.getAsJsonObject("settings").addProperty(dimension,1544);
            reject(400,()->store.save(oversized,examples));
        }
        body.getAsJsonObject("settings").addProperty("width",1536);
        reject(400,()->store.save(body,Collections.emptyList()));
        reject(400,()->store.save(body,Collections.singletonList(first)));
        reject(400,()->store.save(body,Collections.nCopies(13,first)));
        reject(422,()->store.save(body,Arrays.asList(first,first)));
        for(String route:new String[]{"remote","auto"}){
            JsonObject unsafe=settings("text-to-image","local",route,"test.safetensors");
            reject(400,()->store.save(subject(13,"Unsafe",unsafe),examples));
        }
        for(JsonObject bad:new JsonObject[]{settings("text-to-image","comfy","comfy","test.safetensors"),
                settings("image-to-image","java","java","java"),settings("image-to-video","java","java","java"),
                settings("text-to-image","java","local","java"),settings("text-to-image","local","java","test.safetensors")})
            reject(400,()->store.save(subject(13,"Wrong workflow",bad),examples));
        for(JsonElement mode:new JsonElement[]{new JsonPrimitive("none"),new JsonPrimitive("other"),
                new JsonPrimitive(true),new JsonPrimitive(123),JsonNull.INSTANCE}){
            JsonObject invalid=body.deepCopy();invalid.add("training",mode);
            reject(400,()->store.save(invalid,examples));
        }
        JsonObject direct=body.deepCopy();direct.add("subject",obj());
        reject(400,()->store.save(direct,examples));
        check(Arrays.equals(legacy,Files.readAllBytes(data)));

        JsonObject listing=store.save(body,examples);
        privacy(listing);
        check(num(listing,"revision",-1)==14);
        JsonObject result=row(listing,2);
        String id=str(result,"id","");
        check(str(result,"training","").equals("subject") && num(result,"examples",0)==2);
        check(num(result,"guide_width",-1)==120 && num(result,"guide_height",-1)==96);
        check(num(read(data,null),"schema",-1)==2);
        ModelProfiles reopened=new ModelProfiles(root);
        check(reopened.lookup(colorId).get("appearance").equals(colors));
        check(str(reopened.lookup(oldId),"training","").equals("none"));
        JsonObject model=reopened.lookup(id).getAsJsonObject("subject");
        // Framing comes from the first picture. The worker must preserve order.
        check(num(model,"width",-1)==120 && num(model,"height",-1)==96);
        check(GSON.toJson(model).getBytes(UTF_8).length<=SubjectModel.MAX_JSON_BYTES);
        check(!new String(Files.readAllBytes(data),UTF_8).contains("private-example"));
        model.remove("mean");
        check(store.lookup(id).getAsJsonObject("subject").has("mean"));
        privacy(reopened.list());
        JsonObject local=settings("text-to-image","local","local","test.safetensors");
        JsonObject withLocal=reopened.save(subject(14,"Local case",local),Arrays.asList(second,first));
        privacy(withLocal);
        check(str(row(withLocal,3),"training","").equals("subject"));
        nearLimit(dir,store.lookup(str(row(withLocal,3),"id","")),examples);
        JsonObject explicit=draft(15,"Explicit colors");explicit.addProperty("training","color");
        reject(400,()->store.save(explicit,Collections.emptyList()));
        JsonObject tinted=store.save(explicit,examples);
        privacy(tinted);check(str(row(tinted,4),"training","").equals("color"));
        Files.delete(first);Files.delete(second);
        BufferedImage guide=SubjectModel.fromJson(reopened.lookup(id).getAsJsonObject("subject")).generate(120,96,7);
        check((guide.getRGB(60,48)&255)<100 && (guide.getRGB(3,3)&255)>180);
        byte[] valid=Files.readAllBytes(data);
        for(int variant=0;variant<7;variant++){
            JsonObject damaged=read(data,null),entry=row(damaged,2);
            switch(variant){
                case 0: entry.remove("training");break;
                case 1: entry.addProperty("training","color");break;
                case 2: entry.getAsJsonObject("subject").addProperty("mean","damaged");break;
                case 3: entry.add("appearance",colors);break;
                case 4: entry.addProperty("examples",1);break;
                case 5: entry.add("settings",settings("text-to-image","local","remote","test.safetensors"));break;
                default:damaged.addProperty("schema",1);
            }
            byte[] changed=GSON.toJson(damaged).getBytes(UTF_8);
            Files.write(data,changed);
            reject(409,reopened::list);
            reject(409,()->store.remove(oldId,16));
            check(Arrays.equals(Files.readAllBytes(data),changed));
            Files.write(data,valid);
        }
        reject(409,()->store.remove(id,14));
        privacy(store.remove(id,16));
        reject(404,()->reopened.lookup(id));
        check(reopened.lookup(colorId).has("appearance"));
    }
    private static void validate(Path dir)throws Exception{
        ModelProfiles store=new ModelProfiles(dir.resolve("validation"));
        for(String field:new String[]{"prompt","negative_prompt","input_id","audio_id","checkpoint","sharing","appearance"}){
            JsonObject value=draft(0,"Test");
            value.getAsJsonObject("settings").addProperty(field,"private-example");
            reject(400,()->store.save(value,Collections.emptyList()));
        }
        for(String name:new String[]{"","   ","C:/private-example","private\\name","password=example",
                String.join("",Collections.nCopies(65,"x"))})
            reject(400,()->store.save(draft(0,name),Collections.emptyList()));
        JsonObject local=settings("image-to-image","local","auto","../wrong.safetensors");
        reject(400,()->store.save(request(0,"Local",local),Collections.emptyList()));
        JsonObject movie=settings("video-to-video","java","java","java");
        movie.addProperty("fps","private-example");
        reject(400,()->store.save(request(0,"Movie",movie),Collections.emptyList()));
        movie.remove("fps");movie.addProperty("frames",12);
        reject(400,()->store.save(request(0,"Movie",movie),Collections.emptyList()));
        local.addProperty("model","example.safetensors");
        local.addProperty("strength",.31);local.addProperty("seed",0);
        local.addProperty("width",513);
        reject(400,()->store.save(request(0,"Local",local),Collections.emptyList()));
        local.addProperty("width",512);
        JsonObject result=store.save(request(0,"Local",local),Collections.emptyList());
        check(num(row(result,0).getAsJsonObject("settings"),"seed",-1)==0);
        check(!bool(row(result,0),"trained",true) && num(row(result,0),"examples",-1)==0);
        JsonObject wan=settings("image-to-video","comfy","comfy","wan");
        wan.addProperty("frames",34);
        reject(400,()->store.save(request(1,"Animation",wan),Collections.emptyList()));
        wan.addProperty("frames",33);
        reject(400,()->store.save(request(1,"Animation",wan),Collections.singletonList(dir.resolve("no-file"))));
        check(num(store.save(request(1,"Animation",wan),Collections.emptyList()),"revision",0)==2);
        JsonObject still=settings("text-to-image","comfy","comfy","name (v2).safetensors");
        check(num(store.save(request(2,"Comfy",still),Collections.emptyList()),"revision",0)==3);
        JsonObject remote=settings("text-to-image","local","remote","sd_xl_base_1.0.safetensors");
        check(num(store.save(request(3,"Helper",remote),Collections.emptyList()),"revision",0)==4);
        movie.remove("frames");movie.addProperty("strength",.8);
        check(num(store.save(request(4,"Movie",movie),Collections.emptyList()),"revision",0)==5);
    }
    private static void badMedia(Path dir)throws Exception{
        ModelProfiles store=new ModelProfiles(dir.resolve("media"));
        Path path=dir.resolve("bad.png");
        JsonObject body=draft(0,"Invalid");
        List<Path> files=Collections.singletonList(path);
        reject(400,()->store.save(body,Collections.nCopies(13,path)));
        reject(422,()->store.save(body,files));
        Files.write(path,new byte[50]);
        reject(422,()->store.save(body,files));
        check(ImageIO.write(new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB),"png",path.toFile()));
        reject(422,()->store.save(body,files));
        // A valid PNG header indicating an excessive decoded size.
        byte[] oversized=Files.readAllBytes(path);
        ByteBuffer.wrap(oversized).putInt(16,16000).putInt(20,16000);
        CRC32 crc=new CRC32();crc.update(oversized,12,17);
        ByteBuffer.wrap(oversized).putInt(29,(int)crc.getValue());
        Files.write(path,oversized);
        reject(422,()->store.save(body,files));
        try(FileChannel file=FileChannel.open(path,StandardOpenOption.WRITE)){
            file.position(32L*1024*1024);
            file.write(ByteBuffer.wrap(new byte[1]));
        }
        reject(413,()->store.save(body,files));
        check(num(store.list(),"revision",-1)==0);
    }
    private static void concurrency(Path dir)throws Exception{
        Path root=dir.resolve("simultaneous");
        ModelProfiles first=new ModelProfiles(root),second=new ModelProfiles(root);
        CountDownLatch gate=new CountDownLatch(1);
        ExecutorService threads=Executors.newFixedThreadPool(2);
        try{
            List<Future<Integer>> results=new ArrayList<>();
            for(ModelProfiles target:new ModelProfiles[]{first,second})results.add(threads.submit(()->{
                gate.await();
                try{return num(target.save(draft(0,target==first?"First":"Second"),Collections.emptyList()),"revision",-1);}
                catch(Problem failure){return failure.code;}
            }));
            gate.countDown();
            int a=results.get(0).get(5,TimeUnit.SECONDS),b=results.get(1).get(5,TimeUnit.SECONDS);
            check((a==1 && b==409) || (b==1 && a==409));
            check(second.list().getAsJsonArray("profiles").size()==1);
        }finally{threads.shutdownNow();}
        try(FileChannel lock=FileChannel.open(root.resolve("profiles-v1.lock"),StandardOpenOption.WRITE);
            FileLock held=lock.lock()){
            reject(409,first::list);
        }
        Path data=root.resolve("profiles-v1.json");
        byte[] valid=Files.readAllBytes(data);
        JsonObject extra=read(data,null);
        row(extra,0).getAsJsonObject("settings").addProperty("prompt","private-example");
        for(byte[] invalid:new byte[][]{new byte[0],"broken".getBytes(UTF_8),new byte[4*1024*1024+1],
                extra.toString().getBytes(UTF_8),obj("schema",4,"revision",1,"profiles",new JsonArray()).toString().getBytes(UTF_8)}){
            Files.write(data,invalid);
            reject(409,first::list);
            reject(409,()->second.save(draft(1,"Recovery"),Collections.emptyList()));
            check(Arrays.equals(invalid,Files.readAllBytes(data)));
        }
        Files.write(data,valid);
        check(num(second.list(),"revision",-1)==1);
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("trinity-training-");
        try{
            train(dir);validate(dir);badMedia(dir);concurrency(dir);subjects(dir);
        }finally{
            List<Path> paths=new ArrayList<>();
            try(Stream<Path> contents=Files.walk(dir)){contents.sorted(Comparator.reverseOrder()).forEach(paths::add);}
            for(Path path:paths)Files.deleteIfExists(path);
        }
        System.out.println("Color and subject profiles, migration, private persistence, media limits, shared revisions and recovery passed.");
    }
}
