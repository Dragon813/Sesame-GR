package io.github.Dragon813.sesame.hook;

import static io.github.Dragon813.sesame.hook.SimplePageManager.addHandler;
import static io.github.Dragon813.sesame.hook.SimplePageManager.enableWindowMonitoring;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.Application;
import android.app.Dialog;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.app.AlertDialog;

import de.robv.android.xposed.XC_MethodHook;

import androidx.fragment.app.Fragment;

import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.net.URLDecoder;
import java.util.Objects;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.IXposedHookZygoteInit;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import io.github.Dragon813.sesame.BuildConfig;
import io.github.Dragon813.sesame.data.AccountSwitchConfig;
import io.github.Dragon813.sesame.data.ConfigV2;
import io.github.Dragon813.sesame.data.Model;
import io.github.Dragon813.sesame.data.RunType;
import io.github.Dragon813.sesame.data.TokenConfig;
import io.github.Dragon813.sesame.data.ViewAppInfo;
import io.github.Dragon813.sesame.data.task.BaseTask;
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.dingtalk.entry.DdHostEntry;
import io.github.Dragon813.sesame.entity.AlipayVersion;
import io.github.Dragon813.sesame.entity.FriendWatch;
import io.github.Dragon813.sesame.entity.RpcEntity;
import io.github.Dragon813.sesame.model.base.TaskCommon;
import io.github.Dragon813.sesame.model.extensions.TestRpc;
import io.github.Dragon813.sesame.model.normal.base.BaseModel;
import io.github.Dragon813.sesame.model.task.antMember.AntMemberRpcCall;
import io.github.Dragon813.sesame.model.task.antForest.AntForestV2;
import io.github.Dragon813.sesame.model.task.friend.FriendCleanup;
import io.github.Dragon813.sesame.rpc.bridge.NewRpcBridge;
import io.github.Dragon813.sesame.rpc.bridge.OldRpcBridge;
import io.github.Dragon813.sesame.rpc.bridge.RpcBridge;
import io.github.Dragon813.sesame.rpc.bridge.RpcVersion;
import io.github.Dragon813.sesame.rpc.intervallimit.RpcIntervalLimit;
import io.github.Dragon813.sesame.util.ClassUtil;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.FeatureFlagStore;
import io.github.Dragon813.sesame.util.KeepAliveHelper;
import io.github.Dragon813.sesame.model.task.antGame.MiniGameVendorReporter;
import io.github.Dragon813.sesame.util.Log;

import io.github.Dragon813.sesame.util.NotificationUtil;
import io.github.Dragon813.sesame.util.PermissionUtil;
import io.github.Dragon813.sesame.util.Statistics;
import io.github.Dragon813.sesame.util.Status;
import io.github.Dragon813.sesame.util.StringUtil;
import io.github.Dragon813.sesame.util.TimeUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;
import lombok.Getter;

public class ApplicationHook implements IXposedHookLoadPackage, IXposedHookZygoteInit {

    private static final String TAG = ApplicationHook.class.getSimpleName();

    /** 宿主包名校验只执行一次，等价于原 libsesame.so 的 JNI_OnLoad 只执行一次 */
    private static final AtomicBoolean HOST_CHECKED = new AtomicBoolean(false);

    /** zygote 入口（无临时 hook 需求时留空实现） */
    @Override
    public void initZygote(StartupParam startupParam) {
    }

    /**
     * 等价替换原 libsesame.so 在支付宝分支的「芝麻开门:阿里巴巴」提示。
     * 注意：必须在 mainHandler 初始化之后调用，否则 Toast 会静默失败。
     */
    private static void checkHostPackage(Context context) {
        if (context == null || !HOST_CHECKED.compareAndSet(false, true)) {
            return;
        }
        String pkg = context.getPackageName();
        if (ClassUtil.PACKAGE_NAME.equals(pkg)) {
            Toast.show("芝麻开门:阿里巴巴", true);
        } else if (BuildConfig.APPLICATION_ID.equals(pkg)) {
            // 芝麻粒自身进程，不提示
        } else {
            Toast.show("芝麻关门:四十大盗(" + pkg + ")", true);
        }
    }

    @Getter
    private static final String modelVersion = BuildConfig.VERSION_NAME;

    private static final Map<Object, Object[]> rpcHookMap = new ConcurrentHashMap<>();

    private static final Map<String, PendingIntent> wakenAtTimeAlarmMap = new ConcurrentHashMap<>();

    @Getter
    private static ClassLoader classLoader = null;

    @Getter
    private static Object microApplicationContextObject = null;

    // 新增：全局静态变量，存储当前进程名
    public static String processName; // 供其他方法（如 startIfNeeded）调用

    @Getter
    private static Context context = null; // 全局上下文，对应 Kotlin 的 appContext
    @SuppressLint("StaticFieldLeak")
    private static Service service; // 目标 Service 实例，也是 Context 子类

    @Getter
    private static AlipayVersion alipayVersion = new AlipayVersion("");

    @Getter
    private static volatile boolean hooked = false;

    private static volatile boolean init = false;

    /** 验证/账号限制 Hook 是否已有后台任务在执行，避免重复提交。 */
    private static final AtomicBoolean featureHooksScheduled = new AtomicBoolean();

    private static volatile Calendar dayCalendar;

    @Getter
    private static volatile boolean offline = false;

    @Getter
    private static final AtomicInteger reLoginCount = new AtomicInteger(0);

    @Getter
    private static Handler mainHandler;

    /** 已排定的下一轮执行任务，重新初始化时需取消，避免旧定时器重复触发。 */
    private static Runnable delayedExecRunnable;

    private static BaseTask mainTask;

    /** 自动切号调度器与宿主交互入口。 */
    private final AccountSwitchController.Host accountSwitchHost =
            new AccountSwitchController.Host() {
                @Override
                public String currentUid() {
                    return getUserId();
                }

                @Override
                public boolean isReadyForSwitch() {
                    return init && !offline && service != null && getUserId() != null;
                }

                @Override
                public boolean initialize(String uid, boolean startMain) {
                    String current = getUserId();
                    if (!StringUtil.isEmpty(uid) && !uid.equals(current)) {
                        // 实际登录账号还没切过来时不能初始化，否则会把上一个账号的配置加载进内存
                        Log.record("自动切号🔄️ 已登录账号与目标不一致，跳过配置加载: 目标["
                                + uid + "] 实际[" + current + "]");
                        return false;
                    }
                    return initHandler(true, startMain);
                }

                @Override
                public void pause() {
                    try {
                        mainTask.stopTask();
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG + "#暂停主任务失败", t);
                    }
                    ModelTask.stopAllTask();
                    // 任务停止后把当前账号的内存配置落盘，保证切完号后 UI 从磁盘读到的是最新配置
                    try {
                        ConfigV2.save(UserIdMap.getCurrentUid(), false);
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG + "#切号前保存配置失败", t);
                    }
                }

                @Override
                public void resume() {
                    offline = false;
                    String uid = getUserId();
                    // 失败恢复：登录账号与内存配置不一致（切号已生效但初始化失败/登录态抖动）时，
                    // 按实际登录的账号重新加载配置，避免用上一个账号的配置继续跑任务
                    if (!StringUtil.isEmpty(uid) && !uid.equals(UserIdMap.getCurrentUid())) {
                        Log.record("自动切号🔄️ 恢复运行：登录账号与内存配置不一致，重新加载配置");
                        if (initHandler(true, true)) {
                            return;
                        }
                    }
                    AccountSwitchController.onAccountRunStarted(uid);
                    execHandler();
                }
            };

    private static RpcBridge rpcBridge;

    @Getter
    private static RpcVersion rpcVersion;

    private static PowerManager.WakeLock wakeLock;

    private static PendingIntent alarm0Pi;

    private static XC_MethodHook.Unhook rpcRequestUnhook;

    private static XC_MethodHook.Unhook rpcResponseUnhook;

    private static BroadcastReceiver broadcastReceiver = null;

    private static volatile boolean broadcastReceiverRegistered = false;

    public static void setOffline(boolean offline) {
        ApplicationHook.offline = offline;
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        // 先提取进程名并赋值给全局变量
        processName = lpparam.processName; // 新增：将 Xposed 提供的进程名赋值给全局变量
        // 注入探针：无条件记录（不依赖开关/配置/context），用于确认小程序子进程是否被 Xposed 注入
        try {
            XposedBridge.log("[Sesame] inject pkg=" + lpparam.packageName
                    + " proc=" + lpparam.processName + " ver=" + modelVersion);
        } catch (Throwable ignored) {
        }
        try {
            Log.debug("Xposed注入: pkg=" + lpparam.packageName
                    + " proc=" + lpparam.processName + " ver=" + modelVersion);
        } catch (Throwable ignored) {
        }
        // 钉钉: 仅主进程部署“贴贴浇水”, 任何失败都不影响支付宝侧
        if (DdHostEntry.PACKAGE_NAME.equals(lpparam.packageName)
                && DdHostEntry.PACKAGE_NAME.equals(lpparam.processName)) {
            try {
                DdHostEntry.install(lpparam);
            } catch (Throwable t) {
                Log.printStackTrace(TAG, t);
            }
            return;
        }
        // Hook验证码关闭功能
        if (Objects.equals(BuildConfig.APPLICATION_ID, lpparam.packageName)) {
            try {
                XposedHelpers.callStaticMethod(lpparam.classLoader.loadClass(ViewAppInfo.class.getName()), "setRunTypeByCode", RunType.MODEL.getCode());
            } catch (ClassNotFoundException e) {
                Log.printStackTrace(e);
            }
        } else if (ClassUtil.PACKAGE_NAME.equals(lpparam.packageName) && ClassUtil.PACKAGE_NAME.equals(lpparam.processName)) {
            if (hooked) {
                return;
            }
            classLoader = lpparam.classLoader;


            XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    context = (Context) param.args[0];
                    // 主进程启动即注册状态广播接收器, 不再只依赖 RuntimePowerService.onCreate
                    // (服务未启动时状态探测没人回包, 模块状态会被误显示为"已关闭")
                    try {
                        registerBroadcastReceiver(context);
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG, t);
                    }
                    alipayVersion = new AlipayVersion(context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName);
                    // 各初始化独立try-catch, 互不影响, 避免一个失败导致AuthCodeHelper未初始化
                    try {
                        AlipayMiniMarkHelper.init(classLoader);
                    } catch (Throwable t) {
                        Log.printStackTrace(t);
                    }
                    try {
                        AuthCodeHelper.init(classLoader);
                        // 反射调用授权服务可能较慢，放到后台线程，避免阻塞宿主启动/登录
                        runInBackground("Sesame-AuthCode",
                                () -> AuthCodeHelper.getAuthCode("2021005114632037"));
                    } catch (Throwable t) {
                        Log.printStackTrace(t);
                    }
                    // Hook 安装（含账号包 dex 扫描）同样移到后台，避免拖慢登录页首帧
                    scheduleFeatureHooks();
                    super.afterHookedMethod(param);
                }
            });
            try {
                XposedHelpers.findAndHookMethod("com.alipay.mobile.nebulaappproxy.api.rpc.H5AppRpcUpdate", classLoader, "matchVersion", classLoader.loadClass(ClassUtil.H5PAGE_NAME), Map.class, String.class, XC_MethodReplacement.returnConstant(false));
                Log.i(TAG, "hook matchVersion successfully");
            } catch (Throwable t) {
                Log.error(TAG, "hook matchVersion err:");
                Log.printStackTrace(TAG, t);
            }
            try {
                XposedHelpers.findAndHookMethod("com.alipay.mobile.quinox.LauncherActivity", classLoader, "onResume", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Log.i(TAG, "Activity onResume");
                        String targetUid = getUserId();
                        if (targetUid == null) {
                            Log.record("用户未登录");
                            Toast.show("用户未登录");
                            return;
                        }
                        if (!init) {
                            if (initHandler(true)) {
                                init = true;
                            }
                            return;
                        }
                        String currentUid = UserIdMap.getCurrentUid();
                        if (!targetUid.equals(currentUid)) {
                            if (currentUid != null) {
                                initHandler(true);
                                Log.record("用户已切换");
                                Toast.show("用户已切换");
                                return;
                            }
                            UserIdMap.initUser(targetUid);
                        }
                        if (offline) {
                            offline = false;
                            execHandler();
                            ((Activity) param.thisObject).finish();
                            Log.i(TAG, "Activity reLogin");
                        }
                    }
                });
                Log.i(TAG, "hook login successfully");
            } catch (Throwable t) {
                Log.error(TAG, "hook login err:");
                Log.printStackTrace(TAG, t);
            }
            try {
                XposedHelpers.findAndHookMethod("android.app.Service", classLoader, "onCreate", new XC_MethodHook() {

                    @SuppressLint({"WakelockTimeout", "UnsafeDynamicallyLoadedCode"})
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        // 1. 获取目标 Service 实例（appService 是 Service 子类，也是 Context 类型）
                        Service appService = (Service) param.thisObject;
                        if (!ClassUtil.CURRENT_USING_SERVICE.equals(appService.getClass().getCanonicalName())) {
                            return;// 非目标 Service，直接返回，保障只处理支付宝前台服务
                        }

                        // 2. 兜底赋值全局 context（对应 Kotlin appContext 的二次赋值）
                        context = appService.getApplicationContext(); // 获取应用全局上下文，更新全局变量
                        service = appService; // 存储 Service 实例，供后续复用

                        // 3. 调用 registerBroadcastReceiver，传入 Application Context
                        // 与 Application.attach 阶段保持同一个 Context，避免注销时 "Receiver not registered"
                        // 统一使用 Application Context 注册/注销，避免 Service 重建时用不同 Context 注销
                        // 导致 "Receiver not registered" 异常
                        registerBroadcastReceiver(context);

                        Log.i(TAG, "Service onCreate");
                        context = appService.getApplicationContext();
                        service = appService;
                        mainHandler = new Handler(Looper.getMainLooper());
                        checkHostPackage(context);
                        mainTask = BaseTask.newInstance("MAIN_TASK", new Runnable() {

                            private volatile long lastExecTime = 0;

                            @Override
                            public void run() {
                                if (!init) {
                                    return;
                                }
                                // 自动切号：切号中/轮次等待中不再启动新一轮任务
                                if (AccountSwitchController.isPaused()) {
                                    Log.record("自动切号🔄️ 暂停任务执行");
                                    return;
                                }
                                Log.record("应用版本：" + alipayVersion.getVersionString());
                                Log.record("模块版本：" + modelVersion + "（交流更新QQ群：694474777）");
                                Log.record("开始执行");
                                // 每轮信息日志空行分隔(扩展功能按钮的森林日志输出保持不变)
                                Log.infoNewLine();
                                try {
                                    int checkInterval = BaseModel.getCheckInterval().getValue();
                                    if (lastExecTime + 2000 > System.currentTimeMillis()) {
                                        Log.record("执行间隔较短，跳过执行");
                                        execDelayedHandler(checkInterval);
                                        return;
                                    }
                                    updateDay();
                                    String targetUid = getUserId();
                                    String currentUid = UserIdMap.getCurrentUid();
                                    if (targetUid == null || currentUid == null) {
                                        Log.record("用户为空，放弃执行");
                                        reLogin();
                                        return;
                                    }
                                    if (!targetUid.equals(currentUid)) {
                                        Log.record("开始切换用户");
                                        Toast.show("开始切换用户");
                                        reLogin();
                                        return;
                                    }
                                    // 自动统计被浇水与浇水情况(必须在账号一致性校验之后: 多账号切换时UserIdMap好友表已确认是当前账号的,getShowName才能正确转昵称)
                                    try {
                                        Status.getWateredFriendToday(true);
                                        Status.getWateringFriendToday(true);
                                    } catch (Throwable t) {
                                        Log.error(TAG, "自动统计浇水情况失败:");
                                        Log.printStackTrace(TAG, t);
                                    }
                                    lastExecTime = System.currentTimeMillis();
                                    try {
                                        FutureTask<Boolean> checkTask = new FutureTask<>(AntMemberRpcCall::check);
                                        Thread checkThread = new Thread(checkTask);
                                        checkThread.start();
                                        if (!checkTask.get(10, TimeUnit.SECONDS)) {
                                            long waitTime = 10000 - System.currentTimeMillis() + lastExecTime;
                                            if (waitTime > 0) {
                                                Thread.sleep(waitTime);
                                            }
                                            Log.record("执行失败：检查超时");
                                            Log.error("执行失败：检查超时");
                                            reLogin();
                                            return;
                                        }
                                        reLoginCount.set(0);
                                    } catch (InterruptedException | ExecutionException |
                                             TimeoutException e) {
                                        Log.record("执行失败：检查中断");
                                        Log.error("执行失败：检查中断");
                                        reLogin();
                                        return;
                                    } catch (Exception e) {
                                        Log.record("执行失败：检查异常");
                                        Log.error("执行失败：检查异常");
                                        reLogin();
                                        Log.printStackTrace(TAG, e);
                                        return;
                                    }
                                    TaskCommon.update();
                                    ModelTask.startAllTask(false);
                                    AccountSwitchController.onTasksStarted();
                                    lastExecTime = System.currentTimeMillis();

                                    try {
                                        List<String> execAtTimeList = BaseModel.getExecAtTimeList().getValue();
                                        if (execAtTimeList != null) {
                                            Calendar lastExecTimeCalendar = TimeUtil.getCalendarByTimeMillis(lastExecTime);
                                            Calendar nextExecTimeCalendar = TimeUtil.getCalendarByTimeMillis(lastExecTime + checkInterval);
                                            for (String execAtTime : execAtTimeList) {
                                                Calendar execAtTimeCalendar = TimeUtil.getTodayCalendarByTimeStr(execAtTime);
                                                if (execAtTimeCalendar != null && lastExecTimeCalendar.compareTo(execAtTimeCalendar) < 0 && nextExecTimeCalendar.compareTo(execAtTimeCalendar) > 0) {
                                                    Log.record("设置定时执行:" + execAtTime);
                                                    execDelayedHandler(execAtTimeCalendar.getTimeInMillis() - lastExecTime);
                                                    FileUtil.clearLog();
                                                    return;
                                                }
                                            }
                                        }
                                    } catch (Exception e) {
                                        Log.error(TAG, "execAtTime err:");
                                        Log.printStackTrace(TAG, e);
                                    }

                                    execDelayedHandler(checkInterval);
                                    FileUtil.clearLog();
                                } catch (Exception e) {
                                    Log.record("执行异常:");
                                    Log.error("执行异常:");
                                    Log.printStackTrace(e);
                                }
                            }
                        });
                        dayCalendar = Calendar.getInstance();
                        Statistics.load();
                        FriendWatch.load();
                        if (initHandler(true)) {
                            init = true;
                        }
                    }
                });
                Log.i(TAG, "hook service onCreate successfully");
            } catch (Throwable t) {
                Log.error(TAG, "hook service onCreate err:");
                Log.printStackTrace(TAG, t);
            }
            try {
                XposedHelpers.findAndHookMethod("android.app.Service", classLoader, "onDestroy", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Service service = (Service) param.thisObject;
                        if (!ClassUtil.CURRENT_USING_SERVICE.equals(service.getClass().getCanonicalName())) {
                            return;
                        }
                        Log.record("支付宝前台服务被销毁");
                        NotificationUtil.updateStatusText("支付宝前台服务被销毁");
                        destroyHandler(true);
                        FriendWatch.unload();
                        Statistics.unload();
                        restartByBroadcast();
                    }
                });
            } catch (Throwable t) {
                Log.error(TAG, "hook service onDestroy err:");
                Log.printStackTrace(TAG, t);
            }
            try {
                XposedHelpers.findAndHookMethod("com.alipay.mobile.common.fgbg.FgBgMonitorImpl", classLoader, "isInBackground", XC_MethodReplacement.returnConstant(false));
            } catch (Throwable t) {
                Log.error(TAG, "hook FgBgMonitorImpl method 1 err:");
                Log.printStackTrace(TAG, t);
            }
            try {
                XposedHelpers.findAndHookMethod("com.alipay.mobile.common.fgbg.FgBgMonitorImpl", classLoader, "isInBackground", boolean.class, XC_MethodReplacement.returnConstant(false));
            } catch (Throwable t) {
                Log.error(TAG, "hook FgBgMonitorImpl method 2 err:");
                Log.printStackTrace(TAG, t);
            }
            try {
                XposedHelpers.findAndHookMethod("com.alipay.mobile.common.fgbg.FgBgMonitorImpl", classLoader, "isInBackgroundV2", XC_MethodReplacement.returnConstant(false));
            } catch (Throwable t) {
                Log.error(TAG, "hook FgBgMonitorImpl method 3 err:");
                Log.printStackTrace(TAG, t);
            }
            try {
                XposedHelpers.findAndHookMethod("com.alipay.mobile.common.transport.utils.MiscUtils", classLoader, "isAtFrontDesk", classLoader.loadClass("android.content.Context"), XC_MethodReplacement.returnConstant(true));
                Log.i(TAG, "hook MiscUtils successfully");
            } catch (Throwable t) {
                Log.error(TAG, "hook MiscUtils err:");
                Log.printStackTrace(TAG, t);
            }
            hooked = true;
            Log.i(TAG, "load success: " + lpparam.packageName);
        } else if (ClassUtil.PACKAGE_NAME.equals(lpparam.packageName)) {
            // 支付宝非主进程（如小程序独立进程 :nebula/:tinyapp 等）：仅安装小程序网络记录hook，不动其他逻辑
            final ClassLoader remoteClassLoader = lpparam.classLoader;
            try {
                XposedBridge.log("[Sesame] mini process inject proc=" + processName);
            } catch (Throwable ignored) {
            }
            try {
                XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        String attachMsg = "小程序子进程attach[" + processName + "]";
                        try {
                            context = (Context) param.args[0];
                            classLoader = remoteClassLoader;
                            Log.debug(attachMsg);
                            XposedBridge.log("[Sesame] " + attachMsg);
                            // 跳过无业务流量的后台辅助进程（避免多余线程和日志噪音）
                            if (processName == null || !(processName.endsWith(":gpu_process")
                                    || processName.endsWith(":widgetProvider")
                                    || processName.endsWith(":push"))) {
                                // 注册子进程小游戏页面追踪与关闭广播，供自动退出小游戏使用
                                if (param.thisObject instanceof Application) {
                                    installMiniGameCloseSupport((Application) param.thisObject, processName);
                                }
                                // 立即尝试安装一次，开关未就绪时后台持续低频轮询等待热生效
                                scheduleMiniHookInstall();
                            }
                            // 子进程同样可能弹出验证弹窗，按开关安装拼图 Hook。
                            if (FeatureFlagStore.isSlideCaptchaEnabled()) {
                                PuzzleCaptchaHook.install(remoteClassLoader);
                                Log.i(TAG, "子进程拼图 Hook 已安装: " + processName);
                            }
                        } catch (Throwable t) {
                            try {
                                Log.debug(attachMsg + "失败: " + t.getMessage());
                                Log.error(attachMsg + "失败: " + t.getMessage());
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                });
            } catch (Throwable t) {
                try {
                    Log.debug("小程序抓包attach hook安装失败[" + processName + "]: " + t.getMessage());
                    Log.error("小程序抓包attach hook安装失败[" + processName + "]: " + t.getMessage());
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void hookAlipayAlertDialog(ClassLoader classLoader) {
        try {
            // 目标：Hook支付宝验证码/提示类对话框（CaptchaDialog）
            Class<?> alertDialogClass = XposedHelpers.findClass("com.alipay.rdssecuritysdk.v3.captcha.view.CaptchaDialog", classLoader);
            XposedHelpers.findAndHookMethod(alertDialogClass, "show", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {

                    // 1. 基础信息初始化（避免空指针）
                    Object dialogObj = param.thisObject;
                    String className = dialogObj.getClass().getName();
                    StringBuilder dialogAllInfo = new StringBuilder();
                    dialogAllInfo.append("===== 支付宝CaptchaDialog完整信息 =====\n");

                    // 2. 打印对话框核心类信息
                    dialogAllInfo.append("对话框类名：").append(dialogObj.getClass().getName()).append("\n");
                    dialogAllInfo.append("父类名：").append(dialogObj.getClass().getSuperclass().getName()).append("\n");
                    if (className.contains("alipay")) {
                        // 3. 获取对话框上下文（反射，兼容自定义Dialog）
                        try {
                            Field mContextField = dialogObj.getClass().getSuperclass().getDeclaredField("mContext");
                            mContextField.setAccessible(true);
                            Context context = (Context) mContextField.get(dialogObj);
                            dialogAllInfo.append("所属上下文：").append(context != null ? context.getClass().getName() : "null").append("\n");
                        } catch (Exception e) {
                            dialogAllInfo.append("所属上下文：获取失败 - ").append(e.getMessage()).append("\n");
                        }

                        // 4. 强转为Dialog（兼容非AlertDialog的自定义Dialog）
                        Dialog dialog = null;
                        if (dialogObj instanceof Dialog) {
                            dialog = (Dialog) dialogObj;
                        } else {
                            // 若不是Dialog子类，尝试反射获取Dialog实例（极端场景）
                            try {
                                Field dialogField = dialogObj.getClass().getDeclaredField("mDialog");
                                dialogField.setAccessible(true);
                                dialog = (Dialog) dialogField.get(dialogObj);
                            } catch (Exception e) {
                                dialogAllInfo.append("转换Dialog失败：").append(e.getMessage()).append("\n");
                            }
                        }

                        if (dialog != null) {
                            // 5. 获取系统标准ID的元素（标题、消息、按钮）
                            // 5.1 标题（android.R.id.title）
                            TextView titleView = dialog.findViewById(android.R.id.title);
                            String title = titleView != null ? titleView.getText().toString().trim() : "无标题/未找到系统标题ID";
                            dialogAllInfo.append("系统标题（title）：").append(title).append("\n");

                            // 5.2 消息文本（android.R.id.message）
                            TextView messageView = dialog.findViewById(android.R.id.message);
                            String message = messageView != null ? messageView.getText().toString().trim() : "无消息/未找到系统消息ID";
                            dialogAllInfo.append("系统消息（message）：").append(message).append("\n");

                            // 5.3 所有按钮（button1=确定、button2=取消、button3=中性）
                            TextView btn1 = dialog.findViewById(android.R.id.button1);
                            String btn1Text = btn1 != null ? btn1.getText().toString().trim() : "无确定按钮";
                            dialogAllInfo.append("确定按钮（button1）：").append(btn1Text).append("\n");

                            TextView btn2 = dialog.findViewById(android.R.id.button2);
                            String btn2Text = btn2 != null ? btn2.getText().toString().trim() : "无取消按钮";
                            dialogAllInfo.append("取消按钮（button2）：").append(btn2Text).append("\n");

                            TextView btn3 = dialog.findViewById(android.R.id.button3);
                            String btn3Text = btn3 != null ? btn3.getText().toString().trim() : "无中性按钮";
                            dialogAllInfo.append("中性按钮（button3）：").append(btn3Text).append("\n");

                            // 6. 遍历Dialog根布局，获取所有TextView文本（适配自定义布局）
                            dialogAllInfo.append("===== 自定义布局所有TextView内容 =====\n");
                            View rootView = dialog.getWindow().getDecorView().getRootView();
                            collectAllTextViewText(rootView, dialogAllInfo);
                        } else {
                            dialogAllInfo.append("Dialog实例为空，无法获取控件信息\n");
                        }

                        // 7. 打印完整日志（核心：所有元素内容）
                        Log.i(TAG, dialogAllInfo.toString());

                        // 8. 阻止对话框显示（无论内容是什么，都拦截；也可加文本判断）
                        if (dialogAllInfo.length() > 0) { // 先判断是否有内容
                            Log.record("页面内容：" + dialogAllInfo.toString());
                            if (dialogAllInfo.toString().contains("请检查是否使用了代理软件或VPN") || dialogAllInfo.toString().contains("访问被拒绝")) {
                                Log.record("包含指定字符");
                                param.setResult(null);
                            }
                        }
                        Log.i(TAG, "已拦截CaptchaDialog显示");
                        Log.record("已拦截CaptchaDialog显示");
                    }
                }
            });

            Log.i(TAG, "支付宝CaptchaDialog Hook成功（类加载完成）");
            Log.record("支付宝CaptchaDialog Hook成功（类加载完成）");
        } catch (Throwable t) {
            Log.error(t.toString());
            Log.record("支付宝CaptchaDialog Hook失败：" + t.getMessage());
            Log.error("支付宝CaptchaDialog Hook失败：" + t.getMessage());
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 递归遍历View树，收集所有TextView的文本内容（适配自定义布局）
     *
     * @param rootView 根布局
     * @param info     拼接日志的StringBuilder
     */
    private void collectAllTextViewText(View rootView, StringBuilder info) {
        if (rootView instanceof ViewGroup) {
            ViewGroup viewGroup = (ViewGroup) rootView;
            // 遍历ViewGroup的所有子View
            for (int i = 0; i < viewGroup.getChildCount(); i++) {
                View child = viewGroup.getChildAt(i);
                collectAllTextViewText(child, info); // 递归
            }
        } else if (rootView instanceof TextView) {
            // 是TextView，记录ID（若有）和文本
            TextView textView = (TextView) rootView;
            String viewId = textView.getId() != View.NO_ID ? rootView.getResources().getResourceEntryName(textView.getId()) : "无ID";
            String text = textView.getText().toString().trim();
            if (!text.isEmpty()) { // 只记录非空文本
                info.append("TextView(ID: ").append(viewId).append(")：").append(text).append("\n");
            }
        }
    }

    private static void setWakenAtTimeAlarm() {
        try {
            unsetWakenAtTimeAlarm();
            try {
                PendingIntent pendingIntent = PendingIntent.getBroadcast(context, 0, new Intent("com.eg.android.AlipayGphone.sesame.execute"), getPendingIntentFlag());
                Calendar calendar = Calendar.getInstance();
                calendar.add(Calendar.DAY_OF_MONTH, 1);
                calendar.set(Calendar.HOUR_OF_DAY, 0);
                calendar.set(Calendar.MINUTE, 0);
                calendar.set(Calendar.SECOND, 0);
                calendar.set(Calendar.MILLISECOND, 0);
                if (setAlarmTask(calendar.getTimeInMillis(), pendingIntent)) {
                    alarm0Pi = pendingIntent;
                    Log.record("设置定时唤醒:0|000000");
                }
            } catch (Exception e) {
                Log.error(TAG, "setWakenAt0 err:");
                Log.printStackTrace(TAG, e);
            }
            List<String> wakenAtTimeList = BaseModel.getWakenAtTimeList().getValue();
            if (wakenAtTimeList != null && !wakenAtTimeList.isEmpty()) {
                Calendar nowCalendar = Calendar.getInstance();
                for (int i = 1, len = wakenAtTimeList.size(); i < len; i++) {
                    try {
                        String wakenAtTime = wakenAtTimeList.get(i);
                        Calendar wakenAtTimeCalendar = TimeUtil.getTodayCalendarByTimeStr(wakenAtTime);
                        if (wakenAtTimeCalendar != null) {
                            if (wakenAtTimeCalendar.compareTo(nowCalendar) > 0) {
                                PendingIntent wakenAtTimePendingIntent = PendingIntent.getBroadcast(context, i, new Intent("com.eg.android.AlipayGphone.sesame.execute"), getPendingIntentFlag());
                                if (setAlarmTask(wakenAtTimeCalendar.getTimeInMillis(), wakenAtTimePendingIntent)) {
                                    String wakenAtTimeKey = i + "|" + wakenAtTime;
                                    wakenAtTimeAlarmMap.put(wakenAtTimeKey, wakenAtTimePendingIntent);
                                    Log.record("设置定时唤醒:" + wakenAtTimeKey);
                                }
                            }
                        }
                    } catch (Exception e) {
                        Log.error(TAG, "setWakenAtTime err:");
                        Log.printStackTrace(TAG, e);
                    }
                }
            }
        } catch (Exception e) {
            Log.error(TAG, "setWakenAtTimeAlarm err:");
            Log.printStackTrace(TAG, e);
        }
    }

    private static void unsetWakenAtTimeAlarm() {
        try {
            for (Map.Entry<String, PendingIntent> entry : wakenAtTimeAlarmMap.entrySet()) {
                try {
                    String wakenAtTimeKey = entry.getKey();
                    PendingIntent wakenAtTimePendingIntent = entry.getValue();
                    if (unsetAlarmTask(wakenAtTimePendingIntent)) {
                        wakenAtTimeAlarmMap.remove(wakenAtTimeKey);
                        Log.record("取消定时唤醒:" + wakenAtTimeKey);
                    }
                } catch (Exception e) {
                    Log.error(TAG, "unsetWakenAtTime err:");
                    Log.printStackTrace(TAG, e);
                }
            }
            try {
                if (unsetAlarmTask(alarm0Pi)) {
                    alarm0Pi = null;
                    Log.record("取消定时唤醒:0|000000");
                }
            } catch (Exception e) {
                Log.error(TAG, "unsetWakenAt0 err:");
                Log.printStackTrace(TAG, e);
            }
        } catch (Exception e) {
            Log.error(TAG, "unsetWakenAtTimeAlarm err:");
            Log.printStackTrace(TAG, e);
        }
    }

    /** 保活 Rimet（钉钉）：按 config_common.json 的开关与间隔，定时检查并尝试拉起。 */
    private static void startKeepAliveRimet() {
        try {
            if (context == null || processName == null
                    || !processName.equals(context.getPackageName())) {
                return;
            }
            java.io.File ownHeartbeat =
                    new java.io.File(FileUtil.MAIN_DIRECTORY_FILE, "keepalive_heartbeat");
            java.io.File otherHeartbeat = KeepAliveHelper.getDingTalkHeartbeatFile();
            // 钉钉主进程里稳定存在的导出接收器（7.6.55 / 8.2.0 / 9.0.5 均核对过）
            java.util.List<KeepAliveHelper.WakeTarget> targets = new java.util.ArrayList<>();
            targets.add(new KeepAliveHelper.WakeTarget("com.alibaba.android.rimet",
                    "com.alibaba.android.smallwidgetsdk.checkin.CheckInWidgetProvider",
                    "dingtalk.appwidget.action.DINGTALK_APPWIDGET_UPDATE"));
            targets.add(new KeepAliveHelper.WakeTarget("com.alibaba.android.rimet",
                    "com.alibaba.android.smallwidgetsdk.general.GeneralDynamicWidgetProvider",
                    "dingtalk.appwidget.action.DINGTALK_APPWIDGET_UPDATE"));
            targets.add(new KeepAliveHelper.WakeTarget("com.alibaba.android.rimet",
                    "com.alibaba.android.calendar.appwidget.provider.TodayCalendarWidgetProvider",
                    "dingtalk.appwidget.action.DINGTALK_APPWIDGET_UPDATE"));
            KeepAliveHelper.start(context, "com.alibaba.android.rimet",
                    ownHeartbeat, otherHeartbeat, targets,
                    new KeepAliveHelper.Source() {
                        @Override
                        public boolean enabled() {
                            return AccountSwitchConfig.isKeepAliveRimetEnabled();
                        }

                        @Override
                        public int intervalMinutes() {
                            return AccountSwitchConfig.getKeepAliveIntervalMinutes();
                        }
                    },
                    message -> Log.record("KeepAlive Rimet " + message));
        } catch (Throwable t) {
            Log.record("KeepAlive Rimet 启动失败: " + t);
            Log.printStackTrace("KeepAlive Rimet#启动失败", t);
        }
    }

    @SuppressLint("WakelockTimeout")
    private synchronized Boolean initHandler(Boolean force) {
        return initHandler(force, true);
    }

    /**
     * @param startMain false 时只加载账号配置、不启动任务（用于切号轮次等待）。
     */
    @SuppressLint("WakelockTimeout")
    private synchronized Boolean initHandler(Boolean force, Boolean startMain) {
        if (service == null) {
            return false;
        }

        destroyHandler(force);
        try {
            if (force) {
                String userId = getUserId();
                if (userId == null) {
                    Log.record("用户未登录");
                    Toast.show("用户未登录");
                    return false;
                }
                if (!PermissionUtil.checkAlarmPermissions()) {
                    Log.record("支付宝无闹钟权限");
                    mainHandler.postDelayed(() -> {
                        if (!PermissionUtil.checkOrRequestAlarmPermissions(context)) {
                            android.widget.Toast.makeText(context, "请授予支付宝使用闹钟权限", android.widget.Toast.LENGTH_SHORT).show();
                        }
                    }, 2000);
                    return false;
                }

                //调用 startIfNeeded 方法，参数与 Kotlin 保持一致
                ModuleHttpServerManager.getInstance().startIfNeeded(8080, "ET3vB^#td87sQqKaY*eMUJXP", processName, "com.eg.android.AlipayGphone");

                UserIdMap.initUser(userId);
                Model.initAllModel();
                // 释放 APK 内置使用说明到支付宝侧 sesame 根目录(与 log 平级), 固定文件名 使用说明.md 并清理历史版本文件
                try {
                    FileUtil.releaseUserGuide(FileUtil.openUserGuideAsset());
                } catch (Throwable ignored) {
                }
                Log.record("模块版本：" + modelVersion);
                Log.record("开始加载");
                ConfigV2.load(userId);
                // 后台安装 Hook，避免 initHandler 在主线程执行时阻塞界面
                scheduleFeatureHooks();
                // 启动时读取支付宝登录账号并合并到公共配置（已有顺序不变，新账号追加）
                // 放到后台线程延迟执行：反射调用支付宝服务不能在主线程做，否则会卡住宿主
                AccountSwitchController.configure(accountSwitchHost);
                AccountSwitchController.requestAccountSync();
                startKeepAliveRimet();

                boolean enableModule = Model.getModel(BaseModel.class).getEnableField().getValue();
                if (!enableModule) {
                    Log.record("芝麻粒已禁用");
                    Toast.show("芝麻粒已禁用");
                    return false;
                }
                if (BaseModel.getBatteryPerm().getValue() && !init && !PermissionUtil.checkBatteryPermissions()) {
                    Log.record("支付宝无始终在后台运行权限");
                    mainHandler.postDelayed(() -> {
                        if (!PermissionUtil.checkOrRequestBatteryPermissions(context)) {
                            android.widget.Toast.makeText(context, "请授予支付宝终在后台运行权限", android.widget.Toast.LENGTH_SHORT).show();
                        }
                    }, 2000);
                }
                if (BaseModel.getNewRpc().getValue()) {
                    rpcBridge = new NewRpcBridge();
                } else {
                    rpcBridge = new OldRpcBridge();
                }
                rpcBridge.load();
                rpcVersion = rpcBridge.getVersion();
                // 抓取支付宝小程序网络请求/响应数据（未开启时后台低频监听，打开开关后自动热装）
                scheduleMiniHookInstall();
                if (BaseModel.getStayAwake().getValue()) {
                    try {
                        PowerManager pm = (PowerManager) service.getSystemService(Context.POWER_SERVICE);
                        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, service.getClass().getName());
                        wakeLock.acquire();
                    } catch (Throwable t) {
                        Log.printStackTrace(t);
                    }
                }
                setWakenAtTimeAlarm();
                if (BaseModel.getNewRpc().getValue() && BaseModel.getDebugMode().getValue()) {
                    try {
                        rpcRequestUnhook = XposedHelpers.findAndHookMethod("com.alibaba.ariver.commonability.network.rpc.RpcBridgeExtension", classLoader, "rpc", String.class, boolean.class, boolean.class, String.class, classLoader.loadClass(ClassUtil.JSON_OBJECT_NAME), String.class, classLoader.loadClass(ClassUtil.JSON_OBJECT_NAME), boolean.class, boolean.class, int.class, boolean.class, String.class, classLoader.loadClass("com.alibaba.ariver.app.api.App"), classLoader.loadClass("com.alibaba.ariver.app.api.Page"), classLoader.loadClass("com.alibaba.ariver.engine.api.bridge.model.ApiContext"), classLoader.loadClass("com.alibaba.ariver.engine.api.bridge.extension" + ".BridgeCallback"), new XC_MethodHook() {

                            @SuppressLint("WakelockTimeout")
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                                Object[] args = param.args;
                                Object object = args[15];
                                Object[] recordArray = new Object[4];
                                recordArray[0] = System.currentTimeMillis();
                                recordArray[1] = args[0];
                                recordArray[2] = args[4];
                                rpcHookMap.put(object, recordArray);
                                // 顺手捕获玩赚签到 doSign 的 requestData（含 antcaptcha token）供模块兜底复用
                                if (args[0] instanceof String && args[4] instanceof String) {
                                    try {
                                        io.github.Dragon813.sesame.model.task.wanzhuan.WanzhuanTokenStore.captureFromRpc((String) args[0], (String) args[4]);
                                    } catch (Throwable ignored) {
                                    }
                                }
                            }

                            @SuppressLint("WakelockTimeout")
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                                Object object = param.args[15];
                                Object[] recordArray = rpcHookMap.remove(object);
                                if (recordArray != null) {
                                    Log.debug("记录\n时间: " + recordArray[0] + "\n方法: " + recordArray[1] + "\n参数: " + recordArray[2] + "\n数据: " + recordArray[3] + "\n");
                                } else {
                                    Log.debug("删除记录ID: " + object.hashCode());
                                }
                            }

                        });
                        Log.i(TAG, "hook record request successfully");
                    } catch (Throwable t) {
                        Log.error(TAG, "hook record request err:");
                        Log.printStackTrace(TAG, t);
                    }
                    try {
                        rpcResponseUnhook = XposedHelpers.findAndHookMethod("com.alibaba.ariver.engine.common.bridge.internal.DefaultBridgeCallback", classLoader, "sendJSONResponse", classLoader.loadClass(ClassUtil.JSON_OBJECT_NAME), new XC_MethodHook() {

                            @SuppressLint("WakelockTimeout")
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                                Object object = param.thisObject;
                                Object[] recordArray = rpcHookMap.get(object);
                                if (recordArray != null) {
                                    recordArray[3] = String.valueOf(param.args[0]);
                                }
                            }

                        });
                        Log.i(TAG, "hook record response successfully");
                    } catch (Throwable t) {
                        Log.error(TAG, "hook record response err:");
                        Log.printStackTrace(TAG, t);
                    }
                }
                NotificationUtil.start(service);
                Model.bootAllModel(classLoader);
                Status.load();
                TokenConfig.load();
                updateDay();
                BaseModel.initData();
                BaseModel.initRpcRequest();
                Log.record("加载完成");
                Log.record("解除登录账号数限制：" + (FeatureFlagStore.isUnlockAccountLimitEnabled() ? "已开启" : "已关闭"));
                Log.record("自动切换登录账号：" + (AccountSwitchConfig.isAccountSwitchEnabled() ? "已开启" : "已关闭")
                        + "，切号间隔：" + AccountSwitchConfig.getAccountSwitchIntervalMinutes() + " 分钟"
                        + "，轮次间隔：" + AccountSwitchConfig.getAccountSwitchRoundIntervalMinutes() + " 分钟"
                        + "，账号数：" + AccountSwitchConfig.getSwitchEnabledAccounts().size()
                        + "/" + AccountSwitchConfig.getAccountSwitchAccounts().size());
                Toast.show("芝麻粒加载成功");
            }
            offline = false;
            if (startMain) {
                AccountSwitchController.onAccountRunStarted(getUserId());
                execHandler();
            }
            return true;
        } catch (Throwable th) {
            Log.error(TAG, "startHandler err:");
            Log.printStackTrace(TAG, th);
            Toast.show("芝麻粒加载失败");
            return false;
        }
    }

    private synchronized static void destroyHandler(Boolean force) {
        try {
            if (force) {
                if (service != null) {
                    stopHandler();
                    BaseModel.destroyData();
                    Status.unload();
                    NotificationUtil.stop();
                    RpcIntervalLimit.clearIntervalLimit();
                    ConfigV2.unload();
                    Model.destroyAllModel();
                    UserIdMap.unload();
                }
                if (rpcResponseUnhook != null) {
                    try {
                        rpcResponseUnhook.unhook();
                    } catch (Exception e) {
                        Log.printStackTrace(e);
                    }
                }
                if (rpcRequestUnhook != null) {
                    try {
                        rpcRequestUnhook.unhook();
                    } catch (Exception e) {
                        Log.printStackTrace(e);
                    }
                }
                if (wakeLock != null) {
                    wakeLock.release();
                    wakeLock = null;
                }
                if (rpcBridge != null) {
                    rpcVersion = null;
                    rpcBridge.unload();
                    rpcBridge = null;
                }
            } else {
                ModelTask.stopAllTask();
            }
        } catch (Throwable th) {
            Log.error(TAG, "stopHandler err:");
            Log.printStackTrace(TAG, th);
        }
    }

    private static void execHandler() {
        mainTask.startTask(false);
    }

    private static void execDelayedHandler(long delayMillis) {
        if (delayedExecRunnable != null) {
            mainHandler.removeCallbacks(delayedExecRunnable);
        }
        delayedExecRunnable = () -> mainTask.startTask(false);
        mainHandler.postDelayed(delayedExecRunnable, delayMillis);
        try {
            NotificationUtil.updateNextExecText(System.currentTimeMillis() + delayMillis);
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
    }

    private static void stopHandler() {
        if (mainHandler != null && delayedExecRunnable != null) {
            mainHandler.removeCallbacks(delayedExecRunnable);
            delayedExecRunnable = null;
        }
        mainTask.stopTask();
        ModelTask.stopAllTask();
    }

    public static void updateDay() {
        Calendar nowCalendar = Calendar.getInstance();
        try {
            int nowYear = nowCalendar.get(Calendar.YEAR);
            int nowMonth = nowCalendar.get(Calendar.MONTH);
            int nowDay = nowCalendar.get(Calendar.DAY_OF_MONTH);
            if (dayCalendar.get(Calendar.YEAR) != nowYear || dayCalendar.get(Calendar.MONTH) != nowMonth || dayCalendar.get(Calendar.DAY_OF_MONTH) != nowDay) {
                dayCalendar = (Calendar) nowCalendar.clone();
                dayCalendar.set(Calendar.HOUR_OF_DAY, 0);
                dayCalendar.set(Calendar.MINUTE, 0);
                dayCalendar.set(Calendar.SECOND, 0);
                Log.record("日期更新为：" + nowYear + "-" + (nowMonth + 1) + "-" + nowDay);
                setWakenAtTimeAlarm();
            }
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
        try {
            Statistics.save(nowCalendar);
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
        try {
            Status.save(nowCalendar);
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
        try {
            FriendWatch.updateDay();
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
    }

    @SuppressLint({"ScheduleExactAlarm", "MissingPermission"})
    private static Boolean setAlarmTask(long triggerAtMillis, PendingIntent operation) {
        try {
            AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, operation);
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAtMillis, operation);
            }
            Log.i("setAlarmTask triggerAtMillis:" + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(triggerAtMillis) + " operation:" + (operation == null ? "" : operation.toString()));
            return true;
        } catch (Throwable th) {
            Log.error(TAG, "setAlarmTask err:");
            Log.printStackTrace(TAG, th);
        }
        return false;
    }

    private static Boolean unsetAlarmTask(PendingIntent operation) {
        try {
            if (operation != null) {
                AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
                alarmManager.cancel(operation);
            }
            return true;
        } catch (Throwable th) {
            Log.error(TAG, "unsetAlarmTask err:");
            Log.printStackTrace(TAG, th);
        }
        return false;
    }

    public static String requestString(RpcEntity rpcEntity) {
        return rpcBridge.requestString(rpcEntity, 3, -1);
    }

    public static String requestString(RpcEntity rpcEntity, int tryCount, int retryInterval) {
        return rpcBridge.requestString(rpcEntity, tryCount, retryInterval);
    }

    public static String requestString(String method, String data) {
        if (rpcBridge == null) {
            return null;
        }
        return rpcBridge.requestString(method, data);
    }

    public static String requestString(String method, String data, String relation) {
        return rpcBridge.requestString(method, data, relation);
    }


    public static String requestString(String method, String data, int tryCount, int retryInterval) {
        return rpcBridge.requestString(method, data, tryCount, retryInterval);
    }

    public static String requestString(String method, String data, String relation, int tryCount, int retryInterval) {
        return rpcBridge.requestString(method, data, relation, tryCount, retryInterval);
    }

    /** 原样信封发送（不做字段加工），用于复现手点抓包的真实请求；桥接不支持时返回 null。 */
    public static String requestRawEnvelope(String method, String envelopeJson) {
        if (rpcBridge == null) {
            return null;
        }
        return rpcBridge.requestRawEnvelope(method, envelopeJson);
    }

    /** 返回宿主全局上下文，与源项目 getAlipayContext 等价，减少移植代码改动。 */
    public static Context getAlipayContext() {
        return context;
    }

    public static final String ACTION_CLOSE_MINI_GAME = "com.eg.android.AlipayGphone.sesame.closeMiniGame";
    private static final AtomicBoolean miniGameCloseRegistered = new AtomicBoolean(false);
    private static final CopyOnWriteArrayList<WeakReference<Activity>> LITE_ACTIVITIES = new CopyOnWriteArrayList<>();

    /**
     * 在支付宝小程序/小游戏子进程（如 :lite1/:lite2）注册 Activity 生命周期追踪与关闭广播，
     * 收到主进程发出的 ACTION_CLOSE_MINI_GAME 后立即关闭当前子进程中的小游戏页面。
     */
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private static void installMiniGameCloseSupport(Application app, final String procName) {
        if (app == null || !miniGameCloseRegistered.compareAndSet(false, true)) {
            return;
        }
        try {
            app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                private void track(Activity activity) {
                    if (activity == null) {
                        return;
                    }
                    for (WeakReference<Activity> ref : LITE_ACTIVITIES) {
                        Activity existing = ref.get();
                        if (existing == null) {
                            LITE_ACTIVITIES.remove(ref);
                        } else if (existing == activity) {
                            return;
                        }
                    }
                    LITE_ACTIVITIES.add(new WeakReference<>(activity));
                }

                private void untrack(Activity activity) {
                    for (WeakReference<Activity> ref : LITE_ACTIVITIES) {
                        Activity existing = ref.get();
                        if (existing == null || existing == activity) {
                            LITE_ACTIVITIES.remove(ref);
                        }
                    }
                }

                @Override
                public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                    track(activity);
                }

                @Override
                public void onActivityStarted(Activity activity) {
                    track(activity);
                }

                @Override
                public void onActivityResumed(Activity activity) {
                    track(activity);
                }

                @Override
                public void onActivityPaused(Activity activity) {
                }

                @Override
                public void onActivityStopped(Activity activity) {
                }

                @Override
                public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
                }

                @Override
                public void onActivityDestroyed(Activity activity) {
                    untrack(activity);
                }
            });

            BroadcastReceiver closeReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    new Handler(Looper.getMainLooper()).post(() -> {
                        for (WeakReference<Activity> ref : LITE_ACTIVITIES) {
                            Activity act = ref.get();
                            if (act == null) {
                                LITE_ACTIVITIES.remove(ref);
                                continue;
                            }
                            if (!act.isFinishing() && !act.isDestroyed()) {
                                try {
                                    Log.i(TAG, "小程序子进程[" + procName + "]关闭小游戏页面: " + act.getClass().getName());
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                                        act.finishAndRemoveTask();
                                    } else {
                                        act.finish();
                                    }
                                } catch (Throwable t) {
                                    try {
                                        act.finish();
                                    } catch (Throwable ignored) {
                                    }
                                }
                            }
                        }
                    });
                }
            };
            IntentFilter filter = new IntentFilter(ACTION_CLOSE_MINI_GAME);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(closeReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                app.registerReceiver(closeReceiver, filter);
            }
        } catch (Throwable t) {
            miniGameCloseRegistered.set(false);
            Log.error(TAG, "注册子进程小游戏关闭监听失败[" + procName + "]: " + t.getMessage());
        }
    }

    /**
     * 关闭当前打开的小游戏/小程序页面并回到支付宝主界面：
     * 1. 调用支付宝 MicroApplicationContext.finishApp("", appId, null)；
     * 2. 向所有 :lite* 子进程广播 ACTION_CLOSE_MINI_GAME 结束小游戏 Activity；
     * 3. 若主进程顶部为 XRiver/Nebula/H5 小程序页面则一并 finish；
     * 4. 350ms 后将支付宝主界面拉回前台，确保后续小游戏拉起不被后台限制拦截。
     */
    public static void closeMiniGame(final String appId) {
        try {
            if (mainHandler != null) {
                mainHandler.post(() -> {
                    if (appId != null && !appId.isEmpty()) {
                        try {
                            Object mac = getMicroApplicationContext();
                            if (mac != null) {
                                XposedHelpers.callMethod(mac, "finishApp", "", appId, null);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    try {
                        Activity top = SimplePageManager.getTopActivity();
                        if (top != null && !top.isFinishing() && !top.isDestroyed()) {
                            String name = top.getClass().getName().toLowerCase(Locale.ROOT);
                            if (!name.contains("alipaylogin")
                                    && (name.contains("xriver") || name.contains("nebula")
                                    || name.contains("tiny") || name.contains("paladin")
                                    || name.contains("ariver") || name.contains("h5activity")
                                    || name.contains("game"))) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                                    top.finishAndRemoveTask();
                                } else {
                                    top.finish();
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                });
            }
            if (context != null) {
                Intent closeIntent = new Intent(ACTION_CLOSE_MINI_GAME);
                closeIntent.setPackage(ClassUtil.PACKAGE_NAME);
                if (appId != null) {
                    closeIntent.putExtra("appId", appId);
                }
                context.sendBroadcast(closeIntent);
            }
            if (mainHandler != null && context != null) {
                mainHandler.postDelayed(() -> {
                    try {
                        Intent launch = context.getPackageManager().getLaunchIntentForPackage(ClassUtil.PACKAGE_NAME);
                        if (launch != null) {
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                            context.startActivity(launch);
                        }
                    } catch (Throwable ignored) {
                    }
                }, 350L);
            }
        } catch (Throwable t) {
            Log.error(TAG, "closeMiniGame err: " + t.getMessage());
        }
    }


    public static RpcEntity requestObject(RpcEntity rpcEntity) {
        return rpcBridge.requestObject(rpcEntity, 3, -1);
    }

    public static RpcEntity requestObject(RpcEntity rpcEntity, int tryCount, int retryInterval) {
        return rpcBridge.requestObject(rpcEntity, tryCount, retryInterval);
    }

    public static RpcEntity requestObject(String method, String data) {
        return rpcBridge.requestObject(method, data);
    }

    public static RpcEntity requestObject(String method, String data, String relation) {
        return rpcBridge.requestObject(method, data, relation);
    }


    public static RpcEntity requestObject(String method, String data, int tryCount, int retryInterval) {
        return rpcBridge.requestObject(method, data, tryCount, retryInterval);
    }

    public static RpcEntity requestObject(String method, String data, String relation, int tryCount, int retryInterval) {
        return rpcBridge.requestObject(method, data, relation, tryCount, retryInterval);
    }


    public static void reLoginByBroadcast() {
        try {
            context.sendBroadcast(new Intent("com.eg.android.AlipayGphone.sesame.reLogin"));
        } catch (Throwable th) {
            Log.error(TAG, "sesame sendBroadcast reLogin err:");
            Log.printStackTrace(TAG, th);
        }
    }

    public static void restartByBroadcast() {
        try {
            context.sendBroadcast(new Intent("com.eg.android.AlipayGphone.sesame.restart"));
        } catch (Throwable th) {
            Log.error(TAG, "sesame sendBroadcast restart err:");
            Log.printStackTrace(TAG, th);
        }
    }

    private static int getPendingIntentFlag() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT;
        } else {
            return PendingIntent.FLAG_UPDATE_CURRENT;
        }
    }

    public static Object getMicroApplicationContext() {
        if (microApplicationContextObject == null) {
            return microApplicationContextObject = XposedHelpers.callMethod(XposedHelpers.callStaticMethod(XposedHelpers.findClass("com.alipay.mobile.framework.AlipayApplication", classLoader), "getInstance"), "getMicroApplicationContext");
        }
        return microApplicationContextObject;
    }

    public static Object getServiceObject(String service) {
        try {
            return XposedHelpers.callMethod(getMicroApplicationContext(), "findServiceByInterface", service);
        } catch (Throwable th) {
            Log.error(TAG, "getServiceObject err");
            Log.printStackTrace(TAG, th);
        }
        return null;
    }

    public static Object getUserObject() {
        try {
            return XposedHelpers.callMethod(getServiceObject(XposedHelpers.findClass("com.alipay.mobile.personalbase.service.SocialSdkContactService", classLoader).getName()), "getMyAccountInfoModelByLocal");
        } catch (Throwable th) {
            Log.error(TAG, "getUserObject err");
            Log.printStackTrace(TAG, th);
        }
        return null;
    }

    public static String getUserId() {
        try {
            Object userObject = getUserObject();
            if (userObject != null) {
                return (String) XposedHelpers.getObjectField(userObject, "userId");
            }
        } catch (Throwable th) {
            Log.error(TAG, "getUserId err");
            Log.printStackTrace(TAG, th);
        }
        return null;
    }

    public static void reLogin() {
        mainHandler.post(() -> {
            if (reLoginCount.get() < 5) {
                execDelayedHandler(reLoginCount.getAndIncrement() * 5000L);
            } else {
                execDelayedHandler(Math.max(BaseModel.getCheckInterval().getValue(), 180_000));
            }
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setClassName(ClassUtil.PACKAGE_NAME, ClassUtil.CURRENT_USING_ACTIVITY);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            offline = true;
            context.startActivity(intent);
        });
    }


    private class AlipayBroadcastReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            Log.i("sesame broadcast action:" + action + " intent:" + intent);
            if (action != null) {
                switch (action) {
                    case "com.eg.android.AlipayGphone.sesame.restart":
                        String userId = intent.getStringExtra("userId");
                        if (StringUtil.isEmpty(userId) || Objects.equals(UserIdMap.getCurrentUid(), userId)) {
                            BroadcastReceiver.PendingResult r = goAsync();
                            new Thread(() -> {
                                try {
                                    initHandler(true);
                                } catch (Throwable th) {
                                    Log.printStackTrace(TAG, th);
                                }
                                r.finish();
                            }, "Sesame-Restart").start();
                        }
                        break;
                    case "com.eg.android.AlipayGphone.sesame.execute":
                        BroadcastReceiver.PendingResult r2 = goAsync();
                        new Thread(() -> {
                            try {
                                initHandler(false);
                            } catch (Throwable th) {
                                Log.printStackTrace(TAG, th);
                            }
                            r2.finish();
                        }, "Sesame-Execute").start();
                        break;
                    case "com.eg.android.AlipayGphone.sesame.reLogin":
                        reLogin();
                        break;
                    case "com.eg.android.AlipayGphone.sesame.status":
                        try {
                            // 定向回包, 避免隐式广播被拦截或延迟
                            Intent statusReply = new Intent("io.github.Dragon813.sesame.status");
                            statusReply.setPackage(BuildConfig.APPLICATION_ID);
                            context.sendBroadcast(statusReply);
                        } catch (Throwable th) {
                            Log.error(TAG, "sesame sendBroadcast status err:");
                            Log.printStackTrace(TAG, th);
                        }
                        break;
                    case "com.eg.android.AlipayGphone.sesame.rpctest":
                        try {
                            String method = intent.getStringExtra("method");
                            String data = intent.getStringExtra("data");
                            String type = intent.getStringExtra("type");
                            TestRpc.start(method, data, type);
                        } catch (Throwable th) {
                            Log.error(TAG, "sesame rpctest err:");
                            Log.printStackTrace(TAG, th);
                        }
                        break;
                    case "com.eg.android.AlipayGphone.sesame.deleteFriend": {
                        // 好友统计列表长按删除: 真正调用支付宝通讯录删除接口, 完成后回包给设置页
                        BroadcastReceiver.PendingResult r4 = goAsync();
                        String deleteUserId = intent.getStringExtra("userId");
                        String deleteAccount = intent.getStringExtra("account");
                        String deleteName = intent.getStringExtra("name");
                        new Thread(() -> {
                            boolean success = false;
                            String message = "";
                            try {
                                if (StringUtil.isEmpty(deleteUserId)) {
                                    message = "缺少好友ID";
                                } else if (FriendCleanup.deleteFriendNow(deleteUserId, deleteAccount, deleteName)) {
                                    success = true;
                                } else {
                                    message = "删除失败，请确认好友关系正常";
                                }
                            } catch (Throwable th) {
                                Log.error(TAG, "sesame deleteFriend err:");
                                Log.printStackTrace(TAG, th);
                                message = "删除失败：" + th.getMessage();
                            }
                            try {
                                Intent reply = new Intent("io.github.Dragon813.sesame.deleteFriend");
                                reply.setPackage(BuildConfig.APPLICATION_ID);
                                reply.putExtra("success", success);
                                reply.putExtra("userId", deleteUserId);
                                reply.putExtra("message", message);
                                context.sendBroadcast(reply);
                            } catch (Throwable th) {
                                Log.error(TAG, "sesame deleteFriend reply err:");
                                Log.printStackTrace(TAG, th);
                            }
                            r4.finish();
                        }, "Sesame-DeleteFriend").start();
                        break;
                    }
                    case "com.eg.android.AlipayGphone.sesame.energyDynamic": {
                        // 设置页手动同步: 拉取森林能量动态写入支付宝日志, 完成后回包
                        BroadcastReceiver.PendingResult r3 = goAsync();
                        new Thread(() -> {
                            boolean success = false;
                            int lines = 0;
                            String message = "";
                            String uid = "";
                            try {
                                uid = UserIdMap.getCurrentUid();
                                if (StringUtil.isEmpty(uid)) {
                                    message = "支付宝未登录";
                                } else {
                                    lines = AntForestV2.syncEnergyDynamicLog(uid);
                                    success = true;
                                }
                            } catch (Throwable th) {
                                Log.error(TAG, "sesame energyDynamic err:");
                                Log.printStackTrace(TAG, th);
                                message = "获取能量动态失败";
                            }
                            try {
                                // 定向回包给模块设置页, 避免隐式广播被拦截或延迟
                                Intent reply = new Intent("io.github.Dragon813.sesame.energyDynamic");
                                reply.setPackage(BuildConfig.APPLICATION_ID);
                                reply.putExtra("success", success);
                                reply.putExtra("lines", lines);
                                reply.putExtra("message", message);
                                // 回传实际查询的支付宝账号, 与是否绑定钉钉账号无关
                                reply.putExtra("uid", uid);
                                context.sendBroadcast(reply);
                            } catch (Throwable th) {
                                Log.error(TAG, "sesame energyDynamic reply err:");
                                Log.printStackTrace(TAG, th);
                            }
                            r3.finish();
                        }, "Sesame-EnergyDynamic").start();
                        break;
                    }
                }
            }
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerBroadcastReceiver(Context context) {
        try {
            if (broadcastReceiverRegistered && broadcastReceiver != null) {
                try {
                    context.unregisterReceiver(broadcastReceiver);
                    broadcastReceiverRegistered = false;
                    Log.i(TAG, "hook unregisterBroadcastReceiver successfully");
                } catch (Throwable t) {
                    // 旧注册可能已随 Context 销毁，按未注册处理，继续注册新接收器
                    broadcastReceiverRegistered = false;
                    Log.i(TAG, "hook unregisterBroadcastReceiver skip: " + t);
                }
            }

            IntentFilter intentFilter = new IntentFilter();
            intentFilter.addAction("com.eg.android.AlipayGphone.sesame.restart");
            intentFilter.addAction("com.eg.android.AlipayGphone.sesame.execute");
            intentFilter.addAction("com.eg.android.AlipayGphone.sesame.reLogin");
            intentFilter.addAction("com.eg.android.AlipayGphone.sesame.status");
            intentFilter.addAction("com.eg.android.AlipayGphone.sesame.rpctest");
            intentFilter.addAction("com.eg.android.AlipayGphone.sesame.energyDynamic");
            intentFilter.addAction("com.eg.android.AlipayGphone.sesame.deleteFriend");

            broadcastReceiver = new AlipayBroadcastReceiver();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(broadcastReceiver, intentFilter, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(broadcastReceiver, intentFilter);
            }
            broadcastReceiverRegistered = true;
            Log.i(TAG, "hook registerBroadcastReceiver successfully");
        } catch (Throwable th) {
            Log.error(TAG, "hook registerBroadcastReceiver err:");
            Log.printStackTrace(TAG, th);
        }
    }

    private static final String LEGACY_SLIDER_MAX_VERSION = "10.6.58.99999";

    private static volatile boolean legacySliderInstalled;

    /**
     * 后台安装验证/账号限制 Hook。
     * 账号包 dex 扫描和类 Hook 都比较重，不能放在宿主主线程；
     * 这里只提交任务，主线程立即返回。执行完后允许再次提交，
     * 以便运行期间新开启的开关也能在下次初始化时生效。
     */
    private void scheduleFeatureHooks() {
        if (!featureHooksScheduled.compareAndSet(false, true)) {
            return;
        }
        runInBackground("Sesame-FeatureHooks", () -> {
            try {
                installFeatureHooks();
            } finally {
                featureHooksScheduled.set(false);
            }
        });
    }

    private static void runInBackground(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * 按支付宝版本选择验证实现：
     * 旧版本沿用项目原有的 SimplePageManager + MotionEvent，处理回调内阻塞执行滑动；
     * 新版本使用拼图/RDS Hook 链，命中后阻断原流程并直接返回结果。
     */
    private void installFeatureHooks() {
        try {
            if (isLegacySliderVersion()) {
                if (FeatureFlagStore.isSlideCaptchaEnabled()) {
                    initSimplePageManager();
                }
            } else {
                // 新版拼图 Hook 的每个回调都会实时检查开关，这里始终安装，
                // 避免开关在进程启动之后才打开时必须重启支付宝才生效。
                PuzzleCaptchaHook.install(classLoader);
                // 部分验证以 XRiverActivity 页面形式弹出（H5 滑动/拼图），
                // 不经过 RDS Dialog Hook，这里同时注册页面处理器作为补充。
                registerPageCaptchaHandler();
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#安装滑动/拼图验证 Hook", t);
        }
        try {
            // 自动切号也需要保护本地登录账号记录，否则超过 5 个会被账号管理页清理。
            if (FeatureFlagStore.isAccountListProtected()) {
                AccountLimitHook.install(classLoader);
            } else {
                Log.i(TAG, "[AccountCompat] event=install_skip reason=feature_disabled");
            }
        } catch (Throwable t) {
            Log.error(TAG, "[AccountCompat] event=install_error type="
                    + t.getClass().getSimpleName());
            Log.printStackTrace(TAG + "#安装账号限制 Hook", t);
        }
    }

    private void registerPageCaptchaHandler() {
        try {
            final Captcha1Handler legacy = new Captcha1Handler();
            addHandler("com.alipay.mobile.nebulax.xriver.activity.XRiverActivity",
                    (activity, root) -> {
                        if (!FeatureFlagStore.isSlideCaptchaEnabled()) {
                            return false;
                        }
                        // 高版本先用拼图方案（截图+缺口识别+拖动）自动过验证；处理期间先让路，
                        // 避免“滑动到底”把拼图拖坏。拼图失败后会自动回调本地滑动逻辑。
                        if (PuzzleCaptchaSolver.isHandling()) {
                            Log.i(TAG, "XRiver 拼图自动验证进行中，暂缓本地滑动");
                            return true;
                        }
                        return legacy.handleActivity(activity, root);
                    });
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#注册页面验证处理器失败", t);
        }
    }

    private boolean isLegacySliderVersion() {
        if (alipayVersion == null || alipayVersion.toString().isEmpty()) {
            return false;
        }
        return alipayVersion.compareTo(new AlipayVersion(LEGACY_SLIDER_MAX_VERSION)) <= 0;
    }

    // 项目原有滑动验证实现：只用于旧版本，滑动过程在 Activity 处理回调中同步完成。
    private void initSimplePageManager() {
        if (legacySliderInstalled) {
            return;
        }
        if (shouldEnableSimplePageManager()) {
            enableWindowMonitoring(classLoader);
            addHandler("com.alipay.mobile.nebulax.xriver.activity.XRiverActivity", new Captcha1Handler());
            addHandler("com.eg.android.AlipayGphone.AlipayLogin", new Captcha2Handler());
            legacySliderInstalled = true;
        }
    }

    private boolean shouldEnableSimplePageManager() {
        if (alipayVersion == null || alipayVersion.toString().isEmpty()) {
            return false;
        }
        if (!isLegacySliderVersion()) {
            Log.record("目标应用版本[" + alipayVersion.getVersionString() + "]高于[" + LEGACY_SLIDER_MAX_VERSION + "]，改用拼图/RDS Hook 实现");
            return false;
        }
        return true;
    }

    /**
     * 抓取支付宝小程序（含小游戏）的网络请求与响应，只读不写，不影响原有链路。
     * 请求入口：AsyncRequestHandler.processAsyncRequest(ctx,app,page,RequestModel,ParamsModel,...)
     * 响应出口：HttpRequestResponseTrigger.onHandleResponse(url, body, ext, ...)
     * 两个类位于小程序插件 dex 中延迟加载，故先尝试直接加载，同时监听 ClassLoader.loadClass。
     */
    private void hookMiniProgramNetwork() {
        tryHookMiniNetworkClass(MINI_RESP_CLASS);
        tryHookMiniNetworkClass(ASYNC_REQUEST_HANDLER_CLASS);
        // 增强版全通道抓包：OkHttp(HTTP+WebSocket) / Ariver WebSocket & JSAPI / H5 传输层 / HttpURLConnection / WebView(UC)
        MiniProgramCaptureHook.install(classLoader, processName, this::miniDebugEnabled);
        installDeferredNetworkHook();
    }

    /** 子进程 hook 延迟安装是否已调度（每个进程只调度一次） */
    private static volatile boolean miniHookInstallScheduled = false;

    /** 子进程开关读盘缓存：避免每个小程序请求都读一次 config_v2.json */
    private static volatile boolean miniDebugCached = false;
    private static volatile long miniDebugExpireAt = 0L;

    /** 开关读取失败的诊断日志是否已输出（每个进程只打一次） */
    private static final java.util.concurrent.atomic.AtomicBoolean miniSwitchDiagLogged =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** 最近一次记录到日志的开关值（状态从 false 变为 true 时重新输出一条日志） */
    private static volatile Boolean lastLoggedMiniSwitch = null;

    /**
     * 进程 attach / init 后立即尝试安装一次；开关尚未打开时前 60 秒每 5 秒复查，
     * 之后每 15 秒低频复查直到打开并安装完成，支持运行期间热开启 debugMode 无需强杀重启。
     * 未开启 debugMode 时不会安装 hook，避免启动卡死闪退。
     */
    private void scheduleMiniHookInstall() {
        if (miniHookInstallScheduled) {
            return;
        }
        miniHookInstallScheduled = true;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                // 先立即尝试一次：开关已就绪时马上装，避免错过用户进入小游戏的头几秒
                if (tryInstallMiniHook()) {
                    return;
                }
                // 前 60 秒每 5 秒复查，之后每 15 秒低频复查直到热生效
                for (int i = 0; ; i++) {
                    try {
                        Thread.sleep(i < 12 ? 5000L : 15000L);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (tryInstallMiniHook()) {
                        return;
                    }
                }
            }
        }, "sesame-mini-hook");
        t.setDaemon(true);
        t.start();
    }

    /** 尝试安装小程序网络记录 hook：开关未打开返回 false（继续轮询），安装完成返回 true */
    private boolean tryInstallMiniHook() {
        try {
            if (!miniDebugEnabled()) {
                return false;
            }
            hookMiniProgramNetwork();
            Log.debug("小程序抓包进程启动[" + processName + "]");
            return true;
        } catch (Throwable t) {
            Log.debug("小程序抓包进程[" + processName + "]启动失败: " + t.getMessage());
            Log.error("小程序抓包进程[" + processName + "]启动失败: " + t.getMessage());
            return false;
        }
    }

    private void tryHookMiniNetworkClass(String className) {
        if (deferredHookedClasses.contains(className)) {
            return;
        }
        try {
            hookMiniNetworkClass(XposedHelpers.findClass(className, classLoader));
        } catch (Throwable ignored) {
            // 类尚未加载，交给 loadClass 延迟监听
        }
    }

    /** 请求暂存：域名白名单过滤后按精确 URL 保存，等待 onHandleResponse 配对（只读，不修改原请求） */
    private void pendingMiniRequest(String url, String method, String data) {
        if (url == null || url.length() == 0 || !isGameApi(url)) {
            return;
        }
        String body = "";
        if (data != null && data.length() > 0) {
            body = data;
            // rantu 走 application/x-www-form-urlencoded：data=<urlencoded JSON>；
            // gamesapi2 等接口直接是裸 JSON，不能 URLDecoder 解码（'+' 会被误转为空格）
            if (body.startsWith("data=")) {
                body = body.substring(5);
                try {
                    body = URLDecoder.decode(body, "UTF-8");
                } catch (Throwable ignored) {
                }
            }
            body = clip(deepPrettyJson(body));
        }
        // shryou（城主别慌）登录链加密无法自行构造，从游戏自身上报流量里学习 uid
        if (url.contains("shryou.com")) {
            MiniGameVendorReporter.observeTraffic(url, body);
        }
        // timestamp+sign 使每次请求的完整 URL 唯一，天然可作为请求/响应配对键；
        // 但同一 URL 连续请求时仍会撞键，用队列按先后顺序配对，避免参数被后来的请求覆盖
        java.util.Deque<String[]> queue = pendingMiniRequests.computeIfAbsent(url,
                k -> new java.util.concurrent.ConcurrentLinkedDeque<>());
        queue.addLast(new String[]{
                String.valueOf(System.currentTimeMillis()),
                "MINI "
                        + (method == null || method.length() == 0 ? "?" : method) + " " + url,
                body
        });
        while (queue.size() > MAX_PENDING_PER_URL) {
            queue.pollFirst();
        }
    }

    /** 记录小程序响应：与暂存请求按 URL 配对，按 时间/方法/参数/数据 单条输出，只保留游戏业务接口 */
    private void logMiniResponse(Object[] args, Object thisObject) {
        if (!miniDebugEnabled() || args == null || args.length < 2 || args[0] == null) {
            // 诊断：onHandleResponse 被调用但参数不足，记录原始参数结构便于排查签名变化
            if (miniDebugEnabled() && args != null) {
                StringBuilder sb = new StringBuilder("小程序onHandleResponse参数不足: len=").append(args.length);
                for (int i = 0; i < args.length; i++) {
                    sb.append(" arg[").append(i).append("]=")
                            .append(args[i] == null ? "null" : args[i].getClass().getName());
                }
                Log.debug(sb.toString());
            }
            return;
        }
        String url = args[0].toString();
        // 诊断：记录所有到达 onHandleResponse 的 URL，便于判断游戏流量是否走该 hook 以及是否被黑名单过滤
        if (!isGameApi(url)) {
            Log.debug("小程序onHandleResponse过滤URL: " + url + " 进程=" + processName);
            return;
        }
        ensureAsyncRequestHook(thisObject != null ? thisObject.getClass().getClassLoader() : classLoader);
        Object rawBody = args[1];
        String body = rawBody != null ? clip(deepPrettyJson(String.valueOf(rawBody))) : "";
        java.util.Deque<String[]> queue = pendingMiniRequests.get(url);
        String[] record = queue != null ? queue.pollFirst() : null;
        if (queue != null && queue.isEmpty()) {
            pendingMiniRequests.remove(url, queue);
        }
        String time;
        String methodLine;
        String params;
        if (record != null) {
            time = record[0];
            methodLine = record[1];
            params = record[2];
        } else {
            // 请求先于 hook 安装或走未覆盖的通道（如 PaladinX 原生请求）：首次输出一次调用栈帮助定位请求类
            if (deferredHookedClasses.add("DIAG_UNPAIRED_STACK:" + processName)) {
                StringBuilder st = new StringBuilder("未配对响应调用栈[").append(processName).append("] url=").append(url)
                        .append(" argsLen=").append(args.length);
                for (int i = 2; i < args.length; i++) {
                    st.append(" arg[").append(i).append("]=")
                            .append(args[i] == null ? "null" : args[i].getClass().getName() + ":" + args[i]);
                }
                StackTraceElement[] frames = Thread.currentThread().getStackTrace();
                for (int i = 10; i < Math.min(frames.length, 42); i++) {
                    st.append(" <- ").append(frames[i].getClassName()).append(".").append(frames[i].getMethodName());
                }
                Log.debug(st.toString());
            }
            time = String.valueOf(System.currentTimeMillis());
            methodLine = "MINI ? " + url;
            params = "";
        }
        Log.debug("记录\n时间: " + time + "\n方法: " + methodLine + "\n参数: " + params + "\n数据: " + body + "\n");
    }

    /**
     * 响应首包到达时兜底补装 AsyncRequestHandler hook（正常情况下类加载时已在
     * hookMiniNetworkClass 中装好；此处防止 loadClass 监听漏回调）。
     */
    private void ensureAsyncRequestHook(ClassLoader loader) {
        if (deferredHookedClasses.contains(ASYNC_REQUEST_HANDLER_CLASS)) {
            return;
        }
        try {
            Class<?> clazz = Class.forName(ASYNC_REQUEST_HANDLER_CLASS, false, loader);
            if (!deferredHookedClasses.add(ASYNC_REQUEST_HANDLER_CLASS)) {
                return;
            }
            installAsyncRequestHookOnClass(clazz);
        } catch (Throwable ignored) {
            // 类尚未加载：loadClass 监听命中后会安装，这里不打日志避免噪音
        }
    }

    /**
     * 定点 hook 真实请求入口（由响应调用栈与方法清单确认）：
     *   AsyncRequestHandler.processAsyncRequest(ApiContext,App,Page,RequestModel,ParamsModel,...,String,...)
     * paramsJson 在到达此处前已被拆进 RequestModel/ParamsModel 的字段，故递归收集模型中的字符串。
     * 调用方需已持有 deferredHookedClasses 中的去重标记。
     */
    private void installAsyncRequestHookOnClass(Class<?> clazz) {
        XposedBridge.hookAllMethods(clazz, "processAsyncRequest", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    logRequestFromModels(p.args);
                } catch (Throwable ignored) {
                }
            }
        });
        if (miniDebugEnabled()) {
            Log.debug("小程序抓包hook已安装: AsyncRequestHandler.processAsyncRequest 进程=" + processName);
        }
    }
    /** 从 processAsyncRequest 的模型参数中提取游戏请求（先找完整 paramsJson，再按 url/body 拼装） */
    private void logRequestFromModels(Object[] args) {
        if (!miniDebugEnabled() || args == null) {
            return;
        }
        java.util.List<String> strings = new java.util.ArrayList<>();
        java.util.Set<Object> visited =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Object, Boolean>());
        for (Object arg : args) {
            collectStrings(arg, 3, visited, strings);
            if (strings.size() > 256) {
                break;
            }
        }
        // 1) 模型里若仍保留完整 paramsJson
        for (String s : strings) {
            if (s.length() >= 8 && s.indexOf('"') >= 0) {
                try {
                    JSONObject jo = new JSONObject(s);
                    String u = jo.optString("url");
                    if (u.length() > 0 && isGameApi(u)) {
                        pendingMiniRequest(u, jo.optString("method", "GET"), jo.optString("data"));
                        return;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        // 2) url 与 body 被拆成独立字段：模型里可能有多个 URL（referer/广告配置等），
        //    给所有候选 URL 登记同一份暂存，响应回来时精确 URL 自然命中真实请求
        String method = null;
        for (String s : strings) {
            if ("GET".equals(s) || "POST".equals(s) || "PUT".equals(s) || "DELETE".equals(s)) {
                method = s;
                break;
            }
        }
        String body = null;
        for (String s : strings) {
            if (s.startsWith("data=")) {
                body = s;
                break;
            }
        }
        if (body == null) {
            for (String s : strings) {
                if (s.startsWith("{") && s.length() > 16 && (body == null || s.length() > body.length())) {
                    body = s;
                }
            }
        }
        // 登录/上报参数常见 form-urlencoded（key=value&...）形式，JSON 之外再兜一层
        if (body == null) {
            for (String s : strings) {
                if (s.length() > 8 && s.length() < 8192 && s.indexOf('=') > 0
                        && !s.startsWith("http") && s.indexOf('\n') < 0 && s.indexOf('<') < 0) {
                    body = s;
                    break;
                }
            }
        }
        // 3) ariver/鲸探等网关请求：body 常挂在字段类型白名单外的 RequestBody/InputStream 上，
        //    或藏在非关键词类名的子对象里，常规 collectStrings 挖不到。
        //    对已识别为游戏域名的请求做一次全字段激进收集，尽量补到 body；
        //    仍为空则打印诊断（args 类名 + 收集到的字符串样本），便于下次定位字段类型。
        if (body == null) {
            boolean hasGame = false;
            for (String s : strings) {
                if (s.startsWith("http") && isGameApi(s)) {
                    hasGame = true;
                    break;
                }
            }
            if (hasGame) {
                java.util.List<String> deep = new java.util.ArrayList<>();
                java.util.Set<Object> v2 =
                        java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Object, Boolean>());
                for (Object arg : args) {
                    collectStringsDeep(arg, 6, v2, deep);
                    if (deep.size() > 2048) {
                        break;
                    }
                }
                for (String s : deep) {
                    if (s.startsWith("data=")) {
                        body = s;
                        break;
                    }
                }
                if (body == null) {
                    for (String s : deep) {
                        if (s.startsWith("{") && s.length() > 16
                                && (body == null || s.length() > body.length())) {
                            body = s;
                        }
                    }
                }
                if (body == null && miniDebugEnabled()) {
                    StringBuilder dbg = new StringBuilder("小程序请求body提取失败 argsType=");
                    for (Object arg : args) {
                        dbg.append(arg == null ? "null" : arg.getClass().getName()).append("|");
                    }
                    dbg.append(" deepStrSamples=");
                    int cnt = 0;
                    for (String s : deep) {
                        if (s.length() > 4 && cnt < 10) {
                            dbg.append("[len=").append(s.length()).append("]")
                                    .append(s, 0, Math.min(60, s.length())).append(" || ");
                            cnt++;
                        }
                    }
                    Log.debug(dbg.toString());
                }
            }
        }
        java.util.Set<String> candidates = new java.util.LinkedHashSet<>();
        for (String s : strings) {
            if (s.startsWith("http") && isGameApi(s)) {
                candidates.add(s.trim());
                if (candidates.size() >= 3) {
                    break;
                }
            }
        }
        for (String url : candidates) {
            pendingMiniRequest(url, method, body);
        }
    }

    /** 各类实例字段缓存（含父类链），避免网络热路径重复反射 */
    private static final java.util.Map<Class<?>, java.util.List<java.lang.reflect.Field>> modelFieldsCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 递归收集对象图中的 String：字段读取含父类链，com.alipay 模型对象继续下钻，
     * Map/Collection 取元素，深度与对象数双重上限，只读。
     */
    private void collectStrings(Object obj, int depth, java.util.Set<Object> visited, java.util.List<String> out) {
        if (obj == null || depth < 0 || visited.size() > 128) {
            return;
        }
        if (obj instanceof String) {
            String s = (String) obj;
            if (s.length() > 0) {
                out.add(s);
            }
            return;
        }
        Class<?> c = obj.getClass();
        if (c.isPrimitive() || obj instanceof Number || obj instanceof Boolean
                || obj instanceof Character || obj instanceof Enum) {
            return;
        }
        // 请求体常以 byte[]（protobuf/加密包）形式存在：可读 UTF-8 时按文本收集
        if (c == byte[].class) {
            String text = printableUtf8((byte[]) obj);
            if (text != null) {
                out.add(text);
            }
            return;
        }
        if (c.isArray()) {
            return;
        }
        if (obj instanceof java.util.Map) {
            if (!visited.add(obj)) {
                return;
            }
            for (Object v : ((java.util.Map<?, ?>) obj).values()) {
                collectStrings(v, depth - 1, visited, out);
            }
            return;
        }
        if (obj instanceof java.util.Collection) {
            if (!visited.add(obj)) {
                return;
            }
            for (Object v : (java.util.Collection<?>) obj) {
                collectStrings(v, depth - 1, visited, out);
            }
            return;
        }
        String className = c.getName();
        if (!className.startsWith("com.alipay")) {
            // 非支付宝请求模型也下钻：登录/上报的 body 常挂在厂商 SDK 的 Request 对象上。
            // 只对疑似请求相关类下钻，避免遍历 UI/系统大对象拖慢小程序
            String lower = className.toLowerCase(java.util.Locale.ROOT);
            if (!(lower.contains("request") || lower.contains("param") || lower.contains("body")
                    || lower.contains("http") || lower.contains("network") || lower.contains("postdata")
                    || lower.contains("msg"))) {
                return;
            }
        }
        if (!visited.add(obj)) {
            return;
        }
        for (java.lang.reflect.Field f : modelFieldsCache.computeIfAbsent(c, this::resolveInstanceFields)) {
            try {
                collectStrings(f.get(obj), depth - 1, visited, out);
            } catch (Throwable ignored) {
            }
        }
    }

    /** 全字段缓存（含父类链，不做类型白名单过滤），供 collectStringsDeep 使用 */
    private static final java.util.Map<Class<?>, java.util.List<java.lang.reflect.Field>> allFieldsCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 激进版字符串收集：仅在已确认命中游戏域名后调用，尽量挖出 request body。
     * 与 collectStrings 的区别：
     *   1) 不做字段类型白名单过滤（ariver 请求体常挂在 RequestBody/InputStream 等非白名单类型字段上）；
     *   2) 类名不含关键词也继续下钻（鲸探等网关请求体可能藏在非 com.alipay 的子对象里）；
     *   3) 非 byte 数组也遍历元素；depth/visited 上限更大。
     * 靠 visited(IdentityHashMap) 与上限防循环引用/大对象拖慢热路径。
     */
    private void collectStringsDeep(Object obj, int depth, java.util.Set<Object> visited, java.util.List<String> out) {
        if (obj == null || depth < 0 || visited.size() > 512) {
            return;
        }
        if (obj instanceof String) {
            String s = (String) obj;
            if (s.length() > 0) {
                out.add(s);
            }
            return;
        }
        Class<?> c = obj.getClass();
        if (c.isPrimitive() || obj instanceof Number || obj instanceof Boolean
                || obj instanceof Character || obj instanceof Enum) {
            return;
        }
        if (c == byte[].class) {
            String text = printableUtf8((byte[]) obj);
            if (text != null) {
                out.add(text);
            }
            return;
        }
        if (c.isArray()) {
            try {
                int n = java.lang.reflect.Array.getLength(obj);
                for (int i = 0; i < n && visited.size() <= 512; i++) {
                    collectStringsDeep(java.lang.reflect.Array.get(obj, i), depth - 1, visited, out);
                }
            } catch (Throwable ignored) {
            }
            return;
        }
        if (obj instanceof java.util.Map) {
            if (!visited.add(obj)) {
                return;
            }
            for (Object v : ((java.util.Map<?, ?>) obj).values()) {
                collectStringsDeep(v, depth - 1, visited, out);
            }
            return;
        }
        if (obj instanceof java.util.Collection) {
            if (!visited.add(obj)) {
                return;
            }
            for (Object v : (java.util.Collection<?>) obj) {
                collectStringsDeep(v, depth - 1, visited, out);
            }
            return;
        }
        // deep 模式：不做类名关键词过滤，所有非基础对象都下钻
        if (!visited.add(obj)) {
            return;
        }
        for (java.lang.reflect.Field f : allFieldsCache.computeIfAbsent(c, this::resolveAllFields)) {
            try {
                collectStringsDeep(f.get(obj), depth - 1, visited, out);
            } catch (Throwable ignored) {
            }
        }
    }

    /** 收集全部非静态实例字段（含父类链），不做类型白名单过滤 */
    private java.util.List<java.lang.reflect.Field> resolveAllFields(Class<?> clazz) {
        java.util.List<java.lang.reflect.Field> list = new java.util.ArrayList<>();
        Class<?> cur = clazz;
        int guard = 0;
        while (cur != null && cur != Object.class && guard++ < 8) {
            for (java.lang.reflect.Field fld : cur.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(fld.getModifiers())) {
                    continue;
                }
                try {
                    fld.setAccessible(true);
                    list.add(fld);
                } catch (Throwable ignored) {
                }
            }
            cur = cur.getSuperclass();
        }
        return list;
    }

    /** byte[] 按 UTF-8 解码；可打印字符占比足够才返回，避免把二进制协议包当文本 */
    private String printableUtf8(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > 65536) {
            return null;
        }
        try {
            String text = new String(bytes, "UTF-8");
            int len = text.length();
            if (len == 0) {
                return null;
            }
            int printable = 0;
            for (int i = 0; i < len; i++) {
                char ch = text.charAt(i);
                if (ch >= 0x20 || ch == '\n' || ch == '\r' || ch == '\t') {
                    printable++;
                }
            }
            return printable * 10L >= len * 9L ? text : null;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private java.util.List<java.lang.reflect.Field> resolveInstanceFields(Class<?> clazz) {
        java.util.List<java.lang.reflect.Field> list = new java.util.ArrayList<>();
        Class<?> cur = clazz;
        int guard = 0;
        while (cur != null && cur != Object.class && guard++ < 6) {
            for (java.lang.reflect.Field fld : cur.getDeclaredFields()) {
                int mods = fld.getModifiers();
                if (java.lang.reflect.Modifier.isStatic(mods)) {
                    continue;
                }
                Class<?> t = fld.getType();
                if (t == String.class || t == byte[].class || t.getName().startsWith("com.alipay")
                        || java.util.Map.class.isAssignableFrom(t) || java.util.Collection.class.isAssignableFrom(t)) {
                    try {
                        fld.setAccessible(true);
                        list.add(fld);
                    } catch (Throwable ignored) {
                    }
                }
            }
            cur = cur.getSuperclass();
        }
        return list;
    }

    /** 非业务域名：日志埋点/监控/小程序包静态资源 CDN，命中即不记录 */
    private static final String[] MINI_HOST_BLACKLIST = {
            "hybrid.alipay-eco.com", "xxl-log", "mmstat", "amdc.", "arms",
            "alicdn.com", "tbcdn.cn", "alipayobjects.com", "gtimg.cn"
    };

    /**
     * 业务接口白名单：这些域名的请求即使命中静态后缀（如鲸探 /mgw.htm?）也要完整记录。
     * 鲸探祈福接口统一为 https://mgs-normal.antfans.com/mgw.htm?fans_operation_type=...，
     * 路径以 .htm 结尾会被 MINI_STATIC_SUFFIX 误杀，导致只记 URL、丢失请求参数与响应体。
     */
    private static final String[] MINI_HOST_WHITELIST = {
            "antfans.com"
    };

    /** 静态资源后缀（按 ? 之前的路径判断）：命中即不记录；不包含 .json，避免误过滤返回 JSON 的业务接口 */
    private static final String[] MINI_STATIC_SUFFIX = {
            ".js", ".css", ".png", ".jpg", ".jpeg", ".gif", ".webp", ".ico",
            ".svg", ".woff", ".woff2", ".ttf", ".html", ".htm", ".mp4", ".mp3"
    };

    /**
     * 是否记录该小程序请求：开关打开期间默认记录全部小程序 API 请求，
     * 仅排除埋点/日志/监控域名和静态资源，避免白名单域名导致其他游戏抓不到。
     */
    private boolean isGameApi(String url) {
        if (url == null || url.length() < 8) {
            return false;
        }
        String lower = url.toLowerCase();
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false;
        }
        for (String host : MINI_HOST_WHITELIST) {
            if (lower.contains(host)) {
                return true;
            }
        }
        for (String host : MINI_HOST_BLACKLIST) {
            if (lower.contains(host)) {
                return false;
            }
        }
        int query = lower.indexOf('?');
        String path = query >= 0 ? lower.substring(0, query) : lower;
        int slash = path.indexOf('/', 8);
        if (slash >= 0) {
            path = path.substring(slash);
        }
        for (String suffix : MINI_STATIC_SUFFIX) {
            if (path.endsWith(suffix)) {
                return false;
            }
        }
        return true;
    }

    /** 把 JSON 中嵌套转义的 JSON 字符串逐层展开为单行紧凑形式；非 JSON 原样返回并折掉换行 */
    private String deepPrettyJson(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        try {
            Object parsed;
            if (s.startsWith("{")) {
                parsed = deepParseJson(new JSONObject(s));
            } else if (s.startsWith("[")) {
                parsed = deepParseJson(new JSONArray(s));
            } else {
                return raw.replaceAll("\\r?\\n", " ");
            }
            // toString() 为单行紧凑输出，保证每条日志只占一行
            String out = (parsed instanceof JSONObject)
                    ? ((JSONObject) parsed).toString()
                    : ((JSONArray) parsed).toString();
            return out.replaceAll("\\r?\\n", " ");
        } catch (Throwable t) {
            return raw.replaceAll("\\r?\\n", " ");
        }
    }

    private Object deepParseJson(Object value) {
        try {
            if (value instanceof JSONObject) {
                JSONObject obj = (JSONObject) value;
                JSONObject out = new JSONObject();
                JSONArray names = obj.names();
                if (names != null) {
                    for (int i = 0; i < names.length(); i++) {
                        String key = names.optString(i);
                        out.put(key, deepParseJson(obj.opt(key)));
                    }
                }
                return out;
            }
            if (value instanceof JSONArray) {
                JSONArray arr = (JSONArray) value;
                JSONArray out = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    out.put(deepParseJson(arr.opt(i)));
                }
                return out;
            }
            if (value instanceof String) {
                String str = ((String) value).trim();
                boolean jsonObj = str.startsWith("{") && str.endsWith("}");
                boolean jsonArr = str.startsWith("[") && str.endsWith("]");
                if (jsonObj || jsonArr) {
                    return jsonObj ? deepParseJson(new JSONObject(str)) : deepParseJson(new JSONArray(str));
                }
            }
        } catch (Throwable ignored) {
        }
        return value;
    }

    private String clip(String s) {
        if (s != null && s.length() > MAX_LOG_LEN) {
            return s.substring(0, MAX_LOG_LEN) + "...(truncated)";
        }
        return s;
    }

    private static final String MINI_RESP_CLASS =
            "com.alipay.android.phone.event.ariver.network.HttpRequestResponseTrigger";
    private static final String ASYNC_REQUEST_HANDLER_CLASS =
            "com.alipay.android.phone.wallet.aompnetwork.request.AsyncRequestHandler";

    /** 单条日志最大长度：过小的上限会把游戏大响应截断（如邮件列表/背包），这里放宽到 20 万字符 */
    private static final int MAX_LOG_LEN = 200000;

    /** 已 hook 过的类名（跨 loadClass 多次回调去重） */
    private static final Set<String> deferredHookedClasses =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    /** 已暂存未配对请求：精确 URL -> 请求队列（同一 URL 并发/连续请求按先后配对，不互相覆盖） */
    private static final java.util.Map<String, java.util.Deque<String[]>> pendingMiniRequests =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 单个 URL 最多暂存的请求数，防止长连接/轮询导致队列无限增长 */
    private static final int MAX_PENDING_PER_URL = 8;

    /** 小程序网络记录开关：统一由基础配置 debugMode 控制 */
    private boolean miniDebugEnabled() {
        // 小程序子进程（:nebula/:tinyapp）拿不到模块配置：不碰模型，直接读磁盘开关，
        // 避免 BaseModel 静态字段被默认值初始化后误判为 false
        if (processName != null && !ClassUtil.PACKAGE_NAME.equals(processName)) {
            // 每个网络请求都会走到这里，必须缓存，否则每次请求都要读一遍 config_v2.json
            long now = System.currentTimeMillis();
            if (now < miniDebugExpireAt) {
                return miniDebugCached;
            }
            boolean enabled = readDebugSwitchFromConfig();
            miniDebugCached = enabled;
            miniDebugExpireAt = now + 10000L;
            return enabled;
        }
        try {
            io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField debugMode =
                    BaseModel.getDebugMode();
            if (debugMode != null) {
                return debugMode.getValue();
            }
        } catch (Throwable ignored) {
        }
        return readDebugSwitchFromConfig();
    }

    /** 直接从磁盘 config_v2.json 读取 debugMode 开关（子进程兜底，不依赖模型初始化） */
    private boolean readDebugSwitchFromConfig() {
        java.util.List<java.io.File> files = collectConfigV2Files();
        java.util.regex.Pattern nested = java.util.regex.Pattern.compile(
                "\"debugMode\"\\s*:\\s*\\{[^{}]*?\"value\"\\s*:\\s*(true|false)");
        java.util.regex.Pattern flat = java.util.regex.Pattern.compile(
                "\"debugMode\"\\s*:\\s*(true|false)");
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (java.io.File f : files) {
            if (f == null || !seen.add(f.getAbsolutePath())) {
                continue;
            }
            try {
                if (!f.exists()) {
                    continue;
                }
                String text = FileUtil.readFromFile(f);
                if (StringUtil.isEmpty(text)) {
                    continue;
                }
                java.util.regex.Matcher m = nested.matcher(text);
                boolean found = m.find();
                if (!found) {
                    m = flat.matcher(text);
                    found = m.find();
                }
                if (!found) {
                    continue;
                }
                boolean enabled = "true".equals(m.group(1));
                if (lastLoggedMiniSwitch == null || lastLoggedMiniSwitch.booleanValue() != enabled) {
                    lastLoggedMiniSwitch = enabled;
                    Log.debug("小程序抓包开关: " + enabled + " 来源=" + f.getAbsolutePath());
                }
                return enabled;
            } catch (Throwable ignored) {
            }
        }
        // 一条都没命中时输出诊断：把尝试过的路径和文件状态打出来（每个进程只打一次）
        if (miniSwitchDiagLogged.compareAndSet(false, true)) {
            StringBuilder sb = new StringBuilder("小程序抓包开关未读到[进程=").append(processName).append("]");
            for (java.io.File f : files) {
                if (f == null) {
                    continue;
                }
                try {
                    sb.append(" | ").append(f.getAbsolutePath())
                            .append(" exists=").append(f.exists())
                            .append(" read=").append(f.canRead())
                            .append(" len=").append(f.length());
                } catch (Throwable ignored) {
                }
            }
            Log.debug(sb.toString());
        }
        return false;
    }

    /** 收集 config_v2.json：账号配置（按修改时间倒序）在前，默认配置放最后兜底 */
    private java.util.List<java.io.File> collectConfigV2Files() {
        java.util.List<java.io.File> userFiles = new java.util.ArrayList<>();
        try {
            java.io.File[] userDirs = FileUtil.CONFIG_DIRECTORY_FILE.listFiles();
            if (userDirs != null) {
                for (java.io.File dir : userDirs) {
                    if (dir != null && dir.isDirectory()) {
                        userFiles.add(new java.io.File(dir, "config_v2.json"));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // 兜底：FileUtil 静态目录在子进程异常时，直接按标准路径再拼一遍
        try {
            java.io.File mainDir = new java.io.File(android.os.Environment.getExternalStorageDirectory(),
                    "Android/media/" + ClassUtil.PACKAGE_NAME + "/" + FileUtil.CONFIG_DIRECTORY_NAME);
            java.io.File[] userDirs = new java.io.File(mainDir, "config").listFiles();
            if (userDirs != null) {
                for (java.io.File dir : userDirs) {
                    if (dir != null && dir.isDirectory()) {
                        userFiles.add(new java.io.File(dir, "config_v2.json"));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // 最近保存的账号配置优先
        try {
            userFiles.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        } catch (Throwable ignored) {
        }
        java.util.List<java.io.File> files = new java.util.ArrayList<>(userFiles);
        // 默认配置放最后：可能是旧版本/其它账号遗留，不能覆盖账号里的真实开关
        try {
            files.add(FileUtil.getDefaultConfigV2File());
        } catch (Throwable ignored) {
        }
        try {
            java.io.File mainDir = new java.io.File(android.os.Environment.getExternalStorageDirectory(),
                    "Android/media/" + ClassUtil.PACKAGE_NAME + "/" + FileUtil.CONFIG_DIRECTORY_NAME);
            files.add(new java.io.File(mainDir, "config_v2.json"));
        } catch (Throwable ignored) {
        }
        return files;
    }

    /**
     * 监听 ClassLoader.loadClass：小程序插件 dex 中的网络类被加载时动态安装 hook。
     * 同时 hook ClassLoader 和 BaseDexClassLoader（后者重写了 loadClass）。
     */
    private void installDeferredNetworkHook() {
        XC_MethodHook loadClassHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                try {
                    Object result = p.getResult();
                    if (result instanceof Class) {
                        Class<?> loaded = (Class<?>) result;
                        hookMiniNetworkClass(loaded);
                        MiniProgramCaptureHook.onClassLoaded(loaded);
                    }
                } catch (Throwable ignored) {
                }
            }
        };
        try {
            XposedBridge.hookAllMethods(ClassLoader.class, "loadClass", loadClassHook);
        } catch (Throwable ignored) {
        }
        try {
            Class<?> baseDexClassLoader = XposedHelpers.findClass("dalvik.system.BaseDexClassLoader", null);
            XposedBridge.hookAllMethods(baseDexClassLoader, "loadClass", loadClassHook);
        } catch (Throwable ignored) {
        }
    }

    /** 对小程序网络请求/响应类安装定点 hook（只记录，不修改参数和返回值） */
    private void hookMiniNetworkClass(Class<?> clazz) {
        String name = clazz.getName();
        if (!MINI_RESP_CLASS.equals(name) && !ASYNC_REQUEST_HANDLER_CLASS.equals(name)) {
            return;
        }
        if (!deferredHookedClasses.add(name)) {
            return;
        }
        try {
            if (MINI_RESP_CLASS.equals(name)) {
                int hooked = hookMethodInHierarchy(clazz, "onHandleResponse", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        try {
                            logMiniResponse(p.args, p.thisObject);
                        } catch (Throwable ignored) {
                        }
                    }
                });
                if (miniDebugEnabled()) {
                    Log.debug("小程序抓包hook已安装: " + name + " onHandleResponse方法=" + hooked + " 进程=" + processName);
                }
            } else {
                installAsyncRequestHookOnClass(clazz);
            }
        } catch (Throwable t) {
            if (miniDebugEnabled()) {
                Log.debug("小程序抓包hook安装失败: " + name + " " + t.getMessage());
                Log.error("小程序抓包hook安装失败: " + name + " " + t.getMessage());
            }
        }
    }

    /**
     * 沿继承链逐层 hook 同名方法并返回 hook 到的方法总数。
     * XposedBridge.hookAllMethods 只覆盖目标类自身声明的方法，
     * onHandleResponse 可能定义在父类上，必须向上追溯。
     */
    private int hookMethodInHierarchy(Class<?> clazz, String methodName, XC_MethodHook callback) {
        int count = 0;
        Class<?> current = clazz;
        while (current != null && current != Object.class) {
            try {
                count += XposedBridge.hookAllMethods(current, methodName, callback).size();
            } catch (Throwable ignored) {
            }
            current = current.getSuperclass();
        }
        return count;
    }
}
