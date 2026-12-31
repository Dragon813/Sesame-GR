package io.github.Dragon813.sesame.dingtalk.config;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 钉钉“贴贴浇水”运行时配置。
 *
 * <p>持久化由 {@link DdConfigV2} 负责(config_v2_&lt;userId&gt;.json), 本类只承载执行期的配置快照。</p>
 */
public class DdConfig {

    public static final String EMOTION_ID = "energy_lbym_99g";

    public static final String EMOTION_NAME = "老板英明";

    /** 总开关 */
    public boolean enabled = true;

    /** 主界面首次进入前台时申请忽略电池优化白名单 */
    public boolean batteryPerm = true;

    /** 授权凭证过期续绑: 检测到支付宝授权过期/未绑定且已配置钉钉支付宝关联时自动重新授权 */
    public boolean alipayAuthRebindEnabled = true;

    /** 单群单次最多扫描消息条数 */
    public int maxMessagesScan = 800;

    /** 每日给同一人的贴贴能量上限(克), 0=不限制, 默认200(客户端Toast: 今天送给TA的能量已达200g) */
    public int perUserDailyLimit = 200;

    /** 每日可贴消息数(去重后的消息条数), 0=不限制 */
    public int dailyEmotionMessageLimit = 100;

    /** 每日可贴人数(去重后的接收人), 0=不限制; 同时作为接收人好友人数上限的判断值 */
    public int dailyEmotionUserLimit = 50;

    /** 每人每日不同提醒方式提醒间隔(分钟), 提醒次数上限大于1时生效 */
    public int remindIntervalMinutes = 30;

    /** 提醒发未发被贴消息开关 */
    public boolean remindUnsentEnabled = false;

    /** 提醒发未发被贴消息时间范围(HH:mm-HH:mm) */
    public String remindUnsentRange = "13:00-23:00";

    /** 提醒方式: each=逐一提醒, all=统一@一条提醒 */
    public String noMessageRemindMode = "all";

    /** 提醒文案, {name} 替换为昵称 */
    public String noMessageTemplate = "@{name} 在吗？";

    /** 设贴不足且当天无可贴消息时的提醒文案 */
    public String emotionShortfallTemplate = "@{name} 今天已无可贴消息，我已给你贴{given}/{target}g，记得发新消息哦";

    /** 每人每日不同提醒方式最多提醒次数 */
    public int noMessageMaxPerUserPerDay = 1;

    /** 浇水开关 */
    public boolean wateringEnabled = true;

    /** 专列浇水: 置顶链接递归最大深度 */
    public int specialMaxDepth = 5;

    /** 专列浇水: 单次运行最多新加群数量 */
    public int specialMaxJoin = 10;

    /** 失败重试次数 */
    public int retry = 2;

    /** 普通/贴贴消息保留当天及之前的天数 */
    public int messageKeepDays = 5;

    /** 日志保留当天及之前的天数 */
    public int logKeepDays = 2;

    /** 有实际贴贴/浇水的群之间的固定间隔秒数 */
    public int groupIntervalSeconds = 3;

    /** 贴贴每分钟发送上限, 0=不限(参照润森 20 条/分钟) */
    public int emotionPerMinuteLimit = 20;

    /** 贴贴两条之间的最小发送间隔毫秒, 0=不限(参照润森 100ms) */
    public int emotionSendGapMs = 100;

    /** 贴贴发送后回写确认超时毫秒, 0=发送即走不确认(参照润森) */
    public int emotionConfirmTimeoutMs = 1200;

    /** 单群服务端历史消息翻页上限, 0=不翻服务端历史 */
    public int messageHistoryPages = 3;

    /** 服务端历史消息单页等待超时毫秒 */
    public int messageHistoryTimeoutMs = 3000;

    /** 单群单次查漏请求上限, 0=关闭查漏 */
    public int reconcileMaxPerScan = 20;

    /** 查漏连续请求之间的间隔毫秒 */
    public int reconcileRequestGapMs = 150;

    /** 日榜/总榜刷新间隔分钟, 0=每轮都查 */
    public int waterRankRefreshMinutes = 30;

    /** 仅检测配置群(关闭=配置群优先, 其余在线群补在后面) */
    public boolean onlyConfiguredGroups = false;

    /** 贴历史消息天数: 0 只处理当天, N 表示同时检测/统计/贴贴前 N 天的消息 */
    public int emotionHistoryDays = 0;

    /** 群消息免打扰: 浇水成功后对该群开启消息免打扰 */
    public boolean waterMuteGroup = false;

    /** 超200人继续浇水: 开启后跳过 canUserWatering 检查直接浇水 */
    public boolean waterContinueOver200 = false;

    /** 每日群消息每条之间的发送间隔(秒) */
    public int messageSendIntervalSeconds = 5;

    /** 消息未被贴提醒开关、时间范围与文案 */
    public boolean remindLikeEnabled = false;
    public String remindLikeRange = "13:00-23:00";
    public String remindLikeTemplate = "@{name} 记得互贴哦";

    /** 浇水未浇够提醒开关、时间范围与文案 */
    public boolean remindWaterEnabled = false;
    public String remindWaterRange = "13:00-23:00";
    public String remindWaterTemplate = "@{name} 今天还没浇够水哦";

    /** 应贴不足提醒开关、时间范围与文案 */
    public boolean remindBeEnabled = false;
    public String remindBeRange = "13:00-23:00";
    public String remindBeTemplate = "@{name} 记得给TA贴贴哦";

    /** 浇水未浇够提醒: 需要发送提醒的群 cid 集合 */
    public final Set<String> remindWaterGroups = new LinkedHashSet<>();

    /** 保存配置时钉钉当前账号, 用于执行前校验; 0/空表示未记录 */
    public long accountUid;

    public String accountUserId = "";

    public String accountCorpId = "";

    /** 合种日浇水量列表: cid -> 每日克数 */
    public final Map<String, Integer> cooperateWaterList = new LinkedHashMap<>();

    /** 合种总浇水量列表: cid -> 累计上限克数 */
    public final Map<String, Integer> cooperateWaterTotalLimitList = new LinkedHashMap<>();

    /** 专列浇水: cid -> 累计总水量目标克数(单日浇水上限 500g, 跨天累计直到目标) */
    public final Map<String, Integer> specialWaterList = new LinkedHashMap<>();

    public final List<Group> groups = new ArrayList<>();

    /** 应贴用户角色组(所有群共用的全局列表): 角色名 -> (TA应贴别人总数, 别人应贴TA总数) */
    public final List<RoleGroup> roleGroups = new ArrayList<>();

    /** 盲贴默认正则: 匹配“我的第XX条消息” */
    public static final String DEFAULT_BLIND_REGEX = "我的第\\d+条消息";

    public static class Group {
        public String cid = "";
        public String name = "";
        public boolean enabled = true;

        /** 盲贴 | 是否勾选执行 */
        public boolean blindEmotionEnabled = false;

        /** 盲贴 | 匹配今天的消息，默认开启 */
        public boolean blindTodayEnabled = true;

        /** 盲贴 | 匹配昨天的消息，可与今天同时选择 */
        public boolean blindYesterdayEnabled = false;

        /** 盲贴 | 消息时间段(HH:mm-HH:mm) */
        public String blindTimeRange = "0:00-23:00";

        /** 盲贴 | 每条匹配消息贴贴能量(克) */
        public int blindEnergy = 99;

        /** 盲贴 | 消息内容正则 */
        public String blindRegex = DEFAULT_BLIND_REGEX;

        /** 每日群发消息 | 是否勾选执行 */
        public boolean dailyMessageEnabled = false;

        /** 每日群发消息 | 发送时间范围(HH:mm-HH:mm) */
        public String dailyMessageTimeRange = "01:00-12:00";

        /** 每日群发消息 | 消息内容, 一行一条(最多10行) */
        public String dailyMessages = "";

        public List<Target> targets = new ArrayList<>();

        /** 应贴用户角色组(历史字段, 新配置统一存到全局 roleGroups, 这里仅用于读取旧配置) */
        public List<RoleGroup> roleGroups = new ArrayList<>();

        /** 成员所属应贴角色组: uid -> 角色名, 仅作分组标记, 不参与执行 */
        public Map<Long, String> memberRoles = new LinkedHashMap<>();

        /** 应贴提醒 | 是否启用本群的应贴提醒(由提醒方式等效控制: 选“不提醒”即关闭); 默认关闭 */
        public boolean beRemindEnabled = false;

        /** 应贴提醒 | 旧版单选框是否显式设置过, 现界面已改用提醒方式控制, 仅保留以兼容旧配置 */
        public boolean beRemindEnabledSet = false;

        /** 应贴提醒 | 提醒时间范围(HH:mm-HH:mm), 默认 18:00-23:00 */
        public String beRemindRange = "18:00-23:00";

        /** 应贴提醒 | 提醒方式: none=不提醒, simple=简单提醒, detail=明细提醒 */
        public String beRemindMode = "none";
    }

    /** 应贴用户角色组 */
    public static class RoleGroup {
        public String name = "";

        /** 该角色组 TA应贴别人总数(克) */
        public int energy;

        /** 该角色组 别人应贴TA总数(克) */
        public int beEmotionEnergy;

        public RoleGroup() {
        }

        public RoleGroup(String name, int energy, int beEmotionEnergy) {
            this.name = name;
            this.energy = energy;
            this.beEmotionEnergy = beEmotionEnergy;
        }
    }

    public static class Target {
        public long uid;
        public String name = "";

        /** 每日贴贴能量总数(克), 执行时按 99/66/10/5/3/1 档位累计贴到达标 */
        public int energy;

        /** 每日应被别人贴的目标能量(克), 0 表示未设置; 仅用于“被贴”选项卡的目标展示与提醒 */
        public int beEmotionEnergy;

        /** 应贴分析: TA应贴别人总数(克), 仅用于对比实际贴出, 不参与贴贴执行 */
        public int expectGive;

        /** 应贴分析: 别人应贴TA总数(克), 仅用于对比实际被贴, 不参与贴贴执行 */
        public int expectReceive;

        /** 每日计划浇水克数, 0 表示未设置; 仅用于“缺水”展示, 不参与实际浇水执行 */
        public int plannedWater;

        public Target() {
        }

        public Target(long uid, String name) {
            this.uid = uid;
            this.name = name;
        }

        /** DdConfigV2 使用 Jackson 读取, 旧配置的 count 也归入每日能量 */
        @com.fasterxml.jackson.annotation.JsonSetter("count")
        public void setLegacyCount(int count) {
            if (energy <= 0 && count > 0) {
                energy = count;
            }
        }
    }

    public static String safeUserId(String userId) {
        return userId == null || userId.isEmpty() ? "default" : userId;
    }

    /** 配置是否记录了钉钉账号信息 */
    public boolean hasAccount() {
        return accountUid > 0L || (accountUserId != null && !accountUserId.isEmpty());
    }

    /**
     * 当前钉钉账号是否与配置账号一致。
     * 未记录账号或当前账号未知时返回 true(不阻断), 避免旧配置直接失效。
     */
    public boolean matchesAccount(long uid, String userId, String corpId) {
        if (!hasAccount()) {
            return true;
        }
        if (uid <= 0L && (userId == null || userId.isEmpty())) {
            return true;
        }
        if (accountUid > 0L) {
            return uid <= 0L || accountUid == uid;
        }
        if (accountUserId != null && !accountUserId.isEmpty()
                && userId != null && !userId.isEmpty()) {
            if (!accountUserId.equals(userId)) {
                return false;
            }
            return accountCorpId == null || accountCorpId.isEmpty()
                    || corpId == null || corpId.isEmpty()
                    || accountCorpId.equals(corpId);
        }
        return true;
    }

    /** 钉钉进程可写的媒体目录: Android/media/com.alibaba.android.rimet/sesame */
    public static File getBaseDirectory() {
        File dir = new File(android.os.Environment.getExternalStorageDirectory(),
                "Android/media/com.alibaba.android.rimet/sesame");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    /**
     * 配置目录: 直接使用钉钉媒体目录下的 sesame。
     */
    public static List<File> getSharedDirectories() {
        List<File> dirs = new ArrayList<>();
        dirs.add(getBaseDirectory());
        return dirs;
    }

    public static File getConfigDirectory() {
        return getBaseDirectory();
    }

    public static File getLogDirectory() {
        File dir = new File(getBaseDirectory(), "log");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    /**
     * 配置页使用的文本格式, 一行一个群:
     * cid|群名|uid:昵称,uid:昵称
     */
    public String groupsToText() {
        StringBuilder builder = new StringBuilder();
        for (Group group : groups) {
            if (group == null || group.cid == null || group.cid.isEmpty()) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append('\n');
            }
            builder.append(group.cid).append('|').append(group.name == null ? "" : group.name).append('|');
            for (int i = 0; i < group.targets.size(); i++) {
                Target target = group.targets.get(i);
                if (i > 0) {
                    builder.append(',');
                }
                builder.append(target.uid).append(':').append(target.name == null ? "" : target.name);
            }
        }
        return builder.toString();
    }

    /**
     * 解析配置页文本。格式错误的行会被忽略并记录在返回的警告列表里。
     */
    public void applyGroupsText(String text, List<String> warnings) {
        groups.clear();
        if (text == null) {
            return;
        }
        String[] lines = text.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = rawLine == null ? "" : rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("\\|", 3);
            if (parts.length < 3) {
                if (warnings != null) {
                    warnings.add("格式错误(需 cid|群名|uid:昵称): " + line);
                }
                continue;
            }
            Group group = new Group();
            group.cid = parts[0].trim();
            group.name = parts[1].trim();
            if (group.cid.isEmpty()) {
                if (warnings != null) {
                    warnings.add("cid 为空: " + line);
                }
                continue;
            }
            String targetPart = parts[2].trim();
            if (!targetPart.isEmpty()) {
                String[] targets = targetPart.split(",");
                for (String targetText : targets) {
                    String item = targetText == null ? "" : targetText.trim();
                    if (item.isEmpty()) {
                        continue;
                    }
                    String uidText;
                    String nameText = "";
                    int colon = item.indexOf(':');
                    if (colon >= 0) {
                        uidText = item.substring(0, colon).trim();
                        nameText = item.substring(colon + 1).trim();
                    } else {
                        uidText = item;
                    }
                    long uid;
                    try {
                        uid = Long.parseLong(uidText);
                    } catch (Throwable t) {
                        if (warnings != null) {
                            warnings.add("uid 非数字: " + item);
                        }
                        continue;
                    }
                    if (uid < 0L || (uid == 0L && nameText.isEmpty())) {
                        if (warnings != null) {
                            warnings.add("uid 无效(填 0 时必须带昵称): " + item);
                        }
                        continue;
                    }
                    group.targets.add(new Target(uid, nameText));
                }
            }
            groups.add(group);
        }
    }
}
