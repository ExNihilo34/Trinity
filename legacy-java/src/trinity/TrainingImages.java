package trinity;

import com.google.gson.JsonObject;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.*;
import javax.imageio.stream.*;
import static trinity.Util.*;

/** Fit private example images in a disposable, memory-limited decoder.
 * Only Studio-generated upload paths cross the worker's private input pipe.
 * The response contains only the requested learned model, never file metadata. */
final class TrainingImages {
    static final int LIMIT=12;
    private static final long MAX_BYTES=32L*1024*1024;
    private static final Semaphore SLOT=new Semaphore(1);
    private TrainingImages(){}
    // Communicate only known failure categories across the process boundary.
    // Decoder exceptions and source paths are never shown by the client.
    enum Issue {
        INVISIBLE("Choose examples with visible content near the center. A selected image is fully transparent in the training area."),
        IDENTICAL("These images are too similar to learn a variation. Try different lighting or slightly different framing.");
        final String guidance;
        Issue(String guidance){this.guidance=guidance;}
    }
    static final class ExampleProblem extends IllegalArgumentException {
        final Issue issue;
        ExampleProblem(Issue issue){super(issue.guidance);this.issue=issue;}
    }

    private static Problem badImage(){
        return new Problem(422,"Choose readable PNG or JPEG examples with visible content, up to 25 megapixels and 32 MiB each.");
    }
    private static void validate(Path path)throws IOException {
        if(path==null || !path.getFileSystem().equals(FileSystems.getDefault()) ||
                path.toAbsolutePath().toString().startsWith("\\\\") ||
                !Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw badImage();
        long size=Files.size(path);
        if(size>MAX_BYTES)throw new Problem(413,"Use examples up to 32 MiB each.");
        if(size<16)throw badImage();
    }

    private static Problem atExample(int index, Problem problem) {
        return new Problem(problem.code,"Check example "+index+". "+problem.getMessage());
    }

    // Avoid double-weighting an image picked both as a file and as a finished job.
    // Each same-size candidate is read at most once. No digest leaves this method.
    private static void checkDuplicates(List<Path> examples){
        try{
            long[] sizes=new long[examples.size()];
            for(int i=0;i<sizes.length;i++)sizes[i]=Files.size(examples.get(i));
            Map<java.nio.ByteBuffer,Integer> seen=new HashMap<>();
            java.nio.ByteBuffer block=java.nio.ByteBuffer.allocate(64*1024);
            for(int i=0;i<sizes.length;i++){
                boolean possible=false;
                for(int j=0;j<sizes.length;j++)if(i!=j && sizes[i]==sizes[j]){possible=true;break;}
                if(!possible)continue;
                java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");
                try(FileChannel file=FileChannel.open(examples.get(i),StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){
                    if(file.size()!=sizes[i] || sizes[i]>MAX_BYTES)throw badImage();
                    while(file.position()<sizes[i]){
                        block.clear();
                        if(file.read(block)<=0)throw badImage();
                        block.flip();
                        digest.update(block);
                    }
                    if(file.position()!=sizes[i])throw badImage();
                }
                Integer previous=seen.put(java.nio.ByteBuffer.wrap(digest.digest()),i+1);
                if(previous!=null)throw new Problem(422,"Examples "+previous+" and "+(i+1)+
                        " are the same picture. Remove one or choose a different picture.");
            }
        }catch(IOException | SecurityException | java.security.NoSuchAlgorithmException failure){throw badImage();}
    }

    static JsonObject fit(List<Path> examples)throws IOException {return fit(examples,false);}
    static JsonObject fit(List<Path> examples,boolean subject)throws IOException {
        if(subject && examples.size()<2)throw new Problem(400,"Choose at least two images of the same subject.");
        if(examples.isEmpty() || examples.size()>LIMIT)
            throw new Problem(400,"Choose between 1 and 12 example pictures.");
        if(!SLOT.tryAcquire())throw new Problem(429,"Another profile is learning. Wait for it to finish.");
        try{
            for(int i=0;i<examples.size();i++){
                try{validate(examples.get(i));}
                catch(Problem rejected){throw atExample(i+1,rejected);}
                catch(IOException | SecurityException unreadable){throw atExample(i+1,badImage());}
            }
            if(examples.size()>1)checkDuplicates(examples);
            String exe=File.separatorChar=='\\'?"java.exe":"java";
            ProcessBuilder command=new ProcessBuilder(Paths.get(System.getProperty("java.home"),"bin",exe).toString(),
                    "-Xmx256m","-Djava.awt.headless=true","-Dfile.encoding=UTF-8",
                    "-cp",System.getProperty("java.class.path"),"trinity.TrainingImages");
            command.environment().keySet().removeIf(k->!k.matches(
                    "(?i)SystemRoot|WINDIR|PATH|TEMP|TMP|HOME|USERPROFILE|LANG|LC_ALL|LD_LIBRARY_PATH"));
            command.redirectError(new File(File.separatorChar=='\\'?"NUL":"/dev/null"));
            Process worker=command.start();
            try(InputStream response=worker.getInputStream()){
                try(DataOutputStream request=new DataOutputStream(worker.getOutputStream())){
                    request.writeBoolean(subject);
                    request.writeInt(examples.size());
                    for(Path path:examples)request.writeUTF(path.toAbsolutePath().toString());
                }
                // A learned spatial model exceeds the process pipe capacity. Read while it is running.
                FutureTask<byte[]> output=new FutureTask<>(()->Request.bytes(response,subject?SubjectModel.MAX_JSON_BYTES:4096));
                Thread read=new Thread(output,"Trinity training result");
                read.setDaemon(true);read.start();
                if(!worker.waitFor(90,TimeUnit.SECONDS))
                    throw new Problem(408,"Learning timed out. Try fewer or smaller pictures.");
                int code=worker.exitValue();
                if(code==9)throw new Problem(422,Issue.IDENTICAL.guidance);
                if(code!=0 && code!=8 && code!=10)throw badImage();
                byte[] bytes;
                try{bytes=output.get(5,TimeUnit.SECONDS);}
                catch(ExecutionException | TimeoutException failure){throw badImage();}
                if(code!=0){
                    // A single ordinal lets people replace the bad example without
                    // disclosing file names, paths, metadata or decoder messages.
                    if(bytes.length!=1 || bytes[0]<1 || bytes[0]>examples.size())throw badImage();
                    throw atExample(bytes[0],code==8?new Problem(422,Issue.INVISIBLE.guidance):badImage());
                }
                if(bytes.length==0)throw badImage();
                JsonObject model=parse(new StringReader(new String(bytes,StandardCharsets.UTF_8)));
                return subject?SubjectModel.fromJson(model).toJson():AppearanceModel.fromJson(model).toJson();
            }finally{
                if(worker.isAlive())worker.destroyForcibly().waitFor(3,TimeUnit.SECONDS);
            }
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
            throw new Problem(503,"Learning stopped. The profile was not saved.");
        }catch(IOException | SecurityException failure){
            throw new Problem(503,"The training worker could not finish. Check the Java installation and try again.");
        }finally{SLOT.release();}
    }

    private static BufferedImage readExample(Path path)throws IOException {
        validate(path);
        try(FileChannel file=FileChannel.open(path,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS);
            ImageInputStream input=new MemoryCacheImageInputStream(Channels.newInputStream(file))){
            if(file.size()>MAX_BYTES)throw new IOException();
            int signature=input.readInt();
            String type;
            if(signature==0x89504e47 && input.readInt()==0x0d0a1a0a)type="PNG";
            else if((signature>>>8)==0xffd8ff)type="JPEG";
            else throw new IOException();
            input.seek(0);
            int orientation=PhotoOrientation.inspect(input,type.equals("JPEG"));
            ImageReader reader=ImageIO.getImageReadersByFormatName(type).next();
            try{
                reader.setInput(input,true,true);
                int w=reader.getWidth(0),h=reader.getHeight(0);
                if(w<1 || h<1 || w>16000 || h>16000 || (long)w*h>25_000_000L)throw new IOException();
                ImageReadParam params=reader.getDefaultReadParam();
                int stride=(Math.max(w,h)+2047)/2048;
                params.setSourceSubsampling(stride,stride,0,0);
                return PhotoOrientation.upright(reader.read(0,params),orientation);
            }finally{reader.dispose();}
        }
    }

    private static void reportExample(int index,int code){
        System.out.write(index);
        System.out.flush();
        System.exit(code);
    }

    public static void main(String[] args){
        final int[] current={0};
        try{
            ImageIO.setUseCache(false);
            DataInputStream request=new DataInputStream(System.in);
            boolean subject=request.readBoolean();
            int count=request.readInt();
            if(count<1 || count>LIMIT)throw new IOException();
            final Path[] paths=new Path[count];
            for(int i=0;i<count;i++)paths[i]=Paths.get(request.readUTF());
            // The fitter walks its input once. Release each decoded bitmap
            // before loading the next, even for twelve large examples.
            List<BufferedImage> input=new AbstractList<BufferedImage>(){
                @Override public int size(){return paths.length;}
                @Override public BufferedImage get(int index){
                    current[0]=index+1;
                    try{return readExample(paths[index]);}
                    catch(IOException | RuntimeException failure){throw new UncheckedIOException(new IOException(failure));}
                }
            };
            JsonObject model=subject?SubjectModel.fit(input).toJson():AppearanceModel.fit(input).toJson();
            System.out.write(GSON.toJson(model).getBytes(StandardCharsets.UTF_8));
            System.out.flush();
        }catch(UncheckedIOException unreadable){
            reportExample(current[0],10);
        }catch(ExampleProblem failure){
            if(failure.issue==Issue.INVISIBLE)reportExample(current[0],8);
            else System.exit(9);
        }
        catch(Exception failure){System.exit(7);}
    }
}
