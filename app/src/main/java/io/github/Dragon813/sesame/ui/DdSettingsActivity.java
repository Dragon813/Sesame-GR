package io.github.Dragon813.sesame.ui;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.GestureDetector;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.HorizontalScrollView;
import android.widget.HorizontalScrollView;
import android.widget.CompoundButton;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TabHost;
import android.widget.TabWidget;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import io.github.Dragon813.sesame.R;
import io.github.Dragon813.sesame.data.AccountSwitchConfig;
import io.github.Dragon813.sesame.data.ConfigV2;
import io.github.Dragon813.sesame.data.Model;
import io.github.Dragon813.sesame.data.ModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.MultilineStringModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.StringModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectAndCountModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectModelField;
import io.github.Dragon813.sesame.dingtalk.account.DdAccount;
import io.github.Dragon813.sesame.dingtalk.account.DdAccountSwitchConfig;
import io.github.Dragon813.sesame.dingtalk.cache.DdAvatarLoader;
import io.github.Dragon813.sesame.dingtalk.cache.DdGroupCache;
import io.github.Dragon813.sesame.dingtalk.config.DdCommonBooleanField;
import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.dingtalk.config.DdConfigV2;
import io.github.Dragon813.sesame.dingtalk.emotion.DdEmotionJournal;
import io.github.Dragon813.sesame.dingtalk.emotion.DdEnergyLogSync;
import io.github.Dragon813.sesame.dingtalk.emotion.DdVerifyStats;
import io.github.Dragon813.sesame.dingtalk.entry.DdHostEntry;
import io.github.Dragon813.sesame.dingtalk.host.DdCapture;
import io.github.Dragon813.sesame.dingtalk.log.DdRecord;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.dingtalk.water.DdWater;
import io.github.Dragon813.sesame.dingtalk.water.DdWaterFeedStore;
import io.github.Dragon813.sesame.entity.CooperateUser;
import io.github.Dragon813.sesame.model.normal.base.BaseModel;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.JsonUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.ToastUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

/**
 * 钉钉“贴贴浇水”配置页。
 *
 * <p>入口与“设置”一致: 主界面选择账号后进入, 配置按账号分文件保存。</p>
 */
@SuppressWarnings("deprecation")
public class DdSettingsActivity extends BaseActivity {

    private static final String ACTION_RELOAD = "com.alibaba.android.rimet.sesame.dd.reload";

    private static final String ACTION_RUN = "com.alibaba.android.rimet.sesame.dd.run";

    private static final String DINGTALK_PACKAGE = "com.alibaba.android.rimet";

    private static final String ALIPAY_PACKAGE = "com.eg.android.AlipayGphone";

    /** 设置页手动同步: 请求支付宝进程拉取能量动态, 并接收其回包 */
    private static final String ACTION_ALIPAY_ENERGY_DYNAMIC =
            "com.eg.android.AlipayGphone.sesame.energyDynamic";

    private static final String ACTION_ALIPAY_ENERGY_DYNAMIC_RESULT =
            "io.github.Dragon813.sesame.energyDynamic";

    private static final int EXPORT_REQUEST_CODE = 1;

    private static final int IMPORT_REQUEST_CODE = 2;

    private TabHost tabHost;

    /** 选项卡横向滚动容器, 选中项自动滚动到中间 */
    private HorizontalScrollView tabsScrollView;

    /** 内容区左右滑动切换选项卡的手势识别 */
    private GestureDetector swipeDetector;

    /** 本次手势已判定为左右滑动, 抬手时取消点击事件 */
    private boolean swipeSwitching;

    /** 右侧选项卡内容区的滚动容器, 切换选项卡时回到顶部 */
    private ScrollView svContent;

    /** 记录/运行/抓包页的追加刷新定时器与状态 */
    private final Handler logRefreshHandler = new Handler(Looper.getMainLooper());
    private Runnable logRefreshRunnable;
    private final List<LogTail> logTails = new ArrayList<>();

    /** 日志页筛选条 */
    private LinearLayout layoutDdLogFilter;
    private EditText etDdLogFilter;
    private TextView tvDdLogFilterStatus;
    private TextView btnDdLogFilterMode;
    private String ddLogFilterKeyword = "";
    private boolean ddLogFilterMatchAll = false;
    private static final int DD_LOG_TEXT_SIZE_STEP = 1;
    private static final int DD_LOG_TEXT_SIZE_MIN = 10;
    private static final int DD_LOG_TEXT_SIZE_MAX = 28;

    /** 进入页面后等待窗口获得焦点时, 对“基础”页做一次焦点/滚动复位 */
    private boolean pendingBasicFocusReset;

    /** 上次切换选项卡的时刻(uptimeMillis), 用于区分切换手势与切换后用户主动点击输入框 */
    private long tabSwitchUptime;

    /** 切换选项卡后用户是否已主动触摸界面; 为 true 时不再强行清焦点, 避免抢走用户正在输入的焦点 */
    private boolean userTouchedAfterTabSwitch;

    /** 选项卡切换后布局完成时的一次性焦点复位(布局完成时系统才会把焦点给到第一个输入框) */
    private android.view.ViewTreeObserver.OnGlobalLayoutListener focusResetLayoutListener;

    private String userId;

    /** 基础选项卡内的自动切号/登录上限配置容器 */
    private LinearLayout switchSectionContainer;

    /** 基础选项卡内的“钉钉账号 ↔ 支付宝账号”关联列表容器 */
    private LinearLayout accountMappingContainer;

    private String accountMappingFilter = "";

    private String userName;

    private DdConfig config;

    /** 基础选项卡“贴历史消息天数”输入框, 盲贴选“昨”时自动回填 */
    private EditText emotionHistoryDaysInput;

    /** 浇水列表字段: 编辑的是字段内部副本, 保存时必须从这里取值 */
    private SelectAndCountModelField waterListField;

    private SelectAndCountModelField waterTotalListField;

    /** 专列浇水列表: 群 -> 累计总水量目标, 单日上限 500g, 跨天累计 */
    private SelectAndCountModelField specialWaterListField;

    /** 浇水未浇够提醒: 选择需要发送提醒的群 */
    private SelectModelField remindWaterGroupField;

    /** 上次保存后的配置快照, 用于判断是否真的有改动 */
    private String savedConfigJson;

    /** 自上次返回提示以来是否有配置成功落盘, 用于补偿静默保存时未显示的提示。 */
    private boolean configSavedSinceLastBack;

    private LinearLayout groupListContainer;

    /** 本次页面会话已尝试过头像获取的群, 防止宿主不返回头像时反复请求 */
    private final Set<String> avatarRequestedGroups = new HashSet<>();

    /** 钉钉进程成员缓存写入完成通知 */
    private BroadcastReceiver membersUpdatedReceiver;

    private String openMemberCid;

    private MemberAdapter openMemberAdapter;

    private DdConfig.Group openMemberGroup;

    private String openWaterCid;

    private MemberAdapter openWaterAdapter;

    private DdConfig.Group openWaterGroup;

    private ListView openWaterListView;

    /** 模式切换后，首个异步回包到达时再次置顶。 */
    private boolean openWaterModeSwitchPending;

    private TextView openWaterStatus;

    private static final int WATER_MODE_DETAIL = 0;

    private static final int WATER_MODE_DAILY = 1;

    private static final int WATER_MODE_TOTAL = 2;

    /** 当前弹窗三选一: 明细 / 日榜 / 总榜 */
    private int openWaterMode = WATER_MODE_DAILY;

    /** 当前查询批次的浇水时间明细, 分页结果统一按时间倒序排列 */
    private final List<MemberItem> openWaterFeedItems = new ArrayList<>();

    private final Set<String> openWaterFeedKeys = new HashSet<>();

    private int openWaterFeedNextPage = 1;

    private int openWaterFeedPageSize;

    private long openWaterFeedRequestId;

    private long openWaterFeedLoadedAt;

    private boolean openWaterFeedLoading;

    private boolean openWaterFeedHasMore = true;

    private String openWaterFeedError = "";

    private int openWaterFeedServerAdded;

    /** “TA贴”选项卡的群列表容器 */
    private LinearLayout taGroupListContainer;

    private String openTaMemberCid;

    private MemberAdapter openTaMemberAdapter;

    private DdConfig.Group openTaMemberGroup;

    /** “应贴”选项卡的群列表容器 */
    private LinearLayout beGroupListContainer;

    /** 应贴页差异树: 展开状态与当天互贴数据缓存, 键为 cid|give / cid|recv / cid|give|uid */
    private final Set<String> beDiffExpanded = new HashSet<>();

    private final Set<String> beDiffMemberExpanded = new HashSet<>();

    /** 应贴差异树第四层(单条贴贴记录)展开状态, 键为 cid|give|uid|otherUid */
    private final Set<String> beDiffGiftExpanded = new HashSet<>();

    /** 应贴按消息查询: cid 展开消息列表, cid|messageId 展开单条贴贴明细。 */
    private final Set<String> beMessageExpanded = new HashSet<>();

    private final Set<String> beMessageGiftExpanded = new HashSet<>();

    private final Map<String, LinearLayout> beMessageListContainers = new LinkedHashMap<>();

    private final Map<String, LinearLayout> beMessageGiftContainers = new LinkedHashMap<>();

    private final Map<String, DdEmotionJournal.Interact> beInteractCache = new LinkedHashMap<>();

    /** 每个群的差异树收起动作, 切到其它群时用来收起非当前群的树 */
    private final Map<String, List<Runnable>> beDiffCollapsers = new LinkedHashMap<>();

    /** “盲贴”选项卡的群列表容器 */
    private LinearLayout blindGroupListContainer;

    /** 三个贴贴选项卡的群名模糊筛选关键字 */
    private String emotionGroupFilter = "";

    private String taGroupFilter = "";

    private String beGroupFilter = "";

    private String blindGroupFilter = "";

    /** “提醒”选项卡每日群发消息的群列表容器 */
    private LinearLayout dailyMsgGroupListContainer;

    /** “提醒”选项卡每日群发消息的群名筛选关键字 */
    private String dailyMsgGroupFilter = "";

    private String openBeMemberCid;

    private MemberAdapter openBeMemberAdapter;

    private DdConfig.Group openBeMemberGroup;

    /** “设置计划浇水”弹窗当前展示 */
    private String openPlanCid;

    private DdConfig.Group openPlanGroup;

    private MemberAdapter openPlanAdapter;

    private TextView openPlanStatus;

    /** 互贴详情弹窗当前展示: 群 + 选中的 pivot 成员 */
    private String openPairCid;

    private long openPairPivotUid;

    private DdConfig.Group openPairGroup;

    private MemberAdapter openPairAdapter;

    /** 核贴页: 汇总文字、群表容器与偏离间隔输入框 */
    private TextView verifyStatsView;

    private LinearLayout verifyGroupListContainer;

    private EditText verifyDeviationInput;

    /** 核贴页“同步支付宝数据”按钮, 同步期间禁用避免重复请求 */
    private Button verifySyncButton;

    /** 手动同步时实际查询的支付宝账号, 核贴按该账号过滤, 不要求与钉钉账号绑定关系一致 */
    private String verifyAlipayUid = "";

    private final Runnable verifySyncTimeoutRunnable = () -> {
        if (verifySyncButton != null) {
            verifySyncButton.setEnabled(true);
        }
        ToastUtil.show(DdSettingsActivity.this, "同步支付宝数据超时, 请确认支付宝正在运行");
    };

    private final Runnable verifyRefreshRunnable = () -> {
        applyVerifyDeviation();
        buildVerifyStats();
    };

    /** 核贴页当前展开的群与成员, 刷新统计后保持展开状态 */
    private final Set<String> expandedVerifyGroups = new HashSet<>();

    private final Set<String> expandedVerifyMembers = new HashSet<>();

    /** 统一管理延时刷新任务, 页面结束时移除, 避免回调操作已销毁的界面 */
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    @Override
    public String getBaseSubtitle() {
        return getString(R.string.dd_sticker_water);
    }

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        userId = null;
        userName = null;
        Intent intent = getIntent();
        if (intent != null) {
            userId = intent.getStringExtra("userId");
            userName = intent.getStringExtra("userName");
        }
        DdConfigV2.INSTANCE.load(userId);
        config = DdConfigV2.INSTANCE.toRuntimeConfig();
        savedConfigJson = JsonUtil.toFormatJsonString(DdConfigV2.INSTANCE);
        // 按当前账号真实群列表清理已退群的配置, 避免群列表里出现已退出的群
        pruneLeftGroups();
        // 首次使用补入内置默认角色组(用户清除后不再自动加回)
        seedDefaultRoleGroups();
        setContentView(R.layout.activity_dd_settings);
        setBaseSubtitleTextColor(ContextCompat.getColor(this, R.color.textColorPrimary));
        refreshSubtitleAccount();

        tabHost = findViewById(R.id.tab_dd_settings);
        svContent = findViewById(R.id.sv_dd_content);
        tabsScrollView = findViewById(R.id.sv_dd_tabs);
        initDdLogFilterViews();
        tabHost.setup();

        addTab("water", "要情", buildWaterTab());
        addTab("records", "记录", buildRecordsTab());
        addTab("runtime", "运行", buildRuntimeTab());
        addTab("verify", "核贴", buildVerifyTab());
        addTab("basic", "基础", buildBasicTab());
        addTab("remind", "提醒", buildRemindTab());
        addTab("watering", "浇水", buildWateringTab());
        addTab("blindEmotion", "盲贴", buildBlindEmotionTab());
        addTab("emotion", "互贴", buildEmotionTab());
        addTab("beEmotion", "应贴", buildBeEmotionTab());
        addTab("taEmotion", "贴情", buildTaEmotionTab());
        addTab("capture", "抓包", buildCaptureTab());
        // 进入“贴贴”页自动向钉钉进程刷新群列表, 不再放手动按钮
        tabHost.setOnTabChangedListener(tabTag -> {
            // 切换选项卡时静默保存, 避免切换后配置丢失
            saveQuietly();
            // 记录切换时刻: 之后用户再触摸界面就不再强行清焦点
            tabSwitchUptime = SystemClock.uptimeMillis();
            userTouchedAfterTabSwitch = false;
            updateTabTextColors();
            // TabWidget 可能在本回调之后才完成选中态切换, 再刷新一次确保颜色正确
            tabHost.post(this::updateTabTextColors);
            // 选中项滚动到选项卡区域正中间
            if (tabsScrollView != null) {
                tabsScrollView.post(this::centerCurrentTab);
            }
            // 切换选项卡时回到顶部; 记录/运行/抓包页则直接滚到日志末尾
            boolean logTab = isLogTab(tabTag);
            if (logTab) {
                applyDdLogTextSize();
                updateDdLogFilterStatus();
            } else {
                resetDdLogFilterOnLeave();
            }
            invalidateOptionsMenu();
            if (svContent != null) {
                if (logTab) {
                    svContent.post(() -> svContent.fullScroll(View.FOCUS_DOWN));
                    svContent.postDelayed(() -> svContent.fullScroll(View.FOCUS_DOWN), 200);
                } else {
                    svContent.scrollTo(0, 0);
                    svContent.post(() -> svContent.scrollTo(0, 0));
                }
            }
            if ("emotion".equals(tabTag)) {
                notifyDingTalk(DdHostEntry.ACTION_QUERY_GROUPS);
                uiHandler.postDelayed(this::buildGroupList, 1500);
            } else if ("blindEmotion".equals(tabTag)) {
                notifyDingTalk(DdHostEntry.ACTION_QUERY_GROUPS);
                buildBlindGroupList();
                uiHandler.postDelayed(this::buildBlindGroupList, 1500);
            } else if ("basic".equals(tabTag)) {
                refreshAccountSwitchSection();
                buildAccountMappingList();
            } else if ("taEmotion".equals(tabTag)) {
                notifyDingTalk(DdHostEntry.ACTION_QUERY_GROUPS);
                buildTaGroupList();
                uiHandler.postDelayed(this::buildTaGroupList, 1500);
            } else if ("verify".equals(tabTag)) {
                // 首次打开或从其它页切回时, 群和成员的展开状态全部收起
                expandedVerifyGroups.clear();
                expandedVerifyMembers.clear();
                buildVerifyStats();
            } else if ("beEmotion".equals(tabTag)) {
                // 首次打开或从其它页切回时收起差异树
                beDiffExpanded.clear();
                beDiffMemberExpanded.clear();
                beDiffGiftExpanded.clear();
                notifyDingTalk(DdHostEntry.ACTION_QUERY_GROUPS);
                buildBeGroupList();
                uiHandler.postDelayed(this::buildBeGroupList, 1500);
            } else if ("remind".equals(tabTag)) {
                notifyDingTalk(DdHostEntry.ACTION_QUERY_GROUPS);
                buildDailyMsgGroupList();
                uiHandler.postDelayed(this::buildDailyMsgGroupList, 1500);
            }
            // 所有非日志选项卡进入后都清掉输入框焦点(与“盲贴”一致), 避免键盘自动弹出、页面滚到输入框
            if (!logTab) {
                resetContentFocusAndScroll();
            }
        });
        tabHost.setCurrentTabByTag("basic");
        styleTabs();
        setupTabSwipe();
        // 首次进入默认展示“基础”, 同样需要清掉输入框默认焦点并回到顶部
        svContent.setFocusableInTouchMode(true);
        pendingBasicFocusReset = true;
        svContent.post(this::resetContentFocusAndScroll);
        registerMembersUpdatedReceiver();
    }

    /** 顶端选项卡: 圆角胶囊样式, 选中浅蓝底蓝字, 未选中透明灰字。 */
    private void styleTabs() {
        if (tabHost == null) {
            return;
        }
        TabWidget tabWidget = tabHost.getTabWidget();
        tabWidget.setStripEnabled(false);
        tabWidget.setDividerDrawable(null);
        tabWidget.setShowDividers(TabWidget.SHOW_DIVIDER_NONE);
        tabWidget.setPadding(0, 0, 0, 0);
        for (int i = 0; i < tabWidget.getChildCount(); i++) {
            styleTabView(tabWidget.getChildAt(i));
        }
        // 所有选项卡等宽, 视觉上左右平均分配
        int uniformWidth = 0;
        for (int i = 0; i < tabWidget.getChildCount(); i++) {
            uniformWidth = Math.max(uniformWidth, measureTabTextWidth(tabWidget.getChildAt(i)));
        }
        if (uniformWidth > 0) {
            uniformWidth += dp(16);
            for (int i = 0; i < tabWidget.getChildCount(); i++) {
                View tab = tabWidget.getChildAt(i);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(uniformWidth, dp(42));
                tab.setLayoutParams(lp);
            }
        }
        updateTabTextColors();
        tabWidget.requestLayout();
        if (tabsScrollView != null) {
            tabsScrollView.post(this::centerCurrentTab);
        }
    }

    /** 递归测量选项卡内文字宽度, 兼容指示器被包装成 ViewGroup 的情况。 */
    private int measureTabTextWidth(View view) {
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            CharSequence label = text.getText();
            return (int) Math.ceil(text.getPaint().measureText(
                    label == null ? "" : label.toString()));
        }
        if (view instanceof ViewGroup) {
            int max = 0;
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                max = Math.max(max, measureTabTextWidth(group.getChildAt(i)));
            }
            return max;
        }
        return 0;
    }

    /** 把当前选中的选项卡滚动到可视区域正中间。 */
    private void centerCurrentTab() {
        if (tabsScrollView == null || tabHost == null) {
            return;
        }
        TabWidget tabWidget = tabHost.getTabWidget();
        int index = tabHost.getCurrentTab();
        if (index < 0 || index >= tabWidget.getChildCount()) {
            return;
        }
        View tab = tabWidget.getChildAt(index);
        int viewport = tabsScrollView.getWidth();
        int tabWidth = tab.getWidth();
        if (viewport <= 0 || tabWidth <= 0) {
            return;
        }
        int target = tab.getLeft() + tabWidth / 2 - viewport / 2;
        int maxScroll = Math.max(0, tabWidget.getWidth() - viewport);
        tabsScrollView.smoothScrollTo(Math.max(0, Math.min(target, maxScroll)), 0);
    }

    /** 单个选项卡: 高度、内边距和文字字号, 兼容指示器被包装成 ViewGroup 的情况。 */
    private void styleTabView(View tab) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        params.setMargins(0, dp(3), 0, dp(2));
        tab.setLayoutParams(params);
        // 去掉主题自带的左右内边距, 让相邻标签文字尽量靠拢
        tab.setPadding(0, 0, 0, 0);
        tab.setMinimumWidth(0);
        applyTabTextStyle(tab, false);
    }

    /** 递归给选项卡内的文字设置字号与颜色, 避免指示器是复合布局时样式丢失。 */
    private void applyTabTextStyle(View view, boolean active) {
        int color = active ? ContextCompat.getColor(this, R.color.colorPrimary) : 0xFF666666;
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            text.setTextSize(17f);
            text.setGravity(Gravity.CENTER);
            text.setSingleLine(true);
            text.setIncludeFontPadding(false);
            text.setPadding(0, 0, 0, 0);
            text.setMinWidth(0);
            text.setMinimumWidth(0);
            text.setMinHeight(0);
            text.setMinimumHeight(0);
            text.setTextColor(color);
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                applyTabTextStyle(group.getChildAt(i), active);
            }
        }
    }

    private void updateTabTextColors() {
        if (tabHost == null) {
            return;
        }
        TabWidget tabWidget = tabHost.getTabWidget();
        for (int i = 0; i < tabWidget.getChildCount(); i++) {
            View tab = tabWidget.getChildAt(i);
            boolean active = i == tabHost.getCurrentTab();
            tab.setBackgroundResource(active ? R.drawable.bg_dd_tab_selected : 0);
            applyTabTextStyle(tab, active);
        }
        // 左右滑动切换后, 让当前选项卡保持在可见区域
        if (tabWidget.getParent() instanceof HorizontalScrollView) {
            View current = tabWidget.getChildAt(tabHost.getCurrentTab());
            if (current != null) {
                ((HorizontalScrollView) tabWidget.getParent())
                        .smoothScrollTo(Math.max(0, current.getLeft() - dp(16)), 0);
            }
        }
    }

    /** 内容区左右滑动切换上一个/下一个选项卡。 */
    private void setupTabSwipe() {
        swipeDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (e1 == null || e2 == null || tabHost == null) {
                    return false;
                }
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                // 以横向位移为主且速度足够, 避免误触垂直滚动
                if (Math.abs(dx) < dp(60) || Math.abs(dy) > Math.abs(dx) * 0.8f
                        || Math.abs(velocityX) < dp(200)) {
                    return false;
                }
                int count = tabHost.getTabWidget().getChildCount();
                int target = tabHost.getCurrentTab() + (dx < 0 ? 1 : -1);
                if (target < 0 || target >= count) {
                    return false;
                }
                swipeSwitching = true;
                tabHost.setCurrentTab(target);
                return true;
            }
        });
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            swipeSwitching = false;
            // 切换选项卡之后的新手势: 用户已主动操作界面, 后续延时复位不再抢焦点
            if (ev.getEventTime() > tabSwitchUptime + 30) {
                userTouchedAfterTabSwitch = true;
            }
        }
        if (swipeDetector != null) {
            swipeDetector.onTouchEvent(ev);
        }
        // 本次手势已判定为滑动: 把抬手事件换成取消, 避免子控件误触发点击
        if (swipeSwitching && (ev.getActionMasked() == MotionEvent.ACTION_UP
                || ev.getActionMasked() == MotionEvent.ACTION_CANCEL)) {
            swipeSwitching = false;
            MotionEvent cancel = MotionEvent.obtain(ev);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            boolean handled = super.dispatchTouchEvent(cancel);
            cancel.recycle();
            return handled;
        }
        return super.dispatchTouchEvent(ev);
    }

    private void addTab(String tag, String title, View content) {
        tabHost.addTab(tabHost.newTabSpec(tag).setIndicator(title).setContent(new TabHost.TabContentFactory() {
            @Override
            public View createTabContent(String tabTag) {
                return content;
            }
        }));
        // 新增选项卡后立即应用统一样式, 不依赖后续统一刷新
        int index = tabHost.getTabWidget().getChildCount() - 1;
        if (index >= 0) {
            styleTabView(tabHost.getTabWidget().getChildAt(index));
        }
    }

    private LinearLayout newContent() {
        LinearLayout layout = new LinearLayout(this);
        layout.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.START);
        // 选项卡根容器自身可获得焦点: 切换时系统会把焦点交给它, 而不是页内第一个输入框
        layout.setFocusableInTouchMode(true);
        return layout;
    }

    private TextView addTitle(LinearLayout parent, String text) {
        TextView title = new TextView(this);
        title.setText(text);
        title.setTextSize(16f);
        title.setPadding(0, 18, 0, 6);
        parent.addView(title);
        return title;
    }

    private View buildEmotionTab() {
        LinearLayout layout = newContent();
        TextView accountView = new TextView(this);
        accountView.setText("设置本账号给每个群成员每天贴贴的上限，和每个群成员给本账号贴贴的上限");
        accountView.setTextSize(13f);
        accountView.setPadding(0, 0, 0, 8);
        layout.addView(accountView);
        // 贴贴页已取消总开关, 由各群已配置成员数决定是否执行
        layout.addView(buildGroupFilterRow(emotionGroupFilter,
                s -> { emotionGroupFilter = s; }, this::buildGroupList));
        addGroupPicker(layout);
        return layout;
    }

    private View buildTaEmotionTab() {
        LinearLayout layout = newContent();
        TextView accountView = new TextView(this);
        accountView.setText("显示当天单个群成员被所有人贴的总数和所有人给其贴的总数，以及该群成员和每个成员的互贴情况");
        accountView.setTextSize(13f);
        accountView.setPadding(0, 0, 0, 8);
        layout.addView(accountView);
        layout.addView(buildGroupFilterRow(taGroupFilter,
                s -> { taGroupFilter = s; }, this::buildTaGroupList));
        taGroupListContainer = new LinearLayout(this);
        taGroupListContainer.setOrientation(LinearLayout.VERTICAL);
        layout.addView(taGroupListContainer);
        buildTaGroupList();
        // 进入页面即自动刷新群列表
        notifyDingTalk(DdHostEntry.ACTION_QUERY_GROUPS);
        uiHandler.postDelayed(this::buildTaGroupList, 2000);
        TextView hint = new TextView(this);
        hint.setText("点群查看成员; 点成员查看 TA 与群内其他人的互贴详情(仅统计当天)。");
        hint.setTextSize(12f);
        hint.setPadding(dp(12), dp(12), dp(12), dp(12));
        layout.addView(hint);
        return layout;
    }

    private View buildVerifyTab() {
        LinearLayout layout = newContent();
        TextView desc = new TextView(this);
        desc.setText("通过核对支付宝侧森林能量明细，贴贴能量及时间，确认钉钉侧收到的贴贴是否有效，下方设置时间间隔以毫秒为单位。");
        desc.setTextSize(13f);
        desc.setPadding(0, 0, 0, 8);
        layout.addView(desc);
        LinearLayout intervalRow = new LinearLayout(this);
        intervalRow.setOrientation(LinearLayout.HORIZONTAL);
        intervalRow.setGravity(Gravity.CENTER_VERTICAL);
        intervalRow.setPadding(0, 0, 0, 6);
        verifySyncButton = new Button(this);
        verifySyncButton.setText("同步\n支付宝数据");
        verifySyncButton.setTextSize(12f);
        verifySyncButton.setSingleLine(false);
        verifySyncButton.setGravity(Gravity.CENTER);
        verifySyncButton.setAllCaps(false);
        verifySyncButton.setBackgroundResource(R.drawable.bg_user_guide_button_primary);
        verifySyncButton.setTextColor(Color.WHITE);
        verifySyncButton.setMinWidth(0);
        verifySyncButton.setMinimumWidth(0);
        verifySyncButton.setMinHeight(dp(44));
        verifySyncButton.setMinimumHeight(dp(44));
        verifySyncButton.setPadding(dp(6), 0, dp(6), 0);
        verifySyncButton.setOnClickListener(v -> requestAlipayEnergySync());
        // 三个控件按 3:3:2 分配宽度, 按钮排第一列
        verifySyncButton.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f));
        intervalRow.addView(verifySyncButton);
        TextView label = new TextView(this);
        label.setText("判断偏离间隔\n(毫秒)");
        label.setTextSize(14f);
        label.setSingleLine(false);
        label.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f);
        labelParams.setMarginStart(dp(10));
        label.setLayoutParams(labelParams);
        intervalRow.addView(label);
        verifyDeviationInput = new EditText(this);
        styleRoundedInput(verifyDeviationInput);
        verifyDeviationInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        verifyDeviationInput.setSingleLine(true);
        verifyDeviationInput.setGravity(Gravity.CENTER);
        verifyDeviationInput.setText(String.valueOf(verifyDeviationMs()));
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f);
        inputParams.setMarginStart(dp(10));
        verifyDeviationInput.setLayoutParams(inputParams);
        verifyDeviationInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                uiHandler.removeCallbacks(verifyRefreshRunnable);
                uiHandler.postDelayed(verifyRefreshRunnable, 600L);
            }
        });
        intervalRow.addView(verifyDeviationInput);
        layout.addView(intervalRow);
        verifyStatsView = new TextView(this);
        verifyStatsView.setTextSize(12f);
        verifyStatsView.setPadding(0, 0, 0, 8);
        layout.addView(verifyStatsView);
        verifyGroupListContainer = new LinearLayout(this);
        verifyGroupListContainer.setOrientation(LinearLayout.VERTICAL);
        layout.addView(verifyGroupListContainer);
        buildVerifyStats();
        return layout;
    }

    /** 当前生效的判断偏离间隔(毫秒)。 */
    private int verifyDeviationMs() {
        int value = DdConfigV2.INSTANCE.getVerifyDeviationMs();
        return value >= 0 ? value : 800;
    }

    /** 把输入框里的偏离间隔写回配置, 输入非法时保持原值。 */
    private void applyVerifyDeviation() {
        if (verifyDeviationInput == null) {
            return;
        }
        int value;
        try {
            value = Integer.parseInt(verifyDeviationInput.getText().toString().trim());
        } catch (Throwable t) {
            return;
        }
        value = Math.max(0, Math.min(600000, value));
        if (DdConfigV2.INSTANCE.getVerifyDeviationMs() == value) {
            return;
        }
        DdConfigV2.INSTANCE.setVerifyDeviationMs(value);
        saveQuietly(false);
    }

    /** 通知支付宝进程拉取森林能量动态, 回包后再筛选支付宝日志同步到钉钉日志 */
    private void requestAlipayEnergySync() {
        if (verifySyncButton == null) {
            return;
        }
        verifySyncButton.setEnabled(false);
        ToastUtil.show(this, "正在同步支付宝数据…");
        try {
            Intent intent = new Intent(ACTION_ALIPAY_ENERGY_DYNAMIC);
            intent.setPackage(ALIPAY_PACKAGE);
            sendBroadcast(intent);
        } catch (Throwable t) {
            Log.printStackTrace(t);
            verifySyncButton.setEnabled(true);
            ToastUtil.show(this, "同步请求发送失败");
            return;
        }
        uiHandler.removeCallbacks(verifySyncTimeoutRunnable);
        uiHandler.postDelayed(verifySyncTimeoutRunnable, 30000L);
    }

    /** 支付宝侧能量动态拉取完成: 把支付宝日志中的贴贴能量记录补到钉钉日志并刷新核贴统计 */
    private void handleAlipayEnergyDynamicResult(Intent intent) {
        uiHandler.removeCallbacks(verifySyncTimeoutRunnable);
        if (verifySyncButton != null) {
            verifySyncButton.setEnabled(true);
        }
        if (!intent.getBooleanExtra("success", false)) {
            String message = intent.getStringExtra("message");
            ToastUtil.show(this, TextUtils.isEmpty(message) ? "支付宝数据同步失败" : message);
            return;
        }
        final int fetched = intent.getIntExtra("lines", 0);
        String syncedUid = intent.getStringExtra("uid");
        verifyAlipayUid = syncedUid == null ? "" : syncedUid.trim();
        new Thread(() -> {
            int appended = 0;
            try {
                appended = DdEnergyLogSync.sync(config.logKeepDays);
            } catch (Throwable t) {
                Log.printStackTrace(t);
            }
            final int added = appended;
            uiHandler.post(() -> {
                buildVerifyStats();
                ToastUtil.show(DdSettingsActivity.this,
                        "支付宝新增" + fetched + "条, 钉钉侧追加" + added + "条");
            });
        }, "dd-verify-sync").start();
    }

    /** 汇总当天收到的贴贴并按群展示核贴结果。 */
    private void buildVerifyStats() {
        if (verifyStatsView == null || verifyGroupListContainer == null
                || isFinishing() || isDestroyed()) {
            return;
        }
        // 核贴只统计当前账号仍在的群, 已退群的记录不再展示
        pruneLeftGroups();
        long selfUid = 0L;
        try {
            selfUid = DdAccount.load().optLong("uid", 0L);
        } catch (Throwable ignored) {
        }
        List<DdVerifyStats.Group> stats = DdVerifyStats.today(new ArrayList<>(config.groups),
                selfUid, verifyDeviationMs(), String.valueOf(selfUid), verifyAlipayUid);
        int total = 0;
        int energy = 0;
        int confirmed = 0;
        int unconfirmedEnergy = 0;
        int failed = 0;
        for (DdVerifyStats.Group stat : stats) {
            total += stat.totalCount;
            energy += stat.totalEnergy;
            confirmed += stat.confirmedCount;
            unconfirmedEnergy += stat.unconfirmedEnergy;
            failed += stat.failedCount;
        }
        verifyStatsView.setText("今日收到贴贴" + total + "条，贴贴能量" + energy
                + "g，核查确认" + confirmed + "条，未确认" + unconfirmedEnergy
                + "g，失败" + failed + "条。");
        verifyGroupListContainer.removeAllViews();
        if (stats.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无收到贴贴记录");
            empty.setTextSize(13f);
            empty.setPadding(dp(12), dp(12), dp(12), dp(12));
            verifyGroupListContainer.addView(empty);
            return;
        }
        for (DdVerifyStats.Group stat : stats) {
            verifyGroupListContainer.addView(createVerifyGroupBlock(stat));
        }
    }

    /** 群块: 群行 + 可展开的成员列表。 */
    private View createVerifyGroupBlock(DdVerifyStats.Group stat) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        LinearLayout memberList = new LinearLayout(this);
        memberList.setOrientation(LinearLayout.VERTICAL);
        boolean expanded = expandedVerifyGroups.contains(stat.cid);
        memberList.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (expanded) {
            fillVerifyMembers(stat, memberList);
        }
        View row = createVerifyGroupRow(stat);
        row.setOnClickListener(v -> {
            clearSearchFocus();
            boolean show = memberList.getVisibility() != View.VISIBLE;
            if (show) {
                expandedVerifyGroups.add(stat.cid);
                fillVerifyMembers(stat, memberList);
                memberList.setVisibility(View.VISIBLE);
            } else {
                expandedVerifyGroups.remove(stat.cid);
                memberList.setVisibility(View.GONE);
            }
        });
        block.addView(row);
        block.addView(memberList);
        return block;
    }

    /** 展开群后填充给我贴贴的成员, 按未确认条数降序。 */
    private void fillVerifyMembers(DdVerifyStats.Group stat, LinearLayout container) {
        container.removeAllViews();
        Map<Long, String> avatars = DdGroupCache.loadAvatars(stat.cid);
        for (DdVerifyStats.Member member : stat.members) {
            container.addView(createVerifyMemberBlock(stat, member, avatars));
        }
    }

    /** 成员块: 成员行 + 可展开的贴贴明细。 */
    private View createVerifyMemberBlock(DdVerifyStats.Group stat, DdVerifyStats.Member member,
                                         Map<Long, String> avatars) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(46));
        row.setPadding(dp(30), dp(8), dp(12), dp(8));
        row.setBackground(selectableBackground());
        ImageView avatar = new ImageView(this);
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(dp(32), dp(32));
        avatarParams.setMarginEnd(dp(10));
        avatar.setLayoutParams(avatarParams);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        DdAvatarLoader.loadMember(avatar, avatars.get(member.uid), member.name);
        row.addView(avatar);
        TextView name = new TextView(this);
        name.setText(member.name);
        name.setTextSize(13f);
        // 昵称最多两行, 超出用省略号
        name.setSingleLine(false);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(name);
        TextView detail = new TextView(this);
        detail.setText("已贴" + member.events.size() + "条/未确认" + member.unconfirmedCount + "条");
        detail.setTextSize(12f);
        detail.setPadding(dp(10), 0, 0, 0);
        row.addView(detail);
        LinearLayout eventList = new LinearLayout(this);
        eventList.setOrientation(LinearLayout.VERTICAL);
        String key = stat.cid + "|" + member.uid;
        boolean expanded = expandedVerifyMembers.contains(key);
        eventList.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (expanded) {
            fillVerifyEvents(member, eventList);
        }
        row.setOnClickListener(v -> {
            clearSearchFocus();
            boolean show = eventList.getVisibility() != View.VISIBLE;
            if (show) {
                expandedVerifyMembers.add(key);
                fillVerifyEvents(member, eventList);
                eventList.setVisibility(View.VISIBLE);
            } else {
                expandedVerifyMembers.remove(key);
                eventList.setVisibility(View.GONE);
            }
        });
        block.addView(row);
        block.addView(eventList);
        return block;
    }

    /** 填充单个成员给我贴贴的明细, 已确认绿色、未确认橙色、失败红色。 */
    private void fillVerifyEvents(DdVerifyStats.Member member, LinearLayout container) {
        container.removeAllViews();
        List<DdVerifyStats.Event> events = new ArrayList<>(member.events);
        Collections.sort(events, (a, b) -> Long.compare(a.time, b.time));
        SimpleDateFormat format = new SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault());
        for (DdVerifyStats.Event event : events) {
            TextView row = new TextView(this);
            String time = event.time > 0L ? format.format(new Date(event.time)) : "--:--:--";
            String status = event.confirmed ? "已确认" : (event.failed ? "失败" : "未确认");
            SpannableStringBuilder text = new SpannableStringBuilder();
            text.append(time).append("【").append(String.valueOf(event.energy)).append("g】");
            int start = text.length();
            text.append(status);
            int color = event.confirmed ? Color.parseColor("#2E7D32")
                    : (event.failed ? Color.parseColor("#D32F2F") : Color.parseColor("#EF6C00"));
            text.setSpan(new ForegroundColorSpan(color),
                    start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            row.setText(text);
            row.setTextSize(13f);
            row.setPadding(dp(72), dp(4), dp(12), dp(4));
            container.addView(row);
        }
    }

    /** 核贴群表的一行: 群头像 + 两行群名 + 未确认条数。 */
    private View createVerifyGroupRow(DdVerifyStats.Group stat) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));
        row.setPadding(dp(12), dp(12), dp(12), dp(12));
        row.setBackground(selectableBackground());
        ImageView avatar = new ImageView(this);
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(dp(40), dp(40));
        avatarParams.setMarginEnd(dp(10));
        avatar.setLayoutParams(avatarParams);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        DdAvatarLoader.loadGroup(avatar, stat.cid, stat.name);
        row.addView(avatar);
        TextView name = new TextView(this);
        name.setText(stat.name == null || stat.name.isEmpty() ? stat.cid : stat.name);
        name.setTextSize(14f);
        name.setSingleLine(false);
        name.setMaxLines(2);
        name.setEllipsize(null);
        name.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(name);
        TextView unconfirmed = new TextView(this);
        unconfirmed.setText("未确认：" + stat.unconfirmedCount);
        unconfirmed.setTextSize(12f);
        unconfirmed.setPadding(dp(12), 0, 0, 0);
        row.addView(unconfirmed);
        return row;
    }

    private View buildBeEmotionTab() {
        LinearLayout layout = newContent();
        TextView accountView = new TextView(this);
        accountView.setText("设置每天单个群成员在群内被贴的总数和贴别人的总数，可先定义群成员角色，分为贴收、收贴等，设置总应贴或收贴，可批量设置群成员计划互贴数，每日查贴用。");
        accountView.setTextSize(13f);
        accountView.setPadding(0, 0, 0, 8);
        layout.addView(accountView);
        // 所有群共用的角色组设置, 直接展示在页面上方
        layout.addView(createBeRolePanel());
        layout.addView(buildGroupFilterRow(beGroupFilter,
                s -> { beGroupFilter = s; }, this::buildBeGroupList));
        beGroupListContainer = new LinearLayout(this);
        beGroupListContainer.setOrientation(LinearLayout.VERTICAL);
        layout.addView(beGroupListContainer);
        buildBeGroupList();
        // 进入页面即自动刷新群列表
        notifyDingTalk(DdHostEntry.ACTION_QUERY_GROUPS);
        uiHandler.postDelayed(this::buildBeGroupList, 2000);
        TextView hint = new TextView(this);
        hint.setText("点群查看成员; 点成员分别设置“TA应贴别人总数/别人应贴TA总数”; "
                + "上方角色组所有群共用, 成员列表可勾选后一键设置角色; "
                + "同一行可设提醒时间范围与方式, 立即提醒发到群聊, 输出日志写入 water 日志。");
        hint.setTextSize(12f);
        hint.setPadding(dp(12), dp(12), dp(12), dp(12));
        layout.addView(hint);
        return layout;
    }

    private void buildBeGroupList() {
        // 数据缓存与收缩登记每次重建都要刷新, 展开状态只在切选项卡/进成员列表时清,
        // 否则进页面 1.5 秒后的自动刷新会把刚展开的树收起来
        beInteractCache.clear();
        beDiffCollapsers.clear();
        beMessageListContainers.clear();
        beMessageGiftContainers.clear();
        buildGroupListInto(beGroupListContainer, this::openBeMemberList, beGroupFilter, true, false);
    }

    /** “盲贴”选项卡: 每群今/昨 + 时间段 + 正则匹配，独立于全局贴历史消息天数配置。 */
    private View buildBlindEmotionTab() {
        LinearLayout layout = newContent();
        TextView accountView = new TextView(this);
        accountView.setText("今/昨按钮选择消息日期，再按指定时间给指定格式的消息贴贴指定的能量；日期不受“贴历史消息天数”限制。时间格式：开始时间-结束时间，例如08:00-10:00；消息正则样式：^\\d+$ 匹配纯数字消息，我的第\\d+条消息 匹配「我的第12条消息」，^帮我贴.*$ 匹配以「帮我贴」开头的消息，第(1|2|3)条 匹配「第1条/第2条/第3条」");
        accountView.setTextSize(13f);
        accountView.setPadding(0, 0, 0, 8);
        // 支持选择和复制, 方便把示例正则复制到输入框
        accountView.setTextIsSelectable(true);
        layout.addView(accountView);
        layout.addView(buildGroupFilterRow(blindGroupFilter,
                s -> { blindGroupFilter = s; }, this::buildBlindGroupList));
        blindGroupListContainer = new LinearLayout(this);
        blindGroupListContainer.setOrientation(LinearLayout.VERTICAL);
        layout.addView(blindGroupListContainer);
        buildBlindGroupList();
        // 进入页面即自动刷新群列表
        notifyDingTalk(DdHostEntry.ACTION_QUERY_GROUPS);
        uiHandler.postDelayed(this::buildBlindGroupList, 2000);
        return layout;
    }

    /** 切换选项卡时清除输入焦点并回到页面顶部, 避免自动滚动到搜索框。 */
    private void resetContentFocusAndScroll() {
        if (svContent == null) {
            return;
        }
        applyContentFocusReset();
        // 选项卡内容刚替换完时系统还会做一次焦点查找, 可能把焦点给到页内第一个输入框,
        // 因此在布局稳定后再复位几次; 用户已经点了界面就不再介入。
        svContent.post(this::applyContentFocusReset);
        svContent.postDelayed(() -> {
            if (!userTouchedAfterTabSwitch) {
                applyContentFocusReset();
            }
        }, 120);
        svContent.postDelayed(() -> {
            if (!userTouchedAfterTabSwitch) {
                applyContentFocusReset();
            }
        }, 350);
        svContent.postDelayed(() -> {
            if (!userTouchedAfterTabSwitch) {
                applyContentFocusReset();
            }
        }, 700);
        armLayoutFocusReset();
    }

    /**
     * 布局完成时再复位一次: 群列表等较重的选项卡布局晚于上面的定时复位,
     * 系统可能在这次布局里把焦点给到页内第一个输入框(如应贴页的角色组输入框)。
     */
    private void armLayoutFocusReset() {
        if (svContent == null) {
            return;
        }
        removeLayoutFocusReset();
        android.view.ViewTreeObserver observer = svContent.getViewTreeObserver();
        focusResetLayoutListener = new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                boolean touched = userTouchedAfterTabSwitch;
                removeLayoutFocusReset();
                if (!touched) {
                    applyContentFocusReset();
                }
            }
        };
        observer.addOnGlobalLayoutListener(focusResetLayoutListener);
    }

    private void removeLayoutFocusReset() {
        if (focusResetLayoutListener == null || svContent == null) {
            return;
        }
        android.view.ViewTreeObserver observer = svContent.getViewTreeObserver();
        if (observer.isAlive()) {
            observer.removeOnGlobalLayoutListener(focusResetLayoutListener);
        }
        focusResetLayoutListener = null;
    }

    /** 清掉当前选项卡内所有输入框焦点, 把焦点交给选项卡根容器(而不是第一个 EditText)并收起键盘。 */
    private void applyContentFocusReset() {
        if (svContent == null || isFinishing()) {
            return;
        }
        View focused = getCurrentFocus();
        if (focused instanceof EditText) {
            focused.clearFocus();
        }
        View content = tabHost == null ? null : tabHost.getCurrentView();
        clearInputFocus(content);
        View target = content != null ? content : svContent;
        target.setFocusableInTouchMode(true);
        target.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(target.getWindowToken(), 0);
        }
        svContent.scrollTo(0, 0);
    }

    /** 递归清除子树里的输入框焦点(焦点可能落在任意一个 EditText 上)。 */
    private void clearInputFocus(View root) {
        if (root == null) {
            return;
        }
        if (root instanceof EditText) {
            root.clearFocus();
            return;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                clearInputFocus(group.getChildAt(i));
            }
        }
    }

    private void buildBlindGroupList() {
        if (blindGroupListContainer == null || isFinishing() || isDestroyed()) {
            return;
        }
        // 正在编辑某个群的盲贴参数时不重建列表, 避免输入焦点和光标丢失
        View blindFocus = blindGroupListContainer.findFocus();
        if (blindFocus instanceof EditText && blindFocus.isShown()) {
            return;
        }
        DdAvatarLoader.refreshUrls();
        blindGroupListContainer.removeAllViews();
        Map<String, String> groups = mergedGroups();
        if (groups.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无群数据, 正在向钉钉请求群列表...");
            empty.setTextSize(13f);
            empty.setPadding(dp(12), dp(12), dp(12), dp(12));
            blindGroupListContainer.addView(empty);
            return;
        }
        String keyword = blindGroupFilter == null ? "" : blindGroupFilter.trim().toLowerCase();
        int matched = 0;
        for (Map.Entry<String, String> entry : groups.entrySet()) {
            String cid = entry.getKey();
            String name = entry.getValue().isEmpty() ? cid : entry.getValue();
            if (!keyword.isEmpty() && !name.toLowerCase().contains(keyword)) {
                continue;
            }
            matched++;
            blindGroupListContainer.addView(createBlindGroupBlock(ensureGroup(cid, name)));
        }
        if (matched == 0) {
            TextView empty = new TextView(this);
            empty.setText("没有匹配的群");
            empty.setTextSize(13f);
            empty.setPadding(dp(12), dp(12), dp(12), dp(12));
            blindGroupListContainer.addView(empty);
        }
    }

    /** 盲贴群块: 勾选框 + 群头像/名称, 今/昨按钮 + 时间/能量/正则输入和分隔线。 */
    private View createBlindGroupBlock(DdConfig.Group group) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));
        row.setPadding(dp(12), dp(12), dp(12), dp(12));
        CheckBox check = new CheckBox(this);
        check.setChecked(group.blindEmotionEnabled);
        LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        checkParams.setMarginEnd(dp(6));
        row.addView(check, checkParams);
        ImageView avatar = new ImageView(this);
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(dp(40), dp(40));
        avatarParams.setMarginEnd(dp(10));
        avatar.setLayoutParams(avatarParams);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        DdAvatarLoader.loadGroup(avatar, group.cid, group.name);
        row.addView(avatar);
        TextView title = new TextView(this);
        title.setText(group.name == null || group.name.isEmpty() ? group.cid : group.name);
        title.setTextSize(14f);
        title.setSingleLine(false);
        title.setMaxLines(2);
        title.setEllipsize(null);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(title);
        block.addView(row);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(8), 0, dp(8), dp(8));
        if (group.blindTimeRange == null || group.blindTimeRange.trim().isEmpty()) {
            group.blindTimeRange = "0:00-23:00";
        }
        TextView todayButton = addBlindDayButton(inputRow, "今", group.blindTodayEnabled,
                group.blindEmotionEnabled);
        TextView yesterdayButton = addBlindDayButton(inputRow, "昨", group.blindYesterdayEnabled,
                group.blindEmotionEnabled);
        EditText timeInput = addBlindInput(inputRow, group.blindTimeRange,
                "时间开始-时间结束", InputType.TYPE_CLASS_TEXT, 3f);
        EditText energyInput = addBlindInput(inputRow,
                group.blindEnergy > 0 ? String.valueOf(group.blindEnergy) : "",
                "能量", InputType.TYPE_CLASS_NUMBER, 1.2f);
        EditText regexInput = addBlindInput(inputRow, group.blindRegex,
                "消息正则", InputType.TYPE_CLASS_TEXT, 3.8f);
        bindBlindInput(timeInput, value -> group.blindTimeRange = value);
        bindBlindInput(energyInput, value -> {
            try {
                group.blindEnergy = Integer.parseInt(value.trim());
            } catch (Throwable ignored) {
                group.blindEnergy = 0;
            }
        });
        bindBlindInput(regexInput, value -> group.blindRegex = value);
        todayButton.setOnClickListener(v -> {
            group.blindTodayEnabled = !group.blindTodayEnabled;
            styleBlindDayButton(todayButton, group.blindTodayEnabled, group.blindEmotionEnabled);
        });
        yesterdayButton.setOnClickListener(v -> {
            group.blindYesterdayEnabled = !group.blindYesterdayEnabled;
            if (group.blindYesterdayEnabled) {
                // 盲贴选“昨”时, 贴历史消息天数至少要1天才成立; 取消选“昨”不改动该值
                ensureEmotionHistoryDaysAtLeastOne();
            }
            styleBlindDayButton(yesterdayButton, group.blindYesterdayEnabled, group.blindEmotionEnabled);
        });
        block.addView(inputRow);

        View divider = new View(this);
        // 比浅灰更清楚一档, 仍保持页面轻量分隔的观感
        divider.setBackgroundColor(0xFFBDBDBD);
        block.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        // 勾选后输入框才可编辑, 未勾选置灰
        setBlindInputsEnabled(group.blindEmotionEnabled, timeInput, energyInput, regexInput);
        check.setOnCheckedChangeListener((buttonView, isChecked) -> {
            group.blindEmotionEnabled = isChecked;
            setBlindInputsEnabled(isChecked, timeInput, energyInput, regexInput);
            styleBlindDayButton(todayButton, group.blindTodayEnabled, isChecked);
            styleBlindDayButton(yesterdayButton, group.blindYesterdayEnabled, isChecked);
        });
        return block;
    }

    private TextView addBlindDayButton(LinearLayout row, String text, boolean selected,
                                       boolean enabled) {
        TextView button = new TextView(this);
        button.setText(text);
        button.setTextSize(14f);
        button.setGravity(Gravity.CENTER);
        button.setPadding(0, 0, 0, 0);
        styleBlindDayButton(button, selected, enabled);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(20), dp(20));
        if (row.getChildCount() == 0) {
            params.setMargins(dp(4), 0, 0, 0);
        }
        row.addView(button, params);
        return button;
    }

    private void styleBlindDayButton(TextView button, boolean selected, boolean enabled) {
        button.setEnabled(enabled);
        button.setBackgroundColor(selected ? 0xFF1976D2 : 0xFFBDBDBD);
        button.setTextColor(selected ? 0xFFFFFFFF : 0xFF424242);
        button.setAlpha(enabled ? 1f : 0.5f);
    }

    private void setBlindInputsEnabled(boolean enabled, EditText... inputs) {
        for (EditText input : inputs) {
            input.setEnabled(enabled);
            input.setAlpha(enabled ? 1f : 0.5f);
        }
    }

    private EditText addBlindInput(LinearLayout row, String text, String hint, int inputType,
                                   float weight) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setTextSize(13f);
        input.setGravity(Gravity.CENTER);
        input.setInputType(inputType);
        input.setMinWidth(0);
        styleRoundedInput(input);
        input.setHint(hint);
        input.setHintTextColor(0xFF9E9E9E);
        if (text != null && !text.isEmpty()) {
            input.setText(text);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(dp(4), 0, dp(4), 0);
        row.addView(input, lp);
        return input;
    }

    private interface BlindFieldSetter {
        void set(String value);
    }

    private void bindBlindInput(EditText input, BlindFieldSetter setter) {
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                setter.set(s == null ? "" : s.toString());
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
            }
        });
    }

    private View buildWateringTab() {
        LinearLayout layout = newContent();
        // 公益林开关打开时才显示下面的三个浇水设置, 关闭时整体收起
        final LinearLayout wateringSettings = new LinearLayout(this);
        wateringSettings.setOrientation(LinearLayout.VERTICAL);
        // 三个设置作为公益林的子项缩进显示, 与开关行形成层级(与支付宝侧子项缩进量一致)
        wateringSettings.setPaddingRelative(dp(20), 0, 0, 0);
        ModelField<?> wateringField = DdConfigV2.INSTANCE.get(DdConfigV2.F_WATERING_ENABLED);
        final boolean wateringOn;
        if (wateringField instanceof BooleanModelField) {
            BooleanModelField booleanField = (BooleanModelField) wateringField;
            wateringOn = Boolean.TRUE.equals(booleanField.getValue());
            layout.addView(buildSwitchRow(booleanField.getName(), wateringOn,
                    (button, checked) -> {
                        booleanField.setObjectValue(checked);
                        wateringSettings.setVisibility(checked ? View.VISIBLE : View.GONE);
                        saveQuietly();
                    }));
        } else {
            wateringOn = false;
            layout.addView(buildFieldView(DdConfigV2.F_WATERING_ENABLED));
        }
        wateringSettings.setVisibility(wateringOn ? View.VISIBLE : View.GONE);
        waterListField = new SelectAndCountModelField("cooperateWaterList", "浇水 | 日浇水量列表",
                config.cooperateWaterList, this::cooperateGroupList, 500);
        wateringSettings.addView(compactWateringSettingRow(waterListField.getView(this)));
        waterTotalListField = new SelectAndCountModelField("cooperateWaterTotalLimitList",
                "浇水 | 总浇水量列表", config.cooperateWaterTotalLimitList, this::cooperateGroupList);
        wateringSettings.addView(compactWateringSettingRow(waterTotalListField.getView(this)));
        specialWaterListField = new SelectAndCountModelField("specialWaterList",
                "浇水 | 专列浇水起始车和上限", config.specialWaterList, this::cooperateGroupList);
        wateringSettings.addView(compactWateringSettingRow(specialWaterListField.getView(this)));
        layout.addView(wateringSettings);
        layout.addView(buildFieldView(DdConfigV2.F_SPECIAL_MAX_DEPTH));
        layout.addView(buildFieldView(DdConfigV2.F_SPECIAL_MAX_JOIN));
        layout.addView(createModelEntryRow("浇水 | 查询浇水情况", v -> showWaterGroupDialog()));
        layout.addView(createModelEntryRow("浇水 | 设置计划浇水情况", v -> showPlanGroupDialog()));
        layout.addView(createModelEntryRow("浇水 | 批量退群设置", v -> showBatchQuitDialog()));
        return layout;
    }

    /** 仅公益林三个子项：行高和间距对齐“查询浇水情况/设置计划浇水情况”。 */
    private View compactWateringSettingRow(View row) {
        row.setMinimumHeight(dp(48));
        ViewGroup.LayoutParams params = row.getLayoutParams();
        if (params instanceof LinearLayout.LayoutParams) {
            ((LinearLayout.LayoutParams) params).bottomMargin = dp(6);
            row.setLayoutParams(params);
        }
        return styleSimilarFieldRow(row);
    }

    /** 选择列表/单选/功能入口：字号对齐开关行，左侧与行内输入项对齐，不额外缩进。 */
    private View styleSimilarFieldRow(View row) {
        row.setPaddingRelative(0, row.getPaddingTop(), 0, row.getPaddingBottom());
        if (row instanceof Button) {
            ((Button) row).setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f);
        } else if (row instanceof ViewGroup && ((ViewGroup) row).getChildCount() > 0) {
            View first = ((ViewGroup) row).getChildAt(0);
            if (first instanceof TextView) {
                ((TextView) first).setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f);
            }
        }
        return row;
    }

    /** 与 SelectAndCountModelField 完全一致的行样式, 只是不带“已设置数”。 */
    private View createModelEntryRow(String titleText, View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.bottomMargin = dp(6);
        row.setLayoutParams(rowParams);
        // 不加外框背景, 与同页“浇水 | 日浇水量列表”等设置项保持一致
        row.setMinimumHeight(dp(48));
        row.setPaddingRelative(0, 0, 0, 0);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextColor(ContextCompat.getColor(this, R.color.colorPrimary));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(title);
        row.setOnClickListener(listener);
        return styleSimilarFieldRow(row);
    }

    private List<CooperateUser> cooperateGroupList() {
        List<CooperateUser> list = new ArrayList<>();
        Map<String, String> customIcons = DdGroupCache.loadGroupCustomIcons();
        Map<String, String> urls = DdGroupCache.loadAvatarUrls();
        for (Map.Entry<String, String> entry : mergedGroups().entrySet()) {
            CooperateUser user = new CooperateUser(entry.getKey(),
                    entry.getValue().isEmpty() ? entry.getKey() : entry.getValue());
            // 群头像: 专属 groupIcon 转出的 URL; 没有则由 IdAndName 走首字占位
            String icon = customIcons.get(entry.getKey());
            if (icon != null && !icon.isEmpty()) {
                String url = urls.get(icon);
                user.icon = url != null && !url.isEmpty() ? url
                        : (icon.startsWith("http") ? icon : null);
            }
            list.add(user);
        }
        return list;
    }

    /** 合种查询入口: 先列出合种群, 行样式与贴贴群列表一致。 */
    private void showWaterGroupDialog() {
        DdAvatarLoader.refreshUrls();
        List<DdConfig.Group> groups = new ArrayList<>();
        for (Map.Entry<String, String> entry : mergedGroups().entrySet()) {
            groups.add(ensureGroup(entry.getKey(),
                    entry.getValue().isEmpty() ? entry.getKey() : entry.getValue()));
        }
        GroupAdapter adapter = new GroupAdapter(groups);
        ListView listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setFastScrollEnabled(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listMaxHeight()));
        // 群名筛选行, 位于对话框“关闭”按钮上方
        content.addView(buildFilterRow(adapter, listView), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("浇水 | 查询浇水情况")
                .setView(content)
                .setPositiveButton(R.string.close, null)
                .create();
        listView.setOnItemClickListener((parent, view, position, id) -> {
            DdConfig.Group group = adapter.getItem(position);
            dialog.dismiss();
            uiHandler.post(() -> showWaterRankDialog(group));
        });
        dialog.show();
    }

    /** 计划浇水入口: 群列表与“查询浇水情况”一致, 点群进入成员计划设置。 */
    private void showPlanGroupDialog() {
        DdAvatarLoader.refreshUrls();
        List<DdConfig.Group> groups = new ArrayList<>();
        for (Map.Entry<String, String> entry : mergedGroups().entrySet()) {
            groups.add(ensureGroup(entry.getKey(),
                    entry.getValue().isEmpty() ? entry.getKey() : entry.getValue()));
        }
        GroupAdapter adapter = new GroupAdapter(groups);
        ListView listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setFastScrollEnabled(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listMaxHeight()));
        content.addView(buildFilterRow(adapter, listView), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("浇水 | 设置计划浇水情况")
                .setView(content)
                .setPositiveButton(R.string.close, null)
                .create();
        listView.setOnItemClickListener((parent, view, position, id) -> {
            DdConfig.Group group = adapter.getItem(position);
            dialog.dismiss();
            uiHandler.post(() -> openPlanMemberList(group));
        });
        dialog.show();
    }

    /** 浇水 | 批量退群设置: 勾选群后一键退出, 群主会被服务端拒绝并跳过。 */
    private void showBatchQuitDialog() {
        if (!isCurrentAccountConfig()) {
            ToastUtil.show(this, "批量退群仅支持钉钉当前登录账号，请先切换到该账号");
            return;
        }
        DdAvatarLoader.refreshUrls();
        List<DdConfig.Group> groups = new ArrayList<>();
        for (Map.Entry<String, String> entry : mergedGroups().entrySet()) {
            DdConfig.Group group = new DdConfig.Group();
            group.cid = entry.getKey();
            group.name = entry.getValue().isEmpty() ? entry.getKey() : entry.getValue();
            groups.add(group);
        }
        if (groups.isEmpty()) {
            ToastUtil.show(this, "暂无群列表，请先刷新群列表");
            return;
        }
        BatchQuitAdapter adapter = new BatchQuitAdapter(groups);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        // 标题下方的小字: 群总数与已勾选数量
        TextView summary = new TextView(this);
        summary.setTextSize(12f);
        summary.setTextColor(0xFF757575);
        summary.setPadding(dp(16), 0, dp(16), dp(4));
        content.addView(summary);
        Runnable refreshSummary = () -> summary.setText("目前群数量" + groups.size()
                + "，已选择要退群数量" + adapter.getSelectedCount());
        ListView listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setFastScrollEnabled(true);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            adapter.toggle(adapter.getItem(position).cid);
            adapter.notifyDataSetChanged();
            refreshSummary.run();
        });
        // 全选 / 反选只作用于当前筛选出的群
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setPadding(dp(8), 0, dp(8), dp(4));
        LinearLayout.LayoutParams buttonLp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        buttonLp.setMargins(dp(4), 0, dp(4), 0);
        TextView selectAll = buildFilterButton("全选", false);
        selectAll.setOnClickListener(v -> {
            adapter.selectAllFiltered();
            adapter.notifyDataSetChanged();
            refreshSummary.run();
        });
        buttons.addView(selectAll, buttonLp);
        TextView invert = buildFilterButton("反选", false);
        invert.setOnClickListener(v -> {
            adapter.invertFiltered();
            adapter.notifyDataSetChanged();
            refreshSummary.run();
        });
        buttons.addView(invert, buttonLp);
        TextView confirm = buildFilterButton("确认", true);
        buttons.addView(confirm, buttonLp);
        content.addView(buttons);
        content.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listMaxHeight()));
        refreshSummary.run();
        content.addView(buildFilterRow(adapter, listView), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("浇水 | 批量退群设置")
                .setView(content)
                .setNegativeButton(R.string.close, null)
                .create();
        // 点“确认”只刷新界面, 真正执行在关闭弹窗时
        confirm.setOnClickListener(v -> {
            adapter.notifyDataSetChanged();
            refreshSummary.run();
            ToastUtil.show(this, "已确认勾选 " + adapter.getSelectedCount() + " 个群，关闭后执行退群");
        });
        boolean[] submitted = {false};
        dialog.setOnDismissListener(d -> {
            if (submitted[0]) {
                return;
            }
            List<String> selected = adapter.getSelected();
            if (selected.isEmpty()) {
                return;
            }
            submitted[0] = true;
            try {
                Intent intent = new Intent(DdHostEntry.ACTION_QUIT_GROUPS);
                intent.setPackage(DINGTALK_PACKAGE);
                intent.putStringArrayListExtra(DdHostEntry.EXTRA_CIDS, new ArrayList<>(selected));
                sendBroadcast(intent);
                ToastUtil.show(this, "已提交 " + selected.size() + " 个群的退群任务");
            } catch (Throwable t) {
                Log.printStackTrace(t);
                ToastUtil.show(this, "退群请求发送失败");
            }
        });
        dialog.show();
    }

    /** 批量退群列表: 勾选状态独立保存, 筛选只改变可见项。 */
    private class BatchQuitAdapter extends BaseAdapter implements FilterAccessor {
        private final List<DdConfig.Group> allGroups;
        private List<DdConfig.Group> groups;
        private final Set<String> selected = new LinkedHashSet<>();

        BatchQuitAdapter(List<DdConfig.Group> groups) {
            this.allGroups = groups;
            this.groups = groups;
        }

        @Override
        public void setFilter(String keyword) {
            String kw = keyword == null ? "" : keyword.trim().toLowerCase();
            if (kw.isEmpty()) {
                groups = allGroups;
            } else {
                List<DdConfig.Group> filtered = new ArrayList<>();
                for (DdConfig.Group group : allGroups) {
                    String name = group.name == null ? "" : group.name;
                    if (name.toLowerCase().contains(kw)) {
                        filtered.add(group);
                    }
                }
                groups = filtered;
            }
            notifyDataSetChanged();
        }

        @Override
        public int getFilteredCount() {
            return groups.size();
        }

        void toggle(String cid) {
            if (!selected.remove(cid)) {
                selected.add(cid);
            }
        }

        void selectAllFiltered() {
            for (DdConfig.Group group : groups) {
                selected.add(group.cid);
            }
        }

        void invertFiltered() {
            for (DdConfig.Group group : groups) {
                toggle(group.cid);
            }
        }

        List<String> getSelected() {
            return new ArrayList<>(selected);
        }

        int getSelectedCount() {
            return selected.size();
        }

        @Override
        public int getCount() {
            return groups.size();
        }

        @Override
        public DdConfig.Group getItem(int position) {
            return groups.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            DdConfig.Group group = getItem(position);
            LinearLayout row = new LinearLayout(DdSettingsActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(50));
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            CheckBox checkBox = new CheckBox(DdSettingsActivity.this);
            checkBox.setChecked(selected.contains(group.cid));
            checkBox.setClickable(false);
            checkBox.setFocusable(false);
            row.addView(checkBox);
            ImageView avatar = new ImageView(DdSettingsActivity.this);
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(28), dp(28));
            ap.setMarginEnd(dp(8));
            avatar.setLayoutParams(ap);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            DdAvatarLoader.loadGroup(avatar, group.cid, group.name);
            row.addView(avatar);
            TextView title = new TextView(DdSettingsActivity.this);
            title.setText(group.name == null || group.name.isEmpty() ? group.cid : group.name);
            title.setTextSize(14f);
            title.setSingleLine(true);
            row.addView(title);
            return row;
        }
    }

    private class GroupAdapter extends BaseAdapter implements FilterAccessor {
        private final List<DdConfig.Group> allGroups;
        private List<DdConfig.Group> groups;
        private String filterKeyword = "";

        GroupAdapter(List<DdConfig.Group> groups) {
            this.allGroups = groups;
            this.groups = groups;
        }

        @Override
        public void setFilter(String keyword) {
            filterKeyword = keyword == null ? "" : keyword.trim();
            if (filterKeyword.isEmpty()) {
                groups = allGroups;
            } else {
                String kw = filterKeyword.toLowerCase();
                List<DdConfig.Group> filtered = new ArrayList<>();
                for (DdConfig.Group g : allGroups) {
                    String n = g.name == null ? "" : g.name;
                    if (n.toLowerCase().contains(kw)) {
                        filtered.add(g);
                    }
                }
                groups = filtered;
            }
            notifyDataSetChanged();
        }

        @Override
        public int getFilteredCount() {
            return groups.size();
        }

        @Override
        public int getCount() {
            return groups.size();
        }

        @Override
        public DdConfig.Group getItem(int position) {
            return groups.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            return createCompactGroupRow(getItem(position));
        }
    }

    /** 与“日浇水/总浇水”列表一致的群行: 28dp 群头像 + 14sp 群名。 */
    private View createCompactGroupRow(DdConfig.Group group) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        ImageView avatar = new ImageView(this);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(28), dp(28));
        ap.setMarginEnd(dp(8));
        avatar.setLayoutParams(ap);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        DdAvatarLoader.loadGroup(avatar, group.cid, group.name);
        row.addView(avatar);
        TextView title = new TextView(this);
        title.setText(group.name == null || group.name.isEmpty() ? group.cid : group.name);
        title.setTextSize(14f);
        title.setSingleLine(true);
        row.addView(title);
        return row;
    }

    private void showWaterRankDialog(DdConfig.Group group) {
        requestGroupMembersIfNeeded(group.cid);
        DdAvatarLoader.refreshUrls();
        openWaterMode = WATER_MODE_DETAIL;
        openWaterFeedItems.clear();
        openWaterFeedKeys.clear();
        openWaterFeedNextPage = 1;
        openWaterFeedPageSize = 0;
        openWaterFeedRequestId++;
        openWaterFeedLoadedAt = 0L;
        openWaterFeedLoading = false;
        openWaterFeedHasMore = true;
        openWaterFeedError = "";
        openWaterFeedServerAdded = 0;
        MemberAdapter adapter = new MemberAdapter(group, new ArrayList<>(), true, false);
        adapter.setWaterFeedMode(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(10), dp(16), dp(4));
        ImageView avatar = new ImageView(this);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(36), dp(36));
        ap.setMarginEnd(dp(10));
        avatar.setLayoutParams(ap);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        DdAvatarLoader.loadGroup(avatar, group.cid, group.name);
        header.addView(avatar);
        LinearLayout headerTexts = new LinearLayout(this);
        headerTexts.setOrientation(LinearLayout.VERTICAL);
        headerTexts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView title = new TextView(this);
        title.setText(group.name);
        title.setTextSize(14f);
        headerTexts.addView(title);
        TextView status = new TextView(this);
        status.setTextSize(11f);
        headerTexts.addView(status);
        header.addView(headerTexts);
        content.addView(header);
        ListView listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setFastScrollEnabled(true);
        content.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listMaxHeight()));
        // 昵称筛选行, 位于对话框“关闭”按钮上方
        content.addView(buildFilterRow(adapter, listView));
        Button refreshRank = buildWaterDialogButton("刷新");
        Button detailRank = buildWaterDialogButton("明细");
        Button dailyRank = buildWaterDialogButton("日榜");
        Button totalRank = buildWaterDialogButton("总榜");
        Button closeRank = buildWaterDialogButton("关闭");
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(4), dp(2), dp(4), dp(6));
        footer.setBackgroundColor(Color.WHITE);
        for (Button button : new Button[]{refreshRank, detailRank, dailyRank, totalRank, closeRank}) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(36), 1f);
            params.setMargins(dp(2), 0, dp(2), 0);
            footer.addView(button, params);
        }
        content.addView(footer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        openWaterCid = group.cid;
        openWaterGroup = group;
        openWaterAdapter = adapter;
        openWaterListView = listView;
        openWaterModeSwitchPending = false;
        openWaterStatus = status;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("浇水 | 浇水时间明细")
                .setView(content)
                .create();
        dialog.setOnDismissListener(d -> {
            openWaterCid = null;
            openWaterGroup = null;
            openWaterAdapter = null;
            openWaterListView = null;
            openWaterModeSwitchPending = false;
            openWaterStatus = null;
            openWaterMode = WATER_MODE_DAILY;
            openWaterFeedRequestId++;
            openWaterFeedItems.clear();
            openWaterFeedKeys.clear();
            openWaterFeedLoading = false;
            openWaterFeedError = "";
            // 关闭排行榜后退回“查询浇水情况”群列表, 而不是直接回到设置页
            if (!isFinishing() && !isDestroyed()) {
                uiHandler.post(this::showWaterGroupDialog);
            }
        });
        dialog.show();
        updateWaterModeButtons(detailRank, dailyRank, totalRank);
        detailRank.setOnClickListener(v -> setOpenWaterMode(WATER_MODE_DETAIL,
                dialog, listView, detailRank, dailyRank, totalRank));
        dailyRank.setOnClickListener(v -> setOpenWaterMode(WATER_MODE_DAILY,
                dialog, listView, detailRank, dailyRank, totalRank));
        totalRank.setOnClickListener(v -> setOpenWaterMode(WATER_MODE_TOTAL,
                dialog, listView, detailRank, dailyRank, totalRank));
        refreshRank.setOnClickListener(v -> {
            if (openWaterMode == WATER_MODE_DETAIL) {
                startWaterFeedQuery(true);
                scrollOpenWaterListToTop();
            } else {
                status.setText("正在查询...");
                notifyDingTalk(DdHostEntry.ACTION_QUERY_WATER_RANK, group.cid,
                        openWaterMode == WATER_MODE_TOTAL);
            }
        });
        closeRank.setOnClickListener(v -> dialog.dismiss());
        openWaterModeSwitchPending = true;
        startWaterFeedQuery(true);
    }

    private Button buildWaterDialogButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        styleAsLinkButton(button);
        button.setTextSize(12f);
        button.setSingleLine(true);
        button.setPadding(dp(2), dp(2), dp(2), dp(2));
        return button;
    }

    private void updateWaterModeButtons(Button detail, Button daily, Button total) {
        styleWaterModeButton(detail, openWaterMode == WATER_MODE_DETAIL);
        styleWaterModeButton(daily, openWaterMode == WATER_MODE_DAILY);
        styleWaterModeButton(total, openWaterMode == WATER_MODE_TOTAL);
    }

    private void styleWaterModeButton(Button button, boolean selected) {
        button.setBackgroundResource(selected
                ? R.drawable.bg_user_guide_button_primary : R.drawable.bg_user_guide_button);
        button.setTextColor(selected ? Color.WHITE : ContextCompat.getColor(this, R.color.colorPrimary));
    }

    private void setOpenWaterMode(int mode, AlertDialog dialog, ListView listView,
                                  Button detail, Button daily, Button total) {
        if (openWaterGroup == null || openWaterAdapter == null) {
            return;
        }
        openWaterMode = mode;
        openWaterModeSwitchPending = true;
        updateWaterModeButtons(detail, daily, total);
        dialog.setTitle(mode == WATER_MODE_DETAIL ? "浇水 | 浇水时间明细"
                : mode == WATER_MODE_TOTAL ? "浇水 | 浇水总榜排行" : "浇水 | 浇水日榜排行");
        openWaterAdapter.setWaterFeedMode(mode == WATER_MODE_DETAIL);
        if (mode == WATER_MODE_DETAIL) {
            startWaterFeedQuery(true);
            scrollOpenWaterListToTop();
            return;
        }
        openWaterAdapter.replace(buildWaterItems(openWaterGroup));
        scrollOpenWaterListToTop();
        refreshWaterStatus();
        openWaterStatus.setText("正在查询...");
        notifyDingTalk(DdHostEntry.ACTION_QUERY_WATER_RANK, openWaterGroup.cid,
                mode == WATER_MODE_TOTAL);
    }

    /** 先展示本地JSONL，再在后台同步；服务器分页由宿主同步器负责。 */
    private void startWaterFeedQuery(boolean reset) {
        if (openWaterGroup == null || openWaterAdapter == null
                || openWaterMode != WATER_MODE_DETAIL) {
            return;
        }
        if (reset) {
            openWaterFeedRequestId++;
            openWaterFeedNextPage = 1;
            openWaterFeedPageSize = 0;
            openWaterFeedLoadedAt = 0L;
            openWaterFeedHasMore = false;
            openWaterFeedLoading = false;
            openWaterFeedError = "";
            openWaterFeedServerAdded = 0;
            reloadWaterFeedFromStore();
            openWaterFeedLoadedAt = DdWaterFeedStore.loadMeta(openWaterGroup.cid).lastSyncAt;
        }
        if (openWaterFeedLoading) {
            return;
        }
        openWaterFeedLoading = true;
        openWaterFeedError = "";
        refreshWaterFeedStatus();
        notifyDingTalkWaterFeed(openWaterGroup.cid, openWaterFeedRequestId,
                openWaterFeedNextPage);
    }

    private void onWaterFeedUpdated(Intent intent) {
        String cid = intent.getStringExtra(DdHostEntry.EXTRA_CID);
        long requestId = intent.getLongExtra(DdHostEntry.EXTRA_WATER_FEED_REQUEST_ID, 0L);
        if (openWaterMode != WATER_MODE_DETAIL || openWaterGroup == null
                || !openWaterGroup.cid.equals(cid)
                || (requestId != 0L && requestId != openWaterFeedRequestId)) {
            return;
        }
        // 后台榜单链路完成时只刷新本地内容，不抢先结束当前页面自己的同步状态。
        if (requestId == 0L && openWaterFeedLoading) {
            if (intent.getBooleanExtra(DdHostEntry.EXTRA_WATER_FEED_SUCCESS, false)) {
                reloadWaterFeedFromStore();
                refreshWaterFeedStatus();
            }
            return;
        }
        openWaterFeedLoading = false;
        openWaterFeedPageSize = intent.getIntExtra(DdHostEntry.EXTRA_WATER_FEED_PAGE_SIZE, 0);
        openWaterFeedServerAdded = intent.getIntExtra(DdHostEntry.EXTRA_WATER_FEED_ADDED, 0);
        if (!intent.getBooleanExtra(DdHostEntry.EXTRA_WATER_FEED_SUCCESS, false)) {
            openWaterFeedError = intent.getStringExtra(DdHostEntry.EXTRA_WATER_FEED_ERROR);
            if (openWaterFeedError == null || openWaterFeedError.isEmpty()) {
                openWaterFeedError = "服务器查询失败";
            }
            refreshWaterFeedStatus();
            return;
        }
        reloadWaterFeedFromStore();
        openWaterFeedHasMore = false;
        openWaterFeedLoadedAt = System.currentTimeMillis();
        openWaterFeedError = "";
        if (openWaterModeSwitchPending) {
            openWaterModeSwitchPending = false;
            scrollOpenWaterListToTop();
        }
        refreshWaterFeedStatus();
    }

    private void scrollOpenWaterListToTop() {
        ListView listView = openWaterListView;
        if (listView == null || listView.getCount() == 0) {
            return;
        }
        listView.setSelection(0);
        listView.post(() -> {
            if (openWaterListView != null && openWaterListView.getCount() > 0) {
                openWaterListView.setSelection(0);
            }
        });
    }

    /** 明细唯一数据源：当前群的按月JSONL仓库。 */
    private void reloadWaterFeedFromStore() {
        if (openWaterGroup == null || openWaterAdapter == null) {
            return;
        }
        Map<Long, String> cachedNames = DdGroupCache.loadMembers(openWaterGroup.cid);
        Map<Long, String> cachedAvatars = DdGroupCache.loadAvatars(openWaterGroup.cid);
        openWaterFeedItems.clear();
        openWaterFeedKeys.clear();
        for (JSONObject entry : DdWaterFeedStore.load(openWaterGroup.cid)) {
            long uid = longValue(entry, "userId", "uid");
            if (uid <= 0L) {
                continue;
            }
            long time = entry.optLong("gmtCreate", 0L);
            if (!openWaterFeedKeys.add(DdWaterFeedStore.keyOf(entry))) {
                continue;
            }
            String name = entry.optString("displayName", "");
            if (name.isEmpty()) {
                name = cachedNames.get(uid);
            }
            if (name == null || name.isEmpty()) {
                name = "用户" + uid;
            }
            String avatar = entry.optString("avatar", "");
            if (avatar.isEmpty()) {
                avatar = cachedAvatars.get(uid);
            }
            MemberItem item = new MemberItem(uid, name, avatar, 0);
            item.feedType = entry.optString("bizType", "WATER");
            item.water = entry.optInt("energy", -1);
            item.waterTime = time;
            openWaterFeedItems.add(item);
        }
        openWaterAdapter.replace(new ArrayList<>(openWaterFeedItems));
    }

    private void refreshWaterFeedStatus() {
        if (openWaterStatus == null || openWaterMode != WATER_MODE_DETAIL) {
            return;
        }
        if (!openWaterFeedError.isEmpty()) {
            openWaterStatus.setText("明细同步失败：" + openWaterFeedError + "，已显示本地 "
                    + openWaterFeedItems.size() + " 条，可刷新重试");
            return;
        }
        if (openWaterFeedLoading) {
            openWaterStatus.setText("正在查询明细...");
            return;
        }
        String when = openWaterFeedLoadedAt <= 0L ? "" : "，查询于 "
                + new SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                .format(new Date(openWaterFeedLoadedAt));
        openWaterStatus.setText("本地 " + openWaterFeedItems.size() + " 条，服务器查询新增 "
                + openWaterFeedServerAdded + " 条" + when);
    }

    private void updateWaterFeedAvatars() {
        if (openWaterGroup == null) {
            return;
        }
        Map<Long, String> avatars = DdGroupCache.loadAvatars(openWaterGroup.cid);
        for (MemberItem item : openWaterFeedItems) {
            if (item.mediaId.isEmpty()) {
                String avatar = avatars.get(item.uid);
                if (avatar != null) {
                    item.mediaId = avatar;
                }
            }
        }
    }

    private void refreshWaterStatus() {
        if (openWaterStatus == null || openWaterGroup == null) {
            return;
        }
        if (openWaterMode == WATER_MODE_DETAIL) {
            refreshWaterFeedStatus();
            return;
        }
        String label = openWaterMode == WATER_MODE_TOTAL ? "总榜" : "日榜";
        JSONObject cached = openWaterMode == WATER_MODE_TOTAL
                ? DdGroupCache.loadWaterTotalRank(openWaterGroup.cid)
                : DdGroupCache.loadWaterRank(openWaterGroup.cid);
        long time = cached.optLong("time", 0L);
        JSONArray list = cached.optJSONArray("list");
        if (time <= 0L) {
            openWaterStatus.setText("正在查询" + label + "...");
            return;
        }
        String when = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                .format(new java.util.Date(time));
        long remainEnergy = cached.optLong("remainEnergy", -1L);
        String poolText = remainEnergy >= 0L ? "蓄水池剩余 " + remainEnergy + "g; " : "";
        openWaterStatus.setText(poolText + label + "查询于 " + when + ", 上榜 "
                + (list == null ? 0 : list.length()) + " 人");
    }

    /** 按榜单返回顺序排列; 未上榜成员补在最后(0g), 名字/头像用日榜响应覆盖。 */
    private List<MemberItem> buildWaterItems(DdConfig.Group group) {
        DdAvatarLoader.refreshUrls();
        List<MemberItem> members = buildMemberItems(group);
        Map<Long, MemberItem> byUid = new LinkedHashMap<>();
        Map<String, MemberItem> byName = new LinkedHashMap<>();
        for (MemberItem item : members) {
            byUid.put(item.uid, item);
            byName.put(item.name, item);
        }
        List<MemberItem> ordered = new ArrayList<>();
        Set<Long> used = new HashSet<>();
        JSONArray rank = (openWaterMode == WATER_MODE_TOTAL
                ? DdGroupCache.loadWaterTotalRank(group.cid)
                : DdGroupCache.loadWaterRank(group.cid)).optJSONArray("list");
        if (rank != null) {
            for (int i = 0; i < rank.length(); i++) {
                JSONObject entry = rank.optJSONObject(i);
                if (entry == null) {
                    continue;
                }
                long uid = longValue(entry, "userId", "uid", "openId", "senderUid");
                String name = stringValue(entry, "displayName", "nick", "name", "userNick");
                String avatar = stringValue(entry, "headerPicUrl", "avatarMediaId", "userIcon",
                        "avatar", "icon");
                int water = (int) longValue(entry, "totalEnergy", "personalTotalEnergy",
                        "energy", "waterEnergy");
                MemberItem item = uid > 0L ? byUid.get(uid) : null;
                if (item == null && !name.isEmpty()) {
                    item = byName.get(name);
                }
                if (item == null) {
                    if (uid <= 0L) {
                        continue;
                    }
                    item = new MemberItem(uid, name.isEmpty() ? "用户" + uid : name, avatar, 0);
                    byUid.put(uid, item);
                    byName.put(item.name, item);
                }
                item.water = Math.max(0, water);
                if (item.mediaId.isEmpty() && !avatar.isEmpty()) {
                    item.mediaId = avatar;
                }
                if (used.add(item.uid)) {
                    ordered.add(item);
                }
            }
        }
        // 未上榜的群成员排在榜单之后
        for (MemberItem item : members) {
            if (used.add(item.uid)) {
                ordered.add(item);
            }
        }
        return ordered;
    }

    private long longValue(JSONObject json, String... names) {
        for (String name : names) {
            String value = json.optString(name, "");
            if (!value.isEmpty()) {
                try {
                    return Long.parseLong(value);
                } catch (Throwable ignored) {
                }
            }
        }
        return 0L;
    }

    private String stringValue(JSONObject json, String... names) {
        for (String name : names) {
            String value = json.optString(name, "");
            if (!value.isEmpty() && !"null".equals(value)) {
                return value;
            }
        }
        return "";
    }

    private void refreshOpenWaterRank() {
        if (openWaterAdapter != null && openWaterGroup != null) {
            if (openWaterMode == WATER_MODE_DETAIL) {
                updateWaterFeedAvatars();
                openWaterAdapter.replace(new ArrayList<>(openWaterFeedItems));
                return;
            }
            openWaterAdapter.replace(buildWaterItems(openWaterGroup));
            if (openWaterModeSwitchPending) {
                openWaterModeSwitchPending = false;
                scrollOpenWaterListToTop();
            }
            refreshWaterStatus();
        }
    }

    private void addGroupPicker(LinearLayout layout) {
        groupListContainer = new LinearLayout(this);
        groupListContainer.setOrientation(LinearLayout.VERTICAL);
        layout.addView(groupListContainer);
        buildGroupList();
        // 进入页面即自动刷新, 不再提供手动按钮
        notifyDingTalk(DdHostEntry.ACTION_QUERY_GROUPS);
        uiHandler.postDelayed(this::buildGroupList, 2000);
    }

    /** 贴贴页直接列出群, 行高/左右留白与支付宝旧 UI 配置列表一致。 */
    private void buildGroupList() {
        buildGroupListInto(groupListContainer, this::openMemberList, emotionGroupFilter, false, false);
    }

    /** “TA贴”页的群列表, 点群进入成员列表(点成员看互贴详情)。 */
    private void buildTaGroupList() {
        buildGroupListInto(taGroupListContainer, this::openTaMemberList, taGroupFilter, false, true);
    }

    private interface GroupClickListener {
        void onGroupClick(DdConfig.Group group);
    }

    private void buildGroupListInto(LinearLayout container, GroupClickListener onGroupClick,
                                    String filter, boolean withDiff, boolean showEnergy) {
        if (container == null || isFinishing() || isDestroyed()) {
            return;
        }
        DdAvatarLoader.refreshUrls();
        container.removeAllViews();
        Map<String, String> groups = mergedGroups();
        if (groups.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无群数据, 正在向钉钉请求群列表...");
            empty.setTextSize(13f);
            empty.setPadding(dp(12), dp(12), dp(12), dp(12));
            container.addView(empty);
            return;
        }
        String keyword = filter == null ? "" : filter.trim().toLowerCase();
        List<DdConfig.Group> matchedGroups = new ArrayList<>();
        Map<DdConfig.Group, Integer> configuredMap = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : groups.entrySet()) {
            String cid = entry.getKey();
            String name = entry.getValue().isEmpty() ? cid : entry.getValue();
            if (!keyword.isEmpty() && !name.toLowerCase().contains(keyword)) {
                continue;
            }
            DdConfig.Group group = ensureGroup(cid, name);
            // 应贴页只统计“应贴分析”目标数, 且不改变互贴执行开关
            int configured = withDiff ? beConfiguredCount(group)
                    : (showEnergy ? givenEnergySum(group) : configuredCount(group));
            // 执行开关仍按互贴设置判断, 不受贴情页的能量统计影响
            if (!withDiff && configuredCount(group) > 0) {
                group.enabled = true;
            }
            matchedGroups.add(group);
            configuredMap.put(group, configured);
        }
        // 按统计数(已设置数/已贴能量)降序排列, 有值的群排在前面
        Collections.sort(matchedGroups, (a, b) -> Integer.compare(
                configuredMap.get(b), configuredMap.get(a)));
        for (DdConfig.Group group : matchedGroups) {
            int configured = configuredMap.get(group);
            if (withDiff) {
                container.addView(createBeGroupBlock(group, configured,
                        v -> onGroupClick.onGroupClick(group)));
            } else {
                container.addView(createGroupRow(group, configured, showEnergy,
                        v -> onGroupClick.onGroupClick(group)));
            }
        }
        if (matchedGroups.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("没有匹配的群");
            empty.setTextSize(13f);
            empty.setPadding(dp(12), dp(12), dp(12), dp(12));
            container.addView(empty);
        }
    }

    private View createGroupRow(DdConfig.Group group, int configured, boolean showEnergy,
                                View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));
        row.setPadding(dp(12), dp(12), dp(12), dp(12));
        row.setBackground(selectableBackground());
        ImageView avatar = new ImageView(this);
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(dp(40), dp(40));
        avatarParams.setMarginEnd(dp(10));
        avatar.setLayoutParams(avatarParams);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        DdAvatarLoader.loadGroup(avatar, group.cid, group.name);
        row.addView(avatar);
        TextView title = new TextView(this);
        title.setText(group.name == null || group.name.isEmpty() ? group.cid : group.name);
        title.setTextSize(14f);
        title.setSingleLine(false);
        title.setMaxLines(2);
        title.setEllipsize(null);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(title);
        TextView count = new TextView(this);
        // 贴情页显示本群所有“我给TA贴”的能量合计, 其余页显示已设置数
        count.setText(showEnergy ? ("已贴能量：" + configured + "g") : ("已设置数：" + configured));
        count.setTextSize(12f);
        count.setPadding(dp(12), 0, 0, 0);
        if (configured < 0) {
            count.setVisibility(View.GONE);
        }
        row.addView(count);
        row.setOnClickListener(listener);
        return row;
    }

    private int configuredCount(DdConfig.Group group) {
        // 只统计设置了互贴能量(“我给TA贴/TA给我贴”)的成员;
        // 仅设置应贴分析目标或计划浇水的成员不属于互贴设置, 不计入已设置数
        int count = 0;
        for (DdConfig.Target target : group.targets) {
            if (target != null && (target.energy > 0 || target.beEmotionEnergy > 0)) {
                count++;
            }
        }
        return count;
    }

    /**
     * 贴情页的已贴能量: 把本群每个成员“TA给所有贴”的当天贴出量加总, 与成员列表里显示的口径一致。
     * 即取当天的贴贴记录, 按贴出人累计能量(克)。
     */
    private int givenEnergySum(DdConfig.Group group) {
        Map<Long, int[]> totals = DdEmotionJournal.loadMemberTotals(group.cid,
                config.perUserDailyLimit);
        int sum = 0;
        for (int[] value : totals.values()) {
            if (value != null && value[0] > 0) {
                sum += value[0];
            }
        }
        return sum;
    }

    /** 应贴页的已设置数: 只统计配置了“应贴/应收”分析目标的成员, 与互贴设置无关 */
    private int beConfiguredCount(DdConfig.Group group) {
        int count = 0;
        for (DdConfig.Target target : group.targets) {
            if (target != null && (target.expectGive > 0 || target.expectReceive > 0)) {
                count++;
            }
        }
        return count;
    }

    /**
     * 应贴页的群块: 群标题行 + 提醒行 + “按消息查询贴贴详细情况” + 贴送/贴收差异查询,
     * 组与组之间沿用盲贴页的分割线样式。
     */
    private View createBeGroupBlock(DdConfig.Group group, int configured,
                                    View.OnClickListener listener) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.addView(createGroupRow(group, configured, false, listener));
        block.addView(createBeReminderRow(group));
        block.addView(createBeMessageSection(group));
        block.addView(createBeDiffSection(group, "give"));
        block.addView(createBeDiffSection(group, "recv"));
        View divider = new View(this);
        divider.setBackgroundColor(0xFFBDBDBD);
        block.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return block;
    }

    /** 应贴页群块提醒行: 时间输入框 + 提醒方式 + 立即提醒 + 输出日志, 一行排列。 */
    private View createBeReminderRow(DdConfig.Group group) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // 左右留白收窄, 让四个等宽控件占满整行
        row.setPadding(dp(6), dp(6), dp(6), dp(6));

        // 提醒开关由提醒方式里的“不提醒”等效承担: 选“不提醒”即关闭本群应贴提醒
        boolean remindEnabled = group.beRemindMode != null && !"none".equals(group.beRemindMode);
        if (group.beRemindEnabled != remindEnabled) {
            group.beRemindEnabled = remindEnabled;
            saveQuietly();
        }

        final EditText rangeInput = new EditText(this);
        styleRoundedInput(rangeInput);
        // 四个控件按权重均分一行, 内边距收窄保证时段文字完整显示
        rangeInput.setPadding(dp(4), dp(4), dp(4), dp(4));
        rangeInput.setSingleLine(true);
        rangeInput.setTextSize(12f);
        rangeInput.setText(beRemindRangeOf(group));
        LinearLayout.LayoutParams rangeLp = new LinearLayout.LayoutParams(
                0, dp(34), 1.2f);
        rangeLp.setMargins(dp(2), 0, dp(2), 0);
        row.addView(rangeInput, rangeLp);
        applyBeRemindEnabled(rangeInput, remindEnabled);
        rangeInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                group.beRemindRange = s == null ? "" : s.toString().trim();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        rangeInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                return;
            }
            String value = beRemindRangeOf(group);
            group.beRemindRange = value;
            if (!value.equals(rangeInput.getText().toString())) {
                rangeInput.setText(value);
            }
            saveQuietly();
        });

        final String[] modeValues = {"none", "simple", "detail"};
        List<String> modeLabels = Arrays.asList("不提醒", "简单提醒", "明细提醒");
        final Spinner modeSpinner = new Spinner(this);
        ArrayAdapter<String> modeAdapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, modeLabels) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                // 与同行按钮统一 12sp, 加宽后“明细提醒”与下拉箭头都能完整显示
                view.setTextSize(12f);
                view.setSingleLine(true);
                // 选中项与下拉列表都靠左
                view.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                return view;
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) super.getDropDownView(position, convertView, parent);
                view.setTextSize(13f);
                return view;
            }
        };
        modeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modeSpinner.setAdapter(modeAdapter);
        // 选中项靠左显示, 与下拉列表一致; 右侧留出下拉箭头的位置, 避免文字与箭头重叠
        modeSpinner.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        modeSpinner.setPadding(dp(4), 0, dp(22), 0);
        modeSpinner.setSelection(beRemindModeIndex(modeValues, group.beRemindMode), false);
        // 提醒方式加宽到 1.5: 文字加下拉箭头完整显示; 两个按钮压到 0.9, 尽可能把宽度让给下拉框
        LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(
                0, dp(40), 1.5f);
        modeLp.setMargins(dp(2), 0, dp(2), 0);
        row.addView(modeSpinner, modeLp);
        modeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= modeValues.length) {
                    return;
                }
                // “不提醒”等效旧版单选框未勾选: 关闭提醒并置灰时间输入框
                boolean enabled = !"none".equals(modeValues[position]);
                group.beRemindEnabled = enabled;
                applyBeRemindEnabled(rangeInput, enabled);
                if (modeValues[position].equals(group.beRemindMode)) {
                    return;
                }
                group.beRemindMode = modeValues[position];
                saveQuietly();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        // 两个操作按钮文字单行显示, 宽度压缩, 把空间让给时段输入框与提醒方式
        Button nowBtn = new Button(this);
        nowBtn.setText("立即提醒");
        styleAsLinkButton(nowBtn);
        nowBtn.setTextSize(12f);
        nowBtn.setSingleLine(true);
        nowBtn.setIncludeFontPadding(false);
        nowBtn.setPadding(dp(2), dp(2), dp(2), dp(2));
        LinearLayout.LayoutParams nowLp = new LinearLayout.LayoutParams(
                0, dp(36), 0.9f);
        nowLp.setMargins(dp(2), 0, dp(2), 0);
        row.addView(nowBtn, nowLp);
        nowBtn.setOnClickListener(v -> {
            group.beRemindRange = beRemindRangeOf(group);
            saveQuietly();
            notifyDingTalk(DdHostEntry.ACTION_BE_REMIND_NOW, group.cid);
            ToastUtil.show(this, "已发送立即提醒指令, 请确认钉钉正在运行");
        });

        Button logBtn = new Button(this);
        logBtn.setText("输出日志");
        styleAsLinkButton(logBtn);
        logBtn.setTextSize(12f);
        logBtn.setSingleLine(true);
        logBtn.setIncludeFontPadding(false);
        logBtn.setPadding(dp(2), dp(2), dp(2), dp(2));
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(
                0, dp(36), 0.9f);
        logLp.setMargins(dp(2), 0, dp(2), 0);
        row.addView(logBtn, logLp);
        logBtn.setOnClickListener(v -> {
            String text = buildBeRemindDetail(group);
            if (text.isEmpty()) {
                ToastUtil.show(this, group.name + " 暂无应贴/应收差异");
                return;
            }
            DdWater.log("应贴提醒", "群[" + group.name + "]提醒内容：" + text);
            ToastUtil.show(this, "已输出提醒内容到 water 日志");
        });

        return row;
    }

    /** 提醒方式为“不提醒”时, 时间输入框置灰且不可编辑 */
    private void applyBeRemindEnabled(EditText input, boolean enabled) {
        if (!enabled) {
            // 先收起焦点与光标, 避免正在输入时切到“不提醒”仍保留编辑态
            input.clearFocus();
        }
        input.setEnabled(enabled);
        input.setFocusable(enabled);
        input.setFocusableInTouchMode(enabled);
        input.setCursorVisible(enabled);
        input.setLongClickable(enabled);
        input.setTextColor(enabled ? Color.BLACK : 0xFF9E9E9E);
    }

    /** 应贴提醒时间范围, 空时回退默认 18:00-23:00 */
    private String beRemindRangeOf(DdConfig.Group group) {
        if (group == null || group.beRemindRange == null || group.beRemindRange.trim().isEmpty()) {
            return "18:00-23:00";
        }
        return group.beRemindRange.trim();
    }

    private int beRemindModeIndex(String[] values, String mode) {
        if (mode != null) {
            for (int i = 0; i < values.length; i++) {
                if (values[i].equals(mode)) {
                    return i;
                }
            }
        }
        return 0;
    }

    /**
     * 输出日志用的应贴提醒内容: 只列未贴够的成员, 应贴与应收分两组以“；”分隔。
     */
    private String buildBeRemindDetail(DdConfig.Group group) {
        long selfUid = 0L;
        try {
            selfUid = DdAccount.load().optLong("uid", 0L);
        } catch (Throwable ignored) {
        }
        Map<Long, int[]> totals = DdEmotionJournal.loadMemberTotals(group.cid,
                Math.max(0, config.perUserDailyLimit));
        Map<Long, String> cached = DdGroupCache.loadMembers(group.cid);
        StringBuilder give = new StringBuilder();
        StringBuilder recv = new StringBuilder();
        for (DdConfig.Target target : group.targets) {
            if (target == null || target.uid <= 0L || (selfUid > 0L && target.uid == selfUid)) {
                continue;
            }
            int[] total = totals.get(target.uid);
            int given = total == null ? 0 : total[0];
            int received = total == null ? 0 : total[1];
            String name = cached == null ? null : cached.get(target.uid);
            if (name == null || name.isEmpty()) {
                name = target.name == null || target.name.isEmpty()
                        ? String.valueOf(target.uid) : target.name;
            }
            if (target.expectGive > 0 && given < target.expectGive) {
                if (give.length() > 0) {
                    give.append('，');
                }
                give.append(name).append("[应贴").append(target.expectGive)
                        .append("实贴").append(given).append(']');
            }
            if (target.expectReceive > 0 && received < target.expectReceive) {
                if (recv.length() > 0) {
                    recv.append('，');
                }
                recv.append(name).append("[应收").append(target.expectReceive)
                        .append("实收").append(received).append(']');
            }
        }
        StringBuilder detail = new StringBuilder(give);
        if (recv.length() > 0) {
            if (detail.length() > 0) {
                detail.append('；');
            }
            detail.append(recv);
        }
        return detail.toString();
    }

    /**
     * 应贴页角色设置面板(所有群共用): 左侧两行标签框 + 角色组输入 + 保存 + 清除 +
     * TA应贴别人总数 + 别人应贴TA总数, 控件放在一个圆角长框内。
     */
    private View createBeRolePanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setGravity(Gravity.CENTER_VERTICAL);
        panel.setBackgroundResource(R.drawable.bg_user_guide_search);
        panel.setPadding(dp(8), dp(8), dp(8), dp(8));

        // 左侧标签框: 占整行四分之一宽, 文字按换行显示; 灰底灰字作为说明样式, 避免与保存/清除按钮混淆
        TextView label = new TextView(this);
        label.setText("定义群成员\n角色组");
        label.setTextSize(12f);
        label.setSingleLine(false);
        label.setGravity(Gravity.CENTER);
        label.setTextColor(0xFF616161);
        label.setBackgroundResource(R.drawable.bg_dd_role_label);
        label.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(0, dp(64), 1f);
        labelLp.setMargins(0, 0, dp(6), 0);
        panel.addView(label, labelLp);

        // 右侧输入区: 三个输入框压缩后放到剩下的四分之三宽
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        panel.addView(fields, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f));

        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        final AutoCompleteTextView roleInput = new AutoCompleteTextView(this) {
            @Override
            protected void onFocusChanged(boolean focused, int direction,
                                          android.graphics.Rect previouslyFocusedRect) {
                super.onFocusChanged(focused, direction, previouslyFocusedRect);
                // AutoCompleteTextView 获得焦点会自动筛选并展开下拉;
                // 系统自动聚焦(进入选项卡)时立即收起, 只有用户点进来才保留
                if (focused && !userTouchedAfterTabSwitch) {
                    dismissDropDown();
                }
            }

            @Override
            public void onFilterComplete(int count) {
                // 自动筛选结果到达后父类会展开下拉, 系统自动聚焦时直接跳过
                if (!userTouchedAfterTabSwitch) {
                    return;
                }
                super.onFilterComplete(count);
            }
        };
        roleInput.setSingleLine(true);
        roleInput.setTextSize(13f);
        setSmallHint(roleInput, "输入或选择角色组", 0.8f);
        roleInput.setThreshold(0);
        roleInput.setInputType(InputType.TYPE_CLASS_TEXT);
        styleRoundedInput(roleInput);
        final ArrayAdapter<String> roleAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_dropdown_item_1line, new ArrayList<String>());
        roleInput.setAdapter(roleAdapter);
        refreshRoleOptions(roleAdapter);
        roleInput.setOnClickListener(v -> {
            roleInput.requestFocus();
            roleInput.showDropDown();
            // 输入法弹出后可能把下拉收起, 稍后再补一次
            roleInput.postDelayed(roleInput::showDropDown, 150);
        });
        roleInput.setOnFocusChangeListener((v, hasFocus) -> {
            // 只有用户自己点进来的聚焦才自动展开下拉; 切页/系统自动聚焦时不弹下拉,
            // 否则下拉浮层关闭后会把焦点又还给输入框
            if (hasFocus && userTouchedAfterTabSwitch) {
                roleInput.postDelayed(roleInput::showDropDown, 150);
            }
        });
        Button saveBtn = new Button(this);
        saveBtn.setText("保存");
        styleAsLinkButton(saveBtn);
        Button clearBtn = new Button(this);
        clearBtn.setText("清除");
        styleAsLinkButton(clearBtn);
        LinearLayout.LayoutParams roleInputLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        roleInputLp.setMargins(0, 0, dp(4), 0);
        nameRow.addView(roleInput, roleInputLp);
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        saveLp.setMargins(0, 0, dp(4), 0);
        nameRow.addView(saveBtn, saveLp);
        nameRow.addView(clearBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        fields.addView(nameRow);

        LinearLayout valueRow = new LinearLayout(this);
        valueRow.setOrientation(LinearLayout.HORIZONTAL);
        valueRow.setPadding(0, dp(6), 0, 0);
        final EditText selfInput = new EditText(this);
        styleRoundedInput(selfInput);
        selfInput.setTextSize(13f);
        selfInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        setSmallHint(selfInput, "TA应贴别人总数", 0.85f);
        final EditText otherInput = new EditText(this);
        styleRoundedInput(otherInput);
        otherInput.setTextSize(13f);
        otherInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        setSmallHint(otherInput, "别人应贴TA总数", 0.85f);
        LinearLayout.LayoutParams selfLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        selfLp.setMargins(0, 0, dp(6), 0);
        valueRow.addView(selfInput, selfLp);
        valueRow.addView(otherInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        fields.addView(valueRow);

        roleInput.setOnItemClickListener((parent, view, position, id) -> {
            String name = String.valueOf(parent.getItemAtPosition(position));
            DdConfig.RoleGroup role = findRoleGroup(name);
            if (role != null) {
                selfInput.setText(String.valueOf(role.energy));
                otherInput.setText(String.valueOf(role.beEmotionEnergy));
            }
        });
        saveBtn.setOnClickListener(v -> {
            String name = roleInput.getText().toString().trim();
            if (name.isEmpty()) {
                ToastUtil.show(this, "请输入或选择用户角色组");
                return;
            }
            int self = parseAllInput(selfInput);
            int other = parseAllInput(otherInput);
            putRoleGroup(name, self, other);
            saveQuietly(true);
            buildBeGroupList();
            refreshOpenBeMemberList();
            refreshRoleOptions(roleAdapter);
            ToastUtil.show(this, "角色组 " + name + " 已保存: TA应贴别人总数 " + self
                    + "g / 别人应贴TA总数 " + other + "g");
        });
        clearBtn.setOnClickListener(v -> {
            String name = roleInput.getText().toString().trim();
            if (name.isEmpty()) {
                ToastUtil.show(this, "请输入或选择用户角色组");
                return;
            }
            if (!removeRoleGroup(name)) {
                ToastUtil.show(this, "角色组 " + name + " 不存在");
                return;
            }
            selfInput.setText("");
            otherInput.setText("");
            saveQuietly(true);
            buildBeGroupList();
            refreshOpenBeMemberList();
            refreshRoleOptions(roleAdapter);
            ToastUtil.show(this, "角色组 " + name + " 已清除");
        });
        return panel;
    }

    /**
     * 内置默认角色组: 首次使用时补入 50贴手/50收贴/2小号贴手/大号收贴四组,
     * 之后不再补; 用户可用“清除”删除。
     */
    private void seedDefaultRoleGroups() {
        if (config == null || DdConfigV2.INSTANCE.isRoleGroupsSeeded()) {
            return;
        }
        DdConfigV2.INSTANCE.setRoleGroupsSeeded(true);
        putRoleGroupIfAbsent("50贴手组", 9900, 0);
        putRoleGroupIfAbsent("50收贴组", 0, 9900);
        putRoleGroupIfAbsent("2小号贴手组", 396, 0);
        putRoleGroupIfAbsent("大号收贴组", 0, 396);
    }

    /** 角色组不存在时才补入, 已有同名组保留用户自己的数值 */
    private void putRoleGroupIfAbsent(String name, int energy, int beEmotionEnergy) {
        if (findRoleGroup(name) != null) {
            return;
        }
        config.roleGroups.add(new DdConfig.RoleGroup(name, Math.max(0, energy),
                Math.max(0, beEmotionEnergy)));
    }

    /** 角色组名列表(所有群共用, 去重且保持配置顺序) */
    private List<String> roleNames() {
        List<String> names = new ArrayList<>();
        if (config == null || config.roleGroups == null) {
            return names;
        }
        for (DdConfig.RoleGroup role : config.roleGroups) {
            if (role != null && role.name != null && !role.name.isEmpty()
                    && !names.contains(role.name)) {
                names.add(role.name);
            }
        }
        return names;
    }

    /** 刷新角色组下拉选项 */
    private void refreshRoleOptions(ArrayAdapter<String> adapter) {
        if (adapter == null) {
            return;
        }
        adapter.clear();
        adapter.addAll(roleNames());
        adapter.notifyDataSetChanged();
    }

    private DdConfig.RoleGroup findRoleGroup(String name) {
        if (config == null || config.roleGroups == null || name == null) {
            return null;
        }
        for (DdConfig.RoleGroup role : config.roleGroups) {
            if (role != null && name.equals(role.name)) {
                return role;
            }
        }
        return null;
    }

    /** 新增或更新角色组(全局共用) */
    private void putRoleGroup(String name, int energy, int beEmotionEnergy) {
        DdConfig.RoleGroup role = findRoleGroup(name);
        if (role == null) {
            config.roleGroups.add(new DdConfig.RoleGroup(name, Math.max(0, energy),
                    Math.max(0, beEmotionEnergy)));
            return;
        }
        role.name = name;
        role.energy = Math.max(0, energy);
        role.beEmotionEnergy = Math.max(0, beEmotionEnergy);
    }

    /** 删除角色组, 并清空各群成员上已失效的角色标记 */
    private boolean removeRoleGroup(String name) {
        if (config == null || config.roleGroups == null || name == null) {
            return false;
        }
        DdConfig.RoleGroup role = findRoleGroup(name);
        if (role == null) {
            return false;
        }
        config.roleGroups.remove(role);
        for (DdConfig.Group group : config.groups) {
            if (group == null || group.memberRoles == null) {
                continue;
            }
            java.util.Iterator<Map.Entry<Long, String>> iterator =
                    group.memberRoles.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<Long, String> entry = iterator.next();
                if (name.equals(entry.getValue())) {
                    iterator.remove();
                }
            }
        }
        return true;
    }

    /** 成员的角色组名, 空串表示未设置 */
    private String memberRoleOf(DdConfig.Group group, long uid) {
        if (group == null || group.memberRoles == null) {
            return "";
        }
        String role = group.memberRoles.get(uid);
        return role == null ? "" : role;
    }

    /**
     * 根据手动设置的应贴/应收数重新匹配角色组:
     * 当前角色数值一致则保留, 否则找其他数值一致的组, 都不匹配返回空(未设置)。
     */
    private String matchRoleByValues(DdConfig.Group group, long uid, int give, int receive) {
        if (group == null || config == null || config.roleGroups == null
                || (give <= 0 && receive <= 0)) {
            return "";
        }
        String current = memberRoleOf(group, uid);
        DdConfig.RoleGroup currentRole = findRoleGroup(current);
        if (currentRole != null && Math.max(0, currentRole.energy) == give
                && Math.max(0, currentRole.beEmotionEnergy) == receive) {
            return current;
        }
        for (DdConfig.RoleGroup role : config.roleGroups) {
            if (role == null || role.name == null || role.name.isEmpty()) {
                continue;
            }
            if (Math.max(0, role.energy) == give
                    && Math.max(0, role.beEmotionEnergy) == receive) {
                return role.name;
            }
        }
        return "";
    }

    /** 给成员设置角色组: 只写应贴分析字段, 不影响互贴执行设置; roleName 为空表示取消角色。 */
    private boolean assignMemberRole(DdConfig.Group group, long uid, String name, String roleName) {
        if (group.memberRoles == null) {
            group.memberRoles = new LinkedHashMap<>();
        }
        if (roleName == null || roleName.isEmpty()) {
            group.memberRoles.remove(uid);
            return true;
        }
        DdConfig.RoleGroup role = findRoleGroup(roleName);
        if (role == null) {
            return false;
        }
        group.memberRoles.put(uid, roleName);
        setBeExpectGive(group, uid, name, Math.max(0, role.energy));
        setBeExpectReceive(group, uid, name, Math.max(0, role.beEmotionEnergy));
        return true;
    }

    /** 应贴群块的消息明细入口，位于贴送/贴收差异查询之前。 */
    private View createBeMessageSection(DdConfig.Group group) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        TextView link = new TextView(this);
        link.setText("按消息查询贴贴详细情况");
        link.setTextSize(13f);
        link.setTextColor(0xFF1565C0);
        link.setPadding(dp(58), dp(8), dp(12), dp(8));
        link.setBackground(selectableBackground());
        final LinearLayout children = new LinearLayout(this);
        children.setOrientation(LinearLayout.VERTICAL);
        beMessageListContainers.put(group.cid, children);
        boolean expanded = beMessageExpanded.contains(group.cid);
        children.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (expanded) {
            fillBeMessageChildren(group.cid, children);
        }
        link.setOnClickListener(v -> {
            clearSearchFocus();
            collapseOtherBeGroups(group.cid);
            boolean open = children.getVisibility() == View.VISIBLE;
            if (!open) {
                fillBeMessageChildren(group.cid, children);
            }
            children.setVisibility(open ? View.GONE : View.VISIBLE);
            if (open) {
                beMessageExpanded.remove(group.cid);
            } else {
                beMessageExpanded.add(group.cid);
                notifyDingTalkEmotionMessage(group.cid, 0L);
            }
        });
        section.addView(link);
        section.addView(children);
        registerBeCollapsible(group.cid, children);
        return section;
    }

    /** 全部保留日期的普通/贴贴消息，最新在前。 */
    private void fillBeMessageChildren(String cid, LinearLayout container) {
        container.removeAllViews();
        JSONArray messages = DdEmotionJournal.loadStoredMessages(cid);
        if (messages.length() == 0) {
            container.addView(beDiffEmptyRow("暂无本地消息，正在补充最新记录"));
            return;
        }
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message != null) {
                container.addView(createBeMessageRow(cid, message));
            }
        }
    }

    private View createBeMessageRow(String cid, JSONObject message) {
        final long messageId = message.optLong("messageId", 0L);
        final String key = cid + "|" + messageId;
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        JSONArray givers = message.optJSONArray("givers");
        int giftCount = 0;
        int giftTotal = 0;
        if (givers != null) {
            for (int i = 0; i < givers.length(); i++) {
                JSONObject giver = givers.optJSONObject(i);
                if (giver == null) {
                    continue;
                }
                giftCount++;
                giftTotal += giver.has("energy")
                        ? giver.optInt("energy", 0) : giver.optInt("totalEnergy", 0);
            }
        }
        final boolean expandable = giftCount > 0;
        long senderUid = message.optLong("senderUid", 0L);
        String senderName = message.optString("senderName", "");
        if (senderName.isEmpty() && senderUid > 0L) {
            senderName = DdGroupCache.memberName(cid, senderUid);
        }
        if (senderName.isEmpty()) {
            senderName = senderUid > 0L ? String.valueOf(senderUid) : "未知用户";
        }
        TextView line = new TextView(this);
        line.setText(formatMessageTime(message.optLong("createdAt", 0L))
                + "[" + senderName + "]发送[" + message.optString("messageText", "") + "]"
                + "被贴" + giftCount + "次共" + giftTotal + "g");
        line.setTextSize(12f);
        line.setTextColor(expandable ? 0xFF2E7D32 : 0xFF616161);
        line.setPadding(dp(72), dp(5), dp(12), dp(5));
        block.addView(line);
        if (!expandable || messageId <= 0L) {
            return block;
        }
        line.setBackground(selectableBackground());
        final LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        beMessageGiftContainers.put(key, details);
        boolean expanded = beMessageGiftExpanded.contains(key);
        details.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (expanded) {
            fillBeMessageGiftRecords(cid, messageId, details);
        }
        line.setOnClickListener(v -> {
            clearSearchFocus();
            collapseOtherBeGroups(cid);
            boolean open = details.getVisibility() == View.VISIBLE;
            if (!open) {
                fillBeMessageGiftRecords(cid, messageId, details);
            }
            details.setVisibility(open ? View.GONE : View.VISIBLE);
            if (open) {
                beMessageGiftExpanded.remove(key);
            } else {
                beMessageGiftExpanded.add(key);
                notifyDingTalkEmotionMessage(cid, messageId);
            }
        });
        block.addView(details);
        registerBeCollapsible(cid, details);
        return block;
    }

    /** 单条消息的贴贴事件：本地与服务器合并后按时间升序，非首次有效贴标为待核实。 */
    private void fillBeMessageGiftRecords(String cid, long messageId, LinearLayout container) {
        container.removeAllViews();
        JSONObject message = DdEmotionJournal.loadStoredMessage(cid, messageId);
        JSONArray givers = message == null ? null : message.optJSONArray("givers");
        if (givers == null || givers.length() == 0) {
            container.addView(beDiffEmptyRow("暂无贴贴明细"));
            return;
        }
        List<JSONObject> events = new ArrayList<>();
        for (int i = 0; i < givers.length(); i++) {
            JSONObject event = givers.optJSONObject(i);
            if (event != null) {
                events.add(event);
            }
        }
        Collections.sort(events, (left, right) -> {
            int byTime = Long.compare(DdEmotionJournal.giverTime(left),
                    DdEmotionJournal.giverTime(right));
            if (byTime != 0) {
                return byTime;
            }
            return Long.compare(left.optLong("uid", 0L), right.optLong("uid", 0L));
        });
        for (JSONObject event : events) {
            long uid = event.optLong("uid", 0L);
            String name = DdGroupCache.memberName(cid, uid);
            if (name == null || name.isEmpty()) {
                name = String.valueOf(uid);
            }
            boolean pending = !event.optBoolean("first", false);
            TextView line = new TextView(this);
            line.setText(formatMessageTime(DdEmotionJournal.giverTime(event))
                    + "[" + name + "]贴" + event.optInt("energy", 0) + "g"
                    + (pending ? " 待核实" : ""));
            line.setTextSize(12f);
            line.setTextColor(pending ? 0xFFEF6C00 : 0xFF616161);
            line.setPadding(dp(88), dp(3), dp(12), dp(3));
            container.addView(line);
        }
    }

    private String formatMessageTime(long time) {
        if (time <= 0L) {
            return "未知时间";
        }
        return new SimpleDateFormat("dd日HH:mm:ss.SSS", Locale.getDefault())
                .format(new Date(time));
    }

    private void onEmotionMessagesUpdated(Intent intent) {
        String cid = intent.getStringExtra(DdHostEntry.EXTRA_CID);
        long messageId = intent.getLongExtra(DdHostEntry.EXTRA_EMOTION_MESSAGE_ID, 0L);
        if (cid == null) {
            return;
        }
        if (messageId > 0L) {
            LinearLayout container = beMessageGiftContainers.get(cid + "|" + messageId);
            if (container != null && container.getVisibility() == View.VISIBLE) {
                fillBeMessageGiftRecords(cid, messageId, container);
            }
        } else {
            LinearLayout container = beMessageListContainers.get(cid);
            if (container != null && container.getVisibility() == View.VISIBLE) {
                fillBeMessageChildren(cid, container);
            }
        }
    }

    /** 差异树的一行: 标题带差异人数, 点击展开/收起。 */
    private View createBeDiffSection(DdConfig.Group group, String mode) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        boolean give = "give".equals(mode);
        final String key = group.cid + "|" + mode;
        final List<DiffRow> rows = buildBeDiffRows(group, mode);
        TextView link = new TextView(this);
        link.setText((give ? "根据应贴数查询贴送差异明细" : "根据应贴数查询贴收差异明细")
                + "（" + rows.size() + "）");
        link.setTextSize(13f);
        link.setTextColor(0xFF1565C0);
        link.setPadding(dp(58), dp(8), dp(12), dp(8));
        link.setBackground(selectableBackground());
        final LinearLayout children = new LinearLayout(this);
        children.setOrientation(LinearLayout.VERTICAL);
        boolean expanded = beDiffExpanded.contains(key);
        children.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (expanded) {
            fillBeDiffChildren(group, mode, rows, children);
        }
        link.setOnClickListener(v -> {
            clearSearchFocus();
            collapseOtherBeGroups(group.cid);
            boolean open = children.getVisibility() == View.VISIBLE;
            if (!open && children.getChildCount() == 0) {
                fillBeDiffChildren(group, mode, rows, children);
            }
            children.setVisibility(open ? View.GONE : View.VISIBLE);
            if (open) {
                beDiffExpanded.remove(key);
            } else {
                beDiffExpanded.add(key);
            }
        });
        section.addView(link);
        section.addView(children);
        registerBeCollapsible(group.cid, children);
        return section;
    }

    /** 登记一个可收起的容器, 切到其它群时一并隐藏 */
    private void registerBeCollapsible(String cid, View container) {
        List<Runnable> list = beDiffCollapsers.get(cid);
        if (list == null) {
            list = new ArrayList<>();
            beDiffCollapsers.put(cid, list);
        }
        list.add(() -> container.setVisibility(View.GONE));
    }

    /** 展开某个群的内容前, 先把其它群已展开的树全部收起 */
    private void collapseOtherBeGroups(String cid) {
        for (Map.Entry<String, List<Runnable>> entry : beDiffCollapsers.entrySet()) {
            if (entry.getKey().equals(cid)) {
                continue;
            }
            for (Runnable hide : entry.getValue()) {
                hide.run();
            }
        }
        String prefix = cid + "|";
        java.util.Iterator<String> iterator = beDiffExpanded.iterator();
        while (iterator.hasNext()) {
            if (!iterator.next().startsWith(prefix)) {
                iterator.remove();
            }
        }
        iterator = beDiffMemberExpanded.iterator();
        while (iterator.hasNext()) {
            if (!iterator.next().startsWith(prefix)) {
                iterator.remove();
            }
        }
        iterator = beMessageExpanded.iterator();
        while (iterator.hasNext()) {
            if (!cid.equals(iterator.next())) {
                iterator.remove();
            }
        }
        iterator = beMessageGiftExpanded.iterator();
        while (iterator.hasNext()) {
            if (!iterator.next().startsWith(prefix)) {
                iterator.remove();
            }
        }
    }

    /** 统计某个群 应贴设置 与 实际贴出/贴收 不一致的成员, 差异大的排在前面。 */
    private List<DiffRow> buildBeDiffRows(DdConfig.Group group, String mode) {
        boolean give = "give".equals(mode);
        DdEmotionJournal.Interact data = interactOf(group.cid);
        Map<Long, Map<Long, Integer>> actualMap = give ? data.given : data.received;
        // 未设置的成员按 0 参与对比; 没配置的群/成员只要有实际贴贴也要列出来
        Map<Long, Integer> expected = new LinkedHashMap<>();
        Map<Long, String> names = new LinkedHashMap<>();
        for (DdConfig.Target target : group.targets) {
            if (target == null || target.uid <= 0L) {
                continue;
            }
            expected.put(target.uid, Math.max(0, give ? target.expectGive : target.expectReceive));
            if (target.name != null && !target.name.isEmpty()) {
                names.put(target.uid, target.name);
            }
        }
        Map<Long, Integer> all = new LinkedHashMap<>(expected);
        for (Long uid : actualMap.keySet()) {
            if (uid != null && uid > 0L && !all.containsKey(uid)) {
                all.put(uid, 0);
            }
        }
        List<DiffRow> rows = new ArrayList<>();
        for (Map.Entry<Long, Integer> entry : all.entrySet()) {
            long uid = entry.getKey();
            int wanted = entry.getValue();
            Map<Long, Integer> detail = actualMap.get(uid);
            int actual = sumEnergy(detail);
            if (actual == wanted) {
                continue;
            }
            String name = names.get(uid);
            if (name == null || name.isEmpty()) {
                name = DdGroupCache.memberName(group.cid, uid);
            }
            rows.add(new DiffRow(uid, name, wanted, actual, detail));
        }
        // 差异越大越靠前
        Collections.sort(rows, (a, b) -> Integer.compare(
                Math.abs(b.actual - b.expected), Math.abs(a.actual - a.expected)));
        return rows;
    }

    /** 展开第一层: 渲染成员差异行。 */
    private void fillBeDiffChildren(DdConfig.Group group, String mode,
                                    List<DiffRow> rows, LinearLayout container) {
        container.removeAllViews();
        if (rows.isEmpty()) {
            container.addView(beDiffEmptyRow("暂无差异"));
            return;
        }
        for (DiffRow row : rows) {
            container.addView(createBeDiffMemberRow(group, mode, row));
        }
    }

    /** 展开第二层: 单个成员与每个对象的贴贴能量, 按能量降序。 */
    private View createBeDiffMemberRow(DdConfig.Group group, String mode, DiffRow row) {
        boolean give = "give".equals(mode);
        final String key = group.cid + "|" + mode + "|" + row.uid;
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        int diff = row.actual - row.expected;
        int targets = row.detail == null ? 0 : row.detail.size();
        TextView title = new TextView(this);
        title.setText((give ? "贴送：" : "贴收：") + row.name
                + (diff > 0 ? "[多]" : "[少]") + Math.abs(diff) + "g(" + targets + ")");
        title.setTextSize(13f);
        title.setTextColor(diff > 0 ? 0xFF2E7D32 : 0xFFD32F2F);
        title.setPadding(dp(72), dp(6), dp(12), dp(6));
        title.setBackground(selectableBackground());
        final LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        boolean expanded = beDiffMemberExpanded.contains(key);
        details.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (expanded) {
            fillBeDiffDetails(group, mode, row, details);
        }
        title.setOnClickListener(v -> {
            clearSearchFocus();
            collapseOtherBeGroups(group.cid);
            boolean open = details.getVisibility() == View.VISIBLE;
            if (!open && details.getChildCount() == 0) {
                fillBeDiffDetails(group, mode, row, details);
            }
            details.setVisibility(open ? View.GONE : View.VISIBLE);
            if (open) {
                beDiffMemberExpanded.remove(key);
            } else {
                beDiffMemberExpanded.add(key);
            }
        });
        block.addView(title);
        block.addView(details);
        registerBeCollapsible(group.cid, details);
        return block;
    }

    /** 差异树第三层: 每个对手的合计, 点击再展开到时分秒毫秒的单条贴贴记录。 */
    private void fillBeDiffDetails(DdConfig.Group group, String mode, DiffRow row,
                                   LinearLayout container) {
        container.removeAllViews();
        final boolean give = "give".equals(mode);
        List<Map.Entry<Long, Integer>> entries = new ArrayList<>();
        if (row.detail != null) {
            for (Map.Entry<Long, Integer> entry : row.detail.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null && entry.getValue() > 0) {
                    entries.add(entry);
                }
            }
        }
        Collections.sort(entries, (a, b) -> Integer.compare(b.getValue(), a.getValue()));
        if (entries.isEmpty()) {
            container.addView(beDiffEmptyRow("暂无贴贴记录"));
            return;
        }
        final Map<String, List<long[]>> pairEvents = loadGiftEventsByPair(group.cid);
        for (Map.Entry<Long, Integer> entry : entries) {
            final long otherUid = entry.getKey();
            final String otherName = DdGroupCache.memberName(group.cid, otherUid);
            final String giftKey = group.cid + "|" + mode + "|" + row.uid + "|" + otherUid;
            LinearLayout pairBlock = new LinearLayout(this);
            pairBlock.setOrientation(LinearLayout.VERTICAL);
            final TextView summary = new TextView(this);
            summary.setText(give
                    ? "给[" + otherName + "]贴" + entry.getValue() + "g"
                    : "被[" + otherName + "]贴" + entry.getValue() + "g");
            summary.setTextSize(12f);
            summary.setTextColor(0xFF616161);
            summary.setPadding(dp(88), dp(3), dp(12), dp(3));
            summary.setBackground(selectableBackground());
            final LinearLayout records = new LinearLayout(this);
            records.setOrientation(LinearLayout.VERTICAL);
            boolean giftExpanded = beDiffGiftExpanded.contains(giftKey);
            records.setVisibility(giftExpanded ? View.VISIBLE : View.GONE);
            if (giftExpanded) {
                fillBeDiffGiftRecords(give, row, otherUid, otherName, pairEvents, records);
            }
            summary.setOnClickListener(v -> {
                clearSearchFocus();
                collapseOtherBeGroups(group.cid);
                boolean open = records.getVisibility() == View.VISIBLE;
                if (!open && records.getChildCount() == 0) {
                    fillBeDiffGiftRecords(give, row, otherUid, otherName, pairEvents, records);
                }
                records.setVisibility(open ? View.GONE : View.VISIBLE);
                if (open) {
                    beDiffGiftExpanded.remove(giftKey);
                } else {
                    beDiffGiftExpanded.add(giftKey);
                }
            });
            pairBlock.addView(summary);
            pairBlock.addView(records);
            registerBeCollapsible(group.cid, records);
            container.addView(pairBlock);
        }
    }

    /** 差异树第四层: 时分秒毫秒 + [贴出人]给[接收人]贴XXg 的单条记录。 */
    private void fillBeDiffGiftRecords(boolean give, DiffRow row, long otherUid, String otherName,
                                       Map<String, List<long[]>> pairEvents, LinearLayout container) {
        container.removeAllViews();
        String selfName = row.name == null || row.name.isEmpty()
                ? String.valueOf(row.uid) : row.name;
        long giverUid = give ? row.uid : otherUid;
        long receiverUid = give ? otherUid : row.uid;
        List<long[]> events = pairEvents.get(giverUid + "|" + receiverUid);
        if (events == null || events.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无明细记录");
            empty.setTextSize(12f);
            empty.setTextColor(0xFF9E9E9E);
            empty.setPadding(dp(104), dp(2), dp(12), dp(4));
            container.addView(empty);
            return;
        }
        SimpleDateFormat format = new SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault());
        for (long[] event : events) {
            String giverName = event[0] == row.uid ? selfName : otherName;
            String receiverName = event[1] == row.uid ? selfName : otherName;
            TextView line = new TextView(this);
            line.setText(format.format(new Date(event[3])) + " [" + giverName + "]给["
                    + receiverName + "]贴" + event[2] + "g");
            line.setTextSize(12f);
            line.setTextColor(0xFF757575);
            line.setPadding(dp(104), dp(2), dp(12), dp(2));
            container.addView(line);
        }
    }

    /** 当天有效贴贴记录按“贴出人|接收人”分组, 供差异树第四层使用 */
    private Map<String, List<long[]>> loadGiftEventsByPair(String cid) {
        Map<String, List<long[]>> result = new LinkedHashMap<>();
        JSONArray events = DdEmotionJournal.loadGiftEvents(cid,
                Math.max(0, config.perUserDailyLimit));
        for (int i = 0; i < events.length(); i++) {
            JSONObject item = events.optJSONObject(i);
            if (item == null) {
                continue;
            }
            long giver = item.optLong("giverUid", 0L);
            long receiver = item.optLong("receiverUid", 0L);
            int energy = item.optInt("energy", 0);
            long time = item.optLong("time", 0L);
            if (giver <= 0L || receiver <= 0L || energy <= 0) {
                continue;
            }
            String key = giver + "|" + receiver;
            List<long[]> list = result.get(key);
            if (list == null) {
                list = new ArrayList<>();
                result.put(key, list);
            }
            list.add(new long[]{giver, receiver, energy, time});
        }
        return result;
    }

    private TextView beDiffEmptyRow(String text) {
        TextView empty = new TextView(this);
        empty.setText(text);
        empty.setTextSize(12f);
        empty.setTextColor(0xFF757575);
        empty.setPadding(dp(72), dp(6), dp(12), dp(6));
        return empty;
    }

    /**
     * 点击树节点时把焦点从搜索框移走并收起键盘, 避免展开后列表自动滚回顶部。
     * 与 {@link #resetContentFocusAndScroll()} 一致, 让滚动容器自己持有焦点。
     */
    private void clearSearchFocus() {
        View focus = getCurrentFocus();
        if (focus instanceof EditText) {
            focus.clearFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            }
        }
        if (svContent != null) {
            svContent.requestFocus();
        }
    }

    private DdEmotionJournal.Interact interactOf(String cid) {
        DdEmotionJournal.Interact data = beInteractCache.get(cid);
        if (data == null) {
            data = DdEmotionJournal.interactToday(cid);
            beInteractCache.put(cid, data);
        }
        return data;
    }

    private int sumEnergy(Map<Long, Integer> detail) {
        int total = 0;
        if (detail != null) {
            for (Integer value : detail.values()) {
                if (value != null && value > 0) {
                    total += value;
                }
            }
        }
        return total;
    }

    /** 应贴差异树的一行数据 */
    private static final class DiffRow {
        final long uid;
        final String name;
        final int expected;
        final int actual;
        final Map<Long, Integer> detail;

        DiffRow(long uid, String name, int expected, int actual, Map<Long, Integer> detail) {
            this.uid = uid;
            this.name = name;
            this.expected = expected;
            this.actual = actual;
            this.detail = detail;
        }
    }

    private void openMemberList(DdConfig.Group group) {
        requestGroupMembersIfNeeded(group.cid);
        MemberAdapter adapter = new MemberAdapter(group, buildSelfExcludedItems(group), false, false);
        ListView listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setFastScrollEnabled(true);
        // 三个控件一行等宽: [设置克数输入框][一键设置我给TA贴][一键设置TA给我贴]
        final EditText taAllInput = new EditText(this);
        styleRoundedInput(taAllInput);
        taAllInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        taAllInput.setHint("设置克数");
        Button taGiveBtn = new Button(this);
        taGiveBtn.setText("一键设置我给TA贴");
        styleAsLinkButton(taGiveBtn);
        taGiveBtn.setOnClickListener(v -> {
            final int target = parseAllInput(taAllInput);
            final List<MemberItem> members = buildSelfExcludedItems(group);
            new AlertDialog.Builder(this)
                    .setTitle("一键设置所有成员我给TA贴")
                    .setMessage("将对本群全部 " + members.size() + " 个成员的“我给TA贴”设为 "
                            + target + "g, 是否确认?")
                    .setPositiveButton("确定", (d, w) -> {
                        for (MemberItem m : members) {
                            setTargetEnergyKeepBe(group, m.uid, m.name, target);
                        }
                        group.enabled = configuredCount(group) > 0;
                        saveQuietly(true);
                        buildGroupList();
                        refreshOpenMemberList();
                        ToastUtil.show(this, group.name + " 已将 " + members.size()
                                + " 人我给TA贴统一设为 " + target + "g");
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
        Button taReceiveBtn = new Button(this);
        taReceiveBtn.setText("一键设置TA给我贴");
        styleAsLinkButton(taReceiveBtn);
        taReceiveBtn.setOnClickListener(v -> {
            final int target = parseAllInput(taAllInput);
            final List<MemberItem> members = buildSelfExcludedItems(group);
            new AlertDialog.Builder(this)
                    .setTitle("一键设置所有成员TA给我贴")
                    .setMessage("将对本群全部 " + members.size() + " 个成员的“TA给我贴”设为 "
                            + target + "g, 是否确认?")
                    .setPositiveButton("确定", (d, w) -> {
                        for (MemberItem m : members) {
                            setTargetBeEmotion(group, m.uid, m.name, target);
                        }
                        group.enabled = configuredCount(group) > 0;
                        saveQuietly(true);
                        buildGroupList();
                        refreshOpenMemberList();
                        ToastUtil.show(this, group.name + " 已将 " + members.size()
                                + " 人TA给我贴统一设为 " + target + "g");
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
        LinearLayout taHeader = new LinearLayout(this);
        taHeader.setOrientation(LinearLayout.HORIZONTAL);
        taHeader.setGravity(Gravity.CENTER_VERTICAL);
        taHeader.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams taCell1 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        taCell1.setMargins(0, 0, dp(4), 0);
        taHeader.addView(taAllInput, taCell1);
        LinearLayout.LayoutParams taCell2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        taCell2.setMargins(0, 0, dp(4), 0);
        taHeader.addView(taGiveBtn, taCell2);
        taHeader.addView(taReceiveBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        // 昵称模糊筛选行, 位于对话框“关闭”按钮上方
        LinearLayout taContent = new LinearLayout(this);
        taContent.setOrientation(LinearLayout.VERTICAL);
        taContent.addView(taHeader, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        taContent.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listMaxHeight()));
        taContent.addView(buildFilterRow(adapter, listView), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        openMemberCid = group.cid;
        openMemberGroup = group;
        openMemberAdapter = adapter;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(group.name)
                .setView(taContent)
                .setPositiveButton(R.string.close, null)
                .create();
        dialog.setOnDismissListener(d -> {
            openMemberCid = null;
            openMemberGroup = null;
            openMemberAdapter = null;
            buildGroupList();
        });
        // 点成员直接配置“我给ta贴贴”的每日能量
        listView.setOnItemClickListener((parent, view, position, id) -> {
            MemberItem item = adapter.getItem(position);
            showMemberCountDialog2(group, item.uid, item.name);
        });
        dialog.show();
    }

    /** “TA贴”页的成员列表: 右侧显示当天“所有给TA贴/TA给所有贴”, 点成员弹出互贴详情。 */
    private void openTaMemberList(DdConfig.Group group) {
        requestGroupMembersIfNeeded(group.cid);
        MemberAdapter adapter = new MemberAdapter(group, buildTaMemberItems(group), false, false);
        adapter.setTaTotalsMode(true);
        ListView listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setFastScrollEnabled(true);
        LinearLayout taContent = new LinearLayout(this);
        taContent.setOrientation(LinearLayout.VERTICAL);
        taContent.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listMaxHeight()));
        // 昵称模糊筛选行, 位于对话框“关闭”按钮上方
        taContent.addView(buildFilterRow(adapter, listView), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        openTaMemberCid = group.cid;
        openTaMemberGroup = group;
        openTaMemberAdapter = adapter;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(group.name)
                .setView(taContent)
                .setPositiveButton(R.string.close, null)
                .create();
        dialog.setOnDismissListener(d -> {
            openTaMemberCid = null;
            openTaMemberGroup = null;
            openTaMemberAdapter = null;
            buildTaGroupList();
        });
        listView.setOnItemClickListener((parent, view, position, id) -> {
            MemberItem item = adapter.getItem(position);
            showTaPairDialog(group, item.uid, item.name);
        });
        dialog.show();
    }

    private void requestGroupMembersIfNeeded(String cid) {
        Map<Long, String> members = DdGroupCache.loadMembers(cid);
        boolean needMembers = needRefreshMembers(members);
        // 头像只有群拼图里的 4 个时也要补一次, 用 queryDisplayName 拿全量头像
        boolean needAvatars = DdGroupCache.loadAvatars(cid).size() < members.size()
                && avatarRequestedGroups.add(cid);
        if (needMembers || needAvatars) {
            notifyDingTalk(DdHostEntry.ACTION_QUERY_MEMBERS, cid);
        }
    }

    private List<MemberItem> buildMemberItems(DdConfig.Group group) {
        Map<Long, String> members = new LinkedHashMap<>(DdGroupCache.loadMembers(group.cid));
        // 小群或成员接口暂未返回时, 先用已有浇水榜补齐可选择的成员
        appendWaterRankMembers(members, DdGroupCache.loadWaterRank(group.cid));
        appendWaterRankMembers(members, DdGroupCache.loadWaterTotalRank(group.cid));
        for (DdConfig.Target target : group.targets) {
            if (!members.containsKey(target.uid) || members.get(target.uid) == null
                    || members.get(target.uid).isEmpty()) {
                members.put(target.uid, target.name == null ? "" : target.name);
            }
        }
        Map<Long, String> avatars = DdGroupCache.loadAvatars(group.cid);
        List<MemberItem> items = new ArrayList<>();
        for (Map.Entry<Long, String> entry : members.entrySet()) {
            long uid = entry.getKey();
            String name = entry.getValue() == null || entry.getValue().isEmpty()
                    ? "用户" + uid : entry.getValue();
            MemberItem item = new MemberItem(uid, name, avatars.get(uid), targetEnergyOf(group, uid));
            item.beEmotionTarget = beEmotionTargetOf(group, uid);
            items.add(item);
        }
        return items;
    }

    private static void appendWaterRankMembers(Map<Long, String> members, JSONObject rank) {
        JSONArray list = rank == null ? null : rank.optJSONArray("list");
        if (list == null) {
            return;
        }
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) {
                continue;
            }
            long uid = item.optLong("userId", item.optLong("uid", 0L));
            if (uid <= 0L) {
                continue;
            }
            String name = item.optString("displayName", "");
            if (name.isEmpty()) {
                name = item.optString("nick", item.optString("name", ""));
            }
            if (!members.containsKey(uid) || members.get(uid) == null || members.get(uid).isEmpty()) {
                members.put(uid, name);
            }
        }
    }

    /** “设贴”页成员列表: 排除当前登录账号本人, 避免出现自己贴自己。 */
    private List<MemberItem> buildSelfExcludedItems(DdConfig.Group group) {
        List<MemberItem> items = buildMemberItems(group);
        long selfUid = 0L;
        try {
            selfUid = DdAccount.load().optLong("uid", 0L);
        } catch (Throwable ignored) {
        }
        if (selfUid <= 0L) {
            return items;
        }
        List<MemberItem> filtered = new ArrayList<>();
        for (MemberItem item : items) {
            if (item.uid != selfUid) {
                filtered.add(item);
            }
        }
        return filtered;
    }

    /** “TA贴”成员列表: 在 buildMemberItems 基础上回填当天贴出/被贴总量。 */
    private List<MemberItem> buildTaMemberItems(DdConfig.Group group) {
        Map<Long, int[]> totals = DdEmotionJournal.loadMemberTotals(group.cid,
                config.perUserDailyLimit);
        List<MemberItem> items = buildMemberItems(group);
        // 统计以 emotion_messages + status 记录中的 UID 为准, 补齐当天已退群等不在成员缓存里的人
        appendStatOnlyMembers(group, items, totals.keySet());
        for (MemberItem item : items) {
            int[] v = totals.get(item.uid);
            item.totalGiven = v == null ? 0 : v[0];
            item.totalReceived = v == null ? 0 : v[1];
        }
        return items;
    }

    /** 把统计记录中出现、但成员列表中还没有的 UID 补进来; 昵称/头像优先取缓存, 缺失用“用户+UID”。 */
    private void appendStatOnlyMembers(DdConfig.Group group, List<MemberItem> items,
                                       Set<Long> statUids) {
        if (items == null || statUids == null || statUids.isEmpty()) {
            return;
        }
        Set<Long> known = new HashSet<>();
        for (MemberItem item : items) {
            known.add(item.uid);
        }
        Map<Long, String> names = null;
        Map<Long, String> avatars = null;
        for (Long value : statUids) {
            long uid = value == null ? 0L : value;
            if (uid <= 0L || !known.add(uid)) {
                continue;
            }
            if (names == null) {
                names = DdGroupCache.loadMembers(group.cid);
                avatars = DdGroupCache.loadAvatars(group.cid);
            }
            String name = names.get(uid);
            if (name == null || name.isEmpty()) {
                name = "用户" + uid;
            }
            items.add(new MemberItem(uid, name, avatars.get(uid), 0));
        }
    }

    private void refreshOpenMemberList() {
        if (openMemberAdapter != null && openMemberGroup != null) {
            DdAvatarLoader.refreshUrls();
            openMemberAdapter.replace(buildSelfExcludedItems(openMemberGroup));
        }
    }

    private void refreshOpenTaMemberList() {
        if (openTaMemberAdapter != null && openTaMemberGroup != null) {
            DdAvatarLoader.refreshUrls();
            openTaMemberAdapter.replace(buildTaMemberItems(openTaMemberGroup));
        }
    }

    /** “被贴”成员列表: 在 buildMemberItems 基础上回填当天已被贴总量与配置的应被贴目标。 */
    private List<MemberItem> buildBeMemberItems(DdConfig.Group group) {
        Map<Long, int[]> totals = DdEmotionJournal.loadMemberTotals(group.cid,
                config.perUserDailyLimit);
        List<MemberItem> items = buildMemberItems(group);
        for (MemberItem item : items) {
            int[] v = totals.get(item.uid);
            item.totalReceived = v == null ? 0 : v[1];
            // 应贴页只展示分析目标, 与互贴执行设置(energy/beEmotionEnergy)分离
            item.energy = beExpectGiveOf(group, item.uid);
            item.beEmotionTarget = beExpectReceiveOf(group, item.uid);
            item.role = memberRoleOf(group, item.uid);
        }
        return items;
    }

    private void refreshOpenBeMemberList() {
        if (openBeMemberAdapter != null && openBeMemberGroup != null) {
            DdAvatarLoader.refreshUrls();
            openBeMemberAdapter.replace(buildBeMemberItems(openBeMemberGroup));
        }
    }

    /** “设置计划浇水”成员列表: 回填每人计划克数与当天该成员浇出总量。 */
    private List<MemberItem> buildPlanMemberItems(DdConfig.Group group) {
        DdAvatarLoader.refreshUrls();
        List<MemberItem> items = buildMemberItems(group);
        Map<Long, Integer> actual = new LinkedHashMap<>();
        JSONArray rank = DdGroupCache.loadWaterRank(group.cid).optJSONArray("list");
        if (rank != null) {
            for (int i = 0; i < rank.length(); i++) {
                JSONObject entry = rank.optJSONObject(i);
                if (entry == null) {
                    continue;
                }
                long uid = entry.optLong("userId", entry.optLong("uid", 0L));
                if (uid <= 0L) {
                    continue;
                }
                actual.put(uid, Math.max(0, (int) longValue(entry, "totalEnergy",
                        "personalTotalEnergy", "energy", "waterEnergy")));
            }
        }
        for (MemberItem item : items) {
            item.plannedWater = plannedWaterOf(group, item.uid);
            Integer a = actual.get(item.uid);
            item.water = a == null ? 0 : a;
        }
        return items;
    }

    private void refreshOpenPlanMemberList() {
        if (openPlanAdapter != null && openPlanGroup != null) {
            DdAvatarLoader.refreshUrls();
            openPlanAdapter.replace(buildPlanMemberItems(openPlanGroup));
            refreshPlanSummary();
        }
    }

    /** “设置计划浇水”成员列表: 右侧只显示设置数, 顶部一个输入框+一键设置; 头部汇总缺水。 */
    private void openPlanMemberList(DdConfig.Group group) {
        requestGroupMembersIfNeeded(group.cid);
        MemberAdapter adapter = new MemberAdapter(group, buildPlanMemberItems(group), false, false);
        adapter.setPlanMode(true);
        ListView listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setFastScrollEnabled(true);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(8), dp(12), dp(4));
        final EditText planAllInput = new EditText(this);
        styleRoundedInput(planAllInput);
        planAllInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        planAllInput.setHint("设置克数");
        Button planSetAllBtn = new Button(this);
        planSetAllBtn.setText("一键设置");
        styleAsLinkButton(planSetAllBtn);
        planSetAllBtn.setOnClickListener(v -> {
            final int target = parseAllInput(planAllInput);
            final List<MemberItem> members = buildMemberItems(group);
            new AlertDialog.Builder(this)
                    .setTitle("一键设置所有成员计划浇水")
                    .setMessage("将对本群全部 " + members.size() + " 个成员的“计划浇水”设为 "
                            + target + "g, 是否确认?")
                    .setPositiveButton("确定", (d, w) -> {
                        for (MemberItem m : members) {
                            setPlannedWater(group, m.uid, m.name, target);
                        }
                        group.enabled = configuredCount(group) > 0;
                        saveQuietly(true);
                        refreshOpenPlanMemberList();
                        ToastUtil.show(this, group.name + " 已将 " + members.size()
                                + " 人计划浇水统一设为 " + target + "g");
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        inLp.setMargins(0, 0, dp(4), 0);
        header.addView(planAllInput, inLp);
        header.addView(planSetAllBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        content.addView(header);

        final TextView summary = new TextView(this);
        summary.setTextSize(12f);
        summary.setPadding(dp(12), 0, dp(12), dp(4));
        content.addView(summary);

        content.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listMaxHeight()));
        content.addView(buildFilterRow(adapter, listView), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        openPlanCid = group.cid;
        openPlanGroup = group;
        openPlanAdapter = adapter;
        openPlanStatus = summary;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(group.name + " 计划浇水")
                .setView(content)
                .setPositiveButton(R.string.close, null)
                .create();
        dialog.setOnDismissListener(d -> {
            openPlanCid = null;
            openPlanGroup = null;
            openPlanAdapter = null;
            openPlanStatus = null;
        });
        listView.setOnItemClickListener((parent, view, position, id) -> {
            MemberItem item = adapter.getItem(position);
            showPlanWaterDialog(group, item.uid, item.name);
        });
        refreshPlanSummary();
        dialog.show();
    }

    /** 头部汇总: 计划合计、当天已浇、缺水。 */
    private void refreshPlanSummary() {
        if (openPlanStatus == null) {
            return;
        }
        int planned = 0;
        int actual = 0;
        if (openPlanAdapter != null) {
            for (int i = 0; i < openPlanAdapter.getCount(); i++) {
                MemberItem item = openPlanAdapter.getItem(i);
                planned += item.plannedWater;
                actual += item.water;
            }
        }
        int shortfall = Math.max(0, planned - actual);
        openPlanStatus.setText("计划合计 " + planned + "g; 当天已浇 " + actual
                + "g; 缺水 " + shortfall + "g");
    }

    /** 单成员设置计划浇水。 */
    private void showPlanWaterDialog(DdConfig.Group group, long uid, String name) {
        EditText input = new EditText(this);
        styleRoundedInput(input);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("设置数(克)");
        input.setText(String.valueOf(plannedWaterOf(group, uid)));
        new AlertDialog.Builder(this)
                .setTitle(name + " 计划浇水")
                .setMessage("0 表示不设置; 填该成员每日计划浇水克数, 用于统计缺水(计划-当天已浇)")
                .setView(input)
                .setPositiveButton("确定", (dialog, which) -> {
                    int value = 0;
                    try {
                        value = Integer.parseInt(input.getText().toString().trim());
                    } catch (Throwable ignored) {
                    }
                    final int planned = Math.max(0, value);
                    setPlannedWater(group, uid, name, planned);
                    group.enabled = configuredCount(group) > 0;
                    saveQuietly(true);
                    refreshOpenPlanMemberList();
                    ToastUtil.show(this, name + " 计划浇水已设为 " + planned + "g");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void openBeMemberList(DdConfig.Group group) {
        requestGroupMembersIfNeeded(group.cid);
        // 进入成员列表即视为切换内容, 返回时差异树保持收起
        beDiffExpanded.clear();
        beDiffMemberExpanded.clear();
        beDiffGiftExpanded.clear();
        MemberAdapter adapter = new MemberAdapter(group, buildBeMemberItems(group), false, false);
        adapter.setBeEmotionMode(true);
        adapter.setRoleAssignMode(true);
        ListView listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setFastScrollEnabled(true);
        // 行内勾选框/角色下拉不抢焦点, 保证点击行仍能打开成员设置
        listView.setItemsCanFocus(false);
        final AutoCompleteTextView beRoleInput = new AutoCompleteTextView(this) {
            @Override
            protected void onFocusChanged(boolean focused, int direction,
                                          android.graphics.Rect previouslyFocusedRect) {
                super.onFocusChanged(focused, direction, previouslyFocusedRect);
                // 系统自动聚焦时不展开下拉, 只有用户点进来才保留
                if (focused && !userTouchedAfterTabSwitch) {
                    dismissDropDown();
                }
            }

            @Override
            public void onFilterComplete(int count) {
                // 自动筛选结果到达后父类会展开下拉, 系统自动聚焦时直接跳过
                if (!userTouchedAfterTabSwitch) {
                    return;
                }
                super.onFilterComplete(count);
            }
        };
        beRoleInput.setSingleLine(true);
        beRoleInput.setTextSize(13f);
        // 灰色提示字号调小, 保证在压缩后的输入框里完整显示
        setSmallHint(beRoleInput, "选择角色组", 0.75f);
        beRoleInput.setHintTextColor(0xFF9E9E9E);
        beRoleInput.setThreshold(0);
        styleRoundedInput(beRoleInput);
        beRoleInput.setPadding(dp(8), dp(4), dp(6), dp(4));
        final ArrayAdapter<String> beRoleAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_dropdown_item_1line, new ArrayList<String>());
        beRoleInput.setAdapter(beRoleAdapter);
        refreshRoleOptions(beRoleAdapter);
        beRoleInput.setOnClickListener(v -> {
            beRoleInput.requestFocus();
            beRoleInput.showDropDown();
            // 输入法弹出后可能把下拉收起, 稍后再补一次
            beRoleInput.postDelayed(beRoleInput::showDropDown, 150);
        });
        beRoleInput.setOnFocusChangeListener((v, hasFocus) -> {
            // 仅用户主动点击后的聚焦才展开下拉, 避免系统自动聚焦时弹出下拉抢焦点
            if (hasFocus && userTouchedAfterTabSwitch) {
                beRoleInput.postDelayed(beRoleInput::showDropDown, 150);
            }
        });
        TextView selectAllBtn = buildFilterButton("全选", false);
        selectAllBtn.setOnClickListener(v -> {
            int count = adapter.selectAllVisible();
            ToastUtil.show(this, "已勾选 " + count + " 人");
        });
        TextView clearCheckBtn = buildFilterButton("清空", false);
        clearCheckBtn.setOnClickListener(v -> {
            adapter.clearChecked();
            ToastUtil.show(this, "已清空勾选");
        });
        Button applyRoleBtn = new Button(this);
        applyRoleBtn.setText("一键设置角色");
        styleAsLinkButton(applyRoleBtn);
        applyRoleBtn.setOnClickListener(v -> {
            final String roleName = beRoleInput.getText().toString().trim();
            if (roleName.isEmpty()) {
                ToastUtil.show(this, "请先选择用户角色组");
                return;
            }
            DdConfig.RoleGroup role = findRoleGroup(roleName);
            if (role == null) {
                ToastUtil.show(this, "角色组不存在, 请先在应贴页角色设置中添加");
                return;
            }
            final List<MemberItem> checked = adapter.checkedItems();
            if (checked.isEmpty()) {
                ToastUtil.show(this, "请先勾选用户");
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("一键设置角色")
                    .setMessage("将把勾选的 " + checked.size() + " 个成员设为角色组“" + roleName
                            + "”(TA应贴别人总数 " + role.energy + "g / 别人应贴TA总数 "
                            + role.beEmotionEnergy + "g), 是否确认?")
                    .setPositiveButton("确定", (d, w) -> {
                        int done = 0;
                        for (MemberItem m : checked) {
                            if (assignMemberRole(group, m.uid, m.name, roleName)) {
                                done++;
                            }
                        }
                        adapter.clearChecked();
                        saveQuietly(true);
                        buildBeGroupList();
                        adapter.replace(buildBeMemberItems(group));
                        ToastUtil.show(this, group.name + " 已将 " + done
                                + " 人设为角色组 " + roleName);
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(8), dp(12), dp(4));
        LinearLayout.LayoutParams selectAllLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        selectAllLp.setMargins(0, 0, dp(4), 0);
        header.addView(selectAllBtn, selectAllLp);
        LinearLayout.LayoutParams clearCheckLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        clearCheckLp.setMargins(0, 0, dp(4), 0);
        header.addView(clearCheckBtn, clearCheckLp);
        LinearLayout.LayoutParams beRoleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        beRoleLp.setMargins(0, 0, dp(4), 0);
        header.addView(beRoleInput, beRoleLp);
        header.addView(applyRoleBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, memberListHeight()));
        // 昵称模糊筛选行, 位于对话框“关闭”按钮上方
        content.addView(buildFilterRow(adapter, listView), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        openBeMemberCid = group.cid;
        openBeMemberGroup = group;
        openBeMemberAdapter = adapter;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(group.name)
                .setView(content)
                .setPositiveButton(R.string.close, null)
                .create();
        dialog.setOnDismissListener(d -> {
            openBeMemberCid = null;
            openBeMemberGroup = null;
            openBeMemberAdapter = null;
            buildBeGroupList();
        });
        listView.setOnItemClickListener((parent, view, position, id) -> {
            MemberItem item = adapter.getItem(position);
            showBeEmotionCountDialog(group, item.uid, item.name);
        });
        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            MemberItem item = adapter.getItem(position);
            showBeEmotionCountDialog(group, item.uid, item.name);
            return true;
        });
        dialog.show();
    }

    private void refreshOpenPairList() {
        if (openPairAdapter != null && openPairGroup != null) {
            DdAvatarLoader.refreshUrls();
            openPairAdapter.replace(buildPairItems(openPairGroup, openPairPivotUid));
        }
    }

    /** 列表筛选能力, 供通用筛选行使用。 */
    private interface FilterAccessor {
        void setFilter(String keyword);

        int getFilteredCount();
    }

    /** 群名筛选关键字的写入回调。 */
    private interface GroupFilterSetter {
        void set(String keyword);
    }

    /** 与使用说明页一致的白色圆角搜索条容器 */
    private LinearLayout buildFilterBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundResource(R.drawable.bg_user_guide_search);
        bar.setPadding(dp(14), 0, dp(5), 0);
        return bar;
    }

    /** 圆角搜索条内的输入框, 去掉默认下划线 */
    private EditText buildFilterInput(String text, String hint) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(hint);
        input.setText(text == null ? "" : text);
        input.setBackground(null);
        input.setTextSize(14f);
        input.setGravity(Gravity.CENTER_VERTICAL);
        input.setPadding(0, 0, dp(4), 0);
        return input;
    }

    /** 圆角胶囊按钮: primary=true 蓝底白字, false 浅蓝底蓝字 */
    private TextView buildFilterButton(String text, boolean primary) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setGravity(Gravity.CENTER);
        btn.setTextSize(13f);
        btn.setMinWidth(dp(52));
        btn.setPadding(dp(12), 0, dp(12), 0);
        btn.setBackgroundResource(primary
                ? R.drawable.bg_user_guide_button_primary : R.drawable.bg_user_guide_button);
        btn.setTextColor(primary ? 0xFFFFFFFF
                : ContextCompat.getColor(this, R.color.colorPrimary));
        btn.setClickable(true);
        return btn;
    }

    /** 贴贴浇水设置内统一输入框: 白色圆角底, 左右留白, 不使用下划线 */
    private void styleRoundedInput(EditText input) {
        input.setBackgroundResource(R.drawable.bg_user_guide_search);
        input.setPadding(dp(10), dp(4), dp(10), dp(4));
        input.setMinimumHeight(dp(38));
        input.setHintTextColor(0xFF9E9E9E);
    }

    /** 灰色提示文字: 字号按比例缩小, 避免输入框压缩后提示内容被截断 */
    private void setSmallHint(TextView input, String text, float scale) {
        if (input == null) {
            return;
        }
        if (text == null) {
            input.setHint(null);
            return;
        }
        SpannableString hint = new SpannableString(text);
        hint.setSpan(new RelativeSizeSpan(scale), 0, hint.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        input.setHint(hint);
    }

    /** 构建“筛选按钮 + 群名模糊输入框”行, 放在选项卡文字描述下方、群列表上方。 */
    private View buildGroupFilterRow(String initial, GroupFilterSetter setter, Runnable rebuild) {
        return buildGroupFilterRow(initial, setter, rebuild, null);
    }

    private View buildGroupFilterRow(String initial, GroupFilterSetter setter, Runnable rebuild,
                                     EditText[] inputHolder) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(6), dp(8), dp(4));
        LinearLayout bar = buildFilterBar();
        EditText input = buildFilterInput(initial, "搜索");
        if (inputHolder != null) {
            inputHolder[0] = input;
        }
        TextView filterBtn = buildFilterButton("筛选", true);
        filterBtn.setOnClickListener(v -> {
            setter.set(input.getText().toString());
            rebuild.run();
        });
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                setter.set(s == null ? "" : s.toString());
                rebuild.run();
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
            }
        });
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        inputLp.setMargins(0, 0, dp(4), 0);
        bar.addView(input, inputLp);
        bar.addView(filterBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        row.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        return row;
    }

    /** 构建“昵称筛选 + 上一个/下一个”行, 放在对话框“关闭”按钮上方; 输入实时过滤, 上/下在过滤结果中定位。 */
    private View buildFilterRow(FilterAccessor accessor, ListView listView) {
        final int[] cursor = {0};
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(6), dp(8), dp(6));
        // 不透明底色, 避免列表内容透到搜索行区域
        row.setBackgroundColor(Color.WHITE);
        LinearLayout bar = buildFilterBar();
        EditText input = buildFilterInput("", "搜索");
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                accessor.setFilter(s == null ? "" : s.toString());
                cursor[0] = 0;
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
            }
        });
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        inputLp.setMargins(0, 0, dp(4), 0);
        bar.addView(input, inputLp);
        TextView prevBtn = buildFilterButton("向上翻", false);
        prevBtn.setOnClickListener(v -> scrollToFilteredMatch(accessor, listView, -1, cursor));
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        prevLp.setMargins(dp(4), 0, 0, 0);
        bar.addView(prevBtn, prevLp);
        TextView nextBtn = buildFilterButton("向下翻", false);
        nextBtn.setOnClickListener(v -> scrollToFilteredMatch(accessor, listView, 1, cursor));
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        nextLp.setMargins(dp(6), 0, 0, 0);
        bar.addView(nextBtn, nextLp);
        row.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        return row;
    }

    /** 在筛选结果中循环定位到上/下一项并滚动到可见位置。 */
    private void scrollToFilteredMatch(FilterAccessor accessor, ListView listView, int step, int[] cursor) {
        int count = accessor.getFilteredCount();
        if (count <= 0) {
            return;
        }
        int pos = (cursor[0] + step) % count;
        if (pos < 0) {
            pos += count;
        }
        cursor[0] = pos;
        listView.smoothScrollToPosition(pos);
        listView.setSelection(pos);
    }

    /** 选中成员 pivot 后, 列出其与群内其他成员的当天互贴详情。 */
    private void showTaPairDialog(DdConfig.Group group, long pivotUid, String pivotName) {
        requestGroupMembersIfNeeded(group.cid);
        DdAvatarLoader.refreshUrls();
        List<MemberItem> items = buildPairItems(group, pivotUid);
        if (items.isEmpty()) {
            ToastUtil.show(this, "该群暂无其他成员");
            return;
        }
        MemberAdapter adapter = new MemberAdapter(group, items, false, true);
        openPairCid = group.cid;
        openPairPivotUid = pivotUid;
        openPairGroup = group;
        openPairAdapter = adapter;
        ListView listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setFastScrollEnabled(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        TextView header = new TextView(this);
        String taName = (pivotName == null || pivotName.isEmpty()) ? "用户" + pivotUid : pivotName;
        header.setText("TA：" + taName + "  与群内其他人的互贴详情(当天)");
        header.setTextSize(13f);
        header.setPadding(dp(16), dp(10), dp(16), dp(6));
        content.addView(header);
        content.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listMaxHeight()));
        // 昵称模糊筛选行, 位于对话框“关闭”按钮上方
        content.addView(buildFilterRow(adapter, listView));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(group.name)
                .setView(content)
                .setPositiveButton(R.string.close, null)
                .create();
        dialog.setOnDismissListener(d -> {
            openPairCid = null;
            openPairPivotUid = 0L;
            openPairGroup = null;
            openPairAdapter = null;
        });
        dialog.show();
    }

    private List<MemberItem> buildPairItems(DdConfig.Group group, long pivotUid) {
        Map<Long, int[]> pair = DdEmotionJournal.loadPairEmotions(group.cid, pivotUid,
                config.perUserDailyLimit);
        List<MemberItem> members = buildMemberItems(group);
        List<MemberItem> result = new ArrayList<>();
        for (MemberItem member : members) {
            if (member.uid == pivotUid) {
                continue;
            }
            MemberItem item = new MemberItem(member.uid, member.name, member.mediaId, member.energy);
            result.add(item);
        }
        // 互贴详情同样以统计记录为准, 补上当天已退群等不在成员缓存里的对方
        appendStatOnlyMembers(group, result, pair.keySet());
        for (MemberItem item : result) {
            int[] value = pair.get(item.uid);
            item.pairGiven = value == null ? 0 : value[0];
            item.pairReceived = value == null ? 0 : value[1];
        }
        return result;
    }

    /**
     * 缓存为空, 或存在任意未解析昵称, 都重新向钉钉查询一次。
     * 旧缓存可能只有自己一条有名字, 不能因为存在个别非空昵称就跳过刷新。
     */
    private boolean needRefreshMembers(Map<Long, String> members) {
        if (members.isEmpty()) {
            return true;
        }
        for (String name : members.values()) {
            if (name == null || name.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private void showMemberCountDialog(DdConfig.Group group, long uid, String name,
                                       Runnable... after) {
        EditText input = new EditText(this);
        styleRoundedInput(input);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(targetEnergyOf(group, uid)));
        new AlertDialog.Builder(this)
                .setTitle(name + " 每日贴TA能量")
                .setMessage("0 表示不贴; 填每天要贴出的总能量(克), 按 99/66/10/5/3/1 档位累计")
                .setView(input)
                .setPositiveButton("确定", (dialog, which) -> {
                    int energy = 0;
                    try {
                        energy = Integer.parseInt(input.getText().toString().trim());
                    } catch (Throwable ignored) {
                    }
                    int value = Math.max(0, energy);
                    setTargetEnergy(group, uid, name, value);
                    group.enabled = configuredCount(group) > 0;
                    saveQuietly(true);
                    buildGroupList();
                    refreshOpenMemberList();
                    if (after != null) {
                        for (Runnable callback : after) {
                            if (callback != null) {
                                callback.run();
                            }
                        }
                    }
                    ToastUtil.show(this, name + " 已设置 " + value + "g/天");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** “设贴”页单成员设置: 同时设置“我给TA贴”与“TA给我贴”, 两输入框一行等宽。 */
    private void showMemberCountDialog2(DdConfig.Group group, long uid, String name) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(8));
        EditText giveInput = new EditText(this);
        styleRoundedInput(giveInput);
        giveInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        giveInput.setHint("我给TA贴");
        giveInput.setText(String.valueOf(targetEnergyOf(group, uid)));
        EditText receiveInput = new EditText(this);
        styleRoundedInput(receiveInput);
        receiveInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        receiveInput.setHint("TA给我贴");
        receiveInput.setText(String.valueOf(beEmotionTargetOf(group, uid)));
        LinearLayout.LayoutParams giveLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        giveLp.setMargins(0, 0, dp(6), 0);
        box.addView(giveInput, giveLp);
        box.addView(receiveInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        new AlertDialog.Builder(this)
                .setTitle(name + " 互贴")
                .setMessage("左边设置“我给TA贴”(按 99/66/10/5/3/1 档位累计, 0 表示不贴); "
                        + "右边设置“TA给我贴”(填目标能量克, 0 表示不设置)")
                .setView(box)
                .setPositiveButton("确定", (dialog, which) -> {
                    int give = 0;
                    int receive = 0;
                    try {
                        give = Integer.parseInt(giveInput.getText().toString().trim());
                    } catch (Throwable ignored) {
                    }
                    try {
                        receive = Integer.parseInt(receiveInput.getText().toString().trim());
                    } catch (Throwable ignored) {
                    }
                    final int giveValue = Math.max(0, give);
                    final int receiveValue = Math.max(0, receive);
                    setTargetEnergyKeepBe(group, uid, name, giveValue);
                    setTargetBeEmotion(group, uid, name, receiveValue);
                    group.enabled = configuredCount(group) > 0;
                    saveQuietly(true);
                    buildGroupList();
                    refreshOpenMemberList();
                    ToastUtil.show(this, name + " 已设置 我给TA贴 " + giveValue
                            + "g / TA给我贴 " + receiveValue + "g");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showBeEmotionCountDialog(DdConfig.Group group, long uid, String name) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(8));
        EditText selfInput = new EditText(this);
        styleRoundedInput(selfInput);
        selfInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        selfInput.setHint("TA应贴别人总数");
        selfInput.setText(String.valueOf(beExpectGiveOf(group, uid)));
        EditText otherInput = new EditText(this);
        styleRoundedInput(otherInput);
        otherInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        otherInput.setHint("别人应贴TA总数");
        otherInput.setText(String.valueOf(beExpectReceiveOf(group, uid)));
        LinearLayout.LayoutParams selfLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        selfLp.setMargins(0, 0, dp(6), 0);
        box.addView(selfInput, selfLp);
        box.addView(otherInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        new AlertDialog.Builder(this)
                .setTitle(name + " 应贴设置")
                .setMessage("左边设置“TA应贴别人总数”, 右边设置“别人应贴TA总数”, 均填目标能量(克); 0 表示不设置")
                .setView(box)
                .setPositiveButton("确定", (dialog, which) -> {
                    int self = 0;
                    int other = 0;
                    try {
                        self = Integer.parseInt(selfInput.getText().toString().trim());
                    } catch (Throwable ignored) {
                    }
                    try {
                        other = Integer.parseInt(otherInput.getText().toString().trim());
                    } catch (Throwable ignored) {
                    }
                    final int selfValue = Math.max(0, self);
                    final int otherValue = Math.max(0, other);
                    // 只写应贴分析字段, 不能影响互贴执行设置
                    setBeExpectGive(group, uid, name, selfValue);
                    setBeExpectReceive(group, uid, name, otherValue);
                    // 数值与当前角色不一致时, 尝试匹配其他角色组, 都不匹配则改为未设置
                    String matchedRole = matchRoleByValues(group, uid, selfValue, otherValue);
                    if (group.memberRoles == null) {
                        group.memberRoles = new LinkedHashMap<>();
                    }
                    if (matchedRole.isEmpty()) {
                        group.memberRoles.remove(uid);
                    } else {
                        group.memberRoles.put(uid, matchedRole);
                    }
                    saveQuietly(true);
                    buildBeGroupList();
                    refreshOpenBeMemberList();
                    String roleHint = matchedRole.isEmpty() ? "，未匹配角色组已设为未设置"
                            : "，已匹配角色组 " + matchedRole;
                    ToastUtil.show(this, name + " 已设置 TA应贴别人总数 " + selfValue
                            + "g / 别人应贴TA总数 " + otherValue + "g" + roleHint);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static class MemberItem {
        final long uid;
        final String name;
        String mediaId;
        int energy;
        int water;
        /** 浇水时间明细: 单条动态的 gmtCreate 毫秒时间戳 */
        long waterTime;
        /** 动态类型: WATER 显示克数, PLANT 显示“种树”。 */
        String feedType = "";
        /** 互贴详情模式: pivot(选中成员) 给该成员的能量 */
        int pairGiven;
        /** 互贴详情模式: 该成员给 pivot(选中成员) 的能量 */
        int pairReceived;
        /** TA贴成员列表: 该成员贴给所有人的能量(uid->all) */
        int totalGiven;
        /** TA贴成员列表: 所有人贴给该成员的能量(all->uid) */
        int totalReceived;
        /** 被贴成员列表: 配置的“应被贴”目标能量(克), 0=未设置 */
        int beEmotionTarget;
        /** 计划浇水: 每日计划浇水克数 */
        int plannedWater;
        /** 应贴用户角色组名, 空表示未设置角色 */
        String role = "";

        MemberItem(long uid, String name, String mediaId, int energy) {
            this.uid = uid;
            this.name = name;
            this.mediaId = mediaId == null ? "" : mediaId;
            this.energy = energy;
        }
    }

    /** 钉钉独立成员列表控件; waterMode 时右侧显示当日克数, 否则显示贴贴能量。 */
    private class MemberAdapter extends BaseAdapter implements FilterAccessor {
        private final DdConfig.Group group;
        private final boolean waterMode;
        private final boolean pairMode;
        /** 浇水时间明细: 保持服务器分页数据的时间倒序，右侧第二行显示时间。 */
        private boolean waterFeedMode;
        /** TA贴成员列表: 右侧显示该成员贴出/被贴总量, 而非默认的“我给TA贴/TA给我贴”。 */
        private boolean taTotalsMode;
        /** 被贴成员列表: 右侧显示“应被贴/已被贴”。 */
        private boolean beEmotionMode;
        /** 应贴成员列表: 行首勾选框 + 行尾角色组下拉 */
        private boolean roleAssignMode;
        /** 应贴成员列表已勾选的成员 uid */
        private final Set<Long> checkedUids = new HashSet<>();
        /** 计划浇水成员列表: 右侧只显示“设置数”。 */
        private boolean planMode;
        /** 完整成员列表(未筛选) */
        private List<MemberItem> allItems;
        /** 当前展示列表(按昵称筛选后) */
        private List<MemberItem> items;
        /** 昵称模糊筛选关键字, 空串表示不筛选 */
        private String filterKeyword = "";

        MemberAdapter(DdConfig.Group group, List<MemberItem> items, boolean waterMode,
                      boolean pairMode) {
            this.group = group;
            this.allItems = items;
            this.items = items;
            this.waterMode = waterMode;
            this.pairMode = pairMode;
            sortItems();
        }

        void setWaterFeedMode(boolean v) {
            waterFeedMode = v;
            sortItems();
            notifyDataSetChanged();
        }

        void setTaTotalsMode(boolean v) {
            this.taTotalsMode = v;
            sortItems();
            notifyDataSetChanged();
        }

        void setBeEmotionMode(boolean v) {
            this.beEmotionMode = v;
            sortItems();
            notifyDataSetChanged();
        }

        void setPlanMode(boolean v) {
            this.planMode = v;
            sortItems();
            notifyDataSetChanged();
        }

        /** 应贴成员列表: 行首勾选框 + 行尾角色组下拉, 支持批量设置角色。 */
        void setRoleAssignMode(boolean v) {
            this.roleAssignMode = v;
            notifyDataSetChanged();
        }

        /** 勾选当前展示(含搜索筛选结果)的全部成员, 返回勾选数 */
        int selectAllVisible() {
            int visible = 0;
            if (items != null) {
                for (MemberItem item : items) {
                    checkedUids.add(item.uid);
                    visible++;
                }
            }
            notifyDataSetChanged();
            return visible;
        }

        void clearChecked() {
            checkedUids.clear();
            notifyDataSetChanged();
        }

        /** 已勾选成员, 按当前展示顺序返回 */
        List<MemberItem> checkedItems() {
            List<MemberItem> result = new ArrayList<>();
            if (items != null) {
                for (MemberItem item : items) {
                    if (checkedUids.contains(item.uid)) {
                        result.add(item);
                    }
                }
            }
            return result;
        }

        void replace(List<MemberItem> value) {
            allItems = value;
            applyFilter();
        }

        /** 按昵称模糊筛选(不区分大小写), 空串恢复全部。 */
        @Override
        public void setFilter(String keyword) {
            filterKeyword = keyword == null ? "" : keyword.trim();
            applyFilter();
        }

        @Override
        public int getFilteredCount() {
            return getCount();
        }

        private void applyFilter() {
            if (allItems == null) {
                items = new ArrayList<>();
            } else if (filterKeyword.isEmpty()) {
                items = allItems;
            } else {
                String kw = filterKeyword.toLowerCase();
                List<MemberItem> filtered = new ArrayList<>();
                for (MemberItem it : allItems) {
                    if (it.name != null && it.name.toLowerCase().contains(kw)) {
                        filtered.add(it);
                    }
                }
                items = filtered;
            }
            sortItems();
            notifyDataSetChanged();
        }

        /**
         * 按右侧上面一行数值降序排列, 相同时再按右侧下面一行数值降序。
         * 设贴: 我给TA贴 / TA给我贴; 贴情: 所有给TA贴 / TA给所有贴;
         * 应贴: TA应贴别人总数 / 别人应贴TA总数; 互贴详情: TA给这个人贴 / 这个人给TA贴。
         */
        private void sortItems() {
            if (waterFeedMode || items == null || items.size() < 2) {
                return;
            }
            Collections.sort(items, (a, b) -> {
                int primary = Integer.compare(sortPrimary(b), sortPrimary(a));
                if (primary != 0) {
                    return primary;
                }
                return Integer.compare(sortSecondary(b), sortSecondary(a));
            });
        }

        private int sortPrimary(MemberItem it) {
            if (waterMode) {
                return it.water;
            }
            if (pairMode) {
                return it.pairGiven;
            }
            if (taTotalsMode) {
                return it.totalReceived;
            }
            if (planMode) {
                return it.plannedWater;
            }
            return it.energy;
        }

        private int sortSecondary(MemberItem it) {
            if (waterMode) {
                return 0;
            }
            if (pairMode) {
                return it.pairReceived;
            }
            if (taTotalsMode) {
                return it.totalGiven;
            }
            if (beEmotionMode) {
                return it.beEmotionTarget;
            }
            if (planMode) {
                return 0;
            }
            return it.beEmotionTarget;
        }

        @Override
        public int getCount() {
            return items == null ? 0 : items.size();
        }

        @Override
        public MemberItem getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return getItem(position).uid;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            MemberItem item = getItem(position);
            if (roleAssignMode) {
                return getRoleAssignView(item, convertView);
            }
            LinearLayout row;
            ImageView avatar;
            TextView name;
            TextView id;
            TextView line1;
            TextView line2;
            if (convertView == null) {
                row = new LinearLayout(DdSettingsActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(50));
                row.setPadding(dp(12), dp(10), dp(12), dp(10));
                row.setLayoutParams(new AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                avatar = new ImageView(DdSettingsActivity.this);
                LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(40), dp(40));
                ap.setMarginEnd(dp(10));
                avatar.setLayoutParams(ap);
                avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
                row.addView(avatar);
                LinearLayout texts = new LinearLayout(DdSettingsActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                name = new TextView(DdSettingsActivity.this);
                name.setTextSize(13f);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(name);
                id = new TextView(DdSettingsActivity.this);
                id.setTextSize(11f);
                texts.addView(id);
                row.addView(texts);
                LinearLayout values = new LinearLayout(DdSettingsActivity.this);
                values.setOrientation(LinearLayout.VERTICAL);
                values.setGravity(Gravity.END);
                values.setMinimumWidth(dp(76));
                LinearLayout.LayoutParams valuesParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                valuesParams.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
                values.setLayoutParams(valuesParams);
                line1 = new TextView(DdSettingsActivity.this);
                line1.setTextSize(12f);
                line1.setGravity(Gravity.END);
                values.addView(line1);
                line2 = new TextView(DdSettingsActivity.this);
                line2.setTextSize(12f);
                line2.setGravity(Gravity.END);
                values.addView(line2);
                row.addView(values);
                row.setTag(new Object[]{avatar, name, id, line1, line2,
                        name.getTextColors(), id.getTextColors(),
                        line1.getTextColors(), line2.getTextColors()});
            } else {
                row = (LinearLayout) convertView;
                Object[] views = (Object[]) row.getTag();
                avatar = (ImageView) views[0];
                name = (TextView) views[1];
                id = (TextView) views[2];
                line1 = (TextView) views[3];
                line2 = (TextView) views[4];
            }
            Object[] rowViews = (Object[]) row.getTag();
            name.setTextColor((ColorStateList) rowViews[5]);
            id.setTextColor((ColorStateList) rowViews[6]);
            line1.setTextColor((ColorStateList) rowViews[7]);
            line2.setTextColor((ColorStateList) rowViews[8]);
            name.setText(item.name);
            id.setText("ID：" + item.uid);
            if (waterFeedMode) {
                boolean plant = "PLANT".equals(item.feedType);
                if (plant) {
                    int green = Color.rgb(46, 125, 50);
                    name.setTextColor(green);
                    id.setTextColor(green);
                    line1.setTextColor(green);
                    line2.setTextColor(green);
                }
                line1.setText(plant ? "种树"
                        : item.water >= 0 ? item.water + "g" : "水量未知");
                line2.setVisibility(View.VISIBLE);
                line2.setText(item.waterTime > 0L
                        ? new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
                        .format(new Date(item.waterTime)) : "时间未知");
            } else if (waterMode) {
                line1.setText(item.water + "g");
                line2.setVisibility(View.GONE);
            } else if (pairMode) {
                line1.setText("TA给这个人贴：" + item.pairGiven + "g");
                line2.setVisibility(View.VISIBLE);
                line2.setText("这个人给TA贴：" + item.pairReceived + "g");
            } else if (taTotalsMode) {
                line1.setText("所有给TA贴：" + item.totalReceived + "g");
                line2.setVisibility(View.VISIBLE);
                line2.setText("TA给所有贴：" + item.totalGiven + "g");
            } else if (beEmotionMode) {
                line1.setText("TA应贴别人总数：" + item.energy + "g");
                line2.setVisibility(View.VISIBLE);
                line2.setText("别人应贴TA总数：" + item.beEmotionTarget + "g");
            } else if (planMode) {
                line1.setText("设置数：" + item.plannedWater + "g");
                line2.setVisibility(View.GONE);
            } else {
                line1.setText("我给TA贴：" + item.energy + "g");
                line2.setVisibility(View.VISIBLE);
                line2.setText("TA给我贴：" + item.beEmotionTarget + "g");
            }
            DdAvatarLoader.loadMember(avatar, item.mediaId, item.name);
            return row;
        }

        /** 应贴成员行: 上行[勾选][头像][名字/TA应贴总数、ID/别人应贴TA], 下方居中角色组下拉 */
        private View getRoleAssignView(MemberItem item, View convertView) {
            LinearLayout row;
            CheckBox checkBox;
            ImageView avatar;
            TextView name;
            TextView giveText;
            TextView recvText;
            TextView idText;
            Spinner roleSpinner;
            Object[] views = convertView == null ? null : (Object[]) convertView.getTag();
            if (views == null || views.length < 7) {
                row = new LinearLayout(DdSettingsActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setMinimumHeight(dp(50));
                row.setPadding(dp(8), dp(8), dp(8), dp(8));
                row.setLayoutParams(new AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                LinearLayout top = new LinearLayout(DdSettingsActivity.this);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);
                checkBox = new CheckBox(DdSettingsActivity.this);
                checkBox.setLayoutParams(new LinearLayout.LayoutParams(dp(30), dp(40)));
                checkBox.setFocusable(false);
                checkBox.setFocusableInTouchMode(false);
                top.addView(checkBox);
                avatar = new ImageView(DdSettingsActivity.this);
                LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(40), dp(40));
                ap.setMarginEnd(dp(8));
                avatar.setLayoutParams(ap);
                avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
                top.addView(avatar);
                LinearLayout texts = new LinearLayout(DdSettingsActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                LinearLayout nameRow = new LinearLayout(DdSettingsActivity.this);
                nameRow.setOrientation(LinearLayout.HORIZONTAL);
                nameRow.setGravity(Gravity.CENTER_VERTICAL);
                name = new TextView(DdSettingsActivity.this);
                name.setTextSize(13f);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setLayoutParams(new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                nameRow.addView(name);
                giveText = new TextView(DdSettingsActivity.this);
                giveText.setTextSize(12f);
                giveText.setGravity(Gravity.END);
                nameRow.addView(giveText);
                texts.addView(nameRow);
                LinearLayout idRow = new LinearLayout(DdSettingsActivity.this);
                idRow.setOrientation(LinearLayout.HORIZONTAL);
                idRow.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams idRowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                idRowLp.topMargin = dp(2);
                idRow.setLayoutParams(idRowLp);
                idText = new TextView(DdSettingsActivity.this);
                idText.setTextSize(11f);
                idText.setSingleLine(true);
                idText.setLayoutParams(new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                idRow.addView(idText);
                recvText = new TextView(DdSettingsActivity.this);
                recvText.setTextSize(12f);
                recvText.setGravity(Gravity.END);
                idRow.addView(recvText);
                texts.addView(idRow);
                top.addView(texts);
                row.addView(top);
                LinearLayout roleRow = new LinearLayout(DdSettingsActivity.this);
                roleRow.setOrientation(LinearLayout.HORIZONTAL);
                roleRow.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams roleRowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(32));
                roleRowLp.topMargin = dp(4);
                roleRow.setLayoutParams(roleRowLp);
                TextView roleLabel = new TextView(DdSettingsActivity.this);
                roleLabel.setText("当前成员角色：");
                roleLabel.setTextSize(13f);
                roleLabel.setSingleLine(true);
                roleLabel.setIncludeFontPadding(false);
                roleLabel.setGravity(Gravity.CENTER_VERTICAL);
                roleRow.addView(roleLabel, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
                roleSpinner = new Spinner(DdSettingsActivity.this);
                // 下拉框占满剩余宽度, 保证“当前成员角色”和下拉框始终在同一行
                LinearLayout.LayoutParams roleSpinnerLp = new LinearLayout.LayoutParams(
                        0, dp(32), 1f);
                roleSpinnerLp.setMarginStart(dp(4));
                roleSpinner.setLayoutParams(roleSpinnerLp);
                roleSpinner.setFocusable(false);
                roleSpinner.setFocusableInTouchMode(false);
                roleRow.addView(roleSpinner);
                row.addView(roleRow);
                row.setTag(new Object[]{checkBox, avatar, name, giveText, recvText, idText,
                        roleSpinner});
            } else {
                row = (LinearLayout) convertView;
                checkBox = (CheckBox) views[0];
                avatar = (ImageView) views[1];
                name = (TextView) views[2];
                giveText = (TextView) views[3];
                recvText = (TextView) views[4];
                idText = (TextView) views[5];
                roleSpinner = (Spinner) views[6];
            }
            final long uid = item.uid;
            final String memberName = item.name;
            final MemberItem boundItem = item;
            name.setText(item.name);
            idText.setText("ID：" + item.uid);
            giveText.setText("TA应贴总数：" + item.energy + "g");
            recvText.setText("别人应贴TA：" + item.beEmotionTarget + "g");
            DdAvatarLoader.loadMember(avatar, item.mediaId, item.name);
            checkBox.setOnCheckedChangeListener(null);
            checkBox.setChecked(checkedUids.contains(uid));
            checkBox.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (isChecked) {
                    checkedUids.add(uid);
                } else {
                    checkedUids.remove(uid);
                }
            });
            final List<String> options = new ArrayList<>();
            options.add("未设置");
            options.addAll(roleNames());
            // 成员已记录但角色组已被删除时仍显示原名, 避免绑定滚动时误清角色
            if (item.role != null && !item.role.isEmpty() && !options.contains(item.role)) {
                options.add(item.role);
            }
            final ArrayAdapter<String> roleAdapter = buildRoleSpinnerAdapter(options);
            roleSpinner.setOnItemSelectedListener(null);
            roleSpinner.setAdapter(roleAdapter);
            int index = options.indexOf(item.role);
            roleSpinner.setSelection(index < 0 ? 0 : index, false);
            roleSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    if (position < 0 || position >= options.size()) {
                        return;
                    }
                    String picked = options.get(position);
                    String roleName = "未设置".equals(picked) ? "" : picked;
                    if (roleName.equals(boundItem.role)) {
                        return;
                    }
                    if (!assignMemberRole(group, uid, memberName, roleName)) {
                        return;
                    }
                    boundItem.role = roleName;
                    DdConfig.RoleGroup role = findRoleGroup(roleName);
                    if (role != null) {
                        boundItem.energy = Math.max(0, role.energy);
                        boundItem.beEmotionTarget = Math.max(0, role.beEmotionEnergy);
                    }
                    saveQuietly(true);
                    buildBeGroupList();
                    notifyDataSetChanged();
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {
                }
            });
            return row;
        }

        /** 行内角色组下拉的文字样式 */
        private ArrayAdapter<String> buildRoleSpinnerAdapter(List<String> options) {
            ArrayAdapter<String> adapter = new ArrayAdapter<String>(DdSettingsActivity.this,
                    android.R.layout.simple_spinner_item, options) {
                @Override
                public View getView(int position, View convertView, ViewGroup parent) {
                    TextView view = (TextView) super.getView(position, convertView, parent);
                    view.setTextSize(12f);
                    view.setSingleLine(true);
                    view.setEllipsize(TextUtils.TruncateAt.END);
                    return view;
                }

                @Override
                public View getDropDownView(int position, View convertView, ViewGroup parent) {
                    TextView view = (TextView) super.getDropDownView(position, convertView, parent);
                    view.setTextSize(12f);
                    view.setSingleLine(true);
                    view.setEllipsize(TextUtils.TruncateAt.END);
                    return view;
                }
            };
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            return adapter;
        }
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }

    /** 弹窗列表的受控高度: 让列表下方的筛选行始终可见, 不被列表撑出可视区。 */
    private int listMaxHeight() {
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int h = (int) (screenH * 0.5f);
        int min = dp(220);
        int max = dp(460);
        if (h < min) {
            h = min;
        }
        if (h > max) {
            h = max;
        }
        return h;
    }

    /**
     * 应贴成员对话框的列表高度: 先预留标题、头部操作行、搜索行和“关闭”按钮,
     * 保证列表只显示到搜索行上方, 不会把内容挤到搜索行与关闭按钮之间。
     */
    private int memberListHeight() {
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int reserved = dp(56) + dp(52) + dp(56) + dp(56) + dp(16);
        int h = screenH - reserved;
        int min = dp(150);
        int max = listMaxHeight();
        if (h > max) {
            h = max;
        }
        if (h < min) {
            h = min;
        }
        return h;
    }

    /** 统一操作按钮样式: 浅蓝圆角胶囊 + 蓝字, 与搜索行按钮保持一致。 */
    private void styleAsLinkButton(Button btn) {
        btn.setBackgroundResource(R.drawable.bg_user_guide_button);
        btn.setTextColor(ContextCompat.getColor(this, R.color.colorPrimary));
        btn.setTextSize(13f);
        btn.setAllCaps(false);
        btn.setSingleLine(false);
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setMinHeight(dp(32));
        btn.setMinimumHeight(dp(32));
        btn.setPadding(dp(8), dp(2), dp(8), dp(2));
        btn.setGravity(Gravity.CENTER);
    }

    /** 读取一键设置输入框的克数, 非法或负数按 0 处理。 */
    private int parseAllInput(EditText input) {
        int value = 0;
        try {
            value = Integer.parseInt(input.getText().toString().trim());
        } catch (Throwable ignored) {
        }
        return Math.max(0, value);
    }

    private Drawable selectableBackground() {
        TypedValue value = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, value, true);
        return ContextCompat.getDrawable(this, value.resourceId);
    }

    private void setTargetEnergy(DdConfig.Group group, long uid, String name, int energy) {
        DdConfig.Target existing = null;
        for (DdConfig.Target target : group.targets) {
            if (target.uid == uid) {
                existing = target;
                break;
            }
        }
        if (energy <= 0) {
            if (existing != null) {
                existing.energy = 0;
                if (existing.beEmotionEnergy <= 0 && existing.plannedWater <= 0
                        && existing.expectGive <= 0 && existing.expectReceive <= 0) {
                    group.targets.remove(existing);
                }
            }
            return;
        }
        if (existing == null) {
            existing = new DdConfig.Target(uid, name);
            group.targets.add(existing);
        }
        existing.energy = energy;
        if (name != null && !name.isEmpty()) {
            existing.name = name;
        }
    }

    private int targetEnergyOf(DdConfig.Group group, long uid) {
        for (DdConfig.Target target : group.targets) {
            if (target.uid == uid) {
                return target.energy;
            }
        }
        return 0;
    }

    private void setTargetBeEmotion(DdConfig.Group group, long uid, String name, int energy) {
        DdConfig.Target existing = null;
        for (DdConfig.Target target : group.targets) {
            if (target.uid == uid) {
                existing = target;
                break;
            }
        }
        if (energy <= 0) {
            // 注意: 同一 Target 还承载“我给TA贴”(energy) 配置, 这里只清零被贴目标;
            // 仅当整条配置已无任何目标时才删除, 避免误删“我给TA贴”配置
            if (existing != null) {
                existing.beEmotionEnergy = 0;
                if (existing.energy <= 0 && existing.plannedWater <= 0
                        && existing.expectGive <= 0 && existing.expectReceive <= 0) {
                    group.targets.remove(existing);
                }
            }
            return;
        }
        if (existing == null) {
            existing = new DdConfig.Target(uid, name);
            group.targets.add(existing);
        }
        existing.beEmotionEnergy = energy;
        if (name != null && !name.isEmpty()) {
            existing.name = name;
        }
    }

    /** 设置“TA应贴别人总数”(energy), 0 时只清零并保留“别人应贴TA总数”, 两者都为 0 才删除整条。 */
    private void setTargetEnergyKeepBe(DdConfig.Group group, long uid, String name, int energy) {
        DdConfig.Target existing = null;
        for (DdConfig.Target target : group.targets) {
            if (target.uid == uid) {
                existing = target;
                break;
            }
        }
        if (energy <= 0) {
            if (existing != null) {
                existing.energy = 0;
                if (existing.beEmotionEnergy <= 0 && existing.plannedWater <= 0
                        && existing.expectGive <= 0 && existing.expectReceive <= 0) {
                    group.targets.remove(existing);
                }
            }
            return;
        }
        if (existing == null) {
            existing = new DdConfig.Target(uid, name);
            group.targets.add(existing);
        }
        existing.energy = energy;
        if (name != null && !name.isEmpty()) {
            existing.name = name;
        }
    }

    private int beEmotionTargetOf(DdConfig.Group group, long uid) {
        for (DdConfig.Target target : group.targets) {
            if (target.uid == uid) {
                return target.beEmotionEnergy;
            }
        }
        return 0;
    }

    private DdConfig.Target findTarget(DdConfig.Group group, long uid) {
        for (DdConfig.Target target : group.targets) {
            if (target != null && target.uid == uid) {
                return target;
            }
        }
        return null;
    }

    /** 应贴分析: TA应贴别人总数(克) */
    private int beExpectGiveOf(DdConfig.Group group, long uid) {
        DdConfig.Target target = findTarget(group, uid);
        return target == null ? 0 : target.expectGive;
    }

    /** 应贴分析: 别人应贴TA总数(克) */
    private int beExpectReceiveOf(DdConfig.Group group, long uid) {
        DdConfig.Target target = findTarget(group, uid);
        return target == null ? 0 : target.expectReceive;
    }

    private boolean removeTargetIfEmpty(DdConfig.Group group, DdConfig.Target target) {
        if (target.energy <= 0 && target.beEmotionEnergy <= 0 && target.plannedWater <= 0
                && target.expectGive <= 0 && target.expectReceive <= 0) {
            group.targets.remove(target);
            return true;
        }
        return false;
    }

    /** 设置应贴分析的“TA应贴别人总数”, 只影响分析目标, 不参与贴贴执行 */
    private void setBeExpectGive(DdConfig.Group group, long uid, String name, int value) {
        DdConfig.Target existing = findTarget(group, uid);
        if (value <= 0) {
            if (existing != null) {
                existing.expectGive = 0;
                removeTargetIfEmpty(group, existing);
            }
            return;
        }
        if (existing == null) {
            existing = new DdConfig.Target(uid, name);
            group.targets.add(existing);
        }
        existing.expectGive = value;
        if (name != null && !name.isEmpty()) {
            existing.name = name;
        }
    }

    /** 设置应贴分析的“别人应贴TA总数”, 只影响分析目标, 不参与贴贴执行 */
    private void setBeExpectReceive(DdConfig.Group group, long uid, String name, int value) {
        DdConfig.Target existing = findTarget(group, uid);
        if (value <= 0) {
            if (existing != null) {
                existing.expectReceive = 0;
                removeTargetIfEmpty(group, existing);
            }
            return;
        }
        if (existing == null) {
            existing = new DdConfig.Target(uid, name);
            group.targets.add(existing);
        }
        existing.expectReceive = value;
        if (name != null && !name.isEmpty()) {
            existing.name = name;
        }
    }

    private int plannedWaterOf(DdConfig.Group group, long uid) {
        for (DdConfig.Target target : group.targets) {
            if (target.uid == uid) {
                return target.plannedWater;
            }
        }
        return 0;
    }

    /** 设置“计划浇水”(plannedWater), 0 时只清零; 三个字段都为 0 才删除整条。 */
    private void setPlannedWater(DdConfig.Group group, long uid, String name, int value) {
        DdConfig.Target existing = null;
        for (DdConfig.Target target : group.targets) {
            if (target.uid == uid) {
                existing = target;
                break;
            }
        }
        if (value <= 0) {
            if (existing != null) {
                existing.plannedWater = 0;
                if (existing.energy <= 0 && existing.beEmotionEnergy <= 0
                        && existing.expectGive <= 0 && existing.expectReceive <= 0) {
                    group.targets.remove(existing);
                }
            }
            return;
        }
        if (existing == null) {
            existing = new DdConfig.Target(uid, name);
            group.targets.add(existing);
        }
        existing.plannedWater = value;
        if (name != null && !name.isEmpty()) {
            existing.name = name;
        }
    }

    private DdConfig.Group ensureGroup(String cid, String name) {
        for (DdConfig.Group group : config.groups) {
            if (cid.equals(group.cid)) {
                if ((group.name == null || group.name.isEmpty()) && name != null) {
                    group.name = name;
                }
                return group;
            }
        }
        DdConfig.Group group = new DdConfig.Group();
        group.cid = cid;
        group.name = name == null ? cid : name;
        group.enabled = true;
        config.groups.add(group);
        return group;
    }

    /**
     * 群列表数据源: 优先使用钉钉进程回写的当前账号真实群列表, 已退群不再展示。
     * 群缓存尚未就绪(钉钉未运行/未返回)或查看的是其它账号配置时, 回退到配置文件里的群。
     */
    private Map<String, String> mergedGroups() {
        Map<String, String> groups = new LinkedHashMap<>(liveGroups());
        if (!groups.isEmpty()) {
            return groups;
        }
        for (DdConfig.Group group : config.groups) {
            if (group.cid == null || group.cid.isEmpty()) {
                continue;
            }
            if (!groups.containsKey(group.cid) || groups.get(group.cid).isEmpty()) {
                groups.put(group.cid, group.name == null ? "" : group.name);
            }
        }
        return groups;
    }

    /** 钉钉当前登录账号的真实群列表; 非当前账号配置或缓存未就绪时为空。 */
    private Map<String, String> liveGroups() {
        if (!isCurrentAccountConfig()) {
            return Collections.emptyMap();
        }
        return DdGroupCache.loadGroups();
    }

    /** 当前编辑的配置是否对应钉钉当前登录账号; 其它账号的配置不能拿群缓存做判断。 */
    private boolean isCurrentAccountConfig() {
        // 账号键统一为钉钉 uid: 目录名就是账号, 不再依赖配置里可能过期的账号字段
        String key = userId == null ? "" : userId.trim();
        if (key.isEmpty()) {
            return true;
        }
        try {
            long currentUid = DdAccount.load().optLong("uid", 0L);
            return currentUid > 0L && String.valueOf(currentUid).equals(key);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 清理已退群的配置: 群参数、日浇水量、总浇水量上限、浇水提醒群。
     * 群列表未就绪(钉钉未返回)时不做处理, 避免误删配置。
     */
    private void pruneLeftGroups() {
        // "默认"配置是多账号共用的模板, 不能拿当前账号的群缓存去清理
        if (userId == null || userId.trim().isEmpty()) {
            return;
        }
        Map<String, String> live = liveGroups();
        if (live.isEmpty()) {
            return;
        }
        // 群缓存是全进程共用的(不区分账号), 切号后可能残留上一个账号的群列表。
        // 配置里已配的群一个都不在缓存里时, 说明缓存不是当前账号的, 此时清理会把整份群配置删光,
        // 先跳过, 等钉钉进程回写当前账号群列表后再清理。
        if (hasConfiguredGroups() && !hasAnyLiveGroup(live)) {
            Log.i("DdSettingsActivity", "群缓存与配置群无交集, 跳过已退群清理, 避免误删配置");
            return;
        }
        for (int i = config.groups.size() - 1; i >= 0; i--) {
            DdConfig.Group group = config.groups.get(i);
            if (group == null || group.cid == null || group.cid.isEmpty()
                    || !live.containsKey(group.cid)) {
                config.groups.remove(i);
            }
        }
        // 浇水列表字段内部持有独立副本, 需同步清理否则回填时会把手动删除的群再写回来
        List<String> missing = new ArrayList<>();
        for (String cid : config.cooperateWaterList.keySet()) {
            if (cid == null || !live.containsKey(cid)) {
                missing.add(cid);
            }
        }
        for (String cid : missing) {
            config.cooperateWaterList.remove(cid);
            if (waterListField != null) {
                waterListField.remove(cid);
            }
        }
        missing.clear();
        for (String cid : config.cooperateWaterTotalLimitList.keySet()) {
            if (cid == null || !live.containsKey(cid)) {
                missing.add(cid);
            }
        }
        for (String cid : missing) {
            config.cooperateWaterTotalLimitList.remove(cid);
            if (waterTotalListField != null) {
                waterTotalListField.remove(cid);
            }
        }
        missing.clear();
        for (String cid : config.specialWaterList.keySet()) {
            if (cid == null || !live.containsKey(cid)) {
                missing.add(cid);
            }
        }
        for (String cid : missing) {
            config.specialWaterList.remove(cid);
            if (specialWaterListField != null) {
                specialWaterListField.remove(cid);
            }
        }
        missing.clear();
        for (String cid : config.remindWaterGroups) {
            if (cid == null || !live.containsKey(cid)) {
                missing.add(cid);
            }
        }
        for (String cid : missing) {
            config.remindWaterGroups.remove(cid);
            if (remindWaterGroupField != null) {
                remindWaterGroupField.remove(cid);
            }
        }
    }

    /** 配置里是否存在任何群相关数据(群参数/浇水量/浇水提醒群)。 */
    private boolean hasConfiguredGroups() {
        return !config.groups.isEmpty()
                || !config.cooperateWaterList.isEmpty()
                || !config.cooperateWaterTotalLimitList.isEmpty()
                || !config.specialWaterList.isEmpty()
                || !config.remindWaterGroups.isEmpty();
    }

    /** 配置里的群是否有任意一个出现在群缓存里, 用于判断群缓存是否属于当前账号。 */
    private boolean hasAnyLiveGroup(Map<String, String> live) {
        for (DdConfig.Group group : config.groups) {
            if (group != null && group.cid != null && live.containsKey(group.cid)) {
                return true;
            }
        }
        for (String cid : config.cooperateWaterList.keySet()) {
            if (cid != null && live.containsKey(cid)) {
                return true;
            }
        }
        for (String cid : config.cooperateWaterTotalLimitList.keySet()) {
            if (cid != null && live.containsKey(cid)) {
                return true;
            }
        }
        for (String cid : config.specialWaterList.keySet()) {
            if (cid != null && live.containsKey(cid)) {
                return true;
            }
        }
        for (String cid : config.remindWaterGroups) {
            if (cid != null && live.containsKey(cid)) {
                return true;
            }
        }
        return false;
    }

    private View buildBasicTab() {
        LinearLayout layout = newContent();
        for (String code : DdConfigV2.BASIC_FIELD_CODES) {
            if (DdConfigV2.F_EXEC_AT_TIMES.equals(code)) {
                layout.addView(buildInlineInputRow("定时执行(关闭:-1)",
                        TextUtils.join(",", DdConfigV2.INSTANCE.execAtTimesValue()),
                        InputType.TYPE_CLASS_TEXT, false, text -> {
                            List<String> list = new ArrayList<>();
                            if (!text.isEmpty()) {
                                for (String part : text.split("[,，\\s]+")) {
                                    if (!part.trim().isEmpty()) {
                                        list.add(part.trim());
                                    }
                                }
                            }
                            if (list.isEmpty()) {
                                list.add("-1");
                            }
                            ModelField<?> field = DdConfigV2.INSTANCE.get(DdConfigV2.F_EXEC_AT_TIMES);
                            if (field != null) {
                                field.setObjectValue(list);
                            }
                            saveQuietly();
                        }));
                continue;
            }
            View view = buildFieldView(code);
            if (view != null) {
                layout.addView(view);
            }
        }
        switchSectionContainer = newContent();
        layout.addView(switchSectionContainer);
        refreshAccountSwitchSection();
        // 钉钉账号与实名支付宝账号的关联配置上方: 授权凭证过期续绑开关(默认开启)
        View authRebindView = buildFieldView(DdConfigV2.F_AUTH_REBIND);
        if (authRebindView != null) {
            layout.addView(authRebindView);
        }
        // 所有设置最后、说明文字之前: 钉钉账号与实名支付宝账号的关联配置
        layout.addView(buildAccountMappingSection());
        // 说明文字统一放到选项卡最后
        TextView logHint = new TextView(this);
        logHint.setTextSize(12f);
        logHint.setPadding(0, 12, 0, 0);
        logHint.setText("抓包: 开启后在钉钉里手动操作(进入群聊、查看群成员、打开贴TA/合种页面等), "
                + "会记录 LWP 请求/响应、Wukong IM 调用/返回和 Callback 回调。\n"
                + "运行: 记录 hook 账号/群成员/LWP 请求响应等执行过程; 关闭后不再写入运行日志。");
        layout.addView(logHint);
        TextView hint = new TextView(this);
        hint.setText("需要钉钉进程存活才会按时执行; 执行间隔=上一轮结束后等待的分钟数, "
                + "定时执行=固定时间点(HH/HHmm/HHmmss, 逗号分隔, -1 关闭), 落在执行间隔内会提前执行; "
                + "修改配置后会自动通知钉钉进程重新加载。");
        hint.setTextSize(12f);
        hint.setPadding(0, 12, 0, 0);
        layout.addView(hint);
        return layout;
    }

    /** “提醒”选项卡: 每日群消息与各类提醒开关、文案。 */
    private View buildRemindTab() {
        LinearLayout layout = newContent();
        for (String code : DdConfigV2.REMIND_FIELD_CODES) {
            View view = buildFieldView(code);
            if (view != null) {
                layout.addView(view);
            }
        }
        remindWaterGroupField = new SelectModelField("remindWaterGroups", "浇水 | 提醒群列表",
                config.remindWaterGroups, this::cooperateGroupList);
        layout.addView(styleSimilarFieldRow(remindWaterGroupField.getView(this)));
        // 所有设置最后、说明文字之前: 分群配置每日群发消息
        layout.addView(buildDailyMessageSection());
        TextView hint = new TextView(this);
        hint.setTextSize(12f);
        hint.setPadding(0, 12, 0, 0);
        hint.setText("说明: 消息发送间隔对所有文本/@消息生效; 提醒间隔仅在“不同提醒最多提醒次数”大于1时生效。\n"
                + "消息未被贴提醒使用“每天扫描消息条数”和当天消息; "
                + "浇水提醒使用“设置计划浇水情况”和当天日榜对比; "
                + "应贴提醒按“别人应贴TA总数 ÷ 除自己外的成员数”计算平均值。\n"
                + "所有提醒沿用上方“群成员提醒方式”(逐一/统一)，并各自受对应“时间范围”限制；"
                + "每日群发消息仅在勾选群的“发送时间范围”内、且当天还没发过消息时按内容顺序发送。");
        layout.addView(hint);
        return layout;
    }

    /** “提醒”选项卡: 分群配置每日群发消息(勾选群 + 时间范围 + 消息内容)。 */
    private View buildDailyMessageSection() {
        LinearLayout section = newContent();
        TextView desc = new TextView(this);
        desc.setText("每日群发消息: 勾选群后，在设置的时间范围内，如果当天还没发过消息，"
                + "就按下面设置的内容一行一条顺序发送，最多10条，仅为发送内容非正则表达式；已发过消息则不再发送。");
        desc.setTextSize(13f);
        desc.setPadding(0, 12, 0, 8);
        section.addView(desc);
        section.addView(buildGroupFilterRow(dailyMsgGroupFilter,
                s -> { dailyMsgGroupFilter = s; }, this::buildDailyMsgGroupList));
        dailyMsgGroupListContainer = new LinearLayout(this);
        dailyMsgGroupListContainer.setOrientation(LinearLayout.VERTICAL);
        section.addView(dailyMsgGroupListContainer);
        buildDailyMsgGroupList();
        // 进入页面即自动刷新群列表
        notifyDingTalk(DdHostEntry.ACTION_QUERY_GROUPS);
        uiHandler.postDelayed(this::buildDailyMsgGroupList, 2000);
        return section;
    }

    private void buildDailyMsgGroupList() {
        if (dailyMsgGroupListContainer == null || isFinishing() || isDestroyed()) {
            return;
        }
        // 正在编辑某个群的参数时不重建列表, 避免输入焦点和光标丢失
        View focus = dailyMsgGroupListContainer.findFocus();
        if (focus instanceof EditText && focus.isShown()) {
            return;
        }
        DdAvatarLoader.refreshUrls();
        dailyMsgGroupListContainer.removeAllViews();
        Map<String, String> groups = mergedGroups();
        if (groups.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无群数据, 正在向钉钉请求群列表...");
            empty.setTextSize(13f);
            empty.setPadding(dp(12), dp(12), dp(12), dp(12));
            dailyMsgGroupListContainer.addView(empty);
            return;
        }
        String keyword = dailyMsgGroupFilter == null ? "" : dailyMsgGroupFilter.trim().toLowerCase();
        List<DdConfig.Group> visibleGroups = new ArrayList<>();
        for (Map.Entry<String, String> entry : groups.entrySet()) {
            String cid = entry.getKey();
            String name = entry.getValue().isEmpty() ? cid : entry.getValue();
            if (!keyword.isEmpty() && !name.toLowerCase().contains(keyword)) {
                continue;
            }
            visibleGroups.add(ensureGroup(cid, name));
        }
        // 已勾选优先, 勾选状态相同按已设置的消息条数降序, 最后按群名稳定排序
        Collections.sort(visibleGroups, (left, right) -> {
            int checked = Boolean.compare(right.dailyMessageEnabled, left.dailyMessageEnabled);
            if (checked != 0) {
                return checked;
            }
            int count = Integer.compare(dailyMsgLinesOf(right).size(), dailyMsgLinesOf(left).size());
            if (count != 0) {
                return count;
            }
            String leftName = left.name == null ? left.cid : left.name;
            String rightName = right.name == null ? right.cid : right.name;
            return leftName.compareToIgnoreCase(rightName);
        });
        int matched = visibleGroups.size();
        for (DdConfig.Group group : visibleGroups) {
            dailyMsgGroupListContainer.addView(createDailyMsgGroupBlock(group));
        }
        if (matched == 0) {
            TextView empty = new TextView(this);
            empty.setText("没有匹配的群");
            empty.setTextSize(13f);
            empty.setPadding(dp(12), dp(12), dp(12), dp(12));
            dailyMsgGroupListContainer.addView(empty);
        }
    }

    /** 群每日消息块: 勾选框 + 群头像/名称 + 消息数, 下方为时间范围(4)与发送消息内容(6)。 */
    private View createDailyMsgGroupBlock(DdConfig.Group group) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));
        row.setPadding(dp(12), dp(12), dp(12), dp(12));
        CheckBox check = new CheckBox(this);
        check.setChecked(group.dailyMessageEnabled);
        LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        checkParams.setMarginEnd(dp(6));
        row.addView(check, checkParams);
        ImageView avatar = new ImageView(this);
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(dp(40), dp(40));
        avatarParams.setMarginEnd(dp(10));
        avatar.setLayoutParams(avatarParams);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        DdAvatarLoader.loadGroup(avatar, group.cid, group.name);
        row.addView(avatar);
        TextView title = new TextView(this);
        title.setText(group.name == null || group.name.isEmpty() ? group.cid : group.name);
        title.setTextSize(14f);
        title.setSingleLine(false);
        title.setMaxLines(2);
        title.setEllipsize(null);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(title);
        TextView countView = new TextView(this);
        countView.setTextSize(12f);
        countView.setTextColor(0xFF757575);
        countView.setPadding(dp(6), 0, 0, 0);
        row.addView(countView);
        block.addView(row);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(8), 0, dp(8), dp(8));
        if (group.dailyMessageTimeRange == null || group.dailyMessageTimeRange.trim().isEmpty()) {
            group.dailyMessageTimeRange = "01:00-12:00";
        }
        EditText timeInput = addBlindInput(inputRow, group.dailyMessageTimeRange,
                "时间开始-时间结束", InputType.TYPE_CLASS_TEXT, 4f);
        bindBlindInput(timeInput, value -> group.dailyMessageTimeRange = value);
        Button msgBtn = new Button(this);
        msgBtn.setText("发送消息内容");
        msgBtn.setAllCaps(false);
        msgBtn.setTextSize(13f);
        msgBtn.setTextColor(ContextCompat.getColor(this, R.color.colorPrimary));
        msgBtn.setBackgroundResource(R.drawable.bg_user_guide_button);
        msgBtn.setGravity(Gravity.CENTER);
        msgBtn.setMinWidth(0);
        msgBtn.setMinimumWidth(0);
        msgBtn.setMinHeight(dp(32));
        msgBtn.setMinimumHeight(dp(32));
        msgBtn.setPadding(dp(10), 0, dp(10), 0);
        LinearLayout.LayoutParams msgParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 6f);
        msgParams.setMargins(dp(4), 0, dp(4), 0);
        inputRow.addView(msgBtn, msgParams);
        block.addView(inputRow);

        View divider = new View(this);
        divider.setBackgroundColor(0xFFBDBDBD);
        block.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        updateDailyMsgCount(countView, group);
        setDailyMsgControlsEnabled(timeInput, msgBtn, group.dailyMessageEnabled);
        check.setOnCheckedChangeListener((buttonView, isChecked) -> {
            group.dailyMessageEnabled = isChecked;
            setDailyMsgControlsEnabled(timeInput, msgBtn, isChecked);
            // 勾选状态变化后按“勾选优先”重新排序
            if (dailyMsgGroupListContainer != null) {
                dailyMsgGroupListContainer.post(this::buildDailyMsgGroupList);
            }
        });
        msgBtn.setOnClickListener(v -> showDailyMessagesDialog(group, countView));
        return block;
    }

    private void setDailyMsgControlsEnabled(EditText timeInput, Button msgBtn, boolean enabled) {
        timeInput.setEnabled(enabled);
        msgBtn.setEnabled(enabled);
        timeInput.setAlpha(enabled ? 1f : 0.5f);
        msgBtn.setAlpha(enabled ? 1f : 0.5f);
    }

    private void updateDailyMsgCount(TextView countView, DdConfig.Group group) {
        int count = dailyMsgLinesOf(group).size();
        countView.setText(count > 0 ? "消息数：" + count : "");
    }

    /** 读取群每日消息, 去空行, 最多10行。 */
    private List<String> dailyMsgLinesOf(DdConfig.Group group) {
        List<String> lines = new ArrayList<>();
        if (group == null || group.dailyMessages == null) {
            return lines;
        }
        for (String raw : group.dailyMessages.split("\\r?\\n")) {
            String line = raw == null ? "" : raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            lines.add(line);
            if (lines.size() >= 10) {
                break;
            }
        }
        return lines;
    }

    /** 点开按行输入群每日消息, 最多10条。 */
    private void showDailyMessagesDialog(DdConfig.Group group, TextView countView) {
        EditText editText = new EditText(this);
        styleRoundedInput(editText);
        editText.setSingleLine(false);
        editText.setMinLines(5);
        editText.setMaxLines(10);
        editText.setGravity(Gravity.TOP | Gravity.START);
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        String current = group.dailyMessages == null ? "" : group.dailyMessages.trim();
        // 未配置过内容时, 输入框默认给出两行示例: 第一行 1, 第二行 2
        editText.setText(current.isEmpty() ? "1\n2" : group.dailyMessages);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("发送消息内容(一行一条, 最多10条)")
                .setView(editText)
                .setPositiveButton(R.string.ok, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String text = editText.getText() == null ? "" : editText.getText().toString();
                    group.dailyMessages = MultilineStringModelField.normalize(text);
                    updateDailyMsgCount(countView, group);
                    dialog.dismiss();
                    // 消息条数变化后按“设置数降序”重新排序
                    if (dailyMsgGroupListContainer != null) {
                        dailyMsgGroupListContainer.post(this::buildDailyMsgGroupList);
                    }
                }));
        dialog.show();
    }

    private View buildRecordsTab() {
        return buildLogTab("记录(贴浇/观察/失败)", false);
    }

    /** 要情页: 展示 water 日志, 追加刷新方式与“记录”(record)完全一致。 */
    private View buildWaterTab() {
        return buildLogPage("要情(浇水/贴贴)", DdWater.getLogFile(), "water");
    }

    private View buildRuntimeTab() {
        return buildLogTab(null, true);
    }

    private View buildLogTab(String title, boolean runtime) {
        String tabTag = runtime ? "runtime" : "records";
        return buildLogPage(title, currentLogFile(runtime), tabTag);
    }

    private File currentLogFile(boolean runtime) {
        return runtime ? DdRuntime.getLogFile() : DdRecord.getLogFile();
    }

    /** 初始化工具栏筛选条 */
    private void initDdLogFilterViews() {
        layoutDdLogFilter = findViewById(R.id.layout_dd_log_filter);
        etDdLogFilter = findViewById(R.id.et_dd_log_filter);
        tvDdLogFilterStatus = findViewById(R.id.tv_dd_log_filter_status);
        btnDdLogFilterMode = findViewById(R.id.btn_dd_log_filter_mode);
        findViewById(R.id.btn_dd_log_filter).setOnClickListener(v -> applyDdLogFilterFromInput());
        findViewById(R.id.btn_dd_log_filter_clear).setOnClickListener(v -> clearDdLogFilter());
        btnDdLogFilterMode.setOnClickListener(v -> {
            ddLogFilterMatchAll = !ddLogFilterMatchAll;
            updateDdLogFilterModeView();
            renderAllLogTails();
        });
        etDdLogFilter.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                applyDdLogFilterFromInput();
                return true;
            }
            return false;
        });
    }

    private static boolean isLogTab(String tag) {
        return "water".equals(tag) || "records".equals(tag)
                || "runtime".equals(tag) || "capture".equals(tag);
    }

    private void updateDdLogFilterModeView() {
        if (btnDdLogFilterMode != null) {
            btnDdLogFilterMode.setText(ddLogFilterMatchAll
                    ? R.string.log_filter_mode_all : R.string.log_filter_mode_any);
        }
    }

    private void toggleDdLogFilterBar() {
        if (layoutDdLogFilter == null) {
            return;
        }
        if (layoutDdLogFilter.getVisibility() == View.VISIBLE) {
            layoutDdLogFilter.setVisibility(View.GONE);
            hideDdLogKeyboard();
            return;
        }
        layoutDdLogFilter.setVisibility(View.VISIBLE);
        if (etDdLogFilter != null) {
            etDdLogFilter.setText(ddLogFilterKeyword);
            etDdLogFilter.requestFocus();
            etDdLogFilter.postDelayed(() -> {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(etDdLogFilter, InputMethodManager.SHOW_IMPLICIT);
                }
            }, 150);
        }
    }

    private void hideDdLogKeyboard() {
        if (etDdLogFilter == null) {
            return;
        }
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(etDdLogFilter.getWindowToken(), 0);
        }
        etDdLogFilter.clearFocus();
    }

    private void applyDdLogFilterFromInput() {
        if (etDdLogFilter == null) {
            return;
        }
        String keyword = etDdLogFilter.getText().toString().trim();
        etDdLogFilter.setText(keyword);
        etDdLogFilter.setSelection(keyword.length());
        ddLogFilterKeyword = keyword;
        renderAllLogTails();
        hideDdLogKeyboard();
    }

    private void clearDdLogFilter() {
        if (etDdLogFilter != null) {
            etDdLogFilter.setText("");
        }
        ddLogFilterKeyword = "";
        ddLogFilterMatchAll = false;
        updateDdLogFilterModeView();
        if (layoutDdLogFilter != null) {
            layoutDdLogFilter.setVisibility(View.GONE);
        }
        if (tvDdLogFilterStatus != null) {
            tvDdLogFilterStatus.setText("");
        }
        renderAllLogTails();
        hideDdLogKeyboard();
    }

    /** 离开日志选项卡时清掉筛选状态并恢复全文 */
    private void resetDdLogFilterOnLeave() {
        boolean hadFilter = (ddLogFilterKeyword != null && !ddLogFilterKeyword.isEmpty())
                || (layoutDdLogFilter != null && layoutDdLogFilter.getVisibility() == View.VISIBLE);
        if (!hadFilter) {
            return;
        }
        if (etDdLogFilter != null) {
            etDdLogFilter.setText("");
        }
        ddLogFilterKeyword = "";
        ddLogFilterMatchAll = false;
        updateDdLogFilterModeView();
        if (layoutDdLogFilter != null) {
            layoutDdLogFilter.setVisibility(View.GONE);
        }
        if (tvDdLogFilterStatus != null) {
            tvDdLogFilterStatus.setText("");
        }
        renderAllLogTails();
        hideDdLogKeyboard();
    }

    private void renderAllLogTails() {
        for (LogTail tail : logTails) {
            renderLogTail(tail);
        }
        updateDdLogFilterStatus();
    }

    private LogTail currentLogTail() {
        if (tabHost == null) {
            return null;
        }
        String tag = tabHost.getCurrentTabTag();
        for (LogTail tail : logTails) {
            if (tail.tabTag.equals(tag)) {
                return tail;
            }
        }
        return null;
    }

    private void updateDdLogFilterStatus() {
        if (tvDdLogFilterStatus == null) {
            return;
        }
        String keyword = ddLogFilterKeyword == null ? "" : ddLogFilterKeyword.trim();
        if (keyword.isEmpty()) {
            tvDdLogFilterStatus.setText("");
            return;
        }
        LogTail current = currentLogTail();
        if (current == null) {
            tvDdLogFilterStatus.setText("");
            return;
        }
        tvDdLogFilterStatus.setText(getString(R.string.log_filter_count,
                String.valueOf(current.matchedCount), String.valueOf(current.totalCount)));
    }

    private void renderLogTail(LogTail tail) {
        if (tail == null || tail.body == null) {
            return;
        }
        String raw = tail.raw.toString();
        String keyword = ddLogFilterKeyword == null ? "" : ddLogFilterKeyword.trim();
        String[] keywords = keyword.isEmpty()
                ? new String[0] : keyword.toLowerCase(Locale.ROOT).split("\\s+");
        String[] lines = raw.split("\n", -1);
        int total = lines.length;
        if (raw.isEmpty() || (total > 0 && lines[total - 1].isEmpty())) {
            total = Math.max(0, total - 1);
        }
        tail.totalCount = total;
        if (keywords.length == 0) {
            tail.matchedCount = total;
            tail.body.setText(raw);
            return;
        }
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int matched = 0;
        for (int i = 0; i < total; i++) {
            String line = lines[i];
            if (!matchesDdLogFilter(line, keywords)) {
                continue;
            }
            if (matched > 0) {
                sb.append('\n');
            }
            appendHighlightedLine(sb, line, keywords);
            matched++;
        }
        tail.matchedCount = matched;
        tail.body.setText(sb);
    }

    private boolean matchesDdLogFilter(String line, String[] keywords) {
        String low = line.toLowerCase(Locale.ROOT);
        if (ddLogFilterMatchAll) {
            for (String keyword : keywords) {
                if (!low.contains(keyword)) {
                    return false;
                }
            }
            return true;
        }
        for (String keyword : keywords) {
            if (low.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private static void appendHighlightedLine(SpannableStringBuilder sb, String line, String[] keywords) {
        String lower = line.toLowerCase(Locale.ROOT);
        int pos = 0;
        int length = line.length();
        while (pos < length) {
            int best = -1;
            int bestLen = 0;
            for (String keyword : keywords) {
                int idx = lower.indexOf(keyword, pos);
                if (idx >= 0 && (best < 0 || idx < best
                        || (idx == best && keyword.length() > bestLen))) {
                    best = idx;
                    bestLen = keyword.length();
                }
            }
            if (best < 0) {
                sb.append(line.substring(pos));
                break;
            }
            if (best > pos) {
                sb.append(line, pos, best);
            }
            int start = sb.length();
            sb.append(line, best, best + bestLen);
            int end = sb.length();
            sb.setSpan(new BackgroundColorSpan(0xFFFFE58F), start, end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new ForegroundColorSpan(0xFF1F2937), start, end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            pos = best + bestLen;
        }
    }

    private int getDdLogTextSize() {
        int value = DdConfigV2.INSTANCE.logTextSizeValue();
        return Math.max(DD_LOG_TEXT_SIZE_MIN, Math.min(DD_LOG_TEXT_SIZE_MAX, value));
    }

    private void applyDdLogTextSize() {
        float size = getDdLogTextSize();
        for (LogTail tail : logTails) {
            if (tail.body != null) {
                tail.body.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
            }
        }
    }

    private void changeDdLogTextSize(int delta) {
        int current = getDdLogTextSize();
        int next = Math.max(DD_LOG_TEXT_SIZE_MIN, Math.min(DD_LOG_TEXT_SIZE_MAX, current + delta));
        if (next == current) {
            return;
        }
        ModelField<?> field = DdConfigV2.INSTANCE.get(DdConfigV2.F_LOG_TEXT_SIZE);
        if (field != null) {
            field.setObjectValue(next);
        }
        saveQuietly();
        applyDdLogTextSize();
    }

    /**
     * 记录类页面: 文字字体与主界面“浇水贴贴”一致, 追加刷新方式不变, 不提供刷新/清空按钮。
     */
    private View buildLogPage(String title, File file, String tabTag) {
        LinearLayout layout = newContent();
        if (title != null) {
            addTitle(layout, title);
        }
        TextView path = new TextView(this);
        path.setTextSize(11f);
        path.setText(file.getAbsolutePath());
        layout.addView(path);
        TextView body = new TextView(this);
        // 与主界面“浇水贴贴”一致: 常规字体默认 14sp, 不使用等宽字体
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, getDdLogTextSize());
        body.setTextIsSelectable(true);
        String initial = readTail(file, 300);
        body.setText(initial);
        layout.addView(body);
        LogTail tail = new LogTail(tabTag, file, body);
        tail.raw.append(initial);
        tail.offset = file.exists() ? file.length() : 0;
        logTails.add(tail);
        renderLogTail(tail);
        return layout;
    }

    /**
     * 抓包页: 开关即时保存并通知钉钉进程, 下方展示独立抓包日志。
     */
    private View buildCaptureTab() {
        return buildLogPage(null, DdCapture.getLogFile(), "capture");
    }

    /** 单个记录页面的追加状态: 已读位置 + 未成行的半行字节。 */
    private static final class LogTail {
        final String tabTag;
        final File file;
        final TextView body;
        final StringBuilder raw = new StringBuilder();
        long offset;
        byte[] pending;
        int matchedCount;
        int totalCount;

        LogTail(String tabTag, File file, TextView body) {
            this.tabTag = tabTag;
            this.file = file;
            this.body = body;
        }
    }

    /** 按“记录刷新滚动间隔”定时追加新日志, 与“森林记录”一致。 */
    private void startLogRefresh() {
        stopLogRefresh();
        int seconds = getLogAutoScrollSeconds();
        if (seconds <= 0 || logTails.isEmpty()) {
            return;
        }
        logRefreshRunnable = new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                for (LogTail tail : logTails) {
                    appendLogTail(tail);
                }
                logRefreshHandler.postDelayed(this, seconds * 1000L);
            }
        };
        logRefreshHandler.postDelayed(logRefreshRunnable, seconds * 1000L);
    }

    private void stopLogRefresh() {
        if (logRefreshRunnable != null) {
            logRefreshHandler.removeCallbacks(logRefreshRunnable);
            logRefreshRunnable = null;
        }
    }

    /** 只追加新增的完整行, 文件被清空/截断时回到尾部刷新。 */
    private void appendLogTail(LogTail tail) {
        File file = tail.file;
        long length = file.exists() ? file.length() : 0;
        if (length < tail.offset) {
            tail.pending = null;
            String reset = readTail(file, 300);
            tail.raw.setLength(0);
            tail.raw.append(reset);
            tail.offset = length;
            renderLogTail(tail);
            updateDdLogFilterStatus();
            return;
        }
        if (length == tail.offset) {
            return;
        }
        byte[] chunk = new byte[(int) (length - tail.offset)];
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            raf.seek(tail.offset);
            raf.readFully(chunk);
        } catch (Throwable t) {
            return;
        }
        tail.offset = length;
        byte[] data;
        if (tail.pending == null || tail.pending.length == 0) {
            data = chunk;
        } else {
            data = new byte[tail.pending.length + chunk.length];
            System.arraycopy(tail.pending, 0, data, 0, tail.pending.length);
            System.arraycopy(chunk, 0, data, tail.pending.length, chunk.length);
        }
        int lastNewline = -1;
        for (int i = data.length - 1; i >= 0; i--) {
            if (data[i] == '\n') {
                lastNewline = i;
                break;
            }
        }
        if (lastNewline < 0) {
            tail.pending = data;
            return;
        }
        tail.pending = Arrays.copyOfRange(data, lastNewline + 1, data.length);
        tail.raw.append(new String(data, 0, lastNewline + 1, StandardCharsets.UTF_8));
        // 追加前判断页面是否停留在最后一行, 只有用户正看最新记录时才滚到底部
        boolean atBottom = isContentAtBottom();
        renderLogTail(tail);
        if (tabHost != null && tail.tabTag.equals(tabHost.getCurrentTabTag())) {
            updateDdLogFilterStatus();
            if (atBottom && svContent != null) {
                svContent.post(() -> svContent.fullScroll(View.FOCUS_DOWN));
            }
        }
    }

    /** 当前滚动内容是否已显示到最后一行(允许少量像素误差)。 */
    private boolean isContentAtBottom() {
        if (svContent == null) {
            return false;
        }
        View child = svContent.getChildAt(0);
        if (child == null) {
            return true;
        }
        int contentBottom = child.getHeight() + svContent.getPaddingTop() + svContent.getPaddingBottom();
        int visibleBottom = svContent.getScrollY() + svContent.getHeight();
        return contentBottom - visibleBottom <= 8;
    }

    /** 读取“记录刷新滚动间隔(秒)”配置, 未加载配置时按当前账号加载一次。 */
    private int getLogAutoScrollSeconds() {
        IntegerModelField field = BaseModel.getLogAutoScrollSeconds();
        if (field == null) {
            String uid = UserIdMap.getCurrentUid();
            try {
                Model.initAllModel();
                if (uid != null && !uid.isEmpty()) {
                    ConfigV2.load(uid);
                }
            } catch (Throwable ignored) {
            }
            field = BaseModel.getLogAutoScrollSeconds();
        }
        Integer value = field == null ? null : field.getValue();
        return value == null ? 0 : Math.max(0, value);
    }

    private String readTail(File file, int maxLines) {
        String text;
        try {
            text = FileUtil.readFromFile(file);
        } catch (Throwable t) {
            text = null;
        }
        if (text == null || text.isEmpty()) {
            return "(暂无记录)";
        }
        String[] lines = text.split("\n");
        int start = Math.max(0, lines.length - maxLines);
        StringBuilder builder = new StringBuilder();
        for (int i = start; i < lines.length; i++) {
            builder.append(lines[i]).append('\n');
        }
        return builder.toString();
    }

    private void collectConfig() {
        // 保存前按最新群列表清理已退群的配置
        pruneLeftGroups();
        // 设置页编辑的是字段内部副本, 保存前先回填到运行时配置
        if (waterListField != null) {
            // 已勾选但未填数值(0)的合种, 进入保存逻辑时默认填入 500
            List<String> unsetIds = new ArrayList<>();
            for (Map.Entry<String, Integer> entry : waterListField.getValue().entrySet()) {
                Integer grams = entry.getValue();
                if (grams == null || grams <= 0) {
                    unsetIds.add(entry.getKey());
                }
            }
            for (String id : unsetIds) {
                waterListField.add(id, 500);
            }
            config.cooperateWaterList.clear();
            config.cooperateWaterList.putAll(waterListField.getValue());
        }
        if (waterTotalListField != null) {
            config.cooperateWaterTotalLimitList.clear();
            config.cooperateWaterTotalLimitList.putAll(waterTotalListField.getValue());
        }
        if (specialWaterListField != null) {
            config.specialWaterList.clear();
            config.specialWaterList.putAll(specialWaterListField.getValue());
        }
        // 提醒群列表同样编辑的是字段副本, 保存前回填
        if (remindWaterGroupField != null) {
            config.remindWaterGroups.clear();
            config.remindWaterGroups.addAll(remindWaterGroupField.getValue());
        }
        // 浇水列表里的群必须进入执行列表, 否则执行器遍历不到会静默不浇
        Map<String, String> knownGroups = mergedGroups();
        for (Map.Entry<String, Integer> entry : config.cooperateWaterList.entrySet()) {
            Integer grams = entry.getValue();
            if (entry.getKey() == null || entry.getKey().isEmpty() || grams == null || grams <= 0) {
                continue;
            }
            String name = knownGroups.get(entry.getKey());
            DdConfig.Group group = ensureGroup(entry.getKey(),
                    name == null || name.isEmpty() ? entry.getKey() : name);
            group.enabled = true;
        }
        // 专列浇水的群同样进入执行列表, 否则执行器遍历不到会静默不浇
        for (Map.Entry<String, Integer> entry : config.specialWaterList.entrySet()) {
            Integer grams = entry.getValue();
            if (entry.getKey() == null || entry.getKey().isEmpty() || grams == null || grams <= 0) {
                continue;
            }
            String name = knownGroups.get(entry.getKey());
            DdConfig.Group group = ensureGroup(entry.getKey(),
                    name == null || name.isEmpty() ? entry.getKey() : name);
            group.enabled = true;
        }
        for (String cid : config.remindWaterGroups) {
            if (cid == null || cid.isEmpty()) {
                continue;
            }
            String name = knownGroups.get(cid);
            DdConfig.Group group = ensureGroup(cid,
                    name == null || name.isEmpty() ? cid : name);
            group.enabled = true;
        }
        // 群与水量列表在设置页直接修改, 保存前同步回配置对象
        DdConfigV2.INSTANCE.setGroups(new ArrayList<>(config.groups));
        DdConfigV2.INSTANCE.setRoleGroups(new ArrayList<>(config.roleGroups));
        DdConfigV2.INSTANCE.setCooperateWaterList(new LinkedHashMap<>(config.cooperateWaterList));
        DdConfigV2.INSTANCE.setCooperateWaterTotalLimitList(
                new LinkedHashMap<>(config.cooperateWaterTotalLimitList));
        DdConfigV2.INSTANCE.setSpecialWaterList(new LinkedHashMap<>(config.specialWaterList));
        DdConfigV2.INSTANCE.setRemindWaterGroups(new LinkedHashSet<>(config.remindWaterGroups));

        // 账号信息只在编辑当前登录账号的账号配置时写入, 避免把当前账号写到其它账号的配置里(配置串号);
        // "默认"配置会被新账号继承, 同样不写账号信息
        if (userId != null && !userId.trim().isEmpty() && isCurrentAccountConfig()) {
            JSONObject account = DdAccount.load();
            long accountUid = account.optLong("uid", 0L);
            String accountUserId = account.optString("userId", "");
            if (accountUid > 0L || !accountUserId.isEmpty()) {
                DdConfigV2.INSTANCE.setAccountUid(accountUid);
                DdConfigV2.INSTANCE.setAccountUserId(accountUserId);
                DdConfigV2.INSTANCE.setAccountCorpId(account.optString("corpId", ""));
            }
        }
    }

    /** 收集后的配置是否与上次保存的快照不同 */
    private boolean isModified() {
        collectConfig();
        String current = JsonUtil.toFormatJsonString(DdConfigV2.INSTANCE);
        return savedConfigJson == null || !savedConfigJson.equals(current);
    }

    private void saveQuietly() {
        saveQuietly(false);
    }

    /** 静默保存; run 为 true 时保存后立即通知钉钉执行一轮。 */
    private void saveQuietly(boolean run) {
        try {
            if (!isModified()) {
                return;
            }
            String current = JsonUtil.toFormatJsonString(DdConfigV2.INSTANCE);
            if (DdConfigV2.INSTANCE.save(userId)) {
                savedConfigJson = current;
                configSavedSinceLastBack = true;
                notifyDingTalk(ACTION_RELOAD);
                if (run) {
                    notifyDingTalk(ACTION_RUN);
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
    }

    /** 有改动才保存; 保存成功后立即通知钉钉执行一轮任务。 */
    private boolean save() {
        try {
            if (!isModified()) {
                if (configSavedSinceLastBack) {
                    configSavedSinceLastBack = false;
                    ToastUtil.show(this, "保存成功！");
                }
                return false;
            }
            String current = JsonUtil.toFormatJsonString(DdConfigV2.INSTANCE);
            if (DdConfigV2.INSTANCE.save(userId)) {
                savedConfigJson = current;
                configSavedSinceLastBack = false;
                ToastUtil.show(this, "保存成功！");
                notifyDingTalk(ACTION_RELOAD);
                notifyDingTalk(ACTION_RUN);
                return true;
            }
            ToastUtil.show(this, "保存失败！");
        } catch (Throwable t) {
            Log.printStackTrace(t);
            ToastUtil.show(this, "保存失败！");
        }
        return false;
    }

    private void notifyDingTalk(String action) {
        notifyDingTalk(action, null);
    }

    private void notifyDingTalk(String action, String cid) {
        try {
            Intent intent = new Intent(action);
            intent.setPackage(DINGTALK_PACKAGE);
            if (cid != null) {
                intent.putExtra(DdHostEntry.EXTRA_CID, cid);
            }
            sendBroadcast(intent);
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
    }

    private void notifyDingTalk(String action, String cid, boolean totalRank) {
        try {
            Intent intent = new Intent(action);
            intent.setPackage(DINGTALK_PACKAGE);
            if (cid != null) {
                intent.putExtra(DdHostEntry.EXTRA_CID, cid);
            }
            intent.putExtra(DdHostEntry.EXTRA_RANK_TOTAL, totalRank);
            sendBroadcast(intent);
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
    }

    private void notifyDingTalkWaterFeed(String cid, long requestId, int page) {
        try {
            Intent intent = new Intent(DdHostEntry.ACTION_QUERY_WATER_FEED);
            intent.setPackage(DINGTALK_PACKAGE);
            intent.putExtra(DdHostEntry.EXTRA_CID, cid);
            intent.putExtra(DdHostEntry.EXTRA_WATER_FEED_REQUEST_ID, requestId);
            intent.putExtra(DdHostEntry.EXTRA_WATER_FEED_PAGE, page);
            sendBroadcast(intent);
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
    }

    private void notifyDingTalkEmotionMessage(String cid, long messageId) {
        try {
            Intent intent = new Intent(DdHostEntry.ACTION_QUERY_EMOTION_MESSAGES);
            intent.setPackage(DINGTALK_PACKAGE);
            intent.putExtra(DdHostEntry.EXTRA_CID, cid);
            intent.putExtra(DdHostEntry.EXTRA_EMOTION_MESSAGE_ID, messageId);
            sendBroadcast(intent);
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
    }

    @Override
    public void onBackPressed() {
        save();
        super.onBackPressed();
    }

    /** 顶部显示钉钉当前登录账号, 取不到才回退到支付宝侧账号名; 切号后返回本页即时刷新。 */
    private void refreshSubtitleAccount() {
        String dingTalkAccount = DdAccount.getDisplay();
        String subtitleAccount = dingTalkAccount.isEmpty() ? userName : dingTalkAccount;
        if (subtitleAccount != null) {
            setBaseSubtitle(getString(R.string.dd_sticker_water) + ": " + subtitleAccount);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSubtitleAccount();
        startLogRefresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopLogRefresh();
        // 返回键路径已经在 onBackPressed 里保存并执行过; 切后台同样保存并立即执行
        if (isFinishing()) {
            return;
        }
        saveQuietly(true);
    }

    /** 成员昵称 RPC 完成时间不定, 由钉钉进程写缓存后广播触发重绘。 */
    private void registerMembersUpdatedReceiver() {
        if (membersUpdatedReceiver != null) {
            return;
        }
        membersUpdatedReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || intent.getAction() == null) {
                    return;
                }
                String cid = intent.getStringExtra(DdHostEntry.EXTRA_CID);
                if (ACTION_ALIPAY_ENERGY_DYNAMIC_RESULT.equals(intent.getAction())) {
                    handleAlipayEnergyDynamicResult(intent);
                    return;
                }
                if (DdHostEntry.ACTION_EMOTION_MESSAGES_UPDATED.equals(intent.getAction())) {
                    onEmotionMessagesUpdated(intent);
                    return;
                }
                if (DdHostEntry.ACTION_WATER_FEED_UPDATED.equals(intent.getAction())) {
                    onWaterFeedUpdated(intent);
                    return;
                }
                if (DdHostEntry.ACTION_WATER_RANK_UPDATED.equals(intent.getAction())) {
                    boolean total = intent.getBooleanExtra(DdHostEntry.EXTRA_RANK_TOTAL, false);
                    if ((cid == null || cid.equals(openWaterCid))
                            && openWaterMode != WATER_MODE_DETAIL
                            && total == (openWaterMode == WATER_MODE_TOTAL)) {
                        refreshOpenWaterRank();
                    }
                    // 计划浇水页的“当天已浇/缺水”依赖日榜
                    if (!total && (cid == null || cid.equals(openPlanCid))) {
                        refreshOpenPlanMemberList();
                    }
                    return;
                }
                if (DdHostEntry.ACTION_SWITCH_ACCOUNTS_UPDATED.equals(intent.getAction())) {
                    refreshAccountSwitchSection();
                    return;
                }
                if (DdHostEntry.ACTION_QUIT_GROUPS_DONE.equals(intent.getAction())) {
                    int ok = intent.getIntExtra(DdHostEntry.EXTRA_QUIT_OK, 0);
                    int skip = intent.getIntExtra(DdHostEntry.EXTRA_QUIT_FAIL, 0);
                    ToastUtil.show(DdSettingsActivity.this, "批量退群完成：成功 " + ok + " 个"
                            + (skip > 0 ? "，跳过 " + skip + " 个" : ""));
                    // 群缓存已更新, 重新拉一次群列表
                    notifyDingTalk(DdHostEntry.ACTION_QUERY_GROUPS);
                    return;
                }
                if (!DdHostEntry.ACTION_MEMBERS_UPDATED.equals(intent.getAction())) {
                    return;
                }
                buildGroupList();
                buildTaGroupList();
                buildBeGroupList();
                buildBlindGroupList();
                if (cid == null || cid.equals(openMemberCid)) {
                    refreshOpenMemberList();
                }
                if (cid == null || cid.equals(openTaMemberCid)) {
                    refreshOpenTaMemberList();
                }
                if (cid == null || cid.equals(openBeMemberCid)) {
                    refreshOpenBeMemberList();
                }
                if (cid == null || cid.equals(openPlanCid)) {
                    refreshOpenPlanMemberList();
                }
                if (cid == null || cid.equals(openPairCid)) {
                    refreshOpenPairList();
                }
                if (cid == null || cid.equals(openWaterCid)) {
                    refreshOpenWaterRank();
                }
            }
        };
        IntentFilter filter = new IntentFilter(DdHostEntry.ACTION_MEMBERS_UPDATED);
        filter.addAction(DdHostEntry.ACTION_WATER_RANK_UPDATED);
        filter.addAction(DdHostEntry.ACTION_WATER_FEED_UPDATED);
        filter.addAction(DdHostEntry.ACTION_EMOTION_MESSAGES_UPDATED);
        filter.addAction(DdHostEntry.ACTION_SWITCH_ACCOUNTS_UPDATED);
        filter.addAction(DdHostEntry.ACTION_QUIT_GROUPS_DONE);
        filter.addAction(ACTION_ALIPAY_ENERGY_DYNAMIC_RESULT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(membersUpdatedReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(membersUpdatedReceiver, filter);
        }
    }

    private interface StringConsumer {
        void accept(String value);
    }

    /** 盲贴打开“昨”时确保贴历史消息天数至少为1天; 取消“昨”不处理。 */
    private void ensureEmotionHistoryDaysAtLeastOne() {
        ModelField<?> field = DdConfigV2.INSTANCE.get(DdConfigV2.F_EMOTION_HISTORY_DAYS);
        if (!(field instanceof IntegerModelField)) {
            return;
        }
        if (DdConfigV2.INSTANCE.emotionHistoryDaysValue() >= 1) {
            return;
        }
        ((IntegerModelField) field).setConfigValue("1");
        if (config != null) {
            config.emotionHistoryDays = 1;
        }
        if (emotionHistoryDaysInput != null) {
            String current = emotionHistoryDaysInput.getText() == null
                    ? "" : emotionHistoryDaysInput.getText().toString().trim();
            if (!"1".equals(current)) {
                emotionHistoryDaysInput.setText("1");
            }
        }
        saveQuietly();
    }

    private static EditText findFirstEditText(View view) {
        if (view instanceof EditText) {
            return (EditText) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText found = findFirstEditText(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** 配置字段视图: 数字/单行文本改为行内输入, 其余(开关、选择、多行等)沿用字段自带视图。 */
    private View buildFieldView(String code) {
        ModelField<?> field = DdConfigV2.INSTANCE.get(code);
        if (field == null) {
            return null;
        }
        if (field instanceof IntegerModelField) {
            IntegerModelField intField = (IntegerModelField) field;
            View row = buildInlineInputRow(field.getName(), field.getConfigValue(),
                    InputType.TYPE_CLASS_NUMBER, true, text -> {
                        intField.setConfigValue(text);
                        saveQuietly();
                        if (DdConfigV2.F_LOG_TEXT_SIZE.equals(code)) {
                            applyDdLogTextSize();
                        }
                    });
            if (DdConfigV2.F_EMOTION_HISTORY_DAYS.equals(code)) {
                emotionHistoryDaysInput = findFirstEditText(row);
            }
            return row;
        }
        if (field instanceof StringModelField) {
            StringModelField stringField = (StringModelField) field;
            return buildInlineInputRow(field.getName(), stringField.getValue(),
                    InputType.TYPE_CLASS_TEXT, false, 160, text -> {
                        stringField.setConfigValue(text.isEmpty() ? null : text);
                        saveQuietly();
                    });
        }
        if (field instanceof DdCommonBooleanField) {
            DdCommonBooleanField commonField = (DdCommonBooleanField) field;
            return buildSwitchRow(field.getName(), Boolean.TRUE.equals(commonField.getValue()),
                    (button, checked) -> commonField.setConfigValue(String.valueOf(checked)));
        }
        if (field instanceof BooleanModelField) {
            BooleanModelField booleanField = (BooleanModelField) field;
            return buildSwitchRow(field.getName(), Boolean.TRUE.equals(booleanField.getValue()),
                    (button, checked) -> {
                        booleanField.setObjectValue(checked);
                        saveQuietly();
                    });
        }
        return styleSimilarFieldRow(field.getView(this));
    }

    /** 统一开关行: 左侧标题, 右侧与支付宝新UI(Vant)一致的开关。 */
    private View buildSwitchRow(String labelText, boolean checked,
                                CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(4, 0, 4, 0);
        row.setMinimumHeight(dp(46));
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.bottomMargin = dp(6);
        row.setLayoutParams(rowParams);
        TextView label = new TextView(this);
        label.setText(labelText);
        label.setTextColor(0xFF323233);
        label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f);
        label.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        CheckBox toggle = new CheckBox(this);
        toggle.setButtonDrawable(R.drawable.dd_switch_selector);
        toggle.setBackground(null);
        toggle.setPadding(0, 0, 0, 0);
        toggle.setMinWidth(0);
        toggle.setMinimumWidth(0);
        toggle.setMinHeight(0);
        toggle.setMinimumHeight(0);
        toggle.setChecked(checked);
        toggle.setOnCheckedChangeListener(listener);
        LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(dp(40), dp(22));
        toggleParams.setMarginStart(dp(10));
        toggle.setLayoutParams(toggleParams);
        row.addView(label);
        row.addView(toggle);
        return row;
    }

    private View buildInlineInputRow(String labelText, String value, int inputType,
                                     boolean numeric, StringConsumer onCommit) {
        return buildInlineInputRow(labelText, value, inputType, numeric, 110, onCommit);
    }

    /** 配置项行内直接输入: 左侧标题, 右侧圆角输入框, 失焦或点键盘完成时提交。 */
    private View buildInlineInputRow(String labelText, String value, int inputType,
                                     boolean numeric, int inputWidthDp, StringConsumer onCommit) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(0, dp(4), 0, dp(4));
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.bottomMargin = dp(6);
        row.setLayoutParams(rowParams);
        TextView label = new TextView(this);
        label.setText(labelText);
        label.setTextColor(0xFF323233);
        // 比支付宝侧新UI设置的 14px 略大, 适配钉钉侧观感
        label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f);
        label.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        EditText input = new EditText(this);
        styleRoundedInput(input);
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f);
        input.setInputType(inputType);
        input.setSingleLine(true);
        input.setHint("请输入...");
        input.setHintTextColor(0xFF999999);
        input.setText(value == null ? "" : value);
        final int inputContentWidth = dp(inputWidthDp)
                - input.getPaddingLeft() - input.getPaddingRight();
        // 空内容或内容能完整显示时居中, 显示不下时左对齐从头看
        Runnable alignInput = () -> {
            String content = input.getText() == null ? "" : input.getText().toString();
            boolean fits = input.getPaint().measureText(content) <= inputContentWidth;
            input.setGravity(content.isEmpty() || fits
                    ? Gravity.CENTER : Gravity.START | Gravity.CENTER_VERTICAL);
        };
        alignInput.run();
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                alignInput.run();
            }
        });
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                dp(inputWidthDp), dp(36));
        inputParams.setMarginStart(dp(8));
        input.setLayoutParams(inputParams);
        Runnable commit = () -> {
            String text = input.getText() == null ? "" : input.getText().toString().trim();
            if (numeric) {
                int parsed = 0;
                try {
                    parsed = Integer.parseInt(text);
                } catch (Throwable ignored) {
                }
                text = String.valueOf(Math.max(0, parsed));
                input.setText(text);
            }
            onCommit.accept(text);
        };
        input.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) {
                commit.run();
            }
        });
        input.setOnEditorActionListener((v, actionId, event) -> {
            commit.run();
            return false;
        });
        row.addView(label);
        row.addView(input);
        return row;
    }

    private void refreshAccountSwitchSection() {
        if (switchSectionContainer == null) {
            return;
        }
        switchSectionContainer.removeAllViews();
        DdAccountSwitchConfig.Snapshot snapshot = DdAccountSwitchConfig.readFresh();

        addSwitchRow("解除登录账号数限制", snapshot.isUnlockAccountLimitEnabled(), (btn, checked) -> {
            DdAccountSwitchConfig.Snapshot latest = DdAccountSwitchConfig.readFresh();
            latest.setUnlockAccountLimitEnabled(checked);
            DdAccountSwitchConfig.saveSnapshot(latest);
            ToastUtil.show(this, checked ? "已开启解除登录账号数限制" : "已关闭解除登录账号数限制");
        });

        addSwitchRow("自动切换登录账号", snapshot.isAccountSwitchEnabled(), (btn, checked) -> {
            DdAccountSwitchConfig.Snapshot latest = DdAccountSwitchConfig.readFresh();
            latest.setAccountSwitchEnabled(checked);
            DdAccountSwitchConfig.saveSnapshot(latest);
            ToastUtil.show(this, checked ? "已开启自动切换登录账号" : "已关闭自动切换登录账号");
        });

        switchSectionContainer.addView(buildInlineInputRow(
                "切号间隔(分钟, 0任务完成立即切)",
                String.valueOf(DdAccountSwitchConfig.readFresh().getAccountSwitchIntervalMinutes()),
                InputType.TYPE_CLASS_NUMBER, true, text -> {
                    int val = 0;
                    try {
                        val = Integer.parseInt(text);
                    } catch (Throwable ignored) {
                    }
                    DdAccountSwitchConfig.Snapshot latest = DdAccountSwitchConfig.readFresh();
                    latest.setAccountSwitchIntervalMinutes(val);
                    DdAccountSwitchConfig.saveSnapshot(latest);
                }));

        switchSectionContainer.addView(buildInlineInputRow(
                "切号轮次间隔(分钟, 0不等待)",
                String.valueOf(DdAccountSwitchConfig.readFresh().getAccountSwitchRoundIntervalMinutes()),
                InputType.TYPE_CLASS_NUMBER, true, text -> {
                    int val = 0;
                    try {
                        val = Integer.parseInt(text);
                    } catch (Throwable ignored) {
                    }
                    DdAccountSwitchConfig.Snapshot latest = DdAccountSwitchConfig.readFresh();
                    latest.setAccountSwitchRoundIntervalMinutes(val);
                    DdAccountSwitchConfig.saveSnapshot(latest);
                }));

        switchSectionContainer.addView(buildInlineInputRow(
                "到点延迟上限(分钟, 0立即强切, 间隔0不生效)",
                String.valueOf(DdAccountSwitchConfig.readFresh().getAccountSwitchOvertimeLimitMinutes()),
                InputType.TYPE_CLASS_NUMBER, true, text -> {
                    int val = 5;
                    try {
                        val = Integer.parseInt(text);
                    } catch (Throwable ignored) {
                    }
                    DdAccountSwitchConfig.Snapshot latest = DdAccountSwitchConfig.readFresh();
                    latest.setAccountSwitchOvertimeLimitMinutes(val);
                    DdAccountSwitchConfig.saveSnapshot(latest);
                }));

        Button orderBtn = new Button(this);
        orderBtn.setText("账号顺序配置列表");
        styleFieldButton(orderBtn);
        orderBtn.setBackground(null);
        orderBtn.setOnClickListener(v -> showAccountOrderDialog());
        switchSectionContainer.addView(orderBtn);

        Button holdBtn = new Button(this);
        holdBtn.setText("常态保持账号(轮完切入)");
        styleFieldButton(holdBtn);
        holdBtn.setBackground(null);
        holdBtn.setOnClickListener(v -> showHoldAccountDialog());
        switchSectionContainer.addView(holdBtn);

        switchSectionContainer.addView(buildInlineInputRow(
                "切换账号定时执行(如0800,2000)",
                TextUtils.join(",", snapshot.getAccountSwitchScheduleTimes()),
                InputType.TYPE_CLASS_TEXT, false, text -> {
                    List<String> parsed = new ArrayList<>();
                    if (!text.isEmpty()) {
                        for (String part : text.split("[,，\\s]+")) {
                            if (!part.trim().isEmpty()) {
                                parsed.add(part.trim());
                            }
                        }
                    }
                    DdAccountSwitchConfig.Snapshot latest = DdAccountSwitchConfig.readFresh();
                    latest.setAccountSwitchScheduleTimes(
                            DdAccountSwitchConfig.normalizeScheduleTimes(parsed));
                    DdAccountSwitchConfig.saveSnapshot(latest);
                }));
    }

    /** 钉钉账号 ↔ 实名支付宝账号关联配置(公共配置, 所有账号共用)。 */
    private View buildAccountMappingSection() {
        LinearLayout section = newContent();
        TextView desc = new TextView(this);
        desc.setText("选择设置钉钉对应的实名支付宝账号信息，支付宝账户一栏点击有候选账户列表，也可以单独只输入支付宝UID：");
        desc.setTextSize(12f);
        desc.setPadding(dp(8), dp(12), dp(8), dp(4));
        section.addView(desc);
        section.addView(buildGroupFilterRow(accountMappingFilter,
                s -> accountMappingFilter = s, this::buildAccountMappingList));
        accountMappingContainer = newContent();
        section.addView(accountMappingContainer);
        buildAccountMappingList();
        return section;
    }

    private void buildAccountMappingList() {
        if (accountMappingContainer == null || isFinishing() || isDestroyed()) {
            return;
        }
        // 正在编辑关联输入时不重建列表, 避免输入焦点和光标丢失
        View focus = accountMappingContainer.findFocus();
        if (focus instanceof EditText && focus.isShown()) {
            return;
        }
        accountMappingContainer.removeAllViews();
        List<DdAccountSwitchConfig.Account> dingAccounts = loadDingTalkAccounts();
        if (dingAccounts.isEmpty()) {
            accountMappingContainer.addView(accountMappingHint("暂无钉钉账号，模块启动时会自动同步钉钉账号列表"));
            return;
        }
        List<String> alipayOptions = loadAlipayAccountOptions();
        Map<String, String> mapping = DdAccountSwitchConfig.read().getDingTalkAlipayUidMap();
        String keyword = accountMappingFilter == null ? "" : accountMappingFilter.trim().toLowerCase();
        List<DdAccountSwitchConfig.Account> matchedAccounts = new ArrayList<>();
        for (DdAccountSwitchConfig.Account account : dingAccounts) {
            String label = dingTalkAccountLabel(account);
            if (!keyword.isEmpty() && !label.toLowerCase().contains(keyword)
                    && !account.getUid().toLowerCase().contains(keyword)) {
                continue;
            }
            matchedAccounts.add(account);
        }
        if (matchedAccounts.isEmpty()) {
            accountMappingContainer.addView(accountMappingHint("没有匹配的钉钉账号"));
            return;
        }
        for (int i = 0; i < matchedAccounts.size(); i++) {
            DdAccountSwitchConfig.Account account = matchedAccounts.get(i);
            accountMappingContainer.addView(createAccountMappingRow(account,
                    dingTalkAccountLabel(account), mapping.get(account.getUid()), alipayOptions));
            // 账号之间用灰色横线分隔, 最后一组下面不画线
            if (i < matchedAccounts.size() - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(0xFFBDBDBD);
                accountMappingContainer.addView(divider, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            }
        }
    }

    private TextView accountMappingHint(String text) {
        TextView hint = new TextView(this);
        hint.setText(text);
        hint.setTextSize(13f);
        hint.setPadding(dp(12), dp(12), dp(12), dp(12));
        return hint;
    }

    private List<DdAccountSwitchConfig.Account> loadDingTalkAccounts() {
        LinkedHashMap<String, DdAccountSwitchConfig.Account> result = new LinkedHashMap<>();
        for (DdAccountSwitchConfig.Account account
                : DdAccountSwitchConfig.read().getAccountSwitchAccounts()) {
            if (account != null && !TextUtils.isEmpty(account.getUid())) {
                result.put(account.getUid(), account);
            }
        }
        JSONObject current = DdAccount.load();
        String currentUid = String.valueOf(current.optLong("uid", 0L));
        if (!"0".equals(currentUid) && !result.containsKey(currentUid)) {
            result.put(currentUid, new DdAccountSwitchConfig.Account(
                    currentUid, "", current.optString("nick", "")));
        }
        return new ArrayList<>(result.values());
    }

    private List<String> loadAlipayAccountOptions() {
        List<String> options = new ArrayList<>();
        try {
            for (AccountSwitchConfig.Account account
                    : AccountSwitchConfig.readFresh().getAccountSwitchAccounts()) {
                if (account == null || TextUtils.isEmpty(account.getUid())) {
                    continue;
                }
                String name = alipayNickname(account);
                if (TextUtils.isEmpty(name)) {
                    name = account.getLoginId();
                }
                if (TextUtils.isEmpty(name)) {
                    name = account.getUid();
                }
                String label = name + "（" + account.getUid() + "）";
                if (!options.contains(label)) {
                    options.add(label);
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace("DdSettingsActivity#读取支付宝账号列表失败", t);
        }
        return options;
    }

    /** 支付宝账号昵称: 去掉 buildLabel 拼在昵称后面的登录账号, 只保留昵称。 */
    private String alipayNickname(AccountSwitchConfig.Account account) {
        String name = account.getName();
        if (TextUtils.isEmpty(name)) {
            return "";
        }
        String nickname = name.replaceFirst("\\s*[（(][^（）()]*[）)]\\s*$", "").trim();
        return nickname.isEmpty() ? name.trim() : nickname;
    }

    private String dingTalkAccountLabel(DdAccountSwitchConfig.Account account) {
        String name = account.getName();
        if (TextUtils.isEmpty(name)) {
            name = account.getMobile();
        }
        return TextUtils.isEmpty(name)
                ? account.getUid() : name + "（" + account.getUid() + "）";
    }

    private View createAccountMappingRow(DdAccountSwitchConfig.Account account, String label,
                                         String mappedUid, List<String> alipayOptions) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(dp(12), dp(8), dp(12), dp(8));

        TextView dingName = new TextView(this);
        dingName.setText(label);
        dingName.setTextSize(13f);
        dingName.setSingleLine(true);
        dingName.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        block.addView(dingName);

        AutoCompleteTextView alipayInput = new AutoCompleteTextView(this);
        alipayInput.setSingleLine(true);
        alipayInput.setTextSize(13f);
        alipayInput.setHint("支付宝UID或选择账号");
        alipayInput.setHintTextColor(0xFF9E9E9E);
        alipayInput.setThreshold(0);
        styleRoundedInput(alipayInput);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_dropdown_item_1line, alipayOptions);
        alipayInput.setAdapter(adapter);
        alipayInput.setText(findAlipayAccountLabel(mappedUid, alipayOptions));
        alipayInput.setOnClickListener(v -> alipayInput.showDropDown());
        alipayInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                alipayInput.showDropDown();
            } else {
                saveAccountMapping(account.getUid(), alipayInput.getText().toString());
            }
        });
        alipayInput.setOnItemClickListener((parent, view, position, id) ->
                saveAccountMapping(account.getUid(), adapter.getItem(position)));
        alipayInput.setOnEditorActionListener((v, actionId, event) -> {
            saveAccountMapping(account.getUid(), alipayInput.getText().toString());
            return false;
        });
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputParams.topMargin = dp(4);
        block.addView(alipayInput, inputParams);
        return block;
    }

    private String findAlipayAccountLabel(String uid, List<String> alipayOptions) {
        if (TextUtils.isEmpty(uid)) {
            return "";
        }
        for (String option : alipayOptions) {
            if (uid.equals(resolveAlipayUid(option))) {
                return option;
            }
        }
        return uid;
    }

    /** 下拉项为“名字（UID）”, 手动输入时直接当 UID 使用。 */
    private String resolveAlipayUid(String value) {
        if (value == null) {
            return "";
        }
        String text = value.trim();
        int end = text.lastIndexOf('）');
        int start = text.lastIndexOf('（', end >= 0 ? end : text.length() - 1);
        if (start >= 0 && end > start) {
            return text.substring(start + 1, end).trim();
        }
        end = text.lastIndexOf(')');
        start = text.lastIndexOf('(', end >= 0 ? end : text.length() - 1);
        if (start >= 0 && end > start) {
            return text.substring(start + 1, end).trim();
        }
        return text;
    }

    private void saveAccountMapping(String dingUid, String value) {
        String alipayUid = resolveAlipayUid(value);
        if (!TextUtils.isEmpty(alipayUid) && !DdAccountSwitchConfig.isValidUid(alipayUid)) {
            ToastUtil.show(this, "请输入正确的支付宝UID");
            return;
        }
        DdAccountSwitchConfig.Snapshot latest = DdAccountSwitchConfig.readFresh();
        String old = latest.getDingTalkAlipayUidMap().get(dingUid);
        if (alipayUid.equals(old == null ? "" : old)) {
            return;
        }
        Map<String, String> mapping = new LinkedHashMap<>(latest.getDingTalkAlipayUidMap());
        if (TextUtils.isEmpty(alipayUid)) {
            mapping.remove(dingUid);
        } else {
            mapping.put(dingUid, alipayUid);
        }
        latest.setDingTalkAlipayUidMap(mapping);
        DdAccountSwitchConfig.saveSnapshot(latest);
        ToastUtil.show(this, TextUtils.isEmpty(alipayUid)
                ? "已清除钉钉与支付宝账号的关联"
                : "已关联支付宝账号 " + alipayUid);
    }

    /** 统一样式的开关行: 左侧文案, 右侧与支付宝新UI一致的开关。 */
    private void addSwitchRow(String label, boolean checked,
                              CompoundButton.OnCheckedChangeListener listener) {
        switchSectionContainer.addView(buildSwitchRow(label, checked, listener));
    }

    /** 与支付宝旧版账号字段按钮一致: 蓝字、透明底、左对齐、固定高度。 */
    private void styleFieldButton(Button btn) {
        btn.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btn.setTextColor(ContextCompat.getColor(this, R.color.colorPrimary));
        btn.setBackgroundResource(R.drawable.bg_dd_field_button);
        btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        btn.setMinHeight(150);
        btn.setMaxHeight(180);
        btn.setPaddingRelative(0, 0, 0, 0);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f);
        btn.setAllCaps(false);
    }

    /** 账号顺序配置列表: 仿支付宝旧版 UI, 勾选 + 两行账号信息 + ↑↓ 调整顺序。 */
    private void showAccountOrderDialog() {
        List<DdAccountSwitchConfig.Account> accounts = new ArrayList<>();
        for (DdAccountSwitchConfig.Account account
                : DdAccountSwitchConfig.readFresh().getAccountSwitchAccounts()) {
            if (account != null) {
                accounts.add(account.copy());
            }
        }
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(20), dp(10), dp(20), dp(10));
        ScrollView scrollView = new ScrollView(this);
        scrollView.addView(container);

        long currentUidLong = DdAccount.load().optLong("uid", 0L);
        String currentUid = currentUidLong > 0L ? String.valueOf(currentUidLong) : "";
        final Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> fillAccountOrderRows(container, accounts, currentUid,
                () -> refresh[0].run());

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("账号顺序配置列表")
                .setView(scrollView)
                .setPositiveButton("确定", (d, w) -> {
                    DdAccountSwitchConfig.Snapshot latest = DdAccountSwitchConfig.readFresh();
                    latest.setAccountSwitchAccounts(accounts);
                    DdAccountSwitchConfig.saveSnapshot(latest);
                    refreshAccountSwitchSection();
                })
                .setNegativeButton("取消", null)
                .create();
        refresh[0].run();
        dialog.show();
    }

    private void fillAccountOrderRows(LinearLayout container,
                                      List<DdAccountSwitchConfig.Account> accounts,
                                      String currentUid,
                                      Runnable refresh) {
        container.removeAllViews();
        if (accounts.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无已同步账号，模块启动时会自动同步钉钉账号列表");
            empty.setPadding(0, dp(15), 0, dp(15));
            container.addView(empty);
            return;
        }
        TextView hint = new TextView(this);
        hint.setText("勾选的账号参与自动切换，顺序即切换顺序；用 ↑ ↓ 调整顺序");
        hint.setTextSize(12f);
        hint.setPadding(0, 0, 0, dp(6));
        container.addView(hint);

        for (int i = 0; i < accounts.size(); i++) {
            DdAccountSwitchConfig.Account account = accounts.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));

            CheckBox checkBox = new CheckBox(this);
            checkBox.setChecked(account.isSwitchEnabled());
            checkBox.setPadding(0, 0, 0, 0);
            checkBox.setMinWidth(0);
            checkBox.setMinimumWidth(0);
            checkBox.setOnCheckedChangeListener(
                    (buttonView, isChecked) -> account.setSwitchEnabled(isChecked));
            row.addView(checkBox);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setPadding(dp(2), 0, dp(2), 0);
            info.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            boolean isCurrent = !currentUid.isEmpty() && currentUid.equals(account.getUid());
            TextView showName = new TextView(this);
            showName.setText(accountPrimaryLabel(account) + (isCurrent ? " [当前]" : ""));
            showName.setTextSize(14f);
            info.addView(showName);

            TextView accountLabel = new TextView(this);
            accountLabel.setText(accountSecondaryLabel(account));
            accountLabel.setTextSize(12f);
            accountLabel.setAlpha(0.6f);
            info.addView(accountLabel);
            row.addView(info);

            final int index = i;
            Button up = createSmallArrowButton("↑");
            up.setEnabled(index > 0);
            up.setOnClickListener(v -> {
                if (index <= 0) {
                    return;
                }
                DdAccountSwitchConfig.Account previous = accounts.get(index - 1);
                accounts.set(index - 1, accounts.get(index));
                accounts.set(index, previous);
                refresh.run();
            });
            row.addView(up);

            Button down = createSmallArrowButton("↓");
            down.setEnabled(index < accounts.size() - 1);
            down.setOnClickListener(v -> {
                if (index >= accounts.size() - 1) {
                    return;
                }
                DdAccountSwitchConfig.Account next = accounts.get(index + 1);
                accounts.set(index + 1, accounts.get(index));
                accounts.set(index, next);
                refresh.run();
            });
            row.addView(down);

            container.addView(row);
        }
    }

    private String accountPrimaryLabel(DdAccountSwitchConfig.Account account) {
        if (account == null) {
            return "未知";
        }
        if (!TextUtils.isEmpty(account.getName())) {
            return account.getName().trim();
        }
        return "钉钉账号 " + (TextUtils.isEmpty(account.getUid()) ? "" : account.getUid());
    }

    private String accountSecondaryLabel(DdAccountSwitchConfig.Account account) {
        if (account == null) {
            return "";
        }
        String uid = account.getUid() == null ? "" : account.getUid();
        if (!TextUtils.isEmpty(account.getMobile())) {
            return account.getMobile().trim() + " / " + uid;
        }
        return uid;
    }

    /** 行内 ↑↓ 按钮: 宽度按内容测量, 避免默认 Button 的最小宽度撑太宽。 */
    private Button createSmallArrowButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(12f);
        button.setGravity(Gravity.CENTER);
        button.setBackgroundResource(R.drawable.bg_user_guide_button);
        button.setTextColor(ContextCompat.getColor(this, R.color.colorPrimary));
        button.setPadding(0, 0, 0, 0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        int textWidth = Math.round(button.getPaint().measureText(text));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                Math.max(dp(16), textWidth * 2), dp(32));
        params.setMarginStart(dp(8));
        button.setLayoutParams(params);
        return button;
    }

    /** 常态保持账号: 仿支付宝旧版单选项, 只列出参与切换的账号。 */
    private void showHoldAccountDialog() {
        List<DdAccountSwitchConfig.Account> accounts =
                DdAccountSwitchConfig.readFresh().getSwitchEnabledAccounts();
        if (accounts.isEmpty()) {
            ToastUtil.show(this, "暂无参与切换的账号，请先在账号顺序配置列表里勾选");
            return;
        }
        String currentHold = DdAccountSwitchConfig.getAccountSwitchFinalAccountUid();
        String[] labels = new String[accounts.size()];
        int checked = 0;
        for (int i = 0; i < accounts.size(); i++) {
            labels[i] = accounts.get(i).displayLabel();
            if (!TextUtils.isEmpty(currentHold) && currentHold.equals(accounts.get(i).getUid())) {
                checked = i;
            }
        }
        final int[] selected = {checked};
        new AlertDialog.Builder(this)
                .setTitle("常态保持账号(轮完切入)")
                .setSingleChoiceItems(labels, selected[0], (dialog, which) -> selected[0] = which)
                .setPositiveButton("确定", (dialog, which) -> {
                    DdAccountSwitchConfig.Snapshot latest = DdAccountSwitchConfig.readFresh();
                    latest.setAccountSwitchFinalAccountUid(accounts.get(selected[0]).getUid());
                    DdAccountSwitchConfig.saveSnapshot(latest);
                    refreshAccountSwitchSection();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    protected void onDestroy() {
        stopLogRefresh();
        uiHandler.removeCallbacksAndMessages(null);
        removeLayoutFocusReset();
        if (membersUpdatedReceiver != null) {
            try {
                unregisterReceiver(membersUpdatedReceiver);
            } catch (Throwable ignored) {
            }
            membersUpdatedReceiver = null;
        }
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (tabHost == null) {
            return;
        }
        // 窗口首次获得焦点时系统会把焦点给到“基础”页首个输入框(搜索筛选),
        // 因此在这里再复位一次; 仅处理首次进入, 避免关闭弹窗后反复清焦点。
        if (hasFocus && pendingBasicFocusReset
                && "basic".equals(tabHost.getCurrentTabTag())) {
            pendingBasicFocusReset = false;
            resetContentFocusAndScroll();
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        MenuItem filterItem = menu.add(0, 9, 0, R.string.log_filter);
        filterItem.setIcon(R.drawable.ic_menu_search);
        filterItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, 1, 1, "导出配置");
        menu.add(0, 2, 2, "导入配置");
        menu.add(0, 3, 3, "删除配置");
        menu.add(0, 4, 4, getString(R.string.zoom_out_font));
        menu.add(0, 5, 5, getString(R.string.zoom_in_font));
        return super.onCreateOptionsMenu(menu);
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem filterItem = menu.findItem(9);
        if (filterItem != null) {
            String tag = tabHost == null ? null : tabHost.getCurrentTabTag();
            filterItem.setVisible(isLogTab(tag));
        }
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case 4:
                changeDdLogTextSize(-DD_LOG_TEXT_SIZE_STEP);
                return true;
            case 5:
                changeDdLogTextSize(DD_LOG_TEXT_SIZE_STEP);
                return true;
            case 9:
                toggleDdLogFilterBar();
                return true;
            case 1:
                Intent exportIntent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                exportIntent.addCategory(Intent.CATEGORY_OPENABLE);
                exportIntent.setType("*/*");
                exportIntent.putExtra(Intent.EXTRA_TITLE,
                        "[" + (userName == null ? "" : userName) + "]-config_v2.json");
                startActivityForResult(exportIntent, EXPORT_REQUEST_CODE);
                break;
            case 2:
                Intent importIntent = new Intent(Intent.ACTION_GET_CONTENT);
                importIntent.addCategory(Intent.CATEGORY_OPENABLE);
                importIntent.setType("*/*");
                importIntent.putExtra(Intent.EXTRA_TITLE, "config_v2.json");
                startActivityForResult(importIntent, IMPORT_REQUEST_CODE);
                break;
            case 3:
                new AlertDialog.Builder(this).setTitle("警告").setMessage("确认删除该配置？")
                        .setPositiveButton(R.string.ok, (dialog, id) -> {
                            // 与支付宝侧一致: 账号配置删除整个账号目录(含 status.json 等运行记录);
                            // "默认"配置只删默认配置文件
                            File target = userId == null || userId.trim().isEmpty()
                                    ? DdConfigV2.getDefaultFile()
                                    : DdConfigV2.getUserConfigDirectory(userId);
                            if (FileUtil.deleteFile(target)) {
                                ToastUtil.show(this, "配置删除成功");
                            } else {
                                ToastUtil.show(this, "配置删除失败");
                            }
                            finish();
                        })
                        .setNegativeButton(R.string.cancel, (dialog, id) -> dialog.dismiss())
                        .create().show();
                break;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) {
            return;
        }
        if (requestCode == EXPORT_REQUEST_CODE) {
            Uri uri = data.getData();
            if (uri != null) {
                try {
                    File configFile = userId == null || userId.trim().isEmpty()
                            ? DdConfigV2.getDefaultFile()
                            : DdConfigV2.getUserConfigFile(userId);
                    FileInputStream inputStream = new FileInputStream(configFile);
                    if (FileUtil.streamTo(inputStream, getContentResolver().openOutputStream(uri))) {
                        ToastUtil.show(this, "导出成功！");
                    } else {
                        ToastUtil.show(this, "导出失败！");
                    }
                } catch (IOException e) {
                    Log.printStackTrace(e);
                    ToastUtil.show(this, "导出失败！");
                }
            }
        } else if (requestCode == IMPORT_REQUEST_CODE) {
            Uri uri = data.getData();
            if (uri != null) {
                try {
                    if (DdConfigV2.importConfig(userId, getContentResolver().openInputStream(uri))) {
                        ToastUtil.show(this, "导入成功！");
                        notifyDingTalk(ACTION_RELOAD);
                        Intent intent = getIntent();
                        finish();
                        startActivity(intent);
                    } else {
                        ToastUtil.show(this, "导入失败！");
                    }
                } catch (IOException e) {
                    Log.printStackTrace(e);
                    ToastUtil.show(this, "导入失败！");
                }
            }
        }
    }
}
