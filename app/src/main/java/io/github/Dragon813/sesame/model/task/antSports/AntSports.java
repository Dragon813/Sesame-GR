package io.github.Dragon813.sesame.model.task.antSports;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.data.ConfigV2;
import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.ModelGroup;
import io.github.Dragon813.sesame.data.TokenConfig;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.ChoiceModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectModelField;
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.entity.AlipayAntSportsTaskList;
import io.github.Dragon813.sesame.entity.WalkPathThemeMapList;
import io.github.Dragon813.sesame.entity.AlipayUser;
import io.github.Dragon813.sesame.entity.WalkPath;
import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.hook.Toast;
import io.github.Dragon813.sesame.model.task.antGame.TaskAlternative;
import io.github.Dragon813.sesame.model.base.TaskCommon;
import io.github.Dragon813.sesame.model.extensions.ExtensionsHandle;
import io.github.Dragon813.sesame.model.task.antStall.AntStall;
import io.github.Dragon813.sesame.model.task.antStall.AntStallRpcCall;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.TaskIconUtil;
import io.github.Dragon813.sesame.util.MessageUtil;
import io.github.Dragon813.sesame.util.RandomUtil;
import io.github.Dragon813.sesame.util.Status;
import io.github.Dragon813.sesame.util.StringUtil;
import io.github.Dragon813.sesame.util.TimeUtil;
import io.github.Dragon813.sesame.util.idMap.AntSportsTaskListMap;
import io.github.Dragon813.sesame.util.idMap.AntStallTaskListMap;
import io.github.Dragon813.sesame.util.idMap.PathThemeMapListMap;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

public class AntSports extends ModelTask {

    private static final String TAG = AntSports.class.getSimpleName();

    private int tmpStepCount = -1;
    private BooleanModelField walk;
    private ChoiceModelField PathThemeMapList;
    private BooleanModelField walkMinimumCompleteCount;
    private BooleanModelField receiveCoinAsset;
    private ChoiceModelField donateCharityCoinType;
    private IntegerModelField donateCharityCoinAmount;
    private BooleanModelField coinExchangeDoubleCard;
    private IntegerModelField minExchangeCount;
    private IntegerModelField earliestSyncStepTime;
    private IntegerModelField latestExchangeTime;
    private IntegerModelField syncStepCount;
    private BooleanModelField tiyubiz;
    private BooleanModelField club;
    private ChoiceModelField clubTrainItemType;
    private ChoiceModelField clubTradeMemberType;
    private SelectModelField clubTradeMemberList;
    private BooleanModelField sportsTasks;
    private BooleanModelField AutoAntSportsTaskList;
    private SelectModelField AntSportsTaskList;
    private BooleanModelField neverLand;

    // 处理签到
    private BooleanModelField QUERY_SIGN;
    // 处理任务中心

    private BooleanModelField QUERY_TASK_CENTER;

    // 处理气泡任务
    private BooleanModelField QUERY_BUBBLE_TASK;

    // 兑换权益
    private BooleanModelField QUERY_ITEM_LIST;

    //能量泵
    private BooleanModelField WALK_GRID;

    private IntegerModelField WALK_GRID_LIMIT;

    private IntegerModelField WALK_GRID_MAX;

    private BooleanModelField MapListSwitch;

    private BooleanModelField awardspecialActivityReceive;

    private SelectModelField neverLandBenefitList;
    private ChoiceModelField energyStrategy;

    /**
     * 3小时公益
     */
    private final ThreeHoursCharity threeHoursCharity = new ThreeHoursCharity();

    /**
     * 体育乐游记(alisports dog 活动)
     */
    private final SportsLeYouJi sportsLeYouJi = new SportsLeYouJi();

    @Override
    public String getName() {
        return "运动";
    }

    @Override
    public ModelGroup getGroup() {
        return ModelGroup.SPORTS;
    }

    @Override
    public ModelFields getFields() {
        ModelFields modelFields = new ModelFields();
        modelFields.addField(walk = new BooleanModelField("walk", "行走路线 | 开启", false));
        // 确保 nickNames 和 values 已初始化
        WalkPathThemeMapList.getList();
        modelFields.addField(PathThemeMapList = new ChoiceModelField("PathThemeMapList", "行走路线 | 路线主题", 0, WalkPathThemeMapList.nickNames));
        modelFields.addField(walkMinimumCompleteCount = new BooleanModelField("walkMinimumCompleteCount", "全主题路线(选最少完成数) | 开启", false));
        modelFields.addField(sportsTasks = new BooleanModelField("sportsTasks", "运动任务", false));
        modelFields.addField(AutoAntSportsTaskList = new BooleanModelField("AutoAntSportsTaskList", "运动任务 | 推荐黑白名单", true));
        modelFields.addField(AntSportsTaskList = new SelectModelField("AntSportsTaskList", "运动任务 | 黑名单列表", new LinkedHashSet<>(), AlipayAntSportsTaskList::getList));
        modelFields.addField(receiveCoinAsset = new BooleanModelField("receiveCoinAsset", "收运动币", false));
        modelFields.addField(club = new BooleanModelField("club", "抢好友 | 开启", false));
        modelFields.addField(clubTrainItemType = new ChoiceModelField("clubTrainItemType", "抢好友 | 训练动作", TrainItemType.NONE, TrainItemType.nickNames));
        modelFields.addField(clubTradeMemberType = new ChoiceModelField("clubTradeMemberType", "抢好友 | 抢购动作", TradeMemberType.NONE, TradeMemberType.nickNames));
        modelFields.addField(clubTradeMemberList = new SelectModelField("clubTradeMemberList", "抢好友 | 好友列表", new LinkedHashSet<>(), AlipayUser::getList));
        modelFields.addField(tiyubiz = new BooleanModelField("tiyubiz", "文体中心", false));
        modelFields.addField(syncStepCount = new IntegerModelField("syncStepCount", "同步步数 | 自定义", 22000));
        modelFields.addField(earliestSyncStepTime = new IntegerModelField("earliestSyncStepTime", "同步步数 | 最早同步时间(24小时制)", 7, 0, 23));
        modelFields.addField(latestExchangeTime = new IntegerModelField("latestExchangeTime", "行走捐 | 最晚捐步时间(24小时制)", 22));
        modelFields.addField(minExchangeCount = new IntegerModelField("minExchangeCount", "行走捐 | 最小捐步步数", 10));
        threeHoursCharity.addFields(modelFields);
        sportsLeYouJi.addFields(modelFields);
        modelFields.addField(neverLand = new BooleanModelField("neverLand", "健康岛 | 开启", false));
        modelFields.addField(QUERY_SIGN = new BooleanModelField("QUERY_SIGN", "健康岛 | 每日签到", false));
        modelFields.addField(QUERY_TASK_CENTER = new BooleanModelField("QUERY_TASK_CENTER", "健康岛 | 做任务 加能量", false));
        modelFields.addField(QUERY_BUBBLE_TASK = new BooleanModelField("QUERY_BUBBLE_TASK", "健康岛 | 领取能量球奖励", false));
        modelFields.addField(QUERY_ITEM_LIST = new BooleanModelField("QUERY_ITEM_LIST", "健康岛 | 健康能量兑好礼", false));
        modelFields.addField(WALK_GRID = new BooleanModelField("WALK_GRID", "健康岛 | 能量泵", false));
        modelFields.addField(WALK_GRID_MAX = new IntegerModelField("WALK_GRID_MAX", "健康岛 | 单次执行能量泵最大次数(不限:0)", 5));
        modelFields.addField(WALK_GRID_LIMIT = new IntegerModelField("WALK_GRID_LIMIT", "健康岛 | 使用能量泵剩余能量值(低于该值停止使用)", 10000));
        modelFields.addField(MapListSwitch = new BooleanModelField("MapListSwitch", "健康岛 | 自动切岛", false));
        modelFields.addField(awardspecialActivityReceive = new BooleanModelField("awardspecialActivityReceive", "健康岛 | 领取活动岛奖励", false));

        // 设置页分组：父开关开启时展开子项，关闭时收起
        modelFields.bindParent("walk", "PathThemeMapList", "walkMinimumCompleteCount");
        modelFields.bindParent("sportsTasks", "AutoAntSportsTaskList", "AntSportsTaskList");
        modelFields.bindParent("club", "clubTrainItemType", "clubTradeMemberType", "clubTradeMemberList");
        modelFields.bindParent("neverLand", "QUERY_SIGN", "QUERY_TASK_CENTER", "QUERY_BUBBLE_TASK", "QUERY_ITEM_LIST", "WALK_GRID", "WALK_GRID_MAX", "WALK_GRID_LIMIT", "MapListSwitch", "awardspecialActivityReceive");
        modelFields.bindParent("sportsLeYouJi", "sportsLeYouJiGainPoints", "sportsLeYouJiDoTasks", "sportsLeYouJiSwitchRecord", "sportsLeYouJiMaxTask", "sportsLeYouJiMaxForward");

        return modelFields;
    }

    public static final String DISPLAY_NAME = "悦动健康岛";
    public static final ModelGroup MODULE_GROUP = ModelGroup.SPORTS;

    @Override
    public void boot(ClassLoader classLoader) {
        try {
            XposedHelpers.findAndHookMethod("com.alibaba.health.pedometer.core.datasource.PedometerAgent", classLoader, "readDailyStep", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    int hour = Integer.parseInt(Log.getFormatTime().split(":")[0]);
                    int originStep = (Integer) param.getResult();
                    int step = tmpStepCount();
                    if (!Status.hasFlagToday("sport::syncStep") && hour >= earliestSyncStepTime.getValue() && originStep < step) {
                        param.setResult(step);
                    }
                }
            });
            Log.i(TAG, "hook readDailyStep successfully");
        } catch (Throwable t) {
            Log.error(TAG, "hook readDailyStep err:");
            Log.printStackTrace(TAG, t);
        }
    }

    @Override
    public Boolean check() {
        if (TaskCommon.IS_ENERGY_TIME) {
            Log.other("任务暂停⏸️支付宝运动:当前为仅收能量时间");
            return false;
        }
        return true;
    }

    @Override
    public void run() {
        try {
            int hour = Integer.parseInt(Log.getFormatTime().split(":")[0]);
            if (!Status.hasFlagToday("sport::syncStep") && hour >= earliestSyncStepTime.getValue()) {
                JSONObject jo = new JSONObject(AntSportsRpcCall.queryWalkStep());
                if (!MessageUtil.checkResultCode(TAG, jo)) {
                    return;
                }
                int stepCount = jo.optInt("stepCount");
                addChildTask(new ChildModelTask("syncStep", () -> {
                    int step = tmpStepCount();
                    if (stepCount < step) {
                        try {
                            if (syncStep(step)) {
                                Toast.show("同步步数🏃🏻‍♂️[" + step + "步]");
                                Log.other("同步步数🏃🏻‍♂️[" + step + "步]#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
                                Status.flagToday("sport::syncStep");
                            } else {
                                Log.record("同步运动步数失败:" + step);
                                Log.error("同步运动步数失败:" + step);
                            }
                        } catch (Throwable t) {
                            Log.printStackTrace(TAG, t);
                        }
                    }
                }));
            }

            if (walk.getValue()) {
                walk(syncStepCount.getValue());
            }

            //初始任务列表
            if (!Status.hasFlagToday("BlackList::initAntSports")) {
                initAntSportsTaskListMap(AutoAntSportsTaskList.getValue(), sportsTasks.getValue());
                Status.flagToday("BlackList::initAntSports");
            }

            //初始化行走主题列表
            if (!Status.hasFlagToday("WalkPathTheme::init")) {
                initWalkPathThemeMap();
                Status.flagToday("WalkPathTheme::init");
            }


            if (minExchangeCount.getValue() > 0) {
                queryWalkStep();
            }

            if (tiyubiz.getValue()) {
                userTaskGroupQuery("SPORTS_DAILY_SIGN_GROUP");
                userTaskGroupQuery("SPORTS_DAILY_GROUP");
                userTaskRightsReceive();
                pathFeatureQuery();
                //{"error":3000,"errorMessage":"系统出错，正在排查","errorNo":3,"errorTip":"3000"}
            }

            if (club.getValue()) {
                queryClubHome();
            }

            if (sportsTasks.getValue()) {
                sportsTasks();
            }

            if (receiveCoinAsset.getValue()) {
                receiveCoinAsset();
                AntSportsRpcCall.pickAllEnergyBall();
            }

            //执行悦动健康岛
            if (neverLand.getValue()) {
                neverlandrun();
                // 悦动健康岛信息记录
                healthIslandInfo();
            }

            // 运动信息记录
            sportsInfo();

            // 行走路线信息记录(仅开启"行走路线"时查询)
            if (walk.getValue()) {
                routeInfo();
            }

            // 3小时公益(放在体育乐游记之前执行)
            if (threeHoursCharity.getEnabledField().getValue()) {
                threeHoursCharity.run();
            }

            // 体育乐游记(放在运动任务最后执行, 避免长耗时任务拖住前面的运动功能)
            if (sportsLeYouJi.getEnabledField().getValue()) {
                sportsLeYouJi.run();
            }

        } catch (Throwable t) {
            Log.error(TAG, "start.run err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 同步运动步数到服务端。
     * 10.6.x(旧版): RpcManager 通过静态工厂 a() 获取单例, 再调用实例方法 a(int, boolean, String)。
     * 10.8.x/12.x(中/新版): 静态工厂已被移除, 单例迁移到
     * com.alipay.mobile.healthcommon.obfuscated.c.a 的静态字段(10.8.66 反编译字段名 a/f198771a, 12.12.50 为 a),
     * 实例方法名与签名保持不变。因此这里先按旧版取单例, 失败再走新版单例字段。
     */
    private boolean syncStep(int step) {
        try {
            ClassLoader classLoader = ApplicationHook.getClassLoader();
            Class<?> rpcManagerClass = classLoader.loadClass("com.alibaba.health.pedometer.intergation.rpc.RpcManager");
            Object rpcManager;
            try {
                rpcManager = XposedHelpers.callStaticMethod(rpcManagerClass, "a");
            } catch (Throwable oldVersionError) {
                Class<?> holderClass = classLoader.loadClass("com.alipay.mobile.healthcommon.obfuscated.c.a");
                Object holder;
                try {
                    holder = XposedHelpers.getStaticObjectField(holderClass, "a");
                } catch (Throwable fieldError) {
                    holder = XposedHelpers.getStaticObjectField(holderClass, "f198771a");
                }
                rpcManager = holder;
            }
            return (Boolean) XposedHelpers.callMethod(rpcManager, "a", step, Boolean.FALSE, "system");
        } catch (Throwable t) {
            Log.error(TAG, "syncStep err:");
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    /**
     * 行走路线信息记录(信息记录): 当前路线/城市/累计走路数据, 读不到的字段以空格占位, 仅walk开关开启时执行
     */
    private void routeInfo() {
        String joinedPathId = "";
        Integer todayStepCount = null;
        Integer totalEnergyNum = null;
        String totalGoDistanceKm = "";
        String totalGoStepCount = "";
        String pathName = "";
        String cityName = "";
        String themeName = "";             // 当前路线所属主题名(queryPath.path.themeId与queryThemeList条目匹配)
        String pathThemeId = "";
        String pathLength = "";
        String pathStepCount = "";
        Integer themeCount = null;         // 主题数(queryThemeList.themeList)
        Integer cityCount = null;          // 城市数(所有主题queryWorldMap的cityList去重)
        Integer receiveKnowledgeSum = null; // 已收见闻总数(所有城市receiveKnowledgeCount之和)
        Integer pathCount = null;          // 线路总数(所有城市的cityPathList条数累计)
        Integer pathCompleteTimes = null;  // 完成所有线路次数(所有城市每条线路completeCount之和)
        Integer completedPathCount = null; // 服务端累计完成线路次数
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryUser());
            if (MessageUtil.checkSuccess(TAG, jo)) {
                JSONObject data = jo.optJSONObject("data");
                if (data != null) {
                    joinedPathId = data.optString("joinedPathId", "");
                    JSONObject myPositionModel = data.optJSONObject("myPositionModel");
                    if (myPositionModel != null && myPositionModel.has("stepCount")) {
                        todayStepCount = myPositionModel.optInt("stepCount");
                    }
                    if (data.has("totalEnergyNum")) {
                        totalEnergyNum = data.optInt("totalEnergyNum");
                    }
                    totalGoDistanceKm = data.optString("totalGoDistanceKm", "");
                    totalGoStepCount = data.optString("totalGoStepCount", "");
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "routeInfo queryUser err:");
            Log.printStackTrace(TAG, t);
        }
        if (!StringUtil.isEmpty(joinedPathId)) {
            try {
                JSONObject data = queryPath(joinedPathId);
                if (data != null) {
                    JSONObject path = data.optJSONObject("path");
                    if (path != null) {
                        pathName = path.optString("name", "");
                        pathLength = path.optString("pathLength", "");
                        pathStepCount = path.optString("pathStepCount", "");
                        pathThemeId = path.optString("themeId", "");
                    }
                    JSONObject cityDetailVO = data.optJSONObject("cityDetailVO");
                    if (cityDetailVO != null) {
                        cityName = cityDetailVO.optString("name", "");
                    }
                    if (data.has("completedPathCount")) {
                        completedPathCount = data.optInt("completedPathCount");
                    }
                }
            } catch (Throwable t) {
                Log.error(TAG, "routeInfo queryPath err:");
                Log.printStackTrace(TAG, t);
            }
        }
        // 主题/城市/线路三级统计(独立容错,失败不影响主输出; 单主题或单城市失败跳过)
        try {
            JSONObject joTheme = new JSONObject(AntSportsRpcCall.queryThemeList());
            if (MessageUtil.checkSuccess(TAG, joTheme)) {
                JSONObject dataTheme = joTheme.optJSONObject("data");
                if (dataTheme != null) {
                    JSONArray themeList = dataTheme.optJSONArray("themeList");
                    if (themeList != null) {
                        themeCount = themeList.length();
                        // 遍历所有主题的世界地图: 收集城市(按cityId去重)与已收见闻总数
                        Set<String> cityIdSet = new LinkedHashSet<>();
                        int knowledgeSum = 0;
                        for (int i = 0; i < themeList.length(); i++) {
                            JSONObject themeItem = themeList.optJSONObject(i);
                            if (themeItem == null) {
                                continue;
                            }
                            String themeId = themeItem.optString("themeId", "");
                            if (StringUtil.isEmpty(themeId)) {
                                continue;
                            }
                            // 匹配当前路线所属主题名
                            if (!StringUtil.isEmpty(pathThemeId) && pathThemeId.equals(themeId)) {
                                themeName = themeItem.optString("themeName", "");
                            }
                            JSONObject worldMapData = queryWorldMap(themeId);
                            if (worldMapData == null) {
                                continue;
                            }
                            JSONArray cityList = worldMapData.optJSONArray("cityList");
                            if (cityList == null) {
                                continue;
                            }
                            for (int j = 0; j < cityList.length(); j++) {
                                JSONObject cityItem = cityList.optJSONObject(j);
                                if (cityItem == null) {
                                    continue;
                                }
                                JSONObject knowledge = cityItem.optJSONObject("knowledge");
                                if (knowledge == null) {
                                    // 无knowledge数据的条目(如"全国")不计入城市与见闻
                                    continue;
                                }
                                String cityId = cityItem.optString("cityId", "");
                                if (!cityIdSet.contains(cityId)) {
                                    cityIdSet.add(cityId);
                                }
                                knowledgeSum += knowledge.optInt("receiveKnowledgeCount", 0);
                            }
                        }
                        if (!cityIdSet.isEmpty()) {
                            cityCount = cityIdSet.size();
                            receiveKnowledgeSum = knowledgeSum;
                            // 线路总数与完成次数: 逐城市统计该城市线路条数并累加每条线路完成次数
                            int totalPathCount = 0;
                            int totalCompleteTimes = 0;
                            for (String cityId : cityIdSet) {
                                if (StringUtil.isEmpty(cityId)) {
                                    continue;
                                }
                                JSONObject cityData = queryCityPath(cityId);
                                if (cityData == null) {
                                    continue;
                                }
                                JSONArray cityPathList = cityData.optJSONArray("cityPathList");
                                if (cityPathList == null) {
                                    continue;
                                }
                                totalPathCount += cityPathList.length();
                                for (int k = 0; k < cityPathList.length(); k++) {
                                    JSONObject cityPath = cityPathList.optJSONObject(k);
                                    if (cityPath != null) {
                                        totalCompleteTimes += cityPath.optInt("completeCount", 0);
                                    }
                                }
                            }
                            pathCount = totalPathCount;
                            pathCompleteTimes = totalCompleteTimes;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "routeInfo queryThemeList err:");
            Log.printStackTrace(TAG, t);
        }
        // 当前[主题-城市-路线], 缺失的层级自动省略
        StringBuilder routeDesc = new StringBuilder();
        if (!StringUtil.isEmpty(themeName)) {
            routeDesc.append(themeName).append("-");
        }
        if (!StringUtil.isEmpty(cityName)) {
            routeDesc.append(cityName).append("-");
        }
        routeDesc.append(pathName);
        Log.info("行走路线🚶[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]今日步数" + Log.n(todayStepCount) + ";当前[" + routeDesc + "](" + pathLength + "km/" + pathStepCount + "步);累计走路" + totalGoStepCount + "步/" + totalGoDistanceKm + "km;路线能量" + Log.n(totalEnergyNum) + ";主题" + Log.n(themeCount) + "个;城市" + Log.n(cityCount) + "个见闻" + Log.n(receiveKnowledgeSum) + ";线路" + Log.n(pathCount) + "条完成" + Log.n(pathCompleteTimes) + "次" + (completedPathCount != null ? ";累计完成" + completedPathCount + "次" : "") + ";");
    }

    public int tmpStepCount() {
        if (tmpStepCount >= 0) {
            return tmpStepCount;
        }
        tmpStepCount = syncStepCount.getValue();
        if (tmpStepCount > 0) {
            tmpStepCount = RandomUtil.nextInt(tmpStepCount, tmpStepCount + 2000);
            if (tmpStepCount > 100000) {
                tmpStepCount = 100000;
            }
        }
        return tmpStepCount;
    }

    public static void initAntSportsTaskListMap(boolean AutoAntSportsTaskList, boolean sportsTasks) {
        try {
            //初始化AntSportsTaskListMap
            AntSportsTaskListMap.load();
            Set<String> blackList = new HashSet<>();
            blackList.add("下载登录AI健康管家");

            Set<String> whiteList = new HashSet<>();// 从黑名单中移除该任务
            for (String task : blackList) {
                AntSportsTaskListMap.add(task, "");
            }

            if (sportsTasks) {
                JSONObject jo = new JSONObject(AntSportsRpcCall.queryCoinTaskPanel());
                if (MessageUtil.checkSuccess(TAG, jo)) {
                    jo = jo.getJSONObject("data");
                    if (jo.has("taskList")) {
                        JSONArray taskLists = jo.getJSONArray("taskList");
                        for (int i = 0; i < taskLists.length(); i++) {
                            JSONObject taskList = taskLists.getJSONObject(i);
                            String taskName = taskList.getString("taskName");
                            AntSportsTaskListMap.add(taskName, TaskIconUtil.extractIcon(taskList));
                        }
                    }
                }

                //保存任务到配置文件
                AntSportsTaskListMap.save();
                Log.record("同步任务🉑运动任务列表");

                //自动按模块初始化设定调整黑名单和白名单
                if (AutoAntSportsTaskList) {
                    // 初始化黑白名单（使用集合统一操作）
                    ConfigV2 config = ConfigV2.INSTANCE;
                    ModelFields AntSports = config.getModelFieldsMap().get("AntSports");
                    SelectModelField AntSportsTaskList = (SelectModelField) AntSports.get("AntSportsTaskList");
                    if (AntSportsTaskList == null) {
                        return;
                    }
                    // 2. 批量添加黑名单任务（确保存在）
                    Set<String> currentValues = AntSportsTaskList.getValue();//该处直接返回列表地址
                    if (currentValues != null) {
                        for (String task : blackList) {
                            if (!currentValues.contains(task)) {
                                AntSportsTaskList.add(task, 0);
                            }
                        }
                    }
                    currentValues = AntSportsTaskList.getValue();//该处直接返回列表地址
                    if (currentValues != null) {

                        // 3. 批量移除白名单任务（从现有列表中删除）
                        for (String task : whiteList) {
                            if (currentValues.contains(task)) {
                                currentValues.remove(task);
                            }
                        }
                    }
                    // 4. 保存配置
                    if (ConfigV2.save(UserIdMap.getCurrentUid(), false)) {
                        Log.record("黑白名单🈲运动任务自动设置: " + AntSportsTaskList.getValue());
                    } else {
                        Log.record("运动任务黑白名单设置失败");
                        Log.error("运动任务黑白名单设置失败");
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "initSportsTaskListMap err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void initWalkPathThemeMap() {
        //初始化PathThemeMapListMap
        PathThemeMapListMap.load();
        try {
            String result = AntSportsRpcCall.queryThemeList();
            JSONObject jo = new JSONObject(result);
            JSONObject data = jo.optJSONObject("data");
            if (data != null) {
                JSONArray themeList = data.optJSONArray("themeList");
                if (themeList != null) {
                    for (int i = 0; i < themeList.length(); i++) {
                        JSONObject theme = themeList.optJSONObject(i);
                        String themeId = theme.optString("themeId");
                        String themeName = theme.optString("themeName");
                        if (themeId != null && !themeId.isEmpty() && themeName != null && !themeName.isEmpty()) {
                            PathThemeMapListMap.add(themeId, themeName);
                        }
                    }
                }
            }
            PathThemeMapListMap.save();
            Log.record("同步路线主题" + PathThemeMapListMap.getMap());

        } catch (Throwable t) {
            Log.error(TAG, "initWalkPathThemeMap err:");
            Log.printStackTrace(TAG, t);
        }

    }

    // 运动
    private void sportsTasks() {
        try {
            java.util.Set<String> delegatedKeys = new java.util.LinkedHashSet<>();
            signInCoinTask();
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryCoinTaskPanel());
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return;
            }
            jo = jo.getJSONObject("data");
            if (!jo.has("taskList")) {
                return;
            }
            JSONArray taskList = jo.getJSONArray("taskList");
            for (int i = 0; i < taskList.length(); i++) {
                jo = taskList.getJSONObject(i);
                String taskName = jo.getString("taskName");
                String taskStatus = jo.getString("taskStatus");
                if (TaskStatus.HAS_RECEIVED.name().equals(taskStatus)) {
                    break;
                }

                if (TaskStatus.WAIT_RECEIVE.name().equals(taskStatus)) {
                    String assetId = jo.getString("assetId");
                    int prizeAmount = jo.getInt("prizeAmount");
                    if (receiveCoinAsset(assetId, prizeAmount, taskName)) {
                        TimeUtil.sleep(1000);
                    }
                    continue;
                }
                //黑名单任务跳过（游戏/跳转第三方任务由 TaskAlternative 执行一次后跳过）
                if (AntSportsTaskList.getValue().contains(taskName)) {
                    if (TaskAlternative.handleGameTask(new TaskAlternative.GameTask("AntSportsTaskList", taskName, "", "", TaskStatus.WAIT_COMPLETE.name().equals(taskStatus) ? "TODO" : taskStatus).bizKey(jo.optString("taskId")).taskPlayType(jo.optString("taskPlayType", jo.optString("taskProdPlayType"))).taskMode(jo.optString("taskMode")).taskSceneCode("ANTSPORTS").scene("ANTSPORTS", "medical_health").version(AntSportsRpcCall.VERSION))) {
                        delegatedKeys.add(jo.optString("taskId"));
                    }
                    continue;
                }
                if (!jo.has("taskAction")) {
                    continue;
                }
                if (TaskStatus.WAIT_COMPLETE.name().equals(taskStatus)) {
                    String taskAction = jo.getString("taskAction");
                    String taskId = jo.getString("taskId");
                    if (jo.optBoolean("multiTask")) {
                        int currentNum = jo.getInt("currentNum") + 1;
                        int limitConfigNum = jo.getInt("limitConfigNum");
                        taskName = taskName.replaceAll("（.*/.*）", "(" + currentNum + "/" + limitConfigNum + ")");
                    }
                    if (jo.optBoolean("needSignUp") && !signUpTask(taskId)) {
                        continue;
                    }
                    if (completeTask(taskAction, taskId, taskName)) {
                        TimeUtil.sleep(2000);
                    }
                    continue;
                }

                //兜底操作
                String taskAction = jo.getString("taskAction");
                String taskId = jo.getString("taskId");
                completeTask(taskAction, taskId, taskName);
            }
            //执行结束后按轮次回查：游戏/第三方跳转任务落账是异步的，已结算的立即补领
            TaskAlternative.pollDelegatedRewards(this::querySportsTaskList, item -> item.optString("taskId"), item -> {
                String status = item.optString("taskStatus");
                if ("HAS_RECEIVED".equals(status) || "RECEIVED".equals(status) || "COMPLETED".equals(status)) {
                    return true;
                }
                if ("WAIT_RECEIVE".equals(status) || "FINISHED".equals(status) || "TO_RECEIVE".equals(status)) {
                    return receiveCoinAsset(item.optString("assetId"), item.optInt("prizeAmount"), item.optString("taskName"));
                }
                return false;
            }, delegatedKeys, 3, 1500);
        } catch (Throwable t) {
            Log.error(TAG, "sportsTasks err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private JSONArray querySportsTaskList() {
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryCoinTaskPanel());
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return null;
            }
            JSONObject data = jo.optJSONObject("data");
            return data == null ? null : data.optJSONArray("taskList");
        } catch (Throwable t) {
            Log.error(TAG, "querySportsTaskList err:");
            Log.printStackTrace(TAG, t);
        }
        return null;
    }

    private Boolean signUpTask(String taskId) {
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.signUpTask(taskId));
            if (MessageUtil.checkSuccess(TAG, jo)) {
                return true;
            }
        } catch (Throwable t) {
            Log.error(TAG, "signUpTask err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private Boolean completeTask(String taskAction, String taskId, String taskName) {
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.completeTask(taskAction, taskId));
            //检查并标记黑名单任务
            MessageUtil.checkResultCodeAndMarkTaskBlackList("AntSportsTaskList", taskName, jo);
            if (MessageUtil.checkSuccess(TAG, jo)) {
                Log.other("运动任务🧾完成[得运动币:" + taskName + "]");
                TimeUtil.sleep(1000);
                return true;
            }
        } catch (Throwable t) {
            Log.error(TAG, "completeTask err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private void signInCoinTask() {
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.signInCoinTask());

            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return;
            }
            JSONObject data = jo.getJSONObject("data");
            if (!data.getBoolean("signed")) {
                JSONObject subscribeConfig;
                if (data.has("subscribeConfig")) {
                    subscribeConfig = data.getJSONObject("subscribeConfig");
                    Log.other("运动任务🧾[做任务得运动币:签到" + subscribeConfig.getString("subscribeExpireDays") + "天]奖励" + data.getString("toast") + "运动币");
                } else {
                }
            } else {
            }
        } catch (Throwable t) {
            Log.error(TAG, "signInCoinTask err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void receiveCoinAsset() {
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryCoinBubbleModule());
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return;
            }
            JSONObject data = jo.getJSONObject("data");
            if (!data.has("recBubbleList")) {
                return;
            }
            JSONArray ja = data.getJSONArray("recBubbleList");
            for (int i = 0; i < ja.length(); i++) {
                jo = ja.getJSONObject(i);
                if (!data.has("assetId")) {
                    return;
                }
                String assetId = jo.getString("assetId");
                int coinAmount = jo.getInt("coinAmount");
                String simpleSourceName = jo.optString("simpleSourceName");
                if (receiveCoinAsset(assetId, coinAmount, simpleSourceName)) {
                    TimeUtil.sleep(500);
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "receiveCoinAsset err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private Boolean receiveCoinAsset(String assetId, int coinAmount, String title) {
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.receiveCoinAsset(assetId));
            if (MessageUtil.checkSuccess(TAG, jo)) {
                Log.other("运动中心🧊领取[" + title + "]奖励[" + coinAmount + "运动能量]");
                return true;
            }
        } catch (Throwable t) {
            Log.error(TAG, "receiveCoinAsset err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    /*
     * 新版行走路线 -- begin
     */
    //选择最小路线逻辑
    private String getWalkPathMinCompleteCount() {
        int minCompleteCount = 0;
        String minPathId = null;
        String minThemeName = null;
        String MinName = null;
        String MinCityPathName = null;
        boolean inited = false;
        try {
            String result = AntSportsRpcCall.queryThemeList();
            JSONObject jo = new JSONObject(result);
            JSONObject data = jo.optJSONObject("data");
            if (data != null) {
                //获取线路主题列表
                JSONArray themeList = data.optJSONArray("themeList");
                if (themeList != null) {
                    for (int i = 0; i < themeList.length(); i++) {
                        JSONObject theme = themeList.optJSONObject(i);
                        String themeId = theme.optString("themeId");
                        String themeName = theme.optString("themeName");
                        JSONObject queryWorldMapJo = new JSONObject(AntSportsRpcCall.queryWorldMap(themeId));
                        if (MessageUtil.checkSuccess(TAG, queryWorldMapJo)) {
                            JSONObject queryWorldMapData = queryWorldMapJo.getJSONObject("data");
                            //获取线路城市列表
                            JSONArray cityList = queryWorldMapData.getJSONArray("cityList");
                            for (int j = 0; j < cityList.length(); j++) {
                                JSONObject city = cityList.getJSONObject(j);
                                String cityId = city.getString("cityId");
                                String name;
                                if (city.has("name")) {
                                    name = city.getString("name");
                                } else {
                                    name = null;
                                }
                                String queryCityPathJson = AntSportsRpcCall.queryCityPath(cityId);
                                if (queryCityPathJson == null) {
                                    continue;
                                }
                                JSONObject queryCityPathJo = new JSONObject(queryCityPathJson);
                                if (MessageUtil.checkSuccess(TAG, queryCityPathJo)) {
                                    JSONObject queryCityPathData = queryCityPathJo.getJSONObject("data");
                                    //获取城市包含的路线
                                    JSONArray cityPathList = queryCityPathData.getJSONArray("cityPathList");
                                    for (int k = 0; k < cityPathList.length(); k++) {
                                        JSONObject cityPath = cityPathList.getJSONObject(k);
                                        String pathId = cityPath.getString("pathId");
                                        String queryCityPathName = cityPath.getString("name");
                                        int completeCount = cityPath.optInt("completeCount");
                                        boolean locked = cityPath.optBoolean("locked", true);
                                        if (!inited && !locked) {
                                            minCompleteCount = completeCount;
                                            minThemeName = themeName;
                                            MinName = name;
                                            MinCityPathName = queryCityPathName;
                                            minPathId = pathId;
                                            inited = true;
                                        }
                                        if (completeCount < minCompleteCount && !locked) {
                                            minCompleteCount = completeCount;
                                            minThemeName = themeName;
                                            MinName = name;
                                            MinCityPathName = queryCityPathName;
                                            minPathId = pathId;
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Log.other("切换路线🚶🏻‍♂️选择主题[" + minThemeName + "]城市[" + MinName + "]线路[" + MinCityPathName + "](" + minPathId + ")目前" + minCompleteCount + "次");
        } catch (Throwable t) {
            Log.error(TAG, "getWalkPathMinCompleteCount err:");
            Log.printStackTrace(TAG, t);
        }
        return minPathId;
    }

    private void walk(int syncStepCount) {
        String goingPathId = queryGoingPathId();
        do {
            String tempPathId = (String) ExtensionsHandle.handleAlphaRequest("antSports", "walk", null);
            if (tempPathId != null) {
                goingPathId = tempPathId;
            }
            TimeUtil.sleep(1000);
            if (isNeedJoinNewPath(goingPathId)) {
                if (walkMinimumCompleteCount.getValue()) {
                    goingPathId = getWalkPathMinCompleteCount();
                } else {
                    String joinPathId = queryJoinPathId();
                    if (checkJoinPathId(joinPathId)) {
                        if (!joinPath(joinPathId)) {
                            return;
                        }
                        goingPathId = joinPathId;
                    }
                }
            }
        } while (walkGo(queryPath(goingPathId), syncStepCount));
    }

    private Boolean isNeedJoinNewPath(String goingPathId) {
        if (goingPathId.isEmpty()) {
            return true;
        }
        try {
            JSONObject jo = queryPath(goingPathId);
            jo = jo.getJSONObject("userPathStep");
            if (jo.optBoolean("dayLimit")) {
                return true;
            }
            String pathCompleteStatus = jo.getString("pathCompleteStatus");
            if (PathCompleteStatus.COMPLETED.name().equals(pathCompleteStatus)) {
                return true;
            }
        } catch (Throwable t) {
            Log.error(TAG, "isNeedJoinNewPath err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private Boolean hasTreasureBox() {
        if (Status.hasFlagToday("sport::treasureBoxLimit")) {
            return false;
        }
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryMailList());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return false;
            }
            JSONArray ja = jo.getJSONArray("userMailList");
            int count = 0;
            for (int i = 0; i < ja.length(); i++) {
                jo = ja.getJSONObject(i);
                if (!"SPORTSPROD_GOPATH_AWARD_BOX".equals(jo.getString("templateId"))) {
                    continue;
                }
                if (!TimeUtil.isToday(jo.getLong("receiveTime"))) {
                    break;
                }
                count++;
            }
            if (count < 20) {
                return true;
            }
            Status.flagToday("sport::treasureBoxLimit");
        } catch (Throwable t) {
            Log.error(TAG, "hasTreasureBox err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private Boolean walkGo(JSONObject pathData, int syncStepCount) {
        //按照每天走路20次收获宝箱奖励得健康能量
        int MIN_STEP_FOR_TREASURE = 500;
        int MAX_STEP_FOR_TREASURE = 1000;
        if (syncStepCount > 20000) {
            int walkcountmax = syncStepCount / 20;
            int walkcountmin = (syncStepCount - 10000) / 20;
            MAX_STEP_FOR_TREASURE = walkcountmax;
            MIN_STEP_FOR_TREASURE = walkcountmin;
        }
        try {
            if (pathData == null || !pathData.has("path")) {
                return false;
            }
            JSONObject path = pathData.getJSONObject("path");
            JSONObject userPathStep = pathData.getJSONObject("userPathStep");
            int minGoStepCount = path.getInt("minGoStepCount");
            int pathStepCount = path.getInt("pathStepCount");
            if (path.has("dailyMaxGoStepCount")) {
                pathStepCount = path.getInt("dailyMaxGoStepCount");
            }
            int forwardStepCount = userPathStep.getInt("forwardStepCount");
            int remainStepCount = userPathStep.getInt("remainStepCount");
            boolean dayLimit = userPathStep.getBoolean("dayLimit");
            int useStepCount = Math.min(Math.min(remainStepCount, hasTreasureBox() ? RandomUtil.nextInt(MIN_STEP_FOR_TREASURE, MAX_STEP_FOR_TREASURE) : remainStepCount), Math.max(pathStepCount - forwardStepCount % pathStepCount, minGoStepCount));
            if (useStepCount < minGoStepCount || dayLimit) {
                return false;
            }
            String pathId = path.getString("pathId");
            String pathName = path.getString("name");
            return walkGo(pathName, pathId, useStepCount);
        } catch (Throwable t) {
            Log.error(TAG, "walkGo err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private Boolean walkGo(String pathName, String pathId, int useStepCount) {
        boolean result = false;
        try {
            String date = Log.getFormatDate();
            JSONObject jo = new JSONObject(AntSportsRpcCall.walkGo(date, pathId, useStepCount));
            if (MessageUtil.checkSuccess(TAG, jo)) {
                result = true;
                Log.other("行走路线🚶🏻‍♂️行走[" + pathName + "]#前进了" + useStepCount + "步");
                jo = jo.getJSONObject("data");
                if (jo.has("completeInfo")) {
                    Log.other("行走路线🚶🏻‍♂️完成[" + pathName + "]");
                }
                parseRewardsByJSONObjectData(jo);
            }
        } catch (Throwable t) {
            Log.error(TAG, "walkGo err:");
            Log.printStackTrace(TAG, t);
        }
        return result;
    }

    private JSONObject queryWorldMap(String themeId) {
        JSONObject theme = null;
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryWorldMap(themeId));
            if (MessageUtil.checkSuccess(TAG, jo)) {
                theme = jo.getJSONObject("data");
            }
        } catch (Throwable t) {
            Log.error(TAG, "queryWorldMap err:");
            Log.printStackTrace(TAG, t);
        }
        return theme;
    }

    private JSONObject queryCityPath(String cityId) {
        JSONObject city = null;
        try {
            String json = AntSportsRpcCall.queryCityPath(cityId);
            if (json == null) {
                // 被RPC层过滤的占位城市(000000等)不发请求直接跳过
                return null;
            }
            JSONObject jo = new JSONObject(json);
            if (MessageUtil.checkSuccess(TAG, jo)) {
                city = jo.getJSONObject("data");
            }
        } catch (Throwable t) {
            Log.error(TAG, "queryCityPath err:");
            Log.printStackTrace(TAG, t);
        }
        return city;
    }

    private static JSONObject queryPath(String pathId) {
        JSONObject path = null;
        try {
            String date = Log.getFormatDate();
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryPath(date, pathId));
            if (MessageUtil.checkSuccess(TAG, jo)) {
                path = jo.getJSONObject("data");
                parseRewardsByJSONObjectData(path);
            }
        } catch (Throwable t) {
            Log.error(TAG, "queryPath err:");
            Log.printStackTrace(TAG, t);
        }
        return path;
    }

    private static void openTreasureBox(JSONArray treasureBoxList) {
        try {
            for (int i = 0; i < treasureBoxList.length(); i++) {
                JSONObject treasureBox = treasureBoxList.getJSONObject(i);
                receiveEvent(treasureBox.getString("boxNo"));
                TimeUtil.sleep(1000);
            }
        } catch (Throwable t) {
            Log.error(TAG, "openTreasureBox err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private static void receiveEvent(String eventBillNo) {
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.receiveEvent(eventBillNo));
            if (MessageUtil.checkSuccess(TAG, jo)) {
                jo = jo.getJSONObject("data");
                parseRewardsByJSONArrayRewards(jo.getJSONArray("rewards"), 0);
            }
        } catch (Throwable t) {
            Log.error(TAG, "receiveEvent err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private static void parseRewardsByJSONArrayRewards(JSONArray rewards, int rewardsType) {
        String rewardsTypeName;
        switch (rewardsType) {
            case 0:
                rewardsTypeName = "宝箱奖励";
                break;
            case 1:
                rewardsTypeName = "中奖奖励";
                break;
            case 2:
                rewardsTypeName = "终点奖励";
                break;
            default:
                rewardsTypeName = "未知奖励";
                break;
        }
        try {
            for (int i = 0; i < rewards.length(); i++) {
                JSONObject jo = rewards.getJSONObject(i);
                if (jo.has("rewardStatus") && !"SUCCESS".equals(jo.getString("rewardStatus"))) {
                    // rewardStatus : SUCCESS NOT_HIT
                    continue;
                }
                Log.other("行走路线🚶🏻‍♂️收获" + rewardsTypeName + "[" + jo.getString("rewardName") + "*" + jo.getInt("count") + "]");
            }
        } catch (Throwable t) {
            Log.error(TAG, "parseRewardsByJSONArrayRewards err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private static void parseRewardsByJSONObjectData(JSONObject data) {
        try {
            JSONArray treasureBoxList = data.getJSONArray("treasureBoxList");
            openTreasureBox(treasureBoxList);
            if (data.has("brandRewardVOs")) {
                JSONArray brandRewardVOs = data.getJSONArray("brandRewardVOs");
                parseRewardsByJSONArrayRewards(brandRewardVOs, 1);
            }
            if (data.has("completeInfo")) {
                data = data.getJSONObject("completeInfo");
                JSONArray completeRewards = data.getJSONArray("completeRewards");
                parseRewardsByJSONArrayRewards(completeRewards, 2);
            }
        } catch (Throwable t) {
            Log.error(TAG, "parseRewardsByJSONObjectData err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private String queryGoingPathId() {
        String goingPathId = "";
        try {
            String date = Log.getFormatDate();
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryPath(date, ""));
            if (MessageUtil.checkSuccess(TAG, jo)) {
                jo = jo.getJSONObject("data");
                goingPathId = jo.optString("goingPathId");
            }
        } catch (Throwable t) {
            Log.error(TAG, "queryGoingPathId err:");
            Log.printStackTrace(TAG, t);
        }
        return goingPathId;
    }

    private String queryJoinPathId() {
        String pathId = null;

        try {
            int index = PathThemeMapList.getValue();
            if (index < 0 || index >= WalkPathThemeMapList.values.length) {
                return pathId;
            }
            String themeId = WalkPathThemeMapList.values[index];
            JSONObject theme = queryWorldMap(themeId);
            if (theme == null) {
                return pathId;
            }
            JSONArray cityList = theme.getJSONArray("cityList");
            for (int i = 0; i < cityList.length(); i++) {
                String cityId = cityList.getJSONObject(i).getString("cityId");
                JSONObject city = queryCityPath(cityId);
                if (city == null) {
                    continue;
                }
                JSONArray cityPathList = city.getJSONArray("cityPathList");
                for (int j = 0; j < cityPathList.length(); j++) {
                    JSONObject cityPath = cityPathList.getJSONObject(j);
                    pathId = cityPath.getString("pathId");
                    String pathCompleteStatus = cityPath.optString("pathCompleteStatus");
                    if (!PathCompleteStatus.COMPLETED.name().equals(pathCompleteStatus)) {
                        return pathId;
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "queryJoinPathId err:");
            Log.printStackTrace(TAG, t);
        }
        return pathId;
    }

    public static Boolean checkJoinPathId(String joinPathId) {
        try {
            JSONObject jo = queryPath(joinPathId);
            String goingPathId = jo.optString("goingPathId");
            if (Objects.equals(goingPathId, joinPathId)) {
                return false;
            }
            jo = jo.getJSONObject("userPathStep");
            return !jo.optBoolean("dayLimit");
        } catch (Throwable t) {
            Log.error(TAG, "checkJoinPathId err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    public static Boolean joinPath(String pathId) {
        if (pathId == null) {
            // 守护体育梦
            pathId = "p000202408231708";
        }
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.joinPath(pathId));
            if (MessageUtil.checkSuccess(TAG, jo)) {
                JSONObject pathData = queryPath(pathId);
                String pathName = pathData.getJSONObject("path").getString("name");
                Log.other("行走路线🚶🏻‍♂️加入[" + pathName + "]#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
                return true;
            }
        } catch (Throwable t) {
            Log.error(TAG, "joinPath err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    /*
     * 新版行走路线 -- end
     */
    private Boolean canDonateCharityCoinToday() {
        if (Status.hasFlagToday("sport::donateCharityCoin")) {
            return false;
        }
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryDonateRecord());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return false;
            }
            JSONArray footballFieldLongModel = jo.getJSONArray("footballFieldLongModel");
            if (footballFieldLongModel.length() == 0) {
                return true;
            }
            jo = footballFieldLongModel.getJSONObject(0);
            jo = jo.getJSONObject("personStatModel");
            long lastDonationTime = jo.getLong("lastDonationTime");
            if (TimeUtil.isLessThanNowOfDays(lastDonationTime)) {
                return true;
            }
            Status.flagToday("sport::donateCharityCoin");
        } catch (Throwable t) {
            Log.error(TAG, "canDonateCharityCoinToday err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private void queryProjectList() {
        if (!canDonateCharityCoinToday()) {
            return;
        }
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryProjectList(0));
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            int charityCoinCount = jo.getInt("charityCoinCount");
            int donateCharityCoin = donateCharityCoinAmount.getValue();
            if (charityCoinCount < donateCharityCoin) {
                return;
            }
            JSONArray ja = jo.getJSONObject("projectPage").getJSONArray("data");
            for (int i = 0; i < ja.length(); i++) {
                jo = ja.getJSONObject(i).getJSONObject("basicModel");
                if (jo.optInt("acwProjectStatus") == 0) {
                    // acwProjectStatus: 0 1
                    continue;
                }
                // footballFieldStatus: OPENING_DONATE DONATE_COMPLETED
                if ("DONATE_COMPLETED".equals(jo.getString("footballFieldStatus"))) {
                    break;
                }
                if (donate(donateCharityCoin, jo.getString("projectId"), jo.getString("title"))) {
                    charityCoinCount -= donateCharityCoin;
                    if (donateCharityCoinType.getValue() != DonateCharityCoinType.ALL) {
                        break;
                    }
                    if (charityCoinCount < donateCharityCoin) {
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "queryProjectList err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private Boolean donate(int donateCharityCoin, String projectId, String title) {
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.donate(donateCharityCoin, projectId));
            if (MessageUtil.checkResultCode(TAG, jo)) {
                Log.other("公益捐赠❤️[捐赠运动币:" + title + "]捐赠" + donateCharityCoin + "运动币");

                return true;
            }
        } catch (Throwable t) {
            Log.error(TAG, "donate err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private Boolean canDonateWalkExchangeToday() {
        if (Status.hasFlagToday("sport::donateWalk")) {
            return false;
        }
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.donateExchangeRecord());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return false;
            }
            JSONArray userExchangeRecords = jo.getJSONArray("userExchangeRecords");
            if (userExchangeRecords.length() == 0) {
                return true;
            }
            jo = userExchangeRecords.getJSONObject(0);
            long gmtCreate = jo.getLong("gmtCreate");
            if (TimeUtil.isLessThanNowOfDays(gmtCreate)) {
                return true;
            }
            Status.flagToday("sport::donateWalk");
        } catch (Throwable t) {
            Log.error(TAG, "canDonateWalkExchangeToday err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private void queryWalkStep() {
        if (!canDonateWalkExchangeToday()) {
            return;
        }
        if (Status.hasFlagToday("sport::donateWalk")) {
            return;
        }
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryWalkStep());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            int hour = Integer.parseInt(Log.getFormatTime().split(":")[0]);

            int stepCount = jo.optInt("stepCount");
            if (stepCount < minExchangeCount.getValue() && hour < latestExchangeTime.getValue()) {
                return;
            }
            AntSportsRpcCall.walkDonateSignInfo(stepCount);
            jo = new JSONObject(AntSportsRpcCall.donateWalkHome(stepCount));
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            JSONObject walkDonateHomeModel = jo.getJSONObject("walkDonateHomeModel");
            JSONObject walkUserInfoModel = walkDonateHomeModel.getJSONObject("walkUserInfoModel");
            if (!walkUserInfoModel.has("exchangeFlag")) {
                return;
            }

            String donateToken = walkDonateHomeModel.getString("donateToken");
            JSONObject walkCharityActivityModel = walkDonateHomeModel.getJSONObject("walkCharityActivityModel");
            String activityId = walkCharityActivityModel.getString("activityId");

            jo = new JSONObject(AntSportsRpcCall.donateWalkExchange(activityId, stepCount, donateToken));
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            JSONObject donateExchangeResultModel = jo.getJSONObject("donateExchangeResultModel");
            int userCount = donateExchangeResultModel.getInt("userCount");
            double amount = donateExchangeResultModel.getJSONObject("userAmount").getDouble("amount");
            String donateTitle = donateExchangeResultModel.getString("donateTitle");
            Log.other("公益捐赠❤️[捐步做公益:" + donateTitle + "]捐赠" + userCount + "步,兑换" + amount + "元公益金");
            Status.flagToday("sport::donateWalk");

        } catch (Throwable t) {
            Log.error(TAG, "queryWalkStep err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /* 文体中心 */
    // SPORTS_DAILY_SIGN_GROUP SPORTS_DAILY_GROUP
    private void userTaskGroupQuery(String groupId) {
        try {
            String s = AntSportsRpcCall.userTaskGroupQuery(groupId);
            JSONObject jo = new JSONObject(s);
            if (jo.optBoolean("success")) {
                jo = jo.getJSONObject("group");
                JSONArray userTaskList = jo.getJSONArray("userTaskList");
                for (int i = 0; i < userTaskList.length(); i++) {
                    jo = userTaskList.getJSONObject(i);
                    if (!"TODO".equals(jo.getString("status"))) {
                        continue;
                    }
                    JSONObject taskInfo = jo.getJSONObject("taskInfo");
                    String bizType = taskInfo.getString("bizType");
                    String taskId = taskInfo.getString("taskId");
                    jo = new JSONObject(AntSportsRpcCall.userTaskComplete(bizType, taskId));
                    if (jo.optBoolean("success")) {
                        String taskName = taskInfo.optString("taskName", taskId);
                        Log.other("文体中心🧾完成任务[" + taskName + "]");
                    } else {
                        Log.record("文体每日任务" + " " + jo);
                    }
                }
            } else {
                Log.record("文体每日任务" + " " + s);
            }
        } catch (Throwable t) {
            Log.error(TAG, "userTaskGroupQuery err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void participate() {
        try {
            String s = AntSportsRpcCall.queryAccount();
            JSONObject jo = new JSONObject(s);
            if (jo.optBoolean("success")) {
                double balance = jo.getDouble("balance");
                if (balance < 100) {
                    return;
                }
                jo = new JSONObject(AntSportsRpcCall.queryRoundList());
                if (jo.optBoolean("success")) {
                    JSONArray dataList = jo.getJSONArray("dataList");
                    for (int i = 0; i < dataList.length(); i++) {
                        jo = dataList.getJSONObject(i);
                        if (!"P".equals(jo.getString("status"))) {
                            continue;
                        }
                        if (jo.has("userRecord")) {
                            continue;
                        }
                        JSONArray instanceList = jo.getJSONArray("instanceList");
                        int pointOptions = 0;
                        String roundId = jo.getString("id");
                        String InstanceId = null;
                        String ResultId = null;
                        for (int j = instanceList.length() - 1; j >= 0; j--) {
                            jo = instanceList.getJSONObject(j);
                            if (jo.getInt("pointOptions") < pointOptions) {
                                continue;
                            }
                            pointOptions = jo.getInt("pointOptions");
                            InstanceId = jo.getString("id");
                            ResultId = jo.getString("instanceResultId");
                        }
                        jo = new JSONObject(AntSportsRpcCall.participate(pointOptions, InstanceId, ResultId, roundId));
                        if (jo.optBoolean("success")) {
                            jo = jo.getJSONObject("data");
                            String roundDescription = jo.getString("roundDescription");
                            int targetStepCount = jo.getInt("targetStepCount");
                            Log.other("走路挑战🚶🏻‍♂️[" + roundDescription + "]#" + targetStepCount);
                        } else {
                            Log.record("走路挑战赛" + " " + jo);
                        }
                    }
                } else {
                    Log.record("queryRoundList" + " " + jo);
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "participate err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void userTaskRightsReceive() {
        try {
            String s = AntSportsRpcCall.userTaskGroupQuery("SPORTS_DAILY_GROUP");
            JSONObject jo = new JSONObject(s);
            if (jo.optBoolean("success")) {
                jo = jo.getJSONObject("group");
                JSONArray userTaskList = jo.getJSONArray("userTaskList");
                for (int i = 0; i < userTaskList.length(); i++) {
                    jo = userTaskList.getJSONObject(i);
                    if (!"COMPLETED".equals(jo.getString("status"))) {
                        continue;
                    }
                    String userTaskId = jo.getString("userTaskId");
                    JSONObject taskInfo = jo.getJSONObject("taskInfo");
                    String taskId = taskInfo.getString("taskId");
                    jo = new JSONObject(AntSportsRpcCall.userTaskRightsReceive(taskId, userTaskId));
                    if (jo.optBoolean("success")) {
                        String taskName = taskInfo.optString("taskName", taskId);
                        JSONArray rightsRuleList = taskInfo.getJSONArray("rightsRuleList");
                        StringBuilder award = new StringBuilder();
                        for (int j = 0; j < rightsRuleList.length(); j++) {
                            jo = rightsRuleList.getJSONObject(j);
                            award.append(jo.getString("rightsName")).append("*").append(jo.getInt("baseAwardCount"));
                        }
                        Log.other("领取奖励🎖️[" + taskName + "]#" + award);
                    } else {
                        Log.record("文体中心领取奖励");
                        Log.i(jo.toString());
                    }
                }
            } else {
                Log.record("文体中心领取奖励");
                Log.i(s);
            }
        } catch (Throwable t) {
            Log.error(TAG, "userTaskRightsReceive err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void pathFeatureQuery() {
        try {
            String s = AntSportsRpcCall.pathFeatureQuery();
            JSONObject jo = new JSONObject(s);
            if (jo.optBoolean("success")) {
                JSONObject path = jo.getJSONObject("path");
                String pathId = path.getString("pathId");
                String title = path.getString("title");
                int minGoStepCount = path.getInt("minGoStepCount");
                if (jo.has("userPath")) {
                    JSONObject userPath = jo.getJSONObject("userPath");
                    String userPathRecordStatus = userPath.getString("userPathRecordStatus");
                    if ("COMPLETED".equals(userPathRecordStatus)) {
                        pathMapHomepage(pathId);
                        pathMapJoin(title, pathId);
                    } else if ("GOING".equals(userPathRecordStatus)) {
                        pathMapHomepage(pathId);
                        String countDate = Log.getFormatDate();
                        jo = new JSONObject(AntSportsRpcCall.stepQuery(countDate, pathId));
                        if (jo.optBoolean("success")) {
                            int canGoStepCount = jo.getInt("canGoStepCount");
                            if (canGoStepCount >= minGoStepCount) {
                                String userPathRecordId = userPath.getString("userPathRecordId");
                                tiyubizGo(countDate, title, canGoStepCount, pathId, userPathRecordId);
                            }
                        }
                    }
                } else {
                    pathMapJoin(title, pathId);
                }
            } else {
                Log.i(TAG, jo.getString("resultDesc"));
            }
        } catch (Throwable t) {
            Log.error(TAG, "pathFeatureQuery err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void pathMapHomepage(String pathId) {
        try {
            String s = AntSportsRpcCall.pathMapHomepage(pathId);
            JSONObject jo = new JSONObject(s);
            if (jo.optBoolean("success")) {
                if (!jo.has("userPathGoRewardList")) {
                    return;
                }
                JSONArray userPathGoRewardList = jo.getJSONArray("userPathGoRewardList");
                for (int i = 0; i < userPathGoRewardList.length(); i++) {
                    jo = userPathGoRewardList.getJSONObject(i);
                    if (!"UNRECEIVED".equals(jo.getString("status"))) {
                        continue;
                    }
                    String userPathRewardId = jo.getString("userPathRewardId");
                    jo = new JSONObject(AntSportsRpcCall.rewardReceive(pathId, userPathRewardId));
                    if (jo.optBoolean("success")) {
                        jo = jo.getJSONObject("userPathRewardDetail");
                        JSONArray rightsRuleList = jo.getJSONArray("userPathRewardRightsList");
                        StringBuilder award = new StringBuilder();
                        for (int j = 0; j < rightsRuleList.length(); j++) {
                            jo = rightsRuleList.getJSONObject(j).getJSONObject("rightsContent");
                            award.append(jo.getString("name")).append("*").append(jo.getInt("count"));
                        }
                        Log.other("文体宝箱🎁[" + award + "]#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
                    } else {
                        Log.record("文体中心开宝箱");
                        Log.i(jo.toString());
                    }
                }
            } else {
                Log.record("文体中心开宝箱");
                Log.i(s);
            }
        } catch (Throwable t) {
            Log.error(TAG, "pathMapHomepage err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void pathMapJoin(String title, String pathId) {
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.pathMapJoin(pathId));
            if (jo.optBoolean("success")) {
                Log.other("加入线路🚶🏻‍♂️[" + title + "]");
                pathFeatureQuery();
            } else {
                Log.i(TAG, jo.toString());
            }
        } catch (Throwable t) {
            Log.error(TAG, "pathMapJoin err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void tiyubizGo(String countDate, String title, int goStepCount, String pathId, String userPathRecordId) {
        try {
            String s = AntSportsRpcCall.tiyubizGo(countDate, goStepCount, pathId, userPathRecordId);
            JSONObject jo = new JSONObject(s);
            if (jo.optBoolean("success")) {
                jo = jo.getJSONObject("userPath");
                Log.other("行走线路🚶🏻‍♂️[" + title + "]#前进了" + jo.getInt("userPathRecordForwardStepCount") + "步");
                pathMapHomepage(pathId);
                boolean completed = "COMPLETED".equals(jo.getString("userPathRecordStatus"));
                if (completed) {
                    Log.other("完成线路🚶🏻‍♂️[" + title + "]");
                    pathFeatureQuery();
                }
            } else {
                Log.i(TAG, s);
            }
        } catch (Throwable t) {
            Log.error(TAG, "tiyubizGo err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 运动信息记录(信息记录): 查询今日步数, 读不到以空格占位
     */
    private void sportsInfo() {
        Integer stepCount = null;
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryWalkStep());
            if (MessageUtil.checkResultCode(TAG, jo) && jo.has("stepCount")) {
                stepCount = jo.optInt("stepCount");
            }
        } catch (Throwable th) {
            Log.error(TAG, "sportsInfo 查询失败:");
            Log.printStackTrace(TAG, th);
        }
        // 好友步数榜前3: walk.ranking.dailySteps rank.data[]按步数降序 {steps,userId}
        StringBuilder top3 = new StringBuilder();
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.walkRankingDailySteps());
            if (MessageUtil.checkResultCode(TAG, jo)) {
                JSONObject rank = jo.optJSONObject("rank");
                JSONArray data = rank == null ? null : rank.optJSONArray("data");
                if (data != null) {
                    int n = Math.min(3, data.length());
                    for (int i = 0; i < n; i++) {
                        JSONObject item = data.optJSONObject(i);
                        if (item == null) {
                            continue;
                        }
                        top3.append("第").append(i + 1).append("[").append(UserIdMap.getShowName(item.optString("userId", ""))).append("]").append(item.optInt("steps")).append("步;");
                    }
                }
            }
        } catch (Throwable th) {
            Log.error(TAG, "sportsInfo 榜单查询失败:");
            Log.printStackTrace(TAG, th);
        }
        Log.info("运动步数🏃[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]今日步数" + Log.n(stepCount) + ";" + top3);
    }

    /**
     * 抢好友信息记录(信息记录): 复用queryClubHome响应, 解析能量/卡币/健康分/步数/我家好友, 读不到以空格占位
     */
    private void clubInfo(JSONObject jo) {
        Integer energyBalance = null;
        Integer coinBalance = null;
        Integer healthScore = null;
        String healthMessage = "";
        Integer stepCount = null;
        Integer roomCount = null;
        StringBuilder members = new StringBuilder();
        try {
            JSONObject assetsInfo = jo.optJSONObject("assetsInfo");
            if (assetsInfo != null) {
                if (assetsInfo.has("energyBalance")) {
                    energyBalance = assetsInfo.optInt("energyBalance");
                }
                if (assetsInfo.has("coinBalance")) {
                    coinBalance = assetsInfo.optInt("coinBalance");
                }
            }
            JSONObject healthInfoModel = jo.optJSONObject("healthInfoModel");
            if (healthInfoModel != null) {
                if (healthInfoModel.has("healthScore")) {
                    healthScore = healthInfoModel.optInt("healthScore");
                }
                healthMessage = healthInfoModel.optString("message", "");
            }
            JSONObject todayStepInfo = jo.optJSONObject("todayStepInfo");
            if (todayStepInfo != null && todayStepInfo.has("stepCount")) {
                stepCount = todayStepInfo.optInt("stepCount");
            }
            JSONArray roomList = jo.optJSONArray("roomList");
            if (roomList != null) {
                roomCount = roomList.length();
            }
            // 我的主人(我被谁买): mainRoom.memberList[0].currentBossId, priceInfo.price为我的售价
            JSONObject mainRoom = jo.optJSONObject("mainRoom");
            JSONArray myMemberList = mainRoom != null ? mainRoom.optJSONArray("memberList") : null;
            JSONObject me = myMemberList != null ? myMemberList.optJSONObject(0) : null;
            if (me != null) {
                String bossId = me.optString("currentBossId", "");
                if (!bossId.isEmpty()) {
                    Integer myPrice = null;
                    JSONObject myPriceInfo = me.optJSONObject("priceInfo");
                    if (myPriceInfo != null && myPriceInfo.has("price")) {
                        myPrice = myPriceInfo.optInt("price");
                    }
                    members.append("我的主人[").append(UserIdMap.getShowName(bossId)).append("]我的售价").append(Log.n(myPrice)).append(";");
                }
            }
            // 我的训练房间: roomId为字符串"cr"+6位房号+用户uid(如cr0000012088312567096623), 先按房号收集成员再按1~N号房列出, 空房显示空格
            StringBuilder roomSlots = new StringBuilder();
            if (roomList != null) {
                java.util.HashMap<Integer, JSONObject> roomMemberMap = new java.util.HashMap<>();
                for (int i = 0; i < roomList.length(); i++) {
                    JSONObject room = roomList.optJSONObject(i);
                    if (room == null) {
                        continue;
                    }
                    String roomIdStr = room.optString("roomId", "");
                    int roomNum = -1;
                    if (roomIdStr.length() >= 8 && roomIdStr.startsWith("cr")) {
                        try {
                            roomNum = Integer.parseInt(roomIdStr.substring(2, 8));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    if (roomNum < 0 || roomMemberMap.containsKey(roomNum)) {
                        continue;
                    }
                    JSONArray memberList = room.optJSONArray("memberList");
                    if (memberList != null) {
                        for (int k = 0; k < memberList.length(); k++) {
                            JSONObject m = memberList.optJSONObject(k);
                            if (m != null && !m.optString("originBossId", "").isEmpty()) {
                                roomMemberMap.put(roomNum, m);
                                break;
                            }
                        }
                    }
                }
                int count = roomCount != null ? roomCount : roomList.length();
                for (int roomNum = 1; roomNum <= count; roomNum++) {
                    JSONObject member = roomMemberMap.get(roomNum);
                    if (member == null) {
                        roomSlots.append(" ;");
                        continue;
                    }
                    Integer price = null;
                    JSONObject priceInfo = member.optJSONObject("priceInfo");
                    if (priceInfo != null && priceInfo.has("price")) {
                        price = priceInfo.optInt("price");
                    }
                    boolean training = false;
                    JSONObject trainInfo = member.optJSONObject("trainInfo");
                    if (trainInfo != null) {
                        training = trainInfo.optBoolean("training", false);
                    }
                    roomSlots.append("[").append(UserIdMap.getShowName(member.optString("originBossId", ""))).append("]").append(training ? "训练中" : "").append("售价").append(Log.n(price)).append(";");
                }
            }
            members.append("我的训练房间").append(Log.n(roomCount)).append("[").append(roomSlots).append("]");
        } catch (Throwable th) {
            Log.error(TAG, "clubInfo 解析失败:");
            Log.printStackTrace(TAG, th);
        }
        // 身价前3: queryMemberPriceRanking rank.data[]按身价降序, originBossId为成员uid, price为身价
        StringBuilder priceTop3 = new StringBuilder();
        try {
            JSONObject rankJo = new JSONObject(AntSportsRpcCall.queryMemberPriceRanking());
            if (MessageUtil.checkResultCode(TAG, rankJo)) {
                JSONObject rank = rankJo.optJSONObject("rank");
                JSONArray data = rank == null ? null : rank.optJSONArray("data");
                if (data != null) {
                    int n = Math.min(3, data.length());
                    for (int i = 0; i < n; i++) {
                        JSONObject item = data.optJSONObject(i);
                        if (item == null) {
                            continue;
                        }
                        priceTop3.append("第").append(i + 1).append("[").append(UserIdMap.getShowName(item.optString("originBossId", ""))).append("]").append(item.optInt("price", 0)).append(";");
                    }
                    if (priceTop3.length() > 0) {
                        priceTop3.insert(0, "身价榜");
                    }
                }
            }
        } catch (Throwable th) {
            Log.error(TAG, "clubInfo 身价榜查询失败:");
            Log.printStackTrace(TAG, th);
        }
        Log.info("抢夺好友⚡[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]运动能量" + Log.n(energyBalance) + ";卡币" + Log.n(coinBalance) + ";健康分" + Log.n(healthScore) + "(" + healthMessage + ");步数" + Log.n(stepCount) + ";" + members + priceTop3);
    }

    // 抢好友大战
    // 俱乐部首页，执行抢好友、训练动作、抢购等操作（具体逻辑依赖配置的clubTrainItemType、clubTradeMemberType 等）
    private void queryClubHome() {
        try {
            // 收运动能量
            JSONObject joBubble = new JSONObject(AntSportsRpcCall.queryClubHome());
            if (!MessageUtil.checkResultCode(TAG, joBubble)) {
                return;
            }
            // 抢好友信息记录(复用首次clubHome响应, 不额外请求)
            clubInfo(joBubble);
            JSONObject mainRoom = joBubble.getJSONObject("mainRoom");
            if (mainRoom.has("bubbleList")) {
                JSONArray bubbleList = mainRoom.getJSONArray("bubbleList");
                for (int k = 0; k < bubbleList.length(); k++) {
                    String bubbleId = bubbleList.getJSONObject(k).getString("bubbleId");
                    collectBubble(bubbleId, "[买卖]");
                    TimeUtil.sleep(200);
                }
            }

            JSONObject jo = new JSONObject(AntSportsRpcCall.queryClubHome());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            JSONArray roomList = jo.getJSONArray("roomList");
            for (int i = 0; i < roomList.length(); i++) {
                // 检查可以购买好友的房号i
                JSONObject room = roomList.getJSONObject(i);
                String roomId = room.getString("roomId");

                // 收取训练好友能量
                if (room.has("bubbleList")) {
                    JSONArray roombubbleList = room.getJSONArray("bubbleList");
                    for (int l = 0; l < roombubbleList.length(); l++) {
                        String bubbleId = roombubbleList.getJSONObject(l).getString("bubbleId");
                        // 收取第i号房间需要收取训练好友的第l个能量球
                        collectBubble(bubbleId, "[训练]");
                        TimeUtil.sleep(200);
                    }
                }

                if (room.getJSONArray("memberList").length() != 0) {
                    continue;
                }

                // 购买好友
                if (clubTradeMemberType.getValue() != TradeMemberType.NONE) {
                    queryMemberPriceRanking(roomId);
                    TimeUtil.sleep(200);
                }
            }
            TimeUtil.sleep(200);

            // 训练好友
            JSONObject joTrain = new JSONObject(AntSportsRpcCall.queryClubHome());
            if (!MessageUtil.checkResultCode(TAG, joTrain)) {
                return;
            }
            JSONArray roomListTrain = joTrain.getJSONArray("roomList");
            for (int j = 0; j < roomListTrain.length(); j++) {
                JSONObject roomTrain = roomListTrain.getJSONObject(j);
                if (roomTrain.getJSONArray("memberList").length() != 0) {
                    JSONObject member = roomTrain.getJSONArray("memberList").getJSONObject(0);
                    trainMember(member);
                    TimeUtil.sleep(1000);
                }
            }

            //蹲点训练好友
            JSONObject autoTrain = new JSONObject(AntSportsRpcCall.queryClubHome());
            if (!MessageUtil.checkResultCode(TAG, autoTrain)) {
                return;
            }
            roomListTrain = autoTrain.getJSONArray("roomList");
            for (int j = 0; j < roomListTrain.length(); j++) {
                JSONObject roomTrain = roomListTrain.getJSONObject(j);
                String roomId = roomTrain.getString("roomId");
                if (roomTrain.getJSONArray("memberList").length() != 0) {
                    JSONObject member = roomTrain.getJSONArray("memberList").getJSONObject(0);
                    JSONObject trainInfo = member.getJSONObject("trainInfo");
                    if (trainInfo.has("gmtEnd")) {
                        Long gmtEnd = trainInfo.getLong("gmtEnd");
                        long updateTime = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(10);
                        addChildTask(new ChildModelTask(roomId, "", () -> {
                            autoTrainMember(roomId, gmtEnd);
                        }, updateTime));
                    }
                    TimeUtil.sleep(200);
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "queryClubHome err:");
            Log.printStackTrace(TAG, t);
        }
    }

    // 抢好友大战-收集运动能量
    private void collectBubble(String bubbleId, String bubbleType) {
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.collectBubble(bubbleId));
            if (jo.optBoolean("success")) {
                JSONObject ja = jo.getJSONObject("data");
                String collectCoin = ja.getString("changeAmount");
                Log.other("好友大战🧊收取" + bubbleType + "获得[" + collectCoin + "运动能量]" + "#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
            }
        } catch (Throwable t) {
            Log.error(TAG, "collectBubble err:");
            Log.printStackTrace(TAG, t);
        }
    }

    // 抢好友大战-训练好友
    private void trainMember(JSONObject member) {
        try {
            String memberId = member.getString("memberId");
            String originBossId = member.getString("originBossId");
            JSONObject trainInfo = member.getJSONObject("trainInfo");

            String userName = UserIdMap.getShowName(originBossId);
            if (!trainInfo.getBoolean("training")) {
                String itemType = TrainItemType.itemTypes[clubTrainItemType.getValue()];
                if (StringUtil.isEmpty(itemType)) {
                    return;
                }

                String name = TrainItemType.nickNames[clubTrainItemType.getValue()];
                JSONObject queryTrainItemjo = new JSONObject(AntSportsRpcCall.queryTrainItem());
                if (!MessageUtil.checkResultCode(TAG, queryTrainItemjo)) {
                    return;
                }

                // 可以翻倍训练
                if (queryTrainItemjo.has("bizId")) {
                    String bizId = queryTrainItemjo.getString("bizId");
                    String taskAction = "SHOW_AD";
                    queryTrainItemjo = queryTrainItemjo.getJSONObject("taskDetail");
                    String taskId = queryTrainItemjo.getString("taskId");
                    JSONObject jo = new JSONObject(AntSportsRpcCall.DoubletrainMember(itemType, bizId, memberId, originBossId));
                    Log.other("好友大战💪训练[" + userName + "]" + name + "[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
                    if (!MessageUtil.checkResultCode(TAG, jo)) {
                        return;
                    }
                    TimeUtil.sleep(7000);
                    //"errorMsg":"海豚活动触发可重试错误"
                    jo = new JSONObject(AntSportsRpcCall.duublecompleteTask(bizId, taskAction, taskId));
                    if (!MessageUtil.checkSuccess(TAG, jo)) {
                        return;
                    }
                    Log.other("好友大战💪翻倍训练[" + userName + "]" + name + "[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
                } else {
                    JSONObject jo = new JSONObject(AntSportsRpcCall.trainMember(itemType, memberId, originBossId));
                    if (!MessageUtil.checkResultCode(TAG, jo)) {
                        return;
                    }
                    Log.other("好友大战💪训练[" + userName + "]" + name + "[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
                }
            }

        } catch (Throwable t) {
            Log.error(TAG, "trainMember err:");
            Log.printStackTrace(TAG, t);
        }
    }

    // 抢好友大战-蹲点训练
    private void autoTrainMember(String roomId, Long gmtEnd) {
        String taskId = "TRAIN|" + roomId;
        if (!hasChildTask(taskId)) {
            addChildTask(new ChildModelTask(taskId, "TRAIN", () -> {
                AntSportsRpcCall.queryClubRoom(roomId);
            }, gmtEnd));
            int roomIdInt = Integer.parseInt(roomId.substring(2, 8));
            Log.record("蹲点训练💪添加[" + roomIdInt + "号房]在[" + TimeUtil.getCommonDate(gmtEnd) + "]执行");
        }
    }

    // 抢好友大战-抢购好友
    private void queryMemberPriceRanking(String roomId) {
        int energyBalance;
        try {
            JSONObject jo1 = new JSONObject(AntSportsRpcCall.queryClubHome());
            if (!MessageUtil.checkResultCode(TAG, jo1)) {
                return;
            }
            JSONObject assetsInfo = jo1.getJSONObject("assetsInfo");
            energyBalance = assetsInfo.getInt("energyBalance");
            TimeUtil.sleep(200);
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryMemberPriceRankingEnergy(energyBalance));
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            energyBalance = jo.getInt("energyBalance");
            jo = jo.getJSONObject("rank");
            JSONArray ja = jo.getJSONArray("data");
            for (int i = 0; i < ja.length(); i++) {
                jo = ja.getJSONObject(i);
                int price = jo.getInt("price");
                if (price > energyBalance) {
                    continue;
                }
                String originBossId = jo.getString("originBossId");
                String currentBossId = jo.getString("currentBossId");

                // 判断如果老板是当前账号则查找下一个
                if (currentBossId.equals(UserIdMap.getCurrentUid())) {
                    continue;
                }

                // 判断是否为购买列表中的好友
                boolean isTradeMember = clubTradeMemberList.getValue().contains(originBossId);
                // 判断是选中购买还是未选中购买
                if (clubTradeMemberType.getValue() != TradeMemberType.TRADE) {
                    isTradeMember = !isTradeMember;
                }
                if (!isTradeMember) {
                    continue;
                }

                // 标识为可购买的好友，如果在当前账户的训练房间中则标识为false
                boolean canbuyMember = true;
                JSONObject joTrain = new JSONObject(AntSportsRpcCall.queryClubHome());
                if (!MessageUtil.checkResultCode(TAG, joTrain)) {
                    return;
                }
                JSONArray roomListTrain = joTrain.getJSONArray("roomList");
                for (int j = 0; j < roomListTrain.length(); j++) {
                    JSONObject roomTrain = roomListTrain.getJSONObject(j);
                    if (roomTrain.getJSONArray("memberList").length() != 0) {
                        JSONObject member = roomTrain.getJSONArray("memberList").getJSONObject(0);
                        if (originBossId.equals(member.getString("originBossId"))) {
                            canbuyMember = false;
                        }
                    }
                }
                // 不管是否购买好友成功，都返回继续检测下一个房间
                if (canbuyMember) {
                    buyMember(roomId, queryClubMember(jo));
                    return;
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "queryMemberPriceRanking err:");
            Log.printStackTrace(TAG, t);
        }
        return;
    }

    private JSONObject queryClubMember(JSONObject member) {
        try {
            String memberId = member.getString("memberId");
            String originBossId = member.getString("originBossId");
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryClubMember(memberId, originBossId));
            if (MessageUtil.checkResultCode(TAG, jo)) {
                JSONObject priceInfo = jo.getJSONObject("member").getJSONObject("priceInfo");
                member.put("priceInfo", priceInfo);

                return member;
            }
        } catch (Throwable t) {
            Log.error(TAG, "queryClubMember err:");
            Log.printStackTrace(TAG, t);
        }
        return null;
    }

    private Boolean buyMember(String roomId, JSONObject member) {
        if (member == null) {
            return false;
        }
        try {
            String currentBossId = member.getString("currentBossId");
            String currentBossShowName = UserIdMap.getShowName(currentBossId) != null ? UserIdMap.getShowName(currentBossId) : currentBossId;
            String memberId = member.getString("memberId");
            String originBossId = member.getString("originBossId");
            JSONObject priceInfo = member.getJSONObject("priceInfo");
            JSONObject jo = new JSONObject(AntSportsRpcCall.buyMember(currentBossId, memberId, originBossId, priceInfo, roomId));
            if (MessageUtil.checkResultCode(TAG, jo)) {
                String userName = UserIdMap.getShowName(originBossId);
                int price = member.getInt("price");
                Log.other("好友大战🉐抢购[" + userName + "]来自[" + currentBossShowName + "]花费[" + price + "健康能量]" + "#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
                Toast.show("好友大战🉐抢购[" + userName + "]来自[" + currentBossShowName + "]花费[" + price + "健康能量]");
                return true;
            } else {
                return false;
            }
        } catch (Throwable t) {
            Log.error(TAG, "buyMember err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private void coinExchangeItem(String itemId) {
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryItemDetail(itemId));
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return;
            }
            jo = jo.getJSONObject("data");
            if (!"OK".equals(jo.optString("exchangeBtnStatus"))) {
                return;
            }
            jo = jo.getJSONObject("itemBaseInfo");
            String itemTitle = jo.getString("itemTitle");
            int valueCoinCount = jo.getInt("valueCoinCount");
            jo = new JSONObject(AntSportsRpcCall.exchangeItem(itemId, valueCoinCount));
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return;
            }
            jo = jo.getJSONObject("data");
            if (jo.optBoolean("exgSuccess")) {
                Log.other("运动好礼🎐兑换[" + itemTitle + "]花费" + valueCoinCount + "运动币");
            }
        } catch (Throwable t) {
            Log.error(TAG, "trainMember err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 领取特殊奖励
     *
     * @param sceneType  场景类型
     * @param rewardName 奖励名称
     */
    public static void receiveSpecialPrize(String sceneType, String rewardName) {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.receiveSpecialPrize(sceneType));
            if (MessageUtil.checkSuccess(TAG, jsonResult)) {
                JSONObject data = jsonResult.getJSONObject("data");
                int energy = data.getInt("modifyCount");
                if (energy > 0) {
                    Log.other("悦动健康🚑️领取奖励[" + rewardName + "]#获得[" + energy + "g健康能量]");
                }
            }
        } catch (Exception e) {
            Log.error(TAG, "receiveSpecialPrize err:");
            Log.printStackTrace(TAG, e);
        }
    }

    /**
     * 签到
     *
     * @return 是否签到成功
     */
    public static boolean signIn() {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.takeSign());
            if (MessageUtil.checkSuccess(TAG, jsonResult)) {
                JSONObject data = jsonResult.getJSONObject("data");
                int continuousDay = data.getJSONObject("continuousSignInfo").getInt("continuitySignedDayCount");
                int reward = data.getJSONObject("continuousDoSignInVO").getInt("rewardAmount");
                Log.other("悦动健康🚑️连续签到[第" + continuousDay + "天]#获得[" + reward + "g健康能量]#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
                return true;
            }
        } catch (Exception e) {
            Log.error(TAG, "takeSign err:");
            Log.printStackTrace(TAG, e);
        }
        return false;
    }

    /**
     * 领取任务奖励
     *
     * @param task 任务JSON对象
     * @return 是否领取成功
     */
    public static boolean receiveTaskReward(JSONObject task) {
        try {
            task.put("scene", "MED_TASK_HALL").put("source", "jkdprizesign");
            String arg = "[" + task.toString() + "]";
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.neverlandtaskReceive(arg));

            if (MessageUtil.checkSuccess(TAG, jsonResult)) {
                String taskName = task.getString("title");
                JSONObject data = jsonResult.getJSONObject("data");
                JSONArray rewards = data.getJSONArray("userItems");
                ArrayList<String> rewardList = parseRewards(rewards);
                Log.other("悦动健康🚑️领取奖励[" + taskName + "]#获得" + rewardList);
                return true;
            }
        } catch (Exception e) {
            Log.error(TAG, "taskReceive err:");
            Log.printStackTrace(TAG, e);
        }
        return false;
    }

    /**
     * 完成任务
     *
     * @param task 任务JSON对象
     * @return 是否完成成功
     */
    public static boolean completeTask(JSONObject task) {
        try {
            task.put("scene", "MED_TASK_HALL");
            String arg = "[" + task.toString() + "]";
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.neverlandtaskSend(arg));
            if (MessageUtil.checkSuccess(TAG, jsonResult)) {
                String taskName = task.getString("title");
                Log.other("悦动健康🚑️完成任务[" + taskName + "]");
                TimeUtil.sleep(1000);
                return true;
            }
        } catch (Exception e) {
            Log.error(TAG, "taskSend err:");
            Log.printStackTrace(TAG, e);
        }
        return false;
    }

    /**
     * 能量泵前进
     *
     * @param branchId 分支ID
     * @param mapId    地图ID
     * @param mapName  地图名称
     * @return 是否继续前进
     */
    public static boolean walkGrid(String branchId, String mapId, String mapName) {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.neverlandwalkGrid(branchId, mapId));
            if (MessageUtil.checkSuccess(TAG, jsonResult)) {
                JSONObject data = jsonResult.getJSONObject("data");
                int step = data.getJSONArray("mapAwards").getJSONObject(0).getInt("step");
                int leftCount = data.getInt("leftCount");
                Log.other("悦动健康🚑️能量泵[" + mapName + "]#前进[" + step + "步]");

                JSONArray rewards = data.getJSONArray("userItems");
                ArrayList<String> rewardList = parseRewards(rewards);
                if (!rewardList.isEmpty()) {
                    Log.other("悦动健康🚑️能量泵[" + mapName + "]#获得" + rewardList);
                }

                int currentStar = data.getJSONObject("starData").getInt("curr");
                int totalStar = data.getJSONObject("starData").getInt("count");
                return leftCount >= 5 && currentStar < totalStar;
            }
        } catch (Exception e) {
            Log.error(TAG, "walkGrid err:");
            Log.printStackTrace(TAG, e);
        }
        return false;
    }

    public static int build(String branchId, String mapId, String mapName, int multiNum) {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.build(branchId, mapId, multiNum));
            if (MessageUtil.checkSuccess(TAG, jsonResult)) {
                JSONObject data = jsonResult.getJSONObject("data");
                JSONObject endStageInfo = data.getJSONObject("endStageInfo");
                int buildingEnergyFinal = endStageInfo.optInt("buildingEnergyFinal");
                String buildingId = endStageInfo.optString("buildingId");
                int endbuildingEnergyProcess = endStageInfo.optInt("buildingEnergyProcess");
                Log.other("悦动健康🚑️能量泵[" + mapName + "]建造[" + buildingId + "]进度(" + endbuildingEnergyProcess + "/" + buildingEnergyFinal + ")#消耗" + multiNum * 5 + "g能量");
                JSONArray rewards = data.getJSONArray("rewards");
                ArrayList<String> rewardList = parseRewards(rewards);
                if (!rewardList.isEmpty()) {
                    Log.other("悦动健康🚑️能量泵[" + mapName + "]#获得" + rewardList);
                }
                return buildingEnergyFinal - endbuildingEnergyProcess;
            }
        } catch (Exception e) {
            Log.error(TAG, "build err:");
            Log.printStackTrace(TAG, e);
        }
        return 0;
    }

    /**
     * 领取浏览任务奖励
     *
     * @param task 任务JSON对象
     * @return 是否领取成功
     */
    public static boolean receiveBrowseReward(JSONObject task) {
        if (!task.has("encryptValue") || !task.has("energyNum")) {
            return false;
        }

        try {
            task.put("type", "LIGHT_FEEDS_TASK");
            String arg = "[" + task.toString() + "]";
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.neverlandenergyReceive(arg));

            if (MessageUtil.checkSuccess(TAG, jsonResult)) {
                JSONObject data = jsonResult.getJSONObject("data");
                JSONArray prizes = data.getJSONArray("prizes");
                int totalEnergy = 0;
                for (int i = 0; i < prizes.length(); i++) {
                    totalEnergy += prizes.getJSONObject(i).getInt("prizeCount");
                }

                String taskName = task.optString("title", "浏览商品15s得健康能量");
                Log.other("悦动健康🚑️完成任务[" + taskName + "]#获得[" + totalEnergy + "g健康能量]");
                return true;
            }
        } catch (Exception e) {
            Log.error(TAG, "energyReceive err:");
            Log.printStackTrace(TAG, e);
        }
        return false;
    }

    /**
     * 领取离线奖励
     */
    public static void receiveOfflineReward() {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.offlineAward());
            if (MessageUtil.checkSuccess(TAG, jsonResult)) {
                JSONObject data = jsonResult.getJSONObject("data");
                JSONArray rewards = data.getJSONArray("userItems");
                ArrayList<String> rewardList = parseRewards(rewards);

                if (!rewardList.isEmpty()) {
                    Log.other("悦动健康🚑️领取奖励[离线奖励]#获得" + rewardList);
                }
            }
        } catch (Exception e) {
            Log.error(TAG, "offlineAward err:");
            Log.printStackTrace(TAG, e);
        }
    }

    /**
     * 解析奖励列表
     *
     * @param rewards 奖励JSON数组
     * @return 格式化后的奖励列表
     */
    public static ArrayList<String> parseRewards(JSONArray rewards) {
        ArrayList<String> rewardList = new ArrayList<>();
        try {
            for (int i = 0; i < rewards.length(); i++) {
                JSONObject reward = rewards.getJSONObject(i);
                int count = reward.optInt("modifyCount");
                if (count <= 0) {
                    continue;
                }

                String unit = "H1".equals(reward.optString("itemId")) ? "g" : "";
                String name = reward.optString("name", "");
                if (name.isEmpty()) continue;
                rewardList.add(count + unit + name);
            }
        } catch (Exception e) {
            Log.error(TAG, "parseRewards err:");
            Log.printStackTrace(TAG, e);
        }
        return rewardList;
    }

    /**
     * 领取气泡任务奖励
     *
     * @param recordId   记录ID
     * @param rewardName 奖励名称
     */
    public static void receiveBubbleReward(String recordId, String rewardName) {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.neverlandpickBubbleTaskEnergy(recordId));
            if (MessageUtil.checkSuccess(TAG, jsonResult)) {
                JSONObject data = jsonResult.getJSONObject("data");
                String energy = data.getString("changeAmount");
                Log.other("悦动健康🚑️领取奖励[" + rewardName + "]#获得[" + energy + "g健康能量]");
            }
        } catch (Exception e) {
            Log.error(TAG, "pickBubbleTaskEnergy err:");
            Log.printStackTrace(TAG, e);
        }
    }

    /**
     * 查询基础信息并处理相关任务
     */
    public void queryBaseInfoAndProcess() {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.queryBaseinfo());
            if (!MessageUtil.checkSuccess(TAG, jsonResult)) {
                return;
            }
            JSONObject data = jsonResult.getJSONObject("data");
            // 处理离线奖励
            if (data.getJSONArray("offlineAwards").length() > 0) {
                receiveOfflineReward();
            }

            // 处理普通岛能量泵任务
            if (!data.optBoolean("newGame") && WALK_GRID.getValue()) {
                String branchId = data.getString("branchId");
                String mapId = data.getString("mapId");
                String mapName = data.getString("mapName");
                int walkGridcount = 0;
                if (canWalkGrid(branchId, mapId) && queryUserEnergy() >= 5 && queryUserEnergy() >= WALK_GRID_LIMIT.getValue()) {
                    while (walkGrid(branchId, mapId, mapName)) {
                        TimeUtil.sleep(2000);
                        if (WALK_GRID_MAX.getValue() == 0) {
                            continue;
                        }
                        walkGridcount++;
                        if (walkGridcount >= WALK_GRID_MAX.getValue() || queryUserEnergy() < 5 || queryUserEnergy() <= WALK_GRID_LIMIT.getValue()) {
                            break;
                        }
                    }
                }
            }
            // 处理活动岛能量泵任务
            if (data.optBoolean("newGame") && WALK_GRID.getValue()) {
                String branchId = data.getString("branchId");
                String mapId = data.getString("mapId");
                String mapName = data.getString("mapName");
                int buildcount = 0;
                if (canBuild(mapId) && queryUserEnergy() >= 5 && queryUserEnergy() >= WALK_GRID_LIMIT.getValue()) {
                    int remainBuildingEnergyProcess = build(branchId, mapId, mapName, 1);
                    buildcount++;
                    if (buildcount >= WALK_GRID_MAX.getValue() && WALK_GRID_MAX.getValue() != 0) {
                        return;
                    }
                    while (remainBuildingEnergyProcess > 0 && canBuild(mapId)) {
                        TimeUtil.sleep(2000);
                        if (remainBuildingEnergyProcess >= 50 && ((WALK_GRID_MAX.getValue() - buildcount) >= 10 || WALK_GRID_MAX.getValue() == 0) && queryUserEnergy() >= 50) {
                            remainBuildingEnergyProcess = build(branchId, mapId, mapName, 10);
                            buildcount = buildcount + 10;
                        } else if (remainBuildingEnergyProcess >= 25 && ((WALK_GRID_MAX.getValue() - buildcount) >= 5 || WALK_GRID_MAX.getValue() == 0) && queryUserEnergy() >= 25) {
                            remainBuildingEnergyProcess = build(branchId, mapId, mapName, 5);
                            buildcount = buildcount + 5;
                        } else {
                            remainBuildingEnergyProcess = build(branchId, mapId, mapName, 1);
                            buildcount++;
                        }
                        if (WALK_GRID_MAX.getValue() == 0) {
                            continue;
                        }
                        if (buildcount >= WALK_GRID_MAX.getValue() || queryUserEnergy() < 5 || queryUserEnergy() <= WALK_GRID_LIMIT.getValue()) {
                            break;
                        }
                    }
                }
            }
            if (awardspecialActivityReceive.getValue()) {
                //领取活动岛奖励
                if (data.optBoolean("newGame")) {
                    String branchId = data.getString("branchId");
                    String mapId = data.getString("mapId");
                    String mapName = data.getString("mapName");
                    jsonResult = new JSONObject(AntSportsRpcCall.queryMapDetail(mapId));
                    if (MessageUtil.checkSuccess(TAG, jsonResult)) {
                        JSONObject dataMapDetail = jsonResult.getJSONObject("data");
                        JSONObject baseMapInfo = dataMapDetail.getJSONObject("baseMapInfo");
                        if (baseMapInfo.getInt("currentPercent") == 100 && baseMapInfo.optString("status").equals("FINISH_NOT_REWARD")) {
                            JSONArray rewards = baseMapInfo.getJSONArray("rewards");
                            for (int i = 0; i < rewards.length(); i++) {
                                JSONObject reward = rewards.getJSONObject(i);
                                if (reward.optString("prizeStatus").equals("待领取")) {
                                    String itemId = reward.optString("itemId");
                                    JSONObject mapChooseRewardjo = new JSONObject(AntSportsRpcCall.mapChooseReward(branchId, mapId, itemId));
                                    if (MessageUtil.checkSuccess(TAG, mapChooseRewardjo)) {
                                        data = mapChooseRewardjo.getJSONObject("data");
                                        JSONObject specialActivityReceiveResult = data.getJSONObject("specialActivityReceiveResult");
                                        JSONArray prizes = specialActivityReceiveResult.getJSONArray("prizes");
                                        JSONObject prize = prizes.getJSONObject(0);
                                        String subTitle = prize.optString("subTitle");
                                        String title = prize.optString("title");
                                        Log.other("悦动健康🚑️领取奖励[" + subTitle + "]#获得[" + title + "]#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.error(TAG, "queryBaseInfo err:");
            Log.printStackTrace(TAG, e);
        }
    }

    /**
     * 查询气泡任务并处理
     */
    public static void queryAndProcessBubbleTasks() {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.queryBubbleTask());
            if (!MessageUtil.checkSuccess(TAG, jsonResult)) {
                return;
            }
            JSONObject data = jsonResult.getJSONObject("data");
            JSONArray tasks = data.getJSONArray("bubbleTaskVOS");
            boolean needRetry = false;

            for (int i = 0; i < tasks.length(); i++) {
                JSONObject task = tasks.getJSONObject(i);
                if (!task.has("bubbleTaskStatus")) {
                    continue;
                }
                String title = task.getString("title");
                String bubbleTaskStatus = task.getString("bubbleTaskStatus");

                if (bubbleTaskStatus.equals("INIT")) {
                    if ("AD_BALL".equals(task.getString("taskId"))) {
                        task.put("lightTaskId", "adBubble");
                        if (receiveBrowseReward(task)) {
                            TimeUtil.sleep(1000);
                            needRetry = true;
                        }
                    } else if ("STRATEGY_BALL".equals(task.getString("taskId"))) {
                        receiveSpecialPrize(task.getString("taskId") + "_ACTIVITY", title);
                    } else if ("SIGN_BALL".equals(task.getString("taskId"))) {
                        signIn();
                    }
                    break;
                }
                if (bubbleTaskStatus.equals("TO_RECEIVE")) {
                    // 已完成任务，领取奖励
                    receiveBubbleReward(task.getString("medEnergyBallInfoRecordId"), title);
                    break;
                }
            }
            // 如果有任务触发了状态变更，重试一次
            if (needRetry) {
                queryAndProcessBubbleTasks();
            }
        } catch (Exception e) {
            Log.error(TAG, "queryBubbleTask err:");
            Log.printStackTrace(TAG, e);
        }
    }

    /**
     * 兑换权益
     */
    public void exchangeBenefits() {
        int currentEnergy = queryUserEnergy();
        int page = 1;
        boolean hasMore = true;

        try {
            while (hasMore) {
                if (Status.hasFlagToday("sport::exchangeBenefits_ERROR")) {
                    return;
                }
                JSONObject jsonResult = new JSONObject(AntSportsRpcCall.queryItemList(page));
                String errorMessage = jsonResult.optString("errorMessage");
                if (errorMessage.equals("系统繁忙，请稍后再试。")) {
                    Status.flagToday("sport::exchangeBenefits_ERROR");
                    return;
                }
                if (!MessageUtil.checkSuccess(TAG, jsonResult)) {
                    break;
                }

                JSONObject data = jsonResult.getJSONObject("data");
                hasMore = data.optBoolean("hasMore");
                if (!data.has("itemVOList")) {
                    break;
                }

                JSONArray items = data.getJSONArray("itemVOList");
                for (int i = 0; i < items.length(); i++) {
                    JSONObject item = items.getJSONObject(i);
                    if (!"benefitItem".equals(item.getString("materialType"))) {
                        continue;
                    }

                    String benefitId = item.getString("benefitId");
                    String itemId = item.getString("itemId");
                    String itemName = item.getString("itemName");
                    int remainCount = item.getInt("remainCount");
                    int cost = Integer.parseInt(item.getString("salePoint"));

                    // 检查是否可兑换
                    if (remainCount >= 1 && neverLandBenefitList.contains(itemId) && currentEnergy >= cost) {
                        if (item.getString("status").equals("ITEM_SALE")) {
                            String exchangeResult = AntSportsRpcCall.createOrder(benefitId, itemId);
                            if (MessageUtil.checkSuccess(TAG, new JSONObject(exchangeResult))) {
                                Log.other("悦动健康🚑️兑换权益[" + itemName + "]#消耗[" + cost + "g健康能量]");
                                currentEnergy -= cost;
                            }
                        }
                    }
                }
                page++;
            }
        } catch (Exception e) {
            Log.error(TAG, "exchangeBenefits err:");
            Log.printStackTrace(TAG, e);
        }
    }

    /**
     * 检查是否可进行能量泵前进
     *
     * @param branchId 分支ID
     * @param mapId    地图ID
     * @return 是否可前进
     */
    public static boolean canWalkGrid(String branchId, String mapId) {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.queryMapInfo(branchId, mapId));
            if (MessageUtil.checkSuccess(TAG, jsonResult)) {
                JSONObject data = jsonResult.getJSONObject("data");
                JSONObject starData = data.getJSONObject("starData");
                return data.getBoolean("canWalk") && starData.getInt("curr") < starData.getInt("count");
            }
        } catch (Exception e) {
            Log.error(TAG, "canWalkGrid err:");
            Log.printStackTrace(TAG, e);
        }
        return false;
    }

    public static boolean canBuild(String mapId) {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.queryMapDetail(mapId));
            if (MessageUtil.checkSuccess(TAG, jsonResult)) {
                JSONObject data = jsonResult.getJSONObject("data");
                JSONObject baseMapInfo = data.getJSONObject("baseMapInfo");
                return baseMapInfo.getBoolean("newIsLandFlg") && baseMapInfo.getInt("currentPercent") < 100;
            }
        } catch (Exception e) {
            Log.error(TAG, "canBuild err:");
            Log.printStackTrace(TAG, e);
        }
        return false;
    }

    /**
     * 处理签到逻辑
     */
    public static void processSignIn() {
        if (Status.hasFlagToday("NeverLand::SIGN")) {
            return;
        }

        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.querySign());
            if (!MessageUtil.checkSuccess(TAG, jsonResult)) {
                return;
            }

            JSONObject data = jsonResult.getJSONObject("data");
            if (!data.has("days")) {
                return;
            }

            JSONArray days = data.getJSONArray("days");
            for (int i = 0; i < days.length(); i++) {
                JSONObject day = days.getJSONObject(i);
                if (day.optBoolean("current") && !day.optBoolean("signIn")) {
                    if (signIn()) {
                        Status.flagToday("NeverLand::SIGN");
                        return;
                    }
                }
            }

            // 检查连续签到状态
            if (data.has("continuousSignInfo")) {
                JSONObject continuousInfo = data.getJSONObject("continuousSignInfo");
                if (continuousInfo.optBoolean("signedToday") || signIn()) {
                    Status.flagToday("NeverLand::SIGN");
                }
            }
        } catch (Exception e) {
            Log.error(TAG, "processSignIn err:");
            Log.printStackTrace(TAG, e);
        }
    }

    /**
     * 处理任务中心任务
     */
    public static void processTaskCenter() {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.queryTaskCenter());
            if (!MessageUtil.checkSuccess(TAG, jsonResult)) {
                return;
            }

            JSONObject data = jsonResult.getJSONObject("data");
            JSONArray tasks = data.getJSONArray("taskCenterTaskVOS");
            boolean needRetry = false;

            for (int i = 0; i < tasks.length(); i++) {
                JSONObject task = tasks.getJSONObject(i);
                String status = task.getString("taskStatus");

                if ("SIGNUP_COMPLETE".equals(status)) {
                    String taskType = task.getString("taskType");
                    if ("LIGHT_TASK".equals(taskType)) {
                        if (task.has("logExtMap")) {
                            JSONObject logExtMap = task.getJSONObject("logExtMap");
                            //
                        }
                    } else if ("PROMOKERNEL_TASK".equals(taskType)) {
                        if (completeTask(task)) {
                            task.put("taskStatus", "TO_RECEIVE");
                            TimeUtil.sleep(2000);
                            needRetry = true;
                        }
                    }
                } else if ("TO_RECEIVE".equals(status)) {
                    if (receiveTaskReward(task)) {
                        TimeUtil.sleep(1000);
                        needRetry = true;
                    }
                }
            }

            if (needRetry) {
                processTaskCenter();
            }
        } catch (Exception e) {
            Log.error(TAG, "processTaskCenter err:");
            Log.printStackTrace(TAG, e);
        }
    }

    /**
     * 处理浏览任务
     */
    public static void processBrowseTasks() {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.queryTaskInfo());
            if (!MessageUtil.checkSuccess(TAG, jsonResult)) {
                return;
            }

            JSONObject data = jsonResult.getJSONObject("data");
            if (!data.has("taskInfos")) {
                return;
            }

            JSONArray tasks = data.getJSONArray("taskInfos");
            boolean hasNewTask = false;

            for (int i = 0; i < tasks.length(); i++) {
                JSONObject task = tasks.getJSONObject(i);
                TimeUtil.sleep(TimeUnit.SECONDS.toMillis(task.getInt("viewSec")));
                if (receiveBrowseReward(task)) {
                    hasNewTask = true;
                }
            }

            if (hasNewTask) {
                processBrowseTasks();
            }
        } catch (Exception e) {
            Log.error(TAG, "processBrowseTasks err:");
            Log.printStackTrace(TAG, e);
        }
    }

    /**
     * 查询用户能量值
     *
     * @return 能量值
     */
    public static int queryUserEnergy() {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.queryUserAccount());
            if (MessageUtil.checkSuccess(TAG, jsonResult)) {
                JSONObject data = jsonResult.getJSONObject("data");
                return Integer.parseInt(data.getString("balance"));
            }
        } catch (Exception e) {
            Log.error(TAG, "queryUserEnergy err:");
            Log.printStackTrace(TAG, e);
        }
        return 0;
    }

    public void neverlandrun() {
        try {
            Log.record("悦动健康🚑️开始执行#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
            // 处理签到
            if (QUERY_SIGN.getValue()) {
                processSignIn();
            }
            // 处理任务中心
            if (QUERY_TASK_CENTER.getValue()) {
                processTaskCenter();
            }
            // 处理浏览任务
            processBrowseTasks();
            // 处理气泡任务
            if (QUERY_BUBBLE_TASK.getValue()) {
                queryAndProcessBubbleTasks();
            }
            // 处理基础信息相关任务
            queryBaseInfoAndProcess();
            // 兑换权益
            if (QUERY_ITEM_LIST.getValue()) {
                exchangeBenefits();
            }
            if (MapListSwitch.getValue()) {
                queryMapListSwitch();
            }

            Log.record("悦动健康🚑️执行完成#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
        } catch (Exception e) {
            Log.error(TAG, "run err:");
            Log.printStackTrace(TAG, e);
        }
    }

    /**
     * 悦动健康岛信息记录(信息记录): 能量余额/当前岛进度/建筑进度/全岛完成情况, 读不到的字段以空格占位, 仅neverLand开关开启时执行
     */
    private void healthIslandInfo() {
        Integer balance = null;
        String mapName = "";
        String branchId = "";
        String mapId = "";
        boolean newGame = false;
        String mapStatus = "";
        Integer mapEnergyProcess = null;
        Integer mapEnergyFinal = null;
        Integer buildingIndex = null;
        Integer buildingCount = null;
        Integer buildingEnergyProcess = null;
        Integer buildingEnergyFinal = null;
        Integer mapTotal = null;
        Integer mapFinishCount = null;
        Integer mapRewardCount = null;
        // 能量余额: queryUserAccount data.balance
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryUserAccount());
            if (MessageUtil.checkSuccess(TAG, jo)) {
                JSONObject data = jo.optJSONObject("data");
                if (data != null && data.has("balance")) {
                    balance = Integer.parseInt(data.getString("balance"));
                }
            }
        } catch (Throwable th) {
            Log.error(TAG, "healthIslandInfo 能量查询失败:");
            Log.printStackTrace(TAG, th);
        }
        // 当前岛: queryBaseinfo data.mapName/mapId/branchId/newGame
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryBaseinfo());
            if (MessageUtil.checkSuccess(TAG, jo)) {
                JSONObject data = jo.optJSONObject("data");
                if (data != null) {
                    mapName = data.optString("mapName", "");
                    branchId = data.optString("branchId", "");
                    mapId = data.optString("mapId", "");
                    newGame = data.optBoolean("newGame", false);
                }
            }
        } catch (Throwable th) {
            Log.error(TAG, "healthIslandInfo 基础信息查询失败:");
            Log.printStackTrace(TAG, th);
        }
        // 当前岛详情: queryMapInfoNew data.mapStatus/mapEnergyProcess/Final/stageInfo/buildingConfigInfos
        if (!branchId.isEmpty() && !mapId.isEmpty()) {
            try {
                JSONObject jo = new JSONObject(AntSportsRpcCall.queryMapInfoNew(branchId, mapId));
                if (MessageUtil.checkSuccess(TAG, jo)) {
                    JSONObject data = jo.optJSONObject("data");
                    if (data != null) {
                        mapStatus = data.optString("mapStatus", "");
                        if (data.has("mapEnergyProcess")) {
                            mapEnergyProcess = data.optInt("mapEnergyProcess");
                        }
                        if (data.has("mapEnergyFinal")) {
                            mapEnergyFinal = data.optInt("mapEnergyFinal");
                        }
                        JSONArray configs = data.optJSONArray("buildingConfigInfos");
                        if (configs != null) {
                            buildingCount = configs.length();
                        }
                        JSONObject stageInfo = data.optJSONObject("stageInfo");
                        if (stageInfo != null) {
                            if (stageInfo.has("buildingIndex")) {
                                buildingIndex = stageInfo.optInt("buildingIndex") + 1;
                            }
                            if (stageInfo.has("buildingEnergyProcess")) {
                                buildingEnergyProcess = stageInfo.optInt("buildingEnergyProcess");
                            }
                            if (stageInfo.has("buildingEnergyFinal")) {
                                buildingEnergyFinal = stageInfo.optInt("buildingEnergyFinal");
                            }
                        }
                    }
                }
            } catch (Throwable th) {
                Log.error(TAG, "healthIslandInfo 岛屿详情查询失败:");
                Log.printStackTrace(TAG, th);
            }
        }
        // 全岛总览: queryMapList data.mapList[], 统计完成数与待领奖数
        try {
            JSONObject jo = new JSONObject(AntSportsRpcCall.queryMapList());
            if (MessageUtil.checkSuccess(TAG, jo)) {
                JSONObject data = jo.optJSONObject("data");
                JSONArray mapList = data == null ? null : data.optJSONArray("mapList");
                if (mapList != null) {
                    mapTotal = mapList.length();
                    int finish = 0;
                    int reward = 0;
                    for (int i = 0; i < mapList.length(); i++) {
                        JSONObject map = mapList.optJSONObject(i);
                        if (map == null) {
                            continue;
                        }
                        String status = map.optString("status", "");
                        if (status.contains("FINISH")) {
                            finish++;
                        }
                        if ("FINISH_NOT_REWARD".equals(status)) {
                            reward++;
                        }
                    }
                    mapFinishCount = finish;
                    mapRewardCount = reward;
                }
            }
        } catch (Throwable th) {
            Log.error(TAG, "healthIslandInfo 地图列表查询失败:");
            Log.printStackTrace(TAG, th);
        }
        String statusText = mapStatus;
        if ("FINISH".equals(mapStatus)) {
            statusText = "已完成";
        } else if ("FINISH_NOT_REWARD".equals(mapStatus)) {
            statusText = "待领奖";
        }
        Log.info("悦动健康🚑️[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]能量" + Log.n(balance) + ";岛屿[" + mapName + "]" + (newGame ? "活动岛" : "") + statusText + "进度" + Log.n(mapEnergyProcess) + "/" + Log.n(mapEnergyFinal) + ";建筑第" + Log.n(buildingIndex) + "/" + Log.n(buildingCount) + "栋进度" + Log.n(buildingEnergyProcess) + "/" + Log.n(buildingEnergyFinal) + ";全部岛屿" + Log.n(mapTotal) + "完成" + Log.n(mapFinishCount) + "待领奖" + Log.n(mapRewardCount) + ";");
    }

    private void queryMapListSwitch() {
        try {
            //获取当前岛名字
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.queryBaseinfo());
            if (!MessageUtil.checkSuccess(TAG, jsonResult)) {
                return;
            }
            JSONObject thisdata = jsonResult.getJSONObject("data");
            String thismapName = thisdata.optString("mapName");

            //获取岛地图
            JSONObject jsonLandMap = new JSONObject(AntSportsRpcCall.queryMapList());
            if (MessageUtil.checkSuccess("queryMapList", jsonLandMap)) {
                JSONObject data = jsonLandMap.getJSONObject("data");

                JSONArray mapList = data.getJSONArray("mapList");
                boolean needSwitch = false;

                for (int i = 0; i < mapList.length(); i++) {
                    JSONObject map = mapList.getJSONObject(i);
                    String mapName = map.getString("mapName");
                    String status = map.getString("status");

                    if (mapName.equals(thismapName) && status.contains("FINISH")) {
                        needSwitch = true;
                    }
                }
                if (needSwitch) {
                    for (int i = 0; i < mapList.length(); i++) {
                        JSONObject map = mapList.getJSONObject(i);
                        String mapName = map.getString("mapName");
                        String mapId = map.getString("mapId");
                        String status = map.getString("status");
                        String branchId = map.getString("branchId");

                        if (mapName.equals(thismapName)) {
                            continue;
                        }
                        // OFFLINE 岛不可进入,选中会报 MAP_BRANCH_STATUS_WRONG(地图分支状态不对)
                        if (status.contains("FINISH") || "OFFLINE".equals(status)) {
                            continue;
                        }
                        JSONObject jo = new JSONObject(AntSportsRpcCall.mapChooseFree(branchId, mapId));
                        if (MessageUtil.checkSuccess("mapChooseFree", jo)) {
                            Log.other("悦动健康🚑️切换到[" + mapName + "](" + mapId + ")#[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]");
                            break;
                        }
                    }
                    queryBaseInfoAndProcess();
                }

            }
        } catch (Exception e) {
            Log.error(TAG, "queryMapListSwitch err:");
            Log.printStackTrace(TAG, e);
        }
    }

    /**
     * 检查权限
     *
     * @return 是否有权限
     */
    private boolean checkAuth() {
        try {
            JSONObject jsonResult = new JSONObject(AntSportsRpcCall.checkAuth());
            if (MessageUtil.checkSuccess("NeverLandAuth", jsonResult)) {
                return jsonResult.getJSONObject("resultObj").optBoolean("authStatus");
            }
        } catch (Exception e) {
            Log.error(TAG, "checkAuth err:");
            Log.printStackTrace(TAG, e);
        }
        return false;
    }

    // 任务状态枚举
    public enum neverlandTaskStatus {
        TODO, FINISHED, EXPIRED, DISABLED
    }

    // 能量策略枚举
    public interface EnergyStrategy {
        int NONE = 0;
        int CONSERVE = 1;
        int MAXIMIZE = 2;
        String[] nickNames = {"不操作", "保守策略", "最大化收益"};
    }

    // 任务选项接口
    public interface NeverLandOption {
    }

    public enum PathCompleteStatus {
        NOT_JOIN, JOIN, NOT_COMPLETED, COMPLETED, INTERRUPT;
    }

    public enum TaskStatus {
        WAIT_COMPLETE, WAIT_RECEIVE, HAS_RECEIVED;
    }


    public interface WalkPathTheme {
        int DA_MEI_ZHONG_GUO = 0;
        int GONG_YI_YI_XIAO_BU = 1;
        int DENG_DING_ZHI_MA_SHAN = 2;
        int WEI_C_DA_TIAO_ZHAN = 3;
        int LONG_NIAN_QI_FU = 4;
        int SHOU_HU_TI_YU_MENG = 5;

        String[] nickNames = {"大美中国", "公益一小步", "登顶芝麻山", "维C大挑战", "龙年祈福", "守护体育梦"};
        String[] walkPathThemeIds = {"M202308082226", "M202401042147", "V202405271625", "202404221422", "WF202312050200", "V202409061650"};
    }

    public interface DonateCharityCoinType {

        int ZERO = 0;
        int ONE = 1;
        int ALL = 2;

        String[] nickNames = {"不捐赠", "捐赠一个项目", "捐赠所有项目"};
    }

    public interface TradeMemberType {

        int NONE = 0;
        int TRADE = 1;
        int NOT_TRADE = 2;

        String[] nickNames = {"不抢购", "抢购已选好友", "抢购未选好友"};
    }

    public interface TrainItemType {

        int NONE = 0;
        int BALLET = 1;
        int SANDBAG = 2;
        int BARBELL = 3;
        int YANGKO = 4;
        int SKATE = 5;
        int MUD = 6;

        String[] nickNames = {"不训练", "跳芭蕾", "打沙包", "举杠铃", "扭秧歌", "玩滑板", "踩泥坑"};
        String[] itemTypes = {"", "ballet", "sandbag", "barbell", "yangko", "skate", "mud"};
    }
}
