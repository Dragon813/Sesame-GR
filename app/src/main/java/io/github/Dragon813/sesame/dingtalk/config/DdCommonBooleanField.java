package io.github.Dragon813.sesame.dingtalk.config;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Switch;

import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.dingtalk.account.DdAccountSwitchConfig;

/**
 * 钉钉公共配置开关（所有账号共用）。
 * 值统一读写 sesame/config/config_common.json，不跟随账号的 config_v2 保存。
 */
public class DdCommonBooleanField extends BooleanModelField {

    /** 保活 Alipay（com.eg.android.AlipayGphone）。 */
    public static final int KIND_KEEP_ALIVE_ALIPAY = 0;

    private final int kind;

    public DdCommonBooleanField(String code, String name, Boolean value, int kind) {
        super(code, name, value);
        this.kind = kind;
    }

    @Override
    public Boolean getValue() {
        switch (kind) {
            case KIND_KEEP_ALIVE_ALIPAY:
            default:
                return DdAccountSwitchConfig.isKeepAliveAlipayEnabled();
        }
    }

    @Override
    public String getConfigValue() {
        return String.valueOf(getValue());
    }

    @Override
    public void setConfigValue(String configValue) {
        boolean enabled = Boolean.parseBoolean(configValue);
        value = enabled;
        switch (kind) {
            case KIND_KEEP_ALIVE_ALIPAY:
            default:
                DdAccountSwitchConfig.setKeepAliveAlipayEnabled(enabled);
                break;
        }
    }

    @Override
    public View getView(Context context) {
        Switch sw = new Switch(context);
        sw.setText(getName());
        sw.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sw.setMinHeight(150);
        sw.setMaxHeight(180);
        sw.setPaddingRelative(40, 0, 40, 0);
        sw.setChecked(Boolean.TRUE.equals(getValue()));
        sw.setOnClickListener(v -> setConfigValue(String.valueOf(((Switch) v).isChecked())));
        return sw;
    }
}
