package trinity;
import com.google.gson.*;
import java.net.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import static trinity.Util.*;

public class WorkerPoolTest {
    static final class Network implements WorkerPool.Directory{
        String local,id="node";Network(String l){local=l;}
        public InetAddress local()throws IOException{return InetAddress.getByName(local);}
        public WorkerPool.Identity identify(InetAddress a){return new WorkerPool.Identity(id,a.getHostAddress(),"Computer");}
    }
    static final class Render implements WorkerPool.Backend{
        int renders=0;String name="example.safetensors";
        public String checkpoint(){return name;}
        public void render(JsonObject spec,Path in,Path out,AtomicBoolean stop,java.util.function.Consumer<String> note)throws Exception{
            if(in!=null)check(StudioCodec.image(in).getWidth()==192);
            renders++;
            ImageIO.write(new BufferedImage(num(spec,"width",0),num(spec,"height",0),BufferedImage.TYPE_INT_RGB),"png",out.toFile());
        }
    }
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static JsonObject spec(){return obj("mode","text-to-image","width",192,"height",128,"steps",8,"cfg",7,"seed",25,
            "localModel","example.safetensors","prompt","lighthouse on a rocky shore","renderer","local");}
    static JsonObject first(WorkerPool p){return p.status().getAsJsonArray("peers").get(0).getAsJsonObject();}
    public static void main(String[] args)throws Exception{
        Path work=Files.createTempDirectory("trinity-pair-test-");
        int port;
        try(ServerSocket s=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=s.getLocalPort();}
        Network clientNet=new Network("127.0.0.2"),serverNet=new Network("127.0.0.1");
        Render clientAI=new Render(),serverAI=new Render();AtomicBoolean stop=new AtomicBoolean();
        try(WorkerPool client=new WorkerPool(clientNet,clientAI,port);WorkerPool server=new WorkerPool(serverNet,serverAI,port)){
            server.share();client.pair("127.0.0.1");check(str(first(client),"state","").equals("waiting"));
            client.mode("remote");try{client.pin(spec());throw new AssertionError();}catch(Problem expected){}
            String request=str(first(server),"id","");
            server.approve(request);client.refresh();check(str(first(client),"state","").equals("ready"));
            JsonObject locked=spec();client.pin(locked);
            ProfileRender.bind(locked,obj("settings",obj("mode","text-to-image","renderer","local","model",serverAI.name,"route","remote")));
            client.prepare(locked);
            check(str(locked,"poolModel","").equals(serverAI.name));
            serverAI.name=WorkerPool.SDXL;client.refresh();
            try{client.prepare(locked);throw new AssertionError("Helper silently changed models");}
            catch(Problem mismatch){check(mismatch.code==409);}
            JsonObject state=StudioSpec.health();
            client.health(state,"example.safetensors");check(!bool(state.getAsJsonObject("engine"),"online",true));
            client.health(state,WorkerPool.SDXL);check(bool(state.getAsJsonObject("engine"),"online",false));
            serverAI.name=clientAI.name;client.refresh();
            JsonObject ask=spec();client.pin(ask);client.prepare(ask);
            Path result=work.resolve("remote.png");
            client.render(ask,null,result,stop,s->{});
            check(clientAI.renders==0 && serverAI.renders==1 && StudioCodec.image(result).getWidth()==192);
            check(!first(server).has("prompt"));
            JsonObject edit=spec();edit.addProperty("mode","image-to-image");client.pin(edit);
            client.render(edit,result,work.resolve("edit.png"),stop,s->{});
            check(clientAI.renders==0 && serverAI.renders==2);
            client.mode("auto");
            ask=spec();client.pin(ask);client.prepare(ask);
            check(client.lanes(ask).size()==2);
            for(int i=0;i<2;i++)client.render(ask,null,work.resolve("balanced"+i+".png"),stop,s->{});
            check(clientAI.renders==1 && serverAI.renders==3);
            client.mode("remote");ask=spec();client.pin(ask);client.prepare(ask);
            serverAI.name=WorkerPool.SDXL;client.refresh();client.prepare(ask);
            check(WorkerPool.SDXL.equals(str(ask,"poolModel","")) && client.lanes(ask).size()==1);
            serverAI.name=clientAI.name;client.refresh();client.prepare(ask);
            clientNet.id="changed";client.refresh();check(str(first(client),"state","").equals("offline"));
            clientNet.id="node";client.refresh();
            server.remove(request);
            try{client.render(ask,null,work.resolve("rejected.png"),stop,s->{});throw new AssertionError();}catch(Problem expected){}
            check(serverAI.renders==3 && !Files.exists(work.resolve("rejected.png")));
            server.stop();check(server.status().getAsJsonArray("peers").size()==0);
            System.out.println("Two isolated endpoints passed remote-only rendering, same-model balancing, image transfer, identity changes and revocation.");
        }finally{
            try(java.util.stream.Stream<Path> files=Files.walk(work)){
                for(Path f:files.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(f);
            }
        }
    }
}
