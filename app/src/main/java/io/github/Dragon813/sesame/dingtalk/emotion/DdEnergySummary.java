package io.github.Dragon813.sesame.dingtalk.emotion;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;

import io.github.Dragon813.sesame.data.AccountSwitchConfig;
import io.github.Dragon813.sesame.dingtalk.account.DdAccount;
import io.github.Dragon813.sesame.dingtalk.account.DdAccountSwitchConfig;
import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.dingtalk.water.DdWater;
import io.github.Dragon813.sesame.entity.UserEntity;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.JsonUtil;

/**
 * 钉钉运行时用到的账号绑定信息和当天森林能量汇总。
 */
public final class DdEnergySummary {

    private static final String RECEIVED = "REWARDED_BY_DING_EMOJI";
    private static final String SENT = "DING_EMOJI_REWARD";
    private static final String WATER = "DING_TALK_WATER";

    private DdEnergySummary() {
    }

    /**
     * 钉钉账号与绑定支付宝账号的信息。
     */
    public static String bindingText(String dingUid) {
        String uid = dingUid == null ? "" : dingUid.trim();
        String dingName = currentDingName(uid);
        String dingLabel = dingName.isEmpty() ? uid : dingName + "（" + uid + "）";
        String alipayUid = lookupAlipayUid(uid);
        if (alipayUid.isEmpty()) {
            return "钉钉账号[" + dingLabel + "]未绑定支付宝账号";
        }
        String alipayName = lookupAlipayName(alipayUid);
        String alipayLabel = alipayName.isEmpty()
                ? alipayUid : alipayName + "（" + alipayUid + "）";
        return "钉钉账号[" + dingLabel + "]绑定支付宝账号[" + alipayLabel + "]";
    }

    /**
     * 输出当天森林能量汇总到 water 日志; 三项都是 0 时不输出。
     *
     * @return 是否输出了汇总
     */
    public static boolean logToday(String dingUid) {
        String alipayUid = lookupAlipayUid(dingUid);
        if (alipayUid.isEmpty()) {
            return false;
        }
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        File file = new File(DdConfig.getLogDirectory(), "energy." + today + ".log");
        if (!file.exists()) {
            return false;
        }
        long received = 0L;
        long sent = 0L;
        long watering = 0L;
        String latestTime = "";
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) {
                String[] parts = line.split("\\s*\\|\\s*");
                if (parts.length < 4) {
                    continue;
                }
                if (!alipayUid.equals(parts[parts.length - 1].trim())) {
                    continue;
                }
                String bizType = parts[2].trim();
                long energy = parseEnergy(parts[1]);
                if (RECEIVED.equals(bizType)) {
                    received += energy;
                } else if (SENT.equals(bizType)) {
                    sent += energy;
                } else if (WATER.equals(bizType)) {
                    watering += energy;
                } else {
                    continue;
                }
                String time = parts[0].trim();
                if (time.compareTo(latestTime) > 0) {
                    latestTime = time;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
        }
        if (received == 0L && sent == 0L && watering == 0L) {
            return false;
        }
        // 三项数字与上次输出相同则不重复写入 water 日志
        String signature = today + "|" + received + "|" + sent + "|" + watering;
        File stateFile = new File(DdConfig.getLogDirectory(),
                "energy_summary_" + safeUid(alipayUid) + ".txt");
        if (signature.equals(readSummaryState(stateFile))) {
            return false;
        }
        String dingName = currentDingName(dingUid);
        String nickSuffix = dingName.isEmpty() ? "" : "#[" + dingName + "]";
        String detail = "今日截止" + latestTime + "，总共收贴" + received + "g，总共贴出"
                + sent + "g，给公益林实际浇水" + watering + "g" + nickSuffix;
        DdWater.log("森林能量", detail);
        writeSummaryState(stateFile, signature);
        return true;
    }

    /** 读取上次输出的三项数字签名, 无记录返回空串。 */
    private static String readSummaryState(File file) {
        try {
            if (file == null || !file.exists()) {
                return "";
            }
            String text = FileUtil.readFromFile(file);
            return text == null ? "" : text.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 保存本次输出的三项数字签名。 */
    private static void writeSummaryState(File file, String signature) {
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            FileUtil.write2File(signature, file);
        } catch (Throwable ignored) {
        }
    }

    private static String safeUid(String uid) {
        if (uid == null || uid.isEmpty()) {
            return "unknown";
        }
        return uid.replaceAll("[^0-9A-Za-z_-]", "_");
    }

    private static long parseEnergy(String text) {        if (text == null) {
            return 0L;
        }
        String value = text.trim();
        if (value.endsWith("g") || value.endsWith("G")) {
            value = value.substring(0, value.length() - 1);
        }
        try {
            return Math.abs((long) Double.parseDouble(value));
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static String lookupAlipayUid(String dingUid) {
        if (dingUid == null || dingUid.isEmpty()) {
            return "";
        }
        try {
            Map<String, String> mapping = DdAccountSwitchConfig.read().getDingTalkAlipayUidMap();
            String uid = mapping.get(dingUid);
            return uid == null ? "" : uid.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String lookupAlipayName(String alipayUid) {
        String cachedNickname = lookupCachedAlipayNickname(alipayUid);
        if (!cachedNickname.isEmpty()) {
            return cachedNickname;
        }
        try {
            for (AccountSwitchConfig.Account account
                    : AccountSwitchConfig.readFresh().getAccountSwitchAccounts()) {
                if (account != null && alipayUid.equals(account.getUid())) {
                    String nickname = nicknameOf(account.getName());
                    if (!nickname.isEmpty()) {
                        return nickname;
                    }
                    String loginId = account.getLoginId();
                    return loginId == null ? "" : loginId.trim();
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** 支付宝侧缓存的真实昵称优先于切号配置中的掩码账户名。 */
    private static String lookupCachedAlipayNickname(String alipayUid) {
        String nickname = readCachedNickname(FileUtil.getSelfIdFile(alipayUid), alipayUid, true);
        if (!nickname.isEmpty()) {
            return nickname;
        }
        return readCachedNickname(FileUtil.getFriendIdMapFile(alipayUid), alipayUid, false);
    }

    private static String readCachedNickname(File file, String alipayUid, boolean selfFile) {
        try {
            if (file == null || !file.exists() || !file.canRead()) {
                return "";
            }
            String body = FileUtil.readFromFile(file);
            if (body == null || body.trim().isEmpty()) {
                return "";
            }
            if (selfFile) {
                return cachedNickname(JsonUtil.parseObject(body, UserEntity.UserDto.class), alipayUid);
            }
            Map<String, UserEntity.UserDto> users = JsonUtil.parseObject(body,
                    new TypeReference<Map<String, UserEntity.UserDto>>() {
                    });
            return users == null ? "" : cachedNickname(users.get(alipayUid), alipayUid);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String cachedNickname(UserEntity.UserDto user, String alipayUid) {
        if (user == null || !alipayUid.equals(user.getUserId())) {
            return "";
        }
        String nickname = user.getNickName();
        return nickname == null ? "" : nickname.trim();
    }

    /** 支付宝账号昵称: 去掉登录账号后缀, 只保留昵称。 */
    private static String nicknameOf(String name) {
        if (name == null) {
            return "";
        }
        String nickname = name.replaceFirst("\\s*[（(][^（）()]*[）)]\\s*$", "").trim();
        return nickname.isEmpty() ? name.trim() : nickname;
    }

    private static String currentDingName(String dingUid) {
        try {
            String currentUid = String.valueOf(DdAccount.load().optLong("uid", 0L));
            if (dingUid.equals(currentUid)) {
                String nick = DdAccount.load().optString("nick", "");
                if (nick != null && !nick.trim().isEmpty()) {
                    return nick.trim();
                }
            }
            for (DdAccountSwitchConfig.Account account
                    : DdAccountSwitchConfig.read().getAccountSwitchAccounts()) {
                if (account != null && dingUid.equals(account.getUid())) {
                    String name = account.getName();
                    if (name != null && !name.trim().isEmpty()) {
                        return name.trim();
                    }
                    String mobile = account.getMobile();
                    return mobile == null ? "" : mobile.trim();
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }
}
