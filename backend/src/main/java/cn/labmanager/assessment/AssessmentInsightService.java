package cn.labmanager.assessment;

import static cn.labmanager.common.Values.id;

import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AssessmentInsightService {
  private static final int MINIMUM_CLASS_SAMPLE = 5;
  private static final int MAX_COMPARISON_CLASSES = 40;
  private static final int HISTORY_SCAN_LIMIT = 36;
  private static final int HISTORY_LIMIT = 10;
  private final Database database;
  private final AccessControl access;
  private final AnswerPaper paper;

  AssessmentInsightService(Database database, AccessControl access, AnswerPaper paper) {
    this.database = database;
    this.access = access;
    this.paper = paper;
  }

  record Topic(String chapter, String knowledge) {
    String label() {
      return !knowledge.isEmpty() ? knowledge : !chapter.isEmpty() ? chapter : "未标注";
    }
    boolean tagged() {
      return !chapter.isEmpty() || !knowledge.isEmpty();
    }
  }

  record TopicLabel(String label, String chapter, int questionCount) {}
  record TopicCounts(int correct, int wrong, int unanswered) {}
  record ClassRow(String publicationId, String className, int assigned, int submitted,
      Double averagePercent, List<TopicCounts> topics) {}
  record ClassComparison(String title, String attemptBasis, int minimumSample, boolean limited,
      List<TopicLabel> topics, List<ClassRow> classes) {}
  record RepeatedTopic(String label, String chapter, int tasks, int wrong) {}
  record Practice(String publicationId, String title, String purpose, String mode, String opensAt,
      String submittedAt, String status, String attemptId, Integer score, int maximumScore,
      Integer correct, Integer wrong, Integer unanswered, Integer stillWrong) {}
  record StudentFollowup(String name, String studentNo, String className, boolean matchedByTopic,
      List<Practice> history, List<RepeatedTopic> repeatedTopics) {}

  @Transactional(readOnly = true)
  public ClassComparison compare(long publicationId, String requestedBasis) {
    var anchor = anchor(publicationId);
    String basis = AssessmentAnalysisService.attemptBasis(anchor.get("mode"), requestedBasis);
    var questions = questions(anchor);
    var topics = new LinkedHashMap<Topic, Integer>();
    var questionPositions = new HashMap<String, Integer>();
    for (var question : questions) {
      var topic = topic(question);
      topics.merge(topic, 1, Integer::sum);
    }
    var topicIndices = new HashMap<Topic, Integer>();
    for (var topic : topics.keySet()) topicIndices.put(topic, topicIndices.size());
    for (var question : questions) questionPositions.put(question.id(), topicIndices.get(topic(question)));
    var questionById = new HashMap<String, AnswerPaper.Question>();
    questions.forEach(question -> questionById.put(question.id(), question));

    // A batch identifies a task; the frozen snapshot additionally excludes an independently changed paper.
    var peers = new LinkedHashMap<String, ClassAccumulator>();
    var classScope = access.classFilter("p.class_id");
    var matchingClasses = database.list("""
        SELECT p.id,c.name class_name
        FROM assessment_publications p JOIN classes c ON c.id=p.class_id
        JOIN assessment_publications source ON source.id=?
        WHERE c.status='active' AND %s AND (
          p.id=source.id OR (
            p.publication_batch_id=source.publication_batch_id AND p.mode=source.mode
            AND p.purpose=source.purpose AND p.maximum_score=source.maximum_score
            AND SHA2(CAST(p.paper_snapshot AS CHAR CHARACTER SET utf8mb4),256)
              =SHA2(CAST(source.paper_snapshot AS CHAR CHARACTER SET utf8mb4),256)))
        ORDER BY (p.id=source.id) DESC,c.name,p.id LIMIT %s
        """.formatted(classScope, MAX_COMPARISON_CLASSES + 1), publicationId);
    boolean limited = matchingClasses.size() > MAX_COMPARISON_CLASSES;
    for (var row : matchingClasses.subList(0, Math.min(matchingClasses.size(), MAX_COMPARISON_CLASSES))) {
      peers.put(text(row, "id"), new ClassAccumulator(text(row, "class_name"), topics.size()));
    }
    String direction = "first".equals(basis) ? "ASC" : "DESC";
    if (!peers.isEmpty()) {
      var rows = database.list("""
          SELECT roster.publication_id,roster.student_id,attempt.id attempt_id,attempt.total_score,
                 response.question_key,response.response,response.is_correct
          FROM assessment_publication_students roster
          LEFT JOIN account_answer_attempts attempt ON attempt.id=(
            SELECT selected.attempt_id FROM assessment_attempt_links selected
            JOIN account_answer_attempts candidate ON candidate.id=selected.attempt_id
            WHERE selected.publication_id=roster.publication_id AND selected.student_id=roster.student_id
              AND candidate.status='submitted'
            ORDER BY COALESCE(candidate.submitted_at,candidate.started_at) %1$s,candidate.id %1$s LIMIT 1)
          LEFT JOIN account_answer_responses response ON response.attempt_id=attempt.id
            AND response.response IS NOT NULL
          WHERE roster.publication_id IN (%2$s)
          """.formatted(direction, slots(peers.size())), numericIds(peers.keySet()));
      for (var row : rows) {
        var group = peers.get(text(row, "publication_id"));
        String studentId = text(row, "student_id");
        group.assigned.add(studentId);
        if (row.get("attempt_id") == null || row.get("total_score") == null) continue;
        if (group.submitted.add(studentId)) group.score += number(row, "total_score");
        var question = questionById.get(text(row, "question_key"));
        if (question == null) continue;
        var answer = paper.parseResponse(row.get("response"));
        if (answer == null || answer.isNull()) continue;
        int topic = questionPositions.get(question.id());
        if (new AssessmentAnalysisService.RecordedAnswer(answer, row.get("is_correct")).isCorrect(question)) group.correct[topic]++;
        else group.wrong[topic]++;
      }
    }
    int maximum = number(anchor, "maximum_score");
    var topicLabels = topics.entrySet().stream()
        .map(entry -> new TopicLabel(entry.getKey().label(), chartChapter(entry.getKey()), entry.getValue()))
        .toList();
    var classes = peers.entrySet().stream()
        .map(entry -> entry.getValue().summary(entry.getKey(), maximum, topicLabels))
        .toList();
    return new ClassComparison(text(anchor, "title"), basis, MINIMUM_CLASS_SAMPLE, limited, topicLabels, classes);
  }

  @Transactional(readOnly = true)
  public StudentFollowup followup(long publicationId, long studentId) {
    var anchor = anchor(publicationId);
    var student = database.one("""
        SELECT name_snapshot,student_no_snapshot FROM assessment_publication_students
        WHERE publication_id=? AND student_id=?
        """, publicationId, studentId);
    long classId = id(anchor.get("class_id"));
    var focus = questions(anchor).stream().map(AssessmentInsightService::topic).filter(Topic::tagged).toList();
    String parentId = text(anchor, "source_publication_id");
    long parent = parentId.isEmpty() ? publicationId : id(parentId);
    var candidates = database.list("""
        SELECT p.id,p.title,p.mode,p.purpose,p.opens_at,p.paper_snapshot,p.maximum_score,
               p.source_publication_id,completed.id attempt_id,completed.total_score,
               completed.submitted_at,last_attempt.status last_status
        FROM assessment_publication_students roster JOIN assessment_publications p ON p.id=roster.publication_id
        LEFT JOIN account_answer_attempts completed ON completed.id=(
          SELECT selected.attempt_id FROM assessment_attempt_links selected
          JOIN account_answer_attempts candidate ON candidate.id=selected.attempt_id AND candidate.status='submitted'
          WHERE selected.publication_id=p.id AND selected.student_id=roster.student_id
          ORDER BY COALESCE(candidate.submitted_at,candidate.started_at) DESC,candidate.id DESC LIMIT 1)
        LEFT JOIN account_answer_attempts last_attempt ON last_attempt.id=(
          SELECT MAX(link.attempt_id) FROM assessment_attempt_links link
          WHERE link.publication_id=p.id AND link.student_id=roster.student_id)
        WHERE roster.student_id=? AND p.class_id=? AND p.opens_at<=UTC_TIMESTAMP(3)
          AND (p.mode='practice' OR p.id IN (?,?))
        ORDER BY (p.id IN (?,?)) DESC,p.opens_at DESC,p.id DESC LIMIT %s
        """.formatted(HISTORY_SCAN_LIMIT), studentId, classId, publicationId, parent, publicationId, parent);
    var relevant = new ArrayList<HistoryEntry>();
    for (var row : candidates) {
      var questions = questions(row);
      boolean direct = id(row.get("id")) == publicationId || id(row.get("id")) == parent
          || Long.toString(parent).equals(text(row, "source_publication_id"));
      if (direct || focus.isEmpty() || questions.stream().map(AssessmentInsightService::topic)
          .anyMatch(related -> focus.stream().anyMatch(target -> matchesTopic(target, related)))) {
        relevant.add(new HistoryEntry(row, questions));
        if (relevant.size() == HISTORY_LIMIT) break;
      }
    }
    relevant.sort(Comparator.comparing((HistoryEntry entry) -> text(entry.row, "opens_at")).reversed()
        .thenComparing(Comparator.comparingLong((HistoryEntry entry) -> id(entry.row.get("id"))).reversed()));

    var baseline = baselines(relevant, classId, studentId);
    var attemptIds = new LinkedHashSet<>(baseline.values());
    for (var entry : relevant) {
      if (entry.row.get("attempt_id") != null) attemptIds.add(text(entry.row, "attempt_id"));
    }
    var responseByAttempt = responses(attemptIds);
    var history = new ArrayList<Practice>();
    var repeatTopics = new LinkedHashMap<Topic, TopicFrequency>();
    for (var entry : relevant) {
      var row = entry.row;
      String publication = text(row, "id");
      String attempt = text(row, "attempt_id");
      String purpose = text(row, "purpose");
      boolean correction = "correction".equals(purpose);
      var answers = responseByAttempt.getOrDefault(attempt, Map.of());
      String beforeId = baseline.get(publication);
      var before = beforeId == null ? Map.<String,AssessmentAnalysisService.RecordedAnswer>of() : responseByAttempt.getOrDefault(beforeId, Map.of());
      int correct = 0, wrong = 0, unanswered = 0, stillWrong = 0;
      boolean graded = row.get("total_score") != null;
      if (graded && !attempt.isEmpty()) {
        for (var question : entry.questions) {
          var answer = answers.get(question.id());
          if (answer == null || answer.response() == null || answer.response().isNull()) {
            unanswered++;
          } else if (answer.isCorrect(question)) {
            correct++;
          } else {
            wrong++;
            var topic = topic(question);
            if (!correction && topic.tagged()) {
              var totals = repeatTopics.computeIfAbsent(topic, ignored -> new TopicFrequency());
              totals.publications.add(publication);
              totals.wrong++;
            }
            var previous = before.get(question.id());
            if (previous != null && !previous.isCorrect(question)) stillWrong++;
          }
        }
      }
      String status = attempt.isEmpty() ? text(row, "last_status") : graded ? "submitted" : "grading_pending";
      if (status.isEmpty()) status = "not_started";
      boolean submitted = !attempt.isEmpty() && graded;
      history.add(new Practice(publication, text(row, "title"), purpose, text(row, "mode"),
          text(row, "opens_at"), nullableText(row, "submitted_at"), status, nullableText(row, "attempt_id"),
          submitted ? number(row, "total_score") : null, number(row, "maximum_score"),
          submitted ? correct : null, submitted ? wrong : null, submitted ? unanswered : null,
          submitted && correction && beforeId != null ? stillWrong : null));
    }
    var repeated = repeatTopics.entrySet().stream()
        .filter(entry -> entry.getValue().publications.size() >= 2)
        .map(entry -> new RepeatedTopic(entry.getKey().label(), chartChapter(entry.getKey()),
            entry.getValue().publications.size(), entry.getValue().wrong))
        .sorted(Comparator.comparing(RepeatedTopic::tasks).reversed()
            .thenComparing(Comparator.comparing(RepeatedTopic::wrong).reversed()))
        .limit(6).toList();
    return new StudentFollowup(text(student, "name_snapshot"), text(student, "student_no_snapshot"),
        text(anchor, "class_name"), !focus.isEmpty(), history, repeated);
  }

  private Map<String, String> baselines(List<HistoryEntry> entries, long classId, long studentId) {
    var corrections = entries.stream().map(HistoryEntry::row)
        .filter(row -> "correction".equals(row.get("purpose")) && row.get("attempt_id") != null)
        .map(row -> text(row, "id")).toList();
    if (corrections.isEmpty()) return Map.of();
    var params = new ArrayList<Object>();
    params.add(studentId);
    params.add(classId);
    params.addAll(Arrays.asList(numericIds(corrections)));
    var result = new HashMap<String, String>();
    for (var row : database.list("""
        SELECT derived.id,(
          SELECT candidate.id FROM assessment_attempt_links link
          JOIN account_answer_attempts candidate ON candidate.id=link.attempt_id
          WHERE link.publication_id=source.id AND link.student_id=? AND candidate.status='submitted'
            AND candidate.submitted_at<=derived.created_at
          ORDER BY candidate.submitted_at DESC,candidate.id DESC LIMIT 1) attempt_id
        FROM assessment_publications derived JOIN assessment_publications source
          ON source.id=derived.source_publication_id AND source.class_id=derived.class_id
        WHERE derived.class_id=? AND derived.id IN (%s)
        """.formatted(slots(corrections.size())), params.toArray())) {
      if (row.get("attempt_id") != null) result.put(text(row, "id"), text(row, "attempt_id"));
    }
    return result;
  }

  private Map<String, Map<String, AssessmentAnalysisService.RecordedAnswer>> responses(Set<String> ids) {
    var result = new HashMap<String, Map<String, AssessmentAnalysisService.RecordedAnswer>>();
    if (ids.isEmpty()) return result;
    for (var row : database.list("""
        SELECT attempt_id,question_key,response,is_correct FROM account_answer_responses
        WHERE attempt_id IN (%s) AND response IS NOT NULL
        """.formatted(slots(ids.size())), numericIds(ids))) {
      result.computeIfAbsent(text(row, "attempt_id"), ignored -> new HashMap<>())
          .put(text(row, "question_key"),
              new AssessmentAnalysisService.RecordedAnswer(paper.parseResponse(row.get("response")), row.get("is_correct")));
    }
    return result;
  }

  private Map<String, Object> anchor(long publicationId) {
    var publication = database.one("""
        SELECT p.id,p.class_id,p.title,p.mode,p.paper_snapshot,p.maximum_score,
               p.source_publication_id,c.name class_name
        FROM assessment_publications p JOIN classes c ON c.id=p.class_id WHERE p.id=?
        """, publicationId);
    access.classAccess(id(publication.get("class_id")));
    return publication;
  }

  private List<AnswerPaper.Question> questions(Map<String, Object> row) {
    return paper.fromSnapshot(row.get("paper_snapshot"));
  }

  private static Topic topic(AnswerPaper.Question question) {
    return new Topic(Objects.toString(question.chapter(), "").strip(), Objects.toString(question.knowledge(), "").strip());
  }

  static boolean matchesTopic(Topic left, Topic right) {
    return (!left.chapter.isEmpty() && left.chapter.equals(right.chapter))
        || (!left.knowledge.isEmpty() && left.knowledge.equals(right.knowledge)
            && (left.chapter.isEmpty() || right.chapter.isEmpty()));
  }

  private static String chartChapter(Topic topic) {
    return topic.knowledge.isEmpty() || topic.knowledge.equals(topic.chapter) ? "" : topic.chapter;
  }

  private static String text(Map<String, Object> row, String key) {
    return Objects.toString(row.get(key), "");
  }

  private static String nullableText(Map<String, Object> row, String key) {
    return Objects.toString(row.get(key), null);
  }

  private static int number(Map<String, Object> row, String key) {
    return row.get(key) instanceof Number value ? value.intValue() : 0;
  }

  private static String slots(int size) {
    return String.join(",", Collections.nCopies(size, "?"));
  }

  private static Object[] numericIds(Collection<String> ids) {
    return ids.stream().map(Long::valueOf).toArray();
  }

  private record HistoryEntry(Map<String, Object> row, List<AnswerPaper.Question> questions) {}

  private static final class TopicFrequency {
    final Set<String> publications = new HashSet<>();
    int wrong;
  }

  private static final class ClassAccumulator {
    final String name;
    final Set<String> assigned = new HashSet<>();
    final Set<String> submitted = new HashSet<>();
    final int[] correct;
    final int[] wrong;
    long score;

    ClassAccumulator(String name, int topics) {
      this.name = name;
      this.correct = new int[topics];
      this.wrong = new int[topics];
    }

    ClassRow summary(String publication, int maximum, List<TopicLabel> labels) {
      int count = submitted.size();
      if (count < MINIMUM_CLASS_SAMPLE)
        return new ClassRow(publication, name, assigned.size(), count, null, List.of());
      var topics = new ArrayList<TopicCounts>();
      for (int index = 0; index < labels.size(); index++) {
        int unanswered = labels.get(index).questionCount() * count - correct[index] - wrong[index];
        topics.add(new TopicCounts(correct[index], wrong[index], unanswered));
      }
      return new ClassRow(publication, name, assigned.size(), count,
          maximum == 0 ? null : score * 100.0 / maximum / count, topics);
    }
  }
}
