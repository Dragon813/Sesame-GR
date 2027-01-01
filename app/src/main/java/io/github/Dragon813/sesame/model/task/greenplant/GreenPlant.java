package io.github.Dragon813.sesame.model.task.greenplant;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.ModelGroup;
import io.github.Dragon813.sesame.data.RuntimeInfo;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.StringModelField;
import io.github.Dragon813.sesame.data.task.ModelTask;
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
    /** 默认黑名单：下单/搜索下单/促销/积分兑换类商业任务，绝不自动执行 */
    private static final String DEFAULT_BLACKLIST = "ORDER,TASKSOUSUO,SQHP,AFTZC,MEMBER_POINT";

    private static BooleanModelField enableAutoWater;
    private static BooleanModelField enableGuangTask;
    private static BooleanModelField enableSubscribeTask;
    private static IntegerModelField maxWaterTimes;
    private static StringModelField taskBlacklist;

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
        modelFields.addField(enableAutoWater = new BooleanModelField("enableAutoWater", "自动浇完现有水滴", true));
        modelFields.addField(maxWaterTimes = new IntegerModelField("maxWaterTimes",
                "浇水次数上限(手动设置；消耗水滴权限次数，浇满1次算10次)", 30, 1, 999));
        modelFields.addField(taskBlacklist = new StringModelField("taskBlacklist",
                "任务黑名单(逗号分隔任务代码，命中一律不执行)", DEFAULT_BLACKLIST));
        return modelFields;
    }

    private static final String RAN_FLAG = "GreenPlant::ran";
    /** 跨进程的一天一次保护：支付宝主进程/推送进程各自持有内存 Status，需文件级标记兜底 */
    private static final String RUN_DATE_KEY = "greenPlantLastRunDate";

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
            humanDelay(2, 6);

            Log.other(TAG + "⌛进入活动（签到）");
            if (!signin()) {
                return;
            }

            // 做任务赚水滴
            doTasks();

            // 浇水
            if (enableAutoWater == null || !Boolean.FALSE.equals(enableAutoWater.getValue())) {
                waterAll();
            } else {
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

    /** 查询任务列表并做可自动完成的任务（黑名单外的 GUANG_TASK / SUBSCRIBE） */
    private void doTasks() {
        try {
            humanDelay(2, 5);
            String s = GreenPlantRpcCall.queryPlantTaskList();
            if (s == null) {
                Log.other(TAG + "❌任务列表无返回，跳过做任务");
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
                } else {
                    Log.other(TAG + "⏭️暂不支持自动完成任务[" + title + "](" + type + ")");
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#doTasks", t);
        }
    }

    /** 逛任务：先拉商品流（模拟浏览），再领奖励 */
    private void doGuangTask(String title, int water) {
        try {
            Log.other(TAG + "🛒开始逛任务[" + title + "]");
            GreenPlantRpcCall.queryFeedsItemList();
            humanDelay(4, 10);
            claimAward("GUANG_TASK", title, water);
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#doGuangTask", t);
        }
    }

    /** 领任务奖励 */
    private void claimAward(String awardType, String title, int water) {
        try {
            humanDelay(2, 6);
            String s = GreenPlantRpcCall.plantAward(awardType);
            if (s == null) {
                Log.other(TAG + "❌领奖接口无返回[" + title + "]");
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

    /** 把现有浇水权限浇完（受手动设置的次数上限约束）：先 ten（100g/次耗10次）再 one（10g/次耗1次），随机间隔拟人化 */
    private void waterAll() {
        try {
            int max = maxWaterTimes == null ? 30 : maxWaterTimes.getValue();
            int budget = max;
            int calls = 0;
            int total = 0;
            // 先按 100g 一次浇（页面上的“浇满”按钮方式），每次消耗 10 次权限
            while (budget >= 10) {
                String s = GreenPlantRpcCall.plantWater("ten");
                if (s == null || !new JSONObject(s).optBoolean("success")) {
                    break;
                }
                calls++;
                budget -= 10;
                total += 100;
                Log.other(TAG + "🚿浇水100g（剩余额度" + budget + "次）");
                humanDelay(2, 6);
            }
            // 剩余零头按 10g 一次浇
            while (budget >= 1) {
                String s = GreenPlantRpcCall.plantWater("one");
                if (s == null || !new JSONObject(s).optBoolean("success")) {
                    break;
                }
                calls++;
                budget -= 1;
                total += 10;
                Log.other(TAG + "🚿浇水10g（剩余额度" + budget + "次）");
                humanDelay(2, 6);
            }
            if (total > 0) {
                Log.other(TAG + "✅浇水完成: " + calls + "次调用共" + total + "g（额度上限" + max + "次）");
            } else {
                Log.other(TAG + "✅今天暂无可用浇水权限");
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#waterAll", t);
        }
    }

    /** 黑名单判断：支持中英文逗号/分号/空格分隔 */
    private boolean isBlacklisted(String taskCode) {
        if (taskCode == null || taskCode.isEmpty() || taskBlacklist == null) {
            return false;
        }
        String[] codes = taskBlacklist.getValue().split("[,，;；\\s]+");
        for (String c : codes) {
            if (taskCode.equals(c.trim())) {
                return true;
            }
        }
        return false;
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
