package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class AssessmentLeaderboardService {
  // These predicates are shared by the student navigation and the direct API.
  static final String RELEASED =
      "(p.purpose='regular' AND p.leaderboard_enabled=1 AND "
          + StudentAssessmentResults.SCORES_AVAILABLE
          + ")";
  static final String MEMBERSHIP =
      """
      (c.status='active' AND EXISTS (
        SELECT 1 FROM class_enrollments enrollment WHERE enrollment.class_id=p.class_id
        AND enrollment.student_id=u.student_id AND enrollment.left_at IS NULL))
      """
          .strip();
  static final String SUBMITTED =
      """
EXISTS (
  SELECT 1 FROM assessment_attempt_links eligible
  JOIN account_answer_attempts answer ON answer.id=eligible.attempt_id
  WHERE eligible.publication_id=p.id AND eligible.student_id=u.student_id
    AND answer.owner_id=u.id AND answer.status='submitted' AND answer.total_score IS NOT NULL)
"""
          .strip();

  private final Database database;
  private final AccessControl access;
  private final AssessmentRankingStore rankings;
  private final AssessmentLiveUpdates live;

  AssessmentLeaderboardService(
      Database database, AccessControl access, AssessmentRankingStore rankings, AssessmentLiveUpdates live) {
    this.database = database;
    this.access = access;
    this.rankings = rankings;
    this.live = live;
  }

  @Transactional
  public void configure(long publicationId, Map<String, Object> body) {
    if (!(body.get("enabled") instanceof Boolean enabled))
      throw new BusinessException("请选择是否开放练习榜");
    var publication =
        database.one(
            "SELECT class_id,mode,purpose,practice_feedback FROM assessment_publications WHERE id=?"
                + " FOR UPDATE",
            publicationId);
    access.classAccess(Long.parseLong(publication.get("class_id").toString()));
    if (!"regular".equals(publication.get("purpose")))
      throw new BusinessException("只有普通练习和考试可开放实名榜单");
    if (enabled && !PracticeFeedback.forPublication(publication).showsScore())
      throw new BusinessException("请先将交卷反馈设为显示成绩");
    database.execute(
        "UPDATE assessment_publications SET leaderboard_enabled=? WHERE id=?",
        enabled,
        publicationId);
    access.audit(
        enabled ? "enable_assessment_leaderboard" : "disable_assessment_leaderboard",
        "assessment_publication",
        publicationId);
    live.changed(publicationId, true, true);
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Map<String, Object> read(long publicationId) {
    long actor = access.user().id();
    var publication =
        database.one(
            """
            SELECT p.title,c.name class_name,p.maximum_score,u.student_id,
                   CASE WHEN %s AND %s THEN 1 ELSE 0 END visible, %s
            FROM assessment_publications p
            JOIN classes c ON c.id=p.class_id
            JOIN assessment_publication_students selected ON selected.publication_id=p.id
            JOIN users u ON u.student_id=selected.student_id
            WHERE p.id=? AND u.id=? AND %s
            """
                .formatted(RELEASED, SUBMITTED, AssessmentRankingStore.VERSION, MEMBERSHIP),
            publicationId,
            actor);
    if (!ExamRelease.truth(publication.get("visible")))
      throw new BusinessException(HttpStatus.FORBIDDEN, "榜单未开放，或这次测评尚未交卷");
    String ownId = publication.get("student_id").toString();
    var snapshot = rankings.read(publicationId, publication.get("ranking_version"));
    var ranked = snapshot.ranked();
    var placements = PracticeClassRanking.placements(ranked);
    var aliases = new HashMap<String, Map<String, Object>>();
    int index = 0;
    for (var student : snapshot.roster()) {
      aliases.put(
          student.id(),
          fields("key", "r" + ++index, "name", student.name()));
    }
    var rows = new ArrayList<Map<String, Object>>();
    int ownIndex = -1;
    for (int order = 0; order < ranked.size(); order++) {
      var submission = ranked.get(order);
      var placement = placements.get(order);
      var alias = aliases.get(submission.studentId());
      boolean mine = ownId.equals(submission.studentId());
      if (mine) ownIndex = order;
      rows.add(
          fields(
              "key",
              alias.get("key"),
              "name",
              alias.get("name"),
              "position",
              placement.position(),
              "score",
              submission.score(),
              "shared",
              placement.shared(),
              "mine",
              mine));
    }
    if (ownIndex < 0) throw new BusinessException(HttpStatus.FORBIDDEN, "本次测评尚无可用于排名的交卷成绩");
    var own = ranked.get(ownIndex);
    var rivals = new ArrayList<Map<String, Object>>();
    addRival(rivals, ranked, ownIndex - 1, own, aliases, "before");
    addRival(rivals, ranked, ownIndex + 1, own, aliases, "after");
    return fields(
        "title",
        publication.get("title"),
        "className",
        publication.get("class_name"),
        "maximumScore",
        publication.get("maximum_score"),
        "ownTime",
        own.activeMilliseconds(),
        "rows",
        rows,
        "rivals",
        rivals);
  }

  private void addRival(
      List<Map<String, Object>> rivals,
      List<PracticeClassRanking.Submission> ranked,
      int index,
      PracticeClassRanking.Submission own,
      Map<String, Map<String, Object>> aliases,
      String relation) {
    if (index < 0 || index >= ranked.size()) return;
    var other = ranked.get(index);
    int points = Math.abs(other.score() - own.score());
    if (points > 2) return;
    Long timeDelta =
        points == 0 && own.activeMilliseconds() != null && other.activeMilliseconds() != null
            ? other.activeMilliseconds() - own.activeMilliseconds()
            : null;
    rivals.add(
        fields(
            "key",
            aliases.get(other.studentId()).get("key"),
            "relation",
            relation,
            "points",
            points,
            "timeDelta",
            timeDelta));
  }
}
