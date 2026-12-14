package cn.labmanager.assessment;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

final class LectureRecommendations {
  static final int MIN_GRADED = 15;
  static final int MIN_AFFECTED = 5;
  static final int MIN_PERCENT = 25;
  private static final int MAX_PER_GROUP = 3;

  record Distractor(String label, int count) {}

  record Signal(
      String questionId, int number, String topic, String prompt, int correct, int wrong,
      int unanswered, int answered, double wrongPercent, double unansweredPercent,
      Distractor commonWrong) {}

  record Decision(
      int graded, int submitted, boolean smallSample,
      List<Signal> recommendations, List<Signal> unansweredAlerts, List<Signal> sample) {}

  static Decision evaluate(AssessmentAnalysisService.Report report) {
    int graded = (int) report.students().stream().filter(student -> student.score() != null).count();
    List<Signal> signals = new ArrayList<>();
    for (int index = 0; index < report.questions().size(); index++) {
      var question = report.questions().get(index);
      var count = report.questionCounts().get(index);
      int answered = count.correct() + count.wrong();
      String topic = firstText(question.knowledge(), question.chapter(), "未标注知识点");
      signals.add(new Signal(
          question.id(), index + 1, topic, question.prompt(), count.correct(), count.wrong(),
          count.unanswered(), answered, percent(count.wrong(), answered),
          percent(count.unanswered(), graded), commonWrong(question, count)));
    }
    var byWrong = Comparator.comparingInt(Signal::wrong).reversed()
        .thenComparing(Comparator.comparingDouble(Signal::wrongPercent).reversed())
        .thenComparingInt(Signal::number);
    var byUnanswered = Comparator.comparingInt(Signal::unanswered).reversed()
        .thenComparingInt(Signal::number);
    boolean smallSample = graded < MIN_GRADED;
    return new Decision(graded, report.submitted(), smallSample,
        smallSample ? List.of() : signals.stream()
            .filter(signal -> qualifies(signal.wrong(), signal.answered()))
            .sorted(byWrong).limit(MAX_PER_GROUP).toList(),
        smallSample ? List.of() : signals.stream()
            .filter(signal -> qualifies(signal.unanswered(), graded))
            .sorted(byUnanswered).limit(MAX_PER_GROUP).toList(),
        smallSample && graded > 0 ? signals.stream()
            .filter(signal -> signal.wrong() > 0 || signal.unanswered() > 0)
            .sorted(byWrong.thenComparing(byUnanswered)).limit(MAX_PER_GROUP).toList()
            : List.of());
  }

  private static boolean qualifies(int affected, int denominator) {
    return affected >= MIN_AFFECTED && denominator > 0
        && (long) affected * 100 >= (long) MIN_PERCENT * denominator;
  }

  private static double percent(int count, int denominator) {
    return denominator == 0 ? 0 : Math.round(count * 1000.0 / denominator) / 10.0;
  }

  private static Distractor commonWrong(
      AssessmentAnalysisService.Question question, AssessmentAnalysisService.QuestionCount count) {
    if (!List.of("single", "judgment").contains(question.type()) || question.correctOptionId() == null)
      return null;
    int chosenIndex = -1;
    int chosenCount = 0;
    boolean tied = false;
    for (int index = 0; index < question.options().size() && index < count.optionCounts().size(); index++) {
      if (Objects.equals(question.options().get(index).id(), question.correctOptionId())) continue;
      int selected = count.optionCounts().get(index);
      if (selected > chosenCount) {
        chosenCount = selected;
        chosenIndex = index;
        tied = false;
      } else if (selected == chosenCount) {
        tied = true;
      }
    }
    if (chosenIndex < 0 || tied || chosenCount < 3 || chosenCount * 2 < count.wrong()) return null;
    var option = question.options().get(chosenIndex);
    return new Distractor(firstText(option.text(), "图片选项（见原题）"), chosenCount);
  }

  private static String firstText(String... choices) {
    for (String choice : choices) if (choice != null && !choice.isBlank()) return choice;
    return "";
  }

  private LectureRecommendations() {}
}
