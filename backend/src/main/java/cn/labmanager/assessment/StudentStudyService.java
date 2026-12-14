package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StudentStudyService {
  private static final int PAGE_SIZE = 24;
  static final String ATTEMPT_REVIEW_OPEN =
      "(a.status='submitted' AND a.total_score IS NOT NULL AND (p.id IS NULL OR " + ExamRelease.REVIEW_OPEN + "))";
  private final Database database;
  private final AccessControl access;
  private final AnswerPaper paper;
  private final AnswerWorkspaceService workspace;

  public StudentStudyService(
      Database database,
      AccessControl access,
      AnswerPaper paper,
      AnswerWorkspaceService workspace) {
    this.database = database;
    this.access = access;
    this.paper = paper;
    this.workspace = workspace;
  }

  @Transactional
  public Object attemptStudy(long attemptId) {
    var attempt = owned(attemptId);
    var publication = workspace.publication(attempt);
    boolean reviewOpen =
        ExamRelease.visibility(publication, true, System.currentTimeMillis()).reviewOpen();
    boolean active = isActive(attempt);
    if (!active && (!"submitted".equals(attempt.get("status")) || attempt.get("total_score") == null || !reviewOpen))
      return fields("favorites", List.of(), "drafts", List.of());
    var identities = new HashSet<String>();
    for (var row :
        database.list(
            "SELECT identity_key FROM student_question_favorites WHERE owner_id=?",
            access.user().id())) identities.add(row.get("identity_key").toString());
    var favorites =
        paper.fromSnapshot(attempt.get("paper_snapshot")).stream()
            .filter(question -> identities.contains(identity(question.id(), attempt, publication)))
            .map(AnswerPaper.Question::id)
            .toList();
    // Keep old answer pages able to load favorites without retrieving historical drafts.
    return fields("favorites", favorites, "drafts", List.of());
  }

  @Transactional
  public Object setFavorite(long attemptId, String questionKey, boolean favorite) {
    var attempt = owned(attemptId);
    var question = question(attempt, questionKey);
    var publication = workspace.publication(attempt);
    if (!isActive(attempt)
        && (!"submitted".equals(attempt.get("status")) || attempt.get("total_score") == null
            || !ExamRelease.visibility(publication, true, System.currentTimeMillis()).reviewOpen()))
      throw new BusinessException(HttpStatus.FORBIDDEN, "此题暂不可收藏，请等待答卷开放回看");
    var identity = identity(questionKey, attempt, publication);
    long owner = access.user().id();
    if (favorite) {
      database.execute(
          "INSERT INTO"
              + " student_question_favorites(owner_id,identity_key,source_attempt_id,question_key,question_type,chapter,prompt)"
              + " VALUES(?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id",
          owner,
          identity,
          attemptId,
          questionKey,
          question.type(),
          Objects.toString(question.chapter(), ""),
          Objects.toString(question.prompt(), ""));
    } else {
      database.execute(
          "DELETE FROM student_question_favorites WHERE owner_id=? AND identity_key=?",
          owner,
          identity);
    }
    return Map.of("favorite", favorite);
  }

  @Transactional(readOnly = true)
  public Object favorites(int page, String chapter, String type) {
    long owner = access.user().id();
    requireOutsideExam(owner, "收藏夹");
    if (page < 1
        || page > 10000
        || chapter.length() > 100
        || !List.of("", "single", "judgment", "ordering", PythonCompletion.TYPE, DiagramPlacement.TYPE).contains(type))
      throw new BusinessException("收藏筛选条件无效");
    var parameters = new ArrayList<Object>();
    parameters.add(owner);
    StringBuilder filter = new StringBuilder();
    if (!chapter.isBlank()) {
      filter.append(" AND ").append(ATTEMPT_REVIEW_OPEN).append(" AND LOCATE(?, f.chapter)>0");
      parameters.add(chapter.strip());
    }
    if (!type.isEmpty()) {
      filter.append(" AND ").append(ATTEMPT_REVIEW_OPEN).append(" AND f.question_type=?");
      parameters.add(type);
    }
    parameters.add(PAGE_SIZE + 1);
    parameters.add((page - 1) * PAGE_SIZE);
    var rows =
        database.list(
            "SELECT f.id,f.source_attempt_id,f.question_key,f.prompt,f.chapter,f.question_type,"
                + " f.created_at,COALESCE(p.title,'信息科技随堂练习') source_title,"
                + " CASE WHEN "
                + ATTEMPT_REVIEW_OPEN
                + " THEN 1 ELSE 0 END viewable"
                + " FROM student_question_favorites f JOIN account_answer_attempts a"
                + " ON a.id=f.source_attempt_id AND a.owner_id=f.owner_id"
                + " LEFT JOIN assessment_attempt_links l ON l.attempt_id=a.id"
                + " LEFT JOIN assessment_publications p ON p.id=l.publication_id WHERE f.owner_id=?"
                + filter
                + " ORDER BY f.id DESC LIMIT ? OFFSET ?",
            parameters.toArray());
    var items =
        rows.stream()
            .limit(PAGE_SIZE)
            .map(
                row -> {
                  boolean viewable = ExamRelease.truth(row.get("viewable"));
                  return fields(
                      "id",
                      row.get("id"),
                      "sourceTitle",
                      row.get("source_title"),
                      "createdAt",
                      row.get("created_at"),
                      "viewable",
                      viewable,
                      "attemptId",
                      viewable ? row.get("source_attempt_id") : null,
                      "questionKey",
                      viewable ? row.get("question_key") : null,
                      "prompt",
                      viewable ? row.get("prompt") : null,
                      "chapter",
                      viewable ? row.get("chapter") : null,
                      "type",
                      viewable ? row.get("question_type") : null);
                })
            .toList();
    return fields("items", items, "hasMore", rows.size() > PAGE_SIZE);
  }

  @Transactional
  public void removeFavorite(long id) {
    database.execute(
        "DELETE FROM student_question_favorites WHERE id=? AND owner_id=?", id, access.user().id());
  }

  void requireOutsideExam(long owner, String section) {
    requireOutsideExam(database, owner, section);
  }

  static void requireOutsideExam(Database database, long owner, String section) {
    if (database.count(
            "SELECT COUNT(*) FROM account_answer_attempts WHERE owner_id=? AND mode='exam'"
                + " AND status='in_progress' AND deadline_at>UTC_TIMESTAMP(3)",
            owner)
        > 0) throw new BusinessException(HttpStatus.FORBIDDEN, "考试进行中，交卷后才能查看" + section);
  }

  private Map<String, Object> owned(long attemptId) {
    return database.one(
        "SELECT * FROM account_answer_attempts WHERE id=? AND owner_id=? FOR UPDATE",
        attemptId,
        access.user().id());
  }

  private AnswerPaper.Question question(Map<String, Object> attempt, String key) {
    return paper.fromSnapshot(attempt.get("paper_snapshot")).stream()
        .filter(question -> question.id().equals(key))
        .findFirst()
        .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "这道题不属于当前答卷"));
  }

  private static boolean isActive(Map<String, Object> attempt) {
    return "in_progress".equals(attempt.get("status"))
        && (attempt.get("deadline_at") == null
            || java.time.Instant.parse(attempt.get("deadline_at").toString()).toEpochMilli()
                > System.currentTimeMillis());
  }

  static String identity(
      String questionKey, Map<String, Object> attempt, Map<String, Object> publication) {
    if (questionKey.matches("q[0-9]+v[0-9]+")) return "bank:" + questionKey;
    return "paper:"
        + (publication == null ? attempt.get("paper_version") : publication.get("id"))
        + ":"
        + questionKey;
  }
}
