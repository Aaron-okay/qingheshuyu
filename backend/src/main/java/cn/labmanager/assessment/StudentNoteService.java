package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StudentNoteService {
  private static final int PAGE_SIZE = 24;
  private final Database database;
  private final AccessControl access;
  private final AnswerPaper paper;
  private final AnswerWorkspaceService workspace;
  private final StudentStudyService study;

  public StudentNoteService(
      Database database,
      AccessControl access,
      AnswerPaper paper,
      AnswerWorkspaceService workspace,
      StudentStudyService study) {
    this.database = database;
    this.access = access;
    this.paper = paper;
    this.workspace = workspace;
    this.study = study;
  }

  @Transactional
  public List<Map<String, Object>> forAttempt(long attemptId) {
    long owner = access.user().id();
    study.requireOutsideExam(owner, "笔记");
    reviewAttempt(attemptId, owner);
    return database.list(
        "SELECT id,question_key,content,revision FROM student_question_notes"
            + " WHERE attempt_id=? AND owner_id=?",
        attemptId,
        owner);
  }

  @Transactional
  public Object save(long attemptId, String questionKey, String content, long version) {
    long owner = access.user().id();
    study.requireOutsideExam(owner, "笔记");
    var attempt = reviewAttempt(attemptId, owner);
    var question =
        paper.fromSnapshot(attempt.get("paper_snapshot")).stream()
            .filter(item -> item.id().equals(questionKey))
            .findFirst()
            .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "这道题不属于当前答卷"));
    if (content == null || content.isBlank() || content.length() > 4000)
      throw new BusinessException("笔记须填写 1～4000 字");
    var rows =
        database.list(
            "SELECT id,revision FROM student_question_notes WHERE attempt_id=? AND owner_id=? AND"
                + " question_key=?",
            attemptId,
            owner,
            questionKey);
    long current = rows.isEmpty() ? 0 : ((Number) rows.get(0).get("revision")).longValue();
    if (current != version) throw new BusinessException(HttpStatus.CONFLICT, "笔记已修改，请刷新后重试");
    if (rows.isEmpty()) {
      database.execute(
          "INSERT INTO"
              + " student_question_notes(owner_id,attempt_id,question_key,chapter,prompt,content)"
              + " VALUES(?,?,?,?,?,?)",
          owner,
          attemptId,
          questionKey,
          Objects.toString(question.chapter(), ""),
          Objects.toString(question.prompt(), ""),
          content.strip());
    } else {
      database.execute(
          "UPDATE student_question_notes SET content=?,revision=revision+1 WHERE id=? AND"
              + " owner_id=?",
          content.strip(),
          rows.get(0).get("id"),
          owner);
    }
    return database.one(
        "SELECT id,question_key,content,revision FROM student_question_notes"
            + " WHERE attempt_id=? AND owner_id=? AND question_key=?",
        attemptId,
        owner,
        questionKey);
  }

  @Transactional(readOnly = true)
  public Object list(int page, String keyword) {
    long owner = access.user().id();
    study.requireOutsideExam(owner, "笔记");
    if (page < 1 || page > 10000 || keyword.length() > 100) throw new BusinessException("笔记搜索参数无效");
    String text = keyword.strip();
    var rows =
        database.list(
            "SELECT n.id,n.attempt_id,n.question_key,n.chapter,n.prompt,n.content,n.updated_at,"
                + " COALESCE(p.title,'信息科技随堂练习') source_title"
                + " FROM student_question_notes n JOIN account_answer_attempts a"
                + " ON a.id=n.attempt_id AND a.owner_id=n.owner_id"
                + " LEFT JOIN assessment_attempt_links l ON l.attempt_id=a.id"
                + " LEFT JOIN assessment_publications p ON p.id=l.publication_id"
                + " WHERE n.owner_id=? AND "
                + StudentStudyService.ATTEMPT_REVIEW_OPEN
                + " AND (?='' OR LOCATE(?, n.content)>0 OR LOCATE(?, n.chapter)>0 OR LOCATE(?,"
                + " n.prompt)>0) ORDER BY n.updated_at DESC,n.id DESC LIMIT ? OFFSET ?",
            owner,
            text,
            text,
            text,
            text,
            PAGE_SIZE + 1,
            (page - 1) * PAGE_SIZE);
    return fields(
        "items", rows.stream().limit(PAGE_SIZE).toList(), "hasMore", rows.size() > PAGE_SIZE);
  }

  @Transactional
  public void remove(long id) {
    long owner = access.user().id();
    study.requireOutsideExam(owner, "笔记");
    var note =
        database.one(
            "SELECT attempt_id FROM student_question_notes WHERE id=? AND owner_id=?", id, owner);
    reviewAttempt(Long.parseLong(note.get("attempt_id").toString()), owner);
    database.execute("DELETE FROM student_question_notes WHERE id=? AND owner_id=?", id, owner);
  }

  private Map<String, Object> reviewAttempt(long id, long owner) {
    var attempt =
        database.one(
            "SELECT * FROM account_answer_attempts WHERE id=? AND owner_id=? FOR UPDATE",
            id,
            owner);
    if (!"submitted".equals(attempt.get("status"))
        || !ExamRelease.visibility(workspace.publication(attempt), true, System.currentTimeMillis())
            .reviewOpen()) throw new BusinessException(HttpStatus.FORBIDDEN, "答卷尚未开放回看");
    return attempt;
  }
}
