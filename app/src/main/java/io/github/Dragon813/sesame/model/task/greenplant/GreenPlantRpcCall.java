package io.github.Dragon813.sesame.model.task.greenplant;

import io.github.Dragon813.sesame.hook.ApplicationHook;

/**
 * 养绿植（蚂蚁会员-会员绿植）RPC 封装。
 * 接口来源：真机抓包，页面 chInfo=mrbq.forestvip.feeds.mini（2027-01）。
 */
public class GreenPlantRpcCall {

    private static final String CH_INFO = "mrbq.forestvip.feeds.mini";
    private static final String VERSION = "CY27_WUFU_CARD";
    private static final String SIGNIN = "com.alipay.amic.commonmodule.rpc.MemberForestSigninFacade.memberForestSignin";
    private static final String PLANT = "com.alipay.ugshopping.biz.service.rpc.plant.PlantFacade.";

    /** 进入活动/每日签到，同时返回绿植状态（plantInfo: checkInDays/cycleDays/plantInfoMap 等） */
    public static String signin() {
        String data = "[{\"chInfo\":\"" + CH_INFO
                + "\",\"extInfo\":{\"version\":\"" + VERSION + "\"},\"scene\":\"promote\"}]";
        return ApplicationHook.requestString(SIGNIN, data);
    }

    /** 任务列表：taskList[]{taskCode, taskType, completed, status, waterCount...} */
    public static String queryPlantTaskList() {
        String data = "[{\"bizType\":\"forestMemberCorp\",\"chInfo\":\"" + CH_INFO
                + "\",\"extInfo\":{\"productId\":\"android\",\"productVersion\":\"12.12.68\",\"version\":\"" + VERSION + "\"}}]";
        return ApplicationHook.requestString(PLANT + "queryPlantTaskList", data);
    }

    /** 拉取商品流（模拟浏览任务入口），pageNum 从 1 开始 */
    public static String queryFeedsItemList(int pageNum) {
        return queryFeedsItemList(pageNum, null);
    }

    /**
     * 拉取商品流（模拟浏览任务入口），pageNum 从 1 开始。
     * blackItemIds 传本轮已浏览过的 itemId，服务端会跳过这些商品（抓包确认）。
     */
    public static String queryFeedsItemList(int pageNum, java.util.Collection<String> blackItemIds) {
        StringBuilder ids = new StringBuilder("[");
        if (blackItemIds != null) {
            boolean first = true;
            for (String id : blackItemIds) {
                if (id == null || id.isEmpty()) {
                    continue;
                }
                if (!first) {
                    ids.append(',');
                }
                ids.append('"').append(id).append('"');
                first = false;
            }
        }
        ids.append(']');
        String data = "[{\"bizType\":\"forestMemberCorp\",\"blackItemIds\":" + ids + ",\"chInfo\":\"" + CH_INFO
                + "\",\"extInfo\":{\"productVersion\":\"12.12.68\",\"systemType\":\"android\",\"systemVersion\":\"14\"}"
                + ",\"pageNum\":" + pageNum + ",\"pageSize\":20,\"sessionId\":\"" + CH_INFO + "\",\"version\":\"forest_oasis_v4\"}]";
        return ApplicationHook.requestString(PLANT + "queryPlantFeedsItemList", data);
    }

    /**
     * 领任务奖励水滴：awardType 如 GUANG_TASK（逛任务 200g）、LOTTERY（抽奖，每次+50g）、
     * WATER_SWITCH_POP#SWITCH_DISH（弹窗水滴 +10g）
     */
    public static String plantAward(String awardType) {
        String data = "[{\"awardType\":\"" + awardType + "\",\"source\":\"" + CH_INFO + "\"}]";
        return ApplicationHook.requestString(PLANT + "plantAward", data);
    }

    /**
     * 浇水：awardSpeed 决定单次水量（抓包确认）：
     * one=10g / five=50g / ten=100g / fifty=500g
     */
    public static String plantWater(String awardSpeed) {
        String data = "[{\"awardSpeed\":\"" + awardSpeed + "\",\"awardType\":\"WATER\",\"source\":\"" + CH_INFO + "\"}]";
        return ApplicationHook.requestString(PLANT + "plantAward", data);
    }
}
