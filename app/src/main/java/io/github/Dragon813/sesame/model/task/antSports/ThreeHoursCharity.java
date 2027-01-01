package io.github.Dragon813.sesame.model.task.antSports;

import org.json.JSONArray;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.RoundingMode;

import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.hook.AuthCodeHelper;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.Status;
import io.github.Dragon813.sesame.util.StringUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

/**
 * 3小时公益-健康能量捐赠自动任务, 由运动模块在「3小时公益 | 开启」时调用。
 *
 * <p>仅保留健康能量捐赠(每次 50 能量)功能: 每次捐赠后检查公益时是否增加,
 * 增加则继续, 不再增加则写入当日标记停止。接口参数根据抓包分析整理, 全部走接口, 不打开任何页面。
 */
public class ThreeHoursCharity {

    private static final String TAG = "ThreeHoursCharity";
    private static final String PREFIX = "能量公益🕒";
    private static final String APP_ID = "2019052265312523";
    private static final String FLAG_PREFIX = "3hours::";
    private static final int DONATE_ENERGY = 50;
    private static final int MAX_DONATE_TIMES = 10;

    private final BooleanModelField enabled =
            new BooleanModelField("threeHoursCharity", "3小时公益 | 开启", false);

    /** 把配置项挂到运动模块配置页。 */
    public void addFields(ModelFields modelFields) {
        modelFields.addField(enabled);
    }

    public BooleanModelField getEnabledField() {
        return enabled;
    }

    public void run() {
        Log.record(PREFIX + "开始执行");
        try {
            String uid = UserIdMap.getCurrentUid();
            if (Status.hasFlagToday(FLAG_PREFIX + "donateHealth")) {
                Log.i(TAG, PREFIX + "今日健康能量捐赠已处理，跳过");
                return;
            }
            ThreeHoursCharityRpcCall rpc = new ThreeHoursCharityRpcCall();
            String authCode = AuthCodeHelper.getAuthCode(APP_ID);
            if (StringUtil.isEmpty(authCode)) {
                Log.error(PREFIX + "未获取到登录授权");
                return;
            }
            if (!rpc.login(authCode)) {
                Log.i(TAG, PREFIX + "登录失败, 跳过本次任务");
                return;
            }
            doDonateHealth(rpc, uid);
        } catch (Throwable t) {
            Log.error(PREFIX + "run err: " + t);
            Log.printStackTrace(TAG, t);
        }
    }

    private void doDonateHealth(ThreeHoursCharityRpcCall rpc, String uid) {
        JSONObject resp = rpc.donateLabelList();
        if (!ThreeHoursCharityRpcCall.isOk(resp)) {
            return;
        }
        JSONArray dataArr = resp.optJSONArray("data");
        if (dataArr == null || dataArr.length() == 0) {
            return;
        }
        JSONObject firstData = dataArr.optJSONObject(0);
        JSONArray projectList = firstData == null ? null : firstData.optJSONArray("projectList");
        if (projectList == null || projectList.length() == 0) {
            return;
        }
        JSONObject project = projectList.optJSONObject(0);
        if (project == null) {
            return;
        }
        JSONObject variables = project.optJSONObject("variables");
        Object awardCharityTime = variables == null ? null : variables.opt("actionTypeAwardCharityTime");
        double remainPoints = jsNumber(project, "remainPoints");
        if (!isTruthy(awardCharityTime) || remainPoints < DONATE_ENERGY) {
            return;
        }
        int times = 0;
        while (times < MAX_DONATE_TIMES && remainPoints >= DONATE_ENERGY) {
            times++;
            JSONObject donateResp = rpc.donateProject(project.opt("id"));
            if (!ThreeHoursCharityRpcCall.isOk(donateResp)) {
                break;
            }
            double charityIncrease = charityRewardMinutes(donateResp);
            if (charityIncrease <= 0) {
                Log.record(PREFIX + "捐赠健康能量[" + DONATE_ENERGY + "]今日公益时已达上限");
                Status.flagToday(FLAG_PREFIX + "donateHealth", uid);
                break;
            }
            JSONObject donateData = donateResp.optJSONObject("data");
            if (donateData != null) {
                Log.other(PREFIX + "捐赠健康能量[" + jsStr(donateData.opt("userDonatedPoints"))
                        + "]获得[公益时+" + formatCharityHours(charityIncrease) + "]");
            }
            remainPoints -= DONATE_ENERGY;
        }
    }

    /** 从捐赠响应 rewards 中读取 WELFARE_TIME 的增量(单位: 分钟, 6 即 0.1 公益时)。 */
    private double charityRewardMinutes(JSONObject donateResp) {
        JSONObject data = donateResp == null ? null : donateResp.optJSONObject("data");
        JSONArray rewards = data == null ? null : data.optJSONArray("rewards");
        if (rewards == null) {
            return 0;
        }
        double total = 0;
        for (int i = 0; i < rewards.length(); i++) {
            JSONObject reward = rewards.optJSONObject(i);
            if (reward == null || !"WELFARE_TIME".equals(reward.optString("rewardCode", ""))) {
                continue;
            }
            if (!reward.optBoolean("granted", true)) {
                continue;
            }
            double quantity = jsNumber(reward, "quantity");
            if (isFinite(quantity)) {
                total += quantity;
            }
        }
        return total;
    }

    /** 把响应中的公益时分钟数(如 6 分钟)格式化为小时(0.1) */
    private static String formatCharityHours(double minutes) {
        BigDecimal hours = BigDecimal.valueOf(minutes)
                .divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP)
                .stripTrailingZeros();
        return hours.toPlainString();
    }

    private static boolean isFinite(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }

    private static String jsStr(Object value) {
        if (value == null) {
            return "null";
        }
        return String.valueOf(value);
    }

    private static boolean isTruthy(Object value) {
        if (value == null || value == JSONObject.NULL) {
            return false;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            return d != 0 && !Double.isNaN(d);
        }
        if (value instanceof String) {
            return !((String) value).isEmpty();
        }
        return true;
    }

    private static double jsNumber(JSONObject object, String key) {
        if (object == null || !object.has(key)) {
            return Double.NaN;
        }
        Object value = object.opt(key);
        if (value == null) {
            return 0;
        }
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        if (value instanceof Boolean) {
            return ((Boolean) value) ? 1 : 0;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return 0;
        }
        try {
            return Double.parseDouble(text);
        } catch (Throwable t) {
            return Double.NaN;
        }
    }
}
