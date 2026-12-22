package trinity;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import static trinity.NativeTheme.*;

/** Split view of two unmodified results. Changing selection never re-renders either file. */
final class NativeCompare {
    final JPanel root=panel(new BorderLayout(0,14));
    final Divider canvas;
    private final JButton previous=button("View earlier image",false,()->finish(true));
    private final JButton current=button("Keep viewing result",true,()->finish(false));
    private boolean goBack;
    private JDialog window;

    NativeCompare(BufferedImage original,BufferedImage result) {
        root.setOpaque(true);
        root.setBackground(BG);
        root.setBorder(inset(18,20));
        canvas=new Divider(original,result);
        JLabel caption=note("Drag the line or use the arrow keys. Both files stay saved.");
        root.add(stack(4,label("Compare images",22,FG,true),caption),BorderLayout.NORTH);
        root.add(canvas,BorderLayout.CENTER);
        root.add(line(row(0,button("Center",false,()->canvas.moveDivider(50))),row(5,previous,current),8),BorderLayout.SOUTH);
        key(root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Return",()->finish(false));
    }
    private void finish(boolean earlier) {
        goBack=earlier;
        if(window!=null)window.dispose();
    }
    boolean show(Component parent){
        window=new JDialog(SwingUtilities.getWindowAncestor(parent),"Trinity  ·  Compare",Dialog.ModalityType.APPLICATION_MODAL);
        window.setContentPane(root);
        window.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        Rectangle area=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        window.setMinimumSize(new Dimension(560,395));
        window.setSize(Math.min(area.width-32,1120),Math.min(area.height-40,800));
        window.setLocationRelativeTo(parent);
        EventQueue.invokeLater(canvas::requestFocusInWindow);
        window.setVisible(true);
        return goBack;
    }
    static final class Divider extends JPanel {
        private final BufferedImage original,result;
        private int percent=50;
        Divider(BufferedImage original,BufferedImage result){
            this.original=original;this.result=result;
            setOpaque(true);setBackground(SIDE);setFocusable(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR));
            getAccessibleContext().setAccessibleName("Before and after divider");
            MouseAdapter mouse=new MouseAdapter(){
                private void adjust(MouseEvent e){
                    if(getWidth()>0)moveDivider((int)Math.round(e.getX()*100.0/getWidth()));
                }
                @Override public void mousePressed(MouseEvent e){requestFocusInWindow();adjust(e);}
                @Override public void mouseDragged(MouseEvent e){adjust(e);}
                @Override public void mouseClicked(MouseEvent e){if(e.getClickCount()==2)moveDivider(50);}
            };
            addMouseListener(mouse);addMouseMotionListener(mouse);
            key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke("LEFT"),"Less original",()->moveDivider(percent-2));
            key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke("RIGHT"),"More original",()->moveDivider(percent+2));
            key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke("HOME"),"Result only",()->moveDivider(0));
            key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke("END"),"Original only",()->moveDivider(100));
            moveDivider(50);
        }
        void moveDivider(int amount) {
            percent=Math.max(0,Math.min(100,amount));
            getAccessibleContext().setAccessibleDescription(percent+"% earlier image. Use the arrow keys to move the divider.");
            repaint();
        }
        private void paintHalf(Graphics2D g,BufferedImage image,int left,int right){
            if(right<=left)return;
            Graphics2D part=(Graphics2D)g.create();
            try{
                part.clipRect(left,0,right-left,getHeight());
                double scale=Math.min(getWidth()/(double)image.getWidth(),getHeight()/(double)image.getHeight());
                int w=(int)Math.round(scale*image.getWidth()),h=(int)Math.round(scale*image.getHeight());
                part.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                part.drawImage(image,(getWidth()-w)/2,(getHeight()-h)/2,w,h,null);
            }finally{part.dispose();}
        }
        private void badge(Graphics2D g,boolean before,int room){
            BufferedImage image=before?original:result;
            g.setFont(font(13,true));
            String text=(before?"Earlier":"Result")+"   "+image.getWidth()+" × "+image.getHeight();
            int width=g.getFontMetrics().stringWidth(text)+24;
            if(width+24>room)return;
            int x=before?12:getWidth()-width-12;
            g.setColor(new Color(4,13,26,222));g.fillRoundRect(x,12,width,32,13,13);
            g.setColor(FG);g.drawString(text,x+12,33);
        }
        @Override protected void paintComponent(Graphics graphics){
            super.paintComponent(graphics);
            Graphics2D g=smooth(graphics);
            try{
                int w=getWidth(),h=getHeight(),cut=(int)Math.round(w*percent/100.0);
                paintHalf(g,original,0,cut);paintHalf(g,result,cut,w);
                badge(g,true,cut);badge(g,false,w-cut);
                if(cut<=0 || cut>=w)return;
                g.setColor(new Color(0,0,0,100));g.fillRect(cut-2,0,5,h);
                g.setColor(MINT);g.fillRect(cut-1,0,2,h);
                int y=h/2;
                g.setColor(SIDE);g.fillOval(cut-17,y-17,34,34);
                g.setStroke(new BasicStroke(2f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
                g.setColor(hasFocus()?FG:MINT);g.drawOval(cut-17,y-17,34,34);
                for(int side:new int[]{-1,1}){
                    int x=cut+8*side;
                    g.drawLine(x,y,x-4*side,y-4);g.drawLine(x,y,x-4*side,y+4);
                }
            }finally{g.dispose();}
        }
    }
}
