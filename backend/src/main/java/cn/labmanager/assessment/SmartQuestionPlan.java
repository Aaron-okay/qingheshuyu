package cn.labmanager.assessment;

import static cn.labmanager.common.Values.integer;

import cn.labmanager.common.BusinessException;
import java.util.*;

final class SmartQuestionPlan {
  static final Map<String, String> TYPES =
      Map.of("single", "单选题", "judgment", "判断题", "ordering", "排序题");

  record Rule(String type, int count, int points, Integer difficulty) {}

  record Candidate<T>(T value, String type, Integer difficulty) {}

  record Availability(String type, Integer difficulty, long count) {}

  static List<Availability> availability(List<? extends Candidate<?>> pool) {
    var counts = new LinkedHashMap<Availability, Long>();
    for (var candidate : pool) {
      if (candidate.type() == null || !TYPES.containsKey(candidate.type())) continue;
      var key = new Availability(candidate.type(), candidate.difficulty(), 0);
      counts.merge(key, 1L, Long::sum);
    }
    return counts.entrySet().stream()
        .map(entry -> new Availability(entry.getKey().type(), entry.getKey().difficulty(), entry.getValue()))
        .toList();
  }

  private SmartQuestionPlan() {}

  static String type(Object value) {
    String type = Objects.toString(value, "");
    if (!TYPES.containsKey(type)) throw new BusinessException("请选择单选、判断或排序题");
    return type;
  }

  static Integer difficulty(Object value) {
    return value == null || "".equals(value) ? null : AssessmentBankService.difficulty(value, 3);
  }

  static List<Rule> rules(Map<String, Object> request) {
    if (!(request.get("rules") instanceof List<?> rows) || rows.isEmpty() || rows.size() > TYPES.size())
      throw new BusinessException("至少设置一种题型");
    var types = new HashSet<String>();
    var rules = new ArrayList<Rule>();
    for (var row : rows) {
      if (!(row instanceof Map<?, ?> fields)) throw new BusinessException("组卷规则无效");
      String type = type(fields.get("type"));
      if (!types.add(type)) throw new BusinessException("同一种题型不能重复配置");
      rules.add(new Rule(
          type,
          integer(Map.of("count", Objects.toString(fields.get("count"), "")), "count", 1, 200),
          integer(Map.of("points", Objects.toString(fields.get("points"), "")), "points", 1, 100),
          difficulty(fields.get("difficulty"))));
    }
    if (rules.stream().mapToInt(Rule::count).sum() > 200)
      throw new BusinessException("一张试卷最多 200 道题");
    return rules;
  }

  static <T> List<T> pick(
      List<Candidate<T>> pool, Set<String> types, Integer difficulty, int count, Random random) {
    var eligible = new ArrayList<>(
        pool.stream()
            .filter(candidate -> types.contains(candidate.type()))
            .filter(candidate -> difficulty == null || difficulty.equals(candidate.difficulty()))
            .map(Candidate::value).toList());
    if (eligible.size() < count) {
      String label = types.size() == 1 ? TYPES.get(types.iterator().next()) : "所选题型";
      String level = difficulty == null ? "" : "（难度 " + difficulty + "）";
      throw new BusinessException(label + level + "只有 " + eligible.size()
          + " 道符合条件，需要 " + count + " 道。请减少题量或放宽筛选条件。");
    }
    Collections.shuffle(eligible, random);
    return List.copyOf(eligible.subList(0, count));
  }
}
