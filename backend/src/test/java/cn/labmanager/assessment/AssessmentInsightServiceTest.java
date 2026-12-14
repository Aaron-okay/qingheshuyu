package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class AssessmentInsightServiceTest {
  @Test
  void matchesRelatedChaptersAndDoesNotConflateSameLabelsInDifferentChapters() {
    var files = new AssessmentInsightService.Topic("文件管理", "基础操作");
    assertTrue(AssessmentInsightService.matchesTopic(
        files, new AssessmentInsightService.Topic("文件管理", "备份")));
    assertFalse(AssessmentInsightService.matchesTopic(
        files, new AssessmentInsightService.Topic("电子表格", "基础操作")));
    assertTrue(AssessmentInsightService.matchesTopic(
        files, new AssessmentInsightService.Topic("", "基础操作")));
    assertFalse(AssessmentInsightService.matchesTopic(
        files, new AssessmentInsightService.Topic("", "")));
  }
}
