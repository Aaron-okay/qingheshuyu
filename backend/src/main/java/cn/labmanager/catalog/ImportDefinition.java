package cn.labmanager.catalog;

import cn.labmanager.common.BusinessException;

import java.util.List;

public final class ImportDefinition {
    private ImportDefinition() {}

    public record Column(String key, String header, boolean required, String guidance) {}

    public static List<Column> columns(String kind) {
        return switch (kind) {
            case "students" ->
                    List.of(
                            new Column(
                                    "studentNo",
                                    "学号",
                                    false,
                                    "留空自动生成六位答题编号，例如 100001。自定义学号请用文本格式保留前导零。"),
                            new Column("name", "姓名", true, "每行一位学生，允许同名。"),
                            new Column("classNumber", "班内序号", false, "可不填，例如 01。"));
            case "classes" ->
                    List.of(
                            new Column("code", "班级编码", false, "可不填，系统自动生成。若填写，如 7-01，同学期内必须唯一。"),
                            new Column("name", "班级名称", true, "例如七年级（1）班。"),
                            new Column("grade", "年级", false, "可不填，例如七年级。"));
            case "timetable" ->
                    List.of(
                            new Column("classCode", "班级", true, "填写已有班级的名称或编码。名称重复时请使用编码。"),
                            new Column("courseCode", "课程", true, "填写已有课程的名称或编码。"),
                            new Column("weekday", "星期", true, "填写星期一至星期五，也支持数字 1～5。"),
                            new Column(
                                    "periodNo",
                                    "节次",
                                    true,
                                    "选择管理员设置的节次，无需填写上下课时间；参见节次时间参考页。"),
                            new Column("roomCode", "上课地点", true, "填写已有机房或普通教室的名称或编码。"),
                            new Column("startWeek", "开始周", true, "例如 1，指学期教学周。"),
                            new Column("endWeek", "结束周", true, "例如 18，不得早于开始周。"),
                            new Column("weekPattern", "单双周", false, "填写每周、单周或双周；不填按每周安排。"));
            default -> throw new BusinessException("导入类型无效");
        };
    }

    public static String name(String kind) {
        return switch (kind) {
            case "students" -> "学生名单";
            case "classes" -> "班级名单";
            case "timetable" -> "学期课表";
            default -> throw new BusinessException("导入类型无效");
        };
    }
}
