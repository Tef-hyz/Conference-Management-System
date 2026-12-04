package com.conference.persistence;

import com.conference.model.Manuscript;

/** Storage contract used by the desktop workflow for optional manuscript attachments. */
public interface ManuscriptRepository extends ConferenceRepository {
    void saveManuscript(String paperId, Manuscript manuscript);

    /** Returns null for a submission with no attachment. */
    Manuscript.Format findManuscriptFormat(String paperId);

    /** Returns null for a submission with no attachment. */
    Manuscript findManuscript(String paperId);
}
