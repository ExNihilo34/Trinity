package trinity;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Random;

/**
 * Unpaired color grading from examples. Learns a smooth RGB response to
 * brightness and how much color variation to retain in each tonal region.
 * Only the fitted coefficients are saved. No pixels or file names are kept.
 */
final class AppearanceModel {
    private static final String FORMAT="trinity-color-1";
    private static final int KNOTS=17, GRID=128;
    private final double[][] curve;

    private AppearanceModel(double[][] curve){this.curve=curve;}

    private static int luma(int rgb){
        return (54*(rgb>>16&255)+183*(rgb>>8&255)+19*(rgb&255)+128)>>8;
    }

    static AppearanceModel fit(List<BufferedImage> examples){
        if(examples==null || examples.isEmpty())
            throw new IllegalArgumentException("Choose at least one example picture.");
        // Per brightness bin: weight, RGB sums, squared chroma magnitude.
        double[][] hist=new double[256][5];
        for(BufferedImage image:examples){
            if(image==null)throw new IllegalArgumentException("An example picture could not be read.");
            int w=image.getWidth(),h=image.getHeight(),nx=Math.min(w,GRID),ny=Math.min(h,GRID);
            double[][] sample=new double[256][5];
            double total=0;
            // Reproducible stratified sampling avoids a fixed grid selecting
            // just one color in striped fabrics or other periodic patterns.
            Random jitter=new Random(314159);
            for(int j=0;j<ny;j++){
                for(int i=0;i<nx;i++){
                    int x=nx==w?i:Math.min(w-1,(int)((i+jitter.nextDouble())*w/nx));
                    int y=ny==h?j:Math.min(h-1,(int)((j+jitter.nextDouble())*h/ny));
                    int rgb=image.getRGB(x,y);
                    double weight=rgb>>>24;
                    if(weight==0)continue;
                    int v=luma(rgb),r=rgb>>16&255,g=rgb>>8&255,b=rgb&255;
                    double[] bin=sample[v];
                    bin[0]+=weight;bin[1]+=r*weight;bin[2]+=g*weight;bin[3]+=b*weight;
                    bin[4]+=weight*((r-v)*(r-v)+(g-v)*(g-v)+(b-v)*(b-v));
                    total+=weight;
                }
            }
            if(total==0)throw new TrainingImages.ExampleProblem(TrainingImages.Issue.INVISIBLE);
            // Equal influence per example, even at very different resolutions.
            for(int v=0;v<256;v++)for(int c=0;c<5;c++)hist[v][c]+=sample[v][c]/total;
        }
        // Smooth regression on reference brightness percentiles. Each bin
        // occupies an interval of ranks, so even a solid swatch is supported.
        double[][] curve=new double[KNOTS][4];
        for(int k=0;k<KNOTS;k++){
            double x=k/(KNOTS-1.0),rank=0,mass=0,brightness=0,energy=0;
            double[] node=curve[k];
            for(int v=0;v<256;v++){
                double[] bin=hist[v];
                if(bin[0]==0)continue;
                double next=rank+bin[0]/examples.size();
                // Integrate a Gaussian kernel over this rank interval using
                // its midpoint for narrow bins and subintervals for broad bins.
                int n=Math.max(1,(int)Math.ceil((next-rank)*128));
                double kernel=0;
                for(int i=0;i<n;i++){
                    double d=(rank+(i+.5)*(next-rank)/n-x)/.065;
                    kernel+=Math.exp(-.5*d*d);
                }
                kernel/=n;
                mass+=kernel*bin[0];brightness+=kernel*bin[0]*v;energy+=kernel*bin[4];
                for(int c=0;c<3;c++)node[c]+=kernel*bin[c+1];
                rank=next;
            }
            brightness/=mass;
            double variance=energy/mass;
            for(int c=0;c<3;c++){
                node[c]=Math.max(0,Math.min(255,node[c]/mass));
                double chroma=node[c]-brightness;
                variance-=chroma*chroma;
            }
            // Preserve color differences in colorful sets and remove them
            // for monochrome references. Ignore floating point noise.
            node[3]=variance<1e-7?0:Math.min(.9,Math.sqrt(variance/3)/52);
        }
        return new AppearanceModel(curve);
    }

    /** Strength is a fraction. Always returns a separate image. */
    BufferedImage transform(BufferedImage source,double strength){
        if(source==null || !(strength>=0 && strength<=1))
            throw new IllegalArgumentException("Provide a picture and a strength between 0 and 1.");
        int w=source.getWidth(),h=source.getHeight();
        BufferedImage out=new BufferedImage(w,h,source.getColorModel().hasAlpha()?
                BufferedImage.TYPE_INT_ARGB:BufferedImage.TYPE_INT_RGB);
        // Compile the learned curve once per render. A fixed mapping avoids
        // adjusting exposure independently for every frame in a sequence.
        double[][] lookup=new double[256][4];
        for(int v=0;v<256;v++){
            double t=v*(KNOTS-1)/255.0;
            int i=Math.min(KNOTS-2,(int)t);
            double f=t-i;
            double[] a=lookup[v];
            for(int c=0;c<4;c++)a[c]=curve[i][c]*(1-f)+curve[i+1][c]*f;
            // Retain fine luminance detail, including when the learned
            // palette is a single color or has a narrow dynamic range.
            double offset=.48*(v-(54*a[0]+183*a[1]+19*a[2])/256);
            for(int c=0;c<3;c++)a[c]+=offset-a[3]*v;
        }
        int[] row=new int[w];
        for(int y=0;y<h;y++){
            source.getRGB(0,y,w,1,row,0,w);
            if(strength>0)for(int x=0;x<w;x++){
                int rgb=row[x];
                if((rgb>>>24)==0)continue;
                double[] a=lookup[luma(rgb)];
                row[x]=(rgb&0xff000000) | channel(rgb>>16&255,a[0],a[3],strength)<<16
                        | channel(rgb>>8&255,a[1],a[3],strength)<<8 | channel(rgb&255,a[2],a[3],strength);
            }
            out.setRGB(0,y,w,1,row,0,w);
        }
        return out;
    }

    private static int channel(int value,double offset,double slope,double strength){
        double learned=Math.max(0,Math.min(255,offset+slope*value));
        return (int)(value+(learned-value)*strength+.5);
    }

    JsonObject toJson(){
        JsonObject model=new JsonObject();
        model.addProperty("format",FORMAT);
        JsonArray values=new JsonArray();
        for(double[] node:curve)for(double v:node)values.add(v);
        model.add("curve",values);
        return model;
    }

    static AppearanceModel fromJson(JsonObject model){
        if(model==null || model.entrySet().size()!=2 || !model.has("format") ||
                !model.get("format").isJsonPrimitive() || !FORMAT.equals(model.get("format").getAsString()) ||
                !model.has("curve") || !model.get("curve").isJsonArray())
            throw new IllegalArgumentException("Unrecognized appearance model.");
        JsonArray values=model.getAsJsonArray("curve");
        if(values.size()!=KNOTS*4)throw new IllegalArgumentException("Incomplete appearance model.");
        double[][] curve=new double[KNOTS][4];
        for(int i=0;i<values.size();i++){
            JsonElement item=values.get(i);
            double v=item.isJsonPrimitive() && item.getAsJsonPrimitive().isNumber()?item.getAsDouble():Double.NaN;
            if(!(v>=0 && v<=(i%4==3?.9:255)))
                throw new IllegalArgumentException("Invalid color coefficient.");
            curve[i/4][i%4]=v;
        }
        return new AppearanceModel(curve);
    }
}
