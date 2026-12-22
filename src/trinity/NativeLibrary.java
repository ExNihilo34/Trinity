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
import static trinity.NativeTheme.*;

/** A window over local results. All filesystem operations and decoding run off the gesture thread. */
final class NativeLibrary {
    final JPanel root=panel(new BorderLayout(14,14));
    final JList<RenderLibrary.Item> list=new JList<>();
    final JTextField query=new JTextField();
    final JComboBox<String> filter=choice("Filter media",new String[]{"All media","Images","Videos","Favorites"});
    final JComboBox<String> order=choice("Sort library",new String[]{"Newest first","Oldest first","Largest first","Smallest first"});
    final JLabel count=note("Reading the output folder…");
    final JLabel detail=note(" ");
    private final Canvas canvas=new Canvas();
    private final JButton favorite=button("Favorite",false,this::toggle);
    final JButton pin=button("Pin as A",false,this::pinCurrent);
    final JButton compare=button("Compare A / B",false,this::compare);
    private final JPanel modes=panel(new CardLayout());
    final JSlider seek=new JSlider(0,1000,0);
    final JLabel clock=note("0.00 s");
    private RenderLibrary.Movie timing;
    private final javax.swing.Timer seekDelay=new javax.swing.Timer(105,e->seekFrame());
    private BufferedImage pinned;
    private Path pinnedPath;
    private final JButton edit=button("Use image",true,()->use(false));
    private final JButton animate=button("Animate",false,()->use(true));
    private final JButton refresh=button("Refresh",false,this::refresh);
    private final NativeClient client;
    private RenderLibrary store;
    private final Path home;
    private Path showing;
    private final JButton versions=button("Versions…",false,this::versions);
    private final JLabel title=label("Library",24,FG,true);
    interface Selection { void accept(Path file,int workflow,boolean localOnly); }
    private final Selection use;
    private RenderLibrary.Item privacyOwner;
    final JCheckBox localOnly=new JCheckBox("Keep this file on this computer",true);
    private final javax.swing.Timer delay;
    private List<RenderLibrary.Item> items=Collections.emptyList();
    private AtomicBoolean pending=new AtomicBoolean();
    private JDialog dialog;
    private int epoch;
    private boolean changing,closed,relisting;

    static void open(Component parent,NativeClient client,Path data,Selection use){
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

    NativeLibrary(NativeClient client,Path home,Selection use){
        this.client=client;
        this.home=this.showing=home.toAbsolutePath().normalize();
        this.store=new RenderLibrary(home);
        this.use=use;
        root.setOpaque(true);
        root.setBackground(BG);
        root.setBorder(inset(17,18));
        JButton folder=button("Output folder",false,()->{
            Path selected=showing;
            client.async(()->{client.openRenders(selected);return true;},unused->{},
                    message->detail.setText("Could not open the output folder."));
        });
        folder.setIcon(glyph("folder",16,MINT));
        versions.setToolTipText("Browse other installed Trinity versions without changing their files.");
        JPanel heading=stack(3,title,count);
        root.add(line(heading,row(5,versions,refresh,folder),8),BorderLayout.NORTH);
        query.setBackground(PANEL);
        query.setCaretColor(FG);
        query.setForeground(FG);
        query.setBorder(inset(9,9));
        query.setFont(font(14,false));
        query.setToolTipText("Combine dates, types and filenames, for example 2026-12 video.");
        query.getAccessibleContext().setAccessibleName("Search the library");
        JPanel left=panel(new BorderLayout(0,10));
        left.setPreferredSize(new Dimension(246,320));
        left.add(stack(6,label("Find by date, type or file name",13,SOFT,false),query,filter,order),BorderLayout.NORTH);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(67);
        // With width left automatic Swing lays out every row, even off screen.
        list.setFixedCellWidth(212);
        list.setBackground(SIDE);
        list.setCellRenderer(new MediaCell());
        list.getAccessibleContext().setAccessibleName("Finished images and video");
        left.add(scroll(list,SIDE),BorderLayout.CENTER);
        root.add(left,BorderLayout.WEST);
        JPanel right=surface(new BorderLayout(0,12),SIDE,13);
        right.add(canvas,BorderLayout.CENTER);
        JPanel actions=line(row(0,favorite),row(5,animate,edit),5);
        pin.setToolTipText("Keep a preview in memory until you clear it or close the library.");
        compare.setToolTipText("Pin one image, then select another to compare. Press C to compare.");
        modes.add(line(row(0,pin),row(0,compare),4),"still");
        seek.setOpaque(false);seek.setForeground(MINT);
        seek.getAccessibleContext().setAccessibleName("Video preview position");
        seek.setToolTipText("Drag to a moment or use the arrow keys. Home and End jump to the edges.");
        seekDelay.setRepeats(false);
        seek.addChangeListener(e->positionChanged());
        clock.setPreferredSize(new Dimension(83,25));
        modes.add(line(seek,clock,12),"movie");
        localOnly.setOpaque(false);
        localOnly.setForeground(FG);
        localOnly.setFont(font(13,false));
        localOnly.setToolTipText("Clear only if you allow this file to go to configured helpers or ComfyUI.");
        localOnly.getAccessibleContext().setAccessibleDescription(localOnly.getToolTipText());
        right.add(stack(8,detail,modes,localOnly,actions),BorderLayout.SOUTH);
        root.add(right,BorderLayout.CENTER);
        delay=new javax.swing.Timer(115,event->load());
        delay.setRepeats(false);
        query.getDocument().addDocumentListener(new DocumentListener(){
            public void insertUpdate(DocumentEvent e){filter();}
            public void removeUpdate(DocumentEvent e){filter();}
            public void changedUpdate(DocumentEvent e){filter();}
        });
        filter.addActionListener(e->filter());
        order.addActionListener(e->{
            items.sort(RenderLibrary.order(order.getSelectedIndex()));
            filter();
        });
        list.addListSelectionListener(e->{if(!relisting && !e.getValueIsAdjusting())selection();});
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Back",()->{if(dialog!=null)dialog.dispose();});
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control F"),"Search",query::requestFocusInWindow);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("F5"),"Refresh",()->refresh.doClick(0));
        key(query,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("DOWN"),"Results",list::requestFocusInWindow);
        key(list,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("SPACE"),"Favorite",()->favorite.doClick(0));
        key(list,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("P"),"Pin",()->pin.doClick(0));
        key(list,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("C"),"Compare",()->compare.doClick(0));
        key(list,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("ENTER"),"Use",()->edit.doClick(0));
        localOnly.setEnabled(false);
        enable(false);
    }
    void close(){closed=true;delay.stop();seekDelay.stop();pending.set(true);epoch++;pinned=null;pinnedPath=null;}
    private double seconds(){return seek.getValue()/timing.fps;}
    private void positionChanged(){
        if(closed || timing==null)return;
        pending.set(true);epoch++;
        clock.setText(String.format(Locale.ROOT,"%.2f s",seconds()));
        seek.getAccessibleContext().setAccessibleDescription(clock.getText()+" of "+timing.summary());
        seekDelay.restart();
    }
    private void seekFrame(){
        RenderLibrary.Item item=list.getSelectedValue();
        if(closed || timing==null || item==null || !item.movie)return;
        final int stamp=epoch;
        final RenderLibrary selected=store;
        final double time=seconds();
        AtomicBoolean stop=pending=new AtomicBoolean();
        client.async(()->selected.frame(item,time,stop),frame->{
            if(stamp!=epoch || closed)return;
            canvas.set(frame,"");detail.setText(timing.summary());enable(true);
        },failure->{
            if(stamp!=epoch || closed)return;
            canvas.set(null,"Frame unavailable");
            detail.setText("Try another point or refresh the library.");
        });
    }
    // Retain only a bounded snapshot. This stays usable when changing folders or filtering.
    private void pinCurrent(){
        if(closed || changing)return;
        RenderLibrary.Item item=list.getSelectedValue();
        if(pinned==null){
            if(item==null || item.movie || canvas.image==null)return;
            pinned=canvas.image;
            pinnedPath=item.path;
            pin.setText("Clear A   ·   "+item.id.substring(0,8));
        }else{
            pinned=null;pinnedPath=null;
            pin.setText("Pin as A");
        }
        enable(canvas.image!=null);
    }
    private void compare(){
        if(!closed && compare.isEnabled() && pinned!=null && canvas.image!=null)
            new NativeCompare(pinned,canvas.image,true).show(root);
    }
    private void versions(){
        if(closed || changing)return;
        if(!home.equals(showing)){switchFolder(home);return;}
        versions.setEnabled(false);
        client.async(()->RenderLibrary.versions(home),folders->{
            if(closed)return;
            versions.setEnabled(true);
            if(changing)return;
            if(folders.isEmpty()){count.setText("No other versions with saved work found.");return;}
            String[] names=folders.stream().map(p->p.getFileName().toString()).toArray(String[]::new);
            Object pick=JOptionPane.showInputDialog(root,"Choose a library to browse in read-only mode.",
                    "Other versions",JOptionPane.PLAIN_MESSAGE,null,names,names[0]);
            int n=Arrays.asList(names).indexOf(pick);
            if(n>=0 && !closed && !changing)switchFolder(folders.get(n));
        },msg->{versions.setEnabled(true);count.setText("Unable to list other versions.");});
    }
    private void switchFolder(Path path){
        showing=path;
        boolean other=!home.equals(path);
        store=new RenderLibrary(path,other);
        versions.setText(other?"Current version":"Versions…");
        title.setText(other?"Library  ·  "+path.getFileName().toString().substring(8):"Library");
        favorite.setVisible(!other);
        setItems(Collections.emptyList());query.setText("");filter.setSelectedIndex(0);
        count.setText("Reading the output folder…");refresh();
    }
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
    void setItems(List<RenderLibrary.Item> all){
        items=new ArrayList<>(all);items.sort(RenderLibrary.order(order.getSelectedIndex()));filter();
    }
    private void filter(){
        if(closed)return;
        RenderLibrary.Item selected=list.getSelectedValue();
        String[] queryText=RenderLibrary.terms(query.getText());
        int index=0;
        int mode=filter.getSelectedIndex();
        List<RenderLibrary.Item> matches=new ArrayList<>(items.size());
        for(RenderLibrary.Item item:items){
            if(!item.matches(queryText,mode,mode==3 && store.starred(item)))continue;
            if(selected!=null && selected.path.equals(item.path))index=matches.size();
            matches.add(item);
        }
        relisting=true;
        try{
            list.setModel(new AbstractListModel<RenderLibrary.Item>(){
                public int getSize(){return matches.size();}
                public RenderLibrary.Item getElementAt(int row){return matches.get(row);}
            });
            if(!matches.isEmpty()){
                list.setSelectedIndex(index);
                list.ensureIndexIsVisible(index);
            }
        }finally{relisting=false;}
        // A rescan creates fresh objects and always rechecks the file. Sorting,
        // filtering and favoriting the current object can reuse its live preview.
        if(selected!=null && selected==list.getSelectedValue() && canvas.image!=null){
            favorite.setText(store.starred(selected)?"Unfavorite":"Favorite");
            enable(true);
        }else selection();
        count.setText(items.isEmpty()?"Your finished pictures and videos will appear here.":
                matches.size()+" of "+items.size()+" files   ·   "+order.getSelectedItem());
        if(!home.equals(showing))count.setText(matches.size()+" of "+items.size()+" files   ·   Read-only");
        else if(!store.editable())count.setText("Favorites need attention. The original file is safe.");
    }
    private void selection(){
        epoch++;
        seekDelay.stop();timing=null;
        ((CardLayout)modes.getLayout()).show(modes,"still");
        pending.set(true);
        delay.stop();
        RenderLibrary.Item item=list.getSelectedValue();
        if(privacyOwner!=item){
            privacyOwner=item;
            localOnly.setSelected(true);
        }
        localOnly.setEnabled(item!=null);
        enable(false);
        canvas.set(null,item==null?(items.isEmpty()?"No finished work yet":"No matching results"):"Loading preview…");
        detail.setText(item==null?" ":item.description());
        detail.setToolTipText(null);
        if(item==null)return;
        favorite.setText(store.starred(item)?"Unfavorite":"Favorite");
        edit.setText(item.movie?"Restyle":"Edit image");
        animate.setVisible(!item.movie);
        if(!closed)delay.restart();
    }
    private void enable(boolean on){
        RenderLibrary.Item item=list.getSelectedValue();
        boolean still=on && !changing && item!=null && !item.movie && canvas.image!=null;
        pin.setEnabled(still || (pinned!=null && !changing));
        compare.setEnabled(still && pinned!=null && !item.path.equals(pinnedPath));
        edit.setEnabled(on && !changing);
        animate.setEnabled(on && !changing);
        favorite.setEnabled(on && !changing && store.editable());
    }
    private void load(){
        RenderLibrary.Item item=list.getSelectedValue();
        if(item==null || closed)return;
        int stamp=epoch;
        AtomicBoolean stop=pending=new AtomicBoolean();
        RenderLibrary selected=store;
        client.async(()->selected.preview(item,stop),picture->{
            if(stamp!=epoch || closed)return;
            canvas.set(picture.image,"");
            if(picture.movie!=null){
                seek.setValue(0);
                seek.setMaximum(Math.max(0,(int)Math.round(picture.movie.seconds*picture.movie.fps)-1));
                clock.setText("0.00 s");
                timing=picture.movie;
                seek.getAccessibleContext().setAccessibleDescription("Start of "+timing.summary());
                ((CardLayout)modes.getLayout()).show(modes,"movie");
            }
            detail.setText(picture.details(item));
            detail.setToolTipText(picture.movie==null?detail.getText():item.description()+"   ·   "+detail.getText());
            enable(true);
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
        if(item==null || changing || closed || list.getValueIsAdjusting() || item!=privacyOwner)return;
        pending.set(true);seekDelay.stop();
        int stamp=epoch;
        enable(false);
        RenderLibrary selected=store;
        boolean restricted=localOnly.isSelected();
        client.async(()->selected.verify(item),path->{
            if(closed || stamp!=epoch || item!=list.getSelectedValue())return;
            if(dialog!=null)dialog.dispose();
            use.accept(path,item.movie?3:motion?2:1,restricted || localOnly.isSelected());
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
