package cn.labmanager.assessment;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

final class PracticeClassRanking {
  private static final Comparator<Submission> RANK_ORDER =
      Comparator.comparingInt(Submission::score)
          .reversed()
          .thenComparing(Submission::activeMilliseconds, Comparator.nullsLast(Long::compareTo));

  record Submission(String studentId, int score, Long activeMilliseconds) {}

  record Placement(int position, int participants, boolean shared, Submission best) {}

  private PracticeClassRanking() {}

  static List<Submission> bestSubmissions(List<Submission> submissions) {
    var bestByStudent = new HashMap<String, Submission>();
    for (var submission : submissions) {
      bestByStudent.merge(
          submission.studentId(),
          submission,
          (current, candidate) ->
              RANK_ORDER.compare(current, candidate) <= 0 ? current : candidate);
    }
    var ranked = new ArrayList<>(bestByStudent.values());
    ranked.sort(RANK_ORDER.thenComparing(Submission::studentId));
    return ranked;
  }

  static Placement placement(List<Submission> ranked, String studentId) {
    int position = 0;
    for (int index = 0; index < ranked.size(); index++) {
      var submission = ranked.get(index);
      boolean sameAsPrevious =
          index > 0 && RANK_ORDER.compare(ranked.get(index - 1), submission) == 0;
      if (!sameAsPrevious) position = index + 1;
      if (submission.studentId().equals(studentId)) {
        boolean sameAsNext =
            index + 1 < ranked.size() && RANK_ORDER.compare(submission, ranked.get(index + 1)) == 0;
        return new Placement(position, ranked.size(), sameAsPrevious || sameAsNext, submission);
      }
    }
    return null;
  }

  static List<Placement> placements(List<Submission> ranked) {
    var placements = new ArrayList<Placement>(ranked.size());
    int position = 0;
    for (int index = 0; index < ranked.size(); index++) {
      var submission = ranked.get(index);
      boolean tiesPrevious = index > 0 && RANK_ORDER.compare(ranked.get(index - 1), submission) == 0;
      boolean tiesNext = index + 1 < ranked.size() && RANK_ORDER.compare(submission, ranked.get(index + 1)) == 0;
      if (!tiesPrevious) position = index + 1;
      placements.add(new Placement(position, ranked.size(), tiesPrevious || tiesNext, submission));
    }
    return placements;
  }
}
