package cn.labmanager.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class LoginDiagnostics extends OncePerRequestFilter {
  static final String HEADER = "X-Login-Trace";
  private static final Pattern CODE = Pattern.compile("L-[0-9A-F]{16}");
  private static final Duration RETENTION = Duration.ofHours(1);
  private static final int MAX_ENTRIES = 5000;
  private final Map<String, Receipt> recent = new LinkedHashMap<>();

  public record Receipt(String entrance, int status, Instant receivedAt) {}

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
      FilterChain chain) throws ServletException, IOException {
    String path = request.getServletPath();
    String code = request.getHeader(HEADER);
    if (!"POST".equals(request.getMethod()) || !valid(code)
        || !("/api/auth/login".equals(path)
            || "/api/auth/student-login".equals(path)
            || "/api/auth/session".equals(path))) {
      chain.doFilter(request, response);
      return;
    }
    Instant receivedAt = Instant.now();
    response.setHeader(HEADER, code);
    int status = 500;
    try {
      chain.doFilter(request, response);
      status = response.getStatus();
    } finally {
      // Login troubleshooting must not log credentials or write one database row per public request.
      String entrance = path.endsWith("/session") ? "unified" : path.endsWith("/student-login") ? "student" : "teacher";
      remember(code, new Receipt(entrance, status, receivedAt));
    }
  }

  public static boolean valid(String code) {
    return code != null && CODE.matcher(code).matches();
  }

  private synchronized void remember(String code, Receipt receipt) {
    purge();
    recent.remove(code);
    recent.put(code, receipt);
    if (recent.size() > MAX_ENTRIES) recent.remove(recent.keySet().iterator().next());
  }

  private void purge() {
    Instant boundary = Instant.now().minus(RETENTION);
    var iterator = recent.values().iterator();
    while (iterator.hasNext() && iterator.next().receivedAt().isBefore(boundary)) iterator.remove();
  }

  public synchronized Receipt find(String code) {
    purge();
    var receipt = recent.get(code.toUpperCase(Locale.ROOT));
    return receipt != null && receipt.receivedAt().isAfter(Instant.now().minus(RETENTION)) ? receipt : null;
  }
}
