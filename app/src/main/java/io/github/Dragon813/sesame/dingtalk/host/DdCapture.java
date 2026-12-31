package io.github.Dragon813.sesame.dingtalk.host;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Looper;
import android.view.MotionEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.dingtalk.emotion.DdEmotionTiers;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;

/**
 * 钉钉手动操作抓包。
 *
 * <p>记录 LWP 请求/响应、Wukong IM 服务调用/返回, 以及
 * {@code com.alibaba.wukong.Callback} 回调。默认关闭, 由“贴贴浇水 -> 抓包”
 * 开关控制。只有用户手动操作(触摸、进入账号页、刚开启开关)期间的调用写入 debug,
 * 模块自己发起的切号类操作写入 runtime, 宿主内部自动调用直接丢弃。</p>
 */
public class DdCapture {

    private static final String PREFIX = "debug";

    private static final String TIME_PATTERN = "HH:mm:ss.SSS";

    private static final int MAX_TEXT = 6000;

    private static final int MAX_VALUE = 1500;

    /** 切号探针节流: 同一方法的调用/返回在该间隔内只记一次, 避免宿主轮询把日志刷满。 */
    private static final long PROBE_LOG_INTERVAL_MS = 10_000L;

    private static final Map<String, Long> PROBE_LAST_LOG = new ConcurrentHashMap<>();

    /** 标记本次调用是否写了 before, 未写时 after 也跳过。 */
    private static final ThreadLocal<Boolean> PROBE_LOGGED = new ThreadLocal<>();

    private static final long MAX_FILE_SIZE = 50L * 1024 * 1024;

    /** 最近 LWP 请求的环形缓冲条数, 用于响应日志带出对应请求的 path/body。 */
    private static final int MAX_LWP_REQUESTS = 32;

    /** 响应找不到 requestId 时, 只关联最近这段时间内的请求。 */
    private static final long LWP_MATCH_WINDOW_MS = 5_000L;

    /** Plugin.success 有多个重载会同时回调, 同一响应在该时间内只记一次。 */
    private static final long DUPLICATE_RESPONSE_MS = 300L;

    private static final Object LWP_LOCK = new Object();

    private static final ArrayDeque<LwpRequest> LWP_REQUESTS = new ArrayDeque<>();

    private static String lastResponseKey = "";

    private static long lastResponseAt;

    /** 一次 LWP 请求的关键信息, 响应回调时按 requestId 关联回来。 */
    private static final class LwpRequest {

        final String requestId;

        final String path;

        final String body;

        final long time;

        final boolean moduleThread;

        LwpRequest(String requestId, String path, String body) {
            this.requestId = requestId == null ? "" : requestId;
            this.path = path == null ? "" : path;
            this.body = body == null ? "" : body;
            this.time = System.currentTimeMillis();
            this.moduleThread = isModuleThread();
        }
    }

    private static final BlockingQueue<String> WRITE_QUEUE = new LinkedBlockingQueue<>(8192);

    private static volatile boolean enabled;

    /** 手动操作抓包窗口: 只有用户实际进入账号/切号相关页面后才记录抓包日志。 */
    private static final long MANUAL_CAPTURE_WINDOW_MS = 180_000L;

    private static volatile long manualCaptureUntil;

    /** 模块主动发起切号/同步时的窗口: 期间的账号服务调用改记 runtime 日志。 */
    private static final long MODULE_CAPTURE_WINDOW_MS = 30_000L;

    private static volatile long moduleCaptureUntil;

    /** 触摸后的手动操作判定窗口, 窗口内主线程的调用视为用户手动操作。 */
    private static final long TOUCH_WINDOW_MS = 3_000L;

    private static volatile long lastTouchAt;

    private static boolean installed;

    private static boolean writerStarted;

    private static ClassLoader classLoader;

    private static boolean memberServiceHooked;

    private static boolean accountProbeHooked;

    private static final Set<String> HOOKED_ACCOUNT_CLASSES = ConcurrentHashMap.newKeySet();

    /** 已补挂的发送类, 避免启动探测与任务线程后解析重复 hook。 */
    private static final Set<String> HOOKED_SENDER_CLASSES = ConcurrentHashMap.newKeySet();

    private static final String[] ACCOUNT_ACTIVITY_KEYWORDS = {
            "account", "switch", "multi", "login", "auth", "user", "setting", "logout", "profile"
    };

    private static final String[] ACCOUNT_SERVICE_CLASSES = {
            "com.ali.user.enterprise.base.session.SessionManager",
            "com.alibaba.wukong.auth.AuthService",
            "com.alibaba.android.dingtalk.userbase.AccountInterface",
            "com.alibaba.android.dingtalk.userbase.UserEngineInterface",
            "com.alibaba.android.dingtalk.userbase.MultiAccountInterface",
            "com.alibaba.android.dingtalk.userbase.a"
    };

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        if (value) {
            // 开启抓包后立即进入记录窗口, 用户随后的手动操作才会写入抓包日志
            beginManualCapture();
        }
        if (value && classLoader != null) {
            hookMemberService();
            hookAccountSwitchServices();
        }
        DdRuntime.log("抓包", value ? "抓包已开启, 手动操作钉钉后到这里查看" : "抓包已关闭");
    }

    public static File getLogFile() {
        File selected = null;
        for (File dir : getLogDirs()) {
            File file = new File(dir, fileName());
            if (file.exists() && file.length() > 0
                    && (selected == null || file.lastModified() > selected.lastModified())) {
                selected = file;
            }
        }
        if (selected != null) {
            return selected;
        }
        File preferred = new File(getLogDirs().get(0), fileName());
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

    /** 清空所有共享目录里的抓包日志及 50MB 分页文件。 */
    public static void clear() {
        for (File dir : getLogDirs()) {
            try {
                FileUtil.write2File("", new File(dir, fileName()));
                File[] pages = dir.listFiles((directory, name) -> isPagedFileName(name));
                if (pages != null) {
                    for (File page : pages) {
                        FileUtil.write2File("", page);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static String fileName() {
        return Log.getLogFileName(PREFIX);
    }

    private static List<File> getLogDirs() {
        List<File> dirs = new ArrayList<>();
        dirs.add(DdConfig.getLogDirectory());
        return dirs;
    }

    /** 用户实际进入账号/切号相关页面时开启抓包窗口, 窗口内才写 debug 抓包日志。 */
    public static void beginManualCapture() {
        manualCaptureUntil = System.currentTimeMillis() + MANUAL_CAPTURE_WINDOW_MS;
    }

    /** 模块主动发起切号/同步时开启, 期间的账号服务调用写入 runtime 日志。 */
    public static void beginModuleCapture() {
        moduleCaptureUntil = System.currentTimeMillis() + MODULE_CAPTURE_WINDOW_MS;
    }

    /** 模块线程(线程名以 dd- 开头)上的调用属于模块自己的操作。 */
    private static boolean isModuleThread() {
        Thread thread = Thread.currentThread();
        String name = thread.getName();
        return name != null && name.startsWith("dd-");
    }

    /** 主线程且距最近一次触摸在判定窗口内, 视为用户手动操作。 */
    private static boolean isManualInteraction(long now) {
        return now - lastTouchAt <= TOUCH_WINDOW_MS
                && Looper.getMainLooper().getThread() == Thread.currentThread();
    }

    /** 记录一次 LWP 请求, 供响应日志带出 path/body; 只保留最近若干条。 */
    private static void rememberLwpRequest(String requestId, String path, String body) {
        synchronized (LWP_LOCK) {
            LWP_REQUESTS.addLast(new LwpRequest(requestId, path, body));
            while (LWP_REQUESTS.size() > MAX_LWP_REQUESTS) {
                LWP_REQUESTS.pollFirst();
            }
        }
    }

    /**
     * 从请求/发送参数里解析 textEmotion 补进档位缓存。
     * 支持 [{"textEmotion":{...}}] 与 {"emotions":["{...textEmotion...}"]} 两种形态。
     */
    private static void captureTierPayload(String text) {
        if (text == null || !text.contains("textEmotion")) {
            return;
        }
        try {
            captureTierObject(new JSONArray(text));
        } catch (Throwable ignored) {
        }
        try {
            captureTierObject(new JSONObject(text));
        } catch (Throwable ignored) {
        }
    }

    private static void captureTierObject(JSONArray array) {
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item != null) {
                captureTierObject(item);
            }
        }
    }

    private static void captureTierObject(JSONObject object) {
        JSONObject textEmotion = object.optJSONObject("textEmotion");
        if (textEmotion != null) {
            DdEmotionTiers.mergeTextEmotion(textEmotion);
            return;
        }
        JSONArray emotions = object.optJSONArray("emotions");
        if (emotions == null) {
            return;
        }
        for (int i = 0; i < emotions.length(); i++) {
            String raw = emotions.optString(i, "");
            if (raw.isEmpty()) {
                continue;
            }
            try {
                captureTierObject(new JSONObject(raw));
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 响应回调时取出对应请求: 先按 requestId 精确匹配, 否则退到最近 5 秒内
     * 最后一条非模块线程的请求(模块自己的请求有独立 requestId, 走精确匹配)。
     */
    private static LwpRequest takeLwpRequest(Object requestId) {
        String id = requestId == null ? "" : String.valueOf(requestId);
        long now = System.currentTimeMillis();
        synchronized (LWP_LOCK) {
            if (!id.isEmpty()) {
                for (Iterator<LwpRequest> iterator = LWP_REQUESTS.iterator();
                        iterator.hasNext(); ) {
                    LwpRequest item = iterator.next();
                    if (id.equals(item.requestId)) {
                        iterator.remove();
                        return item;
                    }
                }
            }
            for (Iterator<LwpRequest> iterator = LWP_REQUESTS.descendingIterator();
                    iterator.hasNext(); ) {
                LwpRequest item = iterator.next();
                if (now - item.time > LWP_MATCH_WINDOW_MS) {
                    iterator.remove();
                    continue;
                }
                if (item.moduleThread) {
                    continue;
                }
                iterator.remove();
                return item;
            }
        }
        return null;
    }

    /** 同一响应被多个 success 重载重复回调时只放行一次。 */
    private static boolean isDuplicateResponse(Object requestId, Object data) {
        String text = data == null ? "null" : String.valueOf(data);
        if (text.length() > 256) {
            text = text.substring(0, 256);
        }
        String key = String.valueOf(requestId) + "|" + text;
        long now = System.currentTimeMillis();
        synchronized (LWP_LOCK) {
            if (key.equals(lastResponseKey) && now - lastResponseAt <= DUPLICATE_RESPONSE_MS) {
                lastResponseAt = now;
                return true;
            }
            lastResponseKey = key;
            lastResponseAt = now;
            return false;
        }
    }

    public static void log(String channel, String detail) {
        if (!enabled) {
            return;
        }
        String text = detail == null ? "" : detail;
        if (text.length() > MAX_TEXT) {
            text = text.substring(0, MAX_TEXT) + "...(truncated)";
        }
        long now = System.currentTimeMillis();
        // 模块自己的操作: 切号类调用写入 runtime, 其余(LWP/IM)在各自模块已有运行日志, 不重复记录
        if (isModuleThread()) {
            if (channel != null && channel.startsWith("切号")) {
                DdRuntime.log("抓包", channel + " " + text);
            }
            return;
        }
        // 模块发起的切号/同步窗口内, 钉钉内部线程上的账号服务调用同样记 runtime
        if (now <= moduleCaptureUntil && channel != null && channel.startsWith("切号")
                && Looper.getMainLooper().getThread() != Thread.currentThread()) {
            DdRuntime.log("抓包", channel + " " + text);
            return;
        }
        // 用户手动操作: 进入账号/切号页、刚开启抓包, 或主线程触摸后的短窗口
        if (now <= manualCaptureUntil || isManualInteraction(now)) {
            String time = new SimpleDateFormat(TIME_PATTERN, Locale.getDefault()).format(new Date());
            enqueue(time + " CAPTURE: " + channel + " " + text + "\n");
        }
    }

    private static void enqueue(String line) {
        startWriter();
        if (!WRITE_QUEUE.offer(line)) {
            WRITE_QUEUE.poll();
            WRITE_QUEUE.offer(line);
        }
    }

    private static synchronized void startWriter() {
        if (writerStarted) {
            return;
        }
        writerStarted = true;
        Thread thread = new Thread(() -> {
            while (true) {
                String line;
                try {
                    line = WRITE_QUEUE.take();
                } catch (InterruptedException e) {
                    return;
                }
                writeLine(line);
            }
        }, "dd-capture-log");
        thread.setDaemon(true);
        thread.start();
    }

    private static void writeLine(String line) {
        for (File dir : getLogDirs()) {
            try {
                if (!dir.exists()) {
                    dir.mkdirs();
                }
                if (!dir.isDirectory()) {
                    continue;
                }
                File file = new File(dir, fileName());
                if (file.isFile() && file.length() >= MAX_FILE_SIZE) {
                    rotateFile(dir, file);
                }
                if (FileUtil.append2File(line, file)) {
                    break;
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** 与支付宝 runtime 一致: 主文件到 50MB 后改名为 .1.log/.2.log, 主文件继续写。 */
    private static void rotateFile(File dir, File file) {
        int index = 1;
        File backup;
        do {
            backup = new File(dir, pagedFileName(index));
            index++;
        } while (backup.exists());
        if (file.renameTo(backup)) {
            DdRuntime.log("抓包", "日志已到 50MB, 分页为 " + backup.getName());
        }
    }

    private static String pagedFileName(int index) {
        String name = fileName();
        int dot = name.lastIndexOf('.');
        return dot <= 0 ? name + "." + index
                : name.substring(0, dot) + "." + index + name.substring(dot);
    }

    private static boolean isPagedFileName(String name) {
        String main = fileName();
        String prefix = main.substring(0, main.lastIndexOf('.')) + ".";
        if (!name.startsWith(prefix) || !name.endsWith(".log")) {
            return false;
        }
        String number = name.substring(prefix.length(), name.length() - 4);
        if (number.isEmpty()) {
            return false;
        }
        for (int i = 0; i < number.length(); i++) {
            if (!Character.isDigit(number.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** 安装抓包 hook, 只安装一次; 开关关闭时 hook 内直接返回。 */
    public static synchronized void install(ClassLoader loader) {
        if (installed || loader == null) {
            return;
        }
        installed = true;
        classLoader = loader;
        hookLwp();
        hookIm("com.alibaba.wukong.im.conversation.a");
        hookIm("com.alibaba.wukong.im.conversation.ConversationService");
        hookIm("com.alibaba.wukong.im.message.MessageCache");
        hookIm("com.alibaba.wukong.im.message.MessageService");
        hookChatPipeline();
        hookIm("com.alibaba.android.dingtalk.userbase.NameInterface");
        hookMemberService();
        hookAccountSwitchProbe();
        DdRuntime.log("抓包", "capture hook 已安装(默认关闭)");
    }

    /**
     * 切号抓包探测: 记录页面跳转、账号/登录相关 Activity 字段及核心认证/账号服务调用栈,
     * 仅在开启“抓包”开关时输出日志, 用于定位钉钉多账号列表与切号底层方法。
     */
    private static synchronized void hookAccountSwitchProbe() {
        if (accountProbeHooked) {
            return;
        }
        accountProbeHooked = true;
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!enabled || !(param.thisObject instanceof Activity)) {
                        return;
                    }
                    try {
                        Activity activity = (Activity) param.thisObject;
                        String name = activity.getClass().getName();
                        if (isAccountRelatedClassName(name)) {
                            beginManualCapture();
                        }
                        log("切号页面", "onResume " + name + describeIntent(activity.getIntent()));
                        if (isAccountRelatedClassName(name)) {
                            inspectAccountActivity(activity);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            XposedHelpers.findAndHookMethod(Activity.class, "dispatchTouchEvent",
                    MotionEvent.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!enabled) {
                                return;
                            }
                            // 触摸后短窗口内的主线程调用判定为用户手动操作
                            lastTouchAt = System.currentTimeMillis();
                        }
                    });
            XposedHelpers.findAndHookMethod(Activity.class, "startActivityForResult",
                    Intent.class, int.class, Bundle.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!enabled) {
                                return;
                            }
                            try {
                                String from = param.thisObject == null
                                        ? "null" : param.thisObject.getClass().getName();
                                Intent intent = param.args != null && param.args.length > 0
                                        && param.args[0] instanceof Intent
                                        ? (Intent) param.args[0] : null;
                                log("切号跳转", from + " -> " + describeIntent(intent));
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            DdRuntime.log("抓包", "切号页面监听已安装");
        } catch (Throwable t) {
            DdRuntime.log("抓包", "切号页面监听安装失败: " + t);
        }
        hookAccountSwitchServices();
    }

    private static void hookAccountSwitchServices() {
        if (classLoader == null) {
            return;
        }
        for (String className : ACCOUNT_SERVICE_CLASSES) {
            try {
                Class<?> type = XposedHelpers.findClassIfExists(className, classLoader);
                if (type == null) {
                    continue;
                }
                hookAccountClass(type, "切号服务", true);
                Object instance = tryObtainSingleton(type);
                if (instance != null && instance.getClass() != type) {
                    DdRuntime.log("抓包", "切号服务实现 " + className + " -> " + instance.getClass().getName());
                    hookAccountClass(instance.getClass(), "切号服务实现", true);
                }
            } catch (Throwable t) {
                DdRuntime.log("抓包", "切号服务 hook 失败 " + className + ": " + t);
            }
        }
    }

    private static void inspectAccountActivity(Activity activity) {
        Class<?> actClass = activity.getClass();
        hookAccountClass(actClass, "切号页面方法", false);
        StringBuilder fieldsInfo = new StringBuilder();
        for (Class<?> cur = actClass; cur != null && !isFrameworkClass(cur.getName());
                cur = cur.getSuperclass()) {
            for (Field field : cur.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(activity);
                    Class<?> fieldType = value != null ? value.getClass() : field.getType();
                    String typeName = fieldType.getName();
                    if (fieldType.isPrimitive() || fieldType.isArray() || isFrameworkClass(typeName)) {
                        continue;
                    }
                    if (fieldsInfo.length() > 0) {
                        fieldsInfo.append(", ");
                    }
                    fieldsInfo.append(field.getName()).append(':').append(typeName);
                    if (isLikelyAccountHelper(typeName)) {
                        hookAccountClass(fieldType, "切号助手", false);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        if (fieldsInfo.length() > 0) {
            log("切号页面字段", actClass.getName() + " => " + truncate(fieldsInfo.toString()));
        }
    }

    private static void hookAccountClass(Class<?> type, String channel, boolean withStack) {
        if (type == null || type.isPrimitive() || type.isInterface() || type.isArray()) {
            return;
        }
        String className = type.getName();
        if (isFrameworkClass(className) || !HOOKED_ACCOUNT_CLASSES.add(className)) {
            return;
        }
        int count = 0;
        for (Method method : type.getDeclaredMethods()) {
            if (method.isSynthetic() || Modifier.isAbstract(method.getModifiers())
                    || Modifier.isNative(method.getModifiers())) {
                continue;
            }
            String name = method.getName();
            if (isSkippedAccountMethod(name)) {
                continue;
            }
            if (hookMethod(method, new AccountProbeHook(channel, className, name, withStack))) {
                count++;
            }
        }
        if (count > 0) {
            DdRuntime.log("抓包", channel + " hook " + className + " 方法数=" + count);
        }
    }

    private static Object tryObtainSingleton(Class<?> type) {
        for (Method method : type.getDeclaredMethods()) {
            if (!Modifier.isStatic(method.getModifiers()) || method.getParameterTypes().length != 0) {
                continue;
            }
            if (!type.isAssignableFrom(method.getReturnType())) {
                continue;
            }
            String name = method.getName();
            if ("getInstance".equals(name) || "a".equals(name) || "f".equals(name)
                    || "k".equals(name) || "l".equals(name)) {
                try {
                    method.setAccessible(true);
                    Object instance = method.invoke(null);
                    if (instance != null) {
                        return instance;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static boolean isAccountRelatedClassName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        for (String keyword : ACCOUNT_ACTIVITY_KEYWORDS) {
            if (lower.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLikelyAccountHelper(String name) {
        if (name == null || isFrameworkClass(name)) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.contains("view") || lower.contains("widget") || lower.contains("dialog")
                || lower.contains("drawable") || lower.contains("layout") || lower.contains("toast")) {
            return false;
        }
        return lower.contains("account") || lower.contains("switch") || lower.contains("multi")
                || lower.contains("login") || lower.contains("auth") || lower.contains("session")
                || lower.contains("user") || lower.contains("presenter") || lower.contains("manager")
                || lower.contains("service") || lower.contains("helper") || lower.contains("controller");
    }

    private static boolean isFrameworkClass(String name) {
        return name == null
                || name.startsWith("android.")
                || name.startsWith("androidx.")
                || name.startsWith("java.")
                || name.startsWith("javax.")
                || name.startsWith("kotlin.")
                || name.startsWith("kotlinx.")
                || name.startsWith("dalvik.")
                || name.startsWith("com.google.")
                || name.startsWith("io.github.Dragon813.");
    }

    private static boolean isSkippedAccountMethod(String name) {
        return "toString".equals(name)
                || "hashCode".equals(name)
                || "equals".equals(name)
                || "onCreate".equals(name)
                || "onResume".equals(name)
                || "onPause".equals(name)
                || "onStart".equals(name)
                || "onStop".equals(name)
                || "onDestroy".equals(name)
                || "onSaveInstanceState".equals(name)
                || "dispatchTouchEvent".equals(name)
                || "onWindowFocusChanged".equals(name)
                || "getResources".equals(name)
                || "getAssets".equals(name);
    }

    private static String describeIntent(Intent intent) {
        if (intent == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        if (intent.getComponent() != null) {
            sb.append(" comp=").append(intent.getComponent().flattenToShortString());
        }
        if (intent.getAction() != null) {
            sb.append(" action=").append(intent.getAction());
        }
        if (intent.getDataString() != null) {
            sb.append(" data=").append(intent.getDataString());
        }
        try {
            Bundle extras = intent.getExtras();
            if (extras != null && !extras.isEmpty()) {
                sb.append(" extras={");
                int count = 0;
                for (String key : extras.keySet()) {
                    if (count > 0) {
                        sb.append(", ");
                    }
                    sb.append(key).append('=').append(describe(extras.get(key), 1));
                    count++;
                    if (count >= 12) {
                        sb.append(", ...");
                        break;
                    }
                }
                sb.append('}');
            }
        } catch (Throwable ignored) {
        }
        return truncate(sb.toString());
    }

    private static String callerStackSummary() {
        StackTraceElement[] trace = Thread.currentThread().getStackTrace();
        StringBuilder sb = new StringBuilder();
        int added = 0;
        for (StackTraceElement frame : trace) {
            String cls = frame.getClassName();
            if (cls.startsWith("java.") || cls.startsWith("dalvik.")
                    || cls.startsWith("android.") || cls.startsWith("androidx.")
                    || cls.startsWith("de.robv.") || cls.startsWith("LSPHooker_")
                    || cls.startsWith("io.github.Dragon813.")) {
                continue;
            }
            if (added > 0) {
                sb.append(" <- ");
            }
            sb.append(cls).append('.').append(frame.getMethodName())
                    .append(':').append(frame.getLineNumber());
            added++;
            if (added >= 5) {
                break;
            }
        }
        return sb.toString();
    }

    private static class AccountProbeHook extends XC_MethodHook {

        private final String channel;
        private final String owner;
        private final String name;
        private final boolean withStack;

        AccountProbeHook(String channel, String owner, String name, boolean withStack) {
            this.channel = channel;
            this.owner = owner;
            this.name = name;
            this.withStack = withStack;
        }

        private String origin() {
            return owner + "." + name;
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!enabled) {
                return;
            }
            try {
                String key = channel + "|" + origin();
                long now = System.currentTimeMillis();
                Long last = PROBE_LAST_LOG.get(key);
                boolean skip = last != null && now - last < PROBE_LOG_INTERVAL_MS;
                PROBE_LOGGED.set(!skip);
                if (skip) {
                    wrapCallbacks(param, origin());
                    return;
                }
                PROBE_LAST_LOG.put(key, now);
                wrapCallbacks(param, origin());
                String extra = withStack ? "\n  stack=" + callerStackSummary() : "";
                log(channel, origin() + describeArgs(param.args) + extra);
            } catch (Throwable ignored) {
            }
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!enabled) {
                return;
            }
            Boolean logged = PROBE_LOGGED.get();
            PROBE_LOGGED.remove();
            if (logged == null || !logged) {
                return;
            }
            try {
                if (param.hasThrowable()) {
                    log(channel + "异常", origin() + " " + param.getThrowable());
                    return;
                }
                Method method = (Method) param.method;
                if (method.getReturnType() != Void.TYPE) {
                    log(channel + "返回", origin() + " -> " + describe(param.getResult(), 0));
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** 补挂贴贴发送类(类名随版本变化), 由宿主初始化或后解析成功时传入。 */
    public static void hookSender(String className) {
        if (className == null || className.isEmpty()) {
            return;
        }
        if (!HOOKED_SENDER_CLASSES.add(className)) {
            return;
        }
        hookIm(className);
    }

    /**
     * 新版钉钉的文本发送走 ChatMessageSender 及其字段类型, 这里把相关实现类一起挂上,
     * 便于手动发一条消息时抓到真实发送链路。
     */
    private static void hookChatPipeline() {
        Class<?> sender = XposedHelpers.findClassIfExists(
                "com.alibaba.android.dingtalkim.imtools.ChatMessageSender", classLoader);
        if (sender == null) {
            return;
        }
        for (Field field : sender.getDeclaredFields()) {
            Class<?> type = field.getType();
            if (type.isPrimitive() || type == String.class
                    || type.getName().startsWith("android.")
                    || type.getName().startsWith("java.")) {
                continue;
            }
            DdRuntime.log("抓包", "发送链路字段 " + field.getName() + " -> " + type.getName());
            hookIm(type.getName());
        }
        for (Constructor<?> constructor : sender.getDeclaredConstructors()) {
            try {
                XposedBridge.hookMethod(constructor, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!enabled) {
                            return;
                        }
                        log("发送链路", "ChatMessageSender 构造" + describeArgs(param.args));
                    }
                });
            } catch (Throwable ignored) {
            }
        }
    }

    private static void hookLwp() {
        Class<?> requestClass = XposedHelpers.findClassIfExists(
                "com.alibaba.lightapp.runtime.plugin.internal.Request", classLoader);
        if (requestClass != null) {
            for (Method method : requestClass.getDeclaredMethods()) {
                if (!"requestLwp".equals(method.getName())) {
                    continue;
                }
                hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!enabled) {
                            return;
                        }
                        Object[] args = param.args;
                        String url = args.length > 0 ? String.valueOf(args[0]) : "";
                        String path = args.length > 1 ? String.valueOf(args[1]) : "";
                        String requestId = args.length > 2 ? String.valueOf(args[2]) : "";
                        String appId = args.length > 5 ? String.valueOf(args[5]) : "";
                        String body = args.length > 6 ? String.valueOf(args[6]) : "";
                        rememberLwpRequest(requestId, path, body);
                        // 贴手明细请求里带的是该档位的完整素材, 顺手补进档位缓存
                        if (path.contains("getReplyEmotionsByEmotion")) {
                            captureTierPayload(body);
                        }
                        log("LWP 请求", "path=" + path + "\nbody=" + body
                                + "\nrequestId=" + requestId + " appId=" + appId + " url=" + url);
                    }
                });
            }
        }
        Class<?> pluginClass = XposedHelpers.findClassIfExists(
                "com.alibaba.lightapp.runtime.Plugin", classLoader);
        if (pluginClass == null) {
            return;
        }
        for (Method method : pluginClass.getDeclaredMethods()) {
            String name = method.getName();
            if ("success".equals(name)) {
                hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!enabled) {
                            return;
                        }
                        Object[] args = param.args;
                        Object requestId = args.length > 1 ? args[1] : null;
                        Object data = args.length > 0 ? args[0] : null;
                        // 同一次响应会被多个 success 重载各回调一次, 只记一遍
                        if (isDuplicateResponse(requestId, data)) {
                            return;
                        }
                        LwpRequest origin = takeLwpRequest(requestId);
                        log("LWP 响应", "requestId=" + requestId
                                + (origin == null ? "" : "\n  请求 path=" + origin.path
                                + "\n  请求 body=" + truncate(origin.body))
                                + "\n数据=" + (data == null ? "null" : describe(data, 0)));
                    }
                });
            } else if ("error".equals(name) || "fail".equals(name)) {
                hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (enabled) {
                            log("LWP 错误", describeArgs(param.args));
                        }
                    }
                });
            }
        }
    }

    /** 群成员页使用独立 MemberService, 接口方法都是抽象的, 必须 Hook 真实实现实例。 */
    private static synchronized void hookMemberService() {
        if (memberServiceHooked || classLoader == null) {
            return;
        }
        String apiName = "com.alibaba.android.dingtalkim.chat.member.MemberService";
        try {
            Class<?> api = XposedHelpers.findClassIfExists(apiName, classLoader);
            if (api == null) {
                DdRuntime.log("抓包", "未找到 " + apiName);
                return;
            }
            Object companion = XposedHelpers.getStaticObjectField(api, "a");
            Object service = XposedHelpers.callMethod(companion, "a");
            if (service == null) {
                DdRuntime.log("抓包", "MemberService 实例为空, 开启抓包时会重试");
                return;
            }
            int count = 0;
            List<String> seen = new ArrayList<>();
            for (Class<?> type = service.getClass(); type != null && type != Object.class;
                    type = type.getSuperclass()) {
                for (Method method : type.getDeclaredMethods()) {
                    if (method.isSynthetic() || Modifier.isAbstract(method.getModifiers())
                            || Modifier.isNative(method.getModifiers())) {
                        continue;
                    }
                    String signature = method.getName() + java.util.Arrays.toString(method.getParameterTypes());
                    if (seen.contains(signature)) {
                        continue;
                    }
                    seen.add(signature);
                    if (hookMethod(method, new ImHook("MemberService", method.getName()))) {
                        count++;
                    }
                }
            }
            memberServiceHooked = count > 0;
            DdRuntime.log("抓包", "MemberService 实现=" + service.getClass().getName()
                    + " 方法数=" + count);
        } catch (Throwable t) {
            DdRuntime.log("抓包", "MemberService hook 失败: " + t);
            DdRuntime.logThrowable("抓包", t);
        }
    }

    private static void hookIm(String className) {
        Class<?> type = XposedHelpers.findClassIfExists(className, classLoader);
        if (type == null) {
            DdRuntime.log("抓包", "未找到 IM 类 " + className);
            return;
        }
        int count = 0;
        for (Method method : type.getDeclaredMethods()) {
            if (method.isSynthetic() || Modifier.isAbstract(method.getModifiers())
                    || Modifier.isNative(method.getModifiers())) {
                continue;
            }
            String name = method.getName();
            if ("toString".equals(name) || "hashCode".equals(name) || "equals".equals(name)) {
                continue;
            }
            if (hookMethod(method, new ImHook(type.getSimpleName(), name))) {
                count++;
            }
        }
        DdRuntime.log("抓包", "IM hook " + className + " 方法数=" + count);
    }

    private static boolean hookMethod(Method method, XC_MethodHook callback) {
        try {
            XposedBridge.hookMethod(method, callback);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static class ImHook extends XC_MethodHook {

        private final String owner;

        private final String name;

        ImHook(String owner, String name) {
            this.owner = owner;
            this.name = name;
        }

        private String origin() {
            return owner + "." + name;
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!enabled) {
                return;
            }
            try {
                wrapCallbacks(param, origin());
                log("IM 调用", origin() + describeArgs(param.args));
                // 发送/操作贴贴的参数里带完整 textEmotion, 补进档位缓存
                if (origin().startsWith("r99")) {
                    for (Object arg : param.args) {
                        if (arg instanceof String) {
                            captureTierPayload((String) arg);
                        }
                    }
                }
            } catch (Throwable t) {
                log("IM 抓包异常", origin() + " " + t);
            }
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!enabled) {
                return;
            }
            try {
                if (param.hasThrowable()) {
                    log("IM 异常", origin() + " " + param.getThrowable());
                    return;
                }
                Method method = (Method) param.method;
                if (method.getReturnType() != Void.TYPE) {
                    log("IM 返回", origin() + " -> " + describe(param.getResult(), 0));
                }
            } catch (Throwable t) {
                log("IM 抓包异常", origin() + " " + t);
            }
        }
    }

    /** 把 Callback 参数换成转发代理, 先记录回调内容再交给原对象。 */
    private static void wrapCallbacks(XC_MethodHook.MethodHookParam param, String origin) {
        Method method = (Method) param.method;
        Class<?>[] types = method.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            Object arg = param.args[i];
            if (arg == null || !types[i].isInterface() || !isCallbackType(types[i])) {
                continue;
            }
            if (Proxy.isProxyClass(arg.getClass())
                    && Proxy.getInvocationHandler(arg) instanceof CallbackHandler) {
                continue;
            }
            try {
                param.args[i] = Proxy.newProxyInstance(classLoader, new Class<?>[]{types[i]},
                        new CallbackHandler(arg, origin));
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean isCallbackType(Class<?> type) {
        String name = type.getName();
        return "com.alibaba.wukong.Callback".equals(name)
                || name.toLowerCase(Locale.ROOT).contains("callback");
    }

    private static class CallbackHandler implements InvocationHandler {

        private final Object original;

        private final String origin;

        CallbackHandler(Object original, String origin) {
            this.original = original;
            this.origin = origin;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if ("toString".equals(name) && (args == null || args.length == 0)) {
                return "DdCaptureProxy(" + original + ")";
            }
            if (enabled) {
                try {
                    log("IM 回调", origin + " -> " + name + describeArgs(args));
                } catch (Throwable ignored) {
                }
            }
            try {
                method.setAccessible(true);
                return method.invoke(original, args);
            } catch (InvocationTargetException e) {
                throw e.getCause() == null ? e : e.getCause();
            }
        }
    }

    private static String describeArgs(Object[] args) {
        if (args == null || args.length == 0) {
            return "()";
        }
        StringBuilder builder = new StringBuilder("(");
        for (int i = 0; i < args.length; i++) {
            if (i > 0) {
                builder.append(", ");
            }
            builder.append(describe(args[i], 0));
        }
        return truncate(builder.append(')').toString());
    }

    /** 对象摘要: 基础类型直接输出, 集合看大小和首项, 宿主模型展开一层字段。 */
    private static String describe(Object value, int depth) {
        if (value == null) {
            return "null";
        }
        try {
            if (value instanceof CharSequence || value instanceof Number
                    || value instanceof Boolean || value instanceof Character
                    || value instanceof Enum) {
                return truncate(String.valueOf(value));
            }
            if (value instanceof Map) {
                Map<?, ?> map = (Map<?, ?>) value;
                return truncate("Map(" + map.size() + ")" + map);
            }
            if (value instanceof Collection) {
                Collection<?> collection = (Collection<?>) value;
                StringBuilder builder = new StringBuilder("Collection(")
                        .append(collection.size()).append(')');
                if (!collection.isEmpty()) {
                    Object first = collection.iterator().next();
                    if (isEmotion(first)) {
                        // 贴贴菜单的档位列表: 全部展开, 带 emotionId 和 extension 能量
                        for (Object item : collection) {
                            builder.append("\n  ").append(emotionText(item));
                        }
                        String text = builder.toString();
                        return text.length() > MAX_TEXT
                                ? text.substring(0, MAX_TEXT) + "...(truncated)" : text;
                    }
                    if (depth < 1) {
                        builder.append(" first=").append(describe(first, depth + 1));
                    }
                }
                return truncate(builder.toString());
            }
            if (value.getClass().isArray()) {
                int length = Array.getLength(value);
                StringBuilder builder = new StringBuilder("Array(").append(length).append(')');
                if (length > 0 && depth < 1) {
                    builder.append(" first=").append(describe(Array.get(value, 0), depth + 1));
                }
                return truncate(builder.toString());
            }
            String className = value.getClass().getName();
            if (className.startsWith("org.json") || className.startsWith("java.")
                    || className.startsWith("android.") || depth >= 1) {
                return truncate(String.valueOf(value));
            }
            StringBuilder builder = new StringBuilder(value.getClass().getSimpleName()).append('{');
            int count = 0;
            // f0d 是群成员模型, userIcon 在靠后的字段里, 需要完整展开
            int maxFields = "f0d".equals(className) ? 32 : 8;
            for (Class<?> type = value.getClass(); type != null && type != Object.class && count < maxFields;
                    type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                        continue;
                    }
                    try {
                        field.setAccessible(true);
                        builder.append(field.getName()).append('=')
                                .append(describe(field.get(value), depth + 1)).append(", ");
                        count++;
                    } catch (Throwable ignored) {
                    }
                    if (count >= maxFields) {
                        break;
                    }
                }
            }
            return truncate(builder.append('}').toString());
        } catch (Throwable t) {
            return value.getClass().getSimpleName();
        }
    }

    private static boolean isEmotion(Object value) {
        if (value == null) {
            return false;
        }
        String name = value.getClass().getSimpleName().toLowerCase();
        return name.contains("emotion") && field(value, "emotionId") != null;
    }

    private static String emotionText(Object emotion) {
        return field(emotion, "emotionId") + "/" + field(emotion, "emotionName")
                + " extension=" + field(emotion, "extension");
    }

    private static Object field(Object target, String name) {
        Class<?> type = target.getClass();
        while (type != null && type != Object.class) {
            try {
                Field item = type.getDeclaredField(name);
                item.setAccessible(true);
                return item.get(target);
            } catch (NoSuchFieldException e) {
                type = type.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private static String truncate(String text) {
        if (text == null) {
            return "null";
        }
        return text.length() > MAX_VALUE ? text.substring(0, MAX_VALUE) + "..." : text;
    }
}
