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
    private static void awaitEnabled(JButton button)throws Exception{
        AtomicBoolean ready=new AtomicBoolean();
        long until=System.nanoTime()+10000000000L;
        while(System.nanoTime()<until){
            SwingUtilities.invokeAndWait(()->ready.set(button.isEnabled()));
            if(ready.get())return;
            Thread.sleep(25);
        }
        throw new AssertionError("Preview timed out");
    }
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
            Path active=Files.createDirectory(dir.resolve("Trinity-v2.26.0"));
            for(String name:new String[]{"Trinity-v2.8.0","Trinity-v2.10.0","Trinity-vwork","Trinity-v2.4.0-beta"}){
                Path version=Files.createDirectories(dir.resolve(name).resolve("output"));
                Files.copy(image,version.resolve(image.getFileName()));
            }
            Files.createDirectories(dir.resolve("Trinity-v2.7.0/output"));
            java.util.List<Path> versions=RenderLibrary.versions(active);
            check(versions.size()==2 && versions.get(0).endsWith("Trinity-v2.10.0"));
            RenderLibrary old=new RenderLibrary(versions.get(0),true);
            check(!old.editable() && old.scan().size()==1);
            try{old.toggle(old.scan().get(0));throw new AssertionError();}catch(Problem expected){check(expected.code==409);}
            check(!Files.exists(versions.get(0).resolve("library-stars.json")));
            Files.copy(Paths.get("examples","image-to-video.mp4"),movie);
            Files.write(out.resolve("personal.png"),new byte[]{1});
            Files.createDirectory(out.resolve("Trinity-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-1.png"));
            Files.setLastModifiedTime(movie,FileTime.fromMillis(1672531200000L));
            RenderLibrary store=new RenderLibrary(dir);
            java.util.List<RenderLibrary.Item> items=store.scan();
            check(items.size()==2 && !items.get(0).movie && items.get(1).movie);
            check(items.get(0).id.equals("0123456789abcdef0123456789abcdef"));
            check(items.get(1).matches("ABCDEF",2,false) && !items.get(0).matches("",3,false));
            check(items.get(1).matches("mp4   VIDEO abcdef",0,false) && items.get(1).matches("video 202",0,false));
            check(!items.get(0).matches("png video",0,false));
            RenderLibrary.Preview frame=store.preview(items.get(1),new AtomicBoolean());
            check(frame.image.getWidth()>0 && frame.details(items.get(1)).contains("640 × 400"));
            check(frame.movie.audio && frame.movie.fps==12 && frame.movie.seconds==3);
            BufferedImage end=store.frame(items.get(1),35.0/12,new AtomicBoolean());
            check(end.getWidth()==frame.image.getWidth() && end.getHeight()==frame.image.getHeight());
            boolean changed=false;
            for(int x=5;x<end.getWidth();x+=13)if(end.getRGB(x,24)!=frame.image.getRGB(x,24))changed=true;
            check(changed);
            try{store.frame(items.get(1),Double.NaN,new AtomicBoolean());throw new AssertionError();}
            catch(IOException expected){}
            com.google.gson.JsonObject meta=Util.obj("streams",Arrays.asList(Util.obj("codec_type","video",
                "width",1920,"height",1080,"avg_frame_rate","30000/1001","side_data_list",Arrays.asList(Util.obj("rotation",-90)))),
                "format",Util.obj("duration","2.5"));
            RenderLibrary.Movie rotated=RenderLibrary.Movie.parse(meta);
            check(rotated.width==1080 && rotated.height==1920 && rotated.summary().contains("29.97 fps") && !rotated.audio);
            meta.getAsJsonObject("format").addProperty("duration","NaN");check(RenderLibrary.Movie.parse(meta)==null);
            check(store.preview(items.get(0),new AtomicBoolean()).image.getWidth()==512);
            try{store.preview(items.get(0),new AtomicBoolean(true));throw new AssertionError();}
            catch(Problem p){check(p.code==409);}
            check(store.toggle(items.get(0)));
            RenderLibrary reopen=new RenderLibrary(dir);
            check(reopen.starred(reopen.scan().get(0)));
            Path favorites=dir.resolve("library-stars.json");
            check(!new String(Files.readAllBytes(favorites),UTF_8).contains("Trinity-"));
            NativeLibrary[] browser=new NativeLibrary[1];
            SwingUtilities.invokeAndWait(()->{
                NativeLibrary lib=browser[0]=new NativeLibrary(client,dir,(p,m,local)->{throw new AssertionError();});
                if(!lib.localOnly.isSelected())throw new AssertionError("Library files must start private");
                int[] paints={0};
                ListCellRenderer<? super RenderLibrary.Item> cell=lib.list.getCellRenderer();
                lib.list.setCellRenderer((l,v,i,s,f)->{paints[0]++;return cell.getListCellRendererComponent(l,v,i,s,f);});
                lib.setItems(Collections.nCopies(10000,items.get(0)));
                lib.list.getPreferredSize();
                check(lib.list.getModel().getSize()==10000 && paints[0]<30);
                lib.list.setCellRenderer(cell);
                lib.setItems(items);
                check(lib.list.getModel().getSize()==2);
                check(lib.localOnly.isEnabled() && lib.localOnly.isSelected());
                lib.localOnly.doClick(0);
                check(!lib.localOnly.isSelected());
                lib.order.setSelectedIndex(1);
                check(!lib.localOnly.isSelected());
                lib.list.setSelectedIndex(0);
                check(lib.localOnly.isSelected());
                lib.localOnly.doClick(0);
                lib.list.setSelectedIndex(1);
                check(lib.localOnly.isSelected());
                check(lib.list.getModel().getElementAt(0).movie && !lib.list.getSelectedValue().movie);
                lib.order.setSelectedIndex(2);
                check(lib.list.getModel().getElementAt(0).size>=lib.list.getModel().getElementAt(1).size);
                lib.order.setSelectedIndex(3);
                check(lib.list.getModel().getElementAt(0).size<=lib.list.getModel().getElementAt(1).size);
                lib.query.setText("mp4  abcdef");check(lib.list.getModel().getSize()==1);
                lib.query.setText("");lib.order.setSelectedIndex(0);
                lib.filter.setSelectedIndex(2);
                check(lib.list.getModel().getSize()==1 && lib.list.getSelectedValue().movie);
                lib.localOnly.doClick(0);
                lib.query.setText("unknown");
                check(lib.list.isSelectionEmpty() && lib.localOnly.isSelected() && !lib.localOnly.isEnabled());
                lib.filter.setSelectedIndex(0);lib.query.setText("");
                check(lib.list.getModel().getSize()==2);
            });
            NativeLibrary lib=browser[0];
            awaitEnabled(lib.pin);
            java.util.concurrent.CountDownLatch loaded=new java.util.concurrent.CountDownLatch(1);
            SwingUtilities.invokeAndWait(()->{
                lib.seek.addChangeListener(e->{if(lib.seek.getMaximum()==35)loaded.countDown();});
                lib.filter.setSelectedIndex(2);
            });
            check(loaded.await(12,java.util.concurrent.TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(()->{
                lib.seek.setValue(12);
                check(lib.clock.getText().equals("1.00 s"));
                lib.seek.setValue(35);
                check(lib.clock.getText().equals("2.92 s"));
                lib.filter.setSelectedIndex(0);lib.list.setSelectedIndex(0);
            });
            awaitEnabled(lib.pin);
            SwingUtilities.invokeAndWait(()->{
                lib.order.setSelectedIndex(1);
                lib.query.setText("012345");
                check(lib.pin.isEnabled() && lib.detail.getText().contains("512 × "));
                lib.query.setText("");lib.order.setSelectedIndex(0);
                lib.pin.doClick(0);
                check(!lib.compare.isEnabled() && lib.pin.getText().startsWith("Clear A"));
                lib.filter.setSelectedIndex(2);
                check(!lib.compare.isEnabled() && lib.pin.isEnabled());
                lib.filter.setSelectedIndex(0);
                lib.list.setSelectedIndex(0);
            });
            Path second=out.resolve("Trinity-56789abcdef0123456789abcdef01234-1.png");
            ImageIO.write(new BufferedImage(3001,607,BufferedImage.TYPE_INT_RGB),"png",second.toFile());
            java.util.List<RenderLibrary.Item> expanded=store.scan();
            for(RenderLibrary.Item item:expanded)if(item.path.equals(second)){
                RenderLibrary.Preview pic=store.preview(item,new AtomicBoolean());
                check(pic.width==3001 && pic.height==607 && pic.image.getWidth()<=1280);
            }
            SwingUtilities.invokeAndWait(()->{
                lib.setItems(expanded);
                for(int i=0;i<expanded.size();i++)if(expanded.get(i).path.equals(second))lib.list.setSelectedIndex(i);
                check(!lib.compare.isEnabled());
            });
            awaitEnabled(lib.compare);
            SwingUtilities.invokeAndWait(()->{
                check(lib.detail.getText().contains("3001 × 607"));
                lib.pin.doClick(0);
                check(!lib.compare.isEnabled() && lib.pin.getText().equals("Pin as A"));
                lib.setItems(items);lib.list.setSelectedIndex(0);
            });
            Files.delete(second);
            awaitEnabled(lib.pin);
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
