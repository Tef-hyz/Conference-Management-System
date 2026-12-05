package com.conference.controller;

import com.conference.model.*;
import com.conference.persistence.ManuscriptRepository;
import com.conference.service.*;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Application boundary used by the Swing workers. Every role action starts with a live session. */
public final class DesktopController {
    private final ManuscriptRepository repo;
    private final AssignmentService assignments;
    private final ReviewService reviews;
    private final DecisionService decisions;
    private final ConferenceService conference;
    private Session signedIn;

    public DesktopController(ManuscriptRepository repo) {
        this.repo = repo;
        assignments = new AssignmentService(ConflictChecker.standard(), repo);
        reviews = new ReviewService(repo);
        decisions = new DecisionService(repo);
        conference = new ConferenceService(repo);
    }

    public enum Role {
        AUTHOR("Author"), REVIEWER("Reviewer"), CHAIR("Chair");

        private final String label;
        Role(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    /** The UI can carry a session, but only successful authentication can create one. */
    public static final class Session {
        private final String id;
        private final String name;
        private final List<Role> roles;

        private Session(UserAccount account) {
            id = account.getUserId();
            name = account.getName();
            roles = java.util.Arrays.stream(Role.values()).filter(role -> account.hasRole(role.toString())).toList();
        }

        public String id() { return id; }
        public String name() { return name; }
        public List<Role> roles() { return roles; }
    }

    public Session login(String identity, String password) {
        UserAccount user = repo.findUser(identity);
        if (user == null || !user.checkPassword(password))
            throw new IllegalArgumentException("The user ID, email or password is incorrect.");
        Session session = new Session(user);
        if (session.roles().isEmpty()) throw new IllegalStateException("This account has no conference role.");
        signedIn = session;
        return session;
    }

    public void signOut(Session session) {
        requireSession(session);
        signedIn = null;
    }

    public String register(String name, String email, String institution, String password,
            boolean author, boolean reviewer, List<String> expertise) {
        if (!author && !reviewer) throw new IllegalArgumentException("Select Author, Reviewer, or both.");
        return repo.transact(() -> {
            UserAccount user = new UserAccount(repo.nextUserId(), name, email, institution);
            user.setPassword(password);
            if (author) user.addRole(new AuthorRole(user));
            if (reviewer) {
                ReviewerRole role = new ReviewerRole(user);
                role.setExpertiseTopics(expertise);
                role.setMaxWorkload(repo.getConfiguration().getMaxWorkload());
                user.addRole(role);
            }
            repo.saveUser(user);
            repo.recordAudit(new AuditEvent("USER_REGISTERED", user.getUserId(), "-", "Public registration"));
            return user.getUserId();
        });
    }

    public record AuthorPaper(String id, String title, PaperStatus status, String abstractText,
                              List<String> topics, List<String> authors, List<String> institutions,
                              boolean canWithdraw, Manuscript.Format manuscriptFormat) {
        public boolean hasFeedback() { return status == PaperStatus.ACCEPTED || status == PaperStatus.REJECTED; }
    }

    public record AuthorWorkspace(ConferencePhase phase, String institution, List<AuthorPaper> papers) { }

    public AuthorWorkspace authorWorkspace(Session session) {
        AuthorRole author = role(session, AuthorRole.class);
        String id = author.getAccount().getUserId();
        ConferencePhase phase = repo.getConfiguration().getPhase();
        List<AuthorPaper> papers = repo.findPapersByAuthor(id).stream().map(paper -> new AuthorPaper(
                paper.getPaperId(), paper.getTitle(), paper.getStatus(), paper.getAbstractText(), paper.getTopics(),
                paper.getAuthorIds(), paper.getInstitutions(), phase != ConferencePhase.DECISION
                && paper.getSubmittingAuthorId().equals(id)
                && (paper.getStatus() == PaperStatus.SUBMITTED || paper.getStatus() == PaperStatus.UNDER_REVIEW),
                repo.findManuscriptFormat(paper.getPaperId()))).toList();
        return new AuthorWorkspace(phase, author.getAccount().getInstitution(), papers);
    }

    public String submitPaper(Session session, String title, String abstractText, List<String> topics,
            List<String> institutions, List<String> coauthors) {
        return submitPaper(session, title, abstractText, topics, institutions, coauthors, null);
    }

    public String submitPaper(Session session, String title, String abstractText, List<String> topics,
            List<String> institutions, List<String> coauthors, Path file) {
        AuthorRole author = role(session, AuthorRole.class);
        if (file == null) return author.submitPaper(title, abstractText, topics, institutions, coauthors, repo).getPaperId();
        Manuscript manuscript = ManuscriptFiles.read(file);
        return repo.transact(() -> {
            String id = author.submitPaper(title, abstractText, topics, institutions, coauthors, repo).getPaperId();
            repo.saveManuscript(id, manuscript);
            repo.recordAudit(new AuditEvent("MANUSCRIPT_ATTACHED", session.id(), id,
                    manuscript.format() + ", " + manuscript.size() + " bytes"));
            return id;
        });
    }

    public void exportManuscript(Session session, Role workspace, String paperId, Path destination, boolean replace) {
        Manuscript manuscript = repo.transact(() -> {
            String id = switch (workspace) {
                case AUTHOR -> {
                    AuthorRole author = role(session, AuthorRole.class);
                    Paper owned = repo.findPaper(paperId);
                    if (owned == null || !owned.getAuthorIds().contains(author.getAccount().getUserId()))
                        throw new IllegalStateException("Only this paper’s authors can access its manuscript from this workspace.");
                    yield owned.getPaperId();
                }
                case REVIEWER -> {
                    AnonymousPaperView assigned = reviews.getAssignedPaperView(role(session, ReviewerRole.class), paperId);
                    if (assigned == null) throw new IllegalStateException("This manuscript is no longer assigned to you.");
                    yield assigned.getPaperId();
                }
                case CHAIR -> {
                    role(session, ChairRole.class);
                    yield paper(paperId).getPaperId();
                }
            };
            Manuscript attached = repo.findManuscript(id);
            if (attached == null) throw new IllegalStateException("This submission has no manuscript file.");
            return attached;
        });
        ManuscriptFiles.write(destination, manuscript, replace);
    }

    public void withdraw(Session session, String paperId) {
        if (!role(session, AuthorRole.class).withdrawPaper(paperId, repo)) {
            throw new IllegalStateException("Only the first author may withdraw an active paper before the Decision phase.");
        }
    }

    public List<String> feedback(Session session, String paperId) {
        return decisions.authorFeedback(role(session, AuthorRole.class), paperId);
    }

    public record SubmittedReview(int score, int confidence, String comments) { }

    public record ReviewerPaper(AnonymousPaperView paper, SubmittedReview review,
                                Manuscript.Format manuscriptFormat) { }

    public record ReviewerWorkspace(ConferencePhase phase, int pending, int limit, List<String> expertise,
                                    List<String> conflicts, List<ReviewerPaper> assignments) { }

    public ReviewerWorkspace reviewerWorkspace(Session session) {
        ReviewerRole reviewer = role(session, ReviewerRole.class);
        ConferenceConfiguration settings = repo.getConfiguration();
        Map<String, Review> submitted = reviews.getReviewsByReviewer(session.id()).stream()
                .collect(Collectors.toMap(Review::getPaperId, Function.identity()));
        List<ReviewerPaper> assignments = reviewer.getAssignedPaperIds().stream()
                .map(id -> reviews.getAssignedPaperView(reviewer, id))
                .filter(java.util.Objects::nonNull)
                .map(view -> {
                    Review review = submitted.get(view.getPaperId());
                    SubmittedReview ownReview = review == null ? null
                            : new SubmittedReview(review.getScore(), review.getConfidence(), review.getComments());
                    return new ReviewerPaper(view, ownReview, repo.findManuscriptFormat(view.getPaperId()));
                }).toList();
        return new ReviewerWorkspace(settings.getPhase(), reviewer.currentWorkload(),
                Math.min(reviewer.getMaxWorkload(), settings.getMaxWorkload()), reviewer.getExpertiseTopics(),
                reviewer.getDeclaredConflicts(), assignments);
    }

    public void submitReview(Session session, String id, int score, int confidence, String comments) {
        reviews.submitReview(role(session, ReviewerRole.class), id, score, confidence, comments);
    }

    public void declareConflict(Session session, String id) {
        reviews.declareConflict(role(session, ReviewerRole.class), id);
    }

    public void updateExpertise(Session session, List<String> topics) {
        reviews.updateExpertise(role(session, ReviewerRole.class), topics);
    }

    public record Progress(String id, String title, PaperStatus status, int assigned, int valid,
                           int required, int gap) {
        public boolean needsAttention() {
            return status == PaperStatus.SUBMITTED || status == PaperStatus.UNDER_REVIEW;
        }
    }

    public record ChairWorkspace(ConferenceConfiguration settings, List<Progress> papers) { }

    public record ChairPaper(Paper paper, DecisionService.Summary summary, ConferenceConfiguration settings,
                             Manuscript.Format manuscriptFormat) { }

    public ChairWorkspace chairWorkspace(Session session) {
        role(session, ChairRole.class);
        ConferenceConfiguration settings = repo.getConfiguration();
        int required = settings.getRequiredReviewers();
        List<Progress> papers = repo.findAllPapers().stream().map(paper -> {
            int valid = decisions.validReviews(paper).size();
            int gap = paper.getStatus() == PaperStatus.WITHDRAWN ? 0 : Math.max(0, required - valid);
            return new Progress(paper.getPaperId(), paper.getTitle(), paper.getStatus(),
                    paper.getAssignedReviewerIds().size(), valid, required, gap);
        }).toList();
        return new ChairWorkspace(settings, papers);
    }

    public ChairPaper chairPaper(Session session, String id) {
        role(session, ChairRole.class);
        Paper paper = paper(id);
        return new ChairPaper(paper, decisions.summary(paper), repo.getConfiguration(), repo.findManuscriptFormat(paper.getPaperId()));
    }

    public List<AssignmentService.Candidate> candidates(Session session, String paperId) {
        return assignments.candidates(paperId, role(session, ChairRole.class));
    }

    public AssignmentService.AutoAssignment autoAssign(Session session, String paperId) {
        return assignments.autoAssign(paperId, role(session, ChairRole.class));
    }

    public void assign(Session session, String paperId, String reviewerId) {
        assignments.assignReviewer(paperId, reviewerId, role(session, ChairRole.class));
    }

    public void unassign(Session session, String paperId, String reviewerId) {
        assignments.unassignReviewer(paperId, reviewerId, role(session, ChairRole.class));
    }

    public void configure(Session session, int required, int workload, double acceptance, int disagreement) {
        conference.configure(role(session, ChairRole.class), required, workload, acceptance, disagreement);
    }

    public void advance(Session session, ConferencePhase next) {
        conference.changePhase(role(session, ChairRole.class), next);
    }

    public void publish(Session session, String id, boolean accept, String reason) {
        ChairRole chair = role(session, ChairRole.class);
        if (!decisions.makeDecision(chair, paper(id), accept, reason))
            throw new IllegalStateException("This paper is already decided, withdrawn or still needs valid reviews.");
    }

    public void grantChair(Session session, String identity) {
        conference.grantChair(role(session, ChairRole.class), identity);
    }

    public ConferenceConfiguration chairSettings(Session session) {
        role(session, ChairRole.class);
        return repo.getConfiguration();
    }

    public List<AuditEvent> audit(Session session) {
        role(session, ChairRole.class);
        return repo.findAuditEvents();
    }

    private Paper paper(String id) {
        Paper paper = repo.findPaper(id);
        if (paper == null) throw new IllegalArgumentException("Paper not found.");
        return paper;
    }

    private void requireSession(Session session) {
        if (session == null || session != signedIn) throw new IllegalStateException("Sign in to continue.");
    }

    private <T extends ConferenceRole> T role(Session session, Class<T> type) {
        requireSession(session);
        return WorkflowRules.requireRole(repo, session.id(), type);
    }
}
