package cn.labmanager.seating;

import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class SeatingController {
    private final LayoutService layouts;
    private final LayoutTemplateService templates;
    private final AccessControl access;
    private final Database database;
    private final LayoutDraftService drafts;
    private final DeviceService devices;

    public SeatingController(
            LayoutService layouts,
            LayoutTemplateService templates,
            AccessControl access,
            Database database,
            LayoutDraftService drafts,
            DeviceService devices) {
        this.layouts = layouts;
        this.templates = templates;
        this.access = access;
        this.database = database;
        this.drafts = drafts;
        this.devices = devices;
    }

    @GetMapping("/layout-templates")
    public List<LayoutTemplateService.Template> templates() {
        return templates.templates();
    }

    @PostMapping("/rooms/{roomId}/layout/preview-template")
    public Map<String, Object> previewTemplate(
            @PathVariable long roomId, @RequestBody Map<String, Object> body) {
        return layouts.previewTemplate(roomId, body);
    }

    @GetMapping("/rooms/{roomId}/layout/draft")
    public Map<String, Object> draft(@PathVariable long roomId) {
        return drafts.get(roomId);
    }

    @PutMapping("/rooms/{roomId}/layout/draft")
    public Map<String, Object> draftSave(
            @PathVariable long roomId, @RequestBody Map<String, Object> body) {
        return drafts.save(roomId, body);
    }

    @DeleteMapping("/rooms/{roomId}/layout/draft")
    public void draftDiscard(@PathVariable long roomId, @RequestParam int revision) {
        drafts.discard(roomId, revision);
    }

    @GetMapping("/rooms/{roomId}/devices")
    public List<Map<String, Object>> devices(@PathVariable long roomId) {
        return devices.list(roomId);
    }

    @PutMapping("/rooms/{roomId}/devices/{itemKey}/fault")
    public void fault(
            @PathVariable long roomId,
            @PathVariable String itemKey,
            @RequestBody Map<String, Object> body) {
        devices.fault(roomId, itemKey, body);
    }

    @GetMapping("/rooms/{roomId}/devices/{itemKey}/history")
    public List<Map<String, Object>> deviceHistory(
            @PathVariable long roomId, @PathVariable String itemKey) {
        return devices.history(roomId, itemKey);
    }

    @GetMapping("/rooms/{roomId}/layout")
    public Map<String, Object> layout(@PathVariable long roomId) {
        return layouts.layout(roomId);
    }

    @PostMapping("/rooms/{roomId}/layout")
    public Map<String, String> save(
            @PathVariable long roomId, @RequestBody Map<String, Object> body) {
        return Map.of("id", Long.toString(layouts.save(roomId, body)));
    }

    @GetMapping("/classes/{classId}/seating")
    public Map<String, Object> plan(@PathVariable long classId, @RequestParam long roomId) {
        return layouts.plan(classId, roomId);
    }

    @PostMapping("/classes/{classId}/seating")
    public Map<String, String> savePlan(
            @PathVariable long classId, @RequestBody Map<String, Object> body) {
        return Map.of("id", Long.toString(layouts.savePlan(classId, body)));
    }

    @PostMapping("/classes/{classId}/seating/apply-template")
    public Map<String, String> applyTemplate(
            @PathVariable long classId, @RequestBody Map<String, Object> body) {
        return layouts.applyTemplate(classId, body);
    }

    @PostMapping("/seating/{planId}/publish")
    public void publish(@PathVariable long planId) {
        layouts.publish(planId);
    }
}
