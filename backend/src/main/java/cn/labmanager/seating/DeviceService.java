package cn.labmanager.seating;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class DeviceService {
    private final Database database;
    private final AccessControl access;

    public DeviceService(Database database, AccessControl access) {
        this.database = database;
        this.access = access;
    }

    public List<Map<String, Object>> list(long roomId) {
        return database.list(
                "SELECT id,item_key,device_code,fault_status,fault_type,fault_reason,revision FROM"
                        + " room_devices WHERE room_id=? ORDER BY id",
                roomId);
    }

    public List<Map<String, Object>> history(long roomId, String key) {
        access.user();
        return database.list(
                "SELECT e.id,e.status,e.fault_type,e.reason,e.occurred_at,u.display_name actor_name"
                    + " FROM room_device_events e JOIN room_devices d ON d.id=e.device_id JOIN"
                    + " users u ON u.id=e.actor_id WHERE d.room_id=? AND d.item_key=? ORDER BY e.id"
                    + " DESC LIMIT 100",
                roomId,
                key);
    }

    @Transactional
    public void fault(long roomId, String key, Map<String, Object> body) {
        access.user();
        database.one(
                "SELECT id FROM rooms WHERE id=? AND kind='lab' AND status='active' FOR UPDATE",
                roomId);
        var device =
                database.one(
                        "SELECT id,revision FROM room_devices WHERE room_id=? AND item_key=? FOR"
                                + " UPDATE",
                        roomId,
                        key);
        if (((Number) device.get("revision")).intValue()
                != integer(body, "revision", 0, Integer.MAX_VALUE - 1))
            throw new BusinessException(HttpStatus.CONFLICT, "机位状态已被其他老师更新，请刷新");
        String status = choice(body, "status", "normal", "fault");
        String type =
                status.equals("fault")
                        ? choice(
                                body,
                                "type",
                                "mouse",
                                "keyboard",
                                "network",
                                "display",
                                "computer",
                                "other")
                        : null;
        String reason =
                status.equals("fault")
                        ? text(body, "reason", 500)
                        : optionalText(body, "reason", 500);
        database.execute(
                "UPDATE room_devices SET"
                    + " fault_status=?,fault_type=?,fault_reason=?,revision=revision+1 WHERE id=?",
                status,
                type,
                reason,
                device.get("id"));
        database.insert(
                "room_device_events",
                fields(
                        "device_id",
                        device.get("id"),
                        "actor_id",
                        access.user().id(),
                        "status",
                        status,
                        "fault_type",
                        type,
                        "reason",
                        reason));
        access.audit("device_status", "room_device", id(device.get("id")));
    }
}
