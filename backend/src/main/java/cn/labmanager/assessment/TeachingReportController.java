package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.io.IOException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.http.*;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

@RestController
class TeachingReportController {
  private final Database db;
  private final AccessControl access;
  private final AssessmentAnalysisService analysis;
  TeachingReportController(Database db,AccessControl access,AssessmentAnalysisService analysis){
    this.db=db;this.access=access;this.analysis=analysis;
  }

  record Metric(String label,String value){}
  record Section(String heading,List<String> lines){}
  record Report(String title,String subtitle,String basis,String summary,List<Metric> metrics,
                List<Section> sections,List<String> followup,String generated){}
  static String stamp(){
    return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai")).format(Instant.now());
  }
  static String ratio(long count,long total){
    return total==0?"—":String.format(Locale.ROOT,"%.1f%%",100d*count/total);
  }
  static Metric metric(String key,Object value){return new Metric(key,String.valueOf(value));}
  static Section section(String key,String value){return new Section(key,List.of(value));}

  @GetMapping("/api/teaching-reports/{kind}/{id}")
  @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
  public ResponseEntity<?> report(@PathVariable String kind,@PathVariable long id,
      @RequestParam(defaultValue="first") String basis,@RequestParam(defaultValue="json") String format,
      @RequestParam(defaultValue="false") boolean names) throws IOException {
    if(!Set.of("json","pdf","docx").contains(format))throw new BusinessException("不支持的格式");
    var result=switch(kind){
      case "lesson" -> lesson(id);
      case "assessment" -> {
        var r=analysis.report(id,basis);
        var meta=db.one("SELECT p.opens_at,p.mode,p.status,"+ExamRelease.CLASS_ENDED+
            " ended FROM assessment_publications p WHERE p.id=?",id);
        boolean done="closed".equals(meta.get("status"))||ExamRelease.truth(meta.get("ended"));
        String date=Instant.parse(meta.get("opens_at").toString()).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate().toString();
        yield assessment(r,done,date);
      }
      default -> throw new BusinessException("未知报告类型");
    };
    var response=ResponseEntity.ok().cacheControl(CacheControl.noStore());
    if(format.equals("json"))return response.body(result);
    boolean pdf=format.equals("pdf");
    return response.header("Content-Disposition","attachment; filename=teaching-report-"+id+"."+format)
        .contentType(pdf?MediaType.APPLICATION_PDF:MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        .body(TeachingReportFiles.write(result,names,pdf));
  }

  static Report assessment(AssessmentAnalysisService.Report r,boolean done,String date){
    var graded=r.students().stream().filter(s->s.score()!=null).toList();
    int n=graded.size(), total=r.students().size(), pending=r.submitted()-n;
    var thresholds=r.gradeThresholds();
    long pass=graded.stream().filter(s->s.score()*100L>=r.maximumScore()*1L*thresholds.pass()).count();
    long excellent=graded.stream().filter(s->s.score()*100L>=r.maximumScore()*1L*thresholds.excellent()).count();
    long full=graded.stream().filter(s->s.score()==r.maximumScore()).count();
    String average=n==0?"—":String.format(Locale.ROOT,"%.1f",graded.stream().mapToInt(s->s.score()).average().orElseThrow());
    String summary="应参加 "+total+" 人，已交卷 "+r.submitted()+" 人，已判分 "+n+" 人，待批阅 "+pending+" 人。";
    summary+=n==0?"暂无可用于统计的成绩。":"满分 "+r.maximumScore()+" 分，班级平均 "+average+" 分，达到优秀及以上 "+excellent+" 人，其中 "+full+" 人满分。";
    var metrics=List.of(metric("交卷率",ratio(r.submitted(),total)),metric("平均分",average),
        metric("及格率",ratio(pass,n)),metric("优秀率",ratio(excellent,n)));
    var sections=new ArrayList<Section>();
    var follow=new ArrayList<String>();
    for(String status:List.of("not_started","in_progress","closed","grading_pending","submitted")){
      String list=r.students().stream().filter(s->status.equals(s.status()))
          .filter(s->!status.equals("submitted")||s.score()!=null&&s.score()*100L<r.maximumScore()*1L*thresholds.pass())
          .map(s->s.name()+"（"+s.studentNo()+"）").collect(Collectors.joining("、"));
      if(!list.isBlank())follow.add(switch(status){
        case "not_started" -> "未开始　"; case "in_progress" -> "作答中　"; case "closed" -> "结束未交卷　";
        case "grading_pending" -> "待批阅　"; default -> "未达及格线　";}+list);
    }
    if(n>0){
      var topics=new LinkedHashMap<String,int[]>();
      var difficult=new ArrayList<Integer>();
      int blanks=0;
      for(int i=0;i<r.questions().size();i++){
        var q=r.questions().get(i);var c=r.questionCounts().get(i);
        String name=Objects.toString(q.knowledge(),"").strip();
        String chapter=Objects.toString(q.chapter(),"").strip();
        name=name.isBlank()?chapter:chapter.isBlank()||name.equals(chapter)?name:chapter+" · "+name;
        if(!name.isBlank()){
          int[] nums=topics.computeIfAbsent(name,k->new int[2]);nums[0]+=c.correct();nums[1]+=c.correct()+c.wrong()+c.unanswered();
        }
        if(c.wrong()>0||c.unanswered()>0)difficult.add(i);
        blanks+=c.unanswered();
      }
      difficult.sort(Comparator.<Integer>comparingInt(i->r.questionCounts().get(i).wrong()).reversed()
          .thenComparing(i->-r.questionCounts().get(i).unanswered()));
      if(!difficult.isEmpty()){
        var lines=difficult.stream().limit(5).map(i->{
          var q=r.questions().get(i);var c=r.questionCounts().get(i);
          String label=Objects.toString(q.knowledge(),"").strip();
          if(label.isEmpty())label=Objects.toString(q.chapter(),"").strip();
          return "第 "+(i+1)+" 题"+(label.isEmpty()?"":" · "+label)+"　答错 "+c.wrong()+" 人（"+ratio(c.wrong(),n)+"），未答 "+c.unanswered()+" 人";
        }).toList();
        sections.add(new Section("易错与漏答题目",lines));
      }else sections.add(section("逐题表现","已判分答卷中没有错题或漏答题。"));
      var ordered=topics.entrySet().stream().filter(e->e.getValue()[1]>0)
          .sorted(Comparator.comparingDouble(e->(double)e.getValue()[0]/e.getValue()[1])).toList();
      if(!ordered.isEmpty())sections.add(new Section("知识点正确率",ordered.stream().map(e->e.getKey()+"　"+
          ratio(e.getValue()[0],e.getValue()[1])+"（答对 "+e.getValue()[0]+" / "+e.getValue()[1]+" 题次）").toList()));
      var advice=new ArrayList<String>();
      if(n<15)advice.add("已判分不足 15 人，样本较少。先核对个别答卷，再决定是否安排全班复习。");
      else if(!difficult.isEmpty()){
        int i=difficult.get(0);var c=r.questionCounts().get(i);
        if(c.wrong()>0)advice.add("建议用 5 分钟讲评第 "+(i+1)+" 题。先请学生说明选择理由，再用一道同类题检查能否独立完成。");
        if(!ordered.isEmpty()&&ordered.get(0).getValue()[0]*100L<ordered.get(0).getValue()[1]*80L)
          advice.add("下节课先复习「"+ordered.get(0).getKey()+"」，安排两道变式题，比较复练前后的正确率。");
      }else advice.add("可安排一道迁移应用题，检查学生能否在新情境中使用本次知识。");
      if(blanks>0)advice.add("共 "+blanks+" 题次未答。请核对答题时间、题意和设备情况后再判断原因。");
      if(!advice.isEmpty())sections.add(new Section("下节课建议",advice));
    }
    if(pending>0||r.submitted()<total)sections.add(section("待办事项","尚未交卷 "+(total-r.submitted())+" 人，待批阅 "+pending+" 人。请先核实名单，再安排补测或批阅。"));
    return new Report(r.title(),r.className()+" · "+date+" · "+(done&&pending==0&&r.inProgress()==0?"测评教学报告":"阶段教学报告"),
        ("first".equals(r.attemptBasis())?"每人首次交卷":"每人最近一次交卷")+" · 仅统计已判分成绩 · 及格线 "+thresholds.pass()+"% · 优秀线 "+thresholds.excellent()+"%",
        summary,metrics,sections,follow,stamp());
  }

  private Report lesson(long id){
    var row=db.one("""
        SELECT l.class_id,l.status,l.lesson_date,c.name class_name,s.name course_name,t.label period_label
        FROM lesson_sessions l JOIN classes c ON l.class_id=c.id JOIN courses s ON l.course_id=s.id
        LEFT JOIN time_periods t ON t.id=l.period_id WHERE l.id=?
        """,id);
    access.classAccess(Long.parseLong(row.get("class_id").toString()));
    if(!"completed".equals(row.get("status")))throw new BusinessException("课堂结束后可查看报告");
    long roster=db.count("SELECT COUNT(*) FROM lesson_students WHERE lesson_id=?",id);
    var answers=db.list("SELECT lesson_student_id,result,knowledge_point FROM answer_records WHERE lesson_id=? AND voided_at IS NULL",id);
    long participants=answers.stream().map(a->a.get("lesson_student_id")).distinct().count();
    var counts=answers.stream().collect(Collectors.groupingBy(a->a.get("result").toString(),Collectors.counting()));
    var follow=db.list("""
        SELECT s.display_name_snapshot name,t.status FROM followup_tasks t
        JOIN lesson_students s ON s.id=t.lesson_student_id WHERE s.lesson_id=?
        AND t.status NOT IN ('completed','cancelled','exempted') ORDER BY t.id
        """,id);
    var sections=new ArrayList<Section>();
    long correct=counts.getOrDefault("correct",0L);
    var topics=answers.stream().filter(a->Set.of("incorrect","partial","no_answer").contains(a.get("result")))
        .map(a->Objects.toString(a.get("knowledge_point"),"").strip()).filter(t->!t.isEmpty())
        .collect(Collectors.groupingBy(t->t,Collectors.counting())).entrySet().stream()
        .sorted(Map.Entry.<String,Long>comparingByValue().reversed().thenComparing(Map.Entry::getKey)).toList();
    if(!answers.isEmpty())sections.add(section("课堂回答","正确 "+correct+" 次，部分正确 "+counts.getOrDefault("partial",0L)+" 次，错误 "+
        counts.getOrDefault("incorrect",0L)+" 次，未回答 "+counts.getOrDefault("no_answer",0L)+" 次，待明确 "+counts.getOrDefault("unclear",0L)+" 次。"));
    if(!topics.isEmpty())sections.add(new Section("需巩固的知识点",topics.stream().map(e->e.getKey()+"　部分正确、答错或未回答共 "+e.getValue()+" 次").toList()));
    var advice=new ArrayList<String>();
    if(!topics.isEmpty())advice.add("建议用一道口头题和一道操作题复习「"+topics.get(0).getKey()+"」，请学生演示关键步骤。");
    if(answers.isEmpty())advice.add("本节没有记录课堂回答，暂不判断掌握程度。下节课可抽取不同座区的学生，记录回答结果和知识点。");
    else if(participants<roster)advice.add("下次提问可优先覆盖本节未记录回答的学生。");
    if(!follow.isEmpty())advice.add("课前检查 "+follow.size()+" 项未完成的跟进任务，已提交的订正请及时复核。");
    if(advice.isEmpty())advice.add("下节课可安排一道同类题，检查学生能否独立完成。");
    sections.add(new Section("下节课建议",advice));
    return new Report(row.get("course_name")+" · 课堂教学报告",row.get("class_name")+" · "+row.get("lesson_date")+" "+Objects.toString(row.get("period_label"),""),
        "按课堂提问记录统计，参与人数按学生去重，不代表出勤。",
        "本节课名单共 "+roster+" 人，记录了 "+answers.size()+" 次提问，涉及 "+participants+" 名学生。尚有 "+follow.size()+" 项跟进任务未完成。",
        List.of(metric("提问次数",answers.size()),metric("参与人数",participants),metric("回答正确率",ratio(correct,answers.size())),metric("待跟进",follow.size())),
        sections,follow.stream().map(a->a.get("name")+"　"+switch(a.get("status").toString()){
          case "submitted"->"待复核";case "pending_confirmation"->"待确认";default->"待完成";}).toList(),stamp());
  }
}
