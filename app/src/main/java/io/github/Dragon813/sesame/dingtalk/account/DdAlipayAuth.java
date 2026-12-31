package io.github.Dragon813.sesame.dingtalk.account;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.dingtalk.entry.DdHostEntry;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.dingtalk.task.DdLwpClient;
import io.github.Dragon813.sesame.dingtalk.water.DdWater;

/**
 * 钉钉侧支付宝授权凭证续绑。
 *
 * <p>森林浇水/合种接口返回 {@code AUTH_EXPIRED}、{@code AUTH_CANCEL_ALIPAY}
 * 或「未绑定支付宝」时, 先确认「基础」页已配置钉钉账号与支付宝账号的关联关系,
 * 再复用钉钉自带的授权链路完成续绑:</p>
 *
 * <ol>
 *   <li>{@code /r/Adaptor/AuthCenterI/generateUrl} 取签名授权参数(target_id 即 state);</li>
 *   <li>反射调用 {@code com.alibaba.android.dingtalk.alipay.a#auth(Activity, String, callback)},
 *       由钉钉自己拼 authweb 地址与 payload 并拉起支付宝, 回调里取 auth_code;</li>
 *   <li>把 auth_code 回填 {@code generateUrl} 完成绑定, 随后由调用方重试原请求。</li>
 * </ol>
 *
 * <p>过程写入 runtime 日志, 成功/失败原因写入 water 日志。</p>
 */
public final class DdAlipayAuth {

    private static final String TAG = "授权续绑";

    /** 合种树小程序发起授权参数生成的 RPC */
    private static final String AUTH_PATH = "/r/Adaptor/AuthCenterI/generateUrl";

    private static final String AUTH_APP_ID = "2019100968185615";

    private static final String AUTH_PID = "2088131025224406";

    private static final String AUTH_SCOPE = "antforest_energy";

    private static final String AUTH_REFERER =
            "https://corplant-tree-h5.dingtalk.com/40plan/corplant-tree-h5/index.html";

    /** 合种树小程序 appId(森林相关 LWP 请求统一使用) */
    private static final String RPC_APP_ID = "2019092567798650";

    /** 钉钉自有支付宝实现类与授权结果回调接口(7.6.x R8 混淆名) */
    private static final String PAY_IMPL_CLASS = "com.alibaba.android.dingtalk.alipay.a";

    private static final String CALLBACK_CLASS =
            "com.alibaba.android.dingtalk.alipayinterface.AlipayResultCallBack";

    /** 等待支付宝授权结果的最长时间 */
    private static final long CALLBACK_TIMEOUT_MS = 90000L;

    /** 续绑失败后的冷却时间, 避免每个群都重复拉起授权页 */
    private static final long FAIL_COOLDOWN_MS = 5 * 60 * 1000L;

    private static final String[] EXPIRED_KEYWORDS = {
            "auth_expired", "auth_cancel_alipay", "auth_invalid", "authcode_expired",
            "alipay_not_bind", "not_bind_alipay", "account_not_bind_alipay",
            "authorization_expired", "authorization_expire",
            "授权已过期", "授权过期", "授权失效", "授权已失效",
            "未绑定支付宝", "支付宝未绑定", "支付宝账号未绑定", "未关联支付宝"
    };

    private static volatile boolean renewing;

    private static volatile long lastFailedAt;

    private DdAlipayAuth() {
    }

    /**
     * 判断 LWP 响应是否提示支付宝授权过期/掉绑/未绑定。
     *
     * <p>只检查错误码/错误信息字段, 不扫描消息正文, 避免聊天内容里的“授权过期”误触发。</p>
     */
    public static boolean isAuthExpired(JSONObject response) {
        if (response == null) {
            return false;
        }
        try {
            JSONObject json = DdLwpClient.parseResponseText(response);
            if (json == null) {
                json = response;
            }
            String[] keys = {"errorCode", "error_code", "errCode", "errMsg",
                    "errorMsg", "errorMessage", "resultCode", "resultMsg", "subCode"};
            for (String key : keys) {
                Object value = findValue(json, key);
                if (value != null && !(value instanceof JSONObject) && !(value instanceof JSONArray)
                        && containsExpiredKeyword(String.valueOf(value))) {
                    return true;
                }
            }
        } catch (Throwable t) {
            return false;
        }
        return false;
    }

    /**
     * 授权失效后的续绑入口。
     *
     * @return true 表示续绑成功, 调用方可重试原请求
     */
    public static boolean renew(DdLwpClient lwp, DdConfig config, String trigger) {
        if (lwp == null) {
            return false;
        }
        if (config == null || !config.alipayAuthRebindEnabled) {
            DdRuntime.log(TAG, "「授权凭证过期续绑」未开启, 跳过\n触发: " + trigger);
            return false;
        }
        if (renewing) {
            DdRuntime.log(TAG, "续绑正在进行, 忽略重复触发\n触发: " + trigger);
            return false;
        }
        long now = System.currentTimeMillis();
        if (lastFailedAt > 0L && now - lastFailedAt < FAIL_COOLDOWN_MS) {
            DdRuntime.log(TAG, "上次续绑失败, 冷却中剩余 "
                    + ((FAIL_COOLDOWN_MS - (now - lastFailedAt)) / 1000L) + "s\n触发: " + trigger);
            return false;
        }
        renewing = true;
        try {
            String dingUid = currentDingUid();
            String alipayUid = mappedAlipayUid(dingUid);
            DdRuntime.log(TAG, "开始授权续绑\n触发: " + trigger
                    + "\n钉钉账号: " + accountLabel(dingUid)
                    + "\n关联支付宝: " + (alipayUid.isEmpty() ? "未配置" : alipayUid)
                    + "\n开关: 开启");
            if (dingUid.isEmpty()) {
                fail("未取到当前钉钉账号, 无法确认「基础」关联配置", false);
                return false;
            }
            if (alipayUid.isEmpty()) {
                fail("钉钉账号[" + accountLabel(dingUid)
                        + "]未在「基础」配置钉钉支付宝关联关系", false);
                return false;
            }
            String signed = generateSigned(lwp, "", "生成");
            if (signed.isEmpty()) {
                fail("AuthCenterI/generateUrl 未返回授权参数", true);
                return false;
            }
            DdRuntime.log(TAG, "第1步 授权参数生成成功\nstate=" + paramValue(signed, "target_id")
                    + "\n参数: " + mask(signed));
            AuthResult result = requestAuthCode(signed);
            if (result.authCode.isEmpty()) {
                fail("支付宝未返回 auth_code(" + result.reason + ")", true);
                return false;
            }
            DdRuntime.log(TAG, "第2步 授权回调 auth_code=" + maskSecret(result.authCode)
                    + " code=" + result.code + " msg=" + result.message
                    + (result.bundle.isEmpty() ? "" : "\nbundle=" + result.bundle));
            String confirm = generateSigned(lwp, result.authCode, "回填");
            if (confirm.isEmpty()) {
                fail("回填 authcode 后 AuthCenterI/generateUrl 无响应", true);
                return false;
            }
            if (containsExpiredKeyword(confirm)) {
                fail("回填 authcode 后仍返回授权失效: " + mask(confirm), true);
                return false;
            }
            lastFailedAt = 0L;
            DdRuntime.log(TAG, "第3步 回填 authcode 成功, 绑定已恢复\n响应: " + mask(confirm));
            DdWater.log("授权续绑成功", "钉钉账号[" + accountLabel(dingUid) + "]支付宝["
                            + alipayUid + "]授权已续期",
                    "trigger=" + trigger + " alipayUid=" + alipayUid
                            + " authCode=" + maskSecret(result.authCode));
            return true;
        } catch (Throwable t) {
            DdRuntime.logThrowable(TAG, t);
            fail("续绑异常: " + t, true);
            return false;
        } finally {
            renewing = false;
        }
    }

    /** 调用 AuthCenterI/generateUrl, 返回签名参数串(authcode 为空=取参数, 非空=回填绑定)。 */
    private static String generateSigned(DdLwpClient lwp, String authCode, String stage) {
        String body = "[{\"platform\":\"alipay\",\"appId\":\"" + AUTH_APP_ID
                + "\",\"pid\":\"" + AUTH_PID + "\",\"scope\":\"" + AUTH_SCOPE
                + "\",\"authcode\":\"" + escape(authCode) + "\"}]";
        DdRuntime.log(TAG, "AuthCenterI " + stage + " 请求\n参数: " + body);
        JSONObject response = lwp.request(AUTH_PATH, RPC_APP_ID, body, AUTH_REFERER);
        DdRuntime.log(TAG, "AuthCenterI " + stage + " 响应: "
                + (response == null ? "无响应" : mask(response.toString())));
        return extractSigned(response);
    }

    /** 拉起支付宝授权页并等待回调里的 auth_code。 */
    private static AuthResult requestAuthCode(String signed) {
        AuthResult result = new AuthResult();
        Activity activity = DdAccountSwitchBridge.hostActivity();
        if (activity == null) {
            result.reason = "钉钉进程无可用 Activity";
            return result;
        }
        ClassLoader loader = DdHostEntry.hostClassLoader();
        if (loader == null) {
            result.reason = "宿主 ClassLoader 不可用";
            return result;
        }
        try {
            String authUrl = buildAuthUrl(loader, signed);
            DdRuntime.log(TAG, "拉起支付宝授权\nurl: " + authUrl);
            Class<?> callbackClass = Class.forName(CALLBACK_CLASS, false, loader);
            CountDownLatch latch = new CountDownLatch(1);
            Object callback = Proxy.newProxyInstance(loader, new Class<?>[]{callbackClass},
                    (proxy, method, args) -> {
                        if ("onAuthResult".equals(method.getName())
                                && args != null && args.length >= 3) {
                            result.code = args[0] == null ? "" : String.valueOf(args[0]);
                            result.message = args[1] == null ? "" : String.valueOf(args[1]);
                            if (args[2] instanceof Bundle) {
                                Bundle bundle = (Bundle) args[2];
                                result.authCode = authCodeOf(bundle);
                                result.bundle = bundleText(bundle);
                            }
                            latch.countDown();
                        }
                        return defaultValue(method.getReturnType());
                    });
            Class<?> implClass = Class.forName(PAY_IMPL_CLASS, false, loader);
            java.lang.reflect.Constructor<?> constructor = implClass.getDeclaredConstructor();
            constructor.setAccessible(true);
            Object impl = constructor.newInstance();
            Method auth = implClass.getMethod("auth", Activity.class, String.class, callbackClass);
            auth.setAccessible(true);
            // 拉起支付宝页涉及 Activity 启动, 统一投递到主线程执行, 结果仍由回调 latch 等待
            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    DdRuntime.log(TAG, "反射调用 " + PAY_IMPL_CLASS + "#auth, 等待支付宝回调");
                    auth.invoke(impl, activity, signed, callback);
                } catch (Throwable t) {
                    DdRuntime.logThrowable(TAG, t);
                    result.reason = "拉起授权失败: " + t;
                    latch.countDown();
                }
            });
            DdHostEntry.showToast("钉钉支付宝授权已过期，正在拉起支付宝授权");
            if (!latch.await(CALLBACK_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                result.reason = "等待授权回调超时(" + (CALLBACK_TIMEOUT_MS / 1000L) + "s)";
            } else if (result.authCode.isEmpty()) {
                result.reason = "回调无 auth_code, code=" + result.code
                        + " msg=" + result.message
                        + (result.bundle.isEmpty() ? "" : " bundle=" + result.bundle);
            }
        } catch (Throwable t) {
            DdRuntime.logThrowable(TAG, t);
            result.reason = "拉起授权失败: " + t;
        }
        return result;
    }

    /** 优先复用钉钉的 URL 构造(PayInterfaceImpl#g), 失败时按同样规则本地拼装。 */
    private static String buildAuthUrl(ClassLoader loader, String signed) {
        try {
            Class<?> implClass = Class.forName(PAY_IMPL_CLASS, false, loader);
            java.lang.reflect.Constructor<?> constructor = implClass.getDeclaredConstructor();
            constructor.setAccessible(true);
            Object impl = constructor.newInstance();
            Method g = implClass.getMethod("g", String.class);
            g.setAccessible(true);
            Object value = g.invoke(impl, signed);
            if (value instanceof Map) {
                Object url = ((Map<?, ?>) value).get("url");
                if (url instanceof String && !((String) url).isEmpty()) {
                    return (String) url;
                }
            }
        } catch (Throwable t) {
            DdRuntime.log(TAG, "复用钉钉授权 URL 构造失败, 使用本地规则: " + t);
        }
        StringBuilder sb = new StringBuilder("https://authweb.alipay.com/auth?auth_type=PURE_OAUTH_SDK");
        for (String kv : signed.split("&")) {
            if (kv.startsWith("app_id") || kv.startsWith("scope")
                    || kv.startsWith("state") || kv.startsWith("target_id")) {
                if (kv.startsWith("target_id")) {
                    kv = "state" + kv.substring("target_id".length());
                }
                sb.append('&').append(kv);
            }
        }
        return sb.toString();
    }

    /** 从 LWP 响应里提取 generateUrl 的签名参数串。 */
    private static String extractSigned(JSONObject response) {
        if (response == null) {
            return "";
        }
        String text = response.optString("responseText", "");
        if (text.isEmpty()) {
            text = response.toString();
        }
        String signed = findSigned(text);
        if (!signed.isEmpty()) {
            return signed;
        }
        try {
            Object value = findValue(new JSONObject(text), "result");
            if (value != null) {
                return findSigned(String.valueOf(value));
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String findSigned(String text) {
        if (text == null) {
            return "";
        }
        String value = text.trim();
        int start = value.indexOf("apiname=");
        if (start < 0) {
            start = value.indexOf("app_id=");
        }
        if (start < 0) {
            return "";
        }
        int end = value.indexOf('"', start);
        if (end < 0) {
            end = value.indexOf('}', start);
        }
        if (end < 0) {
            end = value.length();
        }
        return value.substring(start, end)
                .replace("\\u0026", "&")
                .replace("\\/", "/")
                .replace("\\\"", "")
                .replaceAll("\\\\+$", "");
    }

    private static boolean containsExpiredKeyword(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        String haystack = text.toLowerCase(Locale.US);
        for (String keyword : EXPIRED_KEYWORDS) {
            if (haystack.contains(keyword.toLowerCase(Locale.US))) {
                return true;
            }
        }
        return false;
    }

    private static String authCodeOf(Bundle bundle) {
        if (bundle == null) {
            return "";
        }
        String[] keys = {"auth_code", "authCode", "AUTH_CODE", "authcode"};
        for (String key : keys) {
            try {
                String value = bundle.getString(key);
                if (value != null && !value.isEmpty()) {
                    return value;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            String result = bundle.getString("result");
            if (result != null && result.trim().startsWith("{")) {
                return new JSONObject(result).optString("auth_code", "");
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String bundleText(Bundle bundle) {
        if (bundle == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try {
            for (String key : bundle.keySet()) {
                if ("auth_code".equals(key) || "authCode".equals(key) || "AUTH_CODE".equals(key)) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(key).append('=').append(bundle.get(key));
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    private static String currentDingUid() {
        try {
            String uid = DdAccountSwitchBridge.currentUid();
            if (uid != null && !uid.trim().isEmpty()) {
                return uid.trim();
            }
        } catch (Throwable ignored) {
        }
        try {
            String uid = String.valueOf(DdAccount.load().optLong("uid", 0L));
            return "0".equals(uid) ? "" : uid;
        } catch (Throwable t) {
            return "";
        }
    }

    private static String mappedAlipayUid(String dingUid) {
        if (dingUid == null || dingUid.isEmpty()) {
            return "";
        }
        try {
            Map<String, String> mapping = DdAccountSwitchConfig.read().getDingTalkAlipayUidMap();
            String uid = mapping.get(dingUid);
            return uid == null ? "" : uid.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String accountLabel(String dingUid) {
        if (dingUid == null || dingUid.isEmpty()) {
            return "未知";
        }
        try {
            JSONObject account = DdAccount.load();
            if (dingUid.equals(String.valueOf(account.optLong("uid", 0L)))) {
                String nick = account.optString("nick", "");
                if (nick != null && !nick.trim().isEmpty()) {
                    return nick.trim() + "(" + dingUid + ")";
                }
            }
        } catch (Throwable ignored) {
        }
        return dingUid;
    }

    private static void fail(String reason, boolean cooldown) {
        if (cooldown) {
            lastFailedAt = System.currentTimeMillis();
        }
        DdRuntime.log(TAG, "续绑失败: " + reason);
        DdWater.log("授权续绑失败", "钉钉账号[" + accountLabel(currentDingUid())
                + "]授权续绑失败：" + reason, "reason=" + reason);
    }

    private static String paramValue(String signed, String key) {
        if (signed == null) {
            return "";
        }
        for (String kv : signed.split("&")) {
            int index = kv.indexOf('=');
            if (index > 0 && kv.substring(0, index).trim().equals(key)) {
                return kv.substring(index + 1);
            }
        }
        return "";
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

    private static Object defaultValue(Class<?> type) {
        if (type == void.class || type == Void.class) {
            return null;
        }
        if (type == boolean.class) {
            return Boolean.FALSE;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == float.class) {
            return 0f;
        }
        if (type == double.class) {
            return 0d;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == char.class) {
            return (char) 0;
        }
        return null;
    }

    private static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String mask(String text) {
        if (text == null) {
            return "";
        }
        String value = text.replace("\n", " ");
        return value.length() <= 400 ? value : value.substring(0, 400) + "...(共" + value.length() + "字符)";
    }

    private static String maskSecret(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return text.length() <= 8 ? "****" : text.substring(0, 8) + "****";
    }

    private static final class AuthResult {
        String code = "";
        String message = "";
        String authCode = "";
        String bundle = "";
        String reason = "未返回授权结果";
    }
}
