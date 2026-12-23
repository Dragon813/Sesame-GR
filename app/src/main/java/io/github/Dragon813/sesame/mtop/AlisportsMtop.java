package io.github.Dragon813.sesame.mtop;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Locale;

import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.mtop.bridge.MtopCaller;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.StringUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

/**
 * alisports 活动(乐游记体系)的 MTOP 调用基座。
 *
 * <p>鉴权链路与宿主一致: 先用小程序授权码换取 alisports 的 access_token 与 asac,
 * 之后所有请求头带 {@code alty_ext=version=2}、{@code alty_sso_token=<token>}、{@code asac},
 * 再通过宿主 MtopService 发请求。token 在进程内缓存, 账号切换或鉴权失败时自动重取。
 */
public final class AlisportsMtop {

    private AlisportsMtop() {
    }

    private static final String TAG = "AlisportsMtop";

    /** 乐游记小程序 appId */
    public static final String APP_ID = "2018073060792690";
    public static final String REFERER = "https://2018073060792690.hybrid.alipay-eco.com/index.html";

    private static final String API_AUTH_QUERY = "mtop.alisports.messi.user.auth.query";
    private static final String API_ALIPAY_GRANT = "mtop.alisports.passport.account.auth.alipaygrant";
    private static final String ALISP_APP_KEY = "alisp500055";
    private static final String SCOPE = "auth_user,auth_stepcounter,ant_zhimali_open";
    private static final String AUTH_STATE = "QnJpbmcgc21hbGwgYW5kIGJlYXV0aWZ1bCBjaGFuZ2VzIHRvIHRoZSB3b3JsZA==";
    private static final int TIMEOUT_MS = 20000;

    private static volatile String cachedToken = "";
    private static volatile String cachedAsac = "";
    private static volatile String cachedUid = "";

    // ═══════════════════════════ 授权 ═══════════════════════════

    /** 取一个可用的 access_token(空串表示失败)。force=true 时忽略缓存强制刷新。 */
    public static String ensureToken(boolean force) {
        String uid = currentUid();
        if (!uid.equals(cachedUid)) {
            cachedToken = "";
            cachedAsac = "";
            cachedUid = uid;
        }
        if (!force && !StringUtil.isEmpty(cachedToken)) {
            return cachedToken;
        }
        refreshToken();
        return cachedToken == null ? "" : cachedToken;
    }

    /** 作废缓存, 下次调用自动重取。 */
    public static void invalidate() {
        cachedToken = "";
        cachedAsac = "";
    }

    public static String stateText() {
        String token = cachedToken;
        return "授权[" + (StringUtil.isEmpty(token) ? "无可用token" : "已缓存token") + ", uid=" + currentUid() + "]";
    }

    private static synchronized void refreshToken() {
        try {
            // 主路径: 复用宿主会话直接换 alisports SSO token(无需授权码)
            String hostToken = queryHostSsoToken();
            if (!StringUtil.isEmpty(hostToken)) {
                cachedToken = hostToken;
                Log.record("乐游记授权: 已复用宿主会话拿到 alisports token");
                return;
            }
            // 兜底: auth_code 换 token
            String code = fetchAuthCode();
            if (StringUtil.isEmpty(code)) {
                Log.record("乐游记授权⚠️ 未取到授权码, 请确认支付宝已登录并在活动页打开过");
                return;
            }
            JSONObject data = new JSONObject();
            data.put("alisp_app_key", ALISP_APP_KEY);
            data.put("appid", APP_ID);
            data.put("auth_code", code);
            data.put("mode", 1);
            data.put("scope", SCOPE);
            data.put("sub_appkey", "");
            Result r = rawCall(API_ALIPAY_GRANT, "2.0", data.toString(), false, true, null);
            if (!r.ok || r.data == null) {
                Log.record("乐游记授权⚠️ 授权码换取 token 失败: " + r.brief());
                return;
            }
            JSONObject alisp = r.data.optJSONObject("alispData");
            String token = "";
            if (alisp != null) {
                token = alisp.optString("access_token", alisp.optString("sso_token", ""));
            }
            if (StringUtil.isEmpty(token)) {
                token = r.data.optString("accessToken",
                        r.data.optString("ssoToken", r.data.optString("access_token", "")));
            }
            String asac = r.data.optString("asac", "");
            if (!StringUtil.isEmpty(asac)) {
                cachedAsac = asac;
            }
            if (StringUtil.isEmpty(token) || "null".equals(token)) {
                Log.record("乐游记授权⚠️ 授权返回里没有 access_token");
                return;
            }
            cachedToken = token;
            Log.record("乐游记授权: 已获取 alisports token");
        } catch (Throwable t) {
            Log.error(TAG, "refreshToken err: " + t);
            Log.printStackTrace(TAG, t);
        }
    }

    /** 宿主会话直接换 alisports SSO token: mtop.alisports.messi.user.auth.query。 */
    private static String queryHostSsoToken() {
        try {
            JSONObject data = new JSONObject();
            data.put("forceRefresh", true);
            Result r = rawCall(API_AUTH_QUERY, "2.0", data.toString(), false, true, null);
            if (!r.ok || r.data == null) {
                Log.record("乐游记授权⚠️ 宿主会话换取 token 失败: " + r.brief());
                return "";
            }
            JSONObject body = r.body();
            if (body == null) {
                body = r.data;
            }
            String token = body.optString("ssoToken", "");
            if (StringUtil.isEmpty(token)) {
                token = body.optString("accessToken", "");
            }
            String asac = body.optString("asac", "");
            if (!StringUtil.isEmpty(asac)) {
                cachedAsac = asac;
            }
            if (StringUtil.isEmpty(token)) {
                Log.record("乐游记授权⚠️ 宿主会话返回里没有 ssoToken");
            }
            return token;
        } catch (Throwable t) {
            Log.error(TAG, "queryHostSsoToken err: " + t);
            return "";
        }
    }

    /** 通过宿主 Oauth2AuthCodeService 获取小程序授权码。 */
    private static String fetchAuthCode() {
        try {
            ClassLoader cl = ApplicationHook.getClassLoader();
            if (cl == null) {
                return null;
            }
            Class<?> proxy = cl.loadClass("com.alibaba.ariver.kernel.common.RVProxy");
            Class<?> serviceCls = cl.loadClass("com.alibaba.ariver.permission.api.proxy.Oauth2AuthCodeService");
            Object service = proxy.getMethod("get", Class.class).invoke(null, serviceCls);
            if (service == null) {
                Log.i(TAG, "Oauth2AuthCodeService 未就绪");
                return null;
            }
            Class<?> reqCls = cl.loadClass(
                    "com.alibaba.ariver.permission.openauth.model.request.AuthExecuteRequestModel");
            Object req = reqCls.newInstance();
            reqCls.getMethod("setAppId", String.class).invoke(req, APP_ID);
            reqCls.getMethod("setCurrentPageUrl", String.class).invoke(req, REFERER);
            reqCls.getMethod("setFromSystem", String.class).invoke(req, "mobilegw_android");
            reqCls.getMethod("setScopeNicks", java.util.List.class).invoke(req, Arrays.asList(
                    "auth_user", "auth_stepcounter", "ant_zhimali_open"));
            reqCls.getMethod("setState", String.class).invoke(req, AUTH_STATE);
            Object result = service.getClass().getMethod("executeAuth", reqCls).invoke(service, req);
            if (result == null) {
                return null;
            }
            Object code = result.getClass().getMethod("getAuthCode").invoke(result);
            return code instanceof String ? (String) code : null;
        } catch (Throwable t) {
            Log.error(TAG, "fetchAuthCode err: " + t);
            return null;
        }
    }

    // ═══════════════════════════ 请求 ═══════════════════════════

    /**
     * 发一个 alisports 请求。首次鉴权失败时作废 token 重试一次。
     */
    public static Result send(String api, String version, String dataText, boolean needWua, boolean usePost) {
        String token = ensureToken(false);
        Result first = rawCall(api, version, dataText, needWua, usePost, token);
        if (first.ok || !first.isAuthExpired()) {
            return first;
        }
        Log.record("乐游记: 接口返回 " + first.brief() + ", 作废 token 后重试一次");
        invalidate();
        token = ensureToken(true);
        return rawCall(api, version, dataText, needWua, usePost, token);
    }

    private static Result rawCall(String api, String version, String dataText, boolean needWua,
                                  boolean usePost, String token) {
        try {
            ClassLoader loader = ApplicationHook.getClassLoader();
            if (loader == null) {
                return Result.fail(api, "类加载器不可用");
            }
            String raw = MtopCaller.call(loader, api, version, dataText, headersJson(token), "",
                    usePost, needWua, TIMEOUT_MS);
            if (StringUtil.isEmpty(raw)) {
                return Result.fail(api, "无响应");
            }
            return Result.parse(api, raw);
        } catch (Throwable t) {
            Log.error(TAG, "call " + api + " err: " + t);
            return Result.fail(api, String.valueOf(t));
        }
    }

    private static String headersJson(String token) {
        try {
            JSONObject headers = new JSONObject();
            headers.put("alty_ext", "version=2");
            headers.put("Referer", REFERER);
            if (!StringUtil.isEmpty(token)) {
                headers.put("alty_sso_token", token);
            }
            if (!StringUtil.isEmpty(cachedAsac)) {
                headers.put("asac", cachedAsac);
            }
            return headers.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String currentUid() {
        try {
            String uid = UserIdMap.getCurrentUid();
            return StringUtil.isEmpty(uid) ? "default" : uid;
        } catch (Throwable ignore) {
            return "default";
        }
    }

    // ═══════════════════════════ 结果 ═══════════════════════════

    /** 一次 alisports 调用的结果。 */
    public static final class Result {

        public final boolean ok;
        public final String api;
        public final String retCode;
        public final String retMsg;
        public final String retText;
        public final JSONObject data;
        public final String failReason;

        private Result(boolean ok, String api, String retCode, String retMsg, String retText,
                       JSONObject data, String failReason) {
            this.ok = ok;
            this.api = api;
            this.retCode = retCode == null ? "" : retCode;
            this.retMsg = retMsg == null ? "" : retMsg;
            this.retText = retText == null ? "" : retText;
            this.data = data;
            this.failReason = failReason == null ? "" : failReason;
        }

        static Result fail(String api, String reason) {
            return new Result(false, api, "", "", "", null, reason);
        }

        static Result parse(String api, String raw) {
            try {
                JSONObject resp = new JSONObject(raw);
                JSONArray ret = resp.optJSONArray("ret");
                boolean ok = false;
                StringBuilder retText = new StringBuilder();
                if (ret != null) {
                    for (int i = 0; i < ret.length(); i++) {
                        String v = ret.optString(i, "");
                        if (i > 0) {
                            retText.append(", ");
                        }
                        retText.append(v);
                        if (v.toUpperCase(Locale.ROOT).contains("SUCCESS")) {
                            ok = true;
                        }
                    }
                }
                JSONObject data = null;
                Object dataValue = resp.opt("data");
                if (dataValue instanceof JSONObject) {
                    data = (JSONObject) dataValue;
                } else if (dataValue instanceof String) {
                    String text = ((String) dataValue).trim();
                    if (text.startsWith("{")) {
                        try {
                            data = new JSONObject(text);
                        } catch (Throwable ignored) {
                        }
                    } else if (!text.isEmpty()) {
                        data = wrapRawData(text);
                    }
                } else if (dataValue != null && dataValue != JSONObject.NULL) {
                    data = wrapRawData(dataValue);
                }
                String retCode = resp.optString("retCode", resp.optString("code", ""));
                String retMsg = resp.optString("retMsg", resp.optString("msg", ""));
                String text = retText.toString();
                String reason = ok ? "" : (StringUtil.isEmpty(text) ? retCode + " " + retMsg : text);
                return new Result(ok, api, retCode, retMsg, text, data, reason);
            } catch (Throwable t) {
                return fail(api, "响应解析失败: " + t);
            }
        }

        /** 把非对象 data 包装成 {"data": 原值}, 兼容 obtainPlayState 返回裸字符串 "PLAYING"。 */
        private static JSONObject wrapRawData(Object raw) {
            try {
                JSONObject wrapper = new JSONObject();
                wrapper.put("data", raw);
                return wrapper;
            } catch (Throwable ignore) {
                return null;
            }
        }

        /** 业务数据体: 兼容 data 里再套一层 data 的情况。 */
        public JSONObject body() {
            if (data == null) {
                return null;
            }
            Object inner = data.opt("data");
            if (inner instanceof JSONObject) {
                return (JSONObject) inner;
            }
            if (inner instanceof String) {
                String s = ((String) inner).trim();
                if (s.startsWith("{")) {
                    try {
                        return new JSONObject(s);
                    } catch (Throwable ignore) {
                    }
                }
            }
            return data;
        }

        /** 今日前进次数已达上限(该切城市记录的信号)。 */
        public boolean isDailyLimit() {
            String s = (retText + " " + failReason).toUpperCase(Locale.ROOT);
            return s.contains("DAILY_LIMIT");
        }

        /** 体力/积分不足。 */
        public boolean isPointsNotEnough() {
            String s = (retText + " " + failReason).toUpperCase(Locale.ROOT);
            return s.contains("INSUFFICIENT") || s.contains("NOT_ENOUGH") || s.contains("NOTENOUGH")
                    || s.contains("POINTS_LIMIT") || s.contains("BALANCE_LIMIT")
                    || s.contains("积分不足") || s.contains("体力不足") || s.contains("余额不足");
        }

        /** 该城市/记录已走到终点, 服务端拒绝继续前进。 */
        public boolean isNodeFinished() {
            String s = (retText + " " + failReason + " " + retCode).toUpperCase(Locale.ROOT);
            return s.contains("NON_PLAYING_NODE") || s.contains("已达到终点") || s.contains("已到达终点")
                    || s.contains("无需再前进");
        }

        /** 重复点击(幂等错误, 可跳过). */
        public boolean isRepeatClick() {
            String s = (retText + " " + failReason + " " + retCode).toUpperCase(Locale.ROOT);
            return s.contains("REPEAT_CLICK") || s.contains("重复点击");
        }

        /** 鉴权失效(需要刷 token 后重试)。 */
        public boolean isAuthExpired() {
            String s = (retText + " " + retCode + " " + failReason).toUpperCase(Locale.ROOT);
            return s.contains("TOKEN") || s.contains("NOT_LOGIN") || s.contains("SESSION_EXPIRED")
                    || s.contains("AUTH_EXPIRED") || s.contains("INVALID_SESSION");
        }

        public String brief() {
            if (ok) {
                return "OK";
            }
            return StringUtil.isEmpty(failReason) ? "失败" : failReason;
        }
    }
}
