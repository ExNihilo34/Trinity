package trinity;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.Random;

/** One immutable calibration scene shared by all color previews. */
final class PaletteSample {
    static final int WIDTH=384,HEIGHT=240;
    private static final BufferedImage SCENE=paint();
    private PaletteSample(){}

    /** Shared read-only image for encoding and the non-mutating color transform. */
    static BufferedImage scene(){return SCENE;}
    private static void shape(Graphics2D g,int rgb,int... xy){
        Polygon p=new Polygon();
        for(int i=0;i<xy.length;i+=2)p.addPoint(xy[i],xy[i+1]);
        g.setColor(new Color(rgb));g.fillPolygon(p);
    }
    private static BufferedImage paint(){
        BufferedImage image=new BufferedImage(WIDTH,HEIGHT,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=image.createGraphics();
        try{
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0,0,new Color(0x376bae),0,130,new Color(0xffd498)));
            g.fillRect(0,0,WIDTH,131);
            g.setColor(new Color(0xfffbdc));g.fillOval(90,50,57,57);
            shape(g,0x998da6,0,84,24,82,44,101,73,107,95,122,130,125,174,105,216,110,264,90,384,117,384,132,0,132);
            shape(g,0x525d83,0,88,42,106,56,119,86,125,97,132,0,132);
            g.setPaint(new GradientPaint(0,131,new Color(0x4bbbbc),0,215,new Color(0x174376)));
            g.fillRect(0,131,WIDTH,85);
            Random r=new Random(2771);
            for(int i=0;i<220;i++){
                int x=r.nextInt(WIDTH),y=132+r.nextInt(83);
                g.setColor(Math.abs(x-117)<(y-110)/4?new Color(255,244,186,155):new Color(226,247,254,65));
                g.drawLine(x,y,x+2+r.nextInt(10),y);
            }
            // Sunlit western face and a cool eastern shadow.
            shape(g,0xfff9dd,271,63,294,63,300,130,264,130);
            shape(g,0x8a8fac,286,63,294,63,300,130,289,130);
            shape(g,0xe9483e,269,82,296,82,297,99,267,99);
            shape(g,0x972c46,287,82,296,82,297,99,288,99);
            g.setColor(new Color(0x21273d));g.fillRect(264,59,37,6);g.fillRect(270,43,25,17);
            g.setColor(new Color(0xffdd74));g.fillRect(273,45,8,13);g.fillRect(284,45,8,13);
            shape(g,0xe94331,266,43,282,30,299,43);
            g.setColor(new Color(0x22283b));g.fillRect(281,24,2,8);g.fillRoundRect(277,109,8,18,7,7);
            shape(g,0x203044,158,158,203,131,259,122,322,116,384,87,384,201,344,171,267,164);
            shape(g,0x318467,184,148,215,129,266,118,306,120,338,114,384,82,384,112,322,136,229,137);
            shape(g,0x8dbb56,184,148,215,129,266,118,306,120,244,126);
            shape(g,0x102035,384,119,346,135,293,146,277,170,244,179,212,216,384,216);
            shape(g,0xff7648,63,160,83,132,83,160);
            shape(g,0xfffcdf,86,129,86,160,105,160);
            shape(g,0x1b2537,59,163,109,163,102,169,67,169);
            g.setColor(new Color(0x192838));
            for(int i=0;i<3;i++){
                int x=166+i*15,y=i==1?46:53+i;
                g.drawArc(x,y,9,7,10,125);g.drawArc(x+8,y,9,7,45,125);
            }
            // Neutral ramp exposes clipped shadows and highlights. Patches show hue changes.
            int[] swatches={0xe93c41,0xfa8931,0xffdd43,0x4cab50,0x28c5c0,0x375cda,0x9354bf,0xde659c};
            for(int i=0;i<swatches.length;i++){
                g.setColor(new Color(swatches[i]));g.fillRect(i*48,216,48,12);
            }
            for(int x=0;x<WIDTH;x++){
                int value=x*255/(WIDTH-1);
                g.setColor(new Color(value,value,value));g.fillRect(x,228,1,12);
            }
        }finally{g.dispose();}
        return image;
    }
}
