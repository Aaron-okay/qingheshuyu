package cn.labmanager.assessment;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssessmentClassService {
  // A closed task counts a student as submitted even if a later practice attempt was abandoned.
  private static final String ROSTER_ATTEMPT =
      """
        SELECT link.attempt_id FROM assessment_attempt_links link
        JOIN account_answer_attempts candidate ON candidate.id=link.attempt_id
        WHERE link.publication_id=roster.publication_id AND link.student_id=roster.student_id
        ORDER BY CASE WHEN ? AND candidate.status='submitted' THEN 0 ELSE 1 END, link.attempt_id DESC
        LIMIT 1
      """;

  private final Database database;
  private final AccessControl access;
  private final AssessmentPaperService papers;
  private final StudentCredentialArchives credentialArchives;
  private final AnswerPaper answerPaper;
  private final PasswordEncoder passwords;
  private final AssessmentLiveUpdates live;
  private final SecureRandom random = new SecureRandom();

  public AssessmentClassService(
      Database database,
      AccessControl access,
      AssessmentPaperService papers,
      StudentCredentialArchives credentialArchives,
      AnswerPaper answerPaper,
      PasswordEncoder passwords, AssessmentLiveUpdates live) {
    this.database = database;
    this.access = access;
    this.papers = papers;
    this.credentialArchives = credentialArchives;
    this.answerPaper = answerPaper;
    this.passwords = passwords;
    this.live = live;
  }

  public List<Map<String, Object>> credentials(long classId) {
    return credentialArchives.roster(classId);
  }

  @Transactional
  public Map<String, Object> provision(long classId, Map<String, Object> body) {
    access.classAccess(classId);
    int retentionDays = credentialArchives.retentionDays(body);
    var students =
        database.list(
            "SELECT s.id,s.student_no,s.name FROM students s JOIN class_enrollments e ON"
                + " e.student_id=s.id WHERE e.class_id=? AND e.left_at IS NULL AND"
                + " s.status='active' ORDER BY s.id FOR UPDATE",
            classId);
    Set<String> selected = new HashSet<>();
    if (body.get("studentIds") instanceof List<?> ids)
      for (Object value : ids) selected.add(Long.toString(id(value)));
    if (!selected.isEmpty()
        && !students.stream().map(row -> row.get("id").toString()).toList().containsAll(selected))
      throw new BusinessException("选择的学生不在当前班级");
    if (Boolean.TRUE.equals(body.get("reset")) && selected.isEmpty())
      throw new BusinessException("重置口令时须选择学生");
    var issued = new ArrayList<StudentCredentialArchives.IssuedCredential>();
    for (var student : students) {
      if (!selected.isEmpty() && !selected.contains(student.get("id"))) continue;
      long studentId = id(student.get("id"));
      var existing = database.list("SELECT id,username FROM users WHERE student_id=?", studentId);
      if (!existing.isEmpty() && !Boolean.TRUE.equals(body.get("reset"))) continue;
      String alphabet = "23456789abcdefghjkmnpqrstuvwxyz";
      var secret = new StringBuilder();
      for (int i = 0; i < 8; i++) secret.append(alphabet.charAt(random.nextInt(alphabet.length())));
      String passwordHash = passwords.encode(secret);
      if (existing.isEmpty())
        database.insert(
            "users",
            fields(
                "username",
                "student:" + studentId,
                "password_hash",
                passwordHash,
                "display_name",
                student.get("name"),
                "role",
                "student",
                "student_id",
                studentId,
                "can_manage_support",
                0));
      else {
        database.execute(
            "UPDATE users SET password_hash=?,display_name=?,status='active' WHERE id=? AND"
                + " role='student'",
            passwordHash,
            student.get("name"),
            existing.get(0).get("id"));
        database.execute(
            "DELETE FROM SPRING_SESSION WHERE PRINCIPAL_NAME=?", existing.get(0).get("username"));
        credentialArchives.revoke(studentId);
      }
      issued.add(
          new StudentCredentialArchives.IssuedCredential(
              studentId,
              new StudentCredentialArchives.Credential(
                  student.get("student_no").toString(),
                  student.get("name").toString(),
                  secret.toString()),
              passwordHash));
    }
    if (!issued.isEmpty())
      access.audit(Boolean.TRUE.equals(body.get("reset")) ? "reset_student_access" : "issue_student_access",
          "class", classId, new AccessControl.AuditScope(List.of(), List.of(Long.toString(classId)), issued.size()));
    var credentials =
        issued.stream().map(StudentCredentialArchives.IssuedCredential::credential).toList();
    var archive = credentialArchives.retain(classId, retentionDays, issued);
    String workbook =
        credentials.isEmpty()
            ? ""
            : Base64.getEncoder().encodeToString(StudentCredentialArchives.workbook(credentials));
    return fields(
        "credentials",
        credentials,
        "count",
        credentials.size(),
        "workbook",
        workbook,
        "archive",
        archive);
  }

  @Transactional
  public Map<String, Object> publish(Map<String, Object> body) {
    long classId = id(body.get("classId"));
    access.classAccess(classId);
    database.one("SELECT id FROM classes WHERE id=? AND status='active' FOR UPDATE", classId);
    String mode = choice(body, "mode", "practice", "exam");
    var questions = papers.prepare(body);
    papers.checkPreview(body, questions);
    return createPublication(
        body, classId, mode, questions, currentRoster(classId), "regular", null);
  }

  @Transactional
  public Map<String, Object> publishBatch(Map<String, Object> body) {
    String requestKey = text(body, "requestKey", 32);
    if (!requestKey.matches("[0-9a-f]{32}")) throw new BusinessException("发布请求无效，请重新打开发布窗口");
    var schedules = targetSchedules(body);
    long ownerId = access.user().id();
    String fingerprint = AssessmentPaperService.digest(database.json(body));
    database.execute(
        "INSERT INTO assessment_publication_batches(owner_id,request_key,request_fingerprint)"
            + " VALUES(?,?,?) ON DUPLICATE KEY UPDATE id=id",
        ownerId,
        requestKey,
        fingerprint);
    var batch =
        database.one(
            "SELECT id,request_fingerprint,paper_version FROM assessment_publication_batches"
                + " WHERE owner_id=? AND request_key=? FOR UPDATE",
            ownerId,
            requestKey);
    long batchId = id(batch.get("id"));
    if (!fingerprint.equals(batch.get("request_fingerprint")))
      throw new BusinessException(HttpStatus.CONFLICT, "这次发布的内容已变化，请重新提交");
    if (batch.get("paper_version") == null) {
      var classNames = new LinkedHashMap<Long, String>();
      for (long classId : schedules.keySet()) {
        var schoolClass =
            database.one(
                "SELECT name FROM classes WHERE id=? AND status='active' FOR UPDATE", classId);
        classNames.put(classId, schoolClass.get("name").toString());
      }
      String mode = choice(body, "mode", "practice", "exam");
      var questions = papers.prepare(body);
      papers.checkPreview(body, questions);
      if (body.get("preflightSignature") != null) {
        var snapshot = preflightSummary(body, schedules, mode, questions);
        if (!snapshot.get("signature").equals(body.get("preflightSignature")))
          throw new BusinessException(HttpStatus.CONFLICT, "名单、账号或发布设置已变化，请重新核对");
        if (Boolean.TRUE.equals(snapshot.get("blocked")))
          throw new BusinessException("至少有一个班级没有可登录的学生，请先开通账号");
        if (((Number) snapshot.get("unavailable")).intValue() > 0
            && !Boolean.TRUE.equals(body.get("acknowledgeUnavailable")))
          throw new BusinessException("请确认已了解未开通或停用账号的情况");
      }
      for (var entry : schedules.entrySet()) {
        long classId = entry.getKey();
        var publication = new HashMap<>(body);
        publication.put("opensAt", entry.getValue().get("opensAt"));
        publication.put("closesAt", entry.getValue().get("closesAt"));
        try {
          createPublication(
              publication,
              classId,
              mode,
              questions,
              currentRoster(classId),
              "regular",
              null,
              batchId);
        } catch (BusinessException exception) {
          throw new BusinessException(classNames.get(classId) + "：" + exception.getMessage());
        }
      }
      database.execute(
          "UPDATE assessment_publication_batches SET paper_version=? WHERE id=?",
          papers.signature(questions),
          batchId);
    }
    var rows =
        database.list(
            "SELECT p.id,p.class_id,(SELECT COUNT(*) FROM assessment_publication_students roster"
                + " WHERE roster.publication_id=p.id) students FROM assessment_publications p"
                + " WHERE p.publication_batch_id=? ORDER BY p.id",
            batchId);
    return fields("batchId", Long.toString(batchId), "publications", rows);
  }

  private TreeMap<Long, Map<?, ?>> targetSchedules(Map<String, Object> body) {
    if (!(body.get("targets") instanceof List<?> targets)
        || targets.isEmpty()
        || targets.size() > 100) throw new BusinessException("请选择 1 至 100 个班级");
    var schedules = new TreeMap<Long, Map<?, ?>>();
    for (Object target : targets) {
      if (!(target instanceof Map<?, ?> schedule)) throw new BusinessException("请填写班级开放时间");
      long classId = id(schedule.get("classId"));
      access.classAccess(classId);
      if (schedules.put(classId, schedule) != null) throw new BusinessException("同一班级只能选择一次");
    }
    return schedules;
  }

  @Transactional
  public Map<String, Object> preflightBatch(Map<String, Object> body) {
    var schedules = targetSchedules(body);
    String mode = choice(body, "mode", "practice", "exam");
    var questions = papers.prepare(body);
    papers.checkPreview(body, questions);
    return preflightSummary(body, schedules, mode, questions);
  }

  private Map<String, Object> preflightSummary(Map<String, Object> body,
      TreeMap<Long, Map<?, ?>> schedules, String mode, List<AnswerPaper.Question> questions) {
    String title = text(body, "title", 120);
    int duration = integer(body, "durationMinutes", 1, 180);
    var examRelease = ExamRelease.fromRequest(body, mode);
    var feedback = PracticeFeedback.forRequest(body, mode);
    var thresholds = GradeThresholds.fromRequest(body);
    var summary = new ArrayList<Map<String, Object>>();
    var signatureRows = new ArrayList<Object>();
    int eligible = 0, unavailable = 0;
    boolean blocked = false;
    for (var entry : schedules.entrySet()) {
      long classId = entry.getKey();
      String name = database.one("SELECT name FROM classes WHERE id=?", classId).get("name").toString();
      var roster = database.list("""
          SELECT s.id, COALESCE(u.status,'missing') account_status
            FROM students s JOIN class_enrollments e ON e.student_id=s.id
            LEFT JOIN users u ON u.student_id=s.id AND u.role='student'
            WHERE e.class_id=? AND e.left_at IS NULL AND s.status='active' ORDER BY s.id
          """, classId);
      var schedule = entry.getValue();
      Instant opens = parseInstant(schedule.get("opensAt")), closes = parseInstant(schedule.get("closesAt"));
      checkWindow(opens, closes);
      long ready = roster.stream().filter(row -> "active".equals(row.get("account_status"))).count();
      long missing = roster.stream().filter(row -> "missing".equals(row.get("account_status"))).count();
      summary.add(fields("classId", Long.toString(classId), "className", name, "total", roster.size(),
          "eligible", ready, "unprovisioned", missing, "disabled", roster.size() - ready - missing,
          "opensAt", opens.toString(), "closesAt", closes.toString()));
      signatureRows.add(List.of(classId, name, opens.toString(), closes.toString(), roster.stream()
          .map(row -> List.of(row.get("id").toString(), row.get("account_status"))).toList()));
      eligible += (int) ready;
      unavailable += roster.size() - (int) ready;
      blocked |= ready == 0;
    }
    boolean gradeReview = ExamRelease.requiresGradeCheck(body, examRelease);
    String signature = AssessmentPaperService.digest(database.json(fields("title", title, "mode", mode,
        "duration", duration, "paper", papers.signature(questions), "classes", signatureRows,
        "practiceFeedback", feedback.value, "examScoreRelease", examRelease.scorePolicy(),
        "examReviewRelease", examRelease.reviewPolicy(), "requireGradeReview", gradeReview,
        "gradeThresholds", thresholds)));
    return fields("classes", summary, "eligible", eligible, "unavailable", unavailable,
        "blocked", blocked, "signature", signature);
  }

  @Transactional
  public Map<String, Object> correction(long sourceId, Map<String, Object> body) {
    var source = publicationForClass(sourceId, true);
    long classId = id(source.get("class_id"));
    database.one("SELECT id FROM classes WHERE id=? AND status='active' FOR UPDATE", classId);
    var requested = selectedKeys(body, "questionKeys", "请选择要订正的题目");
    var questions =
        answerPaper.fromSnapshot(source.get("paper_snapshot")).stream()
            .filter(question -> requested.contains(question.id()))
            .toList();
    if (questions.size() != requested.size()) throw new BusinessException("订正题目须来自原任务");
    papers.validateImages(questions);
    return createPublication(
        body, classId, "practice", questions, currentRoster(classId), "correction", sourceId);
  }

  public List<Map<String, Object>> participants(long publicationId) {
    publicationForClass(publicationId);
    return sourceRoster(publicationId);
  }

  @Transactional
  public Map<String, Object> makeup(long sourceId, Map<String, Object> body) {
    var source = publicationForClass(sourceId, true);
    if (!source.get("mode").equals("exam")) throw new BusinessException("请从考试任务安排补测");
    if ("makeup".equals(source.get("purpose"))) throw new BusinessException("请从原考试安排再次补测");
    var requested = selectedKeys(body, "studentIds", "请选择参加补测的学生");
    var roster =
        sourceRoster(sourceId).stream()
            .filter(student -> requested.contains(student.get("id").toString()))
            .toList();
    if (roster.size() != requested.size()) throw new BusinessException("补测学生须在原任务名单中");
    var questions = answerPaper.fromSnapshot(source.get("paper_snapshot"));
    papers.validateImages(questions);
    return createPublication(
        body, id(source.get("class_id")), "exam", questions, roster, "makeup", sourceId);
  }

  private Map<String, Object> publicationForClass(long publicationId) {
    return publicationForClass(publicationId, false);
  }

  private Map<String, Object> publicationForClass(long publicationId, boolean lock) {
    var publication =
        database.one(
            "SELECT * FROM assessment_publications WHERE id=?" + (lock ? " FOR UPDATE" : ""),
            publicationId);
    access.classAccess(id(publication.get("class_id")));
    return publication;
  }

  @Transactional
  public void updatePracticeFeedback(long publicationId, Map<String, Object> body) {
    var publication =
        database.one(
            "SELECT class_id,mode FROM assessment_publications WHERE id=? FOR UPDATE",
            publicationId);
    access.classAccess(id(publication.get("class_id")));
    if (!"practice".equals(publication.get("mode")))
      throw new BusinessException("只有练习可以修改交卷反馈");
    if (!body.containsKey("practiceFeedback") || body.get("practiceFeedback") == null)
      throw new BusinessException("请选择练习交卷反馈");
    var feedback = PracticeFeedback.forRequest(body, "practice");
    database.execute(
        "UPDATE assessment_publications SET practice_feedback=?,"
            + " leaderboard_enabled=IF(?,leaderboard_enabled,0) WHERE id=?",
        feedback.value, feedback.showsScore(), publicationId);
    access.audit("update_practice_feedback", "assessment_publication", publicationId);
    live.changed(publicationId, true, true);
  }

  @Transactional
  public void releaseExamResults(long publicationId, Map<String, Object> body) {
    String target = choice(body, "target", "score", "review");
    lockExamBatch(publicationId);
    var exam = examReleaseData(publicationId, true);
    access.classAccess(id(exam.get("class_id")));
    requireExamForRelease(exam);
    boolean score = "score".equals(target);
    String policy = score ? "exam_score_release" : "exam_review_release";
    if (!"manual".equals(exam.get(policy))) throw new BusinessException("该项目没有设置为手动公布");
    String column = score ? "exam_scores_released_at" : "exam_review_released_at";
    if (exam.get(column) != null) return;
    if (score && !truth(exam.get("class_ended")))
      throw new BusinessException("请在本班考试结束后公布成绩（含考生个人延时）");
    if (score && truth(exam.get("exam_grade_check_required")) && exam.get("exam_grades_verified_at") == null)
      throw new BusinessException("请先完成成绩核对");
    if (!score) {
      String reason = ExamRelease.manualReviewBlock(exam);
      if (!reason.isEmpty()) throw new BusinessException(reason);
    }
    database.execute(
        "UPDATE assessment_publications SET " + column + "=UTC_TIMESTAMP(3) WHERE id=?",
        publicationId);
    access.audit(score ? "release_exam_scores" : "release_exam_review", "assessment_publication", publicationId);
    live.changed(publicationId, true, score);
  }

  @Transactional(readOnly = true)
  public Map<String, Object> examReleaseReadiness(long publicationId) {
    var exam = examReleaseData(publicationId, false);
    access.classAccess(id(exam.get("class_id")));
    requireExamForRelease(exam);
    boolean alreadyOpen = exam.get("exam_review_released_at") != null;
    String block = alreadyOpen ? "" : "manual".equals(exam.get("exam_review_release"))
        ? ExamRelease.manualReviewBlock(exam) : "本次考试的答案与解析没有设置为手动开放。";
    return Map.of("reviewBlock", block, "alreadyOpen", alreadyOpen);
  }

  private void requireExamForRelease(Map<String, Object> task) {
    if (!"exam".equals(task.get("mode")))
      throw new BusinessException("练习不使用考试手动开放，请在「交卷反馈」中设置学生能看到的内容。");
  }

  private Map<String, Object> examReleaseData(long publicationId, boolean lock) {
    return database.one(
        "SELECT p.class_id,p.mode,p.exam_score_release,p.exam_review_release,"
            + " p.exam_scores_released_at,p.exam_review_released_at,"
            + " p.exam_grade_check_required,p.exam_grades_verified_at,"
            + ExamRelease.CLASS_CLOSE + " effective_closes_at,"
            + ExamRelease.readinessProjection()
            + " FROM assessment_publications p WHERE p.id=?" + (lock ? " FOR UPDATE" : ""),
        publicationId);
  }

  private static boolean truth(Object value) {
    return Boolean.TRUE.equals(value) || (value instanceof Number number && number.intValue() == 1);
  }

  private void lockExamBatch(long publicationId) {
    var scope = database.one(
        "SELECT class_id,publication_batch_id FROM assessment_publications WHERE id=?", publicationId);
    access.classAccess(id(scope.get("class_id")));
    if (scope.get("publication_batch_id") != null)
      database.one("SELECT id FROM assessment_publication_batches WHERE id=? FOR UPDATE",
          scope.get("publication_batch_id"));
  }

  @Transactional
  public void extendAttempt(long publicationId, long attemptId, Map<String, Object> body) {
    int minutes = integer(body, "minutes", 5, 10);
    if (minutes != 5 && minutes != 10) throw new BusinessException("请选择延时 5 或 10 分钟");
    String reason = text(body, "reason", 500);
    lockExamBatch(publicationId);
    var exam = database.one(
        "SELECT mode,status,timed_practice,answer_release,exam_score_release,exam_review_released_at"
            + " FROM assessment_publications WHERE id=? FOR UPDATE", publicationId);
    if (!isTimed(exam) || !"published".equals(exam.get("status")))
      throw new BusinessException("只能给未结束的限时测评补时");
    if ("exam".equals(exam.get("mode")) && (exam.get("exam_review_released_at") != null ||
        (exam.get("exam_score_release") == null && "on_submit".equals(exam.get("answer_release")))))
      throw new BusinessException("答案可能已提前开放，请安排补测而不是延时");
    var attempt = database.one(
        "SELECT a.status,a.deadline_at,a.exam_extension_minutes FROM account_answer_attempts a"
            + " JOIN assessment_attempt_links l ON l.attempt_id=a.id"
            + " WHERE l.publication_id=? AND a.id=? FOR UPDATE", publicationId, attemptId);
    if (!"in_progress".equals(attempt.get("status")) || attempt.get("deadline_at") == null)
      throw new BusinessException("这份答卷已交卷，请走补测流程");
    Instant previous = Instant.parse(attempt.get("deadline_at").toString());
    if (!previous.isAfter(Instant.now())) throw new BusinessException("这份答卷已到时，请走补测流程");
    if (((Number) attempt.get("exam_extension_minutes")).intValue() + minutes > 30)
      throw new BusinessException("同一份答卷累计最多延时 30 分钟");
    var newDeadline = utc(previous.plusSeconds(minutes * 60L));
    int changed = database.execute(
        "UPDATE account_answer_attempts SET deadline_at=?,exam_extension_minutes=exam_extension_minutes+?"
            + " WHERE id=? AND status='in_progress' AND deadline_at>UTC_TIMESTAMP(3)",
        newDeadline, minutes, attemptId);
    if (changed != 1) throw new BusinessException("这份答卷已到时，请走补测流程");
    database.execute(
        "INSERT INTO assessment_exam_extensions(attempt_id,actor_id,minutes,reason,previous_deadline,new_deadline)"
            + " VALUES(?,?,?,?,?,?)", attemptId, access.user().id(), minutes, reason, utc(previous), newDeadline);
    access.audit("extend_exam_attempt", "answer_attempt", attemptId);
    live.changed(publicationId, true, false);
  }

  static boolean isTimed(Map<String, Object> publication) {
    return publication != null && ("exam".equals(publication.get("mode")) || truth(publication.get("timed_practice")));
  }

  @Transactional
  public Map<String, Object> extendClass(long publicationId, Map<String, Object> body) {
    int minutes = integer(body, "minutes", 5, 10);
    if (minutes != 5 && minutes != 10) throw new BusinessException("请选择补时 5 或 10 分钟");
    String reason = text(body, "reason", 500);
    lockExamBatch(publicationId);
    var task = database.one("SELECT * FROM assessment_publications WHERE id=? FOR UPDATE", publicationId);
    var close = Instant.parse(task.get("closes_at").toString());
    if (!isTimed(task) || !"published".equals(task.get("status")) || !close.isAfter(Instant.now()))
      throw new BusinessException("本场已经结束，不能整场补时");
    if ("exam".equals(task.get("mode")) && (task.get("exam_review_released_at") != null ||
        (task.get("exam_score_release") == null && "on_submit".equals(task.get("answer_release")))))
      throw new BusinessException("答案可能已开放，请安排补测");
    if (((Number) task.get("class_extension_minutes")).intValue() + minutes > 30)
      throw new BusinessException("整场累计最多补时 30 分钟");
    var updatedClose = utc(close.plusSeconds(minutes * 60L));
    database.execute("UPDATE assessment_publications SET closes_at=?,class_extension_minutes=class_extension_minutes+? WHERE id=?",
        updatedClose, minutes, publicationId);
    var attempts = database.list("""
        SELECT a.id,a.deadline_at FROM assessment_attempt_links link
        JOIN account_answer_attempts a ON a.id=link.attempt_id WHERE link.publication_id=?
        AND a.status='in_progress' AND a.deadline_at>UTC_TIMESTAMP(3)
        ORDER BY a.id FOR UPDATE
        """, publicationId);
    int updated = 0;
    for (var attempt : attempts) {
      var previous = Instant.parse(attempt.get("deadline_at").toString());
      var deadline = utc(previous.plusSeconds(minutes * 60L));
      int count = database.execute("UPDATE account_answer_attempts SET deadline_at=? WHERE id=?"
          + " AND status='in_progress' AND deadline_at>UTC_TIMESTAMP(3)", deadline, attempt.get("id"));
      if (count != 1) continue;
      updated++;
      database.execute("""
          INSERT INTO assessment_exam_extensions(attempt_id,actor_id,minutes,reason,previous_deadline,new_deadline)
          VALUES(?,?,?,?,?,?)
          """, attempt.get("id"), access.user().id(), minutes, reason, utc(previous), deadline);
    }
    access.audit("extend_assessment_class", "assessment_publication", publicationId,
        new AccessControl.AuditScope(List.of(), List.of(task.get("class_id").toString()), updated));
    live.changed(publicationId, true, false);
    return fields("updated", updated, "closesAt", updatedClose);
  }

  private List<Map<String, Object>> sourceRoster(long publicationId) {
    return database.list(
        "SELECT student_id AS id,name_snapshot AS name,student_no_snapshot AS student_no"
            + " FROM assessment_publication_students WHERE publication_id=? ORDER BY student_id",
        publicationId);
  }

  private static Set<String> selectedKeys(Map<String, Object> body, String field, String message) {
    if (!(body.get(field) instanceof List<?> list) || list.isEmpty())
      throw new BusinessException(message);
    return list.stream().map(String::valueOf).collect(java.util.stream.Collectors.toSet());
  }

  private List<Map<String, Object>> currentRoster(long classId) {
    return database.list(
        "SELECT s.id,s.name,s.student_no FROM class_enrollments e JOIN students s ON"
            + " s.id=e.student_id WHERE e.class_id=? AND e.left_at IS NULL AND"
            + " s.status='active' ORDER BY s.id",
        classId);
  }

  private Map<String, Object> createPublication(
      Map<String, Object> body,
      long classId,
      String mode,
      List<AnswerPaper.Question> questions,
      List<Map<String, Object>> roster,
      String purpose,
      Long sourceId) {
    return createPublication(body, classId, mode, questions, roster, purpose, sourceId, null);
  }

  private Map<String, Object> createPublication(
      Map<String, Object> body,
      long classId,
      String mode,
      List<AnswerPaper.Question> questions,
      List<Map<String, Object>> roster,
      String purpose,
      Long sourceId,
      Long batchId) {
    String title = text(body, "title", 120);
    int duration = integer(body, "durationMinutes", 1, 180);
    Instant opens = parseInstant(body.get("opensAt")), closes = parseInstant(body.get("closesAt"));
    checkWindow(opens, closes);
    if (roster.isEmpty()) throw new BusinessException("班级没有学生，请先导入名单");
    var examRelease = ExamRelease.fromRequest(body, mode);
    var thresholds = sourceId != null && !body.containsKey("gradeThresholds")
        ? GradeThresholds.fromStorage(database,
            database.one("SELECT grade_thresholds FROM assessment_publications WHERE id=?", sourceId).get("grade_thresholds"))
        : GradeThresholds.fromRequest(body);
    long publicationId =
        database.insert(
            "assessment_publications",
            fields(
                "owner_id",
                access.user().id(),
                "class_id",
                classId,
                "title",
                title,
                "mode",
                mode,
                "opens_at",
                utc(opens),
                "closes_at",
                utc(closes),
                "duration_minutes",
                duration,
                "timed_practice",
                "practice".equals(mode) ? 1 : 0,
                "paper_snapshot",
                database.json(questions),
                "answer_release",
                AssessmentPaperService.answerRelease(body, mode),
                "practice_feedback",
                PracticeFeedback.forRequest(body, mode).value,
                "grade_thresholds",
                database.json(thresholds),
                "exam_score_release",
                examRelease.scorePolicy(),
                "exam_review_release",
                examRelease.reviewPolicy(),
                "exam_grade_check_required",
                ExamRelease.requiresGradeCheck(body, examRelease),
                "purpose",
                purpose,
                "source_publication_id",
                sourceId,
                "publication_batch_id",
                batchId,
                "question_count",
                questions.size(),
                "maximum_score",
                AssessmentPaperService.maximumScore(questions)));
    for (var student : roster)
      database.execute(
          "INSERT INTO"
              + " assessment_publication_students(publication_id,student_id,name_snapshot,student_no_snapshot)"
              + " VALUES(?,?,?,?)",
          publicationId,
          student.get("id"),
          student.get("name"),
          student.get("student_no"));
    access.audit("publish_assessment", "assessment_publication", publicationId);
    return Map.of("id", Long.toString(publicationId), "students", roster.size());
  }

  public List<Map<String, Object>> publications() {
    var actor = access.user();
    var rows = database.list(
            "SELECT p.id,p.title,p.mode,p.class_id,p.answer_release,p.practice_feedback,p.leaderboard_enabled,p.purpose,p.source_publication_id,p.timed_practice,"
            + " c.grade class_grade, JSON_EXTRACT(p.paper_snapshot,'$[*].chapter') chapters,"
            + " JSON_EXTRACT(p.paper_snapshot,'$[*].knowledge') knowledge_points,"
            + " (p.purpose='regular' AND p.status='published' AND p.closes_at>UTC_TIMESTAMP(3)"
            + " AND c.status='active' AND (p.owner_id=? OR ?=1)"
            + " AND NOT EXISTS(SELECT 1 FROM assessment_attempt_links link WHERE link.publication_id=p.id)"
            + " AND NOT EXISTS(SELECT 1 FROM assessment_publications derived WHERE derived.source_publication_id=p.id)"
            + " AND NOT EXISTS(SELECT 1 FROM assessment_publications sibling"
            + " JOIN classes sibling_class ON sibling_class.id=sibling.class_id"
            + " WHERE sibling.publication_batch_id=p.publication_batch_id AND (sibling.status<>'published'"
            + " OR sibling.closes_at<=UTC_TIMESTAMP(3) OR sibling_class.status<>'active'"
            + " OR (sibling.owner_id<>? AND ?=0) OR NOT (" + access.classFilter("sibling.class_id") + ")"
            + " OR EXISTS(SELECT 1 FROM assessment_attempt_links link WHERE link.publication_id=sibling.id)"
            + " OR EXISTS(SELECT 1 FROM assessment_publications derived WHERE derived.source_publication_id=sibling.id)"
            + " ))) AS paper_editable,"
            + " p.exam_score_release,p.exam_review_release,p.exam_scores_released_at,p.exam_review_released_at,"
            + " p.exam_grade_check_required,p.exam_grades_verified_at,"
            + ExamRelease.CLASS_CLOSE + " effective_closes_at,"
            + ExamRelease.readinessProjection() + ","
            + ExamRelease.REVIEW_OPEN + " review_open,"
            + " p.publication_batch_id,batch.paper_version,p.created_at, (SELECT source.title FROM"
            + " assessment_publications source WHERE source.id=p.source_publication_id)"
            + " source_title,c.name"
            + " class_name,p.opens_at,p.closes_at,p.duration_minutes,p.question_count,p.maximum_score,p.status,(SELECT"
            + " COUNT(*) FROM assessment_publication_students r WHERE r.publication_id=p.id)"
            + " student_count,(SELECT COUNT(DISTINCT l.student_id) FROM assessment_attempt_links l"
            + " WHERE l.publication_id=p.id) started_count,(SELECT COUNT(DISTINCT l.student_id)"
            + " FROM assessment_attempt_links l JOIN account_answer_attempts a ON a.id=l.attempt_id"
            + " WHERE l.publication_id=p.id AND a.status='submitted') submitted_count,"
            + " CASE WHEN p.status='published' AND NOT " + ExamRelease.CLASS_ENDED
            + " THEN (SELECT COUNT(DISTINCT l.student_id) FROM assessment_attempt_links l"
            + " JOIN account_answer_attempts a ON a.id=l.attempt_id"
            + " WHERE l.publication_id=p.id AND a.status='in_progress'"
            + " AND (a.deadline_at IS NULL OR a.deadline_at>UTC_TIMESTAMP(3))) ELSE 0 END working_count FROM"
            + " assessment_publications p JOIN classes c ON c.id=p.class_id LEFT JOIN"
            + " assessment_publication_batches batch ON batch.id=p.publication_batch_id WHERE "
            + access.classFilter("p.class_id")
            + " ORDER BY p.id DESC",
        actor.id(), "admin".equals(actor.role()) ? 1 : 0,
        actor.id(), "admin".equals(actor.role()) ? 1 : 0);
    for (var row : rows) {
      row.put("chapters", metadataLabels(row.get("chapters")));
      row.put("knowledge_points", metadataLabels(row.get("knowledge_points")));
      if ("exam".equals(row.get("mode")) && "manual".equals(row.get("exam_review_release"))
          && row.get("exam_review_released_at") == null) {
        row.put("exam_review_block", ExamRelease.manualReviewBlock(row));
      }
    }
    return rows;
  }

  private List<String> metadataLabels(Object column) {
    if (column == null || !(database.parse(column.toString()) instanceof List<?> values))
      return List.of();
    return values.stream()
        .filter(String.class::isInstance)
        .map(String.class::cast)
        .filter(label -> !label.isBlank())
        .distinct()
        .toList();
  }

  @Transactional(readOnly = true)
  public Map<String, Object> monitor(long publicationId) {
    var task =
        database.one(
            "SELECT p.id,p.class_id,p.title,p.mode,p.status,p.opens_at,p.closes_at,p.timed_practice,p.class_extension_minutes,c.name"
                + " class_name, UTC_TIMESTAMP(3) server_now FROM assessment_publications p JOIN"
                + " classes c ON c.id=p.class_id WHERE p.id=?",
            publicationId);
    access.classAccess(id(task.get("class_id")));
    var students =
        database.list(
            """
SELECT roster.student_id,roster.name_snapshot student_name,roster.student_no_snapshot student_no,
       answer.id attempt_id,COALESCE(answer.status,'not_started') status,answer.started_at,
       EXISTS(SELECT 1 FROM users u JOIN students person ON person.id=u.student_id
                 JOIN SPRING_SESSION session ON session.PRINCIPAL_NAME=u.username
              WHERE u.student_id=roster.student_id AND u.role='student' AND u.status='active'
                AND person.status='active' AND session.EXPIRY_TIME>UNIX_TIMESTAMP(UTC_TIMESTAMP(3))*1000) signed_in,
       answer.submitted_at,answer.last_answer_saved_at,answer.deadline_at,answer.submission_reason,
       answer.exam_extension_minutes,answer.exam_last_activity_at,
       (SELECT e.reason FROM assessment_exam_extensions e WHERE e.attempt_id=answer.id
        ORDER BY e.id DESC LIMIT 1) latest_extension_reason
FROM assessment_publication_students roster
LEFT JOIN account_answer_attempts answer ON answer.id=(
  %s
)
WHERE roster.publication_id=?
ORDER BY roster.student_id
""".formatted(ROSTER_ATTEMPT),
            "closed".equals(task.get("status")),
            publicationId);
    return fields("task", task, "students", students);
  }

  @Transactional(readOnly = true)
  public Map<String, Object> closePreview(long publicationId) {
    var task = database.one(
        "SELECT p.class_id,p.status,p.mode,p.purpose,p.answer_release,p.practice_feedback,"
            + "p.leaderboard_enabled,p.exam_score_release,p.exam_review_release,"
            + "p.exam_scores_released_at,p.exam_review_released_at,"
            + "p.exam_grade_check_required,p.exam_grades_verified_at," + ExamRelease.CLASS_ENDED
            + " class_ended FROM assessment_publications p WHERE p.id=?",
        publicationId);
    access.classAccess(id(task.get("class_id")));
    var counts = database.one(
        """
        SELECT
          COUNT(CASE WHEN a.status='submitted' THEN 1 END) submitted,
          COUNT(CASE WHEN a.status='in_progress'
                     AND (a.deadline_at IS NULL OR a.deadline_at>UTC_TIMESTAMP(3))
                     THEN 1 END) working,
          COUNT(CASE WHEN a.id IS NULL THEN 1 END) not_started,
          COUNT(CASE WHEN a.status='in_progress' AND a.deadline_at<=UTC_TIMESTAMP(3)
                     THEN 1 END) awaiting_timeout,
          COUNT(CASE WHEN a.status='closed' THEN 1 END) closed
        FROM assessment_publication_students roster
        LEFT JOIN account_answer_attempts a ON a.id=(
          SELECT MAX(link.attempt_id) FROM assessment_attempt_links link
          WHERE link.publication_id=roster.publication_id AND link.student_id=roster.student_id)
        WHERE roster.publication_id=?
        """,
        publicationId);
    return fields(
        "alreadyEnded", "closed".equals(task.get("status")) || ExamRelease.truth(task.get("class_ended")),
        "counts", counts,
        "afterClose", AssessmentCloseConsequences.afterClosing(task, Instant.now()));
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public AssessmentCloseReceipt close(long publicationId) {
    var row =
        database.one(
            "SELECT class_id,status FROM assessment_publications WHERE id=? FOR UPDATE", publicationId);
    access.classAccess(id(row.get("class_id")));
    if ("closed".equals(row.get("status"))) return receipt(publicationId);
    var closedAt = utc(Instant.now());
    database.execute(
        "UPDATE account_answer_attempts a JOIN assessment_attempt_links l ON l.attempt_id=a.id SET"
            + " a.status='closed',a.submission_reason='teacher_closed',a.deadline_at=?,"
            + " a.timing_question_key=NULL,a.timing_client_id=NULL,a.timing_updated_at=NULL,"
            + " a.paused_at=NULL,a.revision=a.revision+1"
            + " WHERE l.publication_id=? AND a.status='in_progress'"
            + " AND (a.deadline_at IS NULL OR a.deadline_at>?)",
        closedAt,
        publicationId,
        closedAt);
    database.execute(
        "UPDATE assessment_publications SET"
            + " status='closed',closes_at=LEAST(closes_at,?) WHERE id=?",
        closedAt,
        publicationId);
    access.audit("close_assessment", "assessment_publication", publicationId);
    live.changed(publicationId, true, true);
    return receipt(publicationId);
  }

  @Transactional(readOnly = true)
  public AssessmentCloseReceipt closeReceipt(long publicationId) {
    var row = database.one("SELECT class_id,status FROM assessment_publications WHERE id=?", publicationId);
    access.classAccess(id(row.get("class_id")));
    if (!"closed".equals(row.get("status")))
      throw new BusinessException("请在手动结束本班答题后查看收卷结果");
    return receipt(publicationId);
  }

  private AssessmentCloseReceipt receipt(long publicationId) {
    var roster = database.list(
        """
        SELECT roster.student_id,COALESCE(answer.status,'not_started') status
        FROM assessment_publication_students roster
        LEFT JOIN account_answer_attempts answer ON answer.id=(%s)
        WHERE roster.publication_id=? ORDER BY roster.student_id
        """.formatted(ROSTER_ATTEMPT),
        true, publicationId);
    return AssessmentCloseReceipt.fromRoster(publicationId, Instant.now(), roster);
  }

  public List<Map<String, Object>> studentPublications() {
    long userId = access.user().id();
    return database.list(
        "SELECT"
            + " p.id,p.title,p.mode,p.opens_at,p.closes_at,p.duration_minutes,p.question_count,p.maximum_score,"
            + " p.status,p.purpose,p.answer_release,p.practice_feedback,p.source_publication_id,c.name class_name,"
            + " source.title source_title,latest.id latest_attempt_id,latest.status"
            + " attempt_status,latest.deadline_at attempt_deadline_at,latest.submitted_at,"
            + " CASE WHEN latest.status='in_progress' THEN (SELECT COUNT(*)"
            + " FROM account_answer_responses response WHERE response.attempt_id=latest.id"
            + " AND response.response IS NOT NULL) END answered_count,"
            + " CASE WHEN latest.status='submitted' AND latest.total_score IS NULL THEN 1 ELSE 0 END grading_pending,"
            + " CASE WHEN latest.status='submitted' AND latest.total_score IS NOT NULL AND " + ExamRelease.REVIEW_OPEN
            + " THEN 1 ELSE 0 END review_available, UTC_TIMESTAMP(3) server_now,"
            + " CASE WHEN " + AssessmentLeaderboardService.RELEASED
            + " AND " + AssessmentLeaderboardService.MEMBERSHIP
            + " AND " + AssessmentLeaderboardService.SUBMITTED
            + " THEN 1 ELSE 0 END leaderboard_available,"
            + " CASE WHEN latest.status='submitted' AND latest.total_score IS NOT NULL AND " + StudentAssessmentResults.SCORES_AVAILABLE
            + " THEN 1 ELSE 0 END score_available,"
            + " " + StudentAssessmentResults.STUDENT_SCORE_RELEASED_AT + " score_released_at,"
            + " CASE WHEN latest.status='submitted' AND " + StudentAssessmentResults.SCORES_AVAILABLE
            + " THEN latest.total_score END total_score FROM"
            + " assessment_publications p JOIN assessment_publication_students r ON"
            + " r.publication_id=p.id JOIN users u ON u.student_id=r.student_id JOIN classes c ON"
            + " c.id=p.class_id LEFT JOIN assessment_publications source ON"
            + " source.id=p.source_publication_id LEFT JOIN account_answer_attempts latest ON"
            + " latest.id=(SELECT l.attempt_id FROM assessment_attempt_links l"
            + " JOIN account_answer_attempts candidate ON candidate.id=l.attempt_id"
            + " WHERE l.publication_id=p.id AND l.student_id=r.student_id AND candidate.owner_id=u.id"
            + " ORDER BY (candidate.status='closed') ASC,l.attempt_id DESC LIMIT 1) WHERE"
            + " u.id=? ORDER BY p.id DESC LIMIT 500",
        userId);
  }

  public List<Map<String, Object>> records(Map<String, String> query) {
    return records(query, false);
  }

  public List<Map<String, Object>> publicationRecords(
      long publicationId, Map<String, String> query) {
    var filters = new HashMap<>(query);
    filters.put("publicationId", Long.toString(publicationId));
    return records(filters, true);
  }

  private List<Map<String, Object>> records(Map<String, String> query, boolean allForPublication) {
    var parameters = new ArrayList<Object>();
    String where = access.classFilter("p.class_id");
    if (query.containsKey("classId") && !query.get("classId").isBlank()) {
      where += " AND p.class_id=?";
      parameters.add(id(query.get("classId")));
    }
    if (query.containsKey("publicationId") && !query.get("publicationId").isBlank()) {
      where += " AND p.id=?";
      parameters.add(id(query.get("publicationId")));
    }
    if (query.containsKey("date") && !query.get("date").isBlank()) {
      try {
        Instant start =
            LocalDate.parse(query.get("date")).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant();
        where += " AND a.started_at>=? AND a.started_at<?";
        parameters.add(utc(start));
        parameters.add(utc(start.plusSeconds(86400)));
      } catch (Exception exception) {
        throw new BusinessException("日期格式应为年-月-日");
      }
    }
    if (query.containsKey("student") && !query.get("student").isBlank()) {
      where += " AND (r.name_snapshot LIKE ? OR r.student_no_snapshot LIKE ?)";
      parameters.add("%" + query.get("student") + "%");
      parameters.add("%" + query.get("student") + "%");
    }
    return database.list(
        "SELECT"
            + " a.id,a.mode,a.status,a.started_at,a.submitted_at,a.submission_reason,a.total_score,a.correct_count,p.id"
            + " publication_id,p.title,p.class_id,p.purpose,p.source_publication_id, (SELECT"
            + " source.title FROM assessment_publications source WHERE"
            + " source.id=p.source_publication_id) source_title,c.name"
            + " class_name,p.question_count,p.maximum_score,r.name_snapshot"
            + " student_name,r.student_no_snapshot student_no,l.student_id, COALESCE((SELECT"
            + " SUM(response.time_spent_milliseconds) FROM account_answer_responses response WHERE"
            + " response.attempt_id=a.id),CASE WHEN a.active_timer_enabled=1 THEN 0 END)"
            + " active_milliseconds,l.teacher_marked,l.teacher_note,l.note_revision FROM"
            + " account_answer_attempts a JOIN assessment_attempt_links l ON l.attempt_id=a.id JOIN"
            + " assessment_publications p ON p.id=l.publication_id JOIN"
            + " assessment_publication_students r ON r.publication_id=l.publication_id AND"
            + " r.student_id=l.student_id JOIN classes c ON c.id=p.class_id WHERE "
            + where
            + " ORDER BY a.id DESC"
            + (allForPublication ? "" : " LIMIT 500"),
        parameters.toArray());
  }

  @Transactional
  public Map<String, Object> note(long attemptId, Map<String, Object> body) {
    var row =
        database.one(
            "SELECT l.note_revision,p.class_id FROM assessment_attempt_links l JOIN"
                + " assessment_publications p ON p.id=l.publication_id WHERE l.attempt_id=? FOR"
                + " UPDATE",
            attemptId);
    access.classAccess(id(row.get("class_id")));
    int revision = integer(body, "revision", 0, Integer.MAX_VALUE);
    if (((Number) row.get("note_revision")).intValue() != revision)
      throw new BusinessException(HttpStatus.CONFLICT, "备注已更新，请刷新后重试");
    database.execute(
        "UPDATE assessment_attempt_links SET"
            + " teacher_marked=?,teacher_note=?,note_revision=note_revision+1 WHERE attempt_id=?",
        Boolean.TRUE.equals(body.get("marked")),
        optionalText(body, "note", 1000),
        attemptId);
    access.audit("note_assessment", "answer_attempt", attemptId);
    return Map.of("revision", revision + 1);
  }

  private static void checkWindow(Instant opens, Instant closes) {
    if (!closes.isAfter(opens) || !closes.isAfter(Instant.now())
        || Duration.between(opens, closes).toDays() > 366)
      throw new BusinessException("开放结束时间须晚于开始时间和当前时间，跨度不超过一年");
  }

  private static Instant parseInstant(Object value) {
    try {
      return Instant.parse(value.toString());
    } catch (Exception exception) {
      throw new BusinessException("请设置有效的开放时间");
    }
  }

  private static LocalDateTime utc(Instant instant) {
    return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
