package trinity;

import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import javax.imageio.ImageIO;
import javax.swing.*;
import static trinity.Util.*;

/** Headless layout exercise. Pass a directory to save captures from the supplied still. */
public final class NativeWorkspaceTest {
    private static Path screens;
    private static final String PROMPT="A red lighthouse above waves on a rocky island at sunset, dramatic clouds, detailed oil painting";
    private static void check(boolean condition,String reason){
        if(!condition)throw new AssertionError(reason);
    }
    private static void layout(Container p){
        p.doLayout();
        for(Component child:p.getComponents())if(child instanceof Container)layout((Container)child);
    }
    private static <T extends Component> T find(Container root,Class<T> type,String name){
        for(Component child:root.getComponents()){
            if(type.isInstance(child) && (name==null || child instanceof AbstractButton &&
                name.equals(((AbstractButton)child).getText()) || child instanceof JComponent &&
                name.equals(child.getAccessibleContext().getAccessibleName())))return type.cast(child);
            if(child instanceof Container){
                T match=find((Container)child,type,name);
                if(match!=null)return match;
            }
        }
        return null;
    }
    private static JButton button(Container root,String text){
        JButton b=find(root,JButton.class,text);
        check(b!=null,"Missing action "+text);return b;
    }
    private static void fits(Container root,Component child){
        Rectangle bounds=SwingUtilities.convertRectangle(child.getParent(),child.getBounds(),root);
        check(bounds.width>0 && bounds.height>0 && new Rectangle(root.getSize()).contains(bounds),
                child.getClass()+" "+bounds+" outside "+root.getSize());
        for(Component c=child;c!=null;c=c.getParent())check(c.isVisible(),"Hidden parent of "+child.getClass());
    }
    private static void labels(Container root){
        for(Component c:root.getComponents())if(c.isVisible()){
            if(c instanceof JButton){
                JButton b=(JButton)c;
                if(b.getText()!=null && !b.getText().isEmpty()){
                    int text=b.getFontMetrics(b.getFont()).stringWidth(b.getText());
                    if(b.getIcon()!=null)text+=b.getIcon().getIconWidth()+b.getIconTextGap();
                    check(text+4<=b.getWidth(),b.getText()+" label needs "+(text+4)+" in "+b.getWidth());
                    check(b.getX()>=0 && b.getX()+b.getWidth()<=root.getWidth(),b.getText()+" outside parent");
                }
            }else if(c instanceof Container)labels((Container)c);
        }
    }
    private static void paint(JPanel root,String name,int w,int h) throws Exception{
        root.setSize(w,h);for(int i=0;i<4;i++)layout(root);
        BufferedImage frame=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=frame.createGraphics();
        try{
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            root.printAll(g);
        }finally{g.dispose();}
        if(screens!=null && name!=null)ImageIO.write(frame,"png",screens.resolve(name+".png").toFile());
        labels(root);
    }
    private static void test(BufferedImage output) throws Exception{
        NativeTheme.dialogs();
        NativeStudioPreview inspect=new NativeStudioPreview();
        inspect.actions(new JButton(),()->inspect.actual(!inspect.actual));
        inspect.picture=new BufferedImage(801,200,BufferedImage.TYPE_INT_RGB);
        inspect.picture.setRGB(600,100,Color.RED.getRGB());
        inspect.picture.setRGB(800,100,Color.BLUE.getRGB());
        inspect.setSize(200,120);
        for(int y:new int[]{5,60}){
            inspect.dispatchEvent(new java.awt.event.MouseEvent(inspect,java.awt.event.MouseEvent.MOUSE_CLICKED,
                    0,0,150,y,2,false,java.awt.event.MouseEvent.BUTTON1));
            check(inspect.actual==(y==60),"Letterbox click or targeted zoom");
        }
        BufferedImage pixels=new BufferedImage(200,120,BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics=pixels.createGraphics();
        try{
            inspect.paintComponent(graphics);
            check(pixels.getRGB(100,60)==Color.RED.getRGB(),"Target off center");
            inspect.panBy(-1000,0);inspect.paintComponent(graphics);
            check(pixels.getRGB(199,60)==Color.BLUE.getRGB(),"Last pixel missing");
        }finally{graphics.dispose();}
        try(NativeDesktop desktop=new NativeDesktop("http://127.0.0.1:12345/",Paths.get("examples"))){
            JPanel root=desktop.root;NativeStudio studio=desktop.studio;
            NativeStudioPreview preview=find(root,NativeStudioPreview.class,null);
            JCheckBox search=find(root,JCheckBox.class,"Search web before generating");
            JButton suggest=button(root,"Load an example");
            JTextArea query=find(root,JTextArea.class,"Public reference search");
            for(ModelLibrary.Entry model:ModelLibrary.ENTRIES){
                check(NativeWorkspace.modelName("On demand · "+model.file).startsWith(model.name),"Model name");
            }
            check(!NativeWorkspace.modelName("unrecognized").contains("unrecognized"),"Untrusted label");
            studio.rendererState(Diffusion.health());
            int[][] sizes={{1390,918},{780,580},{3440,1440},{740,530},{1024,694}};
            String[] names={"default","small","wide",null,null};
            for(int i=0;i<sizes.length;i++){
                paint(root,names[i],sizes[i][0],sizes[i][1]);
                fits(root,search);fits(root,query);fits(root,suggest);fits(preview,suggest);fits(root,button(root,"Generate image"));
            }
            suggest.doClick(0);
            check(!suggest.isVisible(),"Example chooser should disappear after use");
            check(studio.accept(PROMPT),"Could not edit the example");
            if(search.isSelected())check(query.getText().contains("lighthouse"),"Query not shown");
            JsonObject job=obj("id","11111111111111111111111111111111","status","completed","renderer","local",
                    "prompt",PROMPT,"seed",84,"results",new Object[]{obj("kind","image")});
            JsonObject active=job.deepCopy();
            active.addProperty("status","running");active.addProperty("detail","SD 1.5  ·  Step 4 of 16…");
            studio.display(active,null);
            JProgressBar progress=find(root,JProgressBar.class,null);
            check(!progress.isIndeterminate() && progress.getValue()==4 && progress.getMaximum()==16,"Step feedback");
            check(studio.busy() && !button(root,"Generate image").isEnabled(),"Duplicate render action");
            paint(root,null,780,580);fits(root,button(root,"Cancel"));
            active.addProperty("detail","Preparing the source image…");
            studio.display(active,null);check(progress.isIndeterminate(),"Unexpected percentage");
            studio.display(job,output);
            check(!progress.isVisible() && !progress.isIndeterminate(),"Render still running");
            for(int i=0;i<sizes.length;i++){
                paint(root,i==0?"result":i==1?"small-result":null,sizes[i][0],sizes[i][1]);
                Rectangle last=query.modelToView(query.getDocument().getLength());
                check(last!=null && last.y+last.height<=query.getHeight(),"Public query clipped in "+root.getWidth());
                for(String action:new String[]{"Edit","Animate","Refine image","Save as…","Save project…","100%"}){
                    fits(root,button(root,action));
                }
            }
            button(root,"100%").doClick(0);check(preview.actual,"1:1 view");
            for(String stroke:new String[]{"shift EQUALS","ADD","ADD","LEFT","DOWN"}){
                Object action=preview.getInputMap().get(KeyStroke.getKeyStroke(stroke));
                check(action!=null,"Missing inspection shortcut "+stroke);
                preview.getActionMap().get(action).actionPerformed(null);
            }
            check(preview.magnification==4 && preview.picture==output,"4x view");
            paint(root,null,740,530);
            preview.magnify(false);check(preview.magnification==2,"2x view");
            button(root,"Fit").doClick(0);check(!preview.actual && preview.picture==output,"Fit mutated result");
            check(preview.magnification==1,"Scale was not reset");
            check(!button(root,"Compare").isVisible(),"Unrelated result offered comparison");
            studio.linkResult(job.get("id").getAsString(),"22222222222222222222222222222222");
            studio.display(job,output);paint(root,null,740,530);
            check(button(root,"Compare").isVisible(),"Refinement missing comparison");
            fits(root,button(root,"Compare"));
            JsonObject clip=job.deepCopy();
            clip.add("results",GSON.toJsonTree(new Object[]{obj("kind","video")}));
            studio.display(clip,null);paint(root,null,740,530);
            fits(root,button(root,"Open player"));fits(root,button(root,"Save as…"));
            check(!button(root,"100%").isVisible(),"Zoom control on a video");
            check(!button(root,"Compare").isVisible(),"Comparison on a video");
            fits(root,button(root,"Restyle"));
            check(!button(root,"Play here").isVisible(),"Play here requires a native clip");
            button(root,"Close preview").doClick(0);
            check(preview.picture==null && !studio.busy(),"Could not dismiss preview");
            for(String mode:new String[]{"Image to image","Image to video","Video to video","Text to image"}){
                button(root,mode).doClick(0);
                studio.rendererState(Diffusion.health());
                paint(root,null,780,580);
                if(!mode.equals("Text to image"))fits(root,button(root,mode.equals("Video to video")?"Choose video":"Choose image"));
                if(mode.equals("Image to video"))paint(root,"motion",1240,850);
            }
        }
    }
    public static void main(String[] args) throws Exception{
        check("<1 s".equals(NativeStudio.elapsed(400)),"Sub-second result");
        check("1 min 03 s".equals(NativeStudio.elapsed(63800)),"Render minutes");
        check("1 h 04 min".equals(NativeStudio.elapsed(3842000)),"Long render");
        if(args.length==1)screens=Files.createDirectories(Paths.get(args[0]));
        Path example=Paths.get("examples","sd-landscape.png");
        BufferedImage output=Files.isRegularFile(example)?ImageIO.read(example.toFile()):
                new BufferedImage(512,320,BufferedImage.TYPE_INT_RGB);
        SwingUtilities.invokeAndWait(()->{
            try{test(output);}catch(Exception e){throw new AssertionError(e);}
        });
        System.out.println("Desktop preview, layout, source guidance, query, workflow and zoom checks passed.");
    }
}
