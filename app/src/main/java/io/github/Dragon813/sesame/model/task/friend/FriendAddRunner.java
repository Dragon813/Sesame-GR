package io.github.Dragon813.sesame.model.task.friend;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.model.task.antFarm.AntFarmRpcCall;
import io.github.Dragon813.sesame.model.task.antForest.AntForestRpcCall;
import io.github.Dragon813.sesame.model.task.antOcean.AntOceanRpcCall;
import io.github.Dragon813.sesame.model.task.antStall.AntStallRpcCall;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.RandomUtil;
import io.github.Dragon813.sesame.util.StringUtil;
import io.github.Dragon813.sesame.util.TimeUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

/**
 * 自动加好友执行器：按来源抓取候选 ID，过滤后逐个发送好友申请，并把当日状态落盘。
 *
 * <p>候选池按「已加 / 已跳过 / 近 7 天试过 / 已是好友」四重去重；发送前可按
 * 无头像、未实名、森林保护罩、性别、森林总能量过滤。所有阈值都由好友设置页控制。
 */
public final class FriendAddRunner {

    private static final String TAG = "FriendAddRunner";

    /**
     * 加好友请求里的来源标识。
     *
     * <p>真机抓包结论：从蚂蚁森林好友页点「加好友」，支付宝发出去的是
     * {@code source=by_antforest_stranger_to_profilepage}，返回 342「好友请求已发送」；
     * 换成 {@code by_shouyesousuo}（首页搜索）就回 201「人气太旺啦」。
     * 所以这里固定用森林好友页这个真实业务来源。
     */
    private static final String SOURCE_ANTFOREST_STRANGER = "by_antforest_stranger_to_profilepage";

    private static final int RESULT_REQUEST_SENT = 342;
    private static final int RESULT_ALREADY_FRIEND = 306;
    private static final int RESULT_SUCCESS = 100;

    private static final String STATE_UID = "uid";
    private static final String STATE_DATE = "date";
    private static final String STATE_ATTEMPTED = "attempted";
    private static final String STATE_SUCCESS = "success";
    private static final String STATE_FAILED = "failed";
    private static final String STATE_ADDED = "added";
    private static final String STATE_SKIPPED = "skipped";
    private static final String STATE_TRIED = "tried";
    private static final String STATE_LAST_ERROR = "lastError";
    /** 下一次允许加人的时间戳（毫秒），用于"加一个 → 等间隔 → 再加下一个"。 */
    private static final String STATE_NEXT_AT = "nextAt";

    /** 同一个人失败后多少天内不再尝试。 */
    private static final int TRIED_KEEP_DAYS = 7;

    // ================= 通讯录（手机号补充）相关文件 =================
    /** 用户导入的通讯录：一行一个手机号，纯号码，没有别的内容。 */
    public static final String CONTACTS_IMPORT_FILE = "friendContacts.txt";
    /** 「开始生成通讯录」生成的前缀号码（8 位前缀 + 000~999）。 */
    public static final String CONTACTS_GEN_FILE = "friendContactsGen.txt";
    /** 搜索命中的备用池：只搜索不加好友时先存这里，主池不够时再拿来补。 */
    public static final String PHONE_POOL_FILE = "friendPhonePool.json";
    /** 每轮最多拿多少个号码去搜（避免一次几千个号码把一轮拖到一个小时）。 */
    private static final int CONTACT_SEARCH_MAX_PER_RUN = 300;
    /** 两次搜索之间的间隔，太快容易被识别成扫号。 */
    private static final long CONTACT_SEARCH_GAP_MS = 260L;
    /** 主池为空时从备用池补多少人。 */
    private static final int POOL_REFILL_PER_RUN = 30;

    private static volatile boolean reqCaptureInstalled = false;
    private static volatile boolean rpcInvokerHooked = false;

    private static final String RPC_INVOKER_CLASS = "com.alipay.mobile.common.rpc.RpcInvoker";
    private static volatile String lastCapturedMethod = "";
    private static volatile long lastCaptureAt = 0L;

    /** 只捕获与"加好友 / 好友推荐"直接相关的 RPC 方法名，其余一律放过。 */
    private static boolean isFriendAddMethod(String name) {
        if (name == null) {
            return false;
        }
        return "addFriendRequest".equals(name)
                || "addFriend".equals(name)
                || "applyFriend".equals(name)
                || "handleRelation".equals(name)
                || "getRecommendList".equals(name);
    }

    /** 资料类 RPC：只在用户/支付宝自己打开资料页时命中，用来观察服务端真实返回的实名字段。 */
    private static boolean isProfileMethod(String name) {
        if (name == null) {
            return false;
        }
        String n = name.toLowerCase(java.util.Locale.ROOT);
        return n.contains("profile") || n.contains("userinfo") || n.contains("userdetail");
    }

    private static final String[] REQ_FIELDS = {
            "targetUserId", "alipayAccount", "source", "message", "bizType",
            "remarkName", "showRealName", "creator", "notShareMoments", "unusual",
            "reqFrom", "sourceBizType", "extInfo"
    };

    private FriendAddRunner() {
    }

    /** 设置页传下来的全部参数。 */
    public static final class Options {
        public boolean sourceRecommend = true;
        public boolean sourceGroup;
        public boolean sourceFish;
        public boolean sourcePvp;
        public boolean sourcePk;
        /** 蚂蚁庄园排行榜 */
        public boolean sourceFarm;
        /** 蚂蚁海洋排行榜 */
        public boolean sourceOceanRank;
        /** 摆摊（小店）排行榜 */
        public boolean sourceStall;
        /** 甜品大战排行榜 */
        public boolean sourceDessert;
        /** 手机号 / 支付宝账号搜索加人：读数据目录下的 friendAddPhones.txt */
        public boolean sourcePhoneSearch;
        /** 通讯录好友：读 friendContacts.txt（导入）与 friendContactsGen.txt（生成的前缀号码） */
        public boolean sourceContacts;
        /** 只搜索不加好友：命中的账号只写进备用池，不发送申请 */
        public boolean contactsSearchOnly;
        /** 只加常用：一个手机号命中多个账号时，只取 active=常用 的那个 */
        public boolean contactsCommonOnly;
        /** 手机号码前缀开关：打开后通讯录来源包含「生成的前缀号码」那一份 */
        public boolean contactPrefixEnabled;
        /** 8 位手机号前缀（生成号码用，例如 13980853） */
        public String contactPrefix;
        public Set<String> groupIds = new LinkedHashSet<>();
        public int intervalMaxMin = 10;
        public int dailyLimit = 40;
        public int failPauseMin = 2;
        public int maxFailPerDay = 5;
        public boolean filterNoAvatar = true;
        public boolean filterNotRealName = false;
        public boolean filterProtected = false;
        public boolean filterNoGender = false;
        /** 0=不限 1=只加男 2=只加女 */
        public int targetGender = 0;
        public int minForestEnergy = 0;
        public String selfId;
        /** 打招呼文案：多条用 | 分隔，发送时随机取一条，前面自动加「我是昵称，」 */
        public String greetingTemplates;
    }

    /**
     * 只对「加好友」这一个方法做参数捕获。
     *
     * <p>做法：钩 RpcInvoker.invoke，但先看被调用的 Method 名是不是 addFriendRequest，
     * 不是就直接返回——绝不能对所有 RPC 做参数转字符串，否则高频 RPC 会把支付宝主线程拖死。
     */
    private static void installRpcInvokerHook() {
        if (rpcInvokerHooked) {
            return;
        }
        try {
            ClassLoader classLoader = ApplicationHook.getClassLoader();
            if (classLoader == null) {
                return;
            }
            Class<?> c = XposedHelpers.findClassIfExists(RPC_INVOKER_CLASS, classLoader);
            if (c == null) {
                // 类还没被加载，保留未完成标记，等下次重试
                return;
            }
            rpcInvokerHooked = true;
            int hooked = 0;
            for (final java.lang.reflect.Method m : c.getDeclaredMethods()) {
                if (!"invoke".equals(m.getName())) {
                    continue;
                }
                try {
                    m.setAccessible(true);
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            try {
                                java.lang.reflect.Method called = findMethodArg(p.args);
                                if (called == null) {
                                    return;
                                }
                                // 资料类请求：把「支付宝自己（H5 容器）发出的真实请求」连同线程栈一起记下来，
                                // 用来比对模块直连时到底缺了哪个上下文。
                                if (isProfileMethod(called.getName())) {
                                    StringBuilder sb = new StringBuilder();
                                    sb.append("thread=").append(Thread.currentThread().getName());
                                    StackTraceElement[] st = Thread.currentThread().getStackTrace();
                                    for (int i = 0; i < st.length && i < 8; i++) {
                                        sb.append("\n  @").append(st[i].getClassName()).append('.')
                                                .append(st[i].getMethodName());
                                    }
                                    Object[] a = p.args;
                                    if (a != null) {
                                        for (int i = 0; i < a.length; i++) {
                                            sb.append("\n[").append(i).append("] ")
                                                    .append(a[i] == null ? "null" : a[i].getClass().getName())
                                                    .append(" = ").append(dumpDeep(a[i], 1));
                                        }
                                    }
                                    Log.i("[PROFILE-REQ] method=" + called.getName() + "\n" + sb);
                                    writeSample("profileReq.txt", called.getName(), sb.toString());
                                    return;
                                }
                                if (!isFriendAddMethod(called.getName())) {
                                    return;
                                }
                                // 同名方法 3 秒内只记一次，避免重复申请把日志刷爆
                                long now = System.currentTimeMillis();
                                if (called.getName().equals(lastCapturedMethod) && now - lastCaptureAt < 3000L) {
                                    return;
                                }
                                lastCapturedMethod = called.getName();
                                lastCaptureAt = now;
                                Log.i("加好友请求参数捕获(含手动) method=" + called.getName()
                                        + "\n" + dumpReq(findReqArg(p.args)));
                            }
                            catch (Throwable ignored) {
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            try {
                                java.lang.reflect.Method called = findMethodArg(p.args);
                                if (called == null) {
                                    return;
                                }
                                if (isProfileMethod(called.getName())) {
                                    Object ret = p.getResult();
                                    String dump = dumpDeep(ret, 0);
                                    if (dump != null && dump.length() > 6000) {
                                        dump = dump.substring(0, 6000) + "...(truncated)";
                                    }
                                    Log.i("[PROFILE-RESP] method=" + called.getName() + "\n" + dump);
                                    writeProfileSample(called.getName(), dump);
                                    return;
                                }
                                if (!isFriendAddMethod(called.getName())) {
                                    return;
                                }
                                Object ret = p.getResult();
                                Log.i("加好友响应捕获 method=" + called.getName()
                                        + " ret=" + safeRaw(ret));
                            }
                            catch (Throwable ignored) {
                            }
                        }
                    });
                    hooked++;
                }
                catch (Throwable ignored) {
                }
            }
            Log.i("加好友参数捕获已挂载 " + RPC_INVOKER_CLASS + " 方法数=" + hooked);
        }
        catch (Throwable t) {
            Log.error(TAG, "installRpcInvokerHook err");
            Log.printStackTrace(TAG, t);
        }
    }

    private static java.lang.reflect.Method findMethodArg(Object[] args) {
        if (args == null) {
            return null;
        }
        for (Object a : args) {
            if (a instanceof java.lang.reflect.Method) {
                return (java.lang.reflect.Method) a;
            }
        }
        return null;
    }

    private static Object findReqArg(Object[] args) {
        if (args == null) {
            return null;
        }
        for (Object a : args) {
            if (a instanceof Object[]) {
                Object[] inner = (Object[]) a;
                if (inner.length > 0 && inner[0] != null
                        && inner[0].getClass().getName().contains("AddFriendReqPB")) {
                    return inner[0];
                }
            }
            if (a != null && a.getClass().getName().contains("AddFriendReqPB")) {
                return a;
            }
        }
        // 非加好友接口（getRecommendList / searchUser 等）：把第一个通讯录请求对象也打出来，
        // 用来对照支付宝自己调用时的真实入参（例如 bizId/sceneId 该填什么）。
        for (Object a : args) {
            if (a == null) {
                continue;
            }
            String name = a.getClass().getName();
            if (name.startsWith("com.alipay.mobilerelation")) {
                return a;
            }
        }
        return null;
    }

    private static String dumpReq(Object req) {
        if (req == null) {
            return "req=null(未定位到请求对象)";
        }
        StringBuilder sb = new StringBuilder("req=").append(req.getClass().getName());
        Set<String> printed = new LinkedHashSet<>(java.util.Arrays.asList(REQ_FIELDS));
        for (String field : REQ_FIELDS) {
            try {
                Object v = XposedHelpers.getObjectField(req, field);
                sb.append("\n  ").append(field).append(" = ").append(v);
            }
            catch (Throwable ignored) {
            }
        }
        // 兜底：把请求类里其余字段也打出来，避免漏掉真实参数名
        try {
            Class<?> c = req.getClass();
            while (c != null && c != Object.class) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (printed.contains(f.getName()) || f.isSynthetic()) {
                        continue;
                    }
                    try {
                        f.setAccessible(true);
                        sb.append("\n  ").append(f.getName()).append(" = ").append(f.get(req));
                    }
                    catch (Throwable ignored) {
                    }
                }
                c = c.getSuperclass();
            }
        }
        catch (Throwable ignored) {
        }
        return sb.toString();
    }

    /** 资料类响应可能多层嵌套（ProfileResult.baseInfo.xxx），这里按深度递归展开。 */
    private static String dumpDeep(Object o, int depth) {
        if (o == null) {
            return "null";
        }
        if (depth > 3) {
            return String.valueOf(o);
        }
        Class<?> c = o.getClass();
        if (o instanceof CharSequence || o instanceof Number || o instanceof Boolean
                || o instanceof java.lang.Character || c.isEnum()) {
            return String.valueOf(o);
        }
        if (o instanceof Map) {
            StringBuilder sb = new StringBuilder("{");
            for (Object e : ((Map<?, ?>) o).entrySet()) {
                Map.Entry<?, ?> en = (Map.Entry<?, ?>) e;
                sb.append("\n").append(sp(depth)).append(en.getKey()).append("=")
                        .append(dumpDeep(en.getValue(), depth + 1));
            }
            return sb.append("}").toString();
        }
        if (o instanceof java.util.Collection) {
            StringBuilder sb = new StringBuilder("[");
            int n = 0;
            for (Object it : (java.util.Collection<?>) o) {
                if (n++ > 20) {
                    sb.append("\n").append(sp(depth)).append("...");
                    break;
                }
                sb.append("\n").append(sp(depth)).append(dumpDeep(it, depth + 1));
            }
            return sb.append("]").toString();
        }
        if (c.isArray()) {
            StringBuilder sb = new StringBuilder("[");
            int len = java.lang.reflect.Array.getLength(o);
            for (int i = 0; i < len && i <= 20; i++) {
                sb.append("\n").append(sp(depth)).append(dumpDeep(java.lang.reflect.Array.get(o, i), depth + 1));
            }
            return sb.append("]").toString();
        }
        StringBuilder sb = new StringBuilder(c.getSimpleName()).append(" {");
        Class<?> k = c;
        int fields = 0;
        while (k != null && k != Object.class && fields < 60) {
            for (java.lang.reflect.Field f : k.getDeclaredFields()) {
                if (f.isSynthetic() || java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object v = f.get(o);
                    sb.append("\n").append(sp(depth)).append(f.getName()).append("=")
                            .append(dumpDeep(v, depth + 1));
                    fields++;
                }
                catch (Throwable ignored) {
                }
            }
            k = k.getSuperclass();
        }
        return sb.append("\n").append(sp(Math.max(0, depth - 1))).append("}").toString();
    }

    private static String sp(int depth) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < depth; i++) {
            sb.append("  ");
        }
        return sb.toString();
    }

    private static final java.util.concurrent.atomic.AtomicInteger profileSampleCount =
            new java.util.concurrent.atomic.AtomicInteger(0);

    private static void writeProfileSample(String method, String dump) {
        writeSample("profileSample.txt", method, dump);
    }

    private static void writeSample(String fileName, String method, String dump) {
        try {
            if (profileSampleCount.incrementAndGet() > 60) {
                return;
            }
            java.io.File dir = FileUtil.getFriendAddStateFile().getParentFile();
            java.io.FileOutputStream fos = new java.io.FileOutputStream(
                    new java.io.File(dir, fileName), true);
            try {
                fos.write(("\n\n===== " + TimeUtil.getDateStr() + " method=" + method + " =====\n" + dump)
                        .getBytes("UTF-8"));
            }
            finally {
                fos.close();
            }
        }
        catch (Throwable ignored) {
        }
    }

    /** 供宿主初始化阶段提前挂载（手动加好友也要能抓到参数）。 */
    public static void installCaptureHook() {
        installReqCaptureHook();
    }

    /**
     * 一次性探测：把支付宝通讯录相关客户端服务的方法清单打到日志并落盘。
     *
     * <p>目的：确认有没有比 RPC 更"正规"的加好友入口（客户端服务通常自带前置校验与埋点）。
     */
    private static void probeContactService() {
        StringBuilder sb = new StringBuilder();
        String[] services = {
                "com.alipay.mobile.framework.service.ext.contact.SocialSdkContactService",
                "com.alipay.mobile.framework.service.ext.contact.ContactService",
                "com.alipay.mobile.framework.service.ext.relation.RelationService"
        };
        for (String name : services) {
            sb.append("=== ").append(name).append('\n');
            try {
                Object svc = ApplicationHook.getServiceObject(name);
                if (svc == null) {
                    sb.append("  (服务不存在或未启动)\n");
                    continue;
                }
                sb.append("  实例: ").append(svc.getClass().getName()).append('\n');
                Class<?> c = svc.getClass();
                while (c != null && c != Object.class) {
                    for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                        if (!java.lang.reflect.Modifier.isPublic(m.getModifiers())) {
                            continue;
                        }
                        String n = m.getName().toLowerCase();
                        if (n.contains("friend") || n.contains("relation") || n.contains("apply")) {
                            sb.append("  方法: ").append(m.getName()).append('(');
                            Class<?>[] ps = m.getParameterTypes();
                            for (int i = 0; i < ps.length; i++) {
                                if (i > 0) {
                                    sb.append(", ");
                                }
                                sb.append(ps[i].getName());
                            }
                            sb.append(")\n");
                        }
                    }
                    c = c.getSuperclass();
                }
            }
            catch (Throwable t) {
                sb.append("  异常: ").append(t).append('\n');
            }
        }
        String text = sb.toString();
        Log.i("通讯录服务探测:\n" + text);
        try {
            java.io.File dir = FileUtil.getFriendAddStateFile().getParentFile();
            FileUtil.write2File(text, new java.io.File(dir, "contactServiceProbe.txt"));
        }
        catch (Throwable ignored) {
        }
    }

    private static void installReqCaptureHook() {
        if (reqCaptureInstalled) {
            return;
        }
        reqCaptureInstalled = true;
        installRpcInvokerHook();
    }

    /** 供模型 boot 时调用：挂上加好友参数捕获钩子，方便观察真实参数。 */
    public static void ensureCaptureHook() {
        installReqCaptureHook();
    }

    public static void run(Options options) {
        if (options == null || StringUtil.isEmpty(options.selfId)) {
            return;
        }
        installReqCaptureHook();
        try {
            String selfId = options.selfId;
            int pauseMin = Math.max(1, Math.min(10, options.failPauseMin));
            int failLimit = Math.max(1, Math.min(10, options.maxFailPerDay));
            // 每次只发一个申请，发完等间隔再发下一个，一直轮到今日上限用完 / 候选耗尽 / 连续失败为止。
            // 必须在本轮内自己等间隔，不能"发一个就收工等下次调度"。
            int dailyLimit = Math.max(1, Math.min(200, options.dailyLimit));
            // 间隔为固定 N 分钟；0 表示完全不等待，一直到今日上限/候选耗尽/连续失败为止。
            int intervalMs = Math.max(0, Math.min(1440, options.intervalMaxMin)) * 60_000;
            String today = TimeUtil.getDateStr();

            JSONObject state = loadState(selfId);
            if (!today.equals(state.optString(STATE_DATE, ""))) {
                state = new JSONObject();
                state.put(STATE_UID, selfId);
                state.put(STATE_DATE, today);
            }
            long nextAt = state.optLong(STATE_NEXT_AT, 0L);
            if (nextAt > System.currentTimeMillis()) {
                // 间隔没到，安静跳过，不刷日志
                return;
            }
            int failedToday = state.optInt(STATE_FAILED, 0);
            if (failedToday >= failLimit) {
                Log.record("自动加友⏹今日失败已达" + failedToday + "/" + failLimit + "次，今天不再添加好友");
                return;
            }
            int attempted = state.optInt(STATE_ATTEMPTED, 0);
            if (attempted >= dailyLimit) {
                Log.record("自动加友⏹今日尝试已达上限 " + attempted + "/" + dailyLimit + " 人");
                return;
            }

            // 每天第一次跑时探测一次通讯录客户端服务（只写日志和文件，不改任何状态）
            if (!today.equals(state.optString("probeDate", ""))) {
                state.put("probeDate", today);
                saveState(state);
                probeContactService();
            }

            // 群列表每天抓一次，保证设置页有最新可选项
            if (options.sourceGroup) {
                if (options.groupIds.isEmpty()) {
                    int count = FriendGroupRpcCall.refreshGroups(selfId);
                    Log.record(count > 0
                            ? "自动加友📚本人共有 " + count + " 个群，但还没勾选要从哪些群加人，"
                            + "请到设置页「群好友 | 选择允许加人的群」里勾选"
                            : "自动加友⚠️群好友来源已开，但没读到群列表，请稍后在设置页重试");
                }
                else {
                    FriendGroupRpcCall.refreshGroups(selfId);
                }
            }

            List<Candidate> candidates = collect(options);
            if (candidates.isEmpty() && !options.contactsSearchOnly) {
                // 主池一个都没抓到：看看通讯录备用池里有没有之前「只搜索」存下来的人。
                // 「只搜索不加好友」开着的时候不补——那一档只负责攒人。
                Map<String, Candidate> fromPool = new LinkedHashMap<>();
                int pooled = refillFromPool(fromPool);
                if (pooled > 0) {
                    Log.record("自动加友📦主池为空，从通讯录备用池补充 " + pooled + " 人");
                    candidates = new ArrayList<>(fromPool.values());
                }
            }
            if (candidates.isEmpty()) {
                Log.record("自动加友⏭本轮没抓到可添加的陌生用户ID（来源开关是否全关？）");
                saveCandidates(new ArrayList<Candidate>());
                return;
            }
            saveCandidates(candidates);

            Set<String> friends = new LinkedHashSet<>(UserIdMap.getUserIdSet());
            Set<String> addedToday = loadStringSet(state.optJSONArray(STATE_ADDED));
            Set<String> skippedToday = loadStringSet(state.optJSONArray(STATE_SKIPPED));
            Map<String, Long> tried = loadTried(state.optJSONObject(STATE_TRIED));
            long nowMs = System.currentTimeMillis();

            List<Candidate> queue = new ArrayList<>();
            int dupAdded = 0, dupTried = 0, dupFriend = 0;
            for (Candidate c : candidates) {
                if (selfId.equals(c.userId)) {
                    continue;
                }
                if (friends.contains(c.userId)) {
                    dupFriend++;
                    continue;
                }
                if (addedToday.contains(c.userId) || skippedToday.contains(c.userId)) {
                    dupAdded++;
                    continue;
                }
                Long triedAt = tried.get(c.userId);
                if (triedAt != null && withinKeepDays(triedAt, nowMs)) {
                    dupTried++;
                    continue;
                }
                queue.add(c);
            }
            if (queue.isEmpty() && !options.contactsSearchOnly) {
                // 主池的人都处理过（今天加过/已是好友/近 7 天试过）：
                // 从通讯录备用池补一批新的进来，再走一遍同样的去重规则。
                Map<String, Candidate> fromPool = new LinkedHashMap<>();
                int pooled = refillFromPool(fromPool);
                for (Candidate c : fromPool.values()) {
                    if (selfId.equals(c.userId) || friends.contains(c.userId)) {
                        continue;
                    }
                    if (addedToday.contains(c.userId) || skippedToday.contains(c.userId)) {
                        continue;
                    }
                    Long triedAt = tried.get(c.userId);
                    if (triedAt != null && withinKeepDays(triedAt, nowMs)) {
                        continue;
                    }
                    queue.add(c);
                }
                if (!queue.isEmpty()) {
                    Log.record("自动加友📦主池已处理完，从通讯录备用池补充 " + queue.size() + " 人");
                }
            }
            if (queue.isEmpty()) {
                Log.record("自动加友✅候选 " + candidates.size() + " 人全部处理过：已是好友 " + dupFriend
                        + "、今天加过/跳过 " + dupAdded + "、近 " + TRIED_KEEP_DAYS + " 天试过 " + dupTried);
                return;
            }

            Log.record("自动加友👥候选 " + candidates.size() + " 人，去重后待加 " + queue.size()
                    + " 人（每次加 1 个，固定间隔 " + (intervalMs == 0 ? "0（连续加）" : options.intervalMaxMin + " 分钟")
                    + "，今日上限 " + dailyLimit + " 人）");

            int success = state.optInt(STATE_SUCCESS, 0);
            boolean stoppedByFailLimit = false;
            int filteredThisRun = 0;

            for (Candidate c : queue) {
                if (state.optInt(STATE_FAILED, 0) >= failLimit) {
                    stoppedByFailLimit = true;
                    break;
                }
                if (attempted >= dailyLimit) {
                    Log.record("自动加友⏹今日尝试已达上限 " + dailyLimit + " 人，明天继续");
                    break;
                }

                // ———— 发送前条件：无头像 / 未实名 / 保护罩 / 性别 / 能量 ————
                String reason = filterReason(c, options);
                if (reason != null) {
                    filteredThisRun++;
                    skippedToday.add(c.userId);
                    state.put(STATE_SKIPPED, toJsonArray(skippedToday));
                    saveState(state);
                    Log.forest("自动加友🚫 " + c.displayName + " · " + c.sourceLabel + " · " + reason);
                    continue;
                }

                attempted++;
                state.put(STATE_ATTEMPTED, attempted);
                AddResult result = addFriend(c, options);
                if (result.ok) {
                    success++;
                    addedToday.add(c.userId);
                    state.put(STATE_SUCCESS, success);
                    state.put(STATE_ADDED, toJsonArray(addedToday));
                    markPoolAdded(c.userId);
                    Log.forest("自动加友✅ " + c.displayName + " · " + c.sourceLabel + " · 已发送");
                    Log.i("加好友成功 target=" + c.userId + " " + result.describe());
                    saveState(state);
                }
                else if (result.softFail) {
                    // 对方侧限流（人气太旺/请求已失败）：今天不再试这个人，换下一个人，不计入本账号失败
                    skippedToday.add(c.userId);
                    state.put(STATE_SKIPPED, toJsonArray(skippedToday));
                    state.put(STATE_LAST_ERROR, result.describe());
                    saveState(state);
                    Log.forest("自动加友↪️ " + c.displayName + " · " + c.sourceLabel + " · 对方暂不可加");
                    Log.i("对方暂不可加 target=" + c.userId + " " + result.describe());
                }
                else {
                    int failed = state.optInt(STATE_FAILED, 0) + 1;
                    state.put(STATE_FAILED, failed);
                    state.put(STATE_LAST_ERROR, result.describe());
                    saveState(state);
                    Log.forest("自动加友⚠️ " + c.displayName + " · " + c.sourceLabel + " · " + brief(result.describe())
                            + " · 今日失败 " + failed + "/" + failLimit);
                    Log.i("加好友失败 target=" + c.userId + " " + result.describe());
                    if (failed >= failLimit) {
                        stoppedByFailLimit = true;
                        break;
                    }
                    Log.record("自动加友⏳暂停" + pauseMin + "分钟后继续");
                    TimeUtil.sleep(pauseMin * 60_000L);
                }
                tried.put(c.userId, System.currentTimeMillis());

                // 一个申请发完：先看还该不该继续，再原地等「固定间隔」后加下一个人。
                // 状态里同步写 NEXT_AT，万一本轮被用户停止/进程被杀，下一轮进来不会立刻又加人。
                if (attempted >= dailyLimit || state.optInt(STATE_FAILED, 0) >= failLimit) {
                    state.put(STATE_NEXT_AT, 0L);
                    saveState(state);
                    break;
                }
                int wait = intervalMs;
                if (wait > 0) {
                    state.put(STATE_NEXT_AT, System.currentTimeMillis() + wait);
                    saveState(state);
                    Log.record("自动加友⏱等 " + (wait / 60_000) + " 分钟后加下一个");
                    TimeUtil.sleep(wait);
                    state.put(STATE_NEXT_AT, 0L);
                    saveState(state);
                }
            }

            state.put(STATE_ATTEMPTED, attempted);
            state.put(STATE_SUCCESS, success);
            state.put(STATE_ADDED, toJsonArray(addedToday));
            state.put(STATE_SKIPPED, toJsonArray(skippedToday));
            // 本轮自己内部已经等过间隔了，收尾把门槛清零，避免挡住下一轮
            state.put(STATE_NEXT_AT, 0L);
            saveTried(state, tried);
            saveState(state);

            if (stoppedByFailLimit) {
                Log.record("自动加友⏹今日失败达到" + failLimit + "次，停止添加；成功" + success
                        + "，尝试" + attempted);
            }
            else {
                Log.record("自动加友🧾本轮结束：成功" + success + "，尝试" + attempted
                        + "，跳过 " + filteredThisRun + "，今日失败" + state.optInt(STATE_FAILED, 0));
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "friend add err");
            Log.printStackTrace(TAG, t);
        }
    }

    // ================= 过滤 =================

    /** 返回 null 表示通过，否则返回跳过原因。 */
    private static String filterReason(Candidate c, Options o) {
        // ① 森林主页：保护罩、头像、森林总能量
        // ② 资料页 getProfileV2：实名认证、性别（必须带上 alipayAccount 才不返回 201/1004）
        // 群好友的资料页大概率拿不到（服务端只对"陌生人"开放资料），所以「实名」只对非群好友判定。
        boolean fromGroup = c.sourceLabel != null && c.sourceLabel.contains("群");

        ForestInfo forest = probeForest(c.userId);
        if (forest == null) {
            return "森林主页读取失败（无法确认保护罩）";
        }
        if (StringUtil.isEmpty(c.alipayAccount) && !StringUtil.isEmpty(forest.loginId)) {
            c.alipayAccount = forest.loginId;
        }
        if (o.filterProtected && forest.protectedBubble) {
            return "森林有保护罩";
        }

        ProfileInfo profile = probeProfile(c.userId, forest.loginId);
        if (profile != null && profile.realFriend) {
            return "已是好友";
        }
        if (profile != null && !StringUtil.isEmpty(profile.alipayAccount)) {
            c.alipayAccount = profile.alipayAccount;
        }

        if (o.filterNoAvatar) {
            // 只有明确拿到资料时才判定，避免「没取到」被当成「没有头像」误跳过整批人
            boolean known = forest.profileKnown || profile != null || c.avatarKnown;
            boolean hasAvatar = forest.hasAvatar
                    || (profile != null && profile.hasAvatar)
                    || (c.avatarKnown && !StringUtil.isEmpty(c.avatar));
            if (known && !hasAvatar) {
                return "无头像";
            }
        }

        if (o.filterNotRealName && !fromGroup) {
            boolean known = profile != null || forest.profileKnown || c.realNameKnown;
            boolean verified = profile != null ? profile.realNameVerified
                    : (forest.profileKnown ? forest.realNameVerified : c.realNameVerified);
            if (known && !verified) {
                return "未实名认证";
            }
        }

        if (o.targetGender != 0 || o.filterNoGender) {
            String g = profile == null || profile.gender == null ? "" : profile.gender.trim().toLowerCase(java.util.Locale.ROOT);
            if (o.filterNoGender && profile != null && StringUtil.isEmpty(g)) {
                return "性别未公开";
            }
            if (o.targetGender == 1 && "f".equals(g)) {
                return "性别不符（只要男）";
            }
            if (o.targetGender == 2 && "m".equals(g)) {
                return "性别不符（只要女）";
            }
        }

        if (o.minForestEnergy > 0 && forest.energyKnown && forest.totalEnergy < o.minForestEnergy) {
            return "森林能量 " + forest.totalEnergy + "g 低于阈值 " + o.minForestEnergy + "g";
        }
        return null;
    }

    /** 好友资料（支付宝"个人主页"同一个接口）里的关键字段。 */
    private static final class ProfileInfo {
        boolean realFriend;
        boolean hasAvatar;
        boolean realNameVerified;
        String alipayAccount;
        /** 性别：f=女，m=男，空=对方未公开 */
        String gender;
        String nickName;
        int age;
    }

    /**
     * 查对方好友资料：走通讯录服务的 {@code getProfileV2}，返回体
     * {@code ProfileResult.baseInfo} 里同时有头像、实名状态、性别和支付宝账号。
     */
    private static ProfileInfo probeProfile(String userId, String alipayAccount) {
        try {
            ClassLoader cl = ApplicationHook.getClassLoader();
            Object rpcService = ApplicationHook.getServiceObject(
                    "com.alipay.mobile.framework.service.common.RpcService");
            if (rpcService == null) {
                return null;
            }
            Class<?> serviceClass = XposedHelpers.findClass(
                    "com.alipay.mobilerelation.rpc.MobileRelationQueryService", cl);
            Object service = XposedHelpers.callMethod(rpcService, "getRpcProxy", serviceClass);

            // 首选：支付宝资料页同款接口 alipay.mobile.relation.getProfileV2，
            // 返回 ProfileResult.baseInfo，里面 realNameStatus 就是页面上的"已认证/未认证"。
            Object baseInfo = null;
            try {
                Class<?> socialClass = XposedHelpers.findClassIfExists(
                        "com.alipay.mobilerelation.rpc.ScocialInfoQueryRpc", cl);
                if (socialClass != null) {
                    Object social = XposedHelpers.callMethod(rpcService, "getRpcProxy", socialClass);
                    StringBuilder ms = new StringBuilder();
                    try {
                        for (java.lang.reflect.Method m : social.getClass().getMethods()) {
                            if (m.getName().toLowerCase(java.util.Locale.ROOT).contains("profile")) {
                                ms.append(m.getName()).append('/').append(m.getParameterTypes().length).append(',');
                            }
                        }
                    }
                    catch (Throwable ignored) {
                    }
                    Log.i("probeProfileV2 proxy=" + social.getClass().getName() + " methods=" + ms);
                    Class<?> v2ReqClass = XposedHelpers.findClass(
                            "com.alipay.mobilerelation.rpc.protobuf.profilemessage.Request", cl);
                    Object v2Req = XposedHelpers.newInstance(v2ReqClass);
                    XposedHelpers.setObjectField(v2Req, "targetUserId", userId);
                    if (!StringUtil.isEmpty(alipayAccount)) {
                        XposedHelpers.setObjectField(v2Req, "alipayAccount", alipayAccount);
                    }
                    Object v2Result = XposedHelpers.callMethod(social, "getProfileV2", v2Req);
                    Object bi = v2Result == null ? null : XposedHelpers.getObjectField(v2Result, "baseInfo");
                    Log.i("probeProfileV2 userId=" + userId
                            + " result=" + (v2Result == null ? "null" : v2Result.getClass().getSimpleName())
                            + " baseInfo=" + (bi == null ? "null" : "ok")
                            + (bi == null ? "" : (" status=" + str(XposedHelpers.getObjectField(bi, "realNameStatus"))
                            + " name=" + str(XposedHelpers.getObjectField(bi, "realName"))
                            + " avatar=" + (StringUtil.isEmpty(str(XposedHelpers.getObjectField(bi, "headImg"))) ? "no" : "yes")
                            + " stranger=" + str(XposedHelpers.getObjectField(bi, "stranger")))));
                    if (bi != null) {
                        baseInfo = bi;
                    }
                }
            }
            catch (Throwable t) {
                Throwable c = t;
                while (c.getCause() != null && c.getCause() != c) {
                    c = c.getCause();
                }
                StringBuilder st = new StringBuilder();
                StackTraceElement[] tr = c.getStackTrace();
                for (int i = 0; i < tr.length && i < 4; i++) {
                    st.append(" @").append(tr[i].getClassName()).append('.').append(tr[i].getMethodName());
                }
                Log.i("probeProfileV2 异常 userId=" + userId + " root=" + c.getClass().getName()
                        + " msg=" + c.getMessage() + st);
            }
            if (baseInfo != null) {
                ProfileInfo info = new ProfileInfo();
                info.realFriend = Boolean.TRUE.equals(XposedHelpers.getObjectField(baseInfo, "realFriend"));
                info.hasAvatar = !StringUtil.isEmpty(str(XposedHelpers.getObjectField(baseInfo, "headImg")));
                String account = str(XposedHelpers.getObjectField(baseInfo, "alipayAccount"));
                if (!StringUtil.isEmpty(account)) {
                    info.alipayAccount = account;
                }
                info.gender = str(XposedHelpers.getObjectField(baseInfo, "gender"));
                info.nickName = str(XposedHelpers.getObjectField(baseInfo, "nickName"));
                try {
                    Object ageObj = XposedHelpers.getObjectField(baseInfo, "age");
                    if (ageObj != null) {
                        info.age = Integer.parseInt(String.valueOf(ageObj));
                    }
                }
                catch (Throwable ignored) {
                }
                info.realNameVerified = isRealNameVerified(
                        str(XposedHelpers.getObjectField(baseInfo, "realNameStatus")),
                        str(XposedHelpers.getObjectField(baseInfo, "realName")),
                        false);
                Log.i("资料页命中 userId=" + userId + " 昵称=" + info.nickName
                        + " 性别=" + (StringUtil.isEmpty(info.gender) ? "未公开" : info.gender)
                        + " 实名=" + (info.realNameVerified ? "已认证" : "未认证")
                        + " 头像=" + (info.hasAvatar ? "有" : "无")
                        + " 账号=" + (StringUtil.isEmpty(info.alipayAccount) ? "无" : "有"));
                return info;
            }

            Class<?> reqClass = XposedHelpers.findClass(
                    "com.alipay.mobilerelation.rpc.protobuf.SimpleProfileReq", cl);
            Class<?> recordClass = XposedHelpers.findClass(
                    "com.alipay.mobilerelation.rpc.protobuf.ReqRecord", cl);
            Object req = XposedHelpers.newInstance(reqClass);
            Object record = XposedHelpers.newInstance(recordClass);
            XposedHelpers.setObjectField(record, "targetUserId", userId);
            XposedHelpers.setObjectField(req, "record", record);
            Object result = XposedHelpers.callMethod(service, "getSimpleProfile", req);
            Object vo = result == null ? null : XposedHelpers.getObjectField(result, "record");
            Log.i("probeProfile userId=" + userId + " result="
                    + (result == null ? "null" : result.getClass().getSimpleName())
                    + " record=" + (vo == null ? "null" : "ok"));
            if (vo == null) {
                return null;
            }
            ProfileInfo info = new ProfileInfo();
            info.realFriend = Boolean.TRUE.equals(XposedHelpers.getObjectField(vo, "realFriend"));
            info.hasAvatar = !StringUtil.isEmpty(str(XposedHelpers.getObjectField(vo, "headImg")));
            String account = str(XposedHelpers.getObjectField(vo, "alipayAccount"));
            if (!StringUtil.isEmpty(account)) {
                info.alipayAccount = account;
            }
            info.realNameVerified = isRealNameVerified(
                    str(XposedHelpers.getObjectField(vo, "realNameStatus")),
                    str(XposedHelpers.getObjectField(vo, "realName")),
                    false);
            return info;
        }
        catch (Throwable t) {
            Log.i("probeProfile 失败 userId=" + userId + " " + t);
            return null;
        }
    }

    /** 实名判定：状态码优先，其次看是否返回了真实姓名。 */
    private static boolean isRealNameVerified(String status, String realName, boolean visible) {
        if (!StringUtil.isEmpty(status)) {
            String s = status.trim().toUpperCase();
            if ("N".equals(s) || "NO".equals(s) || "0".equals(s) || "FALSE".equals(s)
                    || "UNVERIFIED".equals(s) || "NONE".equals(s) || "UNREALNAME".equals(s)) {
                return false;
            }
            return true;
        }
        if (!StringUtil.isEmpty(realName) && !"null".equals(realName)) {
            return true;
        }
        return visible;
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static final class ForestInfo {
        boolean protectedBubble;
        boolean energyKnown;
        int totalEnergy;
        /** userBaseInfo 是否解析成功：只有为 true 才认为头像/实名「已确认」 */
        boolean profileKnown;
        boolean hasAvatar;
        boolean realNameVerified;
        /** userBaseInfo.loginId，形如 139******66，加好友请求的 alipayAccount 用它 */
        String loginId;
    }

    /** 一次性：把森林好友主页的原始响应落盘并打日志，用来确认里面到底有哪些字段。 */
    private static final Set<String> homeDumped = new HashSet<String>();

    private static void dumpHomeSample(String userId, String text) {
        try {
            synchronized (homeDumped) {
                if (homeDumped.size() >= 3 || !homeDumped.add(userId)) {
                    return;
                }
            }
            String head = text.length() > 6000 ? text.substring(0, 6000) + "...(truncated)" : text;
            Log.i("[FOREST-HOME] uid=" + userId + " len=" + text.length() + "\n" + head);
            try {
                java.io.File dir = FileUtil.getFriendAddStateFile().getParentFile();
                java.io.FileOutputStream fos = new java.io.FileOutputStream(
                        new java.io.File(dir, "forestHomeSample.txt"), true);
                try {
                    fos.write(("\n\n===== uid=" + userId + " len=" + text.length() + " =====\n" + text)
                            .getBytes("UTF-8"));
                }
                finally {
                    fos.close();
                }
            }
            catch (Throwable ignored) {
            }
        }
        catch (Throwable ignored) {
        }
    }

    /** 查对方森林保护罩剩余毫秒数：>0 保护中，0 无保护罩，-1 查询失败（好友清理用）。 */
    public static long queryShieldRemainMs(String userId) {
        try {
            String text = AntForestRpcCall.queryFriendHomePage(userId);
            if (StringUtil.isEmpty(text)) {
                return -1;
            }
            JSONObject jo = new JSONObject(text);
            if (!isOk(jo)) {
                return -1;
            }
            long now = System.currentTimeMillis();
            long remain = 0;
            JSONArray props = jo.optJSONArray("usingUserPropsNew");
            if (props != null) {
                for (int i = 0; i < props.length(); i++) {
                    JSONObject p = props.optJSONObject(i);
                    if (p == null) {
                        continue;
                    }
                    if ("shield".equalsIgnoreCase(p.optString("propGroup", ""))) {
                        long endTime = p.optLong("endTime", 0L);
                        if (endTime > now) {
                            remain = Math.max(remain, endTime - now);
                        }
                    }
                }
            }
            return remain;
        }
        catch (Throwable t) {
            return -1;
        }
    }

    /** 查对方森林首页，只有好友或允许查看时才有数据；失败返回 null。 */
    private static ForestInfo probeForest(String userId) {
        try {
            String text = AntForestRpcCall.queryFriendHomePage(userId);
            if (StringUtil.isEmpty(text)) {
                return null;
            }
            dumpHomeSample(userId, text);
            JSONObject jo = new JSONObject(text);
            String code = jo.optString("resultCode", "");
            if (!code.isEmpty() && !"SUCCESS".equalsIgnoreCase(code) && !"100".equals(code)) {
                return null;
            }
            ForestInfo info = new ForestInfo();
            // 用户资料：头像、实名、登录名（加好友请求的 alipayAccount 就取这个）
            JSONObject base = jo.optJSONObject("userBaseInfo");
            if (base != null) {
                info.profileKnown = true;
                info.hasAvatar = !StringUtil.isEmpty(base.optString("headPortrait", ""));
                // userBaseInfo.realName 实测是「是否对外公开真实姓名」的隐私开关，不是实名认证；
                // 真正表示实名的可能是 realNameStatus / certified 之类，这里把三种候选一起喂给判定函数。
                info.realNameVerified = isRealNameVerified(
                        base.optString("realNameStatus", ""),
                        base.optString("realName", ""),
                        base.optBoolean("realNameVisable", false)
                                || base.optBoolean("certified", false)
                                || base.optBoolean("realNameAuth", false));
                String loginId = base.optString("loginId", "");
                if (!StringUtil.isEmpty(loginId)) {
                    info.loginId = loginId;
                }
            }
            // 保护罩：usingUserPropsNew 里 propGroup=shield 且还没过期
            JSONArray props = jo.optJSONArray("usingUserPropsNew");
            if (props != null) {
                long now = System.currentTimeMillis();
                for (int i = 0; i < props.length(); i++) {
                    JSONObject p = props.optJSONObject(i);
                    if (p == null) {
                        continue;
                    }
                    String group = p.optString("propGroup", "");
                    long endTime = p.optLong("endTime", 0L);
                    if ("shield".equalsIgnoreCase(group) && endTime > now) {
                        info.protectedBubble = true;
                        info.profileKnown = true;
                    }
                }
            }
            JSONArray bubbles = jo.optJSONArray("bubbles");
            if (bubbles != null) {
                int sum = 0;
                boolean any = false;
                for (int i = 0; i < bubbles.length(); i++) {
                    JSONObject b = bubbles.optJSONObject(i);
                    if (b == null) {
                        continue;
                    }
                    int e = b.optInt("energy", 0);
                    if (e > 0) {
                        any = true;
                        sum += e;
                    }
                    if (b.optBoolean("isProtected", false) || b.optBoolean("protectFlag", false)) {
                        info.protectedBubble = true;
                    }
                }
                info.totalEnergy = sum;
                info.energyKnown = any;
            }
            if (jo.optBoolean("protectBubble", false) || jo.optBoolean("isProtect", false)) {
                info.protectedBubble = true;
            }
            return info;
        }
        catch (Throwable t) {
            Log.i("probeForest 失败 userId=" + userId + " " + t);
            return null;
        }
    }

    // ================= 抓取 =================

    /**
     * 按来源抓取 userId，按 userId 去重。
     *
     * <p>顺序很重要：群成员和好友推荐都是真实可加的普通用户；PK榜/1v1 榜单上都是热门账号，
     * 天天被几百人加，服务端一律回「人气太旺」。
     */
    private static List<Candidate> collect(Options o) {
        Map<String, Candidate> map = new LinkedHashMap<>();
        if (o.sourceRecommend) {
            collectRecommend(map, o.selfId);
        }
        // 群好友必须「开关打开 + 至少勾选一个群」两个条件都满足才抓；
        // 只勾了群但开关是关的，一律不抓。
        if (o.sourceGroup && !o.groupIds.isEmpty()) {
            collectGroups(map, o);
        }
        else if (o.sourceGroup) {
            Log.record("自动加友⚠️群好友来源已开，但没勾选任何群，本轮不抓群成员");
        }
        else if (!o.groupIds.isEmpty()) {
            Log.record("自动加友⏭群好友来源已关闭，忽略已选的 " + o.groupIds.size() + " 个群");
        }
        if (o.sourceFish) {
            collectFish(map, o.selfId);
        }
        if (o.sourcePvp) {
            collectPvp(map, o.selfId);
        }
        if (o.sourcePk) {
            collectPk(map, o.selfId);
        }
        // 「其他功能好友」= 好友推荐 + 四个排行榜，界面上是一个开关，日志里也只打一行合计。
        int rankBefore = map.size();
        if (o.sourceFarm) {
            collectFarmRank(map, o.selfId);
        }
        if (o.sourceOceanRank) {
            collectOceanRank(map, o.selfId);
        }
        if (o.sourceStall) {
            collectStallRank(map, o.selfId);
        }
        if (o.sourceDessert) {
            collectDessertRank(map, o.selfId);
        }
        if (o.sourceRecommend || o.sourceFarm || o.sourceOceanRank || o.sourceStall || o.sourceDessert) {
            Log.record("自动加友📥其他功能好友合计新增 " + (map.size() - rankBefore)
                    + " 个ID（推荐/庄园/海洋/摆摊/甜品）");
        }
        collectManualTargets(map, o.selfId);
        if (o.sourcePhoneSearch) {
            collectPhoneSearch(map, o.selfId);
        }
        // 通讯录（手机号补充）放在最后一档：它是「前面都抓不到人」时的补充手段。
        if (o.sourceContacts) {
            collectContacts(map, o);
        }
        List<Candidate> list = new ArrayList<>(map.values());
        // 排序：指定名单 > 群好友 > 好友推荐 > 榜单类。
        Collections.sort(list, (a, b) -> Integer.compare(priority(a), priority(b)));
        return list;
    }

    private static int priority(Candidate c) {
        String s = c.sourceLabel == null ? "" : c.sourceLabel;
        if (s.contains("指定")) {
            return 0;
        }
        if (s.contains("群")) {
            return 1;
        }
        if (s.contains("推荐")) {
            return 2;
        }
        if (s.contains("1v1")) {
            return 4;
        }
        return 3;
    }

    /**
     * 手动指定要加好友的 userId 名单。
     *
     * <p>文件：芝麻粒数据目录下的 {@code friendAddTargets.txt}，一行一个人，两种写法：
     * <pre>
     *   2088522838134727                 // 只有 userId
     *   2088522838134727,17602109212     // userId + 支付宝账号（手机号/邮箱），成功率更高
     * </pre>
     * {@code #} 开头是注释。
     */
    private static void collectManualTargets(Map<String, Candidate> map, String selfId) {
        try {
            java.io.File dir = FileUtil.getFriendAddStateFile().getParentFile();
            java.io.File file = new java.io.File(dir, "friendAddTargets.txt");
            if (!file.exists()) {
                return;
            }
            String body = FileUtil.readFromFile(file);
            if (StringUtil.isEmpty(body)) {
                return;
            }
            int before = map.size();
            for (String line : body.split("\n")) {
                String id = line.trim();
                if (id.isEmpty() || id.startsWith("#")) {
                    continue;
                }
                // 支持两种写法：userId  或  userId,账号(手机号/邮箱)
                String account = null;
                int comma = id.indexOf(',');
                if (comma < 0) {
                    comma = id.indexOf(' ');
                }
                if (comma > 0) {
                    account = id.substring(comma + 1).trim();
                    id = id.substring(0, comma).trim();
                    if (account.isEmpty()) {
                        account = null;
                    }
                }
                if (!looksLikeUserId(id) || id.equals(selfId)) {
                    continue;
                }
                if (map.containsKey(id)) {
                    continue;
                }
                Candidate c = new Candidate();
                c.userId = id;
                c.alipayAccount = account;
                c.sourceLabel = "指定名单";
                c.displayName = maskName(id);
                map.put(id, c);
            }
            if (map.size() > before) {
                Log.record("自动加友📥指定名单新增 " + (map.size() - before) + " 个ID");
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "collectManualTargets err");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 手机号 / 支付宝账号搜索加人。
     *
     * <p>支付宝「添加朋友」搜手机号走的就是通讯录服务的 {@code searchUser}
     * （请求体 {@code SearchContactReqPB}），返回体 {@code searchResultVOList} 里带
     * {@code userId} 和 {@code userAccount}。名单文件：数据目录下 {@code friendAddPhones.txt}。
     */
    private static void collectPhoneSearch(Map<String, Candidate> map, String selfId) {
        try {
            java.io.File dir = FileUtil.getFriendAddStateFile().getParentFile();
            java.io.File file = new java.io.File(dir, "friendAddPhones.txt");
            if (!file.exists()) {
                Log.record("自动加友📱手机号搜索：没有 friendAddPhones.txt，本轮跳过"
                        + "（在数据目录新建该文件，一行一个手机号即可）");
                return;
            }
            String body = FileUtil.readFromFile(file);
            if (StringUtil.isEmpty(body)) {
                return;
            }
            ClassLoader classLoader = ApplicationHook.getClassLoader();
            Object rpcService = ApplicationHook.getServiceObject(
                    "com.alipay.mobile.framework.service.common.RpcService");
            if (rpcService == null) {
                Log.record("自动加友📱手机号搜索：RpcService 不可用，本轮跳过");
                return;
            }
            Object service = XposedHelpers.callMethod(rpcService, "getRpcProxy",
                    XposedHelpers.findClass("com.alipay.mobilerelation.rpc.MobileRelationManagePBService", classLoader));
            int total = 0;
            int hit = 0;
            int miss = 0;
            for (String line : body.split("\n")) {
                String text = line == null ? "" : line.trim();
                if (text.isEmpty() || text.startsWith("#")) {
                    continue;
                }
                int comma = text.indexOf(',');
                String phone = comma > 0 ? text.substring(0, comma).trim() : text;
                if (phone.isEmpty()) {
                    continue;
                }
                total++;
                if (phone.matches("\\d{16}")) {
                    // 直接给了 userId（2088 开头的 16 位），不必再搜
                    if (!map.containsKey(phone)) {
                        Candidate c = new Candidate();
                        c.userId = phone;
                        c.sourceLabel = "手机号搜索";
                        c.displayName = maskName(phone);
                        map.put(phone, c);
                        hit++;
                    }
                    continue;
                }
                Candidate c = searchOneByAccount(service, classLoader, phone, selfId);
                if (c != null && !map.containsKey(c.userId)) {
                    map.put(c.userId, c);
                    hit++;
                }
                else {
                    miss++;
                }
            }
            Log.record("自动加友📱手机号搜索：名单 " + total + " 个，命中 " + hit + "，未命中 " + miss);
        }
        catch (Throwable t) {
            Log.error(TAG, "collectPhoneSearch err");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 用手机号/账号搜一次人，返回命中的全部账号（一个手机号可能挂多个支付宝账号）。
     *
     * <p>{@code commonOnly} 为真时只留 {@code active=true}（支付宝标记的常用账号）；
     * 一个都没有 active 标记时退回第一个，避免把能加的人全丢掉。
     */
    private static List<Candidate> searchAccounts(Object service, ClassLoader classLoader,
                                                  String text, String selfId, boolean commonOnly) {
        List<Candidate> out = new ArrayList<>();
        try {
            Class<?> reqClass = XposedHelpers.findClassIfExists(
                    "com.alipay.mobilerelation.rpc.request.SearchContactReqPB", classLoader);
            if (reqClass == null) {
                return out;
            }
            Object req = XposedHelpers.newInstance(reqClass);
            XposedHelpers.setObjectField(req, "searchString", text);
            Object result = XposedHelpers.callMethod(service, "searchUser", req);
            if (result == null) {
                return out;
            }
            int code = intField(result, "resultCode", -1);
            List<Candidate> active = new ArrayList<>();
            Object listObj = XposedHelpers.getObjectField(result, "searchResultVOList");
            if (listObj instanceof List) {
                for (Object item : (List<?>) listObj) {
                    if (item == null) {
                        continue;
                    }
                    Object idObj = XposedHelpers.getObjectField(item, "userId");
                    if (idObj == null) {
                        continue;
                    }
                    String id = String.valueOf(idObj);
                    if (StringUtil.isEmpty(id)) {
                        continue;
                    }
                    if (id.equals(selfId)) {
                        // 名单里填了自己：接口能命中就说明手机号解析没问题，跳过继续
                        Log.i("手机号搜索命中自己 " + maskPhone(text) + " → " + id + "（跳过）");
                        continue;
                    }
                    Object accObj = XposedHelpers.getObjectField(item, "userAccount");
                    Object nameObj = XposedHelpers.getObjectField(item, "showName");
                    Candidate c = new Candidate();
                    c.userId = id;
                    c.alipayAccount = accObj == null ? text : String.valueOf(accObj);
                    String showName = nameObj == null ? "" : String.valueOf(nameObj);
                    c.displayName = StringUtil.isEmpty(showName) || "null".equals(showName)
                            ? maskName(id) : showName;
                    c.sourceLabel = "手机号搜索";
                    Object avatarObj = XposedHelpers.getObjectField(item, "headUrl");
                    if (avatarObj != null) {
                        c.avatarKnown = true;
                        c.avatar = String.valueOf(avatarObj);
                    }
                    Object realStatus = XposedHelpers.getObjectField(item, "realNameStatus");
                    if (realStatus != null) {
                        c.realNameKnown = true;
                        c.realNameVerified = isRealNameVerified(String.valueOf(realStatus), null, true);
                    }
                    out.add(c);
                    if (Boolean.TRUE.equals(boolField(item, "active"))) {
                        active.add(c);
                    }
                }
            }
            Log.i("手机号搜索 " + maskPhone(text) + " code=" + code
                    + " 命中 " + out.size() + " 个账号，其中常用 " + active.size() + " 个"
                    + (out.isEmpty() ? " desc=" + stringField(result, "resultDesc") : ""));
            if (commonOnly) {
                if (!active.isEmpty()) {
                    return active;
                }
                if (!out.isEmpty()) {
                    Log.i("手机号搜索 " + maskPhone(text) + " 没有常用标记，退回第 1 个账号");
                    return new ArrayList<>(out.subList(0, 1));
                }
            }
            return out;
        }
        catch (Throwable t) {
            Log.i("手机号搜索异常 " + maskPhone(text) + " : " + t);
            return out;
        }
    }

    private static Candidate searchOneByAccount(Object service, ClassLoader classLoader,
                                                String text, String selfId) {
        List<Candidate> list = searchAccounts(service, classLoader, text, selfId, false);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 日志里手机号一律脱敏，避免导出日志带出完整号码。 */
    private static String maskPhone(String s) {
        if (s == null || s.length() < 7) {
            return String.valueOf(s);
        }
        return s.substring(0, 3) + "****" + s.substring(s.length() - 2);
    }

    // ======================= 通讯录（手机号补充） =======================

    /**
     * 通讯录好友：把导入的 {@code friendContacts.txt} 与生成的前缀号码
     * {@code friendContactsGen.txt} 逐个拿去搜索。命中就写进备用池；
     * 「只搜索不加好友」打开时只写备用池、不进候选。
     */
    private static void collectContacts(Map<String, Candidate> map, Options o) {
        try {
            java.io.File dir = FileUtil.getFriendAddStateFile().getParentFile();
            LinkedHashSet<String> numbers = new LinkedHashSet<>();
            numbers.addAll(readNumbers(new java.io.File(dir, CONTACTS_IMPORT_FILE)));
            int importedCount = numbers.size();
            int genCount = 0;
            if (o.contactPrefixEnabled) {
                List<String> gen = readNumbers(new java.io.File(dir, CONTACTS_GEN_FILE));
                genCount = gen.size();
                numbers.addAll(gen);
            }
            numbers.remove(o.selfId);
            if (numbers.isEmpty()) {
                Log.record("自动加友📇通讯录：没有号码可搜（导入 " + importedCount + " 个、生成 " + genCount
                        + " 个）；把 TXT 放到数据目录 " + CONTACTS_IMPORT_FILE
                        + "，或点「开始生成通讯录」生成一批");
                return;
            }
            ClassLoader classLoader = ApplicationHook.getClassLoader();
            Object rpcService = ApplicationHook.getServiceObject(
                    "com.alipay.mobile.framework.service.common.RpcService");
            if (rpcService == null) {
                Log.record("自动加友📇通讯录：RpcService 不可用，本轮跳过");
                return;
            }
            Object service = XposedHelpers.callMethod(rpcService, "getRpcProxy",
                    XposedHelpers.findClass("com.alipay.mobilerelation.rpc.MobileRelationManagePBService", classLoader));
            int searched = 0;
            int hit = 0;
            int miss = 0;
            int added = 0;
            int overflow = 0;
            for (String phone : numbers) {
                if (searched >= CONTACT_SEARCH_MAX_PER_RUN) {
                    overflow = numbers.size() - searched;
                    break;
                }
                List<Candidate> list = searchAccounts(service, classLoader, phone, o.selfId, o.contactsCommonOnly);
                searched++;
                if (list.isEmpty()) {
                    miss++;
                }
                else {
                    for (Candidate c : list) {
                        hit++;
                        savePoolEntry(c, phone);
                        if (o.contactsSearchOnly) {
                            continue;
                        }
                        c.sourceLabel = "通讯录";
                        if (!map.containsKey(c.userId)) {
                            map.put(c.userId, c);
                            added++;
                        }
                    }
                }
                TimeUtil.sleep(CONTACT_SEARCH_GAP_MS);
            }
            Log.record("自动加友📇通讯录：号码 " + numbers.size() + " 个（导入 " + importedCount
                    + "、生成 " + genCount + "），本轮搜索 " + searched + "，命中 " + hit + "，未命中 " + miss
                    + (overflow > 0 ? "，超单轮上限 " + CONTACT_SEARCH_MAX_PER_RUN + " 未搜 " + overflow : "")
                    + (o.contactsSearchOnly ? "，只搜索模式：已存入备用池" : "，加入候选 " + added));
        }
        catch (Throwable t) {
            Log.error(TAG, "collectContacts err");
            Log.printStackTrace(TAG, t);
        }
    }

    /** 读号码文件：只认 11 位数字（允许带空格、横线、+86），其它行忽略并记明细。 */
    private static List<String> readNumbers(java.io.File f) {
        List<String> out = new ArrayList<>();
        try {
            if (f == null || !f.exists()) {
                return out;
            }
            String body = FileUtil.readFromFile(f);
            if (StringUtil.isEmpty(body)) {
                return out;
            }
            for (String line : body.split("\n")) {
                String s = line == null ? "" : line.trim();
                if (s.isEmpty() || s.startsWith("#")) {
                    continue;
                }
                String digits = s.replaceAll("[^0-9]", "");
                if (digits.length() > 11 && digits.startsWith("86")) {
                    digits = digits.substring(2);
                }
                if (digits.length() == 11) {
                    out.add(digits);
                }
                else {
                    Log.i("通讯录跳过非 11 位号码: " + s);
                }
            }
        }
        catch (Throwable t) {
            Log.i("读通讯录失败: " + t);
        }
        return out;
    }

    private static java.io.File poolFile() {
        return new java.io.File(FileUtil.getFriendAddStateFile().getParentFile(), PHONE_POOL_FILE);
    }

    private static JSONObject loadPool() {
        try {
            java.io.File f = poolFile();
            if (!f.exists()) {
                return new JSONObject();
            }
            String text = FileUtil.readFromFile(f);
            if (StringUtil.isEmpty(text)) {
                return new JSONObject();
            }
            return new JSONObject(text);
        }
        catch (Throwable t) {
            return new JSONObject();
        }
    }

    private static void savePool(JSONObject pool) {
        try {
            FileUtil.write2File(pool.toString(), poolFile());
        }
        catch (Throwable t) {
            Log.error(TAG, "savePool err");
            Log.printStackTrace(TAG, t);
        }
    }

    /** 命中就记进备用池：同一 userId 只更新资料，不重复；已加标记保持不变。 */
    private static void savePoolEntry(Candidate c, String phone) {
        try {
            JSONObject pool = loadPool();
            JSONArray items = pool.optJSONArray("items");
            JSONArray out = new JSONArray();
            boolean found = false;
            for (int i = 0; items != null && i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) {
                    continue;
                }
                if (!c.userId.equals(it.optString("userId"))) {
                    out.put(it);
                    continue;
                }
                it.put("account", c.alipayAccount == null ? "" : c.alipayAccount);
                it.put("name", c.displayName == null ? "" : c.displayName);
                it.put("phone", phone);
                it.put("ts", System.currentTimeMillis());
                out.put(it);
                found = true;
            }
            if (!found) {
                JSONObject it = new JSONObject();
                it.put("userId", c.userId);
                it.put("account", c.alipayAccount == null ? "" : c.alipayAccount);
                it.put("name", c.displayName == null ? "" : c.displayName);
                it.put("phone", phone);
                it.put("ts", System.currentTimeMillis());
                it.put("added", false);
                out.put(it);
            }
            pool.put("items", out);
            savePool(pool);
        }
        catch (Throwable t) {
            Log.i("备用池写入失败: " + t);
        }
    }

    /** 主池不够用时，从备用池取还没加过的人补进来，最近命中的优先。 */
    private static int refillFromPool(Map<String, Candidate> map) {
        try {
            JSONObject pool = loadPool();
            JSONArray items = pool.optJSONArray("items");
            if (items == null || items.length() == 0) {
                return 0;
            }
            List<JSONObject> pending = new ArrayList<>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null || it.optBoolean("added", false)) {
                    continue;
                }
                String id = it.optString("userId", "");
                if (StringUtil.isEmpty(id) || map.containsKey(id)) {
                    continue;
                }
                pending.add(it);
            }
            Collections.sort(pending, (a, b) -> Long.compare(b.optLong("ts", 0L), a.optLong("ts", 0L)));
            int n = 0;
            for (JSONObject it : pending) {
                if (n >= POOL_REFILL_PER_RUN) {
                    break;
                }
                Candidate c = new Candidate();
                c.userId = it.optString("userId");
                String acc = it.optString("account", "");
                c.alipayAccount = StringUtil.isEmpty(acc) ? null : acc;
                String name = it.optString("name", "");
                c.displayName = StringUtil.isEmpty(name) ? maskName(c.userId) : name;
                c.sourceLabel = "通讯录备用池";
                map.put(c.userId, c);
                n++;
            }
            return n;
        }
        catch (Throwable t) {
            Log.error(TAG, "refillFromPool err");
            Log.printStackTrace(TAG, t);
            return 0;
        }
    }

    /** 加好友成功后把备用池这条标成已加，下次不再重复拎出来。 */
    private static void markPoolAdded(String userId) {
        try {
            JSONObject pool = loadPool();
            JSONArray items = pool.optJSONArray("items");
            if (items == null) {
                return;
            }
            boolean changed = false;
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it != null && userId.equals(it.optString("userId")) && !it.optBoolean("added", false)) {
                    it.put("added", true);
                    changed = true;
                }
            }
            if (changed) {
                savePool(pool);
            }
        }
        catch (Throwable ignored) {
        }
    }

    public static int poolSize() {
        try {
            JSONArray items = loadPool().optJSONArray("items");
            return items == null ? 0 : items.length();
        }
        catch (Throwable t) {
            return 0;
        }
    }

    /** 设置页显示的通讯录概览：导入多少个、生成多少个、备用池多少人。 */
    public static String contactsSummary() {
        try {
            java.io.File dir = FileUtil.getFriendAddStateFile().getParentFile();
            int imp = readNumbers(new java.io.File(dir, CONTACTS_IMPORT_FILE)).size();
            int gen = readNumbers(new java.io.File(dir, CONTACTS_GEN_FILE)).size();
            int pool = poolSize();
            return "导入 " + imp + " 个 · 生成 " + gen + " 个 · 备用池 " + pool + " 人";
        }
        catch (Throwable t) {
            return "读取失败";
        }
    }

    /**
     * 「导入通讯录」：把用户放到常见位置的 TXT 合并进数据目录的 {@code friendContacts.txt}。
     * 优先读 Download 下的同名文件，也兼容用户直接塞进数据目录的写法。
     */
    public static String importContacts() {
        try {
            java.io.File dir = FileUtil.getFriendAddStateFile().getParentFile();
            java.io.File dest = new java.io.File(dir, CONTACTS_IMPORT_FILE);
            LinkedHashSet<String> all = new LinkedHashSet<>(readNumbers(dest));
            int before = all.size();
            String[] candidates = {
                    "/storage/emulated/0/Download/" + CONTACTS_IMPORT_FILE,
                    "/sdcard/Download/" + CONTACTS_IMPORT_FILE,
                    "/storage/emulated/0/" + CONTACTS_IMPORT_FILE,
                    "/sdcard/" + CONTACTS_IMPORT_FILE
            };
            boolean any = false;
            for (String p : candidates) {
                java.io.File f = new java.io.File(p);
                if (!f.exists() || f.getAbsolutePath().equals(dest.getAbsolutePath())) {
                    continue;
                }
                List<String> nums = readNumbers(f);
                if (nums.isEmpty()) {
                    continue;
                }
                all.addAll(nums);
                any = true;
            }
            if (!any && before == 0) {
                return "没找到通讯录文件：请把 TXT（一行一个手机号）放到 Download/" + CONTACTS_IMPORT_FILE + " 再点一次";
            }
            StringBuilder sb = new StringBuilder();
            for (String n : all) {
                sb.append(n).append('\n');
            }
            FileUtil.write2File(sb.toString(), dest);
            Log.record("自动加友📇导入通讯录：共 " + all.size() + " 个号码（新增 " + (all.size() - before) + "）");
            return "导入完成：通讯录共 " + all.size() + " 个号码（新增 " + (all.size() - before) + "）";
        }
        catch (Throwable t) {
            Log.error(TAG, "importContacts err");
            Log.printStackTrace(TAG, t);
            return "导入失败：" + t;
        }
    }

    /** 「开始生成通讯录」：8 位前缀 + 000~999，共 1000 个号码。 */
    public static String generateContacts(String prefix8) {
        try {
            String p = prefix8 == null ? "" : prefix8.trim().replaceAll("[^0-9]", "");
            if (!p.matches("1\\d{7}")) {
                return "前缀要 8 位手机号段，例如 13980853";
            }
            java.io.File dir = FileUtil.getFriendAddStateFile().getParentFile();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 1000; i++) {
                sb.append(p).append(String.format(java.util.Locale.ROOT, "%03d", i)).append('\n');
            }
            FileUtil.write2File(sb.toString(), new java.io.File(dir, CONTACTS_GEN_FILE));
            Log.record("自动加友📇生成通讯录：" + p + "000 ~ " + p + "999 共 1000 个号码");
            return "已生成 " + p + "000 ~ " + p + "999 共 1000 个号码";
        }
        catch (Throwable t) {
            Log.error(TAG, "generateContacts err");
            Log.printStackTrace(TAG, t);
            return "生成失败：" + t;
        }
    }

    /** 「清空通讯录」：清掉导入和生成两份号码，备用池（已搜到的账号）保留。 */
    public static String clearContacts() {
        try {
            java.io.File dir = FileUtil.getFriendAddStateFile().getParentFile();
            int keep = poolSize();
            FileUtil.write2File("", new java.io.File(dir, CONTACTS_IMPORT_FILE));
            FileUtil.write2File("", new java.io.File(dir, CONTACTS_GEN_FILE));
            Log.record("自动加友📇通讯录已清空（导入 + 生成），备用池保留 " + keep + " 人");
            return "通讯录已清空（导入 + 生成两份号码），备用池保留 " + keep + " 人";
        }
        catch (Throwable t) {
            Log.error(TAG, "clearContacts err");
            Log.printStackTrace(TAG, t);
            return "清空失败：" + t;
        }
    }

    private static void collectRecommend(Map<String, Candidate> map, String selfId) {
        try {
            int before = map.size();
            for (FriendRecommendRpcCall.RecUser u : FriendRecommendRpcCall.getRecommendUsers()) {
                if (u.userId == null || u.userId.equals(selfId) || map.containsKey(u.userId)) {
                    continue;
                }
                Candidate c = new Candidate();
                c.userId = u.userId;
                c.sourceLabel = "好友推荐";
                c.displayName = StringUtil.isEmpty(u.name) ? maskName(u.userId) : u.name;
                c.avatarKnown = u.headImg != null;
                c.avatar = u.headImg;
                c.realNameKnown = u.realNameStatus != null;
                c.realNameVerified = !u.notRealName();
                map.put(u.userId, c);
            }
            Log.i("自动加友📥好友推荐抓到 " + (map.size() - before) + " 个ID");
        }
        catch (Throwable t) {
            Log.error(TAG, "collectRecommend err");
            Log.printStackTrace(TAG, t);
        }
    }

    private static void collectGroups(Map<String, Candidate> map, Options o) {
        try {
            int before = map.size();
            for (String groupId : o.groupIds) {
                List<String> members = FriendGroupRpcCall.memberIds(o.selfId, groupId);
                Map<String, String> accounts = FriendGroupRpcCall.memberAccounts(o.selfId, groupId);
                int added = 0;
                for (String userId : members) {
                    if (StringUtil.isEmpty(userId) || userId.equals(o.selfId) || map.containsKey(userId)) {
                        continue;
                    }
                    if (!looksLikeUserId(userId)) {
                        continue;
                    }
                    Candidate c = new Candidate();
                    c.userId = userId;
                    c.sourceLabel = "群好友";
                    c.displayName = maskName(userId);
                    c.alipayAccount = accounts.get(userId);
                    map.put(userId, c);
                    added++;
                }
                Log.record("自动加友📥群 " + groupId + " 成员 " + members.size() + " 人，新候选 " + added + " 人");
            }
            Log.record("自动加友📥群好友合计新增 " + (map.size() - before) + " 个ID");
        }
        catch (Throwable t) {
            Log.error(TAG, "collectGroups err");
            Log.printStackTrace(TAG, t);
        }
    }

    private static void collectPk(Map<String, Candidate> map, String selfId) {
        try {
            JSONObject jo = new JSONObject(AntForestRpcCall.queryTopEnergyChallengeRanking());
            if (!isOk(jo)) {
                Log.record("自动加友⚠️PK榜返回异常: " + jo.optString("resultDesc"));
                return;
            }
            int before = map.size();
            collectArray(jo.optJSONArray("friendRanking"), "PK榜", map, selfId);
            collectArray(jo.optJSONArray("totalData"), "PK榜", map, selfId);
            collectObject(jo.optJSONObject("myself"), "PK榜", map, selfId);
            Log.record("自动加友📥PK榜抓到 " + (map.size() - before) + " 个ID");
        }
        catch (Throwable t) {
            Log.error(TAG, "collectPk err");
            Log.printStackTrace(TAG, t);
        }
    }

    private static void collectPvp(Map<String, Candidate> map, String selfId) {
        try {
            JSONObject jo = new JSONObject(AntForestRpcCall.queryPvpHomeInfo());
            if (!isOk(jo)) {
                Log.record("自动加友⚠️1v1返回异常: " + jo.optString("resultDesc"));
                return;
            }
            int before = map.size();
            collectObject(jo, "1v1", map, selfId);
            Log.record("自动加友📥1v1抓到 " + (map.size() - before) + " 个ID");
        }
        catch (Throwable t) {
            Log.error(TAG, "collectPvp err");
            Log.printStackTrace(TAG, t);
        }
    }

    private static void collectFish(Map<String, Candidate> map, String selfId) {
        try {
            int before = map.size();
            collectObject(new JSONObject(AntOceanRpcCall.antfishHomepage()), "AI摸鱼", map, selfId);
            collectObject(new JSONObject(AntOceanRpcCall.antfishQueryAppraiseList()), "AI摸鱼", map, selfId);
            Log.record("自动加友📥AI摸鱼抓到 " + (map.size() - before) + " 个ID");
        }
        catch (Throwable t) {
            Log.error(TAG, "collectFish err");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 蚂蚁庄园排行榜：只读查询，返回排行榜上的陌生人 farmId / userId。
     * 庄园排行不像森林 PK 榜那样天天被加爆，命中率相对好一些。
     */
    private static void collectFarmRank(Map<String, Candidate> map, String selfId) {
        try {
            int before = map.size();
            int[] starts = {0, 20};
            for (int start : starts) {
                JSONObject jo = new JSONObject(AntFarmRpcCall.rankingList(start));
                if (!isOk(jo)) {
                    Log.record("自动加友⚠️庄园排行返回异常: " + jo.optString("resultDesc"));
                    break;
                }
                collectObject(jo, "庄园排行", map, selfId);
            }
            Log.i("自动加友📥庄园排行抓到 " + (map.size() - before) + " 个ID");
        }
        catch (Throwable t) {
            Log.error(TAG, "collectFarmRank err");
            Log.printStackTrace(TAG, t);
        }
    }

    /** 蚂蚁海洋排行榜（只读查询）。 */
    private static void collectOceanRank(Map<String, Candidate> map, String selfId) {
        try {
            int before = map.size();
            JSONObject jo = new JSONObject(AntOceanRpcCall.queryUserRanking());
            if (!isOk(jo)) {
                Log.record("自动加友⚠️海洋排行返回异常: " + jo.optString("resultDesc"));
                return;
            }
            collectObject(jo, "海洋排行", map, selfId);
            Log.i("自动加友📥海洋排行抓到 " + (map.size() - before) + " 个ID");
        }
        catch (Throwable t) {
            Log.error(TAG, "collectOceanRank err");
            Log.printStackTrace(TAG, t);
        }
    }

    /** 摆摊（小店）三个排行榜：捐赠榜、邀请注册榜、开店榜，都是只读查询。 */
    private static void collectStallRank(Map<String, Candidate> map, String selfId) {
        try {
            int before = map.size();
            collectObject(new JSONObject(AntStallRpcCall.rankCoinDonate()), "摆摊排行", map, selfId);
            collectObject(new JSONObject(AntStallRpcCall.rankInviteRegister()), "摆摊排行", map, selfId);
            collectObject(new JSONObject(AntStallRpcCall.rankInviteOpen()), "摆摊排行", map, selfId);
            Log.i("自动加友📥摆摊排行抓到 " + (map.size() - before) + " 个ID");
        }
        catch (Throwable t) {
            Log.error(TAG, "collectStallRank err");
            Log.printStackTrace(TAG, t);
        }
    }

    /** 森林「甜品大战」排行榜（只读查询）。 */
    private static void collectDessertRank(Map<String, Candidate> map, String selfId) {
        try {
            int before = map.size();
            JSONObject jo = new JSONObject(AntForestRpcCall.queryDessertBattleRankInfo());
            if (!isOk(jo)) {
                Log.record("自动加友⚠️甜品大战排行返回异常: " + jo.optString("resultDesc"));
                return;
            }
            collectObject(jo, "甜品排行", map, selfId);
            Log.i("自动加友📥甜品大战排行抓到 " + (map.size() - before) + " 个ID");
        }
        catch (Throwable t) {
            Log.error(TAG, "collectDessertRank err");
            Log.printStackTrace(TAG, t);
        }
    }

    private static boolean isOk(JSONObject jo) {
        String code = jo.optString("resultCode", "");
        return code.isEmpty() || "SUCCESS".equalsIgnoreCase(code) || "100".equals(code);
    }

    private static void collectArray(JSONArray array, String source, Map<String, Candidate> map, String selfId) {
        if (array == null) {
            return;
        }
        for (int i = 0; i < array.length(); i++) {
            collectObject(array.optJSONObject(i), source, map, selfId);
        }
    }

    /** 递归扫描响应里的 userId 字段；只认 2088 开头的支付宝 userId。 */
    private static void collectObject(Object value, String source, Map<String, Candidate> map, String selfId) {
        if (value instanceof JSONObject) {
            JSONObject jo = (JSONObject) value;
            Iterator<String> keys = jo.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object child = jo.opt(key);
                if (child instanceof String || child instanceof Number) {
                    String text = String.valueOf(child);
                    String lower = key.toLowerCase();
                    if (isUserIdKey(lower) && looksLikeUserId(text)
                            && !text.equals(selfId) && !map.containsKey(text)) {
                        Candidate c = new Candidate();
                        c.userId = text;
                        c.sourceLabel = source;
                        c.displayName = maskName(text);
                        map.put(text, c);
                    }
                }
                else {
                    collectObject(child, source, map, selfId);
                }
            }
        }
        else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                collectObject(array.opt(i), source, map, selfId);
            }
        }
    }

    /** 只认明确的用户ID字段，避免把 battleId / playingId 之类误当好友ID。 */
    private static boolean isUserIdKey(String lowerKey) {
        return lowerKey.contains("userid")
                || "friendid".equals(lowerKey)
                || "attackerid".equals(lowerKey)
                || "defenderid".equals(lowerKey)
                || "opponentid".equals(lowerKey)
                || "targetuserid".equals(lowerKey);
    }

    private static boolean looksLikeUserId(String text) {
        return text != null && text.startsWith("2088") && text.length() >= 12 && text.length() <= 32;
    }

    private static String maskName(String userId) {
        try {
            String name = UserIdMap.getMaskName(userId);
            return StringUtil.isEmpty(name) ? "用户" + userId.substring(userId.length() - 4) : name;
        }
        catch (Throwable ignored) {
            if (userId == null || userId.length() <= 4) {
                return "用户?";
            }
            return "用户" + userId.substring(userId.length() - 4);
        }
    }

    // ================= 发送 =================

    /**
     * 拼一条打招呼文案：「我是昵称，」+ 从用户配置里随机取一条。
     * 用户没填就只发「我是昵称，」；昵称取不到就只发随机文案本身。
     */
    private static String buildGreeting(Options o) {
        String nick = "";
        try {
            if (o != null && !StringUtil.isEmpty(o.selfId)) {
                io.github.Dragon813.sesame.entity.UserEntity ue = UserIdMap.get(o.selfId);
                if (ue != null && !StringUtil.isEmpty(ue.getShowName())) {
                    nick = ue.getShowName().trim();
                }
            }
        }
        catch (Throwable ignored) {
        }
        String prefix = StringUtil.isEmpty(nick) ? "" : "我是" + nick + "，";
        String pick = "";
        if (o != null && !StringUtil.isEmpty(o.greetingTemplates)) {
            List<String> list = new ArrayList<>();
            for (String s : o.greetingTemplates.split("\\|")) {
                if (s != null && !s.trim().isEmpty()) {
                    list.add(s.trim());
                }
            }
            if (!list.isEmpty()) {
                pick = list.get(RandomUtil.nextInt(0, list.size()));
            }
        }
        String msg = prefix + pick;
        // 支付宝留言有长度限制，超长会被服务端拒绝，这里按字符截断
        if (msg.length() > 40) {
            msg = msg.substring(0, 40);
        }
        return msg;
    }

    /** 好友记录里只留「动作(码)」，把服务端的长描述切掉，详细内容去运行日志看。 */
    private static String brief(String desc) {
        if (desc == null) {
            return "";
        }
        int sp = desc.indexOf(' ');
        String head = sp > 0 ? desc.substring(0, sp) : desc;
        return head.length() > 24 ? head.substring(0, 24) : head;
    }

    /**
     * 走支付宝通讯录「加好友」同一路径：
     * RpcService#getRpcProxy(MobileRelationManagePBService)#addFriendRequest(AddFriendReqPB)。
     */
    private static AddResult addFriend(Candidate c, Options o) {
        try {
            ClassLoader classLoader = ApplicationHook.getClassLoader();
            Object rpcService = ApplicationHook.getServiceObject(
                    "com.alipay.mobile.framework.service.common.RpcService");
            if (rpcService == null) {
                return AddResult.fail("RpcService 不可用");
            }
            Class<?> serviceClass = XposedHelpers.findClass(
                    "com.alipay.mobilerelation.rpc.MobileRelationManagePBService", classLoader);
            Object service = XposedHelpers.callMethod(rpcService, "getRpcProxy", serviceClass);

            Class<?> reqClass = XposedHelpers.findClass(
                    "com.alipay.mobilerelation.biz.shared.req.AddFriendReqPB", classLoader);
            Object req = XposedHelpers.newInstance(reqClass);
            // 参数按支付宝官方手动加好友的真实报文对齐：
            //   source=by_antforest_stranger_to_profilepage、bizType=9、showRealName=true。
            //   source 是服务端判定「这次加好友是否来自真实业务路径」的关键字段。
            String greeting = buildGreeting(o);
            XposedHelpers.setObjectField(req, "targetUserId", c.userId);
            XposedHelpers.setObjectField(req, "source", SOURCE_ANTFOREST_STRANGER);
            XposedHelpers.setObjectField(req, "bizType", "9");
            XposedHelpers.setObjectField(req, "message", greeting);
            XposedHelpers.setObjectField(req, "showRealName", Boolean.TRUE);
            // 支付宝手动加好友时 alipayAccount 一定有值，而本模块只有 userId。
            // 服务端在缺少账号时会统一回 201「人气太旺啦」，所以先用森林主页/搜索把账号查出来。
            if (StringUtil.isEmpty(c.alipayAccount)) {
                c.alipayAccount = queryLoginId(c.userId);
            }
            if (StringUtil.isEmpty(c.alipayAccount)) {
                c.alipayAccount = queryAccount(service, classLoader, c.userId);
            }
            if (!StringUtil.isEmpty(c.alipayAccount)) {
                XposedHelpers.setObjectField(req, "alipayAccount", c.alipayAccount);
            }
            Object extInfo = newExtInfo();
            if (extInfo != null) {
                XposedHelpers.setObjectField(req, "extInfo", extInfo);
            }

            Log.i("自动加友请求参数 target=" + c.userId
                    + " account=" + (StringUtil.isEmpty(c.alipayAccount) ? "null" : "有")
                    + " message=" + greeting
                    + " extInfo=" + (extInfo != null) + " source=" + SOURCE_ANTFOREST_STRANGER);

            Object result = XposedHelpers.callMethod(service, "addFriendRequest", req);
            if (result == null) {
                return AddResult.fail("返回为空");
            }
            int code = intField(result, "resultCode", -1);
            String desc = stringField(result, "resultDesc");
            Boolean success = boolField(result, "success");
            // 完整响应转储到模块日志，便于真机核对"请求是否真的发到了服务端"
            Log.i("addFriendRequest resp: code=" + code + " success=" + success
                    + " desc=" + desc + " raw=" + safeRaw(result));
            if (code == RESULT_REQUEST_SENT) {
                return AddResult.ok("已发送申请(342)");
            }
            if (code == RESULT_ALREADY_FRIEND) {
                return AddResult.ok("对方已是好友(306)");
            }
            if (code == RESULT_SUCCESS || Boolean.TRUE.equals(success)) {
                return AddResult.ok("添加成功(" + code + ")");
            }
            // 风控特征码（账号侧）：需要暂停，不能硬刷
            if (code == 1009 || (desc != null && (desc.contains("风控") || desc.contains("设备可能")))) {
                return AddResult.fail("风控拦截(" + code + ")"
                        + (StringUtil.isEmpty(desc) ? "" : " " + desc));
            }
            // 对方侧限流：人气太旺、请求已失败等——换个人继续，不算本账号失败
            if (code == 201
                    || (desc != null && (desc.contains("人气太旺") || desc.contains("请求已失败")
                    || desc.contains("稍候") || desc.contains("频繁")))) {
                return AddResult.softFail("对方暂不可加(" + code + ")"
                        + (StringUtil.isEmpty(desc) ? "" : " " + desc));
            }
            return AddResult.fail("失败(" + code + ")" + (StringUtil.isEmpty(desc) ? "" : " " + desc));
        }
        catch (Throwable t) {
            Throwable cause = t;
            while ((cause instanceof java.lang.reflect.InvocationTargetException
                    || cause instanceof RuntimeException)
                    && cause.getCause() != null && cause.getCause() != cause) {
                cause = cause.getCause();
            }
            String message = cause.getMessage();
            return AddResult.fail("调用异常: " + cause.getClass().getSimpleName()
                    + (StringUtil.isEmpty(message) ? "" : " " + message));
        }
    }

    /**
     * 从蚂蚁森林好友主页取对方的登录名（支付宝账号），用作加好友请求的 alipayAccount。
     */
    private static String queryLoginId(String userId) {
        try {
            String body = AntForestRpcCall.queryFriendHomePage(userId);
            if (StringUtil.isEmpty(body)) {
                return null;
            }
            JSONObject root = new JSONObject(body);
            JSONObject base = root.optJSONObject("userBaseInfo");
            if (base == null) {
                return null;
            }
            String loginId = base.optString("loginId", "");
            if (!StringUtil.isEmpty(loginId) && loginId.contains("*")) {
                return loginId;
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "queryLoginId err");
            Log.printStackTrace(TAG, t);
        }
        return null;
    }

    /**
     * 用 userId 反查对方的支付宝账号（登录名/邮箱/手机号）。
     * 走同一个通讯录服务的 {@code searchUser}，返回体里的 userAccount 就是 alipayAccount。
     */
    private static String queryAccount(Object service, ClassLoader classLoader, String userId) {
        try {
            Class<?> reqClass = XposedHelpers.findClassIfExists(
                    "com.alipay.mobilerelation.rpc.request.SearchContactReqPB", classLoader);
            if (reqClass == null) {
                return null;
            }
            Object req = XposedHelpers.newInstance(reqClass);
            XposedHelpers.setObjectField(req, "searchString", userId);
            Object result = XposedHelpers.callMethod(service, "searchUser", req);
            if (result == null) {
                return null;
            }
            Object success = XposedHelpers.getObjectField(result, "success");
            Object code = XposedHelpers.getObjectField(result, "resultCode");
            Object desc = XposedHelpers.getObjectField(result, "resultDesc");
            Object listObj = XposedHelpers.getObjectField(result, "searchResultVOList");
            String account = null;
            if (listObj instanceof List) {
                List<?> list = (List<?>) listObj;
                for (Object item : list) {
                    if (item == null) {
                        continue;
                    }
                    Object id = XposedHelpers.getObjectField(item, "userId");
                    Object acc = XposedHelpers.getObjectField(item, "userAccount");
                    if (acc != null && (id == null || userId.equals(String.valueOf(id)))) {
                        account = String.valueOf(acc);
                        break;
                    }
                }
            }
            Log.i("查账号 userId=" + userId + " success=" + success + " code=" + code
                    + " desc=" + desc + " account=" + (StringUtil.isEmpty(account) ? "未取到" : "已取到"));
            return account;
        }
        catch (Throwable t) {
            Log.i("查账号失败 userId=" + userId + " : " + t);
            return null;
        }
    }

    private static Object newExtInfo() {
        try {
            ClassLoader cl = ApplicationHook.getClassLoader();
            Class<?> c = XposedHelpers.findClassIfExists(
                    "com.alipay.mobilerelation.biz.shared.resp.MapStringString", cl);
            if (c == null) {
                return null;
            }
            return XposedHelpers.newInstance(c);
        }
        catch (Throwable ignored) {
            return null;
        }
    }

    private static String safeRaw(Object obj) {
        if (obj == null) {
            return "null";
        }
        try {
            String text = String.valueOf(obj);
            if (text.length() > 600) {
                text = text.substring(0, 600) + "...";
            }
            return text;
        }
        catch (Throwable ignored) {
            return "?";
        }
    }

    private static int intField(Object obj, String name, int def) {
        try {
            Object v = XposedHelpers.getObjectField(obj, name);
            return v instanceof Number ? ((Number) v).intValue() : def;
        }
        catch (Throwable ignored) {
            return def;
        }
    }

    private static String stringField(Object obj, String name) {
        try {
            Object v = XposedHelpers.getObjectField(obj, name);
            return v == null ? "" : String.valueOf(v);
        }
        catch (Throwable ignored) {
            return "";
        }
    }

    private static Boolean boolField(Object obj, String name) {
        try {
            Object v = XposedHelpers.getObjectField(obj, name);
            return v instanceof Boolean ? (Boolean) v : null;
        }
        catch (Throwable ignored) {
            return null;
        }
    }

    // ================= 状态 =================

    private static JSONObject loadState(String selfId) {
        JSONObject state = new JSONObject();
        try {
            String body = FileUtil.readFromFile(FileUtil.getFriendAddStateFile());
            if (!StringUtil.isEmpty(body)) {
                state = new JSONObject(body);
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "loadState err");
            Log.printStackTrace(TAG, t);
        }
        if (!selfId.equals(state.optString(STATE_UID, selfId))) {
            state = new JSONObject();
            try {
                state.put(STATE_UID, selfId);
            }
            catch (Throwable ignored) {
            }
        }
        return state;
    }

    private static void saveState(JSONObject state) {
        try {
            FileUtil.write2File(state.toString(), FileUtil.getFriendAddStateFile());
        }
        catch (Throwable t) {
            Log.error(TAG, "saveState err");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 清掉「下一次可以加好友」的时间门槛。
     * 用户手动点「强制执行」时调用，正常情况下会被这个门槛挡住。
     */
    public static void clearIntervalGate() {
        try {
            String selfId = UserIdMap.getCurrentUid();
            if (StringUtil.isEmpty(selfId)) {
                return;
            }
            JSONObject state = loadState(selfId);
            if (state.has(STATE_NEXT_AT)) {
                state.remove(STATE_NEXT_AT);
                saveState(state);
                Log.record("自动加友⏱强制执行：已清除加好友间隔门槛");
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "clearIntervalGate err");
            Log.printStackTrace(TAG, t);
        }
    }

    private static void saveCandidates(List<Candidate> candidates) {
        try {
            JSONArray array = new JSONArray();
            long now = System.currentTimeMillis();
            for (Candidate c : candidates) {
                JSONObject item = new JSONObject();
                item.put("userId", c.userId);
                item.put("name", c.displayName);
                item.put("source", c.sourceLabel);
                item.put("time", now);
                array.put(item);
            }
            JSONObject root = new JSONObject();
            root.put("time", now);
            root.put("count", candidates.size());
            root.put(STATE_ADDED, array);
            File file = FileUtil.getFriendAddCandidatesFile();
            FileUtil.write2File(root.toString(), file);
        }
        catch (Throwable t) {
            Log.error(TAG, "saveCandidates err");
            Log.printStackTrace(TAG, t);
        }
    }

    private static Set<String> loadStringSet(JSONArray array) {
        Set<String> set = new LinkedHashSet<>();
        if (array == null) {
            return set;
        }
        for (int i = 0; i < array.length(); i++) {
            String id = array.optString(i, "");
            if (!StringUtil.isEmpty(id)) {
                set.add(id);
            }
        }
        return set;
    }

    private static JSONArray toJsonArray(Set<String> set) {
        JSONArray array = new JSONArray();
        for (String id : set) {
            array.put(id);
        }
        return array;
    }

    /** 读取"最近试过的人"（userId → 毫秒时间戳），顺手清掉超过保留期的记录。 */
    private static Map<String, Long> loadTried(JSONObject obj) {
        Map<String, Long> map = new LinkedHashMap<>();
        if (obj == null) {
            return map;
        }
        long now = System.currentTimeMillis();
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String uid = keys.next();
            long ts = obj.optLong(uid, 0L);
            if (StringUtil.isEmpty(uid) || ts <= 0 || !withinKeepDays(ts, now)) {
                continue;
            }
            map.put(uid, ts);
        }
        return map;
    }

    private static void saveTried(JSONObject state, Map<String, Long> tried) {
        try {
            JSONObject obj = new JSONObject();
            long now = System.currentTimeMillis();
            int keep = 0;
            for (Map.Entry<String, Long> e : tried.entrySet()) {
                if (!withinKeepDays(e.getValue(), now)) {
                    continue;
                }
                obj.put(e.getKey(), e.getValue());
                if (++keep >= 2000) {
                    break;
                }
            }
            state.put(STATE_TRIED, obj);
        }
        catch (Throwable t) {
            Log.error(TAG, "saveTried err");
            Log.printStackTrace(TAG, t);
        }
    }

    private static boolean withinKeepDays(long triedAtMs, long nowMs) {
        if (triedAtMs <= 0 || nowMs < triedAtMs) {
            return false;
        }
        return nowMs - triedAtMs <= TRIED_KEEP_DAYS * 86400_000L;
    }

    private static final class Candidate {
        String userId;
        String displayName;
        String sourceLabel;
        String alipayAccount;
        // 资料类字段：known=false 表示没拿到数据，过滤时放行
        boolean avatarKnown;
        String avatar;
        boolean realNameKnown;
        boolean realNameVerified;
    }

    private static final class AddResult {
        final boolean ok;
        final boolean softFail;
        final String desc;

        private AddResult(boolean ok, boolean softFail, String desc) {
            this.ok = ok;
            this.softFail = softFail;
            this.desc = desc;
        }

        static AddResult ok(String desc) {
            return new AddResult(true, false, desc);
        }

        static AddResult fail(String desc) {
            return new AddResult(false, false, desc);
        }

        /** 对方侧限流类失败：跳过这个人，不算本账号失败次数。 */
        static AddResult softFail(String desc) {
            return new AddResult(false, true, desc);
        }

        String describe() {
            return desc;
        }
    }
}
