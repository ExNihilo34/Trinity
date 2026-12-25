package trinity;

import com.google.gson.*;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;
import java.util.regex.*;
import static trinity.Util.*;

/** One owned sd-cli process per still. No listener, graph uploads or persistent GPU reservation. */
final class Diffusion {
    private static final String WEIGHTS="v1-5-pruned-emaonly-fp16.safetensors";
    private static final long BYTES=2132696762L;
    private static final String MODEL_SHA="e9476a13728cd75d8279f6ec8bad753a66a1957ca375a1464dc63b37db6e3916";
    // SHA-256 over the sorted release DLLs + sd-cli.exe, each prefixed by its name and a zero byte.
    private static final String ENGINE_SHA="27979fa2b5e849fe2175eff638bb904fb0f9f4482c0b1106b01efe0e48b003eb";
    private static final Pattern STEP=Pattern.compile("\\|\\s*(\\d{1,2})/(\\d{1,2})\\s+-");
    private static final String INSTALL="Run Install Local AI v2.80.0.cmd in the Trinity folder to install or verify SD 1.5.";
    private static final String[] HELP={
        "Describe the subject, setting and lighting. Start with a 512 × 512 image.",
        "Keep strength low to preserve the original. Increase it to redraw more of the image.",
        "SD 1.5 redraws the still once. Java adds motion such as a slow zoom or pan left.",
        "SD 1.5 restyles each source frame. Choose a constant-rate shot of 2–24 frames. The long edge is at most 512 pixels."
    };
    private static BasicFileAttributes verifiedModel;
    private static Path verifiedPath;
    private Diffusion(){}

    static Path home() {
        try{
            Path folder=Paths.get(Trinity.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent();
            return folder.resolve("../java-tools/trinity-ai").toAbsolutePath().normalize();
        }catch(Exception e){throw new Problem(503,INSTALL);}
    }
    private static boolean regular(Path path) {
        return Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS);
    }
    private static Path selected(Path base){
        return ModelLibrary.selected(base.resolve("models").resolve(WEIGHTS));
    }
    static void pin(JsonObject spec){
        Path model=selected(home());
        spec.addProperty("localModel",model.getFileName().toString());
    }
    private static String expected(Path model){
        return WEIGHTS.equals(model.getFileName().toString())?MODEL_SHA:ModelLibrary.sha256(model);
    }
    private static boolean installed(Path base,Path model) {
        Path engine=base.resolve("engine");
        try{
            return File.separatorChar=='\\' && model.getParent().equals(base.resolve("models")) && regular(model) &&
                (WEIGHTS.equals(model.getFileName().toString()) ? Files.size(model)==BYTES :
                    Files.size(model)==ModelLibrary.expectedSize(model) && expected(model)!=null && expected(model).matches("[0-9a-f]{64}")) &&
                regular(engine.resolve("sd-cli.exe")) && regular(engine.resolve("ggml-vulkan.dll")) &&
                regular(engine.resolve("stable-diffusion.dll"));
        }catch(IOException e){return false;}
    }
    static JsonObject defaults(String mode) {
        JsonObject spec=StudioSpec.defaults(mode);
        boolean movie=mode.endsWith("-to-video");
        spec.addProperty("steps",movie?12:16);
        if(movie || mode.equals("image-to-image"))spec.addProperty("strength",movie?.35:.5);
        return spec;
    }
    static JsonObject health() { return health(null); }
    static JsonObject health(String pinned) {
        if(pinned!=null && (!pinned.matches("(?i)[a-z0-9][a-z0-9._ -]{0,140}\\.safetensors") || pinned.contains("..")))
            throw new Problem(400,"Invalid profile model.");
        Path base=home(),model=pinned==null?selected(base):base.resolve("models").resolve(pinned);
        boolean ready=installed(base,model);
        JsonArray workflows=new JsonArray();
        for(int i=0;i<StudioSpec.MODES.size();i++){
            String mode=StudioSpec.MODES.get(i);
            workflows.add(obj("mode",mode,"configured",ready,"ready",ready,"blocked",!ready,
                    "detail",ready?HELP[i]:INSTALL,"defaults",defaults(mode)));
        }
        return obj("engine",obj("online",ready,"detail",ready?"On demand · "+model.getFileName().toString():INSTALL,
                "device","Stable Diffusion 1.5 · Vulkan","checkpoints",new JsonArray(),
                "ram_free_mb",null,"vram_free_mb",null),"workflows",workflows);
    }
    private static void digest(MessageDigest sum,Path path,AtomicBoolean stop)throws Exception{
        if(!regular(path))throw new Problem(503,INSTALL);
        byte[] block=new byte[1024*1024];
        try(InputStream in=Files.newInputStream(path)){
            for(int n;(n=in.read(block))!=-1;){
                Video.check(stop);
                sum.update(block,0,n);
            }
        }
    }
    private static String hex(MessageDigest hash){
        StringBuilder s=new StringBuilder();
        for(byte b:hash.digest())s.append(String.format(Locale.ROOT,"%02x",b&255));
        return s.toString();
    }
    private static synchronized void verify(Path engine,Path model,AtomicBoolean stop)throws Exception{
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        TreeSet<String> names=new TreeSet<>();
        names.add("sd-cli.exe");
        try(DirectoryStream<Path> files=Files.newDirectoryStream(engine)){
            for(Path file:files){
                String name=file.getFileName().toString();
                if(name.toLowerCase(Locale.ROOT).endsWith(".dll"))names.add(name);
            }
        }
        for(String name:names){
            hash.update(name.getBytes(StandardCharsets.UTF_8));hash.update((byte)0);
            digest(hash,engine.resolve(name),stop);
        }
        if(!ENGINE_SHA.equals(hex(hash)))throw new Problem(503,"Renderer verification failed. "+INSTALL);
        BasicFileAttributes attrs=Files.readAttributes(model,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(model.equals(verifiedPath) && verifiedModel!=null && attrs.size()==verifiedModel.size() &&
                attrs.lastModifiedTime().equals(verifiedModel.lastModifiedTime()) &&
                attrs.creationTime().equals(verifiedModel.creationTime()) &&
                Objects.equals(attrs.fileKey(),verifiedModel.fileKey()))return;
        digest(hash,model,stop);
        if(!hex(hash).equals(expected(model)))throw new Problem(503,"Model verification failed. "+INSTALL);
        verifiedModel=attrs;verifiedPath=model;
    }
    // Decode and crop in the bounded Java image worker before passing pixels to the image engine.
    static BufferedImage fit(BufferedImage source,int width,int height){
        BufferedImage image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        double scale=Math.max(width/(double)source.getWidth(),height/(double)source.getHeight());
        int w=(int)Math.round(source.getWidth()*scale),h=(int)Math.round(source.getHeight()*scale);
        Graphics2D g=image.createGraphics();
        try{
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(source,(width-w)/2,(height-h)/2,w,h,null);
        }finally{g.dispose();}
        return image;
    }
    private static int aligned(int pixels){return 64*((pixels+63)/64);}
    // The model encoder rounds to a 64-pixel grid. Replicate the source edges and trim them after sampling.
    static BufferedImage pad(BufferedImage image){
        int w=image.getWidth(),h=image.getHeight(),width=aligned(w),height=aligned(h);
        if(w==width && h==height)return image;
        int left=(width-w)/2,top=(height-h)/2;
        BufferedImage padded=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        int[] line=new int[width];
        for(int y=0;y<height;y++){
            int row=Math.max(0,Math.min(h-1,y-top));
            image.getRGB(0,row,w,1,line,left,width);
            Arrays.fill(line,0,left,line[left]);Arrays.fill(line,left+w,width,line[left+w-1]);
            padded.setRGB(0,y,width,1,line,0,width);
        }
        return padded;
    }
    static String plain(String text){
        // Keep input as one plain argument. External model tags, paths and flags are not accepted.
        String value=text.replace('"','\'').replace('\\',' ').replace('<',' ').replace('>',' ')
                .replaceAll("\\p{Cntrl}+"," ").trim();
        if(value.startsWith("-") || value.startsWith("@"))throw new Problem(400,"Begin the SD 1.5 prompt with a description.");
        return value;
    }
    private static void execute(List<String> command,Path work,AtomicBoolean stop,Consumer<String> report)throws Exception{
        ProcessBuilder builder=new ProcessBuilder(command).directory(work.toFile()).redirectErrorStream(true);
        Map<String,String> env=builder.environment();
        env.keySet().removeIf(k -> !k.matches("(?i)SystemRoot|WINDIR|TEMP|TMP|USERPROFILE|APPDATA|LOCALAPPDATA|ProgramData|ProgramFiles"));
        String root=env.get("SystemRoot");
        if(root!=null)env.put("PATH",root+"\\System32;"+root);
        Video.check(stop);
        Process child=builder.start();
        AtomicReference<String> latest=new AtomicReference<>();
        Thread drain=new Thread(()->{
            try(BufferedReader in=new BufferedReader(new InputStreamReader(child.getInputStream(),StandardCharsets.UTF_8))){
                for(String line;(line=in.readLine())!=null;){
                    Matcher m=STEP.matcher(line);
                    if(m.find() && !m.group(2).equals("1")){
                        if(m.group(1).equals(m.group(2)))latest.set("SD 1.5  ·  Finishing this pass…");
                        else latest.set("SD 1.5  ·  Step "+m.group(1)+" of "+m.group(2)+"…");
                    }
                }
            }catch(IOException ignored){}
        },"Trinity local AI progress");
        try{
            drain.setDaemon(true);drain.start();child.getOutputStream().close();
            long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(8);
            while(!child.waitFor(100,TimeUnit.MILLISECONDS)){
                Video.check(stop);
                if(System.nanoTime()>deadline)throw new Problem(408,"SD 1.5 timed out. Try a smaller image or fewer steps.");
                String step=latest.getAndSet(null);
                if(step!=null)report.accept(step);
            }
            Video.check(stop);
            if(child.exitValue()!=0)throw new Problem(502,"SD 1.5 stopped. Try 512 × 512, check the Vulkan driver or free GPU memory.");
        }finally{
            if(child.isAlive())child.destroyForcibly().waitFor(3,TimeUnit.SECONDS);
            child.getInputStream().close();
            drain.join(500);
        }
    }
    static void render(JsonObject spec,Path input,Path output,AtomicBoolean stop,Consumer<String> report)throws Exception{
        Video.check(stop);
        if(Files.exists(output,LinkOption.NOFOLLOW_LINKS))throw new Problem(409,"The destination already exists.");
        Path base=home(),engine=base.resolve("engine");
        Path model=spec.has("localModel")?base.resolve("models").resolve(str(spec,"localModel","")):selected(base);
        if(!installed(base,model))throw new Problem(503,INSTALL);
        String prompt=plain(str(spec,"prompt","")),negative=plain(str(spec,"negative_prompt",""));
        if(prompt.isEmpty())throw new Problem(400,"Describe the image to generate.");
        int width=num(spec,"width",512),height=num(spec,"height",512),steps=num(spec,"steps",16);
        report.accept("Checking the local SD 1.5 engine and weights…");
        verify(engine,model,stop);
        Path work=Files.createTempDirectory(output.toAbsolutePath().getParent(),"diffusion-");
        Path source=work.resolve("source.png"),result=work.resolve("result.png");
        try{
            int targetWidth=aligned(width),targetHeight=aligned(height);
            boolean large=targetWidth*targetHeight>786432;
            boolean refine=large && input==null;
            double scale=refine?768.0/Math.max(targetWidth,targetHeight):1;
            int startWidth=Math.max(64,64*(int)Math.round(targetWidth*scale/64));
            int startHeight=Math.max(64,64*(int)Math.round(targetHeight*scale/64));
            List<String> args=new ArrayList<>(Arrays.asList(engine.resolve("sd-cli.exe").toString(),
                    "-m",model.toString(),"--backend",
                    !large && targetWidth*targetHeight>=262144?"te=cpu,vae=cpu,diffusion=vulkan0":"vulkan0",
                    "--mmap","--disable-image-metadata",
                    "--sampling-method","euler_a","-W",Integer.toString(startWidth),"-H",Integer.toString(startHeight),
                    "-s",Integer.toString(num(spec,"seed",0)),"--steps",Integer.toString(steps),
                    "--cfg-scale",Double.toString(spec.get("cfg").getAsDouble()),"-p",prompt,"-o","result.png"));
            if(large)Collections.addAll(args,"--vae-tiling","--vae-tile-size","256","--vae-tile-overlap","0.25","--batched-cfg","off");
            if(refine)Collections.addAll(args,"--hires","--hires-upscaler","Lanczos","--hires-denoising-strength","0.35",
                    "--hires-width",Integer.toString(targetWidth),"--hires-height",Integer.toString(targetHeight),
                    "--hires-steps",Integer.toString(Math.min(steps,24)));
            if(!negative.isEmpty())Collections.addAll(args,"-n",negative);
            if(input!=null){
                report.accept("Preparing the source image…");
                StudioCodec.run(obj("mode","image-to-image","renderer","local","width",width,"height",height),
                        input,source,stop,report);
                Video.check(stop);
                Collections.addAll(args,"-i","source.png","--strength",Double.toString(spec.get("strength").getAsDouble()));
            }
            report.accept("Starting Stable Diffusion 1.5…");
            execute(args,work,stop,report);
            if(!regular(result) || Files.size(result)>16L*1024*1024)throw new Problem(502,"SD 1.5 did not finish the PNG.");
            BufferedImage pixels=StudioCodec.image(result);
            if(pixels.getWidth()!=targetWidth || pixels.getHeight()!=targetHeight)
                throw new Problem(502,"SD 1.5 returned an unexpected image size.");
            if(targetWidth!=width || targetHeight!=height){
                BufferedImage crop=pixels.getSubimage((targetWidth-width)/2,(targetHeight-height)/2,width,height);
                if(!javax.imageio.ImageIO.write(crop,"png",result.toFile()))throw new IOException();
            }
            Video.check(stop);
            Files.move(result,output);
        }finally{
            Files.deleteIfExists(result);
            Files.deleteIfExists(source);
            Files.deleteIfExists(work);
        }
    }
}
