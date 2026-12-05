package com.conference.service;

import com.conference.model.*;
import com.conference.persistence.ConferenceRepository;

import java.util.*;
import java.util.function.Supplier;

/** Both assignment routes share the same eligibility rules and transaction boundary. */
public class AssignmentService {
    public static final int REQUIRED_REVIEWS_PER_PAPER = 2;
    private final ConflictChecker conflictChecker;
    private final ConferenceRepository repo;

    public AssignmentService(ConflictChecker checker, ConferenceRepository repo) {
        this.conflictChecker = checker;
        this.repo = repo;
    }

    public record Candidate(String id, String name, int matches, int pending, int limit, String refusal) {
        public boolean eligible() { return refusal.isEmpty(); }
    }

    public record AutoAssignment(int assigned, int shortfall) { }

    public int topicMatch(Paper paper, ReviewerRole reviewer) {
        Set<String> topics = new HashSet<>();
        for (String value : paper.getTopics()) topics.add(value.trim().toLowerCase(Locale.ROOT));
        Set<String> matches = new HashSet<>();
        for (String value : reviewer.getExpertiseTopics()) {
            String topic = value.trim().toLowerCase(Locale.ROOT);
            if (topics.contains(topic)) matches.add(topic);
        }
        return matches.size();
    }

    public List<Candidate> candidates(String paperId, ChairRole chair) {
        WorkflowRules.requireRole(chair, repo);
        Paper paper = requirePaper(paperId);
        ConferenceConfiguration settings = repo.getConfiguration();
        Set<String> previous = previousReviewers(paper);
        return repo.findAllReviewers().stream().map(r -> evaluate(paper, r, settings, previous))
                .sorted(candidateOrder()).toList();
    }

    public boolean isEligible(Paper paper, ReviewerRole reviewer) {
        if (paper == null || reviewer == null) return false;
        Paper current = repo.findPaper(paper.getPaperId());
        ReviewerRole candidate = reviewerById(reviewer.getAccount().getUserId());
        return current != null && candidate != null
                && evaluate(current, candidate, repo.getConfiguration(), previousReviewers(current)).eligible();
    }

    public AutoAssignment autoAssign(String paperId, ChairRole chair) {
        return autoAssign(paperId, chair, repo::findAllReviewers);
    }

    public int autoAssign(Paper paper, List<ReviewerRole> reviewers, ChairRole chair) {
        return autoAssign(paper == null ? null : paper.getPaperId(), chair, () -> {
            if (reviewers == null) return List.of();
            return reviewers.stream().filter(Objects::nonNull)
                    .map(role -> role.getAccount().getUserId()).distinct()
                    .map(this::reviewerById).filter(Objects::nonNull).toList();
        }).assigned();
    }

    private AutoAssignment autoAssign(String paperId, ChairRole chair, Supplier<List<ReviewerRole>> reviewers) {
        return repo.transact(() -> {
            WorkflowRules.requireRole(chair, repo);
            WorkflowRules.requirePhase(repo, ConferencePhase.REVIEW);
            Paper paper = repo.findPaper(paperId);
            if (paper == null) return new AutoAssignment(0, 0);
            requireAssignable(paper);
            ConferenceConfiguration settings = repo.getConfiguration();
            int slots = settings.getRequiredReviewers() - paper.getAssignedReviewerIds().size();
            Set<String> previous = previousReviewers(paper);
            List<Candidate> selected = reviewers.get().stream().map(r -> evaluate(paper, r, settings, previous))
                    .filter(candidate -> candidate.eligible() && candidate.matches() > 0)
                    .sorted(candidateOrder()).limit(Math.max(0, slots)).toList();
            for (Candidate candidate : selected) addAssignment(paper, candidate.id(), chair);
            return new AutoAssignment(selected.size(), Math.max(0, slots - selected.size()));
        });
    }

    public boolean assignReviewer(Paper paper, ReviewerRole reviewer, ChairRole chair) {
        return assign(paper == null ? null : paper.getPaperId(),
                reviewer == null ? null : reviewer.getAccount().getUserId(), chair, false);
    }

    public void assignReviewer(String paperId, String reviewerId, ChairRole chair) {
        assign(paperId, reviewerId, chair, true);
    }

    private boolean assign(String paperId, String reviewerId, ChairRole chair, boolean explainFailure) {
        return repo.transact(() -> {
            WorkflowRules.requireRole(chair, repo);
            WorkflowRules.requirePhase(repo, ConferencePhase.REVIEW);
            Paper paper = repo.findPaper(paperId);
            ReviewerRole reviewer = reviewerById(reviewerId);
            String refusal = paper == null ? "Paper not found."
                    : reviewer == null ? "That account does not have the Reviewer role."
                    : evaluate(paper, reviewer, repo.getConfiguration(), previousReviewers(paper)).refusal();
            if (!refusal.isEmpty()) {
                if (explainFailure) throw new IllegalStateException(refusal);
                return false;
            }
            addAssignment(paper, reviewer.getAccount().getUserId(), chair);
            return true;
        });
    }

    public void unassignReviewer(String paperId, String reviewerId, ChairRole chair) {
        repo.transaction(() -> {
            WorkflowRules.requireRole(chair, repo);
            WorkflowRules.requirePhase(repo, ConferencePhase.REVIEW);
            Paper paper = requirePaper(paperId);
            requireAssignable(paper);
            if (!paper.hasAssignedReviewer(reviewerId)) throw new IllegalStateException("That reviewer is no longer assigned.");
            paper.removeAssignedReviewer(reviewerId);
            repo.savePaper(paper);
            repo.recordAudit(new AuditEvent("REVIEWER_UNASSIGNED", chair.getAccount().getUserId(), paper.getPaperId(),
                    "Reviewer=" + reviewerId + ". Earlier reviews are retained in history."));
        });
    }

    private Paper requirePaper(String paperId) {
        Paper paper = repo.findPaper(paperId);
        if (paper == null) throw new IllegalArgumentException("Paper not found.");
        return paper;
    }

    private void requireAssignable(Paper paper) {
        if (!assignable(paper)) throw new IllegalStateException("Assignments are closed for this paper.");
    }

    private boolean assignable(Paper paper) {
        return paper.getStatus() == PaperStatus.SUBMITTED || paper.getStatus() == PaperStatus.UNDER_REVIEW;
    }

    private ReviewerRole reviewerById(String id) {
        UserAccount user = repo.findUser(id);
        return user == null ? null : user.getRole(ReviewerRole.class);
    }

    private Set<String> previousReviewers(Paper paper) {
        Set<String> ids = new HashSet<>();
        for (Review review : repo.findReviewsByPaper(paper.getPaperId())) ids.add(review.getReviewerId());
        return ids;
    }

    private Candidate evaluate(Paper paper, ReviewerRole reviewer, ConferenceConfiguration settings, Set<String> previous) {
        String id = reviewer.getAccount().getUserId();
        int pending = reviewer.currentWorkload();
        int limit = Math.min(reviewer.getMaxWorkload(), settings.getMaxWorkload());
        List<String> reasons = new ArrayList<>();
        List<String> conflicts = conflictChecker.findViolatedRules(reviewer, paper);
        if (!conflicts.isEmpty()) reasons.add(String.join(", ", conflicts));
        if (paper.hasAssignedReviewer(id)) reasons.add("Already assigned");
        else if (previous.contains(id)) reasons.add("Has a review in history");
        if (pending >= limit) reasons.add("Pending workload at limit");
        if (paper.getAssignedReviewerIds().size() >= settings.getRequiredReviewers()) reasons.add("All slots filled");
        if (settings.getPhase() != ConferencePhase.REVIEW) reasons.add("Review phase required");
        if (!assignable(paper)) reasons.add("Paper closed");
        return new Candidate(id, reviewer.getAccount().getName(), topicMatch(paper, reviewer),
                pending, limit, String.join(" · ", reasons));
    }

    private Comparator<Candidate> candidateOrder() {
        return Comparator.comparingInt(Candidate::matches).reversed()
                .thenComparingInt(Candidate::pending).thenComparing(Candidate::id);
    }

    private void addAssignment(Paper paper, String id, ChairRole chair) {
        paper.addAssignedReviewer(id);
        if (paper.getStatus() == PaperStatus.SUBMITTED) paper.setStatus(PaperStatus.UNDER_REVIEW);
        repo.savePaper(paper);
        repo.recordAudit(new AuditEvent("REVIEWER_ASSIGNED", chair.getAccount().getUserId(),
                paper.getPaperId(), "Reviewer=" + id));
    }
}
