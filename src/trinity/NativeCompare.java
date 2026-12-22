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
        this(original,result,false);
    }
    NativeCompare(BufferedImage original,BufferedImage result,boolean previews) {
        root.setOpaque(true);
        root.setBackground(BG);
        root.setBorder(inset(18,20));
        canvas=new Divider(original,result,previews);
        JPanel scales=panel(new GridLayout(1,4,5,0));
        for(int level:new int[]{0,1,2,4}){
            String name=level==0?"Fit":level*100+"%";
            JButton option=button(name,false,()->{
                canvas.zoom(level);
                canvas.requestFocusInWindow();
            });
            option.setFont(font(13,true));option.setBorder(inset(7,9));
            option.setToolTipText((level==0?"Fit both pictures":name+(previews?" of preview size":" of image size"))+
                    "  ·  "+level);
            option.setSelected(level==0);
            canvas.addPropertyChangeListener("zoom",e->option.setSelected(canvas.zoom==level));
            scales.add(option);
        }
        JLabel caption=note("Drag the divider  ·  Shift + drag or Shift + arrows to pan  ·  0 to fit");
        JPanel heading=line(label(previews?"Compare previews":"Compare images",20,FG,true),scales,10);
        if(previews){previous.setVisible(false);current.setText("Back to library");}
        root.add(previews?stack(5,heading,caption,note("Zoom uses Library previews, which may be smaller than the files.")):
                stack(5,heading,caption),BorderLayout.NORTH);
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
        private final boolean previews;
        private int percent=50,zoom;
        // The same normalized point is inspected on both images. Each side
        // independently stops at its edges when their aspect ratios differ.
        private double focusX=.5,focusY=.5;
        Divider(BufferedImage original,BufferedImage result){
            this(original,result,false);
        }
        Divider(BufferedImage original,BufferedImage result,boolean previews){
            this.previews=previews;
            this.original=original;this.result=result;
            setOpaque(true);setBackground(SIDE);setFocusable(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR));
            getAccessibleContext().setAccessibleName(previews?"Preview A and B divider":"Before and after divider");
            setToolTipText("Wheel to zoom  ·  0 / 1 / 2 / 4 set scale  ·  Shift-drag to pan  ·  Double-click to center the divider");
            MouseAdapter mouse=new MouseAdapter(){
                Point anchor;
                private void adjust(MouseEvent e){
                    if(getWidth()>0)moveDivider((int)Math.round(e.getX()*100.0/getWidth()));
                }
                @Override public void mousePressed(MouseEvent e){
                    requestFocusInWindow();
                    if(e.isShiftDown() || SwingUtilities.isMiddleMouseButton(e)){
                        anchor=e.getPoint();setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
                    }else adjust(e);
                }
                @Override public void mouseDragged(MouseEvent e){
                    if(anchor==null)adjust(e);
                    else{
                        pan(anchor.x-e.getX(),anchor.y-e.getY());
                        anchor=e.getPoint();
                    }
                }
                @Override public void mouseReleased(MouseEvent e){
                    anchor=null;setCursor(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR));
                }
                @Override public void mouseClicked(MouseEvent e){
                    if(e.getClickCount()==2 && !e.isShiftDown())moveDivider(50);
                }
                @Override public void mouseWheelMoved(MouseWheelEvent e){
                    if(e.getPreciseWheelRotation()!=0){
                        requestFocusInWindow();
                        step(e.getPreciseWheelRotation()<0,e.getX(),e.getY());
                    }
                }
            };
            addMouseListener(mouse);addMouseMotionListener(mouse);addMouseWheelListener(mouse);
            key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke("LEFT"),"Less original",()->moveDivider(percent-2));
            key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke("RIGHT"),"More original",()->moveDivider(percent+2));
            key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke("HOME"),"Result only",()->moveDivider(0));
            key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke("END"),"Original only",()->moveDivider(100));
            for(int level:new int[]{0,1,2,4}){
                key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke(KeyEvent.VK_0+level,0),"Zoom "+level,()->zoom(level));
                key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke(KeyEvent.VK_NUMPAD0+level,0),"Zoom "+level,()->zoom(level));
            }
            for(String k:new String[]{"EQUALS","shift EQUALS","ADD"})
                key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke(k),"Zoom in",()->step(true,getWidth()/2,getHeight()/2));
            for(String k:new String[]{"MINUS","SUBTRACT"})
                key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke(k),"Zoom out",()->step(false,getWidth()/2,getHeight()/2));
            key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke("shift LEFT"),"Pan left",()->pan(-48,0));
            key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke("shift RIGHT"),"Pan right",()->pan(48,0));
            key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke("shift UP"),"Pan up",()->pan(0,-48));
            key(this,WHEN_FOCUSED,KeyStroke.getKeyStroke("shift DOWN"),"Pan down",()->pan(0,48));
            moveDivider(50);
        }
        private static double bounded(double position,int span,int viewport){
            if(span<=viewport)return .5;
            double margin=viewport/(2.0*span);
            return Math.max(margin,Math.min(1-margin,position));
        }
        private void pan(int dx,int dy){
            if(zoom==0)return;
            int width=zoom*Math.max(original.getWidth(),result.getWidth());
            int height=zoom*Math.max(original.getHeight(),result.getHeight());
            focusX=bounded(focusX+dx/(double)width,width,getWidth());
            focusY=bounded(focusY+dy/(double)height,height,getHeight());
            repaint();
        }
        private void zoom(int next){
            int old=zoom;
            zoom=next;
            if(zoom==0)focusX=focusY=.5;
            else pan(0,0);
            firePropertyChange("zoom",old,zoom);
            moveDivider(percent);
        }
        private void step(boolean in,int x,int y){
            BufferedImage image=x<getWidth()*percent/100.0?original:result;
            Rectangle area=boundsFor(image);
            double scale=area.width/(double)image.getWidth();
            int next=in?(scale<1?1:scale<2?2:4):(scale>4?4:scale>2?2:scale>1?1:0);
            if(in && scale>=4 || !in && next==0 && fit(image)>=scale)return;
            if(next>0 && area.contains(x,y)){
                focusX=(x-area.x)/(double)area.width+(getWidth()*.5-x)/(image.getWidth()*next);
                focusY=(y-area.y)/(double)area.height+(getHeight()*.5-y)/(image.getHeight()*next);
            }
            zoom(next);
        }
        private double fit(BufferedImage image){
            return Math.min(getWidth()/(double)image.getWidth(),getHeight()/(double)image.getHeight());
        }
        private static int origin(int span,int viewport,double focus){
            return (int)Math.round(viewport*.5-span*bounded(focus,span,viewport));
        }
        private Rectangle boundsFor(BufferedImage image){
            double scale=zoom==0?fit(image):zoom;
            int w=Math.max(1,(int)Math.round(scale*image.getWidth()));
            int h=Math.max(1,(int)Math.round(scale*image.getHeight()));
            return new Rectangle(origin(w,getWidth(),focusX),origin(h,getHeight(),focusY),w,h);
        }
        void moveDivider(int amount) {
            percent=Math.max(0,Math.min(100,amount));
            getAccessibleContext().setAccessibleDescription(percent+(previews?"% pinned preview.":"% earlier image.")+
                    (zoom==0?" Fit.":" Zoom "+zoom*100+"%.")+
                    " Arrows move the divider. Shift and arrows pan. Press 0 to fit or 1, 2, 4 to zoom.");
            repaint();
        }
        private void paintHalf(Graphics2D g,BufferedImage image,int left,int right){
            if(right<=left)return;
            Graphics2D part=(Graphics2D)g.create();
            try{
                part.clipRect(left,0,right-left,getHeight());
                Rectangle area=boundsFor(image);
                if(zoom==0){
                    part.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    part.drawImage(image,area.x,area.y,area.width,area.height,null);
                }else{
                    // Paint only the visible source rectangle. Never allocate a magnified bitmap.
                    Rectangle visible=area.intersection(new Rectangle(left,0,right-left,getHeight()));
                    if(visible.isEmpty())return;
                    int x=(visible.x-area.x)/zoom,y=(visible.y-area.y)/zoom;
                    int endX=(visible.x-area.x+visible.width+zoom-1)/zoom;
                    int endY=(visible.y-area.y+visible.height+zoom-1)/zoom;
                    part.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                    part.drawImage(image,area.x+x*zoom,area.y+y*zoom,area.x+endX*zoom,area.y+endY*zoom,
                            x,y,endX,endY,null);
                }
            }finally{part.dispose();}
        }
        private void badge(Graphics2D g,boolean before,int room){
            BufferedImage image=before?original:result;
            g.setFont(font(13,true));
            String text=(before?"Earlier":"Result")+"   "+image.getWidth()+" × "+image.getHeight();
            if(previews)text=before?"A   Pinned":"B   Selected";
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
