package trinity;

import com.google.gson.*;
import java.awt.*;
import java.awt.event.*;
import javax.swing.*;
import javax.swing.event.*;
import static trinity.Util.*;
import static trinity.NativeTheme.*;
import static trinity.NativeClient.compact;

/** A local view of the session snapshot. Nothing is fetched, opened or applied by filtering. */
final class NativeRecentJobs {
    enum Action { OPEN, REUSE, SETTINGS }
    private static final class Entry {
        final JsonObject job;
        final String text,heading,index;
        Entry(JsonObject job,int n){
            this.job=job;
            text=NativeStudio.displayPrompt(job);
            JsonObject recipe=job.has("recipe") && job.get("recipe").isJsonObject()?job.getAsJsonObject("recipe"):obj();
            String mode=str(job,"mode","").replace("-to-"," → ");
            String renderer=str(job,"renderer","");
            String engine="local".equals(renderer)?"Local AI":"comfy".equals(renderer)?"ComfyUI":renderer;
            String training=str(job,"training","none");
            String model=str(recipe,"model",""),display=model;
            for(ModelLibrary.Entry entry:ModelLibrary.ENTRIES){
                if(entry.file.equalsIgnoreCase(model)){display=entry.name;break;}
            }
            int w=num(job,"width",num(recipe,"width",0)),h=num(job,"height",num(recipe,"height",0));
            heading=mode+"   ·   "+engine+(w>0 && h>0?"   ·   "+w+" × "+h:"")+
                    (job.has("seed")?"   ·   Seed "+num(job,"seed",0):"")+
                    ("none".equals(training)?"":"   ·   "+training)+
                    (display.isEmpty() || "java".equals(display)?"":"\nModel    "+display);
            index=SearchTerms.normalize(heading+" "+str(job,"status","")+" "+text+" "+
                    SearchTerms.modelWords(model)+" "+str(job,"mode","")+" "+(bool(job,"private_source",false)?"private":""));
            label=n+"   ·   "+str(job,"status","")+"   ·   "+compact(text,72);
        }
        final String label;
        @Override public String toString(){return label;}
    }

    final JPanel root=panel(new BorderLayout(0,10));
    final JTextField filter=NativeOptions.entry("Search recent jobs","");
    final JLabel count=note("");
    private final DefaultListModel<Entry> shown=new DefaultListModel<>();
    final JList<Entry> list=new JList<>(shown);
    final JTextArea description=text("Selected job and prompt",4);
    final JButton open=button("Open job",true,()->finish(Action.OPEN));
    final JButton reuse=button("Reuse prompt + seed",false,()->finish(Action.REUSE));
    final JButton settings=button("Job settings…",false,()->finish(Action.SETTINGS));
    final JButton clear=button("Clear",false,()->filter.setText(""));
    final JButton close=button("Close",false,()->finish(null));
    private final Entry[] entries;
    private final boolean allowReuse;
    private JDialog window;
    private Action action;
    private boolean filling;
    private Entry preferred;

    NativeRecentJobs(JsonArray jobs,boolean allowReuse){
        this.allowReuse=allowReuse;
        entries=new Entry[jobs.size()];
        for(int i=0;i<entries.length;i++)entries[i]=new Entry(jobs.get(i).getAsJsonObject(),i+1);
        root.setOpaque(true);root.setBackground(BG);root.setBorder(inset(15,18));
        root.add(stack(9,line(label("Recent jobs",22,FG,true),count,8),
                line(NativeOptions.box(filter),clear,8),
                note("Search by prompt, seed, model, workflow, size or status.")),BorderLayout.NORTH);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.getAccessibleContext().setAccessibleName("Matching jobs, newest first");
        list.setBackground(PANEL);list.setForeground(FG);list.setSelectionBackground(SEL);
        list.setSelectionForeground(MINT);list.setFont(font(14,false));list.setFixedCellHeight(32);
        JScrollPane rows=scroll(list,PANEL);
        rows.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        rows.getViewport().addComponentListener(new ComponentAdapter(){
            @Override public void componentResized(ComponentEvent e){
                list.setFixedCellWidth(Math.max(1,rows.getViewport().getWidth()));
            }
        });
        description.setEditable(false);description.setFont(font(14,false));description.setBorder(inset(8,10));
        JScrollPane detail=scroll(description,PANEL);
        detail.setPreferredSize(new Dimension(350,98));
        JPanel center=panel(new BorderLayout(0,8));center.add(rows);center.add(detail,BorderLayout.SOUTH);
        root.add(center,BorderLayout.CENTER);
        root.add(line(row(6,settings,reuse),row(6,close,open),6),BorderLayout.SOUTH);
        filter.getDocument().addDocumentListener(new DocumentListener(){
            public void insertUpdate(DocumentEvent e){update();}
            public void removeUpdate(DocumentEvent e){update();}
            public void changedUpdate(DocumentEvent e){update();}
        });
        list.addListSelectionListener(e->{if(!filling && !e.getValueIsAdjusting()){preferred=list.getSelectedValue();details();}});
        list.addMouseListener(new MouseAdapter(){
            @Override public void mouseClicked(MouseEvent e){
                int i=list.locationToIndex(e.getPoint());
                if(e.getClickCount()==2 && SwingUtilities.isLeftMouseButton(e) && i>=0 &&
                        list.getCellBounds(i,i).contains(e.getPoint()))open.doClick(0);
            }
        });
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Close",()->finish(null));
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control F"),"Find",()->{filter.requestFocusInWindow();filter.selectAll();});
        key(filter,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("DOWN"),"Select results",()->{if(!shown.isEmpty())list.requestFocusInWindow();});
        key(list,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("ENTER"),"Open",()->open.doClick(0));
        filter.addActionListener(e->open.doClick(0));
        update();
    }
    private void update(){
        String[] terms=SearchTerms.terms(filter.getText());
        filling=true;
        try{
            shown.clear();
            for(Entry entry:entries){
                boolean match=true;
                for(String part:terms)if(!entry.index.contains(part)){match=false;break;}
                if(match)shown.addElement(entry);
            }
            if(!shown.isEmpty()){
                int i=Math.max(0,shown.indexOf(preferred));
                list.setSelectedIndex(i);list.ensureIndexIsVisible(i);
            }
        }finally{filling=false;}
        count.setText(shown.size()+" of "+entries.length+"   ·   Newest first");
        clear.setEnabled(!filter.getText().isEmpty());
        details();
    }
    JsonObject selected(){Entry row=list.getSelectedValue();return row==null?null:row.job;}
    private void details(){
        Entry row=list.getSelectedValue();
        open.setEnabled(row!=null);
        reuse.setEnabled(row!=null && allowReuse && NativeStudio.reusable(row.job));
        reuse.setToolTipText(!allowReuse?"Switch to an image workflow to reuse a prompt.":
                reuse.isEnabled()?"Only replace the prompt and seed in Studio.":"No reusable prompt for this result.");
        settings.setEnabled(row!=null && "completed".equals(str(row.job,"status","")) && row.job.has("recipe"));
        description.setText(row==null?"No matching jobs. Try fewer words or clear the search.":row.heading+"\n"+row.text);
        description.setCaretPosition(0);
    }
    private void finish(Action result){action=result;if(window!=null)window.dispose();}
    Action show(Component owner){
        window=new JDialog(SwingUtilities.getWindowAncestor(owner),"Trinity  ·  Recent jobs",Dialog.ModalityType.APPLICATION_MODAL);
        window.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);window.setContentPane(root);
        Rectangle bounds=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        window.setMinimumSize(new Dimension(Math.min(640,bounds.width),Math.min(448,bounds.height)));
        window.setSize(Math.min(730,bounds.width),Math.min(560,bounds.height));
        window.setLocationRelativeTo(owner);EventQueue.invokeLater(()->filter.requestFocusInWindow());
        try{window.setVisible(true);return action;}finally{window.dispose();}
    }
}
