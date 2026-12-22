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

    private static final int RATE=48000, BAR=3*RATE, TAIL=RATE*4/5, BLOCK=2048;

    // These two shapes repeat for every chord. Initialize them only if a score is requested.
    private static final class Envelope {
        static final double[] pad=new double[BAR+TAIL+1], bell=new double[BAR+TAIL+1];
        static {
            for(int i=0;i<pad.length;i++){
                double t=i/(double)RATE;
                double swell=sin(.5*PI*min(1,min(t,3.8-t)/.8));
                pad[i]=swell*swell;
                bell[i]=(1-exp(-t*80))*exp(-t*3.5);
            }
        }
    }

    // sin(x + d) = 2 cos(d) sin(x) - sin(x - d). Anchor each block to the
    // absolute sample time to keep the phase continuous without accumulating drift.
    private static void addVoice(double[] mix,int start,int count,double angle,double volume,
                                 double[] shape,int age) {
        int i=max(0,-age);
        if(i>=count)return;
        double step=angle/RATE, phase=angle*((start+i)/(double)RATE);
        double coefficient=2*cos(step), previous=sin(phase-step), current=sin(phase);
        for(;i<count;i++){
            mix[i]+=volume*current*shape[age+i];
            double next=coefficient*current-previous;
            previous=current;
            current=next;
        }
    }

    /** Overlapping three-second chords, detuned stereo pads and struck notes. */
    static void score(Path output,double duration,AtomicBoolean cancelled) throws IOException {
        check(cancelled);
        int length=(int)round(duration*RATE);
        byte[] stereo=new byte[BLOCK*4];
        double[] left=new double[BLOCK],right=new double[BLOCK],center=new double[BLOCK];
        try (OutputStream out=new BufferedOutputStream(Files.newOutputStream(output,StandardOpenOption.CREATE_NEW),65536)) {
            for(int start=0;start<length;) {
                check(cancelled);
                int bar=start/BAR;
                int count=min(BLOCK,min(length-start,(bar+1)*BAR-start));
                Arrays.fill(left,0,count,0);
                Arrays.fill(right,0,count,0);
                Arrays.fill(center,0,count,0);
                for(int j=bar-1;j<=bar;j++) {
                    int age=start-j*BAR;
                    int active=min(count,BAR+TAIL-age);
                    // At the exact release sample, match the old score's floating-point
                    // age < 3.8 comparison. Long clips can otherwise lose a bell sample.
                    if(active>=0 && active<count && (start+active)/(double)RATE-3*j<3.8)active++;
                    if(active<=0)continue;
                    int[] chord=CHORDS[j&3];
                    addVoice(center,start,active,ANGLE[chord[0]],.10,Envelope.pad,age);
                    for(int n=0;n<4;n++) {
                        addVoice(left,start,active,ANGLE[chord[n+1]]*.999,.032,Envelope.pad,age);
                        addVoice(right,start,active,ANGLE[chord[n+1]]*1.001,.032,Envelope.pad,age);
                        addVoice(center,start,active,ANGLE[chord[VOICES[n]]+12],.064,Envelope.bell,age-n*(BAR/4));
                    }
                }
                for(int i=0;i<count;i++) {
                    double t=(start+i)/(double)RATE;
                    double gain=32767*min(1,min(t/.12,(duration-t)/.22));
                    int l=(int)round((left[i]+center[i])*gain);
                    int r=(int)round((right[i]+center[i])*gain);
                    stereo[4*i]=(byte)l; stereo[4*i+1]=(byte)(l>>8);
                    stereo[4*i+2]=(byte)r; stereo[4*i+3]=(byte)(r>>8);
                }
                out.write(stereo,0,count*4);
                start+=count;
            }
        }
    }
}
