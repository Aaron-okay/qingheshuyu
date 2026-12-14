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
public class LayoutDraftService {
    private final Database database;
    private final AccessControl access;

    public LayoutDraftService(Database database, AccessControl access) {
        this.database = database;
        this.access = access;
    }

    public Map<String, Object> get(long roomId) {
        access.administrator();
        var drafts =
                database.list(
                        "SELECT base_layout_id,revision,payload,updated_at FROM layout_drafts WHERE"
                                + " room_id=? AND user_id=?",
                        roomId,
                        access.user().id());
        if (drafts.isEmpty()) return fields("draft", null);
        var draft = drafts.get(0);
        draft.put("payload", database.parse(draft.get("payload").toString()));
        return fields("draft", draft);
    }

    @Transactional
    public Map<String, Object> save(long roomId, Map<String, Object> body) {
        access.administrator();
        database.one(
                "SELECT id FROM rooms WHERE id=? AND kind='lab' AND status='active' FOR UPDATE",
                roomId);
        long userId = access.user().id();
        int expected = integer(body, "revision", 0, Integer.MAX_VALUE - 1);
        Long baseId = optionalId(body.get("baseLayoutId"));
        if (baseId != null)
            database.one(
                    "SELECT id FROM room_layout_versions WHERE id=? AND room_id=?", baseId, roomId);
        if (!(body.get("payload") instanceof Map<?, ?> payload)
                || !(payload.get("items") instanceof List<?> items)
                || items.size() > 300) throw new BusinessException("草稿格式无效，最多 300 个对象");
        String json = database.json(payload);
        if (json.length() > 300_000) throw new BusinessException("草稿过大");
        var existing =
                database.list(
                        "SELECT revision FROM layout_drafts WHERE room_id=? AND user_id=? FOR"
                                + " UPDATE",
                        roomId,
                        userId);
        if ((!existing.isEmpty()
                        && ((Number) existing.get(0).get("revision")).intValue() != expected)
                || (existing.isEmpty() && expected != 0))
            throw new BusinessException(HttpStatus.CONFLICT, "草稿已在其他窗口更新，请刷新后恢复最新草稿");
        database.execute(
                "INSERT INTO layout_drafts(room_id,user_id,base_layout_id,revision,payload)"
                    + " VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE"
                    + " base_layout_id=VALUES(base_layout_id),revision=VALUES(revision),payload=VALUES(payload)",
                roomId,
                userId,
                baseId,
                expected + 1,
                json);
        return fields("revision", expected + 1);
    }

    @Transactional
    public void discard(long roomId, int revision) {
        access.administrator();
        database.one("SELECT id FROM rooms WHERE id=? FOR UPDATE", roomId);
        int removed =
                database.execute(
                        "DELETE FROM layout_drafts WHERE room_id=? AND user_id=? AND revision=?",
                        roomId,
                        access.user().id(),
                        revision);
        if (removed == 0
                && database.count(
                                "SELECT COUNT(*) FROM layout_drafts WHERE room_id=? AND user_id=?",
                                roomId,
                                access.user().id())
                        > 0) throw new BusinessException(HttpStatus.CONFLICT, "草稿已在其他窗口更新，请刷新后再操作");
    }
}
