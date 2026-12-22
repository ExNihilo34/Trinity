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
    private final JButton swap=button("Swap",false,this::swapSize);
    final JButton matchFraming=button("Match framing",false,this::matchGuide);
    final JLabel framingNotice=note("");
    final JPanel framingBar=line(framingNotice,matchFraming,6);
    // Separate draft dimensions for each workflow and renderer. A temporary Wan limit
    // must not overwrite the user's preferred dimensions when the frame count changes.
    private final String[][] preferredSizes=new String[3][3];
    private boolean changingSizes;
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
    private final JButton detach=button("",false,this::removeSource);
    private final JCheckBox webSearch=new JCheckBox("Search web before generating");
    private final JTextArea publicQuery=text("Public reference search",2);
    private final JPanel searchBox=column(4,webSearch,publicQuery);
    private final JLabel sceneTitle=label("",13,MINT,true);
    private final JLabel sceneHelp=note("Presets only. Use Local AI for custom subjects.");
    private final JPanel sceneNotice=column(2,sceneTitle,sceneHelp);
    private String searched="";
    private final JButton references=button("Web references",false,this::references);
    private final JButton refine=button("Refine with Oracle",false,this::refine);
    private boolean refining;
    private long promptRevision;
    private final JLabel count=note("0 / 2,000");
    private final JButton rainControl=button("Pause rain",false,this::toggleRain);
    private final JButton profiles=button("Profiles",false,this::profiles);
    private final JButton detachProfileButton=button("Detach",false,()->{detachProfile();health();});
    private final JLabel profileLabel=note("");
    private final JPanel profileBar=line(profileLabel,detachProfileButton,8);
    private JsonObject activeProfile;
    final JButton previewSubject=button("Preview subject",false,this::showSubjectGuide);
    private NativeSubjectPreview subjectGuide;
    final JButton previewColor=button("Preview colors",false,this::showColorPreview);
    private NativeColorPreview colorPreview;
    final JSlider colorMix=new JSlider(0,100,100);
    private final JLabel colorLabel=note("Trained color  100%");
    private final JPanel colorBar=line(colorMix,colorLabel,9);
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
    final JTextArea privateNotice=text("Private source guidance",3);
    private final JPanel motion=panel(new GridLayout(1,3,8,0));
    private final JButton edit=button("Edit",false,() -> reuse(1)),animate=button("Animate",false,() -> reuse(2));
    private final JButton refineImage=button("Refine image",true,this::refineImage);
    private final JButton compare=button("Compare",false,this::compare);
    private final java.util.LinkedHashMap<String,String> parents=new java.util.LinkedHashMap<>();
    private final java.util.LinkedHashMap<String,NativeRefine.Tuning> tuning=new java.util.LinkedHashMap<>();
    private int resultSeed=-1;
    private boolean privateResult;
    private JsonObject lastStill,returnStill;
    private java.awt.image.BufferedImage returnPicture;
    private String returnJob="";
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
    /** One in-memory reference per workflow. Keep only a small thumbnail, never a full preview. */
    private static final class SourceDraft {
        final Path file;
        final String result;
        final boolean privateSource;
        Icon icon;
        SourceDraft(Path file,String result,Icon icon,boolean privateSource){
            this.file=file;this.result=result;this.icon=icon;this.privateSource=privateSource;
        }
    }
    private final SourceDraft[] sources=new SourceDraft[MODES.length];
    private String id="",lastExample="",resultPrompt="",resultRenderer="";
    private boolean active,submitting,polling,video,ready,checking,available;
    private int probe,epoch;
    private int lostUpdates;
    private final PromptDrafts drafts=new PromptDrafts(prompt,seed,options.negative);
    private final TuningDrafts tuningDrafts=new TuningDrafts();
    private long started;

    NativeStudio(NativeClient client) { this(client,null); }
    NativeStudio(NativeClient client, Path data) {
        this.client=client;
        root.setBorder(BorderFactory.createEmptyBorder(5,17,16,17));
        JButton folder=button("Library",false,() -> {
            if(busy()){info("Finish or cancel the current render before opening the library.");return;}
            pause();
            try {
                NativeLibrary.open(root,client,data,(file,target,localOnly)->{
                    if(busy())return;
                    clearPreview();
                    mode.setSelectedIndex(target);
                    if(choose(file,localOnly)){
                        info(localOnly?"Library source stays on this computer. Review the settings.":
                                "Sharing allowed for this file. Check the renderer and Computers before generating.");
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
        detach.setBorder(inset(7,7));detach.setIcon(glyph("close",15,MINT));
        detach.setToolTipText("Remove the source from this workflow and keep the file.");
        detach.getAccessibleContext().setAccessibleName("Remove source");
        attachment.add(thumbnail,BorderLayout.WEST);
        attachment.add(column(2,filename,sourceInfo),BorderLayout.CENTER);
        attachment.add(row(3,attach,detach),BorderLayout.EAST);
        privateNotice.setEditable(false);privateNotice.setFocusable(false);
        privateNotice.setBackground(SIDE);privateNotice.setFont(font(13,false));privateNotice.setBorder(null);
        privateNotice.setVisible(false);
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
        javax.swing.event.DocumentListener words=new javax.swing.event.DocumentListener(){
            private void changed(javax.swing.event.DocumentEvent e){
                if(e.getDocument()==prompt.getDocument()){
                    promptRevision++;
                    int length=prompt.getDocument().getLength();count.setText(length+" / 2,000");
                    count.setForeground(length>2000?WARN:SOFT);
                    updateQuery();updateDraft();
                }
                updateSceneNotice();
            }
            public void insertUpdate(javax.swing.event.DocumentEvent e){changed(e);}
            public void removeUpdate(javax.swing.event.DocumentEvent e){changed(e);}
            public void changedUpdate(javax.swing.event.DocumentEvent e){changed(e);}
        };
        prompt.getDocument().addDocumentListener(words);
        options.negative.getDocument().addDocumentListener(words);
        engine.add(column(6,line(section("Renderer"),retry,8),renderer,connection,checkpoint));
        swap.setFont(font(13,true));swap.setForeground(MINT);swap.setBorder(inset(1,9));
        swap.setToolTipText("Swap width and height to switch between landscape and portrait.");
        swap.getAccessibleContext().setAccessibleName("Swap width and height");
        JLabel sizeTitle=section("Pixels");sizeTitle.setLabelFor(size);
        dimensions.add(pair(column(6,line(sizeTitle,swap,4),size),field("Seed (optional)",seedField)));
        framingBar.setVisible(false);
        matchFraming.setFont(font(13,true));matchFraming.setBorder(inset(6,9));
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("alt M"),"Match framing",this::matchGuide);
        motion.add(field("Frames",frames));motion.add(field("FPS",fps));motion.add(field("Segments",options.segments));
        for(JComboBox<Integer> c:java.util.Arrays.asList(frames,fps,options.segments))
            c.addActionListener(e -> updateDuration());
        frames.addActionListener(e -> {
            if(mode.getSelectedIndex()==2 && comfy()){
                String previous=lastSize;
                sizeChoices();
                if(!lastSize.equals(previous))info("Wan’s frame limit changed the size to "+lastSize+".");
            }
        });
        updateDuration();
        advanced.setIcon(glyph("sliders",16,MINT));advanced.setHorizontalAlignment(SwingConstants.LEFT);
        advanced.setBorder(inset(7,8));advanced.putClientProperty("quiet",true);
        extra.add(column(10,options.presets,options.tuning,options.exclude));extra.setVisible(false);
        profiles.setToolTipText("Save a model or learn colors and subjects from your pictures (Ctrl+Shift+P)");
        profiles.setFont(font(13,true));profiles.setBorder(inset(7,9));
        detachProfileButton.setFont(font(13,true));detachProfileButton.setBorder(inset(6,8));
        detachProfileButton.setToolTipText("Stop applying this profile. Keep the values in the form.");
        profileBar.setVisible(false);
        previewSubject.setIcon(glyph("photo",16,MINT));
        previewSubject.setFont(font(13,true));
        previewSubject.setToolTipText("Inspect the learned guide privately without saving a picture  ·  Ctrl + Shift + I");
        previewSubject.getAccessibleContext().setAccessibleDescription("Preview this subject on this computer. Ctrl Shift I.");
        previewColor.setIcon(glyph("photo",16,MINT));
        previewColor.setFont(font(13,true));
        previewColor.setToolTipText("Compare this profile’s colors on a built-in sample  ·  Ctrl + Shift + I");
        previewColor.getAccessibleContext().setAccessibleDescription("Preview the color mix on this computer. Ctrl Shift I.");
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control shift I"),"Preview training",()->{
            if(previewSubject.isVisible() && previewSubject.isEnabled())previewSubject.doClick(0);
            else if(previewColor.isVisible() && previewColor.isEnabled())previewColor.doClick(0);
        });
        colorMix.setOpaque(false);colorMix.setForeground(MINT);
        colorMix.getAccessibleContext().setAccessibleName("Trained color mix");
        colorMix.setToolTipText("0% keeps the generated colors. 100% applies the complete trained look.");
        colorMix.addChangeListener(e->updateMixLabel());
        colorBar.setVisible(false);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control shift P"),"Model profiles",this::profiles);
        JPanel form=column(14,field("Workflow",grid),options.videoMethod,attachment,privateNotice,options.grades,
                description,NativeWorkspace.separator(),engine,dimensions,framingBar,motion,options.duration,options.effect,options.movie,
                line(advanced,profiles,5),profileBar,colorBar,previewSubject,previewColor,extra,adjust);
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
        // Keep the selected preset visible even when the prompt or advanced options scroll away.
        sceneNotice.getAccessibleContext().setAccessibleName("Java scene preview");
        sceneTitle.setIcon(glyph("photo",15,MINT));sceneTitle.setIconTextGap(7);
        tools.add(column(10,NativeWorkspace.separator(),searchBox,sceneNotice,line(create,cancel,8)),BorderLayout.SOUTH);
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
        history.setToolTipText("View a job, inspect settings or reuse its prompt and seed  ·  Ctrl + H");
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control H"),"Recent jobs",this::recent);
        JPanel actions=panel(new FlowLayout(FlowLayout.RIGHT,4,0));
        actions.add(rainControl);actions.add(zoom);actions.add(history);actions.add(clear);
        output.add(NativeWorkspace.previewHeader(kind,actions,history),BorderLayout.NORTH);
        preview.actions(suggestion,this::zoom);
        preview.setTransferHandler(attachment.getTransferHandler());
        preview.setFocusable(true);
        key(preview,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("SPACE"),"Zoom or play",()->{
            if(clip==null)zoom();else togglePlayback();
        });
        preview.seekAction=this::seekClip;
        key(preview,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("LEFT"),"Previous frame",()->stepClip(-1));
        key(preview,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("RIGHT"),"Next frame",()->stepClip(1));
        key(preview,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("HOME"),"Start or center",()->{
            if(clip!=null)seekClip(0);else if(preview.actual){preview.actual(true);controls();}
        });
        key(preview,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("UP"),"Pan up",()->preview.panBy(0,48));
        key(preview,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("DOWN"),"Pan down",()->preview.panBy(0,-48));
        for(String stroke:new String[]{"EQUALS","shift EQUALS","ADD","MINUS","SUBTRACT"}){
            boolean more=!stroke.equals("MINUS") && !stroke.equals("SUBTRACT");
            key(preview,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke(stroke),"Inspect "+stroke,()->magnify(more));
        }
        key(preview,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("END"),"Video end",()->seekClip(1));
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
        mode.addActionListener(e -> {detachProfile();setup();});
        renderer.addActionListener(e -> {
            if(configuring)return;
            detachProfile();tuningDrafts.save(options);
            promptRevision++;
            if(mode.getSelectedIndex()<3)sizeChoices();
            loadTuning();
            configure();health();
        });
        options.treatment.addActionListener(e -> {
            if(configuring || mode.getSelectedIndex()!=3)return;
            detachProfile();
            tuningDrafts.save(options);loadTuning();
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
            {"Ctrl + H","Review jobs, prompts and settings"},
            {"Ctrl + Shift + P","Open model profiles"},
            {"Ctrl + Shift + I","Preview learned colors or subject"},
            {"Alt + M","Match subject framing"},{"F1","Show this guide"}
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
    private void sizeChoices(){
        boolean video=mode.getSelectedIndex()==2;
        int count=(Integer)frames.getSelectedItem();
        DefaultComboBoxModel<String> choices=new DefaultComboBoxModel<>();
        for(int[] p:PRESETS)if(sizeFits(p[0],p[1],video,comfy(),local() || subject(),count))
            choices.addElement(p[0]+" × "+p[1]);
        String saved=preferredSizes[mode.getSelectedIndex()][renderer.getSelectedIndex()];
        lastSize=video?"512 × 320":comfy()?"1024 × 1024":"512 × 512";
        if(saved!=null){
            String[] dimensions=saved.split(" × ");
            if(sizeFits(Integer.parseInt(dimensions[0]),Integer.parseInt(dimensions[1]),video,comfy(),local() || subject(),count))
                lastSize=saved;
        }
        if(choices.getIndexOf(lastSize)<0)choices.addElement(lastSize);
        choices.addElement("Custom size…");
        choices.setSelectedItem(lastSize);
        changingSizes=true;
        try{size.setModel(choices);}finally{changingSizes=false;}
        updateSwap();
        size.setToolTipText(video?StudioSpec.motionLimit(comfy()):
                "Maximum "+StudioSpec.maxEdge(false,comfy(),local() || subject())+" pixels on each side.");
    }
    private void updateSwap(){
        String[] sides=lastSize.split(" × ");
        swap.setEnabled(!sides[0].equals(sides[1]));
        updateFraming();
    }
    /** A center crop retains the smaller of the two aspect-ratio quotients. */
    static final class Framing {
        final int crop;
        final String size;
        Framing(int guideW,int guideH,int width,int height){
            double guide=guideW/(double)guideH,output=width/(double)height;
            crop=(int)Math.round(100*(1-Math.min(guide/output,output/guide)));
            int edge=Math.max(width,height);
            int shorter=Math.max(64,8*(int)Math.round(edge*Math.min(guideW,guideH)/(8.0*Math.max(guideW,guideH))));
            size=guideW>=guideH?edge+" × "+shorter:shorter+" × "+edge;
        }
    }
    private Framing framing(){
        if(!subject() || mode.getSelectedIndex()!=0 || comfy() || !bool(activeProfile,"trained",false))return null;
        int guideW=num(activeProfile,"guide_width",0),guideH=num(activeProfile,"guide_height",0);
        if(Math.min(guideW,guideH)<30 || Math.max(guideW,guideH)!=120)return null;
        String[] sides=lastSize.split(" × ");
        int width=Integer.parseInt(sides[0]),height=Integer.parseInt(sides[1]);
        if(!sizeFits(width,height,false,false,true,1))return null;
        return new Framing(guideW,guideH,width,height);
    }
    private void updateFraming(){
        Framing fit=framing();
        boolean visible=fit!=null;
        if(framingBar.isVisible()!=visible){
            framingBar.setVisible(visible);
            root.revalidate();
        }
        if(!visible){matchFraming.setEnabled(false);return;}
        boolean differs=!lastSize.equals(fit.size);
        boolean warn=fit.crop>=5;
        String summary=warn?"≈ "+fit.crop+"% cropped":differs?"Close to guide":"Framing matched";
        String tip="Estimated crop of the learned guide at "+lastSize+" px is "+fit.crop+"%. "+
                (differs?"Change the draft to "+fit.size+" px and keep its long side. Alt + M.":
                warn?"Choose a larger size for a closer match. Each side must be at least 64 px.":
                "This is the closest framing at this size.");
        framingNotice.setText(summary);framingNotice.setForeground(warn?WARN:MINT);
        framingNotice.setToolTipText(tip);
        matchFraming.setToolTipText(tip);
        matchFraming.getAccessibleContext().setAccessibleDescription(tip);
        matchFraming.setEnabled(differs && !busy() && !refining);
    }
    private void matchGuide(){
        if(!matchFraming.isEnabled() || busy() || refining || changingSizes)return;
        Framing fit=framing();
        if(fit==null || fit.size.equals(lastSize))return;
        preferredSizes[0][renderer.getSelectedIndex()]=fit.size;
        sizeChoices();
        size.requestFocusInWindow();
        info("Draft dimensions set to "+lastSize+" px. The saved profile is unchanged.");
    }
    private void swapSize(){
        if(mode.getSelectedIndex()>=3 || !swap.isEnabled())return;
        String[] sides=lastSize.split(" × ");
        preferredSizes[mode.getSelectedIndex()][renderer.getSelectedIndex()]=sides[1]+" × "+sides[0];
        sizeChoices();
    }
    private void selectSize(){
        if(changingSizes || mode.getSelectedIndex()>=3)return;
        String pick=(String)size.getSelectedItem();
        if(pick==null)return;
        if(!"Custom size…".equals(pick)){
            lastSize=pick;
            preferredSizes[mode.getSelectedIndex()][renderer.getSelectedIndex()]=pick;
            updateSwap();
            return;
        }
        boolean video=mode.getSelectedIndex()==2;
        int step=comfy() && video?32:8;
        String[] existing=lastSize.split(" × ");
        JTextField w=NativeOptions.entry("Width",existing[0]),h=NativeOptions.entry("Height",existing[1]);
        JPanel fields=pair(field("Width",NativeOptions.box(w)),field("Height",NativeOptions.box(h)));
        fields.setPreferredSize(new Dimension(320,60));
        JLabel notice=note("Use 64–"+StudioSpec.maxEdge(video,comfy(),local() || subject())+" pixels in multiples of "+step+".");
        JLabel detail=note(video?StudioSpec.motionLimit(comfy()):"");
        JPanel dialog=video?stack(12,fields,notice,detail):stack(12,fields,notice);
        while(JOptionPane.showConfirmDialog(root,dialog,"Custom size",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){
            try{
                int width=Integer.parseInt(w.getText().trim()),height=Integer.parseInt(h.getText().trim());
                if(sizeFits(width,height,video,comfy(),local() || subject(),(Integer)frames.getSelectedItem())){
                    preferredSizes[mode.getSelectedIndex()][renderer.getSelectedIndex()]=width+" × "+height;
                    break;
                }
            }catch(NumberFormatException ignored){}
            notice.setForeground(WARN);detail.setForeground(WARN);
        }
        sizeChoices();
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
    private void updateSceneNotice(){
        boolean show=mode.getSelectedIndex()==0 && renderer.getSelectedIndex()==0 && !subject();
        sceneNotice.setVisible(show);
        if(!show){
            prompt.getAccessibleContext().setAccessibleDescription(null);
            return;
        }
        String words=prompt.getText().trim(),negative=options.negative.getText().trim();
        boolean tooLong=words.length()>2000 || negative.length()>2000;
        String preset=tooLong || words.isEmpty()?"":ScenePreset.label(words,negative);
        String title=tooLong?"Shorten each prompt to 2,000 characters":
                words.isEmpty()?"Java presets  ·  Try an example":
                preset.isEmpty()?"No Java preset matches this prompt":"Java will draw  ·  "+preset;
        sceneTitle.setText(title);
        boolean caution=tooLong || (!words.isEmpty() && preset.isEmpty());
        sceneTitle.setForeground(caution?WARN:MINT);
        String explanation=title+". "+sceneHelp.getText();
        sceneNotice.getAccessibleContext().setAccessibleDescription(explanation);
        prompt.getAccessibleContext().setAccessibleDescription(explanation);
    }
    private void configure(){
        promptRevision++;
        int n=mode.getSelectedIndex();
        options.change(comfy() || local());
        options.effect.setVisible(n==1 || n==3 || n==2 && local());
        description.setVisible(!options.grading() && !sampleOnly());engine.setVisible(n<3);
        refine.setVisible(!options.grading() && !subject());
        references.setVisible(n<=1 && !subject());
        searchBox.setVisible(n==0 && (local() || comfy()) && !subject());updateQuery();
        updateSceneNotice();
        dimensions.setVisible(n<3);motion.setVisible(n==2);
        advanced.setVisible(n<3 && !sampleOnly());extra.setVisible(n<3 && !sampleOnly() && advanced.isSelected());
        create.setText(sampleOnly()?"Sample subject":n<2?"Generate image":options.grading()?"Grade full video":options.ai()?"Restyle shot":"Generate video");
        controls();
    }
    private void loadTuning(){
        int n=mode.getSelectedIndex();
        tuningDrafts.load(options,n,n==3?options.treatment.getSelectedIndex():renderer.getSelectedIndex());
    }
    private void setup() {
        tuningDrafts.save(options);
        int n=mode.getSelectedIndex();
        for(int i=0;i<4;i++)workflows[i].setSelected(n==i);
        showSource();
        attachment.setVisible(n>0);configuring=true;options.mode(n);configuring=false;
        if(n<3)sizeChoices();
        loadTuning();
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
        forgetReturn();lastStill=null;
        ++epoch;stopClip();
        id="";available=false;video=false;privateResult=false;draft=true;
        kind.setText("Preview");kind.setForeground(FG);
        preview.picture=null;preview.actual(false);controls();
        info("Your saved work is available in Recent jobs.");
        if(root.isShowing())health();
    }
    private void zoom(){
        if(!available || video || preview.picture==null || busy())return;
        preview.actual(!preview.actual);
        preview.requestFocusInWindow();
        controls();
    }
    private void magnify(boolean more){
        if(!available || video || preview.picture==null || busy())return;
        if(!preview.actual){if(more)zoom();return;}
        if(!more && preview.magnification==1){zoom();return;}
        preview.magnify(more);controls();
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
        boolean empty=prompt.getText().trim().isEmpty(),attached=sources[n]!=null;
        boolean idle=draft && !busy() && id.isEmpty();
        suggestion.setVisible(idle && !sampleOnly() && (n==0?empty:!attached));
        if(idle){
            if(n==0){
                preview.caption=sampleOnly()?"Trained subject":empty?"Start with a prompt":"Your preview";
                preview.hint=sampleOnly()?"Sample from your examples. Change the seed for variations.":empty?"Describe a scene or try an example.":"Press Ctrl + Enter to generate.";
                suggestion.setText("Load an example");
                suggestion.setIcon(glyph("spark",16,MINT));
            }else{
                preview.caption=attached?"Source selected":n==3?"Add a video":"Add an image";
                preview.hint=attached?"Review your settings and generate.":n==3?"Drop an MP4 or WebM here.":"Drop a PNG, JPEG or WebP here.";
                suggestion.setText(n==3?"Choose video":"Choose image");
                suggestion.setIcon(glyph("folder",16,MINT));
            }
        }
        if(clip==null)preview.getAccessibleContext().setAccessibleDescription(available && preview.picture!=null?
                kind.getText()+(video?" video":preview.actual?" image at "+(preview.magnification*100)+" percent. Arrows pan. Plus and minus zoom.":" image") : preview.caption+". "+preview.hint);
        preview.revalidate();preview.repaint();
    }
    void show() { prompt.requestFocusInWindow();health();tick();rain.start(); }
    void close(){
        if(subjectGuide!=null)subjectGuide.dismiss();
        if(colorPreview!=null)colorPreview.dismiss();
        rain.stop();stopClip();drafts.clear();tuning.clear();parents.clear();resultSeed=-1;
        forgetReturn();lastStill=null;
        java.util.Arrays.fill(sources,null);showSource();options.clearTracks();
    }
    boolean busy() { return active||submitting; }
    boolean privateSource(){
        SourceDraft input=sources[mode.getSelectedIndex()];
        return input!=null && input.privateSource;
    }
    String privateGuard(){
        if(!privateSource() || options.grading())return "";
        if(comfy())return mode.getSelectedIndex()==3?
                "Private video. Choose full-length grading or Local AI. For Local AI, set Computers to Local only.":
                "Private source. ComfyUI is unavailable. Choose Java or set Computers to Local only and select Local AI.";
        if(local()){
            if(activeProfile!=null && !"local".equals(str(activeProfile.getAsJsonObject("settings"),"route","")))
                return "Private source. Detach the shared profile and set Computers to Local only.";
            if(!"local".equals(WorkerPool.instance().profileRoute()))return NativeRefine.PRIVATE_HINT;
        }
        return "";
    }
    private void controls() {
        renderProgress();
        String guard=privateGuard();
        privateNotice.setVisible(privateSource());
        if(privateSource()){
            privateNotice.setForeground(guard.isEmpty()?MINT:WARN);
            privateNotice.setText(!guard.isEmpty()?guard:options.grading()?
                    "Private video. Full-length grading runs on this computer.":
                    "Private source. Java runs here. For Local AI, keep Computers set to Local only.");
        }
        previewSubject.setVisible(subject());
        previewSubject.setEnabled(subject() && !busy() && !refining);
        updateFraming();
        updateColorPreview();
        create.setEnabled(!busy() && !refining && !checking && ready && guard.isEmpty());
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
        zoom.setToolTipText(preview.actual?"Fit to preview. Use + and − to zoom, arrows to pan.":"View actual size, then use + and − to zoom and arrows to pan.");
        rainControl.setVisible(draft && !busy() && id.isEmpty());
        playbackActions.setVisible(available && video);
        toggle.setVisible(clip!=null && video);
        restyle.setEnabled(!busy());
        edit.setEnabled(!busy());animate.setEnabled(!busy());
        refineImage.setEnabled(available && !video && preview.picture!=null && !busy() && !refining);
        compare.setVisible(refineImage.isEnabled() && parents.containsKey(id));
        adjust.setVisible(!sampleOnly() && !comfy() && !local() && mode.getSelectedIndex()<3);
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
    private void profiles(){
        if(busy()){info("Wait for this render to finish before changing profiles.");return;}
        JsonObject draft=null;
        try{draft=profileSettings();}catch(Problem bad){error(bad.getMessage());}
        NativeProfiles editor=new NativeProfiles(client,draft,this::applyProfile);
        connectProfiles(editor);
        editor.show(root);
    }
    void connectProfiles(NativeProfiles editor){
        editor.renamed=this::profileRenamed;
        editor.deleted=id->{
            if(activeProfile==null || !profileId().equals(id))return;
            detachProfile();
            if(root.isShowing())health();
            info("Deleted profile detached. Your Studio values are unchanged.");
        };
        editor.editActive(activeProfile,colorMix.getValue(),saved->{
            if(activeProfile==null || !profileId().equals(str(saved,"id","")))return;
            // Advance the saved snapshot without reapplying it over live drafts.
            activeProfile=saved.deepCopy();
            profileRenamed(saved);
            updateFraming();
        });
    }
    void profileRenamed(JsonObject profile){
        if(activeProfile==null || !profileId().equals(str(profile,"id","")))return;
        String name=str(profile,"name","");
        activeProfile.addProperty("name",name);
        profileLabel.setText("Profile  ·  "+name);
    }
    JsonObject profileSettings(){
        int n=mode.getSelectedIndex();
        JsonObject data=job(n,comfy(),"",(String)size.getSelectedItem(),seed.getText(),
                (Integer)frames.getSelectedItem(),(Integer)fps.getSelectedItem(),options.amount(),
                checkpoint.getSelectedIndex()>0?(String)checkpoint.getSelectedItem():"");
        data.remove("prompt");
        if(activeProfile!=null)data.addProperty("source_profile",profileId());
        if(local())data.addProperty("renderer","local");
        if(n==2 && local())data.addProperty("strength",options.amount()/100.0);
        if(n==2)data.addProperty("segments",(Integer)options.segments.getSelectedItem());
        if(n>=2)data.addProperty("stabilize",options.stable.isSelected());
        if(n==3 && options.ai())data.addProperty("ai_restyle",true);
        if(n<3 && (local() || comfy())){
            data.addProperty("steps",(Integer)options.steps.getSelectedItem());
            data.addProperty("cfg",NativeOptions.guidance(options.cfg.getText()));
        }
        return data;
    }
    void detachProfile(){
        if(subjectGuide!=null)subjectGuide.dismiss();
        if(colorPreview!=null)colorPreview.dismiss();
        boolean wasSubject=subject();
        activeProfile=null;profileBar.setVisible(false);colorBar.setVisible(false);checkpoint.setEnabled(true);
        updateColorPreview();
        if(wasSubject){searched="";if(mode.getSelectedIndex()==0)sizeChoices();configure();}
        root.revalidate();
    }
    void applyProfile(JsonObject profile){
        applyProfile(profile,profile.getAsJsonObject("settings"));
    }
    // Keep the saved snapshot for future edits, even when displaying an earlier job's values.
    private void applyProfile(JsonObject profile,JsonObject s){
        int n=java.util.Arrays.asList(MODES).indexOf(str(s,"mode",""));
        if(busy() || n<0)return;
        detachProfile();
        String engine=str(s,"renderer","");
        int choice="java".equals(engine)?0:"comfy".equals(engine)?1:2;
        if(n!=mode.getSelectedIndex())mode.setSelectedIndex(n);
        if(n==3)options.treatment.setSelectedIndex(choice);
        else if(choice!=renderer.getSelectedIndex())renderer.setSelectedIndex(choice);
        if(n==2){
            int count=num(s,"frames",33);
            if(((DefaultComboBoxModel<Integer>)frames.getModel()).getIndexOf(count)<0)frames.addItem(count);
            frames.setSelectedItem(count);fps.setSelectedItem(num(s,"fps",12));
            options.segments.setSelectedItem(num(s,"segments",1));
        }
        if(n<3){
            preferredSizes[n][choice]=num(s,"width",512)+" × "+num(s,"height",512);
            sizeChoices();
            seed.setText(s.has("seed")?s.get("seed").getAsString():"");
            options.cfg.setText(s.get("cfg").getAsString());
            options.steps.setSelectedItem(num(s,"steps",20));
        }
        if(s.has("strength")){
            String value=Math.round(s.get("strength").getAsDouble()*100)+"%";
            if(((DefaultComboBoxModel<String>)options.strength.getModel()).getIndexOf(value)<0)options.strength.addItem(value);
            options.strength.setSelectedItem(value);
        }
        if(n>=2 && options.stable.isSelected()!=bool(s,"stabilize",true))options.stable.doClick(0);
        activeProfile=profile.deepCopy();
        String name=str(profile,"name","");
        profileLabel.putClientProperty("html.disable",Boolean.TRUE);
        profileLabel.setText("Profile  ·  "+name);
        profileLabel.setToolTipText("Model  ·  "+str(s,"model","")+"  ·  "+str(s,"route","")+
                (subject()?"  ·  Trained subject":bool(profile,"trained",false)?"  ·  Trained colors":""));
        profileBar.setVisible(true);
        colorMix.setMinimum(subject()?10:0);colorMix.setMaximum(subject()?85:100);
        colorMix.setValue(subject()?num(s,"subject_redraw",40):num(s,"color_mix",100));
        colorMix.getAccessibleContext().setAccessibleName(subject()?"Subject redraw":"Trained color mix");
        colorMix.setToolTipText(subject()?"Lower values preserve your examples. Higher values follow the prompt more freely.":
                "0% keeps the generated colors. 100% applies the complete trained look.");
        updateMixLabel();
        colorBar.setVisible(bool(profile,"trained",false) && !sampleOnly());
        updateColorPreview();
        if(subject()){searched="";sizeChoices();configure();}
        checkpoint.setEnabled(false);
        root.revalidate();info(subject()?subjectHint():"Profile selected. Review your prompt before generating.");
        if(root.isShowing())health();
    }
    boolean subject(){return activeProfile!=null && "subject".equals(str(activeProfile,"training",""));}
    private boolean colors(){
        return activeProfile!=null && bool(activeProfile,"trained",false) &&
                "color".equals(str(activeProfile,"training","")) && mode.getSelectedIndex()<2;
    }
    private void updateColorPreview(){
        previewColor.setVisible(colors());
        previewColor.setEnabled(colors() && !busy() && !refining);
    }
    private void showColorPreview(){
        if(colorPreview!=null || !colors() || busy() || refining)return;
        try{
            colorPreview=prepareColorPreview();
            pause();colorPreview.show(root);
        }catch(Problem failure){error(failure.getMessage());}
        finally{colorPreview=null;}
    }
    NativeColorPreview prepareColorPreview(){
        if(!colors() || busy() || refining)throw new Problem(400,"Choose a trained color profile first.");
        final JsonObject selected=activeProfile;
        final int original=colorMix.getValue(),version=epoch;
        return new NativeColorPreview(client,selected,original,
                ()->activeProfile==selected && colors() && version==epoch && !busy() && !refining && colorMix.getValue()==original,
                chosen->{
                    colorMix.setValue(chosen);colorMix.requestFocusInWindow();
                    info("Color mix set to "+chosen+"% in Studio. The saved profile is unchanged.");
                });
    }
    boolean sampleOnly(){return subject() && !local();}
    private void showSubjectGuide(){
        if(subjectGuide!=null || !subject() || busy() || refining)return;
        try{
            subjectGuide=prepareSubjectGuide();
            pause();
            subjectGuide.show(root);
        }catch(Problem failure){error(failure.getMessage());}
        finally{subjectGuide=null;}
    }
    NativeSubjectPreview prepareSubjectGuide(){
        if(!subject() || busy() || refining || mode.getSelectedIndex()!=0 || comfy())
            throw new Problem(400,"Select a trained subject in Text to image first.");
        final JsonObject selected=activeProfile;
        final String dimensions=(String)size.getSelectedItem(),original=seed.getText();
        final int version=epoch;
        return new NativeSubjectPreview(client,selected,dimensions,original,local(),
                ()->selected==activeProfile && version==epoch && !busy() && !refining &&
                        dimensions.equals(size.getSelectedItem()) && original.equals(seed.getText()),
                chosen->{
                    seed.setText(Integer.toString(chosen));
                    info("Seed "+chosen+" applied. Keep the same dimensions to reuse this composition.");
                    seed.requestFocusInWindow();
                });
    }
    private void updateMixLabel(){colorLabel.setText((subject()?"AI redraw  ":"Trained color  ")+colorMix.getValue()+"%");}
    private String subjectHint(){return sampleOnly()?"Java samples the learned guide using only size and seed. Your prompt is preserved.":
            "Local only. Lower redraw keeps the guide closer. Higher redraw gives your prompt more influence.";}
    String profileId(){return activeProfile==null?"":str(activeProfile,"id","");}
    void bindProfile(JsonObject body){
        if(activeProfile==null)return;
        body.addProperty("profile_id",profileId());
        if(subject()){
            if(local())body.addProperty("subject_redraw",colorMix.getValue());
            else body.remove("prompt");
        }else if(bool(activeProfile,"trained",false))body.addProperty("color_mix",colorMix.getValue());
    }
    private void health() {
        final int stamp=++probe,n=mode.getSelectedIndex();
        boolean ai=comfy(),sd=local();
        checking=true;connection.setToolTipText(null);connection.setForeground(SOFT);connection.setIcon(null);connection.setText("Checking renderer…");checkpoint.setVisible(ai && n<2);controls();
        String path=sd?(activeProfile==null?"api/local":"api/profiles/"+profileId()+"/health"):ai?"api/health":"api/java";
        client.async(() -> client.get(path).getAsJsonObject(),state -> {
            if(probe!=stamp)return;
            rendererState(state);
        },err -> { if(stamp==probe){checking=false;ready=false;connection.setText("Check failed");error(err);controls();} });
    }
    void rendererState(JsonObject state){
        int n=mode.getSelectedIndex();
        boolean ai=comfy(),sd=local(),grade=options.grading();
        String existing=activeProfile!=null && ai && n<2?str(activeProfile.getAsJsonObject("settings"),"model",""):
                (String)checkpoint.getSelectedItem();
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
        if(activeProfile!=null && ai && n<2 && checkpoint.getSelectedIndex()<=0){
            ready=false;detail="The saved checkpoint is unavailable. Check ComfyUI or detach the profile.";
        }
        if(subject() && ready)detail=subjectHint();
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
    String query(){
        if(subject() || !webSearch.isSelected() || mode.getSelectedIndex()!=0 || (!local() && !comfy()))return "";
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
        if(subject())return;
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
    private void showSource(){
        int index=mode.getSelectedIndex();
        boolean clip=index==3;
        SourceDraft item=sources[index];
        detach.setVisible(item!=null);
        thumbnail.setIcon(item!=null && item.icon!=null?item.icon:glyph(clip?"film":"photo",30,MINT));
        if(item==null){
            filename.setText(clip?"Drop a video":"Drop an image");
            sourceInfo.setText(clip?"MP4 or WebM":"PNG, JPEG or WebP");
            filename.setToolTipText(null);
        }else if(item.file!=null){
            filename.setText(item.file.getFileName().toString());
            sourceInfo.setText(clip?"Video source":"Image source");
            filename.setToolTipText("Source · "+filename.getText());
        }else{
            filename.setText((item.privateSource?"Private ":"Studio ")+(clip?"video":"image"));
            sourceInfo.setText("Trinity-"+item.result.substring(0,10)+(clip?".mp4":".png"));
            filename.setToolTipText("Source · "+sourceInfo.getText());
        }
        attachment.revalidate();attachment.repaint();
    }
    private void removeSource(){
        sources[mode.getSelectedIndex()]=null;
        showSource();controls();
        if(!busy())info("Source removed from this workflow. Your file is unchanged.");
        attach.requestFocusInWindow();
    }
    boolean choose(Path file){return choose(file,false);}
    boolean choose(Path file,boolean restricted){
        final int index=mode.getSelectedIndex();
        if(index==0)return false;
        boolean clip=index==3;
        try { fileType(file,clip); }
        catch(Problem p){error(p.getMessage());return false;}
        SourceDraft chosen=new SourceDraft(file,"",null,restricted);
        sources[index]=chosen;showSource();
        if(!clip)client.async(() -> NativeStudioPreview.thumbnail(file),icon -> {
            if(sources[index]==chosen && icon!=null){
                chosen.icon=icon;
                if(mode.getSelectedIndex()==index)thumbnail.setIcon(icon);
            }
        },ignored -> {});
        if(!busy() && id.isEmpty())draft=true;
        controls();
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
        if(privateResult && !"local".equals(WorkerPool.instance().profileRoute())){
            error(NativeRefine.PRIVATE_HINT);return;
        }
        String original=id;
        NativeRefine pass=new NativeRefine(preview.picture,resultPrompt,"comfy".equals(resultRenderer),tuning.get(id),resultSeed,privateResult);
        pass.loadProfiles(client);
        JsonObject request=pass.show(root);
        if(request==null || busy() || !original.equals(id))return;
        // Reuse the finished PNG directly. The main prompt draft and reference-search state stay untouched.
        start(request,1,null,original,null);
    }
    private void reuse(int target){
        reuse(target,()->JOptionPane.showConfirmDialog(root,
            "Replace the source in "+workflows[target].getText()+"? Your original file and prompt stay unchanged.",
            "Use this result",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION);
    }
    void reuse(int target,java.util.function.BooleanSupplier confirm){
        if(busy() || !available || video!=(target==3))return;
        SourceDraft prior=sources[target];
        String selected=id;
        if(prior!=null && !id.equals(prior.result) && !confirm.getAsBoolean())return;
        if(busy() || !available || !selected.equals(id) || prior!=sources[target])return;
        pause();
        mode.setSelectedIndex(target);
        sources[target]=new SourceDraft(null,id,preview.picture==null?null:NativeStudioPreview.thumbnail(preview.picture),privateResult);
        showSource();controls();
        prompt.requestFocusInWindow();prompt.selectAll();
        if(privateSource()){
            if(privateGuard().isEmpty())info(privateNotice.getText());else error(privateGuard());
            return;
        }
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
        if(subject() || refining || busy() || options.grading())return;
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
        String guard=privateGuard();
        if(!guard.isEmpty()){controls();error(guard);return;}
        if(!create.isEnabled())return;
        String text=sampleOnly()?"":options.grading()?(String)options.grade.getSelectedItem():description();if(text==null) return;
        int n=mode.getSelectedIndex();
        SourceDraft selected=sources[n];
        if(n>0 && selected==null){error("Choose a source file first.");attach.requestFocusInWindow();return;}
        Path file=selected==null?null:selected.file;
        String previous=selected==null?"":selected.result;
        JsonObject body;
        try {
            body=job(n,comfy(),text,(String)size.getSelectedItem(),seed.getText(),
                    (Integer)frames.getSelectedItem(),(Integer)fps.getSelectedItem(),options.amount(),
                    checkpoint.getSelectedIndex()>0?(String)checkpoint.getSelectedItem():"");
            if(local()){
                body.addProperty("renderer","local");
                if(n==2)body.addProperty("strength",options.amount()/100.0);
            }
            if(!sampleOnly())options.apply(body,comfy() || local());
            bindProfile(body);
        } catch(Problem p){error(p.getMessage());return;}
        Path audio=options.custom()?options.track:null;
        if(!sampleOnly() && n<3 && !comfy() && !local())adjustments.addTo(body);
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
    // A failed redraw should leave the original available to try again. Keep
    // at most one small preview, reloading larger images only on recovery.
    void rememberSource(String previous){
        forgetReturn();
        if(lastStill==null || !available || video || previous.isEmpty() || !previous.equals(id)
                || !id.equals(value(lastStill,"id")))return;
        returnStill=lastStill;
        if(preview.picture!=null && (long)preview.picture.getWidth()*preview.picture.getHeight()<=4096L*1024)
            returnPicture=preview.picture;
    }
    private void forgetReturn(){returnStill=null;returnPicture=null;returnJob="";}
    boolean recoverSource(String reason,boolean failed){
        if(returnStill==null)return false;
        JsonObject row=returnStill;
        java.awt.image.BufferedImage picture=returnPicture;
        forgetReturn();
        ++epoch;
        display(row,picture);
        String note="Original image restored. "+reason;
        if(failed)error(note);else info(note);
        return true;
    }
    private void start(JsonObject body,int n,Path file,String previous,Path audio){
        final boolean restricted=n>0 && file!=null && sources[n]!=null &&
                sources[n].privateSource && file.equals(sources[n].file);
        rememberSource(n==1?previous:"");
        stopClip();
        lostUpdates=0;
        started=System.nanoTime();draft=false;preview.actual(false);epoch++;submitting=true;id="";preview.picture=null;video=false;available=false;
        kind.setText("Creating");kind.setForeground(FG);
        preview.caption="Preparing your render";preview.hint="Preparing the settings and files.";
        info(n>0?"Preparing the source file…":"Sending your prompt…");controls();
        client.async(() -> {
            if(n>0)body.addProperty("input_id",previous.isEmpty()?client.upload(file,n==3,restricted):uploadResult(previous,n==3));
            if(audio!=null)body.addProperty("audio_id",client.uploadAudio(audio));
            return client.post("api/jobs",body);
        },job->{
            String key=value(job,"id");
            if(n<=1 && key.matches("[a-f0-9]{32}") && !"java".equals(value(body,"renderer"))){
                tuning.put(key,new NativeRefine.Tuning(body));
                if(tuning.size()>50)tuning.remove(tuning.keySet().iterator().next());
            }
            if(n==1 && !previous.isEmpty())linkResult(value(job,"id"),previous);
            display(job);
        },err -> {
            submitting=false;
            if(recoverSource(err,true))return;
            kind.setText("Preview");preview.caption="Could not start";preview.hint="Review the message below";controls();error(err);
        });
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
        String line=bool(job,"private_source",false)?"Private source  ·  Saved to output":"Saved to output";
        if(job.has("seed") && !job.get("seed").isJsonNull())line+="   ·   Seed "+job.get("seed").getAsString();
        int time=num(job,"render_ms",-1);
        return time>=0?line+"   ·   "+elapsed(time):line;
    }
    void display(JsonObject job,java.awt.image.BufferedImage still){
        stopClip();
        lostUpdates=0;
        submitting=false;
        String next=value(job,"id");
        if(!next.matches("[a-f0-9]{32}")){
            active=false;if(recoverSource("Invalid job response.",true))return;
            controls();error("Invalid job response.");return;
        }
        draft=false;preview.actual(false);id=next;String state=value(job,"status");
        active=state.matches("queued|checking|running");
        if(returnStill!=null){
            if(returnJob.isEmpty())returnJob=next;
            if(!returnJob.equals(next))forgetReturn();
            else if(state.equals("failed")||state.equals("cancelled")){
                recoverSource(state.equals("failed")?value(job,"detail"):"Redraw cancelled.",state.equals("failed"));
                return;
            }else if(!active)forgetReturn();
        }
        lastStill=null;
        kind.setText(state.equals("completed")?"Result":state.isEmpty()?"Preview":Character.toUpperCase(state.charAt(0))+state.substring(1));
        kind.setForeground(state.equals("failed")?WARN:FG);
        preview.picture=null;video=false;available=false;privateResult=false;
        String detail=value(job,"detail");
        if(active && detail.trim().isEmpty())detail="Waiting for the next update…";
        if(state.equals("failed"))error(detail);else info(detail);
        if(state.equals("completed") && job.getAsJsonArray("results").size()>0){
            video="video".equals(value(job.getAsJsonArray("results").get(0).getAsJsonObject(),"kind"));
            available=true;resultPrompt=value(job,"prompt");resultRenderer=value(job,"renderer");
            privateResult=bool(job,"private_source",false);
            if(!video)lastStill=job.deepCopy();
            resultSeed=num(job,"seed",-1);
            info(summary(job)+"\n"+compact(displayPrompt(job),100));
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
            preview.setToolTipText("Drag the timeline to seek. Space plays or pauses. Left and Right step through frames.");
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
        preview.setToolTipText(null);
        preview.getAccessibleContext().setAccessibleDescription(null);
    }
    private void seekClip(double fraction){
        if(clip==null)return;
        playback.stop();clip.seek(fraction);updatePlayback();
    }
    private void stepClip(int frames){
        if(clip==null){preview.panBy(-frames*48,0);return;}
        playback.stop();clip.step(frames);updatePlayback();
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
        String description=clip.playing()?"Playing silent preview":"Frame "+(clip.index()+1)+" of "+clip.count();
        preview.getAccessibleContext().setAccessibleDescription(description+". Space plays or pauses. Left and Right step through frames.");
        kind.setText(clip.playing()?String.format(Locale.ROOT,"MP4  ·  %.1f s",clip.seconds()):description);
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
            active=false;forgetReturn();kind.setText("Status unavailable");preview.caption="Lost contact";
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
    static String displayPrompt(JsonObject job){
        String title=value(job,"prompt");
        return title.isEmpty() && job.has("profile_id") && "java".equals(value(job,"renderer"))?"Subject variation":title;
    }
    static boolean reusable(JsonObject job){
        String text=value(job,"prompt");
        return !text.trim().isEmpty() && text.length()<=2000 && !confidential(text)
                && !"grade".equals(value(job,"renderer")) && num(job,"seed",-1)>=0;
    }
    boolean reuseDraft(JsonObject job){
        if(busy() || refining || mode.getSelectedIndex()==3 || !reusable(job))return false;
        String text=value(job,"prompt"),number=String.valueOf(num(job,"seed",-1));
        boolean changed=!prompt.getText().isEmpty() && !prompt.getText().equals(lastExample) && !prompt.getText().equals(text);
        if((changed || !seed.getText().isEmpty() && !seed.getText().equals(number))
                && JOptionPane.showConfirmDialog(root,"Replace the current prompt and seed? Your source and other settings stay the same.",
                "Reuse draft",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return false;
        if(!prompt.getText().equals(text))prompt.setText(text);
        prompt.setCaretPosition(0);seed.setText(number);prompt.requestFocusInWindow();
        info("Prompt and seed "+number+" loaded. Review your source and settings before generating.");
        return true;
    }
    String recipeGuard(JsonObject job){
        if(busy() || refining)return "Finish the current task before loading settings.";
        JsonObject values=job.getAsJsonObject("recipe");
        int n=StudioSpec.MODES.indexOf(str(values,"mode",""));
        if(n<0)return "This workflow is unavailable.";
        String engine=str(values,"renderer",""),route=str(values,"route","");
        if((bool(job,"private_source",false) || sources[n]!=null && sources[n].privateSource)
                && ("comfy".equals(engine) || "local".equals(engine) && !"local".equals(route)))
            return "Private sources need Java or Local AI on this computer. Choose a local profile.";
        if("local".equals(engine) && !WorkerPool.instance().profileRoute().equals(route)){
            String required="remote".equals(route)?"Helpers only":"auto".equals(route)?"Balanced":"Local only";
            return "This profile needs "+required+". Review the sharing mode in Computers before loading.";
        }
        return "";
    }
    boolean loadRecipe(JsonObject job,JsonObject profile){
        if(!NativeJobSettings.matches(job,profile) || !recipeGuard(job).isEmpty())return false;
        JsonObject settings=job.getAsJsonObject("recipe");
        applyProfile(profile,settings);
        info(mode.getSelectedIndex()==0?"Job settings loaded. Review the draft before generating.":
                "Job settings loaded. Review your draft and choose or confirm a source before generating.");
        return true;
    }
    private void recent(){
        if(busy()){info("Wait for the current task to finish before opening an earlier job.");return;}
        client.async(() -> client.get("api/jobs").getAsJsonObject().getAsJsonArray("jobs"),jobs -> {
            if(busy())return;
            if(jobs.size()==0){info("No jobs yet in this session.");return;}
            pause();
            NativeRecentJobs review=new NativeRecentJobs(jobs,mode.getSelectedIndex()!=3);
            NativeRecentJobs.Action action=review.show(root);
            JsonObject selected=review.selected();
            if(action==null || selected==null || busy())return;
            if(action==NativeRecentJobs.Action.OPEN){epoch++;started=0;display(selected);}
            else if(action==NativeRecentJobs.Action.REUSE)reuseDraft(selected);
            else if(action==NativeRecentJobs.Action.SETTINGS){
                new NativeJobSettings(client,selected,()->recipeGuard(selected),profile->{
                    if(!loadRecipe(selected,profile))error("Settings unavailable. Review the job again.");
                }).show(root);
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
