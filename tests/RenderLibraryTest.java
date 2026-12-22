package trinity;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import javax.imageio.ImageIO;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class RenderLibraryTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void layout(Container c){
        c.doLayout();
        for(Component v:c.getComponents())if(v instanceof Container)layout((Container)v);
    }
    private static void render(NativeLibrary lib,Path file) throws IOException{
        lib.root.setSize(992,590);
        layout(lib.root);layout(lib.root);
        BufferedImage shot=new BufferedImage(992,590,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=shot.createGraphics();
        try {lib.root.printAll(g);} finally {g.dispose();}
        ImageIO.write(shot,"png",file.toFile());
    }
    public static void main(String[] args)throws Exception {
        Path dir=Files.createTempDirectory("trinity-gallery-");
        try(NativeClient client=new NativeClient("http://127.0.0.1:1/")){
            Path out=Files.createDirectory(dir.resolve("output"));
            Path image=out.resolve("Trinity-0123456789abcdef0123456789abcdef-1.png");
            Path movie=out.resolve("Trinity-abcdef0123456789abcdef0123456789-1.mp4");
            Files.copy(Paths.get("examples","sd-landscape.png"),image);
            Files.copy(Paths.get("examples","image-to-video.mp4"),movie);
            Files.write(out.resolve("personal.png"),new byte[]{1});
            Files.createDirectory(out.resolve("Trinity-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-1.png"));
            Files.setLastModifiedTime(movie,FileTime.fromMillis(1672531200000L));
            RenderLibrary store=new RenderLibrary(dir);
            java.util.List<RenderLibrary.Item> items=store.scan();
            check(items.size()==2 && !items.get(0).movie && items.get(1).movie);
            check(items.get(0).id.equals("0123456789abcdef0123456789abcdef"));
            check(items.get(1).matches("ABCDEF",2,false) && !items.get(0).matches("",3,false));
            check(store.preview(items.get(1),new AtomicBoolean()).getWidth()>0);
            check(store.preview(items.get(0),new AtomicBoolean()).getWidth()==512);
            try{store.preview(items.get(0),new AtomicBoolean(true));throw new AssertionError();}
            catch(Problem p){check(p.code==409);}
            check(store.toggle(items.get(0)));
            RenderLibrary reopen=new RenderLibrary(dir);
            check(reopen.starred(reopen.scan().get(0)));
            Path favorites=dir.resolve("library-stars.json");
            check(!new String(Files.readAllBytes(favorites),UTF_8).contains("Trinity-"));
            NativeLibrary[] browser=new NativeLibrary[1];
            SwingUtilities.invokeAndWait(()->{
                NativeLibrary lib=browser[0]=new NativeLibrary(client,dir,(p,m)->{throw new AssertionError();});
                lib.setItems(items);
                check(lib.list.getModel().getSize()==2);
                lib.filter.setSelectedIndex(2);
                check(lib.list.getModel().getSize()==1 && lib.list.getSelectedValue().movie);
                lib.query.setText("unknown");
                check(lib.list.isSelectionEmpty());
                lib.filter.setSelectedIndex(0);lib.query.setText("");
                check(lib.list.getModel().getSize()==2);
            });
            if(args.length==1)Thread.sleep(700);
            SwingUtilities.invokeAndWait(()->{
                try {if(args.length==1)render(browser[0],Paths.get(args[0]));}
                catch(IOException ex){throw new AssertionError(ex);}
                finally{browser[0].close();}
            });
            Files.write(favorites,"broken".getBytes(UTF_8));
            check(store.scan().size()==2 && !store.editable());
            try{store.toggle(items.get(0));throw new AssertionError();}catch(Problem expected){}
            check("broken".equals(new String(Files.readAllBytes(favorites),UTF_8)));
            Files.write(image,new byte[]{0});
            try{store.verify(items.get(0));throw new AssertionError();}catch(Problem expected){}
            check(Files.size(out.resolve("personal.png"))==1);
            System.out.println("Library order, filters, stars, still and movie previews, stale files and recovery passed.");
        } finally {
            try(java.util.stream.Stream<Path> paths=Files.walk(dir)){
                for(Path p:paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
    }
}
