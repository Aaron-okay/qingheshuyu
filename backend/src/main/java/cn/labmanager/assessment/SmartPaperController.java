package cn.labmanager.assessment;

import static cn.labmanager.common.Values.*;

import cn.labmanager.persistence.Database;
import java.security.SecureRandom;
import java.util.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/assessment")
class SmartPaperController {
  private final Database database;
  private final AssessmentBankService bank;
  private final SecureRandom random = new SecureRandom();

  SmartPaperController(Database database, AssessmentBankService bank) {
    this.database = database;
    this.bank = bank;
  }

  @GetMapping("/smart-paper/availability")
  @Transactional(readOnly = true)
  public List<SmartQuestionPlan.Availability> availability(
      @RequestParam(defaultValue = "") String grade, @RequestParam(defaultValue = "") String chapter,
      @RequestParam(defaultValue = "") String courseId, @RequestParam(defaultValue = "false") boolean shared,
      @RequestParam(defaultValue = "false") boolean mine) {
    return SmartQuestionPlan.availability(pool(Map.of(
        "grade", grade, "chapter", chapter, "courseId", courseId, "shared", shared, "mine", mine))
            .stream().map(row -> new SmartQuestionPlan.Candidate<>(row.id(), row.type(), row.difficulty())).toList());
  }

  record BankAvailability(String chapter, String type, Integer difficulty, long count,String knowledge) {}

  @GetMapping("/smart-paper/banks")
  @Transactional(readOnly = true)
  public List<BankAvailability> banks(@RequestParam(defaultValue = "") String grade,
      @RequestParam(defaultValue = "") String courseId, @RequestParam(defaultValue = "false") boolean shared,
      @RequestParam(defaultValue = "false") boolean mine) {
    var counts = new LinkedHashMap<BankAvailability, Long>();
    for (var row : pool(Map.of("grade", grade, "courseId", courseId, "shared", shared, "mine", mine))) {
      if (row.type() == null || !SmartQuestionPlan.TYPES.containsKey(row.type())) continue;
      counts.merge(new BankAvailability(row.chapter(), row.type(), row.difficulty(), 0,row.knowledge()), 1L, Long::sum);
    }
    return counts.entrySet().stream().map(entry -> new BankAvailability(entry.getKey().chapter(),
        entry.getKey().type(), entry.getKey().difficulty(), entry.getValue(),entry.getKey().knowledge())).toList();
  }

  @PostMapping("/smart-paper")
  @Transactional(readOnly = true)
  public Object draw(@RequestBody Map<String, Object> request) {
    String focus = Objects.toString(optionalText(request,"knowledge",100),"").strip();
    var pool = pool(request).stream().filter(row->focus.isEmpty() || focus.equals(row.knowledge())).toList();
    Map<String, Integer> picked;
    if (request.containsKey("smartPaperQuota")) {
      picked = SmartPaperQuota.assign(SmartPaperQuota.read(request.get("smartPaperQuota")), pool, random, false);
    } else {
      picked = new LinkedHashMap<>();
      var candidates = pool.stream()
          .map(row -> new SmartQuestionPlan.Candidate<>(row.id(), row.type(), row.difficulty())).toList();
      for (var rule : SmartQuestionPlan.rules(request))
        for (var id : SmartQuestionPlan.pick(candidates, Set.of(rule.type()), rule.difficulty(), rule.count(), random))
          picked.put(id, rule.points());
    }

    var details = bank.listSelected(picked.keySet());
    return picked.entrySet().stream().map(entry ->
        fields("question", details.get(entry.getKey()), "points", entry.getValue())).toList();
  }

  private List<SmartPaperQuota.Candidate> pool(Map<String, Object> request) {
    String grade = optionalText(request, "grade", 40);
    String chapter = optionalText(request, "chapter", 100);
    String courseId = optionalText(request, "courseId", 32);
    String scope = "status='active' AND " + bank.viewFilter(
        courseId == null ? "unassigned" : courseId,
        Boolean.TRUE.equals(request.get("shared")), Boolean.TRUE.equals(request.get("mine")))
        + (grade == null || grade.isBlank() ? "" : " AND BINARY TRIM(grade)=BINARY ?")
        + (chapter == null || chapter.isBlank() ? "" : " AND BINARY TRIM(chapter)=BINARY ?");
    var parameters = new ArrayList<Object>();
    for (String value : new String[]{grade, chapter}) if (value != null && !value.isBlank()) parameters.add(value);
    // Fetch only light metadata before selecting; read complete question bodies for the preview only.
    return database.list(
        "SELECT id,chapter,knowledge,difficulty,JSON_UNQUOTE(JSON_EXTRACT(body,'$.type')) type FROM assessment_bank_questions WHERE "
          + scope, parameters.toArray()).stream().map(row ->
        new SmartPaperQuota.Candidate(row.get("id").toString(), Objects.toString(row.get("chapter"), "").trim(),
            (String) row.get("type"), ((Number) row.get("difficulty")).intValue(), 0,Objects.toString(row.get("knowledge"),"").strip())).toList();
  }
}
