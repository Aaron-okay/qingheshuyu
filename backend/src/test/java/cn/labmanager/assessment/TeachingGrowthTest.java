package cn.labmanager.assessment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.io.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.*;
import cn.labmanager.common.BusinessException;

class TeachingGrowthTest {
  @Test void correctedOnlyOnceAndTopicUsesLatest(){
    var rows=new ArrayList<Map<String,Object>>();
    for(int i=0;i<4;i++)rows.add(Map.of("attempt_id","a"+i,"task_id",i==0?"1":"2","question_key","x","is_correct",i%2));
    var data=GrowthController.aggregate(4,4,4,Map.of(new GrowthController.Item("1","x"),"内存"),rows,Map.of("2","1"),List.of());
    assertEquals(1,data.corrected());assertEquals(2,data.correct());assertEquals(4,data.reviewed());
    assertEquals(List.of(new GrowthController.Topic("内存",1,1,null)),data.topics());
  }
  @Test void blocksDuringExam(){
    var db=mock(Database.class);var auth=mock(AccessControl.class);
    when(auth.user()).thenReturn(new CurrentUser(8,"a","name","student",false));
    when(db.count(contains("mode='exam'"),eq(8L))).thenReturn(1L);
    assertThrows(BusinessException.class,()->new GrowthController(db,auth,null).get());
  }
  @Test void lessonRequiresClassAccess() {
    var db=mock(Database.class);var auth=mock(AccessControl.class);
    when(db.one(anyString(),eq(7L))).thenReturn(Map.of("class_id","11","status","completed"));
    doThrow(new BusinessException("deny")).when(auth).classAccess(11L);
    assertThrows(BusinessException.class,()->new TeachingReportController(db,auth,null).report("lesson",7,"first","json",false));
    verify(db,never()).list(anyString(),any());
  }
  @Test void metricsAndPrivateExports() throws Exception {
    var rows=List.of(
     new AssessmentAnalysisService.Student("1","姓名甲","123","submitted","1",70,null,0,1,0),
     new AssessmentAnalysisService.Student("2","姓名乙","124","submitted","2",90,null,1,0,0),
     new AssessmentAnalysisService.Student("3","姓名丙","125","grading_pending","3",null,null,0,0,0),
     new AssessmentAnalysisService.Student("4","姓名丁","126","not_started",null,null,null,0,0,0));
    var report=new AssessmentAnalysisService.Report("单元练习","测试班","first",100,3,0,1,0,80.0,new GradeThresholds(75,90,100),
     List.of(new AssessmentAnalysisService.Question("a","single","示例","",1,List.of(),null,"硬件","内存")),
     List.of(new AssessmentAnalysisService.QuestionCount(1,1,0,List.of())),List.of(),rows,null);
    var r=TeachingReportController.assessment(report,true,"2026-12-12");
    assertTrue(r.subtitle().contains("阶段"));assertEquals(3,r.followup().size());
    assertEquals("75.0%",r.metrics().get(0).value());assertEquals("50.0%",r.metrics().get(2).value());
    for(boolean names:List.of(true,false)){
      try(var pdf=Loader.loadPDF(TeachingReportFiles.write(r,names,true));
          var word=new XWPFDocument(new ByteArrayInputStream(TeachingReportFiles.write(r,names,false)))){
        String pdfText=new PDFTextStripper().getText(pdf);
        String docText=word.getParagraphs().stream().map(p->p.getText()).reduce("",String::concat);
        for(var t:List.of(pdfText,docText)){
          assertEquals(names,t.contains("姓名丁"));assertTrue(t.contains("内存"));assertTrue(t.contains("80.0"));
        }
      }
    }
    assertEquals("—",TeachingReportController.ratio(0,0));
  }

  @Test void completedLessonUsesValidAnswersOnly() throws Exception {
    var db=mock(Database.class); var auth=mock(AccessControl.class);
    when(db.one(anyString(),eq(8L))).thenReturn(Map.of("class_id","11","status","completed","course_name","信息科技","class_name","八年级","lesson_date","2026-12-12"));
    when(db.count(contains("lesson_students"),eq(8L))).thenReturn(3L);
    when(db.list(contains("voided_at IS NULL"),eq(8L))).thenReturn(List.of(
        Map.of("lesson_student_id","1","result","correct"),
        Map.of("lesson_student_id","1","result","incorrect","knowledge_point","网络协议")));
    var r=(TeachingReportController.Report)new TeachingReportController(db,auth,null).report("lesson",8,"first","json",false).getBody();
    verify(auth).classAccess(11L);
    assertEquals("2",r.metrics().get(0).value());assertEquals("1",r.metrics().get(1).value());
    assertEquals("50.0%",r.metrics().get(2).value());assertTrue(r.sections().toString().contains("网络协议"));
  }
  @Test void emptyGrowthIsScopedToCurrentStudent(){
    var db=mock(Database.class);var auth=mock(AccessControl.class);
    when(auth.user()).thenReturn(new CurrentUser(8,"a","name","student",false));
    var res=new GrowthController(db,auth,null).get();var g=res.getBody();
    assertTrue(g.scores().isEmpty());assertEquals(0,g.reviewed());
    verify(db,times(4)).list(contains("owner_id=?"),eq(8L));
    assertTrue(res.getHeaders().getCacheControl().contains("no-store"));
  }
}
