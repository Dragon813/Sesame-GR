package io.github.Dragon813.sesame.model.task.antOrchard;

import android.content.Context;
import android.content.Intent;
import io.github.Dragon813.sesame.BuildConfig;
import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.hook.Toast;
import io.github.Dragon813.sesame.mtop.bridge.MtopCaller;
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
public final class OrchardFertilizerLedger {
    private static final String API = "mtop.tmall.farm.orchard.extra.set";
    private static final long AUTO_SYNC_INTERVAL = 1800000;
    private static final int MAX_PAGES = 24;
    private static final int PAGE_SIZE = 50;
    private static final Pattern SPREAD_TITLE = Pattern.compile("施肥(?:\\s*[0-9]+\\s*次)?");
    private static final AtomicBoolean SYNCING = new AtomicBoolean();
    private static final Map<String, Long> LAST_ATTEMPT = new HashMap();

    private OrchardFertilizerLedger() {
    }

    public static void sync(boolean z) {
        AtomicBoolean atomicBoolean = SYNCING;
        try {
            if (!atomicBoolean.compareAndSet(false, true)) {
                if (z) {
                    Toast.show("肥料明细正在同步", true);
                    return;
                }
                return;
            }
            try {
                String userId = ApplicationHook.getUserId();
                if (userId != null && !userId.isEmpty() && userId.equals(UserIdMap.getCurrentUid())) {
                    long jCurrentTimeMillis = System.currentTimeMillis();
                    Map<String, Long> map = LAST_ATTEMPT;
                    Long l = map.get(userId);
                    if (!z && l != null && jCurrentTimeMillis >= l.longValue() && jCurrentTimeMillis - l.longValue() < AUTO_SYNC_INTERVAL && AccountDailyStatistics.date(jCurrentTimeMillis).equals(AccountDailyStatistics.date(l.longValue()))) {
                        atomicBoolean.set(false);
                        return;
                    }
                    map.put(userId, Long.valueOf(jCurrentTimeMillis));
                    syncAccount(userId, jCurrentTimeMillis);
                    Context context = ApplicationHook.getContext();
                    if (context != null) {
                        context.sendBroadcast(new Intent("io.github.Dragon813.sesame.update").setPackage(BuildConfig.APPLICATION_ID));
                    }
                    Log.farm("芭芭农场肥料明细同步成功");
                    if (z) {
                        Toast.show("当前账号肥料明细已同步", true);
                    }
                    atomicBoolean.set(false);
                    return;
                }
                if (z) {
                    Toast.show("请先登录支付宝并等待芝麻粒加载", true);
                }
                atomicBoolean.set(false);
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                StringBuilder sb = new StringBuilder("芭芭农场肥料明细同步失败：");
                sb.append(e instanceof SyncFailure ? e.getMessage() : "流水格式异常或同步中断");
                Log.farm(sb.toString());
                if (z) {
                    Toast.show("肥料明细同步失败，请在农场日志查看", true);
                }
                SYNCING.set(false);
            }
        } catch (Throwable th) {
            SYNCING.set(false);
            throw th;
        }
    }

    private static void syncAccount(String str, long j) throws Exception {
        HashSet hashSet;
        JSONObject jSONObjectLoad = AccountDailyStatistics.ORCHARD.load(str);
        JSONObject jSONObjectOptJSONObject = jSONObjectLoad.optJSONObject("days");
        if (jSONObjectOptJSONObject == null) {
            jSONObjectOptJSONObject = new JSONObject();
        }
        String str2 = "updatedAt";
        long j2 = j;
        Calendar calendarFirstDay = firstDay(j2, jSONObjectLoad.optLong("updatedAt"));
        String strDate = AccountDailyStatistics.date(j);
        long timeInMillis = calendarFirstDay.getTimeInMillis();
        HashSet hashSet2 = new HashSet();
        Map<String, Totals> map = new HashMap<>();
        map.put(strDate, new Totals());
        String str3 = null;
        int i = 1;
        boolean z = false;
        boolean z2 = false;
        while (i <= 24 && !z) {
            if (i > 1) {
                Thread.sleep(250L);
                z2 = true;
            }
            JSONObject jSONObjectRequestPage = requestPage(str, i);
            JSONArray jSONArray = jSONObjectRequestPage.getJSONArray("result");
            String str4 = str2;
            String string = jSONArray.toString();
            JSONObject jSONObject = jSONObjectLoad;
            if (i == 1) {
                str3 = string;
            }
            if (!hashSet2.add(string)) {
                throw new SyncFailure("接口返回重复分页");
            }
            int i2 = 0;
            while (true) {
                if (i2 >= jSONArray.length()) {
                    hashSet = hashSet2;
                    break;
                }
                JSONObject jSONObject2 = jSONArray.getJSONObject(i2);
                hashSet = hashSet2;
                long j3 = Long.parseLong(jSONObject2.getString("createTime"));
                if (j3 < 1000000000000L || j3 > j2) {
                    throw new SyncFailure("流水时间变动，请重试");
                }
                if (j3 < timeInMillis) {
                    j2 = j3;
                    z = true;
                    break;
                }
                String strDate2 = AccountDailyStatistics.date(j3);
                Totals totals = (Totals) map.get(strDate2);
                if (totals == null) {
                    totals = new Totals();
                    map.put(strDate2, totals);
                }
                totals.record(Long.parseLong(jSONObject2.getString("detail")), jSONObject2.optString("title"));
                i2++;
                j2 = j3;
                hashSet2 = hashSet;
                timeInMillis = timeInMillis;
            }
            z |= jSONArray.length() == 0 || "false".equals(jSONObjectRequestPage.optString("hasNextPage"));
            i++;
            str2 = str4;
            jSONObjectLoad = jSONObject;
            hashSet2 = hashSet;
            timeInMillis = timeInMillis;
        }
        JSONObject jSONObject3 = jSONObjectLoad;
        String str5 = str2;
        if (z2) {
            Thread.sleep(250L);
            if (!str3.equals(requestPage(str, 1).getJSONArray("result").toString())) {
                throw new SyncFailure("同步期间有新流水，请重试");
            }
        }
        String strDate3 = AccountDailyStatistics.date(j2);
        if (!z && strDate3.equals(strDate)) {
            throw new SyncFailure("当天明细超出单次同步范围");
        }
        for (Map.Entry<String, Totals> entry : map.entrySet()) {
            if (z || ((String) entry.getKey()).compareTo(strDate3) > 0) {
                jSONObjectOptJSONObject.put((String) entry.getKey(), ((Totals) entry.getValue()).toJson());
            }
        }
        requireAccount(str);
        long jCurrentTimeMillis = System.currentTimeMillis();
        if (!strDate.equals(AccountDailyStatistics.date(jCurrentTimeMillis))) {
            throw new SyncFailure("同步跨日，请重试");
        }
        jSONObject3.put("days", jSONObjectOptJSONObject);
        jSONObject3.put(str5, jCurrentTimeMillis);
        if (!AccountDailyStatistics.ORCHARD.save(str, jSONObject3)) {
            throw new SyncFailure("本地统计保存失败");
        }
    }

    private static Calendar firstDay(long j, long j2) {
        Calendar calendar = Calendar.getInstance(AccountDailyStatistics.TIME_ZONE);
        calendar.setTimeInMillis(j);
        calendar.add(5, -6);
        long timeInMillis = calendar.getTimeInMillis();
        calendar.add(5, 5);
        calendar.setTimeInMillis(Math.max(timeInMillis, Math.min(j2, calendar.getTimeInMillis())));
        calendar.set(11, 0);
        calendar.set(12, 0);
        calendar.set(13, 0);
        calendar.set(14, 0);
        return calendar;
    }

    private static JSONObject requestPage(String str, int i) throws JSONException, SyncFailure {
        requireAccount(str);
        String strCall = MtopCaller.call(ApplicationHook.getClassLoader(), API, new JSONObject().put("bizCode", "fertilizer").put("bizParam", new JSONObject().put("action", "getFertilizerDetail").put("pageNum", i).put("pageSize", 50).toString()).toString());
        requireAccount(str);
        if (strCall == null) {
            throw new SyncFailure("MTOP 未返回响应");
        }
        JSONObject jSONObject = new JSONObject(strCall);
        JSONArray jSONArrayOptJSONArray = jSONObject.optJSONArray("ret");
        if (jSONArrayOptJSONArray != null) {
            String str2 = jSONArrayOptJSONArray.optString(0).split("::", 2)[0];
            if (!"SUCCESS".equals(str2)) {
                if (!str2.matches("[A-Z0-9_]{1,64}")) {
                    str2 = "MTOP 查询失败";
                }
                throw new SyncFailure(str2);
            }
        }
        JSONObject jSONObjectOptJSONObject = jSONObject.optJSONObject("data");
        return jSONObjectOptJSONObject == null ? jSONObject : jSONObjectOptJSONObject;
    }

    private static void requireAccount(String str) throws SyncFailure {
        if (!str.equals(ApplicationHook.getUserId()) || !str.equals(UserIdMap.getCurrentUid())) {
            throw new SyncFailure("同步期间账号发生变化");
        }
    }

    private static final class SyncFailure extends Exception {
        private SyncFailure(String str) {
            super(str);
        }
    }

    private static final class Totals {
        private long received;
        private long spread;
        private boolean unknownDeduction;

        private Totals() {
        }

        /* JADX INFO: Access modifiers changed from: private */
        public void record(long j, String str) {
            if (j > 0) {
                this.received += j;
                return;
            }
            if (j >= 0 || str.contains("金豆")) {
                return;
            }
            if (OrchardFertilizerLedger.SPREAD_TITLE.matcher(str.trim()).matches()) {
                this.spread -= j;
            } else {
                this.unknownDeduction = true;
            }
        }

        /* JADX INFO: Access modifiers changed from: private */
        public JSONObject toJson() throws JSONException {
            return new JSONObject().put("received", this.received).put("spread", this.spread).put("unknownDeduction", this.unknownDeduction);
        }
    }
}
