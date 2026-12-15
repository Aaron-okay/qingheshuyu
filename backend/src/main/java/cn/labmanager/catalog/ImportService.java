package cn.labmanager.catalog;

import cn.labmanager.common.BusinessException;

import org.apache.commons.csv.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
public class ImportService {
    public List<Map<String, String>> parse(MultipartFile file) throws IOException {
        return parse(file, null);
    }

    public List<Map<String, String>> parse(MultipartFile file, String kind) throws IOException {
        return parse(file, kind, false);
    }

    public List<Map<String, String>> parse(MultipartFile file, String kind, boolean trackRows)
            throws IOException {
        if (kind != null) ImportDefinition.columns(kind);
        String filename = Objects.toString(file.getOriginalFilename(), "").toLowerCase(Locale.ROOT);
        List<List<String>> cells = new ArrayList<>();
        List<Integer> lineNumbers = new ArrayList<>();
        if (filename.endsWith(".xlsx") || filename.endsWith(".xls")) {
            try (Workbook workbook = WorkbookFactory.create(file.getInputStream())) {
                Sheet sheet = workbook.getSheetAt(0);
                DataFormatter formatter = new DataFormatter();
                if (sheet.getLastRowNum() > 5000) throw new BusinessException("每次最多导入 5000 行");
                for (Row row : sheet) {
                    if (row.getLastCellNum() > 30) throw new BusinessException("表格列数过多，最多 30 列");
                    List<String> values = new ArrayList<>();
                    for (int i = 0; i < row.getLastCellNum(); i++)
                        values.add(formatter.formatCellValue(row.getCell(i)).trim());
                    cells.add(values);
                    lineNumbers.add(row.getRowNum() + 1);
                }
            }
        } else if (filename.endsWith(".csv")) {
            String contents =
                    new String(file.getBytes(), StandardCharsets.UTF_8)
                            .replaceFirst("^\\uFEFF", "");
            try (CSVParser parser = CSVParser.parse(contents, CSVFormat.DEFAULT)) {
                for (CSVRecord record : parser) {
                    if (cells.size() > 5000 || record.size() > 30)
                        throw new BusinessException("文件最多 5000 行、30 列");
                    cells.add(record.toList().stream().map(String::trim).toList());
                    lineNumbers.add(Math.toIntExact(parser.getCurrentLineNumber()));
                }
            }
        } else throw new BusinessException("支持 .xlsx、.xls 和 UTF-8 CSV 文件");
        if (cells.size() < 2) throw new BusinessException("文件应包含表头和至少一行数据");
        return rows(cells, kind, trackRows ? lineNumbers : List.of());
    }

    private List<Map<String, String>> rows(List<List<String>> cells, String kind, List<Integer> lineNumbers) {
        List<String> headers =
                cells.get(0).stream().map(header -> normalizeHeader(header, kind)).toList();
        if (new HashSet<>(headers).size() != headers.size()
                || headers.stream().anyMatch(String::isBlank))
            throw new BusinessException("表头不能为空或重复");
        if (kind != null) {
            List<String> missing =
                    ImportDefinition.columns(kind).stream()
                            .filter(column -> column.required() && !headers.contains(column.key()))
                            .map(ImportDefinition.Column::header)
                            .toList();
            if (!missing.isEmpty())
                throw new BusinessException("缺少表头：" + String.join("、", missing) + "。请使用本页面的中文模板。");
        }
        List<Map<String, String>> rows = new ArrayList<>();
        var seenOriginalRows = new HashSet<String>();
        for (int i = 1; i < cells.size(); i++) {
            List<String> values = cells.get(i);
            if (values.stream().allMatch(String::isBlank)) continue;
            Map<String, String> row = new LinkedHashMap<>();
            for (int j = 0; j < headers.size(); j++)
                row.put(
                        headers.get(j),
                        normalizeValue(headers.get(j), j < values.size() ? values.get(j) : ""));
            if (!lineNumbers.isEmpty()) {
                row.put("_sourceRow", lineNumbers.get(i).toString());
                String original = row.getOrDefault("_originalRow", "");
                if (!original.isBlank() && (!original.matches("[1-9][0-9]{0,5}")
                        || !seenOriginalRows.add(original)))
                    throw new BusinessException("修正表的原始行号重复或无效，请勿修改原始行号");
            }
            rows.add(row);
        }
        if (rows.isEmpty()) throw new BusinessException("没有可导入的数据，请在表头下面填写内容后重新上传。");
        return rows;
    }

    private String normalizeHeader(String header, String kind) {
        header = header.trim().replaceFirst("[（(](可空|选填|必填|1[～~—-]7)[）)]$", "");
        return switch (header) {
            case "原始行号" -> "_originalRow";
            case "姓名", "学生姓名" -> "name";
            case "学号", "答题编号", "答题编号 / 学号", "答题编号/学号" -> "studentNo";
            case "班内序号", "序号" -> "classNumber";
            case "班级编码", "班级编号" -> "timetable".equals(kind) ? "classCode" : "code";
            case "班级名称" -> "name";
            case "年级" -> "grade";
            case "班级" -> "classes".equals(kind) ? "name" : "classCode";
            case "课程", "课程编码", "课程名称" -> "courseCode";
            case "星期" -> "weekday";
            case "节次" -> "periodNo";
            case "地点", "上课地点", "地点编码", "机房编码", "教室编码", "地点名称" -> "roomCode";
            case "开始周" -> "startWeek";
            case "结束周" -> "endWeek";
            case "单双周" -> "weekPattern";
            case "教师账号", "教师用户名" -> "teacherUsername";
            default -> header;
        };
    }

    private String normalizeValue(String key, String value) {
        if (Set.of("classCode", "courseCode", "roomCode", "teacherUsername").contains(key)) {
            String marker = key.equals("teacherUsername") ? "【账号：" : "【编码：";
            int markerPosition = value.lastIndexOf(marker);
            if (markerPosition > 0 && value.endsWith("】"))
                return value.substring(markerPosition + marker.length(), value.length() - 1);
        }
        if (key.equals("periodNo") && value.matches("\\d{1,2} · .+"))
            return value.substring(0, value.indexOf(" · "));
        if (key.equals("weekday")) {
            String weekday = value.replaceFirst("^(星期|周)", "");
            int position = "一二三四五六日".indexOf(weekday);
            if (weekday.length() == 1 && position >= 0) return Integer.toString(position + 1);
            if (weekday.equals("天")) return "7";
        }
        if (key.equals("weekPattern"))
            return switch (value) {
                case "每周", "全部" -> "all";
                case "单周" -> "odd";
                case "双周" -> "even";
                default -> value;
            };
        return value;
    }

    public List<Map<String, String>> parsePaste(String contents, String kind) throws IOException {
        return parsePaste(contents, kind, false);
    }

    public List<Map<String, String>> parsePaste(String contents, String kind, boolean trackRows) throws IOException {
        List<ImportDefinition.Column> columns = ImportDefinition.columns(kind);
        if (contents == null || contents.isBlank() || contents.length() > 1_000_000)
            throw new BusinessException("请粘贴需要导入的内容，每次最多一百万字符。");
        contents = contents.replaceFirst("^\\uFEFF", "").strip();
        String firstLine = contents.lines().findFirst().orElse("");
        char delimiter =
                firstLine.contains("\t")
                        ? '\t'
                        : firstLine.contains("，") && !firstLine.contains(",") ? '，' : ',';
        List<List<String>> cells = new ArrayList<>();
        List<Integer> lineNumbers = new ArrayList<>();
        try (CSVParser parser =
                CSVParser.parse(
                        contents, CSVFormat.DEFAULT.builder().setDelimiter(delimiter).get())) {
            for (CSVRecord record : parser) {
                if (cells.size() >= 5001 || record.size() > 30)
                    throw new BusinessException("每次最多粘贴 5000 行、30 列。");
                if (record.toList().stream().allMatch(String::isBlank)) continue;
                cells.add(record.toList().stream().map(String::trim).toList());
                lineNumbers.add(Math.toIntExact(parser.getCurrentLineNumber()));
            }
        }
        if (cells.isEmpty()) throw new BusinessException("请粘贴需要导入的内容。");
        Set<String> knownKeys =
                new HashSet<>(columns.stream().map(ImportDefinition.Column::key).toList());
        boolean hasHeader =
                cells.get(0).stream()
                        .anyMatch(value -> knownKeys.contains(normalizeHeader(value, kind)));
        if (!hasHeader) {
            List<String> headers =
                    kind.equals("students") && cells.get(0).size() == 1
                            ? List.of("name")
                            : columns.stream().map(ImportDefinition.Column::key).toList();
            cells.add(0, headers);
            lineNumbers.add(0, 0);
        }
        if (cells.size() < 2) throw new BusinessException("表头下面还需要至少一条数据。");
        return rows(cells, kind, trackRows ? lineNumbers : List.of());
    }

    public byte[] template(String kind) throws IOException {
        return template(kind, List.of());
    }

    public byte[] template(String kind, List<Map<String, Object>> periods) throws IOException {
        return template(kind, periods, Map.of());
    }

    public byte[] template(
            String kind, List<Map<String, Object>> periods, Map<String, List<String>> options)
            throws IOException {
        List<ImportDefinition.Column> columns = new java.util.ArrayList<>(ImportDefinition.columns(kind));
        if (kind.equals("timetable") && options.containsKey("teacherUsername"))
            columns.add(new ImportDefinition.Column("teacherUsername","教师账号",true,"请选择已获该班授权的任课教师。"));
        try (Workbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet data = workbook.createSheet("填写数据");
            Sheet instructions = workbook.createSheet("填写说明");
            CellStyle headerStyle = workbook.createCellStyle();
            headerStyle.setFillForegroundColor(IndexedColors.ROYAL_BLUE.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            Font headerFont = workbook.createFont();
            headerFont.setBold(true);
            headerFont.setColor(IndexedColors.WHITE.getIndex());
            headerStyle.setFont(headerFont);
            CellStyle textStyle = workbook.createCellStyle();
            textStyle.setDataFormat(workbook.createDataFormat().getFormat("@"));
            Row headers = data.createRow(0);
            Row blankData = data.createRow(1);
            instructions
                    .createRow(0)
                    .createCell(0)
                    .setCellValue("只填写「填写数据」页，其余页无需填写、不会作为数据导入。表头已注明必填或选填，顺序可以调整。");
            instructions
                    .createRow(1)
                    .createCell(0)
                    .setCellValue("空白行会跳过；已有英文表头仍可使用。预览阶段不会保存，确认后才写入数据库。");
            Map<String, String> optionRanges =
                    createOptionRanges(workbook, columns, options, headerStyle);
            if (!optionRanges.isEmpty())
                instructions
                        .createRow(2)
                        .createCell(0)
                        .setCellValue(
                                "填写数据页可从下拉列表选择已配置的数据；已有数据参考页无需填写。也可手动填写已有名称或编码。选项以下载时的数据为准，设置改变后请重新下载。");
            for (int columnIndex = 0; columnIndex < columns.size(); columnIndex++) {
                ImportDefinition.Column column = columns.get(columnIndex);
                Cell header = headers.createCell(columnIndex);
                header.setCellValue(column.header() + (column.required() ? "（必填）" : "（选填）"));
                header.setCellStyle(headerStyle);
                data.setColumnWidth(columnIndex, 20 * 256);
                data.setDefaultColumnStyle(columnIndex, textStyle);
                blankData.createCell(columnIndex).setCellStyle(textStyle);
                Row guidance = instructions.createRow(columnIndex + 3);
                guidance.createCell(0).setCellValue(column.header());
                guidance.createCell(1).setCellValue(column.required() ? "必填" : "选填");
                guidance.createCell(2).setCellValue(column.guidance());
                String[] fixedOptions =
                        column.key().equals("weekday")
                                ? new String[] {"星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"}
                                : column.key().equals("weekPattern")
                                        ? new String[] {"每周", "单周", "双周"}
                                        : null;
                String optionRange = optionRanges.get(column.key());
                if (optionRange != null || fixedOptions != null) {
                    DataValidationHelper helper = data.getDataValidationHelper();
                    DataValidation validation =
                            helper.createValidation(
                                    optionRange != null
                                            ? helper.createFormulaListConstraint(optionRange)
                                            : helper.createExplicitListConstraint(fixedOptions),
                                    new CellRangeAddressList(1, 5000, columnIndex, columnIndex));
                    validation.setSuppressDropDownArrow(true);
                    validation.setEmptyCellAllowed(true);
                    validation.setShowErrorBox(true);
                    if (optionRange != null) {
                        validation.setErrorStyle(DataValidation.ErrorStyle.WARNING);
                        validation.createErrorBox("请核对填写内容", "可从下拉列表选择，也可填写系统中已有的名称或编码。");
                    } else validation.createErrorBox("填写内容不正确", "请选择下拉列表中的中文选项。");
                    data.addValidationData(validation);
                }
            }
            data.createFreezePane(0, 1);
            instructions.setColumnWidth(0, 22 * 256);
            instructions.setColumnWidth(1, 10 * 256);
            instructions.setColumnWidth(2, 85 * 256);
            if (kind.equals("timetable")) {
                Sheet reference = workbook.createSheet("节次时间参考");
                reference
                        .createRow(0)
                        .createCell(0)
                        .setCellValue("本页无需填写。上下课时间由管理员统一设置，填写数据页只需选节次，管理员请填写教师账号，教师排课默认本人。");
                if (periods.isEmpty())
                    reference
                            .createRow(1)
                            .createCell(0)
                            .setCellValue("未提供当前学期节次，请在系统内选择学期后重新下载模板，或查看教学设置。");
                String[] labels = {"节次序号", "节次名称", "上课时间", "下课时间"};
                Row referenceHeader = reference.createRow(2);
                for (int column = 0; column < labels.length; column++) {
                    Cell cell = referenceHeader.createCell(column);
                    cell.setCellValue(labels[column]);
                    cell.setCellStyle(headerStyle);
                    reference.setColumnWidth(column, 22 * 256);
                }
                for (int index = 0; index < periods.size(); index++) {
                    var period = periods.get(index);
                    Row row = reference.createRow(index + 3);
                    row.createCell(0).setCellValue(period.get("period_no").toString());
                    row.createCell(1).setCellValue(period.get("label").toString());
                    row.createCell(2)
                            .setCellValue(period.get("starts_at").toString().substring(0, 5));
                    row.createCell(3)
                            .setCellValue(period.get("ends_at").toString().substring(0, 5));
                }
            }
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private Map<String, String> createOptionRanges(
            Workbook workbook,
            List<ImportDefinition.Column> columns,
            Map<String, List<String>> options,
            CellStyle headerStyle) {
        Map<String, String> ranges = new LinkedHashMap<>();
        Sheet reference = null;
        int referenceColumn = 0;
        for (var column : columns) {
            List<String> values = options.getOrDefault(column.key(), List.of());
            if (values.isEmpty()) continue;
            if (reference == null) {
                reference = workbook.createSheet("已有数据参考");
                reference
                        .createRow(0)
                        .createCell(0)
                        .setCellValue("本页无需填写，以下为下载时已有的可选数据，不会自动导入。请回到填写数据页使用下拉列表选择。");
                reference
                        .createRow(1)
                        .createCell(0)
                        .setCellValue("同名项目附带编码以便区分；节次选项附带名称与时间。设置改变后请重新下载模板。");
                reference.createRow(2);
                reference.createFreezePane(0, 3);
            }
            Cell header = reference.getRow(2).createCell(referenceColumn);
            header.setCellValue(column.header() + "可选项");
            header.setCellStyle(headerStyle);
            reference.setColumnWidth(referenceColumn, 38 * 256);
            for (int index = 0; index < values.size(); index++) {
                Row row = reference.getRow(index + 3);
                if (row == null) row = reference.createRow(index + 3);
                row.createCell(referenceColumn).setCellValue(values.get(index));
            }
            String columnReference = CellReference.convertNumToColString(referenceColumn);
            Name name = workbook.createName();
            name.setNameName("import_" + column.key());
            name.setRefersToFormula(
                    "'已有数据参考'!$"
                            + columnReference
                            + "$4:$"
                            + columnReference
                            + "$"
                            + (values.size() + 3));
            ranges.put(column.key(), name.getNameName());
            referenceColumn++;
        }
        return ranges;
    }
}
