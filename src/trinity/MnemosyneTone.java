package trinity;

import com.google.gson.JsonObject;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.*;
import static trinity.Util.*;

/** Java port of Mnemosyne v1.1.0 src/renderer/tone.js and its RGB lookup operation.
 * Copyright (c) 2026 ExNihilo34 and Mnemosyne contributors. See LICENSE-Mnemosyne.txt.
 * The combined lookup is computed once for the entire clip. */
final class MnemosyneTone {
    private final String filter;
    private final int amount, seed;
    private final int[] table;
    private final boolean tone;
    MnemosyneTone(JsonObject spec) {
        filter=str(spec,"filter","none");
        amount=num(spec,"amount",50);
        seed=num(spec,"seed",0);
        int black=num(spec,"black",0),white=num(spec,"white",255);
        double gamma=spec.has("gamma")?spec.get("gamma").getAsDouble():1.0;
        int[] levels=levelsLut(black,white,gamma,0,255), curve=preset(str(spec,"curve","linear"));
        boolean changed=false;
        for(int i=0;i<levels.length;i++){
            levels[i]=curve[levels[i]];
            if(levels[i]!=i) changed=true;
        }
        tone=changed;
        table=levels;
    }

    boolean active(){return tone || (amount>0 && !filter.equals("none"));}

    BufferedImage apply(BufferedImage image) {
        if(tone){
            int[] pixels=((DataBufferInt)image.getRaster().getDataBuffer()).getData();
            for(int i=0;i<pixels.length;i++){
                int c=pixels[i];
                pixels[i]=(c&0xff000000)|(table[c>>16&255]<<16)|(table[c>>8&255]<<8)|table[c&255];
            }
        }
        if(amount>0 && !filter.equals("none")) MnemosyneFilters.apply(image,filter,amount,seed);
        return image;
    }

    // Uint8ClampedArray rounds half-integers to the nearest even integer.
    private static int channel(double n){return (int)Math.rint(Math.max(0,Math.min(255,n)));}
    static int[] levelsLut(int black,int white,double gamma,int outBlack,int outWhite){
        int[] result=new int[256];
        double span=Math.max(1,white-black),power=1/Math.max(.01,gamma);
        for(int i=0;i<result.length;i++){
            double t=(i-black)/span;
            t=t<=0?0:t>=1?1:Math.pow(t,power);
            result[i]=channel(outBlack+t*(outWhite-outBlack));
        }
        return result;
    }

    static int[] preset(String name){
        switch(name){
            case "contrast":return curveLut(new int[][]{{0,0},{64,48},{192,208},{255,255}});
            case "fade":return curveLut(new int[][]{{0,30},{255,255}});
            case "lift":return curveLut(new int[][]{{0,0},{128,160},{255,255}});
            case "darken":return curveLut(new int[][]{{0,0},{128,96},{255,255}});
            default:return curveLut(new int[][]{{0,0},{255,255}});
        }
    }

    static int[] curveLut(int[][] points){
        SortedMap<Integer,Integer> unique=new TreeMap<>();
        for(int[] p:points) unique.putIfAbsent(channel(p[0]),channel(p[1]));
        int n=unique.size();
        int[] result=new int[256];
        if(n==0){ for(int v=0;v<256;v++)result[v]=v;return result; }
        if(n==1){ Arrays.fill(result,unique.get(unique.firstKey()));return result; }
        double[] x=new double[n],y=new double[n],d=new double[n-1],m=new double[n];
        int i=0;
        for(Map.Entry<Integer,Integer> entry:unique.entrySet()){
            x[i]=entry.getKey();y[i]=entry.getValue();i++;
        }
        for(i=0;i<n-1;i++) d[i]=(y[i+1]-y[i])/(x[i+1]-x[i]);
        m[0]=d[0];
        for(i=1;i<n-1;i++) m[i]=d[i-1]*d[i]<=0?0:(d[i-1]+d[i])/2;
        m[n-1]=d[n-2];
        // Limit slopes so interpolation cannot overshoot a flat or steep segment.
        for(i=0;i<n-1;i++){
            if(d[i]==0){m[i]=m[i+1]=0;continue;}
            double a=m[i]/d[i],b=m[i+1]/d[i],s=a*a+b*b;
            if(s>9){
                double k=3/Math.sqrt(s);
                m[i]=k*a*d[i];m[i+1]=k*b*d[i];
            }
        }
        int seg=0;
        for(int v=0;v<256;v++){
            if(v<=x[0])result[v]=channel(y[0]);
            else if(v>=x[n-1])result[v]=channel(y[n-1]);
            else{
                while(v>x[seg+1])seg++;
                double h=x[seg+1]-x[seg],t=(v-x[seg])/h,t2=t*t,t3=t2*t;
                result[v]=channel((2*t3-3*t2+1)*y[seg]+(t3-2*t2+t)*h*m[seg]
                        +(-2*t3+3*t2)*y[seg+1]+(t3-t2)*h*m[seg+1]);
            }
        }
        return result;
    }
}
