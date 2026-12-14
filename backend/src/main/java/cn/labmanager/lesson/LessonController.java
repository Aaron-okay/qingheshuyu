package cn.labmanager.lesson;

import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/lessons")
public class LessonController {
    private final LessonService lessons;
    private final DrawNoteService drawNotes;
    private final SchoolDisciplinePolicy discipline;

    public LessonController(LessonService lessons, DrawNoteService drawNotes, SchoolDisciplinePolicy discipline) {
        this.lessons = lessons;
        this.drawNotes = drawNotes;
        this.discipline = discipline;
    }

    @GetMapping("/discipline-policy")
    public Map<String, Boolean> disciplinePolicy() {
        return discipline.current();
    }

    @PutMapping("/discipline-policy")
    public void changeDisciplinePolicy(@RequestBody Map<String, Object> body) {
        discipline.change(body);
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam String start, @RequestParam String end) {
        return lessons.lessons(start, end);
    }

    @PostMapping
    public Map<String, String> create(@RequestBody Map<String, Object> body) {
        return Map.of("id", Long.toString(lessons.create(body)));
    }

    @GetMapping("/{lessonId}")
    public Map<String, Object> detail(@PathVariable long lessonId) {
        return lessons.detail(lessonId);
    }

    @PostMapping("/{lessonId}/start")
    public void start(@PathVariable long lessonId) {
        lessons.start(lessonId);
    }

    @PostMapping("/{lessonId}/draw")
    public Map<String, Object> draw(
            @PathVariable long lessonId, @RequestBody Map<String, Object> body) {
        return lessons.draw(lessonId, body);
    }

    @PostMapping("/{lessonId}/answers")
    public Map<String, String> answer(
            @PathVariable long lessonId, @RequestBody Map<String, Object> body) {
        return Map.of("id", Long.toString(lessons.answer(lessonId, body)));
    }

    @PutMapping("/{lessonId}/draw-results/{resultId}/note")
    public Map<String, Object> saveDrawNote(
            @PathVariable long lessonId,
            @PathVariable long resultId,
            @RequestBody Map<String, Object> body) {
        return drawNotes.save(lessonId, resultId, body);
    }

    @PostMapping("/{lessonId}/behaviors")
    public Map<String, String> behavior(
            @PathVariable long lessonId, @RequestBody Map<String, Object> body) {
        return Map.of("id", Long.toString(lessons.behavior(lessonId, body)));
    }

    @GetMapping("/{lessonId}/draw-results/{resultId}/note-history")
    public List<Map<String, Object>> drawNoteHistory(
            @PathVariable long lessonId, @PathVariable long resultId) {
        return drawNotes.history(lessonId, resultId);
    }

    @PostMapping("/{lessonId}/review")
    public Map<String, String> review(
            @PathVariable long lessonId, @RequestBody Map<String, Object> body) {
        return Map.of("id", Long.toString(lessons.review(lessonId, body)));
    }
}
