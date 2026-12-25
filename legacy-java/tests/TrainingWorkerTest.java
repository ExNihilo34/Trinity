package trinity;
import java.awt.image.BufferedImage;
import java.util.*;
import java.nio.file.*;
import javax.imageio.ImageIO;
public final class TrainingWorkerTest {
    private static void rejected(List<Path> sources,boolean subject,String advice)throws Exception{
        try{TrainingImages.fit(sources,subject);throw new AssertionError("Should reject the examples");}
        catch(Problem failure){
            if(failure.code!=422 || !failure.getMessage().contains(advice) || failure.getMessage().contains("sample") || failure.getMessage().contains("trinity-training-check-"))
                throw new AssertionError("Expected helpful private feedback");
        }
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("trinity-training-check-");
        List<Path> samples=new ArrayList<>();
        try{
            for(int i=0;i<6;i++){
                Path path=root.resolve("sample"+i+".png");samples.add(path);
                BufferedImage image=new BufferedImage(192,192,BufferedImage.TYPE_INT_RGB);
                for(int y=0;y<192;y++)for(int x=0;x<192;x++)
                    image.setRGB(x,y,Math.abs(x-96-i)<40 && Math.abs(y-96)<32?0xe05732+i*16:0x294380);
                ImageIO.write(image,"png",path.toFile());
            }
            SubjectModel model=SubjectModel.fromJson(TrainingImages.fit(samples,true));
            BufferedImage picture=model.generate(512,512,7);
            if((picture.getRGB(256,256)>>16&255)<160 || (picture.getRGB(8,8)&255)<80)
                throw new AssertionError("Lost spatial conditioning");
            AppearanceModel.fromJson(TrainingImages.fit(samples));
            rejected(Arrays.asList(samples.get(0),samples.get(0)),true,"same picture");
            rejected(Arrays.asList(samples.get(1),samples.get(0),samples.get(1)),false,"Examples 1 and 3");
            Path close=root.resolve("close.png");
            try{
                BufferedImage near=ImageIO.read(samples.get(0).toFile());
                near.setRGB(0,0,near.getRGB(0,0)^1);
                ImageIO.write(near,"png",close.toFile());
                rejected(Arrays.asList(samples.get(0),close),true,"too similar");
            }finally{Files.deleteIfExists(close);}
            ImageIO.write(new BufferedImage(72,72,BufferedImage.TYPE_INT_ARGB),"png",samples.get(0).toFile());
            rejected(samples,true,"transparent");
            rejected(samples,false,"transparent");
            rejected(samples,true,"Check example 1.");
            Collections.rotate(samples,3);
            rejected(samples,false,"Check example 4.");
            rejected(samples,true,"Check example 4.");
            Files.write(samples.get(1),new byte[128]);
            rejected(samples,true,"Check example 2.");
            rejected(samples,false,"Check example 2.");
            Files.write(samples.get(1),new byte[0]);
            rejected(samples,false,"Check example 2.");
            System.out.println("Isolated worker returned complete spatial and color models and actionable private feedback.");
        }finally{
            for(Path path:samples)Files.deleteIfExists(path);
            Files.deleteIfExists(root);
        }
    }
}
