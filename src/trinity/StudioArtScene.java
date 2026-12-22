package trinity;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.Random;
import static java.lang.Math.*;
import static trinity.StudioArt.*;

/** Layered, seed-driven landscape prints in a 960-unit tall coordinate system. */
class StudioArtScene {
    // sky, horizon haze, sunset, light, middle distance, foreground, reflections
    private static final int[][] PALETTES = {
        {0x0b1437, 0x225d83, 0xe79785, 0xffe7b5, 0x314364, 0x0a1931, 0x316783},
        {0x090e32, 0x34376f, 0x9687cf, 0xffeace, 0x364478, 0x0b143a, 0x415695},
        {0x031932, 0x086383, 0x63d9ce, 0xffefc4, 0x1b6375, 0x052535, 0x187a8c},
        {0x291446, 0x9a3679, 0xff925c, 0xffed98, 0x743861, 0x211231, 0xb74a69},
        {0x25104e, 0x653fb4, 0xf973b7, 0xffddd0, 0x4f428a, 0x150f37, 0x5943ab},
        {0x297da3, 0x7fced2, 0xffdeac, 0xfff5cd, 0x5b9195, 0x133343, 0x529fa7},
        {0x25244d, 0x856284, 0xf4aa66, 0xffedb2, 0x6c535e, 0x241f3a, 0xb37165},
        {0x0c3e41, 0x46837a, 0xd1e7ae, 0xfff7cb, 0x306360, 0x072d35, 0x438d83}
    };

    final StudioArt a;
    final Random dice;
    final double w, s, scale;
    final int sky, haze, glow, warm, mid, dark, water;
    final boolean ocean, forest, city, space, whale, daylight, aurora, dusk;
    final BufferedImage frame;
    final Graphics2D g;
    double sunX, sunY, horizon, radius;
    private final int complexity;

    StudioArtScene(StudioArt a) {
        this.a = a;
        // Vary the composition as well as the colorway. Separate prompts keep their own layouts.
        dice = new Random(((long)hash(a.seed) << 32) + a.words.hashCode());
        w = max(120, min(7000, 960. * a.width / a.height));
        s = min(960, w);
        scale = a.height / 960.;
        frame = new BufferedImage(a.width, a.height, BufferedImage.TYPE_INT_RGB);
        g = frame.createGraphics();
        quality(g);
        g.scale(a.width / w, scale);
        whale = a.has("whale", "whales", "humpback", "cetacean", "leviathan");
        space = a.has("cosmos","cosmic","space","galaxy","galaxies","nebula","planet","planets","saturn","orbit","interstellar","astronaut","universe","celestial","deep space","solar system");
        city = a.has("city","cityscape","skyline","downtown","urban","metropolis","skyscrapers","buildings","tokyo","cyberpunk");
        ocean = whale || a.has("sea","ocean","beach","coast","coastal","waves","wave","marine","lighthouse","sailboat","cliffs","shore","island","seascape");
        forest = a.has("forest","woods","woodland","woodlands","jungle","grove","pine trees");
        daylight = a.has("day","daytime","sunny","morning","spring","daylight","afternoon","noon","summer");
        aurora = a.has("aurora","northern lights","borealis","southern lights");
        dusk = a.has("sunrise","sunset","dusk","golden","sun","dawn","twilight","evening");
        boolean night = a.has("night","nighttime","moon","moonlight","moonlit","midnight","stars","starry","nocturnal");
        int p = a.has("purple","violet","lavender","pink","magenta","neon") ? 4
              : a.has("orange","fiery","red","crimson","coral") ? 3
              : a.has("gold","golden","yellow","amber","autumn","fall") ? 6
              : a.has("turquoise","teal","cyan","aqua") || aurora ? 2
              : a.has("green","emerald","moss") ? 7
              : daylight && !dusk && !night ? 5
              : dusk ? (dice.nextBoolean() ? 3 : 6)
              : night || a.has("blue") ? (dice.nextBoolean() ? 1 : 2)
              : city ? (dice.nextBoolean() ? 3 : 4) : forest ? (dice.nextBoolean() ? 7 : 2)
              : dice.nextInt(5);
        int[] palette = PALETTES[p];
        sky = night && !space ? mix(palette[0], 0x050624, .36) : palette[0];
        haze = palette[1]; glow = palette[2]; warm = palette[3]; mid = palette[4];
        dark = palette[5]; water = palette[6];
        complexity = min(a.detail, 64);
        sunX = w * random(.58, .76);
        sunY = random(248, 351);
        horizon = city ? 665 : ocean ? 567 : 675;
        radius = s * (city ? random(.147, .184) : ocean || dusk ? random(.082, .128) : random(.047, .078));
    }

    BufferedImage render() {
        try {
            if (space) new StudioArtSpace(this).paint();
            else {
                atmosphere();
                if (city) buildings();
                else if (ocean) coast();
                else mountains();
                reflect();
                if (ocean && !city) atSea();
                else if (!city) shoreline();
            }
            return frame;
        } finally { g.dispose(); }
    }

    double random(double a, double b) { return a + dice.nextDouble() * (b - a); }
    Color c(int color) { return new Color(color); }
    void paint(Paint color, Shape shape) { g.setPaint(color); g.fill(shape); }
    void rect(Paint color, double x, double y, double width, double height) {
        paint(color, new Rectangle2D.Double(x,y,width,height));
    }
    void circle(Paint color, double x, double y, double radius) {
        paint(color, new Ellipse2D.Double(x-radius,y-radius,2*radius,2*radius));
    }
    void glow(double x, double y, double r, int color, int strength) {
        circle(new RadialGradientPaint((float)x, (float)y, (float)r, new float[]{0,1},
                new Color[]{alpha(color, strength), alpha(color,0)}), x,y,r);
    }
    void line(Paint color, double thick, double x1, double y1, double x2, double y2) {
        g.setPaint(color);
        g.setStroke(new BasicStroke((float)thick, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Line2D.Double(x1,y1,x2,y2));
    }
    Path2D.Double poly(double... pts) {
        Path2D.Double p = new Path2D.Double();
        p.moveTo(pts[0],pts[1]);
        for (int i = 2; i < pts.length; i += 2) p.lineTo(pts[i],pts[i+1]);
        p.closePath();
        return p;
    }
    GradientPaint gradient(double top, double bottom, int start, int end) {
        return new GradientPaint(0,(float)top,c(start),0,(float)bottom,c(end));
    }
    void stars(int count, double maxY, boolean entire) {
        for (int i=0; i<count; i++) {
            double x=random(0,w), y=random(0,maxY);
            double shine=pow(dice.nextDouble(), 7);
            double r=.33 + shine * 1.68;
            int tone = dice.nextInt(3) == 0 ? 0xffdcc7 : 0xc6f6ff;
            int value = (int)((136 + 119*shine) * (entire ? 1 : 1-y/maxY));
            if (shine > .66) glow(x,y, r*5.4, tone,value/2);
            if (shine > .913) {
                line(alpha(tone,value*2/3),.85,x-r*3,y,x+r*3,y);
                line(alpha(tone,value*2/3),.85,x,y-r*4,x,y+r*4);
            }
            circle(alpha(tone,value), x,y,r);
        }
    }

    private void atmosphere() {
        rect(new LinearGradientPaint(0,0,0,(float)horizon,new float[]{0,.47f,.83f,1},
                new Color[]{c(sky),c(haze),c(glow),c(mix(glow,warm,.67))}), 0,0,w,960);
        if (!daylight || a.has("stars")) stars((int)((430 + complexity * 8)*w/1400), horizon*.71,false);
        if (aurora) {
            for (int band=0; band<2; band++) {
                for (int i=0; i<800; i++) {
                    double u = i / 800., x = u*w;
                    double y = 211 + band*82 + 70*sin(u*5.4) + 30*sin(u*14 + .4*band) - 69*u;
                    double size = random(95,207) * (.8+.18*sin(u*54));
                    int t = mix(0x4df6c5,0x9771ff,u*.76+.18*band);
                    int v = (int)random(35,91);
                    Paint curtain = new LinearGradientPaint((float)x,(float)(y-size),(float)x,(float)(y+37),
                            new float[]{0,.83f,1},new Color[]{alpha(t,0),alpha(t,v),alpha(t,0)});
                    line(curtain,w/540,x,y+37,x+size*.21,y-size);
                }
            }
        }
        // Slivers of cloud lit from beneath.
        for (int i=0; i<29; i++) {
            double x=random(-.1*w,w), y=random(154,horizon*.8), len=random(32,w*.36);
            double d=random(1.5,10);
            paint(alpha(mix(glow,warm,.33), (int)random(16,42)),poly(x,y,x+.27*len,y-d*.6,x+.31*len,y-d,
                    x+.39*len,y-d*.65,x+.5*len,y-d*1.2,x+.66*len,y-d*.4,x+len,y-2,x+.57*len,y+d*.35));
        }
        glow(sunX, sunY, radius*4.9, warm, 93);
        glow(sunX, sunY, radius*1.72, warm, 130);
        Shape disc = new Ellipse2D.Double(sunX-radius, sunY-radius, 2*radius, 2*radius);
        if (a.has("crescent")) {
            Area shape = new Area(disc);
            shape.subtract(new Area(new Ellipse2D.Double(sunX-radius*.56,sunY-radius*1.26,radius*1.8,radius*1.8)));
            disc = shape;
        }
        Shape old = g.getClip();
        g.clip(disc);
        rect(gradient(sunY-radius,sunY+radius,0xfff9dc,city ? 0xff8e8e : warm),sunX-radius,sunY-radius,2*radius,2*radius);
        if (city) for (int i=0; i<9; i++)
            rect(alpha(haze,155),sunX-radius,sunY+radius*(-.04+i*.12),radius*2,1+.9*i);
        g.setClip(old);
    }

    private void peak(Path2D p, double x, double y, double endX, double endY, int n, double variation) {
        if (n==0) { p.lineTo(endX,endY); return; }
        double xx=(x+endX)*.5, yy=(y+endY)*.5 + random(-variation,variation);
        peak(p,x,y,xx,yy,n-1,variation*.555);
        peak(p,xx,yy,endX,endY,n-1,variation*.555);
    }
    private void summit(double x, double y, double span, int tone, boolean snow) {
        double base = horizon + 20, d = base - y;
        Path2D.Double mass = new Path2D.Double();
        mass.moveTo(x-span,base);
        peak(mass,x-span,base,x,y,6,d*.118);
        peak(mass,x,y,x+span,base,6,d*.118);
        mass.closePath();
        paint(gradient(y,base,tone,mix(tone,haze,.39)),mass);
        Shape old = g.getClip();
        g.clip(mass);
        Path2D.Double face = new Path2D.Double();
        face.moveTo(x,y);
        double tx = x;
        for (int i=1; i<=13; i++) {
            tx += random(-span*.079,span*.073);
            face.lineTo(tx, y + d*i/13);
        }
        face.lineTo(x+span+8,base);
        face.lineTo(x+span+8,y);
        paint(alpha(mix(tone,glow,.44),205),face);
        for (int i=0;i<22;i++) {
            double xx = x + span*random(-.67,.67), yy=y+d*(abs(xx-x)/span+random(0,.31));
            paint(alpha(i%3==0 ? warm:dark,(int)random(10,49)),
                poly(xx,yy,xx-span*.042,yy+d*.13,xx+random(-.4,.33)*span,base,xx+span*.074,yy+d*.14));
        }
        if (snow) {
            for (int dir : new int[]{-1,1}) {
                double snowLine = random(.21,.32);
                Path2D cap = new Path2D.Double();
                cap.moveTo(x,y-3); cap.lineTo(x+span*dir*.65,y-6);
                cap.lineTo(x+span*dir*.65,y+d*.34);
                for (int j=15; j>=0; j--) {
                    double u=j/15.;
                    cap.lineTo(x+span*dir*u*.43, y+d*(snowLine*random(.25,1.19)+.24*u));
                }
                cap.lineTo(x+span*.025,y+d*.17); cap.closePath();
                paint(alpha(dir>0?mix(0xffffff,warm,.53):mix(haze,0xd6f1ff,.62),dir>0?220:165),cap);
            }
        }
        g.setClip(old);
    }
    private void mountains() {
        double at = random(.16,.39);
        for (int i=0; i<8; i++) summit(w*(i/7.+random(-.06,.08)),random(358,477),
                random(.17,.30)*w,mix(mix(glow,haze,.54),mid,.26),false);
        if (!forest || a.has("mountain","mountains","alpine")) {
            summit(at*w+s*.19,random(292,388),s*.61,mix(mid,haze,.19),true);
            summit(w*1.025, random(291,371), .61*s,mid,true);
            summit(at*w, random(215,324),s*.61,mid,true);
        }
        for (int i=0; i<4; i++) {
            int shade = mix(mix(mid,haze,.2),dark,.18+.19*i);
            double y = 493 + i*47, phase = random(0,2*PI);
            Path2D.Double hill = new Path2D.Double();
            hill.moveTo(0,horizon+7);
            for (int k=0; k<=160; k++) {
                double u=k/160., x=w*u;
                double edge = pow(abs(u-.57)*1.8,1.5);
                double yy = min(horizon-2,y + 42*sin(u*5.7+phase) + 14*sin(u*13.2+phase) - edge*53);
                hill.lineTo(x,yy);
                double size = random(5,14)*(1+i*.34)*(forest ? 2.8 : 1);
                pine(x,yy+2,size,shade,5);
            }
            hill.lineTo(w,horizon+7); hill.closePath();
            paint(gradient(y-60,horizon,shade,mix(shade,glow,i<3?.23:.04)), hill);
        }
        if (a.has("cabin","house","lodge","cottage") || forest) cabin(w*.62,horizon-7, s*.112);
        birds(.72*w,417,8);
    }
    private void pine(double x, double y, double tall, int color, int branches) {
        double spread = tall * random(.115,.21);
        if (branches>8)
            paint(c(color),poly(x+tall*.014,y-tall,x-spread*.5,y-tall*.16,x+spread*.5,y-tall*.16));
        Path2D.Double p = new Path2D.Double();
        for (int side : new int[]{-1,1}) {
            double center = x + tall*.014;
            p.moveTo(center, y-tall);
            for (int i=1; i<=branches; i++) {
                double u=i/(double)branches, wing=side*spread*pow(u,.76)*random(.58,1.11);
                double j=y-tall+u*tall*.88;
                if (branches>10) {
                    p.lineTo(x+wing*.72,j-tall*.041);
                    p.lineTo(x+wing*.68,j-tall*.066);
                    p.lineTo(x+wing*.95,j-tall*.023);
                }
                p.lineTo(x+wing,j);
                p.lineTo(x+wing*.25,j-tall*.046);
            }
            p.lineTo(x+side*tall*.019,y);
            p.lineTo(x,y);
            p.closePath();
        }
        paint(c(color),p);
    }
    private void cabin(double x, double y, double size) {
        double r=size;
        glow(x,y-.2*r,r*1.1,0xff9a32,110);
        rect(c(dark),x-r*.47,y-r*.42,r*.94,r*.43);
        paint(c(dark),poly(x-.58*r,y-.38*r,x-.27*r,y-.74*r,x+.26*r,y-.74*r,x+.58*r,y-.38*r));
        paint(c(mix(mid,glow,.39)),poly(x-.26*r,y-.74*r,x+.26*r,y-.74*r,x+.58*r,y-.38*r,x+.02*r,y-.38*r));
        rect(c(dark),x+.18*r,y-.83*r,.09*r,.21*r);
        for(int j=0;j<3;j++) {
            double xx=x+r*(j*.295-.37);
            rect(c(0xffb244),xx,y-.3*r,.125*r,.165*r);
            line(c(dark),1,xx+.062*r,y-.3*r,xx+.062*r,y-.135*r);
            glow(xx+.065*r,y-.2*r,r*.26,0xffb33d,116);
        }
    }
    private void shoreline() {
        for (int side : new int[]{-1,1}) {
            int tone=mix(dark,0x000514,.41);
            double length=w*(side<0?.48:.36), base=side<0?820:792;
            Path2D bank=new Path2D.Double();
            double x = side<0?0:w;
            bank.moveTo(x,970);
            for (int k=0;k<=57;k++) {
                double u=k/57., xx=x-side*length*u, yy=base+(975-base)*u*u+random(-5,6);
                bank.lineTo(xx, yy);
                if (k%4==0 && k<39) pine(xx, yy+8, random(41,140)*(1-u),tone,9);
            }
            paint(c(tone),bank);
            int n=forest?12:5;
            for (int k=0;k<n;k++) {
                double u=(k+dice.nextDouble())/n;
                double size=(forest?680:450)*(1-.82*u)*random(.48,1.03);
                pine(x-side*length*.68*u,base+32+90*u,size,tone,17);
            }
        }
        if (a.has("boat","canoe","sailboat")) boat(w*.65,793,.093*s);
    }

    private void buildings() {
        for (int layer=0;layer<4;layer++) {
            double x=-12;
            while (x<w) {
                double k=random(28,90)*(1+.13*layer)*min(1,w/850);
                double tall=random(99,305)*(1-layer*.126);
                if (dice.nextInt(7)==0) tall*=1.4;
                int color=mix(mix(mid,haze,.5),dark,layer*.25+.19);
                tower(x,horizon-tall,k,color,layer>0 && dice.nextBoolean());
                x+=k*random(.80,1.09);
            }
        }
        tower(w*.18,157,s*.109,mix(dark,mid,.18),true);
        tower(w*.305,263,s*.086,dark,true);
        tower(w*.84,241,s*.094,mix(dark,mid,.14),true);
        rect(c(dark),0,horizon-28,w,30);
        for(int i=0;i<w;i+=10) {
            int tone=dice.nextBoolean()?0xff9258:0x9dfdff;
            circle(c(tone),i,horizon-14,1.6);
            glow(i,horizon-14,10,tone,78);
        }
    }
    private void tower(double x, double y, double k, int col, boolean lights) {
        double hh=horizon-y;
        rect(gradient(y,horizon,col,mix(col,sky,.18)), x,y,k,hh);
        rect(alpha(haze,84), x+k*.66,y,k*.34,hh);
        int light=dice.nextBoolean()?warm:0x7efaff;
        if (lights) {
            rect(c(col),x+k*.12,y-9,k*.64,10);
            line(c(col),1.6,x+k*.43,y-9,x+k*.43,y-44);
            circle(c(0xff746d),x+k*.43,y-45,1.8);
            glow(x+k*.43,y-45,8,0xff6666,118);
            line(alpha(light,173),1.7,x+1,y+1,x+1,y+hh*.75);
            if (k>55) line(alpha(glow,220),2.5,x+k*.65,y,x+k*.65,y+hh);
        }
        int cols=max(1,(int)(k/9));
        for(int j=0; j<cols; j++) {
            for(double yy=y+9; yy<horizon-2; yy+=10) {
                if (dice.nextDouble() < (lights?.37:.16))
                    rect(alpha(dice.nextBoolean()?light:glow,(int)random(50,214)),x+3+j*k/cols,yy,k/cols*.50,3.2);
            }
        }
    }
    private void birds(double x, double y, int count) {
        for (int i=0;i<count;i++) {
            double xx=x+random(-.135,.135)*s, yy=y+random(-57,60), d=random(4,12)*s/960;
            Path2D.Double shape=new Path2D.Double();
            shape.moveTo(xx-d,yy-d*.5);
            shape.quadTo(xx-d*.45,yy-d*.65,xx,yy);
            shape.quadTo(xx+d*.38,yy-d*.87,xx+d,yy-d*.83);
            g.setColor(alpha(dark,203)); g.setStroke(new BasicStroke((float)(d*.16))); g.draw(shape);
        }
    }
    private void coast() {
        for (int side : new int[]{-1,1}) {
            double x=side==-1 ? 0:w;
            for (int i=0;i<3;i++) {
                double y=horizon-random(61,163)+i*4, length=w*(.35-i*.07);
                Path2D p=new Path2D.Double();
                p.moveTo(x,horizon+5); p.lineTo(x,y);
                peak(p,x,y,x-side*length,horizon,6,34);
                paint(c(mix(mix(mid,glow,.44),mid,.4*i)),p);
            }
        }
        birds(w*.51,random(206,369),10);
    }

    /** The reflection samples the actual landscape above the waterline, then breaks it into wavelets. */
    private void reflect() {
        int[] px=pixels(frame);
        int boundary=(int)round(horizon*scale);
        double len=a.height-boundary;
        for (int y=boundary; y<a.height && boundary>0; y++) {
            double u=(y-boundary)/len;
            double offset=sin(y*2.45 + 18*u)*u*9 + (dice.nextDouble()-.5)*(5+u*30);
            int row=max(0,min(boundary-1,boundary-1-(int)((y-boundary)*.86 + random(-1,1)*(1+u*5))));
            int pool=mix(water,dark,pow(u,1.32)*.93);
            double weight=.29+.54*u;
            for(int x=0; x<a.width; x++) {
                int src=max(0,min(a.width-1,x+(int)(offset+3.1*sin(.09*x+32*u))));
                px[y*a.width+x]=mix(px[row*a.width+src],pool,weight);
            }
        }
        double shineWidth=radius*(city?1.45:1.0);
        for(int i=0; i<(int)(w*1.58); i++) {
            double x=random(0,w), y=random(horizon,960), t=(y-horizon)/(960-horizon);
            double length=random(1,29)*(t+.2);
            int col=dice.nextBoolean()?glow:haze;
            line(alpha(col,(int)random(11,73)),random(.5,1.85),x,y,x+length,y);
        }
        for (int i=0;i<460;i++) {
            double y=random(horizon,960), t=(y-horizon)/(960-horizon);
            double x=sunX + dice.nextGaussian()*shineWidth*(.22+.52*t);
            double d=random(1,18)*(.4+t);
            line(alpha(dice.nextBoolean()?warm:glow,(int)(random(48,172)*(1-.72*t))),random(.4,2.2),x-d,y,x+d,y);
        }
    }
    private void boat(double x, double y, double len) {
        int ink=mix(dark,0x00000a,.35);
        paint(c(ink),poly(x-len*.5,y-10,x+len*.5,y-10,x+len*.34,y,x-len*.37,y));
        line(c(ink),1.5,x,y-7,x,y-len*.96);
        paint(c(mix(warm,0xffffff,.6)),poly(x-3,y-len*.9,x-3,y-15,x-len*.44,y-15));
        paint(c(mix(warm,glow,.31)),poly(x+3,y-len*.81,x+3,y-15,x+len*.37,y-15));
        for (int i=0;i<17;i++) {
            double xx=x+random(-.38,.28)*len, yy=y+i*2;
            line(alpha(ink,118-i*6),1.6,xx,yy,xx+random(4,17),yy);
        }
    }
    private void atSea() {
        if (whale) {
            // A breaching whale. Keep the lower body beneath the original water
            // surface and break the contact line with spray and short ripples.
            int[] sea = pixels(frame).clone();
            new StudioArtSpace(this).whale(w*.515,619,min(w*.835,1160),.27);
            int[] out = pixels(frame);
            double y0 = 692;
            for (int i=0; i<a.width; i++) {
                int y = (int)((y0+2*sin(i*.34)+4*sin(i*.12))*scale);
                for (int j=y; j<a.height; j++) {
                    int at = j*a.width+i;
                    out[at] = mix(out[at],sea[at],.74+(j-y)/max(1.,scale*147.));
                }
            }
            for(int i=0; i<730; i++) {
                double x = w*random(.352,.902), r = max(.1, 1-abs(x/w-.63)*3.34);
                double y = y0 + dice.nextGaussian()*21*r;
                double size = random(.7,4)*r;
                if (i%5==0) line(alpha(0xd2fdff,154),.9,x,y,x+size*13,y);
                else circle(alpha(0xdaffff,(int)random(43,177)),x,y,size);
            }
            return;
        }
        if (!a.has("empty","no boats","no boat")) boat(.64*w,689,s*.115);
        double x=.207*w, y=518;
        int ink=mix(dark,0x071023,.26);
        paint(c(mix(dark,mid,.39)),poly(0,481,x-30,y-13,x+95,y+4,x+116,571,x+149,599,0,658));
        paint(c(ink),poly(0,499,x+66,y+1,x+40,y+63,x+95,604,0,675));
        double d=.168*s;
        paint(c(warm),poly(x-.22*d,y,x-.127*d,y-d,x+.12*d,y-d,x+d*.22,y));
        paint(c(ink),poly(x-.05*d,y,x-.02*d,y-d,x+.12*d,y-d,x+d*.22,y));
        rect(c(ink),x-.185*d,y-d,d*.37,.075*d);
        rect(c(ink),x-.116*d,y-1.21*d,.232*d,.21*d);
        rect(c(0xffde92),x-.08*d,y-1.169*d,.16*d,.117*d);
        paint(c(ink),poly(x-.18*d,y-1.21*d,x,y-1.36*d,x+.18*d,y-1.21*d));
        glow(x,y-1.1*d,d*.62,warm,148);
        for (int i=0;i<2;i++) {
            double base=803+107*i;
            Path2D.Double front=new Path2D.Double();
            front.moveTo(0,970);
            peak(front,0,base,w*.35,970,5,34);
            paint(c(i==0?dark:ink),front);
        }
    }
}
