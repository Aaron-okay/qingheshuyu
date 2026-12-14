package cn.labmanager.security;

import cn.labmanager.persistence.Database;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/preferences/theme")
public class ThemeController {
    private static final Set<String> THEMES = Set.of("doodle", "sunshine", "cloud");
    private final Database database;
    private final AccessControl access;

    public ThemeController(Database database, AccessControl access) {
        this.database = database;
        this.access = access;
    }

    public record ThemeRequest(@NotBlank @Pattern(regexp = "doodle|sunshine|cloud") String theme) {}

    @GetMapping
    public Map<String, String> currentTheme() {
        var settings =
                database.list(
                        "SELECT JSON_UNQUOTE(JSON_EXTRACT(`value`,'$.theme')) AS theme FROM"
                            + " system_settings WHERE setting_key=?",
                        settingKey());
        String theme = settings.isEmpty() ? "doodle" : String.valueOf(settings.get(0).get("theme"));
        return Map.of("theme", THEMES.contains(theme) ? theme : "doodle");
    }

    @PutMapping
    public Map<String, String> saveTheme(@Valid @RequestBody ThemeRequest body) {
        // Scope the key to the authenticated account, never to a caller-supplied user ID.
        database.execute(
                "INSERT INTO system_settings (setting_key,`value`,updated_by) VALUES (?,?,?) ON"
                    + " DUPLICATE KEY UPDATE"
                    + " `value`=VALUES(`value`),version=version+1,updated_by=VALUES(updated_by)",
                settingKey(),
                database.json(Map.of("theme", body.theme())),
                access.user().id());
        return Map.of("theme", body.theme());
    }

    private String settingKey() {
        return "user.theme." + access.user().id();
    }
}

