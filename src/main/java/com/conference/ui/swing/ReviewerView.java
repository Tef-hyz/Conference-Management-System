package com.conference.ui.swing;

import com.conference.controller.DesktopController.ReviewerPaper;
import com.conference.controller.DesktopController.Role;
import com.conference.controller.DesktopController.ReviewerWorkspace;
import com.conference.controller.DesktopController.SubmittedReview;
import com.conference.model.AnonymousPaperView;
import com.conference.model.ConferencePhase;

import javax.swing.*;
import java.awt.*;
import java.util.List;

import static com.conference.ui.swing.SwingApp.Page;
import static com.conference.ui.swing.Ui.*;

final class ReviewerView {
    private final SwingApp app;

    ReviewerView(SwingApp app) { this.app = app; }

    void show(Page page) {
        app.fetch(() -> app.controller().reviewerWorkspace(app.session()), workspace -> {
            if (page == Page.EXPERTISE) expertise(workspace);
            else papers(page, workspace);
        });
    }

    private void papers(Page page, ReviewerWorkspace data) {
        boolean showSubmitted = page == Page.SUBMITTED;
        List<ReviewerPaper> rows = showSubmitted
                ? data.assignments().stream().filter(row -> row.review() != null).toList() : data.assignments();
        List<Column<ReviewerPaper>> columns = showSubmitted ? List.of(
                new Column<>("Paper ID", 76, p -> p.paper().getPaperId()),
                new Column<>("Title", 400, p -> p.paper().getTitle()),
                new Column<>("Score", 100, Integer.class, p -> p.review().score()),
                new Column<>("Confidence", 110, Integer.class, p -> p.review().confidence())) : List.of(
                new Column<>("Paper ID", 76, p -> p.paper().getPaperId()),
                new Column<>("Title", 425, p -> p.paper().getTitle()),
                new Column<>("Topics", 205, p -> join(p.paper().getTopics())),
                new Column<>("Review", 109, p -> p.review() == null ? "Pending" : "Submitted"));
        var table = new DataTable<>(rows, columns);
        JPanel body = layout(new BorderLayout(0, 16));
        JPanel metrics = layout(new GridLayout(1, 3, 12, 0));
        metrics.add(metric(data.pending() + " / " + data.limit(), "Pending workload"));
        metrics.add(metric(String.valueOf(data.assignments().size()), "Assigned papers"));
        metrics.add(metric(String.valueOf(data.assignments().stream().filter(row -> row.review() != null).count()), "Submitted reviews"));
        body.add(metrics, BorderLayout.NORTH);

        JPanel ledger = layout(new BorderLayout(0, 10));
        JPanel toolbar = layout(new BorderLayout());
        toolbar.add(label(showSubmitted ? "Completed assignments" : "Review queue", 16, Font.BOLD, INK), BorderLayout.WEST);
        JButton open = secondary(showSubmitted ? "Open review" : "Open anonymous paper", () -> detail(page, data, table.selected()));
        open.setEnabled(false);
        table.getSelectionModel().addListSelectionListener(e -> open.setEnabled(table.selected() != null));
        table.onOpen(open::doClick);
        toolbar.add(actions(open), BorderLayout.EAST);
        ledger.add(toolbar, BorderLayout.NORTH);
        ledger.add(table.body(showSubmitted ? "Your submitted reviews will appear here." : "You have no active assignments."));
        body.add(ledger);
        app.workspace(page, page.label, showSubmitted ? "Read the reviews you submitted for current assignments."
                : "Read anonymous manuscripts and complete your assigned reviews.", data.phase(), body);
    }

    private void detail(Page page, ReviewerWorkspace data, ReviewerPaper row) {
        if (row == null) return;
        AnonymousPaperView paper = row.paper();
        JPanel body = layout(new BorderLayout(0, 12));
        JButton review = primary("Write review", () -> writeReview(paper));
        review.setEnabled(data.phase() == ConferencePhase.REVIEW && row.review() == null);
        body.add(actions(secondary("Back to " + (page == Page.SUBMITTED ? "submitted reviews" : "assigned papers"),
                () -> show(page)), app.manuscriptButton(Role.REVIEWER, paper.getPaperId(), row.manuscriptFormat()), review),
                BorderLayout.NORTH);
        JPanel cards = layout(new GridLayout(1, 2, 12, 0));
        cards.add(detailCard("Anonymous manuscript", paper.getTitle() + "\n\n" + paper.getAbstractText()
                + "\n\nTopics\n" + join(paper.getTopics())));
        SubmittedReview submitted = row.review();
        cards.add(detailCard("Your review", submitted == null ? "There is no submitted review for this paper."
                : "Score  " + submitted.score() + " / 5\nConfidence  " + submitted.confidence() + " / 5\n\n" + submitted.comments()));
        body.add(cards);
        app.workspace(page, paper.getPaperId() + " · Anonymous manuscript", "Peer review", data.phase(), body);
    }

    private void writeReview(AnonymousPaperView paper) {
        SwingApp.Form form = app.form("Write review", paper.getPaperId() + " · Scores and confidence range from 1 to 5.");
        JSpinner score = new JSpinner(new SpinnerNumberModel(3, 1, 5, 1));
        JSpinner confidence = new JSpinner(new SpinnerNumberModel(3, 1, 5, 1));
        JTextArea comments = area("", 6, true);
        form.add("Score (1 = reject, 5 = strong accept)", score);
        form.add("Confidence (1 = low, 5 = high)", confidence);
        form.add("Comments for the authors", scroll(comments));
        form.submit("Submit review", () -> {
            int rating = number(score), certainty = number(confidence);
            String text = comments.getText();
            return () -> { app.controller().submitReview(app.session(), paper.getPaperId(), rating, certainty, text); return null; };
        }, ignored -> {
            app.notify("Review submitted for " + paper.getPaperId() + ".");
            show(Page.SUBMITTED);
        });
        form.show();
    }

    private void expertise(ReviewerWorkspace data) {
        JPanel body = layout(new BorderLayout(0, 12));
        JPanel cards = layout(new GridLayout(1, 2, 12, 0));
        cards.add(detailCard("Expertise topics", data.expertise().isEmpty()
                ? "No expertise topics have been added." : String.join("\n", data.expertise())));
        cards.add(detailCard("Declared conflicts", data.conflicts().isEmpty()
                ? "You have no declared conflicts." : String.join("\n", data.conflicts())));
        JButton conflict = secondary("Declare conflict", this::declareConflict);
        conflict.setEnabled(data.phase() != ConferencePhase.DECISION);
        if (!conflict.isEnabled()) conflict.setToolTipText("Conflicts are frozen in the Decision phase.");
        body.add(actions(primary("Edit expertise", () -> editExpertise(data.expertise())), conflict), BorderLayout.NORTH);
        body.add(cards);
        app.workspace(Page.EXPERTISE, "Expertise & conflicts", "Maintain your matching topics and disclose conflicts.",
                data.phase(), body);
    }

    private void editExpertise(List<String> current) {
        SwingApp.Form form = app.form("Edit expertise", "Enter your specialty topics separated by commas.");
        JTextField topics = input(join(current));
        form.add("Expertise topics", topics);
        form.submit("Save expertise", () -> {
            List<String> values = csv(topics.getText());
            return () -> { app.controller().updateExpertise(app.session(), values); return null; };
        }, ignored -> {
            app.notify("Expertise saved.");
            show(Page.EXPERTISE);
        });
        form.show();
    }

    private void declareConflict() {
        SwingApp.Form form = app.form("Declare a conflict", "A conflict removes your affected assignments.");
        JTextField target = input("");
        form.add("Paper ID or author user ID", target);
        form.submit("Declare conflict", () -> {
            String id = target.getText();
            return () -> { app.controller().declareConflict(app.session(), id); return null; };
        }, ignored -> {
            app.notify("Conflict recorded. Any affected assignments are now closed.");
            show(Page.EXPERTISE);
        });
        form.show();
    }
}
