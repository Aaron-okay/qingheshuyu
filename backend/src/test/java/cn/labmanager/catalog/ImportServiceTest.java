package cn.labmanager.catalog;

import static org.junit.jupiter.api.Assertions.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.common.ImportRepairWorkbook;

import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

class ImportServiceTest {
    private final ImportService imports = new ImportService();

    @Test
    void administratorTemplateRoundTripsTeacherWithoutChangingPersonalTemplate() throws Exception {
        var options = Map.of("teacherUsername", List.of("陈老师【账号：teach01】"));
        try (var book = WorkbookFactory.create(new ByteArrayInputStream(
                        imports.template("timetable", List.of(), options)));
                var personal = WorkbookFactory.create(new ByteArrayInputStream(imports.template("timetable")));
                var output = new ByteArrayOutputStream()) {
            var data = book.getSheetAt(0);
            int col = personal.getSheetAt(0).getRow(0).getLastCellNum();
            assertTrue(data.getRow(0).getCell(col).getStringCellValue().startsWith("教师账号"));
            data.getRow(1).getCell(col).setCellValue("陈老师【账号：teach01】");
            book.write(output);
            var rows = imports.parse(new MockMultipartFile("file","课表.xlsx","",output.toByteArray()),
                    "timetable",false);
            assertEquals("teach01", rows.get(0).get("teacherUsername"));
        }
    }

    @Test
    void keepsPhysicalRowsAndExportsOnlyTheFailedRowAsText() throws Exception {
        byte[] data;
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet();
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("学号");
            header.createCell(1).setCellValue("姓名");
            var success = sheet.createRow(1);
            success.createCell(1).setCellValue("通过的学生");
            var rejected = sheet.createRow(7);
            rejected.createCell(0).setCellValue("0008");
            workbook.write(output);
            data = output.toByteArray();
        }
        var rows = imports.parse(new MockMultipartFile("file", "名单.xlsx", "", data), "students", true);
        assertEquals(List.of("2", "8"), rows.stream().map(row -> row.get("_sourceRow")).toList());
        var file = ImportRepairWorkbook.create("填写数据",
            List.of(new ImportRepairWorkbook.Column("studentNo", "学号"),
                new ImportRepairWorkbook.Column("name", "姓名")),
            List.of(new ImportRepairWorkbook.Line(8, Map.of("studentNo", "0008", "name", "=1+1"))),
            List.of(new ImportRepairWorkbook.Issue(8, "姓名", "请填写真实姓名")), "只修失败行");
        try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(file))) {
            assertEquals(1, workbook.getSheetAt(0).getLastRowNum());
            assertEquals(org.apache.poi.ss.usermodel.CellType.STRING,
                workbook.getSheetAt(0).getRow(1).getCell(1).getCellType());
            assertEquals("姓名", workbook.getSheet("错误说明").getRow(3).getCell(1).getStringCellValue());
        }
        var repaired = imports.parse(new MockMultipartFile("file", "失败行.xlsx", "", file), "students", true);
        assertEquals("0008", repaired.get(0).get("studentNo"));
        assertEquals("8", repaired.get(0).get("_originalRow"));
    }

    @Test
    void configuredOptionsUseWorkbookRangesAndSelectedLabelsRoundTrip() throws Exception {
        var classes =
                IntStream.rangeClosed(1, 80).mapToObj(number -> "七年级（" + number + "）班").toList();
        var options =
                Map.of(
                        "classCode", classes,
                        "courseCode", List.of("信息科技"),
                        "roomCode", List.of("机房【编码：LAB-01】", "机房【编码：LAB-02】"),
                        "periodNo", List.of("8 · 课后服务一 · 16:30–17:10", "9 · 课后服务二 · 17:15–17:55"),
                        "weekday", List.of("星期一", "星期二", "星期三", "星期四", "星期五"),
                        "startWeek", List.of("1", "2"),
                        "endWeek", List.of("1", "2"));
        byte[] template = imports.template("timetable", List.of(), options);
        assertThrows(
                BusinessException.class,
                () ->
                        imports.parse(
                                new MockMultipartFile(
                                        "file",
                                        "template.xlsx",
                                        "application/octet-stream",
                                        template),
                                "timetable"));
        try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(template));
                var output = new ByteArrayOutputStream()) {
            var data = workbook.getSheetAt(0);
            var range = workbook.getName("import_classCode");
            assertEquals("'已有数据参考'!$A$4:$A$83", range.getRefersToFormula());
            assertEquals(
                    classes.get(79),
                    workbook.getSheet("已有数据参考").getRow(82).getCell(0).getStringCellValue());
            var validations = data.getDataValidations();
            assertEquals(8, validations.size());
            assertEquals(
                    "import_classCode", validations.get(0).getValidationConstraint().getFormula1());
            assertNull(validations.get(0).getValidationConstraint().getExplicitListValues());
            assertEquals(
                    5000, validations.get(0).getRegions().getCellRangeAddresses()[0].getLastRow());
            assertEquals(1, data.getLastRowNum());
            String[] selected = {
                classes.get(0),
                "信息科技",
                "星期一",
                "9 · 课后服务二 · 17:15–17:55",
                "机房【编码：LAB-02】",
                "1",
                "2",
                "每周"
            };
            for (int column = 0; column < selected.length; column++)
                data.getRow(1).getCell(column).setCellValue(selected[column]);
            workbook.write(output);
            var row =
                    imports.parse(
                                    new MockMultipartFile(
                                            "file",
                                            "selected.xlsx",
                                            "application/octet-stream",
                                            output.toByteArray()),
                                    "timetable")
                            .get(0);
            assertEquals(classes.get(0), row.get("classCode"));
            assertEquals("LAB-02", row.get("roomCode"));
            assertEquals("9", row.get("periodNo"));
            assertNull(workbook.getName("import_teacherUsername"));
            assertNull(row.get("teacherUsername"));
            assertEquals("1", row.get("weekday"));
            assertEquals("all", row.get("weekPattern"));
        }
    }

    @Test
    void dropdownDisplayValuesAlsoWorkWhenPastedAndDoNotChangeOrdinaryNames() throws Exception {
        var row =
                imports.parsePaste(
                                "班级,课程,星期,节次,上课地点,开始周,结束周,教师账号\n"
                                    + "七年级（1）班,信息科技【编码：IT-02】,星期五,8 · 课后服务一 · 16:30–17:10,机房"
                                    + " 01,1,18,老师【账号：teacher2】",
                                "timetable")
                        .get(0);
        assertEquals("七年级（1）班", row.get("classCode"));
        assertEquals("IT-02", row.get("courseCode"));
        assertEquals("8", row.get("periodNo"));
        assertEquals("机房 01", row.get("roomCode"));
        assertEquals("teacher2", row.get("teacherUsername"));
    }

    @Test
    void exportedAnswerNumberHeadersKeepStudentIdentity() throws Exception {
        var file =
                new MockMultipartFile(
                        "file",
                        "答题编号.csv",
                        "text/csv",
                        "\uFEFF班内序号,姓名,答题编号 / 学号\r\n01,测试学生,100001\r\n02,自定义学号,0012\r\n"
                                .getBytes(StandardCharsets.UTF_8));
        var rows = imports.parse(file, "students");
        assertEquals("100001", rows.get(0).get("studentNo"));
        assertEquals("0012", rows.get(1).get("studentNo"));
        assertEquals("01", rows.get(0).get("classNumber"));
    }

    @Test
    void csvKeepsLeadingZeroAndQuotedComma() throws Exception {
        var file =
                new MockMultipartFile(
                        "file",
                        "students.csv",
                        "text/csv",
                        "\uFEFF学号,姓名\r\n0012,\"同名,学生\"\r\n".getBytes(StandardCharsets.UTF_8));
        var rows = imports.parse(file);
        assertEquals("0012", rows.get(0).get("studentNo"));
        assertEquals("同名,学生", rows.get(0).get("name"));
    }

    @Test
    void spreadsheetUsesFormattedStudentNumberAndSkipsBlankRows() throws Exception {
        try (var workbook = new XSSFWorkbook();
                var output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("学生");
            sheet.createRow(0).createCell(0).setCellValue("学号");
            sheet.getRow(0).createCell(1).setCellValue("姓名");
            var row = sheet.createRow(1);
            var number = row.createCell(0);
            number.setCellValue(12);
            var style = workbook.createCellStyle();
            style.setDataFormat(workbook.createDataFormat().getFormat("0000"));
            number.setCellStyle(style);
            row.createCell(1).setCellValue("测试学生");
            sheet.createRow(2).createCell(0).setCellValue("");
            workbook.write(output);
            var rows =
                    imports.parse(
                            new MockMultipartFile(
                                    "file",
                                    "students.xlsx",
                                    "application/octet-stream",
                                    output.toByteArray()));
            assertEquals(1, rows.size());
            assertEquals("0012", rows.get(0).get("studentNo"));
        }
    }

    @Test
    void duplicateHeadersAreRejectedAfterNormalization() {
        var file =
                new MockMultipartFile(
                        "file",
                        "students.csv",
                        "text/csv",
                        "姓名,name\n甲,乙".getBytes(StandardCharsets.UTF_8));
        assertThrows(BusinessException.class, () -> imports.parse(file));
    }

    @Test
    void chineseTimetableHeadersRespectImportKindAndNormalizeOptions() throws Exception {
        var file =
                new MockMultipartFile(
                        "file",
                        "课表.csv",
                        "text/csv",
                        ("班级编码,课程编码,星期（1～7）,节次,地点编码,开始周,结束周,单双周,教师账号（可空）\n"
                                        + "7-01,IT,星期一,1,LAB01,1,18,单周,teacher1")
                                .getBytes(StandardCharsets.UTF_8));
        var row = imports.parse(file, "timetable").get(0);
        assertEquals("7-01", row.get("classCode"));
        assertFalse(row.containsKey("code"));
        assertEquals("IT", row.get("courseCode"));
        assertEquals("LAB01", row.get("roomCode"));
        assertEquals("1", row.get("weekday"));
        assertEquals("odd", row.get("weekPattern"));
        assertEquals("teacher1", row.get("teacherUsername"));
    }

    @Test
    void generatedChineseTemplatesRoundTripAndKeepTextStudentNumbers() throws Exception {
        Map<String, String> example =
                Map.ofEntries(
                        Map.entry("studentNo", "0012"),
                        Map.entry("name", "测试名称"),
                        Map.entry("classNumber", "01"),
                        Map.entry("code", "7-01"),
                        Map.entry("grade", "七年级"),
                        Map.entry("classCode", "七年级（1）班"),
                        Map.entry("courseCode", "信息科技"),
                        Map.entry("weekday", "星期日"),
                        Map.entry("periodNo", "1"),
                        Map.entry("roomCode", "机房01"),
                        Map.entry("startWeek", "1"),
                        Map.entry("endWeek", "18"),
                        Map.entry("weekPattern", "每周"),
                        Map.entry("teacherUsername", ""));
        for (String kind : new String[] {"students", "classes", "timetable"}) {
            byte[] template = imports.template(kind);
            assertThrows(
                    BusinessException.class,
                    () ->
                            imports.parse(
                                    new MockMultipartFile(
                                            "file",
                                            "template.xlsx",
                                            "application/octet-stream",
                                            template),
                                    kind));
            try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(template));
                    var output = new ByteArrayOutputStream()) {
                assertEquals("填写数据", workbook.getSheetAt(0).getSheetName());
                assertEquals("填写说明", workbook.getSheetAt(1).getSheetName());
                var columns = ImportDefinition.columns(kind);
                for (int columnIndex = 0; columnIndex < columns.size(); columnIndex++) {
                    assertEquals(
                            columns.get(columnIndex).header()
                                    + (columns.get(columnIndex).required() ? "（必填）" : "（选填）"),
                            workbook.getSheetAt(0)
                                    .getRow(0)
                                    .getCell(columnIndex)
                                    .getStringCellValue());
                    workbook.getSheetAt(0)
                            .getRow(1)
                            .getCell(columnIndex)
                            .setCellValue(example.get(columns.get(columnIndex).key()));
                }
                workbook.write(output);
                var row =
                        imports.parse(
                                        new MockMultipartFile(
                                                "file",
                                                "template.xlsx",
                                                "application/octet-stream",
                                                output.toByteArray()),
                                        kind)
                                .get(0);
                if (kind.equals("students")) assertEquals("0012", row.get("studentNo"));
                if (kind.equals("classes")) assertEquals("7-01", row.get("code"));
                if (kind.equals("timetable")) {
                    assertEquals("7", row.get("weekday"));
                    assertEquals("all", row.get("weekPattern"));
                }
            }
        }
    }

    @Test
    void pastedExcelHeaderCanBeReorderedWithoutImportingItAsStudent() throws Exception {
        var rows = imports.parsePaste("姓名\t班内序号\t学号\n张三\t01\t0012\n李四\t02\t0013", "students");
        assertEquals(2, rows.size());
        assertEquals("张三", rows.get(0).get("name"));
        assertEquals("0012", rows.get(0).get("studentNo"));
        assertEquals("01", rows.get(0).get("classNumber"));
    }

    @Test
    void pasteSupportsNamesOnlyAndQuotedCsv() throws Exception {
        var names = imports.parsePaste("张三\n\n李四", "students");
        assertEquals(2, names.size());
        assertEquals("张三", names.get(0).get("name"));
        var quoted = imports.parsePaste("学号,姓名\n0012,\"测试,姓名\"", "students");
        assertEquals("测试,姓名", quoted.get(0).get("name"));
    }

    @Test
    void missingRequiredHeaderExplainsWhichChineseColumnIsMissing() {
        var file =
                new MockMultipartFile(
                        "file",
                        "students.csv",
                        "text/csv",
                        "学号\n0012".getBytes(StandardCharsets.UTF_8));
        var failure = assertThrows(BusinessException.class, () -> imports.parse(file, "students"));
        assertTrue(failure.getMessage().contains("缺少表头：姓名"));
    }

    @Test
    void classNamesCanBeImportedWithoutAnEncodingColumn() throws Exception {
        var rows = imports.parsePaste("班级名称,年级\n七年级（1）班,七年级", "classes");
        assertEquals(1, rows.size());
        assertEquals("七年级（1）班", rows.get(0).get("name"));
        assertNull(rows.get(0).get("code"));
    }

    @Test
    void existingEnglishTemplatesAndChineseClassTemplatesStillWork() throws Exception {
        var english =
                imports.parsePaste(
                        "classCode,courseCode,weekday,periodNo,roomCode,startWeek,endWeek\n"
                                + "7-01,IT,1,1,LAB01,1,18",
                        "timetable");
        assertEquals("7-01", english.get(0).get("classCode"));
        var chinese = imports.parsePaste("班级编码,班级名称\n7-01,七年级（1）班", "classes");
        assertEquals("7-01", chinese.get(0).get("code"));
        assertEquals("七年级（1）班", chinese.get(0).get("name"));
    }
}
