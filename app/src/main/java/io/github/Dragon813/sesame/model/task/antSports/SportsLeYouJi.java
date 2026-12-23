package io.github.Dragon813.sesame.model.task.antSports;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.mtop.AlisportsMtop;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.StringUtil;
import io.github.Dragon813.sesame.util.TimeUtil;

/**
 * 体育乐游记(alisports「dog」活动)自动任务, 由运动模块在「体育乐游记 | 开启」时调用。
 *
 * <p>能力: 前进刷城市进度、签到与任务中心领体力、自动完成浏览/点商品/首页返回类任务,
 * 顺带做天天开蚌、天天挖矿与刮刮乐状态探测, 全程走接口, 不打开任何页面。
 */
public class SportsLeYouJi {

    private static final String TAG = "SportsLeYouJi";

    /** 单轮前进次数的默认保护上限。 */
    private static final int DEFAULT_FORWARD_LIMIT = 200;
    /** 保护上限的硬顶。 */
    private static final int HARD_FORWARD_LIMIT = 2000;
    private static final int MAX_RECORDS_PER_ROUND = 20;
    /** 每前进 N 次拉一次 index, 校准体力余额并判断该城市是否走完。 */
    private static final int CALIBRATE_EVERY = 5;
    private static final long SWITCH_INTERVAL_MS = 800L;
    /** 前进之间的随机间隔, 放慢避免风控。 */
    private static final long FORWARD_INTERVAL_MIN_MS = 1200L;
    private static final long FORWARD_INTERVAL_MAX_MS = 2600L;

    private final BooleanModelField enabled;
    /** 体力获取: 跑前 refreshPoints 刷新结算 + 任务中心已完成任务一键领取。 */
    private final BooleanModelField autoGainPoints;
    /** 自动完成任务: 纯接口上报 + 点商品类静默上报。 */
    private final BooleanModelField autoDoTasks;
    /** 体力还有时自动切换到其他城市记录继续跑。 */
    private final BooleanModelField autoSwitchRecord;
    /** 单轮最多自动完成几个任务。 */
    private final IntegerModelField maxTaskPerRun;
    /** 单轮前进次数上限保护。 */
    private final IntegerModelField maxForwardPerRun;

    public SportsLeYouJi() {
        enabled = new BooleanModelField("sportsLeYouJi", "体育乐游记 | 开启", false);
        autoGainPoints = new BooleanModelField("sportsLeYouJiGainPoints", "体育乐游记 | 签到奖励", false);
        autoDoTasks = new BooleanModelField("sportsLeYouJiDoTasks", "体育乐游记 | 完成任务", false);
        autoSwitchRecord = new BooleanModelField("sportsLeYouJiSwitchRecord", "体育乐游记 | 切换城市", false);
        maxTaskPerRun = new IntegerModelField("sportsLeYouJiMaxTask", "乐游单轮最多完成任务数", 30, 1, 40);
        maxForwardPerRun = new IntegerModelField("sportsLeYouJiMaxForward", "乐游单轮前进次数上限",
                DEFAULT_FORWARD_LIMIT, 1, HARD_FORWARD_LIMIT);
    }

    /** 把配置项按顺序挂到运动模块的配置页。 */
    public void addFields(ModelFields modelFields) {
        modelFields.addField(enabled);
        modelFields.addField(autoGainPoints);
        modelFields.addField(autoDoTasks);
        modelFields.addField(autoSwitchRecord);
        modelFields.addField(maxTaskPerRun);
        modelFields.addField(maxForwardPerRun);
    }

    public BooleanModelField getEnabledField() {
        return enabled;
    }

    public void run() {
        try {
            Log.record("体育乐游🏃开始执行");
            Log.i(TAG, "开始 | " + AlisportsMtop.stateText());

            // 0) 路由探测: 活动改版/下线就别跑了
            AlisportsMtop.Result pageroute = SportsLeYouJiRpcCall.leYouJiPageroute();
            if (pageroute == null || !pageroute.ok) {
                Log.record("体育乐游⏸️活动探测失败");
                Log.i(TAG, "活动探测失败: " + (pageroute == null ? "无响应" : pageroute.brief()));
                return;
            }
            JSONObject routeBody = pageroute.body();
            String route = routeBody == null ? "" : routeBody.optString("routeRedirectType");
            if (!StringUtil.isEmpty(route) && !"DOG_HOME".equals(route) && !"APPLET_HOME".equals(route)) {
                Log.record("体育乐游⏸️活动暂不执行#路由=" + route);
                return;
            }

            // 1) 活动状态: 非 PLAYING 不前进
            AlisportsMtop.Result stateResult = SportsLeYouJiRpcCall.leYouJiPlayState();
            String playState = playStateOf(stateResult);
            if (StringUtil.isEmpty(playState)) {
                Log.record("体育乐游⏸️活动状态读取失败");
                Log.i(TAG, "活动状态读取失败: " + (stateResult == null ? "无响应" : stateResult.brief()));
                return;
            }
            if (!"PLAYING".equals(playState)) {
                if ("INITIALIZE".equals(playState)) {
                    Log.i(TAG, "活动状态=INITIALIZE, 尝试自动初始化(模拟进入活动页)");
                    boolean indexReady = initializePlay();
                    AlisportsMtop.Result afterInit = SportsLeYouJiRpcCall.leYouJiPlayState();
                    String afterState = playStateOf(afterInit);
                    if ("PLAYING".equals(afterState) || (StringUtil.isEmpty(afterState) && indexReady)) {
                        playState = "PLAYING";
                        Log.record("体育乐游🔄活动初始化成功");
                    }
                }
                if (!"PLAYING".equals(playState)) {
                    if ("INITIALIZE".equals(playState)) {
                        Log.record("体育乐游⏸️活动未初始化#请先在支付宝打开体育乐游记");
                    } else {
                        Log.record("体育乐游⏸️活动状态=" + playState + "#暂不执行");
                    }
                    return;
                }
            }

            // 2) 首页: 当前城市/记录/节点状态/体力
            AlisportsMtop.Result index = SportsLeYouJiRpcCall.leYouJiIndex();
            if (index == null || !index.ok) {
                Log.record("体育乐游⏸️首页读取失败");
                Log.i(TAG, "首页读取失败: " + (index == null ? "无响应" : index.brief()));
                return;
            }
            JSONObject indexBody = index.body();
            JSONObject playing = indexBody == null ? null : indexBody.optJSONObject("playingIndexResult");
            String nodeState = indexBody == null ? "" : indexBody.optString("nodeState");
            String playingId = playing == null ? "" : playing.optString("playingId");
            String cityName = "";
            JSONObject city = playing == null ? null : playing.optJSONObject("playingCity");
            if (city != null) {
                cityName = city.optString("cityName");
            }
            double currentProgress = playing == null ? -1 : playing.optDouble("progress", -1);
            int points = pointsOf(indexBody);
            int unit = singleConsumeOf(indexBody);
            int pointsBefore = points;
            Log.record("体育乐游🌆" + (StringUtil.isEmpty(cityName) ? "?" : cityName)
                    + "#体力" + (points < 0 ? "?" : String.valueOf(points))
                    + (currentProgress < 0 ? "" : "#进度" + percent(currentProgress)));
            Log.i(TAG, "当前城市=" + (StringUtil.isEmpty(cityName) ? "?" : cityName)
                    + " 记录=" + playingId + " 状态=" + nodeState
                    + " 体力=" + (points < 0 ? "?" : String.valueOf(points))
                    + " 单次消耗=" + unit
                    + (currentProgress < 0 ? "" : " 城市进度=" + percent(currentProgress)));
            if (!"PLAYING".equals(nodeState)) {
                Log.record("体育乐游⏸️节点状态=" + nodeState);
                return;
            }

            // 2.5) 天天开蚌 / 天天挖矿 / 刮刮乐: 纯接口玩法, 每天各做一次即可
            if (autoDoTasks.getValue()) {
                playClam();
                playMining();
                // 周周刮刮乐功能尚未实现(缺 bizCode 参数), 入口先注释
                // probeScratch();
            }

            // 3) 先领体力
            if (autoGainPoints.getValue()) {
                int supplied = supplyPoints(points, unit);
                if (supplied >= 0) {
                    points = supplied;
                }
            }
            if (points >= 0 && points < unit) {
                Log.record("体育乐游⏸️体力不足#" + points + "/" + unit + "#请先到活动页领取体力");
                return;
            }

            // 4) 参与记录: 一个记录=一个城市
            List<Record> records = listRecords(playingId, cityName);
            if (records.isEmpty()) {
                Log.record("体育乐游⏸️无可用游玩记录");
                return;
            }
            logRecords(records);

            int ceiling = maxForwardPerRun.getValue();
            int currentIndex = indexOf(records, playingId);
            List<Record> order;
            if (autoSwitchRecord.getValue()) {
                order = rotateFrom(records, currentIndex);
            } else {
                order = new ArrayList<>();
                if (currentIndex >= 0) {
                    order.add(records.get(currentIndex));
                } else {
                    order.add(records.get(0));
                }
                Log.record("体育乐游⏸️自动换城市已关闭");
            }

            String currentId = playingId;
            int totalForward = 0;
            int switched = 0;
            int consecutiveFail = 0;
            for (Record rec : order) {
                if (totalForward >= ceiling) {
                    Log.record("体育乐游⏸️达单轮前进上限#" + ceiling + "次");
                    break;
                }
                if (rec.finished) {
                    Log.record("体育乐游⏸️跳过[" + rec.label() + "]#已走完");
                    continue;
                }
                if (!rec.playingId.equals(currentId)) {
                    AlisportsMtop.Result change = SportsLeYouJiRpcCall.leYouJiChangeRecord(rec.playingId);
                    if (change == null || !change.ok) {
                        Log.record("体育乐游⚠️切换城市失败[" + rec.label() + "]");
                        Log.i(TAG, "切换失败: " + (change == null ? "无响应" : change.brief()));
                        continue;
                    }
                    currentId = rec.playingId;
                    switched++;
                    Log.record("体育乐游🔁切换城市[" + rec.label() + "]");
                    TimeUtil.sleep(SWITCH_INTERVAL_MS);
                }
                DrainResult dr = drain(rec, ceiling - totalForward, unit, points);
                points = dr.balance;
                totalForward += dr.done;
                if (dr.stopByPoints) {
                    Log.record("体育乐游⏸️体力耗尽");
                    break;
                }
                if (dr.hardFail) {
                    if (++consecutiveFail >= 2) {
                        Log.record("体育乐游⏸️接口连续失败");
                        break;
                    }
                } else {
                    consecutiveFail = 0;
                }
            }

            // 5) 跑完切回用户原来的当前城市
            if (autoSwitchRecord.getValue() && !StringUtil.isEmpty(playingId) && !playingId.equals(currentId)) {
                AlisportsMtop.Result back = SportsLeYouJiRpcCall.leYouJiChangeRecord(playingId);
                if (back != null && back.ok) {
                    Log.record("体育乐游🔁切回原城市[" + playingId + "]");
                }
            }

            // 6) 汇总
            if (totalForward == 0 && switched == 0) {
                Log.record("体育乐游⏸️无可前进城市#体力不足或已走完");
            } else {
                Log.record("体育乐游🏁本轮完成#切换" + switched + "#前进" + totalForward
                        + "#体力" + (pointsBefore < 0 ? "?" : String.valueOf(pointsBefore))
                        + "→" + (points < 0 ? "?" : String.valueOf(points)));
                Log.i(TAG, "记录情况 " + remainText(records));
            }
        } catch (Throwable t) {
            Log.error(TAG, "run err: " + t);
            Log.printStackTrace(TAG, t);
        }
    }

    /** 首次进入活动页的初始化: 调 index(服务端懒创建新人城市记录并把活动状态置为 PLAYING)。 */
    private boolean initializePlay() {
        AlisportsMtop.Result idx = SportsLeYouJiRpcCall.leYouJiIndex();
        TimeUtil.sleep(600L);
        if (idx == null || !idx.ok) {
            return false;
        }
        JSONObject body = idx.body();
        if (body == null) {
            return false;
        }
        String nodeState = body.optString("nodeState");
        return "PLAYING".equals(nodeState) || body.optJSONObject("playingIndexResult") != null;
    }

    // ═══════════════════════════ 领体力 ═══════════════════════════

    /** 跑前补给: 签到 + 刷新结算 + 任务中心盘点领取。返回结算后的体力(取不到 -1)。 */
    private int supplyPoints(int points, int unit) {
        Log.i(TAG, "跑前补给体力(签到+刷新结算) | 当前体力="
                + (points < 0 ? "?" : String.valueOf(points)));
        int result = -1;
        AlisportsMtop.Result sign = SportsLeYouJiRpcCall.leYouJiSign();
        if (sign == null) {
            Log.i(TAG, "签到无响应(继续用现有体力)");
        } else if (!sign.ok) {
            Log.i(TAG, "今日签到已完成或不可用(" + sign.brief() + ")");
        } else {
            JSONObject sb = sign.body();
            int base = sb == null ? -1 : toInt(sb.optString("basePoints"), -1);
            String signStatus = sb == null ? "" : sb.optString("signStatus");
            if (base >= 0) {
                if ("SIGNED".equals(signStatus)) {
                    Log.record("体育乐游📅签到[已签到]#体力+" + base);
                } else {
                    Log.other("体育乐游📅签到成功#体力+" + base);
                }
            } else {
                Log.i(TAG, "每日签到已处理");
            }
        }
        claimDailySignPit();
        AlisportsMtop.Result refresh = SportsLeYouJiRpcCall.leYouJiRefreshPoints();
        if (refresh == null) {
            Log.record("体育乐游⚠️刷新体力失败#无响应");
        } else if (!refresh.ok) {
            Log.record("体育乐游⚠️刷新体力失败");
            Log.i(TAG, "刷新体力失败: " + refresh.brief());
        } else {
            JSONObject body = refresh.body();
            int p = pointsOf(body);
            int u = body == null ? unit : toInt(body.optString("singleConsumePoints"), unit);
            if (p >= 0) {
                result = p;
            }
            Log.record("体育乐游⚡体力结算#体力" + (p < 0 ? "?" : String.valueOf(p)));
            Log.i(TAG, "刷新结算后 体力=" + (p < 0 ? "?" : String.valueOf(p))
                    + " 单次消耗=" + u
                    + (points >= 0 && p >= 0 ? "(本次结算 " + (p - points) + ")" : ""));
        }
        int afterTask = supplyByTaskCenter(result >= 0 ? result : points);
        if (afterTask >= 0) {
            result = afterTask;
        }
        return result;
    }

    /** 连签组件每日签到: 今天没签才签, 已签直接跳过。 */
    private void claimDailySignPit() {
        final int activityId = toInt(SportsLeYouJiRpcCall.LE_YOU_JI_SIGN_ACTIVITY_ID, -1);
        if (activityId <= 0) {
            return;
        }
        AlisportsMtop.Result r = SportsLeYouJiRpcCall.leYouJiSignPits(SportsLeYouJiRpcCall.LE_YOU_JI_SIGN_ACTIVITY_ID);
        if (r == null || !r.ok) {
            Log.i(TAG, "连签状态读取失败(" + (r == null ? "无响应" : r.brief()) + "), 跳过");
            return;
        }
        JSONObject d = r.body();
        if (d == null) {
            return;
        }
        int periodId = d.optInt("periodId", -1);
        if (periodId <= 0) {
            Log.i(TAG, "连签未取到 periodId, 跳过");
            return;
        }
        boolean todaySigned = false;
        String todayTitle = "";
        JSONArray pits = d.optJSONArray("signPits");
        if (pits != null) {
            for (int i = 0; i < pits.length(); i++) {
                JSONObject p = pits.optJSONObject(i);
                if (p != null && p.optBoolean("isTodayPit", false)) {
                    todaySigned = p.optBoolean("signed", false);
                    todayTitle = p.optString("title", "");
                    break;
                }
            }
        }
        if (todaySigned) {
            Log.i(TAG, "连签今日已签 | " + d.optString("periodName", "")
                    + " 已签 " + d.optString("signCount", "?") + " 天");
            return;
        }
        AlisportsMtop.Result s = SportsLeYouJiRpcCall.leYouJiDoSign(activityId, periodId);
        if (s != null && s.ok) {
            JSONObject sd = s.body();
            String got = "";
            if (sd != null) {
                JSONObject benefit = sd.optJSONObject("signBenefit");
                if (benefit != null) {
                    got = benefit.optString("title", "");
                }
            }
            Log.other("体育乐游📅连签成功[" + (got.isEmpty() ? (todayTitle.isEmpty() ? "" : todayTitle) : got)
                    + "]#" + d.optString("periodName", "") + "第" + (d.optInt("signCount", 0) + 1) + "天");
        } else {
            Log.record("体育乐游⚠️连签失败");
            Log.i(TAG, "连签失败: " + (s == null ? "无响应" : s.brief()));
        }
    }

    /** 任务中心盘点 + 自动完成浏览类任务 + 可选领取; 返回领取后的体力, 取不到 -1。 */
    private int supplyByTaskCenter(int beforePoints) {
        AlisportsMtop.Result r = SportsLeYouJiRpcCall.leYouJiTaskModuleInfo();
        if (r == null || !r.ok) {
            Log.record("体育乐游⚠️任务中心读取失败");
            Log.i(TAG, "任务中心读取失败: " + (r == null ? "无响应" : r.brief()) + ", 跳过任务体力盘点");
            return -1;
        }
        List<SportsLeYouJiRpcCall.LeYouJiTask> tasks = SportsLeYouJiRpcCall.leYouJiParseTasks(r);
        if (tasks.isEmpty()) {
            Log.i(TAG, "任务中心暂无任务");
            return -1;
        }
        logTaskInventory(r, tasks, "任务中心");
        List<SportsLeYouJiRpcCall.LeYouJiTask> beforeTasks = new ArrayList<>(tasks);

        int completedByApi = 0;
        int completedByJump = 0;
        if (autoDoTasks.getValue()) {
            completedByApi = completeBrowsableTasks(tasks);
            completedByJump = completeExternalByCombo(tasks, maxTaskPerRun.getValue());
        }
        if (completedByApi + completedByJump > 0) {
            // 服务端落库有延迟, 等一会儿再拉, 让完成状态先落库
            TimeUtil.sleep(15000L);
            AlisportsMtop.Result refreshed = SportsLeYouJiRpcCall.leYouJiTaskModuleInfo();
            if (refreshed != null && refreshed.ok) {
                r = refreshed;
                tasks = SportsLeYouJiRpcCall.leYouJiParseTasks(r);
                logTaskInventory(r, tasks, "完成任务后刷新");
                logServerVerdict(beforeTasks, tasks);
            }
        }

        List<SportsLeYouJiRpcCall.LeYouJiTask> claimable = new ArrayList<>();
        int pending = 0;
        int pendingPoints = 0;
        for (SportsLeYouJiRpcCall.LeYouJiTask task : tasks) {
            if (!task.claimed() && task.done()) {
                pending++;
                pendingPoints += task.reward;
                claimable.add(task);
            }
        }
        if (claimable.isEmpty()) {
            return -1;
        }
        if (!autoGainPoints.getValue()) {
            Log.record("体育乐游⏸️待领取任务" + pending + "个(约" + pendingPoints + "体力)");
            return -1;
        }
        int gotPoints = 0;
        int gotKabi = 0;
        int failed = 0;
        for (SportsLeYouJiRpcCall.LeYouJiTask task : claimable) {
            AlisportsMtop.Result claim = SportsLeYouJiRpcCall.leYouJiClaimTaskReward(task.taskId);
            if (claim != null && claim.ok) {
                int p = SportsLeYouJiRpcCall.leYouJiClaimedPoints(claim);
                int k = SportsLeYouJiRpcCall.leYouJiClaimedKabi(claim);
                if (p > 0) {
                    gotPoints += p;
                }
                if (k > 0) {
                    gotKabi += k;
                }
                Log.other("体育乐游🎁领取[" + task.title + "]#获得[" + (p >= 0 ? p + "体力" : "?")
                        + (k > 0 ? "+" + k + "卡币" : "") + "]");
                TimeUtil.sleep(1500L);
            } else if (SportsLeYouJiRpcCall.leYouJiIsAlreadyClaimed(claim)) {
                Log.i(TAG, "任务已领取过, 跳过(" + task.title + ")");
            } else {
                failed++;
                Log.record("体育乐游⚠️领取失败[" + task.title + "]");
                Log.i(TAG, "领取任务奖励失败: " + (claim == null ? "无响应" : claim.brief()));
            }
        }
        if (claimable.size() > 1) {
            Log.record("体育乐游🎁领奖汇总#任务" + claimable.size() + "#体力+" + gotPoints
                    + (gotKabi > 0 ? "#卡币+" + gotKabi : "")
                    + (failed > 0 ? "#失败" + failed : ""));
        }
        AlisportsMtop.Result again = SportsLeYouJiRpcCall.leYouJiRefreshPoints();
        if (again != null && again.ok) {
            int p = pointsOf(again.body());
            if (p >= 0) {
                Log.i(TAG, "领取后再结算 体力=" + p);
                return p;
            }
        }
        if (beforePoints >= 0 && gotPoints > 0) {
            int estimated = beforePoints + gotPoints;
            Log.i(TAG, "领取后再结算接口未返回体力, 按 领前" + beforePoints + "+领取" + gotPoints + " 估算为 " + estimated);
            return estimated;
        }
        return -1;
    }

    /** 对比跑之前/跑之后的任务, 只把服务端真的记了数的算完成。 */
    private void logServerVerdict(List<SportsLeYouJiRpcCall.LeYouJiTask> before,
                                  List<SportsLeYouJiRpcCall.LeYouJiTask> after) {
        if (before == null || after == null || before.isEmpty()) {
            return;
        }
        Map<String, SportsLeYouJiRpcCall.LeYouJiTask> now = new HashMap<>();
        for (SportsLeYouJiRpcCall.LeYouJiTask t : after) {
            now.put(t.taskId, t);
        }
        int counted = 0;
        StringBuilder list = new StringBuilder();
        for (SportsLeYouJiRpcCall.LeYouJiTask old : before) {
            if (old.done() || old.claimed()) {
                continue;
            }
            SportsLeYouJiRpcCall.LeYouJiTask cur = now.get(old.taskId);
            if (cur == null) {
                continue;
            }
            boolean gained = cur.finishCount > old.finishCount || cur.done();
            if (gained) {
                counted++;
                if (list.length() < 300) {
                    list.append(list.length() > 0 ? "、" : "").append(old.title);
                }
            }
        }
        if (counted > 0) {
            Log.i(TAG, "服务端已计数 " + counted + " 个任务(" + list + ")");
        } else {
            Log.i(TAG, "本次没有任务被服务端计数(接口成功≠已计数, 任务中心仍全部未完成)");
        }
    }

    /** 打印任务中心盘点。 */
    private void logTaskInventory(AlisportsMtop.Result r, List<SportsLeYouJiRpcCall.LeYouJiTask> tasks, String prefix) {
        int pending = 0;
        int pendingPoints = 0;
        int claimed = 0;
        int todo = 0;
        int todoPoints = 0;
        for (SportsLeYouJiRpcCall.LeYouJiTask task : tasks) {
            if (task.claimed()) {
                claimed++;
            } else if (task.done()) {
                pending++;
                pendingPoints += task.reward;
            } else {
                todo++;
                todoPoints += task.reward;
            }
        }
        Log.i(TAG, prefix + " " + tasks.size() + " 个任务(今日已完成 "
                + SportsLeYouJiRpcCall.leYouJiFinishedToday(r) + " 个) | 已完成待领取 " + pending + " 个(约"
                + pendingPoints + "体力) | 已领取 " + claimed + " 个 | 未完成 " + todo + " 个(约"
                + todoPoints + "体力)");
        for (SportsLeYouJiRpcCall.LeYouJiTask task : tasks) {
            Log.debug("[" + TAG + "] task " + task);
            Log.debug("[" + TAG + "] taskData " + task.taskId + " => " + truncate(task.rawData, 600));
        }
    }

    /** 自动完成纯接口类任务(BROWSE_PAGE / LINK_CLICK), 只上报开始, 由服务端计时判定。 */
    private int completeBrowsableTasks(List<SportsLeYouJiRpcCall.LeYouJiTask> tasks) {
        int max = maxTaskPerRun.getValue();
        int attempted = 0;
        int reported = 0;
        int hardFailed = 0;
        int skipped = 0;
        for (SportsLeYouJiRpcCall.LeYouJiTask task : tasks) {
            if (!task.autoCompletable()) {
                if (task.online && !task.done() && !task.claimed()) {
                    skipped++;
                }
                continue;
            }
            if (attempted >= max) {
                Log.record("体育乐游⏸️达单轮任务上限#" + max + "个");
                break;
            }
            attempted++;
            AlisportsMtop.Result pre = SportsLeYouJiRpcCall.leYouJiPreDoneTask(task.taskId);
            if (pre != null && pre.ok) {
                reported++;
                Log.i(TAG, "上报[" + task.title + "](" + task.type + ", 浏览"
                        + (task.browseTime > 0 ? task.browseTime : 3) + "秒, 任务 " + task.taskId
                        + ") 已开始计时");
            } else {
                hardFailed++;
                Log.record("体育乐游⚠️任务上报失败[" + task.title + "]");
                Log.i(TAG, "任务开始上报失败(" + task.title + ", 任务 " + task.taskId + "): "
                        + (pre == null ? "无响应" : pre.brief()));
            }
            TimeUtil.sleep(task.browseWaitMs());
            TimeUtil.sleep(700L);
        }
        if (attempted > 0) {
            Log.record("体育乐游🎯任务上报#尝试" + attempted + "#计时" + reported
                    + (hardFailed > 0 ? "#失败" + hardFailed : ""));
        }
        if (skipped > 0) {
            Log.i(TAG, "跳过 " + skipped + " 个需真实下单/连续多日游玩的任务");
        }
        return reported;
    }

    /** 逐条静默上报需要页面行为的任务(外部页/点商品/首页返回)。 */
    private int completeExternalByCombo(List<SportsLeYouJiRpcCall.LeYouJiTask> tasks, int maxCount) {
        int attempted = 0;
        int reported = 0;
        for (SportsLeYouJiRpcCall.LeYouJiTask task : tasks) {
            if (attempted >= maxCount) {
                break;
            }
            if (!task.online || task.done() || task.claimed() || !canJumpComplete(task)) {
                continue;
            }
            attempted++;
            if (!task.autoCompletable()) {
                // BROWSE_PAGE/LINK_CLICK 前面已输出过「上报任务」日志, 这里不重复输出
                Log.i(TAG, "静默上报任务: " + task.title + "(任务 " + task.taskId + ")");
            }
            AlisportsMtop.Result pre = SportsLeYouJiRpcCall.leYouJiPreDoneTask(task.taskId);
            if (pre == null || !pre.ok) {
                Log.record("体育乐游⚠️任务上报失败[" + task.title + "]");
                Log.i(TAG, "任务开始上报失败(" + task.title + "), 跳过");
                continue;
            }
            // 带 backwardTaskId 拉一次任务中心, 给服务端打上「正在做这条任务」的归因标记
            SportsLeYouJiRpcCall.leYouJiTaskModuleInfoBackward(task.taskId);
            // 宿主点任务卡后页面会补一条 queryUserTaskDetail, 记「用户确实打开了这条任务」
            SportsLeYouJiRpcCall.leYouJiQueryUserTaskDetail(task.taskId);
            if ("BROWSE_PAGE".equals(task.type)) {
                int apiWait = (task.browseTime > 0 ? task.browseTime : 3) * 1000 + 600;
                TimeUtil.sleep(apiWait);
                AlisportsMtop.Result done = SportsLeYouJiRpcCall.leYouJiDoneTaskWithSpm(task.taskId);
                if (done != null && done.ok) {
                    reported++;
                    Log.other("体育乐游🧾完成[" + task.title + "]");
                    TimeUtil.sleep(700L);
                    continue;
                }
                Log.i(TAG, "静默完成未通过(" + (done == null ? "无响应" : done.brief())
                        + "), 改走等待归因: " + task.title);
            }
            if ("MINI_APP_INDEX_VISIT".equals(task.type)) {
                AlisportsMtop.Result visit = SportsLeYouJiRpcCall.leYouJiMiniAppIndexVisit();
                if (visit != null && visit.ok) {
                    reported++;
                    Log.other("体育乐游🧾完成[" + task.title + "]");
                } else {
                    Log.i(TAG, "首页返回静默失败: " + task.title);
                }
                TimeUtil.sleep(800L);
                continue;
            }
            if ("ITEM_CLICK_TASK".equals(task.type)) {
                reported += completeItemClickTask(task);
                continue;
            }
            // 其余浏览/点击类任务: 纯后台模拟「点击→等待→返回」的时序, 不启动任何页面
            int silentWait = (task.browseTime > 0 ? task.browseTime : 3) * 1000 + 2500;
            TimeUtil.sleep(silentWait);
            SportsLeYouJiRpcCall.leYouJiTaskModuleInfoBackward(task.taskId);
            TimeUtil.sleep(900L);
            if (isTaskCounted(task.taskId)) {
                reported++;
                Log.other("体育乐游🧾完成[" + task.title + "]");
            } else {
                Log.i(TAG, "静默模拟未计数: " + task.title + "(任务 " + task.taskId + ")");
            }
        }
        if (attempted > 0) {
            Log.record("体育乐游🧾静默任务#尝试" + attempted + "#成功" + reported);
        }
        return reported;
    }

    /** 点商品类任务(ITEM_CLICK_TASK): 拉购物车商品 → 逐件 report.click + itemclick。 */
    private int completeItemClickTask(SportsLeYouJiRpcCall.LeYouJiTask task) {
        int need = 5;
        try {
            JSONObject data = StringUtil.isEmpty(task.rawData) ? null : new JSONObject(task.rawData);
            int n = data == null ? 0 : data.optInt("onceDoneTaskNeedClickItemNum", 0);
            if (n > 0) {
                need = n;
            }
        } catch (Throwable ignore) {
        }
        JSONObject body = SportsLeYouJiRpcCall.leYouJiGoodsAd();
        JSONArray items = body == null ? null : body.optJSONArray("goodsAdItems");
        if (items == null || items.length() == 0) {
            Log.i(TAG, "点商品拿不到商品列表: " + task.title + "(任务 " + task.taskId + ")");
            return 0;
        }
        String tabId = "";
        JSONObject tabList = body.optJSONObject("tabList");
        if (tabList != null) {
            tabId = tabList.optString("tabId", "");
        }
        int clicked = 0;
        for (int i = 0; i < items.length() && clicked < need; i++) {
            JSONObject item = items.optJSONObject(i);
            String itemId = item == null ? "" : item.optString("strItemId", "");
            if (StringUtil.isEmpty(itemId)) {
                continue;
            }
            SportsLeYouJiRpcCall.leYouJiGoodsAdReportClick(
                    task.taskId, item, "505", tabId, "a21i0.47045326", i + 3);
            AlisportsMtop.Result r = SportsLeYouJiRpcCall.leYouJiItemClickTask(task.taskId, itemId, "CPS");
            if (r != null && r.ok) {
                clicked++;
                Log.i(TAG, "点商品 " + clicked + "/" + need + ": " + task.title
                        + "(任务 " + task.taskId + ")");
                TimeUtil.sleep(2200L);
            } else if (r != null && r.isRepeatClick()) {
                Log.i(TAG, "点商品重复点击, 跳过: " + task.title);
            } else {
                Log.i(TAG, "点商品失败(" + (r == null ? "无响应" : r.brief()) + "): " + task.title);
            }
        }
        TimeUtil.sleep(900L);
        if (isTaskCounted(task.taskId)) {
            Log.other("体育乐游🧾完成[" + task.title + "]");
            return 1;
        }
        Log.i(TAG, "点商品未计数: " + task.title + "(任务 " + task.taskId
                + ", 点 " + clicked + "/" + need + ")");
        return 0;
    }

    /** 重新拉任务中心看该任务 finishCount 是否已达标。 */
    private boolean isTaskCounted(String taskId) {
        AlisportsMtop.Result r = SportsLeYouJiRpcCall.leYouJiTaskModuleInfo();
        for (SportsLeYouJiRpcCall.LeYouJiTask t : SportsLeYouJiRpcCall.leYouJiParseTasks(r)) {
            if (taskId.equals(t.taskId)) {
                return t.done();
            }
        }
        return false;
    }

    /** 哪些任务走静默上报: 外部页 / 站内浏览页 / 点商品类 / 往返首页类。 */
    private boolean canJumpComplete(SportsLeYouJiRpcCall.LeYouJiTask task) {
        if (!task.online || task.done() || task.claimed()) {
            return false;
        }
        switch (task.type) {
            case "BROWSE_EXTERNAL_PAGE":
            case "BROWSE_PAGE":
            case "ITEM_CLICK_TASK":
            case "MINI_APP_INDEX_VISIT":
                return true;
            default:
                return false;
        }
    }

    // ═══════════════════════ 天天开蚌 / 天天挖矿 / 刮刮乐 ═══════════════════════

    /** 天天开蚌: sign(签到) + autoopen(开蚌), 纯服务端会话。 */
    private void playClam() {
        try {
            SportsLeYouJiRpcCall.leYouJiClamSignInfo();
            AlisportsMtop.Result sign = SportsLeYouJiRpcCall.leYouJiClamSign();
            TimeUtil.sleep(900L);
            AlisportsMtop.Result open = SportsLeYouJiRpcCall.leYouJiClamAutoOpen();
            Log.record("体育乐游🦪开蚌#签到" + signNote(sign) + "#开蚌" + resultNote(open));
            TimeUtil.sleep(900L);
        } catch (Throwable t) {
            Log.error(TAG, "playClam err: " + t);
        }
    }

    /** 天天挖矿: index → sign → realtimeinfo(收矿)。 */
    private void playMining() {
        try {
            SportsLeYouJiRpcCall.leYouJiMiningIndex();
            AlisportsMtop.Result sign = SportsLeYouJiRpcCall.leYouJiMiningSign();
            TimeUtil.sleep(900L);
            AlisportsMtop.Result real = SportsLeYouJiRpcCall.leYouJiMiningRealtime();
            Log.record("体育乐游⛏️挖矿#签到" + signNote(sign) + "#收矿" + resultNote(real));
            TimeUtil.sleep(900L);
        } catch (Throwable t) {
            Log.error(TAG, "playMining err: " + t);
        }
    }

    /** 周周刮刮乐: 先只做状态探测。 */
    private void probeScratch() {
        try {
            AlisportsMtop.Result idx = SportsLeYouJiRpcCall.leYouJiScratchIndex();
            if (idx == null) {
                Log.i(TAG, "周周刮刮乐: 无响应");
                return;
            }
            if (!idx.ok) {
                Log.i(TAG, "周周刮刮乐: " + idx.brief());
                return;
            }
            JSONObject body = idx.body();
            String text = body == null ? "{}" : body.toString();
            Log.i(TAG, "周周刮刮乐状态: "
                    + (text.length() > 600 ? text.substring(0, 600) + "…" : text));
        } catch (Throwable t) {
            Log.error(TAG, "probeScratch err: " + t);
        }
    }

    /** 解析 forward 返回里的事件(如美食卡牌收集), 里程碑写 other。 */
    private void handleForwardEvent(JSONObject body) {
        if (body == null) {
            return;
        }
        JSONObject event = body.optJSONObject("eventInfo");
        if (event == null) {
            return;
        }
        JSONObject award = event.optJSONObject("eventAwardInfo");
        String type = event.optString("type");
        if (award != null && ("CARD_COLLECT".equals(type) || !StringUtil.isEmpty(award.optString("name")))) {
            String name = award.optString("name");
            if (!StringUtil.isEmpty(name)) {
                int collected = award.optInt("collectedCardNum", -1);
                int total = award.optInt("totalCardNum", -1);
                boolean newCard = award.optBoolean("newCard", false);
                Log.other("体育乐游🎴收集[" + name + "]" + (newCard ? "#新卡" : "")
                        + (collected >= 0 && total > 0 ? "#进度[" + collected + "/" + total + "]" : ""));
                return;
            }
        }
        String eventId = event.optString("eventId");
        Log.record("体育乐游🎴事件[" + type + "]" + (StringUtil.isEmpty(eventId) ? "" : "#" + eventId));
    }

    private static String resultNote(AlisportsMtop.Result r) {
        if (r == null) {
            return "无响应";
        }
        return r.ok ? "成功" : r.brief();
    }

    /** 签到类接口的结果说明(已签过不是失败)。 */
    private static String signNote(AlisportsMtop.Result r) {
        if (r == null) {
            return "无响应";
        }
        if (r.ok) {
            return "成功";
        }
        String brief = r.brief();
        if (brief != null && (brief.contains("SIGNED") || brief.contains("明日再来")
                || brief.contains("已签"))) {
            return "今日已签";
        }
        return brief;
    }

    // ═══════════════════════════ 前进 ═══════════════════════════

    /** 把一条城市记录跑到体力不足 / 城市走完 / 打满安全上限。 */
    private DrainResult drain(Record rec, int budget, int unit, int startBalance) {
        DrainResult out = new DrainResult();
        int balance = startBalance;
        for (int i = 0; i < budget; i++) {
            if (balance >= 0 && balance < unit) {
                out.stopByPoints = true;
                Log.i(TAG, "体力不足(" + balance + " < " + unit + "), 停止前进");
                break;
            }
            AlisportsMtop.Result r = SportsLeYouJiRpcCall.leYouJiForward(rec.playingId);
            if (r == null) {
                out.hardFail = true;
                Log.record("体育乐游⚠️前进失败[" + rec.label() + "]#无响应");
                break;
            }
            if (r.ok) {
                out.done++;
                rec.drained++;
                JSONObject body = r.body();
                handleForwardEvent(body);
                JSONObject info = body == null ? null : body.optJSONObject("userPointsInfo");
                if (info != null) {
                    // forward 返回的 points 是「本次消耗前」的余额, 要再扣一次 unit
                    int before = toInt(info.optString("points"), -1);
                    if (before >= 0) {
                        balance = before - unit;
                    } else if (balance >= 0) {
                        balance -= unit;
                    }
                    String forwardPoints = info.optString("forwardPoints");
                    if (!StringUtil.isEmpty(forwardPoints)) {
                        out.lastState = "站点进度+" + forwardPoints;
                    }
                } else if (balance >= 0) {
                    balance -= unit;
                }
                if (out.done % CALIBRATE_EVERY == 0) {
                    // 周期性校准: 体力余额以服务端为准, 顺带看该城市是否走完
                    AlisportsMtop.Result cal = SportsLeYouJiRpcCall.leYouJiIndex();
                    if (cal != null && cal.ok) {
                        int p = pointsOf(cal.body());
                        if (p >= 0) {
                            balance = p;
                            out.calibrated = true;
                        }
                        JSONObject calPlaying = cal.body() == null ? null
                                : cal.body().optJSONObject("playingIndexResult");
                        double progress = calPlaying == null ? -1 : calPlaying.optDouble("progress", -1);
                        String site = calPlaying == null ? "" : calPlaying.optString("currentSiteName");
                        out.lastState = "体力=" + (p < 0 ? "?" : String.valueOf(p))
                                + (StringUtil.isEmpty(site) ? "" : " 站点=" + site)
                                + (progress < 0 ? "" : " 进度=" + percent(progress));
                        if (progress >= 1.0d) {
                            rec.finished = true;
                            out.recordFinished = true;
                            Log.other("体育乐游🏁完成[" + rec.label() + "]#已走完全程");
                            break;
                        }
                    }
                }
            } else if (r.isDailyLimit()) {
                out.reachedLimit = true;
                rec.finished = true;
                if (out.done > 0) {
                    Log.other("体育乐游🏁上限[" + rec.label() + "]#本次前进" + out.done + "次");
                } else {
                    Log.record("体育乐游🏁上限[" + rec.label() + "]#今日已满");
                }
                break;
            } else if (r.isPointsNotEnough()) {
                out.stopByPoints = true;
                Log.record("体育乐游⏸️前进被拒[" + rec.label() + "]#体力不足");
                Log.i(TAG, "前进被拒(体力不足): " + r.brief());
                break;
            } else if (r.isNodeFinished()) {
                out.recordFinished = true;
                rec.finished = true;
                Log.other("体育乐游🏁完成[" + rec.label() + "]#已达到终点");
                break;
            } else {
                out.hardFail = true;
                Log.record("体育乐游⚠️前进失败[" + rec.label() + "]");
                Log.i(TAG, "前进失败: " + r.brief());
                break;
            }
            if (i + 1 < budget) {
                TimeUtil.sleep(randomDelay());
            }
        }
        out.balance = balance;
        if (out.done > 0) {
            Log.other("体育乐游🚶前进[" + rec.label() + "]#" + out.done + "次#体力"
                    + (balance < 0 ? "?" : String.valueOf(balance)));
            Log.i(TAG, "前进消耗体力" + out.done * unit
                    + (StringUtil.isEmpty(out.lastState) ? "" : " " + out.lastState));
        }
        if (!out.reachedLimit && !out.stopByPoints && !out.hardFail && !out.recordFinished
                && out.done >= budget && budget > 0) {
            Log.record("体育乐游⏸️达单轮前进上限#" + budget + "次");
        }
        return out;
    }

    // ═══════════════════════════ 记录 ═══════════════════════════

    private List<Record> listRecords(String fallbackId, String fallbackCity) {
        List<Record> list = new ArrayList<>();
        AlisportsMtop.Result r = SportsLeYouJiRpcCall.leYouJiListRecords();
        if (r == null || !r.ok) {
            Log.record("体育乐游⚠️城市记录拉取失败");
            Log.i(TAG, "城市记录拉取失败: " + (r == null ? "无响应" : r.brief()));
        } else {
            JSONObject body = r.body();
            JSONArray array = body == null ? null : body.optJSONArray("result");
            if (array != null) {
                for (int i = 0; i < array.length() && list.size() < MAX_RECORDS_PER_ROUND; i++) {
                    JSONObject o = array.optJSONObject(i);
                    if (o == null) {
                        continue;
                    }
                    String id = o.optString("playingId");
                    if (StringUtil.isEmpty(id)) {
                        continue;
                    }
                    String siteName = o.optString("currentSiteName");
                    if (StringUtil.isEmpty(siteName)) {
                        siteName = lastSiteName(o.optJSONArray("siteConfig"));
                    }
                    Record rec = new Record(id, o.optString("cityName"), siteName,
                            o.optDouble("progress", -1), toLong(o.optString("usedPoints"), -1),
                            toLong(o.optString("unlockPoints"), -1), o.optBoolean("selectFlag", false));
                    list.add(rec);
                }
            }
        }
        if (list.isEmpty() && !StringUtil.isEmpty(fallbackId)) {
            // 列表拿不到时用首页的当前城市兜底, 至少还能跑当前记录
            list.add(new Record(fallbackId, fallbackCity, "", -1, -1, -1, true));
        }
        return list;
    }

    private void logRecords(List<Record> records) {
        Log.i(TAG, "城市记录 " + records.size() + " 条 | " + remainText(records));
        for (Record rec : records) {
            Log.debug("[" + TAG + "] record " + rec.playingId + " " + rec.cityName + "/" + rec.siteName
                    + " progress=" + rec.progress + " used=" + rec.usedPoints + " unlock=" + rec.unlockPoints
                    + " current=" + rec.selectFlag + " finished=" + rec.finished);
        }
    }

    private static String remainText(List<Record> records) {
        StringBuilder sb = new StringBuilder();
        for (Record rec : records) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(rec.label());
            if (rec.finished) {
                sb.append("(已走完)");
            } else if (rec.progress >= 0) {
                sb.append("(").append(percent(rec.progress)).append(")");
            }
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    private static String lastSiteName(JSONArray siteConfig) {
        if (siteConfig == null) {
            return "";
        }
        for (int i = siteConfig.length() - 1; i >= 0; i--) {
            JSONObject site = siteConfig.optJSONObject(i);
            if (site == null) {
                continue;
            }
            if (site.optBoolean("reachEndpoint", false)) {
                continue;
            }
            String name = site.optString("siteName");
            if (!StringUtil.isEmpty(name)) {
                return name;
            }
        }
        JSONObject first = siteConfig.optJSONObject(0);
        return first == null ? "" : first.optString("siteName");
    }

    private static int indexOf(List<Record> records, String playingId) {
        if (StringUtil.isEmpty(playingId)) {
            for (int i = 0; i < records.size(); i++) {
                if (records.get(i).selectFlag) {
                    return i;
                }
            }
            return records.isEmpty() ? -1 : 0;
        }
        for (int i = 0; i < records.size(); i++) {
            if (playingId.equals(records.get(i).playingId)) {
                return i;
            }
        }
        return records.isEmpty() ? -1 : 0;
    }

    private static List<Record> rotateFrom(List<Record> records, int start) {
        List<Record> out = new ArrayList<>();
        if (records.isEmpty()) {
            return out;
        }
        int size = records.size();
        int index = start < 0 ? 0 : start;
        for (int i = 0; i < size; i++) {
            out.add(records.get((index + i) % size));
        }
        return out;
    }

    // ═══════════════════════════ 取值工具 ═══════════════════════════

    /** 活动状态: data 直接是字符串 "PLAYING"。 */
    private static String playStateOf(AlisportsMtop.Result result) {
        if (result == null || !result.ok) {
            return "";
        }
        JSONObject body = result.body();
        if (body == null) {
            return "";
        }
        Object data = body.opt("data");
        if (data instanceof String) {
            return (String) data;
        }
        String text = body.optString("data");
        if (StringUtil.isEmpty(text)) {
            text = body.optString("playState");
        }
        if (StringUtil.isEmpty(text)) {
            text = body.optString("state");
        }
        return text;
    }

    /** 体力: 优先 userPointsInfo.points, 其次顶层 points。 */
    private static int pointsOf(JSONObject body) {
        if (body == null) {
            return -1;
        }
        JSONObject info = body.optJSONObject("userPointsInfo");
        if (info != null) {
            int p = toInt(info.optString("points"), -1);
            if (p >= 0) {
                return p;
            }
        }
        return toInt(body.optString("points"), -1);
    }

    /** 单次前进消耗的体力: 缺省 2000。 */
    private static int singleConsumeOf(JSONObject body) {
        if (body == null) {
            return 2000;
        }
        JSONObject info = body.optJSONObject("userPointsInfo");
        if (info == null) {
            return 2000;
        }
        int unit = toInt(info.optString("singleConsumePoints"), 2000);
        return unit <= 0 ? 2000 : unit;
    }

    private static int toInt(String text, int def) {
        if (StringUtil.isEmpty(text)) {
            return def;
        }
        try {
            return Integer.parseInt(text.trim());
        } catch (Throwable ignore) {
            return def;
        }
    }

    private static long toLong(String text, long def) {
        if (StringUtil.isEmpty(text)) {
            return def;
        }
        try {
            return Long.parseLong(text.trim());
        } catch (Throwable ignore) {
            return def;
        }
    }

    private static String percent(double ratio) {
        if (ratio < 0) {
            return "?";
        }
        return String.format(Locale.CHINA, "%.0f%%", ratio * 100);
    }

    private static long randomDelay() {
        return FORWARD_INTERVAL_MIN_MS
                + (long) (Math.random() * (FORWARD_INTERVAL_MAX_MS - FORWARD_INTERVAL_MIN_MS));
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() > max ? text.substring(0, max) + "..." : text;
    }

    // ═══════════════════════════ 内部模型 ═══════════════════════════

    /** 一条城市游玩记录。 */
    private static final class Record {

        final String playingId;
        final String cityName;
        final String siteName;
        /** 0~1, 抓包字段 progress; <0 表示未知 */
        final double progress;
        final long usedPoints;
        final long unlockPoints;
        final boolean selectFlag;

        int drained;
        /** 已走完 / 已达服务端上限 */
        boolean finished;

        Record(String playingId, String cityName, String siteName, double progress, long usedPoints,
               long unlockPoints, boolean selectFlag) {
            this.playingId = playingId;
            this.cityName = cityName;
            this.siteName = siteName;
            this.progress = progress;
            this.usedPoints = usedPoints;
            this.unlockPoints = unlockPoints;
            this.selectFlag = selectFlag;
            this.finished = progress >= 1.0d || (unlockPoints > 0 && usedPoints >= unlockPoints);
        }

        String label() {
            String city = StringUtil.isEmpty(cityName) ? "未知城市" : cityName;
            return StringUtil.isEmpty(siteName) ? city + "(" + playingId + ")"
                    : city + "·" + siteName + "(" + playingId + ")";
        }
    }

    /** 一次 drain 的结果。 */
    private static final class DrainResult {
        int done;
        int balance = -1;
        boolean reachedLimit;
        boolean stopByPoints;
        boolean hardFail;
        boolean recordFinished;
        boolean calibrated;
        String lastState = "";
    }
}
