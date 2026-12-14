package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import cn.labmanager.security.CurrentUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.time.Instant;
import java.util.*;
import java.util.zip.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class AssessmentImportTest {
  private final Database database = mock(Database.class);
  private final AccessControl access = mock(AccessControl.class);
  private final AssessmentMediaService media = mock(AssessmentMediaService.class);
  private final ObjectMapper mapper = new ObjectMapper();
  private AssessmentBankService bank;
  private AssessmentImportService imports;

  @BeforeEach
  void setup() {
    when(access.user()).thenReturn(new CurrentUser(7, "teacher", "教师", "teacher", false));
    when(database.json(any())).thenAnswer(call -> mapper.writeValueAsString(call.getArgument(0)));
    when(database.parse(anyString()))
        .thenAnswer(call -> mapper.readValue(call.getArgument(0, String.class), Object.class));
    bank = new AssessmentBankService(database, access, mapper, media);
    imports = new AssessmentImportService(database, access, bank, media, mapper);
  }

  @Test
  @SuppressWarnings("unchecked")
  void stagesOnlyValidQuestionsAndKeepsFailedRowsWithTheirOwnImages() throws Exception {
    byte[] png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jH9sAAAAASUVORK5CYII=");
    byte[] data;
    try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(imageWorkbook("通过.png")));
        var output = new ByteArrayOutputStream()) {
      var invalid = workbook.getSheetAt(0).createRow(6);
      invalid.createCell(0).setCellValue("单选");
      invalid.createCell(1).setCellValue("失败行的图片");
      invalid.createCell(2).setCellValue("失败.png");
      invalid.createCell(3).setCellValue("甲");
      invalid.createCell(5).setCellValue("乙");
      invalid.createCell(11).setCellValue("A");
      invalid.createCell(17).setCellValue(8);
      workbook.write(output);
      data = output.toByteArray();
    }
    when(media.store(anyString(), any())).thenReturn(Map.of("url", "/api/assessment-media/" + "a".repeat(32)));
    byte[] packageData = zip(Map.of("题.xlsx", data, "图片/通过.png", png, "图片/失败.png", png));
    var upload = new MockMultipartFile("file", "混合.zip", "application/zip", packageData);
    var preview = imports.preview(upload, true);
    assertNotNull(preview.get("token"));
    assertEquals(1, preview.get("acceptedCount"));
    assertEquals(1, preview.get("failedCount"));
    var issues = (List<Map<String, Object>>) preview.get("errors");
    assertEquals(7, issues.get(0).get("row"));
    assertEquals("难度", issues.get(0).get("column"));
    verify(media).store(eq("通过.png"), any());
    verify(media, never()).store(eq("失败.png"), any());
    var exported = imports.repairFile(upload);
    assertTrue(exported.zipped());
    var names = new HashSet<String>();
    try (var stream = new ZipInputStream(new ByteArrayInputStream(exported.contents()))) {
      for (var entry = stream.getNextEntry(); entry != null; entry = stream.getNextEntry()) {
        names.add(entry.getName());
        if (entry.getName().endsWith(".xlsx")) {
          try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(stream.readAllBytes()))) {
            var sheet = workbook.getSheetAt(0);
            assertEquals(1, sheet.getLastRowNum());
            assertEquals("7", sheet.getRow(1).getCell(AssessmentImportService.HEADERS.size()).getStringCellValue());
            assertEquals("失败.png", sheet.getRow(1).getCell(2).getStringCellValue());
          }
        }
      }
    }
    assertEquals(Set.of("题目修正表.xlsx", "images/失败.png"), names);
  }

  @Test
  @SuppressWarnings("unchecked")
  void chineseTemplateParsesThreeTypesWithoutWritingQuestionsBeforeConfirmation() throws Exception {
    var preview =
        imports.preview(
            new MockMultipartFile(
                "file", "题目.xlsx", "application/octet-stream", imports.template()));
    assertEquals(List.of(), preview.get("errors"));
    var rows = (List<Map<String, Object>>) preview.get("rows");
    assertEquals(3, rows.size());
    assertEquals(List.of(2, 1, 4), rows.stream().map(row -> row.get("difficulty")).toList());
    assertEquals(
        List.of("single", "judgment", "ordering"),
        rows.stream().map(row -> ((AnswerPaper.Question) row.get("body")).type()).toList());
    var ordering = (AnswerPaper.Question) rows.get(2).get("body");
    assertEquals(mapper.valueToTree(List.of("B", "C", "A", "D")), ordering.correct());
    verify(database, never()).insert(eq("assessment_bank_questions"), anyMap());
    verify(database)
        .execute(startsWith("INSERT INTO assessment_import_batches"), any(Object[].class));
  }

  @Test
  @SuppressWarnings("unchecked")
  void importsPythonBlankWeightsAndMultilineReferences() throws Exception {
    try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(imports.template()));
        var output = new ByteArrayOutputStream()) {
      var sheet = workbook.getSheet("填写题目");
      for (int index = 1; index <= 3; index++) sheet.removeRow(sheet.getRow(index));
      var auto = sheet.createRow(1);
      var manual = sheet.createRow(2);
      Map<String, String> automatic = Map.of("题型", "Python 补全", "题干", "补全循环",
          "代码模板", "for i in range(1, {{1}}):\n    total += {{2}}",
          "判分方式", "自动", "标准答案", "[[\"6\"],[\"i\",\"(i)\"]]", "每空分值", "4,6", "分值", "10");
      Map<String, String> manuallyGraded = Map.of("题型", "Python 补全", "题干", "补全两行",
          "代码模板", "    if ready:\n{{1}}", "判分方式", "人工",
          "标准答案", "[[\"        print(1)\\n        print(2)\"]]");
      automatic.forEach((heading, value) -> auto.createCell(AssessmentImportService.HEADERS.indexOf(heading)).setCellValue(value));
      manuallyGraded.forEach((heading, value) -> manual.createCell(AssessmentImportService.HEADERS.indexOf(heading)).setCellValue(value));
      workbook.write(output);
      var preview = imports.preview(new MockMultipartFile("file", "Python.xlsx", "", output.toByteArray()));
      assertEquals(List.of(), preview.get("errors"));
      var rows = (List<Map<String, Object>>) preview.get("rows");
      var autoConfig = ((AnswerPaper.Question) rows.get(0).get("body")).python();
      var manualConfig = ((AnswerPaper.Question) rows.get(1).get("body")).python();
      assertEquals(List.of(4, 6), autoConfig.blanks().stream().map(PythonCompletion.Blank::points).toList());
      assertEquals(List.of("i", "(i)"), autoConfig.blanks().get(1).accepted());
      assertEquals("    if ready:\n{{1}}", manualConfig.template());
      assertEquals(List.of("        print(1)\n        print(2)"), manualConfig.blanks().get(0).accepted());
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void difficultyDropdownAndOldTemplatesAreSupported() throws Exception {
    try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(imports.template()));
        var output = new ByteArrayOutputStream()) {
      var sheet = workbook.getSheet("填写题目");
      assertArrayEquals(
          new String[] {"1", "2", "3", "4", "5"},
          sheet.getDataValidations().get(0).getValidationConstraint().getExplicitListValues());
      int column = AssessmentImportService.HEADERS.indexOf("难度");
      sheet.getRow(0).removeCell(sheet.getRow(0).getCell(column));
      workbook.write(output);
      var result = imports.preview(new MockMultipartFile("file", "旧模板.xlsx", "", output.toByteArray()));
      assertEquals(List.of(), result.get("errors"));
      var rows = (List<Map<String, Object>>) result.get("rows");
      assertEquals(List.of(3, 3, 3), rows.stream().map(row -> row.get("difficulty")).toList());
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void invalidDifficultyIsReportedOnExcelRowsEvenWhenFormattingHidesFraction() throws Exception {
    try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(imports.template()));
        var output = new ByteArrayOutputStream()) {
      var sheet = workbook.getSheet("填写题目");
      int column = AssessmentImportService.HEADERS.indexOf("难度");
      sheet.getRow(0).getCell(column).setCellValue("难度等级");
      var rounded = workbook.createCellStyle();
      rounded.setDataFormat(workbook.createDataFormat().getFormat("0"));
      var fractionalCell = sheet.getRow(1).getCell(column);
      fractionalCell.setCellStyle(rounded);
      fractionalCell.setCellValue(2.1);
      sheet.getRow(2).getCell(column).setCellValue(6);
      sheet.getRow(3).getCell(column).setCellValue(0);
      workbook.write(output);
      var result = imports.preview(new MockMultipartFile("file", "新模板.xlsx", "", output.toByteArray()));
      assertNull(result.get("token"));
      var errors = (List<Map<String, Object>>) result.get("errors");
      assertEquals(List.of(2, 3, 4), errors.stream().map(row -> row.get("row")).toList());
      assertTrue(errors.stream().allMatch(row -> row.get("message").toString().contains("难度")));
      verify(database, never()).execute(anyString(), any(Object[].class));
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void missingImageReportsExcelRowAndCreatesNoImportOrMedia() throws Exception {
    byte[] sheet = imageWorkbook("第一题.png");
    var result =
        imports.preview(
            new MockMultipartFile("file", "题目.xlsx", "application/octet-stream", sheet));
    assertNull(result.get("token"));
    var error = ((List<Map<String, Object>>) result.get("errors")).get(0);
    assertEquals(2, error.get("row"));
    assertTrue(error.get("message").toString().contains("第一题.png"));
    verify(database, never()).execute(anyString(), any(Object[].class));
    verify(media, never()).store(anyString(), any());
  }

  @Test
  @SuppressWarnings("unchecked")
  void zipImageIsStoredAndReferencedByTheNormalizedQuestion() throws Exception {
    byte[] png =
        Base64.getDecoder()
            .decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aF9sAAAAASUVORK5CYII=");
    String url = "/api/assessment-media/" + "a".repeat(32);
    when(media.store(eq("第一题.png"), any())).thenReturn(Map.of("url", url));
    byte[] zip = zip(Map.of("题目.xlsx", imageWorkbook("第一题.png"), "图片/第一题.png", png));
    var preview = imports.preview(new MockMultipartFile("file", "图片题.zip", "application/zip", zip));
    assertEquals(List.of(), preview.get("errors"));
    var question =
        (AnswerPaper.Question) ((List<Map<String, Object>>) preview.get("rows")).get(0).get("body");
    assertEquals(url, question.image());
    assertEquals("看图选择", question.prompt());
  }

  @Test
  void zipTraversalAndDuplicateImageNamesAreRejectedBeforeWriting() throws Exception {
    var malicious =
        new MockMultipartFile(
            "file", "bad.zip", "application/zip", zip(Map.of("../outside.png", new byte[] {1})));
    assertThrows(BusinessException.class, () -> imports.preview(malicious));
    verify(database, never()).execute(anyString(), any(Object[].class));
    verify(media, never()).store(anyString(), any());
  }

  @Test
  void confirmationIsIdempotentAndNeverImportsAnExpiredPreview() throws Exception {
    var question =
        fields(
            "id",
            "q1",
            "type",
            "judgment",
            "prompt",
            "题干",
            "options",
            List.of(fields("id", "true", "text", "正确"), fields("id", "false", "text", "错误")),
            "correct",
            "true",
            "score",
            5,
            "explanation",
            "");
    var items = List.of(fields("body", question, "grade", "七年级", "chapter", "", "knowledge", "", "difficulty", 5));
    var batch =
        fields(
            "payload",
            mapper.writeValueAsString(items),
            "expires_at",
            Instant.now().plusSeconds(600).toString(),
            "consumed_at",
            null);
    when(database.one(anyString(), any(Object[].class))).thenReturn(batch);
    assertEquals(1, imports.confirm("token").get("count"));
    batch.put("consumed_at", Instant.now().toString());
    assertEquals(1, imports.confirm("token").get("count"));
    verify(database, times(1)).insert(eq("assessment_bank_questions"), argThat(row -> row.get("difficulty").equals(5)));
    batch.put("consumed_at", null);
    batch.put("expires_at", Instant.now().minusSeconds(1).toString());
    assertThrows(BusinessException.class, () -> imports.confirm("token"));
    verify(database, times(1)).insert(eq("assessment_bank_questions"), anyMap());
  }

  @Test
  void optionValidationRejectsAmbiguityAndFractionalScores() {
    var body =
        fields(
            "type",
            "single",
            "prompt",
            "题干",
            "options",
            List.of(fields("id", "A", "text", "甲"), fields("id", "A", "text", "乙")),
            "correct",
            "A",
            "score",
            10);
    assertThrows(BusinessException.class, () -> bank.validate(body, "q1"));
    body.put("options", List.of(fields("id", "A", "text", "甲"), fields("id", "B", "text", "乙")));
    body.put("score", 1.5);
    assertThrows(BusinessException.class, () -> bank.validate(body, "q1"));
    body.put("score", 10);
    body.put("correct", "foreign");
    assertThrows(BusinessException.class, () -> bank.validate(body, "q1"));
  }

  private byte[] imageWorkbook(String filename) throws Exception {
    try (var workbook = new XSSFWorkbook();
        var output = new ByteArrayOutputStream()) {
      var sheet = workbook.createSheet("填写题目");
      var header = sheet.createRow(0);
      for (int i = 0; i < AssessmentImportService.HEADERS.size(); i++)
        header.createCell(i).setCellValue(AssessmentImportService.HEADERS.get(i));
      var row = sheet.createRow(1);
      for (int i = 0; i < AssessmentImportService.HEADERS.size(); i++)
        row.createCell(i).setCellValue("");
      row.getCell(0).setCellValue("单选");
      row.getCell(1).setCellValue("看图选择");
      row.getCell(2).setCellValue(filename);
      row.getCell(3).setCellValue("甲");
      row.getCell(5).setCellValue("乙");
      row.getCell(11).setCellValue("A");
      workbook.write(output);
      return output.toByteArray();
    }
  }

  private byte[] zip(Map<String, byte[]> files) throws Exception {
    var output = new ByteArrayOutputStream();
    try (var zip = new ZipOutputStream(output)) {
      for (var entry : files.entrySet()) {
        zip.putNextEntry(new ZipEntry(entry.getKey()));
        zip.write(entry.getValue());
        zip.closeEntry();
      }
    }
    return output.toByteArray();
  }
}
