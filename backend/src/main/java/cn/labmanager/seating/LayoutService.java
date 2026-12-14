package cn.labmanager.seating;

import static cn.labmanager.common.Values.*;

import cn.labmanager.catalog.ClassRosterOrder;
import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

@Service
public class LayoutService {
    private final Database database;
    private final AccessControl access;
    private final LayoutTemplateService templates;

    public LayoutService(Database database, AccessControl access, LayoutTemplateService templates) {
        this.database = database;
        this.access = access;
        this.templates = templates;
    }

    @Transactional
    public Map<String, String> applyTemplate(long classId, Map<String, Object> body) {
        access.administrator();
        access.classAccess(classId);
        database.one("SELECT id FROM classes WHERE id=? AND status='active' FOR UPDATE", classId);
        long roomId = id(body.get("roomId"));
        String mode = choice(body, "mode", "ordered", "random");
        Map<String, Object> preview = previewTemplate(roomId, body);
        long layoutId = save(roomId, preview);
        long planId =
                savePlan(
                        classId,
                        fields(
                                "layoutId",
                                layoutId,
                                "mode",
                                mode.equals("random") ? "random" : "preserve"));
        return Map.of("layoutId", Long.toString(layoutId), "planId", Long.toString(planId));
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> previewTemplate(long roomId, Map<String, Object> body) {
        access.administrator();
        database.one("SELECT id FROM rooms WHERE id=? AND kind='lab' AND status='active'", roomId);
        var preview = templates.generate(body);
        var known =
                database.list(
                        "SELECT item_key,device_code FROM room_devices WHERE room_id=?", roomId);
        Map<String, String> keys = new HashMap<>();
        known.forEach(
                device ->
                        keys.put(
                                device.get("device_code").toString(),
                                device.get("item_key").toString()));
        for (var item : (List<Map<String, Object>>) preview.get("items")) {
            if (item.get("kind").equals("seat"))
                item.put(
                        "itemKey",
                        keys.getOrDefault(
                                item.get("deviceCode").toString(), "device-" + UUID.randomUUID()));
        }
        return preview;
    }

    public Map<String, Object> layout(long roomId) {
        List<Map<String, Object>> versions =
                database.list(
                        "SELECT id,room_id,version,width,height,status FROM room_layout_versions"
                            + " WHERE room_id=? AND status='published' ORDER BY version DESC LIMIT"
                            + " 1",
                        roomId);
        var reserved =
                database.list(
                        "SELECT device_code FROM room_devices WHERE room_id=? ORDER BY id", roomId);
        if (versions.isEmpty())
            return fields(
                    "layout",
                    null,
                    "items",
                    List.of(),
                    "reservedDeviceCodes",
                    reserved.stream().map(row -> row.get("device_code")).toList());
        Map<String, Object> layout = versions.get(0);
        return fields(
                "layout",
                layout,
                "items",
                items(id(layout.get("id"))),
                "reservedDeviceCodes",
                reserved.stream().map(row -> row.get("device_code")).toList());
    }

    public List<Map<String, Object>> items(long layoutId) {
        var layoutItems =
                database.list(
                        "SELECT"
                            + " i.id,i.item_key,i.kind,i.label,i.device_code,i.x,i.y,i.width,i.height,i.rotation,i.usable,"
                            + " COALESCE(JSON_EXTRACT(i.props,'$.locked'),false)"
                            + " locked,COALESCE(d.fault_status,'normal')"
                            + " fault_status,d.fault_type,d.fault_reason,COALESCE(d.revision,0)"
                            + " device_revision FROM layout_items i JOIN room_layout_versions v ON"
                            + " v.id=i.layout_version_id LEFT JOIN room_devices d ON"
                            + " d.room_id=v.room_id AND d.item_key=i.item_key WHERE"
                            + " i.layout_version_id=? ORDER BY i.y,i.x,i.id",
                        layoutId);
        return layoutItems.stream()
                .map(
                        source -> {
                            Map<String, Object> item = new LinkedHashMap<>(source);
                            item.put(
                                    "locked",
                                    "true".equalsIgnoreCase(Objects.toString(source.get("locked")))
                                            || Objects.equals(source.get("locked"), 1));
                            return item;
                        })
                .toList();
    }

    private BigDecimal coordinate(
            Map<String, Object> item, String key, double minimum, double maximum) {
        BigDecimal value;
        try {
            value = new BigDecimal(Objects.toString(item.get(key), ""));
        } catch (NumberFormatException exception) {
            throw new BusinessException("布局坐标必须为数字");
        }
        if (value.doubleValue() < minimum || value.doubleValue() > maximum || value.scale() > 2)
            throw new BusinessException("布局坐标、大小或角度超出范围");
        return value;
    }

    @Transactional
    public long save(long roomId, Map<String, Object> body) {
        access.administrator();
        database.one(
                "SELECT id FROM rooms WHERE id=? AND kind='lab' AND status='active' FOR UPDATE",
                roomId);
        var prior =
                database.list(
                        "SELECT id FROM room_layout_versions WHERE room_id=? AND status='published'"
                                + " ORDER BY version DESC LIMIT 1",
                        roomId);
        Long previousId = prior.isEmpty() ? null : id(prior.get(0).get("id"));
        if (body.containsKey("baseLayoutId")
                && !Objects.equals(optionalId(body.get("baseLayoutId")), previousId))
            throw new BusinessException(
                    org.springframework.http.HttpStatus.CONFLICT, "机房布局已更新，请先刷新；你的草稿仍保留");
        var knownDevices =
                database.list(
                        "SELECT item_key,device_code FROM room_devices WHERE room_id=?", roomId);
        Map<String, String> knownKeys = new HashMap<>();
        Map<String, String> knownCodes = new HashMap<>();
        knownDevices.forEach(
                device -> {
                    knownKeys.put(
                            device.get("item_key").toString(),
                            device.get("device_code").toString());
                    knownCodes.put(
                            device.get("device_code").toString(),
                            device.get("item_key").toString());
                });
        int width = integer(body, "width", 400, 2400), height = integer(body, "height", 300, 1600);
        if (!(body.get("items") instanceof List<?> rawItems)
                || rawItems.isEmpty()
                || rawItems.size() > 300) throw new BusinessException("布局需要 1～300 个对象");
        long version =
                database.count(
                        "SELECT COALESCE(MAX(version),0)+1 FROM room_layout_versions WHERE"
                                + " room_id=?",
                        roomId);
        long layoutId =
                database.insert(
                        "room_layout_versions",
                        fields(
                                "room_id",
                                roomId,
                                "version",
                                version,
                                "width",
                                width,
                                "height",
                                height,
                                "status",
                                "published",
                                "published_at",
                                LocalDateTime.now(ZoneOffset.UTC),
                                "created_by",
                                access.user().id()));
        Set<String> itemKeys = new HashSet<>(),
                seatLabels = new HashSet<>(),
                deviceCodes = new HashSet<>();
        List<Map<String, Object>> seats = new ArrayList<>();
        for (Object raw : rawItems) {
            if (!(raw instanceof Map<?, ?>)) throw new BusinessException("布局对象格式错误");
            @SuppressWarnings("unchecked")
            Map<String, Object> item = (Map<String, Object>) raw;
            String kind =
                    choice(item, "kind", "seat", "desk", "door", "wall", "aisle", "text", "zone");
            String label = text(item, "label", 80), itemKey = text(item, "itemKey", 64);
            if (!itemKeys.add(itemKey)) throw new BusinessException("布局对象键不能重复");
            BigDecimal x = coordinate(item, "x", 0, width),
                    y = coordinate(item, "y", 0, height),
                    itemWidth = coordinate(item, "width", 10, width),
                    itemHeight = coordinate(item, "height", 10, height);
            if (x.add(itemWidth).doubleValue() > width || y.add(itemHeight).doubleValue() > height)
                throw new BusinessException("对象超出了画布边界");
            String deviceCode = optionalText(item, "deviceCode", 40);
            if (deviceCode != null && !deviceCodes.add(deviceCode))
                throw new BusinessException("机位编号不能重复");
            if (kind.equals("seat")) {
                if (deviceCode == null) throw new BusinessException("电脑编号不能为空");
                if (knownKeys.containsKey(itemKey) && !knownKeys.get(itemKey).equals(deviceCode))
                    throw new BusinessException("已保存电脑的 PC 编号固定，位置编号可以调整");
                if (knownCodes.containsKey(deviceCode)
                        && !knownCodes.get(deviceCode).equals(itemKey))
                    throw new BusinessException("该电脑编号已使用，请恢复原电脑或使用新编号");
                if (!knownKeys.containsKey(itemKey)) {
                    database.insert(
                            "room_devices",
                            fields(
                                    "room_id",
                                    roomId,
                                    "item_key",
                                    itemKey,
                                    "device_code",
                                    deviceCode));
                    knownKeys.put(itemKey, deviceCode);
                    knownCodes.put(deviceCode, itemKey);
                }
                if (!seatLabels.add(label)) throw new BusinessException("座位名称不能重复");
                for (Map<String, Object> other : seats)
                    if (x.doubleValue() < (double) other.get("right")
                            && x.doubleValue() + itemWidth.doubleValue()
                                    > (double) other.get("left")
                            && y.doubleValue() < (double) other.get("bottom")
                            && y.doubleValue() + itemHeight.doubleValue()
                                    > (double) other.get("top"))
                        throw new BusinessException("座位不能相互重叠");
                seats.add(
                        fields(
                                "left",
                                x.doubleValue(),
                                "top",
                                y.doubleValue(),
                                "right",
                                x.doubleValue() + itemWidth.doubleValue(),
                                "bottom",
                                y.doubleValue() + itemHeight.doubleValue()));
            }
            database.insert(
                    "layout_items",
                    fields(
                            "layout_version_id",
                            layoutId,
                            "item_key",
                            itemKey,
                            "kind",
                            kind,
                            "label",
                            label,
                            "device_code",
                            deviceCode,
                            "x",
                            x,
                            "y",
                            y,
                            "width",
                            itemWidth,
                            "height",
                            itemHeight,
                            "rotation",
                            coordinate(item, "rotation", -360, 360),
                            "usable",
                            integer(item, "usable", 0, 1),
                            "props",
                            database.json(
                                    fields("locked", Boolean.TRUE.equals(item.get("locked"))))));
        }
        if (previousId != null) inheritPlans(previousId, layoutId);
        if (body.containsKey("draftRevision")) {
            int revision = integer(body, "draftRevision", 0, Integer.MAX_VALUE);
            var drafts =
                    database.list(
                            "SELECT revision FROM layout_drafts WHERE room_id=? AND user_id=? FOR"
                                    + " UPDATE",
                            roomId,
                            access.user().id());
            if ((drafts.isEmpty() && revision != 0)
                    || (!drafts.isEmpty()
                            && ((Number) drafts.get(0).get("revision")).intValue() != revision))
                throw new BusinessException(
                        org.springframework.http.HttpStatus.CONFLICT, "草稿在其他窗口已修改，请刷新后发布");
            database.execute(
                    "DELETE FROM layout_drafts WHERE room_id=? AND user_id=?",
                    roomId,
                    access.user().id());
        }
        access.audit("publish", "layout", layoutId);
        return layoutId;
    }

    private boolean available(Map<String, Object> item) {
        return "seat".equals(item.get("kind"))
                && ((Number) item.get("usable")).intValue() == 1
                && !"fault".equals(item.get("fault_status"));
    }

    private void inheritPlans(long previousId, long layoutId) {
        var sources =
                database.list(
                        "SELECT p.id,p.class_id,p.status FROM seating_plans p WHERE"
                                + " p.layout_version_id=? AND p.status<>'archived' AND NOT EXISTS"
                                + " (SELECT 1 FROM seating_plans newer WHERE"
                                + " newer.layout_version_id=p.layout_version_id AND"
                                + " newer.class_id=p.class_id AND newer.status<>'archived' AND"
                                + " newer.version>p.version) ORDER BY p.class_id",
                        previousId);
        Map<String, Long> newSeats = new HashMap<>();
        for (var seat : items(layoutId))
            if (available(seat)) newSeats.put(seat.get("item_key").toString(), id(seat.get("id")));
        for (var source : sources) {
            long classId = id(source.get("class_id"));
            database.one("SELECT id FROM classes WHERE id=? FOR UPDATE", classId);
            var assignments =
                    database.list(
                            "SELECT a.student_id,i.item_key,a.locked FROM seating_assignments a"
                                + " JOIN layout_items i ON i.id=a.layout_item_id JOIN"
                                + " class_enrollments e ON e.student_id=a.student_id AND"
                                + " e.class_id=a.class_id AND e.left_at IS NULL JOIN students s ON"
                                + " s.id=a.student_id AND s.status='active' WHERE a.plan_id=?",
                            source.get("id"));
            var retained =
                    assignments.stream()
                            .filter(
                                    assignment ->
                                            newSeats.containsKey(
                                                    assignment.get("item_key").toString()))
                            .toList();
            long roster =
                    database.count(
                            "SELECT COUNT(*) FROM class_enrollments e JOIN students s ON"
                                + " s.id=e.student_id AND s.status='active' WHERE e.class_id=? AND"
                                + " e.left_at IS NULL",
                            classId);
            long version =
                    database.count(
                            "SELECT COALESCE(MAX(version),0)+1 FROM seating_plans WHERE class_id=?",
                            classId);
            boolean published =
                    "published".equals(source.get("status"))
                            && retained.size() == roster
                            && roster > 0;
            long planId =
                    database.insert(
                            "seating_plans",
                            fields(
                                    "class_id",
                                    classId,
                                    "layout_version_id",
                                    layoutId,
                                    "version",
                                    version,
                                    "status",
                                    published ? "published" : "draft",
                                    "published_at",
                                    published ? LocalDateTime.now(ZoneOffset.UTC) : null,
                                    "algorithm_version",
                                    "v3-inherit",
                                    "created_by",
                                    access.user().id()));
            for (var assignment : retained)
                database.insert(
                        "seating_assignments",
                        fields(
                                "plan_id",
                                planId,
                                "class_id",
                                classId,
                                "layout_version_id",
                                layoutId,
                                "layout_item_id",
                                newSeats.get(assignment.get("item_key").toString()),
                                "student_id",
                                assignment.get("student_id"),
                                "locked",
                                assignment.get("locked")));
            access.audit("inherit_positions", "seating_plan", planId);
        }
    }

    public Map<String, Object> plan(long classId, long roomId) {
        access.classAccess(classId);
        Map<String, Object> result = layout(roomId);
        if (result.get("layout") == null)
            return fields(
                    "layout", null, "items", List.of(), "plan", null, "assignments", List.of());
        @SuppressWarnings("unchecked")
        Map<String, Object> layout = (Map<String, Object>) result.get("layout");
        List<Map<String, Object>> plans =
                database.list(
                        "SELECT p.id,p.version,p.status,p.layout_version_id FROM seating_plans p"
                                + " JOIN room_layout_versions l ON l.id=p.layout_version_id WHERE"
                                + " p.class_id=? AND l.room_id=? AND p.layout_version_id=? AND"
                                + " p.status<>'archived' ORDER BY p.version DESC LIMIT 1",
                        classId,
                        roomId,
                        layout.get("id"));
        result.put("plan", plans.isEmpty() ? null : plans.get(0));
        if (!plans.isEmpty()) {
            long layoutId = id(plans.get(0).get("layout_version_id"));
            result.put(
                    "layout",
                    database.one(
                            "SELECT id,room_id,version,width,height,status FROM"
                                    + " room_layout_versions WHERE id=?",
                            layoutId));
            result.put("items", items(layoutId));
            result.put(
                    "assignments",
                    database.list(
                            "SELECT a.layout_item_id,a.student_id,s.name,s.student_no FROM"
                                    + " seating_assignments a JOIN students s ON s.id=a.student_id"
                                    + " WHERE a.plan_id=?",
                            plans.get(0).get("id")));
        } else result.put("assignments", List.of());
        var roster =
                ClassRosterOrder.sort(
                        database.list(
                                "SELECT s.id,s.student_no,s.name,e.class_number FROM"
                                    + " class_enrollments e JOIN students s ON s.id=e.student_id"
                                    + " AND s.status='active' WHERE e.class_id=? AND e.left_at IS"
                                    + " NULL",
                                classId));
        result.put("students", roster);
        return result;
    }

    @Transactional
    public long savePlan(long classId, Map<String, Object> body) {
        access.classAccess(classId);
        database.one("SELECT id FROM classes WHERE id=? FOR UPDATE", classId);
        long layoutId = id(body.get("layoutId"));
        database.one(
                "SELECT id FROM room_layout_versions WHERE id=? AND status='published'", layoutId);
        requireCurrentLayout(layoutId);
        String mode = choice(body, "mode", "ordered", "random", "manual", "preserve");
        List<Map<String, Object>> seats =
                SeatColumnOrder.sort(items(layoutId)).stream()
                        .filter(item -> available(item))
                        .toList();
        List<Map<String, Object>> students =
                ClassRosterOrder.sort(
                        database.list(
                                "SELECT s.id,s.student_no,e.class_number FROM class_enrollments e"
                                    + " JOIN students s ON s.id=e.student_id WHERE e.class_id=? AND"
                                    + " e.left_at IS NULL AND s.status='active'",
                                classId));
        if (students.isEmpty()) throw new BusinessException("班级暂无学生，请先导入名单");
        if (seats.size() < students.size()) throw new BusinessException("可用座位不足，请调整机房布局");
        List<Map<String, Object>> assignments = new ArrayList<>();
        if (mode.equals("preserve")) {
            var plans =
                    database.list(
                            "SELECT id FROM seating_plans WHERE class_id=? AND layout_version_id=?"
                                    + " AND status<>'archived' ORDER BY version DESC LIMIT 1",
                            classId,
                            layoutId);
            if (!plans.isEmpty())
                assignments.addAll(
                        database.list(
                                "SELECT student_id studentId,layout_item_id seatId FROM"
                                        + " seating_assignments WHERE plan_id=?",
                                plans.get(0).get("id")));
            Set<Long> usedStudents = new HashSet<>(), usedSeats = new HashSet<>();
            assignments.removeIf(
                    assignment ->
                            students.stream()
                                            .noneMatch(
                                                    student ->
                                                            id(student.get("id"))
                                                                    == id(
                                                                            assignment.get(
                                                                                    "studentId")))
                                    || seats.stream()
                                            .noneMatch(
                                                    seat ->
                                                            id(seat.get("id"))
                                                                    == id(
                                                                            assignment.get(
                                                                                    "seatId"))));
            assignments.forEach(
                    assignment -> {
                        usedStudents.add(id(assignment.get("studentId")));
                        usedSeats.add(id(assignment.get("seatId")));
                    });
            var free =
                    seats.stream()
                            .filter(seat -> !usedSeats.contains(id(seat.get("id"))))
                            .iterator();
            for (var student : students)
                if (!usedStudents.contains(id(student.get("id"))))
                    assignments.add(
                            fields(
                                    "studentId",
                                    id(student.get("id")),
                                    "seatId",
                                    id(free.next().get("id"))));
        } else if (mode.equals("manual")) {
            if (!(body.get("assignments") instanceof List<?> values)
                    || values.size() != students.size())
                throw new BusinessException("每位学生必须有且仅有一个座位");
            Set<Long> studentIds = new HashSet<>(), seatIds = new HashSet<>();
            for (Object raw : values) {
                if (!(raw instanceof Map<?, ?> assignment)) throw new BusinessException("座位分配格式错误");
                long studentId = id(assignment.get("studentId")),
                        seatId = id(assignment.get("seatId"));
                if (!studentIds.add(studentId)
                        || !seatIds.add(seatId)
                        || students.stream()
                                .noneMatch(student -> id(student.get("id")) == studentId)
                        || seats.stream().noneMatch(seat -> id(seat.get("id")) == seatId))
                    throw new BusinessException("学生或座位重复，或不属于本班及当前布局");
                assignments.add(fields("studentId", studentId, "seatId", seatId));
            }
        } else {
            if (mode.equals("random"))
                Collections.shuffle(students, new java.security.SecureRandom());
            for (int i = 0; i < students.size(); i++)
                assignments.add(
                        fields(
                                "studentId",
                                id(students.get(i).get("id")),
                                "seatId",
                                id(seats.get(i).get("id"))));
        }
        long version =
                database.count(
                        "SELECT COALESCE(MAX(version),0)+1 FROM seating_plans WHERE class_id=?",
                        classId);
        long planId =
                database.insert(
                        "seating_plans",
                        fields(
                                "class_id",
                                classId,
                                "layout_version_id",
                                layoutId,
                                "version",
                                version,
                                "algorithm_version",
                                "v4-class-number-column-" + mode,
                                "created_by",
                                access.user().id()));
        for (Map<String, Object> assignment : assignments)
            database.insert(
                    "seating_assignments",
                    fields(
                            "plan_id",
                            planId,
                            "class_id",
                            classId,
                            "layout_version_id",
                            layoutId,
                            "layout_item_id",
                            assignment.get("seatId"),
                            "student_id",
                            assignment.get("studentId")));
        access.audit("create", "seating_plan", planId);
        return planId;
    }

    @Transactional
    public void publish(long planId) {
        Map<String, Object> plan =
                database.one(
                        "SELECT class_id,layout_version_id,status FROM seating_plans WHERE id=? FOR"
                                + " UPDATE",
                        planId);
        access.classAccess(id(plan.get("class_id")));
        long classId = id(plan.get("class_id"));
        database.one("SELECT id FROM classes WHERE id=? FOR UPDATE", classId);
        requireCurrentLayout(id(plan.get("layout_version_id")));
        long missing =
                database.count(
                        "SELECT COUNT(*) FROM class_enrollments e JOIN students s ON"
                            + " s.id=e.student_id AND s.status='active' WHERE e.class_id=? AND"
                            + " e.left_at IS NULL AND NOT EXISTS (SELECT 1 FROM seating_assignments"
                            + " a JOIN layout_items i ON i.id=a.layout_item_id JOIN"
                            + " room_layout_versions v ON v.id=i.layout_version_id LEFT JOIN"
                            + " room_devices d ON d.room_id=v.room_id AND d.item_key=i.item_key"
                            + " WHERE a.plan_id=? AND a.student_id=e.student_id AND i.usable=1 AND"
                            + " COALESCE(d.fault_status,'normal')='normal')",
                        classId,
                        planId);
        if (missing > 0)
            throw new BusinessException("还有 " + missing + " 位学生未安排到可用机位，请先处理待安排名单或故障机位");
        if (plan.get("status").equals("published")) return;
        if (!plan.get("status").equals("draft")) throw new BusinessException("只能发布草稿");
        database.execute(
                "UPDATE seating_plans SET status='published',published_at=UTC_TIMESTAMP(3) WHERE"
                        + " id=?",
                planId);
        access.audit("publish", "seating_plan", planId);
    }

    private void requireCurrentLayout(long layoutId) {
        if (database.count(
                        "SELECT COUNT(*) FROM room_layout_versions v WHERE v.id=? AND"
                            + " v.status='published' AND v.version=(SELECT MAX(latest.version) FROM"
                            + " room_layout_versions latest WHERE latest.room_id=v.room_id AND"
                            + " latest.status='published')",
                        layoutId)
                != 1) throw new BusinessException("机房布局已更新，请刷新后使用当前布局编排座位");
    }
}
