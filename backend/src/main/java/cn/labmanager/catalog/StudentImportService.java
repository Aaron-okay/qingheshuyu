package cn.labmanager.catalog;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@Service
public class StudentImportService {
    private final Database database;
    private final CatalogService catalog;
    private final AccessControl access;
    private final StudentNumberService studentNumbers;

    public StudentImportService(
            Database database,
            CatalogService catalog,
            AccessControl access,
            StudentNumberService studentNumbers) {
        this.database = database;
        this.catalog = catalog;
        this.access = access;
        this.studentNumbers = studentNumbers;
    }

    public Map<String, Object> review(Map<String, Object> body) {
        long classId = id(body.get("classId")), termId = id(body.get("termId"));
        access.classAccess(classId);
        database.one(
                "SELECT id FROM classes WHERE id=? AND term_id=? AND status='active'",
                classId,
                termId);
        String mode = choice(body, "importMode", "append", "update");
        boolean allowSameName = Boolean.TRUE.equals(body.get("allowSameName"));
        if (!(body.get("rows") instanceof List<?> rows) || rows.isEmpty() || rows.size() > 5000)
            throw new BusinessException("每次导入 1～5000 行");
        var current = catalog.students(classId);
        Map<String, Map<String, Object>> byNumber = new HashMap<>();
        Map<String, List<Map<String, Object>>> byName = new HashMap<>();
        current.forEach(
                student -> {
                    byNumber.put(student.get("student_no").toString(), student);
                    byName.computeIfAbsent(student.get("name").toString(), key -> new ArrayList<>())
                            .add(student);
                });
        var numbers =
                rows.stream()
                        .filter(row -> row instanceof Map<?, ?>)
                        .map(row -> Objects.toString(((Map<?, ?>) row).get("studentNo"), "").trim())
                        .filter(number -> !number.isEmpty())
                        .distinct()
                        .toList();
        Map<String, Map<String, Object>> global = new HashMap<>();
        Set<String> staffNumbers = new HashSet<>();
        if (!numbers.isEmpty()) {
            String placeholders = String.join(",", Collections.nCopies(numbers.size(), "?"));
            List<Object> parameters = new ArrayList<>();
            parameters.add(termId);
            parameters.addAll(numbers);
            database.list(
                            "SELECT s.id,s.student_no,s.name,s.status,e.class_id FROM students s"
                                + " LEFT JOIN class_enrollments e ON e.student_id=s.id AND"
                                + " e.term_id=? AND e.left_at IS NULL WHERE s.student_no IN ("
                                    + placeholders
                                    + ")",
                            parameters.toArray())
                    .forEach(student -> global.put(student.get("student_no").toString(), student));
            database.list(
                            "SELECT username FROM users WHERE role IN ('admin','teacher') AND username IN ("
                                    + placeholders
                                    + ")",
                            numbers.toArray())
                    .forEach(account -> staffNumbers.add(account.get("username").toString()));
        }
        List<Map<String, Object>> changes = new ArrayList<>();
        Map<String, String> seen = new HashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String key : List.of("created", "updated", "unchanged", "duplicate", "errors"))
            counts.put(key, 0);
        for (int index = 0; index < rows.size(); index++) {
            String action = "created", message = "新增学生", column = "姓名";
            Map<String, Object> values = new LinkedHashMap<>(), match = null;
            try {
                if (!(rows.get(index) instanceof Map<?, ?> row))
                    throw new BusinessException("导入行格式不正确");
                row.forEach((key, value) -> values.put(key.toString(), value));
                String name = text(values, "name", 80);
                column = "学号";
                String number = optionalText(values, "studentNo", 64);
                column = "班内序号";
                String classNumber = optionalText(values, "classNumber", 20);
                column = "学号";
                match = number != null ? byNumber.get(number) : null;
                if (number != null && match == null && staffNumbers.contains(number))
                    throw new BusinessException("该答题编号已被教师或管理员账号占用，请填写其他编号");
                if (number == null && !allowSameName) {
                    var matches = byName.getOrDefault(name, List.of());
                    if (matches.size() > 1) throw new BusinessException("班级内有多位同名学生，请填写答题编号 / 学号");
                    if (matches.size() == 1) match = matches.get(0);
                }
                String identity =
                        match != null
                                ? "id:" + match.get("id")
                                : number != null
                                        ? "number:" + number
                                        : allowSameName ? "row:" + index : "name:" + name;
                String contents = database.json(fields("name", name, "classNumber", classNumber));
                if (seen.containsKey(identity) && !seen.get(identity).equals(contents)) {
                    column = "学号 / 姓名 / 班内序号";
                    throw new BusinessException("同一学生在文件中出现不同资料，请删除冲突行");
                }
                if (seen.putIfAbsent(identity, contents) != null) {
                    action = "duplicate";
                    message = "同一学生在本次文件中重复，跳过此行";
                } else if (match != null) {
                    boolean changed =
                            !name.equals(match.get("name"))
                                    || !Objects.equals(classNumber, match.get("class_number"));
                    if (changed && mode.equals("append")) {
                        column = !name.equals(match.get("name")) ? "姓名" : "班内序号";
                        throw new BusinessException("已有学生资料发生变化，请切换“更新已有学生”");
                    }
                    action = changed ? "updated" : "unchanged";
                    message = changed ? "更新姓名 / 班内序号，答题编号保持不变" : "与已有名单一致，跳过";
                } else if (number != null && global.containsKey(number)) {
                    var student = global.get(number);
                    if (!"active".equals(student.get("status")))
                        throw new BusinessException("该答题编号已停用，请先在学生管理中处理");
                    if (student.get("class_id") != null)
                        throw new BusinessException("该答题编号在本学期已有班级，请通过转班流程处理");
                    if (!name.equals(student.get("name")))
                        throw new BusinessException("答题编号对应的姓名不同，请检查");
                }
            } catch (BusinessException error) {
                action = "errors";
                message = error.getMessage();
            }
            counts.put(action, counts.get(action) + 1);
            changes.add(
                    fields(
                            "index",
                            index + 1,
                            "action",
                            action,
                            "message",
                            message,
                            "column",
                            action.equals("errors") ? column : "",
                            "studentId",
                            match == null ? null : match.get("id"),
                            "oldName",
                            match == null ? null : match.get("name"),
                            "oldClassNumber",
                            match == null ? null : match.get("class_number"),
                            "values",
                            values));
        }
        String digest;
        try {
            digest =
                    HexFormat.of()
                            .formatHex(
                                    MessageDigest.getInstance("SHA-256")
                                            .digest(
                                                    database.json(
                                                                    fields(
                                                                            "classId",
                                                                            classId,
                                                                            "termId",
                                                                            termId,
                                                                            "current",
                                                                            current,
                                                                            "mode",
                                                                            mode,
                                                                            "allowSameName",
                                                                            allowSameName,
                                                                            "changes",
                                                                            changes))
                                                            .getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
        return fields("changes", changes, "summary", counts, "digest", digest);
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> apply(Map<String, Object> body) {
        long classId = id(body.get("classId"));
        access.classAccess(classId);
        studentNumbers.lockLoginIdentifiers();
        database.one("SELECT id FROM classes WHERE id=? FOR UPDATE", classId);
        var review = review(body);
        if (!review.get("digest").equals(text(body, "reviewDigest", 64)))
            throw new BusinessException(HttpStatus.CONFLICT, "名单或预览内容已改变，请重新检查变更后确认导入");
        var summary = (Map<String, Integer>) review.get("summary");
        if (summary.get("errors") > 0 && (!Boolean.TRUE.equals(body.get("allowPartial"))
                || summary.get("created") + summary.get("updated") == 0))
            throw new BusinessException("预览中仍有错误，本次导入未保存");
        for (var change : (List<Map<String, Object>>) review.get("changes")) {
            var values = (Map<String, Object>) change.get("values");
            try {
                if (change.get("action").equals("created")) catalog.student(classId, values);
                else if (change.get("action").equals("updated"))
                    catalog.updateStudent(classId, id(change.get("studentId")), values);
            } catch (BusinessException failure) {
                int row = ((Number) change.get("index")).intValue() + 1;
                throw new BusinessException(failure.getStatus(),
                        "第 " + row + " 行：" + failure.getMessage() + "；本次导入未保存");
            }
        }
        var result = fields(
                "created",
                summary.get("created"),
                "updated",
                summary.get("updated"),
                "unchanged",
                summary.get("unchanged"),
                "duplicate",
                summary.get("duplicate"));
        if (summary.get("errors") > 0) result.put("failed", summary.get("errors"));
        return result;
    }
}
