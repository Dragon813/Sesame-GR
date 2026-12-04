package io.github.Dragon813.sesame.ui;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.Dragon813.sesame.BuildConfig;
import io.github.Dragon813.sesame.R;
import io.github.Dragon813.sesame.data.AppConfig;
import io.github.Dragon813.sesame.data.RunType;
import io.github.Dragon813.sesame.data.ViewAppInfo;
import io.github.Dragon813.sesame.data.modelFieldExt.common.SelectModelFieldFunc;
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
import io.github.Dragon813.sesame.ui.home.HomeAccountStatistics;

public class MainActivity extends BaseActivity {

    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean hasPermissions = false;

    private boolean isBackground = false;

    private boolean isClick = false;

    private TextView tvStatistics;

    // 记账面板(移植自 GR 第三方版): 依赖 activity_main 中的 home_orchard_statistics include
    private HomeAccountStatistics accountStatistics;

    private volatile String latestReleaseUrl;

    private volatile String latestApkUrl;

    private static final String LATEST_RELEASE_API = "https://api.github.com/repos/Dragon813/Sesame-GR/releases/latest";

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
        tvStatistics = findViewById(R.id.tv_statistics);
        accountStatistics = new HomeAccountStatistics(this);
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
                            tvStatistics.setText(Statistics.getText(MainActivity.this));
                            if (hasPermissions) {
                                accountStatistics.refresh();
                            }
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
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle(R.string.tips);
        builder.setMessage(R.string.start_message);
        builder.setPositiveButton(R.string.btn_understood, (dialog, which) -> dialog.dismiss());
        AlertDialog alertDialog = builder.create();
        alertDialog.show();
        Button positiveButton = alertDialog.getButton(DialogInterface.BUTTON_POSITIVE);
        if (positiveButton != null) {
            positiveButton.setTextColor(ContextCompat.getColor(this, R.color.button));
        }
        prewarmWebView();
        checkUpdate();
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
                tvStatistics.setText(Statistics.getText(MainActivity.this));
                accountStatistics.refresh();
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
            data += FileUtil.getInfoLogFile().getAbsolutePath();
        } else if (v.getId() == R.id.btn_friend_watch) {
            selectFriendWatchUid();
            return;
        } else if (v.getId() == R.id.btn_settings) {
            selectSettingUid();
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
        menu.add(0, 13, 4, R.string.new_version_download);
        menu.add(0, 14, 5, R.string.update_content);
        menu.add(0, 8, 6, R.string.export_the_statistic_file);
        menu.add(0, 9, 7, R.string.import_the_statistic_file);
        menu.add(0, 4, 8, R.string.view_error_log_file);
        menu.add(0, 5, 9, R.string.export_error_log_file);
        menu.add(0, 6, 10, R.string.view_runtime_log_file);
        menu.add(0, 7, 11, R.string.export_runtime_log_file);
        menu.add(0, 10, 12, R.string.hide_the_application_icon).setCheckable(true).setChecked(state > PackageManager.COMPONENT_ENABLED_STATE_ENABLED);
        menu.add(0, 11, 13, R.string.language_simplified_chinese).setCheckable(true).setChecked(AppConfig.INSTANCE.getLanguageSimplifiedChinese());
        menu.add(0, 12, 14, R.string.settings);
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
                    tvStatistics.setText(Statistics.getText(MainActivity.this));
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
