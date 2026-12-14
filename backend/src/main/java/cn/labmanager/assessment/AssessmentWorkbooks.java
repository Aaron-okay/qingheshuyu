package cn.labmanager.assessment;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Objects;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

public final class AssessmentWorkbooks {
  private AssessmentWorkbooks() {}

  public static byte[] write(String name, List<String> headers, List<? extends List<?>> rows) {
    try (var workbook = new XSSFWorkbook();
        var output = new ByteArrayOutputStream()) {
      var sheet = workbook.createSheet(name);
      var headerStyle = workbook.createCellStyle();
      var font = workbook.createFont();
      font.setBold(true);
      headerStyle.setFont(font);
      var header = sheet.createRow(0);
      for (int column = 0; column < headers.size(); column++) {
        var cell = header.createCell(column);
        cell.setCellValue(headers.get(column));
        cell.setCellStyle(headerStyle);
        sheet.setColumnWidth(column, 24 * 256);
      }
      for (int index = 0; index < rows.size(); index++) {
        var row = sheet.createRow(index + 1);
        var values = rows.get(index);
        for (int column = 0; column < values.size(); column++) {
          var cell = row.createCell(column);
          Object value = values.get(column);
          // Identifiers and user-entered text stay text, preserving zeros and preventing formulas.
          if (value instanceof Number number) cell.setCellValue(number.doubleValue());
          else cell.setCellValue(Objects.toString(value, ""));
        }
      }
      sheet.createFreezePane(0, 1);
      workbook.write(output);
      return output.toByteArray();
    } catch (Exception exception) {
      throw new IllegalStateException("Excel文件生成失败", exception);
    }
  }
}
