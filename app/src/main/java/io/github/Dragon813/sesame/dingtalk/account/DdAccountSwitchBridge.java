package io.github.Dragon813.sesame.dingtalk.account;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.dingtalk.config.DdConfigV2;
import io.github.Dragon813.sesame.dingtalk.entry.DdHostEntry;
import io.github.Dragon813.sesame.dingtalk.host.DdCapture;
import io.github.Dragon813.sesame.dingtalk.host.DdHostAdapter;
import io.github.Dragon813.sesame.dingtalk.log.DdRecord;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.StringUtil;

/**
 * 钉钉账号读取与切号桥接层。
 *
 * <p>基于抓包确认的钉钉原生切号链路：
 * {@code SwitchAccountActivity} -> presenter({@code com.alibaba.android.user.login.change.a})
 * -> {@code getViewModels()} 读取已保存的 {@code LoginRecordObject} 列表
 * -> {@code switchAccount(LoginRecordObject)} 登出旧账号并用新账号凭证登录、重启钉钉进程。</p>
 */
public final class DdAccountSwitchBridge {

    private static final String TAG = "自动切号";
    private static final String MODULE_PACKAGE = "io.github.Dragon813.sesame";

    private static final String SWITCH_ACTIVITY_CLASS =
            "com.alibaba.android.user.login.change.SwitchAccountActivity";
    private static final String SWITCH_PRESENTER_CLASS =
            "com.alibaba.android.user.login.change.a";
    private static final String SWITCH_URL = "https://qr.dingtalk.com/switch_account.html";

    public static final String EXTRA_AUTO_SWITCH_UID = "sesame_dd_auto_switch_uid";
    public static final String EXTRA_SYNC_ONLY = "sesame_dd_sync_only";

    private static final long PENDING_TIMEOUT_MILLIS = 30_000L;

    private static volatile boolean installed;
    private static ClassLoader classLoader;
    private static Context appContext;
    private static DdHostAdapter hostAdapter;

    private static volatile String pendingSwitchUid;
    private static volatile long pendingSwitchAt;
    private static volatile boolean pendingSyncOnly;
    private static volatile WeakReference<Activity> lastActivityRef;

    private DdAccountSwitchBridge() {
    }

    public static synchronized void install(ClassLoader loader, Context context, DdHostAdapter adapter) {
        if (installed || loader == null) {
            return;
        }
        installed = true;
        classLoader = loader;
        appContext = context;
        hostAdapter = adapter;
        hookSwitchAccountActivity();
    }

    private static void hookSwitchAccountActivity() {
        Class<?> actClass = XposedHelpers.findClassIfExists(SWITCH_ACTIVITY_CLASS, classLoader);
        if (actClass == null) {
            DdRuntime.log(TAG, "未找到 " + SWITCH_ACTIVITY_CLASS + "，切号桥接未挂载");
            return;
        }
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof Activity)) {
                        return;
                    }
                    Activity activity = (Activity) param.thisObject;
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        lastActivityRef = new WeakReference<>(activity);
                    }
                    if (!SWITCH_ACTIVITY_CLASS.equals(activity.getClass().getName())) {
                        return;
                    }
                    onSwitchActivityResumed(activity);
                }
            });
            DdRuntime.log(TAG, "已挂载 SwitchAccountActivity 切号桥接");
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.log(TAG, "挂载 SwitchAccountActivity 失败: " + t);
        }
    }

    private static void onSwitchActivityResumed(Activity activity) {
        Intent intent = activity.getIntent();
        // 用户进入切号页后开启手动抓包窗口, 页面上的账号服务调用才写入 debug 日志
        DdCapture.beginManualCapture();
        String targetUid = intent == null ? null : intent.getStringExtra(EXTRA_AUTO_SWITCH_UID);
        boolean syncOnly = intent != null && intent.getBooleanExtra(EXTRA_SYNC_ONLY, false);
        long now = System.currentTimeMillis();
        if (StringUtil.isEmpty(targetUid) && !StringUtil.isEmpty(pendingSwitchUid)
                && now - pendingSwitchAt <= PENDING_TIMEOUT_MILLIS) {
            targetUid = pendingSwitchUid;
        }
        if (!syncOnly && pendingSyncOnly && now - pendingSwitchAt <= PENDING_TIMEOUT_MILLIS) {
            syncOnly = true;
        }
        final String finalTargetUid = targetUid;
        final boolean finalSyncOnly = syncOnly;
        if (StringUtil.isEmpty(finalTargetUid) && !finalSyncOnly) {
            // 用户手动打开切号页：仍同步一次账号列表，不自动切
        } else {
            // 立即消费 pending，避免连续 onResume 重复触发
            clearPending();
            if (intent != null) {
                intent.removeExtra(EXTRA_AUTO_SWITCH_UID);
                intent.removeExtra(EXTRA_SYNC_ONLY);
            }
        }
        final Handler handler = new Handler(Looper.getMainLooper());
        // SwitchAccountActivity.reloadRecordList() 可能异步刷新，分阶段轮询直到拿到 ViewModels
        pollAndAct(activity, handler, finalTargetUid, finalSyncOnly, 0);
    }

    private static void pollAndAct(Activity activity, Handler handler,
                                   String targetUid, boolean syncOnly, int attempt) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        long delay = attempt == 0 ? 350L : 500L;
        handler.postDelayed(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            try {
                Object presenter = findPresenter(activity);
                if (presenter == null) {
                    if (attempt < 8) {
                        pollAndAct(activity, handler, targetUid, syncOnly, attempt + 1);
                    } else {
                        DdRuntime.log(TAG, "未在 SwitchAccountActivity 中找到 presenter");
                        finishIfAutomated(activity, targetUid, syncOnly);
                    }
                    return;
                }
                List<RecordEntry> records = readRecordsFromPresenter(presenter);
                if (records.isEmpty() && attempt < 8) {
                    pollAndAct(activity, handler, targetUid, syncOnly, attempt + 1);
                    return;
                }
                if (!records.isEmpty()) {
                    List<DdAccountSwitchConfig.Account> accounts = new ArrayList<>();
                    for (RecordEntry entry : records) {
                        accounts.add(new DdAccountSwitchConfig.Account(
                                entry.uid, entry.mobile, entry.name));
                    }
                    DdAccountSwitchConfig.mergeHostAccounts(accounts, true);
                    notifyAccountsUpdated();
                    DdRuntime.log(TAG, "已从 SwitchAccountActivity 同步 " + accounts.size() + " 个钉钉账号");
                }
                if (syncOnly && StringUtil.isEmpty(targetUid)) {
                    pendingSyncOnly = false;
                    activity.finish();
                    return;
                }
                if (!StringUtil.isEmpty(targetUid)) {
                    RecordEntry matched = null;
                    for (RecordEntry entry : records) {
                        if (targetUid.equals(entry.uid)) {
                            matched = entry;
                            break;
                        }
                    }
                    clearPending();
                    if (matched == null) {
                        DdRuntime.log(TAG, "切号列表中未找到目标账号 uid=" + targetUid + "，取消自动切号");
                        DdRecord.record("自动切号", "钉钉切号列表中未找到目标账号(" + targetUid + ")");
                        activity.finish();
                        return;
                    }
                    boolean invoked = invokeSwitchAccount(presenter, matched.loginRecord);
                    if (invoked) {
                        DdRuntime.log(TAG, "已调用原生 switchAccount -> " + matched.uid
                                + "(" + matched.name + ")");
                        DdRecord.record("自动切号", "已触发钉钉切换账号 -> "
                                + (StringUtil.isEmpty(matched.name) ? matched.uid : matched.name));
                    } else {
                        DdRuntime.log(TAG, "调用 switchAccount 失败 uid=" + targetUid);
                        DdRecord.record("自动切号", "触发钉钉切换账号失败(" + targetUid + ")");
                        activity.finish();
                    }
                }
            } catch (Throwable t) {
                Log.printStackTrace(t);
                DdRuntime.log(TAG, "处理 SwitchAccountActivity 异常: " + t);
                finishIfAutomated(activity, targetUid, syncOnly);
            }
        }, delay);
    }

    private static void finishIfAutomated(Activity activity, String targetUid, boolean syncOnly) {
        if (!StringUtil.isEmpty(targetUid) || syncOnly) {
            clearPending();
            try {
                activity.finish();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void clearPending() {
        pendingSwitchUid = null;
        pendingSyncOnly = false;
        pendingSwitchAt = 0L;
    }

    /** 读取当前登录钉钉账号 uid（字符串），失败返回空串。 */
    public static String currentUid() {
        try {
            if (hostAdapter != null) {
                long uid = hostAdapter.getSelfUid();
                if (uid > 0L) {
                    return String.valueOf(uid);
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            JSONObject account = DdAccount.load();
            long uid = account.optLong("uid", 0L);
            if (uid > 0L) {
                return String.valueOf(uid);
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /**
     * 后台同步本地已知钉钉账号（当前登录账号 + 已有配置文件的账号），不拉起页面。
     */
    public static void syncKnownAccountsSilently() {
        try {
            LinkedHashMap<String, DdAccountSwitchConfig.Account> map = new LinkedHashMap<>();
            JSONObject current = DdAccount.load();
            long curUid = current.optLong("uid", 0L);
            String curNick = current.optString("nick", "");
            if (curUid > 0L) {
                String uidStr = String.valueOf(curUid);
                map.put(uidStr, new DdAccountSwitchConfig.Account(uidStr, null, curNick));
            }
            Map<String, DdConfigV2> profiles = DdConfigV2.listProfiles();
            for (Map.Entry<String, DdConfigV2> entry : profiles.entrySet()) {
                DdConfigV2 profile = entry.getValue();
                long uid = profile != null ? profile.getAccountUid() : 0L;
                String uidStr = uid > 0L ? String.valueOf(uid) : entry.getKey();
                if (!DdAccountSwitchConfig.isValidUid(uidStr) || map.containsKey(uidStr)) {
                    continue;
                }
                String nick = "";
                if (hostAdapter != null) {
                    try {
                        nick = hostAdapter.getNickByUid(Long.parseLong(uidStr));
                    } catch (Throwable ignored) {
                    }
                }
                map.put(uidStr, new DdAccountSwitchConfig.Account(uidStr, null, nick));
            }
            if (!map.isEmpty()) {
                DdAccountSwitchConfig.mergeHostAccounts(new ArrayList<>(map.values()), false);
                notifyAccountsUpdated();
            }
        } catch (Throwable t) {
            DdRuntime.log(TAG, "静默同步账号失败: " + t);
        }
    }

    /**
     * 仅后台无界面同步账号, 任何情况下都不拉起切换账号页。
     * 用于进程启动等自动场景, 避免打扰正在使用手机的用户。
     */
    public static boolean requestHeadlessSync() {
        return appContext != null && tryHeadlessSyncOrSwitch(null);
    }

    /**
     * 优先在后台无界面同步全部已保存登录账号；失败时再降级拉起钉钉切换账号页。
     */
    public static boolean requestSyncFromSwitchPage() {
        if (appContext == null) {
            return false;
        }
        DdCapture.beginModuleCapture();
        if (tryHeadlessSyncOrSwitch(null)) {
            return true;
        }
        pendingSwitchUid = null;
        pendingSyncOnly = true;
        pendingSwitchAt = System.currentTimeMillis();
        return launchSwitchActivity(null, true);
    }

    /**
     * 发起切号：优先后台直接实例化 com.alibaba.android.user.login.change.a 调用 switchAccount（无需前台）；
     * 若后台构造/读取失败，再降级拉起 SwitchAccountActivity。
     */
    /** 宿主切号调用的最大等待时间: 超时不判失败, 由调用方复核实际账号（参照支付宝侧） */
    private static final long SWITCH_CALL_TIMEOUT_MILLIS = 25_000L;

    /** 上一次切号调用是否仍在执行，未结束时不再发起新的切号，避免重复触发宿主切换。 */
    private static final AtomicBoolean switchCallInFlight = new AtomicBoolean();

    private static final ExecutorService SWITCH_CALL_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "DdAccountSwitchCall");
        thread.setDaemon(true);
        return thread;
    });

    /** 上一次切号是否因调用超时放弃等待; 宿主调用本身可能仍在执行。 */
    private static volatile boolean switchTimedOut;

    public static boolean isSwitchCallInFlight() {
        return switchCallInFlight.get();
    }

    public static boolean isSwitchTimedOut() {
        return switchTimedOut;
    }

    public static boolean switchTo(String targetUid) {
        if (switchCallInFlight.get()) {
            Log.i(TAG, "上一次切号调用尚未结束，本次跳过");
            return false;
        }
        switchTimedOut = false;
        long begin = System.currentTimeMillis();
        Future<Boolean> future = SWITCH_CALL_EXECUTOR.submit(() -> {
            switchCallInFlight.set(true);
            try {
                return switchToInternal(targetUid);
            } finally {
                switchCallInFlight.set(false);
                Log.i(TAG, "切号调用结束，耗时 " + (System.currentTimeMillis() - begin) + "ms");
            }
        });
        try {
            return future.get(SWITCH_CALL_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // 只放弃等待, 不假定宿主已失败: 调用方用 currentUid() 复核实际登录账号
            switchTimedOut = true;
            future.cancel(true);
            Log.i(TAG, "切号调用超时(" + SWITCH_CALL_TIMEOUT_MILLIS + "ms), 转为复核当前账号");
            return false;
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.log(TAG, "切号调用异常: " + t);
            return false;
        }
    }

    private static boolean switchToInternal(String targetUid) {
        if (!DdAccountSwitchConfig.isValidUid(targetUid)) {
            DdRuntime.log(TAG, "无效目标 uid: " + targetUid);
            return false;
        }
        if (appContext == null) {
            DdRuntime.log(TAG, "appContext 为空，无法发起切号");
            return false;
        }
        DdCapture.beginModuleCapture();
        if (tryHeadlessSyncOrSwitch(targetUid)) {
            return true;
        }
        // 已知账号不足 2 个时切换页里也没有可切换的目标, 不再拉起页面
        if (DdAccountSwitchConfig.getAccountSwitchAccounts().size() < 2) {
            DdRuntime.log(TAG, "已知钉钉账号不足 2 个, 跳过切号: " + targetUid);
            return false;
        }
        DdRuntime.log(TAG, "后台无界面切号不可用，降级拉起 SwitchAccountActivity");
        pendingSwitchUid = targetUid;
        pendingSyncOnly = false;
        pendingSwitchAt = System.currentTimeMillis();
        return launchSwitchActivity(targetUid, false);
    }

    /**
     * 后台无界面模式：用动态 Proxy 模拟 View 接口构造 com.alibaba.android.user.login.change.a，
     * 直接读取已保存账号列表并在需要时调用 switchAccount(LoginRecordObject)。
     */
    private static boolean tryHeadlessSyncOrSwitch(String targetUid) {
        try {
            Object presenter = createHeadlessPresenter();
            if (presenter == null) {
                return false;
            }
            // j() 直接返回 List<LoginRecordObject>; 若为空再调用 getLoginRecordList() 异步填充 getViewModels()
            List<RecordEntry> records = readRecordsViaMethodJ(presenter);
            if (records.isEmpty()) {
                triggerPresenterLoadOnMain(presenter);
                records = readRecordsFromPresenter(presenter);
                for (int i = 0; i < 8 && records.isEmpty(); i++) {
                    try {
                        Thread.sleep(250L);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    records = readRecordsFromPresenter(presenter);
                }
            }
            if (records.isEmpty()) {
                DdRuntime.log(TAG, "后台 presenter 未读取到已保存账号列表");
                return false;
            }
            List<DdAccountSwitchConfig.Account> accounts = new ArrayList<>();
            for (RecordEntry entry : records) {
                accounts.add(new DdAccountSwitchConfig.Account(entry.uid, entry.mobile, entry.name));
            }
            DdAccountSwitchConfig.mergeHostAccounts(accounts, true);
            notifyAccountsUpdated();
            DdRuntime.log(TAG, "后台无界面同步到 " + accounts.size() + " 个钉钉账号");
            if (StringUtil.isEmpty(targetUid)) {
                return true;
            }
            RecordEntry matched = null;
            for (RecordEntry entry : records) {
                if (targetUid.equals(entry.uid)) {
                    matched = entry;
                    break;
                }
            }
            if (matched == null) {
                DdRuntime.log(TAG, "后台账号列表未找到目标 uid=" + targetUid);
                return false;
            }
            final Object finalPresenter = presenter;
            final RecordEntry finalMatched = matched;
            final boolean[] invoked = new boolean[]{false};
            final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    invoked[0] = invokeSwitchAccount(finalPresenter, finalMatched.loginRecord);
                } finally {
                    latch.countDown();
                }
            });
            latch.await(5, java.util.concurrent.TimeUnit.SECONDS);
            if (invoked[0]) {
                DdRuntime.log(TAG, "后台无界面已调用 switchAccount -> " + finalMatched.uid
                        + "(" + finalMatched.name + ")");
                DdRecord.record("自动切号", "后台已触发钉钉切换账号 -> "
                        + (StringUtil.isEmpty(finalMatched.name) ? finalMatched.uid : finalMatched.name));
                return true;
            }
            return false;
        } catch (Throwable t) {
            DdRuntime.log(TAG, "后台无界面切号异常: " + t);
            return false;
        }
    }

    private static Object createHeadlessPresenter() {
        Class<?> presenterClass = XposedHelpers.findClassIfExists(SWITCH_PRESENTER_CLASS, classLoader);
        if (presenterClass == null) {
            DdRuntime.log(TAG, "未找到后台切号类 " + SWITCH_PRESENTER_CLASS);
            return null;
        }
        Constructor<?>[] ctors = presenterClass.getDeclaredConstructors();
        StringBuilder sigs = new StringBuilder();
        for (Constructor<?> ctor : ctors) {
            if (sigs.length() > 0) {
                sigs.append("; ");
            }
            sigs.append(Arrays.toString(ctor.getParameterTypes()));
        }
        DdRuntime.log(TAG, SWITCH_PRESENTER_CLASS + " 构造签名: " + sigs);
        Activity cachedAct = resolveHostActivity();
        for (Constructor<?> ctor : ctors) {
            Class<?>[] paramTypes = ctor.getParameterTypes();
            Object[] args = new Object[paramTypes.length];
            boolean canBuild = true;
            for (int i = 0; i < paramTypes.length; i++) {
                Class<?> pt = paramTypes[i];
                if (pt.isInterface()) {
                    args[i] = createDummyViewProxy(pt);
                } else if (Activity.class.isAssignableFrom(pt)) {
                    if (cachedAct != null && pt.isInstance(cachedAct)) {
                        args[i] = cachedAct;
                    } else if (pt == Activity.class) {
                        args[i] = cachedAct;
                    } else {
                        canBuild = false;
                        break;
                    }
                } else if (Context.class.isAssignableFrom(pt)) {
                    args[i] = cachedAct != null ? cachedAct : appContext;
                } else if (!pt.isPrimitive()) {
                    args[i] = null;
                } else {
                    canBuild = false;
                    break;
                }
            }
            if (!canBuild) {
                continue;
            }
            try {
                ctor.setAccessible(true);
                Object instance = ctor.newInstance(args);
                if (instance != null) {
                    DdRuntime.log(TAG, "后台成功构造 " + SWITCH_PRESENTER_CLASS
                            + " (activity=" + (cachedAct != null ? cachedAct.getClass().getSimpleName() : "null") + ")");
                    return instance;
                }
            } catch (Throwable t) {
                Throwable cause = t instanceof java.lang.reflect.InvocationTargetException
                        && t.getCause() != null ? t.getCause() : t;
                DdRuntime.log(TAG, "构造 " + SWITCH_PRESENTER_CLASS + " 失败("
                        + Arrays.toString(paramTypes) + "): " + cause);
            }
        }
        return null;
    }

    /**
     * 供授权续绑等后台流程复用宿主 Activity; 获取规则见 {@link #resolveHostActivity()}。
     */
    static Activity hostActivity() {
        try {
            return resolveHostActivity();
        } catch (Throwable t) {
            DdRuntime.log(TAG, "获取宿主 Activity 失败: " + t);
            return null;
        }
    }

    private static Activity resolveHostActivity() {
        Activity cached = lastActivityRef != null ? lastActivityRef.get() : null;
        if (cached != null && !cached.isFinishing() && !cached.isDestroyed()) {
            return cached;
        }
        Activity fromThread = findActivityFromActivityThread();
        if (fromThread != null) {
            lastActivityRef = new WeakReference<>(fromThread);
            return fromThread;
        }
        if (appContext == null) {
            return null;
        }
        final Activity[] holder = new Activity[1];
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        Runnable createTask = () -> {
            try {
                holder[0] = new HeadlessHostActivity(appContext);
            } catch (Throwable t) {
                DdRuntime.log(TAG, "创建 HeadlessHostActivity 失败: " + t);
            } finally {
                latch.countDown();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            createTask.run();
        } else {
            new Handler(Looper.getMainLooper()).post(createTask);
            try {
                latch.await(3, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return holder[0];
    }

    private static Activity findActivityFromActivityThread() {
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Object at = atClass.getMethod("currentActivityThread").invoke(null);
            if (at == null) {
                return null;
            }
            Field f = atClass.getDeclaredField("mActivities");
            f.setAccessible(true);
            Object mapObj = f.get(at);
            if (!(mapObj instanceof Map)) {
                return null;
            }
            for (Object record : ((Map<?, ?>) mapObj).values()) {
                if (record == null) {
                    continue;
                }
                Field af = record.getClass().getDeclaredField("activity");
                af.setAccessible(true);
                Object act = af.get(record);
                if (act instanceof Activity) {
                    Activity a = (Activity) act;
                    if (!a.isFinishing() && !a.isDestroyed()) {
                        return a;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 绑定了宿主 appContext 的轻量后台 Activity 替身，供钉钉纯后台重启后连续切号使用。 */
    private static final class HeadlessHostActivity extends Activity {
        private final Context hostCtx;
        private final Handler mainHandler = new Handler(Looper.getMainLooper());
        private final Intent dummyIntent = new Intent();

        HeadlessHostActivity(Context ctx) {
            this.hostCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            attachBaseContext(this.hostCtx);
            try {
                Field appField = Activity.class.getDeclaredField("mApplication");
                appField.setAccessible(true);
                if (this.hostCtx instanceof Application) {
                    appField.set(this, this.hostCtx);
                }
            } catch (Throwable ignored) {
            }
            try {
                Field uiThreadField = Activity.class.getDeclaredField("mUiThread");
                uiThreadField.setAccessible(true);
                uiThreadField.set(this, Looper.getMainLooper().getThread());
            } catch (Throwable ignored) {
            }
            try {
                Field handlerField = Activity.class.getDeclaredField("mHandler");
                handlerField.setAccessible(true);
                handlerField.set(this, mainHandler);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public Context getApplicationContext() {
            return hostCtx;
        }

        @Override
        public Intent getIntent() {
            return dummyIntent;
        }

        @Override
        public boolean isFinishing() {
            return false;
        }

        @Override
        public boolean isDestroyed() {
            return false;
        }

        @Override
        public void finish() {
        }

        @Override
        public void startActivity(Intent intent) {
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                hostCtx.startActivity(intent);
            }
        }

        @Override
        public void startActivity(Intent intent, Bundle options) {
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                hostCtx.startActivity(intent, options);
            }
        }
    }

    private static Object createDummyViewProxy(Class<?> iface) {
        ClassLoader cl = iface.getClassLoader() != null ? iface.getClassLoader() : classLoader;
        return Proxy.newProxyInstance(cl, new Class<?>[]{iface}, (proxy, method, args) -> {
            String name = method.getName();
            if ("isActive".equals(name) || "isAlive".equals(name)) {
                return Boolean.TRUE;
            }
            if ("toString".equals(name)) {
                return "SesameHeadlessSwitchView";
            }
            if ("hashCode".equals(name)) {
                return System.identityHashCode(proxy);
            }
            if ("equals".equals(name)) {
                return proxy == (args != null && args.length > 0 ? args[0] : null);
            }
            Class<?> ret = method.getReturnType();
            if (ret == boolean.class) {
                return Boolean.FALSE;
            }
            if (ret == int.class) {
                return 0;
            }
            if (ret == long.class) {
                return 0L;
            }
            if (ret == float.class) {
                return 0f;
            }
            if (ret == double.class) {
                return 0d;
            }
            if (ret == byte.class) {
                return (byte) 0;
            }
            if (ret == short.class) {
                return (short) 0;
            }
            if (ret == char.class) {
                return (char) 0;
            }
            return null;
        });
    }

    private static List<RecordEntry> readRecordsViaMethodJ(Object presenter) {
        List<RecordEntry> result = new ArrayList<>();
        try {
            Method jMethod = presenter.getClass().getDeclaredMethod("j");
            jMethod.setAccessible(true);
            Object raw = jMethod.invoke(presenter);
            if (raw instanceof Collection) {
                for (Object item : (Collection<?>) raw) {
                    if (item == null) {
                        continue;
                    }
                    Object record = extractLoginRecord(item);
                    if (record == null) {
                        record = item;
                    }
                    RecordEntry entry = parseRecord(record, item);
                    if (entry != null && DdAccountSwitchConfig.isValidUid(entry.uid)) {
                        result.add(entry);
                    }
                }
            }
        } catch (Throwable t) {
            DdRuntime.log(TAG, "调用 presenter.j() 失败: " + t);
        }
        return result;
    }

    private static void triggerPresenterLoadOnMain(Object presenter) {
        if (presenter == null) {
            return;
        }
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                invokeNoArgIfPresent(presenter, "getLoginRecordList");
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(3, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void invokeNoArgIfPresent(Object target, String methodName) {
        if (target == null) {
            return;
        }
        try {
            Method m = target.getClass().getDeclaredMethod(methodName);
            if (Modifier.isStatic(m.getModifiers())) {
                return;
            }
            m.setAccessible(true);
            m.invoke(target);
        } catch (Throwable ignored) {
        }
    }

    private static boolean launchSwitchActivity(String targetUid, boolean syncOnly) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(SWITCH_URL));
            intent.setComponent(new ComponentName(DdHostEntry.PACKAGE_NAME, SWITCH_ACTIVITY_CLASS));
            intent.putExtra("intent_key_source_from", "source_setting");
            intent.putExtra("baseSubDomain", "standard");
            if (!StringUtil.isEmpty(targetUid)) {
                intent.putExtra(EXTRA_AUTO_SWITCH_UID, targetUid);
            }
            if (syncOnly) {
                intent.putExtra(EXTRA_SYNC_ONLY, true);
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    appContext.startActivity(intent);
                } catch (Throwable t) {
                    Log.printStackTrace(t);
                    DdRuntime.log(TAG, "启动 SwitchAccountActivity 失败: " + t);
                }
            });
            return true;
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.log(TAG, "构造切号 Intent 失败: " + t);
            return false;
        }
    }

    private static Object findPresenter(Activity activity) {
        for (Class<?> cls = activity.getClass(); cls != null && cls != Object.class;
                cls = cls.getSuperclass()) {
            for (Field field : cls.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(activity);
                    if (value != null && hasSwitchAccountMethod(value.getClass())) {
                        return value;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static boolean hasSwitchAccountMethod(Class<?> clazz) {
        for (Method m : clazz.getDeclaredMethods()) {
            if ("switchAccount".equals(m.getName()) && m.getParameterTypes().length == 1) {
                return true;
            }
        }
        return false;
    }

    private static boolean invokeSwitchAccount(Object presenter, Object loginRecord) {
        if (presenter == null || loginRecord == null) {
            return false;
        }
        for (Method m : presenter.getClass().getDeclaredMethods()) {
            if (!"switchAccount".equals(m.getName()) || m.getParameterTypes().length != 1) {
                continue;
            }
            if (!m.getParameterTypes()[0].isInstance(loginRecord)) {
                continue;
            }
            try {
                m.setAccessible(true);
                m.invoke(presenter, loginRecord);
                return true;
            } catch (Throwable t) {
                Log.printStackTrace(t);
                DdRuntime.log(TAG, "反射调用 switchAccount 异常: " + t);
                return false;
            }
        }
        return false;
    }

    private static List<RecordEntry> readRecordsFromPresenter(Object presenter) {
        List<RecordEntry> result = new ArrayList<>();
        try {
            Method getViewModels = null;
            for (Method m : presenter.getClass().getDeclaredMethods()) {
                if ("getViewModels".equals(m.getName()) && m.getParameterTypes().length == 0) {
                    getViewModels = m;
                    break;
                }
            }
            if (getViewModels == null) {
                return result;
            }
            getViewModels.setAccessible(true);
            Object raw = getViewModels.invoke(presenter);
            if (!(raw instanceof Collection)) {
                return result;
            }
            for (Object vm : (Collection<?>) raw) {
                if (vm == null) {
                    continue;
                }
                Object loginRecord = extractLoginRecord(vm);
                if (loginRecord == null) {
                    continue;
                }
                RecordEntry entry = parseRecord(loginRecord, vm);
                if (entry != null && DdAccountSwitchConfig.isValidUid(entry.uid)) {
                    result.add(entry);
                }
            }
        } catch (Throwable t) {
            DdRuntime.log(TAG, "读取 getViewModels 失败: " + t);
        }
        return result;
    }

    private static Object extractLoginRecord(Object vm) {
        if (vm.getClass().getSimpleName().contains("LoginRecord")) {
            return vm;
        }
        for (Class<?> cls = vm.getClass(); cls != null && cls != Object.class;
                cls = cls.getSuperclass()) {
            for (Field field : cls.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(vm);
                    if (value != null && value.getClass().getSimpleName().contains("LoginRecord")) {
                        return value;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static RecordEntry parseRecord(Object record, Object vm) {
        long uid = readLongField(record, "uid", "openId", "userId", "mUid", "mOpenId");
        if (uid <= 0L) {
            uid = readLongField(vm, "uid", "openId", "userId");
        }
        if (uid <= 0L) {
            return null;
        }
        String uidStr = String.valueOf(uid);
        String name = readStringField(record, "nick", "nickName", "name", "displayName", "userName");
        if (StringUtil.isEmpty(name)) {
            name = readStringField(vm, "nick", "nickName", "name", "displayName", "title");
        }
        if (StringUtil.isEmpty(name) && hostAdapter != null) {
            try {
                name = hostAdapter.getNickByUid(uid);
            } catch (Throwable ignored) {
            }
        }
        String mobile = readStringField(record, "mobile", "phone", "phoneNumber", "account", "loginId");
        if (StringUtil.isEmpty(mobile)) {
            mobile = readStringField(vm, "mobile", "phone", "subTitle", "desc");
        }
        return new RecordEntry(uidStr, name == null ? "" : name, mobile == null ? "" : mobile, record);
    }

    private static long readLongField(Object target, String... names) {
        if (target == null) {
            return 0L;
        }
        for (String name : names) {
            Object val = findFieldValue(target, name);
            if (val instanceof Number) {
                long n = ((Number) val).longValue();
                if (n > 0L) {
                    return n;
                }
            } else if (val instanceof String) {
                try {
                    long n = Long.parseLong(((String) val).trim());
                    if (n > 0L) {
                        return n;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return 0L;
    }

    private static String readStringField(Object target, String... names) {
        if (target == null) {
            return "";
        }
        for (String name : names) {
            Object val = findFieldValue(target, name);
            if (val instanceof String && !((String) val).trim().isEmpty()) {
                return ((String) val).trim();
            }
        }
        return "";
    }

    private static Object findFieldValue(Object target, String fieldName) {
        for (Class<?> cls = target.getClass(); cls != null && cls != Object.class;
                cls = cls.getSuperclass()) {
            try {
                Field f = cls.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException ignored) {
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private static void notifyAccountsUpdated() {
        try {
            if (appContext == null) {
                return;
            }
            Intent intent = new Intent(DdHostEntry.ACTION_SWITCH_ACCOUNTS_UPDATED);
            intent.setPackage(MODULE_PACKAGE);
            appContext.sendBroadcast(intent);
        } catch (Throwable ignored) {
        }
    }

    private static final class RecordEntry {
        final String uid;
        final String name;
        final String mobile;
        final Object loginRecord;

        RecordEntry(String uid, String name, String mobile, Object loginRecord) {
            this.uid = uid;
            this.name = name;
            this.mobile = mobile;
            this.loginRecord = loginRecord;
        }
    }
}
