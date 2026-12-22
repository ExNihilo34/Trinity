package trinity;

import com.google.gson.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import javax.imageio.*;
import javax.imageio.stream.*;
import javax.net.ssl.HttpsURLConnection;
import javax.swing.*;
import static trinity.NativeTheme.*;
import static trinity.Util.*;

/** An opt-in reference browser. No access to the Studio prompt, uploads or local job history. */
final class WebReferences {
    private static final int MAX_IMAGE=6<<20, MAX_METADATA=2<<20;
    private static final String COMMONS="https://commons.wikimedia.org/";
    private static final String WIKI="https://en.wikipedia.org/";
    private static final String WEB="https://duckduckgo.com/?q=";
    private static final String API="w/api.php?action=query&format=json&formatversion=2&";
    private static final String FIELDS="&prop=imageinfo&iiprop=url%7Cmime%7Csize%7Cextmetadata"+
            "&iiextmetadatafilter=Artist%7CLicenseShortName&iiurlwidth=960";
    private static final String SERVICE="TrinityDesktop/1.1 (local image reference browser; Java 8)";
    private static String previous="";
    private static List<Reference> cached;
    private static long cachedAt;
    static final class Reference {
        final String title,artist,license;
        final URI preview,source;
        final int index;
        Reference(String title,String artist,String license,URI preview,URI source,int index) {
            this.title=title;this.artist=artist;this.license=license;this.preview=preview;this.source=source;this.index=index;
        }
        @Override public String toString(){return title;}
    }
    // Check all input before reducing it. A sensitive suffix must block the whole search.
    static String query(String prompt) {
        if(prompt==null || prompt.length()>2000)return "";
        String value=java.text.Normalizer.normalize(prompt,java.text.Normalizer.Form.NFKC)
                .replaceAll("[\\r\\n\\t\\p{Z}]+"," ").trim();
        if(value.isEmpty() || value.matches("(?is).*[\\p{Cc}\\p{Cf}\\\\/|@=].*") ||
                value.matches("(?i).*(?:\\b(?:https?|ftp|mailto|file|data):|\\blocalhost\\b|www\\.|[\\p{L}0-9_-]+\\.[\\p{L}]{2,}\\b|(?:[0-9]{1,3}\\.){3}[0-9]+|:[0-9a-f:]*:).*") ||
                value.matches("(?i).*(?:\\b(?:password|passphrase|passcode|api[ _-]?key|private[ _-]?key|credential[s]?|bearer|authorization|secret|token|access[ _-]?token|phone|e-?mail|private|confidential)\\b|(?:sk-|ghp_|github_pat_)[a-z0-9_-]{8,}|[a-z0-9_-]{32,}).*") ||
                value.matches(".*(?:[0-9][ .()+-]*){7,}.*"))return "";
        value=value.replaceAll("[^\\p{L}\\p{M}\\p{N} -]+"," ").replaceAll(" +"," ").trim();
        if(!value.matches(".*[\\p{L}\\p{N}].*"))return "";
        if(value.length()<=120)return value;
        int end=value.lastIndexOf(' ',120);
        return end<=0?"":value.substring(0,end).trim();
    }
    static String validate(String text) {
        String value=query(text);
        if(value.isEmpty() || text.trim().length()>120)
            throw new Problem(400,"Enter up to 120 public search characters. Leave out links and private details.");
        return value;
    }
    private static String encode(String text) {
        try {return URLEncoder.encode(text,"UTF-8");}
        catch(UnsupportedEncodingException impossible){throw new AssertionError(impossible);}
    }
    static URI searchUri(String words,boolean article) {
        String q=encode(validate(words));
        return URI.create(article ? WIKI+API+"generator=images&titles="+q+"&redirects=1&gimlimit=30"+FIELDS :
                COMMONS+API+"generator=search&gsrnamespace=6&gsrlimit=12&gsrsearch="+q+FIELDS);
    }

    /** Never follow a server-provided page link. Rebuild a Commons file page from its title. */
    static URI asset(String raw) {
        if(raw.length()>2048)return null;
        try {
            URI uri=new URI(raw);
            String host=uri.getHost(), path=uri.getRawPath();
            if(!"https".equals(uri.getScheme()) || uri.getRawFragment()!=null ||
                    !("upload.wikimedia.org".equals(host)||"thumb.wikimedia.org".equals(host)) ||
                    !host.equals(uri.getRawAuthority()) || path==null ||
                    !path.matches("(?i)/wikipedia/commons/(?:thumb/)?[a-f0-9]/[a-f0-9]{2}/[^/]+(?:/[0-9]{1,4}px-[^/]+)?\\.(?:png|jpe?g)") ||
                    uri.getPath().matches("(?is).*([\\p{Cc}\\p{Cf}\\\\?#]|/\\.{1,2}/).*") ||
                    path.matches("(?i).*%(?:2f|5c|25).*"))return null;
            return URI.create(new URI("https://"+host+path).toASCIIString());
        }catch(URISyntaxException invalid){return null;}
    }

    private static String metadata(JsonObject info,String key,String fallback) {
        if(!info.has("extmetadata") || !info.get("extmetadata").isJsonObject())return fallback;
        JsonObject fields=info.getAsJsonObject("extmetadata");
        if(!fields.has(key)||!fields.get(key).isJsonObject())return fallback;
        String value=str(fields.getAsJsonObject(key),"value","");
        value=value.substring(0,Math.min(value.length(),4096)).replaceAll("<[^>]{0,2048}>"," ")
                .replace("&amp;","&").replace("&quot;","\"").replace("&#039;","'").replace("&nbsp;"," ")
                .replaceAll("[\\p{Cc}\\p{Cf}\\s]+"," ").trim();
        return value.isEmpty()?fallback:value.length()>120?value.substring(0,119)+"…":value;
    }

    static List<Reference> parseResults(JsonObject response,String words) {
        List<Reference> found=new ArrayList<>();
        if(!response.has("query") || !response.get("query").isJsonObject())return found;
        JsonElement pages=response.getAsJsonObject("query").get("pages");
        if(pages==null || !pages.isJsonArray())return found;
        for(JsonElement el:pages.getAsJsonArray()) {
            if(!el.isJsonObject())continue;
            JsonObject page=el.getAsJsonObject();
            String title=str(page,"title","");
            if (!title.startsWith("File:") || title.length()>280 || !title.matches("(?i)File:[^\\p{Cc}\\p{Cf}/\\\\]+\\.(?:jpe?g|png)")) continue;
            JsonElement images=page.get("imageinfo");
            if(images==null || !images.isJsonArray() || images.getAsJsonArray().size()==0 || !images.getAsJsonArray().get(0).isJsonObject())continue;
            JsonObject info=images.getAsJsonArray().get(0).getAsJsonObject();
            if(!str(info,"mime","").matches("image/(jpeg|png)"))continue;
            URI preview=asset(str(info,"thumburl",""));
            if(preview==null && num(info,"size",MAX_IMAGE+1)<=MAX_IMAGE) preview=asset(str(info,"url",""));
            if(preview==null)continue;
            String name=title.substring(5);
            URI source=URI.create(COMMONS+"wiki/File:"+encode(name.replace(' ','_')));
            int rank=num(page,"index",100);
            if(name.toLowerCase(Locale.ROOT).contains(words.toLowerCase(Locale.ROOT)))rank-=100;
            found.add(new Reference(name,metadata(info,"Artist","See creator on source page"),
                    metadata(info,"LicenseShortName","Check source license"),preview,source,rank));
            if(found.size()>=30)break;
        }
        Collections.sort(found,(a,b)->Integer.compare(a.index,b.index));
        return found;
    }

    private static byte[] fetch(URI uri,boolean image) throws IOException {
        if(image ? !uri.equals(asset(uri.toASCIIString())) :
                !(uri.toString().startsWith(COMMONS+API) || uri.toString().startsWith(WIKI+API)))throw new IOException();
        int limit=image?MAX_IMAGE:MAX_METADATA;
        HttpsURLConnection connection=(HttpsURLConnection)uri.toURL().openConnection(Proxy.NO_PROXY);
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(6000);
            connection.setReadTimeout(12000);
            connection.setRequestProperty("User-Agent",SERVICE);
            connection.setRequestProperty("Accept",image?"image/jpeg,image/png":"application/json");
            connection.setRequestProperty("Accept-Encoding","identity");
            if(connection.getResponseCode()!=200 || connection.getContentLengthLong()>limit)throw new IOException();
            String type=connection.getContentType();
            if(type==null || !type.split(";",2)[0].trim().toLowerCase(Locale.ROOT)
                    .matches(image?"image/(png|jpeg)":"application/json"))throw new IOException();
            try(InputStream in=connection.getInputStream()) {return Request.bytes(in,limit);}
        } finally {connection.disconnect();}
    }

    static List<Reference> search(String words) throws IOException {
        String query=validate(words);
        synchronized(WebReferences.class) {
            if(previous.equals(query) && System.nanoTime()-cachedAt<300000000000L)return cached;
        }
        for(boolean fallback:new boolean[]{false,true}) {
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            try {
                byte[] data=fetch(searchUri(query,fallback),false);
                JsonObject results=parse(new StringReader(new String(data,StandardCharsets.UTF_8)));
                if(results.has("error"))throw new IOException();
                List<Reference> refs=parseResults(results,query);
                if(!refs.isEmpty() || fallback) {
                    synchronized(WebReferences.class) {
                        previous=query;cachedAt=System.nanoTime();cached=Collections.unmodifiableList(refs);
                        return cached;
                    }
                }
            } catch(IOException | IllegalStateException | JsonParseException error) {
                if(fallback)throw new IOException("Search unavailable.",error);
            }
        }
        return Collections.emptyList();
    }
    static BufferedImage preview(Reference item) throws IOException { return decode(fetch(item.preview,true)); }
    static BufferedImage decode(byte[] bytes) throws IOException {
        if(bytes.length<16 || bytes.length>MAX_IMAGE) throw new IOException();
        String type;
        if(bytes[0]==-1 && bytes[1]==-40 && bytes[2]==-1)type="JPEG";
        else if(bytes[0]==-119 && bytes[1]=='P' && bytes[2]=='N' && bytes[3]=='G' &&
                bytes[4]==13 && bytes[5]==10 && bytes[6]==26 && bytes[7]==10) type="PNG";
        else throw new IOException();
        try (MemoryCacheImageInputStream stream=new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers=ImageIO.getImageReadersByFormatName(type);
            if(!readers.hasNext())throw new IOException();
            ImageReader reader=readers.next();
            try {
                reader.setInput(stream,true,true);
                int w=reader.getWidth(0),h=reader.getHeight(0);
                if(w<16 || h<16 || w>8192 || h>8192 || (long)w*h>12000000)throw new IOException();
                ImageReadParam params=reader.getDefaultReadParam();
                int step=Math.max(1,Math.max(w,h)/1280);
                params.setSourceSubsampling(step,step,0,0);
                BufferedImage original=reader.read(0,params);
                double scale=Math.min(1,1280.0/Math.max(w,h));
                BufferedImage clean=new BufferedImage((int)(w*scale),(int)(h*scale),BufferedImage.TYPE_INT_ARGB);
                Graphics2D g=clean.createGraphics();
                try {
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    g.drawImage(original,0,0,clean.getWidth(),clean.getHeight(),null);
                } finally {g.dispose();}
                return clean;
            } finally {reader.dispose();}
        }
    }

    static Path save(BufferedImage image) throws IOException {
        Path file=Files.createTempFile("Trinity-reference-",".png");
        boolean done=false;
        try {
            try(OutputStream out=Files.newOutputStream(file,LinkOption.NOFOLLOW_LINKS);
                MemoryCacheImageOutputStream memory=new MemoryCacheImageOutputStream(out)) {
                if(!ImageIO.write(image,"png",memory))throw new IOException();
            }
            file.toFile().deleteOnExit();
            done=true;
            return file;
        } finally {if(!done)Files.deleteIfExists(file);}
    }

    static void open(Component parent,Consumer<Path> accept) {
        show(parent,"",accept,null);
    }
    static void search(Component parent,String query,Consumer<Path> accept,Runnable skip) {
        show(parent,query(query),accept,skip);
    }
    private static void show(Component parent,String initial,Consumer<Path> accept,Runnable skip) {
        if(!EventQueue.isDispatchThread()) {EventQueue.invokeLater(() -> show(parent,initial,accept,skip));return;}
        WebReferences web=new WebReferences(accept,skip);
        web.query.setText(initial);
        JDialog dialog=new JDialog(SwingUtilities.getWindowAncestor(parent),"Trinity  ·  Web references",Dialog.ModalityType.APPLICATION_MODAL);
        web.close=() -> {web.cancel();dialog.dispose();};
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e){web.cancel();}
            @Override public void windowOpened(WindowEvent e){
                web.query.requestFocusInWindow();
                if(!initial.isEmpty() && dialog.isShowing())web.submit();
            }
        });
        key(web.root,JComponent.WHEN_IN_FOCUSED_WINDOW,KeyStroke.getKeyStroke("ESCAPE"),"Close",web.close);
        dialog.setContentPane(web.root);
        Rectangle screen=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        dialog.setMinimumSize(new Dimension(Math.min(780,screen.width),Math.min(530,screen.height)));
        dialog.setSize(Math.min(958,screen.width),Math.min(656,screen.height));
        dialog.setLocationRelativeTo(parent);dialog.setVisible(true);
    }

    final JPanel root=new JPanel(new BorderLayout(0,14));
    private final JTextField query=new JTextField();
    private final JButton find=button("Find images",true,this::submit);
    private final JButton web=button("Search the web",false,this::browser);
    private final JButton source=button("Source & credit",false,() -> source());
    private final JButton use=button("Use reference",true,this::importPhoto);
    private final DefaultListModel<Reference> results=new DefaultListModel<>();
    private final JList<Reference> list=new JList<>(results);
    private final Canvas picture=new Canvas();
    private final JLabel name=label("Wikimedia Commons",15,FG,true),byline=note("Check the source and license before reuse.");
    private final JLabel status=note("Search for a subject, such as lighthouse or pine forest.");
    private final JLabel counter=section("Matches");
    private final Consumer<Path> accept;
    private Runnable close=() -> {};
    private SwingWorker<?,?> task;
    private int epoch;

    WebReferences(Consumer<Path> accept,Runnable skip) {
        this.accept=accept;
        root.setBackground(BG); root.setBorder(inset(19,21));
        JLabel title=label("Web references",24,FG,true);
        title.setIcon(glyph("search",24,MINT));title.setIconTextGap(10);
        JPanel top=panel(new BorderLayout(0,9));
        top.add(title,BorderLayout.NORTH);
        query.setBackground(PANEL);query.setForeground(FG);query.setCaretColor(MINT);
        query.setFont(font(16,false));query.setSelectedTextColor(FG);query.setSelectionColor(SEL);
        query.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(EDGE),inset(7,11)));
        query.getAccessibleContext().setAccessibleName("Public search words");
        query.addActionListener(e -> submit());
        web.setIcon(glyph("external",15,MINT)); find.setIcon(glyph("search",15,SIDE));
        top.add(line(query,row(6,find,web),7),BorderLayout.CENTER);
        top.add(note("Only these words go to Wikimedia for image search. Web search opens DuckDuckGo in your browser."),BorderLayout.SOUTH);
        root.add(top,BorderLayout.NORTH);
        JPanel left=surface(new BorderLayout(0,10),SIDE,10);
        left.setPreferredSize(new Dimension(292,0));left.add(counter,BorderLayout.NORTH);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);list.setBackground(SIDE);
        list.setFixedCellHeight(59);list.setFixedCellWidth(245);
        list.getAccessibleContext().setAccessibleName("Image results");
        list.setCellRenderer((l,r,i,selected,focus) -> {
            JPanel item=new JPanel(new GridLayout(2,1,0,2));
            item.setBorder(inset(7,9));item.setBackground(selected?SEL:focus?PANEL:SIDE);
            item.add(label(r.title,14,selected?MINT:FG,true));item.add(note(r.license));
            return item;
        });
        list.addListSelectionListener(e -> {if(!e.getValueIsAdjusting())select(list.getSelectedValue());});
        left.add(scroll(list,SIDE));
        JPanel right=surface(new BorderLayout(0,11),SIDE,12);
        right.add(picture,BorderLayout.CENTER);
        JPanel credit=panel(new GridLayout(2,1,0,4));
        credit.add(name);credit.add(byline);right.add(credit,BorderLayout.SOUTH);
        JPanel middle=panel(new BorderLayout(12,0));middle.add(left,BorderLayout.WEST);middle.add(right);
        root.add(middle);
        source.setIcon(glyph("external",15,MINT));use.setIcon(glyph("photo",16,SIDE));
        source.setEnabled(false);use.setEnabled(false);
        if(skip==null)root.add(line(status,row(5,source,use),8),BorderLayout.SOUTH);
        else {
            JPanel foot=panel(new BorderLayout(0,9));
            JButton proceed=button("Generate without reference",false,() -> {close.run();skip.run();});
            JButton abort=button("Cancel",false,() -> close.run());
            foot.add(status,BorderLayout.NORTH);
            foot.add(line(row(5,abort),row(5,source,proceed,use),7),BorderLayout.SOUTH);
            root.add(foot,BorderLayout.SOUTH);
        }
    }
    private void report(String message,boolean warn){status.setText(message);status.setForeground(warn?WARN:SOFT);}
    private String words() {
        try {return validate(query.getText());}
        catch(Problem bad){report(bad.getMessage(),true);query.requestFocusInWindow();return null;}
    }
    private void cancel(){epoch++;if(task!=null)task.cancel(true);}
    private void submit() {
        String input=words();
        if(input==null || !find.isEnabled())return;
        query.setText(input);
        cancel();list.clearSelection();results.clear();counter.setText("MATCHES");
        select(null);
        picture.display(null,"Searching Wikimedia…");
        report("Looking for public images…",false);find.setEnabled(false);
        int stamp=epoch;
        task=new SwingWorker<List<Reference>,Void>() {
            protected List<Reference> doInBackground() throws Exception {return search(input);}
            protected void done(){
                if(stamp!=epoch)return;
                find.setEnabled(true);
                try {
                    for(Reference item:get())results.addElement(item);
                    counter.setText("MATCHES   ·   "+results.size());
                    picture.display(null,results.isEmpty()?"Try a different subject":"Select an image to preview");
                    report(results.isEmpty()?"No JPEG or PNG results. Try a shorter search.":"Select an image to view its source and credit.",false);
                }catch(Exception failed){
                    picture.display(null,"Search unavailable");
                    report("Try again later or choose Search the web.",true);
                }
            }
        };
        task.execute();
    }

    private void select(Reference item) {
        cancel();use.setEnabled(false);source.setEnabled(item!=null);
        name.setText(item==null?"Wikimedia Commons":item.title);
        byline.setText(item==null?"Check the source and license before reuse.":item.artist+"   ·   "+item.license);
        picture.display(null,item==null?"Select an image to preview":"Loading preview…");
        if(item==null)return;
        report("Loading the selected image…",false);
        int stamp=epoch;
        task=new SwingWorker<BufferedImage,Void>() {
            protected BufferedImage doInBackground() throws Exception {return preview(item);}
            protected void done(){
                if(stamp!=epoch)return;
                try {
                    BufferedImage image=get();picture.display(image,"");use.setEnabled(true);
                    report(image.getWidth()+" × "+image.getHeight()+"   ·   Check credit and license before reuse.",false);
                }catch(Exception invalid){
                    picture.display(null,"No preview available");
                    report("Try another image or view the source.",true);
                }
            }
        };
        task.execute();
    }

    private void browser(){String input=words();if(input!=null)browse(URI.create(WEB+encode(input)));}
    private void source(){Reference item=list.getSelectedValue();if(item!=null)browse(item.source);}
    private void browse(URI uri) {
        new SwingWorker<Void,Void>() {
            protected Void doInBackground() throws Exception {Desktop.getDesktop().browse(uri);return null;}
            protected void done(){try{get();}catch(Exception failure){report("Your browser could not open this page.",true);}}
        }.execute();
    }
    private void importPhoto() {
        BufferedImage chosen=picture.image;
        if(chosen==null || !use.isEnabled())return;
        use.setEnabled(false);find.setEnabled(false);list.setEnabled(false);
        report("Preparing a local copy…",false);
        int stamp=epoch;
        // Even if the dialog closes during encoding, collect and remove the unused file.
        new SwingWorker<Path,Void>() {
            protected Path doInBackground() throws Exception {return save(chosen);}
            protected void done(){
                try {
                    Path file=get();
                    if(stamp!=epoch || !root.isShowing()){Files.deleteIfExists(file);return;}
                    accept.accept(file);close.run();
                }catch(Exception error){
                    report("Could not import this image. Check free disk space.",true);
                    use.setEnabled(true);find.setEnabled(true);list.setEnabled(true);
                }
            }
        }.execute();
    }

    private static final class Canvas extends JPanel {
        BufferedImage image;
        String message="Find a public reference image";
        Canvas(){setOpaque(false); getAccessibleContext().setAccessibleName("Selected image preview");}
        void display(BufferedImage image,String message){this.image=image;this.message=message;repaint();}
        @Override protected void paintComponent(Graphics g) {
            Graphics2D p=smooth(g);
            int w=getWidth(),h=getHeight();
            p.setColor(BG);p.fillRoundRect(0,0,w,h,16,16);
            if(image==null) {
                glyph("photo",44,MINT).paintIcon(this,p,(w-44)/2,h/2-42);
                p.setFont(font(16,true));p.setColor(FG);
                p.drawString(message,(w-p.getFontMetrics().stringWidth(message))/2,h/2+29);
            } else {
                double factor=Math.min((double)w/image.getWidth(),(double)h/image.getHeight());
                int dw=(int)(image.getWidth()*factor),dh=(int)(image.getHeight()*factor);
                p.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                p.drawImage(image,(w-dw)/2,(h-dh)/2,dw,dh,null);
            }
            p.dispose();
        }
    }
}
