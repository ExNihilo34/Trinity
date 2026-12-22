package trinity;

import com.google.gson.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Base64;
import java.util.List;
import java.util.Random;
import java.util.SplittableRandom;

/**
 * An aligned, low-rank subject prototype for image-to-image conditioning.
 * Intended for multiple examples in a similar pose, framing and background.
 * Learns coarse spatial appearance and correlated changes, not a diffusion
 * checkpoint. It does not identify people or guarantee an exact likeness.
 *
 * PRIVATE: the mean and directions can reconstruct recognizable features,
 * including the background. Keep the complete model on the owning computer.
 * A rendered conditioning image is also private, just like an uploaded image.
 */
final class SubjectModel {
    static final int MAX_EXAMPLES=12,MAX_JSON_BYTES=232*1024;
    private static final String FORMAT="trinity-subject-1";
    private static final int SIDE=120,MIN_SIDE=30,MAX_RANK=3;
    private final int w,h;
    private final byte[] mean;          // unsigned RGB
    private final double[] position;   // x, y, fractional size offset
    private final Direction[] directions;

    private static final class Direction {
        final byte[] delta;             // signed RGB deviation, in units of step
        final double step;
        final double[] position;
        Direction(byte[] delta,double step,double[] position){
            this.delta=delta;this.step=step;this.position=position;
        }
    }
    private SubjectModel(int w,int h,byte[] mean,double[] position,Direction[] directions){
        this.w=w;this.h=h;this.mean=mean;this.position=position;this.directions=directions;
    }
    private static double clamp(double value,double lo,double hi){return Math.max(lo,Math.min(hi,value));}
    private static int channel(double value){return (int)(clamp(value,0,255)+.5);}
    private static int index(int value,int limit){return Math.max(0,Math.min(limit-1,value));}

    /** One small RGB grid plus a registration descriptor. Do not retain the original. */
    private static final class Sample {
        final int w,h;
        final double[] rgb,shape;
        Sample(BufferedImage image,int w,int h){
            this.w=w;this.h=h;
            rgb=new double[w*h*3];
            shape=new double[w*h];
            int iw=image.getWidth(),ih=image.getHeight();
            double scale=Math.min(iw/(double)w,ih/(double)h);
            double left=(iw-w*scale)/2,top=(ih-h*scale)/2;
            // Integrate the actual overlap of each sampled pixel with its target cell.
            // A single scanline is enough, even for busy textures and fractional crops.
            // Accumulate deviations from neutral gray premultiplied by opacity, so
            // transparent RGB cannot tint the guide or affect registration.
            int[] row=new int[iw];
            double area=scale*scale;
            boolean visible=false;
            for(int y=0;y<h;y++){
                double y0=Math.max(0,top+y*scale),y1=Math.min(ih,top+(y+1)*scale);
                for(int iy=(int)y0;iy<y1;iy++){
                    image.getRGB(0,iy,iw,1,row,0,iw);
                    double dy=Math.min(iy+1,y1)-Math.max(iy,y0);
                    for(int x=0;x<w;x++){
                        double x0=Math.max(0,left+x*scale),x1=Math.min(iw,left+(x+1)*scale);
                        int offset=(y*w+x)*3;
                        for(int ix=(int)x0;ix<x1;ix++){
                            int pixel=row[ix],alpha=pixel>>>24;
                            if(alpha==0)continue;
                            visible=true;
                            double weight=(Math.min(ix+1,x1)-Math.max(ix,x0))*dy*(alpha/255.0);
                            rgb[offset]+=((pixel>>16&255)-128)*weight;
                            rgb[offset+1]+=((pixel>>8&255)-128)*weight;
                            rgb[offset+2]+=((pixel&255)-128)*weight;
                        }
                    }
                }
            }
            double[] border=new double[3];
            int count=0;
            for(int y=0;y<h;y++)for(int x=0;x<w;x++){
                int offset=(y*w+x)*3;
                boolean edge=x<2 || y<2 || x>=w-2 || y>=h-2;
                if(edge)count++;
                for(int c=0;c<3;c++){
                    rgb[offset+c]=128+rgb[offset+c]/area;
                    if(edge)border[c]+=rgb[offset+c];
                }
            }
            if(!visible)throw new TrainingImages.ExampleProblem(TrainingImages.Issue.INVISIBLE);
            // Contrast with the surrounding background provides a shape
            // descriptor insensitive to modest color or illumination changes.
            double energy=0;
            for(int p=0;p<w*h;p++){
                double score=0;
                for(int c=0;c<3;c++){
                    double v=rgb[3*p+c]-border[c]/count;
                    score+=v*v;
                }
                shape[p]=Math.sqrt(score);
                energy+=score;
            }
            double normal=Math.max(15,Math.sqrt(energy/(w*h)));
            for(int p=0;p<shape.length;p++)shape[p]=Math.min(2.5,shape[p]/normal);
        }
    }

    private static void check(BufferedImage image){
        if(image==null || image.getWidth()>16000 || image.getHeight()>16000 ||
                (long)image.getWidth()*image.getHeight()>25_000_000)
            throw new IllegalArgumentException("Use readable example pictures up to 25 megapixels.");
    }
    static SubjectModel fit(List<BufferedImage> images){
        if(images==null || images.size()<2 || images.size()>MAX_EXAMPLES)
            throw new IllegalArgumentException("Choose 2 to 12 pictures of the same subject.");
        int w=0,h=0,n=images.size();
        Sample[] samples=new Sample[n];
        for(int i=0;i<n;i++){
            BufferedImage image=images.get(i);
            check(image);
            if(i==0){
                double ratio=image.getWidth()/(double)image.getHeight();
                w=ratio>=1?SIDE:Math.max(MIN_SIDE,(int)Math.round(SIDE*ratio));
                h=ratio<=1?SIDE:Math.max(MIN_SIDE,(int)Math.round(SIDE/ratio));
            }
            samples[i]=new Sample(image,w,h);
        }
        // Register against the observed picture closest to the average
        // descriptor. This avoids anchoring every example to an outlier.
        double[] avg=new double[w*h];
        for(Sample s:samples)for(int j=0;j<avg.length;j++)avg[j]+=s.shape[j]/n;
        double best=Double.POSITIVE_INFINITY;
        Sample anchor=null;
        for(Sample s:samples){
            double error=0;
            for(int j=0;j<avg.length;j++){
                double d=s.shape[j]-avg[j];
                error+=d*d;
            }
            if(error<best){best=error;anchor=s;}
        }
        double[][] rows=new double[n][];
        for(int i=0;i<n;i++){
            Sample s=samples[i];
            double[] pose=s==anchor?new double[3]:align(anchor,s);
            rows[i]=warp(s,pose);
        }
        return decompose(w,h,rows);
    }

    private static double sample(double[] data,int w,int h,int stride,int channel,double x,double y){
        x=clamp(x,0,w-1);y=clamp(y,0,h-1);
        int x0=(int)x,y0=(int)y;
        double fx=x-x0,fy=y-y0;
        int a=(y0*w+x0)*stride+channel;
        int b=x0+1==w?a:a+stride;
        int down=y0+1==h?0:w*stride;
        double v=data[a]+fx*(data[b]-data[a]);
        return v+fy*(data[a+down]+fx*(data[b+down]-data[a+down])-v);
    }
    private static double loss(Sample a,Sample b,double dx,double dy,double scale,int step,double best){
        double cx=(a.w-1)*.5,cy=(a.h-1)*.5;
        double sum=0;
        int nx=1+(a.w-1-step/2)/step,ny=1+(a.h-1-step/2)/step;
        int count=nx*ny;
        // Every remaining squared residual and motion penalty is nonnegative.
        // Stop once even a perfect remainder could not beat the current pose.
        double budget=best*count;
        for(int y=step/2;y<a.h;y+=step){
            double sy=y+dy+(y-cy)*scale;
            for(int x=step/2;x<a.w;x+=step){
                double sx=x+dx+(x-cx)*scale;
                double d=a.shape[y*a.w+x]-sample(b.shape,a.w,a.h,1,0,sx,sy);
                sum+=Math.min(1,d*d);
            }
            if(sum>budget)return Double.POSITIVE_INFINITY;
        }
        // Prefer a small adjustment when there is little visual evidence.
        return sum/count+.000018*(dx*dx+dy*dy)+.1*scale*scale;
    }
    private static double[] align(Sample target,Sample moving){
        double dx=0,dy=0,scale=0;
        // Bounded coarse-to-fine translation and isotropic scale search.
        // No nonrigid deformation of the subject is attempted.
        for(int pass=0;pass<3;pass++){
            int step=pass==0?4:pass==1?2:1;
            double shift=pass==0?3:pass==1?1:1.0/3;
            double factor=pass==0?.06:pass==1?.025:.01;
            int radius=pass==0?6:2;
            double best=Double.POSITIVE_INFINITY,ox=dx,oy=dy,os=scale;
            for(int iz=-2;iz<=2;iz++)for(int iy=-radius;iy<=radius;iy++)for(int ix=-radius;ix<=radius;ix++){
                double sx=ox+ix*shift,sy=oy+iy*shift,z=os+iz*factor;
                if(Math.abs(sx)>.16*target.w || Math.abs(sy)>.16*target.h || Math.abs(z)>.16)continue;
                double error=loss(target,moving,sx,sy,z,step,best);
                if(error<best){best=error;dx=sx;dy=sy;scale=z;}
            }
        }
        return new double[]{dx,dy,scale};
    }

    // Include framing in the same covariance model as the registered pixels.
    // A small movement can then vary together with the learned color or shape.
    private static double poseWeight(int pixels,int axis){
        return Math.sqrt(pixels)*1.5*(axis==2?SIDE*.5:1);
    }
    private static double[] warp(Sample s,double[] pose){
        int size=s.rgb.length;
        double[] row=new double[size+3];
        for(int y=0;y<s.h;y++)for(int x=0;x<s.w;x++){
            double sx=x+pose[0]+(x-(s.w-1)*.5)*pose[2];
            double sy=y+pose[1]+(y-(s.h-1)*.5)*pose[2];
            for(int c=0;c<3;c++)row[(y*s.w+x)*3+c]=sample(s.rgb,s.w,s.h,3,c,sx,sy);
        }
        for(int k=0;k<3;k++)row[size+k]=pose[k]*poseWeight(size,k);
        return row;
    }
    private static double[] position(double[] row,int size){
        double[] result=new double[3];
        for(int k=0;k<3;k++)result[k]=row[size+k]/poseWeight(size,k);
        return result;
    }

    /** PCA via the small sample Gram matrix, at most 12 by 12. */
    private static SubjectModel decompose(int w,int h,double[][] rows){
        int n=rows.length,size=w*h*3;
        double[] center=new double[size+3];
        for(double[] row:rows)for(int k=0;k<row.length;k++)center[k]+=row[k]/n;
        byte[] mean=new byte[size];
        for(int k=0;k<size;k++)mean[k]=(byte)channel(center[k]);
        for(double[] row:rows)for(int k=0;k<row.length;k++)row[k]-=center[k];
        double[][] gram=new double[n][n];
        for(int i=0;i<n;i++)for(int j=0;j<=i;j++){
            double dot=0;
            for(int k=0;k<center.length;k++)dot+=rows[i][k]*rows[j][k];
            gram[i][j]=gram[j][i]=dot;
        }
        double[][] eigen=diagonalize(gram);
        Direction[] modes=new Direction[Math.min(n-1,MAX_RANK)];
        int rank=0;
        while(rank<modes.length){
            int best=0;
            for(int i=1;i<n;i++)if(gram[i][i]>gram[best][best])best=i;
            if(gram[best][best]<size*.05*(n-1))break;
            gram[best][best]=-1;
            // A unit latent coefficient gives one sample standard deviation.
            double[] axis=new double[size+3];
            for(int i=0;i<n;i++){
                double factor=eigen[i][best]/Math.sqrt(n-1);
                for(int k=0;k<axis.length;k++)axis[k]+=factor*rows[i][k];
            }
            double peak=.01;
            for(int k=0;k<size;k++)peak=Math.max(peak,Math.abs(axis[k]));
            double unit=peak/127;
            byte[] delta=new byte[size];
            for(int k=0;k<size;k++)delta[k]=(byte)Math.round(axis[k]/unit);
            modes[rank++]=new Direction(delta,unit,position(axis,size));
        }
        if(rank==0)throw new TrainingImages.ExampleProblem(TrainingImages.Issue.IDENTICAL);
        return new SubjectModel(w,h,mean,position(center,size),java.util.Arrays.copyOf(modes,rank));
    }

    // Jacobi rotations. Columns of v contain the orthonormal eigenvectors.
    private static double[][] diagonalize(double[][] a){
        int n=a.length;
        double[][] v=new double[n][n];
        for(int i=0;i<n;i++)v[i][i]=1;
        for(int iteration=0;iteration<n*n*30;iteration++){
            int p=0,q=1;
            double largest=0;
            for(int i=0;i<n;i++)for(int j=i+1;j<n;j++)if(Math.abs(a[i][j])>largest){
                largest=Math.abs(a[i][j]);p=i;q=j;
            }
            if(largest<1e-7)break;
            double angle=.5*Math.atan2(2*a[p][q],a[q][q]-a[p][p]);
            double c=Math.cos(angle),s=Math.sin(angle),pp=a[p][p],qq=a[q][q],pq=a[p][q];
            for(int i=0;i<n;i++){
                if(i!=p && i!=q){
                    double x=a[i][p],y=a[i][q];
                    a[i][p]=a[p][i]=c*x-s*y;
                    a[i][q]=a[q][i]=s*x+c*y;
                }
                double x=v[i][p],y=v[i][q];
                v[i][p]=c*x-s*y;v[i][q]=s*x+c*y;
            }
            a[p][p]=c*c*pp-2*c*s*pq+s*s*qq;
            a[q][q]=s*s*pp+2*c*s*pq+c*c*qq;
            a[p][q]=a[q][p]=0;
        }
        return v;
    }

    // Separable cubic resampling keeps narrow learned details visible when a
    // 120-pixel guide is expanded. Avoid creating a second full-sized image.
    private static double cubic(double a,double b,double c,double d,double t){
        return b+.5*t*((c-a)+t*((2*a-5*b+4*c-d)+t*(3*(b-c)+d-a)));
    }

    /** Deterministic local guide. Keep the example aspect ratio for best framing. */
    BufferedImage generate(int width,int height,long seed){
        if(width<1 || height<1 || width>1536 || height>1536)
            throw new IllegalArgumentException("Use a positive image size up to 1536 pixels per side.");
        // Mix the whole seed before drawing Gaussian coordinates so that
        // consecutive seed numbers also produce distinct first coordinates.
        Random random=new Random(new SplittableRandom(seed).nextLong());
        double[] latent=new double[directions.length];
        double norm=0;
        for(int i=0;i<latent.length;i++){
            latent[i]=random.nextGaussian()*.55;
            norm+=latent[i]*latent[i];
        }
        // Limit extrapolation smoothly. A hard cutoff would collapse many
        // different seeds onto one of two pictures in a rank-one model.
        double radius=latent.length==1?.7:1;
        double attenuation=1/Math.sqrt(1+norm/(radius*radius));
        double[] pose=position.clone(),pixels=new double[mean.length];
        for(int j=0;j<mean.length;j++)pixels[j]=mean[j]&255;
        for(int i=0;i<latent.length;i++){
            Direction mode=directions[i];
            double z=latent[i]*attenuation;
            for(int j=0;j<3;j++)pose[j]+=z*mode.position[j];
            double factor=z*mode.step;
            for(int j=0;j<pixels.length;j++)pixels[j]+=factor*mode.delta[j];
        }
        double scale=1+clamp(pose[2],-.2,.2),zoom=Math.max(width/(double)w,height/(double)h);
        double dx=clamp(pose[0],-w*.2,w*.2),dy=clamp(pose[1],-h*.2,h*.2);
        BufferedImage out=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        int[] image=((DataBufferInt)out.getRaster().getDataBuffer()).getData();
        double[] line=new double[w*3];
        // All output rows use the same horizontal coordinates. Reuse the
        // clamped source indices and fractions, including at the two borders.
        int[] taps=new int[width*4];
        double[] fraction=new double[width];
        for(int x=0;x<width;x++){
            double sx=clamp((w-1)*.5+((x-(width-1)*.5)/zoom-dx)/scale,0,w-1);
            int ix=(int)sx;
            fraction[x]=sx-ix;
            for(int k=0;k<4;k++)taps[4*x+k]=index(ix+k-1,w)*3;
        }
        for(int y=0;y<height;y++){
            double sy=clamp((h-1)*.5+((y-(height-1)*.5)/zoom-dy)/scale,0,h-1);
            int iy=(int)sy;
            int a=index(iy-1,h)*line.length,b=iy*line.length;
            int c=index(iy+1,h)*line.length,d=index(iy+2,h)*line.length;
            for(int j=0;j<line.length;j++)
                line[j]=cubic(pixels[a+j],pixels[b+j],pixels[c+j],pixels[d+j],sy-iy);
            for(int x=0;x<width;x++){
                int left=taps[4*x],mid=taps[4*x+1],right=taps[4*x+2],end=taps[4*x+3];
                int rgb=0;
                for(int j=0;j<3;j++)rgb=rgb<<8 | channel(cubic(line[left+j],line[mid+j],line[right+j],line[end+j],fraction[x]));
                image[y*width+x]=rgb;
            }
        }
        return out;
    }

    private static JsonArray vector(double[] pose){
        JsonArray values=new JsonArray();
        for(double value:pose)values.add(value);
        return values;
    }
    JsonObject toJson(){
        JsonObject root=new JsonObject();
        root.addProperty("format",FORMAT);root.addProperty("width",w);root.addProperty("height",h);
        root.addProperty("mean",Base64.getEncoder().encodeToString(mean));root.add("pose",vector(position));
        JsonArray modes=new JsonArray();
        for(Direction mode:directions){
            JsonObject item=new JsonObject();
            item.addProperty("delta",Base64.getEncoder().encodeToString(mode.delta));
            item.addProperty("unit",mode.step);item.add("pose",vector(mode.position));
            modes.add(item);
        }
        root.add("directions",modes);
        return root;
    }
    private static IllegalArgumentException invalid(){
        return new IllegalArgumentException("Unsupported or damaged subject model.");
    }
    private static double number(JsonElement value,double min,double max){
        if(value==null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                || value.getAsString().length()>48)throw invalid();
        double v=value.getAsDouble();
        if(!(v>=min && v<=max))throw invalid();
        return v;
    }
    private static int dimension(JsonElement value){
        number(value,MIN_SIDE,SIDE);
        try{return value.getAsBigDecimal().intValueExact();}
        catch(ArithmeticException e){throw invalid();}
    }
    private static String text(JsonElement value){
        if(value==null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())throw invalid();
        return value.getAsString();
    }
    private static byte[] decode(JsonElement value,int length){
        String data=text(value);
        if(data.length()!=4*(length/3))throw invalid();
        byte[] result;
        try{result=Base64.getDecoder().decode(data);}
        catch(IllegalArgumentException malformed){throw invalid();}
        if(result.length!=length)throw invalid();
        return result;
    }
    private static double[] pose(JsonElement item){
        if(item==null || !item.isJsonArray() || item.getAsJsonArray().size()!=3)throw invalid();
        JsonArray values=item.getAsJsonArray();
        return new double[]{number(values.get(0),-30,30),number(values.get(1),-30,30),number(values.get(2),-.25,.25)};
    }
    static SubjectModel fromJson(JsonObject root){
        if(root==null || root.size()!=6 || !FORMAT.equals(text(root.get("format"))))throw invalid();
        int w=dimension(root.get("width")),h=dimension(root.get("height")),size=w*h*3;
        if(Math.max(w,h)!=SIDE || !root.has("directions") || !root.get("directions").isJsonArray())throw invalid();
        JsonArray list=root.getAsJsonArray("directions");
        if(list.size()<1 || list.size()>MAX_RANK)throw invalid();
        byte[] mean=decode(root.get("mean"),size);
        Direction[] modes=new Direction[list.size()];
        for(int i=0;i<modes.length;i++){
            if(!list.get(i).isJsonObject())throw invalid();
            JsonObject entry=list.get(i).getAsJsonObject();
            if(entry.size()!=3)throw invalid();
            byte[] delta=decode(entry.get("delta"),size);
            for(byte coefficient:delta)if(coefficient==-128)throw invalid();
            modes[i]=new Direction(delta,number(entry.get("unit"),.000001,2),pose(entry.get("pose")));
        }
        return new SubjectModel(w,h,mean,pose(root.get("pose")),modes);
    }
}
