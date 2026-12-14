package cn.labmanager.security;

import static cn.labmanager.common.Values.*;

import cn.labmanager.catalog.StudentNumberService;
import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.persistence.entity.UserAccount;
import cn.labmanager.persistence.mapper.UserAccountMapper;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

@RestController
@RequestMapping("/api/accounts")
public class AccountController {
    private static final SecureRandom PASSWORD_RANDOM = new SecureRandom();
    private final Database database;
    private final AccessControl access;
    private final UserAccountMapper accounts;
    private final PasswordEncoder passwords;
    private final StudentNumberService studentNumbers;

    public AccountController(
            Database database,
            AccessControl access,
            UserAccountMapper accounts,
            PasswordEncoder passwords,
            StudentNumberService studentNumbers) {
        this.database = database;
        this.access = access;
        this.accounts = accounts;
        this.passwords = passwords;
        this.studentNumbers = studentNumbers;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        access.administrator();
        List<Map<String, Object>> users =
                database.list(
                        "SELECT id,username,display_name,role,status,can_manage_support,must_change_password FROM users"
                            + " WHERE role IN ('admin','teacher') ORDER BY id");
        for (Map<String, Object> user : users) {
            user.put(
                    "classIds",
                    database
                            .list(
                                    "SELECT class_id FROM teacher_classes WHERE user_id=?",
                                    user.get("id"))
                            .stream()
                            .map(row -> row.get("class_id"))
                            .toList());
            user.put("courseIds", database.list("""
                    SELECT tc.course_id FROM teacher_question_courses tc JOIN courses c ON c.id=tc.course_id
                    WHERE tc.user_id=? AND c.status='active' ORDER BY tc.course_id
                    """,
                    user.get("id")).stream().map(row -> row.get("course_id")).toList());
        }
        return users;
    }

    @PostMapping
    @Transactional
    public Map<String, String> create(@RequestBody Map<String, Object> body) {
        access.administrator();
        String password = text(body, "password", 128);
        if (password.length() < 10) throw new BusinessException("密码至少 10 位");
        if (password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new BusinessException("初始密码不能超过 72 字节");
        UserAccount account = new UserAccount();
        account.setUsername(text(body, "username", 80));
        account.setDisplayName(text(body, "displayName", 80));
        account.setPasswordHash(passwords.encode(password));
        account.setRole("teacher");
        account.setStatus("active");
        account.setMustChangePassword(1);
        account.setCanManageSupport(Boolean.TRUE.equals(body.get("canManageSupport")) ? 1 : 0);
        studentNumbers.reserveStaffUsername(account.getUsername());
        accounts.insert(account);
        grantClasses(account.getId(), body);
        grantQuestionCourses(account.getId(), body);
        access.audit("create", "account", account.getId(), new AccessControl.AuditScope(List.of(),
                scope("SELECT class_id scope_id FROM teacher_classes WHERE user_id=?", account.getId()), null));
        return Map.of("id", account.getId().toString());
    }

    @PutMapping("/{userId}")
    @Transactional
    public void update(@PathVariable long userId, @RequestBody Map<String, Object> body) {
        access.administrator();
        var account = lockTeacher(userId);
        String status = choice(body, "status", "active", "disabled");
    boolean support = Boolean.TRUE.equals(body.get("canManageSupport"));
    var oldClasses = scope("SELECT class_id scope_id FROM teacher_classes WHERE user_id=?", userId);
    var oldCourses = scope("SELECT course_id scope_id FROM teacher_question_courses WHERE user_id=?", userId);
        database.execute(
                "UPDATE users SET display_name=?,status=?,can_manage_support=? WHERE id=?",
                text(body, "displayName", 80),
                status,
                support ? 1 : 0,
                userId);
        grantClasses(userId, body);
        grantQuestionCourses(userId, body);
        var newClasses = scope("SELECT class_id scope_id FROM teacher_classes WHERE user_id=?", userId);
        boolean scopeChanged =
            support != (((Number) account.get("can_manage_support")).intValue() == 1)
                || !oldClasses.equals(newClasses)
                || !oldCourses.equals(scope("SELECT course_id scope_id FROM teacher_question_courses WHERE user_id=?", userId));
        if (status.equals("disabled") || scopeChanged) revokeSessions(account.get("username").toString());
        String auditAction = status.equals("disabled") ? "disable_teacher" : scopeChanged ? "change_teacher_scope" : "update";
        access.audit(auditAction, "account", userId, new AccessControl.AuditScope(oldClasses, newClasses, null));
    }

    @PostMapping("/{userId}/reset-password")
    @Transactional
    public ResponseEntity<Map<String, String>> resetPassword(@PathVariable long userId) {
        access.administrator();
        var account = lockTeacher(userId);
        if (!"active".equals(account.get("status")))
            throw new BusinessException("请先启用该教师账号再重置密码");
        byte[] randomBytes = new byte[18];
        PASSWORD_RANDOM.nextBytes(randomBytes);
        String temporaryPassword = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        database.execute("UPDATE users SET password_hash=?,must_change_password=1 WHERE id=?",
                passwords.encode(temporaryPassword), userId);
        revokeSessions(account.get("username").toString());
        access.audit("reset_password", "account", userId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("temporaryPassword", temporaryPassword));
    }

    private Map<String, Object> lockTeacher(long userId) {
        var account = database.one("SELECT username,role,status,can_manage_support FROM users WHERE id=? FOR UPDATE", userId);
        if (!"teacher".equals(account.get("role"))) throw new BusinessException("此入口只可管理教师账号");
        return account;
    }

    private void revokeSessions(String username) {
        database.execute("DELETE FROM SPRING_SESSION WHERE PRINCIPAL_NAME=?", username);
    }

    private Set<String> scope(String sql, long userId) {
        var ids = new HashSet<String>();
        for (var row : database.list(sql, userId)) ids.add(row.get("scope_id").toString());
        return ids;
    }

    private void grantClasses(long userId, Map<String, Object> body) {
        if (!(body.get("classIds") instanceof List<?> classIds))
            throw new BusinessException("请设置教师负责班级");
        database.execute("DELETE FROM teacher_classes WHERE user_id=?", userId);
        for (Object classId : classIds) {
            access.classAccess(id(classId));
            database.insert(
                    "teacher_classes",
                    fields(
                            "user_id",
                            userId,
                            "class_id",
                            id(classId),
                            "can_manage_support",
                            Boolean.TRUE.equals(body.get("canManageSupport")) ? 1 : 0));
        }
    }

    private void grantQuestionCourses(long userId, Map<String, Object> body) {
        if (!body.containsKey("courseIds")) return;
        if (!(body.get("courseIds") instanceof List<?> supplied) || supplied.size() > 200)
            throw new BusinessException("请设置有效的题库科目");
        var courseIds = new TreeSet<Long>();
        supplied.forEach(value -> courseIds.add(id(value)));
        for (long courseId : courseIds)
            database.one("SELECT id FROM courses WHERE id=? AND status='active' FOR UPDATE", courseId);
        database.execute("""
                DELETE tc FROM teacher_question_courses tc JOIN courses c ON c.id=tc.course_id
                WHERE tc.user_id=? AND c.status='active'
                """, userId);
        for (long courseId : courseIds)
            database.execute("INSERT INTO teacher_question_courses(user_id,course_id) VALUES(?,?)", userId, courseId);
    }
}
