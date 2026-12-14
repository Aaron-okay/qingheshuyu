package cn.labmanager.maintenance;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/maintenance/backups")
public class BackupController {
    private final BackupService backups;

    public BackupController(BackupService backups) {
        this.backups = backups;
    }

    @GetMapping
    public Map<String, Object> list() throws Exception {
        return backups.list();
    }

    @PostMapping
    public Map<String, Object> create() throws Exception {
        return backups.manual();
    }

    @GetMapping("/{filename}")
    public ResponseEntity<FileSystemResource> download(@PathVariable String filename)
            throws Exception {
        var file = backups.download(filename);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename).build().toString())
                .body(new FileSystemResource(file));
    }
}
