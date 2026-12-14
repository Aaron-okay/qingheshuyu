package cn.labmanager.seating;

import cn.labmanager.persistence.Database;

import org.springframework.boot.CommandLineRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
public class ManagementSchemaMigration implements CommandLineRunner {
    private final Database database;

    public ManagementSchemaMigration(Database database) {
        this.database = database;
    }

    @Override
    public void run(String... args) throws Exception {
        try (var source = new ClassPathResource("management_schema.sql").getInputStream()) {
            for (String statement :
                    new String(source.readAllBytes(), StandardCharsets.UTF_8).split(";")) {
                if (statement.isBlank()) continue;
                var table =
                        java.util.regex.Pattern.compile("CREATE TABLE IF NOT EXISTS ([a-z_]+)")
                                .matcher(statement);
                if (!table.find()) throw new IllegalStateException("管理表升级脚本格式无效");
                if (database.count(
                                "SELECT COUNT(*) FROM information_schema.tables WHERE"
                                    + " table_schema=DATABASE() AND table_name=?",
                                table.group(1))
                        == 0) database.execute(statement);
            }
        }
        database.execute(
                "INSERT IGNORE INTO room_devices(room_id,item_key,device_code) SELECT"
                    + " v.room_id,i.item_key,i.device_code FROM room_layout_versions v JOIN"
                    + " layout_items i ON i.layout_version_id=v.id WHERE v.status='published' AND"
                    + " v.version=(SELECT MAX(current.version) FROM room_layout_versions current"
                    + " WHERE current.room_id=v.room_id AND current.status='published') AND"
                    + " i.kind='seat' AND i.device_code IS NOT NULL");
    }
}
