package com.conference.persistence;

import com.conference.model.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** JDBC DAO for the conference. Returned domain objects are freshly loaded snapshots. */
public final class DerbyConferenceRepository implements ManuscriptRepository, AutoCloseable {
    private static final int SCHEMA_VERSION = 2;
    private static final String ACCOUNT_FIELDS = "user_id, full_name, email, institution, password_hash";
    private static final String PAPER_FIELDS = "p.paper_id, p.title, p.abstract_text, p.paper_status, "
            + "p.decision_by, p.decision_time, p.override_reason";
    private static final String REVIEW_FIELDS = "review_id, paper_id, reviewer_id, score, confidence, comments";
    private final DerbyDatabase db;

    public DerbyConferenceRepository(Path databasePath) {
        Path path = databasePath.toAbsolutePath().normalize();
        try {
            Files.createDirectories(path.getParent());
        } catch (IOException e) {
            throw new StorageException("Could not create the Derby data directory.", e);
        }
        db = new DerbyDatabase("jdbc:derby:" + path);
        db.initialize(this::initializeSchema);
    }

    private void initializeSchema() {
        boolean exists = db.read(connection -> {
            try (ResultSet tables = connection.getMetaData().getTables(null, "APP", "SCHEMA_VERSION", null)) {
                return tables.next();
            }
        });
        if (!exists) {
            runSchemaScript("/derby-schema.sql");
            for (String entity : List.of("U", "P", "R")) {
                db.update("INSERT INTO id_counter (entity, last_id) VALUES (?, 0)", entity);
            }
            saveConfiguration(new ConferenceConfiguration());
            DemoData.seed(this);
            db.update("INSERT INTO schema_version (version_no) VALUES (1)");
        }

        List<Integer> versions = db.query("SELECT version_no FROM schema_version", row -> row.getInt(1));
        if (versions.equals(List.of(1))) {
            runSchemaScript("/derby-manuscript.sql");
            db.update("UPDATE schema_version SET version_no = ?", SCHEMA_VERSION);
        } else if (!versions.equals(List.of(SCHEMA_VERSION))) {
            throw new IllegalStateException("Unsupported conference database schema version.");
        }
    }

    private void runSchemaScript(String resource) {
        try (InputStream schema = getClass().getResourceAsStream(resource)) {
            if (schema == null) throw new IOException("Missing Derby schema resource: " + resource);
            String statements = new String(schema.readAllBytes(), StandardCharsets.UTF_8);
            db.read(connection -> {
                try (Statement statement = connection.createStatement()) {
                    for (String sql : statements.split(";")) {
                        if (!sql.isBlank()) statement.executeUpdate(sql.trim());
                    }
                }
                return null;
            });
        } catch (IOException e) {
            throw new StorageException("Could not read the Derby schema.", e);
        }
    }

    @Override public void transaction(Runnable action) { db.transaction(action); }

    @Override public void persist() { /* JDBC writes commit through transaction(). */ }

    @Override public void close() { db.shutdown(); }

    @Override public String nextUserId() { return nextId("U"); }

    @Override public String nextPaperId() { return nextId("P"); }

    @Override public String nextReviewId() { return nextId("R"); }

    private String nextId(String entity) {
        return transact(() -> {
            db.update("UPDATE id_counter SET last_id = last_id + 1 WHERE entity = ?", entity);
            int number = db.query("SELECT last_id FROM id_counter WHERE entity = ?", row -> row.getInt(1), entity).get(0);
            return String.format(Locale.ROOT, "%s%03d", entity, number);
        });
    }

    @Override public UserAccount findUser(String identity) {
        if (identity == null || identity.isBlank()) return null;
        String key = identity.trim();
        return db.read(connection -> {
            List<UserAccount> users = db.query("SELECT " + ACCOUNT_FIELDS
                    + " FROM account WHERE user_id = ? OR email_key = ?", DerbyConferenceRepository::readAccount,
                    key.toUpperCase(Locale.ROOT), key.toLowerCase(Locale.ROOT));
            return users.isEmpty() ? null : loadRoles(users.get(0));
        });
    }

    @Override public List<UserAccount> findAllUsers() {
        return loadUsers("SELECT " + ACCOUNT_FIELDS + " FROM account ORDER BY user_id");
    }

    @Override public List<ReviewerRole> findAllReviewers() {
        return loadUsers("SELECT " + ACCOUNT_FIELDS + " FROM account a WHERE EXISTS "
                + "(SELECT 1 FROM reviewer_profile rp WHERE rp.user_id = a.user_id) ORDER BY user_id")
                .stream().map(user -> user.getRole(ReviewerRole.class)).toList();
    }

    private List<UserAccount> loadUsers(String sql) {
        return db.read(connection -> db.query(sql, DerbyConferenceRepository::readAccount)
                .stream().map(this::loadRoles).toList());
    }

    private static UserAccount readAccount(ResultSet row) throws SQLException {
        return UserAccount.restore(row.getString(1), row.getString(2), row.getString(3),
                row.getString(4), row.getString(5));
    }

    private UserAccount loadRoles(UserAccount account) {
        String id = account.getUserId();
        for (String role : strings("SELECT role_name FROM account_role WHERE user_id = ? ORDER BY role_name", id)) {
            account.addRole(switch (role) {
                case "Author" -> new AuthorRole(account);
                case "Reviewer" -> loadReviewer(account);
                case "Chair" -> new ChairRole(account);
                default -> throw new IllegalStateException("Unknown persisted role " + role);
            });
        }
        return account;
    }

    private ReviewerRole loadReviewer(UserAccount account) {
        String id = account.getUserId();
        ReviewerRole reviewer = new ReviewerRole(account);
        reviewer.setMaxWorkload(db.query("SELECT max_workload FROM reviewer_profile WHERE user_id = ?",
                row -> row.getInt(1), id).get(0));
        strings("SELECT topic FROM reviewer_expertise WHERE user_id = ? ORDER BY position_no", id)
                .forEach(reviewer::addExpertiseTopic);
        strings("SELECT target_id FROM reviewer_conflict WHERE user_id = ? ORDER BY target_id", id)
                .forEach(reviewer::declareConflict);
        reviewer.attachRepository(this);
        return reviewer;
    }

    @Override public void saveUser(UserAccount user) {
        transaction(() -> {
            String id = user.getUserId();
            String email = user.getEmail();
            String emailKey = email.toLowerCase(Locale.ROOT);
            if (!strings("SELECT user_id FROM account WHERE email_key = ? AND user_id <> ?", emailKey, id).isEmpty())
                throw new IllegalArgumentException("Email is already registered.");
            int updated = db.update("UPDATE account SET full_name = ?, email = ?, email_key = ?, institution = ?, "
                    + "password_hash = ? WHERE user_id = ?", user.getName(), email, emailKey, user.getInstitution(),
                    user.getPasswordHash(), id);
            if (updated == 0) {
                db.update("INSERT INTO account (" + ACCOUNT_FIELDS + ", email_key) VALUES (?, ?, ?, ?, ?, ?)",
                        id, user.getName(), email, user.getInstitution(), user.getPasswordHash(), emailKey);
            }
            List<String> storedRoles = strings("SELECT role_name FROM account_role WHERE user_id = ?", id);
            for (ConferenceRole role : user.getRoles()) {
                if (!storedRoles.contains(role.getRoleName()))
                    db.update("INSERT INTO account_role (user_id, role_name) VALUES (?, ?)", id, role.getRoleName());
            }
            ReviewerRole reviewer = user.getRole(ReviewerRole.class);
            if (reviewer != null) saveReviewer(reviewer);
        });
    }

    private void saveReviewer(ReviewerRole reviewer) {
        String id = reviewer.getAccount().getUserId();
        if (db.update("UPDATE reviewer_profile SET max_workload = ? WHERE user_id = ?",
                reviewer.getMaxWorkload(), id) == 0) {
            db.update("INSERT INTO reviewer_profile (user_id, max_workload) VALUES (?, ?)", id, reviewer.getMaxWorkload());
        }
        replaceOrdered("reviewer_expertise", "user_id", "position_no", "topic", id, reviewer.getExpertiseTopics());
        db.update("DELETE FROM reviewer_conflict WHERE user_id = ?", id);
        for (String conflict : reviewer.getDeclaredConflicts())
            db.update("INSERT INTO reviewer_conflict (user_id, target_id) VALUES (?, ?)", id, conflict);
        reviewer.attachRepository(this);
    }

    @Override public Paper findPaper(String id) {
        if (id == null || id.isBlank()) return null;
        List<Paper> papers = loadPapers(" WHERE p.paper_id = ?", id.trim().toUpperCase(Locale.ROOT));
        return papers.isEmpty() ? null : papers.get(0);
    }

    @Override public List<Paper> findAllPapers() { return loadPapers(""); }

    @Override public List<Paper> findPapersByAuthor(String authorId) {
        return loadPapers(" WHERE EXISTS (SELECT 1 FROM paper_author a WHERE a.paper_id = p.paper_id AND a.user_id = ?)",
                authorId);
    }

    private List<Paper> loadPapers(String filter, Object... values) {
        return db.read(connection -> db.query("SELECT " + PAPER_FIELDS + " FROM paper p" + filter + " ORDER BY p.paper_id",
                row -> new PaperRow(row.getString(1), row.getString(2), row.getString(3), row.getString(4),
                        row.getString(5), row.getString(6), row.getString(7)), values)
                .stream().map(this::loadPaper).toList());
    }

    private Paper loadPaper(PaperRow row) {
        String id = row.id();
        return Paper.restore(id, row.title(), row.abstractText(),
                strings("SELECT topic FROM paper_topic WHERE paper_id = ? ORDER BY position_no", id),
                strings("SELECT user_id FROM paper_author WHERE paper_id = ? ORDER BY position_no", id),
                strings("SELECT institution FROM paper_institution WHERE paper_id = ? ORDER BY position_no", id),
                strings("SELECT reviewer_id FROM reviewer_assignment WHERE paper_id = ? ORDER BY slot_no", id),
                PaperStatus.valueOf(row.status()), row.decisionBy(), row.decisionTime(), row.overrideReason());
    }

    @Override public void savePaper(Paper paper) {
        transaction(() -> {
            String id = paper.getPaperId();
            int updated = db.update("UPDATE paper SET title = ?, abstract_text = ?, paper_status = ?, decision_by = ?, "
                    + "decision_time = ?, override_reason = ? WHERE paper_id = ?", paper.getTitle(), paper.getAbstractText(),
                    paper.getStatus().name(), paper.getDecisionBy(), paper.getDecisionTime(), paper.getOverrideReason(), id);
            if (updated == 0) {
                db.update("INSERT INTO paper (paper_id, title, abstract_text, paper_status, decision_by, decision_time, "
                        + "override_reason) VALUES (?, ?, ?, ?, ?, ?, ?)", id, paper.getTitle(), paper.getAbstractText(),
                        paper.getStatus().name(), paper.getDecisionBy(), paper.getDecisionTime(), paper.getOverrideReason());
            }
            replaceOrdered("paper_author", "paper_id", "position_no", "user_id", id, paper.getAuthorIds());
            replaceOrdered("paper_topic", "paper_id", "position_no", "topic", id, paper.getTopics());
            replaceOrdered("paper_institution", "paper_id", "position_no", "institution", id, paper.getInstitutions());
            replaceOrdered("reviewer_assignment", "paper_id", "slot_no", "reviewer_id", id, paper.getAssignedReviewerIds());
        });
    }

    /** Identifiers come only from the DAO's fixed schema; all values are bound. */
    private void replaceOrdered(String table, String key, String order, String column, String id, List<String> values) {
        db.update("DELETE FROM " + table + " WHERE " + key + " = ?", id);
        String insert = "INSERT INTO " + table + " (" + key + ", " + order + ", " + column + ") VALUES (?, ?, ?)";
        for (int position = 0; position < values.size(); position++) db.update(insert, id, position, values.get(position));
    }

    @Override public void saveManuscript(String paperId, Manuscript manuscript) {
        transaction(() -> db.update("INSERT INTO paper_manuscript (paper_id, file_format, file_data) VALUES (?, ?, ?)",
                paperId, manuscript.format().name(), manuscript.content()));
    }

    @Override public Manuscript.Format findManuscriptFormat(String paperId) {
        return db.read(connection -> db.query("SELECT file_format FROM paper_manuscript WHERE paper_id = ?",
                row -> Manuscript.Format.valueOf(row.getString(1)), paperId).stream().findFirst().orElse(null));
    }

    @Override public Manuscript findManuscript(String paperId) {
        return db.read(connection -> db.query("SELECT file_format, file_data FROM paper_manuscript WHERE paper_id = ?",
                row -> new Manuscript(Manuscript.Format.valueOf(row.getString(1)), row.getBytes(2)),
                paperId).stream().findFirst().orElse(null));
    }

    @Override public List<String> findPaperIdsByReviewer(String reviewerId) {
        return db.read(connection -> strings("SELECT a.paper_id FROM reviewer_assignment a JOIN paper p ON a.paper_id = p.paper_id "
                + "WHERE a.reviewer_id = ? AND p.paper_status <> 'WITHDRAWN' ORDER BY a.paper_id", reviewerId));
    }

    @Override public int countPendingReviews(String reviewerId) {
        return db.read(connection -> db.query("""
                SELECT COUNT(*) FROM reviewer_assignment a JOIN paper p ON a.paper_id = p.paper_id
                WHERE a.reviewer_id = ? AND p.paper_status <> 'WITHDRAWN'
                AND NOT EXISTS (SELECT 1 FROM paper_review r WHERE r.paper_id = a.paper_id AND r.reviewer_id = a.reviewer_id)
                """, row -> row.getInt(1), reviewerId).get(0));
    }

    @Override public void saveReview(Review review) {
        transaction(() -> db.update("INSERT INTO paper_review (" + REVIEW_FIELDS + ") VALUES (?, ?, ?, ?, ?, ?)",
                review.getReviewId(), review.getPaperId(), review.getReviewerId(), review.getScore(),
                review.getConfidence(), review.getComments()));
    }

    @Override public List<Review> findReviewsByPaper(String paperId) {
        return loadReviews("paper_id", paperId);
    }

    @Override public List<Review> findReviewsByReviewer(String reviewerId) {
        return loadReviews("reviewer_id", reviewerId);
    }

    private List<Review> loadReviews(String column, String id) {
        return db.read(connection -> db.query("SELECT " + REVIEW_FIELDS + " FROM paper_review WHERE " + column
                + " = ? ORDER BY review_id", row -> new Review(row.getString(1), row.getString(2), row.getString(3),
                row.getInt(4), row.getInt(5), row.getString(6)), id));
    }

    @Override public ConferenceConfiguration getConfiguration() {
        return db.read(connection -> db.query("SELECT required_reviews, max_workload, acceptance, disagreement, phase "
                + "FROM conference_settings WHERE singleton_id = 1", row -> new ConferenceConfiguration(
                row.getInt(1), row.getInt(2), row.getDouble(3), row.getInt(4), ConferencePhase.valueOf(row.getString(5)))).get(0));
    }

    @Override public void saveConfiguration(ConferenceConfiguration settings) {
        Objects.requireNonNull(settings);
        transaction(() -> {
            Object[] values = {settings.getRequiredReviewers(), settings.getMaxWorkload(), settings.getAcceptanceThreshold(),
                    settings.getDisagreementThreshold(), settings.getPhase().name()};
            if (db.update("UPDATE conference_settings SET required_reviews = ?, max_workload = ?, acceptance = ?, "
                    + "disagreement = ?, phase = ? WHERE singleton_id = 1", values) == 0) {
                db.update("INSERT INTO conference_settings (required_reviews, max_workload, acceptance, disagreement, phase, "
                        + "singleton_id) VALUES (?, ?, ?, ?, ?, 1)", values);
            }
        });
    }

    @Override public void recordAudit(AuditEvent event) {
        transaction(() -> db.update("INSERT INTO audit_log (occurred_at, action_name, user_id, subject_id, details) "
                + "VALUES (?, ?, ?, ?, ?)", event.getTimestamp(), event.getAction(), event.getUserId(),
                event.getPaperId(), event.getDetails()));
    }

    @Override public List<AuditEvent> findAuditEvents() {
        return db.read(connection -> db.query("SELECT occurred_at, action_name, user_id, subject_id, details "
                + "FROM audit_log ORDER BY event_no", row -> new AuditEvent(row.getString(1), row.getString(2),
                row.getString(3), row.getString(4), row.getString(5))));
    }

    private List<String> strings(String sql, Object... values) {
        return db.query(sql, row -> row.getString(1), values);
    }

    private record PaperRow(String id, String title, String abstractText, String status,
                            String decisionBy, String decisionTime, String overrideReason) { }
}
