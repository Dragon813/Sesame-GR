package io.github.Dragon813.sesame.hook;

import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.util.Log;
import java.util.HashMap;
import java.util.Collections;

/**
 * OAuth2 授权码服务助手类
 * 用于调用目标应用的 OpenAuthExtension.getAuthCode 方法
 */
public class AuthCodeHelper {
    private static final String TAG = "Oauth2AuthCodeHelper";
    private static ClassLoader classLoader;
    
    /**
     * 初始化 Oauth2AuthCodeHelper
     * @param loader 应用类加载器
     */
    public static void init(ClassLoader loader) {
        classLoader = loader;
        // 注意: 此处不能用Log.record, attach阶段BaseModel可能未加载会NPE
        Log.i("Oauth2AuthCodeHelper 初始化完成");
    }
    
    /**
     * 主动调用获取授权码
     * 通过反射调用 Oauth2AuthCodeService.getAuthSkipResult 方法获取授权码
     *
     * @param appId 应用ID
     * @return code，失败返回null
     */
    public static String getAuthCode(String appId) {
        return getAuthCode(appId, "auth_base");
    }

    public static String getAuthCode(String appId, String scope) {
        return getAuthCode(appId, scope, false);
    }

    /**
     * 带显式 scopeNicks 的授权码获取。
     * 默认 getAuthCode 不传 scopeNicks（走宿主默认 scope），需要静默授权 auth_base 的场景用这个。
     */
    public static String getAuthCodeWithScope(String appId, String scope) {
        return getAuthCode(appId, scope, true);
    }

    private static String getAuthCode(String appId, String scope, boolean explicitScope) {
        try {
            if (classLoader == null) {
                Log.error("Oauth2AuthCodeHelper 未初始化，请先调用 init 方法");
                return null;
            }
            // 1. 获取并实例化 Oauth2AuthCodeServiceImpl 类
            Class<?> oauth2AuthCodeServiceImplClass = XposedHelpers.findClass(
                    "com.alibaba.ariver.rpc.biz.proxy.Oauth2AuthCodeServiceImpl",
                    classLoader
            );
            Object oauth2AuthCodeServiceImpl = XposedHelpers.newInstance(oauth2AuthCodeServiceImplClass);
            
            // 2. 获取并实例化 AuthSkipRequestModel 类
            Class<?> authSkipRequestModelClass = XposedHelpers.findClass(
                    "com.alibaba.ariver.permission.openauth.model.request.AuthSkipRequestModel",
                    classLoader
            );
            Object authSkipRequestModel = XposedHelpers.newInstance(authSkipRequestModelClass);
            
            // 3. 设置 AuthSkipRequestModel 的参数
            XposedHelpers.callMethod(authSkipRequestModel, "setAppId", appId);
            XposedHelpers.callMethod(
                    authSkipRequestModel,
                    "setCurrentPageUrl",
                    "https://" + appId + ".hybrid.alipay-eco.com/index.html"
            );
            XposedHelpers.callMethod(authSkipRequestModel, "setFromSystem", "mobilegw_android");
            // Java 中 List.of 是不可变列表，对应 Kotlin 的 listOf
            XposedHelpers.callMethod(authSkipRequestModel, "setScopeNicks", Collections.singletonList(scope));
            XposedHelpers.callMethod(
                    authSkipRequestModel,
                    "setState",
                    "QnJpbmcgc21hbGwgYW5kIGJlYXV0aWZ1bCBjaGFuZ2VzIHRvIHRoZSB3b3JsZA=="
            );
            XposedHelpers.callMethod(authSkipRequestModel, "setIsvAppId", "");
            if (explicitScope) {
                String s = (scope == null || scope.isEmpty()) ? "auth_base" : scope;
                XposedHelpers.callMethod(authSkipRequestModel, "setScopeNicks",
                        Collections.singletonList(s));
            }
            XposedHelpers.callMethod(authSkipRequestModel, "setExtInfo", new HashMap<String, String>());
            
            // 构建并设置 appExtInfo 参数
            HashMap<String, String> appExtInfo = new HashMap<>();
            appExtInfo.put("channel", "tinyapp");
            appExtInfo.put("clientAppId", appId);
            XposedHelpers.callMethod(authSkipRequestModel, "setAppExtInfo", appExtInfo);

            // 4. 调用 getAuthSkipResult 方法获取授权结果
            Object authSkipResult = XposedHelpers.callMethod(
                    oauth2AuthCodeServiceImpl,
                    "getAuthSkipResult",
                    "AP",
                    null,
                    authSkipRequestModel
            );
            
            // 5. 解析返回结果中的授权码（各出口均打日志，便于定位 auth_user 为何拿不到）
            if (authSkipResult == null) {
                Log.i(TAG + " getAuthCode 返回空 scope=" + scope + " appId=" + appId + " (getAuthSkipResult=null)");
                return null;
            }
            Object authExecuteResult = XposedHelpers.callMethod(authSkipResult, "getAuthExecuteResult");
            if (authExecuteResult == null) {
                Log.i(TAG + " getAuthCode 返回空 scope=" + scope + " (getAuthExecuteResult=null) authSkipResult=" + authSkipResult);
                return null;
            }
            Object authCodeObj = XposedHelpers.callMethod(authExecuteResult, "getAuthCode");
            if (!(authCodeObj instanceof String) || ((String) authCodeObj).isEmpty()) {
                Log.i(TAG + " getAuthCode 返回空 scope=" + scope + " (authCode=" + authCodeObj + ") authExecuteResult=" + authExecuteResult);
                return null;
            }
            return (String) authCodeObj;
        } catch (Throwable e) {
            Log.i(TAG + " getAuthCode 异常 scope=" + scope + " appId=" + appId + ": " + e);
            return null;
        }
    }
    
    /**
     * 私有化构造方法，避免类被实例化（对应 Kotlin 的 object 单例）
     */
    private AuthCodeHelper() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }
}