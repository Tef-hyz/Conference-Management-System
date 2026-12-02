CREATE TABLE schema_version (version_no INT PRIMARY KEY);
CREATE TABLE id_counter (entity CHAR(1) PRIMARY KEY, last_id INT NOT NULL);
CREATE TABLE account (
    user_id VARCHAR(32) PRIMARY KEY,
    full_name VARCHAR(512) NOT NULL,
    email VARCHAR(512) NOT NULL,
    email_key VARCHAR(512) NOT NULL UNIQUE,
    institution VARCHAR(1024) NOT NULL,
    password_hash VARCHAR(256)
);
CREATE TABLE account_role (
    user_id VARCHAR(32) NOT NULL REFERENCES account(user_id),
    role_name VARCHAR(16) NOT NULL CHECK (role_name IN ('Author', 'Reviewer', 'Chair')),
    PRIMARY KEY (user_id, role_name)
);
CREATE TABLE reviewer_profile (
    user_id VARCHAR(32) PRIMARY KEY REFERENCES account(user_id),
    max_workload INT NOT NULL CHECK (max_workload > 0)
);
CREATE TABLE reviewer_expertise (
    user_id VARCHAR(32) NOT NULL REFERENCES reviewer_profile(user_id),
    position_no INT NOT NULL,
    topic VARCHAR(1024) NOT NULL,
    PRIMARY KEY (user_id, position_no),
    UNIQUE (user_id, topic)
);
CREATE TABLE reviewer_conflict (
    user_id VARCHAR(32) NOT NULL REFERENCES reviewer_profile(user_id),
    target_id VARCHAR(32) NOT NULL,
    PRIMARY KEY (user_id, target_id)
);
CREATE TABLE paper (
    paper_id VARCHAR(32) PRIMARY KEY,
    title VARCHAR(2048) NOT NULL,
    abstract_text CLOB NOT NULL,
    paper_status VARCHAR(16) NOT NULL CHECK (paper_status IN
        ('SUBMITTED', 'UNDER_REVIEW', 'ACCEPTED', 'REJECTED', 'WITHDRAWN')),
    decision_by VARCHAR(32) REFERENCES account(user_id),
    decision_time VARCHAR(40),
    override_reason CLOB
);
CREATE TABLE paper_author (
    paper_id VARCHAR(32) NOT NULL REFERENCES paper(paper_id),
    position_no INT NOT NULL CHECK (position_no >= 0),
    user_id VARCHAR(32) NOT NULL REFERENCES account(user_id),
    PRIMARY KEY (paper_id, position_no),
    UNIQUE (paper_id, user_id)
);
CREATE INDEX paper_author_user ON paper_author(user_id);
CREATE TABLE paper_topic (
    paper_id VARCHAR(32) NOT NULL REFERENCES paper(paper_id),
    position_no INT NOT NULL,
    topic VARCHAR(1024) NOT NULL,
    PRIMARY KEY (paper_id, position_no),
    UNIQUE (paper_id, topic)
);
CREATE TABLE paper_institution (
    paper_id VARCHAR(32) NOT NULL REFERENCES paper(paper_id),
    position_no INT NOT NULL,
    institution VARCHAR(1024) NOT NULL,
    PRIMARY KEY (paper_id, position_no),
    UNIQUE (paper_id, institution)
);
CREATE TABLE reviewer_assignment (
    paper_id VARCHAR(32) NOT NULL REFERENCES paper(paper_id),
    slot_no INT NOT NULL CHECK (slot_no BETWEEN 0 AND 1),
    reviewer_id VARCHAR(32) NOT NULL REFERENCES reviewer_profile(user_id),
    PRIMARY KEY (paper_id, slot_no),
    UNIQUE (paper_id, reviewer_id)
);
CREATE INDEX assignment_reviewer ON reviewer_assignment(reviewer_id);
CREATE TABLE paper_review (
    review_id VARCHAR(32) PRIMARY KEY,
    paper_id VARCHAR(32) NOT NULL REFERENCES paper(paper_id),
    reviewer_id VARCHAR(32) NOT NULL REFERENCES reviewer_profile(user_id),
    score INT NOT NULL CHECK (score BETWEEN 1 AND 5),
    confidence INT NOT NULL CHECK (confidence BETWEEN 1 AND 5),
    comments CLOB NOT NULL,
    UNIQUE (paper_id, reviewer_id)
);
CREATE INDEX review_reviewer ON paper_review(reviewer_id);
CREATE TABLE conference_settings (
    singleton_id INT PRIMARY KEY CHECK (singleton_id = 1),
    required_reviews INT NOT NULL CHECK (required_reviews BETWEEN 1 AND 2),
    max_workload INT NOT NULL CHECK (max_workload BETWEEN 1 AND 100),
    acceptance DOUBLE NOT NULL CHECK (acceptance BETWEEN 1 AND 5),
    disagreement INT NOT NULL CHECK (disagreement BETWEEN 1 AND 4),
    phase VARCHAR(16) NOT NULL CHECK (phase IN ('SUBMISSION', 'REVIEW', 'DECISION'))
);
CREATE TABLE audit_log (
    event_no BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurred_at VARCHAR(40) NOT NULL,
    action_name VARCHAR(64) NOT NULL,
    user_id VARCHAR(32) NOT NULL,
    subject_id VARCHAR(32) NOT NULL,
    details CLOB NOT NULL
);
