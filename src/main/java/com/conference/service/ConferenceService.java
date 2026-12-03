package com.conference.service;

import com.conference.model.*;
import com.conference.persistence.ConferenceRepository;

/** Settings are editable during Submission, and phases progress forward. */
public class ConferenceService {
    private final ConferenceRepository repo;

    public ConferenceService(ConferenceRepository repo) { this.repo = repo; }

    public void configure(ChairRole chair, int count, int workload, double acceptance, int disagreement) {
        repo.transaction(() -> {
            WorkflowRules.requireRole(chair, repo);
            WorkflowRules.requirePhase(repo, ConferencePhase.SUBMISSION);
            ConferenceConfiguration settings = new ConferenceConfiguration(count, workload, acceptance, disagreement,
                    ConferencePhase.SUBMISSION);
            repo.saveConfiguration(settings);
            for (ReviewerRole reviewer : repo.findAllReviewers()) {
                reviewer.setMaxWorkload(workload);
                repo.saveUser(reviewer.getAccount());
            }
            repo.recordAudit(new AuditEvent("CONFERENCE_CONFIGURED", chair.getAccount().getUserId(), "-", settings.toString()));
        });
    }

    public void changePhase(ChairRole chair, ConferencePhase next) {
        repo.transaction(() -> {
            WorkflowRules.requireRole(chair, repo);
            ConferenceConfiguration current = repo.getConfiguration();
            if (next == null || next.ordinal() != current.getPhase().ordinal() + 1)
                throw new IllegalStateException("Phases must progress Submission → Review → Decision.");
            if (next == ConferencePhase.DECISION) {
                DecisionService decisions = new DecisionService(repo);
                for (Paper paper : repo.findAllPapers()) {
                    if (paper.getStatus() != PaperStatus.WITHDRAWN && !decisions.isReady(paper))
                        throw new IllegalStateException("Required reviews are incomplete for " + paper.getPaperId() + ".");
                }
            }
            repo.saveConfiguration(current.withPhase(next));
            repo.recordAudit(new AuditEvent("PHASE_CHANGED", chair.getAccount().getUserId(), "-", current.getPhase() + " → " + next));
        });
    }

    public void grantChair(ChairRole actor, String userId) {
        repo.transaction(() -> {
            WorkflowRules.requireRole(actor, repo);
            UserAccount target = repo.findUser(userId);
            if (target == null) throw new IllegalArgumentException("User not found.");
            if (target.getRole(ChairRole.class) != null) throw new IllegalArgumentException("This account already has the Chair role.");
            target.addRole(new ChairRole(target));
            repo.saveUser(target);
            repo.recordAudit(new AuditEvent("CHAIR_GRANTED", actor.getAccount().getUserId(), "-", "Target=" + target.getUserId()));
        });
    }
}
