package io.github.Dragon813.sesame.model.task.otherTask;

import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.ModelGroup;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.model.base.TaskCommon;
import io.github.Dragon813.sesame.model.task.antMember.ParcelJourney;
import io.github.Dragon813.sesame.model.task.antMember.YouthPrivilege;
import io.github.Dragon813.sesame.util.Log;

/**
 * 其他任务模块（独立页签，受「开启其他任务」总开关控制）
 */
public class OtherTask extends ModelTask {

    private static final String TAG = OtherTask.class.getSimpleName();

    private BooleanModelField youthPrivilege;
    private BooleanModelField youthPrivilegeSignIn;
    private BooleanModelField youthPrivilegeTask;
    private BooleanModelField youthPrivilegeDraw;
    private BooleanModelField parcelJourney;

    @Override
    public String getName() {
        return "其他任务";
    }

    @Override
    public ModelGroup getGroup() {
        return ModelGroup.OTHER;
    }

    @Override
    public ModelFields getFields() {
        ModelFields modelFields = new ModelFields();
        modelFields.addField(youthPrivilege = new BooleanModelField("youthPrivilege", "青春特权", false));
        modelFields.addField(youthPrivilegeSignIn = new BooleanModelField("youthPrivilegeSignIn", "签到青春豆", false, "youthPrivilege"));
        modelFields.addField(youthPrivilegeTask = new BooleanModelField("youthPrivilegeTask", "青春任务", false, "youthPrivilege"));
        modelFields.addField(youthPrivilegeDraw = new BooleanModelField("youthPrivilegeDraw", "青春豆十连抽", false, "youthPrivilege"));
        modelFields.addField(parcelJourney = new BooleanModelField("parcelJourney", "我的快递 | 包裹游历裹粒橙", false));
        return modelFields;
    }

    @Override
    public Boolean check() {
        if (TaskCommon.IS_ENERGY_TIME) {
            Log.other("任务暂停⏸️其他任务:当前为仅收能量时间");
            return false;
        }
        return true;
    }

    @Override
    public void run() {
        try {
            if (!Boolean.TRUE.equals(isEnable())) {
                return;
            }
            if (Boolean.TRUE.equals(youthPrivilege.getValue())) {
                YouthPrivilege.runTasks(
                        Boolean.TRUE.equals(youthPrivilegeSignIn.getValue()),
                        Boolean.TRUE.equals(youthPrivilegeTask.getValue()),
                        Boolean.TRUE.equals(youthPrivilegeDraw.getValue())
                );
            }
            if (Boolean.TRUE.equals(parcelJourney.getValue())) {
                ParcelJourney.runFromExtension();
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }
}
