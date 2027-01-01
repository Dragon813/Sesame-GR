package io.github.Dragon813.sesame.model.task.wanzhuan;

import org.json.JSONObject;

import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.ModelGroup;
import io.github.Dragon813.sesame.data.RuntimeInfo;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.Status;

/**
 * 玩赚支付宝：仅每日签到。
 * 接口来源：玩赚支付宝小程序抓包（alipay.membertangram.biz.rpc.newtaskcenter.*）。
 */
public class WanzhuanAlipay extends ModelTask {
    private static final String TAG = "玩赚支付宝";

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
        // 被安全校验拦截（需真人拼图）时当天不再尝试，避免反复触发风控
        if (Status.hasFlagToday("Wanzhuan::captchaBlock")) {
            return false;
        }
        // 签到失败时至少间隔 1 小时再重试，避免每轮都打接口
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

            Boolean needSign = querySignStatus();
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
            // 今日未签到，执行签到
            if (doSign()) {
                Status.flagToday("Wanzhuan::sign");
                // 签到成功后抽卡领券
                if (enableDrawCard == null || !Boolean.FALSE.equals(enableDrawCard.getValue())) {
                    drawCardLoop();
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "run err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /** 查询签到状态：true=今日需签到，false=今日已签到，null=查询失败 */
    private Boolean querySignStatus() {
        try {
            String s = WanzhuanAlipayRpcCall.signStatusQuery();
            if (s == null) {
                Log.other(TAG + "❌签到状态接口无返回(可能RPC桥未就绪)");
                return null;
            }
            JSONObject jo = new JSONObject(s);
            if (!jo.optBoolean("success")) {
                Log.other(TAG + "🎯签到状态查询失败: " + jo.optString("resultDesc"));
                return null;
            }
            JSONObject signInfo = jo.optJSONObject("signInfo");
            if (signInfo == null) {
                Log.other(TAG + "❌签到状态数据为空: " + s);
                return null;
            }
            int accumulated = signInfo.optInt("accumulatedSignDay", 0);
            String buttonAction = signInfo.optString("buttonActionEnum", "");
            String buttonText = signInfo.optString("buttonText", "");
            Log.other(TAG + "🎯累计签到" + accumulated + "天，" + buttonText);
            // UNCLICKABLE = 今日已签到
            return !"UNCLICKABLE".equals(buttonAction);
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    /** 执行签到，返回是否成功 */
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
