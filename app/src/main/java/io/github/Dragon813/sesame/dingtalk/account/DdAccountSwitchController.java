package io.github.Dragon813.sesame.dingtalk.account;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.dingtalk.log.DdRecord;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.StringUtil;
import io.github.Dragon813.sesame.util.TimeUtil;

/**
 * 钉钉自动切号调度器。
 *
 * <p>仿照支付宝侧 {@link io.github.Dragon813.sesame.hook.AccountSwitchController} 的完整规则：
 * 1) 按 config/config_common.json 中勾选的账号列表顺序循环切换；
 * 2) 当前账号任务全部结束 + 运行时长达到「切号间隔」后切到下一个账号；
 * 3) 一轮结束时若配置了「最终保持账号」，切入保持账号执行一次并进入「切号轮次间隔」等待，
 *    等待期间保持账号按自身执行间隔继续运行但不切号，等待结束且当前轮次跑完后切入下一轮；
 *    未配置保持账号时，切回列表第一个账号并暂停等待轮次间隔；
 * 4) 支持「切换账号定时执行」时间点（HH/HHmm/HHmmss），到点等待 20 秒后切到保持账号重新执行；
 * 5) 到点延迟上限仅在切号间隔/轮次间隔不为0时生效，对应间隔为0时必须等任务执行完再切号/进入下一轮。
 *
 * <p>与支付宝的差异：钉钉切号会重启宿主进程，因此轮次等待、保持账号进入时间、
 * 当日已触发定时点等状态持久化到 {@code switch_state.json}，进程重启后自动衔接。</p>
 */
public final class DdAccountSwitchController {

    public interface Host {
        String currentUid();

        boolean isTaskRunning();

        void triggerRun();

        /** 定期比对宿主实际登录账号与共享账号文件，账号变化时刷新模块账号 */
        void syncAccountIfChanged();

        /** 进程存活期间按内存里的下次执行时间补偿触发定时任务，避免宿主闹钟延迟送达 */
        void checkScheduledRunDue();

        /** 切号失败或进程内已确认切换后恢复当前账号: 刷新账号并按当前账号配置继续执行 */
        void resume();
    }

    private static final String TAG = "自动切号";
    private static final String STATE_FILE_NAME = "switch_state.json";

    private static final long IDLE_GRACE_MILLIS = 5_000L;
    private static final long FAILED_RETRY_MILLIS = 60_000L;
    private static final long ROUND_WAIT_LOG_INTERVAL_MILLIS = 30 * 60_000L;
    /** 钉钉进程启动后的冷却时间（15 秒，给 10 秒自动启动任务留出缓冲）。 */
    private static final long STARTUP_SETTLE_MILLIS = 15_000L;
    /** 两次切号之间的最小间隔，防止异常循环切号。 */
    private static final long MIN_SWITCH_GAP_MILLIS = 60_000L;
    /** 定时切号等待间隔（20 秒）。 */
    private static final long SCHEDULE_SWITCH_DELAY_MILLIS = 20_000L;
    /** 定时切号失败后的最大重试次数。 */
    private static final int SCHEDULED_MAX_RETRY = 3;
    private static final long TASK_FINISH_WAIT_MILLIS = 60_000L;
    /** 账号巡检间隔：定期比对钉钉实际登录账号与共享账号文件，切号后无需重启手机即可跟随 */
    private static final long ACCOUNT_PATROL_INTERVAL_MILLIS = 10_000L;
    /** 切号后轮询确认实际登录账号的间隔与次数（约 20 秒，参照支付宝侧 waitForAccount） */
    private static final long ACCOUNT_WAIT_INTERVAL_MILLIS = 500L;
    private static final int ACCOUNT_WAIT_POLL_COUNT = 40;
    /** 切号调用超时或等待账号切换超时后的重试间隔（5 分钟），避免连续排队压住宿主登录接口 */
    private static final long SWITCH_TIMEOUT_RETRY_MILLIS = 5 * 60_000L;

    private static final Object LOCK = new Object();

    private static volatile Host host;
    private static volatile boolean paused;
    private static volatile boolean switching;
    private static volatile boolean awaitingResume;
    /** 本轮开始时间（本轮第一个账号开始运行的时刻）；轮次截止 = 它 + 当前配置的轮次间隔，改设置即时生效。 */
    private static volatile long roundStartedAt;
    /** 当前保持账号是否由“定时切号”进入：是则本轮执行完直接继续切后面的账号，不再叠加轮次等待。 */
    private static volatile boolean scheduledHoldRound;
    private static volatile String pendingSwitchUid = "";
    private static volatile long holdEnteredAt;
    private static volatile long lastSwitchEndAt;
    private static volatile long scheduledSwitchAt;
    private static volatile int scheduledRetryCount;
    private static volatile long lastScheduleCheckAt;
    private static volatile long scheduleDayStart;
    private static final Set<String> firedSchedulePoints = new HashSet<>();

    private static volatile long processStartAt;
    private static volatile long runStartTime;
    /** 运行时长计时对应的账号 uid。 */
    private static volatile String runStartUid = "";
    private static volatile boolean hasCompletedRun;
    private static volatile long idleSince;
    private static volatile long nextAttemptAt;
    private static volatile boolean intervalWaitLogged;
    private static volatile long roundWaitLastLogAt;
    private static volatile long lastAccountPatrolAt;

    private static ScheduledExecutorService scheduler;
    private static ExecutorService switchExecutor;

    private DdAccountSwitchController() {
    }

    public static void configure(Host newHost) {
        synchronized (LOCK) {
            host = newHost;
            if (processStartAt <= 0L) {
                processStartAt = System.currentTimeMillis();
            }
            loadState();
            // 若重启前进入的是“无保持账号的轮次等待”（pendingSwitchUid 为空），重启后保持暂停到本轮截止
            if (awaitingResume && StringUtil.isEmpty(pendingSwitchUid)
                    && roundWaitEndAt(DdAccountSwitchConfig.read()) > System.currentTimeMillis()) {
                paused = true;
            }
            if (scheduler == null) {
                scheduler = Executors.newSingleThreadScheduledExecutor(new DaemonThreadFactory("dd-switch-tick"));
                scheduler.scheduleWithFixedDelay(DdAccountSwitchController::tick, 2, 1, TimeUnit.SECONDS);
            }
            if (switchExecutor == null) {
                switchExecutor = Executors.newSingleThreadExecutor(new DaemonThreadFactory("dd-switch-exec"));
            }
        }
    }

    /** 主任务是否因切号或无保持账号轮次等待而暂停。 */
    public static boolean isPaused() {
        return paused;
    }

    /** 当前账号一轮贴贴/浇水任务开始。 */
    public static void onTaskRunStarted(String uid) {
        long now = System.currentTimeMillis();
        String uidStr = uid == null ? "" : uid;
        boolean uidChanged = !StringUtil.isEmpty(uidStr) && !StringUtil.isEmpty(runStartUid)
                && !runStartUid.equals(uidStr);
        if (runStartTime <= 0L || uidChanged) {
            runStartTime = now;
            runStartUid = uidStr;
            saveState();
        } else if (StringUtil.isEmpty(runStartUid) && !StringUtil.isEmpty(uidStr)) {
            runStartUid = uidStr;
            saveState();
        }
        if (roundStartedAt <= 0L) {
            roundStartedAt = runStartTime;
            saveState();
        }
        idleSince = 0L;
        intervalWaitLogged = false;
    }

    /** 当前账号一轮贴贴/浇水任务结束。 */
    public static void onTaskRunFinished(String uid) {
        hasCompletedRun = true;
        idleSince = System.currentTimeMillis();
        String uidStr = uid == null ? "" : uid;
        boolean uidChanged = !StringUtil.isEmpty(uidStr) && !StringUtil.isEmpty(runStartUid)
                && !runStartUid.equals(uidStr);
        if (runStartTime <= 0L || uidChanged) {
            runStartTime = idleSince;
            if (!StringUtil.isEmpty(uidStr)) {
                runStartUid = uidStr;
            }
            saveState();
        }
        DdRuntime.log(TAG, "账号 " + label(uid) + " 本轮任务已结束");
    }

    private static void tick() {
        try {
            Host currentHost = host;
            if (currentHost == null) {
                return;
            }
            DdAccountSwitchConfig.Snapshot config = DdAccountSwitchConfig.read();
            long now = System.currentTimeMillis();
            // 账号巡检独立于切号开关：无论是否开启自动切号，都要跟随钉钉实际登录账号
            if (now - lastAccountPatrolAt >= ACCOUNT_PATROL_INTERVAL_MILLIS) {
                lastAccountPatrolAt = now;
                currentHost.syncAccountIfChanged();
            }
            // 宿主闹钟可能延迟送达(甚至不送达), 进程存活时由 1 秒巡检兜底到点触发
            currentHost.checkScheduledRunDue();
            if (!config.isAccountSwitchEnabled()) {
                scheduledSwitchAt = 0L;
                lastScheduleCheckAt = 0L;
                if (paused || awaitingResume) {
                    paused = false;
                    awaitingResume = false;
                    pendingSwitchUid = "";
                    roundWaitLastLogAt = 0L;
                    holdEnteredAt = 0L;
                    saveState();
                }
                return;
            }
            // 定时切号优先
            if (checkScheduleTrigger(config, now)) {
                beginScheduledSwitch();
                return;
            }
            if (switching) {
                return;
            }
            if (scheduledSwitchAt > 0L) {
                if (now < scheduledSwitchAt) {
                    return;
                }
                scheduledSwitchAt = 0L;
                saveState();
                paused = true;
                switching = true;
                try {
                    switchExecutor.execute(DdAccountSwitchController::switchToHoldAndRun);
                } catch (Throwable t) {
                    Log.printStackTrace(t);
                    switching = false;
                    paused = false;
                }
                return;
            }
            if (awaitingResume) {
                long waitEndAt = roundWaitEndAt(config);
                if (now >= waitEndAt) {
                    boolean force = false;
                    if (currentHost.isTaskRunning()) {
                        // 到点但任务未完：轮次间隔为0时不套用到点延迟上限，必须等任务执行完；
                        // 轮次间隔不为0时最多再等到点延迟上限，超时后强制进入下一轮
                        if (config.getAccountSwitchRoundIntervalMinutes() <= 0
                                || now - waitEndAt < config.getAccountSwitchOvertimeLimitMinutes() * 60_000L) {
                            return;
                        }
                        force = true;
                        DdRecord.record("自动切号", "轮次已到点，任务超过延迟上限 "
                                + config.getAccountSwitchOvertimeLimitMinutes()
                                + " 分钟仍未结束，强制进入下一轮");
                    }
                    String targetUid = pendingSwitchUid;
                    pendingSwitchUid = "";
                    awaitingResume = false;
                    roundWaitLastLogAt = 0L;
                    saveState();
                    String currentUid = currentHost.currentUid();
                    if (!StringUtil.isEmpty(targetUid) && !targetUid.equals(currentUid)) {
                        paused = true;
                        switching = true;
                        final String finalTarget = targetUid;
                        final boolean finalForce = force;
                        try {
                            switchExecutor.execute(() -> resumeSwitch(finalTarget, finalForce));
                            return;
                        } catch (Throwable t) {
                            Log.printStackTrace(t);
                            switching = false;
                            paused = false;
                        }
                    }
                    paused = false;
                    runStartTime = now;
                    runStartUid = currentHost.currentUid();
                    hasCompletedRun = false;
                    // 新一轮从当前账号开始运行起计时
                    roundStartedAt = now;
                    saveState();
                    DdRecord.record("自动切号", "轮次等待结束，开始新一轮执行");
                    currentHost.triggerRun();
                } else if (now - roundWaitLastLogAt >= ROUND_WAIT_LOG_INTERVAL_MILLIS) {
                    roundWaitLastLogAt = now;
                    long remainMinutes = (waitEndAt - now + 59_999L) / 60_000L;
                    DdRecord.record("自动切号", "轮次等待中，当前账号: "
                            + label(currentHost.currentUid()) + "，预计还需 " + remainMinutes + " 分钟");
                }
                return;
            }
            if (config.getSwitchEnabledAccounts().size() < 2) {
                return;
            }
            if (processStartAt > 0L && now - processStartAt < STARTUP_SETTLE_MILLIS) {
                return;
            }
            if (runStartTime <= 0L) {
                runStartTime = now;
                runStartUid = currentHost.currentUid();
                saveState();
                return;
            }
            long intervalMillis = config.getAccountSwitchIntervalMinutes() * 60_000L;
            if (!hasCompletedRun || currentHost.isTaskRunning()) {
                idleSince = 0L;
                intervalWaitLogged = false;
                // 切号间隔为0时必须等任务执行完再切号，不套用到点延迟上限；
                // 切号间隔不为0时到点仍没结束，超过延迟上限就强制切号，避免被卡死的任务永久阻止
                long overtimeAt = runStartTime + intervalMillis
                        + config.getAccountSwitchOvertimeLimitMinutes() * 60_000L;
                if (intervalMillis > 0
                        && now >= overtimeAt && now >= nextAttemptAt
                        && (lastSwitchEndAt <= 0L || now - lastSwitchEndAt >= MIN_SWITCH_GAP_MILLIS)
                        && !DdAccountSwitchBridge.isSwitchCallInFlight()) {
                    DdRecord.record("自动切号", "已到切号时间，任务超过延迟上限 "
                            + config.getAccountSwitchOvertimeLimitMinutes() + " 分钟仍未结束，强制切号");
                    switching = true;
                    try {
                        switchExecutor.execute(() -> doSwitch(true));
                    } catch (Throwable t) {
                        Log.printStackTrace(t);
                        switching = false;
                        nextAttemptAt = now + FAILED_RETRY_MILLIS;
                    }
                }
                return;
            }
            if (idleSince <= 0L) {
                idleSince = now;
            }
            if (now - idleSince < IDLE_GRACE_MILLIS) {
                return;
            }
            if (nextAttemptAt > now) {
                return;
            }
            if (lastSwitchEndAt > 0L && now - lastSwitchEndAt < MIN_SWITCH_GAP_MILLIS) {
                return;
            }
            if (now - runStartTime < intervalMillis) {
                if (!intervalWaitLogged) {
                    intervalWaitLogged = true;
                    long remainMinutes = (intervalMillis - (now - runStartTime) + 59_999L) / 60_000L;
                    DdRecord.record("自动切号", "当前账号任务已完成，距离切号间隔还需 "
                            + remainMinutes + " 分钟，等待中");
                }
                return;
            }
            intervalWaitLogged = false;
            if (DdAccountSwitchBridge.isSwitchCallInFlight()) {
                // 上一次切号调用尚未结束，不再发起，避免重复触发宿主切换
                return;
            }
            switching = true;
            try {
                switchExecutor.execute(() -> doSwitch(false));
            } catch (Throwable t) {
                Log.printStackTrace(t);
                switching = false;
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
            }
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
    }

    private static void doSwitch(boolean force) {
        Host currentHost = host;
        boolean launched = false;
        try {
            if (currentHost == null) {
                return;
            }
            DdAccountSwitchConfig.Snapshot config = DdAccountSwitchConfig.readFresh();
            if (!config.isAccountSwitchEnabled()) {
                DdRuntime.log(TAG, "自动切号已关闭，取消本次切号");
                return;
            }
            if (scheduledSwitchAt > 0L) {
                return;
            }
            String currentUid = DdAccountSwitchBridge.currentUid();
            if (StringUtil.isEmpty(currentUid)) {
                DdRuntime.log(TAG, "读取当前钉钉 uid 失败，稍后重试");
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                return;
            }
            List<DdAccountSwitchConfig.Account> ordered = config.getSwitchEnabledAccounts();
            if (ordered.size() < 2) {
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                return;
            }

            int currentIndex = indexOf(ordered, currentUid);
            int holdIndex = indexOf(ordered, config.getAccountSwitchFinalAccountUid());
            DdAccountSwitchConfig.Account holdAccount = holdIndex >= 0 ? ordered.get(holdIndex) : null;
            boolean holdUsable = holdAccount != null;
            boolean currentIsHold = holdUsable && currentUid.equals(holdAccount.getUid());
            boolean boundaryHold = currentIsHold && holdEnteredAt > 0L;

            // 本轮切号中已失败的账号（无登录凭证/宿主未受理）：跳过并顺延到它后面的账号
            Set<String> failedUids = new HashSet<>();
            long savedHoldEnteredAt = holdEnteredAt;
            boolean savedAwaitingResume = awaitingResume;
            String savedPendingSwitchUid = pendingSwitchUid;
            while (true) {
            int start = boundaryHold ? 0 : (currentIndex >= 0 ? currentIndex + 1 : 0);
            DdAccountSwitchConfig.Account target = null;
            int targetIndex = -1;
            for (int step = 0; step < ordered.size(); step++) {
                int index = (start + step) % ordered.size();
                DdAccountSwitchConfig.Account candidate = ordered.get(index);
                if (candidate == null || !DdAccountSwitchConfig.isValidUid(candidate.getUid())) {
                    continue;
                }
                if (candidate.getUid().equals(currentUid) || failedUids.contains(candidate.getUid())) {
                    continue;
                }
                target = candidate;
                targetIndex = index;
                break;
            }
            if (target == null) {
                // 所有候选都失败：恢复进入本次切号前的轮次状态，下一周期再试
                holdEnteredAt = savedHoldEnteredAt;
                awaitingResume = savedAwaitingResume;
                pendingSwitchUid = savedPendingSwitchUid;
                saveState();
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                return;
            }

            boolean wrapped = !boundaryHold && (currentIndex < 0 || targetIndex <= currentIndex);
            boolean roundEnd = false;
            boolean arrivingHold = false;
            if (wrapped && holdUsable && !currentIsHold) {
                target = holdAccount;
                targetIndex = holdIndex;
                roundEnd = true;
                arrivingHold = true;
            } else if (wrapped && !holdUsable && currentIndex >= 0) {
                roundEnd = true;
            } else if (holdUsable && target.getUid().equals(holdAccount.getUid())
                    && isHoldLastAvailable(ordered, holdIndex, currentUid)) {
                roundEnd = true;
                arrivingHold = true;
            }

            long roundIntervalMinutes = config.getAccountSwitchRoundIntervalMinutes();
            if (currentIsHold && holdEnteredAt > 0L && roundIntervalMinutes > 0L && !scheduledHoldRound) {
                // 轮次间隔从本轮开始计时：本轮已跑满就不再等待
                long waitRemainMillis = roundStartedAt + roundIntervalMinutes * 60_000L
                        - System.currentTimeMillis();
                if (waitRemainMillis > 0L) {
                    awaitingResume = true;
                    pendingSwitchUid = target.getUid();
                    roundWaitLastLogAt = System.currentTimeMillis();
                    saveState();
                    DdRecord.record("自动切号", "保持账号 " + label(currentUid)
                            + " 进入轮次等待，约 " + ((waitRemainMillis + 59_999L) / 60_000L)
                            + " 分钟后切换到 " + label(target.getUid()));
                    return;
                }
                DdRuntime.log(TAG, "保持账号轮次等待时间已到，准备切换");
            }

            if (!waitForTaskIdle(currentHost) && !force) {
                DdRuntime.log(TAG, "当前任务仍在运行，取消本次切号");
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                return;
            }
            if (force && currentHost.isTaskRunning()) {
                DdRecord.record("自动切号", "任务仍在运行，按到点延迟上限继续强制切号");
            }

            long now = System.currentTimeMillis();
            if (arrivingHold) {
                holdEnteredAt = now;
                awaitingResume = false;
                pendingSwitchUid = "";
                scheduledHoldRound = false;
            } else if (roundEnd && roundIntervalMinutes > 0L
                    && roundStartedAt + roundIntervalMinutes * 60_000L > now) {
                holdEnteredAt = 0L;
                awaitingResume = true;
                pendingSwitchUid = "";
                roundWaitLastLogAt = now;
            } else {
                if (currentIsHold) {
                    holdEnteredAt = 0L;
                    scheduledHoldRound = false;
                }
                awaitingResume = false;
                pendingSwitchUid = "";
            }
            if (boundaryHold) {
                // 离开保持账号 = 新一轮开始，轮次间隔从这里重新计时
                roundStartedAt = now;
            }
            saveState();

            DdRecord.record("自动切号", "开始切换钉钉账号: " + label(currentUid) + " -> "
                    + label(target.getUid()) + (roundEnd ? "（本轮结束）" : ""));
            paused = true;
            launched = DdAccountSwitchBridge.switchTo(target.getUid());
            if (!launched && !timedOutButSwitched(target.getUid())) {
                if (DdAccountSwitchBridge.isSwitchTimedOut()) {
                    // 超时但实际账号不是目标账号: 宿主调用可能仍在执行, 拉长重试间隔, 恢复当前账号运行
                    holdEnteredAt = savedHoldEnteredAt;
                    awaitingResume = savedAwaitingResume;
                    pendingSwitchUid = savedPendingSwitchUid;
                    saveState();
                    paused = false;
                    nextAttemptAt = System.currentTimeMillis() + SWITCH_TIMEOUT_RETRY_MILLIS;
                    DdRecord.record("自动切号", "切号调用超时，当前账号未变成目标账号，稍后重试: "
                            + label(target.getUid()));
                    currentHost.resume();
                    return;
                }
                failedUids.add(target.getUid());
                paused = false;
                DdRecord.record("自动切号", "目标账号切换失败，尝试下一个账号: " + label(target.getUid()));
                continue;
            }
            if (!waitForAccount(target.getUid())) {
                // 等待账号切换超时: 恢复进入切号前的轮次状态, 当前账号继续运行, 稍后重试
                holdEnteredAt = savedHoldEnteredAt;
                awaitingResume = savedAwaitingResume;
                pendingSwitchUid = savedPendingSwitchUid;
                saveState();
                paused = false;
                nextAttemptAt = System.currentTimeMillis() + SWITCH_TIMEOUT_RETRY_MILLIS;
                DdRecord.record("自动切号", "等待账号切换超时，稍后重试: " + label(target.getUid()));
                currentHost.resume();
                return;
            }
            lastSwitchEndAt = System.currentTimeMillis();
            saveState();
            DdRecord.record("自动切号", "切号已确认生效: " + label(target.getUid()));
            currentHost.syncAccountIfChanged();
            // 宿主未重启进程时直接按新账号继续执行; 进程重启时本段不会执行, 由新进程按持久化状态衔接
            if (!awaitingResume) {
                paused = false;
                currentHost.resume();
            }
            return;
            }
        } catch (Throwable t) {
            Log.printStackTrace(t);
            if (!launched) {
                paused = false;
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
            }
        } finally {
            switching = false;
        }
    }

    /**
     * 切号后轮询确认实际登录账号已变成目标账号。
     * 宿主切号若重启进程，本方法所在线程随进程结束，由新进程按持久化状态衔接。
     */
    private static boolean waitForAccount(String targetUid) {
        if (StringUtil.isEmpty(targetUid)) {
            return false;
        }
        for (int i = 0; i < ACCOUNT_WAIT_POLL_COUNT; i++) {
            if (targetUid.equals(DdAccountSwitchBridge.currentUid())) {
                return true;
            }
            try {
                Thread.sleep(ACCOUNT_WAIT_INTERVAL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return targetUid.equals(DdAccountSwitchBridge.currentUid());
    }

    /** 切号调用超时后复核：宿主调用可能仍在执行，实际账号已变成目标账号则视为成功。 */
    private static boolean timedOutButSwitched(String targetUid) {
        return DdAccountSwitchBridge.isSwitchTimedOut()
                && targetUid != null
                && targetUid.equals(DdAccountSwitchBridge.currentUid());
    }

    /** 轮次截止时间：本轮起点 + 当前配置的轮次间隔；改设置后即时生效，重启后按起点继续计时。 */
    private static long roundWaitEndAt(DdAccountSwitchConfig.Snapshot config) {
        return roundStartedAt + config.getAccountSwitchRoundIntervalMinutes() * 60_000L;
    }

    private static void resumeSwitch(String targetUid, boolean force) {
        Host currentHost = host;
        boolean launched = false;
        try {
            if (currentHost == null) {
                return;
            }
            DdAccountSwitchConfig.Snapshot config = DdAccountSwitchConfig.readFresh();
            if (!config.isAccountSwitchEnabled() || scheduledSwitchAt > 0L) {
                return;
            }
            if (!waitForTaskIdle(currentHost) && !force) {
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                return;
            }
            if (force && currentHost.isTaskRunning()) {
                DdRecord.record("自动切号", "任务仍在运行，按到点延迟上限继续强制切号");
            }
            holdEnteredAt = 0L;
            awaitingResume = false;
            pendingSwitchUid = "";
            // 新一轮从即将切入的账号开始计时
            roundStartedAt = System.currentTimeMillis();
            lastSwitchEndAt = System.currentTimeMillis();
            saveState();
            DdRecord.record("自动切号", "轮次等待结束，切换到下一轮账号: " + label(targetUid));
            launched = DdAccountSwitchBridge.switchTo(targetUid);
            if (!launched && !timedOutButSwitched(targetUid)) {
                paused = false;
                nextAttemptAt = System.currentTimeMillis()
                        + (DdAccountSwitchBridge.isSwitchTimedOut()
                        ? SWITCH_TIMEOUT_RETRY_MILLIS : FAILED_RETRY_MILLIS);
                currentHost.resume();
                return;
            }
            if (!waitForAccount(targetUid)) {
                paused = false;
                nextAttemptAt = System.currentTimeMillis() + SWITCH_TIMEOUT_RETRY_MILLIS;
                DdRecord.record("自动切号", "等待账号切换超时，稍后重试: " + label(targetUid));
                currentHost.resume();
                return;
            }
            DdRecord.record("自动切号", "切号已确认生效: " + label(targetUid));
            // 宿主未重启进程时直接按新账号继续执行; 进程重启时本段不会执行, 由新进程按持久化状态衔接
            paused = false;
            currentHost.resume();
        } catch (Throwable t) {
            Log.printStackTrace(t);
            if (!launched) {
                paused = false;
            }
        } finally {
            switching = false;
        }
    }

    private static void beginScheduledSwitch() {
        Host currentHost = host;
        if (awaitingResume && currentHost != null) {
            // 定时点优先：轮次等待中直接结束等待，立即开始下一轮，不再继续等剩余时间
            DdAccountSwitchConfig.Snapshot config = DdAccountSwitchConfig.read();
            String targetUid = pendingSwitchUid;
            if (StringUtil.isEmpty(targetUid)) {
                List<DdAccountSwitchConfig.Account> enabled = config.getSwitchEnabledAccounts();
                targetUid = enabled.isEmpty() ? null : enabled.get(0).getUid();
            }
            if (!StringUtil.isEmpty(targetUid)) {
                String currentUid = DdAccountSwitchBridge.currentUid();
                awaitingResume = false;
                pendingSwitchUid = "";
                roundWaitLastLogAt = 0L;
                scheduledHoldRound = false;
                scheduledRetryCount = 0;
                scheduledSwitchAt = 0L;
                long now = System.currentTimeMillis();
                if (targetUid.equals(currentUid)) {
                    paused = false;
                    runStartTime = now;
                    runStartUid = currentUid;
                    hasCompletedRun = false;
                    roundStartedAt = now;
                    saveState();
                    DdRecord.record("自动切号", "定时切号：轮次等待提前结束，直接开始新一轮");
                    currentHost.triggerRun();
                } else {
                    paused = true;
                    switching = true;
                    saveState();
                    final String target = targetUid;
                    try {
                        switchExecutor.execute(() -> resumeSwitch(target, true));
                        DdRecord.record("自动切号", "定时切号：轮次等待提前结束，立即开始下一轮 -> "
                                + label(targetUid));
                    } catch (Throwable t) {
                        Log.printStackTrace(t);
                        switching = false;
                        paused = false;
                    }
                }
                return;
            }
        }
        paused = true;
        awaitingResume = false;
        pendingSwitchUid = "";
        roundWaitLastLogAt = 0L;
        scheduledRetryCount = 0;
        scheduledSwitchAt = System.currentTimeMillis() + SCHEDULE_SWITCH_DELAY_MILLIS;
        saveState();
        DdRecord.record("自动切号", "定时切号时间到，20 秒后切换到最终保持账号");
    }

    private static void switchToHoldAndRun() {
        Host currentHost = host;
        boolean completed = false;
        boolean retryable = false;
        try {
            if (currentHost == null) {
                return;
            }
            DdAccountSwitchConfig.Snapshot config = DdAccountSwitchConfig.readFresh();
            if (!config.isAccountSwitchEnabled()) {
                DdRuntime.log(TAG, "自动切号已关闭，取消定时切号");
                return;
            }
            String currentUid = DdAccountSwitchBridge.currentUid();
            if (StringUtil.isEmpty(currentUid)) {
                DdRuntime.log(TAG, "读取当前钉钉 uid 失败，取消定时切号");
                return;
            }
            List<DdAccountSwitchConfig.Account> ordered = config.getSwitchEnabledAccounts();
            if (ordered.isEmpty()) {
                DdRuntime.log(TAG, "定时切号未找到可切换的账号");
                return;
            }
            int holdIndex = indexOf(ordered, config.getAccountSwitchFinalAccountUid());
            DdAccountSwitchConfig.Account target = null;
            if (holdIndex >= 0 && ordered.get(holdIndex) != null
                    && DdAccountSwitchConfig.isValidUid(ordered.get(holdIndex).getUid())) {
                target = ordered.get(holdIndex);
            } else {
                for (DdAccountSwitchConfig.Account account : ordered) {
                    if (account != null && DdAccountSwitchConfig.isValidUid(account.getUid())) {
                        target = account;
                        break;
                    }
                }
            }
            if (target == null) {
                DdRuntime.log(TAG, "定时切号未找到可切换的账号");
                return;
            }
            final String targetUid = target.getUid();
            boolean sameAccount = targetUid.equals(currentUid);
            retryable = true;
            DdRecord.record("自动切号", "定时切号开始: " + label(currentUid) + " -> " + label(targetUid));
            if (!sameAccount) {
                paused = true;
                if (!waitForTaskIdle(currentHost)) {
                    DdRuntime.log(TAG, "当前任务尚未全部结束，取消本次定时切号，稍后重试");
                    return;
                }
            }
            if (scheduledSwitchAt > 0L) {
                // 执行期间又有新的定时点到达，放弃本次，等新的定时流程接管
                DdRuntime.log(TAG, "新的定时切号已接管，取消本次切换");
                return;
            }
            // 到达保持账号: 轮次等待从进入该账号时开始计时
            holdEnteredAt = System.currentTimeMillis();
            awaitingResume = false;
            pendingSwitchUid = "";
            // 定时切号回到保持账号：本轮执行完直接继续切后面的账号，轮次间隔只在正常轮完一圈时生效
            scheduledHoldRound = true;
            lastSwitchEndAt = holdEnteredAt;
            saveState();
            if (sameAccount) {
                paused = false;
                runStartTime = System.currentTimeMillis();
                runStartUid = currentUid;
                hasCompletedRun = false;
                saveState();
                DdRecord.record("自动切号", "定时切号：当前已是保持账号 " + label(currentUid) + "，立即重新执行");
                currentHost.triggerRun();
            } else {
                paused = true;
                boolean switched = DdAccountSwitchBridge.switchTo(targetUid);
                if (!switched && !timedOutButSwitched(targetUid)) {
                    paused = false;
                    if (DdAccountSwitchBridge.isSwitchTimedOut()) {
                        nextAttemptAt = System.currentTimeMillis() + SWITCH_TIMEOUT_RETRY_MILLIS;
                    }
                    return;
                }
                if (!waitForAccount(targetUid)) {
                    paused = false;
                    nextAttemptAt = System.currentTimeMillis() + SWITCH_TIMEOUT_RETRY_MILLIS;
                    DdRecord.record("自动切号", "定时切号等待账号切换超时，稍后重试");
                    return;
                }
                DdRecord.record("自动切号", "定时切号：已切换 -> " + label(targetUid));
                paused = false;
                currentHost.resume();
            }
            completed = true;
            scheduledRetryCount = 0;
            DdRecord.record("自动切号", "定时切号完成，当前账号 " + label(targetUid) + " 开始执行");
        } catch (Throwable t) {
            Log.printStackTrace(t);
        } finally {
            if (!completed) {
                if (scheduledSwitchAt > 0L) {
                    // 新的定时切号已接管，保持任务停止
                    paused = true;
                } else {
                    // 取消/失败: 先恢复当前账号运行，避免任务一直停着
                    paused = false;
                    nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                    if (retryable && scheduledRetryCount < SCHEDULED_MAX_RETRY) {
                        scheduledRetryCount++;
                        scheduledSwitchAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                        paused = true;
                        saveState();
                        DdRecord.record("自动切号", "定时切号失败，60 秒后重试（第 "
                                + scheduledRetryCount + " 次）");
                    } else if (retryable) {
                        scheduledRetryCount = 0;
                        DdRecord.record("自动切号", "定时切号重试次数已达上限，放弃本次");
                    }
                }
            }
            switching = false;
        }
    }

    private static boolean checkScheduleTrigger(DdAccountSwitchConfig.Snapshot config, long now) {
        long previous = lastScheduleCheckAt;
        lastScheduleCheckAt = now;
        List<String> times = config.getAccountSwitchScheduleTimes();
        if (times.isEmpty() || previous <= 0L || now <= previous) {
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
                saveState();
                return true;
            }
        }
        return false;
    }

    private static boolean waitForTaskIdle(Host currentHost) {
        long deadline = System.currentTimeMillis() + TASK_FINISH_WAIT_MILLIS;
        while (currentHost.isTaskRunning()) {
            if (System.currentTimeMillis() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(500L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    private static int indexOf(List<DdAccountSwitchConfig.Account> list, String uid) {
        if (list == null || StringUtil.isEmpty(uid)) {
            return -1;
        }
        for (int i = 0; i < list.size(); i++) {
            DdAccountSwitchConfig.Account a = list.get(i);
            if (a != null && uid.equals(a.getUid())) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isHoldLastAvailable(List<DdAccountSwitchConfig.Account> ordered,
                                               int holdIndex, String currentUid) {
        for (int i = holdIndex + 1; i < ordered.size(); i++) {
            DdAccountSwitchConfig.Account candidate = ordered.get(i);
            if (candidate != null && DdAccountSwitchConfig.isValidUid(candidate.getUid())
                    && !candidate.getUid().equals(currentUid)) {
                return false;
            }
        }
        return true;
    }

    private static String label(String uid) {
        if (StringUtil.isEmpty(uid)) {
            return "未知账号";
        }
        for (DdAccountSwitchConfig.Account a : DdAccountSwitchConfig.getAccountSwitchAccounts()) {
            if (a != null && uid.equals(a.getUid())) {
                return StringUtil.isEmpty(a.getName()) ? uid : a.getName() + "(" + uid + ")";
            }
        }
        return uid;
    }

    private static File stateFile() {
        return new File(DdConfig.getConfigDirectory(), STATE_FILE_NAME);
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
            if (roundStartedAt <= 0 || roundStartedAt > System.currentTimeMillis()) {
                roundStartedAt = 0;
            }
            pendingSwitchUid = json.optString("pendingSwitchUid", "");
            runStartTime = json.optLong("runStartTime", 0L);
            runStartUid = json.optString("runStartUid", "");
            long now = System.currentTimeMillis();
            if (runStartTime <= 0L || runStartTime > now) {
                runStartTime = 0L;
            }
            lastSwitchEndAt = json.optLong("lastSwitchEndAt", 0L);
            scheduledSwitchAt = json.optLong("scheduledSwitchAt", 0L);
            scheduleDayStart = json.optLong("scheduleDayStart", 0L);
            firedSchedulePoints.clear();
            JSONArray fired = json.optJSONArray("firedSchedulePoints");
            if (fired != null) {
                for (int i = 0; i < fired.length(); i++) {
                    String item = fired.optString(i, "");
                    if (!item.isEmpty()) {
                        firedSchedulePoints.add(item);
                    }
                }
            }
        } catch (Throwable t) {
            DdRuntime.log(TAG, "读取切号状态失败: " + t);
        }
    }

    private static synchronized void saveState() {
        try {
            JSONObject json = new JSONObject();
            json.put("holdEnteredAt", holdEnteredAt);
            json.put("scheduledHoldRound", scheduledHoldRound);
            json.put("awaitingResume", awaitingResume);
            json.put("roundStartedAt", roundStartedAt);
            json.put("pendingSwitchUid", pendingSwitchUid == null ? "" : pendingSwitchUid);
            json.put("runStartTime", runStartTime);
            json.put("runStartUid", runStartUid == null ? "" : runStartUid);
            json.put("lastSwitchEndAt", lastSwitchEndAt);
            json.put("scheduledSwitchAt", scheduledSwitchAt);
            json.put("scheduleDayStart", scheduleDayStart);
            JSONArray fired = new JSONArray();
            for (String item : firedSchedulePoints) {
                fired.put(item);
            }
            json.put("firedSchedulePoints", fired);
            File file = stateFile();
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            FileUtil.write2File(json.toString(2), file);
        } catch (Throwable t) {
            DdRuntime.log(TAG, "保存切号状态失败: " + t);
        }
    }

    private static final class DaemonThreadFactory implements ThreadFactory {
        private final String name;

        DaemonThreadFactory(String name) {
            this.name = name;
        }

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        }
    }
}
