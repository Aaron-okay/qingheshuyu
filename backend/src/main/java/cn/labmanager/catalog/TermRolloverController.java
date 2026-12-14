package cn.labmanager.catalog;

import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/terms/rollover")
public class TermRolloverController {
  private final TermRolloverService service;

  TermRolloverController(TermRolloverService service) {
    this.service = service;
  }

  @PostMapping("/preview")
  public TermRolloverService.Preview preview(@RequestBody Map<String, Object> body) {
    return service.preview(body);
  }

  @PostMapping("/apply")
  public Map<String, Object> apply(@RequestBody Map<String, Object> body) {
    return service.apply(body);
  }
}
