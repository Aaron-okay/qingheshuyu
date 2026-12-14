package cn.labmanager.assessment;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
class AssessmentPdfController {
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
      .withZone(ZoneId.of("Asia/Shanghai"));
  private static final Map<String, String> TYPES = Map.of("single", "单选题", "judgment", "判断题",
      "ordering", "排序题", "diagram", "示意图填空", "python", "Python 补全题");
  private final Database database;
  private final AccessControl access;
  private final AnswerPaper paper;
  private final AssessmentPaperService papers;
  private final AnswerWorkspaceService workspace;
  private final AssessmentMediaService media;
  private final AssessmentLeaderboardService leaderboard;
  private final ObjectMapper json;
  private final Semaphore exports = new Semaphore(2);

  AssessmentPdfController(Database database, AccessControl access, AnswerPaper paper,
      AssessmentPaperService papers, AnswerWorkspaceService workspace,
      AssessmentMediaService media, AssessmentLeaderboardService leaderboard, ObjectMapper json) {
    this.database = database;
    this.access = access;
    this.paper = paper;
    this.papers = papers;
    this.workspace = workspace;
    this.media = media;
    this.leaderboard = leaderboard;
    this.json = json;
  }

  @GetMapping(value = "/api/assessment/publications/{id}/paper/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
  public ResponseEntity<byte[]> published(@PathVariable long id,
      @RequestParam(defaultValue = "blank") String edition) throws IOException {
    var row = database.one("""
        SELECT p.title,p.class_id,p.paper_snapshot,c.name class_name
        FROM assessment_publications p JOIN classes c ON c.id=p.class_id WHERE p.id=?
        """, id);
    access.classAccess(id(row.get("class_id")));
    return paperPdf(row.get("title").toString(), row.get("class_name").toString(),
        paper.fromSnapshot(row.get("paper_snapshot")), edition);
  }

  @PostMapping(value = "/api/assessment/publications/paper/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
  public ResponseEntity<byte[]> preview(@RequestBody Map<String, Object> body,
      @RequestParam(defaultValue = "blank") String edition) throws IOException {
    String title = text(body, "title", 120);
    var prepared = papers.documentQuestions(body);
    return paperPdf(title, "", prepared, edition);
  }

  @GetMapping(value = "/api/assessment/records/{id}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
  public ResponseEntity<byte[]> teacherResult(@PathVariable long id, @RequestParam String kind) throws IOException {
    return result(id, true, kind);
  }

  @GetMapping(value = "/api/student-assessment/results/{id}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
  public ResponseEntity<byte[]> studentResult(@PathVariable long id, @RequestParam String kind) throws IOException {
    return result(id, false, kind);
  }

  private ResponseEntity<byte[]> paperPdf(String title, String className,
      List<AnswerPaper.Question> questions, String edition) throws IOException {
    if (!Set.of("blank", "key").contains(edition)) throw new BusinessException("未知的试卷下载方式");
    boolean keys = edition.equals("key");
    String kind = keys ? "参考答案（仅供教师）" : "空白试卷";
    String description = (className.isBlank() ? "" : className + "  ·  ") + "共 " + questions.size()
        + " 题  ·  满分 " + AssessmentPaperService.maximumScore(questions) + " 分";
    return render(title, kind, pdf -> {
      pdf.heading(title, kind);
      pdf.paragraph(description);
      if (!keys) pdf.paragraph("姓名：______________    班级：______________    编号：______________");
      for (int i = 0; i < questions.size(); i++) {
        var question = questions.get(i);
        question(pdf, i, json.valueToTree(question), null, keys, !keys, true);
      }
    });
  }

  private ResponseEntity<byte[]> result(long attemptId, boolean teacher, String kind) throws IOException {
    if (!Set.of("grade", "answer").contains(kind)) throw new BusinessException("未知的答卷下载方式");
    JsonNode snapshot = json.valueToTree(teacher ? workspace.teacherRead(attemptId) : workspace.readSubmitted(attemptId));
    if (snapshot.path("submittedAt").isMissingNode() || snapshot.path("submittedAt").isNull())
      throw new BusinessException("答卷尚未交卷");
    boolean grade = kind.equals("grade");
    if (grade && !snapshot.path("scoreAvailable").asBoolean())
      throw new BusinessException(HttpStatus.FORBIDDEN, "成绩尚未开放或尚未批改完成");
    if (!grade && !teacher && !snapshot.path("reviewAvailable").asBoolean())
      throw new BusinessException(HttpStatus.FORBIDDEN, "教师尚未开放答卷下载");
    var infoRows = database.list("""
        SELECT p.id publication_id,roster.name_snapshot student_name,roster.student_no_snapshot student_no,c.name class_name
        FROM assessment_attempt_links l JOIN assessment_publications p ON p.id=l.publication_id
        JOIN assessment_publication_students roster ON roster.publication_id=p.id AND roster.student_id=l.student_id
        JOIN classes c ON c.id=p.class_id WHERE l.attempt_id=?
        """, attemptId);
    Map<String, Object> info = infoRows.isEmpty() ? Map.of() : infoRows.get(0);
    String name = Objects.toString(info.get("student_name"), snapshot.path("displayName").asText(""));
    String title = snapshot.path("title").asText("答题记录");
    String description = grade ? "个人成绩单" : "已作答卷";
    String rank = grade && !teacher && info.get("publication_id") != null
        ? ownPublishedRank(id(info.get("publication_id"))) : "";
    return render(title, description, pdf -> {
      pdf.heading(title, description);
      pdf.paragraph("姓名：" + name);
      if (!info.isEmpty()) pdf.paragraph("班级：" + info.get("class_name") + "     答题编号：" + info.get("student_no"));
      pdf.paragraph("交卷时间：" + TIME.format(Instant.ofEpochMilli(snapshot.path("submittedAt").asLong())) + "（北京时间）");
      if (snapshot.path("scoreAvailable").asBoolean())
        pdf.paragraph("成绩：" + snapshot.path("totalScore").asText() + " / "
            + snapshot.path("maximumScore").asText() + " 分");
      if (!rank.isEmpty()) pdf.paragraph(rank);
      if (!grade) {
        int index = 0;
        for (var question : snapshot.path("questions")) {
          question(pdf, index++, question, snapshot.path("responses").path(question.path("id").asText()),
              true, false, snapshot.path("scoreAvailable").asBoolean());
        }
      }
    });
  }

  private String ownPublishedRank(long publicationId) {
    try {
      var rows = json.valueToTree(leaderboard.read(publicationId)).path("rows");
      for (var row : rows) {
        if (row.path("mine").asBoolean())
          return "本班榜单（个人最佳成绩）：" + (row.path("shared").asBoolean() ? "并列" : "")
              + "第 " + row.path("position").asText() + " 名 / " + rows.size() + " 人";
      }
    } catch (BusinessException unavailable) {
      if (!Set.of(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND).contains(unavailable.getStatus())) throw unavailable;
    }
    return "";
  }

  private void question(AssessmentPdfLayout pdf, int index, JsonNode question, JsonNode response,
      boolean solution, boolean blank, boolean showScore) throws IOException {
    pdf.space(10);
    String type = question.path("type").asText();
    String title = (index + 1) + ". " + TYPES.getOrDefault(type, "试题")
        + (showScore && question.path("score").isNumber() ? "  「" + question.path("score").asText() + " 分」" : "");
    if (showScore && question.path("earnedScore").isNumber())
      title += "    得分：" + question.path("earnedScore").asText();
    String image = question.path("image").asText("");
    pdf.question(title, question.path("prompt").asText(""), image);
    if (!image.isEmpty()) {
      List<DiagramPlacement.Slot> slots = new ArrayList<>();
      for (JsonNode slot : question.path("diagram").path("slots"))
        slots.add(json.convertValue(slot, DiagramPlacement.Slot.class));
      pdf.image(image, 190, slots);
    }
    Map<String, String> labels = new LinkedHashMap<>();
    int optionIndex = 0;
    for (var option : question.path("options")) {
      String prefix = optionIndex < 26 ? Character.toString('A' + optionIndex) : Integer.toString(optionIndex + 1);
      optionIndex++;
      String text = option.path("text").asText("");
      labels.put(option.path("id").asText(), prefix);
      pdf.option(prefix + ". " + text, option.path("image").asText(""));
    }
    String template = question.path("python").path("template").asText("");
    if (!template.isEmpty()) pdf.option(template, "");
    if (blank) pdf.paragraph("作答：________________________________________________");
    if (response != null) pdf.paragraph("作答记录：" + answerText(type, response, labels));
    if (solution && !"python".equals(type) && question.hasNonNull("correct"))
      pdf.paragraph("参考答案：" + answerText(type, question.path("correct"), labels));
    else if (solution && "python".equals(type)) {
      List<String> accepted = new ArrayList<>();
      for (var part : question.path("python").path("blanks")) {
        var choices = part.path("accepted");
        if (!choices.isArray() || choices.isEmpty()) continue;
        List<String> answers = new ArrayList<>();
        choices.forEach(value -> answers.add(value.asText()));
        accepted.add("第 " + part.path("number").asText() + " 空：" + String.join(" / ", answers));
      }
      if (!accepted.isEmpty()) pdf.paragraph("参考答案：" + String.join("；", accepted));
    }
    if (solution && !question.path("explanation").asText("").isBlank())
      pdf.paragraph("解析：" + question.path("explanation").asText());
  }

  private static String answerText(String type, JsonNode answer, Map<String, String> labels) {
    if (answer.isNull() || answer.isMissingNode() || answer.isTextual() && answer.asText().isBlank()) return "未填写";
    if (!answer.isArray()) return labels.getOrDefault(answer.asText(), answer.asText());
    var parts = new ArrayList<String>();
    int index = 0;
    for (var item : answer) {
      String value = item.asText();
      String text = value.isBlank() ? "留空" : labels.getOrDefault(value, value);
      parts.add(("diagram".equals(type) || "python".equals(type) ? (++index) + "）" : "") + text);
    }
    return String.join("ordering".equals(type) ? " → " : "；", parts);
  }

  @FunctionalInterface private interface Content { void write(AssessmentPdfLayout pdf) throws IOException; }

  private ResponseEntity<byte[]> render(String title, String kind, Content content) throws IOException {
    if (!exports.tryAcquire())
      throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "正在生成其他 PDF，请稍后重试");
    try (var pdf = new AssessmentPdfLayout(media)) {
      content.write(pdf);
      String filename = (title + " - " + kind).replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_") + ".pdf";
      return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
          .header(HttpHeaders.CONTENT_DISPOSITION,
              ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
          .body(pdf.bytes(title));
    } finally {
      exports.release();
    }
  }
}
