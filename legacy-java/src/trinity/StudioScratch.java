package trinity;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.regex.Pattern;

/** Recover interrupted Studio work under scratch only. Never follow links or remove an unknown tree. */
final class StudioScratch {
    private StudioScratch(){}
    private static final Pattern SESSION=Pattern.compile(
            "(?:source|render|base|piece)-[a-f0-9]{32}\\.(?:png|jpg|mp4|wav|mp3|m4a|webm|webp)");
    private static final Pattern TEMP=Pattern.compile(
            "(?:\\.trinity-anchor-|paired-)[0-9]{8,20}\\.png|\\.comfy-[0-9]{8,20}\\.part");
    private static final Pattern VIDEO=Pattern.compile("\\.trinity-video-[0-9]{8,20}");
    private static final Pattern DIFFUSION=Pattern.compile("diffusion-[0-9]{8,20}");
    private static final Pattern VIDEO_FILE=Pattern.compile("result\\.mp4|light\\.rgb|music\\.pcm");
    private static final Pattern DIFFUSION_FILE=Pattern.compile(
            "(?:source|result|scene|(?:source|styled)-[0-9]{2})\\.png|restyled\\.mp4");

    static void recover(Path scratch) throws IOException {
        try(DirectoryStream<Path> old=Files.newDirectoryStream(scratch)){
            for(Path p:old){
                String name=p.getFileName().toString();
                try{
                    if(SESSION.matcher(name).matches() || TEMP.matcher(name).matches()){
                        if(Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))Files.deleteIfExists(p);
                    }else if(VIDEO.matcher(name).matches() || DIFFUSION.matcher(name).matches()){
                        List<Path> known=new ArrayList<>();
                        if(collect(p,known,0))for(Path file:known)Files.deleteIfExists(file);
                    }
                }catch(IOException | DirectoryIteratorException ignored){
                    // A locked or changing temporary file can wait for the next startup.
                }
            }
        }
    }
    // A diffusion video can own individual per-frame diffusion directories.
    // Validate the entire bounded tree before removing anything from it.
    private static boolean collect(Path path,List<Path> files,int depth)throws IOException{
        BasicFileAttributes attrs=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!attrs.isDirectory() || attrs.isOther() || attrs.isSymbolicLink())return false;
        boolean diffusion=DIFFUSION.matcher(path.getFileName().toString()).matches();
        Pattern allowed=diffusion?DIFFUSION_FILE:VIDEO_FILE;
        try(DirectoryStream<Path> children=Files.newDirectoryStream(path)){
            for(Path child:children){
                if(files.size()>=192)return false;
                String name=child.getFileName().toString();
                if(allowed.matcher(name).matches() && Files.isRegularFile(child,LinkOption.NOFOLLOW_LINKS))
                    files.add(child);
                else if(depth!=0 || !diffusion || !DIFFUSION.matcher(name).matches() ||
                        !collect(child,files,depth+1))return false;
            }
        }
        files.add(path);
        return true;
    }
}
