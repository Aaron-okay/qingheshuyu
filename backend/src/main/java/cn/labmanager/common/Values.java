package cn.labmanager.common;

import java.util.*;

public final class Values {
    private static final Map<String, String> FIELD_LABELS =
            Map.ofEntries(
                    Map.entry("classCode", "班级"),
                    Map.entry("courseCode", "课程"),
                    Map.entry("roomCode", "上课地点"),
                    Map.entry("weekday", "星期"),
                    Map.entry("periodNo", "节次"),
                    Map.entry("startWeek", "开始周"),
                    Map.entry("endWeek", "结束周"),
                    Map.entry("weekPattern", "单双周"),
                    Map.entry("teacherUsername", "教师账号"),
                    Map.entry("studentNo", "学号"),
                    Map.entry("classNumber", "班内序号"),
                    Map.entry("code", "编码"),
                    Map.entry("name", "名称"),
                    Map.entry("grade", "年级"),
                    Map.entry("count", "抽取人数"),
                    Map.entry("note", "备注"),
                    Map.entry("revision", "记录版本"),
                    Map.entry("retentionDays", "口令表保留天数"),
                    Map.entry("effectiveFrom", "生效日期"),
                    Map.entry("text", "粘贴内容"));

    private static String label(String key) {
        return FIELD_LABELS.getOrDefault(key, key);
    }

    private Values() {}

    public static Map<String, Object> fields(Object... entries) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2)
            fields.put(entries[i].toString(), entries[i + 1]);
        return fields;
    }

    public static long id(Object value) {
        try {
            long identifier = Long.parseLong(String.valueOf(value));
            if (identifier > 0) return identifier;
        } catch (NumberFormatException ignored) {
        }
        throw new BusinessException("请选择有效的数据项");
    }

    public static Long optionalId(Object value) {
        return value == null || value.toString().isBlank() ? null : id(value);
    }

    public static String text(Map<String, ?> body, String key, int maximumLength) {
        String value = Objects.toString(body.get(key), "").trim();
        if (value.isEmpty() || value.length() > maximumLength)
            throw new BusinessException(label(key) + " 不能为空且不得超过 " + maximumLength + " 字符");
        return value;
    }

    public static String optionalText(Map<String, ?> body, String key, int maximumLength) {
        String value = Objects.toString(body.get(key), "").trim();
        if (value.length() > maximumLength) throw new BusinessException(label(key) + " 超出长度限制");
        return value.isEmpty() ? null : value;
    }

    public static int integer(Map<String, ?> body, String key, int minimum, int maximum) {
        int value;
        try {
            value = Integer.parseInt(Objects.toString(body.get(key), ""));
        } catch (NumberFormatException exception) {
            throw new BusinessException(label(key) + " 必须是整数");
        }
        if (value < minimum || value > maximum)
            throw new BusinessException(label(key) + " 必须在 " + minimum + "～" + maximum + " 之间");
        return value;
    }

    public static String choice(Map<String, ?> body, String key, String... choices) {
        String value = text(body, key, 40);
        if (!List.of(choices).contains(value)) throw new BusinessException(label(key) + " 选项无效");
        return value;
    }
}
