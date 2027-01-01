package io.github.Dragon813.sesame.model.task.antMember;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.concurrent.ThreadLocalRandom;

import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.util.JsonUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.MessageUtil;
import io.github.Dragon813.sesame.util.Status;
import io.github.Dragon813.sesame.util.TimeUtil;

/**
 * 赚工分(职业权益中心 job-right-center)自动任务, 由会员模块在「赚工分」开启时调用。
 *
 * <p>每日签到走 sign_in 组件(带固定 code); 任务按 query → apply(拿 recordNo) → process 提交,
 * 任务列表按小时刷新, 因此按小时限流; 遇到风控验证立即中止本轮。
 */
public class ZhuanGongFen {

    private static final String TAG = "ZhuanGongFen";

    /** 小时限流标记前缀：具体标记为 前缀+小时数，每小时一个独立标记 */
    private static final String FLAG_HOUR_PREFIX = "AntMember::zhuanGongFenHour::";
    /** 当天已全部完成任务的标记 */
    private static final String FLAG_ALL_DONE = "AntMember::zhuanGongFenAllDone";
    /** 当天已签到标记 */
    private static final String FLAG_SIGN_IN = "AntMember::zhuanGongFenSignIn";

    private final BooleanModelField enabled;
    private final BooleanModelField signIn;
    private final IntegerModelField interval;

    /** 本轮是否已撞到风控验证（撞到就立刻停，不要连撞） */
    private boolean hitVerifyThisRound;

    public ZhuanGongFen() {
        enabled = new BooleanModelField("zhuanGongFen", "赚工分", false);
        signIn = new BooleanModelField("zhuanGongFenSignIn", "赚工分 | 每日签到", false);
        interval = new IntegerModelField("zhuanGongFenInterval", "赚工分 | 任务基础间隔(毫秒,另加随机延时)", 1500, 1500, 3000);
    }

    /** 把配置项按顺序挂到会员模块的配置页。 */
    public void addFields(ModelFields modelFields) {
        modelFields.addField(enabled);
        modelFields.addField(signIn);
        modelFields.addField(interval);
    }

    public BooleanModelField getEnabledField() {
        return enabled;
    }

    /** 赚工分：签到 + 做任务 */
    public void run() {
        // 签到：调 sign_in 组件，回包带 playSignInResultInfo 才是真的签上了
        if (Boolean.TRUE.equals(signIn.getValue())
                && !Status.hasFlagToday(FLAG_SIGN_IN)) {
            try {
                // 拟人化：签到前随机停留，避免固定时刻直发请求
                humanDelay(3000, 8000);
                String signResp = AntMemberRpcCall.jiaoFeiCardSignIn();
                if (signResp == null || signResp.isEmpty()) {
                    Log.record("赚工分: 签到失败：无响应");
                } else if (signResp.contains("playSignInResultInfo")
                        && signResp.contains("accumulativeSignInCount")) {
                    Status.flagToday(FLAG_SIGN_IN);
                    int total = extractSignCount(signResp, "accumulativeSignInCount");
                    int cont = extractSignCount(signResp, "continuousSignInCount");
                    Log.other("去赚工分📅签到成功"
                            + (total > 0 ? "#累计[" + total + "天]#连签[" + cont + "天]" : ""));
                } else {
                    // 把服务端原话带出来，否则失败时完全看不出原因
                    String tip = signResp.length() > 200
                            ? signResp.substring(0, 200) + "..." : signResp;
                    Log.record("赚工分: 签到失败：" + tip);
                }
            } catch (Throwable th) {
                Log.error(TAG, "zhuanGongFenSignIn err:" + th);
            }
        }
        runTasks();
    }

    /** 赚工分：做任务 */
    private void runTasks() {
        // 按「小时」限流，不是按天：任务列表按小时刷新，
        // 凌晨那轮可能只有 1 个任务，后面几小时还会冒出新的。
        // 按天写死会漏掉后续刷新的任务。
        int currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (Status.hasFlagToday(FLAG_ALL_DONE)
                || Status.hasFlagToday(FLAG_HOUR_PREFIX + currentHour)) {
            // 当天已全部做完，或本小时已处理过，不再请求
            return;
        }
        hitVerifyThisRound = false;
        try {
            String resp = AntMemberRpcCall.jiaoFeiCardQueryTask();
            if (resp == null || resp.isEmpty()) {
                Log.record("赚工分: 查询无响应");
                return;
            }
            JSONObject jo = new JSONObject(resp);
            if (!Boolean.TRUE.equals(MessageUtil.checkResultCode(TAG, jo))) {
                return;
            }
            JSONArray taskList = (JSONArray) JsonUtil.getValueByPathObject(jo,
                    "components." + "independent_component_task_reward_01961455_independent_component_task_reward_query"
                            + ".content.playTaskOrderInfoList");
            if (taskList == null) {
                Log.record("赚工分: 无任务列表");
                markDoneForToday();
                return;
            }
            int done = 0;
            int pending = 0;
            Integer sleepMs = interval == null ? null : interval.getValue();
            for (int i = 0; i < taskList.length(); i++) {
                JSONObject task = taskList.getJSONObject(i);
                String status = task.optString("taskStatus");
                String advanceType = task.optString("advanceType");
                String code = task.optString("code");
                // finish = 已完成；eventPush = 事件推送型（不能主动提交）
                if ("finish".equals(status) || "eventPush".equals(advanceType) || code.isEmpty()) {
                    continue;
                }
                pending++;
                if (doTask(code)) {
                    done++;
                }
                if (hitVerifyThisRound) {
                    // 本轮撞到验证：立刻停止，不再继续做后面的任务
                    break;
                }
                // 拟人化：在设置的基础间隔上叠加随机抖动，避免固定节奏
                int baseMs = sleepMs == null ? 1500 : sleepMs;
                humanDelay(baseMs + 1000, baseMs + 4000);
            }
            if (pending == 0) {
                // 列表里没有任何待办 ⇒ 当天的活干完了，后续轮次不必再请求
                Log.record("去赚工分✅全部完成#今日无待办任务");
                markDoneForToday();
                return;
            }
            if (hitVerifyThisRound) {
                // 本轮撞到验证：不写小时标记，下一轮直接重试（用户可能已手动过验证）
                Log.record("去赚工分⚠️本轮完成任务[" + done + "个]#待办[" + pending + "个]#因验证中断");
                return;
            }
            Log.record("去赚工分🪙本轮完成任务[" + done + "个]#待办[" + pending + "个]");
            // 记录本小时已处理，同一小时内不再重复
            Status.flagToday(FLAG_HOUR_PREFIX + currentHour);
        } catch (Throwable th) {
            Log.error(TAG, "runZhuanGongFenTasks err:" + th);
        }
    }

    /** 标记当天已无待办任务，后续轮次直接跳过 */
    private static void markDoneForToday() {
        Status.flagToday(FLAG_ALL_DONE);
    }

    /** 单个任务：apply 拿 recordNo → process 提交。返回是否真的拿到工分。 */
    private boolean doTask(String code) {
        try {
            String applyResp = AntMemberRpcCall.jiaoFeiCardApplyTask(code);
            if (applyResp == null || applyResp.isEmpty()) {
                return false;
            }
            JSONObject applyJo = new JSONObject(applyResp);
            if (isNeedVerify(applyJo)) {
                return false;
            }
            if (!Boolean.TRUE.equals(MessageUtil.checkResultCode(TAG, applyJo))) {
                return false;
            }
            String recordNo = JsonUtil.getValueByPath(applyJo,
                    "components." + "independent_component_task_reward_01961455_independent_component_task_reward_apply"
                            + ".content.claimedTask.recordNo");
            if (recordNo == null || recordNo.isEmpty()) {
                return false;
            }
            // 拟人化：apply 与 process 之间停顿一下，像真人点完再看结果
            humanDelay(1000, 2500);
            String processResp = AntMemberRpcCall.jiaoFeiCardProcessTask(code, recordNo);
            if (processResp == null || processResp.isEmpty()) {
                return false;
            }
            JSONObject processJo = new JSONObject(processResp);
            if (isNeedVerify(processJo)) {
                return false;
            }
            if (!Boolean.TRUE.equals(MessageUtil.checkResultCode(TAG, processJo))) {
                return false;
            }
            JSONObject displayInfo = (JSONObject) JsonUtil.getValueByPathObject(processJo,
                    "components." + "independent_component_task_reward_01961455_independent_component_task_reward_process"
                            + ".content.processedTask.displayInfo");
            if (displayInfo != null) {
                Log.other("去赚工分🧾完成[" + displayInfo.optString("activityName") + "]#获得["
                        + displayInfo.optString("activityValue") + displayInfo.optString("activitySubTitle") + "]");
            }
            return true;
        } catch (Throwable th) {
            Log.error(TAG, "doZhuanGongFenTask err:" + th);
            return false;
        }
    }

    /**
     * 识别风控验证要求。
     *
     * <p>命中后必须立刻停：原来每 2 秒重试一次，一次能连撞十几发，
     * 等于持续向风控证明「这是脚本」。
     */
    private boolean isNeedVerify(JSONObject jo) {
        if (jo == null) {
            return false;
        }
        String text = jo.toString();
        if (text.contains("请进行验证") || text.contains("操作安全")) {
            hitVerifyThisRound = true;
            Log.record("赚工分: 触发风控验证，本轮中止，下轮再试");
            return true;
        }
        return false;
    }

    /** 拟人化随机延时（毫秒） */
    private static void humanDelay(int minMs, int maxMs) {
        try {
            TimeUtil.sleep(ThreadLocalRandom.current().nextInt(minMs, maxMs + 1));
        } catch (Throwable ignore) {
        }
    }

    /** 从签到响应里抠出某个计数字段的值，取不到返回 -1 */
    private static int extractSignCount(String resp, String key) {
        try {
            int idx = resp.indexOf("\"" + key + "\"");
            if (idx < 0) {
                return -1;
            }
            int colon = resp.indexOf(':', idx);
            if (colon < 0) {
                return -1;
            }
            int end = colon + 1;
            while (end < resp.length()
                    && (resp.charAt(end) == ' ' || resp.charAt(end) == '\t')) {
                end++;
            }
            int start = end;
            while (end < resp.length() && Character.isDigit(resp.charAt(end))) {
                end++;
            }
            if (end == start) {
                return -1;
            }
            return Integer.parseInt(resp.substring(start, end));
        } catch (Throwable ignore) {
            return -1;
        }
    }
}
