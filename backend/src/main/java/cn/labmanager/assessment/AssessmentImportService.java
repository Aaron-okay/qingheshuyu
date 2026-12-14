package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;

import cn.labmanager.common.BusinessException;
import cn.labmanager.common.ImportRepairWorkbook;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.zip.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class AssessmentImportService {
  public static final List<String> HEADERS =
      List.of(
          "题型", "题干", "题干图片", "选项A", "选项A图片", "选项B", "选项B图片", "选项C", "选项C图片", "选项D", "选项D图片",
          "标准答案", "解析", "分值", "年级", "章节", "知识点", "难度",
          "代码模板", "判分方式", "每空分值");
  private static final List<String> PICTURE_COLUMNS =
      List.of("题干图片", "选项A图片", "选项B图片", "选项C图片", "选项D图片");
  private static final int UPLOAD_LIMIT = 5 * 1024 * 1024;
  private final Database database;
  private final AccessControl access;
  private final AssessmentBankService bank;
  private final AssessmentMediaService media;
  private final ObjectMapper mapper;

  public AssessmentImportService(
      Database database,
      AccessControl access,
      AssessmentBankService bank,
      AssessmentMediaService media,
      ObjectMapper mapper) {
    this.database = database;
    this.access = access;
    this.bank = bank;
    this.media = media;
    this.mapper = mapper;
  }

  public byte[] template() throws IOException {
    try (var workbook = new XSSFWorkbook();
        var output = new ByteArrayOutputStream()) {
      var sheet = workbook.createSheet("填写题目");
      var header = sheet.createRow(0);
      for (int i = 0; i < HEADERS.size(); i++) {
        header.createCell(i).setCellValue(HEADERS.get(i));
        sheet.setColumnWidth(i, (i == 1 || i == 12 ? 55 : 20) * 256);
      }
      String[][] examples = {
        {
          "单选",
          "保留原文件并复制到另一文件夹，应使用什么操作？",
          "",
          "复制后粘贴",
          "",
          "剪切后粘贴",
          "",
          "重命名",
          "",
          "删除文件",
          "",
          "A",
          "复制会保留原文件。",
          "10",
          "七年级",
          "文件管理",
          "复制与移动",
          "2"
        },
        {
          "判断",
          "公共电脑使用完个人账号后需要退出。",
          "",
          "正确",
          "",
          "错误",
          "",
          "",
          "",
          "",
          "",
          "正确",
          "退出账号可以保护个人信息。",
          "5",
          "七年级",
          "信息安全",
          "账号安全",
          "1"
        },
        {
          "排序",
          "把复制文件的步骤按顺序排列。",
          "",
          "打开目标文件夹",
          "",
          "选中文件",
          "",
          "执行复制",
          "",
          "执行粘贴",
          "",
          "B,C,A,D",
          "先选中并复制，再打开目标位置粘贴。",
          "10",
          "七年级",
          "文件管理",
          "操作步骤",
          "4"
        }
      };
      for (int i = 0; i < examples.length; i++) {
        var row = sheet.createRow(i + 1);
        for (int j = 0; j < examples[i].length; j++) row.createCell(j).setCellValue(examples[i][j]);
      }
      sheet.createFreezePane(0, 1);
      sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, 3, 0, HEADERS.size() - 1));
      int difficultyColumn = HEADERS.indexOf("难度");
      var validationHelper = sheet.getDataValidationHelper();
      var difficultyValidation =
          validationHelper.createValidation(
              validationHelper.createExplicitListConstraint(new String[] {"1", "2", "3", "4", "5"}),
              new org.apache.poi.ss.util.CellRangeAddressList(1, 2000, difficultyColumn, difficultyColumn));
      difficultyValidation.setSuppressDropDownArrow(true);
      difficultyValidation.setEmptyCellAllowed(true);
      difficultyValidation.setShowErrorBox(true);
      difficultyValidation.createErrorBox("难度无效", "请选择 1～5，5 最难；留空默认 3。");
      sheet.addValidationData(difficultyValidation);
      var instructions = workbook.createSheet("填写说明");
      String[] notes = {
        "删除或替换示例行，空白行无需填写；最多导入 200 道题。",
        "题型：单选、判断、排序、Python 补全；题干文字和题干图片至少填写一项。",
        "单选答案填 A/B/C/D；判断填 正确/错误；排序填 B,C,A,D 这样的完整顺序。",
        "Python 补全：代码模板用 {{1}}、{{2}} 标记空格。判分方式填 自动 或 人工。",
        "自动判分示例：标准答案填 [[\"6\"],[\"i\",\"(i)\"]]；每空分值填 4,6；题目分值填 10。人工判分可留空每空分值及标准答案。",
        "判断题选项A、B可留空，自动使用正确、错误。每题分值可留空，默认10。",
        "难度：1～5 的整数，1 最简单、5 最难；留空或旧模板没有该列时默认 3。",
        "有图片时，将题目.xlsx与图片文件夹打包ZIP上传；图片栏填文件名，例如 第一题.png。",
        "每题可有一张题干图片，每个选项可有一张图片；支持PNG/JPG/GIF。",
        "单张图片小于4MB，宽高不超过4096像素；整个ZIP或Excel不超过5MB。",
        "年级、章节、知识点、解析选填。导入预览检查无误后，再确认保存。",
        "本模板前3行是可导入的文字示例，不需要图片；已发布试卷不会随题库编辑而变化。"
      };
      instructions.setColumnWidth(0, 120 * 256);
      for (int i = 0; i < notes.length; i++)
        instructions.createRow(i).createCell(0).setCellValue(notes[i]);
      workbook.write(output);
      return output.toByteArray();
    }
  }

  @Transactional
  public Map<String, Object> preview(MultipartFile file) throws IOException {
    return preview(file, false);
  }

  private record ImportSource(byte[] workbook, Map<String, byte[]> pictures, boolean zipped) {}
  private record ReviewedRows(List<Map<String, String>> accepted, List<Map<String, String>> rejected,
      List<ImportRepairWorkbook.Issue> issues) {}
  record RepairDownload(byte[] contents, boolean zipped) {}

  private ImportSource readSource(MultipartFile file) throws IOException {
    if (file.isEmpty() || file.getSize() > UPLOAD_LIMIT)
      throw new BusinessException("导入文件不能为空且不得超过 5 MB");
    byte[] spreadsheet = null;
    var pictures = new LinkedHashMap<String, byte[]>();
    String filename = Objects.toString(file.getOriginalFilename(), "").toLowerCase(Locale.ROOT);
    if (filename.endsWith(".xlsx")) spreadsheet = file.getBytes();
    else if (filename.endsWith(".zip")) {
      int total = 0, count = 0;
      try (var zip = new ZipInputStream(file.getInputStream(), Charset.forName("GB18030"))) {
        for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
          if (++count > 150) throw new BusinessException("压缩包文件过多，最多150个");
          String name = entry.getName().replace('\\', '/');
          if (name.startsWith("/")
              || Arrays.asList(name.split("/")).contains("..")
              || name.contains(":")) throw new BusinessException("压缩包包含不安全的路径");
          if (entry.isDirectory()
              || name.startsWith("__MACOSX/")
              || name.substring(name.lastIndexOf('/') + 1).startsWith(".")) continue;
          byte[] bytes = zip.readNBytes(5 * 1024 * 1024 + 1);
          total += bytes.length;
          if (bytes.length > 5 * 1024 * 1024 || total > 20 * 1024 * 1024)
            throw new BusinessException("压缩包展开后过大，请分批导入");
          String basename = name.substring(name.lastIndexOf('/') + 1);
          if (basename.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            if (spreadsheet != null) throw new BusinessException("压缩包只能包含一份Excel题目表");
            spreadsheet = bytes;
          } else {
            if (pictures.putIfAbsent(basename, bytes) != null)
              throw new BusinessException("图片文件名重复：" + basename);
          }
        }
      } catch (BusinessException exception) {
        throw exception;
      } catch (Exception exception) {
        throw new BusinessException("压缩包无法读取，请使用标准ZIP格式");
      }
    } else throw new BusinessException("请上传中文Excel模板（.xlsx）或含图片的ZIP包");
    if (spreadsheet == null) throw new BusinessException("没有找到Excel题目表");
    return new ImportSource(spreadsheet, pictures, filename.endsWith(".zip"));
  }

  private ReviewedRows reviewRows(List<Map<String, String>> rows, Map<String, byte[]> pictures) {
    var accepted = new ArrayList<Map<String, String>>();
    var rejected = new ArrayList<Map<String, String>>();
    var issues = new ArrayList<ImportRepairWorkbook.Issue>();
    var duplicates = new HashMap<List<String>, Integer>();
    var imageErrors = new HashMap<String, String>();
    for (var row : rows) {
      if (!row.get("题干").isBlank() || !row.get("题干图片").isBlank())
        duplicates.merge(identity(row), 1, Integer::sum);
    }
    for (var row : rows) {
      int number = Integer.parseInt(row.get("_row"));
      int issuesBefore = issues.size();
      if (row.containsKey("_formulaColumn"))
        issues.add(new ImportRepairWorkbook.Issue(number, row.get("_formulaColumn"), "请粘贴为文本或数值，不要使用公式"));
      if (duplicates.getOrDefault(identity(row), 0) > 1)
        issues.add(new ImportRepairWorkbook.Issue(number, "题干 / 题干图片", "同一文件内存在重复题干，请删除多余行或修改题干"));
      for (String column : PICTURE_COLUMNS) {
        String image = row.get(column);
        if (image.isBlank()) continue;
        String reason = imageErrors.computeIfAbsent(image, name -> pictureIssue(name, pictures));
        if (!reason.isEmpty()) issues.add(new ImportRepairWorkbook.Issue(number, column, reason));
      }
      try {
        convert(row, Map.of());
      } catch (NumberFormatException failure) {
        issues.add(new ImportRepairWorkbook.Issue(number, "分值", "分值必须是整数"));
      } catch (BusinessException failure) {
        String message = failure.getMessage();
        issues.add(new ImportRepairWorkbook.Issue(number, questionColumn(message), message));
      }
      (issues.size() == issuesBefore ? accepted : rejected).add(row);
    }
    return new ReviewedRows(accepted, rejected, issues);
  }

  private static List<String> identity(Map<String, String> row) {
    return List.of(row.get("题型").replaceFirst("题$", ""), row.get("题干"), row.get("题干图片"));
  }

  private static String pictureIssue(String name, Map<String, byte[]> pictures) {
    if (!pictures.containsKey(name)) return "未找到文件：" + name;
    if (name.length() > 180) return "图片文件名过长";
    try {
      AssessmentMediaService.validate(pictures.get(name));
      return "";
    } catch (BusinessException failure) {
      return failure.getMessage();
    }
  }

  private static String questionColumn(String message) {
    if (message.contains("代码模板") || message.contains("空格设置")) return "代码模板";
    if (message.contains("判分方式")) return "判分方式";
    if (message.contains("每空分值")) return "每空分值";
    for (String column : List.of("难度", "题型", "题干", "分值", "解析", "年级", "章节", "知识点"))
      if (message.contains(column)) return column;
    if (message.contains("答案") || message.contains("排序") || message.contains("作答选项"))
      return "标准答案";
    if (message.contains("选项") || message.contains("步骤")) return "选项";
    return "整行";
  }

  @Transactional
  public Map<String, Object> preview(MultipartFile file, boolean allowPartial) throws IOException {
    var source = readSource(file);
    var rows = parse(source.workbook);
    var review = reviewRows(rows, source.pictures);
    String token = null;
    List<?> visibleRows = rows;
    if (!review.accepted.isEmpty() && (allowPartial || review.issues.isEmpty())) {
      var normalized = stageAccepted(review.accepted, source.pictures);
      token = storePreview(normalized);
      visibleRows = normalized;
    }
    var errors = review.issues.stream().map(issue -> fields(
        "row", issue.row(), "column", issue.column(), "message", issue.message())).toList();
    return fields("rows", visibleRows, "errors", errors, "token", token,
        "acceptedCount", review.accepted.size(), "failedCount", review.rejected.size(),
        "retryArchive", source.zipped);
  }

  private List<Map<String, Object>> stageAccepted(List<Map<String, String>> rows,
      Map<String, byte[]> pictures) {
    var urls = new HashMap<String, String>();
    var used = pictureNames(rows);
    for (String name : used)
      urls.put(name, media.store(name, pictures.get(name)).get("url").toString());
    var normalized = new ArrayList<Map<String, Object>>();
    for (var row : rows) normalized.add(convert(row, urls));
    return normalized;
  }

  private String storePreview(List<Map<String, Object>> normalized) {
    String token = UUID.randomUUID().toString().replace("-", "");
    database.execute(
        "INSERT INTO assessment_import_batches(id,owner_id,payload,expires_at) VALUES(?,?,?,?)",
        token,
        access.user().id(),
        database.json(normalized),
        LocalDateTime.ofInstant(Instant.now().plusSeconds(1800), ZoneOffset.UTC));
    return token;
  }

  private static Set<String> pictureNames(List<Map<String, String>> rows) {
    var used = new LinkedHashSet<String>();
    for (var row : rows) for (String column : PICTURE_COLUMNS) {
      String name = row.get(column);
      if (!name.isBlank()) used.add(name);
    }
    return used;
  }

  RepairDownload repairFile(MultipartFile file) throws IOException {
    var source = readSource(file);
    var review = reviewRows(parse(source.workbook), source.pictures);
    if (review.rejected.isEmpty()) throw new BusinessException("没有可下载的失败行");
    var columns = HEADERS.stream().map(header -> new ImportRepairWorkbook.Column(header, header)).toList();
    var lines = review.rejected.stream().map(row -> new ImportRepairWorkbook.Line(
        Integer.parseInt(row.get("_row")), row)).toList();
    byte[] spreadsheet = ImportRepairWorkbook.create("填写题目", columns, lines, review.issues,
        "仅包含失败行。修改填写题目页后重新上传；原始行号用于定位。若正确行还未保存，请先保存通过的题目。");
    if (!source.zipped) return new RepairDownload(spreadsheet, false);
    try (var buffer = new ByteArrayOutputStream()) {
      try (var zip = new ZipOutputStream(buffer, StandardCharsets.UTF_8)) {
        zip.setLevel(Deflater.BEST_COMPRESSION);
        zipEntry(zip, "题目修正表.xlsx", spreadsheet);
        for (String image : pictureNames(review.rejected))
          if (pictureIssue(image, source.pictures).isEmpty())
            zipEntry(zip, "images/" + image, source.pictures.get(image));
      }
      return new RepairDownload(buffer.toByteArray(), true);
    }
  }

  private static void zipEntry(ZipOutputStream zip, String name, byte[] contents) throws IOException {
    zip.putNextEntry(new ZipEntry(name));
    zip.write(contents);
    zip.closeEntry();
  }

  private List<Map<String, String>> parse(byte[] spreadsheet) {
    var rows = new ArrayList<Map<String, String>>();
    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(spreadsheet))) {
      var sheet = workbook.getSheet("填写题目");
      if (sheet == null) sheet = workbook.getSheetAt(0);
      var formatter = new DataFormatter(Locale.CHINA);
      var columns = new HashMap<String, Integer>();
      if (sheet.getRow(0) == null) throw new BusinessException("第一行须为中文表头");
      for (var cell : sheet.getRow(0))
        columns.put(formatter.formatCellValue(cell).trim(), cell.getColumnIndex());
      if (!columns.containsKey("难度")) {
        Integer difficultyColumn = columns.getOrDefault("难度等级", columns.get("difficulty"));
        if (difficultyColumn != null) columns.put("难度", difficultyColumn);
      }
      for (String required : List.of("题型", "题干", "标准答案"))
        if (!columns.containsKey(required)) throw new BusinessException("缺少表头：" + required);
      if (sheet.getLastRowNum() > 2000) throw new BusinessException("表格行数过多，请移除多余空行");
      var originalRows = new HashSet<Integer>();
      for (int rowIndex = 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
        var source = sheet.getRow(rowIndex);
        if (source == null) continue;
        var row = new LinkedHashMap<String, String>();
        for (String header : HEADERS) {
          var cell = columns.containsKey(header) ? source.getCell(columns.get(header)) : null;
          if (cell != null && cell.getCellType() == CellType.FORMULA)
            row.putIfAbsent("_formulaColumn", header);
          String value =
              cell == null
                  ? ""
                  : cell.getCellType() == CellType.FORMULA
                      ? "=" + cell.getCellFormula()
                  : header.equals("难度") && cell.getCellType() == CellType.NUMERIC
                      ? Double.toString(cell.getNumericCellValue())
                      : header.equals("代码模板")
                          ? formatter.formatCellValue(cell)
                          : formatter.formatCellValue(cell).trim();
          row.put(header, value);
        }
        if (row.values().stream().allMatch(String::isBlank)) continue;
        var original = columns.containsKey(ImportRepairWorkbook.ORIGINAL_ROW)
            ? formatter.formatCellValue(source.getCell(columns.get(ImportRepairWorkbook.ORIGINAL_ROW))).trim() : "";
        if (!original.isBlank() && !original.matches("[1-9][0-9]{0,5}"))
          throw new BusinessException("原始行号无效，请勿修改修正表中的原始行号");
        int number = original.isBlank() ? rowIndex + 1 : Integer.parseInt(original);
        if (!originalRows.add(number)) throw new BusinessException("原始行号不能重复");
        row.put("_row", Integer.toString(number));
        rows.add(row);
        if (rows.size() > 200) throw new BusinessException("每批最多导入200道题");
      }
    } catch (BusinessException exception) {
      throw exception;
    } catch (Exception exception) {
      throw new BusinessException("Excel文件无法读取，请重新下载模板填写");
    }
    if (rows.isEmpty()) throw new BusinessException("表格中没有题目");
    return rows;
  }

  private Map<String, Object> convert(Map<String, String> row, Map<String, String> images) {
    String type =
        switch (row.get("题型")) {
          case "单选", "单选题" -> "single";
          case "判断", "判断题" -> "judgment";
          case "排序", "排序题" -> "ordering";
          case "Python 补全", "Python补全", "Python 补全题", "Python补全题", "编程填空" -> PythonCompletion.TYPE;
          default -> throw new BusinessException("题型须为单选、判断、排序或 Python 补全");
        };
    var options = new ArrayList<Map<String, Object>>();
    for (String letter : List.of("A", "B", "C", "D")) {
      String text = row.getOrDefault("选项" + letter, ""),
          name = row.getOrDefault("选项" + letter + "图片", "");
      if (type.equals("judgment")) {
        if (letter.equals("A")) options.add(fields("id", "true", "text", "正确", "image", null));
        else if (letter.equals("B"))
          options.add(fields("id", "false", "text", "错误", "image", null));
      } else if (!text.isBlank() || !name.isBlank())
        options.add(
            fields(
                "id",
                letter,
                "text",
                text.isBlank() && images.isEmpty() ? "图片选项" : text,
                "image",
                images.get(name)));
    }
    String correct = row.get("标准答案").replace('，', ',').replace(" ", "").toUpperCase(Locale.ROOT);
    Object answer =
        type.equals("ordering")
            ? Arrays.asList(correct.split(","))
            : type.equals("judgment")
                ? switch (correct) {
                  case "正确", "对", "A", "TRUE" -> "true";
                  case "错误", "错", "B", "FALSE" -> "false";
                  default -> throw new BusinessException("判断题答案须为正确或错误");
                }
                : correct;
    String prompt = row.get("题干");
    if (prompt.isBlank() && images.isEmpty() && !row.get("题干图片").isBlank()) prompt = "图片题";
    var body =
        fields(
            "type",
            type,
            "prompt",
            prompt,
            "options",
            options,
            "correct",
            answer,
            "explanation",
            row.get("解析"),
            "score",
            row.get("分值").isBlank() ? 10 : Integer.parseInt(row.get("分值")),
            "image",
            images.get(row.get("题干图片")));
    if (PythonCompletion.TYPE.equals(type)) {
      body.put("python", pythonConfig(row));
      body.put("correct", null);
      body.put("options", List.of());
    }
    var normalized = bank.validate(body, UUID.randomUUID().toString().replace("-", ""));
    return fields(
        "row",
        Integer.parseInt(row.get("_row")),
        "grade",
        Objects.toString(cn.labmanager.common.Values.optionalText(row, "年级", 40), ""),
        "chapter",
        Objects.toString(cn.labmanager.common.Values.optionalText(row, "章节", 100), ""),
        "knowledge",
        Objects.toString(cn.labmanager.common.Values.optionalText(row, "知识点", 100), ""),
        "difficulty",
        AssessmentBankService.difficulty(row.get("难度"), AssessmentBankService.DEFAULT_DIFFICULTY),
        "body",
        normalized);
  }

  private PythonCompletion.Config pythonConfig(Map<String, String> row) {
    String template = row.get("代码模板");
    int count = PythonCompletion.blankCount(template);
    String mode = switch (row.get("判分方式")) {
      case "", "自动", "auto" -> "auto";
      case "人工", "manual" -> "manual";
      default -> throw new BusinessException("判分方式须填写自动或人工");
    };
    var answers = new ArrayList<List<String>>();
    String rawAnswers = row.get("标准答案");
    if (!rawAnswers.isBlank()) {
      try {
        var parsed = mapper.readTree(rawAnswers);
        if (!parsed.isArray() || parsed.size() != count) throw new IllegalArgumentException();
        for (var variants : parsed) {
          if (!variants.isArray()) throw new IllegalArgumentException();
          var accepted = new ArrayList<String>();
          for (var variant : variants) {
            if (!variant.isTextual()) throw new IllegalArgumentException();
            accepted.add(variant.textValue());
          }
          answers.add(accepted);
        }
      } catch (Exception exception) {
        throw new BusinessException("标准答案须按空填写 JSON，例如 [[\"6\"],[\"i\",\"(i)\"]]");
      }
    }
    String[] points = row.get("每空分值").replace('，', ',').split(",", -1);
    if (mode.equals("auto") && points.length != count)
      throw new BusinessException("每空分值数量须与空格数量相同");
    var blanks = new ArrayList<PythonCompletion.Blank>();
    for (int index = 0; index < count; index++) {
      int value;
      try {
        value = mode.equals("manual") ? 0 : Integer.parseInt(points[index].trim());
      } catch (NumberFormatException exception) {
        throw new BusinessException("每空分值须为整数");
      }
      blanks.add(new PythonCompletion.Blank(index + 1, value, answers.isEmpty() ? List.of() : answers.get(index)));
    }
    return new PythonCompletion.Config(template, mode, blanks);
  }

  @Transactional
  public Map<String, Object> confirm(String token) {
    return confirm(token, Map.of());
  }

  @Transactional
  public Map<String, Object> confirm(String token, Map<String, Object> visibilityRequest) {
    var batch =
        database.one(
            "SELECT * FROM assessment_import_batches WHERE id=? AND owner_id=? FOR UPDATE",
            token,
            access.user().id());
    var items =
        mapper.convertValue(
            database.parse(batch.get("payload").toString()),
            new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, Object>>>() {});
    var chapters = items.stream().map(item -> Objects.toString(item.get("chapter"), "")).distinct().toList();
    Map<String, Object> result = Map.of("count", items.size(), "chapters", chapters);
    if (batch.get("consumed_at") != null) return result;
    var visibility = QuestionSharing.setting(database, access.user(), visibilityRequest, null);
    if (Instant.parse(batch.get("expires_at").toString()).isBefore(Instant.now()))
      throw new BusinessException("预览已过期，请重新上传");
    for (var item : items) {
      var body =
          mapper.convertValue(
              item.get("body"),
              new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
      var question = bank.validate(body, body.get("id").toString());
      // A chapter groups independent questions; it is not an import replacement key.
      database.insert(
          "assessment_bank_questions",
          fields(
              "owner_id",
              access.user().id(),
              "course_id", visibility.courseId(),
              "shared_to_course", visibility.shared() ? 1 : 0,
              "grade",
              item.get("grade"),
              "chapter",
              item.get("chapter"),
              "knowledge",
              item.get("knowledge"),
              "difficulty",
              AssessmentBankService.difficulty(
                  item.get("difficulty"), AssessmentBankService.DEFAULT_DIFFICULTY),
              "body",
              database.json(question)));
    }
    database.execute(
        "UPDATE assessment_import_batches SET consumed_at=UTC_TIMESTAMP(3) WHERE id=?", token);
    access.audit("import_questions", "assessment_question", 0);
    return result;
  }
}
