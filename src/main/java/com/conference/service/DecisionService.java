package com.conference.service;

import com.conference.model.*;
import com.conference.persistence.ConferenceRepository;

import java.util.*;

/** Valid reviews drive the completion gate, score summary and anonymous feedback. */
public class DecisionService {
    private final ConferenceRepository repo;
    private final ConflictChecker checker = ConflictChecker.standard();

    public DecisionService(ConferenceRepository repo) { this.repo = repo; }

    public record Summary(List<Review> reviews, double average, boolean disagreement, boolean recommendAccept) { }

    public List<Review> validReviews(Paper paper) {
        return eligibleReviews(paper == null ? null : repo.findPaper(paper.getPaperId()));
    }

    private List<Review> eligibleReviews(Paper paper) {
        if (paper == null || paper.getStatus() == PaperStatus.WITHDRAWN) return List.of();
        List<Review> result = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Review review : repo.findReviewsByPaper(paper.getPaperId())) {
            if (!paper.hasAssignedReviewer(review.getReviewerId())) continue;
            UserAccount user = repo.findUser(review.getReviewerId());
            ReviewerRole reviewer = user == null ? null : user.getRole(ReviewerRole.class);
            if (reviewer != null && checker.isEligible(reviewer, paper) && ids.add(review.getReviewerId())) result.add(review);
        }
        return List.copyOf(result);
    }

    public Summary summary(Paper paper) {
        return summarize(validReviews(paper), repo.getConfiguration());
    }

    private Summary summarize(List<Review> reviews, ConferenceConfiguration settings) {
        IntSummaryStatistics scores = reviews.stream().mapToInt(Review::getScore).summaryStatistics();
        boolean disagreement = scores.getCount() > 1
                && scores.getMax() - scores.getMin() >= settings.getDisagreementThreshold();
        return new Summary(reviews, scores.getAverage(), disagreement, scores.getAverage() >= settings.getAcceptanceThreshold());
    }

    public boolean isReady(Paper paper) {
        Paper current = paper == null ? null : repo.findPaper(paper.getPaperId());
        return current != null && current.getStatus() == PaperStatus.UNDER_REVIEW
                && eligibleReviews(current).size() >= repo.getConfiguration().getRequiredReviewers();
    }

    public double average(Paper paper) { return summary(paper).average(); }

    public boolean hasDisagreement(Paper paper) { return summary(paper).disagreement(); }

    public boolean recommendsAccept(Paper paper) { return summary(paper).recommendAccept(); }

    public boolean makeDecision(ChairRole chair, Paper paper, boolean accept, String reason) {
        return repo.transact(() -> {
            WorkflowRules.requireRole(chair, repo);
            WorkflowRules.requirePhase(repo, ConferencePhase.DECISION);
            Paper current = paper == null ? null : repo.findPaper(paper.getPaperId());
            if (current == null || current.getStatus() != PaperStatus.UNDER_REVIEW) return false;
            ConferenceConfiguration settings = repo.getConfiguration();
            Summary summary = summarize(eligibleReviews(current), settings);
            if (summary.reviews().size() < settings.getRequiredReviewers()) return false;
            boolean override = accept != summary.recommendAccept();
            if (override && (reason == null || reason.isBlank()))
                throw new IllegalArgumentException("A reason is required when overriding the recommendation.");
            current.recordDecision(accept, chair.getAccount().getUserId(), override ? reason : "");
            repo.savePaper(current);
            repo.recordAudit(new AuditEvent(override ? "DECISION_OVERRIDE" : "FINAL_DECISION",
                    chair.getAccount().getUserId(), current.getPaperId(), "Decision=" + current.getStatus()
                    + "; average=" + summary.average() + "; disagreement=" + summary.disagreement()
                    + "; reason=" + current.getOverrideReason()));
            return true;
        });
    }

    /** Returns feedback without reviewer or review IDs, only for an authorised paper author. */
    public List<String> authorFeedback(AuthorRole author, String paperId) {
        WorkflowRules.requireRole(author, repo);
        Paper paper = repo.findPaper(paperId);
        if (paper == null || !paper.getAuthorIds().contains(author.getAccount().getUserId()))
            throw new IllegalStateException("Feedback is available only to this paper’s authors.");
        if (paper.getStatus() != PaperStatus.ACCEPTED && paper.getStatus() != PaperStatus.REJECTED)
            throw new IllegalStateException("The decision has not been released.");
        List<String> feedback = new ArrayList<>();
        feedback.add("Decision: " + paper.getStatus());
        for (Review review : eligibleReviews(paper))
            feedback.add("Score=" + review.getScore() + " | confidence=" + review.getConfidence() + " | " + review.getComments());
        return feedback;
    }
}
