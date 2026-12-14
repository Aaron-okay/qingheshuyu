package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;

import cn.labmanager.common.BusinessException;
import java.util.*;
import org.junit.jupiter.api.Test;

class SmartPaperQuotaTest {
  @Test
  void reservesDifficultyMatchesForAnUnrestrictedBank() {
    var plan = SmartPaperQuota.read(Map.of("count", 2, "points", 7, "rules", List.of(
        Map.of("chapter", "", "type", "single", "count", 1, "points", 4, "difficulty", 5),
        Map.of("chapter", "网络", "type", "single", "count", 1, "points", 3))));
    var hard = new SmartPaperQuota.Candidate("1", "网络", "single", 5, 99);
    var flexible = new SmartPaperQuota.Candidate("2", "网络", "single", 1, 99);
    assertEquals(Map.of("1", 4, "2", 3), SmartPaperQuota.assign(plan, List.of(hard, flexible), new Random(8), false));
    assertTrue(assertThrows(BusinessException.class, () ->
        SmartPaperQuota.assign(plan, List.of(hard), new Random(8), false)).getMessage().contains("还差 1 题"));
  }

  @Test
  void rejectsWrongTotalsAndSwappedPointAllocations() {
    var rows = List.of(
        Map.of("chapter", "网络", "type", "single", "count", 1, "points", 4),
        Map.of("chapter", "数据", "type", "single", "count", 1, "points", 3));
    assertThrows(BusinessException.class, () -> SmartPaperQuota.read(Map.of("count", 3, "points", 7, "rules", rows)));
    assertThrows(BusinessException.class, () -> SmartPaperQuota.read(Map.of("count", 2, "points", 6, "rules", rows)));
    var plan = SmartPaperQuota.read(Map.of("count", 2, "points", 7, "rules", rows));
    assertThrows(BusinessException.class, () -> SmartPaperQuota.verify(plan, List.of(
        new SmartPaperQuota.Candidate("1", "网络", "single", 1, 3),
        new SmartPaperQuota.Candidate("2", "数据", "single", 1, 4))));
  }
}
