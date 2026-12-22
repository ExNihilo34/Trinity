package trinity;

import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.Base64;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.swing.*;
import static trinity.NativeTheme.*;
import static trinity.Util.*;

/** Compare a fixed synthetic sample before and after local color transfer. */
final class NativeColorPreview {
    private static final int WIDTH=384,HEIGHT=240,WINDOW=JComponent.WHEN_IN_FOCUSED_WINDOW;
    private final NativeClient client;
    private final String path;
    private final BooleanSupplier current;
    private final IntConsumer commit;
    private JDialog window;
    private boolean closed,waiting,stale,started;
    private int shown=-1;
    private final Timer delay=new Timer(180,e->load());
    private final BufferedImage before=new BufferedImage(WIDTH,HEIGHT,BufferedImage.TYPE_INT_RGB);
    private final BufferedImage after=new BufferedImage(WIDTH,HEIGHT,BufferedImage.TYPE_INT_RGB);
    final NativeCompare.Divider view=new NativeCompare.Divider(before,after);
    final JPanel root=panel(new BorderLayout(0,12));
    final JSlider mix=new JSlider(0,100);
    final JButton apply=button("Use mix",true,this::use);
    final JButton cancel=button("Cancel",false,this::dismiss);
    final JButton retry=button("Retry",false,this::load);
    final JLabel percent=label("",16,MINT,true);
    final JLabel state=note("Preparing sample…");
    private final JTextArea message=text("Color preview status",3);
    private final CardLayout cards=new CardLayout();
    private final JPanel stage=panel(cards);

    NativeColorPreview(NativeClient client,JsonObject profile,int initial,BooleanSupplier current,IntConsumer commit){
        this.client=client;this.current=current;this.commit=commit;
        String id=str(profile,"id","");
        if(!id.matches("[a-f0-9]{32}") || !"color".equals(str(profile,"training","")) ||
                !bool(profile,"trained",false) || !profile.has("settings") || !profile.get("settings").isJsonObject() ||
                !str(profile.getAsJsonObject("settings"),"mode","").matches("text-to-image|image-to-image") ||
                initial<0 || initial>100)throw new Problem(400,"Choose a trained color profile for a still image.");
        path="api/profiles/"+id+"/preview";
        root.setOpaque(true);root.setBackground(BG);root.setBorder(inset(16,18));
        JLabel title=label("Color preview",22,FG,true);
        title.setIcon(glyph("layers",21,MINT));title.setIconTextGap(8);
        String name=str(profile,"name","Color profile");
        title.setToolTipText("Profile  ·  "+name);
        JLabel identity=label(NativeClient.compact(name,27),13,MINT,true);
        identity.setToolTipText("Profile  ·  "+name);
        JPanel heading=panel(new BorderLayout(8,0));
        identity.setHorizontalAlignment(SwingConstants.RIGHT);
        heading.add(title,BorderLayout.WEST);heading.add(identity,BorderLayout.CENTER);
        root.add(stack(5,heading,note("Built-in sample  ·  Drag the divider or use the arrow keys.")),BorderLayout.NORTH);

        JPanel area=surface(new BorderLayout(0,7),SIDE,10);
        view.getAccessibleContext().setAccessibleName("Original sample on the left, trained colors on the right");
        stage.add(view,"sample");
        JPanel busy=panel(new GridBagLayout());
        message.setFont(font(14,false));message.setBorder(null);message.setEditable(false);
        message.setOpaque(false);message.setFocusable(false);
        JPanel note=panel(new BorderLayout(0,7));
        note.setPreferredSize(new Dimension(318,92));note.add(message,BorderLayout.CENTER);
        retry.setBorder(inset(6,12));retry.setFont(font(13,true));
        note.add(row(0,retry),BorderLayout.SOUTH);busy.add(note);
        stage.add(busy,"notice");area.add(stage,BorderLayout.CENTER);
        area.add(line(label("Original",13,FG,true),state,8),BorderLayout.NORTH);
        root.add(area,BorderLayout.CENTER);

        mix.setValue(initial);mix.setOpaque(false);mix.setForeground(MINT);
        mix.getAccessibleContext().setAccessibleName("Preview color mix");
        mix.setToolTipText("0% keeps the original colors. 100% applies the full trained look.");
        delay.setRepeats(false);
        mix.addChangeListener(e->changed());
        JLabel label=label("Color mix",15,FG,true);label.setLabelFor(mix);
        JPanel meter=panel(new BorderLayout(10,0));
        meter.add(label,BorderLayout.WEST);meter.add(mix,BorderLayout.CENTER);
        percent.setPreferredSize(new Dimension(56,27));percent.setHorizontalAlignment(SwingConstants.RIGHT);
        meter.add(percent,BorderLayout.EAST);
        apply.setIcon(glyph("check",16,SIDE));apply.setToolTipText("Use this mix in the Studio draft  ·  Ctrl + Enter");
        cancel.setToolTipText("Leave your draft unchanged  ·  Esc");
        root.add(stack(7,meter,note("Only the Studio slider changes. The saved profile stays intact."),
                line(note("On this computer"),row(6,cancel,apply),8)),BorderLayout.SOUTH);
        key(root,WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Cancel",this::dismiss);
        key(root,WINDOW,KeyStroke.getKeyStroke("control ENTER"),"Use mix",this::use);
        key(root,WINDOW,KeyStroke.getKeyStroke("control R"),"Retry",()->{if(retry.isVisible())load();});
        notice("Preparing the sample…",false);changed();
    }
    void show(Component owner){
        window=new JDialog(SwingUtilities.getWindowAncestor(owner),"Trinity  ·  Color preview",Dialog.ModalityType.APPLICATION_MODAL);
        window.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        window.addWindowListener(new WindowAdapter(){@Override public void windowClosing(WindowEvent e){dismiss();}});
        window.setContentPane(root);
        Rectangle work=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        window.setMinimumSize(new Dimension(476,420));
        window.setSize(Math.min(780,work.width-32),Math.min(700,work.height-36));
        window.setLocationRelativeTo(owner);
        EventQueue.invokeLater(()->{if(!closed){mix.requestFocusInWindow();start();}});
        try{window.setVisible(true);}finally{dismiss();}
    }
    void start(){
        if(started || closed)return;
        started=true;load();
    }
    private boolean valid(){
        if(closed || stale)return false;
        if(current.getAsBoolean())return true;
        stale=true;delay.stop();mix.setEnabled(false);
        notice("The Studio profile or mix changed. Close this window and preview again.",false);
        return false;
    }
    private void changed(){
        delay.stop();
        int value=mix.getValue();
        percent.setText(value+"%");
        mix.getAccessibleContext().setAccessibleDescription(value+" percent. "+mix.getToolTipText());
        if(!valid())return;
        apply.setEnabled(shown==value && !mix.getValueIsAdjusting());
        if(shown>=0)state.setText("Trained mix  "+shown+"%"+(value==shown?"":"   ·   Updating…"));
        if(started && value!=shown && !mix.getValueIsAdjusting() && !waiting)delay.restart();
    }
    // At most one local request runs at a time. On completion skip all intermediate slider values.
    private void load(){
        delay.stop();
        if(!started || waiting || !valid() || mix.getValueIsAdjusting() || shown==mix.getValue())return;
        int value=mix.getValue();
        waiting=true;apply.setEnabled(false);
        if(shown<0)notice("Applying the trained colors to a sample…",false);
        client.async(()->decode(client.post(path,obj("color_mix",value)),value),images->{
            try{
                waiting=false;
                if(!valid())return;
                if(mix.getValue()!=value){changed();return;}
                copy(images[0],before);copy(images[1],after);
                shown=value;retry.setVisible(false);
                cards.show(stage,"sample");view.repaint();changed();
            }finally{for(BufferedImage image:images)image.flush();}
        },reason->{
            waiting=false;
            if(!valid())return;
            if(mix.getValue()!=value){changed();return;}
            notice(NativeClient.compact(reason,106),true);
        });
    }
    private void notice(String text,boolean canRetry){
        shown=-1;apply.setEnabled(false);retry.setVisible(canRetry);
        state.setText(stale || canRetry?"Unavailable":"Preparing sample…");
        message.setText(text);message.setCaretPosition(0);
        message.setForeground(stale || canRetry?WARN:SOFT);
        cards.show(stage,"notice");
    }
    private static void copy(BufferedImage source,BufferedImage dest){
        Graphics2D graphics=dest.createGraphics();
        try{graphics.setComposite(AlphaComposite.Src);graphics.drawImage(source,0,0,null);}
        finally{graphics.dispose();}
    }
    private void use(){
        if(!apply.isEnabled() || shown!=mix.getValue() || shown<0 || !valid())return;
        int value=shown;dismiss();commit.accept(value);
    }
    void dismiss(){
        if(closed)return;
        closed=true;delay.stop();apply.setEnabled(false);
        before.flush();after.flush();
        if(window!=null)window.dispose();
    }
    private static Problem invalid(){return new Problem(502,"Could not read the color comparison. Try again.");}
    static BufferedImage[] decode(JsonObject reply,int expected){
        if(expected<0 || expected>100 || num(reply,"width",-1)!=WIDTH || num(reply,"height",-1)!=HEIGHT ||
                num(reply,"color_mix",-1)!=expected)throw invalid();
        return new BufferedImage[]{decodePng(str(reply,"before_png","")),decodePng(str(reply,"png",""))};
    }
    private static BufferedImage decodePng(String value){
        if(value.length()<60 || value.length()>700000)throw invalid();
        try{
            byte[] bytes=Base64.getDecoder().decode(value);
            if(bytes.length>524288)throw invalid();
            try(MemoryCacheImageInputStream stream=new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))){
                if(stream.readLong()!=0x89504e470d0a1a0aL)throw invalid();
                stream.seek(bytes.length-8);
                if(stream.readLong()!=0x49454e44ae426082L)throw invalid();
                stream.seek(0);
                ImageReader reader=ImageIO.getImageReadersByFormatName("PNG").next();
                try{
                    reader.setInput(stream,true,true);
                    if(reader.getWidth(0)!=WIDTH || reader.getHeight(0)!=HEIGHT)throw invalid();
                    return reader.read(0);
                }finally{reader.dispose();}
            }
        }catch(IOException | IllegalArgumentException bad){throw invalid();}
    }
}
