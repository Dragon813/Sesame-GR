package io.github.Dragon813.sesame.dingtalk.emotion;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.text.SimpleDateFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.util.FileUtil;

/**
 * 把支付宝侧 energy.yyyy-MM-dd.log 中与钉钉相关的能量记录同步到钉钉日志目录。
 * 只筛选 REWARDED_BY_DING_EMOJI(收到贴贴能量)、DING_EMOJI_REWARD(贴出能量)
 * 和 DING_TALK_WATER(钉钉合种浇水)。
 */
public final class DdEnergyLogSync {

    private static final String[] DING_BIZ_TYPES = {
            "REWARDED_BY_DING_EMOJI", "DING_EMOJI_REWARD", "DING_TALK_WATER"
    };

    private static final Pattern DATE_PATTERN = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})");

    private DdEnergyLogSync() {
    }

    /**
     * 扫描支付宝侧 energy 日志, 按日期筛选钉钉相关记录并追加到钉钉侧 energy.yyyy-MM-dd.log。
     *
     * @param keepDays 日志保留的“今天之前”天数, 与钉钉日志清理规则一致
     * @return 本次新增的行数
     */
    public static synchronized int sync(int keepDays) {
        File sourceDir = FileUtil.getAlipayLogDirectory();
        File targetDir = DdConfig.getLogDirectory();
        File[] files = sourceDir.listFiles();
        if (files == null) {
            return 0;
        }
        int keep = Math.max(0, keepDays);
        long todayStart = todayStartMillis();
        Map<String, Set<String>> linesByDate = new TreeMap<>();
        for (File file : files) {
            if (file == null || !file.isFile()) {
                continue;
            }
            String date = parseEnergyDate(file.getName());
            if (date == null || !inKeepWindow(date, todayStart, keep)) {
                continue;
            }
            Set<String> lines = linesByDate.get(date);
            if (lines == null) {
                lines = new LinkedHashSet<>();
                linesByDate.put(date, lines);
            }
            readDingTalkLines(file, lines);
        }
        int appended = 0;
        for (Map.Entry<String, Set<String>> entry : linesByDate.entrySet()) {
            String date = entry.getKey();
            List<String> sourceLines = new ArrayList<>(entry.getValue());
            if (sourceLines.isEmpty()) {
                continue;
            }
            Collections.sort(sourceLines);
            File target = new File(targetDir, "energy." + date + ".log");
            Set<String> existing = readLines(target);
            List<String> newLines = new ArrayList<>();
            for (String line : sourceLines) {
                if (existing.add(line)) {
                    newLines.add(line);
                }
            }
            if (!newLines.isEmpty() && appendLines(target, newLines)) {
                appended += newLines.size();
            }
        }
        return appended;
    }

    /** 只处理 energy.yyyy-MM-dd.log。 */
    private static String parseEnergyDate(String name) {
        if (name == null || !name.endsWith(".log") || !name.startsWith("energy.")) {
            return null;
        }
        Matcher matcher = DATE_PATTERN.matcher(name);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static void readDingTalkLines(File file, Set<String> lines) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    continue;
                }
                for (String bizType : DING_BIZ_TYPES) {
                    if (line.contains(bizType)) {
                        lines.add(line);
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static Set<String> readLines(File file) {
        Set<String> lines = new HashSet<>();
        if (!file.exists()) {
            return lines;
        }
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isEmpty()) {
                    lines.add(line);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return lines;
    }

    private static boolean appendLines(File file, List<String> lines) {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        BufferedWriter writer = null;
        try {
            writer = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(file, true), "UTF-8"));
            for (String line : lines) {
                writer.write(line);
                writer.newLine();
            }
            writer.flush();
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (writer != null) {
                try {
                    writer.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static long todayStartMillis() {
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            format.setLenient(false);
            return format.parse(format.format(new Date())).getTime();
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static boolean inKeepWindow(String date, long todayStart, int keepDays) {
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            format.setLenient(false);
            long fileTime = format.parse(date).getTime();
            long diffDays = Math.round((todayStart - fileTime) / 86_400_000.0);
            return diffDays >= 0 && diffDays <= keepDays;
        } catch (Throwable t) {
            return false;
        }
    }
}
