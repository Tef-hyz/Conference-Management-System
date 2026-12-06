package com.conference.ui.swing;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Arc2D;
import java.util.List;

import static com.conference.ui.swing.Ui.*;

final class AuthView {
    private final SwingApp app;

    AuthView(SwingApp app) { this.app = app; }

    void show(String identity) {
        JPanel root = new JPanel(new GridLayout(1, 2));
        root.setBackground(BACKGROUND);
        root.add(hero());
        JPanel right = layout(new BorderLayout());
        JPanel centered = layout(new GridBagLayout());
        JPanel form = box(BoxLayout.Y_AXIS);
        JLabel title = heading("Sign in", 44);
        JLabel description = label("Use your user ID or email to open your workspace.", 14, Font.PLAIN, MUTED);
        form.add(title);
        form.add(Box.createVerticalStrut(4));
        form.add(description);
        form.add(Box.createVerticalStrut(25));

        JTextField user = input(identity);
        JPasswordField password = password();
        form.add(formField("User ID or email", user));
        form.add(Box.createVerticalStrut(12));
        form.add(formField("Password", password));
        form.add(Box.createVerticalStrut(18));

        JButton signIn = primary("Sign in", () -> {
            String enteredUser = user.getText();
            char[] secret = password.getPassword();
            String enteredPassword = new String(secret);
            java.util.Arrays.fill(secret, '\0');
            app.fetch(() -> app.controller().login(enteredUser, enteredPassword), app::signedIn);
        });
        user.addActionListener(e -> password.requestFocusInWindow());
        password.addActionListener(e -> signIn.doClick());
        JPanel buttons = actions(signIn, secondary("Create account", this::register));
        buttons.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(buttons);
        centered.add(form);
        right.add(centered);
        JPanel footer = layout(new FlowLayout(FlowLayout.TRAILING));
        padding(footer, 0, 0, 12, 16);
        footer.add(secondary("Exit", app::close));
        right.add(footer, BorderLayout.SOUTH);
        root.add(right);
        app.showContent(root);
        app.frame().getRootPane().setDefaultButton(signIn);
        SwingUtilities.invokeLater(() -> user.requestFocusInWindow());
    }

    private JPanel hero() {
        JPanel hero = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setPaint(new GradientPaint(0, 0, NAVY, getWidth(), getHeight(), new Color(10, 82, 77)));
                g.fillRect(0, 0, getWidth(), getHeight());
                double radius = Math.min(getHeight(), getWidth()) * 0.74;
                g.setStroke(new BasicStroke(1.2f));
                for (int i = 0; i < 11; i++) {
                    double x = getWidth() * 0.24 + i * 12;
                    double y = getHeight() * 0.51 + i * 8;
                    g.setColor(new Color(162, 219, 192, 55 + i * 4));
                    g.draw(new Arc2D.Double(x, y, radius * 2, radius * 1.44, 19, 254, Arc2D.OPEN));
                }
                g.setColor(new Color(204, 227, 176));
                double x = getWidth() * 0.69;
                double y = getHeight() * 0.69;
                g.fill(new java.awt.geom.Ellipse2D.Double(x, y, 12, 12));
                g.dispose();
            }
        };
        padding(hero, 36, 42, 30, 28);
        JPanel copy = box(BoxLayout.Y_AXIS);
        copy.add(SwingApp.appTitle(40));
        copy.add(Box.createVerticalStrut(12));
        copy.add(label("Submission  /  Peer review  /  Decisions", 15, Font.PLAIN, NAV_TEXT));
        JPanel center = layout(new GridBagLayout());
        GridBagConstraints position = new GridBagConstraints();
        position.weightx = 1;
        position.anchor = GridBagConstraints.WEST;
        position.insets = new Insets(0, 0, 106, 0);
        center.add(copy, position);
        hero.add(center);
        return hero;
    }

    private void register() {
        SwingApp.Form form = app.form("Create an account", "Choose Author, Reviewer, or both.");
        JTextField name = input("");
        JTextField email = input("");
        JTextField institution = input("");
        JPasswordField secret = password();
        JCheckBox author = check("Author", true);
        JCheckBox reviewer = check("Reviewer", false);
        JTextField expertise = input("");
        expertise.setEnabled(false);
        reviewer.addActionListener(e -> expertise.setEnabled(reviewer.isSelected()));
        form.add("Full name", name);
        form.add("Email", email);
        form.add("Institution", institution);
        form.add("Password", secret);
        form.add("Roles", actions(author, reviewer));
        form.add("Reviewer expertise (comma-separated)", expertise);
        form.submit("Create account", () -> {
            String fullName = name.getText(), address = email.getText(), affiliation = institution.getText();
            char[] chars = secret.getPassword();
            String password = new String(chars);
            java.util.Arrays.fill(chars, '\0');
            boolean isAuthor = author.isSelected(), isReviewer = reviewer.isSelected();
            List<String> topics = csv(expertise.getText());
            return () -> app.controller().register(fullName, address, affiliation, password, isAuthor, isReviewer, topics);
        }, id -> {
            show(id);
            JOptionPane.showMessageDialog(app.frame(), "Your account is ready. Sign in as " + id + ".",
                    "Account created", JOptionPane.INFORMATION_MESSAGE);
        });
        form.show();
    }
}
