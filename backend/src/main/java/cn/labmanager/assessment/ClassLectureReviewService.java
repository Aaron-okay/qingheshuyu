package cn.labmanager.assessment;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import cn.labmanager.security.CurrentUser;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ClassLectureReviewService {
  private static final String SOURCE_FIELDS =
      "p.id,p.title,p.mode,p.class_id,c.name AS class_name,p.duration_minutes,p.practice_feedback,";
  private static final String OWN_SOURCE = " AND (p.owner_id=? OR ?=1)";
  private static final String FINISHED_REGULAR =
      " AND p.purpose='regular' AND (p.status='closed' OR " + ExamRelease.CLASS_ENDED + ")";

  private final Database database;
  private final AccessControl access;
  private final AssessmentAnalysisService analysis;
  private final AssessmentClassService classes;
  private final AnswerPaper paper;

  ClassLectureReviewService(Database database, AccessControl access,
      AssessmentAnalysisService analysis, AssessmentClassService classes, AnswerPaper paper) {
    this.database = database;
    this.access = access;
    this.analysis = analysis;
    this.classes = classes;
    this.paper = paper;
  }

  record Source(String id, String title, String mode, String classId, String className,
      int durationMinutes, String practiceFeedback) {}

  record Review(Source source, String basis, LectureRecommendations.Decision signals) {}

  record DraftQuestion(String id, String label) {}

  record Draft(Source source, long revision, List<DraftQuestion> questions) {}

  record Overview(Review latest, List<Draft> drafts) {}

  record Original(int number, AnswerPaper.Question question) {}

  @Transactional(readOnly = true)
  public Overview overview(long classId) {
    access.classAccess(classId);
    var actor = access.user();
    var latest = database.list(
        "SELECT " + SOURCE_FIELDS + "p.closes_at FROM assessment_publications p"
            + " JOIN classes c ON c.id=p.class_id WHERE p.class_id=?"
            + OWN_SOURCE + FINISHED_REGULAR + " ORDER BY " + ExamRelease.CLASS_CLOSE + " DESC,p.id DESC LIMIT 1",
        classId, actor.id(), isAdmin(actor));
    Review review = null;
    if (!latest.isEmpty()) {
      var source = source(latest.get(0));
      var report = analysis.report(id(source.id()), null);
      review = new Review(source, report.attemptBasis(), LectureRecommendations.evaluate(report));
    }
    var drafts = database.list(
        "SELECT " + SOURCE_FIELDS + "p.paper_snapshot,d.question_keys,d.revision"
            + " FROM assessment_lecture_drafts d JOIN assessment_publications p ON p.id=d.source_publication_id"
            + " JOIN classes c ON c.id=p.class_id WHERE d.owner_id=? AND p.class_id=?"
            + " AND d.published_publication_id IS NULL AND JSON_LENGTH(d.question_keys)>0"
            + OWN_SOURCE + FINISHED_REGULAR + " ORDER BY d.updated_at DESC,p.id DESC",
        actor.id(), classId, actor.id(), isAdmin(actor));
    return new Overview(review, drafts.stream().map(row -> toDraft(row, row)).toList());
  }

  @Transactional
  public Draft setQuestion(long sourceId, Map<String, Object> body) {
    var actor = access.user();
    var row = authorizedSource(sourceId, actor, true);
    var questionId = text(body, "questionId", 80);
    if (!(body.get("included") instanceof Boolean included))
      throw new BusinessException("请选择加入或移出订正草稿");
    if (paper.fromSnapshot(row.get("paper_snapshot")).stream().noneMatch(question -> question.id().equals(questionId)))
      throw new BusinessException("订正题目须来自原任务");
    var existing = lockDraft(actor.id(), sourceId);
    var keys = new LinkedHashSet<String>();
    long revision = 1;
    if (existing != null) {
      revision = number(existing, "revision");
      if (existing.get("published_publication_id") == null) keys.addAll(questionKeys(existing));
    }
    boolean changed = included ? keys.add(questionId) : keys.remove(questionId);
    if (changed) {
      if (existing == null) {
        database.execute(
            "INSERT INTO assessment_lecture_drafts(owner_id,source_publication_id,question_keys) VALUES(?,?,?)",
            actor.id(), sourceId, database.json(keys));
      } else {
        database.execute(
            "UPDATE assessment_lecture_drafts SET question_keys=?,revision=revision+1,published_publication_id=NULL"
                + " WHERE owner_id=? AND source_publication_id=?",
            database.json(keys), actor.id(), sourceId);
        revision++;
      }
    }
    return new Draft(source(row), revision, draftQuestions(row, keys));
  }

  @Transactional(readOnly = true)
  public Original original(long sourceId, String questionId) {
    var row = authorizedSource(sourceId, access.user(), false);
    var questions = paper.fromSnapshot(row.get("paper_snapshot"));
    for (int index = 0; index < questions.size(); index++) {
      var question = questions.get(index);
      if (question.id().equals(questionId)) return new Original(index + 1, question);
    }
    throw new BusinessException(HttpStatus.NOT_FOUND, "该题不在原试卷中");
  }

  @Transactional
  public Map<String, Object> publish(long sourceId, Map<String, Object> body) {
    var actor = access.user();
    authorizedSource(sourceId, actor, true);
    var draft = lockDraft(actor.id(), sourceId);
    var currentRevision = integer(body, "draftRevision", 1, Integer.MAX_VALUE);
    if (draft == null || currentRevision != number(draft, "revision"))
      throw new BusinessException(HttpStatus.CONFLICT, "订正草稿已更新，请重新打开查看");
    if (draft.get("published_publication_id") != null)
      return fields("id", draft.get("published_publication_id"));
    if (questionKeys(draft).isEmpty()) throw new BusinessException("请先加入要订正的题目");
    var request = new java.util.HashMap<>(body);
    request.put("questionKeys", questionKeys(draft));
    var result = classes.correction(sourceId, request);
    database.execute(
        "UPDATE assessment_lecture_drafts SET published_publication_id=? WHERE owner_id=? AND source_publication_id=?",
        id(result.get("id")), actor.id(), sourceId);
    return result;
  }

  private Map<String, Object> authorizedSource(long sourceId, CurrentUser actor, boolean lock) {
    var row = database.one(
        "SELECT " + SOURCE_FIELDS + "p.paper_snapshot FROM assessment_publications p"
            + " JOIN classes c ON c.id=p.class_id WHERE p.id=?"
            + OWN_SOURCE + FINISHED_REGULAR + (lock ? " FOR UPDATE" : ""),
        sourceId, actor.id(), isAdmin(actor));
    access.classAccess(id(row.get("class_id")));
    return row;
  }

  private Map<String, Object> lockDraft(long actorId, long sourceId) {
    var rows = database.list(
        "SELECT question_keys,revision,published_publication_id FROM assessment_lecture_drafts"
            + " WHERE owner_id=? AND source_publication_id=? FOR UPDATE",
        actorId, sourceId);
    return rows.isEmpty() ? null : rows.get(0);
  }

  private List<String> questionKeys(Map<String, Object> row) {
    return ((List<?>) database.parse(row.get("question_keys").toString())).stream()
        .map(String.class::cast).toList();
  }

  private Draft toDraft(Map<String, Object> sourceRow, Map<String, Object> draft) {
    return new Draft(source(sourceRow), number(draft, "revision"), draftQuestions(sourceRow, questionKeys(draft)));
  }

  private List<DraftQuestion> draftQuestions(Map<String, Object> row, java.util.Collection<String> keys) {
    var questions = paper.fromSnapshot(row.get("paper_snapshot"));
    var selected = new java.util.ArrayList<DraftQuestion>();
    for (int index = 0; index < questions.size(); index++) {
      var question = questions.get(index);
      if (!keys.contains(question.id())) continue;
      String prompt = Objects.toString(question.prompt(), "");
      if (prompt.length() > 48) prompt = prompt.substring(0, 48) + "…";
      selected.add(new DraftQuestion(question.id(), "第 " + (index + 1) + " 题 · "
          + (prompt.isBlank() ? "图片题" : prompt)));
    }
    return List.copyOf(selected);
  }

  private static long number(Map<String, Object> row, String column) {
    return ((Number) row.get(column)).longValue();
  }

  private static Source source(Map<String, Object> row) {
    return new Source(row.get("id").toString(), row.get("title").toString(),
        row.get("mode").toString(), row.get("class_id").toString(),
        row.get("class_name").toString(), (int) number(row, "duration_minutes"),
        Objects.toString(row.get("practice_feedback"), "score_and_explanation"));
  }

  private static int isAdmin(CurrentUser actor) {
    return "admin".equals(actor.role()) ? 1 : 0;
  }
}
