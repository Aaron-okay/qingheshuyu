package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public final class PythonCompletion {
  static final String TYPE = "python";
  private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(\\d+)}}");

  private PythonCompletion() {}

  public record Config(String template, String grading, List<Blank> blanks) {
    boolean manual() {
      return "manual".equals(grading);
    }

    Config visible(boolean showAnswers) {
      if (showAnswers) return this;
      return new Config(template, grading,
          blanks.stream().map(blank -> new Blank(blank.number(), blank.points(), null)).toList());
    }
  }

  public record Blank(int number, int points, @JsonInclude(JsonInclude.Include.NON_NULL) List<String> accepted) {}

  static Config validate(Config config, int points) {
    if (config == null || config.template() == null || config.template().isBlank()
        || config.template().length() > 12000)
      throw new BusinessException("代码模板不能为空，且不能超过 12000 字符");
    if (!"auto".equals(config.grading()) && !"manual".equals(config.grading()))
      throw new BusinessException("判分方式必须为自动或人工");
    String template = normalizeNewlines(config.template());
    int count = blankCount(template);
    if (config.blanks() == null || config.blanks().size() != count)
      throw new BusinessException("空格设置必须与代码模板中的编号一致");
    List<Blank> blanks = new ArrayList<>();
    int total = 0;
    for (Blank blank : config.blanks()) {
      if (blank == null || blank.number() != blanks.size() + 1)
        throw new BusinessException("空格设置必须按编号顺序填写");
      var accepted = new ArrayList<String>();
      if (blank.accepted() != null) {
        if (blank.accepted().size() > 20) throw new BusinessException("每空最多设置 20 个标准答案");
        for (String answer : blank.accepted()) {
          if (answer == null || answer.isBlank() || answer.length() > 4000
              || (!config.manual() && (answer.indexOf('\n') >= 0 || answer.indexOf('\r') >= 0)))
            throw new BusinessException("标准答案不能为空或超过 4000 字符，自动判分答案必须是单行");
          accepted.add(config.manual() ? normalizeNewlines(answer) : normalize(answer));
        }
      }
      if (!config.manual() && (blank.points() < 1 || blank.points() > points || accepted.isEmpty()))
        throw new BusinessException("自动判分每空必须设置大于 0 的分值和至少一个标准答案");
      total += config.manual() ? 0 : blank.points();
      blanks.add(new Blank(blank.number(), config.manual() ? 0 : blank.points(), List.copyOf(accepted)));
    }
    if (!config.manual() && total != points) throw new BusinessException("每空分值之和必须等于题目分值");
    return new Config(template, config.grading(), List.copyOf(blanks));
  }

  static int blankCount(String template) {
    var placeholders = PLACEHOLDER.matcher(template);
    int count = 0;
    while (placeholders.find()) {
      if (++count > 12 || !Integer.toString(count).equals(placeholders.group(1)))
        throw new BusinessException("代码模板须按顺序填写 {{1}}、{{2}} 等，每个编号仅出现一次，最多 12 空");
    }
    if (count == 0) throw new BusinessException("代码模板至少需要一个补全空格，例如 {{1}}");
    return count;
  }

  static boolean hasAnswer(JsonNode response) {
    if (response == null || response.isNull()) return false;
    for (JsonNode value : response) if (!value.asText("").isBlank()) return true;
    return false;
  }

  static void validateResponse(Config config, JsonNode response) {
    if (!response.isArray() || response.size() != config.blanks().size())
      throw new BusinessException("作答空格与题目不匹配");
    for (JsonNode value : response) {
      if (!value.isTextual() || value.textValue().length() > 4000
          || (!config.manual() && (value.textValue().contains("\n") || value.textValue().contains("\r"))))
        throw new BusinessException("每空最多填写 4000 字符，自动判分仅支持单行");
    }
  }

  static Integer grade(Config config, JsonNode response) {
    if (!hasAnswer(response)) return 0;
    if (config.manual()) return null;
    int score = 0;
    for (Blank blank : config.blanks())
      if (blank.accepted().contains(normalize(response.get(blank.number() - 1).textValue())))
        score += blank.points();
    return score;
  }

  private static String normalize(String answer) {
    return normalizeNewlines(answer).strip();
  }

  private static String normalizeNewlines(String value) {
    return value.replace("\r\n", "\n").replace('\r', '\n');
  }
}
