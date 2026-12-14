package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;

import cn.labmanager.common.BusinessException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GradeThresholdsTest {
  @Test
  void validatesCustomThresholdsAndDefaults() {
    assertEquals(new GradeThresholds(60, 80, 100), GradeThresholds.fromRequest(Map.of()));
    assertEquals(new GradeThresholds(55, 75, 95),
        GradeThresholds.fromRequest(Map.of("gradeThresholds", Map.of("pass", 55, "excellent", 75, "top", 95))));
    assertThrows(BusinessException.class,
        () -> GradeThresholds.fromRequest(Map.of("gradeThresholds", Map.of("pass", 55, "excellent", 55, "top", 95))));
    assertThrows(BusinessException.class,
        () -> GradeThresholds.fromRequest(Map.of("gradeThresholds", Map.of("pass", 55.5, "excellent", 75, "top", 95))));
  }
}
