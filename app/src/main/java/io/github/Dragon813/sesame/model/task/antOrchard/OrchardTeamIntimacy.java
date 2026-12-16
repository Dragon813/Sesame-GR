package io.github.Dragon813.sesame.model.task.antOrchard;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.mtop.bridge.MtopCaller;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.MessageUtil;
import io.github.Dragon813.sesame.util.Status;

/**
 * 芭芭农场「小队亲密度礼包」领取。
 *
 * <p>队伍亲密度按 50 / 100 / 150 三档，对应 400 / 800 / 800g 肥料，合计 2000g：
 * <ul>
 *   <li>{@code team.getTeamTaskInfo} 的 {@code data.rewardList[]} 带
 *       {@code rewardIntimacy / rewardAmount / canReward / hasRewarded}</li>
 *   <li>{@code team.rewardTeamIntimacy} 无入参、恒返回 {@code data:{}}，
 *       成功与否只能靠「重查后 {@code totalTeamCanRewardAmount} 变少」判定</li>
 * </ul>
 *
 * <p>亲密度每天清零重算，凌晨那几轮队伍还是前一天的残值，所以固定 06:00 之后才动作，
 * 6 点前直接返回、不发任何请求。
 */
public final class OrchardTeamIntimacy {

    private static final String TAG = "OrchardTeamIntimacy";

    private static final String API_TEAM_INFO = "mtop.tmall.farm.orchard.team.getTeamTaskInfo";
    private static final String API_TEAM_REWARD = "mtop.tmall.farm.orchard.team.rewardTeamIntimacy";

    private static final String VERSION = "20260721.01";
    private static final String SOURCE = "ch_appcenter__chsub_9patch";
    private static final String TTID = "1568860058617@taobao_android_10.62.10";
    private static final String REFERER = "https://pages-fast.m.taobao.com/wow/z/hdwk/farm-ssr/tmfarm";

    private static final String FLAG_INTIMACY = "orchardTeamIntimacy::claim";

    /** 角色缓存：供换种判断队长/队员用，按账号隔离、跨轮次有效 */
    private static final String FLAG_ROLE_CAPTAIN = "orchardTeamRole::captain";
    private static final String FLAG_ROLE_MEMBER = "orchardTeamRole::member";

    /**
     * 队伍玩法接口在页面里挂 {@code sceneCode=FUGUO}，而 orchard 其它接口用 {@code ORCHARD}。
     * 这里按 [FUGUO, ORCHARD] × [GET, POST] 依次试，成功的组合记住，之后不再试错。
     */
    private static final String SCENE_FUGUO = "FUGUO";
    private static final String SCENE_ORCHARD = "ORCHARD";
    private static volatile String preferredScene = SCENE_FUGUO;
    private static volatile boolean preferredPost = false;

    private static final int CLAIM_FROM_HOUR = 6;
    /** 实测 3 档，留 2 轮余量；同时防止服务端异常返回导致死循环 */
    private static final int MAX_ROUNDS = 5;

    private OrchardTeamIntimacy() {
    }

    /**
     * 角色缓存 tag，按账号隔离。写入与读取共用同一套拼法，避免对不上。
     */
    public static String roleTag(boolean captain, String userId) {
        return (captain ? FLAG_ROLE_CAPTAIN : FLAG_ROLE_MEMBER)
                + (userId == null || userId.isEmpty() ? "" : "_" + userId);
    }

    private static String body(String scene) {
        return "{\"plantMode\":\"team\",\"requestType\":\"NORMAL\",\"sceneCode\":\"" + scene
                + "\",\"source\":\"" + SOURCE + "\",\"version\":\"" + VERSION + "\"}";
    }

    private static JSONObject call(String api, String scene, boolean post) {
        try {
            String raw = MtopCaller.call(ApplicationHook.getClassLoader(), api, "1.0", body(scene),
                    "{\"referer\":\"" + REFERER + "\"}", TTID, post, true, 15000);
            if (raw == null || raw.isEmpty()) {
                return null;
            }
            return new JSONObject(raw);
        } catch (Throwable t) {
            Log.i(TAG, "call err api=" + api + " scene=" + scene + " post=" + post + ": " + t);
            return null;
        }
    }

    private static boolean ok(JSONObject jo) {
        try {
            return Boolean.TRUE.equals(MessageUtil.checkResultCode(TAG, jo));
        } catch (Throwable t) {
            return false;
        }
    }

    private static String retOf(JSONObject jo) {
        JSONArray ret = jo == null ? null : jo.optJSONArray("ret");
        if (ret == null || ret.length() == 0) {
            return "无ret";
        }
        return ret.optString(0, "?");
    }

    /**
     * 查队伍信息：按 [FUGUO, ORCHARD] × [GET, POST] 依次试，成功的组合缓存下来。
     * 只在服务端明确回 {@code NotInTeamPlantError} 时才换组合，无返回直接留到下一轮。
     */
    private static JSONObject queryTeamInfo() {
        JSONObject first = call(API_TEAM_INFO, preferredScene, preferredPost);
        if (first == null || ok(first)) {
            return first;
        }
        if (!retOf(first).contains("NotInTeamPlantError")) {
            return first;
        }
        for (String scene : new String[]{SCENE_FUGUO, SCENE_ORCHARD}) {
            for (boolean post : new boolean[]{false, true}) {
                if (scene.equals(preferredScene) && post == preferredPost) {
                    continue;
                }
                JSONObject jo = call(API_TEAM_INFO, scene, post);
                if (jo != null && ok(jo)) {
                    preferredScene = scene;
                    preferredPost = post;
                    Log.record("芭芭农场👥亲密度[查询成功][" + scene + (post ? "/POST" : "/GET") + "]");
                    return jo;
                }
            }
        }
        return first;
    }

    private static int countCanReward(JSONArray rewardList) {
        if (rewardList == null || rewardList.length() == 0) {
            return 0;
        }
        int n = 0;
        for (int i = 0; i < rewardList.length(); i++) {
            JSONObject r = rewardList.optJSONObject(i);
            if (r != null && r.optBoolean("canReward", false) && !r.optBoolean("hasRewarded", true)) {
                n++;
            }
        }
        return n;
    }

    /**
     * 领取三档亲密度礼包。6 点前直接返回，不发任何请求。
     */
    public static void claim(String userId) {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (hour < CLAIM_FROM_HOUR) {
            return;
        }
        if (Status.hasFlagToday(FLAG_INTIMACY)) {
            return;
        }
        try {
            JSONObject info = queryTeamInfo();
            if (info == null) {
                // 无返回不落标记：当天还有后续轮次，下一轮再试
                return;
            }
            String ret = retOf(info);
            if (!ok(info)) {
                if (ret.contains("NotInTeamPlantError")) {
                    Log.record("芭芭农场👥亲密度[非合种队伍][跳过]");
                    Status.flagToday(FLAG_INTIMACY, userId);
                } else {
                    Log.record("芭芭农场⚠️亲密度[队伍查询失败" + ret + "]");
                }
                return;
            }
            JSONObject data = info.optJSONObject("data");
            if (data == null) {
                Status.flagToday(FLAG_INTIMACY, userId);
                return;
            }
            // 顺手落角色缓存：data.captain 是直接布尔值，供 teamMembers 缺失时兜底
            if (data.has("captain")) {
                boolean isCaptain = data.optBoolean("captain", false);
                Status.clearFlag(roleTag(!isCaptain, userId));
                Status.flagToday(roleTag(isCaptain, userId));
            }
            if (!data.optBoolean("enableIntimacy", false)) {
                Log.record("芭芭农场👥亲密度[队伍未开启]");
                Status.flagToday(FLAG_INTIMACY, userId);
                return;
            }
            int intimacy = data.optInt("intimacy", -1);
            int maxIntimacy = data.optInt("maxIntimacy", -1);
            int remain = data.optInt("totalTeamCanRewardAmount", 0);
            int pending = countCanReward(data.optJSONArray("rewardList"));
            if (pending <= 0 || remain <= 0) {
                Log.record("芭芭农场👥亲密度[今日无可领][" + intimacy + "/" + maxIntimacy + "]");
                Status.flagToday(FLAG_INTIMACY, userId);
                return;
            }

            int gained = 0;
            int rounds = 0;
            int left = remain;
            while (rounds < MAX_ROUNDS && left > 0) {
                rounds++;
                JSONObject resp = call(API_TEAM_REWARD, preferredScene, preferredPost);
                if (resp == null) {
                    Log.record("芭芭农场👥亲密度[领取无返回][已领" + gained + "g][下轮重试]");
                    if (gained > 0) {
                        Status.flagToday(FLAG_INTIMACY, userId);
                    }
                    return;
                }
                if (!ok(resp)) {
                    Log.record("芭芭农场⚠️亲密度[领取失败" + retOf(resp) + "][已领" + gained + "g]");
                    if (gained > 0) {
                        Status.flagToday(FLAG_INTIMACY, userId);
                    }
                    return;
                }
                // 回包 data 恒为空，只能重查额度比对
                JSONObject after = call(API_TEAM_INFO, preferredScene, preferredPost);
                JSONObject afterData = after == null ? null : after.optJSONObject("data");
                if (afterData == null) {
                    Log.record("芭芭农场👥亲密度[已发请求][额度未核对][停止]");
                    break;
                }
                int newLeft = afterData.optInt("totalTeamCanRewardAmount", left);
                if (newLeft >= left) {
                    Log.record("芭芭农场👥亲密度[额度未变" + left + "g][停止重试]");
                    break;
                }
                gained += left - newLeft;
                left = newLeft;
                if (countCanReward(afterData.optJSONArray("rewardList")) <= 0) {
                    break;
                }
            }

            if (gained > 0) {
                Log.farm("芭芭农场👥亲密度[领取" + gained + "g][亲密度" + intimacy + "/" + maxIntimacy
                        + "][剩余" + left + "g]");
                Status.flagToday(FLAG_INTIMACY, userId);
            } else if (left <= 0) {
                Status.flagToday(FLAG_INTIMACY, userId);
            } else {
                Log.record("芭芭农场👥亲密度[未领到][剩余" + left + "g][下轮重试]");
            }
        } catch (Throwable t) {
            Log.i(TAG, "claim err:");
            Log.printStackTrace(TAG, t);
        }
    }
}
