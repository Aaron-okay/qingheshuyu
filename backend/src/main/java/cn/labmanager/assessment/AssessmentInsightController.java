package cn.labmanager.assessment;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/assessment/publications/{publicationId}/analysis")
class AssessmentInsightController {
  private final AssessmentInsightService insights;

  AssessmentInsightController(AssessmentInsightService insights) {
    this.insights = insights;
  }

  @GetMapping("/compare")
  public AssessmentInsightService.ClassComparison compare(
      @PathVariable long publicationId, @RequestParam(required = false) String attemptBasis) {
    return insights.compare(publicationId, attemptBasis);
  }

  @GetMapping("/students/{studentId}")
  public AssessmentInsightService.StudentFollowup followup(
      @PathVariable long publicationId, @PathVariable long studentId) {
    return insights.followup(publicationId, studentId);
  }
}
