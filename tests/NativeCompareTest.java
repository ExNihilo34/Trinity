package trinity;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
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
    static void press(JComponent view,String key){
        Object action=view.getInputMap().get(KeyStroke.getKeyStroke(key));
        check(action!=null);
        view.getActionMap().get(action).actionPerformed(null);
    }
    static BufferedImage ramp(int marker){
        BufferedImage out=new BufferedImage(640,360,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<360;y++)for(int x=0;x<640;x++)
            out.setRGB(x,y,(x&255)<<16 | (y&255)<<8 | marker);
        return out;
    }
    static JButton find(Container parent,String name){
        for(Component child:parent.getComponents()){
            if(child instanceof JButton && name.equals(((JButton)child).getText()))return (JButton)child;
            if(child instanceof Container){
                JButton found=find((Container)child,name);
                if(found!=null)return found;
            }
        }
        return null;
    }
    static void inspect() throws IOException{
        Path file=Files.createTempFile("trinity-inspect-",".png");
        BufferedImage a,b=ramp(2);
        try{
            check(ImageIO.write(ramp(1),"png",file.toFile()));
            a=ImageIO.read(file.toFile());
        }finally{Files.deleteIfExists(file);}
        NativeCompare.Divider split=new NativeCompare.Divider(a,b);
        split.setSize(320,180);
        press(split,"1");
        BufferedImage p=paint(split);
        check(p.getRGB(48,82)==a.getRGB(208,172) && p.getRGB(250,82)==b.getRGB(410,172));
        press(split,"2");
        p=paint(split);
        check(p.getRGB(48,82)==a.getRGB(264,176) && p.getRGB(250,82)==b.getRGB(365,176));
        press(split,"shift RIGHT");press(split,"shift DOWN");
        p=paint(split);
        check(p.getRGB(48,82)==a.getRGB(288,200) && p.getRGB(250,82)==b.getRGB(389,200));
        split.dispatchEvent(new MouseEvent(split,MouseEvent.MOUSE_PRESSED,0,InputEvent.SHIFT_DOWN_MASK,200,100,1,false,MouseEvent.BUTTON1));
        split.dispatchEvent(new MouseEvent(split,MouseEvent.MOUSE_DRAGGED,0,InputEvent.SHIFT_DOWN_MASK,248,148,0,false));
        split.dispatchEvent(new MouseEvent(split,MouseEvent.MOUSE_RELEASED,0,0,248,148,1,false,MouseEvent.BUTTON1));
        check(paint(split).getRGB(48,82)==a.getRGB(264,176));
        split.dispatchEvent(new MouseWheelEvent(split,MouseEvent.MOUSE_WHEEL,0,0,48,82,0,false,MouseWheelEvent.WHEEL_UNIT_SCROLL,1,-1));
        check(paint(split).getRGB(48,82)==a.getRGB(264,176));
        check(split.getAccessibleContext().getAccessibleDescription().contains("400%"));
        press(split,"0");press(split,"4");
        for(int i=0;i<100;i++){press(split,"shift RIGHT");press(split,"shift DOWN");}
        check(paint(split).getRGB(319,179)==b.getRGB(639,359));
        split=new NativeCompare.Divider(plain(640,100,Color.RED),plain(100,640,Color.BLUE));
        split.setSize(320,180);press(split,"1");p=paint(split);
        check(p.getRGB(45,82)==Color.RED.getRGB() && p.getRGB(185,82)==Color.BLUE.getRGB());
        check(p.getRGB(280,82)==split.getBackground().getRGB() && p.getRGB(45,5)==split.getBackground().getRGB());
        for(boolean previews:new boolean[]{false,true}){
            NativeCompare view=new NativeCompare(a,b,previews);
            for(int width:new int[]{560,1920}){
                view.root.setSize(width,width==560?395:900);layout(view.root);layout(view.root);
                check(view.canvas.getHeight()>125);
                JButton max=find(view.root,"400%");
                check(max.getWidth()>=max.getPreferredSize().width);
                max.doClick(0);check(max.isSelected());paint(view.root);
                press(view.canvas,"MINUS");check(find(view.root,"200%").isSelected());
                press(view.canvas,"ADD");check(max.isSelected());
                press(view.canvas,"0");check(find(view.root,"Fit").isSelected());
            }
        }
        BufferedImage large=new BufferedImage(4096,4096,BufferedImage.TYPE_BYTE_GRAY);
        split=new NativeCompare.Divider(large,large);
        split.setSize(321,201);press(split,"4");paint(split);
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(()->{
            try{inspect();}catch(IOException e){throw new AssertionError(e);}
            BufferedImage a=plain(600,300,Color.RED),b=plain(1200,600,Color.BLUE);
            NativeCompare.Divider split=new NativeCompare.Divider(a,b);
            NativeCompare gallery=new NativeCompare(a,b,true);
            gallery.root.setSize(560,395);layout(gallery.root);layout(gallery.root);
            check(gallery.canvas.getAccessibleContext().getAccessibleDescription().contains("pinned"));
            paint(gallery.root);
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
        System.out.println("Comparison rendering, keyboard, zoom, pan, preview layout, bounds and source immutability passed.");
    }
}
