package cn.labmanager.assessment;

import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/assessment")
class ClassLectureReviewController {
  private final ClassLectureReviewService review;

  ClassLectureReviewController(ClassLectureReviewService review) {
    this.review = review;
  }

  @GetMapping("/classes/{classId}/lecture-review")
  public ResponseEntity<ClassLectureReviewService.Overview> overview(@PathVariable long classId) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(review.overview(classId));
  }

  @GetMapping("/publications/{sourceId}/lecture-question")
  public ResponseEntity<ClassLectureReviewService.Original> original(
      @PathVariable long sourceId, @RequestParam String questionId) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(review.original(sourceId, questionId));
  }

  @PutMapping("/publications/{sourceId}/lecture-draft/questions")
  public ClassLectureReviewService.Draft question(@PathVariable long sourceId, @RequestBody Map<String, Object> body) {
    return review.setQuestion(sourceId, body);
  }

  @PostMapping("/publications/{sourceId}/lecture-draft/publish")
  public Map<String, Object> publish(@PathVariable long sourceId, @RequestBody Map<String, Object> body) {
    return review.publish(sourceId, body);
  }
}
