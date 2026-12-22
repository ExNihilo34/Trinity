package trinity;

import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.CancellationException;
import javax.swing.*;
import javax.swing.plaf.basic.BasicProgressBarUI;
import trinity.ModelLibrary.*;
import trinity.ModelLibraryTransfer.Phase;
import static trinity.NativeTheme.*;

/** Opening this modeless library only scans local files. All disk and network work runs off the EDT. */
final class ModelLibraryWindow {
    private static ModelLibraryWindow current;
    private final Path folder;
    private final Runnable refresh;
    private JDialog dialog;
    final JPanel content = new JPanel(new BorderLayout(0, 14));
    private final JPanel cards = panel(new GridLayout(0, 1, 0, 10));
    private final JLabel selected = label("Checking models…", 16, MINT, true);
    private final JLabel available = note(" ");
    private final JLabel engine = note(" ");
    private final JLabel status = label("Review each model’s terms before downloading. Use verifies the file offline.", 14, MINT, false);
    private final JButton rescan = button("Refresh", false, () -> scan(true));
    private final JButton reveal = button("Folder", false, () -> launch(null));
    private final JButton close = button("Close", false, () -> stop(false));
    private final JProgressBar progress = new JProgressBar(0, 1000);
    private final Map<Entry, BasicFileAttributes> verified = new HashMap<>(), invalid = new HashMap<>();
    private final java.util.List<JButton> actions = new ArrayList<>();
    private ModelLibraryTransfer task;
    private boolean scanning, closing, transfer;

    static void open(Component parent, Runnable refresh) {
        if (current != null && current.dialog.isDisplayable()) {
            current.dialog.toFront();
            return;
        }
        ModelLibraryWindow window = new ModelLibraryWindow(Diffusion.home().resolve("models"), refresh);
        current = window;
        window.show(parent);
    }

    ModelLibraryWindow(Path folder, Runnable refresh) {
        this.folder = folder;
        this.refresh = refresh;
        content.setBackground(BG);
        content.setBorder(inset(18, 22));
        rescan.setIcon(glyph("refresh", 16, FG));
        reveal.setIcon(glyph("folder", 16, FG));
        reveal.setToolTipText("Open the model folder");
        reveal.setEnabled(false);
        JPanel heading = line(label("Local models", 25, FG, true),
                row(7, available, reveal, rescan), 10);
        content.add(stack(7, heading, selected, engine), BorderLayout.NORTH);
        content.add(scroll(cards, BG), BorderLayout.CENTER);
        progress.setStringPainted(true);
        progress.setUI(new BasicProgressBarUI() {
            @Override protected Color getSelectionForeground() { return SIDE; }
            @Override protected Color getSelectionBackground() { return FG; }
        });
        progress.setBorderPainted(false);
        progress.setFont(font(13, true));
        progress.setForeground(MINT);
        progress.setBackground(PANEL);
        progress.getAccessibleContext().setAccessibleName("Model progress");
        progress.setPreferredSize(new Dimension(400, 22));
        progress.setVisible(false);
        close.setPreferredSize(new Dimension(104, 40));
        content.add(line(stack(5, status, progress), close, 10), BorderLayout.SOUTH);
        key(content, JComponent.WHEN_IN_FOCUSED_WINDOW, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                "dismiss", () -> stop(false));
    }

    private void show(Component parent) {
        Window owner = parent instanceof Window ? (Window)parent : SwingUtilities.getWindowAncestor(parent);
        dialog = new JDialog(owner, "Trinity  ·  Local models", Dialog.ModalityType.MODELESS);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) { stop(true); }
            @Override public void windowClosed(WindowEvent event) {
                closing = true;
                if (task != null) task.pause();
                if (current == ModelLibraryWindow.this) current = null;
            }
        });
        dialog.setContentPane(content);
        Dimension screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds().getSize();
        dialog.setMinimumSize(new Dimension(Math.min(682, screen.width), Math.min(380, screen.height)));
        dialog.setSize(Math.min(808, screen.width), Math.min(656, screen.height));
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
        scan(false);
    }

    private void stop(boolean windowClose) {
        if (task == null) {
            closing = true;
            dialog.dispose();
            return;
        }
        closing |= windowClose;
        if (transfer) task.pause();
        else task.cancel();
        close.setEnabled(false);
        info(transfer ? "Saving progress…" : "Cancelling…", false);
    }

    private static String gb(long size) { return String.format(Locale.ROOT, "%.2f GB", size / 1e9); }
    private static String percent(long size, long total) {
        return (size > 0 && size < total / 100 ? "<1" : Long.toString(size * 100 / total)) + "%";
    }
    private void info(String text, boolean error) {
        status.setText(text);
        status.setToolTipText(text);
        status.setForeground(error ? WARN : MINT);
    }
    private void launch(String url) {
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws Exception {
                if (url == null) {
                    if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
                    Desktop.getDesktop().open(folder.toFile());
                } else Desktop.getDesktop().browse(URI.create(url));
                return null;
            }
            @Override protected void done() {
                try { get(); }
                catch (Exception failure) {
                    if (!closing && task == null) info(url == null ? "Couldn’t open the model folder. Refresh and try again."
                            : "Couldn’t open the browser. See MODELS.md for the link.", true);
                }
            }
        }.execute();
    }
    private void disableActions() {
        rescan.setEnabled(false);
        for (JButton action : actions) action.setEnabled(false);
    }
    void scan(boolean manual) {
        if (closing || scanning || task != null) return;
        scanning = true;
        disableActions();
        if (manual) info("Checking local files…", false);
        new SwingWorker<Inventory, Void>() {
            @Override protected Inventory doInBackground() throws Exception { return new Inventory(folder); }
            @Override protected void done() {
                if (closing) return;
                scanning = false;
                rescan.setEnabled(true);
                try {
                    draw(get());
                    if (manual) {
                        info("Model list refreshed. Verify checks the full file offline.", false);
                        if (refresh != null) refresh.run();
                    }
                } catch (Exception failure) {
                    selected.setText("Model folder unavailable");
                    available.setText(" ");
                    reveal.setEnabled(false);
                    info("Check the model drive and folder permissions, then refresh.", true);
                }
            }
        }.execute();
    }
    private JButton link(String title, String url, Entry entry) {
        JButton button = button(title, false, () -> launch(url));
        button.setFont(font(13, true));
        button.setForeground(MINT);
        button.setBorder(inset(4, 9));
        button.setToolTipText(url);
        button.getAccessibleContext().setAccessibleName(title + " for " + entry.name + " in browser");
        return button;
    }
    private String detail(Item item) {
        if (item.issue != null) return item.issue;
        if (item.file != null) {
            if (ModelLibraryTransfer.sameFile(invalid.get(item.entry), item.file)) return "Checksum failed";
            if (ModelLibraryTransfer.sameFile(verified.get(item.entry), item.file)) return "SHA-256 verified";
            return "On disk";
        }
        long bytes = item.partial.offset;
        if (bytes == item.entry.size) return "Ready to verify";
        return bytes == 0 ? "Not installed" : percent(bytes, item.entry.size) + " saved";
    }
    void draw(Inventory inventory) {
        cards.removeAll();
        actions.clear();
        reveal.setEnabled(inventory.folderExists);
        available.setText(gb(inventory.free) + " free");
        engine.setForeground(inventory.engine ? SOFT : WARN);
        engine.setText(inventory.engine ? "Engine files found   ·   Changes apply to new Local AI renders."
                : "Engine missing   ·   Run Install Local AI v" + Trinity.VERSION + ".cmd in the Trinity folder.");
        for (Item item : inventory.items) {
            Entry entry = item.entry;
            boolean chosen = inventory.selected == entry;
            if (chosen) selected.setText("Selected   /   " + entry.name + "   ·   " + detail(item));
            cards.add(card(item, chosen, inventory.free));
        }
        cards.revalidate();
        cards.repaint();
    }
    private JPanel card(Item item, boolean chosen, long free) {
        Entry entry = item.entry;
        boolean saved = item.partial != null && item.partial.offset > 0;
        boolean low = item.partial != null && free < item.partial.needed;
        boolean failed = ModelLibraryTransfer.sameFile(invalid.get(entry), item.file);
        boolean check = item.file != null && (chosen || failed);
        String title = item.issue != null ? "Unavailable" : item.file != null ? (check ? "Verify" : "Use")
                : low ? "Low space" : !saved ? "Download" : item.partial.offset == entry.size ? "Finish" : "Resume";
        JButton action = button(title, !check, () -> start(item, check, false));
        action.setPreferredSize(new Dimension(128, 38));
        action.setEnabled(item.issue == null && !low);
        String hint = low ? "This transfer needs " + gb(item.partial.needed) + " free."
                : failed || item.issue != null ? "Move the affected file aside, then refresh."
                : check ? "Check the full SHA-256 fingerprint offline."
                : item.file != null ? "Verify, then select for new renders."
                : item.partial.offset == entry.size ? "Verify and install the saved file offline." : entry.file;
        action.setToolTipText(hint);
        action.getAccessibleContext().setAccessibleName(title + " " + entry.name);
        actions.add(action);
        JPanel controls = panel(new GridBagLayout());
        if (saved) {
            JButton discard = button("Discard", false, () -> start(item, false, true));
            discard.setPreferredSize(new Dimension(128, 29));
            discard.setFont(font(13, true));
            discard.getAccessibleContext().setAccessibleName("Discard saved download for " + entry.name);
            actions.add(discard);
            controls.add(stack(6, action, discard));
        } else controls.add(action);

        JPanel card = surface(new BorderLayout(10, 0), chosen ? SEL : SIDE, 12);
        boolean attention = item.issue != null || failed || low || chosen && item.file == null;
        String state = low && item.issue == null ? "Needs " + gb(item.partial.needed) + " free" : detail(item);
        JLabel summary = label(gb(entry.size) + "   ·   " + state, 13, attention ? WARN : MINT, true);
        summary.setToolTipText(hint);
        JLabel name = label(entry.name, 17, FG, true);
        name.setToolTipText(entry.file);
        JLabel description = note(entry.description + "   ·   " + entry.file);
        description.setToolTipText(entry.file);
        JPanel details = panel(new GridBagLayout());
        GridBagConstraints fill = new GridBagConstraints();
        fill.fill = GridBagConstraints.HORIZONTAL;
        fill.weightx = 1;
        details.add(stack(5, name, description, row(4, summary, link("Source", entry.source(), entry),
                link(entry.terms(), entry.license, entry))), fill);
        card.add(details, BorderLayout.CENTER);
        card.add(controls, BorderLayout.EAST);
        return card;
    }
    private boolean confirm(Item item, boolean discard) {
        if (item.partial == null) return true;
        long remaining = item.entry.size - item.partial.offset;
        if (!discard && remaining == 0) return true;
        String text = discard ? "Discard the saved portion of " + item.entry.name + "?\nInstalled models will be kept."
                : "Download " + item.entry.name + " from Hugging Face?\n" + gb(remaining) +
                " remaining. Review the model’s terms first.\nYou can pause and resume from this library.";
        return JOptionPane.showConfirmDialog(dialog, text, "Trinity  ·  " +
                (discard ? "Discard saved download" : "Download model"), JOptionPane.OK_CANCEL_OPTION)
                == JOptionPane.OK_OPTION;
    }

    private void start(Item item, boolean check, boolean discard) {
        if (task != null || scanning || closing || !confirm(item, discard)) return;
        Entry entry = item.entry;
        ModelLibraryTransfer worker = new ModelLibraryTransfer();
        task = worker;
        transfer = item.partial != null && !discard;
        disableActions();
        close.setText(transfer ? "Pause" : "Cancel");
        close.setEnabled(!discard);
        progress.setValue(0);
        progress.setString("Starting…");
        progress.setVisible(!discard);
        info(entry.name + (transfer ? "   ·   Closing this window pauses the transfer." : ""), false);
        new SwingWorker<String, Void>() {
            private Phase previous;
            private long last;
            private boolean failed, badFile, success;
            private void report(Phase phase, long bytes) {
                long now = System.nanoTime();
                if (phase == previous && bytes != entry.size && now - last < 120_000_000) return;
                last = now;
                previous = phase;
                SwingUtilities.invokeLater(() -> {
                    if (closing || task != worker || !close.isEnabled()) return;
                    long total = phase == Phase.RESTORING ? item.partial.offset : entry.size;
                    String stage = phase == Phase.VERIFYING ? "Verifying" :
                            phase == Phase.RESTORING ? "Restoring" : "Downloading";
                    progress.setValue((int)(bytes * 1000 / total));
                    progress.setString(stage + "   " + percent(bytes, total) + "   ·   " + gb(bytes) + " / " + gb(total));
                });
            }
            @Override protected String doInBackground() {
                try {
                    if (discard) {
                        ModelLibraryTransfer.discard(folder, entry, item.partial);
                        return "Saved download discarded. Installed models are unchanged.";
                    }
                    if (transfer) worker.installConfirmed(folder, entry, this::report, item.partial);
                    else if (check) worker.verify(folder.resolve(entry.file), entry, this::report);
                    else ModelLibrary.select(folder, entry, worker, this::report);
                    success = true;
                    boolean active = ModelLibrary.selected(folder.resolve(ModelLibrary.ENTRIES.get(0).file))
                            .equals(folder.resolve(entry.file));
                    return entry.name + " verified." + (active ? " Selected for new renders." : " Choose Use to switch.");
                } catch (CancellationException cancelled) {
                    return worker.paused() ? "Paused. Any saved progress appears in the model list." : "Cancelled. Selection unchanged.";
                } catch (ModelLibraryTransfer.Failure failure) {
                    badFile = failure instanceof ModelLibraryTransfer.InvalidFile;
                    failed = true;
                    return failure.getMessage();
                } catch (Exception failure) {
                    failed = true;
                    return "Couldn’t access the model. Check storage and folder permissions.";
                }
            }
            @Override protected void done() {
                task = null;
                if (closing) { dialog.dispose(); return; }
                close.setText("Close");
                close.setEnabled(true);
                progress.setVisible(false);
                try { info(get(), failed); }
                catch (Exception failure) { info("Couldn’t finish. Please try again.", true); }
                if (success) {
                    invalid.remove(entry);
                    verified.put(entry, worker.verified());
                } else if (badFile) {
                    verified.remove(entry);
                    invalid.put(entry, item.file);
                }
                scan(false);
                if (success && refresh != null) refresh.run();
            }
        }.execute();
    }
}
