package trinity;

import com.google.gson.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.LinkedHashSet;
import javax.swing.*;
import javax.swing.plaf.basic.BasicSliderUI;
import static trinity.NativeTheme.*;
import static trinity.NativeStudio.field;
import static trinity.Util.*;

/** A standalone image-to-image draft. The original result is read only after the user accepts. */
final class NativeRefine {
    static final String PRIVATE_HINT="Private source. Set Computers to Local only before using Local AI.";
    private final boolean privateSource;
    final JPanel root=new JPanel(new BorderLayout(0,17));
    final JTextArea prompt=text("Describe the refined image",4);
    final JSlider amount=new JSlider(1,85,25);
    final JLabel percentage=label("25%",22,MINT,true);
    final JButton subtle=button("Polish  25%",false,()->preset(25));
    final JButton revise=button("Restyle  45%",false,()->preset(45));
    final JButton recover=button("Missing subject  65%",false,()->preset(65));
    final JButton undoLevel=button("Undo",false,this::restoreLevel);
    final JLabel guide=note(" ");
    final JTextField subject=NativeOptions.entry("Missing subject","");
    final JButton putFirst=button("Put first",false,this::prependSubject);
    private final JPanel help=panel(new CardLayout());
    private int savedLevel=-1;
    final JComboBox<String> model=choice("AI renderer",new String[]{"Local AI","ComfyUI"});
    final JComboBox<String> size;
    final JComboBox<Integer> sampling=choice("Sampling steps",stepChoices());
    private static Integer[] stepChoices(){
        Integer[] choices=new Integer[80];
        for(int i=0;i<choices.length;i++)choices[i]=i+1;
        return choices;
    }
    final JTextField seed=NativeOptions.entry("Optional seed","");
    final JTextField avoid=NativeOptions.entry("Negative prompt","");
    final JTextField cfg=NativeOptions.entry("Guidance","7");
    final JButton reuse=button("Use original seed",false,()->seed.setText(originalSeed()));
    private int sourceSeed=-1;
    private String originalSeed(){return sourceSeed<0?"":Integer.toString(sourceSeed);}
    static final class Tuning {
        final String negative,guidance;
        final int steps;
        Tuning(JsonObject request){
            negative=StudioSpec.prompt(request,"negative_prompt");
            guidance=request.has("cfg")?request.get("cfg").getAsString():"7";
            int count=num(request,"steps",Sampling.BALANCED.steps);
            steps=count>=1 && count<=80?count:Sampling.BALANCED.steps;
        }
    }
    final JLabel message=note("");
    final JButton apply=button("Refine image",true,this::submit);
    final JScrollPane settings;
    private JsonObject result;
    private JDialog dialog;
    final JComboBox<String> saved=choice("Saved model for refinement",new String[]{"Current model"});
    final JButton reload=button("Refresh",false,this::refreshModels);
    private final java.util.List<JsonObject> choices=new java.util.ArrayList<>();
    private NativeClient client;
    private JsonObject catalog,selected;
    private int generation;
    private boolean updating,closed,verified;

    NativeRefine(BufferedImage source,String original,boolean comfy){
        this(source,original,comfy,null,-1);
    }
    NativeRefine(BufferedImage source,String original,boolean comfy,Tuning tuning,int initialSeed){
        this(source,original,comfy,tuning,initialSeed,false);
    }
    NativeRefine(BufferedImage source,String original,boolean comfy,Tuning tuning,int initialSeed,boolean privateSource){
        this.privateSource=privateSource;
        sourceSeed=initialSeed;
        reuse.setVisible(initialSeed>=0);
        reuse.setToolTipText("Copy the source seed into this draft. Clear it for a fresh variation.");
        if(tuning!=null){avoid.setText(tuning.negative);cfg.setText(tuning.guidance);}
        avoid.setToolTipText("Describe unwanted details, for example blurry text or extra objects.");
        cfg.setToolTipText("Prompt guidance, from 0 to 30. A high value can exaggerate details.");
        int w=source.getWidth(),h=source.getHeight();
        size=choice("Output size",sizes(w,h));
        if(privateSource){
            model.removeItemAt(1);model.setEnabled(false);
            model.setToolTipText("Private images cannot be sent to ComfyUI or shared helpers.");
        }
        model.setSelectedIndex(comfy && !privateSource?1:0);
        root.setBackground(BG);root.setBorder(inset(21,24));
        JLabel title=label("Refine image",24,FG,true);
        title.setIcon(glyph("spark",24,MINT));title.setIconTextGap(10);
        root.add(stack(5,title,note(privateSource?"Private image. Only Local AI on this computer can refine it.":
                "Save a new picture and keep the original. You can refine the result again.")),BorderLayout.NORTH);
        prompt.setText(original);prompt.setCaretPosition(0);prompt.setBorder(null);
        PromptDrafts.installHistory(prompt);
        JPanel editor=surface(new BorderLayout(),PANEL,11);
        editor.add(scroll(prompt,PANEL));editor.setPreferredSize(new Dimension(366,121));
        JPanel inputs=panel(new BorderLayout(16,0));
        JPanel picture=field("Source  ·  "+w+" × "+h,preview(source));
        picture.setPreferredSize(new Dimension(194,picture.getPreferredSize().height));
        inputs.add(picture,BorderLayout.WEST);
        inputs.add(field("Prompt",editor),BorderLayout.CENTER);
        inputs.setPreferredSize(new Dimension(596,inputs.getPreferredSize().height));

        JPanel slider=surface(new BorderLayout(0,4),SIDE,15);
        JLabel control=label("Refinement",16,FG,true);control.setLabelFor(amount);
        slider.add(line(control,percentage,10),BorderLayout.NORTH);
        slider.add(slider(),BorderLayout.CENTER);
        for(JButton action:new JButton[]{subtle,revise,recover,undoLevel}){
            action.setFont(font(13,true));action.setBorder(inset(6,10));
        }
        recover.setToolTipText("Try a stronger pass for a missing object. Review your prompt before refining.");
        undoLevel.setToolTipText("Return to your last manual refinement level.");
        undoLevel.setEnabled(false);
        subject.setToolTipText("Name the missing subject, for example a single red lighthouse.");
        subject.addActionListener(e->prependSubject());
        JPanel entry=panel(new BorderLayout(8,0));
        entry.add(note("Subject"),BorderLayout.WEST);
        entry.add(NativeOptions.box(subject),BorderLayout.CENTER);
        JButton dismiss=button("Dismiss",false,this::hideSubject);
        dismiss.setToolTipText("Clear this subject field and leave your prompt alone.");
        entry.add(row(4,putFirst,dismiss),BorderLayout.EAST);
        help.add(guide,"guide");help.add(entry,"subject");
        slider.add(stack(7,line(row(4,subtle,revise,recover),undoLevel,6),help),BorderLayout.SOUTH);
        describeLevel();

        JPanel options=panel(new GridLayout(1,4,10,0));
        options.add(field("AI renderer",model));options.add(field("Output size",size));
        sampling.setSelectedItem(tuning==null?Sampling.BALANCED.steps:tuning.steps);
        sampling.setMaximumRowCount(9);
        ListCellRenderer<? super Integer> renderStep=sampling.getRenderer();
        sampling.setRenderer((list,value,index,selected,focus)->{
            Component cell=renderStep.getListCellRendererComponent(list,value,index,selected,focus);
            if(value!=null && cell instanceof JLabel){
                for(Sampling preset:Sampling.values())if(value.intValue()==preset.steps)((JLabel)cell).setText(preset.toString());
            }
            return cell;
        });
        sampling.setToolTipText("1 to 80 sampling steps. Try Quick at 10, Balanced at 20 or Detail at 32. More steps take longer.");
        sampling.setFont(font(13,false));
        options.add(field("Steps",sampling));
        options.add(field("Seed (optional)",NativeOptions.box(seed)));
        seed.setToolTipText("Leave blank for a random seed, or enter a whole number from 0 to 2147483647.");
        size.setToolTipText("Sizes follow the source shape, rounded to multiples of eight pixels.");
        JPanel exclusions=panel(new BorderLayout(10,0));
        exclusions.add(field("Negative prompt (optional)",NativeOptions.box(avoid)),BorderLayout.CENTER);
        // The shared form column normally stretches to its parent. BorderLayout.EAST
        // uses its preferred width, so reserve enough room for both label and input.
        JPanel guidance=field("Guidance",NativeOptions.box(cfg));
        guidance.setPreferredSize(new Dimension(140,guidance.getPreferredSize().height));
        exclusions.add(guidance,BorderLayout.EAST);
        // Keep the submit button and validation message visible on short displays.
        saved.setEnabled(false);
        saved.setPrototypeDisplayValue("A saved model for refinement");
        saved.setToolTipText("Only the base model is used. Training, prompts and other profile settings stay separate.");
        reload.setEnabled(false);reload.setFont(font(13,true));reload.setBorder(inset(7,10));
        reload.setToolTipText("Reload saved models and check availability again  ·  F5");
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("F5"),"Reload saved models",
                ()->{if(reload.isEnabled())reload.doClick(0);});
        JPanel models=field("Saved model  ·  optional, without profile training",line(saved,reload,7));
        JPanel form=new SettingsForm(stack(12,inputs,slider,options,models,exclusions));
        settings=scroll(form,BG);
        settings.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        settings.getAccessibleContext().setAccessibleName("Refinement settings");
        revealFields(form,form);
        root.add(settings,BorderLayout.CENTER);
        model.addActionListener(e->{
            if(catalog!=null)installModels(catalog,null);
            else hint();
        });
        saved.addActionListener(e->{if(!updating)selectModel();});hint();
        JButton cancel=button("Cancel",false,this::cancel);
        apply.setIcon(glyph("spark",16,SIDE));
        JPanel actions=panel(new BorderLayout(12,0));
        actions.add(reuse,BorderLayout.WEST);actions.add(cancel,BorderLayout.CENTER);actions.add(apply,BorderLayout.EAST);
        JPanel bottom=panel(new BorderLayout(0,15));
        bottom.add(message,BorderLayout.NORTH);
        bottom.add(line(note("No web search"),actions,10));
        root.add(bottom,BorderLayout.SOUTH);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Cancel",this::cancel);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control ENTER"),"Refine image",this::submit);
    }
    private static final class SettingsForm extends JPanel implements Scrollable {
        SettingsForm(JPanel fields){super(new BorderLayout());setOpaque(false);add(fields);}
        public Dimension getPreferredScrollableViewportSize(){return getPreferredSize();}
        public int getScrollableUnitIncrement(Rectangle r,int axis,int direction){return 24;}
        public int getScrollableBlockIncrement(Rectangle r,int axis,int direction){
            return Math.max(24,(axis==SwingConstants.VERTICAL?r.height:r.width)-24);
        }
        public boolean getScrollableTracksViewportWidth(){return getParent()!=null && getParent().getWidth()>=530;}
        public boolean getScrollableTracksViewportHeight(){return false;}
    }
    private static void revealFields(JPanel view,Container parent){
        for(Component c:parent.getComponents()){
            if(c instanceof JTextField || c instanceof JTextArea || c instanceof AbstractButton ||
                    c instanceof JComboBox || c instanceof JSlider){
                c.addFocusListener(new java.awt.event.FocusAdapter(){
                    @Override public void focusGained(java.awt.event.FocusEvent event){
                        if(!c.isShowing())return;
                        Rectangle visible=SwingUtilities.convertRectangle(c.getParent(),c.getBounds(),view);
                        visible.grow(4,12);
                        view.scrollRectToVisible(visible);
                    }
                });
            }else if(c instanceof Container)revealFields(view,(Container)c);
        }
    }
    private static JComponent preview(BufferedImage source){
        JComponent view=new JComponent(){
            @Override protected void paintComponent(Graphics graphics){
                Graphics2D g=smooth(graphics);
                try{
                    g.setColor(SIDE);g.fillRoundRect(0,0,getWidth(),getHeight(),14,14);
                    int sw=source.getWidth(),sh=source.getHeight();
                    double scale=Math.min(getWidth()/(double)sw,getHeight()/(double)sh);
                    int w=Math.max(1,(int)Math.round(sw*scale)),h=Math.max(1,(int)Math.round(sh*scale));
                    g.setClip(new java.awt.geom.RoundRectangle2D.Double(0,0,getWidth(),getHeight(),14,14));
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.drawImage(source,(getWidth()-w)/2,(getHeight()-h)/2,w,h,null);
                }finally{g.dispose();}
            }
        };
        view.setPreferredSize(new Dimension(194,121));
        return view;
    }
    private JSlider slider(){
        amount.getAccessibleContext().setAccessibleName("Refinement");
        amount.setToolTipText("Drag the slider or use the arrow keys. Higher values redraw more of the picture.");
        amount.setOpaque(false);amount.setPreferredSize(new Dimension(300,30));
        amount.setUI(new BasicSliderUI(amount){
            @Override protected Dimension getThumbSize(){return new Dimension(22,22);}
            @Override public void paintTrack(Graphics graphics){
                Graphics2D g=smooth(graphics);
                int y=trackRect.y+trackRect.height/2-3;
                g.setColor(EDGE);g.fillRoundRect(trackRect.x,y,trackRect.width,6,6,6);
                g.setColor(MINT);g.fillRoundRect(trackRect.x,y,xPositionForValue(amount.getValue())-trackRect.x,6,6,6);
                g.dispose();
            }
            @Override public void paintThumb(Graphics graphics){
                Graphics2D g=smooth(graphics);
                int x=thumbRect.x,y=thumbRect.y;
                if(amount.hasFocus()){g.setColor(FG);g.drawOval(x,y,21,21);}
                g.setColor(MINT);g.fillOval(x+2,y+2,18,18);
                g.setColor(SIDE);g.fillOval(x+8,y+8,6,6);g.dispose();
            }
            @Override public void paintFocus(Graphics graphics){} // Thumb outline indicates keyboard focus.
        });
        amount.addChangeListener(e->describeLevel());
        return amount;
    }
    private void describeLevel(){
        int n=amount.getValue();
        percentage.setText(n+"%");
        String advice=n<15?"Very little changes. Fine details may stay exactly as they are.":
            n<35?"Keep the composition and make small changes to texture and light.":
            n<60?"Explore a new look. Shapes and colors may change.":
            n<76?"Missing something? Put it first in the prompt. The scene may shift.":
            "Expect a different composition. The original stays saved.";
        guide.setText(advice);
        amount.getAccessibleContext().setAccessibleDescription(n+" percent. "+advice);
    }
    private void preset(int level){
        if(savedLevel<0 && level!=amount.getValue())savedLevel=amount.getValue();
        undoLevel.setEnabled(savedLevel>=0);
        amount.setValue(level);
        if(level==65){
            ((CardLayout)help.getLayout()).show(help,"subject");
            subject.requestFocusInWindow();
        }else if(subject.getText().trim().isEmpty())hideSubject();
    }
    private void hideSubject(){
        subject.setText("");
        ((CardLayout)help.getLayout()).show(help,"guide");
        hint();
    }
    private void prependSubject(){
        String focus=subject.getText().trim();
        if(focus.isEmpty()){subject.requestFocusInWindow();return;}
        String current=prompt.getText().trim();
        String prefix=focus+(current.isEmpty()?"":", ");
        boolean same=current.equalsIgnoreCase(focus) || current.regionMatches(true,0,focus+",",0,focus.length()+1);
        String next=same?current:prefix+current;
        try{
            StudioSpec.prompt(obj("prompt",next),"prompt");
            if(NativeClient.confidential(next))throw new Problem(400,"Keep private information out of prompts.");
        }catch(Problem invalid){
            message.setForeground(WARN);message.setText(invalid.getMessage());return;
        }
        // Inserting in one document operation makes Ctrl+Z restore the original draft.
        if(!same)prompt.insert(prefix,0);
        hideSubject();
        prompt.requestFocusInWindow();prompt.setCaretPosition(0);
        message.setText("Review the prompt before refining."+(same?" The subject was already first.":" Ctrl+Z reverses the insertion."));
    }
    private void restoreLevel(){
        if(savedLevel<0)return;
        amount.setValue(savedLevel);savedLevel=-1;
        if(subject.getText().trim().isEmpty())hideSubject();
        undoLevel.setEnabled(false);amount.requestFocusInWindow();
    }
    static String[] sizes(int width,int height){
        int limit=StudioSpec.AI_EDGE,edge=Math.max(width,height);
        LinkedHashSet<String> values=new LinkedHashSet<>();
        for(int target:new int[]{Math.min(edge,limit),512,768,1024,1280,limit}){
            double scale=target/(double)edge;
            int w=Math.max(64,8*(int)Math.round(width*scale/8));
            int h=Math.max(64,8*(int)Math.round(height*scale/8));
            values.add(w+" × "+h);
        }
        return values.toArray(new String[0]);
    }
    void loadProfiles(NativeClient client){
        this.client=client;
        refreshModels();
    }
    private void refreshModels(){
        if(closed || client==null)return;
        final int stamp=++generation;
        final String keep=str(selected,"id","");
        saved.setEnabled(false);reload.setEnabled(false);verified=false;
        apply.setEnabled(saved.getSelectedIndex()==0);
        message.setForeground(SOFT);message.setText("Loading saved models…");
        client.async(()->client.get("api/profiles").getAsJsonObject(),reply->{
            if(!closed && generation==stamp)installModels(reply,keep);
        },failure->{
            if(closed || generation!=stamp)return;
            reload.setEnabled(true);saved.setEnabled(saved.getItemCount()>1);
            message.setForeground(WARN);
            message.setText(selected==null?"Saved models unavailable. You can still use the current model.":
                    "Refresh failed. Retry or explicitly choose the current model.");
        });
    }
    private boolean compatible(JsonObject p){
        if(!str(p,"id","").matches("[a-f0-9]{32}") || !p.has("settings") || !p.get("settings").isJsonObject())return false;
        JsonObject s=p.getAsJsonObject("settings");
        if(!str(s,"mode","").matches("text-to-image|image-to-image") || str(s,"model","").trim().isEmpty())return false;
        boolean comfy=model.getSelectedIndex()==1;
        String route=str(s,"route","");
        if(privateSource && (comfy || !route.equals("local")))return false;
        return (comfy?"comfy":"local").equals(str(s,"renderer","")) &&
                route.equals(comfy?"comfy":WorkerPool.instance().profileRoute());
    }
    void installModels(JsonObject reply,String keep){
        if(closed)return;
        catalog=reply;
        updating=true;
        int index=0;
        try{
            saved.removeAllItems();choices.clear();
            saved.addItem(model.getSelectedIndex()==1?"Default ComfyUI checkpoint":"Current Local AI model");
            if(reply.has("profiles") && reply.get("profiles").isJsonArray()){
                for(JsonElement item:reply.getAsJsonArray("profiles")){
                    if(!item.isJsonObject() || !compatible(item.getAsJsonObject()))continue;
                    JsonObject p=item.getAsJsonObject();
                    choices.add(p.deepCopy());
                    // JComboBox selects equal strings by first match. Keep even identical labels distinct.
                    saved.addItem(choices.size()+"   "+str(p,"name","Profile")+"  ·  "+str(p.getAsJsonObject("settings"),"model",""));
                    if(str(p,"id","").equals(keep))index=choices.size();
                }
            }
            if(keep!=null && !keep.isEmpty() && index==0){
                saved.addItem("Unavailable profile  ·  choose another");
                index=choices.size()+1;
            }
            saved.setSelectedIndex(index);
            saved.setEnabled(index>0 || !choices.isEmpty());
            reload.setEnabled(true);
        }finally{updating=false;}
        selectModel();
    }
    private void selectModel(){
        final int stamp=++generation;
        int index=saved.getSelectedIndex();
        verified=false;
        apply.setEnabled(index==0);
        if(index==0){
            selected=null;hint();
            if(choices.isEmpty())message.setText("No saved models match this renderer and sharing mode.");
            return;
        }
        if(index<0 || index>choices.size()){
            message.setForeground(WARN);message.setText("This model is unavailable. Choose another or refresh.");return;
        }
        selected=choices.get(index-1);
        final boolean comfy=model.getSelectedIndex()==1;
        final String file=str(selected.getAsJsonObject("settings"),"model","");
        final String path=comfy?"api/health":"api/profiles/"+str(selected,"id","")+"/health";
        message.setText("Checking the selected model…");message.setForeground(SOFT);
        if(client==null)return;
        client.async(()->{
            JsonObject state=client.get(path).getAsJsonObject();
            JsonObject engine=state.getAsJsonObject("engine");
            if(!bool(engine,"online",false))return false;
            if(comfy && (!engine.has("checkpoints") || !engine.getAsJsonArray("checkpoints").contains(new JsonPrimitive(file))))return false;
            for(JsonElement e:state.getAsJsonArray("workflows")){
                JsonObject workflow=e.getAsJsonObject();
                if("image-to-image".equals(str(workflow,"mode","")))
                    return bool(workflow,"ready",false) || (comfy && !bool(workflow,"blocked",true));
            }
            return false;
        },ok->{
            if(closed || stamp!=generation)return;
            verified=ok && compatible(selected);
            apply.setEnabled(verified);
            message.setForeground(verified?SOFT:WARN);
            message.setText(verified?"Saved model only. Your refinement settings stay unchanged.":
                    "Model unavailable. Check Models or Computers, then refresh.");
        },problem->{
            if(closed || stamp!=generation)return;
            message.setForeground(WARN);message.setText("Model unavailable. Refresh or choose another model.");
        });
    }
    private void hint(){
        if(saved.getSelectedIndex()>0){
            message.setForeground(verified?SOFT:WARN);
            message.setText(verified?"Using the saved model only. Profile training stays off.":"Wait for the model check or choose the current model.");
            return;
        }
        message.setForeground(SOFT);
        message.setText(privateSource?PRIVATE_HINT:model.getSelectedIndex()==1?"Uses the default checkpoint in ComfyUI on this computer.":
                "Uses your current model and the sharing settings in Computers.");
    }
    JsonObject request(){
        if(privateSource && (model.getSelectedIndex()!=0 || !"local".equals(WorkerPool.instance().profileRoute())))
            throw new Problem(409,PRIVATE_HINT);
        if(!subject.getText().trim().isEmpty())throw new Problem(400,"Choose Put first or clear the subject before you refine.");
        String description=StudioSpec.prompt(obj("prompt",prompt.getText()),"prompt");
        boolean comfy=model.getSelectedIndex()==1;
        JsonObject body=NativeStudio.job(1,comfy,description,(String)size.getSelectedItem(),seed.getText(),0,0,amount.getValue(),"");
        if(!comfy)body.addProperty("renderer","local");
        if(saved.getSelectedIndex()!=0){
            if(!verified || selected==null || !compatible(selected))throw new Problem(409,"Choose an available saved model or the current model.");
            body.addProperty("model_profile_id",str(selected,"id",""));
        }
        body.addProperty("steps",(Integer)sampling.getSelectedItem());
        String negative=StudioSpec.prompt(obj("negative_prompt",avoid.getText()),"negative_prompt");
        if(NativeClient.confidential(negative))throw new Problem(400,"Remove credentials from the negative prompt.");
        if(!negative.isEmpty())body.addProperty("negative_prompt",negative);
        body.addProperty("cfg",NativeOptions.guidance(cfg.getText()));
        return body;
    }
    private void submit(){
        try{result=request();cancel();}
        catch(Problem p){message.setForeground(WARN);message.setText(p.getMessage());}
    }
    private void cancel(){closed=true;generation++;dialog.dispose();}
    JsonObject show(Component owner){
        dialog=new JDialog(SwingUtilities.getWindowAncestor(owner),"Trinity  ·  Refine image",Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(root);dialog.getRootPane().setDefaultButton(apply);
        dialog.pack();
        Rectangle bounds=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        dialog.setSize(Math.min(bounds.width,dialog.getWidth()+20),Math.min(bounds.height,dialog.getHeight()+4));
        dialog.setLocationRelativeTo(owner);
        EventQueue.invokeLater(prompt::requestFocusInWindow);
        try{dialog.setVisible(true);}finally{closed=true;generation++;}
        return result;
    }
}
