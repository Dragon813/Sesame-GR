package io.github.Dragon813.sesame.model.task.antOcean;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.RandomUtil;

import java.util.Set;

/**
 * @author Constanline
 * @since 2023/08/01
 */
public class AntOceanRpcCall {
    public static final String VERSION = "20241203";
    
    public static String getUniqueId() {
        return String.valueOf(System.currentTimeMillis()) + RandomUtil.nextLong();
    }
    
    /**
     * 海洋摸鱼专用 uniqueId 生成
     * 格式：8位随机字母数字 + "mql" + 4位随机字母数字
     * 例如：ih4tq6q5mql40hnc
     */
    public static String getAntfishUniqueId() {
        // 生成随机字母数字字符串
        String chars = "abcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder sb = new StringBuilder();
        
        // 前8位随机
        for (int i = 0; i < 8; i++) {
            int index = (int) (Math.random() * chars.length());
            sb.append(chars.charAt(index));
        }
        
        // 中间固定 "mql"
        sb.append("mql");
        
        // 后4位随机
        for (int i = 0; i < 4; i++) {
            int index = (int) (Math.random() * chars.length());
            sb.append(chars.charAt(index));
        }
        
        return sb.toString();
    }
    
    public static String queryOceanStatus() {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.queryOceanStatus", "[{\"source" + "\":\"chInfo_ch_appcenter__chsub_9patch\"}]");
    }
    
    public static String queryHomePage() {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.queryHomePage", "[{\"source\":\"ANT_FOREST\"," + "\"uniqueId\":\"" + getUniqueId() + "\",\"version\":\"" + VERSION + "\"}]");
    }
    
    public static String cleanOcean(String userId) {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.cleanOcean", "[{\"cleanedUserId\":\"" + userId + "\",\"source\":\"ANT_FOREST\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String ipOpenSurprise() {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.ipOpenSurprise", "[{\"source" + "\":\"chInfo_ch_appcenter__chsub_9patch\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String collectReplicaAsset() {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.collectReplicaAsset", "[{\"replicaCode" + "\":\"avatar\",\"source\":\"senlinzuoshangjiao\",\"uniqueId\":\"" + getUniqueId() + "\",\"version" + "\":\"" + VERSION + "\"}]");
    }
    
    public static String receiveTaskAward(String sceneCode, String taskType) {
        return ApplicationHook.requestString("com.alipay.antiep.receiveTaskAward", "[{\"ignoreLimit\":false," + "\"requestType\":\"RPC\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"ANT_FOREST\"," + "\"taskType\":\"" + taskType + "\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    //{"outBizNo":"DAOLIU_DGLS_DJW_GAME_0.3019771350367262","requestType":"RPC","sceneCode":"ANTOCEAN_TASK","source":"ANTFOCEAN","taskType":"DAOLIU_DGLS_DJW_GAME","uniqueId":"17650320609214893495659423217"}
    public static String finishTask(String sceneCode, String taskType) {
        String outBizNo = taskType + "_" + RandomUtil.nextDouble();
        return ApplicationHook.requestString("com.alipay.antiep.finishTask", "[{\"outBizNo\":\"" + outBizNo + "\"," + "\"requestType\":\"RPC\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"ANTFOCEAN\"," + "\"taskType\":\"" + taskType + "\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String queryTaskList() {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.queryTaskList", "[{\"extend\":{}," + "\"fromAct\":\"dynamic_task\",\"sceneCode\":\"ANTOCEAN_TASK\",\"source\":\"ANT_FOREST\"," + "\"uniqueId\":\"" + getUniqueId() + "\",\"version\":\"" + VERSION + "\"}]");
    }
    
    public static String unLockReplicaPhase(String replicaCode, String replicaPhaseCode) {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.unLockReplicaPhase", "[{\"replicaCode\":\"" + replicaCode + "\",\"replicaPhaseCode\":\"" + replicaPhaseCode + "\",\"source" + "\":\"senlinzuoshangjiao\",\"uniqueId\":\"" + getUniqueId() + "\",\"version\":\"20220707" + "\"}]");
    }
    
    public static String queryReplicaHome() {
        // source : senlinzuoshangjiao seaAreaList
        String args = "[{\"replicaCode\":\"avatar\",\"source\":\"seaAreaList\",\"uniqueId\":\"" + getUniqueId() + "\"}]";
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.queryReplicaHome", args);
    }
    
    public static String queryReplicaTaskList() {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.queryTaskList", "[{\"fromAct\":\"dynamic_task" + "\",\"sceneCode\":\"ANTOCEAN_AVATAR_TASK\"," + "\"source\":\"seaAreaList\",\"uniqueId\":\"" + getUniqueId() + "\",\"version\":\"" + VERSION + "\"}]");
    }
    
    public static String receiveReplicaTaskAward(String taskType) {
        return ApplicationHook.requestString("com.alipay.antiep.receiveTaskAward", "[{\"ignoreLimit\":\"false\"," + "\"requestType\":\"RPC\",\"sceneCode\":\"ANTOCEAN_AVATAR_TASK\",\"source\":\"ANTFOCEAN\"," + "\"taskType\":\"" + taskType + "\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String repairSeaArea() {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.repairSeaArea", "[{\"source" + "\":\"chInfo_ch_appcenter__chsub_9patch\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String queryOceanPropList() {
        String args = "[{\"skipPropId\":false,\"source\":\"ANT_FOREST\",\"uniqueId\":\"" + getUniqueId() + "\"}]";
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.queryOceanPropList", args);
    }
    
    public static String queryOceanPropList(String propTypeList) {
        String args = "[{\"propTypeList\":\"" + propTypeList + "\",\"skipPropId\":false,\"source\":\"ANT_FOREST\"," + "\"uniqueId\":\"" + getUniqueId() + "\"}]";
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.queryOceanPropList", args);
    }
    
    //{"source":"chInfo_ch_appcollect__chsub_my-recentlyUsed","uniqueId":"17633854642859766978436206832"}
    public static String createSeaAreaExtraCollect() {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.createSeaAreaExtraCollect", "[{\"source\":\"chInfo_ch_appcollect__chsub_my-recentlyUsed\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String querySeaAreaDetailList() {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.querySeaAreaDetailList", "[{\"seaAreaCode" + "\":\"\",\"source\":\"chInfo_ch_appcenter__chsub_9patch\",\"targetUserId\":\"\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String queryOceanChapterList() {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.queryOceanChapterList", "[{\"source" + "\":\"chInfo_ch_url-https://2021003115672468.h5app.alipay.com/www/atlasOcean.html\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String switchOceanChapter(String chapterCode) {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.switchOceanChapter", "[{\"chapterCode\":\"" + chapterCode + "\",\"source\":\"chInfo_ch_url-https://2021003115672468.h5app" + ".alipay.com/www/atlasOcean.html\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String queryMiscInfo() {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.queryMiscInfo", "[{\"queryBizTypes" + "\":[\"HOME_TIPS_REFRESH\"],\"source\":\"chInfo_ch_appcenter__chsub_9patch\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String combineFish(String fishId) {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.combineFish", "[{\"fishId\":\"" + fishId + "\",\"source\":\"ANT_FOREST\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String collectEnergy(String bubbleId, String userId) {
        return ApplicationHook.requestString("alipay.antmember.forest.h5.collectEnergy", "[{\"bubbleIds\":[" + bubbleId + "],\"channel\":\"ocean\",\"source\":\"ANT_FOREST\",\"uniqueId\":\"" + getUniqueId() + "\",\"userId\":\"" + userId + "\",\"version\":\"" + VERSION + "\"}]");
    }

    /**
     * 收取鱼被点赞的能量（鱼被赞气泡，每个1g）
     */
    public static String collectFishAppraiseEnergy(String bubbleIds, String userId) {
        return ApplicationHook.requestString("alipay.antmember.forest.h5.collectEnergy",
            "[{\"bizType\":\"yubeizan\",\"bubbleIds\":[" + bubbleIds + "],\"channel\":\"aifish\",\"source\":\"ANT_OCEAN\",\"uniqueId\":\"" + getAntfishUniqueId() + "\",\"userId\":\"" + userId + "\"}]");
    }
    
    public static String cleanFriendOcean(String userId) {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.cleanFriendOcean", "[{\"cleanedUserId\":\"" + userId + "\",\"source\":\"ANT_FOREST\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String queryFriendPage(String userId) {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.queryFriendPage", "[{\"friendUserId\":\"" + userId + "\",\"interactFlags\":\"T\",\"source\":\"ANT_FOREST\"," + "\"uniqueId\":\"" + getUniqueId() + "\",\"version\":\"" + VERSION + "\"}]");
    }
    
    public static String queryUserRanking() {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.queryUserRanking", "[{\"source\":\"ANT_FOREST" + "\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String fillUserFlag(String userIdList) {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.fillUserFlag", "[{\"source\":\"ANT_FOREST\",\"uniqueId\":\""+getUniqueId()+"\",\"userIdList\":"+userIdList+"}]");
    }
    
    
    // 答题
    public static String getQuestion() {
        return ApplicationHook.requestString("com.alipay.reading.game.dada.openDailyAnswer.getQuestion", "[{\"activityId\":\"363\",\"dadaVersion\":\"1.3.0\",\"version\":1}]");
    }
    
    public static String record() {
        return ApplicationHook.requestString("com.alipay.reading.game.dada.mdap.record", "[{\"behavior\":\"visit\"," + "\"dadaVersion\":\"1.3.0\",\"version\":\"1\"}]");
    }
    
    public static String submitAnswer(String answer, String questionId) {
        return ApplicationHook.requestString("com.alipay.reading.game.dada.openDailyAnswer.submitAnswer", "[{\"activityId\":\"363\",\"answer\":\"" + answer + "\",\"dadaVersion\":\"1.3.0\"," + "\"outBizId" + "\":\"ANTOCEAN_DATI_PINTU_722_new\",\"questionId\":\"" + questionId + "\",\"version" +
                                                                                                          "\":\"1\"}]");
    }
    
    // 制作万能拼图
    public static String exchangeProp(int exchangeNum, String propCode, String propType) {
        long timestamp = System.currentTimeMillis();
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.exchangeProp", "[{\"bizNo\":\"" + timestamp + "\",\"exchangeNum\":\"" + exchangeNum + "\",\"propCode\":\"" + propCode + "\",\"propType\":\"" + propType + "\",\"source\":\"ANT_FOREST\",\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String exchangeUniversalPiece(int exchangeNum) {
        return exchangeProp(exchangeNum, "UNIVERSAL_PIECE", "UNIVERSAL_PIECE");
    }
    
    // 使用万能拼图
    public static String queryFishList(int pageNum) {
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.queryFishList", "[{\"combineStatus" + "\":\"UNOBTAINED\",\"needSummary\":\"Y\",\"pageNum\":" + pageNum + ",\"targetUserId\":\"\"," + "\"uniqueId\":\"" + getUniqueId() + "\"}]");
    }
    
    public static String usePropByType(String propCode, String propType, JSONArray assetsDetails) {
        String args = "[{\"assetsDetails\":" + assetsDetails + ",\"propCode\":\"" + propCode + "\",\"propType\":\"" + propType + "\",\"uniqueId\":\"" + getUniqueId() + "\"}]";
        return ApplicationHook.requestString("alipay.antocean.ocean.h5.usePropByType", args);
    }
    
    public static String useUniversalPiece(JSONArray assetsDetails) {
        return usePropByType("UNIVERSAL_PIECE", "UNIVERSAL_PIECE", assetsDetails);
    }
    
    // ========== 摸鱼==========
    
    /**
     * 获取海洋状态
     */
    public static String antfishStatus() {
        return ApplicationHook.requestString("alipay.antaifish.h5.status", 
            "[{\"source\":\"chInfo_ch_appcollect__chsub_my-recentlyUsed\",\"uniqueId\":\"" + getAntfishUniqueId() + "\"}]");
    }
    
    /**
     * 获取海洋主页
     */
    public static String antfishHomepage() {
        return ApplicationHook.requestString("alipay.antaifish.h5.homepage", 
            "[{\"source\":\"ANT_OCEAN\",\"uniqueId\":\"" + getAntfishUniqueId() + "\"}]");
    }
    
    /**
     * 摸鱼（触摸鱼）
     */
    public static String drawFish(String imgId, String imgUrl) {
        return ApplicationHook.requestString("alipay.antaifish.h5.drawFish", 
            "[{\"imgId\":\"" + imgId + "\",\"imgUrl\":\"" + imgUrl + "\",\"source\":\"ANT_OCEAN\",\"uniqueId\":\"" + getAntfishUniqueId() + "\"}]");
    }


    //解救鱼
    public static String rescueFish() {
        return ApplicationHook.requestString("alipay.antaifish.h5.rescueFish",
                "[{\"source\":\"ANT_OCEAN\",\"uniqueId\":\"" + getAntfishUniqueId() + "\"}]");
    }
    /**
     * 通知接口
     */
    public static String antfishNotice() {
        return ApplicationHook.requestString("alipay.antaifish.h5.notice", 
            "[{\"noticeReqList\":[{\"extInfo\":\"\",\"needDetail\":true,\"noticeType\":\"fish_rescued_or_restored\"}],\"source\":\"ANT_OCEAN\",\"uniqueId\":\"" + getAntfishUniqueId() + "\"}]");
    }

    /**
     * 清理心动小鱼被点赞红点
     */
    public static String antfishClearAppraiseNotice() {
        return ApplicationHook.requestString("alipay.antaifish.h5.notice.clear",
            "[{\"noticeTypeList\":[\"receive_new_appraise\"],\"source\":\"ANT_OCEAN\",\"uniqueId\":\"" + getAntfishUniqueId() + "\"}]");
    }
    
    /**
     * 获取任务列表（场景：ANTAIFISH）
     */
    public static String antfishListTask() {
        return ApplicationHook.requestString("com.alipay.antieptask.listTaskopengreen", 
            "[{\"extend\":{\"appMode\":\"normal\"},\"requestType\":\"RPC\",\"sceneCode\":\"ANTAIFISH\",\"source\":\"ANTAIFISH\",\"uniqueId\":\"" + getAntfishUniqueId() + "\"}]");
    }
    
    /**
     * 完成任务
     */
    public static String antfishFinishTask(String taskType) {
        String outBizNo = taskType + "_" + RandomUtil.nextDouble();
        return ApplicationHook.requestString("com.alipay.antiep.finishTask",
            "[{\"outBizNo\":\""+outBizNo+"\",\"requestType\":\"H5\",\"sceneCode\":\"ANTAIFISH\",\"source\":\"ANTAIFISH\",\"taskType\":\""+taskType+"\"}]");
    }
    
    /**
     * 领取任务奖励
     */
    public static String antfishReceiveTaskAward(String taskType) {
        return ApplicationHook.requestString("com.alipay.antieptask.receiveTaskAwardopengreen", 
            "[{\"ignoreLimit\":false,\"requestType\":\"RPC\",\"sceneCode\":\"ANTAIFISH\",\"source\":\"ANTAIFISH\",\"taskType\":\"" + taskType + "\",\"uniqueId\":\"" + getAntfishUniqueId() + "\"}]");
    }
    
    /**
     * 执行摸鱼（使用摸鱼次数）
     */
    public static String antfishTouchfish() {
        return ApplicationHook.requestString("alipay.antaifish.h5.touchfish", 
            "[{\"source\":\"ANT_OCEAN\",\"uniqueId\":\"" + getAntfishUniqueId() + "\"}]");
    }

    /**
     * 查询可点赞的鱼
     */
    public static String antfishQueryAppraiseList() {
        return ApplicationHook.requestString("alipay.antaifish.h5.queryNeedAppraiseFishList",
            "[{\"source\":\"ANT_OCEAN\",\"uniqueId\":\"" + getAntfishUniqueId() + "\"}]");
    }

    /**
     * 点赞鱼并获得能量
     */
    public static String antfishAppraise(String imageId, String seasonId, String targetUserId) {
        return ApplicationHook.requestString("alipay.antaifish.h5.fishAppraise",
            "[{\"appraiseType\":\"LIKE\",\"imageId\":\"" + imageId + "\",\"seasonId\":\"" + seasonId + "\",\"source\":\"ANT_OCEAN\",\"targetUserId\":\"" + targetUserId + "\",\"uniqueId\":\"" + getAntfishUniqueId() + "\"}]");
    }

    /**
     * 兑换证书
     */
    public static String queryProjectDetail() {
        return ApplicationHook.requestString("alipay.antaifish.h5.queryProjectDetail",
                "[{\"source\":\"ANT_OCEAN\",\"uniqueId\":\"" + getAntfishUniqueId() + "\"}]");
    }

    public static String exchangeProject() {
        return ApplicationHook.requestString("alipay.antaifish.h5.exchangeProject",
                "[{\"source\":\"ANT_OCEAN\",\"uniqueId\":\"" + getAntfishUniqueId() + "\"}]");
    }

}
