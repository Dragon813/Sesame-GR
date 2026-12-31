package io.github.Dragon813.sesame.dingtalk.emotion;

import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

import io.github.Dragon813.sesame.dingtalk.account.DdAccount;
import io.github.Dragon813.sesame.dingtalk.cache.DdGroupCache;
import io.github.Dragon813.sesame.dingtalk.entry.DdHostEntry;
import io.github.Dragon813.sesame.dingtalk.host.DdHostAdapter;
import io.github.Dragon813.sesame.dingtalk.log.DdRecord;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.dingtalk.water.DdWater;

/**
 * 被贴贴统计。
 *
 * <p>监听 {@code MessageCache} 的 interaction 更新, 解析出贴贴人 uid、表情和原消息,
 * 当原消息是自己发的时, 按贴贴人累计到“ta给我贴贴”。</p>
 */
public final class DdEmotionObserver {

    private static final String TAG = "贴贴接收";

    private static final String COUNT_PREFIX = "emotionReceived|";

    private static final String MODULE_PACKAGE = "io.github.Dragon813.sesame";

    private static volatile boolean installed;

    private static DdHostAdapter adapter;

    private static Context context;

    private static ClassLoader loader;

    /** cid -> (messageId -> senderId) */
    private static final Map<String, Map<Long, Long>> senders = new ConcurrentHashMap<>();

    /** cid|messageId -> 原消息文本与创建时间, 回调参数偶发不是原消息时靠它取到正文与日期 */
    private static final Map<String, MsgMeta> metas = new ConcurrentHashMap<>();

    private static final class MsgMeta {
        final String text;
        final long createdAt;

        MsgMeta(String text, long createdAt) {
            this.text = text == null ? "" : text;
            this.createdAt = Math.max(0L, createdAt);
        }
    }

    private static final Set<String> resolving = ConcurrentHashMap.newKeySet();

    private static final ExecutorService worker = Executors.newSingleThreadExecutor();

    private DdEmotionObserver() {
    }

    public static synchronized void install(ClassLoader classLoader,
                                            DdHostAdapter hostAdapter,
                                            Context appContext) {
        if (installed || classLoader == null || hostAdapter == null) {
            return;
        }
        installed = true;
        loader = classLoader;
        adapter = hostAdapter;
        context = appContext;
        hookMessageCache();
    }

    private static void hookMessageCache() {
        Class<?> messageCache = XposedHelpers.findClassIfExists(
                "com.alibaba.wukong.im.message.MessageCache", loader);
        if (messageCache == null) {
            DdRuntime.log(TAG, "未找到 MessageCache, 无法统计被贴贴");
            return;
        }
        int hooked = 0;
        for (Method method : messageCache.getDeclaredMethods()) {
            boolean hasMap = false;
            boolean hasString = false;
            for (Class<?> type : method.getParameterTypes()) {
                if (Map.class.isAssignableFrom(type)) {
                    hasMap = true;
                } else if (type == String.class) {
                    hasString = true;
                }
            }
            if (!hasMap) {
                continue;
            }
            if (!hasString) {
                // 新消息插入链路: 只用于识别服务端“暂时无法使用能量表情”提示
                try {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                detectBlocked(param.args);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                    hooked++;
                } catch (Throwable ignored) {
                }
                continue;
            }
            try {
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            handle(param.args);
                        } catch (Throwable ignored) {
                        }
                    }
                });
                hooked++;
            } catch (Throwable ignored) {
            }
        }
        DdRuntime.log(TAG, "被贴贴统计 hook 完成 方法数=" + hooked);
    }

    /** 从新插入消息的内容对象判断是否命中“暂时无法使用能量表情”限制提示。 */
    private static void detectBlocked(Object[] args) {
        if (args == null || args.length == 0) {
            return;
        }
        for (Object arg : args) {
            if (arg == null) {
                continue;
            }
            String text;
            if (arg instanceof CharSequence) {
                text = arg.toString();
            } else if (arg.getClass().getName().contains("Content")) {
                text = String.valueOf(arg);
            } else {
                continue;
            }
            DdEmotionJournal.checkEmotionBlocked(null, text, 0L);
        }
    }

    /** 任务读取消息后调用, 用于建立 messageId -> senderId 映射。 */
    public static void noteMessages(String cid, List<?> messages) {
        if (adapter == null || cid == null || cid.isEmpty() || messages == null
                || messages.isEmpty()) {
            return;
        }
        Map<Long, Long> map = senders.computeIfAbsent(cid, key -> new ConcurrentHashMap<>());
        long self = selfUid();
        for (Object message : messages) {
            try {
                long id = adapter.messageId(message);
                long sender = adapter.senderId(message);
                if (id > 0L && sender > 0L) {
                    map.put(id, sender);
                }
                long createdAt = adapter.createdTime(message);
                if (id > 0L) {
                    cacheMeta(cid, id, adapter.messageText(message), createdAt);
                }
                // 状态文件只统计当天消息: 非当天消息只建映射, 不做任何补记
                if (createdAt > 0L && !DdEmotionJournal.isToday(createdAt)) {
                    continue;
                }
                // 检测群里的提醒消息: @我的进 water, 其余 @消息进 record
                if (sender > 0L && sender != self && id > 0L) {
                    noteReminderMessage(cid, sender, id, message);
                }
                // 当天补记"别人给我贴": record 内置 emoRecv 幂等key,
                // 已记录的自动跳过; 状态文件被重置后按群消息重新补齐, 只增不减
                if (self > 0L && sender == self && id > 0L) {
                    JSONObject interaction = DdEmotionJournal.interactionOf(message);
                    if (interaction == null) {
                        interaction = DdEmotionJournal.jsonObject(adapter.topicInteraction(message), 0);
                    }
                    if (interaction != null) {
                        long sourceMsgId = interaction.optLong("sourceMsgId",
                                interaction.optLong("topicSourceMsgId", id));
                        JSONArray samples = interaction.optJSONArray("sampleEmotions");
                        if (samples != null && samples.length() > 0) {
                            record(cid, self, sourceMsgId, samples, adapter.messageText(message));
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static void handle(Object[] args) {
        if (args == null || args.length == 0) {
            return;
        }
        String cid = null;
        Map<?, ?> extras = null;
        Object message = null;
        for (Object arg : args) {
            if (arg instanceof String) {
                String text = (String) arg;
                if (cid == null && text.length() >= 6
                        && !text.contains("/") && !text.contains("http")) {
                    cid = text;
                }
            } else if (arg instanceof Map) {
                if (extras == null) {
                    extras = (Map<?, ?>) arg;
                }
            } else if (arg != null && message == null
                    && arg.getClass().getName().contains("Message")) {
                message = arg;
            }
        }
        if (extras == null) {
            return;
        }
        Object raw = extras.get("interaction");
        if (raw == null) {
            return;
        }
        JSONObject interaction = toJson(raw);
        if (interaction == null) {
            return;
        }
        JSONArray samples = interaction.optJSONArray("sampleEmotions");
        if (samples == null || samples.length() == 0) {
            return;
        }
        long sourceMsgId = interaction.optLong("sourceMsgId",
                interaction.optLong("topicSourceMsgId", 0L));
        if (sourceMsgId <= 0L) {
            return;
        }
        if (cid == null && message != null) {
            cid = adapter.conversationId(message);
        }
        if (cid == null || cid.isEmpty()) {
            return;
        }
        long sourceSender = sourceSender(message, cid, sourceMsgId);
        if (sourceSender > 0L) {
            MsgMeta meta = resolveMeta(cid, sourceMsgId, message);
            DdEmotionJournal.recordInteraction(cid, sourceMsgId, sourceSender, "", interaction,
                    meta.text, meta.createdAt);
            record(cid, sourceSender, sourceMsgId, samples, meta.text);
            return;
        }
        String key = cid + "|" + sourceMsgId;
        if (!resolving.add(key)) {
            return;
        }
        final String targetCid = cid;
        final long targetMsgId = sourceMsgId;
        worker.execute(() -> {
            try {
                long sender = lookupSender(targetCid, targetMsgId);
                if (sender > 0L) {
                    MsgMeta meta = resolveMeta(targetCid, targetMsgId, null);
                    DdEmotionJournal.recordInteraction(targetCid, targetMsgId, sender, "", interaction,
                            meta.text, meta.createdAt);
                    record(targetCid, sender, targetMsgId, samples, meta.text);
                } else {
                    DdRuntime.log(TAG, "无法确定原消息发送者 cid=" + targetCid
                            + " msgId=" + targetMsgId);
                }
            } finally {
                resolving.remove(key);
            }
        });
    }

    /**
     * 解析原消息的正文与创建时间: 回调参数里的 Message 经常不是原消息,
     * 依次用扫描缓存、ID 匹配的回调消息、本地归档记录兜底。
     */
    private static MsgMeta resolveMeta(String cid, long msgId, Object message) {
        String cacheKey = cid + "|" + msgId;
        MsgMeta cached = metas.get(cacheKey);
        String text = cached == null ? "" : cached.text;
        long createdAt = cached == null ? 0L : cached.createdAt;
        boolean known = cached != null;
        if (message != null && adapter.messageId(message) == msgId) {
            if (text.isEmpty()) {
                String value = adapter.messageText(message);
                if (value != null && !value.isEmpty()) {
                    text = value;
                    known = true;
                }
            }
            if (createdAt <= 0L) {
                long value = adapter.createdTime(message);
                if (value > 0L) {
                    createdAt = value;
                    known = true;
                }
            }
        }
        if (!known && msgId > 0L && (text.isEmpty() || createdAt <= 0L)) {
            JSONObject stored = DdEmotionJournal.findStoredMessage(cid, msgId);
            if (stored != null) {
                if (text.isEmpty()) {
                    text = stored.optString("messageText", "");
                }
                if (createdAt <= 0L) {
                    createdAt = stored.optLong("createdAt", 0L);
                }
                if (!text.isEmpty() || createdAt > 0L) {
                    known = true;
                }
            }
        }
        if (!known || !text.isEmpty() || createdAt > 0L) {
            cacheMeta(cid, msgId, text, createdAt);
        }
        return new MsgMeta(text, createdAt);
    }

    private static void cacheMeta(String cid, long msgId, String text, long createdAt) {
        if (cid == null || cid.isEmpty() || msgId <= 0L) {
            return;
        }
        String key = cid + "|" + msgId;
        String value = text == null ? "" : text;
        MsgMeta old = metas.get(key);
        if (old != null) {
            if (value.isEmpty() && !old.text.isEmpty()) {
                value = old.text;
            }
            if (createdAt <= 0L && old.createdAt > 0L) {
                createdAt = old.createdAt;
            }
        }
        if (metas.size() > 4000 && !metas.containsKey(key)) {
            metas.clear();
        }
        metas.put(key, new MsgMeta(value, createdAt));
    }

    private static long sourceSender(Object message, String cid, long msgId) {
        if (message != null) {
            Object content = invokeAny(message, "getContent", "content");
            long sender = fieldLong(content, "mSourceSenderId");
            if (sender > 0L) {
                return sender;
            }
            sender = fieldLong(content, "sourceSenderId");
            if (sender > 0L) {
                return sender;
            }
        }
        Long cached = senderOf(cid, msgId);
        return cached == null ? 0L : cached;
    }

    private static long lookupSender(String cid, long msgId) {
        if (adapter == null) {
            return 0L;
        }
        Long cached = senderOf(cid, msgId);
        if (cached != null) {
            return cached;
        }
        List<?> messages = adapter.loadMessages(cid, 200, 2);
        noteMessages(cid, messages);
        Long value = senderOf(cid, msgId);
        return value == null ? 0L : value;
    }

    private static long selfUid() {
        try {
            return adapter == null ? 0L : adapter.getSelfUid();
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static void record(String cid, long sourceSender, long msgId, JSONArray samples,
                               String messageText) {
        long self = selfUid();
        if (self <= 0L || sourceSender != self) {
            return;
        }
        boolean changed = false;
        for (int i = 0; i < samples.length(); i++) {
            JSONObject item = samples.optJSONObject(i);
            if (item == null) {
                continue;
            }
            JSONObject emotion = item.optJSONObject("textEmotion");
            String emotionId = emotion == null ? "" : emotion.optString("emotionId", "");
            int energy = 1;
            JSONObject extension = emotion == null ? null : emotion.optJSONObject("extension");
            if (extension != null) {
                energy = Math.max(1, extension.optInt("energy", 1));
            }
            JSONArray uids = item.optJSONArray("uids");
            if (uids == null) {
                continue;
            }
            for (int j = 0; j < uids.length(); j++) {
                long uid = uids.optLong(j, 0L);
                if (uid <= 0L || uid == self) {
                    continue;
                }
                String key = "emoRecv|" + cid + "|" + msgId + "|" + uid + "|" + emotionId;
                if (DdRecord.hasKey(key)) {
                    continue;
                }
                DdRecord.markKey(key);
                DdRecord.addValue(COUNT_PREFIX + cid + "|" + uid, energy);
                changed = true;
                String group = DdGroupCache.groupName(cid);
                String senderName = DdGroupCache.memberName(cid, uid);
                // uid 是贴出人, 消息是“我”发的
                DdWater.log("收到贴贴", "群[" + group + "]成员[" + senderName + "]给我的消息["
                                + DdRecord.messageContent(messageText) + "]贴" + energy + "g",
                        "群=" + group + "(" + cid + ")"
                                + " 用户=" + senderName + "(" + uid + ")"
                                + " 消息=\"" + (messageText == null ? "" : messageText) + "\"(" + msgId + ")"
                                + " 档位=" + energy + "g");
            }
        }
        if (changed) {
            notifyUi(cid);
        }
    }

    /** 本账号昵称, 用于识别别人 @ 我的提醒消息, 只读取一次。 */
    private static volatile String selfNick;

    private static String selfNick() {
        if (selfNick == null) {
            try {
                selfNick = DdAccount.load().optString("nick", "");
            } catch (Throwable t) {
                selfNick = "";
            }
        }
        return selfNick;
    }

    /**
     * 检测群里的提醒消息: 非自己发送、内容含 @ 和提醒关键词。
     * @ 了我的写 water, 其余 @ 消息写 record; 按 messageId 去重。
     */
    private static void noteReminderMessage(String cid, long sender, long msgId, Object message) {
        String text = adapter.messageText(message);
        if (text == null || text.isEmpty() || !text.contains("@")) {
            return;
        }
        if (!text.contains("贴贴") && !text.contains("浇水")
                && !text.contains("发消息") && !text.contains("在吗")) {
            return;
        }
        String nick = selfNick();
        boolean toMe = !nick.isEmpty() && text.contains("@" + nick);
        String key = (toMe ? "remindRecv|" : "remindSee|") + cid + "|" + msgId;
        if (DdRecord.hasKey(key)) {
            return;
        }
        DdRecord.markKey(key);
        String group = DdGroupCache.groupName(cid);
        String senderName = DdGroupCache.memberName(cid, sender);
        String runtime = "群=" + group + "(" + cid + ")"
                + " 用户=" + senderName + "(" + sender + ")"
                + " 消息=\"" + text + "\"(" + msgId + ")";
        if (toMe) {
            DdWater.log("收到提醒", "群[" + group + "]成员[" + senderName + "]提醒我：" + text, runtime);
        } else {
            DdRecord.record("群内提醒", "群[" + group + "]成员[" + senderName + "]提醒：" + text, runtime);
        }
    }

    private static void notifyUi(String cid) {
        try {
            if (context == null) {
                return;
            }
            Intent intent = new Intent(DdHostEntry.ACTION_MEMBERS_UPDATED);
            intent.setPackage(MODULE_PACKAGE);
            intent.putExtra(DdHostEntry.EXTRA_CID, cid);
            context.sendBroadcast(intent);
        } catch (Throwable ignored) {
        }
    }

    private static Long senderOf(String cid, long msgId) {
        Map<Long, Long> map = senders.get(cid);
        return map == null ? null : map.get(msgId);
    }

    private static JSONObject toJson(Object raw) {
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

    private static long fieldLong(Object target, String name) {
        if (target == null) {
            return 0L;
        }
        Class<?> type = target.getClass();
        while (type != null && type != Object.class) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                Object value = field.get(target);
                return value instanceof Number ? ((Number) value).longValue() : parseLong(value);
            } catch (NoSuchFieldException e) {
                type = type.getSuperclass();
            } catch (Throwable t) {
                return 0L;
            }
        }
        return 0L;
    }

    private static long parseLong(Object value) {
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (Throwable t) {
            return 0L;
        }
    }
}
