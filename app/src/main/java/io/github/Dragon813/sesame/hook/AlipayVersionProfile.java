package io.github.Dragon813.sesame.hook;

/**
 * 支付宝版本适配表（10.6.20 ~ 12.12.66，23 个版本实测）。
 *
 * <p>账号段：</p>
 * <ul>
 *   <li>LEGACY：≤10.6.33，列表入口 a(Activity,List) 可用，适配器 b.a/b.b；</li>
 *   <li>ENTRY_GAP：10.7.16 ~ 10.7.76，列表入口缺失，改用 AccountService 原始账号列表兜底；</li>
 *   <li>TRANSITION：10.7.80 ~ 10.8.0，入口恢复但真实适配器未命中；</li>
 *   <li>K_ADAPTER：10.8.6 ~ 12.12.26，适配器 securityappbiz.obf.k.a/k.c；</li>
 *   <li>L_ADAPTER：≥12.12.30，适配器 securityappbiz.obf.l.a/l.c。</li>
 * </ul>
 *
 * <p>拼图段：</p>
 * <ul>
 *   <li>LEGACY_GESTURE：≤10.6.33，只能手势兜底；</li>
 *   <li>MODE_B：10.7.16 ~ 10.7.70，r0 + ThreadPoolFrame；</li>
 *   <li>AUTO_MISSING：10.7.76 ~ 10.7.88，无 k() 也无 r0；</li>
 *   <li>MODE_A：≥10.7.90，u/t/C + k()；10.8.0 起 CaptchaManager 方法补齐。</li>
 * </ul>
 *
 * <p>未实测的 10.6.36 ~ 10.7.12 归为 UNKNOWN，运行时仍按能力探测。</p>
 *
 * <p>2026-12-11 追加验证 12.12.62.8000：account=32599f80ed、captcha=befb2fd750、
 * rpc=4dd00ae866、other=4be10cbba0，与 12.12.50 完全一致，直接落入
 * L_ADAPTER + MODE_A，无需新增版本分支。</p>
 *
 * <p>2026-12-17 追加验证 12.12.66.8000：四组指纹与 12.12.62/12.12.50 完全一致，
 * 同样落入 L_ADAPTER + MODE_A，无需新增版本分支。</p>
 */
public final class AlipayVersionProfile {

    public enum AccountSegment {
        LEGACY, ENTRY_GAP, TRANSITION, K_ADAPTER, L_ADAPTER, UNKNOWN
    }

    public enum CaptchaSegment {
        LEGACY_GESTURE, MODE_B, AUTO_MISSING, MODE_A, UNKNOWN
    }

    public final String versionName;
    public final AccountSegment accountSegment;
    public final CaptchaSegment captchaSegment;

    private AlipayVersionProfile(String versionName, AccountSegment accountSegment,
                                 CaptchaSegment captchaSegment) {
        this.versionName = versionName;
        this.accountSegment = accountSegment;
        this.captchaSegment = captchaSegment;
    }

    public static AlipayVersionProfile current() {
        try {
            if (ApplicationHook.getAlipayVersion() != null) {
                return of(ApplicationHook.getAlipayVersion().getVersionString());
            }
        } catch (Throwable ignored) {
            // 版本读取失败时退回 UNKNOWN，运行时按能力探测。
        }
        return of("");
    }

    public static AlipayVersionProfile of(String versionName) {
        int[] version = parse(versionName);
        AccountSegment account;
        if (version[0] <= 0) {
            account = AccountSegment.UNKNOWN;
        } else if (compare(version, 10, 6, 33) <= 0) {
            account = AccountSegment.LEGACY;
        } else if (compare(version, 10, 7, 80) < 0) {
            account = AccountSegment.ENTRY_GAP;
        } else if (compare(version, 10, 8, 6) < 0) {
            account = AccountSegment.TRANSITION;
        } else if (compare(version, 12, 12, 30) < 0) {
            account = AccountSegment.K_ADAPTER;
        } else {
            account = AccountSegment.L_ADAPTER;
        }

        CaptchaSegment captcha;
        if (version[0] <= 0) {
            captcha = CaptchaSegment.UNKNOWN;
        } else if (compare(version, 10, 6, 33) <= 0) {
            captcha = CaptchaSegment.LEGACY_GESTURE;
        } else if (compare(version, 10, 7, 16) < 0) {
            captcha = CaptchaSegment.UNKNOWN;
        } else if (compare(version, 10, 7, 76) < 0) {
            captcha = CaptchaSegment.MODE_B;
        } else if (compare(version, 10, 7, 90) < 0) {
            captcha = CaptchaSegment.AUTO_MISSING;
        } else {
            captcha = CaptchaSegment.MODE_A;
        }

        return new AlipayVersionProfile(versionName == null ? "" : versionName,
                account, captcha);
    }

    /** 10.7.76 ~ 10.7.88：模式 A/B 都不可用，直接手势兜底。 */
    public boolean isAutoCaptchaMissing() {
        return captchaSegment == CaptchaSegment.AUTO_MISSING;
    }

    public boolean accountEntrySupported() {
        return accountSegment == AccountSegment.LEGACY
                || accountSegment == AccountSegment.TRANSITION
                || accountSegment == AccountSegment.K_ADAPTER
                || accountSegment == AccountSegment.L_ADAPTER;
    }

    /** 列表入口缺失或适配器未命中时，用 AccountService 原始列表兜底。 */
    public boolean useAccountServiceFallback() {
        // 服务层接口全程稳定，所有版本都保留兜底；只在本地没有新鲜完整列表时触发。
        return true;
    }

    public String[] accountScanPrefixes() {
        if (accountSegment == AccountSegment.LEGACY) {
            return new String[]{"com.alipay.mobile.security.accountmanager"};
        }
        return new String[]{
                "com.alipay.mobile.security.accountmanager",
                "securityappbiz.obf"
        };
    }

    public String describe() {
        return "version=" + versionName
                + " account=" + accountSegment
                + " captcha=" + captchaSegment;
    }

    private static int[] parse(String versionName) {
        int[] result = new int[]{0, 0, 0};
        if (versionName == null || versionName.isEmpty()) {
            return result;
        }
        String[] parts = versionName.split("\\.");
        for (int i = 0; i < result.length && i < parts.length; i++) {
            try {
                result[i] = Integer.parseInt(parts[i]);
            } catch (Throwable ignored) {
                result[i] = 0;
            }
        }
        return result;
    }

    private static int compare(int[] version, int major, int minor, int patch) {
        if (version[0] != major) {
            return version[0] < major ? -1 : 1;
        }
        if (version[1] != minor) {
            return version[1] < minor ? -1 : 1;
        }
        if (version[2] != patch) {
            return version[2] < patch ? -1 : 1;
        }
        return 0;
    }
}
