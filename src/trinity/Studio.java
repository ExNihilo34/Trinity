package trinity;

import com.google.gson.*;
import com.sun.net.httpserver.Headers;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.*;
import static trinity.Util.*;

/** One render at a time. Uploads belong to this session. Finished files survive closing Trinity.
 * Job descriptions and prompts are held only in this session. No path comes from requests. */
final class Studio implements AutoCloseable {
    interface Renderer {
        JsonObject run(JsonObject spec,Path source,Path audio,Path result,AtomicBoolean stop,
                       Consumer<String> progress) throws Exception;
    }
    private static final String ID="[a-f0-9]{32}";
    private static final Pattern JOB=Pattern.compile("jobs/("+ID+")(/cancel|/source|/example)?");
    private static final Pattern RESULT=Pattern.compile("results/("+ID+")/0");
    private static final Pattern PROJECT=Pattern.compile("projects/("+ID+")\\.mnem");
    private Task exporting;
    private static final Pattern RANGE=Pattern.compile("bytes=([0-9]{0,14})-([0-9]{0,14})");
    private static final int MIB=1<<20;
    private static final int MAX_PENDING=8, MAX_SOURCES=16;
    private final Path work, renders;
    private final Renderer renderer;
    private final ModelProfiles profiles;
    private final Semaphore training=new Semaphore(1);
    private final Map<String,Source> uploads=new LinkedHashMap<>();
    // Training examples cannot be selected as render inputs, consumed by a helper,
    // or evict the user's working source. They expire even if a client disconnects.
    private final Map<String,Source> examples=new LinkedHashMap<>();
    private final LinkedHashMap<String,Task> tasks=new LinkedHashMap<>();
    private final ScheduledExecutorService clean=Executors.newSingleThreadScheduledExecutor(r -> daemon(r,"Studio cleanup"));
    boolean hasRenders(){return queue.getActiveCount()!=0 || !queue.getQueue().isEmpty();}
    private final ThreadPoolExecutor queue=new ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(MAX_PENDING),r -> daemon(r,"Studio renders"));
    private final Semaphore probes=new Semaphore(2);
    private final AtomicBoolean closing=new AtomicBoolean();
    private int incoming;
    private long reserved,inFlight;
    private static Thread daemon(Runnable r,String name) {
        Thread thread=new Thread(r,name);
        thread.setDaemon(true);
        return thread;
    }
    private static String key() { return UUID.randomUUID().toString().replace("-",""); }
    private static Path folder(Path p) throws IOException {
        Files.createDirectories(p);
        if (Files.isSymbolicLink(p) || !Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Use a local media folder.");
        return p;
    }
    Studio(Path data) throws IOException {this(data,RenderPipeline::run);}
    Studio(Path data,Renderer renderer) throws IOException {
        this.renderer=Objects.requireNonNull(renderer);
        profiles=new ModelProfiles(Paths.get(System.getProperty("trinity.profiles",data.resolve("profiles").toString())));
        work=folder(data.resolve("scratch"));
        renders=folder(data.resolve("output"));
        // Only our own interrupted scratch files are eligible for cleanup.
        StudioScratch.recover(work);
        clean.scheduleAtFixedRate(this::expire,60,60,TimeUnit.SECONDS);
    }
    private static final class Source {
        final Path path;
        final long length, created=System.nanoTime();
        final String kind;
        int uses;
        boolean released;
        final boolean privateSource;
        Source(Path p,long size,String type,boolean localOnly) {
            path=p;length=size;kind=type;privateSource=localOnly;
        }
    }
    private static void discard(Path p) {
        if(p!=null) try{ Files.deleteIfExists(p); } catch(IOException | SecurityException ignored) {}
    }
    private synchronized void expire() {
        expire(uploads,TimeUnit.HOURS.toNanos(1));
        expire(examples,TimeUnit.MINUTES.toNanos(10));
    }
    private void expire(Map<String,Source> staged,long maxAge){
        Iterator<Source> items=staged.values().iterator();
        while(items.hasNext()){
            Source file=items.next();
            if(file.uses==0 && System.nanoTime()-file.created>=maxAge){
                items.remove();
                release(file);
            }
        }
    }
    private synchronized void release(Source source) {
        if(source!=null && !source.released) {
            source.released=true;
            reserved-=source.length;
            discard(source.path);
        }
    }
    private long space() throws IOException {return Files.getFileStore(work).getUsableSpace();}
    private static void checkFormat(Path file,String ext) throws IOException {
        byte[] b=new byte[16];
        try (DataInputStream stream=new DataInputStream(Files.newInputStream(file))) {stream.readFully(b);}
        if(ext.equals(".png") && b[0]==(byte)137 && b[1]==80 && b[2]==78 && b[3]==71 && b[4]==13 && b[5]==10 && b[6]==26 && b[7]==10) return;
        if(ext.equals(".jpg") && b[0]==-1 && b[1]==-40 && b[2]==-1) return;
        if(ext.equals(".mp4") && b[4]=='f' && b[5]=='t' && b[6]=='y' && b[7]=='p') return;
        String prefix=new String(b,java.nio.charset.StandardCharsets.ISO_8859_1);
        if(ext.equals(".m4a") && prefix.startsWith("ftyp",4))return;
        if(ext.equals(".webm") && b[0]==26 && b[1]==69 && b[2]==-33 && b[3]==-93)return;
        if(ext.equals(".mp3") && (prefix.startsWith("ID3") || b[0]==-1 && (b[1]&224)==224))return;
        if(prefix.startsWith("RIFF") && (ext.equals(".webp") && prefix.startsWith("WEBP",8)
                || ext.equals(".wav") && prefix.startsWith("WAVE",8)))return;
        throw new Problem(415,"The contents do not match the selected file format.");
    }
    private static long size(Headers h) {
        String s=h.getFirst("Content-Length");
        if(s==null || h.get("Content-Length").size()!=1 || !s.matches("[0-9]{1,10}"))
            throw new Problem(411,"Send a fixed-length request.");
        return Long.parseLong(s);
    }
    private JsonObject upload(Request r) throws IOException {
        Headers h=r.exchange.getRequestHeaders();
        boolean example=h.containsKey("X-Trinity-Example");
        if(example && (h.get("X-Trinity-Example").size()!=1 || !"1".equals(h.getFirst("X-Trinity-Example"))))
            throw new Problem(400,"Use the training image control.");
        boolean restricted=h.containsKey("X-Trinity-Local-Only");
        if(restricted && (example || h.get("X-Trinity-Local-Only").size()!=1 ||
                !"1".equals(h.getFirst("X-Trinity-Local-Only"))))
            throw new Problem(400,"Choose a private source or a training example separately.");
        return upload(h.getFirst("Content-Type"),size(h),r.exchange.getRequestBody(),example,restricted);
    }
    /** Snapshot a completed result locally through the same quota, validation and cleanup as a file upload. */
    private JsonObject reuse(Task item,boolean example) throws IOException {
        if(!item.complete() || !Files.isRegularFile(item.output,LinkOption.NOFOLLOW_LINKS))
            throw new Problem(404,"Choose a finished result in Recent jobs.");
        if(example && !"image".equals(item.kind))throw new Problem(415,"Select a finished still picture for training.");
        String type=item.kind.equals("video")?"video/mp4":"image/png";
        try(java.nio.channels.SeekableByteChannel file=Files.newByteChannel(item.output,
                StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){
            return upload(type,file.size(),java.nio.channels.Channels.newInputStream(file),example,item.privateSource);
        }catch(NoSuchFileException missing){
            throw new Problem(404,"This result was moved. Choose the saved file instead.");
        }
    }
    JsonObject upload(String type,long n,InputStream body) throws IOException {
        return upload(type,n,body,false,false);
    }
    private JsonObject upload(String type,long n,InputStream body,boolean example,boolean privateSource) throws IOException {
        if(example && !("image/png".equals(type) || "image/jpeg".equals(type)))
            throw new Problem(415,"Use a PNG or JPEG example.");
        if(example && n>32L*MIB)throw new Problem(413,"Use training pictures up to 32 MiB each.");
        String ext;
        if(type==null)throw new Problem(415,"Specify the media file type.");
        switch(type){
            case "image/jpeg":ext=".jpg";break;
            case "image/png":ext=".png";break;
            case "image/webp":ext=".webp";break;
            case "video/mp4":ext=".mp4";break;
            case "video/webm":ext=".webm";break;
            case "audio/wav":case "audio/x-wav":ext=".wav";break;
            case "audio/mpeg":ext=".mp3";break;
            case "audio/mp4":ext=".m4a";break;
            default:throw new Problem(415,"Choose a supported image, movie or soundtrack.");
        }
        String kind=type.split("/")[0],token=key();
        if(n<16 || n>(kind.equals("video")?1024L:128L)*MIB)
            throw new Problem(413,"Use a nonempty source up to 1 GiB for video or 128 MiB for audio or images.");
        Source src=new Source(work.resolve("source-"+token+ext),n,kind,privateSource);
        expire();
        synchronized(this) {
            if(closing.get())throw new Problem(503,"Studio is closing.");
            if(incoming>=2)throw new Problem(429,"Wait for the current uploads to finish.");
            if(reserved+n>4096L*MIB)
                throw new Problem(429,"Too many staged files. Finish queued jobs or restart Trinity.");
            if(space()<inFlight+n+512L*MIB)throw new Problem(507,"Free some space before uploading.");
            reserved+=n;inFlight+=n;incoming++;
        }
        boolean created=false,committed=false;
        try {
            try(OutputStream out=Files.newOutputStream(src.path,StandardOpenOption.CREATE_NEW)){
                created=true;
                copy(body,out,n);
            }catch(EOFException shortBody){throw new Problem(400,"The upload was interrupted. Select the file again.");}
            if(closing.get())throw new Problem(503,"Studio is closing.");
            checkFormat(src.path,ext);
            if(!kind.equals("image")){
                try{Video.probe(src.path,kind.equals("audio"),closing);}
                catch(Problem e){
                    if(closing.get())throw new Problem(503,"Studio is closing.");
                    throw e;
                }
                catch(Exception e){throw new Problem(415,"Could not read the media. Check the file and the FFmpeg tools in bin.");}
            }
            synchronized(this){
                if(closing.get())throw new Problem(503,"Studio is closing.");
                // Invalid or interrupted replacements must never evict a working source.
                if(example){
                    if(examples.size()>=24)throw new Problem(429,"Other training images are waiting. Finish or close the other profile editor.");
                    examples.put(token,src);
                }else if(uploads.size()>=MAX_SOURCES) {
                    Iterator<Source> oldest=uploads.values().iterator();
                    while(oldest.hasNext()){
                        Source old=oldest.next();
                        if(old.uses==0){oldest.remove();release(old);break;}
                    }
                    if(uploads.size()>=MAX_SOURCES)throw new Problem(429,"All staged files are in use. Wait for a job to finish.");
                }
                if(!example)uploads.put(token,src);
                committed=true;
            }
            JsonObject response=obj("id",token,"kind",kind);
            if(privateSource)response.addProperty("private_source",true);
            return response;
        }finally{
            synchronized(this){
                incoming--;inFlight-=n;
                if(!committed){
                    if(created)release(src);
                    else reserved-=n;
                }
                notifyAll();
            }
        }
    }
    private synchronized void done(Source src){
        if(src!=null && --src.uses==0 && closing.get())release(src);
    }
    private final class Task implements Runnable {
        final JsonObject spec;
        final String id=key(), created=now(), ext, kind, renderer;
        final Path output, temp;
        final Source source,track;
        volatile JsonObject metadata;
        final AtomicBoolean cancelled=new AtomicBoolean();
        final long submittedAt=System.nanoTime();
        long startedAt,finishedAt;
        String phase="queued", detail="Waiting for a free render slot.";
        private JsonObject profile;
        private final String profileId;
        private final boolean modelOnly;
        private JsonObject recipe;
        private String trainingKind;
        // Follow in-session reuse across edits and animations, even after a profile is removed.
        final boolean privateSource;
        Task(JsonObject request,Source src,Source audio,JsonObject profile) {
            this.profile=profile;
            profileId=profile==null?null:str(profile,"id","");
            modelOnly=profile!=null && bool(profile,"model_only",false);
            track=audio;
            spec=request; source=src;
            boolean video=str(request,"mode","").endsWith("-to-video");
            kind=video?"video":"image"; ext=video?".mp4":".png";
            renderer=str(request,"renderer","java");
            privateSource=(src!=null && src.privateSource) || (profile!=null && profile.has("subject"));
            if(privateSource && !renderer.matches("java|local|grade"))
                throw new Problem(409,"Private sources stay on this computer. Choose Java or Local AI.");
            if("local".equals(renderer)){
                Diffusion.pin(spec);
                WorkerPool.instance().pin(spec);
                if(privateSource && !"local".equals(str(spec,"poolMode","")))
                    throw new Problem(409,"For a private source choose Local only in Computers, or select Java.");
            }
            if(profile!=null)ProfileRender.bind(spec,profile);
            temp=work.resolve("render-"+id+ext);
            output=renders.resolve("Trinity-"+id+"-1"+ext);
        }
        synchronized void state(String next,String text){
            if("checking".equals(next))startedAt=System.nanoTime();
            phase=next;
            detail=text;
            if(!pending() && finishedAt==0)finishedAt=System.nanoTime();
        }
        synchronized boolean pending(){return phase.equals("queued")||phase.equals("running")||phase.equals("checking");}
        synchronized boolean complete(){return phase.equals("completed");}
        Path original(){return StudioCodec.underlying(temp);}
        void cancel(){
            boolean removed=false;
            synchronized(this){
                if(!pending())return;
                cancelled.set(true);
                if(phase.equals("queued")){
                    removed=queue.remove(this);
                    state("cancelled","Cancelled before rendering.");
                }else detail="Stopping…";
            }
            // A dequeued task still owns its references, even before it acquires this lock.
            // Release under the Studio lock only after giving up the task lock.
            if(removed)releaseInputs();
        }
        void releaseInputs(){
            // History only needs the safe settings snapshot and ID. Drop private coefficients.
            profile=null;
            done(source);done(track);
        }
        synchronized JsonObject json() {
            JsonArray results=new JsonArray();
            if(phase.equals("completed")) results.add(obj("kind",kind,"filename",output.getFileName().toString(),
                "url","/api/results/"+id+"/0"));
            JsonObject job=obj("id",id,"mode",spec.get("mode"),"prompt",spec.get("prompt"),"seed",spec.get("seed"),
                "renderer",renderer,"created_at",created,"status",phase,"detail",detail,"results",results);
            long end=finishedAt==0 ? System.nanoTime() : finishedAt;
            long begin=startedAt==0 ? end : startedAt;
            if(profileId!=null)job.addProperty(modelOnly?"model_profile_id":"profile_id",profileId);
            if(privateSource)job.addProperty("private_source",true);
            if(complete() && recipe!=null){
                job.add("recipe",recipe.deepCopy());
                job.addProperty("training",trainingKind);
            }
            job.addProperty("wait_ms",TimeUnit.NANOSECONDS.toMillis(begin-submittedAt));
            job.addProperty("render_ms",TimeUnit.NANOSECONDS.toMillis(end-begin));
            if(spec.has("width") && spec.has("height") && !"video-to-video".equals(str(spec,"mode",""))){
                job.add("width",spec.get("width"));
                job.add("height",spec.get("height"));
            }
            if(metadata!=null && complete()){
                job.add("video",metadata);
                job.addProperty("preview",bool(metadata,"nativePreview",false));
            }
            return job;
        }
        public void run(){
            String failure="Rendering stopped. Check the input format and available disk space.";
            try {
                synchronized(this) {
                    if(cancelled.get())return;
                    state("checking","Checking local files and free space…");
                }
                if(space()<(kind.equals("video")?1536L:512L)*MIB)throw new Problem(507,"Free 1.5 GiB for video or 512 MiB for an image.");
                Path input=source==null?null:source.path;
                if(input!=null && !Files.isRegularFile(input,LinkOption.NOFOLLOW_LINKS)) throw new Problem(400,"Please choose the source again.");
                if(track!=null && !Files.isRegularFile(track.path,LinkOption.NOFOLLOW_LINKS))throw new Problem(400,"Please choose the soundtrack again.");
                boolean comfy="comfy".equals(renderer);
                Consumer<String> progress=line->{
                    synchronized(this) {
                        if(!cancelled.get() && pending()) state("running",line);
                    }
                };
                boolean local="local".equals(renderer);
                progress.accept(local?"Preparing the selected model…":comfy?"Checking ComfyUI input…":"Rendering in Java…");
                Video.check(cancelled);
                if(local)WorkerPool.instance().prepare(spec,cancelled);
                Video.check(cancelled);
                boolean subject=profile!=null && profile.has("subject");
                if(subject){
                    progress.accept("Sampling your trained subject on this computer…");
                    if(local){
                        JsonObject request=ProfileRender.redraw(profile,spec);
                        Path guide=work.resolve("source-"+key()+".png");
                        try{
                            ProfileRender.guide(profile,spec,guide,cancelled);
                            metadata=Studio.this.renderer.run(request,guide,null,temp,cancelled,progress);
                        }finally{discard(guide);}
                    }else ProfileRender.guide(profile,spec,temp,cancelled);
                }else metadata=Studio.this.renderer.run(spec,input,track==null?null:track.path,temp,cancelled,progress);
                if(cancelled.get())return;
                if(!Files.isRegularFile(temp,LinkOption.NOFOLLOW_LINKS) || Files.size(temp)<32 || Files.size(temp)>(kind.equals("video")?1024L:256L)*MIB)
                    throw new Problem(502,"The renderer did not produce a supported file.");
                checkFormat(temp,ext);
                if(profile!=null && profile.has("appearance") && num(profile,"color_mix",100)>0 && kind.equals("image")){
                    progress.accept("Applying the trained color profile…");
                    ProfileRender.apply(profile,temp,cancelled);
                }
                synchronized(this) {
                    if(cancelled.get() || closing.get()){
                        cancelled.set(true);
                        return;
                    }
                    recipe=RenderRecipe.capture(spec,profile);
                    trainingKind=subject?"subject":profile!=null && profile.has("appearance")?"color":"none";
                    Files.move(temp,output);
                    state("completed",subject && !local?"Sampled directly from the trained subject.":local?"Rendered with "+str(spec,"poolModel","the selected model")+".":comfy?"Rendered with local ComfyUI.":"Rendered in Java.");
                }
            } catch(Problem problem) { failure=problem.getMessage(); }
            catch(InterruptedException stopped){Thread.currentThread().interrupt();cancelled.set(true);}
            catch(Exception ignored) { /* Report a safe, stable message without local paths or command output. */ }
            finally {
                discard(temp);
                if(!complete()) discard(original());
                releaseInputs();
                // Publish exactly one terminal outcome, including after a cancelled codec throws.
                synchronized(this){
                    if(pending()){
                        if(cancelled.get())state("cancelled","Rendering cancelled.");
                        else state("failed",failure);
                    }
                }
            }
        }
    }

    JsonObject submit(JsonObject input) {
        JsonObject profile=null;
        if(input.has("model_profile_id")){
            input=input.deepCopy();
            JsonObject saved=lookupProfile(str(input,"model_profile_id",""));
            input.remove("model_profile_id");
            profile=ProfileRender.refinementModel(input,saved);
        }else if(input.has("profile_id")){
            input=input.deepCopy();
            profile=lookupProfile(str(input,"profile_id",""));
            input.remove("profile_id");
            JsonObject saved=profile.getAsJsonObject("settings");
            for(String key:new String[]{"color_mix","subject_redraw"})
                if(saved.has(key) && !input.has(key))input.add(key,saved.get(key));
            if(profile.has("subject"))ProfileRender.subjectRequest(input,profile);
            if(input.has("color_mix")){
                if(!profile.has("appearance"))throw new Problem(400,"Select a trained color profile first.");
                JsonElement blend=input.remove("color_mix");
                if(!blend.isJsonPrimitive() || !blend.getAsJsonPrimitive().isNumber() ||
                        !blend.getAsString().matches("0|[1-9][0-9]?|100"))
                    throw new Problem(400,"Choose a color mix from 0 to 100 percent.");
                profile.add("color_mix",blend);
            }
        }
        return enqueue(input,profile);
    }
    private synchronized JsonObject enqueue(JsonObject input,JsonObject profile) {
        if(closing.get()) throw new Problem(503,"Studio is closing.");
        JsonObject spec=StudioSpec.validate(input,profile!=null && profile.has("subject") && "java".equals(str(input,"renderer","")));
        expire();
        if(tasks.values().stream().filter(Task::pending).count()>=MAX_PENDING)
            throw new Problem(429,"The render queue is full. Wait for a job to finish.");
        String id=str(spec,"input_id","");
        Source src=uploads.get(id);
        if(!id.isEmpty() && (src==null || !str(spec,"mode","").startsWith(src.kind+"-")))
            throw new Problem(400,"The source is missing, expired or the wrong type. Select the file again.");
        Source audio=uploads.get(str(spec,"audio_id",""));
        if(spec.has("audio_id") && (audio==null || !audio.kind.equals("audio")))throw new Problem(400,"Choose a soundtrack again.");
        Task task=new Task(spec,src,audio,profile);
        if(src!=null)src.uses++;
        if(audio!=null)audio.uses++;
        try{queue.execute(task);}
        catch(RejectedExecutionException busy){
            task.releaseInputs();
            throw new Problem(429,"The render queue is busy. Try again shortly.");
        }
        tasks.put(task.id,task);
        if(tasks.size()>50) {
            Iterator<Task> it=tasks.values().iterator();
            while(it.hasNext()) {
                Task old=it.next();
                if(!old.pending()){
                    if(exporting!=old)discard(old.original());
                    it.remove();
                    break;
                }
            }
        }
        return summary(task);
    }
    // Take the Studio lock before individual Task locks, including on cancellation.
    private synchronized JsonObject summary(Task item){
        JsonObject row=item.json();
        if("queued".equals(str(row,"status",""))){
            int ahead=0;
            for(Task candidate:tasks.values()){
                if(candidate==item)break;
                if(candidate.pending())ahead++;
            }
            row.addProperty("ahead",ahead);
            if(ahead>0)row.addProperty("detail","Waiting behind "+ahead+(ahead==1?" job.":" jobs."));
        }
        return row;
    }
    synchronized JsonObject list(){
        List<Task> reverse=new ArrayList<>(tasks.values());
        Collections.reverse(reverse);
        JsonArray jobs=new JsonArray();
        for(Task task:reverse)jobs.add(summary(task));
        return obj("jobs",jobs);
    }
    private synchronized Task task(String id) {
        Task task=tasks.get(id);
        if(task==null)throw new Problem(404,"This job is no longer in the recent list.");
        return task;
    }
    JsonObject job(String id,boolean cancel) {
        Task item=task(id);
        if(cancel)item.cancel();
        return summary(item);
    }
    private void copy(InputStream in,OutputStream out,long length) throws IOException {
        byte[] buffer=new byte[65536];
        while(length>0) {
            if(closing.get())throw new Problem(503,"Studio is closing.");
            int n=in.read(buffer,0,(int)Math.min(length,buffer.length));
            if(n<0)throw new EOFException();
            out.write(buffer,0,n);
            length-=n;
        }
    }
    private void result(Request r,Task task) throws IOException {
        Path path=task.output;
        if(!"completed".equals(str(task.json(),"status","")) || !Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))
            throw new Problem(404,"This result is not available.");
        Headers in=r.exchange.getRequestHeaders(), out=r.exchange.getResponseHeaders();
        String range=in.getFirst("Range");
        long len=Files.size(path),start=0,end=len-1;
        if(range!=null){
            out.set("Content-Range","bytes */"+len);
            Matcher m=RANGE.matcher(range);
            if(in.get("Range").size()!=1 || !m.matches() || range.equals("bytes=-"))
                throw new Problem(416,"Use one byte range.");
            if(m.group(1).isEmpty()) {
                long suffix=Long.parseLong(m.group(2));
                start=Math.max(0,len-suffix);
            }else{
                start=Long.parseLong(m.group(1));
                if(!m.group(2).isEmpty())end=Math.min(len-1,Long.parseLong(m.group(2)));
            }
            if(start>end || start>=len) throw new Problem(416,"Byte range outside file.");
            out.set("Content-Range","bytes "+start+"-"+end+"/"+len);
        }
        out.set("Accept-Ranges","bytes");
        out.set("Content-Type",task.kind.equals("video")?"video/mp4":"image/png");
        out.set("Content-Disposition","inline; filename=\""+path.getFileName()+"\"");
        long n=end-start+1;
        boolean head="HEAD".equals(r.method);
        if(head)out.set("Content-Length",Long.toString(n));
        try (FileInputStream file=new FileInputStream(path.toFile())) {
            file.getChannel().position(start);
            r.exchange.sendResponseHeaders(range==null?200:206,head?-1:n);
            if(!head) copy(file,r.exchange.getResponseBody(),n);
        }
    }

    private void project(Request r, Task task) throws IOException {
        synchronized(this) {
            if(closing.get())throw new Problem(503,"Studio is closing.");
            if(tasks.get(task.id)!=task || !task.complete() || !task.kind.equals("image") ||
                    !Files.isRegularFile(task.output,LinkOption.NOFOLLOW_LINKS))
                throw new Problem(404,"Choose a completed image to save a Mnemosyne project.");
            if(exporting!=null)throw new Problem(429,"Wait for the current project export to finish.");
            exporting=task;
        }
        try {
            Path before=task.original();
            byte[] bytes;
            try {
                bytes=MnemosyneProject.export(task.output,Files.isRegularFile(before,LinkOption.NOFOLLOW_LINKS)?before:null);
            } catch(IOException invalid) {
                throw new Problem(422,"Could not export this image as a project. Save the PNG instead.");
            }
            r.exchange.getResponseHeaders().set("Content-Disposition","attachment; filename=\"Trinity-"+task.id+".mnem\"");
            r.send(200,"application/octet-stream",bytes);
        } finally {
            synchronized(this) {
                exporting=null;
                if(closing.get() || tasks.get(task.id)!=task)discard(task.original());
            }
        }
    }
    private JsonObject lookupProfile(String id){
        if(!id.matches(ID))throw new Problem(400,"Use a valid profile ID.");
        try{
            JsonObject found=profiles.lookup(id);
            if(found==null)throw new Problem(404,"That profile is no longer available.");
            return found;
        }catch(Problem error){throw error;}
        catch(Exception unavailable){throw new Problem(409,"Unable to open that profile. Check Profiles.");}
    }
    private synchronized JsonObject discardExamples(JsonObject body){
        if(body.size()!=1 || !body.has("examples") || !body.get("examples").isJsonArray() ||
                body.getAsJsonArray("examples").size()>12)throw new Problem(400,"Choose up to 12 training images.");
        JsonArray ids=body.getAsJsonArray("examples");
        for(JsonElement id:ids)
            if(!id.isJsonPrimitive() || !id.getAsJsonPrimitive().isString() || !id.getAsString().matches(ID))
                throw new Problem(400,"Use valid training image IDs.");
        for(JsonElement id:ids)release(examples.remove(id.getAsString()));
        return obj("ok",true);
    }
    JsonObject saveProfile(JsonObject body)throws Exception{
        if(!body.has("settings") || !body.get("settings").isJsonObject() ||
                body.has("examples") && !body.get("examples").isJsonArray())
            throw new Problem(400,"Supply settings and a list of examples.");
        if(!training.tryAcquire())throw new Problem(429,"Wait for the current profile to finish.");
        List<Source> held=new ArrayList<>();
        List<Path> files=new ArrayList<>();
        try{
            JsonObject copy=body.deepCopy();
            JsonElement ids=copy.remove("examples");
            if(ids!=null){
                if(ids.getAsJsonArray().size()>12)throw new Problem(400,"Use at most 12 training images.");
                synchronized(this){
                    for(JsonElement value:ids.getAsJsonArray()){
                        if(!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
                            throw new Problem(400,"Choose your training pictures again.");
                        Source source=examples.get(value.getAsString());
                        // Older local clients use a fresh ordinary upload for each example.
                        if(source==null)source=uploads.get(value.getAsString());
                        if(source==null || !source.kind.equals("image") || source.uses!=0 || held.contains(source))
                            throw new Problem(409,"Choose separate, available pictures for training.");
                        held.add(source);files.add(source.path);
                    }
                    for(Source source:held)source.uses++;
                    for(JsonElement value:ids.getAsJsonArray()){
                        examples.remove(value.getAsString());
                        uploads.remove(value.getAsString());
                    }
                }
            }
            JsonObject settings=copy.getAsJsonObject("settings");
            JsonObject previous=settings.has("source_profile")?lookupProfile(str(settings,"source_profile","")):null;
            settings.remove("source_profile");
            copy.add("settings",ProfileRender.identify(settings,previous));
            return profiles.save(copy,files);
        }finally{
            synchronized(this){
                for(Source source:held)if(!uploads.containsValue(source) && !examples.containsValue(source) &&
                        source.uses==1)release(source);
            }
            training.release();
        }
    }
    private JsonObject profileRequest(String route,boolean post,JsonObject body){
        try{
            if(route.equals("profiles"))return post?saveProfile(body):profiles.list();
            if(route.equals("profiles/discard"))return discardExamples(body);
            String id=route.split("/")[1];
            if(route.endsWith("/delete"))return profiles.remove(id,num(body,"revision",-1));
            if(route.endsWith("/rename"))return profiles.rename(id,body);
            if(route.endsWith("/settings"))return profiles.updateSettings(id,body);
            if(route.endsWith("/variant"))return profiles.variant(id,body);
            if(route.endsWith("/first"))return profiles.moveFirst(id,body);
            if(route.endsWith("/preview")){
                if(!training.tryAcquire())throw new Problem(429,"Wait for the current training or preview to finish.");
                try{return ProfileRender.preview(lookupProfile(id),body);}
                finally{training.release();}
            }
            JsonObject settings=lookupProfile(id).getAsJsonObject("settings");
            if(!"local".equals(str(settings,"renderer","")))throw new Problem(400,"Choose a local model.");
            WorkerPool pool=WorkerPool.instance();
            if(!pool.profileRoute().equals(str(settings,"route","")))throw new Problem(409,"Review your sharing mode in Computers.");
            JsonObject state=Diffusion.health(str(settings,"model",""));
            pool.health(state,str(settings,"model",""));
            return describeHealth(state,"local",space()/MIB);
        }catch(Problem error){throw error;}
        catch(Exception unavailable){throw new Problem(409,"Cannot use this profile. Check the files and try again.");}
    }
    void handle(Request r) throws IOException {
        if(closing.get())throw new Problem(503,"Studio is closing.");
        if(ReferenceRoutes.handle(r))return;
        String route=r.path.substring("/api/".length());
        Matcher project=PROJECT.matcher(route);
        if(project.matches()) {
            if(!r.method.equals("GET")) throw new Problem(405,"Use GET to export a project.");
            project(r,task(project.group(1)));
            return;
        }
        Matcher job=JOB.matcher(route),file=RESULT.matcher(route);
        boolean byId=job.matches(), result=file.matches();
        boolean profile=route.equals("profiles") || route.equals("profiles/discard") || route.matches("profiles/"+ID+"/(delete|health|preview|rename|settings|variant|first)");
        // Only the catalog and health routes support a profile read.
        boolean post=profile && (route.equals("profiles")?"POST".equals(r.method):!route.endsWith("/health"))
            || route.equals("uploads") || route.equals("jobs") && "POST".equals(r.method)
            || byId && job.group(2)!=null;
        if(!profile && !result && !byId && !route.matches("jobs|uploads|health|java|local|comfy")) throw new Problem(404,"Unknown Studio route.");
        if(!r.method.equals(post?"POST":"GET") && !(result && r.method.equals("HEAD"))) throw new Problem(405,"Unsupported Studio method.");
        Headers headers=r.exchange.getRequestHeaders();
        if(headers.containsKey("Transfer-Encoding") || headers.containsKey("Content-Encoding") ||
            r.exchange.getRequestURI().getRawQuery()!=null) throw new Problem(400,"Use a direct, fixed-length Studio request.");
        if(post){
            if(!"1".equals(headers.getFirst("X-Trinity")) || headers.get("X-Trinity").size()!=1)
                throw new Problem(403,"Use Trinity to submit jobs.");
            if(size(headers)<1)throw new Problem(400,"Send a request body.");
        }
        if(profile){r.json(profileRequest(route,post,post?r.body():null));return;}
        if(file.matches()){result(r,task(file.group(1)));return;}
        if(route.equals("jobs")){if(post)r.json(202,submit(r.body()));else r.json(list());return;}
        if(route.equals("uploads")){r.json(201,upload(r));return;}
        if(byId){
            if(post && r.body().size()!=0)throw new Problem(400,"Send an empty object for this job action.");
            if("/source".equals(job.group(2)) || "/example".equals(job.group(2))){
                r.json(201,reuse(task(job.group(1)),"/example".equals(job.group(2))));
                return;
            }
            r.json(job(job.group(1),post));return;
        }
        JsonObject status;
        if(route.equals("local")){status=Diffusion.health();WorkerPool.instance().health(status);}
        else if(!route.equals("java")){
            if(!probes.tryAcquire())throw new Problem(429,"ComfyUI checks are already running.");
            try{status=Comfy.health();}finally{probes.release();}
        } else status=StudioSpec.health();
        r.json(describeHealth(status,route,space()/MIB));
    }

    // The plain and saved-model routes share the same desktop and browser controls.
    // Record the actual model's restyle availability after helper selection, before
    // exposing the independent built-in grade that works even when the model is offline.
    static JsonObject describeHealth(JsonObject status,String route,long diskFreeMB){
        for(JsonElement item:status.getAsJsonArray("workflows")){
            JsonObject row=item.getAsJsonObject();
            if("video-to-video".equals(str(row,"mode",""))){
                row.addProperty("ai_restyle",!route.equals("java") && bool(row,"ready",false));
                row.addProperty("configured",true);row.addProperty("ready",true);row.addProperty("blocked",false);
                if(!route.equals("local"))row.addProperty("detail","Grade the complete video on this computer. Choose a soundtrack or use the original.");
            }
        }
        status.addProperty("version",Trinity.VERSION);
        status.addProperty("demo",false);
        status.addProperty("disk_free_mb",diskFreeMB);
        return status;
    }

    public void close(){
        synchronized(this) {
            if(!closing.compareAndSet(false,true))return;
            clean.shutdownNow();
            for(Task task:tasks.values())task.cancel();
            for(Source source:uploads.values())if(source.uses==0)release(source);
            uploads.clear();
            for(Source example:examples.values())release(example);
            examples.clear();
            queue.shutdown();
        }
        try{
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
            if(!queue.awaitTermination(4,TimeUnit.SECONDS)){
                queue.shutdownNow();
                queue.awaitTermination(1,TimeUnit.SECONDS);
            }
            synchronized(this) {
                while(incoming>0){
                    long left=deadline-System.nanoTime();
                    if(left<=0)break;
                    TimeUnit.NANOSECONDS.timedWait(this,left);
                }
            }
        }catch(InterruptedException e){queue.shutdownNow();Thread.currentThread().interrupt();}
        synchronized(this){for(Task task:tasks.values())if(exporting!=task)discard(task.original());}
    }
}
