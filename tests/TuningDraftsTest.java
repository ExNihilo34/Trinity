package trinity;

import java.awt.Component;
import java.awt.Container;
import javax.swing.*;

public final class TuningDraftsTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static JComponent find(Container p,String name){
        for(Component item:p.getComponents()){
            if((item instanceof JComboBox || item instanceof JTextField || item instanceof JButton) &&
                    name.equals(item.getAccessibleContext().getAccessibleName()))return (JComponent)item;
            if(item instanceof Container){
                JComponent c=find((Container)item,name);
                if(c!=null)return c;
            }
        }
        return null;
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(()->{
            NativeClient client=new NativeClient("http://127.0.0.1:12345/");
            client.close();
            NativeStudio studio=new NativeStudio(client);
            JPanel p=studio.root;
            JComboBox<?> engine=(JComboBox<?>)find(p,"Renderer");
            JComboBox<?> steps=(JComboBox<?>)find(p,"Steps");
            JTextField guidance=(JTextField)find(p,"Guidance");
            check(steps.getSelectedItem().equals(16));
            steps.setSelectedItem(33);guidance.setText("0");
            engine.setSelectedIndex(1);
            check(steps.getSelectedItem().equals(20)&&guidance.getText().equals("7"));
            steps.setSelectedItem(25);guidance.setText("4.75");
            ((JButton)find(p,"Image to video")).doClick(0);
            check(guidance.getText().equals("5"));
            engine.setSelectedIndex(2);
            check(steps.getSelectedItem().equals(12));
            ((JButton)find(p,"Text to image")).doClick(0);
            check(steps.getSelectedItem().equals(33)&&guidance.getText().equals("0"));
            engine.setSelectedIndex(1);
            check(steps.getSelectedItem().equals(25)&&guidance.getText().equals("4.75"));
            guidance.setText("NaN");engine.setSelectedIndex(0);engine.setSelectedIndex(1);
            check(guidance.getText().equals("7"));
            studio.close();
            NativeOptions options=new NativeOptions();
            TuningDrafts prefs=new TuningDrafts();
            prefs.load(options,1,1);check(options.amount()==55);
            prefs.load(options,3,2);check(options.amount()==35);
            options.strength.setSelectedItem("65%");prefs.save(options);
            prefs.load(options,3,0);check(options.amount()==80);
            prefs.load(options,3,1);check(options.amount()==40);
            prefs.load(options,3,2);check(options.amount()==65);
        });
        System.out.println("Steps, guidance, restyle strength and invalid-field isolation passed.");
    }
}
