package io.github.Dragon813.sesame.dingtalk.host;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.dingtalk.cache.DdAvatarCache;
import io.github.Dragon813.sesame.dingtalk.cache.DdGroupCache;
import io.github.Dragon813.sesame.dingtalk.emotion.DdEmotionTiers;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.util.Log;

/**
 * 钉钉宿主适配层: 用反射统一封装会话、消息、贴贴发送等版本差异。
 *
 * <p>原则: 公共类优先(conversation.a / MessageCache / TextEmotionObject),
 * 混淆短名(r99/jgb/g3e)只作为发送入口; 任何一步失败都只记录日志并降级。</p>
 */
public class DdHostAdapter {

    private static final String CONVERSATION_CLASS = "com.alibaba.wukong.im.conversation.a";

    private static final String MESSAGE_CACHE_CLASS = "com.alibaba.wukong.im.message.MessageCache";

    private static final String TEXT_EMOTION_CLASS = "com.alibaba.android.dingtalkim.topic.object.TextEmotionObject";

    private final ClassLoader classLoader;

    /** 上次记录过的 self uid, 避免每次取 uid 都写 runtime */
    private static volatile long lastLoggedUid;

    /** 会话信息最近一次写过的值: 巡检每 10 秒读取一次, 值没变化就不重复写运行日志 */
    private final Map<String, String> lastLoggedSessionValues = new HashMap<>();

    private final DdVersionProfile profile;

    private Method topicInteractionMethod;

    private boolean topicInteractionScanned;

    /** 退群消息里使用的本人昵称, 批量退群时避免反复查资料 */
    private volatile String selfDisplayName;

    /** 服务端历史消息单页等待超时毫秒, 由执行器按配置刷新 */
    private volatile long historyPageTimeoutMs = 3000L;

    /** 设置服务端历史单页等待超时, 非法值回退 3000ms。 */
    public void setHistoryPageTimeoutMs(long timeoutMs) {
        this.historyPageTimeoutMs = timeoutMs > 0L ? timeoutMs : 3000L;
    }

    private boolean messageServiceLogged;

    public DdHostAdapter(ClassLoader classLoader, DdVersionProfile profile) {
        this.classLoader = classLoader;
        this.profile = profile;
    }

    public ClassLoader getClassLoader() {
        return classLoader;
    }

    public DdVersionProfile getProfile() {
        return profile;
    }

    /**
     * 当前钉钉版本是否已成功解析贴贴发送类。
     *
     * <p>首次调用时按方法签名在宿主里探测, 避免 8.0/8.1、9.0.x 等未逐个验证的
     * 构建因为混淆短名变化直接失效。</p>
     */
    public boolean isEmotionSupported() {
        boolean supported = profile.resolveSender(classLoader);
        if (supported) {
            onEmotionResolved();
        }
        return supported;
    }

    /**
     * 任务线程专用: 候选类都不命中时允许做一次 dex 特征扫描。
     */
    public boolean prepareEmotionSupport() {
        boolean supported = profile.resolveSender(classLoader, true);
        if (supported) {
            onEmotionResolved();
        }
        return supported;
    }

    /** 发送类后解析成功时补挂抓包与档位采集(启动时短名可能未命中)。 */
    private void onEmotionResolved() {
        DdCapture.hookSender(profile.senderClass);
        DdEmotionTiers.install(classLoader, profile.senderClass);
    }

    public Class<?> findClass(String name) {
        try {
            return XposedHelpers.findClassIfExists(name, classLoader);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 当前登录的 IM uid(long, 与消息 senderId 同一体系)。失败返回 0。
     */
    public long getSelfUid() {
        Class<?> engine = findClass("com.alibaba.wukong.im.IMEngine");
        if (engine != null) {
            for (Method method : engine.getDeclaredMethods()) {
                if (!method.getName().equals("getUid") || method.getParameterTypes().length != 0) {
                    continue;
                }
                if (!Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                try {
                    method.setAccessible(true);
                    Object value = method.invoke(null);
                    long uid = toLong(value);
                    if (uid > 0L) {
                        // 每次取 uid 都写一行会把 runtime 刷满, 只在变化时记录
                        if (uid != lastLoggedUid) {
                            lastLoggedUid = uid;
                            DdRuntime.log("账号", "IMEngine.getUid()=" + uid);
                        }
                        return uid;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return 0L;
    }

    /** 钉钉昵称: 先企业会话, 取不到再由调用方用 uid 走 userbase */
    public String getSelfNick(Context context) {
        return sessionString(context, "getNick", "getDisplayNick");
    }

    /**
     * 按 uid 从钉钉本地用户资料取昵称(根据数据分析):
     * {@code userbase.a.l()/k()} → {@code m(long)} → {@code card.name}。
     */
    public String getNickByUid(long uid) {
        if (uid <= 0L) {
            return "";
        }
        String name = nickFromUserbase(uid);
        if (!name.isEmpty()) {
            DdRuntime.log("账号", "userbase.a 昵称 uid=" + uid + " → " + name);
        } else {
            DdRuntime.log("账号", "userbase.a 未取到昵称 uid=" + uid);
        }
        return name;
    }

    /**
     * 按 uid 从本地用户资料取昵称, 不写日志(群成员批量解析用)。
     */
    private String nickFromUserbase(long uid) {
        if (uid <= 0L) {
            return "";
        }
        Class<?> userbase = findClass("com.alibaba.android.dingtalk.userbase.a");
        Object instance = staticSelfInstance(userbase, "l", "k");
        String name = profileName(invokeProfile(instance, uid));
        if (!name.isEmpty()) {
            return name;
        }
        // 兜底: UserEngineInterface.i(uid)/j(uid) 直接返回用户名字符串
        Class<?> engine = findClass("com.alibaba.android.dingtalk.userbase.UserEngineInterface");
        Object engineInstance = staticSelfInstance(engine, "f");
        if (engineInstance != null) {
            for (String method : new String[]{"i", "j"}) {
                Object value = invoke(engineInstance, method, uid);
                if (value != null) {
                    String text = String.valueOf(value).trim();
                    if (!text.isEmpty()) {
                        return text;
                    }
                }
            }
        }
        return "";
    }

    /**
     * 当前登录用户资料昵称, 兜底: UserEngineInterface.f().e()。
     */
    public String getCurrentProfileNick() {
        Class<?> engine = findClass("com.alibaba.android.dingtalk.userbase.UserEngineInterface");
        Object instance = staticSelfInstance(engine, "f");
        String name = profileName(invoke(instance, "e"));
        if (!name.isEmpty()) {
            DdRuntime.log("账号", "UserEngineInterface 昵称=" + name);
        }
        return name;
    }

    /**
     * 取返回自身类型的静态无参实例方法(k()/l()/f())。
     */
    private Object staticSelfInstance(Class<?> type, String... preferredNames) {
        if (type == null) {
            return null;
        }
        for (String name : preferredNames) {
            for (Method method : type.getDeclaredMethods()) {
                if (!method.getName().equals(name) || method.getParameterTypes().length != 0
                        || !Modifier.isStatic(method.getModifiers())
                        || !type.isAssignableFrom(method.getReturnType())) {
                    continue;
                }
                try {
                    method.setAccessible(true);
                    Object value = method.invoke(null);
                    if (value != null) {
                        return value;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        for (Method method : type.getDeclaredMethods()) {
            if (method.getParameterTypes().length != 0 || !Modifier.isStatic(method.getModifiers())
                    || !type.isAssignableFrom(method.getReturnType())) {
                continue;
            }
            try {
                method.setAccessible(true);
                Object value = method.invoke(null);
                if (value != null) {
                    return value;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** 调用 m(long)/l(long) 查询用户资料 */
    private Object invokeProfile(Object instance, long uid) {
        if (instance == null) {
            return null;
        }
        Method[] methods = instance.getClass().getDeclaredMethods();
        Object profile = invokeProfileMethod(methods, instance, uid, "m");
        if (profile == null) {
            profile = invokeProfileMethod(methods, instance, uid, "l");
        }
        if (profile == null) {
            profile = invokeProfileMethod(methods, instance, uid, null);
        }
        return profile;
    }

    private Object invokeProfileMethod(Method[] methods, Object instance, long uid, String name) {
        for (Method method : methods) {
            if (name != null && !method.getName().equals(name)) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length != 1 || method.getReturnType().isPrimitive()) {
                continue;
            }
            try {
                method.setAccessible(true);
                if (params[0] == long.class || params[0] == Long.class) {
                    return method.invoke(instance, uid);
                }
                if (params[0] == int.class || params[0] == Integer.class) {
                    return method.invoke(instance, (int) uid);
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** 从用户资料里取昵称, 兼容 card.name / nick / name 等字段 */
    private String profileName(Object profile) {
        if (profile == null) {
            return "";
        }
        // 与成员名称优先级保持一致: 备注优先于个人昵称
        String[] names = {"remark", "mRemark", "nick", "nickname", "nickName", "name", "displayName"};
        for (String name : names) {
            String value = stringField(profile, name);
            if (!value.isEmpty()) {
                return value;
            }
        }
        Object card = getFieldValue(profile, "card");
        for (String name : names) {
            String value = stringField(card, name);
            if (!value.isEmpty()) {
                return value;
            }
        }
        return "";
    }

    private String stringField(Object target, String name) {
        Object value = getFieldValue(target, name);
        return value == null ? "" : String.valueOf(value).trim();
    }

    /** 钉钉企业 userId */
    public String getSessionUserId(Context context) {
        return sessionString(context, "getUserId");
    }

    /** 钉钉当前组织 corpId */
    public String getCorpId(Context context) {
        return sessionString(context, "getCorpId");
    }

    private String sessionString(Context context, String... methodNames) {
        if (context == null) {
            return "";
        }
        Class<?> sessionClass = findClass("com.ali.user.enterprise.base.session.SessionManager");
        if (sessionClass == null) {
            DdRuntime.log("账号", "SessionManager 类未找到");
            return "";
        }
        Object instance = invokeStatic(sessionClass, "getInstance", context);
        if (instance == null) {
            DdRuntime.log("账号", "SessionManager.getInstance 返回 null");
            return "";
        }
        StringBuilder names = new StringBuilder();
        for (String methodName : methodNames) {
            Object value = invoke(instance, methodName);
            if (value != null) {
                String text = String.valueOf(value).trim();
                if (!text.isEmpty()) {
                    if (!text.equals(lastLoggedSessionValues.get(methodName))) {
                        lastLoggedSessionValues.put(methodName, text);
                        DdRuntime.log("账号", "SessionManager." + methodName + "=" + text);
                    }
                    return text;
                }
            }
            if (names.length() > 0) {
                names.append('/');
            }
            names.append(methodName);
        }
        String emptyKey = "empty:" + names;
        if (!lastLoggedSessionValues.containsKey(emptyKey)) {
            lastLoggedSessionValues.put(emptyKey, "");
            DdRuntime.log("账号", "SessionManager 空值 " + names);
        }
        return "";
    }

    /**
     * 按 cid 查会话。
     */
    public Object queryConversation(String cid) {
        if (cid == null || cid.isEmpty()) {
            return null;
        }
        if (profile.useXmdFacade) {
            Object conversation = queryByXmd(cid);
            if (conversation != null) {
                return conversation;
            }
        }
        Class<?> conversationClass = findClass(CONVERSATION_CLASS);
        if (conversationClass != null) {
            try {
                Object service = XposedHelpers.newInstance(conversationClass);
                Object result = invoke(service, "queryByCid", cid);
                if (result != null) {
                    return result;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private Object queryByXmd(String cid) {
        try {
            Class<?> xmd = findClass("defpackage.xmd");
            if (xmd == null) {
                xmd = findClass("xmd");
            }
            if (xmd == null) {
                return null;
            }
            Object instance = invokeStatic(xmd, "n");
            if (instance == null) {
                return null;
            }
            Object query = invoke(instance, "g");
            if (query == null) {
                return null;
            }
            return invoke(query, "queryByCid", cid);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 群会话查询串行化, 并发调用宿主接口会返回不完整的群列表。 */
    private static final Object GROUP_QUERY_LOCK = new Object();

    /**
     * 查询当前账号的群会话列表, 返回 cid -&gt; 群名。
     */
    public Map<String, String> queryGroups(int limit) {
        synchronized (GROUP_QUERY_LOCK) {
            return queryGroupsInternal(limit);
        }
    }

    private Map<String, String> queryGroupsInternal(int limit) {
        Map<String, String> result = new LinkedHashMap<>();
        Map<String, String> icons = new LinkedHashMap<>();
        Map<String, String> customIcons = new LinkedHashMap<>();
        try {
            Class<?> conversationClass = findClass(CONVERSATION_CLASS);
            if (conversationClass == null) {
                DdRuntime.log("群列表", "缺少 conversation.a");
                return result;
            }
            Object service = XposedHelpers.newInstance(conversationClass);
            Object value = invoke(service, "queryGroupConversations", limit, 0L);
            if (value instanceof List) {
                for (Object conversation : (List<?>) value) {
                    if (conversation == null) {
                        continue;
                    }
                    String cid = stringValue(conversation, "mCid", "conversationId", "getConversationId");
                    if (cid.isEmpty()) {
                        continue;
                    }
                    String name = stringValue(conversation, "mTitle", "title", "getTitle", "name", "getName");
                    result.put(cid, name.isEmpty() ? cid : name);
                    // 群头像: Conversation.icon(), 可能是 mediaId, 也可能是 uids:/$: 组合头像数据
                    String icon = stringValue(conversation, "icon", "getIcon", "mIcon", "conversationIcon");
                    if (!icon.isEmpty()) {
                        icons.put(cid, icon);
                    }
                    // 专属群头像: groupIcon() 才是群自己的头像, icon() 在普通群是成员拼图
                    String custom = stringValue(conversation, "groupIcon", "getGroupIcon", "mGroupIcon");
                    if (custom.isEmpty() && !icon.isEmpty()
                            && !icon.startsWith("uids:") && !icon.startsWith("$:")) {
                        custom = icon;
                    }
                    if (!custom.isEmpty()) {
                        customIcons.put(cid, custom);
                    }
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.log("群列表", "查询异常 " + t);
        }
        DdRuntime.log("群列表", "queryGroupConversations → " + result.size() + " 个");
        DdGroupCache.mergeGroupIcons(icons);
        parseGroupAvatarIcons(icons);
        logGroupIconPreview(icons, result.size());
        DdGroupCache.mergeGroupCustomIcons(customIcons);
        DdAvatarCache.archive(customIcons.values());
        DdRuntime.log("群列表", "专属群头像 groupIcon=" + customIcons.size() + "/" + result.size()
                + (customIcons.isEmpty() ? "(未返回 groupIcon, 列表将显示首字占位)" : ", 样例: "
                + previewValues(customIcons, 6)));
        if (!result.isEmpty()) {
            StringBuilder preview = new StringBuilder();
            int index = 0;
            for (Map.Entry<String, String> entry : result.entrySet()) {
                if (index++ >= 20) {
                    preview.append(" ...");
                    break;
                }
                if (preview.length() > 0) {
                    preview.append(", ");
                }
                preview.append(entry.getValue()).append('(').append(entry.getKey()).append(')');
            }
            DdRuntime.log("群列表", "内容: [" + preview + "]");
        }
        return result;
    }

    /** 群头像验证日志: 数量 + 前 10 个 cid/icon 样例, 组合头像额外标注。 */
    private void logGroupIconPreview(Map<String, String> icons, int groupCount) {
        if (icons.isEmpty()) {
            DdRuntime.log("群列表", "群头像 icon=0/" + groupCount + "(会话对象未返回 icon)");
            return;
        }
        StringBuilder preview = new StringBuilder();
        int index = 0;
        for (Map.Entry<String, String> entry : icons.entrySet()) {
            if (index++ >= 10) {
                preview.append(" ...");
                break;
            }
            if (preview.length() > 0) {
                preview.append(", ");
            }
            String icon = entry.getValue();
            boolean composite = icon.startsWith("uids:") || icon.startsWith("$:");
            String shortened = icon.length() > 160 ? icon.substring(0, 160) + "..." : icon;
            preview.append(entry.getKey()).append(':')
                    .append(composite ? "[组合头像]" : "").append(shortened);
        }
        DdRuntime.log("群列表", "群头像 icon=" + icons.size() + "/" + groupCount
                + ", 样例: [" + preview + "]");
    }

    /**
     * 解析群头像原始值: $: JSON 拆出头像组成, 同时把其中的 uId/mediaId
     * 合并进成员头像缓存; 普通单 mediaId 只加入头像下载队列。
     */
    private void parseGroupAvatarIcons(Map<String, String> icons) {
        int compositeGroups = 0;
        int singleGroups = 0;
        int memberAvatars = 0;
        int failed = 0;
        Set<String> allMediaIds = new LinkedHashSet<>();
        for (Map.Entry<String, String> entry : icons.entrySet()) {
            String cid = entry.getKey();
            String icon = entry.getValue();
            if (icon == null || icon.isEmpty()) {
                continue;
            }
            try {
                if (icon.startsWith("$:")) {
                    JSONArray parts = new JSONArray(icon.substring(2));
                    Map<Long, String> avatars = new LinkedHashMap<>();
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject part = parts.optJSONObject(i);
                        if (part == null) {
                            continue;
                        }
                        String mediaId = part.optString("mediaId", "");
                        if (!mediaId.isEmpty()) {
                            allMediaIds.add(mediaId);
                        }
                        long uid;
                        try {
                            uid = Long.parseLong(part.optString("uId", "0"));
                        } catch (Throwable t) {
                            uid = 0L;
                        }
                        if (uid > 0L && !mediaId.isEmpty()) {
                            avatars.put(uid, mediaId);
                        }
                    }
                    DdGroupCache.mergeAvatars(cid, avatars);
                    compositeGroups++;
                    memberAvatars += avatars.size();
                } else if (!icon.startsWith("uids:")) {
                    allMediaIds.add(icon);
                    singleGroups++;
                }
            } catch (Throwable t) {
                failed++;
                DdRuntime.log("群列表", "cid=" + cid + " 群头像 JSON 解析失败: " + t);
            }
        }
        DdAvatarCache.archive(allMediaIds);
        DdRuntime.log("群列表", "群头像解析 组合群=" + compositeGroups + " 单图群=" + singleGroups
                + " 成员头像=" + memberAvatars + " 失败=" + failed);
    }

    /**
     * 查询群成员, 返回 uid -&gt; 昵称(取不到昵称时为空)。
     *
     * <p>优先直接调用三版一致的公开接口
     * {@code ConversationService.listMembers(Callback, cid, 0, count)}, 回调即返回
     * {@code List<Member>}; 失败或为空时再回退到 {@code Conversation.getMembers}。</p>
     */
    public Map<Long, String> queryMembers(String cid) {
        Map<Long, String> result = new LinkedHashMap<>();
        if (cid == null || cid.isEmpty()) {
            return result;
        }
        List<Object> members = Collections.synchronizedList(new ArrayList<>());
        try {
            boolean fetched = fetchMembersByService(cid, members);
            if (!fetched) {
                Object conversation = conversationFromService(cid);
                if (conversation == null) {
                    conversation = queryConversation(cid);
                }
                if (conversation != null) {
                    DdRuntime.log("群成员", "listMembers 未命中, 回退 getMembers");
                    fetchMembers(conversation, members);
                } else {
                    DdRuntime.log("群成员", "cid=" + cid + " 会话不存在, 且 listMembers 未命中");
                }
            }
            Map<Long, String> avatars = new LinkedHashMap<>();
            parseMembers(members, result, avatars);
            fillNamesByRpc(cid, result);
            fillAvatarUrlsByRpc(cid, result, avatars);
            DdGroupCache.mergeAvatars(cid, avatars);
            DdAvatarCache.archive(avatars.values());
            logAvatarPreview(cid, avatars);
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.log("群成员", "cid=" + cid + " 查询异常 " + t);
        }
        if (result.isEmpty()) {
            DdRuntime.log("群成员", "cid=" + cid
                    + " 未取到成员, 可在钉钉里打开一次该群成员列表刷新缓存后重试");
        } else {
            DdRuntime.log("群成员", "cid=" + cid + " → " + result.size() + " 人");
            StringBuilder preview = new StringBuilder();
            int index = 0;
            for (Map.Entry<Long, String> entry : result.entrySet()) {
                if (index++ >= 30) {
                    preview.append(" ...");
                    break;
                }
                if (preview.length() > 0) {
                    preview.append(", ");
                }
                preview.append(entry.getKey()).append(':')
                        .append(entry.getValue() == null || entry.getValue().isEmpty()
                                ? "未知" : entry.getValue());
            }
            DdRuntime.log("群成员", "内容: [" + preview + "]");
        }
        return result;
    }

    /**
     * 直连公开接口 ConversationService.listMembers(Callback, String, int, int)。
     * 三版签名一致, 回调直接拿到 List&lt;Member&gt;。
     */
    private boolean fetchMembersByService(String cid, List<Object> members) {
        Object service = conversationService();
        Class<?> callbackClass = findClass("com.alibaba.wukong.Callback");
        if (service == null || callbackClass == null) {
            return false;
        }
        // 单页请求 1000, 按 offset 翻页; 宿主若忽略 offset 会因“新增=0”自动停止
        int pageSize = 1000;
        int offset = 0;
        boolean invoked = false;
        for (int page = 1; page <= 40; page++) {
            CountDownLatch latch = new CountDownLatch(1);
            Object callback = memberCallback(callbackClass, members, latch);
            Method method = findMethod(service.getClass(), "listMembers", callback, cid, offset, pageSize);
            if (method == null) {
                if (page == 1) {
                    DdRuntime.log("群成员", "未找到 listMembers(Callback,String,int,int)");
                }
                break;
            }
            int before = members.size();
            try {
                method.setAccessible(true);
                method.invoke(service, callback, cid, offset, pageSize);
                invoked = true;
                DdRuntime.log("群成员", "listMembers 已调用 cid=" + cid
                        + " offset=" + offset + " count=" + pageSize);
                awaitQuietly(latch, 10000L);
            } catch (Throwable t) {
                DdRuntime.log("群成员", "listMembers 调用异常 " + t);
                break;
            }
            int added = members.size() - before;
            DdRuntime.log("群成员", "listMembers 第" + page + "页 新增=" + added
                    + " 累计=" + members.size());
            if (added <= 0) {
                break;
            }
            offset += pageSize;
        }
        return invoked && !members.isEmpty();
    }

    /**
     * 通过 IMEngine 取会话, 拿到的才是可调用 getMembers 的实时会话对象。
     */
    private Object conversationFromService(String cid) {
        Object service = conversationService();
        if (service == null) {
            return null;
        }
        Object conversation = invoke(service, "getConversationFromMemory", cid);
        if (conversation == null) {
            conversation = invoke(service, "getConversation", cid);
        }
        return conversation;
    }

    private Object conversationService() {
        Class<?> engine = findClass("com.alibaba.wukong.im.IMEngine");
        Class<?> serviceClass = findClass("com.alibaba.wukong.im.ConversationService");
        if (engine == null || serviceClass == null) {
            return null;
        }
        return invokeStatic(engine, "getIMService", serviceClass);
    }

    /** 查询会话标题(群名); 取不到返回空串。 */
    public String conversationName(String cid) {
        Object conversation = queryConversation(cid);
        if (conversation == null) {
            return "";
        }
        String name = stringValue(conversation, "mTitle", "title", "getTitle", "name", "getName");
        return name == null ? "" : name;
    }

    /**
     * 读取会话置顶消息(根据数据分析: ConversationService.getConvPinMsgList)。
     * uid&lt;=0 时查询全部置顶消息, 失败返回空列表。
     */
    public List<?> loadPinnedMessages(String cid, int limit) {
        if (cid == null || cid.isEmpty()) {
            return Collections.emptyList();
        }
        Object service = conversationService();
        Class<?> callbackClass = findClass("com.alibaba.wukong.Callback");
        if (service == null || callbackClass == null) {
            return Collections.emptyList();
        }
        List<Object> result = new ArrayList<>();
        int count = Math.max(1, limit);
        for (boolean forward : new boolean[]{true, false}) {
            CountDownLatch latch = new CountDownLatch(1);
            Object callback = listCallback(callbackClass, result, latch, "置顶消息");
            Method method = findMethod(service.getClass(), "getConvPinMsgList",
                    cid, 0L, 0L, count, forward, callback);
            if (method == null) {
                DdRuntime.log("置顶消息", "未找到 getConvPinMsgList(Callback) 方法");
                return result;
            }
            try {
                method.setAccessible(true);
                method.invoke(service, cid, 0L, 0L, count, forward, callback);
                DdRuntime.log("置顶消息", "getConvPinMsgList 已调用 cid=" + cid
                        + " forward=" + forward + " count=" + count);
                awaitQuietly(latch, 8000L);
            } catch (Throwable t) {
                DdRuntime.log("置顶消息", "getConvPinMsgList 调用异常 " + t);
                return result;
            }
            if (!result.isEmpty()) {
                break;
            }
        }
        DdRuntime.log("置顶消息", "cid=" + cid + " 共 " + result.size() + " 条");
        return result;
    }

    /**
     * 通过邀请链接入群(根据数据分析: ConversationService.applyJoinGroup)。
     *
     * @param cid  目标群会话 ID
     * @param code 邀请码, 可为空
     * @return 是否成功入群
     */
    public boolean joinGroupByInvite(String cid, String code) {
        if (cid == null || cid.isEmpty()) {
            return false;
        }
        Object service = conversationService();
        Class<?> callbackClass = findClass("com.alibaba.wukong.Callback");
        if (service == null || callbackClass == null) {
            DdRuntime.log("专列加群", "缺少 ConversationService/Callback, 无法入群 cid=" + cid);
            return false;
        }
        CountDownLatch latch = new CountDownLatch(1);
        boolean[] success = new boolean[]{false};
        Object callback = Proxy.newProxyInstance(classLoader, new Class<?>[]{callbackClass},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("onSuccess".equals(name)) {
                        success[0] = true;
                        latch.countDown();
                    } else if ("onException".equals(name) || "onError".equals(name)) {
                        if (args != null && args.length > 0) {
                            DdRuntime.log("专列加群", "入群回调失败 " + args[0]);
                        }
                        latch.countDown();
                    }
                    return proxyDefault(method);
                });
        int origin = (code == null || code.isEmpty()) ? 2 : 1;
        Method method = findMethod(service.getClass(), "applyJoinGroup",
                cid, "", 0L, origin, code == null ? "" : code, callback);
        if (method == null) {
            DdRuntime.log("专列加群", "未找到 applyJoinGroup 方法 cid=" + cid);
            return false;
        }
        try {
            method.setAccessible(true);
            method.invoke(service, cid, "", 0L, origin, code == null ? "" : code, callback);
            DdRuntime.log("专列加群", "applyJoinGroup 已调用 cid=" + cid + " origin=" + origin);
            awaitQuietly(latch, 10000L);
        } catch (Throwable t) {
            DdRuntime.log("专列加群", "applyJoinGroup 调用异常 " + t);
            return false;
        }
        return success[0];
    }

    /**
     * 退出群聊(根据数据分析: 会话服务 quitSilent/quit)。
     *
     * <p>群主退群会被服务端拒绝, 这里只返回 false 并记录原因, 由调用方按“跳过”处理。</p>
     *
     * @param cid 群会话 ID
     * @return 是否成功退出
     */
    public boolean quitGroup(String cid) {
        if (cid == null || cid.isEmpty()) {
            return false;
        }
        Class<?> callbackClass = findClass("com.alibaba.wukong.Callback");
        if (callbackClass == null) {
            DdRuntime.log("退群", "缺少 Callback 类, 无法退群 cid=" + cid);
            return false;
        }
        Object conversation = conversationFromService(cid);
        if (conversation == null) {
            conversation = queryConversation(cid);
        }
        if (isGroupOwner(conversation)) {
            DdRuntime.log("退群", "群主跳过 cid=" + cid);
            return false;
        }
        CountDownLatch latch = new CountDownLatch(1);
        boolean[] success = new boolean[]{false};
        String[] error = new String[]{""};
        Object callback = Proxy.newProxyInstance(classLoader, new Class<?>[]{callbackClass},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("onSuccess".equals(name)) {
                        success[0] = true;
                        latch.countDown();
                    } else if ("onException".equals(name) || "onError".equals(name)) {
                        if (args != null && args.length > 0) {
                            error[0] = String.valueOf(args[args.length - 1]);
                        }
                        latch.countDown();
                    }
                    return proxyDefault(method);
                });
        // 退群消息与RPC链路都按宿主实际结构解析, 任一入口调用成功即停止
        Object quitMessage = buildQuitMessage(cid);
        boolean invoked = invokeConversationQuit(conversation, quitMessage, callback)
                || invokeServiceQuit(cid, quitMessage, callback, callbackClass)
                || invokeImplQuit(cid, quitMessage, callback, callbackClass);
        if (!invoked) {
            DdRuntime.log("退群", "未找到退群方法 cid=" + cid);
            return false;
        }
        awaitQuietly(latch, 10000L);
        if (!success[0]) {
            DdRuntime.log("退群", "退群未成功 cid=" + cid
                    + (error[0].isEmpty() ? " (可能为群主或无权限)" : " " + error[0]));
        }
        return success[0];
    }

    /** 会话对象公开接口 quitSilent/quit(Message, Callback), 跨版本最稳。 */
    private boolean invokeConversationQuit(Object conversation, Object message, Object callback) {
        if (conversation == null) {
            return false;
        }
        for (String name : new String[]{"quitSilent", "quit"}) {
            Method method = findMethod(conversation.getClass(), name, message, callback);
            if (method == null || method.getParameterTypes().length != 2) {
                continue;
            }
            try {
                method.setAccessible(true);
                method.invoke(conversation, message, callback);
                DdRuntime.log("退群", "已调用会话对象 " + name);
                return true;
            } catch (Throwable t) {
                DdRuntime.log("退群", "会话对象 " + name + " 调用异常 " + t);
            }
        }
        return false;
    }

    /** 会话服务上的四参退群方法(部分版本直接暴露 quitSilent/quit)。 */
    private boolean invokeServiceQuit(String cid, Object message, Object callback,
                                      Class<?> callbackClass) {
        Object service = conversationService();
        if (service == null) {
            return false;
        }
        Method method = findMethod(service.getClass(), "quitSilent",
                cid, Boolean.TRUE, message, callback);
        if (method == null) {
            method = findMethod(service.getClass(), "quit", cid, Boolean.TRUE, message, callback);
        }
        if (method == null) {
            method = findQuitImplMethod(service.getClass(), callbackClass);
        }
        if (method == null) {
            return false;
        }
        try {
            method.setAccessible(true);
            method.invoke(service, cid, Boolean.TRUE, message, callback);
            return true;
        } catch (Throwable t) {
            DdRuntime.log("退群", "会话服务退群调用异常 cid=" + cid + " " + t);
            return false;
        }
    }

    /** 宿主的内部退群实现类(混淆短名随版本变化)。 */
    private boolean invokeImplQuit(String cid, Object message, Object callback,
                                   Class<?> callbackClass) {
        Object target = quitImplInstance(callbackClass);
        Method method = target == null ? null : findQuitImplMethod(target.getClass(), callbackClass);
        if (method == null) {
            return false;
        }
        try {
            method.setAccessible(true);
            method.invoke(target, cid, Boolean.TRUE, message, callback);
            return true;
        } catch (Throwable t) {
            DdRuntime.log("退群", "内部退群调用异常 cid=" + cid + " " + t);
            return false;
        }
    }

    /**
     * 取退群内部实现对象: 先复用服务实例里持有的, 再按常见短名尝试无参构造。
     * 7.6.x/8.x 为 conversation.b, 9.x 为 conversation.d, 这里按实际方法签名确认。
     */
    private Object quitImplInstance(Class<?> callbackClass) {
        Object service = conversationService();
        if (service != null && findQuitImplMethod(service.getClass(), callbackClass) != null) {
            return service;
        }
        if (service != null) {
            Class<?> current = service.getClass();
            while (current != null && current != Object.class) {
                for (Field field : current.getDeclaredFields()) {
                    try {
                        field.setAccessible(true);
                        Object value = field.get(service);
                        if (value != null
                                && findQuitImplMethod(value.getClass(), callbackClass) != null) {
                            return value;
                        }
                    } catch (Throwable ignored) {
                    }
                }
                current = current.getSuperclass();
            }
        }
        for (String letter : new String[]{"b", "d", "c", "e", "f"}) {
            Class<?> type = findClass("com.alibaba.wukong.im.conversation." + letter);
            Object instance = newInstance(type);
            if (instance != null && findQuitImplMethod(instance.getClass(), callbackClass) != null) {
                return instance;
            }
        }
        return null;
    }

    /** 当前账号是否该群群主(读不到群信息时返回 false, 由服务端拒绝兜底)。 */
    private boolean isGroupOwner(Object conversation) {
        if (conversation == null) {
            return false;
        }
        long self = getSelfUid();
        if (self <= 0L) {
            return false;
        }
        Object owner = invoke(conversation, "ownerId");
        if (owner == null) {
            owner = invoke(conversation, "getOwnerId");
        }
        return toLong(owner) == self;
    }

    /**
     * 构造退群消息(根据数据分析: ConversationTools.o(uid, 昵称, null, quitV2)
     * → message.d 转换 SendMessageModel), 任一步失败返回 null 由宿主按空消息处理。
     */
    private Object buildQuitMessage(String cid) {
        try {
            long uid = getSelfUid();
            Class<?> toolsClass =
                    findClass("com.alibaba.android.dingtalkim.imtools.ConversationTools");
            Class<?> purposeClass = findClass(
                    "com.alibaba.android.dingtalkim.imtools.ConversationTools$BuildPurpose");
            Object tools = newInstance(toolsClass);
            Object purpose = enumConstantStrict(purposeClass, "quitV2");
            if (tools == null || purpose == null) {
                return null;
            }
            String name = selfDisplayName;
            if (name == null) {
                name = uid > 0L ? getNickByUid(uid) : "";
                if (name.isEmpty()) {
                    name = String.valueOf(uid);
                }
                selfDisplayName = name;
            }
            Method builder = null;
            for (Method method : toolsClass.getDeclaredMethods()) {
                Class<?>[] params = method.getParameterTypes();
                if (!method.getName().equals("o") || params.length != 4) {
                    continue;
                }
                if (params[0] != long.class && params[0] != Long.class) {
                    continue;
                }
                if (params[1] != String.class || !params[3].isInstance(purpose)) {
                    continue;
                }
                builder = method;
                break;
            }
            if (builder == null) {
                return null;
            }
            builder.setAccessible(true);
            Object message = builder.invoke(tools, uid, name, null, purpose);
            return toSendMessageModel(message, name);
        } catch (Throwable t) {
            DdRuntime.log("退群", "构造退群消息失败, 改用空消息 " + t);
            return null;
        }
    }

    /** Message → SendMessageModel: 兼容静态转换方法与 message.d 内的转换器实例。 */
    private Object toSendMessageModel(Object message, String name) {
        if (message == null) {
            return null;
        }
        Class<?> converterClass = findClass("com.alibaba.wukong.im.message.d");
        if (converterClass == null) {
            return null;
        }
        for (Method method : converterClass.getDeclaredMethods()) {
            Class<?>[] params = method.getParameterTypes();
            if (!Modifier.isStatic(method.getModifiers()) || params.length != 2
                    || params[1] != String.class || !params[0].isInstance(message)
                    || !method.getReturnType().getName().endsWith("SendMessageModel")) {
                continue;
            }
            try {
                method.setAccessible(true);
                Object model = method.invoke(null, message, name);
                if (model != null) {
                    return model;
                }
            } catch (Throwable ignored) {
            }
        }
        for (Field field : converterClass.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            try {
                field.setAccessible(true);
                Object converter = field.get(null);
                if (converter == null) {
                    continue;
                }
                for (Method method : converter.getClass().getDeclaredMethods()) {
                    Class<?>[] params = method.getParameterTypes();
                    if (params.length != 2 || params[1] != String.class
                            || !params[0].isInstance(message)
                            || !method.getReturnType().getName().endsWith("SendMessageModel")) {
                        continue;
                    }
                    method.setAccessible(true);
                    Object model = method.invoke(converter, message, name);
                    if (model != null) {
                        return model;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** 严格按名称取枚举常量, 不退回其它用途的常量。 */
    private Object enumConstantStrict(Class<?> enumClass, String name) {
        if (enumClass == null) {
            return null;
        }
        try {
            Object[] constants = enumClass.getEnumConstants();
            if (constants != null) {
                for (Object constant : constants) {
                    if (constant instanceof Enum && name.equals(((Enum<?>) constant).name())) {
                        return constant;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private Object newInstance(Class<?> type) {
        if (type == null) {
            return null;
        }
        try {
            Constructor<?> constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 在内部实现类(含父类)上按签名找退群方法, 优先静默退群。 */
    private Method findQuitImplMethod(Class<?> implClass, Class<?> callbackClass) {
        List<Method> methods = new ArrayList<>();
        Class<?> current = implClass;
        while (current != null && current != Object.class) {
            Collections.addAll(methods, current.getDeclaredMethods());
            current = current.getSuperclass();
        }
        for (String name : new String[]{"quitSilent", "S", "quit", "R"}) {
            for (Method method : methods) {
                if (method.getName().equals(name) && isQuitMethod(method, callbackClass)) {
                    return method;
                }
            }
        }
        for (Method method : methods) {
            if (isQuitMethod(method, callbackClass)) {
                return method;
            }
        }
        return null;
    }

    private boolean isQuitMethod(Method method, Class<?> callbackClass) {
        Class<?>[] params = method.getParameterTypes();
        if (params.length != 4 || method.getReturnType() != void.class) {
            return false;
        }
        if (params[0] != String.class) {
            return false;
        }
        boolean flag = params[1] == boolean.class || params[1] == Boolean.class;
        boolean callback = callbackClass.isAssignableFrom(params[3])
                || params[3].isAssignableFrom(callbackClass);
        // 第 3 个参数是退群消息模型, 允许传 null
        return flag && callback && !params[2].isPrimitive();
    }

    /** 通用列表回调: 把 onSuccess 返回的列表合并到 result。 */
    private Object listCallback(Class<?> callbackClass, List<Object> result,
                                CountDownLatch latch, String tag) {
        return Proxy.newProxyInstance(classLoader, new Class<?>[]{callbackClass},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("onSuccess".equals(name)) {
                        if (args != null) {
                            for (Object arg : args) {
                                collectList(arg, result);
                            }
                        }
                        latch.countDown();
                    } else if ("onException".equals(name) || "onError".equals(name)) {
                        if (args != null && args.length > 0) {
                            DdRuntime.log(tag, "回调失败 " + args[0]);
                        }
                        latch.countDown();
                    }
                    return proxyDefault(method);
                });
    }

    /** 把回调参数(集合或单对象)合并到结果列表。 */
    private void collectList(Object arg, List<Object> result) {
        if (arg == null) {
            return;
        }
        if (arg instanceof Collection) {
            for (Object item : (Collection<?>) arg) {
                if (item != null) {
                    result.add(item);
                }
            }
            return;
        }
        Object nested = getFieldValue(arg, "list");
        if (nested instanceof Collection) {
            collectList(nested, result);
        } else {
            result.add(arg);
        }
    }

    /**
     * 设置会话消息免打扰(根据数据分析: Conversation.updateNotification)。
     *
     * @param off true=开启免打扰(关闭通知), false=取消免打扰
     * @return 是否下发成功
     */
    public boolean setConversationNotificationOff(String cid, boolean off) {
        Object conversation = queryConversation(cid);
        if (conversation == null) {
            DdRuntime.log("群免打扰", "未取到会话, 跳过 cid=" + cid);
            return false;
        }
        Class<?> callbackClass = findClass("com.alibaba.wukong.Callback");
        if (callbackClass == null) {
            return false;
        }
        CountDownLatch latch = new CountDownLatch(1);
        boolean[] success = new boolean[]{false};
        Object callback = Proxy.newProxyInstance(classLoader, new Class<?>[]{callbackClass},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("onSuccess".equals(name)) {
                        success[0] = true;
                        latch.countDown();
                    } else if ("onException".equals(name) || "onError".equals(name)) {
                        if (args != null && args.length > 0) {
                            DdRuntime.log("群免打扰", "回调失败 " + args[0]);
                        }
                        latch.countDown();
                    }
                    return proxyDefault(method);
                });
        // updateNotification(boolean on, Callback): on=false 即关闭通知(免打扰)
        Method method = findMethod(conversation.getClass(), "updateNotification", !off, callback);
        if (method == null) {
            DdRuntime.log("群免打扰", "未找到 updateNotification 方法 cid=" + cid);
            return false;
        }
        try {
            method.setAccessible(true);
            method.invoke(conversation, !off, callback);
            awaitQuietly(latch, 5000L);
        } catch (Throwable t) {
            DdRuntime.log("群免打扰", "updateNotification 调用异常 cid=" + cid + " " + t);
            return false;
        }
        return success[0];
    }

    /**
     * 查询会话当前是否开启消息提醒(即未免打扰), 用于区分「本次才改为免打扰」。
     *
     * @return true=接收消息提醒, false=已免打扰, null=未能读取
     */
    public Boolean isConversationNotificationEnabled(String cid) {
        Object conversation = queryConversation(cid);
        if (conversation == null) {
            return null;
        }
        Method method = findMethod(conversation.getClass(), "isNotificationEnabled");
        if (method == null) {
            return null;
        }
        try {
            method.setAccessible(true);
            Object value = method.invoke(conversation);
            return value instanceof Boolean ? (Boolean) value : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 回退方案: 读取会话的 getMembers 回调。
     */
    private void fetchMembers(Object conversation, List<Object> members) {
        Class<?> callbackClass = findClass("com.alibaba.wukong.Callback");
        if (callbackClass == null) {
            return;
        }
        int before = members.size();
        CountDownLatch latch = new CountDownLatch(1);
        Object callback = memberCallback(callbackClass, members, latch);
        invoke(conversation, "getMembers", callback);
        awaitQuietly(latch, 8000L);
        DdRuntime.log("群成员", "getMembers 回调 新增=" + (members.size() - before)
                + " 累计=" + members.size());
    }

    private Object memberCallback(Class<?> callbackClass, List<Object> members, CountDownLatch latch) {
        return Proxy.newProxyInstance(classLoader, new Class<?>[]{callbackClass},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("onSuccess".equals(name)) {
                        if (args != null) {
                            for (Object arg : args) {
                                collectMembers(arg, members);
                            }
                        }
                        latch.countDown();
                    } else if ("onException".equals(name) || "onError".equals(name)) {
                        if (args != null && args.length > 0) {
                            DdRuntime.log("群成员", "回调失败 " + args[0]);
                        }
                        latch.countDown();
                    }
                    return proxyDefault(method);
                });
    }

    /**
     * 回调参数可能是 List&lt;Member&gt;, 也可能是带成员列表字段的模型。
     */
    private void collectMembers(Object arg, List<Object> members) {
        if (arg == null) {
            return;
        }
        if (arg instanceof Collection) {
            for (Object item : (Collection<?>) arg) {
                if (item != null) {
                    members.add(item);
                }
            }
            return;
        }
        Object nested = getFieldValue(arg, "members");
        if (nested == null) {
            nested = getFieldValue(arg, "memberList");
        }
        if (nested instanceof Collection) {
            collectMembers(nested, members);
        }
    }

    private void parseMembers(List<Object> members, Map<Long, String> result,
                              Map<Long, String> avatars) {
        int fromMember = 0;
        int fromUserbase = 0;
        int unresolved = 0;
        for (Object member : members) {
            if (member == null) {
                continue;
            }
            Object user = invoke(member, "user");
            if (user == null) {
                user = member;
            }
            long uid = toLong(invokeAny(user, "openId", "uid", "getUid"));
            if (uid <= 0L) {
                continue;
            }
            // 方案1: 成员资料 UserProfileObject.avatarMediaId, 不依赖昵称是否为空
            String avatar = stringValue(user, "avatarMediaId", "avatarUrl", "avatar");
            if (avatar.isEmpty() && user != member) {
                avatar = stringValue(member, "avatarMediaId", "avatarUrl", "avatar");
            }
            if (!avatar.isEmpty()) {
                avatars.put(uid, avatar);
            }
            // 与钉钉群内显示保持一致: 群昵称 > 备注 > 个人昵称
            String nick = "";
            Object groupNick = invoke(member, "groupNick");
            if (groupNick != null) {
                nick = stringValue(groupNick, "groupNick", "getGroupNick", "mGroupNick",
                        "displayName", "nick", "name");
            }
            if (nick.isEmpty()) {
                nick = stringValue(user, "remark", "mRemark");
            }
            if (nick.isEmpty()) {
                nick = stringValue(user, "nickname", "nick", "mNick", "displayNick",
                        "getNick", "getDisplayNick", "name");
            }
            if (!nick.isEmpty()) {
                fromMember++;
            } else {
                nick = nickFromUserbase(uid);
                if (!nick.isEmpty()) {
                    fromUserbase++;
                } else {
                    unresolved++;
                }
            }
            result.put(uid, nick);
        }
        DdRuntime.log("群成员", "昵称来源 成员字段=" + fromMember + " userbase=" + fromUserbase
                + " 未解析=" + unresolved);
        DdRuntime.log("群成员", "头像字段 avatarMediaId=" + avatars.size() + "/" + result.size());
    }

    /**
     * 根据数据分析，{@code MemberService.queryDisplayName(cid, uids)} 返回
     * uid -&gt; (显示名, 昵称, 头像 URL), 头像可直接下载, 比 listMembers 完整。
     */
    private void fillAvatarUrlsByRpc(String cid, Map<Long, String> members,
                                     Map<Long, String> avatars) {
        if (members.isEmpty()) {
            return;
        }
        try {
            Class<?> api = findClass("com.alibaba.android.dingtalkim.chat.member.MemberService");
            if (api == null) {
                return;
            }
            Object companion = XposedHelpers.getStaticObjectField(api, "a");
            Object service = XposedHelpers.callMethod(companion, "a");
            if (service == null) {
                return;
            }
            List<Long> uids = new ArrayList<>(members.keySet());
            Method method = findMethod(service.getClass(), "queryDisplayName", cid, uids);
            if (method == null) {
                DdRuntime.log("群成员", "未找到 queryDisplayName(String,List)");
                return;
            }
            method.setAccessible(true);
            int found = 0;
            StringBuilder sample = new StringBuilder();
            // 大群分批查询, 避免单次同步调用过重或被宿主限流
            for (int start = 0; start < uids.size(); start += 100) {
                List<Long> chunk = new ArrayList<>(uids.subList(start,
                        Math.min(start + 100, uids.size())));
                Object value = method.invoke(service, cid, chunk);
                if (!(value instanceof Map)) {
                    continue;
                }
                for (Object item : ((Map<?, ?>) value).entrySet()) {
                    Map.Entry<?, ?> entry = (Map.Entry<?, ?>) item;
                    long uid = toLong(entry.getKey());
                    String url = avatarValueOf(entry.getValue());
                    if (uid <= 0L || url.isEmpty()) {
                        continue;
                    }
                    avatars.put(uid, url);
                    found++;
                    if (sample.length() < 300) {
                        if (sample.length() > 0) {
                            sample.append("; ");
                        }
                        sample.append(uid).append(':').append(shorten(url, 90));
                    }
                }
            }
            DdRuntime.log("群成员", "avatar RPC 头像=" + found + "/" + members.size()
                    + (sample.length() > 0 ? ", 样例: " + sample : ""));
        } catch (Throwable t) {
            DdRuntime.log("群成员", "queryDisplayName 调用失败: " + t);
        }
    }

    /** 从 queryDisplayName 的返回项里取 http 头像地址。 */
    private String avatarValueOf(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof CharSequence) {
            String text = value.toString();
            return text.startsWith("http") ? text : "";
        }
        if (value instanceof Collection) {
            for (Object item : (Collection<?>) value) {
                String url = avatarValueOf(item);
                if (!url.isEmpty()) {
                    return url;
                }
            }
            return "";
        }
        if (value.getClass().isArray()) {
            int length = java.lang.reflect.Array.getLength(value);
            for (int i = 0; i < length; i++) {
                String url = avatarValueOf(java.lang.reflect.Array.get(value, i));
                if (!url.isEmpty()) {
                    return url;
                }
            }
            return "";
        }
        // 不限制字段声明类型, Kotlin/Object 字段里也可能是 String
        for (Class<?> type = value.getClass(); type != null && type != Object.class;
                type = type.getSuperclass()) {
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                try {
                    field.setAccessible(true);
                    Object fieldValue = field.get(value);
                    if (fieldValue instanceof String && ((String) fieldValue).startsWith("http")) {
                        return (String) fieldValue;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        // 最后兜底: 从 toString 里提取 http 地址
        String text = String.valueOf(value);
        int index = text.indexOf("http");
        if (index >= 0) {
            int end = index;
            while (end < text.length() && " ,)]}\"".indexOf(text.charAt(end)) < 0) {
                end++;
            }
            String url = text.substring(index, end);
            if (url.startsWith("http") && url.length() > 12) {
                return url;
            }
        }
        return "";
    }

    private String previewValues(Map<String, String> values, int limit) {
        StringBuilder preview = new StringBuilder();
        int index = 0;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (index++ >= limit) {
                preview.append(" ...");
                break;
            }
            if (preview.length() > 0) {
                preview.append(", ");
            }
            preview.append(entry.getKey()).append(':').append(shorten(entry.getValue(), 80));
        }
        return preview.toString();
    }

    private static String shorten(String text, int max) {
        if (text == null) {
            return "null";
        }
        return text.length() > max ? text.substring(0, max) + "..." : text;
    }

    /** 头像缓存验证日志: 统计 + 前 10 条 uid/mediaId 样例。 */
    private void logAvatarPreview(String cid, Map<Long, String> avatars) {
        if (avatars.isEmpty()) {
            int cached = DdGroupCache.loadAvatars(cid).size();
            DdRuntime.log("群成员", "cid=" + cid + " 本次成员对象头像=0(未返回 avatarMediaId), 已有缓存="
                    + cached + " 条");
            return;
        }
        StringBuilder preview = new StringBuilder();
        int index = 0;
        for (Map.Entry<Long, String> entry : avatars.entrySet()) {
            if (index++ >= 10) {
                preview.append(" ...");
                break;
            }
            if (preview.length() > 0) {
                preview.append(", ");
            }
            String mediaId = entry.getValue();
            if (mediaId != null && mediaId.length() > 120) {
                mediaId = mediaId.substring(0, 120) + "...";
            }
            preview.append(entry.getKey()).append(':').append(mediaId);
        }
        DdRuntime.log("群成员", "cid=" + cid + " 头像缓存=" + avatars.size()
                + " 条, 样例: [" + preview + "]");
    }

    /**
     * 本地 userbase 取不到的成员, 走宿主 NameInterface 批量取名。
     *
     * <p>7.6.55 为 {@code e(String,long,List,NAME_SCHEME,Callback)},
     * 8.x/9.x 为 {@code f(String,long,List,NAME_SCHEME,Callback)}, 按签名探测;
     * 回调元素 {@code g()}=uid, {@code d()}=昵称。</p>
     */
    private void fillNamesByRpc(String cid, Map<Long, String> result) {
        List<Long> unresolved = new ArrayList<>();
        for (Map.Entry<Long, String> entry : result.entrySet()) {
            if (entry.getValue() == null || entry.getValue().isEmpty()) {
                unresolved.add(entry.getKey());
            }
        }
        if (unresolved.isEmpty()) {
            return;
        }
        Map<Long, String> resolved = resolveNamesByRpc(cid, unresolved);
        int filled = 0;
        for (Map.Entry<Long, String> entry : resolved.entrySet()) {
            if (result.containsKey(entry.getKey()) && entry.getValue() != null
                    && !entry.getValue().isEmpty()) {
                result.put(entry.getKey(), entry.getValue());
                filled++;
            }
        }
        DdRuntime.log("群成员", "RPC 昵称 " + filled + "/" + unresolved.size());
    }

    private Map<Long, String> resolveNamesByRpc(String cid, List<Long> uids) {
        Map<Long, String> result = new HashMap<>();
        Class<?> nameInterface = findClass("com.alibaba.android.dingtalk.userbase.NameInterface");
        Class<?> callbackClass = findClass("com.alibaba.wukong.Callback");
        if (nameInterface == null || callbackClass == null) {
            return result;
        }
        Object service = invokeStatic(nameInterface, "b");
        if (service == null) {
            DdRuntime.log("群成员", "NameInterface.b() 返回 null");
            return result;
        }
        Method target = null;
        Object scheme = null;
        boolean withFlag = false;
        StringBuilder candidates = new StringBuilder();
        // b() 返回的可能是子类实例, 直接扫 NameInterface 及其父类, 避免漏掉继承来的 e/f 方法
        Class<?> scanRoot = nameInterface.isInstance(service) ? nameInterface : service.getClass();
        for (Class<?> type = scanRoot; type != null && type != Object.class && target == null;
                type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                Class<?>[] params;
                try {
                    params = method.getParameterTypes();
                } catch (Throwable t) {
                    continue;
                }
                if (params.length != 5 && params.length != 6) {
                    continue;
                }
                if (params[0] != String.class || params[1] != long.class
                        || !List.class.isAssignableFrom(params[2])) {
                    continue;
                }
                if (candidates.length() < 300) {
                    candidates.append(type.getSimpleName()).append('.').append(method.getName())
                            .append('(').append(params.length).append("参) ");
                }
                if (!params[3].isEnum() || !callbackClass.isAssignableFrom(params[params.length - 1])) {
                    continue;
                }
                if (params.length == 6 && params[4] != boolean.class) {
                    continue;
                }
                Object candidateScheme = enumConstant(params[3], "SYSTEM_MSG_GROUP_NORMAL");
                if (candidateScheme == null) {
                    continue;
                }
                target = method;
                scheme = candidateScheme;
                withFlag = params.length == 6;
                break;
            }
        }
        if (target == null) {
            DdRuntime.log("群成员", "未找到 NameInterface 批量取名方法, 实例="
                    + service.getClass().getName() + " 候选=" + candidates);
            return result;
        }
        CountDownLatch latch = new CountDownLatch(1);
        Object callback = nameCallback(callbackClass, result, latch);
        try {
            target.setAccessible(true);
            long selfUid = getSelfUid();
            List<Long> ids = new ArrayList<>(uids);
            if (withFlag) {
                target.invoke(service, cid, selfUid, ids, scheme, Boolean.FALSE, callback);
            } else {
                target.invoke(service, cid, selfUid, ids, scheme, callback);
            }
            DdRuntime.log("群成员", "NameInterface." + target.getName() + " 取名 cid=" + cid
                    + " 人数=" + uids.size());
            awaitQuietly(latch, 8000L);
        } catch (Throwable t) {
            DdRuntime.log("群成员", "NameInterface 取名异常 " + t);
        }
        return result;
    }

    private Object nameCallback(Class<?> callbackClass, Map<Long, String> names, CountDownLatch latch) {
        return Proxy.newProxyInstance(classLoader, new Class<?>[]{callbackClass},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("onSuccess".equals(name)) {
                        if (args != null) {
                            for (Object arg : args) {
                                collectNameItems(arg, names);
                            }
                        }
                        latch.countDown();
                    } else if ("onException".equals(name) || "onError".equals(name)) {
                        if (args != null && args.length > 0) {
                            DdRuntime.log("群成员", "NameInterface 回调失败 " + args[0]);
                        }
                        latch.countDown();
                    }
                    return proxyDefault(method);
                });
    }

    private void collectNameItems(Object arg, Map<Long, String> names) {
        if (!(arg instanceof Collection)) {
            return;
        }
        for (Object item : (Collection<?>) arg) {
            if (item == null) {
                continue;
            }
            long uid = toLong(invokeAny(item, "g", "e", "uid", "openId"));
            String nick = stringValue(item, "d", "b", "f", "nick", "name");
            if (uid > 0L && !nick.isEmpty()) {
                names.put(uid, nick);
            }
        }
    }

    /** 取枚举里的指定常量, 找不到时退回第一个常量。 */
    private Object enumConstant(Class<?> enumClass, String preferred) {
        Object[] constants;
        try {
            constants = enumClass.getEnumConstants();
        } catch (Throwable t) {
            return null;
        }
        if (constants == null || constants.length == 0) {
            return null;
        }
        for (Object constant : constants) {
            if (constant instanceof Enum && preferred.equals(((Enum<?>) constant).name())) {
                return constant;
            }
        }
        // 首选常量不存在时, 先找群/系统语义的常量, 最后才退回第一个
        for (Object constant : constants) {
            if (constant instanceof Enum && ((Enum<?>) constant).name().contains("GROUP")) {
                return constant;
            }
        }
        for (Object constant : constants) {
            if (constant instanceof Enum && ((Enum<?>) constant).name().contains("SYSTEM")) {
                return constant;
            }
        }
        return constants[0];
    }

    private static void awaitQuietly(CountDownLatch latch, long millis) {
        try {
            latch.await(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Proxy 回调的默认返回值, 避免 SDK 调用 hashCode/toString 时拿到 null 出错。
     */
    private static Object proxyDefault(Method method) {
        Class<?> type = method.getReturnType();
        if (type == boolean.class) {
            return Boolean.FALSE;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == char.class) {
            return (char) 0;
        }
        if (type == float.class) {
            return 0f;
        }
        if (type == double.class) {
            return 0d;
        }
        return null;
    }

    /**
     * 取字段或调用无参方法, 用于兼容不同版本的命名。
     */
    private String stringValue(Object target, String... names) {
        if (target == null) {
            return "";
        }
        for (String name : names) {
            try {
                java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
                field.setAccessible(true);
                Object value = field.get(target);
                if (value != null) {
                    return String.valueOf(value);
                }
            } catch (Throwable ignored) {
            }
            Object value = invoke(target, name);
            if (value != null) {
                String text = String.valueOf(value);
                if (!text.isEmpty()) {
                    return text;
                }
            }
        }
        return "";
    }

    /**
     * 拉取会话最近消息。失败返回空列表。
     *
     * <p>优先走 MessageCache: 该类的取消息方法名随版本混淆(7.6.55 为 {@code K},
     * 8.2.0/9.0.5 为 {@code D(String, MessageImpl, int, int[], boolean, long)}),
     * 因此按“返回 List + 首参 String + 含 int”的特征探测, 用
     * {@code (cid, null, 2000, null/false, false, 0)} 形态调用。
     * 取不到时再退回会话对象上的同步列表方法。</p>
     */
    public List<?> loadMessages(String cid, int limit) {
        return loadMessages(cid, limit, 10);
    }

    /**
     * 拉取群消息, 服务端历史翻页页数可配(参照润森: 只翻必要的页)。
     *
     * @param maxHistoryPages 服务端历史最多翻几页, 0 表示不翻服务端历史
     */
    public List<?> loadMessages(String cid, int limit, int maxHistoryPages) {
        if (cid == null || cid.isEmpty()) {
            return Collections.emptyList();
        }
        Object cache = obtainMessageCache();
        List<Object> merged = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        List<?> page = scanMessageCache(cache, cid, null);
        if (page.isEmpty()) {
            Object conversation = queryConversation(cid);
            DdRuntime.log("消息", "cid=" + cid + " MessageCache 无结果, 会话=" + (conversation != null));
            if (conversation != null) {
                page = scanListByConversation(conversation);
            }
        }
        int pages = 1;
        int added = appendNew(page, merged, seen);
        DdRuntime.log("消息", "cid=" + cid + " 第1页 " + page.size() + " 条, 新增 " + added);
        // 服务端历史可用时, 缓存只保留最新一页作为起点, 其余全部交给连续的历史翻页;
        // 缓存分页与历史页交叉会拼出时间断层, 导致当天消息缺段(贴贴漏贴)
        boolean cachePaging = maxHistoryPages <= 0;
        // 以最后一条为锚点继续翻页, 最多 5 页, 直到没有新消息或达到扫描上限
        while (cachePaging && added > 0 && merged.size() < limit && pages < 5) {
            Object anchor = merged.get(merged.size() - 1);
            page = scanMessageCache(cache, cid, anchor);
            if (page.isEmpty()) {
                break;
            }
            added = appendNew(page, merged, seen);
            pages++;
            DdRuntime.log("消息", "cid=" + cid + " 第" + pages + "页 " + page.size()
                    + " 条, 新增 " + added);
            if (added == 0) {
                break;
            }
        }
        if (merged.isEmpty()) {
            DdRuntime.log("消息", "cid=" + cid + " 未取到任何消息");
            return Collections.emptyList();
        }
        // 本地缓存分页结束仍可能缺当天更早的消息, 继续走宿主服务端历史接口按锚点向前翻页
        int historyPages = 0;
        int historyPageLimit = Math.max(0, maxHistoryPages);
        if (historyPageLimit > 0) {
            // 页数跟随扫描条数自动补足(每页 100 条), 上限沿用原来的 10 页,
            // 避免把“每次扫描消息条数”调大后因翻页不足导致贴贴数据不全
            int neededPages = (limit + 99) / 100;
            historyPageLimit = Math.min(10, Math.max(historyPageLimit, neededPages));
        }
        int historyAddedTotal = 0;
        while (merged.size() < limit && historyPages < historyPageLimit) {
            Object anchor = oldestMessage(merged);
            if (anchor == null) {
                break;
            }
            page = loadHistoryMessages(cid, anchor, 100);
            int historyAdded = appendNew(page, merged, seen);
            historyPages++;
            historyAddedTotal += historyAdded;
            DdRuntime.log("消息", "cid=" + cid + " 服务端历史第" + historyPages + "页 "
                    + page.size() + " 条, 新增 " + historyAdded);
            if (page.isEmpty() || historyAdded == 0) {
                break;
            }
            long pageOldest = oldestMessageTime(page);
            if (pageOldest > 0L && pageOldest < startOfTodayMillis()) {
                // 已翻到当天之前, 不再继续
                break;
            }
        }
        if (maxHistoryPages > 0 && historyAddedTotal == 0 && merged.size() < limit) {
            // 服务端历史拿不到数据时回退到缓存分页, 保证仍有消息可贴
            while (added > 0 && merged.size() < limit && pages < 5) {
                Object anchor = merged.get(merged.size() - 1);
                page = scanMessageCache(cache, cid, anchor);
                if (page.isEmpty()) {
                    break;
                }
                added = appendNew(page, merged, seen);
                pages++;
                DdRuntime.log("消息", "cid=" + cid + " 缓存回退第" + pages + "页 "
                        + page.size() + " 条, 新增 " + added);
                if (added == 0) {
                    break;
                }
            }
        }
        // 统一按时间倒序整理, 缓存页与历史页混在一起时也能得到连续的时间线
        sortByCreatedDesc(merged);
        // 断层补页: 当天消息之间出现明显空档, 说明拼出来的消息集合缺了一段,
        // 以空档上沿(较新那条)为锚点再补一页, 最多补 2 页
        int gapFills = 0;
        while (gapFills < 2 && merged.size() < limit) {
            Object gapAnchor = findTodayGapAnchor(merged);
            if (gapAnchor == null) {
                break;
            }
            page = loadHistoryMessages(cid, gapAnchor, 100);
            int gapAdded = appendNew(page, merged, seen);
            gapFills++;
            historyPages++;
            DdRuntime.log("消息", "cid=" + cid + " 断层补页 " + page.size()
                    + " 条, 新增 " + gapAdded);
            if (page.isEmpty() || gapAdded == 0) {
                break;
            }
            sortByCreatedDesc(merged);
        }
        long newest = 0L;
        long oldest = 0L;
        for (Object message : merged) {
            long created = createdTime(message);
            if (created <= 0L) {
                continue;
            }
            if (newest == 0L || created > newest) {
                newest = created;
            }
            if (oldest == 0L || created < oldest) {
                oldest = created;
            }
        }
        DdRuntime.log("消息", "cid=" + cid + " 共 " + merged.size() + " 条, 页数=" + pages
                + " 历史页数=" + historyPages
                + " 时间=" + formatTime(oldest) + " ~ " + formatTime(newest));
        if (merged.size() > limit) {
            return new ArrayList<>(merged.subList(0, limit));
        }
        return merged;
    }

    private static String formatTime(long millis) {
        if (millis <= 0L) {
            return "未知";
        }
        return new java.text.SimpleDateFormat("MM-dd HH:mm:ss",
                java.util.Locale.getDefault()).format(new java.util.Date(millis));
    }

    /** 取消息列表里时间最早的一条, 作为向前翻历史的锚点。 */
    private Object oldestMessage(List<Object> messages) {
        Object oldest = null;
        long oldestTime = Long.MAX_VALUE;
        for (Object message : messages) {
            long created = createdTime(message);
            if (created > 0L && created < oldestTime) {
                oldestTime = created;
                oldest = message;
            }
        }
        if (oldest != null) {
            return oldest;
        }
        return messages.isEmpty() ? null : messages.get(messages.size() - 1);
    }

    private long oldestMessageTime(List<?> messages) {
        long oldest = 0L;
        for (Object message : messages) {
            long created = createdTime(message);
            if (created > 0L && (oldest == 0L || created < oldest)) {
                oldest = created;
            }
        }
        return oldest;
    }

    /** 消息时间空档阈值: 相邻两条超过该间隔视为拼出来了断层。 */
    private static final long MESSAGE_GAP_MS = 2 * 60 * 1000L;

    private void sortByCreatedDesc(List<Object> messages) {
        java.util.Collections.sort(messages, new java.util.Comparator<Object>() {
            @Override
            public int compare(Object left, Object right) {
                return Long.compare(createdTime(right), createdTime(left));
            }
        });
    }

    /**
     * 找出当天消息里的时间断层, 返回断层上沿(较新那条)作为补页锚点。
     *
     * <p>列表需按时间倒序; 只在当天范围内判断, 翻到昨天即视为已覆盖完整, 返回 null。</p>
     */
    private Object findTodayGapAnchor(List<Object> messages) {
        long todayStart = startOfTodayMillis();
        Object previous = null;
        long previousTime = 0L;
        for (Object message : messages) {
            long created = createdTime(message);
            if (created <= 0L) {
                continue;
            }
            if (created < todayStart) {
                return null;
            }
            if (previousTime > 0L && previousTime - created > MESSAGE_GAP_MS) {
                return previous;
            }
            previous = message;
            previousTime = created;
        }
        return null;
    }

    private long startOfTodayMillis() {
        java.util.Calendar calendar = java.util.Calendar.getInstance();
        calendar.set(java.util.Calendar.HOUR_OF_DAY, 0);
        calendar.set(java.util.Calendar.MINUTE, 0);
        calendar.set(java.util.Calendar.SECOND, 0);
        calendar.set(java.util.Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    /**
     * 走宿主 listMessages(FetchMessageParam, Callback) 拉取服务端历史消息。
     * 以 cursor 为锚点向前(更早)翻页, 最多等待 6 秒; 失败返回空列表。
     */
    private List<?> loadHistoryMessages(String cid, Object cursor, int count) {
        try {
            Object conversation = queryConversation(cid);
            if (conversation == null) {
                return Collections.emptyList();
            }
            Class<?> paramClass = findClass("com.alibaba.wukong.im.FetchMessageParam");
            Class<?> callbackClass = findClass("com.alibaba.wukong.Callback");
            if (paramClass == null || callbackClass == null) {
                DdRuntime.log("消息", "cid=" + cid + " 缺少 FetchMessageParam/Callback, 无法拉取历史");
                return Collections.emptyList();
            }
            Object param = paramClass.getDeclaredConstructor().newInstance();
            setFieldQuietly(param, "conversation", conversation);
            setFieldQuietly(param, "cursorMessage", cursor);
            setFieldQuietly(param, "isForward", Boolean.FALSE);
            setFieldQuietly(param, "withRpc", Boolean.TRUE);
            // 只读取历史, 不回写宿主本地消息缓存
            setFieldQuietly(param, "updateCache", Boolean.FALSE);
            setFieldQuietly(param, "directCallback", Boolean.FALSE);
            setFieldQuietly(param, "complementOnlyWithGap", Boolean.FALSE);
            setFieldQuietly(param, "count", Math.max(1, Math.min(count, 100)));
            final CountDownLatch latch = new CountDownLatch(1);
            final List<?>[] holder = new List<?>[1];
            Object callback = Proxy.newProxyInstance(callbackClass.getClassLoader(),
                    new Class<?>[]{callbackClass}, (proxy, method, args) -> {
                        String name = method.getName();
                        if ("onSuccess".equals(name) && args != null && args.length > 0) {
                            Object value = args[args.length - 1];
                            if (value instanceof List) {
                                holder[0] = (List<?>) value;
                            }
                            latch.countDown();
                        } else if ("onException".equals(name)) {
                            latch.countDown();
                        } else if ("hashCode".equals(name)) {
                            return System.identityHashCode(proxy);
                        } else if ("equals".equals(name)) {
                            return args != null && args.length == 1 && args[0] == proxy;
                        } else if ("toString".equals(name)) {
                            return "DdHistoryCallback";
                        }
                        return null;
                    });
            Method target = null;
            for (Method method : conversation.getClass().getMethods()) {
                Class<?>[] params = method.getParameterTypes();
                if (params.length == 2 && params[0] == paramClass && params[1] == callbackClass) {
                    target = method;
                    break;
                }
            }
            if (target == null) {
                DdRuntime.log("消息", "cid=" + cid + " 会话未找到 listMessages 方法");
                return Collections.emptyList();
            }
            target.setAccessible(true);
            target.invoke(conversation, param, callback);
            latch.await(Math.max(500L, historyPageTimeoutMs), TimeUnit.MILLISECONDS);
            if (holder[0] != null) {
                return holder[0];
            }
            return Collections.emptyList();
        } catch (Throwable t) {
            DdRuntime.log("消息", "cid=" + cid + " 拉取服务端历史失败: " + t);
            return Collections.emptyList();
        }
    }

    private static void setFieldQuietly(Object target, String name, Object value) {
        try {
            XposedHelpers.setObjectField(target, name, value);
        } catch (Throwable ignored) {
        }
    }

    private int appendNew(List<?> page, List<Object> merged, Set<Long> seen) {
        int added = 0;
        for (Object message : page) {
            if (message == null) {
                continue;
            }
            long messageId = messageId(message);
            if (messageId > 0L && !seen.add(messageId)) {
                continue;
            }
            merged.add(message);
            added++;
        }
        return added;
    }

    /**
     * 取 MessageCache 实例: 7.6.55 优先从 xmd 门面拿, 其余版本尝试无参构造;
     * 构造失败时返回 Class 本身, 以便调用其中的静态方法。
     */
    private Object obtainMessageCache() {
        if (profile.useXmdFacade) {
            try {
                Class<?> xmd = findClass("defpackage.xmd");
                if (xmd == null) {
                    xmd = findClass("xmd");
                }
                if (xmd != null) {
                    Object instance = invokeStatic(xmd, "n");
                    if (instance != null) {
                        Object cache = invoke(instance, "o");
                        if (cache != null) {
                            return cache;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        Class<?> cacheClass = findClass(MESSAGE_CACHE_CLASS);
        if (cacheClass == null) {
            return null;
        }
        try {
            return cacheClass.getDeclaredConstructor().newInstance();
        } catch (Throwable ignored) {
            return cacheClass;
        }
    }

    /**
     * 在 MessageCache 上按签名特征寻找取消息方法并调用。
     * 要求: 返回 List、首参 String、参数中至少一个 int/Integer;
     * boolean/long 按 false/0 填充, 其余对象参数传 null。
     */
    private List<?> scanMessageCache(Object cache, String cid) {
        return scanMessageCache(cache, cid, null);
    }

    /**
     * 在 MessageCache 上按签名特征寻找取消息方法并调用。
     * anchor 用于分页, 会填入第一个可承载对象的参数。
     */
    private List<?> scanMessageCache(Object cache, String cid, Object anchor) {
        if (cache == null) {
            return Collections.emptyList();
        }
        Class<?> targetClass = cache instanceof Class ? (Class<?>) cache : cache.getClass();
        List<Method> candidates = new ArrayList<>();
        for (Method method : targetClass.getDeclaredMethods()) {
            try {
                if (!List.class.isAssignableFrom(method.getReturnType())) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                if (params.length < 2 || params[0] != String.class) {
                    continue;
                }
                boolean hasInt = false;
                boolean supported = true;
                for (int i = 1; i < params.length; i++) {
                    Class<?> type = params[i];
                    if (type == int.class || type == Integer.class) {
                        hasInt = true;
                    } else if (type == boolean.class || type == Boolean.class
                            || type == long.class || type == Long.class) {
                        // 可按 false/0 填充
                    } else if (type.isPrimitive()) {
                        supported = false;
                        break;
                    }
                }
                if (supported && hasInt) {
                    candidates.add(method);
                }
            } catch (Throwable ignored) {
            }
        }
        // 取消息方法随版本混淆: 7.6.55 为 K, 8.x/9.x 为 D, 按优先级前移
        String[] priority = {"K", "D"};
        int target = 0;
        for (String name : priority) {
            for (int i = target; i < candidates.size(); i++) {
                if (name.equals(candidates.get(i).getName())) {
                    if (i > target) {
                        candidates.add(target, candidates.remove(i));
                    }
                    target++;
                    break;
                }
            }
        }
        // 关键: 真实客户端"打开聊天窗口"时会先调 MessageCache.J 再调 MessageCache.K
        // J 负责触发 SDK 加载消息的 TopicInteraction(mTopicId 等), K 仅读缓存
        // 只在第一页调用一次(anchor == null), 翻页时不再调用(避免 12 群 × 5 页 = 60 次冗余调用)
        if (anchor == null) {
            invokeMessageCacheJ(cache, cid, candidates);
        }
        for (Method method : candidates) {
            try {
                Class<?>[] params = method.getParameterTypes();
                Object[] args = new Object[params.length];
                boolean anchorPlaced = false;
                for (int i = 0; i < params.length; i++) {
                    Class<?> type = params[i];
                    if (i == 0) {
                        args[i] = cid;
                    } else if (type == int.class || type == Integer.class) {
                        // 模拟"打开聊天窗口"的翻页大小, 触发 SDK 加载 TopicInteraction(含 mTopicId)
                        args[i] = 20;
                    } else if (type == boolean.class || type == Boolean.class) {
                        args[i] = Boolean.FALSE;
                    } else if (type == long.class || type == Long.class) {
                        args[i] = 0L;
                    } else if (type.isArray()) {
                        args[i] = null;
                    } else if (!anchorPlaced) {
                        args[i] = anchor;
                        anchorPlaced = true;
                    } else {
                        // 分页上下文对象(如 by8{a=0}), 必须实例化, 否则 SDK 不会加载消息的 TopicInteraction
                        args[i] = instantiatePagingContext(type);
                    }
                }
                method.setAccessible(true);
                Object receiver = Modifier.isStatic(method.getModifiers()) ? null : cache;
                Object result = method.invoke(receiver, args);
                if (result instanceof List && !((List<?>) result).isEmpty()) {
                    List<?> list = (List<?>) result;
                    DdRuntime.log("消息", "MessageCache." + method.getName() + " cid=" + cid
                            + " → " + list.size() + " 条");
                    return list;
                }
            } catch (Throwable ignored) {
            }
        }
        return Collections.emptyList();
    }

    /**
     * 各档位 backgroundMediaIdForPanel 的默认值(根据数据分析提取)。
     * 服务端返回的部分档位缺少该字段, 缺失时 SDK 内部构造的 GroupTopicEmotionReplyObject.extension=null,
     * 导致 transferEnergy RPC 服务端返回"系统繁忙"。
     */
    private static String defaultPanelMediaId(String emotionId) {
        if (emotionId == null) {
            return "@lQLPD4WsutH-3YlIzPCwEJ2-pNd-kWEGVGsvnRxnAA";
        }
        switch (emotionId) {
            case "energy_ydxy_1g":
                return "@lQLPD3YV3eIvIclIzPCwfMOKQgiRCVMGVGrBmOtiAA";
            case "energy_lbym_99g":
            default:
                // 老板英明 99g 及其他档位统一回退到 99g 的固定值(根据数据分析均使用该值)
                return "@lQLPD4WsutH-3YlIzPCwEJ2-pNd-kWEGVGsvnRxnAA";
        }
    }

    /**
     * 实例化分页上下文对象(混淆类, 如 by8{a=0}), 失败时回退 null。
     * 该对象为 null 时, SDK 不会为消息加载 TopicInteraction(mTopicId 等字段),
     * 后续 r99.c(transferEnergy) 会因缺少话题上下文静默失败。
     */
    private static Object instantiatePagingContext(Class<?> type) {
        if (type == null || type.isPrimitive() || type.isArray() || type.isInterface()
                || type.isEnum() || type == String.class || Modifier.isAbstract(type.getModifiers())) {
            return null;
        }
        try {
            java.lang.reflect.Constructor<?> ctor = type.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 模拟"打开聊天窗口"先调一次 MessageCache.J(cid, null, 20, false, by8实例),
     * 触发 SDK 主动加载消息的 TopicInteraction。
     * J 与 K 的差异: J 比 K 少一个 boolean 参数, 内部会发起 TopicInteraction 加载流程。
     */
    private void invokeMessageCacheJ(Object cache, String cid, List<Method> candidates) {
        for (Method method : candidates) {
            if (!"J".equals(method.getName())) {
                continue;
            }
            try {
                Class<?>[] params = method.getParameterTypes();
                Object[] args = new Object[params.length];
                boolean anchorPlaced = false;
                for (int i = 0; i < params.length; i++) {
                    Class<?> type = params[i];
                    if (i == 0) {
                        args[i] = cid;
                    } else if (type == int.class || type == Integer.class) {
                        args[i] = 20;
                    } else if (type == boolean.class || type == Boolean.class) {
                        args[i] = Boolean.FALSE;
                    } else if (type == long.class || type == Long.class) {
                        args[i] = 0L;
                    } else if (type.isArray()) {
                        args[i] = null;
                    } else if (!anchorPlaced) {
                        args[i] = null;
                        anchorPlaced = true;
                    } else {
                        args[i] = instantiatePagingContext(type);
                    }
                }
                method.setAccessible(true);
                Object receiver = Modifier.isStatic(method.getModifiers()) ? null : cache;
                Object result = method.invoke(receiver, args);
                int size = result instanceof List ? ((List<?>) result).size() : -1;
                DdRuntime.log("消息", "预加载 MessageCache.J cid=" + cid + " → " + size + " 条(触发 TopicInteraction)");
                return;
            } catch (Throwable t) {
                DdRuntime.log("消息", "预加载 MessageCache.J 异常 " + t);
            }
        }
    }

    /** 从 MessageImpl.mConversation.mCid 提取会话 cid, 失败回退 conversationId() */
    private String cidOfConversation(Object message) {
        if (message == null) {
            return "";
        }
        try {
            Object conversation = invokeAny(message, "mConversation", "getConversation");
            if (conversation != null) {
                Object cid = invokeAny(conversation, "mCid", "conversationId", "getConversationId", "id");
                if (cid != null) {
                    String value = String.valueOf(cid);
                    if (!value.isEmpty() && !"0".equals(value)) {
                        return value;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return conversationId(message);
    }

    /** 贴贴发送后回查: 重新从 MessageCache 取该消息的最新状态。 */
    public Object reloadMessage(String cid, long messageId) {
        return refreshMessage(cid, messageId);
    }

    /** 通过 MessageCache.D(cid, messageId) 重新拉取 MessageImpl, 用于读取 SDK 回写后的最新状态 */
    private Object refreshMessage(String cid, long messageId) {
        if (cid == null || cid.isEmpty() || messageId <= 0L) {
            return null;
        }
        Object cache = obtainMessageCache();
        if (cache == null) {
            return null;
        }
        Class<?> targetClass = cache instanceof Class ? (Class<?>) cache : cache.getClass();
        for (Method method : targetClass.getDeclaredMethods()) {
            try {
                Class<?>[] params = method.getParameterTypes();
                if (params.length != 2 || params[0] != String.class
                        || (params[1] != long.class && params[1] != Long.class)) {
                    continue;
                }
                if (!method.getReturnType().getSimpleName().contains("Message")) {
                    continue;
                }
                method.setAccessible(true);
                Object receiver = Modifier.isStatic(method.getModifiers()) ? null : cache;
                return method.invoke(receiver, cid, messageId);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /**
     * 会话对象上寻找无参、返回 List 的方法(如 listMessages 的同步变体)。
     */
    private List<?> scanListByConversation(Object conversation) {
        Class<?> conversationClass = conversation.getClass();
        for (Method method : conversationClass.getDeclaredMethods()) {
            try {
                if (method.getParameterTypes().length != 0) {
                    continue;
                }
                if (!List.class.isAssignableFrom(method.getReturnType())) {
                    continue;
                }
                method.setAccessible(true);
                Object result = method.invoke(conversation);
                if (result instanceof List && !((List<?>) result).isEmpty()) {
                    List<?> list = (List<?>) result;
                    DdRuntime.log("消息", "Conversation." + method.getName() + " → " + list.size() + " 条");
                    return list;
                }
            } catch (Throwable ignored) {
            }
        }
        return Collections.emptyList();
    }

    public long senderId(Object message) {
        Object value = invokeAny(message, "senderId", "getSenderId", "sender");
        return toLong(value);
    }

    /** 消息发送者昵称, 用于“0:昵称”精确解析 uid */
    public String senderName(Object message) {
        Object value = invokeAny(message, "senderName", "getSenderName", "senderNick", "getSenderNick", "nickName");
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * 提取文本消息内容; 非文本消息或读取失败时返回空串。
     *
     * <p>用于发送每日群消息前检查群内是否已有相同内容, 取不到时调用方退回本地发送记录判断。</p>
     */
    public String messageText(Object message) {
        if (message == null) {
            return "";
        }
        Object content = getFieldValue(message, "messageContent");
        if (content == null) {
            content = getFieldValue(message, "mMessageContent");
        }
        if (content == null) {
            content = invokeAny(message, "getMessageContent");
        }
        if (content == null) {
            return "";
        }
        String text = textValue(invokeAny(content, "getText", "getContent"));
        if (!text.isEmpty()) {
            return text;
        }
        for (String name : new String[]{"text", "mText", "content", "mContent"}) {
            text = textValue(getFieldValue(content, name));
            if (!text.isEmpty()) {
                return text;
            }
        }
        return "";
    }

    private static String textValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    public long messageId(Object message) {
        return toLong(invokeAny(message, "messageId", "getMessageId"));
    }

    public long createdTime(Object message) {
        return toLong(invokeAny(message, "createdAt", "getCreatedAt", "createdTime", "getCreatedTime",
                "sentTime", "getSentTime"));
    }

    /**
     * 发送一条 @ 目标用户的文本提醒, 返回是否成功下发。
     */
    public boolean sendAtText(String cid, long uid, String name, String text) {
        Map<Long, String> atUsers = new LinkedHashMap<>();
        atUsers.put(uid, name);
        return sendAtText(cid, atUsers, text);
    }

    /**
     * 发送一条同时 @ 多个用户的文本提醒(统一提醒), 返回是否成功下发。
     */
    public boolean sendAtText(String cid, Map<Long, String> atUsers, String text) {
        if (cid == null || cid.isEmpty() || text == null || text.isEmpty()
                || atUsers == null || atUsers.isEmpty()) {
            return false;
        }
        // 文本用群显示名(去掉括号备注), atOpenIds 的 value 用完整显示名, 客户端才能识别成可点击的 @
        HashMap<Long, String> atMap = new HashMap<>();
        String finalText = text;
        for (Map.Entry<Long, String> entry : atUsers.entrySet()) {
            if (entry.getKey() == null) {
                continue;
            }
            String name = entry.getValue() == null ? "" : entry.getValue();
            String display = getGroupDisplayName(cid, entry.getKey());
            if (display.isEmpty()) {
                display = name;
            }
            atMap.put(entry.getKey(), display);
            String mention = display;
            int paren = display.indexOf('(');
            if (paren > 0) {
                mention = display.substring(0, paren);
            }
            if (!name.isEmpty() && !mention.isEmpty() && !name.equals(mention)) {
                finalText = finalText.replace("@" + name, "@" + mention);
            }
        }
        // 7.6.55: MessageBuilderParam.text 用可见文案, atOpenIds 单独传 uid -> 昵称
        DdRuntime.log("提醒", "发送@ cid=" + cid + " 人数=" + atMap.size()
                + " at=" + atMap + " text=" + finalText);
        if (sendViaSendTo(cid, finalText, atMap)) {
            return true;
        }
        return sendAtTextLegacy(cid, atUsers, text);
    }


    private boolean sendAtTextLegacy(String cid, Map<Long, String> atUsers, String text) {
        if (cid == null || cid.isEmpty() || text == null || text.isEmpty()
                || atUsers == null || atUsers.isEmpty()) {
            return false;
        }
        Map<Long, String> atMap = new LinkedHashMap<>();
        String finalText = text;
        for (Map.Entry<Long, String> entry : atUsers.entrySet()) {
            if (entry.getKey() == null) {
                continue;
            }
            String name = entry.getValue() == null ? "" : entry.getValue();
            String display = getGroupDisplayName(cid, entry.getKey());
            if (display.isEmpty()) {
                display = name;
            }
            // 宿主的 atOpenIds 以 uid(Long) 为 key, 不能用字符串 uid
            atMap.put(entry.getKey(), display);
            // 文案里用群昵称(不带括号里的真实昵称), atMap 的值用完整显示名
            String mention = display;
            int paren = display.indexOf('(');
            if (paren > 0) {
                mention = display.substring(0, paren);
            }
            if (!name.isEmpty() && !mention.isEmpty() && !name.equals(mention)) {
                finalText = finalText.replace("@" + name, "@" + mention);
            }
        }
        DdRuntime.log("提醒", "发送@ cid=" + cid + " 人数=" + atUsers.size() + " text=" + finalText);
        try {
            Class<?> engineClass = findClass("com.alibaba.wukong.im.IMEngine");
            Class<?> builderClass = findClass("com.alibaba.wukong.im.MessageBuilder");
            Class<?> serviceClass = findClass("com.alibaba.wukong.im.MessageService");
            Class<?> paramClass = findClass("com.alibaba.wukong.im.message.MessageBuilderParam");
            if (engineClass == null || builderClass == null || serviceClass == null || paramClass == null) {
                Log.error("dd: 缺少 @ 消息发送类");
                DdRuntime.log("提醒", "缺少 @ 消息发送类");
                return false;
            }
            Object builder = invokeStatic(engineClass, "getIMService", builderClass);
            Object service = invokeStatic(engineClass, "getIMService", serviceClass);
            if (builder == null || service == null) {
                Log.error("dd: 获取 MessageBuilder/MessageService 失败");
                DdRuntime.log("提醒", "获取 MessageBuilder/MessageService 失败");
                return false;
            }
            Object param = XposedHelpers.newInstance(paramClass);
            XposedHelpers.setObjectField(param, "text", finalText);
            XposedHelpers.setObjectField(param, "atOpenIds", atMap);
            Object message = invoke(builder, "buildTextMessage", param);
            if (message == null) {
                Log.error("dd: buildTextMessage 未命中");
                DdRuntime.log("提醒", "buildTextMessage 未命中");
                return false;
            }
            invoke(builder, "appendAtOpenIdInfo", message, atMap);
            Object conversation = conversationByCid(cid);
            if (conversation != null) {
                XposedHelpers.setObjectField(message, "mConversation", conversation);
            }
            List<Object> messages = new ArrayList<>();
            messages.add(message);
            Method send = findMethod(service.getClass(), "sendMessages",
                    messages, cid, null, null, null);
            if (send == null) {
                Log.error("dd: sendMessages 未命中");
                DdRuntime.log("提醒", "sendMessages 未命中");
                return false;
            }
            send.setAccessible(true);
            send.invoke(service, messages, cid, null, null, null);
            DdRuntime.log("提醒", "发送@ 成功 cid=" + cid + " 人数=" + atUsers.size());
            return true;
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.log("提醒", "发送@ 异常 " + t);
            return false;
        }
    }

    /**
     * 取群成员在群里的显示名, 与钉钉 @ 消息 atOpenIds 的 value 一致,
     * 形如 "昵称(昵称)"。取不到返回空串。
     */
    public String getGroupDisplayName(String cid, long uid) {
        if (cid == null || cid.isEmpty() || uid <= 0L) {
            return "";
        }
        try {
            Class<?> engineClass = findClass("com.alibaba.wukong.im.IMEngine");
            Class<?> memberServiceClass = findClass("com.alibaba.wukong.im.MemberService");
            if (engineClass == null || memberServiceClass == null) {
                return "";
            }
            Object service = invokeStatic(engineClass, "getIMService", memberServiceClass);
            if (service == null) {
                return "";
            }
            List<Long> uids = new ArrayList<>();
            uids.add(uid);
            Method method = findMethod(service.getClass(), "queryDisplayName", cid, uids);
            if (method == null) {
                return "";
            }
            method.setAccessible(true);
            Object result = method.invoke(service, cid, uids);
            if (result == null) {
                return "";
            }
            Object value = result;
            if (result instanceof Map) {
                value = ((Map<?, ?>) result).get(uid);
                if (value == null) {
                    value = ((Map<?, ?>) result).get(String.valueOf(uid));
                }
            }
            return firstDisplayName(value);
        } catch (Throwable t) {
            DdRuntime.log("提醒", "查询群显示名失败 uid=" + uid + " " + t);
            return "";
        }
    }

    /** 从 queryDisplayName 的返回值里取第一个显示名。 */
    private String firstDisplayName(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof CharSequence) {
            return String.valueOf(value).trim();
        }
        if (value instanceof Collection) {
            for (Object item : (Collection<?>) value) {
                String text = firstDisplayName(item);
                if (!text.isEmpty()) {
                    return text;
                }
            }
            return "";
        }
        if (value.getClass().isArray()) {
            int length = java.lang.reflect.Array.getLength(value);
            for (int i = 0; i < length; i++) {
                String text = firstDisplayName(java.lang.reflect.Array.get(value, i));
                if (!text.isEmpty()) {
                    return text;
                }
            }
            return "";
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? "" : text;
    }

    /**
     * 批量取群成员显示名(uid -&gt; 显示名), 用于一次补齐一批贴手的昵称。
     * 先走 MemberService 的显示名接口, 取不到的再走 NameInterface 批量取名,
     * 后者不要求对方是群成员(贴手可能是外部或已退群的人)。
     */
    public Map<Long, String> queryDisplayNames(String cid, Collection<Long> uids) {
        Map<Long, String> result = new LinkedHashMap<>();
        if (cid == null || cid.isEmpty() || uids == null || uids.isEmpty()) {
            return result;
        }
        List<Long> all = new ArrayList<>(uids);
        try {
            Class<?> engineClass = findClass("com.alibaba.wukong.im.IMEngine");
            Class<?> memberServiceClass = findClass("com.alibaba.wukong.im.MemberService");
            Object service = null;
            if (engineClass != null && memberServiceClass != null) {
                service = invokeStatic(engineClass, "getIMService", memberServiceClass);
            }
            Method method = service == null ? null
                    : findMethod(service.getClass(), "queryDisplayName", cid, all);
            if (method != null) {
                method.setAccessible(true);
                for (int start = 0; start < all.size(); start += 100) {
                    List<Long> chunk = new ArrayList<>(all.subList(start,
                            Math.min(start + 100, all.size())));
                    Object value = method.invoke(service, cid, chunk);
                    if (!(value instanceof Map)) {
                        continue;
                    }
                    for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                        long uid = toLong(entry.getKey());
                        String name = cleanDisplayName(firstDisplayName(entry.getValue()));
                        if (uid > 0L && !name.isEmpty()) {
                            result.put(uid, name);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            DdRuntime.log("群成员", "批量显示名查询失败: " + t);
        }
        // 宿主显示名接口取不到的, 用 NameInterface 按 uid 批量取名
        List<Long> rest = new ArrayList<>();
        for (Long uid : all) {
            if (uid != null && uid > 0L && !result.containsKey(uid)) {
                rest.add(uid);
            }
        }
        if (!rest.isEmpty()) {
            Map<Long, String> rpc = resolveNamesByRpc(cid, rest);
            for (Map.Entry<Long, String> entry : rpc.entrySet()) {
                String name = cleanDisplayName(entry.getValue());
                if (entry.getKey() > 0L && !name.isEmpty()) {
                    result.put(entry.getKey(), name);
                }
            }
        }
        if (!result.isEmpty()) {
            DdRuntime.log("群成员", cid + " 批量显示名 " + result.size() + "/" + all.size());
        }
        return result;
    }

    /** "昵称(昵称)" 形式只保留昵称部分。 */
    private String cleanDisplayName(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        int open = text.indexOf('(');
        int close = text.lastIndexOf(')');
        if (open > 0 && close == text.length() - 1) {
            String inner = text.substring(open + 1, close);
            if (inner.equals(text.substring(0, open))) {
                return inner;
            }
        }
        return text;
    }

    /**
     * 发送一条普通文本消息(不 @ 任何人), 返回是否成功下发。
     */
    public boolean sendText(String cid, String text) {
        if (cid == null || cid.isEmpty() || text == null || text.isEmpty()) {
            return false;
        }
        if (sendViaSendTo(cid, text, new HashMap<Long, String>())) {
            return true;
        }
        return sendTextLegacy(cid, text);
    }

    /** 按 cid 取会话对象。7.6.55/8.x 用 l(String), 9.0.5 改用 m/queryByCid/C。 */
    private Object conversationByCid(String cid) {
        if (cid == null || cid.isEmpty()) {
            return null;
        }
        try {
            Class<?> convClass = findClass("com.alibaba.wukong.im.conversation.a");
            if (convClass == null) {
                return null;
            }
            Object helper = XposedHelpers.newInstance(convClass);
            for (String method : new String[]{"l", "m", "queryByCid", "C"}) {
                Object conversation = invoke(helper, method, cid);
                if (conversation != null) {
                    return conversation;
                }
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 已验证可用的发送路径: MessageBuilder.buildTextMessage + Message.sendTo。
     *
     * <p>对应能正常发出消息的实现: 回调 onSuccess 返回已发送消息, onException 返回
     * 错误码和原因。这里等待回调最多 10 秒, 避免只插入本地“发送中”一直转圈。</p>
     */
    private boolean sendViaSendTo(String cid, String text, HashMap<Long, String> atMap) {
        try {
            Object conversation = conversationByCid(cid);
            Class<?> engineClass = findClass("com.alibaba.wukong.im.IMEngine");
            Class<?> builderType = findClass("com.alibaba.wukong.im.MessageBuilder");
            Class<?> paramClass = findClass("com.alibaba.wukong.im.message.MessageBuilderParam");
            Class<?> callbackType = findClass("com.alibaba.wukong.Callback");
            if (callbackType == null) {
                callbackType = findClass("com.alibaba.wukong.im.Callback");
            }
            if (conversation == null || engineClass == null || builderType == null
                    || paramClass == null || callbackType == null) {
                return false;
            }
            Object builder = XposedHelpers.callStaticMethod(engineClass, "getIMService", builderType);
            if (builder == null) {
                return false;
            }
            Object param = XposedHelpers.newInstance(paramClass);
            XposedHelpers.setObjectField(param, "text", text);
            XposedHelpers.setObjectField(param, "atOpenIds",
                    atMap == null ? new HashMap<Long, String>() : atMap);
            Object message;
            try {
                message = XposedHelpers.callMethod(builder, "buildTextMessage", param);
            } catch (Throwable t) {
                message = XposedHelpers.callMethod(builder, "buildTextMessage", text);
            }
            if (message == null) {
                return false;
            }
            // 仅设置 MessageBuilderParam.atOpenIds 不足以让客户端识别可点击 @, 需要再追加 at 信息
            try {
                XposedHelpers.callMethod(builder, "appendAtOpenIdInfo", message,
                        atMap == null ? new HashMap<Long, String>() : atMap);
            } catch (Throwable t) {
                DdRuntime.log("发送", "appendAtOpenIdInfo 失败: " + t);
            }
            final CountDownLatch latch = new CountDownLatch(1);
            final boolean[] success = {false};
            Object callback = Proxy.newProxyInstance(classLoader,
                    new Class<?>[]{callbackType}, (proxy, method, args) -> {
                        String name = method.getName();
                        if ("onSuccess".equals(name)) {
                            success[0] = true;
                            Object value = args != null && args.length > 0 ? args[0] : null;
                            DdRuntime.log("发送", "sendTo 成功 cid=" + cid
                                    + " messageId=" + (value == null ? 0L : messageId(value))
                                    + " at=" + (atMap == null ? 0 : atMap.size()));
                            latch.countDown();
                        } else if ("onException".equals(name)) {
                            String code = args != null && args.length > 0
                                    ? String.valueOf(args[0]) : "";
                            String reason = args != null && args.length > 1
                                    ? String.valueOf(args[1]) : "";
                            DdRuntime.log("发送", "sendTo 失败 cid=" + cid
                                    + " code=" + code + " reason=" + reason);
                            latch.countDown();
                        }
                        return null;
                    });
            XposedHelpers.callMethod(message, "sendTo", conversation, callback);
            boolean completed = latch.await(10L, TimeUnit.SECONDS);
            if (!completed) {
                DdRuntime.log("发送", "sendTo 超时未回调 cid=" + cid);
            }
            return completed && success[0];
        } catch (Throwable t) {
            DdRuntime.log("发送", "sendTo 异常 " + t);
            return false;
        }
    }

    private boolean sendTextLegacy(String cid, String text) {
        if (cid == null || cid.isEmpty() || text == null || text.isEmpty()) {
            return false;
        }
        try {
            Class<?> engineClass = findClass("com.alibaba.wukong.im.IMEngine");
            Class<?> builderClass = findClass("com.alibaba.wukong.im.MessageBuilder");
            Class<?> serviceClass = findClass("com.alibaba.wukong.im.MessageService");
            Class<?> paramClass = findClass("com.alibaba.wukong.im.message.MessageBuilderParam");
            if (engineClass == null || builderClass == null || serviceClass == null || paramClass == null) {
                Log.error("dd: 缺少文本消息发送类");
                DdRuntime.log("群消息", "缺少文本消息发送类");
                return false;
            }
            Object builder = invokeStatic(engineClass, "getIMService", builderClass);
            Object service = invokeStatic(engineClass, "getIMService", serviceClass);
            if (builder == null || service == null) {
                Log.error("dd: 获取 MessageBuilder/MessageService 失败");
                DdRuntime.log("群消息", "获取 MessageBuilder/MessageService 失败");
                return false;
            }
            Object param = XposedHelpers.newInstance(paramClass);
            XposedHelpers.setObjectField(param, "text", text);
            // 与钉钉手动发送的普通消息保持一致: atOpenIds 为空 Map 而不是 null
            XposedHelpers.setObjectField(param, "atOpenIds", new LinkedHashMap<Long, String>());
            Object message = invoke(builder, "buildTextMessage", param);
            if (message == null) {
                Log.error("dd: buildTextMessage 未命中");
                DdRuntime.log("群消息", "buildTextMessage 未命中");
                return false;
            }
            List<Object> messages = new ArrayList<>();
            messages.add(message);
            Object conversation = conversationByCid(cid);
            if (conversation != null) {
                XposedHelpers.setObjectField(message, "mConversation", conversation);
            }
            Method send = findMethod(service.getClass(), "sendMessages",
                    messages, cid, null, null, null);
            if (send == null) {
                Log.error("dd: sendMessages 未命中");
                DdRuntime.log("群消息", "sendMessages 未命中");
                return false;
            }
            send.setAccessible(true);
            if (!messageServiceLogged) {
                messageServiceLogged = true;
                DdRuntime.log("发送", "MessageService 方法=" + describeClass(service.getClass()));
                DdRuntime.log("发送", "sendMessages 签名=" + send);
            }
            send.invoke(service, messages, cid, null, null, null);
            return true;
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.log("群消息", "发送文本异常 " + t);
            return false;
        }
    }

    public String conversationId(Object message) {
        Object value = invokeAny(message, "conversationId", "getConversationId");
        return value == null ? "" : String.valueOf(value);
    }

    /** 是否可用于贴贴(未撤回、未删除, 且为普通用户发送的非机器人/非系统消息) */
    public boolean isUsable(Object message) {
        try {
            Object recall = invokeAny(message, "recallStatus", "getRecallStatus");
            long recallStatus = toLong(recall);
            if (recallStatus != 0L) {
                return false;
            }
        } catch (Throwable ignored) {
        }
        try {
            Object deleted = invokeAny(message, "isDeleted", "getDeleted");
            if (deleted instanceof Boolean && (Boolean) deleted) {
                return false;
            }
        } catch (Throwable ignored) {
        }
        // 发送者类型: 只处理普通用户(creatorType.typeValue == 1)
        try {
            Object creatorType = invokeAny(message, "creatorType", "getCreatorType");
            if (creatorType != null) {
                long type = toLong(invokeAny(creatorType, "typeValue", "getTypeValue", "type", "getType"));
                if (type > 0L && type != 1L) {
                    return false;
                }
            }
        } catch (Throwable ignored) {
        }
        // 机器人/智能助手消息
        try {
            Object extension = getFieldValue(message, "mExtension");
            if (!(extension instanceof Map)) {
                extension = invokeAny(message, "extension", "getExtension");
            }
            if (extension instanceof Map) {
                Map<?, ?> map = (Map<?, ?>) extension;
                if (map.containsKey("intelligentBizType")
                        || map.containsKey("incoming_robot_msg_flag")) {
                    return false;
                }
            }
        } catch (Throwable ignored) {
        }
        // 系统消息类型 1200~1205
        try {
            Object content = invokeAny(message, "messageContent", "getMessageContent");
            if (content != null) {
                long type = toLong(invokeAny(content, "type", "getType"));
                if (type >= 1200L && type <= 1205L) {
                    return false;
                }
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    /** 查询消息的完整贴贴详情, 历史消息不会把 interaction 一直保存在 localExtras。 */
    public Object topicInteraction(Object message) {
        if (message == null || !isEmotionSupported()) {
            return null;
        }
        Class<?> sender = findClass(profile.senderClass);
        if (sender == null) {
            return null;
        }
        if (!topicInteractionScanned) {
            topicInteractionScanned = true;
            for (Method method : sender.getDeclaredMethods()) {
                if (!Modifier.isStatic(method.getModifiers())
                        || method.getParameterTypes().length != 1
                        || !method.getReturnType().getSimpleName().contains("TopicInteractionObject")
                        || !method.getParameterTypes()[0].isAssignableFrom(message.getClass())) {
                    continue;
                }
                method.setAccessible(true);
                topicInteractionMethod = method;
                break;
            }
            DdRuntime.log("贴贴记录", "历史详情查询方法="
                    + (topicInteractionMethod == null ? "未找到" : topicInteractionMethod.getName()));
        }
        if (topicInteractionMethod == null) {
            return null;
        }
        try {
            return topicInteractionMethod.invoke(null, message);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 取消息上已贴的表情 ID 集合。
     *
     * <p>7.6.55 的 {@code r99.j(Message)} 返回 List, 元素 toString() 即表情 ID;
     * 部分版本返回 Set 或 TextEmotionObject, 这里统一按 Collection 读取。</p>
     */
    public Set<String> emotionIds(Object message) {
        Set<String> result = new HashSet<>();
        if (!isEmotionSupported()) {
            return result;
        }
        Class<?> sender = findClass(profile.senderClass);
        if (sender == null) {
            return result;
        }
        List<String> methods = new ArrayList<>(profile.emotionListMethods);
        if (methods.isEmpty() && profile.emotionList != null && !profile.emotionList.isEmpty()) {
            methods.add(profile.emotionList);
        }
        // 同一版本可能同时存在“服务端已贴”和“服务端+本地合并”两个查询方法, 取并集更稳
        for (String methodName : methods) {
            Object value = invokeStatic(sender, methodName, message);
            if (!(value instanceof Collection)) {
                value = invokeStatic(sender, methodName, Collections.singletonList(message));
            }
            if (value instanceof Collection) {
                for (Object item : (Collection<?>) value) {
                    String id = emotionIdOf(item);
                    if (!id.isEmpty()) {
                        result.add(id);
                    }
                }
            }
        }
        return result;
    }

    /** 当前账号在这条消息上已经贴过的表情 id 集合(同一条消息可贴不同档, 同档不能重复)。 */
    public Set<String> myEmotionIds(Object message) {
        // 以宿主服务端/本地合并结果为基准, 再叠加尚未同步的 localEmotion 增量
        Set<String> result = emotionIds(message);
        Object extras = invokeAny(message, "getLocalExtras", "localExtras",
                "getExtension", "extension");
        if (extras instanceof java.util.Map) {
            Object local = ((java.util.Map<?, ?>) extras).get("localEmotion");
            if (local != null) {
                try {
                    org.json.JSONObject json = new org.json.JSONObject(String.valueOf(local));
                    org.json.JSONArray add = json.optJSONArray("add");
                    if (add != null) {
                        for (int i = 0; i < add.length(); i++) {
                            String id = add.optString(i, "");
                            if (!id.isEmpty()) {
                                result.add(id);
                            }
                        }
                    }
                    org.json.JSONArray remove = json.optJSONArray("remove");
                    if (remove != null) {
                        for (int i = 0; i < remove.length(); i++) {
                            result.remove(remove.optString(i, ""));
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return result;
    }

    /** 表情列表元素可能是 ID 字符串, 也可能是 TextEmotionObject */
    private String emotionIdOf(Object item) {        if (item == null) {
            return "";
        }
        if (item instanceof CharSequence) {
            return item.toString();
        }
        try {
            Object value = XposedHelpers.getObjectField(item, "emotionId");
            if (value == null) {
                value = invokeAny(item, "emotionId", "getEmotionId");
            }
            return value == null ? "" : String.valueOf(value);
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 按档位发送贴贴, energy 为档位能量(1/3/5/10/66/99)。成功返回 true。
     */
    public boolean sendEmotion(Object message, int energy) {
        return sendEmotion(message, energy, 8000L);
    }

    /**
     * 按档位发送贴贴, 发送后按 confirmTimeoutMs 等待 SDK 回写 localEmotion 确认结果。
     * confirmTimeoutMs=0 表示发送即走不等待确认(参照润森实现), 直接按成功返回。
     */
    public boolean sendEmotion(Object message, int energy, long confirmTimeoutMs) {
        if (!isEmotionSupported()) {
            DdRuntime.log("贴贴", "当前钉钉版本未适配发送类, 跳过 energy=" + energy);
            return false;
        }
        Class<?> emotionClass = findClass(TEXT_EMOTION_CLASS);
        if (emotionClass == null) {
            Log.error("dd: 找不到 TextEmotionObject");
            return false;
        }
        DdEmotionTiers.Tier tier = DdEmotionTiers.find(energy);
        if (tier == null) {
            tier = DdEmotionTiers.best(energy);
        }
        if (tier == null) {
            tier = DdEmotionTiers.fallback();
        }
        try {
            // 贴之前最后防线: 该消息已贴过任一档则绝不发送,
            // 防止候选筛选后状态变化(实时回写/手动贴过/state被重置)导致重复贴
            Set<String> already = myEmotionIds(message);
            if (!already.isEmpty()) {
                DdRuntime.log("贴贴", "发送前检查: messageId=" + messageId(message)
                        + " 已贴过" + already + ", 取消发送");
                return false;
            }
            Object emotion = emotionClass.getDeclaredConstructor().newInstance();
            setField(emotion, "emotionId", tier.id);
            setField(emotion, "emotionName", tier.name);
            setField(emotion, "text", null);
            setField(emotion, "backgroundId", tier.backgroundId.isEmpty() ? null : tier.backgroundId);
            setField(emotion, "backgroundMediaId", tier.backgroundMediaId);
            // 关键: 服务端返回的部分档位(如 99g)缺少 backgroundMediaIdForPanel,
            // 但根据数据分析，客户端都硬编码了该值, 缺失时 SDK 内部构造的 GroupTopicEmotionReplyObject.extension=null,
            // 导致 transferEnergy RPC 服务端返回"系统繁忙"
            String panelMediaId = tier.backgroundMediaIdForPanel;
            if (panelMediaId == null || panelMediaId.isEmpty()) {
                panelMediaId = defaultPanelMediaId(tier.id);
            }
            setField(emotion, "backgroundMediaIdForPanel", panelMediaId);
            setField(emotion, "isRecentlyEmotion", Boolean.FALSE);
            setField(emotion, "benefitType", tier.benefitType);
            setField(emotion, "longText", null);
            setExtension(emotion, tier.energy);

            // 关键: 发送前主动调用 r99.n(message) 触发 SDK 加载该消息的 TopicInteraction
            // 真实用户打开聊天窗口时 SDK 会对每条消息调用一次, 模块之前漏了这一步,
            // 导致 r99.c(transferEnergy) 内部拿不到 mTopicId 而静默失败/服务端返回系统繁忙
            Object interaction = topicInteraction(message);
            DdRuntime.log("贴贴", "预加载 TopicInteraction messageId=" + messageId(message)
                    + " 结果=" + (interaction != null));

            Class<?> sender = findClass(profile.senderClass);
            if (sender == null) {
                Log.error("dd: 找不到发送类 " + profile.senderClass);
                return false;
            }
            for (Method method : sender.getDeclaredMethods()) {
                try {
                    if (!method.getName().equals(profile.sendWithMap)) {
                        continue;
                    }
                    Class<?>[] params = method.getParameterTypes();
                    if (params.length != 5 || params[2] != boolean.class) {
                        continue;
                    }
                    if (!params[1].isAssignableFrom(emotionClass)) {
                        continue;
                    }
                    method.setAccessible(true);
                    // 根据数据分析，手动贴时传 null listener, 这里保持一致;
                    // 成败以 SDK 回写 localEmotion 后查询消息上的已贴表情为准
                    Object listener = null;
                    // 第三个参数 false(跟手动贴一致), 真实客户端非重发场景为 false
                    // 详细记录提交给钉钉的数据, runtime 不截断
                    org.json.JSONObject submit = new org.json.JSONObject();
                    submit.put("messageId", messageId(message));
                    submit.put("senderUid", senderId(message));
                    submit.put("emotionId", tier.id);
                    submit.put("emotionName", tier.name);
                    submit.put("energy", tier.energy);
                    submit.put("backgroundId", tier.backgroundId);
                    submit.put("backgroundMediaId", tier.backgroundMediaId);
                    submit.put("backgroundMediaIdForPanel", panelMediaId);
                    submit.put("benefitType", tier.benefitType);
                    DdRuntime.log("贴贴提交", profile.senderClass + "." + method.getName()
                            + " " + submit);
                    Object invokeResult = method.invoke(null, message, emotion, Boolean.FALSE, null, listener);
                    DdRuntime.log("贴贴返回", "messageId=" + messageId(message)
                            + " result=" + (invokeResult == null ? "null" : invokeResult.toString()));
                    DdRuntime.log("贴贴", "发送 " + profile.senderClass + "." + method.getName()
                            + " messageId=" + messageId(message) + " uid=" + senderId(message)
                            + " emotion=" + tier.id + " energy=" + tier.energy);
                    // listener 为 null 时 SDK 仍会异步提交并回写 localEmotion,
                    // 等待回写后查询消息的 emotionIds, 确认是否真的贴上, 避免误报成功
                    if (confirmTimeoutMs <= 0L) {
                        DdRuntime.log("贴贴结果", "发送成功(不确认, 发送即走) messageId="
                                + messageId(message) + " 档位=" + tier.energy + "g");
                        return true;
                    }
                    long deadline = System.currentTimeMillis() + confirmTimeoutMs;
                    while (System.currentTimeMillis() < deadline) {
                        try {
                            Thread.sleep(200L);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                        Object refreshed = refreshMessage(cidOfConversation(message), messageId(message));
                        Object target = refreshed != null ? refreshed : message;
                        if (myEmotionIds(target).contains(tier.id)) {
                            DdRuntime.log("贴贴结果", "发送成功(无listener, localEmotion 已回写) messageId="
                                    + messageId(message) + " 档位=" + tier.energy + "g");
                            return true;
                        }
                    }
                    DdRuntime.log("贴贴结果", "发送失败(无listener, localEmotion 未回写) messageId="
                            + messageId(message) + " 档位=" + tier.energy + "g");
                    return false;
                } catch (Throwable t) {
                    Log.printStackTrace(t);
                    DdRuntime.log("贴贴", "发送方法异常 " + t);
                }
            }
            // 降级: 无 Map 版本
            if (profile.sendSimple != null) {
                Object result = invokeStatic(sender, profile.sendSimple, message, emotion, null);
                DdRuntime.log("贴贴", "降级发送 " + profile.sendSimple + " messageId=" + messageId(message)
                        + " 返回=" + (result != null));
                if (result != null) {
                    return true;
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
        return false;
    }

    private void setField(Object target, String name, Object value) {
        try {
            XposedHelpers.setObjectField(target, name, value);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 读取字段值, 支持父类字段; 找不到字段时再尝试同名方法。
     */
    private Object getFieldValue(Object target, String name) {
        if (target == null) {
            return null;
        }
        Class<?> type = target.getClass();
        while (type != null && type != Object.class) {
            try {
                java.lang.reflect.Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return invokeAny(target, name, "get" + Character.toUpperCase(name.charAt(0)) + name.substring(1));
    }

    private void setExtension(Object emotion, int energy) {
        try {
            java.lang.reflect.Field field = emotion.getClass().getDeclaredField("extension");
            field.setAccessible(true);
            Class<?> type = field.getType();
            Object value;
            if (type == String.class) {
                value = "{\"energy\":\"" + energy + "\"}";
            } else if (java.util.Map.class.isAssignableFrom(type)) {
                java.util.Map<String, Object> map = new java.util.HashMap<>();
                // 【关键】根据数据分析，extension.energy 是字符串, 模块之前是整数, 可能导致 c.m() 检查失败
                map.put("energy", String.valueOf(energy));
                value = map;
            } else if (type == int.class || type == Integer.class) {
                value = energy;
            } else {
                value = null;
            }
            field.set(emotion, value);
        } catch (Throwable ignored) {
        }
    }

    private Object invokeAny(Object target, String... names) {
        if (target == null) {
            return null;
        }
        for (String name : names) {
            Object value = invoke(target, name);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private Object invoke(Object target, String methodName, Object... args) {
        if (target == null) {
            return null;
        }
        Method method = findMethod(target.getClass(), methodName, args);
        if (method == null) {
            return null;
        }
        try {
            method.setAccessible(true);
            return method.invoke(target, args);
        } catch (Throwable t) {
            return null;
        }
    }

    private Object invokeStatic(Class<?> targetClass, String methodName, Object... args) {
        if (targetClass == null) {
            return null;
        }
        Method method = findMethod(targetClass, methodName, args);
        if (method == null) {
            return null;
        }
        try {
            method.setAccessible(true);
            return method.invoke(null, args);
        } catch (Throwable t) {
            return null;
        }
    }

    private Method findMethod(Class<?> targetClass, String methodName, Object... args) {
        if (targetClass == null) {
            return null;
        }
        Class<?> current = targetClass;
        while (current != null && current != Object.class) {
            Method method = findDeclaredMethod(current, methodName, args);
            if (method != null) {
                return method;
            }
            for (Class<?> iface : current.getInterfaces()) {
                method = findDeclaredMethod(iface, methodName, args);
                if (method != null) {
                    return method;
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    /** 打印类的方法/字段, 用于版本差异排查。 */
    private String describeClass(Class<?> type) {
        if (type == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(type.getName());
        Class<?> sup = type.getSuperclass();
        if (sup != null && sup != Object.class) {
            sb.append(" extends ").append(sup.getName());
        }
        sb.append(" | fields: ");
        Class<?> current = type;
        while (current != null && current != Object.class) {
            for (java.lang.reflect.Field field : current.getDeclaredFields()) {
                sb.append(field.getName()).append(':')
                        .append(field.getType().getSimpleName()).append(' ');
            }
            current = current.getSuperclass();
        }
        sb.append("| methods: ");
        current = type;
        while (current != null && current != Object.class) {
            for (Method method : current.getDeclaredMethods()) {
                sb.append(method.getName()).append('(');
                Class<?>[] params = method.getParameterTypes();
                for (int i = 0; i < params.length; i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    sb.append(params[i].getSimpleName());
                }
                sb.append(")->").append(method.getReturnType().getSimpleName()).append(' ');
            }
            current = current.getSuperclass();
        }
        return sb.toString();
    }

    private Method findDeclaredMethod(Class<?> targetClass, String methodName, Object... args) {        for (Method method : targetClass.getDeclaredMethods()) {
            if (!method.getName().equals(methodName)) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length != args.length) {
                continue;
            }
            boolean match = true;
            for (int i = 0; i < params.length; i++) {
                Object arg = args[i];
                if (arg == null) {
                    if (params[i].isPrimitive()) {
                        match = false;
                        break;
                    }
                    continue;
                }
                if (!params[i].isAssignableFrom(arg.getClass()) && !isPrimitiveWrapper(params[i], arg.getClass())) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return method;
            }
        }
        return null;
    }

    private boolean isPrimitiveWrapper(Class<?> primitive, Class<?> wrapper) {
        return (primitive == boolean.class && wrapper == Boolean.class)
                || (primitive == int.class && wrapper == Integer.class)
                || (primitive == long.class && wrapper == Long.class)
                || (primitive == float.class && wrapper == Float.class)
                || (primitive == double.class && wrapper == Double.class);
    }

    private static long toLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value instanceof String) {
            try {
                return Long.parseLong((String) value);
            } catch (Throwable ignored) {
            }
        }
        return 0L;
    }
}
