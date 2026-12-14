package io.github.Dragon813.sesame.dingtalk;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.Dragon813.sesame.data.ModelField;
import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.ChoiceModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.ListModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.StringModelField;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.JsonUtil;
import lombok.Data;

/**
 * 钉钉侧独立配置(ConfigV2 风格)。
 *
 * <p>整份配置使用 Jackson 序列化为 {@code config_v2_<账号>.json}, 基础项以
 * {@link ModelFields} 声明, 群/成员与合种水量列表作为附加段落一起持久化。
 * 与支付宝侧 ConfigV2 完全独立, 仅在设置页复用 ModelField 组件。</p>
 */
@Data
public class DdConfigV2 {

    public static final String MODEL_CODE = "DdBasic";

    private static final String DEFAULT_FILE_NAME = "config_v2.json";

    /** 账号配置子目录名 */
    private static final String USER_DIR_NAME = "config";

    @JsonIgnore
    public static final DdConfigV2 INSTANCE = new DdConfigV2();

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
    public static final String F_EMOTION_ANY_DAY = "emotionAnyDay";
    public static final String F_WATER_MUTE_GROUP = "waterMuteGroup";
    public static final String F_WATER_CONTINUE_OVER200 = "waterContinueOver200";
    public static final String F_REMIND_MODE = "noMessageRemindMode";
    public static final String F_REMIND_INTERVAL = "remindIntervalMinutes";
    public static final String F_REMIND_UNSENT_ENABLED = "remindUnsentEnabled";
    public static final String F_REMIND_UNSENT_RANGE = "remindUnsentRange";
    public static final String F_NO_MESSAGE_TEMPLATE = "noMessageTemplate";
    public static final String F_EMOTION_SHORTFALL_TEMPLATE = "emotionShortfallTemplate";
    public static final String F_NO_MESSAGE_MAX = "noMessageMaxPerUserPerDay";
    public static final String F_MIN_INTERVAL = "minIntervalSeconds";
    public static final String F_MAX_INTERVAL = "maxIntervalSeconds";
    public static final String F_RETRY = "retry";
    public static final String F_MESSAGE_KEEP_DAYS = "messageKeepDays";
    public static final String F_LOG_KEEP_DAYS = "logKeepDays";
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

    /** 基础页字段顺序, wateringEnabled 放在合种页 */
    public static final String[] BASIC_FIELD_CODES = {
            F_ENABLED, F_INTERVAL, F_EXEC_AT_TIMES,
            F_PER_USER_LIMIT, F_DAILY_MSG_LIMIT, F_DAILY_USER_LIMIT,
            F_MAX_SCAN, F_EMOTION_ANY_DAY,
            F_WATER_MUTE_GROUP, F_WATER_CONTINUE_OVER200,
            F_MIN_INTERVAL, F_MAX_INTERVAL, F_RETRY,
            F_MESSAGE_KEEP_DAYS, F_LOG_KEEP_DAYS,
            F_KEEP_ALIVE_ALIPAY, F_KEEP_ALIVE_INTERVAL,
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

    /** 配置保存版本号(毫秒), 多目录并存时以最新保存的那份为准。 */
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

    /** 账号配置目录: sesame/config/&lt;userId&gt; */
    public static File getUserConfigDirectory(String userId) {
        return new File(new File(DdConfig.getConfigDirectory(), USER_DIR_NAME),
                safeUserId(userId));
    }

    /** 账号配置文件: sesame/config/&lt;userId&gt;/config_v2.json */
    public static File getUserConfigFile(String userId) {
        return new File(getUserConfigDirectory(userId), DEFAULT_FILE_NAME);
    }

    /**
     * 读取指定用户的独立配置。
     *
     * <p>顺序: 用户配置 -> 默认配置(复制给新账号) -> 内置默认值。</p>
     */
    public static synchronized DdConfigV2 load(String userId) {
        String safeId = userId == null ? "" : userId.trim();
        DdConfigV2 parsed;
        boolean fromDefault = false;
        if (safeId.isEmpty()) {
            parsed = readFile(getDefaultFile());
        } else {
            parsed = readFile(getUserConfigFile(safeId));
            if (parsed == null) {
                parsed = readFile(getDefaultFile());
                fromDefault = parsed != null;
            }
        }
        if (parsed != null) {
            INSTANCE.applyParsed(parsed);
            INSTANCE.init = true;
            if (!safeId.isEmpty() && fromDefault) {
                // 新账号继承默认配置
                INSTANCE.save(safeId);
            }
            return INSTANCE;
        }
        INSTANCE.resetToDefaults();
        INSTANCE.init = true;
        writeDefaultFile();
        if (!safeId.isEmpty()) {
            INSTANCE.save(safeId);
        }
        return INSTANCE;
    }

    /**
     * 钉钉进程读取与当前账号匹配的配置; 返回单例, 后续通过 {@link #toRuntimeConfig()} 使用。
     */
    public static synchronized DdConfigV2 loadActive(long uid, String userId, String corpId) {
        DdConfigV2 newest = null;
        File newestFile = null;
        DdConfigV2 matched = null;
        File matchedFile = null;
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
                DdConfigV2 candidate = readFile(file);
                if (candidate == null) {
                    continue;
                }
                if (newestFile == null || file.lastModified() > newestFile.lastModified()) {
                    newest = candidate;
                    newestFile = file;
                }
                if (candidate.hasAccount() && candidate.matchesAccount(uid, userId, corpId)
                        && newerConfig(candidate, file, matched, matchedFile)) {
                    matched = candidate;
                    matchedFile = file;
                }
            }
        }
        if (matched != null) {
            INSTANCE.applyParsed(matched);
            DdRuntime.log("配置", "加载 " + matchedFile.getAbsolutePath()
                    + " revision=" + matched.revision
                    + " 提醒时间范围=" + matched.string(F_REMIND_UNSENT_RANGE));
        } else if (newest != null) {
            INSTANCE.applyParsed(newest);
        } else {
            DdConfigV2 def = readFile(getDefaultFile());
            if (def != null) {
                INSTANCE.applyParsed(def);
            } else {
                INSTANCE.resetToDefaults();
            }
        }
        INSTANCE.init = true;
        return INSTANCE;
    }

    /**
     * 列出已存在的钉钉账号配置: userId(目录名) -&gt; 配置。
     *
     * <p>扫描 sesame/config/&lt;userId&gt;/config_v2.json, 供设置页展示钉钉账号列表。</p>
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

    public boolean save(String userId) {
        this.revision = System.currentTimeMillis();
        String json = JsonUtil.toFormatJsonString(this);
        if (userId == null || userId.trim().isEmpty()) {
            File file = getDefaultFile();
            File parent = file.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            return FileUtil.write2File(json, file);
        }
        File file = getUserConfigFile(userId.trim());
        File parent = file.getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        return FileUtil.write2File(json, file);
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
            return FileUtil.write2File(json, file);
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
        config.alipayAuthRebindEnabled = bool(F_AUTH_REBIND);
        config.wateringEnabled = bool(F_WATERING_ENABLED);
        config.specialMaxDepth = integer(F_SPECIAL_MAX_DEPTH);
        config.specialMaxJoin = integer(F_SPECIAL_MAX_JOIN);
        config.perUserDailyLimit = integer(F_PER_USER_LIMIT);
        config.dailyEmotionMessageLimit = integer(F_DAILY_MSG_LIMIT);
        config.dailyEmotionUserLimit = integer(F_DAILY_USER_LIMIT);
        config.maxMessagesScan = integer(F_MAX_SCAN);
        config.emotionAnyDay = bool(F_EMOTION_ANY_DAY);
        config.waterMuteGroup = bool(F_WATER_MUTE_GROUP);
        config.waterContinueOver200 = bool(F_WATER_CONTINUE_OVER200);
        config.noMessageRemindMode = valueOf(REMIND_VALUES, integer(F_REMIND_MODE), "each");
        config.remindIntervalMinutes = integer(F_REMIND_INTERVAL);
        config.remindUnsentEnabled = bool(F_REMIND_UNSENT_ENABLED);
        config.remindUnsentRange = string(F_REMIND_UNSENT_RANGE);
        config.noMessageTemplate = string(F_NO_MESSAGE_TEMPLATE);
        config.emotionShortfallTemplate = string(F_EMOTION_SHORTFALL_TEMPLATE);
        config.noMessageMaxPerUserPerDay = integer(F_NO_MESSAGE_MAX);
        config.minIntervalSeconds = integer(F_MIN_INTERVAL);
        config.maxIntervalSeconds = Math.max(config.minIntervalSeconds, integer(F_MAX_INTERVAL));
        config.retry = integer(F_RETRY);
        config.messageKeepDays = integer(F_MESSAGE_KEEP_DAYS);
        config.logKeepDays = integer(F_LOG_KEEP_DAYS);
        config.messageSendIntervalSeconds = integer(F_MESSAGE_INTERVAL);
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

    /** 多目录配置选择: 先比保存版本号, 再比文件修改时间。 */
    private static boolean newerConfig(DdConfigV2 candidate, File candidateFile,
                                       DdConfigV2 current, File currentFile) {
        if (current == null || currentFile == null) {
            return true;
        }
        if (candidate.revision != current.revision) {
            return candidate.revision > current.revision;
        }
        return candidateFile.lastModified() > currentFile.lastModified();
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

        f.addField(new BooleanModelField(F_WATERING_ENABLED, "公益林 | 开启", false));
        f.addField(new IntegerModelField(F_SPECIAL_MAX_DEPTH, "专列 | 读取置顶链接上限", 5, 1, 20));
        f.addField(new IntegerModelField(F_SPECIAL_MAX_JOIN, "专列 | 单次执行加群上限", 10, 1, 100));

        f.addField(new IntegerModelField(F_PER_USER_LIMIT, "每日给单人可贴能量上限g(0不限)", 200, 0, 1000));
        f.addField(new IntegerModelField(F_DAILY_MSG_LIMIT, "每日可贴消息数(0不限)", 100, 0, 100000));
        f.addField(new IntegerModelField(F_DAILY_USER_LIMIT, "每日可贴人数(0不限)", 50, 0, 10000));
        f.addField(new IntegerModelField(F_MAX_SCAN, "每次扫描消息条数", 300, 1, 10000));
        f.addField(new BooleanModelField(F_EMOTION_ANY_DAY, "贴消息不限当天", false));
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

        f.addField(new IntegerModelField(F_MIN_INTERVAL, "群间隔最小(秒)", 5, 0, 3600));
        f.addField(new IntegerModelField(F_MAX_INTERVAL, "群间隔最大(秒)", 15, 0, 3600));
        f.addField(new IntegerModelField(F_RETRY, "LWP 重试次数", 1, 0, 5));
        f.addField(new IntegerModelField(F_MESSAGE_KEEP_DAYS, "消息保存天数", 5));
        f.addField(new IntegerModelField(F_LOG_KEEP_DAYS, "日志记录保存天数", 2));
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
