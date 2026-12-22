package trinity;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import static trinity.NativeTheme.*;

/** A window over local results. All filesystem operations and decoding run off the gesture thread. */
final class NativeLibrary {
    final JPanel root=panel(new BorderLayout(14,14));
    final JList<RenderLibrary.Item> list=new JList<>();
    final JTextField query=new JTextField();
    final JComboBox<String> filter=choice("Filter media",new String[]{"All media","Images","Videos","Favorites"});
    final JLabel count=note("Reading the output folder…");
    private final JLabel detail=note(" ");
    private final Canvas canvas=new Canvas();
    private final JButton favorite=button("Favorite",false,this::toggle);
    private final JButton edit=button("Use image",true,()->use(false));
    private final JButton animate=button("Animate",false,()->use(true));
    private final JButton refresh=button("Refresh",false,this::refresh);
    private final NativeClient client;
    private final RenderLibrary store;
    private final Path home;
    private final BiConsumer<Path,Integer> use;
    private final javax.swing.Timer delay;
    private List<RenderLibrary.Item> items=Collections.emptyList();
    private AtomicBoolean pending=new AtomicBoolean();
    private JDialog dialog;
    private int epoch;
    private boolean changing,closed;

    static void open(Component parent,NativeClient client,Path data,BiConsumer<Path,Integer> use){
        NativeLibrary library=new NativeLibrary(client,data,use);
        JDialog window=new JDialog(SwingUtilities.getWindowAncestor(parent),"Trinity  ·  Library",Dialog.ModalityType.APPLICATION_MODAL);
        library.dialog=window;
        window.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        window.setContentPane(library.root);
        Rectangle screen=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        window.setMinimumSize(new Dimension(Math.min(screen.width,736),Math.min(screen.height,475)));
        window.setSize(Math.min(1030,screen.width-32),Math.min(670,screen.height-40));
        window.setLocationRelativeTo(parent);
        library.refresh();
        try {window.setVisible(true);} finally {library.close();}
    }

    NativeLibrary(NativeClient client,Path home,BiConsumer<Path,Integer> use){
        this.client=client;
        this.home=home;
        this.store=new RenderLibrary(home);
        this.use=use;
        root.setOpaque(true);
        root.setBackground(BG);
        root.setBorder(inset(17,18));
        JButton folder=button("Output folder",false,()->client.async(()->{
            client.openRenders(home);return true;
        },unused->{},message->detail.setText("Could not open the output folder.")));
        folder.setIcon(glyph("folder",16,MINT));
        JPanel heading=stack(3,label("Library",24,FG,true),count);
        root.add(line(heading,row(5,refresh,folder),8),BorderLayout.NORTH);
        query.setBackground(PANEL);
        query.setCaretColor(FG);
        query.setForeground(FG);
        query.setBorder(inset(9,9));
        query.setFont(font(14,false));
        query.setToolTipText("Search by date, image or video, or part of the filename.");
        query.getAccessibleContext().setAccessibleName("Search the library");
        JPanel left=panel(new BorderLayout(0,10));
        left.setPreferredSize(new Dimension(246,320));
        left.add(stack(6,label("Find by date or file name",13,SOFT,false),query,filter),BorderLayout.NORTH);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(67);
        list.setBackground(SIDE);
        list.setCellRenderer(new MediaCell());
        list.getAccessibleContext().setAccessibleName("Finished images and video");
        left.add(scroll(list,SIDE),BorderLayout.CENTER);
        root.add(left,BorderLayout.WEST);
        JPanel right=surface(new BorderLayout(0,12),SIDE,13);
        right.add(canvas,BorderLayout.CENTER);
        JPanel actions=line(row(0,favorite),row(5,animate,edit),5);
        right.add(stack(10,detail,actions),BorderLayout.SOUTH);
        root.add(right,BorderLayout.CENTER);
        delay=new javax.swing.Timer(115,event->load());
        delay.setRepeats(false);
        query.getDocument().addDocumentListener(new DocumentListener(){
            public void insertUpdate(DocumentEvent e){filter();}
            public void removeUpdate(DocumentEvent e){filter();}
            public void changedUpdate(DocumentEvent e){filter();}
        });
        filter.addActionListener(e->filter());
        list.addListSelectionListener(e->{if(!e.getValueIsAdjusting())selection();});
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Back",()->{if(dialog!=null)dialog.dispose();});
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control F"),"Search",query::requestFocusInWindow);
        key(list,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("ENTER"),"Use",()->edit.doClick(0));
        enable(false);
    }
    void close(){closed=true;delay.stop();pending.set(true);epoch++;}
    void refresh(){
        if(changing || closed)return;
        changing=true;enable(false);refresh.setEnabled(false);
        client.async(store::scan,all->{
            if(closed)return;
            changing=false;refresh.setEnabled(true);setItems(all);
        },message->{
            if(closed)return;
            changing=false;refresh.setEnabled(true);setItems(Collections.emptyList());
            count.setText("Cannot read the output folder. Try Refresh.");
        });
    }
    void setItems(List<RenderLibrary.Item> all){items=all;filter();}
    private void filter(){
        if(closed)return;
        RenderLibrary.Item selected=list.getSelectedValue();
        String queryText=query.getText();
        int index=0;
        DefaultListModel<RenderLibrary.Item> model=new DefaultListModel<>();
        for(RenderLibrary.Item item:items){
            if(!item.matches(queryText,filter.getSelectedIndex(),store.starred(item)))continue;
            if(selected!=null && selected.id.equals(item.id))index=model.size();
            model.addElement(item);
        }
        list.clearSelection();
        list.setModel(model);
        if(!model.isEmpty()){
            list.setSelectedIndex(index);
            list.ensureIndexIsVisible(index);
        }else selection();
        count.setText(items.isEmpty()?"Your finished pictures and videos will appear here.":
                model.size()+" of "+items.size()+" files   ·   Newest first");
        if(!store.editable())count.setText("Favorites need attention. The original file is safe.");
    }
    private void selection(){
        epoch++;
        pending.set(true);
        delay.stop();
        RenderLibrary.Item item=list.getSelectedValue();
        enable(false);
        canvas.set(null,item==null?(items.isEmpty()?"No finished work yet":"No matching results"):"Loading preview…");
        detail.setText(item==null?" ":item.description());
        if(item==null)return;
        favorite.setText(store.starred(item)?"Unfavorite":"Favorite");
        edit.setText(item.movie?"Restyle":"Edit image");
        animate.setVisible(!item.movie);
        if(!closed)delay.restart();
    }
    private void enable(boolean on){
        edit.setEnabled(on && !changing);
        animate.setEnabled(on && !changing);
        favorite.setEnabled(on && !changing && store.editable());
    }
    private void load(){
        RenderLibrary.Item item=list.getSelectedValue();
        if(item==null || closed)return;
        int stamp=epoch;
        AtomicBoolean stop=pending=new AtomicBoolean();
        client.async(()->store.preview(item,stop),picture->{
            if(stamp!=epoch || closed)return;
            canvas.set(picture,"");enable(true);
        },message->{
            if(stamp!=epoch || closed)return;
            canvas.set(null,"Preview unavailable");
            detail.setText("Check the file in Output folder or refresh the list.");
        });
    }
    private void toggle(){
        RenderLibrary.Item item=list.getSelectedValue();
        if(item==null || changing)return;
        changing=true;enable(false);refresh.setEnabled(false);
        client.async(()->store.toggle(item),star->{
            if(closed)return;
            changing=false;refresh.setEnabled(true);filter();
        },message->{
            if(closed)return;
            changing=false;refresh.setEnabled(true);selection();
            count.setText("Could not update favorites. Your media is safe.");
        });
    }
    private void use(boolean motion){
        RenderLibrary.Item item=list.getSelectedValue();
        if(item==null || changing || closed)return;
        int stamp=epoch;
        enable(false);
        client.async(()->store.verify(item),path->{
            if(closed || stamp!=epoch)return;
            if(dialog!=null)dialog.dispose();
            use.accept(path,item.movie?3:motion?2:1);
        },message->{if(stamp==epoch)detail.setText("This file changed. Refresh the library.");});
    }
    private final class MediaCell extends JPanel implements ListCellRenderer<RenderLibrary.Item>{
        final JLabel title=label("",14,FG,true), description=note("");
        MediaCell(){
            super(new BorderLayout(8,2));setBorder(inset(10,11));
            add(title,BorderLayout.NORTH);add(description,BorderLayout.CENTER);
        }
        // CellRendererPane can paint an unrealized renderer before Swing validates its children.
        @Override protected void paintChildren(Graphics g){doLayout();super.paintChildren(g);}
        public Component getListCellRendererComponent(JList<? extends RenderLibrary.Item> owner,RenderLibrary.Item item,
                                                     int index,boolean selected,boolean focus){
            setBackground(selected?SEL:SIDE);
            title.setText((store.starred(item)?"★   ":"")+item.type()+"   "+item.id.substring(0,8));
            title.setIcon(glyph(item.movie?"film":"photo",16,MINT));title.setIconTextGap(8);
            title.setForeground(selected?MINT:FG);
            description.setText(item.date);
            getAccessibleContext().setAccessibleName(title.getText()+" "+item.date);
            return this;
        }
    }
    private static final class Canvas extends JComponent {
        BufferedImage image;
        String caption="";
        void set(BufferedImage next,String label){image=next;caption=label;repaint();}
        protected void paintComponent(Graphics g){
            int w=getWidth(),h=getHeight();
            if(w<1 || h<1)return;
            Graphics2D copy=(Graphics2D)g.create();
            try{
                copy.setColor(BG);copy.fillRoundRect(0,0,w,h,16,16);
                if(image==null){
                    copy.setColor(SOFT);copy.setFont(font(15,false));
                    copy.drawString(caption,(w-copy.getFontMetrics().stringWidth(caption))/2,h/2);
                }else{
                    double scale=Math.min(w/(double)image.getWidth(),h/(double)image.getHeight());
                    int iw=(int)(image.getWidth()*scale),ih=(int)(image.getHeight()*scale);
                    copy.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    copy.drawImage(image,(w-iw)/2,(h-ih)/2,iw,ih,null);
                }
            }finally{copy.dispose();}
        }
    }
}
