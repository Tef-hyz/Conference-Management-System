CREATE TABLE paper_manuscript (
    paper_id VARCHAR(32) PRIMARY KEY REFERENCES paper(paper_id),
    file_format VARCHAR(4) NOT NULL CHECK (file_format IN ('PDF', 'DOCX', 'DOC')),
    file_data BLOB(20M) NOT NULL
);
