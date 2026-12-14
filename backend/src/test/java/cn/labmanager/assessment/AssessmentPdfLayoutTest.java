package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class AssessmentPdfLayoutTest {
  @Test
  void keepsChineseTextAndA4PageSizeOnPageBreaks() throws Exception {
    byte[] bytes;
    try (var pdf = new AssessmentPdfLayout(null)) {
      pdf.heading("信息科技试卷", "空白试卷");
      for (int index = 0; index < 60; index++) pdf.paragraph("请按要求作答：" + index);
      bytes = pdf.bytes("测试");
    }
    try (var rendered = Loader.loadPDF(bytes)) {
      assertTrue(rendered.getNumberOfPages() >= 2);
      assertEquals(PDRectangle.A4.getWidth(), rendered.getPage(1).getMediaBox().getWidth());
      assertEquals(PDRectangle.A4.getHeight(), rendered.getPage(1).getMediaBox().getHeight());
      String text = new PDFTextStripper().getText(rendered);
      assertTrue(text.contains("信息科技试卷"));
      assertTrue(text.contains("请按要求作答：59"));
    }
  }
}
