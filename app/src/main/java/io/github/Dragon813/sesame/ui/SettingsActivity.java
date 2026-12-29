package io.github.Dragon813.sesame.ui;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

import androidx.core.content.ContextCompat;

import io.github.Dragon813.sesame.R;
import io.github.Dragon813.sesame.data.*;
import io.github.Dragon813.sesame.data.modelFieldExt.common.SelectModelFieldFunc;
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.entity.AlipayUser;
import io.github.Dragon813.sesame.util.*;
import io.github.Dragon813.sesame.util.idMap.*;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Map;

@SuppressWarnings("deprecation") // TabHost 为兼容旧版 Android 保留
public class SettingsActivity extends BaseActivity {
    
    private static final Integer EXPORT_REQUEST_CODE = 1;
    
    private static final Integer IMPORT_REQUEST_CODE = 2;
    
    private Context context;
    private Boolean isDraw = false;
    private TabHost tabHost;
    private ScrollView svTabs;
    private String userId;
    private String userName;

    /** 自上次返回提示以来是否有配置成功落盘, 用于补偿静默保存时未显示的提示。 */
    private boolean configSavedSinceLastBack;
    
    @Override
    public String getBaseSubtitle() {
        return getString(R.string.settings);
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
        Model.initAllModel();
        UserIdMap.setCurrentUserId(userId);
        UserIdMap.load(userId);
        CooperationIdMap.load(userId);
        VitalityBenefitIdMap.load(userId);
        GameCenterMallItemMap.load(userId);
        FarmOrnamentsIdMap.load(userId);
        MemberBenefitIdMap.load(userId);
        PromiseSimpleTemplateIdMap.load(userId);
        TreeIdMap.load();
        ReserveIdMap.load();
        AnimalIdMap.load();
        MarathonIdMap.load();
        NewAncientTreeIdMap.load();
        BeachIdMap.load();
        PlantSceneIdMap.load();
        IconRegistry.load();
        IconRegistry.prefetch();
        rpcRequestMap.load();
        ForestHuntIdMap.load();
        MemberCreditSesameTaskListMap.load();
        AntForestVitalityTaskListMap.load();
        AntForestHuntTaskListMap.load();
        AntFarmDoFarmTaskListMap.load();
        AntFarmDrawMachineTaskListMap.load();
        AntFarmChickenChefTaskListMap.load();
        AntDodoTaskListMap.load();
        AntOceanAntiepTaskListMap.load();
        AntOceanFishBlackListMap.load();
        AntOrchardTaskListMap.load();
        AntOrchardDrawTaskListMap.load();
        GoldenBeansTaskListMap.load();
        MonopolyTaskListMap.load();
        AntStallTaskListMap.load();
        AntSportsTaskListMap.load();
        PathThemeMapListMap.load();
        AntMemberTaskListMap.load();
        ConfigV2.load(userId);
        setContentView(R.layout.activity_settings);
        if (userName != null) {
            setBaseSubtitle(getString(R.string.settings) + ": " + userName);
        }
        setBaseSubtitleTextColor(ContextCompat.getColor(this, R.color.textColorPrimary));
        
        context = this;
        tabHost = findViewById(R.id.tab_settings);
        svTabs = findViewById(R.id.sv_tabs);
        tabHost.setup();
        
        Map<String, ModelConfig> modelConfigMap = ModelTask.getModelConfigMap();
        for (Map.Entry<String, ModelConfig> configEntry : modelConfigMap.entrySet()) {
            String modelCode = configEntry.getKey();
            ModelConfig modelConfig = configEntry.getValue();
            ModelFields modelFields = modelConfig.getFields();
            
            tabHost.addTab(tabHost.newTabSpec(modelCode).setIndicator(modelConfig.getName()).setContent(new TabHost.TabContentFactory() {
                @Override
                public View createTabContent(String tag) {
                    LinearLayout linearLayout = new LinearLayout(context);
                    linearLayout.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                    linearLayout.setGravity(Gravity.CENTER_HORIZONTAL);
                    linearLayout.setOrientation(LinearLayout.VERTICAL);
                    java.util.Map<String, View> fieldViewMap = new java.util.HashMap<>();
                    for (ModelField<?> modelField : modelFields.values()) {
                        View view = modelField.getView(context);
                        if (view != null) {
                            if (modelField.getParentCode() != null) {
                                // 子项统一缩进，便于识别所属分组
                                view.setPaddingRelative(80, view.getPaddingTop(), view.getPaddingEnd(), view.getPaddingBottom());
                            }
                            fieldViewMap.put(modelField.getCode(), view);
                            linearLayout.addView(view);
                        }
                    }
                    Runnable refreshChildVisibility = () -> {
                        for (ModelField<?> modelField : modelFields.values()) {
                            String parentCode = modelField.getParentCode();
                            if (parentCode != null) {
                                View childView = fieldViewMap.get(modelField.getCode());
                                if (childView == null) {
                                    continue;
                                }
                                // 逐级向上检查，支持多层展开/收起
                                boolean visible = true;
                                ModelField<?> cursor = modelField;
                                int depth = 0;
                                while (cursor.getParentCode() != null && depth < 10) {
                                    ModelField<?> parentField = modelFields.get(cursor.getParentCode());
                                    if (parentField == null || !Boolean.TRUE.equals(parentField.getValue())) {
                                        visible = false;
                                        break;
                                    }
                                    cursor = parentField;
                                    depth++;
                                }
                                childView.setVisibility(visible ? View.VISIBLE : View.GONE);
                            }
                        }
                    };
                    for (ModelField<?> modelField : modelFields.values()) {
                        if (modelField instanceof io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField) {
                            ((io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField) modelField).setOnValueChanged(refreshChildVisibility);
                        }
                    }
                    refreshChildVisibility.run();
                    return linearLayout;
                }
            }));
            
        }
        tabHost.setCurrentTab(0);
        // 切换大类（森林/庄园等）时静默保存，减少配置丢失窗口
        tabHost.setOnTabChangedListener(new TabHost.OnTabChangeListener() {
            @Override
            public void onTabChanged(String tabId) {
                saveQuietly();
            }
        });

    }
    
    @Override
    public void onBackPressed() {
        // 先保存再关闭, 有改动会提示“保存成功！”
        save();
        super.onBackPressed();
    }

    
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!isDraw && hasFocus) {
            int width = svTabs.getWidth();
            TabWidget tabWidget = tabHost.getTabWidget();
            int childCount = tabWidget.getChildCount();
            for (int i = 0; i < childCount; i++) {
                tabWidget.getChildAt(i).getLayoutParams().width = width;
            }
            tabWidget.requestLayout();
            isDraw = true;
        }
    }
    
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 1, "导出配置");
        menu.add(0, 2, 2, "导入配置");
        menu.add(0, 3, 3, "删除配置");
        menu.add(0, 4, 4, "单向好友");
        if (!"TEST".equals(ViewAppInfo.getAppVersion())) {
            menu.add(0, 5, 5, "切换至新UI");
        }
        return super.onCreateOptionsMenu(menu);
    }
    
    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case 1:
                Intent exportIntent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                exportIntent.addCategory(Intent.CATEGORY_OPENABLE);
                exportIntent.setType("*/*");
                exportIntent.putExtra(Intent.EXTRA_TITLE, "[" + userName + "]-config_v2.json");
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
                new AlertDialog.Builder(context).setTitle("警告").setMessage("确认删除该配置？").setPositiveButton(R.string.ok, (dialog, id) -> {
                    File userConfigDirectoryFile;
                    if (StringUtil.isEmpty(userId)) {
                        userConfigDirectoryFile = FileUtil.getDefaultConfigV2File();
                    }
                    else {
                        userConfigDirectoryFile = FileUtil.getUserConfigDirectoryFile(userId);
                    }
                    if (FileUtil.deleteFile(userConfigDirectoryFile)) {
                        ToastUtil.show(this, "配置删除成功");
                    }
                    else {
                        ToastUtil.show(this, "配置删除失败");
                    }
                    finish();
                }).setNegativeButton(R.string.cancel, (dialog, id) -> dialog.dismiss()).create().show();
                break;
            case 4:
                ListDialog.show(this, "单向好友列表", AlipayUser.getList(user -> user.getFriendStatus() != 1), SelectModelFieldFunc.newMapInstance(), false, ListDialog.ListType.SHOW);
                break;
            case 5:
                AppConfig.INSTANCE.setNewUI(true);
                if (AppConfig.save()) {
                    Intent intent = new Intent(this, NewSettingsActivity.class);
                    intent.putExtra("userId", userId);
                    intent.putExtra("userName", userName);
                    finish();
                    startActivity(intent);
                }
                else {
                    ToastUtil.show(this, "切换失败");
                }
                break;
        }
        return super.onOptionsItemSelected(item);
    }
    
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) {
            return;
        }
        if (requestCode == EXPORT_REQUEST_CODE) {
            Uri uri = data.getData();
            if (uri != null) {
                try {
                    File configV2File;
                    if (StringUtil.isEmpty(userId)) {
                        configV2File = FileUtil.getDefaultConfigV2File();
                    }
                    else {
                        configV2File = FileUtil.getConfigV2File(userId);
                    }
                    FileInputStream inputStream = new FileInputStream(configV2File);
                    if (FileUtil.streamTo(inputStream, getContentResolver().openOutputStream(data.getData()))) {
                        ToastUtil.show(this, "导出成功！");
                    }
                    else {
                        ToastUtil.show(this, "导出失败！");
                    }
                }
                catch (IOException e) {
                    Log.printStackTrace(e);
                    ToastUtil.show(this, "导出失败！");
                }
            }
        }
        else if (requestCode == IMPORT_REQUEST_CODE) {
            Uri uri = data.getData();
            if (uri != null) {
                try {
                    if (ConfigV2.importConfig(userId, getContentResolver().openInputStream(uri))) {
                        ToastUtil.show(this, "导入成功！");
                        if (!StringUtil.isEmpty(userId)) {
                            try {
                                Intent intent = new Intent("com.eg.android.AlipayGphone.sesame.restart");
                                intent.putExtra("userId", userId);
                                sendBroadcast(intent);
                            }
                            catch (Throwable th) {
                                Log.printStackTrace(th);
                            }
                        }
                        Intent intent = getIntent();
                        finish();
                        startActivity(intent);
                    }
                    else {
                        ToastUtil.show(this, "导入失败！");
                    }
                }
                catch (IOException e) {
                    Log.printStackTrace(e);
                    ToastUtil.show(this, "导入失败！");
                }
            }
        }
    }
    
    private void save() {
        if (ConfigV2.isModify(userId)) {
            if (ConfigV2.save(userId, false)) {
                configSavedSinceLastBack = false;
                ToastUtil.show(this, "保存成功！");
                if (!StringUtil.isEmpty(userId)) {
                    try {
                        Intent intent = new Intent("com.eg.android.AlipayGphone.sesame.restart");
                        intent.putExtra("userId", userId);
                        sendBroadcast(intent);
                    }
                    catch (Throwable th) {
                        Log.printStackTrace(th);
                    }
                }
            }
        } else if (configSavedSinceLastBack) {
            configSavedSinceLastBack = false;
            ToastUtil.show(this, "保存成功！");
        }
        if (!StringUtil.isEmpty(userId)) {
            UserIdMap.save(userId);
        }
    }

    /**
     * 静默保存：切换大类时自动落盘，不弹 Toast、不发广播、不保存 UserIdMap。
     * ConfigV2.save 内部有字段级改动检查，无变化直接返回不写盘。
     */
    private void saveQuietly() {
        try {
            if (ConfigV2.isModify(userId) && ConfigV2.save(userId, false)) {
                configSavedSinceLastBack = true;
            }
        }
        catch (Throwable t) {
            Log.printStackTrace(t);
        }
    }
    
}
