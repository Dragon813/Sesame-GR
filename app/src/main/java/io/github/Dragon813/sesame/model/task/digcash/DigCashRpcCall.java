package io.github.Dragon813.sesame.model.task.digcash;

import io.github.Dragon813.sesame.hook.ApplicationHook;

/**
 * 挖金豆（会员-挖金豆玩法，chInfo=mrbq.waxianjin.senlin.huanliang）RPC 封装。
 * 接口来源：真机抓包 DigCashFacade（2027-01）。
 */
public class DigCashRpcCall {

    private static final String CH_INFO = "mrbq.waxianjin.senlin.huanliang";
    private static final String FACADE = "com.alipay.ugshopping.biz.service.rpc.digcash.DigCashFacade.";

    /** 主页面状态：activityValid/baseInfo(totalBeans,level...)/taskList/treasureInfo/gameZoneInfo/storyZoneList */
    public static String queryDigCashMain() {
        String data = "[{\"chInfo\":\"" + CH_INFO + "\",\"source\":\"\",\"version\":\"newUserFlowVersion\"}]";
        return ApplicationHook.requestString(FACADE + "queryDigCashMain", data);
    }

    /** 通用挖掘：服务端随机返回 NEWBIE/TREASURE/RANDOM/GAME/STORY 等事件，beansEarned 为本次所得 */
    public static String dig() {
        String data = "[{\"boomTime\":false,\"chInfo\":\"" + CH_INFO + "\",\"marsDegrade\":false,\"source\":\"\"}]";
        return ApplicationHook.requestString(FACADE + "dig", data);
    }

    /**
     * 结算事件领金豆：
     * 聚宝盆 category=EVENT itemType=TREASURE itemCode=TREASURE；
     * 浏览任务 category=TASK itemType=BROWSE itemCode=任务taskId。
     */
    public static String finishEvent(int beans, String category, String itemCode, String itemType) {
        String data = "[{\"beans\":" + beans + ",\"category\":\"" + category
                + "\",\"itemCode\":\"" + itemCode + "\",\"itemType\":\"" + itemType
                + "\",\"source\":\"\"}]";
        return ApplicationHook.requestString(FACADE + "finishEvent", data);
    }
}
