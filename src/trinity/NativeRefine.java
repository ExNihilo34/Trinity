package trinity;

import com.google.gson.JsonObject;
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
    final JPanel root=new JPanel(new BorderLayout(0,17));
    final JTextArea prompt=text("Describe the refined image",4);
    final JSlider amount=new JSlider(1,85,25);
    final JLabel percentage=label("25%",22,MINT,true);
    final JComboBox<String> model=choice("AI renderer",new String[]{"Local AI","ComfyUI"});
    final JComboBox<String> size;
    final JComboBox<Sampling> sampling=choice("Sampling steps",Sampling.values());
    final JTextField seed=NativeOptions.entry("Optional seed","");
    private final JLabel message=note("");
    private final JButton apply=button("Refine image",true,this::submit);
    private JsonObject result;
    private JDialog dialog;

    NativeRefine(BufferedImage source,String original,boolean comfy){
        int w=source.getWidth(),h=source.getHeight();
        size=choice("Output size",sizes(w,h));
        model.setSelectedIndex(comfy?1:0);
        root.setBackground(BG);root.setBorder(inset(21,24));
        JLabel title=label("Refine image",24,FG,true);
        title.setIcon(glyph("spark",24,MINT));title.setIconTextGap(10);
        root.add(stack(5,title,note("Save a new picture and keep the original. You can refine the result again.")),BorderLayout.NORTH);
        prompt.setText(original);prompt.setCaretPosition(0);prompt.setBorder(null);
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
        slider.add(line(note("1%   Preserve"),note("Redraw   85%"),10),BorderLayout.SOUTH);

        JPanel options=panel(new GridLayout(1,4,10,0));
        options.add(field("AI renderer",model));options.add(field("Output size",size));
        sampling.setSelectedItem(Sampling.BALANCED);
        sampling.setToolTipText("Extra sampling steps take longer. Refinement controls the amount of change.");
        sampling.setFont(font(13,false));
        options.add(field("Steps",sampling));
        options.add(field("Seed (optional)",NativeOptions.box(seed)));
        seed.setToolTipText("Leave blank for a random seed, or enter a whole number from 0 to 2147483647.");
        size.setToolTipText("Sizes follow the source shape, rounded to multiples of eight pixels.");
        root.add(stack(17,inputs,slider,options),BorderLayout.CENTER);
        model.addActionListener(e->hint());hint();
        JButton cancel=button("Cancel",false,this::cancel);
        apply.setIcon(glyph("spark",16,SIDE));
        JPanel actions=panel(new BorderLayout(12,0));
        actions.add(cancel,BorderLayout.WEST);actions.add(apply,BorderLayout.EAST);
        JPanel bottom=panel(new BorderLayout(0,15));
        bottom.add(message,BorderLayout.NORTH);
        bottom.add(line(note("No web search or Oracle request"),actions,10));
        root.add(bottom,BorderLayout.SOUTH);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Cancel",this::cancel);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("control ENTER"),"Refine image",this::submit);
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
        amount.addChangeListener(e->percentage.setText(amount.getValue()+"%"));
        return amount;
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
    private void hint(){
        message.setForeground(SOFT);
        message.setText(model.getSelectedIndex()==1?"Uses the default checkpoint in ComfyUI on this computer.":
                "Uses your current model and the sharing settings in Computers.");
    }
    JsonObject request(){
        String description=StudioSpec.prompt(obj("prompt",prompt.getText()),"prompt");
        boolean comfy=model.getSelectedIndex()==1;
        JsonObject body=NativeStudio.job(1,comfy,description,(String)size.getSelectedItem(),seed.getText(),0,0,amount.getValue(),"");
        if(!comfy)body.addProperty("renderer","local");
        body.addProperty("steps",((Sampling)sampling.getSelectedItem()).steps);
        return body;
    }
    private void submit(){
        try{result=request();cancel();}
        catch(Problem p){message.setForeground(WARN);message.setText(p.getMessage());}
    }
    private void cancel(){dialog.dispose();}
    JsonObject show(Component owner){
        dialog=new JDialog(SwingUtilities.getWindowAncestor(owner),"Trinity  ·  Refine image",Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(root);dialog.getRootPane().setDefaultButton(apply);
        dialog.pack();dialog.setMinimumSize(dialog.getSize());dialog.setLocationRelativeTo(owner);
        EventQueue.invokeLater(prompt::requestFocusInWindow);
        dialog.setVisible(true);
        return result;
    }
}
