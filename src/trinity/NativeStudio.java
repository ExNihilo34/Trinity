package trinity;

import com.google.gson.*;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.*;
import static trinity.NativeTheme.*;
import static trinity.NativeClient.*;
import static trinity.Util.*;

/** Desktop controls for the same local Studio queue used by the browser. */
final class NativeStudio {
    private static final String[] MODES={"text-to-image","image-to-image","image-to-video","video-to-video"};
    private static final String[][] IDEAS={
        {"Blue whale in space, purple galaxy and stars","Mountain lake at sunset","Pine forest, snow and aurora","Coastal cliffs in moonlight","City skyline in the rain"},
        {"Warm cinematic colors","Vintage film","Monochrome ink sketch","Vivid neon","Cool pastel colors"},
        {"Slow zoom in, drifting snow","Pan left, sparkles","Slow zoom out, rain","Still camera, fireflies"},
        {"Cinematic, warm tones","Vintage film","Monochrome ink sketch","Vivid neon","Cool pastel colors"}
    };
    final JPanel root=panel(new BorderLayout(0,13));
    private final NativeClient client;
    private final JComboBox<String> mode=choice("Mode",new String[]{"Text to image","Image to image","Image to video","Video to video"});
    private final NativeOptions options=new NativeOptions();
    private final JButton[] workflows=new JButton[4];
    private final JComboBox<String> renderer=choice("Renderer",new String[]{"Java  ·  Scenes and effects","ComfyUI  ·  Local models","Local AI  ·  Selected model"});
    private final JComboBox<String> size=choice("Dimensions",new String[]{"512 × 512"});
    private String lastSize="512 × 512";
    private final JComboBox<String> checkpoint=choice("Checkpoint",new String[]{"Default checkpoint"});
    private final JComboBox<String> ideas=choice("Example prompts",new String[]{"Try an example…"});
    private final JComboBox<Integer> frames=choice("Frames",NativeOptions.range(5,81,4));
    private final JComboBox<Integer> fps=choice("Frames per second",NativeOptions.range(1,60,1));
    private final JTextArea prompt=text("Describe a scene, lighting and style…",3), status=text("Studio status",2);
    private final JTextField seed=new JTextField(""){
        @Override protected void paintComponent(Graphics graphics){
            super.paintComponent(graphics);
            if(getDocument().getLength()==0 && !hasFocus()){
                Graphics2D g=smooth(graphics);g.setColor(SOFT);g.setFont(getFont());
                g.drawString("Random",1,(getHeight()-g.getFontMetrics().getHeight())/2+g.getFontMetrics().getAscent());
                g.dispose();
            }
        }
    };
    private final JButton attach=button("Browse",false,this::choose);
    private final JCheckBox webSearch=new JCheckBox("Search web before generating");
    private final JTextArea publicQuery=text("Public reference search",2);
    private final JPanel searchBox=column(4,webSearch,publicQuery);
    private String searched="";
    private final JButton references=button("Web references",false,this::references);
    private final JButton refine=button("Refine with Oracle",false,this::refine);
    private boolean refining;
    private long promptRevision;
    private final JLabel count=note("0 / 2,000");
    private final JButton rainControl=button("Pause rain",false,this::toggleRain);
    private final JButton advanced=button("Advanced settings",false,this::toggleAdvanced);
    private final JPanel dimensions=panel(new BorderLayout()),description=panel(new BorderLayout());
    private final JPanel engine=panel(new BorderLayout());
    private final JPanel extra=panel(new BorderLayout());
    private boolean configuring;
    private final JButton create=button("Create",true,this::submit),cancel=button("Cancel",false,this::cancel);
    private final JButton save=button("Save as…",true,() -> save(false)),play=button("Open player",false,this::play);
    private final JButton toggle=button("Play here",false,this::togglePlayback),restyle=button("Restyle",false,() -> reuse(3));
    private final JPanel playbackActions=line(restyle,toggle,8);
    private final Timer playback=new Timer(16,e -> advance());
    private NativeClip clip;
    private AtomicBoolean cancelled;
    private final JButton project=button("Save project…",false,() -> save(true));
    private final JButton adjust=button("Mnemosyne adjustments…",false,this::adjust);
    private NativeAdjustments.Settings adjustments=new NativeAdjustments.Settings();
    private final JLabel filename=label("",14,FG,true),sourceInfo=note(""),thumbnail=note(""),connection=note(""),kind=label("Preview",17,FG,true);
    private final JPanel attachment=surface(new BorderLayout(10,0),SIDE,11);
    private final JPanel motion=panel(new GridLayout(1,3,8,0));
    private final JButton edit=button("Edit",false,() -> reuse(1)),animate=button("Animate",false,() -> reuse(2));
    private final JButton refineImage=button("Refine image",true,this::refineImage);
    private final JButton compare=button("Compare",false,this::compare);
    private final java.util.LinkedHashMap<String,String> parents=new java.util.LinkedHashMap<>();
    private final NativeWorkspace.Results outputs;
    private final JButton zoom=button("100%",false,this::zoom);
    private final JButton clear=button("",false,this::clearPreview);
    private final JButton suggestion=button("Load an example",false,this::suggest);
    private final JLabel statusIcon=label("",14,MINT,true);
    private int example;
    private static final java.util.regex.Pattern STEPS=java.util.regex.Pattern.compile("\\bStep ([0-9]{1,4}) of ([0-9]{1,4})\\b");
    private boolean draft=true;
    private JScrollPane settings;
    private final JProgressBar progress=new JProgressBar();
    private final NativeStudioPreview preview=new NativeStudioPreview();
    private final Timer rain=new Timer(125,e -> {
        Window w=SwingUtilities.getWindowAncestor(root);
        if(root.isShowing() && (!(w instanceof Frame) || (((Frame)w).getExtendedState()&Frame.ICONIFIED)==0))preview.rain();
    });
    private Path source;
    private String id="",lastExample="",sourceId="",resultPrompt="",resultRenderer="";
    private boolean active,submitting,polling,video,ready,checking,available;
    private int probe,epoch;
    private int lostUpdates;
    private final PromptDrafts drafts=new PromptDrafts(prompt,seed,options.negative);
    private long started;

    NativeStudio(NativeClient client) { this(client,null); }
    NativeStudio(NativeClient client, Path data) {
        this.client=client;
        root.setBorder(BorderFactory.createEmptyBorder(5,17,16,17));
        JButton folder=button("Library",false,() -> {
            if(busy()){info("Finish or cancel the current render before opening the library.");return;}
            pause();
            try {
                NativeLibrary.open(root,client,data,(file,target)->{
                    if(busy())return;
                    clearPreview();
                    mode.setSelectedIndex(target);
                    if(choose(file)){
                        info("Source selected from your library. Review the prompt and settings.");
                        prompt.requestFocusInWindow();
                    }
                });
            } catch(Problem problem){error(problem.getMessage());}
        });
        if(data!=null) {
            key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control G"),"Library",()->folder.doClick(0));
            key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control shift O"),"Output folder",
                ()->client.async(()->{client.openRenders(data);return true;},ignored->{},this::error));
        }
        folder.setVisible(data!=null);
        folder.setIcon(glyph("folder",16,MINT));
        create.setIcon(glyph("spark",17,SIDE));
        adjust.setIcon(glyph("sliders",16,MINT));
        rainControl.setIcon(glyph("rain",16,MINT));
        save.setIcon(glyph("download",15,SIDE));
        play.setIcon(glyph("external",15,MINT));
        play.setToolTipText("Open this MP4 in your computer's video player.");
        toggle.setIcon(glyph("play",15,MINT));
        restyle.setIcon(glyph("edit",15,MINT));
        restyle.setToolTipText("Use this result as the source for Video to video.");
        preview.addHierarchyListener(e -> {
            if((e.getChangeFlags()&java.awt.event.HierarchyEvent.SHOWING_CHANGED)!=0 && !preview.isShowing())pause();
        });
        folder.setToolTipText("Browse saved work (Ctrl+G) or open the output folder directly (Ctrl+Shift+O).");
        JButton browser=button("Browser",false,() -> client.browser(this::error));
        browser.setIcon(glyph("external",15,MINT));
        JButton models=button("Models",false,() -> ModelLibrary.open(root,this::health));
        JButton computers=button("Computers",false,() -> WorkerWindow.open(root,this::health));
        models.setToolTipText("Choose a local model or download another one.");
        computers.setToolTipText("Choose whether to share rendering with another computer.");
        root.add(NativeWorkspace.masthead(models,computers,folder,browser),BorderLayout.NORTH);
        frames.setSelectedItem(33);fps.setSelectedItem(12);
        size.addActionListener(e -> selectSize());
        create.setBorder(inset(13,14));create.setFont(font(15,true));
        prompt.setBorder(null);
        seed.setOpaque(false);seed.setBackground(PANEL);seed.setForeground(FG);seed.setCaretColor(MINT);
        seed.setFont(font(14,false));seed.setBorder(null);
        seed.getAccessibleContext().setAccessibleName("Optional seed");
        checkpoint.setVisible(false);
        JPanel input=NativeWorkspace.focusPanel(prompt,scroll(prompt,PANEL),12,107);
        JPanel seedField=NativeWorkspace.focusPanel(seed,seed,10,size.getPreferredSize().height);
        seed.setToolTipText("Leave blank for a new seed each time, or use a number from 0 to 2147483647.");
        JButton retry=button("Check",false,this::health);
        retry.setBorder(inset(3,6));retry.setFont(font(13,true));retry.putClientProperty("quiet",true);
        retry.setIcon(glyph("refresh",14,MINT));retry.setToolTipText("Check renderer availability  ·  F5");
        JPanel grid=panel(new GridLayout(2,2,7,7));
        String[] icons={"photo","edit","video","film"};
        for(int i=0;i<4;i++){
            final int which=i;
            JButton b=button(mode.getItemAt(i),false,() -> {
                if(mode.getSelectedIndex()!=which)mode.setSelectedIndex(which);
            });
            b.setIcon(glyph(icons[i],17,MINT));b.setFont(font(13,true));b.putClientProperty("workflow",true);
            b.setToolTipText(mode.getItemAt(i)+"  ·  Ctrl + "+(i+1));
            key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control "+(i+1)),mode.getItemAt(i),() -> b.doClick(0));
            b.setHorizontalAlignment(SwingConstants.LEFT);b.setBorder(inset(10,9));workflows[i]=b;grid.add(b);
        }
        attach.setBorder(inset(7,10));attach.setFont(font(13,true));attach.setIcon(glyph("plus",14,MINT));
        attachment.add(thumbnail,BorderLayout.WEST);
        attachment.add(column(2,filename,sourceInfo),BorderLayout.CENTER);
        attachment.add(attach,BorderLayout.EAST);
        attachment.setTransferHandler(new TransferHandler(){
            @Override public boolean canImport(TransferSupport support){
                return mode.getSelectedIndex()!=0 && !busy() && support.isDrop() && support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            }
            @Override public boolean importData(TransferSupport support){
                if(!canImport(support))return false;
                try{
                    java.util.List<?> files=(java.util.List<?>)support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    if(files.size()==1)return choose(((File)files.get(0)).toPath());
                }catch(Exception ignored){}
                error("Drop one local file here.");return false;
            }
        });
        refine.setIcon(glyph("wand",15,MINT));refine.setFont(font(13,true));refine.setBorder(inset(7,9));
        refine.setToolTipText("Ask local Oracle to suggest wording for this prompt. No files or chat history are sent.");
        references.setIcon(glyph("search",15,MINT));
        references.setFont(font(13,true));references.setBorder(inset(7,6));
        refine.setBorder(inset(7,6));
        references.setToolTipText("Choose a reference picture to use as the source for a still image.");
        JPanel promptTools=new JPanel(new GridLayout(1,2,8,0)){
            @Override public void doLayout(){
                if(!references.isVisible())refine.setBounds(0,0,getWidth(),getHeight());
                else super.doLayout();
            }
        };
        promptTools.setOpaque(false);promptTools.add(references);promptTools.add(refine);
        description.add(column(8,line(section("Prompt"),count,6),input,ideas,promptTools));
        prompt.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            private void changed(){
                promptRevision++;
                int length=prompt.getDocument().getLength();count.setText(length+" / 2,000");
                count.setForeground(length>2000?WARN:SOFT);
                updateQuery();updateDraft();
            }
            public void insertUpdate(javax.swing.event.DocumentEvent e){changed();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){changed();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){changed();}
        });
        engine.add(column(6,line(section("Renderer"),retry,8),renderer,connection,checkpoint));
        dimensions.add(pair(field("Size in pixels",size),field("Seed (optional)",seedField)));
        motion.add(field("Frames",frames));motion.add(field("FPS",fps));motion.add(field("Segments",options.segments));
        for(JComboBox<Integer> c:java.util.Arrays.asList(frames,fps,options.segments))
            c.addActionListener(e -> updateDuration());
        frames.addActionListener(e -> {
            if(mode.getSelectedIndex()==2 && comfy()){
                String previous=lastSize;
                sizeChoices(false);
                if(!lastSize.equals(previous))info("Wan’s frame limit changed the size to "+lastSize+".");
            }
        });
        updateDuration();
        advanced.setIcon(glyph("sliders",16,MINT));advanced.setHorizontalAlignment(SwingConstants.LEFT);
        advanced.setBorder(inset(7,8));advanced.putClientProperty("quiet",true);
        extra.add(column(10,options.presets,options.tuning,options.exclude));extra.setVisible(false);
        JPanel form=column(14,field("Workflow",grid),options.videoMethod,attachment,options.grades,
                description,NativeWorkspace.separator(),engine,dimensions,motion,options.duration,options.effect,options.movie,
                advanced,extra,adjust);
        settings=scroll(form,SIDE);
        settings.setBackground(SIDE);settings.setBorder(null);
        settings.getVerticalScrollBar().setBackground(SIDE);
        settings.getVerticalScrollBar().setBorder(BorderFactory.createEmptyBorder(0,6,0,0));
        settings.getVerticalScrollBar().setPreferredSize(new Dimension(15,10));
        revealOnFocus(form);
        JPanel tools=surface(new BorderLayout(0,12),SIDE,15);tools.add(settings,BorderLayout.CENTER);
        create.setToolTipText("Generate  ·  Ctrl + Enter");
        NativeWorkspace.searchToggle(webSearch);
        webSearch.setToolTipText("Search only the displayed words when you choose Generate. Turn off for private prompts.");
        publicQuery.setEditable(false);publicQuery.setFocusable(false);publicQuery.setBackground(SIDE);
        publicQuery.setFont(font(13,false));publicQuery.setForeground(SOFT);
        publicQuery.addComponentListener(new java.awt.event.ComponentAdapter(){
            @Override public void componentResized(java.awt.event.ComponentEvent event){fitNotice();}
        });
        Path preference=data==null?null:data.resolve("web-search.json");
        boolean enabled=true;
        if(preference!=null)try{
            enabled=bool(read(preference,obj("enabled",true)),"enabled",false);
        }catch(Exception e){enabled=false;}
        webSearch.setSelected(enabled);
        webSearch.addActionListener(e -> {
            searched="";updateQuery();
            if(preference!=null)try{Util.save(preference,obj("enabled",webSearch.isSelected()));}
            catch(IOException ex){error("The web preference applies only in this window. Check it again next time.");}
        });
        tools.add(column(10,NativeWorkspace.separator(),searchBox,line(create,cancel,8)),BorderLayout.SOUTH);
        JPanel output=surface(new BorderLayout(0,13),SIDE,15);
        JButton history=button("Recent jobs",false,this::recent);
        history.setIcon(glyph("history",15,MINT));
        history.setBorder(inset(7,10));history.setFont(font(13,true));
        clear.setIcon(glyph("close",17,MINT));clear.setToolTipText("Close preview and keep this result in Recent jobs");
        clear.getAccessibleContext().setAccessibleName("Close preview");
        zoom.setIcon(glyph("zoom",16,MINT));zoom.setToolTipText("View at actual size and drag to pan  ·  Double-click the picture");
        for(JButton b:new JButton[]{zoom,rainControl,clear}){
            b.setBorder(inset(7,6));b.setFont(font(13,true));b.putClientProperty("quiet",true);
        }
        rainControl.setToolTipText("Pause or resume the decorative rain in the empty preview.");
        history.setToolTipText("Open an earlier result from this session.");
        JPanel actions=panel(new FlowLayout(FlowLayout.RIGHT,4,0));
        actions.add(rainControl);actions.add(zoom);actions.add(history);actions.add(clear);
        output.add(NativeWorkspace.previewHeader(kind,actions,history),BorderLayout.NORTH);
        preview.actions(suggestion,this::zoom);
        preview.setTransferHandler(attachment.getTransferHandler());
        preview.setFocusable(true);
        key(preview,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("SPACE"),"Zoom",this::zoom);
        status.setBorder(null);
        statusIcon.setVerticalAlignment(SwingConstants.TOP);
        statusIcon.setBorder(BorderFactory.createEmptyBorder(2,0,0,0));
        output.add(preview,BorderLayout.CENTER);
        status.setEditable(false);status.setBackground(SIDE);status.setFont(font(14,false));
        progress.setUI(new javax.swing.plaf.basic.BasicProgressBarUI());
        progress.getAccessibleContext().setAccessibleName("Render progress");
        progress.setForeground(MINT);progress.setBackground(EDGE);progress.setPreferredSize(new Dimension(100,4));progress.setBorderPainted(false);
        project.setToolTipText("Save this picture as a Mnemosyne project (.mnem).");
        edit.setIcon(glyph("edit",16,MINT));animate.setIcon(glyph("video",16,MINT));
        refineImage.setIcon(glyph("spark",16,SIDE));
        refineImage.setToolTipText("Use this picture for another AI pass. Change the prompt and choose how much to redraw.");
        JButton highRes=button("High-res export…",false,() -> HighResolution.open(root,client,id,video));
        highRes.setToolTipText("Save a larger copy of the finished picture or video.");
        for(JButton b:new JButton[]{edit,animate,refineImage,play,project,save,toggle,restyle,highRes}){b.setFont(font(13,true));b.setBorder(inset(8,8));}
        outputs=new NativeWorkspace.Results(edit,animate,refineImage,project,play,highRes,save);
        JPanel feedback=panel(new BorderLayout(9,0));
        compare.setToolTipText("Compare this result with its previous version (Ctrl+B).");
        compare.setBorder(inset(6,11));
        feedback.add(compare,BorderLayout.EAST);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control B"),"Compare",
            ()->{if(compare.isVisible() && compare.isEnabled())compare.doClick(0);});
        feedback.add(statusIcon,BorderLayout.WEST);feedback.add(scroll(status,SIDE));
        feedback.setPreferredSize(new Dimension(1,45));
        output.add(column(11,progress,feedback,playbackActions,outputs),BorderLayout.SOUTH);
        root.add(NativeWorkspace.columns(tools,output),BorderLayout.CENTER);
        renderer.setSelectedIndex(2);
        mode.addActionListener(e -> setup());
        renderer.addActionListener(e -> {
            if(configuring)return;
            promptRevision++;
            if(mode.getSelectedIndex()<3)sizeChoices(mode.getSelectedIndex()<2 && (local() || comfy()));
            if(mode.getSelectedIndex()==2)options.strength.setSelectedItem("35%");
            options.steps.setSelectedItem(local()?(mode.getSelectedIndex()==2?12:16):20);
            configure();health();
        });
        options.treatment.addActionListener(e -> {
            if(configuring || mode.getSelectedIndex()!=3)return;
            options.strength.setSelectedItem(options.local()?"35%":options.ai()?"40%":"80%");
            configure();health();
        });
        ideas.addActionListener(e -> {
            if(ideas.getSelectedIndex()>0){
                String sample=(String)ideas.getSelectedItem();
                if(accept(sample)) lastExample=sample;
                ideas.setSelectedIndex(0);
            }
        });
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control ENTER"),"Create",this::submit);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control L"),"Prompt",()->{
            if(description.isVisible()){prompt.requestFocusInWindow();prompt.selectAll();}
        });
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control S"),"Save result",()->{
            if(available && !busy())save(false);
        });
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("F5"),"Check renderer",this::health);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("F1"),"Keyboard shortcuts",()->{
            pause();
            JOptionPane.showMessageDialog(root,shortcutGuide(),"Trinity   /   Keyboard shortcuts",JOptionPane.PLAIN_MESSAGE);
        });
        setup();
    }
    static JPanel shortcutGuide(){
        JPanel list=panel(new GridLayout(0,2,24,7));
        String[][] entries={
            {"Ctrl + 1 to 4","Switch workflow"},{"Ctrl + L","Select the prompt"},
            {"Ctrl + Z / Y","Undo or redo a prompt edit"},{"Ctrl + Enter","Generate"},
            {"F5","Check the renderer"},{"Space","Zoom a focused preview"},
            {"Ctrl + B","Compare a refinement"},{"Ctrl + S","Save a copy"},
            {"Ctrl + G","Browse the library"},{"Ctrl + Shift + O","Open the output folder"},
            {"F1","Show this guide"}
        };
        for(String[] entry:entries){
            list.add(label(entry[0],14,MINT,true));
            list.add(label(entry[1],14,FG,false));
        }
        list.setOpaque(true);list.setBackground(BG);list.setBorder(inset(16,20));
        return list;
    }
    static JPanel field(String caption,JComponent component){
        JLabel title=section(caption);title.setLabelFor(component);
        return column(6,title,component);
    }
    static JPanel pair(JComponent a,JComponent b){
        JPanel row=panel(new GridLayout(1,2,8,0));row.add(a);row.add(b);return row;
    }
    /** Match the viewport width and leave no gaps for hidden settings. */
    static JPanel column(int gap,JComponent... parts){
        JPanel column=panel(new LayoutManager(){
            public void addLayoutComponent(String name,Component c){}
            public void removeLayoutComponent(Component c){}
            public Dimension minimumLayoutSize(Container p){return preferredLayoutSize(p);}
            public Dimension preferredLayoutSize(Container p){return new Dimension(1,layout(p,false));}
            public void layoutContainer(Container p){layout(p,true);}
            private int layout(Container parent,boolean apply){
                int y=0;
                for(Component c:parent.getComponents())if(c.isVisible()){
                    if(y>0)y+=gap;
                    int height=c.getPreferredSize().height;
                    if(apply)c.setBounds(0,y,parent.getWidth(),height);
                    y+=height;
                }
                return y;
            }
        });
        for(JComponent part:parts)column.add(part);
        return column;
    }
    private static void revealOnFocus(JComponent component){
        component.addFocusListener(new FocusAdapter(){
            @Override public void focusGained(FocusEvent e){
                component.scrollRectToVisible(new Rectangle(0,0,1,Math.min(100,component.getHeight())));
            }
        });
        for(Component child:component.getComponents())if(child instanceof JComponent)revealOnFocus((JComponent)child);
    }
    private static final int[][] PRESETS={
        {512,512},{512,320},{320,512},{768,512},{512,768},{768,432},{432,768},{768,768},
        {1024,640},{640,1024},{1024,1024},{1280,720},{720,1280},{1440,1440},
        {1536,1024},{1024,1536},{1536,1536},{1920,1080},{1080,1920},{2048,2048},
        {2560,1440},{1440,2560},{3840,2160},{2160,3840},{4096,4096}
    };
    static boolean sizeFits(int w,int h,boolean video,boolean comfy,boolean local,int count){
        int edge=StudioSpec.maxEdge(video,comfy,local),step=video && comfy?32:8;
        return w>=64 && h>=64 && w<=edge && h<=edge && w%step==0 && h%step==0
                && (!video || StudioSpec.motionFits(comfy,w,h,count));
    }
    private void sizeChoices(boolean reset){
        boolean video=mode.getSelectedIndex()==2;
        int count=(Integer)frames.getSelectedItem();
        DefaultComboBoxModel<String> choices=new DefaultComboBoxModel<>();
        for(int[] p:PRESETS)if(sizeFits(p[0],p[1],video,comfy(),local(),count))
            choices.addElement(p[0]+" × "+p[1]);
        String[] previous=lastSize.split(" × ");
        if(reset || !sizeFits(Integer.parseInt(previous[0]),Integer.parseInt(previous[1]),video,comfy(),local(),count))
            lastSize=video?"512 × 320":comfy()?"1024 × 1024":"512 × 512";
        if(choices.getIndexOf(lastSize)<0)choices.addElement(lastSize);
        choices.addElement("Custom size…");
        choices.setSelectedItem(lastSize);
        size.setModel(choices);
        size.setToolTipText(video?StudioSpec.motionLimit(comfy()):
                "Maximum "+StudioSpec.maxEdge(false,comfy(),local())+" pixels on each side.");
    }
    private void selectSize(){
        String pick=(String)size.getSelectedItem();
        if(pick==null)return;
        if(!"Custom size…".equals(pick)){lastSize=pick;return;}
        boolean video=mode.getSelectedIndex()==2;
        int step=comfy() && video?32:8;
        String[] existing=lastSize.split(" × ");
        JTextField w=NativeOptions.entry("Width",existing[0]),h=NativeOptions.entry("Height",existing[1]);
        JPanel fields=pair(field("Width",NativeOptions.box(w)),field("Height",NativeOptions.box(h)));
        fields.setPreferredSize(new Dimension(320,60));
        JLabel notice=note("Use 64–"+StudioSpec.maxEdge(video,comfy(),local())+" pixels in multiples of "+step+".");
        JLabel detail=note(video?StudioSpec.motionLimit(comfy()):"");
        JPanel dialog=video?stack(12,fields,notice,detail):stack(12,fields,notice);
        while(JOptionPane.showConfirmDialog(root,dialog,"Custom size",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){
            try{
                int width=Integer.parseInt(w.getText().trim()),height=Integer.parseInt(h.getText().trim());
                if(sizeFits(width,height,video,comfy(),local(),(Integer)frames.getSelectedItem())){
                    String dimensions=width+" × "+height;
                    if(((DefaultComboBoxModel<String>)size.getModel()).getIndexOf(dimensions)<0)
                        size.insertItemAt(dimensions,size.getItemCount()-1);
                    lastSize=dimensions;break;
                }
            }catch(NumberFormatException ignored){}
            notice.setForeground(WARN);detail.setForeground(WARN);
        }
        size.setSelectedItem(lastSize);
    }
    private void toggleRain(){
        if(rain.isRunning())rain.stop();else rain.start();
        rainControl.setText(rain.isRunning()?"Pause rain":"Resume rain");
    }
    private void toggleAdvanced(){
        extra.setVisible(!extra.isVisible());
        advanced.setSelected(extra.isVisible());
        advanced.setText(extra.isVisible()?"Hide advanced settings":"Advanced settings");
        if(extra.isVisible())EventQueue.invokeLater(() -> extra.scrollRectToVisible(new Rectangle(0,0,1,extra.getHeight())));
        root.revalidate();
    }
    private boolean local(){return mode.getSelectedIndex()==3?options.local():renderer.getSelectedIndex()==2;}
    private boolean comfy(){return mode.getSelectedIndex()==3?options.ai() && !options.local():renderer.getSelectedIndex()==1;}
    private void updateDuration(){
        options.duration((Integer)frames.getSelectedItem(),(Integer)fps.getSelectedItem());
    }
    private void configure(){
        promptRevision++;
        int n=mode.getSelectedIndex();
        options.change(comfy() || local());
        options.effect.setVisible(n==1 || n==3 || n==2 && local());
        description.setVisible(!options.grading());engine.setVisible(n<3);
        refine.setVisible(!options.grading());
        references.setVisible(n<=1);
        searchBox.setVisible(n==0 && (local() || comfy()));updateQuery();
        dimensions.setVisible(n<3);motion.setVisible(n==2);
        advanced.setVisible(n<3);extra.setVisible(n<3 && advanced.isSelected());
        create.setText(n<2?"Generate image":options.grading()?"Grade full video":options.ai()?"Restyle shot":"Generate video");
        controls();
    }
    private void setup() {
        int n=mode.getSelectedIndex();
        for(int i=0;i<4;i++)workflows[i].setSelected(n==i);
        source=null;sourceId="";
        filename.setToolTipText(null);
        filename.setText(n==3?"Drop a video":"Drop an image");
        sourceInfo.setText(n==3?"MP4 or WebM":"PNG, JPEG or WebP");
        thumbnail.setIcon(glyph(n==3?"film":"photo",30,MINT));
        attachment.setVisible(n>0);configuring=true;options.mode(n);configuring=false;
        if(n<3)sizeChoices(true);
        if(local() && n<3){
            options.steps.setSelectedItem(n==2?12:16);
            if(n==2)options.strength.setSelectedItem("35%");
        }
        ideas.removeAllItems();ideas.addItem("Try an example…");
        for(String idea:IDEAS[n]) ideas.addItem(idea);
        settings.getViewport().setViewPosition(new Point());
        lastExample=drafts.switchTo(n,lastExample,n==0?"":IDEAS[n][0]);
        if(!busy() && id.isEmpty()){
            draft=true;
            info("Use Ctrl + L to focus the prompt and Ctrl + Enter to generate.");
        }
        configure();
        if(root.isShowing()) health();
    }
    boolean accept(String text) {
        if(confidential(text)) {
            JOptionPane.showMessageDialog(root,"Remove credentials before using this prompt.");return false;
        }
        String old=prompt.getText();
        if(!old.trim().isEmpty() && !old.equals(text) && !old.equals(lastExample) &&
                JOptionPane.showConfirmDialog(root,"Replace your current Studio prompt?","Trinity",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION) return false;
        prompt.setText(text);prompt.setCaretPosition(0);return true;
    }
    private void clearPreview(){
        if(busy())return;
        ++epoch;stopClip();
        id="";available=false;video=false;draft=true;
        kind.setText("Preview");kind.setForeground(FG);
        preview.picture=null;preview.actual(false);controls();
        info("Your saved work is available in Recent jobs.");
        if(root.isShowing())health();
    }
    private void zoom(){
        if(!available || video || preview.picture==null || busy())return;
        preview.actual(!preview.actual);
        controls();
    }
    private void suggest(){
        if(busy())return;
        if(mode.getSelectedIndex()!=0){choose();return;}
        String sample=IDEAS[0][example++%IDEAS[0].length];
        if(accept(sample)){
            lastExample=sample;
            prompt.requestFocusInWindow();prompt.selectAll();
        }
    }
    private void updateDraft(){
        int n=mode.getSelectedIndex();
        boolean empty=prompt.getText().trim().isEmpty(),attached=source!=null || !sourceId.isEmpty();
        boolean idle=draft && !busy() && id.isEmpty();
        suggestion.setVisible(idle && (n==0?empty:!attached));
        if(idle){
            if(n==0){
                preview.caption=empty?"Start with a prompt":"Your preview";
                preview.hint=empty?"Describe a scene or try an example.":"Press Ctrl + Enter to generate.";
                suggestion.setText("Load an example");
                suggestion.setIcon(glyph("spark",16,MINT));
            }else{
                preview.caption=attached?"Source selected":n==3?"Add a video":"Add an image";
                preview.hint=attached?"Review your settings and generate.":n==3?"Drop an MP4 or WebM here.":"Drop a PNG, JPEG or WebP here.";
                suggestion.setText(n==3?"Choose video":"Choose image");
                suggestion.setIcon(glyph("folder",16,MINT));
            }
        }
        preview.getAccessibleContext().setAccessibleDescription(available && preview.picture!=null?
                kind.getText()+(video?" video":" image") : preview.caption+". "+preview.hint);
        preview.revalidate();preview.repaint();
    }
    void show() { prompt.requestFocusInWindow();health();tick();rain.start(); }
    void close(){rain.stop();stopClip();drafts.clear();}
    boolean busy() { return active||submitting; }
    private void controls() {
        renderProgress();
        create.setEnabled(!busy() && !refining && !checking && ready);
        refine.setEnabled(!busy() && !refining);
        references.setEnabled(!busy() && !refining);
        refine.setText(refining?"Refining…":"Refine with Oracle");
        cancel.setVisible(active);
        save.setVisible(available);play.setVisible(video);project.setVisible(available && !video);
        outputs.setResult(available,video);
        preview.busy=busy();updateDraft();
        clear.setVisible(!busy() && (!id.isEmpty() || !draft));
        zoom.setVisible(available && !video && preview.picture!=null);
        zoom.setText(preview.actual?"Fit":"100%");
        zoom.setIcon(glyph(preview.actual?"fit":"zoom",16,MINT));
        zoom.setToolTipText(preview.actual?"Fit to the preview  ·  Double-click the picture":"View actual size and drag to pan  ·  Double-click the picture");
        rainControl.setVisible(draft && !busy() && id.isEmpty());
        playbackActions.setVisible(available && video);
        toggle.setVisible(clip!=null && video);
        restyle.setEnabled(!busy());
        edit.setEnabled(!busy());animate.setEnabled(!busy());
        refineImage.setEnabled(available && !video && preview.picture!=null && !busy() && !refining);
        compare.setVisible(refineImage.isEnabled() && parents.containsKey(id));
        adjust.setVisible(!comfy() && !local() && mode.getSelectedIndex()<3);
        root.revalidate();root.repaint();
    }
    private void renderProgress(){
        boolean working=busy();
        java.util.regex.Matcher steps=STEPS.matcher(status.getText());
        if(working && steps.find()){
            int done=Integer.parseInt(steps.group(1)),total=Integer.parseInt(steps.group(2));
            if(total>0 && done<=total){
                progress.setIndeterminate(false);
                progress.setMaximum(total);progress.setValue(done);progress.setVisible(true);
                progress.getAccessibleContext().setAccessibleDescription("Step "+done+" of "+total);
                return;
            }
        }
        progress.setIndeterminate(working);progress.setVisible(working);
        progress.getAccessibleContext().setAccessibleDescription(working?"Working":"Idle");
    }
    private void info(String msg) { statusIcon.setIcon(glyph("info",16,MINT));status.setForeground(SOFT);status.setText(msg);status.setCaretPosition(0); }
    private void error(String msg) { info(msg);statusIcon.setIcon(glyph("info",16,WARN));status.setForeground(WARN); }
    private void health() {
        final int stamp=++probe,n=mode.getSelectedIndex();
        boolean ai=comfy(),sd=local();
        checking=true;connection.setToolTipText(null);connection.setForeground(SOFT);connection.setIcon(null);connection.setText("Checking renderer…");checkpoint.setVisible(ai && n<2);controls();
        client.async(() -> client.get(sd?"api/local":ai?"api/health":"api/java").getAsJsonObject(),state -> {
            if(probe!=stamp)return;
            rendererState(state);
        },err -> { if(stamp==probe){checking=false;ready=false;connection.setText("Check failed");error(err);controls();} });
    }
    void rendererState(JsonObject state){
        int n=mode.getSelectedIndex();
        boolean ai=comfy(),sd=local(),grade=options.grading();
        String existing=(String)checkpoint.getSelectedItem();
        JsonObject engine=state.getAsJsonObject("engine");
        checkpoint.removeAllItems();checkpoint.addItem("Default checkpoint");
        if(engine!=null && engine.has("checkpoints") && engine.get("checkpoints").isJsonArray())
            for(JsonElement f:engine.getAsJsonArray("checkpoints")){
                String name=f.getAsString();checkpoint.addItem(name);
                if(name.equals(existing))checkpoint.setSelectedItem(name);
            }
        checking=false;boolean online=bool(engine,"online",false);ready=false;
        String engineDetail=value(engine,"detail"), detail=engineDetail;
        String workflow=MODES[n];
        for(JsonElement entry:state.getAsJsonArray("workflows")){
            JsonObject w=entry.getAsJsonObject();
            if(!workflow.equals(value(w,"mode")))continue;
            ready=options.ai()?online && bool(w,"ai_restyle",false):(online||grade) && (bool(w,"ready",false) || (!bool(w,"blocked",true) && n<2 && checkpoint.getItemCount()>1));
            if(online || grade)detail=value(w,"detail");
        }
        if(grade && ready)detail="Apply a color treatment to the full video, up to 10 minutes. Trinity keeps the source size and timing.";
        if(options.ai() && ready && !sd)detail="Wan restyles a 5–81 frame shot at a constant frame rate. The long edge becomes 512 pixels.";
        if(options.ai() && !ready && !sd)detail="AI restyle needs ComfyUI and the Wan model on this computer. Full-length color grading is available without them.";
        String rendererName=ai?"Local ComfyUI online":"Java ready  ·  On this computer";
        if(sd)rendererName="Paired helper".equals(str(engine,"device",""))?"Paired helper ready":NativeWorkspace.modelName(engineDetail);
        connection.setText(ready?rendererName:"Renderer unavailable");
        connection.setToolTipText(engineDetail.isEmpty()?null:"Renderer · "+engineDetail);
        connection.setIcon(ready?glyph("check",14,MINT):null);
        connection.setForeground(ready?MINT:WARN);
        if(!busy() && (!ready || id.isEmpty()) && !detail.isEmpty()){
            if(ready)info(detail);else error(detail);
        }
        controls();
    }
    private void adjust(){
        adjustments=new NativeAdjustments(adjustments).show(root);
        adjust.setSelected(adjustments.enabled());
        adjust.setText(adjustments.summary());
    }
    private String query(){
        if(!webSearch.isSelected() || mode.getSelectedIndex()!=0 || (!local() && !comfy()))return "";
        String text=prompt.getText().trim();
        return text.isEmpty() || text.length()>2000 || confidential(text)?"":WebReferences.query(text);
    }
    private void updateQuery(){
        if(!searchBox.isVisible())return;
        String q=query();
        String notice=!webSearch.isSelected()?"Web search is off. No search terms will be sent.":
                prompt.getText().trim().isEmpty()?"Search words will appear here before you generate.":
                q.isEmpty()?"No public query. Trinity will skip web search.":
                q.equals(searched)?"Already searched. Change the prompt or toggle to search again.":"Public search for “"+q+"”";
        publicQuery.setText(notice);publicQuery.setCaretPosition(0);
        fitNotice();
    }
    private void fitNotice(){
        String notice=publicQuery.getText();
        int width=Math.max(240,publicQuery.getWidth());
        int rows=Math.max(1,(int)Math.ceil(publicQuery.getFontMetrics(publicQuery.getFont()).stringWidth(notice)/(double)(width-30)));
        if(publicQuery.getRows()==Math.min(6,rows))return;
        publicQuery.setRows(Math.min(6,rows));
        searchBox.revalidate();searchBox.repaint();
    }
    private void references(){
        WebReferences.open(root,file -> {
            if(file==null || busy())return;
            if(mode.getSelectedIndex()!=1)mode.setSelectedIndex(1);
            if(choose(file))info("Reference selected. Describe the new image and adjust Strength.");
        });
    }
    private void choose(){
        FileDialog dialog=new FileDialog((Frame)SwingUtilities.getWindowAncestor(root),"Choose a local source",FileDialog.LOAD);
        dialog.setVisible(true);dialog.dispose();
        if(dialog.getFile()==null) return;
        choose(Paths.get(dialog.getDirectory(),dialog.getFile()));
    }
    private boolean choose(Path file){
        boolean clip=mode.getSelectedIndex()==3;
        try { fileType(file,clip); }
        catch(Problem p){error(p.getMessage());return false;}
        source=file;sourceId="";filename.setText(file.getFileName().toString());filename.setToolTipText("Source · "+filename.getText());
        sourceInfo.setText(clip?"Video source":"Image source");
        thumbnail.setIcon(glyph(clip?"film":"photo",30,MINT));
        if(!clip)client.async(() -> NativeStudioPreview.thumbnail(file),icon -> {
            if(file.equals(source) && icon!=null)thumbnail.setIcon(icon);
        },ignored -> {});
        if(!busy() && id.isEmpty()){draft=true;controls();}
        return true;
    }
    void linkResult(String child,String parent){
        if(!child.matches("[a-f0-9]{32}") || !parent.matches("[a-f0-9]{32}") || child.equals(parent))return;
        parents.put(child,parent);
        if(parents.size()>50)parents.remove(parents.keySet().iterator().next());
    }
    private void compare(){
        String child=id,parent=parents.get(child);
        if(parent==null || busy() || preview.picture==null)return;
        int stamp=epoch;
        compare.setEnabled(false);
        client.async(()->client.get("api/jobs/"+parent).getAsJsonObject(),job->{
            if(stamp!=epoch || !child.equals(id)){compare.setEnabled(true);return;}
            client.async(()->client.preview(parent,0),before->{
                compare.setEnabled(true);
                if(stamp!=epoch || !child.equals(id) || preview.picture==null)return;
                if(new NativeCompare(before,preview.picture).show(root) && stamp==epoch){
                    epoch++;display(job,before);
                }
            },err->{compare.setEnabled(true);if(stamp==epoch)error("Could not load the earlier image. Check Library.");});
        },err->{compare.setEnabled(true);if(stamp==epoch)error("The earlier image left Recent jobs. Check Library.");});
    }
    private void refineImage(){
        if(!refineImage.isEnabled())return;
        String original=id;
        NativeRefine pass=new NativeRefine(preview.picture,resultPrompt,"comfy".equals(resultRenderer));
        JsonObject request=pass.show(root);
        if(request==null || busy() || !original.equals(id))return;
        // Reuse the finished PNG directly. The main prompt draft and reference-search state stay untouched.
        start(request,1,null,original,null);
    }
    private void reuse(int target){
        if(busy() || !available || video!=(target==3))return;
        pause();
        mode.setSelectedIndex(target);
        source=null;sourceId=id;
        filename.setText(video?"Studio video":"Studio image");sourceInfo.setText("Trinity-"+id.substring(0,10)+(video?".mp4":".png"));
        thumbnail.setIcon(preview.picture==null?glyph("photo",30,MINT):NativeStudioPreview.thumbnail(preview.picture));
        prompt.requestFocusInWindow();prompt.selectAll();
        info(video?"Video selected. Choose a grade or switch to AI restyle.":target==1?"Image selected. Describe your edit and press Ctrl + Enter.":"Image selected. Describe the motion and press Ctrl + Enter.");
    }
    /** Reused media follows the regular upload checks. Never trust paths in a result. */
    private String uploadResult(String result,boolean video) throws IOException {
        if(!result.matches("[a-f0-9]{32}"))throw new Problem(400,"Choose a completed result.");
        JsonObject item=client.post("api/jobs/"+result+"/source",obj());
        if(!(video?"video":"image").equals(value(item,"kind")))throw new Problem(400,"Use the matching source type.");
        return mediaId(item);
    }
    private String description() {
        String s=prompt.getText().trim();
        if(s.isEmpty() || s.length()>2000 || confidential(s)){
            error(s.isEmpty()?"Write a prompt or choose an example before generating.":
                    s.length()>2000?"Shorten the prompt to 2,000 characters or fewer.":"Remove credentials before using this prompt.");
            prompt.requestFocusInWindow();return null;
        }
        return s;
    }
    private void refine(){
        if(refining || busy() || options.grading())return;
        String original=description();
        if(original==null)return;
        long revision=promptRevision;
        int workflow=mode.getSelectedIndex();
        boolean ai=comfy() || local();
        refining=true;controls();
        info("Waiting for a suggestion from Oracle. You can keep editing.");
        client.async(() -> OraclePrompt.refine(original,workflow,ai),suggestion -> {
            refining=false;controls();
            if(revision!=promptRevision){
                info("Kept your changes. Choose Refine with Oracle for a new suggestion.");
                return;
            }
            if(suggestion==null || suggestion.trim().isEmpty() || suggestion.length()>2000 || confidential(suggestion)){
                error("Oracle could not suggest a usable prompt. Your text is unchanged.");
                return;
            }
            if(original.equals(suggestion.trim())){
                info("Oracle suggested the same wording. Your prompt is unchanged.");
                return;
            }
            int choice=JOptionPane.showOptionDialog(root,review(original,suggestion),"Review Oracle’s suggestion",
                    JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,
                    new String[]{"Use suggestion","Keep mine"},"Keep mine");
            if(choice==0 && revision==promptRevision){
                prompt.setText(suggestion);prompt.setCaretPosition(0);
                info("Suggestion applied. Check your prompt and settings before generating.");
            }else info("Kept your prompt.");
            prompt.requestFocusInWindow();
        },reason -> {
            refining=false;controls();
            if(revision==promptRevision)error(reason);else info("Kept your changes.");
        });
    }
    static JPanel review(String original,String suggestion){
        return stack(12,section("Your prompt"),reviewText("Your prompt",original,90),
                section("Oracle’s suggestion"),reviewText("Oracle’s suggestion",suggestion,166),
                note("Using the suggestion changes only the prompt."));
    }
    private static JScrollPane reviewText(String name,String value,int height){
        JTextArea field=text(name,3);
        field.setEditable(false);field.setText(value);field.setCaretPosition(0);field.setBorder(inset(9,12));
        JScrollPane pane=scroll(field,PANEL);pane.setPreferredSize(new Dimension(490,height));
        return pane;
    }
    static JsonObject job(int mode,boolean ai,String prompt,String dimensions,String seed,int frames,int fps,int strength,String model){
        String[] d=dimensions.split(" × ");
        JsonObject o=obj("mode",MODES[mode],"renderer",ai?"comfy":"java","prompt",prompt,
                "width",Integer.parseInt(d[0]),"height",Integer.parseInt(d[1]));
        if(mode==3){o.remove("width");o.remove("height");}
        if(mode!=3 && !seed.trim().isEmpty()){
            try { int v=Integer.parseInt(seed.trim());if(v<0) throw new NumberFormatException();o.addProperty("seed",v); }
            catch(NumberFormatException e){ throw new Problem(400,"Use a whole number from 0 to 2147483647 or leave Seed blank."); }
        }
        if(mode==2){o.addProperty("frames",frames);o.addProperty("fps",fps);}
        if(mode==1 || mode==3) o.addProperty("strength",strength/100.0);
        if(ai && mode<2 && !model.isEmpty()) o.addProperty("checkpoint",model);
        return o;
    }
    private void submit(){
        if(!create.isEnabled())return;
        String text=options.grading()?(String)options.grade.getSelectedItem():description();if(text==null) return;
        int n=mode.getSelectedIndex();Path file=source;String previous=sourceId;
        if(n>0 && file==null && previous.isEmpty()){error("Choose a source file first.");attach.requestFocusInWindow();return;}
        JsonObject body;
        try {
            body=job(n,comfy(),text,(String)size.getSelectedItem(),seed.getText(),
                    (Integer)frames.getSelectedItem(),(Integer)fps.getSelectedItem(),options.amount(),
                    checkpoint.getSelectedIndex()>0?(String)checkpoint.getSelectedItem():"");
            if(local()){
                body.addProperty("renderer","local");
                if(n==2)body.addProperty("strength",options.amount()/100.0);
            }
            options.apply(body,comfy() || local());
        } catch(Problem p){error(p.getMessage());return;}
        Path audio=options.custom()?options.track:null;
        if(n<3 && !comfy() && !local())adjustments.addTo(body);
        String q=query();
        if(!q.isEmpty() && !q.equals(searched)){
            WebReferences.search(root,q,reference -> {
                if(reference==null || busy())return;
                searched=q;updateQuery();
                body.addProperty("mode","image-to-image");
                body.addProperty("strength",.55);
                start(body,1,reference,"",null);
            },() -> {
                if(busy())return;
                searched=q;updateQuery();
                start(body,n,file,previous,audio);
            });
            return;
        }
        start(body,n,file,previous,audio);
    }
    private void start(JsonObject body,int n,Path file,String previous,Path audio){
        stopClip();
        lostUpdates=0;
        started=System.nanoTime();draft=false;preview.actual(false);epoch++;submitting=true;id="";preview.picture=null;video=false;available=false;
        kind.setText("Creating");kind.setForeground(FG);
        preview.caption="Preparing your render";preview.hint="Preparing the settings and files.";
        info(n>0?"Preparing the source file…":"Sending your prompt…");controls();
        client.async(() -> {
            if(n>0)body.addProperty("input_id",previous.isEmpty()?client.upload(file,n==3):uploadResult(previous,n==3));
            if(audio!=null)body.addProperty("audio_id",client.uploadAudio(audio));
            return client.post("api/jobs",body);
        },job->{
            if(n==1 && !previous.isEmpty())linkResult(value(job,"id"),previous);
            display(job);
        },err -> {submitting=false;kind.setText("Preview");preview.caption="Could not start";preview.hint="Review the message below";controls();error(err);});
    }
    private void display(JsonObject job){display(job,null);}
    static String elapsed(long milliseconds){
        long seconds=Math.max(0,milliseconds)/1000;
        if(milliseconds<1000)return "<1 s";
        if(seconds<60)return seconds+" s";
        if(seconds<3600)return String.format(Locale.ROOT,"%d min %02d s",seconds/60,seconds%60);
        return String.format(Locale.ROOT,"%d h %02d min",seconds/3600,(seconds/60)%60);
    }
    private static String summary(JsonObject job){
        String line="Saved to output";
        if(job.has("seed") && !job.get("seed").isJsonNull())line+="   ·   Seed "+job.get("seed").getAsString();
        int time=num(job,"render_ms",-1);
        return time>=0?line+"   ·   "+elapsed(time):line;
    }
    void display(JsonObject job,java.awt.image.BufferedImage still){
        stopClip();
        lostUpdates=0;
        submitting=false;
        String next=value(job,"id");
        if(!next.matches("[a-f0-9]{32}")){active=false;controls();error("Invalid job response.");return;}
        draft=false;preview.actual(false);id=next;String state=value(job,"status");
        active=state.matches("queued|checking|running");
        kind.setText(state.equals("completed")?"Result":state.isEmpty()?"Preview":Character.toUpperCase(state.charAt(0))+state.substring(1));
        kind.setForeground(state.equals("failed")?WARN:FG);
        preview.picture=null;video=false;available=false;
        String detail=value(job,"detail");
        if(active && detail.trim().isEmpty())detail="Waiting for the next update…";
        if(state.equals("failed"))error(detail);else info(detail);
        if(state.equals("completed") && job.getAsJsonArray("results").size()>0){
            video="video".equals(value(job.getAsJsonArray("results").get(0).getAsJsonObject(),"kind"));
            available=true;resultPrompt=value(job,"prompt");resultRenderer=value(job,"renderer");
            info(summary(job)+"\n"+compact(resultPrompt,100));
            statusIcon.setIcon(glyph("check",16,MINT));
            if(!video && still!=null){
                preview.picture=still;kind.setText(still.getWidth()+" × "+still.getHeight());
            }else if(!video)client.async(() -> client.preview(next,0),image -> {
                if(next.equals(id)){preview.picture=image;kind.setText(image.getWidth()+" × "+image.getHeight());controls();}
            },err -> {if(next.equals(id)){preview.caption="Preview unavailable";preview.hint="Save the result to view it";preview.repaint();error(err);}});
        }
        preview.caption=active?"Rendering…":video?"MP4 ready to play":available?"Loading preview…":state.equals("failed")?"Render failed":"Render cancelled";
        preview.hint=active?"You can cancel this job at any time.":video?"Choose Open player to watch the clip":available?"":"Review the message below";
        if(video && bool(job,"preview",false) && "java".equals(value(job,"renderer")))prepareClip(next,value(job,"renderer"));
        if(active){
            int ms=num(job,state.equals("queued")?"wait_ms":"render_ms",-1);
            long seconds=ms>=0?ms/1000:started>0?(System.nanoTime()-started)/1000000000:0;
            preview.caption=(state.equals("queued")?"Waiting in queue":state.equals("checking")?"Checking files":"Rendering")
                    +"  ·  "+String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60);
        }
        controls();
    }
    private void prepareClip(String jobId,String renderer){
        AtomicBoolean stop=new AtomicBoolean();
        cancelled=stop;
        preview.caption="Loading preview…";preview.hint="You can already save your MP4";
        client.async(() -> NativeClip.load(client,renderer,jobId,stop),loaded -> {
            if(stop.get() || !jobId.equals(id) || stop!=cancelled){loaded.release();return;}
            clip=loaded;
            kind.setText(String.format(Locale.ROOT,"MP4  ·  %.1f s",clip.seconds()));
            updatePlayback();controls();
        },error -> {
            if(stop!=cancelled || !jobId.equals(id))return;
            preview.caption="MP4 ready to play";preview.hint="Choose Open player to watch the clip";
            preview.repaint();
        });
    }
    private void stopClip(){
        playback.stop();
        if(cancelled!=null)cancelled.set(true);
        cancelled=null;
        if(clip!=null){preview.picture=null;clip.release();clip=null;}
        preview.position=-1;
    }
    private void togglePlayback(){
        if(clip==null)return;
        if(clip.playing()){pause();return;}
        clip.play(System.nanoTime());playback.start();updatePlayback();
    }
    private void pause(){
        if(clip==null || !clip.playing())return;
        clip.pause(System.nanoTime());playback.stop();updatePlayback();
    }
    private void advance(){
        if(clip==null || !clip.playing()){playback.stop();return;}
        Window owner=SwingUtilities.getWindowAncestor(preview);
        if(!preview.isShowing() || (owner instanceof Frame && (((Frame)owner).getExtendedState()&Frame.ICONIFIED)!=0)){
            pause();return;
        }
        clip.advance(System.nanoTime());
        preview.picture=clip.frame();preview.position=clip.progress();preview.repaint();
        if(!clip.playing()){playback.stop();updatePlayback();}
    }
    private void updatePlayback(){
        preview.picture=clip.frame();preview.position=clip.progress();preview.repaint();
        toggle.setText(clip.playing()?"Pause":clip.ended()?"Replay":clip.progress()>0?"Resume":"Play here");
        toggle.setIcon(clip.playing()?null:glyph("play",15,MINT));
    }
    void tick(){
        if(!active || polling) return;
        String job=id;int stamp=epoch;
        polling=true;
        client.async(() -> client.get("api/jobs/"+job).getAsJsonObject(),result -> {
            polling=false;if(stamp==epoch) display(result);
        },err -> {polling=false;if(stamp==epoch){
            // A temporary status failure must never resubmit a render or enable duplicate jobs.
            if(++lostUpdates<3){
                info("Reconnecting to the studio…  Attempt "+lostUpdates+" of 2.");
                return;
            }
            active=false;kind.setText("Status unavailable");preview.caption="Lost contact";
            preview.hint="Check Recent jobs before trying again";controls();error(err+" Check Recent jobs.");
        }});
    }
    private void cancel(){
        String job=id;int stamp=++epoch;
        cancel.setEnabled(false);
        client.async(() -> client.post("api/jobs/"+job+"/cancel",obj()),result -> {
            cancel.setEnabled(true);if(stamp==epoch) display(result);
        },err -> {cancel.setEnabled(true);if(stamp==epoch)error(err);});
    }
    private void recent(){
        if(busy()){info("Wait for the current task to finish before opening an earlier job.");return;}
        client.async(() -> client.get("api/jobs").getAsJsonObject().getAsJsonArray("jobs"),jobs -> {
            if(busy())return;
            if(jobs.size()==0){info("No jobs yet in this session.");return;}
            String[] names=new String[jobs.size()];
            for(int i=0;i<names.length;i++){
                JsonObject j=jobs.get(i).getAsJsonObject();
                names[i]=(i+1)+"   "+value(j,"status")+"  ·  "+compact(value(j,"prompt"),45);
            }
            JComboBox<String> box=choice("Recent jobs",names);
            if(JOptionPane.showConfirmDialog(root,box,"Recent jobs  ·  newest first",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){
                epoch++;started=0;display(jobs.get(box.getSelectedIndex()).getAsJsonObject());
            }
        },this::error);
    }
    private void save(boolean asProject){
        String job=id;boolean clip=video;String ext=asProject?".mnem":clip?".mp4":".png";
        FileDialog chooser=new FileDialog((Frame)SwingUtilities.getWindowAncestor(root),asProject?"Save Mnemosyne project":"Save result",FileDialog.SAVE);
        chooser.setFile("Trinity-"+job.substring(0,10)+ext);chooser.setVisible(true);chooser.dispose();
        String name=chooser.getFile();if(name==null)return;
        if(!name.toLowerCase(Locale.ROOT).endsWith(ext)) name+=ext;
        Path file=Paths.get(chooser.getDirectory(),name);
        client.async(() -> {NativeClient.local(file);return Files.exists(file);},exists -> {
            if(exists && JOptionPane.showConfirmDialog(root,"Replace the existing file?","Save result",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return;
            client.async(() -> client.save(job,0,clip,asProject,file,exists),saved -> info("Saved "+saved.getFileName()),this::error);
        },this::error);
    }
    private void play(){
        pause();
        String job=id;client.async(() -> {client.play(job,0);return true;},unused -> {},this::error);
    }
}
