package io.github.Dragon813.sesame.model.task.antMember;

import org.json.JSONObject;

import io.github.Dragon813.sesame.mtop.AlisportsMtop;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.StringUtil;

/**
 * 芝麻粒乐游记(alisports「sesamedog」活动) MTOP 接口封装。
 *
 * <p>这类接口走宿主 MtopService 直调(alisports 体系), 不属于支付宝 ApplicationHook RPC,
 * 因此单独成类, 不并入 {@link AntMemberRpcCall}。
 */
public final class SesameLeYouJiRpcCall {

    private SesameLeYouJiRpcCall() {
    }

    private static final String LOG_TAG = "SesameLeYouJiRpcCall";
    private static final String SESAME_LE_YOU_JI_VERSION = "1.0";
    private static final String API_PAGEROUTE = "mtop.alisports.play.common.pageroute";
    private static final String API_INDEX = "mtop.alisports.play.sesamedog.index";
    private static final String API_FORWARD = "mtop.alisports.play.sesamedog.forward";
    private static final String API_LIST_RECORD = "mtop.alisports.play.sesamedog.listparticipateplayingrecord";
    private static final String API_CHANGE_RECORD = "mtop.alisports.play.sesamedog.changecurplayingrecord";

    /** 进入活动页(判定 routeRedirectType, 兼作活动可用性探测)。 */
    public static AlisportsMtop.Result pageroute() {
        try {
            JSONObject extra = new JSONObject();
            extra.put("chn", "");
            extra.put("version", SESAME_LE_YOU_JI_VERSION);
            JSONObject data = new JSONObject();
            data.put("extraData", extra.toString());
            data.put("visitSource", "");
            return AlisportsMtop.send(API_PAGEROUTE, SESAME_LE_YOU_JI_VERSION,
                    data.toString(), false, true);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 活动首页: 当前城市/站点/进度与活动积分。 */
    public static AlisportsMtop.Result index() {
        try {
            String token = AlisportsMtop.ensureToken(false);
            JSONObject extend = new JSONObject();
            extend.put("exposureNum", 0);
            extend.put("dogVersion", "3.0");
            JSONObject data = new JSONObject();
            data.put("accessToken", token);
            data.put("extendData", extend.toString());
            return AlisportsMtop.send(API_INDEX, SESAME_LE_YOU_JI_VERSION,
                    data.toString(), false, true);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 前进一次(消耗活动积分, 城市记录满额时返回上限提示)。 */
    public static AlisportsMtop.Result forward(String playingKey) {
        try {
            String token = AlisportsMtop.ensureToken(false);
            JSONObject extend = new JSONObject();
            extend.put("chn", "");
            JSONObject data = new JSONObject();
            data.put("accessToken", token);
            data.put("extendData", extend.toString());
            data.put("playingKey", playingKey == null ? "" : playingKey);
            return AlisportsMtop.send(API_FORWARD, SESAME_LE_YOU_JI_VERSION,
                    data.toString(), true, true);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 我参与过的游玩记录(每个记录独立计数)。 */
    public static AlisportsMtop.Result listRecords() {
        return AlisportsMtop.send(API_LIST_RECORD, SESAME_LE_YOU_JI_VERSION, "{}", false, true);
    }

    /** 切换当前游玩记录(城市/站点)。 */
    public static AlisportsMtop.Result changeRecord(String playingRecordId) {
        try {
            JSONObject data = new JSONObject();
            data.put("playingRecordId", playingRecordId == null ? "" : playingRecordId);
            return AlisportsMtop.send(API_CHANGE_RECORD, SESAME_LE_YOU_JI_VERSION,
                    data.toString(), false, true);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 完成活动内的一个任务弹窗: preDone → 停留 → done。
     *
     * @param waitMs 停留时长, 必须覆盖任务要求的浏览秒数(含余量)
     * @return done 是否成功
     */
    public static boolean completeTask(String taskId, long waitMs) {
        if (StringUtil.isEmpty(taskId)) {
            return false;
        }
        try {
            String body = "{\"taskId\":\"" + taskId + "\"}";
            AlisportsMtop.Result pre = AlisportsMtop.send(
                    "mtop.alisports.messi.taskcenter.preDone", SESAME_LE_YOU_JI_VERSION, body, true, true);
            Log.record("芝麻乐游: 任务开始上报 " + taskId + " -> "
                    + (pre == null ? "无响应" : pre.brief()));
            long sleep = Math.max(0L, Math.min(waitMs, 20000L));
            if (sleep > 0) {
                Thread.sleep(sleep);
            }
            AlisportsMtop.Result done = AlisportsMtop.send(
                    "mtop.alisports.activity.taskcenter.done", SESAME_LE_YOU_JI_VERSION, body, true, true);
            Log.record("芝麻乐游: 任务完成上报 " + taskId + " -> "
                    + (done == null ? "无响应" : done.brief()));
            return done != null && done.ok;
        } catch (Throwable t) {
            Log.error(LOG_TAG, "completeTask err: " + t);
            return false;
        }
    }
}
