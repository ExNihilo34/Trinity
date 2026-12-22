
package trinity;

import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javax.swing.*;

import static trinity.NativeTheme.*;
import static trinity.Util.*;

/** Export a new copy. The render and all its editable originals are left intact. */
final class HighResolution {
    private static final AtomicBoolean occupied=new AtomicBoolean();
    // Read and written only on the event thread, including SwingWorker.done().
    private static HighResolution exporting;
    static boolean showActiveExport(){
        if(exporting==null)return false;
        exporting.panel.toFront();
        JOptionPane.showMessageDialog(exporting.panel,
                "Please finish or cancel this export before closing Trinity.",
                "Export in progress",JOptionPane.INFORMATION_MESSAGE);
        return true;
    }
    private final NativeClient client;
    private final String id;
    private final boolean video;
    private final JDialog panel;
    private final JComboBox<String> size;
    private final JComboBox<String> quality;
    private final JCheckBox sharpen=new JCheckBox("Light sharpening after scaling",false);
    private final JLabel status=note("Choose a size. The original stays in Output folder.");
    private final JProgressBar progress=new JProgressBar();
    private final AtomicBoolean cancel=new AtomicBoolean();
    private final JButton save=button("Export…",true,this::save);
    private final JButton stop=button("Close",false,this::stop);
    private boolean running;
    static void open(Component parent,NativeClient client,String id,boolean video){
        if(!id.matches("[a-f0-9]{32}"))return;
        new HighResolution(parent,client,id,video).panel.setVisible(true);
    }
    private HighResolution(Component parent,NativeClient client,String id,boolean video){
        this.client=client;this.id=id;this.video=video;
        size=choice("Long edge",video?new String[]{"HD  ·  1920 px","4K  ·  3840 px","8K  ·  7680 px"}:
                new String[]{"HD  ·  1920 px","4K  ·  3840 px","8K  ·  7680 px","16K  ·  15360 px"});
        size.setSelectedIndex(1);
        quality=choice("Quality",video?new String[]{"High  ·  CRF 17","Very high  ·  CRF 13","Master  ·  lossless H.264"}:
                new String[]{"Lossless PNG"});
        if(video)quality.setSelectedIndex(1);
        quality.setEnabled(video);
        panel=new JDialog(SwingUtilities.getWindowAncestor(parent),"Trinity  ·  High-resolution export",Dialog.ModalityType.MODELESS);
        panel.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        panel.addWindowListener(new WindowAdapter(){public void windowClosing(WindowEvent e){stop();}});
        JPanel body=panel(new BorderLayout(0,16));body.setBackground(BG);body.setOpaque(true);body.setBorder(inset(21,24));
        JLabel heading=label(video?"Export movie":"Export picture",23,FG,true);
        heading.setIcon(glyph("download",21,MINT));heading.setIconTextGap(10);body.add(heading,BorderLayout.NORTH);
        sharpen.setOpaque(false);sharpen.setForeground(FG);sharpen.setFont(font(14,false));
        progress.setForeground(MINT);progress.setBackground(PANEL);
        body.add(stack(9,label("Target long edge",14,FG,true),size,label("Output quality",14,FG,true),quality,sharpen,
            note("Lanczos scaling preserves proportions. Enlarging an image cannot recover missing detail."),
            note(video?"8K is capped at 33.2 megapixels. Master files are large and need a compatible player.":
                    "16K uses more memory and storage. Select a smaller size for quicker exports."),
            progress,status));
        body.add(line(note(video?"MP4   /   Source frame rate and audio":"PNG   /   Lossless color"),row(7,stop,save),6),BorderLayout.SOUTH);
        panel.setContentPane(body);panel.pack();panel.setSize(Math.max(630,panel.getWidth()),Math.max(420,panel.getHeight()));
        panel.setLocationRelativeTo(parent);
    }
    private void stop(){
        if(!running){panel.dispose();return;}
        cancel.set(true);stop.setEnabled(false);status.setText("Stopping export…");
    }
    private void change(boolean active){
        running=active;save.setEnabled(!active);size.setEnabled(!active);quality.setEnabled(video&&!active);
        sharpen.setEnabled(!active);stop.setEnabled(true);stop.setText(active?"Cancel":"Close");progress.setIndeterminate(active);
    }
    private void save(){
        if(running)return;
        final int edge=1920<<size.getSelectedIndex(),level=quality.getSelectedIndex();
        final boolean detail=sharpen.isSelected();
        String ext=video?".mp4":".png";
        FileDialog dialog=new FileDialog(panel,"Save high-resolution copy",FileDialog.SAVE);
        dialog.setFile("Trinity-"+id.substring(0,8)+"-"+edge+ext);dialog.setVisible(true);
        String file=dialog.getFile();String dir=dialog.getDirectory();dialog.dispose();
        if(file==null||dir==null)return;
        Path target=Paths.get(dir,file.toLowerCase(Locale.ROOT).endsWith(ext)?file:file+ext);
        try{NativeClient.local(target);}catch(Problem issue){status.setText(issue.getMessage());return;}
        if(Files.exists(target,LinkOption.NOFOLLOW_LINKS)){status.setText("Choose a new filename to keep the existing file.");return;}
        if(!occupied.compareAndSet(false,true)){status.setText("Finish the other export first.");return;}
        exporting=this;
        cancel.set(false);change(true);status.setText("Preparing your original…");
        new SwingWorker<String,String>(){
            protected String doInBackground()throws Exception{
                Path scratch=Files.createTempDirectory(target.getParent(),"trinity-export-");
                Path source=scratch.resolve("source"+ext);
                try{
                    client.save(id,0,video,source,false);
                    return encode(source,target,video,edge,level,detail,cancel,info->publish(info));
                }finally{Files.deleteIfExists(source);Files.deleteIfExists(scratch);}
            }
            protected void process(List<String> messages){if(!messages.isEmpty())status.setText(messages.get(messages.size()-1));}
            protected void done(){
                exporting=null;occupied.set(false);change(false);
                try{status.setText("Saved  ·  "+get());}
                catch(Exception e){status.setText(cancel.get()?"Export stopped. Original kept.":e.getCause() instanceof Problem?
                        e.getCause().getMessage():"Could not export. Check free space and folder permissions.");}
            }
        }.execute();
    }
    static int[] dimensions(int w,int h,int target,boolean video){
        if(w<=0||h<=0||target<64||target>(video?7680:15360))throw new Problem(400,"Choose a supported size.");
        double factor=target/(double)Math.max(w,h);
        if(video)factor=Math.min(factor,Math.sqrt(33177600d/w/h));
        int unit=video?2:1;
        return new int[]{Math.max(unit,(int)Math.floor(w*factor/unit+1e-7)*unit),Math.max(unit,(int)Math.floor(h*factor/unit+1e-7)*unit)};
    }
    static String encode(Path source,Path target,boolean video,int edge,int quality,boolean sharpen,AtomicBoolean stop,Consumer<String> note)throws Exception{
        Video.check(stop);NativeClient.local(target);
        if(Files.exists(target,LinkOption.NOFOLLOW_LINKS))throw new Problem(409,"Choose a new filename.");
        int w,h;
        if(video){
            JsonObject info=Video.probe(source,false);w=num(info,"width",0);h=num(info,"height",0);
        }else{
            try(DataInputStream data=new DataInputStream(Files.newInputStream(source))){
                if(data.readLong()!=0x89504e470d0a1a0aL || data.readInt()!=13 || data.readInt()!=0x49484452)throw new IOException();
                w=data.readInt();h=data.readInt();if(w<1||h<1||(long)w*h>25000000L)throw new IOException();
            }
        }
        int[] dims=dimensions(w,h,edge,video);
        String label=dims[0]+" × "+dims[1];
        long budget=video?1024L<<20:(long)dims[0]*dims[1]*5;
        FileStore store=Files.getFileStore(target.getParent());
        if(store.getUsableSpace()<budget+(256L<<20))throw new Problem(507,"Free more storage or choose a smaller size.");
        Path temp=Files.createTempDirectory(target.getParent(),"trinity-encoding-");
        Path encoded=temp.resolve(video?"movie.mp4":"still.png");
        try{
            List<String> cmd=new ArrayList<>(Arrays.asList("-max_alloc","1500000000","-filter_threads","3","-nostats","-progress","pipe:1"));
            if(video)Video.input(cmd,source);
            else Collections.addAll(cmd,"-protocol_whitelist","file","-f","png_pipe","-max_pixels","25000000","-i",source.toString());
            String filter="scale="+dims[0]+":"+dims[1]+":flags=lanczos+accurate_rnd+full_chroma_int,setsar=1";
            if(sharpen)filter+=",unsharp=5:5:0.32:5:5:0";
            Collections.addAll(cmd,"-map","0:v:0","-map_metadata","-1","-vf",filter);
            if(video)Collections.addAll(cmd,"-map","0:a:0?","-c:a","copy","-c:v","libx264","-threads","4",
                    "-preset","medium","-crf",quality==2?"0":quality==1?"13":"17","-pix_fmt","yuv420p",
                    "-x264-params","rc-lookahead=4:ref=2:bframes=2:sync-lookahead=1","-fps_mode","passthrough","-movflags","+faststart");
            else Collections.addAll(cmd,"-threads","2","-frames:v","1","-c:v","png","-compression_level","6","-update","1");
            cmd.add(encoded.toString());note.accept("Encoding "+label+"…");
            Video.execute(false,cmd,stop,14400,in->{
                BufferedReader r=new BufferedReader(new InputStreamReader(in,"US-ASCII"));
                for(String line;(line=r.readLine())!=null;){
                    if(line.startsWith("frame="))note.accept("Encoding "+label+"  ·  frame "+line.substring(6).trim());
                    if(store.getUsableSpace()<(256L<<20))throw new Problem(507,"Export stopped to protect remaining disk space.");
                }
            });
            Video.check(stop);
            if(!Files.isRegularFile(encoded,LinkOption.NOFOLLOW_LINKS)||Files.size(encoded)<40)throw new IOException();
            Files.move(encoded,target);return label;
        }finally{Files.deleteIfExists(encoded);Files.deleteIfExists(temp);}
    }
}
