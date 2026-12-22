package trinity;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;
import javax.imageio.*;
import javax.imageio.stream.*;

public final class PhotoOrientationTest {
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static byte[] tag(int value,boolean small){
        ByteBuffer t=ByteBuffer.allocate(26).order(small?ByteOrder.LITTLE_ENDIAN:ByteOrder.BIG_ENDIAN);
        t.putShort((short)(small?0x4949:0x4d4d)).putShort((short)42).putInt(8).putShort((short)1);
        t.putShort((short)274).putShort((short)3).putInt(1).putShort((short)value);
        return t.array();
    }
    private static byte[] mark(byte[] raw,byte[] tag,boolean jpeg)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(DataOutputStream out=new DataOutputStream(bytes)){
            int offset=jpeg?2:33;
            out.write(raw,0,offset);
            if(jpeg){
                out.writeShort(0xffe1);out.writeShort(8+tag.length);out.writeBytes("Exif");out.writeShort(0);out.write(tag);
            }else{
                out.writeInt(tag.length);out.writeBytes("eXIf");out.write(tag);
                CRC32 crc=new CRC32();crc.update(new byte[]{101,88,73,102});crc.update(tag);out.writeInt((int)crc.getValue());
            }
            out.write(raw,offset,raw.length-offset);
        }
        return bytes.toByteArray();
    }
    private static int orientation(byte[] input,boolean jpeg)throws IOException{
        try(ImageInputStream in=new MemoryCacheImageInputStream(new ByteArrayInputStream(input))){
            in.seek(1);
            int value=PhotoOrientation.inspect(in,jpeg);
            check(in.getStreamPosition()==1,"Preserve the reader position");
            return value;
        }
    }
    public static void main(String[] args)throws Exception{
        BufferedImage tiny=new BufferedImage(3,2,BufferedImage.TYPE_INT_ARGB);
        for(int i=0;i<6;i++)tiny.setRGB(i%3,i/3,0xa0102000+i+1);
        String[] expected={"","123456","321654","654321","456123","142536","415263","635241","362514"};
        for(int i=1;i<=8;i++){
            BufferedImage result=PhotoOrientation.upright(tiny,i);
            check(result.getWidth()==(i<5?3:2) && result.getHeight()==(i<5?2:3),"Oriented dimensions");
            StringBuilder text=new StringBuilder();
            for(int y=0;y<result.getHeight();y++)for(int x=0;x<result.getWidth();x++){
                int pixel=result.getRGB(x,y);
                check(pixel>>>24==160,"Transparency lost");
                text.append(pixel&255);
            }
            check(text.toString().equals(expected[i]),"Wrong transform "+i);
        }
        Path folder=Files.createTempDirectory("guide-orientation-");
        try{
            List<Path> files=new ArrayList<>();
            for(boolean jpeg:new boolean[]{true,false}){
                BufferedImage art=new BufferedImage(192,112,BufferedImage.TYPE_INT_RGB);
                for(int y=0;y<112;y++)for(int x=0;x<192;x++)
                    art.setRGB(x,y,x<94?(jpeg?0xd92531:0xf02a31):0x2651b3);
                ByteArrayOutputStream encoded=new ByteArrayOutputStream();
                check(ImageIO.write(art,jpeg?"jpeg":"png",encoded),"Encode");
                byte[] original=encoded.toByteArray();
                check(orientation(original,jpeg)==1,"Untagged");
                for(int value=1;value<=8;value++)for(boolean little:new boolean[]{true,false})
                    check(orientation(mark(original,tag(value,little),jpeg),jpeg)==value,"Read orientation");
                byte[] broken=tag(6,true);Arrays.fill(broken,4,8,(byte)255);
                check(orientation(mark(original,broken,jpeg),jpeg)==1,"Bound directory offsets");
                check(orientation(mark(original,tag(9,false),jpeg),jpeg)==1,"Unknown tag");
                byte[] data=mark(original,tag(6,jpeg),jpeg);
                if(!jpeg){
                    byte[] corrupt=data.clone();corrupt[33+8+tag(6,false).length]^=1;
                    check(orientation(corrupt,false)==1,"Damaged PNG EXIF checksum");
                }
                for(int n=1;n<(jpeg?38:71);n++)
                    check(orientation(Arrays.copyOf(data,n),jpeg)==1,"Truncated header");
                Path example=folder.resolve(jpeg?"first.jpg":"second.png");
                Files.write(example,data);files.add(example);
            }
            SubjectModel model=SubjectModel.fromJson(TrainingImages.fit(files,true));
            BufferedImage upright=model.generate(112,192,4);
            check((upright.getRGB(56,22)>>16&255)>160 && (upright.getRGB(56,170)&255)>125,
                    "Worker must learn the rotated red upper half and blue lower half");
            System.out.println("Eight camera orientations, JPEG/PNG, byte order, malformed metadata, alpha and upright training passed.");
        }finally{
            try(java.util.stream.Stream<Path> items=Files.walk(folder)){
                for(Path path:items.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(path);
            }
        }
    }
}