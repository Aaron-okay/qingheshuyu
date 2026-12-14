package cn.labmanager.seating;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;

import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class LayoutTemplateService {
    public record Template(
            String key,
            String name,
            String description,
            int defaultRows,
            int defaultColumns,
            int minimumColumns) {}

    private static final List<Template> TEMPLATES =
            List.of(
                    new Template("regular", "整齐排列", "每列一组，从前往后编号，适合开阔机房", 6, 6, 1),
                    new Template("center-aisle", "中间通道", "左右分区，中间留一条通道", 6, 6, 2),
                    new Template("two-aisles", "双通道分区", "分为三个区域，保留两条通道", 6, 9, 3));

    public List<Template> templates() {
        return TEMPLATES;
    }

    public Map<String, Object> generate(Map<String, Object> body) {
        String templateKey = text(body, "templateKey", 40);
        Template template =
                TEMPLATES.stream()
                        .filter(item -> item.key().equals(templateKey))
                        .findFirst()
                        .orElseThrow(() -> new BusinessException("请选择有效的布局模板"));
        int rowCount = integer(body, "rows", 1, 10);
        int columnCount = integer(body, "columns", template.minimumColumns(), 12);
        Set<Integer> aisleAfterColumns =
                switch (templateKey) {
                    case "center-aisle" -> Set.of(columnCount / 2);
                    case "two-aisles" -> Set.of(columnCount / 3, columnCount * 2 / 3);
                    default -> Set.of();
                };
        int seatWidth = 100, seatHeight = 68, columnPitch = 120, rowPitch = 88, aisleWidth = 80;
        int seatBlockWidth = columnCount * columnPitch - 20 + aisleAfterColumns.size() * aisleWidth;
        int canvasWidth = Math.max(1000, seatBlockWidth + 80);
        int canvasHeight = Math.max(680, rowCount * rowPitch + 188);
        int startX = (canvasWidth - seatBlockWidth) / 2;
        List<Map<String, Object>> items = new ArrayList<>();
        items.add(item("teacher-desk", "desk", "讲台 / 教师机", "", 60, 24, canvasWidth - 120, 50));
        int columnX = startX;
        for (int column = 0; column < columnCount; column++) {
            for (int row = 0; row < rowCount; row++) {
                int seatNumber = column * rowCount + row + 1;
                items.add(
                        item(
                                "seat-" + seatNumber,
                                "seat",
                                (column + 1) + "-" + (row + 1),
                                "PC-" + String.format(Locale.ROOT, "%02d", seatNumber),
                                columnX,
                                108 + row * rowPitch,
                                seatWidth,
                                seatHeight));
            }
            columnX += columnPitch;
            if (aisleAfterColumns.contains(column + 1)) {
                items.add(
                        item(
                                "aisle-" + column,
                                "aisle",
                                "通道",
                                "",
                                columnX,
                                98,
                                aisleWidth - 20,
                                rowCount * rowPitch));
                columnX += aisleWidth;
            }
        }
        items.add(
                item("entry-door", "door", "入口", "", canvasWidth - 72, canvasHeight - 76, 48, 56));
        return fields(
                "templateKey",
                templateKey,
                "rows",
                rowCount,
                "columns",
                columnCount,
                "width",
                canvasWidth,
                "height",
                canvasHeight,
                "items",
                items,
                "seatCount",
                rowCount * columnCount);
    }

    private Map<String, Object> item(
            String key,
            String kind,
            String label,
            String deviceCode,
            int x,
            int y,
            int width,
            int height) {
        return fields(
                "itemKey",
                key,
                "kind",
                kind,
                "label",
                label,
                "deviceCode",
                deviceCode,
                "x",
                x,
                "y",
                y,
                "width",
                width,
                "height",
                height,
                "rotation",
                0,
                "usable",
                1);
    }
}
