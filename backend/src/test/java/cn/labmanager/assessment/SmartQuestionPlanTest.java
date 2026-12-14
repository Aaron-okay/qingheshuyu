package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;

import cn.labmanager.common.BusinessException;
import java.util.*;
import org.junit.jupiter.api.Test;

class SmartQuestionPlanTest {
  @Test
  void practiceUsesTheSameTopicNamesAsGrowth() {
    var q = org.mockito.Mockito.mock(AnswerPaper.Question.class);
    org.mockito.Mockito.when(q.chapter()).thenReturn(" 文件管理 ");
    org.mockito.Mockito.when(q.knowledge()).thenReturn(" 目录结构 ", " ", null);
    assertEquals("目录结构", SmartPracticeController.topic(q));
    assertEquals("文件管理", SmartPracticeController.topic(q));
    assertEquals("文件管理", SmartPracticeController.topic(q));
  }

  @Test
  void honorsCountPointsDifficultyAndTypesWithoutRepeatingQuestions() {
    var rules = SmartQuestionPlan.rules(Map.of("rules", List.of(
        Map.of("type", "single", "count", 2, "points", 5, "difficulty", 4),
        Map.of("type", "judgment", "count", 1, "points", 3))));
    assertEquals(13, rules.stream().mapToInt(rule -> rule.count() * rule.points()).sum());
    var pool = List.of(
        new SmartQuestionPlan.Candidate<>("first", "single", 4),
        new SmartQuestionPlan.Candidate<>("second", "single", 4),
        new SmartQuestionPlan.Candidate<>("easy", "single", 1),
        new SmartQuestionPlan.Candidate<>("true-false", "judgment", 4));
    assertEquals(Set.of("first", "second"),
        new HashSet<>(SmartQuestionPlan.pick(pool, Set.of("single"), 4, 2, new Random(7))));
    assertEquals(Set.of(
        new SmartQuestionPlan.Availability("single", 4, 2),
        new SmartQuestionPlan.Availability("single", 1, 1),
        new SmartQuestionPlan.Availability("judgment", 4, 1)),
        new HashSet<>(SmartQuestionPlan.availability(pool)));
    var shortage = assertThrows(BusinessException.class,
        () -> SmartQuestionPlan.pick(pool, Set.of("single"), 4, 3, new Random(7)));
    assertTrue(shortage.getMessage().contains("只有 2 道"));
  }

  @Test
  void rejectsDuplicateTypesAndOversizedPapers() {
    var rule = Map.of("type", "single", "count", 101, "points", 2);
    assertThrows(BusinessException.class, () -> SmartQuestionPlan.rules(Map.of("rules", List.of(rule, rule))));
    assertThrows(BusinessException.class, () -> SmartQuestionPlan.rules(Map.of("rules", List.of(
        rule, Map.of("type", "judgment", "count", 100, "points", 2)))));
  }
}
