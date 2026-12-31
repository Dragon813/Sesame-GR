package io.github.Dragon813.sesame.dingtalk.water;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.dingtalk.log.DdRecord;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;

/**
 * 贴浇 water 日志。
 *
 * <p>记录自己浇水成功、自己给别人贴贴、检测到别人给我贴、发送提醒以及收到别人提醒。
 * 每条 water 日志同时镜像到 record 和 runtime, 供主界面“贴浇记录”直接查看。</p>
 */
public class DdWater {

    private static final String PREFIX = "water";

    private static final String TIME_PATTERN = "HH:mm:ss.SSS";

    private static final BlockingQueue<String> WRITE_QUEUE = new LinkedBlockingQueue<>(4096);

    private static boolean writerStarted;

    private DdWater() {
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
     * 写入一条 water 日志, 并同步镜像到 runtime。
     */
    public static void log(String action, String detail) {
        log(action, detail, detail);
    }

    /**
     * 写 water 日志: detail 不带 ID, runtimeDetail 带群/用户/消息 ID, 只用于 runtime。
     */
    public static void log(String action, String detail, String runtimeDetail) {
        // 顺序: 先写 water 自己, 再写 record, 最后由 record 写 runtime
        String text = detail == null ? "" : detail;
        String actionText = action == null ? "" : action;
        String time = new SimpleDateFormat(TIME_PATTERN, Locale.getDefault()).format(new Date());
        String line = time + " " + actionText + DdRecord.actionIcon(actionText) + text + "\n";
        enqueue(line);
        DdRecord.record(action, detail, runtimeDetail);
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
        }, "dd-water-log");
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
}
