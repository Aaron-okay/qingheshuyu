package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
public class AnswerPaper {
  public static final String VERSION = "information-technology-preview-v1";

  public record Option(String id, String text, String image) {
    public Option(String id, String text) {
      this(id, text, null);
    }
  }

  public record Question(
      String id,
      String type,
      String prompt,
      List<Option> options,
      JsonNode correct,
      String explanation,
      String image,
      Integer score,
      boolean fixedOptionOrder,
      String chapter,
      String knowledge,
      @JsonInclude(JsonInclude.Include.NON_NULL) PythonCompletion.Config python,
      @JsonInclude(JsonInclude.Include.NON_NULL) DiagramPlacement.Config diagram) {
    public Question(
        String id, String type, String prompt, List<Option> options, JsonNode correct,
        String explanation, String image, Integer score, boolean fixedOptionOrder,
        String chapter, String knowledge, PythonCompletion.Config python) {
      this(id, type, prompt, options, correct, explanation, image, score, fixedOptionOrder, chapter, knowledge, python, null);
    }
    public Question(
        String id, String type, String prompt, List<Option> options, JsonNode correct,
        String explanation, String image, Integer score, boolean fixedOptionOrder,
        String chapter, String knowledge) {
      this(id, type, prompt, options, correct, explanation, image, score, fixedOptionOrder, chapter, knowledge, null);
    }
    public Question(
        String id,
        String type,
        String prompt,
        List<Option> options,
        JsonNode correct,
        String explanation,
        String image,
        Integer score,
        boolean fixedOptionOrder) {
      this(id, type, prompt, options, correct, explanation, image, score, fixedOptionOrder, null, null);
    }
    public Question(
        String id,
        String type,
        String prompt,
        List<Option> options,
        JsonNode correct,
        String explanation,
        String image,
        Integer score) {
      this(id, type, prompt, options, correct, explanation, image, score, false);
    }

    public Question(
        String id,
        String type,
        String prompt,
        List<Option> options,
        JsonNode correct,
        String explanation) {
      this(id, type, prompt, options, correct, explanation, null, 10);
    }

    public int points() {
      return score == null ? 10 : score;
    }
  }

  private final ObjectMapper mapper;
  private final List<Question> questions;

  public AnswerPaper(ObjectMapper mapper) throws IOException {
    this.mapper = mapper;
    try (var stream = new ClassPathResource("answer_preview_questions.json").getInputStream()) {
      questions = mapper.readValue(stream, new TypeReference<List<Question>>() {});
    }
  }

  public List<Question> questions() {
    return questions;
  }

  public List<Question> fromSnapshot(Object snapshot) {
    try {
      return mapper.readValue(snapshot.toString(), new TypeReference<List<Question>>() {});
    } catch (IOException exception) {
      throw new IllegalStateException("答卷题目快照损坏", exception);
    }
  }

  List<Question> shuffleForAttempt(Object snapshot, Random random) {
    return shuffled(fromSnapshot(snapshot), random);
  }

  List<Question> shuffled(List<Question> source, Random random) {
    var questionsToShuffle = new ArrayList<>(source);
    Collections.shuffle(questionsToShuffle, random);
    return questionsToShuffle.stream().map(question -> shuffleOptions(question, random)).toList();
  }

  private Question shuffleOptions(Question question, Random random) {
    if (PythonCompletion.TYPE.equals(question.type())) return question;
    if (question.type().equals("judgment")) {
      var ordered = new ArrayList<>(question.options());
      ordered.sort(java.util.Comparator.comparing(option -> !option.id().equals("true")));
      return withOptions(question, ordered);
    }
    if (question.fixedOptionOrder() && !question.type().equals("ordering")) return question;
    var shuffledOptions = new ArrayList<>(question.options());
    // The starting arrangement of a sorting question must not disclose its solution.
    do {
      Collections.shuffle(shuffledOptions, random);
    } while (question.type().equals("ordering")
        && question
            .correct()
            .equals(mapper.valueToTree(shuffledOptions.stream().map(Option::id).toList())));
    return withOptions(question, shuffledOptions);
  }

  private static Question withOptions(Question question, List<Option> options) {
    return new Question(
        question.id(),
        question.type(),
        question.prompt(),
        List.copyOf(options),
        question.correct(),
        question.explanation(),
        question.image(),
        question.score(),
        question.fixedOptionOrder(),
        question.chapter(),
        question.knowledge(),
        question.python(),
        question.diagram());
  }

  public static void validateResponse(Question question, JsonNode response) {
    if (response == null || response.isNull()) return;
    if (PythonCompletion.TYPE.equals(question.type())) {
      PythonCompletion.validateResponse(question.python(), response);
      return;
    }
    if (DiagramPlacement.TYPE.equals(question.type())) {
      DiagramPlacement.validateResponse(question, response);
      return;
    }
    Set<String> validOptions = new HashSet<>(question.options().stream().map(Option::id).toList());
    if (!question.type().equals("ordering")) {
      if (!response.isTextual() || !validOptions.contains(response.textValue()))
        throw new BusinessException("作答选项无效");
      return;
    }
    if (!response.isArray() || response.size() != validOptions.size())
      throw new BusinessException("排序必须包含全部步骤");
    Set<String> selected = new HashSet<>();
    for (JsonNode option : response) {
      if (!option.isTextual()
          || !validOptions.contains(option.textValue())
          || !selected.add(option.textValue())) throw new BusinessException("排序步骤重复或无效");
    }
  }

  public static boolean isCorrect(Question question, JsonNode response) {
    Integer grade = grade(question, response);
    return grade != null && grade == question.points();
  }

  public static Integer grade(Question question, JsonNode response) {
    validateResponse(question, response);
    if (PythonCompletion.TYPE.equals(question.type())) return PythonCompletion.grade(question.python(), response);
    if (DiagramPlacement.TYPE.equals(question.type())) return DiagramPlacement.grade(question, response);
    return response != null && !response.isNull() && response.equals(question.correct()) ? question.points() : 0;
  }

  public JsonNode parseResponse(Object value) {
    if (value == null) return null;
    try {
      return mapper.readTree(value.toString());
    } catch (IOException exception) {
      throw new IllegalStateException("作答数据损坏", exception);
    }
  }
}
