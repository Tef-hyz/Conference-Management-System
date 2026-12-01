package com.conference.service;

import com.conference.model.*;
import com.conference.persistence.ConferenceRepository;

/** Shared guards resolve roles from the current repository state. */
public final class WorkflowRules {
    private WorkflowRules() { }

    public static void requireRole(ConferenceRole role, ConferenceRepository repo) {
        if (role == null) throw missingRole();
        requireRole(repo, role.getAccount().getUserId(), role.getClass());
    }

    public static <T extends ConferenceRole> T requireRole(ConferenceRepository repo, String userId, Class<T> type) {
        UserAccount account = repo.findUser(userId);
        T role = account == null ? null : account.getRole(type);
        if (role == null || !account.getUserId().equals(userId)) throw missingRole();
        return role;
    }

    private static IllegalStateException missingRole() {
        return new IllegalStateException("This account does not have the required role.");
    }

    public static void requirePhase(ConferenceRepository repo, ConferencePhase phase) {
        if (repo.getConfiguration().getPhase() != phase)
            throw new IllegalStateException("This operation requires the " + phase + " phase.");
    }
}
