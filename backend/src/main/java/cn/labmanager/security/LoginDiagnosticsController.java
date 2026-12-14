package cn.labmanager.security;

import cn.labmanager.common.BusinessException;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class LoginDiagnosticsController {
  private final LoginDiagnostics diagnostics;
  private final AccessControl access;

  public LoginDiagnosticsController(LoginDiagnostics diagnostics, AccessControl access) {
    this.diagnostics = diagnostics;
    this.access = access;
  }

  @GetMapping("/api/auth/login-diagnostics/{code}")
  public ResponseEntity<Map<String, Object>> lookup(@PathVariable String code) {
    access.administrator();
    String normalized = code.toUpperCase(Locale.ROOT);
    if (!LoginDiagnostics.valid(normalized)) throw new BusinessException("排查编号格式不正确");
    var receipt = diagnostics.find(normalized);
    Map<String, Object> result = receipt == null ? Map.of("found", false)
        : Map.of("found", true, "entrance", receipt.entrance(), "status", receipt.status(),
            "receivedAt", receipt.receivedAt());
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
  }
}
