package cn.labmanager.lesson;

import cn.labmanager.persistence.Database;

import org.springframework.boot.CommandLineRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
public class DrawSchemaMigration implements CommandLineRunner {
    private final Database database;

    public DrawSchemaMigration(Database database) {
        this.database = database;
    }

    @Override
    public void run(String... args) throws Exception {
        try (var source = new ClassPathResource("draw_schema.sql").getInputStream()) {
            for (String statement :
                    new String(source.readAllBytes(), StandardCharsets.UTF_8).split(";")) {
                if (statement.isBlank()) continue;
                var table =
                        java.util.regex.Pattern.compile("CREATE TABLE IF NOT EXISTS ([a-z_]+)")
                                .matcher(statement);
                if (!table.find()) throw new IllegalStateException("抽答表升级脚本格式无效");
                if (database.count(
                                "SELECT COUNT(*) FROM information_schema.tables WHERE"
                                        + " table_schema=DATABASE() AND table_name=?",
                                table.group(1))
                        == 0) database.execute(statement);
            }
        }
        // A legacy snapshot records what remains; it cannot reconstruct earlier edits.
        database.execute(
                "INSERT IGNORE INTO"
                    + " lesson_draw_note_events(lesson_id,lesson_student_id,revision,marked,note,event_type,actor_id,occurred_at)"
                    + " SELECT"
                    + " lesson_id,lesson_student_id,revision,marked,note,'imported',updated_by,updated_at"
                    + " FROM lesson_draw_notes");
    }
}
