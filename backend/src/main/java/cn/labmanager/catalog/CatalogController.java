package cn.labmanager.catalog;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.common.ImportRepairWorkbook;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.IntStream;

@RestController
@RequestMapping("/api")
public class CatalogController {
    private final CatalogService catalog;
    private final ImportService imports;
    private final Database database;
    private final AccessControl access;
    private final StudentImportService studentImports;

    public CatalogController(
            CatalogService catalog,
            ImportService imports,
            Database database,
            AccessControl access,
            StudentImportService studentImports) {
        this.catalog = catalog;
        this.imports = imports;
        this.database = database;
        this.access = access;
        this.studentImports = studentImports;
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }

    @GetMapping("/catalogs")
    public Map<String, Object> catalogs() {
        return catalog.catalogs();
    }

    @PostMapping("/terms")
    public Map<String, String> term(@RequestBody Map<String, Object> body) {
        return Map.of("id", Long.toString(catalog.term(body)));
    }

    @PostMapping("/classes")
    public Map<String, String> schoolClass(@RequestBody Map<String, Object> body) {
        return Map.of("id", Long.toString(catalog.schoolClass(body)));
    }

    @PostMapping("/courses")
    public Map<String, String> course(@RequestBody Map<String, Object> body) {
        return Map.of("id", Long.toString(catalog.course(body)));
    }

    @GetMapping("/courses")
    public ResponseEntity<List<Map<String, Object>>> courses() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(catalog.courses());
    }

    @PutMapping("/courses/{courseId}")
    public void renameCourse(@PathVariable long courseId, @RequestBody Map<String, Object> body) {
        catalog.renameCourse(courseId, body);
    }

    @DeleteMapping("/courses/{courseId}")
    public void archiveCourse(@PathVariable long courseId) {
        catalog.archiveCourse(courseId, false);
    }

    @PostMapping("/courses/{courseId}/restore")
    public void restoreCourse(@PathVariable long courseId) {
        catalog.archiveCourse(courseId, true);
    }

    @PostMapping("/rooms")
    public Map<String, String> room(@RequestBody Map<String, Object> body) {
        return Map.of("id", Long.toString(catalog.room(body)));
    }

    @PutMapping("/terms/{termId}/periods")
    public void periods(@PathVariable long termId, @RequestBody List<Map<String, Object>> body) {
        catalog.periods(termId, body);
    }

    @GetMapping("/classes/{classId}/students")
    public List<Map<String, Object>> students(@PathVariable long classId) {
        return catalog.students(classId);
    }

    @PostMapping("/classes/{classId}/students")
    public Map<String, String> student(
            @PathVariable long classId, @RequestBody Map<String, Object> body) {
        return Map.of("id", Long.toString(catalog.student(classId, body)));
    }

    @PutMapping("/classes/{classId}/students/{studentId}")
    public void studentUpdate(
            @PathVariable long classId,
            @PathVariable long studentId,
            @RequestBody Map<String, Object> body) {
        catalog.updateStudent(classId, studentId, body);
    }

    @DeleteMapping("/classes/{classId}/students/{studentId}")
    public void studentLeave(@PathVariable long classId, @PathVariable long studentId) {
        catalog.leaveClass(classId, studentId);
    }

    @PostMapping("/classes/{classId}/students/{studentId}/transfer")
    public void transferStudent(@PathVariable long classId, @PathVariable long studentId,
                                @RequestBody Map<String, Object> body) {
        catalog.transferStudent(classId, studentId, body);
    }

    @PostMapping("/imports/preview")
    public List<Map<String, String>> preview(
            @RequestParam MultipartFile file, @RequestParam(required = false) String kind,
            @RequestParam(defaultValue = "false") boolean trackRows)
            throws IOException {
        return imports.parse(file, kind, trackRows);
    }

    @PostMapping("/imports/preview/paste")
    public List<Map<String, String>> previewPaste(@RequestBody Map<String, Object> body)
            throws IOException {
        return imports.parsePaste(text(body, "text", 1_000_000), text(body, "kind", 40),
                Boolean.TRUE.equals(body.get("trackRows")));
    }

    @PostMapping("/imports/retry-file")
    public ResponseEntity<byte[]> repairFile(@RequestBody Map<String, Object> body) throws IOException {
        String kind = text(body, "kind", 40);
        var columns = new ArrayList<>(ImportDefinition.columns(kind).stream()
                .map(column -> new ImportRepairWorkbook.Column(column.key(), column.header())).toList());
        if (kind.equals("classes")) access.administrator();
        else if (kind.equals("students")) access.classAccess(id(body.get("classId")));
        else {
            if (!"teacher".equals(access.user().role()))
                throw new BusinessException(HttpStatus.FORBIDDEN, "日常课表由授课教师处理");
            columns.add(new ImportRepairWorkbook.Column("teacherUsername", "教师账号"));
        }
        if (!(body.get("lines") instanceof List<?> raw) || raw.isEmpty() || raw.size() > 5000)
            throw new BusinessException("没有可下载的失败行");
        var lines = new ArrayList<ImportRepairWorkbook.Line>();
        var issues = new ArrayList<ImportRepairWorkbook.Issue>();
        var seen = new HashSet<Integer>();
        for (var item : raw) {
            if (!(item instanceof Map<?, ?> line) || !(line.get("values") instanceof Map<?, ?> values)
                    || !(line.get("issues") instanceof List<?> reasons) || reasons.size() > 20)
                throw new BusinessException("失败行格式不正确");
            int row = integer(fields("row", line.get("row")), "row", 1, 1_000_000);
            if (!seen.add(row)) throw new BusinessException("失败行行号重复");
            var rowValues = new LinkedHashMap<String, String>();
            for (var column : columns)
                rowValues.put(column.key(), Objects.toString(values.get(column.key()), ""));
            lines.add(new ImportRepairWorkbook.Line(row, rowValues));
            for (var reason : reasons) {
                if (!(reason instanceof Map<?, ?> issue)) throw new BusinessException("错误说明格式不正确");
                var issueValues = fields("column", issue.get("column"), "message", issue.get("message"));
                issues.add(new ImportRepairWorkbook.Issue(row, text(issueValues, "column", 120),
                        text(issueValues, "message", 2000)));
            }
        }
        String hint = kind.equals("timetable")
                ? "只修改填写数据页，保留原始行号；回到当前导入窗口上传修正表，系统会合并到完整课表后再统一保存。"
                : "只填写填写数据页。若正确行尚未保存，请在当前预览回填；若已保存，只需重新导入本表。";
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(ImportRepairWorkbook.FILE_TYPE))
                .body(ImportRepairWorkbook.create("填写数据", columns, lines, issues, hint));
    }

    @GetMapping("/imports/template/{kind}")
    public ResponseEntity<byte[]> template(
            @PathVariable String kind, @RequestParam(required = false) Long termId)
            throws IOException {
        List<Map<String, Object>> periods = List.of();
        Map<String, List<String>> options = new LinkedHashMap<>();
        if (kind.equals("timetable") && termId != null) {
            var term =
                    database.one(
                            "SELECT id,first_week_monday,ends_on FROM terms WHERE id=? AND"
                                    + " status<>'archived'",
                            termId);
            periods =
                    database.list(
                            "SELECT period_no,label,starts_at,ends_at FROM time_periods WHERE"
                                    + " term_id=? ORDER BY period_no",
                            termId);
            options.put(
                    "classCode",
                    catalogOptions(
                            database.list(
                                    "SELECT c.code,c.name FROM classes c WHERE c.term_id=? AND"
                                            + " c.status='active' AND "
                                            + access.classFilter("c.id")
                                            + " ORDER BY c.code",
                                    termId)));
            options.put(
                    "courseCode",
                    catalogOptions(
                            database.list(
                                    "SELECT code,name FROM courses WHERE status='active' ORDER BY"
                                            + " id")));
            options.put(
                    "roomCode",
                    catalogOptions(
                            database.list(
                                    "SELECT code,name FROM rooms WHERE status='active' ORDER BY"
                                            + " kind,id")));
            options.put(
                    "periodNo",
                    periods.stream()
                            .map(
                                    period ->
                                            period.get("period_no")
                                                    + " · "
                                                    + period.get("label")
                                                    + " · "
                                                    + period.get("starts_at")
                                                            .toString()
                                                            .substring(0, 5)
                                                    + "–"
                                                    + period.get("ends_at")
                                                            .toString()
                                                            .substring(0, 5))
                            .toList());
            options.put(
                    "weekday", List.of("星期一", "星期二", "星期三", "星期四", "星期五"));
            LocalDate firstMonday = LocalDate.parse(term.get("first_week_monday").toString());
            LocalDate endsOn = LocalDate.parse(term.get("ends_on").toString());
            long teachingWeeks = ChronoUnit.DAYS.between(firstMonday, endsOn) / 7 + 1;
            int weekCount = (int) Math.min(54, Math.max(1, teachingWeeks));
            var weeks = IntStream.rangeClosed(1, weekCount).mapToObj(Integer::toString).toList();
            if ("admin".equals(access.user().role())) {
                options.put("teacherUsername", database.list("""
                    SELECT DISTINCT u.display_name,u.username FROM users u
                    JOIN teacher_classes tc ON tc.user_id=u.id JOIN classes c ON c.id=tc.class_id
                    WHERE u.role='teacher' AND u.status='active' AND c.term_id=? AND c.status='active'
                    ORDER BY u.display_name,u.username
                    """,termId).stream().map(u->u.get("display_name")+"【账号："+u.get("username")+"】").toList());
            }
            options.put("startWeek", weeks);
            options.put("endWeek", weeks);
        }
        return ResponseEntity.ok()
                .contentType(
                        MediaType.parseMediaType(
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(
                                        ImportDefinition.name(kind) + "中文模板.xlsx",
                                        StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .body(imports.template(kind, periods, options));
    }

    private List<String> catalogOptions(List<Map<String, Object>> entries) {
        Map<String, Long> nameCounts =
                entries.stream()
                        .collect(
                                java.util.stream.Collectors.groupingBy(
                                        entry -> entry.get("name").toString(),
                                        java.util.stream.Collectors.counting()));
        return entries.stream()
                .map(
                        entry -> {
                            String name = entry.get("name").toString();
                            boolean matchesAnotherCode =
                                    entries.stream()
                                            .anyMatch(
                                                    other ->
                                                            name.equals(other.get("code"))
                                                                    && !entry.get("code")
                                                                            .equals(
                                                                                    other.get(
                                                                                            "code")));
                            return nameCounts.get(name) > 1 || matchesAnotherCode
                                    ? name + "【编码：" + entry.get("code") + "】"
                                    : name;
                        })
                .toList();
    }

    @PostMapping("/imports/{kind}")
    @Transactional
    public Map<String, Object> importRows(
            @PathVariable String kind, @RequestBody Map<String, Object> body) {
        if (!List.of("classes", "students").contains(kind)) throw new BusinessException("导入类型无效");
        Long classId = optionalId(body.get("classId"));
        long termId = id(body.get("termId"));
        if (kind.equals("classes")) access.administrator();
        else {
            if (classId == null) throw new BusinessException("请选择班级");
            access.classAccess(classId);
        }
        String key = text(body, "idempotencyKey", 160);
        List<Map<String, Object>> existing =
                database.list(
                        "SELECT id,status,summary,created_by FROM import_batches WHERE"
                                + " idempotency_key=?",
                        key);
        if (!existing.isEmpty()) {
            if (id(existing.get(0).get("created_by")) != access.user().id())
                throw new BusinessException("导入请求无效");
            return fields(
                    "reused",
                    true,
                    "summary",
                    database.parse(existing.get(0).get("summary").toString()));
        }
        Object raw = body.get("rows");
        if (!(raw instanceof List<?> rows) || rows.isEmpty() || rows.size() > 5000)
            throw new BusinessException("每次导入 1～5000 行");
        long batchId =
                database.insert(
                        "import_batches",
                        fields(
                                "kind",
                                kind,
                                "idempotency_key",
                                key,
                                "status",
                                "processing",
                                "created_by",
                                access.user().id()));
        if (kind.equals("students") && body.containsKey("importMode")) {
            var summary = studentImports.apply(body);
            database.execute(
                    "UPDATE import_batches SET status='completed',summary=? WHERE id=?",
                    database.json(summary),
                    batchId);
            access.audit("import", kind, batchId);
            summary.put("batchId", Long.toString(batchId));
            return summary;
        }
        Set<Integer> failedIndices = new HashSet<>();
        if (kind.equals("classes") && body.containsKey("reviewDigest")) {
            database.one("SELECT id FROM terms WHERE id=? AND status='active' FOR UPDATE", termId);
            var review = ClassImportReview.check(database, termId, rows);
            if (!review.get("digest").equals(text(body, "reviewDigest", 64)))
                throw new BusinessException(HttpStatus.CONFLICT, "班级或预览内容已改变，请重新检查后确认导入");
            for (var item : (List<?>) review.get("changes")) {
                var change = (Map<?, ?>) item;
                if ("errors".equals(change.get("action")))
                    failedIndices.add(((Number) change.get("index")).intValue());
            }
            if (!failedIndices.isEmpty() && (!Boolean.TRUE.equals(body.get("allowPartial"))
                    || failedIndices.size() == rows.size()))
                throw new BusinessException("预览中仍有错误，本次导入未保存");
        }
        for (int i = 0; i < rows.size(); i++) {
            if (failedIndices.contains(i + 1)) continue;
            if (!(rows.get(i) instanceof Map<?, ?> row)) throw new BusinessException("导入行格式不正确");
            Map<String, Object> values = new LinkedHashMap<>();
            row.forEach((column, value) -> values.put(column.toString(), value));
            try {
                if (kind.equals("classes")) {
                    values.put("termId", termId);
                    catalog.schoolClass(values);
                } else catalog.student(classId, values);
            } catch (BusinessException exception) {
                throw new BusinessException(
                        "第 " + (i + 2) + " 行：" + exception.getMessage() + "；本次导入未保存");
            }
        }
        var summary = fields("created", rows.size() - failedIndices.size());
        if (!failedIndices.isEmpty()) summary.put("failed", failedIndices.size());
        database.execute(
                "UPDATE import_batches SET status='completed',summary=? WHERE id=?",
                database.json(summary),
                batchId);
        access.audit("import", kind, batchId);
        summary.put("batchId", Long.toString(batchId));
        return summary;
    }

    @PostMapping("/imports/students/review")
    public Map<String, Object> studentReview(@RequestBody Map<String, Object> body) {
        return studentImports.review(body);
    }

    @PostMapping("/imports/classes/review")
    public Map<String, Object> classReview(@RequestBody Map<String, Object> body) {
        access.administrator();
        long termId = id(body.get("termId"));
        database.one("SELECT id FROM terms WHERE id=? AND status='active'", termId);
        if (!(body.get("rows") instanceof List<?> rows) || rows.isEmpty() || rows.size() > 5000)
            throw new BusinessException("每次导入 1～5000 行");
        return ClassImportReview.check(database, termId, rows);
    }
}
