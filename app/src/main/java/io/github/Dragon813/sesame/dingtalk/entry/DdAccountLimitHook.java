package io.github.Dragon813.sesame.dingtalk.entry;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.dingtalk.account.DdAccountSwitchConfig;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.util.Log;

/**
 * 解除钉钉 10 账号登录限制。
 *
 * <p>基于钉钉 9.0.10 dex 反汇编定位的两处客户端硬编码限制：
 * 1) {@code com.alibaba.android.user.login.change.a.j()} 硬编码 limit=10 调用
 *    {@code LoginRecordDataSource.getRecordsByGroupId(groupId, 10)}（实现类 {@code gvh}）；
 * 2) {@code SwitchRecyclerAdapter.t()} 中判断列表数 {@code g() < 10} 才显示「添加/登录其他账号」按钮，
 *    满 10 个时移除添加按钮并显示超限提示。
 *
 * <p>本 Hook 将本地查询 limit 放大到 {@link #EXPANDED_LIMIT}，并在 {@code SwitchRecyclerAdapter.t()}
 * 执行期间让 {@code g()} 临时返回 0，以保留原生添加账号入口。</p>
 */
public final class DdAccountLimitHook {

    private static final String TAG = "账号上限";
    private static final int EXPANDED_LIMIT = 100;

    private static final String PRESENTER_CLASS = "com.alibaba.android.user.login.change.a";
    private static final String ADAPTER_CLASS = "com.alibaba.android.user.login.change.view.SwitchRecyclerAdapter";
    private static final String BASE_ADAPTER_CLASS = "com.alibaba.android.user.contact.adapters.AbsRecyclerAdapterWithHeaderAndFooter";
    private static final String DATA_SOURCE_INTERFACE = "com.alibaba.android.user.datasource.LoginRecordDataSource";
    private static final String KNOWN_DATA_SOURCE_IMPL = "gvh";

    private static final ThreadLocal<Boolean> IN_FOOTER_REFRESH = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    private static final Set<String> HOOKED_DATA_SOURCES = ConcurrentHashMap.newKeySet();

    private static volatile boolean installed;
    private static ClassLoader classLoader;

    private DdAccountLimitHook() {
    }

    public static synchronized void install(ClassLoader loader) {
        if (installed || loader == null) {
            return;
        }
        installed = true;
        classLoader = loader;
        hookDataSourceClass(KNOWN_DATA_SOURCE_IMPL);
        hookPresenterDiscovery();
        hookAdapterFooter();
    }

    /**
     * 通过切号控制器字段动态发现 LoginRecordDataSource 实现类，兼容后续版本混淆类名变化。
     *
     * <p>j() 是账号页的主路径；getViewModels() 作为兜底，避免部分页面不调用 j()
     * 时错过 data source 挂载。</p>
     */
    private static void hookPresenterDiscovery() {
        Class<?> presenterClass = XposedHelpers.findClassIfExists(PRESENTER_CLASS, classLoader);
        if (presenterClass == null) {
            return;
        }
        hookPresenterMethod(presenterClass, "j");
        hookPresenterMethod(presenterClass, "getViewModels");
    }

    private static void hookPresenterMethod(Class<?> presenterClass, String methodName) {
        try {
            XposedHelpers.findAndHookMethod(presenterClass, methodName, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    discoverDataSourceFromPresenter(param.thisObject, methodName);
                }
            });
        } catch (Throwable t) {
            DdRuntime.log(TAG, "挂载 presenter." + methodName + " 探测失败: " + t);
        }
    }

    private static void discoverDataSourceFromPresenter(Object presenter, String source) {
        if (presenter == null) {
            return;
        }
        try {
            Class<?> dsInterface = XposedHelpers.findClassIfExists(DATA_SOURCE_INTERFACE, classLoader);
            for (Field field : presenter.getClass().getDeclaredFields()) {
                field.setAccessible(true);
                Object val = field.get(presenter);
                if (val == null) {
                    continue;
                }
                if ((dsInterface != null && dsInterface.isInstance(val))
                        || hasGetRecordsByGroupId(val.getClass())) {
                    String className = val.getClass().getName();
                    if (!HOOKED_DATA_SOURCES.contains(className)) {
                        DdRuntime.log(TAG, "presenter 字段发现 data source (" + source + "): " + className);
                    }
                    hookDataSourceClass(className);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean hasGetRecordsByGroupId(Class<?> clazz) {
        try {
            clazz.getDeclaredMethod("getRecordsByGroupId", String.class, int.class);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void hookDataSourceClass(String className) {
        if (className == null || className.isEmpty() || !HOOKED_DATA_SOURCES.add(className)) {
            return;
        }
        Class<?> dsClass = XposedHelpers.findClassIfExists(className, classLoader);
        if (dsClass == null) {
            return;
        }
        try {
            Method target = dsClass.getDeclaredMethod("getRecordsByGroupId", String.class, int.class);
            XposedBridge.hookMethod(target, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!DdAccountSwitchConfig.isUnlockAccountLimitEnabled()) {
                        return;
                    }
                    if (param.args != null && param.args.length > 1 && param.args[1] instanceof Integer) {
                        int limit = (Integer) param.args[1];
                        if (limit > 0 && limit < EXPANDED_LIMIT) {
                            param.args[1] = EXPANDED_LIMIT;
                            DdRuntime.log(TAG, "已放宽本地账号查询上限: " + limit + " -> " + EXPANDED_LIMIT);
                        }
                    }
                }
            });
            DdRuntime.log(TAG, "已挂载账号查询上限解除 Hook: " + className);
        } catch (Throwable t) {
            DdRuntime.log(TAG, "挂载 " + className + ".getRecordsByGroupId 失败: " + t);
        }
    }

    /** 保留 SwitchAccountActivity 底部「添加/登录其他账号」入口。 */
    private static void hookAdapterFooter() {
        Class<?> adapterClass = XposedHelpers.findClassIfExists(ADAPTER_CLASS, classLoader);
        Class<?> baseClass = XposedHelpers.findClassIfExists(BASE_ADAPTER_CLASS, classLoader);
        if (adapterClass == null || baseClass == null) {
            DdRuntime.log(TAG, "未找到 SwitchRecyclerAdapter 或基类，跳过添加入口 Hook");
            return;
        }
        try {
            XposedHelpers.findAndHookMethod(adapterClass, "t", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (DdAccountSwitchConfig.isUnlockAccountLimitEnabled()) {
                        IN_FOOTER_REFRESH.set(Boolean.TRUE);
                    }
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    IN_FOOTER_REFRESH.set(Boolean.FALSE);
                }
            });
            XposedHelpers.findAndHookMethod(baseClass, "g", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(IN_FOOTER_REFRESH.get())
                            && adapterClass.isInstance(param.thisObject)
                            && DdAccountSwitchConfig.isUnlockAccountLimitEnabled()) {
                        param.setResult(0);
                    }
                }
            });
            DdRuntime.log(TAG, "已挂载切号页添加账号入口限制解除 Hook");
        } catch (Throwable t) {
            Log.printStackTrace(t);
            DdRuntime.log(TAG, "挂载 SwitchRecyclerAdapter 失败: " + t);
        }
    }
}
