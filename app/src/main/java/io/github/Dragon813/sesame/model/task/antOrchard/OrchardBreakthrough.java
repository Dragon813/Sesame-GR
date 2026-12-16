package io.github.Dragon813.sesame.model.task.antOrchard;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Random;

import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.mtop.bridge.MtopCaller;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.TimeUtil;

/**
 * 芭芭农场主场景「道具突破 219 次」。
 *
 * <p>链路按实测 1:1 还原（199 + 20 = 219）。4 步统一走淘宝 H5 通道，每步都带 ttid 与 referer：
 * <ol>
 *   <li>{@code orchard.extra.set} + {@code queryBagInfo} 查背包与商店</li>
 *   <li>{@code latour2.strategy.issue} 花 600 肥料兑换「快速施肥20次」→ {@code outerInstanceId}</li>
 *   <li>{@code orchard.extra.set} + {@code queryItem} 确认道具实例（仅确认，不覆盖 itemId）</li>
 *   <li>{@code orchard.plant.watering}：asac 用固定常量、extraParams 只含 itemId、一次 {@code waterTimes="20"}</li>
 * </ol>
 *
 * <p><b>关键坑</b>：watering 的 {@code asac} 是硬编码常量，商店 {@code benefitInfo.asac} 实测为空，
 * 解析结果为空时服务端会把请求判成「普通一键施肥」，20 次撞 5 次上限 →
 * {@code OverMaxWaterCountOneTimeError}。此外 queryItem 必须用 extra.set + bizType=farmItem、
 * extraParams 不能多带 itemCode、ttid/referer 每步都要带。
 *
 * <p>返回值语义为「道具是否已消耗」：{@code > 0} 表示 watering 已成功执行（600g 兑换 + 12000g 施肥已扣），
 * 调用方据此落当日标记防重复扣费；{@code -1} 表示请求失败/被拦、道具未消耗，允许下次再试。
 */
public final class OrchardBreakthrough {

    private static final String TAG = "OrchardBreakthrough";

    private static final String API_EXTRA_SET = "mtop.tmall.farm.orchard.extra.set";
    private static final String API_ISSUE = "mtop.latour2.strategy.issue";
    private static final String API_WATERING = "mtop.tmall.farm.orchard.plant.watering";

    private static final String ITEM_CODE = "watering_times_20";
    private static final String ITEM_NAME = "快速施肥20次";
    private static final int DEFAULT_COST = 600;
    private static final int ITEM_TIMES = 20;

    /** 淘宝 H5 农场端标识，4 步请求全部携带 */
    private static final String TAOBAO_TTID = "1568860058617@taobao_android_10.62.10";
    private static final String TAOBAO_REFERER = "https://pages-fast.m.taobao.com/wow/z/hdwk/farm-ssr/tmfarm";
    /** watering 的 asac 为固定常量，与账号、商店响应无关 */
    private static final String WATERING_ASAC = "2A19C16IJIE4Y2W1JV7FR3";

    private OrchardBreakthrough() {
    }

    /** 4 步统一走淘宝 H5 通道，确保 ttid / referer 端标识一致 */
    private static String callTaobao(String api, String dataText) {
        try {
            JSONObject headers = new JSONObject();
            headers.put("referer", TAOBAO_REFERER);
            return MtopCaller.call(ApplicationHook.getClassLoader(), api, "1.0",
                    dataText, headers.toString(), TAOBAO_TTID, false, true, 15000);
        } catch (Throwable t) {
            Log.i(TAG, "callTaobao err api=" + api + ": " + t);
            return null;
        }
    }

    /** ① 查背包与商店：{@code extra.set} + {@code queryBagInfo} */
    private static String queryBag() {
        try {
            JSONObject bizParam = new JSONObject();
            bizParam.put("action", "queryBagInfo");
            bizParam.put("resetTip", false);
            JSONObject data = new JSONObject();
            data.put("sceneCode", "FUGUO");
            data.put("bizCode", "farmItem");
            data.put("bizParam", bizParam.toString());
            return callTaobao(API_EXTRA_SET, data.toString());
        } catch (Throwable t) {
            Log.i(TAG, "queryBag err:");
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    /** ② 兑换道具：{@code latour2.strategy.issue} → {@code outerInstanceId} */
    private static String exchangeItem(String strategyCode, String benefitCode) {
        try {
            JSONObject extra = new JSONObject();
            extra.put("reason", "exchange_farm_item");
            JSONObject data = new JSONObject();
            data.put("sceneCode", "FUGUO");
            data.put("strategyCode", strategyCode == null ? "" : strategyCode);
            data.put("channel", "lafite_babafarm_beibao");
            data.put("asac", "");
            data.put("selectedBenefitCode", benefitCode == null ? "" : benefitCode);
            data.put("extraData", extra.toString());
            return callTaobao(API_ISSUE, data.toString());
        } catch (Throwable t) {
            Log.i(TAG, "exchangeItem err:");
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    /**
     * ③ 确认道具实例：{@code orchard.extra.set} + {@code action=queryItem}。
     * <p>此步仅作确认，施肥仍用兑换回包的 outerInstanceId，不能用返回值覆盖。
     */
    private static String queryItem(String itemCode, String instanceId) {
        try {
            JSONObject bizParam = new JSONObject();
            bizParam.put("action", "queryItem");
            bizParam.put("itemCode", itemCode == null ? "" : itemCode);
            bizParam.put("itemId", instanceId == null ? "" : instanceId);
            JSONObject data = new JSONObject();
            data.put("sceneCode", "FUGUO");
            data.put("bizCode", "farmItem");
            data.put("bizParam", bizParam.toString());
            return callTaobao(API_EXTRA_SET, data.toString());
        } catch (Throwable t) {
            Log.i(TAG, "queryItem err:");
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    /** ④ 用道具施肥：asac 常量、extraParams 只含 itemId、一次 waterTimes=20 */
    private static String useItemWatering(String itemId, int times) {
        try {
            JSONObject extra = new JSONObject();
            extra.put("itemId", itemId == null ? "" : itemId);
            JSONObject data = new JSONObject();
            data.put("sceneCode", "FUGUO");
            data.put("asac", WATERING_ASAC);
            data.put("from", "tmall_farm_shouye");
            data.put("bizType", "");
            data.put("bizToken", "");
            data.put("extraParams", extra.toString());
            data.put("waterTimes", String.valueOf(times));
            dump("watering.req times=" + times, data.toString());
            return callTaobao(API_WATERING, data.toString());
        } catch (Throwable t) {
            Log.i(TAG, "useItemWatering err:");
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    /**
     * 219 链路请求/响应落盘：完整原文不截断，只写独立文件 mtop219_full.<date>.log。
     */
    private static void dump(String tag, String text) {
        String s = text == null ? "null" : text;
        try {
            File full = new File(FileUtil.LOG_DIRECTORY_FILE,
                    "mtop219_full." + new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date()) + ".log");
            FileWriter writer = new FileWriter(full, true);
            try {
                writer.write("\n===== " + tag + " @" + System.currentTimeMillis()
                        + " len=" + s.length() + " =====\n");
                writer.write(s);
                writer.write("\n");
            } finally {
                writer.close();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 逐层剥 data / api 外壳，定位含业务字段的节点 */
    private static JSONObject unpack(JSONObject jo) {
        if (jo == null) {
            return null;
        }
        if (jo.has("outerInstanceId") || jo.has("shopStrategyCode") || jo.has("currentCost")
                || jo.has("benefitCode") || jo.has("itemList")
                || jo.has("statistics") || jo.has("currentStage")) {
            return jo;
        }
        if (jo.has("api") || jo.has("data")) {
            return unpack(jo.optJSONObject("data"));
        }
        return jo;
    }

    /**
     * 主流程：查背包 → 有道具直接用 / 没有则兑换 → 确认实例 → 一次施肥 20 次。
     *
     * @return &gt;0 道具已消耗（watering 已执行）；-1 任一环节失败、道具未消耗
     */
    public static int breakthrough219() {
        try {
            String bagResp = queryBag();
            dump("queryBag.resp", bagResp);
            if (bagResp == null) {
                fail("查背包", "请求无返回");
                return -1;
            }
            JSONObject bag = unpack(new JSONObject(bagResp));
            if (bag == null || bag.length() == 0) {
                fail("查背包", "背包数据为空");
                return -1;
            }

            String strategyCode = bag.optString("shopStrategyCode", "");
            String benefitCode = "";
            String itemName = ITEM_NAME;
            int cost = DEFAULT_COST;

            JSONArray shopList = bag.optJSONArray("shopItemList");
            if (shopList == null) {
                fail("查商店", "列表为空");
                return -1;
            }
            for (int i = 0; i < shopList.length(); i++) {
                JSONObject item = shopList.optJSONObject(i);
                if (item == null || !ITEM_CODE.equals(item.optString("itemCode"))) {
                    continue;
                }
                JSONObject benefit = item.optJSONObject("benefitInfo");
                if (benefit == null) {
                    continue;
                }
                benefitCode = benefit.optString("code", "");
                JSONObject feature = benefit.optJSONObject("feature");
                if (feature != null && !feature.optString("itemName", "").isEmpty()) {
                    itemName = feature.optString("itemName");
                } else if (!benefit.optString("title", "").isEmpty()) {
                    itemName = benefit.optString("title");
                }
                // 仅作诊断：商店里的 asac 实测为空，watering 一律用硬编码常量
                String shopAsac = benefit.optString("asac", "");
                Log.i(TAG, "shopAsac=" + (shopAsac.isEmpty() ? "空" : "len:" + shopAsac.length())
                        + " strategy=" + (strategyCode.isEmpty() ? "空" : "len:" + strategyCode.length())
                        + " benefit=" + (benefitCode.isEmpty() ? "空" : "len:" + benefitCode.length()));
                JSONArray showRules = benefit.optJSONArray("showRules");
                if (showRules != null) {
                    for (int j = 0; j < showRules.length(); j++) {
                        JSONObject rule = showRules.optJSONObject(j);
                        if (rule == null || !"VIRTUAL_POINT".equals(rule.optString("type"))) {
                            continue;
                        }
                        JSONObject rf = rule.optJSONObject("feature");
                        if (rf != null) {
                            cost = rf.optInt("num", DEFAULT_COST);
                        }
                    }
                }
                break;
            }

            // 背包已有道具：直接用 itemList 的 id，不再兑换、不再覆盖
            JSONArray itemList = bag.optJSONArray("itemList");
            if (itemList != null) {
                for (int i = 0; i < itemList.length(); i++) {
                    JSONObject item = itemList.optJSONObject(i);
                    if (item == null || !ITEM_CODE.equals(item.optString("itemCode"))) {
                        continue;
                    }
                    int owned = item.optInt("count", 0);
                    if (owned < 1) {
                        continue;
                    }
                    String id = item.optString("id", "");
                    if (id.isEmpty()) {
                        id = item.optString("outerInstanceId", "");
                    }
                    if (id.isEmpty()) {
                        // 道具确实已在背包，只是读不到实例标识：绝不能继续兑换，否则每次白扣 600g
                        Log.i(TAG, "bag item: " + item);
                        fail("查背包", "背包已有道具但读不到实例标识，先停手避免重复兑换");
                        return -1;
                    }
                    Log.record("芭芭农场🎯突破[背包已有][" + item.optString("itemName", itemName) + "x"
                            + owned + "]");
                    String itemResp = queryItem(ITEM_CODE, id);
                    dump("queryItem.bag.resp", itemResp);
                    return attempt(id, ITEM_TIMES);
                }
            }

            if (benefitCode.isEmpty()) {
                fail("查商店", "没有「" + ITEM_NAME + "」这一项");
                return -1;
            }

            Log.record("芭芭农场🎯突破[背包无" + itemName + "][开始兑换][预计" + cost + "g]");
            String issueResp = exchangeItem(strategyCode, benefitCode);
            dump("issue.resp", issueResp);
            if (issueResp == null) {
                fail("兑换道具", "请求无返回");
                return -1;
            }
            JSONObject rawIssue = new JSONObject(issueResp);
            JSONObject issued = unpack(rawIssue);
            String outerId = issued != null ? issued.optString("outerInstanceId", "") : "";
            // 兑换成功只认 outerInstanceId：失败时肥料没扣、道具没进包
            if (outerId.isEmpty()) {
                String msg = rawIssue.optString("message", "");
                if (msg.isEmpty() && issued != null) {
                    msg = issued.optString("message", "");
                }
                if (msg.isEmpty()) {
                    JSONArray ret = rawIssue.optJSONArray("ret");
                    msg = ret != null && ret.length() > 0 ? ret.optString(0, "") : "";
                }
                fail("兑换道具", msg + "，未扣肥料");
                return -1;
            }
            Log.record("芭芭农场🎯突破[兑换" + itemName + "][成功][消耗" + cost + "g]");

            // 确认实例：施肥仍用 outerId，queryItem 只作确认
            String itemResp = queryItem(ITEM_CODE, outerId);
            dump("queryItem.issue.resp", itemResp);
            Log.i(TAG, "outerId=len:" + outerId.length() + " asac=常量len:" + WATERING_ASAC.length()
                    + " ttid=len:" + TAOBAO_TTID.length());
            TimeUtil.sleep(new Random().nextInt(1000) + 2000);
            return attempt(outerId, ITEM_TIMES);
        } catch (Throwable t) {
            Log.i(TAG, "breakthrough219 err:");
            Log.printStackTrace(TAG, t);
            fail("主流程", String.valueOf(t.getMessage()));
            return -1;
        }
    }

    /**
     * 一次道具施肥。带对 ttid / asac 后一次 waterTimes=20 即成功。
     *
     * @return &gt;0 watering 已成功执行、道具已消耗；-1 请求失败/被拦、道具未消耗
     */
    private static int attempt(String itemId, int times) {
        try {
            if (itemId == null || itemId.isEmpty()) {
                fail("道具施肥", "道具实例为空");
                return -1;
            }
            String resp = useItemWatering(itemId, times);
            dump("watering.resp times=" + times, resp);
            if (resp == null) {
                fail("道具施肥", "请求无返回");
                return -1;
            }
            JSONObject jo = new JSONObject(resp);
            JSONArray ret = jo.optJSONArray("ret");
            if (ret != null && ret.length() > 0) {
                String first = ret.optString(0, "");
                if (!first.startsWith("SUCCESS")) {
                    fail("道具施肥", first);
                    if (isOverMaxError(first)) {
                        Log.farm("芭芭农场⚠️突破[仍被一键上限拦][检查asac/ttid]");
                    }
                    return -1;
                }
            }
            String desc = jo.optString("resultDesc", "");
            if (isOverMaxError(desc)) {
                fail("道具施肥", desc);
                Log.farm("芭芭农场⚠️突破[仍被一键上限拦][检查asac/ttid]");
                return -1;
            }
            // 走到这里说明 watering 已被服务端接受并执行：600g 兑换 + 12000g 施肥已实扣。
            // 无论回包是否带得动 statistics，都必须返回正数让调用方落当日标记，
            // 否则下一轮 leftTimes<=1 会重复兑换、重复扣 12600g。
            int count = parseDailyCount(jo);
            if (count > 0) {
                Log.record("芭芭农场🎯突破[道具施肥" + times + "次]#计数[" + count + "]");
                return count;
            }
            Log.record("芭芭农场🎯突破[道具施肥已执行][回包无次数]");
            return 1;
        } catch (Throwable t) {
            Log.i(TAG, "attempt err:");
            Log.printStackTrace(TAG, t);
            fail("道具施肥", String.valueOf(t.getMessage()));
            return -1;
        }
    }

    /** 读 {@code statistics.dailyAppWateringCount}，顺手把施肥进度基准同步到最新 */
    private static int parseDailyCount(JSONObject jo) {
        try {
            JSONObject payload = unpack(jo);
            if (payload == null) {
                return -1;
            }
            JSONObject stage = payload.optJSONObject("currentStage");
            if (stage != null) {
                int totalValue = stage.optInt("totalValue", AntOrchard.getFertilizerProgress());
                AntOrchard.setFertilizerProgress(Math.max(AntOrchard.getFertilizerProgress(), totalValue));
            }
            JSONObject statistics = payload.optJSONObject("statistics");
            if (statistics == null) {
                // 部分形态把业务数据放在 taobaoData 字符串里
                String td = payload.optString("taobaoData", "");
                if (!td.isEmpty()) {
                    JSONObject inner = new JSONObject(td);
                    statistics = inner.optJSONObject("statistics");
                }
            }
            return statistics == null ? -1 : statistics.optInt("dailyAppWateringCount", -1);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 精确识别「一次性施肥次数超限」，避免把「今日已达上限」误判成可重试 */
    private static boolean isOverMaxError(String s) {
        return s != null && (s.contains("OverMaxWaterCount") || s.contains("超过一键施肥最大次数"));
    }

    /** 失败日志：一句说清卡在哪一步、为什么 */
    private static void fail(String step, String reason) {
        Log.farm("芭芭农场⚠️突破失败[" + step + "][" + (reason == null || reason.isEmpty() ? "无返回内容" : reason) + "]");
    }
}
