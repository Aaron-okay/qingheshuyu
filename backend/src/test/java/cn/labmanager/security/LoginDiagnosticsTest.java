package cn.labmanager.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class LoginDiagnosticsTest {
  @Test
  void recordsARejectedRequestBeforeItsCredentialsAreRead() throws Exception {
    var diagnostics = new LoginDiagnostics();
    var request = new MockHttpServletRequest("POST", "/api/auth/student-login");
    request.setServletPath("/api/auth/student-login");
    String code = "L-1234567890ABCDEF";
    request.addHeader(LoginDiagnostics.HEADER, code);
    var response = new MockHttpServletResponse();
    diagnostics.doFilter(request, response, (incoming, outgoing) -> response.setStatus(403));
    assertThat(response.getHeader(LoginDiagnostics.HEADER)).isEqualTo(code);
    assertThat(diagnostics.find(code).entrance()).isEqualTo("student");
    assertThat(diagnostics.find(code).status()).isEqualTo(403);
    var access = mock(AccessControl.class);
    var controller = new LoginDiagnosticsController(diagnostics, access);
    assertThat(controller.lookup(code).getBody()).containsOnlyKeys("found", "entrance", "status", "receivedAt");
    assertThat(controller.lookup("L-0000000000000000").getBody()).isEqualTo(Map.of("found", false));
    verify(access, times(2)).administrator();
  }

  @Test
  void doesNotTrackUnrelatedRequests() throws Exception {
    var diagnostics = new LoginDiagnostics();
    var request = new MockHttpServletRequest("GET", "/api/auth/csrf");
    request.setServletPath("/api/auth/csrf");
    String code = "L-1234567890ABCDEF";
    request.addHeader(LoginDiagnostics.HEADER, code);
    diagnostics.doFilter(request, new MockHttpServletResponse(), (incoming, outgoing) -> {});
    assertThat(diagnostics.find(code)).isNull();
  }
}
