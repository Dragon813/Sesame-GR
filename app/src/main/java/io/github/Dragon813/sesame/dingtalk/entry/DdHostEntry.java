package io.github.Dragon813.sesame.dingtalk.entry;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.AndroidAppHelper;
import android.app.Application;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import io.github.Dragon813.sesame.dingtalk.account.DdAccount;
import io.github.Dragon813.sesame.dingtalk.account.DdAccountSwitchBridge;
import io.github.Dragon813.sesame.dingtalk.account.DdAccountSwitchConfig;
import io.github.Dragon813.sesame.dingtalk.account.DdAccountSwitchController;
import io.github.Dragon813.sesame.dingtalk.account.DdAlipayAuth;
import io.github.Dragon813.sesame.dingtalk.cache.DdAvatarCache;
import io.github.Dragon813.sesame.dingtalk.cache.DdGroupCache;
import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.dingtalk.config.DdConfigV2;
import io.github.Dragon813.sesame.dingtalk.emotion.DdEmotionJournal;
import io.github.Dragon813.sesame.dingtalk.emotion.DdEmotionObserver;
import io.github.Dragon813.sesame.dingtalk.emotion.DdEmotionTiers;
import io.github.Dragon813.sesame.dingtalk.host.DdCapture;
import io.github.Dragon813.sesame.dingtalk.host.DdHostAdapter;
import io.github.Dragon813.sesame.dingtalk.host.DdVersionProfile;
import io.github.Dragon813.sesame.dingtalk.log.DdRecord;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.dingtalk.task.DdLwpClient;
import io.github.Dragon813.sesame.dingtalk.task.DdTaskRunner;
import io.github.Dragon813.sesame.dingtalk.water.DdWaterFeedSync;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.PermissionUtil;
import io.github.Dragon813.sesame.util.StringUtil;

/**
 * 钉钉进程入口: 版本识别、配置加载、广播指令与定时调度。
 */
public class DdHostEntry {

    public static final String PACKAGE_NAME = "com.alibaba.android.rimet";

    public static final String ACTION_RELOAD = PACKAGE_NAME + ".sesame.dd.reload";

    public static final String ACTION_RUN = PACKAGE_NAME + ".sesame.dd.run";

    public static final String ACTION_ALARM = PACKAGE_NAME + ".sesame.dd.alarm";

    /** 设置页请求刷新群列表 */
    public static final String ACTION_QUERY_GROUPS = PACKAGE_NAME + ".sesame.dd.query.groups";

    /** 设置页请求刷新群成员 */
    public static final String ACTION_QUERY_MEMBERS = PACKAGE_NAME + ".sesame.dd.query.members";

    /** 群成员缓存已写入, 通知设置页立即刷新(不再依赖固定延时) */
    public static final String ACTION_MEMBERS_UPDATED = PACKAGE_NAME + ".sesame.dd.members.updated";

    /** 设置页请求查询某群当日浇水榜 */
    public static final String ACTION_QUERY_WATER_RANK = PACKAGE_NAME + ".sesame.dd.query.water.rank";

    public static final String ACTION_WATER_RANK_UPDATED = PACKAGE_NAME + ".sesame.dd.water.rank.updated";

    /** 设置页请求按页查询公益林浇水时间明细 */
    public static final String ACTION_QUERY_WATER_FEED = PACKAGE_NAME + ".sesame.dd.query.water.feed";

    public static final String ACTION_WATER_FEED_UPDATED = PACKAGE_NAME + ".sesame.dd.water.feed.updated";

    /** 应贴页补充最新消息，或刷新指定消息的全部贴手与服务端时间。 */
    public static final String ACTION_QUERY_EMOTION_MESSAGES = PACKAGE_NAME + ".sesame.dd.query.emotion.messages";

    public static final String ACTION_EMOTION_MESSAGES_UPDATED = PACKAGE_NAME + ".sesame.dd.emotion.messages.updated";

    /** 设置页请求同步钉钉切号账号列表 */
    public static final String ACTION_QUERY_SWITCH_ACCOUNTS = PACKAGE_NAME + ".sesame.dd.query.switch.accounts";

    /** 钉钉切号账号列表已更新 */
    public static final String ACTION_SWITCH_ACCOUNTS_UPDATED = PACKAGE_NAME + ".sesame.dd.switch.accounts.updated";

    /** 设置页请求对指定群立即发送一次应贴提醒 */
    public static final String ACTION_BE_REMIND_NOW = PACKAGE_NAME + ".sesame.dd.be.remind.now";

    /** 设置页请求批量退群 */
    public static final String ACTION_QUIT_GROUPS = PACKAGE_NAME + ".sesame.dd.quit.groups";

    /** 批量退群结束, 通知设置页刷新 */
    public static final String ACTION_QUIT_GROUPS_DONE = PACKAGE_NAME + ".sesame.dd.quit.groups.done";

    private static final String MODULE_PACKAGE = "io.github.Dragon813.sesame";

    public static final String EXTRA_CID = "cid";

    public static final String EXTRA_EMOTION_MESSAGE_ID = "emotion_message_id";

    public static final String EXTRA_EMOTION_QUERY_SUCCESS = "emotion_query_success";

    /** 待退群的会话 ID 列表 */
    public static final String EXTRA_CIDS = "cids";

    /** 批量退群结果: 成功数 / 跳过数 */
    public static final String EXTRA_QUIT_OK = "quit_ok";

    public static final String EXTRA_QUIT_FAIL = "quit_fail";

    /** 排行查询类型: true=累计总榜, false=日榜 */
    public static final String EXTRA_RANK_TOTAL = "rank_total";

    /** 浇水明细分页请求与响应标识 */
    public static final String EXTRA_WATER_FEED_PAGE = "water_feed_page";

    public static final String EXTRA_WATER_FEED_PAGE_SIZE = "water_feed_page_size";

    public static final String EXTRA_WATER_FEED_REQUEST_ID = "water_feed_request_id";

    public static final String EXTRA_WATER_FEED_LIST = "water_feed_list";

    public static final String EXTRA_WATER_FEED_HAS_MORE = "water_feed_has_more";

    public static final String EXTRA_WATER_FEED_SUCCESS = "water_feed_success";

    public static final String EXTRA_WATER_FEED_ERROR = "water_feed_error";

    /** true=明细已写入按月JSONL, 设置页应重新读取本地仓库。 */
    public static final String EXTRA_WATER_FEED_STORE = "water_feed_store";

    public static final String EXTRA_WATER_FEED_ADDED = "water_feed_added";

    public static final String EXTRA_WATER_FEED_TOTAL = "water_feed_total";

    /** 本次同步从服务器各页实际收到的记录总数。 */
    public static final String EXTRA_WATER_FEED_SERVER_COUNT = "water_feed_server_count";

    public static final String EXTRA_WATER_FEED_INITIAL = "water_feed_initial";

    private static boolean installed;

    /** 每个钉钉主进程只申请一次，避免 onResume 反复弹窗。 */
    private static volatile boolean batteryPermissionRequested;

    private static Context appContext;

    private static ClassLoader hostClassLoader;

    private static DdVersionProfile profile;

    private static DdHostAdapter adapter;

    private static DdLwpClient lwpClient;

    private static DdTaskRunner runner;

    private static BroadcastReceiver receiver;

    private static PendingIntent alarmIntent;

    /** 上一轮执行开始时间; 0 表示本次进程还没执行过, 以当前时间为基准排定 */
    private static long lastRunAt;

    /** 内存中的下一次定时执行时间(毫秒); 用于进程内补偿触发与忽略过期闹钟回调 */
    private static volatile long scheduledTriggerAt;

    /**
     * 宿主 ClassLoader, 供运行时反射访问钉钉类(授权续绑等)。
     */
    public static ClassLoader hostClassLoader() {
        return hostClassLoader;
    }

    /**
     * 在钉钉进程弹一个短提示, 用于长时间批量贴贴时保持前台活跃。
     */
    public static void showToast(String text) {
        try {
            Context context = AndroidAppHelper.currentApplication();
            if (context == null) {
                context = appContext;
            }
            if (context == null) {
                return;
            }
            final Context toastContext = context;
            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    Toast.makeText(toastContext, text, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    public static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        if (installed) {
            return;
        }
        installed = true;
        hostClassLoader = lpparam.classLoader;
        try {
            XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        init((Context) param.args[0]);
                    } catch (Throwable t) {
                        Log.printStackTrace(t);
                        DdRuntime.logThrowable("启动", t);
                    }
                }
            });
            XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    onMainActivityForeground((Activity) param.thisObject);
                }
            });
            DdRuntime.log("启动", "已 hook Application.attach/Activity.onResume, 等待钉钉初始化");
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.logThrowable("启动", t);
        }
    }

    /** 用户打开钉钉主界面后申请，开机广播和保活后台拉起不申请。 */
    private static void onMainActivityForeground(Activity activity) {
        if (appContext == null || profile == null || !profile.supported
                || activity == null || !isMainActivity(activity)) {
            return;
        }
        // 回到钉钉主界面立即比对一次登录账号，切号后不用等 10 秒巡检间隔
        syncAccountIfChanged();
        if (batteryPermissionRequested) {
            return;
        }
        try {
            DdConfig config = loadConfigForCurrentAccount().toRuntimeConfig();
            if (!config.enabled || !config.batteryPerm) {
                return;
            }
            if (PermissionUtil.checkBatteryPermissions(activity, PACKAGE_NAME)) {
                batteryPermissionRequested = true;
                return;
            }
            batteryPermissionRequested = true;
            DdRuntime.log("启动", "主Activity首次进入前台，申请钉钉忽略电池优化白名单: "
                    + activity.getClass().getName());
            if (!PermissionUtil.checkOrRequestBatteryPermissions(activity, PACKAGE_NAME)) {
                showToast("请允许钉钉忽略电池优化");
            }
        } catch (Throwable t) {
            DdRuntime.logThrowable("后台权限", t);
        }
    }

    private static boolean isMainActivity(Activity activity) {
        String name = activity.getClass().getName();
        return "com.alibaba.android.rimet.biz.LaunchHomeActivity".equals(name)
                || "com.alibaba.android.rimet.biz.home.activity.HomeActivity".equals(name);
    }

    /** 保活 Alipay（com.eg.android.AlipayGphone）：按 config_common.json 的开关与间隔检查并尝试拉起。 */
    private static void startKeepAlive() {
        try {
            java.io.File ownHeartbeat =
                    new java.io.File(DdConfig.getBaseDirectory(), "keepalive_heartbeat");
            java.io.File otherHeartbeat =
                    io.github.Dragon813.sesame.util.KeepAliveHelper.getAlipayHeartbeatFile();
            // 支付宝主进程里稳定存在的导出接收器（10.6.20 / 10.8.66 / 12.12.50 均核对过）
            java.util.List<io.github.Dragon813.sesame.util.KeepAliveHelper.WakeTarget> targets =
                    new java.util.ArrayList<>();
            targets.add(new io.github.Dragon813.sesame.util.KeepAliveHelper.WakeTarget(
                    "com.eg.android.AlipayGphone",
                    "com.alipay.mobile.security.widget.receiver.WidgetJSAddReceiver",
                    "com.alipay.widget.js.add"));
            targets.add(new io.github.Dragon813.sesame.util.KeepAliveHelper.WakeTarget(
                    "com.eg.android.AlipayGphone",
                    "com.alipay.android.msp.core.component.CertPayReceiver",
                    "com.alipay.android.app.pay.certpay"));
            io.github.Dragon813.sesame.util.KeepAliveHelper.start(
                    appContext, "com.eg.android.AlipayGphone",
                    ownHeartbeat, otherHeartbeat, targets,
                    new io.github.Dragon813.sesame.util.KeepAliveHelper.Source() {
                        @Override
                        public boolean enabled() {
                            return DdAccountSwitchConfig.isKeepAliveAlipayEnabled();
                        }

                        @Override
                        public int intervalMinutes() {
                            return DdAccountSwitchConfig.getKeepAliveIntervalMinutes();
                        }
                    },
                    message -> DdRecord.record("KeepAlive Alipay", message));
        } catch (Throwable t) {
            DdRecord.record("KeepAlive Alipay", "启动失败: " + t);
        }
    }

    private static synchronized void init(Context context) {
        if (appContext != null || context == null) {
            return;
        }
        // Application.attach 回调时 LoadedApk.mApplication 还未赋值, getApplicationContext()
        // 会返回 null, 必须回退到传入的 Application 本身, 否则版本号/广播/闹钟全部失效。
        Context application = context.getApplicationContext();
        appContext = application != null ? application : context;
        String versionName = "";
        int versionCode = 0;
        try {
            PackageInfo info = appContext.getPackageManager().getPackageInfo(PACKAGE_NAME, 0);
            versionName = info.versionName == null ? "" : info.versionName;
            versionCode = info.versionCode;
        } catch (Throwable t) {
            DdRuntime.log("启动", "读取钉钉版本失败: " + t);
        }
        profile = DdVersionProfile.of(versionName);
        // 先做一次轻量探测, 已知候选命中时后续 hook 就直接用真实发送类
        profile.resolveSender(hostClassLoader);
        adapter = new DdHostAdapter(hostClassLoader, profile);
        lwpClient = new DdLwpClient(hostClassLoader);
        // 任一 LWP 响应提示支付宝授权过期/未绑定时, 先校验「基础」关联配置再自动续绑
        lwpClient.setAuthExpiredListener((path, body, response) -> {
            try {
                DdConfigV2 config = loadConfigForCurrentAccount();
                return DdAlipayAuth.renew(lwpClient, config.toRuntimeConfig(),
                        "LWP 响应提示授权失效: " + path);
            } catch (Throwable t) {
                DdRuntime.logThrowable("授权续绑", t);
                return false;
            }
        });
        runner = new DdTaskRunner(adapter, lwpClient);
        DdCapture.install(hostClassLoader);
        if (profile.emotionSupported) {
            DdCapture.hookSender(profile.senderClass);
        }
        DdEmotionObserver.install(hostClassLoader, adapter, appContext);
        if (profile.emotionSupported) {
            DdEmotionTiers.install(hostClassLoader, profile.senderClass);
        }
        DdAvatarCache.init(hostClassLoader);
        DdAccountLimitHook.install(hostClassLoader);
        // 保活第三道防线: 宿主内伪装前台状态, 类不存在的版本只跳过对应项
        DdKeepAliveHook.install(hostClassLoader);
        DdAccountSwitchBridge.install(hostClassLoader, appContext, adapter);
        DdAccountSwitchController.configure(new DdAccountSwitchController.Host() {
            @Override
            public String currentUid() {
                return DdAccountSwitchBridge.currentUid();
            }

            @Override
            public boolean isTaskRunning() {
                return runner != null && runner.isRunning();
            }

            @Override
            public void triggerRun() {
                runQueryAsync(() -> {
                    refreshAccount();
                    runWithAccountCheck();
                });
            }

            @Override
            public void syncAccountIfChanged() {
                DdHostEntry.syncAccountIfChanged();
            }

            @Override
            public void checkScheduledRunDue() {
                DdHostEntry.checkScheduledRunDue();
            }

            @Override
            public void resume() {
                // 切号失败或进程内已确认切换后恢复当前账号: 刷新账号并按当前账号配置重新执行
                runQueryAsync(() -> {
                    refreshAccount();
                    runWithAccountCheck();
                });
            }
        });
        registerReceiver();
        startKeepAlive();
        // 版本适配自检: 一条记录汇总贴贴/发消息/LWP/保活的命中情况, 换版本时先看这条
        DdSelfCheck.report(hostClassLoader, profile, lwpClient, versionName, versionCode);
        if (!profile.supported) {
            DdRuntime.log("启动", "钉钉版本=" + versionName + "(" + versionCode
                    + ") 低于支持下限 7.6.20, 已停用");
            return;
        }
        refreshAccount();
        DdAccountSwitchBridge.syncKnownAccountsSilently();
        // 模块启动时只做后台无界面同步, 不拉起切换账号页(单账号时会弹出无意义的切号界面)
        runQueryAsync(() -> DdAccountSwitchBridge.requestHeadlessSync());
        refreshLogSwitches();
        scheduleAlarm();
        runQueryAsync(() -> {
            java.util.Map<String, String> groups = adapter.queryGroups(5000);
            if (!groups.isEmpty()) {
                DdGroupCache.saveGroups(groups);
            }
        });
        // 进程刚启动时企业会话可能尚未恢复, 延迟取昵称并像支付宝侧一样启动一轮任务
        runQueryAsync(() -> {
            try {
                Thread.sleep(10000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            refreshAccount();
            DdRuntime.log("启动", "钉钉进程已就绪, 启动一轮贴贴浇水任务");
            lastRunAt = System.currentTimeMillis();
            scheduleAlarm();
            runWithAccountCheck();
        });
        DdRuntime.log("启动", "钉钉版本=" + versionName + "(" + versionCode + ") 发送类="
                + profile.senderClass + " LWP=" + lwpClient.isHooked());
    }

    /**
     * 把钉钉当前登录账号写入共享目录, 模块主界面据此显示钉钉昵称/uid。
     */
    private static void refreshAccount() {
        try {
            long uid = adapter.getSelfUid();
            String nick = adapter.getSelfNick(appContext);
            String userId = adapter.getSessionUserId(appContext);
            String corpId = adapter.getCorpId(appContext);
            if (nick.isEmpty()) {
                nick = adapter.getNickByUid(uid);
            }
            if (nick.isEmpty()) {
                nick = adapter.getCurrentProfileNick();
            }
            if (uid > 0L || !nick.isEmpty()) {
                JSONObject old = DdAccount.load();
                long oldUid = old.optLong("uid", 0L);
                String oldUserId = old.optString("userId", "");
                if ((oldUid > 0L && uid > 0L && oldUid != uid)
                        || (!oldUserId.isEmpty() && !userId.isEmpty() && !oldUserId.equals(userId))) {
                    DdRuntime.log("账号", "检测到钉钉已切换账号: " + oldUid + "/" + oldUserId
                            + " -> " + uid + "/" + userId);
                    DdRecord.record("账号", " 检测到钉钉已切号 " + oldUid + "/" + oldUserId
                            + " → " + uid + "/" + userId + "，已刷新模块账号");
                }
                // 同一账号下本次没取到的字段沿用旧值, 避免会话未就绪时把已有昵称覆盖成空
                boolean sameAccount = oldUid == 0L || uid == 0L || oldUid == uid;
                if (sameAccount) {
                    if (nick.isEmpty()) {
                        nick = old.optString("nick", "");
                    }
                    if (userId.isEmpty()) {
                        userId = old.optString("userId", "");
                    }
                    if (corpId.isEmpty()) {
                        corpId = old.optString("corpId", "");
                    }
                }
                DdAccount.save(uid, nick, userId, corpId);
                DdRecord.bindAccount(uid, userId);
                DdRuntime.log("账号", "钉钉=" + nick + "(" + uid + ")"
                        + " userId=" + userId + " corpId=" + corpId);
                boolean first = oldUid <= 0L && oldUserId.isEmpty();
                // 只有首次获取或账号信息变化时才写 record, 避免每次刷新都输出一行
                boolean changed = first || oldUid != uid
                        || !nick.equals(old.optString("nick", ""))
                        || !userId.equals(oldUserId)
                        || !corpId.equals(old.optString("corpId", ""));
                if (changed) {
                    DdRecord.record("账号信息",
                            "账号[" + nick + "]" + (first ? "，首次获取并初始化" : ""),
                            "当前钉钉账号=" + nick + "(" + uid + ")"
                                    + " userId=" + userId + " corpId=" + corpId
                                    + (first ? " (首次获取并初始化)" : ""));
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.logThrowable("账号", t);
        }
    }

    /** 账号巡检是否已写过启动日志 */
    private static volatile boolean accountPatrolLogged;

    /**
     * 定期比对钉钉实际登录账号与共享账号文件 account.json。
     *
     * <p>钉钉在进程内直接切号时不会重新走进程启动流程，account.json 会停留在旧账号，
     * 模块界面和配置就一直“切不回”。这里检测到 uid/userId 变化后立即刷新共享账号文件，
     * 无需重启钉钉进程或手机。</p>
     */
    static void syncAccountIfChanged() {
        if (appContext == null || adapter == null || profile == null || !profile.supported) {
            return;
        }
        try {
            long uid = adapter.getSelfUid();
            String userId = adapter.getSessionUserId(appContext);
            if (uid <= 0L && StringUtil.isEmpty(userId)) {
                return;
            }
            JSONObject old = DdAccount.load();
            long oldUid = old.optLong("uid", 0L);
            String oldUserId = old.optString("userId", "");
            if (!accountPatrolLogged) {
                accountPatrolLogged = true;
                DdRecord.record("账号", " 巡检已启动 当前=" + uid + "/" + userId
                        + " 已存=" + oldUid + "/" + oldUserId);
            }
            boolean uidChanged = oldUid > 0L && uid > 0L && oldUid != uid;
            boolean userIdChanged = !oldUserId.isEmpty() && !userId.isEmpty()
                    && !oldUserId.equals(userId);
            if (!uidChanged && !userIdChanged) {
                return;
            }
            refreshAccount();
            DdAccountSwitchBridge.syncKnownAccountsSilently();
        } catch (Throwable t) {
            DdRuntime.log("账号", "账号巡检失败: " + t);
        }
    }

    private static void registerReceiver() {
        if (receiver != null) {
            return;
        }
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent == null ? null : intent.getAction();
                if (action == null) {
                    return;
                }
                switch (action) {
                    case ACTION_RELOAD:
                        DdRuntime.log("配置", "收到重新加载指令, 重新排定定时");
                        refreshLogSwitches();
                        scheduleAlarm();
                        break;
                    case ACTION_RUN:
                        if (!profile.supported) {
                            DdRuntime.log("跳过", "钉钉版本低于支持下限 7.6.20");
                            break;
                        }
                        DdRuntime.log("指令", "收到立即执行指令");
                        lastRunAt = System.currentTimeMillis();
                        scheduleAlarm();
                        // 账号校验与群列表刷新可能阻塞数秒, 必须放后台, 否则会卡住广播主线程
                        runQueryAsync(() -> {
                            refreshAccount();
                            runWithAccountCheck();
                        });
                        break;
                    case ACTION_ALARM:
                        if (!profile.supported) {
                            DdRuntime.log("跳过", "钉钉版本低于支持下限 7.6.20");
                            break;
                        }
                        // 进程内补偿触发后已重排下一次闹钟, 此时再收到上一次延迟送达的闹钟回调直接丢弃
                        if (scheduledTriggerAt > 0L
                                && System.currentTimeMillis() < scheduledTriggerAt - 5000L) {
                            DdRuntime.log("定时", "忽略延迟送达的旧闹钟回调, 下次执行="
                                    + formatTime(scheduledTriggerAt));
                            break;
                        }
                        DdRuntime.log("定时", "闹钟触发");
                        lastRunAt = System.currentTimeMillis();
                        scheduleAlarm();
                        runQueryAsync(() -> {
                            refreshAccount();
                            runWithAccountCheck();
                        });
                        break;
                    case ACTION_QUERY_GROUPS:
                        if (!profile.supported) {
                            break;
                        }
                        runQueryAsync(() -> {
                            DdRuntime.log("群列表", "收到主动查询指令");
                            java.util.Map<String, String> groups = adapter.queryGroups(5000);
                            if (!groups.isEmpty()) {
                                DdGroupCache.saveGroups(groups);
                            } else {
                                DdRuntime.log("群列表", "查询结果为空, 保留旧缓存");
                            }
                        });
                        break;
                    case ACTION_QUERY_MEMBERS:
                        if (!profile.supported) {
                            break;
                        }
                        String cid = intent.getStringExtra(EXTRA_CID);
                        if (cid != null && !cid.isEmpty()) {
                            runQueryAsync(() -> {
                                DdRuntime.log("群成员", "收到查询指令 cid=" + cid);
                                DdGroupCache.mergeMembers(cid, adapter.queryMembers(cid));
                                // 昵称 RPC 可能耗时数秒, 写缓存后主动通知设置页刷新
                                Intent updated = new Intent(ACTION_MEMBERS_UPDATED);
                                updated.setPackage(MODULE_PACKAGE);
                                updated.putExtra(EXTRA_CID, cid);
                                appContext.sendBroadcast(updated);
                            });
                        }
                        break;
                    case ACTION_QUIT_GROUPS:
                        if (!profile.supported) {
                            break;
                        }
                        java.util.ArrayList<String> quitCids =
                                intent.getStringArrayListExtra(EXTRA_CIDS);
                        if (quitCids != null && !quitCids.isEmpty()) {
                            runQueryAsync(() -> quitGroups(quitCids));
                        }
                        break;
                    case ACTION_QUERY_WATER_RANK:
                        if (!profile.supported) {
                            break;
                        }
                        String rankCid = intent.getStringExtra(EXTRA_CID);
                        boolean totalRank = intent.getBooleanExtra(EXTRA_RANK_TOTAL, false);
                        if (rankCid != null && !rankCid.isEmpty()) {
                            runQueryAsync(() -> {
                                DdRuntime.log("浇水榜", "收到查询指令 cid=" + rankCid
                                        + " 类型=" + (totalRank ? "总榜" : "日榜"));
                                org.json.JSONObject detail = lwpClient.getCooperateDetail(rankCid);
                                long cooperateId = lwpClient.getCooperateId(detail);
                                String bizType = lwpClient.getCooperateBizType(detail);
                                DdRuntime.log("浇水榜", rankCid + " 详情="
                                        + (detail == null ? "null" : shorten(detail.toString()))
                                        + " cooperateId=" + cooperateId + " bizType=" + bizType);
                                org.json.JSONArray rank = new org.json.JSONArray();
                                if (cooperateId > 0L) {
                                    java.util.Set<Long> seen = new java.util.HashSet<>();
                                    for (int page = 1; page <= 50; page++) {
                                        org.json.JSONObject pageResult = totalRank
                                                ? lwpClient.queryTotalRankPage(rankCid, cooperateId, page, bizType)
                                                : lwpClient.queryDailyRankPage(rankCid, cooperateId, page, bizType);
                                        org.json.JSONArray list = pageResult.optJSONArray("list");
                                        int added = 0;
                                        if (list != null) {
                                            for (int i = 0; i < list.length(); i++) {
                                                org.json.JSONObject item = list.optJSONObject(i);
                                                if (item == null) {
                                                    continue;
                                                }
                                                long uid = item.optLong("userId",
                                                        item.optLong("uid", 0L));
                                                if (uid > 0L && !seen.add(uid)) {
                                                    continue;
                                                }
                                                rank.put(item);
                                                added++;
                                            }
                                        }
                                        if (!pageResult.optBoolean("hasMore", false)
                                                || list == null || list.length() == 0) {
                                            break;
                                        }
                                    }
                                }
                                long remainEnergy = lwpClient.getRemainEnergy(detail);
                                if (totalRank) {
                                    DdGroupCache.saveWaterTotalRank(rankCid, System.currentTimeMillis(), rank, remainEnergy);
                                } else {
                                    DdGroupCache.saveWaterRank(rankCid, System.currentTimeMillis(), rank, remainEnergy);
                                }
                                DdEmotionJournal.archiveWaterRank(rankCid, totalRank, rank);
                                // 榜单里的 headerPicUrl 就是成员头像直链, 顺手补进成员头像缓存
                                Map<Long, String> rankAvatars = new LinkedHashMap<>();
                                for (int i = 0; i < rank.length(); i++) {
                                    org.json.JSONObject item = rank.optJSONObject(i);
                                    if (item == null) {
                                        continue;
                                    }
                                    long uid = item.optLong("userId", item.optLong("uid", 0L));
                                    String avatar = item.optString("headerPicUrl", "");
                                    if (uid > 0L && avatar.startsWith("http")) {
                                        rankAvatars.put(uid, avatar);
                                    }
                                }
                                if (!rankAvatars.isEmpty()) {
                                    DdGroupCache.mergeAvatars(rankCid, rankAvatars);
                                    DdAvatarCache.archive(rankAvatars.values());
                                }
                                DdRuntime.log("浇水榜", rankCid + " cooperateId=" + cooperateId
                                        + " 类型=" + (totalRank ? "总榜" : "日榜")
                                        + " 人数=" + rank.length()
                                        + " 头像=" + rankAvatars.size());
                                Intent updated = new Intent(ACTION_WATER_RANK_UPDATED);
                                updated.setPackage(MODULE_PACKAGE);
                                updated.putExtra(EXTRA_CID, rankCid);
                                updated.putExtra(EXTRA_RANK_TOTAL, totalRank);
                                appContext.sendBroadcast(updated);
                            });
                        }
                        break;
                    case ACTION_QUERY_WATER_FEED:
                        if (!profile.supported) {
                            break;
                        }
                        String feedCid = intent.getStringExtra(EXTRA_CID);
                        int feedPage = Math.max(1, intent.getIntExtra(EXTRA_WATER_FEED_PAGE, 1));
                        long feedRequestId = intent.getLongExtra(EXTRA_WATER_FEED_REQUEST_ID, 0L);
                        if (feedCid != null && !feedCid.isEmpty()) {
                            runQueryAsync(() -> queryWaterFeedPage(feedCid, feedPage, feedRequestId));
                        }
                        break;
                    case ACTION_QUERY_EMOTION_MESSAGES:
                        if (!profile.supported) {
                            break;
                        }
                        String emotionCid = intent.getStringExtra(EXTRA_CID);
                        long emotionMessageId = intent.getLongExtra(EXTRA_EMOTION_MESSAGE_ID, 0L);
                        if (emotionCid != null && !emotionCid.isEmpty()) {
                            runQueryAsync(() -> {
                                boolean success;
                                if (emotionMessageId > 0L) {
                                    DdRuntime.log("消息贴贴明细", "刷新指定消息 cid=" + emotionCid
                                            + " messageId=" + emotionMessageId);
                                    success = DdEmotionJournal.reconcileStoredMessage(
                                            emotionCid, emotionMessageId, lwpClient);
                                } else {
                                    DdConfig latestConfig = loadConfigForCurrentAccount().toRuntimeConfig();
                                    int limit = Math.min(200, Math.max(1, latestConfig.maxMessagesScan));
                                    int pages = Math.max(1, Math.min(2, latestConfig.messageHistoryPages));
                                    java.util.List<?> messages = adapter.loadMessages(emotionCid, limit, pages);
                                    DdEmotionObserver.noteMessages(emotionCid, messages);
                                    DdEmotionJournal.noteMessages(emotionCid, messages, adapter);
                                    DdRuntime.log("消息贴贴明细", "补充最新消息 cid=" + emotionCid
                                            + " 查询=" + messages.size() + " 条");
                                    success = true;
                                }
                                Intent updated = new Intent(ACTION_EMOTION_MESSAGES_UPDATED);
                                updated.setPackage(MODULE_PACKAGE);
                                updated.putExtra(EXTRA_CID, emotionCid);
                                updated.putExtra(EXTRA_EMOTION_MESSAGE_ID, emotionMessageId);
                                updated.putExtra(EXTRA_EMOTION_QUERY_SUCCESS, success);
                                appContext.sendBroadcast(updated);
                            });
                        }
                        break;
                    case ACTION_QUERY_SWITCH_ACCOUNTS:
                        if (!profile.supported) {
                            break;
                        }
                        runQueryAsync(() -> {
                            DdRuntime.log("自动切号", "收到同步钉钉账号列表指令");
                            DdAccountSwitchBridge.syncKnownAccountsSilently();
                            DdAccountSwitchBridge.requestSyncFromSwitchPage();
                        });
                        break;
                    case ACTION_BE_REMIND_NOW:
                        if (!profile.supported) {
                            break;
                        }
                        String remindCid = intent.getStringExtra(EXTRA_CID);
                        if (remindCid != null && !remindCid.isEmpty()) {
                            runQueryAsync(() -> {
                                DdRuntime.log("应贴提醒", "收到立即提醒指令 cid=" + remindCid);
                                refreshAccount();
                                DdConfigV2 remindConfig = loadConfigForCurrentAccount();
                                if (!matchesCurrentAccount(remindConfig)) {
                                    DdRuntime.log("应贴提醒", "当前钉钉账号与配置不匹配, 跳过立即提醒");
                                    return;
                                }
                                runner.runBeRemindNowAsync(remindConfig.toRuntimeConfig(), remindCid);
                            });
                        }
                        break;
                    default:
                        break;
                }
            }
        };
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(ACTION_RELOAD);
            filter.addAction(ACTION_RUN);
            filter.addAction(ACTION_ALARM);
            filter.addAction(ACTION_QUERY_GROUPS);
            filter.addAction(ACTION_QUERY_MEMBERS);
            filter.addAction(ACTION_QUERY_WATER_RANK);
            filter.addAction(ACTION_QUERY_WATER_FEED);
            filter.addAction(ACTION_QUERY_EMOTION_MESSAGES);
            filter.addAction(ACTION_QUERY_SWITCH_ACCOUNTS);
            filter.addAction(ACTION_BE_REMIND_NOW);
            filter.addAction(ACTION_QUIT_GROUPS);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                appContext.registerReceiver(receiver, filter);
            }
            DdRuntime.log("启动", "广播已注册");
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.log("启动", "广播注册失败: " + t);
        }
    }

    /** 点群后同步本地仓库; 首次拉31×24小时, 之后按200条增量追到已有记录。 */
    private static void queryWaterFeedPage(String cid, int page, long requestId) {
        DdRuntime.log("浇水明细", "收到同步指令 cid=" + cid
                + " requestId=" + requestId);
        try {
            org.json.JSONObject detail = lwpClient.getCooperateDetail(cid);
            long cooperateId = lwpClient.getCooperateId(detail);
            String bizType = lwpClient.getCooperateBizType(detail);
            if (cooperateId <= 0L) {
                DdWaterFeedSync.Result result = new DdWaterFeedSync.Result();
                result.error = "未获取到公益树详情";
                notifyWaterFeedUpdated(cid, requestId, result);
            } else {
                syncWaterFeed(cid, cooperateId, bizType, lwpClient, requestId);
            }
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.logThrowable("浇水明细", t);
            DdWaterFeedSync.Result result = new DdWaterFeedSync.Result();
            result.error = String.valueOf(t.getMessage());
            notifyWaterFeedUpdated(cid, requestId, result);
        }
    }

    /** 自动榜单检测和设置页共用; requestId=0 表示后台同步通知。 */
    public static DdWaterFeedSync.Result syncWaterFeed(String cid, long cooperateId, String bizType,
                                                DdLwpClient client, long requestId) {
        DdWaterFeedSync.Result result = DdWaterFeedSync.sync(cid, cooperateId, bizType, client);
        notifyWaterFeedUpdated(cid, requestId, result);
        return result;
    }

    private static void notifyWaterFeedUpdated(String cid, long requestId,
                                               DdWaterFeedSync.Result result) {
        Intent updated = new Intent(ACTION_WATER_FEED_UPDATED);
        updated.setPackage(MODULE_PACKAGE);
        updated.putExtra(EXTRA_CID, cid);
        updated.putExtra(EXTRA_WATER_FEED_PAGE, result.pages);
        updated.putExtra(EXTRA_WATER_FEED_REQUEST_ID, requestId);
        updated.putExtra(EXTRA_WATER_FEED_PAGE_SIZE, result.pageSize);
        updated.putExtra(EXTRA_WATER_FEED_SUCCESS, result.success);
        updated.putExtra(EXTRA_WATER_FEED_HAS_MORE, false);
        updated.putExtra(EXTRA_WATER_FEED_LIST, "[]");
        updated.putExtra(EXTRA_WATER_FEED_ERROR, result.error);
        updated.putExtra(EXTRA_WATER_FEED_STORE, true);
        updated.putExtra(EXTRA_WATER_FEED_ADDED, result.added);
        updated.putExtra(EXTRA_WATER_FEED_TOTAL, result.total);
        updated.putExtra(EXTRA_WATER_FEED_SERVER_COUNT, result.serverCount);
        updated.putExtra(EXTRA_WATER_FEED_INITIAL, result.initial);
        appContext.sendBroadcast(updated);
    }

    private static String shorten(String text) {
        if (text == null) {
            return "null";
        }
        return text.length() > 600 ? text.substring(0, 600) + "..." : text;
    }

    /**
     * 群/成员查询可能阻塞, 放到后台线程, 避免阻塞广播主线程。
     */
    private static void runQueryAsync(Runnable task) {
        new Thread(() -> {
            try {
                task.run();
            } catch (Throwable t) {
                Log.printStackTrace(t);
                DdRuntime.log("查询异常", String.valueOf(t.getMessage()));
            }
        }, "dd-query").start();
    }

    /**
     * 批量退群: 串行执行, 每群间隔 0.5 秒; 群主或已不在群里的会被拒绝, 记录后跳过。
     */
    private static void quitGroups(java.util.ArrayList<String> cids) {
        refreshAccount();
        Map<String, String> groups = DdGroupCache.loadGroups();
        int successCount = 0;
        int skipCount = 0;
        for (String cid : cids) {
            if (cid == null || cid.isEmpty()) {
                continue;
            }
            String name = groups.get(cid);
            String label = name == null || name.isEmpty() ? cid : name;
            if (adapter.quitGroup(cid)) {
                successCount++;
                DdRecord.record("退群", "已退出群[" + label + "]", "退群成功 cid=" + cid);
                groups.remove(cid);
                DdGroupCache.saveGroups(groups);
            } else {
                skipCount++;
                DdRecord.record("退群跳过", "群[" + label + "]未能退出(群主或无权限), 已跳过",
                        "退群失败 cid=" + cid);
            }
            try {
                Thread.sleep(500L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        DdRuntime.log("退群", "批量退群结束 成功=" + successCount + " 跳过=" + skipCount);
        Intent done = new Intent(ACTION_QUIT_GROUPS_DONE);
        done.setPackage(MODULE_PACKAGE);
        done.putExtra(EXTRA_QUIT_OK, successCount);
        done.putExtra(EXTRA_QUIT_FAIL, skipCount);
        appContext.sendBroadcast(done);
    }

    /**
     * 读取与当前钉钉账号匹配的配置。
     *
     * <p>账号键统一为钉钉 uid, 与设置页完全一致, 直接读账号目录下的 config_v2.json;
     * 只在配置里没有账号信息时补写一次, 不会因为目录/账号键不一致重建一份默认配置。</p>
     */
    private static DdConfigV2 loadConfigForCurrentAccount() {
        try {
            JSONObject account = DdAccount.load();
            long uid = account.optLong("uid", 0L);
            String userId = account.optString("userId", "");
            String corpId = account.optString("corpId", "");
            DdConfigV2 config = DdConfigV2.loadForAccount(uid);
            // 账号键只使用数字 uid: 取不到 uid 时不写账号信息, 避免误写到"默认"配置
            if (uid > 0L && !config.hasAccount()) {
                String key = DdConfigV2.accountKey(uid);
                config.setAccountUid(uid);
                config.setAccountUserId(userId);
                config.setAccountCorpId(corpId);
                config.save(key);
                DdRuntime.log("配置", "首次初始化当前账号配置 key=" + key + " uid=" + uid
                        + " userId=" + userId);
                DdRecord.record("初始配置", "配置[首次初始化]",
                        "首次初始化钉钉配置 key=" + key + " uid=" + uid + " userId=" + userId);
            }
            return config;
        } catch (Throwable t) {
            return DdConfigV2.loadForAccount(0L);
        }
    }

    /** 抓包/运行日志开关跟随配置, 设置页保存后发 ACTION_RELOAD 即时生效。 */
    private static void refreshLogSwitches() {
        try {
            DdConfigV2 cfg = loadConfigForCurrentAccount();
            DdCapture.setEnabled(cfg.captureEnabledValue());
            DdRuntime.setEnabled(cfg.runtimeLogEnabledValue());
        } catch (Throwable t) {
            DdRuntime.log("抓包", "读取日志开关失败: " + t);
        }
    }

    /**
     * 执行前校验配置账号与当前钉钉账号, 不一致则跳过。
     */
    private static void runWithAccountCheck() {
        DdRuntime.log("执行前检查", "开始: 校验配置账号与当前钉钉账号");
        // 执行前再读一次钉钉当前登录账号, 与配置账号比对
        refreshAccount();
        DdConfigV2 config = loadConfigForCurrentAccount();
        if (!matchesCurrentAccount(config)) {
            JSONObject account = DdAccount.load();
            DdRuntime.log("跳过", "钉钉已登录其他账号, 不执行本配置: 当前 uid="
                    + account.optLong("uid", 0L) + " userId=" + account.optString("userId", "")
                    + "; 配置 uid=" + config.getAccountUid()
                    + " userId=" + config.getAccountUserId());
            return;
        }
        DdRuntime.log("执行前检查", "账号匹配: 配置uid=" + config.getAccountUid()
                + " 当前uid=" + DdAccount.load().optLong("uid", 0L));
        if (DdAccountSwitchController.isPaused()) {
            DdRuntime.log("跳过", "自动切号暂停中，跳过本轮执行");
            return;
        }
        if (!config.enabledValue()) {
            DdRuntime.log("跳过", "总开关未启用");
            long curUid = DdAccount.load().optLong("uid", 0L);
            if (curUid > 0L) {
                DdAccountSwitchController.onTaskRunFinished(String.valueOf(curUid));
            }
            return;
        }
        // 执行前动态刷新群列表, 检测群是否新增/移除
        refreshGroupsBeforeRun();
        runner.runAsync(config.toRuntimeConfig());
    }

    /**
     * 执行前重新查询一次群列表, 用于发现群已解散/退出或被新建。
     */
    private static void refreshGroupsBeforeRun() {
        try {
            java.util.Map<String, String> before = DdGroupCache.loadGroups();
            java.util.Map<String, String> after = adapter.queryGroups(5000);
            if (after.isEmpty()) {
                DdRuntime.log("执行前检查", "群列表查询为空, 保留原缓存");
                return;
            }
            int added = 0;
            int removed = 0;
            for (String cid : after.keySet()) {
                if (!before.containsKey(cid)) {
                    added++;
                }
            }
            for (String cid : before.keySet()) {
                if (!after.containsKey(cid)) {
                    removed++;
                }
            }
            if (!DdGroupCache.saveGroups(after)) {
                DdRuntime.log("执行前检查", "群列表查询结果疑似不完整(" + after.size()
                        + "), 保留原缓存");
                return;
            }
            DdRuntime.log("执行前检查", "群列表=" + after.size()
                    + " 新增=" + added + " 移除=" + removed);
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.log("执行前检查", "群列表刷新失败: " + t.getMessage());
        }
    }

    private static boolean matchesCurrentAccount(DdConfigV2 config) {
        if (config == null || !config.hasAccount()) {
            return true;
        }
        try {
            JSONObject account = DdAccount.load();
            long uid = account.optLong("uid", 0L);
            String userId = account.optString("userId", "");
            if (uid <= 0L && userId.isEmpty()) {
                return true;
            }
            return config.matchesAccount(uid, userId, account.optString("corpId", ""));
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * 进程存活时的定时补偿: 宿主闹钟在后台常被延迟几分钟送达(甚至不送达),
     * 由 1 秒巡检发现已到点且当前没有任务在跑时直接触发本轮执行。
     */
    static void checkScheduledRunDue() {
        try {
            if (appContext == null || profile == null || !profile.supported) {
                return;
            }
            long due = scheduledTriggerAt;
            if (due <= 0L) {
                return;
            }
            long now = System.currentTimeMillis();
            if (now < due) {
                return;
            }
            if (runner != null && runner.isRunning()) {
                return;
            }
            if (DdAccountSwitchController.isPaused()) {
                return;
            }
            DdRuntime.log("定时", "进程内到点补偿触发, 原定=" + formatTime(due)
                    + " 当前=" + formatTime(now));
            lastRunAt = now;
            scheduleAlarm();
            runQueryAsync(() -> {
                refreshAccount();
                runWithAccountCheck();
            });
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.log("定时", "进程内到点触发失败: " + t);
        }
    }

    private static String formatTime(long timeMillis) {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                .format(new java.util.Date(timeMillis));
    }

    /**
     * 按“执行间隔 + 定时执行 + 每日执行时间”注册下一次闹钟。
     */
    private static void scheduleAlarm() {
        try {
            DdConfigV2 config = loadConfigForCurrentAccount();
            // 闹钟交给模块静态接收器，钉钉进程死亡后仍能由接收器拉起并转发执行。
            Intent intent = new Intent(DdAutoRecoveryReceiver.ACTION_RECOVER);
            intent.setClassName(MODULE_PACKAGE, DdAutoRecoveryReceiver.class.getName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            alarmIntent = PendingIntent.getBroadcast(appContext, 0, intent, flags);
            AlarmManager alarmManager = (AlarmManager) appContext.getSystemService(Context.ALARM_SERVICE);
            if (alarmManager == null) {
                return;
            }
            if (!config.enabledValue()) {
                scheduledTriggerAt = 0L;
                alarmManager.cancel(alarmIntent);
                DdRuntime.log("定时", "总开关未启用, 已取消定时");
                return;
            }
            long triggerAt = nextTrigger(config);
            scheduledTriggerAt = triggerAt;
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, alarmIntent);
            } catch (Throwable t) {
                // 宿主未授予精确闹钟权限时退化为非精确闹钟
                DdRuntime.log("定时", "精确闹钟不可用，已退化为非精确闹钟: "
                        + t.getClass().getSimpleName() + " " + t.getMessage());
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, alarmIntent);
            }
            DdRuntime.log("定时", "下次执行=" + formatTime(triggerAt));
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.log("定时", "排定失败: " + t);
        }
    }

    /**
     * 与支付宝侧“执行间隔/定时执行”一致的排定原理:
     * 以上一轮执行时间为基准, 最多等待“执行间隔(分钟)”; 若“定时执行”的时间点
     * 落在该窗口内, 则提前到该时间点执行。
     */
    private static long nextTrigger(DdConfigV2 config) {
        long now = System.currentTimeMillis();
        long base = lastRunAt > 0L ? lastRunAt : now;
        long intervalMillis = Math.max(1, config.intervalMinutesValue()) * 60000L;
        long next = base + intervalMillis;

        for (String time : config.execAtTimesValue()) {
            long at = occurrenceOf(time, base);
            if (at > base && at < next) {
                next = at;
            }
        }
        return Math.max(next, now + 1000L);
    }

    /**
     * 把 HH:mm / HH / HHmm / HHmmss 解析为 base 之后最近的一次时间点;
     * “-1”或无法解析的项返回 -1, 表示该时间点不参与排定。
     */
    private static long occurrenceOf(String time, long base) {
        if (time == null) {
            return -1L;
        }
        String text = time.trim();
        if (text.isEmpty() || "-1".equals(text)) {
            return -1L;
        }
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(base);
        try {
            if (text.contains(":")) {
                String[] parts = text.split(":");
                if (parts.length < 2) {
                    return -1L;
                }
                calendar.set(Calendar.HOUR_OF_DAY, Integer.parseInt(parts[0].trim()));
                calendar.set(Calendar.MINUTE, Integer.parseInt(parts[1].trim()));
                calendar.set(Calendar.SECOND, parts.length > 2
                        ? Integer.parseInt(parts[2].trim()) : 0);
            } else {
                switch (text.length()) {
                    case 6:
                        calendar.set(Calendar.HOUR_OF_DAY, Integer.parseInt(text.substring(0, 2)));
                        calendar.set(Calendar.MINUTE, Integer.parseInt(text.substring(2, 4)));
                        calendar.set(Calendar.SECOND, Integer.parseInt(text.substring(4)));
                        break;
                    case 4:
                        calendar.set(Calendar.HOUR_OF_DAY, Integer.parseInt(text.substring(0, 2)));
                        calendar.set(Calendar.MINUTE, Integer.parseInt(text.substring(2, 4)));
                        calendar.set(Calendar.SECOND, 0);
                        break;
                    case 2:
                        calendar.set(Calendar.HOUR_OF_DAY, Integer.parseInt(text));
                        calendar.set(Calendar.MINUTE, 0);
                        calendar.set(Calendar.SECOND, 0);
                        break;
                    default:
                        return -1L;
                }
            }
        } catch (Throwable t) {
            return -1L;
        }
        calendar.set(Calendar.MILLISECOND, 0);
        long at = calendar.getTimeInMillis();
        if (at <= base) {
            calendar.add(Calendar.DAY_OF_MONTH, 1);
            at = calendar.getTimeInMillis();
        }
        return at;
    }
}
