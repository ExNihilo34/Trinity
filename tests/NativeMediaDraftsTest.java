package trinity;

import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import javax.swing.*;
import static trinity.Util.*;

/** No network, actual media, file pickers or renderer required. */
public final class NativeMediaDraftsTest {
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static Component find(Container root,String name){
        for(Component child:root.getComponents()){
            if(child instanceof JLabel && name.equals(((JLabel)child).getText()))return child;
            if(child instanceof JButton && name.equals(child.getAccessibleContext().getAccessibleName()))return child;
            if(child instanceof Container){
                Component hit=find((Container)child,name);
                if(hit!=null)return hit;
            }
        }
        return null;
    }
    private static void click(Container root,String name){
        JButton button=(JButton)find(root,name);
        check(button!=null&&button.isVisible()&&button.isEnabled(),"Action unavailable "+name);
        button.doClick(0);
    }
    private static void source(Path folder){
        try(NativeDesktop desktop=new NativeDesktop("http://127.0.0.1:12345/",folder)){
            NativeStudio studio=desktop.studio;
            JPanel root=desktop.root;
            Path picture=folder.resolve("portrait.png"),second=folder.resolve("dunes.jpg"),film=folder.resolve("trail.mp4");
            check(!studio.choose(picture),"Text prompt must not retain an image");
            click(root,"Image to image");
            check(studio.choose(picture),"Select photo");
            click(root,"Image to video");
            check(find(root,"portrait.png")==null && !find(root,"Remove source").isVisible(),"Photo leaked into animation");
            check(studio.choose(second),"Animation photo");
            click(root,"Video to video");
            check(studio.choose(film) && !studio.choose(second),"Reject wrong replacement type");
            check(find(root,"trail.mp4")!=null,"Bad replacement lost the video");
            click(root,"Text to image");
            check(!find(root,"Remove source").isVisible(),"Text has a source");
            click(root,"Image to video");
            check(find(root,"dunes.jpg")!=null,"Lost animation photo");
            click(root,"Remove source");
            click(root,"Video to video");
            check(find(root,"trail.mp4")!=null,"Removing animation cleared video");
            click(root,"Image to image");
            check(find(root,"portrait.png")!=null,"Lost image editing photo");
            JsonObject job=obj("id","cccccccccccccccccccccccccccccccc","renderer","java","status","completed",
                    "prompt","Pine forest","results",new Object[]{obj("kind","image")});
            studio.display(job,new BufferedImage(64,64,BufferedImage.TYPE_INT_RGB));
            studio.reuse(1,()->false);
            check(find(root,"portrait.png")!=null,"Declining replacement changed the original draft");
            studio.reuse(1,()->true);
            click(root,"Edit");
            click(root,"Close preview");
            click(root,"Image to video");
            check(!find(root,"Remove source").isVisible(),"Removed source came back");
            click(root,"Image to image");
            check(find(root,"Studio image")!=null && find(root,"Trinity-cccccccccc.png")!=null,"Lost result link");
            click(root,"Remove source");
            check(find(root,"Studio image")==null && find(root,"Drop an image")!=null,"Result still attached");
            click(root,"Video to video");
            studio.close();
            check(find(root,"trail.mp4")==null,"Closed studio kept a filename");
        }
    }
    private static void audio(Path folder){
        NativeOptions options=new NativeOptions();
        Path music=folder.resolve("studio.wav"),wind=folder.resolve("wind.mp3");
        options.mode(2);options.sound.setSelectedItem("Custom song");options.setTrack(music);
        options.mode(3);
        check(options.track==null && !options.custom(),"New video inherited the animation song");
        options.sound.setSelectedItem("Custom song");
        check(options.track==null && !options.removeSong.isVisible(),"Unexpected default song");
        options.setTrack(wind);
        options.mode(1);
        check(options.track==null && !options.custom(),"Hidden soundtrack leaked into still");
        options.mode(2);
        check(music.equals(options.track) && options.custom() && options.audio.isVisible(),"Custom song lost");
        options.removeSong.doClick(0);
        check(options.track==null && options.audioLabel.getToolTipText()==null,"Song label not cleared");
        try { options.apply(obj("segments",1,"frames",33,"fps",12,"width",512,"height",320,"renderer","java"),false);
            throw new AssertionError("Missing custom song should block submission"); }
        catch(Problem expected){check(expected.getMessage().contains("soundtrack"),"Wrong message");}
        options.mode(3);
        check(wind.equals(options.track) && options.custom(),"Animation removal cleared video song");
        options.sound.setSelectedItem("Original");options.mode(2);
        check(options.track==null && options.custom(),"Original should be video only");
        options.mode(3);check("Original".equals(options.sound.getSelectedItem()),"Lost original sound setting");
        options.clearTracks();options.mode(2);options.mode(3);
        check(options.track==null,"Closed studio retained audio");
    }
    public static void main(String[] args)throws Exception{
        Path folder=Files.createTempDirectory("trinity-media-draft-");
        try{
            Path film=Files.write(folder.resolve("trail.mp4"),new byte[]{1,2,3});
            SwingUtilities.invokeAndWait(()->{source(folder);audio(folder);});
            check(Files.size(film)==3,"Source file changed");
            Files.delete(film);
            try(NativeClient client=new NativeClient("http://127.0.0.1:12345/")){
                try{client.upload(film,true);throw new AssertionError();}
                catch(Problem expected){check(expected.getMessage().contains("source"),"Missing source guidance");}
                try{client.uploadAudio(folder.resolve("wind.mp3"));throw new AssertionError();}
                catch(Problem expected){check(expected.getMessage().contains("song"),"Missing song guidance");}
            }
        }finally{Files.deleteIfExists(folder.resolve("trail.mp4"));Files.delete(folder);}
        System.out.println("Independent workflow sources, result reuse, soundtrack choices, removal and missing files passed.");
    }
}
