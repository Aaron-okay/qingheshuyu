package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import com.fasterxml.jackson.databind.JsonNode;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AnswerWorkspaceService {
  static final String FREE_PRACTICE_VERSION = "student-smart-practice-v1";
  private static final long MAX_TIMING_GAP_MILLISECONDS = 15_000;
  private final Database database;
  private final AccessControl access;
  private final AnswerPaper paper;
  private final AssessmentLiveUpdates live;
  private final Clock clock;
  private final SecureRandom shuffleRandom = new SecureRandom();

  public record QuestionTiming(
      long activeMilliseconds,
      Long runningSince,
      String clientId,
      long serverNow,
      String runningQuestionId,
      Map<String, Long> questionMilliseconds) {}

  @Autowired
  public AnswerWorkspaceService(Database database, AccessControl access, AnswerPaper paper, AssessmentLiveUpdates live) {
    this(database, access, paper, Clock.systemUTC(), live);
  }

  AnswerWorkspaceService(Database database, AccessControl access, AnswerPaper paper, Clock clock, AssessmentLiveUpdates live) {
    this.database = database;
    this.access = access;
    this.paper = paper;
    this.clock = clock;
    this.live = live;
  }

  @Transactional
  public Map<String, Object> open(String mode) {
    long ownerId = access.user().id();
    // Serialize initial opens so two tabs resume the same active attempt.
    database.one("SELECT id FROM users WHERE id=? FOR UPDATE", ownerId);
    var existing =
        database.list(
            "SELECT * FROM account_answer_attempts WHERE owner_id=? AND paper_version=? AND mode=?"
                + " ORDER BY id DESC LIMIT 1 FOR UPDATE",
            ownerId,
            AnswerPaper.VERSION,
            mode);
    var attempt = existing.isEmpty() ? create(ownerId, mode) : existing.get(0);
    expireIfNeeded(attempt);
    return snapshot(attempt);
  }

  @Transactional
  public Map<String, Object> read(long attemptId) {
    var attempt = owned(attemptId);
    expireIfNeeded(attempt);
    return snapshot(attempt);
  }

  @Transactional
  public Map<String, Object> readFreePractice(long attemptId) {
    var attempt = owned(attemptId);
    if (!isFreePractice(attempt)) throw new BusinessException(HttpStatus.NOT_FOUND, "未找到自由练习");
    expireIfNeeded(attempt);
    return snapshot(attempt);
  }

  Map<String, Object> createFreePractice(
      long ownerId, List<AnswerPaper.Question> selected, int minutes) {
    // Match by question revision, using only this learner's reviewable practice papers.
    var recent = new LinkedHashMap<String, AnswerPaper.Question>();
    var wanted = new LinkedHashSet<String>();
    for (var q : selected) {
      if (("single".equals(q.type()) && !q.fixedOptionOrder()) || "ordering".equals(q.type()))
        wanted.add(q.id());
    }
    if (!wanted.isEmpty()) {
      var history =
          database.list(
              """
SELECT a.paper_snapshot FROM account_answer_attempts a
LEFT JOIN assessment_attempt_links l ON l.attempt_id=a.id
LEFT JOIN assessment_publications p ON p.id=l.publication_id
WHERE a.owner_id=? AND a.status='submitted' AND a.total_score IS NOT NULL
AND (a.paper_version=? OR (p.mode='practice' AND p.practice_feedback='score_and_explanation'
  AND p.closes_at<=UTC_TIMESTAMP(3)))
ORDER BY a.submitted_at DESC,a.id DESC LIMIT 30
""",
              ownerId,
              FREE_PRACTICE_VERSION);
      for (var row : history) {
        for (var q : paper.fromSnapshot(row.get("paper_snapshot"))) {
          if (wanted.remove(q.id())) recent.put(q.id(), q);
        }
        if (wanted.isEmpty()) break;
      }
    }
    long attemptId =
        database.insert(
            "account_answer_attempts",
            fields(
                "owner_id",
                ownerId,
                "paper_version",
                FREE_PRACTICE_VERSION,
                "mode",
                "practice",
                "paper_snapshot",
                database.json(paper.practiceDraw(selected, recent, shuffleRandom)),
                "started_at",
                utc(clock.instant()),
                "deadline_at",
                minutes == 0 ? null : utc(clock.instant().plusSeconds(60L * minutes)),
                "active_timer_enabled",
                1));
    return fields("id", Long.toString(attemptId));
  }

  @Transactional
  public Map<String, Object> readSubmitted(long attemptId) {
    var attempt = owned(attemptId);
    if (!isSubmitted(attempt)) throw new BusinessException(HttpStatus.NOT_FOUND, "答卷尚未交卷");
    return snapshot(attempt);
  }

  @Transactional
  public Map<String, Object> save(
      long attemptId,
      String questionId,
      long revision,
      JsonNode response,
      boolean marked,
      boolean checked,
      List<String> excludedOptionIds) {
    var attempt = owned(attemptId);
    if (isClosed(attempt)) return snapshot(attempt);
    if (expireIfNeeded(attempt)) return snapshot(attempt);
    requireEditable(attempt, revision);
    if (checked) throw new BusinessException(HttpStatus.FORBIDDEN, "请交卷后查看答案与解析");
    var question =
        paper.fromSnapshot(attempt.get("paper_snapshot")).stream()
            .filter(item -> item.id().equals(questionId))
            .findFirst()
            .orElseThrow(() -> new BusinessException("本题不属于这份答卷"));
    AnswerPaper.validateResponse(question, response);
    boolean hasResponse = question.diagram() != null
        ? DiagramPlacement.hasAnswer(response)
        : question.python() != null ? PythonCompletion.hasAnswer(response)
            : response != null && !response.isNull();
    String excludedOptions = resolveExclusions(attemptId, question, response, excludedOptionIds);
    database.execute(
        "INSERT INTO"
            + " account_answer_responses(attempt_id,question_key,response,marked,excluded_options,checked,is_correct,score)"
            + " VALUES(?,?,?,?,?,0,NULL,NULL) ON DUPLICATE KEY UPDATE"
            + " response=VALUES(response),marked=VALUES(marked),"
            + " excluded_options=COALESCE(VALUES(excluded_options),excluded_options),"
            + " checked=0,is_correct=NULL,score=NULL",
        attemptId,
        questionId,
        hasResponse ? response.toString() : null,
        marked,
        excludedOptions);
    database.execute(
        "UPDATE account_answer_attempts SET last_answer_saved_at=UTC_TIMESTAMP(3) WHERE id=?",
        attemptId);
    bump(attempt);
    return snapshot(attempt);
  }

  private String resolveExclusions(
      long attemptId, AnswerPaper.Question question, JsonNode response, List<String> requested) {
    if (requested != null) {
      var optionIds = question.options().stream().map(AnswerPaper.Option::id).toList();
      var excluded = new LinkedHashSet<>(requested);
      if (!requested.isEmpty()
          && (!List.of("single", "judgment").contains(question.type()) || !optionIds.containsAll(excluded))) {
        throw new BusinessException("只能排除本题中的单选或判断选项");
      }
      if (response != null && response.isTextual() && excluded.contains(response.asText()))
        throw new BusinessException("已排除的选项不能同时作为答案");
      return database.json(excluded);
    }

    // Older callers may select a previously excluded option without sending the exclusion list.
    if (response == null || !response.isTextual()) return null;
    var rows =
        database.list(
            "SELECT excluded_options FROM account_answer_responses WHERE attempt_id=? AND"
                + " question_key=?",
            attemptId,
            question.id());
    if (rows.isEmpty()) return null;
    var previous = paper.parseResponse(rows.get(0).get("excluded_options"));
    if (previous == null || !previous.isArray()) return null;
    var retained = new ArrayList<String>();
    for (var option : previous) {
      if (!option.equals(response)) retained.add(option.asText());
    }
    return retained.size() < previous.size() ? database.json(retained) : null;
  }

  @Transactional
  public void discard(long attemptId, Long revision, String clientId) {
    var attempt = owned(attemptId);
    if (isClosed(attempt) || isSubmitted(attempt) || expireIfNeeded(attempt)) return;
    // Old browsers can still call discard on exit; a live exam must keep its saved answers.
    if ((isFreePractice(attempt) && attempt.get("deadline_at")!=null) || "exam".equals(attempt.get("mode")) || AssessmentClassService.isTimed(publication(attempt))) return;
    if (revision != null) requireRevision(attempt, revision);
    Object currentClient = attempt.get("timing_client_id");
    if (clientId != null && currentClient != null && !clientId.equals(currentClient))
      throw new BusinessException(HttpStatus.CONFLICT, "这份答卷正在其他窗口使用，请在那里退出");
    Instant now = clock.instant();
    stopTiming(attempt, now);
    database.execute(
        "DELETE FROM account_answer_responses WHERE attempt_id=? AND time_spent_milliseconds IS"
            + " NULL",
        attemptId);
    database.execute(
        "UPDATE account_answer_responses SET response=NULL,marked=0,excluded_options=NULL,"
            + " checked=0,is_correct=NULL,score=NULL WHERE attempt_id=?",
        attemptId);
    resume(attempt, now);
    database.execute(
        "UPDATE account_answer_attempts SET last_answer_saved_at=NULL WHERE id=?", attemptId);
    // Invalidate saves that were sent by the page before it closed.
    bump(attempt);
  }

  @Transactional
  public Map<String, Object> act(long attemptId, long revision, String action) {
    Map<String, Object> restartPublication = null;
    if (action.equals("restart")) {
      // Match the publication-then-attempt lock order used by opening and ending a task.
      var assignments = database.list(
          "SELECT l.publication_id FROM assessment_attempt_links l"
              + " JOIN account_answer_attempts a ON a.id=l.attempt_id"
              + " WHERE a.id=? AND a.owner_id=?",
          attemptId, access.user().id());
      if (!assignments.isEmpty())
        restartPublication = database.one(
            "SELECT * FROM assessment_publications WHERE id=? FOR UPDATE",
            assignments.get(0).get("publication_id"));
    }
    var attempt = owned(attemptId);
    if (isClosed(attempt)) return snapshot(attempt);
    expireIfNeeded(attempt);
    if (action.equals("submit") && isSubmitted(attempt)) return snapshot(attempt);
    if (action.equals("restart")) {
      if (!isSubmitted(attempt)) throw new BusinessException("请先完成当前答卷");
      if (isFreePractice(attempt)) throw new BusinessException("请返回智能练习重新选择条件");
      requireRevision(attempt, revision);
      var publication = publication(attempt);
      if (publication != null) {
        if (!attempt.get("mode").equals("practice"))
          throw new BusinessException("考试仅允许提交一次，请联系老师安排补测");
        requireOpen(restartPublication == null ? publication : restartPublication);
        return snapshot(
            createAssigned(publication, Long.parseLong(attempt.get("owner_id").toString())));
      }
      return snapshot(
          create(
              Long.parseLong(attempt.get("owner_id").toString()), attempt.get("mode").toString()));
    }
    if (isSubmitted(attempt)) throw new BusinessException(HttpStatus.CONFLICT, "已交卷，不能修改作答");
    requireRevision(attempt, revision);
    Instant now = clock.instant();
    if (action.equals("submit")) {
      finish(attempt, now, "manual");
    } else {
      if ((isFreePractice(attempt) && attempt.get("deadline_at")!=null) || !attempt.get("mode").equals("practice") || AssessmentClassService.isTimed(publication(attempt)))
        throw new BusinessException("限时测评的倒计时不能暂停");
      if (action.equals("pause")) {
        if (attempt.get("paused_at") == null) {
          stopTiming(attempt, now);
          database.execute(
              "UPDATE account_answer_attempts SET paused_at=? WHERE id=?", utc(now), attemptId);
          attempt.put("paused_at", now.toString());
        }
      } else if (action.equals("resume")) {
        resume(attempt, now);
      } else throw new BusinessException("答卷操作无效");
      bump(attempt);
    }
    return snapshot(attempt);
  }

  @Transactional
  public QuestionTiming trackQuestion(
      long attemptId, String clientId, String questionId, boolean startFresh) {
    var attempt = owned(attemptId);
    if (isClosed(attempt) || isSubmitted(attempt) || expireIfNeeded(attempt)) return null;
    boolean samePage = clientId.equals(attempt.get("timing_client_id"));
    if (attempt.get("paused_at") == null && (questionId != null || samePage)) {
      if (questionId != null
          && !questionId.equals(attempt.get("timing_question_key"))
          && paper.fromSnapshot(attempt.get("paper_snapshot")).stream()
              .noneMatch(question -> question.id().equals(questionId))) {
        throw new BusinessException("本题不属于这份答卷");
      }
      Instant now = clock.instant();
      // Only the page that started an interval can confirm it is still actively working.
      if (samePage && !startFresh) recordQuestionTime(attempt, now);
      updateTiming(attempt, questionId, clientId, now);
      if (questionId != null && "exam".equals(attempt.get("mode")))
        database.execute("UPDATE account_answer_attempts SET exam_last_activity_at=? WHERE id=?",
            utc(now), attemptId);
    }
    return timingState(
        attempt,
        questionTimes(database.list(
            "SELECT question_key,time_spent_milliseconds FROM account_answer_responses"
                + " WHERE attempt_id=? AND time_spent_milliseconds IS NOT NULL",
            attemptId)));
  }

  private void stopTiming(Map<String, Object> attempt, Instant end) {
    if (attempt.get("timing_updated_at") == null) return;
    if (end != null) recordQuestionTime(attempt, end);
    updateTiming(attempt, null, null, null);
  }

  private void updateTiming(
      Map<String, Object> attempt, String questionId, String clientId, Instant now) {
    String nextClient = questionId == null ? null : clientId;
    Instant nextStart = questionId == null ? null : now;
    database.execute(
        "UPDATE account_answer_attempts SET timing_question_key=?,timing_client_id=?,"
            + " timing_updated_at=? WHERE id=?",
        questionId,
        nextClient,
        nextStart == null ? null : utc(nextStart),
        Long.parseLong(attempt.get("id").toString()));
    attempt.put("timing_question_key", questionId);
    attempt.put("timing_client_id", nextClient);
    attempt.put("timing_updated_at", nextStart == null ? null : nextStart.toString());
  }

  private static Map<String, Long> questionTimes(Iterable<Map<String, Object>> rows) {
    Map<String, Long> timeByQuestion = new LinkedHashMap<>();
    for (var row : rows) {
      if (row.get("time_spent_milliseconds") instanceof Number elapsed)
        timeByQuestion.put(row.get("question_key").toString(), elapsed.longValue());
    }
    return timeByQuestion;
  }

  private QuestionTiming timingState(Map<String, Object> attempt, Map<String, Long> timeByQuestion) {
    return new QuestionTiming(
        timeByQuestion.values().stream().mapToLong(Long::longValue).sum(),
        epoch(attempt.get("timing_updated_at")),
        Objects.toString(attempt.get("timing_client_id"), null),
        clock.millis(),
        Objects.toString(attempt.get("timing_question_key"), null),
        timeByQuestion);
  }

  private void recordQuestionTime(Map<String, Object> attempt, Instant end) {
    Long lastUpdate = epoch(attempt.get("timing_updated_at"));
    Object questionId = attempt.get("timing_question_key");
    if (lastUpdate == null || questionId == null) return;
    long elapsed = end.toEpochMilli() - lastUpdate;
    // A missing heartbeat usually means the page was suspended, left open, or disconnected.
    if (elapsed < 1 || elapsed > MAX_TIMING_GAP_MILLISECONDS) return;
    database.execute(
        "INSERT INTO account_answer_responses(attempt_id,question_key,time_spent_milliseconds)"
            + " VALUES(?,?,?) ON DUPLICATE KEY UPDATE time_spent_milliseconds="
            + " COALESCE(time_spent_milliseconds,0)+VALUES(time_spent_milliseconds)",
        attempt.get("id"),
        questionId,
        elapsed);
  }

  @Transactional
  public void closeExpiredAttempts() {
    for (var attempt :
        database.list(
            "SELECT * FROM account_answer_attempts WHERE status='in_progress' AND deadline_at IS"
                + " NOT NULL AND deadline_at<=UTC_TIMESTAMP(3) ORDER BY deadline_at LIMIT 100 FOR"
                + " UPDATE")) expireIfNeeded(attempt);
  }

  private Map<String, Object> owned(long id) {
    long ownerId = access.user().id();
    var attempt = database.one(
        "SELECT * FROM account_answer_attempts WHERE id=? AND owner_id=? FOR UPDATE",
        id,
        ownerId);
    if (isFreePractice(attempt)) StudentStudyService.requireOutsideExam(database, ownerId, "智能练习");
    return attempt;
  }

  private Map<String, Object> create(long ownerId, String mode) {
    if (!List.of("practice", "exam").contains(mode)) throw new BusinessException("答题模式无效");
    Instant now = clock.instant();
    long id =
        database.insert(
            "account_answer_attempts",
            fields(
                "owner_id",
                ownerId,
                "paper_version",
                AnswerPaper.VERSION,
                "paper_snapshot",
                database.json(paper.questions()),
                "mode",
                mode,
                "started_at",
                utc(now),
                "active_timer_enabled",
                1,
                "deadline_at",
                mode.equals("exam") ? utc(now.plusSeconds(1200)) : null));
    return database.one("SELECT * FROM account_answer_attempts WHERE id=?", id);
  }

  private void requireRevision(Map<String, Object> attempt, long revision) {
    if (((Number) attempt.get("revision")).longValue() != revision)
      throw new BusinessException(HttpStatus.CONFLICT, "答卷已在其他页面更新，请重新读取后继续");
  }

  private void requireEditable(Map<String, Object> attempt, long revision) {
    if (isSubmitted(attempt)) throw new BusinessException(HttpStatus.CONFLICT, "已交卷，不能修改作答");
    requireRevision(attempt, revision);
    if (attempt.get("paused_at") != null) throw new BusinessException("练习已暂停，请先继续练习");
  }

  private void bump(Map<String, Object> attempt) {
    database.execute(
        "UPDATE account_answer_attempts SET revision=revision+1 WHERE id=?", attempt.get("id"));
    attempt.put("revision", ((Number) attempt.get("revision")).longValue() + 1);
  }

  private void resume(Map<String, Object> attempt, Instant now) {
    if (attempt.get("paused_at") == null) return;
    long pausedMilliseconds =
        ((Number) attempt.get("paused_milliseconds")).longValue()
            + Math.max(0, now.toEpochMilli() - epoch(attempt.get("paused_at")));
    database.execute(
        "UPDATE account_answer_attempts SET paused_at=NULL,paused_milliseconds=? WHERE id=?",
        pausedMilliseconds,
        attempt.get("id"));
    attempt.put("paused_at", null);
    attempt.put("paused_milliseconds", pausedMilliseconds);
  }

  private boolean expireIfNeeded(Map<String, Object> attempt) {
    if (!isClosed(attempt) && !isSubmitted(attempt)
        && attempt.get("deadline_at") != null
        && clock.millis() >= epoch(attempt.get("deadline_at"))) {
      finish(
          attempt,
          Instant.ofEpochMilli(epoch(attempt.get("deadline_at"))),
          "teacher_closed".equals(attempt.get("submission_reason")) ? "teacher_closed" : "timeout");
      return true;
    }
    return false;
  }

  private void finish(Map<String, Object> attempt, Instant submittedAt, String reason) {
    // The first receipt and an idempotent retry must use the same DATETIME(3) precision.
    Instant receiptTime = submittedAt.truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
    stopTiming(
        attempt, reason.equals("manual") && attempt.get("paused_at") == null ? receiptTime : null);
    var responses = responses(attempt);
    int correctCount = 0;
    int score = 0;
    boolean gradingPending = false;
    for (var question : paper.fromSnapshot(attempt.get("paper_snapshot"))) {
      var row = responses.get(question.id());
      var response = row == null ? null : paper.parseResponse(row.get("response"));
      Integer earned = AnswerPaper.grade(question, response);
      Boolean correct = earned == null ? null : earned == question.points();
      if (Boolean.TRUE.equals(correct)) correctCount++;
      if (earned == null) gradingPending = true;
      else score += earned;
      database.execute(
          "INSERT INTO account_answer_responses(attempt_id,question_key,is_correct,score)"
              + " VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE"
              + " is_correct=VALUES(is_correct),score=VALUES(score)",
          attempt.get("id"),
          question.id(),
          correct,
          earned);
    }
    resume(attempt, receiptTime);
    database.execute(
        "UPDATE account_answer_attempts SET"
            + " status='submitted',submitted_at=?,submission_reason=?,correct_count=?,total_score=?,revision=revision+1"
            + " WHERE id=?",
        utc(receiptTime),
        reason,
        gradingPending ? null : correctCount,
        gradingPending ? null : score,
        attempt.get("id"));
    AssessmentRankingStore.changedByAttempt(database, attempt.get("id"));
    live.changedByAttempt(Long.parseLong(attempt.get("id").toString()), true, !gradingPending);
    attempt.put("status", "submitted");
    attempt.put("submitted_at", receiptTime.toString());
    attempt.put("submission_reason", reason);
    attempt.put("correct_count", gradingPending ? null : correctCount);
    attempt.put("total_score", gradingPending ? null : score);
    attempt.put("revision", ((Number) attempt.get("revision")).longValue() + 1);
  }

  private Map<String, Map<String, Object>> responses(Map<String, Object> attempt) {
    Map<String, Map<String, Object>> responses = new LinkedHashMap<>();
    for (var row :
        database.list(
            "SELECT question_key,response,marked,excluded_options,time_spent_milliseconds,score"
                + " FROM account_answer_responses"
                + " WHERE attempt_id=?",
            attempt.get("id"))) responses.put(row.get("question_key").toString(), row);
    return responses;
  }

  private Map<String, Object> snapshot(Map<String, Object> attempt) {
    var published = publication(attempt);
    var user = access.user();
    boolean student = "student".equals(user.role());
    boolean freePractice = isFreePractice(attempt);
    var feedback = student ? PracticeFeedback.forPublication(published) : PracticeFeedback.FULL;
    boolean submitted = isSubmitted(attempt);
    boolean gradingPending = submitted && attempt.get("total_score") == null;
    var visibility = ExamRelease.visibility(published, student, clock.millis());
    boolean reviewAvailable = submitted && (!student || !gradingPending) && visibility.reviewOpen();
    boolean showScore = submitted && !gradingPending && visibility.scoreOpen() && feedback.showsScore();
    boolean showBreakdown = reviewAvailable && showScore;
    boolean showAnswer = reviewAvailable && feedback.showsAnswer();
    boolean showExplanation = reviewAvailable && feedback.showsExplanation();
    var savedRows = responses(attempt);
    var timeByQuestion = questionTimes(savedRows.values());
    var questionTiming =
        !submitted && !isClosed(attempt)
                || (showBreakdown
                    && (truth(attempt.get("active_timer_enabled")) || !timeByQuestion.isEmpty()))
            ? timingState(attempt, timeByQuestion)
            : null;
    Map<String, Object> answers = new LinkedHashMap<>();
    Map<String, Object> exclusions = new LinkedHashMap<>();
    List<String> marked = new ArrayList<>();
    List<Map<String, Object>> publicQuestions = new ArrayList<>();
    var questions = paper.fromSnapshot(attempt.get("paper_snapshot"));
    Map<String, String> gradingAdjustments = new LinkedHashMap<>();
    if (showBreakdown && published != null && "exam".equals(attempt.get("mode"))) {
      for (var adjustment : database.list(
          "SELECT adj.question_key,adj.policy FROM assessment_exam_question_adjustments adj WHERE adj.publication_id=?",
          published.get("id"))) {
        gradingAdjustments.put(adjustment.get("question_key").toString(), adjustment.get("policy").toString());
      }
    }
    var classStatistics =
        showBreakdown && published != null ? classStatistics(questions) : Map.of();
    var cohortStatistics =
        showBreakdown && published != null
            ? StudentAssessmentResults.questionStatistics(database, published.get("id"))
            : Map.of();
    for (var question : questions) {
      var row = savedRows.get(question.id());
      if (row != null) {
        if (row.get("response") != null)
          answers.put(question.id(), paper.parseResponse(row.get("response")));
        if (truth(row.get("marked"))) marked.add(question.id());
        if (!submitted && row.get("excluded_options") != null) {
          var excluded = paper.parseResponse(row.get("excluded_options"));
          if (excluded != null && !excluded.isEmpty()) exclusions.put(question.id(), excluded);
        }
      }
      var publicQuestion =
          fields(
              "id",
              question.id(),
              "type",
              question.type(),
              "prompt",
              question.prompt(),
              "options",
              question.options(),
              "image",
              question.image());
      if (!submitted || feedback.showsScore()) publicQuestion.put("score", question.points());
      if (question.chapter() != null) publicQuestion.put("chapter", question.chapter());
      if (showAnswer) publicQuestion.put("correct", question.correct());
      if (question.diagram() != null) publicQuestion.put("diagram", question.diagram());
      if (question.python() != null) {
        publicQuestion.put("python", question.python().visible(showAnswer));
        if (!student && submitted && question.python().manual() && row != null) {
          if (row.get("response") != null && row.get("score") == null)
            publicQuestion.put("manualGradePending", true);
          if (row.get("score") != null) publicQuestion.put("earnedScore", row.get("score"));
        }
      }
      if (showExplanation) publicQuestion.put("explanation", question.explanation());
      if (showBreakdown) {
        if (question.knowledge() != null) publicQuestion.put("knowledge", question.knowledge());
        if (row != null && row.get("score") != null) publicQuestion.put("earnedScore", row.get("score"));
        String adjustment = gradingAdjustments.get(question.id());
        if (adjustment != null) {
          publicQuestion.put("gradeAdjustment", adjustment);
          if ("exclude".equals(adjustment)) publicQuestion.put("score", 0);
        }
        publicQuestion.put("classAnswerStats", classStatistics.get(question.id()));
        publicQuestion.put("cohortAnswerStats", cohortStatistics.get(question.id()));
        publicQuestion.put(
            "timeSpentMilliseconds", row == null ? null : row.get("time_spent_milliseconds"));
      }
      publicQuestions.add(publicQuestion);
    }
    return fields(
        "displayName",
        user.displayName(),
        "title",
        freePractice ? (attempt.get("deadline_at")==null?"自主练习":"限时模拟") : published == null ? null : published.get("title"),
        "freePractice",
        freePractice,
        "isPublished",
        published != null,
        "maximumScore",
        !submitted || feedback.showsScore()
            ? published != null && published.get("maximum_score") != null
                ? published.get("maximum_score")
                : questions.stream().mapToInt(AnswerPaper.Question::points).sum()
            : null,
        "canRestart",
        !freePractice && (published == null
            || (attempt.get("mode").equals("practice")
                && published.get("status").equals("published")
                && clock.millis() < epoch(published.get("closes_at")))),
        "id",
        attempt.get("id"),
        "version",
        1,
        "revision",
        attempt.get("revision"),
        "mode",
        attempt.get("mode"),
        "questions",
        publicQuestions,
        "responses",
        answers,
        "excludedOptions",
        exclusions,
        "markedIds",
        marked,
        "startedAt",
        epoch(attempt.get("started_at")),
        "pausedAt",
        epoch(attempt.get("paused_at")),
        "pausedMilliseconds",
        attempt.get("paused_milliseconds"),
        "questionTiming",
        questionTiming,
        "deadlineAt",
        epoch(attempt.get("deadline_at")),
        "timed",
        "exam".equals(attempt.get("mode")) || (freePractice && attempt.get("deadline_at")!=null) || AssessmentClassService.isTimed(published),
        "extensionMinutes",
        attempt.get("exam_extension_minutes"),
        "submittedAt",
        epoch(attempt.get("submitted_at")),
        "submissionReason",
        submitted || isClosed(attempt) ? attempt.get("submission_reason") : null,
        "closedByTeacher",
        isClosed(attempt),
        "reviewAvailable",
        reviewAvailable,
        "gradingPending",
        gradingPending,
        "practiceFeedback",
        published != null && "practice".equals(published.get("mode")) ? feedback.value : null,
        "scoreAvailable",
        showScore,
        "scoreAvailableAt",
        visibility.scoreAt(),
        "reviewAvailableAt",
        visibility.reviewAt(),
        "reviewNever",
        visibility.never(),
        "correctCount",
        showBreakdown ? attempt.get("correct_count") : null,
        "totalScore",
        showScore ? attempt.get("total_score") : null,
        "serverNow",
        clock.millis());
  }

  private Map<String, Map<String, Object>> classStatistics(List<AnswerPaper.Question> questions) {
    if (questions.isEmpty()) return Map.of();
    var questionIds = questions.stream().map(AnswerPaper.Question::id).toArray();
    String placeholders = String.join(",", Collections.nCopies(questionIds.length, "?"));
    var rows =
        database.list(
            "SELECT answer.question_key, COUNT(*) answered, SUM(answer.is_correct=1) correct"
                + " FROM account_answer_responses answer"
                + " JOIN assessment_attempt_links link ON link.attempt_id=answer.attempt_id"
                + " JOIN account_answer_attempts attempt ON attempt.id=link.attempt_id"
                + " WHERE attempt.status='submitted' AND answer.response IS NOT NULL"
                + " AND answer.is_correct IS NOT NULL AND answer.question_key IN ("
                + placeholders
                + ")"
                + " GROUP BY answer.question_key",
            questionIds);
    var statistics = new LinkedHashMap<String, Map<String, Object>>();
    for (var row : rows) {
      statistics.put(
          row.get("question_key").toString(),
          fields("correct", row.get("correct"), "answered", row.get("answered")));
    }
    return statistics;
  }

  @Transactional
  public Map<String, Object> openPublication(long publicationId) {
    var user = access.user();
    if (!user.role().equals("student"))
      throw new BusinessException(HttpStatus.FORBIDDEN, "请使用学生账号进入答题");
    database.one("SELECT id FROM users WHERE id=? FOR UPDATE", user.id());
    var publication =
        database.one(
            "SELECT p.*,r.student_id FROM assessment_publications p JOIN"
                + " assessment_publication_students r ON r.publication_id=p.id JOIN users u ON"
                + " u.student_id=r.student_id WHERE p.id=? AND u.id=? FOR UPDATE",
            publicationId,
            user.id());
    var existing =
        database.list(
            "SELECT a.* FROM account_answer_attempts a JOIN assessment_attempt_links l ON"
                + " l.attempt_id=a.id WHERE l.publication_id=? AND a.owner_id=? ORDER BY a.id DESC"
                + " LIMIT 1 FOR UPDATE",
            publicationId,
            user.id());
    Map<String, Object> attempt;
    if (existing.isEmpty()) {
      requireOpen(publication);
      attempt = createAssigned(publication, user.id());
      live.changed(publicationId, true, false);
    } else {
      attempt = existing.get(0);
      if (isClosed(attempt)) {
        var submitted = database.list(
            "SELECT a.* FROM account_answer_attempts a JOIN assessment_attempt_links l"
                + " ON l.attempt_id=a.id WHERE l.publication_id=? AND a.owner_id=?"
                + " AND a.status='submitted' ORDER BY a.id DESC LIMIT 1 FOR UPDATE",
            publicationId, user.id());
        if (!submitted.isEmpty()) attempt = submitted.get(0);
      }
    }
    expireIfNeeded(attempt);
    return snapshot(attempt);
  }

  private void requireOpen(Map<String, Object> publication) {
    if (!publication.get("status").equals("published")
        || clock.millis() >= epoch(publication.get("closes_at")))
      throw new BusinessException("本次答题已结束");
    if (clock.millis() < epoch(publication.get("opens_at"))) throw new BusinessException("尚未到开放时间");
  }

  private Map<String, Object> createAssigned(Map<String, Object> publication, long ownerId) {
    Instant now = clock.instant(),
        closes = Instant.ofEpochMilli(epoch(publication.get("closes_at")));
    Instant deadline =
        AssessmentClassService.isTimed(publication)
            ? now.plusSeconds((((Number) publication.get("duration_minutes")).longValue()
                + ((Number) publication.getOrDefault("class_extension_minutes", 0)).longValue()) * 60L)
            : closes;
    if (deadline.isAfter(closes)) deadline = closes;
    var shuffledQuestions =
        paper.shuffleForAttempt(publication.get("paper_snapshot"), shuffleRandom);
    long id =
        database.insert(
            "account_answer_attempts",
            fields(
                "owner_id",
                ownerId,
                "paper_version",
                "publication-" + publication.get("id"),
                "paper_snapshot",
                database.json(shuffledQuestions),
                "mode",
                publication.get("mode"),
                "started_at",
                utc(now),
                "active_timer_enabled",
                1,
                "deadline_at",
                utc(deadline)));
    database.execute(
        "INSERT INTO assessment_attempt_links(attempt_id,publication_id,student_id) VALUES(?,?,?)",
        id,
        publication.get("id"),
        publication.get("student_id"));
    return database.one("SELECT * FROM account_answer_attempts WHERE id=?", id);
  }

  Map<String, Object> publication(Map<String, Object> attempt) {
    var rows =
        database.list(
            "SELECT p.*,l.student_id," + ExamRelease.CLASS_CLOSE + " effective_closes_at"
                + " FROM assessment_attempt_links l JOIN assessment_publications p"
                + " ON p.id=l.publication_id WHERE l.attempt_id=?",
            attempt.get("id"));
    return rows.isEmpty() ? null : rows.get(0);
  }

  @Transactional
  public Map<String, Object> teacherRead(long attemptId) {
    var scope =
        database.one(
            "SELECT p.class_id FROM assessment_attempt_links l JOIN assessment_publications p ON"
                + " p.id=l.publication_id WHERE l.attempt_id=?",
            attemptId);
    access.classAccess(Long.parseLong(scope.get("class_id").toString()));
    var attempt =
        database.one("SELECT * FROM account_answer_attempts WHERE id=? FOR UPDATE", attemptId);
    expireIfNeeded(attempt);
    return snapshot(attempt);
  }

  @Transactional
  public Map<String, Object> gradePython(long attemptId, String questionId, long revision, int score) {
    var scope = database.one("""
        SELECT p.id,p.class_id FROM assessment_attempt_links l
        JOIN assessment_publications p ON p.id=l.publication_id WHERE l.attempt_id=?
        """, attemptId);
    access.classAccess(Long.parseLong(scope.get("class_id").toString()));
    database.one("SELECT id FROM assessment_publications WHERE id=? FOR UPDATE", scope.get("id"));
    var attempt = database.one("SELECT * FROM account_answer_attempts WHERE id=? FOR UPDATE", attemptId);
    if (!isSubmitted(attempt)) throw new BusinessException("只能批改已交卷的作答");
    if (((Number) attempt.get("revision")).longValue() != revision)
      throw new BusinessException(HttpStatus.CONFLICT, "答卷已更新，请重新打开后批改");
    var question = paper.fromSnapshot(attempt.get("paper_snapshot")).stream()
        .filter(item -> item.id().equals(questionId) && item.python() != null && item.python().manual())
        .findFirst().orElseThrow(() -> new BusinessException("本题不是待人工批改的 Python 补全题"));
    if (score < 0 || score > question.points()) throw new BusinessException("评分超出本题分值范围");
    int updated = database.execute("""
        UPDATE account_answer_responses SET score=?,is_correct=?
        WHERE attempt_id=? AND question_key=? AND response IS NOT NULL AND score IS NULL
        """, score, score == question.points(), attemptId, questionId);
    if (updated != 1) throw new BusinessException(HttpStatus.CONFLICT, "本题未作答或已批改");
    var totals = database.one("""
        SELECT COUNT(*)-COUNT(score) pending, COALESCE(SUM(score),0) total,
          COALESCE(SUM(is_correct=1),0) correct_count
        FROM account_answer_responses WHERE attempt_id=?
        """, attemptId);
    if (((Number) totals.get("pending")).intValue() == 0) {
      attempt.put("total_score", totals.get("total"));
      attempt.put("correct_count", totals.get("correct_count"));
    }
    database.execute("UPDATE account_answer_attempts SET total_score=?,correct_count=?,revision=revision+1 WHERE id=?",
        attempt.get("total_score"), attempt.get("correct_count"), attemptId);
    if (attempt.get("total_score") != null) {
      AssessmentRankingStore.changedByAttempt(database, attemptId);
      live.changed(Long.parseLong(scope.get("id").toString()), true, true);
    }
    access.audit("grade_python_completion", "answer_attempt", attemptId);
    attempt.put("revision", revision + 1);
    return snapshot(attempt);
  }

  private static boolean isSubmitted(Map<String, Object> attempt) {
    return attempt.get("status").equals("submitted");
  }

  private static boolean isClosed(Map<String, Object> attempt) {
    return "closed".equals(attempt.get("status"));
  }

  private static boolean isFreePractice(Map<String, Object> attempt) {
    return FREE_PRACTICE_VERSION.equals(attempt.get("paper_version"));
  }

  private static boolean truth(Object value) {
    return Boolean.TRUE.equals(value) || value instanceof Number number && number.intValue() == 1;
  }

  private static Long epoch(Object value) {
    return value == null ? null : Instant.parse(value.toString()).toEpochMilli();
  }

  private static LocalDateTime utc(Instant instant) {
    return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
