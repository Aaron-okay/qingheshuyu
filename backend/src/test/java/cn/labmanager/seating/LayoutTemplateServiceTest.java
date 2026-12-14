package cn.labmanager.seating;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

class LayoutTemplateServiceTest {
    private final LayoutTemplateService templates = new LayoutTemplateService();

    @Test
    void allTemplatesNumberDownColumnsAcrossAisles() {
        for (String template : List.of("regular", "center-aisle", "two-aisles")) {
            var seats = seats(template, 3, 4);
            assertEquals(
                    List.of(
                            "1-1", "1-2", "1-3", "2-1", "2-2", "2-3", "3-1", "3-2", "3-3", "4-1",
                            "4-2", "4-3"),
                    seats.stream().map(seat -> seat.get("label")).toList());
            assertEquals("PC-01", seats.get(0).get("deviceCode"));
            assertEquals("PC-02", seats.get(1).get("deviceCode"));
            assertEquals("PC-04", seats.get(3).get("deviceCode"));
            assertEquals(seats.get(0).get("x"), seats.get(1).get("x"));
            assertTrue((int) seats.get(0).get("y") < (int) seats.get(1).get("y"));
            assertTrue((int) seats.get(0).get("x") < (int) seats.get(3).get("x"));
        }
    }

    @Test
    void maximumSizeNumbersOverNinetyNineWithoutDuplicates() {
        var seats = seats("two-aisles", 10, 12);
        assertEquals(120, seats.size());
        assertEquals("10-10", seats.get(99).get("label"));
        assertEquals("PC-100", seats.get(99).get("deviceCode"));
        assertEquals("PC-120", seats.get(119).get("deviceCode"));
        assertEquals(
                120,
                new HashSet<>(seats.stream().map(seat -> seat.get("deviceCode")).toList()).size());
        assertEquals(
                120,
                new HashSet<>(seats.stream().map(seat -> seat.get("itemKey")).toList()).size());
    }

    @Test
    void singleColumnKeepsGroupNumberFixed() {
        assertEquals(
                List.of("1-1", "1-2", "1-3"),
                seats("regular", 3, 1).stream().map(seat -> seat.get("label")).toList());
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> seats(String template, int rows, int columns) {
        var preview =
                templates.generate(
                        Map.of("templateKey", template, "rows", rows, "columns", columns));
        return ((List<Map<String, Object>>) preview.get("items"))
                .stream().filter(item -> item.get("kind").equals("seat")).toList();
    }
}
