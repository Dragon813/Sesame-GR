package io.github.Dragon813.sesame.model.task.antOrchard;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.Random;

import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.mtop.bridge.MtopCaller;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.Status;
import io.github.Dragon813.sesame.util.TimeUtil;

/**
 * 芭芭农场「队长换种」：30 元档高等级作物 → 换 20 元档。
 *
 * <p>链路按实测 1:1 还原，三步全部走淘宝 H5 通道
 * {@code mtop.tmall.farm.commonapi.get}（GET），每步都带
 * {@code ttid=1568860058617@taobao_android_10.62.10} 与
 * {@code referer=https://pages-fast.m.taobao.com/wow/z/hdwk/farm-ssr/tmfarm}：
 * <ol>
 *   <li>{@code plantTree.changeSeedList} → 可换种子列表</li>
 *   <li>{@code plantTree.changeSeedPop} → 换种确认弹窗</li>
 *   <li>{@code plantTree.changeSeed} → 真正执行，返回 {@code succeed/preTreeInfo/newTreeInfo}</li>
 * </ol>
 *
 * <p><b>触发条件（每次施肥前后判定，全满足才换）</b>：我是队伍队长、当前是 20-30 元档、
 * 当前作物 {@code stageLevel >= 12} 且服务端进度百分比 {@code >= 30%}、
 * 服务端 {@code changeSeedInfo.canChangeSeed} 不为 false。
 *
 * <p>换完由调用方把进度清零并继续施肥（施到新种子上）。
 */
public final class OrchardChangeSeed {

    private static final String TAG = "ChangeSeed";

    private static final String API_COMMON = "mtop.tmall.farm.commonapi.get";
    private static final String BIZ_LIST = "plantTree.changeSeedList";
    private static final String BIZ_POP = "plantTree.changeSeedPop";
    private static final String BIZ_CHANGE = "plantTree.changeSeed";

    /** 固定值 */
    private static final String SCENE = "FUGUO";
    private static final String PLANT_ID = "SP_2025";
    private static final String HD_FROM = "tmall_farm_shouye";
    private static final String PLANT_TYPE = "ITEM";

    /** 淘宝 H5 农场端标识 */
    private static final String TAOBAO_TTID = "1568860058617@taobao_android_10.62.10";
    private static final String TAOBAO_REFERER = "https://pages-fast.m.taobao.com/wow/z/hdwk/farm-ssr/tmfarm";

    /**
     * 档位池标识：{@code farmPlant10} 是「10-20 元」整池，{@code farmPlant20} 是「20-30 元」整池。
     */
    private static final String DELIVERY_10 = "farmPlant10";
    private static final String DELIVERY_20 = "farmPlant20";

    private static final double TIER_20_MIN = 20.0d;
    private static final double TIER_10_MIN = 10.0d;

    /** 触发阈值：12 级、进度 30%（服务端百分比优先，缺失时按等级内点数换算） */
    private static final int MIN_LEVEL = 12;
    /** 每级固定 1 万点 */
    private static final int POINTS_PER_LEVEL = 10000;
    private static final double MIN_PERCENT = 30.0d;

    /** 失败冷却：换种失败后 10 分钟内不再重试，避免施肥循环每 500ms 打一次 */
    private static final long FAIL_COOLDOWN_MS = 10 * 60 * 1000L;
    private static volatile long lastFailTime = 0L;
    /** 当日换种机会用完的标记（服务端 restChangeCount=0） */
    private static final String FLAG_NO_CHANCE = "Orchard::changeSeedNoChance";

    private OrchardChangeSeed() {
    }

    /**
     * 全局 {@code totalValue} → 当前等级内点数（0~9999）。
     */
    public static int pointsInLevel(int totalPoints) {
        return totalPoints <= 0 ? 0 : totalPoints % POINTS_PER_LEVEL;
    }

    /**
     * 当前进度百分比：服务端 {@code currentLevelProgressPercentage} 优先，
     * 缺失（0）时按等级内点数换算，避免把全局累计点当成百分比。
     */
    public static double percentOf(int totalPoints, double serverPercent) {
        if (serverPercent > 0d) {
            return serverPercent;
        }
        return pointsInLevel(totalPoints) / 100.0d;
    }

    /** 进度是否已达换种窗口（12 级 30%，不设上限）。 */
    public static boolean inChangeWindow(int totalPoints, double serverPercent) {
        return percentOf(totalPoints, serverPercent) >= MIN_PERCENT;
    }

    /** 当前等级是否够换种门槛。队员让路也靠它。 */
    public static boolean reachChangeLevel(int curLevel) {
        return curLevel >= MIN_LEVEL;
    }

    /** 统一走淘宝 H5 通道：{ttid, headers:{referer}}，GET、15 秒。 */
    private static String callTaobao(String dataText) {
        try {
            JSONObject headers = new JSONObject();
            headers.put("referer", TAOBAO_REFERER);
            return MtopCaller.call(ApplicationHook.getClassLoader(), API_COMMON, "1.0",
                    dataText, headers.toString(), TAOBAO_TTID, false, true, 15000);
        } catch (Throwable t) {
            Log.i(TAG, "callTaobao err: " + t);
            return null;
        }
    }

    /** ① 可换种子列表（指定档位池） */
    public static String changeSeedList(String deliveryCode) {
        try {
            JSONObject bizParam = new JSONObject();
            bizParam.put("sceneCode", SCENE);
            bizParam.put("pvuuid", System.currentTimeMillis());
            bizParam.put("deliveryCode", deliveryCode);
            bizParam.put("page", 0);
            JSONObject data = new JSONObject();
            data.put("sceneCode", SCENE);
            data.put("bizType", BIZ_LIST);
            data.put("bizParam", bizParam.toString());
            return callTaobao(data.toString());
        } catch (Throwable t) {
            Log.i(TAG, "changeSeedList err:");
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    /** 目标档位 → 换种页 tab 的 deliveryCode（20-30 档池是 farmPlant20，10-20 档池是 farmPlant10） */
    public static String deliveryOfTier(int tier) {
        return tier >= 20 ? DELIVERY_20 : DELIVERY_10;
    }

    /** ① 可换种子列表（默认 10-20 元档池） */
    public static String changeSeedList() {
        return changeSeedList(DELIVERY_10);
    }

    /**
     * 档位枚举 → 档位数字：0=未知 5=5-10元 10=10-20元 20=20-30元。
     * 枚举名里的数字是档位序号不是金额。
     */
    public static int tierOfEnum(String priceValue) {
        String v = priceValue == null ? "" : priceValue.toUpperCase();
        if (v.contains("TWENTY")) {
            return 20;
        }
        if (v.contains("ELEVEN")) {
            return 10;
        }
        if (v.contains("FIVE")) {
            return 5;
        }
        return 0;
    }

    /** 金额 → 档位数字；{@code <=0} 视为未知 */
    public static int tierOfPrice(double price) {
        if (price >= TIER_20_MIN) {
            return 20;
        }
        if (price >= TIER_10_MIN) {
            return 10;
        }
        if (price > 0) {
            return 5;
        }
        return 0;
    }

    /** 当前作物判档：枚举优先、金额兜底。 */
    public static int tierOfCurrent(String priceValue, double price) {
        int t = tierOfEnum(priceValue);
        return t != 0 ? t : tierOfPrice(price);
    }

    /** 换种列表项判档：金额优先、枚举兜底（同档池内枚举全相同）。 */
    public static int tierOfItem(String priceValue, double price) {
        int t = tierOfPrice(price);
        return t != 0 ? t : tierOfEnum(priceValue);
    }

    public static double priceOf(JSONObject jo) {
        if (jo == null) {
            return -1;
        }
        try {
            String s = jo.optString("virtualValue", "");
            if (s.isEmpty()) {
                s = jo.optString("promotionPriceYuan", "");
            }
            if (s.isEmpty()) {
                return -1;
            }
            return Double.parseDouble(s.trim());
        } catch (Throwable t) {
            return -1;
        }
    }

    private static String tierName(int tier) {
        switch (tier) {
            case 5:
                return "5-10元档";
            case 10:
                return "10-20元档";
            case 20:
                return "20-30元档";
            default:
                return "档位未知";
        }
    }

    /** ②/③ 换种弹窗与执行，请求体完全一致，仅 bizType 不同 */
    private static String changeSeedApi(String bizType, String seedCode, String plantId) {
        try {
            JSONObject bizParam = new JSONObject();
            bizParam.put("sceneCode", SCENE);
            bizParam.put("plantId", plantId == null || plantId.isEmpty() ? PLANT_ID : plantId);
            bizParam.put("hdFrom", HD_FROM);
            bizParam.put("seedCode", seedCode == null ? "" : seedCode);
            bizParam.put("plantType", PLANT_TYPE);
            JSONObject data = new JSONObject();
            data.put("sceneCode", SCENE);
            data.put("bizType", bizType);
            data.put("bizParam", bizParam.toString());
            return callTaobao(data.toString());
        } catch (Throwable t) {
            Log.i(TAG, "changeSeedApi err bizType=" + bizType + ":");
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    /**
     * 判定并执行换种。调用点条件一致，不满足时纯本地返回，零请求。
     *
     * @param captain       当前账号是否为队伍队长（角色未知时传 false）
     * @param curLevel      当前作物等级 {@code stageLevel}
     * @param totalPoints   当前作物 {@code totalValue}（仅作百分比缺失时兜底）
     * @param curPercent    服务端 {@code currentLevelProgressPercentage}，0 表示字段缺失
     * @param curValue      当前档位枚举 {@code priceValue}
     * @param curPrice      当前作物价值金额 {@code virtualValue}
     * @param curName       当前种子名，仅用于日志
     * @param curSeedCode   当前种子编码，用于排除「换成自己」
     * @param targetTier    目标档位：10=降到 10-20 元档，20=仍在 20-30 元档内换一支
     * @param canChangeSeed 服务端 {@code changeSeedInfo.canChangeSeed}，false 时不换；null 视为未知
     * @return true 表示换种成功，调用方应把施肥进度清零并继续施肥
     */
    public static boolean changeSeedIfNeeded(boolean captain, int curLevel, int totalPoints,
                                             double curPercent, String curValue, double curPrice,
                                             String curName, String curSeedCode, int targetTier,
                                             Boolean canChangeSeed) {
        try {
            if (!captain) {
                return false;
            }
            int curTier = tierOfCurrent(curValue, curPrice);
            if (curTier != 20) {
                return false;
            }
            double pct = percentOf(totalPoints, curPercent);
            if (curLevel < MIN_LEVEL || pct < MIN_PERCENT) {
                return false;
            }
            if (canChangeSeed != null && !canChangeSeed) {
                Log.record("芭芭农场🔄换种跳过[服务端拒绝]");
                return false;
            }
            if (System.currentTimeMillis() - lastFailTime < FAIL_COOLDOWN_MS) {
                return false;
            }
            if (Status.hasFlagToday(FLAG_NO_CHANCE)) {
                return false;
            }

            int dstTier = targetTier >= 20 ? 20 : 10;
            Log.record("芭芭农场🔄换种[条件满足][队长" + tierName(curTier) + " lv" + curLevel + " "
                    + String.format("%.2f", pct) + "%][枚举"
                    + (curValue == null || curValue.isEmpty() ? "空" : curValue)
                    + "][价值" + (curPrice > 0 ? String.format("%.1f元", curPrice) : "未知")
                    + "][目标" + tierName(dstTier) + "]");
            String listResp = changeSeedList(deliveryOfTier(dstTier));
            if (listResp == null) {
                lastFailTime = System.currentTimeMillis();
                Log.record("芭芭农场🔄换种失败[种子列表无返回]");
                return false;
            }
            JSONObject listRoot;
            try {
                listRoot = new JSONObject(listResp);
            } catch (Throwable t) {
                lastFailTime = System.currentTimeMillis();
                Log.record("芭芭农场🔄换种失败[种子列表解析失败]");
                return false;
            }
            String listRet = firstRet(listRoot);
            if (!listRet.isEmpty() && !listRet.startsWith("SUCCESS")) {
                lastFailTime = System.currentTimeMillis();
                Log.record("芭芭农场🔄换种失败[列表:" + listRet + "]");
                return false;
            }
            JSONArray seedList = findArray(listRoot, "seedList", 0);
            if (seedList == null || seedList.length() == 0) {
                lastFailTime = System.currentTimeMillis();
                Log.record("芭芭农场🔄换种失败[可换种子为空]");
                return false;
            }
            // 今日换种机会用完：不再重试，避免每 10 分钟空打三次请求
            int restChance = findInt(listRoot, "restChangeCount", 0);
            if (restChance == 0) {
                Log.record("芭芭农场🔄换种跳过[今日换种机会已用完]");
                Status.flagToday(FLAG_NO_CHANCE);
                return false;
            }

            // 档内取 virtualValue 最高的一支：同档种成难度一致，价值越高收益越大
            String targetCode = "";
            String targetName = "";
            double targetPrice = -1;
            for (int i = 0; i < seedList.length(); i++) {
                JSONObject item = seedList.optJSONObject(i);
                if (item == null || item.length() == 0) {
                    continue;
                }
                String code = item.optString("seedCode", "");
                if (code.isEmpty() || code.equalsIgnoreCase(curSeedCode)) {
                    continue;
                }
                if (tierOfItem(item.optString("priceValue", ""), priceOf(item)) != dstTier) {
                    continue;
                }
                String gs = item.optString("goodsStatus", "").toUpperCase();
                if (gs.contains("SOLD") || gs.contains("OFF") || gs.contains("EMPTY")) {
                    continue;
                }
                double p = priceOf(item);
                if (targetCode.isEmpty() || p > targetPrice) {
                    targetCode = code;
                    targetName = item.optString("title", item.optString("seedName", code));
                    targetPrice = p;
                }
            }
            if (targetCode.isEmpty()) {
                // 兜底：档位字段整体缺失时，取首个非当前、货态可换的种子，并落盘便于排查
                for (int i = 0; i < seedList.length(); i++) {
                    JSONObject it = seedList.optJSONObject(i);
                    dump("fallback item[" + i + "]", it == null ? "null" : it.toString());
                }
                for (int i = 0; i < seedList.length(); i++) {
                    JSONObject item = seedList.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    String code = item.optString("seedCode", "");
                    if (code.isEmpty() || code.equalsIgnoreCase(curSeedCode)) {
                        continue;
                    }
                    String gs = item.optString("goodsStatus", "").toUpperCase();
                    if (gs.contains("SOLD") || gs.contains("OFF") || gs.contains("EMPTY")) {
                        continue;
                    }
                    targetCode = code;
                    targetName = item.optString("title", item.optString("seedName", code));
                    Log.record("芭芭农场🔄换种[兜底选取][seed" + code + "][status" + gs + "]");
                    break;
                }
            }
            if (targetCode.isEmpty()) {
                lastFailTime = System.currentTimeMillis();
                Log.record("芭芭农场🔄换种失败[列表无目标档位种子]");
                return false;
            }

            String curDesc = (curName == null || curName.isEmpty() ? "当前作物" : curName)
                    + "~lv" + curLevel + "-" + String.format("%.2f", pct) + "%";
            Log.record("芭芭农场🔄换种开始[" + curDesc + "->" + targetName
                    + (targetPrice > 0 ? " " + String.format("%.1f元", targetPrice) : "") + "]");

            TimeUtil.sleep(new Random().nextInt(1200) + 1800);
            String popResp = changeSeedApi(BIZ_POP, targetCode, PLANT_ID);
            if (popResp == null) {
                lastFailTime = System.currentTimeMillis();
                Log.record("芭芭农场🔄换种失败[弹窗无返回]");
                return false;
            }
            String popRet = firstRet(new JSONObject(popResp));
            if (!popRet.isEmpty() && !popRet.startsWith("SUCCESS")) {
                lastFailTime = System.currentTimeMillis();
                Log.record("芭芭农场🔄换种失败[弹窗:" + popRet + "]");
                return false;
            }

            TimeUtil.sleep(new Random().nextInt(1200) + 1800);
            String changeResp = changeSeedApi(BIZ_CHANGE, targetCode, PLANT_ID);
            if (changeResp == null) {
                lastFailTime = System.currentTimeMillis();
                Log.record("芭芭农场🔄换种失败[执行无返回]");
                return false;
            }
            JSONObject changeRoot = new JSONObject(changeResp);
            String changeRet = firstRet(changeRoot);
            if (!isSucceed(changeRoot) || (!changeRet.isEmpty() && !changeRet.startsWith("SUCCESS"))) {
                lastFailTime = System.currentTimeMillis();
                String msg = changeRet.isEmpty() ? changeRoot.optString("resultDesc", "未知错误") : changeRet;
                Log.record("芭芭农场🔄换种失败[" + msg + "]");
                return false;
            }

            JSONObject newTree = findObject(changeRoot, "newTreeInfo", 0);
            String newName = newTree != null ? newTree.optString("seedName", targetName) : targetName;
            int newLevel = newTree != null ? newTree.optInt("level", -1) : -1;
            Log.farm("芭芭农场🔄换种成功[" + curDesc + " -> " + newName
                    + (newLevel > 0 ? " lv" + newLevel : "") + "]");
            return true;
        } catch (Throwable t) {
            lastFailTime = System.currentTimeMillis();
            Log.i(TAG, "changeSeedIfNeeded err:");
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    private static String firstRet(JSONObject jo) {
        try {
            JSONArray ret = jo.optJSONArray("ret");
            if (ret != null && ret.length() > 0) {
                return ret.optString(0, "");
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static boolean isSucceed(JSONObject jo) {
        try {
            if (jo.has("succeed")) {
                return jo.optBoolean("succeed", false);
            }
            JSONObject holder = findHolder(jo, "succeed", 0);
            if (holder != null) {
                return holder.optBoolean("succeed", false);
            }
            return jo.optBoolean("success", false);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 递归找任意层级的整数字段，找不到返回 -1 */
    private static int findInt(JSONObject jo, String key, int depth) {
        if (jo == null || depth > 6) {
            return -1;
        }
        if (jo.has(key)) {
            return jo.optInt(key, -1);
        }
        Iterator<String> keys = jo.keys();
        while (keys.hasNext()) {
            JSONObject child = jo.optJSONObject(keys.next());
            if (child != null) {
                int r = findInt(child, key, depth + 1);
                if (r >= 0) {
                    return r;
                }
            }
        }
        return -1;
    }

    /** 递归找任意层级的数组，兼容 {@code data.model.seedList} / {@code data.data.model.seedList} */
    public static JSONArray findArray(JSONObject jo, String key, int depth) {
        if (jo == null || depth > 6) {
            return null;
        }
        JSONArray arr = jo.optJSONArray(key);
        if (arr != null && arr.length() > 0) {
            return arr;
        }
        Iterator<String> keys = jo.keys();
        while (keys.hasNext()) {
            JSONObject child = jo.optJSONObject(keys.next());
            if (child != null) {
                JSONArray r = findArray(child, key, depth + 1);
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    private static JSONObject findObject(JSONObject jo, String key, int depth) {
        if (jo == null || depth > 6) {
            return null;
        }
        JSONObject v = jo.optJSONObject(key);
        if (v != null) {
            return v;
        }
        Iterator<String> keys = jo.keys();
        while (keys.hasNext()) {
            JSONObject child = jo.optJSONObject(keys.next());
            if (child != null) {
                JSONObject r = findObject(child, key, depth + 1);
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    private static JSONObject findHolder(JSONObject jo, String key, int depth) {
        if (jo == null || depth > 6) {
            return null;
        }
        if (jo.has(key)) {
            return jo;
        }
        Iterator<String> keys = jo.keys();
        while (keys.hasNext()) {
            JSONObject child = jo.optJSONObject(keys.next());
            if (child != null) {
                JSONObject r = findHolder(child, key, depth + 1);
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    /** 换种链路请求/响应只进 runtime 日志，单条截断 1200 字符 */
    static void dump(String tag, String text) {
        try {
            String s = text == null ? "null" : text;
            if (s.length() > 1200) {
                s = s.substring(0, 1200) + "...(" + s.length() + ")";
            }
            Log.i(TAG, "[换种] " + tag + " " + s);
        } catch (Throwable ignored) {
        }
    }
}
