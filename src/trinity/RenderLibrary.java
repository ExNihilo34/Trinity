package trinity;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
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
    private volatile Set<String> stars = Collections.emptySet();
    private volatile boolean canWrite = true;

    static final class Item {
        final Path path;
        final String id, date;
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
        }
        String type(){ return movie ? "Video" : "Image"; }
        String description() {
            String length=size<1048576 ? Math.max(1,(size+1023)/1024)+" KB" :
                String.format(Locale.ROOT,"%.1f MB",size/1048576.0);
            return (movie ? "MP4" : "PNG")+"   ·   "+length+"   ·   "+id.substring(0,8);
        }
        boolean matches(String query, int filter, boolean starred) {
            if ((filter==1 && movie) || (filter==2 && !movie) || (filter==3 && !starred)) return false;
            return (date+" "+type()+" "+path.getFileName()).toLowerCase(Locale.ROOT)
                .contains(query.trim().toLowerCase(Locale.ROOT));
        }
    }

    RenderLibrary(Path home) {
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
        items.sort(Comparator.comparingLong((Item item)->item.modified).reversed().thenComparing(item->item.id));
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
    boolean editable(){return canWrite;}
    boolean starred(Item item){return stars.contains(item.id);}
    synchronized boolean toggle(Item item) throws IOException {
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
    BufferedImage preview(Item item, AtomicBoolean stop) throws Exception {
        Path path=verify(item);
        Video.check(stop);
        if(item.movie){
            List<String> args=new ArrayList<>();
            Video.input(args,path);
            Collections.addAll(args,"-an","-sn","-frames:v","1","-vf",
                "scale=960:720:force_original_aspect_ratio=decrease","-threads","1","-f","image2pipe","-vcodec","png","pipe:1");
            final BufferedImage[] frame={null};
            Video.execute(false,args,stop,12,in -> frame[0]=ImageIO.read(new ByteArrayInputStream(Request.bytes(in,4<<20))));
            if(frame[0]==null)throw new IOException();
            return frame[0];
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
                return reader.read(0,param);
            } finally { reader.dispose(); }
        }
    }
}
