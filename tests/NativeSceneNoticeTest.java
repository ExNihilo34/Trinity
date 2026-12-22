package trinity;

import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import static trinity.Util.*;

/** Match the Java guide to the submitted words. The client is shut down before constructing Studio. */
public final class NativeSceneNoticeTest {
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static <T extends JComponent>T find(Container parent,Class<T> type,String name){
        for(Component child:parent.getComponents()){
            if(type.isInstance(child) && name.equals(child.getAccessibleContext().getAccessibleName()))return type.cast(child);
            if(child instanceof Container){
                T found=find((Container)child,type,name);
                if(found!=null)return found;
            }
        }
        return null;
    }
    private static void workflow(NativeStudio studio,int number){
        Object action=studio.root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .get(KeyStroke.getKeyStroke("control "+number));
        check(action!=null,"Missing workflow keyboard binding");
        studio.root.getActionMap().get(action).actionPerformed(null);
    }
    private static void layout(Container parent){
        parent.doLayout();
        for(Component child:parent.getComponents())if(child instanceof Container)layout((Container)child);
    }
    private static void paint(NativeStudio ui,JPanel notice,int w,int h){
        ui.root.setSize(w,h);
        for(int i=0;i<4;i++)layout(ui.root);
        BufferedImage image=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=image.createGraphics();
        try{ui.root.printAll(g);}finally{g.dispose();}
        for(Component line:notice.getComponents()){
            Rectangle bounds=SwingUtilities.convertRectangle(notice,line.getBounds(),ui.root);
            check(ui.root.getBounds().contains(bounds) && bounds.width>=line.getPreferredSize().width
                    && bounds.height>=line.getPreferredSize().height,"Clipped scene cue at "+w+" × "+h);
        }
        check(SwingUtilities.getAncestorOfClass(JScrollPane.class,notice)==null,"Cue scrolls away");
    }
    private static void cue(NativeStudio ui,JPanel panel,JTextArea prompt,String title){
        check(!ui.busy(),"An edit started a job");
        check(panel.isVisible(),"Missing Java cue");
        String explanation=panel.getAccessibleContext().getAccessibleDescription();
        check(((JLabel)panel.getComponent(0)).getText().contains(title),"Expected "+title+", got "+explanation);
        check(explanation.contains("Presets only") && explanation.contains("Local AI") &&
                explanation.equals(prompt.getAccessibleContext().getAccessibleDescription()),"Missing prompt guidance");
    }
    private static void test(){
        NativeClient client=new NativeClient("http://127.0.0.1:1/");client.close();
        NativeStudio ui=new NativeStudio(client);
        try{
            JPanel panel=find(ui.root,JPanel.class,"Java scene preview");
            JTextArea prompt=find(ui.root,JTextArea.class,"Describe a scene, lighting and style…");
            JTextField negative=find(ui.root,JTextField.class,"Negative prompt");
            JComboBox<?> renderer=find(ui.root,JComboBox.class,"Renderer");
            check(panel!=null && prompt!=null && negative!=null && renderer!=null,"Missing controls");
            check(!panel.isVisible(),"Local AI should have no Java cue");
            renderer.setSelectedIndex(0);
            cue(ui,panel,prompt,"Try an example");
            prompt.setText("Small ceramic teapot");
            cue(ui,panel,prompt,"No Java preset matches");
            paint(ui,panel,790,600);
            prompt.setText("Mountain lake at sunset");
            cue(ui,panel,prompt,"Mountain lake");
            prompt.setText("Blue whale in space");
            cue(ui,panel,prompt,"Whale in space");
            paint(ui,panel,790,600);paint(ui,panel,1366,770);paint(ui,panel,2300,950);
            JsonObject before=ui.profileSettings();
            for(String text:new String[]{"  space  "," whale ","whale, space",""}){
                negative.setText(text);
                NativeOptions options=new NativeOptions();
                options.mode(0);options.change(false);options.negative.setText(text);
                JsonObject body=NativeStudio.job(0,false,prompt.getText(),"512 × 512","",5,12,40,"");
                options.apply(body,false);
                String match=ScenePreset.label(str(body,"prompt",""),str(body,"negative_prompt",""));
                cue(ui,panel,prompt,match.isEmpty()?"No Java preset matches":match);
                check(before.equals(ui.profileSettings()),"A cue changed the draft");
            }
            negative.setText("space");cue(ui,panel,prompt,"Whale at sea");
            for(int n=2;n<=4;n++){
                workflow(ui,n);check(!panel.isVisible(),"Cue in workflow "+n);
                workflow(ui,1);cue(ui,panel,prompt,"Whale at sea");
            }
            for(int engine:new int[]{1,2}){
                renderer.setSelectedIndex(engine);
                check(!panel.isVisible() && prompt.getAccessibleContext().getAccessibleDescription()==null,"Stale AI cue");
                renderer.setSelectedIndex(0);cue(ui,panel,prompt,"Whale at sea");
            }
            JsonObject settings=obj("mode","text-to-image","renderer","java","route","java","model","java",
                    "width",512,"height",512,"steps",20,"cfg",7);
            JsonObject profile=obj("id","11111111111111111111111111111111","name","Synthetic","trained",true,
                    "training","subject","examples",3,"settings",settings);
            ui.applyProfile(profile);check(!panel.isVisible(),"Subject guide suppressed");
            ui.detachProfile();cue(ui,panel,prompt,"Whale at sea");
            profile.addProperty("training","color");ui.applyProfile(profile);
            cue(ui,panel,prompt,"Whale at sea");
            check(prompt.getText().equals("Blue whale in space") && negative.getText().equals("space"),"Draft changed");
            prompt.setText(new String(new char[2001]).replace((char)0,'x'));
            cue(ui,panel,prompt,"Shorten");paint(ui,panel,790,600);
            prompt.setText("");cue(ui,panel,prompt,"Try an example");
        }finally{ui.close();}
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(NativeSceneNoticeTest::test);
        System.out.println("Java preset cues, submitted exclusions, profile and workflow switching, accessibility and compact layout passed.");
    }
}
