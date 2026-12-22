package trinity;

import java.awt.*;
import java.awt.geom.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.Iterator;
import java.util.Random;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.swing.*;
import static trinity.NativeTheme.*;

/** Keeps the decorative standby art separate from the unmodified result. */
final class NativeStudioPreview extends JPanel {
    BufferedImage picture;
    double position=-1;
    String caption="Ready to create",hint="Choose a prompt and press Create";
    private BufferedImage standby;
    private final NativeRain rain=new NativeRain();
    int phase;
    boolean actual,busy;
    int magnification=1;
    private int offsetX,offsetY,fromX,fromY;
    private Runnable zoomAction;
    java.util.function.DoubleConsumer seekAction;
    private boolean scrubbing;
    private void scrub(int x){
        if(position>=0 && seekAction!=null && getWidth()>50)
            seekAction.accept(Math.max(0,Math.min(1,(x-18.0)/(getWidth()-36))));
    }
    private JButton action;
    void actions(JButton button,Runnable zoom){
        action=button;zoomAction=zoom;setLayout(null);add(button);
    }
    void actual(boolean enabled){
        actual=enabled;magnification=1;offsetX=offsetY=0;
        setCursor(Cursor.getPredefinedCursor(enabled?Cursor.MOVE_CURSOR:Cursor.DEFAULT_CURSOR));repaint();
    }
    void panBy(int x,int y){
        if(!actual || picture==null)return;
        offsetX=bound(offsetX+x,picture.getWidth()*magnification-getWidth());
        offsetY=bound(offsetY+y,picture.getHeight()*magnification-getHeight());
        repaint();
    }
    void magnify(boolean more){
        if(!actual || picture==null)return;
        int next=more?Math.min(4,magnification*2):Math.max(1,magnification/2);
        offsetX=offsetX*next/magnification;offsetY=offsetY*next/magnification;
        magnification=next;
        panBy(0,0);
    }
    @Override public void doLayout(){
        if(action!=null){
            Dimension d=action.getPreferredSize();
            int y=Math.min(getHeight()-d.height-12,titleY(getHeight())+55);
            action.setBounds((getWidth()-d.width)/2,y,d.width,d.height);
        }
    }
    private static int titleY(int height){return Math.min((int)(height*.724),height-112);}
    private static int bound(int v,int extent){
        // Integer centering rounds toward zero. Keep the far edge reachable for odd sizes.
        if(extent<=0)return 0;
        return Math.max(-(extent+1)/2,Math.min(v,extent/2));
    }
    private void inspectAt(Point point){
        if(picture==null || zoomAction==null || position>=0)return;
        if(actual){zoomAction.run();return;}
        int w=getWidth(),h=getHeight();
        if(w<1 || h<1)return;
        double scale=Math.min((double)w/picture.getWidth(),(double)h/picture.getHeight());
        int a=Math.max(1,(int)Math.round(picture.getWidth()*scale));
        int b=Math.max(1,(int)Math.round(picture.getHeight()*scale));
        Rectangle image=new Rectangle((w-a)/2,(h-b)/2,a,b);
        if(!image.contains(point))return;
        int dx=(int)Math.round((image.getCenterX()-point.x)*picture.getWidth()/a);
        int dy=(int)Math.round((image.getCenterY()-point.y)*picture.getHeight()/b);
        zoomAction.run();
        panBy(dx,dy);
    }
    void rain(){phase=(phase+1)%1000000;if(picture==null)repaint();}
    NativeStudioPreview(){
        setOpaque(false);
        getAccessibleContext().setAccessibleName("Studio preview");
        MouseAdapter pan=new MouseAdapter(){
            @Override public void mousePressed(MouseEvent e){
                requestFocusInWindow();
                scrubbing=position>=0 && picture!=null && SwingUtilities.isLeftMouseButton(e)
                    && getWidth()>50 && getHeight()>40 && e.getY()>=getHeight()-32;
                if(scrubbing){scrub(e.getX());return;}
                fromX=e.getX()-offsetX;fromY=e.getY()-offsetY;
            }
            @Override public void mouseReleased(MouseEvent e){scrubbing=false;}
            @Override public void mouseDragged(MouseEvent e){
                if(scrubbing){scrub(e.getX());return;}
                if(!actual || picture==null)return;
                panBy(e.getX()-fromX-offsetX,e.getY()-fromY-offsetY);
            }
            @Override public void mouseClicked(MouseEvent e){
                if(e.getClickCount()==2 && SwingUtilities.isLeftMouseButton(e))inspectAt(e.getPoint());
            }
        };
        addMouseListener(pan);addMouseMotionListener(pan);
    }
    static ImageIcon thumbnail(BufferedImage source){
        int w=source.getWidth(),h=source.getHeight(),d=Math.min(w,h);
        BufferedImage out=new BufferedImage(42,42,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=smooth(out.getGraphics());
        g.setClip(new RoundRectangle2D.Double(0,0,42,42,12,12));
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(source,0,0,42,42,(w-d)/2,(h-d)/2,(w-d)/2+d,(h-d)/2+d,null);
        g.dispose();
        return new ImageIcon(out);
    }
    static ImageIcon thumbnail(Path file) throws IOException {
        NativeClient.local(file);
        if(!Files.isRegularFile(file) || Files.size(file)>(128L<<20))return null;
        try(InputStream in=Files.newInputStream(file);MemoryCacheImageInputStream memory=new MemoryCacheImageInputStream(in)){
            Iterator<ImageReader> readers=ImageIO.getImageReaders(memory);
            if(!readers.hasNext())return null;
            ImageReader reader=readers.next();
            try{
                if(!reader.getFormatName().matches("(?i)png|jpeg|jpg"))return null;
                reader.setInput(memory,true,true);
                int w=reader.getWidth(0),h=reader.getHeight(0);
                if((long)w*h>25000000)return null;
                int step=Math.max(1,Math.max(w,h)/150);
                ImageReadParam params=reader.getDefaultReadParam();
                params.setSourceSubsampling(step,step,0,0);
                return thumbnail(reader.read(0,params));
            }finally{reader.dispose();}
        }
    }
    @Override protected void paintComponent(Graphics graphics){
        int w=getWidth(),h=getHeight();
        if(w<1||h<1)return;
        Graphics2D g=smooth(graphics);
        g.clip(new RoundRectangle2D.Double(0,0,w,h,20,20));
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        if(picture!=null){
            g.setColor(BG);g.fillRect(0,0,w,h);
            double scale=actual?magnification:Math.min((double)w/picture.getWidth(),(double)h/picture.getHeight());
            int a=Math.max(1,(int)Math.round(picture.getWidth()*scale)),b=Math.max(1,(int)Math.round(picture.getHeight()*scale));
            int x=(w-a)/2+bound(offsetX,a-w),y=(h-b)/2+bound(offsetY,b-h);
            if(picture.getColorModel().hasAlpha()){
                g.setColor(PANEL);
                // Bound checkerboard work by the visible region, even on large zoomed images.
                for(int j=Math.max(0,-y/14*14);j<Math.min(b,h-y);j+=14)
                    for(int i=Math.max(0,(-x-14)/28*28)+(j/14%2)*14;i<Math.min(a,w-x);i+=28)
                        g.fillRect(x+i,y+j,Math.min(14,a-i),Math.min(14,b-j));
            }
            if(actual && magnification>1)
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(picture,x,y,a,b,null);
            if(actual && w>145 && h>90){
                g.setColor(new Color(4,11,22,215));g.fillRoundRect(12,12,112,30,14,14);
                g.setColor(FG);g.setFont(font(13,true));g.drawString((magnification*100)+"%    − / +",24,32);
            }
            if(position>=0 && w>50 && h>40){
                int length=w-36;
                g.setColor(new Color(4,11,22,205));g.fillRoundRect(10,h-25,w-20,16,16,16);
                g.setColor(EDGE);g.fillRoundRect(18,h-19,length,4,4,4);
                int current=(int)Math.round(length*position);
                g.setColor(MINT);g.fillRoundRect(18,h-19,current,4,4,4);g.fillOval(14+current,h-21,8,8);
                if(hasFocus()){g.setColor(FG);g.drawRoundRect(10,h-25,w-21,16,16,16);}
            }
        }else{
            int a=Math.min(w,1900),b=Math.max(1,(int)((double)h*a/w));
            if(standby==null || standby.getWidth()!=a || standby.getHeight()!=b)standby=scene(a,b);
            g.drawImage(standby,0,0,w,h,null);
            rain.paint(g,w,(int)(h*.62),phase);
            int y=titleY(h);
            if(h<285)y=h/2;
            if(h<285){g.setColor(new Color(3,13,30,175));g.fillRect(0,0,w,h);}
            if(busy && h>=285){
                int r=(int)(Math.min(w,h)*.15),cx=w/2,cy=(int)(h*.33);
                g.setStroke(new BasicStroke(3f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
                g.setColor(MINT);g.drawArc(cx-r,cy-r,r*2,r*2,90-(phase*8)%360,73);
            }
            center(g,caption,w,y,Math.min(29,Math.max(17,w/25)),true,FG);
            if(h>100)center(g,hint,w,y+26,w<410?13:15,false,new Color(0xb4d1ec));
        }
        g.dispose();
    }
    private static void center(Graphics2D g,String text,int w,int y,int size,boolean bold,Color color){
        while(true){
            g.setFont(font(size,bold));
            int x=(w-g.getFontMetrics().stringWidth(text))/2;
            if(x>=6 || size<=11){
                if(x>=0){g.setColor(color);g.drawString(text,x,y);}
                break;
            }
            size--;
        }
    }
    // A cached, procedural idle illustration. All generated and imported images bypass this layer.
    private static BufferedImage scene(int w,int h){
        BufferedImage canvas=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=smooth(canvas.getGraphics());
        int cx=w/2,cy=(int)(h*.33),d=Math.max(1,(int)(Math.min(w,h)*.30));
        g.setPaint(new RadialGradientPaint(cx,cy,Math.max(1,d*1.95f),new float[]{0,.24f,.56f,1},
                new Color[]{new Color(0x195ea2),new Color(0x09386d),new Color(0x061f40),new Color(0x040e1f)}));
        g.fillRect(0,0,w,h);
        Random rand=new Random(3147);
        for(int i=0;i<w*h/1080;i++){
            int x=rand.nextInt(w),y=rand.nextInt(Math.max(1,h*2/3));
            g.setColor(new Color(166,225,255,20+rand.nextInt(147)));
            if(i%31==0){g.drawLine(x-2,y,x+2,y);g.drawLine(x,y-2,x,y+2);}
            else g.fillRect(x,y,i%8==0?2:1,1);
        }
        for(int i=0;i<3;i++){
            double radius=d*(.52+i*.105);
            g.setColor(new Color(100,192,255,93-i*30));
            g.draw(new Ellipse2D.Double(cx-radius,cy-radius,radius*2,radius*2));
        }
        for(int i=0;i<120;i++){
            double t=i*Math.PI/60,cos=Math.cos(t),sin=Math.sin(t),inner=d*.63,outer=inner+(i%10==0?8:2);
            g.setColor(new Color(103,195,255,i%10==0?176:50));
            g.draw(new Line2D.Double(cx+cos*inner,cy+sin*inner,cx+cos*outer,cy+sin*outer));
        }
        double r=d*.45;
        g.setPaint(new GradientPaint(0,(float)(cy-r),new Color(0x07152e),0,(float)(cy+r),new Color(0x024486)));
        g.fill(new Ellipse2D.Double(cx-r,cy-r,d*.9,d*.9));
        g.setPaint(new GradientPaint(0,(float)(cy-r),new Color(0x226fae),0,(float)(cy+r),new Color(0x97eeff)));
        g.setStroke(new BasicStroke(1.5f));g.draw(new Ellipse2D.Double(cx-r,cy-r,d*.9,d*.9));
        int logo=Math.max(1,(int)(d*.60));
        g.drawImage(mark(logo),cx-logo/2,cy-logo/2,null);
        // Layered, receding mesh follows the perspective of the horizon.
        int horizon=(int)(h*.565);
        g.setStroke(new BasicStroke(.85f));
        int columns=Math.max(30,w/10);
        double[] last=new double[columns+1];
        for(int j=0;j<=32;j++){
            double depth=j/32.,z=depth*depth;
            Path2D ridge=new Path2D.Double();
            for(int i=0;i<=columns;i++){
                double x=i*w/(double)columns,q=i*2./columns-1;
                double hill=(Math.sin(7*q-2.8*depth)+.43*Math.sin(18*q+depth*5)+.34*Math.cos(9*q+depth*6));
                double y=horizon+h*(.245*z-Math.pow(Math.abs(q),1.1)*(.14+.071*hill)*(1-.85*depth));
                if(i==0)ridge.moveTo(x,y);else ridge.lineTo(x,y);
                if(j>0){
                    g.setColor(new Color(50,159,246,(int)(56*(1-depth)+12)));
                    g.draw(new Line2D.Double(x,last[i],x,y));
                }
                last[i]=y;
            }
            g.setColor(new Color(53,168,255,(int)(133*(1-depth)+10)));g.draw(ridge);
        }
        Graphics2D glow=(Graphics2D)g.create();
        glow.translate(cx,horizon);glow.scale(1,.065);
        float span=Math.max(1,Math.min(d*1.2f,w*.48f));
        glow.setPaint(new RadialGradientPaint(0,0,span,new float[]{0,.08f,.39f,1},
               new Color[]{new Color(0xc8f8ff),new Color(0x42bdff),new Color(0x782177da,true),new Color(8,44,108,0)}));
        glow.fillRect(-w,-w,w*2,w*2);glow.dispose();
        g.setPaint(new GradientPaint(0,h*.56f,new Color(3,13,30,0),0,h*.715f,new Color(3,13,30,254)));
        g.fillRect(0,horizon,w,h-horizon);
        g.dispose();return canvas;
    }
}
