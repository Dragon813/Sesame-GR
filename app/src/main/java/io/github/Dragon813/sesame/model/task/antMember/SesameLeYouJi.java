package io.github.Dragon813.sesame.model.task.antMember;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.mtop.AlisportsMtop;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.StringUtil;
import io.github.Dragon813.sesame.util.TimeUtil;

/**
 * 芝麻粒乐游记(芝麻狗)自动任务, 由会员模块在「芝麻粒乐游记 | 开启」时调用。
 *
 * <p>对每个已参与的城市游玩记录「前进」到当日上限; 一个城市刷满后自动切换下一个城市记录,
 * 直到所有记录都到上限或活动积分耗尽。前进途中弹出的活动任务会自动上报完成。
 */
public class SesameLeYouJi {

    private static final String TAG = "SesameLeYouJi";

    /** 单城市前进次数的默认保护上限。 */
    private static final int DEFAULT_FORWARD_LIMIT = 100;
    private static final int HARD_FORWARD_LIMIT = 500;
    private static final int MAX_RECORDS_PER_ROUND = 40;
    private static final long SWITCH_INTERVAL_MS = 600L;
    /** 前进之间的随机间隔, 放慢避免风控。 */
    private static final long FORWARD_INTERVAL_MIN_MS = 1200L;
    private static final long FORWARD_INTERVAL_MAX_MS = 2600L;

    private final BooleanModelField enabled;
    /** 自动切换城市, 把每个记录都刷到当日上限。 */
    private final BooleanModelField autoSwitchCity;
    /** 自动完成前进途中弹出的活动任务(浏览商品/广告/首页等)。 */
    private final BooleanModelField autoDoTask;
    /** 单城市前进次数上限保护。 */
    private final IntegerModelField maxForwardPerCity;

    public SesameLeYouJi() {
        enabled = new BooleanModelField("sesameLeYouJi", "芝麻粒乐游记 | 开启", false);
        autoSwitchCity = new BooleanModelField("sesameLeYouJiSwitchCity", "芝麻粒乐游记 | 切换城市", false);
        autoDoTask = new BooleanModelField("sesameLeYouJiDoTask", "芝麻粒乐游记 | 弹窗任务", false);
        maxForwardPerCity = new IntegerModelField("sesameLeYouJiMaxForward", "乐游单城市前进次数上限",
                DEFAULT_FORWARD_LIMIT, 1, HARD_FORWARD_LIMIT);
    }

    /** 把配置项按顺序挂到会员模块的配置页。 */
    public void addFields(ModelFields modelFields) {
        modelFields.addField(enabled);
        modelFields.addField(autoSwitchCity);
        modelFields.addField(autoDoTask);
        modelFields.addField(maxForwardPerCity);
    }

    public BooleanModelField getEnabledField() {
        return enabled;
    }

    public void run() {
        try {
            Log.record("芝麻粒乐游记: 开始 | " + AlisportsMtop.stateText());

            // 0) 路由探测: 活动改版/下线就别刷了
            AlisportsMtop.Result pageroute = SesameLeYouJiRpcCall.pageroute();
            if (pageroute == null || !pageroute.ok) {
                Log.record("芝麻粒乐游记⏸️ 活动探测失败: "
                        + (pageroute == null ? "无响应" : pageroute.brief()));
                return;
            }
            JSONObject routeBody = pageroute.body();
            String route = routeBody == null ? "" : routeBody.optString("routeRedirectType");
            if (!StringUtil.isEmpty(route) && !"DOG_HOME".equals(route) && !"APPLET_HOME".equals(route)) {
                Log.record("芝麻粒乐游记⏸️ 活动路由=" + route + "(非 DOG_HOME), 本次不执行");
                return;
            }

            // 1) 首页: 当前城市/记录/节点状态/活动积分
            AlisportsMtop.Result index = SesameLeYouJiRpcCall.index();
            if (index == null || !index.ok) {
                Log.record("芝麻粒乐游记⏸️ 首页读取失败: " + (index == null ? "无响应" : index.brief()));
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
            int points = pointsOf(indexBody);
            int unit = singleConsumeOf(indexBody);
            Log.record("芝麻粒乐游记: 当前城市=" + (StringUtil.isEmpty(cityName) ? "?" : cityName)
                    + " 记录=" + playingId + " 状态=" + nodeState
                    + " 活动积分=" + (points < 0 ? "?" : String.valueOf(points))
                    + " 单次消耗=" + unit);
            if (!"PLAYING".equals(nodeState)) {
                if ("INITIALIZE".equals(nodeState)) {
                    Log.record("芝麻粒乐游记⏸️ 当前节点状态=" + nodeState + "：该账号还没有开始玩，"
                            + "请先在支付宝打开芝麻粒乐游记玩一次(走到第一站)再执行本任务");
                } else {
                    Log.record("芝麻粒乐游记⏸️ 当前节点状态=" + nodeState + ", 本次不前进");
                }
                return;
            }
            if (points >= 0 && points < unit) {
                Log.record("芝麻粒乐游记⏸️ 活动积分不足(" + points + " < " + unit + "), 无法前进");
                return;
            }

            // 2) 参与记录: 每个记录独立计数, 从这里挑还能刷的城市
            List<Record> records = listRecords();
            if (records.isEmpty()) {
                if (StringUtil.isEmpty(playingId)) {
                    Log.record("芝麻粒乐游记⏸️ 没有可用的游玩记录");
                    return;
                }
                records.add(new Record(playingId, cityName, "", -1, ""));
            }
            logRecords(records, maxForwardPerCity.getValue());

            int ceiling = maxForwardPerCity.getValue();
            int currentIndex = indexOf(records, playingId);
            List<Record> order = rotateFrom(records, currentIndex);
            if (!autoSwitchCity.getValue()) {
                // 用户关掉自动切换: 只刷当前记录
                order = new ArrayList<>();
                if (currentIndex >= 0) {
                    order.add(records.get(currentIndex));
                } else if (!records.isEmpty()) {
                    order.add(records.get(0));
                }
                Log.record("芝麻粒乐游记: 自动切换城市已关闭, 只刷当前记录");
            }

            String currentId = playingId;
            int totalForward = 0;
            int switched = 0;
            int consecutiveFail = 0;
            for (Record rec : order) {
                int remain = rec.remain(ceiling);
                if (remain <= 0) {
                    Log.record("芝麻粒乐游记: 跳过 " + rec.label() + "(今日已前进 "
                            + Math.max(0, rec.todayCount) + " 次, 已达上限)");
                    continue;
                }
                if (!rec.playingId.equals(currentId)) {
                    AlisportsMtop.Result change = SesameLeYouJiRpcCall.changeRecord(rec.playingId);
                    if (change == null || !change.ok) {
                        Log.record("芝麻粒乐游记⚠️ 切换到 " + rec.label() + " 失败: "
                                + (change == null ? "无响应" : change.brief()));
                        continue;
                    }
                    currentId = rec.playingId;
                    switched++;
                    Log.record("芝麻粒乐游记: 已切换城市记录 → " + rec.label() + "(待刷 " + remain + " 次)");
                    TimeUtil.sleep(SWITCH_INTERVAL_MS);
                }
                DrainResult drain = drain(rec, remain, unit);
                totalForward += drain.done;
                if (drain.stopByPoints) {
                    Log.record("芝麻粒乐游记: 活动积分耗尽, 本轮结束");
                    break;
                }
                if (drain.hardFail) {
                    if (++consecutiveFail >= 2) {
                        Log.record("芝麻粒乐游记⏸️ 接口连续失败, 本轮提前结束");
                        break;
                    }
                } else {
                    consecutiveFail = 0;
                }
            }

            // 3) 刷完后切回用户原来的当前记录
            if (autoSwitchCity.getValue() && !StringUtil.isEmpty(playingId) && !playingId.equals(currentId)) {
                AlisportsMtop.Result back = SesameLeYouJiRpcCall.changeRecord(playingId);
                if (back != null && back.ok) {
                    Log.record("芝麻粒乐游记: 已切回原当前记录 " + playingId);
                }
            }

            // 4) 汇总
            if (totalForward == 0 && switched == 0) {
                Log.record("芝麻粒乐游记: 所有城市记录均已达上限(或积分不足), 无需要前进的城市");
            } else {
                Log.record("芝麻粒乐游记: 本轮完成 | 切换城市 " + switched + " 个 | 前进 " + totalForward
                        + " 次 | 消耗活动积分约 " + totalForward * unit);
                Log.record("芝麻粒乐游记: 记录情况 " + remainText(records, ceiling));
            }
        } catch (Throwable t) {
            Log.error(TAG, "run err: " + t);
            Log.printStackTrace(TAG, t);
        }
    }

    // ═══════════════════════════ 前进 ═══════════════════════════

    /** 把一条游玩记录刷到服务端上限(或安全上限)。 */
    private DrainResult drain(Record rec, int remain, int unit) {
        DrainResult out = new DrainResult();
        Set<String> handledTasks = new HashSet<>();
        for (int i = 0; i < remain; i++) {
            AlisportsMtop.Result r = SesameLeYouJiRpcCall.forward(rec.playingId);
            if (r == null) {
                out.hardFail = true;
                Log.record("芝麻粒乐游记⚠️ " + rec.label() + " 前进失败: 无响应(授权 token 不可用)");
                break;
            }
            if (r.ok) {
                out.done++;
                rec.drained++;
                JSONObject forwardBody = r.body();
                handleForwardPopups(forwardBody, handledTasks, out);
                String state = progressOf(forwardBody);
                if (!StringUtil.isEmpty(state)) {
                    out.lastState = state;
                }
                String detail = detailOf(forwardBody);
                if (!StringUtil.isEmpty(detail)) {
                    out.lastDetail = detail;
                }
            } else if (r.isDailyLimit()) {
                out.reachedLimit = true;
                rec.full = true;
                if (out.done > 0) {
                    Log.other("芝麻乐游🏁上限[" + rec.label() + "]#本次前进" + out.done + "次");
                } else {
                    Log.record("芝麻粒乐游记: " + rec.label() + " 已刷到今日上限");
                }
                break;
            } else if (r.isPointsNotEnough()) {
                out.stopByPoints = true;
                Log.record("芝麻粒乐游记: " + rec.label() + " 前进被拒(活动积分不足): " + r.brief());
                break;
            } else {
                out.hardFail = true;
                Log.record("芝麻粒乐游记⚠️ " + rec.label() + " 前进失败: " + r.brief());
                break;
            }
            if (i + 1 < remain) {
                TimeUtil.sleep(randomDelay());
            }
        }
        if (out.done > 0) {
            Log.other("芝麻乐游🚶前进[" + rec.shortLabel() + "]#" + out.done + "次"
                    + (StringUtil.isEmpty(out.lastState) ? "" : " " + out.lastState)
                    + (out.tasksDone > 0 ? " 完成任务" + out.tasksDone + "个" : ""));
            Log.record("芝麻粒乐游记: 前进详情[" + rec.label() + "] 本次前进=" + out.done
                    + " 消耗积分≈" + out.done * unit
                    + " 完成任务=" + out.tasksDone
                    + (StringUtil.isEmpty(out.lastDetail) ? "" : " " + out.lastDetail));
        }
        if (!out.reachedLimit && !out.stopByPoints && !out.hardFail && out.done >= remain && remain > 0) {
            Log.record("芝麻粒乐游记⚠️ " + rec.label() + " 已达本地保护上限(" + remain
                    + " 次)但服务端未报上限; 该记录真实上限更大, 需要继续请调大「单城市前进次数上限」");
        }
        return out;
    }

    /** 处理 forward 返回里的任务弹窗/关卡事件。 */
    private void handleForwardPopups(JSONObject body, Set<String> handled, DrainResult out) {
        if (body == null || !autoDoTask.getValue()) {
            return;
        }
        JSONObject event = body.optJSONObject("eventInfo");
        String eventId = event == null ? "" : event.optString("eventId");
        if (!StringUtil.isEmpty(eventId)) {
            // 卡片/关卡事件由活动页自行结算, 不走任务中心的 preDone/done, 这里只记录
            Log.record("芝麻粒乐游记🎴 关卡事件 " + eventId
                    + (event == null ? "" : " " + event.optString("eventType")));
        }
        JSONObject popup = body.optJSONObject("taskPopupInfo");
        if (popup == null) {
            return;
        }
        String taskId = popup.optString("taskId");
        if (StringUtil.isEmpty(taskId) || !handled.add("task:" + taskId)) {
            return;
        }
        String type = popup.optString("taskType");
        String title = popup.optString("taskTitle");
        long waitMs = waitMsOf(title, type);
        Log.record("芝麻粒乐游记🎯 发现任务弹窗: " + title + "(" + type + ", 任务 " + taskId
                + "), 自动完成并继续前进");
        boolean ok = SesameLeYouJiRpcCall.completeTask(taskId, waitMs);
        if (ok) {
            out.tasksDone++;
            Log.other("芝麻乐游🧾完成[" + title + "]");
        } else {
            Log.record("芝麻粒乐游记⚠️ 任务未完成: " + title + "(" + taskId + "), 下次前进会重试");
        }
    }

    /** 从「浏览商品5秒」这类标题里取停留时长; 解析不到按 5 秒处理。 */
    private static long waitMsOf(String title, String type) {
        int seconds = 5;
        if (!StringUtil.isEmpty(title)) {
            StringBuilder digits = new StringBuilder();
            for (int i = 0; i < title.length(); i++) {
                char c = title.charAt(i);
                if (c >= '0' && c <= '9') {
                    digits.append(c);
                } else if (digits.length() > 0) {
                    break;
                }
            }
            if (digits.length() > 0) {
                try {
                    seconds = Integer.parseInt(digits.toString());
                } catch (Throwable ignored) {
                }
            }
        }
        if (seconds <= 0) {
            seconds = 5;
        }
        // 服务端按 preDone/done 的时间差判定, 多留 0.8s 避免临界失败
        return seconds * 1000L + 800L;
    }

    private List<Record> listRecords() {
        List<Record> list = new ArrayList<>();
        AlisportsMtop.Result r = SesameLeYouJiRpcCall.listRecords();
        if (r == null || !r.ok) {
            Log.record("芝麻粒乐游记⚠️ 参与记录拉取失败: " + (r == null ? "无响应" : r.brief()));
            return list;
        }
        JSONObject body = r.body();
        JSONArray array = body == null ? null : body.optJSONArray("result");
        if (array == null) {
            return list;
        }
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String id = o.optString("playingId");
            if (StringUtil.isEmpty(id)) {
                continue;
            }
            JSONObject extend = o.optJSONObject("extend");
            String today = today();
            int count = 0;
            String lastDate = "";
            if (extend != null) {
                count = toInt(extend.optString("todayForwardCount"), 0);
                lastDate = extend.optString("lastPlayingForwardDate");
            }
            if (!today.equals(lastDate)) {
                // 昨天及更早的次数不算今天
                count = 0;
            }
            list.add(new Record(id, o.optString("cityName"), o.optString("currentSiteName"), count, lastDate));
        }
        return list;
    }

    // ═══════════════════════════ 展示/工具 ═══════════════════════════

    private void logRecords(List<Record> records, int ceiling) {
        Log.record("芝麻粒乐游记: 参与记录 " + records.size() + " 条 | " + remainText(records, ceiling));
    }

    private static String remainText(List<Record> records, int ceiling) {
        StringBuilder sb = new StringBuilder();
        for (Record rec : records) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(rec.label()).append("(剩").append(rec.remainAfterRound(ceiling)).append(")");
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    private static String progressOf(JSONObject body) {
        if (body == null) {
            return "";
        }
        JSONObject p = body.optJSONObject("playingIndexResult");
        if (p != null) {
            body = p;
        }
        StringBuilder sb = new StringBuilder();
        String progress = body.optString("currentSiteProgress");
        if (!StringUtil.isEmpty(progress)) {
            append(sb, "站点进度" + progress + "%");
        }
        return sb.toString();
    }

    /** 详细状态(仅写 record): 节点状态/站点/进度/已完成站点数。 */
    private static String detailOf(JSONObject body) {
        if (body == null) {
            return "";
        }
        String nodeState = body.optString("nodeState");
        JSONObject p = body.optJSONObject("playingIndexResult");
        if (p != null) {
            body = p;
        }
        if (StringUtil.isEmpty(nodeState)) {
            nodeState = body.optString("nodeState");
        }
        StringBuilder sb = new StringBuilder();
        if (!StringUtil.isEmpty(nodeState)) {
            append(sb, "状态=" + nodeState);
        }
        String progress = body.optString("currentSiteProgress");
        if (!StringUtil.isEmpty(progress)) {
            append(sb, "站点进度=" + progress + "%");
        }
        String siteId = body.optString("currentSiteId");
        if (!StringUtil.isEmpty(siteId)) {
            append(sb, "站点=" + siteId);
        }
        String siteName = body.optString("currentSiteName");
        if (StringUtil.isEmpty(siteName)) {
            siteName = siteNameOf(body, siteId);
        }
        if (!StringUtil.isEmpty(siteName)) {
            append(sb, "站点名=" + siteName);
        }
        String completed = body.optString("completedSiteCount");
        if (!StringUtil.isEmpty(completed)) {
            append(sb, "已完成站点=" + completed);
        }
        String forwardNode = body.optString("forwardNode");
        if (!StringUtil.isEmpty(forwardNode)) {
            append(sb, "节点=" + forwardNode);
        }
        return sb.toString();
    }

    /** 从 playingSites 里按 currentSiteId 找站名。 */
    private static String siteNameOf(JSONObject body, String siteId) {
        if (StringUtil.isEmpty(siteId)) {
            return "";
        }
        JSONArray sites = body.optJSONArray("playingSites");
        if (sites == null) {
            return "";
        }
        for (int i = 0; i < sites.length(); i++) {
            JSONObject site = sites.optJSONObject(i);
            if (site != null && siteId.equals(site.optString("siteId"))) {
                return site.optString("siteName");
            }
        }
        return "";
    }

    private static void append(StringBuilder sb, String text) {
        if (sb.length() > 0) {
            sb.append(" ");
        }
        sb.append(text);
    }

    /** 活动积分: data.userPointsInfo.points。 */
    private static int pointsOf(JSONObject indexBody) {
        if (indexBody == null) {
            return -1;
        }
        JSONObject info = indexBody.optJSONObject("userPointsInfo");
        if (info == null) {
            return -1;
        }
        return toInt(info.optString("points"), -1);
    }

    /** 单次前进消耗的活动积分: 缺省 5。 */
    private static int singleConsumeOf(JSONObject indexBody) {
        if (indexBody == null) {
            return 5;
        }
        JSONObject info = indexBody.optJSONObject("userPointsInfo");
        if (info == null) {
            return 5;
        }
        int unit = toInt(info.optString("singleConsumePoints"), 5);
        return unit <= 0 ? 5 : unit;
    }

    private static int indexOf(List<Record> records, String playingId) {
        if (StringUtil.isEmpty(playingId)) {
            return -1;
        }
        for (int i = 0; i < records.size(); i++) {
            if (playingId.equals(records.get(i).playingId)) {
                return i;
            }
        }
        return -1;
    }

    /** 以当前记录为起点做环形排序, 保证先刷当前城市再依次切换。 */
    private static List<Record> rotateFrom(List<Record> records, int index) {
        List<Record> out = new ArrayList<>();
        if (records.isEmpty()) {
            return out;
        }
        int start = index >= 0 ? index : 0;
        for (int i = 0; i < records.size(); i++) {
            out.add(records.get((start + i) % records.size()));
        }
        if (out.size() > MAX_RECORDS_PER_ROUND) {
            return new ArrayList<>(out.subList(0, MAX_RECORDS_PER_ROUND));
        }
        return out;
    }

    private static long randomDelay() {
        long span = FORWARD_INTERVAL_MAX_MS - FORWARD_INTERVAL_MIN_MS;
        return FORWARD_INTERVAL_MIN_MS + (long) (Math.random() * span);
    }

    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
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

    // ═══════════════════════════ 内部数据结构 ═══════════════════════════

    /** 一条「我参与过」的城市游玩记录。 */
    private static final class Record {

        final String playingId;
        final String cityName;
        final String siteName;
        final int todayCount;
        final String lastDate;
        /** 本轮已经前进的次数(用于汇总展示) */
        int drained;
        /** 本轮已收到服务端上限, 该记录今日不用再刷 */
        boolean full;

        Record(String playingId, String cityName, String siteName, int todayCount, String lastDate) {
            this.playingId = playingId;
            this.cityName = StringUtil.isEmpty(cityName) ? "?" : cityName;
            this.siteName = StringUtil.isEmpty(siteName) ? "?" : siteName;
            this.todayCount = todayCount;
            this.lastDate = lastDate == null ? "" : lastDate;
        }

        int remain(int ceiling) {
            int used = Math.max(0, todayCount);
            return Math.max(0, ceiling - used);
        }

        /** 本轮跑完后的剩余次数: 已收到服务端上限则为 0, 否则扣掉本轮已刷的次数。 */
        int remainAfterRound(int ceiling) {
            if (full) {
                return 0;
            }
            return Math.max(0, remain(ceiling) - drained);
        }

        String label() {
            return cityName + "·" + siteName + "(" + playingId + ")";
        }

        String shortLabel() {
            return cityName + "·" + siteName;
        }
    }

    /** 单条记录的前进结果。 */
    private static final class DrainResult {

        int done;
        int tasksDone;
        boolean reachedLimit;
        boolean stopByPoints;
        boolean hardFail;
        String lastState = "";
        String lastDetail = "";
    }
}
