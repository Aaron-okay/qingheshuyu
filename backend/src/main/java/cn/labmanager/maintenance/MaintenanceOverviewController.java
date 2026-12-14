package cn.labmanager.maintenance;

import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/maintenance")
public class MaintenanceOverviewController {
  private final RuntimeStatusService runtime;
  private final OperationAuditService operations;

  public MaintenanceOverviewController(RuntimeStatusService runtime, OperationAuditService operations) {
    this.runtime = runtime;
    this.operations = operations;
  }

  @GetMapping("/runtime")
  public ResponseEntity<Map<String, Object>> runtime() {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(runtime.status());
  }

  @GetMapping("/operations")
  public ResponseEntity<OperationAuditService.Page> operations(
      @RequestParam(defaultValue = "all") String category,
      @RequestParam(defaultValue = "30") int days,
      @RequestParam(required = false) String beforeId) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(operations.list(category, days, beforeId));
  }
}
