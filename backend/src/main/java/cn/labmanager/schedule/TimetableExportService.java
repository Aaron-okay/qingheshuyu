package cn.labmanager.schedule;

import cn.labmanager.common.BusinessException;
import cn.labmanager.lesson.LessonService;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

@Service
public class TimetableExportService {
  private static final List<String> WEEKDAYS = List.of("周一", "周二", "周三", "周四", "周五", "周六", "周日");
  private final Database database;
  private final LessonService lessons;
  private final AccessControl access;

  public TimetableExportService(Database database, LessonService lessons, AccessControl access) {
    this.database = database;
    this.lessons = lessons;
    this.access = access;
  }

  public byte[] export(long termId, int week, Long classId, Long teacherId, Long roomId) throws IOException {
    if (week < 1 || week > 54) throw new BusinessException("教学周次应在 1～54 周之间");
    var term = database.one("SELECT name,first_week_monday FROM terms WHERE id=?", termId);
    var periods =
        database.list(
            "SELECT label,starts_at,ends_at FROM time_periods WHERE term_id=? ORDER BY period_no",
            termId);
    if (periods.isEmpty()) throw new BusinessException("请先设置每日节次");
    var actor = access.user();
    String className = "admin".equals(actor.role()) ? "全部班级" : "本人授课";
    if (classId != null) {
      access.classAccess(classId);
      className =
          database
              .one("SELECT name FROM classes WHERE id=? AND term_id=?", classId, termId)
              .get("name")
              .toString();
    }
    var classIds =
        database.list("SELECT id FROM classes WHERE term_id=? AND status='active'", termId).stream()
            .map(row -> row.get("id"))
            .toList();
    LocalDate monday =
        LocalDate.parse(term.get("first_week_monday").toString()).plusWeeks(week - 1L);
    LocalDate sunday = monday.plusDays(6);
    var events =
        lessons.timetable(monday.toString(), sunday.toString(), termId).stream()
            .filter(lesson -> classIds.contains(lesson.get("class_id")))
            .filter(lesson -> classId == null || classId.toString().equals(lesson.get("class_id")))
            .filter(lesson -> teacherId == null || teacherId.toString().equals(lesson.get("teacher_id")))
            .filter(lesson -> roomId == null || roomId.toString().equals(lesson.get("room_id")))
            .filter(lesson -> !"cancelled".equals(lesson.get("status")))
            .toList();

    try (var workbook = new XSSFWorkbook();
        var output = new ByteArrayOutputStream()) {
      var sheet = workbook.createSheet("第" + week + "周");
      sheet.setFitToPage(true);
      sheet.setHorizontallyCenter(true);
      var print = sheet.getPrintSetup();
      print.setPaperSize(PrintSetup.A4_PAPERSIZE);
      print.setLandscape(true);
      print.setFitWidth((short) 1);
      print.setFitHeight((short) 1);
      workbook.setPrintArea(0, 0, 7, 0, periods.size() + 1);
      sheet.setMargin(Sheet.LeftMargin, 0.28);
      sheet.setMargin(Sheet.RightMargin, 0.28);
      sheet.setMargin(Sheet.TopMargin, 0.28);
      sheet.setMargin(Sheet.BottomMargin, 0.28);

      var heading = workbook.createCellStyle();
      var font = workbook.createFont();
      font.setBold(true);
      heading.setFont(font);
      heading.setAlignment(HorizontalAlignment.CENTER);
      heading.setVerticalAlignment(VerticalAlignment.CENTER);
      heading.setWrapText(true);
      var cellStyle = workbook.createCellStyle();
      cellStyle.cloneStyleFrom(heading);
      cellStyle.setFont(workbook.getFontAt(0));
      cellStyle.setBorderBottom(BorderStyle.THIN);
      cellStyle.setBorderTop(BorderStyle.THIN);
      cellStyle.setBorderLeft(BorderStyle.THIN);
      cellStyle.setBorderRight(BorderStyle.THIN);
      var columnStyle = workbook.createCellStyle();
      columnStyle.cloneStyleFrom(cellStyle);
      columnStyle.setFont(font);
      columnStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
      columnStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);

      sheet.addMergedRegion(new CellRangeAddress(0, 0, 0, 7));
      var title = sheet.createRow(0);
      title.setHeightInPoints(35);
      write(
          title,
          0,
          term.get("name")
              + " · 第 "
              + week
              + " 周课表\n"
              + className
              + "  |  "
              + monday
              + " — "
              + sunday,
          heading);
      var header = sheet.createRow(1);
      header.setHeightInPoints(32);
      sheet.setColumnWidth(0, 17 * 256);
      write(header, 0, "节次 / 时间", columnStyle);
      for (int day = 0; day < WEEKDAYS.size(); day++) {
        sheet.setColumnWidth(day + 1, 25 * 256);
        write(header, day + 1, WEEKDAYS.get(day) + "\n" + monday.plusDays(day), columnStyle);
      }
      for (int index = 0; index < periods.size(); index++) {
        var period = periods.get(index);
        var row = sheet.createRow(index + 2);
        write(
            row,
            0,
            period.get("label")
                + "\n"
                + period.get("starts_at").toString().substring(0, 5)
                + "—"
                + period.get("ends_at").toString().substring(0, 5),
            columnStyle);
        int lines = 2;
        for (int day = 0; day < WEEKDAYS.size(); day++) {
          String date = monday.plusDays(day).toString();
          String content =
              events.stream()
                  .filter(
                      lesson ->
                          date.equals(lesson.get("lesson_date"))
                              && period.get("label").equals(lesson.get("period_label")))
                  .map(
                      lesson ->
                          lesson.get("class_name")
                              + "\n"
                              + lesson.get("course_name")
                              + " · "
                              + Objects.toString(lesson.get("room_name"), "地点待确认"))
                  .reduce((first, second) -> first + "\n\n" + second)
                  .orElse("");
          write(row, day + 1, content, cellStyle);
          lines =
              Math.max(
                  lines,
                  content.lines().mapToInt(line -> Math.max(1, (line.length() + 11) / 12)).sum());
        }
        row.setHeightInPoints(Math.min(409, 7 + lines * 14));
      }
      workbook.write(output);
      return output.toByteArray();
    }
  }

  private static void write(Row row, int column, String text, CellStyle style) {
    var cell = row.createCell(column);
    cell.setCellValue(text);
    cell.setCellStyle(style);
  }
}
