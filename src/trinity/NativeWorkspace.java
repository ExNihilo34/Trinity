package trinity;

import java.awt.*;
import java.awt.event.*;
import javax.swing.*;
import static trinity.NativeTheme.*;

/** Responsive layout and decoration shared by the four desktop workflows. */
final class NativeWorkspace {
    private NativeWorkspace(){}

    static String modelName(String detail){
        for(ModelLibrary.Entry item:ModelLibrary.ENTRIES)
            if(detail.equals(item.file) || detail.endsWith(" · "+item.file))
                return item.name+"  ·  On demand";
        return "Local AI  ·  Starts on demand";
    }

    static JPanel masthead(JButton models,JButton computers,JButton folder,JButton browser){
        JLabel name=label("T R I N I T Y",20,FG,true);
        name.setFont(mono(21));name.setIcon(new ImageIcon(mark(39)));name.setIconTextGap(11);
        JLabel version=label("v"+Trinity.VERSION,13,SOFT,false);
        version.setBorder(inset(0,7));
        models.setIcon(glyph("layers",18,MINT));
        computers.setIcon(glyph("computers",18,MINT));
        JPanel actions=panel(new FlowLayout(FlowLayout.RIGHT,5,0));
        for(JButton b:new JButton[]{models,computers,folder,browser}){
            b.putClientProperty("quiet",true);
            b.setBorder(inset(10,9));b.setFont(font(14,false));actions.add(b);
        }
        JPanel head=line(row(4,name,version),actions,7);
        head.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0,0,1,0,LINE),inset(6,0)));
        return head;
    }
    static JPanel previewHeader(JLabel title,JPanel actions,JButton history){
        history.getAccessibleContext().setAccessibleName("Recent jobs");
        JPanel header=new JPanel(new BorderLayout(3,0)){
            @Override public void doLayout(){
                boolean compact=getWidth()<380;
                String name=compact?"Recent":"Recent jobs";
                if(!name.equals(history.getText()))history.setText(name);
                int target=compact?14:17;
                if(title.getFont().getSize()!=target)title.setFont(font(target,true));
                super.doLayout();
            }
        };
        header.setOpaque(false);header.add(title);header.add(actions,BorderLayout.EAST);
        return header;
    }

    static JPanel columns(JPanel form,JPanel stage){
        JPanel p=new JPanel(null){
            @Override public void doLayout(){
                int w=getWidth(),h=getHeight(),gap=w<920?12:w<1500?19:25;
                int controls=Math.max(352,Math.min((int)Math.round(w*.34),w<1760?486:548));
                form.setBounds(0,0,controls,h);
                stage.setBounds(controls+gap,0,Math.max(1,w-controls-gap),h);
            }
        };
        p.setOpaque(false);p.add(form);p.add(stage);return p;
    }
    static JPanel focusPanel(JComponent input,JComponent view,int padding,int height){
        JPanel wrapper=surface(new BorderLayout(),PANEL,padding);
        wrapper.add(view);
        wrapper.setPreferredSize(new Dimension(1,height));
        input.addFocusListener(new FocusAdapter(){
            private void update(boolean focus){
                wrapper.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(focus?MINT:EDGE,1,true),inset(padding-1,padding-1)));
                wrapper.repaint();
            }
            @Override public void focusGained(FocusEvent e){update(true);}
            @Override public void focusLost(FocusEvent e){wrapper.setBorder(inset(padding,padding));wrapper.repaint();}
        });
        return wrapper;
    }
    static void searchToggle(JCheckBox control){
        control.setOpaque(false);control.setForeground(FG);control.setFont(font(14,true));
        control.setIconTextGap(9);control.setBorder(inset(2,0));
        control.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        control.setIcon(new Icon(){
            public int getIconWidth(){return 35;}
            public int getIconHeight(){return 21;}
            public void paintIcon(Component c,Graphics g,int x,int y){
                Graphics2D a=smooth(g);boolean on=control.isSelected();
                a.setColor(on?MINT:EDGE);a.fillRoundRect(x+1,y+2,32,17,17,17);
                a.setColor(on?BG:FG);a.fillOval(x+(on?18:3),y+4,13,13);
                if(c.hasFocus()){a.setColor(FG);a.drawRoundRect(x,y,34,20,20,20);}
                a.dispose();
            }
        });
    }
    static JPanel separator(){
        JPanel rule=new JPanel();rule.setBackground(LINE);rule.setPreferredSize(new Dimension(1,1));return rule;
    }

    /** The editing and export groups share a row only when every label fits at its preferred size. */
    static final class Results extends JPanel {
        private static final int GAP=7;
        private final JButton edit,animate,refine,project,play,high,save;
        private JButton[] left={},right={};
        Results(JButton edit,JButton animate,JButton refine,JButton project,JButton play,JButton high,JButton save){
            super(null);setOpaque(false);
            this.edit=edit;this.animate=animate;this.refine=refine;this.project=project;this.play=play;this.high=high;this.save=save;
            for(JButton b:new JButton[]{edit,animate,refine,project,play,high,save})add(b);
        }
        void setResult(boolean available,boolean movie){
            left=movie?new JButton[]{}:new JButton[]{edit,animate,refine};
            right=new JButton[]{movie?play:project,high,save};
            edit.setVisible(!movie);animate.setVisible(!movie);refine.setVisible(!movie);
            project.setVisible(!movie);play.setVisible(movie);setVisible(available);
        }
        private int width(JButton[] buttons){
            int width=0;
            for(JButton button:buttons)width+=(width==0?0:GAP)+button.getPreferredSize().width;
            return width;
        }
        private int place(int w,boolean apply){
            int height=35;
            for(Component c:getComponents())height=Math.max(height,c.getPreferredSize().height);
            int a=width(left),b=width(right);
            boolean twoRows=a!=0 && w<a+b+22;
            if(apply){
                if(twoRows){arrange(left,0,0,w,height);arrange(right,0,height+GAP,w,height);}
                else{arrange(left,0,0,a,height);arrange(right,w-b,0,b,height);}
            }
            return twoRows?height*2+GAP:height;
        }
        private void arrange(JButton[] row,int x,int y,int w,int h){
            int extra=Math.max(0,w-width(row));
            for(int i=0;i<row.length;i++){
                int add=extra/(row.length-i),size=row[i].getPreferredSize().width+add;
                row[i].setBounds(x,y,size,h);x+=size+GAP;extra-=add;
            }
        }
        @Override public Dimension getPreferredSize(){
            int w=getParent()==null?getWidth():getParent().getWidth();
            return new Dimension(1,place(w,false));
        }
        @Override public void doLayout(){
            String label=getWidth()<355?"High-res…":"High-res export…";
            if(!label.equals(high.getText()))high.setText(label);
            place(getWidth(),true);
        }
    }
}
