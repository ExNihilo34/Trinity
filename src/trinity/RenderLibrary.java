package trinity;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** An on-demand index over completed Trinity media. No prompt database, paths or thumbnails on disk. */
final class RenderLibrary {
    private static final Pattern NAME = Pattern.compile("Trinity-[a-f0-9]{32}-1\\.(png|mp4)");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, yyyy   HH:mm", Locale.ENGLISH);
    private final Path output, favorites;
    private final boolean readOnly;
    private static final Pattern RELEASE=Pattern.compile("Trinity-v[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}");
    private volatile Set<String> stars = Collections.emptySet();
    private volatile boolean canWrite = true;

    static final class Item {
        final Path path;
        final String id, date;
        private final String searchable;
        final boolean movie;
        final long size, modified;
        Item(Path path, BasicFileAttributes a) {
            this.path=path;
            String name=path.getFileName().toString();
            id=name.substring(8,40);
            movie=name.endsWith(".mp4");
            size=a.size();
            modified=a.lastModifiedTime().toMillis();
            date=DATE.format(Instant.ofEpochMilli(modified).atZone(ZoneId.systemDefault()));
            searchable=(date+" "+type()+" "+(movie?"mp4":"png")+" "+name+" "+
                Instant.ofEpochMilli(modified).atZone(ZoneId.systemDefault()).toLocalDate()).toLowerCase(Locale.ROOT);
        }
        String type(){ return movie ? "Video" : "Image"; }
        String description() {
            String length=size<1048576 ? Math.max(1,(size+1023)/1024)+" KB" :
                String.format(Locale.ROOT,"%.1f MB",size/1048576.0);
            return (movie ? "MP4" : "PNG")+"   ·   "+length+"   ·   "+id.substring(0,8);
        }
        boolean matches(String query, int filter, boolean starred) {
            return matches(terms(query),filter,starred);
        }
        boolean matches(String[] words,int filter,boolean starred){
            if ((filter==1 && movie) || (filter==2 && !movie) || (filter==3 && !starred)) return false;
            for(String word:words)if(!searchable.contains(word))return false;
            return true;
        }
    }

    static String[] terms(String text){return text.toLowerCase(Locale.ROOT).trim().split("\\s+");}
    static Comparator<Item> order(int index){
        Comparator<Item> byTime=Comparator.comparingLong((Item item)->item.modified);
        Comparator<Item> recent=byTime.reversed().thenComparing(item->item.id);
        if(index==1)return byTime.thenComparing(item->item.id);
        if(index==2)return Comparator.comparingLong((Item item)->item.size).reversed().thenComparing(recent);
        if(index==3)return Comparator.comparingLong((Item item)->item.size).thenComparing(recent);
        return recent;
    }

    // Only enumerate sibling release folders when the user requests Versions.
    // Never descend into archives, loose media directories, or links.
    static List<Path> versions(Path home)throws IOException{
        Path current=home.toAbsolutePath().normalize(),parent=current.getParent();
        List<Path> result=new ArrayList<>();
        if(parent==null || !RELEASE.matcher(current.getFileName().toString()).matches())return result;
        NativeClient.local(current);
        if(!current.toRealPath().equals(current))return result;
        try(DirectoryStream<Path> entries=Files.newDirectoryStream(parent,"Trinity-v*")){
            for(Path folder:entries){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                if(current.equals(folder) || !RELEASE.matcher(folder.getFileName().toString()).matches())continue;
                try{
                    if(!Files.isDirectory(folder,LinkOption.NOFOLLOW_LINKS) || !folder.toRealPath().equals(folder))continue;
                    Path source=folder.resolve("output");
                    if(!Files.isDirectory(source,LinkOption.NOFOLLOW_LINKS) || !source.toRealPath().equals(source))continue;
                    try(DirectoryStream<Path> media=Files.newDirectoryStream(source,"Trinity-*")){
                        for(Path path:media)if(NAME.matcher(path.getFileName().toString()).matches() &&
                                Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)){result.add(folder);break;}
                    }
                }catch(IOException unavailable){/* A missing release does not block the current library. */}
            }
        }
        result.sort((a,b)->{
            String[] x=a.getFileName().toString().substring(9).split("\\."),y=b.getFileName().toString().substring(9).split("\\.");
            for(int i=0;i<3;i++){
                int delta=Integer.compare(Integer.parseInt(y[i]),Integer.parseInt(x[i]));
                if(delta!=0)return delta;
            }
            return a.compareTo(b);
        });
        return result;
    }
    RenderLibrary(Path home) {this(home,false);}
    RenderLibrary(Path home,boolean readOnly) {
        this.readOnly=readOnly;
        Path root=home.toAbsolutePath().normalize();
        output=root.resolve("output");
        favorites=root.resolve("library-stars.json");
        NativeClient.local(root);
        NativeClient.local(output);
    }
    private void verifyFolder() throws IOException {
        if (!Files.isDirectory(output, LinkOption.NOFOLLOW_LINKS) || !output.toRealPath().equals(output))
            throw new IOException("Output folder unavailable");
    }
    private static BasicFileAttributes attrs(Path p) throws IOException {
        return Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }
    List<Item> scan() throws IOException {
        verifyFolder();
        List<Item> items = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(output)) {
            for (Path file:files) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                if (!NAME.matcher(file.getFileName().toString()).matches()) continue;
                try {
                    BasicFileAttributes a=attrs(file);
                    if (a.isRegularFile() && !a.isOther() && a.size()>0) items.add(new Item(file,a));
                } catch (NoSuchFileException removed) { /* Folder changed during refresh. */ }
            }
        }
        items.sort(order(0));
        readStars();
        return items;
    }
    private synchronized void readStars(){
        Set<String> read = new TreeSet<>();
        canWrite=true;
        try {
            if(Files.notExists(favorites,LinkOption.NOFOLLOW_LINKS)){stars=Collections.emptySet();return;}
            if(!attrs(favorites).isRegularFile() || Files.size(favorites)>1048576)throw new IOException();
            JsonObject doc=Util.read(favorites,new JsonObject());
            if(Util.num(doc,"version",0)!=1 || !doc.has("ids") || !doc.get("ids").isJsonArray())throw new IOException();
            for(JsonElement v:doc.getAsJsonArray("ids")){
                if(!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isString() ||
                    !v.getAsString().matches("[a-f0-9]{32}"))throw new IOException();
                read.add(v.getAsString());
            }
            stars=read;
        } catch(IOException | RuntimeException damaged){
            stars=Collections.emptySet();
            canWrite=false;
        }
    }
    boolean editable(){return canWrite && !readOnly;}
    boolean starred(Item item){return stars.contains(item.id);}
    synchronized boolean toggle(Item item) throws IOException {
        if(readOnly)throw new Problem(409,"Other versions are read-only.");
        verify(item);
        readStars();
        if(!canWrite)throw new Problem(409,"The favorites file needs attention. It has been left unchanged.");
        TreeSet<String> next=new TreeSet<>(stars);
        if(!next.remove(item.id))next.add(item.id);
        if(next.size()>25000)throw new Problem(409,"Remove a favorite before adding another.");
        Util.save(favorites,Util.obj("version",1,"ids",next));
        stars=next;
        return stars.contains(item.id);
    }
    Path verify(Item item) throws IOException {
        verifyFolder();
        if(!output.equals(item.path.getParent()) || !NAME.matcher(item.path.getFileName().toString()).matches())
            throw new IOException();
        BasicFileAttributes a=attrs(item.path);
        if(!a.isRegularFile() || a.isOther() || a.size()!=item.size || a.lastModifiedTime().toMillis()!=item.modified)
            throw new Problem(409,"This file changed. Refresh the library.");
        return item.path;
    }
    static final class Preview {
        final BufferedImage image;
        final int width,height;
        final Movie movie;
        Preview(BufferedImage image,int width,int height){
            this.image=image;this.width=width;this.height=height;this.movie=null;
        }
        Preview(BufferedImage image,Movie movie){
            this.image=image;this.movie=movie;width=movie.width;height=movie.height;
        }
        String details(Item item){
            if(movie!=null)return movie.summary();
            return item.description()+(width>0?"   ·   "+width+" × "+height:"");
        }
    }
    // Info for browsing only. Rendering still validates frame counts and decodability.
    static final class Movie {
        final int width,height;
        final double seconds,fps;
        final boolean audio;
        Movie(int width,int height,double seconds,double fps,boolean audio){
            this.width=width;this.height=height;this.seconds=seconds;this.fps=fps;this.audio=audio;
        }
        String summary(){
            String rate=String.format(Locale.ROOT,"%.2f",fps).replaceFirst("\\.00$","");
            return String.format(Locale.ROOT,"%d × %d   ·   %.2f s   ·   %s fps   ·   %s",
                    width,height,seconds,rate,audio?"Audio":"Silent");
        }
        static Movie parse(JsonObject data) {
            JsonObject main=null;
            boolean audio=false;
            for(JsonElement value:data.getAsJsonArray("streams")){
                JsonObject stream=value.getAsJsonObject();
                if(main==null && "video".equals(Util.str(stream,"codec_type","")))main=stream;
                if("audio".equals(Util.str(stream,"codec_type","")))audio=true;
            }
            if(main==null)return null;
            int w=Util.num(main,"width",0),h=Util.num(main,"height",0);
            if(main.has("side_data_list"))for(JsonElement side:main.getAsJsonArray("side_data_list")){
                if(Util.num(side.getAsJsonObject(),"rotation",0)%180!=0){int swap=w;w=h;h=swap;break;}
            }
            double seconds=number(main,"duration"),fps=number(main,"avg_frame_rate");
            if(seconds<=0)seconds=number(data.getAsJsonObject("format"),"duration");
            if(w<=0 || h<=0 || seconds<=0 || seconds>600.05 || fps<=0 || fps>60.001)return null;
            return new Movie(w,h,seconds,fps,audio);
        }
        private static double number(JsonObject source,String key){
            if(source==null || !source.has(key))return 0;
            try{
                String[] q=source.get(key).getAsString().split("/",-1);
                double n=Double.parseDouble(q[0]);
                if(q.length==2)n/=Double.parseDouble(q[1]);
                return q.length<=2 && Double.isFinite(n)?n:0;
            }catch(RuntimeException invalid){return 0;}
        }
        static Movie read(Path file,AtomicBoolean stop)throws Exception{
            List<String> args=new ArrayList<>(Arrays.asList("-of","json","-show_entries",
                    "format=duration:stream=codec_type,width,height,avg_frame_rate,duration:stream_side_data=rotation"));
            Video.input(args,file);
            Movie[] result={null};
            try{
                Video.execute(true,args,stop,5,in->result[0]=parse(JsonParser.parseString(
                        new String(Request.bytes(in,65536),java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject()));
            }catch(IOException | RuntimeException unavailable){
                Video.check(stop);
                return null; // A poster frame is still useful without timing information.
            }
            return result[0];
        }
    }
    BufferedImage frame(Item item,double seconds,AtomicBoolean stop)throws Exception{
        if(!item.movie || !Double.isFinite(seconds) || seconds<0 || seconds>600.05)throw new IOException();
        Path path=verify(item);
        List<String> args=new ArrayList<>();
        if(seconds>0)Collections.addAll(args,"-ss",Video.decimal(seconds));
        Video.input(args,path);
        Collections.addAll(args,"-an","-sn","-frames:v","1","-vf",
            "scale=960:720:force_original_aspect_ratio=decrease","-threads","1","-f","image2pipe","-vcodec","png","pipe:1");
        final BufferedImage[] frame={null};
        Video.execute(false,args,stop,12,in -> frame[0]=ImageIO.read(new ByteArrayInputStream(Request.bytes(in,4<<20))));
        if(frame[0]==null)throw new IOException();
        return frame[0];
    }
    Preview preview(Item item, AtomicBoolean stop) throws Exception {
        Path path=verify(item);
        Video.check(stop);
        if(item.movie){
            BufferedImage image=frame(item,0,stop);
            Movie movie=Movie.read(path,stop);
            return movie==null?new Preview(image,0,0):new Preview(image,movie);
        }
        if(item.size>(128L<<20))throw new IOException();
        try(InputStream in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS);
            MemoryCacheImageInputStream stream=new MemoryCacheImageInputStream(in)){
            ImageReader reader=ImageIO.getImageReadersByFormatName("PNG").next();
            try {
                reader.setInput(stream,true,true);
                int w=reader.getWidth(0), h=reader.getHeight(0);
                if(w<1 || h<1 || w>4096 || h>4096)throw new IOException();
                ImageReadParam param=reader.getDefaultReadParam();
                int sample=Math.max(1,(Math.max(w,h)+1279)/1280);
                param.setSourceSubsampling(sample,sample,0,0);
                Video.check(stop);
                BufferedImage image=reader.read(0,param);
                Video.check(stop);
                return new Preview(image,w,h);
            } finally { reader.dispose(); }
        }
    }
}
