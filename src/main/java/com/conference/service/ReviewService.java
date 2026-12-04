package com.conference.service;

import com.conference.model.*;
import com.conference.persistence.ConferenceRepository;

import java.util.List;
import java.util.Locale;

public class ReviewService {
    private final ConferenceRepository repo;
    private final ConflictChecker checker = ConflictChecker.standard();

    public ReviewService(ConferenceRepository repo) { this.repo = repo; }

    public AnonymousPaperView getAssignedPaperView(ReviewerRole reviewer, String paperId) {
        if (reviewer == null) return null;
        ReviewerRole current = currentReviewer(reviewer);
        Paper paper = repo.findPaper(paperId);
        return canView(current, paper) ? paper.toAnonymousView() : null;
    }

    private boolean canView(ReviewerRole reviewer, Paper paper) {
        return paper != null && paper.getStatus() != PaperStatus.WITHDRAWN
                && paper.hasAssignedReviewer(reviewer.getAccount().getUserId()) && checker.isEligible(reviewer, paper);
    }

    public Review submitReview(ReviewerRole reviewer, String paperId, int score, int confidence, String comments) {
        return repo.transact(() -> {
            ReviewerRole current = currentReviewer(reviewer);
            WorkflowRules.requirePhase(repo, ConferencePhase.REVIEW);
            Paper paper = repo.findPaper(paperId);
            if (paper == null) throw new IllegalArgumentException("Paper not found.");
            if (paper.getStatus() != PaperStatus.UNDER_REVIEW) throw new IllegalStateException("Paper is not under review.");
            if (!canView(current, paper)) throw new IllegalStateException("You are not assigned or have a conflict of interest.");
            String reviewerId = current.getAccount().getUserId();
            for (Review existing : repo.findReviewsByPaper(paper.getPaperId())) {
                if (existing.getReviewerId().equals(reviewerId))
                    throw new IllegalStateException("You have already reviewed paper " + paper.getPaperId() + ".");
            }
            Review review = new Review(repo.nextReviewId(), paper.getPaperId(), reviewerId, score, confidence, comments);
            repo.saveReview(review);
            repo.recordAudit(new AuditEvent("REVIEW_SUBMITTED", reviewerId, paper.getPaperId(), "Review=" + review.getReviewId()));
            return review;
        });
    }

    public void updateExpertise(ReviewerRole reviewer, List<String> topics) {
        repo.transaction(() -> {
            ReviewerRole current = currentReviewer(reviewer);
            current.setExpertiseTopics(topics);
            repo.saveUser(current.getAccount());
            repo.recordAudit(new AuditEvent("EXPERTISE_UPDATED", current.getAccount().getUserId(), "-",
                    current.getExpertiseTopics().toString()));
        });
    }

    public void declareConflict(ReviewerRole reviewer, String id) {
        repo.transaction(() -> {
            ReviewerRole current = currentReviewer(reviewer);
            String reviewerId = current.getAccount().getUserId();
            if (id == null || id.isBlank()) throw new IllegalArgumentException("Enter a paper ID or an author ID.");
            String value = id.trim().toUpperCase(Locale.ROOT);
            Paper targetPaper = repo.findPaper(value);
            UserAccount targetUser = repo.findUser(value);
            if (targetPaper == null && (targetUser == null || !targetUser.getUserId().equals(value)
                    || targetUser.getRole(AuthorRole.class) == null))
                throw new IllegalArgumentException("Unknown paper or author ID.");
            if (repo.getConfiguration().getPhase() == ConferencePhase.DECISION)
                throw new IllegalStateException("Conflicts are frozen in the Decision phase.");
            if (current.getDeclaredConflicts().contains(value))
                throw new IllegalStateException("This conflict has already been declared.");
            current.declareConflict(value);
            for (String paperId : current.getAssignedPaperIds()) {
                Paper paper = repo.findPaper(paperId);
                if (paper != null && !checker.isEligible(current, paper)) {
                    paper.removeAssignedReviewer(reviewerId);
                    repo.savePaper(paper);
                    repo.recordAudit(new AuditEvent("CONFLICT_UNASSIGNED", reviewerId, paperId,
                            "Conflict=" + value + "; any prior review excluded from completion."));
                }
            }
            repo.saveUser(current.getAccount());
            repo.recordAudit(new AuditEvent("CONFLICT_DECLARED", reviewerId, value, "Conflict=" + value));
        });
    }

    public List<Review> getReviewsForPaper(String paperId) {
        return new DecisionService(repo).validReviews(repo.findPaper(paperId));
    }

    public List<Review> getReviewsByReviewer(String reviewerId) {
        ReviewerRole reviewer = WorkflowRules.requireRole(repo, reviewerId, ReviewerRole.class);
        return repo.findReviewsByReviewer(reviewerId).stream()
                .filter(review -> canView(reviewer, repo.findPaper(review.getPaperId()))).toList();
    }

    private ReviewerRole currentReviewer(ReviewerRole reviewer) {
        return WorkflowRules.requireRole(repo, reviewer == null ? null : reviewer.getAccount().getUserId(), ReviewerRole.class);
    }
}
