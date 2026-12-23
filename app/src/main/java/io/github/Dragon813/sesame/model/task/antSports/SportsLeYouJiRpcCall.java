package io.github.Dragon813.sesame.model.task.antSports;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.Dragon813.sesame.mtop.AlisportsMtop;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.StringUtil;

/**
 * 体育乐游记(alisports「dog」活动) MTOP 接口封装。
 *
 * <p>这类接口走宿主 MtopService 直调(alisports 体系), 不属于支付宝 ApplicationHook RPC,
 * 因此单独成类, 不并入 {@link AntSportsRpcCall}。
 */
public final class SportsLeYouJiRpcCall {

    private SportsLeYouJiRpcCall() {
    }

    private static final String LOG_TAG = "SportsLeYouJiRpcCall";
    private static final String LE_YOU_JI_VERSION = "1.0";

    /** 抓包实测渠道号(请求 extendData.chn) */
    public static final String LE_YOU_JI_CHN = "alipay.zfbsy.gg";
    /** 抓包实测活动任务中心 id(getTaskModuleInfo 参数) */
    public static final String LE_YOU_JI_TASK_ACTIVITY_ID = "13278";
    /** 乐游记连签活动 id(index 的 extraData.signActivityId) */
    public static final String LE_YOU_JI_SIGN_ACTIVITY_ID = "215";

    private static final String LE_YOU_JI_API_PAGEROUTE = "mtop.alisports.play.common.pageroute";
    private static final String LE_YOU_JI_API_PLAY_STATE = "mtop.alisports.play.dog.common.obtainPlayState";
    private static final String LE_YOU_JI_API_INDEX = "mtop.alisports.play.dog.common.index";
    private static final String LE_YOU_JI_API_FORWARD = "mtop.alisports.play.dog.common.forward";
    private static final String LE_YOU_JI_API_REFRESH_POINTS = "mtop.alisports.play.dog.common.refreshPoints";
    private static final String LE_YOU_JI_API_SIGN = "mtop.alisports.play.dog.common.sign";
    private static final String LE_YOU_JI_API_SIGN_PITS = "mtop.alisports.messi.sign.getUserSignPits";
    private static final String LE_YOU_JI_API_SIGN_DO = "mtop.alisports.messi.sign.sign";
    private static final String LE_YOU_JI_API_LIST_RECORD = "mtop.alisports.play.dog.common.listplayingrecord";
    private static final String LE_YOU_JI_API_CHANGE_RECORD = "mtop.alisports.play.dog.common.changeplayingrecord";
    private static final String LE_YOU_JI_API_TASK_MODULE = "mtop.alisports.messi.taskcenter.getTaskModuleInfo";
    private static final String LE_YOU_JI_API_TASK_PRE_DONE = "mtop.alisports.messi.taskcenter.preDone";
    private static final String LE_YOU_JI_API_TASK_DONE = "mtop.alisports.activity.taskcenter.done";
    private static final String LE_YOU_JI_API_MINI_APP_INDEX_VISIT = "mtop.alisports.activity.quest.quest.miniAppIndexVisit";
    private static final String LE_YOU_JI_API_TASK_DETAIL = "mtop.alisports.messi.taskcenter.queryUserTaskDetail";
    private static final String LE_YOU_JI_API_ITEM_CLICK = "mtop.alisports.messi.taskcenter.itemclick";
    private static final String LE_YOU_JI_API_GOODS_AD = "mtop.alisports.club.goodsad.getAds";
    private static final String LE_YOU_JI_API_GOODS_AD_CLICK = "mtop.alisports.club.goodsad.report.click";
    private static final String LE_YOU_JI_API_CLAIM_TASK = "mtop.alisports.messi.taskcenter.grant";
    private static final String LE_YOU_JI_API_CLAM_SIGN_INFO = "mtop.alisports.play.clam.signInfo";
    private static final String LE_YOU_JI_API_CLAM_SIGN = "mtop.alisports.play.clam.sign";
    private static final String LE_YOU_JI_API_CLAM_OPEN = "mtop.alisports.play.clam.autoopen";
    private static final String LE_YOU_JI_API_MINING_INDEX = "mtop.alisports.play.mining.index";
    private static final String LE_YOU_JI_API_MINING_SIGN = "mtop.alisports.play.mining.sign";
    private static final String LE_YOU_JI_API_MINING_REALTIME = "mtop.alisports.play.mining.realtimeinfo";
    private static final String LE_YOU_JI_API_SCRATCH_INDEX = "mtop.alisports.play.scratch.index";

    /** 进入活动页(判定 routeRedirectType, 兼作活动可用性探测)。 */
    public static AlisportsMtop.Result leYouJiPageroute() {
        try {
            JSONObject extra = new JSONObject();
            extra.put("chn", LE_YOU_JI_CHN);
            extra.put("version", LE_YOU_JI_VERSION);
            extra.put("entranceFlag", true);
            JSONObject data = new JSONObject();
            data.put("extraData", extra.toString());
            return AlisportsMtop.send(LE_YOU_JI_API_PAGEROUTE, LE_YOU_JI_VERSION, data.toString(), false, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiPageroute err: " + t);
            return null;
        }
    }

    /** 活动状态: 返回 PLAYING 才能前进。 */
    public static AlisportsMtop.Result leYouJiPlayState() {
        return AlisportsMtop.send(LE_YOU_JI_API_PLAY_STATE, LE_YOU_JI_VERSION, "{}", false, true);
    }

    /** 活动首页: 当前城市/记录/节点状态、体力余额(points)与单次消耗。 */
    public static AlisportsMtop.Result leYouJiIndex() {
        try {
            JSONObject extend = new JSONObject();
            extend.put("exposureNum", 0);
            extend.put("chn", LE_YOU_JI_CHN);
            extend.put("dogVersion", "3.0");
            JSONObject data = new JSONObject();
            data.put("extendData", extend.toString());
            return AlisportsMtop.send(LE_YOU_JI_API_INDEX, LE_YOU_JI_VERSION, data.toString(), false, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiIndex err: " + t);
            return null;
        }
    }

    /** 刷新/结算体力。 */
    public static AlisportsMtop.Result leYouJiRefreshPoints() {
        return AlisportsMtop.send(LE_YOU_JI_API_REFRESH_POINTS, LE_YOU_JI_VERSION, "{}", true, true);
    }

    /** 每日签到领体力。 */
    public static AlisportsMtop.Result leYouJiSign() {
        return AlisportsMtop.send(LE_YOU_JI_API_SIGN, LE_YOU_JI_VERSION,
                "{\"extendData\":\"{\\\"chn\\\":\\\"\\\"}\"}", false, true);
    }

    /** 连签组件-查签位。 */
    public static AlisportsMtop.Result leYouJiSignPits(String activityId) {
        try {
            JSONObject data = new JSONObject();
            data.put("activityId", activityId);
            return AlisportsMtop.send(LE_YOU_JI_API_SIGN_PITS, LE_YOU_JI_VERSION, data.toString(), false, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiSignPits err: " + t);
            return null;
        }
    }

    /** 连签组件-执行签到。 */
    public static AlisportsMtop.Result leYouJiDoSign(int activityId, int periodId) {
        try {
            JSONObject data = new JSONObject();
            data.put("activityId", activityId);
            data.put("periodId", periodId);
            return AlisportsMtop.send(LE_YOU_JI_API_SIGN_DO, LE_YOU_JI_VERSION, data.toString(), false, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiDoSign err: " + t);
            return null;
        }
    }

    /** 前进一次。 */
    public static AlisportsMtop.Result leYouJiForward(String playingKey) {
        try {
            JSONObject extend = new JSONObject();
            extend.put("chn", LE_YOU_JI_CHN);
            extend.put("dogVersion", "3.1");
            extend.put("exposureNum", JSONObject.NULL);
            JSONObject data = new JSONObject();
            data.put("extendData", extend.toString());
            data.put("playingKey", playingKey == null ? "" : playingKey);
            return AlisportsMtop.send(LE_YOU_JI_API_FORWARD, LE_YOU_JI_VERSION, data.toString(), true, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiForward err: " + t);
            return null;
        }
    }

    /** 我参与过的城市游玩记录。 */
    public static AlisportsMtop.Result leYouJiListRecords() {
        return AlisportsMtop.send(LE_YOU_JI_API_LIST_RECORD, LE_YOU_JI_VERSION, "{}", false, true);
    }

    /** 切换当前游玩记录(城市)。 */
    public static AlisportsMtop.Result leYouJiChangeRecord(String playingRecordId) {
        try {
            JSONObject data = new JSONObject();
            data.put("playingRecordId", recordIdValue(playingRecordId));
            return AlisportsMtop.send(LE_YOU_JI_API_CHANGE_RECORD, LE_YOU_JI_VERSION, data.toString(), false, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiChangeRecord err: " + t);
            return null;
        }
    }

    /** 活动任务中心。 */
    public static AlisportsMtop.Result leYouJiTaskModuleInfo() {
        try {
            JSONObject data = new JSONObject();
            data.put("taskActivityId", LE_YOU_JI_TASK_ACTIVITY_ID);
            return AlisportsMtop.send(LE_YOU_JI_API_TASK_MODULE, LE_YOU_JI_VERSION, data.toString(), false, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiTaskModuleInfo err: " + t);
            return null;
        }
    }

    /** 带 backwardTaskId 拉任务中心, 给服务端打「正在做这条任务」的归因标记。 */
    public static AlisportsMtop.Result leYouJiTaskModuleInfoBackward(String taskId) {
        try {
            JSONObject ep = new JSONObject();
            ep.put("backwardTaskId", taskId == null ? "" : taskId);
            ep.put("lbsAuthStatus", 0);
            JSONObject data = new JSONObject();
            data.put("extendParams", ep.toString());
            data.put("taskActivityId", LE_YOU_JI_TASK_ACTIVITY_ID);
            return AlisportsMtop.send(LE_YOU_JI_API_TASK_MODULE, LE_YOU_JI_VERSION, data.toString(), true, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiTaskModuleInfoBackward err: " + t);
            return null;
        }
    }

    /** 上报「开始做任务」。 */
    public static AlisportsMtop.Result leYouJiPreDoneTask(String taskId) {
        try {
            JSONObject ep = new JSONObject();
            ep.put("chn", LE_YOU_JI_CHN);
            ep.put("dis-point", "a21bke.alipay_zfbsy_gg.0.0");
            JSONObject data = new JSONObject();
            data.put("taskId", taskId == null ? "" : taskId);
            data.put("extendParams", ep.toString());
            return AlisportsMtop.send(LE_YOU_JI_API_TASK_PRE_DONE, LE_YOU_JI_VERSION, data.toString(), true, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiPreDoneTask err: " + t);
            return null;
        }
    }

    /** 按宿主真实姿势上报「任务完成」(dis-point 必须是 tasklist.<taskId>)。 */
    public static AlisportsMtop.Result leYouJiDoneTaskWithSpm(String taskId) {
        try {
            JSONObject ep = new JSONObject();
            ep.put("chn", LE_YOU_JI_CHN);
            ep.put("dis-point", "a21i0.28763914.tasklist." + taskId);
            JSONObject data = new JSONObject();
            data.put("extendParams", ep.toString());
            data.put("taskId", Long.parseLong(taskId.trim()));
            return AlisportsMtop.send(LE_YOU_JI_API_TASK_DONE, LE_YOU_JI_VERSION, data.toString(), true, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiDoneTaskWithSpm err: " + t);
            return null;
        }
    }

    /** 「从支付宝首页回来」任务静默完成。 */
    public static AlisportsMtop.Result leYouJiMiniAppIndexVisit() {
        try {
            JSONObject ep = new JSONObject();
            ep.put("fromChannel", LE_YOU_JI_CHN);
            JSONObject data = new JSONObject();
            data.put("extendParams", ep.toString());
            return AlisportsMtop.send(LE_YOU_JI_API_MINI_APP_INDEX_VISIT, LE_YOU_JI_VERSION, data.toString(), true, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiMiniAppIndexVisit err: " + t);
            return null;
        }
    }

    /** 静默打开任务详情(照抄宿主点任务卡时页面自己发的 queryUserTaskDetail)。 */
    public static AlisportsMtop.Result leYouJiQueryUserTaskDetail(String taskId) {
        try {
            JSONObject ep = new JSONObject();
            ep.put("chn", LE_YOU_JI_CHN);
            ep.put("dis-point", "a21i0.28763914.tasklist." + (taskId == null ? "" : taskId));
            JSONObject data = new JSONObject();
            data.put("extendParams", ep.toString());
            data.put("taskId", taskId == null ? "" : taskId);
            return AlisportsMtop.send(LE_YOU_JI_API_TASK_DETAIL, LE_YOU_JI_VERSION,
                    data.toString(), true, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiQueryUserTaskDetail err: " + t);
            return null;
        }
    }

    /** 点商品上报。 */
    public static AlisportsMtop.Result leYouJiItemClickTask(String taskId, String itemId, String itemType) {
        try {
            JSONObject ep = new JSONObject();
            ep.put("chn", LE_YOU_JI_CHN);
            ep.put("dis-point", "a21i0.28763914.tasklist." + taskId);
            JSONObject data = new JSONObject();
            data.put("extendParams", ep.toString());
            data.put("itemId", itemId == null ? "" : itemId);
            data.put("itemType", StringUtil.isEmpty(itemType) ? "CPS" : itemType);
            data.put("taskId", Long.parseLong(taskId.trim()));
            return AlisportsMtop.send(LE_YOU_JI_API_ITEM_CLICK, LE_YOU_JI_VERSION, data.toString(), true, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiItemClickTask err: " + t);
            return null;
        }
    }

    /** 拉购物车商品列表, 返回 getAds 的 data。 */
    public static JSONObject leYouJiGoodsAd() {
        try {
            JSONObject data = new JSONObject();
            data.put("apiVersion", LE_YOU_JI_VERSION);
            data.put("deviceOs", "android");
            data.put("moduleId", 505);
            data.put("pageNo", 1);
            data.put("pageSize", 10);
            data.put("spm", "a21i0.47045326");
            data.put("tabId", "");
            AlisportsMtop.Result r = AlisportsMtop.send(LE_YOU_JI_API_GOODS_AD, LE_YOU_JI_VERSION,
                    data.toString(), false, true);
            return r == null || !r.ok || r.data == null ? new JSONObject() : r.data;
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiGoodsAd err: " + t);
            return new JSONObject();
        }
    }

    /** 购物车商品点击埋点(itemclick 生效的前置)。 */
    public static AlisportsMtop.Result leYouJiGoodsAdReportClick(String taskId, JSONObject item,
                                                                String moduleId, String tabId,
                                                                String spm, int goodsFallIdx) {
        try {
            JSONObject re = item == null ? null : item.optJSONObject("reportExt");
            if (re == null) {
                re = new JSONObject();
            }
            JSONObject ext = new JSONObject();
            ext.put("catid", re.optString("catid", ""));
            ext.put("p_dp", re.optString("p_dp", ""));
            ext.put("p_ir", re.optString("p_ir", ""));
            ext.put("p_mp", re.optString("p_mp", ""));
            ext.put("p_tp", re.optString("p_tp", ""));
            ext.put("p_up", re.optString("p_up", ""));
            ext.put("p_ca", re.optString("p_ca", ""));
            ext.put("pict", re.optString("pict", ""));
            ext.put("pid", re.optString("pid", ""));
            ext.put("sig", re.optString("sig", ""));
            ext.put("module_id", "M_" + moduleId);
            ext.put("tab_id", "T_" + tabId);
            ext.put("version", "0.1.23");
            long now = System.currentTimeMillis();
            ext.put("req_session_id", now);
            ext.put("tab_session_id", now);
            ext.put("taskId", taskId);
            ext.put("taskType", "ITEM_CLICK_TASK");
            ext.put("kw_input_type", "");
            ext.put("keyword", "");
            ext.put("auto_clk_hide", true);
            ext.put("type", "CPS");
            ext.put("cna", cnaOf());
            ext.put("chn", LE_YOU_JI_CHN);
            ext.put("spm", "a21i0.28763914.tasklist." + taskId);

            JSONObject data = new JSONObject();
            data.put("ext", ext.toString());
            data.put("moduleId", Integer.parseInt(moduleId));
            data.put("spmId", spm + ".goods-fall." + goodsFallIdx);
            data.put("strItemId", item == null ? "" : item.optString("strItemId", ""));
            data.put("tabId", tabId);
            return AlisportsMtop.send(LE_YOU_JI_API_GOODS_AD_CLICK, LE_YOU_JI_VERSION,
                    data.toString(), true, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiGoodsAdReportClick err: " + t);
            return null;
        }
    }

    /** 领取已完成任务奖励。 */
    public static AlisportsMtop.Result leYouJiClaimTaskReward(String taskId) {
        try {
            JSONObject data = new JSONObject();
            data.put("taskId", taskId == null ? "" : taskId);
            return AlisportsMtop.send(LE_YOU_JI_API_CLAIM_TASK, LE_YOU_JI_VERSION, data.toString(), true, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiClaimTaskReward err: " + t);
            return null;
        }
    }

    public static AlisportsMtop.Result leYouJiClamSignInfo() {
        return leYouJiChnCall(LE_YOU_JI_API_CLAM_SIGN_INFO);
    }

    public static AlisportsMtop.Result leYouJiClamSign() {
        return leYouJiChnCall(LE_YOU_JI_API_CLAM_SIGN);
    }

    public static AlisportsMtop.Result leYouJiClamAutoOpen() {
        return leYouJiChnCall(LE_YOU_JI_API_CLAM_OPEN);
    }

    public static AlisportsMtop.Result leYouJiMiningIndex() {
        return AlisportsMtop.send(LE_YOU_JI_API_MINING_INDEX, LE_YOU_JI_VERSION, "{}", false, true);
    }

    public static AlisportsMtop.Result leYouJiMiningSign() {
        return AlisportsMtop.send(LE_YOU_JI_API_MINING_SIGN, LE_YOU_JI_VERSION, "{}", false, true);
    }

    public static AlisportsMtop.Result leYouJiMiningRealtime() {
        return AlisportsMtop.send(LE_YOU_JI_API_MINING_REALTIME, LE_YOU_JI_VERSION, "{}", false, true);
    }

    public static AlisportsMtop.Result leYouJiScratchIndex() {
        return leYouJiChnCall(LE_YOU_JI_API_SCRATCH_INDEX);
    }

    private static AlisportsMtop.Result leYouJiChnCall(String api) {
        try {
            JSONObject data = new JSONObject();
            data.put("chn", LE_YOU_JI_CHN);
            return AlisportsMtop.send(api, LE_YOU_JI_VERSION, data.toString(), false, true);
        } catch (Throwable t) {
            Log.error(LOG_TAG, "leYouJiChnCall err: " + t);
            return null;
        }
    }

    /** playingRecordId 抓包是数值, 能转数值就按数值发。 */
    private static Object recordIdValue(String id) {
        if (StringUtil.isEmpty(id)) {
            return "";
        }
        try {
            return Long.parseLong(id.trim());
        } catch (Throwable ignore) {
            return id;
        }
    }

    /** 从支付宝 Cookie 里取 cna(埋点设备指纹)。 */
    private static String cnaOf() {
        try {
            String ck = android.webkit.CookieManager.getInstance().getCookie("https://www.alipay.com");
            if (ck != null) {
                for (String part : ck.split(";")) {
                    String[] kv = part.trim().split("=", 2);
                    if (kv.length == 2 && "cna".equals(kv[0].trim())) {
                        return kv[1].trim();
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return "";
    }

    /** 领奖返回里实际到手的体力(grantResult.pointNum), 解析不到返回 -1。 */
    public static int leYouJiClaimedPoints(AlisportsMtop.Result result) {
        JSONObject grant = grantResultOf(result);
        return grant == null ? -1 : leYouJiToInt(grant.optString("pointNum"), -1);
    }

    /** 领奖返回里实际到手的卡币(grantResult.kabiNum), 解析不到返回 -1。 */
    public static int leYouJiClaimedKabi(AlisportsMtop.Result result) {
        JSONObject grant = grantResultOf(result);
        return grant == null ? -1 : leYouJiToInt(grant.optString("kabiNum"), -1);
    }

    private static JSONObject grantResultOf(AlisportsMtop.Result result) {
        if (result == null || !result.ok) {
            return null;
        }
        JSONObject body = result.body();
        return body == null ? null : body.optJSONObject("grantResult");
    }

    /** 失败的返回其实是「该任务已领过」——属于可忽略的幂等结果。 */
    public static boolean leYouJiIsAlreadyClaimed(AlisportsMtop.Result result) {
        if (result == null || result.ok) {
            return false;
        }
        String s = (result.retText + " " + result.retCode + " " + result.failReason).toUpperCase(Locale.ROOT);
        return s.contains("已领取") || s.contains("HAVE_RECEIVE") || s.contains("HAS_RECEIVE")
                || s.contains("HASRECEIVE") || s.contains("ALREADY_RECEIVE") || s.contains("REPEAT")
                || s.contains("NO_GRANT_BENEFIT") || s.contains("不存在待发放奖励");
    }

    /** 任务中心的单条任务。 */
    public static final class LeYouJiTask {

        public final String taskId;
        public final String type;
        public final String title;
        public final String status;
        public final int reward;
        public final int finishCount;
        public final int goalFinishCount;
        public final int browseTime;
        public final boolean online;
        public final String rawData;
        /** 「去完成」按钮的真实跳转地址(notFinishLink, 空则取 finishLink)。 */
        public final String jumpLink;

        LeYouJiTask(String taskId, String type, String title, String status, int reward, int finishCount,
                    int goalFinishCount, int browseTime, boolean online, String rawData, String jumpLink) {
            this.taskId = taskId;
            this.type = type;
            this.title = title;
            this.status = status;
            this.reward = reward;
            this.finishCount = finishCount;
            this.goalFinishCount = goalFinishCount;
            this.browseTime = browseTime;
            this.online = online;
            this.rawData = rawData == null ? "" : rawData;
            this.jumpLink = jumpLink == null ? "" : jumpLink;
        }

        /** 跳转地址: 优先任务自带的 notFinishLink/finishLink, 否则在 taskData 里找链接。 */
        public String jumpUrl() {
            if (!StringUtil.isEmpty(jumpLink)) {
                return jumpLink;
            }
            return jumpUrlOf(rawData);
        }

        /** 这条任务是否有可打开的落地页(旧版行为: 无落地页的任务不做静默模拟)。 */
        public boolean hasJumpTarget() {
            if ("ITEM_CLICK_TASK".equals(type)) {
                try {
                    JSONObject data = StringUtil.isEmpty(rawData) ? null : new JSONObject(rawData);
                    JSONArray shops = data == null ? null : data.optJSONArray("cartClickShops");
                    if (shops != null) {
                        for (int i = 0; i < shops.length(); i++) {
                            JSONObject shop = shops.optJSONObject(i);
                            if (shop != null && !StringUtil.isEmpty(shop.optString("shopUrl"))) {
                                return true;
                            }
                        }
                    }
                } catch (Throwable ignore) {
                }
                return false;
            }
            return !StringUtil.isEmpty(jumpUrl());
        }

        /** 任务目标是否已达(与领取无关)。 */
        public boolean done() {
            return goalFinishCount > 0 && finishCount >= goalFinishCount;
        }

        /** status=2 表示已完成并已领取。 */
        public boolean claimed() {
            return "2".equals(status);
        }

        /** 纯接口类任务: preDone 即可, 不跳页。 */
        public boolean autoCompletable() {
            if (!online || done() || claimed()) {
                return false;
            }
            return "BROWSE_PAGE".equals(type) || "LINK_CLICK".equals(type);
        }

        /** preDone 到 done 之间需要停留的毫秒数。 */
        public long browseWaitMs() {
            int seconds = browseTime > 0 ? browseTime : 3;
            return seconds * 1000L + 800L;
        }

        @Override
        public String toString() {
            return title + "[" + type + ", " + reward + "体力, 完成 " + finishCount + "/" + goalFinishCount
                    + ", status=" + status + ", 浏览=" + browseTime + "s]";
        }
    }

    /** 解析任务中心返回的任务列表(失败返回空表)。 */
    public static List<LeYouJiTask> leYouJiParseTasks(AlisportsMtop.Result result) {
        List<LeYouJiTask> list = new ArrayList<>();
        if (result == null || !result.ok) {
            return list;
        }
        JSONObject body = result.body();
        JSONArray groups = body == null ? null : body.optJSONArray("groups");
        if (groups == null) {
            return list;
        }
        for (int i = 0; i < groups.length(); i++) {
            JSONObject group = groups.optJSONObject(i);
            JSONArray tasks = group == null ? null : group.optJSONArray("tasks");
            if (tasks == null) {
                continue;
            }
            for (int j = 0; j < tasks.length(); j++) {
                JSONObject task = tasks.optJSONObject(j);
                if (task == null) {
                    continue;
                }
                String id = task.optString("taskId");
                if (StringUtil.isEmpty(id)) {
                    continue;
                }
                JSONObject taskData = task.optJSONObject("taskData");
                int browseTime = taskData == null ? 0 : leYouJiToInt(taskData.optString("browseTime"), 0);
                String notFinishLink = task.optString("notFinishLink");
                String finishLink = task.optString("finishLink");
                list.add(new LeYouJiTask(id, task.optString("taskType"), task.optString("taskMainHead"),
                        task.optString("status"), leYouJiRewardOf(task.optString("subAddInfo")),
                        leYouJiToInt(task.optString("finishCount"), 0),
                        leYouJiToInt(task.optString("goalFinishCount"), 0), browseTime,
                        "1".equals(task.optString("taskOnlineStatus")),
                        taskData == null ? "" : taskData.toString(),
                        StringUtil.isEmpty(notFinishLink) ? finishLink : notFinishLink));
            }
        }
        return list;
    }

    /** 今日已完成的任务数。 */
    public static int leYouJiFinishedToday(AlisportsMtop.Result result) {
        if (result == null || !result.ok) {
            return -1;
        }
        JSONObject body = result.body();
        return body == null ? -1 : leYouJiToInt(body.optString("taskFinishedCountToday"), -1);
    }

    /** 从 "3000体力" 这类文案里抠出体力数。 */
    private static int leYouJiRewardOf(String subAddInfo) {
        if (StringUtil.isEmpty(subAddInfo)) {
            return 0;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < subAddInfo.length(); i++) {
            char c = subAddInfo.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            } else if (sb.length() > 0) {
                break;
            }
        }
        return leYouJiToInt(sb.toString(), 0);
    }

    private static int leYouJiToInt(String text, int def) {
        if (StringUtil.isEmpty(text)) {
            return def;
        }
        try {
            return Integer.parseInt(text.trim());
        } catch (Throwable ignore) {
            return def;
        }
    }

    /** 在 taskData 里找跳转地址(字段名不统一, 扫一遍值)。 */
    private static String jumpUrlOf(String raw) {
        if (StringUtil.isEmpty(raw)) {
            return "";
        }
        try {
            JSONObject data = new JSONObject(raw);
            java.util.Iterator<String> it = data.keys();
            while (it.hasNext()) {
                String key = it.next();
                String v = data.optString(key);
                if (looksLikeUrl(v)) {
                    return v;
                }
            }
        } catch (Throwable ignore) {
        }
        return "";
    }

    private static boolean looksLikeUrl(String v) {
        if (StringUtil.isEmpty(v) || v.length() < 10) {
            return false;
        }
        String s = v.trim().toLowerCase(Locale.ROOT);
        return s.startsWith("http://") || s.startsWith("https://") || s.startsWith("alipays://");
    }
}
