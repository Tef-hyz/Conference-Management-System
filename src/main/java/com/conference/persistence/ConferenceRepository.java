package com.conference.persistence;

import com.conference.model.Paper;
import com.conference.model.Review;
import com.conference.model.ReviewerRole;
import com.conference.model.UserAccount;
import com.conference.model.ConferenceConfiguration;
import com.conference.model.AuditEvent;
import com.conference.model.PaperStatus;

import java.util.List;

/**
 * Repository abstraction (Dependency Inversion Principle):
 * roles and services depend on this interface, not on any concrete storage.
 * Implementations provide file snapshots or Derby-backed relational storage.
 */
public interface ConferenceRepository {

    // ---- ID generation ----
    String nextUserId();

    String nextPaperId();

    String nextReviewId();

    // ---- Users ----
    void saveUser(UserAccount user);

    UserAccount findUser(String userId);

    List<UserAccount> findAllUsers();

    List<ReviewerRole> findAllReviewers();

    // ---- Papers ----
    void savePaper(Paper paper);

    Paper findPaper(String paperId);

    List<Paper> findAllPapers();

    List<Paper> findPapersByAuthor(String authorId);

    /** Derives reverse navigation from Paper's single authoritative assignment list. */
    default List<String> findPaperIdsByReviewer(String reviewerId) {
        List<String> ids = new java.util.ArrayList<String>();
        for (Paper paper : findAllPapers())
            if (paper.getStatus() != PaperStatus.WITHDRAWN && paper.hasAssignedReviewer(reviewerId))
                ids.add(paper.getPaperId());
        return ids;
    }

    /** Completion is derived from stored reviews, never maintained as a second cache. */
    default int countPendingReviews(String reviewerId) {
        java.util.Set<String> completed = new java.util.HashSet<String>();
        for (Review review : findReviewsByReviewer(reviewerId)) completed.add(review.getPaperId());
        int pending = 0;
        for (String paperId : findPaperIdsByReviewer(reviewerId))
            if (!completed.contains(paperId)) pending++;
        return pending;
    }

    // ---- Reviews ----
    void saveReview(Review review);

    List<Review> findReviewsByPaper(String paperId);

    List<Review> findReviewsByReviewer(String reviewerId);

    /** Flushes the current state to persistent storage. */
    void persist();

    /** Commits related changes together and rolls back on failure. */
    void transaction(Runnable action);

    /** Runs a transaction that returns a result after the commit succeeds. */
    default <T> T transact(java.util.function.Supplier<T> action) {
        java.util.concurrent.atomic.AtomicReference<T> result = new java.util.concurrent.atomic.AtomicReference<>();
        transaction(() -> result.set(action.get()));
        return result.get();
    }

    ConferenceConfiguration getConfiguration();

    void saveConfiguration(ConferenceConfiguration configuration);

    void recordAudit(AuditEvent event);

    List<AuditEvent> findAuditEvents();
}
