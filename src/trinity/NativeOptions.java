package trinity;

import com.google.gson.JsonObject;
import java.awt.*;
import java.nio.file.*;
import java.util.Locale;
import javax.swing.*;
import static trinity.NativeTheme.*;
import static trinity.NativeClient.*;
import static trinity.NativeStudio.*;

/** Workflow-specific settings. Hidden controls never leak into a different job type. */
final class NativeOptions {
    final JComboBox<String> treatment=choice("Video treatment",new String[]{"Full-length color grade","AI restyle a short shot  ·  Wan","SD 1.5  ·  Restyle 2–24 frames"});
    final JComboBox<String> grade=choice("Color grade",new String[]{"Matrix blue","Noir","Amber","Cinema","Vivid","Natural"});
    final JComboBox<String> sound=choice("Sound",new String[]{"Automatic","Local score","Silent","Custom song"});
    final JComboBox<Integer> segments=choice("Segments",range(1,12,1));
    final JComboBox<Integer> steps=choice("Steps",range(1,80,1));
    final JComboBox<String> strength=choice("Strength",new String[]{"10%","20%","25%","30%","35%","40%","45%","50%","55%","60%","65%","70%","75%","80%","85%","90%","100%"});
    final JTextField cfg=entry("Guidance","7"),negative=entry("Negative prompt","");
    final JButton stable=button("Reduce flicker",false,this::stabilize);
    final JLabel audioLabel=note("MP3, WAV or M4A"),duration=note(" ");
    final JButton audioPick=button("Choose song",false,this::audio);
    final JButton removeSong=button("",false,()->{setTrack(null);audioPick.requestFocusInWindow();});
    final JPanel audio=line(audioLabel,row(3,audioPick,removeSong),8);
    final JPanel movie=column(8,pair(field("Sound",sound),field("Flicker",stable)),audio);
    final JPanel videoMethod=field("Treatment",treatment),grades=field("Color grade",grade);
    final JPanel effect=field("Strength",strength);
    final JPanel tuning=pair(field("Steps",steps),field("Guidance",box(cfg)));
    final JPanel presets=Sampling.controls(steps);
    final JPanel exclude=field("Negative prompt (optional)",box(negative));
    Path track;
    private final Path[] tracks=new Path[4];
    private final String[] sounds=new String[4];
    int mode;
    NativeOptions(){
        steps.setSelectedItem(20);
        cfg.setToolTipText("How closely the model follows your prompt, from 0 to 30.");
        negative.setToolTipText("List things to avoid in the result.");
        steps.setToolTipText("More sampling steps increase rendering time.");
        segments.setToolTipText("Join segments to make a longer animation.");
        strength.setToolTipText("Higher values make a stronger change to the source.");
        sound.setToolTipText("Choose a soundtrack or keep the result silent.");
        stable.setSelected(true);
        stable.setIcon(glyph("check",15,MINT));
        stable.setBorder(inset(8,7));stable.setFont(font(13,true));
        stable.setToolTipText("Reduce abrupt changes in brightness between frames.");
        audioPick.setBorder(inset(8,10));audioPick.setIcon(glyph("plus",15,MINT));
        removeSong.setBorder(inset(7,7));removeSong.setIcon(glyph("close",15,MINT));
        removeSong.getAccessibleContext().setAccessibleName("Remove song");
        removeSong.setToolTipText("Remove this soundtrack from the workflow and keep the file.");
        removeSong.setVisible(false);
        sound.addActionListener(e -> audio.setVisible(custom()));
    }
    static Integer[] range(int start,int end,int increment){
        Integer[] options=new Integer[(end-start)/increment+1];
        for(int i=0;i<options.length;i++)options[i]=start+i*increment;
        return options;
    }
    static JTextField entry(String title,String text){
        JTextField f=new JTextField(text);f.setOpaque(false);
        f.setForeground(FG);f.setCaretColor(MINT);f.setFont(font(14,false));f.setBorder(null);
        f.getAccessibleContext().setAccessibleName(title);
        return f;
    }
    static JPanel box(JTextField entry){
        JPanel box=NativeWorkspace.focusPanel(entry,entry,9,36);
        box.setPreferredSize(new Dimension(96,36));return box;
    }
    private void stabilize(){
        boolean on=!stable.isSelected();stable.setSelected(on);
        stable.setText(on?"Reduce flicker":"Off");
        stable.setIcon(on?glyph("check",15,MINT):null);
        stable.getAccessibleContext().setAccessibleName("Reduce flicker "+(on?"on":"off"));
    }
    private void audio(){
        FileDialog chooser=new FileDialog((Frame)SwingUtilities.getWindowAncestor(audio),"Choose a local soundtrack",FileDialog.LOAD);
        chooser.setVisible(true);chooser.dispose();
        if(chooser.getFile()==null)return;
        Path p=Paths.get(chooser.getDirectory(),chooser.getFile());
        try{setTrack(p);}
        catch(Problem error){JOptionPane.showMessageDialog(audio,error.getMessage());return;}
    }
    void setTrack(Path file){
        if(file!=null)audioType(file);
        track=file;
        audioLabel.setText(file==null?"MP3, WAV or M4A":file.getFileName().toString());
        audioLabel.setToolTipText(file==null?null:"Soundtrack · "+audioLabel.getText());
        removeSong.setVisible(file!=null);
        audio.revalidate();audio.repaint();
    }
    void clearTracks(){
        java.util.Arrays.fill(tracks,null);
        setTrack(null);
    }
    boolean custom(){return mode>=2 && "Custom song".equals(sound.getSelectedItem());}
    boolean ai(){return mode==3 && treatment.getSelectedIndex()>0;}
    boolean local(){return mode==3 && treatment.getSelectedIndex()==2;}
    boolean grading(){return mode==3 && !ai();}
    void mode(int selected){
        if(mode>=2){
            tracks[mode]=track;
            sounds[mode]=(String)sound.getSelectedItem();
        }
        mode=selected;
        treatment.setSelectedIndex(0);videoMethod.setVisible(mode==3);
        movie.setVisible(mode>=2);effect.setVisible(mode==1 || mode==3);
        sound.setSelectedIndex(0);sound.removeItem("Original");
        if(mode==3)sound.insertItemAt("Original",2);
        if(sounds[mode]!=null)sound.setSelectedItem(sounds[mode]);
        setTrack(tracks[mode]);
        strength.setSelectedItem(mode==3?"80%":"50%");
        duration.setVisible(mode==2);
    }
    void change(boolean comfy){
        grades.setVisible(grading());exclude.setVisible(mode!=3);
        tuning.setVisible(mode!=3 && comfy);
        presets.setVisible(mode<2 && comfy);
        if(ai() && amount()>85)strength.setSelectedItem("40%");
    }
    int amount(){return Integer.parseInt(((String)strength.getSelectedItem()).replace("%",""));}
    static double guidance(String input){
        double value;
        try{value=Double.parseDouble(input.trim());}
        catch(NumberFormatException e){value=-1;}
        if(!Double.isFinite(value)||value<0||value>30)throw new Problem(400,"Choose guidance from 0 to 30.");
        return value;
    }
    void duration(int frames,int fps){
        int count=1+((Integer)segments.getSelectedItem())*(frames-1);
        duration.setText(String.format(Locale.ROOT,"%d frames   ·   %.2f seconds",count,count/(double)fps));
        duration.setForeground(count>fps*600?WARN:SOFT);
    }
    void apply(JsonObject spec,boolean comfy){
        if(mode<3){
            String text=negative.getText().trim();
            if(text.length()>2000 || confidential(text))throw new Problem(400,"Keep the negative prompt under 2,000 characters and omit credentials.");
            if(!text.isEmpty())spec.addProperty("negative_prompt",text);
            if(comfy){
                spec.addProperty("steps",(Integer)steps.getSelectedItem());spec.addProperty("cfg",guidance(cfg.getText()));
            }
        }
        if(mode==2){
            int count=(Integer)segments.getSelectedItem(),frames=spec.get("frames").getAsInt(),fps=spec.get("fps").getAsInt();
            if(1+count*(frames-1)>600*fps)throw new Problem(400,"Reduce the segment count or increase FPS to stay within 10 minutes.");
            boolean wan="comfy".equals(spec.get("renderer").getAsString());
            if(!StudioSpec.motionFits(wan,spec.get("width").getAsInt(),spec.get("height").getAsInt(),frames))
                throw new Problem(400,StudioSpec.motionLimit(wan));
            spec.addProperty("segments",count);
        }
        if(mode==3 && ai()){
            if(amount()>85)throw new Problem(400,"AI restyle accepts strength up to 85%.");
            spec.addProperty("ai_restyle",true);
        }
        if(mode>=2){
            if(custom() && track==null)throw new Problem(400,"Choose a soundtrack first.");
            String selection=(String)sound.getSelectedItem();
            spec.addProperty("sound","Silent".equals(selection)?"silent":"Original".equals(selection)?"original":
                    "Local score".equals(selection)?"score":"auto");
            spec.addProperty("stabilize",stable.isSelected());
        }
    }
}
