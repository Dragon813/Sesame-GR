package io.github.Dragon813.sesame.dingtalk.cache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.util.FileUtil;

/**
 * 钉钉群与成员缓存。
 *
 * <p>由钉钉进程在查询群列表、拉取成员或执行任务时写入, 设置页跨进程读取。
 * 群格式: cid -&gt; 群名; 成员格式: uid -&gt; 昵称(未知时为空)。</p>
 */
public class DdGroupCache {

    private static final String GROUPS_FILE = "groups.json";

    private static final String GROUP_ICONS_FILE = "icons.json";

    private static final String GROUP_CUSTOM_ICONS_FILE = "custom_icons.json";

    private static final String MEMBER_PREFIX = "members_";

    private static final String AVATAR_PREFIX = "avatars_";

    private static final String AVATAR_URLS_FILE = "avatar_urls.json";

    private static final String WATER_RANK_PREFIX = "water_rank_";

    private static final String WATER_TOTAL_RANK_PREFIX = "water_total_rank_";

    private static final String CACHE_DIR = "group";

    public static Map<String, String> loadGroups() {
        Map<String, String> result = new LinkedHashMap<>();
        File file = findReadable(GROUPS_FILE);
        if (file == null) {
            return result;
        }
        try {
            JSONObject json = new JSONObject(FileUtil.readFromFile(file));
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String cid = keys.next();
                if (cid == null || cid.isEmpty()) {
                    continue;
                }
                result.put(cid, json.optString(cid, cid));
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    /** 上一次被判定为“不完整”的群数量与时间, 连续两次都偏少才认为是真的退群。 */
    private static volatile int pendingShrinkSize;
    private static volatile long pendingShrinkAt;

    /**
     * 保存群列表缓存。
     *
     * <p>宿主会话未同步完成时会返回不完整的群列表(例如只剩几条最近会话),
     * 直接覆盖会导致设置页把已配置的浇水/群参数当成“已退群”清空, 造成漏浇水。
     * 结果比现有缓存少 30% 以上时先不覆盖, 记下疑似数量; 连续两次查询都偏少才接受。</p>
     */
    public static boolean saveGroups(Map<String, String> groups) {
        if (groups == null) {
            groups = new LinkedHashMap<>();
        }
        Map<String, String> existing = loadGroups();
        if (!existing.isEmpty() && groups.size() * 10 < existing.size() * 7) {
            long now = System.currentTimeMillis();
            boolean confirmed = pendingShrinkSize > 0
                    && Math.abs(groups.size() - pendingShrinkSize) <= Math.max(1, pendingShrinkSize / 4)
                    && now - pendingShrinkAt >= 3000L
                    && now - pendingShrinkAt < 300000L;
            if (!confirmed) {
                pendingShrinkSize = groups.size();
                pendingShrinkAt = now;
                DdRuntime.log("群列表", "查询结果疑似不完整(" + groups.size() + "/"
                        + existing.size() + "), 暂不覆盖群缓存");
                return false;
            }
        }
        pendingShrinkSize = 0;
        pendingShrinkAt = 0L;
        JSONObject json = new JSONObject();
        for (Map.Entry<String, String> entry : groups.entrySet()) {
            try {
                json.put(entry.getKey(), entry.getValue() == null ? "" : entry.getValue());
            } catch (Throwable ignored) {
            }
        }
        write(GROUPS_FILE, json.toString());
        return true;
    }

    /** 群头像原始值: cid -> Conversation.icon()(mediaId 或 uids:/$: 组合头像数据)。 */
    public static Map<String, String> loadGroupIcons() {
        Map<String, String> result = new LinkedHashMap<>();
        File file = findReadable(GROUP_ICONS_FILE);
        if (file == null) {
            return result;
        }
        try {
            JSONObject json = new JSONObject(FileUtil.readFromFile(file));
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String cid = keys.next();
                if (cid != null && !cid.isEmpty()) {
                    result.put(cid, json.optString(cid, ""));
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    public static void saveGroupIcons(Map<String, String> icons) {
        JSONObject json = new JSONObject();
        if (icons != null) {
            for (Map.Entry<String, String> entry : icons.entrySet()) {
                try {
                    json.put(entry.getKey(), entry.getValue() == null ? "" : entry.getValue());
                } catch (Throwable ignored) {
                }
            }
        }
        write(GROUP_ICONS_FILE, json.toString());
    }

    /** 合并群头像: 本次返回的非空 icon 覆盖旧值, 未返回的群保留旧缓存。 */
    public static void mergeGroupIcons(Map<String, String> icons) {
        if (icons == null || icons.isEmpty()) {
            return;
        }
        Map<String, String> merged = loadGroupIcons();
        for (Map.Entry<String, String> entry : icons.entrySet()) {
            String icon = entry.getValue();
            if (icon != null && !icon.isEmpty()) {
                merged.put(entry.getKey(), icon);
            }
        }
        saveGroupIcons(merged);
    }

    /** 群专属头像: cid -> Conversation.groupIcon()(自定义/自动群头像 mediaId), 不参与成员拼图。 */
    public static Map<String, String> loadGroupCustomIcons() {
        Map<String, String> result = new LinkedHashMap<>();
        File file = findReadable(GROUP_CUSTOM_ICONS_FILE);
        if (file == null) {
            return result;
        }
        try {
            JSONObject json = new JSONObject(FileUtil.readFromFile(file));
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String cid = keys.next();
                if (cid != null && !cid.isEmpty()) {
                    result.put(cid, json.optString(cid, ""));
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    /** 合并专属群头像, 非空值覆盖旧值。 */
    public static void mergeGroupCustomIcons(Map<String, String> icons) {
        if (icons == null || icons.isEmpty()) {
            return;
        }
        Map<String, String> merged = loadGroupCustomIcons();
        for (Map.Entry<String, String> entry : icons.entrySet()) {
            if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                merged.put(entry.getKey(), entry.getValue());
            }
        }
        JSONObject json = new JSONObject();
        for (Map.Entry<String, String> entry : merged.entrySet()) {
            try {
                json.put(entry.getKey(), entry.getValue());
            } catch (Throwable ignored) {
            }
        }
        write(GROUP_CUSTOM_ICONS_FILE, json.toString());
    }

    public static Map<Long, String> loadMembers(String cid) {
        Map<Long, String> result = new LinkedHashMap<>();
        File file = findReadable(memberFileName(cid));
        if (file == null) {
            return result;
        }
        try {
            JSONObject json = new JSONObject(FileUtil.readFromFile(file));
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                try {
                    result.put(Long.parseLong(key), json.optString(key, ""));
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    /** 群名; 缓存里找不到时退回 cid, 供日志使用。 */
    public static String groupName(String cid) {
        String name = loadGroups().get(cid);
        return name == null || name.isEmpty() ? cid : name;
    }

    /** 群成员昵称; 缓存里找不到时退回 uid, 供日志使用。 */
    public static String memberName(String cid, long uid) {
        String name = loadMembers(cid).get(uid);
        return name == null || name.isEmpty() ? String.valueOf(uid) : name;
    }

    public static void saveMembers(String cid, Map<Long, String> members) {
        JSONObject json = new JSONObject();
        if (members != null) {
            for (Map.Entry<Long, String> entry : members.entrySet()) {
                try {
                    json.put(String.valueOf(entry.getKey()), entry.getValue() == null ? "" : entry.getValue());
                } catch (Throwable ignored) {
                }
            }
        }
        write(memberFileName(cid), json.toString());
    }

    /**
     * 合并成员昵称: 只覆盖非空昵称, 保留已有记录。
     */
    public static void mergeMembers(String cid, Map<Long, String> members) {
        if (members == null || members.isEmpty()) {
            return;
        }
        Map<Long, String> merged = loadMembers(cid);
        for (Map.Entry<Long, String> entry : members.entrySet()) {
            String name = entry.getValue();
            if (name != null && !name.isEmpty()) {
                merged.put(entry.getKey(), name);
            } else if (!merged.containsKey(entry.getKey())) {
                merged.put(entry.getKey(), "");
            }
        }
        saveMembers(cid, merged);
    }

    /** 读取某群成员头像: uid -> avatarMediaId。 */
    public static Map<Long, String> loadAvatars(String cid) {
        Map<Long, String> result = new LinkedHashMap<>();
        File file = findReadable(avatarFileName(cid));
        if (file == null) {
            return result;
        }
        try {
            JSONObject json = new JSONObject(FileUtil.readFromFile(file));
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                try {
                    result.put(Long.parseLong(key), json.optString(key, ""));
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    public static void saveAvatars(String cid, Map<Long, String> avatars) {
        JSONObject json = new JSONObject();
        if (avatars != null) {
            for (Map.Entry<Long, String> entry : avatars.entrySet()) {
                try {
                    json.put(String.valueOf(entry.getKey()), entry.getValue() == null ? "" : entry.getValue());
                } catch (Throwable ignored) {
                }
            }
        }
        write(avatarFileName(cid), json.toString());
    }

    /** 合并头像缓存: 只覆盖非空 avatarMediaId, 未返回头像的成员保留旧值。 */
    public static void mergeAvatars(String cid, Map<Long, String> avatars) {
        if (avatars == null || avatars.isEmpty()) {
            return;
        }
        Map<Long, String> merged = loadAvatars(cid);
        for (Map.Entry<Long, String> entry : avatars.entrySet()) {
            String mediaId = entry.getValue();
            if (mediaId != null && !mediaId.isEmpty()) {
                merged.put(entry.getKey(), mediaId);
            } else if (!merged.containsKey(entry.getKey())) {
                merged.put(entry.getKey(), "");
            }
        }
        saveAvatars(cid, merged);
    }

    /** mediaId -> 实际下载 URL, 设置页据此从 avatar.zip 按相同 md5 条目读取图片。 */
    public static Map<String, String> loadAvatarUrls() {
        Map<String, String> result = new LinkedHashMap<>();
        File file = findReadable(AVATAR_URLS_FILE);
        if (file == null) {
            return result;
        }
        try {
            JSONObject json = new JSONObject(FileUtil.readFromFile(file));
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String mediaId = keys.next();
                result.put(mediaId, json.optString(mediaId, ""));
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    public static void mergeAvatarUrls(Map<String, String> updates) {
        if (updates == null || updates.isEmpty()) {
            return;
        }
        Map<String, String> merged = loadAvatarUrls();
        for (Map.Entry<String, String> entry : updates.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().isEmpty()) {
                merged.put(entry.getKey(), entry.getValue());
            }
        }
        JSONObject json = new JSONObject();
        for (Map.Entry<String, String> entry : merged.entrySet()) {
            try {
                json.put(entry.getKey(), entry.getValue());
            } catch (Throwable ignored) {
            }
        }
        write(AVATAR_URLS_FILE, json.toString());
    }

    /** 保存某群当日浇水榜原始数组及查询时间。 */
    public static void saveWaterRank(String cid, long queryTime, JSONArray rank) {
        saveWaterRank(cid, queryTime, rank, -1L);
    }

    /** 保存某群当日浇水榜, 同时记录查询时蓄水池剩余总能量(克), -1 表示未知。 */
    public static void saveWaterRank(String cid, long queryTime, JSONArray rank, long remainEnergy) {
        saveRank(WATER_RANK_PREFIX, cid, queryTime, rank, remainEnergy);
    }

    /** 返回 {time,list,remainEnergy}, 未查询过时 time=0、list 为空。 */
    public static JSONObject loadWaterRank(String cid) {
        return loadRank(WATER_RANK_PREFIX, cid);
    }

    /** 保存某群累计总榜原始数组及查询时间。 */
    public static void saveWaterTotalRank(String cid, long queryTime, JSONArray rank) {
        saveWaterTotalRank(cid, queryTime, rank, -1L);
    }

    /** 保存某群累计总榜, 同时记录查询时蓄水池剩余总能量(克), -1 表示未知。 */
    public static void saveWaterTotalRank(String cid, long queryTime, JSONArray rank, long remainEnergy) {
        saveRank(WATER_TOTAL_RANK_PREFIX, cid, queryTime, rank, remainEnergy);
    }

    /** 返回 {time,list,remainEnergy}, 未查询过时 time=0、list 为空。 */
    public static JSONObject loadWaterTotalRank(String cid) {
        return loadRank(WATER_TOTAL_RANK_PREFIX, cid);
    }

    private static void saveRank(String prefix, String cid, long queryTime, JSONArray rank,
                                 long remainEnergy) {
        try {
            JSONObject json = new JSONObject();
            json.put("time", queryTime);
            json.put("list", rank == null ? new JSONArray() : rank);
            json.put("remainEnergy", remainEnergy);
            write(prefix + safe(cid) + ".json", json.toString());
        } catch (Throwable ignored) {
        }
    }

    private static JSONObject loadRank(String prefix, String cid) {
        File file = findReadable(prefix + safe(cid) + ".json");
        if (file != null) {
            try {
                return new JSONObject(FileUtil.readFromFile(file));
            } catch (Throwable ignored) {
            }
        }
        JSONObject empty = new JSONObject();
        try {
            empty.put("time", 0L);
            empty.put("list", new JSONArray());
        } catch (Throwable ignored) {
        }
        return empty;
    }

    private static String memberFileName(String cid) {
        return MEMBER_PREFIX + safe(cid) + ".json";
    }

    private static String avatarFileName(String cid) {
        return AVATAR_PREFIX + safe(cid) + ".json";
    }

    private static String safe(String cid) {
        if (cid == null || cid.isEmpty()) {
            return "unknown";
        }
        return cid.replaceAll("[^0-9A-Za-z_-]", "_");
    }

    private static File findReadable(String name) {
        File newest = null;
        for (File dir : DdConfig.getSharedDirectories()) {
            File file = new File(new File(dir, CACHE_DIR), name);
            if (file.exists() && (newest == null || file.lastModified() > newest.lastModified())) {
                newest = file;
            }
        }
        return newest;
    }

    private static void write(String name, String content) {
        for (File dir : DdConfig.getSharedDirectories()) {
            try {
                File cacheDir = new File(dir, CACHE_DIR);
                if (!cacheDir.exists()) {
                    cacheDir.mkdirs();
                }
                if (!cacheDir.isDirectory()) {
                    continue;
                }
                if (FileUtil.write2File(content, new File(cacheDir, name))) {
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
