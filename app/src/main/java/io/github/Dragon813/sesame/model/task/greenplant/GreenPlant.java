package io.github.Dragon813.sesame.model.task.greenplant;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.ModelGroup;
import io.github.Dragon813.sesame.data.RuntimeInfo;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectModelField;
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.entity.AlipayGreenPlantTaskList;
import io.github.Dragon813.sesame.util.ListUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.Status;

/**
 * 养绿植（蚂蚁会员-会员绿植，chInfo=mrbq.forestvip.feeds.mini）：
 * 每日进入活动完成签到（memberForestSignin，scene=promote）→
 * 做任务赚水滴（queryPlantTaskList，默认只做逛任务 GUANG_TASK，黑名单挡住下单/积分类）→
 * 把现有浇水权限浇完（plantAward WATER，ten=100g/one=10g）。
 *
 * 拟人化：所有调用之间随机间隔；一天只执行一次（Status 当日标记）。
 */
public class GreenPlant extends ModelTask {
    private static final String TAG = "养绿植";

    private static BooleanModelField enableAutoWater;
    private static BooleanModelField enableGuangTask;
    private static BooleanModelField enableSubscribeTask;
    private static BooleanModelField enableSwitchTask;
    private static BooleanModelField enableLottery;
    private static IntegerModelField maxWaterTimes;
    /** 任务黑名单：界面按任务名字多选，保存任务代码（与神奇物种/庄园同款设计） */
    private static SelectModelField greenPlantTaskBlacklist;

    @Override
    public String getName() {
        return "养绿植";
    }

    @Override
    public ModelGroup getGroup() {
        return ModelGroup.MEMBER;
    }

    @Override
    public ModelFields getFields() {
        ModelFields modelFields = new ModelFields();
        modelFields.addField(enableGuangTask = new BooleanModelField("enableGuangTask", "做逛任务领水滴(浏览商品200g)", true));
        modelFields.addField(enableSubscribeTask = new BooleanModelField("enableSubscribeTask", "做订阅任务领水滴(1500g)", true));
        modelFields.addField(enableSwitchTask = new BooleanModelField("enableSwitchTask", "做弹窗水滴任务(逛一逛挖鸭挖+10g)", true));
        modelFields.addField(enableLottery = new BooleanModelField("enableLottery", "自动抽奖领水滴(每次+50g)", true));
        modelFields.addField(enableAutoWater = new BooleanModelField("enableAutoWater", "自动浇完现有水滴", true));
        modelFields.addField(maxWaterTimes = new IntegerModelField("maxWaterTimes",
                "浇水次数上限(0=不限制；1次=浇10g)", 0, 0, 999));
        modelFields.addField(greenPlantTaskBlacklist = new SelectModelField("greenPlantTaskBlacklist",
                "任务黑名单 | 勾选的任务不自动做",
                new LinkedHashSet<>(ListUtil.newArrayList("ORDER", "TASKSOUSUO", "SQHP", "AFTZC", "MEMBER_POINT")),
                AlipayGreenPlantTaskList::getList));
        return modelFields;
    }

    private static final String RAN_FLAG = "GreenPlant::ran";
    /** 跨进程的一天一次保护：支付宝主进程/推送进程各自持有内存 Status，需文件级标记兜底 */
    private static final String RUN_DATE_KEY = "greenPlantLastRunDate";
    /** 本轮命中限流警告后立刻收手，不再继续抽奖/浇水 */
    private boolean rateLimited;

    @Override
    public Boolean check() {
        if (Status.hasFlagToday(RAN_FLAG)) {
            return false;
        }
        String today = new SimpleDateFormat("yyyyMMdd").format(new Date());
        return !today.equals(RuntimeInfo.getInstance().getString(RUN_DATE_KEY));
    }

    @Override
    public void run() {
        try {
            Status.flagToday(RAN_FLAG);
            RuntimeInfo.getInstance().put(RUN_DATE_KEY,
                    new SimpleDateFormat("yyyyMMdd").format(new Date()));
            RuntimeInfo.getInstance().save();
            rateLimited = false;
            humanDelay(4, 10);

            Log.other(TAG + "⌛进入活动（签到）");
            if (!signin() || rateLimited) {
                return;
            }

            // 做任务赚水滴
            doTasks();
            if (rateLimited) {
                return;
            }

            // 抽奖领水滴（先抽再浇，抽到的水滴直接进浇水额度）
            doLottery();
            if (rateLimited) {
                return;
            }

            // 浇水
            if (enableAutoWater == null || !Boolean.FALSE.equals(enableAutoWater.getValue())) {
                waterAll();
            } else if (!rateLimited) {
                Log.other(TAG + "✅完成（未开启自动浇水）");
            }
        } catch (Throwable t) {
            Log.error(TAG, "run err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /** 进入活动 + 签到，返回是否可参加 */
    private boolean signin() {
        try {
            String s = GreenPlantRpcCall.signin();
            if (s == null) {
                Log.other(TAG + "❌接口无返回(可能RPC桥未就绪)，明天再试");
                return false;
            }
            if (checkRateLimit(s)) {
                return false;
            }
            JSONObject jo = new JSONObject(s);
            if (!jo.optBoolean("success")) {
                Log.other(TAG + "❌进入活动失败: " + jo.optString("resultDesc"));
                return false;
            }
            JSONObject rd = jo.optJSONObject("resultData");
            JSONObject channel = rd == null ? null : rd.optJSONObject("plantChannelResponse");
            if (channel != null && !channel.optBoolean("access", true)) {
                Log.other(TAG + "⛔账号暂无参加资格: " + channel.optString("reasonTitle"));
                return false;
            }
            JSONObject plantInfo = rd == null ? null : rd.optJSONObject("plantInfo");
            if (plantInfo != null) {
                Log.other(TAG + "🎯本期已坚持" + plantInfo.optInt("checkInDays", 0)
                        + "/" + plantInfo.optInt("cycleDays", 30) + "天");
            }
            return true;
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    /** 查询任务列表并做可自动完成的任务（黑名单外的 GUANG_TASK / SUBSCRIBE / SWITCH） */
    private void doTasks() {
        try {
            if (rateLimited) {
                return;
            }
            humanDelay(5, 12);
            String s = GreenPlantRpcCall.queryPlantTaskList();
            if (s == null) {
                Log.other(TAG + "❌任务列表无返回，跳过做任务");
                return;
            }
            if (checkRateLimit(s)) {
                return;
            }
            JSONObject jo = new JSONObject(s);
            if (!jo.optBoolean("success")) {
                Log.other(TAG + "❌任务列表查询失败: " + jo.optString("resultDesc"));
                return;
            }
            // taskList 在响应顶层（抓包确认），兼容 resultData 包裹的情况
            JSONArray taskList = jo.optJSONArray("taskList");
            if (taskList == null) {
                JSONObject rd = jo.optJSONObject("resultData");
                taskList = rd == null ? null : rd.optJSONArray("taskList");
            }
            if (taskList == null || taskList.length() == 0) {
                Log.other(TAG + "🎯暂无可做的任务");
                return;
            }
            for (int i = 0; i < taskList.length(); i++) {
                if (rateLimited) {
                    return;
                }
                JSONObject task = taskList.optJSONObject(i);
                if (task == null) {
                    continue;
                }
                String code = task.optString("taskCode", "");
                String type = task.optString("taskType", "");
                String title = task.optString("mainTitle", code);
                int water = task.optInt("waterCount", 0);
                boolean completed = task.optBoolean("completed", false)
                        || !"INCOMPLETE".equals(task.optString("status", "INCOMPLETE"));
                if (isBlacklisted(code)) {
                    Log.other(TAG + "🚫跳过黑名单任务[" + title + "](" + code + ")");
                    continue;
                }
                if (completed) {
                    Log.other(TAG + "✅任务已完成[" + title + "]");
                    continue;
                }
                if ("GUANG_TASK".equals(type)) {
                    if (enableGuangTask == null || Boolean.FALSE.equals(enableGuangTask.getValue())) {
                        Log.other(TAG + "⏭️未开启逛任务，跳过[" + title + "]");
                        continue;
                    }
                    doGuangTask(title, water);
                } else if ("SUBSCRIBE".equals(type)) {
                    if (enableSubscribeTask == null || Boolean.FALSE.equals(enableSubscribeTask.getValue())) {
                        Log.other(TAG + "⏭️未开启订阅任务，跳过[" + title + "]");
                        continue;
                    }
                    claimAward(code, title, water);
                } else if ("SWITCH".equals(type) || "WATER_SWITCH_POP#SWITCH_DISH".equals(code)) {
                    if (enableSwitchTask == null || Boolean.FALSE.equals(enableSwitchTask.getValue())) {
                        Log.other(TAG + "⏭️未开启弹窗水滴任务，跳过[" + title + "]");
                        continue;
                    }
                    claimAward("WATER_SWITCH_POP#SWITCH_DISH", title, water);
                } else {
                    Log.other(TAG + "⏭️暂不支持自动完成任务[" + title + "](" + type + ")");
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#doTasks", t);
        }
    }

    /** 逛任务：像真人一样翻 2~3 页商品流（页间随机停留、带已浏览商品去重），再领奖励 */
    private void doGuangTask(String title, int water) {
        try {
            if (rateLimited) {
                return;
            }
            Log.other(TAG + "🛒开始逛任务[" + title + "]");
            int pages = ThreadLocalRandom.current().nextInt(2, 4);
            LinkedHashSet<String> seenItems = new LinkedHashSet<>();
            int page = 1;
            for (int i = 0; i < pages; i++) {
                if (rateLimited) {
                    return;
                }
                String s = GreenPlantRpcCall.queryFeedsItemList(page, seenItems);
                if (s != null) {
                    if (checkRateLimit(s)) {
                        return;
                    }
                    JSONObject jo = new JSONObject(s);
                    JSONArray items = jo.optJSONArray("itemDTOList");
                    int count = items == null ? 0 : items.length();
                    for (int k = 0; k < count; k++) {
                        JSONObject item = items.optJSONObject(k);
                        if (item != null) {
                            String id = item.optString("itemId", "");
                            if (!id.isEmpty()) {
                                seenItems.add(id);
                            }
                        }
                    }
                    // 控制请求体大小，只保留最近 60 个已浏览商品
                    while (seenItems.size() > 60) {
                        seenItems.remove(seenItems.iterator().next());
                    }
                    int next = jo.optInt("nextPageNum", 0);
                    page = next > page ? next : page + 1;
                    Log.other(TAG + "👀浏览商品流第" + (i + 1) + "/" + pages + "页(本页" + count
                            + "件，累计去重" + seenItems.size() + "件)");
                }
                humanDelay(8, 18);
            }
            if (!rateLimited) {
                claimAward("GUANG_TASK", title, water);
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#doGuangTask", t);
        }
    }

    /** 领任务奖励 */
    private void claimAward(String awardType, String title, int water) {
        try {
            if (rateLimited) {
                return;
            }
            humanDelay(5, 12);
            String s = GreenPlantRpcCall.plantAward(awardType);
            if (s == null) {
                Log.other(TAG + "❌领奖接口无返回[" + title + "]");
                return;
            }
            if (checkRateLimit(s)) {
                return;
            }
            JSONObject jo = new JSONObject(s);
            if (jo.optBoolean("success")) {
                int got = 0;
                try {
                    got = Integer.parseInt(jo.optString("awardResult", jo.optString("awardWater", "0")));
                } catch (NumberFormatException ignored) {
                }
                Log.other(TAG + "💧任务完成[" + title + "]领到" + (got > 0 ? got : water) + "g水滴");
            } else {
                Log.other(TAG + "❌任务领奖失败[" + title + "]: " + jo.optString("resultDesc", jo.optString("resultCode")));
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#claimAward", t);
        }
    }

    /** 抽奖领水滴：每次+40~50g，单轮最多3次且间隔8~20秒，失败（次数用完/限流）即停 */
    private void doLottery() {
        try {
            if (rateLimited || (enableLottery != null && Boolean.FALSE.equals(enableLottery.getValue()))) {
                return;
            }
            int drawn = 0;
            int total = 0;
            for (int i = 0; i < 3; i++) {
                if (rateLimited) {
                    return;
                }
                humanDelay(8, 20);
                String s = GreenPlantRpcCall.plantAward("LOTTERY");
                if (s == null) {
                    Log.other(TAG + "🎰抽奖无响应（RPC桥未就绪），停止");
                    break;
                }
                if (checkRateLimit(s)) {
                    return;
                }
                JSONObject jo = new JSONObject(s);
                if (!jo.optBoolean("success")) {
                    Log.other(TAG + "🎰抽奖停止: " + jo.optString("resultDesc", jo.optString("resultCode"))
                            + (drawn > 0 ? "（本轮已抽" + drawn + "次）" : ""));
                    break;
                }
                int got = 0;
                String[] waterKeys = {"awardWater", "waterCount", "awardWaterCount", "awardValue", "water"};
                for (String key : waterKeys) {
                    String val = jo.optString(key, "");
                    if (val.isEmpty()) {
                        continue;
                    }
                    try {
                        got = Integer.parseInt(val);
                    } catch (NumberFormatException ignored) {
                    }
                    if (got > 0) {
                        break;
                    }
                }
                if (got <= 0) {
                    String resp = jo.toString();
                    Log.other(TAG + "🎰抽奖返回但水滴数为0: "
                            + (resp.length() > 300 ? resp.substring(0, 300) + "..." : resp));
                    break;
                }
                drawn++;
                total += got;
                Log.other(TAG + "🎰抽奖第" + drawn + "次 +" + got + "g水滴（累计" + total + "g）");
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#doLottery", t);
        }
    }

    /**
     * 浇水（受手动设置的次数上限约束）：
     * 上限 0 = 不限制，按 500g/100g/50g/10g 从大到小把现有水滴浇完；
     * 上限 N > 0 = 只浇 N 次，每次 10g。
     */
    private void waterAll() {
        try {
            if (rateLimited) {
                return;
            }
            int limit = maxWaterTimes == null ? 0 : maxWaterTimes.getValue();
            int total = 0;
            int calls = 0;
            if (limit <= 0) {
                // 不限制：从大到小把水滴浇完，单次间隔 8~18 秒，档位之间多停一会
                String[][] speeds = {
                        {"fifty", "500g"},
                        {"ten", "100g"},
                        {"five", "50g"},
                        {"one", "10g"}
                };
                for (String[] sp : speeds) {
                    while (calls < 30 && !rateLimited) {
                        humanDelay(8, 18);
                        String s = GreenPlantRpcCall.plantWater(sp[0]);
                        if (s == null) {
                            break;
                        }
                        if (checkRateLimit(s)) {
                            return;
                        }
                        JSONObject jo = new JSONObject(s);
                        if (!jo.optBoolean("success")) {
                            break;
                        }
                        calls++;
                        int got = 0;
                        try {
                            got = Integer.parseInt(jo.optString("awardWater", "0"));
                        } catch (NumberFormatException ignored) {
                        }
                        if (got <= 0) {
                            break;
                        }
                        total += got;
                        Log.other(TAG + "🚿浇水" + sp[1] + "（累计" + total + "g）");
                    }
                    if (rateLimited) {
                        return;
                    }
                    humanDelay(10, 20);
                }
            } else {
                // 限制 N 次：每次浇 10g，间隔 8~18 秒
                for (int i = 0; i < limit; i++) {
                    if (rateLimited) {
                        return;
                    }
                    humanDelay(8, 18);
                    String s = GreenPlantRpcCall.plantWater("one");
                    if (s == null) {
                        break;
                    }
                    if (checkRateLimit(s)) {
                        return;
                    }
                    if (!new JSONObject(s).optBoolean("success")) {
                        break;
                    }
                    calls++;
                    total += 10;
                    Log.other(TAG + "🚿第" + calls + "/" + limit + "次浇水10g");
                }
            }
            if (rateLimited) {
                return;
            }
            if (total > 0) {
                Log.other(TAG + "✅浇水完成: " + calls + "次共" + total + "g（上限" + (limit <= 0 ? "不限" : limit + "次") + "）");
            } else {
                Log.other(TAG + "✅今天暂无可用浇水权限");
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#waterAll", t);
        }
    }

    /**
     * 限流退避：抓包确认支付宝返回 {"error":1009,"errorMessage":"人气太旺啦，请稍后再试"}
     * 命中后立刻置位 rateLimited，本轮不再抽奖/浇水，避免撞在风控窗口里继续加码。
     */
    private boolean checkRateLimit(String s) {
        if (s == null) {
            return false;
        }
        try {
            JSONObject jo = new JSONObject(s);
            int err = jo.optInt("error", -1);
            String tip = jo.optString("errorTip", "");
            String msg = jo.optString("errorMessage", jo.optString("resultDesc", ""));
            if (err == 1009 || "1009".equals(tip)
                    || msg.contains("人气太旺") || msg.contains("稍后再试") || msg.contains("操作频繁")) {
                rateLimited = true;
                Log.other(TAG + "⛔触发限流警告[" + err + " " + msg + "]，立即停止本轮操作，明天再试");
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 黑名单判断：勾选的任务代码命中即跳过 */
    private boolean isBlacklisted(String taskCode) {
        if (taskCode == null || taskCode.isEmpty() || greenPlantTaskBlacklist == null) {
            return false;
        }
        return greenPlantTaskBlacklist.getValue().contains(taskCode);
    }

    /** 拟人化随机延时（秒） */
    private void humanDelay(int minSec, int maxSec) {
        try {
            int sec = ThreadLocalRandom.current().nextInt(minSec, maxSec + 1);
            TimeUnit.SECONDS.sleep(sec);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
