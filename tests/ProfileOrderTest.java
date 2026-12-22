package trinity;

import com.google.gson.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static trinity.Util.*;

/** Only synthetic fixtures and two clients of an isolated loopback service. */
public final class ProfileOrderTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void reject(NativeClient client,String path,JsonObject body,int status)throws Exception{
        try{
            if(body==null)client.get(path);else client.post(path,body);
            throw new AssertionError("Unexpected catalog write");
        }catch(Problem e){check(e.code==status,"Unexpected HTTP "+e.code);}
    }
    private static JsonObject row(JsonObject all,int index){
        return all.getAsJsonArray("profiles").get(index).getAsJsonObject();
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("trinity-order-"),shared=root.resolve("shared");
        String old=System.setProperty("trinity.profiles",shared.toString());
        try{
            ModelProfiles store=new ModelProfiles(shared);
            Path example=root.resolve("color.png");
            BufferedImage color=new BufferedImage(80,80,BufferedImage.TYPE_INT_RGB);
            for(int x=0;x<80;x++)for(int y=0;y<80;y++)color.setRGB(x,y,0xb03050+y);
            ImageIO.write(color,"png",example.toFile());
            JsonObject catalog=null;
            for(int i=0;i<4;i++){
                JsonObject settings=obj("renderer","java","route","java","model","java","mode","text-to-image",
                        "width",320,"height",192,"cfg",7,"steps",20,"seed",i);
                catalog=store.save(obj("name","Profile "+i,"revision",i,"settings",settings),
                        i==2?Collections.singletonList(example):Collections.emptyList());
            }
            String id=str(row(catalog,2),"id",""),route="api/profiles/"+id+"/first";
            JsonObject training=store.lookup(id);
            Files.delete(example);
            try(Trinity server=new Trinity(root.resolve("run"),0)){
                server.start();
                try(NativeClient a=new NativeClient(server.url());NativeClient b=new NativeClient(server.url())){
                    reject(a,route,null,405);
                    reject(a,route,obj(),400);
                    reject(a,route,obj("revision","4"),400);
                    reject(a,route,obj("revision",4,"name","Edit"),400);
                    reject(a,"api/profiles/"+String.join("",Collections.nCopies(32,"0"))+"/first",obj("revision",4),404);
                    check(store.list().equals(catalog),"Rejected requests changed the catalog");
                    JsonObject updated=a.post(route,obj("revision",4));
                    check(num(updated,"revision",0)==5 && updated.getAsJsonArray("profiles").size()==4,"One revision");
                    int i=0;
                    for(int was:new int[]{2,0,1,3})check(row(updated,i++).equals(row(catalog,was)),"Stable order and metadata");
                    check(!updated.toString().contains("appearance") && !updated.toString().contains("curve"),"Private model data");
                    reject(b,"api/profiles/"+str(row(catalog,3),"id","")+"/first",obj("revision",4),409);
                    reject(b,route,obj("revision",5),409);
                    check(b.get("api/profiles").equals(updated),"Second client saw an unexpected catalog");
                    check(a.get("api/jobs").getAsJsonObject().getAsJsonArray("jobs").size()==0,"Ordering must not generate");
                }
            }
            ModelProfiles reopened=new ModelProfiles(shared);
            check(row(reopened.list(),0).equals(row(catalog,2)) && training.equals(reopened.lookup(id)),"Ordering and training survive restart");
            System.out.println("Profile ordering, stale windows, private training and restart passed.");
        }finally{
            if(old==null)System.clearProperty("trinity.profiles");else System.setProperty("trinity.profiles",old);
            try(java.util.stream.Stream<Path> files=Files.walk(root)){
                for(Path p:files.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
    }
}
