package cn.labmanager.assessment;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class AssessmentPublicationEditor {
  private final Database database;
  private final AccessControl access;
  private final AssessmentPaperService papers;
  private final AnswerPaper answerPaper;

  AssessmentPublicationEditor(
      Database database, AccessControl access, AssessmentPaperService papers, AnswerPaper answerPaper) {
    this.database = database;
    this.access = access;
    this.papers = papers;
    this.answerPaper = answerPaper;
  }

  @Transactional(readOnly = true)
  public Map<String, Object> detail(long publicationId) {
    var group = editableGroup(publicationId, false);
    var seed = group.get(0);
    return fields(
        "title", seed.get("title"),
        "mode", seed.get("mode"),
        "durationMinutes", seed.get("duration_minutes"),
        "classNames", group.stream().map(row -> row.get("class_name")).toList(),
        "revisionToken", revisionToken(seed),
        "questions", questions(seed));
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Map<String, Object> preview(long publicationId, Map<String, Object> body) {
    var seed = editableGroup(publicationId, false).get(0);
    requireCurrent(seed, body);
    return papers.previewQuestions(papers.revise(questions(seed), body));
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public void update(long publicationId, Map<String, Object> body) {
    String title = text(body, "title", 120);
    var group = editableGroup(publicationId, true);
    var seed = group.get(0);
    requireCurrent(seed, body);
    var revised = papers.revise(questions(seed), body);
    text(body, "previewSignature", 64);
    papers.checkPreview(body, revised);
    String snapshot = database.json(revised);
    int maximumScore = AssessmentPaperService.maximumScore(revised);
    for (var publication : group) {
      long id = id(publication.get("id"));
      database.execute(
          "UPDATE assessment_publications SET title=?,paper_snapshot=?,question_count=?,maximum_score=? WHERE id=?",
          title, snapshot, revised.size(), maximumScore, id);
      access.audit("revise_assessment_paper", "assessment_publication", id);
    }
    if (seed.get("publication_batch_id") != null)
      database.execute(
          "UPDATE assessment_publication_batches SET paper_version=? WHERE id=?",
          papers.signature(revised), id(seed.get("publication_batch_id")));
  }

  private List<Map<String, Object>> editableGroup(long publicationId, boolean lock) {
    var seed = database.one(
        "SELECT class_id,publication_batch_id FROM assessment_publications WHERE id=?", publicationId);
    access.classAccess(id(seed.get("class_id")));
    var actor = access.user();
    Object batchId = seed.get("publication_batch_id");
    // Student entry also locks its publication row before taking a snapshot.
    if (lock && batchId != null)
      database.one("SELECT id FROM assessment_publication_batches WHERE id=? FOR UPDATE", batchId);
    var group = database.list(
        """
        SELECT p.id,p.class_id,p.owner_id,p.title,p.mode,p.status,p.purpose,p.closes_at,
               p.duration_minutes,p.publication_batch_id,p.paper_snapshot
        FROM assessment_publications p
        WHERE
        """
            + (batchId == null ? " p.id=?" : " p.publication_batch_id=?")
            + " ORDER BY p.id" + (lock ? " FOR UPDATE" : ""),
        batchId == null ? publicationId : batchId);
    Instant now = Instant.now();
    for (var publication : group) {
      access.classAccess(id(publication.get("class_id")));
      if (!"admin".equals(actor.role()) && actor.id() != id(publication.get("owner_id")))
        throw new BusinessException(HttpStatus.FORBIDDEN, "只有发布人或管理员可以修改试卷");
      if (!"regular".equals(publication.get("purpose"))
          || !"published".equals(publication.get("status"))
          || !Instant.parse(publication.get("closes_at").toString()).isAfter(now))
        throw editClosed();
      long id = id(publication.get("id"));
      if (database.count(
          "SELECT EXISTS(SELECT 1 FROM assessment_attempt_links WHERE publication_id=?)"
              + " OR EXISTS(SELECT 1 FROM assessment_publications WHERE source_publication_id=?)",
          id, id) > 0) throw editClosed();
      publication.put("class_name", database.one(
          "SELECT name FROM classes WHERE id=?", id(publication.get("class_id"))).get("name"));
    }
    return group;
  }

  private List<AnswerPaper.Question> questions(Map<String, Object> publication) {
    return answerPaper.fromSnapshot(publication.get("paper_snapshot"));
  }

  private String revisionToken(Map<String, Object> publication) {
    return AssessmentPaperService.digest(
        database.json(List.of(publication.get("title"), publication.get("paper_snapshot"))));
  }

  private void requireCurrent(Map<String, Object> publication, Map<String, Object> body) {
    if (!revisionToken(publication).equals(text(body, "revisionToken", 64)))
      throw new BusinessException(HttpStatus.CONFLICT, "试卷已被修改，请关闭后重新打开");
  }

  private static BusinessException editClosed() {
    return new BusinessException(
        HttpStatus.CONFLICT, "仅所有班级均未结束且无人开答、未安排补测或订正时可以修改试卷");
  }
}
