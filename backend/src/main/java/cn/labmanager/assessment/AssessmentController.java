package cn.labmanager.assessment;

import cn.labmanager.maintenance.AnswerOperationMonitor;
import jakarta.servlet.http.HttpServletRequest;

import cn.labmanager.common.ImportRepairWorkbook;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/assessment")
public class AssessmentController {
  private final AssessmentBankService bank;
  private final AssessmentImportService imports;
  private final AssessmentMediaService media;
  private final AssessmentClassService classes;
  private final AnswerWorkspaceService workspace;
  private final AssessmentAnalysisService analysis;
  private final AssessmentPaperService papers;
  private final StudentCredentialArchives credentialArchives;
  private final ExamGradeService examGrades;
  private final AssessmentPublicationEditor publicationEditor;
  private final AssessmentLeaderboardService leaderboard;

  public AssessmentController(
      AssessmentBankService bank,
      AssessmentImportService imports,
      AssessmentMediaService media,
      AssessmentClassService classes,
      AnswerWorkspaceService workspace,
      AssessmentAnalysisService analysis,
      AssessmentPaperService papers,
      StudentCredentialArchives credentialArchives,
      ExamGradeService examGrades,
      AssessmentPublicationEditor publicationEditor,
      AssessmentLeaderboardService leaderboard) {
    this.bank = bank;
    this.imports = imports;
    this.media = media;
    this.classes = classes;
    this.workspace = workspace;
    this.analysis = analysis;
    this.papers = papers;
    this.credentialArchives = credentialArchives;
    this.examGrades = examGrades;
    this.publicationEditor = publicationEditor;
    this.leaderboard = leaderboard;
  }

  @GetMapping("/questions")
  public Object questions(@RequestParam(required = false) String chapter,
                          @RequestParam(required = false) String courseId,
                          @RequestParam(defaultValue = "false") boolean shared,
                          @RequestParam(defaultValue = "false") boolean mine) {
    return bank.list(chapter, courseId, shared, mine);
  }

  @GetMapping("/questions/chapters")
  public Object chapters(@RequestParam(required = false) String courseId,
                         @RequestParam(defaultValue = "false") boolean shared,
                         @RequestParam(defaultValue = "false") boolean mine) {
    return bank.chapters(courseId, shared, mine);
  }

  @GetMapping("/questions/courses")
  public Object questionCourses() {
    return bank.courses();
  }

  @PutMapping("/questions/chapters/rename")
  public Object renameChapter(@RequestBody Map<String, Object> body) {
    return bank.renameChapter(body);
  }

  @PostMapping("/questions/chapters/delete")
  public Object deleteChapter(@RequestBody Map<String, Object> body) {
    return bank.archiveChapter(body);
  }

  @PostMapping("/questions/batch-delete")
  public Object deleteQuestions(@RequestBody Map<String, Object> body) {
    return bank.archiveBatch(body);
  }

  @PostMapping("/questions")
  public Object create(@RequestBody Map<String, Object> body) {
    return bank.save(null, body);
  }

  @PutMapping("/questions/{id}")
  public Object update(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return bank.save(id, body);
  }

  @DeleteMapping("/questions/{id}")
  public void archive(@PathVariable long id) {
    bank.archive(id);
  }

  @PostMapping("/images")
  public Object upload(@RequestParam MultipartFile file) throws Exception {
    return media.store(file.getOriginalFilename(), file.getBytes());
  }

  @GetMapping("/imports/template")
  public ResponseEntity<byte[]> template() throws Exception {
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=questions.xlsx")
        .contentType(
            MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        .body(imports.template());
  }

  @PostMapping("/imports/preview")
  public Object preview(@RequestParam MultipartFile file,
      @RequestParam(defaultValue = "false") boolean allowPartial) throws Exception {
    return imports.preview(file, allowPartial);
  }

  @PostMapping("/imports/retry-file")
  public ResponseEntity<byte[]> repairFile(@RequestParam MultipartFile file) throws Exception {
    var download = imports.repairFile(file);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .contentType(MediaType.parseMediaType(download.zipped() ? "application/zip" : ImportRepairWorkbook.FILE_TYPE))
        .body(download.contents());
  }

  @PostMapping("/imports/{token}/confirm")
  public Object confirm(@PathVariable String token, @RequestBody(required = false) Map<String, Object> body) {
    return imports.confirm(token, body == null ? Map.of() : body);
  }

  @GetMapping("/classes/{classId}/student-access")
  public Object credentials(@PathVariable long classId) {
    return classes.credentials(classId);
  }

  @PostMapping("/classes/{classId}/student-access/{studentId}/reveal")
  public ResponseEntity<Map<String, Object>> revealCredential(
      @PathVariable long classId, @PathVariable long studentId) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(credentialArchives.revealCurrent(classId, studentId));
  }

  @PostMapping("/classes/{classId}/student-access")
  public ResponseEntity<Map<String, Object>> provision(
      @PathVariable long classId, @RequestBody Map<String, Object> body) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(classes.provision(classId, body));
  }

  @GetMapping("/classes/{classId}/student-access/archives")
  public Object credentialHistory(@PathVariable long classId) {
    return credentialArchives.history(classId);
  }

  @GetMapping("/classes/{classId}/student-access/archives/{batchId}/download")
  public ResponseEntity<byte[]> downloadCredentials(
      @PathVariable long classId, @PathVariable long batchId) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            "attachment; filename=student-credentials-" + batchId + ".xlsx")
        .contentType(
            MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        .body(credentialArchives.download(classId, batchId));
  }

  @GetMapping("/publications")
  public Object publications() {
    return classes.publications();
  }

  @PostMapping("/publications")
  public Object publish(@RequestBody Map<String, Object> body) {
    return classes.publish(body);
  }

  @PostMapping("/publications/batch")
  public Object publishBatch(@RequestBody Map<String, Object> body) {
    return classes.publishBatch(body);
  }

  @PostMapping("/publications/batch/preflight")
  public Object preflightBatch(@RequestBody Map<String, Object> body) {
    return classes.preflightBatch(body);
  }

  @GetMapping("/publications/{id}/paper")
  public ResponseEntity<Map<String, Object>> editablePaper(@PathVariable long id) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(publicationEditor.detail(id));
  }

  @PostMapping("/publications/{id}/paper/preview")
  public Object previewPaperRevision(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return publicationEditor.preview(id, body);
  }

  @PutMapping("/publications/{id}/paper")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void updatePaper(@PathVariable long id, @RequestBody Map<String, Object> body) {
    publicationEditor.update(id, body);
  }

  @PutMapping("/publications/{id}/practice-feedback")
  public void updatePracticeFeedback(@PathVariable long id, @RequestBody Map<String, Object> body) {
    classes.updatePracticeFeedback(id, body);
  }

  @PutMapping("/publications/{id}/leaderboard")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void configureLeaderboard(@PathVariable long id, @RequestBody Map<String, Object> body) {
    leaderboard.configure(id, body);
  }

  @PostMapping("/publications/{id}/exam-release")
  public void releaseExamResults(@PathVariable long id, @RequestBody Map<String, Object> body) {
    classes.releaseExamResults(id, body);
  }

  @GetMapping("/publications/{id}/exam-release")
  public ResponseEntity<Map<String, Object>> examReleaseReadiness(@PathVariable long id) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(classes.examReleaseReadiness(id));
  }

  @GetMapping("/publications/{id}/monitor")
  public Object monitor(@PathVariable long id) {
    return classes.monitor(id);
  }

  @PostMapping("/publications/{id}/attempts/{attemptId}/extension")
  public void extendExam(@PathVariable long id, @PathVariable long attemptId,
      @RequestBody Map<String, Object> body) {
    classes.extendAttempt(id, attemptId, body);
  }

  @PostMapping("/publications/{id}/extension")
  public Object extendAssessmentClass(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return classes.extendClass(id, body);
  }

  @GetMapping("/publications/{id}/grade-review")
  public Object reviewExamGrades(@PathVariable long id) {
    return examGrades.overview(id);
  }

  @PostMapping("/publications/{id}/grade-review/confirm")
  public void confirmExamGrades(@PathVariable long id) {
    examGrades.confirm(id);
  }

  @PostMapping("/publications/{id}/grade-review/preview")
  public Object previewExamAdjustment(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return examGrades.preview(id, body);
  }

  @PostMapping("/publications/{id}/grade-review/adjust")
  public void adjustExamQuestion(@PathVariable long id, @RequestBody Map<String, Object> body) {
    examGrades.apply(id, body);
  }

  @PutMapping("/publications/{id}/grade-review/official")
  public void selectOfficialGrade(@PathVariable long id, @RequestBody Map<String, Object> body) {
    examGrades.selectOfficial(id, body);
  }

  @GetMapping("/paper-drafts")
  public Object paperDrafts() {
    return papers.drafts();
  }

  @GetMapping("/paper-drafts/{id}")
  public Object paperDraft(@PathVariable long id) {
    return papers.draft(id);
  }

  @PostMapping("/paper-drafts")
  public Object createPaperDraft(@RequestBody Map<String, Object> body) {
    return papers.saveDraft(null, body);
  }

  @PutMapping("/paper-drafts/{id}")
  public Object updatePaperDraft(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return papers.saveDraft(id, body);
  }

  @PostMapping("/publications/preview")
  public Object previewPaper(@RequestBody Map<String, Object> body) {
    return papers.preview(body);
  }

  @GetMapping("/publications/{id}/participants")
  public Object participants(@PathVariable long id) {
    return classes.participants(id);
  }

  @PostMapping("/publications/{id}/correction")
  public Object correction(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return classes.correction(id, body);
  }

  @PostMapping("/publications/{id}/makeup")
  public Object makeup(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return classes.makeup(id, body);
  }

  @GetMapping("/publications/{id}/close-preview")
  public ResponseEntity<Map<String, Object>> closePreview(@PathVariable long id) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(classes.closePreview(id));
  }

  @PostMapping("/publications/{id}/close")
  public ResponseEntity<AssessmentCloseReceipt> close(@PathVariable long id) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(classes.close(id));
  }

  @GetMapping("/publications/{id}/close-result")
  public ResponseEntity<AssessmentCloseReceipt> closeReceipt(@PathVariable long id) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(classes.closeReceipt(id));
  }

  @GetMapping("/publications/{id}/analysis")
  public AssessmentAnalysisService.Report analysis(
      @PathVariable long id, @RequestParam(required = false) String attemptBasis) {
    return analysis.report(id, attemptBasis);
  }

  @GetMapping("/records")
  public Object records(@RequestParam Map<String, String> query) {
    return classes.records(query);
  }

  @GetMapping("/records/publication/{id}")
  public Object publicationRecords(@PathVariable long id, @RequestParam Map<String, String> query) {
    return classes.publicationRecords(id, query);
  }

  @GetMapping("/records/export")
  public ResponseEntity<byte[]> export(@RequestParam Map<String, String> query) {
    var rows =
        classes.records(query).stream()
            .map(
                row ->
                    Arrays.asList(
                        row.get("title"),
                        row.get("class_name"),
                        row.get("student_no"),
                        row.get("student_name"),
                        row.get("status").equals("submitted") ? "已交卷" : "作答中",
                        submissionLabel(row.get("submission_reason")),
                        row.get("source_title"),
                        row.get("total_score"),
                        row.get("maximum_score"),
                        localTime(row.get("started_at")),
                        localTime(row.get("submitted_at")),
                        Objects.toString(row.get("teacher_marked"), "0").equals("1") ? "已关注" : "",
                        row.get("teacher_note")))
            .toList();
    return ResponseEntity.ok()
        .contentType(
            MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=answer-records.xlsx")
        .body(
            AssessmentWorkbooks.write(
                "答题记录",
                List.of(
                    "任务",
                    "班级",
                    "答题编号",
                    "姓名",
                    "状态",
                    "交卷方式",
                    "原测评任务",
                    "分数",
                    "满分",
                    "开始时间（北京时间）",
                    "交卷时间（北京时间）",
                    "教师关注",
                    "教师备注"),
                rows));
  }

  private static String submissionLabel(Object value) {
    return switch (Objects.toString(value, "")) {
      case "manual" -> "主动交卷";
      case "timeout" -> "到时自动交卷";
      case "teacher_closed" -> "教师结束任务";
      default -> "";
    };
  }

  private static String localTime(Object value) {
    if (value == null) return "";
    return java.time.Instant.parse(value.toString())
        .atZone(java.time.ZoneId.of("Asia/Shanghai"))
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
  }

  @GetMapping("/records/{id}")
  public Object record(@PathVariable long id) {
    return workspace.teacherRead(id);
  }

  record PythonGradeRequest(String questionId, Long revision, com.fasterxml.jackson.databind.JsonNode score) {}

  @PutMapping("/records/{id}/python-grade")
  public Object gradePython(@PathVariable long id, @RequestBody PythonGradeRequest body) {
    if (body.questionId() == null || body.revision() == null || body.score() == null
        || !body.score().isIntegralNumber() || !body.score().canConvertToInt())
      throw new cn.labmanager.common.BusinessException("请填写整数评分");
    return workspace.gradePython(id, body.questionId(), body.revision(), body.score().intValue());
  }

  @PutMapping("/records/{id}/note")
  public Object note(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return classes.note(id, body);
  }
}

@RestController
class AssessmentImageController {
  private final AssessmentMediaService media;

  AssessmentImageController(AssessmentMediaService media) {
    this.media = media;
  }

  @GetMapping("/api/assessment-media/{id}")
  public ResponseEntity<byte[]> image(@PathVariable String id) {
    var row = media.authorized(id);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(row.get("mime_type").toString()))
        .header("X-Content-Type-Options", "nosniff")
        .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
        .body(media.read(id));
  }
}

@RestController
@RequestMapping("/api/student-assessment")
class StudentAssessmentController {
  private final AssessmentClassService classes;
  private final AnswerWorkspaceService workspace;
  private final StudentAssessmentResults results;
  private final AssessmentLeaderboardService leaderboard;

  StudentAssessmentController(
      AssessmentClassService classes,
      AnswerWorkspaceService workspace,
      StudentAssessmentResults results,
      AssessmentLeaderboardService leaderboard) {
    this.classes = classes;
    this.workspace = workspace;
    this.results = results;
    this.leaderboard = leaderboard;
  }

  @GetMapping("/publications")
  public Object publications() {
    return classes.studentPublications();
  }

  @GetMapping("/history")
  public Object history(
      @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "all") String type) {
    return results.history(page, type);
  }

  @GetMapping("/attempts/{id}/class-comparison")
  public Object compare(@PathVariable long id) {
    return results.compare(id);
  }

  @GetMapping("/publications/{id}/leaderboard")
  public ResponseEntity<Map<String, Object>> leaderboard(@PathVariable long id) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(leaderboard.read(id));
  }

  @GetMapping("/results/{id}")
  public Object result(@PathVariable long id) {
    return workspace.readSubmitted(id);
  }

  @PostMapping("/publications/{id}/open")
  public Object open(@PathVariable long id) {
    return workspace.openPublication(id);
  }

  @GetMapping("/attempts/{id}")
  public Object read(@PathVariable long id) {
    return workspace.read(id);
  }

  @PutMapping("/attempts/{id}/answers/{questionId}")
  public Object save(
      @PathVariable long id,
      @PathVariable String questionId,
      @Valid @RequestBody AnswerWorkspaceController.SaveRequest body,
      HttpServletRequest request) {
    AnswerOperationMonitor.mark(request, AnswerOperationMonitor.Operation.SAVE);
    return workspace.save(
        id,
        questionId,
        body.revision(),
        body.response(),
        body.marked(),
        Boolean.TRUE.equals(body.checked()),
        body.excludedOptionIds());
  }

  @PostMapping("/attempts/{id}/actions")
  public Object action(
      @PathVariable long id, @Valid @RequestBody AnswerWorkspaceController.ActionRequest body,
      HttpServletRequest request) {
    if ("submit".equals(body.action()))
      AnswerOperationMonitor.mark(request, AnswerOperationMonitor.Operation.SUBMIT);
    return workspace.act(id, body.revision(), body.action());
  }

  @PutMapping("/attempts/{id}/timing")
  public Object timing(
      @PathVariable long id, @Valid @RequestBody AnswerWorkspaceController.TimingRequest body) {
    return workspace.trackQuestion(id, body.clientId(), body.questionId(), body.startFresh());
  }

  @PostMapping("/attempts/{id}/discard")
  public void discard(
      @PathVariable long id,
      @Valid @RequestBody(required = false) AnswerWorkspaceController.DiscardRequest body) {
    workspace.discard(
        id, body == null ? null : body.revision(), body == null ? null : body.clientId());
  }
}
