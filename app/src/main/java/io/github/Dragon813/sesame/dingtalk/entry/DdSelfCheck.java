package io.github.Dragon813.sesame.dingtalk.entry;

import java.lang.reflect.Method;

import de.robv.android.xposed.XposedHelpers;

import io.github.Dragon813.sesame.dingtalk.host.DdVersionProfile;
import io.github.Dragon813.sesame.dingtalk.log.DdRecord;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.dingtalk.task.DdLwpClient;

/**
 * 版本适配自检。
 *
 * <p>进程启动时把“版本 / 贴贴发送类 / 发消息路径 / LWP 通道 / 保活 Hook”这几条关键链路的
 * 命中或降级情况汇总成一条记录日志。换钉钉版本后先看这一条, 就能判断是哪一段没适配,
 * 不需要重复抓包:</p>
 * <ul>
 *     <li>贴贴: 候选类是否已解析出发送方法, 未命中说明要等任务内按方法特征扫描;</li>
 *     <li>发消息: 主路径(Message.sendTo) / 备用路径(MessageService) / 缺失;</li>
 *     <li>LWP: {@code Plugin.success} 关联 Hook 是否挂上、{@code Request.requestLwp} 是否在;</li>
 *     <li>保活: 前台伪装与重启拦截各命中几项, 类不存在时为 0。</li>
 * </ul>
 */
public final class DdSelfCheck {

    private static final String MESSAGE_CLASS = "com.alibaba.wukong.im.Message";
    private static final String IM_ENGINE_CLASS = "com.alibaba.wukong.im.IMEngine";
    private static final String MESSAGE_BUILDER_CLASS = "com.alibaba.wukong.im.MessageBuilder";
    private static final String BUILDER_PARAM_CLASS = "com.alibaba.wukong.im.message.MessageBuilderParam";
    private static final String MESSAGE_SERVICE_CLASS = "com.alibaba.wukong.im.MessageService";
    private static final String CONVERSATION_HELPER_CLASS = "com.alibaba.wukong.im.conversation.a";
    private static final String CALLBACK_CLASS = "com.alibaba.wukong.Callback";
    private static final String CALLBACK_IM_CLASS = "com.alibaba.wukong.im.Callback";
    private static final String REQUEST_CLASS = "com.alibaba.lightapp.runtime.plugin.internal.Request";

    private DdSelfCheck() {
    }

    /**
     * 输出一条版本自检记录(同时进运行日志)。
     */
    public static void report(ClassLoader loader, DdVersionProfile profile, DdLwpClient lwp,
                              String versionName, int versionCode) {
        try {
            StringBuilder text = new StringBuilder();
            text.append("版本=").append(versionName).append('(').append(versionCode).append(')')
                    .append(" 下限=").append(profile != null && profile.supported ? "满足" : "不满足");
            text.append(" ｜贴贴=").append(emotion(profile));
            text.append(" ｜发消息=").append(sendPath(loader));
            // 日榜与查询余额都走 requestLwp, 通道状态一致, 合并成一段展示
            text.append(" ｜日榜/余额=").append(lwp != null && lwp.isHooked() ? "已挂" : "未挂");
            text.append(hasMethod(load(loader, REQUEST_CLASS), "requestLwp") ? "/接口在" : "/接口缺失");
            text.append(" ｜保活=").append(DdKeepAliveHook.summary());
            DdRecord.record("版本自检", text.toString());
        } catch (Throwable t) {
            DdRuntime.logThrowable("启动", t);
        }
    }

    private static String emotion(DdVersionProfile profile) {
        if (profile == null) {
            return "无适配表";
        }
        if (!profile.emotionSupported) {
            return "候选未命中(任务内特征扫描)";
        }
        return profile.senderClass + " " + profile.sendWithMap + "/" + profile.sendSimple
                + "/" + profile.sendWithBool + " 已贴=" + profile.emotionListMethods.size();
    }

    /**
     * 发消息路径: 与 {@code DdHostAdapter.sendText} 的两条实现对齐。
     */
    private static String sendPath(ClassLoader loader) {
        boolean engine = load(loader, IM_ENGINE_CLASS) != null;
        boolean builder = load(loader, MESSAGE_BUILDER_CLASS) != null;
        boolean param = load(loader, BUILDER_PARAM_CLASS) != null;
        boolean callback = load(loader, CALLBACK_CLASS) != null || load(loader, CALLBACK_IM_CLASS) != null;
        boolean conversation = load(loader, CONVERSATION_HELPER_CLASS) != null;
        boolean sendTo = hasMethod(load(loader, MESSAGE_CLASS), "sendTo");
        if (engine && builder && param && callback && conversation && sendTo) {
            return "主路径";
        }
        if (engine && builder && param && load(loader, MESSAGE_SERVICE_CLASS) != null) {
            return "备用路径";
        }
        return "缺失";
    }

    private static boolean hasMethod(Class<?> clazz, String methodName) {
        if (clazz == null) {
            return false;
        }
        try {
            for (Method method : clazz.getDeclaredMethods()) {
                if (methodName.equals(method.getName())) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static Class<?> load(ClassLoader loader, String name) {
        try {
            return XposedHelpers.findClassIfExists(name, loader);
        } catch (Throwable t) {
            return null;
        }
    }
}
