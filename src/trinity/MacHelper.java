package trinity;

import com.google.gson.*;
import java.awt.*;
import java.awt.event.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.*;
import static trinity.NativeTheme.*;
import static trinity.Util.*;

/** Standalone Mac UI. Does not create a Trinity desktop, Studio session or local browser server. */
public final class MacHelper {
    private static final String NAME="Trinity Helper v"+Trinity.VERSION;
    private final WorkerPool pool;
    private final AtomicBoolean closing=new AtomicBoolean();
    final JPanel root=new JPanel(new BorderLayout(0,16));
    private final JLabel sharing=label("Sharing is off",19,FG,true);
    private final JLabel details=note("No helper server is listening.");
    private final JLabel renderer=label("Checking this Mac’s ComfyUI…",15,SOFT,true);
    private final JButton check=button("Check again",false,this::probe);
    private final JButton computers=button("Computers",true,this::computers);
    private final Timer clock=new Timer(2000,e->refresh());
    private boolean polling;

    MacHelper(WorkerPool pool){
        this.pool=pool;
        root.setBackground(BG);root.setBorder(inset(22,24));
        JLabel brand=label("Trinity Helper",24,FG,true);
        brand.setIcon(new ImageIcon(mark(42)));brand.setIconTextGap(14);
        root.add(line(brand,note("Mac   ·   v"+Trinity.VERSION),12),BorderLayout.NORTH);
        computers.setIcon(glyph("monitor",17,SIDE));
        check.setIcon(glyph("refresh",15,MINT));
        JPanel card=surface(new BorderLayout(0,12),SIDE,16);
        card.add(line(stack(4,sharing,details),computers,14),BorderLayout.NORTH);
        card.add(line(stack(4,renderer,note("SDXL Base 1.0   ·   127.0.0.1:8188")),check,14),BorderLayout.SOUTH);
        root.add(card,BorderLayout.CENTER);
        root.add(stack(6,label("Before sharing",15,MINT,true),
                note("Approve only the Tailscale address shown on your other computer."),
                note("ComfyUI may keep input pictures, output images and prompt metadata."),
                note("Closing this helper ends sharing. Your own ComfyUI stays open.")),BorderLayout.SOUTH);
    }
    private void computers(){WorkerWindow.open(root,this::refresh);}

    private void refresh(){
        if(closing.get() || polling)return;
        polling=true;
        new SwingWorker<JsonObject,Void>(){
            protected JsonObject doInBackground(){return pool.status();}
            protected void done(){
                polling=false;
                if(closing.get())return;
                try{
                    JsonObject status=get();
                    boolean active=!str(status,"address","").isEmpty();
                    int waiting=0;
                    for(JsonElement p:status.getAsJsonArray("peers"))
                        if("pending".equals(str(p.getAsJsonObject(),"state","")))waiting++;
                    sharing.setForeground(active?MINT:FG);
                    sharing.setText(!active?"Sharing is off":bool(status,"busy",false)?"Rendering a request":"Sharing is on");
                    details.setText(!active?"No helper server is listening.":waiting>0?
                            "Open Computers to review pending requests.":num(status,"minutes",0)+" min left   ·   "+str(status,"address",""));
                }catch(Exception e){
                    sharing.setText("Check sharing in Computers");
                    sharing.setForeground(WARN);details.setText("Could not read the sharing status.");
                }
            }
        }.execute();
    }
    // Report only what the UI needs. Never display the full model list, history, device names or file paths.
    static String checkRenderer(JsonObject state){
        JsonObject engine=state.getAsJsonObject("engine");
        if(!bool(engine,"online",false))return "Start ComfyUI on this Mac";
        boolean found=false,text=false,edit=false;
        for(JsonElement name:engine.getAsJsonArray("checkpoints"))
            if(WorkerPool.SDXL.equals(name.getAsString()))found=true;
        if(!found)return "SDXL Base 1.0 is missing";
        for(JsonElement row:state.getAsJsonArray("workflows")){
            JsonObject entry=row.getAsJsonObject();
            if(!bool(entry,"ready",false))continue;
            if("text-to-image".equals(str(entry,"mode","")))text=true;
            if("image-to-image".equals(str(entry,"mode","")))edit=true;
        }
        return text && edit?"":"Check ComfyUI’s built-in image nodes";
    }
    private static String probeMessage(){
        try{return checkRenderer(Comfy.health());}
        catch(RuntimeException e){return "Unable to check ComfyUI";}
    }
    private void probe(){
        if(closing.get() || !check.isEnabled())return;
        check.setEnabled(false);renderer.setText("Checking this Mac’s ComfyUI…");renderer.setForeground(SOFT);
        new SwingWorker<String,Void>(){
            protected String doInBackground(){return probeMessage();}
            protected void done(){
                if(closing.get())return;
                check.setEnabled(true);
                String issue;
                try{issue=get();}catch(Exception e){issue="Unable to check ComfyUI";}
                renderer.setText(issue.isEmpty()?"ComfyUI and SDXL detected":issue);
                renderer.setForeground(issue.isEmpty()?MINT:WARN);
            }
        }.execute();
    }
    private void open(){
        JFrame frame=new JFrame(NAME);
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.setIconImage(mark(80));frame.setContentPane(root);
        frame.addWindowListener(new WindowAdapter(){
            public void windowClosing(WindowEvent event){
                if(!closing.compareAndSet(false,true))return;
                clock.stop();frame.dispose();
                new Thread(()->{
                    pool.close();
                    // Give an interrupted request time to cancel its own ComfyUI job and discard temporary files.
                    for(int i=0;i<40 && bool(pool.status(),"busy",false);i++){
                        try{Thread.sleep(100);}catch(InterruptedException e){Thread.currentThread().interrupt();break;}
                    }
                    System.exit(0);
                },"Trinity helper shutdown").start();
            }
        });
        frame.pack();
        Dimension size=frame.getSize();
        frame.setSize(Math.max(624,size.width),size.height+8);
        frame.setMinimumSize(frame.getSize());frame.setLocationRelativeTo(null);
        frame.setVisible(true);clock.start();probe();
    }
    public static void main(String[] args){
        String version=System.getProperty("java.version","");
        String arch=System.getProperty("os.arch","");
        if(!"64".equals(System.getProperty("sun.arch.data.model",arch.contains("64")?"64":""))){
            System.err.println("Use a 64-bit Java runtime.");System.exit(2);
        }
        System.setProperty("trinity.comfyPort","8188");
        if(args.length==1 && "--check-runtime".equals(args[0])){
            System.out.println(NAME+" | Java "+version+" | "+arch+" | 64-bit");return;
        }
        if(args.length==1 && "--check-comfy".equals(args[0])){
            String message=probeMessage();
            if(!message.isEmpty()){System.err.println(message);System.exit(3);}
            System.out.println("ComfyUI and SDXL detected. Sharing is off.");return;
        }
        if(args.length!=0 || !System.getProperty("os.name","").startsWith("Mac") || GraphicsEnvironment.isHeadless()){
            System.err.println("Open "+NAME+" from the Mac desktop.");System.exit(2);
        }
        WorkerPool workers=WorkerPool.instance();
        Runtime.getRuntime().addShutdownHook(new Thread(workers::close,"Trinity helper cleanup"));
        EventQueue.invokeLater(()->{dialogs();new MacHelper(workers).open();});
    }
}
