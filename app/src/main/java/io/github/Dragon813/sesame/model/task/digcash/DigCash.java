package io.github.Dragon813.sesame.model.task.digcash;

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
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.Status;

/**
 * 挖金豆（会员-挖金豆玩法）：
 * 查询主状态（queryDigCashMain）→ 循环挖掘（dig，服务端随机给新人/聚宝盆/随机/小游戏/故事事件）→
 * 领聚宝盆累积（finishEvent TREASURE）→ 领浏览任务奖励（finishEvent TASK BROWSE）。
 *
 * 拟人化：每次挖掘间隔随机；一天只执行一次（Status 当日标记 + RuntimeInfo 文件兜底）。
 * 下单类任务（taskType=ORDER 等）不自动做，只做浏览类。
 */
public class DigCash extends ModelTask {
    private static final String TAG = "挖金豆";

    private static BooleanModelField enableTreasureClaim;
    private static BooleanModelField enableBrowseTask;
    private static IntegerModelField maxDigTimes;
    /** 不限次数时的安全挖掘上限，防止异常死循环 */
    private static final int SAFE_DIG_LIMIT = 30;
    /** 每次挖掘聚宝盆增加的金豆数（取自 treasureInfo.beansPerTime） */
    private int treasurePerDig = 0;
    /** 聚宝盆单次领取上限（取自 treasureInfo.singleLimit，服务端默认 100） */
    private int treasureSingleLimit = 100;
    /** 聚宝盆每日领取上限（取自 treasureInfo.totalDailyLimit，服务端默认 450） */
    private int treasureDailyLimit = 450;
    /** 今日已领取的聚宝盆金豆数 */
    private int treasureClaimedToday = 0;
    /** 聚宝盆当前累积估算值 */
    private int treasurePot = 0;
    /** 今日聚宝盆领取已达上限（领取失败后置位，本次运行不再尝试） */
    private boolean treasureClaimBlocked = false;

    private static final String RAN_FLAG = "DigCash::ran";
    /** 跨进程的一天一次保护（支付宝主进程/推送进程各自持有内存 Status，需文件级标记兜底） */
    private static final String RUN_DATE_KEY = "digCashLastRunDate";

    @Override
    public String getName() {
        return "挖金豆";
    }

    @Override
    public ModelGroup getGroup() {
        return ModelGroup.MEMBER;
    }

    @Override
    public ModelFields getFields() {
        ModelFields modelFields = new ModelFields();
        modelFields.addField(maxDigTimes = new IntegerModelField("maxDigTimes",
                "每日挖掘次数上限(0=不限)", 0, 0, 100));
        modelFields.addField(enableTreasureClaim = new BooleanModelField("enableTreasureClaim", "自动领取聚宝盆累积金豆", true));
        modelFields.addField(enableBrowseTask = new BooleanModelField("enableBrowseTask", "自动领取浏览任务金豆", true));
        return modelFields;
    }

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

            JSONObject main = queryMain();
            if (main == null) {
                return;
            }
            long beforeBeans = main.optJSONObject("baseInfo") == null
                    ? 0 : main.optJSONObject("baseInfo").optLong("totalBeans", 0);
            Log.other(TAG + "⛏️当前金豆" + beforeBeans + "个，开始挖掘");

            // 聚宝盆：满单次上限不领就不再累积，开挖前先领掉遗留
            JSONObject treasure = main.optJSONObject("treasureInfo");
            Log.other(TAG + "🏺聚宝盆状态: " + (treasure == null ? "未下发(今日无聚宝盆)" : treasure.toString()));
            treasurePerDig = treasure == null ? 0 : treasure.optInt("beansPerTime", 0);
            treasureSingleLimit = treasure == null || treasure.optInt("singleLimit", 0) <= 0
                    ? 100 : treasure.optInt("singleLimit");
            treasureDailyLimit = treasure == null || treasure.optInt("totalDailyLimit", 0) <= 0
                    ? 450 : treasure.optInt("totalDailyLimit");
            treasurePot = treasure == null ? 0 : treasure.optInt("currentBeans", 0);
            if (treasure != null && !treasure.optBoolean("canEarnToday", true)) {
                Log.other(TAG + "🏺聚宝盆今日" + treasureDailyLimit + "金豆额度已用完"
                        + "（盆里还剩" + treasurePot + "留到明天），今日不再领取");
                treasureClaimBlocked = true;
                treasurePot = 0;
            } else if (treasurePot > 0) {
                claimTreasure(treasurePot);
                treasurePot = 0;
            }

            // 挖完返回最新主状态，领聚宝盆剩余零头 + 浏览任务
            main = digLoop(beforeBeans);
            if (main == null) {
                return;
            }
            JSONObject treasureLeft = main.optJSONObject("treasureInfo");
            int leftBeans = treasureLeft == null ? 0 : treasureLeft.optInt("currentBeans", 0);
            if (leftBeans > 0) {
                claimTreasure(leftBeans);
            }
            claimBrowseTasks(main);

            JSONObject baseInfo = main.optJSONObject("baseInfo");
            if (baseInfo != null) {
                Log.other(TAG + "✅完成#当前金豆" + baseInfo.optLong("totalBeans", 0)
                        + "个，等级" + baseInfo.optInt("level", 0));
            }
        } catch (Throwable t) {
            Log.error(TAG, "run err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private JSONObject queryMain() {
        try {
            String s = DigCashRpcCall.queryDigCashMain();
            if (s == null) {
                Log.other(TAG + "❌接口无返回(可能RPC桥未就绪)，明天再试");
                return null;
            }
            JSONObject jo = new JSONObject(s);
            if (!jo.optBoolean("success")) {
                Log.other(TAG + "❌查询失败: " + jo.optString("resultDesc"));
                return null;
            }
            if (!jo.optBoolean("activityValid", false)) {
                Log.other(TAG + "⛔活动不可用(可能未开始或已结束)");
                return null;
            }
            return jo;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#queryMain", t);
            return null;
        }
    }

    /**
     * 循环挖掘：success=false 或 beansEarned<=0 视为挖完。
     * 注意：dig 回包中的 beansEarned 常为活动宣传数字（如「3元3件+3000」），
     * 并非真实到账，真实收益以 queryMain 的 baseInfo.totalBeans 差值为准。
     */
    private JSONObject digLoop(long beforeBeans) {
        try {
            int limit = maxDigTimes == null ? 0 : maxDigTimes.getValue();
            int cap = limit > 0 ? Math.min(limit, 100) : SAFE_DIG_LIMIT;
            int shown = 0;
            int digs = 0;
            while (digs < cap) {
                humanDelay(3, 8);
                String s = DigCashRpcCall.dig();
                if (s == null) {
                    break;
                }
                JSONObject jo = new JSONObject(s);
                if (!jo.optBoolean("success")) {
                    Log.other(TAG + "⛏️挖掘结束: " + jo.optString("resultDesc", jo.optString("resultCode")));
                    break;
                }
                int earned = jo.optInt("beansEarned", 0);
                if (earned <= 0) {
                    break;
                }
                digs++;
                shown += earned;
                String title = jo.optString("eventTitle", jo.optString("eventType", "挖掘"));
                Log.other(TAG + "⛏️" + title + "(展示+" + earned + ")");
                // 聚宝盆随挖掘累积，攒满单次上限立刻领取，否则不再增加
                if (treasurePerDig > 0) {
                    treasurePot += treasurePerDig;
                    if (treasurePot >= treasureSingleLimit) {
                        claimTreasureFull();
                    }
                }
            }
            JSONObject after = queryMain();
            JSONObject bi = after == null ? null : after.optJSONObject("baseInfo");
            if (bi != null) {
                long afterBeans = bi.optLong("totalBeans", beforeBeans);
                Log.other(TAG + "✅挖掘完成: " + digs + "次，真实到账 +" + (afterBeans - beforeBeans)
                        + "金豆(" + beforeBeans + "→" + afterBeans + ")，展示值累计" + shown);
            } else if (digs > 0) {
                Log.other(TAG + "✅挖掘完成: " + digs + "次（展示值累计" + shown + "，未能复核真实到账）");
            } else {
                Log.other(TAG + "✅今天暂无可挖掘次数");
            }
            return after;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#digLoop", t);
            return queryMain();
        }
    }

    /** 聚宝盆攒满：重新查主状态取服务端准确累积值，领掉后清零估算 */
    private void claimTreasureFull() {
        try {
            if (treasureClaimBlocked) {
                return;
            }
            JSONObject m = queryMain();
            JSONObject t = m == null ? null : m.optJSONObject("treasureInfo");
            if (t == null) {
                Log.other(TAG + "🏺聚宝盆状态未下发，跳过本次领取");
            } else if (!t.optBoolean("canEarnToday", true)) {
                Log.other(TAG + "🏺聚宝盆今日额度已领满，停止领取");
                treasureClaimBlocked = true;
            } else {
                int cur = t.optInt("currentBeans", 0);
                if (cur > 0) {
                    claimTreasure(cur);
                }
            }
            treasurePot = 0;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#claimTreasureFull", t);
        }
    }

    /** 领聚宝盆指定数额的金豆：按单次上限分块领取，达到每日上限自动停 */
    private void claimTreasure(int beans) {
        try {
            if (enableTreasureClaim != null && Boolean.FALSE.equals(enableTreasureClaim.getValue())) {
                return;
            }
            while (beans > 0 && !treasureClaimBlocked) {
                int chunk = Math.min(beans, treasureSingleLimit);
                humanDelay(2, 5);
                String s = DigCashRpcCall.finishEvent(chunk, "EVENT", "TREASURE", "TREASURE");
                if (s == null) {
                    Log.other(TAG + "❌聚宝盆领取无响应（RPC桥未就绪），今日不再尝试");
                    treasureClaimBlocked = true;
                    return;
                }
                JSONObject jo = new JSONObject(s);
                if (jo.optBoolean("success")) {
                    int earned = jo.optInt("beansEarned", chunk);
                    treasureClaimedToday += earned;
                    Log.other(TAG + "🏺领取聚宝盆 +" + earned + "金豆（今日已领" + treasureClaimedToday
                            + "/" + treasureDailyLimit + "）");
                    if (treasureDailyLimit > 0 && treasureClaimedToday >= treasureDailyLimit) {
                        Log.other(TAG + "🏺聚宝盆今日" + treasureDailyLimit + "金豆额度已领满");
                        treasureClaimBlocked = true;
                    }
                } else {
                    Log.other(TAG + "❌聚宝盆领取失败: " + jo.optString("resultDesc", jo.optString("resultCode"))
                            + "（今日不再尝试）");
                    treasureClaimBlocked = true;
                    return;
                }
                beans -= chunk;
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#claimTreasure", t);
        }
    }

    /** 领浏览类任务奖励（下单类 taskType=ORDER 不做） */
    private void claimBrowseTasks(JSONObject main) {
        try {
            if (enableBrowseTask != null && Boolean.FALSE.equals(enableBrowseTask.getValue())) {
                return;
            }
            JSONArray taskList = main.optJSONArray("taskList");
            if (taskList == null) {
                return;
            }
            for (int i = 0; i < taskList.length(); i++) {
                JSONObject task = taskList.optJSONObject(i);
                if (task == null) {
                    continue;
                }
                String taskType = task.optString("taskType", "");
                if (!"BROWSE".equals(taskType)) {
                    Log.other(TAG + "⏭️不自动做任务[" + task.optString("taskName", task.optString("taskId"))
                            + "](" + taskType + ")");
                    continue;
                }
                int beans = task.optInt("beansReward", 0);
                if (beans <= 0) {
                    continue;
                }
                humanDelay(2, 5);
                String s = DigCashRpcCall.finishEvent(beans, "TASK",
                        task.optString("taskId", task.optString("taskCode")), "BROWSE");
                if (s == null) {
                    continue;
                }
                JSONObject jo = new JSONObject(s);
                if (jo.optBoolean("success")) {
                    Log.other(TAG + "✅任务[" + task.optString("taskName", "") + "]领到"
                            + jo.optInt("beansEarned", beans) + "金豆");
                } else {
                    Log.other(TAG + "❌任务领奖失败[" + task.optString("taskName", "") + "]: "
                            + jo.optString("resultDesc", jo.optString("resultCode")));
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#claimBrowseTasks", t);
        }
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
