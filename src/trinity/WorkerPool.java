package trinity;

import com.google.gson.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import static trinity.Util.*;

/** One in-memory, explicitly paired pool per desktop. No discovery or forwarding of arbitrary commands. */
final class WorkerPool implements AutoCloseable {
    static final int PORT=18487;
    static final String SDXL="sd_xl_base_1.0.safetensors";
    private static final boolean MAC=System.getProperty("os.name","").startsWith("Mac");
    private static final int CAP=16<<20;
    interface Directory{
        InetAddress local()throws IOException;
        Identity identify(InetAddress address)throws IOException;
    }
    static final class Identity{
        final String id,ip,name;
        Identity(String id,String ip,String name){this.id=id;this.ip=ip;this.name=name;}
        boolean same(Identity other){return id.equals(other.id)&&ip.equals(other.ip);}
    }
    interface Backend{
        String checkpoint();
        void render(JsonObject spec,Path source,Path target,AtomicBoolean stop,Consumer<String> note)throws Exception;
    }
    private static final class Local implements Backend{
        static boolean macReady(){
            JsonObject engine=Comfy.health().getAsJsonObject("engine");
            if(!bool(engine,"online",false)||!engine.has("checkpoints"))return false;
            for(JsonElement el:engine.getAsJsonArray("checkpoints"))if(SDXL.equals(el.getAsString()))return true;
            return false;
        }
        public String checkpoint(){
            if(MAC)return SDXL;
            JsonObject spec=obj();Diffusion.pin(spec);return str(spec,"localModel","");
        }
        public void render(JsonObject spec,Path source,Path target,AtomicBoolean stop,Consumer<String> note)throws Exception{
            if(MAC){
                JsonObject task=spec.deepCopy();task.remove("localModel");
                task.addProperty("renderer","comfy");task.addProperty("checkpoint",SDXL);
                Comfy.render(task,source,target,stop,note);
            }else Diffusion.render(spec,source,target,stop,note);
        }
    }
    private static final class Holder{static final WorkerPool POOL=new WorkerPool(new Tailnet(),new Local(),PORT);}
    static WorkerPool instance(){return Holder.POOL;}
    private static final class Peer{
        final String id=UUID.randomUUID().toString();
        final Identity who;
        final boolean inbound;
        final long requested=System.nanoTime();
        String state,model="";
        int free=-1,total=0;
        boolean busy;
        Peer(Identity who,boolean inbound){
            this.who=who;this.inbound=inbound;state=inbound?"pending":"waiting";
        }
        JsonObject json(){
            JsonObject row=obj("ip",who.ip,"id",id,"name",who.name,"state",state,"inbound",inbound,"busy",busy,"model",model);
            if(free>=0){row.addProperty("freeMB",free);row.addProperty("totalMB",total);}
            return row;
        }
    }
    private final Directory directory;
    private final Backend backend;
    private final int port;
    private final Map<String,Peer> peers=new LinkedHashMap<>();
    private final AtomicBoolean busy=new AtomicBoolean();
    private final AtomicInteger rotation=new AtomicInteger();
    private final ScheduledExecutorService timer=Executors.newScheduledThreadPool(2,r->daemon(r,"Trinity sharing timer"));
    private final ScheduledFuture<?> expiryTask;
    private String mode="local",address="";
    private HttpServer server;
    private ExecutorService requests;
    private long end;
    private boolean closed;
    private static int minMemory(String name){return SDXL.equals(name)?6144:3072;}
    private static boolean ready(Peer p){return !p.inbound && p.state.equals("ready") && validModel(p.model) && !p.busy && p.free>=minMemory(p.model);}
    synchronized String profileRoute(){return mode;}
    synchronized String profileModel(){
        if(!mode.equals("remote"))return backend.checkpoint();
        for(Peer peer:peers.values())if(ready(peer))return peer.model;
        throw new Problem(409,"Connect a ready helper before saving its model.");
    }
    synchronized void health(JsonObject data){health(data,null);}
    synchronized void health(JsonObject data,String required){
        data.getAsJsonObject("engine").addProperty("route",mode);
        if(!mode.equals("remote"))return;
        String helper="";
        for(Peer p:peers.values())if(ready(p) && (required==null || p.model.equals(required))){helper=p.model;break;}
        boolean available=!helper.isEmpty();
        JsonObject engine=data.getAsJsonObject("engine");
        engine.addProperty("online",available);engine.addProperty("device","Paired helper");
        engine.addProperty("detail",available?"Helper · "+helper:"Check the helper and available memory in Computers.");
        for(JsonElement item:data.getAsJsonArray("workflows")){
            JsonObject row=item.getAsJsonObject();
            row.addProperty("ready",available);row.addProperty("blocked",!available);row.addProperty("configured",available);
            row.addProperty("detail",str(engine,"detail",""));
        }
    }
    private AtomicBoolean rendering;
    private Peer sender;
    private String incomingId="";
    private final Map<Peer,AtomicBoolean> outgoing=new HashMap<>();
    private final Set<HttpURLConnection> connections=Collections.newSetFromMap(new ConcurrentHashMap<HttpURLConnection,Boolean>());
    private static Thread daemon(Runnable r,String title){Thread t=new Thread(r,title);t.setDaemon(true);return t;}
    WorkerPool(Directory directory,Backend backend,int port){
        this.directory=directory;this.backend=backend;this.port=port;
        expiryTask=timer.scheduleWithFixedDelay(this::expire,1,1,TimeUnit.SECONDS);
    }
    private synchronized void expire(){
        if(server!=null && end-System.nanoTime()<=0)stop();
        peers.values().removeIf(p->p.inbound && "pending".equals(p.state) && System.nanoTime()-p.requested>TimeUnit.MINUTES.toNanos(2));
    }
    private JsonObject memory(){
        java.lang.management.OperatingSystemMXBean system=java.lang.management.ManagementFactory.getOperatingSystemMXBean();
        int free=-1,total=0;
        if(system instanceof com.sun.management.OperatingSystemMXBean){
            com.sun.management.OperatingSystemMXBean os=(com.sun.management.OperatingSystemMXBean)system;
            free=(int)(os.getFreePhysicalMemorySize()>>20);total=(int)(os.getTotalPhysicalMemorySize()>>20);
        }
        return obj("freeMB",free,"totalMB",total,"busy",busy.get(),"model",backend.checkpoint());
    }
    synchronized JsonObject status(){
        expire();JsonObject data=memory();data.addProperty("mode",mode);data.addProperty("address",address);
        data.addProperty("minutes",server==null?0:1+Math.max(0,TimeUnit.NANOSECONDS.toMinutes(end-System.nanoTime())));
        JsonArray list=new JsonArray();for(Peer p:peers.values())list.add(p.json());data.add("peers",list);return data;
    }
    synchronized void mode(String next){
        if(!next.matches("local|remote|auto"))throw new Problem(400,"Choose a valid way to render.");
        if(!next.equals(mode))for(AtomicBoolean flag:outgoing.values())flag.set(true);
        mode=next;
    }
    void share()throws Exception{
        if(backend instanceof Local){
            if(MAC&&!Local.macReady())throw new Problem(409,"Start ComfyUI with SDXL Base on port 8188 first.");
            if(!MAC&&!bool(Diffusion.health().getAsJsonObject("engine"),"online",false))
                throw new Problem(409,"Install a verified local model first.");
        }
        InetAddress host=directory.local();
        if(host==null||host.isAnyLocalAddress()||host.isMulticastAddress())throw new IOException();
        synchronized(this){
            if(closed)throw new IOException();
            if(server!=null)return;
            HttpServer service=HttpServer.create(new InetSocketAddress(host,port),6);
            requests=new ThreadPoolExecutor(2,6,20,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8),
                    r->daemon(r,"Trinity paired request"),new ThreadPoolExecutor.AbortPolicy());
            try{
                service.setExecutor(requests);service.createContext("/",x->handle(service,x));
                service.start();server=service;address=host.getHostAddress();end=System.nanoTime()+TimeUnit.HOURS.toNanos(1);
            }catch(Exception e){requests.shutdownNow();service.stop(0);throw e;}
        }
    }
    synchronized void stop(){
        if(rendering!=null)rendering.set(true);
        if(server!=null){server.stop(0);server=null;requests.shutdownNow();}
        address="";peers.values().removeIf(p->p.inbound);
    }
    public synchronized void close(){
        closed=true;mode("local");stop();peers.clear();
        for(HttpURLConnection c:connections)c.disconnect();
        expiryTask.cancel(false);timer.shutdown();
    }
    synchronized void approve(String id){
        expire();Peer p=peers.get(id);
        if(p!=null&&p.inbound&&"pending".equals(p.state))p.state="allowed";
    }
    synchronized void remove(String id){
        Peer p=peers.remove(id);
        if(p==null)return;
        if(p==sender&&rendering!=null)rendering.set(true);
        if(outgoing.containsKey(p))outgoing.get(p).set(true);
    }
    private synchronized Peer find(Identity identity,boolean inbound){
        for(Peer p:peers.values())if(p.inbound==inbound&&p.who.same(identity))return p;
        return null;
    }
    void pair(String ip)throws Exception{
        if(!Tailnet.valid(ip) && (directory instanceof Tailnet || !"127.0.0.1".equals(ip)))throw new Problem(400,"Use the helper’s Tailscale IPv4 address.");
        InetAddress target=InetAddress.getByName(ip);
        if(target.equals(directory.local()))throw new Problem(400,"Enter the other computer’s address.");
        Identity identity=directory.identify(target);
        Peer peer;
        synchronized(this){
            if(closed)throw new IOException();
            peer=find(identity,false);
            if(peer==null){
                if(peers.size()>=16)throw new Problem(429,"Remove a computer before pairing another.");
                peer=new Peer(identity,false);peers.put(peer.id,peer);
            }
        }
        inspect(peer,true,new AtomicBoolean());
    }
    void refresh(){
        List<Peer> copy;
        synchronized(this){copy=new ArrayList<>(peers.values());}
        for(Peer p:copy)if(!p.inbound)try{inspect(p,false,new AtomicBoolean());}catch(Exception ignored){}
    }
    private void inspect(Peer peer,boolean pairing,AtomicBoolean stop)throws Exception{
        try{
            byte[] data=post(peer.who,pairing?"/pair":"/status",new byte[0],stop,8192);
            Video.check(stop);
            JsonObject row=Util.parse(new InputStreamReader(new ByteArrayInputStream(data),StandardCharsets.UTF_8));
            String state=str(row,"state","denied");
            synchronized(this){
                peer.state="allowed".equals(state)?"ready":"pending".equals(state)?"waiting":"denied";
                peer.free=num(row,"freeMB",-1);peer.total=num(row,"totalMB",0);
                peer.busy=bool(row,"busy",true);peer.model=str(row,"model","");
            }
        }catch(Exception fail){
            // A cancelled probe says nothing about the helper's availability.
            Video.check(stop);
            synchronized(this){peer.state="offline";peer.model="";peer.free=-1;}
            throw fail;
        }
    }
    // A job may only use the computers and the sharing mode selected at submission.
    synchronized void pin(JsonObject spec){
        spec.addProperty("poolMode",mode);
        JsonArray ids=new JsonArray();
        if(!mode.equals("local"))for(Peer p:peers.values())if(!p.inbound && "ready".equals(p.state))ids.add(p.id);
        spec.add("poolPeers",ids);spec.addProperty("poolModel",str(spec,"localModel",backend.checkpoint()));
        if("remote".equals(mode)&&ids.size()==0)throw new Problem(409,"Approve a helper and refresh Computers before generating.");
    }
    void prepare(JsonObject spec){prepare(spec,new AtomicBoolean());}
    void prepare(JsonObject spec,AtomicBoolean stop) {
        Video.check(stop);
        String route=str(spec,"poolMode","local");
        if("local".equals(route))return;
        // Manual Refresh checks every outbound computer. Jobs may only consult the subset
        // pinned when they were submitted. Never hold the pool lock during a network probe.
        for(JsonElement id:spec.getAsJsonArray("poolPeers")){
            Video.check(stop);
            Peer peer;
            synchronized(this){
                if(closed||!mode.equals(route))throw new Problem(409,"Sharing changed. Start the job again.");
                peer=peers.get(id.getAsString());
                if(peer==null||peer.inbound)continue;
            }
            try{inspect(peer,false,stop);}catch(Exception unavailable){/* inspect marked this helper offline. */}
            Video.check(stop);
        }
        synchronized(this){
            if(closed||!mode.equals(route))throw new Problem(409,"Sharing changed. Start the job again.");
            List<Peer> eligible=new ArrayList<>();
            for(JsonElement id:spec.getAsJsonArray("poolPeers")){
                Peer p=peers.get(id.getAsString());
                if(p!=null && ready(p) && (!spec.has("requiredModel") ||
                        p.model.equals(str(spec,"requiredModel",""))))eligible.add(p);
            }
            eligible.sort((a,b)->Integer.compare(b.free,a.free));
            if(mode.equals("remote")&&eligible.isEmpty())throw new Problem(409,
                    spec.has("requiredModel")?"No ready helper has the model saved in this profile.":
                    "No helper is ready. Check available memory in Computers.");
            String model=mode.equals("remote")?eligible.get(0).model:str(spec,"poolModel","");
            JsonArray approved=new JsonArray();
            for(Peer p:eligible)if(p.model.equals(model))approved.add(p.id);
            spec.add("poolPeers",approved);spec.addProperty("poolModel",model);
        }
    }
    synchronized List<JsonObject> lanes(JsonObject spec){
        List<JsonObject> lanes=new ArrayList<>();
        String route=str(spec,"poolMode","local");
        if(route.equals("local")){lanes.add(spec);return lanes;}
        for(JsonElement candidate:spec.getAsJsonArray("poolPeers")){
            if(lanes.size()>=3)break;
            Peer p=peers.get(candidate.getAsString());
            if(p==null||!ready(p))continue;
            JsonObject slot=spec.deepCopy();slot.addProperty("poolTarget",p.id);lanes.add(slot);
        }
        if(route.equals("auto") && (lanes.isEmpty() || !busy.get()&&num(memory(),"freeMB",0)>=3072)){
            JsonObject local=spec.deepCopy();local.addProperty("poolTarget","local");lanes.add(local);
        }
        if(lanes.isEmpty())throw new Problem(409,"No helper is ready. Check Computers.");
        return lanes;
    }
    private static boolean validModel(String name){
        return name.matches("(?i)[a-z0-9][a-z0-9._ -]{0,140}\\.safetensors")&&!name.contains("..");
    }
    private synchronized Peer select(JsonObject spec,AtomicBoolean stop){
        String route=str(spec,"poolMode","local");
        if(route.equals("local"))return null;
        if(!route.equals(mode))throw new Problem(409,"The sharing mode changed. Start this job again.");
        String target=str(spec,"poolTarget","");
        if(target.equals("local")&&route.equals("auto"))return null;
        List<Peer> ready=new ArrayList<>();
        for(JsonElement id:spec.getAsJsonArray("poolPeers")){
            Peer p=peers.get(id.getAsString());
            if(p!=null&&ready(p)&&!outgoing.containsKey(p)&&(target.isEmpty()||p.id.equals(target))
                    &&p.model.equals(str(spec,"poolModel","")))ready.add(p);
        }
        if(ready.isEmpty()&&(route.equals("remote")||!target.isEmpty()))throw new Problem(409,"No matching helper has enough available RAM. Check Computers.");
        ready.sort((a,b)->Integer.compare(b.free,a.free));
        boolean local=target.isEmpty()&&route.equals("auto")&&!busy.get()&&(num(memory(),"freeMB",-1)>3072||ready.isEmpty());
        if(ready.isEmpty())return null;
        int index=Math.floorMod(rotation.getAndIncrement(),ready.size()+(local?1:0));
        if(index==ready.size())return null;
        Peer peer=ready.get(index);outgoing.put(peer,stop);return peer;
    }
    void render(JsonObject spec,Path in,Path out,AtomicBoolean stop,Consumer<String> note)throws Exception{
        Video.check(stop);
        Peer peer=select(spec,stop);
        if(peer==null){
            if(!busy.compareAndSet(false,true))throw new Problem(409,"A paired job is using the local model. Try again after it finishes.");
            try{backend.render(spec,in,out,stop,note);}finally{busy.set(false);}
            return;
        }
        try{
            inspect(peer,false,stop);
            Video.check(stop);
            synchronized(this){
                if(peers.get(peer.id)!=peer||!ready(peer)||!peer.model.equals(str(spec,"poolModel","")))
                    throw new Problem(409,"The helper is no longer ready. Check Computers.");
            }
            Video.check(stop);
            note.accept("Rendering on "+peer.who.name+"  ·  "+peer.model);
            WorkerProtocol.send(this,peer.who,spec,in,out,stop);
        }finally{synchronized(this){outgoing.remove(peer);}}
    }

    byte[] post(Identity who,String path,byte[] payload,AtomicBoolean stop,int limit)throws Exception{
        Video.check(stop);
        InetAddress ip=InetAddress.getByName(who.ip);
        if(!directory.identify(ip).same(who))throw new Problem(403,"That Tailscale device changed. Pair it again.");
        Video.check(stop);
        HttpURLConnection c=(HttpURLConnection)new URL("http",who.ip,port,path).openConnection(Proxy.NO_PROXY);
        c.setRequestMethod("POST");c.setUseCaches(false);c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(5000);c.setReadTimeout(path.equals("/render")?900000:12000);
        c.setDoOutput(true);c.setFixedLengthStreamingMode(payload.length);
        c.setRequestProperty("X-Trinity-Worker","1");c.setRequestProperty("Content-Type","application/octet-stream");
        ScheduledFuture<?> guard=null;
        try{
            if(!path.equals("/cancel")){
                connections.add(c);
                guard=timer.scheduleWithFixedDelay(()->{if(stop.get())c.disconnect();},200,200,TimeUnit.MILLISECONDS);
            }
            Video.check(stop);try(OutputStream stream=c.getOutputStream()){Video.check(stop);stream.write(payload);}
            int code=c.getResponseCode();
            if(code!=200)throw new Problem(409,code==403?"The helper needs to approve this computer.":code==429?
                "The helper is busy or low on RAM.":"The helper could not render. Check its model and settings.");
            try(InputStream stream=c.getInputStream()){return Request.bytes(stream,limit);}
        }finally{if(guard!=null)guard.cancel(false);connections.remove(c);c.disconnect();}
    }
    private static boolean one(Headers h,String name,String value){
        return h.containsKey(name)&&h.get(name).size()==1&&value.equals(h.getFirst(name));
    }
    private synchronized JsonObject permission(Identity who,boolean pair){
        expire();
        Peer peer=find(who,true);
        if(peer==null&&pair&&server!=null){
            if(peers.size()>=16)throw new Problem(429,"Too many requests.");
            peer=new Peer(who,true);peers.put(peer.id,peer);
        }
        if(peer==null)return obj("state","denied");
        JsonObject status="allowed".equals(peer.state)?memory():obj();
        status.addProperty("state",peer.state);
        return status;
    }
    private void handle(HttpServer owner,HttpExchange x){
        Request r=new Request(x);
        try{
            Headers h=x.getRequestHeaders();
            String host=x.getLocalAddress().getAddress().getHostAddress()+":"+x.getLocalAddress().getPort();
            if(!"POST".equals(r.method)||!one(h,"Host",host)||!one(h,"X-Trinity-Worker","1")||
               !one(h,"Content-Type","application/octet-stream")||h.containsKey("Origin")||h.containsKey("Forwarded")||
               h.containsKey("X-Forwarded-For")||h.containsKey("X-Forwarded-Host")||h.containsKey("Transfer-Encoding")||
               !x.getRequestURI().toString().matches("/(pair|status|render|cancel)"))throw new Problem(403,"Denied.");
            String n=h.getFirst("Content-length");
            if(n==null||!one(h,"Content-Length",n)||!n.matches("[0-9]{1,8}")||Integer.parseInt(n)>CAP)
                throw new Problem(413,"Too large.");
            Identity who=directory.identify(x.getRemoteAddress().getAddress());
            synchronized(this){if(server!=owner||!who.ip.equals(x.getRemoteAddress().getAddress().getHostAddress()))throw new Problem(403,"Denied.");}
            if(r.path.equals("/status")||r.path.equals("/pair")){
                if(!"0".equals(n))throw new Problem(400,"No body expected.");
                r.json(permission(who,r.path.equals("/pair")));return;
            }
            Peer peer;
            synchronized(this){
                expire();peer=find(who,true);
                if(peer==null||!peer.state.equals("allowed")||server!=owner)throw new Problem(403,"Approve the sender first.");
            }
            if(r.path.equals("/cancel")){
                String id=new String(Request.bytes(x.getRequestBody(),48),StandardCharsets.US_ASCII);
                synchronized(this){if(peer==sender&&rendering!=null&&id.equals(incomingId))rendering.set(true);}
                r.json(obj());return;
            }
            if(!busy.compareAndSet(false,true))throw new Problem(429,"Busy.");
            try{
                JsonObject info=memory();int free=num(info,"freeMB",-1);
                if(free<minMemory(str(info,"model","")))throw new Problem(429,"Insufficient free memory.");
                WorkerProtocol.Job job=WorkerProtocol.read(x.getRequestBody(),str(info,"model",""));
                AtomicBoolean flag=new AtomicBoolean();
                synchronized(this){
                    if(server!=owner||find(who,true)!=peer)throw new Problem(403,"Pairing ended.");
                    rendering=flag;sender=peer;incomingId=job.id;
                }
                byte[] image=job.run(backend,flag);
                Video.check(flag);r.send(200,"image/png",image);
            }finally{
                synchronized(this){rendering=null;sender=null;incomingId="";}
                busy.set(false);
            }
        }catch(Exception e){try{r.error(e instanceof Problem?((Problem)e).code:503,"Request unavailable.");}catch(IOException ignored){}}
        finally{x.close();}
    }
}
