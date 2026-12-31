package io.github.Dragon813.sesame.dingtalk.entry;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.List;

import io.github.Dragon813.sesame.data.AccountSwitchConfig;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.util.KeepAliveHelper;

/**
 * 模块进程中的钉钉恢复入口：开机或钉钉侧静态闹钟到期时拉起钉钉。
 * 钉钉进程仍存活时，动态 ACTION_ALARM 接收器继续负责原执行链路。
 */
public final class DdAutoRecoveryReceiver extends BroadcastReceiver {

    public static final String ACTION_RECOVER = DdHostEntry.PACKAGE_NAME + ".sesame.dd.recovery";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            if (!AccountSwitchConfig.isKeepAliveRimetEnabled()) {
                DdRuntime.log("启动", "保活钉钉已关闭，跳过开机自动恢复");
                return;
            }
            recover(context, false);
        } else if (ACTION_RECOVER.equals(action)) {
            recover(context, true);
        }
    }

    private static void recover(Context context, boolean forwardAlarm) {
        DdRuntime.log(forwardAlarm ? "定时" : "启动", forwardAlarm
                ? "模块恢复闹钟触发，转发执行并尝试拉起钉钉"
                : "收到开机广播，尝试自动恢复钉钉");
        if (forwardAlarm) {
            try {
                Intent alarm = new Intent(DdHostEntry.ACTION_ALARM);
                alarm.setPackage(DdHostEntry.PACKAGE_NAME);
                context.sendBroadcast(alarm);
            } catch (Throwable t) {
                DdRuntime.log("定时", "转发钉钉执行指令失败: " + t);
            }
        }
        List<KeepAliveHelper.WakeTarget> targets = new ArrayList<>();
        targets.add(new KeepAliveHelper.WakeTarget(DdHostEntry.PACKAGE_NAME,
                "com.alibaba.android.smallwidgetsdk.checkin.CheckInWidgetProvider",
                "dingtalk.appwidget.action.DINGTALK_APPWIDGET_UPDATE"));
        targets.add(new KeepAliveHelper.WakeTarget(DdHostEntry.PACKAGE_NAME,
                "com.alibaba.android.smallwidgetsdk.general.GeneralDynamicWidgetProvider",
                "dingtalk.appwidget.action.DINGTALK_APPWIDGET_UPDATE"));
        targets.add(new KeepAliveHelper.WakeTarget(DdHostEntry.PACKAGE_NAME,
                "com.alibaba.android.calendar.appwidget.provider.TodayCalendarWidgetProvider",
                "dingtalk.appwidget.action.DINGTALK_APPWIDGET_UPDATE"));
        try {
            KeepAliveHelper.wake(context, DdHostEntry.PACKAGE_NAME, targets,
                    message -> DdRuntime.log("保活", message));
        } catch (Throwable t) {
            DdRuntime.logThrowable("启动", t);
        }
    }
}
