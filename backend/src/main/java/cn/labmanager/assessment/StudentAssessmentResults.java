package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

@Service
class StudentAssessmentResults {
  private static final int PAGE_SIZE = 10;
  private static final int MINIMUM_CLASS_SAMPLE = 5;
  private static final int MINIMUM_REVIEW_QUESTIONS = 3;
  static final String SCORES_AVAILABLE =
      "(" + ExamRelease.SCORE_OPEN + " AND " + PracticeFeedback.SCORE_ALLOWED_SQL + ")";
  static final String STUDENT_SCORE_RELEASED_AT = """
      CAST(CASE WHEN latest.status='submitted' AND latest.total_score IS NOT NULL AND %s THEN
        CASE
          WHEN p.mode='exam' AND p.exam_score_release='manual' THEN
            GREATEST(latest.submitted_at,p.exam_scores_released_at)
          WHEN p.mode='exam' AND p.exam_score_release='after_class' THEN
            GREATEST(latest.submitted_at,%s,
              COALESCE(p.exam_grades_verified_at,latest.submitted_at))
          WHEN (p.mode<>'exam' OR p.exam_score_release IS NULL) AND p.answer_release='after_close' THEN
            GREATEST(latest.submitted_at,%s)
          ELSE latest.submitted_at
        END
      END AS DATETIME(3))
      """.formatted(SCORES_AVAILABLE, ExamRelease.CLASS_CLOSE, ExamRelease.CLASS_CLOSE).strip();
  private static final String DETAILS_AVAILABLE =
      "(" + ExamRelease.REVIEW_OPEN + " AND " + PracticeFeedback.SCORE_ALLOWED_SQL + ")";
  private static final String HISTORY_SCOPE =
      """
       FROM account_answer_attempts a
       JOIN assessment_attempt_links link ON link.attempt_id=a.id
       JOIN assessment_publications p ON p.id=link.publication_id
       JOIN classes c ON c.id=p.class_id
       WHERE a.owner_id=? AND a.status='submitted'
      """;
  private static final String LATEST_SUBMISSIONS =
      """
      SELECT MAX(a.id) attempt_id
      FROM assessment_publication_students roster
      JOIN assessment_attempt_links link
        ON link.publication_id=roster.publication_id AND link.student_id=roster.student_id
      JOIN account_answer_attempts a ON a.id=link.attempt_id AND a.status='submitted'
      WHERE roster.publication_id=?
      GROUP BY roster.student_id
      """;

  private final Database database;
  private final AccessControl access;
  private final AnswerPaper paper;
  private final AssessmentRankingStore rankings;

  StudentAssessmentResults(
      Database database, AccessControl access, AnswerPaper paper, AssessmentRankingStore rankings) {
    this.database = database;
    this.access = access;
    this.paper = paper;
    this.rankings = rankings;
  }

  @Transactional(readOnly = true)
  public Map<String, Object> history(int requestedPage, String type) {
    long ownerId = access.user().id();
    String filter =
        switch (type) {
          case "all" -> "";
          case "exam" -> " AND p.mode='exam' AND p.purpose='regular'";
          case "practice" -> " AND p.mode='practice' AND p.purpose='regular'";
          case "correction" -> " AND p.purpose='correction'";
          case "makeup" -> " AND p.purpose='makeup'";
          default -> throw new BusinessException("请选择有效的测评类型");
        };
    String scopedHistory = HISTORY_SCOPE + filter;
    long total = database.count("SELECT COUNT(*)" + scopedHistory, ownerId);
    long page =
        Math.min(Math.max(requestedPage, 1), Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE));
    var records =
        database.list(
            "SELECT a.id,p.id"
                + " publication_id,p.title,p.mode,p.purpose,p.practice_feedback,p.maximum_score,p.question_count,"
                + " c.name class_name,a.submitted_at,(a.total_score IS NULL) grading_pending,CASE WHEN a.total_score IS NOT NULL AND "
                + ExamRelease.REVIEW_OPEN
                + " THEN 1 ELSE 0 END review_available,"
                + " CASE WHEN a.total_score IS NOT NULL AND "
                + SCORES_AVAILABLE
                + " THEN 1 ELSE 0 END score_available,"
                + " CASE WHEN "
                + SCORES_AVAILABLE
                + " THEN a.total_score END total_score,"
                + " CASE WHEN "
                + DETAILS_AVAILABLE
                + " THEN a.correct_count END correct_count,"
                + " CASE WHEN "
                + DETAILS_AVAILABLE
                + " THEN COALESCE((SELECT SUM(response.time_spent_milliseconds) FROM"
                + " account_answer_responses response WHERE response.attempt_id=a.id), CASE WHEN"
                + " a.active_timer_enabled=1 THEN 0 END) END active_milliseconds, CASE WHEN"
                + " (p.mode='exam' AND p.exam_review_release='never') OR (p.mode='practice' AND p.practice_feedback='score_only')"
                + " THEN 1 ELSE 0 END review_never,"
                + " CASE WHEN "
                + SCORES_AVAILABLE
                + " AND EXISTS (SELECT 1 FROM assessment_exam_official_grades official"
                + " WHERE official.attempt_id=a.id) THEN 1 ELSE 0 END official_score,"
                + " CASE WHEN NOT "
                + ExamRelease.SCORE_OPEN
                + " AND (p.exam_score_release='after_class' OR (p.exam_score_release IS NULL AND"
                + " p.answer_release='after_close'))"
                + " AND (p.exam_grade_check_required=0 OR p.exam_grades_verified_at IS NOT NULL)"
                + " THEN "
                + ExamRelease.CLASS_CLOSE
                + " END score_available_at,"
                + " CASE WHEN NOT "
                + ExamRelease.REVIEW_OPEN
                + " THEN CASE WHEN p.exam_review_release='after_batch'"
                + " AND ("
                + ExamRelease.SCORE_OPEN
                + " OR (p.exam_score_release='after_class'"
                + " AND (p.exam_grade_check_required=0 OR p.exam_grades_verified_at IS NOT NULL)))"
                + " THEN "
                + ExamRelease.CLASS_CLOSE
                + " WHEN p.exam_review_release IS NULL AND p.answer_release='after_close' THEN"
                + " p.closes_at END END review_available_at"
                + scopedHistory
                + " ORDER BY a.submitted_at DESC,a.id DESC LIMIT ? OFFSET ?",
            ownerId,
            PAGE_SIZE,
            (page - 1) * PAGE_SIZE);
    var trend =
        database.list(
            "SELECT a.id,p.title,a.submitted_at,a.total_score,p.maximum_score"
                + scopedHistory
                + " AND a.total_score IS NOT NULL AND "
                + SCORES_AVAILABLE
                + " ORDER BY a.submitted_at DESC,a.id DESC LIMIT 12",
            ownerId);
    return fields(
        "records", records, "trend", trend, "page", page, "pageSize", PAGE_SIZE, "total", total);
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Map<String, Object> compare(long attemptId) {
    long ownerId = access.user().id();
    var selected =
        database.one(
            "SELECT p.id publication_id,p.title,p.mode,p.purpose,c.name class_name,p.maximum_score,"
                + " a.total_score,link.student_id,a.paper_snapshot,"
                + " CASE WHEN a.total_score IS NOT NULL AND "
                + SCORES_AVAILABLE
                + " THEN 1 ELSE 0 END score_available, CASE WHEN "
                + DETAILS_AVAILABLE
                + " THEN 1 ELSE 0 END review_available," + AssessmentRankingStore.VERSION
                + HISTORY_SCOPE
                + " AND a.id=?",
            ownerId,
            attemptId);
    if (((Number) selected.get("score_available")).intValue() == 0)
      throw new BusinessException(HttpStatus.FORBIDDEN, "本次答卷尚未开放本班对比");
    Object publicationId = selected.get("publication_id");
    var snapshot = rankings.read(publicationId, selected.get("ranking_version"));
    long roster = snapshot.roster().size();
    var ranked = snapshot.ranked();
    var placement = PracticeClassRanking.placement(ranked, (String) selected.get("student_id"));
    int maximumScore = ((Number) selected.get("maximum_score")).intValue();
    var distribution = bestScoreDistribution(ranked, maximumScore);
    var ownRank =
        placement == null
            ? null
            : fields(
                "position",
                placement.position(),
                "participants",
                placement.participants(),
                "shared",
                placement.shared(),
                "bestScore",
                placement.best().score(),
                "activeMilliseconds",
                placement.best().activeMilliseconds());
    long submitted = ((Number) distribution.get("submitted")).longValue();
    boolean available = submitted >= MINIMUM_CLASS_SAMPLE;
    return fields(
        "title",
        selected.get("title"),
        "className",
        selected.get("class_name"),
        "myScore",
        selected.get("total_score"),
        "maximumScore",
        selected.get("maximum_score"),
        "submitted",
        submitted,
        "roster",
        roster,
        "averageScore",
        available ? distribution.get("average_score") : null,
        "minimumSample",
        MINIMUM_CLASS_SAMPLE,
        "bands",
        available
            ? List.of(
                distribution.get("band_one"),
                distribution.get("band_two"),
                distribution.get("band_three"),
                distribution.get("band_four"),
                distribution.get("band_five"))
            : List.of(),
        "rank",
        ownRank,
        "practiceRank",
        "practice".equals(selected.get("mode")) ? ownRank : null,
        "reviewSuggestions",
        !ExamRelease.truth(selected.get("review_available"))
                || database.count(
                        "SELECT COUNT(*) FROM account_answer_attempts WHERE owner_id=? AND"
                            + " mode='exam' AND status='in_progress' AND"
                            + " deadline_at>UTC_TIMESTAMP(3)",
                        ownerId)
                    > 0
            ? List.of()
            : reviewSuggestions(attemptId, selected.get("paper_snapshot")));
  }

  private static Map<String, Object> bestScoreDistribution(
      List<PracticeClassRanking.Submission> ranked, int maximumScore) {
    int[] bands = new int[5];
    double sum = 0;
    for (var submission : ranked) {
      int percent = maximumScore > 0 ? 100 * submission.score() / maximumScore : 0;
      bands[percent < 60 ? 0 : Math.min(4, percent / 10 - 5)]++;
      sum += submission.score();
    }
    return fields(
        "submitted",
        ranked.size(),
        "average_score",
        ranked.isEmpty() ? null : sum / ranked.size(),
        "band_one",
        bands[0],
        "band_two",
        bands[1],
        "band_three",
        bands[2],
        "band_four",
        bands[3],
        "band_five",
        bands[4]);
  }

  private record ChapterPerformance(int total, int correct, String firstMissedQuestion) {}

  private List<Map<String, Object>> reviewSuggestions(long attemptId, Object snapshot) {
    var responses = new HashMap<String, Boolean>();
    for (var row :
        database.list(
            "SELECT question_key,is_correct FROM account_answer_responses"
                + " WHERE attempt_id=? AND is_correct IS NOT NULL",
            attemptId)) {
      responses.put(row.get("question_key").toString(), ExamRelease.truth(row.get("is_correct")));
    }
    var performance = new HashMap<String, ChapterPerformance>();
    for (var question : paper.fromSnapshot(snapshot)) {
      String chapter = question.chapter() == null ? "" : question.chapter().strip();
      if (chapter.isEmpty() && question.knowledge() != null) chapter = question.knowledge().strip();
      Boolean correct = responses.get(question.id());
      if (chapter.isEmpty() || correct == null) continue;
      var group = performance.getOrDefault(chapter, new ChapterPerformance(0, 0, null));
      String firstMissed = group.firstMissedQuestion();
      if (!correct && firstMissed == null) firstMissed = question.id();
      performance.put(
          chapter,
          new ChapterPerformance(
              group.total() + 1, group.correct() + (correct ? 1 : 0), firstMissed));
    }
    var suggestions = new ArrayList<>(performance.entrySet());
    suggestions.removeIf(
        entry ->
            entry.getValue().total() < MINIMUM_REVIEW_QUESTIONS
                || entry.getValue().firstMissedQuestion() == null);
    suggestions.sort(
        Comparator.<Map.Entry<String, ChapterPerformance>>comparingDouble(
                entry -> (double) entry.getValue().correct() / entry.getValue().total())
            .thenComparingInt(entry -> entry.getValue().correct() - entry.getValue().total())
            .thenComparing(Map.Entry::getKey));
    return suggestions.stream()
        .limit(3)
        .map(
            entry ->
                fields(
                    "chapter", entry.getKey(),
                    "correct", entry.getValue().correct(),
                    "total", entry.getValue().total(),
                    "questionKey", entry.getValue().firstMissedQuestion()))
        .toList();
  }

  static Map<String, Map<String, Object>> questionStatistics(
      Database database, Object publicationId) {
    var rows =
        database.list(
            """
            SELECT answer.question_key,COUNT(*) answered,SUM(answer.is_correct=1) correct
            FROM (%s) latest
            JOIN account_answer_responses answer ON answer.attempt_id=latest.attempt_id
            WHERE answer.response IS NOT NULL AND answer.is_correct IS NOT NULL
            GROUP BY answer.question_key
            HAVING COUNT(*)>=?
            """
                .formatted(LATEST_SUBMISSIONS),
            publicationId,
            MINIMUM_CLASS_SAMPLE);
    var result = new LinkedHashMap<String, Map<String, Object>>();
    for (var row : rows) {
      result.put(
          row.get("question_key").toString(),
          fields("answered", row.get("answered"), "correct", row.get("correct")));
    }
    return result;
  }
}
