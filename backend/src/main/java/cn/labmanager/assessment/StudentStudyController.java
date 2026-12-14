package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/student-assessment")
public class StudentStudyController {
  private final StudentStudyService study;

  public StudentStudyController(StudentStudyService study) {
    this.study = study;
  }

  public record FavoriteRequest(@NotNull Boolean favorite) {}

  @GetMapping("/attempts/{attemptId}/study")
  public Object attemptStudy(@PathVariable long attemptId) {
    return study.attemptStudy(attemptId);
  }

  @PutMapping("/attempts/{attemptId}/favorites/{questionKey}")
  public Object favorite(
      @PathVariable long attemptId,
      @PathVariable String questionKey,
      @Valid @RequestBody FavoriteRequest body) {
    return study.setFavorite(attemptId, questionKey, body.favorite());
  }

  @PutMapping("/attempts/{attemptId}/drafts/{questionKey}")
  public void retiredDraftWrite() {
    // Old pages may still call this during release rollover; never accept or store the draft.
    throw new BusinessException(HttpStatus.GONE, "草稿已改为仅在当前标签页暂存，请刷新页面");
  }

  @GetMapping("/favorites")
  public Object favorites(
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "") String chapter,
      @RequestParam(defaultValue = "") String type) {
    return study.favorites(page, chapter, type);
  }

  @DeleteMapping("/favorites/{id}")
  public void removeFavorite(@PathVariable long id) {
    study.removeFavorite(id);
  }
}
