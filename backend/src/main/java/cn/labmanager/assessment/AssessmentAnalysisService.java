package cn.labmanager.assessment;

import static cn.labmanager.common.Values.id;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssessmentAnalysisService {
  private static final String ATTEMPT_SELECTION =
      """
      SELECT link.student_id, MAX(link.attempt_id) AS last_id,
             (SELECT chosen.attempt_id
              FROM assessment_attempt_links chosen
              JOIN account_answer_attempts submitted ON submitted.id=chosen.attempt_id
              WHERE chosen.publication_id=link.publication_id AND chosen.student_id=link.student_id
                AND submitted.status='submitted'
              ORDER BY COALESCE(submitted.submitted_at,submitted.started_at) %1$s,
                       submitted.id %1$s LIMIT 1) AS submitted_id
      FROM assessment_attempt_links link
      WHERE link.publication_id=?
      GROUP BY link.publication_id,link.student_id
      """;
  private static final int BAND_COUNT = 5;
  private static final String BASELINE_ATTEMPTS =
      """
      SELECT link.student_id,MAX(link.attempt_id) AS submitted_id
      FROM assessment_attempt_links link
      JOIN account_answer_attempts attempt ON attempt.id=link.attempt_id
      WHERE link.publication_id=? AND attempt.status='submitted' AND attempt.total_score IS NOT NULL AND attempt.submitted_at<=?
      GROUP BY link.student_id
      """;

  private final Database database;
  private final AccessControl access;
  private final AnswerPaper paper;

  public AssessmentAnalysisService(Database database, AccessControl access, AnswerPaper paper) {
    this.database = database;
    this.access = access;
    this.paper = paper;
  }

  public record Question(
      String id,
      String type,
      String prompt,
      String image,
      int points,
      List<AnswerPaper.Option> options,
      String correctOptionId,
      String chapter,
      String knowledge) {}

  public record QuestionCount(int correct, int wrong, int unanswered, List<Integer> optionCounts) {}

  public record ScoreBand(int count, List<QuestionCount> questions) {}

  public record Comparison(int students, List<Integer> beforeCorrect, List<Integer> afterCorrect) {}

  public record Student(
      String studentId,
      String name,
      String studentNo,
      String status,
      String attemptId,
      Integer score,
      Integer scoreBand,
      int correct,
      int wrong,
      int unanswered, String outcomes) {
    public Student(String studentId,String name,String studentNo,String status,String attemptId,
        Integer score,Integer scoreBand,int correct,int wrong,int unanswered){
      this(studentId,name,studentNo,status,attemptId,score,scoreBand,correct,wrong,unanswered,"");
    }
  }

  public record Report(
      String title,
      String className,
      String attemptBasis,
      int maximumScore,
      int submitted,
      int inProgress,
      int notStarted,
      int closedWithoutSubmission,
      Double averageScore,
      GradeThresholds gradeThresholds,
      List<Question> questions,
      List<QuestionCount> questionCounts,
      List<ScoreBand> scoreBands,
      List<Student> students,
      Comparison comparison) {}

  @Transactional(readOnly = true)
  public Report report(long publicationId, String requestedBasis) {
    var publication =
        database.one(
            """
            SELECT publication.class_id, publication.title, publication.paper_snapshot, publication.mode,
                   publication.purpose, publication.source_publication_id, publication.created_at,
                   publication.maximum_score, publication.grade_thresholds, classes.name AS class_name
            FROM assessment_publications publication
            JOIN classes ON classes.id=publication.class_id
            WHERE publication.id=?
            """,
            publicationId);
    access.classAccess(id(publication.get("class_id")));
    String attemptBasis = attemptBasis(publication.get("mode"), requestedBasis);
    String attemptSelection = ATTEMPT_SELECTION.formatted("first".equals(attemptBasis) ? "ASC" : "DESC");
    var questions = paper.fromSnapshot(publication.get("paper_snapshot"));
    int maximumScore = ((Number) publication.get("maximum_score")).intValue();
    var roster =
        database.list(
            """
            SELECT roster.student_id, roster.name_snapshot, roster.student_no_snapshot,
                   last_attempt.status AS last_status, submitted.id AS submitted_id, submitted.total_score
            FROM assessment_publication_students roster
            LEFT JOIN (%s) latest ON latest.student_id=roster.student_id
            LEFT JOIN account_answer_attempts last_attempt ON last_attempt.id=latest.last_id
            LEFT JOIN account_answer_attempts submitted ON submitted.id=latest.submitted_id
            WHERE roster.publication_id=?
            ORDER BY roster.student_id
            """
                .formatted(attemptSelection),
            publicationId,
            publicationId);
    var responses = loadResponses(attemptSelection, publicationId);
    var questionCounts = counters(questions);
    var bandCounters = new ArrayList<List<QuestionCounter>>(BAND_COUNT);
    for (int band = 0; band < BAND_COUNT; band++) bandCounters.add(counters(questions));
    var bandCounts = new int[BAND_COUNT];
    var students = new ArrayList<Student>(roster.size());
    int submittedCount = 0;
    int gradedCount = 0;
    int inProgress = 0;
    int closedWithoutSubmission = 0;
    long scoreTotal = 0;
    for (var row : roster) {
      String studentId = row.get("student_id").toString();
      String name = row.get("name_snapshot").toString();
      String studentNo = row.get("student_no_snapshot").toString();
      if (row.get("submitted_id") == null) {
        boolean ongoing = "in_progress".equals(row.get("last_status"));
        boolean closed = "closed".equals(row.get("last_status"));
        if (ongoing) inProgress++;
        if (closed) closedWithoutSubmission++;
        students.add(
            new Student(
                studentId,
                name,
                studentNo,
                ongoing ? "in_progress" : closed ? "closed" : "not_started",
                null,
                null,
                null,
                0,
                0,
                0));
        continue;
      }
      String attemptId = row.get("submitted_id").toString();
      submittedCount++;
      if (row.get("total_score") == null) {
        students.add(new Student(studentId, name, studentNo, "grading_pending", attemptId, null, null, 0, 0, 0));
        continue;
      }
      var answers = responses.getOrDefault(attemptId, Map.of());
      int score = ((Number) row.get("total_score")).intValue();
      int percentage = maximumScore == 0 ? 0 : score * 100 / maximumScore;
      int band = Math.min(Math.max(percentage / 10 - 5, 0), BAND_COUNT - 1);
      int correct = 0;
      int unanswered = 0;
      var outcomes = new StringBuilder(questions.size());
      for (int questionIndex = 0; questionIndex < questions.size(); questionIndex++) {
        var question = questions.get(questionIndex);
        var saved = answers.get(question.id());
        var answer = saved == null ? null : saved.response();
        boolean answered = answer != null && !answer.isNull();
        boolean isCorrect = answered && saved.isCorrect(question);
        outcomes.append(!answered ? '-' : isCorrect ? '1' : '0');
        if (isCorrect) correct++;
        if (!answered) unanswered++;
        questionCounts.get(questionIndex).add(answer, answered, isCorrect);
        bandCounters.get(band).get(questionIndex).add(answer, answered, isCorrect);
      }
      students.add(
          new Student(
              studentId,
              name,
              studentNo,
              "submitted",
              attemptId,
              score,
              band,
              correct,
              questions.size() - correct - unanswered,
              unanswered, outcomes.toString()));
      gradedCount++;
      bandCounts[band]++;
      scoreTotal += score;
    }
    var scoreBands = new ArrayList<ScoreBand>(BAND_COUNT);
    for (int band = 0; band < BAND_COUNT; band++) {
      scoreBands.add(new ScoreBand(bandCounts[band], totals(bandCounters.get(band))));
    }
    return new Report(
        publication.get("title").toString(),
        publication.get("class_name").toString(),
        attemptBasis,
        maximumScore,
        submittedCount,
        inProgress,
        roster.size() - submittedCount - inProgress - closedWithoutSubmission,
        closedWithoutSubmission,
        gradedCount == 0 ? null : (double) scoreTotal / gradedCount,
        GradeThresholds.fromStorage(database, publication.get("grade_thresholds")),
        questions.stream().map(AssessmentAnalysisService::questionInfo).toList(),
        totals(questionCounts),
        scoreBands,
        students,
        "correction".equals(publication.get("purpose"))
            ? compare(
                id(publication.get("source_publication_id")),
                LocalDateTime.ofInstant(
                    Instant.parse(publication.get("created_at").toString()), ZoneOffset.UTC),
                questions,
                students,
                responses)
            : null);
  }

  static String attemptBasis(Object mode, String requested) {
    if (requested != null && !requested.equals("first") && !requested.equals("latest"))
      throw new BusinessException("请选择首次交卷或最近一次交卷");
    if ("exam".equals(mode)) return "latest";
    return requested == null ? "first" : requested;
  }

  private Comparison compare(
      long sourceId,
      LocalDateTime cutoff,
      List<AnswerPaper.Question> questions,
      List<Student> students,
      Map<String, Map<String, RecordedAnswer>> childResponses) {
    var beforeAttempts = new HashMap<String, String>();
    for (var row : database.list(BASELINE_ATTEMPTS, sourceId, cutoff)) {
      beforeAttempts.put(row.get("student_id").toString(), row.get("submitted_id").toString());
    }
    var beforeResponses = loadResponses(BASELINE_ATTEMPTS, sourceId, cutoff);
    int matched = 0;
    var beforeCorrect = new int[questions.size()];
    var afterCorrect = new int[questions.size()];
    for (var student : students) {
      String sourceAttempt = beforeAttempts.get(student.studentId());
      if (student.score() == null || student.attemptId() == null || sourceAttempt == null) continue;
      matched++;
      var before = beforeResponses.getOrDefault(sourceAttempt, Map.of());
      var after = childResponses.getOrDefault(student.attemptId(), Map.of());
      for (int index = 0; index < questions.size(); index++) {
        var question = questions.get(index);
        if (before.containsKey(question.id()) && before.get(question.id()).isCorrect(question)) beforeCorrect[index]++;
        if (after.containsKey(question.id()) && after.get(question.id()).isCorrect(question)) afterCorrect[index]++;
      }
    }
    return new Comparison(
        matched,
        Arrays.stream(beforeCorrect).boxed().toList(),
        Arrays.stream(afterCorrect).boxed().toList());
  }

  record RecordedAnswer(JsonNode response, Object correctness) {
    boolean isCorrect(AnswerPaper.Question question) {
      if (question.python() != null && correctness != null)
        return Boolean.TRUE.equals(correctness) || correctness instanceof Number number && number.intValue() == 1;
      return AnswerPaper.isCorrect(question, response);
    }
  }

  private Map<String, Map<String, RecordedAnswer>> loadResponses(String attempts, Object... parameters) {
    var responses = new HashMap<String, Map<String, RecordedAnswer>>();
    for (var row :
        database.list(
            """
            SELECT response.attempt_id, response.question_key, response.response, response.is_correct
            FROM (%s) latest
            JOIN account_answer_responses response ON response.attempt_id=latest.submitted_id
            WHERE response.response IS NOT NULL
            """
                .formatted(attempts),
            parameters)) {
      responses
          .computeIfAbsent(row.get("attempt_id").toString(), ignored -> new HashMap<>())
          .put(row.get("question_key").toString(), new RecordedAnswer(paper.parseResponse(row.get("response")), row.get("is_correct")));
    }
    return responses;
  }

  private static Question questionInfo(AnswerPaper.Question question) {
    return new Question(
        question.id(),
        question.type(),
        question.prompt(),
        question.image(),
        question.points(),
        question.options(),
        question.correct() != null && question.correct().isTextual() ? question.correct().textValue() : null,
        question.chapter(),
        question.knowledge());
  }

  private static List<QuestionCounter> counters(List<AnswerPaper.Question> questions) {
    return questions.stream().map(QuestionCounter::new).toList();
  }

  private static List<QuestionCount> totals(List<QuestionCounter> counters) {
    return counters.stream().map(QuestionCounter::total).toList();
  }

  private static final class QuestionCounter {
    private final Map<String, Integer> optionPositions = new HashMap<>();
    private final int[] options;
    private int correct;
    private int wrong;
    private int unanswered;

    QuestionCounter(AnswerPaper.Question question) {
      boolean isChoice = List.of("single", "judgment").contains(question.type());
      options = new int[isChoice ? question.options().size() : 0];
      for (int index = 0; index < options.length; index++) {
        optionPositions.put(question.options().get(index).id(), index);
      }
    }

    void add(JsonNode answer, boolean answered, boolean isCorrect) {
      if (!answered) {
        unanswered++;
        return;
      }
      if (isCorrect) correct++;
      else wrong++;
      if (answer.isTextual()) {
        Integer position = optionPositions.get(answer.textValue());
        if (position != null) options[position]++;
      }
    }

    QuestionCount total() {
      return new QuestionCount(correct, wrong, unanswered, Arrays.stream(options).boxed().toList());
    }
  }
}
