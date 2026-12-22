package trinity;
import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;
import javax.swing.*;
import static trinity.Util.*;

public final class SamplingTest {
    static void check(boolean condition){if(!condition)throw new AssertionError();}
    static void layout(Container c) {
        c.doLayout();
        for(Component child:c.getComponents())if(child instanceof Container)layout((Container)child);
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(()->{
            NativeOptions o=new NativeOptions();
            o.mode(0);o.change(true);
            check(o.presets.isVisible());
            o.cfg.setText("6.5");
            o.negative.setText("motion blur");
            for(Sampling preset:Sampling.values()){
                JButton b=(JButton)o.presets.getComponent(preset.ordinal());
                b.doClick(0);
                JsonObject request=obj("mode","text-to-image","renderer","local","prompt","A harbor with boats");
                o.apply(request,true);
                JsonObject job=StudioSpec.validate(request);
                check(b.isSelected() && num(job,"steps",0)==preset.steps);
                check(job.get("cfg").getAsDouble()==6.5 && "motion blur".equals(str(job,"negative_prompt","")));
            }
            o.steps.setSelectedItem(17);
            for(Component button:o.presets.getComponents())check(!((JButton)button).isSelected());
            o.mode(2);o.change(true);check(!o.presets.isVisible());
            o.mode(0);o.change(false);check(!o.presets.isVisible());
            if(args.length==1)try{
                NativeRefine view=new NativeRefine(ImageIO.read(new File("examples/sd-landscape.png")),
                    "Keep the lighthouse and waves. Add soft moonlight, silver reflections and deep blue clouds.",false);
                JPanel root=view.root;
                root.setSize(root.getPreferredSize());layout(root);layout(root);
                check(root.getWidth()<752 && root.getHeight()<590);
                BufferedImage screen=new BufferedImage(root.getWidth(),root.getHeight(),BufferedImage.TYPE_INT_RGB);
                Graphics2D g=screen.createGraphics();
                try {root.printAll(g);}finally{g.dispose();}
                ImageIO.write(screen,"png",new File(args[0]));
            }catch(Exception e){throw new AssertionError(e);}
        });
        System.out.println("Three sampling presets, custom override and hidden states passed.");
    }
}
