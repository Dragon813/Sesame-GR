package io.github.Dragon813.sesame.model.task.wanzhuan;

import io.github.Dragon813.sesame.hook.ApplicationHook;

/**
 * 玩赚支付宝（会员任务中心 widget）RPC 封装。
 * 全部走 alipay.membertangram.biz.rpc.newtaskcenter.*，由 NewRpcBridge 自动包装成
 * operationType + requestData 的 XRiver 信封。
 */
public class WanzhuanAlipayRpcCall {

    private static final String PREFIX = "alipay.membertangram.biz.rpc.newtaskcenter.";
    private static final String ACTIVITY_ID = "SIGN_TASK_CENTER";
    // 与真实小程序页面请求保持一致（2027-01 抓包：source=ch_appcenter__chsub_commonapp，taskCenterSceneName 为空）
    private static final String SOURCE = "ch_appcenter__chsub_commonapp";
    private static final String SCENE = "";

    /** 查询签到状态：判断今日是否已签到、累计签到天数 */
    public static String signStatusQuery() {
        String data = "[{\"activityId\":\"" + ACTIVITY_ID
                + "\",\"source\":\"" + SOURCE + "\"}]";
        return ApplicationHook.requestString(PREFIX + "signStatusQuery", data);
    }

    /** 查询任务列表：返回各分组任务（taskGroupList） */
    public static String queryTaskList() {
        String data = "[{\"activityId\":\"" + ACTIVITY_ID
                + "\",\"source\":\"" + SOURCE
                + "\",\"taskCenterSceneName\":\"" + SCENE
                + "\",\"topTaskCodeList\":[],\"xlightTaskDegrade\":false}]";
        return ApplicationHook.requestString(PREFIX + "queryTaskList", data);
    }

    /**
     * 签到：优先使用从小程序前端捕获并缓存的 doSign 参数（含验证码签名 token）；
     * 没有缓存时传空值尝试（低风险账号可能直接放行）。
     */
    public static String doSign() {
        String cached = WanzhuanTokenStore.load();
        if (cached != null && cached.startsWith("[")) {
            // 缓存的是完整 requestData 数组，直接复用
            return ApplicationHook.requestString(PREFIX + "doSign", cached);
        }
        return doSign("", "");
    }

    public static String doSign(String bizNo, String token) {
        String data = "[{\"activityId\":\"" + ACTIVITY_ID
                + "\",\"bizNo\":\"" + bizNo
                + "\",\"signSceneCode\":\"\",\"source\":\"" + SOURCE
                + "\",\"taskCenterSceneName\":\"" + SCENE
                + "\",\"token\":\"" + token + "\"}]";
        return ApplicationHook.requestString(PREFIX + "doSign", data);
    }

    /** 抽卡领奖：签到成功后抽取权益卡，返回 prizeInfo */
    public static String drawCard() {
        String data = "[{\"activityId\":\"" + ACTIVITY_ID
                + "\",\"source\":\"" + SOURCE
                + "\",\"taskCenterSceneName\":\"" + SCENE + "\"}]";
        return ApplicationHook.requestString(PREFIX + "drawCard", data);
    }

    /** 权益模块：领取/刷新权益 */
    public static String benefitModule() {
        String data = "[{\"activityId\":\"" + ACTIVITY_ID + "\"}]";
        return ApplicationHook.requestString(PREFIX + "benefitModule", data);
    }

    /** 查询弹窗配置 */
    public static String queryPop() {
        String data = "[{\"activityId\":\"" + ACTIVITY_ID + "\"}]";
        return ApplicationHook.requestString(PREFIX + "queryPop", data);
    }

    /** 任务行为反馈（如疲劳度 show/close） */
    public static String actionFeedback(String action, String fatigueCode) {
        String data = "[[{\"action\":\"" + action
                + "\",\"fatigueCode\":\"" + fatigueCode + "\"}]]";
        return ApplicationHook.requestString(PREFIX + "actionFeedback", data);
    }

    /** 查询分享活动 */
    public static String queryActivity() {
        String data = "[{}]";
        return ApplicationHook.requestString(
                "alipay.membertangram.biz.rpc.playactivity.share.queryActivity", data);
    }
}
