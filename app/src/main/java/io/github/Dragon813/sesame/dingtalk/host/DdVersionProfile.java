package io.github.Dragon813.sesame.dingtalk.host;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;

import de.robv.android.xposed.XposedHelpers;

import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;

/**
 * 钉钉版本适配表。
 *
 * <p>短混淆名(r99/jgb/g3e/hde)只作为首选提示, 9.0.17 起发送类改为具名工具类
 * {@link #GROUP_TOPIC_UTILS}。真正能否贴贴由 {@link #resolveSender(ClassLoader)}
 * 按方法签名在宿主里探测决定: 先验证首选类, 再试已知候选, 最后先定位
 * TextEmotionObject/TopicInteractionObject 所在的 dex, 在该 dex 的短混淆类和
 * dingtalkim.topic 具名类里按方法特征查找。
 * 这样 8.0/8.1、9.0.x 等未逐个验证的构建不会因为类名变化而整段失效。</p>
 */
public class DdVersionProfile {

    private static final String MESSAGE_CLASS = "com.alibaba.wukong.im.Message";

    /** 9.0.17+ 的贴贴发送类(带包名的工具类) */
    private static final String GROUP_TOPIC_UTILS =
            "com.alibaba.android.dingtalkim.topic.GroupTopicUtils";

    /** 已知发送类提示: 7.6.55 / 8.2.0 / 9.0.5 / 9.0.10 / 9.0.17+ */
    private static final String[] KNOWN_SENDER_CLASSES = {
            "r99", "jgb", "g3e", "hde", GROUP_TOPIC_UTILS
    };

    private static final String TEXT_EMOTION_CLASS =
            "com.alibaba.android.dingtalkim.topic.object.TextEmotionObject";

    /** 与 TextEmotionObject 同 dex, 用于快速定位贴贴发送类所在 dex */
    private static final String TOPIC_CLASS =
            "com.alibaba.android.dingtalkim.topic.object.TopicInteractionObject";

    /** 贴贴发送类(默认包混淆短名, resolve 后会被替换为真实类名) */
    public volatile String senderClass;

    /** 发送方法: (Message, TextEmotionObject, boolean, Map, ApiEventListener) */
    public volatile String sendWithMap;

    /** 发送方法: (Message, TextEmotionObject, ApiEventListener) */
    public volatile String sendSimple;

    /** 发送方法: (Message, TextEmotionObject, boolean, ApiEventListener) */
    public volatile String sendWithBool;

    /** 查询消息已贴表情 ID 集合的方法名(兼容旧调用, resolve 后取第一个) */
    public volatile String emotionList;

    /** resolve 后探测到的全部“已贴表情列表”方法, 调用时取并集 */
    public final List<String> emotionListMethods = new ArrayList<>();

    /** 7.6.55 可通过 xmd 门面取 MessageCache, 其余版本走公共 API */
    public final boolean useXmdFacade;

    /** 是否达到支持下限 7.6.20 */
    public final boolean supported;

    /** 当前宿主是否已成功解析贴贴发送类 */
    public volatile boolean emotionSupported;

    /** 原始版本号 */
    public final String versionName;

    /** 候选类(首选项/已知候选)是否已探测 */
    private volatile boolean candidateResolved;

    /** 是否已做过 dex 特征扫描(仅任务线程允许) */
    private volatile boolean deepScanned;

    private DdVersionProfile(String versionName, String senderClass, String sendWithMap,
                             String sendSimple, String sendWithBool, String emotionList,
                             boolean useXmdFacade, boolean supported) {
        this.versionName = versionName;
        this.senderClass = senderClass;
        this.sendWithMap = sendWithMap;
        this.sendSimple = sendSimple;
        this.sendWithBool = sendWithBool;
        this.emotionList = emotionList;
        this.useXmdFacade = useXmdFacade;
        this.supported = supported;
        // 贴贴是否可用要等宿主里实际探测到发送方法后才能确定
        this.emotionSupported = false;
    }

    public static DdVersionProfile of(String versionName) {
        int major = major(versionName);
        int minor = minor(versionName);
        int patch = patch(versionName);
        if (major > 9 || (major == 9)) {
            // 9.0.17 起发送类为具名工具类 GroupTopicUtils；9.0.5 为 g3e，
            // 9.0.10 为 hde，其余 9.x 先按 g3e 提示，失败后按方法解析。
            if (major == 9 && (minor > 0 || patch >= 17)) {
                return new DdVersionProfile(versionName, GROUP_TOPIC_UTILS,
                        "H", "E", "M", "k", false, true);
            }
            String sender = (major == 9 && minor == 0 && patch >= 10) ? "hde" : "g3e";
            return new DdVersionProfile(versionName, sender, "G", "E", "K", "l", false, true);
        }
        if (major == 8) {
            // 8.2.0: k(Message) 为合并本地/撤回的已贴表情列表
            return new DdVersionProfile(versionName, "jgb", "F", "D", "J", "k", false, true);
        }
        // 7.6.20 起方法形态与核心符号一致；7.6.20 以下未验证，停用。
        boolean supported = major == 7
                && (minor > 6 || (minor == 6 && patch >= 20));
        return new DdVersionProfile(versionName, "r99", "D", "B", "H", "j", supported, supported);
    }

    /**
     * 只验证首选类和三个已知候选, 很轻, 可在任意线程调用。
     *
     * @return 当前宿主是否支持贴贴
     */
    public boolean resolveSender(ClassLoader loader) {
        return resolveSender(loader, false);
    }

    /**
     * 解析真正的贴贴发送类和方法名。
     *
     * @param deepScan 为 true 时, 候选都不命中会在 dex 类名里按方法特征扫描,
     *                 耗时较长, 只应在任务线程调用
     * @return 当前宿主是否支持贴贴
     */
    public boolean resolveSender(ClassLoader loader, boolean deepScan) {
        if (!supported || loader == null) {
            emotionSupported = false;
            return false;
        }
        if (emotionSupported) {
            return true;
        }
        boolean needScan = false;
        synchronized (this) {
            if (emotionSupported) {
                return true;
            }
            if (!candidateResolved) {
                candidateResolved = true;
                SenderInfo info = inspect(loader, senderClass);
                if (info == null) {
                    // 首选类未命中: 依次尝试已分析过的发送类
                    for (String name : KNOWN_SENDER_CLASSES) {
                        if (name.equals(senderClass)) {
                            continue;
                        }
                        info = inspect(loader, name);
                        if (info != null) {
                            senderClass = name;
                            break;
                        }
                    }
                }
                if (info != null) {
                    adopt(info);
                    emotionSupported = true;
                    DdRuntime.log("启动", "贴贴发送类解析成功: " + senderClass
                            + " 方法=" + sendWithMap + "/" + sendSimple + "/" + sendWithBool
                            + " 已贴列表=" + emotionListMethods);
                }
            }
            if (emotionSupported) {
                return true;
            }
            if (deepScan && !deepScanned) {
                deepScanned = true;
                needScan = true;
            }
        }
        if (!needScan) {
            return false;
        }
        // dex 扫描耗时较长, 放到锁外执行, 避免阻塞主线程的轻量查询
        SenderInfo info = scan(loader);
        synchronized (this) {
            if (info != null && !emotionSupported) {
                adopt(info);
                emotionSupported = true;
                DdRuntime.log("启动", "贴贴发送类解析成功(特征扫描): " + senderClass
                        + " 方法=" + sendWithMap + "/" + sendSimple + "/" + sendWithBool
                        + " 已贴列表=" + emotionListMethods);
            } else if (info == null) {
                DdRuntime.log("启动", "贴贴发送类解析失败: 当前钉钉版本=" + versionName
                        + " 未找到 (Message,TextEmotionObject,...) 发送方法, 贴贴将跳过");
            }
            return emotionSupported;
        }
    }

    private void adopt(SenderInfo info) {
        sendWithMap = info.sendWithMap;
        sendSimple = info.sendSimple;
        sendWithBool = info.sendWithBool;
        emotionListMethods.clear();
        emotionListMethods.addAll(info.emotionLists);
        if (!info.emotionLists.isEmpty()) {
            emotionList = info.emotionLists.get(0);
        }
    }

    private static SenderInfo inspect(ClassLoader loader, String className) {
        return inspect(loader, className, load(loader, MESSAGE_CLASS), load(loader, TEXT_EMOTION_CLASS));
    }

    private static SenderInfo inspect(ClassLoader loader, String className,
                                      Class<?> messageType, Class<?> emotionType) {
        if (className == null || className.isEmpty()) {
            return null;
        }
        if (messageType == null || emotionType == null) {
            return null;
        }
        Class<?> sender;
        try {
            sender = XposedHelpers.findClassIfExists(className, loader);
        } catch (Throwable t) {
            return null;
        }
        if (sender == null) {
            return null;
        }
        SenderInfo info = new SenderInfo();
        Method[] methods;
        try {
            methods = sender.getDeclaredMethods();
        } catch (Throwable t) {
            return null;
        }
        for (Method method : methods) {
            try {
                if (!Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                if (params.length == 5
                        && isType(params[0], messageType)
                        && isType(params[1], emotionType)
                        && params[2] == boolean.class
                        && Map.class.isAssignableFrom(params[3])
                        && !params[4].isPrimitive()) {
                    if (info.sendWithMap == null) {
                        info.sendWithMap = method.getName();
                    }
                } else if (params.length == 3
                        && isType(params[0], messageType)
                        && isType(params[1], emotionType)
                        && !params[2].isPrimitive()) {
                    if (info.sendSimple == null) {
                        info.sendSimple = method.getName();
                    }
                } else if (params.length == 4
                        && isType(params[0], messageType)
                        && isType(params[1], emotionType)
                        && params[2] == boolean.class
                        && !params[3].isPrimitive()) {
                    if (info.sendWithBool == null) {
                        info.sendWithBool = method.getName();
                    }
                } else if (params.length == 1
                        && isType(params[0], messageType)
                        && Collection.class.isAssignableFrom(method.getReturnType())) {
                    if (!info.emotionLists.contains(method.getName())) {
                        info.emotionLists.add(method.getName());
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        // 同时具备 Map 版和简单版, 才认为是贴贴发送类, 降低误判
        if (info.sendWithMap == null || (info.sendSimple == null && info.sendWithBool == null)) {
            return null;
        }
        return info;
    }

    /** dex 扫描候选: 短混淆名, 或 9.0.17+ 的 dingtalkim.topic 具名工具类。 */
    private static boolean isSenderCandidateName(String name) {
        if (isObfuscatedName(name)) {
            return true;
        }
        return name.startsWith("com.alibaba.android.dingtalkim.topic.");
    }

    private static boolean isObfuscatedName(String name) {
        // 7.x/8.x 发送类均为默认包短混淆名(r99/jgb/g3e), 跳过其它有包名的普通类
        if (name.isEmpty() || name.length() > 6 || name.indexOf('.') >= 0) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!(c >= 'a' && c <= 'z') && !(c >= '0' && c <= '9')) {
                return false;
            }
        }
        return true;
    }

    private static boolean isType(Class<?> param, Class<?> expected) {
        if (param == null || expected == null) {
            return false;
        }
        if (param == expected || param.getName().equals(expected.getName())) {
            return true;
        }
        // 兼容宿主把参数声明成 MessageImpl / TextEmotionObject 子类的情况
        return param != Object.class && !param.isPrimitive()
                && (param.isAssignableFrom(expected) || expected.isAssignableFrom(param));
    }

    private static Class<?> load(ClassLoader loader, String name) {
        try {
            return XposedHelpers.findClassIfExists(name, loader);
        } catch (Throwable t) {
            return null;
        }
    }

    private static SenderInfo scan(ClassLoader loader) {
        List<Object> dexFiles = dexFiles(loader);
        if (dexFiles.isEmpty()) {
            DdRuntime.log("启动", "贴贴发送类扫描失败: 无法枚举宿主 dex");
            return null;
        }
        Class<?> messageType = load(loader, MESSAGE_CLASS);
        Class<?> emotionType = load(loader, TEXT_EMOTION_CLASS);
        if (messageType == null || emotionType == null) {
            DdRuntime.log("启动", "贴贴发送类扫描失败: Message=" + messageType
                    + " TextEmotionObject=" + emotionType);
            return null;
        }
        // 钉钉类总量可达 27 万, 逐个反射加载无法在有限时间内完成。
        // TextEmotionObject/TopicInteractionObject 与发送类在同一个 dex, 先只扫这个 dex。
        List<List<String>> anchorDexes = new ArrayList<>();
        List<Object> otherDexes = new ArrayList<>();
        for (Object dexFile : dexFiles) {
            List<String> names = classNames(dexFile, false);
            if (names.contains(TEXT_EMOTION_CLASS) || names.contains(TOPIC_CLASS)) {
                anchorDexes.add(classNames(dexFile, true));
            } else {
                otherDexes.add(dexFile);
            }
        }
        long deadline = System.currentTimeMillis() + 30000L;
        DdRuntime.log("启动", "贴贴发送类扫描: dex=" + dexFiles.size()
                + " 锚点dex=" + anchorDexes.size() + " 其他dex=" + otherDexes.size());
        SenderInfo info = scanNames(loader, anchorDexes, messageType, emotionType, deadline, "锚点dex");
        if (info != null) {
            return info;
        }
        // 锚点 dex 里没有时, 再用剩余时间扫其他 dex, 避免个别版本拆分 dex
        long fallbackDeadline = System.currentTimeMillis() + 15000L;
        for (Object dexFile : otherDexes) {
            if (System.currentTimeMillis() > fallbackDeadline) {
                break;
            }
            List<List<String>> single = new ArrayList<>();
            single.add(classNames(dexFile, true));
            info = scanNames(loader, single, messageType, emotionType, fallbackDeadline, "其他dex");
            if (info != null) {
                return info;
            }
        }
        DdRuntime.log("启动", "贴贴发送类特征扫描结束, 未找到发送类 (dex 数=" + dexFiles.size() + ")");
        return null;
    }

    private static SenderInfo scanNames(ClassLoader loader, List<List<String>> dexNames,
                                        Class<?> messageType, Class<?> emotionType,
                                        long deadline, String tag) {
        int scanned = 0;
        int total = 0;
        for (List<String> names : dexNames) {
            total += names.size();
        }
        for (List<String> names : dexNames) {
            for (String name : names) {
                if (System.currentTimeMillis() > deadline) {
                    DdRuntime.log("启动", "贴贴发送类特征扫描超时(" + tag + "), 已扫描 "
                            + scanned + "/" + total + " 类");
                    return null;
                }
                if (!isSenderCandidateName(name)) {
                    continue;
                }
                scanned++;
                SenderInfo info = inspect(loader, name, messageType, emotionType);
                if (info != null) {
                    DdRuntime.log("启动", "贴贴发送类特征扫描命中 " + name + " (" + tag
                            + ", 已扫描 " + scanned + "/" + total + " 类)");
                    return info;
                }
            }
        }
        DdRuntime.log("启动", "贴贴发送类特征扫描结束(" + tag + "), 已扫描 "
                + scanned + "/" + total + " 类");
        return null;
    }

    /**
     * 枚举宿主 classLoader 中的 DexFile 对象。
     */
    private static List<Object> dexFiles(ClassLoader loader) {
        List<Object> result = new ArrayList<>();
        try {
            Class<?> base = Class.forName("dalvik.system.BaseDexClassLoader", false, loader);
            Field pathListField = base.getDeclaredField("pathList");
            pathListField.setAccessible(true);
            Object pathList = pathListField.get(loader);
            if (pathList == null) {
                return result;
            }
            Field elementsField = pathList.getClass().getDeclaredField("dexElements");
            elementsField.setAccessible(true);
            Object[] elements = (Object[]) elementsField.get(pathList);
            if (elements == null) {
                return result;
            }
            for (Object element : elements) {
                if (element == null) {
                    continue;
                }
                try {
                    Field dexFileField = element.getClass().getDeclaredField("dexFile");
                    dexFileField.setAccessible(true);
                    Object dexFile = dexFileField.get(element);
                    if (dexFile != null) {
                        result.add(dexFile);
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            DdRuntime.log("启动", "枚举钉钉 dex 失败: " + t);
        }
        return result;
    }

    /**
     * 读取单个 dex 的类名。onlyTopLevel 为 true 时只保留无 $ 的顶层类并优先短混淆名。
     */
    private static List<String> classNames(Object dexFile, boolean onlyTopLevel) {
        List<String> names = new ArrayList<>();
        try {
            Method entries = dexFile.getClass().getMethod("entries");
            entries.setAccessible(true);
            Enumeration<?> enumeration = (Enumeration<?>) entries.invoke(dexFile);
            while (enumeration.hasMoreElements()) {
                Object value = enumeration.nextElement();
                if (value == null) {
                    continue;
                }
                String name = String.valueOf(value);
                if (name.length() > 2 && name.charAt(0) == 'L'
                        && name.charAt(name.length() - 1) == ';') {
                    name = name.substring(1, name.length() - 1);
                }
                if (name.isEmpty()) {
                    continue;
                }
                if (onlyTopLevel && name.indexOf('$') >= 0) {
                    continue;
                }
                names.add(name);
            }
        } catch (Throwable t) {
            DdRuntime.log("启动", "读取dex类名失败: " + t);
        }
        if (onlyTopLevel) {
            Collections.sort(names, new Comparator<String>() {
                @Override
                public int compare(String left, String right) {
                    boolean leftPlain = left.indexOf('.') < 0;
                    boolean rightPlain = right.indexOf('.') < 0;
                    if (leftPlain != rightPlain) {
                        return leftPlain ? -1 : 1;
                    }
                    return Integer.compare(left.length(), right.length());
                }
            });
        }
        return names;
    }

    private static final class SenderInfo {
        String sendWithMap;
        String sendSimple;
        String sendWithBool;
        final List<String> emotionLists = new ArrayList<>();
    }

    private static int major(String versionName) {
        try {
            return Integer.parseInt(versionName.split("\\.")[0]);
        } catch (Throwable t) {
            return 7;
        }
    }

    private static int minor(String versionName) {
        try {
            return Integer.parseInt(versionName.split("\\.")[1]);
        } catch (Throwable t) {
            return 6;
        }
    }

    private static int patch(String versionName) {
        try {
            return Integer.parseInt(versionName.split("\\.")[2]);
        } catch (Throwable t) {
            return 0;
        }
    }
}
