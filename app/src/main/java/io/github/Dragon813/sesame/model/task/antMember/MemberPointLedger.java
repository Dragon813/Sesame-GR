package io.github.Dragon813.sesame.model.task.antMember;

import android.content.Context;
import android.content.Intent;
import io.github.Dragon813.sesame.BuildConfig;
import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.hook.Toast;
import io.github.Dragon813.sesame.util.AccountDailyStatistics;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/* JADX INFO: loaded from: classes.dex */
public final class MemberPointLedger {
    private static final String API = "com.alipay.alipaymember.biz.rpc.member.h5.queryPointRecordV2";
    private static final long AUTO_SYNC_INTERVAL = 1800000;
    private static final String BALANCE_API = "com.alipay.alipaymember.biz.rpc.member.h5.queryMemberInfo";
    private static final int MAX_PAGES = 24;
    private static final int PAGE_SIZE = 20;
    private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final AtomicBoolean SYNCING = new AtomicBoolean();
    private static final Map<String, Long> LAST_ATTEMPT = new HashMap();

    private MemberPointLedger() {
    }

    /* JADX WARN: Code duplicated, block: B:39:0x0089 A[Catch: all -> 0x00bc, TryCatch #4 {all -> 0x00bc, blocks: (B:19:0x0061, B:37:0x0085, B:39:0x0089, B:40:0x0090, B:42:0x0099, B:44:0x00a0, B:46:0x00ac), top: B:57:0x0061 }] */
    /* JADX WARN: Code duplicated, block: B:42:0x0099 A[Catch: all -> 0x00bc, TryCatch #4 {all -> 0x00bc, blocks: (B:19:0x0061, B:37:0x0085, B:39:0x0089, B:40:0x0090, B:42:0x0099, B:44:0x00a0, B:46:0x00ac), top: B:57:0x0061 }] */
    /* JADX WARN: Code duplicated, block: B:43:0x009e  */
    /* JADX WARN: Code duplicated, block: B:46:0x00ac A[Catch: all -> 0x00bc, TRY_LEAVE, TryCatch #4 {all -> 0x00bc, blocks: (B:19:0x0061, B:37:0x0085, B:39:0x0089, B:40:0x0090, B:42:0x0099, B:44:0x00a0, B:46:0x00ac), top: B:57:0x0061 }] */
    /* JADX WARN: Code duplicated, block: B:65:? A[RETURN, SYNTHETIC] */
    public static void sync(boolean z) {
        if (!SYNCING.compareAndSet(false, true)) {
            if (z) {
                Toast.show("会员积分正在同步", true);
            }
            return;
        }
        boolean zSyncBalance = false;
        try {
            String userId = ApplicationHook.getUserId();
            requireAccount(userId);
            long jCurrentTimeMillis = System.currentTimeMillis();
            Long l = LAST_ATTEMPT.get(userId);
            if (!z && l != null && jCurrentTimeMillis >= l.longValue()
                    && jCurrentTimeMillis - l.longValue() < AUTO_SYNC_INTERVAL
                    && AccountDailyStatistics.date(jCurrentTimeMillis).equals(AccountDailyStatistics.date(l.longValue()))) {
                SYNCING.set(false);
                return;
            }
            LAST_ATTEMPT.put(userId, Long.valueOf(jCurrentTimeMillis));
            try {
                zSyncBalance = syncBalance(userId);
            } catch (Exception e2) {
                // 余额同步失败不阻断明细同步
            }
            syncAccount(userId, jCurrentTimeMillis);
            Log.other("会员积分明细同步成功");
            if (z) {
                Toast.show(zSyncBalance ? "当前账号会员积分已同步" : "积分明细已同步，本次余额未更新", true);
            }
            SYNCING.set(false);
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            Log.other("会员积分明细同步失败：同步中断");
            if (z) {
                Toast.show("会员积分同步失败，请在其他日志查看", true);
            }
        } catch (SyncFailure e) {
            Log.other("会员积分明细同步失败：" + e.getMessage());
            if (z) {
                Toast.show("会员积分同步失败，请在其他日志查看", true);
            }
        } catch (Throwable e) {
            Log.printStackTrace(e);
            Log.other("会员积分明细同步失败：积分流水格式异常或同步中断");
            if (z) {
                Toast.show("会员积分同步失败，请在其他日志查看", true);
            }
        }
        SYNCING.set(false);
        notifyHome();
    }
    private static void notifyHome() {
        Context context = ApplicationHook.getContext();
        if (context != null) {
            try {
                context.sendBroadcast(new Intent("io.github.Dragon813.sesame.update").setPackage(BuildConfig.APPLICATION_ID));
            } catch (RuntimeException unused) {
                Log.other("会员积分统计已保存，首页刷新通知失败");
            }
        }
    }

    private static boolean syncBalance(String str) throws SyncFailure {
        requireAccount(str);
        try {
            String strRequestString = ApplicationHook.requestString(BALANCE_API, new JSONArray().put(new JSONObject().put("needExpirePoint", false).put("needGrade", false).put("needPoint", true).put("sourcePassMap", sourcePassMap())).toString(), 1, 0);
            requireAccount(str);
            long balance = parseBalance(strRequestString);
            JSONObject jSONObjectLoad = AccountDailyStatistics.MEMBER_POINTS.load(str);
            jSONObjectLoad.put("pointBalance", balance).put("pointBalanceUpdatedAt", System.currentTimeMillis());
            requireAccount(str);
            if (!AccountDailyStatistics.MEMBER_POINTS.save(str, jSONObjectLoad)) {
                throw new SyncFailure("本地余额保存失败");
            }
            Log.other("会员积分余额同步成功");
            return true;
        } catch (SyncFailure | RuntimeException | JSONException unused) {
            requireAccount(str);
            Log.other("会员积分余额未更新，保留上次查询结果");
            return false;
        }
    }

    private static long parseBalance(String str) throws JSONException, SyncFailure {
        if (str == null) {
            throw new SyncFailure("余额查询未返回响应");
        }
        JSONObject jSONObject = new JSONObject(str);
        if (!jSONObject.optBoolean("success") || jSONObject.isNull("pointBalance")) {
            throw new SyncFailure("余额查询未返回有效余额");
        }
        long j = Long.parseLong(jSONObject.getString("pointBalance"));
        if (j >= 0) {
            return j;
        }
        throw new SyncFailure("余额为无效值");
    }

    private static void syncAccount(String str, long j) throws Exception {
        JSONObject jSONObjectLoad = AccountDailyStatistics.MEMBER_POINTS.load(str);
        JSONObject jSONObjectOptJSONObject = jSONObjectLoad.optJSONObject("days");
        if (jSONObjectOptJSONObject == null) {
            jSONObjectOptJSONObject = new JSONObject();
        }
        String strDate = AccountDailyStatistics.date(j);
        Calendar calendar = Calendar.getInstance(AccountDailyStatistics.TIME_ZONE);
        calendar.setTimeInMillis(j);
        calendar.add(5, -6);
        long timeInMillis = calendar.getTimeInMillis();
        calendar.add(5, 5);
        String strDate2 = AccountDailyStatistics.date(Math.max(timeInMillis, Math.min(jSONObjectLoad.optLong("updatedAt"), calendar.getTimeInMillis())));
        Map<String, Totals> map = new HashMap<>();
        map.put(strDate, new Totals());
        String strCollect = collect(str, Direction.EARNED, strDate2, strDate, map);
        String strCollect2 = collect(str, Direction.USED, strDate2, strDate, map);
        if (strDate.equals(strCollect) || strDate.equals(strCollect2)) {
            throw new SyncFailure("当天流水超出单次同步范围");
        }
        for (Map.Entry<String, Totals> entry : map.entrySet()) {
            String str2 = (String) entry.getKey();
            if (str2.compareTo(strCollect) > 0 && str2.compareTo(strCollect2) > 0) {
                Totals totals = (Totals) entry.getValue();
                jSONObjectOptJSONObject.put(str2, new JSONObject().put("earned", totals.earned).put("used", totals.used));
            }
        }
        requireAccount(str);
        long jCurrentTimeMillis = System.currentTimeMillis();
        if (strDate.equals(AccountDailyStatistics.date(jCurrentTimeMillis))) {
            jSONObjectLoad.put("days", jSONObjectOptJSONObject).put("updatedAt", jCurrentTimeMillis);
            if (!AccountDailyStatistics.MEMBER_POINTS.save(str, jSONObjectLoad)) {
                throw new SyncFailure("本地统计保存失败");
            }
            return;
        }
        throw new SyncFailure("同步期间日期发生变化");
    }

    private static String collect(String str, Direction direction, String str2, String str3, Map<String, Totals> map) throws Exception {
        HashSet hashSet = new HashSet();
        int i = 1;
        String string = str3;
        int i2 = 1;
        long j = 0;
        String str4 = null;
        while (i2 <= 24) {
            if (i2 > i) {
                Thread.sleep(250L);
            }
            JSONArray jSONArrayRequestPage = requestPage(str, direction, j);
            int i3 = 0;
            int i4 = 0;
            while (i3 < jSONArrayRequestPage.length()) {
                JSONArray jSONArray = jSONArrayRequestPage.getJSONObject(i3).getJSONArray("details");
                int i5 = 0;
                while (i5 < jSONArray.length()) {
                    JSONObject jSONObject = jSONArray.getJSONObject(i5);
                    string = jSONObject.getString("date");
                    String string2 = jSONObject.getString("datetime");
                    if (DATE.matcher(string).matches()) {
                        if (string2.startsWith(string + " ") && string.compareTo(str3) <= 0 && (str4 == null || string2.compareTo(str4) <= 0)) {
                            if (string.compareTo(str2) < 0) {
                                return "";
                            }
                            long j2 = Long.parseLong(jSONObject.getString("id"));
                            if (j2 <= 0 || !hashSet.add(Long.valueOf(j2))) {
                                throw new SyncFailure("接口返回重复或无效的流水编号");
                            }
                            Totals totals = map.get(string);
                            if (totals == null) {
                                totals = new Totals();
                                map.put(string, totals);
                            }
                            totals.record(direction, jSONObject.getString("recordType"), Long.parseLong(jSONObject.getString("point")));
                            i4++;
                            i5++;
                            map = map;
                            hashSet = hashSet;
                            str4 = string2;
                            j = j2;
                        }
                    }
                    throw new SyncFailure("流水日期或顺序与预期不符");
                }
                i3++;
                map = map;
                hashSet = hashSet;
            }
            HashSet hashSet2 = hashSet;
            if (i4 == 0) {
                return "";
            }
            i2++;
            hashSet = hashSet2;
            i = 1;
        }
        return string;
    }

    private static JSONArray requestPage(String str, Direction direction, long j) throws JSONException, SyncFailure {
        requireAccount(str);
        String strRequestString = ApplicationHook.requestString(API, new JSONArray().put(new JSONObject().put("type", direction.type).put("init", j == 0).put("pageSize", 20).put(direction.cursorKey, j).put("sourcePassMap", sourcePassMap())).toString(), 1, 0);
        requireAccount(str);
        if (strRequestString == null) {
            throw new SyncFailure("积分查询未返回响应");
        }
        JSONObject jSONObject = new JSONObject(strRequestString);
        if (!jSONObject.optBoolean("success")) {
            throw new SyncFailure("支付宝返回积分查询失败");
        }
        return jSONObject.getJSONArray("summaries");
    }

    private static JSONObject sourcePassMap() throws JSONException {
        return new JSONObject().put("innerSource", "").put("source", "ch_appcenter__chsub_9patch").put("unid", "");
    }

    private static void requireAccount(String str) throws SyncFailure {
        if (str == null || str.isEmpty() || !str.equals(UserIdMap.getCurrentUid()) || !str.equals(ApplicationHook.getUserId())) {
            throw new SyncFailure("请确认支付宝当前账号已登录，且同步期间未切换");
        }
    }

    private enum Direction {
        EARNED(1, "flowinSinceId", "PT_RECORD_IN"),
        USED(2, "flowoutSinceId", "PT_RECORD_OUT");

        private final String cursorKey;
        private final String recordType;
        private final int type;

        Direction(int i, String str, String str2) {
            this.type = i;
            this.cursorKey = str;
            this.recordType = str2;
        }
    }

    private static final class Totals {
        private long earned;
        private long used;

        private Totals() {
        }

        /* JADX INFO: Access modifiers changed from: private */
        public void record(Direction direction, String str, long j) throws SyncFailure {
            if (!direction.recordType.equals(str) || j == Long.MIN_VALUE || (direction != Direction.EARNED ? j > 0 : j < 0)) {
                throw new SyncFailure("积分变动方向与流水类型不符");
            }
            if (direction == Direction.EARNED) {
                this.earned += j;
            } else {
                this.used -= j;
            }
        }
    }

    private static final class SyncFailure extends Exception {
        private SyncFailure(String str) {
            super(str);
        }
    }
}
