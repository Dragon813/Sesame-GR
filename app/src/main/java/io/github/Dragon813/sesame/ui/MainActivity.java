package io.github.Dragon813.sesame.ui;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.Dragon813.sesame.BuildConfig;
import io.github.Dragon813.sesame.R;
import io.github.Dragon813.sesame.data.AppConfig;
import io.github.Dragon813.sesame.data.RunType;
import io.github.Dragon813.sesame.data.ViewAppInfo;
import io.github.Dragon813.sesame.data.modelFieldExt.common.SelectModelFieldFunc;
import io.github.Dragon813.sesame.dingtalk.account.DdAccount;
import io.github.Dragon813.sesame.dingtalk.config.DdConfigV2;
import io.github.Dragon813.sesame.dingtalk.log.DdRecord;
import io.github.Dragon813.sesame.dingtalk.water.DdWater;
import io.github.Dragon813.sesame.entity.FriendWatch;
import io.github.Dragon813.sesame.entity.UserEntity;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.LanguageUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.PermissionUtil;
import io.github.Dragon813.sesame.util.Statistics;
import io.github.Dragon813.sesame.util.TimeUtil;
import io.github.Dragon813.sesame.util.ToastUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

public class MainActivity extends BaseActivity {

    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean hasPermissions = false;

    private boolean isBackground = false;

    private boolean isClick = false;

    private TextView tvStatistics;

    /** 统计区基准字号(px)，用于每次重新计算不换行的最大字号 */
    private float baseStatisticsTextSize = 0f;

    // 主界面 GitHub 开源编译版校验文字
    private TextView tvGithubBuild;

    private volatile String latestReleaseUrl;

    private volatile String latestApkUrl;

    private static final String PREFS_NAME = "main_activity_prefs";

    /** 记录已在哪个版本点了「不再提示」；版本更新后标识变化，提示会重新弹出 */
    private static final String KEY_START_MESSAGE_SHOWN_VERSION = "start_message_shown_version";

    /** 启动提示用的版本标识：versionName + versionCode，用于判断是否为新版本/新安装 */
    private String startMessageVersionTag() {
        return BuildConfig.VERSION_NAME + "(" + BuildConfig.VERSION_CODE + ")";
    }

    private static final String LATEST_RELEASE_API = "https://api.github.com/repos/Dragon813/Sesame-GR/releases/latest";

    private static final String GITHUB_RELEASE_DOWNLOAD_BASE = "https://github.com/Dragon813/Sesame-GR/releases/download/";

    private static final int GITHUB_BUILD_UNKNOWN = 0;

    private static final int GITHUB_BUILD_YES = 1;

    private static final int GITHUB_BUILD_NO = 2;

    private Handler viewHandler;

    private static final int STATUS_PING_MAX = 3;

    private static final long STATUS_PING_INTERVAL_MS = 2000L;

    private int statusPingCount = 0;

    private boolean statusConfirmed = false;

    // 当前标题显示的状态, 检测到更新后按原状态刷新, 避免把"已关闭"误刷回"已加载"
    private RunType displayedRunType = RunType.PACKAGE;

    // 模块状态探测: 最多3次(间隔2秒), 6秒内都没有回包才显示"已关闭", 避免偶发漏包被误判
    private final Runnable statusPingRunner = new Runnable() {
        @Override
        public void run() {
            if (statusConfirmed || isFinishing()) {
                return;
            }
            if (statusPingCount >= STATUS_PING_MAX) {
                updateSubTitle(RunType.DISABLE);
                return;
            }
            statusPingCount++;
            sendStatusPing();
            viewHandler.postDelayed(this, STATUS_PING_INTERVAL_MS);
        }
    };

    private String[] userNameArray = {"默认"};

    private UserEntity[] userEntityArray = {null};

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        // 释放 APK 内置使用说明到支付宝侧 sesame 根目录(与 log 平级), 固定文件名 使用说明.md 并清理历史版本文件
        try {
            FileUtil.releaseUserGuide(getAssets().open(FileUtil.USER_GUIDE_ASSET_NAME));
        } catch (Throwable ignored) {
        }
        tvStatistics = findViewById(R.id.tv_statistics);
        baseStatisticsTextSize = tvStatistics.getTextSize();
        tvGithubBuild = findViewById(R.id.tv_github_build);
        ViewAppInfo.checkRunType();
        // 未确认前显示"已加载", 避免探测期间闪现"已关闭", 超时后才降级
        updateSubTitle(RunType.DISABLE == ViewAppInfo.getRunType() ? RunType.PACKAGE : ViewAppInfo.getRunType());
        viewHandler = new Handler(Looper.getMainLooper());
        BroadcastReceiver broadcastReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                Log.i("view broadcast action:" + action + " intent:" + intent);
                if (action != null) {
                    switch (action) {
                        case "io.github.Dragon813.sesame.status":
                            // 收到回包即确认模块已加载, 之后本次运行不再降级为"已关闭"
                            statusConfirmed = true;
                            if (RunType.DISABLE == ViewAppInfo.getRunType()) {
                                updateSubTitle(RunType.PACKAGE);
                            }
                            viewHandler.removeCallbacks(statusPingRunner);
                            if (isClick) {
                                ToastUtil.show(context, "芝麻粒加载状态正常");
                                isClick = false;
                            }
                            break;
                        case "io.github.Dragon813.sesame.update":
                            Statistics.load();
                            setStatisticsText();
                            break;
                    }
                }
            }
        };
        IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction("io.github.Dragon813.sesame.status");
        intentFilter.addAction("io.github.Dragon813.sesame.update");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(broadcastReceiver, intentFilter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(broadcastReceiver, intentFilter);
        }
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String shownVersion = prefs.getString(KEY_START_MESSAGE_SHOWN_VERSION, "");
        final String versionTag = startMessageVersionTag();
        // 仅当当前版本已点过「不再提示」时跳过；版本更新或重新安装后重新弹出
        if (!versionTag.equals(shownVersion)) {
            AlertDialog.Builder builder = new AlertDialog.Builder(this);
            builder.setTitle(R.string.tips);
            // 启动提示（含更新日志）内容较大，放在 res/raw/start_message.txt，避免 strings.xml 超大字符串触发 STRING_TOO_LARGE
            builder.setMessage(readRawText(R.raw.start_message));
            builder.setNegativeButton(R.string.btn_no_remind, (dialog, which) -> {
                prefs.edit().putString(KEY_START_MESSAGE_SHOWN_VERSION, versionTag).apply();
                dialog.dismiss();
            });
            builder.setPositiveButton(R.string.btn_understood, (dialog, which) -> dialog.dismiss());
            AlertDialog alertDialog = builder.create();
            alertDialog.show();
            Button negativeButton = alertDialog.getButton(DialogInterface.BUTTON_NEGATIVE);
            if (negativeButton != null) {
                negativeButton.setTextColor(ContextCompat.getColor(this, R.color.button));
            }
            Button positiveButton = alertDialog.getButton(DialogInterface.BUTTON_POSITIVE);
            if (positiveButton != null) {
                positiveButton.setTextColor(ContextCompat.getColor(this, R.color.button));
            }
        }
        prewarmWebView();
        checkUpdate();
        refreshGithubBuildBadge();
    }

    /** 设置统计文本，并统一缩小字号保证最长一行也不换行 */
    private void setStatisticsText() {
        tvStatistics.setText(Statistics.getText(this));
        tvStatistics.post(this::fitStatisticsText);
    }

    /** 按当前可用宽度二分查找能让所有行都不换行的最大字号，统一应用到统计文本 */
    private void fitStatisticsText() {
        if (tvStatistics == null || baseStatisticsTextSize <= 0f) {
            return;
        }
        CharSequence text = tvStatistics.getText();
        View parent = (View) tvStatistics.getParent();
        if (text == null || parent == null) {
            return;
        }
        int availableWidth = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight()
                - tvStatistics.getPaddingLeft() - tvStatistics.getPaddingRight();
        if (availableWidth <= 0) {
            return;
        }
        String[] lines = text.toString().split("\n");
        Paint paint = tvStatistics.getPaint();
        // 默认保持现有字号，只有放不下时才缩小，绝不放大
        paint.setTextSize(baseStatisticsTextSize);
        float maxWidth = 0f;
        for (String line : lines) {
            maxWidth = Math.max(maxWidth, paint.measureText(line));
        }
        if (maxWidth <= availableWidth) {
            if (tvStatistics.getTextSize() != baseStatisticsTextSize) {
                tvStatistics.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseStatisticsTextSize);
            }
            return;
        }
        float low = baseStatisticsTextSize * 0.5f;
        float high = baseStatisticsTextSize;
        for (int i = 0; i < 20; i++) {
            float mid = (low + high) / 2f;
            paint.setTextSize(mid);
            maxWidth = 0f;
            for (String line : lines) {
                maxWidth = Math.max(maxWidth, paint.measureText(line));
            }
            if (maxWidth <= availableWidth) {
                low = mid;
            }
            else {
                high = mid;
            }
        }
        tvStatistics.setTextSize(TypedValue.COMPLEX_UNIT_PX, low);
    }

    /** 读取 res/raw 下的文本资源，用于加载较大的启动提示/更新日志，避免 strings.xml 触发 STRING_TOO_LARGE */
    private String readRawText(int resId) {
        try (java.io.InputStream is = getResources().openRawResource(resId);
             java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(is, java.nio.charset.StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            boolean first = true;
            while ((line = reader.readLine()) != null) {
                if (!first) sb.append('\n');
                sb.append(line);
                first = false;
            }
            return sb.toString();
        }
        catch (Throwable t) {
            Log.printStackTrace(t);
            return getString(R.string.start_message);
        }
    }

    /* 新UI设置在WebView中: 首次创建需初始化Chromium内核(耗时数百毫秒), 趁主界面空闲提前触发, 进程内后续WebView(含旧UI切新UI)即省去冷启动 */
    private void prewarmWebView() {
        if (!AppConfig.INSTANCE.getNewUI()) {
            return;
        }
        viewHandler.postDelayed(() -> {
            try {
                new WebView(this).destroy();
            } catch (Throwable ignored) {
                //系统WebView不可用/更新中时放弃预热, 不影响正常打开
            }
        }, 1000);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        if (!hasPermissions) {
            if (!hasFocus) {
                isBackground = true;
                return;
            }
            isBackground = false;
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (isBackground) {
                        return;
                    }
                    hasPermissions = PermissionUtil.checkOrRequestFilePermissions(MainActivity.this);
                    if (hasPermissions) {
                        onResume();
                        return;
                    }
                    Toast.makeText(MainActivity.this, "未获取文件读写权限", Toast.LENGTH_SHORT).show();
                    handler.postDelayed(this, 2000);
                }
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (hasPermissions) {
            if (!statusConfirmed && RunType.DISABLE == ViewAppInfo.getRunType()) {
                viewHandler.removeCallbacks(statusPingRunner);
                statusPingCount = 0;
                viewHandler.post(statusPingRunner);
            }
            try {
                List<String> userNameList = new ArrayList<>();
                List<UserEntity> userEntityList = new ArrayList<>();
                File[] configFiles = FileUtil.CONFIG_DIRECTORY_FILE.listFiles();
                if (configFiles != null) {
                    for (File configDir : configFiles) {
                        if (configDir.isDirectory()) {
                            String userId = configDir.getName();
                            UserIdMap.loadSelf(userId);
                            UserEntity userEntity = UserIdMap.get(userId);
                            String userName;
                            if (userEntity == null) {
                                userName = userId;
                            } else {
                                userName = userEntity.getShowName() + ": " + userEntity.getAccount();
                            }
                            userNameList.add(userName);
                            userEntityList.add(userEntity);
                        }
                    }
                }
                userNameList.add(0, "默认");
                userEntityList.add(0, null);
                userNameArray = userNameList.toArray(new String[0]);
                userEntityArray = userEntityList.toArray(new UserEntity[0]);
            } catch (Exception e) {
                userNameArray = new String[]{"默认"};
                userEntityArray = new UserEntity[]{null};
                Log.printStackTrace(e);
            }
            try {
                Statistics.load();
                Statistics.updateDay(Calendar.getInstance());
                setStatisticsText();
            } catch (Exception e) {
                Log.printStackTrace(e);
            }
        }
    }

    @SuppressLint("NonConstantResourceId")
    public void onClick(View v) {
        if (v.getId() == R.id.btn_test) {
            isClick = true;
            sendStatusPing();
            return;
        }

        String data = "file://";
        boolean autoScroll = false;
        if (v.getId() == R.id.btn_forest_log) {
            data += FileUtil.getForestLogFile().getAbsolutePath();
            autoScroll = true;
        } else if (v.getId() == R.id.btn_farm_log) {
            data += FileUtil.getFarmLogFile().getAbsolutePath();
            autoScroll = true;
        } else if (v.getId() == R.id.btn_other_log) {
            data += FileUtil.getOtherLogFile().getAbsolutePath();
            autoScroll = true;
        } else if (v.getId() == R.id.btn_info_log) {
            data += DdWater.getLogFile().getAbsolutePath();
            autoScroll = true;
        } else if (v.getId() == R.id.btn_friend_watch) {
            selectDdSettingUid();
            return;
        } else if (v.getId() == R.id.btn_settings) {
            selectSettingUid();
            return;
        } else if (v.getId() == R.id.tv_user_guide) {
            startActivity(new Intent(this, UserGuideActivity.class));
            return;
        }
        Intent it = new Intent(this, HtmlViewerActivity.class);
        it.setData(Uri.parse(data));
        if (autoScroll) {
            it.putExtra("autoScrollToBottom", true);
        }
        startActivity(it);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        int state = getPackageManager().getComponentEnabledSetting(new ComponentName(this, getClass().getCanonicalName() + "Alias"));
        menu.add(0, 1, 1, R.string.view_record_file);
        menu.add(0, 2, 2, R.string.view_debug_file);
        menu.add(0, 3, 3, R.string.extensions);
        // 原主界面“好友统计”“信息记录”迁入三点菜单, 紧随“扩展功能”
        menu.add(0, 15, 4, R.string.friend_watch);
        menu.add(0, 16, 5, R.string.info_log);
        menu.add(0, 13, 6, R.string.new_version_download);
        menu.add(0, 14, 7, R.string.update_content);
        menu.add(0, 8, 8, R.string.export_the_statistic_file);
        menu.add(0, 9, 9, R.string.import_the_statistic_file);
        menu.add(0, 4, 10, R.string.view_error_log_file);
        menu.add(0, 5, 11, R.string.export_error_log_file);
        menu.add(0, 6, 12, R.string.view_runtime_log_file);
        menu.add(0, 7, 13, R.string.export_runtime_log_file);
        menu.add(0, 10, 14, R.string.hide_the_application_icon).setCheckable(true).setChecked(state > PackageManager.COMPONENT_ENABLED_STATE_ENABLED);
        menu.add(0, 11, 15, R.string.language_simplified_chinese).setCheckable(true).setChecked(AppConfig.INSTANCE.getLanguageSimplifiedChinese());
        menu.add(0, 12, 16, R.string.settings);
        return super.onCreateOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case 1:
                String recordData = "file://";
                recordData += FileUtil.getRecordLogFile().getAbsolutePath();
                Intent recordIt = new Intent(this, HtmlViewerActivity.class);
                recordIt.setData(Uri.parse(recordData));
                recordIt.putExtra("canClear", true);
                recordIt.putExtra("autoScrollToBottom", true);
                startActivity(recordIt);
                break;
            case 2:
                String debugData = "file://";
                debugData += FileUtil.getDebugLogFile().getAbsolutePath();
                Intent debugIt = new Intent(this, HtmlViewerActivity.class);
                debugIt.setData(Uri.parse(debugData));
                debugIt.putExtra("canClear", true);
                startActivity(debugIt);
                break;
            case 3:
                Intent extend = new Intent(this, ExtensionsActivity.class);
                startActivity(extend);
                break;
            case 4:

                String errorData = "file://";
                errorData += FileUtil.getErrorLogFile().getAbsolutePath();
                Intent errorIt = new Intent(this, HtmlViewerActivity.class);
                errorIt.putExtra("nextLine", false);
                errorIt.putExtra("canClear", true);
                errorIt.setData(Uri.parse(errorData));
                startActivity(errorIt);
                break;

            case 5:
                File errorLogFile = FileUtil.exportFile(FileUtil.getErrorLogFile());
                if (errorLogFile != null) {
                    ToastUtil.show(this, "文件已导出到: " + errorLogFile.getPath());
                }
                break;

            case 6:
                String allData = "file://";
                allData += FileUtil.getRuntimeLogFile().getAbsolutePath();
                Intent allIt = new Intent(this, HtmlViewerActivity.class);
                allIt.putExtra("nextLine", false);
                allIt.putExtra("canClear", true);
                allIt.setData(Uri.parse(allData));
                startActivity(allIt);
                break;

            case 7:
                File allLogFile = FileUtil.exportFile(FileUtil.getRuntimeLogFile());
                if (allLogFile != null) {
                    ToastUtil.show(this, "文件已导出到: " + allLogFile.getPath());
                }
                break;

            case 8:
                File statisticsFile = FileUtil.exportFile(FileUtil.getStatisticsFile());
                if (statisticsFile != null) {
                    ToastUtil.show(this, "文件已导出到: " + statisticsFile.getPath());
                }
                break;

            case 9:
                if (FileUtil.copyTo(FileUtil.getExportedStatisticsFile(), FileUtil.getStatisticsFile())) {
                    setStatisticsText();
                    ToastUtil.show(this, "导入成功！");
                }
                break;

            case 10:
                int state = item.isChecked() ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
                getPackageManager().setComponentEnabledSetting(new ComponentName(this, getClass().getCanonicalName() + "Alias"), state, PackageManager.DONT_KILL_APP);
                item.setChecked(!item.isChecked());
                break;

            case 11:
                AppConfig appConfig = AppConfig.INSTANCE;
                appConfig.setLanguageSimplifiedChinese(!appConfig.getLanguageSimplifiedChinese());
                if (AppConfig.save()) {
                    item.setChecked(!item.isChecked());
                    LanguageUtil.setLocal(this);
                    recreate();
                }
                break;

            case 12:
                selectSettingUid();
                break;

            case 13:
                // 新版下载：打开最新版本 Assets 中 Normal 签名包的下载地址
                if (latestApkUrl != null) {
                    openDownloadUrl(latestApkUrl);
                } else if (latestReleaseUrl != null) {
                    openUrl(latestReleaseUrl);
                } else {
                    openUrl("https://github.com/Dragon813/Sesame-GR/releases/latest");
                }
                break;

            case 14:
                // 更新内容：打开最新版本 Release 页面
                openUrl(latestReleaseUrl != null ? latestReleaseUrl : "https://github.com/Dragon813/Sesame-GR/releases/latest");
                break;

            case 15:
                // 好友统计(原主界面入口)
                selectFriendWatchUid();
                break;

            case 16:
                // 信息记录(原主界面入口)
                String infoData = "file://" + FileUtil.getInfoLogFile().getAbsolutePath();
                Intent infoIt = new Intent(this, HtmlViewerActivity.class);
                infoIt.setData(Uri.parse(infoData));
                infoIt.putExtra("canClear", true);
                infoIt.putExtra("autoScrollToBottom", true);
                startActivity(infoIt);
                break;
        }
        return super.onOptionsItemSelected(item);
    }

    private void selectSettingUid() {
        AtomicBoolean selected = new AtomicBoolean(false);
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("请选择配置");
        builder.setItems(userNameArray, (dialog, which) -> {
            selected.set(true);
            dialog.dismiss();
            goSettingActivity(which);
        });
        builder.setOnDismissListener(dialog -> selected.set(true));
        builder.setPositiveButton("返回", (dialog, which) -> dialog.dismiss());
        AlertDialog alertDialog = builder.create();
        alertDialog.show();
        // 在 AlertDialog 显示之后获取返回按钮并设置颜色
        Button positiveButton = alertDialog.getButton(DialogInterface.BUTTON_POSITIVE);
        if (positiveButton != null) {
            positiveButton.setTextColor(ContextCompat.getColor(this, R.color.button));
        }
        int length = userNameArray.length;
        if (length > 0 && length < 3) {
            new Thread(() -> {
                TimeUtil.sleep(800);
                if (!selected.get()) {
                    alertDialog.dismiss();
                    goSettingActivity(length - 1);
                }
            }).start();
        }
    }

    private void goSettingActivity(int index) {
        UserEntity userEntity = userEntityArray[index];
        boolean isNewUI = AppConfig.INSTANCE.getNewUI() && !"TEST".equals(ViewAppInfo.getAppVersion());
        Intent intent = new Intent(this, isNewUI ? NewSettingsActivity.class : SettingsActivity.class);
        if (userEntity != null) {
            intent.putExtra("userId", userEntity.getUserId());
            intent.putExtra("userName", userEntity.getShowName());
        } else {
            intent.putExtra("userName", userNameArray[index]);
        }
        startActivity(intent);
    }

    /**
     * 贴贴浇水: 列表只展示钉钉账号(昵称+uid), 不再显示支付宝账号的邮箱/手机号。
     * “默认”沿用全局默认配置; 其余项对应已存在的钉钉配置文件。
     */
    private void selectDdSettingUid() {
        JSONObject account = DdAccount.load();
        final long currentUid = account.optLong("uid", 0L);
        final String currentNick = account.optString("nick", "");
        Map<String, DdConfigV2> profiles = DdConfigV2.listProfiles();

        final List<String> ids = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        ids.add(null);
        labels.add("默认");
        // 账号配置统一按钉钉uid建目录, 与钉钉进程读取的是同一份, 不迁移旧命名目录
        if (currentUid > 0L) {
            ids.add(String.valueOf(currentUid));
            labels.add(ddAccountLabel(currentNick, currentUid));
        }
        for (Map.Entry<String, DdConfigV2> entry : profiles.entrySet()) {
            DdConfigV2 profile = entry.getValue();
            // 只展示带钉钉 uid 的账号配置: 目录键就是 uid, 历史无账号标识的目录不再展示,
            // 也不用会话 userId 当账号键打开
            if (profile == null || profile.getAccountUid() <= 0L) {
                continue;
            }
            long uid = profile.getAccountUid();
            if (uid == currentUid) {
                continue;
            }
            String key = String.valueOf(uid);
            if (ids.contains(key)) {
                continue;
            }
            ids.add(key);
            labels.add("钉钉账号 " + uid);
        }
        final String[] items = labels.toArray(new String[0]);

        AtomicBoolean selected = new AtomicBoolean(false);
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("请选择钉钉配置");
        builder.setItems(items, (dialog, which) -> {
            selected.set(true);
            dialog.dismiss();
            goDdSettingActivity(ids.get(which), items[which]);
        });
        builder.setOnDismissListener(dialog -> selected.set(true));
        builder.setPositiveButton("返回", (dialog, which) -> dialog.dismiss());
        AlertDialog alertDialog = builder.create();
        alertDialog.show();
        Button positiveButton = alertDialog.getButton(DialogInterface.BUTTON_POSITIVE);
        if (positiveButton != null) {
            positiveButton.setTextColor(ContextCompat.getColor(this, R.color.button));
        }
        int length = items.length;
        if (length > 0 && length < 3) {
            new Thread(() -> {
                TimeUtil.sleep(800);
                if (!selected.get()) {
                    runOnUiThread(() -> {
                        if (!selected.get()) {
                            alertDialog.dismiss();
                            goDdSettingActivity(ids.get(length - 1), items[length - 1]);
                        }
                    });
                }
            }).start();
        }
    }

    private String ddAccountLabel(String nick, long uid) {
        if (nick != null && !nick.isEmpty()) {
            return nick + "(" + uid + ")";
        }
        return "钉钉账号 " + uid;
    }

    private void goDdSettingActivity(String userId, String userName) {
        Intent intent = new Intent(this, DdSettingsActivity.class);
        if (userId != null && !userId.isEmpty()) {
            intent.putExtra("userId", userId);
        }
        if (userName != null) {
            intent.putExtra("userName", userName);
        }
        startActivity(intent);
    }

    /**
     * 好友统计: 先选择账号(数据按账号分目录存储), 再展示该账号统计列表
     */
    private void selectFriendWatchUid() {
        //跳过index=0的"默认"占位项, 仅列出真实账号
        int realCount = userEntityArray.length - 1;
        if (realCount <= 0) {
            ToastUtil.show(this, "暂无账号数据");
            return;
        }
        String[] accountNames = new String[realCount];
        for (int i = 0; i < realCount; i++) {
            accountNames[i] = userNameArray[i + 1];
        }
        AtomicBoolean selected = new AtomicBoolean(false);
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle(R.string.friend_watch);
        builder.setItems(accountNames, (dialog, which) -> {
            selected.set(true);
            dialog.dismiss();
            showFriendWatch(which);
        });
        builder.setOnDismissListener(dialog -> selected.set(true));
        builder.setPositiveButton(R.string.cancel, null);
        AlertDialog alertDialog = builder.create();
        alertDialog.show();
        // 与设置一致: 仅1个真实账号时延时自动选择(设置列表含"默认"占位项, 好友统计无)
        if (realCount == 1) {
            new Thread(() -> {
                TimeUtil.sleep(800);
                if (!selected.get()) {
                    // 对话框操作须切回主线程, 否则子线程创建Dialog会闪退
                    runOnUiThread(() -> {
                        if (!selected.get()) {
                            alertDialog.dismiss();
                            showFriendWatch(realCount - 1);
                        }
                    });
                }
            }).start();
        }
    }

    /**
     * 好友统计: 展示指定账号(相对真实账号列表的下标)的统计列表
     */
    private void showFriendWatch(int index) {
        UserEntity userEntity = userEntityArray[index + 1];
        String userId = userEntity.getUserId();
        String title = getString(R.string.friend_watch) + "-" + userEntity.getShowName();
        ListDialog.show(this, title, FriendWatch.getList(userId), SelectModelFieldFunc.newMapInstance(), false, ListDialog.ListType.SHOW);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (viewHandler != null) {
            viewHandler.removeCallbacks(statusPingRunner);
        }
    }

    // 定向发送状态探测, 避免隐式广播被拦截或延迟
    private void sendStatusPing() {
        try {
            Intent intent = new Intent("com.eg.android.AlipayGphone.sesame.status");
            intent.setPackage("com.eg.android.AlipayGphone");
            sendBroadcast(intent);
        } catch (Throwable th) {
            Log.error("view sendBroadcast status err:");
            Log.printStackTrace(th);
        }
    }

    private void updateSubTitle(RunType runType) {
        displayedRunType = runType;
        String suffix = ViewAppInfo.isHasUpdate() ? ViewAppInfo.UPDATE_SUFFIX : "";
        switch (runType) {
            case DISABLE:
                setBaseTitle(ViewAppInfo.getAppTitle() + suffix + "【" + getString(R.string.disable) + "】");
                setBaseTitleTextColor(ContextCompat.getColor(this, R.color.textColorDisable));
                break;
            case MODEL:
                setBaseTitle(ViewAppInfo.getAppTitle() + suffix + "【" + getString(R.string.activated) + "】");
                setBaseTitleTextColor(ContextCompat.getColor(this, R.color.textColorPrimary));
                break;
            case PACKAGE:
                setBaseTitle(ViewAppInfo.getAppTitle() + suffix + "【" + getString(R.string.loading) + "】");
                setBaseTitleTextColor(ContextCompat.getColor(this, R.color.textColorPrimary));
                break;
        }
    }

    private void openUrl(String url) {
        Intent intent = new Intent(this, HtmlViewerActivity.class);
        intent.setData(Uri.parse(url));
        startActivity(intent);
    }

    // APK 下载地址交给系统浏览器处理, 避免 WebView 无法下载
    private void openDownloadUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            openUrl(url);
        }
    }

    // 从 Release 的 Assets 中取 Normal 版本签名包, 如 Sesame-Normal-v2.0.2.2-signed.apk
    private static String findNormalApkUrl(JSONArray assets) {
        if (assets == null) {
            return null;
        }
        String fallback = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) {
                continue;
            }
            String name = asset.optString("name", "");
            String downloadUrl = asset.optString("browser_download_url", "");
            if (downloadUrl.isEmpty() || !name.endsWith(".apk")) {
                continue;
            }
            if (name.startsWith("Sesame-Normal-") && name.endsWith("-signed.apk")) {
                return downloadUrl;
            }
            if (fallback == null && name.contains("Normal")) {
                fallback = downloadUrl;
            }
        }
        return fallback;
    }

    /**
     * 检查 GitHub 最新版本: 发布版按版本号比较, 自己编译的版本(版本号为构建时间 MMddHHmm)按发布时间比较
     */
    private void checkUpdate() {
        final String currentVersion = ViewAppInfo.getAppVersion();
        if (currentVersion == null || currentVersion.isEmpty()) {
            return;
        }
        new Thread(() -> {
            try {
                String json = httpGet(LATEST_RELEASE_API);
                if (json == null) {
                    return;
                }
                JSONObject release = new JSONObject(json);
                String tag = release.optString("tag_name", "");
                if (tag.isEmpty()) {
                    return;
                }
                String latestVersion = tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
                String url = release.optString("html_url", "");
                latestReleaseUrl = url.isEmpty() ? "https://github.com/Dragon813/Sesame-GR/releases/tag/" + tag : url;
                latestApkUrl = findNormalApkUrl(release.optJSONArray("assets"));
                // 按当前模块类型（Normal/Compatible）下载最新版本对应的 sha256 校验文件（已存在则跳过）
                downloadGithubBuildChecksums(tag);
                if (!isUpdateAvailable(currentVersion, latestVersion, release.optString("published_at", ""))) {
                    return;
                }
                ViewAppInfo.setHasUpdate(true);
                runOnUiThread(() -> {
                    if (isFinishing()) {
                        return;
                    }
                    updateSubTitle(displayedRunType);
                });
            } catch (Throwable t) {
                Log.error("check update failed: " + t.getMessage());
            }
        }, "check-update").start();
    }

    private static boolean isUpdateAvailable(String currentVersion, String latestVersion, String publishedAt) {
        // 自己编译的版本号为构建时间(MMddHHmm), 与最新版本的发布时间比较
        if (currentVersion.matches("\\d{8}")) {
            return isReleaseNewerThanBuildTime(currentVersion, publishedAt);
        }
        String current = currentVersion.startsWith("v") || currentVersion.startsWith("V") ? currentVersion.substring(1) : currentVersion;
        if (!current.matches("\\d+(\\.\\d+)*") || !latestVersion.matches("\\d+(\\.\\d+)*")) {
            return false;
        }
        return compareVersions(latestVersion, current) > 0;
    }

    private static int compareVersions(String version1, String version2) {
        String[] parts1 = version1.split("\\.");
        String[] parts2 = version2.split("\\.");
        int length = Math.max(parts1.length, parts2.length);
        for (int i = 0; i < length; i++) {
            int v1 = i < parts1.length ? Integer.parseInt(parts1[i]) : 0;
            int v2 = i < parts2.length ? Integer.parseInt(parts2[i]) : 0;
            if (v1 != v2) {
                return v1 > v2 ? 1 : -1;
            }
        }
        return 0;
    }

    private static boolean isReleaseNewerThanBuildTime(String buildTime, String publishedAt) {
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date publishDate = format.parse(publishedAt);
            if (publishDate == null) {
                return false;
            }
            TimeZone timeZone = TimeZone.getTimeZone("Asia/Shanghai");
            Calendar publishCalendar = Calendar.getInstance(timeZone);
            publishCalendar.setTime(publishDate);
            Calendar buildCalendar = parseBuildConfigTime(timeZone);
            if (buildCalendar == null) {
                // BuildConfig.BUILD_TIME 不可用时, 退回用版本号中的月日时分, 并以最新版本发布年份为准
                int month = Integer.parseInt(buildTime.substring(0, 2));
                int day = Integer.parseInt(buildTime.substring(2, 4));
                int hour = Integer.parseInt(buildTime.substring(4, 6));
                int minute = Integer.parseInt(buildTime.substring(6, 8));
                buildCalendar = Calendar.getInstance(timeZone);
                buildCalendar.set(publishCalendar.get(Calendar.YEAR), month - 1, day, hour, minute, 0);
                buildCalendar.set(Calendar.MILLISECOND, 0);
            }
            return buildCalendar.before(publishCalendar);
        } catch (Throwable t) {
            return false;
        }
    }

    // 自己编译的版本号只有月日时分, 年份取自构建时写入的 BuildConfig.BUILD_TIME(含年份)
    private static Calendar parseBuildConfigTime(TimeZone timeZone) {
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
            format.setTimeZone(timeZone);
            Date buildDate = format.parse(BuildConfig.BUILD_TIME);
            if (buildDate == null) {
                return null;
            }
            Calendar buildCalendar = Calendar.getInstance(timeZone);
            buildCalendar.setTime(buildDate);
            return buildCalendar;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 当前安装版本对应的 GitHub release tag（如 v2.0.4）。
     * 自己编译的版本号是 8 位构建时间（MMddHHmm），没有对应的发布资产，返回 null。
     */
    private static String currentVersionTag() {
        String version = ViewAppInfo.getAppVersion();
        if (version == null) {
            return null;
        }
        version = version.trim();
        if (version.isEmpty() || version.matches("\\d{8}") || !version.matches("[vV]?\\d+(\\.\\d+)*")) {
            return null;
        }
        return version.startsWith("v") || version.startsWith("V") ? version : "v" + version;
    }

    /**
     * 与 GitHub Release 资产同名的校验文件名，例如 Sesame-Normal-v2.0.4-signed.apk.sha256.txt
     */
    private static String checksumFileName(String flavor, String tag) {
        return "Sesame-" + flavor + "-" + tag + "-signed.apk.sha256.txt";
    }

    /**
     * 检查更新流程中，按当前模块类型（BuildConfig.APP_TYPE 为 Normal 或 Compatible）
     * 下载 GitHub 最新版本对应的 sha256 文本到 Verified 目录。
     * 本地已存在且非空的文件直接跳过，避免重复下载。
     */
    private void downloadGithubBuildChecksums(String latestTag) {
        if (latestTag == null || latestTag.isEmpty()) {
            return;
        }
        // 当前安装的是 Normal 还是 Compatible，只下载对应类型的最新版本校验文件
        String flavor = BuildConfig.APP_TYPE;
        String fileName = checksumFileName(flavor, latestTag);
        File file = new File(FileUtil.getVerifiedDirectoryFile(), fileName);
        if (!file.exists() || file.length() == 0) {
            downloadChecksum(flavor, latestTag, file);
        }
        refreshGithubBuildBadge();
    }

    /**
     * 校验当前版本时优先使用本地校验文件；本地没有时，按当前版本 tag
     * 到对应 Release 资产/页面里补取，成功后再做本地对比。
     */
    private File ensureChecksumFile(String flavor, String tag) {
        File file = new File(FileUtil.getVerifiedDirectoryFile(), checksumFileName(flavor, tag));
        if (file.exists() && file.length() > 0) {
            return file;
        }
        return downloadChecksum(flavor, tag, file) ? file : null;
    }

    private boolean downloadChecksum(String flavor, String tag, File file) {
        String fileName = checksumFileName(flavor, tag);
        // 1) 直接取该版本 Release 下的同名资产
        if (saveChecksum(GITHUB_RELEASE_DOWNLOAD_BASE + tag + "/" + fileName, file)) {
            return true;
        }
        // 2) 直接资产不存在(或命名有差异)时，到该版本 Release 页面/API 里找资产地址
        String assetUrl = findChecksumAssetUrl(tag, fileName);
        if (assetUrl != null && saveChecksum(assetUrl, file)) {
            return true;
        }
        Log.error("download checksum failed: " + fileName);
        return false;
    }

    private boolean saveChecksum(String url, File file) {
        try {
            String content = httpGet(url);
            if (content == null) {
                return false;
            }
            content = content.trim();
            // 只接受合法的 sha256，防止把错误页面等内容写进校验文件
            if (!content.matches("[0-9a-fA-F]{64}")) {
                return false;
            }
            FileUtil.write2File(content.toLowerCase(Locale.US), file);
            return true;
        } catch (Throwable t) {
            Log.error("download checksum failed: " + url + " " + t.getMessage());
            return false;
        }
    }

    /**
     * 从当前版本对应的 Release API/页面里定位校验资产，兼容资产命名微调。
     */
    private static String findChecksumAssetUrl(String tag, String fileName) {
        try {
            String json = httpGet("https://api.github.com/repos/Dragon813/Sesame-GR/releases/tags/" + tag);
            if (json != null) {
                JSONArray assets = new JSONObject(json).optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.optJSONObject(i);
                        if (asset != null && fileName.equals(asset.optString("name"))) {
                            String url = asset.optString("browser_download_url");
                            if (!url.isEmpty()) {
                                return url;
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            String page = httpGet("https://github.com/Dragon813/Sesame-GR/releases/tag/" + tag);
            if (page != null) {
                String path = "/Dragon813/Sesame-GR/releases/download/" + tag + "/" + fileName;
                if (page.contains(path)) {
                    return "https://github.com" + path;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 主界面显示 GitHub 开源编译版校验结果：
     * 优先读取 Verified 目录中当前版本对应的 sha256；本地没有时按当前版本 Release 补取。
     * 本地 APK 的 sha256 与期望值一致→是，不一致→否，取不到→未知。
     */
    private void refreshGithubBuildBadge() {
        if (tvGithubBuild == null) {
            return;
        }
        new Thread(() -> {
            final int state = checkGithubBuildState();
            runOnUiThread(() -> {
                if (isFinishing() || tvGithubBuild == null) {
                    return;
                }
                switch (state) {
                    case GITHUB_BUILD_YES:
                        tvGithubBuild.setText(R.string.github_build_yes);
                        tvGithubBuild.setTextColor(ContextCompat.getColor(this, R.color.github_build_yes));
                        break;
                    case GITHUB_BUILD_NO:
                        tvGithubBuild.setText(R.string.github_build_no);
                        tvGithubBuild.setTextColor(ContextCompat.getColor(this, R.color.github_build_no));
                        break;
                    default:
                        tvGithubBuild.setText(R.string.github_build_unknown);
                        tvGithubBuild.setTextColor(ContextCompat.getColor(this, R.color.github_build_unknown));
                        break;
                }
            });
        }, "verify-github-build").start();
    }

    private int checkGithubBuildState() {
        try {
            String tag = currentVersionTag();
            if (tag == null) {
                return GITHUB_BUILD_UNKNOWN;
            }
            // 优先本地校验文件；没有则按当前版本 tag 到对应 Release 补取
            File file = ensureChecksumFile(BuildConfig.APP_TYPE, tag);
            if (file == null) {
                return GITHUB_BUILD_UNKNOWN;
            }
            String localHash = sha256(new File(getPackageCodePath()));
            if (localHash == null) {
                return GITHUB_BUILD_UNKNOWN;
            }
            String expected = FileUtil.readFromFile(file).trim().toLowerCase(Locale.US);
            return expected.equals(localHash) ? GITHUB_BUILD_YES : GITHUB_BUILD_NO;
        } catch (Throwable t) {
            Log.printStackTrace(t);
            return GITHUB_BUILD_UNKNOWN;
        }
    }

    /** 计算文件 sha256（小写十六进制） */
    private static String sha256(File file) {
        FileInputStream in = null;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            in = new FileInputStream(file);
            byte[] buffer = new byte[8192];
            int length;
            while ((length = in.read(buffer)) != -1) {
                digest.update(buffer, 0, length);
            }
            StringBuilder builder = new StringBuilder(64);
            for (byte b : digest.digest()) {
                builder.append(String.format(Locale.US, "%02x", b));
            }
            return builder.toString();
        } catch (Throwable t) {
            Log.printStackTrace(t);
            return null;
        } finally {
            FileUtil.close(in);
        }
    }

    private static String httpGet(String urlString) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(urlString).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "Sesame-GR-Android");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }
            StringBuilder builder = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    builder.append(line);
                }
            }
            return builder.toString();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

}
