package trinity;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;

/** Synthetic examples and held-out tones. No files, devices, or model services. */
public final class AppearanceModelTest {
    private static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }
    private static void reject(Runnable test){
        try{test.run();}catch(IllegalArgumentException expected){return;}
        throw new AssertionError("Expected validation error");
    }
    private static int rgb(int r,int g,int b){
        return 0xff000000 | Math.max(0,Math.min(r,255))<<16 | Math.max(0,Math.min(g,255))<<8 | Math.max(0,Math.min(b,255));
    }
    private static int graded(int v,int direction){
        // Blue shadows and warm highlights, or their inverse.
        int delta=(int)Math.round(.42*(v-128)*direction);
        return rgb(v+delta,v-delta/5,v-delta);
    }
    private static BufferedImage example(int direction,boolean reverse){
        BufferedImage out=new BufferedImage(64,reverse?3:17,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<out.getHeight();y++)for(int x=0;x<64;x++)
            out.setRGB(x,y,graded(reverse?254-x*4:4*x,direction));
        return out;
    }
    private static int error(int a,int b){
        return Math.abs((a&255)-(b&255))+Math.abs((a>>8&255)-(b>>8&255))+Math.abs((a>>16&255)-(b>>16&255));
    }
    private static AppearanceModel learn(int direction){
        return AppearanceModel.fit(Arrays.asList(example(direction,false),example(direction,true)));
    }
    public static void main(String[] args){
        AppearanceModel trained=learn(1),opposite=learn(-1),mono=learn(0);
        String encoded=trained.toJson().toString();
        check(encoded.length()<4096,"Unexpected model size");
        AppearanceModel restored=AppearanceModel.fromJson(JsonParser.parseString(encoded).getAsJsonObject());
        // Only even tones were seen in fitting. Test odd tones in new spatial order.
        BufferedImage held=new BufferedImage(31,19,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<held.getHeight();y++)for(int x=0;x<held.getWidth();x++){
            int v=1+((x*37+y*11)%128)*2;
            held.setRGB(x,y,(rgb(v,v,v)&0xffffff)|((x+1)*8)<<24);
        }
        BufferedImage identity=trained.transform(held,0),result=trained.transform(held,1);
        BufferedImage reverse=opposite.transform(held,1),mixed=trained.transform(held,.5);
        BufferedImage read=restored.transform(held,1);
        check(identity!=held && held!=result,"Must return separate images");
        long base=0,fitted=0,other=0;
        for(int y=0;y<held.getHeight();y++)for(int x=0;x<held.getWidth();x++){
            int input=held.getRGB(x,y),v=input&255,target=graded(v,1),output=result.getRGB(x,y);
            check(input==identity.getRGB(x,y) && input==((rgb(v,v,v)&0xffffff)|((x+1)*8)<<24),"Source changed");
            check(output>>>24==input>>>24,"Opacity changed");
            check(read.getRGB(x,y)==output,"Persistence altered a pixel");
            base+=error(input,target);fitted+=error(output,target);other+=error(reverse.getRGB(x,y),target);
            for(int shift=0;shift<=16;shift+=8){
                int sum=(output>>shift&255)+v;
                check(Math.abs(sum-2*(mixed.getRGB(x,y)>>shift&255))<=1,"Incorrect blend");
            }
        }
        double count=held.getWidth()*held.getHeight()*3.0;
        System.out.printf(Locale.ROOT,"Held-out mean channel error (0-255) before %.2f, trained %.2f, inverse training %.2f, %d JSON chars%n",
                base/count,fitted/count,other/count,encoded.length());
        check(fitted<base*.4 && other>base,"Did not learn the example tones");
        BufferedImage swatch=new BufferedImage(1,1,BufferedImage.TYPE_INT_RGB);
        swatch.setRGB(0,0,rgb(136,87,162));
        int gray=mono.transform(swatch,1).getRGB(0,0);
        check((gray&255)==(gray>>8&255) && (gray&255)==(gray>>16&255),"Monochrome fit retained saturation");
        // Alternating colors with the same luminance. A fixed-stride sample
        // of the 256-wide image would only see one of them.
        BufferedImage stripes=new BufferedImage(256,128,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<128;y++)for(int x=0;x<256;x++)
            stripes.setRGB(x,y,x%2==0?rgb(198,114,63):rgb(58,142,193));
        AppearanceModel varied=AppearanceModel.fit(Collections.singletonList(stripes));
        int stripeSample=varied.transform(stripes,1).getRGB(0,50);
        check(error(stripeSample,varied.transform(stripes,1).getRGB(1,50))>155,"Lost color variation");
        check(varied.toJson().equals(AppearanceModel.fit(Collections.singletonList(stripes)).toJson()),"Fit changed on repeat");
        BufferedImage flat=new BufferedImage(1,1,BufferedImage.TYPE_INT_RGB);
        flat.setRGB(0,0,rgb(128,128,128));
        check(error(flat.getRGB(0,0),varied.transform(flat,1).getRGB(0,0))<6,"Repeated pattern biased the fitted palette");
        BufferedImage tiny=new BufferedImage(1,1,BufferedImage.TYPE_INT_RGB);
        tiny.setRGB(0,0,rgb(198,114,63));
        for(int y=0;y<128;y++)for(int x=0;x<256;x++)stripes.setRGB(x,y,rgb(58,142,193));
        AppearanceModel balanced=AppearanceModel.fit(Arrays.asList(tiny,stripes));
        check(error(flat.getRGB(0,0),balanced.transform(flat,1).getRGB(0,0))<6,"Larger picture outweighed the small one");
        BufferedImage solid=AppearanceModel.fit(Collections.singletonList(swatch)).transform(held,1);
        check(error(solid.getRGB(0,0),solid.getRGB(3,0))>100,"Flat example erased input detail");
        BufferedImage alpha=new BufferedImage(4,1,BufferedImage.TYPE_INT_ARGB);
        alpha.setRGB(2,0,0x00ff00ff);
        reject(()->AppearanceModel.fit(Collections.singletonList(alpha)));
        alpha.setRGB(0,0,swatch.getRGB(0,0));
        check(AppearanceModel.fit(Collections.singletonList(alpha)).toJson().equals(
                AppearanceModel.fit(Collections.singletonList(swatch)).toJson()),"Invisible pixels influenced fit");
        check(trained.transform(alpha,1).getRGB(2,0)==0x00ff00ff,"Transparent data changed");
        reject(()->AppearanceModel.fit(null));
        reject(()->AppearanceModel.fit(Collections.emptyList()));
        reject(()->AppearanceModel.fit(Collections.singletonList(null)));
        reject(()->trained.transform(held,Double.NaN));
        reject(()->trained.transform(held,1.1));
        reject(()->trained.transform(held,-.1));
        reject(()->AppearanceModel.fromJson(null));
        JsonObject bad=trained.toJson();
        bad.addProperty("format","unknown");reject(()->AppearanceModel.fromJson(bad));
        JsonObject corrupted=trained.toJson();
        for(JsonPrimitive invalid:Arrays.asList(new JsonPrimitive(Double.NaN),new JsonPrimitive(Double.POSITIVE_INFINITY),
                new JsonPrimitive("0.5"),new JsonPrimitive(1.1),new JsonPrimitive(-1))){
            corrupted.getAsJsonArray("curve").set(3,invalid);
            reject(()->AppearanceModel.fromJson(corrupted));
        }
        corrupted.getAsJsonArray("curve").remove(3);reject(()->AppearanceModel.fromJson(corrupted));
        check(trained.toJson().toString().equals(encoded),"Model mutated through JSON");
        System.out.println("Appearance training, held-out transfer, opacity, blend, persistence and validation passed.");
    }
}
