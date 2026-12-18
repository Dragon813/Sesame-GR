package io.github.Dragon813.sesame.util;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Environment;

import java.io.File;
import java.util.List;

/**
 * 钉钉 / 支付宝 互相保活。
 *
 * <p>运行在宿主进程内的后台线程：按设置间隔检查对方是否还活着，不在则尝试拉起。
 * 两个时间相互独立：</p>
 * <ul>
 *     <li><b>检测间隔</b>（设置项，默认 15 分钟）：多久检查一次对方；</li>
 *     <li><b>心跳写入</b>（固定 5 分钟）：对方定时写时间戳证明自己活着，不受设置影响；</li>
 *     <li><b>存活判定</b>（固定 12 分钟）：心跳超过 12 分钟未更新即认为掉线。</li>
 * </ul>
 *
 * <p>判断顺序：</p>
 * <ol>
 *     <li>读取对方写在共享目录里的心跳文件，仍在有效期内视为存活；</li>
 *     <li>向对方主进程里已导出的静态广播接收器发送显式广播，静默启动对方进程；</li>
 *     <li>广播全部不可用时再启动对方主界面（可能被系统的后台启动限制拦截）。</li>
 * </ol>
 *
 * <p>可选接收器来自对已安装 APK 清单的核对：必须是 exported 且无权限限制，
 * 并且运行在主进程，否则拉起的不是承载模块逻辑的进程。</p>
 */
public final class KeepAliveHelper {

    /** 读取开关和检测间隔。 */
    public interface Source {
        boolean enabled();

        int intervalMinutes();
    }

    /** 日志输出，由各侧决定写入自己的运行日志。 */
    public interface Sink {
        void log(String message);
    }

    /** 一个可用于静默拉起的显式广播目标。 */
    public static final class WakeTarget {
        private final ComponentName component;
        private final String action;

        public WakeTarget(String packageName, String className, String action) {
            this.component = new ComponentName(packageName, className);
            this.action = action;
        }
    }

    private static final long TICK_MILLIS = 60_000L;
    /** 心跳写入频率：固定 5 分钟，与检测间隔无关。 */
    private static final long HEARTBEAT_WRITE_MILLIS = 5 * 60_000L;
    /**
     * 判定掉线的阈值：固定 12 分钟。
     * 5 分钟写一次，容忍一次丢写加调度延迟后仍不算死亡。
     */
    private static final long HEARTBEAT_MIN_ALIVE_MILLIS = 12 * 60_000L;
    /** 线程被休眠挂起的判定阈值，超过即视为设备刚从睡眠恢复。 */
    private static final long SLEEP_GAP_MILLIS = TICK_MILLIS * 3;
    /** 唤醒后多久复查一次心跳：2 分钟足够对方进程起来并写入首条心跳。 */
    private static final long VERIFY_AFTER_WAKE_MILLIS = 2 * 60_000L;

    private static volatile boolean started;

    private KeepAliveHelper() {
    }

    public static void start(Context context, String otherPackage, File ownHeartbeat,
                             File otherHeartbeat, List<WakeTarget> wakeTargets,
                             Source source, Sink sink) {
        if (started || context == null) {
            return;
        }
        Context appContext = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        // 只安装了一个应用时无需互相保活，直接跳过检测
        if (!isPackageInstalled(appContext, otherPackage)) {
            sink.log("对方应用未安装，跳过保活检测");
            return;
        }
        started = true;
        Thread thread = new Thread(
                () -> loop(appContext, otherPackage, ownHeartbeat, otherHeartbeat, wakeTargets, source, sink),
                "Sesame-KeepAlive");
        thread.setDaemon(true);
        thread.start();
    }

    /** 对方应用是否已安装（应用可见性受限时回退到启动入口判断）。 */
    private static boolean isPackageInstalled(Context context, String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return false;
        }
        try {
            context.getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (Throwable ignored) {
            // 继续用启动入口判断
        }
        try {
            return context.getPackageManager().getLaunchIntentForPackage(packageName) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 支付宝共享目录中的心跳文件路径，供钉钉侧读取。 */
    public static File getAlipayHeartbeatFile() {
        return new File(Environment.getExternalStorageDirectory(),
                "Android/media/com.eg.android.AlipayGphone/sesame/keepalive_heartbeat");
    }

    /** 钉钉共享目录中的心跳文件路径，供支付宝侧读取。 */
    public static File getDingTalkHeartbeatFile() {
        return new File(Environment.getExternalStorageDirectory(),
                "Android/media/com.alibaba.android.rimet/sesame/keepalive_heartbeat");
    }

    private static void loop(Context context, String otherPackage, File ownHeartbeat,
                             File otherHeartbeat, List<WakeTarget> wakeTargets,
                             Source source, Sink sink) {
        long lastWrite = 0L;
        long lastCheck = 0L;
        long lastTick = System.currentTimeMillis();
        // 最近一次因心跳过期而发起唤醒的时间, 0 表示没有待复查的唤醒
        long wakeAt = 0L;
        // 唤醒后是否已复查过心跳
        boolean wakeVerified = true;
        while (!Thread.currentThread().isInterrupted()) {
            try {
                long now = System.currentTimeMillis();
                // 设备休眠 / 深度 Doze 时整个线程被挂起，恢复时双方心跳都会过期。
                // 这时先等 90 秒让对方补写心跳，避免把睡眠误判成进程死亡。
                boolean resumedFromSleep = now - lastTick > SLEEP_GAP_MILLIS;
                lastTick = now;
                if (now - lastWrite >= HEARTBEAT_WRITE_MILLIS) {
                    lastWrite = now;
                    writeHeartbeat(ownHeartbeat);
                }
                int interval = Math.max(1, source.intervalMinutes());
                if (resumedFromSleep) {
                    lastCheck = now - interval * 60_000L + 90_000L;
                } else if (source.enabled() && now - lastCheck >= interval * 60_000L) {
                    lastCheck = now;
                    boolean woke = check(context, otherPackage, otherHeartbeat, wakeTargets, sink);
                    wakeAt = woke ? now : 0L;
                    wakeVerified = !woke;
                }
                // 唤醒后 2 分钟复查一次: 心跳恢复说明拉起成功, 仍未恢复说明被系统拦截或对方不写心跳
                if (!wakeVerified && wakeAt > 0L && now - wakeAt >= VERIFY_AFTER_WAKE_MILLIS) {
                    wakeVerified = true;
                    boolean alive = isHeartbeatFresh(otherHeartbeat);
                    sink.log(alive ? "唤醒后心跳已更新, 保活生效"
                            : "唤醒后心跳仍无更新: " + describeHeartbeat(otherHeartbeat));
                }
            } catch (Throwable ignored) {
                // 单次异常不影响后续轮询
            }
            try {
                Thread.sleep(TICK_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * 心跳判定 + 按需唤醒。
     *
     * @return 是否发起了唤醒
     */
    private static boolean check(Context context, String otherPackage, File otherHeartbeat,
                                 List<WakeTarget> wakeTargets, Sink sink) {
        if (isHeartbeatFresh(otherHeartbeat)) {
            return false;
        }
        // 判定失败时先输出心跳文件状态, 便于区分“对方真的没运行”和“跨应用读不到心跳文件”
        sink.log("心跳判定对方未运行: " + describeHeartbeat(otherHeartbeat));
        wake(context, otherPackage, wakeTargets, sink);
        return true;
    }

    /** 心跳文件状态: 存在性/大小/修改时间/可读性, 用于跨应用读取失败时定位。 */
    private static String describeHeartbeat(File file) {
        if (file == null) {
            return "路径为空";
        }
        try {
            String path = file.getAbsolutePath();
            if (!file.exists()) {
                return path + " 不存在";
            }
            long last = file.lastModified();
            long age = last > 0 ? (System.currentTimeMillis() - last) / 1000L : -1L;
            return path + " 存在 大小=" + file.length() + " 距今=" + age + "s"
                    + " 可读=" + file.canRead();
        } catch (Throwable t) {
            return file.getAbsolutePath() + " 读取失败: " + t;
        }
    }

    /** 不检查心跳，直接尝试拉起对端；供开机和静态闹钟恢复入口复用。 */
    public static void wake(Context context, String otherPackage,
                            List<WakeTarget> wakeTargets, Sink sink) {
        String lastError = null;
        boolean sent = false;
        if (wakeTargets != null) {
            // 逐个发送而不是命中即停：不同版本里可用的接收器不同，
            // 不存在的组件不会抛异常，只有全部发送才能覆盖各版本。
            for (WakeTarget target : wakeTargets) {
                try {
                    sendWakeBroadcast(context, target);
                    sent = true;
                } catch (Throwable t) {
                    lastError = t.getClass().getSimpleName() + " " + t.getMessage();
                }
            }
        }
        if (sent) {
            sink.log("检测到对方未运行，已发送静默唤醒广播");
            return;
        }
        if (lastError != null) {
            sink.log("静默唤醒广播被拒绝: " + lastError);
        }
        // 静默方式都不可用时，最后尝试启动对端界面
        Intent launch;
        try {
            launch = context.getPackageManager().getLaunchIntentForPackage(otherPackage);
        } catch (Throwable t) {
            launch = null;
        }
        if (launch == null) {
            sink.log("无法获取对方启动入口，可能受应用可见性限制");
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            context.startActivity(launch);
            sink.log("静默唤醒失败，已尝试启动对方界面");
        } catch (Throwable t) {
            sink.log("启动失败: " + t.getClass().getSimpleName() + " " + t.getMessage());
        }
    }

    /**
     * 显式广播到对方已导出的接收器。
     * FLAG_INCLUDE_STOPPED_PACKAGES 允许投递给被停止的应用，这是能拉起被杀进程的关键。
     */
    private static void sendWakeBroadcast(Context context, WakeTarget target) {
        Intent intent = new Intent();
        intent.setComponent(target.component);
        if (target.action != null && !target.action.isEmpty()) {
            intent.setAction(target.action);
        }
        intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
        context.sendBroadcast(intent);
    }

    /** 心跳超过固定阈值未更新，说明对端进程已不在运行。 */
    private static boolean isHeartbeatFresh(File file) {
        try {
            if (file == null || !file.exists()) {
                return false;
            }
            // 原子替换心跳文件会同步刷新修改时间，优先使用它，避免跨应用读取内容时触发权限弹窗
            long last = file.lastModified();
            if (last <= 0 && file.canRead()) {
                String text = FileUtil.readFromFile(file);
                if (text == null || text.trim().isEmpty()) {
                    return false;
                }
                last = Long.parseLong(text.trim());
            }
            return last > 0 && System.currentTimeMillis() - last <= HEARTBEAT_MIN_ALIVE_MILLIS;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void writeHeartbeat(File file) {
        try {
            if (file == null) {
                return;
            }
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            FileUtil.write2File(String.valueOf(System.currentTimeMillis()), file);
        } catch (Throwable ignored) {
        }
    }
}
