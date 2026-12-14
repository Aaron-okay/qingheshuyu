package cn.labmanager.seating;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

final class SeatColumnOrder {
    private SeatColumnOrder() {}

    static List<Map<String, Object>> sort(List<Map<String, Object>> seats) {
        List<Map<String, Object>> byColumn =
                new ArrayList<>(
                        seats.stream().filter(seat -> "seat".equals(seat.get("kind"))).toList());
        byColumn.sort(Comparator.comparingDouble(SeatColumnOrder::centerX));
        List<Map<String, Object>> ordered = new ArrayList<>();
        int columnStart = 0;
        while (columnStart < byColumn.size()) {
            double anchorX = centerX(byColumn.get(columnStart));
            int columnEnd = columnStart + 1;
            // A small drag offset must not split one physical column into multiple groups.
            while (columnEnd < byColumn.size() && centerX(byColumn.get(columnEnd)) - anchorX <= 10)
                columnEnd++;
            List<Map<String, Object>> column =
                    new ArrayList<>(byColumn.subList(columnStart, columnEnd));
            column.sort(
                    Comparator.comparingDouble((Map<String, Object> seat) -> number(seat, "y"))
                            .thenComparingDouble(SeatColumnOrder::centerX));
            ordered.addAll(column);
            columnStart = columnEnd;
        }
        return ordered;
    }

    private static double centerX(Map<String, Object> seat) {
        return number(seat, "x") + number(seat, "width") / 2;
    }

    private static double number(Map<String, Object> seat, String key) {
        return ((Number) seat.get(key)).doubleValue();
    }
}
