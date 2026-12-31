package io.github.Dragon813.sesame.dingtalk.log;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;

/**
 * 钉钉运行日志。
 *
 * <p>格式对齐支付宝侧运行日志: {@code HH:mm:ss.SSS RUNTIME: 模块 emoji + 内容},
 * 明细统一用 {@code [...]} 包裹。记录 hook 读取的账号、配置内容、群号与群成员、
 * 消息拉取、贴贴/浇水每一步以及 LWP 请求与返回, 与“贴浇记录”分开存放。</p>
 */
public class DdRuntime {

    private static final String PREFIX = "runtime";

    /** 与支付宝侧一致: 行首时间 + RUNTIME 标记, 便于直接对照两份日志 */
    private static final String TIME_PATTERN = "HH:mm:ss.SSS";

    private static final Map<String, String> TAG_EMOJI = new HashMap<>();

    /** 日志落盘队列, 避免在钉钉主线程/高频回调里做文件 IO 造成卡顿 */
    private static final java.util.concurrent.BlockingQueue<String> WRITE_QUEUE =
            new java.util.concurrent.LinkedBlockingQueue<>(4096);

    private static boolean writerStarted;

    /** 运行日志开关, 由设置页保存后通过 ACTION_RELOAD 同步到钉钉进程。 */
    private static volatile boolean enabled = true;

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    static {
        TAG_EMOJI.put("启动", "🚀");
        TAG_EMOJI.put("运行", "🚀");
        TAG_EMOJI.put("账号", "👤");
        TAG_EMOJI.put("配置", "⚙️");
        TAG_EMOJI.put("指令", "📩");
        TAG_EMOJI.put("定时", "⏰");
        TAG_EMOJI.put("群列表", "👥");
        TAG_EMOJI.put("群成员", "🧑‍🤝‍🧑");
        TAG_EMOJI.put("执行前检查", "🔍");
        TAG_EMOJI.put("消息", "📨");
        TAG_EMOJI.put("目标", "🎯");
        TAG_EMOJI.put("选消息", "📌");
        TAG_EMOJI.put("贴贴", "👍");
        TAG_EMOJI.put("贴贴限流", "⏳");
        TAG_EMOJI.put("浇水", "💧");
        TAG_EMOJI.put("等待", "⏱️");
        TAG_EMOJI.put("LWP", "🌐");
        TAG_EMOJI.put("授权续绑", "🔑");
        TAG_EMOJI.put("提醒", "📣");
        TAG_EMOJI.put("记录", "📝");
        TAG_EMOJI.put("校验", "✅");
        TAG_EMOJI.put("跳过", "⏭️");
        TAG_EMOJI.put("异常", "❌");
        TAG_EMOJI.put("群异常", "❌");
        TAG_EMOJI.put("查询异常", "❌");
        TAG_EMOJI.put("结束", "🏁");
    }

    public static File getLogFile() {
        File selected = null;
        for (File dir : getLogDirs()) {
            File file = new File(dir, logFileName());
            if (file.exists() && file.length() > 0
                    && (selected == null || file.lastModified() > selected.lastModified())) {
                selected = file;
            }
        }
        if (selected != null) {
            return selected;
        }
        File preferred = new File(getLogDirs().get(0), logFileName());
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

    private static String logFileName() {
        return Log.getLogFileName(PREFIX);
    }

    private static List<File> getLogDirs() {
        List<File> dirs = new ArrayList<>();
        dirs.add(DdConfig.getLogDirectory());
        return dirs;
    }

    /**
     * 写入一条运行日志。运行日志保留完整内容, 不做截断。
     */
    public static void log(String tag, String detail) {
        if (!enabled) {
            return;
        }
        String text = detail == null ? "" : detail;
        String time = new SimpleDateFormat(TIME_PATTERN, Locale.getDefault()).format(new Date());
        String line = time + " RUNTIME: " + decorate(tag) + " " + text + "\n";
        enqueue(line);
    }

    private static void enqueue(String line) {
        startWriter();
        if (!WRITE_QUEUE.offer(line)) {
            // 队列满时丢弃最旧的一条, 防止日志反压影响宿主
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
        }, "dd-runtime-log");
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
                if (FileUtil.append2File(line, new File(dir, logFileName()))) {
                    break;
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 把异常堆栈也写入运行日志, 与支付宝侧 printStackTrace 行为一致。
     */
    public static void logThrowable(String tag, Throwable throwable) {
        if (throwable == null) {
            return;
        }
        log(tag, android.util.Log.getStackTraceString(throwable));
    }

    /**
     * 模块名 + emoji, 未登记的标签原样输出。
     */
    private static String decorate(String tag) {
        String name = tag == null ? "" : tag;
        String emoji = TAG_EMOJI.get(name);
        return emoji == null ? name : emoji + name;
    }
}
