package cn.labmanager.assessment;

import java.io.*;
import java.util.*;
import org.apache.poi.xwpf.usermodel.*;

final class TeachingReportFiles {
  private TeachingReportFiles(){}
  private record Line(String text,int level){}
  static byte[] write(TeachingReportController.Report report,boolean names,boolean pdf) throws IOException {
    var lines=new ArrayList<Line>();
    lines.add(new Line("教学小结",1));
    lines.add(new Line(report.summary(),0));
    lines.add(new Line(String.join("     ",report.metrics().stream().map(m->m.label()+" "+m.value()).toList()),2));
    lines.add(new Line(report.basis(),3));
    for(var section:report.sections()){
      lines.add(new Line(section.heading(),1));
      section.lines().forEach(t->lines.add(new Line(t,0)));
    }
    if(names&&!report.followup().isEmpty()){
      lines.add(new Line("跟进名单 · 仅供教师使用",1));
      report.followup().forEach(t->lines.add(new Line(t,0)));
    }
    lines.add(new Line("青禾书语    |    生成时间 "+report.generated()+"（北京时间）",3));
    if(pdf){
      try(var doc=new AssessmentPdfLayout(null)){
        doc.heading(report.title(),report.subtitle());
        for(var line:lines){
          if(line.level()==1){doc.space(9);doc.question(line.text(),"","");doc.space(3);}
          else doc.paragraph(line.text());
        }
        return doc.bytes(report.title());
      }
    }
    try(var doc=new XWPFDocument();var out=new ByteArrayOutputStream()){
      var page=doc.getDocument().getBody().addNewSectPr().addNewPgSz();
      page.setW(java.math.BigInteger.valueOf(11906));page.setH(java.math.BigInteger.valueOf(16838));
      paragraph(doc,report.title(),21,"174E40",true);
      paragraph(doc,report.subtitle(),11,"596F66",false);
      for(var line:lines){
        boolean heading=line.level()==1;
        paragraph(doc,line.text(),heading?14:line.level()==3?10:11,heading?"17594B":line.level()==3?"62796E":"1D3531",heading||line.level()==2);
      }
      doc.write(out);return out.toByteArray();
    }
  }
  private static void paragraph(XWPFDocument doc,String text,int size,String color,boolean bold){
    var p=doc.createParagraph();
    p.setSpacingAfter(100);p.setSpacingBetween(1.35);
    if(size>12){p.setSpacingBefore(170);p.setKeepNext(true);}
    var run=p.createRun();
    run.setFontFamily("Microsoft YaHei");run.setFontFamily("Microsoft YaHei",XWPFRun.FontCharRange.eastAsia);
    run.setFontSize(size);run.setBold(bold);run.setColor(color);
    run.setText(text.replaceAll("[\\p{Cntrl}&&[^\\n\\r\\t]]"," "));
  }
}
