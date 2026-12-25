package trinity;

import com.google.gson.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import static trinity.Util.*;

/** One private, revisioned profile store shared between installations.
 * Subject coefficients can reconstruct recognizable subjects and backgrounds.
 * Keep them and their guides private. Only server-side lookup returns models. */
final class ModelProfiles {
    private static final Object LOCAL_LOCK=new Object();
    private static final int BASE_SCHEMA=2,LEVEL_SCHEMA=3,LIMIT=64,MAX_BYTES=4*1024*1024;
    private static final String ID="[a-f0-9]{32}";
    private static final String CHECKPOINT="(?i)(?!.*\\.\\.)[a-z0-9_][a-z0-9_.() +\\-]{0,179}\\.safetensors";
    private final Path root,file,lock;

    ModelProfiles(Path root){
        this.root=Objects.requireNonNull(root).toAbsolutePath().normalize();
        file=this.root.resolve("profiles-v1.json");
        lock=this.root.resolve("profiles-v1.lock");
    }

    private static Problem invalid(){
        return new Problem(400,"Use only supported model and render settings for this profile.");
    }
    private static Problem damaged(){
        return new Problem(409,"The saved profiles are unreadable or use another version. Keep a copy of profiles-v1.json and restore a valid file before trying again.");
    }
    private static Problem busy(){
        return new Problem(409,"Profiles are being saved in another window. Refresh and try again.");
    }
    private static void fields(JsonObject value,String allowed){
        if(value==null)throw invalid();
        for(String key:value.keySet())if(!key.matches(allowed))throw invalid();
    }
    private static JsonObject object(JsonObject value,String key){
        JsonElement element=value.get(key);
        if(element==null || !element.isJsonObject())throw invalid();
        return element.getAsJsonObject();
    }
    private static String name(JsonObject value){
        String text=str(value,"name","").trim();
        if(text.isEmpty() || text.length()>64 || text.matches("(?is).*(?:[\\p{Cntrl}\\p{Cf}:/\\\\=]|\\bbearer\\s+|\\b(?:password|api[_ -]?key|secret|token)\\s+).*"))
            throw new Problem(400,"Use a profile name up to 64 characters without paths or private details.");
        return text;
    }

    // Validate persisted settings without querying a machine, a model file or a server.
    // In particular, a random seed must stay absent. Never save generated defaults.
    private static void settings(JsonObject s,String training){
        fields(s,"mode|renderer|model|route|width|height|steps|cfg|seed|strength|frames|fps|segments|stabilize|ai_restyle|color_mix|subject_redraw");
        String mode=str(s,"mode",""),renderer=str(s,"renderer","");
        String route=str(s,"route",""),model=str(s,"model","");
        boolean motion=mode.endsWith("-to-video");
        if(!StudioSpec.MODES.contains(mode))throw invalid();
        if(training.equals("subject") && !(mode.equals("text-to-image") &&
                (renderer.equals("local") && route.equals("local") || renderer.equals("java") && route.equals("java"))))
            throw new Problem(400,"For subject training choose Text to image with Local AI on this computer only or Java.");
        if(training.equals("subject") && (num(s,"width",0)>1536 || num(s,"height",0)>1536))
            throw new Problem(400,"Use up to 1536 pixels per side for a subject profile.");
        if(s.has("color_mix") && (!"color".equals(training) || !percent(s,"color_mix",0,100)))throw invalid();
        if(s.has("subject_redraw") && (!"subject".equals(training) || !"local".equals(renderer) ||
                !percent(s,"subject_redraw",10,85)))throw invalid();
        if(motion && training.equals("color"))throw new Problem(400,"Train a color profile with a still image workflow.");
        switch(renderer){
            case "local":
                if(!route.matches("local|auto|remote") || !model.matches(CHECKPOINT))throw invalid();
                break;
            case "comfy":
                if(!route.equals("comfy") || !(motion?model.equals("wan"):model.matches(CHECKPOINT)))throw invalid();
                break;
            case "java":
                if(!route.equals("java") || !model.equals("java"))throw invalid();
                break;
            default: throw invalid();
        }
        for(String key:new String[]{"width","height","steps","cfg"})if(!s.has(key))throw invalid();
        // A synthetic scene and source satisfy the ordinary form validator.
        // Neither value enters a job, a profile, or an upload.
        JsonObject check=s.deepCopy();
        check.remove("model");check.remove("route");
        check.remove("color_mix");check.remove("subject_redraw");
        check.addProperty("prompt","mountain landscape");
        if(!mode.equals("text-to-image"))check.addProperty("input_id","00000000000000000000000000000000");
        if(!check.has("seed"))check.addProperty("seed",0);
        // The render validator drops some irrelevant fields, such as FPS
        // for whole-video processing. Never persist those unchecked values.
        JsonObject normalized=StudioSpec.validate(check);
        if(!normalized.keySet().containsAll(check.keySet()))throw invalid();
    }

    private static boolean percent(JsonObject values,String key,int min,int max){
        int n=num(values,key,-1);
        return n>=min && n<=max && Integer.toString(n).equals(values.get(key).getAsString());
    }
    private static boolean hasLevel(JsonObject values){return values.has("color_mix") || values.has("subject_redraw");}
    private static void checkTraining(String training,int count){
        if(count<0 || count>TrainingImages.LIMIT)throw new Problem(400,"Use at most 12 example pictures.");
        switch(training){
            case "none":
                if(count!=0)throw new Problem(400,"Choose a training mode or remove the example pictures.");
                break;
            case "color":
                if(count==0)throw new Problem(400,"Select at least one picture for color training.");
                break;
            case "subject":
                if(count<2 || count>SubjectModel.MAX_EXAMPLES)
                    throw new Problem(400,"Choose 2 to 12 pictures of the same subject.");
                break;
            default: throw new Problem(400,"Choose color or subject training.");
        }
    }

    private static void verifyModel(JsonObject row,boolean legacy){
        int count=num(row,"examples",-1);
        boolean trained=count>0;
        if(bool(row,"trained",!trained)!=trained)throw damaged();
        // Legacy stores only contain colors and settings. No field in an old
        // profile can confer consent to train or use a spatial model.
        if(legacy)row.addProperty("training",trained?"color":"none");
        String training=str(row,"training","");
        checkTraining(training,count);
        settings(object(row,"settings"),training);
        if(row.has("appearance")!=training.equals("color") ||
                row.has("subject")!=training.equals("subject"))throw damaged();
        if(training.equals("color"))AppearanceModel.fromJson(object(row,"appearance"));
        if(training.equals("subject")){
            JsonObject subject=object(row,"subject");
            // Validate dimensions, coefficient lengths and ranges before use.
            SubjectModel.fromJson(subject);
            if(subject.getAsJsonArray("directions").size()>=count ||
                    GSON.toJson(subject).getBytes(StandardCharsets.UTF_8).length>SubjectModel.MAX_JSON_BYTES)throw damaged();
        }
    }

    private static void verify(JsonObject store){
        fields(store,"schema|revision|profiles");
        int schema=num(store,"schema",-1);
        if((schema!=1 && schema!=BASE_SCHEMA && schema!=LEVEL_SCHEMA) || num(store,"revision",-1)<0 ||
                !store.has("profiles") || !store.get("profiles").isJsonArray())throw damaged();
        JsonArray rows=store.getAsJsonArray("profiles");
        if(rows.size()>LIMIT)throw damaged();
        Set<String> ids=new HashSet<>(),names=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for(JsonElement item:rows){
            if(!item.isJsonObject())throw damaged();
            JsonObject row=item.getAsJsonObject();
            fields(row,schema==1?"id|name|settings|trained|examples|appearance":
                    "id|name|settings|trained|training|examples|appearance|subject");
            String id=str(row,"id",""),name=name(row);
            if(!id.matches(ID) || !ids.add(id) || !names.add(name) || !name.equals(str(row,"name","")))throw damaged();
            if(schema<LEVEL_SCHEMA && hasLevel(object(row,"settings")))throw damaged();
            verifyModel(row,schema==1);
        }
        // Migration is memory-only until the next successful explicit edit.
        if(schema==1)store.addProperty("schema",BASE_SCHEMA);
    }
    private JsonObject readStore() throws IOException {
        if(Files.notExists(file,LinkOption.NOFOLLOW_LINKS))
            return obj("schema",BASE_SCHEMA,"revision",0,"profiles",new JsonArray());
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))throw damaged();
        try(FileChannel channel=FileChannel.open(file,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){
            long length=channel.size();
            if(length<=0 || length>MAX_BYTES)throw damaged();
            ByteBuffer bytes=ByteBuffer.allocate((int)length);
            while(bytes.hasRemaining())if(channel.read(bytes)<0)throw damaged();
            if(channel.size()!=length)throw damaged();
            // Most valid bytes here are Base64. Bound JSON structure too,
            // before an invalid array can expand into millions of objects.
            int punctuation=0;
            for(byte b:bytes.array())if((b=='[' || b=='{' || b==',') && ++punctuation>65536)throw damaged();
            InputStream input=new ByteArrayInputStream(bytes.array());
            JsonObject store=parse(new InputStreamReader(input,StandardCharsets.UTF_8.newDecoder()));
            verify(store);
            return store;
        }catch(IOException | RuntimeException failure){throw damaged();}
    }

    private void write(JsonObject store)throws IOException {
        Path temp=Files.createTempFile(root,".profile-",".tmp");
        try{
            // Stream potentially large, private models straight to the atomic
            // staging file instead of copying the full store into several strings.
            try(FileChannel channel=FileChannel.open(temp,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
                Writer out=Channels.newWriter(channel,StandardCharsets.UTF_8.newEncoder(),8192)){
                GSON.toJson(store,out);
                out.flush();
                if(channel.size()>MAX_BYTES)
                    throw new Problem(413,"The 4 MiB profile store is full. Remove an unused profile first.");
                channel.force(true);
            }catch(JsonIOException failure){throw new IOException("Could not write profiles.",failure);}
            if(Files.exists(file,LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))
                throw damaged();
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(temp);}
    }

    private JsonObject access(boolean change,Function<JsonObject,JsonObject> action)throws IOException {
        synchronized(LOCAL_LOCK){
            try{
                Files.createDirectories(root);
                if(!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS) ||
                        Files.exists(lock,LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(lock,LinkOption.NOFOLLOW_LINKS))
                    throw damaged();
                try(FileChannel channel=FileChannel.open(lock,StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
                    FileLock held=channel.tryLock()){
                    if(held==null)throw busy();
                    JsonObject store=readStore();
                    JsonObject result=action.apply(store);
                    if(!change)return result;
                    int revision=num(store,"revision",-1);
                    if(revision==Integer.MAX_VALUE)throw damaged();
                    store.addProperty("revision",revision+1);
                    write(store);
                    return summary(store);
                }
            }catch(OverlappingFileLockException busy){throw busy();}
            catch(IOException | SecurityException failure){
                throw new Problem(503,"Cannot access profiles. Check the profile folder permissions and free space.");
            }
        }
    }
    private static JsonObject summary(JsonObject store){
        JsonArray rows=new JsonArray();
        for(JsonElement item:store.getAsJsonArray("profiles")){
            JsonObject source=item.getAsJsonObject(),row=new JsonObject();
            for(String key:new String[]{"id","name","settings","examples","trained","training"})
                row.add(key,source.get(key).deepCopy());
            // The learned grid shape (30–120) describes framing. Source image
            // dimensions, example details and learned values stay private.
            if(source.has("subject")){
                JsonObject grid=source.getAsJsonObject("subject");
                row.addProperty("guide_width",num(grid,"width",0));
                row.addProperty("guide_height",num(grid,"height",0));
            }
            rows.add(row);
        }
        return obj("revision",num(store,"revision",0),"profiles",rows);
    }
    private static void checkRevision(JsonObject store,int revision){
        if(revision<0)throw new Problem(400,"Include the current profile revision.");
        if(num(store,"revision",-1)!=revision)throw new Problem(409,"Profiles changed. Refresh the list and try again.");
    }
    private static JsonArray available(JsonObject store,int revision,String name){
        checkRevision(store,revision);
        JsonArray rows=store.getAsJsonArray("profiles");
        if(rows.size()>=LIMIT)throw new Problem(409,"Remove an unused profile before adding another. The limit is 64.");
        for(JsonElement item:rows)if(name.equalsIgnoreCase(str(item.getAsJsonObject(),"name","")))
            throw new Problem(409,"A profile already has that name. Use a different name.");
        return rows;
    }
    private static JsonObject find(JsonObject store,String id){
        for(JsonElement item:store.getAsJsonArray("profiles")){
            JsonObject row=item.getAsJsonObject();
            if(str(row,"id","").equals(id))return row;
        }
        throw new Problem(404,"This profile is no longer available. Refresh the list.");
    }

    JsonObject list()throws IOException {return access(false,ModelProfiles::summary);}
    JsonObject lookup(String id)throws IOException {return access(false,s->find(s,id).deepCopy());}
    /** This edit cannot replace the base model, routing policy or learned coefficients. */
    JsonObject updateSettings(String id,JsonObject input)throws IOException {
        return configure(id,input,false);
    }
    /** A private variation gets an independent identity and learned state.
     * Only this explicit operation can carry training to a new profile. */
    JsonObject variant(String id,JsonObject input)throws IOException {
        return configure(id,input,true);
    }
    private JsonObject configure(String id,JsonObject input,boolean variant)throws IOException {
        fields(input,variant?"settings|revision|name":"settings|revision");
        String title=variant?name(input):null;
        JsonObject candidate=object(input,"settings").deepCopy();
        int revision=num(input,"revision",-1);
        if(candidate.has("checkpoint"))throw invalid();
        return access(true,store->{
            checkRevision(store,revision);
            JsonObject selected=find(store,id);
            JsonObject levels=obj();
            for(String key:new String[]{"color_mix","subject_redraw"}){
                if(candidate.has(key))levels.add(key,candidate.remove(key));
            }
            // A non-null prior row keeps the check offline. Missing model files
            // are handled at render time, so offline edits remain possible.
            JsonObject revised=ProfileRender.identify(candidate,selected);
            for(String key:levels.keySet())revised.add(key,levels.get(key));
            settings(revised,str(selected,"training","none"));
            if(hasLevel(revised))store.addProperty("schema",LEVEL_SCHEMA);
            if(variant){
                if(!bool(selected,"trained",false))
                    throw new Problem(400,"Choose a trained profile to keep its learned colors or subject.");
                JsonArray rows=available(store,revision,title);
                selected=selected.deepCopy();
                selected.addProperty("id",newId());
                selected.addProperty("name",title);
                rows.add(selected);
            }
            selected.add("settings",revised);
            return null;
        });
    }
    /** Move one saved choice without changing its settings, training or identity.
     * The order lives in the existing array, so older installations see it too. */
    JsonObject moveFirst(String id,JsonObject input)throws IOException {
        fields(input,"revision");
        int revision=num(input,"revision",-1);
        return access(true,store->{
            checkRevision(store,revision);
            JsonObject selected=find(store,id);
            JsonArray current=store.getAsJsonArray("profiles");
            if(current.get(0)==selected)throw new Problem(409,"This profile is already first.");
            JsonArray next=new JsonArray();
            next.add(selected);
            for(JsonElement row:current)if(row!=selected)next.add(row);
            store.add("profiles",next);
            return null;
        });
    }
    JsonObject rename(String id,JsonObject input)throws IOException {
        fields(input,"name|revision");
        String next=name(input);
        int revision=num(input,"revision",-1);
        return access(true,store->{
            checkRevision(store,revision);
            JsonObject selected=find(store,id);
            for(JsonElement item:store.getAsJsonArray("profiles")){
                JsonObject row=item.getAsJsonObject();
                if(row!=selected && next.equalsIgnoreCase(str(row,"name","")))
                    throw new Problem(409,"A profile already has that name. Use a different name.");
            }
            selected.addProperty("name",next);
            return null;
        });
    }
    JsonObject remove(String id,int revision)throws IOException {
        return access(true,s->{
            checkRevision(s,revision);
            s.getAsJsonArray("profiles").remove(find(s,id));
            return null;
        });
    }
    private static String newId(){return UUID.randomUUID().toString().replace("-","");}
    JsonObject save(JsonObject body,List<Path> examples)throws IOException {
        fields(body,"revision|name|settings|training");
        String name=name(body);
        int revision=num(body,"revision",-1);
        JsonObject settings=object(body,"settings").deepCopy();
        if(hasLevel(settings))throw invalid();
        List<Path> paths=examples==null?Collections.emptyList():new ArrayList<>(examples);
        boolean trained=!paths.isEmpty();
        // Existing color clients omit the selector. Subject learning always
        // requires an explicit top-level choice in this request.
        String training=body.has("training")?str(body,"training",""):trained?"color":"none";
        checkTraining(training,paths.size());
        settings(settings,training);
        JsonObject row=obj("id",newId(),"name",name,
                "settings",settings,"trained",trained,"training",training,"examples",paths.size());
        if(trained){
            // Never hold the store lock while decoding examples. Recheck the
            // revision before publishing, in case another window saved first.
            access(false,s->{available(s,revision,name);return null;});
            boolean subject=training.equals("subject");
            row.add(subject?"subject":"appearance",TrainingImages.fit(paths,subject));
            verifyModel(row,false);
        }
        return access(true,s->{available(s,revision,name).add(row);return null;});
    }
}
