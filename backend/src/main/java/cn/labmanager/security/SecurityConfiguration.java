package cn.labmanager.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

@Configuration
public class SecurityConfiguration {
  @Bean
  public PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder(12);
  }

  @Bean
  public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
    HttpSessionCsrfTokenRepository csrfRepository = new HttpSessionCsrfTokenRepository();
    csrfRepository.setHeaderName("X-CSRF-TOKEN");
    var trust = new AuthenticationTrustResolverImpl();
    http.csrf(
            csrf ->
                csrf.csrfTokenRepository(csrfRepository)
                    .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
        .authorizeHttpRequests(
            authorize ->
                authorize
                    .requestMatchers(
                        "/api/auth/csrf",
                        "/api/auth/session",
                        "/api/auth/login",
                        "/api/auth/student-login",
                        "/api/display/**",
                        "/api/health")
                    .permitAll()
                    .requestMatchers("/api/student-assessment/**")
                    .hasAuthority("ROLE_student")
                    .requestMatchers("/api/auth/me", "/api/auth/logout")
                    .authenticated()
                    .requestMatchers("/api/auth/password")
                    .hasAnyAuthority("ROLE_admin", "ROLE_teacher", "ROLE_password_change")
                    .requestMatchers("/api/assessment-media/**")
                    .hasAnyAuthority("ROLE_admin", "ROLE_teacher", "ROLE_student")
                    .requestMatchers("/api/**")
                    .hasAnyAuthority("ROLE_admin", "ROLE_teacher")
                    .anyRequest()
                    .authenticated())
        .exceptionHandling(
            errors ->
                errors
                    .authenticationEntryPoint(
                        (request, response, exception) -> requireLogin(response))
                    .accessDeniedHandler(
                        (request, response, exception) -> {
                          // CSRF is checked before authorization, including for expired sessions.
                          var authentication = SecurityContextHolder.getContext().getAuthentication();
                          if (exception instanceof CsrfException && protectedApi(request)) {
                            if (!trust.isAuthenticated(authentication)) {
                              requireLogin(response);
                            } else {
                              writeError(
                                  response,
                                  403,
                                  "{\"code\":\"INVALID_CSRF\",\"message\":\"页面校验已失效，请重新登录\"}");
                            }
                            return;
                          }
                          if (protectedApi(request)
                              && authentication != null
                              && authentication.getAuthorities().stream()
                                  .anyMatch(authority -> "ROLE_password_change".equals(authority.getAuthority()))) {
                            writeError(
                                response,
                                403,
                                "{\"code\":\"PASSWORD_CHANGE_REQUIRED\",\"message\":\"当前使用临时密码，需先修改密码。请刷新页面打开改密窗口。\"}");
                            return;
                          }
                          writeError(
                              response, 403, "{\"message\":\"权限不足或页面已过期，请刷新\"}");
                        }))
        .formLogin(form -> form.disable())
        .httpBasic(basic -> basic.disable())
        .logout(logout -> logout.disable());
    return http.build();
  }

  private static boolean protectedApi(HttpServletRequest request) {
    String path = request.getServletPath();
    return path.startsWith("/api/")
        && !path.equals("/api/auth/csrf")
        && !path.equals("/api/auth/session")
        && !path.equals("/api/auth/login")
        && !path.equals("/api/auth/student-login")
        && !path.startsWith("/api/display/")
        && !path.equals("/api/health");
  }

  private static void requireLogin(HttpServletResponse response) throws IOException {
    writeError(response, 401, "{\"message\":\"请先登录\"}");
  }

  private static void writeError(HttpServletResponse response, int status, String json)
      throws IOException {
    response.setStatus(status);
    response.setContentType("application/json;charset=UTF-8");
    response.getWriter().write(json);
  }
}
