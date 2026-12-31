package io.github.Dragon813.sesame.dingtalk.entry;

import android.content.BroadcastReceiver;

import java.lang.reflect.Method;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;

/**
 * 保活第三道防线: 在宿主进程内伪装“前台/用户可感知”状态。
 *
 * <p>与 {@code KeepAliveHelper} 的跨应用互保互补: 互保负责“对方被清理后拉起”,
 * 本类负责“让宿主自己不被判定为后台/可回收”。两个目标都按类是否存在做版本判断,
 * 任一版本里类名或方法形态变化时只跳过对应项, 不影响启动与原有逻辑:</p>
 * <ol>
 *     <li>{@code AppUtil.isAppBackgroundCompat} 固定返回 false（不在后台）、
 *         {@code AppUtil.isUserPerceived} 固定返回 true（用户可感知）；</li>
 *     <li>{@code DDProcessRebootReceiver.b} 满足条件时不再执行原逻辑, 避免进程被重启判定打断。</li>
 * </ol>
 */
public final class DdKeepAliveHook {

    private static final String TAG = "保活";

    /** 宿主判断“是否后台/用户是否可感知”的工具类 */
    private static final String APP_UTIL_CLASS = "com.alibaba.doraemon.utils.AppUtil";

    /** 进程重启判定接收器, 混淆方法 b 决定是否重启/结束进程 */
    private static final String REBOOT_RECEIVER_CLASS =
            "com.alibaba.android.dingtalkbase.service.DDProcessRebootReceiver";

    private static final String REBOOT_METHOD = "b";

    private static volatile boolean installed;

    private static volatile String summary = "未挂载";

    /** 重启拦截只在第一次命中时记一行, 避免频繁刷日志 */
    private static volatile boolean rebootIntercepted;

    private DdKeepAliveHook() {
    }

    /**
     * 挂载第三道防线, 返回给自检用的结果摘要。
     */
    public static synchronized String install(ClassLoader loader) {
        if (installed) {
            return summary;
        }
        if (loader == null) {
            summary = "无 ClassLoader";
            return summary;
        }
        installed = true;
        int appUtil = hookAppUtil(loader);
        int reboot = hookRebootReceiver(loader);
        summary = "前台伪装 " + appUtil + "/2 重启拦截 " + reboot + "/1";
        DdRuntime.log(TAG, "第三道防线: " + summary);
        return summary;
    }

    public static String summary() {
        return summary;
    }

    private static int hookAppUtil(ClassLoader loader) {
        Class<?> clazz = findClass(loader, APP_UTIL_CLASS);
        if (clazz == null) {
            DdRuntime.log(TAG, APP_UTIL_CLASS + " 不存在, 跳过前台伪装");
            return 0;
        }
        int hit = 0;
        if (hookBooleanMethod(clazz, "isAppBackgroundCompat", Boolean.FALSE) > 0) {
            hit++;
        }
        if (hookBooleanMethod(clazz, "isUserPerceived", Boolean.TRUE) > 0) {
            hit++;
        }
        return hit;
    }

    /**
     * 把指定名字的 boolean 方法固定为给定返回值; 同名重载全部挂载。
     */
    private static int hookBooleanMethod(Class<?> clazz, String methodName, Boolean result) {
        int count = 0;
        for (Method method : clazz.getDeclaredMethods()) {
            if (!methodName.equals(method.getName()) || method.getReturnType() != boolean.class) {
                continue;
            }
            try {
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        param.setResult(result);
                    }
                });
                count++;
            } catch (Throwable t) {
                DdRuntime.log(TAG, "挂载 " + clazz.getSimpleName() + "." + methodName + " 失败: " + t);
            }
        }
        return count;
    }

    private static int hookRebootReceiver(ClassLoader loader) {
        Class<?> clazz = findClass(loader, REBOOT_RECEIVER_CLASS);
        if (clazz == null) {
            DdRuntime.log(TAG, REBOOT_RECEIVER_CLASS + " 不存在, 跳过重启拦截");
            return 0;
        }
        if (!BroadcastReceiver.class.isAssignableFrom(clazz)) {
            DdRuntime.log(TAG, REBOOT_RECEIVER_CLASS + " 不是广播接收器, 跳过重启拦截");
            return 0;
        }
        int count = 0;
        for (Method method : clazz.getDeclaredMethods()) {
            if (!REBOOT_METHOD.equals(method.getName())) {
                continue;
            }
            try {
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        param.setResult(defaultValue(method.getReturnType()));
                        if (!rebootIntercepted) {
                            rebootIntercepted = true;
                            DdRuntime.log(TAG, "已拦截进程重启判定 " + method.getName()
                                    + signature(method));
                        }
                    }
                });
                count++;
                DdRuntime.log(TAG, "已挂载重启拦截 " + method.getName() + signature(method));
            } catch (Throwable t) {
                DdRuntime.log(TAG, "挂载 " + REBOOT_RECEIVER_CLASS + "." + REBOOT_METHOD + " 失败: " + t);
            }
        }
        if (count == 0) {
            DdRuntime.log(TAG, REBOOT_RECEIVER_CLASS + " 无 " + REBOOT_METHOD + " 方法, 跳过重启拦截");
        }
        return count > 0 ? 1 : 0;
    }

    /** 跳过原方法时按返回类型给一个安全的默认值。 */
    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) {
            return Boolean.FALSE;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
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
        if (type == float.class) {
            return 0f;
        }
        if (type == double.class) {
            return 0d;
        }
        return null;
    }

    /** 方法签名, 便于在运行日志里核对命中的是哪个重载。 */
    private static String signature(Method method) {
        StringBuilder text = new StringBuilder("(");
        Class<?>[] params = method.getParameterTypes();
        for (int i = 0; i < params.length; i++) {
            if (i > 0) {
                text.append(',');
            }
            text.append(params[i].getSimpleName());
        }
        return text.append(')').toString();
    }

    private static Class<?> findClass(ClassLoader loader, String name) {
        try {
            return XposedHelpers.findClassIfExists(name, loader);
        } catch (Throwable t) {
            return null;
        }
    }
}
