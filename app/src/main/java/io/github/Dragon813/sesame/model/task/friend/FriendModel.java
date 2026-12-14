package io.github.Dragon813.sesame.model.task.friend;

import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

import io.github.Dragon813.sesame.data.Model;
import io.github.Dragon813.sesame.data.ModelField;
import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.ModelGroup;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.ChoiceModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.EmptyModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.StringModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.TextModelField;
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.entity.AlipayUser;
import io.github.Dragon813.sesame.entity.FriendCleanupPending;
import io.github.Dragon813.sesame.entity.UserEntity;
import io.github.Dragon813.sesame.model.task.antForest.AntForestV2;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.FriendProbe;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.MessageUtil;
import io.github.Dragon813.sesame.util.Status;
import io.github.Dragon813.sesame.util.StringUtil;
import io.github.Dragon813.sesame.util.TimeUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

/**
 * 「好友」选项卡：加好友、好友清理、单向好友管理三块功能共用一份配置。
 *
 * <p>三块功能各有独立子开关，互不影响；关闭子开关时对应配置仅保存不执行。
 */
public class FriendModel extends ModelTask {

    private static final String TAG = "FriendModel";

    private static final File DELETE_LOG_FILE = new File(FileUtil.MAIN_DIRECTORY_FILE, "friendDeleteLog.txt");

    /** 设置页点击「强制执行」后落下的一次性标记，供支付宝进程内的任务读取 */
    private static final File FORCE_CLEANUP_FLAG = new File(FileUtil.MAIN_DIRECTORY_FILE, "friendForceCleanup.flag");

    private static final String MANAGE_DAILY_FLAG = "FriendModel::manageProbeDone";
    private static final String MANAGE_DELETE_COUNT = "FriendModel::delSingleDeleted";

    private BooleanModelField addEnable;
    private BooleanModelField cleanupEnable;
    private BooleanModelField manageEnable;

    private TextModelField contactsStats;

    private BooleanModelField sourceGroup;
    private SelectModelField groupIds;
    private BooleanModelField sourceFish;
    private BooleanModelField sourcePvp;
    private BooleanModelField sourcePk;
    private BooleanModelField sourceOther;
    private BooleanModelField sourcePhoneSearch;
    private BooleanModelField sourceContacts;

    /** 预置的打招呼文案：页面上只显示这一串，用户可以用 | 自己增删。 */
    public static final String DEFAULT_GREETINGS =
            "捕获一只同类，申请入伙～|冒昧冒泡，想解锁你的好友列表|莫名眼缘，想来认识下你|"
                    + "前来串门，可否有幸成为列表好友|捕捉有趣灵魂，前来组队交友|人海相逢，浅浅打个招呼";

    private StringModelField greetingTemplates;
    private IntegerModelField startHour;
    private IntegerModelField intervalMaxMin;
    private IntegerModelField dailyLimit;
    private IntegerModelField failPauseMin;
    private IntegerModelField maxFailPerDay;

    private BooleanModelField filterNoAvatar;
    private BooleanModelField filterNotRealName;
    private BooleanModelField filterProtected;
    private BooleanModelField filterNoGender;
    private ChoiceModelField targetGender;
    private IntegerModelField minForestEnergy;

    private BooleanModelField contactsSearchOnly;
    private BooleanModelField contactsCommonOnly;
    private BooleanModelField contactPrefixEnabled;
    private StringModelField contactPrefix;

    private BooleanModelField dryRun;
    private BooleanModelField shieldEnable;
    private IntegerModelField shieldHours;
    private BooleanModelField weekEnable;
    private IntegerModelField weekEnergy;
    private BooleanModelField avgEnable;
    private IntegerModelField avgEnergy;
    private BooleanModelField totalEnable;
    private IntegerModelField totalEnergy;
    private SelectModelField whiteList;
    private IntegerModelField maxPerDay;
    private IntegerModelField keepMin;
    private IntegerModelField retryIntervalMin;
    private IntegerModelField retryCount;

    private BooleanModelField delSingleDeleted;

    /** 「强制执行」按钮：让好友清理跳过今日/本周已扫描标记 */
    private volatile boolean forceCleanupNextRun = false;

    @Override
    public String getName() {
        return "好友";
    }

    @Override
    public ModelGroup getGroup() {
        return ModelGroup.FRIEND;
    }

    @Override
    public ModelFields getFields() {
        ModelFields modelFields = new ModelFields();

        // ================= 自动加好友 =================
        modelFields.addField(addEnable = new BooleanModelField("addEnable", "自动加好友 | 开关", false));
        // ---- 来源 ----
        modelFields.addField(sourceGroup = new BooleanModelField("sourceGroup", "来源 | 群好友（需先刷新群列表）", false));
        modelFields.addField(groupIds = new SelectModelField("groupList", "来源 | 选择允许加人的群",
                new LinkedHashSet<>(), () -> FriendGroupRpcCall.listGroups()));
        modelFields.addField(sourceFish = new BooleanModelField("sourceFish", "来源 | AI摸鱼", true));
        modelFields.addField(sourcePvp = new BooleanModelField("sourcePvp", "来源 | 1v1", true));
        modelFields.addField(sourcePk = new BooleanModelField("sourcePk", "来源 | PK榜", true));
        modelFields.addField(sourceOther = new BooleanModelField("sourceOther", "来源 | 其他功能好友", true));
        // ---- 招呼文案 ----
        modelFields.addField(greetingTemplates = new StringModelField("greetingTemplates", "文案 | 加好友打招呼内容",
                DEFAULT_GREETINGS));
        // ---- 频率控制 ----
        modelFields.addField(startHour = new IntegerModelField("startHour", "节奏 | 每天几点后开始（0-23）", 0, 0, 23));
        modelFields.addField(intervalMaxMin = new IntegerModelField("intervalMaxMin", "节奏 | 加一个好友后间隔（分钟，0=连续加）", 10, 0, 1440));
        modelFields.addField(dailyLimit = new IntegerModelField("dailyLimit", "节奏 | 每日尝试上限（人）", 40, 1, 200));
        modelFields.addField(failPauseMin = new IntegerModelField("failPauseMin", "节奏 | 失败后暂停（分钟）", 2, 1, 10));
        modelFields.addField(maxFailPerDay = new IntegerModelField("maxFailPerDay", "节奏 | 每日失败上限（次）", 5, 1, 10));
        // ---- 发送前条件 ----
        modelFields.addField(filterNoAvatar = new BooleanModelField("filterNoAvatar", "条件 | 跳过无头像", true));
        modelFields.addField(filterNotRealName = new BooleanModelField("filterNotRealName", "条件 | 跳过未实名", false));
        modelFields.addField(filterProtected = new BooleanModelField("filterProtected", "条件 | 跳过有森林保护罩", false));
        modelFields.addField(filterNoGender = new BooleanModelField("filterNoGender", "条件 | 跳过性别未公开", false));
        modelFields.addField(targetGender = new ChoiceModelField("targetGender", "条件 | 目标性别（已判定性别时生效）", 0,
                new String[]{"不限", "只加男", "只加女"}));
        modelFields.addField(minForestEnergy = new IntegerModelField("minForestEnergy", "条件 | 森林总能量低于多少g跳过（0=不限）", 0, 0, 1000000));
        // ---- 手机号 / 通讯录补充 ----
        modelFields.addField(sourcePhoneSearch = new BooleanModelField("sourcePhoneSearch", "通讯录 | 使用指定手机号搜索", false));
        modelFields.addField(sourceContacts = new BooleanModelField("sourceContacts", "通讯录 | 使用通讯录好友（手机号搜人）", false));
        modelFields.addField(contactsStats = new TextModelField("contactsStats", "通讯录 | 当前状态",
                FriendAddRunner.contactsSummary()));
        modelFields.addField(new EmptyModelField("contactsImport", "通讯录 | 导入TXT（一行一个手机号）",
                (Context ctx) -> {
                    String result = FriendAddRunner.importContacts();
                    refreshContactsStats();
                    Toast.makeText(ctx, result, Toast.LENGTH_LONG).show();
                }));
        modelFields.addField(new EmptyModelField("contactsGenerate", "通讯录 | 生成号码（前缀 + 000~999）",
                this::showGenerateContactsDialog));
        modelFields.addField(new EmptyModelField("contactsClear", "通讯录 | 清空（备用池保留）",
                (Context ctx) -> {
                    String result = FriendAddRunner.clearContacts();
                    refreshContactsStats();
                    Toast.makeText(ctx, result, Toast.LENGTH_LONG).show();
                }));
        modelFields.addField(contactsSearchOnly = new BooleanModelField("contactsSearchOnly", "通讯录 | 只搜索不加好友", false));
        modelFields.addField(contactsCommonOnly = new BooleanModelField("contactsCommonOnly", "通讯录 | 只加常用账号", false));
        modelFields.addField(contactPrefixEnabled = new BooleanModelField("contactPrefixEnabled", "通讯录 | 使用前缀生成的号码", false));
        modelFields.addField(contactPrefix = new StringModelField("contactPrefix", "通讯录 | 号码前缀（前 8 位）", "13980853"));
        modelFields.addField(new EmptyModelField("clearAddInterval", "自动加好友 | 清除加好友间隔", () -> {
            FriendAddRunner.clearIntervalGate();
            Log.record("自动加友⚡已清除加好友间隔门槛");
        }));
        sourceOther.setDescription("好友推荐 + 蚂蚁庄园排行榜 + 蚂蚁海洋排行榜 + 摆摊排行榜 + 甜品大战排行榜，一并开启或关闭");
        greetingTemplates.setDescription("前面会自动加「我是你的昵称，」，后面随机取一条。多条用 | 分隔，留空则只发「我是昵称，」");
        contactPrefix.setDescription("例如填 13980853，生成时自动补 000~999，凑成 13980853000 ~ 13980853999");
        filterNotRealName.setDescription("群好友来自本地通讯录，无法判定实名与性别，不会做这两项过滤");

        // ================= 好友清理 =================
        modelFields.addField(cleanupEnable = new BooleanModelField("cleanupEnable", "清理好友 | 开关", false));
        modelFields.addField(dryRun = new BooleanModelField("dryRun", "清理好友 | 只预演不删除", true));
        modelFields.addField(shieldEnable = new BooleanModelField("shieldEnable", "清理好友 | 保护罩剩余超时", false));
        modelFields.addField(shieldHours = new IntegerModelField("shieldHours", "清理好友 | 保护罩剩余超过（小时）", 72, 1, 720));
        modelFields.addField(weekEnable = new BooleanModelField("weekEnable", "清理好友 | 周末周偷取过低", false));
        modelFields.addField(weekEnergy = new IntegerModelField("weekEnergy", "清理好友 | 周偷取少于（g）", 0, 0, 100000)); 
        modelFields.addField(avgEnable = new BooleanModelField("avgEnable", "清理好友 | 日均收取过低", false));
        modelFields.addField(avgEnergy = new IntegerModelField("avgEnergy", "清理好友 | 日均收取少于（g）", 0, 0, 100000));
        modelFields.addField(totalEnable = new BooleanModelField("totalEnable", "清理好友 | 好友总能量过低", false));
        modelFields.addField(totalEnergy = new IntegerModelField("totalEnergy", "清理好友 | 好友总能量少于（g）", 0, 0, 1000000));
        modelFields.addField(whiteList = new SelectModelField("whiteList", "清理好友 | 白名单（永不删除）",
                new LinkedHashSet<>(), () -> AlipayUser.getList()));
        modelFields.addField(maxPerDay = new IntegerModelField("maxPerDay", "清理 | 每日最多删除（0=不限）", 10, 0, 100));
        modelFields.addField(keepMin = new IntegerModelField("keepMin", "清理 | 至少保留好友数", 50, 0, 10000));
        modelFields.addField(retryIntervalMin = new IntegerModelField("retryIntervalMin", "清理 | 删除失败重试间隔（分钟）", 1, 1, 10));
        modelFields.addField(retryCount = new IntegerModelField("retryCount", "清理 | 删除失败最多重试（次）", 2, 1, 5));
        modelFields.addField(new EmptyModelField("viewPendingList", "清理 | 查看待删除名单", this::showPendingDialog));
        modelFields.addField(new EmptyModelField("forceCleanup", "清理 | 强制执行立即重新扫描", () -> {
            forceCleanupNextRun = true;
            FileUtil.write2File("1", FORCE_CLEANUP_FLAG);
            Log.record("好友清理⚡已设置立即重新扫描，下次执行生效");
        }));

        // ================= 单向好友管理 =================
        modelFields.addField(manageEnable = new BooleanModelField("manageEnable", "单向好友 | 开关", false));
        modelFields.addField(new SelectModelField("singleDeletedList", "单向好友 | 待删除列表",
                new LinkedHashSet<>(), () -> AlipayUser.getList(ue -> {
            Integer fs = ue.getFriendStatus();
            return fs == null || fs != 1;
        })));
        modelFields.addField(delSingleDeleted = new BooleanModelField("delSingleDeleted", "单向好友 | 删除选中好友", false));

        // 展开/收起只保留两级：分组开关直接控制整组明细，二级与三级项目平铺在一起
        modelFields.bindParent("addEnable",
                "sourceGroup", "groupIds", "sourceFish", "sourcePvp", "sourcePk", "sourceOther",
                "greetingTemplates",
                "startHour", "intervalMaxMin", "dailyLimit", "failPauseMin", "maxFailPerDay",
                "filterNoAvatar", "filterNotRealName", "filterProtected", "filterNoGender",
                "targetGender", "minForestEnergy",
                "sourcePhoneSearch", "sourceContacts", "contactsStats", "contactsImport",
                "contactsGenerate", "contactsClear", "contactsSearchOnly", "contactsCommonOnly",
                "contactPrefixEnabled", "contactPrefix",
                "clearAddInterval");
        modelFields.bindParent("cleanupEnable",
                "dryRun", "shieldEnable", "shieldHours", "weekEnable", "weekEnergy",
                "avgEnable", "avgEnergy", "totalEnable", "totalEnergy",
                "whiteList", "maxPerDay", "keepMin", "retryIntervalMin", "retryCount",
                "viewPendingList", "forceCleanup");
        modelFields.bindParent("manageEnable", "singleDeletedList", "delSingleDeleted");
        return modelFields;
    }

    @Override
    public Boolean check() {
        return true;
    }

    @Override
    public void boot(ClassLoader classLoader) {
        super.boot(classLoader);
        // 森林模块关闭时也能独立查询 PK 榜 / 1v1
        io.github.Dragon813.sesame.model.task.antForest.AntForestRpcCall.init();
        // 提前挂上加好友参数捕获钩子：手动加好友也能在日志里看到真实请求参数
        FriendAddRunner.ensureCaptureHook();
        FriendProbe.probe(classLoader);
    }

    @Override
    public void run() {
        try {
            String selfId = UserIdMap.getCurrentUid();
            if (StringUtil.isEmpty(selfId)) {
                Log.record("自动加友⏭当前账号未识别，跳过");
                return;
            }
            // 支付宝进程可能一直持有启动时加载的旧字段值：执行前用磁盘配置校正一次，
            // 保证设置页上刚关掉的开关立即生效（只校正简单字段，不碰群列表等集合）
            syncSwitchesFromDisk(selfId);

            // 先做单向好友检测（很快），再让清理在子任务线程里等森林结束，最后跑加好友
            if (manageEnable.getValue() != null && manageEnable.getValue()) {
                runManage(selfId);
            }
            if (cleanupEnable.getValue() != null && cleanupEnable.getValue()) {
                addChildTask(new ChildModelTask("FriendCleanup", "好友清理", this::runCleanup));
            }
            if (addEnable.getValue() != null && addEnable.getValue()) {
                runAdd(selfId);
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "run err");
            Log.printStackTrace(TAG, t);
        }
    }

    // ================= 自动加好友 =================

    private void runAdd(String selfId) {
        int startHourValue = startHour.getValue() == null ? 0 : startHour.getValue();
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        if (hour < startHourValue) {
            Log.record("自动加友⏭未到开始时间 " + startHourValue + " 点，跳过");
            return;
        }
        FriendAddRunner.Options options = new FriendAddRunner.Options();
        options.selfId = selfId;
        // 好友推荐 + 庄园/海洋/摆摊/甜品榜合并成「其他功能好友」，开就一起抓
        boolean other = bool(sourceOther);
        options.sourceRecommend = other;
        options.sourceGroup = bool(sourceGroup);
        java.util.Set<String> selectedGroups = groupIds.getValue();
        options.groupIds = selectedGroups == null ? new LinkedHashSet<>() : new LinkedHashSet<>(selectedGroups);
        options.sourceFish = bool(sourceFish);
        options.sourcePvp = bool(sourcePvp);
        options.sourcePk = bool(sourcePk);
        options.sourceFarm = other;
        options.sourceOceanRank = other;
        options.sourceStall = other;
        options.sourceDessert = other;
        options.sourcePhoneSearch = bool(sourcePhoneSearch);
        options.sourceContacts = bool(sourceContacts);
        options.contactsSearchOnly = bool(contactsSearchOnly);
        options.contactsCommonOnly = bool(contactsCommonOnly);
        options.contactPrefixEnabled = bool(contactPrefixEnabled);
        options.contactPrefix = contactPrefix.getValue();
        options.intervalMaxMin = intValue(intervalMaxMin, 10);
        options.dailyLimit = intValue(dailyLimit, 40);
        options.failPauseMin = intValue(failPauseMin, 2);
        options.maxFailPerDay = intValue(maxFailPerDay, 5);
        options.filterNoAvatar = bool(filterNoAvatar);
        options.filterNotRealName = bool(filterNotRealName);
        options.filterProtected = bool(filterProtected);
        options.filterNoGender = bool(filterNoGender);
        options.targetGender = targetGender.getValue() == null ? 0 : targetGender.getValue();
        options.minForestEnergy = intValue(minForestEnergy, 0);
        options.greetingTemplates = greetingTemplates.getValue();
        FriendAddRunner.run(options);
    }

    // ================= 好友清理 =================

    private void runCleanup() {
        try {
            // 等森林任务结束，好友统计（周偷取/总能量）才是最新的一轮数据
            Model forestModel = Model.getModel(AntForestV2.class);
            if (forestModel instanceof ModelTask) {
                long waited = 0L;
                while (((ModelTask) forestModel).isRunning() && waited < 30 * 60_000L) {
                    TimeUtil.sleep(5000L);
                    waited += 5000L;
                }
            }
            boolean force = forceCleanupNextRun;
            forceCleanupNextRun = false;
            if (FORCE_CLEANUP_FLAG.exists()) {
                force = true;
                try {
                    FORCE_CLEANUP_FLAG.delete();
                }
                catch (Throwable ignored) {
                }
            }
            java.util.Set<String> whiteListValue = whiteList.getValue();
            java.util.Set<String> whiteListSet = whiteListValue == null
                    ? new LinkedHashSet<>() : new LinkedHashSet<>(whiteListValue);
            FriendCleanup.run(
                    bool(dryRun),
                    bool(shieldEnable), intValue(shieldHours, 72),
                    bool(weekEnable), intValue(weekEnergy, 0),
                    bool(avgEnable), intValue(avgEnergy, 0),
                    bool(totalEnable), intValue(totalEnergy, 0),
                    whiteListSet,
                    intValue(maxPerDay, 10), intValue(keepMin, 50),
                    intValue(retryIntervalMin, 1), intValue(retryCount, 2),
                    force,
                    FriendAddRunner::queryShieldRemainMs);
        }
        catch (Throwable t) {
            Log.error(TAG, "runCleanup err");
            Log.printStackTrace(TAG, t);
        }
    }

    private void showPendingDialog(Context ctx) {
        try {
            List<FriendCleanupPending> list = FriendCleanupPending.getList();
            if (list.isEmpty()) {
                Toast.makeText(ctx, "暂无待删除好友（请先以「只预演不删除」跑一轮好友清理）", Toast.LENGTH_LONG).show();
                return;
            }
            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (FriendCleanupPending p : list) {
                if (shown++ >= 100) {
                    sb.append("……其余 ").append(list.size() - 100).append(" 人未显示\n");
                    break;
                }
                sb.append(shown).append(". ").append(p.name);
                if (!StringUtil.isEmpty(p.reasons)) {
                    sb.append("（").append(p.reasons).append("）");
                }
                sb.append('\n');
            }
            new AlertDialog.Builder(ctx)
                    .setTitle("待删除好友（" + list.size() + "）")
                    .setMessage(sb.toString())
                    .setPositiveButton("关闭", null)
                    .show();
        }
        catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            Toast.makeText(ctx, "读取失败：" + t, Toast.LENGTH_LONG).show();
        }
    }

    private void showGenerateContactsDialog(Context ctx) {
        EditText editText = new EditText(ctx);
        editText.setInputType(InputType.TYPE_CLASS_NUMBER);
        editText.setHint("例如 13980853");
        String current = contactPrefix.getValue();
        editText.setText(current == null ? "" : current);
        new AlertDialog.Builder(ctx)
                .setTitle("生成通讯录号码")
                .setMessage("8 位手机号前缀 + 000~999，共 1000 个号码")
                .setView(editText)
                .setPositiveButton("生成", (dialog, which) -> {
                    String result = FriendAddRunner.generateContacts(editText.getText().toString());
                    refreshContactsStats();
                    Toast.makeText(ctx, result, Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void refreshContactsStats() {
        if (contactsStats != null) {
            contactsStats.setObjectValue(FriendAddRunner.contactsSummary());
        }
    }

    // ================= 单向好友管理 =================

    private void runManage(String selfId) {
        try {
            if (Status.hasFlagToday(MANAGE_DAILY_FLAG)) {
                return;
            }
            Status.flagToday(MANAGE_DAILY_FLAG);

            UserIdMap.initUser(selfId);
            List<UserEntity> allFriends = new ArrayList<>(UserIdMap.getUserEntityCollection());
            List<UserEntity> singleDeletedList = new ArrayList<>();
            int validCount = 0;
            for (UserEntity ue : allFriends) {
                Integer fs = ue.getFriendStatus();
                if (fs != null && fs == 1) {
                    validCount++;
                }
                else {
                    singleDeletedList.add(ue);
                }
            }

            Log.record("单向好友👋单向好友检测: 本地" + allFriends.size()
                    + "人，双向" + validCount + "人，单向" + singleDeletedList.size() + "人");
            appendDeleteLog("🔎 单向好友检测: 本地" + allFriends.size()
                    + "人#双向" + validCount + "#单向" + singleDeletedList.size());
            for (UserEntity sd : singleDeletedList) {
                appendDeleteLog("  ⚠️ 单向好友 | " + sd.getShowName() + " | userId=" + sd.getUserId()
                        + " | friendStatus=" + sd.getFriendStatus());
            }

            boolean deleteOn = bool(delSingleDeleted);
            appendDeleteLog(deleteOn ? "🟢 删除单删: 已开启" : "⚪️ 删除单删: 已关闭, 仅检测不删除");
            if (!deleteOn) {
                return;
            }
            if (singleDeletedList.isEmpty()) {
                appendDeleteLog("✅ 无非双向好友, 无需删除");
                return;
            }

            int todayCount = Status.getCountToday(MANAGE_DELETE_COUNT);
            if (todayCount >= 2) {
                appendDeleteLog("🛑 今日已执行" + todayCount + "次删除, 达到上限, 跳过");
                Log.record("单向好友👋今日已执行" + todayCount + "次删除，达到上限，跳过");
                return;
            }

            appendDeleteLog("📋 本轮删除: 待删" + singleDeletedList.size()
                    + "人 (今日第" + (todayCount + 1) + "/2次)");
            int successCount = 0;
            int failCount = 0;
            for (UserEntity ue : singleDeletedList) {
                try {
                    String account = ue.getAccount() == null ? "" : ue.getAccount();
                    String res = FriendManageRpcCall.handleFriendship(ue.getUserId(), account);
                    JSONObject jo = new JSONObject(res);
                    boolean ok = Boolean.TRUE.equals(MessageUtil.checkResultCode(TAG, jo));
                    if (!ok) {
                        if (jo.optBoolean("success")) {
                            ok = true;
                        }
                        Object rcObj = jo.opt("resultCode");
                        if (!ok && rcObj instanceof Number && ((Number) rcObj).intValue() == 100) {
                            ok = true;
                        }
                        Object errObj = jo.opt("error");
                        if (!ok && errObj instanceof Number && ((Number) errObj).intValue() == 100) {
                            ok = true;
                        }
                    }
                    if (ok) {
                        successCount++;
                        appendDeleteLog("✅ 删除成功 | " + ue.getShowName() + " | userId=" + ue.getUserId()
                                + " | account=" + account + " | 自动");
                        Log.other("单向好友👋删除单向好友[" + ue.getShowName() + "]成功");
                        UserIdMap.remove(ue.getUserId());
                    }
                    else {
                        failCount++;
                        String err = jo.optString("error", jo.optString("resultCode", "?"));
                        String msg = jo.optString("errorMessage", jo.optString("resultDesc", ""));
                        appendDeleteLog("❌ 删除失败 | " + ue.getShowName() + " | userId=" + ue.getUserId()
                                + " | err=" + err + " | msg=" + msg + " | 自动");
                        Log.record("单向好友👋删除失败[" + ue.getShowName() + "]#" + err + " " + msg);
                    }
                    TimeUtil.sleep(500L + (long) (Math.random() * 500));
                }
                catch (Throwable t) {
                    failCount++;
                    Log.printStackTrace(TAG, t);
                }
            }
            Log.record("单向好友👋删除完成：成功" + successCount + "，失败" + failCount
                    + "，总计" + singleDeletedList.size());
            Status.setCountToday(MANAGE_DELETE_COUNT, todayCount + 1);
        }
        catch (Throwable t) {
            Log.error(TAG, "runManage err");
            Log.printStackTrace(TAG, t);
        }
    }

    private static void appendDeleteLog(String line) {
        try {
            String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()).format(new Date());
            FileUtil.append2File(time + " " + line + "\n", DELETE_LOG_FILE);
        }
        catch (Throwable ignored) {
        }
    }

    // ================= 工具 =================

    private static boolean bool(BooleanModelField field) {
        return field != null && Boolean.TRUE.equals(field.getValue());
    }

    private static int intValue(IntegerModelField field, int def) {
        return field == null || field.getValue() == null ? def : field.getValue();
    }

    // ================= 磁盘配置校正 =================

    /**
     * 用磁盘上的账号配置校正本模块的开关字段。
     *
     * <p>实测支付宝进程会一直持有「启动时」加载的那份字段值，用户在设置页关掉某个开关后，
     * 运行中的进程仍然是旧值。这里在执行前以磁盘为准覆盖一次，保证界面上关掉就不再执行。
     */
    private void syncSwitchesFromDisk(String selfId) {
        try {
            String text = FileUtil.readFromFile(FileUtil.getConfigV2File(selfId));
            if (StringUtil.isEmpty(text)) {
                return;
            }
            JSONObject root = new JSONObject(text);
            JSONObject fields = root.optJSONObject("modelFieldsMap");
            JSONObject model = fields == null ? null : fields.optJSONObject("FriendModel");
            if (model == null) {
                return;
            }
            int changed = 0;
            changed += applyBool(model, "addEnable", addEnable);
            changed += applyBool(model, "sourceGroup", sourceGroup);
            changed += applyBool(model, "sourceFish", sourceFish);
            changed += applyBool(model, "sourcePvp", sourcePvp);
            changed += applyBool(model, "sourcePk", sourcePk);
            changed += applyBool(model, "sourceOther", sourceOther);
            changed += applyBool(model, "sourcePhoneSearch", sourcePhoneSearch);
            changed += applyBool(model, "sourceContacts", sourceContacts);
            changed += applyBool(model, "contactsSearchOnly", contactsSearchOnly);
            changed += applyBool(model, "contactsCommonOnly", contactsCommonOnly);
            changed += applyBool(model, "contactPrefixEnabled", contactPrefixEnabled);
            changed += applyBool(model, "filterNoAvatar", filterNoAvatar);
            changed += applyBool(model, "filterNotRealName", filterNotRealName);
            changed += applyBool(model, "filterProtected", filterProtected);
            changed += applyBool(model, "filterNoGender", filterNoGender);
            changed += applyBool(model, "cleanupEnable", cleanupEnable);
            changed += applyBool(model, "dryRun", dryRun);
            changed += applyBool(model, "shieldEnable", shieldEnable);
            changed += applyBool(model, "weekEnable", weekEnable);
            changed += applyBool(model, "avgEnable", avgEnable);
            changed += applyBool(model, "totalEnable", totalEnable);
            changed += applyBool(model, "manageEnable", manageEnable);
            changed += applyBool(model, "delSingleDeleted", delSingleDeleted);
            changed += applyInt(model, "startHour", startHour);
            changed += applyInt(model, "intervalMaxMin", intervalMaxMin);
            changed += applyInt(model, "dailyLimit", dailyLimit);
            changed += applyInt(model, "failPauseMin", failPauseMin);
            changed += applyInt(model, "maxFailPerDay", maxFailPerDay);
            changed += applyInt(model, "minForestEnergy", minForestEnergy);
            changed += applyInt(model, "targetGender", targetGender);
            changed += applyInt(model, "shieldHours", shieldHours);
            changed += applyInt(model, "weekEnergy", weekEnergy);
            changed += applyInt(model, "avgEnergy", avgEnergy);
            changed += applyInt(model, "totalEnergy", totalEnergy);
            changed += applyInt(model, "maxPerDay", maxPerDay);
            changed += applyInt(model, "keepMin", keepMin);
            changed += applyInt(model, "retryIntervalMin", retryIntervalMin);
            changed += applyInt(model, "retryCount", retryCount);
            changed += applyString(model, "greetingTemplates", greetingTemplates);
            changed += applyString(model, "contactPrefix", contactPrefix);
            if (changed > 0) {
                Log.record("自动加友🔄已按磁盘配置校正 " + changed + " 个开关");
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "syncSwitchesFromDisk err");
            Log.printStackTrace(TAG, t);
        }
    }

    private static int applyBool(JSONObject model, String code, ModelField<Boolean> field) {
        try {
            JSONObject node = model.optJSONObject(code);
            if (node == null || !node.has("value")) {
                return 0;
            }
            Object v = node.opt("value");
            if (!(v instanceof Boolean) || v.equals(field.getValue())) {
                return 0;
            }
            field.setObjectValue(v);
            return 1;
        }
        catch (Throwable t) {
            return 0;
        }
    }

    private static int applyInt(JSONObject model, String code, ModelField<Integer> field) {
        try {
            JSONObject node = model.optJSONObject(code);
            if (node == null || !node.has("value")) {
                return 0;
            }
            Object v = node.opt("value");
            if (!(v instanceof Number)) {
                return 0;
            }
            Integer nv = ((Number) v).intValue();
            if (nv.equals(field.getValue())) {
                return 0;
            }
            field.setObjectValue(nv);
            return 1;
        }
        catch (Throwable t) {
            return 0;
        }
    }

    private static int applyString(JSONObject model, String code, ModelField<String> field) {
        try {
            JSONObject node = model.optJSONObject(code);
            if (node == null || !node.has("value")) {
                return 0;
            }
            Object v = node.opt("value");
            if (!(v instanceof String) || v.equals(field.getValue())) {
                return 0;
            }
            field.setObjectValue(v);
            return 1;
        }
        catch (Throwable t) {
            return 0;
        }
    }
}
