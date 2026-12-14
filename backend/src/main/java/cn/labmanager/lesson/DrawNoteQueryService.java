package cn.labmanager.lesson;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class DrawNoteQueryService {
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("Asia/Shanghai");
    private final Database database;
    private final AccessControl access;
    private final Clock clock;

    @Autowired
    public DrawNoteQueryService(Database database, AccessControl access) {
        this(database, access, Clock.systemUTC());
    }

    DrawNoteQueryService(Database database, AccessControl access, Clock clock) {
        this.database = database;
        this.access = access;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(Map<String, String> query) {
        String mode = query.getOrDefault("mode", "events");
        if (!List.of("events", "marked").contains(mode))
            throw new BusinessException("请选择有效的标注查看方式");
        int page =
                integer(
                        fields("page", query.getOrDefault("page", "1")),
                        "page",
                        1,
                        Integer.MAX_VALUE);
        int pageSize =
                integer(
                        fields("pageSize", query.getOrDefault("pageSize", "20")),
                        "pageSize",
                        1,
                        100);
        Long classId = optionalId(query.get("classId"));
        String keyword = optionalText(query, "keyword", 100);
        List<Object> parameters = new ArrayList<>();
        boolean events = mode.equals("events");
        String from =
                events
                        ? " FROM lesson_draw_note_events entry JOIN lesson_draw_notes note ON"
                                + " note.lesson_student_id=entry.lesson_student_id AND"
                                + " note.lesson_id=entry.lesson_id JOIN lesson_sessions lesson ON"
                                + " lesson.id=entry.lesson_id JOIN lesson_students participant ON"
                                + " participant.id=entry.lesson_student_id AND"
                                + " participant.lesson_id=entry.lesson_id JOIN users actor ON"
                                + " actor.id=entry.actor_id "
                        : " FROM lesson_draw_notes note JOIN lesson_sessions lesson ON"
                                + " lesson.id=note.lesson_id JOIN lesson_students participant ON"
                                + " participant.id=note.lesson_student_id AND"
                                + " participant.lesson_id=note.lesson_id JOIN users actor ON"
                                + " actor.id=note.updated_by ";
        from +=
                "JOIN classes classroom ON classroom.id=lesson.class_id "
                        + "JOIN courses course ON course.id=lesson.course_id "
                        + "JOIN students student ON student.id=participant.student_id ";
        String where = " WHERE " + access.classFilter("lesson.class_id");
        if (events) {
            LocalDate today = LocalDate.now(clock.withZone(SCHOOL_ZONE));
            LocalDate start = date(query.getOrDefault("start", today.toString()));
            LocalDate end = date(query.getOrDefault("end", today.toString()));
            if (start.isBefore(LocalDate.of(1000, 1, 2)) || end.isAfter(LocalDate.of(9999, 12, 30)))
                throw new BusinessException("日期超出可查询范围");
            if (end.isBefore(start) || ChronoUnit.DAYS.between(start, end) >= 370)
                throw new BusinessException("日期范围必须按先后顺序选择，且不得超过 370 天");
            where += " AND entry.occurred_at>=? AND entry.occurred_at<?";
            parameters.add(
                    start.atStartOfDay(SCHOOL_ZONE)
                            .withZoneSameInstant(ZoneOffset.UTC)
                            .toLocalDateTime());
            parameters.add(
                    end.plusDays(1)
                            .atStartOfDay(SCHOOL_ZONE)
                            .withZoneSameInstant(ZoneOffset.UTC)
                            .toLocalDateTime());
        } else {
            where += " AND note.marked=1";
        }
        if (classId != null) {
            where += " AND lesson.class_id=?";
            parameters.add(classId);
        }
        if (keyword != null) {
            where +=
                    " AND (participant.display_name_snapshot LIKE ? ESCAPE '!' "
                            + "OR student.student_no LIKE ? ESCAPE '!')";
            String search =
                    "%" + keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            parameters.add(search);
            parameters.add(search);
        }
        String source = events ? "entry" : "note";
        String timestamp = events ? "entry.occurred_at" : "note.updated_at";
        long total = database.count("SELECT COUNT(*)" + from + where, parameters.toArray());
        String select =
                "SELECT "
                        + source
                        + ".id,lesson.id lesson_id,participant.id"
                        + " lesson_student_id,participant.student_id,lesson.class_id,(SELECT"
                        + " MIN(result.id) FROM draw_results result JOIN draw_rounds round ON"
                        + " round.id=result.round_id AND round.status='active' WHERE"
                        + " result.lesson_id=lesson.id AND result.lesson_student_id=participant.id"
                        + " AND result.status IN ('selected','answered'))"
                        + " draw_result_id,classroom.name"
                        + " class_name,participant.display_name_snapshot"
                        + " name,student.student_no,course.name"
                        + " course_name,lesson.lesson_date,JSON_UNQUOTE(JSON_EXTRACT(participant.seat_snapshot,'$.seat_label'))"
                        + " seat_label,"
                        + source
                        + ".marked,note.marked current_marked,"
                        + source
                        + ".note,"
                        + (events ? "entry.event_type" : "'current'")
                        + " event_type,"
                        + timestamp
                        + " occurred_at,actor.display_name actor_name,"
                        + source
                        + ".revision";
        parameters.add(pageSize);
        parameters.add((long) (page - 1) * pageSize);
        List<Map<String, Object>> items =
                database.list(
                        select
                                + from
                                + where
                                + " ORDER BY "
                                + timestamp
                                + " DESC,"
                                + source
                                + ".id DESC LIMIT ? OFFSET ?",
                        parameters.toArray());
        for (Map<String, Object> item : items) {
            item.put("marked", DrawNoteService.markedValue(item.get("marked")));
            item.put("current_marked", DrawNoteService.markedValue(item.get("current_marked")));
        }
        return fields("items", items, "total", total, "page", page, "pageSize", pageSize);
    }

    private LocalDate date(String value) {
        try {
            if (!value.matches("\\d{4}-\\d{2}-\\d{2}"))
                throw new DateTimeParseException("Invalid date", value, 0);
            return LocalDate.parse(value);
        } catch (DateTimeParseException exception) {
            throw new BusinessException("日期格式应为 YYYY-MM-DD，并选择有效日期");
        }
    }
}
