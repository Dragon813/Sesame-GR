package io.github.Dragon813.sesame.data;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.StringUtil;

/**
 * 所有账号共用的全局配置，统一保存在 config/config_common.json。
 *
 * 该文件不区分账号，模块 App 与支付宝注入进程共用同一份：
 * accountSwitchEnabled                    是否开启自动切换登录账号
 * accountSwitchIntervalMinutes            切号间隔(分钟，0=任务完成立即切)
 * accountSwitchRoundIntervalMinutes       切号轮次间隔(分钟)
 * accountSwitchOvertimeLimitMinutes       到点延迟上限(分钟，默认5，0=到点立即强制切号；同时作用于单账号切号与轮次切换；对应间隔为0时不生效，必须等任务执行完)
 * accountSwitchAccounts                   账号列表，顺序即切号顺序；未勾选(switchEnabled=false)的账号不参与切换
 * accountSwitchFinalAccountUid            切号最终保持账号（一轮结束后切换到该账号等待轮次间隔）
 * accountSwitchScheduleTimes              切换账号定时执行时间点，如 ["0800","2000"]
 * autoSlideCaptchaEnabled                 自动验证(滑动和拼图)
 * unlockAccountLimitEnabled               解除登录账号数限制
 * keepAliveRimetEnabled                   保活 Rimet（钉钉 com.alibaba.android.rimet 未运行时尝试拉起）
 * keepAliveIntervalMinutes                保活检测间隔(分钟，默认30)
 *
 * 任意一项保存时都会把全部配置一起写回，避免多个字段分别落盘互相覆盖。
 */
public final class AccountSwitchConfig {

    public static final String FILE_NAME = "config_common.json";

    private static final String TAG = "AccountSwitchConfig";
    private static final int MAX_INTERVAL_MINUTES = 24 * 60;
    /** 后台检查配置文件修改时间的最小间隔，用于跨进程同步配置。 */
    private static final long FILE_POLL_INTERVAL_MILLIS = 1000L;

    private static final Object LOCK = new Object();

    private static volatile Snapshot cache;
    private static volatile long cacheModified = Long.MIN_VALUE;
    private static Thread fileWatcher;

    private AccountSwitchConfig() {
    }

    public static File getFile() {
        return new File(FileUtil.CONFIG_DIRECTORY_FILE, FILE_NAME);
    }

    /** 读取配置：纯内存快照，不做磁盘 IO；文件变化由后台线程刷新。 */
    public static Snapshot read() {
        return ensureLoaded().copy();
    }

    /** 开关类高频读取：直接返回内存快照，不复制账号列表。 */
    private static Snapshot peek() {
        return ensureLoaded();
    }

    /** 绕过缓存读取磁盘最新内容，用于跨进程写入前的读取。 */
    public static Snapshot readFresh() {
        synchronized (LOCK) {
            File file = getFile();
            Snapshot loaded = load(file);
            cache = loaded;
            cacheModified = file.exists() ? file.lastModified() : -1;
            startFileWatcherLocked();
            return loaded.copy();
        }
    }

    /** 首次读取时加载一次配置，之后全部走内存快照。 */
    private static Snapshot ensureLoaded() {
        Snapshot value = cache;
        if (value != null) {
            return value;
        }
        synchronized (LOCK) {
            if (cache == null) {
                File file = getFile();
                cache = load(file);
                cacheModified = file.exists() ? file.lastModified() : -1;
                startFileWatcherLocked();
            }
            return cache;
        }
    }

    /**
     * 启动后台文件监视：配置文件可能被模块 App 进程改写，
     * 这里按修改时间异步刷新内存快照，避免每次读取都在调用线程 stat 文件。
     */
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
                    // 单次刷新失败不影响后续轮询
                }
            }
        }, "AccountSwitchConfig-FileWatcher");
        watcher.setDaemon(true);
        fileWatcher = watcher;
        watcher.start();
    }

    private static void refreshFromDiskIfChanged() {
        File file = getFile();
        if (!file.exists() || file.lastModified() == cacheModified) {
            return;
        }
        synchronized (LOCK) {
            if (!file.exists() || file.lastModified() == cacheModified) {
                return;
            }
            cache = load(file);
            cacheModified = file.lastModified();
        }
    }

    public static boolean isAccountSwitchEnabled() {
        try {
            return peek().isAccountSwitchEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    public static int getAccountSwitchIntervalMinutes() {
        return read().getAccountSwitchIntervalMinutes();
    }

    public static int getAccountSwitchRoundIntervalMinutes() {
        return read().getAccountSwitchRoundIntervalMinutes();
    }

    public static boolean isAutoSlideCaptchaEnabled() {
        try {
            return peek().isAutoSlideCaptchaEnabled();
        } catch (Throwable t) {
            return true;
        }
    }

    public static boolean isUnlockAccountLimitEnabled() {
        try {
            return peek().isUnlockAccountLimitEnabled();
        } catch (Throwable t) {
            return true;
        }
    }

    public static List<Account> getAccountSwitchAccounts() {
        return read().getAccountSwitchAccounts();
    }

    /** 参与自动切换的账号（列表中勾选的），顺序即切换顺序。 */
    public static List<Account> getSwitchEnabledAccounts() {
        return read().getSwitchEnabledAccounts();
    }

    public static List<String> getAccountSwitchAccountUids() {
        List<String> uids = new ArrayList<>();
        for (Account account : read().getAccountSwitchAccounts()) {
            uids.add(account.getUid());
        }
        return uids;
    }

    public static synchronized boolean setAccountSwitchEnabled(boolean enabled) {
        Snapshot snapshot = readFresh();
        snapshot.setAccountSwitchEnabled(enabled);
        return write(snapshot);
    }

    public static synchronized boolean setAccountSwitchIntervalMinutes(int minutes) {
        Snapshot snapshot = readFresh();
        snapshot.setAccountSwitchIntervalMinutes(clampMinutes(minutes));
        return write(snapshot);
    }

    public static synchronized boolean setAccountSwitchRoundIntervalMinutes(int minutes) {
        Snapshot snapshot = readFresh();
        snapshot.setAccountSwitchRoundIntervalMinutes(clampMinutes(minutes));
        return write(snapshot);
    }

    public static int getAccountSwitchOvertimeLimitMinutes() {
        return read().getAccountSwitchOvertimeLimitMinutes();
    }

    public static synchronized boolean setAccountSwitchOvertimeLimitMinutes(int minutes) {
        Snapshot snapshot = readFresh();
        snapshot.setAccountSwitchOvertimeLimitMinutes(clampMinutes(minutes));
        return write(snapshot);
    }

    public static synchronized boolean setAutoSlideCaptchaEnabled(boolean enabled) {
        Snapshot snapshot = readFresh();
        snapshot.setAutoSlideCaptchaEnabled(enabled);
        return write(snapshot);
    }

    public static synchronized boolean setUnlockAccountLimitEnabled(boolean enabled) {
        Snapshot snapshot = readFresh();
        snapshot.setUnlockAccountLimitEnabled(enabled);
        return write(snapshot);
    }

    public static boolean isKeepAliveRimetEnabled() {
        try {
            return peek().isKeepAliveRimetEnabled();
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

    public static synchronized boolean setKeepAliveRimetEnabled(boolean enabled) {
        Snapshot snapshot = readFresh();
        snapshot.setKeepAliveRimetEnabled(enabled);
        boolean ok = write(snapshot);
        // 两侧保活开关统一：支付宝侧开关变化时同步写入钉钉侧配置
        try {
            io.github.Dragon813.sesame.dingtalk.account.DdAccountSwitchConfig.syncKeepAliveAlipayEnabled(enabled);
        } catch (Throwable ignored) {
        }
        return ok;
    }

    /** 仅同步保活开关到配置文件（供钉钉侧开关联动，避免与 setKeepAliveRimetEnabled 递归）。 */
    public static synchronized boolean syncKeepAliveRimetEnabled(boolean enabled) {
        Snapshot snapshot = readFresh();
        if (snapshot.isKeepAliveRimetEnabled() == enabled) {
            return true;
        }
        snapshot.setKeepAliveRimetEnabled(enabled);
        return write(snapshot);
    }

    public static synchronized boolean setKeepAliveIntervalMinutes(int minutes) {
        Snapshot snapshot = readFresh();
        snapshot.setKeepAliveIntervalMinutes(minutes);
        return write(snapshot);
    }

    public static String getAccountSwitchFinalAccountUid() {
        try {
            return read().getAccountSwitchFinalAccountUid();
        } catch (Throwable t) {
            return "";
        }
    }

    public static synchronized boolean setAccountSwitchFinalAccountUid(String uid) {
        Snapshot snapshot = readFresh();
        snapshot.setAccountSwitchFinalAccountUid(uid);
        return write(snapshot);
    }

    public static List<String> getAccountSwitchScheduleTimes() {
        return read().getAccountSwitchScheduleTimes();
    }

    public static synchronized boolean setAccountSwitchScheduleTimes(List<String> times) {
        Snapshot snapshot = readFresh();
        snapshot.setAccountSwitchScheduleTimes(normalizeScheduleTimes(times));
        return write(snapshot);
    }

    /** 按传入顺序整体替换账号列表（界面上下移动后保存）。 */
    public static synchronized boolean setAccountSwitchAccounts(List<Account> accounts) {
        Snapshot snapshot = readFresh();
        snapshot.setAccountSwitchAccounts(normalize(accounts));
        return write(snapshot);
    }

    /**
     * 把支付宝当前有登录状态的账号合并进配置：
     * 已有账号保持原位置和勾选状态，新账号追加到末尾；
     * 支付宝里已删除（无登录状态）的账号同步从配置中移除。
     */
    public static synchronized boolean mergeHostAccounts(List<Account> hostAccounts) {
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
            // 读取结果异常时不做清理，避免把配置误删
            return false;
        }
        Snapshot snapshot = readFresh();
        LinkedHashMap<String, Account> merged = new LinkedHashMap<>();
        boolean changed = false;
        for (Account account : snapshot.getAccountSwitchAccounts()) {
            if (account == null || !isValidUid(account.getUid())) {
                continue;
            }
            if (!hostUids.contains(account.getUid())) {
                // 支付宝已删除该账号的登录状态，配置里也一并移除
                Log.record("自动切号🔄️ 支付宝已无该账号登录状态，从配置移除: " + account.getUid());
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
                merged.put(host.getUid(), new Account(host.getUid(), host.getLoginId(), host.getName()));
                changed = true;
                continue;
            }
            if (!StringUtil.isEmpty(host.getLoginId())
                    && !host.getLoginId().equals(existing.getLoginId())) {
                existing.setLoginId(host.getLoginId());
                changed = true;
            }
            if (!StringUtil.isEmpty(host.getName()) && !host.getName().equals(existing.getName())) {
                existing.setName(host.getName());
                changed = true;
            }
        }
        // 常态保持账号被删除时清空，避免配置指向不存在的账号
        if (!StringUtil.isEmpty(snapshot.getAccountSwitchFinalAccountUid())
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
            // 文件不存在：先按空列表处理，支付宝登录账号由调度器在后台线程补全，
            // 避免在主线程/持锁状态下反射调用支付宝服务导致宿主卡死。
            return snapshot;
        }
        String text = FileUtil.readFromFile(file);
        if (StringUtil.isEmpty(text)) {
            return snapshot;
        }
        try {
            JSONObject json = new JSONObject(text);
            snapshot.setAccountSwitchEnabled(json.optBoolean("accountSwitchEnabled", false));
            snapshot.setAccountSwitchIntervalMinutes(
                    clampMinutes(json.optInt("accountSwitchIntervalMinutes", 0)));
            snapshot.setAccountSwitchRoundIntervalMinutes(
                    clampMinutes(json.optInt("accountSwitchRoundIntervalMinutes", 0)));
            snapshot.setAccountSwitchOvertimeLimitMinutes(
                    clampMinutes(json.optInt("accountSwitchOvertimeLimitMinutes", 5)));
            snapshot.setAutoSlideCaptchaEnabled(json.optBoolean("autoSlideCaptchaEnabled", true));
            snapshot.setUnlockAccountLimitEnabled(json.optBoolean("unlockAccountLimitEnabled", true));
            snapshot.setKeepAliveRimetEnabled(json.optBoolean("keepAliveRimetEnabled",
                    json.optBoolean("keepAliveDingTalkEnabled", true)));
            snapshot.setKeepAliveIntervalMinutes(json.optInt("keepAliveIntervalMinutes", 15));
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
            snapshot.setAccountSwitchScheduleTimes(scheduleTimes);
            JSONArray array = json.optJSONArray("accountSwitchAccounts");
            List<Account> accounts = new ArrayList<>();
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    Object item = array.opt(i);
                    if (item instanceof JSONObject) {
                        JSONObject object = (JSONObject) item;
                        Account account = new Account(
                                object.optString("uid", null),
                                object.optString("loginId", null),
                                object.optString("name", null));
                        // 旧配置没有该字段时默认勾选，保持原有行为
                        account.setSwitchEnabled(object.optBoolean("switchEnabled", true));
                        accounts.add(account);
                    } else if (item != null) {
                        accounts.add(new Account(String.valueOf(item), null, null));
                    }
                }
            }
            snapshot.setAccountSwitchAccounts(normalize(accounts));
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
            json.put("accountSwitchIntervalMinutes",
                    clampMinutes(snapshot.getAccountSwitchIntervalMinutes()));
            json.put("accountSwitchRoundIntervalMinutes",
                    clampMinutes(snapshot.getAccountSwitchRoundIntervalMinutes()));
            json.put("accountSwitchOvertimeLimitMinutes",
                    clampMinutes(snapshot.getAccountSwitchOvertimeLimitMinutes()));
            json.put("autoSlideCaptchaEnabled", snapshot.isAutoSlideCaptchaEnabled());
            json.put("unlockAccountLimitEnabled", snapshot.isUnlockAccountLimitEnabled());
            json.put("keepAliveRimetEnabled", snapshot.isKeepAliveRimetEnabled());
            json.put("keepAliveIntervalMinutes", snapshot.getKeepAliveIntervalMinutes());
            json.put("accountSwitchFinalAccountUid",
                    snapshot.getAccountSwitchFinalAccountUid());
            JSONArray scheduleArray = new JSONArray();
            for (String time : snapshot.getAccountSwitchScheduleTimes()) {
                scheduleArray.put(time);
            }
            json.put("accountSwitchScheduleTimes", scheduleArray);
            JSONArray array = new JSONArray();
            for (Account account : snapshot.getAccountSwitchAccounts()) {
                JSONObject object = new JSONObject();
                object.put("uid", account.getUid());
                object.put("switchEnabled", account.isSwitchEnabled());
                if (!StringUtil.isEmpty(account.getLoginId())) {
                    object.put("loginId", account.getLoginId());
                }
                if (!StringUtil.isEmpty(account.getName())) {
                    object.put("name", account.getName());
                }
                array.put(object);
            }
            json.put("accountSwitchAccounts", array);
            File file = getFile();
            boolean success = FileUtil.write2File(json.toString(2), file);
            if (success) {
                // 写入后立即更新内存快照，读侧不再需要任何磁盘检查；
                // 与后台文件监视共用 LOCK，避免旧内容覆盖刚写入的快照
                synchronized (LOCK) {
                    cache = snapshot.copy();
                    cacheModified = file.exists() ? file.lastModified() : -1;
                }
                cleanupLegacyFlagFiles();
            }
            return success;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#保存 config_common.json 失败", t);
            return false;
        }
    }

    /**
     * 清理旧版本用于保存全局开关的空标识文件（slide_captcha_on/_off 等）。
     * 这些值现在统一记录在 config_common.json 中。
     */
    private static void cleanupLegacyFlagFiles() {
        for (String name : new String[]{
                "slide_captcha_on", "slide_captcha_off",
                "unlock_account_limit_on", "unlock_account_limit_off"}) {
            File legacy = new File(FileUtil.CONFIG_DIRECTORY_FILE, name);
            if (legacy.exists() && !legacy.delete()) {
                Log.error(TAG + "#清理旧标识文件失败: " + legacy.getPath());
            }
        }
    }

    /** 过滤非法时间点并去重，保留用户输入顺序。支持 2/4/6 位：HH、HHmm、HHmmss。 */
    private static List<String> normalizeScheduleTimes(List<String> source) {
        List<String> result = new ArrayList<>();
        if (source == null) {
            return result;
        }
        for (String item : source) {
            if (item == null) {
                continue;
            }
            String time = item.trim();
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
                String loginId = StringUtil.isEmpty(account.getLoginId())
                        ? null : account.getLoginId().trim();
                String name = StringUtil.isEmpty(account.getName())
                        ? null : account.getName().trim();
                Account normalized = new Account(uid, loginId, name);
                normalized.setSwitchEnabled(account.isSwitchEnabled());
                unique.put(uid, normalized);
            }
        }
        return new ArrayList<>(unique.values());
    }

    private static boolean isValidUid(String uid) {
        if (StringUtil.isEmpty(uid) || uid.length() > 128) {
            return false;
        }
        for (int i = 0; i < uid.length(); i++) {
            char c = uid.charAt(i);
            boolean valid = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || c == '_' || c == '@' || c == '.' || c == '+' || c == ':' || c == '-';
            if (!valid) {
                return false;
            }
        }
        return true;
    }

    private static int clampMinutes(int minutes) {
        if (minutes < 0) {
            return 0;
        }
        return Math.min(minutes, MAX_INTERVAL_MINUTES);
    }

    /** 保活检测间隔最小 1 分钟。 */
    private static int clampKeepAliveMinutes(int minutes) {
        if (minutes < 1) {
            return 1;
        }
        return Math.min(minutes, MAX_INTERVAL_MINUTES);
    }

    public static final class Account {
        private String uid;
        private String loginId;
        private String name;
        /** 是否参与自动切换：列表里勾选的账号才会按顺序切换，未勾选的账号保留但不切换。 */
        private boolean switchEnabled = true;

        public Account() {
        }

        public Account(String uid, String loginId, String name) {
            this.uid = uid;
            this.loginId = loginId;
            this.name = name;
        }

        public String getUid() {
            return uid;
        }

        public void setUid(String uid) {
            this.uid = uid;
        }

        public String getLoginId() {
            return loginId;
        }

        public void setLoginId(String loginId) {
            this.loginId = loginId;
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

        public Account copy() {
            Account copy = new Account(uid, loginId, name);
            copy.switchEnabled = switchEnabled;
            return copy;
        }
    }

    public static final class Snapshot {
        private boolean accountSwitchEnabled;
        private int accountSwitchIntervalMinutes;
        private int accountSwitchRoundIntervalMinutes;
        private int accountSwitchOvertimeLimitMinutes = 5;
        private boolean autoSlideCaptchaEnabled = true;
        private boolean unlockAccountLimitEnabled = true;
        private boolean keepAliveRimetEnabled = true;
        private int keepAliveIntervalMinutes = 15;
        private String accountSwitchFinalAccountUid = "";
        private List<String> accountSwitchScheduleTimes = new ArrayList<>();
        private List<Account> accountSwitchAccounts = new ArrayList<>();

        public boolean isAccountSwitchEnabled() {
            return accountSwitchEnabled;
        }

        public void setAccountSwitchEnabled(boolean accountSwitchEnabled) {
            this.accountSwitchEnabled = accountSwitchEnabled;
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
            this.accountSwitchRoundIntervalMinutes =
                    clampMinutes(accountSwitchRoundIntervalMinutes);
        }

        public int getAccountSwitchOvertimeLimitMinutes() {
            return accountSwitchOvertimeLimitMinutes;
        }

        public void setAccountSwitchOvertimeLimitMinutes(int accountSwitchOvertimeLimitMinutes) {
            this.accountSwitchOvertimeLimitMinutes = clampMinutes(accountSwitchOvertimeLimitMinutes);
        }

        public boolean isAutoSlideCaptchaEnabled() {
            return autoSlideCaptchaEnabled;
        }

        public void setAutoSlideCaptchaEnabled(boolean autoSlideCaptchaEnabled) {
            this.autoSlideCaptchaEnabled = autoSlideCaptchaEnabled;
        }

        public boolean isUnlockAccountLimitEnabled() {
            return unlockAccountLimitEnabled;
        }

        public void setUnlockAccountLimitEnabled(boolean unlockAccountLimitEnabled) {
            this.unlockAccountLimitEnabled = unlockAccountLimitEnabled;
        }

        public boolean isKeepAliveRimetEnabled() {
            return keepAliveRimetEnabled;
        }

        public void setKeepAliveRimetEnabled(boolean keepAliveRimetEnabled) {
            this.keepAliveRimetEnabled = keepAliveRimetEnabled;
        }

        public int getKeepAliveIntervalMinutes() {
            return keepAliveIntervalMinutes;
        }

        public void setKeepAliveIntervalMinutes(int keepAliveIntervalMinutes) {
            this.keepAliveIntervalMinutes = clampKeepAliveMinutes(keepAliveIntervalMinutes);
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

        /** 参与自动切换的账号（勾选的），保持列表中的先后顺序。 */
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
            this.accountSwitchAccounts =
                    accountSwitchAccounts == null ? new ArrayList<>() : accountSwitchAccounts;
        }

        public Snapshot copy() {
            Snapshot copy = new Snapshot();
            copy.accountSwitchEnabled = accountSwitchEnabled;
            copy.accountSwitchIntervalMinutes = accountSwitchIntervalMinutes;
            copy.accountSwitchRoundIntervalMinutes = accountSwitchRoundIntervalMinutes;
            copy.accountSwitchOvertimeLimitMinutes = accountSwitchOvertimeLimitMinutes;
            copy.autoSlideCaptchaEnabled = autoSlideCaptchaEnabled;
            copy.unlockAccountLimitEnabled = unlockAccountLimitEnabled;
            copy.keepAliveRimetEnabled = keepAliveRimetEnabled;
            copy.keepAliveIntervalMinutes = keepAliveIntervalMinutes;
            copy.accountSwitchFinalAccountUid = accountSwitchFinalAccountUid;
            copy.accountSwitchScheduleTimes = new ArrayList<>(accountSwitchScheduleTimes);
            List<Account> list = new ArrayList<>();
            for (Account account : accountSwitchAccounts) {
                if (account != null) {
                    list.add(account.copy());
                }
            }
            copy.accountSwitchAccounts = list;
            return copy;
        }
    }
}
