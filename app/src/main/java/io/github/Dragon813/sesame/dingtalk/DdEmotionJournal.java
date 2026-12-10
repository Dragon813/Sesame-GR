package io.github.Dragon813.sesame.dingtalk;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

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
     * 任务扫描消息时调用: 有贴贴的消息合并到 emotion_messages,
     * 普通消息追加到 normal_messages; 已记录的普通消息即使撤回也保留。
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
                if (createdAt > 0L && !isToday(createdAt)) {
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
                JSONArray givers = record.optJSONArray("givers");
                if (givers == null || givers.length() == 0) {
                    if (mergeNormalMessage(cid, today(), record)) {
                        normalChanged++;
                    }
                    continue;
                }
                List<JSONObject> added = new ArrayList<>();
                if (mergeMessage(cid, today(), record, added)) {
                    emotionChanged++;
                }
                for (JSONObject event : added) {
                    long giver = event.optLong("uid", 0L);
                    // 扫描补录的自己贴贴无法确认发送时的预算, 只标注来源
                    String progress = selfUid > 0L && giver == selfUid ? "扫描发现" : null;
                    logGift(cid, messageId, adapter.senderId(message),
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
        recordInteraction(cid, messageId, senderUid, senderName, interaction, "");
    }

    /** 同上, 额外传入原消息文字用于 water/record 日志。 */
    public static synchronized void recordInteraction(String cid, long messageId, long senderUid,
                                                      String senderName, JSONObject interaction,
                                                      String messageText) {
        if (cid == null || cid.isEmpty() || messageId <= 0L || interaction == null) {
            return;
        }
        JSONArray samples = interaction.optJSONArray("sampleEmotions");
        if (samples == null || samples.length() == 0) {
            return;
        }
        JSONObject record = buildRecord(messageId, 0L, senderUid, senderName, interaction, messageText);
        List<JSONObject> added = new ArrayList<>();
        mergeMessage(cid, today(), record, added);
        if (!added.isEmpty()) {
            long selfUid = DdAccount.load().optLong("uid", 0L);
            for (JSONObject event : added) {
                logGift(cid, messageId, senderUid, senderName, event, selfUid, null, messageText);
                if (selfUid > 0L && event.optLong("uid", 0L) == selfUid
                        && event.optBoolean("first", false)) {
                    // 实时观察到自己的贴贴也算当天一次成功贴出
                    DdRecord.markEmotionSent(messageId, senderUid);
                }
            }
        }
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
            if (createdAt > 0L && !isToday(createdAt)) {
                if (DdRecord.recordNonTodayEmotion(cid, messageId, createdAt, selfUid, senderUid,
                        emotionId, Math.max(0, energy), operatedAt)) {
                    DdStatistics.addSent(energy);
                    DdRecord.markEmotionSent(messageId, senderUid);
                    DdRuntime.log("贴贴记录", "非当天消息操作写入 status cid=" + cid
                            + " messageId=" + messageId + " giverUid=" + selfUid
                            + " receiverUid=" + senderUid + " emotion=" + emotionId
                            + " energy=" + energy + "g");
                    logGift(cid, messageId, senderUid, senderName, event, selfUid,
                            budget > 0 ? givenAfter + "/" + budget + "g" : null, messageText);
                }
                return;
            }
            List<JSONObject> added = new ArrayList<>();
            if (mergeMessage(cid, today(), record, added)) {
                DdRuntime.log("贴贴记录", "发送确认写入 cid=" + cid + " messageId=" + messageId
                        + " emotion=" + emotionId + " energy=" + energy + "g");
            }
            for (JSONObject item : added) {
                if (item.optLong("uid", 0L) == selfUid && item.optBoolean("first", false)) {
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
                        int energy = 1;
                        JSONObject extension = textEmotion.optJSONObject("extension");
                        if (extension != null) {
                            energy = Math.max(1, extension.optInt("energy", 1));
                        }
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
                if (emotionId.isEmpty() || uids == null) {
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

    /**
     * 统计某群当天所有“首次有效”贴贴事件的能量总和。
     */
    public static synchronized int todayTotalEnergy(String cid) {
        int total = 0;
        if (cid == null || cid.isEmpty()) {
            return total;
        }
        Set<String> journalGifts = new LinkedHashSet<>();
        JSONArray messages = readMessages(emotionFile(cid, today()));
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
                if (giver != null && isFirstGift(giver)) {
                    total += giverEnergy(giver);
                    journalGifts.add(giftKey(msg.optLong("messageId", 0L),
                            giver.optLong("uid", 0L), msg.optLong("senderUid", 0L),
                            giver.optString("emotionId", "")));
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
     * 读取当天某群中指定用户“首次有效”的贴贴事件, 返回 messageId -> 档位集合。
     *
     * <p>用于判断“我是否已经给这条消息贴过、贴的是哪个档位”。当天消息读取
     * emotion_messages; 非当天消息读取 status.json 中今天的操作事件。</p>
     */
    public static synchronized Map<Long, Set<String>> loadSelfGifts(String cid, long uid) {
        Map<Long, Set<String>> result = new LinkedHashMap<>();
        if (cid == null || cid.isEmpty() || uid <= 0L) {
            return result;
        }
        JSONArray messages = readMessages(emotionFile(cid, today()));
        for (int i = 0; i < messages.length(); i++) {
            JSONObject msg = messages.optJSONObject(i);
            if (msg == null) {
                continue;
            }
            long messageId = msg.optLong("messageId", 0L);
            if (messageId <= 0L) {
                continue;
            }
            JSONArray givers = msg.optJSONArray("givers");
            if (givers == null) {
                continue;
            }
            for (int j = 0; j < givers.length(); j++) {
                JSONObject giver = givers.optJSONObject(j);
                if (giver == null || giver.optLong("uid", 0L) != uid || !isFirstGift(giver)) {
                    continue;
                }
                String emotionId = giver.optString("emotionId", "");
                if (emotionId.isEmpty()) {
                    continue;
                }
                Set<String> tiers = result.get(messageId);
                if (tiers == null) {
                    tiers = new LinkedHashSet<>();
                    result.put(messageId, tiers);
                }
                tiers.add(emotionId);
            }
        }
        JSONArray operations = DdRecord.loadNonTodayEmotions();
        for (int i = 0; i < operations.length(); i++) {
            JSONObject operation = operations.optJSONObject(i);
            if (operation == null || !cid.equals(operation.optString("cid", ""))
                    || operation.optLong("giverUid", 0L) != uid) {
                continue;
            }
            long messageId = operation.optLong("messageId", 0L);
            String emotionId = operation.optString("emotionId", "");
            if (messageId <= 0L || emotionId.isEmpty()) {
                continue;
            }
            Set<String> tiers = result.get(messageId);
            if (tiers != null && tiers.contains(emotionId)) {
                continue;
            }
            if (tiers == null) {
                tiers = new LinkedHashSet<>();
                result.put(messageId, tiers);
            }
            tiers.add(emotionId);
        }
        return result;
    }

    /**
     * 统计当天指定贴出人给每个接收人的实际有效贴贴能量, 覆盖所有群。
     *
     * <p>A 给 B 的每日上限是跨群共享的, 所以必须遍历 emotion_messages 下
     * 所有群的当天明细, 只累加 first=true 的事件; 再按接收人 UID 合并
     * status.json 中今天对非当天消息的有效操作, 不使用旧的 emotionGiven 计数。</p>
     *
     * @return 接收人 uid -> 当天已给能量
     */
    public static synchronized Map<Long, Integer> loadGivenTotals(long giverUid) {
        Map<Long, Integer> totals = new LinkedHashMap<>();
        Set<String> journalGifts = new LinkedHashSet<>();
        if (giverUid <= 0L) {
            return totals;
        }
        File dir = emotionDir();
        File[] files = dir.listFiles((d, name) -> name.endsWith("_" + today() + ".txt"));
        if (files == null) {
            files = new File[0];
        }
        for (File file : files) {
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
                JSONArray givers = msg.optJSONArray("givers");
                if (givers == null) {
                    continue;
                }
                for (int j = 0; j < givers.length(); j++) {
                    JSONObject giver = givers.optJSONObject(j);
                    if (giver == null || giver.optLong("uid", 0L) != giverUid
                            || !isFirstGift(giver)) {
                        continue;
                    }
                    int energy = giverEnergy(giver);
                    if (energy <= 0) {
                        continue;
                    }
                    journalGifts.add(giftKey(msg.optLong("messageId", 0L), giverUid, receiver,
                            giver.optString("emotionId", "")));
                    Integer old = totals.get(receiver);
                    totals.put(receiver, old == null ? energy : old + energy);
                }
            }
        }
        JSONArray operations = DdRecord.loadNonTodayEmotions();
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
            if (journalGifts.contains(key)) {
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
        JSONArray messages = readMessages(emotionFile(cid, today()));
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
                long time = giver.optLong("updatedAt", 0L);
                if (time <= 0L) {
                    time = createdAt;
                }
                gifts.add(new Gift(giverUid, receiver, energy, time));
                journalGifts.add(giftKey(msg.optLong("messageId", 0L), giverUid, receiver,
                        giver.optString("emotionId", "")));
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
        return today().equals(new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(time)));
    }

    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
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
