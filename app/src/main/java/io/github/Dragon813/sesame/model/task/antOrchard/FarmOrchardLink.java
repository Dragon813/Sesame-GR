package io.github.Dragon813.sesame.model.task.antOrchard;

import org.json.JSONObject;

import io.github.Dragon813.sesame.model.task.antFarm.AntFarmRpcCall;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.MessageUtil;
import io.github.Dragon813.sesame.util.RandomUtil;
import io.github.Dragon813.sesame.util.Status;
import io.github.Dragon813.sesame.util.TimeUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

/**
 * 农场 · 庄园互通美食任务。
 *
 * <p>庄园气泡会下发一个「施肥一次领美食」的联动任务：用专属 source
 * {@code ZHUANGYUAN_QIPAO_GJSL} 查到 {@code rightsSendTask}，任务待办时施一次肥（消耗 600g），
 * 完成后领取美食道具。该任务与普通农场施肥共用当日次数，所以排在主施肥之前，
 * 一旦遇到次数用尽就打当日标记，不再每轮空跑。
 *
 * <p>219 道具模式下若只剩最后 1 次，则本轮让路、不打标记，留待下轮。
 */
public final class FarmOrchardLink {

    private static final String TAG = "FarmOrchardLink";

    /** 当日处理完标记：领取成功 / 未下发 / 次数用尽 / 已领取过，都算处理完 */
    private static final String FLAG_DONE = "FarmOrchardLink::done";

    private static final String SOURCE = "ZHUANGYUAN_QIPAO_GJSL";
    private static final String TASK_SCENE = "ANTFARM_ORCHARD_TASK_V2";
    private static final String TASK_TYPE = "CUISINE_TASK";

    private static final String STATUS_TODO = "TODO";
    private static final String STATUS_FINISHED = "FINISHED";
    private static final String STATUS_RECEIVED = "RECEIVED";

    private FarmOrchardLink() {
    }

    /**
     * 由施肥前调用。
     *
     * @param reserveLastWatering 219 道具模式需保留最后 1 次施肥：本轮只记日志、
     *                            不施肥也不打完成标记，留待下轮再补领
     */
    public static void start(String userId, boolean reserveLastWatering) {
        if (Status.hasFlagToday(FLAG_DONE)) {
            return;
        }
        if (userId == null || userId.isEmpty()) {
            userId = UserIdMap.getCurrentUid();
        }
        if (userId == null || userId.isEmpty()) {
            Log.i(TAG, "用户为空，跳过互通美食任务");
            return;
        }
        try {
            // 用庄园气泡身份进一次园，服务端才会把联动任务挂到本次会话上
            JSONObject enterJo = MessageUtil.newJSONObject(
                    AntFarmRpcCall.enterFarmBySource(userId, SOURCE));
            if (enterJo == null || !MessageUtil.checkResultCode(TAG, enterJo)) {
                Log.i(TAG, "进园无返回或失败，留待下轮");
                return;
            }
            TimeUtil.sleep(RandomUtil.delay());

            CuisineTask task = queryTask();
            if (task == null) {
                // 回包没有下发联动任务 = 今天没有这个玩法，别再反复查
                Log.record("芭芭农场📋联动[未下发]今日跳过");
                Status.flagToday(FLAG_DONE);
                return;
            }
            if (STATUS_RECEIVED.equals(task.status) || !TASK_TYPE.equals(task.taskId)) {
                Status.flagToday(FLAG_DONE);
                return;
            }

            if (STATUS_TODO.equals(task.status)) {
                // 219 只剩最后 1 次施肥机会时本轮让路，不施这一次也不打标记
                if (reserveLastWatering) {
                    Log.record("芭芭农场💩施肥[219保留][本轮让路]");
                    return;
                }
                if (!spreadOnce()) {
                    return;
                }
                TimeUtil.sleep(RandomUtil.delay());
                task = queryTask();
                if (task == null) {
                    return;
                }
            }
            if (STATUS_FINISHED.equals(task.status)) {
                claim();
            }
        } catch (Throwable t) {
            Log.i(TAG, "互通美食执行异常:");
            Log.printStackTrace(TAG, t);
        }
    }

    /** 查询联动任务状态，回包结构收敛成 {@link CuisineTask}。 */
    private static CuisineTask queryTask() {
        JSONObject jo = MessageUtil.newJSONObject(AntOrchardRpcCall.orchardLazyIndexForCuisine());
        if (jo == null || !MessageUtil.checkResultCode(TAG, jo)) {
            return null;
        }
        JSONObject rights = jo.optJSONObject("rightsSendTask");
        if (rights == null) {
            return null;
        }
        CuisineTask task = new CuisineTask();
        task.status = rights.optString("taskStatus", "");
        task.taskId = rights.optString("taskId", "");
        return task;
    }

    /**
     * 施一次肥推动任务。次数用尽时打当日标记，其它临时失败不打标记，留给下一轮。
     */
    private static boolean spreadOnce() {
        JSONObject jo = MessageUtil.newJSONObject(
                AntOrchardRpcCall.spreadManureForCuisine(readWua()));
        if (jo == null) {
            Log.i(TAG, "施肥无返回，留待下轮");
            return false;
        }
        if (MessageUtil.checkResultCode(TAG, jo)) {
            Log.record("芭芭农场💩施肥[600g]");
            return true;
        }
        String desc = jo.optString("resultDesc", jo.optString("desc", ""));
        if (desc.contains("次数已经用完") || desc.contains("次数用完")) {
            Log.record("芭芭农场💩施肥[次数用尽]");
            Status.flagToday(FLAG_DONE);
        } else {
            Log.record("芭芭农场💩施肥未成功[" + desc + "], 留待下轮");
        }
        return false;
    }

    /** 领取美食道具；回包里的美食名能解析就带上，解析不到不影响打标记。 */
    private static void claim() {
        JSONObject jo = MessageUtil.newJSONObject(
                AntOrchardRpcCall.receiveTaskAward(TASK_SCENE, TASK_TYPE));
        if (jo == null) {
            Log.i(TAG, "领取美食无返回，留待下轮");
            return;
        }
        int count = jo.optInt("incAwardCount", 1);
        if (MessageUtil.checkSuccess(TAG, jo) || count > 0) {
            Log.farm("芭芭农场🎁领取[" + parseFoodName(jo) + "]" + count + "份");
            Status.flagToday(FLAG_DONE);
        } else {
            Log.record("芭芭农场🎁领取未成功[" + jo.optString("desc", "") + "], 留待下轮");
        }
    }

    /** 美食名藏在 returnData 的多层 JSON 里，逐层兜底，取不到就用通称。 */
    private static String parseFoodName(JSONObject award) {
        String data = award.optString("returnData", "");
        if (data.isEmpty()) {
            return "美食";
        }
        try {
            JSONObject outer = new JSONObject(data);
            String inner = outer.optString("PROVIDE_RIGHTS_NEW", "");
            if (!inner.isEmpty()) {
                if (inner.startsWith("\"") && inner.endsWith("\"")) {
                    inner = inner.substring(1, inner.length() - 1);
                }
                String food = new JSONObject(inner.replace("\\\"", "\"")).optString("foodType", "");
                if (!food.isEmpty()) {
                    return food;
                }
            }
        } catch (Throwable ignored) {
            // 展示用字段，解析不了不影响领奖结果
        }
        return "美食";
    }

    /** 与农场施肥共用一份设备指纹池，取不到时留空由服务端兜底。 */
    private static String readWua() {
        try {
            String content = FileUtil.readFromFile(FileUtil.getWuaFile());
            if (content == null || content.trim().isEmpty()) {
                return "";
            }
            String[] lines = content.split("\n");
            for (String line : lines) {
                if (!line.trim().isEmpty()) {
                    return line.trim();
                }
            }
        } catch (Throwable ignored) {
            // 指纹非必需
        }
        return "";
    }

    /** 联动任务的结构化视图。 */
    private static final class CuisineTask {
        String status;
        String taskId;
    }
}
