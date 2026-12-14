package cn.labmanager.lesson;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/draw-notes")
public class DrawNoteController {
    private final DrawNoteQueryService notes;

    public DrawNoteController(DrawNoteQueryService notes) {
        this.notes = notes;
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam Map<String, String> query) {
        return notes.list(query);
    }
}
