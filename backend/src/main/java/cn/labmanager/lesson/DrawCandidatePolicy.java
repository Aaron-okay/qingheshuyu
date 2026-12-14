package cn.labmanager.lesson;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.support.SupportEncryption;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;

@Service
public class DrawCandidatePolicy {
    private final Database database;
    private final SupportEncryption encryption;

    public DrawCandidatePolicy(Database database, SupportEncryption encryption) {
        this.database = database;
        this.encryption = encryption;
    }

    public List<Map<String, Object>> candidates(long lessonId, LocalDate lessonDate) {
        List<Map<String, Object>> rows =
                database.list(
                        "SELECT"
                            + " student.id,student.student_id,profile.payload_ciphertext,profile.nonce,profile.auth_tag,profile.key_version"
                            + " FROM lesson_students student LEFT JOIN student_support_profiles"
                            + " profile ON profile.student_id=student.student_id AND"
                            + " profile.valid_from<=? AND (profile.valid_until IS NULL OR"
                            + " profile.valid_until>=?) WHERE student.lesson_id=? AND"
                            + " student.draw_eligible=1 AND NOT EXISTS(SELECT 1 FROM draw_results"
                            + " result WHERE result.lesson_student_id=student.id) ORDER BY"
                            + " student.id",
                        lessonDate,
                        lessonDate,
                        lessonId);
        List<Map<String, Object>> eligible = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            if (!protectedStudent(row)) eligible.add(fields("id", row.get("id")));
        }
        return eligible;
    }

    private boolean protectedStudent(Map<String, Object> row) {
        if (row.get("payload_ciphertext") == null) return false;
        try {
            if (!"v1".equals(row.get("key_version"))) throw new IllegalStateException();
            Object parsed =
                    database.parse(
                            encryption.decrypt(
                                    id(row.get("student_id")),
                                    (byte[]) row.get("payload_ciphertext"),
                                    (byte[]) row.get("nonce"),
                                    (byte[]) row.get("auth_tag")));
            if (!(parsed instanceof Map<?, ?> profile)
                    || !(profile.get("marked") instanceof Boolean))
                throw new IllegalStateException();
            return Boolean.TRUE.equals(profile.get("marked"));
        } catch (RuntimeException exception) {
            // A failed private policy check must never put a protected student back in the pool.
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "抽答规则暂时无法核验，请联系管理员检查配置后重试");
        }
    }
}
