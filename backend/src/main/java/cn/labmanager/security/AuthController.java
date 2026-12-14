package cn.labmanager.security;

import cn.labmanager.assessment.AssessmentLiveUpdates;
import cn.labmanager.common.BusinessException;
import cn.labmanager.common.Values;
import cn.labmanager.persistence.Database;
import cn.labmanager.persistence.entity.UserAccount;
import cn.labmanager.persistence.mapper.UserAccountMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
  private final UserAccountMapper users;
  private final PasswordEncoder passwords;
  private final AccessControl access;
  private final Database database;
  private final AccountPasswordService accountPasswords;
  private final AssessmentLiveUpdates live;
  private final Map<String, List<Instant>> failures = new ConcurrentHashMap<>();
  private final String dummyHash;

  public AuthController(
      UserAccountMapper users,
      PasswordEncoder passwords,
      AccessControl access,
      Database database,
      AccountPasswordService accountPasswords, AssessmentLiveUpdates live) {
    this.users = users;
    this.passwords = passwords;
    this.access = access;
    this.database = database;
    this.accountPasswords = accountPasswords;
    this.live = live;
    this.dummyHash = passwords.encode(UUID.randomUUID().toString());
  }

  public record LoginRequest(
      @NotBlank @Size(max = 80) String username, @NotBlank @Size(max = 128) String password) {}

  public record PasswordRequest(
      @NotBlank(message = "请输入原密码") @Size(max = 128, message = "原密码长度不正确") String currentPassword,
      @NotBlank(message = "请输入新密码") @Size(min = 10, max = 72, message = "新密码须为 10 至 72 个字符")
          String newPassword) {}

  @GetMapping("/csrf")
  public Map<String, String> csrf(CsrfToken csrfToken) {
    return Map.of("token", csrfToken.getToken());
  }

  @PostMapping("/login")
  public CurrentUser login(
      @Valid @RequestBody LoginRequest body,
      HttpServletRequest request,
      HttpServletResponse response) {
    return signIn(
        body,
        request,
        response,
        () ->
            users.selectOne(
                new LambdaQueryWrapper<UserAccount>()
                    .eq(UserAccount::getUsername, body.username())
                    .in(UserAccount::getRole, "admin", "teacher")));
  }

  @PostMapping("/student-login")
  public CurrentUser studentLogin(
      @Valid @RequestBody LoginRequest body,
      HttpServletRequest request,
      HttpServletResponse response) {
    return signIn(
        body,
        request,
        response,
        () ->
            singleAccount(
                database.list(
                    "SELECT u.id AS account_id FROM users u JOIN students s ON s.id=u.student_id"
                        + " WHERE s.student_no=? AND s.status='active' AND u.role='student'",
                    body.username().trim())));
  }

  @PostMapping("/session")
  public CurrentUser createSession(
      @Valid @RequestBody LoginRequest body,
      HttpServletRequest request,
      HttpServletResponse response) {
    String identifier = body.username().trim();
    return signIn(
        body,
        request,
        response,
        () ->
            singleAccount(
                database.list(
                    "SELECT id AS account_id FROM users WHERE username=? AND role IN ('admin','teacher')"
                        + " UNION ALL SELECT CASE WHEN s.status='active' THEN u.id END"
                        + " FROM students s LEFT JOIN users u ON u.student_id=s.id AND u.role='student'"
                        + " WHERE s.student_no=?",
                    identifier,
                    identifier)));
  }

  private UserAccount singleAccount(List<Map<String, Object>> matches) {
    // A disabled or unprovisioned student still owns their identifier.
    if (matches.size() != 1 || matches.get(0).get("account_id") == null) return null;
    return users.selectById(Values.id(matches.get(0).get("account_id")));
  }

  private CurrentUser signIn(
      LoginRequest body,
      HttpServletRequest request,
      HttpServletResponse response,
      Supplier<UserAccount> findAccount) {
    UserAccount account = findAccount.get();
    // A classroom may share one address. Rate-limit the resolved account, not the laboratory.
    String limiterKey = account == null ? "unknown:" + request.getRemoteAddr() : "account:" + account.getId();
    synchronized (failures) {
      Instant now = Instant.now(), since = now.minusSeconds(300);
      if (failures.size() >= 2048 && !failures.containsKey(limiterKey))
        failures.entrySet().removeIf(entry -> entry.getValue().stream().noneMatch(time -> time.isAfter(since)));
      if (account == null && failures.size() >= 2048 && !failures.containsKey(limiterKey))
        throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "登录尝试过多，请稍后重试");
      var attempts = failures.computeIfAbsent(limiterKey, ignored -> new ArrayList<>());
      attempts.removeIf(time -> !time.isAfter(since));
      if (attempts.size() >= 10)
        throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "此账号登录尝试过多，请五分钟后再试");
      attempts.add(now);
    }
    boolean passwordMatches =
        passwords.matches(body.password(), account == null ? dummyHash : account.getPasswordHash());
    if (account == null
        || !passwordMatches
        || !account.getStatus().equals("active")) {
      throw new BusinessException(HttpStatus.UNAUTHORIZED, "账号或密码错误");
    }
    failures.remove(limiterKey);
    CurrentUser user =
        new CurrentUser(
            account.getId(),
            account.getUsername(),
            account.getDisplayName(),
            account.getRole(),
            account.getCanManageSupport() == 1,
            "teacher".equals(account.getRole()) && Objects.equals(account.getMustChangePassword(), 1));
    request.getSession();
    request.changeSessionId();
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(
            user,
            null,
            List.of(new SimpleGrantedAuthority(
                user.mustChangePassword() ? "ROLE_password_change" : "ROLE_" + user.role()))));
    SecurityContextHolder.setContext(context);
    new HttpSessionSecurityContextRepository().saveContext(context, request, response);
    if ("student".equals(user.role())) live.studentPresenceChanged(user.id());
    return user;
  }

  @GetMapping("/me")
  public CurrentUser me() {
    return access.user();
  }

  @PostMapping("/logout")
  public Map<String, String> logout(HttpServletRequest request) {
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication != null && authentication.getPrincipal() instanceof CurrentUser user
        && "student".equals(user.role())) live.studentPresenceChanged(user.id());
    HttpSession session = request.getSession(false);
    if (session != null) session.invalidate();
    SecurityContextHolder.clearContext();
    return Map.of("message", "已退出");
  }

  @PostMapping("/password")
  public Map<String, String> password(
      @Valid @RequestBody PasswordRequest body, HttpServletRequest request) {
    accountPasswords.change(access.user(), body.currentPassword(), body.newPassword());
    HttpSession session = request.getSession(false);
    if (session != null) session.invalidate();
    SecurityContextHolder.clearContext();
    return Map.of("message", "密码已修改，请重新登录");
  }
}
