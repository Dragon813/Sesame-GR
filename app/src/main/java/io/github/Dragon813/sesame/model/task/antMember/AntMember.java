package io.github.Dragon813.sesame.model.task.antMember;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import io.github.Dragon813.sesame.data.ConfigV2;
import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.RuntimeInfo;

import io.github.Dragon813.sesame.data.ModelGroup;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.ChoiceModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectAndCountModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectModelField;
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.entity.AlipayAntMemberTaskList;
import io.github.Dragon813.sesame.entity.AlipayMemberCreditSesameTaskList;
import io.github.Dragon813.sesame.entity.MemberBenefit;
import io.github.Dragon813.sesame.entity.PromiseSimpleTemplate;
import io.github.Dragon813.sesame.model.task.antGame.MiniGameTaskTable;
import io.github.Dragon813.sesame.model.task.antGame.MiniGameVendorReporter;
import io.github.Dragon813.sesame.model.task.antGame.TaskAlternative;
import io.github.Dragon813.sesame.model.base.TaskCommon;
import io.github.Dragon813.sesame.model.extensions.ExtensionsHandle;
import io.github.Dragon813.sesame.model.task.antOrchard.AntOrchardRpcCall;
import io.github.Dragon813.sesame.util.*;
import io.github.Dragon813.sesame.util.idMap.AntFarmDoFarmTaskListMap;
import io.github.Dragon813.sesame.util.idMap.AntMemberTaskListMap;
import io.github.Dragon813.sesame.util.idMap.MemberBenefitIdMap;
import io.github.Dragon813.sesame.util.idMap.MemberCreditSesameTaskListMap;
import io.github.Dragon813.sesame.util.idMap.PromiseSimpleTemplateIdMap;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public class AntMember extends ModelTask {
    private static final String TAG = AntMember.class.getSimpleName();
    
    @Override
    public String getName() {
        return "会员";
    }
    
    @Override
    public ModelGroup getGroup() {
        return ModelGroup.MEMBER;
    }
    
    private BooleanModelField AntMemberTask;
    private BooleanModelField AutoAntMemberTaskList;
    private SelectModelField AntMemberTaskList;
    private BooleanModelField memberSign;
    private BooleanModelField memberPointExchangeBenefit;
    private SelectModelField memberPointExchangeBenefitList;
    
    private BooleanModelField collectSesame;
    private BooleanModelField AutoMemberCreditSesameTaskList;
    private BooleanModelField sesameAlchemyGrainTask;
    private SelectModelField MemberCreditSesameTaskList;
    private BooleanModelField SesameGrowthBehavior;
    private BooleanModelField promise;
    private SelectModelField promiseList;
    private BooleanModelField KuaiDiFuLiJia;
    private BooleanModelField antInsurance;
    private SelectModelField antInsuranceOptions;
    private BooleanModelField signinCalendar;
    private BooleanModelField enableGoldTicket;
    private BooleanModelField enableGameCenter;
    private BooleanModelField gameCenterCashExchange;
    private BooleanModelField parcelJourney;
    private BooleanModelField merchantSignIn;
    private BooleanModelField merchantKMDK;
    private BooleanModelField sesameAlchemy;
    private BooleanModelField sesameAlchemySign;
    private BooleanModelField sesameAlchemyGoldenBean;
    private BooleanModelField sesameAlchemyGoldBeanGame;
    private BooleanModelField sesameAlchemyBeanExchange;
    private IntegerModelField sesameAlchemyBeanLimit;
    private IntegerModelField sesameAlchemyReserveZml;
    private BooleanModelField pointTreasureBox;

    /** 芝麻粒乐游记(alisports sesamedog 活动) */
    private final SesameLeYouJi sesameLeYouJi = new SesameLeYouJi();
    /** 赚工分(职业权益中心 job-right-center) */
    private final ZhuanGongFen zhuanGongFen = new ZhuanGongFen();
    /** 鲸探祈福(数字藏品祈福活动) */
    private final JingTanBlessing jingTanBlessing = new JingTanBlessing();
    
    @Override
    public ModelFields getFields() {
        ModelFields modelFields = new ModelFields();
        modelFields.addField(AntMemberTask = new BooleanModelField("AntMemberTask", "会员任务", false));
        modelFields.addField(AutoAntMemberTaskList = new BooleanModelField("AutoAntMemberTaskList", "会员任务 | 推荐黑白名单", true));
        modelFields.addField(AntMemberTaskList = new SelectModelField("AntMemberTaskList", "会员任务 | 黑名单列表", new LinkedHashSet<>(), AlipayAntMemberTaskList::getList));
        modelFields.addField(memberSign = new BooleanModelField("memberSign", "会员签到", false));
        modelFields.addField(memberPointExchangeBenefit = new BooleanModelField("memberPointExchangeBenefit", "会员积分 | 兑换权益", false));
        modelFields.addField(memberPointExchangeBenefitList = new SelectModelField("memberPointExchangeBenefitList", "会员积分 | 权益列表", new LinkedHashSet<>(), MemberBenefit::getList));
        modelFields.addField(collectSesame = new BooleanModelField("collectSesame", "芝麻粒 | 芝麻粒任务", false));
        modelFields.addField(sesameAlchemyGoldBeanGame = new BooleanModelField("sesameAlchemyGoldBeanGame", "芝麻信用 | 金豆夺宝小游戏", false));
        modelFields.addField(sesameAlchemyGrainTask = new BooleanModelField("sesameAlchemyGrainTask", "芝麻粒 | 芝麻炼金任务", false));
        modelFields.addField(AutoMemberCreditSesameTaskList = new BooleanModelField("AutoMemberCreditSesameTaskList", "芝麻粒任务 | 推荐黑白名单", true));
        modelFields.addField(MemberCreditSesameTaskList = new SelectModelField("MemberCreditSesameTaskList", "芝麻粒任务 | 黑名单列表", new LinkedHashSet<>(), AlipayMemberCreditSesameTaskList::getList));
        modelFields.addField(SesameGrowthBehavior = new BooleanModelField("SesameGrowthBehavior", "攒芝麻分进度", false));
        modelFields.addField(sesameAlchemy = new BooleanModelField("sesameAlchemy", "芝麻炼金 | 消耗芝麻粒炼金", false));
        modelFields.addField(sesameAlchemySign = new BooleanModelField("sesameAlchemySign", "芝麻炼金 | 签到", false));
        modelFields.addField(sesameAlchemyGoldenBean = new BooleanModelField("sesameAlchemyGoldenBean", "炼金金豆 | 任务签到领奖", false));
        modelFields.addField(sesameAlchemyBeanExchange = new BooleanModelField("sesameAlchemyBeanExchange", "炼金金豆 | 芝麻粒换金豆", false));
        modelFields.addField(sesameAlchemyBeanLimit = new IntegerModelField("sesameAlchemyBeanLimit", "炼金金豆 | 当日兑换芝麻粒上限(0不限制)", 0, 0, null));
        modelFields.addField(sesameAlchemyReserveZml = new IntegerModelField("sesameAlchemyReserveZml", "炼金金豆 | 剩余芝麻粒下限(0不限制)", 0, 0, null));
        modelFields.addField(pointTreasureBox = new BooleanModelField("pointTreasureBox", "芝麻积分 | 宝箱", false));
        sesameLeYouJi.addFields(modelFields);
        jingTanBlessing.addFields(modelFields);
        zhuanGongFen.addFields(modelFields);
        modelFields.addField(promise = new BooleanModelField("promise", "生活记录 | 坚持做", false));
        modelFields.addField(promiseList = new SelectModelField("promiseList", "生活记录 | 坚持做列表", new LinkedHashSet<>(), PromiseSimpleTemplate::getList));
        modelFields.addField(enableGameCenter = new BooleanModelField("enableGameCenter", "游戏中心 | 得游戏金币", false));
        modelFields.addField(gameCenterCashExchange = new BooleanModelField("gameCenterCashExchange", "游戏中心 | 兑换红包", false));
        modelFields.addField(parcelJourney = new BooleanModelField("parcelJourney", "我的快递 | 包裹游历裹粒橙", false));
        modelFields.addField(KuaiDiFuLiJia = new BooleanModelField("KuaiDiFuLiJia", "我的快递 | 福利加", false));
        modelFields.addField(signinCalendar = new BooleanModelField("signinCalendar", "消费金 | 签到", false));
        modelFields.addField(enableGoldTicket = new BooleanModelField("enableGoldTicket", "黄金票 | 签到", false));
        modelFields.addField(merchantSignIn = new BooleanModelField("merchantSignIn", "商家服务 | 签到", false));
        modelFields.addField(merchantKMDK = new BooleanModelField("merchantKMDK", "商家服务 | 开门打卡", false));

        // 设置页分组：父开关开启时展开子项，关闭时收起
        modelFields.bindParent("AntMemberTask",
                "AutoAntMemberTaskList", "AntMemberTaskList", "memberSign",
                "memberPointExchangeBenefit", "memberPointExchangeBenefitList");
        modelFields.bindParent("sesameLeYouJi", "sesameLeYouJiSwitchCity",
                "sesameLeYouJiDoTask", "sesameLeYouJiMaxForward");
        modelFields.bindParent("zhuanGongFen", "zhuanGongFenSignIn", "zhuanGongFenInterval");
        modelFields.bindParent("jingTanBlessing", "jingTanBlessingTask", "jingTanBlessingPond",
                "jingTanBlessingVisitFriend", "jingTanBlessingMeditation");
        modelFields.bindParent("enableGameCenter", "gameCenterCashExchange");

        return modelFields;
    }
    
    @Override
    public Boolean check() {
        if (TaskCommon.IS_ENERGY_TIME) {
            Log.other("任务暂停⏸️蚂蚁会员:当前为仅收能量时间");
            return false;
        }
        return true;
    }
    
    @Override
    public void run() {
        try {
            //初始任务列表
            if (!Status.hasFlagToday("BlackList::initMember")) {
                initMemberTaskListMap(AutoAntMemberTaskList.getValue(), AutoMemberCreditSesameTaskList.getValue(), AntMemberTask.getValue(), sesameAlchemyGrainTask.getValue());
                Status.flagToday("BlackList::initMember");
            }
            
            if (memberSign.getValue()) {
                memberSign();
            }
            
            if (AntMemberTask.getValue()) {
                queryPointCert(1, 8);
                queryAllStatusTaskList();
                signPageTaskList();
            }
            
            if (memberPointExchangeBenefit.getValue()) {
                memberPointExchangeBenefit();
            }
            if (collectSesame.getValue()) {
                CheckInTaskRpcManager();
                collectSesame();
            }
            // 芝麻信用信息记录(芝麻粒数据受"芝麻粒|领取"开关控制, 芝麻炼金数据随炼金相关开关)
            if (collectSesame.getValue() || sesameAlchemy.getValue() || sesameAlchemySign.getValue()
                    || sesameAlchemyGoldenBean.getValue() || sesameAlchemyGoldBeanGame.getValue()
                    || sesameAlchemyBeanExchange.getValue() || pointTreasureBox.getValue()) {
                sesameInfo();
            }
            // 攒粒任务（炼金页queryListV3 version=alchemy，独立开关）
            if (sesameAlchemyGrainTask.getValue()) {
                alchemySesameTasks();
            }
            
            //芝麻积攒进度
            if (SesameGrowthBehavior.getValue()) {
                //完成攒进度任务
                handleGrowthGuideTasks();
                //领取进度球
                queryAndCollect();
                //一键领取未领取的行为反馈
                collectCreditFeedback();

            }
            // 生活记录
            if (promise.getValue()) {
                promise();
            }
            // 我的快递任务
            if (KuaiDiFuLiJia.getValue()) {
                RecommendTask();
                OrdinaryTask();
            }
            if (enableGoldTicket.getValue()) {
                goldTicket();
            }
            // 消费金签到
            if (signinCalendar.getValue()) {
                signinCalendar();
            }
            if (enableGameCenter.getValue()) {
                GameCenter.run(Boolean.TRUE.equals(gameCenterCashExchange.getValue()));
            }
            if (parcelJourney.getValue()) {
                ParcelJourney.runFromExtension();
            }
            if (merchantSignIn.getValue() || merchantKMDK.getValue()) {
                if (MerchantService.transcodeCheck()) {
                    if (merchantSignIn.getValue()) {
                        MerchantService.taskListQueryV2();
                    }
                    if (merchantKMDK.getValue()) {
                        MerchantService.merchantKMDK();
                    }
                }
            }
            //芝麻炼金 + 炼金金豆夺宝(任务黑名单与农场金豆夺宝共用GoldenBeansTaskList)
            SesameAlchemy.setZhimaGameEnabled(sesameAlchemyGoldBeanGame.getValue());
            if (sesameAlchemy.getValue() || sesameAlchemySign.getValue()
                    || sesameAlchemyGoldenBean.getValue() || sesameAlchemyGoldBeanGame.getValue()
                    || sesameAlchemyBeanExchange.getValue() || pointTreasureBox.getValue()) {
                Set<String> goldenBeanList = null;
                ModelFields orchardFields = ConfigV2.INSTANCE.getModelFieldsMap().get("AntOrchard");
                SelectModelField goldenBeansTaskList = orchardFields == null ? null : (SelectModelField) orchardFields.get("GoldenBeansTaskList");
                if (goldenBeansTaskList != null) {
                    goldenBeanList = goldenBeansTaskList.getValue();
                }
                SesameAlchemy.run(sesameAlchemy.getValue(), sesameAlchemySign.getValue(),
                        sesameAlchemyGoldenBean.getValue(), goldenBeanList,
                        sesameAlchemyBeanExchange.getValue(), sesameAlchemyBeanLimit.getValue(), sesameAlchemyReserveZml.getValue(),
                        pointTreasureBox.getValue());
            }
            // 芝麻粒乐游记(放在最后执行, 避免长耗时任务拖住前面的会员功能)
            if (sesameLeYouJi.getEnabledField().getValue()) {
                sesameLeYouJi.run();
            }
            // 鲸探祈福（庄园饲料任务；活动本体待补抓包）
            if (jingTanBlessing.getEnabledField().getValue()) {
                jingTanBlessing.run();
            }
            // 赚工分
            if (zhuanGongFen.getEnabledField().getValue()) {
                zhuanGongFen.run();
            }
        }
        catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }
    
    public static void initMemberTaskListMap(boolean AutoAntMemberTaskList, boolean AutoMemberCreditSesameTaskList, boolean AntMemberTask, boolean sesameAlchemyGrainTask) {
        try {
            //初始化AntMemberTaskListMap
            AntMemberTaskListMap.load();
            Set<String> blackList = new HashSet<>();
            // 可继续添加更多黑名单任务
            
            Set<String> whiteList = new HashSet<>();// 从黑名单中移除该任务
            // 可继续添加更多白名单任务
            for (String task : blackList) {
                AntMemberTaskListMap.add(task, "");
            }
            
            JSONObject jo;
            if (AntMemberTask) {
                boolean hasNextPage = true;
                int page = 1;
                do {
                    jo = new JSONObject(AntMemberRpcCall.queryPointCert(page, 8));
                    TimeUtil.sleep(500);
                    if (!MessageUtil.checkResultCode(TAG, jo)) {
                        break;
                    }
                    hasNextPage = jo.optBoolean("hasNextPage");
                    page++;
                    JSONArray jaCertList = jo.optJSONArray("certList");
                    if (jaCertList == null) {
                        break;
                    }
                    for (int i = 0; i < jaCertList.length(); i++) {
                        JSONObject cert = jaCertList.optJSONObject(i);
                        if (cert == null) {
                            continue;
                        }
                        String bizTitle = cert.optString("bizTitle");
                        if (!bizTitle.isEmpty()) {
                            AntMemberTaskListMap.add(bizTitle, TaskIconUtil.extractIcon(cert));
                        }
                    }
                }
                while (hasNextPage);
                
                jo = new JSONObject(AntMemberRpcCall.queryAllStatusTaskList());
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    JSONArray availableTaskList = jo.optJSONArray("availableTaskList");
                    if (availableTaskList != null) {
                        for (int i = 0; i < availableTaskList.length(); i++) {
                            JSONObject task = availableTaskList.optJSONObject(i);
                            JSONObject taskConfigInfo = task == null ? null : task.optJSONObject("taskConfigInfo");
                            String name = taskConfigInfo == null ? "" : taskConfigInfo.optString("name");
                            if (!name.isEmpty()) {
                                AntMemberTaskListMap.add(name, TaskIconUtil.extractIcon(taskConfigInfo));
                            }
                        }
                    }
                    JSONArray taskHistoryList = jo.optJSONArray("taskHistoryList");
                    if (taskHistoryList != null) {
                        for (int i = 0; i < taskHistoryList.length(); i++) {
                            JSONObject task = taskHistoryList.optJSONObject(i);
                            JSONObject taskConfigInfo = task == null ? null : task.optJSONObject("taskConfigInfo");
                            String name = taskConfigInfo == null ? "" : taskConfigInfo.optString("name");
                            if (!name.isEmpty()) {
                                AntMemberTaskListMap.add(name, TaskIconUtil.extractIcon(taskConfigInfo));
                            }
                        }
                    }
                }
                
                //保存任务到配置文件
                AntMemberTaskListMap.save();
                Log.record("同步任务🉑会员任务列表");
                
                //自动按模块初始化设定调整黑名单和白名单
                if (AutoAntMemberTaskList) {
                    // 初始化黑白名单（使用集合统一操作）
                    ConfigV2 config = ConfigV2.INSTANCE;
                    ModelFields antMember = config.getModelFieldsMap().get("AntMember");
                    SelectModelField AntMemberTaskList = (SelectModelField) antMember.get("AntMemberTaskList");
                    if (AntMemberTaskList == null) {
                        return;
                    }
                    
                    Set<String> currentValues = AntMemberTaskList.getValue();//该处直接返回列表地址
                    if (currentValues != null) {
                        for (String task : blackList) {
                            if (!currentValues.contains(task)) {
                                AntMemberTaskList.add(task, 0);
                            }
                        }
                        
                        // 3. 批量移除白名单任务（从现有列表中删除）
                        for (String task : whiteList) {
                            if (currentValues.contains(task)) {
                                currentValues.remove(task);
                            }
                        }
                    }
                    // 4. 保存配置
                    if (ConfigV2.save(UserIdMap.getCurrentUid(), false)) {
                        Log.record("黑白名单🈲会员任务自动设置: " + AntMemberTaskList.getValue());
                    }
                    else {
                        Log.record("会员任务黑白名单设置失败");
                        Log.error("会员任务黑白名单设置失败");
                    }
                }
            }
            //初始化MemberCreditSesameTaskListMap
            MemberCreditSesameTaskListMap.load();
            blackList = new HashSet<>();
            blackList.add("去淘金币逛一逛");
            blackList.add("坚持逛裹酱领福利");
            blackList.add("坚持签到领奖励");
            blackList.add("坚持看直播领福利");
            blackList.add("去雇佣芝麻大表鸽");
            blackList.add("完成旧衣回收得现金");
            blackList.add("0.1元起租会员攒粒");
            blackList.add("每日施肥领水果");
            blackList.add("去玩小游戏");
            // 可继续添加更多黑名单任务
            
            whiteList = new HashSet<>();// 从黑名单中移除该任务
            whiteList.add("逛一逛芝麻树");
            whiteList.add("浏览15秒视频广告");
            whiteList.add("逛15秒商品橱窗");
            whiteList.add("逛一逛集汗滴找现金");
            whiteList.add("去体验先用后付");
            whiteList.add("去抛竿钓鱼");
            whiteList.add("去参与花呗活动");
            whiteList.add("坚持攒保障金");
            whiteList.add("去领支付宝积分");
            whiteList.add("去浏览租赁大促会场");
            // 可继续添加更多白名单任务
            for (String task : blackList) {
                MemberCreditSesameTaskListMap.add(task, "");
            }
            
            // 芝麻粒任务列表（会员页）标题同步，受「芝麻粒任务|推荐黑白名单」开关控制
            if (AutoMemberCreditSesameTaskList) {
                jo = new JSONObject(AntMemberRpcCall.queryHome());
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    JSONObject entrance = jo.getJSONObject("entrance");
                    if (entrance.optBoolean("openApp")) {
                        jo = new JSONObject(AntMemberRpcCall.CreditAccumulateStrategyRpcManager());
                        TimeUtil.sleep(300);
                        if (MessageUtil.checkResultCode(TAG, jo)) {
                            if (jo.has("data")) {
                                JSONObject data = jo.getJSONObject("data");
                                if (data.has("completeVOS")) {
                                    JSONArray completeVOS = data.getJSONArray("completeVOS");
                                    for (int i = 0; i < completeVOS.length(); i++) {
                                        JSONObject toCompleteVO = completeVOS.getJSONObject(i);
                                        String title = toCompleteVO.optString("title");
                                        if (title.isEmpty()) {
                                            continue;
                                        }
                                        MemberCreditSesameTaskListMap.add(title, TaskIconUtil.extractIcon(toCompleteVO));
                                    }
                                }
                                if (data.has("toCompleteVOS")) {
                                    JSONArray toCompleteVOS = data.getJSONArray("toCompleteVOS");
                                    for (int i = 0; i < toCompleteVOS.length(); i++) {
                                        JSONObject toCompleteVO = toCompleteVOS.getJSONObject(i);
                                        String title = toCompleteVO.optString("title");
                                        if (title.isEmpty()) {
                                            continue;
                                        }
                                        MemberCreditSesameTaskListMap.add(title, TaskIconUtil.extractIcon(toCompleteVO));
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // 攒粒任务（炼金页）标题同步，受「芝麻粒|攒粒任务(炼金页)」功能开关控制
            if (sesameAlchemyGrainTask) {
                JSONObject alchemyJo = new JSONObject(AntMemberRpcCall.alchemyQueryTasks());
                TimeUtil.sleep(300);
                if (MessageUtil.checkResultCode(TAG, alchemyJo) && alchemyJo.has("data")) {
                    JSONObject alchemyData = alchemyJo.getJSONObject("data");
                    if (alchemyData.has("toCompleteVOS")) {
                        JSONArray alchemyTasks = alchemyData.getJSONArray("toCompleteVOS");
                        for (int i = 0; i < alchemyTasks.length(); i++) {
                            String grainTitle = alchemyTasks.getJSONObject(i).optString("title");
                            if (!grainTitle.isEmpty()) {
                                MemberCreditSesameTaskListMap.add(grainTitle, TaskIconUtil.extractIcon(alchemyTasks.getJSONObject(i)));
                            }
                        }
                    }
                }
            }
            //保存任务到配置文件
            MemberCreditSesameTaskListMap.save();
            Log.record("同步任务🉑会员芝麻信用任务芝麻粒列表");

            //自动按推荐黑白名单调整（会员页与炼金页共用同一个黑名单）
            if (AutoMemberCreditSesameTaskList) {
                // 初始化黑白名单（使用集合统一操作）
                ConfigV2 config = ConfigV2.INSTANCE;
                ModelFields antMember = config.getModelFieldsMap().get("AntMember");
                SelectModelField MemberCreditSesameTaskList = (SelectModelField) antMember.get("MemberCreditSesameTaskList");
                if (MemberCreditSesameTaskList == null) {
                    return;
                }

                Set<String> currentValues = MemberCreditSesameTaskList.getValue();//该处直接返回列表地址
                if (currentValues != null) {
                    for (String task : blackList) {
                        if (!currentValues.contains(task)) {
                            MemberCreditSesameTaskList.add(task, 0);
                        }
                    }

                    // 3. 批量移除白名单任务（从现有列表中删除）
                    for (String task : whiteList) {
                        if (currentValues.contains(task)) {
                            currentValues.remove(task);
                        }
                    }
                }
                // 4. 保存配置
                if (ConfigV2.save(UserIdMap.getCurrentUid(), false)) {
                    Log.record("黑白名单🈲会员芝麻信用任务芝麻粒自动设置: " + MemberCreditSesameTaskList.getValue());
                }
                else {
                    Log.record("会员芝麻信用任务芝麻粒黑白名单设置失败");
                    Log.error("会员芝麻信用任务芝麻粒黑白名单设置失败");
                }
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "initMemberTaskListMap err:");
            Log.printStackTrace(TAG, t);
        }
    }
    
    private void memberSign() {
        try {
            if (!Status.hasFlagToday("member::sign")) {
                JSONObject jo = new JSONObject(AntMemberRpcCall.queryMemberSigninCalendar());
                TimeUtil.sleep(500);
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    if (jo.getBoolean("autoSignInSuccess")) {
                        Log.other("会员任务📅签到[坚持" + jo.getString("signinSumDay") + "天]#获得[" + jo.getString("signinPoint") + "积分]");
                    }
                    Status.flagToday("member::sign");
                }
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "memberSign err:");
            Log.printStackTrace(TAG, t);
        }
    }
    
    private void queryPointCert(int page, int pageSize) {
        try {
            JSONObject jo = new JSONObject(AntMemberRpcCall.queryPointCert(page, pageSize));
            TimeUtil.sleep(500);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            boolean hasNextPage = jo.getBoolean("hasNextPage");
            JSONArray jaCertList = jo.getJSONArray("certList");
            for (int i = 0; i < jaCertList.length(); i++) {
                jo = jaCertList.getJSONObject(i);
                String bizTitle = jo.getString("bizTitle");
                //黑名单任务跳过
                if (AntMemberTaskList.getValue().contains(bizTitle)) {
                    continue;
                }
                String id = jo.getString("id");
                int pointAmount = jo.getInt("pointAmount");
                jo = new JSONObject(AntMemberRpcCall.receivePointByUser(id));
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    Log.other("会员任务🎖️领取[" + bizTitle + "]奖励#获得[" + pointAmount + "积分]");
                }
            }
            if (hasNextPage) {
                queryPointCert(page + 1, pageSize);
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "queryPointCert err:");
            Log.printStackTrace(TAG, t);
        }
    }
    
    /**
     * 做任务赚积分
     */
    private void signPageTaskList() {
        try {
            if (Status.hasFlagToday("AntMember::signPageTaskList")) {
                Log.i(TAG, "会员任务⏭️今日赚积分任务已执行，跳过");
                return;
            }
            Status.flagToday("AntMember::signPageTaskList");
            boolean adTaskProcessed = false;
            Set<String> attemptedBrowse = new HashSet<>();
            int round = 0;
            do {
                round++;
                JSONObject jo = new JSONObject(AntMemberRpcCall.signPageTaskList());
                TimeUtil.sleep(500);
                boolean doubleCheck = false;
                if (!MessageUtil.checkResultCode(TAG + " signPageTaskList", jo)) {
                    return;
                }
                if (!adTaskProcessed) {
                    adTaskProcessed = true;
                    JSONArray adTaskList = jo.optJSONArray("adTaskList");
                    if (adTaskList != null) {
                        doubleCheck = doAdTaskList(adTaskList);
                    }
                }
                if (!jo.has("categoryTaskList")) {
                    return;
                }
                JSONArray categoryTaskList = jo.getJSONArray("categoryTaskList");
                for (int i = 0; i < categoryTaskList.length(); i++) {
                    JSONObject category = categoryTaskList.getJSONObject(i);
                    JSONArray taskList = category.optJSONArray("taskList");
                    if (taskList == null) {
                        continue;
                    }
                    String type = category.optString("type");
                    if (Objects.equals("BROWSE", type)) {
                        doubleCheck = doBrowseTask(taskList, attemptedBrowse) || doubleCheck;
                    }
                    else {
                        ExtensionsHandle.handleAlphaRequest("antMember", "doMoreTask", category);
                    }
                }
                if (doubleCheck && round < 3) {
                    continue;
                }
                break;
            }
            while (true);
        }
        catch (Throwable t) {
            Log.error(TAG, "signPageTaskList err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 赚积分页广告任务：普通广告/落地页任务直接完成，游戏类任务走厂商行为上报
     */
    private boolean doAdTaskList(JSONArray adTaskList) {
        boolean doubleCheck = false;
        for (int i = 0; i < adTaskList.length(); i++) {
            try {
                doubleCheck = doAdTask(adTaskList.getJSONObject(i)) || doubleCheck;
            }
            catch (Throwable itemErr) {
                // 单个任务字段异常不中断整批广告任务
                Log.error(TAG, "doAdTaskList item err:");
                Log.printStackTrace(TAG, itemErr);
            }
        }
        return doubleCheck;
    }

    private boolean doAdTask(JSONObject task) {
        try {
            JSONObject taskConfigInfo = task.optJSONObject("taskConfigInfo");
            if (taskConfigInfo == null) {
                return false;
            }
            String name = taskConfigInfo.optString("name");
            if (name.isEmpty()) {
                return false;
            }
            if (AntMemberTaskList.getValue().contains(name)) {
                return false;
            }
            String status = task.optString("status");
            if ("FINISH".equals(status) || "FINISHED".equals(status) || "RECEIVED".equals(status) || task.optBoolean("finished")) {
                return false;
            }
            String bizId = "";
            JSONObject taskFinishAction = taskConfigInfo.optJSONObject("taskFinishAction");
            if (taskFinishAction != null) {
                JSONObject finishActionParam = taskFinishAction.optJSONObject("finishActionParam");
                if (finishActionParam != null) {
                    bizId = finishActionParam.optString("bizId");
                }
            }
            JSONObject lightsAdExtMap = task.optJSONObject("lightsAdExtMap");
            if (bizId.isEmpty() && lightsAdExtMap != null) {
                bizId = lightsAdExtMap.optString("bizId");
            }
            if (bizId.isEmpty()) {
                return false;
            }
            String awardParamPoint = "";
            JSONObject awardParam = taskConfigInfo.optJSONObject("awardParam");
            if (awardParam != null) {
                awardParamPoint = awardParam.optString("awardParamPoint");
            }
            String subName = taskConfigInfo.optString("subName");
            String entityType = lightsAdExtMap == null ? "" : lightsAdExtMap.optString("entityType");
            String entityOutId = lightsAdExtMap == null ? "" : lightsAdExtMap.optString("entityOutId");
            if ("TINY_GAME".equals(entityType) && !entityOutId.isEmpty() && !"-1".equals(entityOutId)) {
                return doAdGameTask(name, subName, entityOutId, bizId, awardParamPoint);
            }
            // 普通广告浏览/落地页任务：广告任务完成接口直接记账
            JSONObject jo = new JSONObject(AntMemberRpcCall.adTaskFinish(bizId));
            if (MessageUtil.checkSuccess(TAG, jo)) {
                Log.other("会员任务🎖️完成[" + name + "]#获得[" + awardParamPoint + "积分]");
                return true;
            }
            Log.other("会员任务⚠️未完成[" + name + "]#" + jo.optString("errMsg", "广告任务接口返回失败"));
            return false;
        }
        catch (Throwable t) {
            Log.error(TAG, "doAdTask err:");
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    private boolean doAdGameTask(String name, String subName, String appId, String bizId, String awardParamPoint) {
        try {
            if (!MiniGameVendorReporter.supports(appId)) {
                Log.other("会员任务⏭️跳过[" + name + "]#游戏[" + subName + "]暂未适配厂商行为上报，需真实玩游戏完成");
                return false;
            }
            String flagKey = "MemberAdGame::" + bizId;
            if (!Status.hasFlagToday(flagKey)) {
                List<String> actions = MiniGameVendorReporter.matchActions(appId, name);
                if (actions.isEmpty()) {
                    actions = MiniGameVendorReporter.resolveActions(appId, name);
                }
                if (actions.isEmpty()) {
                    Log.other("会员任务⏭️跳过[" + name + "]#游戏[" + subName + "]未匹配到行为动作码");
                    return false;
                }
                int qty = extractMaxNumber(name);
                boolean reported = false;
                for (String action : actions) {
                    int every = MiniGameTaskTable.everyOf(appId, action);
                    int times = qty > 0 && every > 0 ? (qty + every - 1) / every : 1;
                    times = Math.max(1, Math.min(30, times));
                    Log.other("会员任务🎮上报[" + name + "]#游戏[" + subName + "]动作[" + action + "]次数[" + times + "]");
                    reported = MiniGameVendorReporter.report(appId, name, "", action, times, "会员任务") || reported;
                }
                if (!reported) {
                    Log.other("会员任务⚠️厂商上报失败[" + name + "]#游戏[" + subName + "]");
                    return false;
                }
                Status.flagToday(flagKey);
                TimeUtil.sleep(1000);
            }
            // 厂商上报后由平台记账，这里尝试完成/领取，失败则留待下一轮
            for (int attempt = 1; attempt <= 3; attempt++) {
                JSONObject jo = new JSONObject(AntMemberRpcCall.adTaskFinish(bizId));
                if (MessageUtil.checkSuccess(TAG, jo)) {
                    Log.other("会员任务🎖️完成[" + name + "]#获得[" + awardParamPoint + "积分]");
                    return true;
                }
                if (attempt < 3) {
                    TimeUtil.sleep(2000);
                }
            }
            Log.other("会员任务⏳等待平台记账[" + name + "]#游戏[" + subName + "]");
            return false;
        }
        catch (Throwable t) {
            Log.error(TAG, "doAdGameTask err:");
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    private static int extractMaxNumber(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int max = 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(text);
        while (m.find()) {
            try {
                int n = Integer.parseInt(m.group(1));
                if (n > max && n <= 30) {
                    max = n;
                }
            }
            catch (NumberFormatException ignored) {
            }
        }
        return max;
    }

    /**
     * 非浏览类（OTHERS）会员任务：第三方跳转/下载登录类任务无法自动完成，记录跳过原因
     */
    public static Boolean handleMoreTask(JSONObject category) {
        try {
            JSONArray taskList = category.optJSONArray("taskList");
            if (taskList == null) {
                return false;
            }
            for (int i = 0; i < taskList.length(); i++) {
                try {
                    JSONObject taskConfigInfo = taskList.getJSONObject(i).optJSONObject("taskConfigInfo");
                    if (taskConfigInfo == null) {
                        continue;
                    }
                    String name = taskConfigInfo.optString("name");
                    if (name.isEmpty()) {
                        continue;
                    }
                    JSONArray targetBusiness = taskConfigInfo.optJSONArray("targetBusiness");
                    String target = targetBusiness == null || targetBusiness.length() == 0 ? "" : targetBusiness.optString(0);
                    String reason;
                    if (target.startsWith("CALL_APP#")) {
                        reason = "需跳转第三方应用";
                    }
                    else if (target.startsWith("YILIAO#")) {
                        reason = "需下载并登录应用";
                    }
                    else {
                        reason = "非浏览类会员任务暂未适配";
                    }
                    Log.i(TAG, "会员任务⏭️跳过[" + name + "]#" + reason + "#目标[" + target + "]");
                }
                catch (Throwable itemErr) {
                    Log.error(TAG, "handleMoreTask item err:");
                    Log.printStackTrace(TAG, itemErr);
                }
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "handleMoreTask err:");
            Log.printStackTrace(TAG, t);
        }
        return true;
    }
    /**
     * 查询所有状态任务列表
     */
    private void queryAllStatusTaskList() {
        try {
            JSONObject jo = new JSONObject(AntMemberRpcCall.queryAllStatusTaskList());
            TimeUtil.sleep(500);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            JSONArray availableTaskList = jo.getJSONArray("availableTaskList");
            if (doBrowseTask(availableTaskList)) {
                queryAllStatusTaskList();
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "queryAllStatusTaskList err:");
            Log.printStackTrace(TAG, t);
        }
    }
    
    // 生活记录
    private void promise() {
        try {
            JSONObject jo = new JSONObject(AntMemberRpcCall.promiseQueryHome());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            jo = jo.getJSONObject("data");
            JSONArray promiseSimpleTemplates = jo.getJSONArray("promiseSimpleTemplates");
            //先加载历史模板, 避免保存时覆盖已收集条目
            PromiseSimpleTemplateIdMap.load(UserIdMap.getCurrentUid());
            for (int i = 0; i < promiseSimpleTemplates.length(); i++) {
                jo = promiseSimpleTemplates.getJSONObject(i);
                String templateId = jo.getString("templateId");
                String promiseName = jo.getString("promiseName");
                String status = jo.getString("status");
                if ("un_join".equals(status) && promiseList.getValue().contains(templateId)) {
                    promiseJoin(querySingleTemplate(templateId));
                }
                PromiseSimpleTemplateIdMap.add(templateId, promiseName);
            }
            PromiseSimpleTemplateIdMap.save(UserIdMap.getCurrentUid());
        }
        catch (Throwable t) {
            Log.error(TAG, "promise err:");
            Log.printStackTrace(TAG, t);
        }
    }
    
    private JSONObject querySingleTemplate(String templateId) {
        try {
            JSONObject jo = new JSONObject(AntMemberRpcCall.querySingleTemplate(templateId));
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return null;
            }
            jo = jo.getJSONObject("data");
            JSONObject result = new JSONObject();
            
            result.put("joinFromOuter", false);
            result.put("templateId", jo.getString("templateId"));
            result.put("autoRenewStatus", Boolean.valueOf(jo.getString("autoRenewStatus")));
            
            JSONObject joinGuarantyRule = jo.getJSONObject("joinGuarantyRule");
            joinGuarantyRule.put("selectValue", joinGuarantyRule.getJSONArray("canSelectValues").getString(0));
            joinGuarantyRule.remove("canSelectValues");
            result.put("joinGuarantyRule", joinGuarantyRule);
            
            JSONObject joinRule = jo.getJSONObject("joinRule");
            joinRule.put("selectValue", joinRule.getJSONArray("canSelectValues").getString(0));
            joinRule.remove("joinRule");
            result.put("joinRule", joinRule);
            
            JSONObject periodTargetRule = jo.getJSONObject("periodTargetRule");
            periodTargetRule.put("selectValue", periodTargetRule.getJSONArray("canSelectValues").getString(0));
            periodTargetRule.remove("canSelectValues");
            result.put("periodTargetRule", periodTargetRule);
            
            JSONObject dataSourceRule = jo.getJSONObject("dataSourceRule");
            dataSourceRule.put("selectValue", dataSourceRule.getJSONArray("canSelectValues").getJSONObject(0).getString("merchantId"));
            dataSourceRule.remove("canSelectValues");
            result.put("dataSourceRule", dataSourceRule);
            return result;
        }
        catch (Throwable t) {
            Log.error(TAG, "querySingleTemplate err:");
            Log.printStackTrace(TAG, t);
        }
        return null;
    }
    
    private void promiseJoin(JSONObject data) {
        if (data == null) {
            return;
        }
        try {
            JSONObject jo = new JSONObject(AntMemberRpcCall.promiseJoin(data));
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            jo = jo.getJSONObject("data");
            String promiseName = jo.getString("promiseName");
            Log.other("生活记录📝加入[" + promiseName + "]");
            // 加入成功后推送打卡（joinActivity→pushActivity 即完成任务）
            String recordId = jo.optString("recordId");
            if (!recordId.isEmpty()) {
                JSONObject pushJo = new JSONObject(AntMemberRpcCall.promisePushActivity(recordId));
                if (MessageUtil.checkResultCode(TAG, pushJo)) {
                    Log.other("生活记录✅打卡[" + promiseName + "]");
                }
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "promiseJoin err:");
            Log.printStackTrace(TAG, t);
        }
    }
    
    // 查询持续做明细任务
    private JSONObject promiseQueryDetail(String recordId) throws JSONException {
        JSONObject jo = new JSONObject(AntMemberRpcCall.promiseQueryDetail(recordId));
        if (!jo.optBoolean("success")) {
            return null;
        }
        return jo;
    }
    
    // 蚂蚁积分-做浏览任务
    private Boolean doBrowseTask(JSONArray taskList) {
        return doBrowseTask(taskList, null);
    }

    private Boolean doBrowseTask(JSONArray taskList, Set<String> attempted) {
        boolean doubleCheck = false;
        try {
            for (int i = 0; i < taskList.length(); i++) {
                try {
                    JSONObject task = taskList.getJSONObject(i);
                    if (attempted != null) {
                        JSONObject cfg = task.optJSONObject("taskConfigInfo");
                        String taskName = cfg == null ? "" : cfg.optString("name");
                        if (!taskName.isEmpty() && !attempted.add(taskName)) {
                            continue;
                        }
                    }
                    if (task.getBoolean("hybrid")) {
                        int periodCurrentCount = Integer.parseInt(task.getJSONObject("extInfo").getString("PERIOD_CURRENT_COUNT"));
                        int periodTargetCount = Integer.parseInt(task.getJSONObject("extInfo").getString("PERIOD_TARGET_COUNT"));
                        int count = periodTargetCount > periodCurrentCount ? periodTargetCount - periodCurrentCount : 0;
                        if (count > 0) {
                            doubleCheck = doubleCheck || doBrowseTask(task, periodTargetCount, periodTargetCount);
                        }
                    }
                    else {
                        doubleCheck = doubleCheck || doBrowseTask(task, 1, 1);
                    }
                }
                catch (Throwable itemErr) {
                    // 单个任务字段异常(extInfo非数字等)不中断整批任务
                    Log.error(TAG, "doBrowseTask item err:");
                    Log.printStackTrace(TAG, itemErr);
                }
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "doBrowseTask err:");
            Log.printStackTrace(TAG, t);
        }
        return doubleCheck;
    }
    
    private Boolean doBrowseTask(JSONObject task, int left, int right) {
        boolean doubleCheck = false;
        try {
            JSONObject taskConfigInfo = task.getJSONObject("taskConfigInfo");
            String name = taskConfigInfo.getString("name");
            //黑名单任务跳过
            if (AntMemberTaskList.getValue().contains(name)) {
                return false;
            }
            Long id = taskConfigInfo.getLong("id");
            String awardParamPoint = taskConfigInfo.getJSONObject("awardParam").getString("awardParamPoint");
            String targetBusiness = taskConfigInfo.getJSONArray("targetBusiness").getString(0);
            for (int i = left; i <= right; i++) {
                JSONObject jo = new JSONObject(AntMemberRpcCall.applyTask(name, id));
                TimeUtil.sleep(300);
                if (!MessageUtil.checkResultCode(TAG, jo)) {
                    continue;
                }
                String[] targetBusinessArray = targetBusiness.split("#");
                String bizParam;
                String bizSubType;
                if (targetBusinessArray.length > 2) {
                    bizParam = targetBusinessArray[2];
                    bizSubType = targetBusinessArray[1];
                }
                else {
                    bizParam = targetBusinessArray[1];
                    bizSubType = targetBusinessArray[0];
                }
                jo = new JSONObject(AntMemberRpcCall.executeTask(bizParam, bizSubType));
                TimeUtil.sleep(300);
                if (!MessageUtil.checkResultCode(TAG, jo)) {
                    continue;
                }
                String ex = left == right && left == 1 ? "" : "(" + (i + 1) + "/" + right + ")";
                Log.other("会员任务🎖️完成[" + name + ex + "]#获得[" + awardParamPoint + "积分]");
                doubleCheck = true;
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "doBrowseTask err:");
            Log.printStackTrace(TAG, t);
        }
        return doubleCheck;
    }
    
    private void goldTicket() {
        try {
            // 签到
            //已失效
            // 收取其他
        }
        catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }
    
    /**
     * 芝麻分任务处理（每日问答、公益任务、芭芭农场施肥等）
     */
    private void handleGrowthGuideTasks() {
        try {
            JSONObject jo = new JSONObject(AntMemberRpcCall.queryHome());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            JSONObject root = new JSONObject(AntMemberRpcCall.queryGrowthBehaviorToDoList());
            if (!MessageUtil.checkResultCode(TAG, root)) {
                return;
            }
            
            // 待处理任务列表
            JSONArray toDoList = root.optJSONArray("toDoList");
            int toDoCount = toDoList == null ? 0 : toDoList.length();
            if (toDoList == null || toDoCount == 0) {
                return;
            }
            
            for (int i = 0; i < toDoList.length(); i++) {
                JSONObject task = toDoList.optJSONObject(i);
                if (task == null) {
                    continue;
                }
                
                String behaviorId = task.optString("behaviorId", "");
                String title = task.optString("title", "");
                String status = task.optString("status", "");
                String subTitle = task.optString("subTitle", "");
                
                // 公益类任务（待领取）
                if ("wait_receive".equals(status)) {
                    String openResp = AntMemberRpcCall.openBehaviorCollect(behaviorId);
                    JSONObject openJo = new JSONObject(openResp);
                    if (MessageUtil.checkResultCode(TAG, openJo)) {
                        Log.other("攒芝麻分🧾任务领取：" + title);
                    }
                    continue;
                }
                
                // 每日问答
                if ("meiriwenda".equals(behaviorId) && "wait_doing".equals(status)) {
                    if (subTitle.contains("今日已参与")) {
                        Log.other("攒芝麻分🧾[每日问答] " + subTitle + "（跳过答题）");
                        continue;
                    }
                    
                    // 查询题目
                    JSONObject quizJo = new JSONObject(AntMemberRpcCall.queryDailyQuiz(behaviorId));
                    if (!MessageUtil.checkSuccess(TAG, quizJo)) {
                        continue;
                    }
                    JSONObject data = quizJo.optJSONObject("data");
                    if (data == null) {
                        continue;
                    }
                    
                    JSONObject qVo = data.optJSONObject("questionVo");
                    if (qVo == null) {
                        continue;
                    }
                    
                    JSONObject rightAnswer = qVo.optJSONObject("rightAnswer");
                    if (rightAnswer == null) {
                        continue;
                    }
                    
                    long bizDate = data.optLong("bizDate", 0L);
                    String questionId = qVo.optString("questionId", "");
                    String questionContent = qVo.optString("questionContent", "");
                    String answerId = rightAnswer.optString("answerId", "");
                    String answerContent = rightAnswer.optString("answerContent", "");
                    
                    if (bizDate <= 0 || questionId.isEmpty() || answerId.isEmpty()) {
                        continue;
                    }
                    
                    // 提交答案
                    JSONObject pushJo = new JSONObject(AntMemberRpcCall.pushDailyQuizAnswer(behaviorId, bizDate, answerId, questionId, "RIGHT"));
                    if (MessageUtil.checkResultCode(TAG, pushJo)) {
                        Log.other("攒芝麻分🎖️[每日答题成功] " + questionContent + " | 答案=" + answerContent + "(" + answerId + ")" + (subTitle.isEmpty() ? "" : " | " + subTitle));
                    }
                }
                
                // 视频问答
                if ("shipingwenda".equals(behaviorId) && "wait_doing".equals(status)) {
                    long bizDate = System.currentTimeMillis();
                    String questionId = "question3";
                    String answerId = "A";
                    String answerType = "RIGHT";
                    
                    jo = new JSONObject(AntMemberRpcCall.pushDailyQuizAnswer(behaviorId, bizDate, answerId, questionId, answerType));
                    
                    if (MessageUtil.checkResultCode(TAG, jo)) {
                        Log.other("攒芝麻分🎖️[视频问答提交成功]");
                    }
                }
                
                // 芭芭农场施肥
                if ("babanongchang_7d".equals(behaviorId) && "wait_doing".equals(status)) {
                    // 农场施肥总开关关闭（或主场景未启用）时不做任何施肥，避免总开关关闭后仍偷偷施肥
                    if (!isOrchardSpreadManureEnabled() || !isOrchardMainSceneEnabled()) {
                        if (!Status.hasFlagToday("memberOrchardSpread::skipOff")) {
                            Status.flagToday("memberOrchardSpread::skipOff");
                            Log.record("攒芝麻分🌱芭芭农场施肥[农场施肥未开启][跳过]");
                        }
                        continue;
                    }
                    // 当日进度不涨已触发停止施肥时不再额外施肥
                    if (Status.hasFlagToday("spreadManureLimit:main")) {
                        if (!Status.hasFlagToday("memberOrchardSpread::skipLimit")) {
                            Status.flagToday("memberOrchardSpread::skipLimit");
                            Log.record("攒芝麻分🌱芭芭农场施肥[今日已停止施肥][跳过]");
                        }
                        continue;
                    }
                    
                    // 获取WUA
                    String wua = getWuaByReflection();
                    String source = "DNHZ_NC_zhimajingnangSF";
                    
                    JSONObject spreadManureData = new JSONObject(AntOrchardRpcCall.orchardSpreadManure("main", false, wua));
                    
                    if (!"100".equals(spreadManureData.optString("resultCode"))) {
                        continue;
                    }
                    
                    String taobaoDataStr = spreadManureData.optString("taobaoData", "");
                    if (taobaoDataStr.isEmpty()) {
                        continue;
                    }
                    
                    JSONObject spreadTaobaoData = new JSONObject(taobaoDataStr);
                    
                    JSONObject currentStage = spreadTaobaoData.optJSONObject("currentStage");
                    if (currentStage == null) {
                        Log.error(TAG + "GrowthGuideTasks" + "芭芭农场[缺少currentStage]");
                        continue;
                    }
                    
                    String stageText = currentStage.optString("stageText", "");
                    JSONObject statistics = spreadTaobaoData.optJSONObject("statistics");
                    int dailyAppWateringCount = statistics == null ? 0 : statistics.optInt("dailyAppWateringCount", 0);
                    
                    Log.farm("芭芭农场🌳施肥" + dailyAppWateringCount + "次[" + stageText + "]");
                    Log.other("攒芝麻分🎖️芭芭农场施肥[" + title + "]已施肥" + dailyAppWateringCount + "次");
                    
                }
            }
        }
        catch (Throwable e) {
            Log.printStackTrace(TAG + ".handleGrowthGuideTasks", e);
        }
    }
    
    /**
     * 农场施肥总开关是否开启（读取 AntOrchard 配置）
     */
    private boolean isOrchardSpreadManureEnabled() {
        try {
            ModelFields orchardFields = ConfigV2.INSTANCE.getModelFieldsMap().get("AntOrchard");
            if (orchardFields == null) {
                return false;
            }
            BooleanModelField field = (BooleanModelField) orchardFields.get("orchardSpreadManure");
            return field != null && Boolean.TRUE.equals(field.getValue());
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 农场施肥是否允许主场景：勾选了主场景，或常规施肥方式选择了固定档位（自动纳入主场景）
     */
    private boolean isOrchardMainSceneEnabled() {
        try {
            ModelFields orchardFields = ConfigV2.INSTANCE.getModelFieldsMap().get("AntOrchard");
            if (orchardFields == null) {
                return false;
            }
            ChoiceModelField spreadModeField = (ChoiceModelField) orchardFields.get("spreadMode");
            if (spreadModeField != null && spreadModeField.getValue() != null && spreadModeField.getValue() != 0) {
                return true;
            }
            SelectAndCountModelField sceneList = (SelectAndCountModelField) orchardFields.get("orchardSpreadManureSceneList");
            return sceneList != null && sceneList.contains("main");
        } catch (Throwable t) {
            return false;
        }
    }

    // 在antMember任意类中添加反射调用方法
    private String getWuaByReflection() {
        try {
            // 1. 获取AntOrchard类
            Class<?> antOrchardClass = Class.forName("io.github.Dragon813.sesame.model.task.antOrchard.AntOrchard");
            // 2. 实例化类（若方法是静态的，无需实例化）
            Object antOrchardInstance = antOrchardClass.getDeclaredConstructor().newInstance();
            // 3. 获取私有方法getWua()
            java.lang.reflect.Method getWuaMethod = antOrchardClass.getDeclaredMethod("getWua");
            // 4. 取消访问检查
            getWuaMethod.setAccessible(true);
            // 5. 调用方法并返回结果
            return (String) getWuaMethod.invoke(antOrchardInstance);
        }
        catch (ClassNotFoundException e) {
            Log.error("未找到AntOrchard类" + e);
        }
        catch (NoSuchMethodException e) {
            Log.error("未找到getWua方法" + e);
        }
        catch (IllegalAccessException | InstantiationException | java.lang.reflect.InvocationTargetException e) {
            Log.error("调用getWua方法失败" + e);
        }
        return "";
    }
    
    /**
     * 芝麻信用信息记录(信息记录): 查询芝麻分及行为/经济维度进度 + 芝麻粒余额(受"芝麻粒|领取"开关控制) + 芝麻炼金数据, 读不到以空格占位
     */
    private void sesameInfo() {
        Integer score = null;
        String socialName = "";
        Integer socialCurrent = null;
        Integer socialTarget = null;
        String economicName = "";
        Integer economicCurrent = null;
        Integer economicTarget = null;
        Integer collectProcess = null;
        Integer sesamePoint = null;
        Integer alchemyLevel = null;
        Integer alchemyDone = null;
        Integer alchemyCap = null;
        Integer alchemyRemain = null;
        Integer alchemyCost = null;
        Integer goldBalance = null;
        try {
            JSONObject jo = new JSONObject(AntMemberRpcCall.queryScoreProgress());
            if (MessageUtil.checkSuccess(TAG, jo)) {
                if (jo.has("score")) {
                    score = jo.optInt("score");
                }
                JSONObject social = jo.optJSONObject("socialDimension");
                if (social != null) {
                    socialName = social.optString("dimensionName", "");
                    if (social.has("currentProgress")) {
                        socialCurrent = social.optInt("currentProgress");
                    }
                    if (social.has("targetProgress")) {
                        socialTarget = social.optInt("targetProgress");
                    }
                }
                JSONObject economic = jo.optJSONObject("economicDimension");
                if (economic != null) {
                    economicName = economic.optString("dimensionName", "");
                    if (economic.has("currentProgress")) {
                        economicCurrent = economic.optInt("currentProgress");
                    }
                    if (economic.has("targetProgress")) {
                        economicTarget = economic.optInt("targetProgress");
                    }
                }
                JSONObject guide = jo.optJSONObject("newZmScoreGuideInfo");
                if (guide != null && guide.has("totalCollectProcess")) {
                    collectProcess = guide.optInt("totalCollectProcess");
                }
            }
            // 芝麻粒余额: 芝麻信用首页 pointEntryVO.pointAmount(仅开启"芝麻粒|领取"时查询)
            if (collectSesame.getValue()) {
                JSONObject homeJo = new JSONObject(AntMemberRpcCall.queryHome());
                TimeUtil.sleep(300);
                if (MessageUtil.checkResultCode(TAG, homeJo)) {
                    JSONObject pointEntry = homeJo.optJSONObject("pointEntryVO");
                    if (pointEntry != null && pointEntry.has("pointAmount")) {
                        sesamePoint = pointEntry.optInt("pointAmount");
                    }
                }
            }
            // 芝麻炼金: queryHome(data.alchemyNum=今日剩余次数, finishAlchemyCount=今日累计已炼次数)
            JSONObject alchemyJo = new JSONObject(AlchemyRpcCall.queryHome());
            TimeUtil.sleep(300);
            if (MessageUtil.checkResultCode(TAG, alchemyJo)) {
                JSONObject data = alchemyJo.optJSONObject("data");
                if (data != null) {
                    if (data.has("currentLevel")) {
                        alchemyLevel = data.optInt("currentLevel");
                    }
                    if (data.has("finishAlchemyCount")) {
                        alchemyDone = data.optInt("finishAlchemyCount");
                    }
                    if (data.has("alchemyDailyCap")) {
                        alchemyCap = data.optInt("alchemyDailyCap");
                    }
                    if (data.has("alchemyNum")) {
                        alchemyRemain = data.optInt("alchemyNum");
                    }
                    if (data.has("alchemyCostZml")) {
                        alchemyCost = data.optInt("alchemyCostZml");
                    }
                    if (data.has("goldBalance")) {
                        goldBalance = data.optInt("goldBalance");
                    }
                }
            }
        } catch (Throwable th) {
            Log.error(TAG, "sesameInfo 查询失败:");
            Log.printStackTrace(TAG, th);
        }
        StringBuilder info = new StringBuilder();
        info.append("芝麻信用💯[").append(UserIdMap.getShowName(UserIdMap.getCurrentUid())).append("]")
                .append("芝麻分").append(Log.n(score)).append(";")
                .append(socialName).append(Log.n(socialCurrent)).append("/").append(Log.n(socialTarget)).append(";")
                .append(economicName).append(Log.n(economicCurrent)).append("/").append(Log.n(economicTarget)).append(";")
                .append("待攒进度").append(Log.n(collectProcess)).append(";");
        // 芝麻粒相关数据受开关控制
        if (collectSesame.getValue()) {
            info.append("芝麻粒余额").append(Log.n(sesamePoint)).append(";");
        }
        // 芝麻炼金数据(字段缺失时对应段不输出, 兼容旧响应)
        StringBuilder alchemyPart = new StringBuilder();
        if (alchemyLevel != null) {
            alchemyPart.append("等级").append(alchemyLevel);
        }
        if (alchemyDone != null) {
            alchemyPart.append("今日累计").append(alchemyDone)
                    .append(alchemyCap != null ? "/" + alchemyCap : "").append("次");
        }
        StringBuilder extra = new StringBuilder();
        if (alchemyRemain != null) {
            extra.append("剩").append(alchemyRemain).append("次");
        }
        if (alchemyCost != null) {
            extra.append(extra.length() > 0 ? "," : "").append("每次").append(alchemyCost).append("粒");
        }
        if (extra.length() > 0) {
            alchemyPart.append("(").append(extra).append(")");
        }
        if (goldBalance != null) {
            alchemyPart.append("金币").append(goldBalance);
        }
        if (alchemyPart.length() > 0) {
            info.append("芝麻炼金").append(alchemyPart).append(";");
        }
        Log.info(info.toString());
    }

    /**
     * 攒芝麻分：一键领取未领取的行为反馈（collectAll=true, status=UNCLAIMED）
     */
    private void collectCreditFeedback() {
        try {
            JSONObject jo = new JSONObject(AlchemyRpcCall.collectCreditFeedback());
            if (MessageUtil.checkResultCode(TAG, jo)) {
            }
        } catch (Throwable t) {
            Log.error(TAG, "collectCreditFeedback err:");
            Log.printStackTrace(TAG, t);
        }
    }

    public static void queryAndCollect() {
        try {
            // 1. 查询进度球状态
            String queryResp = AntMemberRpcCall.queryScoreProgress();
            if (queryResp == null || queryResp.isEmpty()) {
                return;
            }
            
            JSONObject json = new JSONObject(queryResp);
            
            // 检查 success
            if (!MessageUtil.checkSuccess(TAG, json)) {
                return;
            }
            
            JSONObject totalWait = json.optJSONObject("totalWaitProcessVO");
            if (totalWait == null) {
                return;
            }
            
            JSONArray idList = totalWait.optJSONArray("totalProgressIdList");
            if (idList == null || idList.length() == 0) {
                return;
            }
            
            // 直接传 JSONArray
            String collectResp = AntMemberRpcCall.collectProgressBall(idList);
            if (collectResp == null) {
                return;
            }
            
            JSONObject collectJson = new JSONObject(collectResp);
            int collectedAccelerateProgress = collectJson.optInt("collectedAccelerateProgress", -1);
            int currentAccelerateValue = collectJson.optInt("currentAccelerateValue", 0);
            int totalAccelerateProgress = collectJson.optInt("totalAccelerateProgress", 0);
            Log.other("攒芝麻分🎁领取#本次加速进度:" + collectedAccelerateProgress + "(总" + totalAccelerateProgress + "%)加速倍率:" + currentAccelerateValue);
        }
        catch (JSONException e) {
            Log.printStackTrace(TAG + "queryAndCollect JSON err", e);
        }
        catch (Exception e) {
            Log.printStackTrace(TAG + "queryAndCollect err", e);
        }
    }
    
    /**
     * 收取黄金票
     */
    private void goldBillCollect(String signInfo) {
        try {
            String str = AntMemberRpcCall.goldBillCollect(signInfo);
            JSONObject jsonObject = new JSONObject(str);
            if (!jsonObject.optBoolean("success")) {
                Log.i(TAG + ".goldBillCollect.goldBillCollect", jsonObject.optString("resultDesc"));
                return;
            }
            JSONObject object = jsonObject.getJSONObject("result");
            JSONArray jsonArray = object.getJSONArray("collectedList");
            int length = jsonArray.length();
            if (length == 0) {
                return;
            }
            for (int i = 0; i < length; i++) {
                Log.other("黄金票🙈[" + jsonArray.getString(i) + "]");
            }
            Log.other("黄金票🏦本次总共获得[" + JsonUtil.getValueByPath(object, "collectedCamp.amount") + "]");
        }
        catch (Throwable th) {
            Log.error(TAG, "signIn err:");
            Log.printStackTrace(TAG, th);
        }
    }
    //游戏中心任务
    
    /**
     * 处理单个任务
     *
     * @param taskObj 任务JSON对象
     */
    public static void processTask(JSONObject taskObj) {
        try {
            if (!"VIEW".equals(taskObj.getString("actionType"))) {
                return;
            }
            
            String taskId = taskObj.getString("taskId");
            String subTitle = taskObj.getString("subTitle");
            String taskStatus = taskObj.getString("taskStatus");
            int prizeAmount = taskObj.getInt("prizeAmount");
            
            // 任务未完成且需要报名
            if ("NOT_DONE".equals(taskStatus) && taskObj.getBoolean("needSignUp")) {
                JSONObject jsonObject = new JSONObject(GameCenterRpcCall.doTaskSignup(taskId));
                if (!MessageUtil.checkSuccess(TAG, jsonObject)) {
                    return;
                }
            }
            
            // 执行任务
            JSONObject doTaskjo = new JSONObject(GameCenterRpcCall.doTaskSend(taskId));
            if (MessageUtil.checkSuccess(TAG, doTaskjo)) {
                Log.other("游戏中心🎮完成任务[" + subTitle + "]#待领[" + prizeAmount + "玩乐豆]");
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "doTask err:");
            Log.printStackTrace(TAG, t);
        }
    }
    
    /**
     * 查询并处理任务列表
     */
    public static void queryAndProcessTaskList() {
        try {
            JSONObject jsonObject = new JSONObject(AntMemberRpcCall.queryModularTaskList());
            if (!MessageUtil.checkSuccess(TAG, jsonObject)) {
                return;
            }
            JSONObject data = jsonObject.optJSONObject("data");
            JSONArray taskModuleList = data == null ? null : data.optJSONArray("taskModuleList");
            if (taskModuleList == null) {
                return;
            }
            for (int i = 0; i < taskModuleList.length(); i++) {
                JSONObject moduleObj = taskModuleList.getJSONObject(i);
                JSONArray taskList = moduleObj.getJSONArray("taskList");
                for (int j = 0; j < taskList.length(); j++) {
                    processTask(taskList.getJSONObject(j));
                }
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "queryModularTaskList err:");
            Log.printStackTrace(TAG, t);
        }
    }
    
    // 会员积分兑换
    private void memberPointExchangeBenefit() {
        try {
            String userId = UserIdMap.getCurrentUid();
            JSONObject jo = new JSONObject(AntMemberRpcCall.queryDeliveryZoneDetail(userId, "94000SR2024011106752003"));
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            if (!jo.has("entityInfoList")) {
                Log.record("会员积分[未实名账号无可兑换权益]");
                return;
            }
            JSONArray entityInfoList = jo.getJSONArray("entityInfoList");
            //先加载历史权益, 本次只add积分兑换类, 不加载保存会丢掉其余已收集条目
            MemberBenefitIdMap.load(userId);
            for (int i = 0; i < entityInfoList.length(); i++) {
                JSONObject entityInfo = entityInfoList.getJSONObject(i);
                JSONObject benefitInfo = entityInfo.getJSONObject("benefitInfo");
                JSONObject pricePresentation = benefitInfo.getJSONObject("pricePresentation");
                if (!"POINT_PAY".equals(pricePresentation.optString("strategyType"))) {
                    continue;
                }
                String name = benefitInfo.getString("name");
                String benefitId = benefitInfo.getString("benefitId");
                MemberBenefitIdMap.add(benefitId, name);
                if (!Status.canMemberPointExchangeBenefitToday(benefitId) || !memberPointExchangeBenefitList.getValue().contains(benefitId)) {
                    continue;
                }
                String itemId = benefitInfo.getString("itemId");
                if (exchangeBenefit(benefitId, itemId)) {
                    String point = pricePresentation.getString("point");
                    Log.other("会员积分🎐兑换[" + name + "]#花费[" + point + "积分]");
                }
            }
            MemberBenefitIdMap.save(userId);
        }
        catch (Throwable t) {
            Log.error(TAG, "memberPointExchangeBenefit err:");
            Log.printStackTrace(TAG, t);
        }
    }
    
    private Boolean exchangeBenefit(String benefitId, String itemId) {
        try {
            JSONObject jo = new JSONObject(AntMemberRpcCall.exchangeBenefit(benefitId, itemId));
            if (MessageUtil.checkResultCode(TAG, jo)) {
                Status.memberPointExchangeBenefitToday(benefitId);
                return true;
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "exchangeBenefit err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }
    
    private void collectSesame() {
        try {
            java.util.Set<String> delegatedKeys = new java.util.LinkedHashSet<>();
            JSONObject jo = new JSONObject(AntMemberRpcCall.queryHome());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            JSONObject entrance = jo.getJSONObject("entrance");
            if (!entrance.optBoolean("openApp")) {
                Log.other("芝麻信用💌未开通");
                return;
            }
            
            jo = new JSONObject(AntMemberRpcCall.CreditAccumulateStrategyRpcManager());
            TimeUtil.sleep(300);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            if (!jo.has("data")) {
                return;
            }
            JSONObject data = jo.getJSONObject("data");
            if (!data.has("toCompleteVOS")) {
                return;
            }
            JSONArray toCompleteVOS = data.getJSONArray("toCompleteVOS");
            for (int i = 0; i < toCompleteVOS.length(); i++) {
                JSONObject toCompleteVO = toCompleteVOS.getJSONObject(i);
                String taskTitle = toCompleteVO.has("title") ? toCompleteVO.getString("title") : "未知任务";
                //黑名单任务跳过（游戏/跳转第三方任务由 TaskAlternative 执行一次后跳过）
                if (MemberCreditSesameTaskList.getValue().contains(taskTitle)) {
                    if (TaskAlternative.handleGameTask(new TaskAlternative.GameTask("MemberCreditSesameTaskList",
                            taskTitle, toCompleteVO.optString("desc", ""),
                            toCompleteVO.optString("targetUrl", ""),
                            toCompleteVO.optBoolean("finishFlag", false) ? "FINISHED" : "TODO")
                            .bizKey(toCompleteVO.optString("templateId"))
                            .taskPlayType(toCompleteVO.optString("taskPlayType", toCompleteVO.optString("taskProdPlayType")))
                            .taskMode(toCompleteVO.optString("taskMode"))
                            .taskSceneCode("zml")
                            .scene("zml", "seasameList")
                            .version("new"))) {
                        delegatedKeys.add(sesameTaskKey(toCompleteVO));
                    }
                    continue;
                }
                
                boolean finishFlag = toCompleteVO.optBoolean("finishFlag", false);
                String actionText = toCompleteVO.optString("actionText", "");
                
                // 检查任务是否已完成
                if (finishFlag || "已完成".equals(actionText)) {
                    continue;
                }
                
                if (!toCompleteVO.has("templateId")) {
                    continue;
                }
                
                String taskTemplateId = toCompleteVO.getString("templateId");
                int needCompleteNum = toCompleteVO.has("needCompleteNum") ? toCompleteVO.getInt("needCompleteNum") : 1;
                int completedNum = toCompleteVO.optInt("completedNum", 0);
                String s = null;
                String recordId = null;
                JSONObject responseObj = null;
                
                if (!toCompleteVO.has("todayFinish")) {
                    // 领取任务
                    s = AntMemberRpcCall.joinSesameTask(taskTemplateId);
                    responseObj = new JSONObject(s);
                    //检查并标记黑名单任务
                    MessageUtil.checkResultCodeAndMarkTaskBlackList("MemberCreditSesameTaskList", taskTitle, responseObj);
                    TimeUtil.sleep(200);
                    if (!MessageUtil.checkResultCode(TAG, responseObj)) {
                        Log.error(TAG + "芝麻信用💳领取任务[" + taskTitle + "]失败#" + s);
                        continue;
                    }
                    recordId = responseObj.getJSONObject("data").getString("recordId");
                }
                else {
                    if (!toCompleteVO.has("recordId")) {
                        Log.error(TAG + "芝麻信用💳任务[" + taskTitle + "未获取到]recordId#" + toCompleteVO);
                        continue;
                    }
                    recordId = toCompleteVO.getString("recordId");
                }
                // 完成任务
                for (int j = completedNum; j < needCompleteNum; j++) {
                    s = AntMemberRpcCall.finishSesameTask(recordId);
                    TimeUtil.sleep(2000);
                    responseObj = new JSONObject(s);
                    //检查并标记黑名单任务
                    MessageUtil.checkResultCodeAndMarkTaskBlackList("MemberCreditSesameTaskList", taskTitle, responseObj);
                    
                    if (MessageUtil.checkResultCode(TAG, responseObj)) {
                        Log.other("芝麻信用💳完成任务[" + taskTitle + "]" + (needCompleteNum > 1 ? "（" + (j + 1) + "/" + needCompleteNum + "）" : ""));
                    }
                    else {
                        Log.error("芝麻信用💳完成任务[" + taskTitle + "]失败#" + s);
                    }
                }
                
                jo = new JSONObject(AntMemberRpcCall.queryCreditFeedback());
                TimeUtil.sleep(300);
                if (!MessageUtil.checkResultCode(TAG, jo)) {
                    return;
                }
                JSONArray ja = jo.getJSONArray("creditFeedbackVOS");
                for (int j = 0; j < ja.length(); j++) {
                    jo = ja.getJSONObject(j);
                    if (!"UNCLAIMED".equals(jo.getString("status"))) {
                        continue;
                    }
                    String creditFeedbackId = jo.getString("creditFeedbackId");
                    String potentialSize = jo.getString("potentialSize");
                    jo = new JSONObject(AntMemberRpcCall.collectCreditFeedback(creditFeedbackId));
                    TimeUtil.sleep(300);
                    if (MessageUtil.checkResultCode(TAG, jo)) {
                        Log.other("收芝麻粒🙇🏻‍♂️领取[" + taskTitle + "]奖励[芝麻粒*" + potentialSize + "]");
                    }
                }
            }
            //执行结束后按轮次回查：游戏/第三方跳转任务落账是异步的，已结算的立即补领
            TaskAlternative.pollDelegatedRewards(AntMember::querySesameTasks,
                    AntMember::sesameTaskKey,
                    item -> {
                        String status = item.optString("taskStatus", "");
                        if ("RECEIVED".equals(status) || "COMPLETED".equals(status)) {
                            return true;
                        }
                        boolean finishFlag = item.optBoolean("finishFlag", false);
                        String actionText = item.optString("actionText", "");
                        if (finishFlag || "已完成".equals(actionText)
                                || "FINISHED".equals(status) || "TO_RECEIVE".equals(status)) {
                            return collectSesameCreditFeedback();
                        }
                        return false;
                    },
                    delegatedKeys, 3, 1500);
            jo = new JSONObject(AntMemberRpcCall.queryCreditFeedback());
            TimeUtil.sleep(300);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            JSONArray creditFeedbackVOS = jo.getJSONArray("creditFeedbackVOS");
            if (creditFeedbackVOS.length() != 0) {
                jo = new JSONObject(AntMemberRpcCall.collectAllCreditFeedback());
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    String resultCode = jo.optString("resultCode");
                    Log.other("收芝麻粒🙇🏻‍♂️[一键收取]" + ("SUCCESS".equalsIgnoreCase(resultCode) ? "成功" : ""));
                }
            }

        }
        catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    private static String sesameTaskKey(JSONObject task) {
        String templateId = task.optString("templateId", "");
        return templateId.isEmpty() ? "title:" + task.optString("title", "") : templateId;
    }

    private static JSONArray querySesameTasks() {
        try {
            JSONObject jo = new JSONObject(AntMemberRpcCall.CreditAccumulateStrategyRpcManager());
            if (!MessageUtil.checkResultCode(TAG, jo) || !jo.has("data")) {
                return null;
            }
            JSONObject data = jo.getJSONObject("data");
            return data.optJSONArray("toCompleteVOS");
        }
        catch (Throwable t) {
            Log.error(TAG, "querySesameTasks err:");
            Log.printStackTrace(TAG, t);
        }
        return null;
    }

    private boolean collectSesameCreditFeedback() {
        try {
            JSONObject jo = new JSONObject(AntMemberRpcCall.queryCreditFeedback());
            TimeUtil.sleep(300);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return false;
            }
            JSONArray ja = jo.optJSONArray("creditFeedbackVOS");
            if (ja != null) {
                for (int i = 0; i < ja.length(); i++) {
                    JSONObject feedback = ja.getJSONObject(i);
                    if (!"UNCLAIMED".equals(feedback.optString("status"))) {
                        continue;
                    }
                    String creditFeedbackId = feedback.optString("creditFeedbackId");
                    String potentialSize = feedback.optString("potentialSize");
                    JSONObject res = new JSONObject(AntMemberRpcCall.collectCreditFeedback(creditFeedbackId));
                    TimeUtil.sleep(300);
                    if (MessageUtil.checkResultCode(TAG, res)) {
                        Log.other("收芝麻粒🙇🏻‍♂️领取[芝麻粒*" + potentialSize + "]");
                    }
                }
            }
            return true;
        }
        catch (Throwable t) {
            Log.error(TAG, "collectSesameCreditFeedback err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    /**
     * 攒粒任务（炼金页 queryListV3 version=alchemy）：
     * 复用会员页任务链路 joinActivity→pushActivity→collectCreditFeedback；
     * 订阅类/下单转化类需真实操作或授权，直接跳过；失败任务自动写入黑名单
     */
    private void alchemySesameTasks() {
        try {
            JSONObject jo = new JSONObject(AntMemberRpcCall.alchemyQueryTasks());
            TimeUtil.sleep(300);
            if (!MessageUtil.checkResultCode(TAG, jo) || !jo.has("data")) {
                return;
            }
            JSONObject data = jo.getJSONObject("data");
            if (!data.has("toCompleteVOS")) {
                return;
            }
            JSONArray toCompleteVOS = data.getJSONArray("toCompleteVOS");
            for (int i = 0; i < toCompleteVOS.length(); i++) {
                JSONObject toCompleteVO = toCompleteVOS.getJSONObject(i);
                String taskTitle = toCompleteVO.has("title") ? toCompleteVO.getString("title") : "";
                if (taskTitle.isEmpty() || !toCompleteVO.has("templateId")) {
                    continue;
                }
                // 黑名单任务跳过
                if (MemberCreditSesameTaskList.getValue().contains(taskTitle)) {
                    continue;
                }
                // 已完成任务跳过
                if (toCompleteVO.optBoolean("finishFlag", false) || "已完成".equals(toCompleteVO.optString("actionText", ""))) {
                    continue;
                }
                // 订阅类需订阅授权、下单转化类需真实购买行为，直接跳过
                if ("SUBSCRIBE_TASK".equals(toCompleteVO.optString("bizType"))
                        || "zhuanhua".equals(toCompleteVO.optString("gameTaskType"))) {
                    Log.record("芝麻炼金跳过攒粒任务[" + taskTitle + "]需真实操作或授权");
                    continue;
                }
                String taskTemplateId = toCompleteVO.getString("templateId");
                int needCompleteNum = toCompleteVO.optInt("needCompleteNum", 1);
                int completedNum = toCompleteVO.optInt("completedNum", 0);
                String recordId;
                JSONObject responseObj;
                if (!toCompleteVO.has("todayFinish")) {
                    // 领取任务
                    String s = AntMemberRpcCall.joinSesameGrainTask(taskTemplateId);
                    responseObj = new JSONObject(s);
                    //检查并标记黑名单任务
                    MessageUtil.checkResultCodeAndMarkTaskBlackList("MemberCreditSesameTaskList", taskTitle, responseObj);
                    TimeUtil.sleep(200);
                    if (!MessageUtil.checkResultCode(TAG, responseObj)) {
                        Log.error(TAG + "芝麻炼金💳领取攒粒任务[" + taskTitle + "]失败#" + s);
                        continue;
                    }
                    recordId = responseObj.getJSONObject("data").getString("recordId");
                    // 任务回调上报（TO_COMPLETE，时序：join→taskFeedback→push）
                    AntMemberRpcCall.feedBackSesameGrainTask(taskTemplateId);
                    TimeUtil.sleep(200);
                }
                else {
                    if (!toCompleteVO.has("recordId")) {
                        Log.error(TAG + "芝麻炼金💳攒粒任务[" + taskTitle + "]未获取到recordId#" + toCompleteVO);
                        continue;
                    }
                    recordId = toCompleteVO.getString("recordId");
                }
                // 完成任务
                boolean finishAll = true;
                for (int j = completedNum; j < needCompleteNum; j++) {
                    String s = AntMemberRpcCall.finishSesameTask(recordId);
                    TimeUtil.sleep(2000);
                    responseObj = new JSONObject(s);
                    //检查并标记黑名单任务
                    MessageUtil.checkResultCodeAndMarkTaskBlackList("MemberCreditSesameTaskList", taskTitle, responseObj);
                    if (MessageUtil.checkResultCode(TAG, responseObj)) {
                        Log.other("芝麻炼金💳完成攒粒任务[" + taskTitle + "]" + (needCompleteNum > 1 ? "（" + (j + 1) + "/" + needCompleteNum + "）" : ""));
                    }
                    else {
                        Log.error("芝麻炼金💳完成攒粒任务[" + taskTitle + "]失败#" + s);
                        finishAll = false;
                        break;
                    }
                }
                // 收取已完成任务的芝麻粒
                if (finishAll) {
                    jo = new JSONObject(AntMemberRpcCall.queryCreditFeedback());
                    TimeUtil.sleep(300);
                    if (MessageUtil.checkResultCode(TAG, jo) && jo.has("creditFeedbackVOS")) {
                        JSONArray feedbackVOS = jo.getJSONArray("creditFeedbackVOS");
                        for (int j = 0; j < feedbackVOS.length(); j++) {
                            JSONObject feedback = feedbackVOS.getJSONObject(j);
                            if (!"UNCLAIMED".equals(feedback.getString("status"))) {
                                continue;
                            }
                            String creditFeedbackId = feedback.getString("creditFeedbackId");
                            String potentialSize = feedback.optString("potentialSize");
                            JSONObject collectRes = new JSONObject(AntMemberRpcCall.collectCreditFeedback(creditFeedbackId));
                            TimeUtil.sleep(300);
                            if (MessageUtil.checkResultCode(TAG, collectRes)) {
                                Log.other("收芝麻粒🙇🏻‍♂️领取[" + taskTitle + "]奖励[芝麻粒*" + potentialSize + "]");
                            }
                        }
                    }
                }
            }
        }
        catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    private void CheckInTaskRpcManager() {
        if (Status.hasFlagToday("AntMember::zmlCheckIn")) {
            return;
        }
        try {
            
            String checkInRes = AntMemberRpcCall.alchemyQueryCheckIn("zml");
            JSONObject checkInJo = new JSONObject(checkInRes);
            if (MessageUtil.checkResultCode(TAG, checkInJo)) {
                JSONObject data = checkInJo.optJSONObject("data");
                if (data != null) {
                    JSONObject currentDay = data.optJSONObject("currentDateCheckInTaskVO");
                    if (currentDay != null) {
                        String status = currentDay.optString("status");
                        String checkInDate = currentDay.optString("checkInDate");
                        if ("CAN_COMPLETE".equals(status) && !checkInDate.isEmpty()) {
                            String completeRes = AntMemberRpcCall.zmCheckInCompleteTask(checkInDate, "zml");
                            try {
                                JSONObject completeJo = new JSONObject(completeRes);
                                if (MessageUtil.checkResultCode(TAG, completeJo)) {
                                    JSONObject prize = completeJo.optJSONObject("data");
                                    int num = 0;
                                    if (prize != null) {
                                        num = prize.optInt("zmlNum", prize.optJSONObject("prize") != null ? prize.optJSONObject("prize").optInt("num", 0) : 0);
                                    }
                                    Log.other("收芝麻粒🙇🏻‍♂️领取[每日签到成功]#获得" + num + "粒");
                                }
                                else {
                                    Log.error(".doSesameAlchemy#" + "签到失败:" + completeRes);
                                }
                            }
                            catch (Throwable e) {
                                Log.printStackTrace(TAG + ".doSesameAlchemy.alchemyCheckInComplete", e);
                            }
                        }
                    }
                }
            }
            Status.flagToday("AntMember::zmlCheckIn");
        }
        catch (Throwable t) {
            Log.printStackTrace(TAG + ".doSesameZmlCheckIn", t);
        }
    }
    
    // 我的快递任务
    private void RecommendTask() {
        try {
            // 调用 AntMemberRpcCall.queryRecommendTask() 获取 JSON 数据
            String response = AntMemberRpcCall.queryRecommendTask();
            JSONObject jsonResponse = new JSONObject(response);
            // 获取 taskDetailList 数组
            JSONArray taskDetailList = jsonResponse.getJSONArray("taskDetailList");
            // 遍历 taskDetailList
            for (int i = 0; i < taskDetailList.length(); i++) {
                JSONObject taskDetail = taskDetailList.getJSONObject(i);
                // 检查 "canAccess" 的值是否为 true
                boolean canAccess = taskDetail.optBoolean("canAccess", false);
                if (!canAccess) {
                    // 如果 "canAccess" 不为 true，跳过
                    continue;
                }
                // 获取 taskMaterial 对象
                JSONObject taskMaterial = taskDetail.optJSONObject("taskMaterial");
                // 获取 taskBaseInfo 对象
                JSONObject taskBaseInfo = taskDetail.optJSONObject("taskBaseInfo");
                // 获取 taskCode
                String taskCode = taskMaterial.optString("taskCode", "");
                // 根据 taskCode 执行不同的操作
                if ("WELFARE_PLUS_ANT_FOREST".equals(taskCode) || "WELFARE_PLUS_ANT_OCEAN".equals(taskCode)) {
                    if ("WELFARE_PLUS_ANT_FOREST".equals(taskCode)) {
                        String forestTaskResponse = AntMemberRpcCall.forestTask();
                        TimeUtil.sleep(500);
                        String forestreceiveTaskAward = AntMemberRpcCall.forestreceiveTaskAward();
                    }
                    else if ("WELFARE_PLUS_ANT_OCEAN".equals(taskCode)) {
                        String oceanTaskResponse = AntMemberRpcCall.oceanTask();
                        TimeUtil.sleep(500);
                        String oceanreceiveTaskAward = AntMemberRpcCall.oceanreceiveTaskAward();
                    }
                    if (taskBaseInfo != null) {
                        String appletName = taskBaseInfo.optString("appletName", "Unknown Applet");
                        Log.other("我的快递💌完成[" + appletName + "]");
                    }
                }
                if (taskMaterial == null || !taskMaterial.has("taskId")) {
                    // 如果 taskMaterial 为 null 或者不包含 taskId，跳过
                    continue;
                }
                // 获取 taskId
                String taskId = taskMaterial.getString("taskId");
                // 调用 trigger 方法
                String triggerResponse = AntMemberRpcCall.trigger(taskId);
                JSONObject triggerResult = new JSONObject(triggerResponse);
                // 检查 success 字段
                boolean success = triggerResult.getBoolean("success");
                if (success) {
                    // 从 triggerResponse 中获取 prizeSendInfo 数组
                    JSONArray prizeSendInfo = triggerResult.getJSONArray("prizeSendInfo");
                    if (prizeSendInfo.length() > 0) {
                        JSONObject prizeInfo = prizeSendInfo.getJSONObject(0);
                        JSONObject extInfo = prizeInfo.getJSONObject("extInfo");
                        // 获取 promoCampName
                        String promoCampName = extInfo.optString("promoCampName", "Unknown Promo Campaign");
                        // 输出日志信息
                        Log.other("我的快递💌完成[" + promoCampName + "]");
                    }
                }
            }
        }
        catch (Throwable th) {
            Log.error(TAG, "RecommendTask err:");
            Log.printStackTrace(TAG, th);
        }
    }
    
    private void OrdinaryTask() {
        try {
            // 调用 AntMemberRpcCall.queryOrdinaryTask() 获取 JSON 数据
            String response = AntMemberRpcCall.queryOrdinaryTask();
            JSONObject jsonResponse = new JSONObject(response);
            // 检查是否请求成功
            if (jsonResponse.getBoolean("success")) {
                // 获取任务详细列表
                JSONArray taskDetailList = jsonResponse.getJSONArray("taskDetailList");
                // 遍历任务详细列表
                for (int i = 0; i < taskDetailList.length(); i++) {
                    // 获取当前任务对象
                    JSONObject task = taskDetailList.getJSONObject(i);
                    // 提取任务 ID、处理状态和触发类型
                    String taskId = task.optString("taskId");
                    String taskProcessStatus = task.optString("taskProcessStatus");
                    String sendCampTriggerType = task.optString("sendCampTriggerType");
                    // 检查任务状态和触发类型，执行触发操作
                    if (!"RECEIVE_SUCCESS".equals(taskProcessStatus) && !"EVENT_TRIGGER".equals(sendCampTriggerType)) {
                        // 调用 signuptrigger 方法
                        String signuptriggerResponse = AntMemberRpcCall.signuptrigger(taskId);
                        // 调用 sendtrigger 方法
                        String sendtriggerResponse = AntMemberRpcCall.sendtrigger(taskId);
                        // 解析 sendtriggerResponse
                        JSONObject sendTriggerJson = new JSONObject(sendtriggerResponse);
                        // 判断任务是否成功
                        if (sendTriggerJson.getBoolean("success")) {
                            // 从 sendtriggerResponse 中获取 prizeSendInfo 数组
                            JSONArray prizeSendInfo = sendTriggerJson.getJSONArray("prizeSendInfo");
                            // 获取 prizeName
                            String prizeName = prizeSendInfo.getJSONObject(0).getString("prizeName");
                            Log.other("我的快递💌完成[" + prizeName + "]");
                        }
                        else {
                            Log.error(TAG, "sendtrigger failed for taskId: " + taskId);
                        }
                        TimeUtil.sleep(1000);
                    }
                }
            }
        }
        catch (Throwable th) {
            Log.error(TAG, "OrdinaryTask err:");
            Log.printStackTrace(TAG, th);
        }
    }
    
    // 消费金签到
    private void signinCalendar() {
        try {
            JSONObject jo = new JSONObject(AntMemberRpcCall.signinCalendar());
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return;
            }
            boolean signed = jo.optBoolean("isSignInToday");
            if (!signed) {
                jo = new JSONObject(AntMemberRpcCall.openBoxAward());
                if (MessageUtil.checkSuccess(TAG, jo)) {
                    int amount = jo.getInt("amount");
                    int consecutiveSignInDays = jo.getInt("consecutiveSignInDays");
                    Log.other("攒消费金💰签到[坚持" + consecutiveSignInDays + "天]#获得[" + amount + "消费金]");
                }
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "signinCalendar err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 包裹游历（我的快递 → 包裹游历）自动化。
     * <p>
     * 2026-11-17 真机抓包得到的三类动作，这里实现了其中两个：
     * 1) {@code alipay.mobile.logisticsinteraction.game.parcelMap.receiveAllRewards}
     *    —— 一键领完全部包裹奖励，body 为空对象；
     * 2) {@code alipay.promoprod.task.listQuery} + {@code alipay.promoprod.applet.trigger}
     *    —— 「攒芝麻粒」任务：报名(signup) + 发奖(send) 两段式，奖励当场到账
     *    （抓到的即时发奖标志：{@code TASK_MORPHO_DETAIL.immediateClaim=true}），
     *    实测完全不需要真的去逛。
     * <p>
     * 未实现：棋局（board.signup + 走格/抽奖）。棋局要靠包裹碎片推进，
     * 碎片来自包裹与任务，抓包时碎片为 0，先不写死这块逻辑。
     */
    private static class ParcelJourney extends ModelTask {

        private static final String TAG = "ParcelJourney";

        /** 抓包得到的任务中心串（listQuery / trigger 都要求带），按用户维度固定 */
        private static final String TASK_CEN_INFO = "MZVPQ0DScvD6NjaPJzk8iE31OtnKddQY";

        private static final String RPC_RECEIVE_ALL = "alipay.mobile.logisticsinteraction.game.parcelMap.receiveAllRewards";
        private static final String RPC_QUERY_TASK_REWARDS = "alipay.mobile.logisticsinteraction.game.parcelMap.queryTaskRewards";
        private static final String RPC_QUERY_POINT_ACCOUNT = "alipay.mobile.logisticsinteraction.account.queryPointAccount";
        private static final String RPC_LIST = "alipay.promoprod.task.listQuery";
        private static final String RPC_TRIGGER = "alipay.promoprod.applet.trigger";

        private static final String FLAG_DONE = "ParcelJourney::done";

        /** 单个任务两段式之间的等待，抓包里真实点击间隔 0.3~11 秒 */
        private static final long STAGE_INTERVAL = 900L;

        /** 做完任务后等待服务端将「非直塞」裹力橙异步落入 parcelMap 待领池的间隔 */
        private static final long REWARD_SETTLE_WAIT = 1500L;

        /** 信息记录（info 日志）快照：每轮只输出一行，实例字段避免并发串写。 */
        private static final String INFO_KEY = "ParcelJourney::info";
        private int infoScanned;
        private int infoFinished;
        private int infoCanAccess;
        private int infoNeedSignUp;
        private int infoDirect;
        private int infoAttempted;
        private int infoDone;
        private int infoBeans;
        private boolean listQueryOk;


        @Override
        public String getName() {
            return "包裹游历";
        }

        @Override
        public ModelGroup getGroup() {
            return ModelGroup.MEMBER;
        }

        @Override
        public ModelFields getFields() {
            // 开关位于「会员」任务，这里不重复显示
            return new ModelFields();
        }

        @Override
        public Boolean check() {
            return true;
        }

        @Override
        public void run() {
            runFromExtension();
        }

        /** 由「会员」任务调用 */
        public static void runFromExtension() {
            new ParcelJourney().runInternal();
        }

        private void runInternal() {
            try {
                if (Status.hasFlagToday(FLAG_DONE)) {
                    Log.i("包裹游历📦[今日已处理，跳过]");
                    String info = RuntimeInfo.getInstance().getString(INFO_KEY);
                    Log.info(info.isEmpty()
                            ? "包裹游历📦[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]今日已处理;"
                            : info);
                    return;
                }
                Log.i("包裹游历📦执行开始");
                infoScanned = 0;
                infoFinished = 0;
                infoCanAccess = 0;
                infoNeedSignUp = 0;
                infoDirect = 0;
                infoAttempted = 0;
                infoDone = 0;
                infoBeans = 0;
                listQueryOk = false;
                int balanceBefore = queryPointBalance();
                // 先完成任务（奖品为「非直塞-裹力橙，needClaim=是」，完成后进入 parcelMap 待领池），
                // 再统一调 receiveAllRewards 一次性把包裹奖励与本次新产出的裹力橙全部领走。
                boolean promo = doPromoTasks();
                boolean receive = claimAllRewardsAfterTasks(promo);
                int remainingPending = queryPendingTaskRewardAmount();
                int balanceAfter = queryPointBalance();
                int actualGain = (balanceBefore >= 0 && balanceAfter >= balanceBefore)
                        ? (balanceAfter - balanceBefore) : -1;
                if (actualGain > 0) {
                    Log.other("包裹游历📦[裹力橙到账]#实得[" + actualGain + "裹力橙] 当前余额[" + balanceAfter + "]");
                }
                // 仅当任务查询成功、一键领取成功且无残余待领裹力橙时打当日标记；否则允许下轮自动补领
                if (listQueryOk && receive && remainingPending <= 0) {
                    Status.flagToday(FLAG_DONE);
                }
                Log.i("包裹游历📦执行结束" + (receive || promo ? "" : "（本轮无可领取）")
                        + (actualGain > 0 ? " 实收裹力橙+" + actualGain : "")
                        + (balanceAfter >= 0 ? " 余额=" + balanceAfter : "")
                        + (remainingPending > 0 ? " 仍有待领=" + remainingPending : ""));
                // 信息记录跟随「包裹游历」开关：本方法只在开关开启时由 AntMember 调用
                String info = "包裹游历📦[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]一键领取:"
                        + (receive ? "成功" : "未成功")
                        + (actualGain > 0 ? "(+" + actualGain + ")" : "")
                        + (balanceAfter >= 0 ? ";余额:" + balanceAfter + "裹力橙" : "")
                        + ";任务:共" + Log.n(infoScanned) + "个/已完成" + Log.n(infoFinished)
                        + "个/可报名" + Log.n(infoCanAccess) + "个/需报名" + Log.n(infoNeedSignUp)
                        + "个/直塞" + Log.n(infoDirect) + "个/可做" + Log.n(infoAttempted) + "个"
                        + ";攒芝麻粒:成功" + Log.n(infoDone) + "个/预计" + Log.n(infoBeans) + "个裹力橙;";
                RuntimeInfo.getInstance().put(INFO_KEY, info);
                Log.info(info);
            } catch (Throwable t) {
                Log.error(TAG + " 包裹游历执行异常:" + t);
            }
        }

        // ------------------------------------------------------------ 一键领包裹奖励

        /**
         * 任务完成后等待异步落账并一键领取包裹与任务裹力橙；
         * 若首轮领取后 queryTaskRewards 仍有待领余额（偶发异步延迟），最多再补领 2 次。
         */
        private boolean claimAllRewardsAfterTasks(boolean completedTasks) {
            if (completedTasks) {
                TimeUtil.sleep(REWARD_SETTLE_WAIT);
                int pending = queryPendingTaskRewardAmount();
                // 刚做完任务但待领池还没落账时，多等一次再领，避免抢在异步事件前空领
                if (pending == 0 && infoBeans > 0) {
                    TimeUtil.sleep(REWARD_SETTLE_WAIT);
                    pending = queryPendingTaskRewardAmount();
                }
                if (pending > 0) {
                    Log.i("包裹游历📦[待领任务裹力橙]#" + pending + "个，开始一键领取");
                }
            }
            boolean ok = doReceiveAll(1);
            for (int retry = 2; retry <= 3; retry++) {
                TimeUtil.sleep(completedTasks ? 1000L : 500L);
                int pendingAfter = queryPendingTaskRewardAmount();
                if (pendingAfter <= 0) {
                    break;
                }
                Log.i("包裹游历📦[待领任务裹力橙]仍有" + pendingAfter + "个未领，执行第" + retry + "次补领");
                ok |= doReceiveAll(retry);
            }
            return ok;
        }

        private boolean doReceiveAll(int round) {
            JSONObject response = rpc(RPC_RECEIVE_ALL, json());
            if (response == null) {
                return false;
            }
            boolean success = response.optBoolean("success");
            String errorCode = response.optString("errorCode");
            if (success || "S200".equals(errorCode)) {
                Log.other("包裹游历📦[一键领包裹奖励]" + (round > 1 ? "(第" + round + "次补领)" : "") + "#成功");
                return true;
            }
            Log.error("包裹游历📦[一键领包裹奖励]#未成功:" + response.optString("errorCode") + response.optString("msg"));
            return false;
        }

        /** 查询 parcelMap 待领取的任务裹力橙数量，查询失败返回 -1。 */
        private int queryPendingTaskRewardAmount() {
            try {
                JSONObject response = rpc(RPC_QUERY_TASK_REWARDS, json());
                if (response == null || (!response.optBoolean("success") && !"S200".equals(response.optString("errorCode")))) {
                    return -1;
                }
                JSONObject data = response.optJSONObject("data");
                return data == null ? 0 : data.optInt("rewardAmount", 0);
            } catch (Throwable ignored) {
                return -1;
            }
        }

        /** 查询裹力橙账户当前余额，查询失败返回 -1。 */
        private int queryPointBalance() {
            try {
                JSONObject response = rpc(RPC_QUERY_POINT_ACCOUNT, json());
                if (response == null || (!response.optBoolean("success") && !"S200".equals(response.optString("errorCode")))) {
                    return -1;
                }
                JSONObject data = response.optJSONObject("data");
                if (data == null) {
                    return -1;
                }
                String bal = data.optString("balance", "");
                return bal.isEmpty() ? -1 : Integer.parseInt(bal.trim());
            } catch (Throwable ignored) {
                return -1;
            }
        }

        // ------------------------------------------------------------ 攒芝麻粒任务

        private boolean doPromoTasks() {
            JSONObject response = rpc(RPC_LIST, json("consultAccessFlag", true, "taskCenInfo", TASK_CEN_INFO));
            if (response == null || !response.optBoolean("success")) {
                Log.error("包裹游历📦[攒芝麻粒]任务列表查询失败");
                return false;
            }
            listQueryOk = true;
            JSONArray list = response.optJSONArray("taskDetailList");
            if (list == null || list.length() == 0) {
                Log.i("包裹游历📦[攒芝麻粒]没有任务");
                return false;
            }
            int scanned = 0;
            int attempted = 0;
            int done = 0;
            for (int i = 0; i < list.length(); i++) {
                JSONObject task = list.optJSONObject(i);
                if (task == null) {
                    continue;
                }
                scanned++;
                String appletId = task.optString("taskId");
                if (appletId.isEmpty()) {
                    appletId = task.optString("appletId");
                }
                String title = taskTitle(task);
                boolean canAccess = task.optBoolean("canAccess");
                int current = task.optInt("periodCurrentCompleteNum");
                int total = task.optInt("periodTotalCompleteNum");
                if (canAccess) {
                    infoCanAccess++;
                }
                if (task.optBoolean("needSignUp")) {
                    infoNeedSignUp++;
                }
                if (total > 0 && current >= total) {
                    infoFinished++;
                    Log.i("包裹游历📦[攒芝麻粒]跳过[" + title + "] 已完成 " + current + "/" + total);
                    continue;
                }
                if (appletId.isEmpty()) {
                    continue;
                }
                // 只做「直塞」任务：immediateClaim=true 且 sendCampTriggerType=USER_TRIGGER。
                // 其余（EVENT_TRIGGER / immediateClaim=false）要真实浏览或行为，send 会被服务端拒：
                // [10000005]参数错误, promoprod不允许完成事件规则任务
                if (!"USER_TRIGGER".equals(task.optString("sendCampTriggerType")) || !isImmediateClaim(task)) {
                    Log.i("包裹游历📦[攒芝麻粒]跳过[" + title + "] 需真实浏览/行为（事件规则任务）");
                    continue;
                }
                infoDirect++;
                attempted++;
                // 先直接发奖（可能之前已报名），发不出去再走 报名 + 发奖
                if (trigger(appletId, "send")) {
                    done++;
                    infoBeans += rewardOf(task);
                    Log.other("包裹游历📦[攒芝麻粒][" + title + "]#成功(补发)");
                    continue;
                }
                if (!canAccess) {
                    Log.i("包裹游历📦[攒芝麻粒][" + title + "]今日报名次数已用完#未成功");
                    continue;
                }
                if (trigger(appletId, "signup")) {
                    TimeUtil.sleep(STAGE_INTERVAL);
                    if (trigger(appletId, "send")) {
                        done++;
                        infoBeans += rewardOf(task);
                        Log.other("包裹游历📦[攒芝麻粒][" + title + "]#成功");
                        continue;
                    }
                }
                Log.i("包裹游历📦[攒芝麻粒][" + title + "]#未成功");
            }
            infoScanned = scanned;
            infoAttempted = attempted;
            infoDone = done;
            Log.i("包裹游历📦[攒芝麻粒]本轮扫描 " + scanned + " 个任务，可做 " + attempted + " 个，成功 " + done + " 个");
            return done > 0;
        }

        private boolean trigger(String appletId, String stageCode) {
            JSONObject payload = json("appletId", appletId, "retryFlag", "true", "stageCode", stageCode, "taskCenInfo", TASK_CEN_INFO);
            JSONObject response = rpc(RPC_TRIGGER, payload);
            if (response == null) {
                return false;
            }
            JSONObject campTriggerInfo = response.optJSONObject("campTriggerInfo");
            String status = campTriggerInfo == null ? "" : campTriggerInfo.optString("status");
            if (response.optBoolean("success") && "SUCCESS".equals(status)) {
                return true;
            }
            String subMsg = response.optString("sub_msg");
            if (subMsg.isEmpty()) {
                subMsg = response.optString("msg");
            }
            String raw = response.toString();
            if (raw.length() > 400) {
                raw = raw.substring(0, 400);
            }
            Log.error("包裹游历📦[攒芝麻粒]" + appletId + " " + stageCode + " 失败:" + status + subMsg + " 响应=" + raw);
            return false;
        }

        private boolean isImmediateClaim(JSONObject task) {
            JSONObject ext = task.optJSONObject("taskExtProps");
            if (ext == null) {
                return false;
            }
            String detail = ext.optString("TASK_MORPHO_DETAIL");
            if (detail.isEmpty()) {
                return false;
            }
            try {
                return new JSONObject(detail).optBoolean("immediateClaim");
            } catch (JSONException ignored) {
                return false;
            }
        }

        /** 任务奖励数量（裹力橙），用于 info 日志统计。 */
        private static int rewardOf(JSONObject task) {
            JSONObject material = task.optJSONObject("taskMaterial");
            String rewards = material == null ? "" : material.optString("rewards", "");
            try {
                return rewards.isEmpty() ? 0 : Integer.parseInt(rewards.trim());
            } catch (Throwable ignored) {
                return 0;
            }
        }

        private String taskTitle(JSONObject task) {
            String name = task.optString("taskName");
            if (!name.isEmpty()) {
                return name;
            }
            JSONObject material = task.optJSONObject("taskMaterial");
            if (material != null) {
                String mainTitle = material.optString("taskMainTitle");
                if (!mainTitle.isEmpty()) {
                    return mainTitle;
                }
                String subTitle = material.optString("subTitle");
                if (!subTitle.isEmpty()) {
                    return subTitle;
                }
            }
            JSONArray prizes = task.optJSONArray("prizeDetailDTOList");
            if (prizes != null && prizes.length() > 0) {
                JSONObject prize = prizes.optJSONObject(0);
                if (prize != null) {
                    JSONObject base = prize.optJSONObject("prizeBaseInfoDTO");
                    if (base != null) {
                        String prizeName = base.optString("prizeName");
                        if (!prizeName.isEmpty()) {
                            return prizeName;
                        }
                    }
                }
            }
            return task.optString("taskId");
        }

        // ------------------------------------------------------------ 工具

        private JSONObject json(Object... pairs) {
            JSONObject object = new JSONObject();
            for (int i = 0; i + 1 < pairs.length; i += 2) {
                try {
                    object.put(String.valueOf(pairs[i]), pairs[i + 1]);
                } catch (JSONException ignored) {
                }
            }
            return object;
        }

        private JSONObject rpc(String method, JSONObject requestData) {
            try {
                return new JSONObject(ApplicationHook.requestString(method, new JSONArray().put(requestData).toString()));
            } catch (Throwable t) {
                Log.error(TAG + " RPC异常 " + method + ":" + t);
                try {
                    return new JSONObject("{\"success\":false}");
                } catch (JSONException ignored) {
                    return new JSONObject();
                }
            }
        }
    }
}
