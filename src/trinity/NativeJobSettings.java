package trinity;

import com.google.gson.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.function.*;
import javax.swing.*;
import static trinity.NativeTheme.*;
import static trinity.Util.*;

/** Review a completed render. Only a still-matching full profile can be loaded. */
final class NativeJobSettings {
    private final NativeClient client;
    private final JsonObject job;
    private final Supplier<String> guard;
    private final Consumer<JsonObject> commit;
    private JsonObject reviewed;
    private boolean pending,closed;
    private JDialog dialog;
    final JPanel root=panel(new BorderLayout(0,13));
    final JTextArea details=text("Settings used for this job",9);
    final JTextArea notice=text("Profile status",3);
    final JButton load=button("Load settings",true,()->checkProfile(true));
    final JButton refresh=button("Refresh",false,()->checkProfile(false));
    final JButton dismiss=button("Close",false,this::close);

    NativeJobSettings(NativeClient client,JsonObject job,Supplier<String> guard,Consumer<JsonObject> commit){
        this.client=client;this.job=job;this.guard=guard;this.commit=commit;
        root.setOpaque(true);root.setBackground(BG);root.setBorder(inset(18,20));
        JLabel heading=label("Job settings",22,FG,true);
        heading.setIcon(glyph("history",21,MINT));heading.setIconTextGap(8);
        root.add(line(heading,label("Recent jobs",13,MINT,true),8),BorderLayout.NORTH);
        details.setEditable(false);details.setText(description(job));details.setCaretPosition(0);
        details.setFont(font(15,false));details.setBorder(inset(12,14));
        JScrollPane body=scroll(details,PANEL);
        body.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        root.add(body,BorderLayout.CENTER);
        notice.setEditable(false);notice.setOpaque(false);notice.setFont(font(14,false));
        notice.setBorder(null);
        JPanel actions=panel(new BorderLayout(8,0));
        actions.add(refresh,BorderLayout.WEST);
        actions.add(row(8,dismiss,load),BorderLayout.EAST);
        load.setIcon(glyph("check",15,SIDE));
        load.setToolTipText("Load the profile and recorded settings into Studio  ·  Ctrl + Enter");
        refresh.setToolTipText("Check the latest saved profile  ·  F5");
        root.add(stack(12,notice,actions),BorderLayout.SOUTH);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Close review",this::close);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control ENTER"),"Load settings",()->load.doClick(0));
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("F5"),"Check profile",()->refresh.doClick(0));
        load.setEnabled(false);refresh.setEnabled(false);
        message("Checking settings…",false);
    }
    private static String route(String value){
        switch(value){
            case "local":return "Local only";
            case "remote":return "Helpers only";
            case "auto":return "Balanced";
            case "java":return "On this computer";
            case "comfy":return "Local ComfyUI";
            default:return "Unrecorded";
        }
    }
    private static JsonObject recipe(JsonObject job){
        return job.has("recipe") && job.get("recipe").isJsonObject()?job.getAsJsonObject("recipe"):null;
    }
    static String description(JsonObject job){
        JsonObject s=recipe(job);
        if(s==null)return "No recorded settings are available for this job.";
        String mode=str(s,"mode",""),engine=str(s,"renderer","");
        boolean video=mode.endsWith("-to-video"),whole=mode.equals("video-to-video");
        StringBuilder out=new StringBuilder(mode.replace("-to-"," → ")).append("   ·   ")
                .append(engine.equals("comfy")?"ComfyUI":engine.equals("local")?"Local AI":"Java");
        if(bool(job,"private_source",false))out.append("   ·   Private source");
        String model=str(s,"model","");
        out.append("\nModel    ").append(model.equals("java")?"Built-in Java":model.equals("wan")?"Wan":model.isEmpty()?"Unrecorded":model);
        out.append("\nRoute    ").append(route(str(s,"route","")));
        String training=str(job,"training","none");
        out.append("\nTraining    ").append("subject".equals(training)?"Subject and composition":
                "color".equals(training)?"Color and tone":"None applied");
        if(s.has("subject_redraw"))out.append("   ·   Redraw ").append(num(s,"subject_redraw",40)).append('%');
        if(s.has("color_mix"))out.append("   ·   Mix ").append(num(s,"color_mix",100)).append('%');
        if(whole)out.append(bool(s,"ai_restyle",false)?"\n\nAI restyle":"\n\nFull-length color grade");
        else{
            out.append("\n\n").append(num(s,"width",0)).append(" × ").append(num(s,"height",0)).append(" px");
            if(s.has("seed"))out.append("   ·   Seed ").append(num(s,"seed",0));
            if(!engine.equals("java"))out.append("\n").append(num(s,"steps",0)).append(" steps   ·   Guidance ").append(s.get("cfg"));
        }
        if(s.has("strength") && s.get("strength").isJsonPrimitive() && s.getAsJsonPrimitive("strength").isNumber())
            out.append("   ·   Strength ").append(Math.round(100*s.get("strength").getAsDouble())).append('%');
        if(mode.equals("image-to-video"))out.append("\n").append(num(s,"frames",0)).append(" frames per segment   ·   ")
                .append(num(s,"fps",0)).append(" fps   ·   Segments ").append(num(s,"segments",1));
        if(video)out.append("\nReduce flicker    ").append(bool(s,"stabilize",true)?"On":"Off");
        if(job.has("profile_id") && !job.has("model_profile_id")){
            out.append("\n\nLoading changes the workflow, profile and settings above. It keeps your draft prompt, media, sound and effects. Nothing renders automatically.");
            if(!mode.equals("text-to-image"))out.append("\nCheck or choose a source ").append(whole?"video":"image").append(" before generating.");
        }
        return out.toString();
    }
    // Check the exact editable values before any Studio control changes.
    private static boolean valid(JsonObject job,JsonObject s){
        if(s==null || !str(job,"status","").equals("completed") || !str(job,"training","").matches("none|color|subject"))return false;
        String mode=str(s,"mode",""),engine=str(s,"renderer","");
        String original=str(job,"renderer","");
        if(!original.equals(engine) && !(original.equals("grade") && mode.equals("video-to-video") && engine.equals("java")))return false;
        if(!str(job,"mode","").equals(mode) || !StudioSpec.MODES.contains(mode) || !engine.matches("java|local|comfy")
                || str(s,"model","").isEmpty() || str(s,"route","").isEmpty())return false;
        if(mode.equals("video-to-video") && bool(s,"ai_restyle",false)==engine.equals("java"))return false;
        if(!mode.equals("video-to-video") && (!s.has("width") || !s.has("height") || !s.has("steps") ||
                !s.has("cfg") || num(s,"seed",-1)<0))return false;
        if(mode.equals("image-to-video") && (!s.has("frames") || !s.has("fps")))return false;
        if(mode.equals("image-to-image") || mode.equals("video-to-video") ||
                mode.equals("image-to-video") && engine.equals("local")){
            if(!s.has("strength"))return false;
        }
        if("subject".equals(str(job,"training",""))){
            if(!mode.equals("text-to-image") || num(s,"width",0)>1536 || num(s,"height",0)>1536)return false;
            if(engine.equals("local") && (num(s,"subject_redraw",0)<10 || num(s,"subject_redraw",0)>85))return false;
        }
        if("color".equals(str(job,"training","")) && (num(s,"color_mix",-1)<0 || num(s,"color_mix",-1)>100))return false;
        // Reuse the same pure form validator as profile saving. Never look up an input or create a job.
        JsonObject test=s.deepCopy();
        for(String name:new String[]{"route","model","subject_redraw","color_mix"})test.remove(name);
        test.addProperty("prompt","Mountain lake");
        if(!mode.equals("text-to-image"))test.addProperty("input_id","00000000000000000000000000000000");
        try{StudioSpec.validate(test);return true;}catch(Problem invalid){return false;}
    }
    static boolean matches(JsonObject job,JsonObject profile){
        JsonObject s=recipe(job);
        if(profile==null || !profile.has("settings") || !profile.get("settings").isJsonObject() ||
                job.has("model_profile_id") || !str(job,"profile_id","").matches("[a-f0-9]{32}") ||
                !str(job,"profile_id","").equals(str(profile,"id","")) ||
                !str(job,"training","").equals(str(profile,"training","")) || !valid(job,s))return false;
        for(String key:new String[]{"mode","renderer","model","route"})
            if(!str(s,key,"").equals(str(profile.getAsJsonObject("settings"),key,"")))return false;
        return true;
    }
    private void message(String text,boolean caution){
        notice.setForeground(caution?WARN:SOFT);notice.setText(text);notice.setCaretPosition(0);
    }
    void start(){
        if(!"completed".equals(str(job,"status","")) || recipe(job)==null){
            message("Settings are available for completed jobs in this session.",false);
        }else if(job.has("model_profile_id")){
            message("Review only. This refinement used a saved model without applying the rest of its profile.",false);
        }else if(!str(job,"profile_id","").matches("[a-f0-9]{32}")){
            message("Review only. This render ran without a saved profile.",false);
        }else if(!valid(job,recipe(job))){
            message("Review only. These recorded settings cannot be loaded into Studio.",true);
        }else checkProfile(false);
    }
    private void checkProfile(boolean apply){
        if(closed || pending || apply && !load.isEnabled())return;
        pending=true;load.setEnabled(false);refresh.setEnabled(false);
        message(apply?"Verifying the profile before loading…":"Checking the saved profile…",false);
        client.async(()->client.get("api/profiles").getAsJsonObject(),reply->{
            if(closed)return;
            pending=false;refresh.setEnabled(true);
            JsonObject found=null;
            if(reply.has("profiles") && reply.get("profiles").isJsonArray()){
                for(JsonElement row:reply.getAsJsonArray("profiles"))
                    if(row.isJsonObject() && matches(job,row.getAsJsonObject())){found=row.getAsJsonObject();break;}
            }
            if(found==null){
                reviewed=null;
                message("Review only. The profile was removed or does not match this job’s workflow, training, model and route.",true);return;
            }
            String block=guard.get();
            if(!block.isEmpty()){message(block,true);return;}
            if(apply && found.equals(reviewed)){
                close();commit.accept(found);return;
            }
            reviewed=found.deepCopy();load.setEnabled(true);
            String name=NativeClient.compact(str(found,"name","Saved profile"),54);
            message((apply?"Profile changed. Check it again before loading.\n":"")+"Load “"+name+"” with the settings above. The saved profile stays unchanged.",apply);
        },failure->{
            if(closed)return;
            pending=false;refresh.setEnabled(true);message("Profiles are unavailable. Refresh to check again.",true);
        });
    }
    void close(){
        closed=true;load.setEnabled(false);refresh.setEnabled(false);
        if(dialog!=null)dialog.dispose();
    }
    void show(Component owner){
        dialog=new JDialog(SwingUtilities.getWindowAncestor(owner),"Trinity  ·  Job settings",Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.addWindowListener(new WindowAdapter(){@Override public void windowClosing(WindowEvent e){close();}});
        dialog.setContentPane(root);
        Rectangle work=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        dialog.setSize(Math.min(work.width,610),Math.min(work.height,590));
        dialog.setLocationRelativeTo(owner);
        EventQueue.invokeLater(()->{if(!closed){dismiss.requestFocusInWindow();start();}});
        try{dialog.setVisible(true);}finally{close();}
    }
}
