package io.github.Dragon813.sesame.model.task.friend;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.entity.FriendCleanupPending;
import io.github.Dragon813.sesame.entity.FriendWatch;
import io.github.Dragon813.sesame.entity.UserEntity;
import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.RandomUtil;
import io.github.Dragon813.sesame.util.StringUtil;
import io.github.Dragon813.sesame.util.TimeUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

/**
 * 好友清理：按保护罩剩余时间、周偷取能量、好友总能量三个条件删除好友。
 *
 * <p>真正删除走支付宝自己的社交关系服务：
 * {@code RpcService#getRpcProxy(MobileRelationManageService)} 的
 * {@code handleRelation(HandleRelationReq)}，{@code bizType="2"}。
 *
 * <p>安全约束：默认只预演；每日/每周各扫描一次；白名单优先；每日删除上限；
 * 至少保留好友数；周条件只统计「本周确有偷取记录」且已跟踪满 7 天的好友。
 */
public final class FriendCleanup {

    private static final String TAG = "FriendCleanup";

    private static final String STATE_UID = "uid";
    private static final String STATE_LAST_DAILY = "lastDailyScanDate";
    private static final String STATE_LAST_WEEK = "lastWeekScanKey";
    private static final String STATE_LAST_DAILY_DRY = "lastDailyScanDryRun";
    private static final String STATE_LAST_WEEK_DRY = "lastWeekScanDryRun";
    private static final String STATE_DELETED_DATE = "deletedDate";
    private static final String STATE_DELETED_COUNT = "deletedCount";
    private static final String STATE_PENDING = "pending";
    private static final String STATE_FAILED_DATE = "failedDate";
    private static final String STATE_FAILED_USERS = "failedUsers";

    private static final int RESULT_SUCCESS = 100;

    private FriendCleanup() {
    }

    /** 查询好友保护罩剩余毫秒数：>0 表示保护中，0 表示无保护罩，-1 表示查询失败 */
    public interface ShieldQuery {
        long queryShieldRemainMs(String userId);
    }

    public static void run(boolean dryRun,
                           boolean shieldEnable, int shieldHours,
                           boolean weekEnable, int weekEnergy,
                           boolean avgEnable, int avgEnergy,
                           boolean totalEnable, int totalEnergy,
                           Set<String> whiteList, int maxPerDay, int keepMin,
                           int retryIntervalMin, int retryCount,
                           boolean force, ShieldQuery shieldQuery) {
        try {
            String selfId = UserIdMap.getCurrentUid();
            if (StringUtil.isEmpty(selfId)) {
                Log.record("好友清理⏭当前账号未识别，跳过");
                return;
            }
            String today = TimeUtil.getDateStr();
            String weekKey = currentWeekKey();
            JSONObject state = loadState(selfId);
            Set<String> failedToday = loadFailedToday(state, today);

            boolean hasDailyDry = state.has(STATE_LAST_DAILY_DRY);
            boolean hasWeekDry = state.has(STATE_LAST_WEEK_DRY);
            boolean lastDailyDry = hasDailyDry ? state.optBoolean(STATE_LAST_DAILY_DRY) : true;
            boolean lastWeekDry = hasWeekDry ? state.optBoolean(STATE_LAST_WEEK_DRY) : true;
            boolean dryChangedDaily = state.has(STATE_LAST_DAILY)
                    && (!hasDailyDry || lastDailyDry != dryRun);
            boolean dryChangedWeek = state.has(STATE_LAST_WEEK)
                    && (!hasWeekDry || lastWeekDry != dryRun);
            boolean dailyDue = (shieldEnable || avgEnable || totalEnable)
                    && (force || dryChangedDaily || !today.equals(state.optString(STATE_LAST_DAILY, "")));
            boolean weekDue = weekEnable && (isWeekend() || force)
                    && (force || dryChangedWeek || !weekKey.equals(state.optString(STATE_LAST_WEEK, "")));
            if (!dailyDue && !weekDue) {
                Log.record("好友清理⏭今日/本周已扫描（" + state.optString(STATE_LAST_DAILY, "-")
                        + "），本次不重复扫描；要立即重扫请在好友分组点「强制执行」");
                return;
            }
            if (force) {
                Log.record("好友清理⚡手动执行，忽略今日/本周已扫描标记");
            }
            else if (dryChangedDaily || dryChangedWeek) {
                Log.record("好友清理⚡预演开关已变化，本次重新扫描");
            }
            boolean dailyCompleted = dailyDue;
            if (!dryRun) {
                state.remove(STATE_PENDING);
            }

            List<UserEntity> friends = new ArrayList<>();
            for (UserEntity user : UserIdMap.getUserEntityCollection()) {
                if (user == null || StringUtil.isEmpty(user.getUserId())) {
                    continue;
                }
                if (selfId.equals(user.getUserId())) {
                    continue;
                }
                friends.add(user);
            }
            if (friends.isEmpty()) {
                Log.record("好友清理⏭好友列表为空，跳过（不标记为已完成）");
                return;
            }

            Map<String, FriendWatch> watchMap = new HashMap<>();
            boolean weekDataReliable = false;
            for (FriendWatch watch : FriendWatch.getList(selfId)) {
                watchMap.put(watch.id, watch);
                if (watch.getWeekGet() > 0) {
                    weekDataReliable = true;
                }
            }

            Log.record("好友清理🧹开始扫描：好友" + friends.size() + "人"
                    + (dailyDue ? "，保护罩/日均收取/总能量" : "")
                    + (weekDue ? "，周偷取" : "")
                    + (dryRun ? "（预演，不删除）" : ""));

            long shieldThresholdMs = Math.max(1, shieldHours) * 3600_000L;
            List<Candidate> candidates = new ArrayList<>();
            int shieldQueried = 0;
            int shieldFailed = 0;
            for (UserEntity friend : friends) {
                String userId = friend.getUserId();
                if (failedToday.contains(userId)) {
                    continue;
                }
                if (whiteList != null && whiteList.contains(userId)) {
                    continue;
                }
                FriendWatch watch = watchMap.get(userId);
                Candidate candidate = new Candidate();
                candidate.userId = userId;
                candidate.name = StringUtil.isEmpty(friend.getShowName()) ? userId : friend.getShowName();
                candidate.displayName = candidate.name + "（待删除）";
                candidate.account = friend.getAccount();
                candidate.watch = watch;

                if (dailyDue && shieldEnable) {
                    long remain = shieldQuery == null ? -1 : shieldQuery.queryShieldRemainMs(userId);
                    shieldQueried++;
                    if (remain < 0) {
                        shieldFailed++;
                    }
                    else if (remain > shieldThresholdMs) {
                        candidate.shieldRemainMs = remain;
                        candidate.reasons.add("保护罩剩余" + formatHours(remain) + "h>"
                                + shieldHours + "h");
                    }
                    TimeUtil.sleep(300L + RandomUtil.nextInt(0, 300));
                    if (shieldQueried % 20 == 0) {
                        Log.record("好友清理🧹保护罩查询进度 " + shieldQueried + "/" + friends.size());
                    }
                }

                if (dailyDue && totalEnable && watch != null && watch.getTotalEnergy() >= 0
                        && watch.getTotalEnergy() < totalEnergy) {
                    candidate.totalEnergy = watch.getTotalEnergy();
                    candidate.reasons.add("总能量" + watch.getTotalEnergy() + "g<" + totalEnergy + "g");
                }

                // 日均收取：总收 / (今天 - 开始统计日)，统计未满 7 天不检查
                if (dailyDue && avgEnable && watch != null && watch.getStartTimeMillis() > 0) {
                    int days = (int) trackedDays(watch.getStartTimeMillis());
                    if (days >= 7) {
                        int avg = watch.getAllGet() / days;
                        if (avg < avgEnergy) {
                            candidate.reasons.add("日均收取" + avg + "g<" + avgEnergy
                                    + "g(总收" + watch.getAllGet() + "g/" + days + "天)");
                        }
                    }
                }

                if (weekDue && weekEnable && weekDataReliable && watch != null
                        && trackedDays(watch.getStartTimeMillis()) >= 7
                        && watch.getWeekGet() < weekEnergy) {
                    candidate.weekGet = watch.getWeekGet();
                    candidate.reasons.add("周偷取" + watch.getWeekGet() + "g<" + weekEnergy + "g");
                }

                // 周偷取过低但统计未满 7 天：即使周能量低于阈值也先不删
                if (weekDue && weekEnable && weekDataReliable && watch != null
                        && watch.getWeekGet() < weekEnergy
                        && trackedDays(watch.getStartTimeMillis()) < 7) {
                    continue;
                }

                if (!candidate.reasons.isEmpty()) {
                    candidates.add(candidate);
                }
            }

            if (weekDue && weekEnable && !weekDataReliable) {
                Log.record("好友清理⏭本周还没有偷取记录，跳过周条件（避免把整周数据误判为0）");
            }
            if (shieldFailed > 0) {
                Log.record("好友清理⚠️保护罩查询失败" + shieldFailed + "人，已跳过这些好友");
                if (shieldQueried > 0 && shieldFailed >= shieldQueried) {
                    dailyCompleted = false;
                }
            }

            if (candidates.isEmpty()) {
                Log.record("好友清理✅没有满足删除条件的好友");
                if (dryRun) {
                    savePending(state, candidates);
                }
                markScanned(state, selfId, today, weekKey, dailyCompleted, weekDue, dryRun);
                saveState(state);
                return;
            }

            Collections.sort(candidates, (a, b) -> {
                int byTotal = Integer.compare(a.totalEnergy, b.totalEnergy);
                if (byTotal != 0) {
                    return byTotal;
                }
                return a.name.compareTo(b.name);
            });

            Log.forest("好友清理🧹候选" + candidates.size() + "人"
                    + (dryRun ? "（预演）" : "，准备删除"));
            int shown = 0;
            for (Candidate c : candidates) {
                if (shown++ >= 50) {
                    Log.forest("好友清理🧹……其余" + (candidates.size() - 50) + "人未逐条打印");
                    break;
                }
                Log.forest("好友清理🧹[" + (dryRun ? c.displayName : c.name) + "]#"
                        + joinReasons(c.reasons));
            }

            if (dryRun) {
                savePending(state, candidates);
            }
            else {
                state.remove(STATE_PENDING);
            }

            int deletedToday = today.equals(state.optString(STATE_DELETED_DATE, ""))
                    ? state.optInt(STATE_DELETED_COUNT, 0) : 0;
            int success = 0;
            int failed = 0;
            int attempted = 0;
            int remainingFriends = friends.size();
            boolean weekScanCompleted = true;
            for (Candidate c : candidates) {
                if (dryRun) {
                    continue;
                }
                if (remainingFriends - success <= keepMin) {
                    Log.record("好友清理⏹已达到至少保留" + keepMin + "人的下限，停止删除");
                    break;
                }
                if (maxPerDay > 0 && deletedToday + attempted >= maxPerDay) {
                    weekScanCompleted = false;
                    Log.record("好友清理⏹已达到每日删除上限" + maxPerDay + "人，剩余候选下次继续");
                    break;
                }
                attempted++;
                boolean ok = deleteWithRetry(c, retryIntervalMin, retryCount);
                if (ok) {
                    success++;
                    Log.forest("好友清理🗑已删除[" + c.name + "]#" + joinReasons(c.reasons));
                }
                else {
                    failed++;
                    failedToday.add(c.userId);
                }
                TimeUtil.sleep(1200L + RandomUtil.nextInt(0, 800));
            }
            saveFailedToday(state, today, failedToday);

            if (dryRun) {
                Log.record("好友清理🧹预演结束：候选" + candidates.size() + "人，未执行删除");
            }
            else {
                deletedToday += success;
                state.put(STATE_DELETED_DATE, today);
                state.put(STATE_DELETED_COUNT, deletedToday);
                Log.record("好友清理🧹本轮结束：尝试" + attempted + "，成功" + success
                        + "，失败" + failed + "，今日累计" + deletedToday);
            }
            if (failed > 0) {
                Log.record("好友清理🚫本轮有" + failed + "人删除失败，今天不再尝试（次数/间隔可在好友设置里调）");
            }
            markScanned(state, selfId, today, weekKey, dailyCompleted,
                    weekDue && weekScanCompleted, dryRun);
            saveState(state);
        }
        catch (Throwable t) {
            Log.error(TAG, "friendCleanup err");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 供好友统计列表长按「删除」使用：直接调用支付宝通讯录删除接口，
     * 成功后同步清理本地好友缓存、好友统计与待删名单。
     */
    public static boolean deleteFriendNow(String userId, String account, String name) {
        if (StringUtil.isEmpty(userId)) {
            return false;
        }
        Candidate candidate = new Candidate();
        candidate.userId = userId;
        candidate.account = account;
        candidate.name = StringUtil.isEmpty(name) ? userId : name;
        candidate.displayName = candidate.name;
        return deleteFriend(candidate);
    }

    private static String joinReasons(List<String> reasons) {
        StringBuilder sb = new StringBuilder();
        for (String r : reasons) {
            if (sb.length() > 0) {
                sb.append("；");
            }
            sb.append(r);
        }
        return sb.toString();
    }

    /** 当前自然周标识（年-周），周一为一周开始。 */
    private static String currentWeekKey() {
        Calendar c = Calendar.getInstance();
        c.setFirstDayOfWeek(Calendar.MONDAY);
        return c.get(Calendar.YEAR) + "-W" + c.get(Calendar.WEEK_OF_YEAR);
    }

    private static boolean isWeekend() {
        int day = Calendar.getInstance().get(Calendar.DAY_OF_WEEK);
        return day == Calendar.SATURDAY || day == Calendar.SUNDAY;
    }

    private static void savePending(JSONObject state, List<Candidate> candidates) throws JSONException {
        JSONArray array = new JSONArray();
        long now = System.currentTimeMillis();
        for (Candidate c : candidates) {
            JSONObject item = new JSONObject();
            item.put("userId", c.userId);
            item.put("name", c.name);
            item.put("displayName", c.displayName);
            item.put("reasons", joinReasons(c.reasons));
            item.put("totalEnergy", c.totalEnergy);
            item.put("weekGet", c.weekGet);
            item.put("shieldRemainMs", c.shieldRemainMs);
            item.put("time", now);
            array.put(item);
        }
        state.put(STATE_PENDING, array);
        state.put("pendingTime", now);
    }

    private static void markScanned(JSONObject state, String selfId, String today,
                                    String weekKey, boolean dailyDue, boolean weekDue,
                                    boolean dryRun) throws JSONException {
        state.put(STATE_UID, selfId);
        if (dailyDue) {
            state.put(STATE_LAST_DAILY, today);
            state.put(STATE_LAST_DAILY_DRY, dryRun);
        }
        if (weekDue) {
            state.put(STATE_LAST_WEEK, weekKey);
            state.put(STATE_LAST_WEEK_DRY, dryRun);
        }
    }

    /** 删除失败重试：每次间隔至少 1 分钟；达到最大次数后当天不再尝试该好友。 */
    private static boolean deleteWithRetry(Candidate candidate, int intervalMin, int retryCount) {
        int max = Math.max(1, Math.min(5, retryCount));
        int minutes = Math.max(1, Math.min(10, intervalMin));
        for (int attempt = 1; attempt <= max; attempt++) {
            if (deleteFriend(candidate)) {
                return true;
            }
            if (attempt < max) {
                Log.record("好友清理🔁[" + candidate.name + "]删除失败，"
                        + minutes + "分钟后第" + (attempt + 1) + "次重试");
                TimeUtil.sleep(minutes * 60_000L);
            }
        }
        return false;
    }

    private static Set<String> loadFailedToday(JSONObject state, String today) {
        Set<String> set = new LinkedHashSet<>();
        try {
            if (!today.equals(state.optString(STATE_FAILED_DATE, ""))) {
                return set;
            }
            JSONArray array = state.optJSONArray(STATE_FAILED_USERS);
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    String uid = array.optString(i, "");
                    if (!StringUtil.isEmpty(uid)) {
                        set.add(uid);
                    }
                }
            }
        }
        catch (Throwable ignored) {
        }
        return set;
    }

    private static void saveFailedToday(JSONObject state, String today, Set<String> failed) {
        try {
            if (failed == null || failed.isEmpty()) {
                state.remove(STATE_FAILED_USERS);
                state.remove(STATE_FAILED_DATE);
                return;
            }
            JSONArray array = new JSONArray();
            for (String uid : failed) {
                array.put(uid);
            }
            state.put(STATE_FAILED_USERS, array);
            state.put(STATE_FAILED_DATE, today);
        }
        catch (Throwable t) {
            Log.error(TAG, "save failed friends err");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 删除好友。与支付宝通讯录删除按钮同一路径：
     * RpcService#getRpcProxy(MobileRelationManageService)#handleRelation(bizType=2)。
     */
    private static boolean deleteFriend(Candidate candidate) {
        try {
            ClassLoader classLoader = ApplicationHook.getClassLoader();
            Object rpcService = ApplicationHook.getServiceObject(
                    "com.alipay.mobile.framework.service.common.RpcService");
            if (rpcService == null) {
                Log.forest("好友清理⚠️删除失败[" + candidate.name + "]：RpcService 不可用");
                return false;
            }
            Class<?> manageClass = XposedHelpers.findClass(
                    "com.alipay.mobilerelation.rpc.MobileRelationManageService", classLoader);
            Object manageService = XposedHelpers.callMethod(rpcService, "getRpcProxy", manageClass);

            Class<?> reqClass = XposedHelpers.findClass(
                    "com.alipay.mobilerelation.biz.shared.req.HandleRelationReq", classLoader);
            Object req = XposedHelpers.newInstance(reqClass);
            XposedHelpers.setObjectField(req, "targetUserId", candidate.userId);
            XposedHelpers.setObjectField(req, "bizType", "2");
            if (!StringUtil.isEmpty(candidate.account)) {
                XposedHelpers.setObjectField(req, "alipayAccount", candidate.account);
            }

            Object result = XposedHelpers.callMethod(manageService, "handleRelation", req);
            if (result == null) {
                Log.forest("好友清理⚠️删除失败[" + candidate.name + "]：返回为空");
                return false;
            }
            Object codeObj = XposedHelpers.getObjectField(result, "resultCode");
            int resultCode = codeObj instanceof Number ? ((Number) codeObj).intValue() : -1;
            if (resultCode == RESULT_SUCCESS) {
                removeLocalFriend(candidate.userId);
                return true;
            }
            String desc = "";
            try {
                Object descObj = XposedHelpers.getObjectField(result, "resultDesc");
                if (descObj != null) {
                    desc = String.valueOf(descObj);
                }
            }
            catch (Throwable ignored) {
            }
            Log.forest("好友清理⚠️删除失败[" + candidate.name + "](" + resultCode + ")" + desc);
        }
        catch (Throwable t) {
            Log.error(TAG, "deleteFriend err: " + candidate.name);
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    /**
     * 同步清理支付宝本地好友缓存（通讯录删除按钮里做的第一件事），
     * 避免本轮再次把已删好友当成候选。失败不影响服务端删除结果。
     */
    private static void removeLocalFriend(String userId) {
        try {
            ClassLoader classLoader = ApplicationHook.getClassLoader();
            Class<?> cacheClass = XposedHelpers.findClass(
                    "com.alipay.mobile.socialcommonsdk.bizdata.UserIndependentCache", classLoader);
            Class<?> daoClass = XposedHelpers.findClass(
                    "com.alipay.mobile.socialcommonsdk.bizdata.contact.data.AliAccountDaoOp", classLoader);
            Object dao;
            try {
                dao = XposedHelpers.callStaticMethod(cacheClass, "getCacheObj",
                        UserIdMap.getCurrentUid(), daoClass);
            }
            catch (Throwable ignored) {
                dao = XposedHelpers.callStaticMethod(cacheClass, "getCacheObj", daoClass);
            }
            XposedHelpers.callMethod(dao, "deleteAccountById", userId);
        }
        catch (Throwable t) {
            Log.i(TAG, "removeLocalFriend err: " + userId);
        }
        try {
            UserIdMap.remove(userId);
        }
        catch (Throwable ignored) {
        }
        try {
            FriendCleanupPending.remove(userId);
            FriendWatch.remove(userId);
        }
        catch (Throwable ignored) {
        }
    }

    private static JSONObject loadState(String selfId) throws JSONException {
        JSONObject state = new JSONObject();
        try {
            String body = FileUtil.readFromFile(FileUtil.getFriendCleanupFile());
            if (!StringUtil.isEmpty(body)) {
                state = new JSONObject(body);
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "loadState err");
            Log.printStackTrace(TAG, t);
        }
        if (!selfId.equals(state.optString(STATE_UID, selfId))) {
            state = new JSONObject();
            state.put(STATE_UID, selfId);
        }
        return state;
    }

    private static void saveState(JSONObject state) {
        try {
            File file = FileUtil.getFriendCleanupFile();
            FileUtil.write2File(state.toString(), file);
        }
        catch (Throwable t) {
            Log.error(TAG, "saveState err");
            Log.printStackTrace(TAG, t);
        }
    }

    private static long trackedDays(long startTimeMillis) {
        if (startTimeMillis <= 0) {
            return 0;
        }
        return Math.max(0, (System.currentTimeMillis() - startTimeMillis) / 86400_000L);
    }

    private static String formatHours(long millis) {
        return String.valueOf(Math.round(millis / 3600_000.0 * 10) / 10.0);
    }

    private static final class Candidate {
        String userId;
        String name;
        String displayName;
        String account;
        FriendWatch watch;
        int totalEnergy = -1;
        int weekGet;
        long shieldRemainMs;
        final List<String> reasons = new ArrayList<>();
    }
}
