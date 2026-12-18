package io.github.Dragon813.sesame.model.task.antOrchard;

import android.content.Intent;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.hook.Toast;
import io.github.Dragon813.sesame.mtop.bridge.MtopCaller;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.MessageUtil;
import io.github.Dragon813.sesame.util.TimeUtil;

/**
 * 芭芭农场自动收获+自动种植: 果树可兑换时静默拉取种成记录并兜底打开兑换页面, 随后读取种子列表默认种第一个有库存的种子
 */
public class AntOrchardAutoHarvest {
    private static final String TAG = "AntOrchardAutoHarvest";
    /** 收获类动作日志前缀 */
    private static final String LOG_HARVEST = "农场收获🧺";
    /** 种植类动作日志前缀 */
    private static final String LOG_PLANT = "农场种植🌱";

    // 固定兑换链接(静默拉取失败时兜底打开)
    private static final String FIXED_EXCHANGE_URL = "https://pages-fast.m.taobao.com/wow/z/hdwk/farm-ssr/tmfarm-harvest?disableNav=YES&spm=farm";

    /** 淘宝 H5 种植通道：20-30 元档优先（价值最高），失败回退支付宝通道 */
    private static final String API_COMMON = "mtop.tmall.farm.commonapi.get";
    private static final String BIZ_PLANT = "plantTree.plant";
    private static final String PLANT_TYPE_ITEM = "ITEM";
    private static final String TAOBAO_TTID = "1568860058617@taobao_android_10.62.10";
    private static final String TAOBAO_REFERER = "https://pages-fast.m.taobao.com/wow/z/hdwk/farm-ssr/tmfarm";

    /** 支付宝通道兜底时的库存优先级：苹果 → 梨子 → 柠檬 → 芒果 */
    private static final String[][] PRIORITY_SEEDS = {
            {"glpg", "苹果"}, {"xjxl", "梨子"}, {"hnm", "柠檬"}, {"ynym", "芒果"}
    };

    private static final Random RANDOM = new Random();

    /* 随机延迟2-5秒, 模拟真人操作节奏 */
    private static int getRandomDelay() {
        return 2000 + RANDOM.nextInt(3001);
    }

    /**
     * 自动收获: 静默拉取种成记录并展示, 失败兜底打开兑换页面, 随后按开关尝试种植
     *
     * @param enableAutoPlant   是否开启自动种植
     * @param changeSeedEnabled 自动换种是否开启（开启才默认种 20-30 档）
     */
    public static boolean harvest(boolean enableAutoPlant, boolean changeSeedEnabled) {
        try {
            Log.record(LOG_HARVEST + "开始");

            TimeUtil.sleep(getRandomDelay());

            Log.record(LOG_HARVEST + "打开种成记录(执行收获)");
            String exchangeResp = silentFetchExchange();
            boolean ok = false;
            if (exchangeResp != null && exchangeResp.length() > 0) {
                ok = reportExchange(exchangeResp);
            } else {
                Log.i(TAG, "获取数据为空");
            }

            if (!ok) {
                Log.farm(LOG_HARVEST + "静默失败[跳转前台页面]");
                openUrl(FIXED_EXCHANGE_URL);
                TimeUtil.sleep(getRandomDelay());
            }

            if (enableAutoPlant) {
                autoPlant(changeSeedEnabled);
                Log.farm(LOG_HARVEST + "完成[收获+补种]");
            } else {
                Log.farm(LOG_HARVEST + "完成[仅收获]");
            }
            return true;
        } catch (Throwable t) {
            Log.error(TAG, "harvest err:");
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    /**
     * 自动种植: 自动换种开启时先走淘宝 20-30 元档(取价值最高一支), 否则直接走支付宝通道按库存优先级选种;
     * 淘宝通道失败也会回退支付宝通道
     *
     * @param changeSeedEnabled 自动换种是否开启（开启才默认种 20-30 档）
     */
    public static boolean autoPlant(boolean changeSeedEnabled) {
        try {
            Log.record(LOG_PLANT + "开始");

            TimeUtil.sleep(getRandomDelay());

            // ① 淘宝 H5 通道：仅自动换种开启时默认种 20-30 元档价值最高的一支
            if (changeSeedEnabled) {
                if (plantByTaobao()) {
                    return true;
                }
            } else {
                Log.record(LOG_PLANT + "跳过[自动换种未开启][改用支付宝种子]");
            }

            // ② 支付宝通道：苹果 → 梨子 → 柠檬 → 芒果，都没有则退化为第一个有库存的种子
            String[] selected = selectSeedByPriority();
            if (selected == null) {
                selected = selectFirstSeed();
            }
            if (selected == null) {
                Log.farm(LOG_PLANT + "跳过[无可用种子库存]");
                return false;
            }

            String seedCode = selected[0];
            String seedName = selected[1];
            Log.record(LOG_PLANT + "选中[" + seedName + "][支付宝通道]");

            TimeUtil.sleep(getRandomDelay());

            String result = AntOrchardRpcCall.orchardSelectSeed(seedCode);
            JSONObject jo = new JSONObject(result);

            if (MessageUtil.checkResultCode(TAG, jo) && jo.optBoolean("success", false)) {
                Log.farm(LOG_PLANT + "成功[" + seedName + "]");
                Toast.show("芭芭农场已种植: " + seedName);
                return true;
            } else {
                Log.farm(LOG_PLANT + "失败[" + seedName + "]["
                        + jo.optString("resultDesc", "未知错误") + "]");
                return false;
            }
        } catch (Throwable t) {
            Log.error(TAG, "autoPlant err:");
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    /**
     * 淘宝通道种植 30 元档：复用换种的种子列表接口取 20-30 元池，池内选 {@code virtualValue} 最高且在售的一支，
     * 再走 {@code plantTree.plant} 种下。任一步失败返回 false，由调用方回退支付宝通道。
     */
    private static boolean plantByTaobao() {
        try {
            String listResp = OrchardChangeSeed.changeSeedList(OrchardChangeSeed.deliveryOfTier(20));
            if (listResp == null || listResp.isEmpty()) {
                Log.record(LOG_PLANT + "回退[淘宝种子列表无返回][改用支付宝种子]");
                return false;
            }
            JSONArray seedList = OrchardChangeSeed.findArray(new JSONObject(listResp), "seedList", 0);
            if (seedList == null || seedList.length() == 0) {
                Log.record(LOG_PLANT + "回退[淘宝30元档为空][改用支付宝种子]");
                return false;
            }
            String code = "";
            String name = "";
            String plantType = PLANT_TYPE_ITEM;
            double price = -1;
            for (int i = 0; i < seedList.length(); i++) {
                JSONObject item = seedList.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                String seedCode = item.optString("seedCode", "");
                if (seedCode.isEmpty()) {
                    continue;
                }
                String gs = item.optString("goodsStatus", "").toUpperCase();
                if (gs.contains("SOLD") || gs.contains("OFF") || gs.contains("EMPTY") || gs.contains("LIMIT")) {
                    continue;
                }
                double p = OrchardChangeSeed.priceOf(item);
                if (p > price) {
                    price = p;
                    code = seedCode;
                    name = item.optString("title", item.optString("seedName", seedCode));
                    String pt = item.optString("plantType", "");
                    plantType = pt.isEmpty() ? PLANT_TYPE_ITEM : pt;
                }
            }
            if (code.isEmpty()) {
                Log.record(LOG_PLANT + "回退[淘宝30元档无在售][改用支付宝种子]");
                return false;
            }

            JSONObject bizParam = new JSONObject();
            bizParam.put("seedCode", code);
            bizParam.put("plantType", plantType);
            String dataText = "{\"bizType\":\"" + BIZ_PLANT + "\",\"bizParam\":"
                    + JSONObject.quote(bizParam.toString()) + "}";
            JSONObject headers = new JSONObject();
            headers.put("referer", TAOBAO_REFERER);
            String resp = MtopCaller.call(ApplicationHook.getClassLoader(), API_COMMON, "1.0",
                    dataText, headers.toString(), TAOBAO_TTID, false, true, 15000);
            if (resp == null || resp.isEmpty()) {
                Log.record(LOG_PLANT + "回退[淘宝种植无返回][改用支付宝种子]");
                return false;
            }
            JSONObject data = new JSONObject(resp).optJSONObject("data");
            boolean ok = data != null && (data.optBoolean("succeed", false) || data.optBoolean("model", false));
            if (!ok) {
                Log.record(LOG_PLANT + "回退[淘宝种植失败" + code + "][改用支付宝种子]");
                return false;
            }
            Log.record(LOG_PLANT + "选中[" + name
                    + (price > 0 ? String.format(" %.1f元", price) : "") + "][淘宝30元档]");
            Log.farm(LOG_PLANT + "成功[" + name + "]");
            Toast.show("芭芭农场已种植: " + name);
            return true;
        } catch (Throwable t) {
            Log.i(TAG, "plantByTaobao err:");
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    /**
     * 支付宝通道：按库存优先级挑种子（苹果 → 梨子 → 柠檬 → 芒果），都没有返回 null
     */
    public static String[] selectSeedByPriority() {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.orchardSeedList());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return null;
            }
            JSONArray seedList = new JSONObject(jo.getString("taobaoData")).getJSONArray("seedList");
            java.util.HashMap<String, Boolean> inventory = new java.util.HashMap<>();
            for (int i = 0; i < seedList.length(); i++) {
                JSONObject seed = seedList.getJSONObject(i);
                inventory.put(seed.getString("seedCode"), seed.optBoolean("hasInventory", false));
            }
            for (String[] candidate : PRIORITY_SEEDS) {
                if (Boolean.TRUE.equals(inventory.get(candidate[0]))) {
                    return new String[]{candidate[0], candidate[1]};
                }
            }
            return null;
        } catch (Throwable t) {
            Log.i(TAG, "selectSeedByPriority err:");
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    /**
     * 读取种子列表: 输出可选种子[种子1、种子2...], 默认选第一个有库存的
     *
     * @return {seedCode, seedName}, 无可用种子返回null
     */
    public static String[] selectFirstSeed() {
        try {
            String result = AntOrchardRpcCall.orchardSeedList();
            JSONObject jo = new JSONObject(result);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return null;
            }

            JSONObject taobaoData = new JSONObject(jo.getString("taobaoData"));
            JSONArray seedList = taobaoData.getJSONArray("seedList");

            List<String> options = new ArrayList<>();
            String[] first = null;
            for (int i = 0; i < seedList.length(); i++) {
                JSONObject seed = seedList.getJSONObject(i);
                if (!seed.optBoolean("hasInventory", false)) {
                    continue;
                }
                String seedCode = seed.optString("seedCode");
                String seedName = seed.optString("seedTitle");
                if (seedCode == null || seedCode.length() == 0) {
                    continue;
                }
                options.add(seedName);
                if (first == null) {
                    first = new String[]{seedCode, seedName};
                }
            }
            if (options.isEmpty()) {
                Log.record(LOG_PLANT + "可选[均无库存]");
            } else {
                StringBuilder sb = new StringBuilder("[");
                for (int i = 0; i < options.size(); i++) {
                    if (i > 0) {
                        sb.append("、");
                    }
                    sb.append(options.get(i));
                }
                sb.append("]");
                Log.record(LOG_PLANT + "可选" + sb);
            }
            return first;
        } catch (Throwable t) {
            Log.error(TAG, "selectFirstSeed err:");
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    /**
     * 解析静默返回, 输出最新一条待兑换记录详情及累计种成/待兑换次数
     *
     * @return 拿到 grownUpRecords 返回 true
     */
    private static boolean reportExchange(String resp) {
        try {
            JSONObject jo = new JSONObject(resp);
            JSONObject data = jo.optJSONObject("data");
            if (data == null || !"OK".equals(data.optString("code"))) {
                Log.record(LOG_HARVEST + "获取失败[code=" + (data == null ? "null" : data.optString("code"))
                        + "][desc=" + (data == null ? "" : data.optString("resultDesc")) + "]");
                return false;
            }
            JSONObject model = data.optJSONObject("model");
            if (model == null) {
                Log.record(LOG_HARVEST + "获取失败[无 model]");
                return false;
            }
            JSONObject acc = model.optJSONObject("accumulateTimes");
            JSONArray records = model.optJSONArray("grownUpRecords");
            if (acc != null) {
                String detail = "";
                if (records != null) {
                    for (int i = 0; i < records.length(); i++) {
                        JSONObject r = records.optJSONObject(i);
                        if (r != null && "UNEXCHANGED".equals(r.optString("status"))) {
                            detail = r.optString("title", "") + " 已种成 用时"
                                    + r.optInt("grownUpConsumeDays", -1) + "天；";
                            break;
                        }
                    }
                }
                String summary = detail + "累计" + acc.optInt("grownUpTimes", -1)
                        + "次 待兑换" + acc.optInt("unExchangeTimes", -1) + "次";
                Log.farm(LOG_HARVEST + "种成记录[" + summary + "]");
                Toast.show("芭芭农场已收获: " + summary);
            }
            if (records != null) {
                return true;
            }
            Log.record(LOG_HARVEST + "获取失败[无种成记录]");
            return false;
        } catch (Throwable t) {
            Log.error(TAG, "reportExchange err: " + t);
            return false;
        }
    }

    /**
     * 静默拉取兑换列表(不走页面, 直接 mtop), 失败返回 null
     */
    private static String silentFetchExchange() {
        try {
            String data = "{\"bizParam\":\"{}\",\"bizType\":\"plantTree.showFruitList\"}";
            return MtopCaller.call(ApplicationHook.getClassLoader(), "mtop.tmall.farm.commonapi.get", data);
        } catch (Throwable t) {
            Log.error(TAG, "silentFetchExchange err: " + t);
            return null;
        }
    }

    /**
     * 打开兑换链接, 触发收获(兜底方案)
     */
    private static void openUrl(String url) {
        try {
            if (!url.startsWith("alipays://")) {
                url = "alipays://platformapi/startapp?appId=68687599&url=" + url;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ApplicationHook.getContext().startActivity(intent);
        } catch (Throwable t) {
            Log.error(TAG, "openUrl err: " + t);
        }
    }
}
