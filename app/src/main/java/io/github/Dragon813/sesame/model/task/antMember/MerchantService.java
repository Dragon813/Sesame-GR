package io.github.Dragon813.sesame.model.task.antMember;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.Objects;

import io.github.Dragon813.sesame.data.RuntimeInfo;
import io.github.Dragon813.sesame.model.extensions.ExtensionsHandle;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.MessageUtil;
import io.github.Dragon813.sesame.util.RandomUtil;
import io.github.Dragon813.sesame.util.Status;
import io.github.Dragon813.sesame.util.TimeUtil;

public class MerchantService {
    private static final String TAG = MerchantService.class.getSimpleName();

    /** 拟人化随机延时（毫秒）：模拟真人浏览/点击间隔，避免请求过快触发风控 */
    private static void humanDelay(long minMs, long maxMs) {
        try {
            Thread.sleep(RandomUtil.nextInt((int) minMs, (int) maxMs));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static Boolean transcodeCheck() {
        // 1009 访问被拒绝（账号无商家权限/未开通）当天只提示一次，避免每轮重复请求
        if (Status.hasFlagToday("merchant::transcodeRejected")) {
            return false;
        }
        try {
            JSONObject jo = new JSONObject(MerchantServiceRpcCall.transcodeCheck());
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                if (jo.optInt("error") == 1009 || "1009".equals(jo.optString("errorTip"))) {
                    Status.flagToday("merchant::transcodeRejected");
                    Log.record("商家服务🏪访问被拒绝(1009)，当前账号无商家权限或未开通，今日不再重试");
                }
                return false;
            } jo = jo.getJSONObject("data"); if (jo.optBoolean("isOpened")) {
                return true;
            } Log.record("商家服务🏪未开通");
        } catch (Throwable t) {
            Log.error(TAG, "transcodeCheck err:"); Log.printStackTrace(TAG, t);
        } return false;
    }

    private static void zcjSignIn() {
        if (Status.hasFlagToday("zcj::signIn")) {
            return;
        }
        // 拟人化：每天在 08:00-21:00 内随机挑一个时刻签到，避免固定时间点触发风控
        if (!inRandomSignWindow()) {
            return;
        }
        try {
            JSONObject jo = new JSONObject(MerchantServiceRpcCall.zcjSignInQuery());
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return;
            } jo = jo.getJSONObject("data").getJSONObject("button");
            // status: UNRECEIVED RECEIVED
            boolean signed = Objects.equals("RECEIVED", jo.getString("status")); if (!signed) {
                // 拟人化：查询后停留几秒再点签到，模拟真人看页面再操作
                humanDelay(3000, 8000);
                jo = new JSONObject(MerchantServiceRpcCall.zcjSignInExecute());
                if (MessageUtil.checkSuccess(TAG, jo)) {
                    jo = jo.getJSONObject("data"); int todayReward = jo.getInt("todayReward");
                    String widgetName = jo.getString("widgetName");
                    Log.other("商家服务🏪完成[" + widgetName + "]#获得[" + todayReward + "商家积分]");
                    signed = true;
                }
            } if (signed) {
                Status.flagToday("zcj::signIn");
            }
        } catch (Throwable t) {
            Log.error(TAG, "zcjSignIn err:"); Log.printStackTrace(TAG, t);
        }
    }

    /** 今天是否已到随机签到时刻（08:00-21:00 内随机，落在执行窗口内）。 */
    private static boolean inRandomSignWindow() {
        long now = System.currentTimeMillis();
        long target = RuntimeInfo.getInstance().getLong("zcjSignTarget", 0);
        if (!isSameDay(target, now)) {
            Calendar startCal = Calendar.getInstance();
            startCal.set(Calendar.HOUR_OF_DAY, 8);
            startCal.set(Calendar.MINUTE, 0);
            startCal.set(Calendar.SECOND, 0);
            startCal.set(Calendar.MILLISECOND, 0);
            // 08:00 起随机 0~13 小时，确保签到时刻落在 08:00-21:00 窗口内
            target = startCal.getTimeInMillis() + RandomUtil.nextInt(0, 13 * 60 * 60 * 1000);
            RuntimeInfo.getInstance().put("zcjSignTarget", target);
        }
        return now >= target;
    }

    private static boolean isSameDay(long a, long b) {
        if (a <= 0) {
            return false;
        }
        Calendar ca = Calendar.getInstance();
        ca.setTimeInMillis(a);
        Calendar cb = Calendar.getInstance();
        cb.setTimeInMillis(b);
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR)
                && ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR);
    }

    /** 每日执行窗口：08:00-21:00，窗口外商家服务一律不执行 */
    private static boolean inRunWindow() {
        return TimeUtil.isNowAfterTimeStr("0800") && TimeUtil.isNowBeforeTimeStr("2100");
    }

    /** 窗口外跳过提示，一天只记一次避免刷屏 */
    private static void logOutOfWindowOnce() {
        if (!Status.hasFlagToday("merchant::outOfWindow")) {
            Status.flagToday("merchant::outOfWindow");
            Log.record("商家服务🏪当前不在执行窗口(08:00-21:00)，跳过本轮");
        }
    }

    public static void taskListQueryV2() {
        if (!inRunWindow()) {
            logOutOfWindowOnce();
            return;
        }
        zcjSignIn();
        // 拟人化：签完到停留几秒再逛任务列表
        humanDelay(3000, 6000);
        ExtensionsHandle.handleAlphaRequest("merchantService", "doHideTask", null);
        try {
            JSONObject jo = new JSONObject(MerchantServiceRpcCall.taskListQueryV2());
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return;
            } jo = jo.getJSONObject("data"); JSONArray ja = jo.getJSONArray("moduleList");
            for (int i = 0; i < ja.length(); i++) {
                jo = ja.getJSONObject(i); if (!Objects.equals("MORE", jo.getString("planCode"))) {
                    // planCode: SERVICE MORE
                    continue;
                } taskListProcessing(jo.getJSONArray("taskList"));
            }
        } catch (Throwable t) {
            Log.error(TAG, "taskListQueryV2 err:"); Log.printStackTrace(TAG, t);
        }
        // 拟人化：任务列表处理完，停留几秒再领积分球
        humanDelay(2000, 5000);
        ballQueryV1();
    }

    private static void taskListProcessing(JSONArray taskList) {
        try {
            for (int i = 0; i < taskList.length(); i++) {
                JSONObject task = taskList.getJSONObject(i);
                String status = task.getString("status");
                // UNRECEIVED PROCESSING NEED_RECEIVE
                if (Objects.equals("NEED_RECEIVE", status)) {
                    continue;
                } if (task.has("extendLog")) {
                    taskFinish(task);
                } else {
                    String actionCode = getActionCode(task);
                    if (!taskQueryByActionCode(actionCode)) {
                        continue;
                    } if (Objects.equals("UNRECEIVED", status)) {
                        if (!taskReceive(task)) {
                            continue;
                        }
                    }
                    // PROCESSING
                    taskActionProduce(task, actionCode);
                }
                // 拟人化：每个任务之间停留几秒
                humanDelay(2000, 5000);
            }
        } catch (Throwable t) {
            Log.error(TAG, "taskListProcessing err:"); Log.printStackTrace(TAG, t);
        }
    }

    private static void taskFinish(JSONObject task) {
        try {
            String bizId = task.getJSONObject("extendLog").getJSONObject("bizExtMap").getString("bizId");
            JSONObject jo = new JSONObject(MerchantServiceRpcCall.taskFinish(bizId));
            if (MessageUtil.checkSuccess(TAG, jo)) {
                String title = task.getString("title"); String reward = task.getString("reward");
                Log.other("商家服务🏪[" + title + "]#获得[" + reward + "商家积分]");
            }
        } catch (Throwable t) {
            Log.error(TAG, "taskListProcessing err:"); Log.printStackTrace(TAG, t);
        }
    }

    private static String getActionCode(JSONObject task) {
        String actionCode = null; try {
            JSONObject extInfo = task.getJSONObject("button").optJSONObject("extInfo");
            if (extInfo != null && extInfo.has("actionCode")) {
                actionCode = extInfo.getString("actionCode") + "_VIEWED"; ;
            } else if (task.has("sendPointImmediately")) {
                actionCode = task.getString("taskCode") + "_VIEWED";
            }
        } catch (Throwable t) {
            Log.error(TAG, "getActionCode err:"); Log.printStackTrace(TAG, t);
        } return actionCode;
    }

    private static Boolean taskQueryByActionCode(String actionCode) {
        if (actionCode == null) {
            return false;
        } try {
            JSONObject jo = new JSONObject(MerchantServiceRpcCall.taskQueryByActionCode(actionCode));
            return MessageUtil.checkSuccess(TAG, jo);
        } catch (Throwable t) {
            Log.error(TAG, "taskQueryByActionCode err:"); Log.printStackTrace(TAG, t);
        } return false;
    }

    private static Boolean taskReceive(JSONObject task) {
        try {
            String taskCode = task.getString("taskCode");
            JSONObject jo = new JSONObject(MerchantServiceRpcCall.taskReceive(taskCode));
            return MessageUtil.checkSuccess(TAG, jo);
        } catch (Throwable t) {
            Log.error(TAG, "taskReceive err:"); Log.printStackTrace(TAG, t);
        } return false;
    }

    private static void taskActionProduce(JSONObject task, String actionCode) {
        try {
            int count = task.getInt("target") - task.getInt("current");
            for (int i = 0; i < count; i++) {
                JSONObject jo = new JSONObject(MerchantServiceRpcCall.taskActionProduce(actionCode));
                if (MessageUtil.checkSuccess(TAG, jo)) {
                    String title = task.getString("title");
                    int target = task.getInt("target");
                    Log.other("商家服务🏪完成[" + title + "]"
                            + (target > 1 ? "（" + Math.min(target, task.getInt("current") + i + 1) + "/" + target + "）" : ""));
                }
                // 拟人化：随机间隔代替固定 5 秒
                humanDelay(4000, 9000);
            }
        } catch (Throwable t) {
            Log.error(TAG, "taskActionProduce err:"); Log.printStackTrace(TAG, t);
        }
    }

    private static void ballQueryV1() {
        try {
            JSONObject jo = new JSONObject(MerchantServiceRpcCall.ballQueryV1());
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return;
            } jo = jo.getJSONObject("data"); if (!jo.has("pointBalls")) {
                return;
            }             JSONArray pointBalls = jo.getJSONArray("pointBalls");
            for (int i = 0; i < pointBalls.length(); i++) {
                jo = pointBalls.getJSONObject(i);
                // 拟人化：逐个领取，间隔随机
                humanDelay(1000, 3000);
                ballReceive(jo.getString("id"), jo.getString("name"));
            }
        } catch (Throwable t) {
            Log.error(TAG, "ballQueryV1 err:"); Log.printStackTrace(TAG, t);
        }
    }

    private static void ballReceive(String ballId, String ballName) {
        try {
            JSONObject jo = new JSONObject(MerchantServiceRpcCall.ballReceive(ballId));
            if (MessageUtil.checkSuccess(TAG, jo)) {
                jo = jo.getJSONObject("data"); String pointReceived = jo.getString("pointReceived");
                Log.other("商家服务🏪领取[" + ballName + "]#获得[" + pointReceived + "商家积分]");
            }
        } catch (Throwable t) {
            Log.error(TAG, "ballReceive err:"); Log.printStackTrace(TAG, t);
        }
    }

    public static void merchantKMDK() {
        if (!inRunWindow()) {
            logOutOfWindowOnce();
            return;
        }
        if (TimeUtil.isNowAfterTimeStr("0800") && TimeUtil.isNowBeforeTimeStr("1200")) {
            merchantKMDKSignIn();
        } merchantKMDKSignUp();
    }

    private static void merchantKMDKSignIn() {
        try {
            JSONObject jo = new JSONObject(MerchantServiceRpcCall.KMDKQueryActivity());
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return;
            } if (Objects.equals("SIGN_IN_ENABLE", jo.getString("signInStatus"))) {
                String activityNo = jo.getString("activityNo");
                // 拟人化：查询后停留几秒再签到
                humanDelay(3000, 6000);
                jo = new JSONObject(MerchantServiceRpcCall.KMDKSignIn(activityNo));
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    Log.other("商家服务🏪[开门打卡签到成功]");
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "merchantKMDKSignIn err:"); Log.printStackTrace(TAG, t);
        }
    }

    private static void merchantKMDKSignUp() {
        if (Status.hasFlagToday("kmdk::signUp")) {
            return;
        } try {
            boolean hasSignUp = false; for (int i = 0; i < 5; i++) {
                JSONObject jo = new JSONObject(MerchantServiceRpcCall.KMDKQueryActivity());
                if (!MessageUtil.checkSuccess(TAG, jo)) {
                    continue;
                } String activityNo = jo.getString("activityNo");
                if (!Log.getFormatDate().replace("-", "").equals(activityNo.split("_")[2])) {
                    break;
                } else if (Objects.equals("SIGN_UP", jo.getString("signUpStatus"))) {
                    Log.record("开门打卡今日已报名！"); hasSignUp = true; break;
                } else if (Objects.equals("UN_SIGN_UP", jo.getString("signUpStatus"))) {
                    String activityPeriodName = jo.getString("activityPeriodName");
                    // 拟人化：报名前停留几秒
                    humanDelay(2000, 5000);
                    jo = new JSONObject(MerchantServiceRpcCall.KMDKSignUp(activityNo));
                    if (MessageUtil.checkSuccess(TAG, jo)) {
                        Log.other("商家服务🏪报名[" + activityPeriodName + "开门打卡]");
                        hasSignUp = true; break;
                    }
                }
                // 拟人化：随机间隔代替固定 500 毫秒
                humanDelay(2000, 4000);
            } if (hasSignUp) {
                Status.flagToday("kmdk::signUp");
            }
        } catch (Throwable t) {
            Log.error(TAG, "merchantKMDKSignUp err:"); Log.printStackTrace(TAG, t);
        }
    }
}
