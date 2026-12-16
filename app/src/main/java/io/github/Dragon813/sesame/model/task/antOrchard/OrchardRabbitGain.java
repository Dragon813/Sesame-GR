package io.github.Dragon813.sesame.model.task.antOrchard;

import org.json.JSONObject;

import java.util.Calendar;

import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.mtop.bridge.MtopCaller;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.Status;

/**
 * 芭芭农场「兔子自产肥料」收取。
 *
 * <p>支付宝 RPC {@code com.alipay.antorchard.extraInfoGet} 的回包不一定带 {@code selfProduct}，
 * 缺失时用淘宝 H5 通道 {@code mtop.tmall.farm.orchard.extra.get} 补查一次，取 {@code data.selfProduct}：
 * {@code amount / maxAmount=50 / speed=0.5}，即每秒产 0.5g、满 50g 封顶。
 *
 * <p>收取走 {@code mtop.tmall.farm.orchard.extra.set.security}，回包 {@code colletedAmount}
 * （服务端固定拼写）与 {@code amount} 归零即视为收成功。
 *
 * <p>频次：兔子约 100 秒满一次，按每天最多 8 次封顶；6 点前不动，与小队亲密度共用同一时间门禁。
 */
public final class OrchardRabbitGain {

    private static final String TAG = "OrchardRabbitGain";

    /** 收取接口：抓包里点兔子时唯一的一条业务请求 */
    private static final String API_COLLECT = "mtop.tmall.farm.orchard.extra.set.security";
    /** 快照来源：支付宝 RPC 不下发 selfProduct，只有这条淘宝 H5 接口有 */
    private static final String API_SNAPSHOT = "mtop.tmall.farm.orchard.extra.get";

    private static final String VERSION = "20260721.01";
    private static final String SOURCE = "ch_appcenter__chsub_9patch";
    /** 淘宝 H5 农场端标识 */
    private static final String TTID = "1568860058617@taobao_android_10.62.10";
    private static final String REFERER = "https://pages-fast.m.taobao.com/wow/z/hdwk/farm-ssr/tmfarm";

    /** 当日已收次数 */
    private static final String TAG_COUNT = "orchardRabbitGain::count";

    private static final int START_HOUR = 6;
    private static final int MAX_PER_DAY = 8;
    /** amount 是字符串（"50" / "0.00"），浮点比较留一点余量 */
    private static final double EPS = 0.01;

    private OrchardRabbitGain() {
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    private static String body() {
        return "{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"" + SOURCE
                + "\",\"version\":\"" + VERSION + "\"}";
    }

    private static String snapshotBody() {
        return "{\"from\":\"entry\",\"requestType\":\"NORMAL\",\"sceneCode\":\"FUGUO\",\"source\":\""
                + SOURCE + "\",\"version\":\"" + VERSION + "\"}";
    }

    private static double parseAmount(JSONObject self) {
        String raw = self.optString("amount", "");
        if (raw.isEmpty()) {
            return -1;
        }
        try {
            return Double.parseDouble(raw);
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 淘宝 H5 补查快照，只在支付宝 RPC 没给 {@code selfProduct} 时调用。
     *
     * @return {amount, maxAmount}，失败返回 null
     */
    private static double[] fetchSnapshot() {
        try {
            String raw = MtopCaller.call(ApplicationHook.getClassLoader(), API_SNAPSHOT, "1.0",
                    snapshotBody(), "{\"referer\":\"" + REFERER + "\"}", TTID, false, true, 15000);
            if (raw == null || raw.isEmpty()) {
                Log.i(TAG, "快照补查无返回");
                return null;
            }
            JSONObject data = new JSONObject(raw).optJSONObject("data");
            if (data == null) {
                Log.i(TAG, "快照补查 data 为空");
                return null;
            }
            JSONObject self = data.optJSONObject("selfProduct");
            if (self == null) {
                JSONObject extra = data.optJSONObject("extraData");
                self = extra == null ? null : extra.optJSONObject("selfProduct");
            }
            if (self == null) {
                Log.i(TAG, "快照补查无 selfProduct");
                return null;
            }
            double amount = parseAmount(self);
            int maxAmount = self.optInt("maxAmount", -1);
            Log.i(TAG, "快照补查 amount=" + amount + " max=" + maxAmount);
            return new double[]{amount, maxAmount};
        } catch (Throwable t) {
            Log.i(TAG, "快照补查失败: " + t);
            return null;
        }
    }

    /**
     * 按本轮快照决定收不收。快照缺失时先走淘宝 H5 补查一次。
     *
     * @param amount    本轮快照里的 {@code selfProduct.amount}，-1 表示快照缺失
     * @param maxAmount 本轮快照里的 {@code selfProduct.maxAmount}
     */
    public static void collect(double amount, int maxAmount) {
        // 支付宝 RPC 不给 selfProduct：缺失时用淘宝通道补一次；补查也失败就直接试收，
        // 靠回包 colletedAmount 判定，避免整天都不收。
        if (amount < 0 || maxAmount <= 0) {
            double[] snap = fetchSnapshot();
            if (snap != null) {
                amount = snap[0];
                maxAmount = (int) snap[1];
            }
        }
        if (amount >= 0 && maxAmount > 0 && amount + EPS < maxAmount) {
            Log.record("芭芭农场🐰兔子[未满" + fmt(amount) + "/" + maxAmount + "g]");
            return;
        }
        if (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) < START_HOUR) {
            Log.i(TAG, "跳过: " + START_HOUR + " 点前不收");
            return;
        }
        int used = Status.getCountToday(TAG_COUNT);
        if (used >= MAX_PER_DAY) {
            Log.record("芭芭农场🐰兔子[今日已收" + used + "次]");
            return;
        }
        try {
            String raw = MtopCaller.call(ApplicationHook.getClassLoader(), API_COLLECT, "1.0",
                    body(), "{\"referer\":\"" + REFERER + "\"}", TTID, true, true, 15000);
            if (raw == null || raw.isEmpty()) {
                Log.i(TAG, "collect 无返回, amount=" + amount);
                return;
            }
            JSONObject jo = new JSONObject(raw);
            JSONObject data = jo.optJSONObject("data");
            double collected = data == null ? 0 : data.optDouble("colletedAmount", 0);
            String left = data == null ? "" : data.optString("amount", "");
            boolean okRet = jo.optJSONArray("ret") != null
                    && jo.optJSONArray("ret").optString(0, "").startsWith("SUCCESS");
            // 回包字段拼写就是 colletedAmount（服务端固定写法）
            if (okRet && (collected > 0 || "0".equals(left) || "0.00".equals(left))) {
                int got = collected > 0 ? (int) collected : (int) amount;
                Log.farm("芭芭农场🐰兔子#收取[" + got + "g]");
                Status.setCountToday(TAG_COUNT, used + 1);
            } else {
                Log.record("芭芭农场🐰兔子收取未成功" + (data == null ? "无data" : data.toString()));
            }
        } catch (Throwable t) {
            Log.i(TAG, "collect err:");
            Log.printStackTrace(TAG, t);
        }
    }
}
