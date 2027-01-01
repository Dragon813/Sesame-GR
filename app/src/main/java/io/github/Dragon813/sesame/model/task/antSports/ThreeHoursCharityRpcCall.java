package io.github.Dragon813.sesame.model.task.antSports;

import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import io.github.Dragon813.sesame.hook.AlipayMiniMarkHelper;
import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.StringUtil;
import io.github.Dragon813.sesame.util.TimeUtil;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 3小时公益-健康能量捐赠 Web 接口封装。
 *
 * <p>接口链路为独立 HTTPS(3hours.taobao.com 体系), 不使用支付宝 ApplicationHook RPC,
 * 与体育乐游记类似, 因此单独成类, 不并入 {@link AntSportsRpcCall}。
 * 请求头、Cookie、CSRF 与各接口参数均按已验证可用的抓包实现整理。
 */
public final class ThreeHoursCharityRpcCall {

    private static final String TAG = "ThreeHoursCharityRpcCall";
    private static final String PREFIX = "能量公益🕒";

    public static final String APP_ID = "2019052265312523";
    private static final String MINI_MARK_VERSION = "0.2.2606251504.37";

    private static final String BASE_M = "https://m.3hours.taobao.com";
    private static final String BASE_WEB = "https://3hours.taobao.com";
    private static final String BASE_EF = "https://ef.3hours.taobao.com";
    private static final String CHANNEL_KEY = "threehours-from-channel";

    private static final long REQUEST_INTERVAL_MS = 800L;
    private static final Pattern COOKIE_EXPIRE_PATTERN =
            Pattern.compile(";\\s*max-age\\s*=\\s*0(?:;|$)", Pattern.CASE_INSENSITIVE);

    private final OkHttpClient client;
    private final Map<String, String> cookies = new LinkedHashMap<>();
    private String sid = "";
    private String csrf = "";
    private final String userAgent;

    public ThreeHoursCharityRpcCall() {
        client = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build();
        userAgent = buildUserAgent();
    }

    public static boolean isOk(JSONObject resp) {
        return resp != null && Boolean.TRUE.equals(resp.opt("success"));
    }

    /**
     * 用小程序授权码换取会话。
     *
     * @param authCode 小程序授权码
     * @return 登录并拉取用户首页成功时返回 true
     */
    public boolean login(String authCode) {
        try {
            JSONObject body = new JSONObject();
            body.put("authCode", authCode);
            body.put("namespace", 50);
            JSONObject resp = request("POST", BASE_WEB, "/user/v2/login", body, null, true);
            if (!isOk(resp)) {
                return false;
            }
            JSONObject data = resp.optJSONObject("data");
            if (data == null) {
                data = new JSONObject();
            }
            Object sidObj = data.opt("sid");
            sid = sidObj instanceof String ? (String) sidObj : "";
            Object tokenObj = data.opt("token");
            csrf = tokenObj instanceof String ? (String) tokenObj : "";
            if (StringUtil.isEmpty(sid)) {
                Log.error(PREFIX + "登录未返回 SID");
                return false;
            }
            if (StringUtil.isEmpty(csrf)) {
                JSONObject refresh = request("GET", BASE_M, "/user/v2/refreshCsrf", null,
                        new LinkedHashMap<>(), true);
                JSONObject rd = refresh == null ? null : refresh.optJSONObject("data");
                Object csrfObj = rd == null ? null : rd.opt("csrfToken");
                String token = csrfObj instanceof String ? (String) csrfObj : "";
                if (!StringUtil.isEmpty(token)) {
                    csrf = token;
                }
            }
            if (StringUtil.isEmpty(csrf)) {
                Log.error(PREFIX + "未获取到 CSRF");
                return false;
            }
            JSONObject userIndex = request("GET", BASE_M, "/user/userIndex", null,
                    new LinkedHashMap<>(), true);
            return isOk(userIndex);
        } catch (Throwable t) {
            Log.error(PREFIX + "login err: " + t);
            return false;
        }
    }

    /** 健康能量捐赠标签/项目列表。 */
    public JSONObject donateLabelList() {
        try {
            Map<String, Object> query = new LinkedHashMap<>();
            query.put("openBizCode", "alipay_health_donate");
            return request("GET", BASE_WEB, "/udc/donate/labelList", null, query, true);
        } catch (Throwable t) {
            Log.error(PREFIX + "donateLabelList err: " + t);
            return null;
        }
    }

    /** 健康能量捐赠: 每次固定 50 能量。 */
    public JSONObject donateProject(Object projectId) {
        try {
            JSONObject body = new JSONObject();
            body.put("openBizCode", "alipay_health_donate");
            put(body, "projectId", projectId);
            body.put("resourceCopies", 50);
            body.put("features", "{\"sourceSceneCode\":\"zfb_energy_donation\"}");
            return request("POST", BASE_EF, "/donate/project/donate", body, null, true);
        } catch (Throwable t) {
            Log.error(PREFIX + "donateProject err: " + t);
            return null;
        }
    }

    private JSONObject request(String method, String baseUrl, String path, JSONObject body,
                               Map<String, Object> query, boolean appendRenwu) {
        try {
            Map<String, Object> params = new LinkedHashMap<>();
            if (query != null) {
                params.putAll(query);
            }
            if (!StringUtil.isEmpty(csrf)) {
                params.put("p_csrf", csrf);
            }
            if (appendRenwu && !params.containsKey(CHANNEL_KEY)) {
                params.put(CHANNEL_KEY, "renwu");
            }
            HttpUrl parsed = HttpUrl.parse(baseUrl + path);
            if (parsed == null) {
                return null;
            }
            HttpUrl.Builder urlBuilder = parsed.newBuilder();
            for (Map.Entry<String, Object> entry : params.entrySet()) {
                urlBuilder.addQueryParameter(entry.getKey(), jsStr(entry.getValue()));
            }
            Request.Builder builder = new Request.Builder().url(urlBuilder.build());
            applyHeaders(builder);
            if ("GET".equals(method)) {
                builder.get();
            } else {
                RequestBody requestBody = RequestBody.create(
                        body == null ? "{}" : body.toString(), MediaType.parse("application/json"));
                builder.post(requestBody);
            }
            try (Response response = client.newCall(builder.build()).execute()) {
                updateCookies(response.headers("Set-Cookie"));
                for (String csrfValue : response.headers("c_csrf")) {
                    if (csrfValue != null && !csrfValue.isEmpty()) {
                        csrf = csrfValue;
                    }
                }
                int status = response.code();
                if (status < 200 || status >= 300) {
                    Log.error(PREFIX + "请求失败: " + path + " (" + status + ")");
                    return null;
                }
                ResponseBody responseBody = response.body();
                String raw = responseBody == null ? "" : responseBody.string();
                if (StringUtil.isEmpty(raw)) {
                    return null;
                }
                JSONObject json;
                try {
                    json = new JSONObject(raw);
                } catch (Throwable t) {
                    String snippet = raw.length() > 300 ? raw.substring(0, 300) : raw;
                    Log.error(PREFIX + "响应解析失败[" + path + "]" + snippet);
                    return null;
                }
                TimeUtil.sleep(REQUEST_INTERVAL_MS);
                return json;
            }
        } catch (Throwable t) {
            Log.error(PREFIX + "request err " + method + " " + path + ": " + t);
            return null;
        }
    }

    private void applyHeaders(Request.Builder builder) {
        builder.header("Accept-Charset", "UTF-8");
        builder.header("Content-Type", "application/json");
        builder.header("x-release-type", "ONLINE");
        builder.header("accept", "application/json, text/plain, */*");
        builder.header("csr-account-v2", "true");
        builder.header("csr-front-v", "1.4.7");
        builder.header("csr-token", sid);
        builder.header("csr-csrf", csrf);
        String miniMark = AlipayMiniMarkHelper.getAlipayMiniMark(APP_ID, MINI_MARK_VERSION);
        builder.header("alipayMiniMark", miniMark == null ? "" : miniMark);
        builder.header("User-Agent", userAgent);
        String cookie = cookieHeader();
        if (!cookie.isEmpty()) {
            builder.header("Cookie", cookie);
        }
    }

    private String cookieHeader() {
        if (cookies.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : cookies.entrySet()) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(entry.getKey()).append("=").append(entry.getValue());
        }
        return sb.toString();
    }

    private void updateCookies(List<String> setCookies) {
        if (setCookies == null) {
            return;
        }
        for (String cookie : setCookies) {
            if (cookie == null) {
                continue;
            }
            String first = cookie.split(";")[0];
            int idx = first.indexOf('=');
            if (idx <= 0) {
                continue;
            }
            String name = first.substring(0, idx).trim();
            String value = first.substring(idx + 1);
            if (COOKIE_EXPIRE_PATTERN.matcher(cookie).find()) {
                cookies.remove(name);
            } else {
                cookies.put(name, value);
            }
        }
    }

    private static void put(JSONObject object, String key, Object value) throws Exception {
        object.put(key, value == null ? JSONObject.NULL : value);
    }

    private static String jsStr(Object value) {
        if (value == null || value == JSONObject.NULL) {
            return "null";
        }
        return String.valueOf(value);
    }

    private static String buildUserAgent() {
        String ua = "Mozilla/5.0 (Linux; U; Android 15; zh-CN; PLR110 Build/AP3A.240905.015) AppleWebKit/537.36"
                + " (KHTML, like Gecko) Version/4.0 Chrome/114.0.5735.196 UCBrowser/14.9.0.1 Mobile Safari/537.36";
        String version = "12.12.1.8000";
        try {
            String hookVersion = ApplicationHook.getAlipayVersion().getVersionString();
            if (hookVersion != null && !hookVersion.isEmpty()) {
                version = hookVersion;
            }
        } catch (Throwable ignored) {
        }
        return ua + " NebulaSDK/1.8.100112 Nebula AliApp(AP/" + version + ") AlipayClient/" + version;
    }
}
