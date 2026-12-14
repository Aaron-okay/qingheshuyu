package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import java.util.*;

final class SmartPaperQuota {
  record Rule(String chapter, String type, int count, int points, Integer difficulty) {
    String label() {
      return (chapter.isEmpty() ? "不限题库" : "题库「" + chapter + "」")
          + " · " + SmartQuestionPlan.TYPES.get(type)
          + (difficulty == null ? "" : " · 难度 " + difficulty);
    }
  }
  record Candidate(String id, String chapter, String type, Integer difficulty, int points, String knowledge) {
    Candidate(String id,String chapter,String type,Integer difficulty,int points) {
      this(id,chapter,type,difficulty,points,"");
    }
  }
  record Plan(int count, int points, List<Rule> rules) {}

  private SmartPaperQuota() {}

  static Plan read(Object input) {
    if (!(input instanceof Map<?, ?> fields) || !(fields.get("rules") instanceof List<?> rows)
        || rows.isEmpty() || rows.size() > 30)
      throw new BusinessException("请设置 1～30 条抽题配额");
    int targetCount = whole(fields.get("count"), "试卷总题量", 1, 200);
    int targetPoints = whole(fields.get("points"), "试卷满分", 1, 20_000);
    var distinct = new HashSet<List<String>>();
    var rules = new ArrayList<Rule>();
    for (var item : rows) {
      if (!(item instanceof Map<?, ?> row)) throw new BusinessException("抽题配额格式无效");
      String chapter = Objects.toString(row.get("chapter"), "").trim();
      if (chapter.length() > 100) throw new BusinessException("题库名称过长");
      String type = SmartQuestionPlan.type(row.get("type"));
      if (!distinct.add(List.of(chapter, type)))
        throw new BusinessException("同一题库的同一种题型只能设置一条规则");
      rules.add(new Rule(chapter, type, whole(row.get("count"), "每条题量", 1, 200),
          whole(row.get("points"), "每题分值", 1, 100), SmartQuestionPlan.difficulty(row.get("difficulty"))));
    }
    int computedCount = rules.stream().mapToInt(Rule::count).sum();
    int computedPoints = rules.stream().mapToInt(rule -> rule.count() * rule.points()).sum();
    if (computedCount != targetCount || computedPoints != targetPoints)
      throw new BusinessException("抽题规则合计 " + computedCount + " 题 / " + computedPoints
          + " 分，要求 " + targetCount + " 题 / " + targetPoints + " 分，请核对后再组卷");
    return new Plan(targetCount, targetPoints, List.copyOf(rules));
  }

  static Map<String, Integer> assign(Plan plan, List<Candidate> pool, Random random, boolean verify) {
    var allocation = new HashMap<Rule, List<Candidate>>();
    var usedIds = new HashSet<String>();
    // Allocate exact banks first so an unrestricted row cannot take their required quota.
    var priority = plan.rules().stream().sorted(Comparator.comparing(rule -> rule.chapter().isEmpty())).toList();
    for (Rule rule : priority) {
      var eligible = new ArrayList<>(pool.stream().filter(candidate ->
          !usedIds.contains(candidate.id()) && rule.type().equals(candidate.type())
              && (rule.chapter().isEmpty() || rule.chapter().equals(candidate.chapter()))
              && (rule.difficulty() == null || rule.difficulty().equals(candidate.difficulty()))
              && (!verify || rule.points() == candidate.points())).toList());
      if (eligible.size() < rule.count()) {
        if (verify) throw new BusinessException("试卷题量、题源或单题分值与抽题规则不一致，请重新组卷");
        throw new BusinessException(rule.label() + " 去重后可抽 " + eligible.size() + " 题，还差 "
            + (rule.count() - eligible.size()) + " 题");
      }
      if (!verify) Collections.shuffle(eligible, random);
      if (!rule.chapter().isEmpty()) {
        var wildcard = plan.rules().stream()
            .filter(other -> other.chapter().isEmpty() && other.type().equals(rule.type()))
            .findFirst().orElse(null);
        if (wildcard != null && wildcard.difficulty() != null)
          eligible.sort(Comparator.comparing(candidate -> wildcard.difficulty().equals(candidate.difficulty())));
      }
      var picked = List.copyOf(eligible.subList(0, rule.count()));
      picked.forEach(candidate -> usedIds.add(candidate.id()));
      allocation.put(rule, picked);
    }
    var result = new LinkedHashMap<String, Integer>();
    for (Rule rule : plan.rules()) for (var candidate : allocation.get(rule)) result.put(candidate.id(), rule.points());
    return result;
  }

  static void verify(Plan plan, List<Candidate> actual) {
    if (actual.size() != plan.count() || actual.stream().mapToInt(Candidate::points).sum() != plan.points())
      throw new BusinessException("试卷实际题量或满分与组卷目标不一致，请核对题量和分值");
    assign(plan, actual, null, true);
  }

  private static int whole(Object value, String label, int min, int max) {
    try {
      int number = Integer.parseInt(Objects.toString(value, ""));
      if (number >= min && number <= max) return number;
    } catch (NumberFormatException ignored) {}
    throw new BusinessException(label + "须为 " + min + "～" + max + " 的整数");
  }
}
