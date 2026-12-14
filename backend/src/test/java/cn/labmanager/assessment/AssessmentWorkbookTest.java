package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.util.List;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;

class AssessmentWorkbookTest {
  @Test
  void credentialWorkbookUsesNameNumberAndPasswordColumnOrder() throws Exception {
    byte[] bytes =
        StudentCredentialArchives.workbook(
            List.of(new StudentCredentialArchives.Credential("001234", "样例学生", "test-code")));
    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
      var header = workbook.getSheetAt(0).getRow(0);
      var student = workbook.getSheetAt(0).getRow(1);
      assertEquals("姓名", header.getCell(0).getStringCellValue());
      assertEquals("答题编号", header.getCell(1).getStringCellValue());
      assertEquals("密码", header.getCell(2).getStringCellValue());
      assertEquals("样例学生", student.getCell(0).getStringCellValue());
      assertEquals("001234", student.getCell(1).getStringCellValue());
      assertEquals("test-code", student.getCell(2).getStringCellValue());
    }
  }

  @Test
  void studentNumbersKeepLeadingZerosAndUserTextNeverBecomesAFormula() throws Exception {
    byte[] bytes =
        AssessmentWorkbooks.write(
            "记录", List.of("答题编号", "姓名", "分数"), List.of(List.of("001234", "=1+1", 25)));
    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
      var row = workbook.getSheetAt(0).getRow(1);
      assertEquals(CellType.STRING, row.getCell(0).getCellType());
      assertEquals("001234", row.getCell(0).getStringCellValue());
      assertEquals(CellType.STRING, row.getCell(1).getCellType());
      assertEquals("=1+1", row.getCell(1).getStringCellValue());
      assertEquals(CellType.NUMERIC, row.getCell(2).getCellType());
      assertEquals(25, row.getCell(2).getNumericCellValue());
    }
  }
}
