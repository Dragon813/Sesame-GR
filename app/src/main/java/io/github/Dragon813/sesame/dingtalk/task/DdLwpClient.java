package io.github.Dragon813.sesame.dingtalk.task;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.dingtalk.account.DdAlipayAuth;
import io.github.Dragon813.sesame.dingtalk.emotion.DdEmotionTiers;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.util.Log;

/**
 * 钉钉 LWP 通道封装。
 *
 * <p>调用 {@code com.alibaba.lightapp.runtime.plugin.internal.Request.requestLwp} 发请求,
 * 通过 Hook 父类 {@code com.alibaba.lightapp.runtime.Plugin.success(JSONObject, String)}
 * 按 requestId 关联响应。</p>
 */
public class DdLwpClient {

    public static final String BASE_URL = "https://corplant-tree-h5.dingtalk.com";

    /** 群表情统计接口的独立域(合种群 LWP 域不同) */
    public static final String EMOTION_HOST = "https://emotion_interactive.flutter.dingtalk.com";

    private static final String REQUEST_CLASS = "com.alibaba.lightapp.runtime.plugin.internal.Request";

    private static final String PLUGIN_CLASS = "com.alibaba.lightapp.runtime.Plugin";

    private static final long TIMEOUT_MS = 10000L;

    private final ClassLoader classLoader;

    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    private Object requestInstance;

    private boolean hooked;

    public DdLwpClient(ClassLoader classLoader) {
        this.classLoader = classLoader;
        hookPluginSuccess();
    }

    private static class Pending {
        final CountDownLatch latch = new CountDownLatch(1);
        volatile JSONObject result;
    }

    private void hookPluginSuccess() {
        try {
            XposedHelpers.findAndHookMethod(PLUGIN_CLASS, classLoader, "success",
                    JSONObject.class, String.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                Pending item = pending.get((String) param.args[1]);
                                if (item != null) {
                                    item.result = (JSONObject) param.args[0];
                                    item.latch.countDown();
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            hooked = true;
            Log.i("dd: LWP success hook ok");
            DdRuntime.log("LWP", "success hook 成功");
        } catch (Throwable t) {
            hooked = false;
            Log.error("dd: LWP success hook failed: " + t.getMessage());
            DdRuntime.log("LWP", "success hook 失败: " + t.getMessage());
        }
    }

    public boolean isHooked() {
        return hooked;
    }

    /** 响应提示支付宝授权过期/掉绑时的续绑回调; 返回 true 表示续绑成功, 可重试原请求。 */
    public interface AuthExpiredListener {
        boolean onAuthExpired(String path, String body, JSONObject response);
    }

    private volatile AuthExpiredListener authExpiredListener;

    public void setAuthExpiredListener(AuthExpiredListener listener) {
        this.authExpiredListener = listener;
    }

    /**
     * 发起一次 LWP 请求, 返回 Plugin.success 回传的 JSONObject, 超时返回 null。
     */
    public JSONObject request(String path, String appId, String body, String referer) {
        return requestUrl(BASE_URL + path, path, appId, body, referer);
    }

    /**
     * 指定首参 URL 的 LWP 请求。首参是宿主页面地址(表情统计用独立域), 第二参才是 RPC 路径。
     */
    public JSONObject requestUrl(String url, String path, String appId, String body, String referer) {
        return requestUrl(url, path, appId, body, referer, true);
    }

    private JSONObject requestUrl(String url, String path, String appId, String body, String referer,
                                  boolean allowRenew) {
        if (!hooked) {
            DdRuntime.log("LWP", "未就绪, 跳过 " + path);
            return null;
        }
        Object request = obtainRequestInstance();
        if (request == null) {
            Log.error("dd: 无法创建 Request 实例");
            return null;
        }
        String requestId = "sesame_dd_" + System.currentTimeMillis() + "_" + (int) (Math.random() * 100000);
        Pending item = new Pending();
        pending.put(requestId, item);
        long start = System.currentTimeMillis();
        try {
            Method method = findRequestLwp(request.getClass());
            if (method == null) {
                Log.error("dd: 找不到 requestLwp");
                DdRuntime.log("LWP", "RPC 请求失败\n方法: " + path + "\n原因: 未找到 requestLwp");
                return null;
            }
            Map<String, String> headers = new HashMap<>();
            if (referer != null && !referer.isEmpty()) {
                headers.put("referer", referer);
            }
            method.setAccessible(true);
            DdRuntime.log("LWP", "RPC 请求\n方法: " + path + "\n参数: " + body
                    + "\nrequestId: " + requestId + "\nappId: " + appId
                    + "\nreferer: " + referer + "\nurl: " + url);
            method.invoke(request,
                    url,
                    path,
                    requestId,
                    System.currentTimeMillis(),
                    Boolean.TRUE,
                    appId,
                    body,
                    headers,
                    null);
            if (!item.latch.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                Log.error("dd: LWP 超时 " + path);
                DdRuntime.log("LWP", "RPC 响应超时\n方法: " + path + "\n参数: " + body
                        + "\n耗时: " + (System.currentTimeMillis() - start) + "ms"
                        + "\nrequestId: " + requestId);
                return null;
            }
            DdRuntime.log("LWP", "RPC 响应\n方法: " + path + "\n参数: " + body
                    + "\n数据: " + (item.result == null ? "null" : item.result.toString())
                    + "\n耗时: " + (System.currentTimeMillis() - start) + "ms"
                    + "\nrequestId: " + requestId);
            if (allowRenew && item.result != null && DdAlipayAuth.isAuthExpired(item.result)) {
                AuthExpiredListener listener = authExpiredListener;
                DdRuntime.log("授权续绑", "LWP 响应提示支付宝授权失效\n方法: " + path
                        + "\n数据: " + item.result);
                if (listener != null && listener.onAuthExpired(path, body, item.result)) {
                    DdRuntime.log("授权续绑", "续绑成功, 重试原请求\n方法: " + path);
                    return requestUrl(url, path, appId, body, referer, false);
                }
            }
            return item.result;
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.log("LWP", "RPC 请求异常\n方法: " + path + "\n参数: " + body
                    + "\n耗时: " + (System.currentTimeMillis() - start) + "ms"
                    + "\nrequestId: " + requestId + "\n异常: " + t);
            DdRuntime.logThrowable("LWP", t);
            return null;
        } finally {
            pending.remove(requestId);
        }
    }

    private Object obtainRequestInstance() {
        if (requestInstance != null) {
            return requestInstance;
        }
        try {
            Class<?> requestClass = XposedHelpers.findClassIfExists(REQUEST_CLASS, classLoader);
            if (requestClass == null) {
                return null;
            }
            try {
                requestInstance = requestClass.getDeclaredConstructor().newInstance();
            } catch (Throwable t) {
                if (t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null) {
                    Log.printStackTrace(t.getCause());
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
        return requestInstance;
    }

    private Method findRequestLwp(Class<?> requestClass) {
        for (Method method : requestClass.getDeclaredMethods()) {
            if (!method.getName().equals("requestLwp")) {
                continue;
            }
            if (method.getParameterTypes().length == 9) {
                return method;
            }
        }
        return null;
    }

    /**
     * 读取合种详情, 返回 responseText(JSONObject), 失败返回 null。
     */
    public JSONObject getCooperateDetail(String cid) {
        String body = "[{\"conversationId\":\"" + cid + "\",\"URLFrom\":\"\"}]";
        JSONObject response = request("/r/Adaptor/CooperateI/getDetailNew",
                "2019092567798650", body, "https://corplant-tree-h5.dingtalk.com/40plan/corplant-tree-h5/index.html");
        return parseResponseText(response);
    }

    /**
     * 浇水, 返回 responseText(JSONObject), 失败返回 null。
     */
    public JSONObject water(String cid, long cooperateId, int energy, String bizType) {
        String body = "[{\"conversationId\":\"" + cid + "\",\"cooperateId\":" + cooperateId
                + ",\"currentWateringEnergy\":" + energy
                + ",\"cooperateBizType\":\"" + safeBizType(bizType) + "\"}]";
        JSONObject response = request("/r/Adaptor/WateringI/watering",
                "2019092567798650", body, "https://corplant-tree-h5.dingtalk.com/40plan/corplant-tree-h5/index.html");
        return parseResponseText(response);
    }

    /**
     * 群人数较多时先查询是否可浇水。返回 null 表示查询失败(未知)。
     */
    public Boolean canUserWatering(String cid, long cooperateId, String bizType) {
        String body = waterQueryBody(cid, cooperateId, bizType);
        JSONObject response = request("/r/Adaptor/WateringQueryI/canUserWatering",
                "2019092567798650", body, "https://corplant-tree-h5.dingtalk.com/40plan/corplant-tree-h5/index.html");
        JSONObject json = parseResponseText(response);
        if (json == null) {
            return null;
        }
        Object value = findValue(json, "result");
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value != null) {
            return "true".equalsIgnoreCase(String.valueOf(value)) || "1".equals(String.valueOf(value));
        }
        Object success = findValue(json, "success");
        if (success instanceof Boolean) {
            return (Boolean) success;
        }
        return null;
    }

    /**
     * 从 getDetailNew 响应中取合种 ID(cooperateDetail.id)。
     */
    public long getCooperateId(JSONObject detail) {
        JSONObject cooperate = cooperateDetail(detail);
        long id = cooperate == null ? 0L : cooperate.optLong("id", 0L);
        if (id <= 0L) {
            // 少数版本把合种 ID 放在其他层级, 兜底全量查找
            long fallback = findLong(detail, "cooperateId");
            if (fallback > 0L) {
                id = fallback;
            }
        }
        return id;
    }

    /**
     * 合种状态, NORMAL 表示公益树正常。
     */
    public String getCooperateStatus(JSONObject detail) {
        JSONObject cooperate = cooperateDetail(detail);
        return cooperate == null ? "" : cooperate.optString("status", "");
    }

    /**
     * 合种名称(公益树名), 取不到返回空串; 调用方可用群名兜底。
     */
    public String getCooperateName(JSONObject detail) {
        JSONObject cooperate = cooperateDetail(detail);
        if (cooperate != null) {
            for (String key : new String[]{"name", "cooperateName", "treeName",
                    "plantName", "title", "nickName"}) {
                String name = cooperate.optString(key, "");
                if (!name.isEmpty()) {
                    return name;
                }
            }
        }
        if (detail != null) {
            for (String key : new String[]{"cooperateName", "treeName", "plantName"}) {
                String name = detail.optString(key, "");
                if (!name.isEmpty()) {
                    return name;
                }
            }
        }
        return "";
    }

    /**
     * 水池剩余总能量(克), 即 cooperateDetail.remainEnergy; 未开公益林或查询失败返回 -1。
     */
    public long getRemainEnergy(JSONObject detail) {
        JSONObject cooperate = cooperateDetail(detail);
        if (cooperate == null || !cooperate.has("remainEnergy")) {
            return -1L;
        }
        return cooperate.optLong("remainEnergy", -1L);
    }

    /**
     * 合种业务类型: 普通群为 GROUP, 企业/组织为 ORG(真实抓包确认)。
     */
    public String getCooperateBizType(JSONObject detail) {
        Object value = findValue(detail, "cooperateBizType");
        if (value instanceof String && !((String) value).isEmpty()) {
            return (String) value;
        }
        return "GROUP";
    }

    private static String safeBizType(String bizType) {
        return bizType == null || bizType.isEmpty() ? "GROUP" : bizType;
    }

    private JSONObject cooperateDetail(JSONObject detail) {
        Object value = findValue(detail, "cooperateDetail");
        return value instanceof JSONObject ? (JSONObject) value : null;
    }

    /**
     * 查询可浇水量、可用能量、最低浇水限制。
     * 返回 [-1, -1, -1] 表示查询失败。
     */
    public long[] queryWateringAvailability(String cid, long cooperateId, String bizType) {
        String body = waterQueryBody(cid, cooperateId, bizType);
        JSONObject response = request("/r/Adaptor/WateringQueryI/queryAvailableAndBalanceEvergy",
                "2019092567798650", body, "https://corplant-tree-h5.dingtalk.com/40plan/corplant-tree-h5/index.html");
        JSONObject json = parseResponseText(response);
        if (json == null) {
            return new long[]{-1L, -1L, -1L};
        }
        Object value = findValue(json, "result");
        JSONObject result = value instanceof JSONObject ? (JSONObject) value : json;
        long available = optLong(result, "availableEnergy", "available", "canUseEnergy", "energy");
        long balance = optLong(result, "balanceEnergy");
        long least = optLong(result, "leastWateringEnergy");
        return new long[]{available, balance, least};
    }

    /**
     * 服务端个人累计总水量(personalTotalEnergy), 用作总水量上限的权威值。
     * 返回 -1 表示查询失败。
     */
    public long queryPersonalTotalEnergy(String cid, long cooperateId, String bizType) {
        return queryPersonalEnergy(cid, cooperateId, bizType,
                "/r/Adaptor/WateringQueryI/organizaCooperatePlantRankNew", false);
    }

    /**
     * 服务端个人今日总水量(日榜), 用于浇水后确认。返回 -1 表示查询失败。
     */
    public long queryDailyTotalEnergy(String cid, long cooperateId, String bizType) {
        return queryPersonalEnergy(cid, cooperateId, bizType,
                "/r/Adaptor/WateringQueryI/wateringDailyRank", true);
    }

    /**
     * 查询当日浇水榜一页。
     * 钉钉公益树页面的真实调用是 wateringDailyRank, 榜单在 result.memberWateringDetails,
     * 每项字段为 displayName/headerPicUrl/totalEnergy/userId; 旧实现误读 personalWateringDetails,
     * 只拿到当前账号 1 条。
     */
    public JSONObject queryDailyRankPage(String cid, long cooperateId, int page, String bizType) {
        return queryRankPage(cid, cooperateId, page, bizType, true);
    }

    /**
     * 查询累计总榜一页(organizaCooperatePlantRankNew), 字段结构与日榜一致。
     */
    public JSONObject queryTotalRankPage(String cid, long cooperateId, int page, String bizType) {
        return queryRankPage(cid, cooperateId, page, bizType, false);
    }

    /**
     * 查询公益林浇水动态一页。动态包含成员、水量文本和 gmtCreate 毫秒时间戳。
     * 返回统一结构 {success,list,hasMore,serverHasMore,error}，由设置页逐页追加展示。
     */
    public JSONObject queryWaterFeedPage(String cid, long cooperateId, int page,
                                         int pageSize, String bizType) {
        JSONObject result = new JSONObject();
        JSONArray list = new JSONArray();
        try {
            result.put("success", false);
            result.put("list", list);
            result.put("hasMore", false);
            result.put("serverHasMore", false);
            result.put("error", "");
        } catch (Throwable ignored) {
        }
        int safePage = Math.max(1, page);
        int safePageSize = Math.max(1, pageSize);
        String body = "[{\"conversationId\":\"" + cid + "\",\"cooperateId\":" + cooperateId
                + ",\"cooperateBizType\":\"" + safeBizType(bizType) + "\",\"page\":" + safePage
                + ",\"pageSize\":" + safePageSize + "}]";
        JSONObject response = request("/r/Adaptor/CoPlantFeedQueryI/queryCoPlantFeeds",
                "2019092567798650", body,
                "https://corplant-tree-h5.dingtalk.com/40plan/corplant-tree-h5/index.html");
        JSONObject json = parseResponseText(response);
        if (json == null) {
            try {
                result.put("error", "服务器无响应");
            } catch (Throwable ignored) {
            }
            DdRuntime.log("浇水明细", cid + " 第" + safePage + "页无响应");
            return result;
        }
        if (!json.optBoolean("success", false)) {
            String error = json.optString("errorMsg", json.optString("errorMessage",
                    json.optString("message", "查询失败")));
            try {
                result.put("error", error);
            } catch (Throwable ignored) {
            }
            DdRuntime.log("浇水明细", cid + " 第" + safePage + "页查询失败: " + error);
            return result;
        }
        Object value = findValue(json, "result");
        JSONObject bodyResult = value instanceof JSONObject ? (JSONObject) value : json;
        Object feedValue = findValue(bodyResult, "feedResponses");
        if (feedValue instanceof JSONArray) {
            list = (JSONArray) feedValue;
        }
        boolean serverHasMore = bodyResult.optBoolean("hasMore", list.length() >= safePageSize);
        // 空页、短页都表示已经到末尾，避免服务器 hasMore 异常时反复请求同一批数据。
        boolean hasMore = serverHasMore && list.length() >= safePageSize;
        try {
            result.put("success", true);
            result.put("list", list);
            result.put("hasMore", hasMore);
            result.put("serverHasMore", serverHasMore);
        } catch (Throwable ignored) {
        }
        DdRuntime.log("浇水明细", cid + " 第" + safePage + "页 条数=" + list.length()
                + " hasMore=" + hasMore);
        return result;
    }

    private JSONObject queryRankPage(String cid, long cooperateId, int page,
                                     String bizType, boolean daily) {
        String label = daily ? "日榜" : "总榜";
        JSONObject result = new JSONObject();
        JSONArray list = new JSONArray();
        try {
            result.put("list", list);
            result.put("hasMore", false);
        } catch (Throwable ignored) {
        }
        // 与钉钉公益树页面真实请求一致: 日榜 type=1, 总榜不带 type
        String path = daily ? "/r/Adaptor/WateringQueryI/wateringDailyRank"
                : "/r/Adaptor/WateringQueryI/organizaCooperatePlantRankNew";
        String body = "[{\"conversationId\":\"" + cid + "\",\"cooperateId\":" + cooperateId
                + ",\"page\":" + page + ",\"pageSize\":20" + (daily ? ",\"type\":1" : "")
                + ",\"cooperateBizType\":\"" + safeBizType(bizType) + "\"}]";
        JSONObject response = request(path,
                "2019092567798650", body,
                "https://corplant-tree-h5.dingtalk.com/40plan/corplant-tree-h5/index.html");
        JSONObject json = parseResponseText(response);
        if (json == null) {
            DdRuntime.log("浇水榜", cid + " " + label + "第" + page + "页无响应");
            return result;
        }
        Object value = findValue(json, "result");
        JSONObject bodyResult = value instanceof JSONObject ? (JSONObject) value : json;
        JSONArray details = bodyResult.optJSONArray("memberWateringDetails");
        if (details == null) {
            details = bodyResult.optJSONArray("personalWateringDetails");
        }
        if (details == null) {
            details = bodyResult.optJSONArray("list");
        }
        if (details == null) {
            details = json.optJSONArray("memberWateringDetails");
        }
        try {
            if (details != null) {
                result.put("list", details);
            }
            result.put("hasMore", bodyResult.optBoolean("hasMore", false));
        } catch (Throwable ignored) {
        }
        if (details != null && details.length() > 0) {
            DdRuntime.log("浇水榜", cid + " " + label + "第" + page + "页 条数=" + details.length()
                    + " hasMore=" + bodyResult.optBoolean("hasMore", false)
                    + " 首条=" + String.valueOf(details.optJSONObject(0)));
        } else {
            String raw = json.toString();
            DdRuntime.log("浇水榜", cid + " " + label + "第" + page + "页为空, 响应="
                    + (raw.length() > 600 ? raw.substring(0, 600) + "..." : raw));
        }
        return result;
    }

    private long queryPersonalEnergy(String cid, long cooperateId, String bizType,
                                     String path, boolean daily) {
        String body = "[{\"conversationId\":\"" + cid + "\",\"cooperateId\":" + cooperateId
                + ",\"page\":1,\"pageSize\":20" + (daily ? ",\"type\":1" : "")
                + ",\"cooperateBizType\":\"" + safeBizType(bizType) + "\"}]";
        JSONObject response = request(path, "2019092567798650", body,
                "https://corplant-tree-h5.dingtalk.com/40plan/corplant-tree-h5/index.html");
        JSONObject json = parseResponseText(response);
        if (json == null || !json.optBoolean("success", false)) {
            return -1L;
        }
        Object value = findValue(json, "result");
        if (value instanceof JSONObject) {
            JSONArray details = ((JSONObject) value).optJSONArray("personalWateringDetails");
            if (details != null && details.length() > 0) {
                JSONObject first = details.optJSONObject(0);
                if (first != null) {
                    return first.optLong("personalTotalEnergy", -1L);
                }
            }
        }
        return findLong(json, "personalTotalEnergy");
    }

    /**
     * 浇水后校验结果。1=成功, 0=失败/未知, -1=掉绑(应停止后续浇水)。
     */
    public int verifyWatering(long wateringId, String cid, long cooperateId, String bizType) {
        if (wateringId <= 0L) {
            return 0;
        }
        String body = "[{\"id\":" + wateringId + ",\"conversationId\":\"" + cid
                + "\",\"cooperateId\":" + cooperateId
                + ",\"cooperateBizType\":\"" + safeBizType(bizType) + "\"}]";
        JSONObject response = request("/r/Adaptor/WateringQueryI/queryWateringResult",
                "2019092567798650", body, "https://corplant-tree-h5.dingtalk.com/40plan/corplant-tree-h5/index.html");
        JSONObject json = parseResponseText(response);
        if (json == null) {
            return 0;
        }
        if (json.optBoolean("success", false)) {
            return 1;
        }
        String code = json.optString("errorCode", "");
        if ("AUTH_CANCEL_ALIPAY".equals(code)) {
            return -1;
        }
        return 0;
    }

    /**
     * 从浇水响应中取 wateringId(result)。
     */
    public long parseWateringId(JSONObject response) {
        if (response == null) {
            return 0L;
        }
        long value = findLong(response, "result");
        return value > 0L ? value : 0L;
    }

    private static long optLong(JSONObject object, String... keys) {
        if (object == null) {
            return -1L;
        }
        for (String key : keys) {
            if (!object.has(key)) {
                continue;
            }
            Object value = object.opt(key);
            if (value instanceof Number) {
                return ((Number) value).longValue();
            }
            if (value instanceof String) {
                try {
                    return Long.parseLong((String) value);
                } catch (Throwable ignored) {
                }
            }
        }
        return -1L;
    }

    /**
     * 查询可用能量。返回 -1 表示查询失败(未知)。
     */
    public long queryAvailableEnergy(String cid, long cooperateId, String bizType) {
        String body = waterQueryBody(cid, cooperateId, bizType);
        JSONObject response = request("/r/Adaptor/WateringQueryI/queryAvailableAndBalanceEvergy",
                "2019092567798650", body, "https://corplant-tree-h5.dingtalk.com/40plan/corplant-tree-h5/index.html");
        JSONObject json = parseResponseText(response);
        if (json == null) {
            return -1L;
        }
        String[] keys = {"availableEnergy", "available", "canUseEnergy", "energy", "result"};
        for (String key : keys) {
            long value = findLong(json, key);
            if (value >= 0L) {
                return value;
            }
        }
        return -1L;
    }

    /**
     * 查询单条消息全部表情的统计(一次返回所有档位), 返回 emotionId -&gt; 人数;
     * 查询失败返回 null, 成功但某档位没人时不包含该档位。
     */
    public Map<String, Integer> queryEmotionStats(String cid, long sourceMessageId, String topicId) {
        String body = "[{\"cid\":\"" + cid + "\",\"sortType\":2,\"sourceMessageId\":\"" + sourceMessageId
                + "\",\"topicId\":\"" + safeTopicId(topicId) + "\"}]";
        JSONObject response = requestUrl(EMOTION_HOST,
                "/r/Adaptor/GroupConvTopic/getEmotionStats", "null", body, "");
        JSONObject json = parseResponseText(response);
        if (json == null) {
            return null;
        }
        Map<String, Integer> result = new LinkedHashMap<>();
        JSONArray stats = json.optJSONArray("emotionStats");
        if (stats == null) {
            return result;
        }
        for (int i = 0; i < stats.length(); i++) {
            JSONObject item = stats.optJSONObject(i);
            if (item == null) {
                continue;
            }
            String emotionId = item.optString("emotionId", "");
            if (emotionId.isEmpty()) {
                JSONObject textEmotion = item.optJSONObject("textEmotion");
                emotionId = textEmotion == null ? "" : textEmotion.optString("emotionId", "");
            }
            if (emotionId.isEmpty()) {
                continue;
            }
            int count = item.optInt("emotionCount", item.optInt("count", 0));
            if (count > 0) {
                result.put(emotionId, count);
            }
        }
        return result;
    }

    /**
     * 查询单条消息某表情的被贴数。返回 -1 表示查询失败。
     */
    public int queryEmotionCount(String cid, long sourceMessageId, String emotionId) {
        return queryEmotionCount(cid, sourceMessageId, "0", emotionId);
    }

    /**
     * 查询单条消息某表情的被贴数(可指定 topicId)。返回 -1 表示查询失败。
     */
    public int queryEmotionCount(String cid, long sourceMessageId, String topicId,
                                 String emotionId) {
        Map<String, Integer> stats = queryEmotionStats(cid, sourceMessageId, topicId);
        if (stats == null) {
            return -1;
        }
        Integer count = stats.get(emotionId);
        return count == null ? 0 : count;
    }

    /**
     * 查询单条消息某表情的贴手明细(单页)，返回原始回包，失败返回 null。
     *
     * <p>首页 lastCreateAt=0；hasMoreEmotions=true 时用上一页最后一条的
     * createAt 作为下一页的 lastCreateAt。</p>
     */
    public JSONObject queryReplyEmotionsPage(String cid, long sourceMessageId, String topicId,
                                             String emotionId, long lastCreateAt, int pageSize) {
        return queryReplyEmotionsPage(cid, sourceMessageId, topicId, emotionId, null,
                lastCreateAt, pageSize);
    }

    /**
     * 查询单条消息某表情的贴手明细(单页)，textEmotion 传消息样本里的完整表情对象。
     *
     * <p>服务端要求 textEmotion 带全 emotionName/backgroundId/backgroundMediaId/text，
     * 只传 emotionId 会返回 900 系统繁忙；样本里没有时回退到本机缓存的档位素材。</p>
     */
    public JSONObject queryReplyEmotionsPage(String cid, long sourceMessageId, String topicId,
                                             String emotionId, JSONObject textEmotion,
                                             long lastCreateAt, int pageSize) {
        String body = "[{\"topicId\":\"" + safeTopicId(topicId) + "\""
                + ",\"cid\":\"" + cid + "\""
                + ",\"pageSize\":" + Math.max(1, pageSize)
                + ",\"sortType\":2"
                + ",\"sourceMessageId\":\"" + sourceMessageId + "\""
                + ",\"lastCreateAt\":" + Math.max(0L, lastCreateAt)
                + ",\"emotionTypeV2\":2"
                + ",\"emotionName\":\"升级\""
                + ",\"textEmotion\":" + buildTextEmotion(emotionId, textEmotion) + "}]";
        return parseResponseText(requestUrl(EMOTION_HOST,
                "/r/Adaptor/GroupConvTopic/getReplyEmotionsByEmotion", "null", body, ""));
    }

    /** 组装服务端要求的完整 textEmotion, 样本优先, 其次本机缓存的档位素材。 */
    private static JSONObject buildTextEmotion(String emotionId, JSONObject sample) {
        JSONObject text = new JSONObject();
        try {
            String id = emotionId == null ? "" : emotionId;
            String name = sample == null ? "" : sample.optString("emotionName", "");
            String backgroundId = sample == null ? "" : sample.optString("backgroundId", "");
            String mediaId = sample == null ? "" : sample.optString("backgroundMediaId", "");
            if (id.isEmpty() && sample != null) {
                id = sample.optString("emotionId", "");
            }
            if (name.isEmpty() || mediaId.isEmpty()) {
                for (DdEmotionTiers.Tier tier : DdEmotionTiers.tiers()) {
                    if (tier == null || !id.equals(tier.id)) {
                        continue;
                    }
                    if (name.isEmpty()) {
                        name = tier.name;
                    }
                    if (mediaId.isEmpty()) {
                        mediaId = tier.backgroundMediaId;
                    }
                    if (backgroundId.isEmpty()) {
                        backgroundId = tier.backgroundId;
                    }
                    break;
                }
            }
            text.put("emotionName", name);
            text.put("backgroundId", backgroundId.isEmpty() ? JSONObject.NULL : backgroundId);
            text.put("backgroundMediaId", mediaId);
            text.put("text", JSONObject.NULL);
            text.put("emotionId", id);
        } catch (Throwable ignored) {
        }
        return text;
    }

    /**
     * 查询单条消息某表情的被贴明细条数。返回 -1 表示查询失败。
     */
    public int queryReplyEmotionCount(String cid, long sourceMessageId, String emotionId) {
        JSONObject json = queryReplyEmotionsPage(cid, sourceMessageId, "0", emotionId, 0L, 20);
        if (json == null) {
            return -1;
        }
        JSONArray emotions = json.optJSONArray("emotions");
        return emotions == null ? 0 : emotions.length();
    }

    private static String safeTopicId(String topicId) {
        if (topicId == null || topicId.isEmpty()) {
            return "0";
        }
        return topicId.replace("\"", "");
    }

    private String waterQueryBody(String cid, long cooperateId, String bizType) {
        return "[{\"conversationId\":\"" + cid + "\",\"cooperateId\":" + cooperateId
                + ",\"cooperateBizType\":\"" + safeBizType(bizType) + "\"}]";
    }

    private static Object findValue(JSONObject object, String key) {
        if (object == null) {
            return null;
        }
        if (object.has(key)) {
            return object.opt(key);
        }
        JSONArray names = object.names();
        if (names == null) {
            return null;
        }
        for (int i = 0; i < names.length(); i++) {
            Object value = object.opt(names.optString(i));
            if (value instanceof JSONObject) {
                Object found = findValue((JSONObject) value, key);
                if (found != null) {
                    return found;
                }
            } else if (value instanceof JSONArray) {
                JSONArray array = (JSONArray) value;
                for (int j = 0; j < array.length(); j++) {
                    Object found = findValue(array.optJSONObject(j), key);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    private static long findLong(JSONObject object, String key) {
        Object value = findValue(object, key);
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value instanceof String) {
            try {
                return Long.parseLong((String) value);
            } catch (Throwable ignored) {
            }
        }
        return -1L;
    }

    /**
     * Plugin.success 回包的 responseText 是字符串化的 JSON, 这里统一解析。
     */
    public static JSONObject parseResponseText(JSONObject response) {
        if (response == null) {
            return null;
        }
        try {
            String text = response.optString("responseText", "");
            if (!text.isEmpty()) {
                if (text.startsWith("[")) {
                    JSONArray array = new JSONArray(text);
                    JSONObject wrapper = new JSONObject();
                    wrapper.put("array", array);
                    return wrapper;
                }
                return new JSONObject(text);
            }
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
        return response;
    }
}
