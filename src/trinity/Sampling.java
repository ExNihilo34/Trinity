package trinity;

import java.awt.GridLayout;
import javax.swing.*;
import static trinity.NativeTheme.*;

/** A preset changes only the number of diffusion steps. Other creative choices remain untouched. */
enum Sampling {
    QUICK("Quick",10,"Explore a composition before committing to a longer render."),
    BALANCED("Balanced",20,"Start here for a finished image or a second pass."),
    DETAIL("Detail",32,"More sampling time. Fine detail depends on the model and the subject.");

    final String label;
    final int steps;
    final String help;
    Sampling(String label,int steps,String help) {this.label=label;this.steps=steps;this.help=help;}
    public String toString(){return label+" · "+steps;}

    static JPanel controls(JComboBox<Integer> target){
        JPanel panel=panel(new GridLayout(1,values().length,5,0));
        for(Sampling preset:values()){
            JButton select=button(preset.toString(),false,()->target.setSelectedItem(preset.steps));
            select.setFont(font(12,true));
            select.setBorder(inset(8,2));
            select.setToolTipText(preset.steps+" sampling steps. "+preset.help);
            select.getAccessibleContext().setAccessibleName(preset.label+", "+preset.steps+" steps");
            Runnable sync=()->select.setSelected(Integer.valueOf(preset.steps).equals(target.getSelectedItem()));
            target.addActionListener(e->sync.run());
            sync.run();
            panel.add(select);
        }
        return panel;
    }
}
