package trinity;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.ImageIO;
import javax.swing.*;

public final class NativeCompareTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    static BufferedImage paint(JComponent c) {
        BufferedImage out=new BufferedImage(c.getWidth(),c.getHeight(),BufferedImage.TYPE_INT_RGB);
        Graphics2D g=out.createGraphics();try {c.printAll(g);}finally{g.dispose();}
        return out;
    }
    static void layout(Container c) {
        c.doLayout();
        for(Component child:c.getComponents())if(child instanceof Container)layout((Container)child);
    }
    static BufferedImage plain(int w,int h,Color color){
        BufferedImage out=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        Graphics g=out.getGraphics();g.setColor(color);g.fillRect(0,0,w,h);g.dispose();return out;
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(()->{
            BufferedImage a=plain(600,300,Color.RED),b=plain(1200,600,Color.BLUE);
            NativeCompare.Divider split=new NativeCompare.Divider(a,b);
            split.setSize(600,300);
            BufferedImage half=paint(split);
            check(half.getRGB(90,160)==Color.RED.getRGB() && half.getRGB(390,160)==Color.BLUE.getRGB());
            split.dispatchEvent(new MouseEvent(split,MouseEvent.MOUSE_DRAGGED,0,0,475,80,0,false));
            check(paint(split).getRGB(390,160)==Color.RED.getRGB());
            split.moveDivider(-100);check(paint(split).getRGB(50,120)==Color.BLUE.getRGB());
            split.moveDivider(120);check(paint(split).getRGB(500,120)==Color.RED.getRGB());
            Object home=split.getInputMap().get(KeyStroke.getKeyStroke("HOME"));
            split.getActionMap().get(home).actionPerformed(null);
            check(paint(split).getRGB(90,120)==Color.BLUE.getRGB());
            check(a.getRGB(90,120)==Color.RED.getRGB() && b.getRGB(90,120)==Color.BLUE.getRGB());
            if(args.length>0)try{
                NativeCompare view=new NativeCompare(ImageIO.read(new File("examples/sd-landscape.png")),
                    ImageIO.read(new File("examples/sd-pass-65.png")));
                view.root.setSize(910,674);layout(view.root);layout(view.root);
                ImageIO.write(paint(view.root),"png",new File(args[0]));
            }catch(IOException e){throw new AssertionError(e);}
        });
        System.out.println("Before and after rendering, dragging, keyboard control, bounds and source immutability passed.");
    }
}
