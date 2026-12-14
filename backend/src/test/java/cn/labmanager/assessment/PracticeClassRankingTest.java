package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class PracticeClassRankingTest {
  @Test
  void onlyHighestScoreCountsAndTheFastestAttemptWinsTheSameScore() {
    var ranked =
        PracticeClassRanking.bestSubmissions(
            List.of(
                new PracticeClassRanking.Submission("me", 95, 60_000L),
                new PracticeClassRanking.Submission("me", 60, 1_000L),
                new PracticeClassRanking.Submission("me", 95, 42_000L),
                new PracticeClassRanking.Submission("other", 95, 55_000L),
                new PracticeClassRanking.Submission("third", 92, 20_000L),
                new PracticeClassRanking.Submission("third", 98, 80_000L)));

    var placement = PracticeClassRanking.placement(ranked, "me");
    assertEquals(3, placement.participants());
    assertEquals(2, placement.position());
    assertEquals(95, placement.best().score());
    assertEquals(42_000L, placement.best().activeMilliseconds());
    assertFalse(placement.shared());
  }

  @Test
  void exactTiesShareAPlacementAndUntimedAttemptsDoNotBeatRecordedTime() {
    var ranked =
        PracticeClassRanking.bestSubmissions(
            List.of(
                new PracticeClassRanking.Submission("first", 90, 32_000L),
                new PracticeClassRanking.Submission("second", 90, 32_000L),
                new PracticeClassRanking.Submission("third", 90, null),
                new PracticeClassRanking.Submission("fourth", 89, 30_000L)));

    assertEquals(1, PracticeClassRanking.placement(ranked, "first").position());
    assertTrue(PracticeClassRanking.placement(ranked, "second").shared());
    assertEquals(3, PracticeClassRanking.placement(ranked, "third").position());
    assertEquals(4, PracticeClassRanking.placement(ranked, "fourth").position());
    assertNull(PracticeClassRanking.placement(ranked, "absent"));
  }
}
