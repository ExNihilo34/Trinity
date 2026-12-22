package trinity;

import com.google.gson.JsonObject;
import java.awt.*;
import java.util.Locale;
import javax.swing.*;
import javax.swing.plaf.basic.BasicSliderUI;
import static trinity.NativeTheme.*;

/** A draft is isolated in this panel until Apply is pressed. */
final class NativeAdjustments {
    private static final String[] FILTERS={"None","Sharpen","Blur","Motion","Grain","Pixelate","Edges","Emboss","Posterize","Threshold"};
    private static final String[] CURVES={"Linear","Contrast","Fade","Lift","Darken"};

    static final class Settings {
        final int filter,amount,black,white,gamma,curve;
        Settings(){ this(0,50,0,255,100,0); }
        Settings(int filter,int amount,int black,int white,int gamma,int curve){
            if(filter<0 || filter>=FILTERS.length || amount<0 || amount>100 || black<0 || black>=white ||
                    white>255 || gamma<10 || gamma>500 || curve<0 || curve>=CURVES.length)
                throw new IllegalArgumentException("Check filter and level settings.");
            this.filter=filter;this.amount=amount;this.black=black;this.white=white;this.gamma=gamma;this.curve=curve;
        }
        boolean enabled(){return filter!=0 || black!=0 || white!=255 || gamma!=100 || curve!=0;}
        String summary(){
            if(!enabled())return "Mnemosyne adjustments…";
            if(filter!=0)return "Mnemosyne  ·  "+FILTERS[filter]+" "+amount+"%";
            return "Mnemosyne  ·  "+(curve==0?"Custom levels":CURVES[curve]);
        }
        void addTo(JsonObject job){
            if(!enabled() || !"java".equals(NativeClient.value(job,"renderer")))return;
            job.addProperty("filter",FILTERS[filter].toLowerCase(Locale.ROOT));
            job.addProperty("amount",amount);job.addProperty("black",black);
            job.addProperty("white",white);job.addProperty("gamma",gamma/100.0);
            job.addProperty("curve",CURVES[curve].toLowerCase(Locale.ROOT));
        }
    }

    private final JComboBox<String> filter=choice("Filter",FILTERS),curve=choice("Tone curve",CURVES);
    private final JSlider amount=new JSlider(0,100),black=new JSlider(0,254),
            white=new JSlider(1,255),gamma=new JSlider(10,500);
    private final JLabel hint=note(" ");
    private final JButton apply=button("Apply",true,this::apply);
    private final JPanel body=new JPanel(new BorderLayout(0,18));
    private Settings result;
    private JDialog dialog;

    NativeAdjustments(Settings original){
        result=original;
        body.setBackground(BG);body.setBorder(inset(20,24));
        JLabel heading=label("Mnemosyne adjustments",21,FG,true);
        heading.setIcon(glyph("sliders",22,MINT));heading.setIconTextGap(10);
        body.add(stack(6,heading,note("Applies to new Java renders until you reset or close Trinity.")),BorderLayout.NORTH);
        filter.setPreferredSize(new Dimension(239,38));
        curve.setPreferredSize(new Dimension(239,38));
        JPanel look=surface(new BorderLayout(0,10),SIDE,14);
        look.add(line(label("Filter",14,MINT,true),filter,12),BorderLayout.NORTH);
        look.add(slider("Amount",amount),BorderLayout.CENTER);
        JPanel levels=surface(new BorderLayout(),SIDE,14);
        levels.add(stack(9,label("Input levels",14,MINT,true),slider("Black point",black),
                slider("White point",white),slider("Gamma",gamma),line(label("Tone curve",14,MINT,true),curve,12)));
        body.add(stack(11,look,levels,hint),BorderLayout.CENTER);
        body.add(line(row(0,button("Reset",false,() -> load(new Settings()))),
                row(5,button("Cancel",false,this::cancel),apply),14),BorderLayout.SOUTH);
        filter.addActionListener(e -> validate());
        black.addChangeListener(e -> validate());white.addChangeListener(e -> validate());
        load(original);
    }
    private JPanel slider(String title,JSlider slider){
        slider.getAccessibleContext().setAccessibleName(title);
        slider.setOpaque(false);slider.setPreferredSize(new Dimension(215,28));
        slider.setUI(new BasicSliderUI(slider){
            @Override public void paintTrack(Graphics graphics){
                Graphics2D g=smooth(graphics);
                int y=trackRect.y+trackRect.height/2-2;
                g.setColor(EDGE);g.fillRoundRect(trackRect.x,y,trackRect.width,4,4,4);
                g.setColor(slider.isEnabled()?MINT:SOFT);
                g.fillRoundRect(trackRect.x,y,xPositionForValue(slider.getValue())-trackRect.x,4,4,4);
                g.dispose();
            }
            @Override public void paintThumb(Graphics graphics){
                Graphics2D g=smooth(graphics);
                g.setColor(slider.isEnabled()?MINT:SOFT);
                g.fillOval(thumbRect.x,thumbRect.y+(thumbRect.height-12)/2,thumbRect.width,12);
                if(slider.hasFocus()){
                    g.setColor(FG);g.drawOval(thumbRect.x-2,thumbRect.y+(thumbRect.height-16)/2,thumbRect.width+4,16);
                }
                g.dispose();
            }
        });
        JLabel number=label("",14,FG,true);number.setPreferredSize(new Dimension(48,24));
        number.setHorizontalAlignment(SwingConstants.RIGHT);
        Runnable update=() -> number.setText(slider==gamma?String.format(Locale.ROOT,"%.2f",slider.getValue()/100.0):
                slider.getValue()+(slider==amount?"%":""));
        slider.addChangeListener(e -> update.run());update.run();
        slider.addPropertyChangeListener("enabled",e -> number.setForeground(slider.isEnabled()?FG:SOFT));
        return line(note(title),row(4,slider,number),12);
    }
    private void validate(){
        boolean valid=black.getValue()<white.getValue();
        amount.setEnabled(filter.getSelectedIndex()!=0);
        apply.setEnabled(valid);hint.setForeground(valid?SOFT:WARN);
        hint.setText(valid?"Use the arrow keys to fine-tune a slider.":"Set the black point lower than the white point.");
    }
    private void load(Settings settings){
        filter.setSelectedIndex(settings.filter);amount.setValue(settings.amount);
        black.setValue(settings.black);white.setValue(settings.white);
        gamma.setValue(settings.gamma);curve.setSelectedIndex(settings.curve);validate();
    }
    private void apply(){
        result=new Settings(filter.getSelectedIndex(),amount.getValue(),black.getValue(),white.getValue(),
                gamma.getValue(),curve.getSelectedIndex());
        cancel();
    }
    private void cancel(){ dialog.dispose(); }
    Settings show(Component parent){
        dialog=new JDialog(SwingUtilities.getWindowAncestor(parent),"Mnemosyne adjustments",Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(body);dialog.getRootPane().setDefaultButton(apply);
        key(body,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Cancel",this::cancel);
        dialog.pack();dialog.setMinimumSize(dialog.getSize());dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);return result;
    }
}
