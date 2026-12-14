package cn.labmanager.assessment;

import cn.labmanager.persistence.Database;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
class AssessmentRankingStore {
  // The version changes in the same MySQL transaction as the grade. A concurrent
  // reader can only populate its own version, never republish a previous score as current.
  static final String VERSION =
      "COALESCE((SELECT ranking.revision FROM assessment_leaderboard_versions ranking"
          + " WHERE ranking.publication_id=p.id),0) ranking_version";
  private final Database database;
  private final LeaderboardRedisCache redisCache;

  record RosterEntry(String id, String name) {}

  record Snapshot(List<PracticeClassRanking.Submission> ranked, List<RosterEntry> roster) {
    Snapshot {
      ranked = List.copyOf(ranked);
      roster = List.copyOf(roster);
    }
  }

  AssessmentRankingStore(Database database, LeaderboardRedisCache redisCache) {
    this.database = database;
    this.redisCache = redisCache;
  }

  Snapshot read(Object publicationId, Object version) {
    return redisCache.load(publicationId, version, () -> rebuild(publicationId));
  }

  private Snapshot rebuild(Object publicationId) {
    var rows =
        database.list(
            """
            SELECT roster.student_id,a.total_score,
                   (SELECT NULLIF(SUM(r.time_spent_milliseconds),0)
                    FROM account_answer_responses r WHERE r.attempt_id=a.id) active_milliseconds
            FROM assessment_publication_students roster
            JOIN assessment_attempt_links link
              ON link.publication_id=roster.publication_id AND link.student_id=roster.student_id
            JOIN account_answer_attempts a ON a.id=link.attempt_id AND a.status='submitted'
            WHERE roster.publication_id=? AND a.total_score IS NOT NULL
            """,
            publicationId);
    var ranked = PracticeClassRanking.bestSubmissions(
        rows.stream().map(row -> new PracticeClassRanking.Submission(
            row.get("student_id").toString(),
            ((Number) row.get("total_score")).intValue(),
            row.get("active_milliseconds") instanceof Number timing ? timing.longValue() : null))
            .toList());
    var roster = database.list(
        "SELECT student_id,name_snapshot FROM assessment_publication_students"
            + " WHERE publication_id=? ORDER BY student_id", publicationId).stream()
        .map(student -> new RosterEntry(student.get("student_id").toString(),
            student.get("name_snapshot").toString())).toList();
    return new Snapshot(ranked, roster);
  }

  static void changedByAttempt(Database database, Object attemptId) {
    var links = database.list(
        "SELECT publication_id FROM assessment_attempt_links WHERE attempt_id=?", attemptId);
    if (!links.isEmpty()) advanceVersion(database, links.get(0).get("publication_id"));
  }

  static void advanceVersion(Database database, Object publicationId) {
    database.execute(
        "INSERT INTO assessment_leaderboard_versions(publication_id,revision) VALUES(?,1)"
            + " ON DUPLICATE KEY UPDATE revision=revision+1", publicationId);
  }
}
