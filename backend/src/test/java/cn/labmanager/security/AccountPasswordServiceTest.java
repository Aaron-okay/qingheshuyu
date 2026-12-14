package cn.labmanager.security;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.persistence.entity.UserAccount;
import cn.labmanager.persistence.mapper.UserAccountMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

class AccountPasswordServiceTest {
  private static final String UPDATE_PASSWORD =
      "UPDATE users SET password_hash=?,must_change_password=0 WHERE id=? AND status='active' AND BINARY"
          + " password_hash=BINARY ?";
  private static final String DELETE_SESSIONS = "DELETE FROM SPRING_SESSION WHERE PRINCIPAL_NAME=?";
  private final UserAccountMapper users = mock(UserAccountMapper.class);
  private final Database database = mock(Database.class);
  private final PasswordEncoder passwords = mock(PasswordEncoder.class);
  private final AccountPasswordService service =
      new AccountPasswordService(users, passwords, database);
  private final CurrentUser user = new CurrentUser(8L, "teacher", "Test teacher", "teacher", false);

  @BeforeEach
  void prepareAccount() {
    UserAccount account = new UserAccount();
    account.setId(user.id());
    account.setUsername(user.username());
    account.setStatus("active");
    account.setPasswordHash("old-hash");
    when(users.selectById(user.id())).thenReturn(account);
  }

  @Test
  void storesOnlyHashAndRevokesSessionsForTheCurrentAccount() {
    when(passwords.matches("old-password", "old-hash")).thenReturn(true);
    when(passwords.encode("new-password")).thenReturn("new-hash");
    when(database.execute(UPDATE_PASSWORD, "new-hash", user.id(), "old-hash")).thenReturn(1);

    service.change(user, "old-password", "new-password");

    var writes = inOrder(database);
    writes.verify(database).execute(UPDATE_PASSWORD, "new-hash", user.id(), "old-hash");
    writes.verify(database).execute(DELETE_SESSIONS, user.username());
    writes.verifyNoMoreInteractions();
  }

  @Test
  void rejectsWrongCurrentPasswordWithoutWriting() {
    assertThatThrownBy(() -> service.change(user, "wrong-password", "new-password"))
        .isInstanceOf(BusinessException.class)
        .hasMessage("原密码不正确");
    verifyNoInteractions(database);
  }

  @Test
  void rejectsReusingTheCurrentPassword() {
    when(passwords.matches("old-password", "old-hash")).thenReturn(true);

    assertThatThrownBy(() -> service.change(user, "old-password", "old-password"))
        .isInstanceOf(BusinessException.class)
        .hasMessage("新密码不能与原密码相同");
    verifyNoInteractions(database);
  }

  @Test
  void rejectsPasswordsBeyondTheEncoderByteLimit() {
    assertThatThrownBy(() -> service.change(user, "old-password", "密".repeat(25)))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("72 字节");
    verifyNoInteractions(database, passwords);
  }

  @Test
  void refusesToOverwriteAConcurrentlyChangedPassword() {
    when(passwords.matches("old-password", "old-hash")).thenReturn(true);
    when(passwords.encode("new-password")).thenReturn("new-hash");

    assertThatThrownBy(() -> service.change(user, "old-password", "new-password"))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("已变更");
    verify(database, never()).execute(DELETE_SESSIONS, user.username());
  }
}
