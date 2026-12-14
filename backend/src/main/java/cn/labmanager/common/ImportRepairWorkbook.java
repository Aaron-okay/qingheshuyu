package cn.labmanager.common;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

public final class ImportRepairWorkbook {
    public static final String ORIGINAL_ROW = "原始行号";
    public static final String FILE_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    public record Column(String key, String header) {}
    public record Issue(int row, String column, String message) {}
    public record Line(int row, Map<String, ?> values) {}

    private ImportRepairWorkbook() {}

    public static byte[] create(String sheetName, List<Column> columns, List<Line> lines,
            List<Issue> issues, String instructions) throws IOException {
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            var data = workbook.createSheet(sheetName);
            var guide = workbook.createSheet("错误说明");
            var header = workbook.createCellStyle();
            var font = workbook.createFont();
            font.setBold(true);
            font.setColor(IndexedColors.WHITE.getIndex());
            header.setFont(font);
            header.setFillForegroundColor(IndexedColors.DARK_TEAL.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            var text = workbook.createCellStyle();
            text.setDataFormat(workbook.createDataFormat().getFormat("@"));
            var dataHeader = data.createRow(0);
            for (int index = 0; index < columns.size(); index++) {
                var column = columns.get(index);
                write(dataHeader, index, column.header(), header);
                data.setColumnWidth(index, (column.header().equals("题干") ? 40 : 21) * 256);
                data.setDefaultColumnStyle(index, text);
            }
            write(dataHeader, columns.size(), ORIGINAL_ROW, header);
            data.setColumnWidth(columns.size(), 13 * 256);
            for (int index = 0; index < lines.size(); index++) {
                var line = lines.get(index);
                var row = data.createRow(index + 1);
                for (int column = 0; column < columns.size(); column++) {
                    String key = columns.get(column).key();
                    write(row, column, Objects.toString(line.values().get(key), ""), text);
                }
                write(row, columns.size(), Integer.toString(line.row()), text);
            }
            data.createFreezePane(0, 1);
            data.setAutoFilter(new CellRangeAddress(0, lines.size(), 0, columns.size()));
            write(guide.createRow(0), 0, instructions, text);
            guide.addMergedRegion(new CellRangeAddress(0, 0, 0, 2));
            var issueHeader = guide.createRow(2);
            for (int index = 0; index < 3; index++)
                write(issueHeader, index, List.of(ORIGINAL_ROW, "问题列", "失败原因").get(index), header);
            for (int index = 0; index < issues.size(); index++) {
                var issue = issues.get(index);
                var row = guide.createRow(index + 3);
                write(row, 0, Integer.toString(issue.row()), text);
                write(row, 1, issue.column(), text);
                write(row, 2, issue.message(), text);
            }
            guide.setColumnWidth(0, 13 * 256);
            guide.setColumnWidth(1, 22 * 256);
            guide.setColumnWidth(2, 75 * 256);
            guide.createFreezePane(0, 3);
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private static void write(Row row, int column, String value, CellStyle style) {
        var cell = row.createCell(column, CellType.STRING);
        cell.setCellStyle(style);
        cell.setCellValue(value.length() > 32767 ? value.substring(0, 32767) : value);
    }
}
