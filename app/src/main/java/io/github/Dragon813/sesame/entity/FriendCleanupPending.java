package io.github.Dragon813.sesame.entity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.StringUtil;

/**
 * 预演模式下保存的「待删除好友」条目，读取自 friendCleanup.json 的 pending 数组。
 */
public class FriendCleanupPending {

    public String userId = "";
    public String name = "";
    public String displayName = "";
    public String reasons = "";
    public int totalEnergy = -1;
    public int weekGet;
    public long shieldRemainMs;
    public long time;

    public static List<FriendCleanupPending> getList() {
        List<FriendCleanupPending> list = new ArrayList<>();
        try {
            String body = FileUtil.readFromFile(FileUtil.getFriendCleanupFile());
            if (StringUtil.isEmpty(body)) {
                return list;
            }
            JSONArray array = new JSONObject(body).optJSONArray("pending");
            if (array == null) {
                return list;
            }
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                FriendCleanupPending pending = new FriendCleanupPending();
                pending.userId = item.optString("userId", "");
                pending.name = item.optString("name", pending.userId);
                pending.displayName = item.optString("displayName", pending.name + "（待删除）");
                pending.reasons = item.optString("reasons", "");
                pending.totalEnergy = item.optInt("totalEnergy", -1);
                pending.weekGet = item.optInt("weekGet", 0);
                pending.shieldRemainMs = item.optLong("shieldRemainMs", 0);
                pending.time = item.optLong("time", 0);
                list.add(pending);
            }
        }
        catch (Throwable ignored) {
            // 文件不存在/尚未预演时按空列表处理
        }
        return list;
    }

    /** 删除成功后从待删除名单移除，避免页面继续显示已删好友 */
    public static void remove(String userId) {
        try {
            String body = FileUtil.readFromFile(FileUtil.getFriendCleanupFile());
            if (StringUtil.isEmpty(body)) {
                return;
            }
            JSONObject root = new JSONObject(body);
            JSONArray array = root.optJSONArray("pending");
            if (array == null) {
                return;
            }
            JSONArray remain = new JSONArray();
            boolean changed = false;
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item != null && userId.equals(item.optString("userId", ""))) {
                    changed = true;
                    continue;
                }
                if (item != null) {
                    remain.put(item);
                }
            }
            if (changed) {
                root.put("pending", remain);
                FileUtil.write2File(root.toString(), FileUtil.getFriendCleanupFile());
            }
        }
        catch (Throwable ignored) {
        }
    }
}
