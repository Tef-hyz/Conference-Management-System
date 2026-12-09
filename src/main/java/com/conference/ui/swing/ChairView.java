package com.conference.ui.swing;

import com.conference.controller.DesktopController.ChairPaper;
import com.conference.controller.DesktopController.ChairWorkspace;
import com.conference.controller.DesktopController.Progress;
import com.conference.controller.DesktopController.Role;
import com.conference.model.*;
import com.conference.service.AssignmentService.Candidate;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static com.conference.ui.swing.SwingApp.Page;
import static com.conference.ui.swing.Ui.*;

final class ChairView {
    private final SwingApp app;
    private int progressFilter;

    ChairView(SwingApp app) { this.app = app; }

    void show(Page page) {
        if (page == Page.AUDIT) {
            app.fetch(() -> new AuditPage(app.controller().chairSettings(app.session()), app.controller().audit(app.session())),
                    this::audit);
        } else {
            app.fetch(() -> app.controller().chairWorkspace(app.session()), workspace -> {
                if (page == Page.SETTINGS) settings(workspace);
                else papers(page, workspace);
            });
        }
    }

    private void papers(Page page, ChairWorkspace workspace) {
        String description = page == Page.PROGRESS ? "Track review coverage and see which papers still need attention."
                : "Open a submission to manage assignments, inspect reviews or publish a decision.";
        app.workspace(page, page.label, description, workspace.settings().getPhase(), paperList(page, workspace.papers()));
    }

    JPanel paperList(Page page, List<Progress> all) {
        boolean progress = page == Page.PROGRESS;
        JPanel body = layout(new BorderLayout(0, 14));
        JPanel metrics = layout(new GridLayout(1, 3, 12, 0));
        metrics.add(metric(String.valueOf(all.size()), "Total papers"));
        metrics.add(metric(String.valueOf(all.stream().filter(row -> row.gap() > 0).count()), "Papers missing reviews"));
        metrics.add(metric(String.valueOf(all.stream().filter(row -> decided(row.status())).count()), "Decisions published"));
        body.add(metrics, BorderLayout.NORTH);

        List<Column<Progress>> columns = new ArrayList<>();
        columns.add(new Column<>("Paper ID", 72, Progress::id));
        columns.add(new Column<>("Title", progress ? 280 : 460, Progress::title));
        if (progress) {
            columns.add(new Column<>("Assigned", 85, Integer.class, Progress::assigned));
            columns.add(new Column<>("Valid", 64, Integer.class, Progress::valid));
            columns.add(new Column<>("Required", 88, Integer.class, Progress::required));
            columns.add(new Column<>("Gap", 60, Integer.class, Progress::gap));
            columns.add(new Column<>("Decision", 155, ChairView::decisionState));
        } else {
            columns.add(new Column<>("Status", 161, PaperStatus.class, Progress::status));
            columns.add(new Column<>("Valid reviews", 116, row -> row.valid() + " / " + row.required()));
        }
        var table = new DataTable<>(all, columns);
        JButton open = secondary("Open paper", () -> {
            Progress selected = table.selected();
            if (selected != null) loadPaper(page, selected.id());
        });
        open.setEnabled(false);
        table.getSelectionModel().addListSelectionListener(e -> open.setEnabled(table.selected() != null));
        table.onOpen(open::doClick);
        JPanel ledger = layout(new BorderLayout(0, 10));
        JPanel toolbar = layout(new BorderLayout());
        CardLayout resultsLayout = new CardLayout();
        JPanel results = layout(resultsLayout);
        results.add(table.body("No papers have been submitted."), "papers");
        if (progress) {
            results.add(emptyTableBody("No papers match this filter."), "noMatches");
            JComboBox<String> filter = new JComboBox<>(new String[] {"All papers", "Needs attention", "Missing reviews"});
            filter.setSelectedIndex(progressFilter);
            filter.getAccessibleContext().setAccessibleName("Filter review progress");
            Runnable applyFilter = () -> {
                progressFilter = filter.getSelectedIndex();
                table.clearSelection();
                table.filterRows(switch (progressFilter) {
                    case 1 -> Progress::needsAttention;
                    case 2 -> row -> row.gap() > 0;
                    default -> row -> true;
                });
                resultsLayout.show(results, progressFilter > 0 && table.getRowCount() == 0 ? "noMatches" : "papers");
            };
            filter.addActionListener(e -> applyFilter.run());
            applyFilter.run();
            JLabel label = label("Show", 13, Font.BOLD, INK);
            label.setLabelFor(filter);
            toolbar.add(actions(label, filter), BorderLayout.WEST);
        } else toolbar.add(label("Conference submissions", 16, Font.BOLD, INK), BorderLayout.WEST);
        toolbar.add(actions(open, secondary("Refresh", () -> show(page))), BorderLayout.EAST);
        ledger.add(toolbar, BorderLayout.NORTH);
        ledger.add(results);
        body.add(ledger);
        return body;
    }

    private static boolean decided(PaperStatus status) {
        return status == PaperStatus.ACCEPTED || status == PaperStatus.REJECTED;
    }

    private static String decisionState(Progress row) {
        return switch (row.status()) {
            case ACCEPTED -> "Accepted";
            case REJECTED -> "Rejected";
            case WITHDRAWN -> "Withdrawn";
            default -> row.gap() > 0 ? "Awaiting reviews" : "Ready to decide";
        };
    }

    private void loadPaper(Page page, String id) {
        app.fetch(() -> app.controller().chairPaper(app.session(), id), paper -> detail(page, paper));
    }

    private void detail(Page page, ChairPaper detail) {
        Paper paper = detail.paper();
        var summary = detail.summary();
        int valid = summary.reviews().size();
        int required = detail.settings().getRequiredReviewers();
        ConferencePhase phase = detail.settings().getPhase();
        boolean active = paper.getStatus() == PaperStatus.SUBMITTED || paper.getStatus() == PaperStatus.UNDER_REVIEW;

        JPanel body = layout(new BorderLayout(0, 12));
        JButton manage = secondary("Reviewer assignments", () -> loadAssignments(page, paper.getPaperId()));
        manage.setEnabled(active);
        JButton publish = primary("Publish decision", () -> publish(page, detail));
        publish.setEnabled(phase == ConferencePhase.DECISION && paper.getStatus() == PaperStatus.UNDER_REVIEW && valid >= required);
        publish.setToolTipText("Available during Decision for undecided papers with all required reviews.");
        JPanel navigation = layout(new BorderLayout(8, 0));
        navigation.add(secondary("Back to " + page.label.toLowerCase(Locale.ROOT), () -> show(page)), BorderLayout.WEST);
        navigation.add(publish, BorderLayout.EAST);
        JPanel toolbar = layout(new BorderLayout(0, 6));
        toolbar.add(navigation, BorderLayout.NORTH);
        toolbar.add(actions(manage, app.manuscriptButton(Role.CHAIR, paper.getPaperId(), detail.manuscriptFormat())));
        body.add(toolbar, BorderLayout.NORTH);

        JPanel details = layout(new GridLayout(1, 2, 12, 0));
        String metadata = paper.getTitle() + "\n\n" + paper.getAbstractText() + "\n\nTopics\n" + join(paper.getTopics())
                + "\n\nAuthors in submission order\n" + join(paper.getAuthorIds())
                + "\n\nInstitutions\n" + join(paper.getInstitutions())
                + "\n\nAssigned reviewers\n" + (paper.getAssignedReviewerIds().isEmpty()
                        ? "No reviewers assigned." : join(paper.getAssignedReviewerIds()));
        if (decided(paper.getStatus())) {
            metadata += "\n\nPublished by " + paper.getDecisionBy() + " · " + paper.getDecisionTime();
            if (!paper.getOverrideReason().isEmpty()) metadata += "\n\nOverride reason\n" + paper.getOverrideReason();
        }
        details.add(detailCard("Manuscript", metadata));

        String reviewText = "Valid reviews  " + valid + " / " + required;
        if (valid > 0) {
            reviewText += String.format(Locale.ROOT, "\nAverage score  %.2f / 5\nDisagreement  %s",
                    summary.average(), summary.disagreement() ? "Significant" : "Below threshold");
        }
        reviewText += "\nRecommendation  " + (valid < required ? "Pending required reviews"
                : summary.recommendAccept() ? "Accept" : "Reject");
        for (Review review : summary.reviews()) {
            reviewText += "\n\n" + review.getReviewerId() + "   ·   Score " + review.getScore()
                    + "   ·   Confidence " + review.getConfidence() + "\n" + review.getComments();
        }
        details.add(detailCard("Review summary", reviewText));
        body.add(details);
        app.workspace(page, paper.getPaperId() + " · " + pretty(paper.getStatus()), "Manuscript and editorial assessment", phase, body);
    }

    private record AssignmentPage(ChairPaper detail, List<Candidate> candidates) { }

    private void loadAssignments(Page page, String id) {
        app.fetch(() -> new AssignmentPage(app.controller().chairPaper(app.session(), id),
                app.controller().candidates(app.session(), id)), assignments -> assignments(page, assignments));
    }

    private void assignments(Page page, AssignmentPage data) {
        Paper paper = data.detail().paper();
        String id = paper.getPaperId();
        ConferenceConfiguration settings = data.detail().settings();
        int assigned = paper.getAssignedReviewerIds().size();
        boolean inReview = settings.getPhase() == ConferencePhase.REVIEW;
        boolean hasRoom = assigned < settings.getRequiredReviewers();
        var table = new DataTable<>(data.candidates(), List.of(
                new Column<>("Reviewer", 80, Candidate::id),
                new Column<>("Name", 135, Candidate::name),
                new Column<>("Topic matches", 112, Integer.class, Candidate::matches),
                new Column<>("Pending / limit", 118, r -> r.pending() + " / " + r.limit()),
                new Column<>("Availability", 300, r -> r.eligible()
                        ? (r.matches() > 0 ? "Eligible" : "Eligible for manual assignment") : r.refusal())));
        JButton automatic = primary("Auto-assign", () -> app.fetch(() -> app.controller().autoAssign(app.session(), id), result -> {
            String message = "Assigned " + result.assigned() + " reviewer(s).";
            if (result.shortfall() > 0) message += " " + result.shortfall() + " slot(s) open. Too few eligible topic matches.";
            app.notify(message);
            loadAssignments(page, id);
        }));
        automatic.setEnabled(inReview && hasRoom);
        JButton manual = secondary("Assign selected", () -> {
            Candidate selected = table.selected();
            if (selected != null) app.change(() -> app.controller().assign(app.session(), id, selected.id()),
                    selected.id() + " assigned to " + id + ".", () -> loadAssignments(page, id));
        });
        manual.setEnabled(false);
        table.getSelectionModel().addListSelectionListener(e ->
                manual.setEnabled(inReview && table.selected() != null && table.selected().eligible()));
        JButton remove = danger("Remove assignment", () -> removeAssignment(page, paper));
        remove.setEnabled(inReview && assigned > 0);

        JPanel body = layout(new BorderLayout(0, 12));
        JPanel top = layout(new BorderLayout(0, 10));
        top.add(actions(secondary("Back to paper", () -> loadPaper(page, id)), remove, manual, automatic), BorderLayout.NORTH);
        String current = assigned == 0 ? "No assigned reviewers"
                : "Assigned reviewers  " + join(paper.getAssignedReviewerIds());
        top.add(label(current + "   ·   " + assigned + " / " + settings.getRequiredReviewers() + " slots filled",
                14, Font.BOLD, INK), BorderLayout.CENTER);
        body.add(top, BorderLayout.NORTH);
        body.add(table.body("No accounts have the Reviewer role."));
        app.workspace(page, id + " · Reviewer assignments", "Compare topic matches, pending workloads and assignment eligibility.",
                settings.getPhase(), body);
    }

    private void removeAssignment(Page page, Paper paper) {
        SwingApp.Form form = app.form("Remove an assignment", "Any submitted review will move out of the valid review count.");
        JComboBox<String> assigned = new JComboBox<>(paper.getAssignedReviewerIds().toArray(String[]::new));
        form.add("Assigned reviewer", assigned);
        form.submit("Remove assignment", () -> {
            String reviewer = (String) assigned.getSelectedItem();
            return () -> { app.controller().unassign(app.session(), paper.getPaperId(), reviewer); return null; };
        }, ignored -> {
            app.notify("Assignment removed from " + paper.getPaperId() + ".");
            loadAssignments(page, paper.getPaperId());
        });
        form.show();
    }

    private void publish(Page page, ChairPaper detail) {
        String id = detail.paper().getPaperId();
        boolean recommended = detail.summary().recommendAccept();
        SwingApp.Form form = app.form("Publish decision", id + " · The final decision is permanent and visible to the authors.");
        JComboBox<String> outcome = new JComboBox<>(new String[] {"Accept", "Reject"});
        outcome.setSelectedIndex(recommended ? 0 : 1);
        JTextArea reason = area("", 4, true);
        reason.setEnabled(false);
        outcome.addActionListener(e -> reason.setEnabled((outcome.getSelectedIndex() == 0) != recommended));
        form.add("Decision", outcome);
        form.add("Reason (required when overriding the recommendation)", scroll(reason));
        form.submit("Publish decision", () -> {
            boolean accept = outcome.getSelectedIndex() == 0;
            String explanation = reason.getText();
            return () -> { app.controller().publish(app.session(), id, accept, explanation); return null; };
        }, ignored -> {
            app.notify("Decision published for " + id + ".");
            loadPaper(page, id);
        });
        form.show();
    }

    private void settings(ChairWorkspace workspace) {
        ConferenceConfiguration configuration = workspace.settings();
        ConferencePhase phase = configuration.getPhase();
        long missing = workspace.papers().stream().filter(row -> row.gap() > 0).count();
        JPanel body = layout(new BorderLayout(0, 12));
        JPanel metrics = layout(new GridLayout(1, 4, 12, 0));
        metrics.add(metric(String.valueOf(configuration.getRequiredReviewers()), "Reviews per paper"));
        metrics.add(metric(String.valueOf(configuration.getMaxWorkload()), "Pending per reviewer"));
        metrics.add(metric(String.format(Locale.ROOT, "%.2f", configuration.getAcceptanceThreshold()), "Acceptance score"));
        metrics.add(metric(String.valueOf(configuration.getDisagreementThreshold()), "Disagreement spread"));
        body.add(metrics, BorderLayout.NORTH);

        JPanel phaseCard = card(new BorderLayout(0, 12), 17);
        phaseCard.add(heading(pretty(phase), 25), BorderLayout.NORTH);
        String note = switch (phase) {
            case SUBMISSION -> "Advancing to Review closes submissions and locks these settings.";
            case REVIEW -> missing > 0 ? "Complete required reviews for " + missing + " paper(s) before advancing."
                    : "All active submissions meet the review requirement.";
            case DECISION -> "Publish final decisions from each paper’s editorial assessment.";
        };
        JTextArea explanation = area(note, 3, false);
        padding(explanation, 4, 0, 4, 0);
        phaseCard.add(explanation, BorderLayout.CENTER);
        JButton edit = secondary("Edit settings", () -> edit(configuration));
        edit.setEnabled(phase == ConferencePhase.SUBMISSION);
        ConferencePhase next = phase == ConferencePhase.SUBMISSION ? ConferencePhase.REVIEW : ConferencePhase.DECISION;
        JButton advance = primary("Advance to " + pretty(next), () -> {
            if (app.confirm("Advance to " + pretty(next) + "?", note + " This change is permanent.")) {
                app.change(() -> app.controller().advance(app.session(), next), "Conference entered " + pretty(next) + ".",
                        () -> show(Page.SETTINGS));
            }
        });
        advance.setVisible(phase != ConferencePhase.DECISION);
        advance.setEnabled(phase == ConferencePhase.SUBMISSION || (phase == ConferencePhase.REVIEW && missing == 0));
        phaseCard.add(actions(edit, advance), BorderLayout.SOUTH);
        JPanel panel = layout(new BorderLayout(0, 14));
        panel.add(phaseCard, BorderLayout.NORTH);
        JPanel access = card(new BorderLayout(0, 8), 17);
        access.add(heading("Chair access", 24), BorderLayout.NORTH);
        access.add(label("Grant the Chair role to a registered account.", 14, Font.PLAIN, MUTED));
        access.add(actions(secondary("Grant Chair role", this::grantChair)), BorderLayout.SOUTH);
        JPanel accessRow = layout(new BorderLayout());
        accessRow.add(access, BorderLayout.NORTH);
        panel.add(accessRow);
        body.add(panel);
        app.workspace(Page.SETTINGS, Page.SETTINGS.label, "Set review policy, advance the phase and manage Chair access.", phase, body);
    }

    private void edit(ConferenceConfiguration current) {
        SwingApp.Form form = app.form("Edit conference settings", "Settings are editable in the Submission phase.");
        JSpinner reviewers = new JSpinner(new SpinnerNumberModel(current.getRequiredReviewers(), 1, 2, 1));
        JSpinner workload = new JSpinner(new SpinnerNumberModel(current.getMaxWorkload(), 1, 100, 1));
        JSpinner acceptance = new JSpinner(new SpinnerNumberModel(current.getAcceptanceThreshold(), 1.0, 5.0, 0.1));
        JSpinner disagreement = new JSpinner(new SpinnerNumberModel(current.getDisagreementThreshold(), 1, 4, 1));
        form.add("Required valid reviews per paper (1–2)", reviewers);
        form.add("Maximum pending reviews per reviewer (1–100)", workload);
        form.add("Acceptance threshold (1–5)", acceptance);
        form.add("Disagreement threshold (1–4)", disagreement);
        form.submit("Save settings", () -> {
            int count = number(reviewers), limit = number(workload), spread = number(disagreement);
            double threshold = decimal(acceptance);
            return () -> { app.controller().configure(app.session(), count, limit, threshold, spread); return null; };
        }, ignored -> {
            app.notify("Conference settings saved.");
            show(Page.SETTINGS);
        });
        form.show();
    }

    private void grantChair() {
        SwingApp.Form form = app.form("Grant Chair role", "The account will gain conference administration permissions.");
        JTextField id = input("");
        form.add("Registered user ID or email", id);
        form.submit("Grant role", () -> {
            String identity = id.getText();
            return () -> { app.controller().grantChair(app.session(), identity); return null; };
        }, ignored -> app.notify("Chair role granted."));
        form.show();
    }

    private record AuditPage(ConferenceConfiguration settings, List<AuditEvent> events) { }

    private void audit(AuditPage page) {
        List<AuditEvent> recentFirst = new ArrayList<>(page.events());
        Collections.reverse(recentFirst);
        var table = new DataTable<>(recentFirst, List.of(
                new Column<>("Time (UTC)", 185, AuditEvent::getTimestamp),
                new Column<>("Event", 165, AuditEvent::getAction),
                new Column<>("Actor", 73, AuditEvent::getUserId),
                new Column<>("Subject", 75, AuditEvent::getPaperId),
                new Column<>("Details", 310, AuditEvent::getDetails)));
        JPanel body = layout(new BorderLayout(0, 11));
        body.add(actions(secondary("Refresh", () -> show(Page.AUDIT))), BorderLayout.NORTH);
        body.add(table.body("There are no recorded audit events."));
        JTextArea details = area("Select an event to read its full details.", 4, false);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (table.selected() != null) {
                details.setText(table.selected().getDetails());
                details.setCaretPosition(0);
            }
        });
        body.add(scroll(details), BorderLayout.SOUTH);
        app.workspace(Page.AUDIT, Page.AUDIT.label, "Review recorded changes to submissions, assignments and decisions.",
                page.settings().getPhase(), body);
    }
}
