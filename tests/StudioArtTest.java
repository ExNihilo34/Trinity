package trinity;

import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.*;
import javax.imageio.ImageIO;
import static trinity.Util.*;

/** Headless smoke tests using generated inputs only. Optionally supply a scratch directory for a contact sheet. */
public final class StudioArtTest {
    private static void verify(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
    private static int checksum(BufferedImage image) {
        return Arrays.hashCode(image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth()));
    }
    public static void main(String[] args) throws Exception {
        JsonObject terms=StudioSpec.health().getAsJsonObject("engine").getAsJsonObject("scene_terms");
        verify(terms.size()==6,"Six categories of preset keywords");
        for(String category:terms.keySet())for(com.google.gson.JsonElement word:terms.getAsJsonArray(category)){
            String prompt=word.getAsString().toUpperCase(Locale.ROOT)+"!";
            verify(!ScenePreset.label(prompt,"").isEmpty(),"Listed term not recognized");
            StudioSpec.validate(obj("mode","text-to-image","renderer","java","prompt",prompt));
        }
        verify(ScenePreset.label("a vehicle in a spaceship","").isEmpty(),"Do not match word fragments");
        verify(ScenePreset.label("Whale in space","whale").equals("Outer space"),"Excluded whale");
        verify(ScenePreset.label("Space, whale, city","").equals("Whale in space"),"Scene precedence");
        verify(ScenePreset.label("without city, waves","").equals("Coastal scene"),"Negated city");
        verify(ScenePreset.label("Tokyo without forest","").equals("City skyline"),"Extended tags");
        for(String subject:new String[]{"riding a spaceship","no mountains","a car","a boat at a lake"}){
            try{
                StudioSpec.validate(obj("mode","text-to-image","renderer","java","prompt",subject,"negative_prompt","lake"));
                throw new AssertionError("Unrelated preset fallback");
            }catch(Problem bad){verify(bad.code==400,"Unrecognized scene feedback");}
        }
        String[] themes = {"Blue whale in space","Galaxy and planet","Moonlit mountain lake with aurora",
                "Sunset over the mountains","Night forest cabin","Golden coastal lighthouse",
                "Neon city skyline","Blue whale at sea","Sunrise over the lake","Pine forest and snow"};
        int w=512, h=320;
        JsonObject spec = obj("width", w, "height", h, "seed", 42, "mode","text-to-image",
                              "cfg",7,"steps",24,"prompt",themes[0]);
        BufferedImage sample = StudioArt.draw(spec,null,0);
        int original = checksum(sample);
        verify(sample.getWidth()==w && sample.getHeight()==h && sample.getType()==BufferedImage.TYPE_INT_RGB,"format");
        verify(checksum(StudioArt.draw(spec,null,0))==original,"same inputs");
        spec.addProperty("seed", 43);
        verify(checksum(StudioArt.draw(spec,null,0))!=original,"new seed");
        spec.addProperty("seed",42);
        Set<Integer> distinct = new HashSet<>();
        BufferedImage sheet = args.length==0 ? null : new BufferedImage(2*w,5*h,BufferedImage.TYPE_INT_RGB);
        Graphics2D display = sheet == null ? null : sheet.createGraphics();
        for(int i=0;i<themes.length;i++) {
            spec.addProperty("prompt",themes[i]);
            BufferedImage result=StudioArt.draw(spec,null,0);
            verify(distinct.add(checksum(result)),"distinct scene");
            if(display!=null) display.drawImage(result,i%2*w,i/2*h,null);
        }
        if (display!=null) {
            display.dispose();
            ImageIO.write(sheet,"png",new File(args[0],"scenes.png"));
        }
        spec.addProperty("mode","image-to-image");
        spec.addProperty("strength",1);
        spec.addProperty("prompt","original");
        verify(checksum(StudioArt.draw(spec,sample,0))==original,"preserve original");
        for(String name:new String[]{"monochrome","ink sketch","neon","pastel","vintage","cool","warm","vivid","cinematic","sepia"}) {
            spec.addProperty("prompt",name);
            BufferedImage result=StudioArt.draw(spec,sample,0);
            verify(distinct.add(checksum(result)),"distinct filter "+name);
            if (name.equals("monochrome")) for (int c : StudioArt.pixels(result))
                verify((c>>16&255)==(c&255) && (c>>8&255)==(c&255),"neutral grayscale");
        }
        spec.addProperty("mode","image-to-video");
        spec.addProperty("frames",24); spec.addProperty("fps",12);
        spec.addProperty("prompt","slow pan right with drifting snow");
        long start=System.nanoTime();
        for(int i=0;i<24;i++)
            verify(distinct.add(checksum(StudioArt.draw(spec,sample,i))),"animated frame");
        long millis=(System.nanoTime()-start)/1000000;
        verify(checksum(StudioArt.draw(spec,sample,15))==checksum(StudioArt.draw(spec,sample,15)),"repeatable frame");
        spec.addProperty("mode","video-to-video");
        spec.addProperty("prompt","warm cinematic");
        verify(checksum(StudioArt.draw(spec,sample,0))==checksum(StudioArt.draw(spec,sample,15)),"stable color grade");
        spec.addProperty("strength",.01);
        verify(checksum(StudioArt.draw(spec,sample,1))!=original,"effect strength");
        verify(checksum(sample)==original,"unchanged source");
        spec.addProperty("height",h*2); spec.addProperty("width",h);
        verify(StudioArt.draw(spec,sample,0).getHeight()==h*2,"portrait crop");
        spec.addProperty("mode","text-to-image");
        spec.addProperty("width",1536); spec.addProperty("height",1536);
        verify(StudioArt.draw(spec,null,0).getWidth()==1536,"large scene");
        System.out.println("StudioArt tests passed. 24 motion frames at 512 x 320 in "+millis+" ms.");
    }
}
