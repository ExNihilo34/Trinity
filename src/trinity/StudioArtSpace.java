package trinity;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import static java.lang.Math.*;
import static trinity.StudioArt.*;

/** A warped noise field for a dust lane, planets with backlit atmospheres and a blue whale. */
final class StudioArtSpace {
    private final StudioArtScene scene;
    private final Graphics2D g;
    private final int seed;
    StudioArtSpace(StudioArtScene scene) {
        this.scene = scene;
        g = scene.g;
        seed = hash(scene.a.seed ^ scene.a.words.hashCode());
    }
    private double lattice(int x, int y) {
        return (hash(x * 73856093 ^ y * 19349663 ^ seed) >>> 8) / 16777216.;
    }
    private double noise(double x, double y) {
        int i=(int)floor(x), j=(int)floor(y);
        double u=x-i, v=y-j;
        u*=u*(3-2*u); v*=v*(3-2*v);
        double a=lattice(i,j), b=lattice(i+1,j), c=lattice(i,j+1), d=lattice(i+1,j+1);
        return (a+u*(b-a))*(1-v)+(c+u*(d-c))*v;
    }
    private double clouds(double x, double y, int passes) {
        double n=0, weight=.5;
        for(int j=0;j<passes;j++) {
            n+=noise(x,y)*weight;
            double t=x;
            x=x*1.69-y*1.13+1.7;
            y=t*1.13+y*1.69-3.7;
            weight*=.56;
        }
        return n;
    }
    private void nebula() {
        double f=min(1, 850. / max(scene.a.width, scene.a.height));
        int width=max(1,(int)(scene.a.width*f)), height=max(1,(int)(scene.a.height*f));
        BufferedImage dust = new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        int[] p=pixels(dust);
        int steps=4+min(3,scene.a.detail/12);
        int dye = scene.a.has("red","orange","fiery") ? 0xf86d65 :
                scene.a.has("purple","violet","magenta") ? 0xb85caf : 0x6d4bb0;
        double arc=scene.random(-.15,.15);
        for(int j=0, i=0;j<height;j++) for(int k=0;k<width;k++,i++) {
            double u=k/(double)width, v=j/(double)height;
            double x=u*4.5, y=v*3.6;
            double twist=clouds(x+.17,y,4);
            double n=clouds(x+twist*2.3,y+twist*1.6,steps);
            double d=abs(v - .95 + (u*.81) + .61*(twist-.55) + .2*(n-.55)+arc);
            double core = exp(-d*d*14)*(n*.95+twist*.29);
            double t = max(0,(core - .25)*1.6);
            int base=mix(0x030824,0x1d3761,n*.52);
            int gas=mix(0x0f91ae,dye, .5+.54*sin(u*6.3+v*3+2*twist));
            int col=mix(base,gas,t*.95);
            col=mix(col,0xffbea1,max(0,(t-.63)*.87));
            col=mix(col,0xfeeec8,max(0,(t-.96)*2));
            p[i]=mix(col,0x0b1634,max(0,(.29-n)*1.9));
        }
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(dust, AffineTransform.getScaleInstance(scene.w/width,960./height),null);
    }
    void paint() {
        double w=scene.w, s=scene.s;
        nebula();
        scene.stars((int)(w*(1.09+min(40,scene.a.detail)*.017)),960,true);
        for (int n=0; n<6; n++) {
            double x=scene.random(0,w), y=scene.random(47,860), d=scene.random(35,147);
            scene.line(new GradientPaint((float)x,(float)y,alpha(0xdbf9ff,162),(float)(x+d),(float)(y-d*.5),alpha(0xdbf9ff,0)),
                    1,x,y,x+d,y-d*.5);
        }
        if (scene.whale) {
            planet(w*.79,184,s*.105,.32,true);
            planet(w*.145,758,s*.066,-.55,false);
            scene.glow(.32*w,392,s*.35,0x4ffaff,112);
            whale(.50*w,490,min(w*.826,1390),.17);
            for (int i=0;i<120;i++) {
                double t=scene.random(.2,1), x=t*w, y=511+s*(.09+.127*sin(4.3*t)+scene.random(.0,.046))+scene.random(0,91);
                double r=scene.random(.3,2)*t;
                scene.circle(alpha(0x8cebff,(int)scene.random(36,154)),x,y,r);
            }
        } else {
            boolean ringed=!scene.a.has("moon","eclipse","earth","sun","mars");
            planet(w*.55,453,s*(ringed?.257:.327),scene.random(-.48,-.18),ringed);
            planet(w*.19,727,s*.064,-.35,false);
            planet(w*.84,186,s*.035,-.5,false);
            scene.glow(.39*w,265,s*.19,0xffc583,160);
            scene.circle(Color.WHITE,.39*w,265,s*.009);
        }
    }

    private void planet(double x, double y, double r, double angle, boolean rings) {
        AffineTransform before=g.getTransform();
        g.translate(x,y); g.rotate(angle);
        int base=scene.a.has("red","mars","orange")?0xf05640:scene.a.has("purple","violet")?0x8f50c3:0x337fc4;
        scene.glow(0,0,r*1.67,base,120);
        scene.glow(-r*.45,-r*.72,r*.77,0xffcee1,143);
        if (rings) rings(r,180);
        Shape disc=new Ellipse2D.Double(-r,-r,r*2,r*2);
        Shape old=g.getClip();
        scene.paint(new RadialGradientPaint((float)(-r*.64),(float)(-r*.85),(float)(r*2),
                new float[]{0,.12f,.48f,.75f,1},new Color[]{new Color(0xffded1),new Color(0xf99791),new Color(base),
                        new Color(0x1c2148),new Color(0x02132d)}),disc);
        g.clip(disc);
        for (int i=0;i<54;i++) {
            double z=scene.random(-1,1)*r;
            Shape band=new QuadCurve2D.Double(-r,z,0,z+r*.20,r,z);
            g.setStroke(new BasicStroke((float)scene.random(.003,.064)*(float)r));
            g.setColor(alpha(scene.dice.nextBoolean()?0xffd9b4:0x0b153b, (int)scene.random(11,44)));
            g.draw(band);
        }
        scene.circle(new RadialGradientPaint((float)(r*.44),(float)(r*.56),(float)(r*1.6),
                new float[]{0,.59f,.82f,1},new Color[]{alpha(0x050727,245),alpha(0x040e2c,235),alpha(0x0b2049,108),alpha(0,0)}),0,0,r);
        g.setClip(old);
        g.setStroke(new BasicStroke((float)max(.9,r*.011)));
        g.setPaint(new GradientPaint(0,(float)-r,alpha(0xffeccc,246),0,(float)r,alpha(0x72e8ff,55)));
        g.draw(disc);
        if(rings) rings(r,0);
        g.setTransform(before);
    }
    private void rings(double radius, int flip) {
        for(int i=0; i<42; i++) {
            if (i>24 && i<28) continue;
            double d=(1.25+i*.019)*radius, b=.205*d;
            g.setStroke(new BasicStroke((float)(radius*(i%7==0?.012:.005))));
            g.setColor(alpha(i%3==0?0x90edff:0xffd0ae,(int)scene.random(58,188)));
            g.draw(new Arc2D.Double(-d,-b,d*2,b*2,flip,-180,Arc2D.OPEN));
        }
    }

    void whale(double x, double y, double length, double rotation) {
        AffineTransform transform=g.getTransform();
        g.translate(x,y);
        g.rotate(rotation);
        g.scale(length/1000.,length/1000.);
        // Far flipper. The near flipper sits below and behind the eye.
        Path2D.Double far=new Path2D.Double();
        far.moveTo(-284,64); far.curveTo(-324,120,-335,181,-235,201);
        far.curveTo(-270,156,-183,127,-146,83);
        scene.paint(new Color(0x142f5a),far);
        Path2D.Double body=new Path2D.Double();
        body.moveTo(-492,-32);
        body.curveTo(-481,-87,-312,-126,-177,-127);
        body.curveTo(-58,-135,73,-78,175,-56);
        body.curveTo(206,-51,232,-78,252,-74);
        body.curveTo(227,-40,244,-29,296,-25);
        body.curveTo(358,-20,394,-31,426,-68);
        body.curveTo(454,-102,401,-125,382,-208);
        body.curveTo(435,-166,453,-171,475,-94);
        body.lineTo(490,-100);
        body.curveTo(488,-39,469,15,512,55);
        body.curveTo(472,50,441,20,427,-17);
        body.curveTo(358,43,302,49,251,55);
        body.curveTo(113,70,-35,147,-199,134);
        body.curveTo(-332,130,-444,77,-483,16);
        body.quadTo(-503,-5,-492,-32);
        body.closePath();
        Shape old=g.getClip();
        scene.paint(new LinearGradientPaint(-40,-132,-52,144,new float[]{0,.20f,.48f,.69f,.88f,1},
                new Color[]{new Color(0x8de9ec),new Color(0x267fae),new Color(0x124176),
                        new Color(0x11264d),new Color(0x2e5285),new Color(0x66d0de)}),body);
        g.clip(body);
        scene.glow(-417,-84,189,0x43d2ff,95);
        scene.glow(171,-65,124,0xa491ff,81);
        scene.glow(434,-110,101,0x14366b,218);
        scene.glow(462,-29,83,0x326ab4,154);
        // A blue whale's mottled back, with swirls of reflected starlight.
        for (int i=0;i<1200;i++) {
            double u=scene.random(-486,459), v=scene.random(-126,100);
            double d=scene.random(.55,5.6);
            scene.paint(alpha(i%5==0 ? 0x96ffff:0x081b43,(int)scene.random(7,61)),
                    new Ellipse2D.Double(u,v,d*1.51,d*.79));
        }
        for(int i=0;i<19;i++) {
            double q=i*3.9;
            g.setColor(alpha(0x95d3f6,36));
            g.setStroke(new BasicStroke((float)scene.random(.55,1.5)));
            g.draw(new CubicCurve2D.Double(-495,-49+q,-212,-222+q*1.5,25,-51+q,245,-30+q));
        }
        Path2D belly = new Path2D.Double();
        belly.moveTo(-498,-14);
        belly.curveTo(-401,15,-365,33,-301,45);
        belly.curveTo(-136,85,35,111,261,43);
        belly.quadTo(352,36,408,-1);
        belly.lineTo(413,173); belly.lineTo(-511,173); belly.closePath();
        scene.paint(scene.gradient(-18,145,0xc5e6dd,0x42789e),belly);
        g.clip(belly);
        for(int j=0;j<20;j++) {
            double k=j/19.;
            g.setColor(alpha(0x09264e,145));
            g.setStroke(new BasicStroke(1.4f));
            g.draw(new CubicCurve2D.Double(-514,16-k*31,-348,182-k*188,-87,203-k*74,
                    141-k*266,74+k*38));
        }
        g.setClip(old);
        g.setStroke(new BasicStroke(3.6f));
        g.setColor(new Color(0x0b203e));
        g.draw(new CubicCurve2D.Double(-492,-14,-428,6,-375,33,-317,42));
        g.setStroke(new BasicStroke(2.3f));
        g.setPaint(new GradientPaint(0,-118,new Color(0xbeffff),0,119,new Color(0x3e729e)));
        g.draw(body);
        g.setColor(alpha(0xf3ffff,184));
        g.setStroke(new BasicStroke(2.0f));
        g.draw(new CubicCurve2D.Double(-477,-49,-442,-76,-309,-116,-196,-121));
        // Glossy eye and cheek
        scene.circle(new Color(0x113056),-285,31,11);
        scene.circle(new Color(0x488db0),-285,31,7.6);
        scene.circle(new Color(0x03162b),-285,31,6.5);
        scene.circle(Color.WHITE,-287,29,1.7);
        Path2D fin = new Path2D.Double();
        fin.moveTo(-187,63);
        fin.curveTo(-150,102,-113,108,-76,181);
        fin.curveTo(-44,241,12,268,56,269);
        fin.curveTo(-22,212,-41,71,-115,52);
        fin.quadTo(-157,36,-187,63);
        scene.paint(new GradientPaint(-92,60,new Color(0x1e527d),-139,145,new Color(0x091d44)),fin);
        old=g.getClip(); g.clip(fin);
        for(int i=0;i<24;i++) {
            g.setColor(alpha(0x46d4ef,54));
            g.setStroke(new BasicStroke(1));
            g.draw(new CubicCurve2D.Double(-103-i*4,64,-44-i*2,111,-17-i*2,223,61,271));
        }
        g.setClip(old);
        g.setColor(alpha(0x8edde6,182));
        g.setStroke(new BasicStroke(2));
        g.draw(new CubicCurve2D.Double(-76,181,-44,241,12,268,56,269));
        g.setTransform(transform);
    }
}
