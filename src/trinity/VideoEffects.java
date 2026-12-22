package trinity;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import static java.lang.Math.*;
import static trinity.Video.*;

/** Trinity 0.2's three-anchor color treatments, exposure control and stereo instrumental score. */
final class VideoEffects {
    final String name, filter;

    private static boolean has(String text,String words) {
        return Pattern.compile("(?i)\\b(?:"+words+")\\b").matcher(text).find();
    }

    VideoEffects(String prompt,double amount) {
        int[] low,mid,high;
        double saturation;
        if (amount<=0 || has(prompt,"natural|unchanged|original|neutral|no filter")) {
            name="Natural"; filter=""; return;
        } else if (has(prompt,"noir|gr[ae]yscale|monochrome|black and white|black & white")) {
            name="Noir"; saturation=0; low=rgb(0,0,0); mid=rgb(113,113,113); high=rgb(255,255,255);
        } else if (has(prompt,"matrix|blue|cobalt|neon|cyberpunk|electric|cool")) {
            name="Matrix blue"; saturation=.38; low=rgb(0,4,17); mid=rgb(46,139,218); high=rgb(191,246,255);
        } else if (has(prompt,"amber|golden|warm|vintage|sepia|sunset")) {
            name="Amber"; saturation=.73; low=rgb(17,9,9); mid=rgb(165,130,89); high=rgb(255,247,210);
        } else if (has(prompt,"bright|vivid|vibrant|colou?rful|saturated")) {
            name="Vivid"; saturation=1.45; low=rgb(0,0,0); mid=rgb(146,146,146); high=rgb(255,255,255);
        } else {
            name="Cinema"; saturation=1.08; low=rgb(2,12,19); mid=rgb(127,122,115); high=rgb(255,245,226);
        }
        // All FFmpeg expressions below contain internal constants and normalized numbers only.
        StringBuilder graph=new StringBuilder("format=gbrp,colorchannelmixer=");
        double sat=1+amount*(saturation-1);
        double[] luma={.299,.587,.114};
        for(int c=0;c<3;c++) for(int p=0;p<3;p++) {
            if(c+p!=0) graph.append(':');
            graph.append("rgb".charAt(c)).append("rgb".charAt(p)).append('=').append(decimal((c==p?sat:0)+(1-sat)*luma[p]));
        }
        graph.append(",lutrgb=");
        for(int c=0;c<3;c++) {
            if(c>0) graph.append(':');
            String curve="if(lt(val,128),"+low[c]+"+val*"+(mid[c]-low[c])+"/128,"+mid[c]+"+(val-128)*"+(high[c]-mid[c])+"/127)";
            graph.append("rgb".charAt(c)).append("='round(val+(").append(curve).append("-val)*").append(decimal(amount)).append(")'");
        }
        filter=graph.append(',').toString();
    }
    private static int[] rgb(int r,int g,int b) { return new int[]{r,g,b}; }

    // Analyze 48 x 32 grids only. The scratch stream contains brightness corrections,
    // never source frames. The full-resolution pipeline applies them without blending subjects.
    private static final int SIZE=48*32*3;
    private static final class Fields extends BufferedOutputStream {
        final int[] clock;
        int frame,tick;
        Fields(OutputStream out,int[] clock) { super(out,65536); this.clock=clock; }
        @Override public void write(byte[] field) throws IOException {
            int until=clock==null ? tick+1 : clock[frame++]+1;
            while(tick<until) { super.write(field,0,field.length); tick++; }
        }
    }
    static boolean corrections(List<Path> clips,Path output,int frames,int[] clock,AtomicBoolean cancelled) throws Exception {
        boolean[] changed={false};
        int[] total={0};
        try(OutputStream stream=new Fields(Files.newOutputStream(output,StandardOpenOption.CREATE_NEW),clock)) {
            for (int i=0;i<clips.size();i++) {
                List<String> cmd=new ArrayList<>();
                input(cmd,clips.get(i));
                Collections.addAll(cmd,"-map","0:v:0","-vf",(i==0?"":"trim=start_frame=1,")+"scale=48:32:flags=area,format=rgb24",
                        "-fps_mode","passthrough","-threads:v","1","-f","rawvideo","pipe:1");
                execute(false,cmd,cancelled,1800,in -> {
                    DataInputStream data=new DataInputStream(in);
                    byte[][] samples=new byte[3][SIZE];
                    byte[] delta=new byte[SIZE];
                    Arrays.fill(delta,(byte)128);
                    int count=0;
                    for (int first;(first=data.read())>=0;) {
                        check(cancelled);
                        if (++total[0]>frames) throw new Problem(415,"Unexpected video frame count.");
                        samples[2][0]=(byte)first;
                        data.readFully(samples[2],1,SIZE-1);
                        if (++count>=3) {
                            boolean different=correction(samples,delta);
                            changed[0] |= different;
                            if (count==3) inverse(stream,delta);
                            stream.write(delta);
                        }
                        byte[] reuse=samples[0]; samples[0]=samples[1]; samples[1]=samples[2]; samples[2]=reuse;
                    }
                    if (count<3) for(int n=0;n<count;n++) stream.write(delta);
                    else inverse(stream,delta);
                });
            }
            if (total[0]!=frames) throw new Problem(415,"A video frame could not be read.");
        }
        return changed[0];
    }

    private static void inverse(OutputStream out,byte[] field) throws IOException {
        byte[] edge=new byte[field.length];
        for(int i=0;i<field.length;i++) edge[i]=(byte)(-field[i]);
        out.write(edge);
    }
    private static double reverse(double left,double right) {
        return left*right>0 ? .5*copySign(min(abs(left),abs(right)),left) : 0;
    }
    static boolean correction(byte[][] frames,byte[] dest) {
        double[] left=new double[3],right=new double[3];
        byte[] a=frames[0],b=frames[1],c=frames[2];
        for(int i=0;i<SIZE;i++) {
            left[i%3]+=(a[i]&255)-(b[i]&255);
            right[i%3]+=(c[i]&255)-(b[i]&255);
        }
        for(int i=0;i<3;i++) { left[i]/=SIZE/3; right[i]/=SIZE/3; }
        double d1=0,d2=0;
        boolean changed=false;
        for(int i=0;i<SIZE;i+=3) {
            boolean steady=true;
            for(int k=0;k<3;k++) {
                int j=i+k;
                if (abs((a[j]&255)-(c[j]&255)-left[k]+right[k])>=12) steady=false;
            }
            for(int k=0;k<3;k++) {
                int j=i+k;
                double before=(a[j]&255)-(b[j]&255)-left[k], after=(c[j]&255)-(b[j]&255)-right[k];
                d1+=abs(before); d2+=abs(after);
                double shift=reverse(left[k],right[k]);
                if (steady && max(abs(before),abs(after))<26) shift+=max(-8,min(8,reverse(before,after)));
                int value=(int)max(-127,min(127,rint(shift)));
                changed|=value!=0;
                dest[j]=(byte)(value+128);
            }
        }
        if (max(d1,d2)>18*SIZE) { Arrays.fill(dest,(byte)128); return false; }
        return changed;
    }

    private static final int[][] CHORDS={{38,57,60,64,65},{34,53,57,60,62},{41,57,60,65,67},{36,55,59,62,64}};
    private static final int[] VOICES={2,4,3,1};
    private static final double[] ANGLE=new double[100];
    static { for(int i=0;i<ANGLE.length;i++) ANGLE[i]=2*PI*440*pow(2,(i-69)/12.0); }

    /** Absolute sample time, overlapping three-second chords, detuned pads and struck notes. */
    static void score(Path output,double duration,AtomicBoolean cancelled) throws IOException {
        int length=(int)round(duration*48000);
        try (OutputStream out=new BufferedOutputStream(Files.newOutputStream(output,StandardOpenOption.CREATE_NEW),65536)) {
            for(int i=0;i<length;i++) {
                if ((i&2047)==0) check(cancelled);
                double t=i/48000.0,l=0,r=0;
                int bar=i/144000;
                for(int j=bar-1;j<=bar;j++) {
                    double age=t-3*j;
                    if (age>=3.8) continue;
                    int[] chord=CHORDS[j&3];
                    double env=sin(.5*PI*min(1,min(age,3.8-age)/.8));
                    env*=env;
                    double common=.10*sin(ANGLE[chord[0]]*t)*env;
                    for(int n=0;n<4;n++) {
                        double phase=ANGLE[chord[n+1]]*t;
                        l+=.032*sin(phase*.999)*env;
                        r+=.032*sin(phase*1.001)*env;
                        double bell=age-.75*n;
                        if (bell>0) common+=.064*sin(ANGLE[chord[VOICES[n]]+12]*t)*(1-exp(-bell*80))*exp(-bell*3.5);
                    }
                    l+=common; r+=common;
                }
                double gain=32767*min(1,min(t/.12,(duration-t)/.22));
                int left=(int)round(l*gain),right=(int)round(r*gain);
                out.write(left);out.write(left>>8);out.write(right);out.write(right>>8);
            }
        }
    }
}
