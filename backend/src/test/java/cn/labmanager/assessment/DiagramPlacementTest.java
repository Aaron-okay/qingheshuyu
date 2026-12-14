package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;

import cn.labmanager.common.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DiagramPlacementTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final List<AnswerPaper.Option> WORDS = List.of(
      new AnswerPaper.Option("upload", "上传"),
      new AnswerPaper.Option("send", "下发"),
      new AnswerPaper.Option("collect", "采集"));
  private static final List<DiagramPlacement.Slot> SLOTS = List.of(
      new DiagramPlacement.Slot("first", 2100, 1000, 1000, 700, 5),
      new DiagramPlacement.Slot("second", 3000, 3400, 1000, 700, 5),
      new DiagramPlacement.Slot("third", 2100, 6600, 1000, 700, 5));

  private static JsonNode answers(String... values) {
    return MAPPER.valueToTree(values);
  }

  private static AnswerPaper.Question question(List<DiagramPlacement.Slot> slots, JsonNode correct) {
    return new AnswerPaper.Question(
        "example", DiagramPlacement.TYPE, "请补全物联网流程图", WORDS, correct, "",
        "/api/assessment-media/" + "a".repeat(32), 15, false, "物联网", "远程控制", null,
        new DiagramPlacement.Config(slots));
  }

  @Test
  void gradesEachSlotAndRecognizesEmptyResponses() {
    var correct = answers("collect", "upload", "send");
    var question = question(SLOTS, correct);
    DiagramPlacement.validateQuestion(question, Set.of("upload", "send", "collect"));
    assertEquals(15, AnswerPaper.grade(question, correct));
    assertEquals(10, AnswerPaper.grade(question, answers("collect", "", "send")));
    assertEquals(5, AnswerPaper.grade(question, answers("upload", "", "send")));
    assertEquals(0, AnswerPaper.grade(question, answers("send", "collect", "upload")));
    assertEquals(0, AnswerPaper.grade(question, null));
    assertFalse(DiagramPlacement.hasAnswer(answers("", "", "")));
    assertTrue(DiagramPlacement.hasAnswer(answers("", "upload", "")));
    assertThrows(BusinessException.class, () -> AnswerPaper.grade(question, answers("upload", "upload", "")));
    assertThrows(BusinessException.class, () -> AnswerPaper.grade(question, answers("unknown", "", "")));
    assertThrows(BusinessException.class, () -> AnswerPaper.grade(question, answers("upload")));
  }

  @Test
  void rejectsOverlapsOutOfBoundsAndIncompleteAnswerKey() {
    var correct = answers("collect", "upload", "send");
    var words = Set.of("upload", "send", "collect");
    assertThrows(BusinessException.class, () -> DiagramPlacement.validateQuestion(
        question(List.of(SLOTS.get(0), new DiagramPlacement.Slot("overlap", 2200, 1100, 1000, 900, 5), SLOTS.get(2)), correct),
        words));
    assertThrows(BusinessException.class, () -> DiagramPlacement.validateQuestion(
        question(List.of(SLOTS.get(0), SLOTS.get(1), new DiagramPlacement.Slot("out", 9300, 3000, 1000, 900, 5)), correct),
        words));
    assertThrows(BusinessException.class, () -> DiagramPlacement.validateQuestion(
        question(SLOTS, answers("collect", "", "send")), words));
    assertThrows(BusinessException.class, () -> DiagramPlacement.validateQuestion(
        question(List.of(SLOTS.get(0), SLOTS.get(1), new DiagramPlacement.Slot("wrong-total", 2000, 6600, 1000, 700, 4)), correct),
        words));
  }

  @Test
  void preservesSlotOrderAndKeysThroughShufflingAndSnapshots() throws Exception {
    var paper = new AnswerPaper(MAPPER);
    var correct = answers("collect", "upload", "send");
    var question = question(SLOTS, correct);
    var shuffled = paper.shuffleForAttempt(MAPPER.writeValueAsString(List.of(question)), new Random(0)).get(0);
    assertEquals(SLOTS, shuffled.diagram().slots());
    assertNotEquals(WORDS, shuffled.options());
    assertEquals(15, AnswerPaper.grade(shuffled, correct));
    assertFalse(MAPPER.valueToTree(shuffled.diagram()).toString().contains("collect"));
  }
}
