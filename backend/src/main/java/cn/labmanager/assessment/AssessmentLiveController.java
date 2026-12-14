package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import cn.labmanager.security.AccessControl;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
class AssessmentLiveController {
  private final AssessmentLiveUpdates updates;
  private final AccessControl access;

  AssessmentLiveController(AssessmentLiveUpdates updates, AccessControl access) {
    this.updates = updates;
    this.access = access;
  }

  @GetMapping(value = "/api/assessment/publications/{id}/monitor/events",
      produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public ResponseEntity<SseEmitter> monitor(@PathVariable long id, HttpServletRequest request) {
    return open(id, AssessmentLiveUpdates.Audience.MONITOR, request);
  }

  @GetMapping(value = "/api/student-assessment/publications/{id}/leaderboard/events",
      produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public ResponseEntity<SseEmitter> ranking(@PathVariable long id, HttpServletRequest request) {
    return open(id, AssessmentLiveUpdates.Audience.RANKING, request);
  }

  private ResponseEntity<SseEmitter> open(
      long id, AssessmentLiveUpdates.Audience audience, HttpServletRequest request) {
    var user = access.user();
    var session = request.getSession(false);
    if (session == null) throw new BusinessException(HttpStatus.UNAUTHORIZED, "请先登录");
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .contentType(MediaType.TEXT_EVENT_STREAM).header("X-Accel-Buffering", "no")
        .body(updates.subscribe(id, audience, user.id(), session.getId()));
  }

  @ExceptionHandler(BusinessException.class)
  ResponseEntity<Void> unavailable(BusinessException error) {
    // EventSource acts on the status; there is no JSON body to negotiate for this endpoint.
    return ResponseEntity.status(error.getStatus()).cacheControl(CacheControl.noStore()).build();
  }

  @ExceptionHandler(IOException.class)
  void disconnected(HttpServletResponse response) {
    // The container reports a closed EventSource asynchronously. Do not append JSON to the stream.
    if (!response.isCommitted()) response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
  }
}
