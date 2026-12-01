package com.conference.model;

import com.conference.persistence.ConferenceRepository;
import com.conference.service.WorkflowRules;
import java.util.*;

/** Submission ownership is the first author ID; co-authors can read status and feedback. */
public class AuthorRole extends ConferenceRole {
    private static final long serialVersionUID = 1L;

    public AuthorRole(UserAccount account) { super(account); }

    public Paper submitPaper(String title, String abstractText, List<String> topics,
            List<String> institutions, ConferenceRepository repo) {
        return submitPaper(title, abstractText, topics, institutions, List.of(), repo);
    }

    public Paper submitPaper(String title, String abstractText, List<String> topics,
            List<String> institutions, List<String> coAuthorIds, ConferenceRepository repo) {
        return repo.transact(() -> {
            UserAccount current = WorkflowRules.requireRole(repo, account.getUserId(), AuthorRole.class).getAccount();
            WorkflowRules.requirePhase(repo, ConferencePhase.SUBMISSION);
            if (institutions == null || institutions.isEmpty())
                throw new IllegalArgumentException("Author institutions must not be empty.");
            Set<String> authors = new LinkedHashSet<>();
            Set<String> affiliations = new LinkedHashSet<>();
            authors.add(current.getUserId());
            affiliations.add(current.getInstitution());
            if (coAuthorIds != null) {
                for (String id : coAuthorIds) {
                    UserAccount co = repo.findUser(id);
                    if (co == null || co.getRole(AuthorRole.class) == null)
                        throw new IllegalArgumentException("Co-author must be a registered Author: " + id);
                    authors.add(co.getUserId());
                    affiliations.add(co.getInstitution());
                }
            }
            for (String value : institutions) {
                if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException("Institution must not be empty.");
                affiliations.add(value.trim());
            }
            Paper paper = new Paper(repo.nextPaperId(), title, abstractText, topics, List.copyOf(authors), List.copyOf(affiliations));
            repo.savePaper(paper);
            repo.recordAudit(new AuditEvent("PAPER_SUBMITTED", current.getUserId(), paper.getPaperId(), "Authors=" + authors));
            return paper;
        });
    }

    public boolean withdrawPaper(String paperId, ConferenceRepository repo) {
        return repo.transact(() -> {
            WorkflowRules.requireRole(this, repo);
            if (repo.getConfiguration().getPhase() == ConferencePhase.DECISION) return false;
            Paper paper = repo.findPaper(paperId);
            if (paper == null || !paper.getSubmittingAuthorId().equals(account.getUserId())
                    || (paper.getStatus() != PaperStatus.SUBMITTED && paper.getStatus() != PaperStatus.UNDER_REVIEW)) return false;
            for (String id : List.copyOf(paper.getAssignedReviewerIds())) paper.removeAssignedReviewer(id);
            paper.setStatus(PaperStatus.WITHDRAWN);
            repo.savePaper(paper);
            repo.recordAudit(new AuditEvent("PAPER_WITHDRAWN", account.getUserId(), paper.getPaperId(),
                    "Assignments removed; reviewer capacity released."));
            return true;
        });
    }

    @Override public String getRoleName() { return "Author"; }
}
