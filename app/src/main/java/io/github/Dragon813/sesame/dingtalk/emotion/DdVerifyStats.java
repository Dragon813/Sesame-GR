package io.github.Dragon813.sesame.dingtalk.emotion;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.github.Dragon813.sesame.dingtalk.account.DdAccountSwitchConfig;
import io.github.Dragon813.sesame.dingtalk.cache.DdGroupCache;
import io.github.Dragon813.sesame.dingtalk.config.DdConfig;

/**
 * 核贴统计: 用支付宝侧森林能量明细核对钉钉侧收到的贴贴是否真实到账。
 *
 * <p>收到的贴贴取自 emotion_messages(消息发送人是自己、贴手是别人),
 * 到账记录取自钉钉日志目录下 energy.yyyy-MM-dd.log 的
 * REWARDED_BY_DING_EMOJI 行; 能量相同且时间偏离不超过设置值时判定为已确认。
 * 若支付宝侧最新记录时间已超过“贴贴时间+偏离间隔”仍无法匹配,
 * 说明该笔贴贴没有对应的到账记录, 判定为失败。</p>
 */
public final class DdVerifyStats {

    /** 收到贴贴能量的业务类型 */
    private static final String RECEIVED = "REWARDED_BY_DING_EMOJI";

    private DdVerifyStats() {
    }

    /** 单条收到的贴贴。 */
    public static final class Event {
        public long giverUid;
        public String giverName = "";
        /** 贴贴时间(毫秒), 取 giverTime(updatedAt)。 */
        public long time;
        public int energy;
        public boolean confirmed;
        /** 支付宝数据已推进到该时间之后仍无法核对成功, 判定为失败。 */
        public boolean failed;
    }

    /** 给我贴贴的成员。 */
    public static final class Member {
        public long uid;
        public String name = "";
        public final List<Event> events = new ArrayList<>();
        public int confirmedCount;
        public int unconfirmedCount;
        public int failedCount;
    }

    /** 单个群的核贴结果。 */
    public static final class Group {
        public String cid = "";
        public String name = "";
        public final List<Member> members = new ArrayList<>();
        public int totalCount;
        public int totalEnergy;
        public int confirmedCount;
        public int unconfirmedCount;
        public int unconfirmedEnergy;
        public int failedCount;
    }

    /**
     * 统计当天所有群收到的贴贴并和支付宝能量明细核对。
     *
     * @param groups      需要统计的群
     * @param selfUid     当前钉钉账号 uid(收到贴贴的人)
     * @param deviationMs 判定为已确认的最大时间偏离(毫秒)
     * @param dingUid     钉钉 uid, 用于查找绑定的支付宝账号
     */
    public static List<Group> today(List<DdConfig.Group> groups, long selfUid,
                                    int deviationMs, String dingUid) {
        return today(groups, selfUid, deviationMs, dingUid, "");
    }

    /**
     * 统计当天所有群收到的贴贴并和支付宝能量明细核对。
     *
     * @param groups            需要统计的群
     * @param selfUid           当前钉钉账号 uid(收到贴贴的人)
     * @param deviationMs       判定为已确认的最大时间偏离(毫秒)
     * @param dingUid           钉钉 uid, 用于查找绑定的支付宝账号
     * @param alipayUidOverride 手动同步时实际查询的支付宝账号, 非空时优先于绑定关系
     */
    public static List<Group> today(List<DdConfig.Group> groups, long selfUid,
                                    int deviationMs, String dingUid, String alipayUidOverride) {
        List<Group> result = new ArrayList<>();
        if (groups == null || groups.isEmpty() || selfUid <= 0L) {
            return result;
        }
        ReceivedData data = loadReceivedEnergy(dingUid, alipayUidOverride);
        for (DdConfig.Group group : groups) {
            if (group == null || group.cid == null || group.cid.isEmpty()) {
                continue;
            }
            Group stat = group(group, selfUid, deviationMs, data.records, data.latestTime);
            if (stat.totalCount > 0) {
                result.add(stat);
            }
        }
        Collections.sort(result, (a, b) -> Integer.compare(b.totalCount, a.totalCount));
        return result;
    }

    /**
     * 统计单个群当天收到的贴贴。
     *
     * @param received 当天支付宝侧收到的能量记录, 每项为 [到账时间毫秒, 能量]
     */
    public static Group group(DdConfig.Group group, long selfUid, int deviationMs,
                              List<long[]> received) {
        long latest = 0L;
        if (received != null) {
            for (long[] record : received) {
                if (record != null && record.length >= 2 && record[0] > latest) {
                    latest = record[0];
                }
            }
        }
        return group(group, selfUid, deviationMs, received, latest);
    }

    /**
     * 统计单个群当天收到的贴贴。
     *
     * @param received         当天支付宝侧收到的能量记录, 每项为 [到账时间毫秒, 能量]
     * @param latestRecordTime 支付宝侧该账号最新记录时间, 用于判断未匹配贴贴是否确定失败
     */
    public static Group group(DdConfig.Group group, long selfUid, int deviationMs,
                              List<long[]> received, long latestRecordTime) {
        Group stat = new Group();
        stat.cid = group.cid;
        stat.name = group.name == null || group.name.isEmpty() ? group.cid : group.name;
        Map<Long, String> names = DdGroupCache.loadMembers(group.cid);
        Map<Long, Member> members = new LinkedHashMap<>();
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        JSONArray messages = DdEmotionJournal.loadMessagesForStats(group.cid);
        for (int i = 0; i < messages.length(); i++) {
            JSONObject msg = messages.optJSONObject(i);
            if (msg == null || msg.optLong("senderUid", 0L) != selfUid) {
                // 只统计别人贴到我自己发的消息上的贴贴
                continue;
            }
            long messageId = msg.optLong("messageId", 0L);
            JSONArray givers = msg.optJSONArray("givers");
            if (givers == null) {
                continue;
            }
            for (int j = 0; j < givers.length(); j++) {
                JSONObject giver = givers.optJSONObject(j);
                if (giver == null) {
                    continue;
                }
                long uid = giver.optLong("uid", 0L);
                int energy = giver.optInt("energy", 0);
                if (uid <= 0L || uid == selfUid || energy <= 0) {
                    continue;
                }
                // 核贴按当天贴贴时间统计: 取 updatedAt
                long giftTime = DdEmotionJournal.giverTime(giver);
                if (giftTime <= 0L || !DdEmotionJournal.isToday(giftTime)) {
                    continue;
                }
                // 同一贴贴事件出现在多个日期文件时只统计一次
                if (!seen.add(messageId + "|" + uid + "|" + giver.optString("emotionId", ""))) {
                    continue;
                }
                Member member = members.get(uid);
                if (member == null) {
                    member = new Member();
                    member.uid = uid;
                    String name = names.get(uid);
                    member.name = name == null || name.isEmpty() ? "用户" + uid : name;
                    members.put(uid, member);
                }
                Event event = new Event();
                event.giverUid = uid;
                event.giverName = member.name;
                event.time = giftTime;
                event.energy = energy;
                member.events.add(event);
            }
        }
        if (members.isEmpty()) {
            return stat;
        }
        boolean[] used = new boolean[received == null ? 0 : received.size()];
        long latestReceived = latestRecordTime;
        int deviation = Math.max(0, deviationMs);
        for (Member member : members.values()) {
            Collections.sort(member.events, (a, b) -> Long.compare(a.time, b.time));
            for (Event event : member.events) {
                int best = -1;
                long bestDiff = Long.MAX_VALUE;
                for (int k = 0; k < used.length; k++) {
                    if (used[k]) {
                        continue;
                    }
                    long[] record = received.get(k);
                    if (record == null || record.length < 2 || (int) record[1] != event.energy) {
                        continue;
                    }
                    long diff = Math.abs(record[0] - event.time);
                    if (diff < bestDiff) {
                        bestDiff = diff;
                        best = k;
                    }
                }
                if (best >= 0 && bestDiff <= deviation) {
                    used[best] = true;
                    event.confirmed = true;
                    member.confirmedCount++;
                    stat.confirmedCount++;
                } else {
                    // 支付宝数据已推进到核对时间点之后仍无匹配记录, 说明没有对应到账, 记为失败
                    event.failed = event.time > 0L && latestReceived > event.time + deviation;
                    if (event.failed) {
                        member.failedCount++;
                        stat.failedCount++;
                    }
                    member.unconfirmedCount++;
                    stat.unconfirmedCount++;
                    stat.unconfirmedEnergy += event.energy;
                }
                stat.totalCount++;
                stat.totalEnergy += event.energy;
            }
        }
        stat.members.addAll(members.values());
        Collections.sort(stat.members, (a, b) -> {
            int byUnconfirmed = Integer.compare(b.unconfirmedCount, a.unconfirmedCount);
            return byUnconfirmed != 0 ? byUnconfirmed : Integer.compare(b.events.size(), a.events.size());
        });
        return stat;
    }

    /** 支付宝侧当天记录: 可用于核对的到账能量记录 + 账号最新记录时间(含非贴贴类型)。 */
    private static final class ReceivedData {
        final List<long[]> records = new ArrayList<>();
        long latestTime;
    }

    /**
     * 读取当天支付宝侧收到的贴贴能量记录, 每项为 [到账时间毫秒, 能量];
     * 同时记录该账号当天任意能量记录的最晚时间, 用于判断核贴失败。
     */
    private static ReceivedData loadReceivedEnergy(String dingUid, String alipayUidOverride) {
        ReceivedData data = new ReceivedData();
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(
                new java.util.Date());
        File file = new File(DdConfig.getLogDirectory(), "energy." + today + ".log");
        if (!file.exists()) {
            return data;
        }
        long dayStart = startOfToday();
        // 手动同步过就按实际查询的支付宝账号过滤, 否则回退到钉钉账号绑定的支付宝账号
        String alipayUid = alipayUidOverride == null ? "" : alipayUidOverride.trim();
        if (alipayUid.isEmpty()) {
            alipayUid = alipayUidOf(dingUid);
        }
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(file), "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) {
                String[] parts = line.split("\\s*\\|\\s*");
                if (parts.length < 4) {
                    continue;
                }
                String owner = parts[parts.length - 1].trim();
                if (!alipayUid.isEmpty() && !alipayUid.equals(owner)) {
                    continue;
                }
                long time = parseTime(dayStart, parts[0].trim());
                if (time <= 0L) {
                    continue;
                }
                // 任意类型的能量记录都代表数据已推进到该时间点
                if (time > data.latestTime) {
                    data.latestTime = time;
                }
                if (!RECEIVED.equals(parts[2].trim())) {
                    continue;
                }
                long energy = parseEnergy(parts[1]);
                if (energy > 0L) {
                    data.records.add(new long[]{time, energy});
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return data;
    }

    private static long parseEnergy(String text) {
        if (text == null) {
            return 0L;
        }
        String value = text.trim();
        if (value.endsWith("g") || value.endsWith("G")) {
            value = value.substring(0, value.length() - 1);
        }
        try {
            return Math.abs((long) Double.parseDouble(value));
        } catch (Throwable t) {
            return 0L;
        }
    }

    /** 把 "HH:mm:ss.SSS" 换算成当天毫秒时间戳。 */
    private static long parseTime(long dayStart, String text) {
        if (dayStart <= 0L || text == null || text.isEmpty()) {
            return 0L;
        }
        try {
            String[] parts = text.split(":");
            if (parts.length < 3) {
                return 0L;
            }
            int hour = Integer.parseInt(parts[0].trim());
            int minute = Integer.parseInt(parts[1].trim());
            String secondText = parts[2].trim();
            int dot = secondText.indexOf('.');
            int second = Integer.parseInt(dot < 0 ? secondText : secondText.substring(0, dot));
            int millis = 0;
            if (dot >= 0) {
                String ms = (secondText.substring(dot + 1) + "000").substring(0, 3);
                millis = Integer.parseInt(ms);
            }
            return dayStart + hour * 3_600_000L + minute * 60_000L + second * 1000L + millis;
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static long startOfToday() {
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    private static String alipayUidOf(String dingUid) {
        if (dingUid == null || dingUid.isEmpty()) {
            return "";
        }
        try {
            String uid = DdAccountSwitchConfig.read().getDingTalkAlipayUidMap().get(dingUid);
            return uid == null ? "" : uid.trim();
        } catch (Throwable t) {
            return "";
        }
    }
}
