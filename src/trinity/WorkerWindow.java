package trinity;

import com.google.gson.*;
import java.awt.*;
import java.awt.event.*;
import java.util.Locale;
import java.util.function.Supplier;
import javax.swing.*;
import static trinity.NativeTheme.*;
import static trinity.Util.*;

/** Rendering and inbound sharing have independent controls. The pool owns both lifetimes. */
final class WorkerWindow {
    private static JDialog window;
    static void open(Component parent,Runnable refresh) {
        if(!EventQueue.isDispatchThread()) { EventQueue.invokeLater(() -> open(parent,refresh)); return; }
        if(window!=null && window.isDisplayable()) { window.toFront();window.requestFocus();return; }
        WorkerPool pool=WorkerPool.instance();
        WorkerWindow ui=new WorkerWindow(pool::status,(action,arg) -> {
            switch(action) {
                case MODE: pool.mode(arg);break;
                case SHARE: pool.share();break;
                case STOP: pool.stop();break;
                case PAIR: pool.pair(arg);break;
                case APPROVE: pool.approve(arg);break;
                case REMOVE: pool.remove(arg);break;
                case REFRESH: pool.refresh();break;
            }
        },refresh);
        JDialog dialog=window=new JDialog(SwingUtilities.getWindowAncestor(parent),
                "Trinity  ·  Computers",Dialog.ModalityType.MODELESS);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(ui.root);
        Rectangle screen=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        dialog.setMinimumSize(new Dimension(Math.min(760,screen.width),Math.min(600,screen.height)));
        dialog.setSize(Math.min(905,screen.width),Math.min(730,screen.height));
        dialog.setLocationRelativeTo(parent);
        dialog.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) {
                ui.closed=true;
                ui.timer.stop();
                if(window==dialog)window=null;
            }
        });
        key(ui.root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Close",dialog::dispose);
        dialog.setVisible(true);
        ui.timer.start();
        ui.tick();
    }

    enum Command {MODE, SHARE, STOP, PAIR, APPROVE, REMOVE, REFRESH}
    interface Handler {void run(Command action,String arg) throws Exception;}
    private static final String[] MODES={"local","auto","remote"};
    private static final String[] TITLES={"Local only","Balanced","Helpers only"};
    private static final String[] HINTS={
            "Render here. Nothing from your jobs is sent to a helper.",
            "Split frames across available computers. A single image runs on one computer.",
            "Send the image or frames to helpers to save local memory. Final assembly stays here."
    };

    final JPanel root=new JPanel(new BorderLayout(0,14));
    private final Supplier<JsonObject> source;
    private final Handler handler;
    private final Runnable refresh;
    private final Timer timer=new Timer(2000,e -> tick());
    private final JButton[] modes=new JButton[3];
    private final JLabel hint=note(""), hostState=label("",14,MINT,true), memory=note("");
    private final Meter meter=new Meter();
    private final JLabel address=label("Sharing is off",14,FG,true), duration=note("");
    private final JLabel summary=section("Connections"), status=note("Verify each computer’s Tailscale IP before approving.");
    private final JButton update=button("Refresh",false,() -> poll(true));
    private final JButton pair=button("Request",true,this::request);
    private final JButton share=button("Start sharing",false,this::share);
    private final JTextField ip=new JTextField();
    private final JPanel peers=panel(new GridLayout(0,1,0,7));
    private boolean sharing,closed,changing,polling,hasOutgoing;
    private boolean renderedSharing,renderedChanging;
    private String local="";
    private int count;
    private JsonArray rendered;

    WorkerWindow(Supplier<JsonObject> source,Handler handler,Runnable refresh) {
        this.source=source;this.handler=handler;this.refresh=refresh;
        root.setBackground(BG);root.setBorder(inset(18,21));
        JLabel name=label("Computers",24,FG,true);
        name.setIcon(glyph("monitor",23,MINT));name.setIconTextGap(10);
        update.setBorder(inset(6,10));update.setIcon(glyph("refresh",15,MINT));
        JPanel top=panel(new BorderLayout(0,13));
        top.add(line(name,update,8),BorderLayout.NORTH);
        JPanel modeCard=surface(new BorderLayout(10,9),SIDE,14);
        JPanel modeButtons=panel(new GridLayout(1,3,7,0));
        for(int i=0;i<modes.length;i++) {
            final int index=i;
            modes[i]=button(TITLES[i],false,() -> change(Command.MODE,MODES[index],"Using "+TITLES[index]+" for new jobs."));
            modes[i].setIcon(glyph(new String[]{"monitor","sliders","cpu"}[i],16,MINT));
            modes[i].setToolTipText(HINTS[i]);
            modeButtons.add(modes[i]);
        }
        modeCard.add(line(section("Local AI rendering"),note("Helpers receive prompts and pixels. ComfyUI may retain them."),6),BorderLayout.NORTH);
        modeCard.add(modeButtons,BorderLayout.CENTER);
        modeCard.add(hint,BorderLayout.SOUTH);
        top.add(modeCard,BorderLayout.CENTER);
        JPanel device=surface(new BorderLayout(16,0),PANEL,12);
        JLabel thisPC=label("This computer",16,FG,true);
        thisPC.setIcon(glyph("cpu",19,MINT));thisPC.setIconTextGap(9);
        device.add(thisPC,BorderLayout.WEST);
        device.add(meter,BorderLayout.CENTER);
        device.add(row(8,memory,hostState),BorderLayout.EAST);
        top.add(device,BorderLayout.SOUTH);
        root.add(top,BorderLayout.NORTH);

        JPanel body=panel(new BorderLayout(0,13));
        JPanel setup=panel(new GridLayout(1,2,12,0));
        JPanel sender=surface(new BorderLayout(0,8),SIDE,13);
        sender.add(label("Add a helper",16,FG,true),BorderLayout.NORTH);
        sender.add(note("Enter the Tailscale IPv4 shown on the helper."),BorderLayout.CENTER);
        ip.setBackground(PANEL);ip.setForeground(FG);ip.setCaretColor(MINT);
        ip.setSelectionColor(SEL);ip.setSelectedTextColor(FG);ip.setFont(mono(16));
        ip.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(EDGE),inset(7,11)));
        ip.getAccessibleContext().setAccessibleName("Helper Tailscale IPv4 address");
        ip.addActionListener(e -> request());
        pair.setIcon(glyph("plus",16,SIDE));
        sender.add(line(ip,pair,9),BorderLayout.SOUTH);
        JPanel helper=surface(new BorderLayout(0,8),SIDE,13);
        helper.add(line(label("Help another computer",16,FG,true),duration,6),BorderLayout.NORTH);
        helper.add(note("Share for one hour. Approve each sender below."),BorderLayout.CENTER);
        helper.add(line(address,share,7),BorderLayout.SOUTH);
        setup.add(sender);setup.add(helper);
        body.add(setup,BorderLayout.NORTH);

        JPanel holder=panel(new BorderLayout(0,8));
        holder.add(summary,BorderLayout.NORTH);
        JPanel list=new JPanel(new BorderLayout()) {
            @Override public Dimension getPreferredSize() { return new Dimension(1,super.getPreferredSize().height); }
        };
        list.setOpaque(false);
        list.add(peers,BorderLayout.NORTH);
        JScrollPane scrolling=scroll(list,BG);
        scrolling.getAccessibleContext().setAccessibleName("Computers and requests");
        holder.add(scrolling,BorderLayout.CENTER);
        body.add(holder,BorderLayout.CENTER);
        root.add(body,BorderLayout.CENTER);
        root.add(status,BorderLayout.SOUTH);
        display(source.get());
    }

    private void report(String message,boolean problem) {
        status.setText(message);status.setForeground(problem?WARN:SOFT);
        status.getAccessibleContext().setAccessibleDescription(message);
    }

    static boolean validIP(String value) {
        if(value==null || !value.matches("100(?:\\.(?:0|[1-9][0-9]{0,2})){3}") || value.equals("100.100.100.100"))return false;
        String[] bytes=value.split("\\.");
        int block=Integer.parseInt(bytes[1]);
        return block>=64 && block<=127 && Integer.parseInt(bytes[2])<256 && Integer.parseInt(bytes[3])<256;
    }

    private void request() {
        String value=ip.getText().trim();
        if(!validIP(value)) {report("Enter the helper’s Tailscale IPv4 address, for example 100.80.12.34.",true);return;}
        if(value.equals(local)) {report("Enter the address of a different computer.",true);return;}
        change(Command.PAIR,value,"Request sent. Approve it on the helper and check for Ready below.");
    }
    private void share() {
        if(sharing) change(Command.STOP,"","Incoming sharing stopped. Your outgoing render mode is unchanged.");
        else change(Command.SHARE,"","Sharing started. Check the sender’s IP before approving a request.");
    }

    private void tick() {
        if(closed || changing)return;
        display(source.get());
        if(hasOutgoing && count++%3==0) poll(false);
    }
    private void poll(boolean manual) {
        if(polling || closed || changing)return;
        polling=true;update.setEnabled(false);
        new SwingWorker<Void,Void>() {
            @Override protected Void doInBackground() throws Exception {
                handler.run(Command.REFRESH,"");
                return null;
            }
            @Override protected void done() {
                polling=false;
                if(closed || changing)return;
                update.setEnabled(true);
                try {get();if(manual) report("Computer status updated.",false);}
                catch(Exception failure){report("Could not refresh the helpers. Check Tailscale and try again.",true);}
                display(source.get());
            }
        }.execute();
    }

    private void change(Command action,String arg,String success) {
        if(changing || closed)return;
        changing=true;
        display(source.get());
        report(action==Command.PAIR?"Contacting the helper…":"Updating settings…",false);
        new SwingWorker<Void,Void>() {
            @Override protected Void doInBackground() throws Exception {handler.run(action,arg);return null;}
            @Override protected void done() {
                changing=false;
                try {
                    get();
                    if(action==Command.PAIR) ip.setText("");
                    report(success,false);
                    refresh.run();
                } catch(Exception e) {
                    Throwable reason=e.getCause();
                    report(reason instanceof Problem?reason.getMessage():"Could not update computers. Check the Tailscale connection.",true);
                }
                if(!closed) display(source.get());
            }
        }.execute();
    }

    static String memory(JsonObject row) {
        int total=num(row,"totalMB",0),free=num(row,"freeMB",-1);
        if(total<=0 || free<0 || free>total) return "RAM unavailable";
        return String.format(Locale.ROOT,"%.1f of %.1f GB free",free/1024.0,total/1024.0);
    }
    private static String clean(String value,int length) {
        String text=value.replaceAll("[\\p{Cc}\\p{Cf}]"," ").trim();
        return text.length()<=length ? text : text.substring(0,length-1)+"…";
    }

    void display(JsonObject snapshot) {
        String mode=str(snapshot,"mode","local");
        local=str(snapshot,"address","");
        sharing=!local.isEmpty();
        int minutes=num(snapshot,"minutes",0);
        address.setText(sharing?local:"Sharing is off");
        address.setForeground(sharing?MINT:SOFT);address.setFont(sharing?mono(16):font(14,false));
        duration.setText(sharing?(minutes<1?"< 1 min left":minutes+" min left"):"");
        share.setText(sharing?"Stop sharing":"Start sharing");
        share.setIcon(glyph(sharing?"stop":"play",15,sharing?WARN:MINT));
        share.setEnabled(!changing);ip.setEnabled(!changing);pair.setEnabled(!changing);update.setEnabled(!changing&&!polling);
        boolean busy=bool(snapshot,"busy",false);
        hostState.setText(busy?"Rendering":"Available");
        hostState.setForeground(busy?WARN:MINT);
        memory.setText(memory(snapshot));meter.update(snapshot);
        JsonArray rows=snapshot.has("peers")?snapshot.getAsJsonArray("peers"):new JsonArray();
        int pending=0,ready=0;
        hasOutgoing=false;
        for(JsonElement element:rows) {
            JsonObject peer=element.getAsJsonObject();
            String state=str(peer,"state","");
            if(bool(peer,"inbound",false)) {
                if(state.equals("pending"))pending++;
            } else {
                hasOutgoing=true;
                if(state.equals("ready")&&!bool(peer,"busy",false))ready++;
            }
        }
        for(int i=0;i<MODES.length;i++) {
            boolean active=MODES[i].equals(mode);
            modes[i].setEnabled(!changing);modes[i].setSelected(active);
            if(active) hint.setText(HINTS[i]);
        }
        if("remote".equals(mode)&&ready==0) {
            hint.setText("No helper is available. Pair a helper or select Local only to render here.");
            hint.setForeground(WARN);
        } else hint.setForeground(SOFT);
        summary.setText("CONNECTIONS   ·   "+ready+" available"+(pending>0?"   ·   "+pending+" awaiting your approval":""));
        if(rows.equals(rendered) && renderedChanging==changing && renderedSharing==sharing)return;
        rendered=rows.deepCopy();renderedChanging=changing;renderedSharing=sharing;
        peers.removeAll();
        for(int pass=0;pass<2;pass++) for(JsonElement element:rows) {
            JsonObject peer=element.getAsJsonObject();
            boolean urgent=bool(peer,"inbound",false) && str(peer,"state","").equals("pending");
            if(urgent==(pass==0)) peers.add(peerRow(peer));
        }
        if(rows.size()==0) {
            JPanel empty=surface(new BorderLayout(0,5),SIDE,16);
            empty.add(label("No computers connected",15,FG,true),BorderLayout.NORTH);
            empty.add(note("Start sharing on a second computer, then request it as a helper from this one."),BorderLayout.CENTER);
            peers.add(empty);
        }
        peers.revalidate();peers.repaint();
    }

    private JPanel peerRow(JsonObject peer) {
        boolean inbound=bool(peer,"inbound",false);
        String state=str(peer,"state","offline"), id=str(peer,"id","");
        String ip=clean(str(peer,"ip",""),32), name=clean(str(peer,"name",""),44);
        if(name.isEmpty())name=inbound?"Incoming request":"Helper";
        boolean pending=inbound && state.equals("pending"), ready=!inbound && state.equals("ready");
        boolean busy=bool(peer,"busy",false);
        String tag;
        switch(state) {
            case "pending": tag="Approval needed";break;
            case "allowed": tag="Approved";break;
            case "waiting": tag="Awaiting approval";break;
            case "ready": tag=busy?"Rendering":"Ready";break;
            case "denied": tag="Declined";break;
            default: tag="Offline";break;
        }
        JPanel card=surface(new BorderLayout(12,0),pending?SEL:PANEL,11);
        JPanel identity=panel(new GridLayout(2,1,0,3));
        JLabel host=label(name,15,FG,true);
        host.setIcon(glyph(inbound?"down":"monitor",16,MINT));host.setIconTextGap(7);
        identity.add(host);
        String model=clean(str(peer,"model",""),40);
        identity.add(note((inbound?"Sender":"Helper")+"   ·   "+ip+(model.isEmpty()?"":"   ·   "+model)));
        card.add(identity,BorderLayout.CENTER);
        JLabel label=label(tag,14,pending||busy?WARN:ready||state.equals("allowed")?MINT:SOFT,true);
        JPanel info=panel(new GridLayout(0,1,0,3));
        info.add(label);
        if(peer.has("freeMB")&&peer.has("totalMB"))info.add(note(memory(peer)));
        JButton remove=button(pending?"Decline":inbound?"Revoke":"Remove",false,
                () -> change(Command.REMOVE,id,pending?"Request declined.":inbound?"Permission revoked.":"Helper removed."));
        remove.setEnabled(!changing&&!id.isEmpty());remove.setBorder(inset(6,10));
        remove.getAccessibleContext().setAccessibleName(remove.getText()+" "+ip);
        JPanel buttons=row(5);
        if(pending) {
            JButton approve=button("Approve",true,() -> change(Command.APPROVE,id,"Approved this sender for rendering."));
            approve.setBorder(inset(6,10));
            approve.getAccessibleContext().setAccessibleName("Approve "+ip);
            approve.setEnabled(!changing && sharing && !id.isEmpty() && validIP(ip));
            buttons.add(approve);
        }
        buttons.add(remove);
        card.add(line(info,buttons,11),BorderLayout.EAST);
        return card;
    }

    private static final class Meter extends JPanel {
        double available;
        Meter(){ setOpaque(false); setPreferredSize(new Dimension(110,20)); }
        void update(JsonObject data) {
            int total=num(data,"totalMB",0),free=num(data,"freeMB",-1);
            available=total<=0 || free<0 || free>total ? 0 : (double)free/total;
            getAccessibleContext().setAccessibleName("System memory: "+memory(data));
            repaint();
        }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D p=smooth(g);
            int y=(getHeight()-6)/2,w=getWidth();
            p.setColor(EDGE);p.fillRoundRect(0,y,w,6,6,6);
            p.setPaint(new GradientPaint(0,0,new Color(0x287cff),Math.max(1,w),0,MINT));
            p.fillRoundRect(0,y,(int)Math.round(w*available),6,6,6);p.dispose();
        }
    }
}
