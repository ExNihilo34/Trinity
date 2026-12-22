package trinity;

import com.google.gson.JsonObject;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.ImageIO;
import java.awt.Component;
import java.awt.Container;
import javax.swing.*;
import static trinity.Util.*;

/** Offline checks. --render exercises the isolated workers at full resolution without GPU inference. */
public final class NativeSizeTest {
    private static void check(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
    private static JsonObject job(String renderer,int mode,int width,int height,int frames){
        JsonObject input=obj("renderer",renderer,"mode",StudioSpec.MODES.get(mode),"width",width,"height",height,
                "prompt",mode==0?"A mountain lake with stars":mode==1?"Ink sketch":"Slow zoom, snow",
                "seed",17);
        if(mode!=0)input.addProperty("input_id","0123456789abcdeffedcba9876543210");
        if(mode==2){
            input.addProperty("frames",frames);input.addProperty("sound","silent");
            input.addProperty("stabilize",false);input.addProperty("fps",24);
        }
        return StudioSpec.validate(input);
    }
    private static void reject(String renderer,int mode,int width,int height,int frames){
        try{job(renderer,mode,width,height,frames);throw new AssertionError("Size unexpectedly allowed");}
        catch(Problem expected){check(expected.code==400,"Expected input error");}
    }
    private static void verifyStill(Path file)throws Exception{
        BufferedImage frame=ImageIO.read(file.toFile());
        check(frame.getWidth()==4096 && frame.getHeight()==4096,"4096 × 4096 output");
        check(frame.getRGB(3400,3300)!=frame.getRGB(1000,600),"Distinct output pixels");
        frame.flush();
    }
    private static Component control(Container parent,String name){
        for(Component c:parent.getComponents()){
            if((c instanceof JComboBox || c instanceof JButton) &&
                    name.equals(c.getAccessibleContext().getAccessibleName()))return c;
            if(c instanceof Container){
                Component found=control((Container)c,name);
                if(found!=null)return found;
            }
        }
        return null;
    }
    @SuppressWarnings("unchecked")
    private static void drafts(){
        NativeClient client=new NativeClient("http://127.0.0.1:12345/");
        client.close(); // Renderer switches must not start a network request during this test.
        NativeStudio studio=new NativeStudio(client);
        JPanel root=studio.root;
        JComboBox<String> size=(JComboBox<String>)control(root,"Dimensions");
        JComboBox<?> renderer=(JComboBox<?>)control(root,"Renderer");
        JComboBox<?> frames=(JComboBox<?>)control(root,"Frames");
        JButton swap=(JButton)control(root,"Swap width and height");
        check(!swap.isEnabled() && size.getSelectedItem().equals("512 × 512"),"Square defaults");
        size.insertItemAt("536 × 808",size.getItemCount()-1);
        size.setSelectedItem("536 × 808");swap.doClick(0);
        check(size.getSelectedItem().equals("808 × 536"),"Swapping custom dimensions");
        ((JButton)control(root,"Image to image")).doClick(0);
        size.setSelectedItem("512 × 768");
        ((JButton)control(root,"Text to image")).doClick(0);
        check(size.getSelectedItem().equals("808 × 536"),"Text draft restored");
        renderer.setSelectedIndex(0);size.setSelectedItem("3840 × 2160");swap.doClick(0);
        check(size.getSelectedItem().equals("2160 × 3840"),"Java portrait size");
        renderer.setSelectedIndex(2);
        check(size.getSelectedItem().equals("808 × 536"),"Java size leaked into local AI");
        ((JButton)control(root,"Image to image")).doClick(0);
        check(size.getSelectedItem().equals("512 × 768"),"Edit draft restored");
        ((JButton)control(root,"Image to video")).doClick(0);
        size.setSelectedItem("1920 × 1080");
        renderer.setSelectedIndex(1);
        check(size.getSelectedItem().equals("512 × 320"),"Wan default");
        size.setSelectedItem("1024 × 640");frames.setSelectedItem(81);
        check(size.getSelectedItem().equals("512 × 320"),"Wan fallback");
        frames.setSelectedItem(33);
        check(size.getSelectedItem().equals("1024 × 640"),"Temporary limit lost preferred size");
        frames.setSelectedItem(81);size.setSelectedItem("768 × 512");frames.setSelectedItem(33);
        check(size.getSelectedItem().equals("768 × 512"),"Explicit size ignored");
        renderer.setSelectedIndex(2);
        check(size.getSelectedItem().equals("1920 × 1080"),"Local animation draft lost");
        studio.close();
    }
    private static void controls(){
        drafts();
        check(NativeStudio.sizeFits(4096,4096,false,false,false,33),"Java square preset");
        check(!NativeStudio.sizeFits(4096,4096,false,false,true,33),"Local still guard");
        check(!NativeStudio.sizeFits(4096,4096,false,true,false,33),"Comfy still guard");
        check(!NativeStudio.sizeFits(1280,720,true,true,false,5),"Wan multiples of 32");
        NativeOptions options=new NativeOptions();
        options.mode(2);
        for(String backend:new String[]{"java","local","comfy"}){
            boolean wan=backend.equals("comfy");
            check(NativeStudio.sizeFits(1920,1080,true,wan,backend.equals("local"),81)!=wan,"Motion presets");
            JsonObject data=NativeStudio.job(2,wan,"Slow zoom","1920 × 1080","",81,24,35,"");
            data.addProperty("renderer",backend);
            try{options.apply(data,!backend.equals("java"));check(!wan,"Wan desktop size limit");}
            catch(Problem error){check(wan && error.code==400,"Unexpected motion error");}
        }
    }
    private static void render() throws Exception {
        Path folder=Files.createTempDirectory("trinity-native-size-");
        Path still=folder.resolve("render-art.png"),edit=folder.resolve("render-edit.png");
        Path movie=folder.resolve("render-motion.mp4");
        AtomicBoolean stop=new AtomicBoolean();
        try {
            StudioCodec.run(job("java",0,4096,4096,0),null,still,stop,s->{});
            verifyStill(still);
            System.out.println("4096 square procedural still passed, "+Files.size(still)+" bytes.");
            JsonObject settings=job("java",1,4096,4096,0);
            settings.addProperty("filter","sharpen");
            StudioCodec.run(settings,still,edit,stop,s->{});
            verifyStill(edit);
            check(Files.isRegularFile(StudioCodec.underlying(edit)),"Adjustment layer");
            System.out.println("4096 square photo edit and filter passed.");
            JsonObject spec=job("local",2,1920,1080,81);
            // Replace the one GPU inference with a deterministic Java keyframe, then use real motion.
            JsonObject result=DiffusionVideo.process(spec,still,null,movie,stop,s->{
                if(s.contains("frame 1 ") || s.contains("frame 41 ") || s.contains("frame 81 "))System.out.println(s);
            },(key,source,target,cancelled,progress)->{
                check(num(key,"width",0)==512 && num(key,"height",0)==288,"Local motion keyframe bounds");
                StudioCodec.run(job("java",0,512,288,0),null,target,cancelled,progress);
            });
            check(num(result,"frames",0)==81,"Expected motion metadata");
            JsonObject metadata=Video.probe(movie,false);
            check(num(metadata,"width",0)==1920 && num(metadata,"height",0)==1080 &&
                    num(metadata,"frames",0)==81,"Encoded Full HD motion dimensions");
            System.out.println("Full HD 81-frame MP4 passed, "+Files.size(movie)+" bytes.");
            NativeClip clip=NativeClip.decode(movie,stop);
            check(clip.count()==81 && clip.frame().getWidth()<=640,"Preview dimensions");
            check(4L*clip.frame().getWidth()*clip.frame().getHeight()*clip.count()<=24L<<20,"Preview memory");
            clip.release();
            System.out.println("Bounded Full HD preview passed.");
        } finally {
            for(Path file:new Path[]{movie,edit,StudioCodec.underlying(edit),still})Files.deleteIfExists(file);
            Files.deleteIfExists(folder);
        }
    }
    public static void main(String[] args)throws Exception {
        for(int mode=0;mode<=1;mode++){
            job("java",mode,4096,4096,0);
            reject("java",mode,4104,512,0);
            reject("java",mode,4089,512,0);
            for(String backend:new String[]{"local","comfy"}){
                job(backend,mode,1536,1536,0);
                reject(backend,mode,1544,1536,0);
            }
        }
        for(String backend:new String[]{"local","java"}){
            job(backend,2,1920,1080,81);job(backend,2,1080,1920,81);job(backend,2,1440,1440,81);
            reject(backend,2,1920,1088,81);reject(backend,2,1928,64,81);reject(backend,2,1920,1080,82);
        }
        job("comfy",2,768,512,81);
        reject("comfy",2,1024,640,81);reject("comfy",2,1920,1080,5);
        SwingUtilities.invokeAndWait(NativeSizeTest::controls);
        System.out.println("Native, Local and Comfy size checks passed.");
        if(args.length==1 && "--render".equals(args[0]))render();
    }
}
