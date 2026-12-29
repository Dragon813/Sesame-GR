package io.github.Dragon813.sesame.ui;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.DialogInterface.OnClickListener;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import io.github.Dragon813.sesame.R;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectAndCountModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectAndCountOneModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectOneModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.common.SelectModelFieldFunc;
import io.github.Dragon813.sesame.entity.AlipayAnimal;
import io.github.Dragon813.sesame.entity.AlipayAntDodoTaskList;
import io.github.Dragon813.sesame.entity.AlipayAntFarmChickenChefTaskList;
import io.github.Dragon813.sesame.entity.AlipayAntFarmDoFarmTaskList;
import io.github.Dragon813.sesame.entity.AlipayAntFarmDrawMachineTaskList;
import io.github.Dragon813.sesame.entity.AlipayAntForestHuntTaskList;
import io.github.Dragon813.sesame.entity.AlipayAntForestVitalityTaskList;
import io.github.Dragon813.sesame.entity.AlipayAntMemberTaskList;
import io.github.Dragon813.sesame.entity.AlipayAntOceanAntiepTaskList;
import io.github.Dragon813.sesame.entity.AlipayAntOceanFishBlackList;
import io.github.Dragon813.sesame.entity.AlipayAntOrchardDrawTaskList;
import io.github.Dragon813.sesame.entity.AlipayAntOrchardTaskList;
import io.github.Dragon813.sesame.entity.AlipayAntSportsTaskList;
import io.github.Dragon813.sesame.entity.AlipayGoldenBeansTaskList;
import io.github.Dragon813.sesame.entity.AlipayMonopolyTaskList;
import io.github.Dragon813.sesame.entity.WalkPathThemeMapList;
import io.github.Dragon813.sesame.entity.AlipayAntStallTaskList;
import io.github.Dragon813.sesame.entity.AlipayBeach;
import io.github.Dragon813.sesame.entity.AlipayMemberCreditSesameTaskList;
import io.github.Dragon813.sesame.entity.AlipayPlantScene;
import io.github.Dragon813.sesame.entity.AlipayForestHunt;
import io.github.Dragon813.sesame.entity.AlipayMarathon;
import io.github.Dragon813.sesame.entity.AlipayNewAncientTree;
import io.github.Dragon813.sesame.entity.AlipayReserve;
import io.github.Dragon813.sesame.entity.AlipayTree;
import io.github.Dragon813.sesame.entity.AlipayUser;
import io.github.Dragon813.sesame.entity.AlipayrpcRequest;
import io.github.Dragon813.sesame.entity.CooperateUser;
import io.github.Dragon813.sesame.entity.FriendWatch;
import io.github.Dragon813.sesame.entity.IdAndName;
import io.github.Dragon813.sesame.entity.UserEntity;
import io.github.Dragon813.sesame.entity.WalkPath;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.ToastUtil;
import io.github.Dragon813.sesame.util.idMap.*;

import java.util.List;

public class ListDialog {
    static AlertDialog listDialog;
    static TextView btn_find_last, btn_find_next, btn_select_all, btn_select_invert;
    static EditText searchText, oneClickText;
    static ListView lv_list;
    private static SelectModelFieldFunc selectModelFieldFunc;
    static Boolean hasCount;
    
    static ListType listType;
    
    static View layout_batch_process;

    static LinearLayout layout_friend_stats, layout_find;

    static EditText edt_friend_search;

    static TextView tv_friend_sort;

    static Button btn_friend_sort_order;

    static TextView tv_friend_count;

    /** 当前列表是否为好友统计: 决定显示顶部搜索框与排序条件 */
    static boolean friendStatsList;

    /** 好友排序条件: 0日收 1周收 2总收 3总能量 4名称 5统计时间 6被水次数 7浇水次数 8成为好友 */
    static int friendSortMode = 0;

    /** 好友排序方向: false降序(默认) true升序 */
    static boolean friendSortAscending = false;

    private static final String[] FRIEND_SORT_NAMES = {"日收", "周收", "总收", "总能量", "名称", "统计时间",
            "被水次数", "浇水次数", "成为好友"};
    
    /* 列表关闭后的回调(用于刷新入口处的"已设置数") */
    private static Runnable dismissCallback;
    
    public static void setOnDismissCallback(Runnable callback) {
        dismissCallback = callback;
    }
    
    public enum ListType {
        RADIO, CHECK, SHOW
    }
    
    public static void show(Context c, CharSequence title, SelectOneModelField selectModelField, ListType listType) {
        show(c, title, selectModelField.getExpandValue(), selectModelField, false, listType);
    }
    
    public static void show(Context c, CharSequence title, SelectAndCountOneModelField selectModelField, ListType listType) {
        show(c, title, selectModelField.getExpandValue(), selectModelField, false, listType);
    }
    
    public static void show(Context c, CharSequence title, SelectModelField selectModelField) {
        show(c, title, selectModelField, ListDialog.ListType.CHECK);
    }
    
    public static void show(Context c, CharSequence title, SelectAndCountModelField selectModelField) {
        show(c, title, selectModelField, ListDialog.ListType.CHECK);
    }
    
    public static void show(Context c, CharSequence title, SelectModelField selectModelField, ListType listType) {
        show(c, title, selectModelField.getExpandValue(), selectModelField, false, listType);
    }
    
    public static void show(Context c, CharSequence title, SelectAndCountModelField selectModelField, ListType listType) {
        show(c, title, selectModelField.getExpandValue(), selectModelField, true, listType);
    }
    
    public static void show(Context c, CharSequence title, List<? extends IdAndName> bl, SelectModelFieldFunc selectModelFieldFunc, Boolean hasCount) {
        show(c, title, bl, selectModelFieldFunc, hasCount, ListType.CHECK);
    }
    
    public static void show(Context c, CharSequence title, List<? extends IdAndName> bl, SelectModelFieldFunc selectModelFieldFunc, Boolean hasCount, ListType listType) {
        ListDialog.selectModelFieldFunc = selectModelFieldFunc;
        ListDialog.hasCount = hasCount;
        ListAdapter la = ListAdapter.getClear(c, listType);
        la.setBaseList(bl);
        la.setSelectedList(selectModelFieldFunc);
        // 好友统计列表: 顶部展示搜索框与排序条件
        friendStatsList = title != null && title.toString().startsWith(c.getString(R.string.friend_watch));
        showListDialog(c, title);
        ListDialog.listType = listType;
    }
    
    private static void showListDialog(Context c, CharSequence title) {
        if (listDialog == null || listDialog.getContext() != c) {
            listDialog = new AlertDialog.Builder(c).setTitle(title).setView(getListView(c)).setPositiveButton(c.getString(R.string.close), null).create();
        }
        listDialog.setOnDismissListener(d -> {
            Runnable callback = dismissCallback;
            dismissCallback = null;
            if (callback != null) {
                callback.run();
            }
        });
        listDialog.setOnShowListener(p1 -> {
            AlertDialog d = (AlertDialog) p1;
            layout_batch_process = d.findViewById(R.id.layout_batch_process);
            assert layout_batch_process != null;
            layout_batch_process.setVisibility(listType == ListType.CHECK ? View.VISIBLE : View.GONE);
            if (layout_friend_stats != null) {
                layout_friend_stats.setVisibility(friendStatsList ? View.VISIBLE : View.GONE);
            }
            if (layout_find != null) {
                layout_find.setVisibility(friendStatsList ? View.GONE : View.VISIBLE);
            }
            if (friendStatsList) {
                // 好友统计默认: 按日收降序
                friendSortMode = 0;
                friendSortAscending = false;
                if (edt_friend_search != null) {
                    edt_friend_search.setText("");
                }
                if (tv_friend_sort != null) {
                    updateFriendSortText();
                }
                if (btn_friend_sort_order != null) {
                    btn_friend_sort_order.setText("↓");
                }
                applyFriendSort(c);
                layout_friend_stats.post(ListDialog::fitFriendStatsRow);
            }
            ListAdapter.get(c).notifyDataSetChanged();
        });
        listDialog.show();
        Button positiveButton = listDialog.getButton(DialogInterface.BUTTON_POSITIVE);
        if (positiveButton != null) {
            positiveButton.setTextColor(ContextCompat.getColor(c, R.color.button));
        }
    }
    
    /** 当前数量选择器的单条上限, 未设置时视为不限制 */
    private static int maxCountLimit() {
        if (selectModelFieldFunc instanceof SelectAndCountModelField) {
            int max = ((SelectAndCountModelField) selectModelFieldFunc).getMaxCount();
            if (max > 0) {
                return max;
            }
        }
        return Integer.MAX_VALUE;
    }

    /** 日/总浇水量列表：右侧勾选框只改状态，行其它区域继续打开克数设置。 */
    static boolean isWaterAmountCheckboxField(SelectModelFieldFunc field) {
        if (!(field instanceof SelectAndCountModelField)) {
            return false;
        }
        String code = ((SelectAndCountModelField) field).getCode();
        return "cooperateWaterList".equals(code) || "cooperateWaterTotalLimitList".equals(code);
    }

    /** 一键设置: 把输入框的数量批量写入当前筛选结果中已选中的条目 */
    private static void applyOneClickSetup(Context c) {
        if (oneClickText == null || selectModelFieldFunc == null) {
            return;
        }
        String input = oneClickText.getText().toString().trim();
        if (input.isEmpty()) {
            Toast.makeText(c, "请输入数量", Toast.LENGTH_SHORT).show();
            return;
        }
        int count;
        try {
            count = Integer.parseInt(input);
        }
        catch (NumberFormatException e) {
            Toast.makeText(c, "请输入有效的数字", Toast.LENGTH_SHORT).show();
            return;
        }
        if (count < 0) {
            Toast.makeText(c, "请输入大于等于 0 的数字", Toast.LENGTH_SHORT).show();
            return;
        }
        int maxCount = maxCountLimit();
        if (count > maxCount) {
            Toast.makeText(c, "不能超过 " + maxCount, Toast.LENGTH_SHORT).show();
            return;
        }
        ListAdapter la = ListAdapter.get(c);
        List<IdAndName> selectedItems = la.getSelectedVisibleItems();
        if (selectedItems.isEmpty()) {
            Toast.makeText(c, "请先全选或勾选筛选出的项", Toast.LENGTH_SHORT).show();
            return;
        }
        for (IdAndName item : selectedItems) {
            if (count > 0) {
                selectModelFieldFunc.add(item.id, count);
            }
            else {
                // 输入 0 表示取消设置, 同时取消该项的勾选
                selectModelFieldFunc.remove(item.id);
            }
        }
        la.notifyDataSetChanged();
    }

    private static View getListView(Context c) {
        View v = LayoutInflater.from(c).inflate(R.layout.dialog_list, null);
        
        btn_find_last = v.findViewById(R.id.btn_find_last);
        btn_find_next = v.findViewById(R.id.btn_find_next);
        btn_select_all = v.findViewById(R.id.btn_select_all);
        btn_select_invert = v.findViewById(R.id.btn_select_invert);

        layout_friend_stats = v.findViewById(R.id.layout_friend_stats);
        layout_find = v.findViewById(R.id.layout_find);
        edt_friend_search = v.findViewById(R.id.edt_friend_search);
        tv_friend_sort = v.findViewById(R.id.tv_friend_sort);
        btn_friend_sort_order = v.findViewById(R.id.btn_friend_sort_order);
        tv_friend_count = v.findViewById(R.id.tv_friend_count);

        tv_friend_sort.setOnClickListener(v3 -> {
            if (!friendStatsList) {
                return;
            }
            new AlertDialog.Builder(c).setTitle("排序方式")
                    .setSingleChoiceItems(FRIEND_SORT_NAMES, friendSortMode, (dialog, which) -> {
                        friendSortMode = which;
                        updateFriendSortText();
                        applyFriendSort(c);
                        dialog.dismiss();
                    })
                    .setNegativeButton(c.getString(R.string.cancel), null)
                    .create().show();
        });
        btn_friend_sort_order.setOnClickListener(v2 -> {
            if (!friendStatsList) {
                return;
            }
            friendSortAscending = !friendSortAscending;
            btn_friend_sort_order.setText(friendSortAscending ? "↑" : "↓");
            applyFriendSort(v2.getContext());
        });
        edt_friend_search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (!friendStatsList) {
                    return;
                }
                ListAdapter.get(c).filter(s == null ? "" : s.toString());
                refreshFriendCount();
            }
        });
        
        View.OnClickListener onBtnClickListener = new View.OnClickListener() {
            @SuppressLint("NonConstantResourceId")
            @Override
            public void onClick(View v) {
                if (searchText.length() <= 0) {
                    return;
                }
                ListAdapter la = ListAdapter.get(v.getContext());
                int index = -1;
                if (v.getId() == R.id.btn_find_last) {
                    // 下面Text要转String，不然判断equals会出问题
                    index = la.findLast(searchText.getText().toString());
                }
                else if (v.getId() == R.id.btn_find_next) {
                    // 同上
                    index = la.findNext(searchText.getText().toString());
                }
                if (index < 0) {
                    ToastUtil.show(v.getContext(), "未搜到");
                }
                else {
                    lv_list.setSelection(index);
                }
            }
        };
        btn_find_last.setOnClickListener(onBtnClickListener);
        btn_find_next.setOnClickListener(onBtnClickListener);
        
        View.OnClickListener batchBtnOnClickListener = v1 -> {
            ListAdapter la = ListAdapter.get(v1.getContext());
            if (v1.getId() == R.id.btn_select_all) {
                la.selectAll();
            }
            else if (v1.getId() == R.id.btn_select_invert) {
                la.SelectInvert();
            }
        };
        btn_select_all.setOnClickListener(batchBtnOnClickListener);
        btn_select_invert.setOnClickListener(batchBtnOnClickListener);
        
        oneClickText = v.findViewById(R.id.one_click_setup);
        oneClickText.setOnFocusChangeListener((v2, hasFocus) -> {
            if (hasFocus) {
                // 获得焦点时，清除提示内容
                oneClickText.setHint("");
            }
            else if (oneClickText.getText().toString().isEmpty()) {
                // 失去焦点且输入为空时，恢复提示内容
                oneClickText.setHint("请输入数量");
            }
        });
        TextView btnOneClickSetup = v.findViewById(R.id.btn_one_click_setup);
        btnOneClickSetup.setOnClickListener(v3 -> applyOneClickSetup(v3.getContext()));
        
        if (!hasCount) {
            oneClickText.setVisibility(View.GONE);
            btnOneClickSetup.setVisibility(View.GONE);
        }
        
        searchText = v.findViewById(R.id.edt_find);
        //输入即实时过滤: 用户名/userID/统计正文任一包含关键字的条目全部列出, 清空恢复全量
        searchText.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                ListAdapter.get(searchText.getContext()).filter(s == null ? null : s.toString());
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
            }
        });
        lv_list = v.findViewById(R.id.lv_list);
        lv_list.setAdapter(ListAdapter.getClear(c));
        lv_list.setOnItemClickListener((p1, p2, p3, p4) -> {
            if (listType == ListType.SHOW) {
                return;
            }
            IdAndName curIdAndName = (IdAndName) p1.getAdapter().getItem(p3);
            ListAdapter.ViewHolder curViewHolder = (ListAdapter.ViewHolder) p2.getTag();
            if (!hasCount) {
                if (listType == ListType.RADIO) {
                    selectModelFieldFunc.clear();
                    if (curViewHolder.cb.isChecked()) {
                        curViewHolder.cb.setChecked(false);
                    }
                    else {
                        for (int i = 0; i < ListAdapter.viewHolderList.size(); i++) {
                            ListAdapter.ViewHolder viewHolder = ListAdapter.viewHolderList.get(i);
                            viewHolder.cb.setChecked(false);
                        }
                        curViewHolder.cb.setChecked(true);
                        selectModelFieldFunc.add(curIdAndName.id, 0);
                    }
                }
                else {
                    if (curViewHolder.cb.isChecked()) {
                        selectModelFieldFunc.remove(curIdAndName.id);
                        curViewHolder.cb.setChecked(false);
                    }
                    else {
                        if (!selectModelFieldFunc.contains(curIdAndName.id)) {
                            selectModelFieldFunc.add(curIdAndName.id, 0);
                        }
                        curViewHolder.cb.setChecked(true);
                    }
                }
            }
            else {
                EditText edt_count = new EditText(c);
                AlertDialog edtDialog = new AlertDialog.Builder(c).setTitle(curIdAndName.name).setView(edt_count).setPositiveButton(c.getString(R.string.ok), (dialog, which) -> {
                    if (which == DialogInterface.BUTTON_POSITIVE) {
                        int count = 0;
                        if (edt_count.length() > 0) {
                            try {
                                count = Integer.parseInt(edt_count.getText().toString());
                            }
                            catch (Throwable t) {
                                return;
                            }
                        }
                        int maxCount = maxCountLimit();
                        if (count > maxCount) {
                            Toast.makeText(c, "不能超过 " + maxCount, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        Integer value = selectModelFieldFunc.get(curIdAndName.id);
                        if (count > 0) {
                            selectModelFieldFunc.add(curIdAndName.id, count);
                            curViewHolder.cb.setChecked(true);
                        }
                        else {
                            if (value != null && value >= 0) {
                                selectModelFieldFunc.remove(curIdAndName.id);
                            }
                            curViewHolder.cb.setChecked(false);
                        }
                    }
                    ListAdapter.get(c).notifyDataSetChanged();
                }).setNegativeButton(c.getString(R.string.cancel), null).create();
                if (curIdAndName instanceof CooperateUser) {
                    edt_count.setHint("浇水克数");
                }
                else if (curIdAndName instanceof AlipayMarathon || curIdAndName instanceof AlipayNewAncientTree) {
                    edt_count.setHint("助力克数");
                }
                else {
                    edt_count.setHint("次数");
                }
                Integer value = selectModelFieldFunc.get(curIdAndName.id);
                if (value != null && value >= 0) {
                    edt_count.setText(String.valueOf(value));
                }
                else {
                    edt_count.getText().clear();
                }
                edtDialog.show();
            }
        });
        lv_list.setOnItemLongClickListener((p1, p2, p3, p4) -> {
            IdAndName curIdAndName = (IdAndName) p1.getAdapter().getItem(p3);
            if ((curIdAndName instanceof AlipayTree) || (curIdAndName instanceof AlipayReserve) || (curIdAndName instanceof AlipayAnimal) || (curIdAndName instanceof AlipayMarathon) || (curIdAndName instanceof AlipayNewAncientTree) || (curIdAndName instanceof AlipayBeach) || (curIdAndName instanceof AlipayPlantScene) || (curIdAndName instanceof AlipayrpcRequest) || (curIdAndName instanceof AlipayForestHunt) || (curIdAndName instanceof AlipayMemberCreditSesameTaskList) || (curIdAndName instanceof AlipayAntForestVitalityTaskList) || (curIdAndName instanceof AlipayAntForestHuntTaskList) || (curIdAndName instanceof AlipayAntFarmDoFarmTaskList) || (curIdAndName instanceof AlipayAntFarmDrawMachineTaskList)|| (curIdAndName instanceof AlipayAntFarmChickenChefTaskList) || (curIdAndName instanceof AlipayAntDodoTaskList)|| (curIdAndName instanceof AlipayAntOceanAntiepTaskList)|| (curIdAndName instanceof AlipayAntOceanFishBlackList) || (curIdAndName instanceof AlipayAntOrchardTaskList)|| (curIdAndName instanceof AlipayAntOrchardDrawTaskList)|| (curIdAndName instanceof AlipayGoldenBeansTaskList)|| (curIdAndName instanceof AlipayMonopolyTaskList) || (curIdAndName instanceof AlipayAntStallTaskList) || (curIdAndName instanceof AlipayAntSportsTaskList) ||(curIdAndName instanceof WalkPathThemeMapList) || (curIdAndName instanceof AlipayAntMemberTaskList) || (curIdAndName instanceof WalkPath)) {
                try {
                    new AlertDialog.Builder(c).setTitle("删除 " + curIdAndName.name).setPositiveButton(c.getString(R.string.ok), (dialog, which) -> {
                        if (which == DialogInterface.BUTTON_POSITIVE) {
                            if (curIdAndName instanceof AlipayTree) {
                                AlipayTree.remove(curIdAndName.id);
                                TreeIdMap.remove(curIdAndName.id);
                                TreeIdMap.save();
                            }
                            else if (curIdAndName instanceof AlipayReserve) {
                                AlipayReserve.remove(curIdAndName.id);
                                ReserveIdMap.remove(curIdAndName.id);
                                ReserveIdMap.save();
                            }
                            else if (curIdAndName instanceof AlipayAnimal) {
                                AlipayAnimal.remove(curIdAndName.id);
                                AnimalIdMap.remove(curIdAndName.id);
                                AnimalIdMap.save();
                            }
                            else if (curIdAndName instanceof AlipayMarathon) {
                                AlipayMarathon.remove(curIdAndName.id);
                                MarathonIdMap.remove(curIdAndName.id);
                                MarathonIdMap.save();
                            }
                            else if (curIdAndName instanceof AlipayNewAncientTree) {
                                AlipayNewAncientTree.remove(curIdAndName.id);
                                NewAncientTreeIdMap.remove(curIdAndName.id);
                                NewAncientTreeIdMap.save();
                            }
                            else if (curIdAndName instanceof AlipayBeach) {
                                AlipayBeach.remove(curIdAndName.id);
                                BeachIdMap.remove(curIdAndName.id);
                                BeachIdMap.save();
                            }
                            else if (curIdAndName instanceof AlipayPlantScene) {
                                AlipayPlantScene.remove(curIdAndName.id);
                                PlantSceneIdMap.remove(curIdAndName.id);
                                PlantSceneIdMap.save();
                            }
                            else if (curIdAndName instanceof AlipayrpcRequest) {
                                AlipayrpcRequest.remove(curIdAndName.id);
                                rpcRequestMap.remove(curIdAndName.id);
                                rpcRequestMap.save();
                            }
                            else if (curIdAndName instanceof AlipayForestHunt) {
                                AlipayForestHunt.remove(curIdAndName.id);
                                ForestHuntIdMap.remove(curIdAndName.id);
                                ForestHuntIdMap.save();
                            }
                            else if (curIdAndName instanceof AlipayMemberCreditSesameTaskList) {
                                AlipayMemberCreditSesameTaskList.remove(curIdAndName.id);
                                MemberCreditSesameTaskListMap.remove(curIdAndName.id);
                                MemberCreditSesameTaskListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayAntForestVitalityTaskList) {
                                AlipayAntForestVitalityTaskList.remove(curIdAndName.id);
                                AntForestVitalityTaskListMap.remove(curIdAndName.id);
                                AntForestVitalityTaskListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayAntForestHuntTaskList) {
                                AlipayAntForestHuntTaskList.remove(curIdAndName.id);
                                AntForestHuntTaskListMap.remove(curIdAndName.id);
                                AntForestHuntTaskListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayAntFarmDoFarmTaskList) {
                                AlipayAntFarmDoFarmTaskList.remove(curIdAndName.id);
                                AntFarmDoFarmTaskListMap.remove(curIdAndName.id);
                                AntFarmDoFarmTaskListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayAntFarmChickenChefTaskList) {
                                AlipayAntFarmChickenChefTaskList.remove(curIdAndName.id);
                                AntFarmChickenChefTaskListMap.remove(curIdAndName.id);
                                AntFarmChickenChefTaskListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayAntFarmDrawMachineTaskList) {
                                AlipayAntFarmDrawMachineTaskList.remove(curIdAndName.id);
                                AntFarmDrawMachineTaskListMap.remove(curIdAndName.id);
                                AntFarmDrawMachineTaskListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayAntDodoTaskList) {
                                AlipayAntDodoTaskList.remove(curIdAndName.id);
                                AntDodoTaskListMap.remove(curIdAndName.id);
                                AntDodoTaskListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayAntOceanAntiepTaskList) {
                                AlipayAntOceanAntiepTaskList.remove(curIdAndName.id);
                                AntOceanAntiepTaskListMap.remove(curIdAndName.id);
                                AntOceanAntiepTaskListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayAntOceanFishBlackList) {
                                AlipayAntOceanFishBlackList.remove(curIdAndName.id);
                                AntOceanFishBlackListMap.remove(curIdAndName.id);
                                AntOceanFishBlackListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayAntOrchardTaskList) {
                                AlipayAntOrchardTaskList.remove(curIdAndName.id);
                                AntOrchardTaskListMap.remove(curIdAndName.id);
                                AntOrchardTaskListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayAntOrchardDrawTaskList) {
                                AlipayAntOrchardDrawTaskList.remove(curIdAndName.id);
                                AntOrchardDrawTaskListMap.remove(curIdAndName.id);
                                AntOrchardDrawTaskListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayGoldenBeansTaskList) {
                                AlipayGoldenBeansTaskList.remove(curIdAndName.id);
                                GoldenBeansTaskListMap.remove(curIdAndName.id);
                                GoldenBeansTaskListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayMonopolyTaskList) {
                                AlipayMonopolyTaskList.remove(curIdAndName.id);
                                MonopolyTaskListMap.remove(curIdAndName.id);
                                MonopolyTaskListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayAntStallTaskList) {
                                AlipayAntStallTaskList.remove(curIdAndName.id);
                                AntStallTaskListMap.remove(curIdAndName.id);
                                AntStallTaskListMap.save();
                            }
                            else if (curIdAndName instanceof AlipayAntSportsTaskList) {
                                AlipayAntSportsTaskList.remove(curIdAndName.id);
                                AntSportsTaskListMap.remove(curIdAndName.id);
                                AntSportsTaskListMap.save();
                            }
                            else if (curIdAndName instanceof WalkPathThemeMapList) {
                                WalkPathThemeMapList.remove(curIdAndName.id);
                                PathThemeMapListMap.remove(curIdAndName.id);
                                PathThemeMapListMap.save();
                            }

                            else if (curIdAndName instanceof AlipayAntMemberTaskList) {
                                AlipayAntMemberTaskList.remove(curIdAndName.id);
                                AntMemberTaskListMap.remove(curIdAndName.id);
                                AntMemberTaskListMap.save();
                            }
                            selectModelFieldFunc.remove(curIdAndName.id);
                            ListAdapter.get(c).exitFind();
                        }
                        ListAdapter.get(c).notifyDataSetChanged();
                    }).setNegativeButton(c.getString(R.string.cancel), null).create().show();
                }
                catch (Throwable ignored) {
                }
            }
            else if ((curIdAndName instanceof AlipayUser) || (curIdAndName instanceof FriendWatch)) {
                new AlertDialog.Builder(c).setTitle("选项").setAdapter(OptionsAdapter.get(c), new OnClickListener() {
                    Context c;
                    
                    public OnClickListener setContext(Context c) {
                        this.c = c;
                        return this;
                    }
                    
                    @Override
                    public void onClick(DialogInterface p1, int p2) {
                        String url = null;
                        switch (p2) {
                            case 0:
                                url = "alipays://platformapi/startapp?saId=10000007&qrcode=https%3A%2F%2F60000002.h5app.alipay.com%2Fwww%2Fhome.html%3FuserId%3D";
                                break;
                            
                            case 1:
                                url = "alipays://platformapi/startapp?saId=10000007&qrcode=https%3A%2F%2F66666674.h5app.alipay.com%2Fwww%2Findex.htm%3Fuid%3D";
                                break;
                            
                            case 2:
                                url = "alipays://platformapi/startapp?appId=20000166&actionType=profile&userId=";
                                break;
                            
                            case 3:
                                if (curIdAndName instanceof FriendWatch) {
                                    // 好友统计: 真正删除支付宝好友
                                    try {
                                        new AlertDialog.Builder(c).setTitle("删除好友 " + curIdAndName.name)
                                                .setMessage("将调用支付宝通讯录接口真正删除该好友，确定吗？")
                                                .setPositiveButton(c.getString(R.string.ok), (dialog, which) -> {
                                                    if (which == DialogInterface.BUTTON_POSITIVE) {
                                                        String accountValue = "";
                                                        try {
                                                            UserEntity userEntity = UserIdMap.getUserMap().get(curIdAndName.id);
                                                            if (userEntity != null) {
                                                                accountValue = userEntity.getAccount();
                                                            }
                                                        }
                                                        catch (Throwable ignored) {
                                                        }
                                                        requestDeleteFriend(c, curIdAndName.id, curIdAndName.name, accountValue);
                                                    }
                                                })
                                                .setNegativeButton(c.getString(R.string.cancel), null).create().show();
                                    }
                                    catch (Throwable ignored) {
                                    }
                                }
                                else {
                                    try {
                                        new AlertDialog.Builder(c).setTitle("删除 " + curIdAndName.name).setPositiveButton(c.getString(R.string.ok), (dialog, which) -> {
                                            if (which == DialogInterface.BUTTON_POSITIVE) {
                                                if (curIdAndName instanceof AlipayUser) {
                                                    UserIdMap.remove(curIdAndName.id);
                                                }
                                                selectModelFieldFunc.remove(curIdAndName.id);
                                                ListAdapter.get(c).exitFind();
                                            }
                                            ListAdapter.get(c).notifyDataSetChanged();
                                        }).setNegativeButton(c.getString(R.string.cancel), null).create().show();
                                    }
                                    catch (Throwable ignored) {
                                    }
                                }
                        }
                        if (url != null) {
                            Intent it = new Intent(Intent.ACTION_VIEW, Uri.parse(url + curIdAndName.id));
                            c.startActivity(it);
                        }
                    }
                }.setContext(c)).setNegativeButton(c.getString(R.string.cancel), null).create().show();
            }
            return true;
        });
        return v;
    }

    /** 排序当前条件: 12sp 加粗, 后面带下拉三角 */
    private static void updateFriendSortText() {
        if (tv_friend_sort == null) {
            return;
        }
        tv_friend_sort.setText(FRIEND_SORT_NAMES[friendSortMode] + " ▾");
        // 文字变宽后重新计算搜索框宽度, 保证右侧箭头始终可见
        if (layout_friend_stats != null) {
            layout_friend_stats.requestLayout();
            layout_friend_stats.post(ListDialog::fitFriendStatsRow);
        }
    }

    /** 搜索框占剩余空间但不超过整行一半, 排序控件与箭头保持靠右 */
    private static void fitFriendStatsRow() {
        if (layout_friend_stats == null || edt_friend_search == null) {
            return;
        }
        int rowWidth = layout_friend_stats.getWidth()
                - layout_friend_stats.getPaddingStart() - layout_friend_stats.getPaddingEnd();
        if (rowWidth <= 0) {
            return;
        }
        int others = 0;
        for (int i = 0; i < layout_friend_stats.getChildCount(); i++) {
            View child = layout_friend_stats.getChildAt(i);
            if (child == edt_friend_search) {
                continue;
            }
            int childWidth = child.getMeasuredWidth();
            if (child == tv_friend_sort) {
                // 用最新文字宽度计算, 避免刚切换排序后测量值仍是旧内容
                childWidth = (int) Math.ceil(tv_friend_sort.getPaint().measureText(
                        String.valueOf(tv_friend_sort.getText())))
                        + tv_friend_sort.getPaddingStart() + tv_friend_sort.getPaddingEnd();
            }
            others += childWidth;
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams margin = (ViewGroup.MarginLayoutParams) lp;
                others += margin.getMarginStart() + margin.getMarginEnd();
            }
        }
        int width = Math.max(0, Math.min(rowWidth / 2, rowWidth - others));
        ViewGroup.LayoutParams params = edt_friend_search.getLayoutParams();
        if (params.width != width) {
            params.width = width;
            edt_friend_search.setLayoutParams(params);
        }
    }

    /** 按当前排序条件重排好友统计列表, 并同步搜索过滤与人数统计 */
    private static void applyFriendSort(Context c) {
        ListAdapter la = ListAdapter.get(c);
        la.sortFriendWatch(friendSortMode, friendSortAscending);
        String query = edt_friend_search == null ? "" : edt_friend_search.getText().toString();
        if (query != null && !query.trim().isEmpty()) {
            la.filter(query);
        }
        refreshFriendCount();
    }

    private static void refreshFriendCount() {
        if (tv_friend_count == null) {
            return;
        }
        tv_friend_count.setText("好友 " + ListAdapter.get(tv_friend_count.getContext()).getCount() + " 人");
    }

    private static final String ALIPAY_PACKAGE = "com.eg.android.AlipayGphone";

    private static final String ACTION_DELETE_FRIEND = "com.eg.android.AlipayGphone.sesame.deleteFriend";

    private static final String ACTION_DELETE_FRIEND_RESULT = "io.github.Dragon813.sesame.deleteFriend";

    /** 好友统计长按删除: 通知支付宝进程调用通讯录删除接口, 收到回包后刷新列表 */
    private static void requestDeleteFriend(Context c, String userId, String name, String account) {
        final BroadcastReceiver[] receiverHolder = new BroadcastReceiver[1];
        final Handler handler = new Handler(Looper.getMainLooper());
        final Runnable[] timeoutHolder = new Runnable[1];
        receiverHolder[0] = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                try {
                    c.unregisterReceiver(receiverHolder[0]);
                }
                catch (Throwable ignored) {
                }
                if (timeoutHolder[0] != null) {
                    handler.removeCallbacks(timeoutHolder[0]);
                }
                boolean success = intent != null && intent.getBooleanExtra("success", false);
                String message = intent == null ? "" : intent.getStringExtra("message");
                ToastUtil.show(c, success ? "已删除好友 " + name
                        : (message == null || message.isEmpty() ? "删除失败" : message));
                if (success) {
                    try {
                        FriendWatch.remove(userId);
                    }
                    catch (Throwable ignored) {
                    }
                    ListAdapter.get(c).removeItem(userId);
                    refreshFriendCount();
                }
            }
        };
        timeoutHolder[0] = () -> {
            try {
                c.unregisterReceiver(receiverHolder[0]);
            }
            catch (Throwable ignored) {
            }
            ToastUtil.show(c, "支付宝未响应，请确认支付宝正在运行");
        };
        try {
            IntentFilter filter = new IntentFilter(ACTION_DELETE_FRIEND_RESULT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                c.registerReceiver(receiverHolder[0], filter, Context.RECEIVER_EXPORTED);
            }
            else {
                c.registerReceiver(receiverHolder[0], filter);
            }
            handler.postDelayed(timeoutHolder[0], 20000L);
            Intent intent = new Intent(ACTION_DELETE_FRIEND);
            intent.setPackage(ALIPAY_PACKAGE);
            intent.putExtra("userId", userId);
            intent.putExtra("name", name);
            intent.putExtra("account", account);
            c.sendBroadcast(intent);
            ToastUtil.show(c, "正在删除好友…");
        }
        catch (Throwable t) {
            try {
                c.unregisterReceiver(receiverHolder[0]);
            }
            catch (Throwable ignored) {
            }
            handler.removeCallbacks(timeoutHolder[0]);
            ToastUtil.show(c, "删除请求发送失败");
        }
    }

}
