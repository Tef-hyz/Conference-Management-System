package com.conference.ui.swing;

import com.conference.controller.DesktopController.AuthorPaper;
import com.conference.controller.DesktopController.AuthorWorkspace;
import com.conference.controller.DesktopController.Role;
import com.conference.model.ConferencePhase;
import com.conference.model.Paper;
import com.conference.model.PaperStatus;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.nio.file.Path;
import java.util.List;

import static com.conference.ui.swing.Ui.*;

final class AuthorView {
    private final SwingApp app;

    AuthorView(SwingApp app) { this.app = app; }

    void show() {
        app.fetch(() -> app.controller().authorWorkspace(app.session()), this::workspace);
    }

    private void workspace(AuthorWorkspace data) {
        JPanel body = layout(new BorderLayout(0, 14));
        JPanel metrics = layout(new GridLayout(1, 3, 12, 0));
        metrics.add(metric(String.valueOf(data.papers().size()), "My papers"));
        metrics.add(metric(String.valueOf(data.papers().stream().filter(p -> p.status() == PaperStatus.UNDER_REVIEW).count()),
                "Under review"));
        metrics.add(metric(String.valueOf(data.papers().stream().filter(AuthorPaper::hasFeedback).count()), "Decisions published"));
        body.add(metrics, BorderLayout.NORTH);

        var table = new DataTable<>(data.papers(), List.of(
                new Column<>("Paper ID", 76, AuthorPaper::id),
                new Column<>("Title", 430, AuthorPaper::title),
                new Column<>("Status", 131, PaperStatus.class, AuthorPaper::status),
                new Column<>("Topics", 205, p -> join(p.topics()))));
        JButton newPaper = primary("New submission", () -> submit(data.institution()));
        newPaper.setEnabled(data.phase() == ConferencePhase.SUBMISSION);
        if (!newPaper.isEnabled()) newPaper.setToolTipText("Submissions are open during the Submission phase.");
        JButton details = secondary("Open paper", () -> details(table.selected(), data.phase()));
        details.setEnabled(false);
        table.getSelectionModel().addListSelectionListener(e -> details.setEnabled(table.selected() != null));
        table.onOpen(details::doClick);

        JPanel ledger = layout(new BorderLayout(0, 10));
        JPanel toolbar = layout(new BorderLayout());
        toolbar.add(label("Submission record", 16, Font.BOLD, INK), BorderLayout.WEST);
        toolbar.add(actions(details, newPaper), BorderLayout.EAST);
        ledger.add(toolbar, BorderLayout.NORTH);
        ledger.add(table.body("Your papers and co-authored submissions will appear here."));
        body.add(ledger);
        app.workspace(SwingApp.Page.AUTHOR, "My papers", "Manage your submissions and read published feedback.", data.phase(), body);
    }

    private void submit(String institution) {
        SwingApp.Form form = app.form("New submission", "Enter the manuscript details and any registered co-authors.");
        JTextField title = input("");
        JTextArea abstractText = area("", 5, true);
        JTextField topics = input("");
        JTextField institutions = input(institution);
        JTextField coauthors = input("");
        ManuscriptPicker manuscript = new ManuscriptPicker();
        form.add("Paper title", title);
        form.add("Manuscript file (optional)", manuscript);
        form.add("Abstract", scroll(abstractText));
        form.add("Topics (comma-separated)", topics);
        form.add("Institutions (comma-separated)", institutions);
        form.add("Co-author user IDs (optional, in author order)", coauthors);
        form.submit("Submit paper", () -> {
            String name = Paper.validateTitle(title.getText());
            String description = abstractText.getText();
            List<String> subject = csv(topics.getText()), affiliations = csv(institutions.getText());
            List<String> authors = csv(coauthors.getText());
            Path file = manuscript.selected;
            return () -> app.controller().submitPaper(app.session(), name, description, subject, affiliations, authors, file);
        }, id -> {
            app.notify(id + " submitted successfully.");
            show();
        });
        form.show();
    }

    private static final class ManuscriptPicker extends JPanel {
        private final JTextField filename = input("No file selected");
        private final JButton clear = secondary("Remove", () -> setSelected(null));
        private Path selected;

        ManuscriptPicker() {
            super(new BorderLayout(0, 4));
            setOpaque(false);
            filename.setColumns(12);
            filename.setEditable(false);
            filename.getAccessibleContext().setAccessibleName("Selected manuscript file");
            clear.setEnabled(false);
            JButton browse = secondary("Choose file…", this::chooseFile);
            JPanel selection = Ui.layout(new BorderLayout(8, 0));
            selection.add(filename);
            selection.add(actions(browse, clear), BorderLayout.EAST);
            add(selection, BorderLayout.NORTH);
            JPanel help = box(BoxLayout.Y_AXIS);
            help.add(label("PDF, DOCX or DOC · Up to 20 MiB", 12, Font.PLAIN, MUTED));
            help.add(label("Assigned reviewers receive this copy. Remove identifying details and metadata.", 12, Font.PLAIN, MUTED));
            add(help, BorderLayout.CENTER);
        }

        private void chooseFile() {
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle("Choose manuscript");
            chooser.setFileFilter(new FileNameExtensionFilter("Word and PDF manuscripts", "docx", "doc", "pdf"));
            chooser.setAcceptAllFileFilterUsed(false);
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION)
                setSelected(chooser.getSelectedFile().toPath());
        }

        private void setSelected(Path path) {
            selected = path;
            String name = path == null ? null : path.getFileName().toString();
            filename.setText(name == null ? "No file selected" : name);
            filename.setCaretPosition(0);
            filename.setToolTipText(name);
            clear.setEnabled(path != null);
        }
    }

    private void details(AuthorPaper paper, ConferencePhase phase) {
        if (paper == null) return;
        if (paper.hasFeedback()) {
            app.fetch(() -> app.controller().feedback(app.session(), paper.id()),
                    feedback -> detailPage(paper, phase, feedback));
        } else detailPage(paper, phase, List.of());
    }

    private void detailPage(AuthorPaper paper, ConferencePhase phase, List<String> feedback) {
        JPanel body = layout(new BorderLayout(0, 12));
        JButton withdraw = danger("Withdraw paper", () -> {
            if (app.confirm("Withdraw " + paper.id() + "?", "Withdraw this submission and release its reviewer assignments?")) {
                app.change(() -> app.controller().withdraw(app.session(), paper.id()),
                        paper.id() + " was withdrawn.", this::show);
            }
        });
        withdraw.setEnabled(paper.canWithdraw());
        if (!withdraw.isEnabled()) withdraw.setToolTipText("The first author may withdraw an active paper before Decision.");
        body.add(actions(secondary("Back to my papers", this::show), withdraw,
                app.manuscriptButton(Role.AUTHOR, paper.id(), paper.manuscriptFormat())), BorderLayout.NORTH);

        JPanel cards = layout(new GridLayout(1, 2, 12, 0));
        cards.add(detailCard("Manuscript", paper.title() + "\n\n" + paper.abstractText() + "\n\nTopics\n"
                + join(paper.topics()) + "\n\nAuthors in submission order\n" + join(paper.authors())
                + "\n\nInstitutions\n" + join(paper.institutions())));
        String text = feedback.isEmpty() ? "Anonymous comments become available after the Chair publishes a decision."
                : String.join("\n\n", feedback);
        cards.add(detailCard("Anonymous feedback", text));
        body.add(cards, BorderLayout.CENTER);
        app.workspace(SwingApp.Page.AUTHOR, paper.id() + " · " + pretty(paper.status()),
                "Submission details and editorial feedback", phase, body);
    }
}
