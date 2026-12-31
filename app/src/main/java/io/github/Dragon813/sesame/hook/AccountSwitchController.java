package io.github.Dragon813.sesame.hook;

import org.json.JSONObject;

import java.io.File;
import java.util.Calendar;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import io.github.Dragon813.sesame.data.AccountSwitchConfig;
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.StringUtil;
import io.github.Dragon813.sesame.util.TimeUtil;

/**
 * 自动切换登录账号调度器。
 *
 * 触发条件：开关开启 + 当前账号任务全部结束（不含未来到点的定时子任务）
 *          + 当前账号运行时长达到「切号间隔」。
 * 切号顺序：按 config_common.json 中的账号列表顺序循环，保持账号按列表位置正常参与；
 *          列表走完（回到开头）时，如果当前账号不是保持账号，直接切到保持账号执行一次，作为一轮结束；
 *          轮次间隔从这一轮开始计时（本轮首个账号开始运行的时刻），保持账号在等待期间继续按自己的
 *          执行间隔跑任务但不切号；本轮起点持久化到 switch_state.json，进程重启后自动衔接，
 *          截止时间在每次检查时按当前配置的轮次间隔现算，改设置立即生效；
 *          未配置最终保持账号时，回到列表第一个账号等待本轮跑满轮次间隔。
 * 定时切号：config_common.json 中配置的「切换账号定时执行」到点后，立即终止当前账号任务，
 *          固定等待 20 秒后切换到最终保持账号并执行一轮（设置方式与定时执行相同：HH/HHmm/HHmmss，逗号分隔）。
 *          正常执行期间定时回到保持账号时即重置本轮起点，保持账号的执行时间计入轮次，切走时不再二次重置。
 * 登录失败：目标账号返回 1014（需要重新输入账号密码）时，跳过该账号并立即尝试它后面的账号，
 *          当前账号保持暂停、不启动任务；只有全部账号都需要手动登录时才恢复当前账号。
 * 到点延迟上限：切号间隔或轮次间隔到点但任务仍未结束时，最多再等配置的分钟数（默认5，0=立即），
 *          超时后参照定时切号先终止任务、有界等待收尾，再强制切号/进入下一轮，避免单个任务卡死导致永不切号；
 *          切号间隔或轮次间隔为0时该上限不生效，必须等任务执行完再切号/进入下一轮。
 * 任务校验：所有切号路径在真正调用支付宝切号前，都会等待同步/异步任务真正结束（最多等
 *          {@link #TASK_FINISH_WAIT_MILLIS} 毫秒）；未超过延迟上限且任务仍在执行（如还在偷能量）时取消本次切号、稍后重试。
 */
public final class AccountSwitchController {

    public interface Host {
        String currentUid();

        boolean isReadyForSwitch();

        /** 初始化指定账号；startMain=false 时只加载配置，不启动任务。 */
        boolean initialize(String uid, boolean startMain);

        void pause();

        void resume();
    }

    private static final String TAG = "AccountSwitch";
    private static final String STATE_FILE_NAME = "switch_state.json";

    /** 任务刚结束时留一点缓冲，避免任务链切换间隙误判为全部完成。 */
    private static final long IDLE_GRACE_MILLIS = 5_000L;
    private static final long SWITCH_POLL_INTERVAL_MILLIS = 500L;
    private static final int SWITCH_POLL_COUNT = 40;
    private static final long FAILED_RETRY_MILLIS = 60_000L;
    /** 目标账号需要重新登录时，重试没有意义，拉长到 10 分钟再试一次。 */
    private static final long MANUAL_LOGIN_RETRY_MILLIS = 10 * 60_000L;
    /** 轮次等待期间输出等待状态的间隔。 */
    private static final long ROUND_WAIT_LOG_INTERVAL_MILLIS = 30 * 60_000L;
    /** 账号列表不足时补充读取支付宝账号的最小间隔。 */
    private static final long ACCOUNT_SYNC_INTERVAL_MILLIS = 30_000L;
    /** 启动后延迟读取支付宝账号，等宿主框架就绪，避免和宿主启动流程抢服务。 */
    private static final long STARTUP_SYNC_DELAY_MILLIS = 10_000L;
    /** 进程启动后的冷却时间，期间不切号，避免干扰支付宝自身的启动/登录流程。 */
    private static final long STARTUP_SETTLE_MILLIS = 60_000L;
    /** 两次切号之间的最小间隔，避免任务很快结束时连续调用宿主登录接口。 */
    private static final long MIN_SWITCH_GAP_MILLIS = 60_000L;
    /** 切号超时后的重试间隔：宿主调用可能仍在执行，拉长避免在它的同步锁上连续排队。 */
    private static final long TIMEOUT_RETRY_MILLIS = 5 * 60_000L;
    /** 定时切号：终止当前任务后到切换之间的固定间隔（20 秒）。 */
    private static final long SCHEDULE_SWITCH_DELAY_MILLIS = 20_000L;
    /** 定时切号失败后的最大重试次数（每次间隔 FAILED_RETRY_MILLIS）。 */
    private static final int SCHEDULED_MAX_RETRY = 3;
    /** 切号前等待同步/异步任务真正结束的最长时间；超时说明任务还在跑，取消本次切号。 */
    private static final long TASK_FINISH_WAIT_MILLIS = 60_000L;

    private static final Object LOCK = new Object();

    private static volatile Host host;
    private static volatile boolean paused;
    private static volatile boolean switching;
    private static volatile boolean awaitingResume;
    /** 本轮开始时间；轮次等待截止 = 本轮开始 + 当前配置的轮次间隔，每次 tick 现算，改设置立即生效。 */
    private static volatile long roundStartedAt;
    /** 当前保持账号是否由“定时切号”进入：是则本轮执行完直接继续切后面的账号，不再叠加轮次等待。 */
    private static volatile boolean scheduledHoldRound;
    /** 轮次等待结束后要切入的账号；为空表示等待结束直接恢复当前账号。 */
    private static volatile String pendingSwitchUid;
    private static volatile long runStartTime;
    /** 运行时长计时对应的账号 uid。 */
    private static volatile String runStartUid;
    private static volatile long tasksStartedAt;
    private static volatile long idleSince;
    private static volatile long nextAttemptAt;
    /** 本账号是否已经输出过「等待切号间隔」的提示，避免重复刷日志。 */
    private static volatile boolean intervalWaitLogged;
    /** 上一次输出轮次等待状态的时间。 */
    private static volatile long roundWaitLastLogAt;
    private static volatile long lastAccountSync;
    private static volatile long lastSwitchEndAt;
    /** 切入最终保持账号的时间点，轮次等待从这个时间开始计算；0 表示等待时间视为已过（如重启后首次运行）。 */
    private static volatile long holdEnteredAt;
    /** 定时切号已触发并终止任务，到该时刻后切换到保持账号；0 表示没有待执行的定时切号。 */
    private static volatile long scheduledSwitchAt;
    /** 上一次检查定时切号时间点的时刻，用于判断时间点是否落在两次检查之间。 */
    private static volatile long lastScheduleCheckAt;
    /** 定时切号失败后的重试计数，成功后清零。 */
    private static volatile int scheduledRetryCount;
    /** 已触发过的定时切号时间点（日期+时间），避免同一个时间点重复触发。 */
    private static final Set<String> firedSchedulePoints = new HashSet<>();
    private static volatile long scheduleDayStart;

    private static volatile long processStartAt;
    /** 进程重启后首次 onAccountRunStarted 保留磁盘恢复的轮次等待状态。 */
    private static volatile boolean preserveRestoredWait;
    /** 进程重启后首次 onAccountRunStarted 保留磁盘恢复的运行时长起点。 */
    private static volatile boolean preserveRestoredRunStart;

    private static final java.util.concurrent.atomic.AtomicBoolean syncRequested =
            new java.util.concurrent.atomic.AtomicBoolean();

    private static ScheduledExecutorService scheduler;
    private static ExecutorService switchExecutor;
    private static ExecutorService syncExecutor;

    private AccountSwitchController() {
    }

    public static void configure(Host newHost) {
        synchronized (LOCK) {
            host = newHost;
            if (processStartAt <= 0) {
                processStartAt = System.currentTimeMillis();
                loadState();
                // 无保持账号的轮次等待：重启后保持暂停，截止时间按当前配置的轮次间隔现算
                if (awaitingResume && StringUtil.isEmpty(pendingSwitchUid)
                        && roundWaitEndAt(AccountSwitchConfig.read()) > System.currentTimeMillis()) {
                    paused = true;
                }
            }
            if (scheduler == null) {
                scheduler = Executors.newSingleThreadScheduledExecutor(new DaemonThreadFactory());
                scheduler.scheduleWithFixedDelay(AccountSwitchController::tick,
                        0, 1, TimeUnit.SECONDS);
            }
            if (switchExecutor == null) {
                switchExecutor = Executors.newSingleThreadExecutor(new DaemonThreadFactory());
            }
            if (syncExecutor == null) {
                syncExecutor = Executors.newSingleThreadExecutor(new DaemonThreadFactory());
            }
        }
    }

    /** 主任务被暂停（切号中/轮次等待中）时，ApplicationHook 不应执行新一轮任务。 */
    public static boolean isPaused() {
        return paused;
    }

    /** 当前账号开始运行：记录运行时长起点。 */
    public static void onAccountRunStarted(String uid) {
        long now = System.currentTimeMillis();
        boolean keepRestoredStart = preserveRestoredRunStart;
        preserveRestoredRunStart = false;
        if (keepRestoredStart && !StringUtil.isEmpty(runStartUid) && runStartUid.equals(uid)
                && runStartTime > 0 && runStartTime <= now) {
            // 进程重启后同一账号继续沿用之前的运行时长起点
        } else {
            runStartTime = now;
        }
        runStartUid = uid == null ? "" : uid;
        tasksStartedAt = 0;
        idleSince = 0;
        nextAttemptAt = 0;
        // 保留未到期的轮次等待（进程重启恢复，或等待期间宿主重新初始化），避免被重复清空
        boolean keepRestoredWait = preserveRestoredWait
                || (awaitingResume && roundWaitEndAt(AccountSwitchConfig.read()) > System.currentTimeMillis());
        preserveRestoredWait = false;
        if (!keepRestoredWait) {
            awaitingResume = false;
            pendingSwitchUid = null;
        }
        if (roundStartedAt <= 0) {
            // 第一轮：从本轮首个账号开始运行起计时，之后每轮在切入下一轮账号时重置
            roundStartedAt = runStartTime;
        }
        intervalWaitLogged = false;
        roundWaitLastLogAt = 0;
        saveState();
        Log.record("自动切号🔄️ 账号开始运行: " + label(uid));
    }

    /** 一轮任务已下发，允许开始判断任务是否全部结束。 */
    public static void onTasksStarted() {
        tasksStartedAt = System.currentTimeMillis();
        idleSince = 0;
    }

    /**
     * 请求在后台线程同步支付宝登录账号。
     * 反射调用支付宝服务比较重，禁止在宿主主线程直接执行（会造成支付宝卡死）。
     */
    public static void requestAccountSync() {
        ExecutorService executor = syncExecutor;
        if (executor == null) {
            return;
        }
        if (!syncRequested.compareAndSet(false, true)) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    Thread.sleep(STARTUP_SYNC_DELAY_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } finally {
                    syncRequested.set(false);
                }
                syncAccountsFromHost();
            });
        } catch (Throwable t) {
            syncRequested.set(false);
            Log.printStackTrace(TAG + "#提交账号同步失败", t);
        }
    }

    /** 模块启动时把支付宝登录账号合并到公共配置，已有顺序不变，新账号追加。 */
    public static void syncAccountsFromHost() {
        lastAccountSync = System.currentTimeMillis();
        try {
            List<AccountSwitchConfig.Account> accounts =
                    AlipayAccountSwitchBridge.fetchAccountsForConfig();
            if (accounts.isEmpty()) {
                Log.record("自动切号🔄️ 未读取到支付宝登录账号");
                return;
            }
            AccountSwitchConfig.mergeHostAccounts(accounts);
            Log.record("自动切号🔄️ 账号列表已同步，共 "
                    + AccountSwitchConfig.getAccountSwitchAccounts().size() + " 个账号");
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#同步登录账号失败", t);
        }
    }

    private static void tick() {
        try {
            Host currentHost = host;
            if (currentHost == null) {
                return;
            }
            AccountSwitchConfig.Snapshot config = AccountSwitchConfig.read();
            long now = System.currentTimeMillis();
            // 账号列表读取与自动切号开关解耦：首次同步失败且列表仍为空时，关闭切号也允许补试。
            if (config.getAccountSwitchAccounts().isEmpty()
                    && (processStartAt <= 0 || now - processStartAt >= STARTUP_SYNC_DELAY_MILLIS)
                    && now - lastAccountSync >= ACCOUNT_SYNC_INTERVAL_MILLIS) {
                syncAccountsFromHost();
            }
            if (!config.isAccountSwitchEnabled()) {
                scheduledSwitchAt = 0;
                // 开关关闭期间不参与时间点判定，重新开启后也不补触发关闭期间错过的时间点
                lastScheduleCheckAt = 0;
                if (paused || awaitingResume) {
                    paused = false;
                    awaitingResume = false;
                    pendingSwitchUid = null;
                    roundWaitLastLogAt = 0;
                    holdEnteredAt = 0;
                    saveState();
                    currentHost.resume();
                }
                return;
            }
            // 定时切号优先：不管当前处于什么状态，到点立即终止任务，20 秒后切到保持账号
            if (checkScheduleTrigger(config, now)) {
                beginScheduledSwitch(currentHost);
                return;
            }
            if (switching) {
                return;
            }
            // 定时切号：任务已终止，固定等待 20 秒后切到保持账号
            if (scheduledSwitchAt > 0) {
                if (now < scheduledSwitchAt) {
                    return;
                }
                scheduledSwitchAt = 0;
                paused = true;
                switching = true;
                try {
                    switchExecutor.execute(AccountSwitchController::switchToHoldAndRun);
                } catch (Throwable t) {
                    Log.printStackTrace(TAG + "#定时切号提交失败", t);
                    switching = false;
                    paused = false;
                }
                return;
            }
            if (awaitingResume) {
                // 轮次间隔从本轮开始计时，间隔取当前配置：改设置立即生效，掉后台重启也不丢进度
                long waitEndAt = roundWaitEndAt(config);
                if (now >= waitEndAt) {
                    if (processStartAt > 0 && now - processStartAt < STARTUP_SETTLE_MILLIS) {
                        // 进程刚重启时先等宿主初始化完成，避免在初始化阶段执行轮次切换
                        return;
                    }
                    String pendingUid = pendingSwitchUid;
                    boolean force = false;
                    if (!ModelTask.isAllTaskFinished()) {
                        // 保持账号还在按自己的执行间隔跑任务，先等本轮跑完；轮次间隔为0时不套用到点延迟上限，必须等任务执行完
                        if (config.getAccountSwitchRoundIntervalMinutes() <= 0
                                || now - waitEndAt < config.getAccountSwitchOvertimeLimitMinutes() * 60_000L) {
                            return;
                        }
                        force = true;
                        Log.record("自动切号🔄️ 轮次已到点，任务超过延迟上限 "
                                + config.getAccountSwitchOvertimeLimitMinutes()
                                + " 分钟仍未结束，终止任务并强制进入下一轮");
                    }
                    pendingSwitchUid = null;
                    awaitingResume = false;
                    roundWaitLastLogAt = 0;
                    saveState();
                    if (!StringUtil.isEmpty(pendingUid) && !pendingUid.equals(currentHost.currentUid())) {
                        // 轮次等待结束：从保持账号切入下一轮账号并立即开始执行。
                        // 先暂停再提交切号，避免提交到真正执行之间又拉起新一轮任务
                        final String targetUid = pendingUid;
                        final boolean forceSwitch = force;
                        try {
                            paused = true;
                            switching = true;
                            switchExecutor.execute(() -> resumeSwitch(targetUid, forceSwitch));
                            return;
                        } catch (Throwable t) {
                            Log.printStackTrace(TAG + "#轮次切号提交失败", t);
                            switching = false;
                            paused = false;
                        }
                    }
                    // 新一轮从当前账号开始运行起计时
                    roundStartedAt = now;
                    saveState();
                    paused = false;
                    onAccountRunStarted(currentHost.currentUid());
                    currentHost.resume();
                    Log.record("自动切号🔄️ 轮次等待结束，开始运行");
                } else if (now - roundWaitLastLogAt >= ROUND_WAIT_LOG_INTERVAL_MILLIS) {
                    roundWaitLastLogAt = now;
                    long remainMinutes = (waitEndAt - now + 59_999L) / 60_000L;
                    Log.record("自动切号🔄️ 轮次等待中，当前保持账号: "
                            + label(currentHost.currentUid())
                            + "，预计还需 " + remainMinutes + " 分钟，截止 "
                            + TimeUtil.getCommonDate(waitEndAt));
                }
                return;
            }
            // 账号列表不足（例如先在设置界面建了配置文件）时定期从支付宝补全，新登录的账号会追加到末尾
            if (config.getAccountSwitchAccounts().size() < 2) {
                if (processStartAt > 0 && now - processStartAt < STARTUP_SYNC_DELAY_MILLIS) {
                    return;
                }
                if (now - lastAccountSync >= ACCOUNT_SYNC_INTERVAL_MILLIS) {
                    syncAccountsFromHost();
                }
                return;
            }
            // 未勾选参与的账号不切换：可用账号不足 2 个时无事可做
            if (config.getSwitchEnabledAccounts().size() < 2) {
                return;
            }
            if (!currentHost.isReadyForSwitch()) {
                idleSince = 0;
                return;
            }
            if (AlipayAccountSwitchBridge.shouldSkipSwitch()) {
                // 上一次切号调用未结束，或宿主未登录/未解锁：避免在 LoginServiceImpl 的同步锁外排队
                return;
            }
            // 进程刚启动时先让支付宝自己的启动/登录流程跑完
            if (processStartAt > 0 && now - processStartAt < STARTUP_SETTLE_MILLIS) {
                return;
            }
            if (runStartTime <= 0) {
                runStartTime = now;
                runStartUid = currentHost.currentUid();
                saveState();
                return;
            }
            if (tasksStartedAt <= 0) {
                return;
            }
            long intervalMillis = config.getAccountSwitchIntervalMinutes() * 60_000L;
            if (!ModelTask.isAllTaskFinished()) {
                idleSince = 0;
                intervalWaitLogged = false;
                // 切号间隔为0时必须等任务执行完再切号，不套用到点延迟上限；
                // 切号间隔不为0时到点仍未结束且超过延迟上限才参照定时切号收尾，强制切号
                if (intervalMillis > 0
                        && now - runStartTime >= intervalMillis
                        && now - runStartTime - intervalMillis
                        >= config.getAccountSwitchOvertimeLimitMinutes() * 60_000L
                        && nextAttemptAt <= now
                        && (lastSwitchEndAt <= 0 || now - lastSwitchEndAt >= MIN_SWITCH_GAP_MILLIS)) {
                    Log.record("自动切号🔄️ 已到切号时间，任务超过延迟上限 "
                            + config.getAccountSwitchOvertimeLimitMinutes()
                            + " 分钟仍未结束，终止任务并强制切号");
                    submitSwitch(config, true);
                }
                return;
            }
            if (idleSince <= 0) {
                idleSince = now;
            }
            if (now - idleSince < IDLE_GRACE_MILLIS) {
                return;
            }
            if (nextAttemptAt > now) {
                return;
            }
            if (lastSwitchEndAt > 0 && now - lastSwitchEndAt < MIN_SWITCH_GAP_MILLIS) {
                return;
            }
            if (now - runStartTime < intervalMillis) {
                // 任务已全部完成，但要等运行时长达到切号间隔，这里只提示一次
                if (!intervalWaitLogged) {
                    intervalWaitLogged = true;
                    long remainMinutes =
                            (intervalMillis - (now - runStartTime) + 59_999L) / 60_000L;
                    Log.record("自动切号🔄️ 当前账号任务已全部完成，距离切号间隔还需 "
                            + remainMinutes + " 分钟，等待中");
                }
                return;
            }
            intervalWaitLogged = false;
            submitSwitch(config, false);
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#自动切号检查失败", t);
        }
    }

    /** 提交一次切号；force=true 表示到点切号延迟上限已到，允许在任务未全部结束时强制切号。 */
    private static void submitSwitch(AccountSwitchConfig.Snapshot config, boolean force) {
        switching = true;
        try {
            switchExecutor.execute(() -> doSwitch(config, force));
        } catch (Throwable t) {
            // 提交失败必须复位，否则 switching 会一直为 true，后续所有切号检查都会被挡住
            Log.printStackTrace(TAG + "#提交切号失败", t);
            switching = false;
            nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
        }
    }

    private static void doSwitch(AccountSwitchConfig.Snapshot config, boolean force) {
        Host currentHost = host;
        boolean completed = false;
        boolean stoppedTasks = false;
        try {
            if (currentHost == null) {
                return;
            }
            // 用磁盘上的最新配置，避免切号过程中用户在设置里改了账号/顺序仍按旧快照执行
            config = AccountSwitchConfig.readFresh();
            if (!config.isAccountSwitchEnabled()) {
                Log.record("自动切号🔄️ 自动切换登录账号已关闭，取消本次切号");
                return;
            }
            if (scheduledSwitchAt > 0) {
                // 定时切号已接管，当前任务已终止，直接交给定时流程
                Log.record("自动切号🔄️ 定时切号已接管，取消本次切号");
                return;
            }
            String currentUid = AlipayAccountSwitchBridge.currentUid();
            if (StringUtil.isEmpty(currentUid)) {
                // 读不到当前账号时不能盲目切号，避免切到错误账号或把登录态切丢
                Log.record("自动切号🔄️ 读取当前登录账号失败，稍后重试");
                Log.error("自动切号🔄️ 读取当前登录账号失败，稍后重试");
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                return;
            }
            List<AlipayAccountSwitchBridge.HostAccount> hostAccounts =
                    AlipayAccountSwitchBridge.accounts();
            LinkedHashMap<String, AlipayAccountSwitchBridge.HostAccount> hostMap =
                    new LinkedHashMap<>();
            for (AlipayAccountSwitchBridge.HostAccount account : hostAccounts) {
                hostMap.put(account.uid, account);
            }
            // 只用勾选参与的账号，未勾选的账号保留在配置里但不参与切换
            List<AccountSwitchConfig.Account> ordered = config.getSwitchEnabledAccounts();
            if (ordered.size() < 2) {
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                return;
            }

            int currentIndex = indexOf(ordered, currentUid);
            int holdIndex = indexOf(ordered, config.getAccountSwitchFinalAccountUid());
            AccountSwitchConfig.Account holdAccount = holdIndex >= 0 ? ordered.get(holdIndex) : null;
            // 最终保持账号必须有登录记录，否则退回“回到列表第一个账号”的逻辑
            boolean holdUsable = holdIndex >= 0 && holdAccount != null
                    && !StringUtil.isEmpty(resolveLoginId(holdAccount, hostMap));

            boolean currentIsHold = holdUsable && currentUid.equals(holdAccount.getUid());
            // 保持账号作为轮次边界的那次访问结束后，从列表第一个账号开始新一轮
            boolean boundaryHold = currentIsHold && holdEnteredAt > 0;

            int start = boundaryHold ? 0 : (currentIndex >= 0 ? currentIndex + 1 : 0);
            AccountSwitchConfig.Account target = null;
            boolean roundEnd = false;
            boolean arrivingHold = false;
            boolean sameAccount = false;
            // 本轮已确认需要手动登录(1014)的账号：跳过并继续尝试它后面的账号
            Set<String> manualLoginUids = new HashSet<>();
            boolean manualLoginFailed = false;
            boolean roundWaitChecked = false;
            while (true) {
                target = null;
                int targetIndex = -1;
                for (int step = 0; step < ordered.size(); step++) {
                    int index = (start + step) % ordered.size();
                    AccountSwitchConfig.Account candidate = ordered.get(index);
                    if (candidate == null || StringUtil.isEmpty(candidate.getUid())) {
                        continue;
                    }
                    if (candidate.getUid().equals(currentUid)) {
                        continue;
                    }
                    if (manualLoginUids.contains(candidate.getUid())) {
                        continue;
                    }
                    if (StringUtil.isEmpty(resolveLoginId(candidate, hostMap))) {
                        // 该账号在支付宝本地已无登录记录，跳过
                        continue;
                    }
                    target = candidate;
                    targetIndex = index;
                    break;
                }

                if (target == null) {
                    Log.record("自动切号🔄️ 没有可切换的账号，稍后重试");
                    nextAttemptAt = System.currentTimeMillis()
                            + (manualLoginFailed ? failedRetryMillis() : FAILED_RETRY_MILLIS);
                    return;
                }

                // 列表走完（回到开头）：当前账号不是保持账号时，先切到保持账号执行一次，作为一轮结束
                boolean wrapped = !boundaryHold && (currentIndex < 0 || targetIndex <= currentIndex);
                roundEnd = false;
                arrivingHold = false;
                if (wrapped && holdUsable && !currentIsHold
                        && !manualLoginUids.contains(holdAccount.getUid())) {
                    target = holdAccount;
                    roundEnd = true;
                    arrivingHold = true;
                } else if (wrapped && !holdUsable && currentIndex >= 0) {
                    // 未配置/不可用最终保持账号时，目标下标回退即视为一圈结束
                    roundEnd = true;
                } else if (holdUsable && isSameAccount(target, holdAccount)
                        && isHoldLastAvailable(ordered, holdIndex, currentUid, hostMap)) {
                    // 按列表顺序正好轮到保持账号，且它后面没有其它可切账号：执行一次后进入轮次等待
                    roundEnd = true;
                    arrivingHold = true;
                }

                String loginId = resolveLoginId(target, hostMap);
                sameAccount = target.getUid().equals(currentUid);

                // 保持账号本轮任务已执行完：轮次间隔从这一轮开始计时，期间保持账号继续按它自己的执行间隔运行、不切号；
                // 本轮已跑满轮次间隔就直接切到下一个账号，没到就等剩余时间，并且等当前这轮任务跑完再切
                long roundIntervalMinutes = config.getAccountSwitchRoundIntervalMinutes();
                // holdEnteredAt>0 表示当前这次是“一轮结束”切入的保持账号；按列表顺序顺路经过的不做等待
                if (!roundWaitChecked && currentIsHold && holdEnteredAt > 0 && roundIntervalMinutes > 0
                        && !scheduledHoldRound) {
                    roundWaitChecked = true;
                    long waitRemainMillis = roundStartedAt + roundIntervalMinutes * 60_000L
                            - System.currentTimeMillis();
                    if (waitRemainMillis > 0) {
                        awaitingResume = true;
                        pendingSwitchUid = target.getUid();
                        roundWaitLastLogAt = System.currentTimeMillis();
                        saveState();
                        completed = true;
                        Log.record("自动切号🔄️ 保持账号 " + label(currentUid) + " 进入轮次等待，期间按执行间隔继续运行，约 "
                                + ((waitRemainMillis + 59_999L) / 60_000L) + " 分钟后"
                                + (sameAccount ? "继续执行" : "切换到 " + label(target)));
                        return;
                    }
                    Log.record("自动切号🔄️ 保持账号 " + label(currentUid) + " 的轮次等待时间已到，直接切换");
                }

                Log.record("自动切号🔄️ 开始切换: " + label(currentUid) + " -> " + label(target)
                        + (roundEnd ? "（本轮结束）" : ""));
                if (!stoppedTasks) {
                    paused = true;
                    stoppedTasks = true;
                    currentHost.pause();
                    if (!waitForTasksFinished()) {
                        if (!force) {
                            // 还有同步/异步任务在跑（例如正在偷能量），此时切号会打断任务并把请求带偏，取消本次切号
                            Log.record("自动切号🔄️ 当前账号任务尚未全部结束，取消本次切号，稍后重试");
                            return;
                        }
                        // 已到延迟上限：与定时切号一样先终止任务、有界等待收尾，再强制切号，避免单个任务卡死导致永不切号
                        Log.record("自动切号🔄️ 任务仍未全部结束，按到点延迟上限继续强制切号");
                    }
                }

                if (sameAccount) {
                    break;
                }
                boolean accepted = AlipayAccountSwitchBridge.switchTo(target.getUid(), loginId);
                if (!accepted && AlipayAccountSwitchBridge.isSwitchTimedOut()) {
                    // 超时只代表我们放弃等待，宿主调用可能仍在执行：先复核实际登录账号
                    if (target.getUid().equals(AlipayAccountSwitchBridge.currentUid())) {
                        Log.record("自动切号🔄️ 切号超时后复核，当前已是目标账号: " + label(target));
                        accepted = true;
                    } else {
                        Log.record("自动切号🔄️ 切号调用超时，当前账号未变成目标账号，稍后重试");
                        Log.error("自动切号🔄️ 切号调用超时，当前账号未变成目标账号，稍后重试");
                        nextAttemptAt = System.currentTimeMillis() + TIMEOUT_RETRY_MILLIS;
                        return;
                    }
                }
                if (accepted) {
                    if (!waitForAccount(target.getUid())) {
                        Log.record("自动切号🔄️ 等待账号切换超时");
                        return;
                    }
                    break;
                }
                if (!AlipayAccountSwitchBridge.isManualLoginRequired()) {
                    logSwitchRejected();
                    return;
                }
                // 1014 前确认当前登录态没被改变：已变化/未登录时不再顺延，按失败恢复后重试
                String stillUid = currentHost.currentUid();
                if (StringUtil.isEmpty(stillUid) || !stillUid.equals(currentUid)) {
                    Log.record("自动切号🔄️ 目标账号 " + label(target) + " 需要手动登录，且当前登录账号已变化: "
                            + label(currentUid) + " -> " + label(stillUid) + "，取消本次切号");
                    Log.error("自动切号🔄️ 目标账号 " + label(target) + " 需要手动登录，且当前登录账号已变化: "
                            + label(currentUid) + " -> " + label(stillUid) + "，取消本次切号");
                    nextAttemptAt = System.currentTimeMillis() + failedRetryMillis();
                    return;
                }
                // 目标账号需要重新输入密码(1014)：跳过它，立即尝试它后面的账号；当前账号保持暂停、不启动任务
                manualLoginUids.add(target.getUid());
                manualLoginFailed = true;
                Log.record("自动切号🔄️ 目标账号 " + label(target) + " 需要手动登录，跳过并尝试下一个账号");
            }

            if (arrivingHold) {
                // 到达最终保持账号：记录本次进入时间，先执行一次任务，跑完后再检查轮次等待是否已到
                holdEnteredAt = System.currentTimeMillis();
                awaitingResume = false;
                pendingSwitchUid = null;
                scheduledHoldRound = false;
                saveState();
                if (scheduledSwitchAt <= 0) {
                    paused = false;
                }
                completed = currentHost.initialize(target.getUid(), true);
                if (!completed) {
                    Log.record("自动切号🔄️ 切换到最终保持账号后加载账号失败");
                    Log.error("自动切号🔄️ 切换到最终保持账号后加载账号失败");
                } else {
                    Log.record("自动切号🔄️ 已切换到最终保持账号 " + label(target) + "，开始执行");
                }
            } else if (roundEnd) {
                awaitingResume = true;
                paused = true;
                pendingSwitchUid = null;
                roundWaitLastLogAt = System.currentTimeMillis();
                saveState();
                if (!sameAccount && !currentHost.initialize(target.getUid(), false)) {
                    Log.record("自动切号🔄️ 切换后加载账号失败");
                    Log.error("自动切号🔄️ 切换后加载账号失败");
                    return;
                }
                completed = true;
                Log.record("自动切号🔄️ 已切换到账号 " + label(target) + "，等待轮次间隔 "
                        + config.getAccountSwitchRoundIntervalMinutes() + " 分钟");
                if (roundWaitEndAt(config) <= System.currentTimeMillis() && scheduledSwitchAt <= 0) {
                    // 本轮已跑满轮次间隔：不停机，直接开始新一轮
                    awaitingResume = false;
                    paused = false;
                    roundWaitLastLogAt = 0;
                    roundStartedAt = System.currentTimeMillis();
                    onAccountRunStarted(target.getUid());
                    currentHost.resume();
                }
            } else {
                if (scheduledSwitchAt <= 0) {
                    paused = false;
                }
                completed = currentHost.initialize(target.getUid(), true);
                if (!completed) {
                    Log.record("自动切号🔄️ 切换后加载账号失败");
                    Log.error("自动切号🔄️ 切换后加载账号失败");
                }
                Log.record("自动切号🔄️ 已切换到账号: " + label(target));
                if (boundaryHold && !scheduledHoldRound) {
                    // 本轮在保持账号处结束：新一轮从这次切走开始计时（顺路经过保持账号不算一轮结束）
                    // 定时切号进入保持账号时已经重置本轮起点，这里不再二次重置
                    roundStartedAt = System.currentTimeMillis();
                }
                if (currentIsHold) {
                    // 清理保持账号边界状态；原地继续执行时重新记录进入时间
                    holdEnteredAt = sameAccount ? System.currentTimeMillis() : 0L;
                    scheduledHoldRound = false;
                }
                saveState();
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#切换账号失败", t);
        } finally {
            if (!completed && stoppedTasks && host != null) {
                if (scheduledSwitchAt > 0) {
                    // 定时切号已接管，保持任务停止，等定时流程处理
                    paused = true;
                } else {
                    // 切号失败：恢复当前账号运行，避免任务一直停着
                    awaitingResume = false;
                    pendingSwitchUid = null;
                    paused = false;
                    try {
                        host.resume();
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG + "#恢复任务失败", t);
                    }
                    // resume 会重置 nextAttemptAt，这里要放在后面设置才能生效
                    nextAttemptAt = System.currentTimeMillis() + failedRetryMillis();
                }
            }
            if (stoppedTasks) {
                lastSwitchEndAt = System.currentTimeMillis();
            }
            switching = false;
        }
    }

    /**
     * 轮次等待结束后执行：从保持账号切换到下一轮账号，并立即开始执行任务。
     */
    private static void resumeSwitch(String targetUid, boolean force) {
        Host currentHost = host;
        boolean completed = false;
        boolean stoppedTasks = false;
        try {
            if (currentHost == null) {
                return;
            }
            // 等待期间配置可能已变，按磁盘最新内容确认开关与登录记录
            AccountSwitchConfig.Snapshot config = AccountSwitchConfig.readFresh();
            if (!config.isAccountSwitchEnabled()) {
                Log.record("自动切号🔄️ 自动切换登录账号已关闭，取消本次切号");
                return;
            }
            if (scheduledSwitchAt > 0) {
                Log.record("自动切号🔄️ 定时切号已接管，取消本次轮次切号");
                return;
            }
            List<AccountSwitchConfig.Account> ordered = config.getSwitchEnabledAccounts();
            LinkedHashMap<String, AlipayAccountSwitchBridge.HostAccount> hostMap = new LinkedHashMap<>();
            for (AlipayAccountSwitchBridge.HostAccount account : AlipayAccountSwitchBridge.accounts()) {
                if (account != null) {
                    hostMap.put(account.uid, account);
                }
            }
            String switchUid = targetUid;
            // 本轮切号开始时的登录账号，1014 后用它确认登录态是否被改变
            String startedUid = currentHost.currentUid();
            // 本轮已确认需要手动登录(1014)的账号：跳过并继续尝试它后面的账号
            Set<String> manualLoginUids = new HashSet<>();
            while (true) {
                AlipayAccountSwitchBridge.HostAccount hostAccount = hostMap.get(switchUid);
                String loginId = hostAccount == null ? null : hostAccount.loginId;
                if (StringUtil.isEmpty(loginId)) {
                    Log.record("自动切号🔄️ 目标账号已无登录记录，取消本次切号");
                    return;
                }
                Log.record("自动切号🔄️ 轮次等待结束，开始切换: "
                        + label(currentHost.currentUid()) + " -> " + label(switchUid));
                if (!stoppedTasks) {
                    paused = true;
                    stoppedTasks = true;
                    currentHost.pause();
                    if (!waitForTasksFinished()) {
                        if (!force) {
                            Log.record("自动切号🔄️ 当前账号任务尚未全部结束，取消本次轮次切号，稍后重试");
                            return;
                        }
                        // 轮次到点且超过延迟上限：先终止任务、有界等待收尾，再强制切入下一轮
                        Log.record("自动切号🔄️ 任务仍未全部结束，按到点延迟上限继续强制切号");
                    }
                }
                boolean accepted = AlipayAccountSwitchBridge.switchTo(switchUid, loginId);
                if (!accepted && AlipayAccountSwitchBridge.isSwitchTimedOut()) {
                    // 超时只代表我们放弃等待，宿主调用可能仍在执行：先复核实际登录账号
                    if (switchUid.equals(AlipayAccountSwitchBridge.currentUid())) {
                        Log.record("自动切号🔄️ 切号超时后复核，当前已是目标账号: " + label(switchUid));
                        accepted = true;
                    } else {
                        Log.record("自动切号🔄️ 切号调用超时，当前账号未变成目标账号，稍后重试");
                        Log.error("自动切号🔄️ 切号调用超时，当前账号未变成目标账号，稍后重试");
                        nextAttemptAt = System.currentTimeMillis() + TIMEOUT_RETRY_MILLIS;
                        return;
                    }
                }
                if (accepted) {
                    if (!waitForAccount(switchUid)) {
                        Log.record("自动切号🔄️ 等待账号切换超时");
                        return;
                    }
                    break;
                }
                if (!AlipayAccountSwitchBridge.isManualLoginRequired()) {
                    logSwitchRejected();
                    return;
                }
                // 1014 前确认当前登录态没被改变：已变化/未登录时不再顺延，按失败恢复后重试
                String stillUid = currentHost.currentUid();
                if (StringUtil.isEmpty(stillUid) || !stillUid.equals(startedUid)) {
                    Log.record("自动切号🔄️ 目标账号 " + label(switchUid) + " 需要手动登录，且当前登录账号已变化: "
                            + label(startedUid) + " -> " + label(stillUid) + "，取消本次切号");
                    Log.error("自动切号🔄️ 目标账号 " + label(switchUid) + " 需要手动登录，且当前登录账号已变化: "
                            + label(startedUid) + " -> " + label(stillUid) + "，取消本次切号");
                    nextAttemptAt = System.currentTimeMillis() + failedRetryMillis();
                    return;
                }
                // 目标账号需要重新输入密码(1014)：跳过它，立即尝试它后面的账号；当前账号保持暂停、不启动任务
                manualLoginUids.add(switchUid);
                Log.record("自动切号🔄️ 目标账号 " + label(switchUid) + " 需要手动登录，跳过并尝试下一个账号");
                AccountSwitchConfig.Account next = nextSwitchCandidate(
                        ordered, switchUid, currentHost.currentUid(), manualLoginUids, hostMap);
                if (next == null) {
                    Log.record("自动切号🔄️ 没有可切换的账号，稍后重试");
                    nextAttemptAt = System.currentTimeMillis() + failedRetryMillis();
                    return;
                }
                switchUid = next.getUid();
            }
            if (scheduledSwitchAt <= 0) {
                paused = false;
            }
            completed = currentHost.initialize(switchUid, true);
            if (completed) {
                holdEnteredAt = 0L;
                awaitingResume = false;
                pendingSwitchUid = null;
                // 新一轮从切入该账号开始计时
                roundStartedAt = System.currentTimeMillis();
                saveState();
                Log.record("自动切号🔄️ 已切换到账号: " + label(switchUid));
            } else {
                Log.record("自动切号🔄️ 切换后加载账号失败");
                Log.error("自动切号🔄️ 切换后加载账号失败");
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#轮次切号失败", t);
        } finally {
            if (!completed && host != null) {
                if (scheduledSwitchAt > 0) {
                    // 定时切号已接管，保持任务停止
                    paused = true;
                } else {
                    // 切号失败/取消：恢复当前保持账号运行，避免任务一直停着
                    paused = false;
                    try {
                        host.resume();
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG + "#恢复任务失败", t);
                    }
                    nextAttemptAt = System.currentTimeMillis() + failedRetryMillis();
                }
            }
            if (stoppedTasks) {
                lastSwitchEndAt = System.currentTimeMillis();
            }
            saveState();
            switching = false;
        }
    }

    /**
     * 定时切号第一步：不管当前处于什么状态，立即终止当前账号任务，
     * 终止完成后固定等待 20 秒，再切到保持账号重新执行。
     */
    private static void beginScheduledSwitch(Host currentHost) {
        if (awaitingResume && currentHost != null) {
            // 定时点优先：轮次等待中直接结束等待，立即开始下一轮，不再继续等剩余时间
            AccountSwitchConfig.Snapshot config = AccountSwitchConfig.read();
            String targetUid = pendingSwitchUid;
            if (StringUtil.isEmpty(targetUid)) {
                List<AccountSwitchConfig.Account> enabled = config.getSwitchEnabledAccounts();
                targetUid = enabled.isEmpty() ? null : enabled.get(0).getUid();
            }
            if (!StringUtil.isEmpty(targetUid)) {
                String currentUid = currentHost.currentUid();
                awaitingResume = false;
                pendingSwitchUid = null;
                roundWaitLastLogAt = 0;
                scheduledHoldRound = false;
                scheduledRetryCount = 0;
                scheduledSwitchAt = 0;
                if (targetUid.equals(currentUid)) {
                    // 下一轮就从当前账号开始：直接恢复执行
                    roundStartedAt = System.currentTimeMillis();
                    paused = false;
                    saveState();
                    onAccountRunStarted(currentUid);
                    currentHost.resume();
                    Log.record("自动切号🔄️ 定时切号：轮次等待提前结束，直接开始新一轮");
                } else {
                    paused = true;
                    switching = true;
                    saveState();
                    final String target = targetUid;
                    try {
                        switchExecutor.execute(() -> resumeSwitch(target, true));
                        Log.record("自动切号🔄️ 定时切号：轮次等待提前结束，立即开始下一轮 -> "
                                + label(targetUid));
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG + "#轮次切号提交失败", t);
                        switching = false;
                        paused = false;
                    }
                }
                return;
            }
        }
        paused = true;
        awaitingResume = false;
        pendingSwitchUid = null;
        roundWaitLastLogAt = 0;
        saveState();
        if (currentHost != null) {
            try {
                currentHost.pause();
            } catch (Throwable t) {
                Log.printStackTrace(TAG + "#定时切号终止任务失败", t);
            }
        }
        // 每次到点都重新计时，若上一次定时切号还在执行，直接以本次为准
        scheduledRetryCount = 0;
        scheduledSwitchAt = System.currentTimeMillis() + SCHEDULE_SWITCH_DELAY_MILLIS;
        Log.record("自动切号🔄️ 定时切号时间到，已终止当前账号任务，20 秒后切换到保持账号");
    }

    /**
     * 判断是否有「切换账号定时执行」时间点落在上一次检查到现在之间。
     * 命中后记录该时间点，避免同一天同一时间重复触发；进程刚启动时只记录起点，不补触发历史时间点。
     */
    private static boolean checkScheduleTrigger(AccountSwitchConfig.Snapshot config, long now) {
        long previous = lastScheduleCheckAt;
        lastScheduleCheckAt = now;
        List<String> times = config.getAccountSwitchScheduleTimes();
        if (times.isEmpty() || previous <= 0 || now <= previous) {
            return false;
        }
        long todayStart = TimeUtil.getToday().getTimeInMillis();
        if (todayStart != scheduleDayStart) {
            scheduleDayStart = todayStart;
            firedSchedulePoints.clear();
        }
        for (String time : times) {
            Calendar calendar = TimeUtil.getCalendarByTimeStr(now, time);
            if (calendar == null) {
                continue;
            }
            long scheduledAt = calendar.getTimeInMillis();
            if (scheduledAt <= previous || scheduledAt > now) {
                continue;
            }
            if (firedSchedulePoints.add(todayStart + "|" + time)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 定时切号：任务已终止且等待结束后，切换到最终保持账号并立即执行一轮；
     * 未配置可用的保持账号时，退回列表第一个可用账号。
     */
    private static void switchToHoldAndRun() {
        Host currentHost = host;
        boolean completed = false;
        boolean retryable = false;
        try {
            if (currentHost == null) {
                return;
            }
            AccountSwitchConfig.Snapshot config = AccountSwitchConfig.readFresh();
            if (!config.isAccountSwitchEnabled()) {
                Log.record("自动切号🔄️ 自动切换登录账号已关闭，取消定时切号");
                return;
            }
            String currentUid = AlipayAccountSwitchBridge.currentUid();
            if (StringUtil.isEmpty(currentUid)) {
                Log.record("自动切号🔄️ 读取当前登录账号失败，取消定时切号");
                Log.error("自动切号🔄️ 读取当前登录账号失败，取消定时切号");
                return;
            }
            LinkedHashMap<String, AlipayAccountSwitchBridge.HostAccount> hostMap =
                    new LinkedHashMap<>();
            for (AlipayAccountSwitchBridge.HostAccount account : AlipayAccountSwitchBridge.accounts()) {
                if (account != null) {
                    hostMap.put(account.uid, account);
                }
            }
            List<AccountSwitchConfig.Account> ordered = config.getSwitchEnabledAccounts();
            AccountSwitchConfig.Account target = null;
            int holdIndex = indexOf(ordered, config.getAccountSwitchFinalAccountUid());
            if (holdIndex >= 0
                    && !StringUtil.isEmpty(resolveLoginId(ordered.get(holdIndex), hostMap))) {
                target = ordered.get(holdIndex);
            } else {
                for (AccountSwitchConfig.Account account : ordered) {
                    if (!StringUtil.isEmpty(resolveLoginId(account, hostMap))) {
                        target = account;
                        break;
                    }
                }
            }
            if (target == null) {
                Log.record("自动切号🔄️ 定时切号未找到可切换的账号");
                return;
            }
            String targetUid = target.getUid();
            String loginId = resolveLoginId(target, hostMap);
            boolean sameAccount = targetUid.equals(currentUid);
            retryable = true;
            // 本轮已确认需要手动登录(1014)的账号：跳过并继续尝试它后面的账号
            Set<String> manualLoginUids = new HashSet<>();
            boolean tasksStopped = false;
            while (true) {
                if (sameAccount) {
                    // 当前已是保持账号：不发起无意义的切换，直接开始执行本轮任务
                    Log.record("自动切号🔄️ 定时切号：当前已是保持账号 " + label(currentUid) + "，直接开始执行");
                    break;
                }
                Log.record("自动切号🔄️ 定时切号开始: " + label(currentUid) + " -> " + label(targetUid));
                if (!tasksStopped) {
                    paused = true;
                    currentHost.pause();
                    if (!waitForTasksFinished()) {
                        // 定时切号虽然会强制终止任务，但任务真正停下前不能切号
                        Log.record("自动切号🔄️ 当前账号任务尚未全部结束，取消本次定时切号，稍后重试");
                        return;
                    }
                    tasksStopped = true;
                }
                boolean accepted = AlipayAccountSwitchBridge.switchTo(targetUid, loginId);
                if (!accepted && AlipayAccountSwitchBridge.isSwitchTimedOut()) {
                    // 超时只代表我们放弃等待，宿主调用可能仍在执行：先复核实际登录账号
                    if (targetUid.equals(AlipayAccountSwitchBridge.currentUid())) {
                        Log.record("自动切号🔄️ 切号超时后复核，当前已是目标账号: " + label(targetUid));
                        accepted = true;
                    } else {
                        Log.record("自动切号🔄️ 切号调用超时，当前账号未变成目标账号，稍后重试");
                        Log.error("自动切号🔄️ 切号调用超时，当前账号未变成目标账号，稍后重试");
                        nextAttemptAt = System.currentTimeMillis() + TIMEOUT_RETRY_MILLIS;
                        return;
                    }
                }
                if (accepted) {
                    if (!waitForAccount(targetUid)) {
                        Log.record("自动切号🔄️ 等待账号切换超时");
                        return;
                    }
                    break;
                }
                if (!AlipayAccountSwitchBridge.isManualLoginRequired()) {
                    logSwitchRejected();
                    return;
                }
                // 1014 前确认当前登录态没被改变：已变化/未登录时不再顺延，按失败恢复后重试
                String stillUid = currentHost.currentUid();
                if (StringUtil.isEmpty(stillUid) || !stillUid.equals(currentUid)) {
                    Log.record("自动切号🔄️ 目标账号 " + label(targetUid) + " 需要手动登录，且当前登录账号已变化: "
                            + label(currentUid) + " -> " + label(stillUid) + "，取消本次切号");
                    Log.error("自动切号🔄️ 目标账号 " + label(targetUid) + " 需要手动登录，且当前登录账号已变化: "
                            + label(currentUid) + " -> " + label(stillUid) + "，取消本次切号");
                    return;
                }
                // 目标账号需要重新输入密码(1014)：跳过它，立即尝试它后面的账号；当前账号保持暂停、不启动任务
                manualLoginUids.add(targetUid);
                Log.record("自动切号🔄️ 目标账号 " + label(targetUid) + " 需要手动登录，跳过并尝试下一个账号");
                AccountSwitchConfig.Account next = nextSwitchCandidate(
                        ordered, targetUid, currentUid, manualLoginUids, hostMap);
                if (next == null) {
                    Log.record("自动切号🔄️ 定时切号未找到可切换的账号");
                    return;
                }
                targetUid = next.getUid();
                loginId = resolveLoginId(next, hostMap);
                sameAccount = false;
            }
            if (scheduledSwitchAt > 0) {
                // 执行期间又有新的定时点到达：放弃本次，等新的定时流程重新执行
                Log.record("自动切号🔄️ 新的定时切号已接管，取消本次切换");
                return;
            }
            long scheduledRoundStartedAt = System.currentTimeMillis();
            holdEnteredAt = scheduledRoundStartedAt;
            awaitingResume = false;
            pendingSwitchUid = null;
            // 定时切号回到保持账号即开始新一轮计时，保持账号的执行时间也计入轮次间隔；
            // 本轮执行完直接继续切后面的账号，切走时不再二次重置起点。
            scheduledHoldRound = true;
            roundStartedAt = scheduledRoundStartedAt;
            saveState();
            paused = false;
            completed = currentHost.initialize(targetUid, true);
            if (completed) {
                Log.record("自动切号🔄️ 定时切号完成，已切换到 " + label(targetUid) + " 并开始执行");
            } else {
                Log.record("自动切号🔄️ 切换后加载账号失败");
                Log.error("自动切号🔄️ 切换后加载账号失败");
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#定时切号失败", t);
        } finally {
            if (!completed && host != null) {
                if (scheduledSwitchAt > 0) {
                    // 新的定时切号已接管，保持任务停止
                    paused = true;
                } else {
                    // 取消/失败：先恢复当前账号运行，避免任务一直停着
                    paused = false;
                    try {
                        host.resume();
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG + "#恢复任务失败", t);
                    }
                    nextAttemptAt = System.currentTimeMillis() + failedRetryMillis();
                    // 定时切号是硬需求：失败后自动重试，避免当天这个时间点直接作废
                    if (retryable && scheduledRetryCount < SCHEDULED_MAX_RETRY) {
                        scheduledRetryCount++;
                        scheduledSwitchAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                        Log.record("自动切号🔄️ 定时切号失败，60 秒后重试（第 "
                                + scheduledRetryCount + " 次）");
                        Log.error("自动切号🔄️ 定时切号失败，60 秒后重试（第 "
                                + scheduledRetryCount + " 次）");
                    } else if (retryable) {
                        scheduledRetryCount = 0;
                        Log.record("自动切号🔄️ 定时切号重试次数已达上限，放弃本次");
                    }
                }
            } else if (completed) {
                scheduledRetryCount = 0;
            }
            lastSwitchEndAt = System.currentTimeMillis();
            switching = false;
        }
    }

    /**
     * 切号前确认当前账号的同步/异步任务都已真正结束。
     * 任务线程仍在执行（例如还在偷能量）时返回 false，调用方必须放弃本次切号。
     */
    private static boolean waitForTasksFinished() {
        long deadline = System.currentTimeMillis() + TASK_FINISH_WAIT_MILLIS;
        while (!ModelTask.isAllTaskFinished()) {
            if (System.currentTimeMillis() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(SWITCH_POLL_INTERVAL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    private static boolean waitForAccount(String targetUid) {
        for (int i = 0; i < SWITCH_POLL_COUNT; i++) {
            try {
                Thread.sleep(SWITCH_POLL_INTERVAL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            String currentUid = AlipayAccountSwitchBridge.currentUid();
            if (targetUid.equals(currentUid)) {
                return true;
            }
        }
        return false;
    }

    private static String resolveLoginId(AccountSwitchConfig.Account account,
                                         Map<String, AlipayAccountSwitchBridge.HostAccount> hostMap) {
        if (account == null) {
            return null;
        }
        AlipayAccountSwitchBridge.HostAccount hostAccount = hostMap.get(account.getUid());
        if (hostAccount != null && !StringUtil.isEmpty(hostAccount.loginId)) {
            return hostAccount.loginId;
        }
        return account.getLoginId();
    }

    private static int indexOf(List<AccountSwitchConfig.Account> accounts, String uid) {
        if (StringUtil.isEmpty(uid)) {
            return -1;
        }
        for (int i = 0; i < accounts.size(); i++) {
            AccountSwitchConfig.Account account = accounts.get(i);
            if (account != null && uid.equals(account.getUid())) {
                return i;
            }
        }
        return -1;
    }

    /** 保持账号之后是否还有可切换的账号（有则说明它不是列表里最后一个，按普通账号处理）。 */
    private static boolean isHoldLastAvailable(List<AccountSwitchConfig.Account> ordered, int holdIndex,
                                               String currentUid,
                                               Map<String, AlipayAccountSwitchBridge.HostAccount> hostMap) {
        for (int i = holdIndex + 1; i < ordered.size(); i++) {
            AccountSwitchConfig.Account account = ordered.get(i);
            if (account == null || StringUtil.isEmpty(account.getUid())
                    || account.getUid().equals(currentUid)) {
                continue;
            }
            if (!StringUtil.isEmpty(resolveLoginId(account, hostMap))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 轮次等待截止时间 = 本轮开始时间 + 当前配置的轮次间隔。
     * 本轮起点落盘保证掉后台/重启后续接，间隔每次现读保证改设置立即生效。
     */
    private static long roundWaitEndAt(AccountSwitchConfig.Snapshot config) {
        return roundStartedAt + config.getAccountSwitchRoundIntervalMinutes() * 60_000L;
    }

    /**
     * 从 fromUid 之后按列表顺序找下一个可切账号：
     * 跳过当前账号、本轮已确认需要手动登录(1014)的账号、以及本地无登录记录的账号。
     */
    private static AccountSwitchConfig.Account nextSwitchCandidate(
            List<AccountSwitchConfig.Account> ordered, String fromUid, String currentUid,
            Set<String> skipUids,
            Map<String, AlipayAccountSwitchBridge.HostAccount> hostMap) {
        int fromIndex = indexOf(ordered, fromUid);
        int start = fromIndex >= 0 ? fromIndex + 1 : 0;
        for (int step = 0; step < ordered.size(); step++) {
            int index = (start + step) % ordered.size();
            AccountSwitchConfig.Account candidate = ordered.get(index);
            if (candidate == null || StringUtil.isEmpty(candidate.getUid())) {
                continue;
            }
            if (candidate.getUid().equals(currentUid) || skipUids.contains(candidate.getUid())) {
                continue;
            }
            if (StringUtil.isEmpty(resolveLoginId(candidate, hostMap))) {
                continue;
            }
            return candidate;
        }
        return null;
    }

    /** 切号被拒时的日志（目标凭证失效 1014 已在上层跳过处理，这里只处理其余拒绝原因）。 */
    private static void logSwitchRejected() {
        Log.record("自动切号🔄️ 支付宝未受理切号请求");
    }

    /** 失败重试间隔：需要重新登录时拉长间隔，避免无意义地反复尝试。 */
    private static long failedRetryMillis() {
        return AlipayAccountSwitchBridge.isManualLoginRequired()
                ? MANUAL_LOGIN_RETRY_MILLIS : FAILED_RETRY_MILLIS;
    }

    private static boolean isSameAccount(AccountSwitchConfig.Account left,
                                         AccountSwitchConfig.Account right) {
        return left != null && right != null
                && !StringUtil.isEmpty(left.getUid())
                && left.getUid().equals(right.getUid());
    }

    private static File stateFile() {
        return new File(FileUtil.CONFIG_DIRECTORY_FILE, STATE_FILE_NAME);
    }

    private static synchronized void loadState() {
        try {
            File file = stateFile();
            if (!file.isFile()) {
                return;
            }
            String text = FileUtil.readFromFile(file);
            if (StringUtil.isEmpty(text)) {
                return;
            }
            JSONObject json = new JSONObject(text);
            holdEnteredAt = json.optLong("holdEnteredAt", 0L);
            scheduledHoldRound = json.optBoolean("scheduledHoldRound", false);
            awaitingResume = json.optBoolean("awaitingResume", false);
            roundStartedAt = json.optLong("roundStartedAt", 0L);
            pendingSwitchUid = json.optString("pendingSwitchUid", "");
            runStartTime = json.optLong("runStartTime", 0L);
            runStartUid = json.optString("runStartUid", "");
            long now = System.currentTimeMillis();
            if (runStartTime <= 0L || runStartTime > now) {
                runStartTime = 0L;
            }
            if (roundStartedAt <= 0L || roundStartedAt > now) {
                roundStartedAt = 0L;
            }
            preserveRestoredWait = awaitingResume || holdEnteredAt > 0;
            preserveRestoredRunStart = runStartTime > 0L && !StringUtil.isEmpty(runStartUid);
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#读取切号状态失败", t);
        }
    }

    private static synchronized void saveState() {
        try {
            JSONObject json = new JSONObject();
            json.put("holdEnteredAt", holdEnteredAt);
            json.put("awaitingResume", awaitingResume);
            json.put("roundStartedAt", roundStartedAt);
            json.put("scheduledHoldRound", scheduledHoldRound);
            json.put("pendingSwitchUid", pendingSwitchUid == null ? "" : pendingSwitchUid);
            json.put("runStartTime", runStartTime);
            json.put("runStartUid", runStartUid == null ? "" : runStartUid);
            File file = stateFile();
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            FileUtil.write2File(json.toString(2), file);
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#保存切号状态失败", t);
        }
    }

    /** 日志统一用登录名(loginId)显示账号，查不到再退回 uid。 */
    private static String label(String uid) {
        if (StringUtil.isEmpty(uid)) {
            return "未知";
        }
        for (AccountSwitchConfig.Account account : AccountSwitchConfig.getAccountSwitchAccounts()) {
            if (account != null && uid.equals(account.getUid())) {
                if (!StringUtil.isEmpty(account.getLoginId())) {
                    return account.getLoginId();
                }
                break;
            }
        }
        return uid;
    }

    private static String label(AccountSwitchConfig.Account account) {
        if (account == null) {
            return "未知";
        }
        if (!StringUtil.isEmpty(account.getLoginId())) {
            return account.getLoginId();
        }
        if (!StringUtil.isEmpty(account.getName())) {
            return account.getName();
        }
        return StringUtil.isEmpty(account.getUid()) ? "未知" : account.getUid();
    }

    private static final class DaemonThreadFactory implements ThreadFactory {
        private int index;

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "AccountSwitch-" + (++index));
            thread.setDaemon(true);
            return thread;
        }
    }
}
