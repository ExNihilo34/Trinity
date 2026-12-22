package trinity;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import com.google.gson.*;
import javax.imageio.ImageIO;
import static trinity.Util.*;

/** Synthetic sources only. An interrupted training session must never replace a working image. */
public final class TrainingStagingTest {
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static int count(Path root)throws Exception{
        try(java.util.stream.Stream<Path> files=Files.list(root.resolve("scratch"))){return (int)files.count();}
    }
    private static void rejected(NativeClient client,String route,JsonObject body,int code)throws Exception{
        try{client.post("api/"+route,body);throw new AssertionError("Should reject "+route);}
        catch(Problem e){check(e.code==code,"Wrong rejection for "+route);}
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("training-stage-");
        String previous=System.setProperty("trinity.profiles",root.resolve("profiles").toString());
        try{
            Path input=root.resolve("art.png");
            BufferedImage image=new BufferedImage(96,96,BufferedImage.TYPE_INT_RGB);
            for(int y=0;y<96;y++)for(int x=0;x<96;x++)image.setRGB(x,y,0x102000+(y<<8)+x);
            ImageIO.write(image,"png",input.toFile());
            try(Trinity host=new Trinity(root,0)){
                host.start();
                try(NativeClient client=new NativeClient(host.url())){
                    String original=client.upload(input,false);
                    JsonArray ids=new JsonArray();
                    for(int i=0;i<12;i++)ids.add(client.uploadExample(input));
                    JsonArray extras=new JsonArray();
                    for(int i=0;i<12;i++)extras.add(client.uploadExample(input));
                    check(count(root)==25,"Separate example quota");
                    try{client.uploadExample(input);throw new AssertionError("Expected staging quota");}
                    catch(Problem e){check(e.code==429 && count(root)==25,"No file leak at limit");}
                    JsonObject job=obj("mode","image-to-image","renderer","java","prompt","Vivid","width",96,"height",96,
                            "input_id",ids.get(0).getAsString());
                    rejected(client,"jobs",job,400);
                    JsonArray bad=new JsonArray();bad.add(ids.get(0));bad.add("broken");
                    rejected(client,"profiles/discard",obj("examples",bad),400);
                    check(count(root)==25,"Reject malformed lists atomically");
                    client.post("api/profiles/discard",obj("examples",extras));
                    client.post("api/profiles/discard",obj("examples",extras));
                    client.post("api/profiles/discard",obj("examples",new String[]{original}));
                    check(count(root)==13,"Discard only temporary examples, idempotently");
                    JsonObject settings=obj("mode","text-to-image","renderer","java","width",256,"height",256);
                    rejected(client,"profiles",obj("name","Stale","settings",settings,"revision",9,"examples",ids),409);
                    check(count(root)==1,"Failed training releases claimed examples");
                    job.addProperty("input_id",original);
                    String id=str(client.post("api/jobs",job),"id","");
                    check(id.length()==32,"Training did not evict the original");
                    long deadline=System.nanoTime()+30_000_000_000L;
                    while(true){
                        String status=str(client.get("api/jobs/"+id).getAsJsonObject(),"status","");
                        if("completed".equals(status))break;
                        check(System.nanoTime()<deadline && !status.matches("cancelled|failed"),"Render did not complete");
                        Thread.sleep(30);
                    }
                    Path png=root.resolve("output/Trinity-"+id+"-1.png");
                    byte[] before=Files.readAllBytes(png);
                    String route="jobs/"+id+"/example";
                    rejected(client,route,obj("input_id",original),400);
                    try{client.get("api/"+route);throw new AssertionError("Examples require explicit staging");}
                    catch(Problem e){check(e.code==405,"Staging must be POST");}
                    JsonObject staged=client.post("api/"+route,obj());
                    String example=str(staged,"id","");
                    check(staged.size()==2 && example.length()==32 && str(staged,"kind","").equals("image"),
                            "A private training handle is all the UI needs");
                    job.addProperty("input_id",example);
                    rejected(client,"jobs",job,400);
                    String fromOutput=client.uploadExample(png);
                    rejected(client,"profiles",obj("name","Double","revision",0,"settings",settings,
                            "examples",new String[]{example,fromOutput}),422);
                    example=str(client.post("api/"+route,obj()),"id","");
                    String fileExample=client.uploadExample(input);
                    JsonObject result=client.post("api/profiles",obj("name","Two examples","revision",0,
                            "settings",settings,"examples",new String[]{example,fileExample}));
                    JsonObject trained=result.getAsJsonArray("profiles").get(0).getAsJsonObject();
                    check(bool(trained,"trained",false) && num(trained,"examples",0)==2 && !trained.has("appearance"),
                            "Mix a file and a session result privately");
                    check(Arrays.equals(before,Files.readAllBytes(png)),"Original replaced by training");
                    rejected(client,"profiles",obj("name","Expired","settings",settings,"revision",1,
                            "examples",new String[]{example}),409);
                    String next=str(client.post("api/"+route,obj()),"id","");
                    client.post("api/profiles/discard",obj("examples",new String[]{next}));
                    check(!next.equals(example) && Files.exists(png),"Release staged copies independently");
                    String local=client.upload(png,false,true);
                    job.addProperty("input_id",local);
                    check(bool(client.post("api/jobs",job),"private_source",false),"Private library file lost its restriction");
                    Files.delete(png);
                    rejected(client,route,obj(),404);
                    client.uploadExample(input);
                }
            }
            check(count(root)==0 && Files.isRegularFile(input),"Abandoned examples released at close");
            System.out.println("Training uploads isolated from jobs, quota, discard, stale revision and close cleanup passed.");
        }finally{
            if(previous==null)System.clearProperty("trinity.profiles");else System.setProperty("trinity.profiles",previous);
            try(java.util.stream.Stream<Path> files=Files.walk(root)){
                for(Path p:files.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
    }
}
