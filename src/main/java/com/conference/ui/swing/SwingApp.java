package com.conference.ui.swing;

import com.conference.controller.DesktopController;
import com.conference.controller.DesktopController.Role;
import com.conference.controller.DesktopController.Session;
import com.conference.model.ConferencePhase;
import com.conference.model.Manuscript;
import com.conference.persistence.StorageException;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import static com.conference.ui.swing.Ui.*;

public final class SwingApp {
    public static final String TITLE = "Conference Management System";
    private static final Logger LOG = Logger.getLogger(SwingApp.class.getName());
    private final DesktopController controller;
    private final JFrame frame;
    private final JPanel busyPane;
    private Session session;
    private String notice = " ";
    private JLabel banner;
    private boolean busy;

    enum Page {
        AUTHOR(Role.AUTHOR, "My papers"),
        ASSIGNMENTS(Role.REVIEWER, "Assigned papers"),
        SUBMITTED(Role.REVIEWER, "Submitted reviews"),
        EXPERTISE(Role.REVIEWER, "Expertise & conflicts"),
        PAPERS(Role.CHAIR, "All papers"),
        PROGRESS(Role.CHAIR, "Review progress"),
        SETTINGS(Role.CHAIR, "Conference settings"),
        AUDIT(Role.CHAIR, "Audit log");

        final Role role;
        final String label;
        Page(Role role, String label) { this.role = role; this.label = label; }
    }

    public SwingApp(DesktopController controller, Runnable onClose) {
        this.controller = controller;
        install();
        frame = new JFrame(TITLE);
        busyPane = busyPane();
        frame.setGlassPane(busyPane);
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { close(); }
            @Override public void windowClosed(WindowEvent e) { onClose.run(); }
        });
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        frame.setMinimumSize(new Dimension(Math.min(920, screen.width), Math.min(620, screen.height)));
        frame.setSize(Math.min(1220, screen.width), Math.min(780, screen.height));
        frame.setLocationRelativeTo(null);
    }

    public void open() {
        new AuthView(this).show("");
        frame.setVisible(true);
    }

    DesktopController controller() { return controller; }

    Session session() { return session; }

    JFrame frame() { return frame; }

    void signedIn(Session authenticated) {
        session = authenticated;
        notify("Signed in as " + authenticated.name() + ".");
        openRole(authenticated.roles().get(0));
    }

    void openRole(Role role) {
        openPage(switch (role) {
            case AUTHOR -> Page.AUTHOR;
            case REVIEWER -> Page.ASSIGNMENTS;
            case CHAIR -> Page.PAPERS;
        });
    }

    void openPage(Page page) {
        if (busy) return;
        switch (page.role) {
            case AUTHOR -> new AuthorView(this).show();
            case REVIEWER -> new ReviewerView(this).show(page);
            case CHAIR -> new ChairView(this).show(page);
        }
    }

    void signOut() {
        Session current = session;
        fetch(() -> { controller.signOut(current); return null; }, ignored -> {
            session = null;
            notice = " ";
            new AuthView(this).show("");
        });
    }

    void close() {
        if (!busy) frame.dispose();
    }

    void showContent(JComponent content) {
        frame.getRootPane().setDefaultButton(null);
        frame.setContentPane(content);
        frame.revalidate();
        frame.repaint();
    }

    void workspace(Page page, String title, String description, ConferencePhase phase, JComponent body) {
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(BACKGROUND);
        root.add(sidebar(page), BorderLayout.WEST);

        JPanel content = layout(new BorderLayout(0, 16));
        padding(content, 23, 24, 14, 24);
        JPanel header = layout(new BorderLayout(0, 3));
        JPanel top = layout(new BorderLayout());
        top.add(label(page.role + " workspace", 13, Font.BOLD, GREEN), BorderLayout.WEST);
        top.add(phaseBar(phase), BorderLayout.EAST);
        header.add(top, BorderLayout.NORTH);
        header.add(heading(title, 35), BorderLayout.CENTER);
        header.add(label(description, 14, Font.PLAIN, MUTED), BorderLayout.SOUTH);
        content.add(header, BorderLayout.NORTH);
        content.add(body, BorderLayout.CENTER);
        banner = label(notice, 13, Font.PLAIN, GREEN);
        banner.setToolTipText(notice.isBlank() ? null : notice);
        padding(banner, 4, 1, 0, 1);
        content.add(banner, BorderLayout.SOUTH);
        root.add(content, BorderLayout.CENTER);
        showContent(root);
    }

    static JLabel appTitle(int size) {
        JLabel title = heading("<html>Conference<br>Management System</html>", size);
        title.setForeground(WHITE);
        title.getAccessibleContext().setAccessibleName(TITLE);
        return title;
    }

    private JPanel sidebar(Page page) {
        JPanel bar = new JPanel(new BorderLayout());
        bar.setPreferredSize(new Dimension(208, 0));
        bar.setBackground(NAVY);
        padding(bar, 23, 16, 13, 16);
        JPanel nav = box(BoxLayout.Y_AXIS);
        nav.add(appTitle(18));
        nav.add(Box.createVerticalStrut(30));
        for (Page option : Page.values()) {
            if (option.role == page.role) {
                JButton button = nav(option.label, option == page, () -> openPage(option));
                button.setAlignmentX(Component.LEFT_ALIGNMENT);
                nav.add(button);
                nav.add(Box.createVerticalStrut(4));
            }
        }
        bar.add(nav, BorderLayout.NORTH);
        JPanel account = box(BoxLayout.Y_AXIS);
        JLabel name = label(session.name(), 14, Font.BOLD, WHITE);
        name.setMaximumSize(new Dimension(176, 23));
        name.setToolTipText(session.name());
        account.add(name);
        account.add(label(session.id(), 12, Font.PLAIN, NAV_TEXT));
        account.add(Box.createVerticalStrut(10));
        if (session.roles().size() > 1) {
            JComboBox<Role> roles = new JComboBox<>(session.roles().toArray(Role[]::new));
            roles.setSelectedItem(page.role);
            roles.setToolTipText("Switch workspace role");
            roles.getAccessibleContext().setAccessibleName("Switch workspace role");
            roles.addActionListener(e -> {
                Role selected = (Role) roles.getSelectedItem();
                if (selected != page.role) openRole(selected);
            });
            roles.setAlignmentX(Component.LEFT_ALIGNMENT);
            roles.setMaximumSize(new Dimension(176, 34));
            account.add(roles);
            account.add(Box.createVerticalStrut(8));
        }
        account.add(nav("Sign out", false, this::signOut));
        account.add(nav("Exit", false, this::close));
        bar.add(account, BorderLayout.SOUTH);
        return bar;
    }

    JButton manuscriptButton(Role role, String paperId, Manuscript.Format format) {
        String title = format == null ? "No manuscript file" : "Save manuscript (" + format + ")";
        JButton button = secondary(title, () -> saveManuscript(role, paperId, format));
        button.setEnabled(format != null);
        return button;
    }

    private void saveManuscript(Role role, String paperId, Manuscript.Format format) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Save manuscript");
        chooser.setFileFilter(new FileNameExtensionFilter(format + " files", format.extension()));
        chooser.setSelectedFile(new File(format.filename(paperId)));
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        Path destination = chooser.getSelectedFile().toPath();
        String suffix = "." + format.extension();
        if (!destination.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(suffix))
            destination = destination.resolveSibling(destination.getFileName() + suffix);
        boolean replace = Files.exists(destination);
        if (replace && !confirm("Replace manuscript?", "Replace the existing file at the selected location?")) return;
        Path target = destination;
        Session current = session;
        fetch(() -> {
            controller.exportManuscript(current, role, paperId, target, replace);
            return target.getFileName();
        }, name -> notify("Manuscript saved as " + name + "."));
    }

    void notify(String message) {
        notice = message;
        if (banner != null) {
            banner.setText(message);
            banner.setToolTipText(message);
        }
    }

    boolean confirm(String title, String text) {
        return JOptionPane.showConfirmDialog(frame, text, title, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE) == JOptionPane.OK_OPTION;
    }

    <T> void fetch(Callable<T> task, Consumer<T> success) {
        run(task, success, failure -> JOptionPane.showMessageDialog(frame, errorMessage(failure),
                TITLE, JOptionPane.WARNING_MESSAGE));
    }

    void change(Runnable task, String success, Runnable refresh) {
        fetch(() -> { task.run(); return null; }, ignored -> {
            notify(success);
            refresh.run();
        });
    }

    private <T> void run(Callable<T> task, Consumer<T> success, Consumer<Throwable> failure) {
        if (busy) return;
        busy = true;
        Component previousFocus = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        busyPane.setVisible(true);
        if (previousFocus != null && SwingUtilities.getWindowAncestor(previousFocus) == frame)
            busyPane.requestFocusInWindow();
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return task.call(); }

            @Override protected void done() {
                busy = false;
                busyPane.setVisible(false);
                if (previousFocus != null && previousFocus.isShowing()) previousFocus.requestFocusInWindow();
                try {
                    success.accept(get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    failure.accept(e);
                } catch (ExecutionException e) {
                    failure.accept(e.getCause());
                }
            }
        }.execute();
    }

    private JPanel busyPane() {
        JPanel panel = new JPanel(new GridBagLayout()) {
            @Override protected void paintComponent(Graphics g) {
                g.setColor(new Color(18, 43, 52, 85));
                g.fillRect(0, 0, getWidth(), getHeight());
            }
        };
        panel.setOpaque(false);
        panel.setFocusable(true);
        panel.setFocusTraversalKeysEnabled(false);
        panel.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        panel.addMouseListener(new java.awt.event.MouseAdapter() { });
        JPanel card = card(new BorderLayout(0, 12), 20);
        card.add(label("Working with the conference database…", 14, Font.BOLD, INK), BorderLayout.NORTH);
        JProgressBar progress = new JProgressBar();
        progress.setForeground(GREEN);
        progress.setIndeterminate(true);
        card.add(progress);
        panel.add(card);
        return panel;
    }

    private static String errorMessage(Throwable failure) {
        if (failure instanceof StorageException) {
            LOG.log(Level.WARNING, "Conference database operation failed", failure);
            return "Database operation failed. " + failure.getMessage();
        }
        if (failure instanceof IllegalArgumentException || failure instanceof IllegalStateException)
            return failure.getMessage();
        LOG.log(Level.SEVERE, "Unexpected desktop operation failure", failure);
        return "The operation could not be completed. See the application log for details.";
    }

    Form form(String title, String description) { return new Form(title, description); }

    final class Form {
        private final JDialog dialog;
        private final JPanel fields = box(BoxLayout.Y_AXIS);
        private final JPanel buttons = layout(new FlowLayout(FlowLayout.TRAILING, 8, 0));
        private final JLabel error = label(" ", 13, Font.BOLD, RED);
        private final JButton cancel;
        private JButton save;
        private boolean saving;

        Form(String title, String description) {
            dialog = new JDialog(frame, title, true);
            dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            dialog.addWindowListener(new WindowAdapter() {
                @Override public void windowClosing(WindowEvent e) { cancel(); }
            });
            dialog.getRootPane().registerKeyboardAction(e -> cancel(),
                    KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
            JPanel content = new JPanel(new BorderLayout(0, 13));
            content.setBackground(WHITE);
            padding(content, 20, 24, 18, 24);
            JPanel header = layout(new BorderLayout(0, 4));
            header.add(heading(title, 29), BorderLayout.NORTH);
            header.add(label(description, 13, Font.PLAIN, MUTED), BorderLayout.CENTER);
            content.add(header, BorderLayout.NORTH);
            JScrollPane scroll = new JScrollPane(fields);
            scroll.setBorder(new EmptyBorder(0, 0, 0, 3));
            scroll.getViewport().setBackground(WHITE);
            scroll.getVerticalScrollBar().setUnitIncrement(16);
            scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            content.add(scroll);
            JPanel footer = layout(new BorderLayout(0, 8));
            error.setPreferredSize(new Dimension(0, 22));
            footer.add(error, BorderLayout.NORTH);
            cancel = secondary("Cancel", this::cancel);
            buttons.add(cancel);
            footer.add(buttons);
            content.add(footer, BorderLayout.SOUTH);
            dialog.setContentPane(content);
        }

        void add(String name, JComponent component) { add(formField(name, component)); }

        void add(JComponent component) {
            component.setAlignmentX(Component.LEFT_ALIGNMENT);
            Dimension size = component.getPreferredSize();
            component.setMaximumSize(new Dimension(Integer.MAX_VALUE, size.height));
            fields.add(component);
            fields.add(Box.createVerticalStrut(10));
        }

        <T> void submit(String label, Supplier<Callable<T>> prepare, Consumer<T> after) {
            save = primary(label, () -> {
                if (saving || busy) return;
                Callable<T> task;
                try { task = prepare.get(); }
                catch (IllegalArgumentException e) { showError(e.getMessage()); return; }
                setSaving(true);
                error.setForeground(GREEN);
                error.setText("Saving…");
                run(task, result -> {
                    dialog.dispose();
                    after.accept(result);
                }, failure -> {
                    setSaving(false);
                    showError(errorMessage(failure));
                });
            });
            buttons.add(save);
            dialog.getRootPane().setDefaultButton(save);
        }

        private void setSaving(boolean saving) {
            this.saving = saving;
            cancel.setEnabled(!saving);
            save.setEnabled(!saving);
        }

        private void showError(String message) {
            error.setForeground(RED);
            error.setText(message);
            error.setToolTipText(message);
        }

        private void cancel() {
            if (!saving) dialog.dispose();
        }

        void show() {
            dialog.pack();
            dialog.setSize(Math.min(610, frame.getWidth() - 40),
                    Math.min(Math.max(235, dialog.getHeight()), frame.getHeight() - 65));
            dialog.setLocationRelativeTo(frame);
            dialog.setVisible(true);
        }
    }
}
