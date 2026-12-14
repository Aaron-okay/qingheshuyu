package cn.labmanager.catalog;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.*;

final class ClassImportReview {
    private ClassImportReview() {}

    static Map<String, Object> check(Database database, long termId, List<?> rows) {
        var current = database.list("SELECT code,name,status FROM classes WHERE term_id=? ORDER BY id", termId);
        var codes = new HashSet<String>();
        var activeNames = new HashSet<String>();
        for (var schoolClass : current) {
            codes.add(key(schoolClass.get("code").toString()));
            if ("active".equals(schoolClass.get("status")))
                activeNames.add(key(schoolClass.get("name").toString()));
        }
        var changes = new ArrayList<Map<String, Object>>();
        int errors = 0;
        for (int index = 0; index < rows.size(); index++) {
            String column = "班级名称";
            String message = "新增班级";
            String action = "created";
            try {
                if (!(rows.get(index) instanceof Map<?, ?> row))
                    throw new BusinessException("导入行格式不正确");
                var values = new LinkedHashMap<String, Object>();
                row.forEach((name, value) -> values.put(name.toString(), value));
                String name = text(values, "name", 80);
                column = "年级";
                optionalText(values, "grade", 40);
                column = "班级编码";
                String code = optionalText(values, "code", 40);
                if (code != null && !codes.add(key(code)))
                    throw new BusinessException("同学期已有此编码，或表内重复；请改用唯一编码");
                column = "班级名称";
                if (code == null && activeNames.contains(key(name)))
                    throw new BusinessException("已有同名班级；如需另外创建，请填写唯一的班级编码");
                activeNames.add(key(name));
            } catch (BusinessException failure) {
                action = "errors";
                message = failure.getMessage();
                errors++;
            }
            changes.add(fields("index", index + 1, "action", action, "column", column, "message", message));
        }
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(
                    database.json(fields("termId", termId, "rows", rows, "changes", changes))
                            .getBytes(StandardCharsets.UTF_8));
            return fields("digest", HexFormat.of().formatHex(digest), "changes", changes,
                    "summary", fields("created", rows.size() - errors, "errors", errors));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static String key(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
    }
}
