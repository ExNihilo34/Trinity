package trinity;

import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.swing.*;
import static trinity.NativeTheme.*;
import static trinity.Util.*;

/** An explicitly requested, in-memory guide. Never a saved render or a new source. */
final class NativeSubjectPreview {
    private static final int WINDOW=JComponent.WHEN_IN_FOCUSED_WINDOW;
    private final NativeClient client;
    private final String path;
    private final JsonObject initial;
    private final BooleanSupplier current;
    private final IntConsumer commit;
    private JDialog window;
    private boolean closed,waiting,stale;
    private int shownSeed=-1;
    private JsonObject last;

    final JPanel root=panel(new BorderLayout(0,13));
    final JButton apply=button("Use seed",true,this::use);
    final JButton cancel=button("Dismiss",false,this::dismiss);
    final JButton another=button("Another seed",false,this::vary);
    final JButton retry=button("Try again",false,()->load(last));
    final JLabel seedLabel=label("Seed  —",15,MINT,true);
    final JLabel sizeLabel=note("");
    final JTextArea message=new JTextArea(3,1);
    final Guide view=new Guide();
    private final JProgressBar progress=new JProgressBar();
    private final CardLayout cards=new CardLayout();
    private final JPanel stage=panel(cards);

    NativeSubjectPreview(NativeClient client,JsonObject profile,String size,String seed,boolean localAI,
                         BooleanSupplier current,IntConsumer commit){
        this.client=client;this.current=current;this.commit=commit;
        String id=str(profile,"id",""),engine=localAI?"local":"java";
        JsonObject s=profile!=null && profile.has("settings") && profile.get("settings").isJsonObject()
                ?profile.getAsJsonObject("settings"):null;
        if(!id.matches("[a-f0-9]{32}") || !"subject".equals(str(profile,"training","")) ||
                !"text-to-image".equals(str(s,"mode","")) || !engine.equals(str(s,"renderer","")) ||
                !engine.equals(str(s,"route","")))
            throw new Problem(400,"Choose a private subject profile for Java or Local AI on this computer.");
        path="api/profiles/"+id+"/preview";
        initial=request(size,seed);
        root.setOpaque(true);root.setBackground(BG);root.setBorder(inset(18,20));
        JLabel heading=label("Subject preview",22,FG,true);
        heading.setIcon(glyph("layers",22,MINT));heading.setIconTextGap(9);
        JLabel privacy=label("Private  ·  This PC",13,MINT,true);
        privacy.setIcon(glyph("cpu",15,MINT));privacy.setIconTextGap(6);
        JLabel explanation=note(localAI?"Local AI starts with this learned guide before diffusion.":
                "Java uses the learned guide directly, without diffusion.");
        root.add(stack(6,line(heading,privacy,8),explanation),BorderLayout.NORTH);

        JPanel area=surface(new BorderLayout(0,10),SIDE,13);
        JLabel name=label(str(profile,"name","Subject"),14,FG,true);
        sizeLabel.setText("Output  ·  "+size+" px");
        area.add(line(name,sizeLabel,10),BorderLayout.NORTH);
        stage.add(view,"guide");
        JPanel notice=panel(new GridBagLayout());
        message.setName("Guide message");
        message.getAccessibleContext().setAccessibleName("Guide status");
        message.setFont(font(14,false));message.setForeground(SOFT);message.setEditable(false);
        message.setLineWrap(true);message.setWrapStyleWord(true);message.setFocusable(false);
        message.setBorder(null);message.setOpaque(false);
        progress.setUI(new javax.swing.plaf.basic.BasicProgressBarUI());
        progress.setPreferredSize(new Dimension(1,4));progress.setForeground(MINT);
        progress.setBackground(EDGE);progress.setBorderPainted(false);
        progress.getAccessibleContext().setAccessibleName("Preparing the guide");
        JPanel state=panel(new BorderLayout(0,8));
        state.setPreferredSize(new Dimension(334,123));
        state.add(message,BorderLayout.CENTER);state.add(progress,BorderLayout.NORTH);
        state.add(row(0,retry),BorderLayout.SOUTH);
        notice.add(state);
        stage.add(notice,"notice");
        area.add(stage,BorderLayout.CENTER);
        seedLabel.setFont(mono(15));
        another.setIcon(glyph("refresh",14,MINT));another.setFont(font(13,true));another.setBorder(inset(7,10));
        another.setToolTipText("Preview a fresh random seed without changing Studio  ·  Ctrl + R");
        area.add(line(seedLabel,another,8),BorderLayout.SOUTH);
        root.add(area,BorderLayout.CENTER);
        apply.setIcon(glyph("check",16,SIDE));
        apply.setToolTipText("Copy this seed to Studio without starting a render  ·  Ctrl + Enter");
        cancel.setToolTipText("Discard this preview and keep your current settings  ·  Esc");
        JLabel note=note("“Use seed” updates Studio without starting a render.");
        JPanel actions=panel(new BorderLayout(8,0));
        actions.add(cancel,BorderLayout.WEST);actions.add(apply,BorderLayout.EAST);
        root.add(stack(10,note,line(label("No file saved",13,SOFT,true),actions,8)),BorderLayout.SOUTH);
        key(root,WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Dismiss",this::dismiss);
        key(root,WINDOW,KeyStroke.getKeyStroke("control ENTER"),"Use seed",this::use);
        key(root,WINDOW,KeyStroke.getKeyStroke("control R"),"Another seed",this::vary);
        apply.setEnabled(false);another.setEnabled(false);retry.setVisible(false);
        cards.show(stage,"notice");
    }

    static JsonObject request(String size,String seed){
        String sizeError="Choose dimensions from 64 to 1536 pixels in multiples of eight.";
        if(size==null || !size.matches("[0-9]{2,4} × [0-9]{2,4}"))throw new Problem(400,sizeError);
        String[] parts=size.split(" × ");
        int width=Integer.parseInt(parts[0]),height=Integer.parseInt(parts[1]);
        if(!NativeStudio.sizeFits(width,height,false,false,true,1))throw new Problem(400,sizeError);
        JsonObject body=obj("width",width,"height",height);
        if(!seed.trim().isEmpty()){
            try{
                int number=Integer.parseInt(seed.trim());
                if(number<0)throw new NumberFormatException();
                body.addProperty("seed",number);
            }catch(NumberFormatException invalid){
                throw new Problem(400,"Use a whole number from 0 to 2147483647 or leave Seed blank.");
            }
        }
        return body;
    }
    void show(Component owner){
        window=new JDialog(SwingUtilities.getWindowAncestor(owner),"Trinity  ·  Private subject preview",Dialog.ModalityType.APPLICATION_MODAL);
        window.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        window.setContentPane(root);
        window.addWindowListener(new WindowAdapter(){
            @Override public void windowClosing(WindowEvent e){dismiss();}
        });
        Rectangle work=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        window.setMinimumSize(new Dimension(468,440));
        window.setSize(Math.min(718,work.width-32),Math.min(784,work.height-36));
        window.setLocationRelativeTo(owner);
        EventQueue.invokeLater(()->{if(!closed){cancel.requestFocusInWindow();start();}});
        try{window.setVisible(true);}finally{dismiss();}
    }
    void start(){if(last==null)load(initial);}
    private void vary(){
        if(!another.isEnabled())return;
        JsonObject body=initial.deepCopy();body.remove("seed");load(body);
    }
    private boolean valid(){
        if(closed || stale)return false;
        if(current.getAsBoolean())return true;
        stale=true;
        notice("Your Studio settings changed. Dismiss this guide and preview the new settings.",false);
        return false;
    }
    private void load(JsonObject body){
        if(waiting || body==null || !valid())return;
        last=body;waiting=true;
        notice("Preparing your private guide…",false);
        client.async(()->decode(client.post(path,body),body),reply->{
            waiting=false;
            if(!valid()){reply.picture.flush();return;}
            progress.setIndeterminate(false);
            view.picture=reply.picture;
            shownSeed=reply.seed;
            seedLabel.setText("Seed  "+shownSeed);
            view.getAccessibleContext().setAccessibleDescription("Private guide. "+sizeLabel.getText()+". Seed "+shownSeed+".");
            cards.show(stage,"guide");
            another.setEnabled(true);apply.setEnabled(true);
            view.repaint();
        },failure->{
            waiting=false;
            if(valid())notice(NativeClient.compact(failure,126),true);
        });
    }
    private void notice(String reason,boolean canRetry){
        release();
        message.setText(reason);message.setCaretPosition(0);
        message.setForeground(waiting?SOFT:WARN);
        progress.setVisible(waiting);progress.setIndeterminate(waiting);
        retry.setVisible(canRetry);
        cards.show(stage,"notice");
        if(canRetry)retry.requestFocusInWindow();
    }
    private void release(){
        if(view.picture!=null){view.picture.flush();view.picture=null;}
        view.getAccessibleContext().setAccessibleDescription("");
        shownSeed=-1;seedLabel.setText("Seed  —");
        another.setEnabled(false);apply.setEnabled(false);
    }
    private void use(){
        if(!apply.isEnabled() || shownSeed<0 || !valid())return;
        int chosen=shownSeed;
        dismiss();
        commit.accept(chosen);
    }
    void dismiss(){
        if(closed)return;
        closed=true;progress.setIndeterminate(false);
        release();
        if(window!=null)window.dispose();
    }

    static final class Reply {
        final int seed;
        final BufferedImage picture;
        Reply(int seed,BufferedImage picture){this.seed=seed;this.picture=picture;}
    }
    private static Problem invalid(){return new Problem(502,"Trinity could not read this guide. Try another preview.");}
    static Reply decode(JsonObject reply,JsonObject request){
        int w=num(request,"width",-1),h=num(request,"height",-1),seed=num(reply,"seed",-1);
        if(w!=num(reply,"width",-1) || h!=num(reply,"height",-1) || seed<0 ||
                request.has("seed") && seed!=num(request,"seed",-1))throw invalid();
        String encoded=str(reply,"png","");
        if(encoded.length()<44 || encoded.length()>1398104)throw invalid();
        try{
            byte[] bytes=Base64.getDecoder().decode(encoded);
            if(bytes.length>1024*1024)throw invalid();
            // Never let ImageIO create a cache file for private preview pixels.
            try(MemoryCacheImageInputStream stream=new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))){
                if(stream.readLong()!=0x89504e470d0a1a0aL)throw invalid();
                stream.seek(0);
                ImageReader reader=ImageIO.getImageReadersByFormatName("PNG").next();
                try{
                    reader.setInput(stream,true,true);
                    int pw=reader.getWidth(0),ph=reader.getHeight(0);
                    if(pw<1 || ph<1 || pw>480 || ph>480 || Math.abs((long)pw*h-(long)ph*w)>Math.max(w,h))throw invalid();
                    return new Reply(seed,reader.read(0));
                }finally{reader.dispose();}
            }
        }catch(IOException | IllegalArgumentException bad){throw invalid();}
    }
    static final class Guide extends JPanel {
        BufferedImage picture;
        Guide(){
            setOpaque(false);
            getAccessibleContext().setAccessibleName("Learned subject guide");
        }
        @Override protected void paintComponent(Graphics graphics){
            super.paintComponent(graphics);
            Graphics2D g=smooth(graphics);
            try{
                int w=getWidth(),h=getHeight();
                g.setColor(BG);g.fillRoundRect(0,0,w,h,14,14);
                if(picture==null || w<20 || h<20)return;
                double scale=Math.min(1,Math.min((w-16.0)/picture.getWidth(),(h-16.0)/picture.getHeight()));
                int width=Math.max(1,(int)Math.round(scale*picture.getWidth()));
                int height=Math.max(1,(int)Math.round(scale*picture.getHeight()));
                int x=(w-width)/2,y=(h-height)/2;
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.drawImage(picture,x,y,width,height,null);
                g.setColor(EDGE);g.drawRect(x-1,y-1,width+1,height+1);
                g.setColor(MINT);
                for(int ix:new int[]{0,1})for(int iy:new int[]{0,1}){
                    int a=x-4+ix*(width+7),b=y-4+iy*(height+7);
                    g.drawLine(a,b,a+(1-ix*2)*8,b);g.drawLine(a,b,a,b+(1-iy*2)*8);
                }
            }finally{g.dispose();}
        }
    }
}
