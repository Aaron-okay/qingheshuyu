package cn.labmanager.assessment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/student-assessment")
public class StudentNoteController {
  private final StudentNoteService notes;

  public StudentNoteController(StudentNoteService notes) {
    this.notes = notes;
  }

  public record NoteRequest(
      @NotBlank @Size(max = 4000) String content, @NotNull @PositiveOrZero Long revision) {}

  @GetMapping("/attempts/{id}/notes")
  public Object attemptNotes(@PathVariable long id) {
    return notes.forAttempt(id);
  }

  @PutMapping("/attempts/{id}/notes/{questionKey}")
  public Object save(
      @PathVariable long id,
      @PathVariable String questionKey,
      @Valid @RequestBody NoteRequest body) {
    return notes.save(id, questionKey, body.content(), body.revision());
  }

  @GetMapping("/notes")
  public Object list(
      @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "") String keyword) {
    return notes.list(page, keyword);
  }

  @DeleteMapping("/notes/{id}")
  public void remove(@PathVariable long id) {
    notes.remove(id);
  }
}
