package cn.labmanager.security;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.persistence.mapper.UserAccountMapper;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountPasswordService {
  private final UserAccountMapper users;
  private final PasswordEncoder passwords;
  private final Database database;

  public AccountPasswordService(
      UserAccountMapper users, PasswordEncoder passwords, Database database) {
    this.users = users;
    this.passwords = passwords;
    this.database = database;
  }

  @Transactional
  public void change(CurrentUser user, String currentPassword, String newPassword) {
    if (newPassword.getBytes(StandardCharsets.UTF_8).length > 72)
      throw new BusinessException("新密码不能超过 72 字节，含中文或表情时请适当缩短");
    var account = users.selectById(user.id());
    if (account == null || !"active".equals(account.getStatus()))
      throw new BusinessException(HttpStatus.UNAUTHORIZED, "账号已停用，请重新登录");

    String oldHash = account.getPasswordHash();
    if (!passwords.matches(currentPassword, oldHash)) throw new BusinessException("原密码不正确");
    if (newPassword.equals(currentPassword)) throw new BusinessException("新密码不能与原密码相同");

    // Compare the previous hash so simultaneous password changes cannot overwrite each other.
    int changed =
        database.execute(
            "UPDATE users SET password_hash=?,must_change_password=0 WHERE id=? AND status='active' AND BINARY"
                + " password_hash=BINARY ?",
            passwords.encode(newPassword),
            account.getId(),
            oldHash);
    if (changed != 1) throw new BusinessException(HttpStatus.CONFLICT, "账号状态或密码已变更，请重新登录后再试");
    database.execute("DELETE FROM SPRING_SESSION WHERE PRINCIPAL_NAME=?", account.getUsername());
  }
}
