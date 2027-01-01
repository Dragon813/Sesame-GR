package io.github.Dragon813.sesame.model.task.wanzhuan;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import org.json.JSONObject;

import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.ModelGroup;
import io.github.Dragon813.sesame.data.RuntimeInfo;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.Status;

/**
 * 玩赚支付宝：仅每日签到。
 * 接口来源：玩赚支付宝小程序抓包（alipay.membertangram.biz.rpc.newtaskcenter.*）。
 *
 * 签到链路说明（2027-01 抓包确认）：
 * 小程序页面打开后会自动走 alipay.security.antcaptcha.verify 安全校验，通过后带
 * bizNo + token 调用 doSign 完成签到；模块直接调 doSign 不带校验 token 会被
 * CAPTCHA_BLOCK 拦截。因此主方案为：用 alipays:// 链接打开小程序页面，由页面
 * 自身完成校验签到，再轮询 signStatusQuery 确认结果；直接 RPC 仅作兜底。
 */
public class WanzhuanAlipay extends ModelTask {
    private static final String TAG = "玩赚支付宝";
    /** 玩赚支付宝小程序 appId（由 XRiverActivity 启动 Intent 实测得到） */
    private static final String MINI_APP_ID = "2060090000285454";
    private static final String MINI_APP_URI = "alipays://platformapi/startapp?appId=" + MINI_APP_ID;
    /** 打开页面后等待自动签到的轮询次数与间隔 */
    private static final int SIGN_POLL_TIMES = 12;
    private static final long SIGN_POLL_INTERVAL_MS = 4000L;

    private static BooleanModelField enableDrawCard;

    @Override
    public String getName() {
        return "玩赚支付宝签到";
    }

    @Override
    public ModelGroup getGroup() {
        return ModelGroup.MEMBER;
    }

    @Override
    public ModelFields getFields() {
        ModelFields modelFields = new ModelFields();
        modelFields.addField(enableDrawCard = new BooleanModelField("enableDrawCard", "签到后自动抽卡领券", true));
        return modelFields;
    }

    @Override
    public Boolean check() {
        // 今日已成功签到则不再执行（一天一次）
        if (Status.hasFlagToday("Wanzhuan::sign")) {
            return false;
        }
        // 兜底接口被安全校验拦截（需真人拼图）时当天不再尝试，避免反复触发风控
        if (Status.hasFlagToday("Wanzhuan::captchaBlock")) {
            return false;
        }
        // 失败时至少间隔 1 小时再重试，避免每轮都打接口
        long last = RuntimeInfo.getInstance().getLong("wanzhuanAlipay", 0);
        boolean ready = System.currentTimeMillis() - last >= 60 * 60 * 1000L;
        if (ready) {
            Log.other(TAG + "▶签到模块触发执行");
        }
        return ready;
    }

    @Override
    public void run() {
        try {
            RuntimeInfo.getInstance().put("wanzhuanAlipay", System.currentTimeMillis());
            Log.other(TAG + "⌛开始查询签到状态");

            Boolean needSign = querySignStatus(true);
            if (needSign == null) {
                // 查询失败，不标记，下一轮再试
                Log.other(TAG + "❌签到状态查询失败，稍后重试");
                return;
            }
            if (!needSign) {
                // 今日已签到（含手动签过），标记当天完成
                Status.flagToday("Wanzhuan::sign");
                Log.other(TAG + "✅今日已签到，跳过（明天自动再签）");
                return;
            }

            // 主方案：打开小程序页面，由页面自身完成 antcaptcha 校验 + 签到
            if (openMiniProgramAndWaitSign()) {
                Status.flagToday("Wanzhuan::sign");
                Log.other(TAG + "✅签到成功（小程序页面自动签到）");
                if (enableDrawCard == null || !Boolean.FALSE.equals(enableDrawCard.getValue())) {
                    drawCardLoop();
                }
                return;
            }

            // 兜底：直接调 RPC（仅当缓存到有效 token 时才可能通过安全校验）
            Log.other(TAG + "⚠️页面打开后未检测到签到完成，尝试直接调用签到接口");
            if (doSign()) {
                Status.flagToday("Wanzhuan::sign");
                if (enableDrawCard == null || !Boolean.FALSE.equals(enableDrawCard.getValue())) {
                    drawCardLoop();
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "run err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /** 通过 alipays:// 链接打开玩赚小程序，并轮询签到状态确认是否完成 */
    private boolean openMiniProgramAndWaitSign() {
        try {
            Context ctx = ApplicationHook.getAlipayContext();
            if (ctx == null) {
                Log.other(TAG + "❌无法获取支付宝上下文，跳过打开小程序");
                return false;
            }
            Intent it = new Intent(Intent.ACTION_VIEW, Uri.parse(MINI_APP_URI));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            ctx.startActivity(it);
            Log.other(TAG + "📱已打开玩赚支付宝小程序，等待页面自动签到…");
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#打开小程序", t);
            return false;
        }
        for (int i = 0; i < SIGN_POLL_TIMES; i++) {
            try {
                Thread.sleep(SIGN_POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            Boolean need = querySignStatus(false);
            if (Boolean.FALSE.equals(need)) {
                return true;
            }
        }
        return false;
    }

    /** 查询签到状态：true=今日需签到，false=今日已签到，null=查询失败 */
    private Boolean querySignStatus(boolean logResult) {
        try {
            String s = WanzhuanAlipayRpcCall.signStatusQuery();
            if (s == null) {
                if (logResult) {
                    Log.other(TAG + "❌签到状态接口无返回(可能RPC桥未就绪)");
                }
                return null;
            }
            JSONObject jo = new JSONObject(s);
            if (!jo.optBoolean("success")) {
                if (logResult) {
                    Log.other(TAG + "🎯签到状态查询失败: " + jo.optString("resultDesc"));
                }
                return null;
            }
            JSONObject signInfo = jo.optJSONObject("signInfo");
            if (signInfo == null) {
                if (logResult) {
                    Log.other(TAG + "❌签到状态数据为空: " + s);
                }
                return null;
            }
            int accumulated = signInfo.optInt("accumulatedSignDay", 0);
            String buttonAction = signInfo.optString("buttonActionEnum", "");
            String buttonText = signInfo.optString("buttonText", "");
            // 签到后：todaySignedFlag=true、buttonActionEnum=DRAW_CARD（每日有惊喜）
            // 未签到：todaySignedFlag=false、buttonActionEnum=DO_SIGN（立即签到）
            boolean todaySigned = signInfo.optBoolean("todaySignedFlag", false);
            if (!signInfo.has("todaySignedFlag")) {
                // 兼容旧字段：UNCLICKABLE / DRAW_CARD 均视为已签到
                todaySigned = "UNCLICKABLE".equals(buttonAction) || "DRAW_CARD".equals(buttonAction);
            }
            if (logResult) {
                Log.other(TAG + "🎯累计签到" + accumulated + "天，" + buttonText + "，今日已签到=" + todaySigned);
            }
            return !todaySigned;
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    /** 执行签到，返回是否成功（兜底路径） */
    private boolean doSign() {
        try {
            String s = WanzhuanAlipayRpcCall.doSign();
            if (s == null) {
                Log.other(TAG + "❌签到接口无返回");
                return false;
            }
            JSONObject jo = new JSONObject(s);
            if (jo.optBoolean("success")) {
                String amount = jo.optString("signAmount", "");
                String unit = jo.optString("signAmountUnit", "元");
                Log.other(TAG + "🎯签到成功，获得" + amount + unit);
                return true;
            }
            String resultCode = jo.optString("resultCode");
            String resultDesc = jo.optString("resultDesc");
            if ("CAPTCHA_BLOCK".equals(resultCode)
                    || (resultDesc != null && resultDesc.contains("安全校验"))) {
                Status.flagToday("Wanzhuan::captchaBlock");
                Log.other(TAG + "⛔安全校验拦截(CAPTCHA_BLOCK)，今日停止尝试；请手动打开玩赚支付宝完成拼图验证后签到");
                return false;
            }
            Log.other(TAG + "🎯签到未完成: " + resultCode + " " + resultDesc);
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    /** 循环抽卡，直到无奖励或达到上限（抓包中一次签到后连续抽了 3 次） */
    private void drawCardLoop() {
        final int maxDraw = 5;
        for (int i = 0; i < maxDraw; i++) {
            try {
                String s = WanzhuanAlipayRpcCall.drawCard();
                if (s == null) {
                    return;
                }
                JSONObject jo = new JSONObject(s);
                if (!jo.optBoolean("success")) {
                    return;
                }
                JSONObject prize = jo.optJSONObject("prizeInfo");
                if (prize == null) {
                    return;
                }
                String title = prize.optString("title", "");
                String desc = prize.optString("benefitDesc", "");
                Log.other(TAG + "🎁抽卡[" + title + "]" + desc);
            } catch (Throwable t) {
                Log.printStackTrace(TAG, t);
                return;
            }
        }
    }
}
