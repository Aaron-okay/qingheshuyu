package cn.labmanager.support;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/classes/{classId}/support")
public class SupportController {
    private final Database database;
    private final AccessControl access;
    private final SupportEncryption encryption;

    public SupportController(
            Database database, AccessControl access, SupportEncryption encryption) {
        this.database = database;
        this.access = access;
        this.encryption = encryption;
    }

    private void student(long classId, long studentId) {
        access.support(classId);
        database.one(
                "SELECT id FROM class_enrollments WHERE class_id=? AND student_id=? AND left_at IS"
                    + " NULL",
                classId,
                studentId);
    }

    @GetMapping("/{studentId}")
    @Transactional
    public Map<String, Object> read(@PathVariable long classId, @PathVariable long studentId) {
        student(classId, studentId);
        List<Map<String, Object>> rows =
                database.list(
                        "SELECT"
                            + " payload_ciphertext,nonce,auth_tag,key_version,valid_from,valid_until,review_on"
                            + " FROM student_support_profiles WHERE student_id=?",
                        studentId);
        access.audit("read_support", "student", studentId);
        if (rows.isEmpty()) return fields("profile", null);
        Map<String, Object> profile = rows.get(0);
        if (!profile.remove("key_version").equals("v1")) throw new BusinessException("密钥版本不兼容");
        String plaintext =
                encryption.decrypt(
                        studentId,
                        (byte[]) profile.remove("payload_ciphertext"),
                        (byte[]) profile.remove("nonce"),
                        (byte[]) profile.remove("auth_tag"));
        profile.put("payload", database.parse(plaintext));
        return fields("profile", profile);
    }

    @PutMapping("/{studentId}")
    @Transactional
    public void save(
            @PathVariable long classId,
            @PathVariable long studentId,
            @RequestBody Map<String, Object> body) {
        student(classId, studentId);
        LocalDate validFrom = LocalDate.parse(text(body, "validFrom", 10));
        String untilText = optionalText(body, "validUntil", 10),
                reviewText = optionalText(body, "reviewOn", 10);
        LocalDate validUntil = untilText == null ? null : LocalDate.parse(untilText),
                reviewOn = reviewText == null ? null : LocalDate.parse(reviewText);
        if (validUntil != null && validUntil.isBefore(validFrom))
            throw new BusinessException("关怀有效期不正确");
        var encrypted =
                encryption.encrypt(
                        studentId,
                        database.json(
                                fields(
                                        "marked",
                                        Boolean.TRUE.equals(body.get("marked")),
                                        "notes",
                                        text(body, "notes", 4000))));
        database.execute(
                "INSERT INTO"
                    + " student_support_profiles(student_id,payload_ciphertext,nonce,auth_tag,key_version,valid_from,valid_until,review_on,updated_by)"
                    + " VALUES(?,?,?,?,'v1',?,?,?,?) ON DUPLICATE KEY UPDATE"
                    + " payload_ciphertext=VALUES(payload_ciphertext),nonce=VALUES(nonce),auth_tag=VALUES(auth_tag),key_version='v1',valid_from=VALUES(valid_from),valid_until=VALUES(valid_until),review_on=VALUES(review_on),updated_by=VALUES(updated_by)",
                studentId,
                encrypted.ciphertext(),
                encrypted.nonce(),
                encrypted.tag(),
                validFrom,
                validUntil,
                reviewOn,
                access.user().id());
        access.audit("update_support", "student", studentId);
    }
}
