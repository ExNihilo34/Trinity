package trinity;

import com.google.gson.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import static trinity.NativeTheme.*;
import static trinity.Util.*;

/** Read-only session picker. It never requests training copies or follows result URLs. */
final class NativeRecentExamples {
    static final class Item {
        final String id,title,detail;
        final boolean privateSource;
        private Item(JsonObject job){
            id=str(job,"id","");privateSource=bool(job,"private_source",false);
            String prompt=NativeStudio.displayPrompt(job);
            title=prompt.isEmpty() || NativeClient.confidential(prompt)?"Studio picture":NativeClient.compact(prompt,62);
            int w=num(job,"width",0),h=num(job,"height",0),seed=num(job,"seed",-1);
            detail=(privateSource?"Private  ·  ":"")+(w>0 && h>0?w+" × "+h+"  ·  ":"")+
                    (seed>=0?"Seed "+seed:"Still image");
        }
        @Override public String toString(){return (privateSource?"Private job":"Recent job")+"  ·  "+title;}
        @Override public boolean equals(Object o){return o instanceof Item && id.equals(((Item)o).id);}
        @Override public int hashCode(){return id.hashCode();}
    }
    static List<Item> choices(JsonObject reply,Collection<?> existing){
        if(reply==null || !reply.has("jobs") || !reply.get("jobs").isJsonArray())
            throw new Problem(502,"Could not read Recent jobs.");
        LinkedHashSet<Item> result=new LinkedHashSet<>();
        for(JsonElement el:reply.getAsJsonArray("jobs")){
            if(!el.isJsonObject())continue;
            JsonObject job=el.getAsJsonObject();
            if(!str(job,"id","").matches("[a-f0-9]{32}") || !"completed".equals(str(job,"status","")) ||
                    !str(job,"mode","").matches("text-to-image|image-to-image") ||
                    !job.has("results") || !job.get("results").isJsonArray())continue;
            JsonArray outputs=job.getAsJsonArray("results");
            if(outputs.size()==0 || !outputs.get(0).isJsonObject() ||
                    !"image".equals(str(outputs.get(0).getAsJsonObject(),"kind","")))continue;
            Item item=new Item(job);
            if(!existing.contains(item))result.add(item);
        }
        return new ArrayList<>(result);
    }
    private final NativeClient client;
    private final List<Object> existing;
    private final Consumer<List<Item>> accept;
    private final int remaining;
    private boolean closed,loading,reading;
    private Item wanted;
    private JDialog window;
    final JPanel root=panel(new BorderLayout(0,12));
    final JList<Item> list=new JList<>();
    final JButton add=button("Add selected",true,this::use);
    final JButton cancel=button("Cancel",false,this::dismiss);
    final JButton refresh=button("Refresh",false,this::load);
    final JLabel status=note("Loading recent jobs…");
    final Picture preview=new Picture();
    private final JLabel count=label("",14,MINT,true);

    NativeRecentExamples(NativeClient client,List<Object> existing,int limit,Consumer<List<Item>> accept){
        this.client=client;this.existing=new ArrayList<>(existing);this.accept=accept;
        remaining=limit-existing.size();
        root.setOpaque(true);root.setBackground(BG);root.setBorder(inset(16,18));
        JLabel heading=label("Recent pictures",22,FG,true);
        heading.setIcon(glyph("history",20,MINT));heading.setIconTextGap(9);
        refresh.setBorder(inset(7,10));refresh.setFont(font(13,true));
        root.add(stack(6,line(heading,refresh,10),
                note("Choose stills from this session. Use Ctrl or Shift for multiple pictures.")),BorderLayout.NORTH);
        list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        list.setBackground(SIDE);list.setFixedCellHeight(56);list.setFixedCellWidth(180);
        list.getAccessibleContext().setAccessibleName("Completed pictures, newest first");
        list.setCellRenderer((all,item,index,selected,focus)->{
            JPanel row=surface(new BorderLayout(0,2),selected?SEL:SIDE,8);
            row.add(label((index+1)+"   "+item.title,14,selected?MINT:FG,true),BorderLayout.NORTH);
            row.add(note(item.detail),BorderLayout.CENTER);
            row.getAccessibleContext().setAccessibleName(item.title+"  "+item.detail);
            if(focus)row.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(MINT),inset(7,7)));
            // Java 8 may paint a cell before laying out either child label.
            row.setSize(all.getWidth(),all.getFixedCellHeight());row.doLayout();
            return row;
        });
        list.addListSelectionListener(e->{if(!loading && !e.getValueIsAdjusting())selection();});
        JPanel center=panel(new GridLayout(1,2,10,0));
        center.add(scroll(list,SIDE));center.add(preview);
        root.add(center,BorderLayout.CENTER);
        add.setToolTipText("Add to the training draft in list order  ·  Ctrl + Enter");
        JPanel buttons=row(5,cancel,add);
        root.add(stack(7,status,note("Stays local. Training starts only after you confirm Train and save."),
                line(count,buttons,6)),BorderLayout.SOUTH);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Cancel",this::dismiss);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control ENTER"),"Add pictures",this::use);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("F5"),"Refresh",this::load);
        add.setEnabled(false);list.setEnabled(false);
    }
    void show(Component owner){
        window=new JDialog(SwingUtilities.getWindowAncestor(owner),"Trinity  ·  Recent pictures",Dialog.ModalityType.APPLICATION_MODAL);
        window.setContentPane(root);window.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        window.addWindowListener(new WindowAdapter(){@Override public void windowClosing(WindowEvent e){dismiss();}});
        Rectangle work=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        window.setMinimumSize(new Dimension(540,380));
        window.setSize(Math.min(830,work.width-24),Math.min(571,work.height-30));
        window.setLocationRelativeTo(owner);
        EventQueue.invokeLater(this::load);
        try{window.setVisible(true);}finally{dismiss();}
    }
    void load(){
        if(loading || closed)return;
        loading=true;wanted=null;preview.set(null,"Select a picture");
        add.setEnabled(false);refresh.setEnabled(false);list.setEnabled(false);
        list.setListData(new Item[0]);count.setText("");status.setForeground(SOFT);status.setText("Loading recent jobs…");
        client.async(()->choices(client.get("api/jobs").getAsJsonObject(),existing),items->{
            if(closed)return;
            list.setListData(items.toArray(new Item[0]));
            loading=false;refresh.setEnabled(true);list.setEnabled(!items.isEmpty());selection();
            if(!items.isEmpty())list.requestFocusInWindow();
        },failure->{
            if(closed)return;
            loading=false;refresh.setEnabled(true);
            status.setForeground(WARN);status.setText("Could not load pictures. Refresh to try again.");
        });
    }
    private void selection(){
        int n=list.getSelectedIndices().length;
        count.setText(n+" selected  ·  "+Math.max(0,remaining-n)+" slots left");
        boolean over=n>remaining;
        add.setEnabled(!closed && !loading && n>0 && !over);
        status.setForeground(over?WARN:SOFT);
        status.setText(over?"Deselect "+(n-remaining)+" to stay within 12 training images.":
                list.getModel().getSize()==0?"No more completed pictures to add in this session.":
                "Pictures are added in list order, newest first.");
        int lead=list.getLeadSelectionIndex();
        Item next=n==0?null:list.getModel().getElementAt(list.isSelectedIndex(lead)?lead:list.getMinSelectionIndex());
        if(next!=wanted){
            wanted=next;preview.set(null,next==null?"Select a picture":"Loading preview…");
            readPreview();
        }
    }
    // Decode at most one full image at a time. Only the small displayed preview is retained.
    private void readPreview(){
        if(closed || wanted==null || reading)return;
        final Item item=wanted;
        reading=true;
        client.async(()->{
            BufferedImage source=client.preview(item.id,0);
            try{
                double scale=Math.min(1,480.0/Math.max(source.getWidth(),source.getHeight()));
                BufferedImage thumb=new BufferedImage(Math.max(1,(int)Math.round(source.getWidth()*scale)),
                        Math.max(1,(int)Math.round(source.getHeight()*scale)),BufferedImage.TYPE_INT_RGB);
                Graphics2D g=thumb.createGraphics();
                try{
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.drawImage(source,0,0,thumb.getWidth(),thumb.getHeight(),null);
                }finally{g.dispose();}
                return thumb;
            }finally{source.flush();}
        },thumb->{
            reading=false;
            if(closed || wanted!=item){thumb.flush();readPreview();return;}
            preview.set(thumb,item.title);
        },problem->{
            reading=false;
            if(closed || wanted!=item){readPreview();return;}
            preview.set(null,"Preview unavailable");
        });
    }
    private void use(){
        List<Item> chosen=list.getSelectedValuesList();
        if(closed || loading || !add.isEnabled() || chosen.isEmpty() || chosen.size()>remaining)return;
        dismiss();accept.accept(chosen);
    }
    void dismiss(){
        if(closed)return;
        closed=true;wanted=null;add.setEnabled(false);preview.set(null,"");
        if(window!=null)window.dispose();
    }
    static final class Picture extends JPanel{
        BufferedImage picture;
        private String hint="";
        Picture(){setBackground(SIDE);getAccessibleContext().setAccessibleName("Selected image preview");}
        void set(BufferedImage image,String description){
            if(picture!=null)picture.flush();
            picture=image;hint=description;
            getAccessibleContext().setAccessibleDescription(description);repaint();
        }
        @Override protected void paintComponent(Graphics graphics){
            super.paintComponent(graphics);
            Graphics2D g=smooth(graphics);
            try{
                if(picture==null){
                    g.setColor(SOFT);g.setFont(font(14,false));
                    g.drawString(hint,Math.max(8,(getWidth()-g.getFontMetrics().stringWidth(hint))/2),getHeight()/2);return;
                }
                double scale=Math.min((getWidth()-12.0)/picture.getWidth(),(getHeight()-12.0)/picture.getHeight());
                int w=(int)Math.round(picture.getWidth()*scale),h=(int)Math.round(picture.getHeight()*scale);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(picture,(getWidth()-w)/2,(getHeight()-h)/2,w,h,null);
            }finally{g.dispose();}
        }
    }
}
