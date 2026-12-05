package io.github.Dragon813.sesame.model.task.otherTask;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.ModelGroup;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.model.base.TaskCommon;
import io.github.Dragon813.sesame.model.task.antMember.ParcelJourney;
import io.github.Dragon813.sesame.model.task.antMember.YouthPrivilege;
import io.github.Dragon813.sesame.util.JsonUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.MessageUtil;
import io.github.Dragon813.sesame.util.Status;
import io.github.Dragon813.sesame.util.TimeUtil;

/**
 * 其他任务模块（独立页签，受「开启其他任务」总开关控制）
 */
public class OtherTask extends ModelTask {

    private static final String TAG = OtherTask.class.getSimpleName();

    private BooleanModelField youthPrivilege;
    private BooleanModelField youthPrivilegeSignIn;
    private BooleanModelField youthPrivilegeTask;
    private BooleanModelField youthPrivilegeDraw;
    private BooleanModelField parcelJourney;
    private BooleanModelField zhuanGongFen;
    private BooleanModelField zhuanGongFenSignIn;
    private IntegerModelField zhuanGongFenInterval;

    // ===== 赚工分 =====

    /** 小时限流标记前缀：具体标记为 前缀+小时数，每小时一个独立标记 */
    private static final String FLAG_ZHUANGONGFEN_HOUR_PREFIX = "OtherTask::zhuanGongFenHour::";
    /** 当天已全部完成任务的标记 */
    private static final String FLAG_ZHUANGONGFEN_ALLDONE = "OtherTask::zhuanGongFenAllDone";
    /** 当天已签到标记 */
    private static final String FLAG_ZHUANGONGFEN_SIGNIN = "OtherTask::zhuanGongFenSignIn";

    /** 本轮是否已撞到风控验证（撞到就立刻停，不要连撞） */
    private boolean hitVerifyThisRound;

    @Override
    public String getName() {
        return "其他任务";
    }

    @Override
    public ModelGroup getGroup() {
        return ModelGroup.OTHER;
    }

    @Override
    public ModelFields getFields() {
        ModelFields modelFields = new ModelFields();
        modelFields.addField(youthPrivilege = new BooleanModelField("youthPrivilege", "青春特权", false));
        modelFields.addField(youthPrivilegeSignIn = new BooleanModelField("youthPrivilegeSignIn", "签到青春豆", false, "youthPrivilege"));
        modelFields.addField(youthPrivilegeTask = new BooleanModelField("youthPrivilegeTask", "青春任务", false, "youthPrivilege"));
        modelFields.addField(youthPrivilegeDraw = new BooleanModelField("youthPrivilegeDraw", "青春豆十连抽", false, "youthPrivilege"));
        modelFields.addField(parcelJourney = new BooleanModelField("parcelJourney", "我的快递 | 包裹游历裹粒橙", false));
        modelFields.addField(zhuanGongFen = new BooleanModelField("zhuanGongFen", "赚工分", false));
        modelFields.addField(zhuanGongFenSignIn = new BooleanModelField("zhuanGongFenSignIn", "赚工分 | 每日签到", true, "zhuanGongFen"));
        modelFields.addField(zhuanGongFenInterval = new IntegerModelField("zhuanGongFenInterval", "赚工分 | 任务间隔(毫秒)", 1500, 1500, 3000));
        return modelFields;
    }

    @Override
    public Boolean check() {
        if (TaskCommon.IS_ENERGY_TIME) {
            Log.other("任务暂停⏸️其他任务:当前为仅收能量时间");
            return false;
        }
        return true;
    }

    @Override
    public void run() {
        try {
            if (!Boolean.TRUE.equals(isEnable())) {
                return;
            }
            if (Boolean.TRUE.equals(youthPrivilege.getValue())) {
                YouthPrivilege.runTasks(
                        Boolean.TRUE.equals(youthPrivilegeSignIn.getValue()),
                        Boolean.TRUE.equals(youthPrivilegeTask.getValue()),
                        Boolean.TRUE.equals(youthPrivilegeDraw.getValue())
                );
            }
            if (Boolean.TRUE.equals(parcelJourney.getValue())) {
                ParcelJourney.runFromExtension();
            }
            if (Boolean.TRUE.equals(zhuanGongFen.getValue())) {
                runZhuanGongFen();
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    /** 赚工分：签到 + 做任务 */
    private void runZhuanGongFen() {
        // 签到：调 sign_in 组件，回包带 playSignInResultInfo 才是真的签上了
        if (Boolean.TRUE.equals(zhuanGongFenSignIn.getValue())
                && !Status.hasFlagToday(FLAG_ZHUANGONGFEN_SIGNIN)) {
            try {
                String signResp = OtherTaskRpcCall.jiaoFeiCardSignIn();
                if (signResp == null || signResp.isEmpty()) {
                    Log.other("赚工分📅签到失败：无响应");
                } else if (signResp.contains("playSignInResultInfo")
                        && signResp.contains("accumulativeSignInCount")) {
                    Status.flagToday(FLAG_ZHUANGONGFEN_SIGNIN);
                    int total = extractSignCount(signResp, "accumulativeSignInCount");
                    int cont = extractSignCount(signResp, "continuousSignInCount");
                    Log.other("赚工分📅签到成功"
                            + (total > 0 ? "（累计 " + total + " 天，连签 " + cont + " 天）" : ""));
                } else {
                    // 把服务端原话带出来，否则失败时完全看不出原因
                    String tip = signResp.length() > 200
                            ? signResp.substring(0, 200) + "..." : signResp;
                    Log.other("赚工分📅签到失败：" + tip);
                }
            } catch (Throwable th) {
                Log.error(TAG, "zhuanGongFenSignIn err:" + th);
            }
        }
        runZhuanGongFenTasks();
    }

    /** 赚工分：做任务 */
    private void runZhuanGongFenTasks() {
        // 按「小时」限流，不是按天：任务列表按小时刷新，
        // 凌晨那轮可能只有 1 个任务，后面几小时还会冒出新的。
        // 按天写死会漏掉后续刷新的任务。
        int currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (Status.hasFlagToday(FLAG_ZHUANGONGFEN_ALLDONE)
                || Status.hasFlagToday(FLAG_ZHUANGONGFEN_HOUR_PREFIX + currentHour)) {
            // 当天已全部做完，或本小时已处理过，不再请求
            return;
        }
        hitVerifyThisRound = false;
        try {
            String resp = OtherTaskRpcCall.jiaoFeiCardQueryTask();
            if (resp == null || resp.isEmpty()) {
                Log.i(TAG, "赚工分:查询无响应");
                return;
            }
            JSONObject jo = new JSONObject(resp);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            JSONArray taskList = (JSONArray) JsonUtil.getValueByPathObject(jo,
                    "components." + "independent_component_task_reward_01961455_independent_component_task_reward_query"
                            + ".content.playTaskOrderInfoList");
            if (taskList == null) {
                Log.i(TAG, "赚工分:无任务列表");
                markDoneForToday();
                return;
            }
            int done = 0;
            int pending = 0;
            Integer interval = zhuanGongFenInterval == null ? null : zhuanGongFenInterval.getValue();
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
                if (doZhuanGongFenTask(code)) {
                    done++;
                }
                if (hitVerifyThisRound) {
                    // 本轮撞到验证：立刻停止，不再继续做后面的任务
                    break;
                }
                TimeUtil.sleep(interval == null ? 1500 : interval);
            }
            if (pending == 0) {
                // 列表里没有任何待办 ⇒ 当天的活干完了，后续轮次不必再请求
                Log.other("赚工分🪙今日已全部完成");
                markDoneForToday();
                return;
            }
            if (hitVerifyThisRound) {
                // 本轮撞到验证：不写小时标记，下一轮直接重试（用户可能已手动过验证）
                Log.other("赚工分🪙本轮完成" + done + "个任务（待办" + pending + "个）因验证中断");
                return;
            }
            Log.other("赚工分🪙本轮完成" + done + "个任务（待办" + pending + "个）");
            // 记录本小时已处理，同一小时内不再重复
            Status.flagToday(FLAG_ZHUANGONGFEN_HOUR_PREFIX + currentHour);
        } catch (Throwable th) {
            Log.error(TAG, "runZhuanGongFenTasks err:" + th);
        }
    }

    /** 标记当天已无待办任务，后续轮次直接跳过 */
    private static void markDoneForToday() {
        Status.flagToday(FLAG_ZHUANGONGFEN_ALLDONE);
    }

    /** 单个任务：apply 拿 recordNo → process 提交。返回是否真的拿到工分。 */
    private boolean doZhuanGongFenTask(String code) {
        try {
            String applyResp = OtherTaskRpcCall.jiaoFeiCardApplyTask(code);
            if (applyResp == null || applyResp.isEmpty()) {
                return false;
            }
            JSONObject applyJo = new JSONObject(applyResp);
            if (isNeedVerify(applyJo)) {
                return false;
            }
            if (!MessageUtil.checkResultCode(TAG, applyJo)) {
                return false;
            }
            String recordNo = JsonUtil.getValueByPath(applyJo,
                    "components." + "independent_component_task_reward_01961455_independent_component_task_reward_apply"
                            + ".content.claimedTask.recordNo");
            if (recordNo == null || recordNo.isEmpty()) {
                return false;
            }
            String processResp = OtherTaskRpcCall.jiaoFeiCardProcessTask(code, recordNo);
            if (processResp == null || processResp.isEmpty()) {
                return false;
            }
            JSONObject processJo = new JSONObject(processResp);
            if (isNeedVerify(processJo)) {
                return false;
            }
            if (!MessageUtil.checkResultCode(TAG, processJo)) {
                return false;
            }
            JSONObject displayInfo = (JSONObject) JsonUtil.getValueByPathObject(processJo,
                    "components." + "independent_component_task_reward_01961455_independent_component_task_reward_process"
                            + ".content.processedTask.displayInfo");
            if (displayInfo != null) {
                Log.other("赚工分🪙[" + displayInfo.optString("activityName") + "]"
                        + displayInfo.optString("activityValue") + displayInfo.optString("activitySubTitle"));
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
            Log.other("赚工分⚠️触发风控验证，本轮中止，下轮再试");
            return true;
        }
        return false;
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
