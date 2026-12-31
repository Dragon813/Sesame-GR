package io.github.Dragon813.sesame.dingtalk.config;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import io.github.Dragon813.sesame.data.ModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.ChoiceModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.ListModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.StringModelField;
import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.model.normal.base.BaseModel;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.JsonUtil;
import io.github.Dragon813.sesame.util.Log;
import lombok.Data;

/**
 * 钉钉侧独立配置(ConfigV2 风格)。
 *
 * <p>整份配置使用 Jackson 序列化为 {@code config/&lt;钉钉uid&gt;/config_v2.json}, 基础项以
 * {@link ModelFields} 声明, 群/成员与合种水量列表作为附加段落一起持久化。
 * 账号归属由目录名(钉钉 uid)决定, 与支付宝侧 ConfigV2 一样一个账号只有一份配置,
 * 不再扫描多份配置按版本号择新; 与支付宝侧完全独立, 仅在设置页复用 ModelField 组件。</p>
 */
@Data
public class DdConfigV2 {

    private static final String TAG = DdConfigV2.class.getSimpleName();

    public static final String MODEL_CODE = "DdBasic";

    private static final String DEFAULT_FILE_NAME = "config_v2.json";

    /** 账号配置子目录名 */
    private static final String USER_DIR_NAME = "config";

    /** 每日滚动备份目录: 钉钉 sesame/bak(对应支付宝侧 sesame/bak) */
    private static final String BACKUP_DIR_NAME = "bak";

    /** 钉钉配置备份前缀, 与支付宝侧 config_v2_ 前缀区分, 互不覆盖 */
    private static final String BACKUP_FILE_PREFIX = "dd_config_v2_";

    private static final String BACKUP_FILE_EXT = ".json";

    /** 损坏配置另存后缀, 保留现场避免被后续默认配置直接覆盖 */
    private static final String CORRUPT_SUFFIX = ".corrupt.";

    /** 基础字段在 JSON 里的段落键, 跨进程合并时按字段粒度处理 */
    private static final String MODEL_FIELD_KEY = "modelFieldsMap";

    @JsonIgnore
    public static final DdConfigV2 INSTANCE = new DdConfigV2();

    /**
     * 当前内存配置所属账号(load 时记录)。
     * save 的目标账号与其不一致时拒绝写入, 防止切号竞态把上一账号的配置写进新账号文件。
     */
    @JsonIgnore
    private static String loadedUserId;

    /** 上次加载/保存后的磁盘配置文本: 用于判断磁盘是否被另一个进程(模块页/钉钉进程)改过。 */
    @JsonIgnore
    private static String baselineJson;

    public static final String F_ENABLED = "enabled";
    public static final String F_INTERVAL = "intervalMinutes";
    public static final String F_EXEC_AT_TIMES = "execAtTimes";
    public static final String F_CAPTURE = "captureEnabled";
    public static final String F_RUNTIME_LOG = "runtimeLogEnabled";
    public static final String F_WATERING_ENABLED = "wateringEnabled";
    public static final String F_SPECIAL_MAX_DEPTH = "specialMaxDepth";
    public static final String F_SPECIAL_MAX_JOIN = "specialMaxJoin";
    public static final String F_PER_USER_LIMIT = "perUserDailyLimit";
    public static final String F_DAILY_MSG_LIMIT = "dailyEmotionMessageLimit";
    public static final String F_DAILY_USER_LIMIT = "dailyEmotionUserLimit";
    public static final String F_MAX_SCAN = "maxMessagesScan";
    public static final String F_EMOTION_HISTORY_DAYS = "emotionHistoryDays";
    public static final String F_WATER_MUTE_GROUP = "waterMuteGroup";
    public static final String F_WATER_CONTINUE_OVER200 = "waterContinueOver200";
    public static final String F_REMIND_MODE = "noMessageRemindMode";
    public static final String F_REMIND_INTERVAL = "remindIntervalMinutes";
    public static final String F_REMIND_UNSENT_ENABLED = "remindUnsentEnabled";
    public static final String F_REMIND_UNSENT_RANGE = "remindUnsentRange";
    public static final String F_NO_MESSAGE_TEMPLATE = "noMessageTemplate";
    public static final String F_EMOTION_SHORTFALL_TEMPLATE = "emotionShortfallTemplate";
    public static final String F_NO_MESSAGE_MAX = "noMessageMaxPerUserPerDay";
    public static final String F_GROUP_INTERVAL = "groupIntervalSeconds";
    public static final String F_RETRY = "retry";
    public static final String F_MESSAGE_KEEP_DAYS = "messageKeepDays";
    public static final String F_LOG_KEEP_DAYS = "logKeepDays";
    public static final String F_LOG_TEXT_SIZE = "logTextSize";
    public static final String F_KEEP_ALIVE_ALIPAY = "keepAliveAlipayEnabled";
    public static final String F_KEEP_ALIVE_INTERVAL = "keepAliveIntervalMinutes";
    public static final String F_MESSAGE_INTERVAL = "messageSendIntervalSeconds";
    public static final String F_REMIND_LIKE_ENABLED = "remindLikeEnabled";
    public static final String F_REMIND_LIKE_RANGE = "remindLikeRange";
    public static final String F_REMIND_LIKE_TEMPLATE = "remindLikeTemplate";
    public static final String F_REMIND_WATER_ENABLED = "remindWaterEnabled";
    public static final String F_REMIND_WATER_RANGE = "remindWaterRange";
    public static final String F_REMIND_WATER_TEMPLATE = "remindWaterTemplate";
    public static final String F_REMIND_BE_ENABLED = "remindBeEnabled";
    public static final String F_REMIND_BE_RANGE = "remindBeRange";
    public static final String F_REMIND_BE_TEMPLATE = "remindBeTemplate";
    public static final String F_AUTH_REBIND = "alipayAuthRebindEnabled";
    public static final String F_BATTERY_PERM = "batteryPerm";
    public static final String F_EMOTION_PER_MINUTE = "emotionPerMinuteLimit";
    public static final String F_EMOTION_GAP_MS = "emotionSendGapMs";
    public static final String F_EMOTION_CONFIRM_MS = "emotionConfirmTimeoutMs";
    public static final String F_HISTORY_PAGES = "messageHistoryPages";
    public static final String F_HISTORY_TIMEOUT = "messageHistoryTimeoutMs";
    public static final String F_RECONCILE_MAX = "reconcileMaxPerScan";
    public static final String F_RECONCILE_GAP = "reconcileRequestGapMs";
    public static final String F_WATER_RANK_REFRESH = "waterRankRefreshMinutes";
    public static final String F_ONLY_CONFIGURED_GROUPS = "onlyConfiguredGroups";

    /** 基础页字段顺序, wateringEnabled 放在合种页 */
    public static final String[] BASIC_FIELD_CODES = {
            F_ENABLED, F_INTERVAL, F_EXEC_AT_TIMES,
            F_PER_USER_LIMIT, F_DAILY_MSG_LIMIT, F_DAILY_USER_LIMIT,
            F_MAX_SCAN, F_HISTORY_PAGES, F_HISTORY_TIMEOUT, F_EMOTION_HISTORY_DAYS,
            F_EMOTION_PER_MINUTE, F_EMOTION_GAP_MS, F_EMOTION_CONFIRM_MS,
            F_RECONCILE_MAX, F_RECONCILE_GAP, F_WATER_RANK_REFRESH, F_ONLY_CONFIGURED_GROUPS,
            F_WATER_MUTE_GROUP, F_WATER_CONTINUE_OVER200,
            F_GROUP_INTERVAL, F_RETRY,
            F_MESSAGE_KEEP_DAYS, F_LOG_KEEP_DAYS, F_LOG_TEXT_SIZE,
            F_KEEP_ALIVE_ALIPAY, F_KEEP_ALIVE_INTERVAL, F_BATTERY_PERM,
            F_RUNTIME_LOG, F_CAPTURE
    };

    /** 提醒页字段顺序 */
    public static final String[] REMIND_FIELD_CODES = {
            F_MESSAGE_INTERVAL,
            F_NO_MESSAGE_MAX, F_REMIND_INTERVAL,
            F_REMIND_MODE,
            F_REMIND_UNSENT_ENABLED, F_REMIND_UNSENT_RANGE, F_NO_MESSAGE_TEMPLATE,
            F_EMOTION_SHORTFALL_TEMPLATE,
            F_REMIND_LIKE_ENABLED, F_REMIND_LIKE_RANGE, F_REMIND_LIKE_TEMPLATE,
            F_REMIND_BE_ENABLED, F_REMIND_BE_RANGE, F_REMIND_BE_TEMPLATE,
            F_REMIND_WATER_ENABLED, F_REMIND_WATER_RANGE, F_REMIND_WATER_TEMPLATE
    };

    private static final String[] REMIND_LABELS = {"逐一提醒", "统一提醒"};
    private static final String[] REMIND_VALUES = {"each", "all"};

    /** ConfigV2 结构: 模型编码 -> 字段集合, Jackson 直接序列化该 Map */
    private Map<String, ModelFields> modelFieldsMap = new LinkedHashMap<>();

    /** 群与成员配置 */
    private List<DdConfig.Group> groups = new ArrayList<>();

    /** 应贴用户角色组: 所有群共用, 与各群成员绑定只记录角色名 */
    private List<DdConfig.RoleGroup> roleGroups = new ArrayList<>();

    /** 内置默认角色组是否已补入过: 只补一次, 用户删除后不再自动加回 */
    private boolean roleGroupsSeeded;

    /** 合种日浇水量: cid -> 每日克数 */
    private Map<String, Integer> cooperateWaterList = new LinkedHashMap<>();

    /** 合种总水量: cid -> 累计上限克数 */
    private Map<String, Integer> cooperateWaterTotalLimitList = new LinkedHashMap<>();

    /** 专列浇水: cid -> 累计总水量目标克数(单日浇水上限 500g, 跨天累计直到目标) */
    private Map<String, Integer> specialWaterList = new LinkedHashMap<>();

    /** 浇水未浇够提醒: 需要发送提醒的群 cid 集合 */
    private Set<String> remindWaterGroups = new LinkedHashSet<>();

    private long accountUid;

    /** 核贴判断偏离间隔(毫秒): 钉钉贴贴时间与支付宝能量到账时间相差不超过该值时视为已确认。 */
    private int verifyDeviationMs = 800;

    /** 配置保存版本号(毫秒), 仅作排查参考; 账号归属由目录名决定, 不再用于多目录择新。 */
    private long revision;

    private String accountUserId = "";

    private String accountCorpId = "";

    @JsonIgnore
    private transient boolean init;

    public DdConfigV2() {
        modelFieldsMap.put(MODEL_CODE, createDefaultFields());
    }

    @JsonIgnore
    public ModelFields getFields() {
        return modelFieldsMap.get(MODEL_CODE);
    }

    @JsonIgnore
    public ModelField<?> get(String code) {
        ModelFields fields = getFields();
        return fields == null ? null : fields.get(code);
    }

    @JsonIgnore
    public boolean enabledValue() {
        return bool(F_ENABLED);
    }

    /** 贴历史消息天数(0 只处理当天, N 表示同时处理并统计前 N 天) */
    @JsonIgnore
    public int emotionHistoryDaysValue() {
        return Math.max(0, integer(F_EMOTION_HISTORY_DAYS));
    }

    /** 上一轮执行结束后, 等待多少分钟再执行下一轮 */
    @JsonIgnore
    public int intervalMinutesValue() {
        return integer(F_INTERVAL);
    }

    /** 固定的定时执行时间点(HH/HHmm/HHmmss, 逗号分隔; -1 表示关闭) */
    @JsonIgnore
    public List<String> execAtTimesValue() {
        return stringList(F_EXEC_AT_TIMES);
    }

    @JsonIgnore
    public boolean captureEnabledValue() {
        return bool(F_CAPTURE);
    }

    @JsonIgnore
    public boolean runtimeLogEnabledValue() {
        return bool(F_RUNTIME_LOG);
    }

    /** 钉钉侧日志页字体大小(sp), 未配置时回退 14 */
    @JsonIgnore
    public int logTextSizeValue() {
        int value = integer(F_LOG_TEXT_SIZE);
        if (value <= 0) {
            return 14;
        }
        return Math.max(10, Math.min(28, value));
    }

    @JsonIgnore
    public boolean hasAccount() {
        return accountUid > 0L || (accountUserId != null && !accountUserId.isEmpty());
    }

    @JsonIgnore
    public boolean matchesAccount(long uid, String userId, String corpId) {
        if (accountUid > 0L && uid > 0L && accountUid != uid) {
            return false;
        }
        if (accountUserId != null && !accountUserId.isEmpty()
                && userId != null && !userId.isEmpty() && !accountUserId.equals(userId)) {
            return false;
        }
        if (accountCorpId != null && !accountCorpId.isEmpty()
                && corpId != null && !corpId.isEmpty() && !accountCorpId.equals(corpId)) {
            return false;
        }
        return true;
    }

    /**
     * 默认配置, 供新账号首次使用时复制。
     */
    public static File getDefaultFile() {
        return new File(DdConfig.getConfigDirectory(), DEFAULT_FILE_NAME);
    }

    /** 账号配置目录: sesame/config/&lt;钉钉uid&gt; */
    public static File getUserConfigDirectory(String userId) {
        return new File(new File(DdConfig.getConfigDirectory(), USER_DIR_NAME),
                safeUserId(userId));
    }

    /** 账号配置文件: sesame/config/&lt;钉钉uid&gt;/config_v2.json */
    public static File getUserConfigFile(String userId) {
        return new File(getUserConfigDirectory(userId), DEFAULT_FILE_NAME);
    }

    /**
     * 读取指定账号的独立配置(账号键只使用钉钉数字 uid, 不再退回会话 userId)。
     *
     * <p>一个账号只有一份配置, 与支付宝侧一致直接读写账号目录下的 config_v2.json;
     * 旧目录里的历史配置不做迁移和兼容。</p>
     */
    public static synchronized DdConfigV2 load(String userId) {
        return loadSingle(userId == null ? "" : userId.trim());
    }

    /**
     * 按钉钉当前账号加载配置。
     *
     * <p>账号键只使用数字 uid(与设置页、记录目录一致), 不再退回会话 userId;
     * 取不到 uid 时按支付宝侧逻辑回退默认配置, 不去用别的账号的配置。</p>
     */
    public static synchronized DdConfigV2 loadForAccount(long uid) {
        String key = accountKey(uid);
        // 与支付宝侧一致: 账号未知时使用默认配置, 避免读到/执行别的账号的配置
        return loadSingle(key);
    }

    /**
     * 账号键: 只使用钉钉数字 uid。
     * 与支付宝侧一致, 一个账号只有一份配置, 不再按会话 userId / uid 各存一份。
     */
    public static String accountKey(long uid) {
        return uid > 0L ? String.valueOf(uid) : "";
    }

    /**
     * 单文件读取。
     *
     * <p>顺序: 账号配置(含临时文件/每日备份恢复) -&gt; 默认配置(仅全新账号继承) -&gt; 内置默认值。
     * 账号文件存在但已损坏时不会用默认配置覆盖它(损坏内容会另存为 *.corrupt.*)。</p>
     */
    private static synchronized DdConfigV2 loadSingle(String safeId) {
        // 换账号/重新加载时先清掉上一份配置的磁盘基线, 避免 save() 误判"无改动"而跳过初始化写入
        baselineJson = null;
        File targetFile = safeId.isEmpty() ? getDefaultFile() : getUserConfigFile(safeId);
        boolean existed = targetFile.isFile();
        // 正式文件 -> 写入残留临时文件 -> 每日滚动备份
        DdConfigV2 parsed = readWithRecovery(targetFile, safeId);
        if (parsed == null && !existed) {
            // 文件不存在但目录里残留 .tmp(写入未完成被中断): 先用临时文件恢复这次写入
            parsed = recoverFromTmp(targetFile);
        }
        boolean fromDefault = false;
        if (parsed == null && !safeId.isEmpty() && !existed) {
            // 仅在账号配置确实不存在(全新账号)时才继承默认配置, 避免已有配置被默认值覆盖
            parsed = readFile(getDefaultFile());
            fromDefault = parsed != null;
        }
        if (parsed != null) {
            INSTANCE.applyParsed(parsed);
            INSTANCE.init = true;
            loadedUserId = safeId;
            if (!safeId.isEmpty() && fromDefault) {
                // 新账号继承默认配置: 先清掉默认配置里可能残留的账号信息, 避免新账号带上别的账号标识
                INSTANCE.setAccountUid(0L);
                INSTANCE.setAccountUserId("");
                INSTANCE.setAccountCorpId("");
                INSTANCE.save(safeId);
            } else {
                // 把当前版本新增的字段补进配置文件, 旧版本遗留/已删除的键原样保留
                ensureFieldsOnDisk(targetFile, safeId);
            }
        } else {
            INSTANCE.resetToDefaults();
            INSTANCE.init = true;
            loadedUserId = safeId;
            if (safeId.isEmpty()) {
                writeDefaultFile();
            } else {
                INSTANCE.save(safeId);
            }
        }
        // 记录磁盘基线, 供 save() 判断磁盘是否被另一个进程改过
        baselineJson = targetFile.isFile() ? FileUtil.readFromFile(targetFile) : null;
        return INSTANCE;
    }

    /**
     * 列出已存在的钉钉账号配置: 目录名(钉钉 uid) -&gt; 配置。
     *
     * <p>扫描 sesame/config/&lt;钉钉uid&gt;/config_v2.json, 供设置页展示钉钉账号列表。</p>
     */
    public static synchronized Map<String, DdConfigV2> listProfiles() {
        Map<String, File> newest = new LinkedHashMap<>();
        File configRoot = new File(DdConfig.getConfigDirectory(), USER_DIR_NAME);
        File[] userDirs = configRoot.listFiles();
        if (userDirs != null) {
            for (File userDir : userDirs) {
                if (userDir == null || !userDir.isDirectory()) {
                    continue;
                }
                File file = new File(userDir, DEFAULT_FILE_NAME);
                if (!file.isFile()) {
                    continue;
                }
                String id = userDir.getName();
                if (id.isEmpty()) {
                    continue;
                }
                File old = newest.get(id);
                if (old == null || file.lastModified() > old.lastModified()) {
                    newest.put(id, file);
                }
            }
        }
        Map<String, DdConfigV2> result = new LinkedHashMap<>();
        for (Map.Entry<String, File> entry : newest.entrySet()) {
            DdConfigV2 config = readFile(entry.getValue());
            if (config != null) {
                result.put(entry.getKey(), config);
            }
        }
        return result;
    }

    /**
     * 保存配置。
     *
     * <p>落盘顺序与支付宝侧 ConfigV2 一致: 跨账号写守卫 -&gt; 合并磁盘旧键 -&gt; 原子写入 -&gt; 每日滚动备份。</p>
     */
    public boolean save(String userId) {
        String target = userId == null ? "" : userId.trim();
        // 跨账号写守卫: 内存配置属于别的账号时拒绝写入, 防止切号竞态把上一账号配置写进新账号文件
        if (loadedUserId != null && !loadedUserId.equals(target)) {
            DdRuntime.log("配置", "保存跳过#内存配置属于["
                    + (loadedUserId.isEmpty() ? "默认" : loadedUserId)
                    + "]#拒绝写入[" + (target.isEmpty() ? "默认" : target) + "]");
            return false;
        }
        File file = target.isEmpty() ? getDefaultFile() : getUserConfigFile(target);
        String memJson = JsonUtil.toFormatJsonString(this);
        // 无改动不写盘: 按落盘合并规则求出的结果与磁盘基线一致时才跳过
        // (不能用「基线包含内存」判断, 否则取消条目/删除键等缩减改动会被误判为无改动),
        // 不刷新 revision、不触发备份、不改文件时间; 磁盘被别的进程更新过则先重载
        if (baselineJson != null && file.isFile()) {
            String expected = JsonUtil.mergeKeepingSourceKeys(baselineJson, memJson);
            if (expected != null && JsonUtil.isSameData(expected, baselineJson)) {
                reloadIfDiskChanged(file);
                loadedUserId = target;
                return true;
            }
        }
        this.revision = System.currentTimeMillis();
        String json = memJson;
        File parent = file.getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        // 落盘时保留磁盘上旧版本遗留/已删除字段的键, 避免升级后保存把旧数据删掉
        if (file.isFile()) {
            String diskJson = FileUtil.readFromFile(file);
            if (diskJson != null && !diskJson.trim().isEmpty()) {
                if (baselineJson != null && !JsonUtil.isSameData(diskJson, baselineJson)) {
                    // 磁盘在本次加载之后被另一个进程(模块页/钉钉进程)改过:
                    // 只写回本进程改过的字段/段落, 其余采用磁盘值, 避免双方互相覆盖刚保存的改动
                    String merged = mergeDiskKeepingLocal(json, diskJson, baselineJson);
                    if (merged != null) {
                        json = merged;
                        applyMergedToMemory(json);
                        DdRuntime.log("配置", "磁盘已被其他进程更新, 已合并本进程改动后保存");
                    } else {
                        // 合并异常时退回"保留磁盘旧键"的老路径, 保证仍能落盘
                        String fallback = JsonUtil.mergeKeepingSourceKeys(diskJson, json);
                        if (fallback != null) {
                            json = fallback;
                        }
                    }
                } else {
                    String merged = JsonUtil.mergeKeepingSourceKeys(diskJson, json);
                    if (merged != null) {
                        json = merged;
                    }
                }
            }
        }
        boolean success = FileUtil.write2File(json, file);
        if (success) {
            loadedUserId = target;
            baselineJson = json;
            // 每日滚动备份: 与支付宝侧一致, 默认配置不做备份, 全默认配置也不备份
            if (!target.isEmpty() && !isAllDefaultsValue()) {
                backupWithRolling(target);
            }
            DdRuntime.log("配置", "保存 " + (target.isEmpty() ? "默认" : target));
        } else {
            Log.error(TAG, "钉钉配置保存失败: " + file.getPath());
        }
        return success;
    }

    /**
     * 无改动跳过写入时, 如果磁盘已被另一进程改过, 先把磁盘内容重载进内存, 避免界面继续用旧值。
     */
    private void reloadIfDiskChanged(File file) {
        try {
            String disk = FileUtil.readFromFile(file);
            if (disk == null || disk.trim().isEmpty()
                    || (baselineJson != null && JsonUtil.isSameData(disk, baselineJson))) {
                return;
            }
            DdConfigV2 parsed = JsonUtil.copyMapper().readValue(disk, DdConfigV2.class);
            applyParsed(parsed);
            baselineJson = disk;
            DdRuntime.log("配置", "磁盘已被其他进程更新, 本进程无改动, 已重载并跳过写入");
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 跨进程合并: 磁盘在本次加载之后被改过时, 只把本进程改过的字段/段落写回, 其余采用磁盘值。
     *
     * <p>与支付宝侧 ConfigV2 的 mergeDiskChanges 同原理: 基础字段按字段比对, 群/水量等段落按整段比对。</p>
     */
    private static String mergeDiskKeepingLocal(String memJson, String diskJson, String baseJson) {
        try {
            JsonNode mem = JsonUtil.copyMapper().readTree(memJson);
            JsonNode disk = JsonUtil.copyMapper().readTree(diskJson);
            JsonNode base = JsonUtil.copyMapper().readTree(baseJson);
            if (mem == null || disk == null || !mem.isObject() || !disk.isObject()) {
                return null;
            }
            ObjectNode merged = ((ObjectNode) disk).deepCopy();
            Iterator<Map.Entry<String, JsonNode>> it = mem.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> entry = it.next();
                String key = entry.getKey();
                JsonNode memValue = entry.getValue();
                JsonNode diskValue = disk.get(key);
                JsonNode baseValue = base == null ? null : base.get(key);
                if (MODEL_FIELD_KEY.equals(key) && memValue != null && memValue.isObject()
                        && diskValue != null && diskValue.isObject()
                        && baseValue != null && baseValue.isObject()) {
                    merged.set(key, mergeModelFields(memValue, diskValue, baseValue));
                } else if (diskValue != null && baseValue != null && baseValue.equals(memValue)) {
                    // 本进程没改这一段: 保留磁盘值(merged 里已经是磁盘值)
                    continue;
                } else if (memValue != null) {
                    merged.set(key, memValue.deepCopy());
                }
            }
            return JsonUtil.copyMapper().writerWithDefaultPrettyPrinter().writeValueAsString(merged);
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    /** 基础字段按字段粒度合并: 本进程改过的字段用内存值, 未改的用磁盘值。 */
    private static JsonNode mergeModelFields(JsonNode memModels, JsonNode diskModels, JsonNode baseModels) {
        ObjectNode merged = ((ObjectNode) diskModels).deepCopy();
        Iterator<Map.Entry<String, JsonNode>> models = memModels.fields();
        while (models.hasNext()) {
            Map.Entry<String, JsonNode> model = models.next();
            JsonNode memFields = model.getValue();
            JsonNode diskFields = diskModels.get(model.getKey());
            JsonNode baseFields = baseModels.get(model.getKey());
            if (memFields == null || !memFields.isObject() || diskFields == null || !diskFields.isObject()
                    || baseFields == null || !baseFields.isObject()) {
                if (memFields != null) {
                    merged.set(model.getKey(), memFields.deepCopy());
                }
                continue;
            }
            ObjectNode out = ((ObjectNode) diskFields).deepCopy();
            Iterator<Map.Entry<String, JsonNode>> fields = memFields.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                JsonNode baseField = baseFields.get(field.getKey());
                if (baseField != null && baseField.equals(field.getValue())) {
                    // 本进程未改动该字段: 保留磁盘值
                    continue;
                }
                out.set(field.getKey(), field.getValue().deepCopy());
            }
            merged.set(model.getKey(), out);
        }
        return merged;
    }

    /** 合并后的内容回写到内存, 让后续保存沿用合并结果, 避免反复覆盖。 */
    private void applyMergedToMemory(String mergedJson) {
        try {
            DdConfigV2 parsed = JsonUtil.copyMapper().readValue(mergedJson, DdConfigV2.class);
            applyParsed(parsed);
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 安全导入配置: 先读入内存并解析校验, 通过后再写入目标账号配置文件。
     */
    public static synchronized boolean importConfig(String userId, java.io.InputStream inputStream) {
        try {
            byte[] bytes = FileUtil.readAllBytes(inputStream);
            if (bytes == null || bytes.length == 0) {
                return false;
            }
            String json = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            try {
                JsonUtil.copyMapper().readValue(json, DdConfigV2.class);
            } catch (Throwable parseError) {
                return false;
            }
            File file = userId == null || userId.trim().isEmpty()
                    ? getDefaultFile() : getUserConfigFile(userId.trim());
            File parent = file.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            boolean success = FileUtil.write2File(json, file);
            if (success) {
                // 导入内容已覆盖当前账号配置: 同步磁盘基线, 避免本进程下次保存又写回旧值
                String target = userId == null ? "" : userId.trim();
                if (loadedUserId != null && loadedUserId.equals(target)) {
                    baselineJson = json;
                }
            }
            return success;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 生成执行器使用的运行时快照; 群与水量列表在保存前由设置页同步回本对象。
     */
    @JsonIgnore
    public DdConfig toRuntimeConfig() {
        DdConfig config = new DdConfig();
        config.enabled = bool(F_ENABLED);
        config.batteryPerm = bool(F_BATTERY_PERM);
        config.alipayAuthRebindEnabled = bool(F_AUTH_REBIND);
        config.wateringEnabled = bool(F_WATERING_ENABLED);
        config.specialMaxDepth = integer(F_SPECIAL_MAX_DEPTH);
        config.specialMaxJoin = integer(F_SPECIAL_MAX_JOIN);
        config.perUserDailyLimit = integer(F_PER_USER_LIMIT);
        config.dailyEmotionMessageLimit = integer(F_DAILY_MSG_LIMIT);
        config.dailyEmotionUserLimit = integer(F_DAILY_USER_LIMIT);
        config.maxMessagesScan = integer(F_MAX_SCAN);
        config.emotionHistoryDays = integer(F_EMOTION_HISTORY_DAYS);
        config.waterMuteGroup = bool(F_WATER_MUTE_GROUP);
        config.waterContinueOver200 = bool(F_WATER_CONTINUE_OVER200);
        config.noMessageRemindMode = valueOf(REMIND_VALUES, integer(F_REMIND_MODE), "each");
        config.remindIntervalMinutes = integer(F_REMIND_INTERVAL);
        config.remindUnsentEnabled = bool(F_REMIND_UNSENT_ENABLED);
        config.remindUnsentRange = string(F_REMIND_UNSENT_RANGE);
        config.noMessageTemplate = string(F_NO_MESSAGE_TEMPLATE);
        config.emotionShortfallTemplate = string(F_EMOTION_SHORTFALL_TEMPLATE);
        config.noMessageMaxPerUserPerDay = integer(F_NO_MESSAGE_MAX);
        config.groupIntervalSeconds = integer(F_GROUP_INTERVAL);
        config.retry = integer(F_RETRY);
        config.messageKeepDays = integer(F_MESSAGE_KEEP_DAYS);
        config.logKeepDays = integer(F_LOG_KEEP_DAYS);
        config.messageSendIntervalSeconds = integer(F_MESSAGE_INTERVAL);
        config.emotionPerMinuteLimit = integer(F_EMOTION_PER_MINUTE);
        config.emotionSendGapMs = integer(F_EMOTION_GAP_MS);
        config.emotionConfirmTimeoutMs = integer(F_EMOTION_CONFIRM_MS);
        config.messageHistoryPages = integer(F_HISTORY_PAGES);
        config.messageHistoryTimeoutMs = integer(F_HISTORY_TIMEOUT);
        config.reconcileMaxPerScan = integer(F_RECONCILE_MAX);
        config.reconcileRequestGapMs = integer(F_RECONCILE_GAP);
        config.waterRankRefreshMinutes = integer(F_WATER_RANK_REFRESH);
        config.onlyConfiguredGroups = bool(F_ONLY_CONFIGURED_GROUPS);
        config.remindLikeEnabled = bool(F_REMIND_LIKE_ENABLED);
        config.remindLikeRange = string(F_REMIND_LIKE_RANGE);
        config.remindLikeTemplate = string(F_REMIND_LIKE_TEMPLATE);
        config.remindWaterEnabled = bool(F_REMIND_WATER_ENABLED);
        config.remindWaterRange = string(F_REMIND_WATER_RANGE);
        config.remindWaterTemplate = string(F_REMIND_WATER_TEMPLATE);
        config.remindBeEnabled = bool(F_REMIND_BE_ENABLED);
        config.remindBeRange = string(F_REMIND_BE_RANGE);
        config.remindBeTemplate = string(F_REMIND_BE_TEMPLATE);
        config.accountUid = accountUid;
        config.accountUserId = accountUserId == null ? "" : accountUserId;
        config.accountCorpId = accountCorpId == null ? "" : accountCorpId;
        config.groups.clear();
        if (groups != null) {
            config.groups.addAll(groups);
        }
        // 全局角色组: 新配置直接取全局列表; 旧配置挂在各群下的角色组按名字合并带出(只读, 不回写旧字段)
        config.roleGroups.clear();
        if (roleGroups != null && !roleGroups.isEmpty()) {
            for (DdConfig.RoleGroup role : roleGroups) {
                if (role != null && role.name != null && !role.name.isEmpty()) {
                    config.roleGroups.add(new DdConfig.RoleGroup(role.name,
                            Math.max(0, role.energy), Math.max(0, role.beEmotionEnergy)));
                }
            }
        } else if (groups != null) {
            for (DdConfig.Group group : groups) {
                if (group == null || group.roleGroups == null) {
                    continue;
                }
                for (DdConfig.RoleGroup role : group.roleGroups) {
                    if (role == null || role.name == null || role.name.isEmpty()) {
                        continue;
                    }
                    boolean exists = false;
                    for (DdConfig.RoleGroup existing : config.roleGroups) {
                        if (role.name.equals(existing.name)) {
                            exists = true;
                            break;
                        }
                    }
                    if (!exists) {
                        config.roleGroups.add(new DdConfig.RoleGroup(role.name,
                                Math.max(0, role.energy), Math.max(0, role.beEmotionEnergy)));
                    }
                }
            }
        }
        config.cooperateWaterList.clear();
        if (cooperateWaterList != null) {
            config.cooperateWaterList.putAll(cooperateWaterList);
        }
        config.cooperateWaterTotalLimitList.clear();
        if (cooperateWaterTotalLimitList != null) {
            config.cooperateWaterTotalLimitList.putAll(cooperateWaterTotalLimitList);
        }
        config.specialWaterList.clear();
        if (specialWaterList != null) {
            config.specialWaterList.putAll(specialWaterList);
        }
        config.remindWaterGroups.clear();
        if (remindWaterGroups != null) {
            config.remindWaterGroups.addAll(remindWaterGroups);
        }
        return config;
    }

    private void applyParsed(DdConfigV2 parsed) {
        ModelFields defaults = createDefaultFields();
        ModelFields loaded = parsed.modelFieldsMap == null ? null : parsed.modelFieldsMap.get(MODEL_CODE);
        if (loaded != null) {
            for (Map.Entry<String, ModelField<?>> entry : loaded.entrySet()) {
                ModelField<?> target = defaults.get(entry.getKey());
                ModelField<?> source = entry.getValue();
                if (target != null && source != null) {
                    target.setObjectValue(source.getValue());
                }
            }
        }
        modelFieldsMap.clear();
        modelFieldsMap.put(MODEL_CODE, defaults);
        groups = parsed.groups == null ? new ArrayList<>() : parsed.groups;
        roleGroups = parsed.roleGroups == null ? new ArrayList<>() : parsed.roleGroups;
        roleGroupsSeeded = parsed.roleGroupsSeeded;
        cooperateWaterList = parsed.cooperateWaterList == null
                ? new LinkedHashMap<>() : parsed.cooperateWaterList;
        cooperateWaterTotalLimitList = parsed.cooperateWaterTotalLimitList == null
                ? new LinkedHashMap<>() : parsed.cooperateWaterTotalLimitList;
        specialWaterList = parsed.specialWaterList == null
                ? new LinkedHashMap<>() : parsed.specialWaterList;
        remindWaterGroups = parsed.remindWaterGroups == null
                ? new LinkedHashSet<>() : parsed.remindWaterGroups;
        accountUid = parsed.accountUid;
        revision = parsed.revision;
        verifyDeviationMs = parsed.verifyDeviationMs > 0 ? parsed.verifyDeviationMs : 800;
        accountUserId = parsed.accountUserId == null ? "" : parsed.accountUserId;
        accountCorpId = parsed.accountCorpId == null ? "" : parsed.accountCorpId;
    }

    private void resetToDefaults() {
        modelFieldsMap.clear();
        modelFieldsMap.put(MODEL_CODE, createDefaultFields());
        groups = new ArrayList<>();
        roleGroups = new ArrayList<>();
        roleGroupsSeeded = false;
        cooperateWaterList = new LinkedHashMap<>();
        cooperateWaterTotalLimitList = new LinkedHashMap<>();
        specialWaterList = new LinkedHashMap<>();
        remindWaterGroups = new LinkedHashSet<>();
        accountUid = 0L;
        accountUserId = "";
        accountCorpId = "";
        verifyDeviationMs = 800;
    }

    private void set(String code, Object value) {
        ModelField<?> field = get(code);
        if (field != null) {
            field.setObjectValue(value);
        }
    }

    private boolean bool(String code) {
        ModelField<?> field = get(code);
        return field != null && Boolean.TRUE.equals(field.getValue());
    }

    private int integer(String code) {
        ModelField<?> field = get(code);
        return field != null && field.getValue() instanceof Number
                ? ((Number) field.getValue()).intValue() : 0;
    }

    private String string(String code) {
        ModelField<?> field = get(code);
        Object value = field == null ? null : field.getValue();
        return value == null ? "" : String.valueOf(value);
    }

    private List<String> stringList(String code) {
        List<String> result = new ArrayList<>();
        ModelField<?> field = get(code);
        Object value = field == null ? null : field.getValue();
        if (value instanceof List) {
            for (Object item : (List<?>) value) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
        }
        return result;
    }

    /**
     * 写出一份内置默认配置, 便于用户直接编辑或分发。
     */
    private static void writeDefaultFile() {
        try {
            File file = getDefaultFile();
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            FileUtil.write2File(JsonUtil.toFormatJsonString(new DdConfigV2()), file);
        } catch (Throwable ignored) {
        }
    }

    private static DdConfigV2 readFile(File file) {
        if (file == null || !file.exists()) {
            return null;
        }
        try {
            String json = FileUtil.readFromFile(file);
            if (json == null || json.trim().isEmpty()) {
                return null;
            }
            return JsonUtil.copyMapper().readValue(json, DdConfigV2.class);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 读取配置并容错恢复(与支付宝侧 ConfigV2 的写入善后+备份机制一致):
     * 正式文件解析失败时, 依次尝试写入事务残留的 .tmp.* 临时文件、sesame/bak 下的每日滚动备份;
     * 恢复成功会写回正式文件并清理临时文件。全部失败时把损坏内容另存为 *.corrupt.&lt;时间&gt;,
     * 避免原文件被后续默认配置直接覆盖, 留下可人工找回的副本。
     */
    private static DdConfigV2 readWithRecovery(File file, String userId) {
        if (file == null || !file.isFile()) {
            return null;
        }
        DdConfigV2 parsed = readFile(file);
        if (parsed != null) {
            return parsed;
        }
        DdConfigV2 recovered = recoverFromTmp(file);
        if (recovered == null) {
            recovered = recoverFromBackup(file, userId);
        }
        if (recovered != null) {
            return recovered;
        }
        preserveCorruptFile(file);
        return null;
    }

    /** 写入事务善后: 从同目录残留的 .tmp.* 临时文件恢复(进程写入时被杀, 临时文件保留最后一份完整配置)。 */
    private static DdConfigV2 recoverFromTmp(File file) {
        File dir = file.getParentFile();
        if (dir == null) {
            return null;
        }
        String prefix = file.getName() + ".tmp.";
        File[] candidates = dir.listFiles((d, name) -> name.startsWith(prefix));
        if (candidates == null || candidates.length == 0) {
            return null;
        }
        Arrays.sort(candidates, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (File tmp : candidates) {
            DdConfigV2 parsed = readFile(tmp);
            String tmpJson = FileUtil.readFromFile(tmp);
            if (parsed == null || tmpJson == null || tmpJson.trim().isEmpty()) {
                try {
                    tmp.delete();
                } catch (Throwable ignored) {
                }
                continue;
            }
            if (FileUtil.write2File(tmpJson, file)) {
                try {
                    tmp.delete();
                } catch (Throwable ignored) {
                }
                DdRuntime.log("配置", "已从临时文件恢复: " + file.getName() + "#" + tmp.getName());
                return parsed;
            }
        }
        return null;
    }

    /** 备份恢复: 从该账号的每日滚动备份里取最新一份可解析的配置写回正式文件。 */
    private static DdConfigV2 recoverFromBackup(File file, String userId) {
        int max = backupMaxCount();
        List<File> backups = new ArrayList<>();
        for (int i = 0; i < max; i++) {
            File backup = backupFile(userId, i);
            if (backup.isFile()) {
                backups.add(backup);
            }
        }
        if (backups.isEmpty()) {
            return null;
        }
        // API 21 兼容: 用 Collections.sort 而不是 List.sort(后者需要 API 24)
        java.util.Collections.sort(backups, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (File backup : backups) {
            DdConfigV2 parsed = readFile(backup);
            String json = FileUtil.readFromFile(backup);
            if (parsed == null || json == null || json.trim().isEmpty()) {
                continue;
            }
            if (FileUtil.write2File(json, file)) {
                DdRuntime.log("配置", "已从备份恢复: " + backup.getName() + " -> " + file.getName());
                return parsed;
            }
        }
        return null;
    }

    /** 无法解析又无临时文件/备份可恢复: 把损坏内容另存一份, 再让调用方重建配置。 */
    private static void preserveCorruptFile(File file) {
        try {
            String json = FileUtil.readFromFile(file);
            if (json == null || json.trim().isEmpty()) {
                return;
            }
            String stamp = new SimpleDateFormat("yyyyMMddHHmmss", Locale.getDefault())
                    .format(new Date());
            File keep = new File(file.getParentFile(), file.getName() + CORRUPT_SUFFIX + stamp);
            if (FileUtil.write2File(json, keep)) {
                // 另存成功才移除原文件, 保证损坏数据不会丢
                file.delete();
                Log.error(TAG, "钉钉配置无法解析, 已另存损坏文件: " + keep.getName());
                DdRuntime.log("配置", "文件已损坏, 原文件另存为: " + keep.getName());
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    /** 把当前版本新增的字段补进配置文件; 磁盘上旧版本遗留/已删除的键原样保留。 */
    private static void ensureFieldsOnDisk(File file, String userId) {
        try {
            if (file == null || !file.isFile()) {
                return;
            }
            String diskJson = FileUtil.readFromFile(file);
            if (diskJson == null || diskJson.trim().isEmpty()) {
                return;
            }
            String merged = JsonUtil.mergeKeepingSourceKeys(diskJson,
                    JsonUtil.toFormatJsonString(INSTANCE));
            if (merged == null || JsonUtil.isSameData(diskJson, merged)) {
                return;
            }
            if (FileUtil.write2File(merged, file)) {
                DdRuntime.log("配置", "补充新增字段: " + (userId == null || userId.isEmpty() ? "默认" : userId));
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    /** 备份目录: 钉钉 sesame/bak, 与支付宝侧 sesame/bak 各自独立。 */
    private static File getBackupDirectory() {
        File dir = new File(DdConfig.getConfigDirectory(), BACKUP_DIR_NAME);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    /** 备份保留份数沿用支付宝侧“按天和修改备份配置保存数(滚动覆盖)”, 取不到时用 5 份。 */
    private static int backupMaxCount() {
        int count = 5;
        try {
            Integer configured = BaseModel.backupConfigDays == null
                    ? null : BaseModel.backupConfigDays.getValue();
            if (configured != null && configured > 0) {
                count = configured;
            }
        } catch (Throwable ignored) {
        }
        if (count < 1) {
            count = 1;
        }
        return Math.min(count, 26);
    }

    private static String backupUserKey(String userId) {
        return userId == null || userId.trim().isEmpty() ? "default" : safeUserId(userId.trim());
    }

    private static File backupFile(String userId, int index) {
        return new File(getBackupDirectory(), BACKUP_FILE_PREFIX + backupUserKey(userId)
                + "_" + (char) ('A' + index) + BACKUP_FILE_EXT);
    }

    private static boolean isModifiedToday(File file) {
        if (!file.isFile()) {
            return false;
        }
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
        return format.format(new Date(file.lastModified())).equals(format.format(new Date()));
    }

    /**
     * 每日滚动备份(与支付宝侧 FileUtil.backupConfigV2WithRolling 同原理):
     * 每天只备份一次, A→B→C 循环覆盖; 全默认配置不备份, 避免配置被重置后又把好备份覆盖成默认值。
     */
    private void backupWithRolling(String userId) {
        try {
            if (isAllDefaultsValue()) {
                return;
            }
            int max = backupMaxCount();
            for (int i = 0; i < max; i++) {
                if (isModifiedToday(backupFile(userId, i))) {
                    return; // 当天已备份
                }
            }
            File source = userId == null || userId.trim().isEmpty()
                    ? getDefaultFile() : getUserConfigFile(userId.trim());
            if (!source.isFile()) {
                return;
            }
            String json = FileUtil.readFromFile(source);
            if (json == null || json.trim().isEmpty()) {
                return;
            }
            File target = null;
            long oldestTime = Long.MAX_VALUE;
            for (int i = 0; i < max; i++) {
                File backup = backupFile(userId, i);
                if (!backup.exists()) {
                    target = backup;
                    break;
                }
                if (backup.lastModified() < oldestTime) {
                    oldestTime = backup.lastModified();
                    target = backup;
                }
            }
            if (target == null) {
                return;
            }
            if (FileUtil.write2File(json, target)) {
                DdRuntime.log("配置", "备份成功#滚动" + max + "份#账号:" + backupUserKey(userId)
                        + "#备份文件:" + target.getAbsolutePath());
            } else {
                Log.error(TAG, "钉钉配置备份写入失败: " + target.getName());
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    /** 当前内存配置是否全为默认值(基础字段默认 + 群/水量列表为空), 供备份前保护使用。 */
    @JsonIgnore
    public boolean isAllDefaultsValue() {
        for (ModelFields fields : modelFieldsMap.values()) {
            if (fields == null) {
                continue;
            }
            for (ModelField<?> field : fields.values()) {
                if (field != null && !field.isDefault()) {
                    return false;
                }
            }
        }
        return (groups == null || groups.isEmpty())
                && (cooperateWaterList == null || cooperateWaterList.isEmpty())
                && (cooperateWaterTotalLimitList == null || cooperateWaterTotalLimitList.isEmpty())
                && (specialWaterList == null || specialWaterList.isEmpty())
                && (remindWaterGroups == null || remindWaterGroups.isEmpty());
    }

    private static String safeUserId(String userId) {
        if (userId == null || userId.isEmpty()) {
            return "default";
        }
        return userId.replaceAll("[^0-9A-Za-z_-]", "_");
    }

    private static ModelFields createDefaultFields() {
        ModelFields f = new ModelFields();
        f.addField(new BooleanModelField(F_ENABLED, "启用钉钉", false));
        f.addField(new IntegerModelField(F_INTERVAL, "执行间隔(分钟)", 50, 1, 1440));
        f.addField(new ListModelField.ListJoinCommaToStringModelField(F_EXEC_AT_TIMES,
                "定时执行(关闭:-1)", new ArrayList<>(java.util.Collections.singletonList("-1"))));
        f.addField(new BooleanModelField(F_CAPTURE, "抓包 | 记录手动操作调用", false));
        f.addField(new BooleanModelField(F_RUNTIME_LOG, "运行 | 记录执行过程日志", true));
        f.addField(new BooleanModelField(F_AUTH_REBIND, "授权凭证过期续绑", true));
        f.addField(new BooleanModelField(F_BATTERY_PERM, "为钉钉申请后台运行权限", true));

        f.addField(new BooleanModelField(F_WATERING_ENABLED, "公益林 | 开启", false));
        f.addField(new IntegerModelField(F_SPECIAL_MAX_DEPTH, "专列 | 读取置顶链接上限", 5, 1, 20));
        f.addField(new IntegerModelField(F_SPECIAL_MAX_JOIN, "专列 | 单次执行加群上限", 10, 1, 100));

        f.addField(new IntegerModelField(F_PER_USER_LIMIT, "每日给单人可贴能量上限g(0不限)", 200, 0, 1000));
        f.addField(new IntegerModelField(F_DAILY_MSG_LIMIT, "每日可贴消息数(0不限)", 100, 0, 100000));
        f.addField(new IntegerModelField(F_DAILY_USER_LIMIT, "每日可贴人数(0不限)", 50, 0, 10000));
        f.addField(new IntegerModelField(F_MAX_SCAN, "每次扫描消息条数", 800, 1, 10000));
        f.addField(new IntegerModelField(F_HISTORY_PAGES, "扫描 | 服务端历史翻页上限", 8, 0, 10));
        f.addField(new IntegerModelField(F_HISTORY_TIMEOUT, "扫描 | 历史单页超时(毫秒)", 3000, 500, 30000));
        f.addField(new IntegerModelField(F_EMOTION_HISTORY_DAYS, "贴历史消息天数", 0, 0, 30));
        f.addField(new IntegerModelField(F_EMOTION_PER_MINUTE, "贴贴 | 每分钟上限(0不限)", 20, 0, 600));
        f.addField(new IntegerModelField(F_EMOTION_GAP_MS, "贴贴 | 发送最小间隔(毫秒)", 100, 0, 10000));
        f.addField(new IntegerModelField(F_EMOTION_CONFIRM_MS, "贴贴 | 发送确认超时(毫秒,0不确认)", 1200, 0, 8000));
        f.addField(new IntegerModelField(F_RECONCILE_MAX, "贴贴 | 每次查漏请求上限(0关闭)", 20, 0, 20));
        f.addField(new IntegerModelField(F_RECONCILE_GAP, "贴贴 | 查漏请求间隔(毫秒)", 150, 0, 2000));
        f.addField(new IntegerModelField(F_WATER_RANK_REFRESH, "浇水 | 日榜刷新间隔(分钟,0每次)", 30, 0, 1440));
        f.addField(new BooleanModelField(F_ONLY_CONFIGURED_GROUPS, "仅检测配置群", false));
        f.addField(new BooleanModelField(F_WATER_MUTE_GROUP, "群消息免打扰", false));
        f.addField(new BooleanModelField(F_WATER_CONTINUE_OVER200, "超200人继续浇水", false));
        f.addField(new ChoiceModelField(F_REMIND_MODE, "群成员提醒方式", 1, REMIND_LABELS));
        f.addField(new BooleanModelField(F_REMIND_UNSENT_ENABLED, "提醒未发被贴消息", false));
        f.addField(new StringModelField(F_REMIND_UNSENT_RANGE,
                "提醒未发被贴消息时间范围(如13:00-23:00)", "13:00-23:00"));
        f.addField(new StringModelField(F_NO_MESSAGE_TEMPLATE, "提醒未发被贴文案(可用 {name})（无消息）", "@{name} 在吗?该发消息了"));
        f.addField(new StringModelField(F_EMOTION_SHORTFALL_TEMPLATE,
                "设贴不足且无可贴消息文案",
                "@{name} 今天已无可贴消息，我已给你贴{given}/{target}g，记得发新消息哦"));
        f.addField(new IntegerModelField(F_NO_MESSAGE_MAX, "不同提醒最多提醒次数", 1, 0, 100));
        f.addField(new IntegerModelField(F_REMIND_INTERVAL, "提醒方式提醒间隔(分钟)", 30, 0, 1440));

        f.addField(new IntegerModelField(F_GROUP_INTERVAL, "群间隔(秒)", 3, 0, 3600));
        f.addField(new IntegerModelField(F_RETRY, "LWP 重试次数", 1, 0, 5));
        f.addField(new IntegerModelField(F_MESSAGE_KEEP_DAYS, "消息保存天数", 5));
        f.addField(new IntegerModelField(F_LOG_KEEP_DAYS, "日志记录保存天数", 2));
        f.addField(new IntegerModelField(F_LOG_TEXT_SIZE, "日志字体大小(sp)", 14, 10, 28));
        // 以下两项统一读写 sesame/config/config_common.json（不区分登录账号）
        f.addField(new DdCommonBooleanField(F_KEEP_ALIVE_ALIPAY, "保活Alipay", true,
                DdCommonBooleanField.KIND_KEEP_ALIVE_ALIPAY));
        f.addField(new DdCommonIntervalField(F_KEEP_ALIVE_INTERVAL, "保活检测间隔(分钟)",
                DdCommonIntervalField.KIND_KEEP_ALIVE));

        f.addField(new IntegerModelField(F_MESSAGE_INTERVAL, "消息发送间隔(秒)", 5, 0, 3600));

        f.addField(new BooleanModelField(F_REMIND_LIKE_ENABLED, "消息未被贴提醒", false));
        f.addField(new StringModelField(F_REMIND_LIKE_RANGE,
                "提醒发送未被贴时间范围(如13:00-23:00)", "13:00-23:00"));
        f.addField(new StringModelField(F_REMIND_LIKE_TEMPLATE, "消息未被贴提醒文案",
                "@{name} 记得互贴哦"));
        f.addField(new BooleanModelField(F_REMIND_BE_ENABLED, "应贴不足提醒", false));
        f.addField(new StringModelField(F_REMIND_BE_RANGE,
                "应贴不足提醒时间范围(如13:00-23:00)", "13:00-23:00"));
        f.addField(new StringModelField(F_REMIND_BE_TEMPLATE, "应贴不足提醒文案",
                "@{name} 记得给TA贴贴哦"));
        f.addField(new BooleanModelField(F_REMIND_WATER_ENABLED, "浇水 | 未浇够提醒", false));
        f.addField(new StringModelField(F_REMIND_WATER_RANGE,
                "浇水 | 未浇够提醒时间范围(如13:00-23:00)", "13:00-23:00"));
        f.addField(new StringModelField(F_REMIND_WATER_TEMPLATE, "浇水 | 未浇够提醒文案",
                "@{name} 今天还没浇够水哦"));
        return f;
    }

    private static int indexOf(String[] values, String value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(value)) {
                return i;
            }
        }
        return 0;
    }

    private static String valueOf(String[] values, int index, String defValue) {
        if (index < 0 || index >= values.length) {
            return defValue;
        }
        return values[index];
    }
}
