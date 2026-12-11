package com.conference;

import com.conference.controller.DesktopController;
import com.conference.controller.DesktopController.Session;
import com.conference.model.*;
import com.conference.persistence.DerbyConferenceRepository;
import com.conference.persistence.StorageException;
import com.conference.service.AssignmentService;
import com.conference.service.ConflictChecker;
import com.conference.service.DecisionService;
import com.conference.service.ReviewService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.DriverManager;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

public class DerbyWorkflowTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private Path database;
    private DerbyConferenceRepository repo;
    private DesktopController app;

    @Before public void setUp() {
        database = folder.getRoot().toPath().resolve("conference");
        openDatabase();
    }

    @After public void closeDatabase() {
        repo.close();
    }

    @Test public void submissionSurvivesRestart() {
        assertEquals(6, repo.findAllUsers().size());
        assertEquals(1, repo.findAllPapers().size());
        assertEquals(ConferencePhase.SUBMISSION, repo.getConfiguration().getPhase());
        Session author = app.login("ALICE@CITYU.EDU.HK", "123456");
        String id = submit(author, List.of());
        reopen();

        assertEquals(6, repo.findAllUsers().size());
        assertEquals(2, repo.findAllPapers().size());
        assertEquals(2, repo.findAuditEvents().stream().filter(e -> e.getAction().equals("PAPER_SUBMITTED")).count());
        var restored = app.authorWorkspace(login("U001")).papers().stream()
                .filter(paper -> paper.id().equals(id)).findFirst().orElseThrow();
        assertEquals("Learning from Citations", restored.title());
        assertEquals("An original abstract.", restored.abstractText());
        assertEquals(List.of("Machine Learning"), restored.topics());
        assertEquals(PaperStatus.SUBMITTED, restored.status());
    }

    @Test public void enforcesTitleLengthLimit() {
        Session author = login("U001");
        String titleAtLimit = "A".repeat(2048);
        int auditCount = repo.findAuditEvents().size();

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () ->
                app.submitPaper(author, titleAtLimit + "B", "An abstract.", List.of("NLP"), List.of("City University"), List.of()));
        assertEquals("Paper title must be 2048 characters or fewer.", error.getMessage());
        assertEquals(1, repo.findAllPapers().size());
        assertEquals(auditCount, repo.findAuditEvents().size());

        String id = app.submitPaper(author, titleAtLimit, "An abstract.", List.of("NLP"), List.of("City University"), List.of());
        assertEquals(titleAtLimit, repo.findPaper(id).getTitle());
    }

    @Test public void preservesAuthorsAndWithdrawalRights() {
        String third = app.register("Third Author", "third@example.org", "Other University",
                "password", true, false, List.of());
        String id = submit(login("U001"), List.of(third, "U002", third));
        reopen();

        assertEquals(List.of("U001", third, "U002"), repo.findPaper(id).getAuthorIds());
        assertEquals(List.of("City University", "Other University", "HKU", "Affiliated Laboratory"),
                repo.findPaper(id).getInstitutions());
        Session coAuthor = login("U002");
        assertFalse(app.authorWorkspace(coAuthor).papers().get(0).canWithdraw());
        assertThrows(IllegalStateException.class, () -> app.withdraw(coAuthor, id));
        app.withdraw(login("U001"), id);
        assertEquals(PaperStatus.WITHDRAWN, repo.findPaper(id).getStatus());
    }

    @Test public void twoReviewsUnlockDecision() {
        Session chair = startReview();
        assertEquals(2, app.autoAssign(chair, "P001").assigned());
        Paper beforeReviews = repo.findPaper("P001");
        assertNotSame(beforeReviews, repo.findPaper("P001"));
        assertEquals(List.of("U003", "U004"), beforeReviews.getAssignedReviewerIds());
        assertEquals(1, repo.countPendingReviews("U003"));

        Session reviewer = login("U003");
        app.submitReview(reviewer, "P001", 1, 3, "Specific first review.");
        assertEquals(0, app.reviewerWorkspace(reviewer).pending());
        assertEquals(List.of("P001"), repo.findPaperIdsByReviewer("U003"));
        assertThrows(IllegalStateException.class, () -> app.submitReview(reviewer, "P001", 2, 3, "Duplicate"));
        Session chairWithGap = login("U006");
        assertEquals(1, app.chairWorkspace(chairWithGap).papers().get(0).gap());
        assertThrows(IllegalStateException.class, () -> app.advance(chairWithGap, ConferencePhase.DECISION));

        app.submitReview(login("U004"), "P001", 5, 5, "Specific second review.");
        Session decisionChair = login("U006");
        assertEquals(0, app.chairWorkspace(decisionChair).papers().get(0).gap());
        assertTrue(new DecisionService(repo).isReady(beforeReviews));
        app.advance(decisionChair, ConferencePhase.DECISION);
        assertThrows(IllegalArgumentException.class, () -> app.publish(decisionChair, "P001", false, ""));
        app.publish(decisionChair, "P001", true, "");
        assertThrows(IllegalStateException.class, () -> app.publish(decisionChair, "P001", false, "Too late"));
        assertNotNull(repo.findPaper("P001").getDecisionTime());
        reopen();

        assertEquals(PaperStatus.ACCEPTED, repo.findPaper("P001").getStatus());
        assertEquals("U006", repo.findPaper("P001").getDecisionBy());
        List<String> feedback = app.feedback(login("U001"), "P001");
        assertEquals(3, feedback.size());
        assertTrue(feedback.get(1).contains("Specific first review."));
        assertTrue(feedback.stream().noneMatch(line -> line.contains("U003") || line.contains("U004")));
    }

    @Test public void conflictRevokesReviewerAccess() {
        ReviewerRole detached = repo.findUser("U003").getRole(ReviewerRole.class);
        Session chair = startReview();
        app.assign(chair, "P001", "U003");
        Session reviewer = login("U003");
        app.submitReview(reviewer, "P001", 4, 3, "Historical comment.");
        app.declareConflict(reviewer, "P001");

        assertTrue(detached.getDeclaredConflicts().isEmpty());
        assertNull(new ReviewService(repo).getAssignedPaperView(detached, "P001"));
        assertTrue(app.reviewerWorkspace(reviewer).assignments().isEmpty());
        assertEquals(1, repo.findReviewsByPaper("P001").size());
        Session currentChair = login("U006");
        assertEquals(0, app.chairPaper(currentChair, "P001").summary().reviews().size());
        assertThrows(IllegalStateException.class, () -> app.assign(currentChair, "P001", "U003"));
        assertThrows(IllegalStateException.class, () -> app.assign(currentChair, "P001", "U005"));
        assertEquals(1, app.autoAssign(currentChair, "P001").shortfall());
    }

    @Test public void replacesReviewerAndKeepsHistory() {
        Session chair = login("U006");
        app.configure(chair, 1, 1, 3, 2);
        app.advance(chair, ConferencePhase.REVIEW);
        app.assign(chair, "P001", "U003");
        app.submitReview(login("U003"), "P001", 1, 3, "Cancelled review.");
        chair = login("U006");
        app.unassign(chair, "P001", "U003");
        assertEquals(1, app.chairWorkspace(chair).papers().get(0).gap());
        app.assign(chair, "P001", "U004");
        app.submitReview(login("U004"), "P001", 4, 5, "Replacement review.");
        chair = login("U006");
        app.advance(chair, ConferencePhase.DECISION);
        app.publish(chair, "P001", false, "Editorial scope");
        assertEquals(2, repo.findReviewsByPaper("P001").size());
        assertEquals("Editorial scope", repo.findPaper("P001").getOverrideReason());
        var feedback = app.feedback(login("U001"), "P001");
        assertEquals(2, feedback.size());
        assertTrue(feedback.get(1).contains("Replacement review."));
    }

    @Test public void auditFailureRollsBackAssignment() throws Exception {
        Session chair = startReview();
        prohibitAudit("REVIEWER_ASSIGNED");
        int events = repo.findAuditEvents().size();
        assertThrows(StorageException.class, () -> app.assign(chair, "P001", "U003"));
        assertEquals(events, repo.findAuditEvents().size());
        assertEquals(PaperStatus.SUBMITTED, repo.findPaper("P001").getStatus());
        assertTrue(repo.findPaper("P001").getAssignedReviewerIds().isEmpty());
        assertEquals(0, repo.countPendingReviews("U003"));
        reopen();
        assertEquals(PaperStatus.SUBMITTED, repo.findPaper("P001").getStatus());
    }

    @Test public void auditFailureRollsBackReview() throws Exception {
        Session chair = startReview();
        app.assign(chair, "P001", "U003");
        prohibitAudit("REVIEW_SUBMITTED");
        Session reviewer = login("U003");
        assertThrows(StorageException.class, () -> app.submitReview(reviewer, "P001", 4, 2, "Rolled back."));
        assertEquals(1, repo.countPendingReviews("U003"));
        assertTrue(repo.findReviewsByPaper("P001").isEmpty());
    }

    @Test public void auditFailureRollsBackDecision() throws Exception {
        Session chair = login("U006");
        app.configure(chair, 1, 3, 3, 2);
        app.advance(chair, ConferencePhase.REVIEW);
        app.assign(chair, "P001", "U003");
        app.submitReview(login("U003"), "P001", 5, 5, "Ready for publication.");
        Session decisionChair = login("U006");
        app.advance(decisionChair, ConferencePhase.DECISION);
        prohibitAudit("FINAL_DECISION");
        assertThrows(StorageException.class, () -> app.publish(decisionChair, "P001", true, ""));
        reopen();
        Paper restored = repo.findPaper("P001");
        assertEquals(PaperStatus.UNDER_REVIEW, restored.getStatus());
        assertNull(restored.getDecisionTime());
        assertNull(restored.getDecisionBy());
        assertEquals(1, repo.findReviewsByPaper("P001").size());
        Session author = login("U001");
        assertThrows(IllegalStateException.class, () -> app.feedback(author, "P001"));
    }

    @Test public void checksRolesAndAnonymity() {
        String multi = app.register("Dual Role", "dual@example.org", "Independent", "password",
                true, true, List.of("NLP"));
        assertThrows(IllegalArgumentException.class, () -> app.register("Dup", "DUAL@EXAMPLE.ORG", "Independent",
                "password", true, false, List.of()));
        Session member = app.login(multi, "password");
        assertEquals(List.of(DesktopController.Role.AUTHOR, DesktopController.Role.REVIEWER), member.roles());
        assertThrows(IllegalStateException.class, () -> app.grantChair(member, multi));
        assertThrows(IllegalStateException.class, () -> app.audit(member));
        assertThrows(IllegalStateException.class, () -> app.feedback(member, "P001"));
        Session chair = login("U006");
        assertThrows(IllegalStateException.class, () -> app.authorWorkspace(member));
        app.grantChair(chair, multi);
        app.advance(chair, ConferencePhase.REVIEW);
        app.assign(chair, "P001", multi);

        Session elevated = app.login(multi, "password");
        assertTrue(elevated.roles().contains(DesktopController.Role.CHAIR));
        AnonymousPaperView view = app.reviewerWorkspace(elevated).assignments().get(0).paper();
        assertEquals("P001", view.getPaperId());
        assertFalse(view.toString().contains("U001"));
        assertFalse(view.toString().contains("City University"));
        app.signOut(elevated);
        assertThrows(IllegalStateException.class, () -> app.reviewerWorkspace(elevated));
    }

    @Test public void eligibilityUsesStoredRecords() {
        Paper stale = repo.findPaper("P001");
        stale.addAssignedReviewer("U003");
        ReviewerRole detached = repo.findUser("U003").getRole(ReviewerRole.class);
        detached.declareConflict("P001");
        startReview();
        AssignmentService service = new AssignmentService(ConflictChecker.standard(), repo);
        assertTrue(service.isEligible(stale, detached));
        assertTrue(repo.findPaper("P001").getAssignedReviewerIds().isEmpty());
    }

    @Test public void manuscriptsSurviveRestart() throws Exception {
        Path pdf = pdfFixture("Author private filename.PDF");
        Path word = folder.getRoot().toPath().resolve("manuscript.docx");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(word))) {
            for (String entry : List.of("[Content_Types].xml", "word/document.xml")) {
                zip.putNextEntry(new ZipEntry(entry));
                zip.write("<fixture/>".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        Session author = login("U001");
        String pdfId = submitWithFile(author, pdf, List.of("U002"));
        String wordId = submitWithFile(author, word, List.of());
        reopen();

        assertEquals(Manuscript.Format.PDF, repo.findManuscriptFormat(pdfId));
        assertEquals(Manuscript.Format.DOCX, repo.findManuscriptFormat(wordId));
        assertNull(repo.findManuscript("P001"));
        Path exportedPdf = folder.getRoot().toPath().resolve("copy.pdf");
        Path exportedWord = folder.getRoot().toPath().resolve("copy.docx");
        app.exportManuscript(login("U002"), DesktopController.Role.AUTHOR, pdfId, exportedPdf, false);
        app.exportManuscript(login("U006"), DesktopController.Role.CHAIR, wordId, exportedWord, false);
        assertArrayEquals(Files.readAllBytes(pdf), Files.readAllBytes(exportedPdf));
        assertArrayEquals(Files.readAllBytes(word), Files.readAllBytes(exportedWord));
        assertEquals(2, repo.findAuditEvents().stream().filter(event -> event.getAction().equals("MANUSCRIPT_ATTACHED")).count());
    }

    @Test public void onlyEligibleReviewersCanExport() throws Exception {
        Path source = pdfFixture("Private author name.pdf");
        String id = submitWithFile(login("U001"), source, List.of());
        Path target = folder.getRoot().toPath().resolve("review-copy.pdf");
        Session otherAuthor = login("U002");
        assertThrows(IllegalStateException.class,
                () -> app.exportManuscript(otherAuthor, DesktopController.Role.AUTHOR, id, target, false));
        startReview();
        Session unassigned = login("U003");
        assertThrows(IllegalStateException.class,
                () -> app.exportManuscript(unassigned, DesktopController.Role.REVIEWER, id, target, false));
        assertFalse(Files.exists(target));

        app.assign(login("U006"), id, "U003");
        Session assigned = login("U003");
        var row = app.reviewerWorkspace(assigned).assignments().get(0);
        assertEquals(id, row.paper().getPaperId());
        assertEquals(Manuscript.Format.PDF, row.manuscriptFormat());
        assertFalse(row.toString().contains(source.getFileName().toString()));
        app.exportManuscript(assigned, DesktopController.Role.REVIEWER, id, target, false);
        assertArrayEquals(Files.readAllBytes(source), Files.readAllBytes(target));

        app.declareConflict(assigned, id);
        assertThrows(IllegalStateException.class,
                () -> app.exportManuscript(assigned, DesktopController.Role.REVIEWER, id, target, true));
        assertNotNull(repo.findManuscript(id));
    }

    @Test public void rejectsInvalidAttachments() throws Exception {
        Path wrong = folder.getRoot().toPath().resolve("renamed.pdf");
        Files.writeString(wrong, "This is a text file.");
        Path truncated = folder.getRoot().toPath().resolve("truncated.pdf");
        Files.writeString(truncated, "%PDF-1.7\n", StandardCharsets.US_ASCII);
        Path large = folder.getRoot().toPath().resolve("large.pdf");
        try (var channel = Files.newByteChannel(large, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            channel.position(Manuscript.MAX_BYTES).write(ByteBuffer.wrap(new byte[] {1}));
        }
        Session author = login("U001");
        int auditCount = repo.findAuditEvents().size();
        assertThrows(IllegalArgumentException.class, () -> submitWithFile(author, wrong, List.of()));
        var truncatedError = assertThrows(IllegalArgumentException.class,
                () -> submitWithFile(author, truncated, List.of()));
        assertTrue(truncatedError.getMessage().contains("PDF is damaged or unreadable"));
        assertThrows(IllegalArgumentException.class, () -> submitWithFile(author, large, List.of()));
        assertEquals(auditCount, repo.findAuditEvents().size());
        assertEquals(1, repo.findAllPapers().size());
    }

    @Test public void attachmentFailureRollsBackSubmission() throws Exception {
        Path source = pdfFixture("valid.pdf");
        try (var connection = DriverManager.getConnection("jdbc:derby:" + database);
             var statement = connection.createStatement()) {
            statement.executeUpdate("ALTER TABLE paper_manuscript ADD CONSTRAINT reject_pdf CHECK (file_format <> 'PDF')");
        }
        int before = repo.findAuditEvents().size();
        Session author = login("U001");
        assertThrows(StorageException.class, () -> submitWithFile(author, source, List.of()));
        assertEquals(1, repo.findAllPapers().size());
        assertEquals(before, repo.findAuditEvents().size());
    }

    @Test public void upgradesLegacySchema() throws Exception {
        String existing = submit(login("U001"), List.of("U002"));
        try (var connection = DriverManager.getConnection("jdbc:derby:" + database);
             var statement = connection.createStatement()) {
            statement.executeUpdate("DROP TABLE paper_manuscript");
            statement.executeUpdate("UPDATE schema_version SET version_no = 1");
        }
        reopen();
        assertEquals(List.of("U001", "U002"), repo.findPaper(existing).getAuthorIds());
        assertEquals(6, repo.findAllUsers().size());
        assertNull(repo.findManuscript(existing));
        String newPaper = submitWithFile(login("U001"), pdfFixture("new.pdf"), List.of());
        reopen();
        assertEquals(Manuscript.Format.PDF, repo.findManuscriptFormat(newPaper));
        assertEquals(3, repo.findAllPapers().size());
    }

    private Path pdfFixture(String filename) throws Exception {
        Path path = folder.getRoot().toPath().resolve(filename);
        try (var document = new PDDocument()) {
            document.addPage(new PDPage());
            document.save(path.toFile());
        }
        return path;
    }

    private String submitWithFile(Session author, Path file, List<String> coAuthors) {
        return app.submitPaper(author, "Manuscript submission", "An abstract for the uploaded manuscript.",
                List.of("Machine Learning"), List.of("Affiliated Laboratory"), coAuthors, file);
    }

    private void reopen() {
        repo.close();
        openDatabase();
    }

    private void openDatabase() {
        repo = new DerbyConferenceRepository(database);
        app = new DesktopController(repo);
    }

    private Session startReview() {
        Session chair = login("U006");
        app.advance(chair, ConferencePhase.REVIEW);
        return chair;
    }

    private Session login(String id) { return app.login(id, "123456"); }

    private String submit(Session author, List<String> coAuthors) {
        return app.submitPaper(author, "Learning from Citations", "An original abstract.",
                List.of("Machine Learning"), List.of("Affiliated Laboratory"), coAuthors);
    }

    private void prohibitAudit(String action) throws Exception {
        // Fixture-owned Derby constraint forces a real statement failure after the domain write.
        try (var connection = DriverManager.getConnection("jdbc:derby:" + database);
             var statement = connection.createStatement()) {
            statement.executeUpdate("ALTER TABLE audit_log ADD CONSTRAINT test_audit_rejection CHECK (action_name <> '"
                    + action + "')");
        }
    }
}
