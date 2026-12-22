package trinity;

import com.google.gson.*;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.BiPredicate;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import static trinity.NativeTheme.*;
import static trinity.Util.*;

/** Named model settings and optional local color or subject training. Nothing is saved just by browsing. */
final class NativeProfiles {
    private static final String ROUTE = "api/profiles";
    private static final int MAX_IMAGES = 12;
    private static final String[] FIELDS = {"mode","renderer","checkpoint","source_profile","width","height",
            "steps","cfg","seed","strength","frames","fps","segments","stabilize","ai_restyle"};
    private final NativeClient client;
    private final BiPredicate<String,String> confirmation;
    private final Consumer<JsonObject> apply;
    Consumer<JsonObject> renamed=profile->{};
    Consumer<String> deleted=id->{};
    private String activeId="";
    private Runnable describeTraining=()->{};
    private DefaultListModel<JsonObject> catalog=new DefaultListModel<>();
    private boolean rebuilding;
    private String selectedId="";
    private final JsonObject draft;
    private JsonObject activeSnapshot,updatePayload,updatedSettings;
    private Consumer<JsonObject> updated;
    private boolean refreshNeeded;
    private boolean orderUnverified;
    private String updateError;
    private final boolean canTrain;
    private JDialog dialog;
    private int revision = -1;
    private boolean busy, writing, closed;

    final JPanel root = panel(new BorderLayout(0,12));
    final JTextField name = new JTextField();
    final JComboBox<String> training = choice("What to learn",new String[]{"Color and tone","Subject and composition"});
    private boolean subject(){return training.isEnabled() && training.getSelectedIndex()==1;}
    final JList<JsonObject> list = new JList<>();
    final JTextField filter=new JTextField(){
        @Override protected void paintComponent(Graphics graphics){
            super.paintComponent(graphics);
            if(getDocument().getLength()==0 && !hasFocus()){
                Graphics2D g=smooth(graphics);
                try{
                    g.setFont(getFont());g.setColor(SOFT);
                    FontMetrics metrics=g.getFontMetrics();
                    g.drawString("Filter saved profiles",9,(getHeight()-metrics.getHeight())/2+metrics.getAscent());
                }finally{g.dispose();}
            }
        }
    };
    final JButton clearFilter=button("",false,this::clearFilter);
    // Entries are local Paths or immutable session references, never a server-supplied file path.
    final DefaultListModel<Object> samples = new DefaultListModel<>();
    final JList<Object> files=new JList<>(samples);
    private final JLabel count = note("0 / 0");
    private final JLabel imageCount = note("No images selected");
    private final JTextArea details = info("Selected profile details",4);
    private final JTextArea status = info("Profile status",2);
    private final JTextArea description = info("Current model and settings",4);
    final JButton update=button("Update saved settings",false,this::updateSelected);
    final JButton variant=button("Save trained variation…",false,this::saveVariation);
    final JButton save = button("Save profile",true,this::save);
    final JButton use = button("Use profile",true,this::use);
    final JButton delete = button("Delete",false,this::delete);
    final JButton rename = button("Rename",false,this::beginRename);
    final JButton moveTop=button("Move to top",false,this::moveSelectedFirst);
    final JTextField renameField = new JTextField();
    final JButton confirmRename = button("Save",true,this::renameSelected);
    final JButton cancelRename = button("Cancel",false,this::cancelRename);
    private final CardLayout actionCards=new CardLayout();
    private final JPanel savedActions=panel(actionCards);
    private JsonObject renameTarget;
    private int renameRevision;
    final JButton choose = button("Choose images",false,this::choose);
    final JButton recent=button("Add from Recent jobs…",false,this::recentPictures);
    final JButton clear = button("Clear all",false,()->removeExamples(true));
    final JButton remove = button("Remove selected",false,()->removeExamples(false));
    final JButton first = button("Make first",false,this::makeFirst);
    final JButton trainingHelp=button("Training guide",false,()->new NativeTrainingHelp().show(root));
    private final JButton refresh = button("Refresh",false,this::refresh);
    private final JButton close = button("Close",false,this::close);
    final JScrollPane settingsScroll;

    static void open(Component owner,NativeClient client,JsonObject settings,Consumer<JsonObject> apply) {
        open(owner,client,settings,apply,p->{});
    }
    static void open(Component owner,NativeClient client,JsonObject settings,Consumer<JsonObject> apply,Consumer<JsonObject> renamed) {
        if (!EventQueue.isDispatchThread()) {
            JsonObject snapshot=settings==null?null:settings.deepCopy();
            EventQueue.invokeLater(()->open(owner,client,snapshot,apply,renamed));
            return;
        }
        NativeProfiles ui=new NativeProfiles(client,settings,apply);
        ui.renamed=renamed;
        ui.show(owner);
    }
    void show(Component owner){
        Window parent=owner instanceof Window?(Window)owner:owner==null?null:SwingUtilities.getWindowAncestor(owner);
        JDialog window=new JDialog(parent,"Trinity  ·  Model profiles",Dialog.ModalityType.APPLICATION_MODAL);
        dialog=window;
        window.setContentPane(root);
        window.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        window.addWindowListener(new WindowAdapter(){
            public void windowClosing(WindowEvent e){close();}
        });
        Rectangle bounds=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        int width=Math.min(910,bounds.width-20), height=Math.min(630,bounds.height-28);
        window.setMinimumSize(new Dimension(Math.min(648,width),Math.min(440,height)));
        window.setSize(width,height);
        window.setLocationRelativeTo(owner);
        refresh();
        try {window.setVisible(true);} finally {closed=true;window.dispose();}
    }

    NativeProfiles(NativeClient client,JsonObject settings,Consumer<JsonObject> apply) {
        this(client,settings,apply,null);
    }
    NativeProfiles(NativeClient client,JsonObject settings,Consumer<JsonObject> apply,BiPredicate<String,String> confirmation) {
        this.client=client;
        this.apply=apply;
        this.confirmation=confirmation==null?this::ask:confirmation;
        draft=settings==null?null:filtered(settings);
        activeId=str(draft,"source_profile","");
        canTrain=draft!=null && str(draft,"mode","").endsWith("-to-image");
        root.setOpaque(true);root.setBackground(BG);root.setBorder(inset(16,18));
        trainingHelp.setIcon(glyph("info",16,MINT));trainingHelp.setBorder(inset(9,10));
        trainingHelp.setToolTipText("How to save settings, teach colors or train a subject  ·  F1");
        trainingHelp.getAccessibleContext().setAccessibleDescription("Open the offline training guide. Press F1.");
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("F1"),"Training guide",()->trainingHelp.doClick(0));
        root.add(line(label("Model profiles",23,FG,true),row(5,trainingHelp,refresh,close),8),BorderLayout.NORTH);
        JPanel columns=panel(new GridLayout(1,2,14,0));
        root.add(columns,BorderLayout.CENTER);
        JPanel saved=surface(new BorderLayout(0,10),SIDE,13);
        filter.setForeground(FG);filter.setCaretColor(MINT);filter.setBackground(PANEL);
        filter.setBorder(inset(6,9));filter.setFont(font(13,false));
        filter.getAccessibleContext().setAccessibleName("Filter saved profiles by name, renderer, model, training or size");
        filter.setToolTipText("Words in any order, e.g. forest subject 768×512  ·  Ctrl + F");
        filter.getAccessibleContext().setAccessibleDescription(filter.getToolTipText());
        clearFilter.setIcon(glyph("close",14,MINT));clearFilter.setBorder(inset(6,6));
        clearFilter.setToolTipText("Clear filter  ·  Esc");
        clearFilter.getAccessibleContext().setAccessibleName("Clear profile filter");
        moveTop.setFont(font(13,true));moveTop.setBorder(inset(6,7));moveTop.setIcon(glyph("arrow",15,MINT));
        moveTop.getAccessibleContext().setAccessibleName("Move to top");
        moveTop.getAccessibleContext().setAccessibleDescription("Put this profile first in the saved list. Press Ctrl + Home in the list.");
        key(list,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("control HOME"),"Move to top",this::moveSelectedFirst);
        JPanel search=panel(new BorderLayout(5,0){
            @Override public void layoutContainer(Container parent){
                String caption=parent.getWidth()>=358?"Move to top":"";
                if(!caption.equals(moveTop.getText()))moveTop.setText(caption);
                super.layoutContainer(parent);
            }
        });
        search.add(filter,BorderLayout.CENTER);
        search.add(row(3,clearFilter,count,moveTop),BorderLayout.EAST);
        saved.add(search,BorderLayout.NORTH);
        filter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            private void changed(){if(!rebuilding)filterRows();}
            public void removeUpdate(javax.swing.event.DocumentEvent event){changed();}
            public void insertUpdate(javax.swing.event.DocumentEvent event){changed();}
            public void changedUpdate(javax.swing.event.DocumentEvent event){changed();}
        });
        filter.addActionListener(event->focusMatches());
        key(filter,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("DOWN"),"Focus matches",this::focusMatches);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control F"),"Filter saved profiles",()->{
            if(filter.isEnabled()){filter.requestFocusInWindow();filter.selectAll();}
        });
        list.setBackground(SIDE);
        list.setFixedCellHeight(62);list.setFixedCellWidth(180);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.getAccessibleContext().setAccessibleName("Saved model profiles");
        list.setCellRenderer(new ProfileCell());
        list.addListSelectionListener(event->{
            if(rebuilding || event.getValueIsAdjusting())return;
            if(list.getSelectedValue()!=null)selectedId=str(list.getSelectedValue(),"id","");
            controls();
        });
        saved.add(scroll(list,SIDE),BorderLayout.CENTER);
        delete.setForeground(WARN);
        for(JButton button:new JButton[]{rename,delete,cancelRename,confirmRename}){
            button.setFont(font(13,true));button.setBorder(inset(7,8));
        }
        use.setBorder(inset(9,10));
        rename.setToolTipText("Change only the selected profile’s name  ·  F2");
        renameField.setBackground(PANEL);renameField.setFont(font(14,false));
        renameField.setForeground(FG);renameField.setCaretColor(MINT);renameField.setBorder(inset(7,8));
        renameField.getAccessibleContext().setAccessibleName("New name for the selected profile, up to 64 characters");
        renameField.addActionListener(e->renameSelected());
        confirmRename.getAccessibleContext().setAccessibleName("Save new profile name");
        cancelRename.getAccessibleContext().setAccessibleName("Cancel rename");
        confirmRename.setToolTipText("Save the new name  ·  Enter");
        cancelRename.setToolTipText("Keep the original name  ·  Esc");
        savedActions.add(line(row(3,rename,delete),use,5),"browse");
        savedActions.add(line(renameField,row(3,cancelRename,confirmRename),5),"rename");
        saved.add(stack(10,scroll(details,SIDE),savedActions),BorderLayout.SOUTH);
        columns.add(saved);

        JPanel create=surface(new BorderLayout(0,10),SIDE,13);
        create.add(section("Save current settings"),BorderLayout.NORTH);
        name.setBackground(PANEL); name.setFont(font(15,false));name.setBorder(inset(9,10));
        name.setForeground(FG); name.setCaretColor(MINT);
        name.getAccessibleContext().setAccessibleName("Profile name, up to 64 characters");
        JLabel title=note("Profile name · up to 64 characters"); title.setLabelFor(name);
        description.setText(draft==null?"Choose a valid workflow and render settings in Studio to save a profile.":describe(draft));
        description.setCaretPosition(0);
        JPanel editor=stack(7,title,name,scroll(description,SIDE));
        if(canTrain){
            boolean eligible="text-to-image".equals(str(draft,"mode","")) && str(draft,"renderer","").matches("java|local");
            if(!eligible)training.removeItemAt(1);
            JTextArea help=info("About training",5);
            describeTraining=()->{
                String method=subject()?
                        "Use 2–12 similar views. The first image sets the framing ratio. Keep the subject in a similar position. The saved guide may reproduce details. "+
                        ("java".equals(str(draft,"renderer",""))?"Java samples the guide without a prompt.":"Choose local only in Computers. Local AI redraws the guide with your prompt.")+
                        " The AI model stays unchanged. Limit 1536 px per side.":
                        "Use 1–12 images to learn a palette. Leave images empty for settings only. "+
                        (eligible?"Choose Subject above to learn a composition.":"Subject training needs Text to image with Java or Local AI.");
                help.setText((draft.has("source_profile")?"Save as new carries over only the base model. ":"")+method+" PNG or JPEG, up to 25 MP and 32 MiB each.");
                help.setCaretPosition(0);
            };
            training.addActionListener(e->{describeTraining.run();controls();});
            describeTraining.run();
            files.setBackground(PANEL);files.setVisibleRowCount(3);files.setFixedCellHeight(25);
            files.setFixedCellWidth(190);
            files.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
            files.getAccessibleContext().setAccessibleName("Training images in order");
            files.setToolTipText("Use Shift or Ctrl to select several images. Delete removes them from this draft only.");
            files.getAccessibleContext().setAccessibleDescription(files.getToolTipText());
            files.addListSelectionListener(e->{if(!e.getValueIsAdjusting())sampleControls();});
            key(files,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("DELETE"),"Remove selected images",()->removeExamples(false));
            key(files,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("alt HOME"),"Make first image",this::makeFirst);
            files.setCellRenderer((list,path,index,selected,focus)->{
                boolean framing=index==0 && training.getSelectedIndex()==1;
                String name=path instanceof Path?((Path)path).getFileName().toString():path.toString();
                JLabel item=note((index+1)+(framing?"  ·  Framing    ":"    ")+name);
                item.setBorder(focus?BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(MINT),inset(0,6)):inset(1,7));
                item.setOpaque(true);item.setBackground(selected?SEL:PANEL);item.setForeground(selected || framing?MINT:FG);
                return item;
            });
            remove.setToolTipText("Remove the highlighted images from this draft only  ·  Delete");
            clear.setToolTipText("Clear this list and keep every original file");
            first.setToolTipText("Move one selected image to the top to set the subject’s framing ratio  ·  Alt + Home");
            first.setVisible(eligible);
            recent.setIcon(glyph("history",14,MINT));
            recent.setToolTipText("Select completed pictures in this session for private training.");
            choose.setToolTipText("Add local JPEG or PNG files.");
            for(JButton b:new JButton[]{choose,recent,clear,remove,first}){
                b.setFont(font(13,true));b.setBorder(inset(7,8));
                b.getAccessibleContext().setAccessibleDescription(b.getToolTipText());
            }
            JPanel tools=eligible?line(remove,first,6):line(remove,panel(new BorderLayout()),0);
            JScrollPane ordered=scroll(files,PANEL);
            editor=stack(8,editor,section("Optional training"),training,scroll(help,SIDE),
                    line(choose,clear,6),recent,imageCount,ordered,tools);
            JPanel content=editor;
            for(JComponent field:new JComponent[]{training,choose,recent,clear,files,remove,first}){
                field.addFocusListener(new FocusAdapter(){
                    public void focusGained(FocusEvent e){
                        JComponent target=field==files?ordered:field;
                        content.scrollRectToVisible(SwingUtilities.convertRectangle(target.getParent(),target.getBounds(),content));
                    }
                });
            }
        } else if(draft!=null) {
            editor=stack(10,editor,note("Color training is for still images."));
        }
        settingsScroll=scroll(editor,SIDE);
        create.add(settingsScroll,BorderLayout.CENTER);
        update.setVisible(false);
        update.setFont(font(13,true));update.setBorder(inset(7,9));
        update.setIcon(glyph("sliders",15,MINT));
        variant.setVisible(false);
        variant.setFont(font(13,true));variant.setBorder(inset(7,9));
        variant.setIcon(glyph("layers",15,MINT));
        create.add(NativeStudio.column(6,update,variant,save),BorderLayout.SOUTH);
        samples.addListDataListener(new javax.swing.event.ListDataListener(){
            private void changed(){sampleControls();variationControls();}
            public void intervalAdded(javax.swing.event.ListDataEvent e){changed();}
            public void intervalRemoved(javax.swing.event.ListDataEvent e){changed();}
            public void contentsChanged(javax.swing.event.ListDataEvent e){changed();}
        });
        columns.add(create);
        root.add(scroll(status,BG),BorderLayout.SOUTH);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"close",()->{
            if(clearFilter.isEnabled())clearFilter();else close();
        });
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("F2"),"Rename profile",this::beginRename);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control U"),"Update saved settings",()->{
            if(update.isVisible() && !busy && renameTarget==null)updateSelected();
        });
        key(list,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("ENTER"),"use",this::use);
        controls();
    }

    private static JTextArea info(String title,int rows) {
        JTextArea a=text(title,rows);
        a.setEditable(false);a.setOpaque(false);a.setFont(font(13,false));a.setForeground(SOFT);
        return a;
    }
    private static String engine(JsonObject s) {
        String r=str(s,"renderer",""), route=str(s,"route","");
        if ("comfy".equals(r)) return "ComfyUI";
        if ("remote".equals(route)) return "Helpers only";
        if ("auto".equals(route)) return "Balanced";
        return "local".equals(r)?"Local AI":"Java";
    }
    static String describe(JsonObject s) {
        String mode=str(s,"mode","").replace("-to-"," → ");
        String model=str(s,"model",str(s,"checkpoint",""));
        String renderer=str(s,"renderer","");
        if(s.has("source_profile"))model="Same model as active profile";
        if(model.isEmpty()){
            if("java".equals(renderer))model="Built-in renderer";
            else if("comfy".equals(renderer))model="ComfyUI workflow default";
            else model="Uses Models and Computers at save time";
        }
        StringBuilder text=new StringBuilder(engine(s)+"  ·  "+mode+"\n");
        text.append(model).append("\n");
        boolean clip="video-to-video".equals(str(s,"mode",""));
        if(clip)text.append(bool(s,"ai_restyle",false)?"AI restyle":"Full video grade");
        else text.append(num(s,"width",0)).append(" × ").append(num(s,"height",0));
        if(!clip && !"java".equals(renderer)){
            if(s.has("steps"))text.append("  ·  ").append(num(s,"steps",0)).append(" steps");
            if(s.has("cfg"))text.append("  ·  Guidance ").append(s.get("cfg"));
        }
        if(s.has("strength"))text.append("  ·  Strength ").append(s.get("strength"));
        if(!clip)text.append("\nSeed ").append(s.has("seed")?s.get("seed").toString():"random");
        if(s.has("frames"))text.append("  ·  ").append(s.get("frames")).append(" frames");
        if(s.has("fps"))text.append("  ·  ").append(s.get("fps")).append(" fps");
        if(s.has("segments"))text.append("  ·  ").append(s.get("segments")).append(" segments");
        if(bool(s,"stabilize",false))text.append("  ·  Stabilized");
        if(s.has("color_mix"))text.append("\nColor mix ").append(num(s,"color_mix",100)).append('%');
        if(s.has("subject_redraw"))text.append("\nAI redraw ").append(num(s,"subject_redraw",40)).append('%');
        return text.toString();
    }
    private static final class ProfileCell implements ListCellRenderer<JsonObject> {
        public Component getListCellRendererComponent(JList<? extends JsonObject> list,JsonObject p,int index,boolean active,boolean focus) {
            JPanel item=surface(new BorderLayout(0,2),active?SEL:PANEL,9);
            String name=str(p,"name","Unnamed");
            item.add(label(name,15,active?MINT:FG,true),BorderLayout.NORTH);
            int n=num(p,"examples",0);
            String kind=bool(p,"trained",false)?("subject".equals(str(p,"training",""))?"Subject · ":"Color trained · ")+n+(n==1?" image":" images"):"Settings only";
            item.add(note(engine(p.getAsJsonObject("settings"))+"  ·  "+kind),BorderLayout.CENTER);
            if(focus)item.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(MINT),inset(8,8)));
            item.getAccessibleContext().setAccessibleName(name+" · "+kind);
            // CellRendererPane may paint without validating child labels on Java 8.
            item.setSize(list.getWidth(),list.getFixedCellHeight());item.doLayout();
            return item;
        }
    }
    private void clearFilter(){
        if(filter.isEnabled()){filter.setText("");filter.requestFocusInWindow();}
    }
    private void focusMatches(){
        if(!list.isEnabled() || list.getModel().getSize()==0)return;
        if(list.getSelectedIndex()<0)list.setSelectedIndex(0);
        list.ensureIndexIsVisible(list.getSelectedIndex());list.requestFocusInWindow();
    }
    private static boolean matches(JsonObject item,String[] terms){
        if(terms.length==0)return true;
        JsonObject s=item.getAsJsonObject("settings");
        String training=str(item,"training",bool(item,"trained",false)?"color":"none");
        String kind=training.equals("subject")?"subject composition trained":
                training.equals("color")?"colors palette tone trained":"none settings only";
        String mode=str(s,"mode","");
        int width=num(s,"width",0),height=num(s,"height",0);
        // Whole-video jobs take their size from the source, not the saved defaults.
        String size="video-to-video".equals(mode) || width<=0 || height<=0?"":width+" × "+height;
        String filename=str(s,"model","");
        String model=SearchTerms.modelWords(filename);
        for(ModelLibrary.Entry entry:ModelLibrary.ENTRIES){
            if(entry.file.equalsIgnoreCase(filename)){model+=" "+entry.name;break;}
        }
        return SearchTerms.matches(terms,str(item,"name","")+" "+engine(s)+" "+str(s,"renderer","")+" "+
                str(s,"route","")+" "+mode+" "+kind+" "+model+" "+size);
    }
    private void filterRows(){
        DefaultListModel<JsonObject> visible=new DefaultListModel<>();
        String[] terms=SearchTerms.terms(filter.getText());
        int index=-1;
        for(int i=0;i<catalog.size();i++){
            JsonObject row=catalog.get(i);
            if(!matches(row,terms))continue;
            if(selectedId.equals(str(row,"id","")))index=visible.size();
            visible.addElement(row);
        }
        rebuilding=true;
        try{
            list.setModel(visible);
            if(index>=0){list.setSelectedIndex(index);list.ensureIndexIsVisible(index);}
        }finally{rebuilding=false;}
        count.setText(visible.size()+" / "+catalog.size());
        count.getAccessibleContext().setAccessibleName(visible.size()+" of "+catalog.size()+" profiles shown");
        controls();
    }
    private boolean sourceAvailable(){
        String source=str(draft,"source_profile","");
        if(source.isEmpty())return true;
        for(int i=0;i<catalog.size();i++)
            if(source.equals(str(catalog.get(i),"id","")))return true;
        return false;
    }
    private void controls(){
        JsonObject selected=list.getSelectedValue();
        boolean editing=renameTarget!=null;
        boolean browsing=!busy && !editing;
        filter.setEnabled(browsing);clearFilter.setEnabled(browsing && !filter.getText().isEmpty());
        refresh.setEnabled(browsing);close.setEnabled(!writing && !editing);
        list.setEnabled(browsing);
        use.setEnabled(browsing && revision>=0 && selected!=null);
        delete.setEnabled(use.isEnabled());
        rename.setEnabled(use.isEnabled());
        String reason=moveBlock(selected);
        moveTop.setVisible(!editing);
        moveTop.setEnabled(reason==null);
        moveTop.setToolTipText(reason==null?"Move to top of all saved profiles  ·  Ctrl + Home":"Move to top  ·  "+reason);
        renameField.setEnabled(editing && !busy);
        cancelRename.setEnabled(editing && !busy);
        confirmRename.setEnabled(editing && !busy);
        boolean editable=browsing && draft!=null && sourceAvailable();
        name.setEnabled(editable);
        choose.setEnabled(editable && canTrain);
        training.setEnabled(editable && canTrain);
        sampleControls();files.repaint();
        boolean needMore=training.getSelectedIndex()==1 && samples.size()<2;
        save.setEnabled(revision>=0 && editable && !needMore);
        save.setText(samples.isEmpty() && !needMore?(activeSnapshot==null?"Save profile":"Save as new"):
                (activeSnapshot==null?"Train and save":"Train and save as new"));
        variationControls();
        String block=updateBlock(selected);
        update.setVisible(activeSnapshot!=null);
        update.setEnabled(browsing && revision>=0 && block==null);
        update.setToolTipText(block==null?"Review current settings before updating the active profile  ·  Ctrl + U":block);
        update.getAccessibleContext().setAccessibleDescription(update.getToolTipText());
        String warning=matchesActiveId(selected) && stale(selected)?"Saved settings changed. Use profile again before editing.\n":"";
        details.setText(selected!=null?warning+describe(selected.getAsJsonObject("settings")):
                catalog.isEmpty()?"Save your first profile to reuse a model and its render settings.":
                list.getModel().getSize()==0?"No matching profiles. Try another word or clear the filter.":
                "Choose a saved profile to review its settings.");
        details.setCaretPosition(0);
    }
    private void message(String text,boolean warning){
        status.setText(text); status.setForeground(warning?WARN:SOFT);status.setCaretPosition(0);
    }
    private void start(String note,boolean write){
        busy=true;writing=write;message(note,false);controls();
    }
    private void failed(String reason){
        if(closed)return;
        orderUnverified=true;
        if(renameTarget!=null)endRename();
        busy=writing=false;controls();message(reason+" Refresh to check the latest list.",true);
    }
    void refresh(){
        if(busy || renameTarget!=null)return;
        String keep=selectedId.isEmpty()?str(draft,"source_profile",""):selectedId;
        start("Loading saved profiles…",false);
        client.async(()->client.get(ROUTE).getAsJsonObject(),reply->install(reply,keep,null),this::failed);
    }
    void install(JsonObject reply,String keep,String created){
        if(closed)return;
        if(created!=null && addedProfile(reply,revision,created)==null){
            failed("Could not verify the new profile. Your draft is still here.");return;
        }
        DefaultListModel<JsonObject> rows=new DefaultListModel<>();
        boolean initial=revision<0;
        String selected=keep.isEmpty()?selectedId:keep;
        try{
            int version=num(reply,"revision",-1);
            if(version<0 || version<revision)throw new IllegalArgumentException();
            Set<String> ids=new HashSet<>();
            for(JsonElement el:reply.getAsJsonArray("profiles")){
                JsonObject p=el.getAsJsonObject();
                String id=str(p,"id","");
                if(!id.matches("[0-9a-f]{32}") || !ids.add(id) || p.getAsJsonObject("settings")==null ||
                        p.has("subject") || p.has("appearance"))throw new IllegalArgumentException();
                if(created!=null && created.equals(str(p,"name","")))selected=id;
                rows.addElement(p.deepCopy());
            }
            revision=version;
            refreshNeeded=false;orderUnverified=false;
        } catch(RuntimeException ex){failed("Could not read the model profiles.");return;}
        if(renameTarget!=null)endRename();
        busy=writing=false;
        catalog=rows;
        selectedId=initial && selected.isEmpty() && !rows.isEmpty()?str(rows.get(0),"id",""):selected;
        if(created!=null){
            name.setText("");samples.clear();training.setSelectedIndex(0);
            rebuilding=true;
            try{filter.setText("");}finally{rebuilding=false;}
        }
        filterRows();
        if(!sourceAvailable())message("The active profile is no longer available. Choose another profile or detach it in Studio.",true);
        else if(matchesActiveId(list.getSelectedValue()) && stale(list.getSelectedValue()))
            message("Saved settings changed in another window. Use profile to load them before updating, or save as new.",true);
        else if(created==null && variant.isEnabled())
            message("Save trained variation keeps a separate copy of this training. Save as new starts without it.",false);
        else message(created==null?"Choose a profile to review its settings. Applying it does not start a render.":"Saved. Select Use profile to load these settings in Studio.",false);
        if(rows.isEmpty() && name.isEnabled())name.requestFocusInWindow();
        else if(list.getModel().getSize()==0)filter.requestFocusInWindow();
        else list.requestFocusInWindow();
    }

    private void sampleControls(){
        boolean edit=canTrain && !closed && !busy && renameTarget==null && !samples.isEmpty();
        recent.setEnabled(!closed && !busy && renameTarget==null && canTrain && sourceAvailable() &&
                revision>=0 && samples.size()<MAX_IMAGES);
        int count=files.getSelectedIndices().length;
        boolean needMore=training.getSelectedIndex()==1 && samples.size()<2;
        imageCount.setText(needMore?(samples.isEmpty()?"Add at least two similar images":"1 of 12  ·  Add one more image"):
                samples.isEmpty()?"No images selected":samples.size()+" of 12  ·  "+(count==0?"Shift or Ctrl to select":count+" highlighted"));
        files.setEnabled(edit);
        clear.setEnabled(edit);
        remove.setEnabled(edit && count>0);
        first.setEnabled(edit && subject() && count==1 && files.getSelectedIndex()>0);
    }
    private void makeFirst(){
        if(closed || busy || renameTarget!=null || !first.isEnabled())return;
        int index=files.getSelectedIndex();
        if(!subject() || index<1 || index>=samples.size() || files.getSelectedIndices().length!=1)return;
        Object path=samples.remove(index);
        samples.add(0,path);files.setSelectedIndex(0);files.ensureIndexIsVisible(0);
        files.requestFocusInWindow();controls();
        message("The first image sets the framing ratio for the subject guide.",false);
    }
    private void removeExamples(boolean all){
        if(closed || busy || renameTarget!=null || !canTrain || samples.isEmpty())return;
        int[] selected=files.getSelectedIndices();
        if(!all && selected.length==0)return;
        boolean reframe=subject() && !all && selected[0]==0;
        files.clearSelection();
        if(all)samples.clear();
        else for(int i=selected.length-1;i>=0;i--)samples.remove(selected[i]);
        controls();
        if(samples.isEmpty())choose.requestFocusInWindow();
        else{
            files.ensureIndexIsVisible(Math.min(selected[0],samples.size()-1));
            files.requestFocusInWindow();
        }
        message((reframe && !samples.isEmpty()?"The new first image sets subject framing. ":"Images removed from the draft. ")+
                "Original files are unchanged.",false);
    }
    private void recentPictures(){
        if(recent.isEnabled())prepareRecent().show(root);
    }
    NativeRecentExamples prepareRecent(){
        final List<Object> before=Collections.list(samples.elements());
        return new NativeRecentExamples(client,before,MAX_IMAGES,entries->{
            if(!recent.isEnabled() || closed || busy || renameTarget!=null ||
                    !before.equals(Collections.list(samples.elements())))return;
            LinkedHashSet<Object> combined=new LinkedHashSet<>(before);
            combined.addAll(entries);
            if(combined.size()>MAX_IMAGES){message("Choose up to 12 images in total.",true);return;}
            files.clearSelection();
            for(Object entry:combined)if(!samples.contains(entry))samples.addElement(entry);
            controls();files.ensureIndexIsVisible(before.size());files.requestFocusInWindow();
            message("Recent pictures added to the draft. Training starts only after you confirm Train and save.",false);
        });
    }
    private void choose(){
        JFileChooser picker=new JFileChooser();
        picker.setDialogTitle("Choose up to 12 local images");
        picker.setMultiSelectionEnabled(true);
        picker.setAcceptAllFileFilterUsed(false);
        picker.setFileFilter(new FileNameExtensionFilter("PNG and JPEG images","png","jpeg","jpg"));
        if(picker.showOpenDialog(root)!=JFileChooser.APPROVE_OPTION)return;
        Set<Object> chosen=new LinkedHashSet<>(Collections.list(samples.elements()));
        for(File file:picker.getSelectedFiles())chosen.add(file.toPath().toAbsolutePath().normalize());
        if(chosen.size()>MAX_IMAGES){message("Choose 12 or fewer images. Your previous selection is unchanged.",true);return;}
        files.clearSelection();samples.clear(); for(Object file:chosen)samples.addElement(file);
        if(!samples.isEmpty()){files.ensureIndexIsVisible(0);files.requestFocusInWindow();}
        controls();message("Review your images, then choose Train and save to analyze them locally.",false);
    }

    static JsonObject filtered(JsonObject source){
        if(source.has("source_profile") && !str(source,"source_profile","").matches("[a-f0-9]{32}"))return null;
        JsonObject s=obj();
        for(String key:FIELDS)if(source.has(key) && source.get(key).isJsonPrimitive())s.add(key,source.get(key));
        return s;
    }
    static String checkedName(String input){
        String s=input.trim();
        if(s.isEmpty() || s.length()>64 || s.matches("(?is).*(?:[\\p{Cntrl}\\p{Cf}:/\\\\=]|\\bbearer\\s+|\\b(?:password|api[_ -]?key|secret|token)\\s+).*"))
            throw new Problem(400,"Use a profile name up to 64 characters without paths or private details.");
        return s;
    }
    static void validateImage(Path file)throws IOException {
        NativeClient.local(file);
        String fileName=file.getFileName().toString().toLowerCase(Locale.ROOT);
        if(!fileName.matches(".+\\.(png|jpe?g)") || !Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)
                || Files.size(file)<16 || Files.size(file)>32L*1024*1024)
            throw new Problem(400,"Select local PNG or JPEG images up to 32 MiB each.");
        // Only check the signature here. The memory-limited training worker checks dimensions and decodes.
        try(DataInputStream in=new DataInputStream(Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS))){
            if(fileName.endsWith(".png") ? in.readLong()!=0x89504e470d0a1a0aL : in.readUnsignedShort()!=0xffd8)
                throw new Problem(400,"One file does not match its image type. Choose a PNG or JPEG image.");
        }
    }
    private boolean ask(String title,String question){
        Object[] buttons={title,"Cancel"};
        Object body=question;
        if("Save trained variation".equals(title)){
            // Keep even long checkpoint names readable, without treating any filename as markup.
            JTextArea review=text("Review this trained variation",16);
            review.setFont(font(14,false));review.setEditable(false);review.setBorder(inset(10,12));
            review.setText(question);review.setCaretPosition(0);
            JScrollPane pane=scroll(review,PANEL);
            Rectangle area=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            pane.setPreferredSize(new Dimension(Math.min(500,area.width-160),Math.min(334,area.height-180)));
            body=pane;
        }
        return JOptionPane.showOptionDialog(root,body,title,JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE,null,buttons,buttons[1])==0;
    }
    private boolean discard(){
        return name.getText().trim().isEmpty() && samples.isEmpty() ||
                confirmation.test("Discard draft","Discard this unsaved profile name and image selection?");
    }
    private void close(){
        if(renameTarget!=null){cancelRename();return;}
        if(writing || !discard())return;
        closed=true;dialog.dispose();
    }
    private void use(){
        JsonObject p=list.getSelectedValue();
        if(!use.isEnabled() || p==null || !discard())return;
        closed=true;
        if(dialog!=null)dialog.dispose();
        apply.accept(p.deepCopy());
    }
    private String moveBlock(JsonObject selected){
        if(closed || busy || rebuilding || renameTarget!=null)return "Finish the current action first.";
        if(orderUnverified || refreshNeeded || revision<0)return "Refresh the saved list before changing its order.";
        if(selected==null || !selectedId.equals(str(selected,"id","")) || !catalog.contains(selected))
            return "Select a saved profile to move it to the top.";
        if(matchesActiveId(selected) && stale(selected))return "The active profile changed. Use profile again before moving it.";
        if(catalog.firstElement()==selected)return "Already first in the saved list.";
        return null;
    }
    private void moveSelectedFirst(){
        final JsonObject selected=list.getSelectedValue();
        if(moveBlock(selected)!=null)return;
        final int version=revision;
        final String id=str(selected,"id","");
        // Check the entire unfiltered order. A single visible match may still be last overall.
        final DefaultListModel<JsonObject> original=catalog;
        final JsonArray expected=new JsonArray();
        expected.add(selected.deepCopy());
        for(int i=0;i<original.size();i++){
            JsonObject row=original.get(i);
            if(row!=selected)expected.add(row.deepCopy());
        }
        start("Moving the selected profile to the top…",true);
        client.async(()->client.post(ROUTE+"/"+id+"/first",obj("revision",version)),reply->{
            if(closed || version!=revision || catalog!=original)return;
              int next=num(reply,"revision",-1);
              if(next<=version || !Integer.toString(next).equals(String.valueOf(reply.get("revision")))
                      || !expected.equals(reply.get("profiles"))){
                failed("Could not verify the new order.");return;
            }
            install(reply,id,null);
            if(revision>version){
                list.ensureIndexIsVisible(0);
                message("Moved to the top of all saved profiles. Studio and your draft are unchanged.",false);
            }
        },failure->{if(!closed && version==revision && catalog==original)failed(failure);});
    }
    private void delete(){
        JsonObject p=list.getSelectedValue();
        if(closed || !delete.isEnabled() || p==null)return;
        final String id=str(p,"id","");
        final int version=revision;
        final DefaultListModel<JsonObject> original=catalog;
        boolean active=id.equals(activeId);
        String question="Delete “"+str(p,"name","")+"” and its saved settings"+
                (bool(p,"trained",false)?" and training":"")+"?\nOriginal images and model files stay in place.";
        if(active){
            question+="\n\nThis profile is active in Studio. Deleting it will detach it and keep your form values.";
            if(!name.getText().trim().isEmpty() || !samples.isEmpty())
                question+="\nYour draft name and selected images will stay here.";
            if(draft!=null && "local".equals(str(draft,"renderer","")))
                question+="\nFuture saves will use the current Models and Computers choices.";
        }
        if(!confirmation.test("Delete profile",question) || closed || original!=catalog || revision!=version ||
                p!=list.getSelectedValue() || !delete.isEnabled())return;
        final JsonArray remaining=new JsonArray();
        for(int i=0;i<original.size();i++)if(original.get(i)!=p)remaining.add(original.get(i).deepCopy());
        start("Deleting profile…",true);
        client.async(()->client.post(ROUTE+"/"+id+"/delete",obj("revision",version)),reply->{
            if(closed || original!=catalog || version!=revision)return;
            if(num(reply,"revision",-1)<=version || !remaining.equals(reply.get("profiles"))){
                failed("Could not verify the deletion. Your draft is still here.");return;
            }
            install(reply,"",null);
            if(revision<=version)return;
            if(id.equals(activeId)){
                activeId="";
                activeSnapshot=updatedSettings=updatePayload=null;
                updateError=null;
                if(draft!=null){
                    draft.remove("source_profile");
                    description.setText(describe(draft));description.setCaretPosition(0);
                    describeTraining.run();
                }
                controls();root.revalidate();
                message(draft==null?"Profile deleted. Studio kept your form values.":
                        "Profile deleted. Your draft is still available. Review the model before saving.",false);
            }else message("Profile deleted.",false);
            deleted.accept(id);
        },reason->{if(!closed && original==catalog && version==revision)failed(reason);});
    }
    private void beginRename(){
        JsonObject selected=list.getSelectedValue();
        if(closed || !rename.isEnabled() || selected==null)return;
        // Keep the editor independent from the right-hand draft and its files.
        renameTarget=selected.deepCopy();
        renameRevision=revision;
        count.setText("Rename profile");
        renameField.setText(str(selected,"name",""));
        actionCards.show(savedActions,"rename");
        controls();
        message("Enter a new name of up to 64 characters. Press Enter to save or Esc to cancel. Settings and training stay the same.",false);
        renameField.requestFocusInWindow();renameField.selectAll();
    }
    private void endRename(){
        renameTarget=null;
        renameField.setText("");
        count.setText(list.getModel().getSize()+" / "+catalog.size());
        actionCards.show(savedActions,"browse");
    }
    private void cancelRename(){
        if(renameTarget==null || busy)return;
        endRename();controls();list.requestFocusInWindow();message("Profile name unchanged.",false);
    }
    private boolean duplicate(String title,String exceptId){
        for(int i=0;i<catalog.size();i++){
            JsonObject item=catalog.get(i);
            if(!exceptId.equals(str(item,"id","")) && title.equalsIgnoreCase(str(item,"name","")))return true;
        }
        return false;
    }
    private void renameSelected(){
        if(closed || busy || renameTarget==null)return;
        final JsonObject target=renameTarget;
        final String id=str(target,"id","");
        final int version=renameRevision;
        if(version!=revision || !id.equals(str(list.getSelectedValue(),"id",""))){
            failed("The selected profile changed.");return;
        }
        final String title;
        try{
            title=checkedName(renameField.getText());
            if(duplicate(title,id))throw new Problem(400,"That profile name is already in use. Choose another name.");
        }catch(Problem invalid){
            message(invalid.getMessage(),true);renameField.requestFocusInWindow();renameField.selectAll();return;
        }
        if(title.equals(str(target,"name",""))){cancelRename();return;}
        start("Renaming profile…",true);
        client.async(()->client.post(ROUTE+"/"+id+"/rename",obj("revision",version,"name",title)),reply->{
            if(closed || renameTarget!=target)return;
            // Resolve by ID even if the server reordered the rows, and never
            // accept a stale response or a replaced model as a successful rename.
            JsonObject expected=target.deepCopy();expected.addProperty("name",title);
            if(revision!=version || num(reply,"revision",-1)<=version || !reply.has("profiles") ||
                    !reply.get("profiles").isJsonArray() || !reply.getAsJsonArray("profiles").contains(expected)){
                failed("Could not verify the new profile name.");return;
            }
            install(reply,id,null);
            if(revision>version){
                renamed.accept(expected);
                if(sourceAvailable())message("Profile renamed. Settings and training are unchanged.",false);
            }
        },reason->{if(renameTarget==target)failed(reason);});
    }

    /** Capture the Studio form once. Only an update or an explicit trained
     * variation includes the active color or redraw level. */
    void editActive(JsonObject active,int level,Consumer<JsonObject> onUpdated){
        if(active!=null)activeId=str(active,"id","");
        if(active==null || draft==null || !str(active,"id","").equals(str(draft,"source_profile","-")))return;
        activeSnapshot=active.deepCopy();updated=onUpdated;
        updatePayload=draft.deepCopy();
        for(String key:new String[]{"source_profile","model","route","checkpoint"})updatePayload.remove(key);
        try{
            // The existing saved model is supplied explicitly. This is the same
            // offline normalization used by the settings endpoint, without a probe.
            updatedSettings=ProfileRender.identify(updatePayload,activeSnapshot);
            String training=str(active,"training",bool(active,"trained",false)?"color":"none");
            boolean subject="subject".equals(training);
            if(subject && (num(updatedSettings,"width",0)>1536 || num(updatedSettings,"height",0)>1536))
                throw new Problem(400,"Choose up to 1536 pixels per side for a subject profile.");
            String key=subject && "local".equals(str(updatedSettings,"renderer",""))?"subject_redraw":
                    "color".equals(training)?"color_mix":null;
            if(key!=null){
                if(level<(subject?10:0) || level>(subject?85:100))throw new Problem(400,"Check the trained slider in Studio.");
                updatePayload.addProperty(key,level);
                updatedSettings.addProperty(key,level);
                description.setText(describe(draft)+"\n"+(subject?"AI redraw ":"Color mix ")+level+"%");
                description.setCaretPosition(0);
            }
        }catch(Problem bad){updateError=bad.getMessage();}
        controls();root.revalidate();
    }
    private boolean matchesActiveId(JsonObject row){
        return activeSnapshot!=null && row!=null && str(activeSnapshot,"id","").equals(str(row,"id","-"));
    }
    private boolean stale(JsonObject row){
        if(!matchesActiveId(row))return true;
        for(String field:new String[]{"settings","trained","training","examples"})
            if(!Objects.equals(activeSnapshot.get(field),row.get(field)))return true;
        return false;
    }
    private String activeBlock(JsonObject selected){
        if(!matchesActiveId(selected))return "Select the active Studio profile in the list.";
        if(refreshNeeded)return "Refresh the profile list before trying again.";
        if(stale(selected))return "Saved settings changed. Use profile to load the latest settings first.";
        if(updateError!=null)return updateError;
        return null;
    }
    private String updateBlock(JsonObject selected){
        String block=activeBlock(selected);
        if(block!=null)return block;
        if(updatedSettings.equals(selected.get("settings")))return "Studio already matches these saved settings.";
        return null;
    }
    private boolean trainedActive(){
        return canTrain && bool(activeSnapshot,"trained",false) && str(activeSnapshot,"training","").matches("color|subject");
    }
    private String variationBlock(JsonObject selected){
        if(!trainedActive())return "Use a trained profile in Studio first.";
        String block=activeBlock(selected);
        if(block!=null)return block;
        if(!samples.isEmpty())return "Clear the new images to keep the active profile’s existing training.";
        if(catalog.size()>=64)return "The profile limit is 64. Remove an unused profile first.";
        return null;
    }
    private void variationControls(){
        boolean trained=trainedActive();
        variant.setVisible(trained);
        String block=variationBlock(list.getSelectedValue());
        variant.setEnabled(!closed && !busy && renameTarget==null && revision>=0 && block==null);
        variant.setToolTipText(block==null?"Enter a new name to copy the active training and current settings into a separate profile.":block);
        variant.getAccessibleContext().setAccessibleDescription(variant.getToolTipText());
        save.setToolTipText(trained && samples.isEmpty()?"Save settings only. Use Save trained variation to copy existing training.":null);
    }
    private String variationReview(JsonObject source,String title){
        boolean subject="subject".equals(str(source,"training",""));
        int count=num(source,"examples",0);
        return "New profile    "+title+"\nFrom    "+str(source,"name","")+"\n"+
                (subject?"Subject and composition":"Color and tone")+"   ·   "+count+" training image"+(count==1?"":"s")+"\n\n"+
                describe(updatedSettings)+"\n\n"+
                "This saves an independent copy of the training on this computer.\n"+
                "Deleting the original profile leaves this copy in place.\n"+
                (subject?"The guide can reproduce recognizable details. Keep both copies private.\n":"")+
                "The original profile and your Studio draft stay unchanged.";
    }
    /** A save may clear a draft only after the server confirms one new ID and preserves all previous rows. */
    private JsonObject addedProfile(JsonObject reply,int version,String title){
        if(num(reply,"revision",-1)<=version || !reply.has("profiles") || !reply.get("profiles").isJsonArray())return null;
        JsonArray rows=reply.getAsJsonArray("profiles");
        if(rows.size()!=catalog.size()+1)return null;
        Set<String> existing=new HashSet<>();
        for(int i=0;i<catalog.size();i++){
            JsonObject row=catalog.get(i);
            if(!rows.contains(row))return null;
            existing.add(str(row,"id",""));
        }
        for(JsonElement element:rows){
            if(!element.isJsonObject())return null;
            JsonObject row=element.getAsJsonObject();
            String id=str(row,"id","");
            if(existing.contains(id))continue;
            if(!id.matches("[a-f0-9]{32}") || !title.equals(str(row,"name","")) ||
                    !row.has("settings") || !row.get("settings").isJsonObject() ||
                    row.has("subject") || row.has("appearance"))return null;
            return row;
        }
        return null;
    }
    private boolean verifiedVariation(JsonObject reply,JsonObject source,int version,String title,JsonObject settings){
        JsonObject row=addedProfile(reply,version,title);
        if(row==null)return false;
        JsonObject expected=source.deepCopy();
        expected.add("id",row.get("id"));expected.addProperty("name",title);expected.add("settings",settings);
        return expected.equals(row);
    }
    private boolean verifiedSave(JsonObject reply,int version,String title,int count,boolean subject,JsonObject submitted){
        JsonObject row=addedProfile(reply,version,title);
        boolean trained=count>0;
        String training=subject?"subject":trained?"color":"none";
        if(row==null || num(row,"examples",-1)!=count || bool(row,"trained",!trained)!=trained ||
                !training.equals(row.has("training")?str(row,"training",""):trained?"color":"none"))return false;
        JsonObject saved=row.getAsJsonObject("settings");
        for(String field:submitted.keySet()){
            if(field.equals("source_profile") || field.equals("checkpoint"))continue;
            if(!submitted.get(field).equals(saved.get(field)))return false;
        }
        return true;
    }
    private void saveVariation(){
        if(closed || busy || renameTarget!=null || !variant.isEnabled())return;
        final JsonObject selected=list.getSelectedValue();
        String block=variationBlock(selected);
        if(block!=null){message(block,true);return;}
        final String title;
        try{
            title=checkedName(name.getText());
            if(duplicate(title,""))throw new Problem(400,"Enter a different name for the new trained variation.");
        }catch(Problem problem){
            message(problem.getMessage(),true);
            settingsScroll.getViewport().setViewPosition(new Point());
            name.requestFocusInWindow();name.selectAll();return;
        }
        final int version=revision;
        final JsonObject expected=updatedSettings.deepCopy();
        final JsonObject body=obj("revision",version,"name",title,"settings",updatePayload.deepCopy());
        if(!confirmation.test("Save trained variation",variationReview(selected,title)))return;
        if(closed || busy || renameTarget!=null || version!=revision || selected!=list.getSelectedValue() ||
                !title.equals(name.getText().trim()) || variationBlock(selected)!=null || !expected.equals(updatedSettings))return;
        start("Saving a separate copy of the trained profile…",true);
        client.async(()->client.post(ROUTE+"/"+str(selected,"id","")+"/variant",body),reply->{
            if(closed || version!=revision)return;
            if(!verifiedVariation(reply,selected,version,title,expected)){
                refreshNeeded=true;failed("Could not verify the new trained variation.");return;
            }
            install(reply,"",title);
            if(revision>version)message("Trained variation saved. Studio still uses the original. Choose Use profile to switch.",false);
        },reason->{if(!closed && version==revision){refreshNeeded=true;failed(reason);}});
    }
    private static String formatted(JsonObject settings,String key){
        if(!settings.has(key))return key.equals("seed")?"Random":"Default";
        if(key.equals("strength"))return Math.round(settings.get(key).getAsDouble()*100)+"%";
        if(key.equals("color_mix") || key.equals("subject_redraw"))return num(settings,key,0)+"%";
        if(key.equals("stabilize") || key.equals("ai_restyle"))return bool(settings,key,false)?"On":"Off";
        return settings.get(key).getAsString();
    }
    private static String review(JsonObject current,JsonObject after){
        JsonObject before=current.getAsJsonObject("settings");
        StringBuilder message=new StringBuilder("Update “").append(NativeClient.compact(str(current,"name",""),42)).append("” from Studio?\n\n");
        String[][] fields={{"width","Width"},{"height","Height"},{"steps","Steps"},{"cfg","Guidance"},
                {"seed","Seed"},{"strength","Strength"},{"frames","Frames"},{"fps","Frames per second"},
                {"segments","Segments"},{"stabilize","Stabilization"},{"ai_restyle","AI restyle"},
                {"color_mix","Color mix"},{"subject_redraw","AI redraw"}};
        for(String[] entry:fields){
            String key=entry[0];
            if(!Objects.equals(before.get(key),after.get(key)))
                message.append(entry[1]).append("   ").append(formatted(before,key)).append("  →  ")
                        .append(formatted(after,key)).append('\n');
        }
        return message.append("\nThe model, sharing route and training stay the same.\nYour draft name and selected pictures stay separate.").toString();
    }
    private void updateSelected(){
        if(closed || busy || renameTarget!=null || activeSnapshot==null)return;
        JsonObject selected=list.getSelectedValue();
        String block=updateBlock(selected);
        if(block!=null){message(block,true);return;}
        final int version=revision;
        final String id=str(selected,"id","");
        final JsonObject expected=selected.deepCopy();
        expected.add("settings",updatedSettings.deepCopy());
        if(!confirmation.test("Update saved settings",review(selected,updatedSettings)))return;
        // A nested confirmation dialog may allow pending list callbacks to run.
        if(closed || busy || selected!=list.getSelectedValue() || version!=revision || updateBlock(selected)!=null)return;
        JsonObject body=obj("revision",version,"settings",updatePayload.deepCopy());
        start("Updating saved settings…",true);
        client.async(()->client.post(ROUTE+"/"+id+"/settings",body),reply->{
            if(closed || version!=revision)return;
            if(num(reply,"revision",-1)<=version || !reply.has("profiles") || !reply.get("profiles").isJsonArray()
                    || !reply.getAsJsonArray("profiles").contains(expected)){
                refreshNeeded=true;failed("Could not verify the updated settings.");return;
            }
            install(reply,id,null);
            if(revision<=version)return;
            activeSnapshot=expected.deepCopy();
            updated.accept(expected.deepCopy());
            controls();
            message("Saved settings updated. Your model and training are unchanged.",false);
        },reason->{if(!closed && version==revision){refreshNeeded=true;failed(reason);}});
    }
    private void save(){
        if(!save.isEnabled())return;
        final String title;
        try{title=checkedName(name.getText());}catch(Problem e){message(e.getMessage(),true);name.requestFocusInWindow();return;}
        if(catalog.size()>=64){message("Delete an unused profile before adding another. The limit is 64.",true);return;}
        if(duplicate(title,"")){
            message("That profile name is already in use. Choose another name.",true);
            name.requestFocusInWindow();return;
        }
        List<Object> files=Collections.list(samples.elements());
        if(files.size()>MAX_IMAGES || !files.isEmpty() && !canTrain){
            message("Choose up to 12 images for a still image workflow.",true);return;
        }
        final boolean learnSubject=subject();
        if(learnSubject && (num(draft,"width",0)>1536 || num(draft,"height",0)>1536)){
            message("Select a size of 1536 pixels or smaller per side in Studio.",true);return;
        }
        final int version=revision;
        int sessionCount=0;
        for(Object entry:files)if(entry instanceof NativeRecentExamples.Item)sessionCount++;
        String sessionNote=sessionCount==0?"":"\n"+sessionCount+" from Recent jobs. Training copies stay on this computer.";
        if(!files.isEmpty() && !confirmation.test("Train and save",(learnSubject?
                "Learn a subject guide from "+files.size()+" images on this computer?\nThe private profile can reproduce recognizable details.\nOnly use images you have permission to train with.":
                "Use "+files.size()+" local image"+(files.size()==1?"":"s")+" to learn color and tone?\nThis saves a new profile without changing the original files.")+sessionNote))return;
        if(closed || busy || version!=revision || !save.isEnabled() || learnSubject!=subject() ||
                !title.equals(name.getText().trim()) || !files.equals(Collections.list(samples.elements())))return;
        final JsonObject submitted=draft.deepCopy();
        final DefaultListModel<JsonObject> original=catalog;
        start(files.isEmpty()?"Saving profile…":"Checking training images…",true);
        client.async(()->{
            for(Object entry:files){
                if(entry instanceof Path)validateImage((Path)entry);
                else if(!(entry instanceof NativeRecentExamples.Item))throw new Problem(400,"Choose a local image or a recent picture.");
            }
            if(!files.isEmpty() && num(client.get(ROUTE).getAsJsonObject(),"revision",-1)!=version)
                throw new Problem(409,"The profile list changed in another window.");
            if(learnSubject && "local".equals(str(submitted,"renderer",""))){
                JsonObject engine=client.get("api/local").getAsJsonObject().getAsJsonObject("engine");
                if(!"local".equals(str(engine,"route","")))throw new Problem(409,"Choose local only in Computers for subject training.");
            }
            JsonArray examples=new JsonArray();
            try{
                for(Object file:files){
                    int position=examples.size()+1;
                    EventQueue.invokeLater(()->{if(!closed && writing)message("Preparing image "+position+" of "+files.size()+" on this computer…",false);});
                    if(file instanceof Path)examples.add(client.uploadExample((Path)file));
                    else{
                        NativeRecentExamples.Item item=(NativeRecentExamples.Item)file;
                        JsonObject uploaded;
                        try{uploaded=client.post("api/jobs/"+item.id+"/example",obj());}
                        catch(Problem problem){
                            if(problem.code==404)throw new Problem(404,"Recent picture "+position+" is unavailable. Remove it or choose a saved file.");
                            throw problem;
                        }
                        examples.add(NativeClient.mediaId(uploaded));
                        if(uploaded.has("kind") && !"image".equals(str(uploaded,"kind","")))
                            throw new Problem(415,"Choose a finished still picture for training.");
                    }
                }
                JsonObject request=obj("revision",version,"name",title,"settings",submitted,"examples",examples);
                if(learnSubject)request.addProperty("training","subject");
                return client.post(ROUTE,request);
            }catch(IOException | RuntimeException failure){
                if(examples.size()>0)try{client.post(ROUTE+"/discard",obj("examples",examples));}
                catch(IOException | RuntimeException ignored){/* Isolated examples also expire on the server. */}
                throw failure;
            }
        },reply->{
            if(closed || revision!=version || catalog!=original)return;
            if(!title.equals(name.getText().trim()) || !files.equals(Collections.list(samples.elements())) ||
                    learnSubject!=(training.getSelectedIndex()==1) || !submitted.equals(draft)){
                failed("The draft changed during the save. Your latest edits are still here.");return;
            }
            if(!verifiedSave(reply,version,title,files.size(),learnSubject,submitted)){
                failed("Could not verify the saved profile. Your draft is still here.");return;
            }
            install(reply,"",title);
        },reason->{if(!closed && revision==version && catalog==original)failed(reason);});
    }
}
