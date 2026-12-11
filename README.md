# Conference Management System

Project 2 is a Java Swing desktop application backed by Apache Derby Embedded over JDBC.

## Build, test and run

Use JDK 17 or later and Maven 3.9 or later. Run from the folder containing `pom.xml`.

```sh
mvn clean package
mvn exec:java
```

`mvn test` runs the JUnit 4 suite. Packaging also produces a runnable JAR with Derby included.

```sh
java -jar target/conference-review-system-2.0.jar
```

On first launch, the app creates `data/conference-derby` and seeds the demo accounts and one sample submission. The sample submission has no attached file. Later launches reopen the same database. To run a separate demo, point the application to a fresh directory.

```sh
mvn -Dconference.db.path=target/demo-conference exec:java
```

The application leaves any Project 1 `.ser` and `.ser.bak` files in place. Derby tests use isolated temporary directories. The original file-repository regression suite uses independent fixtures under `target/test-data`.

## Demo accounts

All demo accounts use password `123456`. Sign in with an ID or an email.

| Role | User ID | Email | Reviewer expertise |
| --- | --- | --- | --- |
| Author | U001 | alice@cityu.edu.hk | |
| Author | U002 | bob@hku.hk | |
| Reviewer | U003 | carol@polyu.hk | Machine Learning, NLP |
| Reviewer | U004 | dave@ust.hk | Machine Learning, Computer Vision |
| Reviewer | U005 | erin@cityu.edu.hk | Databases |
| Chair | U006 | lee@cuhk.edu.hk | |

## Try the complete workflow

1. Sign in as **U001**. Open **My papers → New submission**. Enter a title, abstract and the topic `Machine Learning`. Use **Choose file…** to attach a Word or PDF manuscript. The sample submission **P001** is also ready for assignment.
2. Sign in as **U006**. Open **Conference settings → Advance to Review**. Open each paper under **All papers → Reviewer assignments** and select **Auto-assign**. With the default settings, both papers match **U003** and **U004**.
3. Sign in as **U003**, then **U004**. In each account, open both papers under **Assigned papers** and select **Write review**. Submit a score, confidence and comments. Check the pending workload under **Submitted reviews**.
4. Sign in as **U006**. Use **Review progress** to confirm that each active paper has two valid reviews. In **Conference settings**, advance to Decision. Open each paper and select **Publish decision**. Supply a reason if the decision differs from the recommendation.
5. Sign in as **U001** and open the paper from **My papers** to read the anonymous feedback. Exit and relaunch using the same database path to check the published result.

## Manuscript files

A submission can include one optional `.pdf`, `.docx` or `.doc` file up to 20 MiB. The file is saved in Derby together with the paper. Existing Derby databases gain attachment storage on launch, and existing submissions can still be opened.

The paper details offer **Save manuscript** to its authors, the Chair and eligible assigned reviewers. Reviewers receive the submitted copy under a generated filename. Remove author names, affiliations, tracked changes and identifying document metadata before attaching your review copy.

## Workflow rules

- Submissions and conference settings are open during Submission. Only the first author may withdraw an active paper, and only before Decision. A registered Author can be added as a co-author. Co-authors can read the paper’s status and released feedback.
- Chair advances the conference from Submission to Review to Decision. Every active paper needs the configured number of valid reviews before Decision. The **Review progress** filters show undecided papers or papers with missing reviews.
- Assignment checks author identity, shared institutions, declared conflicts, workload, duplicate assignments and the configured cap of one or two reviewers. Automatic assignment ranks eligible reviewers by topic matches, then pending workload, then reviewer ID. Topic matching ignores case and surrounding spaces.
- A pending assignment uses one slot of reviewer capacity until a review is submitted or the assignment is removed. Withdrawals, Chair unassignments and conflict-driven removals preserve historical reviews while excluding them from valid review counts and feedback. Conflict declarations are frozen in the Decision phase.
- Final decisions use valid reviews only. Scores and confidence are 1–5. The unweighted mean at or above the acceptance threshold recommends acceptance. A score spread at or above the disagreement threshold flags disagreement. Overrides require a reason, and published decisions are permanent.
- Public registration supports Author, Reviewer or both. A Chair grants the Chair role from **Conference settings**. Multi-role accounts can switch workspaces using the role selector. Reviewers receive only anonymous manuscript projections. Avoid putting identifying information in titles, abstracts or review comments.

The Swing views call an authenticated application controller and shared business services. The JDBC DAO saves related state changes and their audit records in a single transaction. The established conflict strategies apply to assignment eligibility and valid review checks.
