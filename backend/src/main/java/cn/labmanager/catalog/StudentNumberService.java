package cn.labmanager.catalog;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class StudentNumberService {
    private static final String SEQUENCE_KEY = "student.number.sequence";
    private static final String MIGRATION_KEY = "migration.student-numbers.v1";
    private static final int FIRST_NUMBER = 100001;
    private static final int LAST_NUMBER = 999999;
    private final Database database;

    public StudentNumberService(Database database) {
        this.database = database;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String resolve(String suppliedNumber) {
        int nextNumber = lockSequence();
        if (suppliedNumber != null) {
            if (staffUsesIdentifier(suppliedNumber))
                throw new BusinessException("该答题编号已被教师或管理员账号占用，请填写其他编号");
            return suppliedNumber;
        }
        while (nextNumber <= LAST_NUMBER && identifierInUse(Integer.toString(nextNumber))) {
            nextNumber++;
        }
        if (nextNumber > LAST_NUMBER) throw new BusinessException("六位答题编号已用完，请填写自定义学号");
        database.execute(
                "UPDATE system_settings SET value=?,version=version+1 WHERE setting_key=?",
                database.json(Map.of("nextNumber", nextNumber + 1)),
                SEQUENCE_KEY);
        return Integer.toString(nextNumber);
    }

    private boolean identifierInUse(String identifier) {
        return !database.list("SELECT id FROM students WHERE student_no=? FOR UPDATE", identifier)
                        .isEmpty()
                || staffUsesIdentifier(identifier);
    }

    private boolean staffUsesIdentifier(String identifier) {
        return !database.list(
                        "SELECT id FROM users WHERE username=? AND role IN ('admin','teacher') FOR UPDATE",
                        identifier)
                .isEmpty();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockLoginIdentifiers() {
        lockSequence();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveStaffUsername(String username) {
        lockSequence();
        if (!database.list("SELECT id FROM students WHERE student_no=? FOR UPDATE", username)
                .isEmpty())
            throw new BusinessException("该账号已被学生用作答题编号，请填写其他账号");
    }

    private int lockSequence() {
        // Staff creation and roster writes share this lock so a login name cannot be claimed twice.
        database.execute(
                "INSERT INTO system_settings(setting_key,value) VALUES(?,?)"
                        + " ON DUPLICATE KEY UPDATE setting_key=VALUES(setting_key)",
                SEQUENCE_KEY,
                database.json(Map.of("nextNumber", FIRST_NUMBER)));
        Map<String, Object> sequence =
                database.one(
                        "SELECT CAST(JSON_UNQUOTE(JSON_EXTRACT(value,'$.nextNumber')) AS UNSIGNED)"
                            + " next_number FROM system_settings WHERE setting_key=? FOR UPDATE",
                        SEQUENCE_KEY);
        return ((Number) sequence.get("next_number")).intValue();
    }

    @Transactional
    public int migrateLegacyNumbers() {
        lockSequence();
        if (database.count(
                        "SELECT COUNT(*) FROM system_settings WHERE setting_key=?", MIGRATION_KEY)
                > 0) return 0;
        var students =
                database.list(
                        "SELECT id,student_no FROM students WHERE student_no REGEXP"
                            + " '^AUTO-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'"
                            + " ORDER BY id FOR UPDATE");
        var backup = new ArrayList<Map<String, Object>>();
        for (var student : students) {
            String number = resolve(null);
            Map<String, Object> mapping = new LinkedHashMap<>();
            mapping.put("studentId", student.get("id"));
            mapping.put("previousNumber", student.get("student_no"));
            mapping.put("currentNumber", number);
            backup.add(mapping);
            database.execute(
                    "UPDATE students SET student_no=? WHERE id=?", number, student.get("id"));
        }
        // Keep the mapping in the same transaction; foreign keys and lesson snapshots use unchanged
        // IDs.
        database.execute(
                "INSERT INTO system_settings(setting_key,value) VALUES(?,?)",
                MIGRATION_KEY,
                database.json(Map.of("count", backup.size(), "mappings", backup)));
        return backup.size();
    }
}
