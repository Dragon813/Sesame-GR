package io.github.Dragon813.sesame.model.task.otherTask;

import org.json.JSONArray;
import org.json.JSONObject;

import io.github.Dragon813.sesame.hook.ApplicationHook;

/**
 * 「其他任务」用到的 programInvoke 系列 RPC。
 *
 * <p>赚工分（职业权益中心 job-right-center）走的是小程序组件调用：
 * 一次 {@code alipay.imasp.program.programInvoke} 里带上若干组件，
 * 组件名形如 {@code independent_component_xxx}，各组件有自己的入参。
 */
public class OtherTaskRpcCall {

    /** 赚工分活动（职业权益中心 job-right-center）的 operationParamIdentify */
    private static final String JOB_RIGHT_OPERATION_ID = "independent_component_program2024121902034600";

    /** 赚工分：任务列表查询组件 */
    private static final String JIAOFEI_QUERY_COMPONENT =
            "independent_component_task_reward_01961455_independent_component_task_reward_query";

    /** 赚工分：领取任务组件 */
    private static final String JIAOFEI_APPLY_COMPONENT =
            "independent_component_task_reward_01961455_independent_component_task_reward_apply";

    /** 赚工分：提交完成组件 */
    private static final String JIAOFEI_PROCESS_COMPONENT =
            "independent_component_task_reward_01961455_independent_component_task_reward_process";

    /** 赚工分：签到组件 */
    private static final String JIAOFEI_SIGNIN_COMPONENT =
            "independent_component_sign_in_01961456_independent_component_sign_in";

    /** 赚工分：签到组件固定 code（抓包实证） */
    private static final String JIAOFEI_SIGNIN_CODE = "SIG2025010702647012";

    private OtherTaskRpcCall() {
    }

    /**
     * 通用 programInvoke 入口。
     *
     * @param components 组件名字典，键为组件名、值为该组件的入参 JSONObject
     * @return 原始响应字符串；拼接失败返回 null
     */
    public static String programInvoke(JSONObject components) {
        try {
            JSONObject body = new JSONObject();
            body.put("channel", "job-right-center");
            body.put("operationParamIdentify", JOB_RIGHT_OPERATION_ID);
            body.put("source", "job-right-center");
            body.put("components", components);
            return ApplicationHook.requestString("alipay.imasp.program.programInvoke",
                    new JSONArray().put(body).toString());
        } catch (Throwable th) {
            return null;
        }
    }

    /** 赚工分：查询可做任务列表 */
    public static String jiaoFeiCardQueryTask() {
        try {
            JSONObject components = new JSONObject();
            components.put(JIAOFEI_QUERY_COMPONENT, new JSONObject());
            return programInvoke(components);
        } catch (Throwable th) {
            return null;
        }
    }

    /** 赚工分：领取单个任务（拿 recordNo） */
    public static String jiaoFeiCardApplyTask(String code) {
        try {
            JSONObject compBody = new JSONObject();
            compBody.put("code", code);
            JSONObject components = new JSONObject();
            components.put(JIAOFEI_APPLY_COMPONENT, compBody);
            return programInvoke(components);
        } catch (Throwable th) {
            return null;
        }
    }

    /** 赚工分：提交任务完成（拿工分） */
    public static String jiaoFeiCardProcessTask(String code, String recordNo) {
        try {
            JSONObject compBody = new JSONObject();
            compBody.put("code", code);
            compBody.put("outBizNo", System.currentTimeMillis());
            compBody.put("recordNo", recordNo);
            JSONObject components = new JSONObject();
            components.put(JIAOFEI_PROCESS_COMPONENT, compBody);
            return programInvoke(components);
        } catch (Throwable th) {
            return null;
        }
    }

    /**
     * 赚工分：执行签到。
     *
     * <p>真正的签到动作是调用 {@code ..._sign_in} 组件并带
     * <b>code=SIG2025010702647012</b>，回包里 {@code playSignInResultInfo}
     * 带 {@code accumulativeSignInCount / continuousSignInCount} 即签到后的结果。
     */
    public static String jiaoFeiCardSignIn() {
        try {
            JSONObject component = new JSONObject();
            component.put("code", JIAOFEI_SIGNIN_CODE);
            JSONObject components = new JSONObject();
            components.put(JIAOFEI_SIGNIN_COMPONENT, component);
            return programInvoke(components);
        } catch (Throwable th) {
            return null;
        }
    }
}
