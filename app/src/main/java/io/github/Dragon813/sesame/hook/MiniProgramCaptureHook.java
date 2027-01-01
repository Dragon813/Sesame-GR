package io.github.Dragon813.sesame.hook;

import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONArray;
import org.json.JSONObject;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.model.task.antGame.MiniGameVendorReporter;
import io.github.Dragon813.sesame.model.task.antMember.JingTanBlessingRpcCall;
import io.github.Dragon813.sesame.model.task.wanzhuan.WanzhuanTokenStore;
import io.github.Dragon813.sesame.util.ClassUtil;
import io.github.Dragon813.sesame.util.Log;

/**
 * 增强版小程序/小游戏全通道抓包 Hook（仅在 debugMode 开启时安装，只读记录，不修改业务链路）。
 *
 * 覆盖通道：
 * 1. OkHttp3/4 HTTP（修复 url() HttpUrl 强转与 ResponseBody 重建问题，改用无损 peekBody）
 * 2. OkHttp3/4 WebSocket（拦截 newWebSocket / send / onMessage，兼容文本与二进制帧）
 * 3. Ariver WebSocket JSAPI（WebSocketBridgeExtension / WebSocketBridgeCallback）
 * 4. Ariver / XRiver / Nebula JSAPI 网络与子进程 RPC 桥接（NetworkBridgeExtension / CRVNetworkProxy / H5HttpPlugin / TinyRpcBridgeExtension）
 * 5. 支付宝原生 H5 传输层（H5NetworkManager / H5HttpUrlResponse / H5NetworkSupervisor）
 * 6. 标准 Java HttpURLConnection（无损 Tee 流包装，覆盖 Unity/Cocos 原生 SDK）
 * 7. Android WebView & UC WebView：自动开启 chrome://inspect 调试 + 注入 JS fetch/XHR/WebSocket 监听
 */
public final class MiniProgramCaptureHook {

    public interface DebugSwitch {
        boolean isEnabled();
    }

    private static final int MAX_LOG_LEN = 200000;
    private static final int MAX_BODY_CAPTURE = 65536;
    private static final int MAX_PENDING_PER_URL = 8;

    private static volatile ClassLoader hostClassLoader;
    private static volatile String hostProcessName = "";
    private static volatile DebugSwitch debugSwitch;
    private static volatile boolean installed = false;

    /** 防重入标记：避免反射/日志触发递归 hook */
    private static final ThreadLocal<Boolean> IN_HOOK = new ThreadLocal<>();

    /** 鲸探 antfans 请求调用栈诊断限频：每进程最多打印 N 次，定位 jsonUa/sign 生成器 */
    private static final int ANTFANS_STACK_DUMP_MAX = 6;
    private static final AtomicInteger antfansStackDumps = new AtomicInteger(0);

    /** 已 hook 去重表 */
    private static final Set<String> hookedKeys = Collections.synchronizedSet(new HashSet<String>());

    /** 待配对请求队列（按精确 URL） */
    private static final Map<String, Deque<String[]>> pendingRequests = new ConcurrentHashMap<>();

    /** WebSocket 对象 / Listener -> URL 映射（弱引用防内存泄漏） */
    private static final Map<Object, String> wsUrlMap =
            Collections.synchronizedMap(new WeakHashMap<Object, String>());

    /** Ariver socketId -> URL 映射 */
    private static final Map<String, String> ariverSocketUrlMap = new ConcurrentHashMap<>();

    /** Ariver BridgeCallback -> [time, methodLine, params]（弱引用防泄漏） */
    private static final Map<Object, String[]> bridgeCallbackMap =
            Collections.synchronizedMap(new WeakHashMap<Object, String[]>());

    /** HttpURLConnection -> 请求体缓存（弱引用防泄漏） */
    private static final Map<Object, String> hucReqBodyMap =
            Collections.synchronizedMap(new WeakHashMap<Object, String>());
    private static final Map<Object, Boolean> hucOutWrapped =
            Collections.synchronizedMap(new WeakHashMap<Object, Boolean>());
    private static final Map<Object, Boolean> hucInWrapped =
            Collections.synchronizedMap(new WeakHashMap<Object, Boolean>());

    /** 字段反射缓存 */
    private static final Map<Class<?>, List<Field>> fieldCache = new ConcurrentHashMap<>();

    // 目标类名常量
    private static final String CLS_OKHTTP3_CALL = "okhttp3.RealCall";
    private static final String CLS_OKHTTP4_CALL = "okhttp3.internal.connection.RealCall";
    private static final String CLS_OKHTTP_CLIENT = "okhttp3.OkHttpClient";

    private static final String CLS_ARIVER_WS_EXT = "com.alibaba.ariver.commonability.network.websocket.WebSocketBridgeExtension";
    private static final String CLS_ARIVER_WS_CB = "com.alibaba.ariver.commonability.network.websocket.WebSocketBridgeCallback";

    private static final String CLS_ARIVER_NET_EXT_1 = "com.alibaba.ariver.commonability.network.jsapi.NetworkBridgeExtension";
    private static final String CLS_ARIVER_NET_EXT_2 = "com.alibaba.ariver.jsapi.network.NetworkBridgeExtension";
    private static final String CLS_ARIVER_RPC_EXT = "com.alibaba.ariver.commonability.network.rpc.RpcBridgeExtension";
    private static final String CLS_ARIVER_TINY_RPC_EXT = "com.alibaba.ariver.commonability.network.rpc.TinyRpcBridgeExtension";
    private static final String CLS_ARIVER_TINY_APPX_RPC_EXT = "com.alibaba.ariver.commonability.network.rpc.TinyAppxRpcBridgeExtension";
    private static final String CLS_ARIVER_DEFAULT_CB = "com.alibaba.ariver.engine.common.bridge.internal.DefaultBridgeCallback";

    private static final String CLS_XRIVER_NET_PROXY = "com.alibaba.xriver.android.proxy.CRVNetworkProxy";
    private static final String CLS_XRIVER_REQ_PROXY = "com.alibaba.xriver.android.proxy.CRVRequestProxy";
    private static final String CLS_H5_HTTP_PLUGIN = "com.alipay.mobile.nebulacore.plugin.H5HttpPlugin";

    private static final String CLS_H5_NET_MANAGER = "com.alipay.mobile.common.transport.h5.H5NetworkManager";
    private static final String CLS_H5_HTTP_RESPONSE = "com.alipay.mobile.common.transport.h5.H5HttpUrlResponse";
    private static final String CLS_H5_NET_SUPERVISOR = "com.alipay.mobile.nebula.networksupervisor.H5NetworkSupervisor";
    private static final String CLS_HTTP_MANAGER = "com.alipay.mobile.common.transport.http.HttpManager";
    private static final String CLS_HTTP_URL_REQUEST = "com.alipay.mobile.common.transport.http.HttpUrlRequest";
    private static final String CLS_HTTP_WORKER = "com.alipay.mobile.common.transport.http.HttpWorker";
    private static final String CLS_RV_HTTP_REQUEST_BUILDER = "com.alibaba.ariver.kernel.common.network.http.RVHttpRequest$Builder";
    private static final String CLS_RV_HTTP_REQUEST = "com.alibaba.ariver.kernel.common.network.http.RVHttpRequest";
    private static final String CLS_BRIDGE_DISPATCHER = "com.alibaba.ariver.engine.common.bridge.dispatch.BridgeDispatcher";
    private static final String CLS_NATIVE_CALL_CTX = "com.alibaba.ariver.engine.api.bridge.model.NativeCallContext";
    private static final String CLS_NATIVE_CALL_CTX_BUILDER = "com.alibaba.ariver.engine.api.bridge.model.NativeCallContext$Builder";
    private static final String CLS_ALIPAY_NETWORK = "com.alipay.mobile.nebulax.engine.api.network.AlipayNetwork";
    private static final String CLS_ALIPAY_REQUEST = "com.alipay.mobile.nebulax.engine.api.network.AlipayRequest";

    private static final String CLS_ANDROID_HUC_IMPL = "com.android.okhttp.internal.huc.HttpURLConnectionImpl";
    private static final String CLS_ANDROID_WEBVIEW = "android.webkit.WebView";
    private static final String CLS_UC_WEBVIEW = "com.uc.webview.export.WebView";
    private static final String CLS_MY_WEBVIEW = "com.alipay.mywebview.sdk.WebView";

    private static final Set<String> TARGET_CLASSES = new HashSet<>(Arrays.asList(
            CLS_OKHTTP3_CALL,
            CLS_OKHTTP4_CALL,
            CLS_OKHTTP_CLIENT,
            CLS_ARIVER_WS_EXT,
            CLS_ARIVER_WS_CB,
            CLS_ARIVER_NET_EXT_1,
            CLS_ARIVER_NET_EXT_2,
            CLS_ARIVER_RPC_EXT,
            CLS_ARIVER_TINY_RPC_EXT,
            CLS_ARIVER_TINY_APPX_RPC_EXT,
            CLS_ARIVER_DEFAULT_CB,
            CLS_XRIVER_NET_PROXY,
            CLS_XRIVER_REQ_PROXY,
            CLS_H5_HTTP_PLUGIN,
            CLS_H5_NET_MANAGER,
            CLS_H5_HTTP_RESPONSE,
            CLS_H5_NET_SUPERVISOR,
            CLS_HTTP_MANAGER,
            CLS_HTTP_URL_REQUEST,
            CLS_HTTP_WORKER,
            CLS_RV_HTTP_REQUEST_BUILDER,
            CLS_RV_HTTP_REQUEST,
            CLS_BRIDGE_DISPATCHER,
            CLS_NATIVE_CALL_CTX,
            CLS_NATIVE_CALL_CTX_BUILDER,
            CLS_ALIPAY_NETWORK,
            CLS_ALIPAY_REQUEST,
            CLS_ANDROID_HUC_IMPL,
            CLS_ANDROID_WEBVIEW,
            CLS_UC_WEBVIEW,
            CLS_MY_WEBVIEW
    ));

    private static final String[] HOST_BLACKLIST = {
            "hybrid.alipay-eco.com", "xxl-log", "mmstat", "amdc.", "arms",
            "alicdn.com", "tbcdn.cn", "alipayobjects.com", "gtimg.cn",
            "mdap.", "loggw", "mgs-gw", "alog.", "umeng.com", "amap.com"
    };

    /** 业务域名白名单：命中即跳过黑名单/静态后缀过滤（鲸探接口路径 /mgw.htm 会被 STATIC_SUFFIX 的 .htm 误杀） */
    private static final String[] HOST_WHITELIST = {
            "antfans.com"
    };

    private static final String[] STATIC_SUFFIX = {
            ".js", ".css", ".png", ".jpg", ".jpeg", ".gif", ".webp", ".ico",
            ".svg", ".woff", ".woff2", ".ttf", ".html", ".htm", ".mp4", ".mp3",
            ".wasm", ".ogg", ".wav", ".aac", ".m4a", ".atlas", ".skel", ".fnt",
            ".ktx", ".pvr", ".unityweb"
    };

    /** 注入到 WebView 页面的轻量抓包脚本（只读，不修改任何请求或响应） */
    private static final String JS_NET_HOOK =
            "(function(){try{" +
            "if(window.__sesameNetHooked)return;window.__sesameNetHooked=true;" +
            "var SKIP_H=['alipayobjects.com','alicdn.com','tbcdn.cn','mmstat','amdc.','arms','xxl-log','gtimg.cn'];" +
            "var SKIP_E=['.js','.css','.png','.jpg','.jpeg','.gif','.webp','.ico','.svg','.woff','.woff2','.ttf','.mp4','.mp3','.wasm','.ogg','.wav','.atlas','.skel','.fnt','.ktx','.pvr'];" +
            "function ok(u){if(!u)return false;var l=String(u).toLowerCase();" +
            "if(!(l.indexOf('http://')===0||l.indexOf('https://')===0||l.indexOf('ws://')===0||l.indexOf('wss://')===0))return false;" +
            "for(var i=0;i<SKIP_H.length;i++){if(l.indexOf(SKIP_H[i])>=0)return false;}" +
            "var p=l.split('?')[0];for(var j=0;j<SKIP_E.length;j++){if(p.slice(-SKIP_E[j].length)===SKIP_E[j])return false;}return true;}" +
            "function cut(s){if(s==null)return '';if(typeof s!=='string'){try{s=JSON.stringify(s);}catch(e){s=String(s);}}return s.length>8000?s.slice(0,8000)+'...(cut)':s;}" +
            "function emit(t,m,u,req,res){try{if(!ok(u))return;console.debug('__SESAME_NET__'+JSON.stringify({t:t,m:m,u:String(u),q:cut(req),r:cut(res)}));}catch(e){}}" +
            "if(window.fetch){var _f=window.fetch;window.fetch=function(input,init){" +
            "var u=typeof input==='string'?input:(input&&input.url)||'';" +
            "var m=(init&&init.method)||(input&&input.method)||'GET';" +
            "var b=(init&&init.body)||'';var p=_f.apply(this,arguments);" +
            "if(ok(u)){p.then(function(resp){try{resp.clone().text().then(function(txt){emit('JS_FETCH',m,u,b,txt);}).catch(function(){});}catch(e){}}).catch(function(){});}" +
            "return p;};}" +
            "if(window.XMLHttpRequest){var _o=XMLHttpRequest.prototype.open,_s=XMLHttpRequest.prototype.send;" +
            "XMLHttpRequest.prototype.open=function(m,u){this.__sm_m=m;this.__sm_u=u;return _o.apply(this,arguments);};" +
            "XMLHttpRequest.prototype.send=function(b){var x=this,u=x.__sm_u,m=x.__sm_m||'GET';" +
            "if(ok(u)){x.addEventListener('load',function(){try{var rt=(!x.responseType||x.responseType==='text')?x.responseText:(x.responseType==='json'?x.response:'['+x.responseType+']');emit('JS_XHR',m,u,b,rt);}catch(e){}});}" +
            "return _s.apply(this,arguments);};}" +
            "if(window.WebSocket){var _WS=window.WebSocket;window.WebSocket=function(u,pr){" +
            "var ws=pr!==undefined?new _WS(u,pr):new _WS(u);" +
            "if(ok(u)){emit('JS_WS_OPEN','WS',u,'','');var _sd=ws.send;ws.send=function(d){try{emit('JS_WS_SEND','WS',u,(typeof d==='string')?d:'[binary len='+(d&&d.byteLength||0)+']','');}catch(e){}return _sd.apply(this,arguments);};" +
            "ws.addEventListener('message',function(ev){try{var d=ev.data;emit('JS_WS_RECV','WS',u,'',(typeof d==='string')?d:'[binary len='+(d&&d.byteLength||0)+']');}catch(e){}});}" +
            "return ws;};window.WebSocket.prototype=_WS.prototype;window.WebSocket.CONNECTING=_WS.CONNECTING;window.WebSocket.OPEN=_WS.OPEN;window.WebSocket.CLOSING=_WS.CLOSING;window.WebSocket.CLOSED=_WS.CLOSED;}" +
            "}catch(e){}})();";

    private MiniProgramCaptureHook() {
    }

    public static void install(ClassLoader classLoader, String processName, DebugSwitch switcher) {
        hostClassLoader = classLoader;
        hostProcessName = processName == null ? "" : processName;
        debugSwitch = switcher;
        if (installed) {
            return;
        }
        installed = true;

        // 1. 立即尝试 hook 已加载的类
        for (String clsName : TARGET_CLASSES) {
            tryFindAndHook(clsName, classLoader);
        }
    }

    /** 由 ApplicationHook.installDeferredNetworkHook 的 loadClass 监听回调 */
    public static void onClassLoaded(Class<?> clazz) {
        if (!installed || clazz == null) {
            return;
        }
        String name = clazz.getName();
        if (!TARGET_CLASSES.contains(name)) {
            return;
        }
        hookTargetClass(clazz);
    }

    private static boolean isDebugOn() {
        DebugSwitch s = debugSwitch;
        if (s == null) {
            return false;
        }
        try {
            return s.isEnabled();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isMainProcess() {
        return ClassUtil.PACKAGE_NAME.equals(hostProcessName);
    }

    private static void tryFindAndHook(String className, ClassLoader cl) {
        try {
            Class<?> clazz;
            if (className.startsWith("android.") || className.startsWith("com.android.")) {
                clazz = Class.forName(className, false, cl != null ? cl : ClassLoader.getSystemClassLoader());
            } else {
                clazz = Class.forName(className, false, cl);
            }
            hookTargetClass(clazz);
        } catch (Throwable ignored) {
            // 类尚未加载，等待 loadClass 回调动态挂载
        }
    }

    private static void hookTargetClass(Class<?> clazz) {
        String name = clazz.getName();
        if (!hookedKeys.add("CLS:" + name)) {
            return;
        }
        try {
            if (CLS_OKHTTP3_CALL.equals(name) || CLS_OKHTTP4_CALL.equals(name)) {
                hookOkHttpCall(clazz, name);
            } else if (CLS_OKHTTP_CLIENT.equals(name)) {
                hookOkHttpWebSocket(clazz);
            } else if (CLS_ARIVER_WS_EXT.equals(name)) {
                hookAriverWebSocketExt(clazz);
            } else if (CLS_ARIVER_WS_CB.equals(name)) {
                hookAriverWebSocketCallback(clazz);
            } else if (CLS_XRIVER_REQ_PROXY.equals(name)) {
                hookCrvRequestProxy(clazz);
            } else if (CLS_ARIVER_NET_EXT_1.equals(name) || CLS_ARIVER_NET_EXT_2.equals(name)
                    || CLS_XRIVER_NET_PROXY.equals(name)
                    || CLS_H5_HTTP_PLUGIN.equals(name)) {
                hookAriverNetworkBridge(clazz, name);
            } else if (CLS_ARIVER_RPC_EXT.equals(name)
                    || CLS_ARIVER_TINY_RPC_EXT.equals(name)
                    || CLS_ARIVER_TINY_APPX_RPC_EXT.equals(name)) {
                // 主进程已单独 hook RpcBridgeExtension.rpc，避免重复记录
                if (!isMainProcess() || !CLS_ARIVER_RPC_EXT.equals(name)) {
                    hookAriverRpcBridge(clazz, name);
                }
            } else if (CLS_ARIVER_DEFAULT_CB.equals(name)) {
                hookDefaultBridgeCallback(clazz);
            } else if (CLS_H5_NET_MANAGER.equals(name)) {
                hookH5NetworkManager(clazz);
            } else if (CLS_H5_HTTP_RESPONSE.equals(name)) {
                hookH5HttpUrlResponse(clazz);
            } else if (CLS_H5_NET_SUPERVISOR.equals(name)) {
                hookH5NetworkSupervisor(clazz);
            } else if (CLS_HTTP_MANAGER.equals(name)) {
                hookHttpManager(clazz);
            } else if (CLS_HTTP_URL_REQUEST.equals(name)) {
                hookHttpUrlRequest(clazz);
            } else if (CLS_HTTP_WORKER.equals(name)) {
                hookHttpWorker(clazz);
            } else if (CLS_RV_HTTP_REQUEST_BUILDER.equals(name)) {
                hookRvHttpRequestBuilder(clazz);
            } else if (CLS_RV_HTTP_REQUEST.equals(name)) {
                hookRvHttpRequest(clazz);
            } else if (CLS_BRIDGE_DISPATCHER.equals(name)) {
                hookBridgeDispatcher(clazz);
            } else if (CLS_NATIVE_CALL_CTX.equals(name)) {
                hookNativeCallContext(clazz);
            } else if (CLS_NATIVE_CALL_CTX_BUILDER.equals(name)) {
                hookNativeCallContextBuilder(clazz);
            } else if (CLS_ALIPAY_NETWORK.equals(name)) {
                hookAlipayNetwork(clazz);
            } else if (CLS_ALIPAY_REQUEST.equals(name)) {
                hookAlipayRequest(clazz);
            } else if (CLS_ANDROID_HUC_IMPL.equals(name)) {
                hookHttpUrlConnectionImpl(clazz);
            } else if (CLS_ANDROID_WEBVIEW.equals(name) || CLS_UC_WEBVIEW.equals(name)) {
                hookWebViewClass(clazz, name);
            } else if (CLS_MY_WEBVIEW.equals(name)) {
                hookMyWebViewTracking(clazz, name);
            }
        } catch (Throwable t) {
            hookedKeys.remove("CLS:" + name);
            if (isDebugOn()) {
                Log.debug("增强抓包hook安装失败[" + name + "]: " + t.getMessage());
                Log.error("增强抓包hook安装失败[" + name + "]: " + t.getMessage());
            }
        }
    }

    // ==================== 1. OkHttp3/4 HTTP（无损 peekBody + 修复 url() 强转） ====================

    private static void hookOkHttpCall(Class<?> realCallClass, String className) {
        int count = XposedBridge.hookAllMethods(realCallClass, "getResponseWithInterceptorChain", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                    return;
                }
                IN_HOOK.set(Boolean.TRUE);
                try {
                    Object request = XposedHelpers.callMethod(p.thisObject, "request");
                    if (request == null) {
                        return;
                    }
                    String url = safeToString(XposedHelpers.callMethod(request, "url"));
                    if (!isGameHttpUrl(url)) {
                        return;
                    }
                    String method = safeToString(XposedHelpers.callMethod(request, "method"));
                    String headers = extractOkHttpHeaders(request);
                    String bodyStr = peekOkHttpRequestBody(XposedHelpers.callMethod(request, "body"));
                    if (url.contains("shryou.com") && !bodyStr.isEmpty()) {
                        MiniGameVendorReporter.observeTraffic(url, bodyStr);
                    }
                    String params = combineHeadersAndBody(headers, bodyStr);
                    enqueuePending("OKHTTP:" + url, "OKHTTP " + (method.isEmpty() ? "?" : method) + " " + url, params);
                } catch (Throwable t) {
                    Log.debug("OkHttp before hook err: " + t.getMessage());
                } finally {
                    IN_HOOK.remove();
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                    return;
                }
                Object response = p.getResult();
                if (response == null) {
                    return;
                }
                IN_HOOK.set(Boolean.TRUE);
                try {
                    Object request = XposedHelpers.callMethod(p.thisObject, "request");
                    if (request == null) {
                        return;
                    }
                    String url = safeToString(XposedHelpers.callMethod(request, "url"));
                    if (!isGameHttpUrl(url)) {
                        return;
                    }
                    String respBody = peekOkHttpResponseBody(response);
                    String[] rec = pollPending("OKHTTP:" + url);
                    String time = rec != null ? rec[0] : String.valueOf(System.currentTimeMillis());
                    String methodLine = rec != null ? rec[1] : ("OKHTTP ? " + url);
                    String params = rec != null ? rec[2] : "";
                    writeRecord(time, methodLine, params, respBody);
                } catch (Throwable t) {
                    Log.debug("OkHttp after hook err: " + t.getMessage());
                } finally {
                    IN_HOOK.remove();
                }
            }
        }).size();
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: " + className + ".getResponseWithInterceptorChain(" + count + ") 进程=" + hostProcessName);
        }
    }

    private static String extractOkHttpHeaders(Object request) {
        try {
            Object headersObj = XposedHelpers.callMethod(request, "headers");
            if (headersObj == null) {
                return "";
            }
            int size = (Integer) XposedHelpers.callMethod(headersObj, "size");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < size; i++) {
                String k = safeToString(XposedHelpers.callMethod(headersObj, "name", i));
                String lower = k.toLowerCase(Locale.ROOT);
                if (lower.equals("authorization") || lower.contains("token") || lower.contains("sign")
                        || lower.contains("minimark") || lower.equals("referer") || lower.equals("appid")
                        || lower.equals("x-app-id") || lower.equals("x-uid") || lower.equals("uid")
                        || lower.equals("content-type")) {
                    String v = safeToString(XposedHelpers.callMethod(headersObj, "value", i));
                    if (sb.length() > 0) {
                        sb.append("; ");
                    }
                    sb.append(k).append("=").append(v.length() > 200 ? v.substring(0, 200) + "..." : v);
                }
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String peekOkHttpRequestBody(Object bodyObj) {
        if (bodyObj == null) {
            return "";
        }
        try {
            try {
                Object oneShot = XposedHelpers.callMethod(bodyObj, "isOneShot");
                if (Boolean.TRUE.equals(oneShot)) {
                    return "[oneShot body]";
                }
            } catch (Throwable ignored) {
            }
            long len = -1;
            try {
                Object cl = XposedHelpers.callMethod(bodyObj, "contentLength");
                if (cl instanceof Long) {
                    len = (Long) cl;
                }
            } catch (Throwable ignored) {
            }
            if (len > MAX_BODY_CAPTURE) {
                return "[body len=" + len + "]";
            }
            ClassLoader cl = bodyObj.getClass().getClassLoader();
            Class<?> bufferCls = XposedHelpers.findClass("okio.Buffer", cl != null ? cl : hostClassLoader);
            Object buffer = XposedHelpers.newInstance(bufferCls);
            XposedHelpers.callMethod(bodyObj, "writeTo", buffer);
            byte[] raw = (byte[]) XposedHelpers.callMethod(buffer, "readByteArray");
            return formatPayloadBytes(raw);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String peekOkHttpResponseBody(Object response) {
        try {
            Object bodyObj = XposedHelpers.callMethod(response, "body");
            if (bodyObj == null) {
                return "";
            }
            String ct = "";
            try {
                ct = safeToString(XposedHelpers.callMethod(bodyObj, "contentType")).toLowerCase(Locale.ROOT);
            } catch (Throwable ignored) {
            }
            if (isBinaryContentType(ct)) {
                return "[binary content-type=" + ct + "]";
            }
            // OkHttp3/4 原生无损 peekBody：不消费原流，不影响宿主读取
            Object peeked = XposedHelpers.callMethod(response, "peekBody", (long) MAX_BODY_CAPTURE);
            if (peeked == null) {
                return "";
            }
            byte[] bytes = (byte[]) XposedHelpers.callMethod(peeked, "bytes");
            return formatPayloadBytes(bytes);
        } catch (Throwable t) {
            return "[peekErr:" + t.getMessage() + "]";
        }
    }

    // ==================== 2. OkHttp3/4 WebSocket ====================

    private static void hookOkHttpWebSocket(Class<?> clientClass) {
        int count = XposedBridge.hookAllMethods(clientClass, "newWebSocket", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                    return;
                }
                IN_HOOK.set(Boolean.TRUE);
                try {
                    Object req = (p.args != null && p.args.length > 0) ? p.args[0] : null;
                    Object listener = (p.args != null && p.args.length > 1) ? p.args[1] : null;
                    Object ws = p.getResult();
                    String url = req != null ? safeToString(XposedHelpers.callMethod(req, "url")) : "";
                    if (!isGameAnyUrl(url)) {
                        return;
                    }
                    String headers = req != null ? extractOkHttpHeaders(req) : "";
                    writeRecord(String.valueOf(System.currentTimeMillis()), "OKHTTP_WS_OPEN " + url, headers, "");
                    if (ws != null) {
                        wsUrlMap.put(ws, url);
                        hookDynamicWsSend(ws.getClass());
                    }
                    if (listener != null) {
                        wsUrlMap.put(listener, url);
                        hookDynamicWsListener(listener.getClass());
                    }
                } catch (Throwable ignored) {
                } finally {
                    IN_HOOK.remove();
                }
            }
        }).size();
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: OkHttpClient.newWebSocket(" + count + ") 进程=" + hostProcessName);
        }
    }

    private static void hookDynamicWsSend(Class<?> wsClass) {
        String key = "WS_SEND:" + wsClass.getName();
        if (!hookedKeys.add(key)) {
            return;
        }
        try {
            XposedBridge.hookAllMethods(wsClass, "send", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn() || p.args == null || p.args.length == 0) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        String url = wsUrlMap.get(p.thisObject);
                        if (url == null) {
                            url = "?";
                        }
                        String payload = extractWsPayload(p.args[0]);
                        writeRecord(String.valueOf(System.currentTimeMillis()), "OKHTTP_WS_SEND " + url, payload, "");
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            });
        } catch (Throwable ignored) {
            hookedKeys.remove(key);
        }
    }

    private static void hookDynamicWsListener(Class<?> listenerClass) {
        String key = "WS_RECV:" + listenerClass.getName();
        if (!hookedKeys.add(key)) {
            return;
        }
        try {
            XposedBridge.hookAllMethods(listenerClass, "onMessage", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn() || p.args == null || p.args.length < 2) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        String url = wsUrlMap.get(p.args[0]);
                        if (url == null) {
                            url = wsUrlMap.get(p.thisObject);
                        }
                        if (url == null) {
                            url = "?";
                        }
                        String payload = extractWsPayload(p.args[1]);
                        writeRecord(String.valueOf(System.currentTimeMillis()), "OKHTTP_WS_RECV " + url, "", payload);
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            });
        } catch (Throwable ignored) {
            hookedKeys.remove(key);
        }
    }

    private static String extractWsPayload(Object obj) {
        if (obj == null) {
            return "";
        }
        if (obj instanceof String) {
            return clip(deepPrettyJson((String) obj));
        }
        if (obj instanceof byte[]) {
            return formatPayloadBytes((byte[]) obj);
        }
        try {
            // okio.ByteString -> toByteArray()
            Object bytes = XposedHelpers.callMethod(obj, "toByteArray");
            if (bytes instanceof byte[]) {
                return formatPayloadBytes((byte[]) bytes);
            }
        } catch (Throwable ignored) {
        }
        return clip(deepPrettyJson(String.valueOf(obj)));
    }

    // ==================== 3. Ariver WebSocket JSAPI ====================

    private static void hookAriverWebSocketExt(Class<?> clazz) {
        List<String> hookedNames = new ArrayList<>();
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.isSynthetic() || m.isBridge() || Modifier.isAbstract(m.getModifiers())
                    || !Modifier.isPublic(m.getModifiers())) {
                continue;
            }
            String mn = m.getName();
            String lower = mn.toLowerCase(Locale.ROOT);
            if (!(lower.contains("socket") || lower.contains("connect") || lower.contains("send"))) {
                continue;
            }
            if (!hookedKeys.add("M:" + clazz.getName() + "#" + mn)) {
                continue;
            }
            XposedBridge.hookAllMethods(clazz, mn, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        String summary = summarizeArgs(p.args);
                        String url = findFirstUrl(summary);
                        String socketId = findSocketId(p.args);
                        if (!url.isEmpty() && !socketId.isEmpty()) {
                            ariverSocketUrlMap.put(socketId, url);
                        } else if (url.isEmpty() && !socketId.isEmpty()) {
                            String mapped = ariverSocketUrlMap.get(socketId);
                            if (mapped != null) {
                                url = mapped;
                            }
                        }
                        if (!url.isEmpty() && !isGameAnyUrl(url)) {
                            return;
                        }
                        String target = !url.isEmpty() ? url : (!socketId.isEmpty() ? ("socketId=" + socketId) : "");
                        writeRecord(String.valueOf(System.currentTimeMillis()),
                                "WS_ARIVER " + mn + (target.isEmpty() ? "" : " " + target), summary, "");
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            });
            hookedNames.add(mn);
        }
        if (isDebugOn()) {
            Log.debug("增强抓包hook已安装: WebSocketBridgeExtension 方法=" + hookedNames + " 进程=" + hostProcessName);
        }
    }

    private static void hookAriverWebSocketCallback(Class<?> clazz) {
        List<String> hookedNames = new ArrayList<>();
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.isSynthetic() || m.isBridge() || Modifier.isAbstract(m.getModifiers())
                    || !Modifier.isPublic(m.getModifiers())) {
                continue;
            }
            String mn = m.getName();
            String lower = mn.toLowerCase(Locale.ROOT);
            if (!(lower.contains("socket") || lower.contains("message") || lower.contains("open") || lower.contains("recv"))) {
                continue;
            }
            if (!hookedKeys.add("M:" + clazz.getName() + "#" + mn)) {
                continue;
            }
            XposedBridge.hookAllMethods(clazz, mn, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        String summary = summarizeArgs(p.args);
                        String socketId = findSocketId(p.args);
                        if (socketId.isEmpty() && p.thisObject != null) {
                            socketId = findSocketIdFromObject(p.thisObject);
                        }
                        String url = !socketId.isEmpty() ? ariverSocketUrlMap.get(socketId) : null;
                        if (url != null && !isGameAnyUrl(url)) {
                            return;
                        }
                        String target = url != null ? url : (!socketId.isEmpty() ? ("socketId=" + socketId) : "");
                        writeRecord(String.valueOf(System.currentTimeMillis()),
                                "WS_ARIVER_CB " + mn + (target.isEmpty() ? "" : " " + target), "", summary);
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            });
            hookedNames.add(mn);
        }
        if (isDebugOn()) {
            Log.debug("增强抓包hook已安装: WebSocketBridgeCallback 方法=" + hookedNames + " 进程=" + hostProcessName);
        }
    }

    // ==================== 4. Ariver / XRiver / Nebula JSAPI 网络与子进程 RPC ====================

    private static void hookCrvRequestProxy(Class<?> clazz) {
        int count = 0;
        try {
            count = XposedBridge.hookAllMethods(clazz, "handleRequest", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || p.args == null) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        // handleRequest(Page, JSONObject, long)：只提取非 Page 参数中的请求 JSON，避免打印庞大的 CRVPage
                        Object reqJson = null;
                        for (Object a : p.args) {
                            if (a == null) continue;
                            String cn = a.getClass().getName();
                            if (cn.contains("JSONObject") || a instanceof Map) {
                                reqJson = a;
                                break;
                            }
                        }
                        if (reqJson == null) {
                            return;
                        }
                        String paramsStr = null;
                        String url = extractJsonUrlField(reqJson, "");
                        if (url.isEmpty()) {
                            paramsStr = clip(deepPrettyJson(String.valueOf(reqJson)));
                            url = findGameUrl(paramsStr);
                        }
                        if (url.isEmpty() || !isGameAnyUrl(url)) {
                            return;
                        }
                        if (url.contains("antfans.com")) {
                            // 缓存 H5 写请求里的 jsonUa，供模块直连写操作复用（H5 UA SDK 生成，纯 Java 无法离线生成）；
                            // 不依赖抓包开关，关闭抓包时也要缓存
                            cacheAntfansJsonUa(reqJson);
                        }
                        if (!isDebugOn()) {
                            return;
                        }
                        if (paramsStr == null) {
                            paramsStr = clip(deepPrettyJson(String.valueOf(reqJson)));
                        }
                        if (url.contains("antfans.com")) {
                            // 诊断：定位 jsonUa/sign 的生成来源（reqJson 类名 + 调用栈），限频防刷屏
                            dumpAntfansReqOrigin(reqJson, url);
                        }
                        if (url.contains("shryou.com")) {
                            MiniGameVendorReporter.observeTraffic(url, paramsStr);
                        }
                        writeRecord(String.valueOf(System.currentTimeMillis()),
                                "CRV_PROXY.handleRequest " + url, paramsStr, "");
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            }).size();
        } catch (Throwable ignored) {
        }
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: CRVRequestProxy.handleRequest(" + count + ") 进程=" + hostProcessName);
        }
    }

    /** 从 H5 antfans 请求 reqJson 提取 jsonUa 与真实 x-user-agent，缓存给 JingTanBlessingRpcCall 直连写操作使用。 */
    private static void cacheAntfansJsonUa(Object reqJson) {
        try {
            if (reqJson instanceof Map) {
                Object data = ((Map<?, ?>) reqJson).get("data");
                if (data instanceof List && !((List<?>) data).isEmpty()) {
                    Object d0 = ((List<?>) data).get(0);
                    if (d0 instanceof Map) {
                        Object ju = ((Map<?, ?>) d0).get("jsonUa");
                        if (ju instanceof String && !((String) ju).isEmpty()) {
                            JingTanBlessingRpcCall.cacheCapturedJsonUa((String) ju);
                        }
                    }
                }
                Object headers = ((Map<?, ?>) reqJson).get("headers");
                String ua = extractHeaderValue(headers, "x-user-agent");
                if (ua == null || ua.isEmpty()) {
                    ua = extractHeaderValue(headers, "user-agent");
                }
                if (ua != null && !ua.isEmpty()) {
                    JingTanBlessingRpcCall.cacheCapturedUa(ua);
                }
                // 缓存 H5 的 Did/x-device-utdid（32 位 hex）与 x-device-ap-token，直连写操作对齐 H5 请求头
                String did = extractHeaderValue(headers, "Did");
                if (did == null || did.isEmpty()) {
                    did = extractHeaderValue(headers, "x-device-utdid");
                }
                if (did != null && !did.isEmpty()) {
                    JingTanBlessingRpcCall.cacheCapturedDid(did);
                }
                String apToken = extractHeaderValue(headers, "x-device-ap-token");
                if (apToken != null && !apToken.isEmpty()) {
                    JingTanBlessingRpcCall.setCachedApToken(apToken);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static String extractHeaderValue(Object headers, String key) {
        if (headers == null) {
            return "";
        }
        if (headers instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) headers).entrySet()) {
                if (e.getKey() != null && key.equalsIgnoreCase(String.valueOf(e.getKey()))
                        && e.getValue() instanceof String) {
                    return (String) e.getValue();
                }
            }
        } else if (headers instanceof List) {
            for (Object item : (List<?>) headers) {
                if (item instanceof Map) {
                    String v = extractHeaderValue(item, key);
                    if (v != null && !v.isEmpty()) {
                        return v;
                    }
                }
            }
        }
        return "";
    }

    /**
     * 鲸探 antfans 请求来源诊断：打印 reqJson 的真实类名、data[0] 的类名及当前调用栈，
     * 用于定位 jsonUa / jtMixUnique / sign 是 native 侧生成还是 JS 透传。限频每进程 N 次。
     */
    private static void dumpAntfansReqOrigin(Object reqJson, String url) {
        // 只关心写操作（data[0] 含 jsonUa 的请求）：查询类无 jsonUa，打了也定位不了生成器，
        // 反而会占满限频（重抓时 6 次全被查询类吃掉，没抓到写操作调用栈）。先判定再计数。
        boolean hasJsonUa = false;
        try {
            if (reqJson instanceof Map) {
                Object data = ((Map<?, ?>) reqJson).get("data");
                if (data instanceof List && !((List<?>) data).isEmpty()) {
                    Object d0 = ((List<?>) data).get(0);
                    if (d0 instanceof Map) {
                        hasJsonUa = ((Map<?, ?>) d0).containsKey("jsonUa");
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (!hasJsonUa) {
            return;
        }
        if (antfansStackDumps.get() >= ANTFANS_STACK_DUMP_MAX) {
            return;
        }
        if (antfansStackDumps.getAndIncrement() >= ANTFANS_STACK_DUMP_MAX) {
            return;
        }
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("=== ANTFANS调用栈诊断 #").append(antfansStackDumps.get())
                    .append(" 进程=").append(hostProcessName)
                    .append(" url=").append(url).append(" ===\n");
            sb.append("reqJson.class=").append(reqJson.getClass().getName()).append("\n");
            // 反射看 data[0]（业务参数/含 jsonUa 的对象）的真实类名
            try {
                Object data = null;
                if (reqJson instanceof Map) {
                    data = ((Map<?, ?>) reqJson).get("data");
                }
                if (data instanceof List && !((List<?>) data).isEmpty()) {
                    Object d0 = ((List<?>) data).get(0);
                    sb.append("data[0].class=").append(d0.getClass().getName());
                    if (d0 instanceof Map) {
                        sb.append(" keys=").append(((Map<?, ?>) d0).keySet());
                    }
                    sb.append("\n");
                }
            } catch (Throwable t) {
                sb.append("data[0]反射失败: ").append(t).append("\n");
            }
            sb.append("调用栈(过滤Xposed/本类):\n");
            StackTraceElement[] st = new Throwable().getStackTrace();
            int printed = 0;
            for (StackTraceElement e : st) {
                String cn = e.getClassName();
                if (cn.contains("MiniProgramCaptureHook") || cn.contains("XC_MethodHook")
                        || cn.contains("XposedBridge") || cn.startsWith("de.robv")) {
                    continue;
                }
                sb.append("    at ").append(e).append("\n");
                if (++printed >= 28) {
                    break;
                }
            }
            Log.debug(sb.toString());
        } catch (Throwable ignored) {
        }
    }

    private static void hookAriverNetworkBridge(Class<?> clazz, String className) {
        List<String> hookedNames = new ArrayList<>();
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.isSynthetic() || m.isBridge() || Modifier.isAbstract(m.getModifiers())
                    || !Modifier.isPublic(m.getModifiers())) {
                continue;
            }
            String mn = m.getName();
            String lower = mn.toLowerCase(Locale.ROOT);
            if (!(lower.contains("request") || lower.contains("http") || lower.contains("fetch")
                    || lower.equals("handleevent") || lower.equals("send"))) {
                continue;
            }
            if (!hookedKeys.add("M:" + className + "#" + mn)) {
                continue;
            }
            final String shortCls = clazz.getSimpleName();
            XposedBridge.hookAllMethods(clazz, mn, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        String summary = summarizeArgs(p.args);
                        String url = findGameUrl(summary);
                        if (url.isEmpty()) {
                            return;
                        }
                        if (url.contains("shryou.com")) {
                            MiniGameVendorReporter.observeTraffic(url, summary);
                        }
                        Object cb = CLS_XRIVER_REQ_PROXY.equals(className) ? null : findBridgeCallback(p.args);
                        String methodLine = "BRIDGE[" + shortCls + "." + mn + "] " + url;
                        if (cb != null) {
                            bridgeCallbackMap.put(cb, new String[]{
                                    String.valueOf(System.currentTimeMillis()), methodLine, summary
                            });
                        } else {
                            writeRecord(String.valueOf(System.currentTimeMillis()), methodLine, summary, "");
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            });
            hookedNames.add(mn);
        }
        if (isDebugOn() && !hookedNames.isEmpty()) {
            Log.debug("增强抓包hook已安装: " + clazz.getSimpleName() + " 方法=" + hookedNames + " 进程=" + hostProcessName);
        }
    }

    private static void hookAriverRpcBridge(Class<?> clazz, String className) {
        List<String> hookedNames = new ArrayList<>();
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.isSynthetic() || m.isBridge() || Modifier.isAbstract(m.getModifiers())
                    || !Modifier.isPublic(m.getModifiers())) {
                continue;
            }
            String mn = m.getName();
            if (!mn.toLowerCase(Locale.ROOT).contains("rpc")) {
                continue;
            }
            if (!hookedKeys.add("M:" + className + "#" + mn)) {
                continue;
            }
            final String shortCls = clazz.getSimpleName();
            XposedBridge.hookAllMethods(clazz, mn, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn() || p.args == null || p.args.length == 0) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        String op = (p.args[0] instanceof String) ? (String) p.args[0] : "";
                        String summary = summarizeArgs(p.args);
                        Object cb = findBridgeCallback(p.args);
                        String methodLine = "SUB_RPC[" + shortCls + "] " + (op.isEmpty() ? mn : op);
                        if (cb != null) {
                            bridgeCallbackMap.put(cb, new String[]{
                                    String.valueOf(System.currentTimeMillis()), methodLine, summary
                            });
                        } else {
                            writeRecord(String.valueOf(System.currentTimeMillis()), methodLine, summary, "");
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            });
            hookedNames.add(mn);
        }
        if (isDebugOn() && !hookedNames.isEmpty()) {
            Log.debug("增强抓包hook已安装: " + clazz.getSimpleName() + " 方法=" + hookedNames + " 进程=" + hostProcessName);
        }
    }

    private static void hookDefaultBridgeCallback(Class<?> clazz) {
        int count = 0;
        for (String methodName : new String[]{"sendJSONResponse", "sendBridgeResponse"}) {
            try {
                count += XposedBridge.hookAllMethods(clazz, methodName, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                            return;
                        }
                        String[] rec = bridgeCallbackMap.remove(p.thisObject);
                        if (rec == null) {
                            return;
                        }
                        IN_HOOK.set(Boolean.TRUE);
                        try {
                            String resp = (p.args != null && p.args.length > 0 && p.args[0] != null)
                                    ? clip(deepPrettyJson(String.valueOf(p.args[0]))) : "";
                            writeRecord(rec[0], rec[1], rec[2], resp);
                        } catch (Throwable ignored) {
                        } finally {
                            IN_HOOK.remove();
                        }
                    }
                }).size();
            } catch (Throwable ignored) {
            }
        }
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: DefaultBridgeCallback(" + count + ") 进程=" + hostProcessName);
        }
    }

    // ==================== 5. 支付宝原生 H5 传输层 ====================

    private static void hookH5NetworkManager(Class<?> clazz) {
        int count = XposedBridge.hookAllMethods(clazz, "enqueue", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn() || p.args == null || p.args.length == 0) {
                    return;
                }
                IN_HOOK.set(Boolean.TRUE);
                try {
                    Object req = p.args[0];
                    if (req == null) {
                        return;
                    }
                    String url = safeToString(callNoArg(req, "getUrl"));
                    if (!isGameHttpUrl(url)) {
                        return;
                    }
                    String method = safeToString(callNoArg(req, "getRequestMethod"));
                    Object reqDataObj = callNoArg(req, "getReqData");
                    String body = (reqDataObj instanceof byte[]) ? formatPayloadBytes((byte[]) reqDataObj) : "";
                    if (url.contains("shryou.com") && !body.isEmpty()) {
                        MiniGameVendorReporter.observeTraffic(url, body);
                    }
                    enqueuePending("H5NET:" + url, "H5_NET " + (method.isEmpty() ? "?" : method) + " " + url, body);
                } catch (Throwable ignored) {
                } finally {
                    IN_HOOK.remove();
                }
            }
        }).size();
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: H5NetworkManager.enqueue(" + count + ") 进程=" + hostProcessName);
        }
    }

    private static void hookH5HttpUrlResponse(Class<?> clazz) {
        int count = 0;
        // hook getInputStream：无损 Tee 包装，只在宿主读取流时同步抄送一份响应体
        try {
            count += XposedBridge.hookAllMethods(clazz, "getInputStream", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                        return;
                    }
                    Object res = p.getResult();
                    if (!(res instanceof InputStream) || res instanceof CapturingInputStream) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        String url = findH5ResponseUrl(p.thisObject);
                        if (!isGameHttpUrl(url)) {
                            return;
                        }
                        String ct = safeToString(callNoArg(p.thisObject, "getContentType")).toLowerCase(Locale.ROOT);
                        if (isBinaryContentType(ct)) {
                            return;
                        }
                        if (Boolean.TRUE.equals(hucInWrapped.put(p.thisObject, Boolean.TRUE))) {
                            return;
                        }
                        String[] rec = pollPending("H5NET:" + url);
                        String time = rec != null ? rec[0] : String.valueOf(System.currentTimeMillis());
                        String methodLine = rec != null ? rec[1] : ("H5_NET ? " + url);
                        String params = rec != null ? rec[2] : "";
                        p.setResult(new CapturingInputStream((InputStream) res, time, methodLine, params));
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            }).size();
        } catch (Throwable ignored) {
        }
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: H5HttpUrlResponse.getInputStream(" + count + ") 进程=" + hostProcessName);
        }
    }

    private static String findH5ResponseUrl(Object respObj) {
        if (respObj == null) {
            return "";
        }
        String u = safeToString(callNoArg(respObj, "getUrl"));
        if (!u.isEmpty()) {
            return u;
        }
        // 向下检查字段中的 URL
        List<String> strs = new ArrayList<>();
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        collectStrings(respObj, 2, visited, strs);
        for (String s : strs) {
            if (s.startsWith("http://") || s.startsWith("https://")) {
                return s;
            }
        }
        return "";
    }

    private static void hookH5NetworkSupervisor(Class<?> clazz) {
        List<String> hookedNames = new ArrayList<>();
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.isSynthetic() || m.isBridge() || Modifier.isAbstract(m.getModifiers())
                    || !Modifier.isPublic(m.getModifiers())) {
                continue;
            }
            String mn = m.getName();
            if (!(mn.contains("Req") || mn.contains("Rsp") || mn.contains("Resp"))) {
                continue;
            }
            if (!hookedKeys.add("M:" + clazz.getName() + "#" + mn)) {
                continue;
            }
            XposedBridge.hookAllMethods(clazz, mn, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        String summary = summarizeArgs(p.args);
                        String url = findGameUrl(summary);
                        if (url.isEmpty()) {
                            return;
                        }
                        writeRecord(String.valueOf(System.currentTimeMillis()),
                                "H5_SUPERVISOR." + mn + " " + url, summary, "");
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            });
            hookedNames.add(mn);
        }
        if (isDebugOn() && !hookedNames.isEmpty()) {
            Log.debug("增强抓包hook已安装: H5NetworkSupervisor 方法=" + hookedNames + " 进程=" + hostProcessName);
        }
    }

    private static void hookHttpManager(Class<?> clazz) {
        int count = XposedBridge.hookAllMethods(clazz, "execute", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn() || p.args == null || p.args.length == 0) {
                    return;
                }
                IN_HOOK.set(Boolean.TRUE);
                try {
                    logAlipayHttpUrlRequest("HTTP_MGR", p.args[0]);
                } catch (Throwable ignored) {
                } finally {
                    IN_HOOK.remove();
                }
            }
        }).size();
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: HttpManager.execute(" + count + ") 进程=" + hostProcessName);
        }
    }

    private static void hookHttpUrlRequest(Class<?> clazz) {
        int count = 0;
        try {
            count += XposedBridge.hookAllMethods(clazz, "setReqData", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        logAlipayHttpUrlRequest("HTTP_REQ", p.thisObject);
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            }).size();
        } catch (Throwable ignored) {
        }
        try {
            count += XposedBridge.hookAllConstructors(clazz, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        Object reqData = callNoArg(p.thisObject, "getReqData");
                        if (reqData instanceof byte[] && ((byte[]) reqData).length > 0) {
                            logAlipayHttpUrlRequest("HTTP_CTOR", p.thisObject);
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            }).size();
        } catch (Throwable ignored) {
        }
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: HttpUrlRequest(" + count + ") 进程=" + hostProcessName);
        }
    }

    private static void hookHttpWorker(Class<?> clazz) {
        int count = XposedBridge.hookAllConstructors(clazz, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn() || p.args == null) {
                    return;
                }
                IN_HOOK.set(Boolean.TRUE);
                try {
                    for (Object a : p.args) {
                        if (a != null && a.getClass().getName().contains("HttpUrlRequest")) {
                            logAlipayHttpUrlRequest("HTTP_WORKER", a);
                            break;
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    IN_HOOK.remove();
                }
            }
        }).size();
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: HttpWorker(" + count + ") 进程=" + hostProcessName);
        }
    }

    private static void logAlipayHttpUrlRequest(String tag, Object req) {
        if (req == null) {
            return;
        }
        String url = safeToString(callNoArg(req, "getUrl"));
        if (!isGameHttpUrl(url)) {
            return;
        }
        String method = safeToString(callNoArg(req, "getRequestMethod"));
        Object reqDataObj = callNoArg(req, "getReqData");
        String body = (reqDataObj instanceof byte[]) ? formatPayloadBytes((byte[]) reqDataObj) : "";
        String headers = extractAlipayRequestHeaders(req);
        String params = combineHeadersAndBody(headers, body);
        if (params.isEmpty() && !"GET".equalsIgnoreCase(method)) {
            return;
        }
        if (url.contains("shryou.com") && !body.isEmpty()) {
            MiniGameVendorReporter.observeTraffic(url, body);
        }
        writeRecord(String.valueOf(System.currentTimeMillis()),
                tag + " " + (method.isEmpty() ? "?" : method) + " " + url, params, "");
    }

    private static String extractAlipayRequestHeaders(Object req) {
        try {
            Object headersObj = callNoArg(req, "getHeaders");
            if (headersObj == null) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            if (headersObj instanceof Iterable) {
                for (Object h : (Iterable<?>) headersObj) {
                    if (h == null) {
                        continue;
                    }
                    String k = safeToString(callNoArg(h, "getName"));
                    String v = safeToString(callNoArg(h, "getValue"));
                    appendInterestingHeader(sb, k, v);
                }
            } else if (headersObj instanceof Map) {
                for (Map.Entry<?, ?> e : ((Map<?, ?>) headersObj).entrySet()) {
                    appendInterestingHeader(sb, safeToString(e.getKey()), safeToString(e.getValue()));
                }
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void appendInterestingHeader(StringBuilder sb, String k, String v) {
        if (k == null || k.isEmpty()) {
            return;
        }
        String lower = k.toLowerCase(Locale.ROOT);
        if (lower.equals("authorization") || lower.contains("token") || lower.contains("sign")
                || lower.contains("minimark") || lower.equals("referer") || lower.equals("appid")
                || lower.contains("uid") || lower.contains("game") || lower.equals("content-type")
                || lower.startsWith("x-")) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(k).append("=").append(v.length() > 240 ? v.substring(0, 240) + "..." : v);
        }
    }

    private static void hookRvHttpRequestBuilder(Class<?> clazz) {
        int count = XposedBridge.hookAllMethods(clazz, "build", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                    return;
                }
                Object req = p.getResult();
                if (req == null) {
                    return;
                }
                IN_HOOK.set(Boolean.TRUE);
                try {
                    logRvHttpRequest(req);
                } catch (Throwable ignored) {
                } finally {
                    IN_HOOK.remove();
                }
            }
        }).size();
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: RVHttpRequest.Builder.build(" + count + ") 进程=" + hostProcessName);
        }
    }

    private static void hookRvHttpRequest(Class<?> clazz) {
        int count = XposedBridge.hookAllMethods(clazz, "getRequestData", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                    return;
                }
                IN_HOOK.set(Boolean.TRUE);
                try {
                    logRvHttpRequest(p.thisObject);
                } catch (Throwable ignored) {
                } finally {
                    IN_HOOK.remove();
                }
            }
        }).size();
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: RVHttpRequest.getRequestData(" + count + ") 进程=" + hostProcessName);
        }
    }

    private static void logRvHttpRequest(Object req) {
        if (req == null) {
            return;
        }
        String url = safeToString(callNoArg(req, "getUrl"));
        if (!isGameHttpUrl(url)) {
            return;
        }
        String method = safeToString(callNoArg(req, "getMethod"));
        Object bodyObj = callNoArg(req, "getRequestData");
        String body = (bodyObj instanceof byte[]) ? formatPayloadBytes((byte[]) bodyObj) : safeToString(bodyObj);
        String headers = extractAlipayRequestHeaders(req);
        String params = combineHeadersAndBody(headers, body);
        if (url.contains("shryou.com") && !body.isEmpty()) {
            MiniGameVendorReporter.observeTraffic(url, body);
        }
        writeRecord(String.valueOf(System.currentTimeMillis()),
                "RV_REQ " + (method.isEmpty() ? "?" : method) + " " + url, params, "");
    }

    private static void hookBridgeDispatcher(Class<?> clazz) {
        int count = XposedBridge.hookAllMethods(clazz, "dispatch", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn() || p.args == null || p.args.length == 0) {
                    return;
                }
                IN_HOOK.set(Boolean.TRUE);
                try {
                    logNativeCallContext("JSAPI_DISPATCH", p.args[0]);
                } catch (Throwable ignored) {
                } finally {
                    IN_HOOK.remove();
                }
            }
        }).size();
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: BridgeDispatcher.dispatch(" + count + ") 进程=" + hostProcessName);
        }
    }

    private static void hookNativeCallContext(Class<?> clazz) {
        int count = XposedBridge.hookAllMethods(clazz, "setParams", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                    return;
                }
                IN_HOOK.set(Boolean.TRUE);
                try {
                    logNativeCallContext("JSAPI_SETPARAMS", p.thisObject);
                } catch (Throwable ignored) {
                } finally {
                    IN_HOOK.remove();
                }
            }
        }).size();
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: NativeCallContext.setParams(" + count + ") 进程=" + hostProcessName);
        }
    }

    private static void hookNativeCallContextBuilder(Class<?> clazz) {
        int count = XposedBridge.hookAllMethods(clazz, "build", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                    return;
                }
                Object ctx = p.getResult();
                if (ctx == null) {
                    return;
                }
                IN_HOOK.set(Boolean.TRUE);
                try {
                    logNativeCallContext("JSAPI_CTX", ctx);
                } catch (Throwable ignored) {
                } finally {
                    IN_HOOK.remove();
                }
            }
        }).size();
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: NativeCallContext.Builder.build(" + count + ") 进程=" + hostProcessName);
        }
    }

    private static void logNativeCallContext(String tag, Object ctx) {
        if (ctx == null) {
            return;
        }
        String apiName = safeToString(callNoArg(ctx, "getName"));
        if (apiName.isEmpty()) {
            return;
        }
        String lower = apiName.toLowerCase(Locale.ROOT);
        if (!(lower.equals("request") || lower.equals("httprequest") || lower.contains("socket")
                || lower.equals("uploadfile") || lower.contains("requesttask"))) {
            return;
        }
        Object paramsObj = callNoArg(ctx, "getParams");
        String paramsStr = paramsObj == null ? "" : clip(deepPrettyJson(String.valueOf(paramsObj)));
        String url = extractJsonUrlField(paramsObj, paramsStr);
        if (url.isEmpty()) {
            url = findGameUrl(paramsStr);
            if (url.isEmpty()) {
                url = findFirstUrl(paramsStr);
            }
        }
        if (!url.isEmpty() && !isGameAnyUrl(url)) {
            return;
        }
        if (url.contains("shryou.com") && !paramsStr.isEmpty()) {
            MiniGameVendorReporter.observeTraffic(url, paramsStr);
        }
        writeRecord(String.valueOf(System.currentTimeMillis()),
                tag + "[" + apiName + "] " + url, paramsStr, "");
    }

    private static void hookAlipayNetwork(Class<?> clazz) {
        List<String> hookedNames = new ArrayList<>();
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.isSynthetic() || m.isBridge() || Modifier.isAbstract(m.getModifiers())
                    || !Modifier.isPublic(m.getModifiers())) {
                continue;
            }
            String mn = m.getName();
            if (!hookedKeys.add("M:" + clazz.getName() + "#" + mn)) {
                continue;
            }
            XposedBridge.hookAllMethods(clazz, mn, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        String summary = summarizeArgs(p.args);
                        String url = findFirstUrl(summary);
                        if (!url.isEmpty() && isGameAnyUrl(url)) {
                            writeRecord(String.valueOf(System.currentTimeMillis()),
                                    "ALIPAY_NET." + mn + " " + url, summary, "");
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            });
            hookedNames.add(mn);
        }
        if (isDebugOn() && !hookedNames.isEmpty()) {
            Log.debug("增强抓包hook已安装: AlipayNetwork 方法=" + hookedNames + " 进程=" + hostProcessName);
        }
    }

    private static void hookAlipayRequest(Class<?> clazz) {
        int count = XposedBridge.hookAllConstructors(clazz, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                    return;
                }
                IN_HOOK.set(Boolean.TRUE);
                try {
                    String summary = formatArgObject(p.thisObject);
                    String url = findFirstUrl(summary);
                    if (!url.isEmpty() && isGameAnyUrl(url)) {
                        writeRecord(String.valueOf(System.currentTimeMillis()),
                                "ALIPAY_REQ " + url, summary, "");
                    }
                } catch (Throwable ignored) {
                } finally {
                    IN_HOOK.remove();
                }
            }
        }).size();
        if (isDebugOn() && count > 0) {
            Log.debug("增强抓包hook已安装: AlipayRequest(" + count + ") 进程=" + hostProcessName);
        }
    }

    // ==================== 6. 标准 Java HttpURLConnection（无损 Tee 流） ====================

    private static void hookHttpUrlConnectionImpl(Class<?> clazz) {
        int outCount = 0;
        int inCount = 0;
        try {
            outCount = XposedBridge.hookAllMethods(clazz, "getOutputStream", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                        return;
                    }
                    Object res = p.getResult();
                    if (!(res instanceof OutputStream) || res instanceof CapturingOutputStream) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        if (!(p.thisObject instanceof HttpURLConnection)) {
                            return;
                        }
                        HttpURLConnection conn = (HttpURLConnection) p.thisObject;
                        URL u = conn.getURL();
                        String url = u == null ? "" : u.toString();
                        if (!isGameHttpUrl(url)) {
                            return;
                        }
                        if (Boolean.TRUE.equals(hucOutWrapped.put(conn, Boolean.TRUE))) {
                            return;
                        }
                        p.setResult(new CapturingOutputStream((OutputStream) res, conn, url));
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            }).size();

            inCount = XposedBridge.hookAllMethods(clazz, "getInputStream", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(IN_HOOK.get()) || !isDebugOn()) {
                        return;
                    }
                    Object res = p.getResult();
                    if (!(res instanceof InputStream) || res instanceof CapturingInputStream) {
                        return;
                    }
                    IN_HOOK.set(Boolean.TRUE);
                    try {
                        if (!(p.thisObject instanceof HttpURLConnection)) {
                            return;
                        }
                        HttpURLConnection conn = (HttpURLConnection) p.thisObject;
                        URL u = conn.getURL();
                        String url = u == null ? "" : u.toString();
                        if (!isGameHttpUrl(url)) {
                            return;
                        }
                        String ct = conn.getContentType();
                        if (ct != null && isBinaryContentType(ct.toLowerCase(Locale.ROOT))) {
                            return;
                        }
                        if (Boolean.TRUE.equals(hucInWrapped.put(conn, Boolean.TRUE))) {
                            return;
                        }
                        String reqBody = hucReqBodyMap.remove(conn);
                        String method = conn.getRequestMethod();
                        String methodLine = "HUC " + (method == null ? "?" : method) + " " + url;
                        p.setResult(new CapturingInputStream((InputStream) res,
                                String.valueOf(System.currentTimeMillis()), methodLine, reqBody == null ? "" : reqBody));
                    } catch (Throwable ignored) {
                    } finally {
                        IN_HOOK.remove();
                    }
                }
            }).size();
        } catch (Throwable ignored) {
        }
        if (isDebugOn() && (outCount > 0 || inCount > 0)) {
            Log.debug("增强抓包hook已安装: HttpURLConnectionImpl(out=" + outCount + ",in=" + inCount + ") 进程=" + hostProcessName);
        }
    }

    // ==================== 7. WebView & UC WebView 调试 + JS 抓包 ====================

    private static void enableWebViewDebuggingOnce(final Class<?> webViewClass, final String className) {
        if (!hookedKeys.add("WV_DBG:" + className)) {
            return;
        }
        try {
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    try {
                        XposedHelpers.callStaticMethod(webViewClass, "setWebContentsDebuggingEnabled", true);
                        Log.debug("WebView调试已开启(" + className + ") 进程=" + hostProcessName);
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /** 追踪支付宝 MyWebView 实例（真实鲸探 H5 页面用），供模块借真实页面上下文发写请求。 */
    private static void hookMyWebViewTracking(final Class<?> webViewClass, final String className) {
        if (!hookedKeys.add("WV_TRACK:" + className)) {
            return;
        }
        try {
            XC_MethodHook trackHook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        JingTanBlessingRpcCall.trackMyWebViewInstance(p.thisObject);
                    } catch (Throwable ignored) {
                    }
                }
            };
            XposedBridge.hookAllConstructors(webViewClass, trackHook);
            XposedBridge.hookAllMethods(webViewClass, "loadUrl", trackHook);
            XposedBridge.hookAllMethods(webViewClass, "loadDataWithBaseURL", trackHook);
            if (isDebugOn()) {
                Log.debug("增强抓包hook已安装: MyWebView追踪(" + className + ")");
            }
        } catch (Throwable ignored) {
        }
    }

    private static void hookWebViewClass(final Class<?> webViewClass, final String className) {
        int vcCount = XposedBridge.hookAllMethods(webViewClass, "setWebViewClient", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (!isDebugOn() || p.args == null || p.args.length == 0 || p.args[0] == null) {
                    return;
                }
                // 延迟到宿主真正创建/配置 WebView 时再开启调试，避免 Android 9+ 子进程提前初始化 WebView 触发目录冲突
                enableWebViewDebuggingOnce(webViewClass, className);
                hookDynamicWebViewClient(p.args[0].getClass());
            }
        }).size();

        int ccCount = XposedBridge.hookAllMethods(webViewClass, "setWebChromeClient", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (!isDebugOn() || p.args == null || p.args.length == 0 || p.args[0] == null) {
                    return;
                }
                enableWebViewDebuggingOnce(webViewClass, className);
                hookDynamicWebChromeClient(p.args[0].getClass());
            }
        }).size();

        if (isDebugOn() && (vcCount > 0 || ccCount > 0)) {
            Log.debug("增强抓包hook已安装: " + className + "(vc=" + vcCount + ",cc=" + ccCount + ") 进程=" + hostProcessName);
        }
    }

    private static void hookDynamicWebViewClient(Class<?> clientClass) {
        String key = "WVC:" + clientClass.getName();
        if (!hookedKeys.add(key)) {
            return;
        }
        try {
            XC_MethodHook injectHook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (!isDebugOn() || p.args == null || p.args.length == 0 || p.args[0] == null) {
                        return;
                    }
                    try {
                        XposedHelpers.callMethod(p.args[0], "evaluateJavascript", JS_NET_HOOK, null);
                    } catch (Throwable ignored) {
                    }
                }
            };
            XposedBridge.hookAllMethods(clientClass, "onPageStarted", injectHook);
            XposedBridge.hookAllMethods(clientClass, "onPageFinished", injectHook);
        } catch (Throwable ignored) {
            hookedKeys.remove(key);
        }
    }

    private static void hookDynamicWebChromeClient(Class<?> chromeClientClass) {
        String key = "WCC:" + chromeClientClass.getName();
        if (!hookedKeys.add(key)) {
            return;
        }
        try {
            XposedBridge.hookAllMethods(chromeClientClass, "onConsoleMessage", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (!isDebugOn() || p.args == null || p.args.length == 0 || p.args[0] == null) {
                        return;
                    }
                    try {
                        String msg;
                        if (p.args[0] instanceof String) {
                            msg = (String) p.args[0];
                        } else {
                            msg = safeToString(callNoArg(p.args[0], "message"));
                        }
                        if (msg == null || !msg.startsWith("__SESAME_NET__")) {
                            return;
                        }
                        String jsonText = msg.substring("__SESAME_NET__".length());
                        JSONObject jo = new JSONObject(jsonText);
                        String type = jo.optString("t", "JS_NET");
                        String method = jo.optString("m", "");
                        String url = jo.optString("u", "");
                        String req = clip(deepPrettyJson(jo.optString("q", "")));
                        String resp = clip(deepPrettyJson(jo.optString("r", "")));
                        if (url.contains("shryou.com") && !req.isEmpty()) {
                            MiniGameVendorReporter.observeTraffic(url, req);
                        }
                        writeRecord(String.valueOf(System.currentTimeMillis()),
                                type + " " + method + " " + url, req, resp);
                        // 消费掉内部抓包消息，不干扰页面控制台
                        if (p.method instanceof Method && ((Method) p.method).getReturnType() == boolean.class) {
                            p.setResult(true);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
            hookedKeys.remove(key);
        }
    }

    // ==================== 无损流 Tee 包装 ====================

    private static final class CapturingOutputStream extends FilterOutputStream {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final Object conn;
        private final String url;
        private boolean flushed = false;

        CapturingOutputStream(OutputStream out, Object conn, String url) {
            super(out);
            this.conn = conn;
            this.url = url;
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            if (buffer.size() < MAX_BODY_CAPTURE) {
                buffer.write(b);
            }
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            int remain = MAX_BODY_CAPTURE - buffer.size();
            if (remain > 0 && len > 0) {
                buffer.write(b, off, Math.min(len, remain));
            }
        }

        @Override
        public void flush() throws IOException {
            out.flush();
            snapshot();
        }

        @Override
        public void close() throws IOException {
            try {
                snapshot();
            } finally {
                super.close();
            }
        }

        private void snapshot() {
            if (!flushed && buffer.size() > 0) {
                flushed = true;
                String body = formatPayloadBytes(buffer.toByteArray());
                hucReqBodyMap.put(conn, body);
                if (url.contains("shryou.com") && !body.isEmpty()) {
                    MiniGameVendorReporter.observeTraffic(url, body);
                }
            }
        }
    }

    private static final class CapturingInputStream extends FilterInputStream {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final String time;
        private final String methodLine;
        private final String params;
        private boolean logged = false;

        CapturingInputStream(InputStream in, String time, String methodLine, String params) {
            super(in);
            this.time = time;
            this.methodLine = methodLine;
            this.params = params;
        }

        @Override
        public int read() throws IOException {
            int b = in.read();
            if (b == -1) {
                emitOnce();
            } else if (buffer.size() < MAX_BODY_CAPTURE) {
                buffer.write(b);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            if (n == -1) {
                emitOnce();
            } else if (n > 0) {
                int remain = MAX_BODY_CAPTURE - buffer.size();
                if (remain > 0) {
                    buffer.write(b, off, Math.min(n, remain));
                }
            }
            return n;
        }

        @Override
        public void close() throws IOException {
            try {
                emitOnce();
            } finally {
                super.close();
            }
        }

        private void emitOnce() {
            if (logged) {
                return;
            }
            logged = true;
            try {
                String resp = formatPayloadBytes(buffer.toByteArray());
                writeRecord(time, methodLine, params, resp);
            } catch (Throwable ignored) {
            }
        }
    }

    // ==================== 公共工具 ====================

    public static boolean isGameHttpUrl(String url) {
        if (url == null || url.length() < 8) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false;
        }
        return !isBlacklistedOrStatic(lower);
    }

    public static boolean isGameWsUrl(String url) {
        if (url == null || url.length() < 6) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("ws://") && !lower.startsWith("wss://")) {
            return false;
        }
        for (String host : HOST_BLACKLIST) {
            if (lower.contains(host)) {
                return false;
            }
        }
        return true;
    }

    public static boolean isGameAnyUrl(String url) {
        return isGameHttpUrl(url) || isGameWsUrl(url);
    }

    private static boolean isBlacklistedOrStatic(String lower) {
        for (String host : HOST_WHITELIST) {
            if (lower.contains(host)) {
                return false;
            }
        }
        for (String host : HOST_BLACKLIST) {
            if (lower.contains(host)) {
                return true;
            }
        }
        int query = lower.indexOf('?');
        String path = query >= 0 ? lower.substring(0, query) : lower;
        int slash = path.indexOf('/', 8);
        if (slash >= 0) {
            path = path.substring(slash);
        }
        for (String suffix : STATIC_SUFFIX) {
            if (path.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBinaryContentType(String ct) {
        if (ct == null || ct.isEmpty()) {
            return false;
        }
        return ct.startsWith("image/") || ct.startsWith("audio/") || ct.startsWith("video/")
                || ct.contains("font/") || ct.contains("wasm") || ct.contains("zip")
                || ct.contains("octet-stream");
    }

    private static void enqueuePending(String key, String methodLine, String params) {
        Deque<String[]> q = pendingRequests.computeIfAbsent(key, k -> new ConcurrentLinkedDeque<>());
        q.addLast(new String[]{String.valueOf(System.currentTimeMillis()), methodLine, params == null ? "" : params});
        while (q.size() > MAX_PENDING_PER_URL) {
            q.pollFirst();
        }
    }

    private static String[] pollPending(String key) {
        Deque<String[]> q = pendingRequests.get(key);
        if (q == null) {
            return null;
        }
        String[] rec = q.pollFirst();
        if (q.isEmpty()) {
            pendingRequests.remove(key, q);
        }
        return rec;
    }

    private static void writeRecord(String time, String methodLine, String params, String data) {
        // 自定义：捕获玩赚支付宝签到 doSign 的完整 requestData（含过拼图后生成的 token），供主进程签到复用
        if (methodLine != null && methodLine.contains("newtaskcenter.doSign")
                && params != null && params.contains("\"token\"")) {
            try {
                JSONObject jo = new JSONObject(params);
                JSONArray requestData = jo.optJSONArray("requestData");
                if (requestData != null && requestData.length() > 0) {
                    JSONObject first = requestData.optJSONObject(0);
                    if (first != null && !first.optString("token").isEmpty()) {
                        WanzhuanTokenStore.save(requestData.toString());
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        Log.debug("记录\n时间: " + time
                + "\n方法: " + (methodLine == null ? "" : methodLine)
                + "\n参数: " + (params == null ? "" : params)
                + "\n数据: " + (data == null ? "" : data) + "\n");
    }

    private static String combineHeadersAndBody(String headers, String body) {
        if (headers == null || headers.isEmpty()) {
            return body == null ? "" : body;
        }
        if (body == null || body.isEmpty()) {
            return "[H] " + headers;
        }
        return "[H] " + headers + " | " + body;
    }

    private static Object callNoArg(Object obj, String methodName) {
        if (obj == null) {
            return null;
        }
        try {
            return XposedHelpers.callMethod(obj, methodName);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String safeToString(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static Object findBridgeCallback(Object[] args) {
        if (args == null) {
            return null;
        }
        for (int i = args.length - 1; i >= 0; i--) {
            Object a = args[i];
            if (a != null && a.getClass().getName().contains("BridgeCallback")) {
                return a;
            }
        }
        return null;
    }

    private static String summarizeArgs(Object[] args) {
        if (args == null || args.length == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            if (a == null) {
                continue;
            }
            String cn = a.getClass().getName();
            if (cn.contains("ApiContext") || cn.contains("BridgeCallback")
                    || cn.endsWith(".App") || cn.endsWith(".Page")
                    || cn.contains("AppNode") || cn.contains("PageNode")
                    || cn.startsWith("android.content.Context")) {
                continue;
            }
            String part = formatArgObject(a);
            if (part.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(" | ");
            }
            sb.append(part);
            if (sb.length() > 8000) {
                break;
            }
        }
        return clip(sb.toString());
    }

    private static String formatArgObject(Object a) {
        if (a instanceof String) {
            String s = (String) a;
            if (s.startsWith("data=")) {
                try {
                    s = URLDecoder.decode(s.substring(5), "UTF-8");
                } catch (Throwable ignored) {
                }
            }
            return deepPrettyJson(s);
        }
        if (a instanceof Number || a instanceof Boolean) {
            return String.valueOf(a);
        }
        if (a instanceof byte[]) {
            return formatPayloadBytes((byte[]) a);
        }
        String cn = a.getClass().getName();
        if (cn.contains("JSONObject") || cn.contains("JSONArray") || a instanceof Map) {
            return deepPrettyJson(String.valueOf(a));
        }
        // 针对自定义 Request/Model 对象递归收集可读字符串
        List<String> strs = new ArrayList<>();
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        collectStrings(a, 2, visited, strs);
        if (strs.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String s : strs) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(deepPrettyJson(s));
            if (sb.length() > 4000) {
                break;
            }
        }
        return sb.toString();
    }

    private static String extractJsonUrlField(Object paramsObj, String paramsStr) {
        if (paramsObj instanceof Map) {
            Object u = ((Map<?, ?>) paramsObj).get("url");
            if (u instanceof String && !((String) u).isEmpty()) {
                return ((String) u).replace("\\/", "/");
            }
        }
        if (paramsObj != null) {
            try {
                Object u = XposedHelpers.callMethod(paramsObj, "getString", "url");
                if (u instanceof String && !((String) u).isEmpty()) {
                    return ((String) u).replace("\\/", "/");
                }
            } catch (Throwable ignored) {
            }
        }
        if (paramsStr != null && !paramsStr.isEmpty()) {
            String normalized = paramsStr.contains("\\/") ? paramsStr.replace("\\/", "/") : paramsStr;
            int idx = normalized.lastIndexOf("\"url\":\"");
            if (idx >= 0) {
                int start = idx + 7;
                int end = normalized.indexOf('"', start);
                if (end > start) {
                    return normalized.substring(start, end);
                }
            }
        }
        return "";
    }

    private static String findGameUrl(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String normalized = text.contains("\\/") ? text.replace("\\/", "/") : text;
        int fieldIdx = normalized.lastIndexOf("\"url\":\"");
        if (fieldIdx >= 0) {
            int start = fieldIdx + 7;
            int end = normalized.indexOf('"', start);
            if (end > start) {
                String candidate = normalized.substring(start, end);
                if (isGameAnyUrl(candidate)) {
                    return candidate;
                }
            }
        }
        String[] schemes = {"https://", "http://", "wss://", "ws://"};
        int pos = 0;
        while (pos < normalized.length()) {
            int best = -1;
            for (String sc : schemes) {
                int idx = normalized.indexOf(sc, pos);
                if (idx >= 0 && (best < 0 || idx < best)) {
                    best = idx;
                }
            }
            if (best < 0) {
                break;
            }
            int end = best;
            while (end < normalized.length()) {
                char c = normalized.charAt(end);
                if (c == '"' || c == '\'' || c == ' ' || c == ',' || c == '}' || c == ']' || c == '\\' || c == '\n' || c == '\r') {
                    break;
                }
                end++;
            }
            String candidate = normalized.substring(best, end);
            if (isGameAnyUrl(candidate)) {
                return candidate;
            }
            pos = Math.max(end, best + 1);
        }
        return "";
    }

    private static String findFirstUrl(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String normalized = text.contains("\\/") ? text.replace("\\/", "/") : text;
        String[] schemes = {"https://", "http://", "wss://", "ws://"};
        int best = -1;
        for (String sc : schemes) {
            int idx = normalized.indexOf(sc);
            if (idx >= 0 && (best < 0 || idx < best)) {
                best = idx;
            }
        }
        if (best < 0) {
            return "";
        }
        int end = best;
        while (end < normalized.length()) {
            char c = normalized.charAt(end);
            if (c == '"' || c == '\'' || c == ' ' || c == ',' || c == '}' || c == ']' || c == '\\' || c == '\n' || c == '\r') {
                break;
            }
            end++;
        }
        return normalized.substring(best, end);
    }

    private static String findSocketId(Object[] args) {
        if (args == null) {
            return "";
        }
        for (Object a : args) {
            if (a == null) {
                continue;
            }
            if (a instanceof String) {
                String s = (String) a;
                if (s.length() >= 1 && s.length() <= 64 && !s.startsWith("http") && !s.startsWith("ws") && !s.startsWith("{")) {
                    // 优先继续检查 JSONObject 里的 socketTaskID
                }
            }
            String s = String.valueOf(a);
            if (s.contains("socketTaskID") || s.contains("socketId")) {
                try {
                    JSONObject jo = new JSONObject(s);
                    String id = jo.optString("socketTaskID", jo.optString("socketId", ""));
                    if (!id.isEmpty()) {
                        return id;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return "";
    }

    private static String findSocketIdFromObject(Object obj) {
        try {
            List<String> strs = new ArrayList<>();
            Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
            collectStrings(obj, 1, visited, strs);
            for (String s : strs) {
                if (s.length() > 0 && s.length() <= 64 && ariverSocketUrlMap.containsKey(s)) {
                    return s;
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** 格式化字节载荷：优先按 UTF-8 文本解析；若为二进制/Protobuf，则输出十六进制前缀 + 内嵌可读 ASCII 串 */
    private static String formatPayloadBytes(byte[] raw) {
        if (raw == null || raw.length == 0) {
            return "";
        }
        String text = printableUtf8(raw);
        if (text != null) {
            if (text.startsWith("data=")) {
                try {
                    text = URLDecoder.decode(text.substring(5), "UTF-8");
                } catch (Throwable ignored) {
                }
            }
            return clip(deepPrettyJson(text));
        }
        // 二进制协议帧（如 Protobuf / 加密 WS 帧）：展示长度、前 96 字节 hex、以及内部可读 ASCII 片段
        int hexLen = Math.min(raw.length, 96);
        StringBuilder sb = new StringBuilder();
        sb.append("[bin len=").append(raw.length).append(" hex=");
        final char[] hexChars = "0123456789abcdef".toCharArray();
        for (int i = 0; i < hexLen; i++) {
            int v = raw[i] & 0xFF;
            sb.append(hexChars[v >>> 4]).append(hexChars[v & 0x0F]);
        }
        if (raw.length > hexLen) {
            sb.append("...");
        }
        String ascii = extractPrintableAsciiRuns(raw, 4, 400);
        if (!ascii.isEmpty()) {
            sb.append(" ascii=").append(ascii);
        }
        sb.append("]");
        return sb.toString();
    }

    private static String printableUtf8(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BODY_CAPTURE) {
            return null;
        }
        try {
            String text = new String(bytes, StandardCharsets.UTF_8);
            int len = text.length();
            if (len == 0) {
                return null;
            }
            int printable = 0;
            for (int i = 0; i < len; i++) {
                char ch = text.charAt(i);
                if (ch >= 0x20 || ch == '\n' || ch == '\r' || ch == '\t') {
                    printable++;
                }
            }
            return printable * 10L >= len * 9L ? text : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String extractPrintableAsciiRuns(byte[] raw, int minRun, int maxOut) {
        StringBuilder out = new StringBuilder();
        StringBuilder run = new StringBuilder();
        for (byte b : raw) {
            int c = b & 0xFF;
            if (c >= 0x20 && c <= 0x7E) {
                run.append((char) c);
            } else {
                if (run.length() >= minRun) {
                    if (out.length() > 0) {
                        out.append(" | ");
                    }
                    out.append(run);
                    if (out.length() >= maxOut) {
                        break;
                    }
                }
                run.setLength(0);
            }
        }
        if (run.length() >= minRun && out.length() < maxOut) {
            if (out.length() > 0) {
                out.append(" | ");
            }
            out.append(run);
        }
        return out.length() > maxOut ? out.substring(0, maxOut) + "..." : out.toString();
    }

    private static void collectStrings(Object obj, int depth, Set<Object> visited, List<String> out) {
        if (obj == null || depth < 0 || visited.size() > 96 || out.size() > 64) {
            return;
        }
        if (obj instanceof String) {
            String s = (String) obj;
            if (!s.isEmpty()) {
                out.add(s);
            }
            return;
        }
        Class<?> c = obj.getClass();
        if (c.isPrimitive() || obj instanceof Number || obj instanceof Boolean
                || obj instanceof Character || obj instanceof Enum) {
            return;
        }
        if (c == byte[].class) {
            String formatted = formatPayloadBytes((byte[]) obj);
            if (!formatted.isEmpty()) {
                out.add(formatted);
            }
            return;
        }
        if (c.isArray()) {
            return;
        }
        if (obj instanceof Map) {
            if (!visited.add(obj)) {
                return;
            }
            out.add(String.valueOf(obj));
            return;
        }
        if (obj instanceof Iterable) {
            if (!visited.add(obj)) {
                return;
            }
            for (Object v : (Iterable<?>) obj) {
                collectStrings(v, depth - 1, visited, out);
            }
            return;
        }
        String cn = c.getName();
        if (!(cn.startsWith("com.alipay") || cn.startsWith("com.alibaba"))) {
            return;
        }
        if (!visited.add(obj)) {
            return;
        }
        for (Field f : fieldCache.computeIfAbsent(c, MiniProgramCaptureHook::resolveFields)) {
            try {
                collectStrings(f.get(obj), depth - 1, visited, out);
            } catch (Throwable ignored) {
            }
        }
    }

    private static List<Field> resolveFields(Class<?> clazz) {
        List<Field> list = new ArrayList<>();
        Class<?> cur = clazz;
        int guard = 0;
        while (cur != null && cur != Object.class && guard++ < 5) {
            for (Field f : cur.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                Class<?> t = f.getType();
                if (t == String.class || t == byte[].class || Map.class.isAssignableFrom(t)
                        || t.getName().contains("JSONObject") || t.getName().startsWith("com.alipay")
                        || t.getName().startsWith("com.alibaba")) {
                    try {
                        f.setAccessible(true);
                        list.add(f);
                    } catch (Throwable ignored) {
                    }
                }
            }
            cur = cur.getSuperclass();
        }
        return list;
    }

    private static String deepPrettyJson(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        try {
            Object parsed;
            if (s.startsWith("{")) {
                parsed = deepParseJson(new JSONObject(s));
            } else if (s.startsWith("[")) {
                parsed = deepParseJson(new JSONArray(s));
            } else {
                return raw.replaceAll("\\r?\\n", " ");
            }
            String out = (parsed instanceof JSONObject)
                    ? ((JSONObject) parsed).toString()
                    : ((JSONArray) parsed).toString();
            return out.replaceAll("\\r?\\n", " ");
        } catch (Throwable ignored) {
            return raw.replaceAll("\\r?\\n", " ");
        }
    }

    private static Object deepParseJson(Object value) {
        try {
            if (value instanceof JSONObject) {
                JSONObject obj = (JSONObject) value;
                JSONObject out = new JSONObject();
                JSONArray names = obj.names();
                if (names != null) {
                    for (int i = 0; i < names.length(); i++) {
                        String key = names.optString(i);
                        out.put(key, deepParseJson(obj.opt(key)));
                    }
                }
                return out;
            }
            if (value instanceof JSONArray) {
                JSONArray arr = (JSONArray) value;
                JSONArray out = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    out.put(deepParseJson(arr.opt(i)));
                }
                return out;
            }
            if (value instanceof String) {
                String str = ((String) value).trim();
                boolean jsonObj = str.startsWith("{") && str.endsWith("}");
                boolean jsonArr = str.startsWith("[") && str.endsWith("]");
                if (jsonObj || jsonArr) {
                    return jsonObj ? deepParseJson(new JSONObject(str)) : deepParseJson(new JSONArray(str));
                }
            }
        } catch (Throwable ignored) {
        }
        return value;
    }

    private static String clip(String s) {
        if (s != null && s.length() > MAX_LOG_LEN) {
            return s.substring(0, MAX_LOG_LEN) + "...(truncated)";
        }
        return s == null ? "" : s;
    }
}
