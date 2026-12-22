package trinity;

import java.awt.*;
import java.awt.event.KeyEvent;
import javax.swing.*;
import javax.swing.text.*;
import static trinity.NativeTheme.*;

/** Offline reference. The guide has no connection to a profile, renderer, or gateway. */
final class NativeTrainingHelp {
    private static final String[] TOPICS={"Basics","Colors","Subject","Reuse","Privacy"};
    // A title followed by pairs of short headings and paragraphs. Emphasis names a Studio control.
    private static final String[][] PAGES={
        {
            "What should Trinity remember?",
            "Just my settings",
            "Set up your picture or video in Studio. Open *Profiles*, enter a name and leave the image list empty. Keep *Color and tone* selected if shown. Choose *Save profile*. This stores your model choice and settings without training.",
            "A color palette",
            "For a still picture, choose *Color and tone* and add 1–12 examples. Try a few sunsets to bring warm highlights and deep blue shadows into other pictures.",
            "A particular subject",
            "Choose *Text to image* with Java or Local AI. In Profiles, use *Subject and composition* with 2–12 similar pictures. Start with a familiar object photographed from the same angle.",
            "After saving",
            "Select the profile and choose *Use profile*. Check the settings and prompt in Studio before you generate. Saving a profile leaves the underlying AI model unchanged."
        },{
            "Learn colors and tone",
            "1   Start with a still picture",
            "Choose *Text to image* or *Image to image*. Open *Profiles*, give the look a name and pick *Color and tone*. This learns light, dark and color patterns. A blue boat can lend its colors to a scene without teaching Trinity to draw a boat.",
            "2   Build a small collection",
            "Add 1–12 PNG or JPEG pictures with *Choose images* or *Add from Recent jobs*. You can mix both. Hold Ctrl or Shift to select several pictures. Keep each image within 25 megapixels and 32 MiB.",
            "3   Save and try it",
            "Choose *Train and save* and confirm. Select the saved name, then *Use profile*. In Studio choose *Preview colors* and drag the divider over the built-in sample.",
            "4   Adjust the mix",
            "At 0% you keep the original colors. At 100% the full trained effect applies. Choose *Use mix* to set the Studio slider for your next picture."
        },{
            "Learn a subject and its framing",
            "1   Choose how to draw",
            "Start in *Text to image*. Trinity builds a guide picture from your examples. Java shows the guide itself and ignores the prompt. Local AI redraws the guide using your prompt. For Local AI, set *Computers* to *Local only* first.",
            "2   Pick 2–12 similar examples",
            "Open *Profiles*, enter a name and select *Subject and composition*. Add PNG or JPEG pictures with similar poses, lighting and backgrounds. Select one and choose *Make first* to set the guide’s proportions.",
            "3   Check the guide",
            "Confirm *Train and save*, then choose *Use profile*. Keep each side at or below 1,536 pixels. If the crop warning appears, *Match framing* adjusts the dimensions while keeping the longer side.",
            "4   Try a variation",
            "Choose *Preview subject*. A seed is a number that selects a variation. Choose *Use seed* to keep that composition at the same size. In Local AI, lower *AI redraw* to keep more of the guide. Raise it to give the prompt more influence. Details may differ from your examples."
        },{
            "Reuse a profile or save a variation",
            "Return to a saved setup",
            "Open *Profiles*, filter by name and choose *Use profile*. Trinity loads the workflow and settings. Check your draft prompt and source picture separately. Switching workflow or renderer detaches the profile. Reselect it to use the training again.",
            "Keep an independent copy",
            "First use the trained profile and adjust the Studio settings. Reopen *Profiles*, select that same name and leave the example list empty. Enter a new name and choose *Save trained variation*. Review the copy before confirming.",
            "Choose what stays",
            "*Update saved settings* changes the active profile and retains its training. *Save as new* with no examples saves settings alone. To learn from new pictures, add them and choose *Train and save as new*.",
            "If a control is unavailable",
            "Select the active profile, clear any new examples and try again. If settings changed elsewhere, choose *Refresh*, then *Use profile* and review your edits."
        },{
            "Keep training private",
            "On this computer",
            "Training happens here. Each computer keeps its own profiles, even when you connect helpers for rendering. Use only pictures you have permission to train with.",
            "What the profile can retain",
            "A learned subject guide can reproduce recognizable details. Treat the profile as private. A trained variation holds its own copy. Deleting the original leaves that copy in place.",
            "Before generating",
            "Choose *Local only* in Computers before setting up a private Local AI profile. Shared rendering can send prompts and source pictures to helpers. Subject profiles require local processing. For private prompts, turn off *Search web before generating*.",
            "Before confirming",
            "Check the numbered list. *Remove selected* and *Clear all* change your draft only. Recent pictures become training copies when you confirm training. Opening this guide never reads your images or sends a request."
        }
    };
    private static final int WINDOW=JComponent.WHEN_IN_FOCUSED_WINDOW;
    final JPanel root=panel(new BorderLayout(0,12));
    final JButton[] topics=new JButton[TOPICS.length];
    final JButton previous=button("Previous",false,()->move(-1));
    final JButton next=button("Next",false,()->move(1));
    final JButton back=button("Back to profiles",true,this::close);
    final JTextPane page=new JTextPane(){
        @Override public boolean getScrollableTracksViewportWidth(){return true;}
    };
    final JScrollPane scroll=scroll(page,SIDE);
    private final JLabel position=label("",13,MINT,true);
    private int index;
    private JDialog dialog;

    NativeTrainingHelp(){
        root.setOpaque(true);root.setBackground(BG);root.setBorder(inset(15,17));
        JLabel heading=label("Training guide",22,FG,true);
        heading.setIcon(glyph("layers",23,MINT));heading.setIconTextGap(9);
        JPanel navigation=panel(new GridLayout(1,TOPICS.length,5,0));
        for(int i=0;i<topics.length;i++){
            final int n=i;
            JButton button=button(TOPICS[i],false,()->select(n));
            topics[i]=button;navigation.add(button);
            button.setBorder(inset(8,5));button.setFont(font(13,true));
            button.setToolTipText(PAGES[i][0]+"  ·  Ctrl + "+(i+1));
            button.getAccessibleContext().setAccessibleDescription(button.getToolTipText());
            key(root,WINDOW,KeyStroke.getKeyStroke("control "+(i+1)),TOPICS[i],()->select(n));
            key(button,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("LEFT"),"Previous topic",()->move(-1));
            key(button,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("RIGHT"),"Next topic",()->move(1));
        }
        root.add(stack(11,line(heading,position,8),navigation),BorderLayout.NORTH);
        page.setEditable(false);page.setBackground(SIDE);page.setForeground(FG);
        page.setSelectionColor(SEL);page.setSelectedTextColor(FG);page.setCaretColor(MINT);
        page.setBorder(inset(4,7));
        for(int direction:new int[]{KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS,KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS})
            page.setFocusTraversalKeys(direction,KeyboardFocusManager.getCurrentKeyboardFocusManager().getDefaultFocusTraversalKeys(direction));
        JPanel reading=surface(new BorderLayout(),SIDE,11);reading.add(scroll);
        root.add(reading,BorderLayout.CENTER);
        previous.setToolTipText("Previous topic  ·  Alt + Left");
        next.setToolTipText("Next topic  ·  Alt + Right");next.setIcon(glyph("right",15,MINT));
        back.setToolTipText("Keep your profile draft and return  ·  Esc");
        root.add(line(row(4,previous,next),back,6),BorderLayout.SOUTH);
        key(root,WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Back to profiles",this::close);
        key(root,WINDOW,KeyStroke.getKeyStroke("alt LEFT"),"Previous topic",()->move(-1));
        key(root,WINDOW,KeyStroke.getKeyStroke("alt RIGHT"),"Next topic",()->move(1));
        key(root,WINDOW,KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_DOWN,0),"Read further",()->advance(1));
        key(root,WINDOW,KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_UP,0),"Read earlier",()->advance(-1));
        select(0);
    }
    private void advance(int direction){
        JScrollBar bar=scroll.getVerticalScrollBar();
        bar.setValue(bar.getValue()+direction*Math.max(24,scroll.getViewport().getHeight()-32));
    }
    private void move(int delta){select(index+delta);}
    private void select(int n){
        if(n<0 || n>=topics.length)return;
        index=n;
        for(int i=0;i<topics.length;i++)topics[i].setSelected(i==n);
        previous.setEnabled(n>0);next.setEnabled(n+1<topics.length);
        position.setText("Offline    ·    "+(n+1)+" / "+topics.length);
        String[] chapter=PAGES[n];
        DefaultStyledDocument doc=new DefaultStyledDocument();
        paragraph(doc,chapter[0],20,FG,true,10);
        for(int i=1;i<chapter.length;i+=2){
            paragraph(doc,chapter[i],15,MINT,true,2);
            paragraph(doc,chapter[i+1],15,FG,false,12);
        }
        page.setStyledDocument(doc);page.setCaretPosition(0);
        page.getAccessibleContext().setAccessibleName(TOPICS[n]+"  ·  "+chapter[0]);
        scroll.getViewport().setViewPosition(new Point());
        topics[n].requestFocusInWindow();
    }
    private static void paragraph(StyledDocument doc,String content,int size,Color color,boolean bold,int gap){
        SimpleAttributeSet style=new SimpleAttributeSet();
        StyleConstants.setFontFamily(style,font(size,bold).getFamily());StyleConstants.setFontSize(style,size);
        StyleConstants.setForeground(style,color);StyleConstants.setSpaceBelow(style,gap);
        StyleConstants.setLineSpacing(style,.12f);
        int start=doc.getLength();
        try{
            String[] spans=(content+"\n").split("\\*",-1);
            for(int i=0;i<spans.length;i++){
                StyleConstants.setBold(style,bold || i%2==1);
                doc.insertString(doc.getLength(),spans[i],style);
            }
            doc.setParagraphAttributes(start,doc.getLength()-start,style,false);
        }catch(BadLocationException impossible){throw new IllegalStateException(impossible);}
    }
    private void close(){if(dialog!=null)dialog.dispose();}
    void show(Component owner){
        dialog=new JDialog(SwingUtilities.getWindowAncestor(owner),"Trinity  ·  Training guide",Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(root);
        Rectangle area=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        dialog.setMinimumSize(new Dimension(Math.min(462,area.width),Math.min(347,area.height)));
        dialog.setSize(Math.min(710,area.width),Math.min(635,area.height));
        dialog.setLocationRelativeTo(owner);
        EventQueue.invokeLater(topics[0]::requestFocusInWindow);
        dialog.setVisible(true);
    }
}
