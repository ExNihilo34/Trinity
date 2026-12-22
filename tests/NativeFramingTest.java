package trinity;

import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import static trinity.Util.*;

/** Synthetic subject summaries and an inert client. Matching never generates or writes. */
public final class NativeFramingTest {
    private static final String ID="11111111111111111111111111111111";
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static JsonObject profile(String renderer,int guideW,int guideH,int width,int height){
        JsonObject settings=obj("mode","text-to-image","renderer",renderer,"route",renderer,
                "model",renderer.equals("java")?"java":"example.safetensors",
                "width",width,"height",height,"steps",24,"cfg",5.25,"seed",22);
        if(renderer.equals("local"))settings.addProperty("subject_redraw",27);
        return obj("id",ID,"name","Example object","trained",true,"training","subject","examples",4,
                "guide_width",guideW,"guide_height",guideH,"settings",settings);
    }
    private static <T extends JComponent>T find(Container parent,Class<T> type,String name){
        for(Component item:parent.getComponents()){
            if(type.isInstance(item) && name.equals(item.getAccessibleContext().getAccessibleName()))return type.cast(item);
            if(item instanceof Container){
                T nested=find((Container)item,type,name);
                if(nested!=null)return nested;
            }
        }
        return null;
    }
    private static void layout(Container c){
        c.doLayout();for(Component child:c.getComponents())if(child instanceof Container)layout((Container)child);
    }
    private static void paint(NativeStudio ui,int width,int height){
        ui.root.setSize(width,height);
        for(int i=0;i<4;i++)layout(ui.root);
        ui.matchFraming.scrollRectToVisible(new Rectangle(0,0,10,10));
        BufferedImage output=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=output.createGraphics();
        try{ui.root.printAll(g);}finally{g.dispose();}
        for(JComponent control:new JComponent[]{ui.framingNotice,ui.matchFraming}){
            Rectangle r=SwingUtilities.convertRectangle(control.getParent(),control.getBounds(),ui.root);
            check(control.isVisible() && r.x>=0 && r.x+r.width<=width &&
                    r.height>=control.getPreferredSize().height && r.width>=control.getPreferredSize().width,
                    "Framing control clipped at "+width+" / "+r);
        }
        check(ui.matchFraming.getAccessibleContext().getAccessibleDescription().contains("crop"),"Accessible crop description");
    }
    private static void dimensions(NativeStudio studio,int w,int h){
        JsonObject draft=studio.profileSettings();
        check(num(draft,"width",-1)==w && num(draft,"height",-1)==h,"Expected "+w+" × "+h+" but got "+draft);
        check(!draft.has("guide_width") && !draft.has("guide_height"),"Guide metadata leaked to the settings");
    }
    private static void checkUi(){
        NativeClient client=new NativeClient("http://127.0.0.1:1/");client.close();
        NativeStudio ui=new NativeStudio(client);
        try{
            check(!ui.framingBar.isVisible(),"No warning without a profile");
            JTextArea prompt=find(ui.root,JTextArea.class,"Describe a scene, lighting and style…");
            JButton swap=find(ui.root,JButton.class,"Swap width and height");
            JComboBox<?> size=find(ui.root,JComboBox.class,"Dimensions");
            check(prompt!=null && swap!=null && size!=null,"Studio controls");
            prompt.setText("Keep my current draft");
            for(String engine:new String[]{"local","java"}){
                JsonObject selected=profile(engine,120,80,512,512),saved=selected.deepCopy();
                ui.applyProfile(selected);
                if(engine.equals("local"))ui.colorMix.setValue(36);
                dimensions(ui,512,512);
                check(ui.framingBar.isVisible() && ui.matchFraming.isEnabled() &&
                        ui.framingNotice.getText().contains("33%"),"Square crop estimate");
                paint(ui,790,600);paint(ui,1366,770);paint(ui,2300,950);
                JsonObject before=ui.profileSettings();
                ui.matchFraming.doClick(0);
                dimensions(ui,512,344);
                before.addProperty("height",344);
                check(before.equals(ui.profileSettings()) && !ui.busy() && prompt.getText().equals("Keep my current draft") &&
                        ui.profileId().equals(ID) && saved.equals(selected),"Matching changed other values");
                check(!ui.matchFraming.isEnabled() && !ui.framingNotice.getText().contains("cropped"),"Rounding is close");
                if(engine.equals("local"))check(ui.colorMix.getValue()==36,"AI redraw changed");
                swap.doClick(0);
                check(ui.matchFraming.isEnabled() && ui.framingNotice.getText().contains("55%"),"Refresh after Swap");
                size.setSelectedItem("1536 × 1536");
                dimensions(ui,1536,1536);
                Object action=ui.root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(KeyStroke.getKeyStroke("alt M"));
                check(action!=null,"Missing keyboard action");
                ui.root.getActionMap().get(action).actionPerformed(null);
                dimensions(ui,1536,1024);
                ui.applyProfile(profile(engine,30,120,1024,768));ui.matchFraming.doClick(0);
                dimensions(ui,256,1024);
                ui.applyProfile(profile(engine,120,120,512,768));ui.matchFraming.doClick(0);
                dimensions(ui,768,768);
                ui.applyProfile(profile(engine,120,30,64,96));ui.matchFraming.doClick(0);
                dimensions(ui,96,64);
                check(!ui.matchFraming.isEnabled() && ui.framingNotice.getText().contains("63%") &&
                        ui.framingNotice.getToolTipText().contains("larger"),"Minimum size limits");
                ui.detachProfile();check(!ui.framingBar.isVisible(),"Detached warning remained");
            }
            for(Object width:new Object[]{null,"120",119,121,-1,120.5}){
                JsonObject bad=profile("local",120,80,512,512);
                if(width==null)bad.remove("guide_width");else bad.add("guide_width",GSON.toJsonTree(width));
                ui.applyProfile(bad);
                check(!ui.framingBar.isVisible() && !ui.matchFraming.isEnabled(),"Invalid guide enabled");
                ui.matchFraming.doClick(0);dimensions(ui,512,512);
            }
            ui.applyProfile(profile("java",120,29,512,512));
            check(!ui.framingBar.isVisible(),"Too narrow");
            JsonObject palette=profile("java",120,80,512,512);palette.addProperty("training","color");ui.applyProfile(palette);
            check(!ui.framingBar.isVisible() && ui.previewColor.isVisible(),"Color training has no framing");
        }finally{ui.close();}
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(NativeFramingTest::checkUi);
        System.out.println("Opt-in subject framing, crop math, custom sizes, keyboard, compact/wide layout and draft retention passed.");
    }
}
