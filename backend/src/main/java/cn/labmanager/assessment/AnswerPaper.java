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

  // Only new student practice attempts use history; exams and saved snapshots stay untouched.
  List<Question> practiceDraw(
      List<Question> source, java.util.Map<String, Question> recent, Random random) {
    var result = new ArrayList<Question>();
    var counts = new java.util.HashMap<Integer, int[]>();
    int last = -1, run = 0;
    for (var q : shuffled(source, random)) {
      var old = recent.get(q.id());
      if (old != null && !q.type().equals(old.type())) old = null;
      var options = new ArrayList<>(q.options());
      int size = options.size();
      if ("ordering".equals(q.type())
          && size >= 3
          && old != null
          && options.equals(old.options())) {
        // Two distinct swaps: at most one can be the solution.
        Collections.swap(options, 0, 1);
        if (q.correct().equals(mapper.valueToTree(options.stream().map(Option::id).toList()))) {
          Collections.swap(options, 0, 1);
          Collections.swap(options, 0, 2);
        }
        q = withOptions(q, options);
      }
      int pos = answerIndex(q);
      if (pos >= 0) {
        int[] used = counts.computeIfAbsent(size, n -> new int[n]);
        if (!q.fixedOptionOrder() && size > 1) {
          int avoid = old == null ? -1 : answerIndex(old);
          int best = Integer.MAX_VALUE, target = pos, ties = 0;
          for (int i = 0; i < size; i++) {
            if (i == avoid) continue;
            int cost = used[i] + (i == last ? (run >= 2 ? source.size() + 1 : 1) : 0);
            if (cost < best) {
              best = cost;
              ties = 0;
            }
            if (cost == best && random.nextInt(++ties) == 0) target = i;
          }
          Collections.swap(options, pos, target);
          q = withOptions(q, options);
          pos = target;
        }
        used[pos]++;
        run = pos == last ? run + 1 : 1;
        last = pos;
      }
      result.add(q);
    }
    return result;
  }

  private static int answerIndex(Question q) {
    if ("single".equals(q.type())) {
      for (int i = 0; i < q.options().size(); i++) {
        if (q.options().get(i).id().equals(q.correct().asText())) return i;
      }
    }
    return -1;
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
