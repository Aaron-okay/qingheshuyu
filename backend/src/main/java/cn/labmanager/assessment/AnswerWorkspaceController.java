package cn.labmanager.assessment;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.Map;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/answer-workspace/attempts")
public class AnswerWorkspaceController {
  private final AnswerWorkspaceService service;

  public AnswerWorkspaceController(AnswerWorkspaceService service) {
    this.service = service;
  }

  public record StartRequest(@NotBlank @Pattern(regexp = "practice|exam") String mode) {}

  public record SaveRequest(
      @Min(0) long revision,
      JsonNode response,
      @NotNull Boolean marked,
      Boolean checked,
      @Size(max = 16) List<@NotBlank @Size(max = 80) String> excludedOptionIds) {}

  public record ActionRequest(
      @Min(0) long revision,
      @NotBlank @Pattern(regexp = "pause|resume|submit|restart") String action) {}

  public record TimingRequest(
      @NotBlank @Pattern(regexp = "[0-9a-f]{32}") String clientId,
      @Size(min = 1, max = 80) String questionId,
      boolean startFresh) {}

  public record DiscardRequest(
      @Min(0) Long revision, @Pattern(regexp = "[0-9a-f]{32}") String clientId) {}

  @PostMapping
  public Map<String, Object> open(@Valid @RequestBody StartRequest body) {
    return service.open(body.mode());
  }

  @GetMapping("/{id}")
  public Map<String, Object> read(@PathVariable long id) {
    return service.read(id);
  }

  @PutMapping("/{id}/answers/{questionId}")
  public Map<String, Object> save(
      @PathVariable long id,
      @PathVariable String questionId,
      @Valid @RequestBody SaveRequest body) {
    return service.save(
        id,
        questionId,
        body.revision(),
        body.response(),
        body.marked(),
        Boolean.TRUE.equals(body.checked()),
        body.excludedOptionIds());
  }

  @PostMapping("/{id}/actions")
  public Map<String, Object> act(@PathVariable long id, @Valid @RequestBody ActionRequest body) {
    return service.act(id, body.revision(), body.action());
  }

  @PutMapping("/{id}/timing")
  public Object timing(@PathVariable long id, @Valid @RequestBody TimingRequest body) {
    return service.trackQuestion(id, body.clientId(), body.questionId(), body.startFresh());
  }

  @PostMapping("/{id}/discard")
  public void discard(
      @PathVariable long id, @Valid @RequestBody(required = false) DiscardRequest body) {
    service.discard(
        id, body == null ? null : body.revision(), body == null ? null : body.clientId());
  }
}

@Component
class AnswerDeadlineScheduler {
  private final AnswerWorkspaceService service;

  AnswerDeadlineScheduler(AnswerWorkspaceService service) {
    this.service = service;
  }

  @Scheduled(fixedDelay = 15000, initialDelay = 15000)
  public void closeExpiredAttempts() {
    service.closeExpiredAttempts();
  }
}
