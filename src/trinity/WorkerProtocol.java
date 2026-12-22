package trinity;

import com.google.gson.*;
import java.io.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.ImageIO;
import static trinity.Util.*;

/** Only normalized pixels and reviewed rendering fields cross the connection. No paths or command strings. */
final class WorkerProtocol {
    private WorkerProtocol(){}
    private static final int CAP=16<<20;
    private static final String[] FIELDS={"mode","prompt","negative_prompt","width","height","steps","cfg","strength","seed"};
    private static BufferedImage verified(Path file,int w,int h)throws IOException{
        try(DataInputStream stream=new DataInputStream(Files.newInputStream(file))){
            if(stream.readLong()!=0x89504e470d0a1a0aL || stream.readInt()!=13 || stream.readInt()!=0x49484452 ||
                    stream.readInt()!=w || stream.readInt()!=h)throw new IOException("Invalid frame.");
        }
        return StudioCodec.image(file);
    }
    static void send(WorkerPool pool,WorkerPool.Identity who,JsonObject spec,Path input,Path output,AtomicBoolean stop)throws Exception{
        String id=UUID.randomUUID().toString();
        JsonObject meta=obj("job",id,"model",str(spec,"poolModel",""));
        for(String field:FIELDS)if(spec.has(field))meta.add(field,spec.get(field));
        byte[] json=GSON.toJson(meta).getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        DataOutputStream payload=new DataOutputStream(bytes);
        payload.writeInt(json.length);payload.write(json);
        int w=num(spec,"width",0),h=num(spec,"height",0);
        if(w<64||h<64||w>1536||h>1536)throw new Problem(400,"Choose a size up to 1536 pixels for shared work.");
        if(input!=null){
            BufferedImage image=StudioCodec.image(input);
            BufferedImage frame=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
            Graphics2D g=frame.createGraphics();
            try{
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                double scale=Math.max(w/(double)image.getWidth(),h/(double)image.getHeight());
                int rw=(int)Math.ceil(image.getWidth()*scale),rh=(int)Math.ceil(image.getHeight()*scale);
                g.drawImage(image,(w-rw)/2,(h-rh)/2,rw,rh,null);
            }finally{g.dispose();}
            if(!ImageIO.write(frame,"png",payload))throw new IOException();
        }
        Video.check(stop);
        byte[] result;
        try{result=pool.post(who,"/render",bytes.toByteArray(),stop,CAP);}
        catch(Exception e){
            try{pool.post(who,"/cancel",id.getBytes(StandardCharsets.US_ASCII),new AtomicBoolean(),8192);}catch(Exception ignored){}
            throw e;
        }
        Video.check(stop);
        Path temp=Files.createTempFile(output.getParent(),"paired-",".png");
        try{
            Files.write(temp,result);
            BufferedImage clean=verified(temp,w,h);Video.check(stop);
            try(OutputStream target=Files.newOutputStream(output,StandardOpenOption.CREATE_NEW)){
                if(!ImageIO.write(clean,"png",target))throw new IOException();
            }
        }finally{Files.deleteIfExists(temp);}
    }
    static Job read(InputStream in,String model)throws Exception{
        DataInputStream stream=new DataInputStream(in);
        int length=stream.readInt();
        if(length<2||length>32768)throw new Problem(400,"Invalid frame settings.");
        byte[] bytes=new byte[length];stream.readFully(bytes);
        JsonObject json=parse(new StringReader(new String(bytes,StandardCharsets.UTF_8)));
        String id=str(json,"job",""),selection=str(json,"model","");
        if(!id.matches("[a-f0-9-]{36}") || !model.equals(selection) || selection.isEmpty())
            throw new Problem(409,"Check the selected checkpoint.");
        json.remove("job");json.remove("model");
        for(String k:json.keySet())if(!java.util.Arrays.asList(FIELDS).contains(k))throw new Problem(400,"Unsupported request.");
        byte[] pixels=Request.bytes(stream,CAP);
        if(!str(json,"mode","").equals(pixels.length==0?"text-to-image":"image-to-image"))throw new Problem(400,"Invalid request.");
        if(pixels.length>0)json.addProperty("input_id","00000000000000000000000000000000");
        json.addProperty("renderer","local");
        JsonObject safe=StudioSpec.validate(json);
        safe.addProperty("localModel",selection);
        safe.remove("input_id");
        return new Job(id,safe,pixels);
    }
    static final class Job{
        final String id;
        private final JsonObject spec;
        private final byte[] pixels;
        Job(String id,JsonObject spec,byte[] pixels){this.id=id;this.spec=spec;this.pixels=pixels;}
        byte[] run(WorkerPool.Backend backend,AtomicBoolean stop)throws Exception{
            int w=num(spec,"width",0),h=num(spec,"height",0);
            Path temp=Files.createTempDirectory("trinity-assisted-");
            Path input=temp.resolve("input.png"),output=temp.resolve("result.png");
            try{
                if(pixels.length>0){
                    Files.write(input,pixels,StandardOpenOption.CREATE_NEW);
                    BufferedImage stripped=verified(input,w,h);
                    if(!ImageIO.write(stripped,"png",input.toFile()))throw new IOException();
                }
                backend.render(spec,pixels.length>0?input:null,output,stop,note->{});
                Video.check(stop);
                if(!Files.isRegularFile(output,LinkOption.NOFOLLOW_LINKS)||Files.size(output)>CAP)throw new IOException();
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                ImageIO.write(verified(output,w,h),"png",bytes);
                return bytes.toByteArray();
            }finally{
                Files.deleteIfExists(input);Files.deleteIfExists(output);Files.deleteIfExists(temp);
            }
        }
    }
}
