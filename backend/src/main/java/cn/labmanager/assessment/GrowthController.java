package cn.labmanager.assessment;

import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.util.*;
import org.springframework.http.*;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

@RestController
class GrowthController {
  private final Database db;
  private final AccessControl access;
  private final AnswerPaper paper;
  GrowthController(Database db, AccessControl access, AnswerPaper paper){
    this.db=db; this.access=access; this.paper=paper;
  }
  record Attempt(String id,String task,String title,String kind,String date,int score,int max,boolean review) {}
  record Topic(String label,int correct,int total,String reviewId) {}
  record Growth(int submitted,int practices,int answered,int reviewed,int correct,int corrected,
                List<Topic> topics,List<Attempt> scores) {}
  record Item(String task,String question) {}
  static class Stats {
    int right,total;
    String reviewId;
  }
  private static final String SCOPE="""
      FROM account_answer_attempts a
      JOIN assessment_attempt_links l ON l.attempt_id=a.id
      JOIN assessment_publications p ON p.id=l.publication_id
      WHERE a.owner_id=? AND a.status='submitted'
      """;
  private static final String ALLOWED=" AND a.total_score IS NOT NULL AND "+StudentAssessmentResults.SCORES_AVAILABLE;
  private static final String DETAILS=ALLOWED+" AND "+ExamRelease.REVIEW_OPEN;

  @GetMapping("/api/student-assessment/growth")
  @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
  public ResponseEntity<Growth> get(){
    long owner=access.user().id();
    StudentStudyService.requireOutsideExam(db,owner,"成长中心");
    var submitted=db.list("SELECT p.mode "+SCOPE,owner);
    int practices=(int)submitted.stream().filter(r->"practice".equals(r.get("mode"))).count();
    int answered=Math.toIntExact(db.count("""
        SELECT COUNT(*) FROM account_answer_responses r
        JOIN account_answer_attempts a ON a.id=r.attempt_id
        JOIN assessment_attempt_links l ON l.attempt_id=a.id
        WHERE a.owner_id=? AND a.status='submitted' AND r.response IS NOT NULL
        AND CAST(r.response AS CHAR)<>'null'
        """,owner));
    var scores=new ArrayList<Attempt>();
    var source=new HashMap<String,String>();
    for(var r:db.list("""
        SELECT a.id,p.id task_id,p.title,p.mode,p.purpose,p.source_publication_id,COALESCE(a.submitted_at,a.started_at) score_time,
          a.total_score,p.maximum_score,CASE WHEN %s THEN 1 ELSE 0 END can_review
        """.formatted(ExamRelease.REVIEW_OPEN)+SCOPE+ALLOWED+" ORDER BY a.submitted_at,a.id",owner)){
      String task=r.get("task_id").toString();
      if("correction".equals(r.get("purpose"))&&r.get("source_publication_id")!=null)
        source.put(task,r.get("source_publication_id").toString());
      scores.add(new Attempt(r.get("id").toString(),task,r.get("title").toString(),
          "regular".equals(r.get("purpose"))?r.get("mode").toString():r.get("purpose").toString(),
          r.get("score_time").toString(),((Number)r.get("total_score")).intValue(),
          ((Number)r.get("maximum_score")).intValue(),ExamRelease.truth(r.get("can_review"))));
    }
    var labels=new HashMap<Item,String>();
    for(var r:db.list("SELECT p.id,p.paper_snapshot FROM assessment_publications p WHERE p.id IN (SELECT l.publication_id"
        +" FROM account_answer_attempts a JOIN assessment_attempt_links l ON l.attempt_id=a.id"
        +" WHERE a.owner_id=? AND a.status='submitted' AND a.total_score IS NOT NULL) AND "
        +StudentAssessmentResults.SCORES_AVAILABLE+" AND "+ExamRelease.REVIEW_OPEN,owner)){
      for(var question:paper.fromSnapshot(r.get("paper_snapshot"))){
        String label=Objects.toString(question.knowledge(),"").strip();
        if(label.isEmpty())label=Objects.toString(question.chapter(),"").strip();
        if(!label.isEmpty())labels.put(new Item(r.get("id").toString(),question.id()),label);
      }
    }
    var answers=db.list("SELECT d.attempt_id,d.question_key,d.is_correct,eligible.task_id FROM (SELECT a.id aid,p.id task_id "
        +SCOPE+DETAILS+") eligible JOIN account_answer_responses d ON d.attempt_id=eligible.aid "
        +"JOIN account_answer_attempts saved ON saved.id=eligible.aid WHERE d.is_correct IS NOT NULL "
        +"ORDER BY saved.submitted_at,saved.id",owner);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
        aggregate(submitted.size(),practices,answered,labels,answers,source,scores));
  }

  static Growth aggregate(int submitted,int practices,int answered,Map<Item,String> labels,List<Map<String,Object>> answers,
                          Map<String,String> source,List<Attempt> scores){
    var wrong=new HashSet<Item>();
    var fixed=new HashSet<Item>();
    var latest=new LinkedHashMap<Item,Map<String,Object>>();
    int correct=0;
    for(var r:answers){
      String task=r.get("task_id").toString();
      var key=new Item(source.getOrDefault(task,task),r.get("question_key").toString());
      if(ExamRelease.truth(r.get("is_correct"))){
        correct++;
        if(wrong.contains(key))fixed.add(key);
      }else wrong.add(key);
      latest.remove(key);
      latest.put(key,r);
    }
    var totals=new LinkedHashMap<String,Stats>();
    latest.forEach((key,r)->{
      var label=labels.getOrDefault(new Item(r.get("task_id").toString(),key.question()),labels.get(key));
      if(label==null)return;
      var stats=totals.computeIfAbsent(label,k->new Stats());
      stats.total++;
      if(ExamRelease.truth(r.get("is_correct")))stats.right++;
      else stats.reviewId=r.get("attempt_id").toString();
    });
    var topics=totals.entrySet().stream().map(e->new Topic(e.getKey(),e.getValue().right,e.getValue().total,e.getValue().reviewId))
        .sorted(Comparator.comparingDouble(t->(double)t.correct()/t.total())).toList();
    return new Growth(submitted,practices,answered,answers.size(),correct,fixed.size(),topics,scores);
  }
}
