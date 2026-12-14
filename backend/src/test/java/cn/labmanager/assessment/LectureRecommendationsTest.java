package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class LectureRecommendationsTest {
  @Test
  void wrongRateUsesAnsweredWhileBlankRateUsesGradedAndDoesNotBecomeWrong() {
    var decision = LectureRecommendations.evaluate(report(32, 34,
        count(22, 8, 2, 22, 6, 2), count(24, 0, 8, 24, 0, 0),
        count(25, 7, 0, 25, 4, 3), count(9, 4, 19, 9, 4, 0),
        count(18, 6, 8, 18, 3, 3)));
    assertEquals(32, decision.graded());
    assertEquals(34, decision.submitted());
    assertEquals(List.of(1, 5), decision.recommendations().stream().map(LectureRecommendations.Signal::number).toList());
    var first = decision.recommendations().get(0);
    assertEquals(30, first.answered());
    assertEquals(26.7, first.wrongPercent());
    assertEquals(6.3, first.unansweredPercent());
    assertEquals(new LectureRecommendations.Distractor("选项乙", 6), first.commonWrong());
    assertNull(decision.recommendations().get(1).commonWrong());
    assertEquals(List.of(4, 2, 5), decision.unansweredAlerts().stream().map(LectureRecommendations.Signal::number).toList());
  }

  @Test
  void smallSamplesKeepEvidenceButDoNotRecommend() {
    var decision = LectureRecommendations.evaluate(report(14, 19, count(0, 5, 9, 0, 5, 0)));
    assertTrue(decision.smallSample());
    assertTrue(decision.recommendations().isEmpty());
    assertTrue(decision.unansweredAlerts().isEmpty());
    assertEquals(1, decision.sample().size());
    assertEquals(5, decision.sample().get(0).wrong());
    var noGraded = LectureRecommendations.evaluate(report(0, 9, count(0, 0, 0, 0, 0, 0)));
    assertTrue(noGraded.sample().isEmpty());
  }

  @Test
  void ordersByPeopleAffectedThenWrongRateAndLimitsToThree() {
    var signals = LectureRecommendations.evaluate(report(24, 24,
        count(16, 8, 0, 16, 8, 0), count(7, 8, 9, 7, 8, 0),
        count(14, 10, 0, 14, 10, 0), count(14, 10, 0, 14, 10, 0),
        count(0, 0, 24, 0, 0, 0)));
    assertEquals(List.of(3, 4, 2), signals.recommendations().stream().map(LectureRecommendations.Signal::number).toList());
    assertEquals(0.0, signals.unansweredAlerts().get(0).wrongPercent());
  }

  private static AssessmentAnalysisService.QuestionCount count(int correct, int wrong, int unanswered, Integer... options) {
    return new AssessmentAnalysisService.QuestionCount(correct, wrong, unanswered, List.of(options));
  }

  private static AssessmentAnalysisService.Report report(int graded, int submitted, AssessmentAnalysisService.QuestionCount... counts) {
    var options = List.of(new AnswerPaper.Option("a", "选项甲"), new AnswerPaper.Option("b", "选项乙"),
        new AnswerPaper.Option("c", "选项丙"));
    var questions = IntStream.rangeClosed(1, counts.length).mapToObj(number ->
        new AssessmentAnalysisService.Question("q" + number, "single", "题目" + number,
            null, 3, options, "a", "文件管理", "文件扩展名")).toList();
    var marked = new AssessmentAnalysisService.Student("1", "测试", "001", "submitted",
        "1", 3, 0, 1, 0, 0);
    var pending = new AssessmentAnalysisService.Student("2", "测试", "002", "grading_pending",
        "2", null, null, 0, 0, 0);
    var students = new java.util.ArrayList<>(Collections.nCopies(graded, marked));
    students.addAll(Collections.nCopies(submitted - graded, pending));
    return new AssessmentAnalysisService.Report("练习", "测试班", "first", 3 * counts.length,
        submitted, 0, 0, 0, 3.0, null, questions, List.of(counts), List.of(), students, null);
  }
}
