package cn.labmanager.catalog;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

class ClassRosterOrderTest {
    @Test
    void ordersClassNumbersNumericallyWithoutChangingTheSourceRoster() {
        var students =
                new ArrayList<>(
                        List.of(
                                student("110", "100110", "10"),
                                student("102", "100102", "2"),
                                student("111", "100111", "11"),
                                student("101", "100101", "1"),
                                student("109", "100109", "9")));
        var original = List.copyOf(students);

        assertEquals(
                List.of("101", "102", "109", "110", "111"),
                identifiers(ClassRosterOrder.sort(students)));
        assertEquals(original, students);
    }

    @Test
    void acceptsLeadingZerosAndWhitespaceAsTheSameNumericSequence() {
        var students =
                List.of(
                        student("10", "100010", "010"),
                        student("2", "100002", "0002"),
                        student("9", "100009", "9"),
                        student("1", "100001", " 01 "));

        assertEquals(List.of("1", "2", "9", "10"), identifiers(ClassRosterOrder.sort(students)));
    }

    @Test
    void keepsMissingAndInvalidNumbersAfterPositiveClassNumbers() {
        var students =
                List.of(
                        student("6", "100006", "2a"),
                        student("3", "100003", "0"),
                        student("5", "100005", "甲"),
                        student("2", "100002", ""),
                        student("4", "100004", "-1"),
                        student("1", "100001", null),
                        student("8", "100008", "2"),
                        student("7", "100007", "1"));

        assertEquals(
                List.of("7", "8", "1", "2", "3", "4", "5", "6"),
                identifiers(ClassRosterOrder.sort(students)));
    }

    @Test
    void breaksRepeatedClassNumbersByStudentNumberAndNumericStudentId() {
        var students =
                List.of(
                        student("10", "100001", "01"),
                        student("2", "100003", "1"),
                        student("9", "100001", "001"),
                        student("3", "100002", "1"));

        assertEquals(List.of("9", "10", "3", "2"), identifiers(ClassRosterOrder.sort(students)));
    }

    @Test
    void sortsTwentyDigitNumbersWithoutLongOverflow() {
        var students =
                List.of(
                        student("3", "100003", "99999999999999999999"),
                        student("2", "100002", "92233720368547758080"),
                        student("4", "100004", "9"),
                        student("1", "100001", "10000000000000000000"));

        assertEquals(List.of("4", "1", "2", "3"), identifiers(ClassRosterOrder.sort(students)));
    }

    private List<Object> identifiers(List<Map<String, Object>> students) {
        return students.stream().map(student -> student.get("id")).toList();
    }

    private Map<String, Object> student(String id, String studentNumber, String classNumber) {
        Map<String, Object> student = new LinkedHashMap<>();
        student.put("id", id);
        student.put("student_no", studentNumber);
        student.put("class_number", classNumber);
        return student;
    }
}
