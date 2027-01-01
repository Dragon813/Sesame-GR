package io.github.Dragon813.sesame.dingtalk.emotion;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.Dragon813.sesame.dingtalk.account.DdAccount;
import io.github.Dragon813.sesame.dingtalk.cache.DdGroupCache;
import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.dingtalk.config.DdConfigV2;
import io.github.Dragon813.sesame.dingtalk.host.DdHostAdapter;
import io.github.Dragon813.sesame.dingtalk.log.DdRecord;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.dingtalk.task.DdLwpClient;
import io.github.Dragon813.sesame.dingtalk.water.DdStatistics;
import io.github.Dragon813.sesame.dingtalk.water.DdWater;
import io.github.Dragon813.sesame.util.FileUtil;

/**
 * 贴贴消息与浇水排行的按群持久化记录。
 *
 * <p>贴贴: emotion_messages/&lt;cid&gt;_yyyy-MM-dd.txt, 每行一条 JSON,
 * 保存当天全部贴贴消息, 每条记录发送者、原始 interaction 和贴贴事件。
 * 每条消息每个用户只记录一次有效能量(first=true), 后续换档位记 first=false,
 * 同档位重复贴视为取消, 不更新记录; 统计只使用 first=true 的事件。</p>
 *
 * <p>浇水: sesame/water_rank_total.json 汇总所有群最新总榜,
 * sesame/log/water_rank.yyyy-MM-dd.json 汇总所有群当天日榜。</p>
 */
public final class DdEmotionJournal {

    private DdEmotionJournal() {
    }

    /** 服务端下发“暂时无法使用能量表情”后置位, 本次执行不再继续给别人贴贴 */
    private static volatile boolean emotionBlocked;

    private static volatile String emotionBlockText = "";

    /** 同一消息的贴手明细核对间隔, 避免每轮扫描都重复请求。 */
    private static final long RECONCILE_INTERVAL_MS = 10 * 60 * 1000L;

    /** 单次扫描最多核对的消息条数, 防止 LWP 请求过多拖慢任务。 */
    private static final int MAX_RECONCILE_PER_SCAN = 20;

    /** 样本档位已核实时, 仍按该间隔用统计刷新一次, 发现新档位或手动贴。 */
    private static final long STATS_DISCOVERY_INTERVAL_MS = 30 * 60 * 1000L;

    /** 单次扫描最多做几次“只刷新统计”的发现请求, 避免占满查漏预算。 */
    private static final int MAX_STATS_DISCOVERY_PER_SCAN = 5;

    /** 查漏相邻请求的间隔, 避免连续请求超时或触发风控。 */
    private static final long RECONCILE_REQUEST_GAP_MS = 300L;

    /** 单轮补昵称最多收集的 uid 数, 控制批量显示名查询的规模。 */
    private static final int MAX_NAME_LOOKUP = 500;

    /** 贴贴日志去重 key 前缀: 发送确认/实时回调/扫描补录/status 双轨重复触发时同一事件只输出一次 */
    private static final String LOG_GATE_PREFIX = "emoGiftLog|";

    private static final Map<String, Long> RECONCILED_AT = new ConcurrentHashMap<>();

    /**
     * 贴贴动作时间: 观察时先记 updatedAt, 查漏拿到服务端精确时间后直接更新 updatedAt。
     */
    public static long giverTime(JSONObject event) {
        return event == null ? 0L : event.optLong("updatedAt", 0L);
    }

    /** 贴贴事件是否发生在当天: 按 giverTime(updatedAt) 判断。 */
    static boolean isTodayGift(JSONObject event) {
        long time = giverTime(event);
        return time > 0L && isToday(time);
    }

    public static boolean isEmotionBlocked() {
        return emotionBlocked;
    }

    /** 每轮任务开始时重置, "本次执行"只受本轮收到的限制提示影响 */
    public static synchronized void resetEmotionBlocked() {
        emotionBlocked = false;
        emotionBlockText = "";
    }

    /** 是否命中服务端能量表情限制提示。 */
    private static boolean isEmotionBlockedText(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        return (text.contains("暂时无法使用") && text.contains("能量表情"))
                || text.contains("能量赠送失败");
    }

    /** 只把最近收到的提示视为本次执行限制, 避免旧提示让当天后续执行永久停贴 */
    private static final long BLOCK_RECENT_MS = 10 * 60 * 1000L;

    /**
     * 检测服务端能量表情限制提示: 命中后置位并写一条 water 日志,
     * 本轮后续所有给他人贴贴立即停止; 同一次执行只记录一次。
     *
     * @param createdAt 提示消息的发送时间, 0 表示刚收到
     */
    public static synchronized void checkEmotionBlocked(String cid, String text, long createdAt) {
        if (emotionBlocked || !isEmotionBlockedText(text)) {
            return;
        }
        if (createdAt > 0L && System.currentTimeMillis() - createdAt > BLOCK_RECENT_MS) {
            return;
        }
        emotionBlocked = true;
        String rawBlockText = text == null ? "" : text;
        emotionBlockText = emotionBlockSummary(rawBlockText);
        String group = (cid == null || cid.isEmpty())
                ? "" : DdGroupCache.groupName(cid);
        DdWater.log("贴贴受限", (group.isEmpty() ? "" : "群[" + group + "]")
                        + "服务端提示：" + emotionBlockText + "，本次执行停止继续贴贴",
                "群=" + group + "(" + cid + ")"
                        + " 原始返回=" + rawBlockText);
    }

    /** water/record 只展示服务端固定的 markdown 错误描述, runtime 保留完整原始返回。 */
    private static String emotionBlockSummary(String rawText) {
        try {
            JSONObject json = new JSONObject(rawText);
            String markdown = DdRecord.messageContent(json.optString("markdown", ""));
            if (!markdown.isEmpty()) {
                return markdown;
            }
        } catch (Throwable ignored) {
        }
        return DdRecord.messageContent(rawText);
    }

    /**
     * 任务扫描消息时调用: 有贴贴的消息(含历史消息)按贴贴事件追加合并到 emotion_messages,
     * 供切号后其它账号复用; 普通消息追加到 normal_messages, 已记录的不因撤回删除。
     */
    public static synchronized void noteMessages(String cid, List<?> messages, DdHostAdapter adapter) {
        if (cid == null || cid.isEmpty() || messages == null || messages.isEmpty() || adapter == null) {
            return;
        }
        int emotionChanged = 0;
        int normalChanged = 0;
        long selfUid = adapter.getSelfUid();
        for (Object message : messages) {
            try {
                String text = adapter.messageText(message);
                long createdAt = adapter.createdTime(message);
                // 服务端限制提示: 命中后本轮停止继续贴贴
                checkEmotionBlocked(cid, text, createdAt);
                boolean todayMessage = createdAt <= 0L || isToday(createdAt);
                // 历史消息只在“贴历史消息天数”范围内处理, 追加贴贴事件供切号后其它账号复用
                if (!todayMessage && !isWithinHistoryWindow(createdAt)) {
                    continue;
                }
                JSONObject interaction = interactionOf(message);
                if (interaction == null) {
                    interaction = jsonObject(adapter.topicInteraction(message), 0);
                }
                long messageId = interaction == null ? adapter.messageId(message)
                        : interaction.optLong("sourceMsgId",
                        interaction.optLong("topicSourceMsgId", adapter.messageId(message)));
                if (messageId <= 0L) {
                    continue;
                }
                if (interaction == null) {
                    interaction = new JSONObject();
                }
                JSONObject record = buildRecord(messageId, createdAt,
                        adapter.senderId(message), adapter.senderName(message), interaction, text);
                if (!todayMessage) {
                    // 历史消息上的贴贴沿用已记录的旧时间或消息创建时间, 不能用当前时间,
                    // 否则旧消息上的历史贴贴会被误统计成当天动作并写入 status 的今日底账
                    long historyTime = createdAt > 0L ? createdAt : System.currentTimeMillis();
                    stampHistoricalEvents(cid, record, historyTime);
                }
                JSONArray givers = record.optJSONArray("givers");
                if (givers == null || givers.length() == 0) {
                    if (todayMessage && mergeNormalMessage(cid, today(), record)) {
                        normalChanged++;
                    }
                    continue;
                }
                List<JSONObject> added = new ArrayList<>();
                File targetFile = todayMessage
                        ? emotionFile(cid, today())
                        : emotionFileForMessage(cid, messageId, createdAt);
                if (mergeMessage(targetFile, record, added)) {
                    emotionChanged++;
                }
                long receiverUid = adapter.senderId(message);
                for (JSONObject event : added) {
                    long giver = event.optLong("uid", 0L);
                    // 当天消息和历史消息上扫描到的贴贴, 只要贴贴时间是今天都补写 status
                    noteGiftToStatus(cid, messageId, createdAt, receiverUid, event, selfUid);
                    boolean selfGift = selfUid > 0L && giver == selfUid;
                    long eventTime = giverTime(event);
                    boolean todayEvent = eventTime > 0L ? isToday(eventTime) : todayMessage;
                    // 历史消息上其他成员的旧贴贴只追加明细(供切号后其它账号复用), 不重复输出观察日志
                    if (!todayMessage && !selfGift && !todayEvent) {
                        continue;
                    }
                    // 扫描补录的自己贴贴无法确认发送时的预算, 只标注来源
                    String progress = selfGift ? "扫描发现" : null;
                    logGift(cid, messageId, receiverUid,
                            adapter.senderName(message), event, selfUid, progress, text);
                }
            } catch (Throwable ignored) {
            }
        }
        if (emotionChanged > 0) {
            DdRuntime.log("贴贴记录", cid + " 合并消息贴贴记录 " + emotionChanged + " 条");
        }
        if (normalChanged > 0) {
            DdRuntime.log("普通消息", cid + " 累计普通消息 " + normalChanged + " 条");
        }
    }

    /**
     * 用服务端“查漏版”贴手明细修正本地记录。
     *
     * <p>消息按时间从新到旧处理, 每条消息里检测到的档位按能量从高到低处理,
     * 分别查询 getEmotionStats 与 getReplyEmotionsByEmotion, 把该档位的贴手名单、
     * 能量和贴贴时间按服务端结果修正(精确时间直接写回 updatedAt)。某档位已标记
     * verifiedTiers 时直接跳过, 只查还没核验的档位。查询失败时只补充不删除。</p>
     */
    public static void reconcileEmotionDetails(String cid, List<?> messages,
                                               DdHostAdapter adapter, DdLwpClient client) {
        reconcileEmotionDetails(cid, messages, adapter, client, MAX_RECONCILE_PER_SCAN);
    }

    /**
     * 查漏版重载: maxRequests 控制本次最多发几个请求, 0 表示关闭查漏。
     */
    public static void reconcileEmotionDetails(String cid, List<?> messages,
                                               DdHostAdapter adapter, DdLwpClient client,
                                               int maxRequests) {
        reconcileEmotionDetails(cid, messages, adapter, client, maxRequests,
                RECONCILE_REQUEST_GAP_MS);
    }

    /**
     * 查漏完整重载: maxRequests 为请求上限(0关闭), requestGapMs 为连续请求间隔毫秒。
     */
    public static void reconcileEmotionDetails(String cid, List<?> messages,
                                               DdHostAdapter adapter, DdLwpClient client,
                                               int maxRequests, long requestGapMs) {
        if (maxRequests <= 0) {
            return;
        }
        long requestGap = Math.max(0L, requestGapMs);
        int requestLimit = Math.min(maxRequests, MAX_RECONCILE_PER_SCAN);
        if (cid == null || cid.isEmpty() || messages == null || messages.isEmpty()
                || adapter == null || client == null) {
            return;
        }
        if (RECONCILED_AT.size() > 4096) {
            RECONCILED_AT.clear();
        }
        int sampled = 0;
        int throttled = 0;
        int verified = 0;
        int withdrawn = 0;
        int discovery = 0;
        int noMessageId = 0;
        int noSender = 0;
        int requested = 0;
        int succeeded = 0;
        int failed = 0;
        // 从最新的消息开始查, 旧消息往往已被之前的扫描补齐
        List<Object> ordered = new ArrayList<>(messages);
        Collections.sort(ordered, new Comparator<Object>() {
            @Override
            public int compare(Object left, Object right) {
                return Long.compare(adapter.createdTime(right), adapter.createdTime(left));
            }
        });
        JSONArray journal = readMessages(emotionFile(cid, today()));
        Map<Long, String> cachedNames = DdGroupCache.loadMembers(cid);
        Set<Long> needNames = new LinkedHashSet<>();
        for (Object message : ordered) {
            if (requested >= requestLimit) {
                break;
            }
            try {
                // 发送者未知的消息查到的贴手也无法对齐接收人, 直接跳过
                if (adapter.senderId(message) <= 0L) {
                    noSender++;
                    continue;
                }
                // 撤回消息的贴手明细服务端返回 403, 查了也不会成功, 直接跳过
                String messageText = adapter.messageText(message);
                if (isWithdrawnText(messageText)) {
                    withdrawn++;
                    continue;
                }
                JSONObject interaction = interactionOf(message);
                // 与 noteMessages 保持一致: 本地 extras 取不到时回退到宿主话题互动详情
                if (interaction == null) {
                    interaction = jsonObject(adapter.topicInteraction(message), 0);
                }
                if (!hasSampleEmotion(interaction)) {
                    continue;
                }
                sampled++;
                long messageId = interaction.optLong("sourceMsgId",
                        interaction.optLong("topicSourceMsgId", adapter.messageId(message)));
                if (messageId <= 0L) {
                    noMessageId++;
                    continue;
                }
                String key = cid + "|" + messageId;
                long now = System.currentTimeMillis();
                // 按消息里检测到的各档位分别查漏, 档位从高到低, 每个档位独立节流
                List<JSONObject> tiers = sampleTextEmotions(interaction);
                if (tiers.isEmpty()) {
                    continue;
                }
                Collections.sort(tiers, new Comparator<JSONObject>() {
                    @Override
                    public int compare(JSONObject left, JSONObject right) {
                        return Integer.compare(tierEnergy(right), tierEnergy(left));
                    }
                });
                JSONObject journalRecord = findJournalRecord(journal, messageId);
                collectMissingNames(journalRecord, cachedNames, needNames);
                String topicId = interaction.optString("topicId",
                        interaction.optString("topicMsgId", "0"));
                // 先排除已核实和节流中的档位, 只对真正要查的档位发请求
                List<JSONObject> pending = new ArrayList<>();
                for (JSONObject textEmotion : tiers) {
                    String emotionId = textEmotion.optString("emotionId", "");
                    if (emotionId.isEmpty()) {
                        continue;
                    }
                    // 该档位所有贴手都已有服务端时间, 无需再查
                    if (tierVerified(journalRecord, emotionId)) {
                        verified++;
                        continue;
                    }
                    String tierKey = key + "|" + emotionId;
                    Long last = RECONCILED_AT.get(tierKey);
                    if (last != null && now - last < RECONCILE_INTERVAL_MS) {
                        throttled++;
                        continue;
                    }
                    pending.add(textEmotion);
                }
                // 每条消息只查一次统计, 一次拿到该消息所有档位的人数;
                // 样本档位都已核实时, 按间隔用统计刷新一次, 发现样本里没带上的新贴手/手动贴
                Map<String, Integer> stats = null;
                if (!pending.isEmpty()) {
                    if (requested >= requestLimit) {
                        break;
                    }
                    requested++;
                    stats = client.queryEmotionStats(cid, messageId, topicId);
                } else if (discovery < MAX_STATS_DISCOVERY_PER_SCAN
                        && requested < requestLimit && statsDue(key, now)) {
                    requested++;
                    discovery++;
                    stats = client.queryEmotionStats(cid, messageId, topicId);
                    RECONCILED_AT.put(key + "|stats", now);
                }
                if (stats == null) {
                    continue;
                }
                // 消息样本只带最近 20 个贴手, 可能漏掉某个档位; 统计里有但样本没有的能量档位补查
                for (Map.Entry<String, Integer> entry : stats.entrySet()) {
                    String emotionId = entry.getKey();
                    if (emotionId == null || emotionId.isEmpty()
                            || entry.getValue() == null || entry.getValue() <= 0
                            || containsTier(pending, emotionId)) {
                        continue;
                    }
                    if (tierVerified(journalRecord, emotionId)) {
                        continue;
                    }
                    Long last = RECONCILED_AT.get(key + "|" + emotionId);
                    if (last != null && now - last < RECONCILE_INTERVAL_MS) {
                        continue;
                    }
                    JSONObject extra = textEmotionOf(emotionId);
                    if (extra != null) {
                        pending.add(extra);
                    }
                }
                if (pending.isEmpty()) {
                    continue;
                }
                for (JSONObject textEmotion : pending) {
                    if (requested >= requestLimit) {
                        break;
                    }
                    String emotionId = textEmotion.optString("emotionId", "");
                    String tierKey = key + "|" + emotionId;
                    int expected = -1;
                    if (stats != null) {
                        Integer count = stats.get(emotionId);
                        expected = count == null ? 0 : count;
                    }
                    requested++;
                    if (reconcileMessage(cid, messageId, topicId, emotionId, textEmotion,
                            expected, emotionFile(cid, today()), client)) {
                        RECONCILED_AT.put(tierKey, System.currentTimeMillis());
                        succeeded++;
                    } else {
                        failed++;
                    }
                    // 连续请求之间留出间隔, 降低超时和触发风控的概率
                    if (requestGap > 0L) {
                        Thread.sleep(requestGap);
                    }
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable ignored) {
            }
        }
        int named = 0;
        if (!needNames.isEmpty()) {
            Map<Long, String> fresh = adapter.queryDisplayNames(cid, needNames);
            if (fresh != null && !fresh.isEmpty()) {
                DdGroupCache.mergeMembers(cid, fresh);
                named = fresh.size();
            }
        }
        DdRuntime.log("贴贴查漏", cid + " 消息=" + messages.size() + " 带样本=" + sampled
                + " 已核实=" + verified + " 节流=" + throttled + " 撤回=" + withdrawn
                + " 发现=" + discovery
                + " 无消息ID=" + noMessageId + " 无发送者=" + noSender
                + " 发起=" + requested + " 成功=" + succeeded
                + " 失败=" + failed + " 补昵称=" + named);
        if (failed > 0) {
            String group = DdGroupCache.groupName(cid);
            DdRecord.record("贴贴查漏", "群[" + group + "]贴手明细查询失败" + failed + "条，网络不稳定",
                    "群=" + group + "(" + cid + ") 失败=" + failed + "/" + requested);
        }
    }

    /** 设置页展开一条历史消息时，强制查询该消息全部档位的最新贴手与服务端时间。 */
    public static boolean reconcileStoredMessage(String cid, long messageId, DdLwpClient client) {
        if (cid == null || cid.isEmpty() || messageId <= 0L || client == null) {
            return false;
        }
        StoredMessage stored = findStoredEmotionMessage(cid, messageId);
        if (stored == null) {
            return false;
        }
        try {
            JSONObject record = stored.value;
            JSONObject raw = record.optJSONObject("rawInteraction");
            String topicId = raw == null ? record.optString("topicId", "0")
                    : raw.optString("topicId", raw.optString("topicMsgId", "0"));
            Map<String, JSONObject> tiers = new LinkedHashMap<>();
            if (raw != null) {
                for (JSONObject tier : sampleTextEmotions(raw)) {
                    String emotionId = tier.optString("emotionId", "");
                    if (!emotionId.isEmpty()) {
                        tiers.put(emotionId, tier);
                    }
                }
            }
            JSONArray localEmotions = record.optJSONArray("emotions");
            if (localEmotions != null) {
                for (int i = 0; i < localEmotions.length(); i++) {
                    JSONObject local = localEmotions.optJSONObject(i);
                    if (local == null) {
                        continue;
                    }
                    String emotionId = local.optString("emotionId", "");
                    if (!emotionId.isEmpty() && !tiers.containsKey(emotionId)) {
                        tiers.put(emotionId, textEmotionFor(local));
                    }
                }
            }
            Map<String, Integer> stats = client.queryEmotionStats(cid, messageId, topicId);
            if (stats == null) {
                return false;
            }
            for (String emotionId : stats.keySet()) {
                if (emotionId != null && !emotionId.isEmpty() && !tiers.containsKey(emotionId)) {
                    JSONObject tier = textEmotionOf(emotionId);
                    if (tier == null) {
                        tier = new JSONObject();
                        tier.put("emotionId", emotionId);
                        tier.put("emotionName", emotionName(emotionId));
                    }
                    tiers.put(emotionId, tier);
                }
            }
            boolean success = true;
            int completed = 0;
            for (Map.Entry<String, JSONObject> entry : tiers.entrySet()) {
                Integer count = stats.get(entry.getKey());
                int expected = count == null ? -1 : count;
                boolean ok = reconcileMessage(cid, messageId, topicId, entry.getKey(),
                        entry.getValue(), expected, stored.file, client);
                success &= ok;
                completed++;
                if (completed < tiers.size() && RECONCILE_REQUEST_GAP_MS > 0L) {
                    Thread.sleep(RECONCILE_REQUEST_GAP_MS);
                }
            }
            DdRuntime.log("消息贴贴明细", cid + " messageId=" + messageId
                    + " 档位=" + tiers.size() + " 服务端刷新=" + success);
            return success;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Throwable t) {
            DdRuntime.logThrowable("消息贴贴明细", t);
            return false;
        }
    }

    private static JSONObject textEmotionFor(JSONObject local) {
        String emotionId = local.optString("emotionId", "");
        JSONObject tier = textEmotionOf(emotionId);
        if (tier != null) {
            return tier;
        }
        JSONObject result = new JSONObject();
        try {
            result.put("emotionId", emotionId);
            result.put("emotionName", local.optString("emotionName", emotionName(emotionId)));
            result.put("energy", local.optInt("energy", DdEmotionTiers.energyOfId(emotionId)));
        } catch (Throwable ignored) {
        }
        return result;
    }

    /** 撤回消息的内容是固定提示, 贴手明细接口查不到, 查漏直接跳过。 */
    private static boolean isWithdrawnText(String text) {
        return text != null && text.contains("撤回");
    }

    /** 只要消息带有贴贴样本就值得查漏, 不要求样本里已出现某个固定档位。 */
    private static boolean hasSampleEmotion(JSONObject interaction) {
        if (interaction == null) {
            return false;
        }
        JSONArray samples = interaction.optJSONArray("sampleEmotions");
        return samples != null && samples.length() > 0;
    }

    /** 从消息样本里取各档位的完整 textEmotion, 贴手明细接口要求带全表情素材字段。 */
    private static List<JSONObject> sampleTextEmotions(JSONObject interaction) {
        List<JSONObject> result = new ArrayList<>();
        if (interaction == null) {
            return result;
        }
        JSONArray samples = interaction.optJSONArray("sampleEmotions");
        if (samples == null) {
            return result;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < samples.length(); i++) {
            JSONObject item = samples.optJSONObject(i);
            JSONObject text = item == null ? null : item.optJSONObject("textEmotion");
            String emotionId = text == null ? "" : text.optString("emotionId", "");
            // 只查带能量的档位; “到此/已完成”等普通表情没有能量, 查了也没有结果
            if (emotionId.isEmpty() || sampleEnergy(text) <= 0 || !seen.add(emotionId)) {
                continue;
            }
            result.add(text);
        }
        return result;
    }

    /** 样本自带的能量, 只认 extension.energy / textEmotion.energy, 普通表情返回 0。 */
    private static int sampleEnergy(JSONObject textEmotion) {
        if (textEmotion == null) {
            return 0;
        }
        JSONObject extension = textEmotion.optJSONObject("extension");
        int energy = extension == null ? 0 : extension.optInt("energy", 0);
        if (energy <= 0) {
            energy = textEmotion.optInt("energy", 0);
        }
        return energy;
    }

    /** 用档位缓存拼出贴手明细接口需要的 textEmotion, 非能量档位返回 null。 */
    private static JSONObject textEmotionOf(String emotionId) {
        if (emotionId == null || emotionId.isEmpty()) {
            return null;
        }
        DdEmotionTiers.Tier tier = DdEmotionTiers.findById(emotionId);
        if (tier == null) {
            if (!DdConfig.EMOTION_ID.equals(emotionId)) {
                return null;
            }
            tier = DdEmotionTiers.fallback();
        }
        try {
            JSONObject text = new JSONObject();
            text.put("emotionId", tier.id);
            text.put("emotionName", tier.name);
            text.put("backgroundId", tier.backgroundId);
            text.put("backgroundMediaId", tier.backgroundMediaId);
            JSONObject extension = new JSONObject();
            extension.put("energy", String.valueOf(tier.energy));
            text.put("extension", extension);
            return text;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean containsTier(List<JSONObject> tiers, String emotionId) {
        for (JSONObject textEmotion : tiers) {
            if (textEmotion != null && emotionId.equals(textEmotion.optString("emotionId", ""))) {
                return true;
            }
        }
        return false;
    }

    /** 该消息的统计刷新是否已到间隔, 用于发现样本没带上的新贴手或手动贴。 */
    private static boolean statsDue(String key, long now) {
        Long last = RECONCILED_AT.get(key + "|stats");
        return last == null || now - last >= STATS_DISCOVERY_INTERVAL_MS;
    }

    /** 档位能量, 优先取样本里的 extension.energy, 取不到按档位 id 解析。 */
    private static int tierEnergy(JSONObject textEmotion) {
        if (textEmotion == null) {
            return 0;
        }
        int energy = sampleEnergy(textEmotion);
        if (energy <= 0) {
            energy = DdEmotionTiers.energyOfId(textEmotion.optString("emotionId", ""));
        }
        return energy;
    }

    /** 在当天明细里找指定消息的记录, 找不到返回 null。 */
    private static JSONObject findJournalRecord(JSONArray messages, long messageId) {
        if (messages == null) {
            return null;
        }
        for (int i = 0; i < messages.length(); i++) {
            JSONObject item = messages.optJSONObject(i);
            if (item != null && item.optLong("messageId", 0L) == messageId) {
                return item;
            }
        }
        return null;
    }

    /**
     * 收集该消息贴手里还没有昵称的 uid, 扫描结束后统一批量查一次显示名。
     * 单轮最多收集 500 个, 避免首次运行同步调用宿主接口过多。
     */
    private static void collectMissingNames(JSONObject messageRecord, Map<Long, String> cached,
                                            Set<Long> missing) {
        if (messageRecord == null || cached == null || missing == null
                || missing.size() >= MAX_NAME_LOOKUP) {
            return;
        }
        JSONArray givers = messageRecord.optJSONArray("givers");
        if (givers == null) {
            return;
        }
        for (int i = 0; i < givers.length(); i++) {
            JSONObject event = givers.optJSONObject(i);
            long uid = event == null ? 0L : event.optLong("uid", 0L);
            if (uid <= 0L || missing.contains(uid)) {
                continue;
            }
            String name = cached.get(uid);
            if (name == null || name.isEmpty()) {
                missing.add(uid);
                if (missing.size() >= MAX_NAME_LOOKUP) {
                    return;
                }
            }
        }
    }

    /**
     * 该消息在该档位下是否已由服务端核验: 看记录级 verifiedTiers。
     */
    private static boolean tierVerified(JSONObject messageRecord, String emotionId) {
        if (messageRecord == null || emotionId == null || emotionId.isEmpty()) {
            return false;
        }
        JSONArray verifiedTiers = messageRecord.optJSONArray("verifiedTiers");
        if (verifiedTiers == null) {
            return false;
        }
        for (int i = 0; i < verifiedTiers.length(); i++) {
            if (emotionId.equals(verifiedTiers.optString(i, ""))) {
                return true;
            }
        }
        return false;
    }

    /** 标记该消息某档位已由服务端核验(精确时间已写回 updatedAt)。 */
    private static void markTierVerified(JSONObject messageRecord, String emotionId) {
        if (messageRecord == null || emotionId == null || emotionId.isEmpty()) {
            return;
        }
        try {
            JSONArray tiers = messageRecord.optJSONArray("verifiedTiers");
            if (tiers == null) {
                tiers = new JSONArray();
                messageRecord.put("verifiedTiers", tiers);
            }
            for (int i = 0; i < tiers.length(); i++) {
                if (emotionId.equals(tiers.optString(i, ""))) {
                    return;
                }
            }
            tiers.put(emotionId);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 拉取单条消息在某个档位下的全部贴手明细并修正本地记录。
     *
     * @param expected 该档位统计人数, -1 表示统计查询失败
     * @return true 表示至少成功拿到一页, 可以进入节流; false 表示下次再试
     */
    private static boolean reconcileMessage(String cid, long messageId, String topicId,
                                            String emotionId, JSONObject textEmotion,
                                            int expected, File journalFile, DdLwpClient client) {
        // TODO(抓包校准): 回包字段名以真机为准：emotions/hasMoreEmotions/createAt；
        // 翻页当前用上一页最后一条的 createAt，若服务端改用游标需在此调整。
        // 首页按统计人数一次取全, 取不到统计时用较大的默认页, 仍保留翻页兜底
        int pageSize = expected > 0 ? Math.min(200, expected) : 100;
        List<ServerEmotion> server = new ArrayList<>();
        Set<Long> seen = new LinkedHashSet<>();
        boolean fetched = false;
        long lastCreateAt = 0L;
        for (int page = 0; page < 40; page++) {
            JSONObject json = client.queryReplyEmotionsPage(cid, messageId, topicId,
                    emotionId, textEmotion, lastCreateAt, pageSize);
            if (json == null) {
                DdRuntime.log("贴贴查漏", cid + " messageId=" + messageId + " emotion=" + emotionId
                        + " 贴手明细无响应");
                break;
            }
            JSONArray emotions = json.optJSONArray("emotions");
            String status = json.optString("statusCode", "");
            if (emotions == null && !status.isEmpty() && !"200".equals(status)) {
                // 服务端返回错误(如 900 系统繁忙), 视为失败, 下次扫描再试
                DdRuntime.log("贴贴查漏", cid + " messageId=" + messageId + " emotion=" + emotionId
                        + " 贴手明细失败: " + json);
                break;
            }
            fetched = true;
            long next = 0L;
            if (emotions != null) {
                for (int i = 0; i < emotions.length(); i++) {
                    JSONObject item = emotions.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    long createAt = normalizeTime(optLong(item,
                            "createAt", "createdAt", "gmtCreate", "timestamp", "time"));
                    if (i == emotions.length() - 1) {
                        next = createAt;
                    }
                    long uid = optUid(item);
                    if (uid <= 0L || !seen.add(uid)) {
                        continue;
                    }
                    server.add(new ServerEmotion(uid, serverEnergy(item, emotionId), createAt));
                }
            }
            // hasMoreEmotions 只表示“本页已取满”, 人数够了就不再翻下一页
            if (expected > 0 && seen.size() >= expected) {
                break;
            }
            if (!json.optBoolean("hasMoreEmotions", false)) {
                break;
            }
            if (next <= 0L || next <= lastCreateAt) {
                break;
            }
            lastCreateAt = next;
        }
        if (!fetched) {
            return false;
        }
        applyServerEmotions(cid, messageId, emotionId,
                textEmotion == null ? "" : textEmotion.optString("emotionName", ""),
                server, expected, journalFile);
        return true;
    }

    private static void applyServerEmotions(String cid, long messageId, String emotionId,
                                            String emotionName, List<ServerEmotion> server,
                                            int expected, File file) {
        // TODO(抓包校准): 当前只做“uids 并集 + 已有同档位事件用服务端时间更新 updatedAt”，
        // 不删除本地记录；若真机回包有多次贴贴记录或 first 语义不同，在此调整。
        if (server.isEmpty()) {
            return;
        }
        synchronized (DdEmotionJournal.class) {
            try {
            JSONArray messages = readMessages(file);
            JSONObject target = null;
            for (int i = 0; i < messages.length(); i++) {
                JSONObject item = messages.optJSONObject(i);
                if (item != null && item.optLong("messageId", 0L) == messageId) {
                    target = item;
                    break;
                }
            }
            if (target == null) {
                return;
            }
            Set<Long> serverUids = new LinkedHashSet<>();
            Map<Long, ServerEmotion> serverByUid = new LinkedHashMap<>();
            for (ServerEmotion emotion : server) {
                serverUids.add(emotion.uid);
                serverByUid.put(emotion.uid, emotion);
            }

            JSONArray emotions = target.optJSONArray("emotions");
            if (emotions == null) {
                emotions = new JSONArray();
                target.put("emotions", emotions);
            }
            JSONObject emotion = null;
            for (int i = 0; i < emotions.length(); i++) {
                JSONObject item = emotions.optJSONObject(i);
                if (item != null && emotionId.equals(item.optString("emotionId", ""))) {
                    emotion = item;
                    break;
                }
            }
            if (emotion == null && !serverUids.isEmpty()) {
                emotion = new JSONObject();
                emotion.put("emotionId", emotionId);
                emotion.put("emotionName", emotionName == null || emotionName.isEmpty()
                        ? emotionName(emotionId) : emotionName);
                emotion.put("energy", DdEmotionTiers.energyOfId(emotionId));
                emotion.put("uids", new JSONArray());
                emotions.put(emotion);
            }
            if (emotion != null) {
                JSONArray uids = emotion.optJSONArray("uids");
                if (uids == null) {
                    uids = new JSONArray();
                    emotion.put("uids", uids);
                }
                // 本地记录只增不删, 服务端 uids 做并集
                for (Long uid : serverUids) {
                    if (!containsUid(uids, uid)) {
                        uids.put(uid.longValue());
                    }
                }
            }

            JSONArray givers = target.optJSONArray("givers");
            if (givers == null) {
                givers = new JSONArray();
                target.put("givers", givers);
            }
            List<JSONObject> kept = new ArrayList<>();
            Map<Long, JSONObject> existingTier = new LinkedHashMap<>();
            for (int i = 0; i < givers.length(); i++) {
                JSONObject event = givers.optJSONObject(i);
                if (event == null) {
                    continue;
                }
                long uid = event.optLong("uid", 0L);
                if (emotionId.equals(event.optString("emotionId", ""))) {
                    existingTier.put(uid, event);
                }
                kept.add(event);
            }
            int added = 0;
            int updated = 0;
            List<JSONObject> touched = new ArrayList<>();
            for (ServerEmotion item : server) {
                JSONObject event = existingTier.get(item.uid);
                if (event != null) {
                    // 已有记录不删除; 服务端精确时间直接写回 updatedAt
                    if (item.createAt > 0) {
                        long old = giverTime(event);
                        event.put("updatedAt", item.createAt);
                        if (old != item.createAt) {
                            DdRuntime.log("贴贴修正", cid + " messageId=" + messageId
                                    + " emotion=" + emotionId + " uid=" + item.uid
                                    + " 时间 " + clockText(old) + " → " + clockText(item.createAt));
                            touched.add(event);
                        }
                    }
                    updated++;
                    continue;
                }
                boolean any = false;
                for (JSONObject old : kept) {
                    if (old.optLong("uid", 0L) == item.uid) {
                        any = true;
                        break;
                    }
                }
                JSONObject addedEvent = new JSONObject();
                addedEvent.put("uid", item.uid);
                addedEvent.put("emotionId", emotionId);
                addedEvent.put("energy", item.energy > 0 ? item.energy
                        : DdEmotionTiers.energyOfId(emotionId));
                addedEvent.put("first", !any);
                addedEvent.put("updatedAt", item.createAt > 0
                        ? item.createAt : System.currentTimeMillis());
                kept.add(addedEvent);
                touched.add(addedEvent);
                added++;
                DdRuntime.log("贴贴修正", cid + " messageId=" + messageId
                        + " emotion=" + emotionId + " uid=" + item.uid + " 新增 "
                        + clockText(giverTime(addedEvent))
                        + (item.createAt > 0 ? "（服务端时间）" : "（本地时间）"));
            }
            JSONArray rebuilt = new JSONArray();
            for (JSONObject event : kept) {
                rebuilt.put(event);
            }
            target.put("givers", rebuilt);
            if (!touched.isEmpty()) {
                long statusSelfUid = DdAccount.load().optLong("uid", 0L);
                long statusReceiver = target.optLong("senderUid", 0L);
                long statusCreatedAt = target.optLong("createdAt", 0L);
                for (JSONObject event : touched) {
                    noteGiftToStatus(cid, messageId, statusCreatedAt, statusReceiver,
                            event, statusSelfUid);
                }
            }
            // 该档位所有贴手都已拿到服务端时间时记 verifiedTiers, 后续查漏直接跳过
            boolean allVerified = !serverUids.isEmpty();
            if (allVerified) {
                for (JSONObject event : kept) {
                    if (!emotionId.equals(event.optString("emotionId", ""))) {
                        continue;
                    }
                    ServerEmotion matched = serverByUid.get(event.optLong("uid", 0L));
                    if (matched == null || matched.createAt <= 0L) {
                        allVerified = false;
                        break;
                    }
                }
            }
            if (allVerified) {
                markTierVerified(target, emotionId);
            }
            writeMessages(file, messages);
            DdRuntime.log("贴贴修正", cid + " messageId=" + messageId
                    + " emotion=" + emotionId
                    + " 统计=" + expected + " 服务器=" + serverUids.size()
                    + " 新增=" + added + " 更新=" + updated + " 只增不删");
            } catch (Throwable ignored) {
            }
        }
    }

    /** 档位名称, 99g 用配置里的名称, 其余按能量档位表取。 */
    private static String emotionName(String emotionId) {
        if (DdConfig.EMOTION_ID.equals(emotionId)) {
            return DdConfig.EMOTION_NAME;
        }
        int energy = DdEmotionTiers.energyOfId(emotionId);
        if (energy <= 0) {
            return emotionId;
        }
        // 同能量可能有多个主题的表情, 优先按 id 取对应的名字
        DdEmotionTiers.Tier tier = DdEmotionTiers.findById(emotionId);
        if (tier == null) {
            tier = DdEmotionTiers.find(energy);
        }
        if (tier == null || tier.name == null || tier.name.isEmpty()) {
            return emotionId;
        }
        return tier.name;
    }

    private static long optUid(JSONObject item) {
        // TODO(抓包校准): 贴手记录里的 uid 字段名以真机回包为准。
        long uid = optLong(item, "userId", "uid", "senderId", "giverId", "fromId", "user_id");
        if (uid > 0L) {
            return uid;
        }
        for (String key : new String[]{"user", "sender", "giver"}) {
            JSONObject nested = item.optJSONObject(key);
            if (nested != null) {
                uid = optLong(nested, "userId", "uid", "id");
                if (uid > 0L) {
                    return uid;
                }
            }
        }
        return 0L;
    }

    private static long optLong(JSONObject object, String... keys) {
        if (object == null) {
            return 0L;
        }
        for (String key : keys) {
            Object value = object.opt(key);
            if (value instanceof Number) {
                return ((Number) value).longValue();
            }
            if (value instanceof String) {
                try {
                    return Long.parseLong((String) value);
                } catch (Throwable ignored) {
                }
            }
        }
        return 0L;
    }

    private static int serverEnergy(JSONObject item, String emotionId) {
        // TODO(抓包校准): 能量字段可能在 textEmotion.extension.energy。
        int energy = item.optInt("energy", 0);
        JSONObject textEmotion = item.optJSONObject("textEmotion");
        if (energy <= 0 && textEmotion != null) {
            JSONObject extension = textEmotion.optJSONObject("extension");
            if (extension != null) {
                energy = extension.optInt("energy", 0);
            }
            if (energy <= 0) {
                energy = textEmotion.optInt("energy", 0);
            }
        }
        if (energy <= 0) {
            energy = DdEmotionTiers.energyOfId(emotionId);
        }
        return Math.max(0, energy);
    }

    /** 服务端时间可能是秒或毫秒, 统一成毫秒。 */
    private static long normalizeTime(long time) {
        if (time > 0L && time < 100000000000L) {
            return time * 1000L;
        }
        return time;
    }

    /** 日志用的时分秒文本, 无时间时输出 - 。 */
    private static String clockText(long time) {
        if (time <= 0L) {
            return "-";
        }
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(time));
    }

    private static final class ServerEmotion {
        final long uid;
        final int energy;
        final long createAt;

        ServerEmotion(long uid, int energy, long createAt) {
            this.uid = uid;
            this.energy = energy;
            this.createAt = createAt;
        }
    }

    /**
     * 按文件名日期清理历史文件: 当天及之前 keepDays 天保留, 其余删除。
     * 日志包含 debug 的分页文件; 浇水榜单 JSON 不属于本次清理范围。
     */
    public static synchronized void cleanExpired(int messageKeepDays, int logKeepDays) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        format.setLenient(false);
        long todayMillis;
        try {
            todayMillis = format.parse(today()).getTime();
        } catch (Throwable t) {
            return;
        }
        int normal = deleteExpiredFiles(normalDir(), messageKeepDays, todayMillis, format, false);
        int emotions = deleteExpiredFiles(emotionDir(), messageKeepDays, todayMillis, format, false);
        int logs = deleteExpiredFiles(DdConfig.getLogDirectory(), logKeepDays, todayMillis, format, true);
        DdRuntime.log("清理", "消息保留当天及前" + Math.max(0, messageKeepDays)
                + "天, 日志保留当天及前" + Math.max(0, logKeepDays) + "天; 删除消息文件="
                + (normal + emotions) + " 日志文件=" + logs);
    }

    private static int deleteExpiredFiles(File dir, int keepDays, long todayMillis,
                                          SimpleDateFormat format, boolean logFiles) {
        int deleted = 0;
        File[] files = dir.listFiles();
        if (files == null) {
            return deleted;
        }
        int keep = Math.max(0, keepDays);
        for (File file : files) {
            if (file == null || !file.isFile()) {
                continue;
            }
            String name = file.getName();
            if (logFiles ? !name.endsWith(".log") : !name.endsWith(".txt")) {
                continue;
            }
            Long fileDate = logFiles ? parseLogDate(name, format) : parseMessageDate(name, format);
            if (fileDate == null) {
                continue;
            }
            long diffDays = Math.round((todayMillis - fileDate) / 86_400_000.0);
            if ((diffDays < 0 || diffDays > keep) && file.delete()) {
                deleted++;
            }
        }
        return deleted;
    }

    /** 普通/贴贴消息文件名: &lt;cid&gt;_yyyy-MM-dd.txt。 */
    private static Long parseMessageDate(String name, SimpleDateFormat format) {
        int dateEnd = name.length() - 4;
        int dateStart = dateEnd - 10;
        if (dateStart <= 0 || name.charAt(dateStart - 1) != '_') {
            return null;
        }
        return parseDate(name.substring(dateStart, dateEnd), format);
    }

    /** 日志文件名: type.yyyy-MM-dd.log 或 type.yyyy-MM-dd.序号.log。 */
    private static Long parseLogDate(String name, SimpleDateFormat format) {
        String base = name.substring(0, name.length() - 4);
        int dot = base.lastIndexOf('.');
        if (dot <= 0) {
            return null;
        }
        String page = base.substring(dot + 1);
        if (!page.isEmpty() && page.matches("\\d+")) {
            base = base.substring(0, dot);
            dot = base.lastIndexOf('.');
            if (dot <= 0) {
                return null;
            }
        }
        String date = base.substring(dot + 1);
        return date.length() == 10 ? parseDate(date, format) : null;
    }

    private static Long parseDate(String value, SimpleDateFormat format) {
        try {
            Date date = format.parse(value);
            return date != null && format.format(date).equals(value) ? date.getTime() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 当天 normal_messages 中是否已有该成员的普通消息记录。 */
    public static synchronized boolean hasNormalMessage(String cid, long uid) {
        if (cid == null || cid.isEmpty() || uid <= 0L) {
            return false;
        }
        JSONArray messages = readMessages(normalFile(cid, today()));
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message != null && message.optLong("senderUid", 0L) == uid) {
                return true;
            }
        }
        return false;
    }

    /** 实时收到 interaction 更新时调用, 不要求原消息是自己发的。 */
    public static synchronized void recordInteraction(String cid, long messageId, long senderUid,
                                                      String senderName, JSONObject interaction) {
        recordInteraction(cid, messageId, senderUid, senderName, interaction, "", 0L);
    }

    /** 同上, 额外传入原消息文字用于 water/record 日志。 */
    public static synchronized void recordInteraction(String cid, long messageId, long senderUid,
                                                      String senderName, JSONObject interaction,
                                                      String messageText) {
        recordInteraction(cid, messageId, senderUid, senderName, interaction, messageText, 0L);
    }

    /**
     * 同上, 额外传入原消息文字和消息创建时间。
     *
     * <p>emotion_messages 记录当天看见/发生的贴贴消息(含昨天消息上今天新增的贴贴),
     * 每条贴贴事件先按看见时间记录 updatedAt, 查漏拿到服务端精确时间后直接更新 updatedAt;
     * 各统计按事件贴贴时间归属当天, 不按消息创建日期过滤。</p>
     */
    public static synchronized void recordInteraction(String cid, long messageId, long senderUid,
                                                      String senderName, JSONObject interaction,
                                                      String messageText, long createdAt) {
        if (cid == null || cid.isEmpty() || messageId <= 0L || interaction == null) {
            return;
        }
        JSONArray samples = interaction.optJSONArray("sampleEmotions");
        if (samples == null || samples.length() == 0) {
            return;
        }
        long created = resolveCreatedAt(createdAt, interaction);
        JSONObject record = buildRecord(messageId, created, senderUid, senderName, interaction, messageText);
        // 历史消息(非当天)上的贴贴不能按当前时间记: 已记录的旧贴贴沿用原时间,
        // 否则旧消息上的历史贴贴会被当成当天动作统计/写入 status 的今日底账
        boolean historical = created > 0L && !isToday(created);
        if (historical) {
            stampHistoricalEvents(cid, record, created);
        }
        List<JSONObject> added = new ArrayList<>();
        mergeMessage(cid, today(), record, added);
        if (!added.isEmpty()) {
            long selfUid = DdAccount.load().optLong("uid", 0L);
            for (JSONObject event : added) {
                noteGiftToStatus(cid, messageId, created, senderUid, event, selfUid);
                boolean selfEvent = selfUid > 0L && event.optLong("uid", 0L) == selfUid
                        && event.optBoolean("first", false);
                // 非当天消息的 self 事件在发送确认时已写入 status 并输出过日志,
                // 这里只合并服务端贴手明细供查漏, 不再重复记录
                if (selfEvent && DdRecord.hasNonTodayEmotion(cid, messageId, selfUid,
                        senderUid, event.optString("emotionId", ""))) {
                    continue;
                }
                // 历史消息上的旧贴贴(事件时间不是今天)只合并明细, 不作为今天动作输出日志
                long eventTime = giverTime(event);
                if (historical && eventTime > 0L && !isToday(eventTime)) {
                    continue;
                }
                logGift(cid, messageId, senderUid, senderName, event, selfUid, null, messageText);
                if (selfEvent) {
                    // 实时观察到自己的贴贴也算当天一次成功贴出
                    DdRecord.markEmotionSent(messageId, senderUid);
                }
            }
        }
    }

    /**
     * 历史消息(非当天)上的贴贴事件时间修正:
     * 已在历史文件里记录过的贴贴沿用原更新时间, 未记录过的按消息时间兜底,
     * 避免旧消息上的历史贴贴被误统计成当天动作并写入 status。
     */
    private static void stampHistoricalEvents(String cid, JSONObject record, long messageTime) {
        if (record == null) {
            return;
        }
        JSONArray givers = record.optJSONArray("givers");
        if (givers == null || givers.length() == 0) {
            return;
        }
        Map<String, Long> recorded = new LinkedHashMap<>();
        boolean hasBaseline = false;
        long messageId = record.optLong("messageId", 0L);
        if (cid != null && !cid.isEmpty() && messageId > 0L) {
            String prefix = safe(cid) + "_";
            for (File file : messageFiles(emotionDir(), prefix)) {
                JSONArray messages = readMessages(file);
                for (int i = 0; i < messages.length(); i++) {
                    JSONObject item = messages.optJSONObject(i);
                    if (item == null || item.optLong("messageId", 0L) != messageId) {
                        continue;
                    }
                    hasBaseline = true;
                    JSONArray storedGivers = item.optJSONArray("givers");
                    if (storedGivers == null) {
                        continue;
                    }
                    for (int j = 0; j < storedGivers.length(); j++) {
                        JSONObject event = storedGivers.optJSONObject(j);
                        if (event == null) {
                            continue;
                        }
                        long time = giverTime(event);
                        if (time > 0L) {
                            recorded.put(event.optLong("uid", 0L) + "|"
                                    + event.optString("emotionId", ""), time);
                        }
                    }
                }
            }
        }
        for (int i = 0; i < givers.length(); i++) {
            JSONObject event = givers.optJSONObject(i);
            if (event == null) {
                continue;
            }
            Long old = recorded.get(event.optLong("uid", 0L) + "|"
                    + event.optString("emotionId", ""));
            // 已记录过的旧贴贴沿用原时间; 有历史底账时未记录的事件视为今天新贴的, 保留当前时间;
            // 完全没有历史底账时统一按消息时间兜底, 避免旧贴贴被当成今天
            long time = old != null && old > 0L ? old
                    : (hasBaseline ? event.optLong("updatedAt", 0L) : Math.max(0L, messageTime));
            try {
                event.put("updatedAt", time > 0L ? time : Math.max(0L, messageTime));
            } catch (Throwable ignored) {
            }
        }
    }

    /** interaction 里自带的原消息创建时间, 取不到返回 0。 */
    private static long resolveCreatedAt(long createdAt, JSONObject interaction) {
        if (createdAt > 0L) {
            return createdAt;
        }
        if (interaction == null) {
            return 0L;
        }
        for (String field : new String[]{"createdAt", "sourceCreatedAt"}) {
            long value = interaction.optLong(field, 0L);
            if (value > 0L) {
                // 兼容秒级时间戳
                return value < 1_000_000_000_000L ? value * 1000L : value;
            }
        }
        return 0L;
    }

    /**
     * 贴贴发送后回查确认成功时调用: 当天消息写入当天明细; 非当天消息把今天的操作
     * 写入 status.json, 统计时按 giverUid/receiverUid 额外合并, 不按消息发送日归档。
     *
     * <p>只负责补上"我贴别人"这一条事件, first/换档/同档取消仍由 {@link #mergeRecord}
     * 按已有记录统一判定, 重复调用不会重复累加能量。</p>
     */
    public static synchronized void noteSelfEmotion(String cid, long messageId, long createdAt,
                                                    long senderUid, String senderName,
                                                    long selfUid, String emotionId, int energy,
                                                    int budget, int givenAfter,
                                                    String messageText) {
        if (cid == null || cid.isEmpty() || messageId <= 0L || selfUid <= 0L
                || emotionId == null || emotionId.isEmpty()) {
            return;
        }
        JSONObject record = new JSONObject();
        try {
            record.put("messageId", messageId);
            record.put("createdAt", Math.max(0L, createdAt));
            record.put("senderUid", Math.max(0L, senderUid));
            record.put("senderName", senderName == null ? "" : senderName);
            record.put("messageText", messageText == null ? "" : messageText);
            JSONArray emotions = new JSONArray();
            JSONObject emotion = new JSONObject();
            emotion.put("emotionId", emotionId);
            emotion.put("energy", Math.max(0, energy));
            JSONArray uids = new JSONArray();
            uids.put(selfUid);
            emotion.put("uids", uids);
            emotions.put(emotion);
            record.put("emotions", emotions);
            JSONArray givers = new JSONArray();
            JSONObject event = new JSONObject();
            event.put("uid", selfUid);
            event.put("emotionId", emotionId);
            event.put("energy", Math.max(0, energy));
            event.put("first", true);
            long operatedAt = System.currentTimeMillis();
            event.put("updatedAt", operatedAt);
            givers.put(event);
            record.put("givers", givers);
            boolean nonToday = createdAt > 0L && !isToday(createdAt);
            // 每次贴贴同时写入 status 底账与 emotion_messages 对应消息
            DdRecord.recordEmotionOperation(cid, messageId, createdAt, selfUid, senderUid,
                    emotionId, Math.max(0, energy), operatedAt);
            if (senderUid > 0L && senderUid != selfUid) {
                DdRecord.noteReceiverGiver(senderUid, selfUid);
            }
            List<JSONObject> added = new ArrayList<>();
            File targetFile = emotionFileForMessage(cid, messageId, createdAt);
            if (mergeMessage(targetFile, record, added)) {
                DdRuntime.log("贴贴记录", "发送确认写入 cid=" + cid + " messageId=" + messageId
                        + " emotion=" + emotionId + " energy=" + energy + "g");
            }
            if (nonToday) {
                if (DdRecord.recordNonTodayEmotion(cid, messageId, createdAt, selfUid, senderUid,
                        emotionId, Math.max(0, energy), operatedAt)) {
                    DdStatistics.addSent(energy);
                    DdRuntime.log("贴贴记录", "非当天消息操作写入 status cid=" + cid
                            + " messageId=" + messageId + " giverUid=" + selfUid
                            + " receiverUid=" + senderUid + " emotion=" + emotionId
                            + " energy=" + energy + "g");
                }
            }
            for (JSONObject item : added) {
                if (!nonToday && item.optLong("uid", 0L) == selfUid
                        && item.optBoolean("first", false)) {
                    DdStatistics.addSent(item.optInt("energy", 0));
                    DdRecord.markEmotionSent(messageId, senderUid);
                }
                logGift(cid, messageId, senderUid, senderName, item, selfUid,
                        budget > 0 ? givenAfter + "/" + budget + "g" : null,
                        messageText);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 贴贴明细写入文件: 当天消息直接写当天文件; 非当天消息优先写回已有记录所在文件,
     * 找不到已有记录时按消息创建日期归档, 保证与消息本身对应。
     */
    private static File emotionFileForMessage(String cid, long messageId, long createdAt) {
        if (createdAt <= 0L || isToday(createdAt)) {
            return emotionFile(cid, today());
        }
        StoredMessage stored = findStoredEmotionMessage(cid, messageId);
        if (stored != null) {
            return stored.file;
        }
        return emotionFile(cid, dateOf(createdAt));
    }

    /** 消息时间是否在“贴历史消息天数”允许的范围内(0 表示仅当天)。 */
    private static boolean isWithinHistoryWindow(long createdAt) {
        if (createdAt <= 0L || isToday(createdAt)) {
            return true;
        }
        int days = 0;
        try {
            days = Math.max(0, DdConfigV2.INSTANCE.emotionHistoryDaysValue());
        } catch (Throwable ignored) {
        }
        if (days <= 0) {
            return false;
        }
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        calendar.add(Calendar.DAY_OF_YEAR, -days);
        return createdAt >= calendar.getTimeInMillis();
    }

    /** 把新增的首次有效贴贴同步写入 status: 接收人好友记录 + 自己的贴贴操作底账。 */
    private static void noteGiftToStatus(String cid, long messageId, long messageCreatedAt,
                                         long receiverUid, JSONObject event, long selfUid) {
        if (event == null || !isFirstGift(event)) {
            return;
        }
        long giverUid = event.optLong("uid", 0L);
        int energy = giverEnergy(event);
        String emotionId = event.optString("emotionId", "");
        long time = giverTime(event);
        if (cid == null || cid.isEmpty() || giverUid <= 0L || receiverUid <= 0L
                || energy <= 0 || emotionId.isEmpty()) {
            return;
        }
        // status 只记录当天的动作
        if (time <= 0L || !isToday(time)) {
            return;
        }
        if (giverUid != receiverUid) {
            DdRecord.noteReceiverGiver(receiverUid, giverUid);
        }
        if (selfUid > 0L && giverUid == selfUid && messageId > 0L) {
            DdRecord.recordEmotionOperation(cid, messageId, messageCreatedAt, selfUid,
                    receiverUid, emotionId, energy, time > 0L ? time : System.currentTimeMillis());
        }
    }

    /**
     * 贴贴观察日志: 自己的贴贴、别人给我的贴贴进 water 日志,
     * 其余别人的 A→B 贴贴进 record 日志。
     * 只在事件首次写入明细时调用, 不会在每轮扫描里重复输出。
     */
    private static void logGift(String cid, long messageId, long senderUid, String senderName,
                                JSONObject event, long selfUid, String progress,
                                String messageText) {
        if (event == null) {
            return;
        }
        long giver = event.optLong("uid", 0L);
        String emotionId = event.optString("emotionId", "");
        int energy = giverEnergy(event);
        if (giver <= 0L || emotionId.isEmpty()) {
            return;
        }
        // 同一笔贴贴事件(群+消息+贴手+接收人+档位)只记录一次: 发送确认、实时回调、
        // 扫描补录以及 status/emotion 双轨重复触发时, 不再重复写 water/record
        String logKey = LOG_GATE_PREFIX + cid + "|" + messageId + "|" + giver + "|" + senderUid
                + "|" + emotionId;
        if (DdRecord.hasKey(logKey)) {
            return;
        }
        DdRecord.markKey(logKey);
        String receiver = (senderName == null || senderName.isEmpty())
                ? DdGroupCache.memberName(cid, senderUid) : senderName;
        String group = DdGroupCache.groupName(cid);
        String giverName = DdGroupCache.memberName(cid, giver);
        String content = DdRecord.messageContent(messageText);
        String runtime = "群=" + group + "(" + cid + ")"
                + " 用户=" + giverName + "(" + giver + ")"
                + " 消息=\"" + content + "\"(" + messageId + ")"
                + " 接收=" + receiver + "(" + senderUid + ")"
                + " 档位=" + energy + "g"
                + (progress == null ? "" : " " + progress);
        if (selfUid > 0L && giver == selfUid) {
            // 消息由 receiver 发出, 我贴的是 receiver 的消息; 贴送在发送确认时累计
            DdWater.log("群内贴贴", "群[" + group + "]我给成员[" + receiver + "]的消息[" + content + "]贴"
                            + energy + "g" + (progress == null ? "" : "（" + progress + "）"), runtime);
        } else {
            // 别人贴在我的消息上, 首次有效档位计入贴收
            if (selfUid > 0L && senderUid == selfUid && event.optBoolean("first", false)) {
                DdStatistics.addReceived(energy);
            }
            // 消息由 receiver 发出, giver 贴的是 receiver 的消息
            DdRecord.record("贴贴观察", "群[" + group + "]成员[" + giverName + "]给成员[" + receiver
                    + "]的消息[" + content + "]贴" + energy + "g", runtime);
        }
    }

    private static JSONObject buildRecord(long messageId, long createdAt, long senderUid,
                                          String senderName, JSONObject interaction,
                                          String messageText) {
        JSONObject record = new JSONObject();
        try {
            record.put("messageId", messageId);
            record.put("createdAt", Math.max(0L, createdAt));
            record.put("senderUid", Math.max(0L, senderUid));
            record.put("senderName", senderName == null ? "" : senderName);
            record.put("messageText", messageText == null ? "" : messageText);
            record.put("rawInteraction", interaction);
            record.put("emotions", buildEmotions(interaction.optJSONArray("sampleEmotions")));
            buildGivers(record);
        } catch (Throwable ignored) {
        }
        return record;
    }

    private static JSONArray buildEmotions(JSONArray samples) {
        Map<String, JSONObject> byId = new LinkedHashMap<>();
        if (samples != null) {
            for (int i = 0; i < samples.length(); i++) {
                JSONObject sample = samples.optJSONObject(i);
                if (sample == null) {
                    continue;
                }
                JSONObject textEmotion = sample.optJSONObject("textEmotion");
                String emotionId = textEmotion == null ? "" : textEmotion.optString("emotionId", "");
                if (emotionId.isEmpty()) {
                    continue;
                }
                try {
                    JSONObject target = byId.get(emotionId);
                    if (target == null) {
                        target = new JSONObject();
                        target.put("emotionId", emotionId);
                        target.put("emotionName", textEmotion.optString("emotionName", ""));
                        // 普通表情(到此/已完成等)没有能量字段, 记为 0 而不是当成 1g 贴贴
                        JSONObject extension = textEmotion.optJSONObject("extension");
                        int energy = extension == null ? 0 : Math.max(0, extension.optInt("energy", 0));
                        target.put("energy", energy);
                        target.put("uids", new JSONArray());
                        byId.put(emotionId, target);
                    }
                    JSONArray targetUids = target.optJSONArray("uids");
                    JSONArray uids = sample.optJSONArray("uids");
                    if (targetUids != null && uids != null) {
                        for (int j = 0; j < uids.length(); j++) {
                            long uid = uids.optLong(j, 0L);
                            if (uid > 0L && !containsUid(targetUids, uid)) {
                                targetUids.put(uid);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        JSONArray result = new JSONArray();
        for (JSONObject value : byId.values()) {
            result.put(value);
        }
        return result;
    }

    /** 合并单条消息: 按 messageId 更新行记录, 只增加 uid/能量, 不用较小值覆盖旧值。 */
    private static boolean mergeMessage(String cid, String date, JSONObject incoming) {
        return mergeMessage(cid, date, incoming, null);
    }

    /**
     * 合并单条消息, 并把本次新增的 givers 事件收集到 addedGifts, 用于只输出一次观察日志。
     */
    private static boolean mergeMessage(String cid, String date, JSONObject incoming,
                                        List<JSONObject> addedGifts) {
        return mergeMessage(emotionFile(cid, date), incoming, addedGifts);
    }

    /** 普通消息只按 messageId 追加或补全发送者信息, 不因撤回而删除。 */
    private static boolean mergeNormalMessage(String cid, String date, JSONObject incoming) {
        return mergeMessage(normalFile(cid, date), incoming, null);
    }

    private static boolean mergeMessage(File file, JSONObject incoming,
                                        List<JSONObject> addedGifts) {
        JSONArray messages = readMessages(file);
        long messageId = incoming.optLong("messageId", 0L);
        JSONObject existing = null;
        for (int i = 0; i < messages.length(); i++) {
            JSONObject item = messages.optJSONObject(i);
            if (item != null && item.optLong("messageId", 0L) == messageId) {
                existing = item;
                break;
            }
        }
        boolean changed = false;
        try {
            if (existing == null) {
                messages.put(incoming);
                changed = true;
                if (addedGifts != null) {
                    JSONArray incomingGivers = incoming.optJSONArray("givers");
                    if (incomingGivers != null) {
                        for (int i = 0; i < incomingGivers.length(); i++) {
                            JSONObject event = incomingGivers.optJSONObject(i);
                            if (event != null) {
                                addedGifts.add(event);
                            }
                        }
                    }
                }
            } else {
                changed = mergeRecord(existing, incoming, addedGifts);
            }
            if (changed) {
                writeMessages(file, messages);
            }
        } catch (Throwable ignored) {
        }
        return changed;
    }

    private static boolean mergeRecord(JSONObject existing, JSONObject incoming) {
        return mergeRecord(existing, incoming, null);
    }

    private static boolean mergeRecord(JSONObject existing, JSONObject incoming,
                                       List<JSONObject> addedGifts) {
        boolean changed = false;
        try {
            if (existing.optLong("createdAt", 0L) <= 0L && incoming.optLong("createdAt", 0L) > 0L) {
                existing.put("createdAt", incoming.optLong("createdAt"));
                changed = true;
            }
            if (existing.optLong("senderUid", 0L) <= 0L && incoming.optLong("senderUid", 0L) > 0L) {
                existing.put("senderUid", incoming.optLong("senderUid"));
                changed = true;
            }
            if (existing.optString("senderName", "").isEmpty()
                    && !incoming.optString("senderName", "").isEmpty()) {
                existing.put("senderName", incoming.optString("senderName"));
                changed = true;
            }
            if (existing.optString("messageText", "").isEmpty()
                    && !incoming.optString("messageText", "").isEmpty()) {
                existing.put("messageText", incoming.optString("messageText"));
                changed = true;
            }
            if (!existing.has("rawInteraction") && incoming.has("rawInteraction")) {
                existing.put("rawInteraction", incoming.opt("rawInteraction"));
                changed = true;
            }
            JSONArray emotions = existing.optJSONArray("emotions");
            if (emotions == null) {
                emotions = new JSONArray();
                existing.put("emotions", emotions);
            }
            JSONArray incomingEmotions = incoming.optJSONArray("emotions");
            if (incomingEmotions != null) {
                for (int i = 0; i < incomingEmotions.length(); i++) {
                    JSONObject add = incomingEmotions.optJSONObject(i);
                    if (add == null) {
                        continue;
                    }
                    String emotionId = add.optString("emotionId", "");
                    JSONObject target = null;
                    for (int j = 0; j < emotions.length(); j++) {
                        JSONObject item = emotions.optJSONObject(j);
                        if (item != null && emotionId.equals(item.optString("emotionId", ""))) {
                            target = item;
                            break;
                        }
                    }
                    if (target == null) {
                        emotions.put(add);
                        changed = true;
                        continue;
                    }
                    int oldEnergy = target.optInt("energy", 0);
                    int newEnergy = add.optInt("energy", 0);
                    if (newEnergy > oldEnergy) {
                        target.put("energy", newEnergy);
                        changed = true;
                    }
                    JSONArray uids = target.optJSONArray("uids");
                    JSONArray addUids = add.optJSONArray("uids");
                    if (uids != null && addUids != null) {
                        for (int j = 0; j < addUids.length(); j++) {
                            long uid = addUids.optLong(j, 0L);
                            if (uid > 0L && !containsUid(uids, uid)) {
                                uids.put(uid);
                                changed = true;
                            }
                        }
                    }
                }
            }
            JSONArray givers = existing.optJSONArray("givers");
            if (givers == null) {
                givers = new JSONArray();
                existing.put("givers", givers);
            }
            JSONArray incomingGivers = incoming.optJSONArray("givers");
            if (incomingGivers != null) {
                for (int i = 0; i < incomingGivers.length(); i++) {
                    JSONObject add = incomingGivers.optJSONObject(i);
                    if (add == null) {
                        continue;
                    }
                    long uid = add.optLong("uid", 0L);
                    String emotionId = add.optString("emotionId", "");
                    if (uid <= 0L || emotionId.isEmpty()) {
                        continue;
                    }
                    boolean anyByUid = false;
                    boolean sameEvent = false;
                    for (int j = 0; j < givers.length(); j++) {
                        JSONObject item = givers.optJSONObject(j);
                        if (item == null || item.optLong("uid", 0L) != uid) {
                            continue;
                        }
                        anyByUid = true;
                        if (emotionId.equals(item.optString("emotionId", ""))) {
                            sameEvent = true;
                            break;
                        }
                    }
                    if (sameEvent) {
                        // 同档位重复贴会取消该表情, 保留首条有效记录, 不做更新
                        continue;
                    }
                    JSONObject event = new JSONObject();
                    event.put("uid", uid);
                    event.put("emotionId", emotionId);
                    event.put("energy", add.optInt("energy", 0));
                    // 同一用户在同一消息上的首个档位记 first=true, 之后都是无效赠送
                    event.put("first", !anyByUid);
                    // 贴贴时间统一记在 updatedAt
                    long ts = add.optLong("updatedAt", 0L);
                    event.put("updatedAt", ts > 0L ? ts : System.currentTimeMillis());
                    givers.put(event);
                    changed = true;
                    if (addedGifts != null) {
                        addedGifts.add(event);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return changed;
    }

    /**
     * 由 emotions 生成贴贴事件: 每条 {uid, emotionId, energy, first, updatedAt}。
     * 同一消息同一用户首次出现的档位记 first=true, 后续档位记 first=false。
     */
    private static void buildGivers(JSONObject record) {
        Map<Long, Boolean> seenUid = new LinkedHashMap<>();
        JSONArray events = new JSONArray();
        JSONArray emotions = record.optJSONArray("emotions");
        if (emotions != null) {
            for (int i = 0; i < emotions.length(); i++) {
                JSONObject emotion = emotions.optJSONObject(i);
                if (emotion == null) {
                    continue;
                }
                String emotionId = emotion.optString("emotionId", "");
                int energy = emotion.optInt("energy", 0);
                JSONArray uids = emotion.optJSONArray("uids");
                // 没有能量的普通表情不参与贴手记录, 否则会被当成 0/1g 贴贴统计
                if (emotionId.isEmpty() || uids == null || energy <= 0) {
                    continue;
                }
                for (int j = 0; j < uids.length(); j++) {
                    long uid = uids.optLong(j, 0L);
                    if (uid <= 0L) {
                        continue;
                    }
                    boolean first = !seenUid.containsKey(uid);
                    seenUid.put(uid, true);
                    try {
                        JSONObject event = new JSONObject();
                        event.put("uid", uid);
                        event.put("emotionId", emotionId);
                        event.put("energy", energy);
                        event.put("first", first);
                        event.put("updatedAt", System.currentTimeMillis());
                        events.put(event);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        try {
            record.put("givers", events);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 统计今天 cid 群中与 pivotUid 的互贴能量。
     *
     * <p>返回: 对方 uid -> int[2], 其中 [0] 是 pivotUid 给对方的能量(pivot->other),
     * [1] 是对方给 pivotUid 的能量(other->pivot)。只统计当天 first=true 的事件,
     * 按 updatedAt 先后对每对(贴出人->接收人)累计, 超过每日上限的事件无效跳过。</p>
     */
    public static synchronized Map<Long, int[]> loadPairEmotions(String cid, long pivotUid, int dailyLimit) {
        Map<Long, int[]> result = new LinkedHashMap<>();
        if (cid == null || cid.isEmpty() || pivotUid <= 0L) {
            return result;
        }
        for (Gift gift : effectiveGifts(cid, dailyLimit)) {
            if (gift.giver == pivotUid && gift.receiver != pivotUid) {
                int[] v = result.get(gift.receiver);
                if (v == null) {
                    v = new int[2];
                    result.put(gift.receiver, v);
                }
                v[0] += gift.energy;
            } else if (gift.receiver == pivotUid && gift.giver != pivotUid) {
                int[] v = result.get(gift.giver);
                if (v == null) {
                    v = new int[2];
                    result.put(gift.giver, v);
                }
                v[1] += gift.energy;
            }
        }
        return result;
    }

    /**
     * 当天有效贴贴事件明细(按时间升序), 供差异树展开到单条记录。
     * 每项字段: giverUid / receiverUid / energy / time。
     */
    public static synchronized JSONArray loadGiftEvents(String cid, int dailyLimit) {
        JSONArray events = new JSONArray();
        if (cid == null || cid.isEmpty()) {
            return events;
        }
        for (Gift gift : effectiveGifts(cid, dailyLimit)) {
            try {
                JSONObject item = new JSONObject();
                item.put("giverUid", gift.giver);
                item.put("receiverUid", gift.receiver);
                item.put("energy", gift.energy);
                item.put("time", gift.time);
                events.put(item);
            } catch (Throwable ignored) {
            }
        }
        return events;
    }

    /**
     * 统计今天 cid 群中每个成员的贴贴总量。
     *
     * <p>返回: uid -> int[2], 其中 [0] 是该 uid 贴给所有人的能量(uid->all),
     * [1] 是所有人贴给该 uid 的能量(all->uid)。只统计当天 first=true 的事件,
     * 按 updatedAt 先后对每对(贴出人->接收人)累计, 超过每日上限的事件无效跳过。</p>
     */
    public static synchronized Map<Long, int[]> loadMemberTotals(String cid, int dailyLimit) {
        Map<Long, int[]> result = new LinkedHashMap<>();
        if (cid == null || cid.isEmpty()) {
            return result;
        }
        for (Gift gift : effectiveGifts(cid, dailyLimit)) {
            int[] g = result.get(gift.giver);
            if (g == null) {
                g = new int[2];
                result.put(gift.giver, g);
            }
            g[0] += gift.energy;
            int[] r = result.get(gift.receiver);
            if (r == null) {
                r = new int[2];
                result.put(gift.receiver, r);
            }
            r[1] += gift.energy;
        }
        return result;
    }

    /** 合并 normal_messages 与 emotion_messages 的全部保留日期，按消息时间最新到最旧返回。 */
    public static synchronized JSONArray loadStoredMessages(String cid) {
        Map<Long, JSONObject> merged = new LinkedHashMap<>();
        if (cid == null || cid.isEmpty()) {
            return new JSONArray();
        }
        mergeStoredDir(merged, normalDir(), cid, false);
        mergeStoredDir(merged, emotionDir(), cid, true);
        List<JSONObject> ordered = new ArrayList<>(merged.values());
        Collections.sort(ordered, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject left, JSONObject right) {
                int byTime = Long.compare(right.optLong("createdAt", 0L),
                        left.optLong("createdAt", 0L));
                if (byTime != 0) {
                    return byTime;
                }
                return Long.compare(right.optLong("messageId", 0L),
                        left.optLong("messageId", 0L));
            }
        });
        JSONArray result = new JSONArray();
        for (JSONObject item : ordered) {
            result.put(item);
        }
        return result;
    }

    public static synchronized JSONObject loadStoredMessage(String cid, long messageId) {
        JSONArray messages = loadStoredMessages(cid);
        for (int i = 0; i < messages.length(); i++) {
            JSONObject item = messages.optJSONObject(i);
            if (item != null && item.optLong("messageId", 0L) == messageId) {
                return item;
            }
        }
        return null;
    }

    private static void mergeStoredDir(Map<Long, JSONObject> target, File dir, String cid,
                                       boolean emotion) {
        String prefix = safe(cid) + "_";
        for (File file : messageFiles(dir, prefix)) {
            String date = messageFileDate(file);
            JSONArray messages = readMessages(file);
            for (int i = 0; i < messages.length(); i++) {
                JSONObject item = messages.optJSONObject(i);
                long messageId = item == null ? 0L : item.optLong("messageId", 0L);
                if (item == null || messageId <= 0L) {
                    continue;
                }
                try {
                    JSONObject incoming = new JSONObject(item.toString());
                    incoming.put("_journalDate", date);
                    JSONObject existing = target.get(messageId);
                    if (existing == null) {
                        target.put(messageId, incoming);
                    } else if (emotion) {
                        // 普通消息提供发送者/正文，贴贴文件中的 givers 和服务端时间优先。
                        JSONObject combined = new JSONObject(existing.toString());
                        Iterator<String> keys = incoming.keys();
                        while (keys.hasNext()) {
                            String key = keys.next();
                            combined.put(key, incoming.opt(key));
                        }
                        if (combined.optLong("createdAt", 0L) <= 0L) {
                            combined.put("createdAt", existing.optLong("createdAt", 0L));
                        }
                        if (combined.optLong("senderUid", 0L) <= 0L) {
                            combined.put("senderUid", existing.optLong("senderUid", 0L));
                        }
                        if (combined.optString("senderName", "").isEmpty()) {
                            combined.put("senderName", existing.optString("senderName", ""));
                        }
                        if (combined.optString("messageText", "").isEmpty()) {
                            combined.put("messageText", existing.optString("messageText", ""));
                        }
                        target.put(messageId, combined);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static StoredMessage findStoredEmotionMessage(String cid, long messageId) {
        StoredMessage found = null;
        String prefix = safe(cid) + "_";
        for (File file : messageFiles(emotionDir(), prefix)) {
            JSONArray messages = readMessages(file);
            for (int i = 0; i < messages.length(); i++) {
                JSONObject item = messages.optJSONObject(i);
                if (item != null && item.optLong("messageId", 0L) == messageId) {
                    found = new StoredMessage(file, item);
                }
            }
        }
        return found;
    }

    private static List<File> messageFiles(File dir, String prefix) {
        List<File> result = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file != null && file.isFile() && file.getName().startsWith(prefix)
                        && file.getName().endsWith(".txt")) {
                    result.add(file);
                }
            }
        }
        Collections.sort(result, new Comparator<File>() {
            @Override
            public int compare(File left, File right) {
                return left.getName().compareTo(right.getName());
            }
        });
        return result;
    }

    private static String messageFileDate(File file) {
        String name = file.getName();
        return name.length() >= 14 ? name.substring(name.length() - 14, name.length() - 4) : "";
    }

    private static final class StoredMessage {
        final File file;
        final JSONObject value;

        StoredMessage(File file, JSONObject value) {
            this.file = file;
            this.value = value;
        }
    }

    /** 读取某群当天的贴贴记录(只读), 供核贴统计使用。 */
    public static synchronized JSONArray loadTodayMessages(String cid) {
        if (cid == null || cid.isEmpty()) {
            return new JSONArray();
        }
        return readMessages(emotionFile(cid, today()));
    }

    /**
     * 统计某群当天所有“首次有效”贴贴事件的能量总和。
     */
    public static synchronized int todayTotalEnergy(String cid) {
        int total = 0;
        if (cid == null || cid.isEmpty()) {
            return total;
        }
        Set<String> journalGifts = new LinkedHashSet<>();
        for (File file : statEmotionFiles(cid)) {
            JSONArray messages = readMessages(file);
            for (int i = 0; i < messages.length(); i++) {
                JSONObject msg = messages.optJSONObject(i);
                if (msg == null) {
                    continue;
                }
                JSONArray givers = msg.optJSONArray("givers");
                if (givers == null) {
                    continue;
                }
                for (int j = 0; j < givers.length(); j++) {
                    JSONObject giver = givers.optJSONObject(j);
                    if (giver == null || !isFirstGift(giver)) {
                        continue;
                    }
                    // 同一贴贴事件出现在多个日期文件时只算一次
                    if (!journalGifts.add(giftKey(msg.optLong("messageId", 0L),
                            giver.optLong("uid", 0L), msg.optLong("senderUid", 0L),
                            giver.optString("emotionId", "")))) {
                        continue;
                    }
                    // 只累计贴贴时间属于当天的事件(按 updatedAt)
                    if (isTodayGift(giver)) {
                        total += giverEnergy(giver);
                    }
                }
            }
        }
        JSONArray operations = DdRecord.loadNonTodayEmotions();
        for (int i = 0; i < operations.length(); i++) {
            JSONObject operation = operations.optJSONObject(i);
            if (operation == null || !cid.equals(operation.optString("cid", ""))) {
                continue;
            }
            String key = giftKey(operation.optLong("messageId", 0L),
                    operation.optLong("giverUid", 0L), operation.optLong("receiverUid", 0L),
                    operation.optString("emotionId", ""));
            if (!journalGifts.contains(key)) {
                total += Math.max(0, operation.optInt("energy", 0));
            }
        }
        return total;
    }

    /**
     * 统计某群当天参与贴贴的不同人数(按贴手 uid 去重, 含自己)。
     */
    public static synchronized int todayParticipants(String cid) {
        if (cid == null || cid.isEmpty()) {
            return 0;
        }
        Set<Long> uids = new LinkedHashSet<>();
        for (File file : statEmotionFiles(cid)) {
            JSONArray messages = readMessages(file);
            for (int i = 0; i < messages.length(); i++) {
                JSONObject msg = messages.optJSONObject(i);
                if (msg == null) {
                    continue;
                }
                JSONArray givers = msg.optJSONArray("givers");
                if (givers == null) {
                    continue;
                }
                for (int j = 0; j < givers.length(); j++) {
                    JSONObject giver = givers.optJSONObject(j);
                    if (giver == null || !isTodayGift(giver)) {
                        continue;
                    }
                    long uid = giver.optLong("uid", 0L);
                    if (uid > 0L) {
                        uids.add(uid);
                    }
                }
            }
        }
        return uids.size();
    }

    /**
     * 读取当天某群中指定用户“首次有效”的贴贴事件, 返回 messageId -> 档位集合。
     *
     * <p>用于判断“我是否已经给这条消息贴过、贴的是哪个档位”。直接以 status.json
     * 中今天的贴贴操作记录为依据, 不再每次回溯 emotion_messages; status 缺失时
     * 会在任务开始前按回溯天数从 emotion_messages 补写。</p>
     */
    public static synchronized Map<Long, Set<String>> loadSelfGifts(String cid, long uid) {
        Map<Long, Set<String>> result = new LinkedHashMap<>();
        if (cid == null || cid.isEmpty() || uid <= 0L) {
            return result;
        }
        String safeCid = safe(cid);
        JSONArray operations = DdRecord.loadEmotionOperations();
        for (int i = 0; i < operations.length(); i++) {
            JSONObject operation = operations.optJSONObject(i);
            if (operation == null || operation.optLong("giverUid", 0L) != uid) {
                continue;
            }
            String opCid = operation.optString("cid", "");
            if (!cid.equals(opCid) && !safeCid.equals(opCid)) {
                continue;
            }
            long messageId = operation.optLong("messageId", 0L);
            String emotionId = operation.optString("emotionId", "");
            if (messageId <= 0L || emotionId.isEmpty()
                    || operation.optInt("energy", 0) <= 0) {
                continue;
            }
            Set<String> tiers = result.get(messageId);
            if (tiers == null) {
                tiers = new LinkedHashSet<>();
                result.put(messageId, tiers);
            }
            tiers.add(emotionId);
        }
        return result;
    }

    /** 盲贴可选昨天时，同时读取昨天的首次有效贴，避免跨天重复发送。 */
    public static synchronized Map<Long, Set<String>> loadSelfGiftsForBlind(
            String cid, long uid, boolean includeYesterday) {
        Map<Long, Set<String>> result = loadSelfGifts(cid, uid);
        if (!includeYesterday || cid == null || cid.isEmpty() || uid <= 0L) {
            return result;
        }
        java.util.Calendar calendar = java.util.Calendar.getInstance();
        calendar.add(java.util.Calendar.DAY_OF_YEAR, -1);
        String yesterday = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                .format(calendar.getTime());
        JSONArray messages = readMessages(emotionFile(cid, yesterday));
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null) {
                continue;
            }
            long messageId = message.optLong("messageId", 0L);
            JSONArray givers = message.optJSONArray("givers");
            if (messageId <= 0L || givers == null) {
                continue;
            }
            for (int j = 0; j < givers.length(); j++) {
                JSONObject giver = givers.optJSONObject(j);
                if (giver == null || giver.optLong("uid", 0L) != uid || !isFirstGift(giver)) {
                    continue;
                }
                String emotionId = giver.optString("emotionId", "");
                if (!emotionId.isEmpty()) {
                    result.computeIfAbsent(messageId, key -> new LinkedHashSet<>()).add(emotionId);
                }
            }
        }
        return result;
    }

    /**
     * 统计当天指定贴出人给每个接收人的实际有效贴贴能量, 覆盖所有群。
     *
     * <p>A 给 B 的每日上限是跨群共享的, 直接以 status.json 中今天的贴贴操作记录
     * 为依据(当天消息与非当天消息统一记录, 并已按关系去重), 不再每次回溯 emotion_messages;
     * status 被删除时由任务开始前的回溯补写从 emotion_messages 恢复。</p>
     *
     * @return 接收人 uid -> 当天已给能量
     */
    public static synchronized Map<Long, Integer> loadGivenTotals(long giverUid) {
        Map<Long, Integer> totals = new LinkedHashMap<>();
        if (giverUid <= 0L) {
            return totals;
        }
        Set<String> seen = new LinkedHashSet<>();
        JSONArray operations = DdRecord.loadEmotionOperations();
        for (int i = 0; i < operations.length(); i++) {
            JSONObject operation = operations.optJSONObject(i);
            if (operation == null || operation.optLong("giverUid", 0L) != giverUid) {
                continue;
            }
            long receiver = operation.optLong("receiverUid", 0L);
            int energy = operation.optInt("energy", 0);
            if (receiver <= 0L || energy <= 0) {
                continue;
            }
            String key = giftKey(operation.optLong("messageId", 0L), giverUid, receiver,
                    operation.optString("emotionId", ""));
            if (!seen.add(key)) {
                continue;
            }
            Integer old = totals.get(receiver);
            totals.put(receiver, old == null ? energy : old + energy);
        }
        return totals;
    }

    /** 单条有效赠送事件, 用于按 updatedAt 顺序累计并应用每日上限。 */
    private static final class Gift {        final long giver;
        final long receiver;
        final int energy;
        final long time;

        Gift(long giver, long receiver, int energy, long time) {
            this.giver = giver;
            this.receiver = receiver;
            this.energy = energy;
            this.time = time;
        }
    }

    /**
     * 读取当天明细全部 first=true 赠送事件, 并合并 status 中今天对非当天消息的操作;
     * 按实际操作时间升序排列, 同一对(贴出人 UID->接收人 UID)按顺序累计,
     * 加上去超过 dailyLimit 的事件视为无效并跳过,
     * 之后仍不超过上限的事件继续计入。dailyLimit<=0 表示不限制。
     */
    private static List<Gift> effectiveGifts(String cid, int dailyLimit) {
        List<Gift> gifts = new ArrayList<>();
        Set<String> journalGifts = new LinkedHashSet<>();
        for (File file : statEmotionFiles(cid)) {
            JSONArray messages = readMessages(file);
            for (int i = 0; i < messages.length(); i++) {
                JSONObject msg = messages.optJSONObject(i);
                if (msg == null) {
                    continue;
                }
                long receiver = msg.optLong("senderUid", 0L);
                if (receiver <= 0L) {
                    continue;
                }
                long createdAt = msg.optLong("createdAt", 0L);
                JSONArray givers = msg.optJSONArray("givers");
                if (givers == null) {
                    continue;
                }
                for (int j = 0; j < givers.length(); j++) {
                    JSONObject giver = givers.optJSONObject(j);
                    if (giver == null) {
                        continue;
                    }
                    long giverUid = giver.optLong("uid", 0L);
                    int energy = giverEnergy(giver);
                    if (giverUid <= 0L || energy <= 0 || !isFirstGift(giver)) {
                        continue;
                    }
                    long time = giverTime(giver);
                    if (time <= 0L) {
                        time = createdAt;
                    }
                    // 同一贴贴事件出现在多个日期文件时只算一次
                    if (!journalGifts.add(giftKey(msg.optLong("messageId", 0L), giverUid, receiver,
                            giver.optString("emotionId", "")))) {
                        continue;
                    }
                    // 有效贴贴按贴贴时间归属当天(按 updatedAt)
                    if (time <= 0L || !isToday(time)) {
                        continue;
                    }
                    gifts.add(new Gift(giverUid, receiver, energy, time));
                }
            }
        }
        JSONArray operations = DdRecord.loadNonTodayEmotions();
        for (int i = 0; i < operations.length(); i++) {
            JSONObject operation = operations.optJSONObject(i);
            if (operation == null || !cid.equals(operation.optString("cid", ""))) {
                continue;
            }
            long giverUid = operation.optLong("giverUid", 0L);
            long receiver = operation.optLong("receiverUid", 0L);
            int energy = operation.optInt("energy", 0);
            if (giverUid <= 0L || receiver <= 0L || energy <= 0) {
                continue;
            }
            String key = giftKey(operation.optLong("messageId", 0L), giverUid, receiver,
                    operation.optString("emotionId", ""));
            if (journalGifts.contains(key)) {
                continue;
            }
            gifts.add(new Gift(giverUid, receiver, energy,
                    operation.optLong("operatedAt", System.currentTimeMillis())));
        }
        // 当天明细按 updatedAt、非当天消息操作按 operatedAt 统一排序; 相同时间保持原顺序
        gifts.sort((a, b) -> Long.compare(a.time, b.time));
        if (dailyLimit <= 0) {
            return gifts;
        }
        Map<String, Integer> used = new LinkedHashMap<>();
        List<Gift> kept = new ArrayList<>();
        for (Gift gift : gifts) {
            String key = gift.giver + "|" + gift.receiver;
            int current = used.containsKey(key) ? used.get(key) : 0;
            if (current + gift.energy > dailyLimit) {
                // 加上这一条会超过每日上限, 本次贴贴不产生有效能量
                continue;
            }
            used.put(key, current + gift.energy);
            kept.add(gift);
        }
        return kept;
    }

    /**
     * 查询并保存某群当天日榜和最新总榜, 全部群汇总到两个文件里。
     * 同时写入群缓存(设置页榜单/浇水提醒使用), 返回当天日榜数组。
     */
    public static synchronized JSONArray archiveWaterRanks(String cid, long cooperateId, String bizType,
                                                           DdLwpClient client, long remainEnergy) {
        JSONArray empty = new JSONArray();
        if (cid == null || cid.isEmpty() || cooperateId <= 0L || client == null) {
            return empty;
        }
        JSONArray daily = fetchAllPages(client, cid, cooperateId, bizType, true);
        JSONArray total = fetchAllPages(client, cid, cooperateId, bizType, false);
        long now = System.currentTimeMillis();
        if (daily.length() > 0) {
            writeRank(cid, cooperateId, "daily", daily);
            DdGroupCache.saveWaterRank(cid, now, daily, remainEnergy);
        }
        if (total.length() > 0) {
            writeRank(cid, cooperateId, "total", total);
            DdGroupCache.saveWaterTotalRank(cid, now, total, remainEnergy);
        }
        DdRuntime.log("浇水记录", cid + " 日榜=" + daily.length() + " 总榜=" + total.length());
        return daily;
    }

    /** 设置页手动查询榜单时也写入历史, 避免只有执行任务才累计。 */
    public static synchronized void archiveWaterRank(String cid, boolean totalRank, JSONArray rank) {
        if (cid == null || cid.isEmpty() || rank == null || rank.length() == 0) {
            return;
        }
        writeRank(cid, 0L, totalRank ? "total" : "daily", rank);
    }

    /** 总榜写入 total.json, 日榜写入当天 yyyy-MM-dd.json, 按群覆盖。 */
    private static void writeRank(String cid, long cooperateId, String type, JSONArray rank) {
        boolean total = "total".equals(type);
        File file = total ? totalFile() : dailyFile(today());
        JSONObject root = readJson(file);
        try {
            JSONObject groups = root.optJSONObject("groups");
            if (groups == null) {
                groups = new JSONObject();
                root.put("groups", groups);
            }
            JSONObject value = new JSONObject();
            value.put("cid", cid);
            if (cooperateId > 0L) {
                value.put("cooperateId", cooperateId);
            }
            value.put("time", System.currentTimeMillis());
            value.put("list", rank);
            groups.put(cid, value);
            root.put("updatedAt", System.currentTimeMillis());
            if (!total) {
                root.put("date", today());
            }
            writeJson(file, root);
        } catch (Throwable ignored) {
        }
    }

    private static JSONArray fetchAllPages(DdLwpClient client, String cid, long cooperateId,
                                           String bizType, boolean daily) {
        JSONArray all = new JSONArray();
        for (int page = 1; page <= 20; page++) {
            JSONObject result = daily
                    ? client.queryDailyRankPage(cid, cooperateId, page, bizType)
                    : client.queryTotalRankPage(cid, cooperateId, page, bizType);
            if (result == null) {
                break;
            }
            JSONArray list = result.optJSONArray("list");
            if (list == null || list.length() == 0) {
                break;
            }
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item != null) {
                    all.put(item);
                }
            }
            if (!result.optBoolean("hasMore", false)) {
                break;
            }
        }
        return all;
    }

    /** 把 TopicInteractionObject/SampleEmotionObject 等宿主对象完整展开成 JSON。 */
    static JSONObject jsonObject(Object value, int depth) {
        Object json = jsonValue(value, depth);
        return json instanceof JSONObject ? (JSONObject) json : null;
    }

    private static Object jsonValue(Object value, int depth) {
        if (value == null || value instanceof String || value instanceof Number
                || value instanceof Boolean || value instanceof JSONObject
                || value instanceof JSONArray) {
            return value;
        }
        if (depth > 6) {
            return null;
        }
        try {
            if (value instanceof Map) {
                JSONObject json = new JSONObject();
                for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                    json.put(String.valueOf(entry.getKey()), jsonValue(entry.getValue(), depth + 1));
                }
                return json;
            }
            if (value instanceof Collection) {
                JSONArray array = new JSONArray();
                for (Object item : (Collection<?>) value) {
                    array.put(jsonValue(item, depth + 1));
                }
                return array;
            }
            if (value.getClass().isArray()) {
                JSONArray array = new JSONArray();
                for (int i = 0; i < Array.getLength(value); i++) {
                    array.put(jsonValue(Array.get(value, i), depth + 1));
                }
                return array;
            }
            if (value instanceof Enum || value.getClass().getName().startsWith("java.")) {
                return String.valueOf(value);
            }
            JSONObject json = new JSONObject();
            Class<?> type = value.getClass();
            while (type != null && type != Object.class) {
                for (Field field : type.getDeclaredFields()) {
                    if (field.isSynthetic() || java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    field.setAccessible(true);
                    String name = field.getName();
                    if (name.length() > 1 && name.charAt(0) == 'm'
                            && Character.isUpperCase(name.charAt(1))) {
                        name = Character.toLowerCase(name.charAt(1)) + name.substring(2);
                    }
                    json.put(name, jsonValue(field.get(value), depth + 1));
                }
                type = type.getSuperclass();
            }
            return json;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static JSONObject interactionOf(Object message) {
        Object extras = invokeAny(message, "getLocalExtras", "localExtras", "getExtension", "extension");
        if (!(extras instanceof Map)) {
            return null;
        }
        Object raw = ((Map<?, ?>) extras).get("interaction");
        if (raw == null) {
            return null;
        }
        try {
            if (raw instanceof JSONObject) {
                return (JSONObject) raw;
            }
            if (raw instanceof Map) {
                return new JSONObject((Map<?, ?>) raw);
            }
            String text = String.valueOf(raw);
            if (text.trim().startsWith("{")) {
                return new JSONObject(text);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object invokeAny(Object target, String... names) {
        if (target == null) {
            return null;
        }
        for (String name : names) {
            try {
                Method method = target.getClass().getMethod(name);
                method.setAccessible(true);
                return method.invoke(target);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static boolean containsUid(JSONArray array, long uid) {
        for (int i = 0; i < array.length(); i++) {
            if (array.optLong(i, 0L) == uid) {
                return true;
            }
        }
        return false;
    }

    /** 只统计首次有效赠送; 旧记录没有 first 字段时视为首次。 */
    /** 同一贴贴事件跨 emotion_messages 与 status 去重, 身份只使用双方 UID。 */
    private static String giftKey(long messageId, long giverUid, long receiverUid, String emotionId) {
        return messageId + "|" + giverUid + "|" + receiverUid + "|" + emotionId;
    }

    private static boolean isFirstGift(JSONObject giver) {
        return giver.optBoolean("first", true);
    }

    /** 新格式用 energy, 兼容旧格式的 totalEnergy。 */
    private static int giverEnergy(JSONObject giver) {
        return giver.has("energy") ? giver.optInt("energy", 0) : giver.optInt("totalEnergy", 0);
    }

    static boolean isToday(long time) {
        return today().equals(dateOf(time));
    }

    private static String today() {
        return dateOf(System.currentTimeMillis());
    }

    private static String dateOf(long time) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(time));
    }

    /** 统计回溯天数: 取基础配置“贴历史消息天数”, 0 表示只统计当天。 */
    private static int statLookbackDays() {
        try {
            return Math.max(0, DdConfigV2.INSTANCE.emotionHistoryDaysValue());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /** 统计用日期列表: 今天及往前最多 statLookbackDays() 天。 */
    private static List<String> statDates() {
        List<String> dates = new ArrayList<>();
        Calendar calendar = Calendar.getInstance();
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        int lookback = statLookbackDays();
        for (int i = 0; i <= lookback; i++) {
            dates.add(format.format(calendar.getTime()));
            calendar.add(Calendar.DAY_OF_YEAR, -1);
        }
        return dates;
    }

    /**
     * status 限额统计回溯用日期列表: 今天和昨天固定覆盖(“贴历史消息天数”为 0 时也是);
     * 配置大于 0 时再按该配置向前回溯 N 天(取 max(配置, 1))。
     * 昨天消息上的贴贴操作记在消息所在日期的文件里, 只看今天的文件会漏算
     * 已给能量/可贴消息数/可贴人数。
     */
    private static List<String> backfillDates() {
        List<String> dates = new ArrayList<>();
        Calendar calendar = Calendar.getInstance();
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        int lookback = backfillLookbackDays();
        for (int i = 0; i <= lookback; i++) {
            dates.add(format.format(calendar.getTime()));
            calendar.add(Calendar.DAY_OF_YEAR, -1);
        }
        return dates;
    }

    /** status 回溯向前天数: 至少 1 天(昨天), 配置“贴历史消息天数”大于 0 时取配置值。 */
    private static int backfillLookbackDays() {
        return Math.max(statLookbackDays(), 1);
    }

    /** 统计用某群 emotion_messages 文件列表: 今天及往前最多配置天数中存在且非空的文件。 */
    private static List<File> statEmotionFiles(String cid) {
        List<File> files = new ArrayList<>();
        if (cid == null || cid.isEmpty()) {
            return files;
        }
        for (String date : statDates()) {
            File file = emotionFile(cid, date);
            if (file.isFile()) {
                files.add(file);
            }
        }
        return files;
    }

    /** 供核贴等统计使用: 合并某群今天及往前最多配置天数的 emotion_messages 记录。 */
    static JSONArray loadMessagesForStats(String cid) {
        JSONArray all = new JSONArray();
        for (File file : statEmotionFiles(cid)) {
            JSONArray messages = readMessages(file);
            for (int i = 0; i < messages.length(); i++) {
                JSONObject item = messages.optJSONObject(i);
                if (item != null) {
                    all.put(item);
                }
            }
        }
        return all;
    }

    /** 按消息ID查找已归档消息(普通消息提供正文, 贴贴记录补全字段), 找不到返回 null。 */
    static JSONObject findStoredMessage(String cid, long messageId) {
        if (cid == null || cid.isEmpty() || messageId <= 0L) {
            return null;
        }
        JSONObject found = null;
        String prefix = safe(cid) + "_";
        for (int pass = 0; pass < 2; pass++) {
            File dir = pass == 0 ? normalDir() : emotionDir();
            for (File file : messageFiles(dir, prefix)) {
                JSONArray messages = readMessages(file);
                for (int i = 0; i < messages.length(); i++) {
                    JSONObject item = messages.optJSONObject(i);
                    if (item == null || item.optLong("messageId", 0L) != messageId) {
                        continue;
                    }
                    try {
                        if (found == null) {
                            found = new JSONObject(item.toString());
                        } else {
                            fillMissing(found, item, "messageText");
                            fillMissing(found, item, "createdAt");
                            fillMissing(found, item, "senderUid");
                            fillMissing(found, item, "senderName");
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return found;
    }

    private static void fillMissing(JSONObject target, JSONObject source, String key) {
        Object value = source.opt(key);
        if (value == null) {
            return;
        }
        if (value instanceof Number && ((Number) value).longValue() <= 0L) {
            return;
        }
        if (value instanceof String && ((String) value).isEmpty()) {
            return;
        }
        Object old = target.opt(key);
        boolean missing = old == null
                || (old instanceof Number && ((Number) old).longValue() <= 0L)
                || (old instanceof String && ((String) old).isEmpty());
        if (!missing) {
            return;
        }
        try {
            target.put(key, value);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 统计当天每个接收人(消息发送人)被多少个不同好友贴过能量, 跨群合并。
     *
     * <p>服务端对“同一接收人每天被多少个好友赠送能量”有上限, 达到后继续发送必然
     * 失败并弹提示, 发送前用 status.json 中的好友记录预判跳过; status 首次缺失时
     * 先按“贴历史消息天数”回溯 emotion_messages 补写。</p>
     */
    public static Map<Long, Set<Long>> giversByReceiverToday() {
        if (!DdRecord.isEmotionBackfilled() || DdRecord.isEmotionStatsEmpty()) {
            long selfUid = 0L;
            try {
                selfUid = DdAccount.load().optLong("uid", 0L);
            } catch (Throwable ignored) {
            }
            backfillStatusIfNeeded(selfUid);
        }
        return DdRecord.loadReceiverGivers();
    }

    /**
     * status 三项限额统计(已给能量/可贴消息数/可贴人数)全为空时, 视为 status 被删除或
     * 跨天重置, 按“应贴/贴情”同源统计口径回溯 emotion_messages, 把今天有效的贴贴操作、
     * 可贴消息数、可贴人数和接收人好友关系补写进 status;
     * 只要三项中任一有数据就不再回溯(包括模块贴的和手动补记的)。
     * 回溯范围取基础配置“贴历史消息天数”, 至少覆盖今天和昨天(昨天的消息今天被贴时
     * 操作记在昨天日期的文件里)。
     */
    public static synchronized void backfillStatusIfNeeded(long selfUid) {
        // 三项限额统计只要有数据, 说明 status 未被重置, 无需回溯
        if (!DdRecord.isEmotionStatsEmpty()) {
            DdRecord.markEmotionBackfilled();
            return;
        }
        // 三项全为空: 扫描历史消息补齐(已回溯过仍为空说明统计被清/字段缺失)
        if (DdRecord.isEmotionBackfilled()) {
            DdRuntime.log("贴贴记录", "status贴贴限额统计为空, 重新从历史消息回溯补齐");
        }
        JSONArray operations = new JSONArray();
        Map<Long, Set<Long>> receiverGivers = new LinkedHashMap<>();
        Set<String> seen = new LinkedHashSet<>();
        Set<String> dateSuffixes = new LinkedHashSet<>();
        for (String date : backfillDates()) {
            dateSuffixes.add("_" + date + ".txt");
        }
        File[] files = emotionDir().listFiles();
        if (files != null) {
            for (File file : files) {
                if (file == null || !file.isFile()) {
                    continue;
                }
                String name = file.getName();
                boolean inRange = false;
                for (String suffix : dateSuffixes) {
                    if (name.endsWith(suffix)) {
                        inRange = true;
                        break;
                    }
                }
                if (!inRange || name.length() <= 15) {
                    continue;
                }
                String cid = name.substring(0, name.length() - 15);
                JSONArray messages = readMessages(file);
                for (int i = 0; i < messages.length(); i++) {
                    JSONObject msg = messages.optJSONObject(i);
                    if (msg == null) {
                        continue;
                    }
                    long receiver = msg.optLong("senderUid", 0L);
                    long messageId = msg.optLong("messageId", 0L);
                    long createdAt = msg.optLong("createdAt", 0L);
                    JSONArray givers = msg.optJSONArray("givers");
                    if (receiver <= 0L || messageId <= 0L || givers == null) {
                        continue;
                    }
                    for (int j = 0; j < givers.length(); j++) {
                        JSONObject giver = givers.optJSONObject(j);
                        if (giver == null || !isFirstGift(giver)) {
                            continue;
                        }
                        long giverUid = giver.optLong("uid", 0L);
                        String emotionId = giver.optString("emotionId", "");
                        int energy = giverEnergy(giver);
                        if (giverUid <= 0L || emotionId.isEmpty() || energy <= 0) {
                            continue;
                        }
                        long time = giverTime(giver);
                        if (time <= 0L) {
                            time = createdAt;
                        }
                        // 只回溯当天发生的有效贴贴, 与应贴/贴情统计口径一致
                        if (time <= 0L || !isToday(time)) {
                            continue;
                        }
                        if (!seen.add(giftKey(messageId, giverUid, receiver, emotionId))) {
                            continue;
                        }
                        if (giverUid != receiver) {
                            receiverGivers.computeIfAbsent(receiver,
                                    key -> new LinkedHashSet<>()).add(giverUid);
                        }
                        if (selfUid > 0L && giverUid == selfUid) {
                            try {
                                JSONObject item = new JSONObject();
                                item.put("cid", cid);
                                item.put("messageId", messageId);
                                item.put("messageCreatedAt", Math.max(0L, createdAt));
                                item.put("giverUid", giverUid);
                                item.put("receiverUid", receiver);
                                item.put("emotionId", emotionId);
                                item.put("energy", energy);
                                item.put("operatedAt", time);
                                operations.put(item);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            }
        }
        // 旧版 status 里仅记录在 nonTodayEmotions 的操作一并并入统一操作记录
        JSONArray legacy = DdRecord.loadNonTodayEmotions();
        for (int i = 0; i < legacy.length(); i++) {
            JSONObject item = legacy.optJSONObject(i);
            if (item == null) {
                continue;
            }
            long messageId = item.optLong("messageId", 0L);
            long receiver = item.optLong("receiverUid", 0L);
            long giver = item.optLong("giverUid", 0L);
            String emotionId = item.optString("emotionId", "");
            int energy = item.optInt("energy", 0);
            if (messageId <= 0L || receiver <= 0L || giver <= 0L
                    || emotionId.isEmpty() || energy <= 0) {
                continue;
            }
            if (!seen.add(giftKey(messageId, giver, receiver, emotionId))) {
                continue;
            }
            if (giver != receiver) {
                receiverGivers.computeIfAbsent(receiver,
                        key -> new LinkedHashSet<>()).add(giver);
            }
            if (selfUid > 0L && giver == selfUid) {
                try {
                    operations.put(new JSONObject(item.toString()));
                } catch (Throwable ignored) {
                }
            }
        }
        DdRecord.applyEmotionBackfill(operations, receiverGivers);
        int pairCount = 0;
        for (Set<Long> givers : receiverGivers.values()) {
            pairCount += givers == null ? 0 : givers.size();
        }
        if (operations.length() > 0 || pairCount > 0) {
            DdRuntime.log("贴贴记录", "status首次回溯补写 我的贴贴=" + operations.length()
                    + " 好友关系=" + pairCount + " 回溯天数=" + backfillLookbackDays());
        }
    }

    /** 当天群内互贴明细, 供“应贴”页核对每人实际贴出/贴收。 */
    public static final class Interact {
        /** 贴出者 -> (接收人 -> 能量) */
        public final Map<Long, Map<Long, Integer>> given = new LinkedHashMap<>();
        /** 接收人 -> (贴出者 -> 能量) */
        public final Map<Long, Map<Long, Integer>> received = new LinkedHashMap<>();
    }

    /** 汇总当天群内每个人给谁贴了多少、被谁贴了多少, 自己贴自己的不计。 */
    public static Interact interactToday(String cid) {
        Interact result = new Interact();
        Set<String> seen = new LinkedHashSet<>();
        for (File file : statEmotionFiles(cid)) {
            JSONArray messages = readMessages(file);
            for (int i = 0; i < messages.length(); i++) {
                JSONObject message = messages.optJSONObject(i);
                if (message == null) {
                    continue;
                }
                long receiver = message.optLong("senderUid", 0L);
                long messageId = message.optLong("messageId", 0L);
                JSONArray givers = message.optJSONArray("givers");
                if (receiver <= 0L || givers == null) {
                    continue;
                }
                for (int j = 0; j < givers.length(); j++) {
                    JSONObject event = givers.optJSONObject(j);
                    if (event == null || !isTodayGift(event)) {
                        continue;
                    }
                    long giver = event.optLong("uid", 0L);
                    int energy = giverEnergy(event);
                    if (giver <= 0L || energy <= 0 || giver == receiver) {
                        continue;
                    }
                    // 同一贴贴事件出现在多个日期文件时只算一次
                    if (!seen.add(giftKey(messageId, giver, receiver,
                            event.optString("emotionId", "")))) {
                        continue;
                    }
                    addInteract(result.given, giver, receiver, energy);
                    addInteract(result.received, receiver, giver, energy);
                }
            }
        }
        return result;
    }

    private static void addInteract(Map<Long, Map<Long, Integer>> map, long outer,
                                    long inner, int energy) {
        Map<Long, Integer> row = map.get(outer);
        if (row == null) {
            row = new LinkedHashMap<>();
            map.put(outer, row);
        }
        Integer old = row.get(inner);
        row.put(inner, (old == null ? 0 : old) + energy);
    }

    private static File emotionDir() {
        return new File(DdConfig.getConfigDirectory(), "emotion_messages");
    }

    private static File emotionFile(String cid, String date) {
        return new File(emotionDir(), safe(cid) + "_" + date + ".txt");
    }

    private static File normalDir() {
        return new File(DdConfig.getConfigDirectory(), "normal_messages");
    }

    private static File normalFile(String cid, String date) {
        return new File(normalDir(), safe(cid) + "_" + date + ".txt");
    }

    private static File totalFile() {
        return new File(DdConfig.getConfigDirectory(), "water_rank_total.json");
    }

    private static File dailyFile(String date) {
        return new File(DdConfig.getLogDirectory(), "water_rank." + date + ".json");
    }

    /** 读取贴贴 .txt: 每行一条 JSON, 解析失败的行直接跳过。 */
    private static JSONArray readMessages(File file) {
        JSONArray messages = new JSONArray();
        String text = readText(file);
        if (text == null || text.isEmpty()) {
            return messages;
        }
        for (String line : text.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                messages.put(new JSONObject(trimmed));
            } catch (Throwable ignored) {
            }
        }
        return messages;
    }

    /** 写回贴贴 .txt: 每条记录一行 JSON。 */
    private static void writeMessages(File file, JSONArray messages) {
        StringBuilder content = new StringBuilder();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject item = messages.optJSONObject(i);
            if (item == null) {
                continue;
            }
            if (content.length() > 0) {
                content.append('\n');
            }
            content.append(item.toString());
        }
        writeText(file, content.toString());
    }

    private static String readText(File file) {
        try {
            if (file.exists()) {
                return FileUtil.readFromFile(file);
            }
            String relative = relativeToBase(file);
            for (File dir : DdConfig.getSharedDirectories()) {
                File candidate = new File(dir, relative);
                if (candidate.exists()) {
                    return FileUtil.readFromFile(candidate);
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static JSONObject readJson(File file) {
        String text = readText(file);
        try {
            if (!text.isEmpty()) {
                return new JSONObject(text);
            }
        } catch (Throwable ignored) {
        }
        return new JSONObject();
    }

    private static void writeJson(File file, JSONObject json) {
        writeText(file, json.toString());
    }

    /** 原子写入到第一个可写的共享目录: 先写临时文件, 再替换目标文件。 */
    private static void writeText(File file, String content) {
        String relative = relativeToBase(file);
        for (File dir : DdConfig.getSharedDirectories()) {
            try {
                File target = new File(dir, relative);
                File parent = target.getParentFile();
                if (parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                if (FileUtil.write2File(content, target)) {
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** 相对模块根目录的路径, 用于跨目录(如 log)定位同一文件。 */
    private static String relativeToBase(File file) {
        String base = DdConfig.getConfigDirectory().getPath().replace('\\', '/') + "/";
        String path = file.getPath().replace('\\', '/');
        return path.startsWith(base) ? path.substring(base.length()) : file.getName();
    }

    private static String safe(String cid) {
        return cid == null || cid.isEmpty() ? "unknown" : cid.replaceAll("[^0-9A-Za-z_-]", "_");
    }
}
