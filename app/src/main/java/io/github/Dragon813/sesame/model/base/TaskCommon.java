package io.github.Dragon813.sesame.model.base;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.Dragon813.sesame.model.normal.base.BaseModel;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.TimeUtil;

public class TaskCommon {

    public static volatile Boolean IS_ENERGY_TIME = false;

    public static volatile Boolean IS_AFTER_6AM = false;

    public static volatile Boolean IS_AFTER_8AM = false;

    /** 蚂蚁森林账号受限提示文案（"您暂时无法使用蚂蚁森林，请X天后再试…"）。 */
    public static final String FOREST_RESTRICT_NOTICE = "暂时无法使用蚂蚁森林";

    /** 本次执行是否出现账号受限；好友浇水、收取好友/PK能量、合种浇水任一命中即可。 */
    private static volatile boolean forestRestricted = false;

    /** 本次执行账号受限原文，用于拼接各模块跳过日志。 */
    private static volatile String forestRestrictTip = "";

    /** 本次执行已输出过跳过日志的模块，避免重复刷屏。 */
    private static final Set<String> forestRestrictSkipLogged = ConcurrentHashMap.newKeySet();

    /** 执行前重置受限状态，保证“单次执行”语义。 */
    public static synchronized void resetForestRestrict() {
        forestRestricted = false;
        forestRestrictTip = "";
        forestRestrictSkipLogged.clear();
    }

    public static boolean isForestRestricted() {
        return forestRestricted;
    }

    /**
     * 好友浇水、收取好友/PK能量、合种浇水任一返回受限文案时调用；本次执行只识别一次。
     */
    public static synchronized void checkForestRestrict(String resultDesc) {
        if (resultDesc == null || !resultDesc.contains(FOREST_RESTRICT_NOTICE) || forestRestricted) {
            return;
        }
        forestRestricted = true;
        forestRestrictTip = resultDesc;
        Log.record("蚂蚁森林🚫" + resultDesc + "，本次执行不再进行好友浇水和收取好友/PK能量/合种浇水（组队/真爱合种除外）");
    }

    /** 各模块在进入时标记并输出一次跳过日志。 */
    public static boolean markForestRestrictSkip(String module) {
        return isForestRestricted() && forestRestrictSkipLogged.add(module);
    }

    /** 从受限原文中提取“请X天后再试”，生成简洁的跳过日志前缀。 */
    public static String forestRestrictShortTip() {
        int start = forestRestrictTip.indexOf("请");
        int end = forestRestrictTip.indexOf("天后再试");
        if (start >= 0 && end > start) {
            return "检测到受限" + forestRestrictTip.substring(start, end + 4);
        }
        return "检测到受限，请稍后再试";
    }

    public static void update() {
        long currentTimeMillis = System.currentTimeMillis();
        IS_ENERGY_TIME = TimeUtil.checkInTimeRange(currentTimeMillis, BaseModel.getEnergyTime().getValue());
        IS_AFTER_6AM = TimeUtil.isAfterOrCompareTimeStr(currentTimeMillis, "0600");
        IS_AFTER_8AM = TimeUtil.isAfterOrCompareTimeStr(currentTimeMillis, "0800");
    }

}
