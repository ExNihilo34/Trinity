package trinity;

import com.google.gson.*;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.*;
import javax.imageio.ImageIO;

/** Synthetic product illustrations only. No files, network, graphics device or diffusion model. */
public final class SubjectModelTest {
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
    private static void reject(Runnable task){
        try{task.run();}catch(IllegalArgumentException expected){return;}
        throw new AssertionError("Expected rejection");
    }
    private static int rgb(int r,int g,int b){return 0xff000000 | r<<16 | g<<8 | b;}
    private static BufferedImage product(int dx,int dy,double scale,int hue,int contrast){
        // A red travel case with a cream clasp, stitched rim and navy handle.
        BufferedImage out=new BufferedImage(240,240,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<240;y++)for(int x=0;x<240;x++){
            double u=((x+.5)/2-60-dx)/scale,v=((y+.5)/2-60-dy)/scale;
            int value=rgb(222,238,246);
            if(Math.abs(u)<12 && v>=-32 && v< -17 && (Math.abs(u)>8 || v< -28))value=rgb(23,45,70);
            if(Math.abs(u)<30 && v>=-19 && v<25){
                value=rgb(188+hue,51+contrast,45-hue);
                if(Math.abs(u)>=28 || v< -17 || v>=23 || Math.abs(u-15)<1 || Math.abs(u+15)<1)
                    value=rgb(71,39,37);
                if(Math.abs(u)<6 && v>=-6 && v<5)value=rgb(249,206-hue,98+hue);
                if(Math.abs(u)<1.5 && v>=-3 && v<2)value=rgb(46,41,52);
            }
            out.setRGB(x,y,value);
        }
        return out;
    }
    private static int diff(int a,int b){
        return Math.abs((a>>16&255)-(b>>16&255))+Math.abs((a>>8&255)-(b>>8&255))+Math.abs((a&255)-(b&255));
    }
    private static double error(BufferedImage a,BufferedImage b){
        long sum=0;
        for(int y=0;y<a.getHeight();y++)for(int x=0;x<a.getWidth();x++)sum+=diff(a.getRGB(x,y),b.getRGB(x,y));
        return sum/(a.getWidth()*a.getHeight()*3.0);
    }
    private static BufferedImage average(List<BufferedImage> inputs){
        BufferedImage result=new BufferedImage(240,240,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<240;y++)for(int x=0;x<240;x++){
            int r=0,g=0,b=0,n=inputs.size();
            for(BufferedImage image:inputs){
                int pixel=image.getRGB(x,y);
                r+=pixel>>16&255;g+=pixel>>8&255;b+=pixel&255;
            }
            result.setRGB(x,y,rgb(r/n,g/n,b/n));
        }
        return result;
    }
    private static void registration(File contactSheet)throws IOException{
        List<BufferedImage> examples=Arrays.asList(product(-8,-2,1.04,-20,0),product(8,2,.96,20,0),
                product(-5,3,.95,-10,3),product(5,-3,1.05,10,-3),product(-3,0,1,8,-3),product(3,0,1,-8,3));
        BufferedImage held=product(0,0,1,0,0);
        long start=System.nanoTime();
        SubjectModel model=SubjectModel.fit(examples);
        long fit=(System.nanoTime()-start)/1_000_000;
        JsonObject data=model.toJson();
        String json=data.toString();
        check(json.length()<SubjectModel.MAX_JSON_BYTES,"Oversized model");
        check(data.getAsJsonArray("directions").size()==3,"Expected three learned directions");
        SubjectModel restored=SubjectModel.fromJson(JsonParser.parseString(json).getAsJsonObject());
        long total=0;
        double baseline=error(average(examples),held),trained=0;
        for(int i=0;i<24;i++){
            long seed=i*13703203L;
            BufferedImage generated=model.generate(240,240,seed);
            check(error(generated,restored.generate(240,240,seed))==0,"Serialization mismatch");
            for(BufferedImage source:examples)check(error(source,generated)>.2,"Replayed a training sample");
            trained+=error(generated,held)/24;
            int edge=0;
            for(int y=40;y<120;y++)
                edge=Math.max(edge,diff(generated.getRGB(120,y),generated.getRGB(120,y+3)));
            total+=edge;
        }
        int strongest=0;
        BufferedImage naive=average(examples);
        for(int y=40;y<120;y++)strongest=Math.max(strongest,diff(naive.getRGB(120,y),naive.getRGB(120,y+3)));
        System.out.printf(Locale.ROOT,"Held-out mean channel error: unaligned %.3f, trained %.3f (24 seeds). Edge contrast: %d vs %d. Fit %d ms; %d JSON bytes.%n",
                baseline,trained,strongest,total/24,fit,json.length());
        check(trained<baseline*.85,"Registration should improve the held-out case");
        check(total/24>strongest*1.3,"Alignment lost cover detail");
        check(error(model.generate(240,240,12345),model.generate(240,240,23456))>.1,"Seed ignored");
        check(error(model.generate(240,240,12345),model.generate(240,240,12345))==0,"Unstable seed");
        BufferedImage wide=model.generate(1536,640,14);
        check(wide.getWidth()==1536 && wide.getHeight()==640 && wide.getType()==BufferedImage.TYPE_INT_RGB,"Guide format");
        check(wide.getRGB(0,0)!=0xff000000,"Unexpected letterbox");
        // A square learned guide should stay pixel aligned through a center crop,
        // even when a narrow portrait or panorama reuses a single strip of taps.
        BufferedImage square=model.generate(377,377,817);
        for(int edge:new int[]{1,3,105,375,377}){
            int offset=(377-edge)/2;
            check(error(square.getSubimage(offset,0,edge,377),model.generate(edge,377,817))==0,
                    "Cached sample positions shifted a portrait crop");
            check(error(square.getSubimage(0,offset,377,edge),model.generate(377,edge,817))==0,
                    "Cached sample positions shifted a landscape crop");
        }
        check(model.toJson().toString().equals(json),"Mutable model");
        if(contactSheet!=null){
            // Optional visual fixture. Training views, held-out target and
            // unaligned average above four generated guides.
            BufferedImage sheet=new BufferedImage(240*4,240*3,BufferedImage.TYPE_INT_RGB);
            Graphics2D g=sheet.createGraphics();
            try{
                for(int i=0;i<6;i++)g.drawImage(examples.get(i),i%3*240,i/3*240,null);
                g.drawImage(held,720,0,null);g.drawImage(naive,720,240,null);
                for(int i=0;i<4;i++)g.drawImage(model.generate(240,240,i),240*i,480,null);
            }finally{g.dispose();}
            check(ImageIO.write(sheet,"png",contactSheet),"Could not save synthetic comparison");
        }
        reject(()->model.generate(0,128,1));reject(()->model.generate(1537,320,2));
        reject(()->SubjectModel.fromJson(null));
        JsonObject wrong=model.toJson();
        wrong.addProperty("format","other");reject(()->SubjectModel.fromJson(wrong));
        JsonObject missing=model.toJson();
        missing.remove("mean");reject(()->SubjectModel.fromJson(missing));
        JsonObject outside=model.toJson();
        outside.addProperty("height",12.5);reject(()->SubjectModel.fromJson(outside));
        JsonObject vector=model.toJson();
        vector.getAsJsonArray("pose").set(0,new JsonPrimitive(Double.NaN));
        reject(()->SubjectModel.fromJson(vector));
        JsonObject bad=model.toJson();
        JsonObject item=bad.getAsJsonArray("directions").get(0).getAsJsonObject();
        item.addProperty("unit",-1);reject(()->SubjectModel.fromJson(bad));
        item.addProperty("unit",.5);item.addProperty("delta","AAAA");reject(()->SubjectModel.fromJson(bad));
        JsonObject tooMany=model.toJson();
        tooMany.getAsJsonArray("directions").add(item);reject(()->SubjectModel.fromJson(tooMany));
    }
    private static void correlation(){
        // Same geometry, coupled color changes on separate parts of the case.
        List<BufferedImage> examples=Arrays.asList(product(0,0,1,-32,0),product(0,0,1,32,0));
        SubjectModel model=SubjectModel.fit(examples);
        check(model.toJson().getAsJsonArray("directions").size()==1,"Two examples should learn a single direction");
        int lo=255,hi=0;
        for(int i=0;i<24;i++){
            BufferedImage guide=model.generate(120,120,i);
            int red=guide.getRGB(40,61)>>16&255,blue=guide.getRGB(56,60)&255;
            lo=Math.min(lo,red);hi=Math.max(hi,red);
            check(Math.abs((red-blue)-90)<=2,"Lost coupled color changes");
            check(guide.getRGB(3,5)==rgb(222,238,246),"Static background drifted");
        }
        check(hi-lo>15,"Learned colors never varied");
        check(model.toJson().equals(SubjectModel.fit(examples).toJson()),"Fit should be deterministic");
        List<BufferedImage> many=new ArrayList<>();
        for(int i=0;i<12;i++)many.add(product(i%5-2,2-i%3,1,i-6,0));
        SubjectModel complete=SubjectModel.fit(many);
        check(complete.toJson().toString().length()<SubjectModel.MAX_JSON_BYTES,"Maximum example count");
        reject(()->SubjectModel.fit(null));
        reject(()->SubjectModel.fit(Collections.emptyList()));
        reject(()->SubjectModel.fit(Collections.singletonList(examples.get(0))));
        reject(()->SubjectModel.fit(Collections.nCopies(13,examples.get(0))));
        reject(()->SubjectModel.fit(Collections.nCopies(2,examples.get(0))));
        reject(()->SubjectModel.fit(Arrays.asList(examples.get(0),null)));
        reject(()->SubjectModel.fit(Arrays.asList(examples.get(0),new BufferedImage(60,60,BufferedImage.TYPE_INT_ARGB))));
    }
    private static void finePatterns(){
        // Each 12 x 12 block has twelve white diagonal threads in the red channel.
        // A point grid can turn this into stripes that are absent in the original.
        List<BufferedImage> images=new ArrayList<>();
        for(int green:new int[]{84,164}){
            BufferedImage image=new BufferedImage(1440,1440,BufferedImage.TYPE_INT_RGB);
            int[] row=new int[1440];
            for(int y=0;y<1440;y++){
                for(int x=0;x<1440;x++){
                    boolean center=x>=480 && x<960 && y>=480 && y<960;
                    row[x]=rgb(x%12==y%12?255:0,center?green:40,center?40:100);
                }
                image.setRGB(0,y,1440,1,row,0,1440);
            }
            images.add(image);
        }
        SubjectModel model=SubjectModel.fit(images);
        BufferedImage out=model.generate(120,120,17);
        int average=out.getRGB(18,17)>>16&255;
        System.out.println("Fine pattern average channel value: "+average+" (expected 21).");
        check(Math.abs(average-21)<=1,"Avoid aliasing thin repeating threads into false color");
        check((out.getRGB(61,60)>>8&255)>65,"Preserve the center while reducing fine patterns");
    }
    private static void aspectAndAlpha(){
        List<BufferedImage> light=new ArrayList<>(),dark=new ArrayList<>();
        for(int offset:new int[]{-4,4}){
            BufferedImage visible=product(offset,0,1,offset*3,0);
            BufferedImage a=new BufferedImage(240,360,BufferedImage.TYPE_INT_ARGB);
            BufferedImage b=new BufferedImage(240,360,BufferedImage.TYPE_INT_ARGB);
            for(int y=0;y<360;y++)for(int x=0;x<240;x++){
                int pixel=y>=60 && y<300?visible.getRGB(x,y-60):0;
                a.setRGB(x,y,pixel);
                b.setRGB(x,y,pixel==0?0x00ff0066:pixel);
            }
            light.add(a);dark.add(b);
        }
        JsonObject model=SubjectModel.fit(light).toJson();
        check(model.equals(SubjectModel.fit(dark).toJson()),"Transparent colors entered the learned model");
        check(model.get("height").getAsInt()==120 && model.get("width").getAsInt()==80,"Wrong learned aspect");
        BufferedImage rendered=SubjectModel.fromJson(model).generate(240,360,1);
        check(rendered.getRGB(120,10)==rgb(128,128,128),"Expected neutral matte");
        check((rendered.getRGB(84,184)>>16&255)>150 && (rendered.getRGB(84,184)&255)<90,"Portrait subject missing");
        JsonObject invalid=model.deepCopy();
        String encoded=model.get("mean").getAsString();
        invalid.addProperty("mean","!"+encoded.substring(1));
        reject(()->SubjectModel.fromJson(invalid));
        JsonObject injection=model.deepCopy();
        injection.addProperty("path","example");
        reject(()->SubjectModel.fromJson(injection));
        JsonObject signed=model.deepCopy();
        signed.getAsJsonArray("directions").get(0).getAsJsonObject().addProperty("unit",Double.POSITIVE_INFINITY);
        reject(()->SubjectModel.fromJson(signed));
    }
    public static void main(String[] args)throws IOException{
        registration(args.length==0?null:new File(args[0]));correlation();aspectAndAlpha();finePatterns();
        System.out.println("Spatial training, registration, generated variation, private model bounds and persistence passed.");
    }
}
