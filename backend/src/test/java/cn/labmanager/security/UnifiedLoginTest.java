package cn.labmanager.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.persistence.entity.UserAccount;
import cn.labmanager.persistence.mapper.UserAccountMapper;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

class UnifiedLoginTest {
  private final Database database = mock(Database.class);
  private final UserAccountMapper users = mock(UserAccountMapper.class);
  private final PasswordEncoder passwords = mock(PasswordEncoder.class);
  private final AuthController controller = createController();

  private AuthController createController() {
    when(passwords.encode(anyString())).thenReturn("dummy-hash");
    return new AuthController(
        users, passwords, mock(AccessControl.class), database, mock(AccountPasswordService.class),
        mock(cn.labmanager.assessment.AssessmentLiveUpdates.class));
  }

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void usesDatabaseRoleAndPreservesLeadingZeros() {
    when(database.list(contains("UNION ALL"), eq("0042"), eq("0042")))
        .thenReturn(List.of(Map.of("account_id", "17")));
    var student = new UserAccount();
    student.setId(17L);
    student.setUsername("student:129");
    student.setDisplayName("学生");
    student.setRole("student");
    student.setStatus("active");
    student.setCanManageSupport(0);
    student.setPasswordHash("stored-hash");
    when(users.selectById(17L)).thenReturn(student);
    when(passwords.matches("password", "stored-hash")).thenReturn(true);
    var request = new MockHttpServletRequest();
    var originalId = request.getSession().getId();

    var user = controller.createSession(
        new AuthController.LoginRequest(" 0042 ", "password"), request, new MockHttpServletResponse());

    assertEquals("student", user.role());
    assertNotEquals(originalId, request.getSession().getId());
    assertEquals("ROLE_student",
        SecurityContextHolder.getContext().getAuthentication().getAuthorities().iterator().next()
            .getAuthority());
  }

  @Test
  void deniesCollisionsEvenWhenStudentAccountIsNotProvisioned() {
    when(database.list(contains("UNION ALL"), eq("1234"), eq("1234")))
        .thenReturn(List.of(
            Map.of("account_id", "18"), Collections.singletonMap("account_id", null)));
    var error = assertThrows(BusinessException.class, () ->
        controller.createSession(new AuthController.LoginRequest("1234", "password"),
            new MockHttpServletRequest(), new MockHttpServletResponse()));

    assertEquals(HttpStatus.UNAUTHORIZED, error.getStatus());
    verifyNoInteractions(users);
    verify(passwords).matches("password", "dummy-hash");
  }

  @Test
  void rateLimitDoesNotBlockAnotherStudentOnTheSameComputerNetwork() {
    for (long id : List.of(41L, 42L)) {
      String number = Long.toString(id);
      when(database.list(contains("UNION ALL"), eq(number), eq(number)))
          .thenReturn(List.of(Map.of("account_id", number)));
      var student = new UserAccount();
      student.setId(id);
      student.setUsername("student:" + id);
      student.setDisplayName("示例学生");
      student.setRole("student");
      student.setStatus("active");
      student.setCanManageSupport(0);
      student.setPasswordHash("test-hash");
      when(users.selectById(id)).thenReturn(student);
    }
    when(passwords.matches("correct", "test-hash")).thenReturn(true);
    for (int failure = 0; failure < 10; failure++) {
      var error = assertThrows(BusinessException.class, () -> simulatedLogin("41", "wrong"));
      assertEquals(HttpStatus.UNAUTHORIZED, error.getStatus());
    }
    var limited = assertThrows(BusinessException.class, () -> simulatedLogin("41", "correct"));
    assertEquals(HttpStatus.TOO_MANY_REQUESTS, limited.getStatus());
    assertEquals(42L, simulatedLogin("42", "correct").id());
  }

  private CurrentUser simulatedLogin(String identifier, String password) {
    var request = new MockHttpServletRequest();
    request.setRemoteAddr("192.0.2.50");
    request.getSession();
    return controller.createSession(new AuthController.LoginRequest(identifier, password),
        request, new MockHttpServletResponse());
  }
}
