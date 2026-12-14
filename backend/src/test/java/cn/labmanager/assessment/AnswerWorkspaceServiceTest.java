package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import cn.labmanager.security.CurrentUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class AnswerWorkspaceServiceTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final Database database = mock(Database.class);
  private final AccessControl access = mock(AccessControl.class);
  private final Instant now = Instant.parse("2026-11-20T10:00:00Z");
  private AnswerPaper paper;
  private AnswerWorkspaceService service;
  private Map<String, Object> attempt;

  @BeforeEach
  void setup() throws Exception {
    paper = new AnswerPaper(mapper);
    service = new AnswerWorkspaceService(database, access, paper, Clock.fixed(now, ZoneOffset.UTC), mock(AssessmentLiveUpdates.class));
    attempt =
        fields(
            "id",
            "51",
            "owner_id",
            "7",
            "mode",
            "practice",
            "status",
            "in_progress",
            "paper_snapshot",
            mapper.writeValueAsString(paper.questions()),
            "revision",
            2,
            "started_at",
            now.minusSeconds(100).toString(),
            "deadline_at",
            null,
            "paused_at",
            null,
            "paused_milliseconds",
            0L,
            "submitted_at",
            null,
            "correct_count",
            null,
            "total_score",
            null);
    when(access.user()).thenReturn(new CurrentUser(7, "teacher", "教师", "teacher", false));
    when(database.one(anyString(), any(Object[].class))).thenReturn(attempt);
    when(database.list(anyString(), any(Object[].class))).thenReturn(List.of());
  }

  @Test
  @SuppressWarnings("unchecked")
  void exitingAnOpenExamKeepsSavedResponsesAndItsDeadline() {
    var deadline = now.plusSeconds(60).toString();
    attempt.put("mode", "exam");
    attempt.put("deadline_at", deadline);
    when(database.list(startsWith("SELECT question_key"), any(Object[].class)))
        .thenReturn(List.of(fields("question_key", "file-copy", "response", "\"copy-paste\"")));

    service.discard(51, 2L, null);

    verify(database, never()).execute(anyString(), any(Object[].class));
    assertEquals(deadline, attempt.get("deadline_at"));
    assertEquals(2, attempt.get("revision"));
    var resumed = service.read(51);
    assertEquals(now.plusSeconds(60).toEpochMilli(), resumed.get("deadlineAt"));
    assertEquals(
        mapper.getNodeFactory().textNode("copy-paste"),
        ((Map<String, Object>) resumed.get("responses")).get("file-copy"));
  }

  @Test
  void explicitlyExitingPracticeStillClearsPreviousAnswers() {
    service.discard(51, 2L, null);

    verify(database)
        .one("SELECT * FROM account_answer_attempts WHERE id=? AND owner_id=? FOR UPDATE", 51L, 7L);
    verify(database)
        .execute(
            "DELETE FROM account_answer_responses WHERE attempt_id=? AND time_spent_milliseconds IS"
                + " NULL",
            51L);
    verify(database)
        .execute(startsWith("UPDATE account_answer_responses SET response=NULL,marked=0"), eq(51L));
    assertEquals(3L, attempt.get("revision"));
  }

  @Test
  void discardingDoesNotEraseASubmittedAttempt() {
    attempt.put("status", "submitted");
    service.discard(51, 2L, null);
    verify(database, never()).execute(anyString(), any(Object[].class));
  }

  @Test
  @SuppressWarnings("unchecked")
  void ignoresPreviouslyCheckedAnswersUntilSubmissionAndScopesReadsToCurrentAccount() {
    var snapshot = service.read(51);
    var questions = (List<Map<String, Object>>) snapshot.get("questions");
    assertEquals(10, questions.size());
    assertTrue(
        questions.stream()
            .noneMatch(
                question ->
                    question.containsKey("correct") || question.containsKey("explanation")));
    verify(database)
        .one("SELECT * FROM account_answer_attempts WHERE id=? AND owner_id=? FOR UPDATE", 51L, 7L);
    when(database.list(startsWith("SELECT question_key"), any(Object[].class)))
        .thenReturn(
            List.of(
                fields(
                    "question_key",
                    "file-copy",
                    "response",
                    "\"copy-paste\"",
                    "marked",
                    1,
                    "checked",
                    1)));
    questions = (List<Map<String, Object>>) service.read(51).get("questions");
    assertTrue(
        questions.stream()
            .noneMatch(
                question ->
                    question.containsKey("correct") || question.containsKey("explanation")));
    attempt.put("status", "submitted");
    attempt.put("submitted_at", now.toString());
    questions = (List<Map<String, Object>>) service.read(51).get("questions");
    assertTrue(
        questions.stream()
            .allMatch(
                question ->
                    question.containsKey("correct") && question.containsKey("explanation")));
  }

  @Test
  void staleRevisionCannotOverwriteSavedAnswer() {
    var failure =
        assertThrows(
            BusinessException.class,
            () ->
                service.save(
                    51, "file-copy", 1, mapper.valueToTree("copy-paste"), false, false, null));
    assertEquals(HttpStatus.CONFLICT, failure.getStatus());
    verify(database, never()).execute(anyString(), any(Object[].class));
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(strings = {"practice", "exam"})
  void unsubmittedAttemptCannotReleaseAnswerThroughCheckFlag(String mode) {
    attempt.put("mode", mode);
    var failure =
        assertThrows(
            BusinessException.class,
            () ->
                service.save(
                    51, "file-copy", 2, mapper.valueToTree("copy-paste"), false, true, null));
    assertEquals(HttpStatus.FORBIDDEN, failure.getStatus());
    verify(database, never()).execute(anyString(), any(Object[].class));
  }

  @Test
  void pausedPracticeCanResumeAndAccumulatesServerMeasuredPause() {
    attempt.put("paused_at", now.minusSeconds(25).toString());
    attempt.put("paused_milliseconds", 3000L);
    var result = service.act(51, 2, "resume");
    assertNull(result.get("pausedAt"));
    assertEquals(28000L, result.get("pausedMilliseconds"));
    assertEquals(3L, result.get("revision"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void lateExamAnswerIsNotSavedAndDeadlineClosesAttempt() {
    attempt.put("mode", "exam");
    attempt.put("deadline_at", now.minusSeconds(1).toString());
    var result =
        service.save(51, "file-copy", 2, mapper.valueToTree("copy-paste"), true, true, null);
    assertEquals(now.minusSeconds(1).toEpochMilli(), result.get("submittedAt"));
    assertEquals("timeout", result.get("submissionReason"));
    assertEquals(0, result.get("totalScore"));
    assertTrue(((Map<String, Object>) result.get("responses")).isEmpty());
    verify(database, never())
        .execute(
            startsWith("INSERT INTO account_answer_responses(attempt_id,question_key,response,"),
            any(Object[].class));
  }

  @Test
  void manualClosurePreservesSavedAnswersWithoutSubmittingOrAcceptingWrites() {
    attempt.put("status", "closed");
    attempt.put("deadline_at", now.minusSeconds(5).toString());
    attempt.put("submission_reason", "teacher_closed");
    when(database.list(startsWith("SELECT question_key"), any(Object[].class)))
        .thenReturn(List.of(fields("question_key", "file-copy", "response", "\"copy-paste\"")));

    var result = service.act(51, 2, "submit");
    assertEquals(true, result.get("closedByTeacher"));
    assertEquals("teacher_closed", result.get("submissionReason"));
    assertEquals(Map.of("file-copy", mapper.valueToTree("copy-paste")), result.get("responses"));
    assertNull(result.get("submittedAt"));
    assertNull(result.get("totalScore"));
    assertEquals(false, result.get("scoreAvailable"));
    assertEquals(false, result.get("reviewAvailable"));
    assertEquals(true,
        service.save(51, "file-copy", 2, mapper.valueToTree("cut-paste"), true, false, null)
            .get("closedByTeacher"));
    assertNull(service.trackQuestion(51, "client", "file-copy", true));
    service.discard(51, 2L, "client");
    when(database.list(startsWith("SELECT * FROM account_answer_attempts"), any(Object[].class)))
        .thenReturn(List.of(attempt));
    service.closeExpiredAttempts();

    verify(database, never()).execute(anyString(), any(Object[].class));
  }

  @Test
  void resubmissionIsIdempotentEvenWithOldRevision() {
    attempt.put("status", "submitted");
    attempt.put("submitted_at", now.toString());
    service.act(51, 0, "submit");
    verify(database, never()).execute(anyString(), any(Object[].class));
  }

  @Test
  void firstReceiptAndSavedSubmissionUseTheSameMillisecond() {
    Instant precise = now.plusNanos(123_987_654);
    service = new AnswerWorkspaceService(database, access, paper, Clock.fixed(precise, ZoneOffset.UTC), mock(AssessmentLiveUpdates.class));
    var result = service.act(51, 2, "submit");

    assertEquals(precise.toEpochMilli(), result.get("submittedAt"));
    assertEquals(now.plusMillis(123).toString(), attempt.get("submitted_at"));
    assertEquals(result.get("submittedAt"), service.act(51, 2, "submit").get("submittedAt"));
    verify(database).execute(startsWith("UPDATE account_answer_attempts SET status='submitted'"),
        eq(java.time.LocalDateTime.ofInstant(now.plusMillis(123), ZoneOffset.UTC)),
        eq("manual"), eq(0), eq(0), eq("51"));
  }

  @Test
  void savesExclusionWithoutTreatingTheOptionAsAnAnswer() throws Exception {
    String excluded = "[\"copy-paste\"]";
    when(database.json(any())).thenAnswer(call -> mapper.writeValueAsString(call.getArgument(0)));
    when(database.list(startsWith("SELECT question_key"), any(Object[].class)))
        .thenReturn(List.of(fields("question_key", "file-copy", "excluded_options", excluded)));

    var snapshot = service.save(51, "file-copy", 2, null, false, false, List.of("copy-paste"));

    assertEquals(Map.of("file-copy", mapper.readTree(excluded)), snapshot.get("excludedOptions"));
    assertEquals(Map.of(), snapshot.get("responses"));
    verify(database)
        .execute(
            startsWith("INSERT INTO account_answer_responses(attempt_id,question_key,response,"),
            eq(51L),
            eq("file-copy"),
            isNull(),
            eq(false),
            eq(excluded));
    assertEquals(snapshot.get("excludedOptions"), service.read(51).get("excludedOptions"));

    attempt.put("status", "submitted");
    assertEquals(Map.of(), service.read(51).get("excludedOptions"));
  }

  @Test
  void rejectsExcludingAnUnknownOptionOrTheSubmittedSelection() {
    assertThrows(
        BusinessException.class,
        () -> service.save(51, "file-copy", 2, null, false, false, List.of("unknown")));
    assertThrows(
        BusinessException.class,
        () ->
            service.save(
                51,
                "file-copy",
                2,
                mapper.valueToTree("copy-paste"),
                false,
                false,
                List.of("copy-paste")));
    verify(database, never()).execute(anyString(), any(Object[].class));
  }

  @Test
  @SuppressWarnings("unchecked")
  void uniformReleaseWithholdsGradesAndAnswersUntilTheExamCloses() {
    when(access.user()).thenReturn(new CurrentUser(7, "student", "学生", "student", false));
    attempt.put("mode", "exam");
    attempt.put("status", "submitted");
    attempt.put("submitted_at", now.toString());
    attempt.put("total_score", 10);
    attempt.put("correct_count", 1);
    var published =
        fields(
            "title",
            "统一开放",
            "status",
            "published",
            "answer_release",
            "after_close",
            "closes_at",
            now.plusSeconds(600).toString());
    when(database.list(startsWith("SELECT p.*,l.student_id"), any(Object[].class)))
        .thenReturn(List.of(published));
    when(database.list(startsWith("SELECT question_key"), any(Object[].class)))
        .thenReturn(List.of(fields("question_key", "file-copy", "time_spent_milliseconds", 4200L)));
    when(database.list(startsWith("SELECT answer.question_key"), any(Object[].class)))
        .thenReturn(List.of(fields("question_key", "file-copy", "answered", 2L, "correct", 1L)));

    var held = service.read(51);
    assertEquals(false, held.get("reviewAvailable"));
    assertNull(held.get("totalScore"));
    assertNull(held.get("correctCount"));
    assertTrue(
        ((List<Map<String, Object>>) held.get("questions"))
            .stream()
                .noneMatch(
                    question ->
                        question.containsKey("correct")
                            || question.containsKey("classAnswerStats")
                            || question.containsKey("timeSpentMilliseconds")));
    verify(database, never()).list(startsWith("SELECT answer.question_key"), any(Object[].class));

    published.put("status", "closed");
    var released = service.read(51);
    assertEquals(true, released.get("reviewAvailable"));
    assertEquals(10, released.get("totalScore"));
    var first =
        ((List<Map<String, Object>>) released.get("questions"))
            .stream()
                .filter(question -> question.get("id").equals("file-copy"))
                .findFirst()
                .orElseThrow();
    assertEquals(4200L, first.get("timeSpentMilliseconds"));
    assertEquals(Map.of("answered", 2L, "correct", 1L), first.get("classAnswerStats"));
    assertTrue(
        ((List<Map<String, Object>>) released.get("questions"))
            .stream().allMatch(question -> question.containsKey("correct")));
  }

  @Test
  @SuppressWarnings("unchecked")
  void practiceFeedbackControlsStudentFieldsButDoesNotHideGradesFromTeachers() {
    when(access.user()).thenReturn(new CurrentUser(7, "student", "学生", "student", false));
    var published =
        fields(
            "id", "42",
            "title", "练习",
            "mode", "practice",
            "status", "published",
            "answer_release", "on_submit",
            "practice_feedback", "explanation_only",
            "closes_at", now.plusSeconds(600).toString());
    when(database.list(startsWith("SELECT p.*,l.student_id"), any(Object[].class)))
        .thenReturn(List.of(published));
    var beforeSubmission = service.read(51);
    var openQuestions = (List<Map<String, Object>>) beforeSubmission.get("questions");
    assertEquals(false, beforeSubmission.get("reviewAvailable"));
    assertTrue(openQuestions.stream().noneMatch(question -> question.containsKey("explanation")));
    attempt.put("status", "submitted");
    attempt.put("submitted_at", now.toString());
    attempt.put("total_score", 10);
    attempt.put("correct_count", 1);

    for (var feedback : List.of("explanation_only", "answer_only")) {
      published.put("practice_feedback", feedback);
      var snapshot = service.readSubmitted(51);
      assertEquals(true, snapshot.get("reviewAvailable"));
      assertEquals(false, snapshot.get("scoreAvailable"));
      assertEquals(feedback, snapshot.get("practiceFeedback"));
      assertNull(snapshot.get("totalScore"));
      assertNull(snapshot.get("correctCount"));
      assertNull(snapshot.get("maximumScore"));
      for (var question : (List<Map<String, Object>>) snapshot.get("questions")) {
        assertEquals(feedback.equals("answer_only"), question.containsKey("correct"));
        assertEquals(feedback.equals("explanation_only"), question.containsKey("explanation"));
        assertFalse(question.containsKey("score"));
        assertFalse(question.containsKey("classAnswerStats"));
        assertFalse(question.containsKey("cohortAnswerStats"));
      }
    }
    verify(database, never()).list(startsWith("SELECT answer.question_key"), any(Object[].class));

    when(access.user()).thenReturn(new CurrentUser(7, "teacher", "教师", "teacher", false));
    var teacher = service.readSubmitted(51);
    assertEquals(true, teacher.get("scoreAvailable"));
    assertEquals(10, teacher.get("totalScore"));
    assertTrue(
        ((List<Map<String, Object>>) teacher.get("questions")).stream()
            .allMatch(question -> question.containsKey("correct") && question.containsKey("explanation")));
  }

  @Test
  @SuppressWarnings("unchecked")
  void anExamScoreCanBeVisibleWithoutAnswersOrCorrectnessDetails() {
    when(access.user()).thenReturn(new CurrentUser(7, "student", "学生", "student", false));
    attempt.put("mode", "exam");
    attempt.put("status", "submitted");
    attempt.put("submitted_at", now.toString());
    attempt.put("total_score", 10);
    attempt.put("correct_count", 1);
    var publication =
        fields(
            "title", "考试",
            "mode", "exam",
            "status", "closed",
            "exam_score_release", "after_class",
            "exam_review_release", "manual",
            "closes_at", now.minusSeconds(1).toString());
    when(database.list(startsWith("SELECT p.*,l.student_id"), any(Object[].class)))
        .thenReturn(List.of(publication));

    var scoreOnly = service.readSubmitted(51);
    assertEquals(true, scoreOnly.get("scoreAvailable"));
    assertEquals(false, scoreOnly.get("reviewAvailable"));
    assertEquals(10, scoreOnly.get("totalScore"));
    assertNull(scoreOnly.get("correctCount"));
    assertTrue(
        ((List<Map<String, Object>>) scoreOnly.get("questions")).stream()
            .noneMatch(question -> question.containsKey("correct")
                || question.containsKey("explanation") || question.containsKey("classAnswerStats")));
    publication.put("exam_review_released_at", now.toString());
    assertEquals(true, service.readSubmitted(51).get("reviewAvailable"));
  }

  @Test
  void timingAccumulatesForegroundIntervalsWithoutChangingTheAnswerRevision() {
    var client = "abcd".repeat(8);
    attempt.put("timing_question_key", "file-copy");
    attempt.put("timing_client_id", client);
    attempt.put("timing_updated_at", now.minusMillis(3200).toString());

    service.trackQuestion(51, client, null, false);

    verify(database)
        .execute(
            startsWith(
                "INSERT INTO"
                    + " account_answer_responses(attempt_id,question_key,time_spent_milliseconds)"),
            eq("51"),
            eq("file-copy"),
            eq(3200L));
    verify(database)
        .execute(
            startsWith("UPDATE account_answer_attempts SET timing_question_key"),
            isNull(),
            isNull(),
            isNull(),
            eq(51L));
    assertEquals(2, attempt.get("revision"));
  }

  @Test
  void staleTimingGapsAndStopSignalsFromOtherTabsDoNotChargeTheStudent() {
    var client = "abcd".repeat(8);
    attempt.put("timing_question_key", "file-copy");
    attempt.put("timing_client_id", client);
    attempt.put("timing_updated_at", now.minusSeconds(30).toString());

    service.trackQuestion(51, "1234".repeat(8), null, false);
    verify(database, never()).execute(anyString(), any(Object[].class));
    service.trackQuestion(51, client, "file-copy", false);
    verify(database, never())
        .execute(startsWith("INSERT INTO account_answer_responses"), any(Object[].class));
  }

  @Test
  void reconnectingAndReturningFromBackgroundDoNotCreditUnconfirmedTime() {
    var originalClient = "abcd".repeat(8);
    var newClient = "1234".repeat(8);
    attempt.put("timing_question_key", "file-copy");
    attempt.put("timing_client_id", originalClient);
    attempt.put("timing_updated_at", now.minusSeconds(4).toString());
    when(database.list(startsWith("SELECT question_key,time_spent_milliseconds"), eq(51L)))
        .thenReturn(List.of(fields("question_key", "file-copy", "time_spent_milliseconds", 1250L)));

    var reconnected = service.trackQuestion(51, newClient, "file-copy", false);
    assertEquals(1250L, reconnected.activeMilliseconds());
    assertEquals(now.toEpochMilli(), reconnected.runningSince());
    assertEquals(newClient, reconnected.clientId());
    assertEquals("file-copy", reconnected.runningQuestionId());
    assertEquals(Map.of("file-copy", 1250L), reconnected.questionMilliseconds());

    attempt.put("timing_updated_at", now.minusSeconds(2).toString());
    service.trackQuestion(51, newClient, "file-copy", true);
    verify(database, never())
        .execute(startsWith("INSERT INTO account_answer_responses"), any(Object[].class));
  }

  @Test
  void automaticSubmissionKeepsRecordedTimeWithoutAddingAnUnconfirmedInterval() {
    attempt.put("mode", "exam");
    attempt.put("deadline_at", now.minusSeconds(1).toString());
    attempt.put("timing_question_key", "file-copy");
    attempt.put("timing_updated_at", now.minusSeconds(4).toString());
    attempt.put("active_timer_enabled", 1);
    when(database.list(startsWith("SELECT question_key"), any(Object[].class)))
        .thenReturn(List.of(fields("question_key", "file-copy", "time_spent_milliseconds", 1300L)));
    var result = service.read(51);
    var timing = (AnswerWorkspaceService.QuestionTiming) result.get("questionTiming");
    assertEquals(1300L, timing.activeMilliseconds());
    assertNull(timing.runningSince());
    assertEquals("timeout", result.get("submissionReason"));
    verify(database, never())
        .execute(
            startsWith(
                "INSERT INTO"
                    + " account_answer_responses(attempt_id,question_key,time_spent_milliseconds)"),
            any(Object[].class));
  }

  @Test
  void staleExitCannotClearAnswersFromAnotherPage() {
    var client = "abcd".repeat(8);
    attempt.put("timing_client_id", client);
    assertThrows(BusinessException.class, () -> service.discard(51, 1L, client));
    assertThrows(BusinessException.class, () -> service.discard(51, 2L, "1234".repeat(8)));
    verify(database, never()).execute(anyString(), any(Object[].class));
  }

  @Test
  void orderingRejectsMissingDuplicateAndForeignStepsAndGradesOnlyExactOrder() {
    var question =
        paper.questions().stream()
            .filter(item -> item.type().equals("ordering"))
            .findFirst()
            .orElseThrow();
    assertTrue(AnswerPaper.isCorrect(question, question.correct()));
    assertFalse(AnswerPaper.isCorrect(question, null));
    assertThrows(
        BusinessException.class,
        () -> AnswerPaper.validateResponse(question, mapper.valueToTree(List.of("select"))));
    assertThrows(
        BusinessException.class,
        () ->
            AnswerPaper.validateResponse(
                question, mapper.valueToTree(List.of("select", "select", "open", "paste"))));
    assertThrows(
        BusinessException.class,
        () ->
            AnswerPaper.validateResponse(
                question, mapper.valueToTree(List.of("select", "copy", "open", "foreign"))));
    assertFalse(
        AnswerPaper.isCorrect(
            question, mapper.valueToTree(List.of("copy", "select", "open", "paste"))));
  }

  @Test
  void shufflingPreservesQuestionIdentityAndGradingForEveryQuestionType() {
    var snapshot = attempt.get("paper_snapshot");
    var firstPaper = paper.shuffleForAttempt(snapshot, new Random(29));
    var secondPaper = paper.shuffleForAttempt(snapshot, new Random(41));
    assertNotEquals(
        firstPaper.stream().map(AnswerPaper.Question::id).toList(),
        secondPaper.stream().map(AnswerPaper.Question::id).toList());
    assertTrue(
        firstPaper.stream()
            .anyMatch(
                firstQuestion ->
                    secondPaper.stream()
                        .anyMatch(
                            secondQuestion ->
                                firstQuestion.id().equals(secondQuestion.id())
                                    && !firstQuestion.options().equals(secondQuestion.options()))));

    for (var original : paper.questions()) {
      var shuffled =
          firstPaper.stream()
              .filter(question -> question.id().equals(original.id()))
              .findFirst()
              .orElseThrow();
      assertEquals(Set.copyOf(original.options()), Set.copyOf(shuffled.options()));
      assertEquals(original.points(), shuffled.points());
      assertEquals(original.correct(), shuffled.correct());
      assertTrue(AnswerPaper.isCorrect(shuffled, original.correct()));
      if (shuffled.type().equals("ordering")) {
        var initialOrder = shuffled.options().stream().map(AnswerPaper.Option::id).toList();
        assertFalse(AnswerPaper.isCorrect(shuffled, mapper.valueToTree(initialOrder)));
      } else {
        var incorrect =
            shuffled.options().stream()
                .map(AnswerPaper.Option::id)
                .filter(id -> !id.equals(original.correct().asText()))
                .findFirst()
                .orElseThrow();
        assertFalse(AnswerPaper.isCorrect(shuffled, mapper.valueToTree(incorrect)));
      }
    }
    assertEquals(paper.questions(), paper.fromSnapshot(snapshot));
  }

  @Test
  void judgmentAlwaysShowsTrueThenFalseWithoutChangingCorrectAnswer() {
    var original = new AnswerPaper.Question(
        "judgment", "judgment", "判断题",
        List.of(new AnswerPaper.Option("false", "错误"), new AnswerPaper.Option("true", "正确")),
        mapper.valueToTree("false"), "解释");
    for (int seed = 0; seed < 12; seed++) {
      var snapshot = paper.shuffled(List.of(original), new Random(seed)).get(0);
      assertEquals(List.of("true", "false"), snapshot.options().stream().map(AnswerPaper.Option::id).toList());
      assertTrue(AnswerPaper.isCorrect(snapshot, mapper.valueToTree("false")));
      assertFalse(AnswerPaper.isCorrect(snapshot, mapper.valueToTree("true")));
    }
    assertEquals("false", original.options().get(0).id());
  }

  @Test
  void optionLockPreservesOrderForPositionDependentQuestion() throws Exception {
    var original = paper.questions().get(0);
    var locked =
        new AnswerPaper.Question(
            original.id(),
            original.type(),
            "以下选项中，A、B 两项正确的是？",
            original.options(),
            original.correct(),
            original.explanation(),
            original.image(),
            original.score(),
            true);
    assertTrue(AssessmentPaperService.dependsOnPosition(locked));
    var snapshot = mapper.writeValueAsString(List.of(locked));
    var shuffled = paper.shuffleForAttempt(snapshot, new Random(29)).get(0);
    assertEquals(locked.options(), shuffled.options());
    assertTrue(AnswerPaper.isCorrect(shuffled, locked.correct()));
  }
}
