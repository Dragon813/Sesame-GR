package io.github.Dragon813.sesame.dingtalk.water;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.dingtalk.task.DdLwpClient;
import io.github.Dragon813.sesame.util.Log;

/** 公益林明细首次历史初始化与后续增量同步。 */
public final class DdWaterFeedSync {

    public static final int INITIAL_PAGE_SIZE = 1000;
    public static final int INCREMENT_PAGE_SIZE = 200;

    private static final int MAX_PAGES = 500;
    private static final Map<String, Object> LOCKS = new ConcurrentHashMap<>();

    private DdWaterFeedSync() {
    }

    public static class Result {
        public boolean success;
        public boolean initial;
        public int pages;
        public int pageSize;
        public int added;
        public int serverCount;
        public int total;
        public String endReason = "";
        public String error = "";
    }

    /**
     * 首次按 1000 条拉取 31×24 小时；初始化完成后按 200 条查询，遇到本地已有记录停止。
     * 同一群串行，防止自动任务和设置页同时写入造成重复。
     */
    public static Result sync(String cid, long cooperateId, String bizType, DdLwpClient client) {
        Result result = new Result();
        if (cid == null || cid.isEmpty() || cooperateId <= 0L || client == null) {
            result.error = "公益林参数不完整";
            return result;
        }
        Object lock = LOCKS.get(cid);
        if (lock == null) {
            Object created = new Object();
            Object existing = LOCKS.putIfAbsent(cid, created);
            lock = existing == null ? created : existing;
        }
        synchronized (lock) {
            DdWaterFeedStore.Meta before = DdWaterFeedStore.loadMeta(cid);
            result.initial = !before.initialComplete;
            result.pageSize = result.initial ? INITIAL_PAGE_SIZE : INCREMENT_PAGE_SIZE;
            Set<String> known = DdWaterFeedStore.loadKeys(cid);
            Set<String> pendingKeys = new HashSet<>(known);
            JSONArray pendingIncremental = new JSONArray();
            long cutoff = System.currentTimeMillis() - DdWaterFeedStore.HISTORY_WINDOW_MILLIS;
            boolean completed = false;
            boolean invalidateInitial = false;
            DdRuntime.log("浇水明细", cid + (result.initial ? " 开始首次31×24小时历史同步" : " 开始增量同步")
                    + ", pageSize=" + result.pageSize + ", 本地已有=" + known.size());
            try {
                for (int page = 1; page <= MAX_PAGES; page++) {
                    JSONObject pageResult = client.queryWaterFeedPage(
                            cid, cooperateId, page, result.pageSize, bizType);
                    result.pages = page;
                    if (pageResult == null || !pageResult.optBoolean("success", false)) {
                        result.error = pageResult == null ? "服务器无响应"
                                : pageResult.optString("error", "服务器查询失败");
                        break;
                    }
                    JSONArray list = pageResult.optJSONArray("list");
                    int count = list == null ? 0 : list.length();
                    result.serverCount += count;
                    // 先判断重叠，再合并整页，避免同页的新记录被漏掉。
                    boolean reachedExisting = !result.initial
                            && DdWaterFeedStore.containsKnown(list, known);
                    int added = 0;
                    if (result.initial) {
                        // 首次失败后仍会全量重查，按页落盘不会形成增量锚点缺口。
                        added = DdWaterFeedStore.merge(cid, cooperateId, list, known);
                        if (added < 0) {
                            result.error = "本地JSONL写入失败";
                            break;
                        }
                        result.added += added;
                    } else if (list != null) {
                        // 增量先暂存；网络中途失败时不把半批新数据变成下次的停止锚点。
                        for (int i = 0; i < list.length(); i++) {
                            JSONObject item = list.optJSONObject(i);
                            if (item == null || !pendingKeys.add(DdWaterFeedStore.keyOf(item))) {
                                continue;
                            }
                            pendingIncremental.put(item);
                            added++;
                        }
                    }
                    boolean reachedCutoff = DdWaterFeedStore.reachesHistoryWindow(list, cutoff);
                    boolean serverHasMore = pageResult.optBoolean("serverHasMore",
                            pageResult.optBoolean("hasMore", false));
                    DdRuntime.log("浇水明细", cid + " 同步第" + page + "页"
                            + " 返回=" + count + " 新增=" + added
                            + " 遇到本地=" + reachedExisting + " 达到31×24小时=" + reachedCutoff
                            + " serverHasMore=" + serverHasMore);
                    if (reachedExisting) {
                        result.endReason = "遇到本地已有记录";
                    } else if (reachedCutoff) {
                        result.endReason = "达到31×24小时历史上限";
                    } else if (count == 0) {
                        result.endReason = "服务器空页";
                    } else if (!serverHasMore) {
                        result.endReason = "服务器hasMore=false";
                    } else {
                        continue;
                    }
                    if (!result.initial) {
                        int stored = DdWaterFeedStore.merge(
                                cid, cooperateId, pendingIncremental, known);
                        if (stored < 0) {
                            result.error = "本地JSONL写入失败";
                            // 可能只写入了部分月份，下次全量31×24小时补齐，不能只信本地锚点。
                            invalidateInitial = true;
                            break;
                        }
                        result.added = stored;
                    }
                    completed = true;
                    result.success = true;
                    break;
                }
                if (!completed && result.error.isEmpty()) {
                    result.error = "达到同步保护页数" + MAX_PAGES + "，尚未完成";
                }
            } catch (Throwable t) {
                result.success = false;
                result.error = String.valueOf(t.getMessage());
                Log.printStackTrace(t);
                DdRuntime.logThrowable("浇水明细", t);
            } finally {
                DdWaterFeedStore.Meta meta = DdWaterFeedStore.refreshMeta(
                        cid, completed, result.success, result.error, invalidateInitial);
                result.total = meta.totalCount;
            }
            DdRuntime.log("浇水明细", cid + (result.success ? " 同步完成" : " 同步中断")
                    + "\n模式: " + (result.initial ? "首次31×24小时" : "增量")
                    + "\n页数: " + result.pages + "\n每页请求: " + result.pageSize
                    + "\n服务器本次返回: " + result.serverCount
                    + "\n新增: " + result.added + "\n本地总数: " + result.total
                    + "\n结束原因: " + (result.success ? result.endReason : result.error));
            return result;
        }
    }
}
