package trinity;

import java.awt.image.BufferedImage;
import java.io.IOException;
import javax.imageio.stream.ImageInputStream;

/** Read only the primary orientation tag. No paths, text, thumbnails or metadata are retained. */
final class PhotoOrientation {
    private static final int SCAN_LIMIT=512*1024;
    private PhotoOrientation(){}

    static int inspect(ImageInputStream input,boolean jpeg)throws IOException{
        long position=input.getStreamPosition();
        try{
            input.seek(jpeg?2:8);
            for(int i=0;i<128 && input.getStreamPosition()<SCAN_LIMIT;i++){
                if(jpeg){
                    if(input.readUnsignedByte()!=255)return 1;
                    int marker=input.readUnsignedByte();
                    if(marker==0xda || marker==0xd9 || marker==255)return 1;
                    int size=input.readUnsignedShort()-2;
                    long end=input.getStreamPosition()+size;
                    if(size<0 || end>SCAN_LIMIT)return 1;
                    if(marker==0xe1 && size>=14 && input.readInt()==0x45786966 && input.readUnsignedShort()==0)
                        return tag(input,end);
                    input.seek(end);
                }else{
                    int size=input.readInt(),chunk=input.readInt();
                    long end=input.getStreamPosition()+size;
                    // Never scan pixel data or seek through an oversized ancillary chunk.
                    if(size<0 || end+4>SCAN_LIMIT || chunk==0x49444154 || chunk==0x49454e44)return 1;
                    if(chunk==0x65584966 && size>=8){
                        long start=input.getStreamPosition();
                        java.util.zip.CRC32 crc=new java.util.zip.CRC32();
                        crc.update(new byte[]{101,88,73,102});
                        byte[] buffer=new byte[4096];
                        for(int left=size;left>0;){
                            int part=Math.min(left,buffer.length);
                            input.readFully(buffer,0,part);crc.update(buffer,0,part);
                            left-=part;
                        }
                        if(input.readUnsignedInt()!=crc.getValue())return 1;
                        input.seek(start);
                        return tag(input,end);
                    }
                    input.seek(end+4);
                }
            }
            return 1;
        }catch(java.io.EOFException incomplete){return 1;}
        finally{input.seek(position);}
    }
    private static int word(ImageInputStream in,boolean little)throws IOException{
        int value=in.readUnsignedShort();
        return little?((value&255)<<8)|(value>>>8):value;
    }
    private static long number(ImageInputStream in,boolean little)throws IOException{
        int value=in.readInt();
        return (little?Integer.reverseBytes(value):value)&0xffffffffL;
    }
    private static int tag(ImageInputStream in,long end)throws IOException{
        long start=in.getStreamPosition();
        in.seek(end-1);
        in.readUnsignedByte();
        in.seek(start);
        int order=in.readUnsignedShort();
        if(order!=0x4949 && order!=0x4d4d)return 1;
        boolean little=order==0x4949;
        if(word(in,little)!=42)return 1;
        long offset=number(in,little);
        if(offset<8 || start+offset+2>end)return 1;
        in.seek(start+offset);
        int count=word(in,little);
        if(count>512 || in.getStreamPosition()+12L*count>end)return 1;
        for(int i=0;i<count;i++){
            int key=word(in,little);
            if(key!=0x0112){in.seek(in.getStreamPosition()+10);continue;}
            if(word(in,little)!=3 || number(in,little)!=1)return 1;
            int value=word(in,little);
            return value>=1 && value<=8?value:1;
        }
        return 1;
    }

    /** Transform sampled pixels once. Use exact integer coordinates so reflections preserve edges. */
    static BufferedImage upright(BufferedImage image,int orientation){
        if(orientation<2 || orientation>8)return image;
        int w=image.getWidth(),h=image.getHeight();
        boolean swap=orientation>=5;
        BufferedImage out=new BufferedImage(swap?h:w,swap?w:h,
                image.getColorModel().hasAlpha()?BufferedImage.TYPE_INT_ARGB:BufferedImage.TYPE_INT_RGB);
        boolean mirrorX=orientation==2 || orientation==3 || orientation==7 || orientation==8;
        boolean mirrorY=orientation==3 || orientation==4 || orientation==6 || orientation==7;
        int[] row=new int[w];
        for(int y=0;y<h;y++){
            image.getRGB(0,y,w,1,row,0,w);
            int v=mirrorY?h-1-y:y;
            for(int x=0;x<w;x++){
                int u=mirrorX?w-1-x:x;
                out.setRGB(swap?v:u,swap?u:v,row[x]);
            }
        }
        return out;
    }
}