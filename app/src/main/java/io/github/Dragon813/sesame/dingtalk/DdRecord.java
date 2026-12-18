package io.github.Dragon813.sesame.dingtalk;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;

/**
 * 贴贴/浇水记录与当日幂等状态。
 *
 * <p>记录写入 log/record.yyyy-MM-dd.log; 用户向贴浇流水由 {@link DdWater} 展示。
 * status.json 保存提醒幂等状态及今天对非当天消息的贴贴操作; 其余过程写入 {@link DdRuntime}。</p>
 */
public class DdRecord {

    private static File stateFile;

    /** 状态文件所属账号: 优先 userId, 其次 uid */
    private static String stateAccount = "";

    /** 当前已加载状态文件对应的账号 key */
    private static String loadedAccount = "";

    private static String stateDate = "";

    private static JSONObject stateCounts = new JSONObject();

    private static JSONArray stateKeys = new JSONArray();

    /** 提醒等事件的最近发送时间(毫秒), key 与计数 key 一致 */
    private static JSONObject stateTimes = new JSONObject();

    /** 今天对非当天消息执行的贴贴事件, 按操作时间计入当天统计 */
    private static JSONArray stateNonTodayEmotions = new JSONArray();

    /** 今天已成功贴出的消息ID(去重), 用于每日可贴消息数限制 */
    private static JSONArray stateEmotionMessageIds = new JSONArray();

    /** 今天已成功贴过的接收人UID(去重), 用于每日可贴人数限制 */
    private static JSONArray stateEmotionUserIds = new JSONArray();

    /** 状态文件最后修改时间, 用于跨进程序列刷新(钉钉进程写入, 模块界面读取) */
    private static long stateModified;

    private static long lastModifiedCheck;

    /** water/record 动作图标: 动作名后紧跟一个图标。 */
    private static final Map<String, String> ACTION_ICONS = new HashMap<>();

    static {
        ACTION_ICONS.put("群内贴贴", "👍");
        ACTION_ICONS.put("贴贴成功", "🎉");
        ACTION_ICONS.put("贴贴失败", "❌");
        ACTION_ICONS.put("贴贴受限", "🚫");
        ACTION_ICONS.put("贴贴观察", "👀");
        ACTION_ICONS.put("贴贴状态", "📌");
        ACTION_ICONS.put("贴贴汇总", "📈");
        ACTION_ICONS.put("收到贴贴", "💌");
        ACTION_ICONS.put("公益浇水", "💧");
        ACTION_ICONS.put("浇水成功", "✅");
        ACTION_ICONS.put("浇水失败", "❌");
        ACTION_ICONS.put("浇水掉绑", "⚠️");
        ACTION_ICONS.put("浇水日榜", "📊");
        ACTION_ICONS.put("浇水榜单", "📋");
        ACTION_ICONS.put("浇水汇总", "📈");
        ACTION_ICONS.put("专列浇水", "🚊");
        ACTION_ICONS.put("专列加群", "➕");
        ACTION_ICONS.put("专列链接", "🔗");
        ACTION_ICONS.put("专列完成", "🏁");
        ACTION_ICONS.put("群免打扰", "🔕");
        ACTION_ICONS.put("退群", "🚪");
        ACTION_ICONS.put("退群跳过", "⏭️");
        ACTION_ICONS.put("发送提醒", "📣");
        ACTION_ICONS.put("发送消息", "💬");
        ACTION_ICONS.put("发送失败", "❌");
        ACTION_ICONS.put("设贴提醒", "🔔");
        ACTION_ICONS.put("提醒失败", "❌");
        ACTION_ICONS.put("提醒跳过", "⏭️");
        ACTION_ICONS.put("提醒补发", "🔁");
        ACTION_ICONS.put("收到提醒", "🔔");
        ACTION_ICONS.put("群内提醒", "📢");
        ACTION_ICONS.put("应贴不足", "⚠️");
        ACTION_ICONS.put("应贴提醒", "📢");
        ACTION_ICONS.put("森林能量", "🌳");
        ACTION_ICONS.put("账号信息", "👤");
        ACTION_ICONS.put("初始配置", "⚙️");
        ACTION_ICONS.put("KeepAlive Alipay", "🔄️");
        ACTION_ICONS.put("版本自检", "🩺");
        ACTION_ICONS.put("授权续绑成功", "🔑");
        ACTION_ICONS.put("授权续绑失败", "❌");
    }

    /** 取动作图标, 未知动作返回空串。 */
    public static String actionIcon(String action) {
        String icon = action == null ? null : ACTION_ICONS.get(action);
        return icon == null ? "" : icon;
    }

    /** 日志中的消息内容: 去掉换行, 避免一条日志被拆成多行。 */
    public static String messageContent(String text) {
        if (text == null) {
            return "";
        }
        return text.replace('\r', ' ').replace('\n', ' ').trim();
    }

    public static File getLogFile() {
        File selected = null;
        for (File dir : getLogDirs()) {
            File file = new File(dir, logFileName());
            if (file.exists() && file.length() > 0
                    && (selected == null || file.lastModified() > selected.lastModified())) {
                selected = file;
            }
        }
        if (selected != null) {
            return selected;
        }
        File preferred = new File(getLogDirs().get(0), logFileName());
        File parent = preferred.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try {
            if (!preferred.exists()) {
                preferred.createNewFile();
            }
        } catch (Throwable ignored) {
        }
        return preferred;
    }

    private static String logFileName() {
        return Log.getLogFileName("record");
    }

    private static java.util.List<File> getLogDirs() {
        java.util.List<File> dirs = new java.util.ArrayList<>();
        dirs.add(DdConfig.getLogDirectory());
        return dirs;
    }

    public static void record(String action, String detail) {
        record(action, detail, detail);
    }

    /**
     * 写 record 日志, 并同步到 runtime。
     * detail 用于 record 文件(不带各类 ID), runtimeDetail 用于运行日志(带群/用户/消息 ID)。
     */
    public static void record(String action, String detail, String runtimeDetail) {
        String text = detail == null ? "" : detail;
        String rtText = runtimeDetail == null ? text : runtimeDetail;
        String time = new SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(new Date());
        String actionText = action == null ? "" : action;
        String line = time + " " + actionText + actionIcon(actionText) + text + "\n";
        boolean written = false;
        for (File dir : getLogDirs()) {
            try {
                if (!dir.exists()) {
                    dir.mkdirs();
                }
                if (!dir.isDirectory()) {
                    continue;
                }
                if (FileUtil.append2File(line, new File(dir, logFileName()))) {
                    written = true;
                    break;
                }
            } catch (Throwable ignored) {
            }
        }
        if (!written) {
            Log.error("dd: 记录写入失败 " + line.trim());
        }
        // record 文件写完后, 最后同步到运行日志
        DdRuntime.log("记录", "[" + (action == null ? "" : action) + "] " + rtText);
    }

    /**
     * 钉钉进程取到当前账号后调用, 用于按账号隔离状态文件。
     */
    public static synchronized void bindAccount(long uid, String userId) {
        String key = userId == null ? "" : userId.trim();
        if (key.isEmpty() && uid > 0L) {
            key = String.valueOf(uid);
        }
        if (key.isEmpty() || key.equals(stateAccount)) {
            return;
        }
        stateAccount = key;
        loadedAccount = "";
        stateFile = null;
        stateDate = "";
    }

    private static synchronized void ensureLoaded() {
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(new Date());
        String account = resolveAccount();
        if (stateDate.equals(today) && stateFile != null && account.equals(loadedAccount)) {
            return;
        }
        stateDate = today;
        loadedAccount = account;
        File dir = DdConfigV2.getUserConfigDirectory(account);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        stateFile = new File(dir, "status.json");
        loadState();
    }

    /** 优先使用钉钉进程绑定的账号, 未绑定时从 account.json 读取一次 */
    private static String resolveAccount() {
        if (!stateAccount.isEmpty()) {
            return stateAccount;
        }
        JSONObject account = DdAccount.load();
        String userId = account.optString("userId", "").trim();
        long uid = account.optLong("uid", 0L);
        if (userId.isEmpty() && uid > 0L) {
            userId = String.valueOf(uid);
        }
        stateAccount = userId;
        return stateAccount.isEmpty() ? "default" : stateAccount;
    }

    private static void loadState() {
        stateCounts = new JSONObject();
        stateKeys = new JSONArray();
        stateTimes = new JSONObject();
        stateNonTodayEmotions = new JSONArray();
        stateEmotionMessageIds = new JSONArray();
        stateEmotionUserIds = new JSONArray();
        stateModified = 0L;
        try {
            if (stateFile.exists()) {
                String text = FileUtil.readFromFile(stateFile);
                if (text != null && !text.trim().isEmpty()) {
                    JSONObject json = new JSONObject(text);
                    if (stateDate.equals(json.optString("date", ""))) {
                        JSONObject counts = json.optJSONObject("counts");
                        if (counts != null) {
                            stateCounts = counts;
                        }
                        JSONArray keys = json.optJSONArray("keys");
                        if (keys != null) {
                            stateKeys = keys;
                        }
                        JSONObject times = json.optJSONObject("times");
                        if (times != null) {
                            stateTimes = times;
                        }
                        JSONArray emotions = json.optJSONArray("nonTodayEmotions");
                        if (emotions != null) {
                            stateNonTodayEmotions = emotions;
                        }
                        JSONArray messageIds = json.optJSONArray("emotionMessageIds");
                        if (messageIds != null) {
                            stateEmotionMessageIds = messageIds;
                        }
                        JSONArray userIds = json.optJSONArray("emotionUserIds");
                        if (userIds != null) {
                            stateEmotionUserIds = userIds;
                        }
                    }
                }
                stateModified = stateFile.lastModified();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 钉钉进程写入后, 模块界面进程需要重新读取才能看到最新计数 */
    private static synchronized void refreshIfChanged() {
        long now = System.currentTimeMillis();
        if (now - lastModifiedCheck < 1000L) {
            return;
        }
        lastModifiedCheck = now;
        try {
            if (stateFile != null && stateFile.exists()
                    && stateFile.lastModified() != stateModified) {
                loadState();
            }
        } catch (Throwable ignored) {
        }
    }

    private static synchronized void persist() {
        try {
            JSONObject json = new JSONObject();
            json.put("date", stateDate);
            json.put("counts", stateCounts);
            json.put("keys", stateKeys);
            json.put("times", stateTimes);
            json.put("nonTodayEmotions", stateNonTodayEmotions);
            json.put("emotionMessageIds", stateEmotionMessageIds);
            json.put("emotionUserIds", stateEmotionUserIds);
            json.put("emotionMessageCount", stateEmotionMessageIds.length());
            json.put("emotionUserCount", stateEmotionUserIds.length());
            FileUtil.write2File(json.toString(), stateFile);
            stateModified = stateFile.lastModified();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 记录今天对非当天消息执行的一次有效贴贴。消息日期不参与统计口径,
     * 身份只使用 giverUid/receiverUid; 同一消息、同一贴出人、同一档位只记一次。
     */
    public static synchronized boolean recordNonTodayEmotion(String cid, long messageId,
                                                             long messageCreatedAt,
                                                             long giverUid, long receiverUid,
                                                             String emotionId, int energy,
                                                             long operatedAt) {
        ensureLoaded();
        if (cid == null || cid.isEmpty() || messageId <= 0L || giverUid <= 0L
                || receiverUid <= 0L || emotionId == null || emotionId.isEmpty() || energy <= 0) {
            return false;
        }
        for (int i = 0; i < stateNonTodayEmotions.length(); i++) {
            JSONObject item = stateNonTodayEmotions.optJSONObject(i);
            if (item != null && cid.equals(item.optString("cid", ""))
                    && item.optLong("messageId", 0L) == messageId
                    && item.optLong("giverUid", 0L) == giverUid
                    && item.optLong("receiverUid", 0L) == receiverUid
                    && emotionId.equals(item.optString("emotionId", ""))) {
                return false;
            }
        }
        try {
            JSONObject item = new JSONObject();
            item.put("cid", cid);
            item.put("messageId", messageId);
            item.put("messageCreatedAt", Math.max(0L, messageCreatedAt));
            item.put("giverUid", giverUid);
            item.put("receiverUid", receiverUid);
            item.put("emotionId", emotionId);
            item.put("energy", energy);
            item.put("operatedAt", operatedAt > 0L ? operatedAt : System.currentTimeMillis());
            stateNonTodayEmotions.put(item);
            persist();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 返回当天非当天消息贴贴事件的副本, 供各统计入口统一按 UID 合并。 */
    public static synchronized JSONArray loadNonTodayEmotions() {
        ensureLoaded();
        refreshIfChanged();
        try {
            return new JSONArray(stateNonTodayEmotions.toString());
        } catch (Throwable ignored) {
            return new JSONArray();
        }
    }

    /**
     * 成功贴出一条消息后记入当天统计(按消息ID和接收人UID去重)。
     * 同一消息重复回查/补贴不会重复计数。
     */
    public static synchronized boolean markEmotionSent(long messageId, long receiverUid) {
        ensureLoaded();
        if (messageId <= 0L) {
            return false;
        }
        boolean changed = false;
        if (!containsLong(stateEmotionMessageIds, messageId)) {
            stateEmotionMessageIds.put(messageId);
            changed = true;
        }
        if (receiverUid > 0L && !containsLong(stateEmotionUserIds, receiverUid)) {
            stateEmotionUserIds.put(receiverUid);
            changed = true;
        }
        if (changed) {
            persist();
        }
        return changed;
    }

    /** 当天已成功贴出的消息数(去重) */
    public static synchronized int emotionMessageCount() {
        ensureLoaded();
        refreshIfChanged();
        return stateEmotionMessageIds.length();
    }

    /** 当天已成功贴过的接收人数(去重) */
    public static synchronized int emotionUserCount() {
        ensureLoaded();
        refreshIfChanged();
        return stateEmotionUserIds.length();
    }

    public static synchronized boolean emotionMessageCounted(long messageId) {
        ensureLoaded();
        refreshIfChanged();
        return messageId > 0L && containsLong(stateEmotionMessageIds, messageId);
    }

    public static synchronized boolean emotionUserCounted(long uid) {
        ensureLoaded();
        refreshIfChanged();
        return uid > 0L && containsLong(stateEmotionUserIds, uid);
    }

    private static boolean containsLong(JSONArray array, long value) {
        for (int i = 0; i < array.length(); i++) {
            if (array.optLong(i, 0L) == value) {
                return true;
            }
        }
        return false;
    }

    public static synchronized int count(String prefix) {
        ensureLoaded();
        refreshIfChanged();
        return stateCounts.optInt(prefix, 0);
    }

    public static synchronized void increment(String prefix) {
        addValue(prefix, 1);
    }

    public static synchronized void addValue(String prefix, int delta) {
        ensureLoaded();
        try {
            stateCounts.put(prefix, stateCounts.optInt(prefix, 0) + delta);
        } catch (Throwable ignored) {
        }
        persist();
    }

    public static synchronized boolean hasKey(String key) {
        ensureLoaded();
        if (key == null) {
            return false;
        }
        for (int i = 0; i < stateKeys.length(); i++) {
            if (key.equals(stateKeys.optString(i))) {
                return true;
            }
        }
        return false;
    }

    public static synchronized void markKey(String key) {
        ensureLoaded();
        if (key == null || hasKey(key)) {
            return;
        }
        stateKeys.put(key);
        // 避免状态文件无限增长, 仅保留最近 2000 条
        while (stateKeys.length() > 2000) {
            stateKeys.remove(0);
        }
        persist();
    }

    /** 读取事件最近发送时间(毫秒), 0 表示未记录。 */
    public static synchronized long time(String key) {
        ensureLoaded();
        refreshIfChanged();
        return key == null ? 0L : stateTimes.optLong(key, 0L);
    }

    /** 记录事件最近发送时间(毫秒), 用于提醒间隔判断。 */
    public static synchronized void markTime(String key, long millis) {
        ensureLoaded();
        if (key == null) {
            return;
        }
        try {
            stateTimes.put(key, millis);
        } catch (Throwable ignored) {
        }
        persist();
    }
}
