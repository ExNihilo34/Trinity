package trinity;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import javax.swing.*;
import static trinity.Util.*;

/** Exercises Trinity's desktop without opening a window, starting a model or accessing personal media. */
public final class NativeDesktopTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void layout(Container c){
        c.doLayout();for(Component item:c.getComponents())if(item instanceof Container)layout((Container)item);
    }
    private static void paint(NativeDesktop desktop,int width,int height){
        JPanel root=desktop.root;
        root.setSize(width,height);layout(root);layout(root);
        BufferedImage image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=image.createGraphics();
        try{root.printAll(g);}finally{g.dispose();}
        check(desktop.studio.root.getWidth()>=width-20);
        check(desktop.studio.root.getHeight()>=height-20);
    }
    private static JsonObject spec(NativeOptions options,boolean ai){
        JsonObject params=NativeStudio.job(options.mode,ai,"Matrix blue","512 × 320","",61,12,options.amount(),"");
        options.apply(params,ai);return params;
    }
    private static JButton button(Container parent,String title){
        for(Component item:parent.getComponents()){
            if(item instanceof JButton && title.equals(((JButton)item).getText()))return (JButton)item;
            if(item instanceof Container){
                JButton match=button((Container)item,title);
                if(match!=null)return match;
            }
        }
        return null;
    }
    private static void refinement(NativeDesktop desktop){
        JButton refine=button(desktop.root,"Refine with Oracle");
        check(refine!=null && refine.isVisible() && refine.getWidth()>=refine.getPreferredSize().width);
        button(desktop.root,"Video to video").doClick(0);
        check(!refine.isVisible());
        button(desktop.root,"Image to video").doClick(0);
        check(refine.isVisible());
        String original="Blue whale",suggestion="<html><b>Use plain text</b></html>";
        JPanel review=NativeStudio.review(original,suggestion);
        int lines=0;
        for(Component child:review.getComponents())if(child instanceof JScrollPane){
            JTextArea field=(JTextArea)((JScrollPane)child).getViewport().getView();
            check(!field.isEditable() && field.getText().equals(lines++==0?original:suggestion));
        }
        check(lines==2);
    }
    private static void controls(){
        NativeDesktop desktop=new NativeDesktop("http://127.0.0.1:12345/",null);
        try{
            paint(desktop,1366,768);paint(desktop,790,600);refinement(desktop);
            NativeOptions options=new NativeOptions();
            options.mode(0);
            JsonObject still=spec(options,false);
            check(!still.has("sound") && !still.has("frames") && !still.has("seed") && !still.has("strength"));
            options.mode(1);options.steps.setSelectedItem(25);
            check(num(spec(options,true),"steps",0)==25);
            options.mode(2);options.segments.setSelectedItem(3);
            options.duration(61,12);check(options.duration.getText().contains("181 frames"));
            options.sound.setSelectedItem("Local score");
            JsonObject animation=spec(options,true);
            check(num(animation,"segments",0)==3 && "score".equals(str(animation,"sound","")) && bool(animation,"stabilize",false));
            options.sound.setSelectedItem("Custom song");
            try{spec(options,false);throw new AssertionError();}catch(Problem expected){}
            options.mode(3);options.change(false);options.sound.setSelectedItem("Original");
            JsonObject grade=spec(options,false);
            check(!grade.has("width") && !grade.has("segments") && !grade.has("frames") && !grade.has("ai_restyle"));
            check("original".equals(str(grade,"sound","")));
            options.treatment.setSelectedIndex(1);options.strength.setSelectedItem("40%");
            JsonObject restyle=spec(options,true);
            check(bool(restyle,"ai_restyle",false) && !restyle.has("steps") && !restyle.has("checkpoint"));
            options.strength.setSelectedItem("90%");
            try{spec(options,true);throw new AssertionError();}catch(Problem expected){}
        }finally{desktop.close();}
    }
    private static void audio() throws Exception{
        String id="11111111111111111111111111111111";
        Path wav=Files.createTempFile("Trinity-audio-",".wav");
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        try{
            Files.write(wav,new byte[]{1,2,3,4});
            server.createContext("/api/uploads",x -> {
                try{
                    if(!"1".equals(x.getRequestHeaders().getFirst("X-Trinity"))
                            || !"audio/wav".equals(x.getRequestHeaders().getFirst("Content-Type"))
                            || Request.bytes(x.getRequestBody(),16).length!=4){
                        x.sendResponseHeaders(400,-1);return;
                    }
                    byte[] response=obj("kind","audio","id",id).toString().getBytes(StandardCharsets.UTF_8);
                    x.sendResponseHeaders(201,response.length);x.getResponseBody().write(response);
                }finally{x.close();}
            });
            server.start();
            try(NativeClient client=new NativeClient("http://127.0.0.1:"+server.getAddress().getPort()+"/")){
                check(id.equals(client.uploadAudio(wav)));
            }
        }finally{server.stop(0);Files.deleteIfExists(wav);}
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(()->{
            check(!HighResolution.showActiveExport());
            JPanel guide=NativeStudio.shortcutGuide();
            check(guide.getComponentCount()%2==0 && guide.getPreferredSize().height<500);
            java.util.Set<String> keys=new java.util.HashSet<>();
            for(int i=0;i<guide.getComponentCount();i+=2){
                check(keys.add(((JLabel)guide.getComponent(i)).getText()));
                check(!((JLabel)guide.getComponent(i+1)).getText().trim().isEmpty());
            }
            for(String key:new String[]{"Ctrl + H","Ctrl + Shift + P","Ctrl + Shift + I","Alt + M","F1"})
                check(keys.contains(key));
        });
        audio();EventQueue.invokeAndWait(NativeDesktopTest::controls);
        System.out.println("Trinity desktop tests passed");
    }
}
