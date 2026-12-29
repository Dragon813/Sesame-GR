package io.github.Dragon813.sesame.model.task.antDodo;

import org.json.JSONArray;
import org.json.JSONObject;

import io.github.Dragon813.sesame.data.ConfigV2;
import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.ModelGroup;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.ChoiceModelField;
import io.github.Dragon813.sesame.data.modelFieldExt.SelectModelField;
import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.entity.AlipayAntDodoTaskList;
import io.github.Dragon813.sesame.entity.AlipayAntDodoTaskList;
import io.github.Dragon813.sesame.entity.AlipayUser;
import io.github.Dragon813.sesame.entity.CustomOption;
import io.github.Dragon813.sesame.model.base.TaskCommon;
import io.github.Dragon813.sesame.model.task.antFarm.AntFarm.TaskStatus;
import io.github.Dragon813.sesame.model.task.antForest.AntForestV2;
import io.github.Dragon813.sesame.model.task.antOcean.AntOceanRpcCall;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.TaskIconUtil;
import io.github.Dragon813.sesame.util.MessageUtil;
import io.github.Dragon813.sesame.util.Statistics;
import io.github.Dragon813.sesame.util.Status;
import io.github.Dragon813.sesame.util.TimeUtil;
import io.github.Dragon813.sesame.util.idMap.AntDodoTaskListMap;
import io.github.Dragon813.sesame.model.task.antGame.TaskAlternative;
import io.github.Dragon813.sesame.util.idMap.AntOceanFishBlackListMap;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public class AntDodo extends ModelTask {
    private static final String TAG = AntDodo.class.getSimpleName();

    @Override
    public String getName() {
        return "物种";
    }

    @Override
    public ModelGroup getGroup() {
        return ModelGroup.FOREST;
    }

    private BooleanModelField dodoTaskList;
    private BooleanModelField AutoAntDodoTaskList;
    private SelectModelField AntDodoTaskList;
    private BooleanModelField scratchCard;
    private BooleanModelField useProp;
    private BooleanModelField useUniversalCardBookCollectedhasCollected;
    private SelectModelField usePropList;
    private ChoiceModelField useCollectTimingType;
    private ChoiceModelField useUniversalCardBookStatusType;
    private ChoiceModelField useUniversalCardBookCollectedStatusType;
    private ChoiceModelField useUniversalCardMedalGenerationStatusType;
    private ChoiceModelField useUniversalCardFantasticLevelType;
    private BooleanModelField bookMedal;
    private SelectModelField bookMedalOptions;
    private ChoiceModelField collectToFriendType;
    private SelectModelField collectToFriendList;

    private BooleanModelField useMaxExchangeFriendCard;
    private BooleanModelField giftToFriend;
    private ChoiceModelField giftToFriendBookStatusType;
    private ChoiceModelField giftToFriendBookCollectedStatusType;
    private ChoiceModelField giftToFriendMedalGenerationStatusType;
    private ChoiceModelField giftToFriendFantasticLevelType;
    private SelectModelField giftToFriendList;

    @Override
    public ModelFields getFields() {
        ModelFields modelFields = new ModelFields();
        modelFields.addField(dodoTaskList = new BooleanModelField("dodoTaskList", "物种任务", false));
        modelFields.addField(AutoAntDodoTaskList = new BooleanModelField("AutoAntDodoTaskList", "物种任务 | 自动黑白名单", true));
        modelFields.addField(AntDodoTaskList = new SelectModelField("AntDodoTaskList", "物种任务 | 黑名单列表", new LinkedHashSet<>(), AlipayAntDodoTaskList::getList));
        modelFields.addField(scratchCard = new BooleanModelField("scratchCard", "自动刮卡 | 开启", false));
        modelFields.addField(useProp = new BooleanModelField("useProp", "使用道具 | 开启", false));
        modelFields.addField(usePropList = new SelectModelField("usePropList", "使用道具 | 道具列表", new LinkedHashSet<>(), CustomOption::getAntDodoPropList));
        modelFields.addField(useCollectTimingType = new ChoiceModelField("useCollectTimingType", "抽卡道具 | 使用时机", TimingType.EVERY_DAY, TimingType.nickNames));
        modelFields.addField(useUniversalCardBookStatusType = new ChoiceModelField("useUniversalCardBookStatusType", "万能卡片 | 图鉴状态类型", BookStatusType.END, BookStatusType.nickNames));
        modelFields.addField(useUniversalCardBookCollectedStatusType = new ChoiceModelField("useUniversalCardBookCollectedStatusType", "万能卡片 | 图鉴收集状态", BookCollectedStatusType.ALL, BookCollectedStatusType.nickNames));
        modelFields.addField(useUniversalCardBookCollectedhasCollected = new BooleanModelField("useUniversalCardBookCollectedhasCollected", "万能卡片 | 优先兑换未获得状态卡片", false));
        modelFields.addField(useUniversalCardMedalGenerationStatusType = new ChoiceModelField("useUniversalCardMedalGenerationStatusType", "万能卡片 | 勋章合成状态", MedalGenerationStatusType.ALL, MedalGenerationStatusType.nickNames));
        modelFields.addField(useUniversalCardFantasticLevelType = new ChoiceModelField("useUniversalCardFantasticLevelType", "万能卡片 | 最低等级", FantasticLevelType.MAGIC, FantasticLevelType.nickNames));
        modelFields.addField(bookMedal = new BooleanModelField("bookMedal", "图鉴勋章 | 开启", false));
        modelFields.addField(bookMedalOptions = new SelectModelField("bookMedalOptions", "图鉴勋章 | 选项", new LinkedHashSet<>(), CustomOption::getAntDodoBookMedalOptions));
        modelFields.addField(collectToFriendType = new ChoiceModelField("collectToFriendType", "帮抽卡片 | 动作", CollectToFriendType.NONE, CollectToFriendType.nickNames));
        modelFields.addField(collectToFriendList = new SelectModelField("collectToFriendList", "帮抽卡片 | 好友列表", new LinkedHashSet<>(), AlipayUser::getList));
        modelFields.addField(useMaxExchangeFriendCard = new BooleanModelField("useMaxExchangeFriendCard", "帮抽交换 | 用历史最多卡片", false));
        modelFields.addField(giftToFriend = new BooleanModelField("giftToFriend", "赠送卡片 | 开启", false));
        modelFields.addField(giftToFriendBookStatusType = new ChoiceModelField("giftToFriendBookStatusType", "赠送卡片 | " + "图鉴状态类型", BookStatusType.ALL, BookStatusType.nickNames));
        modelFields.addField(giftToFriendBookCollectedStatusType = new ChoiceModelField("giftToFriendBookCollectedStatusType", "赠送卡片 | 图鉴收集状态", BookCollectedStatusType.ALL, BookCollectedStatusType.nickNames));
        modelFields.addField(giftToFriendMedalGenerationStatusType = new ChoiceModelField("giftToFriendMedalGenerationStatusType", "赠送卡片 | 勋章合成状态", MedalGenerationStatusType.ALL, MedalGenerationStatusType.nickNames));
        modelFields.addField(giftToFriendFantasticLevelType = new ChoiceModelField("giftToFriendFantasticLevelType", "赠送卡片 | 最低等级", FantasticLevelType.COMMON, FantasticLevelType.nickNames));
        modelFields.addField(giftToFriendList = new SelectModelField("giftToFriendList", "赠送卡片 | 好友列表", new LinkedHashSet<>(), AlipayUser::getList, "会赠送所有满足条件的卡片给已选择的好友"));

        // 设置页分组：父开关开启时展开子项，关闭时收起
        modelFields.bindParent("dodoTaskList", "AutoAntDodoTaskList", "AntDodoTaskList");
        modelFields.bindParent("useProp", "usePropList", "useCollectTimingType", "useUniversalCardBookStatusType",
                "useUniversalCardBookCollectedStatusType", "useUniversalCardBookCollectedhasCollected",
                "useUniversalCardMedalGenerationStatusType", "useUniversalCardFantasticLevelType");
        modelFields.bindParent("bookMedal", "bookMedalOptions");
        modelFields.bindParent("giftToFriend", "giftToFriendBookStatusType", "giftToFriendBookCollectedStatusType",
                "giftToFriendMedalGenerationStatusType", "giftToFriendFantasticLevelType", "giftToFriendList");

        return modelFields;
    }

    @Override
    public Boolean check() {
        if (TaskCommon.IS_ENERGY_TIME) {
            Log.forest("任务暂停⏸️神奇物种:当前为仅收能量时间");
            return false;
        }
        return true;
    }

    @Override
    public void run() {
        try {
            //初始任务列表
            if (!Status.hasFlagToday("BlackList::initAntDodo")) {
                initAntDodoTaskListMap(AutoAntDodoTaskList.getValue(), dodoTaskList.getValue());
                Status.flagToday("BlackList::initAntDodo");
            }

            collect();
            if (dodoTaskList.getValue()) {
                taskList();
            }
            if (useProp.getValue()) {
                propList();
            }
            if (collectToFriendType.getValue() != CollectToFriendType.NONE) {
                collectToFriend();
            }
            if (scratchCard.getValue()) {
                scratchAnimalCard();
            }
            if (bookMedal.getValue()) {
                generateBookMedal();
            }
            if (giftToFriend.getValue()) {
                giftToFriend();
            }

            // 神奇物种信息记录
            dodoInfo();
        } catch (Throwable t) {
            Log.error(TAG, "AntoDodo.start.run err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 神奇物种信息记录(信息记录): 当前图鉴/抽卡余量/收集成就/勋章等级, 读不到的字段以空格占位, 随物种模块执行
     */
    private void dodoInfo() {
        String bookName = "";
        String endDate = "";
        Integer totalCount = null;
        Integer magicCount = null;
        Integer rareCount = null;
        Integer commonCount = null;
        Integer leftFreeQuota = null;
        Integer collectedCount = null;
        Integer allMedalCount = null;
        Integer bookMedalCount = null;
        String medalName = "";
        Integer expPoint = null;
        Integer totalExp = null;
        try {
            JSONObject jo = MessageUtil.newJSONObject(AntDodoRpcCall.homePage());
            if (MessageUtil.checkResultCode(TAG, jo)) {
                JSONObject data = jo.getJSONObject("data");
                JSONObject animalBook = data.optJSONObject("animalBook");
                if (animalBook != null) {
                    bookName = animalBook.optString("name", "");
                    endDate = animalBook.optString("endDate", "");
                    if (animalBook.has("totalCount")) {
                        totalCount = animalBook.optInt("totalCount");
                    }
                    if (animalBook.has("magicCount")) {
                        magicCount = animalBook.optInt("magicCount");
                    }
                    if (animalBook.has("rareCount")) {
                        rareCount = animalBook.optInt("rareCount");
                    }
                    if (animalBook.has("commonCount")) {
                        commonCount = animalBook.optInt("commonCount");
                    }
                }
                JSONArray limitList = data.optJSONArray("limit");
                if (limitList != null) {
                    for (int i = 0; i < limitList.length(); i++) {
                        JSONObject limit = limitList.optJSONObject(i);
                        if (limit != null && "DAILY_COLLECT".equals(limit.optString("actionCode"))) {
                            if (limit.has("leftFreeQuota")) {
                                leftFreeQuota = limit.optInt("leftFreeQuota");
                            }
                            break;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "dodoInfo homePage err:");
            Log.printStackTrace(TAG, t);
        }
        try {
            JSONObject jo = MessageUtil.newJSONObject(AntDodoRpcCall.queryMyAchievement());
            if (MessageUtil.checkResultCode(TAG, jo)) {
                JSONObject data = jo.getJSONObject("data");
                if (data.has("collectedDisAnimalCount")) {
                    collectedCount = data.optInt("collectedDisAnimalCount");
                }
                if (data.has("allMedalCount")) {
                    allMedalCount = data.optInt("allMedalCount");
                }
                if (data.has("bookMedalCount")) {
                    bookMedalCount = data.optInt("bookMedalCount");
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "dodoInfo queryMyAchievement err:");
            Log.printStackTrace(TAG, t);
        }
        try {
            JSONObject jo = MessageUtil.newJSONObject(AntDodoRpcCall.queryMedalAndConfig());
            if (MessageUtil.checkResultCode(TAG, jo)) {
                JSONObject data = jo.getJSONObject("data");
                JSONObject medal = data.optJSONObject("medal");
                if (medal != null) {
                    medalName = medal.optString("name", "");
                    if (medal.has("expPoint")) {
                        expPoint = medal.optInt("expPoint");
                    }
                }
                if (data.has("totalExp")) {
                    totalExp = data.optInt("totalExp");
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "dodoInfo queryMedalAndConfig err:");
            Log.printStackTrace(TAG, t);
        }
        // 当前图鉴收集进度: queryBookList data.bookForUserList[]取bookStatus=DOING(缺省第一个)的collectProgress(格式"9/10")
        String collectProgress = "";
        try {
            JSONObject jo = MessageUtil.newJSONObject(AntDodoRpcCall.queryBookList());
            // 服务端偶发SYSTEM_ERROR(retryable)属临时故障，本轮静默跳过
            if (!isTransientSystemError(jo) && MessageUtil.checkResultCode(TAG, jo)) {
                JSONObject data = jo.optJSONObject("data");
                JSONArray bookList = data == null ? null : data.optJSONArray("bookForUserList");
                if (bookList != null) {
                    JSONObject target = null;
                    for (int i = 0; i < bookList.length(); i++) {
                        JSONObject book = bookList.optJSONObject(i);
                        if (book != null && "DOING".equals(book.optString("bookStatus"))) {
                            target = book;
                            break;
                        }
                    }
                    if (target == null) {
                        target = bookList.optJSONObject(0);
                    }
                    if (target != null) {
                        collectProgress = target.optString("collectProgress", "");
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "dodoInfo queryBookList err:");
            Log.printStackTrace(TAG, t);
        }
        // 当前图鉴卡片持有总张数(含重复): 每日只统计一次并写入status缓存, 当日后续轮次直接复用, 减少图鉴全量翻页请求
        String cardTotalCacheKey = "dodoInfo::cardTotalNum::" + Log.getFormatDate();
        Integer cardTotalNum = null;
        if (Status.hasFlagToday(cardTotalCacheKey)) {
            cardTotalNum = Status.getCountToday(cardTotalCacheKey);
        } else {
            try {
                int sum = 0;
                int pageStart = 0;
                boolean hasMore = false;
                boolean scanFailed = false;
                int page = 0;
                do {
                    JSONObject jo = MessageUtil.newJSONObject(AntDodoRpcCall.queryBookAnimalList(18, pageStart));
                    if (!MessageUtil.checkResultCode(TAG, jo)) {
                        scanFailed = true;
                        break;
                    }
                    JSONObject data = jo.optJSONObject("data");
                    if (data == null) {
                        scanFailed = true;
                        break;
                    }
                    JSONArray animalList = data.optJSONArray("animalForUserList");
                    if (animalList != null) {
                        for (int i = 0; i < animalList.length(); i++) {
                            JSONObject item = animalList.optJSONObject(i);
                            JSONObject collectDetail = item == null ? null : item.optJSONObject("collectDetail");
                            if (collectDetail != null) {
                                sum += collectDetail.optInt("count", 0);
                            }
                        }
                    }
                    hasMore = data.optBoolean("hasMore", false);
                    if (hasMore) {
                        try {
                            pageStart = Integer.parseInt(data.optString("nextPageStart", "0"));
                        } catch (NumberFormatException e) {
                            scanFailed = true;
                            hasMore = false;
                        }
                    }
                } while (hasMore && ++page < 20);
                cardTotalNum = sum;
                // 仅在完整统计(自然翻页结束或达到20页防御上限)后写入当日缓存; 失败轮次沿用原逻辑显示, 下轮重试
                if (!scanFailed) {
                    Status.setCountToday(cardTotalCacheKey, sum);
                    Status.flagToday(cardTotalCacheKey);
                    Log.i(TAG, "神奇物种持卡总数已统计并写入status缓存: " + sum);
                }
            } catch (Throwable t) {
                Log.error(TAG, "dodoInfo queryBookAnimalList err:");
                Log.printStackTrace(TAG, t);
            }
        }
        Log.info("神奇物种🦕[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]图鉴[" + bookName + "](" + endDate + "止)卡片" + Log.n(totalCount) + "(神奇" + Log.n(magicCount) + "/稀有" + Log.n(rareCount) + "/普通" + Log.n(commonCount) + ")已集" + (collectProgress.isEmpty() ? " " : collectProgress) + "持卡共" + Log.n(cardTotalNum) + "张今日剩余抽卡" + Log.n(leftFreeQuota) + ";累计收集" + Log.n(collectedCount) + "勋章" + Log.n(allMedalCount) + "(图鉴" + Log.n(bookMedalCount) + ");[" + medalName + "]经验" + Log.n(expPoint) + "/" + Log.n(totalExp) + ";");
    }

    public void initAntDodoTaskListMap(boolean AutoAntDodoTaskList, boolean dodoTaskList) {
        try {
            //初始化AntDodoTaskListMap
            AntDodoTaskListMap.load();
            // 1. 定义黑名单（需要添加的任务）和白名单（需要移除的任务）
            Set<String> blackList = new HashSet<>();
            blackList.add("惊喜任务：添加森林组件");
            blackList.add("连续访问并主动抽卡7天");
            blackList.add("每日任务：帮好友抽卡");
            // 可继续添加更多黑名单任务

            Set<String> whiteList = new HashSet<>();// 从黑名单中移除该任务
            // 可继续添加更多白名单任务
            for (String task : blackList) {
                AntDodoTaskListMap.add(task, "");
            }

            if (dodoTaskList) {
                JSONObject jo = new JSONObject(AntDodoRpcCall.taskList());
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    jo = jo.getJSONObject("data");
                    JSONArray taskGroupInfoList = jo.optJSONArray("taskGroupInfoList");
                    if (taskGroupInfoList != null) {
                        for (int i = 0; i < taskGroupInfoList.length(); i++) {
                            JSONObject antDodoTask = taskGroupInfoList.getJSONObject(i);
                            JSONArray taskInfoList = antDodoTask.getJSONArray("taskInfoList");
                            for (int j = 0; j < taskInfoList.length(); j++) {
                                JSONObject taskInfo = taskInfoList.getJSONObject(j);
                                JSONObject taskBaseInfo = taskInfo.getJSONObject("taskBaseInfo");
                                JSONObject bizInfo = new JSONObject(taskBaseInfo.getString("bizInfo"));
                                String taskTitle = bizInfo.getString("taskTitle");
                                AntDodoTaskListMap.add(taskTitle, TaskIconUtil.extractIcon(bizInfo));
                            }
                        }
                    }
                }

                //保存任务到配置文件
                AntDodoTaskListMap.save();
                Log.record("同步任务🉑神奇物种任务列表");

                //自动按模块初始化设定调整黑名单和白名单
                if (AutoAntDodoTaskList) {
                    // 初始化黑白名单（使用集合统一操作）
                    ConfigV2 config = ConfigV2.INSTANCE;
                    ModelFields AntDodo = config.getModelFieldsMap().get("AntDodo");
                    SelectModelField AntDodoTaskList = (SelectModelField) AntDodo.get("AntDodoTaskList");
                    if (AntDodoTaskList == null) {
                        return;
                    }

                    // 2. 批量添加黑名单任务（确保存在）
                    Set<String> currentValues = AntDodoTaskList.getValue();//该处直接返回列表地址
                    if (currentValues != null) {
                        for (String task : blackList) {
                            if (!currentValues.contains(task)) {
                                AntDodoTaskList.add(task, 0);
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
                        Log.record("黑白名单🈲神奇物种任务自动设置: " + AntDodoTaskList.getValue());
                    } else {
                        Log.record("神奇物种任务黑白名单设置失败");
                        Log.error("神奇物种任务黑白名单设置失败");
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "initAntDodoTaskListMap err:");
            Log.printStackTrace(TAG, t);
        }
    }


    /*
     * 神奇物种
     */
    private long getEndDateTime() {
        try {
            JSONObject jo = new JSONObject(AntDodoRpcCall.homePage());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return 0;
            }
            jo = jo.getJSONObject("data");
            jo = jo.getJSONObject("animalBook");
            String endDate = jo.getString("endDate") + " 23:59:59";
            return Log.timeToStamp(endDate);
        } catch (Throwable t) {
            Log.error(TAG, "getEndDateTime err:");
            Log.printStackTrace(TAG, t);
        }
        return 0;
    }

    private boolean isLastDay() {
        return getEndDateTime() - TimeUnit.DAYS.toMillis(1) < System.currentTimeMillis();
    }

    private void collect() {
        if (Status.hasFlagToday("dodo::collect")) {
            return;
        }
        try {
            JSONObject jo = new JSONObject(AntDodoRpcCall.queryAnimalStatus());
            if (MessageUtil.checkResultCode(TAG, jo)) {
                JSONObject data = jo.getJSONObject("data");
                if (data.getBoolean("collect")) {
                    Log.record("神奇物种卡片今日收集完成！");
                } else {
                    collectAnimalCard();
                }
                Status.flagToday("dodo::collect");
            }
        } catch (Throwable t) {
            Log.error(TAG, "collect err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void collectAnimalCard() {
        try {
            JSONObject jo = new JSONObject(AntDodoRpcCall.homePage());
            if (MessageUtil.checkResultCode(TAG, jo)) {
                JSONObject data = jo.getJSONObject("data");
                JSONArray ja = data.getJSONArray("limit");
                int index = -1;
                for (int i = 0; i < ja.length(); i++) {
                    jo = ja.getJSONObject(i);
                    if ("DAILY_COLLECT".equals(jo.getString("actionCode"))) {
                        index = i;
                        break;
                    }
                }
                if (index >= 0) {
                    int leftFreeQuota = jo.getInt("leftFreeQuota");
                    for (int j = 0; j < leftFreeQuota; j++) {
                        jo = new JSONObject(AntDodoRpcCall.collect());
                        if (MessageUtil.checkResultCode(TAG, jo)) {
                            data = jo.getJSONObject("data");
                            JSONObject animal = data.getJSONObject("animal");
                            Log.forest("神奇物种🦕每日抽卡" + getAnimalInfo(animal));
                            if (scratchCard.getValue()) {
                                scratchNewCard(data);
                            }
                            checkAnimalAndGiftToFriend(animal, data.optJSONObject("collectDetail"));
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "collectAnimalCard err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * V2刮刮卡: 账号被灰度推送后, 每日抽卡/帮抽交换/道具获得的卡片会先进入待刮状态,
     * 在homePage的curCollection[].collectDetail.cardList[]中以scratchable=true/scratched=false标识,
     * 需逐张调scratchCard刮开领取森林能量(刮开后卡片仍保留在图鉴)。
     * 不打当日标记, 每轮直接全量检测一遍: 防止标记后又抽到新卡、或12点后帮抽交换得到当期卡漏刮。
     * 仅scratchCard开关开启且data.showSpeciesV2=true(已推送)时执行; 未推送账号不做任何刮卡调用, 原抽卡逻辑不变。
     */
    private void scratchAnimalCard() {
        try {
            JSONObject jo = new JSONObject(AntDodoRpcCall.homePage());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            JSONObject data = jo.optJSONObject("data");
            //showSpeciesV2=false表示账号未推送刮卡功能, 直接跳过兼容旧版
            if (data == null || !data.optBoolean("showSpeciesV2", false)) {
                Log.record("神奇物种🦕您的账户未推送刮刮卡操作-尝试刮卡");
            }
            JSONArray curCollection = data.optJSONArray("curCollection");
            if (curCollection == null) {
                return;
            }
            for (int i = 0; i < curCollection.length(); i++) {
                JSONObject collection = curCollection.optJSONObject(i);
                if (collection == null) {
                    continue;
                }
                scratchNewCard(collection);
            }
        } catch (Throwable t) {
            Log.error(TAG, "scratchAnimalCard err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 刮开单次获卡响应中待刮的新卡(每日抽卡collect/道具consumeProp/帮抽交换exchange返回体同构):
     * 节点内含animal与collectDetail.cardList[], 仅刮scratchable=true且scratched=false的卡。
     * 旧版账号响应无scratchable字段, optBoolean默认false, 不会发起任何刮卡调用。
     */
    private void scratchNewCard(JSONObject cardData) {
        try {
            if (cardData == null) {
                return;
            }
            JSONObject animal = cardData.optJSONObject("animal");
            JSONObject collectDetail = cardData.optJSONObject("collectDetail");
            JSONArray cardList = collectDetail == null ? null : collectDetail.optJSONArray("cardList");
            if (animal == null || cardList == null) {
                return;
            }
            String animalId = animal.optString("animalId");
            String bookId = animal.optString("bookId");
            for (int i = 0; i < cardList.length(); i++) {
                JSONObject card = cardList.optJSONObject(i);
                if (card == null || !card.optBoolean("scratchable", false) || card.optBoolean("scratched", false)) {
                    continue;
                }
                String cardInstanceId = card.optString("cardInstanceId");
                if (cardInstanceId.isEmpty()) {
                    continue;
                }
                JSONObject res = new JSONObject(AntDodoRpcCall.scratchCard(animalId, bookId, cardInstanceId));
                if (MessageUtil.checkResultCode(TAG, res)) {
                    JSONObject resData = res.optJSONObject("data");
                    int energyGram = resData == null ? 0 : resData.optInt("energyGram");
                    Log.forest("神奇物种🦕刮刮卡" + getAnimalInfo(animal) + "获得" + energyGram + "g能量");
                    //刮卡获得的能量计入统计(收), 与森林收取同口径
                    Statistics.addData(Statistics.DataType.COLLECTED, energyGram);
                    TimeUtil.sleep(500L);
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "scratchNewCard err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void taskList() {
        try {
            java.util.Set<String> delegatedKeys = new java.util.LinkedHashSet<>();
            JSONObject jo = new JSONObject(AntDodoRpcCall.taskList());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            jo = jo.getJSONObject("data");
            JSONArray taskGroupInfoList = jo.optJSONArray("taskGroupInfoList");
            if (taskGroupInfoList == null) {
                return;
            }
            for (int i = 0; i < taskGroupInfoList.length(); i++) {
                JSONObject antDodoTask = taskGroupInfoList.getJSONObject(i);
                String taskGroupName = antDodoTask.getString("taskGroupName");
                JSONArray taskInfoList = antDodoTask.getJSONArray("taskInfoList");
                for (int j = 0; j < taskInfoList.length(); j++) {
                    JSONObject taskInfo = taskInfoList.getJSONObject(j);
                    JSONObject taskBaseInfo = taskInfo.getJSONObject("taskBaseInfo");
                    String taskStatus = taskBaseInfo.getString("taskStatus");
                    if (TaskStatus.RECEIVED.name().equals(taskStatus)) {
                        continue;
                    }
                    JSONObject taskRights = taskInfo.optJSONObject("taskRights");
                    int rightsTimes = taskRights == null ? 0 : taskRights.optInt("rightsTimes", 0);
                    int rightsTimesLimit = taskRights == null ? 1 : taskRights.optInt("rightsTimesLimit", 1);
                    String sceneCode = taskBaseInfo.getString("sceneCode");
                    String taskType = taskBaseInfo.getString("taskType");
                    JSONObject bizInfo = new JSONObject(taskBaseInfo.getString("bizInfo"));
                    String taskTitle = bizInfo.getString("taskTitle");
                    if (TaskStatus.FINISHED.name().equals(taskStatus)) {
                        receiveTaskAward(sceneCode, taskType, taskTitle);
                        //还有剩余档位时继续往下推进，做到一次进入推满
                        if (rightsTimesLimit <= rightsTimes) {
                            continue;
                        }
                    } else if (!TaskStatus.TODO.name().equals(taskStatus)) {
                        continue;
                    }
                    {
                        //链接字段不同接口名字不同：targetUrl / taskJumpUrl / link 逐级回落（兼容空串）
                        String targetUrl = TaskAlternative.firstNonEmpty(bizInfo.optString("targetUrl"),
                                bizInfo.optString("taskJumpUrl"), bizInfo.optString("link"));
                        //有剩余档位时循环推满
                        int timesToDo = TaskAlternative.rightsTimesToDo(rightsTimes, rightsTimesLimit);
                        //游戏类任务剩余档数=taskRequire-taskProgress（如「完成10个居民订单」=5档，每档2单）
                        int taskRemain = Math.max(0, taskBaseInfo.optInt("taskRequire", 0)
                                - taskBaseInfo.optInt("taskProgress", 0));
                        for (int cnt = 0; cnt < timesToDo; cnt++) {
                            if (!finishTask(sceneCode, taskType, taskTitle, targetUrl,
                                    taskBaseInfo.optString("taskMode"),
                                    taskBaseInfo.optString("taskPlayType", taskBaseInfo.optString("taskProdPlayType")),
                                    rightsTimes, rightsTimesLimit, cnt, taskRemain,
                                    bizInfo.optString("taskDesc"), delegatedKeys)) {
                                break;
                            }
                            receiveTaskAward(sceneCode, taskType, taskTitle);
                        }
                    }
                }
            }
            //执行结束后按轮次回查：游戏/第三方跳转任务落账是异步的，已结算的立即补领
            TaskAlternative.pollDelegatedRewards(this::queryTaskInfos,
                    item -> {
                        JSONObject base = item.optJSONObject("taskBaseInfo");
                        return base == null ? "" : base.optString("sceneCode") + "|" + base.optString("taskType");
                    },
                    item -> {
                        JSONObject base = item.optJSONObject("taskBaseInfo");
                        if (base == null) {
                            return false;
                        }
                        String status = base.optString("taskStatus");
                        if ("RECEIVED".equals(status) || "COMPLETED".equals(status)) {
                            return true;
                        }
                        JSONObject taskRights = item.optJSONObject("taskRights");
                        int rightsTimes = taskRights == null ? 0 : taskRights.optInt("rightsTimes", 0);
                        int rightsTimesLimit = taskRights == null ? 1 : taskRights.optInt("rightsTimesLimit", 1);
                        if ("FINISHED".equals(status) || "TO_RECEIVE".equals(status)
                                || rightsTimes >= rightsTimesLimit) {
                            return receiveTaskAward(base.optString("sceneCode"),
                                    base.optString("taskType"), bizTitle(base));
                        }
                        return false;
                    },
                    delegatedKeys, 3, 1500);
        } catch (Throwable t) {
            Log.error(TAG, "taskList err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private JSONArray queryTaskInfos() {
        try {
            JSONObject jo = new JSONObject(AntDodoRpcCall.taskList());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return null;
            }
            JSONObject data = jo.optJSONObject("data");
            JSONArray taskGroupInfoList = data == null ? null : data.optJSONArray("taskGroupInfoList");
            if (taskGroupInfoList == null) {
                return null;
            }
            JSONArray taskInfos = new JSONArray();
            for (int i = 0; i < taskGroupInfoList.length(); i++) {
                JSONArray taskInfoList = taskGroupInfoList.getJSONObject(i).optJSONArray("taskInfoList");
                if (taskInfoList == null) {
                    continue;
                }
                for (int j = 0; j < taskInfoList.length(); j++) {
                    taskInfos.put(taskInfoList.optJSONObject(j));
                }
            }
            return taskInfos;
        } catch (Throwable t) {
            Log.error(TAG, "queryTaskInfos err:");
            Log.printStackTrace(TAG, t);
        }
        return null;
    }

    private static String bizTitle(JSONObject taskBaseInfo) {
        try {
            return new JSONObject(taskBaseInfo.optString("bizInfo")).optString("taskTitle", "");
        } catch (Throwable t) {
            return "";
        }
    }

    private Boolean finishTask(String sceneCode, String taskType, String taskTitle, String targetUrl,
            String taskMode, String taskPlayType, int rightsTimes, int rightsTimesLimit, int progressIndex,
            int taskRemain, String taskDesc, Set<String> delegatedKeys) {
        try {
            //第1步：黑名单任务跳过（游戏/跳转第三方任务由 TaskAlternative 执行一次后跳过）
            if (AntDodoTaskList.getValue().contains(taskTitle)) {
                if (TaskAlternative.handleGameTask(new TaskAlternative.GameTask("AntDodoTaskList",
                        taskTitle, taskDesc, targetUrl, "TODO")
                        .bizKey(taskType)
                        .rights(rightsTimes, rightsTimesLimit)
                        .taskRemain(taskRemain)
                        .taskPlayType(taskPlayType)
                        .taskMode(taskMode)
                        .taskSceneCode(sceneCode)
                        .scene(sceneCode, "af-biodiversity")
                        .version(AntDodoRpcCall.VERSION))) {
                    delegatedKeys.add(sceneCode + "|" + taskType);
                }
                return false;
            }
            JSONObject jo = new JSONObject(AntDodoRpcCall.finishTask(sceneCode, taskType));
            //检查并标记黑名单任务
            MessageUtil.checkResultCodeAndMarkTaskBlackList("AntDodoTaskList", taskTitle, jo);
            // 400000040 不支持rpc调用：该任务需在游戏内完成，已自动拉黑，静默跳过
            if ("400000040".equals(jo.optString("code"))) {
                return false;
            }
            if (MessageUtil.checkSuccess(TAG, jo)) {
                Log.forest("神奇物种🦕完成[" + taskTitle + "]"
                        + TaskAlternative.rightsProgressText(rightsTimes, rightsTimesLimit, progressIndex));
                return true;
            }
        } catch (Throwable t) {
            Log.error(TAG, "finishTask err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private boolean receiveTaskAward(String sceneCode, String taskType, String taskTitle) {
        try {
            JSONObject jo = new JSONObject(AntDodoRpcCall.receiveTaskAward(sceneCode, taskType));
            MessageUtil.checkResultCodeAndMarkTaskBlackList("AntDodoTaskList", taskTitle, jo);
            if (MessageUtil.checkSuccess(TAG, jo)) {
                Log.forest("神奇物种🦕领取[" + taskTitle + "]奖励");
                return true;
            }
        } catch (Throwable t) {
            Log.error(TAG, "receiveTaskAward err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private void propList() {
        try {
            th:
            do {
                JSONObject jo = new JSONObject(AntDodoRpcCall.propList());
                if (!MessageUtil.checkResultCode(TAG, jo)) {
                    break;
                }
                jo = jo.getJSONObject("data");
                JSONArray propList = jo.getJSONArray("propList");
                for (int i = 0; i < propList.length(); i++) {
                    JSONObject prop = propList.getJSONObject(i);
                    String propType = prop.getString("propType");
                    String propGroup = prop.getJSONObject("propConfig").getString("propGroup");
                    JSONArray propIdList = prop.getJSONArray("propIdList");
                    String propId = propIdList.getString(0);
                    // 部分道具服务端不下发 recentExpireTime，缺省视为不过期，避免整轮道具处理中断
                    long recentExpireTime = prop.optLong("recentExpireTime", Long.MAX_VALUE);
                    boolean willExpireSoon = recentExpireTime - TimeUnit.DAYS.toMillis(1) < System.currentTimeMillis();
                    boolean isUseProp = usePropList.getValue().contains(propType);
                    if (!isUseProp && !willExpireSoon) {
                        continue;
                    }
                    if (PropGroup.UNIVERSAL_CARD.name().equals(propGroup)) {
                        if (!usePropUniversalCard(propId, propType)) {
                            continue;
                        }
                    } else {
                        if (PropGroup.COLLECT_ANIMAL.name().equals(propGroup) && !willExpireSoon && useCollectTimingType.getValue() == TimingType.LAST_DAY && !isLastDay()) {
                            continue;
                        }
                        if (!consumeProp(propId, propType)) {
                            continue;
                        }
                    }
                    if (prop.optInt("holdsNum", 1) > 1) {
                        continue th;
                    }
                }
                break;
            } while (true);
        } catch (Throwable th) {
            Log.error(TAG, "propList err:");
            Log.printStackTrace(TAG, th);
        }
    }

    // 图鉴列表分页查询：服务器偶发SYSTEM_ERROR(retryable=true)，逐次退避最多重试3次
    private static String queryBookListWithRetry(int pageSize, int pageStart) {
        String res = AntDodoRpcCall.queryBookList(pageSize, pageStart);
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                JSONObject jo = new JSONObject(res);
                if (!jo.optBoolean("success", false) && jo.optBoolean("retryable", false)) {
                    Log.i(TAG, "图鉴分页查询[" + pageStart + "]系统异常，第" + attempt + "次重试");
                    TimeUtil.sleep(1500L * attempt);
                    res = AntDodoRpcCall.queryBookList(pageSize, pageStart);
                    continue;
                }
            } catch (Throwable ignored) {
            }
            break;
        }
        return res;
    }

    /* 图鉴查询等接口偶发SYSTEM_ERROR(retryable=true)属服务端临时故障，重试无效时本轮静默跳过，不打错误日志 */
    private static boolean isTransientSystemError(JSONObject jo) {
        return jo != null && !jo.optBoolean("success", false)
                && "SYSTEM_ERROR".equals(jo.optString("resultCode"))
                && jo.optBoolean("retryable", false);
    }

    // 使用万能卡
    private Boolean usePropUniversalCard(String propId, String propType) {
        try {
            boolean hasMore;
            int pageStart = 0;
            JSONObject animal = null;
            do {
                JSONObject jo = MessageUtil.newJSONObject(queryBookListWithRetry(9, pageStart));
                // 重试后仍是SYSTEM_ERROR(retryable)属服务端临时故障，本轮静默跳过
                if (isTransientSystemError(jo)) {
                    break;
                }
                if (!MessageUtil.checkResultCode(TAG, jo)) {
                    break;
                }
                jo = jo.getJSONObject("data");
                hasMore = jo.getBoolean("hasMore");
                pageStart += 9;
                JSONArray bookForUserList = jo.getJSONArray("bookForUserList");
                for (int i = 0; i < bookForUserList.length(); i++) {
                    jo = bookForUserList.getJSONObject(i);
                    if (isQueryBookInfo(jo, 0)) {
                        JSONObject animalBookResult = jo.getJSONObject("animalBookResult");
                        String bookId = animalBookResult.getString("bookId");
                        animal = queryUniversalAnimal(bookId, animal);
                    }
                }
            } while (hasMore);
            if (animal != null && consumeProp(propId, propType, animal.getString("animalId"))) {
                return true;
            }
        } catch (Throwable t) {
            Log.error(TAG, "usePropUniversalCard err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private Boolean isQueryBookInfo(JSONObject bookForUser, int type) {
        int statusType = type == 0 ? useUniversalCardBookStatusType.getValue() : giftToFriendBookStatusType.getValue();
        String bookStatus = bookForUser.optString("bookStatus");
        if (!BookStatus.valueOf(bookStatus).match(BookStatusType.types[statusType])) {
            return false;
        }

        int bookCollectedStatusType = type == 0 ? useUniversalCardBookCollectedStatusType.getValue() : giftToFriendBookCollectedStatusType.getValue();
        String bookCollectedStatus = bookForUser.optString("bookCollectedStatus");
        if (!BookCollectedStatus.valueOf(bookCollectedStatus).match(BookCollectedStatusType.types[bookCollectedStatusType])) {
            return false;
        }

        int medalGenerationStatusType = type == 0 ? useUniversalCardMedalGenerationStatusType.getValue() : giftToFriendMedalGenerationStatusType.getValue();
        String medalGenerationStatus = bookForUser.optString("medalGenerationStatus");
        return MedalGenerationStatus.valueOf(medalGenerationStatus).match(MedalGenerationStatusType.types[medalGenerationStatusType]);
    }

    private JSONObject queryUniversalAnimal(String bookId, JSONObject animal) {
        try {
            JSONObject jo = new JSONObject(AntDodoRpcCall.queryBookInfo(bookId));
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return animal;
            }
            // data: animalBookResult{}
            // data: animalForUserList[]
            JSONArray animalForUserList = jo.getJSONObject("data").getJSONArray("animalForUserList");
            for (int i = 0; i < animalForUserList.length(); i++) {
                jo = animalForUserList.getJSONObject(i);
                int star = jo.getInt("star");
                if (star < FantasticLevelType.stars[useUniversalCardFantasticLevelType.getValue()]) {
                    break;
                }
                JSONObject collectDetail = jo.getJSONObject("collectDetail");
                int count = collectDetail.optInt("count", 1 << 30);
                boolean hasCollected = collectDetail.optBoolean("hasCollected", false);
                //hasCollected=true(曾经获取);hasCollected=false(未获取)
                boolean isbetteranimal = false;
                //animal为空直接选该animal
                if (animal == null) {
                    isbetteranimal = true;
                }
                //开启优先搜集“未获取”
                else if (useUniversalCardBookCollectedhasCollected.getValue()) {
                    // 规则1: 如果之前的最优是“已收集”，而当前是“未收集”，则当前更好
                    if (animal.optBoolean("hasCollected", true) && !hasCollected) {
                        isbetteranimal = true;
                    }
                    // 规则2: 如果两者状态相同（都已收集或都未收集），则比较数量和星级
                    if (animal.optBoolean("hasCollected", true) == hasCollected) {
                        if (count < animal.getInt("count") || (count == animal.getInt("count") && star > animal.getInt("star"))) {
                            isbetteranimal = true;
                        }
                    }
                }
                //对比搜集数量和星级，优先选数量少的，数量相同选星级高的
                else {
                    if (count < animal.getInt("count") || (count == animal.getInt("count") && star > animal.getInt("star"))) {
                        isbetteranimal = true;
                    }
                }
                if (isbetteranimal) {
                    animal = jo.getJSONObject("animal");
                    animal.put("star", star);
                    animal.put("count", count);
                    animal.put("hasCollected", hasCollected);
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "queryUniversalAnimal err:");
            Log.printStackTrace(TAG, t);
        }
        return animal;
    }

    private Boolean consumeProp(String propId, String propType) {
        try {
            JSONObject jo = new JSONObject(AntDodoRpcCall.consumeProp(propId, propType));
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return false;
            }

            jo = jo.getJSONObject("data");
            String propName = jo.getJSONObject("propConfig").getString("propName");

            JSONObject useResult = jo.getJSONObject("useResult");
            JSONObject animal = useResult.optJSONObject("animal");
            Log.forest("使用道具🎭[" + propName + "]" + getAnimalInfo(animal));
            if (scratchCard.getValue()) {
                scratchNewCard(useResult);
            }
            checkAnimalAndGiftToFriend(animal, useResult.optJSONObject("collectDetail"));
            return true;
        } catch (Throwable t) {
            Log.error(TAG, "consumeProp err:");
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private Boolean consumeProp(String propId, String propType, String animalId) {
        try {
            JSONObject jo = new JSONObject(AntDodoRpcCall.consumeProp(propId, propType, animalId));
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return false;
            }
            jo = jo.getJSONObject("data");
            String propName = jo.getJSONObject("propConfig").getString("propName");
            JSONObject useResult = jo.getJSONObject("useResult");
            JSONObject animal = useResult.optJSONObject("animal");
            Log.forest("使用道具🎭[" + propName + "]" + getAnimalInfo(animal));
            if (scratchCard.getValue()) {
                scratchNewCard(useResult);
            }
            checkAnimalAndGiftToFriend(animal, useResult.optJSONObject("collectDetail"));
            return true;
        } catch (Throwable th) {
            Log.error(TAG, "consumeProp err:");
            Log.printStackTrace(TAG, th);
        }
        return false;
    }

    private void collectToFriend() {
        try {
            JSONObject jo = new JSONObject(AntDodoRpcCall.queryFriend());
            if (MessageUtil.checkResultCode(TAG, jo)) {
                int count = 0;
                JSONArray limitList = jo.getJSONObject("data").getJSONObject("extend").getJSONArray("limit");
                for (int i = 0; i < limitList.length(); i++) {
                    JSONObject limit = limitList.getJSONObject(i);
                    if (limit.getString("actionCode").equals("COLLECT_TO_FRIEND")) {
                        if (limit.getLong("startTime") > System.currentTimeMillis()) {
                            return;
                        }
                        count = limit.getInt("leftLimit");
                        break;
                    }

                }
                JSONArray friendList = jo.getJSONObject("data").getJSONArray("friends");
                for (int i = 0; i < friendList.length() && count > 0; i++) {
                    JSONObject friend = friendList.getJSONObject(i);
                    if (friend.getBoolean("dailyCollect")) {
                        continue;
                    }
                    String useId = friend.getString("userId");
                    boolean isCollectToFriend = collectToFriendList.getValue().contains(useId);
                    if (collectToFriendType.getValue() != CollectToFriendType.COLLECT) {
                        isCollectToFriend = !isCollectToFriend;
                    }
                    if (!isCollectToFriend) {
                        continue;
                    }
                    jo = new JSONObject(AntDodoRpcCall.collect(useId));
                    if (MessageUtil.checkResultCode(TAG, jo)) {
                        String userName = UserIdMap.getMaskName(useId);
                        JSONObject animal = jo.getJSONObject("data").optJSONObject("animal");
                        JSONObject collectDetail = jo.getJSONObject("data").optJSONObject("collectDetail");
                        if (useMaxExchangeFriendCard.getValue()) {
                            String animalId = animal.optString("animalId");
                            String nameHave = animal.optString("name");
                            String cardInstanceId = collectDetail.optString("cardInstanceId");
                            JSONObject joQueryMyCollection = new JSONObject(AntDodoRpcCall.queryMyCollection(animalId));
                            if (MessageUtil.checkResultCode(TAG, joQueryMyCollection)) {
                                JSONArray animalCollectionInfoList = joQueryMyCollection.getJSONObject("data").optJSONArray("animalCollectionInfoList");
                                JSONObject animalCollectionInfo = animalCollectionInfoList.getJSONObject(0);
                                String animalIdChoose = animalCollectionInfo.optJSONObject("animal").optString("animalId");
                                String ecosystemChoose = animalCollectionInfo.optJSONObject("animal").optString("ecosystem");
                                String nameChoose = animalCollectionInfo.optJSONObject("animal").optString("name");
                                String fantasticLevelChoose = animalCollectionInfo.optJSONObject("animal").optString("fantasticLevel");
                                int animalIdChoosCcount = animalCollectionInfo.optJSONObject("collectDetail").optInt("count");
                                if (animalIdChoosCcount > 0) {
                                    JSONObject joExchange = new JSONObject(AntDodoRpcCall.exchange(animalIdChoose, animalId, cardInstanceId, useId));
                                    if (MessageUtil.checkResultCode(TAG, joExchange)) {
                                        JSONObject exchangeData = joExchange.optJSONObject("data");
                                        JSONObject collectDetailHave = exchangeData == null ? null : exchangeData.optJSONObject("collectDetail");
                                        int countHave = collectDetailHave == null ? 0 : collectDetailHave.optInt("count");
                                        Log.forest("帮抽卡换🦕用[" + ecosystemChoose + "]" + nameChoose + "(" + animalIdChoosCcount + ")[" + FantasticLevel.valueOf(fantasticLevelChoose).nickName() + "]与[" + userName + "]交换#获得[" + nameHave + "](" + countHave + ")");
                                        if (scratchCard.getValue()) {
                                            scratchNewCard(exchangeData);
                                        }
                                    }
                                }
                            }
                        } else {
                            Log.forest("帮抽卡片🦕[" + userName + "]" + getAnimalInfo(animal));
                        }
                        count--;
                    }
                }
            }
        } catch (Throwable t) {
            Log.error(TAG, "collectHelpFriend err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void generateBookMedal() {
        // 图鉴合成状态 合成 可以合成 不能合成
        // medalGenerationStatus: GENERATED CAN_GENERATE CAN_NOT_GENERATE

        // 卡片收集情况 完成 未完成
        // bookCollectedStatus: COMPLETED NOT_COMPLETED

        // 卡片收集进度
        // collectProgress 10/10 2/10
        try {
            boolean hasMore;
            int pageStart = 0;
            do {
                JSONObject jo = MessageUtil.newJSONObject(queryBookListWithRetry(9, pageStart));
                // 重试后仍是SYSTEM_ERROR(retryable)属服务端临时故障，本轮静默跳过
                if (isTransientSystemError(jo)) {
                    break;
                }
                if (!MessageUtil.checkResultCode(TAG, jo)) {
                    break;
                }
                jo = jo.getJSONObject("data");
                hasMore = jo.getBoolean("hasMore");
                pageStart += 9;
                JSONArray bookForUserList = jo.getJSONArray("bookForUserList");
                for (int i = 0; i < bookForUserList.length(); i++) {
                    jo = bookForUserList.getJSONObject(i);
                    MedalGenerationStatus medalGenerationStatus = MedalGenerationStatus.valueOf(jo.optString("medalGenerationStatus"));
                    if (medalGenerationStatus == MedalGenerationStatus.CAN_GENERATE) {
                        if (bookMedalOptions.getValue().contains("generateBookMedal")) {
                            JSONObject animalBookResult = jo.getJSONObject("animalBookResult");
                            String bookId = animalBookResult.getString("bookId");
                            String ecosystem = animalBookResult.getString("ecosystem");
                            jo = new JSONObject(AntDodoRpcCall.generateBookMedal(bookId));
                            if (!MessageUtil.checkResultCode(TAG, jo)) {
                                break;
                            }
                            Log.forest("神奇物种🦕合成勋章[" + ecosystem + "]");
                        }
                    } else if (medalGenerationStatus == MedalGenerationStatus.CAN_NOT_GENERATE) {
                        if (bookMedalOptions.getValue().contains("collectHistoryAnimal") && Objects.equals("END", jo.optString("bookStatus")) && usePropList.getValue().contains("COLLECT_HISTORY_ANIMAL_7_DAYS") && useProp.getValue()) {
                        }
                    }
                }
            } while (hasMore);
        } catch (Throwable t) {
            Log.error(TAG, "generateBookMedal err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private static String getAnimalInfo(JSONObject animal) {
        if (animal == null) {
            return "";
        }
        String ecosystem = animal.optString("ecosystem", "未知专辑");
        String name = animal.optString("name", "未知动物");
        String fantasticLevel = animal.optString("fantasticLevel", "Unknown");
        return "#[" + ecosystem + "]" + name + "[" + FantasticLevel.valueOf(fantasticLevel).nickName() + "]";
    }

    private void checkAnimalAndGiftToFriend(JSONObject animal, JSONObject collectDetail) {
        if (animal == null || !giftToFriend.getValue() || useCollectTimingType.getValue() != TimingType.LAST_DAY) {
            return;
        }
        String targetUserId = getGiftToFriendTargetUserId();
        if (targetUserId == null) {
            return;
        }
        try {
            if (!FantasticLevel.MAGIC.name().equals(animal.getString("fantasticLevel"))) {
                return;
            }
            if (countSpecialCard(collectDetail) > 0) {
                Log.record("赠送卡片🦕[" + UserIdMap.getMaskName(targetUserId) + "]" + getAnimalInfo(animal) + "为特典卡，跳过赠送");
                return;
            }
            String bookId = animal.getString("bookId");
            JSONObject jo = new JSONObject(AntDodoRpcCall.homePage());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            jo = jo.getJSONObject("data").getJSONObject("animalBook");
            if (!bookId.equals(jo.getString("bookId"))) {
                return;
            }
            giftToFriend(animal, targetUserId);
        } catch (Throwable t) {
            Log.error(TAG, "checkAnimalAndGiftToFriend err:");
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 统计收集详情中特典卡(quality=SPECIAL)数量，旧版响应无cardList字段时返回0
     */
    private static int countSpecialCard(JSONObject collectDetail) {
        if (collectDetail == null) {
            return 0;
        }
        JSONArray cardList = collectDetail.optJSONArray("cardList");
        if (cardList == null) {
            return 0;
        }
        int specialCount = 0;
        for (int i = 0; i < cardList.length(); i++) {
            JSONObject card = cardList.optJSONObject(i);
            if (card != null && "SPECIAL".equals(card.optString("quality"))) {
                specialCount++;
            }
        }
        return specialCount;
    }

    private String getGiftToFriendTargetUserId() {
        Set<String> set = giftToFriendList.getValue();
        if (set.isEmpty()) {
            return null;
        }
        for (String userId : set) {
            if (UserIdMap.getCurrentUid() == null || Objects.equals(UserIdMap.getCurrentUid(), userId)) {
                continue;
            }
            return userId;
        }
        return null;
    }

    private void giftToFriend() {
        String targetUserId = getGiftToFriendTargetUserId();
        if (targetUserId == null) {
            return;
        }
        giftToFriend(targetUserId);
    }

    private void giftToFriend(String targetUserId) {
        try {
            boolean hasMore;
            int pageStart = 0;
            do {
                JSONObject jo = MessageUtil.newJSONObject(queryBookListWithRetry(9, pageStart));
                // 重试后仍是SYSTEM_ERROR(retryable)属服务端临时故障，本轮静默跳过
                if (isTransientSystemError(jo)) {
                    break;
                }
                if (!MessageUtil.checkResultCode(TAG, jo)) {
                    break;
                }
                jo = jo.getJSONObject("data");
                hasMore = jo.getBoolean("hasMore");
                pageStart += 9;
                JSONArray bookForUserList = jo.getJSONArray("bookForUserList");
                for (int i = 0; i < bookForUserList.length(); i++) {
                    jo = bookForUserList.getJSONObject(i);
                    String collectProgress = jo.getString("collectProgress");
                    if (collectProgress.startsWith("0/") || !isQueryBookInfo(jo, 1)) {
                        continue;
                    }
                    String bookId = jo.getJSONObject("animalBookResult").getString("bookId");
                    giftToFriend(bookId, targetUserId);
                }
            } while (hasMore);
        } catch (Throwable t) {
            Log.error(TAG, "giftToFriend err:");
            Log.printStackTrace(TAG, t);
        }
    }

    private void giftToFriend(String bookId, String targetUserId) {
        try {
            JSONObject jo = new JSONObject(AntDodoRpcCall.queryBookInfo(bookId));
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }
            JSONArray animalForUserList = jo.getJSONObject("data").optJSONArray("animalForUserList");
            if (animalForUserList == null) {
                return;
            }
            int star = FantasticLevelType.stars[giftToFriendFantasticLevelType.getValue()];
            for (int i = 0; i < animalForUserList.length(); i++) {
                JSONObject animalForUser = animalForUserList.getJSONObject(i);
                if (animalForUser.optInt("star") < star) {
                    continue;
                }
                JSONObject collectDetail = animalForUser.getJSONObject("collectDetail");
                int count = collectDetail.optInt("count");
                if (count <= 0) {
                    continue;
                }
                JSONObject animal = animalForUser.getJSONObject("animal");
                int specialCount = countSpecialCard(collectDetail);
                if (specialCount > 0) {
                    Log.record("赠送卡片🦕[" + UserIdMap.getMaskName(targetUserId) + "]" + getAnimalInfo(animal) + "为特典卡，跳过赠送");
                    count = Math.max(0, count - specialCount);
                }
                for (int j = 0; j < count; j++) {
                    if (!giftToFriend(animal, targetUserId)) {
                        return;
                    }
                    TimeUtil.sleep(500L);
                }
            }
        } catch (Throwable th) {
            Log.error(TAG, "giftToFriend err:");
            Log.printStackTrace(TAG, th);
        }
    }

    private Boolean giftToFriend(JSONObject animal, String targetUserId) {
        try {
            String animalId = animal.getString("animalId");
            if (targetUserId.equals(UserIdMap.getCurrentUid())) {
                return false;
            }
            ;
            JSONObject jo = new JSONObject(AntDodoRpcCall.social(animalId, targetUserId));
            if (MessageUtil.checkResultCode(TAG, jo)) {
                Log.forest("赠送卡片🦕[" + UserIdMap.getMaskName(targetUserId) + "]" + getAnimalInfo(animal));
                return true;
            }
        } catch (Throwable th) {
            Log.error(TAG, "giftToFriend err:");
            Log.printStackTrace(TAG, th);
        }
        return false;
    }

    public enum PropGroup {
        COLLECT_ANIMAL, COLLECT_HISTORY_ANIMAL, ADD_COLLECT_TO_FRIEND_LIMIT, UNIVERSAL_CARD;

        public final String[] nickNames = {"抽卡道具", "历史图鉴随机卡道具", "抽好友卡道具", "万能卡道具"};

        public String nickName() {
            return nickNames[ordinal()];
        }
    }

    public enum BookStatus {
        NOT_START, DOING, END;

        public final String[] nickNames = {"未开启", "进行中", "已结束"};

        public String nickName() {
            return nickNames[ordinal()];
        }

        public Boolean match(String status) {
            if (name().equals(NOT_START.name())) {
                return false;
            }
            return name().equals(status) || "ALL".equals(status);
        }
    }

    public enum BookCollectedStatus {
        NOT_COMPLETED, COMPLETED;

        public Boolean match(String status) {
            return name().equals(status) || "ALL".equals(status);
        }
    }

    public enum MedalGenerationStatus {
        CAN_NOT_GENERATE, CAN_GENERATE, GENERATED;

        public final String[] nickNames = {"收集中", "已集齐", "已合成"};

        public String nickName() {
            return nickNames[ordinal()];
        }

        public Boolean match(String status) {
            return name().equals(status) || "ALL".equals(status);
        }
    }

    public enum FantasticLevel {
        COMMON, RARE, MAGIC;

        public final String[] nickNames = {"普通", "稀有", "神奇"};

        public String nickName() {
            return nickNames[ordinal()];
        }
    }

    public interface TimingType {
        int EVERY_DAY = 0;
        int LAST_DAY = 1;

        String[] nickNames = {"每天使用", "专辑最后一天"};
    }

    public interface CollectToFriendType {

        int NONE = 0;
        int COLLECT = 1;
        int NOT_COLLECT = 2;

        String[] nickNames = {"不帮抽", "帮抽已选好友", "帮抽未选好友"};

    }

    public interface BookStatusType {
        int ALL = 0;
        int END = 1;
        int DOING = 2;

        String[] nickNames = {"全部图鉴", "往期图鉴", "本期图鉴"};
        String[] types = {"ALL", "END", "DOING"};
    }

    public interface BookCollectedStatusType {
        int ALL = 0;
        int NOT_COMPLETED = 1;
        int COMPLETED = 2;

        String[] nickNames = {"全部状态", "未完成收集", "已完成收集"};
        String[] types = {"ALL", "NOT_COMPLETED", "COMPLETED"};
    }

    public interface MedalGenerationStatusType {
        int ALL = 0;
        int CAN_NOT_GENERATE = 1;
        int CAN_GENERATE = 2;
        int GENERATED = 3;

        String[] nickNames = {"全部类型", "未能合成", "可以合成", "已经合成"};
        String[] types = {"ALL", "CAN_NOT_GENERATE", "CAN_GENERATE", "GENERATED"};
    }

    public interface FantasticLevelType {
        int COMMON = 0;
        int RARE = 1;
        int MAGIC = 2;

        String[] nickNames = {"普通", "稀有", "神奇"};
        int[] stars = {1, 2, 3};
    }
}
