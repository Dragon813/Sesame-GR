package io.github.Dragon813.sesame.dingtalk.water;

import com.fasterxml.jackson.databind.JsonMappingException;

import java.io.File;
import java.util.Calendar;

import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.JsonUtil;
import io.github.Dragon813.sesame.util.Log;
import lombok.Data;

/**
 * 钉钉侧全局统计: 贴送、贴收、公益林浇水能量, 按年/月/日累计。
 * 结构与支付宝侧 statistics.json 保持一致, 文件位于钉钉媒体目录 sesame/statistics.json。
 */
@Data
public class DdStatistics {

    private static final String TAG = DdStatistics.class.getSimpleName();

    public static final DdStatistics INSTANCE = new DdStatistics();

    private static volatile boolean loaded;

    private TimeStatistics year = new TimeStatistics();
    private TimeStatistics month = new TimeStatistics();
    private TimeStatistics day = new TimeStatistics();

    /** 钉钉媒体目录下的 statistics.json。 */
    private static File statisticsFile() {
        return new File(DdConfig.getBaseDirectory(), "statistics.json");
    }

    /** 从磁盘重新读取, 供任务启动和设置页/主界面刷新使用。 */
    public static synchronized DdStatistics load() {
        try {
            File file = statisticsFile();
            if (file.exists()) {
                String json = FileUtil.readFromFile(file);
                if (json != null && !json.trim().isEmpty()) {
                    JsonUtil.copyMapper().readerForUpdating(INSTANCE).readValue(json);
                }
            } else {
                JsonUtil.copyMapper().updateValue(INSTANCE, new DdStatistics());
                FileUtil.write2File(JsonUtil.toFormatJsonString(INSTANCE), file);
                Log.system(TAG, "初始化 statistics.json");
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            // 不覆盖磁盘：保留损坏文件，内存回退默认值
            Log.error(TAG, "统计文件格式有误，内存已重置（未覆盖磁盘）");
            try {
                JsonUtil.copyMapper().updateValue(INSTANCE, new DdStatistics());
            } catch (JsonMappingException e) {
                Log.printStackTrace(TAG, e);
            }
        }
        loaded = true;
        return INSTANCE;
    }

    private static synchronized void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    /** 给别人有效贴贴时累计贴送能量。 */
    public static synchronized void addSent(int energy) {
        if (energy <= 0) {
            return;
        }
        ensureLoaded();
        updateDay(Calendar.getInstance());
        INSTANCE.day.sent += energy;
        INSTANCE.month.sent += energy;
        INSTANCE.year.sent += energy;
        write();
    }

    /** 收到别人有效贴贴时累计贴收能量。 */
    public static synchronized void addReceived(int energy) {
        if (energy <= 0) {
            return;
        }
        ensureLoaded();
        updateDay(Calendar.getInstance());
        INSTANCE.day.received += energy;
        INSTANCE.month.received += energy;
        INSTANCE.year.received += energy;
        write();
    }

    /** 公益林成功浇水时按本次浇水能量累计。 */
    public static synchronized void addWatering(int energy) {
        if (energy <= 0) {
            return;
        }
        ensureLoaded();
        updateDay(Calendar.getInstance());
        INSTANCE.day.watering += energy;
        INSTANCE.month.watering += energy;
        INSTANCE.year.watering += energy;
        write();
    }

    public static synchronized void save() {
        ensureLoaded();
        updateDay(Calendar.getInstance());
        write();
    }

    private static void write() {
        try {
            FileUtil.write2File(JsonUtil.toFormatJsonString(INSTANCE), statisticsFile());
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    /** 跨年/月/日时清零对应周期, 与支付宝侧 Statistics 一致。 */
    public static synchronized boolean updateDay(Calendar nowCalendar) {
        int ye = nowCalendar.get(Calendar.YEAR);
        int mo = nowCalendar.get(Calendar.MONTH) + 1;
        int da = nowCalendar.get(Calendar.DAY_OF_MONTH);
        if (ye != INSTANCE.year.time) {
            INSTANCE.year.reset(ye);
            INSTANCE.month.reset(mo);
            INSTANCE.day.reset(da);
        } else if (mo != INSTANCE.month.time) {
            INSTANCE.month.reset(mo);
            INSTANCE.day.reset(da);
        } else if (da != INSTANCE.day.time) {
            INSTANCE.day.reset(da);
        } else {
            return false;
        }
        return true;
    }

    @Data
    public static class TimeStatistics {
        int time;
        int sent, received, watering;

        public TimeStatistics() {
        }

        TimeStatistics(int i) {
            reset(i);
        }

        public void reset(int i) {
            time = i;
            sent = 0;
            received = 0;
            watering = 0;
        }
    }
}
