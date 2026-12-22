package trinity;
import java.nio.file.*;
import java.awt.image.BufferedImage;
import java.util.*;
import com.google.gson.*;
import static trinity.Util.*;

/** Optional local GPU check using the shipped lighthouse and the active verified checkpoint. */
public final class RefinementLiveCheck {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static double distance(Path a,Path b)throws Exception{
        BufferedImage x=StudioCodec.image(a),y=StudioCodec.image(b);
        check(x.getWidth()==y.getWidth()&&x.getHeight()==y.getHeight());long total=0;
        for(int i=0;i<x.getWidth();i++)for(int j=0;j<x.getHeight();j++)
            for(int shift:new int[]{0,8,16})total+=Math.abs(((x.getRGB(i,j)>>shift)&255)-((y.getRGB(i,j)>>shift)&255));
        return total/(3.0*x.getWidth()*x.getHeight());
    }
    static Path run(NativeClient client,String input,int strength,Path dir)throws Exception{
        String name="pass-"+strength+".png";
        JsonObject spec=obj("mode","image-to-image","renderer","local","input_id",input,"seed",7431,"width",512,"height",320,
            "prompt","Detailed red lighthouse on the coast at sunset, crashing waves, dramatic clouds, fine oil painting",
            "strength",strength/100.0,"steps",20,"cfg",7);
        String job=str(client.post("api/jobs",spec),"id","");
        for(int i=0;i<1800;i++){
            Thread.sleep(300);
            JsonObject row=client.get("api/jobs/"+job).getAsJsonObject();
            String state=str(row,"status","");
            if("completed".equals(state))return client.save(job,0,false,dir.resolve(name),false);
            if(state.equals("failed")||state.equals("cancelled"))throw new AssertionError(str(row,"detail","Job failed"));
        }
        throw new AssertionError("Render timed out");
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("trinity-refinement-");
        Path source=Paths.get("examples","sd-landscape.png");
        byte[] original=Files.readAllBytes(source);
        try(Trinity app=new Trinity(root,0);NativeClient client=new NativeClient(app.url())){
            app.start();String id=client.upload(source,false);
            Path low=run(client,id,25,root),high=run(client,id,65,root);
            double a=distance(source,low),b=distance(source,high);
            System.out.printf(Locale.ROOT,"Mean pixel change out of 255 at 25%%: %.2f, at 65%%: %.2f%n",a,b);
            check(a>0&&b>a&&distance(low,high)>1&&Arrays.equals(original,Files.readAllBytes(source)));
            try(java.util.stream.Stream<Path> files=Files.list(root.resolve("output"))){check(files.count()==2);}
            System.out.println("Two distinct passes retained the original file and job history.");
            if(args.length==1 && "--examples".equals(args[0])){
                Path next=run(client,client.upload(low,false),35,root);
                check(distance(low,next)>0 && Arrays.equals(original,Files.readAllBytes(source)));
                for(Path file:new Path[]{low,high,next}){
                    String label=file.equals(next)?"pass-25-then-35.png":file.getFileName().toString();
                    Files.copy(file,Paths.get("examples","sd-"+label));
                }
                System.out.println("Chained refinement passed. Three new examples saved.");
            }
        }finally{
            try(java.util.stream.Stream<Path> all=Files.walk(root)){
                for(Path f:all.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(f);
            }
        }
    }
}
