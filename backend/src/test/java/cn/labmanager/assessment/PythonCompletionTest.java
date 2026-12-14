package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;

import cn.labmanager.common.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class PythonCompletionTest {
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void awardsPerBlankAndOnlyIgnoresOuterWhitespace() throws Exception {
    var config = PythonCompletion.validate(new PythonCompletion.Config(
        "for i in range(1, {{1}}):\n    total += {{2}}", "auto", List.of(
            new PythonCompletion.Blank(1, 4, List.of("6")),
            new PythonCompletion.Blank(2, 6, List.of("i", "(i)", "a + b")))), 10);
    var question = question(config);
    assertEquals(10, AnswerPaper.grade(question, mapper.readTree("[\" 6 \",\"(i)\"]")));
    assertEquals(4, AnswerPaper.grade(question, mapper.readTree("[\"6\",\"a+b\"]")));
    assertEquals(6, AnswerPaper.grade(question, mapper.readTree("[\"\",\"a + b\"]")));
    assertEquals(0, AnswerPaper.grade(question, mapper.readTree("[\" \",\"\"]")));
    assertThrows(BusinessException.class, () -> AnswerPaper.grade(question, mapper.readTree("[\"6\"]")));
    assertThrows(BusinessException.class, () -> AnswerPaper.grade(question, mapper.readTree("[6,\"i\"]")));
    assertThrows(BusinessException.class,
        () -> AnswerPaper.grade(question, mapper.readTree("[\"6\",\"i\\ni\"]")));
    var publicConfig = mapper.valueToTree(config.visible(false));
    assertFalse(publicConfig.path("blanks").get(0).has("accepted"));
    assertTrue(mapper.valueToTree(config.visible(true)).path("blanks").get(0).has("accepted"));
  }

  @Test
  void retainsIndentationAndDefersOnlyAnsweredManualQuestions() throws Exception {
    var config = PythonCompletion.validate(new PythonCompletion.Config("if ready:\n{{1}}", "manual",
        List.of(new PythonCompletion.Blank(1, 0, List.of("    print(1)\n    print(2)")))), 10);
    assertEquals("    print(1)\n    print(2)", config.blanks().get(0).accepted().get(0));
    var question = question(config);
    assertNull(AnswerPaper.grade(question, mapper.readTree("[\"    print(1)\\n    print(2)\"]")));
    assertEquals(0, AnswerPaper.grade(question, mapper.readTree("[\" \\n\"]")));
    assertThrows(BusinessException.class, () -> PythonCompletion.blankCount("{{1}} {{1}}"));
    assertThrows(BusinessException.class, () -> PythonCompletion.blankCount("{{2}} {{1}}"));
    assertThrows(BusinessException.class, () -> PythonCompletion.validate(
        new PythonCompletion.Config("{{1}}", "auto", List.of(new PythonCompletion.Blank(1, 4, List.of("6")))), 10));
  }

  private AnswerPaper.Question question(PythonCompletion.Config config) {
    return new AnswerPaper.Question("python", "python", "补全程序", List.of(), null,
        "", null, 10, false, null, null, config);
  }
}
