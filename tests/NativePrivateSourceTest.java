package trinity;

import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import static trinity.Util.*;

/** Only generated pixels and the test JVM's unpaired, in-memory routing preference. */
public final class NativePrivateSourceTest {
    private static final String ORIGINAL="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String OTHER="bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final BufferedImage IMAGE=new BufferedImage(256,256,BufferedImage.TYPE_INT_RGB);
    private static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
    private static <T extends JComponent> T find(Container parent,Class<T> type,String name){
        for(Component child:parent.getComponents()){
            if(type.isInstance(child) && (name.equals(child.getAccessibleContext().getAccessibleName()) ||
                    child instanceof JButton && name.equals(((JButton)child).getText())))return type.cast(child);
            if(child instanceof Container){
                T result=find((Container)child,type,name);
                if(result!=null)return result;
            }
        }
        return null;
    }
    private static JsonObject result(String id,boolean video,boolean restricted){
        JsonObject job=obj("id",id,"renderer","java","status","completed","prompt","",
                "seed",31,"results",new JsonObject[]{obj("kind",video?"video":"image")});
        if(restricted)job.addProperty("private_source",true);
        return job;
    }
    private static void ready(NativeStudio app,String mode,String button,boolean enabled){
        app.rendererState(obj("engine",obj("online",true,"route",WorkerPool.instance().profileRoute()),
                "workflows",new JsonObject[]{obj("mode",mode,"ready",true,"ai_restyle",true)}));
        JButton control=find(app.root,JButton.class,button);
        check(control!=null && control.isEnabled()==enabled,button+" enabled="+enabled);
    }
    private static void reject(NativeRefine pass){
        try{pass.request();}catch(Problem blocked){
            check(blocked.code==409 && blocked.getMessage().contains("Local only"),"Clear local-only warning");return;
        }
        throw new AssertionError("Allowed a non-local refinement");
    }
    private static void verify(){
        // A closed client makes any accidental service operation inert.
        NativeClient client=new NativeClient("http://127.0.0.1:1/");
        client.close();
        NativeStudio app=new NativeStudio(client);
        WorkerPool pool=WorkerPool.instance();
        String originalMode=pool.profileRoute();
        try{
            JComboBox<?> renderer=find(app.root,JComboBox.class,"Renderer");
            JComboBox<?> treatment=find(app.root,JComboBox.class,"Video treatment");
            check(renderer!=null && treatment!=null,"Renderer controls");
            JsonObject original=result(ORIGINAL,false,true);
            original.addProperty("profile_id",OTHER);
            check("Subject variation".equals(NativeStudio.displayPrompt(original)),"Keep the Java subject label");
            app.display(original,IMAGE);
            app.reuse(1,()->true);
            check(app.privateSource() && app.privateNotice.isVisible(),"Private source follows Edit");
            renderer.setSelectedIndex(1);
            ready(app,"image-to-image","Generate image",false);
            check(app.privateGuard().contains("ComfyUI"),"ComfyUI edit blocked");
            renderer.setSelectedIndex(0);
            ready(app,"image-to-image","Generate image",true);
            for(String shared:new String[]{"auto","remote"}){
                pool.mode(shared);renderer.setSelectedIndex(2);
                ready(app,"image-to-image","Generate image",false);
                check(app.privateNotice.getText().contains("Local only"),"Local-only edit advice");
            }
            pool.mode("local");
            ready(app,"image-to-image","Generate image",true);
            app.reuse(2,()->true);
            renderer.setSelectedIndex(1);
            ready(app,"image-to-video","Generate video",false);
            check(app.privateSource(),"Private source follows Animate");
            app.display(result(OTHER,false,false),IMAGE);
            check(app.privateSource(),"Changing the visible result must not change the selected source");
            app.reuse(1,()->true);
            ready(app,"image-to-image","Generate image",true);
            check(!app.privateSource() && !app.privateNotice.isVisible(),"Ordinary image should remain editable");
            find(app.root,JButton.class,"Image to video").doClick(0);
            check(app.privateSource(),"Independent private draft retained");
            app.display(result(ORIGINAL,true,true),null);
            app.reuse(3,()->true);
            pool.mode("auto");
            ready(app,"video-to-video","Grade full video",true);
            check(app.privateSource() && app.privateGuard().isEmpty(),"Local full-length grade allowed");
            treatment.setSelectedIndex(1);
            ready(app,"video-to-video","Restyle shot",false);
            treatment.setSelectedIndex(2);
            ready(app,"video-to-video","Restyle shot",false);
            pool.mode("local");
            ready(app,"video-to-video","Restyle shot",true);
            NativeRefine edit=new NativeRefine(IMAGE,"Red case",true,null,0,true);
            check(!edit.model.isEnabled() && edit.model.getItemCount()==1,"Private refinement excludes ComfyUI");
            JsonObject local=edit.request();
            check(str(local,"renderer","").equals("local") && !local.has("private_source"),"Server owns provenance");
            pool.mode("remote");reject(edit);pool.mode("local");
            edit.model.addItem("ComfyUI");edit.model.setSelectedIndex(1);reject(edit);
            NativeRefine normal=new NativeRefine(IMAGE,"Ordinary draft",true);
            check(normal.model.isEnabled() && str(normal.request(),"renderer","").equals("comfy"),"Ordinary refinement unaffected");
        }finally{
            pool.mode(originalMode);
            app.close();
        }
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(NativePrivateSourceTest::verify);
        System.out.println("Private-source edit, animation, restyle, full-length grade and refinement guards passed.");
    }
}
