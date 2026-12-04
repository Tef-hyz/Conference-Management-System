package com.conference.persistence;

import com.conference.model.*;
import java.util.Arrays;

/** Shared sample accounts and submission for a new conference. */
final class DemoData {
    static final String DEMO_PASSWORD = "123456";

    private DemoData() { }

    static void seed(ConferenceRepository repo) {
        UserAccount alice = new UserAccount(repo.nextUserId(), "Alice Chen", "alice@cityu.edu.hk", "City University");
        alice.setPassword(DEMO_PASSWORD);
        alice.addRole(new AuthorRole(alice));
        repo.saveUser(alice);

        UserAccount bob = new UserAccount(repo.nextUserId(), "Bob Li", "bob@hku.hk", "HKU");
        bob.setPassword(DEMO_PASSWORD);
        bob.addRole(new AuthorRole(bob));
        repo.saveUser(bob);

        UserAccount carol = new UserAccount(repo.nextUserId(), "Carol Wong", "carol@polyu.hk", "PolyU");
        carol.setPassword(DEMO_PASSWORD);
        ReviewerRole carolReviewer = new ReviewerRole(carol);
        carolReviewer.addExpertiseTopic("Machine Learning");
        carolReviewer.addExpertiseTopic("NLP");
        carol.addRole(carolReviewer);
        repo.saveUser(carol);

        UserAccount dave = new UserAccount(repo.nextUserId(), "Dave Smith", "dave@ust.hk", "HKUST");
        dave.setPassword(DEMO_PASSWORD);
        ReviewerRole daveReviewer = new ReviewerRole(dave);
        daveReviewer.addExpertiseTopic("Machine Learning");
        daveReviewer.addExpertiseTopic("Computer Vision");
        dave.addRole(daveReviewer);
        repo.saveUser(dave);

        UserAccount erin = new UserAccount(repo.nextUserId(), "Erin Zhang", "erin@cityu.edu.hk", "City University");
        erin.setPassword(DEMO_PASSWORD);
        ReviewerRole erinReviewer = new ReviewerRole(erin);
        erinReviewer.addExpertiseTopic("Databases");
        erin.addRole(erinReviewer);
        repo.saveUser(erin);

        UserAccount chairUser = new UserAccount(repo.nextUserId(), "Prof. Lee", "lee@cuhk.edu.hk", "CUHK");
        chairUser.setPassword(DEMO_PASSWORD);
        chairUser.addRole(new ChairRole(chairUser));
        repo.saveUser(chairUser);

        // One sample paper from Alice (City University) on ML.
        AuthorRole aliceAuthor = alice.getRole(AuthorRole.class);
        aliceAuthor.submitPaper(
                "Graph Neural Networks for Citation Recommendation",
                "We propose a graph neural network that recommends relevant citations "
                        + "by modelling the citation graph of a manuscript.",
                Arrays.asList("Machine Learning", "NLP"),
                Arrays.asList("City University"),
                repo);
    }
}
