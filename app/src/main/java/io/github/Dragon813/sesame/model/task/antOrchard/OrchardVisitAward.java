package io.github.Dragon813.sesame.model.task.antOrchard;

import org.json.JSONObject;

import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.MessageUtil;
import io.github.Dragon813.sesame.util.Status;

/**
 * 芭芭农场「回访奖励」领取（组件入口 patch9Visit）。
 *
 * <p>从首页 / 桌面小组件进农场时只发一条 {@code com.alipay.antorchard.receiveOrchardVisitAward}：
 * <pre>
 * {"diversionSource":"patch9Visit","requestType":"NORMAL","sceneCode":"ORCHARD",
 *  "source":"ch_appcenter__chsub_9patch","version":"20261022.01"}
 * → {"canCollect":false,"manureCount":0,"needManualReceive":false,...}
 * </pre>
 * 注意三点：{@code diversionSource} 必须是 {@code patch9Visit}、探测请求<b>不带</b>
 * {@code manualReceive}、版本号用 {@code 20261022.01}，否则等于白发请求。
 *
 * <p>判定顺序：{@code canCollect=false} 直接落当日标记；{@code canCollect=true} 且
 * {@code needManualReceive=true} 才补一条 manualReceive=true；其余情况服务端已直接发放。
 */
public final class OrchardVisitAward {

    private static final String TAG = "OrchardVisitAward";

    /** 领取尝试（成功或明确无奖都落，避免每天多轮重复请求） */
    private static final String FLAG_CLAIM = "orchardVisitAward::claim";
    /** 「今日暂无可领」只提示一次 */
    private static final String FLAG_NOTICE = "orchardVisitAward::notice";

    private OrchardVisitAward() {
    }

    /** 领取组件回访奖励，每天一次。 */
    public static void claim(String userId) {
        if (Status.hasFlagToday(FLAG_CLAIM)) {
            return;
        }
        try {
            JSONObject probe = MessageUtil.newJSONObject(AntOrchardRpcCall.queryOrchardVisitAward());
            if (probe == null) {
                // 无返回不落标记，当天还有后续轮次
                Log.i(TAG, "回访奖励探测无返回");
                return;
            }
            if (!Boolean.TRUE.equals(MessageUtil.checkResultCode(TAG, probe))) {
                Status.flagToday(FLAG_CLAIM, userId);
                return;
            }
            if (!probe.optBoolean("canCollect", false)) {
                if (!Status.hasFlagToday(FLAG_NOTICE)) {
                    Log.record("芭芭农场🎁回访奖励[今日暂无可领]");
                    Status.flagToday(FLAG_NOTICE, userId);
                }
                Status.flagToday(FLAG_CLAIM, userId);
                return;
            }
            int manure = probe.optInt("manureCount", 0);
            if (probe.optBoolean("needManualReceive", false)) {
                JSONObject claim = MessageUtil.newJSONObject(AntOrchardRpcCall.receiveOrchardVisitAwardManual());
                if (claim == null) {
                    Log.i(TAG, "回访奖励领取无返回");
                    return;
                }
                if (!Boolean.TRUE.equals(MessageUtil.checkResultCode(TAG, claim))) {
                    Log.record("芭芭农场🎁回访奖励[领取失败"
                            + claim.optString("resultDesc", claim.optString("memo", "")) + "]");
                    return;
                }
                manure = claim.optInt("manureCount", manure);
            }
            if (manure > 0) {
                Log.farm("芭芭农场🎁回访#获得[" + manure + "g]");
            } else {
                Log.farm("芭芭农场🎁回访奖励[已领取]");
            }
            Status.flagToday(FLAG_CLAIM, userId);
        } catch (Throwable t) {
            Log.i(TAG, "claim err:");
            Log.printStackTrace(TAG, t);
        }
    }
}
