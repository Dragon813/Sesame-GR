package io.github.Dragon813.sesame.dingtalk.water;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;

/**
 * 公益林动态本地仓库：每群每月一个 JSONL，每行一条规范化动态。
 *
 * <p>文件只负责持久化，行序不代表展示顺序。读取后按 gmtCreate 倒序；
 * 新增记录按 cid + feedId 去重后追加到对应月份文件。</p>
 */
public final class DdWaterFeedStore {

    /** 首次历史截止：当前时间往前 31×24 小时。 */
    public static final long HISTORY_WINDOW_MILLIS = 31L * 24L * 60L * 60L * 1000L;

    private static final String ROOT_NAME = "water_feed";
    private static final String META_DIR = "meta";
    private static final Pattern ENERGY_PATTERN = Pattern.compile("(\\d+)g");

    private DdWaterFeedStore() {
    }

    /** 单群同步元数据。 */
    public static class Meta {
        public boolean initialComplete;
        public long latestTime;
        public long earliestTime;
        public long lastSyncAt;
        public long lastAttemptAt;
        public int totalCount;
        public String latestFeedId = "";
        public String lastError = "";
    }

    private static File root() {
        // 与 log 平级：sesame/water_feed。
        return new File(DdConfig.getConfigDirectory(), ROOT_NAME);
    }

    private static String safeCid(String cid) {
        if (cid == null || cid.isEmpty()) {
            return "unknown";
        }
        return cid.replaceAll("[^0-9A-Za-z_-]", "_");
    }

    private static File metaFile(String cid) {
        return new File(new File(root(), META_DIR), safeCid(cid) + ".json");
    }

    private static File monthFile(String cid, long time) {
        String month = new SimpleDateFormat("yyyy-MM", Locale.getDefault()).format(new Date(time));
        return new File(new File(root(), month), safeCid(cid) + ".jsonl");
    }

    public static synchronized Meta loadMeta(String cid) {
        Meta meta = new Meta();
        try {
            String text = FileUtil.readFromFile(metaFile(cid));
            if (text == null || text.trim().isEmpty()) {
                return meta;
            }
            JSONObject json = new JSONObject(text);
            meta.initialComplete = json.optBoolean("initialComplete", false);
            meta.latestTime = json.optLong("latestTime", 0L);
            meta.earliestTime = json.optLong("earliestTime", 0L);
            meta.lastSyncAt = json.optLong("lastSyncAt", 0L);
            meta.lastAttemptAt = json.optLong("lastAttemptAt", 0L);
            meta.totalCount = json.optInt("totalCount", 0);
            meta.latestFeedId = json.optString("latestFeedId", "");
            meta.lastError = json.optString("lastError", "");
        } catch (Throwable ignored) {
        }
        return meta;
    }

    /** 读取当前群所有保留月份，按时间最新到最旧返回。 */
    public static List<JSONObject> load(String cid) {
        List<JSONObject> result = new ArrayList<>(readAll(cid).values());
        Collections.sort(result, (a, b) -> {
            int byTime = Long.compare(b.optLong("gmtCreate", 0L), a.optLong("gmtCreate", 0L));
            return byTime != 0 ? byTime : keyOf(a).compareTo(keyOf(b));
        });
        return result;
    }

    public static Set<String> loadKeys(String cid) {
        return new HashSet<>(readAll(cid).keySet());
    }

    /** 增量页是否已与本地历史重叠；必须在合并本页之前判断。 */
    public static boolean containsKnown(JSONArray list, Set<String> known) {
        if (list == null || known == null || known.isEmpty()) {
            return false;
        }
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null && known.contains(keyOf(item))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 合并一页原始动态，只追加本地没有的项目。
     *
     * @return 新增条数；写入失败返回 -1。
     */
    public static synchronized int merge(String cid, long cooperateId, JSONArray list,
                                         Set<String> known) {
        if (list == null || list.length() == 0) {
            return 0;
        }
        Map<String, List<JSONObject>> byMonth = new LinkedHashMap<>();
        int added = 0;
        for (int i = 0; i < list.length(); i++) {
            JSONObject raw = list.optJSONObject(i);
            if (raw == null) {
                continue;
            }
            String key = keyOf(raw);
            if (known.contains(key)) {
                continue;
            }
            JSONObject record = normalize(cid, cooperateId, raw, key);
            if (record == null) {
                continue;
            }
            // 同一次查询若服务器重复返回，也只接收一次。
            known.add(key);
            String month = record.optString("month", "");
            List<JSONObject> monthItems = byMonth.get(month);
            if (monthItems == null) {
                monthItems = new ArrayList<>();
                byMonth.put(month, monthItems);
            }
            monthItems.add(record);
            added++;
        }
        for (Map.Entry<String, List<JSONObject>> entry : byMonth.entrySet()) {
            List<JSONObject> items = entry.getValue();
            if (items.isEmpty()) {
                continue;
            }
            long time = items.get(0).optLong("gmtCreate", 0L);
            File file = monthFile(cid, time);
            StringBuilder text = new StringBuilder();
            for (JSONObject item : items) {
                text.append(item.toString()).append('\n');
            }
            if (!appendText(file, text.toString())) {
                return -1;
            }
        }
        return added;
    }

    /** 每页返回后检查是否触达首次同步的 31×24 小时边界。 */
    public static boolean reachesHistoryWindow(JSONArray list, long cutoff) {
        if (list == null) {
            return false;
        }
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            long time = item == null ? 0L : item.optLong("gmtCreate", 0L);
            if (time > 0L && time <= cutoff) {
                return true;
            }
        }
        return false;
    }

    /** 根据实际文件重建元数据；失败同步不会把未完成初始化标记为完成。 */
    public static synchronized Meta refreshMeta(String cid, boolean initialComplete,
                                                boolean syncSuccess, String error) {
        return refreshMeta(cid, initialComplete, syncSuccess, error, false);
    }

    /** 增量落盘失败时可使初始化标记失效，下次用1000条全量31×24小时补齐潜在缺口。 */
    public static synchronized Meta refreshMeta(String cid, boolean initialComplete,
                                                boolean syncSuccess, String error,
                                                boolean invalidateInitial) {
        Meta previous = loadMeta(cid);
        Meta meta = new Meta();
        Map<String, JSONObject> all = readAll(cid);
        meta.totalCount = all.size();
        for (JSONObject item : all.values()) {
            long time = item.optLong("gmtCreate", 0L);
            if (time <= 0L) {
                continue;
            }
            if (meta.earliestTime == 0L || time < meta.earliestTime) {
                meta.earliestTime = time;
            }
            if (time >= meta.latestTime) {
                meta.latestTime = time;
                meta.latestFeedId = item.optString("feedId", "");
            }
        }
        meta.initialComplete = !invalidateInitial && (previous.initialComplete || initialComplete);
        meta.lastAttemptAt = System.currentTimeMillis();
        meta.lastSyncAt = syncSuccess ? meta.lastAttemptAt : previous.lastSyncAt;
        meta.lastError = error == null ? "" : error;
        try {
            JSONObject json = new JSONObject();
            json.put("version", 1);
            json.put("cid", cid);
            json.put("initialComplete", meta.initialComplete);
            json.put("latestTime", meta.latestTime);
            json.put("earliestTime", meta.earliestTime);
            json.put("lastSyncAt", meta.lastSyncAt);
            json.put("lastAttemptAt", meta.lastAttemptAt);
            json.put("totalCount", meta.totalCount);
            json.put("latestFeedId", meta.latestFeedId);
            json.put("lastError", meta.lastError);
            File file = metaFile(cid);
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            FileUtil.write2File(json.toString(2), file);
        } catch (Throwable ignored) {
        }
        return meta;
    }

    /** N=3 表示保留当月及此前 3 个自然月；按月份目录删除，不看修改时间。 */
    public static synchronized int cleanExpired(int keepMonths) {
        File[] dirs = root().listFiles();
        if (dirs == null) {
            return 0;
        }
        Calendar now = Calendar.getInstance();
        int current = now.get(Calendar.YEAR) * 12 + now.get(Calendar.MONTH);
        int keep = Math.max(0, keepMonths);
        int deleted = 0;
        for (File dir : dirs) {
            if (!dir.isDirectory()) {
                continue;
            }
            int month = monthIndex(dir.getName());
            if (month == Integer.MIN_VALUE) {
                continue;
            }
            int distance = current - month;
            if (distance < 0 || distance > keep) {
                if (deleteRecursively(dir)) {
                    deleted++;
                }
            }
        }
        if (deleted > 0) {
            DdRuntime.log("浇水明细", "清理过期月份目录 " + deleted + " 个, 保留当月及此前"
                    + keep + "个月");
        }
        return deleted;
    }

    private static Map<String, JSONObject> readAll(String cid) {
        Map<String, JSONObject> result = new LinkedHashMap<>();
        File[] dirs = root().listFiles();
        if (dirs == null) {
            return result;
        }
        String fileName = safeCid(cid) + ".jsonl";
        for (File dir : dirs) {
            if (!dir.isDirectory() || monthIndex(dir.getName()) == Integer.MIN_VALUE) {
                continue;
            }
            File file = new File(dir, fileName);
            if (!file.isFile()) {
                continue;
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.trim().isEmpty()) {
                        continue;
                    }
                    try {
                        JSONObject item = new JSONObject(line);
                        result.put(keyOf(item), item);
                    } catch (Throwable ignored) {
                        // 只跳过损坏行，其它月份和后续完整行仍可使用。
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return result;
    }

    private static JSONObject normalize(String cid, long cooperateId, JSONObject raw, String key) {
        try {
            long time = raw.optLong("gmtCreate", raw.optLong("createTime", 0L));
            if (time <= 0L) {
                return null;
            }
            JSONObject user = raw.optJSONObject("userBasicInfo");
            String description = raw.optString("description", "");
            JSONObject item = new JSONObject();
            item.put("_key", key);
            item.put("feedId", firstString(raw, "feedId", "id", "bizId", "messageId"));
            item.put("cid", cid);
            item.put("cooperateId", firstString(raw, "cooperateId").isEmpty()
                    ? String.valueOf(cooperateId) : firstString(raw, "cooperateId"));
            item.put("bizType", raw.optString("bizType", "WATER"));
            item.put("gmtCreate", time);
            item.put("description", description);
            item.put("month", new SimpleDateFormat("yyyy-MM", Locale.getDefault())
                    .format(new Date(time)));
            item.put("energy", extractEnergy(description));
            item.put("userId", user == null ? "" : firstString(user,
                    "userId", "uid", "openId", "senderUid"));
            item.put("displayName", user == null ? "" : firstString(user,
                    "displayName", "nick", "name", "userNick"));
            item.put("avatar", user == null ? "" : firstString(user,
                    "headerPicUrl", "avatarMediaId", "userIcon", "avatar", "icon"));
            return item;
        } catch (Throwable t) {
            return null;
        }
    }

    private static int extractEnergy(String description) {
        if (description == null || description.isEmpty()) {
            return -1;
        }
        Matcher matcher = ENERGY_PATTERN.matcher(description);
        if (!matcher.find()) {
            return -1;
        }
        try {
            return Integer.parseInt(matcher.group(1));
        } catch (Throwable ignored) {
            return -1;
        }
    }

    public static String keyOf(JSONObject item) {
        if (item == null) {
            return "empty";
        }
        String stored = item.optString("_key", "");
        if (!stored.isEmpty()) {
            return stored;
        }
        String feedId = firstString(item, "feedId", "id", "bizId", "messageId");
        if (!feedId.isEmpty() && !"0".equals(feedId)) {
            return "id:" + feedId;
        }
        JSONObject user = item.optJSONObject("userBasicInfo");
        String uid = user == null ? item.optString("userId", "") : firstString(user,
                "userId", "uid", "openId", "senderUid");
        return "local:" + uid + "|" + item.optLong("gmtCreate", 0L) + "|"
                + item.optString("bizType", "") + "|" + item.optString("description", "");
    }

    private static String firstString(JSONObject json, String... names) {
        if (json == null) {
            return "";
        }
        for (String name : names) {
            String value = json.optString(name, "");
            if (!value.isEmpty() && !"null".equals(value)) {
                return value;
            }
        }
        return "";
    }

    private static boolean appendText(File file, String text) {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            return false;
        }
        try {
            boolean needsNewline = false;
            if (file.isFile() && file.length() > 0L) {
                try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
                    raf.seek(file.length() - 1L);
                    needsNewline = raf.read() != '\n';
                }
            }
            try (FileOutputStream output = new FileOutputStream(file, true)) {
                if (needsNewline) {
                    output.write('\n');
                }
                output.write(text.getBytes(StandardCharsets.UTF_8));
                output.flush();
            }
            return true;
        } catch (Throwable t) {
            Log.error("浇水明细", "JSONL写入失败: " + file + " " + t);
            return false;
        }
    }

    private static int monthIndex(String name) {
        if (name == null || name.length() != 7 || name.charAt(4) != '-') {
            return Integer.MIN_VALUE;
        }
        try {
            int year = Integer.parseInt(name.substring(0, 4));
            int month = Integer.parseInt(name.substring(5, 7));
            if (year < 1970 || month < 1 || month > 12) {
                return Integer.MIN_VALUE;
            }
            return year * 12 + month - 1;
        } catch (Throwable ignored) {
            return Integer.MIN_VALUE;
        }
    }

    private static boolean deleteRecursively(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        return file.delete();
    }
}
