package io.github.Dragon813.sesame.data.modelFieldExt;

import io.github.Dragon813.sesame.data.AccountSwitchConfig;

/**
 * 切号间隔/切号轮次间隔/到点延迟上限（分钟）。
 * 值统一读写 config/config_common.json，不跟随当前账号的 config_v2 保存。
 */
public class AccountSwitchIntervalModelField extends IntegerModelField {

    /** 当前账号任务完成后等待多久切号。 */
    public static final int KIND_SWITCH = 0;
    /** 全部账号轮完回到第一个账号后的等待时间。 */
    public static final int KIND_ROUND = 1;
    /** 保活检测间隔（分钟），默认 15。 */
    public static final int KIND_KEEP_ALIVE = 2;
    /** 切号/轮次到点但任务未结束时，最多再等待的分钟数，超时强制切号；默认 5，0=到点立即强制。 */
    public static final int KIND_OVERTIME = 3;

    private final int kind;

    public AccountSwitchIntervalModelField(String code, String name, int kind) {
        super(code, name, kind == KIND_KEEP_ALIVE ? 15 : (kind == KIND_OVERTIME ? 5 : 0),
                kind == KIND_KEEP_ALIVE ? 1 : 0, 24 * 60);
        this.kind = kind;
    }

    @Override
    public Integer getValue() {
        switch (kind) {
            case KIND_ROUND:
                return AccountSwitchConfig.getAccountSwitchRoundIntervalMinutes();
            case KIND_KEEP_ALIVE:
                return AccountSwitchConfig.getKeepAliveIntervalMinutes();
            case KIND_OVERTIME:
                return AccountSwitchConfig.getAccountSwitchOvertimeLimitMinutes();
            default:
                return AccountSwitchConfig.getAccountSwitchIntervalMinutes();
        }
    }

    @Override
    public String getConfigValue() {
        return String.valueOf(getValue());
    }

    @Override
    public void setConfigValue(String configValue) {
        int minutes = 0;
        if (configValue != null && !configValue.isEmpty()) {
            try {
                minutes = Integer.parseInt(configValue.trim());
            } catch (Exception ignored) {
                minutes = 0;
            }
        }
        minutes = Math.max(0, Math.min(minutes, 24 * 60));
        value = minutes;
        switch (kind) {
            case KIND_ROUND:
                AccountSwitchConfig.setAccountSwitchRoundIntervalMinutes(minutes);
                break;
            case KIND_KEEP_ALIVE:
                AccountSwitchConfig.setKeepAliveIntervalMinutes(Math.max(1, minutes));
                break;
            case KIND_OVERTIME:
                AccountSwitchConfig.setAccountSwitchOvertimeLimitMinutes(minutes);
                break;
            default:
                AccountSwitchConfig.setAccountSwitchIntervalMinutes(minutes);
                break;
        }
    }
}
