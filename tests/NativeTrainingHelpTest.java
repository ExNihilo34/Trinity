package trinity;

import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import static trinity.Util.*;

/** The guide and Profiles entry are fully usable with no server, data folder, or example files. */
public final class NativeTrainingHelpTest {
    private static void check(boolean valid,String reason){if(!valid)throw new AssertionError(reason);}
    private static void layout(Container view){
        view.doLayout();for(Component child:view.getComponents())if(child instanceof Container)layout((Container)child);
    }
    private static void shortcut(JComponent view,int where,String stroke){
        Object name=view.getInputMap(where).get(KeyStroke.getKeyStroke(stroke));
        check(name!=null,"Missing keyboard command "+stroke);view.getActionMap().get(name).actionPerformed(null);
    }
    private static void fit(JComponent root,JComponent button){
        Rectangle r=SwingUtilities.convertRectangle(button.getParent(),button.getBounds(),root);
        check(button.isVisible() && r.width>=button.getPreferredSize().width && r.height>18 && r.x>=0 && r.y>=0 &&
                r.x+r.width<=root.getWidth() && r.y+r.height<=root.getHeight(),
                "Clipped "+button.getAccessibleContext().getAccessibleName()+" "+r);
    }
    private static void paint(NativeTrainingHelp guide,int width,int height){
        guide.root.setSize(width,height);
        for(int pass=0;pass<5;pass++)layout(guide.root);
        for(JButton topic:guide.topics)fit(guide.root,topic);
        fit(guide.root,guide.next);fit(guide.root,guide.previous);fit(guide.root,guide.back);
        check(guide.scroll.getViewport().getHeight()>90 && guide.scroll.getViewport().getWidth()>=330,"Reading area");
        check(guide.scroll.getViewport().getViewSize().width<=guide.scroll.getViewport().getWidth(),"Horizontal clipping");
        BufferedImage image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=image.createGraphics();
        try{guide.root.printAll(g);}finally{g.dispose();}
        Rectangle text=SwingUtilities.convertRectangle(guide.scroll.getParent(),guide.scroll.getBounds(),guide.root);
        int light=0;
        for(int y=text.y+4;y<text.y+text.height-5;y++)
            for(int x=text.x+4;x<text.x+text.width-18;x++)if((image.getRGB(x,y)&255)>175)light++;
        check(light>100,"Missing visible body text");
    }
    private static void verify(){
        NativeProfiles form=new NativeProfiles(null,obj("mode","text-to-image","renderer","java"),p->{throw new AssertionError();});
        form.name.setText("Preserved draft");
        check(form.root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(KeyStroke.getKeyStroke("F1"))!=null,"F1 entry");
        check(form.trainingHelp.getAccessibleContext().getAccessibleDescription().contains("F1"),"Accessible help");
        for(int width:new int[]{632,910,1350}){
            form.root.setSize(width,440);
            for(int pass=0;pass<4;pass++)layout(form.root);
            fit(form.root,form.trainingHelp);
        }
        NativeTrainingHelp help=new NativeTrainingHelp();
        check(!help.page.isEditable() && help.page.isFocusable() && !help.previous.isEnabled(),"Read-only first topic");
        String[][] expected={{"Save profile","1–12","2–12","Use profile"},{"Color and tone","Recent jobs","Preview colors","Use mix"},
                {"Local only","Make first","Match framing","Preview subject","AI redraw"},
                {"Save trained variation","Save as new","Refresh","Reselect"},{"this computer","Deleting the original","Local only"}};
        int window=JComponent.WHEN_IN_FOCUSED_WINDOW;
        for(int i=0;i<expected.length;i++){
            shortcut(help.root,window,"control "+(i+1));
            check(help.topics[i].isSelected() && help.page.getCaretPosition()==0,"Open chapter at the top");
            check(help.page.getAccessibleContext().getAccessibleName().contains(help.topics[i].getText()),"Topic heading");
            for(String phrase:expected[i])check(help.page.getText().contains(phrase),"Missing "+phrase);
            check(!help.page.getText().contains("*"),"Raw formatting marker");
            paint(help,426,302);
            check(help.scroll.getVerticalScrollBar().isVisible(),"Compact reading scroll");
            shortcut(help.root,window,"PAGE_DOWN");
            check(help.scroll.getVerticalScrollBar().getValue()>0,"Page down");
            shortcut(help.root,window,"PAGE_UP");
            check(help.scroll.getVerticalScrollBar().getValue()==0,"Page up");
            paint(help,710,610);paint(help,1270,760);
        }
        check(!help.next.isEnabled(),"Last topic");
        shortcut(help.root,window,"alt LEFT");check(help.topics[3].isSelected(),"Previous topic");
        shortcut(help.topics[3],JComponent.WHEN_FOCUSED,"RIGHT");check(help.topics[4].isSelected(),"Topic arrows");
        help.topics[0].doClick(0);help.next.doClick(0);check(help.topics[1].isSelected(),"Click navigation");
        shortcut(help.root,window,"ESCAPE");check(form.name.getText().equals("Preserved draft"),"Draft changed");
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(NativeTrainingHelpTest::verify);
        System.out.println("Offline training guide, accessibility, keyboard, compact and wide panels passed.");
    }
}
