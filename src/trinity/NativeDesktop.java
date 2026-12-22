package trinity;

import java.awt.*;
import java.awt.event.*;
import java.nio.file.Path;
import javax.swing.*;
import static trinity.NativeTheme.*;

/** Trinity's main window. The server's shutdown hook owns final job cleanup. */
final class NativeDesktop implements AutoCloseable {
    private static JFrame window;
    final NativeStudio studio;
    final NativeClient client;
    final JPanel root=new JPanel(new BorderLayout());
    private final Timer poll;

    NativeDesktop(String url,Path data){
        client=new NativeClient(url);studio=new NativeStudio(client,data);
        root.setBackground(BG);
        JPanel shell=new JPanel(new BorderLayout());
        shell.setBackground(BG);
        shell.add(studio.root);
        JScrollPane scroll=scroll(shell,BG);
        shell.setPreferredSize(new Dimension(740,530));
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        root.add(scroll);
        poll=new Timer(1300,e -> studio.tick());
    }
    private void start(){studio.show();poll.start();}
    public void close(){poll.stop();studio.close();client.close();}
    static void open(Trinity app){
        if(!EventQueue.isDispatchThread()){EventQueue.invokeLater(() -> open(app));return;}
        if(window!=null && window.isDisplayable()){
            window.setExtendedState(window.getExtendedState()&~Frame.ICONIFIED);
            window.setVisible(true);window.toFront();window.requestFocus();return;
        }
        dialogs();
        NativeDesktop desktop=new NativeDesktop(app.url(),app.data);
        JFrame frame=window=new JFrame("Trinity  "+Trinity.VERSION);
        frame.setContentPane(desktop.root);
        frame.setIconImage(mark(80));
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter(){
            @Override public void windowClosing(WindowEvent event){
                if(HighResolution.showActiveExport())return;
                if((desktop.studio.busy() || app.hasRenders()) && JOptionPane.showConfirmDialog(frame,
                        "Rendering is in progress. Stop all active and queued jobs and close Trinity?","Close Trinity",
                        JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return;
                desktop.close();frame.dispose();
                new Thread(() -> System.exit(0),"Trinity shutdown").start();
            }
        });
        Rectangle bounds=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        frame.setMinimumSize(new Dimension(Math.min(bounds.width,780),Math.min(bounds.height,590)));
        int width=Math.min(bounds.width,Math.max(1200,Math.min(1880,(int)(bounds.width*.82))));
        int height=Math.min(bounds.height,Math.max(740,Math.min(1150,(int)(bounds.height*.91))));
        frame.setSize(width,height);
        frame.setLocationRelativeTo(null);frame.setVisible(true);desktop.start();
    }
}
