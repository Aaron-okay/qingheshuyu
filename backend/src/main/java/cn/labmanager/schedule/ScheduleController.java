package cn.labmanager.schedule;

import cn.labmanager.lesson.LessonService;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ScheduleController {
  private final ScheduleService schedules;
  private final TimetableExportService exports;
  private final LessonService lessons;

  public ScheduleController(ScheduleService schedules, TimetableExportService exports,
      LessonService lessons) {
    this.schedules = schedules;
    this.exports = exports;
    this.lessons = lessons;
  }

  @GetMapping("/timetable/planning/{termId}")
  public Object planning(@PathVariable long termId) {
    return schedules.planning(termId);
  }

  @PostMapping("/timetable/planning/{termId}")
  public Object plan(@PathVariable long termId, @RequestBody Map<String,Object> body) {
    return schedules.plan(termId,body);
  }

  @PostMapping("/timetable/planning/{termId}/swap")
  public void swap(@PathVariable long termId, @RequestBody Map<String,Object> body) {
    schedules.swap(termId,body);
  }

  @GetMapping("/timetable")
  public Object timetable(@RequestParam long termId, @RequestParam String start, @RequestParam String end) {
    return lessons.timetable(start, end, termId);
  }

  @PostMapping("/timetable/entries")
  public Map<String, Object> addEntry(@RequestBody Map<String, Object> body) {
    return schedules.addEntry(body);
  }

  @GetMapping("/timetable/handover/{classId}")
  public Object handoverOptions(@PathVariable long classId) {
    return schedules.handoverOptions(classId);
  }

  @PostMapping("/timetable/handover/{classId}")
  public Object handover(@PathVariable long classId, @RequestBody Map<String, Object> body) {
    return schedules.handover(classId, body);
  }

  @GetMapping("/terms/{termId}/days-off")
  public Map<String, String> daysOff(@PathVariable long termId) {
    return schedules.daysOff(termId);
  }

  @PutMapping("/terms/{termId}/days-off/{date}")
  public Object changeDayOff(@PathVariable long termId,
                             @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                             @RequestBody Map<String, Object> body) {
    return schedules.changeDayOff(termId, date, body);
  }

  @GetMapping("/timetable/export")
  public ResponseEntity<byte[]> export(
      @RequestParam long termId,
      @RequestParam int week,
      @RequestParam(required = false) Long classId,
      @RequestParam(required = false) Long teacherId,
      @RequestParam(required = false) Long roomId)
      throws IOException {
    return ResponseEntity.ok()
        .contentType(
            MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        .header("Content-Disposition", "attachment; filename=timetable.xlsx")
        .body(exports.export(termId, week, classId, teacherId, roomId));
  }

  @PostMapping("/imports/timetable")
  public Map<String, Object> importTimetable(@RequestBody Map<String, Object> body) {
    return schedules.importTimetable(body);
  }

  @GetMapping("/lessons/{lessonId}/adjustments")
  public Object history(@PathVariable long lessonId) {
    return schedules.history(lessonId);
  }

  @PostMapping("/timetable/rules/{entryId}")
  public Object changeRule(@PathVariable long entryId, @RequestParam boolean preview,
      @RequestBody Map<String,Object> body) {
    return schedules.changeRule(entryId, body, preview);
  }

  @PostMapping("/timetable/adjustments")
  public void adjustSet(@RequestParam boolean preview,
                        @RequestBody java.util.List<Map<String,Object>> changes) {
    schedules.adjustSet(changes, preview);
  }

  @PostMapping("/lessons/{lessonId}/adjust")
  public void adjust(@PathVariable long lessonId, @RequestBody Map<String, Object> body) {
    schedules.adjust(lessonId, body);
  }
}
