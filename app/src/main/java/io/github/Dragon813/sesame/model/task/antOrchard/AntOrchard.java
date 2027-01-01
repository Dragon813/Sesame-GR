package io.github.Dragon813.sesame.model.task.antOrchard;

import io.github.Dragon813.sesame.data.ConfigV2;
import io.github.Dragon813.sesame.entity.AlipayAntForestVitalityTaskList;
import io.github.Dragon813.sesame.entity.AlipayAntOrchardDrawTaskList;
import io.github.Dragon813.sesame.entity.AlipayAntOrchardTaskList;
import io.github.Dragon813.sesame.entity.AlipayGoldenBeansTaskList;
import io.github.Dragon813.sesame.entity.AlipayMemberCreditSesameTaskList;
import io.github.Dragon813.sesame.entity.AlipayPlantScene;
import io.github.Dragon813.sesame.entity.AlipayUser;
import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.ModelGroup;
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.hook.Toast;
import io.github.Dragon813.sesame.model.base.TaskCommon;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.ChoiceModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectAndCountModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectModelField;
import io.github.Dragon813.sesame.model.task.antFarm.AntFarm;
import io.github.Dragon813.sesame.model.task.antFarm.AntFarmRpcCall;
import io.github.Dragon813.sesame.model.task.antForest.ForestChouChouLe;
import io.github.Dragon813.sesame.model.task.antGame.GameTask;
import io.github.Dragon813.sesame.model.task.antMember.AntMemberRpcCall;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.MessageUtil;
import io.github.Dragon813.sesame.util.Status;
import io.github.Dragon813.sesame.util.TaskIconUtil;
import io.github.Dragon813.sesame.util.TimeUtil;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Set;

import io.github.Dragon813.sesame.util.*;
import io.github.Dragon813.sesame.util.idMap.AntFarmDoFarmTaskListMap;
import io.github.Dragon813.sesame.model.task.antGame.TaskAlternative;
import io.github.Dragon813.sesame.model.normal.base.BaseModel;
import io.github.Dragon813.sesame.util.idMap.MiniGameTaskListMap;
import io.github.Dragon813.sesame.util.idMap.AntOrchardDrawTaskListMap;
import io.github.Dragon813.sesame.util.idMap.AntOrchardTaskListMap;
import io.github.Dragon813.sesame.util.idMap.GoldenBeansTaskListMap;
import io.github.Dragon813.sesame.util.idMap.MemberCreditSesameTaskListMap;
import io.github.Dragon813.sesame.util.idMap.PlantSceneIdMap;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

import java.util.*;

import android.content.Context;
import android.content.Intent;

public class AntOrchard extends ModelTask {
    private static final String TAG = "AntOrchard";
    private static final String NAME = "农场";
    private static final ModelGroup GROUP = ModelGroup.ORCHARD;
    private String[] wuaList;
    private String userId;

    // 任务黑名单：某些广告/外跳类任务后端不支持 finishTask 或需要前端行为配合
    //groupId或者title
    private static final Set<String> ORCHARD_TASK_BLACKLIST = new HashSet<>();

    static {
        ORCHARD_TASK_BLACKLIST.add("ORCHARD_NORMAL_KUAISHOU_MAX");  // 逛一逛快手
        ORCHARD_TASK_BLACKLIST.add("ORCHARD_NORMAL_DIAOYU1");       // 钓鱼1次
        ORCHARD_TASK_BLACKLIST.add("ZHUFANG3IN1");                  // 添加农场小组件并访问
        ORCHARD_TASK_BLACKLIST.add("逛助农好货得肥料");                        // 逛助农好货得肥料
        ORCHARD_TASK_BLACKLIST.add("12173");                        // 买好货
        ORCHARD_TASK_BLACKLIST.add("70000");                        // 逛好物最高得1500肥料（XLIGHT）
        ORCHARD_TASK_BLACKLIST.add("TOUTIAO");                      // 逛一逛今日头条
        ORCHARD_TASK_BLACKLIST.add("ORCHARD_NORMAL_ZADAN10_3000");  // 农场对对碰
        ORCHARD_TASK_BLACKLIST.add("TAOBAO2");                      // 逛一逛闲鱼
        ORCHARD_TASK_BLACKLIST.add("ORCHARD_NORMAL_JIUYIHUISHOU_VISIT");  // 旧衣服回收
        ORCHARD_TASK_BLACKLIST.add("ORCHARD_NORMAL_SHOUJISHUMAHUISHOU");  // 数码回收
        ORCHARD_TASK_BLACKLIST.add("ORCHARD_NORMAL_AQ_XIAZAI");           // 下载AQ
        ORCHARD_TASK_BLACKLIST.add("ORCHARD_NORMAL_WAIMAIMIANDAN");      // 逛一逛闪购外卖
        ORCHARD_TASK_BLACKLIST.add("逛一逛签到领现金");      // 逛一逛签到领现金
    }

    // 额外任务：广告权益肥料
    private static final String EXTRA_AD_SPACE_CODE = "BABA_FARM_EXPAND_FEEDS";                 // 扩展广告，每日最多 5 次
    private static final String FERTILIZER_PACK_SPACE_CODE = "SFLBQFDC_FEEDS_20250221144710"; // 施肥礼包广告，每日最多 50 次
    private static final String FERTILIZER_PACK_DONE_FLAG = "orchard::sflbqfdc_done";        // 施肥礼包广告达上限标记
    private static final String FERTILIZER_PACK_LIMIT_CODE = "602";                          // 施肥礼包广告达上限错误码
    private static final int EXTRA_AD_DAILY_LIMIT = 5;
    private static final int FERTILIZER_PACK_DAILY_LIMIT = 50;

    // 模型字段定义
    private IntegerModelField executeInterval;
    private BooleanModelField orchardListTask;
    private BooleanModelField AutoAntOrchardTaskList;
    private SelectModelField AntOrchardTaskList;
    private BooleanModelField orchardExtraTask;
    private BooleanModelField orchardDrawListTask;
    private BooleanModelField AutoAntOrchardDrawTaskList;
    private SelectModelField AntOrchardDrawTaskList;
    private BooleanModelField orchardSpreadManure;
    private BooleanModelField useBatchSpread;
    private ChoiceModelField spreadMode;
    private ChoiceModelField manureStopThreshold;
    private SelectAndCountModelField orchardSpreadManureSceneList;
    /**
     * 自动换种：30 元档种到 12 级 30% 后换成 20 元档（队长执行，队员到窗口停施肥）
     */
    private BooleanModelField orchardChangeSeed;
    /**
     * 限时挑战：环形轮次任务，子任务自动补足后领奖
     */
    private BooleanModelField orchardLimitedTimeChallenge;
    /**
     * 许愿 / 居民营地接管支线
     */
    private BooleanModelField orchardSubplotsTask;
    /**
     * 小队亲密度礼包：50/100/150 三档共 2000g，6 点后领
     */
    private BooleanModelField orchardTeamIntimacy;
    /**
     * 兔子自产肥料：满 50g 才收
     */
    private BooleanModelField orchardRabbitGain;
    /**
     * 回访奖励：进园后领取
     */
    private BooleanModelField orchardVisitAward;
    /**
     * 庄园互通美食：施一次肥换美食道具
     */
    private BooleanModelField orchardLinkCuisine;

    private BooleanModelField orchardPlantNew;
    private BooleanModelField drawGameCenterAward;
    private ChoiceModelField driveAnimalType;
    private SelectModelField driveAnimalList;
    private BooleanModelField batchHireAnimal;
    private SelectModelField doNotHireList;
    private SelectModelField doNotWeedingList;
    private BooleanModelField assistFriend;
    private SelectModelField assistFriendList;
    // 金豆夺宝（芭芭农场下的新玩法）
    private BooleanModelField goldenBeans;
    private BooleanModelField goldenBeansTask;
    private BooleanModelField AutoGoldenBeansTaskList;
    private SelectModelField GoldenBeansTaskList;
    private BooleanModelField GoldenBeansGameCenter;
    private BooleanModelField goldenBeanExchangeManure;
    private IntegerModelField goldenBeanDailyManureLimit;
    private IntegerModelField goldenBeanReserveManure;
    private BooleanModelField receiveOrchardGameStay;
    private BooleanModelField orchardAutoHarvest;
    private BooleanModelField orchardAutoPlant;
    private static int fertilizerProgress = 0;
    // 本轮 extraInfoGet 里的兔子自产肥料快照（-1 表示未下发）
    private static double rabbitAmount = -1;
    private static int rabbitMaxAmount = -1;
    // 换种判定所需的当前作物快照（每轮 handleTaobaoData 刷新）
    private int curSeedLevel = 0;
    private int curSeedTotalValue = 0;
    private double curSeedPercent = 0d;
    private String curSeedPriceValue = "";
    private double curSeedPrice = -1d;
    private String curSeedName = "";
    private String curSeedCode = "";
    private Boolean curSeedCanChange = null;
    private boolean curIsCaptain = false;
    // 本轮施肥停止原因（写给收尾日志，避免"突然中断看不出为什么"）
    private String spreadStopReason = null;
    // 主场景最近一次 wateringLeftTimes / 已施次数，供施满判定
    private int lastMainLeftTimes = 200;
    // 主场景最近一次施肥回包的剩余进度与单次增量（0.01% 单位），临近升级时避免批量多耗肥料
    private int lastMainRemainPoint = -1;
    private int lastMainSingleDeltaPoint = -1;
    private boolean breakthrough219TriedThisRun = false;
    /**
     * 常规施肥方式（仅控制常规/主场景，余额宝场景按设置值施肥）：设置值/常规200/超额204/超额219
     */
    private static final int SPREAD_MODE_SETTING = 0;
    private static final int SPREAD_MODE_200 = 1;
    private static final int SPREAD_MODE_204 = 2;
    private static final int SPREAD_MODE_219 = 3;
    /**
     * 道具「快速施肥20次」一次落账次数
     */
    private static final int BREAKTHROUGH_219_ITEM_TIMES = 20;
    /**
     * 主场景每日标准施肥上限与施满硬上限
     */
    private static final int MAIN_DAILY_WATER_LIMIT = 200;
    private static final int MAIN_SPREAD_TARGET_MAX = 219;
    /**
     * 219 已收工（当日道具已消耗）
     */
    private static final String FLAG_BREAKTHROUGH_219_DONE = "orchard::breakthrough219Done";
    /**
     * 219 失败（当日不再重试，避免每轮白扣 600g 兑换）
     */
    private static final String FLAG_219_FAILED_TODAY = "orchard::breakthrough219Failed";
    // 主场景最近一次查询到的肥料余额/单次消耗，用于判断能否一键施肥5次
    private int lastMainHappyPoint = -1;
    private int lastMainWateringCost = 0;
    // 余额宝场景最近一次施肥回包的肥料余额/单次消耗，用于判断能否一键施肥5次
    private int lastYebLeftHappyPoint = -1;
    private int lastYebSpreadCost = 0;
    // 余额宝场景最近一次回包的等级与等级内进度，用于计算进度增量
    private int lastYebLevel = -1;
    private double lastYebLevelProgress = -1;
    private static final ArrayList<String> enableSceneList = new ArrayList<>();
    //本轮orchardIndex响应缓存, 供农场信息记录复用, 避免重复请求
    private JSONObject lastOrchardIndexJo = null;

    @Override
    public String getName() {
        return NAME;
    }

    /**
     * 施肥进度基准（0.01% 单位），供 219 突破核对进度增量
     */
    public static int getFertilizerProgress() {
        return fertilizerProgress;
    }

    public static void setFertilizerProgress(int value) {
        fertilizerProgress = value;
    }

    @Override
    public ModelGroup getGroup() {
        return GROUP;
    }

    @Override
    public ModelFields getFields() {
        ModelFields modelFields = new ModelFields();
        modelFields.addField(executeInterval = new IntegerModelField("executeInterval", "执行间隔(毫秒)", 500, 500, null));
        modelFields.addField(orchardListTask = new BooleanModelField("orchardListTask", "农场任务", false));
        modelFields.addField(AutoAntOrchardTaskList = new BooleanModelField("AutoAntOrchardTaskList", "农场任务 | 推荐黑白名单", true));
        modelFields.addField(AntOrchardTaskList = new SelectModelField("AntOrchardTaskList", "农场任务 | 黑名单列表", new LinkedHashSet<>(), AlipayAntOrchardTaskList::getList));
        modelFields.addField(orchardExtraTask = new BooleanModelField("orchardExtraTask", "农场任务 | 额外任务", false));
        modelFields.addField(orchardSpreadManure = new BooleanModelField("orchardSpreadManure", "农场施肥 | 开启", false));
        modelFields.addField(orchardSpreadManureSceneList = new SelectAndCountModelField("orchardSpreadManureSceneList", "农场施肥 | 场景", new LinkedHashMap<>(), AlipayPlantScene::getList, "请填写每日施肥次数"));
        modelFields.addField(spreadMode = new ChoiceModelField("spreadMode", "常规施肥方式", SPREAD_MODE_SETTING, new String[]{"设置值", "常规200", "超额204", "超额219"}));
        modelFields.addField(manureStopThreshold = new ChoiceModelField("manureStopThreshold", "农场施肥 | 停止阈值", 1, new String[]{"0%", "0.01%", "0.02%", "0.03%"}));
        modelFields.addField(useBatchSpread = new BooleanModelField("useBatchSpread", "一键施肥5次", false));
        modelFields.addField(orchardChangeSeed = new BooleanModelField("orchardChangeSeed", "自动换种（30换种20）", false));
        //orchardChangeSeed.setDescription("30 元档种到 12 级 30% 后换成 10-20 元档里价值最高的一支，换完直接跳到 14 级 0.1%。\n" + "· 队长：进园 / 浇前 / 浇后 / 轮末四个检测点任一命中即换；\n" + "· 队员：浇到 30% 即停、等队长换；\n" + "· 当日换种次数用完（restChangeCount=0）或服务端 canChangeSeed=false 时自动停手。");
        modelFields.addField(orchardAutoHarvest = new BooleanModelField("orchardAutoHarvest", "自动收果树 | 开启", false));
        modelFields.addField(orchardAutoPlant = new BooleanModelField("orchardAutoPlant", "自动种果树 | 开启", false));
        modelFields.addField(orchardRabbitGain = new BooleanModelField("orchardRabbitGain", "兔子肥料 | 满50g 收取", false));
        //orchardRabbitGain.setDescription("兔子每秒产 0.5g，满 50g 封顶。\n" + "每轮复用主流程那次 extraInfoGet 的快照判定：满 50g 才收、没满直接跳过，不额外查询；\n" + "6 点前不动，每天最多收 8 次。");
        modelFields.addField(orchardTeamIntimacy = new BooleanModelField("orchardTeamIntimacy", "小队亲密度 | 领取肥料礼包", false));
        //orchardTeamIntimacy.setDescription("队伍亲密度到 50 / 100 / 150 各领一档，合计 2000g 肥料。\n" + "亲密度每天清零重算，凌晨那几轮还是前一天的残值，所以固定等到 06:00 之后的轮次才动作；\n" + "领取回包不返数量，靠重查 totalTeamCanRewardAmount 变少确认到账。");
        modelFields.addField(orchardVisitAward = new BooleanModelField("orchardVisitAward", "回访奖励 | 开启", false));
        modelFields.addField(orchardLinkCuisine = new BooleanModelField("orchardLinkCuisine", "庄园互通美食 | 开启", false));
        //orchardLinkCuisine.setDescription("用庄园联动身份进园，施 1 次肥换一份美食道具。\n" + "与主施肥共用当日次数，排在主施肥之前执行；\n" + "开启「超额219」且只剩最后 1 次时本轮让路，不抢道具20次那一次。");
        modelFields.addField(orchardLimitedTimeChallenge = new BooleanModelField("orchardLimitedTimeChallenge", "限时挑战 | 开启", false));
        modelFields.addField(orchardSubplotsTask = new BooleanModelField("orchardSubplotsTask", "许愿/营地支线 | 开启", false));
        modelFields.addField(drawGameCenterAward = new BooleanModelField("drawGameCenterAward", "农场乐园 | 游戏宝箱", false));
        modelFields.addField(receiveOrchardGameStay = new BooleanModelField("receiveOrchardGameStay", "游戏时长任务 | 开启", false));
        modelFields.addField(orchardDrawListTask = new BooleanModelField("orchardDrawListTask", "农场抽抽乐任务", false));
        modelFields.addField(AutoAntOrchardDrawTaskList = new BooleanModelField("AutoAntOrchardDrawTaskList", "农场抽抽乐任务 | 推荐黑白名单", true));
        modelFields.addField(AntOrchardDrawTaskList = new SelectModelField("AntOrchardDrawTaskList", "农场抽抽乐任务 | 黑名单列表", new LinkedHashSet<>(), AlipayAntOrchardDrawTaskList::getList));
        modelFields.addField(assistFriend = new BooleanModelField("assistFriend", "分享助力 | 开启", false));
        modelFields.addField(assistFriendList = new SelectModelField("assistFriendList", "分享助力 | 好友列表", new LinkedHashSet<>(), AlipayUser::getList));
        modelFields.addField(goldenBeans = new BooleanModelField("goldenBeans", "金豆夺宝 | 开启", false));
        modelFields.addField(goldenBeansTask = new BooleanModelField("goldenBeansTask", "金豆完成任务领奖 | 开启", false));
        modelFields.addField(AutoGoldenBeansTaskList = new BooleanModelField("AutoGoldenBeansTaskList", "金豆任务 | 推荐黑白名单", true));
        modelFields.addField(GoldenBeansTaskList = new SelectModelField("GoldenBeansTaskList", "金豆任务 | 黑名单列表", new LinkedHashSet<>(), AlipayGoldenBeansTaskList::getList));
        modelFields.addField(GoldenBeansGameCenter = new BooleanModelField("GoldenBeansGameCenter", "农场金豆乐园 | 游戏宝箱", false));
        modelFields.addField(goldenBeanExchangeManure = new BooleanModelField("goldenBeanExchangeManure", "金豆夺宝 | 肥料换金豆", false));
        modelFields.addField(goldenBeanDailyManureLimit = new IntegerModelField("goldenBeanDailyManureLimit", "金豆夺宝 | 当日兑换肥料上限(0不限制)", 0, 0, null));
        modelFields.addField(goldenBeanReserveManure = new IntegerModelField("goldenBeanReserveManure", "金豆夺宝 | 剩余肥料下限(0不限制)", 0, 0, null));

        // 设置页分组：父开关开启时展开子项，关闭时收起
        modelFields.bindParent("orchardListTask", "AutoAntOrchardTaskList", "AntOrchardTaskList", "orchardExtraTask");
        modelFields.bindParent("orchardDrawListTask", "AutoAntOrchardDrawTaskList", "AntOrchardDrawTaskList");
        modelFields.bindParent("assistFriend", "assistFriendList");
        modelFields.bindParent("goldenBeans", "goldenBeansTask", "AutoGoldenBeansTaskList", "GoldenBeansTaskList", "GoldenBeansGameCenter", "goldenBeanExchangeManure", "goldenBeanDailyManureLimit", "goldenBeanReserveManure");
        modelFields.bindParent("orchardSpreadManure", "orchardSpreadManureSceneList", "spreadMode", "manureStopThreshold", "useBatchSpread", "orchardChangeSeed");

        return modelFields;
    }

    @Override
    public Boolean check() {
        // 假设TaskCommon.IS_ENERGY_TIME存在
        // 如果没有这个字段，可以注释掉或创建
        if (TaskCommon.IS_ENERGY_TIME) {
            Log.farm("任务暂停⏸️芭芭农场:当前为只收能量时间");
            return false;
        }
        return true;
    }

    @Override
    public void run() {
        try {
            super.startTask();
            userId = UserIdMap.getCurrentUid();
            if (!checkOrchardOpen()) {
                return;
            }
            // 换种检测点 A：进园（换种不吃施肥次数，当天浇完也能换）
            tryChangeSeed("进园");

            //初始任务列表
            if (!Status.hasFlagToday("BlackList::initAntOrchard")) {
                initAntOrchardTaskListMap(orchardListTask.getValue(), orchardDrawListTask.getValue(), goldenBeansTask.getValue(), AutoAntOrchardTaskList.getValue(), AutoAntOrchardDrawTaskList.getValue(), AutoGoldenBeansTaskList.getValue());
                Status.flagToday("BlackList::initAntOrchard");
            }
            // 额外信息获取（每日肥料包 + 兔子存量快照）
            extraInfoGet();
            // 兔子自产肥料：只吃上面那份快照，满了才收、没满零请求
            if (orchardRabbitGain.getValue()) {
                try {
                    OrchardRabbitGain.collect(rabbitAmount, rabbitMaxAmount);
                } catch (Throwable t) {
                    Log.i(TAG, "兔子肥料 err:");
                    Log.printStackTrace(TAG, t);
                }
            }

            // 庄园互通美食：独立开关，排在主施肥之前，先把自己那 1 次用掉；未开「农场施肥」不做任何施肥任务
            if (orchardLinkCuisine.getValue() && Boolean.TRUE.equals(orchardSpreadManure.getValue())) {
                try {
                    FarmOrchardLink.start(userId, reserveLastWateringFor219());
                } catch (Throwable t) {
                    Log.i(TAG, "互通美食 err:");
                    Log.printStackTrace(TAG, t);
                }
            }

            // 执行农场任务
            if (orchardListTask.getValue()) {
                orchardListTask();
                // 额外任务：领取广告权益肥料并补做肥料任务
                if (orchardExtraTask.getValue()) {
                    orchardExtraTask();
                }
            }

            // 小队亲密度礼包：独立开关，内部 6 点门禁，6 点前零请求
            if (orchardTeamIntimacy.getValue()) {
                try {
                    OrchardTeamIntimacy.claim(userId);
                } catch (Throwable t) {
                    Log.i(TAG, "小队亲密度 err:");
                    Log.printStackTrace(TAG, t);
                }
            }

            // 执行施肥逻辑：未开「农场施肥」时不做任何施肥
            if (Boolean.TRUE.equals(orchardSpreadManure.getValue())) {
                orchardSpreadManure();
            }
            // 限时挑战：独立开关，子任务含施肥，必须在主施肥之后跑，用剩下的次数
            if (orchardLimitedTimeChallenge.getValue()) {
                try {
                    limitedTimeChallenge();
                } catch (Throwable t) {
                    Log.i(TAG, "限时挑战 err:");
                    Log.printStackTrace(TAG, t);
                }
            }

            // 助农刮卡领证书（今日施肥>1次且助农活动存在时自动执行，每日一次）
            supportAgriDrawAndClaim();

            // 好友助力
            if (assistFriend.getValue()) {
                orchardAssistFriend();
            }

            // 金豆夺宝：签到 完成任务 金豆乐园 肥料换金豆
            if (goldenBeans.getValue()) {
                GoldenBean GoldenBean = new GoldenBean();
                GoldenBean.run(goldenBeansTask.getValue(), GoldenBeansTaskList.getValue(), GoldenBeansGameCenter.getValue(), goldenBeanExchangeManure.getValue(), goldenBeanReserveManure.getValue(), goldenBeanDailyManureLimit.getValue());
            } else if (goldenBeansTask.getValue()) {
                // 仅开启「金豆完成任务领奖」时，补跑一次只领奖（补领已完成未领取的金豆，不重复做任务）
                GoldenBean.runClaimOnly();
            }

            // 执行农场抽抽乐任务
            if (orchardDrawListTask.getValue()) {
                orchardDrawListTask();
            }

            // 完成游戏时长任务: 极速模拟游玩悬浮球游戏领肥料
            if (receiveOrchardGameStay.getValue()) {
                AntOrchardGameStayTask.execute();
            }

            // 回访奖励：独立开关，领奖类，与施肥次数无关
            if (orchardVisitAward.getValue()) {
                try {
                    OrchardVisitAward.claim(userId);
                } catch (Throwable t) {
                    Log.i(TAG, "回访奖励 err:");
                    Log.printStackTrace(TAG, t);
                }
            }
            // 许愿 / 营地支线：独立开关
            if (orchardSubplotsTask.getValue()) {
                try {
                    querySubplotsActivity("WISH");
                    querySubplotsActivity("CAMP_TAKEOVER");
                } catch (Throwable t) {
                    Log.i(TAG, "许愿/营地支线 err:");
                    Log.printStackTrace(TAG, t);
                }
            }

            // 农场信息记录
            orchardInfo();


        } catch (Throwable t) {
            Log.error(TAG, "start.run err:");
            Log.printStackTrace(TAG, t);
        }
    }


    /**
     * 去掉double末尾多余的.0
     */
    private static String trimDouble(double d) {
        if (d == Math.rint(d) && !Double.isInfinite(d)) {
            return Long.toString((long) d);
        }
        return Double.toString(d);
    }

    /**
     * 农场(芭芭农场)信息记录(信息记录): 复用本轮orchardIndex响应及其taobaoData, 读不到的字段以空格占位
     */
    private void orchardInfo() {
        Integer happyPoint = null;
        Integer wateringLeftTimes = null;
        String seedName = "";
        String seedSubTitle = "";
        String stageName = "";
        Integer stageLevel = null;
        Integer stageMaxLevel = null;
        Integer currentProgress = null;
        Integer totalProgress = null;
        Integer exchangeCount = null;
        Boolean canExchange = null;
        Integer smashedEggs = null;
        Integer eggLimit = null;
        Integer unsmashedEggs = null;
        try {
            JSONObject jo = lastOrchardIndexJo;
            if (jo == null) {
                Log.info("芭芭农场🌳[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]未获取到首页数据");
                return;
            }
            JSONObject goldenEggInfo = jo.optJSONObject("goldenEggInfo");
            if (goldenEggInfo != null) {
                if (goldenEggInfo.has("smashedGoldenEggs")) {
                    smashedEggs = goldenEggInfo.optInt("smashedGoldenEggs");
                }
                if (goldenEggInfo.has("goldenEggLimit")) {
                    eggLimit = goldenEggInfo.optInt("goldenEggLimit");
                }
                if (goldenEggInfo.has("unsmashedGoldenEggs")) {
                    unsmashedEggs = goldenEggInfo.optInt("unsmashedGoldenEggs");
                }
            }
            String taobaoDataStr = jo.optString("taobaoData", "");
            if (!taobaoDataStr.isEmpty()) {
                JSONObject taobaoData = new JSONObject(taobaoDataStr);
                JSONObject gameInfo = taobaoData.optJSONObject("gameInfo");
                if (gameInfo != null) {
                    JSONObject accountInfo = gameInfo.optJSONObject("accountInfo");
                    if (accountInfo != null) {
                        if (accountInfo.has("happyPoint")) {
                            happyPoint = accountInfo.optInt("happyPoint");
                        }
                        if (accountInfo.has("wateringLeftTimes")) {
                            wateringLeftTimes = accountInfo.optInt("wateringLeftTimes");
                        }
                    }
                    JSONObject plantInfo = gameInfo.optJSONObject("plantInfo");
                    if (plantInfo != null) {
                        if (plantInfo.has("canExchange")) {
                            canExchange = plantInfo.optBoolean("canExchange");
                        }
                        if (plantInfo.has("exchangeCount")) {
                            exchangeCount = plantInfo.optInt("exchangeCount");
                        }
                        JSONObject seedStage = plantInfo.optJSONObject("seedStage");
                        if (seedStage != null) {
                            seedName = seedStage.optString("seedName", "");
                            seedSubTitle = seedStage.optString("seedSubTitle", "");
                            stageName = seedStage.optString("stageName", "");
                            if (seedStage.has("stageLevel")) {
                                stageLevel = seedStage.optInt("stageLevel");
                            }
                            if (seedStage.has("stageMaxLevel")) {
                                stageMaxLevel = seedStage.optInt("stageMaxLevel");
                            }
                            if (seedStage.has("currentProgress")) {
                                currentProgress = seedStage.optInt("currentProgress");
                            }
                            if (seedStage.has("totalProgress")) {
                                totalProgress = seedStage.optInt("totalProgress");
                            }
                        }
                    }
                }
            }
        } catch (Throwable th) {
            Log.error(TAG, "orchardInfo 解析失败:");
            Log.printStackTrace(TAG, th);
        }
        String exchangeText;
        if (canExchange == null) {
            exchangeText = " ";
        } else if (canExchange) {
            exchangeText = "可兑换(已兑" + Log.n(exchangeCount) + "次)";
        } else {
            exchangeText = "未成熟";
        }
        Log.info("芭芭农场🌳[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "][" + seedName + seedSubTitle + "]" + stageName + "(" + Log.n(stageLevel) + "/" + Log.n(stageMaxLevel) + "级)进度" + Log.n(currentProgress) + "/" + Log.n(totalProgress) + ";肥料" + Log.n(happyPoint) + ";今日可施肥" + Log.n(wateringLeftTimes) + "次;金蛋" + Log.n(smashedEggs) + "/" + Log.n(eggLimit) + "(待砸" + Log.n(unsmashedEggs) + ");" + exchangeText + ";");
    }

    /**
     * 检查农场是否已开启
     */
    private boolean checkOrchardOpen() {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.orchardIndex());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return false;
            }

            if (!jo.optBoolean("userOpenOrchard")) {
                getEnableField().setValue(false);
                Log.record("请先开启芭芭农场！");
                return false;
            }

            // 处理七日礼包
            if (jo.has("lotteryPlusInfo")) {
                drawLotteryPlus(jo.getJSONObject("lotteryPlusInfo"));
            }

            //获取场景列表
            initPlantScene(jo);

            // 处理可用场景列表
            handleEnableScenes(jo);

            // 子场景活动：PK(BATTLE_V2)查询的同时确认对战结果领肥料
            querySubplotsActivity("BATTLE_V2");

            // 处理淘宝数据（果树状态）
            handleTaobaoData(jo.getString("taobaoData"));

            // 队伍角色：teamMembers 里 self=true && captain=true 即队长（供换种/让路判定）
            curIsCaptain = false;
            JSONArray teamMembers = jo.optJSONArray("teamMembers");
            if (teamMembers != null) {
                for (int i = 0; i < teamMembers.length(); i++) {
                    JSONObject member = teamMembers.optJSONObject(i);
                    if (member != null && member.optBoolean("self", false) && member.optBoolean("captain", false)) {
                        curIsCaptain = true;
                        break;
                    }
                }
            }

            // 处理金蛋
            if (drawGameCenterAward.getValue()) {
                JSONObject goldenEggInfo = jo.optJSONObject("goldenEggInfo");
                if (goldenEggInfo != null) {
                    int unsmashedGoldenEggs = goldenEggInfo.optInt("unsmashedGoldenEggs");
                    int limit = goldenEggInfo.optInt("goldenEggLimit");
                    int smashed = goldenEggInfo.optInt("smashedGoldenEggs");

                    if (unsmashedGoldenEggs > 0) {
                        // 现成的蛋先砸了
                        smashedGoldenEgg(unsmashedGoldenEggs);
                    } else {
                        int remain = limit - smashed;
                        if (remain > 0) {
                            GameTask.Orchard_ncscc.report("农场", remain);
                        }
                    }
                }
                queryOptionalPlay();
            }
            // 处理返访奖励

            lastOrchardIndexJo = jo;
            return true;
        } catch (Throwable t) {
            Log.error(TAG, "orchardIndex err:");
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    /**
     * 角色缓存兜底：teamMembers 缺失时用亲密度查询落下的队长标记
     */
    private boolean isTeamCaptainFromCache() {
        return userId != null && !userId.isEmpty() && Boolean.TRUE.equals(Status.hasFlagToday(OrchardTeamIntimacy.roleTag(true, userId)));
    }

    /**
     * 角色缓存兜底：队员标记
     */
    private boolean isTeamMemberFromCache() {
        return userId != null && !userId.isEmpty() && Boolean.TRUE.equals(Status.hasFlagToday(OrchardTeamIntimacy.roleTag(false, userId)));
    }

    /**
     * 自动换种是否开启（单开关，默认关；目标档位固定 10-20 元档）
     */
    private boolean changeSeedEnabled() {
        return Boolean.TRUE.equals(orchardChangeSeed.getValue());
    }

    /**
     * 常规施肥方式（设置值/常规200/超额204/超额219），仅用于常规/主场景
     */
    private int spreadModeValue() {
        try {
            Integer mode = spreadMode == null ? null : spreadMode.getValue();
            return mode == null ? SPREAD_MODE_SETTING : mode;
        } catch (Throwable t) {
            return SPREAD_MODE_SETTING;
        }
    }

    /**
     * 常规施肥方式选择固定档位（常规200/超额204/超额219）时，主场景自动纳入施肥、不要求场景设置
     */
    private boolean isFixedSpreadMode() {
        return spreadModeValue() != SPREAD_MODE_SETTING;
    }

    /**
     * 主场景施满目标次数：固定档位直接取 200/204/219，设置值取主场景配置次数并按 219 封顶。
     * 设置值模式未配置主场景或次数无效时返回 -1。
     */
    private int mainSpreadTarget() {
        int mode = spreadModeValue();
        if (mode == SPREAD_MODE_200) {
            return 200;
        }
        if (mode == SPREAD_MODE_204) {
            return 204;
        }
        if (mode == SPREAD_MODE_219) {
            return 219;
        }
        Integer limit = orchardSpreadManureSceneList == null ? null : orchardSpreadManureSceneList.get("main");
        if (limit == null || limit <= 0) {
            return -1;
        }
        return Math.min(limit, MAIN_SPREAD_TARGET_MAX);
    }

    /**
     * 219 道具模式是否应为道具保留最后 1 次施肥。
     * 条件：主场景目标 > 204（需要道具20次）、当日道具尚未使用/未失败、主账号剩余次数 <= 1（含 0）。
     * 查询失败按「不让路」处理，不因一次 RPC 异常改变策略。
     */
    private boolean reserveLastWateringFor219() {
        if (mainSpreadTarget() <= 204 || Status.hasFlagToday(FLAG_BREAKTHROUGH_219_DONE) || Status.hasFlagToday(FLAG_219_FAILED_TODAY)) {
            return false;
        }
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.orchardSyncIndex());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return false;
            }
            JSONObject accountInfo = jo.optJSONObject("farmMainAccountInfo");
            if (accountInfo == null) {
                return false;
            }
            return accountInfo.optInt("wateringLeftTimes", 200) <= 1;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 换种检测点（进园 / 浇前 / 浇后 / 轮末）：条件不满足时纯本地返回，零请求。
     * 目标档位固定 10-20 元档；身份判定不出来时按普通账号继续浇，不会停死在进度上。
     */
    private boolean tryChangeSeed(String where) {
        try {
            if (!changeSeedEnabled()) {
                return false;
            }
            boolean captain = curIsCaptain || isTeamCaptainFromCache();
            boolean changed = OrchardChangeSeed.changeSeedIfNeeded(captain, curSeedLevel, curSeedTotalValue, curSeedPercent, curSeedPriceValue, curSeedPrice, curSeedName, curSeedCode, 10, curSeedCanChange);
            if (changed) {
                // 换种后进度与消耗档位都变了，旧的剩余进度/单次增量快照作废
                lastMainRemainPoint = -1;
                lastMainSingleDeltaPoint = -1;
            }
            return changed;
        } catch (Throwable t) {
            Log.i(TAG, "tryChangeSeed err(" + where + "):");
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    /**
     * 队员让路：进度已到换种窗口就停，再浇纯属浪费次数，留给队长下一轮换（每天只提示一次）。
     */
    private boolean memberShouldWait() {
        try {
            if (!changeSeedEnabled()) {
                return false;
            }
            if (curIsCaptain || isTeamCaptainFromCache() || !isTeamMemberFromCache()) {
                return false;
            }
            boolean shouldWait = OrchardChangeSeed.reachChangeLevel(curSeedLevel) && OrchardChangeSeed.inChangeWindow(curSeedTotalValue, curSeedPercent);
            if (shouldWait && !Status.hasFlagToday("orchardMain::memberWait")) {
                Status.flagToday("orchardMain::memberWait");
                Log.record("芭芭农场💩施肥[队员已到" + String.format(Locale.US, "%.2f", OrchardChangeSeed.percentOf(curSeedTotalValue, curSeedPercent)) + "%][等待队长换种]");
            }
            return shouldWait;
        } catch (Throwable t) {
            return false;
        }
    }

    //乐园限定活动
    private void queryOptionalPlay() {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.queryOptionalPlay());
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return;
            }
            if (!jo.has("taskTriggerPlayInfo")) {
                return;
            }
            JSONObject taskTriggerPlayInfo = jo.optJSONObject("taskTriggerPlayInfo");
            if (!taskTriggerPlayInfo.has("taskList")) {
                return;
            }
            JSONArray taskList = taskTriggerPlayInfo.getJSONArray("taskList");
            for (int j = 0; j < taskList.length(); j++) {
                JSONObject task = taskList.getJSONObject(j);
                String taskType = task.getString("taskType");
                String taskStatus = task.getString("taskStatus");
                String sceneCode = task.getString("sceneCode");
                int alreadyReceiveAwardCount = task.optInt("alreadyReceiveAwardCount");
                int awardCount = task.optInt("awardCount");
                int awardCountForReceive = awardCount - alreadyReceiveAwardCount;
                JSONObject bizInfo = task.getJSONObject("bizInfo");
                String title = bizInfo.getString("title");
                if (taskStatus.equals("FINISHED")) {
                    if (awardCountForReceive > 0) {
                        JSONObject joReceived = new JSONObject(AntOrchardRpcCall.receiveTaskAwardantorchard(awardCountForReceive, sceneCode, taskType));
                        if (MessageUtil.checkSuccess(TAG, joReceived)) {
                            int incAwardCount = joReceived.optInt("incAwardCount");
                            JSONObject taskConfigResultVO = joReceived.optJSONObject("taskConfigResultVO");
                            String awardType = taskConfigResultVO.getString("awardType");
                            Log.farm("农场乐园🎖️领取[" + title + "]奖励[" + awardType + "*" + incAwardCount + "]");
                        }
                    }
                }
            }
        } catch (Throwable th) {
            Log.error(TAG, "queryOptionalPlay err:");
            Log.printStackTrace(TAG, th);
        }
    }

    public static void initAntOrchardTaskListMap(boolean orchardListTask, boolean orchardDrawListTask, boolean goldenBeansTask, boolean AutoAntOrchardTaskList, boolean AutoAntOrchardDrawTaskList, boolean AutoGoldenBeansTaskList) {
        try {
            //初始化AntOrchardTaskListMap
            AntOrchardTaskListMap.load();
            // 1. 定义黑名单（需要添加的任务）和白名单（需要移除的任务）
            Set<String> blackList = new HashSet<>();
            blackList.add("完成1笔旧衣回收");
            blackList.add("逛助农好货得肥料");
            blackList.add("逛一逛快手");
            blackList.add("下载蚂蚁阿福看健康攻略");
            blackList.add("逛一逛签到领现金");
            blackList.add("钓鱼1次");
            blackList.add("逛一逛闪购外卖");
            blackList.add("完成1单手机数码回收");
            blackList.add("逛好物最高得1500肥料");
            // 可继续添加更多黑名单任务

            Set<String> whiteList = new HashSet<>();// 从黑名单中移除该任务
            // 可继续添加更多白名单任务
            for (String task : blackList) {
                AntOrchardTaskListMap.add(task, "");
            }

            if (orchardListTask) {
                String result = AntOrchardRpcCall.orchardListTask();
                JSONObject jo = new JSONObject(result);
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    JSONArray taskArray = jo.getJSONArray("taskList");
                    for (int i = 0; i < taskArray.length(); i++) {
                        jo = taskArray.getJSONObject(i);
                        JSONObject displayConfig = jo.optJSONObject("taskDisplayConfig");
                        if (displayConfig.has("title")) {
                            String title = displayConfig.optString("title");
                            AntOrchardTaskListMap.add(title, TaskIconUtil.extractIcon(displayConfig));
                        }
                    }
                }
                //保存任务到配置文件
                AntOrchardTaskListMap.save();
                Log.record("同步任务🉑芭芭农场肥料任务列表");

                //自动按模块初始化设定调整黑名单和白名单
                if (AutoAntOrchardTaskList) {
                    // 初始化黑白名单（使用集合统一操作）
                    ConfigV2 config = ConfigV2.INSTANCE;
                    ModelFields AntOrchard = config.getModelFieldsMap().get("AntOrchard");
                    SelectModelField AntOrchardTaskList = (SelectModelField) AntOrchard.get("AntOrchardTaskList");
                    if (AntOrchardTaskList == null) {
                        return;
                    }

                    // 2. 批量添加黑名单任务（确保存在）
                    Set<String> currentValues = AntOrchardTaskList.getValue();//该处直接返回列表地址
                    if (currentValues != null) {
                        for (String task : blackList) {
                            if (!currentValues.contains(task)) {
                                AntOrchardTaskList.add(task, 0);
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
                        Log.record("黑白名单🈲芭芭农场肥料任务自动设置: " + AntOrchardTaskList.getValue());
                    } else {
                        Log.record("农场肥料任务黑白名单设置失败");
                        Log.error("农场肥料任务黑白名单设置失败");
                    }
                }
            }

            //初始化AntOrchardDrawTaskListMap
            AntOrchardDrawTaskListMap.load();
            // 1. 定义黑名单（需要添加的任务）和白名单（需要移除的任务）
            blackList = new HashSet<>();
            blackList.add("去完成2个居民订单");
            blackList.add("去完成20个居民订单");
            blackList.add("去完成50个居民订单");
            blackList.add("花园世界任意充值一笔");
            // 可继续添加更多黑名单任务

            whiteList = new HashSet<>();// 从黑名单中移除该任务
            // 可继续添加更多白名单任务
            for (String task : blackList) {
                AntOrchardDrawTaskListMap.add(task, "");
            }

            if (orchardDrawListTask) {
                String result = AntOrchardRpcCall.orchardDrawListTask();
                JSONObject jo = new JSONObject(result);
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    JSONArray taskInfoList = jo.getJSONArray("taskInfoList");
                    for (int i = 0; i < taskInfoList.length(); i++) {
                        JSONObject taskInfo = taskInfoList.getJSONObject(i);
                        JSONObject taskBaseInfo = taskInfo.getJSONObject("taskBaseInfo");
                        JSONObject bizInfo = new JSONObject(taskBaseInfo.getString("bizInfo"));
                        String taskName = bizInfo.getString("title");
                        AntOrchardDrawTaskListMap.add(taskName, TaskIconUtil.extractIcon(bizInfo));
                    }
                }
                //保存任务到配置文件
                AntOrchardDrawTaskListMap.save();
                Log.record("同步任务🉑芭芭农场抽抽乐任务列表");

                //自动按模块初始化设定调整黑名单和白名单
                if (AutoAntOrchardDrawTaskList) {
                    // 初始化黑白名单（使用集合统一操作）
                    ConfigV2 config = ConfigV2.INSTANCE;
                    ModelFields AntOrchard = config.getModelFieldsMap().get("AntOrchard");
                    SelectModelField AntOrchardDrawTaskList = (SelectModelField) AntOrchard.get("AntOrchardDrawTaskList");
                    if (AntOrchardDrawTaskList == null) {
                        return;
                    }

                    // 2. 批量添加黑名单任务（确保存在）
                    Set<String> currentValues = AntOrchardDrawTaskList.getValue();//该处直接返回列表地址
                    if (currentValues != null) {
                        for (String task : blackList) {
                            if (!currentValues.contains(task)) {
                                AntOrchardDrawTaskList.add(task, 0);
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
                        Log.record("黑白名单🈲芭芭农场抽抽乐任务自动设置: " + AntOrchardDrawTaskList.getValue());
                    } else {
                        Log.record("农场抽抽乐任务黑白名单设置失败");
                        Log.error("农场抽抽乐任务黑白名单设置失败");
                    }
                }
            }


            //初始化GoldenBeansTaskListMap
            GoldenBeansTaskListMap.load();
            // 1. 定义黑名单（需要添加的任务）和白名单（需要移除的任务）
            blackList = new HashSet<>();
            blackList.add("逛一逛快手");
            blackList.add("到店支付1笔");
            blackList.add("四季物语合成20次");
            blackList.add("余额宝攒钱满1000元");
            blackList.add("线上支付1笔");
            blackList.add("逛一逛淘宝拍照");
            blackList.add("每日福利：肥料兑换支金豆");
            blackList.add("逛一逛淘宝闪购");
            blackList.add("支付宝旧衣回收1次");

            // 可继续添加更多黑名单任务

            whiteList = new HashSet<>();// 从黑名单中移除该任务
            // 可继续添加更多白名单任务
            for (String task : blackList) {
                GoldenBeansTaskListMap.add(task, "");
            }

            if (goldenBeansTask) {
                String indexStr = GoldenBeanRpcCall.index();
                JSONObject index = new JSONObject(indexStr);
                if (!MessageUtil.checkResultCode(TAG, index)) {
                    return;
                }
                if (index.has("taskList")) {
                    JSONArray taskList = index.getJSONArray("taskList");
                    for (int i = 0; i < taskList.length(); i++) {
                        JSONObject taskInfo = taskList.getJSONObject(i);
                        JSONObject taskDisplayConfig = taskInfo.getJSONObject("taskDisplayConfig");
                        String title = taskDisplayConfig.getString("title");
                        GoldenBeansTaskListMap.add(title, TaskIconUtil.extractIcon(taskDisplayConfig));
                    }
                }

                if (index.has("farmTaskList")) {
                    JSONArray taskList = index.getJSONArray("farmTaskList");
                    for (int i = 0; i < taskList.length(); i++) {
                        JSONObject taskInfo = taskList.getJSONObject(i);
                        JSONObject taskDisplayConfig = taskInfo.getJSONObject("taskDisplayConfig");
                        String title = taskDisplayConfig.getString("title");
                        GoldenBeansTaskListMap.add(title, TaskIconUtil.extractIcon(taskDisplayConfig));
                    }
                }


                //保存任务到配置文件
                GoldenBeansTaskListMap.save();
                Log.record("同步任务🉑芭芭农场金豆任务列表");

                //自动按模块初始化设定调整黑名单和白名单
                if (AutoGoldenBeansTaskList) {
                    // 初始化黑白名单（使用集合统一操作）
                    ConfigV2 config = ConfigV2.INSTANCE;
                    ModelFields AntOrchard = config.getModelFieldsMap().get("AntOrchard");
                    SelectModelField GoldenBeansTaskList = (SelectModelField) AntOrchard.get("GoldenBeansTaskList");
                    if (GoldenBeansTaskList == null) {
                        return;
                    }

                    // 2. 批量添加黑名单任务（确保存在）
                    Set<String> currentValues = GoldenBeansTaskList.getValue();//该处直接返回列表地址
                    if (currentValues != null) {
                        for (String task : blackList) {
                            if (!currentValues.contains(task)) {
                                GoldenBeansTaskList.add(task, 0);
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
                        Log.record("黑白名单🈲芭芭农场金豆任务自动设置: " + GoldenBeansTaskList.getValue());
                    } else {
                        Log.record("农场金豆任务黑白名单设置失败");
                        Log.error("农场金豆任务黑白名单设置失败");
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "initAntOrchardTaskListMap err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 处理可用场景列表
     */

    public static void initPlantScene(JSONObject jo) {
        try {
            JSONArray sceneArray = jo.getJSONArray("enableSwitchSceneList");
            if (sceneArray == null) {
                return;
            }
            PlantSceneIdMap.load();
            for (int i = 0; i < sceneArray.length(); i++) {
                String scene = sceneArray.getString(i);
                PlantSceneIdMap.add(scene, scene);
            }
            PlantSceneIdMap.save();
        } catch (Throwable t) {
            Log.error(TAG, "initPlantScene err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void handleEnableScenes(JSONObject jo) {
        try {

            JSONArray sceneArray = jo.getJSONArray("enableSwitchSceneList");
            enableSceneList.clear();
            for (int i = 0; i < sceneArray.length(); i++) {
                String scene = sceneArray.getString(i);
                enableSceneList.add(scene);

                // 主场景处理
                if ("main".equals(scene)) {
                    if (jo.getString("currentPlantScene").equals(scene) || switchPlantScene(PlantScene.main)) {
                        // 处理限时挑战活动
                    }
                }

                // 余额宝场景处理
                if ("yeb".equals(scene)) {
                    JSONObject yebInfo = jo.getJSONObject("yebSceneActivityInfo");
                    if ("NOT_PLANTED".equals(yebInfo.getString("yebSceneStatus"))) {
                        enableSceneList.remove(scene);
                    } else if (yebInfo.optBoolean("revenueNotReceived")) {
                        queryYebRevenueDetail();
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "handleEnableScenes err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 处理淘宝数据（果树生长状态）
     * <p>三种形态：成熟（可兑换）→ 收获并补种；未种植（没有 seedStage）→ 补种；已种植未成熟 → 不动。
     * 同时把换种判定所需的等级/进度/档位/货态缓存下来，避免重复请求。
     */
    private void handleTaobaoData(String taobaoData) {
        try {
            JSONObject jo = new JSONObject(taobaoData);
            JSONObject gameInfo = jo.optJSONObject("gameInfo");
            JSONObject plantInfo = gameInfo == null ? null : gameInfo.optJSONObject("plantInfo");
            JSONObject seedStage = plantInfo == null ? null : plantInfo.optJSONObject("seedStage");
            boolean teamPlant = plantInfo != null && plantInfo.optBoolean("teamPlant", false);

            // 换种快照：服务端百分比优先，缺失时由 OrchardChangeSeed 按等级内点数换算兜底
            if (seedStage != null) {
                curSeedLevel = seedStage.optInt("stageLevel", 0);
                curSeedTotalValue = seedStage.optInt("totalValue", 0);
                curSeedPercent = seedStage.optDouble("currentLevelProgressPercentage", 0d);
                curSeedPriceValue = seedStage.optString("priceValue", "");
                curSeedPrice = OrchardChangeSeed.priceOf(seedStage);
                curSeedName = seedStage.optString("seedName", seedStage.optString("seedTitle", ""));
                curSeedCode = seedStage.optString("seedCode", "");
                JSONObject changeSeedInfo = plantInfo.optJSONObject("changeSeedInfo");
                curSeedCanChange = changeSeedInfo != null && changeSeedInfo.has("canChangeSeed") ? changeSeedInfo.optBoolean("canChangeSeed", false) : null;
            } else {
                curSeedLevel = 0;
                curSeedTotalValue = 0;
                curSeedPercent = 0d;
                curSeedPriceValue = "";
                curSeedPrice = -1d;
                curSeedName = "";
                curSeedCode = "";
                curSeedCanChange = null;
            }

            // 检查是否可兑换
            if (plantInfo != null && plantInfo.optBoolean("canExchange")) {
                Log.farm("农场果树似乎可以兑换了！");
                Toast.show("芭芭农场果树似乎可以兑换了！");
                // 自动收果树(收获逻辑不变), 开启自动种果树时收获后补种
                if (orchardAutoHarvest.getValue()) {
                    AntOrchardAutoHarvest.harvest(orchardAutoPlant.getValue(), changeSeedEnabled());
                }
            } else if (seedStage == null) {
                // 空地（含刚收获完）：组队模式下树归队伍，个人读不到种植信息，贸然下种会与队伍冲突
                if (teamPlant) {
                    Log.record("芭芭农场🌱种植[组队无个人信息][跳过]");
                } else if (Boolean.TRUE.equals(orchardAutoPlant.getValue())) {
                    Log.farm("芭芭农场🌱种植[当前未种][补种]");
                    AntOrchardAutoHarvest.autoPlant(changeSeedEnabled());
                }
            }
            // 更新施肥进度
            if (seedStage != null && seedStage.has("totalValue")) {
                fertilizerProgress = seedStage.getInt("totalValue");
            }
        } catch (Throwable t) {
            Log.error(TAG, "handleTaoBaoData err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 农场施肥逻辑
     */
    private void orchardSpreadManure() {
        spreadStopReason = null;
        breakthrough219TriedThisRun = false;
        lastMainRemainPoint = -1;
        lastMainSingleDeltaPoint = -1;
        try {
            // 硬上限兜底：服务端出现"响应成功却不返回进度"的形态时，外层不能变成无限施肥
            int maxRounds = 400;
            int round = 0;
            // 切到余额宝场景施肥过，结束后需要切回主场景，避免影响后续依赖主场景的任务
            boolean switchedToYeb = false;
            while (round++ < maxRounds) {
                boolean hasSpread = false;
                // 遍历可用场景进行施肥
                for (PlantScene scene : PlantScene.getEntries()) {
                    // 固定常规施肥档位主场景自动纳入：不要求勾选场景、不要求填次数
                    boolean sceneSelected = orchardSpreadManureSceneList.contains(scene.name()) || (isFixedSpreadMode() && scene == PlantScene.main);
                    if (enableSceneList.contains(scene.name()) && sceneSelected) {
                        // 切换场景
                        if (!switchPlantScene(scene)) {
                            Log.i(TAG, "切换种植场景失败：" + scene.name());
                            continue;
                        }
                        if (scene == PlantScene.yeb) {
                            switchedToYeb = true;
                        }
                        // 检查是否可施肥
                        if (!canSpreadManure(scene)) {
                            continue;
                        }
                        // 执行施肥
                        if (doSpreadManure(scene)) {
                            hasSpread = true;
                            break;
                        }
                    }
                }

                // 阶段礼包不会每轮都变，按轮次降频查询
                if (round % 10 == 0) {
                    querySpreadManureActivity();
                }

                // 等待间隔：每次重新随机，固定节奏太整齐
                TimeUtil.sleep(randomSpreadInterval());

                if (!hasSpread) {
                    break;
                }
            }
            // 收尾补查一次，避免最后不足 10 轮的那几次施肥漏领阶段礼包
            querySpreadManureActivity();
            // 余额宝场景施过肥则切回主场景，后续换种与其它任务都按主场景执行
            if (switchedToYeb && !switchPlantScene(PlantScene.main)) {
                Log.i(TAG, "切回主场景失败");
            }
            // 换种检测点 D（轮末）：覆盖「最后一次浇水刚好把进度送进窗口」
            tryChangeSeed("轮末");
            // 把"为什么停下"明确写出来，避免日志里只剩一串施肥记录突然中断
            if (spreadStopReason != null && !Status.hasFlagToday("orchardStop::" + spreadStopReason)) {
                Status.flagToday("orchardStop::" + spreadStopReason);
                Log.farm("芭芭农场💩施肥结束[" + spreadStopReason + "]");
            }
        } catch (Throwable t) {
            Log.error(TAG, "orchardSpreadManure err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 停止阈值（0.01% 单位）：0%→0、0.01%→1、0.02%→2、0.03%→3
     */
    private int stopThresholdPoint() {
        try {
            Integer idx = manureStopThreshold == null ? null : manureStopThreshold.getValue();
            return idx == null ? 1 : idx;
        } catch (Throwable t) {
            return 1;
        }
    }

    /**
     * 每次施肥之间的等待时长：上限 2 秒，下限取「执行间隔」配置。
     */
    private int randomSpreadInterval() {
        Integer conf = executeInterval == null ? null : executeInterval.getValue();
        int base = conf == null ? 500 : conf;
        int upper = 2000;
        int lower = Math.min(Math.max(base, 600), upper - 300);
        return lower >= upper ? upper : RandomUtil.nextInt(lower, upper + 1);
    }

    /**
     * 助农活动 periodId：后续换活动只改这里
     */
    private static final String SUPPORT_AGRI_PERIOD_ID = "ZHAOTONG_APPLE";

    /**
     * 查询主场景今日已施肥次数：200 - wateringLeftTimes（与 canSpreadManure main 分支口径一致）。
     * 读不到返回 0。
     */
    private int getTodayMainSpreadTimes() {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.orchardSyncIndex());
            if (!MessageUtil.checkResultCode(TAG, jo) || !jo.has("farmMainAccountInfo")) {
                return 0;
            }
            return 200 - jo.getJSONObject("farmMainAccountInfo").optInt("wateringLeftTimes", 200);
        } catch (Throwable t) {
            Log.error(TAG, "getTodayMainSpreadTimes err:");
            Log.printStackTrace(TAG, t);
            return 0;
        }
    }

    /**
     * 助农刮卡 + 领助农证书：今日施肥次数 > 1 且助农活动存在时执行，每次检测有可领/可刮就做（天然幂等）。
     * 刮卡优先连刮（batchDraw×5），剩余不足 5 次再单刮（draw）清零。
     */
    private void supportAgriDrawAndClaim() {
        try {
            // 门控：今日施肥次数 > 1
            int spreadTimes = getTodayMainSpreadTimes();
            if (spreadTimes <= 1) {
                return;
            }
            // 检测助农活动是否存在：果树状态 lazyIndex 响应根级带 supportAgriInfo，
            // 活动不存在时该字段整个缺失（对比 11-30 日志确认），无需单独调 querySupportAgriActivity
            JSONObject jo = new JSONObject(AntOrchardRpcCall.orchardLazyIndexForSupportAgri());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            JSONObject supportAgriInfo = jo.optJSONObject("supportAgriInfo");
            if (supportAgriInfo == null) {
                Log.i(TAG, "助农活动不存在(supportAgriInfo 缺失)");
                return;
            }
            JSONObject activity = supportAgriInfo.optJSONObject("activity");
            if (activity == null) {
                Log.i(TAG, "助农活动不存在(activity 缺失)");
                return;
            }
            String periodId = activity.optString("periodId");
            String status = activity.optString("status");
            if (!SUPPORT_AGRI_PERIOD_ID.equals(periodId) || "FINISHED".equals(status) || "END".equals(status) || "CLOSED".equals(status)) {
                Log.i(TAG, "助农活动不存在或已结束 periodId=" + periodId + " status=" + status);
                return;
            }
            String drawActivityId = activity.optString("drawActivityId");

            // 1. 领取可领的助农证书（claimable==true，领完服务端置 false，天然幂等）
            JSONObject personal = supportAgriInfo.optJSONObject("personal");
            if (personal != null) {
                JSONArray stages = personal.optJSONArray("stages");
                if (stages != null) {
                    for (int i = 0; i < stages.length(); i++) {
                        JSONObject stage = stages.optJSONObject(i);
                        if (stage == null || !stage.optBoolean("claimable")) {
                            continue;
                        }
                        String stageId = stage.optString("stageId");
                        String medalName = "";
                        int rewardAmount = 0;
                        JSONObject badge = stage.optJSONObject("badge");
                        if (badge != null) {
                            JSONObject bdi = badge.optJSONObject("badgeDisplayInfo");
                            if (bdi != null) {
                                medalName = bdi.optString("medalName");
                                rewardAmount = bdi.optInt("rewardManureAmount");
                            }
                        }
                        JSONObject claimJo = new JSONObject(AntOrchardRpcCall.claimSupportAgriReward(periodId, stageId));
                        if (MessageUtil.checkResultCode(TAG, claimJo)) {
                            Log.farm("助农证书🏅领取[" + medalName + "]#" + rewardAmount + "肥");
                        }
                        TimeUtil.sleep(800);
                    }
                }
            }

            // 2. 刮卡：连刮优先，不足再单刮；每次提交刮卡动作输出一条日志
            if (!drawActivityId.isEmpty()) {
                JSONObject enterJo = new JSONObject(AntOrchardRpcCall.enterDrawActivityGoodsDraw(drawActivityId));
                if (MessageUtil.checkSuccess(TAG, enterJo)) {
                    JSONObject drawAsset = enterJo.optJSONObject("drawAsset");
                    int blance = drawAsset == null ? 0 : drawAsset.optInt("blance");
                    while (blance >= 5) {
                        JSONObject batchJo = new JSONObject(AntOrchardRpcCall.batchDrawGoodsDraw(drawActivityId, 5));
                        if (!MessageUtil.checkSuccess(TAG, batchJo) || !batchJo.has("drawAsset")) {
                            break;
                        }
                        LinkedHashMap<String, Integer> counter = new LinkedHashMap<>();
                        JSONArray resultList = batchJo.optJSONArray("drawResultList");
                        if (resultList != null) {
                            for (int i = 0; i < resultList.length(); i++) {
                                JSONObject item = resultList.optJSONObject(i);
                                collectPrize(counter, item == null ? null : item.optJSONObject("prizeVO"));
                            }
                        }
                        logDrawBatch(5, counter);
                        blance = batchJo.getJSONObject("drawAsset").optInt("blance");
                        TimeUtil.sleep(800);
                    }
                    while (blance > 0) {
                        JSONObject drawJo = new JSONObject(AntOrchardRpcCall.drawGoodsDraw(drawActivityId));
                        if (!MessageUtil.checkSuccess(TAG, drawJo) || !drawJo.has("drawAsset")) {
                            break;
                        }
                        LinkedHashMap<String, Integer> counter = new LinkedHashMap<>();
                        collectPrize(counter, drawJo.optJSONObject("prizeVO"));
                        logDrawBatch(1, counter);
                        blance = drawJo.getJSONObject("drawAsset").optInt("blance");
                        TimeUtil.sleep(800);
                    }
                }
            }

        } catch (Throwable t) {
            Log.error(TAG, "supportAgriDrawAndClaim err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void collectPrize(LinkedHashMap<String, Integer> counter, JSONObject prizeVO) {
        try {
            if (prizeVO == null) {
                return;
            }
            String prizeName = prizeVO.optString("prizeName");
            if (prizeName == null || prizeName.isEmpty()) {
                return;
            }
            int prizeNum = prizeVO.optInt("prizeNum", 1);
            counter.merge(prizeName, prizeNum, Integer::sum);
        } catch (Throwable ignored) {
        }
    }

    private void logDrawBatch(int times, LinkedHashMap<String, Integer> counter) {
        try {
            if (counter == null || counter.isEmpty()) {
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, Integer> e : counter.entrySet()) {
                if (sb.length() > 0) sb.append(",");
                sb.append(e.getKey()).append("*").append(e.getValue());
            }
            String prefix = times > 1 ? "连刮" + times + "次" : "单刮";
            Log.farm("助农刮卡🎁" + prefix + "[" + sb + "]#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
        } catch (Throwable ignored) {
        }
    }

    /**
     * 执行施肥操作
     */
    private boolean doSpreadManure(PlantScene scene) {
        try {
            // 主场景：队员让路（进度已到 30% 就停，留给队长换种），换种检测点 B（浇前）
            if (scene == PlantScene.main) {
                if (memberShouldWait()) {
                    spreadStopReason = "队员已到换种窗口，等待队长换种";
                    return false;
                }
                tryChangeSeed("浇前");
            }
            String sceneName = scene.name();
            int mainTarget = -1;
            int mainUsed = 0;
            if (scene == PlantScene.main) {
                mainUsed = Math.max(0, MAIN_DAILY_WATER_LIMIT - lastMainLeftTimes);
                mainTarget = mainSpreadTarget();
                // 施满超过 200：目标 205-219 在剩余 20 次窗口内先走道具20连，失败后按 204 兜底
                if (mainTarget > 204) {
                    if (Status.hasFlagToday(FLAG_BREAKTHROUGH_219_DONE)) {
                        spreadStopReason = "施满今日已到顶(" + mainTarget + " 已收工)";
                        return false;
                    }
                    if (mainUsed >= mainTarget - BREAKTHROUGH_219_ITEM_TIMES && mainUsed < MAIN_DAILY_WATER_LIMIT
                            && !breakthrough219TriedThisRun && !Status.hasFlagToday(FLAG_219_FAILED_TODAY)) {
                        breakthrough219TriedThisRun = true;
                        int progressBefore = fertilizerProgress;
                        int itemCount = OrchardBreakthrough.breakthrough219();
                        if (itemCount > 0) {
                            int counted = itemCount >= 2 ? Math.min(itemCount, BREAKTHROUGH_219_ITEM_TIMES) : BREAKTHROUGH_219_ITEM_TIMES;
                            int mainBase = Math.min(mainUsed, MAIN_DAILY_WATER_LIMIT - 1);
                            int total = mainBase + counted;
                            int deltaPoint = progressBefore > 0 ? fertilizerProgress - progressBefore : -1;
                            String progressTag = deltaPoint < 0 ? "" : deltaPoint > 0 ? "[进度+" + formatPercent(deltaPoint) + "]" : "[进度未涨]";
                            Status.flagToday(FLAG_BREAKTHROUGH_219_DONE);
                            Log.farm("芭芭农场🎯突破[施" + total + "次][主施" + mainBase + "][道具" + counted + "][今日到顶]" + progressTag);
                            spreadStopReason = "施满今日已到顶(" + total + " 完成)";
                            return false;
                        }
                        // 道具未消耗（兑换失败/watering 被拦）：落当日失败标记，避免每轮都白扣 600g
                        Status.flagToday(FLAG_219_FAILED_TODAY);
                        Log.farm("芭芭农场🎯突破[道具未消耗][施满" + mainTarget + "未成][改走一键5次补到204]");
                    }
                }
            }
            String wua = getWua();
            // 一键施肥5次需要 5 倍肥料；余额只够单次时退回单次施肥，避免服务端「肥料不够」报错
            // 超过 200 的收尾步骤必须批量：201-204 用一键5次收尾，205-219 用道具20连收尾
            boolean batch;
            if (scene == PlantScene.main) {
                boolean useBatch = Boolean.TRUE.equals(useBatchSpread.getValue());
                int batchTarget = mainTarget;
                if (mainTarget > 204 && Status.hasFlagToday(FLAG_219_FAILED_TODAY)) {
                    batchTarget = 204;
                }
                // 可施肥次数>5且未进入突破200收尾窗口时，按5次施肥；否则单次补齐，避免超目标
                boolean normalBatch = useBatch && lastMainLeftTimes > 5 && batchTarget - mainUsed > 5;
                // 接近突破触发点时停止批量，避免5次步进越过目标-20/目标-5/199触发点
                int triggerPoint = -1;
                if (mainTarget > 204) {
                    triggerPoint = Status.hasFlagToday(FLAG_219_FAILED_TODAY)
                            ? MAIN_DAILY_WATER_LIMIT - 1
                            : mainTarget - BREAKTHROUGH_219_ITEM_TIMES;
                } else if (mainTarget > MAIN_DAILY_WATER_LIMIT) {
                    triggerPoint = mainTarget - 5;
                }
                if (normalBatch && triggerPoint > 0 && mainUsed < triggerPoint && mainUsed + 5 > triggerPoint) {
                    normalBatch = false;
                }
                // 剩余进度不超过单次增量时，单次就能升级，避免批量多耗肥料
                if (normalBatch && lastMainRemainPoint > 0 && lastMainSingleDeltaPoint > 0
                        && lastMainRemainPoint <= lastMainSingleDeltaPoint) {
                    normalBatch = false;
                    Log.i(TAG, "主场景剩余进度" + formatPercent(lastMainRemainPoint) + "≤单次增量" + formatPercent(lastMainSingleDeltaPoint) + "，改为单次施肥");
                }
                if (mainTarget > 204) {
                    if (Status.hasFlagToday(FLAG_219_FAILED_TODAY)) {
                        batch = mainUsed >= MAIN_DAILY_WATER_LIMIT - 1 || normalBatch;
                    } else {
                        batch = normalBatch;
                    }
                } else if (mainTarget > MAIN_DAILY_WATER_LIMIT) {
                    // 201-204：目标前 5 次窗口强制一键施肥5次，其余满足条件时按5次施肥
                    batch = mainUsed >= mainTarget - 5 || normalBatch;
                } else {
                    batch = normalBatch;
                }
            } else {
                batch = Boolean.TRUE.equals(useBatchSpread.getValue());
            }
            if (batch && scene == PlantScene.main && lastMainHappyPoint >= 0 && lastMainHappyPoint < lastMainWateringCost * 5) {
                batch = false;
                Log.i(TAG, "主场景肥料不足一键5次，改为单次施肥");
            }
            if (batch && scene == PlantScene.yeb && lastYebLeftHappyPoint >= 0 && lastYebSpreadCost > 0 && lastYebLeftHappyPoint < lastYebSpreadCost * 5) {
                batch = false;
                Log.i(TAG, "余额宝场景肥料不足一键5次，改为单次施肥");
            }
            String result = AntOrchardRpcCall.orchardSpreadManure(sceneName, batch, wua);
            JSONObject jo = new JSONObject(result);

            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return false;
            }

            // 余额宝场景回包结构与主场景不同（无 currentStage/statistics），单独解析
            if (scene == PlantScene.yeb) {
                logYebSpreadResult(jo);
                return true;
            }

            JSONObject taobaoData = new JSONObject(jo.getString("taobaoData"));
            int cost = taobaoData.getInt("currentCost");
            // 返回的 statistics.dailyAppWateringCount 是今天已施肥次数(一键5次时按5累加)
            JSONObject statistics = taobaoData.optJSONObject("statistics");
            int dailySpreadCount = statistics == null ? -1 : statistics.optInt("dailyAppWateringCount", -1);
            String dailySpreadText = dailySpreadCount >= 0 ? "已施肥" + dailySpreadCount + "次" : "";
            String nameText = "#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]";
            // 批量请求实际执行次数按消耗/单次消耗推算，服务端可能在升级/满级处提前截断
            int actualTimes = 1;
            String batchText = "";
            if (batch) {
                actualTimes = lastMainWateringCost > 0 && cost > 0
                        ? Math.max(1, Math.round((float) cost / lastMainWateringCost))
                        : 5;
                batchText = "[一键5次实际" + actualTimes + "次]";
            }

            // 检查施肥进度
            if (taobaoData.has("currentStage")) {
                JSONObject stage = taobaoData.getJSONObject("currentStage");
                int newProgress = stage.optInt("totalValue", fertilizerProgress);
                int currentProgress = stage.optInt("currentProgress", -1);
                int totalProgress = stage.optInt("totalProgress", 10000);
                Integer stageLevel = stage.has("stageLevel") ? stage.optInt("stageLevel") : null;
                Integer stageMaxLevel = stage.has("stageMaxLevel") ? stage.optInt("stageMaxLevel") : null;
                if (stageLevel == null || stageMaxLevel == null || !stage.has("totalProgress")) {
                    JSONObject seedStage = currentSeedStage();
                    if (seedStage != null) {
                        if (stageLevel == null && seedStage.has("stageLevel")) {
                            stageLevel = seedStage.optInt("stageLevel");
                        }
                        if (stageMaxLevel == null && seedStage.has("stageMaxLevel")) {
                            stageMaxLevel = seedStage.optInt("stageMaxLevel");
                        }
                        if (!stage.has("totalProgress") && seedStage.has("totalProgress")) {
                            totalProgress = seedStage.optInt("totalProgress", totalProgress);
                        }
                    }
                }
                int delta = newProgress - fertilizerProgress;
                String levelText = (stageLevel != null && stageMaxLevel != null) ? "（" + stageLevel + "/" + stageMaxLevel + "）" : "";
                // 跨等级/首次施肥等场景进度会回退成负数，负数直接忽略，不输出也不触发停止
                String deltaText = delta < 0 ? "" : " 进度+" + formatPercent(delta);
                if (currentProgress >= 0) {
                    lastMainRemainPoint = Math.max(0, totalProgress - currentProgress);
                    Log.farm("芭芭农场🌳" + scene.nickname() + "施肥#消耗[" + cost + "g]" + batchText + deltaText + " 升级还需" + formatPercent(lastMainRemainPoint) + levelText + dailySpreadText + nameText);
                } else {
                    lastMainRemainPoint = -1;
                    Log.farm("芭芭农场🌳" + scene.nickname() + "施肥#消耗[" + cost + "g]" + batchText + levelText + dailySpreadText + nameText);
                }
                // 记录单次施肥增量基准（批量按实际次数折算），供下一轮判断是否临近升级
                if (delta > 0) {
                    int perTimesDelta = batch ? delta / Math.max(1, actualTimes) : delta;
                    if (perTimesDelta > 0) {
                        lastMainSingleDeltaPoint = perTimesDelta;
                    }
                }
                // 缺 totalValue 时 newProgress 会回落为 fertilizerProgress，delta 假 0，不能当作停止依据
                if (stage.has("totalValue") && delta >= 0) {
                    int perTimesDelta = batch ? delta / Math.max(1, actualTimes) : delta;
                    if (perTimesDelta <= stopThresholdPoint()) {
                        String deltaLabel = formatPercent(perTimesDelta);
                        Log.record("施肥只加" + deltaLabel + "进度今日停止施肥！");
                        spreadStopReason = "进度只+" + deltaLabel;
                        Status.flagToday("spreadManureLimit:" + sceneName, userId);
                    }
                }
                fertilizerProgress = newProgress;
            } else {
                lastMainRemainPoint = -1;
                Log.farm("芭芭农场🌳" + scene.nickname() + "施肥#消耗[" + cost + "g]" + batchText + dailySpreadText + nameText);
            }
            // 换种检测点 C（浇后）：覆盖「这一发刚好把进度送进窗口」的情况
            if (scene == PlantScene.main) {
                tryChangeSeed("浇后");
            }
            return true;
        } catch (Throwable t) {
            Log.error(TAG, "doSpreadManure err:");
            Log.printStackTrace(TAG, t);
            return false;
        }
    }


    /**
     * 余额宝场景施肥回包：taobaoData 里是消耗与剩余肥料，yebSceneSpreadResult 里是等级进度与施肥奖励
     */
    private void logYebSpreadResult(JSONObject jo) {
        String nameText = "#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]";
        try {
            int cost = 0;
            String taobaoDataStr = jo.optString("taobaoData", "");
            if (!taobaoDataStr.isEmpty()) {
                JSONObject taobaoData = new JSONObject(taobaoDataStr);
                cost = taobaoData.optInt("currentCost", 0);
                int leftHappyPoint = taobaoData.optInt("leftHappyPoint", -1);
                if (leftHappyPoint >= 0) {
                    lastYebLeftHappyPoint = leftHappyPoint;
                }
            }
            JSONObject yebResult = jo.optJSONObject("yebSceneSpreadResult");
            if (yebResult != null) {
                int times = yebResult.optInt("spreadTimesOnce", 1);
                if (cost > 0 && times > 0) {
                    lastYebSpreadCost = cost / times;
                }
            }
            JSONObject progressInfo = yebResult == null ? null : yebResult.optJSONObject("plantProgressInfo");
            if (progressInfo == null) {
                Log.farm("芭芭农场🌳余额宝场景施肥#消耗[" + cost + "g]" + nameText);
                return;
            }
            int times = yebResult.optInt("spreadTimesOnce", 1);
            int level = progressInfo.optInt("currentLevel", -1);
            int spreadProgress = progressInfo.optInt("spreadProgress", -1);
            double levelProgress = parsePercent(progressInfo.optString("levelProgress", ""));
            double levelLeftProgress = parsePercent(progressInfo.optString("levelLeftProgress", ""));
            if (levelProgress >= 0) {
                // 同一等级内、非当天首次施肥才计算增量，跨等级或首次只显示当前值
                boolean canCompare = lastYebLevelProgress >= 0 && lastYebLevel == level && spreadProgress > times;
                double delta = canCompare ? levelProgress - lastYebLevelProgress : -1;
                // 进度回退成负数时直接忽略，按当前进度显示，不触发停止
                if (delta < 0) {
                    canCompare = false;
                }
                String progressText = canCompare
                        ? "进度+" + percentText(delta)
                        : "进度" + percentText(levelProgress);
                String levelText = level > 0 ? "等级" + level : "";
                String leftText = levelLeftProgress >= 0 ? " 升级还需" + percentText(levelLeftProgress) : "";
                String countText = spreadProgress >= 0 ? "已施肥" + spreadProgress + "次" : "";
                Log.farm("芭芭农场🌳余额宝场景施肥#消耗[" + cost + "g] " + levelText + progressText + leftText + countText + nameText);
                // 施肥增量不超过停止阈值：当日停止，避免一直白扣肥料；批量按本次次数折算单次增量比较
                double thresholdPercent = stopThresholdPoint() / 100.0;
                double perTimesDelta = times > 0 ? delta / times : delta;
                if (canCompare && perTimesDelta <= thresholdPercent) {
                    Status.flagToday("spreadManureLimit:yeb", userId);
                    Log.record("余额宝场景施肥只加" + percentText(perTimesDelta) + "进度今日停止施肥！");
                    if (spreadStopReason == null) {
                        spreadStopReason = "进度只+" + percentText(perTimesDelta);
                    }
                }
                lastYebLevel = level;
                lastYebLevelProgress = levelProgress;
            } else {
                Log.farm("芭芭农场🌳余额宝场景施肥#消耗[" + cost + "g]" + (spreadProgress >= 0 ? "已施肥" + spreadProgress + "次" : "") + nameText);
            }
            if (yebResult.optBoolean("triggerAward")) {
                JSONObject awardExtend = yebResult.optJSONObject("awardExtend");
                String amount = awardExtend == null ? "" : awardExtend.optString("PRIZE_AMOUNT", "");
                if (!amount.isEmpty()) {
                    Log.farm("芭芭农场🎁余额宝施肥奖励#获得[" + amount + "g肥料]");
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "logYebSpreadResult err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private static String percentText(double value) {
        return String.format(Locale.US, "%.2f%%", value);
    }

    private static double parsePercent(String value) {
        try {
            if (value == null) {
                return -1;
            }
            String text = value.trim();
            if (text.endsWith("%")) {
                text = text.substring(0, text.length() - 1).trim();
            }
            return Double.parseDouble(text);
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 百分比显示：入参为 0.01% 单位（3385 → 33.85%）。
     */
    private static String formatPercent(int value) {
        return String.format(Locale.US, "%.2f%%", value / 100.0);
    }

    /**
     * 最近一次首页响应中的 seedStage，用于补全施肥响应当前阶段缺少的等级信息。
     */
    private JSONObject currentSeedStage() {
        try {
            if (lastOrchardIndexJo == null) {
                return null;
            }
            String taobaoDataStr = lastOrchardIndexJo.optString("taobaoData", "");
            if (taobaoDataStr.isEmpty()) {
                return null;
            }
            JSONObject gameInfo = new JSONObject(taobaoDataStr).optJSONObject("gameInfo");
            JSONObject plantInfo = gameInfo == null ? null : gameInfo.optJSONObject("plantInfo");
            return plantInfo == null ? null : plantInfo.optJSONObject("seedStage");
        } catch (Throwable t) {
            return null;
        }
    }

    private String getWua() {
        if (wuaList == null) {
            try {
                String content = FileUtil.readFromFile(FileUtil.getWuaFile());
                if (content != null && !content.trim().isEmpty()) {
                    wuaList = content.split("\n");
                } else {
                    wuaList = new String[0];
                }
            } catch (Throwable ignored) {
                wuaList = new String[0];
            }
        }
        if (wuaList.length > 0) {
            // 修复：修正数组索引边界
            int index = RandomUtil.nextInt(0, wuaList.length);
            return wuaList[index];
        }
        return ""; // 返回空字符串而不是null
    }

    /**
     * 检查是否可以施肥
     */
    private boolean canSpreadManure(PlantScene scene) {
        // 检查是否达到今日限制
        if (Status.hasFlagToday("spreadManureLimit:" + scene.name())) {
            return false;
        }

        Integer limit = orchardSpreadManureSceneList.get(scene.name());
        // 固定常规施肥档位主场景不要求填次数，目标由 常规施肥方式 决定；余额宝场景仍按设置值
        boolean autoMain = isFixedSpreadMode() && scene == PlantScene.main;
        if (limit == null && !autoMain) {
            return false;
        }

        try {
            switch (scene) {
                case main:
                    // 主场景施肥检查：每次施肥前先查询今日已施肥次数
                    JSONObject mainAccount = new JSONObject(AntOrchardRpcCall.orchardSyncIndex());
                    if (!MessageUtil.checkResultCode(TAG, mainAccount)) {
                        return false;
                    }
                    JSONObject accountInfo = mainAccount.getJSONObject("farmMainAccountInfo");
                    int happyPoint = Integer.parseInt(accountInfo.getString("happyPoint"));
                    int wateringCost = accountInfo.getInt("wateringCost");
                    int leftTimes = accountInfo.getInt("wateringLeftTimes");
                    lastMainHappyPoint = happyPoint;
                    lastMainWateringCost = wateringCost;
                    lastMainLeftTimes = leftTimes;

                    int target = mainSpreadTarget();
                    if (target <= 0) {
                        return false;
                    }
                    int used = MAIN_DAILY_WATER_LIMIT - leftTimes;
                    int effectiveTarget = target;
                    // 205-219 道具阶段失败或窗口已过，退回 204 收尾
                    if (target > 204 && Status.hasFlagToday(FLAG_219_FAILED_TODAY)) {
                        effectiveTarget = 204;
                    }
                    if (target > 204 && !Status.hasFlagToday(FLAG_BREAKTHROUGH_219_DONE) && used >= MAIN_DAILY_WATER_LIMIT) {
                        if (!Status.hasFlagToday(FLAG_219_FAILED_TODAY)) {
                            Status.flagToday(FLAG_219_FAILED_TODAY);
                            Log.farm("芭芭农场🎯突破[施满" + target + "无法达成][退回204]");
                            effectiveTarget = 204;
                        }
                    }
                    if (happyPoint < wateringCost) {
                        spreadStopReason = "肥料不足[" + happyPoint + "/" + wateringCost + "g]";
                        return false;
                    }
                    if (used >= effectiveTarget) {
                        spreadStopReason = "达设定次数[" + used + "/" + effectiveTarget + "]";
                        return false;
                    }
                    if (leftTimes <= 0) {
                        spreadStopReason = "今日施肥次数已用完";
                        return false;
                    }
                    return true;

                case yeb:
                    // 余额宝场景施肥检查
                    JSONObject yebProgress = new JSONObject(AntOrchardRpcCall.orchardIndex());
                    if (!MessageUtil.checkResultCode(TAG, yebProgress) || !yebProgress.has("yebScenePlantInfo")) {
                        return false;
                    }
                    JSONObject progressInfo = yebProgress.getJSONObject("yebScenePlantInfo").getJSONObject("plantProgressInfo");
                    // spreadProgress 是今日已施肥次数，配置次数与日上限取小值作为终点
                    int currentProgress = progressInfo.getInt("spreadProgress");
                    int dailyLimit = progressInfo.getInt("dailySpreadLimit");
                    int yebLimit = dailyLimit > 0 ? Math.min(limit, dailyLimit) : limit;
                    if (currentProgress >= yebLimit) {
                        // 主场景已有停止原因时保留主场景的，避免只显示后执行的余额宝场景
                        if (spreadStopReason == null) {
                            spreadStopReason = "余额宝场景达设定次数[" + currentProgress + "/" + yebLimit + "]";
                        }
                        return false;
                    }
                    return true;

                default:
                    return false;
            }
        } catch (Throwable t) {
            Log.error(TAG, "canSpreadManure err:");
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    /**
     * 切换种植场景
     */
    private boolean switchPlantScene(PlantScene scene) {
        try {
            String sceneName = scene.name();
            String result = AntOrchardRpcCall.switchPlantScene(sceneName);
            return MessageUtil.checkResultCode(TAG, new JSONObject(result));
        } catch (Throwable t) {
            Log.error(TAG, "switchPlantScene err:");
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    /**
     * 查询施肥活动奖励
     */
    private void querySpreadManureActivity() {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.orchardIndex());
            if (MessageUtil.checkResultCode(TAG, jo) && jo.has("spreadManureActivity")) {
                JSONObject activity = jo.getJSONObject("spreadManureActivity");
                JSONObject stage = activity.getJSONObject("spreadManureStage");
                if ("FINISHED".equals(stage.getString("status"))) {
                    String result = AntOrchardRpcCall.receiveTaskAward(stage.getString("sceneCode"), stage.getString("taskType"));
                    JSONObject awardJo = new JSONObject(result);
                    if (MessageUtil.checkResultCode(TAG, awardJo)) {
                        int awardCount = awardJo.getInt("incAwardCount");
                        Log.farm("芭芭农场🎁丰收礼包#获得[" + awardCount + "g肥料]");
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "querySpreadManureActivity err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 农场任务列表处理
     */
    private void orchardListTask() {
        try {
            String result = AntOrchardRpcCall.orchardListTask();
            JSONObject jo = new JSONObject(result);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }

            boolean inTeam = jo.optBoolean("inTeam", false);
            Log.record(inTeam ? "当前为芭芭农场 team 模式（合种/帮帮种已开启）" : "当前为普通单人农场模式");

            // 处理签到任务
            if (jo.has("signTaskInfo")) {
                handleSignTask(jo.getJSONObject("signTaskInfo"));
            }

            // 处理任务列表：先领已完成任务奖励，再逐项完成
            JSONArray taskArray = jo.getJSONArray("taskList");
            triggerTbTask(taskArray);
            handleTaskList(taskArray);
        } catch (Throwable t) {
            Log.error(TAG, "orchardListTask err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 额外任务：广告权益肥料
     * 依次领取扩展广告、施肥礼包广告，并补做当日未完成的肥料任务
     */
    private void orchardExtraTask() {
        collectExtraAdFertilizer();
        TimeUtil.sleep(RandomUtil.nextInt(1200, 2000));
        collectFertilizerPackAdFertilizer();
        collectManureTasks();
    }

    /**
     * 扩展广告：互动广告创建 -> 播放 -> 领奖，每日最多 {@link #EXTRA_AD_DAILY_LIMIT} 次
     */
    private void collectExtraAdFertilizer() {
        int done = 0;
        int totalGram = 0;
        try {
            for (int round = 1; round <= EXTRA_AD_DAILY_LIMIT; round++) {
                JSONObject createJo = new JSONObject(AntOrchardRpcCall.createAdInteraction(EXTRA_AD_SPACE_CODE));
                if (!isAdRightsSuccess(createJo)) {
                    Log.i(TAG, "扩展广告第" + round + "次创建未通过: " + optErrorMessage(createJo));
                    break;
                }
                JSONObject frequency = createJo.optJSONObject("frequencyLimitInfo");
                if (frequency != null && frequency.optBoolean("reachFrequencyLimit", false)) {
                    break;
                }
                String playBizId = optPlayBizId(createJo);
                if (playBizId.isEmpty()) {
                    break;
                }

                TimeUtil.sleep(RandomUtil.nextInt(2000, 3200));
                JSONObject finishJo = new JSONObject(AntOrchardRpcCall.finishAdInteraction(playBizId));
                if (!isAdRightsSuccess(finishJo)) {
                    Log.i(TAG, "扩展广告第" + round + "次领奖未通过: " + optErrorMessage(finishJo));
                    break;
                }

                int amount = 0;
                JSONArray rewardInfo = finishJo.optJSONArray("rewardInfo");
                JSONObject firstReward = rewardInfo == null ? null : rewardInfo.optJSONObject(0);
                if (firstReward != null) {
                    amount = firstReward.optInt("rewardPrice", 0);
                }
                done++;
                totalGram += amount;
                Log.farm("广告肥料💩[扩展广告第" + done + "次 +" + amount + "g]");
                TimeUtil.sleep(RandomUtil.nextInt(1800, 2800));
            }
            if (done > 0) {
                Log.record("广告肥料📋[扩展广告: 完成" + done + "次, 合计" + totalGram + "g]");
            }
        } catch (Throwable t) {
            Log.i(TAG, "collectExtraAdFertilizer err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 施肥礼包广告：Feeds 广告查询 -> 播放 -> 凭 playEventInfo 领奖，每日最多 {@link #FERTILIZER_PACK_DAILY_LIMIT} 次
     */
    private void collectFertilizerPackAdFertilizer() {
        if (Status.hasFlagToday(FERTILIZER_PACK_DONE_FLAG)) {
            //Log.i(TAG, "施肥礼包广告今日已达上限，跳过");
            return;
        }
        int done = 0;
        int totalGram = 0;
        try {
            for (int round = 1; round <= FERTILIZER_PACK_DAILY_LIMIT; round++) {
                JSONObject jo = new JSONObject(AntOrchardRpcCall.xlightPluginFeeds(FERTILIZER_PACK_SPACE_CODE));
                JSONObject playingResult = jo.optJSONObject("playingResult");
                if (playingResult == null) {
                    JSONObject resData = jo.optJSONObject("resData");
                    playingResult = resData == null ? null : resData.optJSONObject("playingResult");
                }
                if (playingResult == null) {
                    Log.i(TAG, "施肥礼包广告第" + round + "次未返回播放信息，停止");
                    break;
                }
                String playBizId = playingResult.optString("playingBizId");
                JSONObject rewardDetail = playingResult.optJSONObject("eventRewardDetail");
                JSONArray rewardList = rewardDetail == null ? null : rewardDetail.optJSONArray("eventRewardInfoList");
                JSONObject playEventInfo = rewardList == null ? null : rewardList.optJSONObject(0);
                if (playBizId.isEmpty() || playEventInfo == null) {
                    Log.i(TAG, "施肥礼包广告第" + round + "次缺少播放凭证，停止");
                    break;
                }

                TimeUtil.sleep(RandomUtil.nextInt(2000, 3200));
                JSONObject finishJo = new JSONObject(AntOrchardRpcCall.finishAdInteractionEvent(playBizId, FERTILIZER_PACK_SPACE_CODE, playEventInfo));
                if (isAdRightsSuccess(finishJo)) {
                    int reward = playEventInfo.optInt("rewardNumber", 0);
                    done++;
                    totalGram += reward;
                    Log.farm("额外肥料💩[施肥礼包第" + done + "次 +" + reward + "g]");
                    TimeUtil.sleep(RandomUtil.nextInt(1800, 2800));
                    continue;
                }

                String errCode = finishJo.optString("errCode", finishJo.optString("resultCode", ""));
                if (FERTILIZER_PACK_LIMIT_CODE.equals(errCode)) {
                    Status.flagToday(FERTILIZER_PACK_DONE_FLAG);
                    Log.i("农场额外任务✅[施肥礼包广告已达今日上限]");
                } else {
                    Log.i(TAG, "施肥礼包广告领奖未通过: " + optErrorMessage(finishJo));
                }
                break;
            }
            if (done > 0) {
                Log.record("额外肥料📋[施肥礼包广告: 完成" + done + "次, 合计" + totalGram + "g]");
            }
        } catch (Throwable t) {
            Log.i(TAG, "collectFertilizerPackAdFertilizer err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 肥料任务：触发当日未完成、奖励类型为 MANURE 的农场任务
     */
    private void collectManureTasks() {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.orchardListTask());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            JSONArray taskList = jo.optJSONArray("taskList");
            if (taskList == null || taskList.length() == 0) {
                return;
            }

            int matched = 0;
            int claimed = 0;
            for (int i = 0; i < taskList.length(); i++) {
                JSONObject task = taskList.optJSONObject(i);
                if (task == null) {
                    continue;
                }
                JSONObject display = task.optJSONObject("taskDisplayConfig");
                if (display == null || !"MANURE".equals(display.optString("awardType"))) {
                    continue;
                }
                String status = task.optString("taskStatus");
                if (status.isEmpty()) {
                    JSONObject extend = task.optJSONObject("extend");
                    if (extend != null) {
                        status = extend.optString("taskStatus");
                    }
                }
                if (TaskStatus.RECEIVED.name().equals(status) || TaskStatus.FINISHED.name().equals(status) || "COMPLETE".equals(status)) {
                    continue;
                }
                //triggerTbTask 只能领已完成任务的奖励, 对未完成(TODO)任务必然返回394「任务未完成,无法领取!」
                if (TaskStatus.TODO.name().equals(status)) {
                    continue;
                }

                String taskId = TaskAlternative.firstNonEmpty(task.optString("taskId"), task.optString("groupId"), task.optString("taskType"));
                if (taskId.isEmpty()) {
                    continue;
                }
                String taskPlantType = TaskAlternative.firstNonEmpty(task.optString("taskPlantType"), "ANTIEP");
                matched++;

                String title = display.optString("title", taskId);
                JSONObject triggerJo = new JSONObject(AntOrchardRpcCall.triggerTbTask(taskId, taskPlantType));
                if (MessageUtil.checkResultCode(TAG, triggerJo)) {
                    claimed++;
                    int award = triggerJo.optInt("incAwardCount", task.optInt("awardCount", 0));
                    Log.farm("任务肥料💩[" + title + "]#获得[" + award + "g]");
                } else {
                    Log.i(TAG, "任务肥料[" + title + "]触发未通过: " + optErrorMessage(triggerJo));
                }
                TimeUtil.sleep(RandomUtil.nextInt(500, 1200));
            }
            if (matched > 0) {
                Log.record("农场额外任务📋[肥料任务: 待触发" + matched + ", 成功" + claimed + "]");
            }
        } catch (Throwable t) {
            Log.i(TAG, "collectManureTasks err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 广告网关成功判定：响应不含 resultCode，仅返回 success / errCode
     */
    private static boolean isAdRightsSuccess(JSONObject jo) {
        return jo.optBoolean("success", false) || "0".equals(jo.optString("errCode"));
    }

    private static String optPlayBizId(JSONObject jo) {
        String playBizId = jo.optString("playBizId");
        if (!playBizId.isEmpty()) {
            return playBizId;
        }
        JSONObject interactionInfo = jo.optJSONObject("interactionInfo");
        if (interactionInfo != null) {
            playBizId = interactionInfo.optString("playBizId");
            if (!playBizId.isEmpty()) {
                return playBizId;
            }
        }
        JSONObject resultData = jo.optJSONObject("resultData");
        return resultData == null ? "" : resultData.optString("playBizId");
    }

    private static String optErrorMessage(JSONObject jo) {
        return TaskAlternative.firstNonEmpty(jo.optString("errCode"), jo.optString("resultCode")) + " " + TaskAlternative.firstNonEmpty(jo.optString("errMsg"), jo.optString("resultDesc"), jo.optString("memo"));
    }

    /**
     * 处理签到任务
     */
    private void handleSignTask(JSONObject signInfo) {
        if (Status.hasFlagToday("orchardSign")) {
            return;
        }

        try {
            JSONObject currentSign = signInfo.getJSONObject("currentSignItem");
            if (currentSign.getBoolean("signed")) {
                Log.record("农场今日已签到");
                Status.flagToday("orchardSign", userId);
                return;
            }

            // 执行签到
            String result = AntOrchardRpcCall.orchardSign();
            JSONObject signJo = new JSONObject(result);
            if (MessageUtil.checkResultCode(TAG, signJo)) {
                JSONObject newSignInfo = signJo.getJSONObject("signTaskInfo").getJSONObject("currentSignItem");
                int continuousDays = newSignInfo.getInt("currentContinuousCount");
                int award = newSignInfo.getInt("awardCount");
                Log.farm("农场任务📅七天签到[第" + continuousDays + "天]#获得[" + award + "g肥料]");
                Status.flagToday("orchardSign", userId);
            }
        } catch (Throwable t) {
            Log.error(TAG, "handleSignTask err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 处理任务列表
     */
    private void handleTaskList(JSONArray taskArray) {
        try {
            java.util.Set<String> delegatedKeys = new java.util.LinkedHashSet<>();
            for (int i = 0; i < taskArray.length(); i++) {
                JSONObject jo = taskArray.getJSONObject(i);
                String taskStatus = jo.getString("taskStatus");
                int rightsTimes = jo.optInt("rightsTimes", 0);
                int rightsTimesLimit = jo.optInt("rightsTimesLimit", 0);
                if (TaskStatus.RECEIVED.name().equals(taskStatus)) {
                    continue;
                }

                // 跳过黑名单任务
                String groupId = jo.optString("groupId", "");
                JSONObject displayConfig = jo.optJSONObject("taskDisplayConfig");
                String title = displayConfig != null ? displayConfig.optString("title", "未知任务") : "未知任务";
                String desc = displayConfig == null ? "" : displayConfig.optString("desc");
                String targetUrl = displayConfig == null ? "" : displayConfig.optString("targetUrl");
                //第2步：黑名单任务跳过（游戏/跳转第三方任务由 TaskAlternative 执行一次后跳过）
                if (AntOrchardTaskList.getValue().contains(title)) {
                    String taskKey = TaskAlternative.firstNonEmpty(jo.optString("taskType"), jo.optString("taskId"));
                    if (TaskAlternative.handleGameTask(new TaskAlternative.GameTask("AntOrchardTaskList", title, desc, targetUrl, taskStatus).bizKey(jo.optString("taskId")).rights(jo.optInt("rightsTimes", 0), jo.optInt("rightsTimesLimit", 0)).taskRemain(jo.optInt("taskRemain", 0)).taskPlayType(jo.optString("taskPlayType", jo.optString("taskProdPlayType"))).taskMode(jo.optString("taskMode")).taskSceneCode(jo.optString("sceneCode")).scene("ORCHARD", "H5").version(AntOrchardRpcCall.VERSION))) {
                        delegatedKeys.add(taskKey);
                    }
                    continue;
                }

                if (TaskStatus.TODO.name().equals(taskStatus) || rightsTimesLimit > rightsTimes) {
                    if (!finishOrchardTask(jo)) {
                        continue;
                    }
                    TimeUtil.sleep(500);
                }

                // 处理已完成的任务奖励（已在triggerTbTask中统一处理）
            }
            if (!delegatedKeys.isEmpty()) {
                TaskAlternative.pollDelegatedRewards(() -> {
                    try {
                        return new JSONObject(AntOrchardRpcCall.orchardListTask()).optJSONArray("taskList");
                    } catch (Throwable t) {
                        return null;
                    }
                }, item -> TaskAlternative.firstNonEmpty(item.optString("taskType"), item.optString("taskId")), item -> {
                    try {
                        String itemStatus = item.optString("taskStatus");
                        if (TaskStatus.RECEIVED.name().equals(itemStatus) || "COMPLETED".equals(itemStatus)) {
                            return true;
                        }
                        int itemRightsTimes = item.optInt("rightsTimes", 0);
                        int itemRightsTimesLimit = item.optInt("rightsTimesLimit", 0);
                        if (TaskStatus.FINISHED.name().equals(itemStatus) || "TO_RECEIVE".equals(itemStatus) || (itemRightsTimesLimit > 0 && itemRightsTimes >= itemRightsTimesLimit)) {
                            JSONObject itemConfig = item.optJSONObject("taskDisplayConfig");
                            String itemTitle = itemConfig == null ? "" : itemConfig.optString("title", "");
                            JSONObject triggerJo = new JSONObject(AntOrchardRpcCall.triggerTbTask(item.optString("taskId"), item.optString("taskPlantType")));
                            MessageUtil.checkResultCodeAndMarkTaskBlackList("AntOrchardTaskList", itemTitle, triggerJo);
                            if (MessageUtil.checkResultCode(TAG, triggerJo)) {
                                Log.farm("肥料领取🎖️任务[" + itemTitle + "]奖励#获得[" + item.optInt("awardCount", 0) + "g]");
                                return true;
                            }
                        }
                    } catch (Throwable t) {
                        Log.error(TAG, "orchardListTask回查领奖 err:");
                        Log.printStackTrace(TAG, t);
                    }
                    return false;
                }, delegatedKeys, 3, 1500);
            }
        } catch (Throwable t) {
            Log.error(TAG, "handleTaskList err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 完成农场任务
     */
    private boolean finishOrchardTask(JSONObject task) {
        try {
            if (!task.has("taskDisplayConfig")) {
                return false;
            }
            if (!task.getJSONObject("taskDisplayConfig").has("title")) {
                return false;
            }
            String title = task.getJSONObject("taskDisplayConfig").getString("title");
            String actionType = task.getString("actionType");
            String sceneCode = task.optString("sceneCode");
            String taskId = task.optString("taskId");
            //多档任务：按剩余档位一次推满
            int rightsTimes = task.optInt("rightsTimes", 0);
            int rightsTimesLimit = task.optInt("rightsTimesLimit", 0);

            // 处理广告任务（VISIT、XLIGHT类型）
            if ("VISIT".equals(actionType) || "XLIGHT".equals(actionType)) {
                // 从extend字段获取限制次数
                JSONObject extend = task.optJSONObject("extend");
                if (extend != null && rightsTimesLimit <= 0) {
                    String limitStr = extend.optString("rightsTimesLimit", "");
                    if (!limitStr.isEmpty()) {
                        try {
                            rightsTimesLimit = Integer.parseInt(limitStr);
                        } catch (Exception ignored) {
                        }
                    }
                }

                int timesToDo = TaskAlternative.rightsTimesToDo(rightsTimes, rightsTimesLimit);
                if (timesToDo <= 0) {
                    return true;
                }

                for (int cnt = 0; cnt < timesToDo; cnt++) {
                    // 注意：这里taskId作为taskType参数传递，因为你的RPC方法要求taskType
                    String result = AntOrchardRpcCall.finishTask(sceneCode, taskId);
                    JSONObject finishResponse = new JSONObject(result);
                    //检查并标记黑名单任务
                    MessageUtil.checkResultCodeAndMarkTaskBlackList("AntOrchardTaskList", title, finishResponse);
                    if (MessageUtil.checkResultCode(TAG, finishResponse)) {
                        Log.farm("肥料任务🧾完成[" + title + "]" + TaskAlternative.rightsProgressText(rightsTimes, rightsTimesLimit, cnt));
                    } else {
                        Log.record("失败：芭芭农场广告任务📺[" + title + "] " + finishResponse.optString("desc"));
                        Log.error("失败：芭芭农场广告任务📺[" + title + "] " + finishResponse.optString("desc"));
                        break;
                    }
                    TimeUtil.sleep(500);
                }
                return true;
            }

            // 处理触发型任务
            if ("TRIGGER".equals(actionType) || "ADD_HOME".equals(actionType) || "PUSH_SUBSCRIBE".equals(actionType)) {
                // 注意：这里taskId作为taskType参数传递；有剩余档位时循环推满
                int timesToDo = TaskAlternative.rightsTimesToDo(rightsTimes, rightsTimesLimit);
                for (int cnt = 0; cnt < timesToDo; cnt++) {
                    String result = AntOrchardRpcCall.finishTask(sceneCode, taskId);
                    JSONObject finishResponse = new JSONObject(result);
                    //检查并标记黑名单任务
                    MessageUtil.checkResultCodeAndMarkTaskBlackList("AntOrchardTaskList", title, finishResponse);
                    if (!MessageUtil.checkResultCode(TAG, finishResponse)) {
                        break;
                    }
                    Log.farm("肥料任务🧾完成[" + title + "]" + TaskAlternative.rightsProgressText(rightsTimes, rightsTimesLimit, cnt));
                    TimeUtil.sleep(500);
                }
                return true;
            }

            //配合黑名单的兜底操作
            int timesToDo = rightsTimesLimit > rightsTimes ? rightsTimesLimit - rightsTimes : 1;
            for (int cnt = 0; cnt < timesToDo; cnt++) {
                String result = AntOrchardRpcCall.finishTask(sceneCode, taskId);
                JSONObject finishResponse = new JSONObject(result);
                //检查并标记黑名单任务
                MessageUtil.checkResultCodeAndMarkTaskBlackList("AntOrchardTaskList", title, finishResponse);
                if (!MessageUtil.checkResultCode(TAG, finishResponse)) {
                    break;
                }
                Log.farm("肥料任务🧾完成[" + title + "]" + TaskAlternative.rightsProgressText(rightsTimes, rightsTimesLimit, cnt));
                TimeUtil.sleep(500);
            }
            return true;
        } catch (Throwable t) {
            Log.error(TAG, "finishOrchardTask err:");
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    /**
     * 领取传入任务列表中已完成任务的奖励（复用同一份任务列表，不再重复拉取）
     */
    private void triggerTbTask(JSONArray taskList) {
        try {
            for (int i = 0; i < taskList.length(); i++) {
                JSONObject task = taskList.getJSONObject(i);
                if (!"FINISHED".equals(task.getString("taskStatus"))) {
                    continue;
                }

                String title = task.getJSONObject("taskDisplayConfig").getString("title");
                int awardCount = task.optInt("awardCount", 0);
                String taskId = task.getString("taskId");
                String taskPlantType = task.getString("taskPlantType");

                String triggerResponse = AntOrchardRpcCall.triggerTbTask(taskId, taskPlantType);
                JSONObject triggerJo = new JSONObject(triggerResponse);
                //检查并标记黑名单任务
                MessageUtil.checkResultCodeAndMarkTaskBlackList("AntOrchardTaskList", title, triggerJo);
                if (MessageUtil.checkResultCode(TAG, triggerJo)) {
                    Log.farm("肥料领取🎖️任务[" + title + "]奖励#获得[" + awardCount + "g]");
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "triggerTbTask err:");
            Log.printStackTrace(TAG, t);
        }
    }


    //完成农场抽抽任务、领取奖励
    private void orchardDrawListTask() {
        try {
            JSONObject JoDrawActivity = new JSONObject(AntOrchardRpcCall.enterDrawActivityantorchard());
            if (!MessageUtil.checkSuccess(TAG, JoDrawActivity)) {
                return;
            }
            if (!JoDrawActivity.has("drawActivity")) {
                return;
            }
            JSONObject drawActivity = JoDrawActivity.optJSONObject("drawActivity");
            String activityId = drawActivity.optString("activityId");
            String sceneCode = drawActivity.optString("sceneCode");

            String result = AntOrchardRpcCall.orchardDrawListTask();
            JSONObject jo = new JSONObject(result);
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return;
            }
            JSONArray orchardDrawListTask = jo.getJSONArray("taskInfoList");
            java.util.Set<String> delegatedKeys = new java.util.LinkedHashSet<>();
            for (int i = 0; i < orchardDrawListTask.length(); i++) {
                JSONObject taskInfo = orchardDrawListTask.getJSONObject(i);
                JSONObject taskBaseInfo = taskInfo.getJSONObject("taskBaseInfo");
                JSONObject bizInfo = new JSONObject(taskBaseInfo.getString("bizInfo"));
                String taskName = bizInfo.getString("title");
                String taskSceneCode = taskBaseInfo.getString("sceneCode");
                String taskStatus = taskBaseInfo.getString("taskStatus");
                String taskType = taskBaseInfo.getString("taskType");
                // doFarmTask 备用接口业务键：listTaskantorchard 任务项无 bizKey 字段，用 taskType 兜底
                String bizKey = taskType;
                String taskDesc = bizInfo.optString("desc");
                String targetUrl = bizInfo.optString("targetUrl");
                String taskPlayType = taskBaseInfo.optString("taskPlayType", taskBaseInfo.optString("taskProdPlayType"));

                JSONObject taskRights = taskInfo.getJSONObject("taskRights");
                int rightsTimes = taskRights.getInt("rightsTimes");
                int rightsTimesLimit = taskRights.getInt("rightsTimesLimit");

                if (TaskStatus.RECEIVED.name().equals(taskStatus)) {
                    continue;
                }

                //第1步：可领奖任务优先领奖
                if (TaskStatus.FINISHED.name().equals(taskStatus)) {
                    JSONObject joReceiveTaskAwardantorchard = new JSONObject(AntOrchardRpcCall.receiveTaskAwardantorchard(taskType, taskSceneCode));
                    if (MessageUtil.checkSuccess(TAG, joReceiveTaskAwardantorchard)) {
                        int incAwardCount = joReceiveTaskAwardantorchard.getInt("incAwardCount");
                        Log.farm("农场寻宝🎖️领取[" + taskName + "]获得抽奖*" + incAwardCount);
                    }
                    //还有剩余档位时继续往下推进，做到一次进入推满
                    if (rightsTimesLimit <= rightsTimes) {
                        continue;
                    }
                }
                //第2步：黑名单任务跳过（游戏/跳转第三方任务由 TaskAlternative 执行一次后跳过）
                TaskAlternative.GameTask gameTask = new TaskAlternative.GameTask("AntOrchardDrawTaskList", taskName, taskDesc, targetUrl, taskStatus).bizKey(bizKey).rights(rightsTimes, rightsTimesLimit).taskRemain(Math.max(0, taskBaseInfo.optInt("taskRequire", 0) - taskBaseInfo.optInt("taskProgress", 0))).taskPlayType(taskPlayType).taskMode(taskBaseInfo.optString("taskMode")).taskSceneCode(taskSceneCode).scene("ORCHARD", "ANTFARM_ORCHARD").version(AntOrchardRpcCall.VERSION);
                if (AntOrchardDrawTaskList.getValue().contains(taskName)) {
                    if (TaskAlternative.handleGameTask(gameTask)) {
                        delegatedKeys.add(taskType);
                    }
                    continue;
                }
                //第3步：游戏小程序 / 第三方跳转任务统一交给 TaskAlternative；普通任务继续 finishTask
                boolean gameOrJumpTask = taskType.contains("GAME") || taskPlayType.contains("CALL_APP_OUT_TASK") || targetUrl.contains("jumpAction=") || targetUrl.contains("external_task_param=");
                if (gameOrJumpTask && TaskAlternative.handleGameTask(gameTask)) {
                    delegatedKeys.add(taskType);
                    continue;
                }
                //第4步：普通 TODO 任务用 finishTask 推满剩余档位
                if (TaskStatus.TODO.name().equals(taskStatus)) {
                    for (int j = 0, n = TaskAlternative.rightsTimesToDo(rightsTimes, rightsTimesLimit); j < n; j++) {
                        JSONObject joFinishTaskantorchard = new JSONObject(AntOrchardRpcCall.finishTaskantorchard(taskType, taskSceneCode));
                        //检查并标记黑名单任务
                        MessageUtil.checkResultCodeAndMarkTaskBlackList("AntOrchardDrawTaskList", taskName, joFinishTaskantorchard);
                        if (MessageUtil.checkSuccess(TAG, joFinishTaskantorchard)) {
                            Log.farm("农场寻宝🧾完成[" + taskName + "]" + TaskAlternative.rightsProgressText(rightsTimes, rightsTimesLimit, j));
                            // 只有 finishTask 真正成功才领奖，否则服务端必返394「任务未完成,无法领取!」
                            JSONObject joReceiveTaskAwardantorchard = new JSONObject(AntOrchardRpcCall.receiveTaskAwardantorchard(taskType, taskSceneCode));
                            if (MessageUtil.checkSuccess(TAG, joReceiveTaskAwardantorchard)) {
                                int incAwardCount = joReceiveTaskAwardantorchard.getInt("incAwardCount");
                                Log.farm("农场寻宝🎖️领取[" + taskName + "]获得抽奖*" + incAwardCount);
                            }
                        }
                        TimeUtil.sleep(1000);
                    }
                }
            }

            if (!delegatedKeys.isEmpty()) {
                TaskAlternative.pollDelegatedRewards(() -> {
                    try {
                        return new JSONObject(AntOrchardRpcCall.orchardDrawListTask()).optJSONArray("taskInfoList");
                    } catch (Throwable t) {
                        return null;
                    }
                }, item -> {
                    JSONObject baseInfo = item.optJSONObject("taskBaseInfo");
                    return baseInfo == null ? "" : baseInfo.optString("taskType");
                }, item -> {
                    try {
                        JSONObject baseInfo = item.optJSONObject("taskBaseInfo");
                        if (baseInfo == null) {
                            return true;
                        }
                        String itemStatus = baseInfo.optString("taskStatus");
                        if (TaskStatus.RECEIVED.name().equals(itemStatus) || "COMPLETED".equals(itemStatus)) {
                            return true;
                        }
                        JSONObject itemRights = item.optJSONObject("taskRights");
                        int itemRightsTimes = itemRights == null ? 0 : itemRights.optInt("rightsTimes", 0);
                        int itemRightsTimesLimit = itemRights == null ? 0 : itemRights.optInt("rightsTimesLimit", 0);
                        if (TaskStatus.FINISHED.name().equals(itemStatus) || "TO_RECEIVE".equals(itemStatus) || (itemRightsTimesLimit > 0 && itemRightsTimes >= itemRightsTimesLimit)) {
                            String itemName = "";
                            try {
                                JSONObject itemBizInfo = new JSONObject(baseInfo.optString("bizInfo"));
                                itemName = itemBizInfo.optString("title");
                            } catch (Throwable ignored) {
                            }
                            JSONObject awardJo = new JSONObject(AntOrchardRpcCall.receiveTaskAwardantorchard(baseInfo.optString("taskType"), baseInfo.optString("sceneCode")));
                            if (MessageUtil.checkSuccess(TAG, awardJo)) {
                                int incAwardCount = awardJo.optInt("incAwardCount");
                                Log.farm("农场寻宝🎖️领取[" + itemName + "]获得抽奖*" + incAwardCount);
                                return true;
                            }
                        }
                    } catch (Throwable t) {
                        Log.error(TAG, "orchardDrawListTask回查领奖 err:");
                        Log.printStackTrace(TAG, t);
                    }
                    return false;
                }, delegatedKeys, 3, 1500);
            }

            JSONObject JoDrawSyncantorchard = new JSONObject(AntOrchardRpcCall.drawSyncantorchard(activityId));
            if (!MessageUtil.checkSuccess(TAG, JoDrawSyncantorchard)) {
                return;
            }
            if (!JoDrawSyncantorchard.has("drawAsset")) {
                return;
            }
            // 使用完成任务并同步后的最新余额，避免活动最后一天因进入时的旧余额为0而漏抽
            JSONObject drawAsset = JoDrawSyncantorchard.optJSONObject("drawAsset");
            int blance = drawAsset.optInt("blance");
            String CurrentUid = UserIdMap.getCurrentUid();
            while (blance > 0) {
                JSONObject JoDrawantorchard = new JSONObject(AntOrchardRpcCall.drawantorchard(activityId, CurrentUid));
                if (!MessageUtil.checkSuccess(TAG, JoDrawantorchard)) {
                    return;
                }
                if (!JoDrawantorchard.has("drawAsset")) {
                    return;
                }
                drawAsset = JoDrawantorchard.optJSONObject("drawAsset");
                blance = drawAsset.optInt("blance");
                if (!JoDrawantorchard.has("prizeVO")) {
                    return;
                }
                JSONObject prizeVO = JoDrawantorchard.optJSONObject("prizeVO");
                String prizeName = prizeVO.getString("prizeName");
                int prizeNum = prizeVO.getInt("prizeNum");
                Log.farm("农场寻宝🎁抽中[" + prizeName + "*" + prizeNum + "]" + "#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
                Toast.show("农场寻宝🎁抽中[" + prizeName + "*" + prizeNum + "]");
            }
        } catch (Throwable t) {
            Log.error(TAG, "orchardDrawListTask err:");
            Log.printStackTrace(TAG, t);
        }
    }


    /**
     * 领取七日礼包
     */
    private void drawLotteryPlus(JSONObject lotteryInfo) {
        if (Status.hasFlagToday("orchardLotteryPlus")) {
            return;
        }

        try {
            if (!lotteryInfo.has("userSevenDaysGiftsItem")) {
                return;
            }

            JSONObject giftItem = lotteryInfo.getJSONObject("userSevenDaysGiftsItem");
            JSONArray dailyGifts = giftItem.getJSONArray("userEverydayGiftItems");
            String itemId = lotteryInfo.getString("itemId");

            // 检查今日是否已领取
            for (int i = 0; i < dailyGifts.length(); i++) {
                JSONObject daily = dailyGifts.getJSONObject(i);
                if (daily.getString("itemId").equals(itemId) && daily.getBoolean("received")) {
                    Log.record("芭芭农场七日礼包当日奖励已领取");
                    Status.flagToday("orchardLotteryPlus", userId);
                    return;
                }
            }

            // 领取礼包
            String result = AntOrchardRpcCall.drawLottery();
            JSONObject drawJo = new JSONObject(result);
            if (MessageUtil.checkResultCode(TAG, drawJo)) {
                JSONArray awardArray = drawJo.getJSONObject("lotteryPlusInfo").getJSONObject("userSevenDaysGiftsItem").getJSONArray("userEverydayGiftItems");

                for (int i = 0; i < awardArray.length(); i++) {
                    JSONObject award = awardArray.getJSONObject(i);
                    if (award.getString("itemId").equals(itemId)) {
                        int count = award.optInt("awardCount", 1);
                        Log.farm("芭芭农场🎁七日礼包#获得[" + count + "g肥料]");
                        Status.flagToday("orchardLotteryPlus", userId);
                        return;
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "drawLotteryPlus err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 获取额外信息（每日肥料包）
     */
    private void extraInfoGet() {
        rabbitAmount = -1;
        rabbitMaxAmount = -1;
        try {
            String result = AntOrchardRpcCall.extraInfoGet();
            JSONObject jo = new JSONObject(result);
            if (MessageUtil.checkResultCode(TAG, jo)) {
                JSONObject data = jo.optJSONObject("data");
                // 兔子自产肥料快照：data.selfProduct（部分版本嵌在 extraData 下），缺失就当没开通
                if (data != null) {
                    JSONObject self = data.optJSONObject("selfProduct");
                    if (self == null) {
                        JSONObject extra = data.optJSONObject("extraData");
                        self = extra == null ? null : extra.optJSONObject("selfProduct");
                    }
                    if (self != null) {
                        try {
                            rabbitAmount = Double.parseDouble(self.optString("amount", "-1"));
                        } catch (Throwable ignored) {
                            rabbitAmount = -1;
                        }
                        rabbitMaxAmount = self.optInt("maxAmount", -1);
                    }
                }

                JSONObject extraData = data == null ? null : data.optJSONObject("extraData");
                JSONObject fertilizerPacket = extraData == null ? null : extraData.optJSONObject("fertilizerPacket");
                if (fertilizerPacket != null && "todayFertilizerWaitTake".equals(fertilizerPacket.optString("status"))) {
                    int fertilizerNum = fertilizerPacket.optInt("todayFertilizerNum", 0);
                    String takeResult = AntOrchardRpcCall.extraInfoSet();
                    if (MessageUtil.checkResultCode(TAG, new JSONObject(takeResult))) {
                        Log.farm("每日肥料💩[" + fertilizerNum + "g]");
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "extraInfoGet err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 好友助力
     */
    private void orchardAssistFriend() {
        if (Status.hasFlagToday("orchardAssistLimit")) {
            return;
        }

        Set<String> friendList = assistFriendList.getValue();
        if (friendList == null || friendList.isEmpty()) {
            return;
        }

        try {
            for (String friendId : friendList) {
                if (Status.hasFlagToday("orchardAssist:" + friendId)) {
                    continue;
                }

                String result = AntOrchardRpcCall.achieveBeShareP2P(friendId);
                JSONObject jo = new JSONObject(result);
                // 600000026 人传人分享已过期：分享失效属正常态，静默跳过并标记
                if ("600000026".equals(jo.optString("code"))) {
                    Status.flagToday("orchardAssist:" + friendId, userId);
                    TimeUtil.sleep(5000);
                    continue;
                }
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    Log.farm("芭芭农场🌳助力好友[" + UserIdMap.getShowName(friendId) + "]");
                } else if ("600000027".equals(jo.optString("code"))) {
                    Status.flagToday("orchardAssistLimit", userId);
                    return;
                }

                Status.flagToday("orchardAssist:" + friendId, userId);
                TimeUtil.sleep(5000);
            }
        } catch (Throwable t) {
            Log.error(TAG, "orchardAssistFriend err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 查询子场景活动（许愿、营地接管、PK对战等）
     */
    private void querySubplotsActivity(String activityType) {
        try {
            String result = AntOrchardRpcCall.querySubplotsActivity();
            JSONObject jo = new JSONObject(result);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }

            JSONArray activityList = jo.getJSONArray("subplotsActivityList");
            for (int i = 0; i < activityList.length(); i++) {
                JSONObject activity = activityList.getJSONObject(i);
                if (!activityType.equals(activity.getString("activityType"))) {
                    continue;
                }

                if ("WISH".equals(activityType)) {
                    handleWishActivity(activity);
                } else if ("CAMP_TAKEOVER".equals(activityType)) {
                    handleCampTakeoverActivity(activity);
                } else if ("BATTLE_V2".equals(activityType)) {
                    handleBattleV2(activity);
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "querySubplotsActivity err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 处理PK对战(BATTLE_V2)可领状态
     * 协议：com.alipay.antorchard.triggerSubplotsActivity
     * {"activityType":"BATTLE_V2","optionKey":"CONFIRM_RESULT"} 返回扩展中 reward.settledAmount=1000(MANURE)
     */
    private void handleBattleV2(JSONObject activity) {
        try {
            String activityId = activity.optString("activityId");
            JSONObject extend = new JSONObject(activity.optString("extend", "{}"));
            JSONObject resultInfo = extend.optJSONObject("result");
            JSONObject reward = extend.optJSONObject("reward");
            if (activityId.length() == 0 || resultInfo == null || reward == null) {
                return;
            }
            // 无奖励或奖励已发放(已确认过)则跳过
            if (!reward.optBoolean("hasReward") || reward.optBoolean("issued")) {
                return;
            }
            JSONObject joConfirm = new JSONObject(AntOrchardRpcCall.triggerSubplotsActivity(activityId, "BATTLE_V2", "CONFIRM_RESULT"));
            if (!MessageUtil.checkResultCode(TAG, joConfirm)) {
                return;
            }
            JSONObject confirmExtend = new JSONObject(joConfirm.optString("extend", "{}"));
            JSONObject confirmReward = confirmExtend.optJSONObject("reward");
            int settledAmount = confirmReward == null ? 0 : confirmReward.optInt("settledAmount");
            String battleResult = resultInfo.optString("result");
            String resultText = "WIN".equals(battleResult) ? "胜利" : ("LOSE".equals(battleResult) ? "失败" : battleResult);
            if (settledAmount > 0) {
                Log.farm("农场比赛🥊PK" + resultText + "结果#领取[" + settledAmount + "g肥料]");
            } else {
                Log.farm("农场比赛🥊PK" + resultText + "结果");
            }
        } catch (Throwable t) {
            Log.error(TAG, "handleBattleV2 err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 处理许愿活动
     */
    private void handleWishActivity(JSONObject activity) {
        try {
            String activityId = activity.getString("activityId");
            String status = activity.getString("status");

            // 已完成则领取奖励
            if ("FINISHED".equals(status)) {
                String result = AntOrchardRpcCall.receiveOrchardRights(activityId, "WISH");
                JSONObject jo = new JSONObject(result);
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    int amount = jo.getInt("amount");
                    Log.farm("农场许愿✨完成承诺#获得[" + amount + "g肥料]");
                    querySubplotsActivity("WISH"); // 重新查询状态
                }
                return;
            }

            // 未开始则许下承诺
            if ("NOT_STARTED".equals(status)) {
                Integer mainCount = orchardSpreadManureSceneList.get("main");
                int targetCount = mainCount != null && mainCount >= 10 ? 10 : (mainCount != null && mainCount >= 3 ? 3 : 0);

                if (targetCount > 0 && Boolean.TRUE.equals(orchardSpreadManure.getValue())) {
                    JSONObject extend = new JSONObject(activity.getString("extend"));
                    JSONArray options = extend.getJSONArray("wishActivityOptionList");

                    for (int i = 0; i < options.length(); i++) {
                        JSONObject option = options.getJSONObject(i);
                        if (option.getInt("taskRequire") == targetCount) {
                            String result = AntOrchardRpcCall.triggerSubplotsActivity(activityId, "WISH", option.getString("optionKey"));
                            if (MessageUtil.checkResultCode(TAG, new JSONObject(result))) {
                                Log.farm("农场许愿✨许下承诺[每日施肥" + targetCount + "次]");
                            }
                            break;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "handleWishActivity err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 处理营地接管活动
     */
    private void handleCampTakeoverActivity(JSONObject activity) {
        try {
            JSONObject extend = new JSONObject(activity.getString("extend"));
            JSONObject currentInfo = extend.getJSONObject("currentActivityInfo");
            String status = currentInfo.getString("activityStatus");

            // 待选择奖励
            if ("TO_CHOOSE_PRIZE".equals(status)) {
                JSONArray prizes = currentInfo.getJSONArray("recommendPrizeList");
                for (int i = 0; i < prizes.length(); i++) {
                    JSONObject prize = prizes.getJSONObject(i);
                    if ("FEILIAO".equals(prize.getString("prizeType"))) {
                        String result = AntOrchardRpcCall.choosePrize(prize.getString("sendOrderId"));
                        JSONObject jo = new JSONObject(result);
                        if (MessageUtil.checkResultCode(TAG, jo)) {
                            String prizeName = jo.getJSONObject("currentActivityInfo").getJSONObject("currentPrize").getString("prizeName");
                            Log.farm("速成奖励✨接受挑战#选择[" + prizeName + "]");
                        }
                        break;
                    }
                }
            }

            // 待完成任务
            if ("TO_DO_TASK".equals(status)) {
                JSONArray tasks = currentInfo.getJSONArray("taskList");
                handleTaskList(tasks);
                querySubplotsActivity("CAMP_TAKEOVER"); // 重新查询状态
            }
        } catch (Throwable t) {
            Log.error(TAG, "handleCampTakeoverActivity err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 查询余额宝收益
     */
    private void queryYebRevenueDetail() {
        try {
            String result = AntOrchardRpcCall.yebPlantSceneRevenuePage();
            JSONObject jo = new JSONObject(result);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }

            JSONArray revenueList = jo.getJSONArray("yebRevenueDetailList");
            for (int i = 0; i < revenueList.length(); i++) {
                JSONObject revenue = revenueList.getJSONObject(i);
                if ("I".equals(revenue.getString("orderStatus"))) {
                    String triggerResult = AntOrchardRpcCall.triggerYebMoneyTree();
                    JSONObject triggerJo = new JSONObject(triggerResult);
                    if (MessageUtil.checkResultCode(TAG, triggerJo)) {
                        JSONObject awardInfo = triggerJo.getJSONObject("result").optJSONObject("awardInfo");
                        if (awardInfo != null) {
                            String amount = awardInfo.getString("totalAmount");
                            Log.farm("芭芭农场🌳领取奖励[摇钱树]#获得[" + amount + "元余额宝收益]");
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "queryYebRevenueDetail err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 砸金蛋
     */
    private void smashedGoldenEgg(int unsmashedGoldenEggs) {
        try {
            // 循环砸蛋，因为你的RPC方法不支持批量
            for (int i = 0; i < unsmashedGoldenEggs; i++) {
                String response = AntOrchardRpcCall.smashedGoldenEgg();
                JSONObject jo = new JSONObject(response);

                if (MessageUtil.checkResultCode(TAG, jo)) {

                    JSONObject goldenEggInfoVO = jo.optJSONObject("goldenEggInfoVO");
                    int unsmashedGoldenEggsNow = goldenEggInfoVO != null ? goldenEggInfoVO.optInt("unsmashedGoldenEggs") : 0;
                    JSONArray batchSmashedList = jo.optJSONArray("batchSmashedList");
                    if (batchSmashedList != null && batchSmashedList.length() > 0) {
                        for (int j = 0; j < batchSmashedList.length(); j++) {
                            JSONObject smashedItem = batchSmashedList.optJSONObject(j);
                            if (smashedItem != null) {
                                int manureCount = smashedItem.optInt("manureCount", 0);
                                boolean jackpot = smashedItem.optBoolean("jackpot", false);
                                String unsmashedGoldenEggsString = "";
                                if (unsmashedGoldenEggsNow >= 0) {
                                    unsmashedGoldenEggsString = "[剩蛋" + unsmashedGoldenEggsNow + "个]";
                                }

                                String jackpotMessage = jackpot ? "（触发大奖）" : "";
                                Log.farm("砸出肥料🎖️" + manureCount + "g" + unsmashedGoldenEggsString + jackpotMessage + "#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
                            }
                        }
                    }

                } else {
                    Log.record("砸金蛋失败: " + jo.optString("resultDesc", "未知错误"));
                    Log.error("砸金蛋失败: " + jo.optString("resultDesc", "未知错误"));
                }

                // 每次砸蛋后等待一下
                TimeUtil.sleep(500);
            }
        } catch (Throwable t) {
            Log.error(TAG, "smashedGoldenEgg err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 领取小组件回访奖励
     */
    private void receiveOrchardVisitAward() {
        try {
            String response = AntOrchardRpcCall.receiveOrchardVisitAward();
            JSONObject jo = new JSONObject(response);

            if (!jo.optBoolean("success", false)) {
                Log.record("领取回访奖励失败: " + response);
                Log.error("领取回访奖励失败: " + response);
                return;
            }

            JSONArray awardList = jo.optJSONArray("orchardVisitAwardList");
            if (awardList == null || awardList.length() == 0) {
                Log.record("领取回访奖励失败: 无奖励，可能已领取过");
                Log.error("领取回访奖励失败: 无奖励，可能已领取过");
                Status.flagToday("orchardWidgetDailyAward", userId);
                return;
            }

            for (int i = 0; i < awardList.length(); i++) {
                JSONObject awardObj = awardList.optJSONObject(i);
                if (awardObj == null) {
                    continue;
                }

                int awardCount = awardObj.optInt("awardCount", 0);
                String awardDesc = awardObj.optString("awardDesc", "");

                Log.farm("回访奖励[" + awardDesc + "] " + awardCount + " g肥料");
            }
            Status.flagToday("orchardWidgetDailyAward", userId);
        } catch (Throwable t) {
            Log.error(TAG, "receiveOrchardVisitAward err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 限时挑战活动
     */
    private void limitedTimeChallenge() {
        try {
            // 使用无参版本，因为你的RPC方法不支持参数
            String response = AntOrchardRpcCall.orchardSyncIndex();
            JSONObject root = new JSONObject(response);

            if (!MessageUtil.checkResultCode(TAG, root)) {
                Log.record("orchardSyncIndex 查询失败: " + response);
                Log.error("orchardSyncIndex 查询失败: " + response);
                return;
            }

            // orchardSyncIndex 只带 syncIndexTypes=QUERY_MAIN_ACCOUNT_INFO，响应仅返回 farmMainAccountInfo，
            // 不含 limitedTimeChallenge；该字段缺失属于当前无进行中的限时挑战，写入 runtime 即可，避免污染记录日志。
            JSONObject challenge = root.optJSONObject("limitedTimeChallenge");
            if (challenge == null) {
                Log.i("芭芭农场限时挑战当前无进行中的活动，跳过");
                return;
            }

            int currentRound = challenge.optInt("currentRound", 0);
            if (currentRound <= 0) {
                Log.record("currentRound 无效：" + currentRound);
                return;
            }

            JSONArray taskArray = challenge.optJSONArray("limitedTimeChallengeTasks");
            if (taskArray == null) {
                Log.record("limitedTimeChallengeTasks 字段不存在或不是数组");
                return;
            }

            int targetIdx = currentRound - 1;
            if (targetIdx < 0 || targetIdx >= taskArray.length()) {
                Log.record("当前轮数 " + currentRound + " 对应下标 " + targetIdx + " 超出数组长度: " + taskArray.length());
                return;
            }

            JSONObject roundTask = taskArray.optJSONObject(targetIdx);
            if (roundTask == null) {
                Log.record("第 " + currentRound + " 轮任务不存在");
                return;
            }

            boolean ongoing = roundTask.optBoolean("ongoing", false);
            String MtaskStatus = roundTask.optString("taskStatus");
            String MtaskId = roundTask.optString("taskId");
            int MawardCount = roundTask.optInt("awardCount", 0);

            if ("FINISHED".equals(MtaskStatus) && ongoing) {
                Log.record("第 " + currentRound + " 轮 奖励未领取，尝试领取");
                String awardResp = AntOrchardRpcCall.receiveTaskAward("ORCHARD_LIMITED_TIME_CHALLENGE", MtaskId);
                JSONObject joo = new JSONObject(awardResp);
                if (MessageUtil.checkResultCode(TAG, joo)) {
                    Log.farm("第 " + currentRound + " 轮 限时任务🎁[肥料 * " + MawardCount + "]");
                } else {
                    String desc = joo.optString("desc", "未知错误");
                    Log.record("芭芭农场 限时任务 错误：" + desc);
                    Log.error("芭芭农场 限时任务 错误：" + desc);
                }
                return;
            }

            if (!"TODO".equals(roundTask.optString("taskStatus"))) {
                Log.record("警告：第 " + currentRound + " 轮任务非 TODO，状态=" + roundTask.optString("taskStatus"));
                return;
            }

            JSONArray childTasks = roundTask.optJSONArray("childTaskList");
            if (childTasks == null) {
                Log.record("警告：第 " + currentRound + " 轮无子任务列表");
                return;
            }

            Log.record("开始处理第 " + currentRound + " 轮的 " + childTasks.length() + " 个子任务");

            for (int i = 0; i < childTasks.length(); i++) {
                JSONObject child = childTasks.optJSONObject(i);
                if (child == null || !"TODO".equals(child.optString("taskStatus"))) {
                    continue;
                }

                String childTaskId = child.optString("taskId", "未知ID");
                String actionType = child.optString("actionType");
                String groupId = child.optString("groupId");
                String sceneCode = child.optString("sceneCode");

                if ("GROUP_1_STEP_3_GAME_WZZT_30s".equals(groupId)) {
                    continue;
                }

                Log.record("------ 开始处理子任务 " + i + " | ID=" + childTaskId + " ------");

                switch (actionType) {
                    case "SPREAD_MANURE":
                        if (!Boolean.TRUE.equals(orchardSpreadManure.getValue())) {
                            Log.record("限时挑战施肥任务[农场施肥未开启][跳过]");
                            break;
                        }
                        int taskRequire = child.optInt("taskRequire", 0);
                        int taskProgress = child.optInt("taskProgress", 0);
                        int need = taskRequire - taskProgress;
                        if (need > 0) {
                            Log.record("施肥任务需补充 " + need + " 次");
                            for (int j = 0; j < need; j++) {
                                // 修复：传递正确的wua参数
                                String wua = getWua();
                                String spreadResultStr = AntOrchardRpcCall.orchardSpreadManure("main", false, wua);
                                Log.record("施肥第 " + (j + 1) + " 次结果：" + spreadResultStr);
                                JSONObject resultJson = new JSONObject(spreadResultStr);
                                if (!MessageUtil.checkResultCode(TAG, resultJson)) {
                                    Log.record("芭芭农场 orchardSpreadManure 错误：" + resultJson.optString("resultDesc"));
                                    Log.error("芭芭农场 orchardSpreadManure 错误：" + resultJson.optString("resultDesc"));
                                    return;
                                }
                            }
                            Log.record("施肥任务成功完成 " + need + " 次");
                        }
                        break;

                    case "GAME_CENTER":
                        String r = AntOrchardRpcCall.noticeGame("2021004165643274");
                        JSONObject jr = new JSONObject(r);
                        if (MessageUtil.checkResultCode(TAG, jr)) {
                            Log.record("游戏任务触发成功 → 子任务应当自动完成");
                        } else {
                            Log.record("游戏任务触发失败，返回: " + r);
                            Log.error("游戏任务触发失败，返回: " + r);
                        }
                        break;

                    case "VISIT":
                        // 广告任务处理（简化为直接完成）
                        JSONObject displayCfg = child.optJSONObject("taskDisplayConfig");
                        if (displayCfg == null || displayCfg.optString("targetUrl", "").isEmpty()) {
                            Log.record("任务没有 taskDisplayConfig，无法继续");
                            continue;
                        }

                        // 对于VISIT类型的任务，尝试直接调用finishTask
                        // 注意：这里childTaskId作为taskType参数传递
                        String finishResult = AntOrchardRpcCall.finishTask(sceneCode, childTaskId);
                        JSONObject finishJo = new JSONObject(finishResult);
                        if (MessageUtil.checkResultCode(TAG, finishJo)) {
                            Log.record("广告任务触发成功");
                        } else {
                            Log.record("广告任务触发失败: " + finishResult);
                            Log.error("广告任务触发失败: " + finishResult);
                        }
                        break;

                    default:
                        Log.record("无法处理的任务类型：" + childTaskId + " | actionType=" + actionType);
                        break;
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "limitedTimeChallenge err:");
            Log.printStackTrace(TAG, t);
        }
    }

    // 内部枚举定义
    public enum PlantScene {
        main("主场景"), yeb("余额宝场景");

        private final String nickname;

        PlantScene(String nickname) {
            this.nickname = nickname;
        }

        public String nickname() {
            return nickname;
        }

        public static PlantScene[] getEntries() {
            return values();
        }

        // 用于获取选项列表的静态方法
        public static List<String> getList() {
            List<String> list = new ArrayList<>();
            for (PlantScene scene : values()) {
                list.add(scene.name());
            }
            return list;
        }
    }

    public interface DriveAnimalType {
        int NONE = 0;
        int ALL = 1;
        String[] nickNames = {"不操作", "驱赶所有"};
    }

    public enum TaskStatus {
        TODO, FINISHED, RECEIVED
    }
}