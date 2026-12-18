package io.github.Dragon813.sesame.model.task.antOrchard;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.util.RandomUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

public class AntOrchardRpcCall {

    public static final String VERSION = "20250812.01";

    public static String orchardIndex() {
        return ApplicationHook.requestString("com.alipay.antfarm.orchardIndex", "[{\"inHomepage\":\"true\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String mowGrassInfo() {
        return ApplicationHook.requestString("com.alipay.antorchard.mowGrassInfo", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"showRanking\":true,\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String batchHireAnimalRecommend(String orchardUserId) {
        return ApplicationHook.requestString("com.alipay.antorchard.batchHireAnimalRecommend", "[{\"orchardUserId\":\"" + orchardUserId + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"sceneType\":\"weed\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String batchHireAnimal(List<String> recommendGroupList) {
        return ApplicationHook.requestString("com.alipay.antorchard.batchHireAnimal", "[{\"recommendGroupList\":[" + String.join(",", recommendGroupList) + "],\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"sceneType\":\"weed\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String extraInfoGet() {
        return ApplicationHook.requestString("com.alipay.antorchard.extraInfoGet", "[{\"from\":\"entry\",\"requestType\":\"NORMAL\",\"sceneCode\":\"FUGUO\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String lazyIndex() {
        return ApplicationHook.requestString("com.alipay.antorchard.orchardLazyIndex", "[{\"appMode\":\"normal\",\"canAddHome\":true,\"currentPlantScene\":\"main\",\"diversionSource\":\"DEFAULT\",\"hasWaitExchange\":true,\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcollect__chsub_my-recentlyUsed\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String extraInfoSet() {
        return ApplicationHook.requestString("com.alipay.antorchard.extraInfoSet", "[{\"bizCode\":\"fertilizerPacket\",\"bizParam\":{\"action\":\"queryCollectFertilizerPacket\"},\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    /**
     * 查询子场景活动（WISH / CAMP_TAKEOVER / BATTLE_V2 共用同一接口）
     * 客户端实际请求即带 appMode/inHomePage，返回内容由 activityType 列表决定
     */
    public static String querySubplotsActivity() {
        return ApplicationHook.requestString("com.alipay.antorchard.querySubplotsActivity", "[{\"activityType\":[\"WISH\",\"BATTLE\",\"BATTLE_V2\",\"HELP_FARMER\",\"DEFOLIATION\",\"CAMP_TAKEOVER\"],\"appMode\":\"normal\",\"inHomePage\":false,\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcollect__chsub_my-recentlyUsed\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String triggerSubplotsActivity(String activityId, String activityType, String optionKey) {
        return ApplicationHook.requestString("com.alipay.antorchard.triggerSubplotsActivity", "[{\"activityId\":\"" + activityId + "\",\"activityType\":\"" + activityType + "\",\"optionKey\":\"" + optionKey + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\"," + "\"source" + "\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String receiveOrchardRights(String activityId, String activityType) {
        return ApplicationHook.requestString("com.alipay.antorchard.receiveOrchardRights", "[{\"activityId\":\"" + activityId + "\",\"activityType\":\"" + activityType + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    /* 七日礼包 */
    public static String drawLottery() {
        return ApplicationHook.requestString("com.alipay.antorchard.drawLottery", "[{\"lotteryScene\":\"receiveLotteryPlus\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String orchardSyncIndex() {
        return ApplicationHook.requestString("com.alipay.antorchard.orchardSyncIndex", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"syncIndexTypes\":\"QUERY_MAIN_ACCOUNT_INFO\",\"version\":\"" + VERSION + "\"}]");
    }

    // 主要修复：统一方法签名，只保留一个orchardSpreadManure方法
    // plantScene 决定给哪个场景施肥（main 主场景 / yeb 余额宝场景），服务端按该参数区分场景
    public static String orchardSpreadManure(String plantScene, Boolean useBatchSpread, String wua) {
        String scene = (plantScene == null || plantScene.isEmpty()) ? "main" : plantScene;
        // 修复：正确格式化布尔值
        String useBatchSpreadStr = Boolean.TRUE.equals(useBatchSpread) ? "true" : "false";
        return ApplicationHook.requestString("com.alipay.antfarm.orchardSpreadManure", "[{\"plantScene\":\"" + scene + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"useBatchSpread\":" + useBatchSpreadStr + ",\"version\":\"" + VERSION + "\",\"wua\":\"" + (wua != null ? wua : "") + "\"}]");
    }

    public static String receiveTaskAward(String sceneCode, String taskType) {
        return ApplicationHook.requestString("com.alipay.antiep.receiveTaskAward", "[{\"ignoreLimit\":false,\"requestType\":\"NORMAL\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"ch_appcenter__chsub_9patch\",\"taskType\":\"" + taskType + "\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String orchardListTask() {
        return ApplicationHook.requestString("com.alipay.antfarm.orchardListTask", "[{\"plantHiddenMMC\":\"false\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    /* ============ 农场·庄园互通美食 ============ */

    /**
     * 互助美食：用庄园气泡专属 source 拉取任务状态，
     * 只有这个 source 下发的回包里才会带 rightsSendTask。
     */
    public static String orchardLazyIndexForCuisine() {
        return ApplicationHook.requestString("com.alipay.antorchard.orchardLazyIndex",
                "[{\"appMode\":\"normal\",\"canAddHome\":false,\"currentPlantScene\":\"main\","
                        + "\"diversionSource\":\"DEFAULT\",\"hasWaitExchange\":false,"
                        + "\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\","
                        + "\"source\":\"ZHUANGYUAN_QIPAO_GJSL\",\"version\":\"" + VERSION + "\"}]");
    }

    /** 互通美食任务专用施肥：单次、非批量，带设备指纹；与普通施肥的 source 区分开。 */
    public static String spreadManureForCuisine(String wua) {
        String wuaField = (wua == null || wua.isEmpty()) ? "" : ",\"wua\":\"" + wua + "\"";
        return ApplicationHook.requestString("com.alipay.antfarm.orchardSpreadManure",
                "[{\"plantScene\":\"main\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\","
                        + "\"source\":\"ZHUANGYUAN_QIPAO_GJSL\",\"useBatchSpread\":false,"
                        + "\"version\":\"" + VERSION + "\"" + wuaField + "}]");
    }

    public static String orchardSign() {
        return ApplicationHook.requestString("com.alipay.antfarm.orchardSign", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"signScene\":\"ANTFARM_ORCHARD_SIGN_V2\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String finishTask(String sceneCode, String taskType) {
        String userId = UserIdMap.getCurrentUid();
        String args = "[{\"outBizNo\":\"" + userId + System.currentTimeMillis() + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"ANTFARM_ORCHARD\",\"taskType\":\"" + taskType + "\",\"userId\":\"" + userId + "\",\"version\":\"" + VERSION + "\"}]";
        return ApplicationHook.requestString("com.alipay.antiep.finishTask", args);
    }

    public static String triggerTbTask(String taskId, String taskPlantType) {
        return ApplicationHook.requestString("com.alipay.antfarm.triggerTbTask", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"taskId\":\"" + taskId + "\",\"taskPlantType\":\"" + taskPlantType + "\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String enterDrawActivityantorchard() {
        return ApplicationHook.requestString("com.alipay.antiepdrawprod.enterDrawActivityantorchard", "[{\"activityId\":\"\",\"context\":{\"appMode\":\"normal\"},\"requestType\":\"RPC\",\"sceneCode\":\"ANTORCHARD_DRAW_TIMES\",\"source\":\"antorchard\"}]");
    }

    public static String orchardDrawListTask() {
        return ApplicationHook.requestString("com.alipay.antieptask.listTaskantorchard", "[{\"extend\":{\"appMode\":\"normal\"},\"requestType\":\"RPC\",\"sceneCode\":\"ANTORCHARD_DRAW_TIMES_TASK\",\"source\":\"antorchard\"}]");
    }

    public static String receiveTaskAwardantorchard(String taskType, String taskSceneCode) {
        return ApplicationHook.requestString("com.alipay.antieptask.receiveTaskAwardantorchard", "[{\"ignoreLimit\":true,\"requestType\":\"RPC\",\"sceneCode\":\"" + taskSceneCode + "\",\"source\":\"antorchard\",\"taskType\":\"" + taskType + "\"}]");
    }

    public static String finishTaskantorchard(String taskType, String taskSceneCode) {
        String timestamp = String.valueOf(System.currentTimeMillis());
        String randomSuffix = java.util.UUID.randomUUID().toString().substring(0, 8);
        String outBizNo = taskType + "_" + timestamp + "_" + randomSuffix;
        return ApplicationHook.requestString("com.alipay.antieptask.finishTaskantorchard", "[{\"outBizNo\":\"" + outBizNo + "\",\"sceneCode\":\"" + taskSceneCode + "\",\"source\":\"antorchard\",\"taskType\":\"" + taskType + "\"}]");
    }

    public static String drawSyncantorchard(String activityId) {
        return ApplicationHook.requestString("com.alipay.antiepdrawprod.drawSyncantorchard", "[{\"activityId\":\"" + activityId + "\",\"context\":{\"appMode\":\"normal\"},\"requestType\":\"RPC\",\"sceneCode\":\"ANTORCHARD_DRAW_TIMES\",\"source\":\"backend\"}]");
    }

    public static String drawantorchard(String activityId, String userId) {
        return ApplicationHook.requestString("com.alipay.antiepdrawprod.drawantorchard", "[{\"activityId\":\"" + activityId + "\",\"requestType\":\"RPC\",\"sceneCode\":\"ANTORCHARD_DRAW_TIMES\",\"source\":\"antorchard\",\"userId\":\"" + userId + "\"}]");
    }

    public static String batchDrawantorchard(String activityId, int blance, String userId) {
        return ApplicationHook.requestString("com.alipay.antiepdrawprod.batchDrawantorchard", "[{\"activityId\":\"" + activityId + "\",\"requestType\":\"RPC\",\"sceneCode\":\"ANTORCHARD_DRAW_TIMES\",\"source\":\"antorchard\",\"times\":" + blance + ",\"userId\":\"" + userId + "\"}]");
    }

    /* 助农活动（云南昭通苹果等）：果树状态 lazyIndex 取 supportAgriInfo 标识，claimSupportAgriReward 领奖 */
    public static final String SUPPORT_AGRI_VERSION = "20261022.01";

    /**
     * 果树状态 lazyIndex（助农入口参数）：响应根级带 supportAgriInfo，
     * 活动不存在时该字段整个缺失（对比 11-30 日志确认），可据此判断活动是否存在。
     * 参数严格照搬抓包（source/version 与通用 lazyIndex 不同）。
     */
    public static String orchardLazyIndexForSupportAgri() {
        return ApplicationHook.requestString("com.alipay.antorchard.orchardLazyIndex", "[{\"appMode\":\"normal\",\"canAddHome\":true,\"currentPlantScene\":\"main\",\"diversionSource\":\"DEFAULT\",\"hasWaitExchange\":false,\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_commonapp\",\"version\":\"" + SUPPORT_AGRI_VERSION + "\"}]");
    }

    public static String claimSupportAgriReward(String periodId, String stageId) {
        return ApplicationHook.requestString("com.alipay.antorchard.claimSupportAgriReward", "[{\"periodId\":\"" + periodId + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_commonapp\",\"stageId\":\"" + stageId + "\",\"version\":\"" + SUPPORT_AGRI_VERSION + "\"}]");
    }

    /* 助农刮卡：sceneCode=ORCHARD_GOODS_DRAW（与现有 ANTORCHARD_DRAW_TIMES 抽抽乐不同，activityId 从活动返回动态读取） */
    public static String enterDrawActivityGoodsDraw(String activityId) {
        return ApplicationHook.requestString("com.alipay.antiepdrawprod.enterDrawActivityantorchard", "[{\"activityId\":\"" + activityId + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD_GOODS_DRAW\",\"source\":\"antorchard\",\"version\":\"" + SUPPORT_AGRI_VERSION + "\"}]");
    }

    public static String drawGoodsDraw(String activityId) {
        return ApplicationHook.requestString("com.alipay.antiepdrawprod.drawantorchard", "[{\"activityId\":\"" + activityId + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD_GOODS_DRAW\",\"source\":\"antorchard\",\"version\":\"" + SUPPORT_AGRI_VERSION + "\"}]");
    }

    public static String batchDrawGoodsDraw(String activityId, int times) {
        return ApplicationHook.requestString("com.alipay.antiepdrawprod.batchDrawantorchard", "[{\"activityId\":\"" + activityId + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD_GOODS_DRAW\",\"source\":\"antorchard\",\"times\":" + times + ",\"version\":\"" + SUPPORT_AGRI_VERSION + "\"}]");
    }

    public static String orchardSeedList() {
        return ApplicationHook.requestString("com.alipay.antfarm.orchardSeedList", "[{\"from\":\"SEED_LIST\",\"page\":0,\"pvuuid\":\"" + System.currentTimeMillis() + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcollect__chsub_my-recentlyUsed\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String orchardSelectSeed(String seedCode) {
        return ApplicationHook.requestString("com.alipay.antfarm.orchardSelectSeed", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"seedCode\":\"" + seedCode + "\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    /* 砸金蛋 */
    public static String queryGameCenter() {
        return ApplicationHook.requestString("com.alipay.antorchard.queryGameCenter", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String noticeGame(String appId) {
        return ApplicationHook.requestString("com.alipay.antorchard.noticeGame", "[{\"appId\":\"" + appId + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String submitUserAction(String gameId) {
        return ApplicationHook.requestString("com.alipay.gamecenteruprod.biz.rpc.v3.submitUserAction", "[{\"actionCode\":\"enterGame\",\"gameId\":\"" + gameId + "\",\"paladinxVersion\":\"2.0.13\",\"source\":\"gameFramework\"}]");
    }

    public static String submitUserPlayDurationAction(String gameAppId, String source) {
        return ApplicationHook.requestString("com.alipay.gamecenteruprod.biz.rpc.v3.submitUserPlayDurationAction", "[{\"gameAppId\":\"" + gameAppId + "\",\"playTime\":32,\"source\":\"" + source + "\",\"statisticTag\":\"\"}]");
    }

    public static String smashedGoldenEgg() {
        return ApplicationHook.requestString("com.alipay.antorchard.smashedGoldenEgg", "[{\"requestType\":\"NORMAL\",\"seneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    /* 助力好友 */
    public static String achieveBeShareP2P(String friendUserId) {
        String shareId = Base64.encodeToString((friendUserId + "-" + RandomUtil.getRandom(5) + "ANTFARM_ORCHARD_SHARE_P2P").getBytes(), Base64.NO_WRAP);
        String args = "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ANTFARM_ORCHARD_SHARE_P2P\",\"shareId\":\"" + shareId + "\",\"source\":\"share\"}]";
        return ApplicationHook.requestString("com.alipay.antiep.achieveBeShareP2P", args);
    }

    public static String switchPlantScene(String sceneName) {
        return ApplicationHook.requestString("com.alipay.antorchard.switchPlantScene", "[{\"plantScene\":\"" + sceneName + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ANTFARM_ORCHARD\"}]");
    }

    public static String choosePrize(String orderId) {
        return ApplicationHook.requestString("com.alipay.antfarmlite.choosePrize", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"sendOrderId\":\"" + orderId + "\",\"source\":\"ANTFARM_ORCHARD\"}]");
    }

    public static String yebPlantSceneRevenuePage() {
        return ApplicationHook.requestString("com.alipay.gamecenteruprod.biz.rpc.v3.yebPlantSceneRevenuePage", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ANTFARM_ORCHARD\"}]");
    }

    public static String triggerYebMoneyTree() {
        return ApplicationHook.requestString("com.alipay.yebbffweb.needle.yebHome.moneyTree.trigger", "[{\"sceneType\":\"default\",\"type\":\"trigger\"}]");
    }

    /**
     * 领取回访奖励（旧参数，保留兼容；实际领奖走 {@link #queryOrchardVisitAward()} 探测后按需领取）
     */
    public static String receiveOrchardVisitAward() {
        return ApplicationHook.requestString("com.alipay.antorchard.receiveOrchardVisitAward", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    /* ============ 回访奖励（组件入口 patch9Visit） ============ */

    /**
     * 回访奖励专用版本号：抓包原文 {@code version=20261022.01}，
     * 与老农场接口的 {@link #VERSION} 不同，服务端按期次校验，混用可能被判无效。
     */
    public static final String VISIT_AWARD_VERSION = "20261022.01";
    /** 抓包里固定的跳转来源与来源标识 */
    public static final String VISIT_AWARD_DIVERSION = "patch9Visit";
    public static final String VISIT_AWARD_SOURCE = "ch_appcenter__chsub_9patch";

    /**
     * 回访奖励-探测。页面只发这一条，<b>不带</b> {@code manualReceive}，
     * 回包给出 {@code canCollect / manureCount / needManualReceive}。
     */
    public static String queryOrchardVisitAward() {
        String requestData = "[{\"diversionSource\":\"" + VISIT_AWARD_DIVERSION
                + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"" + VISIT_AWARD_SOURCE
                + "\",\"version\":\"" + VISIT_AWARD_VERSION + "\"}]";
        return ApplicationHook.requestString("com.alipay.antorchard.receiveOrchardVisitAward", requestData);
    }

    /** 回访奖励-手动领取：仅当探测回包 {@code canCollect=true && needManualReceive=true} 时才发 */
    public static String receiveOrchardVisitAwardManual() {
        String requestData = "[{\"diversionSource\":\"" + VISIT_AWARD_DIVERSION + "\",\"manualReceive\":true,"
                + "\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"" + VISIT_AWARD_SOURCE
                + "\",\"version\":\"" + VISIT_AWARD_VERSION + "\"}]";
        return ApplicationHook.requestString("com.alipay.antorchard.receiveOrchardVisitAward", requestData);
    }


    public static String queryOptionalPlay() {
        String args1 = "[{\"bizType\":\"ANTORCHARD\",\"commonDegradeFilterRequest\":{\"appMode\":\"normal\",\"deviceLevel\":\"high\",\"initialized\":true,\"platform\":\"Android\",\"unityDeviceLevel\":\"high\"},\"playTypeList\":[\"TASK_TRIGGER\",\"TOP_UP_COUPON\"],\"recentAppRecordList\":[],\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"H5\",\"version\":\"" + VERSION + "\"}]";
        return ApplicationHook.requestString("com.alipay.charitygamecenter.queryOptionalPlay", args1);
    }

    public static String receiveTaskAwardantorchard(int awardCountForReceive, String sceneCode, String taskType) {
        String args1 = "[{\"awardCountForReceive\":" + awardCountForReceive + ",\"ignoreLimit\":true,\"requestType\":\"RPC\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"antorchard\",\"taskType\":\"" + taskType + "\"}]";
        return ApplicationHook.requestString("com.alipay.antieptask.receiveTaskAwardantorchard", args1);
    }


    /**
     * 带参数的 orchardSyncIndex（适配第二个文件中的调用）
     * 注意：这里参数被忽略，调用无参版本
     */
    public static String orchardSyncIndex(String param) {
        return orchardSyncIndex();
    }

    /* ==================== 广告权益肥料 ==================== */

    private static final String AD_INTERACTION_SOURCE = "staticLinkFeed";
    private static final String XLIGHT_AD_SDK_VERSION = "4.31.4";
    private static final String XLIGHT_AD_UNION_APP_ID = "2060090000304921";
    private static final String XLIGHT_AD_PAGE_FROM = "ch_url-https://render.alipay.com/p/yuyan/180020010001263018/game.html";
    private static final String XLIGHT_AD_PAGE_URL = "https://render.alipay.com/p/yuyan/180020010001256918/multi-stage-task.html?caprMode=sync";

    /**
     * 创建广告互动（广告位由 spaceCode 指定）
     */
    public static String createAdInteraction(String spaceCode) {
        return ApplicationHook.requestString(
                "com.alipay.adtask.biz.mobilegw.service.interaction.create",
                "[{\"source\":\"" + AD_INTERACTION_SOURCE + "\",\"spaceCode\":\"" + spaceCode + "\"}]");
    }

    /**
     * 完成广告互动并领奖
     */
    public static String finishAdInteraction(String playBizId) {
        return ApplicationHook.requestString(
                "com.alipay.adtask.biz.mobilegw.service.interaction.finish",
                "[{\"playBizId\":\"" + playBizId + "\",\"source\":\"" + AD_INTERACTION_SOURCE + "\"}]");
    }

    /**
     * 查询 Feeds 广告玩法（返回 playingResult，内含播放凭证与奖励信息）
     */
    public static String xlightPluginFeeds(String spaceCode) {
        try {
            JSONObject positionRequest = new JSONObject();
            positionRequest.put("extMap", new JSONObject());
            positionRequest.put("referInfo", new JSONObject());
            positionRequest.put("searchInfo", new JSONObject());
            positionRequest.put("spaceCode", spaceCode);

            JSONObject sdkPageInfo = new JSONObject();
            sdkPageInfo.put("adComponentType", "FEEDS");
            sdkPageInfo.put("adComponentVersion", XLIGHT_AD_SDK_VERSION);
            sdkPageInfo.put("enableFusion", true);
            sdkPageInfo.put("networkType", "WIFI");
            sdkPageInfo.put("pageFrom", XLIGHT_AD_PAGE_FROM);
            sdkPageInfo.put("pageNo", 1);
            sdkPageInfo.put("pageUrl", XLIGHT_AD_PAGE_URL + "&spaceCodeFeeds=" + spaceCode + "&usePlayLink=true");
            sdkPageInfo.put("session", "u_sf1fe_" + Long.toHexString(System.currentTimeMillis()));
            sdkPageInfo.put("unionAppId", XLIGHT_AD_UNION_APP_ID);
            sdkPageInfo.put("usePlayLink", "true");
            sdkPageInfo.put("xlightRuntimeSDKversion", XLIGHT_AD_SDK_VERSION);
            sdkPageInfo.put("xlightSDKType", "h5");
            sdkPageInfo.put("xlightSDKVersion", XLIGHT_AD_SDK_VERSION);

            JSONObject req = new JSONObject();
            req.put("positionRequest", positionRequest);
            req.put("sdkPageInfo", sdkPageInfo);
            return ApplicationHook.requestString("com.alipay.adexchange.ad.facade.xlightPlugin",
                    new JSONArray().put(req).toString());
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 完成 Feeds 广告玩法领奖（需回传播放凭证 playEventInfo）
     */
    public static String finishAdInteractionEvent(String playBizId, String iepTaskType, JSONObject playEventInfo) {
        try {
            JSONObject extendInfo = new JSONObject();
            extendInfo.put("iepTaskSceneCode", "");
            extendInfo.put("iepTaskType", iepTaskType == null ? "" : iepTaskType);

            JSONObject req = new JSONObject();
            req.put("extendInfo", extendInfo);
            req.put("playBizId", playBizId);
            if (playEventInfo != null) {
                req.put("playEventInfo", playEventInfo);
            }
            req.put("source", AD_INTERACTION_SOURCE);
            return ApplicationHook.requestString("com.alipay.adtask.biz.mobilegw.service.interaction.finish",
                    new JSONArray().put(req).toString());
        } catch (Exception e) {
            return "";
        }
    }

    /*
     * 适配施肥调用（两个参数）- 已删除，使用统一版本
     */
}
