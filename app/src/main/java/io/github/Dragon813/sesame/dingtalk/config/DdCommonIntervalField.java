package io.github.Dragon813.sesame.dingtalk.config;

import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.dingtalk.account.DdAccountSwitchConfig;

/**
 * 钉钉公共配置数值项（所有账号共用）。
 * 值统一读写 sesame/config/config_common.json，不跟随账号的 config_v2 保存。
 */
public class DdCommonIntervalField extends IntegerModelField {

    /** 保活检测间隔（分钟）。 */
    public static final int KIND_KEEP_ALIVE = 0;

    private final int kind;

    public DdCommonIntervalField(String code, String name, int kind) {
        super(code, name, 15, 1, 24 * 60);
        this.kind = kind;
    }

    @Override
    public Integer getValue() {
        switch (kind) {
            case KIND_KEEP_ALIVE:
            default:
                return DdAccountSwitchConfig.getKeepAliveIntervalMinutes();
        }
    }

    @Override
    public String getConfigValue() {
        return String.valueOf(getValue());
    }

    @Override
    public void setConfigValue(String configValue) {
        int minutes = 15;
        if (configValue != null && !configValue.trim().isEmpty()) {
            try {
                minutes = Integer.parseInt(configValue.trim());
            } catch (Exception ignored) {
                minutes = 15;
            }
        }
        minutes = Math.max(1, Math.min(minutes, 24 * 60));
        value = minutes;
        switch (kind) {
            case KIND_KEEP_ALIVE:
            default:
                DdAccountSwitchConfig.setKeepAliveIntervalMinutes(minutes);
                break;
        }
    }
}
