package io.github.Dragon813.sesame.dingtalk.task;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.Dragon813.sesame.BuildConfig;
import io.github.Dragon813.sesame.dingtalk.account.DdAccount;
import io.github.Dragon813.sesame.dingtalk.account.DdAccountSwitchController;
import io.github.Dragon813.sesame.dingtalk.cache.DdGroupCache;
import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.dingtalk.emotion.DdEmotionJournal;
import io.github.Dragon813.sesame.dingtalk.emotion.DdEmotionObserver;
import io.github.Dragon813.sesame.dingtalk.emotion.DdEmotionTiers;
import io.github.Dragon813.sesame.dingtalk.emotion.DdEnergyLogSync;
import io.github.Dragon813.sesame.dingtalk.emotion.DdEnergySummary;
import io.github.Dragon813.sesame.dingtalk.entry.DdHostEntry;
import io.github.Dragon813.sesame.dingtalk.host.DdHostAdapter;
import io.github.Dragon813.sesame.dingtalk.log.DdRecord;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.dingtalk.water.DdStatistics;
import io.github.Dragon813.sesame.dingtalk.water.DdWater;
import io.github.Dragon813.sesame.dingtalk.water.DdWaterFeedStore;
import io.github.Dragon813.sesame.util.Log;

/**
 * 贴贴 / 浇水执行器。
 *
 * <p>单线程串行执行: 群与群之间按配置随机间隔, 单群失败不影响其他群;
 * 所有动作都会写入“贴浇记录”。</p>
 */
public class DdTaskRunner {

    private final DdHostAdapter adapter;

    private final DdLwpClient lwpClient;

    private ExecutorService executor;
    /** 立即提醒单独线程: 不能排在正常轮次后面, 否则要点几分钟后才发出去 */
    private ExecutorService remindExecutor;

    /** 贴贴发送限流: 20 条/分钟 */
    private static final int EMOTION_PER_MINUTE_LIMIT = 20;

    private static final long EMOTION_WINDOW_MILLIS = 60000L;

    /** 钉钉公益树单个合种单次浇水上限 */
    private static final int MAX_WATERING_PER_CALL = 500;

    /** 专列浇水: 每个群扫描的置顶消息条数 */
    private static final int SPECIAL_PINNED_SCAN = 10;

    /** 专列浇水: 从置顶消息中提取群链接 */
    private static final Pattern SPECIAL_LINK_PATTERN =
            Pattern.compile("(?i)(https?://|dingtalk://)[^\\s\"'<>]+");

    /** 本次运行专列浇水新加入的群数量 */
    private int specialJoinedInRun;

    /** 本次运行成功浇水次数, 用于判断群内是否发生了实际动作 */
    private int waterSentInRun;

    /** 上一条贴贴的发送时间, 用于控制贴贴最小发送间隔 */
    private long lastEmotionSentAt;

    private final java.util.ArrayDeque<Long> emotionSendTimes = new java.util.ArrayDeque<>();

    private int emotionSentInRun;

    /** 本次运行是否已提示过“每日可贴消息数上限”，避免每个群重复输出 */
    private boolean emotionDailyLimitLogged;
    /** 本轮已记录过"接收人好友人数上限"的成员, 避免同一个人多条消息重复写记录 */
    private final Set<Long> receiverLimitNoted = new HashSet<>();

    /** 上一条文本/@消息的发送时间, 用于统一发送间隔控制 */
    private long lastMessageSendAt;

    /** 本次运行的当前账号 uid, 用于发送后校验 */
    private long selfUidForRun;

    /** givenTotals 快照对应的日期(yyyy-MM-dd), 跨零点后需要重新加载今日已给能量 */
    private String givenTotalsDate = "";

    private volatile boolean running;

    /** 本次运行已检查过昵称缓存的群, 避免同一轮重复刷新 */
    private final Set<String> memberCacheChecked = new HashSet<>();

    /** 本次运行各群(合种)今日总浇水能量, 仅本次实际查询到日榜的群才有记录。 */
    private final Map<String, Long> todayWaterEnergyByGroup = new LinkedHashMap<>();

    /** 当天已确认可浇水的群(cid -> 确认时间), 避免同一群反复查询 canUserWatering */
    private static final Map<String, Long> canWaterOkAt =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 当天是否已确认过该群可浇水。 */
    private boolean canWaterConfirmedToday(String cid) {
        Long at = canWaterOkAt.get(cid);
        if (at == null) {
            return false;
        }
        if (!isToday(at)) {
            canWaterOkAt.remove(cid);
            return false;
        }
        return true;
    }

    public DdTaskRunner(DdHostAdapter adapter, DdLwpClient lwpClient) {
        this.adapter = adapter;
        this.lwpClient = lwpClient;
    }

    public boolean isRunning() {
        return running;
    }

    /**
     * 等待贴贴发送配额: 先满足最小发送间隔, 再保证任意 60 秒内不超过配置上限。
     * 参数参照润森: 20 条/分钟 + 100ms 最小间隔。
     */
    private void awaitEmotionSlot(DdConfig config) {
        long minGap = config == null ? 100L : Math.max(0, config.emotionSendGapMs);
        long now = System.currentTimeMillis();
        if (minGap > 0L && lastEmotionSentAt > 0L) {
            long gapWait = lastEmotionSentAt + minGap - now;
            if (gapWait > 0L) {
                sleep(gapWait);
            }
        }
        int limit = config == null ? EMOTION_PER_MINUTE_LIMIT : config.emotionPerMinuteLimit;
        now = System.currentTimeMillis();
        if (limit <= 0) {
            lastEmotionSentAt = now;
            return;
        }
        while (!emotionSendTimes.isEmpty()
                && now - emotionSendTimes.peekFirst() >= EMOTION_WINDOW_MILLIS) {
            emotionSendTimes.pollFirst();
        }
        if (emotionSendTimes.size() >= limit) {
            long wait = EMOTION_WINDOW_MILLIS - (now - emotionSendTimes.peekFirst());
            if (wait > 0L) {
                DdRuntime.log("贴贴限流", "达到 " + limit + " 条/分钟, 等待 " + wait + "ms");
                sleep(wait);
            }
            now = System.currentTimeMillis();
            while (!emotionSendTimes.isEmpty()
                    && now - emotionSendTimes.peekFirst() >= EMOTION_WINDOW_MILLIS) {
                emotionSendTimes.pollFirst();
            }
        }
        now = System.currentTimeMillis();
        emotionSendTimes.addLast(now);
        lastEmotionSentAt = now;
    }

    public void runAsync(DdConfig config) {
        if (executor == null || executor.isShutdown()) {
            executor = Executors.newSingleThreadExecutor();
        }
        executor.execute(() -> {
            try {
                run(config);
            } catch (Throwable t) {
                Log.printStackTrace(t);
                DdRuntime.log("异常", String.valueOf(t.getMessage()));
            }
        });
    }

    public void run(DdConfig config) {
        if (config == null) {
            return;
        }
        if (adapter.getProfile() == null || !adapter.getProfile().supported) {
            DdRuntime.log("跳过", "钉钉版本低于支持下限 7.6.20");
            return;
        }
        if (!config.enabled) {
            DdRuntime.log("跳过", "总开关未启用");
            return;
        }
        running = true;
        selfUidForRun = adapter.getSelfUid();
        DdAccountSwitchController.onTaskRunStarted(selfUidForRun > 0L ? String.valueOf(selfUidForRun) : "");
        try {
            runInternal(config);
        } finally {
            running = false;
            DdAccountSwitchController.onTaskRunFinished(selfUidForRun > 0L ? String.valueOf(selfUidForRun) : "");
        }
    }

    private void runInternal(DdConfig config) {
        DdEmotionJournal.cleanExpired(config.messageKeepDays, config.logKeepDays);
        // 复用 emotion_messages 的消息保存天数：N=3 表示保留当月及此前 3 个自然月。
        DdWaterFeedStore.cleanExpired(config.messageKeepDays);
        DdEmotionJournal.resetEmotionBlocked();
        DdStatistics.load();
        emotionSendTimes.clear();
        todayWaterEnergyByGroup.clear();
        emotionSentInRun = 0;
        waterSentInRun = 0;
        specialJoinedInRun = 0;
        emotionDailyLimitLogged = false;
        receiverLimitNoted.clear();
        lastMessageSendAt = 0L;
        lastEmotionSentAt = 0L;
        selfUidForRun = adapter.getSelfUid();
        long runStart = System.currentTimeMillis();
        long selfUid = adapter.getSelfUid();
        String version = adapter.getProfile().versionName;
        String selfUidText = String.valueOf(selfUid);
        // 与支付宝侧一致的启动信息, 随后输出钉钉账号与支付宝账号的绑定关系
        DdRecord.record("", "应用版本：" + version);
        DdRecord.record("", "模块版本：" + BuildConfig.VERSION_NAME + "（交流更新QQ群：694474777）");
        DdRecord.record("", "开始执行");
        DdRecord.record("", DdEnergySummary.bindingText(selfUidText));
        // 执行开始就先同步支付宝侧钉钉相关能量记录, 再输出当天森林能量汇总
        try {
            int energySynced = DdEnergyLogSync.sync(config.logKeepDays);
            if (energySynced > 0) {
                DdRuntime.log("能量", "同步支付宝钉钉相关能量记录 新增=" + energySynced + "条");
            }
        } catch (Throwable t) {
            DdRuntime.logThrowable("能量同步异常", t);
        }
        DdEnergySummary.logToday(selfUidText);
        adapter.setHistoryPageTimeoutMs(config.messageHistoryTimeoutMs);
        DdRuntime.log("运行", "开始执行 版本=" + version + " 账号uid=" + selfUid
                + " 浇水=" + config.wateringEnabled
                + " 配置群=" + config.groups.size());
        DdRuntime.log("配置", "贴贴: 扫描=" + config.maxMessagesScan + "条"
                + " 历史页=" + config.messageHistoryPages
                + " 历史超时=" + config.messageHistoryTimeoutMs + "ms"
                + " 贴消息=" + emotionRangeText(config)
                + " 每日单人能量上限=" + config.perUserDailyLimit + "g"
                + " 每日消息上限=" + config.dailyEmotionMessageLimit
                + " 每日人数上限=" + config.dailyEmotionUserLimit);
        DdRuntime.log("配置", "贴贴节奏: 每分钟上限=" + config.emotionPerMinuteLimit
                + " 最小间隔=" + config.emotionSendGapMs + "ms"
                + " 确认超时=" + config.emotionConfirmTimeoutMs + "ms"
                + " 查漏上限=" + config.reconcileMaxPerScan
                + " 查漏间隔=" + config.reconcileRequestGapMs + "ms");
        DdRuntime.log("配置", "浇水: 重试=" + config.retry
                + " 群间隔=" + config.groupIntervalSeconds + "s"
                + " 日榜刷新=" + (config.waterRankRefreshMinutes <= 0
                        ? "每次" : config.waterRankRefreshMinutes + "分钟")
                + " 仅配置群=" + config.onlyConfiguredGroups
                + " 日浇水群=" + config.cooperateWaterList.size()
                + " 总水量群=" + config.cooperateWaterTotalLimitList.size()
                + " 专列群=" + config.specialWaterList.size()
                + " 专列深度=" + config.specialMaxDepth
                + " 专列加群=" + config.specialMaxJoin);
        DdRuntime.log("配置", "提醒: 方式=" + config.noMessageRemindMode
                + " 上限=" + config.noMessageMaxPerUserPerDay
                + " 间隔=" + config.remindIntervalMinutes + "分钟"
                + " 发送间隔=" + config.messageSendIntervalSeconds + "秒");
        JSONObject account = DdAccount.load();
        DdRuntime.log("账号", "uid=" + selfUid
                + " nick=" + account.optString("nick", "")
                + " userId=" + account.optString("userId", "")
                + " corpId=" + account.optString("corpId", ""));
        for (DdConfig.Group group : config.groups) {
            StringBuilder targets = new StringBuilder();
            for (DdConfig.Target target : group.targets) {
                if (targets.length() > 0) {
                    targets.append(", ");
                }
                targets.append(target.uid).append(':')
                        .append(target.name == null ? "" : target.name)
                        .append("×").append(target.energy).append("g");
            }
            DdRuntime.log("群列表", "name=" + group.name + " cid=" + group.cid
                    + " enabled=" + group.enabled
                    + " 盲贴=" + (group.blindEmotionEnabled
                            ? group.blindTimeRange + "," + group.blindEnergy + "g,"
                                    + group.blindRegex : "关")
                    + " 每日消息=" + (group.dailyMessageEnabled
                            ? group.dailyMessageTimeRange + "," + groupDailyMessageLines(group).size()
                                    + "条" : "关")
                    + " targets=[" + targets + "]");
        }
        for (Map.Entry<String, Integer> entry : config.cooperateWaterList.entrySet()) {
            DdRuntime.log("配置", "日浇水 cid=" + entry.getKey() + " 目标=" + entry.getValue() + "g");
        }
        for (Map.Entry<String, Integer> entry : config.cooperateWaterTotalLimitList.entrySet()) {
            DdRuntime.log("配置", "总水量 cid=" + entry.getKey() + " 上限=" + entry.getValue() + "g");
        }
        for (Map.Entry<String, Integer> entry : config.specialWaterList.entrySet()) {
            DdRuntime.log("配置", "专列 cid=" + entry.getKey() + " 累计目标=" + entry.getValue() + "g");
        }
        int executedGroups = 0;
        Map<String, String> liveGroups = DdGroupCache.loadGroups();
        DdRuntime.log("群列表", "最新群列表缓存=" + liveGroups.size() + " 个");
        // status 当天首次使用时, 按回溯天数从 emotion_messages 补齐贴贴底账, 后续限额与去重直接查 status
        DdEmotionJournal.backfillStatusIfNeeded(selfUid);
        // 当天各群已给能量按接收人汇总(跨群共享 200g 上限), 贴贴过程中持续累加
        Map<Long, Integer> givenTotals = DdEmotionJournal.loadGivenTotals(selfUid);
        givenTotalsDate = todayDateKey();
        // 阶段1: 配置群先浇水再贴贴; 扫描到的消息先留着, 等贴贴全部结束后统一查漏
        List<DdConfig.Group> configuredGroups = buildConfiguredGroups(config, liveGroups);
        DdRuntime.log("群列表", "本轮配置群=" + configuredGroups.size()
                + (config.onlyConfiguredGroups ? "(仅检测配置群)" : "(完成后补检测在线群)"));
        // 专列浇水优先: 先按专列列表浇水并按置顶链接递归加群, 主循环跳过已处理的群
        Set<String> specialVisited = new HashSet<>();
        runSpecialWateringChain(config, specialVisited);
        DdRuntime.log("执行", "阶段1/4 配置群浇水+贴贴 群=" + configuredGroups.size());
        // cid -> 本群本轮扫描到的消息, 供阶段2统一查漏
        Map<String, List<?>> reconcileMessages = new LinkedHashMap<>();
        List<DdConfig.Group> reconcileGroups = new ArrayList<>();
        for (int i = 0; i < configuredGroups.size(); i++) {
            DdConfig.Group group = configuredGroups.get(i);
            if (group == null || group.cid == null || group.cid.isEmpty()) {
                continue;
            }
            if (!liveGroups.isEmpty() && !liveGroups.containsKey(group.cid)) {
                DdRuntime.log("跳过", "群已不在最新群列表中(可能已解散/退出): "
                        + group.name + "(" + group.cid + ")");
                continue;
            }
            if (!group.enabled && !group.blindEmotionEnabled && !group.dailyMessageEnabled) {
                DdRuntime.log("跳过", "群未启用: " + group.name + "(" + group.cid + ")");
                continue;
            }
            DdRuntime.log("执行", "开始群[" + (executedGroups + 1) + "] "
                    + group.name + "(" + group.cid + ") 贴贴目标=" + group.targets.size());
            long groupStart = System.currentTimeMillis();
            int emotionBefore = emotionSentInRun;
            int waterBefore = waterSentInRun;
            boolean stopWatering = false;
            try {
                // 先进群看浇水榜单, 按浇水提醒逻辑汇总后, 配置允许时再浇水/补浇
                JSONObject detail = (group.enabled && !specialVisited.contains(group.cid))
                        ? detectWaterRank(config, group) : null;
                if (detail != null && config.wateringEnabled) {
                    stopWatering = runWatering(config, group, detail);
                }
                // 扫描当天贴贴消息, 新贴逐条记录; 有设贴目标的群再按逻辑发送
                List<?> messages = scanEmotionMessages(config, group);
                if (messages != null && !messages.isEmpty()) {
                    // 消息留到阶段2统一查漏, 避免打断浇水/贴贴的连续执行
                    reconcileMessages.put(group.cid, messages);
                    reconcileGroups.add(group);
                }
                if (group.enabled && hasEmotionTargets(group)) {
                    runEmotion(config, group, selfUid, givenTotals, messages);
                }
                if (group.blindEmotionEnabled) {
                    List<?> blindMessages = messages;
                    // 盲贴日期独立选择；贴历史消息天数为0时，选“昨”需额外保留未过滤的消息集合。
                    if (config.emotionHistoryDays <= 0 && group.blindYesterdayEnabled) {
                        try {
                            blindMessages = adapter.loadMessages(group.cid,
                                    Math.max(1, config.maxMessagesScan), config.messageHistoryPages);
                            ensureMemberCache(group, blindMessages);
                        } catch (Throwable t) {
                            blindMessages = null;
                            DdRuntime.log("盲贴", group.name + " 未过滤消息读取失败: " + t);
                        }
                    }
                    runBlindEmotion(config, group, selfUid, givenTotals, blindMessages);
                }
                sendDailyMessages(config, group, selfUid, messages);
            } catch (Throwable t) {
                Log.printStackTrace(t);
                DdRuntime.log("群异常", group.cid + " " + t);
                DdRuntime.logThrowable("群异常", t);
            }
            executedGroups++;
            boolean actioned = emotionSentInRun > emotionBefore || waterSentInRun > waterBefore;
            DdRuntime.log("执行", "完成群 " + group.name + " 用时="
                    + (System.currentTimeMillis() - groupStart) + "ms 本次贴贴="
                    + (emotionSentInRun - emotionBefore)
                    + " 浇水=" + (waterSentInRun - waterBefore)
                    + (actioned ? "" : " 仅检测"));
            if (stopWatering) {
                DdRuntime.log("浇水", "检测到公益树掉绑, 已停止后续群浇水");
                break;
            }
            // 参照润森: 只有真正发生了贴贴/浇水的群之间才需要间隔, 纯检测群不等待
            if (actioned && i < configuredGroups.size() - 1) {
                sleepGroupInterval(config.groupIntervalSeconds);
            }
        }
        // 阶段2: 配置群的浇水/贴贴全部结束后, 再统一执行查漏
        runPendingReconcile(config, reconcileGroups, reconcileMessages);
        // 阶段3: 互贴/浇水/应贴提醒
        runReminders(config, liveGroups, selfUid);
        runBeGroupReminders(config, liveGroups, selfUid);
        // 阶段4: 最后检测未配置的在线群(只做日榜与消息记录, 不参与贴贴/浇水)
        if (!config.onlyConfiguredGroups) {
            List<DdConfig.Group> unconfiguredGroups = buildUnconfiguredGroups(config, liveGroups);
            DdRuntime.log("执行", "阶段4/4 未配置群检测 群=" + unconfiguredGroups.size());
            for (DdConfig.Group group : unconfiguredGroups) {
                if (group == null || group.cid == null || group.cid.isEmpty()) {
                    continue;
                }
                if (!liveGroups.isEmpty() && !liveGroups.containsKey(group.cid)) {
                    continue;
                }
                long groupStart = System.currentTimeMillis();
                try {
                    detectWaterRank(config, group);
                    scanEmotionMessages(config, group);
                } catch (Throwable t) {
                    DdRuntime.log("群异常", group.cid + " " + t);
                    DdRuntime.logThrowable("群异常", t);
                }
                DdRuntime.log("执行", "完成检测 " + group.name + " 用时="
                        + (System.currentTimeMillis() - groupStart) + "ms");
            }
        }
        DdRuntime.log("结束", "执行完成 群=" + executedGroups + " 贴贴=" + emotionSentInRun
                + " 总用时=" + (System.currentTimeMillis() - runStart) + "ms");
    }

    /** 配置群列表(去重并补全群名), 阶段1按此顺序先浇水再贴贴。 */
    private List<DdConfig.Group> buildConfiguredGroups(DdConfig config,
                                                       Map<String, String> liveGroups) {
        List<DdConfig.Group> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (DdConfig.Group group : config.groups) {
            if (group == null || group.cid == null || group.cid.isEmpty()) {
                continue;
            }
            if (seen.add(group.cid)) {
                result.add(group);
            }
        }
        for (DdConfig.Group group : result) {
            fillGroupName(group, liveGroups);
        }
        return result;
    }

    /** 未配置的在线群列表, 阶段4最后只做检测与记录。 */
    private List<DdConfig.Group> buildUnconfiguredGroups(DdConfig config,
                                                         Map<String, String> liveGroups) {
        Set<String> configured = new HashSet<>();
        for (DdConfig.Group group : config.groups) {
            if (group != null && group.cid != null && !group.cid.isEmpty()) {
                configured.add(group.cid);
            }
        }
        List<DdConfig.Group> result = new ArrayList<>();
        for (Map.Entry<String, String> entry : liveGroups.entrySet()) {
            String cid = entry.getKey();
            if (cid == null || cid.isEmpty() || configured.contains(cid)) {
                continue;
            }
            DdConfig.Group group = new DdConfig.Group();
            group.cid = cid;
            group.name = entry.getValue();
            group.enabled = true;
            fillGroupName(group, liveGroups);
            result.add(group);
        }
        return result;
    }

    /** 阶段2: 统一对阶段1扫描到的配置群执行查漏修正。 */
    private void runPendingReconcile(DdConfig config, List<DdConfig.Group> groups,
                                     Map<String, List<?>> messagesMap) {
        if (groups == null || groups.isEmpty() || config.reconcileMaxPerScan <= 0) {
            if (groups != null && !groups.isEmpty()) {
                DdRuntime.log("执行", "阶段2/4 查漏已关闭(上限=0), 跳过");
            }
            return;
        }
        DdRuntime.log("执行", "阶段2/4 开始查漏 群=" + groups.size()
                + " 每群上限=" + config.reconcileMaxPerScan
                + " 间隔=" + config.reconcileRequestGapMs + "ms");
        long start = System.currentTimeMillis();
        for (DdConfig.Group group : groups) {
            List<?> messages = messagesMap == null ? null : messagesMap.get(group.cid);
            if (messages == null || messages.isEmpty()) {
                continue;
            }
            try {
                DdEmotionJournal.reconcileEmotionDetails(group.cid, messages, adapter, lwpClient,
                        config.reconcileMaxPerScan, config.reconcileRequestGapMs);
            } catch (Throwable t) {
                DdRuntime.log("查漏异常", group.cid + " " + t);
                DdRuntime.logThrowable("查漏异常", t);
            }
        }
        DdRuntime.log("执行", "阶段2/4 查漏完成 用时="
                + (System.currentTimeMillis() - start) + "ms");
    }

    private static void fillGroupName(DdConfig.Group group, Map<String, String> liveGroups) {
        if ((group.name == null || group.name.isEmpty()) && liveGroups.containsKey(group.cid)) {
            group.name = liveGroups.get(group.cid);
        }
        if (group.name == null) {
            group.name = "";
        }
    }

    /** 扫描单群当天贴贴消息: 写入观察记录, 返回过滤后的消息供贴贴执行复用。 */
    private List<?> scanEmotionMessages(DdConfig config, DdConfig.Group group) {
        int limit = Math.max(1, config.maxMessagesScan);
        try {
            List<?> messages = adapter.loadMessages(group.cid, limit, config.messageHistoryPages);
            messages = filterEmotionMessages(messages, config);
            ensureMemberCache(group, messages);
            DdEmotionObserver.noteMessages(group.cid, messages);
            DdEmotionJournal.noteMessages(group.cid, messages, adapter);
            // 查漏统一放到阶段2执行(见 runPendingReconcile), 这里只做扫描记录
            int emotionTotal = DdEmotionJournal.todayTotalEnergy(group.cid);
            int participants = DdEmotionJournal.todayParticipants(group.cid);
            Long waterTotal = todayWaterEnergyByGroup.get(group.cid);
            if (waterTotal != null && waterTotal > 0L) {
                DdRecord.record("浇水日榜", "群[" + group.name + "]今日总浇水能量" + waterTotal + "g",
                        rtGroup(group) + " 今日总浇水能量=" + waterTotal + "g");
            }
            if (emotionTotal > 0) {
                DdRecord.record("贴贴汇总", "群[" + group.name + "]今日总贴贴能量" + emotionTotal
                                + "g 参与" + participants + "人",
                        rtGroup(group) + " 今日总贴贴能量=" + emotionTotal + "g 参与=" + participants + "人");
            }
            return messages;
        } catch (Throwable t) {
            DdRuntime.log("贴贴记录", group.name + "(" + group.cid + ") 扫描失败: " + t);
            return null;
        }
    }

    /**
     * 发芽/公益树榜单检测: 读取合种详情与当天日榜, 输出浇水汇总。
     * 无论是否配置浇水都执行, 返回合种详情供实际浇水复用(查询失败返回 null)。
     */
    private JSONObject detectWaterRank(DdConfig config, DdConfig.Group group) {
        try {
            JSONObject detail = lwpClient.getCooperateDetail(group.cid);
            long cooperateId = lwpClient.getCooperateId(detail);
            if (cooperateId <= 0L) {
                DdRuntime.log("浇水榜单", group.name + "(" + group.cid + ") 未查询到合种, 跳过榜单");
                return null;
            }
            String status = lwpClient.getCooperateStatus(detail);
            if (!status.isEmpty() && !"NORMAL".equalsIgnoreCase(status)) {
                DdRuntime.log("浇水榜单", group.name + " 合种状态异常(" + status + "), 跳过");
                return null;
            }
            String bizType = lwpClient.getCooperateBizType(detail);
            long remainEnergy = lwpClient.getRemainEnergy(detail);
            // 日榜/总榜按配置间隔刷新, 未到间隔时直接用上次缓存, 避免每轮都翻全部榜单页
            long refreshMs = Math.max(0, config.waterRankRefreshMinutes) * 60000L;
            JSONArray daily = null;
            if (refreshMs > 0L) {
                JSONObject cached = DdGroupCache.loadWaterRank(group.cid);
                long cachedAt = cached == null ? 0L : cached.optLong("time", 0L);
                if (cachedAt > 0L && System.currentTimeMillis() - cachedAt < refreshMs) {
                    daily = cached.optJSONArray("list");
                    if (daily == null) {
                        daily = new JSONArray();
                    }
                    DdRuntime.log("浇水榜单", group.name + " 使用缓存日榜 上次查询="
                            + ((System.currentTimeMillis() - cachedAt) / 1000L) + "秒前"
                            + " 刷新间隔=" + config.waterRankRefreshMinutes + "分钟");
                }
            }
            if (daily == null) {
                daily = DdEmotionJournal.archiveWaterRanks(
                        group.cid, cooperateId, bizType, lwpClient, remainEnergy);
            }
            // 记录该合种今日总浇水能量(日榜各成员当日浇水量之和)，供贴贴汇总前输出
            long waterTotal = 0L;
            for (int value : waterRankMap(daily).values()) {
                waterTotal += value;
            }
            todayWaterEnergyByGroup.put(group.cid, waterTotal);
            logWaterSummary(group, detail, daily);
            if (remainEnergy >= 0L) {
                DdRuntime.log("浇水", group.name + " 水池剩余总能量=" + remainEnergy + "g");
            }
            // 与每次日榜/总榜和日志检测一起执行；日榜命中缓存时也同步明细。
            DdHostEntry.syncWaterFeed(group.cid, cooperateId, bizType, lwpClient, 0L);
            return detail;
        } catch (Throwable t) {
            DdRuntime.log("浇水榜单", group.name + "(" + group.cid + ") 检测异常: " + t);
            return null;
        }
    }

    /**
     * 浇水榜单汇总(record): 实际浇水人数/总水量、浇满人数/总水量、未浇满人数、未浇水人数。
     */
    private void logWaterSummary(DdConfig.Group group, JSONObject detail, JSONArray daily) {
        String treeName = lwpClient.getCooperateName(detail);
        if (treeName.isEmpty()) {
            treeName = group.name;
        }
        if (daily == null || daily.length() == 0) {
            DdRecord.record("浇水榜单", "合种[" + treeName + "]群[" + group.name + "]日榜为空，本次不汇总",
                    "合种=" + treeName + " 群=" + rtGroup(group) + " 日榜查询为空, 本次不做浇水汇总");
            return;
        }
        Map<Long, Integer> actual = waterRankMap(daily);
        int monitored = 0;
        int watered = 0;
        int full = 0;
        int partial = 0;
        int none = 0;
        long wateredSum = 0L;
        long fullSum = 0L;
        for (DdConfig.Target target : group.targets) {
            if (target == null || target.uid <= 0L || target.plannedWater <= 0) {
                continue;
            }
            monitored++;
            int water = actual.containsKey(target.uid) ? actual.get(target.uid) : 0;
            if (water > 0) {
                watered++;
                wateredSum += water;
            }
            if (water >= target.plannedWater) {
                full++;
                fullSum += water;
            } else if (water > 0) {
                partial++;
            } else {
                none++;
            }
        }
        if (monitored == 0) {
            DdRecord.record("浇水榜单", "合种[" + treeName + "]群[" + group.name
                            + "]未设浇水目标（日榜" + daily.length() + "人）",
                    "合种=" + treeName + " 群=" + rtGroup(group)
                            + " 未设置浇水目标, 日榜=" + daily.length() + " 人");
            return;
        }
        DdRecord.record("浇水汇总", "合种[" + treeName + "]群[" + group.name
                        + "]应浇" + monitored + "人，实际浇水" + watered + "人共" + wateredSum + "g"
                        + "，浇满" + full + "人共" + fullSum + "g"
                        + "，未浇满" + partial + "人，未浇水" + none + "人",
                "合种=" + treeName + " 群=" + rtGroup(group)
                        + " 应浇=" + monitored + "人"
                        + " 实际浇水=" + watered + "人共" + wateredSum + "g"
                        + " 浇满=" + full + "人共" + fullSum + "g"
                        + " 未浇满=" + partial + "人"
                        + " 未浇水=" + none + "人");
    }

    private static Map<Long, Integer> waterRankMap(JSONArray list) {
        Map<Long, Integer> actual = new LinkedHashMap<>();
        if (list == null) {
            return actual;
        }
        for (int i = 0; i < list.length(); i++) {
            JSONObject entry = list.optJSONObject(i);
            if (entry == null) {
                continue;
            }
            long uid = jsonLong(entry, "userId", "uid");
            if (uid <= 0L) {
                continue;
            }
            actual.put(uid, (int) Math.max(0L, jsonLong(entry,
                    "totalEnergy", "personalTotalEnergy", "energy", "waterEnergy")));
        }
        return actual;
    }

    /** 群每日消息按行拆分, 去空行, 最多10行。 */
    private List<String> groupDailyMessageLines(DdConfig.Group group) {
        List<String> lines = new ArrayList<>();
        if (group == null || group.dailyMessages == null) {
            return lines;
        }
        for (String raw : group.dailyMessages.split("\\r?\\n")) {
            String line = raw == null ? "" : raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            lines.add(line);
            if (lines.size() >= 10) {
                break;
            }
        }
        return lines;
    }

    /**
     * 每日群消息: 对勾选了“每日群发消息”的群, 在各自的时间范围内发送。
     * 每行一条, 行间隔由 messageSendIntervalSeconds 控制。
     *
     * <p>发送前先判断当天是否已经发过给别人贴的消息: 已经发过则跳过, 没发过才按内容顺序发送。</p>
     */
    private void sendDailyMessages(DdConfig config, DdConfig.Group group, long selfUid,
                                   List<?> todayMessages) {
        if (!group.dailyMessageEnabled) {
            return;
        }
        List<String> lines = groupDailyMessageLines(group);
        if (lines.isEmpty()) {
            return;
        }
        if (!isWithinTimeWindow(group.dailyMessageTimeRange)) {
            DdRuntime.log("群消息", group.name + "(" + group.cid + ") 未到发送时间范围("
                    + group.dailyMessageTimeRange + "), 暂不发送");
            return;
        }
        if (selfUid <= 0L || todayMessages == null) {
            DdRuntime.log("群消息", group.name + "(" + group.cid
                    + ") 无法确认当天是否已发消息, 本次跳过");
            return;
        }
        // 首先判断是否已经发过给别人贴的消息, 发过就不再发送
        if (hasSelfMessageToday(todayMessages, selfUid)) {
            DdRuntime.log("群消息", group.name + "(" + group.cid + ") 当天已发过消息, 跳过");
            return;
        }
        int success = 0;
        for (int i = 0; i < lines.size(); i++) {
            awaitMessageSendGap(config);
            boolean ok = adapter.sendText(group.cid, lines.get(i));
            if (ok) {
                success++;
                DdWater.log("发送消息", "群[" + group.name + "]我发送消息：" + lines.get(i),
                        rtGroup(group) + " 第" + (i + 1) + "/" + lines.size()
                                + " 条：" + lines.get(i));
            } else {
                DdRecord.record("发送失败", "群[" + group.name + "]我发送消息失败：第"
                        + (i + 1) + "/" + lines.size() + " 条：" + lines.get(i));
            }
            DdRuntime.log("群消息", group.name + "(" + group.cid + ") 第" + (i + 1) + "/"
                    + lines.size() + " 条 " + (ok ? "成功" : "失败") + ": " + lines.get(i));
        }
        DdRuntime.log("群消息", group.name + "(" + group.cid + ") 今日发送="
                + success + " 共" + lines.size() + " 条");
    }

    /** 群内当天是否存在自己发送的文本消息(即已发过给别人贴的消息)。 */
    private boolean hasSelfMessageToday(List<?> messages, long selfUid) {
        if (messages == null || selfUid <= 0L) {
            return false;
        }
        long since = todayStart();
        for (Object message : messages) {
            if (message == null || adapter.senderId(message) != selfUid) {
                continue;
            }
            long created = adapter.createdTime(message);
            if (created > 0L && created < since) {
                continue;
            }
            if (!adapter.messageText(message).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** 当天 0 点。 */
    private long todayStart() {
        java.util.Calendar calendar = java.util.Calendar.getInstance();
        calendar.set(java.util.Calendar.HOUR_OF_DAY, 0);
        calendar.set(java.util.Calendar.MINUTE, 0);
        calendar.set(java.util.Calendar.SECOND, 0);
        calendar.set(java.util.Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    /** 仅保留当天消息; 创建时间未知(<=0)时保留。 */
    private List<Object> filterTodayMessages(List<?> messages) {
        List<Object> result = new ArrayList<>();
        if (messages == null || messages.isEmpty()) {
            return result;
        }
        long since = todayStart();
        for (Object message : messages) {
            if (message == null) {
                continue;
            }
            long created = adapter.createdTime(message);
            if (created <= 0L || created >= since) {
                result.add(message);
            }
        }
        return result;
    }

    /**
     * 贴贴检测使用的消息: 按“贴历史消息天数”保留当天及往前 N 天的消息,
     * 为 0 时只保留当天消息。
     */
    private List<?> filterEmotionMessages(List<?> messages, DdConfig config) {
        int days = config == null ? 0 : Math.max(0, config.emotionHistoryDays);
        if (days <= 0) {
            return filterTodayMessages(messages);
        }
        List<Object> result = new ArrayList<>();
        if (messages == null || messages.isEmpty()) {
            return result;
        }
        java.util.Calendar calendar = java.util.Calendar.getInstance();
        calendar.set(java.util.Calendar.HOUR_OF_DAY, 0);
        calendar.set(java.util.Calendar.MINUTE, 0);
        calendar.set(java.util.Calendar.SECOND, 0);
        calendar.set(java.util.Calendar.MILLISECOND, 0);
        calendar.add(java.util.Calendar.DAY_OF_YEAR, -days);
        long since = calendar.getTimeInMillis();
        for (Object message : messages) {
            if (message == null) {
                continue;
            }
            long created = adapter.createdTime(message);
            if (created <= 0L || created >= since) {
                result.add(message);
            }
        }
        return result;
    }

    /** 贴贴检测的时间范围描述 */
    private String emotionRangeText(DdConfig config) {
        int days = config == null ? 0 : Math.max(0, config.emotionHistoryDays);
        return days <= 0 ? "当天" : "当天及前" + days + "天";
    }

    private static final int EMOTION_LIMIT_OK = 0;
    private static final int EMOTION_LIMIT_SKIP_USER = 1;
    private static final int EMOTION_LIMIT_STOP = 2;

    /**
     * 每次贴出前检查每日可贴消息数/人数上限。
     * 已计数过的消息或接收人不再重复占用额度, 因此贴过补充不会被误拦。
     */
    private int checkEmotionDailyLimits(DdConfig config, DdConfig.Group group,
                                        long uid, String name, long messageId) {
        int messageLimit = config.dailyEmotionMessageLimit;
        if (messageLimit > 0 && DdRecord.emotionMessageCount() >= messageLimit
                && !DdRecord.emotionMessageCounted(messageId)) {
            if (!emotionDailyLimitLogged) {
                emotionDailyLimitLogged = true;
                DdRecord.record("贴贴状态", "已达到每日可贴消息数上限(" + messageLimit + ")，停止贴贴",
                        "每日可贴消息数上限=" + messageLimit + "，停止后续贴贴");
            }
            return EMOTION_LIMIT_STOP;
        }
        int userLimit = config.dailyEmotionUserLimit;
        if (userLimit > 0 && DdRecord.emotionUserCount() >= userLimit
                && !DdRecord.emotionUserCounted(uid)) {
            DdRecord.record("贴贴状态", "群[" + group.name + "]成员[" + name
                            + "]达到每日可贴人数上限(" + userLimit + ")，跳过",
                    rtGroup(group) + " " + name + "(" + uid + ") 每日可贴人数上限="
                            + userLimit + "，跳过");
            return EMOTION_LIMIT_SKIP_USER;
        }
        return EMOTION_LIMIT_OK;
    }

    /**
     * 接收人当天已被多少个不同好友贴过, 达到上限时继续发送必然失败
     * (提示"你今天赠送能量或TA被赠送能量的好友人数达到上限"), 直接跳过。
     * 上限沿用“基础”页的每日可贴人数(dailyEmotionUserLimit)。
     */
    private boolean receiverFriendLimitReached(DdConfig config,
                                               Map<Long, Set<Long>> receiverGivers,
                                               long receiverUid, String name,
                                               DdConfig.Group group) {
        int limit = config == null ? 0 : config.dailyEmotionUserLimit;
        if (limit <= 0 || receiverUid <= 0L || receiverGivers == null) {
            return false;
        }
        Set<Long> givers = receiverGivers.get(receiverUid);
        int count = givers == null ? 0 : givers.size();
        if (count < limit) {
            return false;
        }
        // 自己已经在该接收人的好友里, 重复贴不增加好友人数, 不受该上限影响
        if (givers.contains(selfUidForRun)) {
            return false;
        }
        DdRuntime.log("贴贴", rtGroup(group) + " 用户=" + name + "(" + receiverUid + ")"
                + " 当天已被 " + count + " 个好友贴过, 达到好友人数上限(" + limit + "), 跳过发送");
        if (receiverLimitNoted.add(receiverUid)) {
            DdRecord.record("贴贴状态", "群[" + group.name + "]成员[" + name + "]当天已被"
                            + count + "个好友贴过，达到好友人数上限(" + limit + ")，跳过",
                    rtGroup(group) + " " + name + "(" + receiverUid + ") 当天已被 " + count
                            + " 个好友贴过, 达到好友人数上限(" + limit + "), 跳过发送");
        }
        return true;
    }

    private void runEmotion(DdConfig config, DdConfig.Group group, long selfUid,
                            Map<Long, Integer> givenTotals, List<?> preloaded) {
        if (!hasEmotionTargets(group)) {
            DdRuntime.log("贴贴", group.name + "(" + group.cid + ") 未配置成员, 跳过");
            return;
        }
        if (DdEmotionJournal.isEmotionBlocked()) {
            DdRuntime.log("贴贴", group.name + "(" + group.cid + ") 服务端已限制能量表情, 跳过本群贴贴");
            return;
        }
        if (!adapter.prepareEmotionSupport()) {
            DdRecord.record("贴贴状态", "群[" + group.name + "]当前钉钉版本未适配贴贴发送类，跳过",
                    rtGroup(group) + " 当前钉钉版本未适配贴贴发送类, 跳过");
            return;
        }
        int limit = Math.max(1, config.maxMessagesScan);
        DdRuntime.log("贴贴", group.name + " 开始: 成员=" + group.targets.size()
                + " 扫描=" + limit + "条 贴消息=" + emotionRangeText(config));
        List<?> messages = preloaded != null
                ? preloaded : adapter.loadMessages(group.cid, limit, config.messageHistoryPages);
        messages = filterEmotionMessages(messages, config);
        if (messages == null || messages.isEmpty()) {
            DdRecord.record("贴贴状态", "群[" + group.name + "]无法读取消息，跳过",
                    rtGroup(group) + " 无法读取消息, 跳过");
            return;
        }
        int usable = 0;
        for (Object message : messages) {
            if (message != null && adapter.isUsable(message)) {
                usable++;
            }
        }
        DdRuntime.log("消息", group.name + " 拉取 " + messages.size() + " 条, 可用=" + usable
                + ", limit=" + limit);
        logMembers(group, messages);

        Map<Long, String> targets = resolveTargets(config, group, messages);
        if (targets.isEmpty()) {
            DdRecord.record("贴贴状态", "群[" + group.name + "]无有效目标用户",
                    rtGroup(group) + " 无有效目标用户");
            return;
        }
        // 接收人当天已被多少不同好友贴过, 达到服务端好友人数上限的直接跳过
        Map<Long, Set<Long>> receiverGivers = DdEmotionJournal.giversByReceiverToday();
        StringBuilder targetText = new StringBuilder();
        for (Map.Entry<Long, String> entry : targets.entrySet()) {
            if (targetText.length() > 0) {
                targetText.append(", ");
            }
            targetText.append(entry.getKey()).append(':').append(entry.getValue());
        }
        DdRuntime.log("目标", group.name + " 待处理 " + targets.size() + " 人: " + targetText);
        // 每轮一条候选统计, 便于核对是否因消息集合缺段导致漏贴
        DdRecord.record("贴贴候选", "群[" + group.name + "]当天消息" + messages.size() + "条，目标"
                        + targets.size() + "人，范围=" + emotionRangeText(config),
                rtGroup(group) + " 候选: 当天消息=" + messages.size() + " 目标=" + targets.size());
        // 统一提醒: 汇总本群未发消息/未贴满上限的成员, 最后只 @ 一条
        Map<Long, String> unifiedReminders = new LinkedHashMap<>();
        // 今天已有效贴过的消息: 当天消息取 emotion_messages, 非当天消息取 status 操作事件。
        // messageId -> 档位, 避免下一轮重复贴同一档位
        Map<Long, Set<String>> selfGifts = DdEmotionJournal.loadSelfGifts(group.cid, selfUid);
        for (Map.Entry<Long, String> entry : targets.entrySet()) {
            if (DdEmotionJournal.isEmotionBlocked()) {
                DdRuntime.log("贴贴", group.name + " 服务端已限制能量表情, 停止继续贴贴");
                break;
            }
            long uid = entry.getKey();
            String name = entry.getValue();
            int budget = targetEnergy(group, uid);
            if (budget <= 0) {
                DdRuntime.log("贴贴", group.name + " " + name + "(" + uid + ") 未设置贴贴能量, 跳过");
                continue;
            }
            // 当天所有群已给该接收人的有效能量(跨群统计, 以 emotion_messages 为准)
            refreshGivenTotalsIfDateChanged(selfUid, givenTotals);
            int given = givenTotals.containsKey(uid) ? givenTotals.get(uid) : 0;
            // 每日给同一人贴能量上限(基础页perUserDailyLimit可配0-1000, 0=不限制; 含手动贴补录),
            // 避免触发客户端「今天送给TA的能量已达200g」提示和无效发送
            int cap = config.perUserDailyLimit > 0 ? config.perUserDailyLimit : Integer.MAX_VALUE;
            int remaining = Math.min(budget, cap) - given;
            if (remaining <= 0) {
                DdRecord.record("贴贴状态", "群[" + group.name + "]成员[" + name + "]今日已完成"
                                + "（" + given + "/" + budget + "g"
                                + (cap != Integer.MAX_VALUE && given >= cap
                                        ? "，达每日" + cap + "g上限" : "") + "）",
                        rtGroup(group) + " " + name + " 今日已完成 "
                                + given + "/" + budget + "g"
                                + (cap != Integer.MAX_VALUE && given >= cap
                                        ? "(已达每日" + cap + "g上限, 停止贴贴)" : ""));
                continue;
            }
            int userLimitCheck = checkEmotionDailyLimits(config, group, uid, name, 0L);
            if (userLimitCheck == EMOTION_LIMIT_STOP) {
                return;
            }
            if (userLimitCheck == EMOTION_LIMIT_SKIP_USER) {
                continue;
            }
            List<Object> own = new ArrayList<>();
            int blacklisted = 0;
            int unblocked = 0;
            // 该成员全部可用消息, 用于计算"比它新的消息数"以解除黑名单
            List<Object> all = new ArrayList<>();
            for (Object message : messages) {
                if (message == null || adapter.senderId(message) != uid) {
                    continue;
                }
                if (!adapter.isUsable(message)) {
                    continue;
                }
                if (uid == selfUid) {
                    continue;
                }
                all.add(message);
            }
            for (Object message : all) {
                long mid = adapter.messageId(message);
                if (mid > 0L && DdRecord.count("emotionMsgFail|" + group.cid + "|" + mid) >= 2) {
                    if (isBlacklistLocked(all, message)) {
                        blacklisted++;
                        continue;
                    }
                    unblocked++;
                }
                own.add(message);
            }
            if (blacklisted > 0 || unblocked > 0) {
                DdRuntime.log("贴贴", group.name + " " + name + "(" + uid + ") 黑名单跳过 "
                        + blacklisted + " 条(当日失败>=2次), 解除 " + unblocked + " 条(非今日或已有>10条更新消息)");
            }
            if (own.isEmpty()) {
                DdRuntime.log("贴贴", group.name + " " + name + "(" + uid + ") 没有可用消息");
                // 无消息固定写入一条贴浇记录, 是否发送提醒由提醒时间与每日上限控制
                DdRecord.record("贴贴状态", "群[" + group.name + "]成员[" + name + "]当天无可用消息");
                // 消息全在黑名单时不触发提醒, 避免对实际有发言的成员误发@
                if (blacklisted == 0 && !DdEmotionJournal.hasNormalMessage(group.cid, uid)
                        && (given == 0 || remaining > 0)) {
                    queueReminder(config, group, uid, name, unifiedReminders);
                }
                continue;
            }
            // 从最后一条(最新)开始; 一条消息只贴一次, 预算内选最大档, 降档后从新到旧继续找未贴消息
            Collections.sort(own, new Comparator<Object>() {
                @Override
                public int compare(Object left, Object right) {
                    return Long.compare(adapter.createdTime(right), adapter.createdTime(left));
                }
            });
            DdRuntime.log("贴贴", group.name + " " + name + "(" + uid + ") 预算=" + budget
                    + "g 今日已给=" + given + "g 待给=" + remaining + "g 消息=" + own.size());
            int sent = 0;
            int failCount = 0;
            // 贴过补充: 明细里有我贴过该消息的记录但消息上贴贴消失(手动贴后被取消)的, 先补贴恢复标记
            backfillCancelledEmotions(config, group, uid, name, own, selfGifts, receiverGivers);
            while (remaining > 0 && sent < 500 && failCount < 5) {
                if (DdEmotionJournal.isEmotionBlocked()) {
                    DdRuntime.log("贴贴", group.name + " 服务端已限制能量表情, 停止继续贴贴");
                    break;
                }
                Object message = null;
                long messageId = 0L;
                DdEmotionTiers.Tier tier = null;
                // 先按剩余能量选最大档, 再从最新消息起找没贴过的消息;
                // 一条消息成功贴过任一档后不再贴, 预算不足才降档, 消息从新到旧推进
                for (DdEmotionTiers.Tier candidateTier : DdEmotionTiers.tiers()) {
                    if (candidateTier.energy <= 0 || candidateTier.energy > remaining) {
                        continue;
                    }
                    for (Object candidate : own) {
                        long id = adapter.messageId(candidate);
                        if (id <= 0L) {
                            continue;
                        }
                        // 贴过任一档的消息不再贴: 本地已贴档位非空或 state 成功标记均跳过
                        if (!adapter.myEmotionIds(candidate).isEmpty()) {
                            continue;
                        }
                        // 当天明细里已有我的有效贴贴: 之前贴过, 贴贴消失时由补贴恢复, 主循环不再重复贴
                        if (selfGifts.containsKey(id)) {
                            continue;
                        }
                        message = candidate;
                        messageId = id;
                        tier = candidateTier;
                        break;
                    }
                    if (tier != null) {
                        break;
                    }
                }
                if (tier == null) {
                    DdRuntime.log("贴贴", group.name + " " + name + "(" + uid
                            + ") 没有可贴的消息/档位, 剩余 " + remaining + "g 未贴出");
                    break;
                }
                int dailyCheck = checkEmotionDailyLimits(config, group, uid, name, messageId);
                if (dailyCheck == EMOTION_LIMIT_STOP) {
                    return;
                }
                if (dailyCheck == EMOTION_LIMIT_SKIP_USER) {
                    break;
                }
                if (receiverFriendLimitReached(config, receiverGivers, uid, name, group)) {
                    break;
                }
                awaitEmotionSlot(config);
                DdRuntime.log("贴贴", rtGroup(group) + " 用户=" + name + "(" + uid + ")"
                        + " 消息=\"" + adapter.messageText(message) + "\"(" + messageId + ")"
                        + " 发送中 档位=" + tier.id + " " + tier.energy + "g 剩余=" + remaining + "g");
                boolean success = adapter.sendEmotion(message, tier.energy,
                        config.emotionConfirmTimeoutMs);
                if (!success) {
                    // 发送未确认时兜底回查一次, 避免误判失败
                    success = confirmEmotion(group.cid, message, messageId, tier.id, null);
                }
                if (success) {
                    remaining -= tier.energy;
                    given += tier.energy;
                    // 跨群共享: 立即累加本账号给该接收人的当天已给能量
                    givenTotals.put(uid, given);
                    sent++;
                    emotionSentInRun++;
                    // 回查确认成功后才把事件写入 emotion_messages/<cid>_yyyy-MM-dd.txt
                    DdEmotionJournal.noteSelfEmotion(group.cid, messageId,
                            adapter.createdTime(message), adapter.senderId(message),
                            adapter.senderName(message), selfUidForRun, tier.id, tier.energy,
                            budget, given, adapter.messageText(message));
                    // 同步内存视图, 同一轮后续候选判断也能立即看到
                    selfGifts.computeIfAbsent(messageId, key -> new HashSet<>()).add(tier.id);
                    // 本轮已给该接收人贴过, 好友人数统计随之更新
                    Set<Long> receiverSet = receiverGivers.get(uid);
                    if (receiverSet == null) {
                        receiverSet = new HashSet<>();
                        receiverGivers.put(uid, receiverSet);
                    }
                    receiverSet.add(selfUid);
                    // 贴贴成功会由 DdEmotionJournal 写入 water 日志(镜像 record/runtime)
                    if (emotionSentInRun % 9 == 0) {
                        DdHostEntry.showToast("贴贴运行中: 已发送 " + emotionSentInRun + " 条");
                    }
                } else if (!adapter.myEmotionIds(message).isEmpty()
                        || selfGifts.containsKey(messageId)) {
                    // 发送前检查发现已贴过而取消发送: 不算失败, 移出候选, 之后任何档都不再贴
                    own.remove(message);
                    DdRuntime.log("贴贴", rtGroup(group) + " 用户=" + name + "(" + uid + ")"
                            + " 消息=\"" + adapter.messageText(message) + "\"(" + messageId + ")"
                            + " 已贴过, 跳过不再贴");
                    if (own.isEmpty()) {
                        DdRuntime.log("贴贴", group.name + " " + name + "(" + uid + ") 候选消息已耗尽");
                        break;
                    }
                } else {
                    DdRecord.increment("emotionMsgFail|" + group.cid + "|" + messageId);
                    int msgFails = DdRecord.count("emotionMsgFail|" + group.cid + "|" + messageId);
                    // 消息由接收人 name 发出, 我贴的是对方的消息
                    DdRecord.record("贴贴失败", "群[" + group.name + "]我给成员[" + name + "]的消息["
                                    + DdRecord.messageContent(adapter.messageText(message)) + "]贴"
                                    + tier.energy + "g失败（第" + msgFails + "次"
                                    + (msgFails >= 2 ? "，已拉黑" : "") + "）",
                            rtGroup(group) + " 用户=" + name + "(" + uid + ")"
                                    + " 消息=\"" + adapter.messageText(message) + "\"(" + messageId + ")"
                                    + " 档位=" + tier.energy + "g 发送失败"
                                    + (msgFails >= 2 ? " 当日失败已达" + msgFails + "次, 加入黑名单"
                                            : " (当日第" + msgFails + "次失败)"));
                    // 失败时把该消息从候选中移除, 继续尝试下一条, 避免反复选中同一条不可贴的消息;
                    // 失败计数保留在 status, >=2次且仍锁定时下次运行直接跳过
                    own.remove(message);
                    failCount++;
                    if (own.isEmpty()) {
                        DdRuntime.log("贴贴", group.name + " " + name + "(" + uid + ") 候选消息已耗尽");
                        break;
                    }
                }
                // 发送节奏统一由 awaitEmotionSlot 的每分钟上限+最小间隔控制, 不再额外固定等待
            }
            DdRuntime.log("贴贴", group.name + " " + name + "(" + uid + ") 本轮结束 已给="
                    + (budget - remaining) + "/" + budget + "g");
            // 贴完仍未达到设贴目标, 且该成员的消息都已贴过时, 使用独立文案提醒发新消息
            if (remaining > 0 && !hasEmotionCandidate(own, selfGifts)) {
                remindEmotionShortfall(config, group, uid, name, given, budget, remaining);
            }
        }
        sendUnifiedReminder(config, group, unifiedReminders);
    }

    /**
     * 盲贴: 按每群今/昨选择、时间段和正则匹配消息，不受全局“贴历史消息天数”配置控制。
     * 沿用互贴规则: 一条消息只贴一档、已贴过的不再贴、受每日给同一人能量上限约束,
     * 回查确认成功后写入 emotion_messages。
     */
    private void runBlindEmotion(DdConfig config, DdConfig.Group group, long selfUid,
                                 Map<Long, Integer> givenTotals, List<?> messages) {
        if (!group.blindTodayEnabled && !group.blindYesterdayEnabled) {
            DdRuntime.log("盲贴", group.name + "(" + group.cid + ") 今/昨均未选择, 跳过");
            return;
        }
        String dayText = group.blindTodayEnabled && group.blindYesterdayEnabled ? "今+昨"
                : group.blindTodayEnabled ? "今" : "昨";
        String rangeText = group.blindTimeRange == null ? "" : group.blindTimeRange.trim();
        if (rangeText.isEmpty()) {
            rangeText = "0:00-23:00";
        }
        int[] window = parseTimeWindow(rangeText);
        if (window == null) {
            DdRuntime.log("盲贴", group.name + "(" + group.cid + ") 时间段无效: \""
                    + rangeText + "\", 跳过");
            return;
        }
        String regex = group.blindRegex == null ? "" : group.blindRegex.trim();
        if (regex.isEmpty()) {
            DdRuntime.log("盲贴", group.name + "(" + group.cid + ") 正则为空, 跳过");
            return;
        }
        Pattern pattern;
        try {
            pattern = Pattern.compile(regex);
        } catch (Throwable t) {
            DdRuntime.log("盲贴", group.name + "(" + group.cid + ") 正则无效: \""
                    + regex + "\", 跳过");
            return;
        }
        if (group.blindEnergy <= 0) {
            DdRuntime.log("盲贴", group.name + "(" + group.cid + ") 能量无效: "
                    + group.blindEnergy + ", 跳过");
            return;
        }
        if (messages == null || messages.isEmpty()) {
            return;
        }
        if (DdEmotionJournal.isEmotionBlocked()) {
            DdRuntime.log("盲贴", group.name + "(" + group.cid + ") 服务端已限制能量表情, 跳过");
            return;
        }
        int perMessage = group.blindEnergy;
        // 接收人当天已被多少不同好友贴过, 达到服务端好友人数上限的直接跳过
        Map<Long, Set<Long>> receiverGivers = DdEmotionJournal.giversByReceiverToday();
        long todayStart = todayStart();
        java.util.Calendar day = java.util.Calendar.getInstance();
        day.setTimeInMillis(todayStart);
        day.add(java.util.Calendar.DAY_OF_YEAR, -1);
        long yesterdayStart = day.getTimeInMillis();
        day.setTimeInMillis(todayStart);
        day.add(java.util.Calendar.DAY_OF_YEAR, 1);
        long tomorrowStart = day.getTimeInMillis();
        List<Object> candidates = new ArrayList<>();
        for (Object message : messages) {
            if (message == null || !adapter.isUsable(message)) {
                continue;
            }
            long uid = adapter.senderId(message);
            if (uid <= 0L || uid == selfUid) {
                continue;
            }
            long created = adapter.createdTime(message);
            boolean selectedDay = (group.blindTodayEnabled && created >= todayStart
                    && created < tomorrowStart)
                    || (group.blindYesterdayEnabled && created >= yesterdayStart
                    && created < todayStart);
            if (!selectedDay || !inTimeWindow(created, window)) {
                continue;
            }
            String text = adapter.messageText(message);
            if (text.isEmpty() || !pattern.matcher(text).find()) {
                continue;
            }
            candidates.add(message);
        }
        if (candidates.isEmpty()) {
            DdRuntime.log("盲贴", group.name + "(" + group.cid + ") 日期=" + dayText
                    + " 时间=" + rangeText
                    + " 正则=\"" + regex + "\" 无匹配消息");
            DdRecord.record("贴贴候选", "群[" + group.name + "]" + dayText + "消息" + messages.size()
                            + "条，匹配0条（正则=\"" + regex + "\"）",
                    rtGroup(group) + " 盲贴候选: 日期=" + dayText + " 消息=" + messages.size()
                            + " 匹配=0");
            return;
        }
        // 每轮一条候选统计, 便于核对是否因消息集合缺段导致漏贴
        DdRecord.record("贴贴候选", "群[" + group.name + "]" + dayText + "消息" + messages.size() + "条，匹配"
                        + candidates.size() + "条，每消息" + perMessage + "g",
                rtGroup(group) + " 盲贴候选: 日期=" + dayText + " 消息=" + messages.size()
                        + " 匹配=" + candidates.size() + " 每消息=" + perMessage + "g");
        // 从新到旧贴, 与互贴一致
        Collections.sort(candidates, new Comparator<Object>() {
            @Override
            public int compare(Object left, Object right) {
                return Long.compare(adapter.createdTime(right), adapter.createdTime(left));
            }
        });
        Map<Long, Set<String>> selfGifts = DdEmotionJournal.loadSelfGiftsForBlind(
                group.cid, selfUid, group.blindYesterdayEnabled);
        int cap = config.perUserDailyLimit > 0 ? config.perUserDailyLimit : Integer.MAX_VALUE;
        DdRuntime.log("盲贴", group.name + " 开始: 日期=" + dayText + " 时间=" + rangeText
                + " 能量=" + perMessage
                + "g 正则=\"" + regex + "\" 匹配=" + candidates.size() + "条");
        int sent = 0;
        int failed = 0;
        Set<Long> userLimitSkipped = new HashSet<>();
        for (Object message : candidates) {
            if (DdEmotionJournal.isEmotionBlocked()) {
                DdRuntime.log("盲贴", group.name + " 服务端已限制能量表情, 停止盲贴");
                break;
            }
            long messageId = adapter.messageId(message);
            if (messageId <= 0L) {
                continue;
            }
            if (!adapter.myEmotionIds(message).isEmpty() || selfGifts.containsKey(messageId)) {
                continue;
            }
            if (DdRecord.count("emotionMsgFail|" + group.cid + "|" + messageId) >= 2) {
                DdRuntime.log("盲贴", group.name + " 消息(" + messageId + ") 当日失败已达2次, 跳过");
                continue;
            }
            long uid = adapter.senderId(message);
            String name = adapter.senderName(message);
            refreshGivenTotalsIfDateChanged(selfUid, givenTotals);
            int given = givenTotals.containsKey(uid) ? givenTotals.get(uid) : 0;
            // 盲贴固定按配置能量档贴, 不降档; 今日已给上限不足一个整档时跳过该接收人
            int remaining = cap == Integer.MAX_VALUE ? perMessage : cap - given;
            if (remaining < perMessage) {
                if (userLimitSkipped.add(uid)) {
                    DdRuntime.log("盲贴", rtGroup(group) + " 用户=" + name + "(" + uid
                            + ") 今日已给=" + given + "g 剩余=" + Math.max(0, remaining)
                            + "g 不足" + perMessage + "g, 跳过不降档");
                }
                continue;
            }
            DdEmotionTiers.Tier tier = DdEmotionTiers.find(perMessage);
            if (tier == null) {
                DdRuntime.log("盲贴", group.name + " 未找到" + perMessage + "g档位, 停止盲贴");
                return;
            }
            String text = adapter.messageText(message);
            if (userLimitSkipped.contains(uid)) {
                continue;
            }
            int dailyCheck = checkEmotionDailyLimits(config, group, uid, name, messageId);
            if (dailyCheck == EMOTION_LIMIT_STOP) {
                return;
            }
            if (dailyCheck == EMOTION_LIMIT_SKIP_USER) {
                userLimitSkipped.add(uid);
                continue;
            }
            if (receiverFriendLimitReached(config, receiverGivers, uid, name, group)) {
                userLimitSkipped.add(uid);
                continue;
            }
            awaitEmotionSlot(config);
            DdRuntime.log("盲贴", rtGroup(group) + " 用户=" + name + "(" + uid + ")"
                    + " 消息=\"" + text + "\"(" + messageId + ")"
                    + " 发送中 档位=" + tier.id + " " + tier.energy + "g");
            boolean success = adapter.sendEmotion(message, tier.energy,
                    config.emotionConfirmTimeoutMs);
            if (!success) {
                success = confirmEmotion(group.cid, message, messageId, tier.id, "盲贴");
            }
            if (success) {
                given += tier.energy;
                givenTotals.put(uid, given);
                sent++;
                emotionSentInRun++;
                DdEmotionJournal.noteSelfEmotion(group.cid, messageId,
                        adapter.createdTime(message), uid, name, selfUid, tier.id, tier.energy,
                        perMessage, tier.energy, text);
                selfGifts.computeIfAbsent(messageId, key -> new HashSet<>()).add(tier.id);
                // 本轮已给该接收人贴过, 好友人数统计随之更新
                Set<Long> receiverSet = receiverGivers.get(uid);
                if (receiverSet == null) {
                    receiverSet = new HashSet<>();
                    receiverGivers.put(uid, receiverSet);
                }
                receiverSet.add(selfUid);
                if (emotionSentInRun % 9 == 0) {
                    DdHostEntry.showToast("贴贴运行中: 已发送 " + emotionSentInRun + " 条");
                }
            } else if (!adapter.myEmotionIds(message).isEmpty()
                    || selfGifts.containsKey(messageId)) {
                DdRuntime.log("盲贴", rtGroup(group) + " 用户=" + name + "(" + uid + ")"
                        + " 消息=\"" + text + "\"(" + messageId + ") 已贴过, 跳过不再贴");
            } else {
                DdRecord.increment("emotionMsgFail|" + group.cid + "|" + messageId);
                int msgFails = DdRecord.count("emotionMsgFail|" + group.cid + "|" + messageId);
                DdRecord.record("贴贴失败", "群[" + group.name + "]盲贴成员[" + name + "]的消息["
                                + DdRecord.messageContent(text) + "]贴" + tier.energy + "g失败（第"
                                + msgFails + "次" + (msgFails >= 2 ? "，已拉黑" : "") + "）",
                        rtGroup(group) + " 用户=" + name + "(" + uid + ")"
                                + " 消息=\"" + text + "\"(" + messageId + ")"
                                + " 档位=" + tier.energy + "g 盲贴发送失败"
                                + (msgFails >= 2 ? " 当日失败已达" + msgFails + "次, 加入黑名单"
                                        : " (当日第" + msgFails + "次失败)"));
                failed++;
            }
        }
        DdRuntime.log("盲贴", group.name + " 结束: 匹配=" + candidates.size()
                + " 成功=" + sent + " 失败=" + failed);
    }

    /** 解析时间范围(HH:mm-HH:mm), 结束早于开始视为跨零点; 格式非法返回 null。 */
    private int[] parseTimeWindow(String text) {
        if (text == null) {
            return null;
        }
        String cleaned = text.trim().replace('：', ':').replace('∶', ':')
                .replace('～', '-').replace('~', '-')
                .replace('—', '-').replace('－', '-');
        String[] parts = cleaned.split("-", 2);
        if (parts.length != 2) {
            return null;
        }
        Integer start = parseClock(parts[0].trim());
        Integer end = parseClock(parts[1].trim());
        if (start == null || end == null) {
            return null;
        }
        return new int[]{start, end};
    }

    private Integer parseClock(String text) {
        String[] parts = text.split(":");
        if (parts.length != 2) {
            return null;
        }
        try {
            int hour = Integer.parseInt(parts[0].trim());
            int minute = Integer.parseInt(parts[1].trim());
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
                return null;
            }
            return hour * 60 + minute;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 指定时间是否落在时间范围内(按分钟比较, 支持跨零点)。 */
    private boolean inTimeWindow(long time, int[] window) {
        java.util.Calendar calendar = java.util.Calendar.getInstance();
        calendar.setTimeInMillis(time);
        int minutes = calendar.get(java.util.Calendar.HOUR_OF_DAY) * 60
                + calendar.get(java.util.Calendar.MINUTE);
        if (window[0] <= window[1]) {
            return minutes >= window[0] && minutes <= window[1];
        }
        return minutes >= window[0] || minutes <= window[1];
    }

    /** 当前时间是否落在配置的时间范围内; 格式非法视为不在范围。 */
    private boolean isWithinTimeWindow(String rangeText) {
        int[] window = parseTimeWindow(rangeText);
        return window != null && inTimeWindow(System.currentTimeMillis(), window);
    }

    /** 候选中是否还有当前账号没有贴过的消息。 */
    private boolean hasEmotionCandidate(List<Object> messages, Map<Long, Set<String>> selfGifts) {
        for (Object message : messages) {
            if (message == null) {
                continue;
            }
            long messageId = adapter.messageId(message);
            if (messageId > 0L && adapter.myEmotionIds(message).isEmpty()
                    && !selfGifts.containsKey(messageId)) {
                return true;
            }
        }
        return false;
    }

    /** 设贴未达预期且当天无可贴消息时, 立即 @ 对应成员; 文案留空可关闭。 */
    private void remindEmotionShortfall(DdConfig config, DdConfig.Group group, long uid,
                                        String name, int given, int target, int remaining) {
        String template = config.emotionShortfallTemplate;
        if (template == null || template.trim().isEmpty()) {
            return;
        }
        String text = reminderText(template, name, null).replace("{given}", String.valueOf(given))
                .replace("{target}", String.valueOf(target))
                .replace("{remaining}", String.valueOf(remaining));
        String counter = "remindEmotionShortfall|" + group.cid + "|" + uid;
        if (!canRemind(config, group, counter, uid, name, text)) {
            return;
        }
        awaitMessageSendGap(config);
        Map<Long, String> atUsers = new LinkedHashMap<>();
        atUsers.put(uid, name);
        if (sendAtVerified(config, group, atUsers, text)) {
            markReminded(counter);
            DdWater.log("设贴提醒", "群[" + group.name + "]我提醒成员[" + name + "]：" + text,
                    rtGroup(group) + " 设贴不足且无可贴消息 已贴=" + given + "/" + target
                            + "g 差=" + remaining + "g 文案=" + text);
        } else {
            DdRecord.record("提醒失败", "群[" + group.name + "]设贴不足提醒成员[" + name + "]失败");
        }
    }

    /**
     * 贴过补充: 当天 emotion_messages 明细里已有我贴过该消息的有效事件, 但消息上我的贴贴消失
     * (myEmotionIds为空), 说明贴过一次后又被取消了, 按明细里首次有效的档位补贴恢复标记。
     * 是否贴过、贴的哪个档位全部以明细为准, 不查 status.json。
     * 补贴不重复累加当日能量(remaining不变), 成功日志注明"贴过补充";
     * 补贴失败计入失败次数, >=2次且仍锁定时随黑名单跳过, 不会反复重试。
     */
    private void backfillCancelledEmotions(DdConfig config, DdConfig.Group group, long uid, String name,
                                           List<Object> own,
                                           Map<Long, Set<String>> selfGifts,
                                           Map<Long, Set<Long>> receiverGivers) {
        // 接收人好友人数已达上限时, 补回被取消的贴也会失败
        if (receiverFriendLimitReached(config, receiverGivers, uid, name, group)) {
            return;
        }
        for (Object candidate : new ArrayList<>(own)) {
            if (DdEmotionJournal.isEmotionBlocked()) {
                DdRuntime.log("贴贴", group.name + " 服务端已限制能量表情, 停止贴过补充");
                return;
            }
            long id = adapter.messageId(candidate);
            if (id <= 0L) {
                continue;
            }
            if (!adapter.myEmotionIds(candidate).isEmpty()) {
                continue;
            }
            Set<String> pasted = selfGifts.get(id);
            if (pasted == null || pasted.isEmpty()) {
                // 明细里没有我贴过这条消息的记录, 不属于被取消, 跳过
                continue;
            }
            // 按明细里首次有效的档位恢复, tiers 从大到小, 补最大档一个即可
            DdEmotionTiers.Tier tier = null;
            for (DdEmotionTiers.Tier candidateTier : DdEmotionTiers.tiers()) {
                if (candidateTier.energy > 0 && pasted.contains(candidateTier.id)) {
                    tier = candidateTier;
                    break;
                }
            }
            if (tier == null) {
                continue;
            }
            int dailyCheck = checkEmotionDailyLimits(config, group, uid, name, id);
            if (dailyCheck != EMOTION_LIMIT_OK) {
                return;
            }
            awaitEmotionSlot(config);
            DdRuntime.log("贴贴", rtGroup(group) + " 用户=" + name + "(" + uid + ")"
                    + " 消息=\"" + adapter.messageText(candidate) + "\"(" + id + ")"
                    + " 贴过补充发送中 档位=" + tier.id + " " + tier.energy + "g(不重复计能量)");
            boolean success = adapter.sendEmotion(candidate, tier.energy,
                    config.emotionConfirmTimeoutMs);
            if (!success) {
                // 贴过补充同样兜底回查确认, 仍未确认按失败处理
                success = confirmEmotion(group.cid, candidate, id, tier.id, "贴过补充");
            }
            if (success) {
                emotionSentInRun++;
                DdWater.log("贴贴成功", "群[" + group.name + "]我给成员[" + name + "]的消息["
                                + DdRecord.messageContent(adapter.messageText(candidate)) + "]补"
                                + tier.energy + "g（贴过补充）",
                        rtGroup(group) + " 用户=" + name + "(" + uid + ")"
                                + " 消息=\"" + adapter.messageText(candidate) + "\"(" + id + ")"
                                + " 档位=" + tier.energy + "g (贴过补充, 不重复计能量)");
            } else {
                DdRecord.increment("emotionMsgFail|" + group.cid + "|" + id);
                own.remove(candidate);
                DdRecord.record("贴贴失败", "群[" + group.name + "]我给成员[" + name + "]的消息["
                                + DdRecord.messageContent(adapter.messageText(candidate)) + "]补"
                                + tier.energy + "g失败",
                        rtGroup(group) + " 用户=" + name + "(" + uid + ")"
                                + " 消息=\"" + adapter.messageText(candidate) + "\"(" + id + ")"
                                + " 档位=" + tier.energy + "g 贴过补充发送失败");
                if (own.isEmpty()) {
                    DdRuntime.log("贴贴", group.name + " " + name + "(" + uid + ") 候选消息已耗尽");
                    return;
                }
            }
        }
    }

    /**
     * 贴贴发送后回查: 重新从 MessageCache 拉取该消息, 确认当前账号是否真的贴上了该档位。
     * 拉取失败时退回原消息对象判断; 返回 false 表示回查未确认, 按失败处理。
     */
    private boolean confirmEmotion(String cid, Object message, long messageId,
                                   String tierId, String scene) {
        Object refreshed = adapter.reloadMessage(cid, messageId);
        Object target = refreshed != null ? refreshed : message;
        boolean ok = adapter.myEmotionIds(target).contains(tierId);
        DdRuntime.log("贴贴结果", (ok ? "回查确认成功" : "回查未确认")
                + " 群=" + DdGroupCache.groupName(cid) + "(" + cid + ")"
                + " 消息=\"" + adapter.messageText(target) + "\"(" + messageId + ")"
                + " 档位=" + tierId
                + " 来源=" + (refreshed != null ? "重载" : "原消息")
                + (scene == null ? "" : " " + scene));
        return ok;
    }

    /**
     * 黑名单是否继续生效。满足任一条件即解除拉黑:
     * ①消息不是今天发的; ②该消息发送者有超过10条比它新的消息。
     * 解除只是不再跳过, status 里的失败计数保持不变(只追加不改旧数据)。
     */
    private boolean isBlacklistLocked(List<Object> all, Object message) {
        long created = adapter.createdTime(message);
        if (created > 0L && !isToday(created)) {
            return false;
        }
        int newer = 0;
        for (Object other : all) {
            if (other == message) {
                continue;
            }
            if (adapter.createdTime(other) > created) {
                newer++;
                if (newer > 10) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isToday(long time) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        return format.format(new Date(time)).equals(format.format(new Date()));
    }

    /** 当前日期键(yyyy-MM-dd), 用于检测本轮是否跨过零点 */
    private static String todayDateKey() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    /**
     * 跨零点后重新加载今日已给能量快照:
     * 本轮若在零点前启动, givenTotals 仍是昨日数据, 继续使用会把昨日已给算进今日限额
     * (剩余不足时只能贴到 1g 档)。
     */
    private void refreshGivenTotalsIfDateChanged(long selfUid, Map<Long, Integer> givenTotals) {
        String today = todayDateKey();
        if (today.equals(givenTotalsDate)) {
            return;
        }
        givenTotalsDate = today;
        if (givenTotals == null || selfUid <= 0L) {
            return;
        }
        givenTotals.clear();
        Map<Long, Integer> latest = DdEmotionJournal.loadGivenTotals(selfUid);
        if (latest != null) {
            givenTotals.putAll(latest);
        }
        DdRuntime.log("贴贴", "跨零点重新加载今日已给能量快照 人数=" + givenTotals.size()
                + " 日期=" + today);
    }

    /**
     * 群成员配置的贴贴能量总数(克), 0 表示未设置。
     */
    /** 群内是否存在互贴执行目标; 仅有应贴分析目标时不算 */
    private boolean hasEmotionTargets(DdConfig.Group group) {
        for (DdConfig.Target target : group.targets) {
            if (target != null && target.energy > 0) {
                return true;
            }
        }
        return false;
    }

    private int targetEnergy(DdConfig.Group group, long uid) {
        for (DdConfig.Target target : group.targets) {
            if (target.uid == uid) {
                return target.energy;
            }
        }
        return 0;
    }

    /**
     * 解析目标用户: uid 优先; 仅填昵称时按 senderName 完全相等解析,
     * 命中 0 个或多个都跳过, 避免误贴。
     */
    private Map<Long, String> resolveTargets(DdConfig config, DdConfig.Group group, List<?> messages) {
        Map<Long, String> result = new LinkedHashMap<>();
        // 展示名优先用最新的成员缓存(群昵称 > 备注 > 昵称), 旧配置里的名字只作兜底
        Map<Long, String> cachedNames = DdGroupCache.loadMembers(group.cid);
        for (DdConfig.Target target : group.targets) {
            // 应贴分析目标(expectGive/expectReceive)不参与执行, 只处理有互贴目标的成员
            if (target == null || target.energy <= 0) {
                continue;
            }
            String display = target.name == null || target.name.isEmpty()
                    ? String.valueOf(target.uid) : target.name;
            if (target.uid > 0L) {
                String cached = cachedNames.get(target.uid);
                if (cached != null && !cached.isEmpty()) {
                    display = cached;
                }
                result.put(target.uid, display);
                continue;
            }
            String nick = target.name == null ? "" : target.name.trim();
            if (nick.isEmpty()) {
                continue;
            }
            DdRecord.record("贴贴状态", "群[" + group.name + "]目标[" + nick + "]未配置uid，跳过");
        }
        return result;
    }

    /**
     * 记录本次扫描消息里出现的群成员(uid:昵称), 便于核对目标解析。
     */
    private void logMembers(DdConfig.Group group, List<?> messages) {
        Map<Long, String> members = new LinkedHashMap<>();
        Map<Long, String> cached = DdGroupCache.loadMembers(group.cid);
        Map<Long, String> fills = new LinkedHashMap<>();
        for (Object message : messages) {
            if (message == null) {
                continue;
            }
            long uid = adapter.senderId(message);
            if (uid <= 0L || members.containsKey(uid)) {
                continue;
            }
            String name = adapter.senderName(message);
            members.put(uid, name);
            // 只补缓存里没有的名字, 避免消息里的名字覆盖成员列表的“群昵称 > 备注 > 昵称”结果
            String exists = cached.get(uid);
            if (name != null && !name.isEmpty() && (exists == null || exists.isEmpty())) {
                fills.put(uid, name);
            }
        }
        StringBuilder text = new StringBuilder();
        for (Map.Entry<Long, String> entry : members.entrySet()) {
            if (text.length() > 0) {
                text.append(", ");
            }
            text.append(entry.getKey()).append(':').append(entry.getValue());
        }
        DdRuntime.log("群成员", group.name + " 最近消息成员 " + members.size() + " 人: " + text);
        DdGroupCache.mergeMembers(group.cid, fills);
    }

    /**
     * 贴贴记录/查漏前补齐本次消息发送者的昵称缓存, 每个群每轮最多刷新一次。
     * 刷新后仍缺昵称时提示打开群成员列表, 避免记录里只剩 uid。
     */
    private void ensureMemberCache(DdConfig.Group group, List<?> messages) {
        if (group == null || messages == null || messages.isEmpty()) {
            return;
        }
        Set<Long> uids = new HashSet<>();
        for (Object message : messages) {
            long uid = adapter.senderId(message);
            if (uid > 0L) {
                uids.add(uid);
            }
        }
        if (uids.isEmpty()) {
            return;
        }
        Map<Long, String> cached = DdGroupCache.loadMembers(group.cid);
        int missing = 0;
        for (Long uid : uids) {
            String name = cached.get(uid);
            if (name == null || name.isEmpty()) {
                missing++;
            }
        }
        if (missing == 0 || !memberCacheChecked.add(group.cid)) {
            return;
        }
        Map<Long, String> fresh = adapter.queryMembers(group.cid);
        if (fresh != null && !fresh.isEmpty()) {
            DdGroupCache.mergeMembers(group.cid, fresh);
        }
        Map<Long, String> after = DdGroupCache.loadMembers(group.cid);
        int stillMissing = 0;
        for (Long uid : uids) {
            String name = after.get(uid);
            if (name == null || name.isEmpty()) {
                stillMissing++;
            }
        }
        DdRuntime.log("群成员", group.name + " 昵称缓存 缺少=" + missing
                + " 刷新后缺少=" + stillMissing);
        if (stillMissing > 0) {
            DdRecord.record("群成员", "群[" + group.name + "]有" + stillMissing
                            + "人缺少昵称，建议打开钉钉群成员列表刷新后重试",
                    rtGroup(group) + " 缺少昵称=" + stillMissing);
        }
    }

    /**
     * 记录需要提醒的成员: 逐一提醒立即发送, 统一提醒先汇总到本群列表。
     */
    private void queueReminder(DdConfig config, DdConfig.Group group, long uid, String name,
                               Map<Long, String> unifiedReminders) {
        if (!config.remindUnsentEnabled) {
            return;
        }
        if (!isReminderTime(config.remindUnsentRange)) {
            DdRuntime.log("提醒", group.name + " 未到提醒时间范围("
                    + config.remindUnsentRange + "), 暂不发送");
            return;
        }
        String counter = "remind|" + group.cid + "|" + uid;
        String template = config.noMessageTemplate == null ? "" : config.noMessageTemplate;
        boolean allMode = "all".equals(config.noMessageRemindMode);
        String text = allMode ? "" : reminderText(template, name, null);
        if (!canRemind(config, group, counter, uid, name, text)) {
            return;
        }
        if (allMode) {
            unifiedReminders.put(uid, name);
            return;
        }
        awaitMessageSendGap(config);
        Map<Long, String> atUsers = new LinkedHashMap<>();
        atUsers.put(uid, name);
        boolean sent = sendAtVerified(config, group, atUsers, text);
        if (sent) {
            markReminded(counter);
            DdWater.log("发送提醒", "群[" + group.name + "]我提醒成员[" + name + "]：" + text);
        } else {
            DdRecord.record("提醒失败", "群[" + group.name + "]我提醒成员[" + name + "]失败");
        }
    }

    /**
     * 统一提醒: 把本群需要提醒的成员汇总成一条 @ 消息, 文案里的 {name} 替换为全部昵称。
     */
    private void sendUnifiedReminder(DdConfig config, DdConfig.Group group,
                                     Map<Long, String> reminders) {
        if (reminders == null || reminders.isEmpty()) {
            return;
        }
        String template = config.noMessageTemplate == null ? "" : config.noMessageTemplate;
        String text = fillMentionTemplate(template, mentionNames(reminders, null));
        awaitMessageSendGap(config);
        boolean sent = sendAtVerified(config, group, reminders, text);
        if (sent) {
            for (Long uid : reminders.keySet()) {
                markReminded("remind|" + group.cid + "|" + uid);
            }
            DdWater.log("发送提醒", "群[" + group.name + "]我统一提醒" + reminders.size() + "人：" + text);
        } else {
            DdRecord.record("提醒失败", "群[" + group.name + "]我统一提醒" + reminders.size() + "人失败");
        }
    }

    /**
     * 互贴相关提醒: 未被贴、浇水未浇够、应贴不足, 统一按“提醒”页的开关、模板与时间范围执行。
     */
    private void runReminders(DdConfig config, Map<String, String> liveGroups, long selfUid) {
        if (!config.remindLikeEnabled && !config.remindWaterEnabled && !config.remindBeEnabled) {
            return;
        }
        DdRuntime.log("提醒", "开始检查: 未被贴=" + config.remindLikeEnabled
                + " 浇水=" + config.remindWaterEnabled + "(群=" + config.remindWaterGroups.size() + ")"
                + " 应贴=" + config.remindBeEnabled);
        for (DdConfig.Group group : config.groups) {
            if (group == null || !group.enabled || group.cid == null || group.cid.isEmpty()) {
                continue;
            }
            if (!liveGroups.isEmpty() && !liveGroups.containsKey(group.cid)) {
                continue;
            }
            try {
                if (config.remindLikeEnabled) {
                    remindLikeShortfall(config, group, selfUid);
                }
                if (config.remindBeEnabled) {
                    remindBeShortfall(config, group, selfUid);
                }
                if (config.remindWaterEnabled && config.remindWaterGroups.contains(group.cid)) {
                    remindWaterShortfall(config, group);
                }
            } catch (Throwable t) {
                DdRuntime.log("提醒", group.name + "(" + group.cid + ") 检查异常: " + t);
            }
        }
    }

    /**
     * 应贴提醒: 完全按群列表里每个群自己的时间范围与提醒方式执行,
     * 与“提醒”页的互贴提醒互不影响。
     */
    private void runBeGroupReminders(DdConfig config, Map<String, String> liveGroups, long selfUid) {
        if (!hasBeGroupReminder(config)) {
            return;
        }
        for (DdConfig.Group group : config.groups) {
            if (group == null || group.cid == null || group.cid.isEmpty()) {
                continue;
            }
            if (!group.beRemindEnabled) {
                DdRuntime.log("应贴提醒", group.name + " 未开启提醒, 跳过");
                continue;
            }
            if (group.beRemindMode == null || "none".equals(group.beRemindMode)) {
                continue;
            }
            if (!liveGroups.isEmpty() && !liveGroups.containsKey(group.cid)) {
                continue;
            }
            try {
                remindBeGroup(config, group, selfUid);
            } catch (Throwable t) {
                DdRuntime.log("应贴提醒", group.name + "(" + group.cid + ") 检查异常: " + t);
            }
        }
    }

    /** 是否有任一启用了群级应贴提醒的群 */
    private boolean hasBeGroupReminder(DdConfig config) {
        for (DdConfig.Group group : config.groups) {
            if (group != null && group.beRemindEnabled && group.beRemindMode != null
                    && !"none".equals(group.beRemindMode)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 消息未被贴提醒: 我在“设贴”给TA设置的克数, 若TA当天给我的贴贴总量低于该克数, 提醒TA。
     */
    private void remindLikeShortfall(DdConfig config, DdConfig.Group group, long selfUid) {
        if (selfUid <= 0L) {
            return;
        }
        List<DdConfig.Target> targets = new ArrayList<>();
        for (DdConfig.Target target : group.targets) {
            if (target != null && target.uid != selfUid && target.energy > 0) {
                targets.add(target);
            }
        }
        if (targets.isEmpty()) {
            return;
        }
        List<?> messages = adapter.loadMessages(group.cid,
                Math.max(1, config.maxMessagesScan), config.messageHistoryPages);
        messages = filterTodayMessages(messages);
        if (!hasUserMessage(group.cid, messages, selfUid)) {
            DdRuntime.log("提醒", group.name + " 我没有可贴消息, 跳过消息未被贴提醒");
            return;
        }
        Map<Long, int[]> pair = DdEmotionJournal.loadPairEmotions(group.cid, selfUid,
                config.perUserDailyLimit);
        Map<Long, String> reminders = new LinkedHashMap<>();
        for (DdConfig.Target target : targets) {
            int[] value = pair.get(target.uid);
            int received = value == null ? 0 : value[1];
            if (received >= target.energy) {
                continue;
            }
            reminders.put(target.uid, displayName(target));
        }
        sendReminderBatch(config, group, reminders, config.remindLikeTemplate,
                "remindLike", config.remindLikeRange);
    }

    /** 浇水未浇够提醒: 计划浇水大于当天日榜实际浇水的成员, 提醒其补浇。 */
    private void remindWaterShortfall(DdConfig config, DdConfig.Group group) {
        JSONObject rank = DdGroupCache.loadWaterRank(group.cid);
        JSONArray list = rank == null ? null : rank.optJSONArray("list");
        if (list == null || list.length() == 0) {
            DdRuntime.log("提醒", group.name + " 无当天浇水日榜数据, 跳过浇水提醒");
            return;
        }
        Map<Long, Integer> actual = waterRankMap(list);
        if (actual.isEmpty()) {
            DdRuntime.log("提醒", group.name + " 当天日榜无成员数据, 跳过浇水提醒");
            return;
        }
        Map<Long, String> reminders = new LinkedHashMap<>();
        for (DdConfig.Target target : group.targets) {
            if (target == null || target.uid <= 0L || target.plannedWater <= 0) {
                continue;
            }
            Integer water = actual.get(target.uid);
            if ((water == null ? 0 : water) < target.plannedWater) {
                reminders.put(target.uid, displayName(target));
            }
        }
        sendReminderBatch(config, group, reminders, config.remindWaterTemplate,
                "remindWater", config.remindWaterRange);
    }

    /**
     * 应贴不足提醒(简化逻辑):
     * 1) 每个人“应贴别人总数”未达标时, @ TA 并附未贴差额;
     * 2) 别人应贴 TA 的总数为 0(实收 0) 且 TA 当天确实没发消息时, @ TA 提醒发消息。
     */
    private void remindBeShortfall(DdConfig config, DdConfig.Group group, long selfUid) {
        if (selfUid <= 0L) {
            return;
        }
        Map<Long, String> memberNames = new LinkedHashMap<>();
        Map<Long, String> cachedMembers = DdGroupCache.loadMembers(group.cid);
        if (cachedMembers != null) {
            for (Map.Entry<Long, String> entry : cachedMembers.entrySet()) {
                if (entry.getKey() != null && entry.getKey() > 0L) {
                    memberNames.put(entry.getKey(), entry.getValue());
                }
            }
        }
        for (DdConfig.Target target : group.targets) {
            if (target != null && target.uid > 0L && !memberNames.containsKey(target.uid)) {
                memberNames.put(target.uid, displayName(target));
            }
        }
        memberNames.remove(selfUid);
        if (memberNames.isEmpty()) {
            return;
        }
        List<?> messages = adapter.loadMessages(group.cid,
                Math.max(1, config.maxMessagesScan), config.messageHistoryPages);
        messages = filterTodayMessages(messages);
        if (messages.isEmpty()) {
            DdRuntime.log("提醒", group.name + " 无法读取消息, 跳过应贴提醒");
            return;
        }
        Map<Long, int[]> totals = DdEmotionJournal.loadMemberTotals(group.cid,
                config.perUserDailyLimit);
        // 两类提醒分开: 先提醒当天未发消息, 再提醒没给别人贴够
        Map<Long, String> noMessageReminders = new LinkedHashMap<>();
        Map<Long, String> noMessageSuffixes = new LinkedHashMap<>();
        Map<Long, String> shortReminders = new LinkedHashMap<>();
        Map<Long, String> shortSuffixes = new LinkedHashMap<>();
        // 1) 应贴别人总数未达标: @ 本人, 名字后跟差额
        for (DdConfig.Target tb : group.targets) {
            if (tb == null || tb.uid <= 0L || tb.uid == selfUid || tb.energy <= 0) {
                continue;
            }
            int[] total = totals.get(tb.uid);
            int givenAll = total == null ? 0 : total[0];
            if (givenAll >= tb.energy) {
                continue;
            }
            String name = memberNames.containsKey(tb.uid)
                    ? memberNames.get(tb.uid) : displayName(tb);
            int diff = tb.energy - givenAll;
            DdRecord.record("应贴不足", "群[" + group.name + "]成员[" + name + "]应贴"
                            + tb.energy + "g（实贴" + givenAll + "g，差" + diff + "g）",
                    rtGroup(group) + " 用户=" + name + "(" + tb.uid + ")"
                            + " 应贴别人" + tb.energy + "g 实贴" + givenAll + "g 差" + diff + "g");
            shortReminders.put(tb.uid, name);
            shortSuffixes.put(tb.uid, "（差" + diff + "g）");
        }
        // 2) 实收 0 且当天没发消息: @ 提醒 TA 发消息
        for (DdConfig.Target ta : group.targets) {
            if (ta == null || ta.uid <= 0L || ta.uid == selfUid || ta.beEmotionEnergy <= 0) {
                continue;
            }
            int[] total = totals.get(ta.uid);
            int received = total == null ? 0 : total[1];
            if (received > 0 || hasUserMessage(group.cid, messages, ta.uid)) {
                continue;
            }
            String name = memberNames.containsKey(ta.uid)
                    ? memberNames.get(ta.uid) : displayName(ta);
            DdRecord.record("应贴不足", "群[" + group.name + "]成员[" + name + "]实收0g（当天未发消息）",
                    rtGroup(group) + " 用户=" + name + "(" + ta.uid + ")"
                            + " 实收0g 当天未发消息");
            noMessageReminders.put(ta.uid, name);
            noMessageSuffixes.put(ta.uid, "（今天未发消息）");
        }
        // 先发“未发消息”提醒
        if (!noMessageReminders.isEmpty()) {
            DdRuntime.log("提醒", group.name + " 应贴提醒-未发消息 " + noMessageReminders.size()
                    + " 人: " + noMessageReminders.values());
            sendReminderBatch(config, group, noMessageReminders, config.remindBeTemplate,
                    "remindBeNoMsg", config.remindBeRange, noMessageSuffixes, true);
        }
        // 再发“没给别人贴够”提醒, 与上一条分开
        if (!shortReminders.isEmpty()) {
            DdRuntime.log("提醒", group.name + " 应贴提醒-未贴够 " + shortReminders.size()
                    + " 人: " + shortReminders.values());
            sendReminderBatch(config, group, shortReminders, config.remindBeTemplate,
                    "remindBeShort", config.remindBeRange, shortSuffixes, true);
        }
    }

    /**
     * 按“提醒方式”发送提醒: 逐一或统一 @ 指定成员, 并受每人每日提醒次数限制。
     */
    private void sendReminderBatch(DdConfig config, DdConfig.Group group,
                                   Map<Long, String> members, String template,
                                   String counterPrefix, String timeRange) {
        sendReminderBatch(config, group, members, template, counterPrefix, timeRange, null);
    }

    /**
     * 带后缀的提醒: suffixes 为 uid -> 名字后的完整说明, 如“（差16g）”“（今天未发消息）”。
     */
    private void sendReminderBatch(DdConfig config, DdConfig.Group group,
                                   Map<Long, String> members, String template,
                                   String counterPrefix, String timeRange,
                                   Map<Long, String> suffixes) {
        sendReminderBatch(config, group, members, template, counterPrefix, timeRange,
                suffixes, false);
    }

    /**
     * 带后缀的提醒: suffixes 为 uid -> 名字后的完整说明。
     * forceAll=true 时无论提醒方式都合并成一条统一 @。
     */
    private void sendReminderBatch(DdConfig config, DdConfig.Group group,
                                   Map<Long, String> members, String template,
                                   String counterPrefix, String timeRange,
                                   Map<Long, String> suffixes, boolean forceAll) {
        if (members == null || members.isEmpty()) {
            return;
        }
        if (!isReminderTime(timeRange)) {
            DdRuntime.log("提醒", group.name + " 未到提醒时间范围("
                    + timeRange + "), 暂不发送");
            return;
        }
        String safeTemplate = template == null ? "" : template;
        boolean allMode = forceAll || "all".equals(config.noMessageRemindMode);
        Map<Long, String> eligible = new LinkedHashMap<>();
        for (Map.Entry<Long, String> entry : members.entrySet()) {
            String counter = counterPrefix + "|" + group.cid + "|" + entry.getKey();
            String name = entry.getValue() == null ? "" : entry.getValue();
            String debt = suffixes == null ? null : suffixes.get(entry.getKey());
            String text = allMode ? "" : reminderText(safeTemplate, name, debt);
            if (!canRemind(config, group, counter, entry.getKey(), name, text)) {
                continue;
            }
            eligible.put(entry.getKey(), entry.getValue());
        }
        if (eligible.isEmpty()) {
            return;
        }
        if (allMode) {
            // 统一提醒也要逐个 @, 不能只让模板里的第一个名字带 @
            String text = fillMentionTemplate(safeTemplate, mentionNames(eligible, suffixes));
            awaitMessageSendGap(config);
            boolean sent = sendAtVerified(config, group, eligible, text);
            if (sent) {
                for (Long uid : eligible.keySet()) {
                    markReminded(counterPrefix + "|" + group.cid + "|" + uid);
                }
                DdWater.log("发送提醒", "群[" + group.name + "]我统一提醒" + eligible.size() + "人：" + text);
            } else {
                DdRecord.record("提醒失败", "群[" + group.name + "]我统一提醒" + eligible.size() + "人失败");
            }
            return;
        }
        for (Map.Entry<Long, String> entry : eligible.entrySet()) {
            String name = entry.getValue() == null ? "" : entry.getValue();
            String debt = suffixes == null ? null : suffixes.get(entry.getKey());
            String text = reminderText(safeTemplate, name, debt);
            awaitMessageSendGap(config);
            Map<Long, String> atUsers = new LinkedHashMap<>();
            atUsers.put(entry.getKey(), name);
            boolean sent = sendAtVerified(config, group, atUsers, text);
            if (sent) {
                markReminded(counterPrefix + "|" + group.cid + "|" + entry.getKey());
                DdWater.log("发送提醒", "群[" + group.name + "]我提醒成员[" + name + "]：" + text);
            } else {
                DdRecord.record("提醒失败", "群[" + group.name + "]我提醒成员[" + name + "]失败");
            }
        }
    }

    /**
     * 提醒正文: @昵称 后面必须有空格分隔, 否则钉钉不会渲染成可点击的 @。
     * suffix 为名字后的说明(如“（差16g）”); 模板里没有 {name} 时把 @昵称 放到开头。
     */
    private static String reminderText(String template, String name, String suffix) {
        String t = template == null ? "" : template;
        String display = name == null ? "" : name;
        boolean hasSuffix = suffix != null && !suffix.isEmpty();
        if (hasSuffix) {
            // 后缀与昵称之间留空格, 保证 @昵称 可点击
            display = display + " " + suffix;
        }
        int idx = t.indexOf("{name}");
        if (idx < 0) {
            return "@" + display + " " + t;
        }
        if (!hasSuffix) {
            int end = idx + "{name}".length();
            if (end < t.length() && !Character.isWhitespace(t.charAt(end))) {
                display = display + " ";
            }
        }
        return t.replace("{name}", display);
    }

    /** 统一提醒的 @ 昵称列表: 每个成员独立 @, 昵称后可跟说明。 */
    private static String mentionNames(Map<Long, String> members, Map<Long, String> suffixes) {
        StringBuilder names = new StringBuilder();
        for (Map.Entry<Long, String> entry : members.entrySet()) {
            String name = entry.getValue() == null ? "" : entry.getValue();
            if (names.length() > 0) {
                names.append(' ');
            }
            names.append('@').append(name);
            String suffix = suffixes == null ? null : suffixes.get(entry.getKey());
            if (suffix != null && !suffix.isEmpty()) {
                names.append(' ').append(suffix);
            }
        }
        return names.toString();
    }

    /** 把统一提醒的 @昵称列表填进模板, 兼容模板自带或缺少 @ 的情况。 */
    private static String fillMentionTemplate(String template, String mentions) {
        String t = template == null ? "" : template;
        if (t.contains("@{name}")) {
            return t.replace("@{name}", mentions);
        }
        if (t.contains("{name}")) {
            return t.replace("{name}", mentions);
        }
        return mentions + " " + t;
    }

    /**
     * 设置页“立即提醒”: 投递到执行线程, 与正常轮次串行执行。
     */
    public void runBeRemindNowAsync(DdConfig config, String cid) {
        if (config == null || cid == null || cid.isEmpty()) {
            return;
        }
        if (remindExecutor == null || remindExecutor.isShutdown()) {
            remindExecutor = Executors.newSingleThreadExecutor();
        }
        remindExecutor.execute(() -> {
            try {
                DdRuntime.log("应贴提醒", "立即提醒开始处理 cid=" + cid);
                runBeRemindNow(config, cid);
            } catch (Throwable t) {
                Log.printStackTrace(t);
                DdRuntime.log("应贴提醒", "立即提醒异常: " + t.getMessage());
            }
        });
    }

    private void runBeRemindNow(DdConfig config, String cid) {
        if (adapter.getProfile() == null || !adapter.getProfile().supported) {
            return;
        }
        selfUidForRun = adapter.getSelfUid();
        DdConfig.Group group = null;
        for (DdConfig.Group item : config.groups) {
            if (item != null && cid.equals(item.cid)) {
                group = item;
                break;
            }
        }
        if (group == null) {
            DdRuntime.log("应贴提醒", "群不在配置中, 跳过立即提醒 cid=" + cid);
            return;
        }
        // 立即提醒不受时间范围和每日一次限制, 且始终输出明细
        boolean sent = sendBeRemind(config, group, selfUidForRun, true);
        DdRuntime.log("应贴提醒", "立即提醒 群=" + group.name + " sent=" + sent);
    }

    /** 群级应贴提醒: 进入时间范围后每天只提醒一次。 */
    private void remindBeGroup(DdConfig config, DdConfig.Group group, long selfUid) {
        if (!group.beRemindEnabled) {
            return;
        }
        if (group.beRemindMode == null || "none".equals(group.beRemindMode)) {
            return;
        }
        String range = group.beRemindRange == null || group.beRemindRange.trim().isEmpty()
                ? "18:00-23:00" : group.beRemindRange.trim();
        if (!isReminderTime(range)) {
            DdRuntime.log("应贴提醒", group.name + " 未到提醒时间范围(" + range + "), 跳过");
            return;
        }
        String key = "beRemind|" + group.cid;
        if (DdRecord.hasKey(key)) {
            DdRuntime.log("应贴提醒", group.name + " 今天已提醒过, 跳过");
            return;
        }
        if (sendBeRemind(config, group, selfUid, false)) {
            DdRecord.markKey(key);
        }
    }

    /**
     * 发送应贴提醒: 只提醒未贴够的成员; 应收缺口若由可贴消息不足导致, 改为提醒发消息。
     * 返回是否发送成功。
     */
    private boolean sendBeRemind(DdConfig config, DdConfig.Group group, long selfUid,
                                 boolean forceDetail) {
        Map<Long, Integer> messageCounts = countTodayMessages(config, group);
        BeRemindContent content = buildBeRemindContent(config, group, selfUid, messageCounts);
        if (content.count <= 0) {
            DdRuntime.log("应贴提醒", group.name + " 应贴/应收未贴够人数为0, 不发送");
            return false;
        }
        boolean detail = forceDetail || "detail".equals(group.beRemindMode);
        String text;
        if (detail) {
            text = content.detailText;
            String pairDetail = buildPairDetailText(config, group, selfUid);
            if (!pairDetail.isEmpty()) {
                text = text + "\n明细如下：\n" + pairDetail;
            }
        } else {
            text = content.simpleText;
        }
        awaitMessageSendGap(config);
        // 长文案含多个 @ 与括号明细, 不做发送后文本校验, 避免校验不通过触发重复补发
        boolean sent = adapter.sendAtText(group.cid, content.atUsers, text);
        if (sent) {
            DdWater.log("应贴提醒", "群[" + group.name + "]我提醒成员" + content.atUsers.size()
                    + "人：" + text);
        } else {
            DdRecord.record("提醒失败", "群[" + group.name + "]应贴提醒发送失败");
        }
        return sent;
    }

    /** 统计每位成员当天可被贴的消息条数, 用于判断应收缺口是否由消息不足导致。 */
    private Map<Long, Integer> countTodayMessages(DdConfig config, DdConfig.Group group) {
        Map<Long, Integer> counts = new LinkedHashMap<>();
        try {
            List<?> messages = adapter.loadMessages(group.cid,
                Math.max(1, config.maxMessagesScan), config.messageHistoryPages);
            messages = filterTodayMessages(messages);
            for (Object message : messages) {
                if (message == null || !adapter.isUsable(message)) {
                    continue;
                }
                long uid = adapter.senderId(message);
                if (uid <= 0L) {
                    continue;
                }
                Integer count = counts.get(uid);
                counts.put(uid, count == null ? 1 : count + 1);
            }
        } catch (Throwable t) {
            DdRuntime.log("应贴提醒", group.name + " 统计可贴消息失败: " + t.getMessage());
        }
        return counts;
    }

    /**
     * 应贴提醒内容:
     * 明细为“@用户[应贴XXX实贴XXX]，… ；@用户[应收XXX实收XXX]，…”,
     * 应收因消息不足无法贴够时输出“@用户[请发消息让别人贴]”;
     * 简单为“@用户 @用户 还没贴够哦”。
     */
    private BeRemindContent buildBeRemindContent(DdConfig config, DdConfig.Group group,
                                                 long selfUid,
                                                 Map<Long, Integer> messageCounts) {
        BeRemindContent content = new BeRemindContent();
        Map<Long, int[]> totals = DdEmotionJournal.loadMemberTotals(group.cid,
                Math.max(0, config.perUserDailyLimit));
        Map<Long, String> cached = DdGroupCache.loadMembers(group.cid);
        StringBuilder give = new StringBuilder();
        StringBuilder recv = new StringBuilder();
        List<String> simpleNames = new ArrayList<>();
        for (DdConfig.Target target : group.targets) {
            if (target == null || target.uid <= 0L || target.uid == selfUid) {
                continue;
            }
            int[] total = totals.get(target.uid);
            int given = total == null ? 0 : total[0];
            int received = total == null ? 0 : total[1];
            String name = cached == null ? null : cached.get(target.uid);
            if (name == null || name.isEmpty()) {
                name = displayName(target);
            }
            boolean dirty = false;
            if (target.expectGive > 0 && given < target.expectGive) {
                if (give.length() > 0) {
                    give.append('，');
                }
                // @昵称 后必须跟分隔空格, 否则钉钉不会把它识别成可点击的 @
                give.append('@').append(name).append(' ').append("[应贴").append(target.expectGive)
                        .append("实贴").append(given).append(']');
                dirty = true;
            }
            if (target.expectReceive > 0 && received < target.expectReceive) {
                if (recv.length() > 0) {
                    recv.append('，');
                }
                Integer messages = messageCounts == null ? null : messageCounts.get(target.uid);
                int capacity = (messages == null ? 0 : messages) * 99;
                if (capacity < target.expectReceive) {
                    // 每条消息只能被一个人贴一次99g, 消息不够时提醒去发消息
                    recv.append('@').append(name).append(' ').append("[请发消息让别人贴]");
                } else {
                    recv.append('@').append(name).append(' ').append("[应收")
                            .append(target.expectReceive).append("实收").append(received).append(']');
                }
                dirty = true;
            }
            if (dirty) {
                content.count++;
                if (!content.atUsers.containsKey(target.uid)) {
                    content.atUsers.put(target.uid, name);
                    simpleNames.add(name);
                }
            }
        }
        if (content.count <= 0) {
            return content;
        }
        StringBuilder detailText = new StringBuilder(give);
        if (recv.length() > 0) {
            if (detailText.length() > 0) {
                detailText.append('；');
            }
            detailText.append(recv);
        }
        content.detailText = detailText.toString();
        StringBuilder simpleText = new StringBuilder();
        for (String name : simpleNames) {
            if (simpleText.length() > 0) {
                simpleText.append(' ');
            }
            simpleText.append('@').append(name);
        }
        simpleText.append(" 还没贴够哦");
        content.simpleText = simpleText.toString();
        return content;
    }

    /**
     * 应贴与应收总量相等、且都能按每对 99g 完全匹配时, 逐对列出还没贴够的记录。
     * 格式: “张三还没给李四贴够99g”, 每行一条。
     */
    private String buildPairDetailText(DdConfig config, DdConfig.Group group, long selfUid) {
        int totalGive = 0;
        int totalReceive = 0;
        for (DdConfig.Target target : group.targets) {
            if (target == null || target.uid <= 0L) {
                continue;
            }
            totalGive += Math.max(0, target.expectGive);
            totalReceive += Math.max(0, target.expectReceive);
        }
        if (totalGive <= 0 || totalGive != totalReceive || totalGive % 99 != 0) {
            return "";
        }
        Map<Long, int[]> totals = DdEmotionJournal.loadMemberTotals(group.cid,
                Math.max(0, config.perUserDailyLimit));
        Map<Long, String> cached = DdGroupCache.loadMembers(group.cid);
        Map<String, Integer> pairs = new LinkedHashMap<>();
        JSONArray events = DdEmotionJournal.loadGiftEvents(group.cid,
                Math.max(0, config.perUserDailyLimit));
        for (int i = 0; i < events.length(); i++) {
            JSONObject event = events.optJSONObject(i);
            if (event == null) {
                continue;
            }
            long giver = event.optLong("giverUid", 0L);
            long receiver = event.optLong("receiverUid", 0L);
            int energy = event.optInt("energy", 0);
            if (giver <= 0L || receiver <= 0L || energy <= 0) {
                continue;
            }
            String key = giver + "|" + receiver;
            Integer value = pairs.get(key);
            pairs.put(key, value == null ? energy : value + energy);
        }
        StringBuilder lines = new StringBuilder();
        for (DdConfig.Target giverTarget : group.targets) {
            if (giverTarget == null || giverTarget.uid <= 0L || giverTarget.uid == selfUid
                    || giverTarget.expectGive <= 0) {
                continue;
            }
            int[] giverTotal = totals.get(giverTarget.uid);
            int givenTotal = giverTotal == null ? 0 : giverTotal[0];
            if (givenTotal >= giverTarget.expectGive) {
                continue;
            }
            for (DdConfig.Target receiverTarget : group.targets) {
                if (receiverTarget == null || receiverTarget.uid <= 0L
                        || receiverTarget.uid == selfUid
                        || receiverTarget.uid == giverTarget.uid
                        || receiverTarget.expectReceive <= 0) {
                    continue;
                }
                int[] receiverTotal = totals.get(receiverTarget.uid);
                int receivedTotal = receiverTotal == null ? 0 : receiverTotal[1];
                if (receivedTotal >= receiverTarget.expectReceive) {
                    continue;
                }
                Integer actual = pairs.get(giverTarget.uid + "|" + receiverTarget.uid);
                int pairEnergy = actual == null ? 0 : actual;
                if (pairEnergy >= 99) {
                    continue;
                }
                String giverName = cached == null ? null : cached.get(giverTarget.uid);
                if (giverName == null || giverName.isEmpty()) {
                    giverName = displayName(giverTarget);
                }
                String receiverName = cached == null ? null : cached.get(receiverTarget.uid);
                if (receiverName == null || receiverName.isEmpty()) {
                    receiverName = displayName(receiverTarget);
                }
                if (lines.length() > 0) {
                    lines.append('\n');
                }
                lines.append(giverName).append("还没给").append(receiverName)
                        .append("贴够").append(99 - pairEnergy).append('g');
            }
        }
        return lines.toString();
    }

    /** 应贴提醒内容与 @ 成员 */
    private static final class BeRemindContent {
        private String detailText = "";
        private String simpleText = "";
        private final Map<Long, String> atUsers = new LinkedHashMap<>();
        private int count;
    }

    /** 当天消息列表或普通消息累计记录里是否存在该 uid 的消息。 */
    private boolean hasUserMessage(String cid, List<?> messages, long uid) {
        for (Object message : messages) {
            if (message == null) {
                continue;
            }
            if (adapter.senderId(message) == uid && adapter.isUsable(message)) {
                return true;
            }
        }
        return DdEmotionJournal.hasNormalMessage(cid, uid);
    }

    private static String displayName(DdConfig.Target target) {
        if (target == null) {
            return "";
        }
        return target.name == null || target.name.isEmpty()
                ? String.valueOf(target.uid) : target.name;
    }

    /** 依次尝试多个字段名读取 long, 用于兼容日榜不同版本的字段命名。 */
    private static long jsonLong(JSONObject json, String... names) {
        if (json == null) {
            return 0L;
        }
        for (String name : names) {
            long value = json.optLong(name, 0L);
            if (value != 0L) {
                return value;
            }
        }
        return 0L;
    }

    /**
     * @return true 表示检测到公益树掉绑, 需要停止后续群浇水
     */
    private boolean runWatering(DdConfig config, DdConfig.Group group, JSONObject detail) {
        Integer specialTarget = config.specialWaterList.get(group.cid);
        if (specialTarget != null && specialTarget > 0) {
            // 专列浇水优先: 按累计总水量目标浇, 单日上限 500g, 跨天累计直到目标
            return runWateringInternal(config, group, detail, specialTarget, specialTarget, true);
        }
        Integer dailyTarget = config.cooperateWaterList.get(group.cid);
        Integer totalLimit = config.cooperateWaterTotalLimitList.get(group.cid);
        // 配置了日浇水列表时, 只浇列表中的群
        if (config.cooperateWaterList.isEmpty()) {
            DdRuntime.log("浇水", group.name + " 未配置日浇水量列表, 跳过");
            return false;
        }
        if (dailyTarget == null || dailyTarget <= 0) {
            DdRuntime.log("浇水", group.name + " 不在日浇水列表, 跳过");
            return false;
        }
        return runWateringInternal(config, group, detail, dailyTarget, totalLimit, false);
    }

    /**
     * 浇水主体: 普通日浇水与专列浇水共用。
     *
     * @param dailyTarget 今日目标; 专列时为累计总水量目标
     * @param totalLimit  累计总水量上限, null/0 表示不限
     * @param special     是否专列浇水(单日上限 500g)
     */
    private boolean runWateringInternal(DdConfig config, DdConfig.Group group, JSONObject detail,
                                        int dailyTarget, Integer totalLimit, boolean special) {
        String tag = special ? "专列浇水" : "浇水";
        String act = special ? "专列浇水" : "公益浇水";
        String successAct = special ? "专列浇水" : "浇水成功";
        if (special) {
            DdRuntime.log(tag, group.name + " 开始: 累计目标=" + dailyTarget + "g 单日上限="
                    + MAX_WATERING_PER_CALL + "g");
        } else {
            DdRuntime.log(tag, group.name + " 开始: 日目标=" + dailyTarget
                    + (totalLimit != null && totalLimit > 0 ? " 总上限=" + totalLimit + "g" : " 总上限=不限"));
        }
        long cooperateId = lwpClient.getCooperateId(detail);
        String status = lwpClient.getCooperateStatus(detail);
        String bizType = lwpClient.getCooperateBizType(detail);
        if (cooperateId <= 0L) {
            DdRecord.record("公益浇水", "群[" + group.name + "]未查询到合种",
                    rtGroup(group) + " 未查询到合种 cooperateId");
            return false;
        }
        if (!status.isEmpty() && !"NORMAL".equalsIgnoreCase(status)) {
            DdRecord.record("公益浇水", "群[" + group.name + "]合种状态异常[" + status + "]，跳过",
                    rtGroup(group) + " 合种状态异常(" + status + "), 跳过");
            return false;
        }
        // 日榜/总榜已在 detectWaterRank 中刷新并汇总
        long remainEnergy = lwpClient.getRemainEnergy(detail);
        if (remainEnergy >= 0L) {
            DdRuntime.log("浇水", group.name + " 水池剩余总能量=" + remainEnergy + "g");
        }
        // 每次都以服务端今日已浇数为准, 不依赖本地记录
        long serverUsed = lwpClient.queryDailyTotalEnergy(group.cid, cooperateId, bizType);
        if (serverUsed < 0L) {
            DdRecord.record("公益浇水", "群[" + group.name + "]今日已浇查询失败，跳过",
                    rtGroup(group) + " 今日已浇查询失败, 本次跳过");
            return false;
        }
        int usedToday = (int) Math.min(Integer.MAX_VALUE, serverUsed);
        if (special && usedToday >= MAX_WATERING_PER_CALL) {
            DdWater.log(act, "群[" + group.name + "]专列今日已达单日上限（" + usedToday
                            + "/" + MAX_WATERING_PER_CALL + "g）",
                    rtGroup(group) + " 专列今日已达单日上限(" + usedToday + "/"
                            + MAX_WATERING_PER_CALL + "g)");
            return false;
        }
        if (usedToday >= dailyTarget) {
            DdRecord.record("公益浇水", "群[" + group.name + "]今日目标已完成（" + usedToday
                            + "/" + dailyTarget + "）",
                    rtGroup(group) + " 今日目标已完成(" + usedToday + "/" + dailyTarget + ")");
            return false;
        }
        DdRuntime.log("浇水", group.name + " cooperateId=" + cooperateId + " status=" + status
                + " bizType=" + bizType + " 服务端今日已浇=" + usedToday + "/" + dailyTarget);
        long remainingTotal = Long.MAX_VALUE;
        if (totalLimit != null && totalLimit > 0) {
            // 服务端个人累计总水量为准, 查询失败则跳过
            long usedTotal = lwpClient.queryPersonalTotalEnergy(group.cid, cooperateId, bizType);
            if (usedTotal < 0L) {
                DdRecord.record("公益浇水", "群[" + group.name + "]累计总水量查询失败，跳过",
                        rtGroup(group) + " 累计总水量查询失败, 本次跳过");
                return false;
            }
            remainingTotal = totalLimit - usedTotal;
            if (remainingTotal <= 0L) {
                DdRecord.record("公益浇水", "群[" + group.name + "]已达总水量上限（" + usedTotal
                                + "/" + totalLimit + "）",
                        rtGroup(group) + " 已达总水量上限(" + usedTotal + "/" + totalLimit + ")");
                return false;
            }
        }
        if (config.waterContinueOver200) {
            // 超200人继续浇水: 跳过 canUserWatering 检查直接浇水
            DdRuntime.log(tag, group.name + " 已开启超200人继续浇水, 跳过 canUserWatering 检查");
        } else if (canWaterConfirmedToday(group.cid)) {
            // 当天已确认过可浇水, 省掉一次服务端检查
            DdRuntime.log(tag, group.name + " 今日已确认可浇水, 跳过 canUserWatering 查询");
        } else {
            Boolean can = lwpClient.canUserWatering(group.cid, cooperateId, bizType);
            DdRuntime.log(tag, group.name + " canUserWatering=" + can);
            if (Boolean.FALSE.equals(can)) {
                DdRecord.record(act, "群[" + group.name + "]当前不可浇水",
                        rtGroup(group) + " 当前不可浇水(canUserWatering=false)");
                return false;
            }
            if (Boolean.TRUE.equals(can)) {
                canWaterOkAt.put(group.cid, System.currentTimeMillis());
            }
        }
        long amount = dailyTarget - usedToday;
        if (remainingTotal < amount) {
            amount = remainingTotal;
        }
        long dayLimit = Math.max(findLong(detail, "waterDayLimit"), findLong(detail, "dayWaterLimit"));
        if (dayLimit > 0L && dayLimit < amount) {
            amount = dayLimit;
        }
        // 钉钉公益树单次浇水上限 500g, 超出部分留到下次执行
        if (amount > MAX_WATERING_PER_CALL) {
            amount = MAX_WATERING_PER_CALL;
        }
        if (special) {
            // 专列浇水单日上限 500g, 超出部分第二天继续
            long dayRemain = MAX_WATERING_PER_CALL - usedToday;
            if (dayRemain < amount) {
                amount = dayRemain;
            }
        }
        // 最低单次浇水量: 优先取合种详情 feature.leastWateringEnergy(真实响应字段),
        // 可用能量接口返回的值再兜底覆盖
        long least = findLong(detail, "leastWateringEnergy");
        long available = -1L;
        long balance = -1L;
        long[] availability = lwpClient.queryWateringAvailability(group.cid, cooperateId, bizType);
        available = availability[0];
        balance = availability[1];
        if (availability[2] > least) {
            least = availability[2];
        }
        DdRuntime.log("浇水", group.name + " 可用=" + available
                + " 余额=" + balance + " 最低=" + least);
        if (least > 0L && amount < least) {
            DdRecord.record("公益浇水", "群[" + group.name + "]低于最低浇水量（" + amount
                            + "<" + least + "）",
                    rtGroup(group) + " 低于最低浇水量(" + amount + "<" + least + ")");
            return false;
        }
        if (available < 0L) {
            // 可用能量接口未真实抓包验证, 字段解析失败时按配置水量继续, 由服务端校验
            DdRecord.record("公益浇水", "群[" + group.name + "]可用能量未解析，按配置继续",
                    rtGroup(group) + " 可用能量未解析, 按配置水量继续(服务端校验)");
        } else {
            if (balance >= 0L && amount > balance) {
                DdRecord.record("公益浇水", "群[" + group.name + "]能量不足（需" + amount
                                + "，余" + balance + "）",
                        rtGroup(group) + " 能量不足(需要" + amount + ", 余额" + balance + ")");
                return false;
            }
            if (available == 0L) {
                DdRecord.record("公益浇水", "群[" + group.name + "]可用能量为0，停止",
                        rtGroup(group) + " 可用能量为 0, 停止");
                return false;
            }
            if (available > 0L && available < amount) {
                amount = available;
            }
        }
        DdRuntime.log("浇水", group.name + " 计算: 目标差=" + (dailyTarget - usedToday)
                + " 总剩余=" + (remainingTotal == Long.MAX_VALUE ? "不限" : remainingTotal + "g")
                + " 日限=" + (dayLimit > 0L ? dayLimit + "g" : "不限")
                + " 可用=" + available + " 余额=" + balance + " 最低=" + least
                + " → 本次=" + amount + "g");
        if (amount < 10L) {
            DdRecord.record("公益浇水", "群[" + group.name + "]计算水量低于10g（" + amount + "），跳过",
                    rtGroup(group) + " 计算水量低于 10g(" + amount + "), 跳过");
            return false;
        }
        DdRuntime.log("浇水", group.name + " 请求浇水 cid=" + group.cid
                + " cooperateId=" + cooperateId + " energy=" + amount);
        JSONObject response = waterWithRetry(config.retry, group.cid, cooperateId, (int) amount, bizType, usedToday);
        if (response == null || !response.optBoolean("success", true)) {
            // 失败补偿: 超时或回包失败时服务端可能已实际到账, 以服务端今日已浇量增量为准确认并补记统计
            if (reconcileWateringByServer(group, cooperateId, bizType, usedToday, dailyTarget, successAct) > 0L) {
                return false;
            }
            if (response == null) {
                DdRecord.record("浇水失败", "群[" + group.name + "]我浇水失败（无响应）",
                        rtGroup(group) + " 无响应");
            } else {
                DdWater.log("浇水失败", "群[" + group.name + "]我浇水失败（"
                                + response.optString("errorMsg", response.toString()) + "）",
                        rtGroup(group) + " " + response.optString("errorMsg", response.toString()));
            }
            return false;
        }
        long wateringId = lwpClient.parseWateringId(response);
        if (wateringId <= 0L) {
            if (reconcileWateringByServer(group, cooperateId, bizType, usedToday, dailyTarget, successAct) > 0L) {
                return false;
            }
            Long beforeZero = todayWaterEnergyByGroup.get(group.cid);
            todayWaterEnergyByGroup.put(group.cid, (beforeZero == null ? 0L : beforeZero) + amount);
            DdRuntime.log("浇水", group.name + " 未返回 wateringId, 跳过结果校验");
            if (special) {
                DdWater.log(successAct, "群[" + group.name + "]我浇水" + amount + "g（"
                                + (usedToday + amount) + "/" + dailyTarget + "g）校验未确认",
                        rtGroup(group) + " cooperateId=" + cooperateId + " 本次=" + amount
                                + " 今日=" + (usedToday + amount) + "/" + dailyTarget
                                + " 校验=未收到wateringId");
            } else {
                DdRecord.record(successAct, "群[" + group.name + "]我浇水" + amount + "g（"
                                + (usedToday + amount) + "/" + dailyTarget + "g）校验未确认",
                        rtGroup(group) + " cooperateId=" + cooperateId + " 本次=" + amount
                                + " 今日=" + (usedToday + amount) + "/" + dailyTarget
                                + " 校验=未收到wateringId");
            }
            return false;
        }
        int verify = lwpClient.verifyWatering(wateringId, group.cid, cooperateId, bizType);
        if (verify < 0) {
            // 掉绑前补查一次服务端今日已浇量, 若本次实际已到账仍要补记统计, 避免漏记
            reconcileWateringByServer(group, cooperateId, bizType, usedToday, dailyTarget, successAct);
            DdRecord.record("浇水掉绑", "群[" + group.name + "]我浇水校验掉绑，停止后续群",
                    rtGroup(group) + " wateringId=" + wateringId
                            + " 校验返回 AUTH_CANCEL_ALIPAY, 停止后续群");
            return true;
        }
        // 请求成功且未掉绑, 按本次浇水量计入钉钉侧公益林统计, 并累加合种今日总浇水能量
        // (贴贴汇总前的统计同步反映最新值)
        Long waterBefore = todayWaterEnergyByGroup.get(group.cid);
        todayWaterEnergyByGroup.put(group.cid, (waterBefore == null ? 0L : waterBefore) + amount);
        DdStatistics.addWatering((int) amount);
        waterSentInRun++;
        if (verify > 0) {
            String nick = selfNick();
            String nickSuffix = nick.isEmpty() ? "" : "#[" + nick + "]";
            DdWater.log(successAct, "群[" + group.name + "]我浇水" + amount + "g（"
                            + (usedToday + amount) + "/" + dailyTarget + "g）校验成功" + nickSuffix,
                    rtGroup(group) + " cooperateId=" + cooperateId + " wateringId=" + wateringId
                            + " 本次=" + amount
                            + " 今日=" + (usedToday + amount) + "/" + dailyTarget
                            + " 校验=成功");
        } else {
            if (special) {
                DdWater.log(successAct, "群[" + group.name + "]我浇水" + amount + "g（"
                                + (usedToday + amount) + "/" + dailyTarget + "g）校验未确认",
                        rtGroup(group) + " cooperateId=" + cooperateId + " wateringId=" + wateringId
                                + " 本次=" + amount
                                + " 今日=" + (usedToday + amount) + "/" + dailyTarget
                                + " 校验=未确认");
            } else {
                DdRecord.record(successAct, "群[" + group.name + "]我浇水" + amount + "g（"
                                + (usedToday + amount) + "/" + dailyTarget + "g）校验未确认",
                        rtGroup(group) + " cooperateId=" + cooperateId + " wateringId=" + wateringId
                                + " 本次=" + amount
                                + " 今日=" + (usedToday + amount) + "/" + dailyTarget
                                + " 校验=未确认");
            }
        }
        if (config.waterMuteGroup) {
            // 群消息免打扰: 浇水成功后对该群开启消息免打扰, 仅在原本接收提醒、本次改为免打扰时提醒一次
            Boolean notifyEnabled = adapter.isConversationNotificationEnabled(group.cid);
            boolean muted = adapter.setConversationNotificationOff(group.cid, true);
            if (muted && !Boolean.FALSE.equals(notifyEnabled)) {
                DdWater.log("群免打扰", "群[" + group.name + "]已设置消息免打扰",
                        rtGroup(group) + " 已设置消息免打扰");
            }
        }
        Long knownDaily = todayWaterEnergyByGroup.get(group.cid);
        long daily;
        if (knownDaily != null && knownDaily > 0L) {
            // 复用日榜汇总(浇水成功后已累加本次), 省掉一次服务端总水量查询
            daily = knownDaily;
            DdRuntime.log("浇水", group.name + " 今日总浇水量复用日榜=" + daily + "g");
        } else {
            daily = lwpClient.queryDailyTotalEnergy(group.cid, cooperateId, bizType);
        }
        DdRecord.record("浇水日榜", "群[" + group.name + "]今日总浇水量"
                        + (daily >= 0L ? daily + "g" : "查询失败"),
                rtGroup(group) + " 今日总浇水量=" + (daily >= 0L ? daily + "g" : "查询失败"));
        return false;
    }

    /**
     * 专列浇水链: 遍历专列列表, 每群按累计目标浇水, 并检测置顶消息中的新群链接,
     * 加入新群后按同一目标浇水并继续检测其置顶, 直到没有新群链接为止。
     */
    private void runSpecialWateringChain(DdConfig config, Set<String> visited) {
        if (!config.wateringEnabled || config.specialWaterList.isEmpty()) {
            return;
        }
        DdRuntime.log("专列浇水", "开始 专列群=" + config.specialWaterList.size() + " 个");
        boolean stopped = false;
        for (Map.Entry<String, Integer> entry : config.specialWaterList.entrySet()) {
            String cid = entry.getKey();
            Integer target = entry.getValue();
            if (cid == null || cid.isEmpty() || target == null || target <= 0) {
                continue;
            }
            if (processSpecialGroup(config, cid, target, visited, 0)) {
                DdRuntime.log("专列浇水", "检测到公益树掉绑, 已停止后续专列浇水");
                stopped = true;
                break;
            }
        }
        DdWater.log("专列完成", "专列浇水" + (stopped ? "中止" : "完成") + " 群=" + visited.size()
                        + " 新加群=" + specialJoinedInRun,
                "专列浇水" + (stopped ? "中止" : "完成") + " 群=" + visited.size()
                        + " 新加群=" + specialJoinedInRun);
    }

    /**
     * 递归处理单个专列群: 浇水 -> 扫描置顶链接 -> 入群 -> 递归。
     *
     * @return true 表示检测到掉绑, 需要停止后续专列浇水
     */
    private boolean processSpecialGroup(DdConfig config, String cid, int target,
                                        Set<String> visited, int depth) {
        if (cid == null || cid.isEmpty() || !visited.add(cid)) {
            return false;
        }
        DdConfig.Group group = specialGroup(cid);
        int maxDepth = config.specialMaxDepth > 0 ? config.specialMaxDepth : 5;
        int maxJoin = config.specialMaxJoin > 0 ? config.specialMaxJoin : 10;
        try {
            JSONObject detail = detectWaterRank(config, group);
            if (detail != null && runWateringInternal(config, group, detail, target, target, true)) {
                return true;
            }
        } catch (Throwable t) {
            DdRuntime.log("专列浇水", group.name + " 浇水异常: " + t);
        }
        if (depth >= maxDepth) {
            return false;
        }
        List<?> pinned;
        try {
            pinned = adapter.loadPinnedMessages(cid, SPECIAL_PINNED_SCAN);
        } catch (Throwable t) {
            DdRuntime.log("专列浇水", group.name + " 读取置顶消息异常: " + t);
            return false;
        }
        if (pinned == null || pinned.isEmpty()) {
            return false;
        }
        for (Object message : pinned) {
            String text = adapter.messageText(message);
            for (String url : extractSpecialLinks(text)) {
                if (specialJoinedInRun >= maxJoin) {
                    DdRuntime.log("专列浇水", "本次新加群已达上限 " + maxJoin + " 个, 停止加群");
                    return false;
                }
                String linkCid = firstQueryValue(url, "cid", "conversationId", "chatId");
                String code = firstQueryValue(url, "code", "ticket");
                if (linkCid.isEmpty()) {
                    DdWater.log("专列链接", "群[" + group.name + "]置顶链接未带群ID，跳过：" + url,
                            rtGroup(group) + " 置顶链接未带群ID, 跳过 url=" + url);
                    continue;
                }
                if (visited.contains(linkCid)) {
                    continue;
                }
                boolean already = DdGroupCache.loadGroups().containsKey(linkCid);
                if (!already) {
                    if (!adapter.joinGroupByInvite(linkCid, code)) {
                        DdWater.log("专列加群", "群[" + group.name + "]加入新群失败：" + linkCid,
                                rtGroup(group) + " 加入新群失败 cid=" + linkCid + " code=" + code);
                        continue;
                    }
                    specialJoinedInRun++;
                    String joinedName = adapter.conversationName(linkCid);
                    cacheSpecialGroup(linkCid, joinedName);
                    DdWater.log("专列加群", "群[" + group.name + "]加入新群["
                                    + (joinedName.isEmpty() ? linkCid : joinedName) + "]",
                            rtGroup(group) + " 加入新群 cid=" + linkCid);
                }
                if (processSpecialGroup(config, linkCid, target, visited, depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 专列群对象: 只带 cid 与展示名。 */
    private DdConfig.Group specialGroup(String cid) {
        DdConfig.Group group = new DdConfig.Group();
        group.cid = cid;
        String name = DdGroupCache.groupName(cid);
        group.name = name == null || name.isEmpty() ? cid : name;
        group.enabled = true;
        return group;
    }

    /** 新加群写入群缓存, 便于后续运行与设置页展示。 */
    private void cacheSpecialGroup(String cid, String name) {
        if (cid == null || cid.isEmpty()) {
            return;
        }
        Map<String, String> groups = DdGroupCache.loadGroups();
        groups.put(cid, name == null || name.isEmpty() ? cid : name);
        DdGroupCache.saveGroups(groups);
    }

    /** 从消息文本提取所有群链接。 */
    private static List<String> extractSpecialLinks(String text) {
        List<String> links = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return links;
        }
        Matcher matcher = SPECIAL_LINK_PATTERN.matcher(text);
        while (matcher.find()) {
            String url = matcher.group();
            if (url != null && !url.isEmpty()) {
                links.add(url);
            }
        }
        return links;
    }

    /** 取链接查询参数值, 取不到返回空串。 */
    private static String firstQueryValue(String url, String... keys) {
        if (url == null || url.isEmpty()) {
            return "";
        }
        try {
            Uri uri = Uri.parse(url);
            for (String key : keys) {
                String value = uri.getQueryParameter(key);
                if (value != null && !value.isEmpty()) {
                    return value;
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** 当前登录账号昵称(water 日志末尾展示), 取不到返回空串。 */
    private String selfNick() {
        String nick = DdAccount.load().optString("nick", "");
        if (nick == null || nick.trim().isEmpty()) {
            nick = adapter.getNickByUid(selfUidForRun);
        }
        if (nick == null || nick.trim().isEmpty()) {
            nick = adapter.getCurrentProfileNick();
        }
        return nick == null ? "" : nick.trim();
    }

    private JSONObject waterWithRetry(int retry, String cid, long cooperateId, int energy, String bizType,
                                      long baselineUsed) {
        JSONObject response = null;
        int attempts = Math.max(0, retry) + 1;
        for (int i = 0; i < attempts; i++) {
            if (i > 0) {
                DdRuntime.log("浇水", "重试浇水 第 " + (i + 1) + "/" + attempts + " 次");
            }
            response = lwpClient.water(cid, cooperateId, energy, bizType);
            if (response != null && response.optBoolean("success", true)) {
                return response;
            }
            if (i < attempts - 1) {
                // 重试前先查服务端今日已浇量: 上一次请求实际已到账时不能再浇, 避免重复浇水
                long afterUsed = lwpClient.queryDailyTotalEnergy(cid, cooperateId, bizType);
                if (afterUsed > baselineUsed) {
                    DdRuntime.log("浇水", "上次请求失败但服务端今日已浇已增加 " + (afterUsed - baselineUsed)
                            + "g(基准" + baselineUsed + "→" + afterUsed + "), 停止重试避免重复浇水");
                    return response;
                }
                DdRuntime.log("等待", "浇水失败重试间隔 1000ms");
                sleep(1000);
            }
        }
        DdRuntime.log("浇水", "浇水请求全部失败, 共 " + attempts + " 次");
        return response;
    }

    /**
     * 浇水返回失败/未确认/掉绑时补查服务端今日已浇量, 若较浇水前有增量则按增量补记统计与成功日志。
     *
     * @return 补查到的实际到账能量, 未到账或查询失败返回 0
     */
    private long reconcileWateringByServer(DdConfig.Group group, long cooperateId, String bizType,
                                           long baselineUsed, int dailyTarget, String successAct) {
        long afterUsed = lwpClient.queryDailyTotalEnergy(group.cid, cooperateId, bizType);
        if (afterUsed < 0L || afterUsed <= baselineUsed) {
            return 0L;
        }
        long applied = afterUsed - baselineUsed;
        DdStatistics.addWatering((int) applied);
        waterSentInRun++;
        Long before = todayWaterEnergyByGroup.get(group.cid);
        todayWaterEnergyByGroup.put(group.cid, (before == null ? 0L : before) + applied);
        String nick = selfNick();
        String nickSuffix = nick.isEmpty() ? "" : "#[" + nick + "]";
        DdWater.log(successAct, "群[" + group.name + "]我浇水" + applied + "g（"
                        + afterUsed + "/" + dailyTarget + "g）校验=服务端补查确认" + nickSuffix,
                rtGroup(group) + " cooperateId=" + cooperateId + " 本次=" + applied
                        + " 今日=" + afterUsed + "/" + dailyTarget
                        + " 校验=服务端补查确认");
        return applied;
    }

    /**
     * 在响应 JSON 里递归查找指定 key 的 long 值(浇水/合种返回结构层级不固定)。
     */
    private static long findLong(JSONObject object, String key) {
        if (object == null) {
            return 0L;
        }
        if (object.has(key)) {
            long value = object.optLong(key, 0L);
            if (value > 0L) {
                return value;
            }
        }
        JSONArray names = object.names();
        if (names == null) {
            return 0L;
        }
        for (int i = 0; i < names.length(); i++) {
            String name = names.optString(i);
            Object value = object.opt(name);
            if (value instanceof JSONObject) {
                long found = findLong((JSONObject) value, key);
                if (found > 0L) {
                    return found;
                }
            } else if (value instanceof JSONArray) {
                JSONArray array = (JSONArray) value;
                for (int j = 0; j < array.length(); j++) {
                    JSONObject child = array.optJSONObject(j);
                    long found = findLong(child, key);
                    if (found > 0L) {
                        return found;
                    }
                }
            }
        }
        return 0L;
    }

    /** 有实际贴贴/浇水的群之间固定等待指定秒数, 0 表示不等待。 */
    private void sleepGroupInterval(int seconds) {
        long millis = Math.max(0, seconds) * 1000L;
        if (millis <= 0L) {
            return;
        }
        DdRuntime.log("等待", "群间隔 " + millis + "ms");
        sleep(millis);
    }

    /** 当前时间是否落在提醒时间范围内。 */
    private boolean isReminderTime(String timeRange) {
        return isWithinTimeWindow(timeRange);
    }

    /** 控制所有文本/@消息之间的最小发送间隔。 */
    private void awaitMessageSendGap(DdConfig config) {
        int interval = Math.max(0, config.messageSendIntervalSeconds);
        if (interval <= 0) {
            lastMessageSendAt = System.currentTimeMillis();
            return;
        }
        long gap = interval * 1000L;
        long now = System.currentTimeMillis();
        if (lastMessageSendAt > 0L) {
            long wait = lastMessageSendAt + gap - now;
            if (wait > 0L) {
                sleep(wait);
            }
        }
        lastMessageSendAt = System.currentTimeMillis();
    }

    /**
     * 发送 @ 提醒并校验是否真正出现在群里; 未出现时改用普通文本补发一次。
     * 返回 true 表示群内已能看到该文本。
     */
    private boolean sendAtVerified(DdConfig config, DdConfig.Group group,
                                   Map<Long, String> atUsers, String text) {
        long before = System.currentTimeMillis();
        boolean sent = adapter.sendAtText(group.cid, atUsers, text);
        if (selfUidForRun <= 0L) {
            return sent;
        }
        if (waitForSelfTextAfter(config, group, before, text, atUsers)) {
            return true;
        }
        DdRuntime.log("提醒", group.name + " @消息未出现在群里, 改用普通文本补发: " + text);
        adapter.sendText(group.cid, text);
        return waitForSelfTextAfter(config, group, before, text, atUsers);
    }

    /** 轮询群内自己发送的消息, 只认发送时间之后且包含目标成员的消息。 */
    private boolean waitForSelfTextAfter(DdConfig config, DdConfig.Group group, long since,
                                         String text, Map<Long, String> atUsers) {
        String content = reminderContent(text);
        String targetName = null;
        Long targetUid = null;
        if (atUsers != null && atUsers.size() == 1) {
            Map.Entry<Long, String> entry = atUsers.entrySet().iterator().next();
            targetUid = entry.getKey();
            targetName = entry.getValue();
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            if (selfMessageExistsAfter(config, group, selfUidForRun, since,
                    content, targetName, targetUid)) {
                return true;
            }
            if (attempt < 1) {
                sleep(1000);
            }
        }
        return false;
    }

    /** 群内是否存在发送时间之后、正文匹配且提及目标成员的消息。 */
    private boolean selfMessageExistsAfter(DdConfig config, DdConfig.Group group, long selfUid,
                                           long since, String content,
                                           String targetName, Long targetUid) {
        if (selfUid <= 0L || content == null || content.isEmpty()) {
            return false;
        }
        try {
            int limit = Math.max(1, config.maxMessagesScan);
            List<?> messages = adapter.loadMessages(group.cid, limit, config.messageHistoryPages);
            messages = filterTodayMessages(messages);
            for (Object message : messages) {
                if (message == null || adapter.senderId(message) != selfUid) {
                    continue;
                }
                long created = adapter.createdTime(message);
                if (created <= 0L || created + 1000L < since) {
                    continue;
                }
                String body = adapter.messageText(message);
                if (body.isEmpty() || !body.contains(content)) {
                    continue;
                }
                if (targetName == null && targetUid == null) {
                    return true;
                }
                if ((targetName != null && !targetName.isEmpty() && body.contains(targetName))
                        || (targetUid != null && body.contains(String.valueOf(targetUid)))) {
                    return true;
                }
            }
        } catch (Throwable t) {
            DdRuntime.log("提醒", group.name + "(" + group.cid + ") 校验群消息失败: " + t);
        }
        return false;
    }

    /** 去掉提醒文本开头的 @昵称 占位, 只保留正文用于群内校验。 */
    private String reminderContent(String text) {
        String content = text == null ? "" : text.trim();
        while (content.startsWith("@")) {
            int space = content.indexOf(' ');
            if (space <= 0) {
                break;
            }
            content = content.substring(space + 1).trim();
        }
        if (content.isEmpty()) {
            return text == null ? "" : text;
        }
        return content;
    }

    /** 检查提醒次数上限与提醒间隔; 间隔仅在次数上限大于 1 时生效。 */
    private boolean canRemind(DdConfig config, DdConfig.Group group, String counter,
                              long uid, String name, String text) {
        if (config.noMessageMaxPerUserPerDay > 0
                && DdRecord.count(counter) >= config.noMessageMaxPerUserPerDay) {
            // 达到上限时核对“上次发送时间之后”是否真的出现了该成员的提醒
            long last = DdRecord.time(counter);
            boolean exists = last > 0L && text != null && !text.isEmpty()
                    && selfMessageExistsAfter(config, group, selfUidForRun, last - 1000L,
                            reminderContent(text), name, uid);
            if (exists) {
                DdRecord.record("提醒跳过", "群[" + group.name + "]成员[" + name + "]达到每日上限，跳过");
                return false;
            }
            DdRecord.record("提醒补发", "群[" + group.name + "]成员[" + name
                    + "]达到上限但群内无记录，补发");
        }
        if (config.noMessageMaxPerUserPerDay > 1 && config.remindIntervalMinutes > 0) {
            long last = DdRecord.time(counter);
            if (last > 0L && System.currentTimeMillis() - last
                    < config.remindIntervalMinutes * 60000L) {
                DdRecord.record("提醒跳过", "群[" + group.name + "]成员[" + name + "]未到提醒间隔，跳过");
                return false;
            }
        }
        return true;
    }

    /** 记录一次提醒: 计数加一并记下发送时间。 */
    private void markReminded(String counter) {
        DdRecord.increment(counter);
        DdRecord.markTime(counter, System.currentTimeMillis());
    }

    /** runtime 日志里的群标识: 群名+群ID。 */
    private static String rtGroup(DdConfig.Group group) {
        return group.name + "(" + group.cid + ")";
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
