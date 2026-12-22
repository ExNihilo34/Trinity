package trinity;

import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.image.BufferedImage;
import javax.swing.*;
import static trinity.NativeTheme.*;

/** Cached streams of decorative characters around the idle preview. */
final class NativeRain {
    private final BufferedImage[] strips=new BufferedImage[24];
    private static final int CELL=16;
    private BufferedImage strip(int i){
        if(strips[i]!=null)return strips[i];
        java.util.Random r=new java.util.Random(i+7637);
        int lines=10+r.nextInt(17);
        BufferedImage image=new BufferedImage(CELL,CELL*lines,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        Font face=new Font("Dialog",Font.PLAIN,13);
        String pool="0123456789<>+=:ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎﾏﾐﾑﾒﾓﾔﾕﾖﾗﾘﾙﾚﾛﾜｦﾝ";
        if(!face.canDisplay('ｱ'))pool="01<>345679XZ01+:/";
        g.setFont(face);
        for(int line=0;line<lines;line++){
            if(line<lines-3 && r.nextInt(8)==0)continue;
            int fade=(int)(180*Math.pow((line+1.)/lines,1.5));
            g.setColor(line==lines-1?new Color(174,236,255):new Color(69,178,255,fade));
            String c=String.valueOf(pool.charAt(r.nextInt(pool.length())));
            g.drawString(c,(CELL-g.getFontMetrics().stringWidth(c))/2,line*CELL+13);
        }
        g.dispose();strips[i]=image;return image;
    }
    void paint(Graphics2D graphics,int w,int h,int step){
        Graphics2D g=(Graphics2D)graphics.create();
        g.clipRect(0,0,w,h);
        int span=(int)(w*.34);
        for(int side=0;side<2;side++)for(int k=0;k*CELL<span;k++){
            int n=side*103+k+1, x=side==0?2+k*CELL:w-18-k*CELL;
            BufferedImage img=strip(n*17%strips.length);
            int interval=h+img.getHeight()+60;
            int y=(n*283+n*n*137+step*(2+n%4))%interval-img.getHeight();
            float intensity=(float)(.58*Math.pow(1.-(double)k*CELL/span,.8)*(.62+.38*(n*13%11)/10.));
            g.setComposite(AlphaComposite.SrcOver.derive(intensity));
            g.drawImage(img,x,y,null);
        }
        g.dispose();
    }
}
