package cn.labmanager.catalog;

import java.math.BigInteger;
import java.util.*;

public final class ClassRosterOrder {
    private ClassRosterOrder() {}

    public static List<Map<String, Object>> sort(List<Map<String, Object>> students) {
        List<Map<String, Object>> ordered = new ArrayList<>(students);
        Comparator<BigInteger> classNumbers = Comparator.nullsLast(Comparator.naturalOrder());
        ordered.sort(
                Comparator.comparing(ClassRosterOrder::classNumber, classNumbers)
                        .thenComparing(student -> Objects.toString(student.get("student_no"), ""))
                        .thenComparing(student -> new BigInteger(student.get("id").toString())));
        return ordered;
    }

    private static BigInteger classNumber(Map<String, Object> student) {
        String number = Objects.toString(student.get("class_number"), "").trim();
        // Treat only positive integer class numbers as positions; legacy text belongs at the end.
        return number.matches("0*[1-9][0-9]*") ? new BigInteger(number) : null;
    }
}
