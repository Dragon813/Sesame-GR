package io.github.Dragon813.sesame.dingtalk.account;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.StringUtil;

/**
 * 钉钉侧自动切号全局配置，保存在 Android/media/com.alibaba.android.rimet/sesame/config/config_common.json。
 *
 * <p>仿照支付宝侧 {@link io.github.Dragon813.sesame.data.AccountSwitchConfig} 设计，
 * 不区分账号，模块 App 与钉钉注入进程共用同一份配置。</p>
 */
public final class DdAccountSwitchConfig {

    public static final String FILE_NAME = "config_common.json";

    private static final String TAG = "DdAccountSwitchConfig";
    private static final int MAX_INTERVAL_MINUTES = 24 * 60;
    private static final long FILE_POLL_INTERVAL_MILLIS = 1000L;

    private static final Object LOCK = new Object();

    private static volatile Snapshot cache;
    private static volatile long cacheModified = Long.MIN_VALUE;
    private static Thread fileWatcher;

    private DdAccountSwitchConfig() {
    }

    public static File getFile() {
        return new File(new File(DdConfig.getConfigDirectory(), "config"), FILE_NAME);
    }

    public static Snapshot read() {
        return ensureLoaded().copy();
    }

    private static Snapshot peek() {
        return ensureLoaded();
    }

    public static Snapshot readFresh() {
        synchronized (LOCK) {
            File file = getFile();
            Snapshot loaded = load(file);
            cache = loaded;
            cacheModified = file.exists() ? file.lastModified() : -1L;
            startFileWatcherLocked();
            return loaded.copy();
        }
    }

    private static Snapshot ensureLoaded() {
        Snapshot value = cache;
        if (value != null) {
            return value;
        }
        synchronized (LOCK) {
            if (cache == null) {
                File file = getFile();
                cache = load(file);
                cacheModified = file.exists() ? file.lastModified() : -1L;
                startFileWatcherLocked();
            }
            return cache;
        }
    }

    private static void startFileWatcherLocked() {
        if (fileWatcher != null) {
            return;
        }
        Thread watcher = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(FILE_POLL_INTERVAL_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                try {
                    refreshFromDiskIfChanged();
                } catch (Throwable ignored) {
                }
            }
        }, "DdAccountSwitchConfig-FileWatcher");
        watcher.setDaemon(true);
        fileWatcher = watcher;
        watcher.start();
    }

    private static void refreshFromDiskIfChanged() {
        File file = getFile();
        long mod = file.exists() ? file.lastModified() : -1L;
        if (mod == cacheModified) {
            return;
        }
        synchronized (LOCK) {
            long currentMod = file.exists() ? file.lastModified() : -1L;
            if (currentMod == cacheModified) {
                return;
            }
            cache = load(file);
            cacheModified = currentMod;
        }
    }

    public static boolean isAccountSwitchEnabled() {
        try {
            return peek().isAccountSwitchEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isUnlockAccountLimitEnabled() {
        try {
            return peek().isUnlockAccountLimitEnabled();
        } catch (Throwable t) {
            return true;
        }
    }

    public static boolean isKeepAliveAlipayEnabled() {
        try {
            return peek().isKeepAliveAlipayEnabled();
        } catch (Throwable t) {
            return true;
        }
    }

    public static int getKeepAliveIntervalMinutes() {
        try {
            return peek().getKeepAliveIntervalMinutes();
        } catch (Throwable t) {
            return 15;
        }
    }

    public static synchronized boolean setKeepAliveAlipayEnabled(boolean enabled) {
        Snapshot latest = readFresh();
        latest.setKeepAliveAlipayEnabled(enabled);
        boolean ok = saveSnapshot(latest);
        // 两侧保活开关统一：钉钉侧开关变化时同步写入支付宝侧配置
        try {
            io.github.Dragon813.sesame.data.AccountSwitchConfig.syncKeepAliveRimetEnabled(enabled);
        } catch (Throwable ignored) {
        }
        return ok;
    }

    /** 仅同步保活开关到配置文件（供支付宝侧开关联动，避免与 setKeepAliveAlipayEnabled 递归）。 */
    public static synchronized boolean syncKeepAliveAlipayEnabled(boolean enabled) {
        Snapshot latest = readFresh();
        if (latest.isKeepAliveAlipayEnabled() == enabled) {
            return true;
        }
        latest.setKeepAliveAlipayEnabled(enabled);
        return write(latest);
    }

    public static synchronized boolean setKeepAliveIntervalMinutes(int minutes) {
        Snapshot latest = readFresh();
        latest.setKeepAliveIntervalMinutes(minutes);
        return saveSnapshot(latest);
    }

    public static int getAccountSwitchIntervalMinutes() {
        return read().getAccountSwitchIntervalMinutes();
    }

    public static int getAccountSwitchRoundIntervalMinutes() {
        return read().getAccountSwitchRoundIntervalMinutes();
    }

    public static int getAccountSwitchOvertimeLimitMinutes() {
        return read().getAccountSwitchOvertimeLimitMinutes();
    }

    public static String getAccountSwitchFinalAccountUid() {
        try {
            return read().getAccountSwitchFinalAccountUid();
        } catch (Throwable t) {
            return "";
        }
    }

    public static List<String> getAccountSwitchScheduleTimes() {
        return read().getAccountSwitchScheduleTimes();
    }

    public static List<Account> getAccountSwitchAccounts() {
        return read().getAccountSwitchAccounts();
    }

    public static List<Account> getSwitchEnabledAccounts() {
        return read().getSwitchEnabledAccounts();
    }

    public static synchronized boolean saveSnapshot(Snapshot snapshot) {
        if (snapshot == null) {
            return false;
        }
        snapshot.setAccountSwitchIntervalMinutes(clampMinutes(snapshot.getAccountSwitchIntervalMinutes()));
        snapshot.setAccountSwitchRoundIntervalMinutes(clampMinutes(snapshot.getAccountSwitchRoundIntervalMinutes()));
        snapshot.setAccountSwitchOvertimeLimitMinutes(clampMinutes(snapshot.getAccountSwitchOvertimeLimitMinutes()));
        snapshot.setAccountSwitchScheduleTimes(normalizeScheduleTimes(snapshot.getAccountSwitchScheduleTimes()));
        snapshot.setAccountSwitchAccounts(normalize(snapshot.getAccountSwitchAccounts()));
        return write(snapshot);
    }

    /**
     * 把钉钉端读取到的账号合并进配置：
     * 已有账号保持原位置和勾选状态，新账号追加到末尾；
     * pruneMissing=true 时移除钉钉已不存在的账号（仅在读取到完整切号列表时启用）。
     */
    public static synchronized boolean mergeHostAccounts(List<Account> hostAccounts, boolean pruneMissing) {
        if (hostAccounts == null || hostAccounts.isEmpty()) {
            return false;
        }
        Set<String> hostUids = new LinkedHashSet<>();
        for (Account host : hostAccounts) {
            if (host != null && isValidUid(host.getUid())) {
                hostUids.add(host.getUid());
            }
        }
        if (hostUids.isEmpty()) {
            return false;
        }
        Snapshot snapshot = readFresh();
        LinkedHashMap<String, Account> merged = new LinkedHashMap<>();
        boolean changed = false;
        for (Account account : snapshot.getAccountSwitchAccounts()) {
            if (account == null || !isValidUid(account.getUid())) {
                continue;
            }
            if (pruneMissing && !hostUids.contains(account.getUid())) {
                DdRuntime.log("自动切号", "钉钉切号列表已无该账号，从配置移除: " + account.getUid());
                changed = true;
                continue;
            }
            merged.put(account.getUid(), account);
        }
        for (Account host : hostAccounts) {
            if (host == null || !isValidUid(host.getUid())) {
                continue;
            }
            Account existing = merged.get(host.getUid());
            if (existing == null) {
                merged.put(host.getUid(), new Account(host.getUid(), host.getMobile(), host.getName()));
                changed = true;
                continue;
            }
            if (!StringUtil.isEmpty(host.getMobile())
                    && !host.getMobile().equals(existing.getMobile())) {
                existing.setMobile(host.getMobile());
                changed = true;
            }
            if (!StringUtil.isEmpty(host.getName())
                    && !host.getName().equals(existing.getName())) {
                existing.setName(host.getName());
                changed = true;
            }
        }
        if (pruneMissing && !StringUtil.isEmpty(snapshot.getAccountSwitchFinalAccountUid())
                && !merged.containsKey(snapshot.getAccountSwitchFinalAccountUid())) {
            snapshot.setAccountSwitchFinalAccountUid("");
            changed = true;
        }
        if (!changed) {
            return true;
        }
        snapshot.setAccountSwitchAccounts(new ArrayList<>(merged.values()));
        return write(snapshot);
    }

    private static Snapshot load(File file) {
        Snapshot snapshot = new Snapshot();
        if (file == null || !file.exists() || !file.isFile()) {
            return snapshot;
        }
        String text = FileUtil.readFromFile(file);
        if (StringUtil.isEmpty(text)) {
            return snapshot;
        }
        try {
            JSONObject json = new JSONObject(text);
            snapshot.setAccountSwitchEnabled(json.optBoolean("accountSwitchEnabled", false));
            snapshot.setUnlockAccountLimitEnabled(json.optBoolean("unlockAccountLimitEnabled", true));
            snapshot.setKeepAliveAlipayEnabled(json.optBoolean("keepAliveAlipayEnabled",
                    json.optBoolean("keepAliveZfbEnabled", true)));
            snapshot.setKeepAliveIntervalMinutes(
                    json.optInt("keepAliveIntervalMinutes", 15));
            snapshot.setAccountSwitchIntervalMinutes(
                    clampMinutes(json.optInt("accountSwitchIntervalMinutes", 0)));
            snapshot.setAccountSwitchRoundIntervalMinutes(
                    clampMinutes(json.optInt("accountSwitchRoundIntervalMinutes", 0)));
            snapshot.setAccountSwitchOvertimeLimitMinutes(
                    clampMinutes(json.optInt("accountSwitchOvertimeLimitMinutes", 5)));
            snapshot.setAccountSwitchFinalAccountUid(
                    json.optString("accountSwitchFinalAccountUid", ""));
            List<String> scheduleTimes = new ArrayList<>();
            JSONArray scheduleArray = json.optJSONArray("accountSwitchScheduleTimes");
            if (scheduleArray != null) {
                for (int i = 0; i < scheduleArray.length(); i++) {
                    Object item = scheduleArray.opt(i);
                    if (item != null) {
                        scheduleTimes.add(String.valueOf(item));
                    }
                }
            }
            snapshot.setAccountSwitchScheduleTimes(normalizeScheduleTimes(scheduleTimes));
            JSONArray array = json.optJSONArray("accountSwitchAccounts");
            List<Account> accounts = new ArrayList<>();
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    Object item = array.opt(i);
                    if (item instanceof JSONObject) {
                        JSONObject obj = (JSONObject) item;
                        Account account = new Account(
                                obj.optString("uid", null),
                                obj.optString("mobile", null),
                                obj.optString("name", null));
                        account.setSwitchEnabled(obj.optBoolean("switchEnabled", true));
                        accounts.add(account);
                    } else if (item != null) {
                        accounts.add(new Account(String.valueOf(item), null, null));
                    }
                }
            }
            snapshot.setAccountSwitchAccounts(normalize(accounts));
            JSONObject mappingObj = json.optJSONObject("dingTalkAlipayUidMap");
            Map<String, String> mapping = new LinkedHashMap<>();
            if (mappingObj != null) {
                java.util.Iterator<String> keys = mappingObj.keys();
                while (keys.hasNext()) {
                    String dingUid = keys.next();
                    String alipayUid = mappingObj.optString(dingUid, "");
                    if (!StringUtil.isEmpty(dingUid) && !StringUtil.isEmpty(alipayUid)) {
                        mapping.put(dingUid.trim(), alipayUid.trim());
                    }
                }
            }
            snapshot.setDingTalkAlipayUidMap(mapping);
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#解析 config_common.json 失败", t);
            snapshot.setAccountSwitchAccounts(new ArrayList<>());
        }
        return snapshot;
    }

    private static boolean write(Snapshot snapshot) {
        try {
            JSONObject json = new JSONObject();
            json.put("accountSwitchEnabled", snapshot.isAccountSwitchEnabled());
            json.put("unlockAccountLimitEnabled", snapshot.isUnlockAccountLimitEnabled());
            json.put("keepAliveAlipayEnabled", snapshot.isKeepAliveAlipayEnabled());
            json.put("keepAliveIntervalMinutes", snapshot.getKeepAliveIntervalMinutes());
            json.put("accountSwitchIntervalMinutes",
                    clampMinutes(snapshot.getAccountSwitchIntervalMinutes()));
            json.put("accountSwitchRoundIntervalMinutes",
                    clampMinutes(snapshot.getAccountSwitchRoundIntervalMinutes()));
            json.put("accountSwitchOvertimeLimitMinutes",
                    clampMinutes(snapshot.getAccountSwitchOvertimeLimitMinutes()));
            json.put("accountSwitchFinalAccountUid",
                    snapshot.getAccountSwitchFinalAccountUid());
            JSONArray scheduleArray = new JSONArray();
            for (String time : snapshot.getAccountSwitchScheduleTimes()) {
                scheduleArray.put(time);
            }
            json.put("accountSwitchScheduleTimes", scheduleArray);
            JSONArray array = new JSONArray();
            for (Account account : snapshot.getAccountSwitchAccounts()) {
                JSONObject obj = new JSONObject();
                obj.put("uid", account.getUid());
                obj.put("switchEnabled", account.isSwitchEnabled());
                if (!StringUtil.isEmpty(account.getMobile())) {
                    obj.put("mobile", account.getMobile());
                }
                if (!StringUtil.isEmpty(account.getName())) {
                    obj.put("name", account.getName());
                }
                array.put(obj);
            }
            json.put("accountSwitchAccounts", array);
            JSONObject mappingObj = new JSONObject();
            for (Map.Entry<String, String> entry : snapshot.getDingTalkAlipayUidMap().entrySet()) {
                if (!StringUtil.isEmpty(entry.getKey()) && !StringUtil.isEmpty(entry.getValue())) {
                    mappingObj.put(entry.getKey(), entry.getValue());
                }
            }
            json.put("dingTalkAlipayUidMap", mappingObj);
            File file = getFile();
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            boolean success = FileUtil.write2File(json.toString(2), file);
            if (success) {
                synchronized (LOCK) {
                    cache = snapshot.copy();
                    cacheModified = file.exists() ? file.lastModified() : -1L;
                }
            }
            return success;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#保存 config_common.json 失败", t);
            return false;
        }
    }

    public static List<String> normalizeScheduleTimes(List<String> source) {
        List<String> result = new ArrayList<>();
        if (source == null) {
            return result;
        }
        for (String item : source) {
            if (item == null) {
                continue;
            }
            String time = item.trim().replace(":", "");
            if (!isValidTimeStr(time) || result.contains(time)) {
                continue;
            }
            result.add(time);
        }
        return result;
    }

    private static boolean isValidTimeStr(String time) {
        int length = time.length();
        if (length != 2 && length != 4 && length != 6) {
            return false;
        }
        for (int i = 0; i < length; i++) {
            if (!Character.isDigit(time.charAt(i))) {
                return false;
            }
        }
        try {
            int hour = Integer.parseInt(time.substring(0, 2));
            int minute = length >= 4 ? Integer.parseInt(time.substring(2, 4)) : 0;
            int second = length == 6 ? Integer.parseInt(time.substring(4, 6)) : 0;
            return hour >= 0 && hour <= 23
                    && minute >= 0 && minute <= 59
                    && second >= 0 && second <= 59;
        } catch (Exception e) {
            return false;
        }
    }

    private static List<Account> normalize(List<Account> source) {
        LinkedHashMap<String, Account> unique = new LinkedHashMap<>();
        if (source != null) {
            for (Account account : source) {
                if (account == null) {
                    continue;
                }
                String uid = account.getUid() == null ? null : account.getUid().trim();
                if (!isValidUid(uid) || unique.containsKey(uid)) {
                    continue;
                }
                String mobile = StringUtil.isEmpty(account.getMobile()) ? null : account.getMobile().trim();
                String name = StringUtil.isEmpty(account.getName()) ? null : account.getName().trim();
                Account normalized = new Account(uid, mobile, name);
                normalized.setSwitchEnabled(account.isSwitchEnabled());
                unique.put(uid, normalized);
            }
        }
        return new ArrayList<>(unique.values());
    }

    public static boolean isValidUid(String uid) {
        if (StringUtil.isEmpty(uid) || uid.length() > 64) {
            return false;
        }
        for (int i = 0; i < uid.length(); i++) {
            char c = uid.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        try {
            return Long.parseLong(uid) > 0L;
        } catch (Throwable t) {
            return false;
        }
    }

    private static int clampMinutes(int minutes) {
        if (minutes < 0) {
            return 0;
        }
        return Math.min(minutes, MAX_INTERVAL_MINUTES);
    }

    public static final class Account {
        private String uid;
        private String mobile;
        private String name;
        private boolean switchEnabled = true;

        public Account() {
        }

        public Account(String uid, String mobile, String name) {
            this.uid = uid;
            this.mobile = mobile;
            this.name = name;
        }

        public String getUid() {
            return uid;
        }

        public void setUid(String uid) {
            this.uid = uid;
        }

        public String getMobile() {
            return mobile;
        }

        public void setMobile(String mobile) {
            this.mobile = mobile;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public boolean isSwitchEnabled() {
            return switchEnabled;
        }

        public void setSwitchEnabled(boolean switchEnabled) {
            this.switchEnabled = switchEnabled;
        }

        public String displayLabel() {
            String n = StringUtil.isEmpty(name) ? "" : name;
            String m = StringUtil.isEmpty(mobile) ? "" : mobile;
            if (!n.isEmpty() && !m.isEmpty()) {
                return n + " (" + m + " / " + uid + ")";
            }
            if (!n.isEmpty()) {
                return n + " (" + uid + ")";
            }
            if (!m.isEmpty()) {
                return m + " (" + uid + ")";
            }
            return "钉钉账号 " + uid;
        }

        public Account copy() {
            Account copy = new Account(uid, mobile, name);
            copy.switchEnabled = switchEnabled;
            return copy;
        }
    }

    public static final class Snapshot {
        private boolean accountSwitchEnabled;
        private boolean unlockAccountLimitEnabled = true;
        private boolean keepAliveAlipayEnabled = true;
        private int keepAliveIntervalMinutes = 15;
        private int accountSwitchIntervalMinutes;
        private int accountSwitchRoundIntervalMinutes;
        private int accountSwitchOvertimeLimitMinutes = 5;
        private String accountSwitchFinalAccountUid = "";
        private List<String> accountSwitchScheduleTimes = new ArrayList<>();
        private List<Account> accountSwitchAccounts = new ArrayList<>();
        /** 钉钉账号uid -> 实名支付宝账号uid, 公共配置, 所有账号共用 */
        private Map<String, String> dingTalkAlipayUidMap = new LinkedHashMap<>();

        public boolean isAccountSwitchEnabled() {
            return accountSwitchEnabled;
        }

        public void setAccountSwitchEnabled(boolean accountSwitchEnabled) {
            this.accountSwitchEnabled = accountSwitchEnabled;
        }

        public boolean isUnlockAccountLimitEnabled() {
            return unlockAccountLimitEnabled;
        }

        public void setUnlockAccountLimitEnabled(boolean unlockAccountLimitEnabled) {
            this.unlockAccountLimitEnabled = unlockAccountLimitEnabled;
        }

        public boolean isKeepAliveAlipayEnabled() {
            return keepAliveAlipayEnabled;
        }

        public void setKeepAliveAlipayEnabled(boolean keepAliveAlipayEnabled) {
            this.keepAliveAlipayEnabled = keepAliveAlipayEnabled;
        }

        public int getKeepAliveIntervalMinutes() {
            return keepAliveIntervalMinutes;
        }

        public void setKeepAliveIntervalMinutes(int keepAliveIntervalMinutes) {
            this.keepAliveIntervalMinutes = Math.max(1, clampMinutes(keepAliveIntervalMinutes));
        }

        public int getAccountSwitchIntervalMinutes() {
            return accountSwitchIntervalMinutes;
        }

        public void setAccountSwitchIntervalMinutes(int accountSwitchIntervalMinutes) {
            this.accountSwitchIntervalMinutes = clampMinutes(accountSwitchIntervalMinutes);
        }

        public int getAccountSwitchRoundIntervalMinutes() {
            return accountSwitchRoundIntervalMinutes;
        }

        public void setAccountSwitchRoundIntervalMinutes(int accountSwitchRoundIntervalMinutes) {
            this.accountSwitchRoundIntervalMinutes = clampMinutes(accountSwitchRoundIntervalMinutes);
        }

        public int getAccountSwitchOvertimeLimitMinutes() {
            return accountSwitchOvertimeLimitMinutes;
        }

        public void setAccountSwitchOvertimeLimitMinutes(int accountSwitchOvertimeLimitMinutes) {
            this.accountSwitchOvertimeLimitMinutes = clampMinutes(accountSwitchOvertimeLimitMinutes);
        }

        public String getAccountSwitchFinalAccountUid() {
            return accountSwitchFinalAccountUid;
        }

        public void setAccountSwitchFinalAccountUid(String accountSwitchFinalAccountUid) {
            this.accountSwitchFinalAccountUid =
                    accountSwitchFinalAccountUid == null ? "" : accountSwitchFinalAccountUid;
        }

        public List<String> getAccountSwitchScheduleTimes() {
            return accountSwitchScheduleTimes;
        }

        public void setAccountSwitchScheduleTimes(List<String> accountSwitchScheduleTimes) {
            this.accountSwitchScheduleTimes = accountSwitchScheduleTimes == null
                    ? new ArrayList<>() : accountSwitchScheduleTimes;
        }

        public List<Account> getAccountSwitchAccounts() {
            return accountSwitchAccounts;
        }

        public List<Account> getSwitchEnabledAccounts() {
            List<Account> result = new ArrayList<>();
            for (Account account : accountSwitchAccounts) {
                if (account != null && account.isSwitchEnabled()) {
                    result.add(account);
                }
            }
            return result;
        }

        public void setAccountSwitchAccounts(List<Account> accountSwitchAccounts) {
            this.accountSwitchAccounts = accountSwitchAccounts == null
                    ? new ArrayList<>() : accountSwitchAccounts;
        }

        public Map<String, String> getDingTalkAlipayUidMap() {
            return dingTalkAlipayUidMap;
        }

        public void setDingTalkAlipayUidMap(Map<String, String> dingTalkAlipayUidMap) {
            this.dingTalkAlipayUidMap = dingTalkAlipayUidMap == null
                    ? new LinkedHashMap<>() : dingTalkAlipayUidMap;
        }

        public Snapshot copy() {
            Snapshot copy = new Snapshot();
            copy.accountSwitchEnabled = accountSwitchEnabled;
            copy.unlockAccountLimitEnabled = unlockAccountLimitEnabled;
            copy.keepAliveAlipayEnabled = keepAliveAlipayEnabled;
            copy.keepAliveIntervalMinutes = keepAliveIntervalMinutes;
            copy.accountSwitchIntervalMinutes = accountSwitchIntervalMinutes;
            copy.accountSwitchRoundIntervalMinutes = accountSwitchRoundIntervalMinutes;
            copy.accountSwitchOvertimeLimitMinutes = accountSwitchOvertimeLimitMinutes;
            copy.accountSwitchFinalAccountUid = accountSwitchFinalAccountUid;
            copy.accountSwitchScheduleTimes = new ArrayList<>(accountSwitchScheduleTimes);
            List<Account> list = new ArrayList<>();
            for (Account account : accountSwitchAccounts) {
                if (account != null) {
                    list.add(account.copy());
                }
            }
            copy.accountSwitchAccounts = list;
            copy.dingTalkAlipayUidMap = new LinkedHashMap<>(dingTalkAlipayUidMap);
            return copy;
        }
    }
}
