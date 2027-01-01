package io.github.Dragon813.sesame.model.task.antMember;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.data.ModelFields;
import io.github.Dragon813.sesame.data.modelFieldExt.BooleanModelField;
import io.github.Dragon813.sesame.entity.UserEntity;
import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.model.task.antForest.AntForestRpcCall;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.TimeUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

/**
 * 鲸探祈福自动任务（会员模块子功能）。
 *
 * <p>四部分（均基于 antfans 抓包数据分析得出）：
 * <ol>
 *   <li><b>祈福任务</b>（开关 {@code jingTanBlessingTask}）：签到 + 任务列表 getInteractiveTasks
 *       分类处理（购买/授权/礼赠类默认不做；TRIGGER/JUMP 后台打开链接后 userTriggerTask；
 *       METHOD_CALL 按抓包分种类；可领奖状态领取奖励）+ 玩藏品/收气泡/好友交互/挂签。
 *       原 7 个子开关已合并到本开关统一处理。</li>
 *   <li><b>放生池</b>（开关 {@code jingTanBlessingPond}）：对自己的池塘喂鱼（blessFeedFish，
 *       按 feedFishInfo 的 commonFedNum/commonFeedLimit、farmFedNum/farmFeedLimit 与
 *       feedFishDetailDTOList 的 COMMON_FEED_FISH / FEED_FISH 剩余次数循环，每次善念+10）与放生
 *       （blessFreeFish，freeNum &lt; freeNumLimit 且未 bFull 时执行）。</li>
 *   <li><b>去拜访好友</b>（开关 {@code jingTanBlessingVisitFriend}）：好友榜分页取全部
 *       bBlessUser&amp;&amp;bBlessV2User&amp;&amp;!hasInteract 的好友（“去拜访”状态，日志显示昵称），
 *       逐个查 queryGuestInteractScene 与 queryGuestCottageOutside.pondInfo.interactionRule，完成
 *       「清扫」（blessGuestCottageClean，canClean 时每好友固定扫 5 次，不看操作返回的 goodwillIncr，
 *       仅 758743 当日上限停止后续好友）、
 *       「点水面」（blessGuestPlayArtifact，所有去拜访好友都点 playTimes=finishPlayTime=9 次，
 *       bSendMessage=false；抓包证明 playLeftNum=0 时服务端仍返回 10000 但善念+0，好友标记已祈福）、
 *       喂鱼（blessGuestFeedFish：canFeedFish &amp;&amp; feedFishLeftNum&gt;0 时，nftId 取
 *       pondInfo.friendGrowInfo.nftId，interactType=COMMON_FEED_FISH，善念+3）；
 *       跳过已祈福、邀请开通、送祝福等会发消息的动作。</li>
 *   <li><b>静心室</b>（开关 {@code jingTanBlessingMeditation}）：queryCottageRoom 取
 *       cottageMediationRoom.artifactList 法器（MUYU 敲一敲 / ROSARY 盘一盘），按
 *       queryBlessArtifactInfo.interactionRule 的 curGoodwill/goodwillLimit/curTimes/goodWillTimes
 *       计算到下一奖励档的次数后按 H5 抓包调 blessPlayArtifact(type=HEARTBEAT, playTimes=差值,
 *       goodwillScore=1) 得善念，再用 type=END_UP, playTimes=0 收尾（敲木鱼/转念珠尚未完成，暂未启用）；
 *       另完成静心室冥想（2027-01-01 抓包）：fetchMeditationConfigList 取服务端返回的第一个 →
 *       startMeditation 取 meditationRecord{initHash,recordId} → 等待时长后
 *       completedMeditation(recordId,trackTime,finalHash=sha256(initHash+recordId+trackTime))
 *       每日每账号完成一次（善念+10），同时推进任务「进入小筑参与冥想」。</li>
 *   <li><b>藏宝阁(聚宝阁)</b>（开关 {@code jingTanBlessingTreasure}）：queryCottageRoom 取
 *       cottageTreasureRoom.treasureShelves[].shelfSlots[] 中 unclaimedGoodwill&gt;0 的供位，
 *       组成 claimSlotList 调 batchClaimSlotsGoodWill 收善念（不需要 jsonUa）。</li>
 *   <li><b>中堂(烧香)</b>（开关 {@code jingTanBlessingIncense}）：queryCottageRoom 取
 *       cottageCenter.hasBurnIncense 与烧香时段，调 blessBurnIncense 烧香（善念+3）。</li>
 * </ol>
 *
 * <p>写操作（喂鱼/玩藏品/好友互动/触发任务/领奖等）依赖 {@code jsonUa} 动态行为指纹（H5 UA SDK 混淆脚本生成），
 * 纯 Java 无法离线生成：优先用 MiniProgramCaptureHook 捕获 H5 请求里的 jsonUa（24 小时内有效），
 * 没有捕获到时由 JingTanBlessingRpcCall 的隐藏 WebView 加载 rds.alipay.com 的 UA SDK 脚本读取
 * window.json_ua.toString() 生成并缓存（24 小时内有效）；都失败时写操作会被服务端 758304 拒绝。
 * 收集气泡 {@code collectGoodwillBubble}、好友喂鱼 {@code blessGuestFeedFish}、领奖 {@code getTaskReward}
 * 抓包实测不需要 jsonUa。
 * 不做当天标记限流：每轮检测任务列表/签到状态，有任务就完成，没有就跳过。
 *
 * <p>抓包分析：{@code D:\code\XrCaptureTest\jingtang\鲸探祈福抓包分析_2026-12-27.md}
 */
public class JingTanBlessing {

    private static final String TAG = "JingTanBlessing";

    // 祈福任务 / 静心室不做当天标记限流：每轮都检测任务列表，有任务就做，没有就跳过

    /** 「我的家园」数据就绪检测：手动点“我的家园”约需 6 秒加载完数据，这里轮询探测最多等 15 秒。 */
    private static final long HOME_READY_TIMEOUT_MS = 15000L;
    private static final long HOME_READY_INTERVAL_MS = 1000L;

    /**
     * 去拜访好友：点水面次数从 queryGuestCottageOutside 的 pondInfo.interactionRule.finishPlayTime 读取
     * （抓包值 9），下面仅作字段缺失时的兜底默认值；点水面耗时按 9 次≈5714ms 折算（每次约 635ms）。
     */
    private static final int DEFAULT_VISIT_PLAY_TIMES = 9;
    private static final int VISIT_PLAY_MS_PER_TIME = 635;
    /**
     * 单个好友小屋清扫提交次数：界面点 5 次由 H5 本地累计后只提交 1 次
     * blessGuestCottageClean（2026-12-27/12-29 抓包均只有 1 次请求，入参无次数字段，
     * 响应 goodwillIncr=1、recordId，随后好友立即变为已祈福/hasInteract=true）。
     * 因此按实际网络行为固定提交 1 次，避免多刷善念/触发上限。
     */
    private static final int VISIT_CLEAN_TIMES = 1;
    /**
     * 点水面 blessGuestPlayArtifact 自动提交开关：
     * 仅当用户已打开鲸探祈福 H5 页面（保留在后台）时，借用该真实页面 my.request + 真实 jsonUa 提交，
     * 与手动操作链路完全一致；未检测到真实页面时不拉起页面、不回落隐藏 WebView、不发请求，避免 758304 风控。
     */
    private static final boolean ENABLE_GUEST_PLAY_SUBMIT = false;
    /** 自己家园点水面（玩藏品 blessPlayArtifact）自动提交开关：已取消执行跳过。 */
    private static final boolean ENABLE_SELF_PLAY_ARTIFACT = false;
    /** 好友榜每页条数（对齐 H5 pageSize=10）与最大翻页数，防止异常 hasNext 死循环。 */
    private static final int FRIEND_RANK_PAGE_SIZE = 10;
    private static final int FRIEND_RANK_MAX_PAGES = 20;

    /**
     * 静心室法器（queryCottageRoom.cottageMediationRoom.artifactList）：实际次数按
     * queryBlessArtifactInfo 的 interactionRule.goodWillTimes 奖励档与 curTimes 计算到下一档的差值；
     * 下面仅在响应缺少 goodWillTimes 时兜底（抓包：敲木鱼 45 次档、转念珠 1 次档）。
     */
    private static final int DEFAULT_MEDITATION_MUYU_PLAY_TIMES = 45;
    private static final int DEFAULT_MEDITATION_ROSARY_PLAY_TIMES = 1;

    /** 静心室冥想每日一次标记：SharedPreferences 键前缀（后接支付宝账号 uid），值为 yyyy-MM-dd。 */
    private static final String MEDITATION_DONE_PREFIX = "jingtan_meditation_done_";
    /** 冥想等待时长余量（毫秒）：确保 completedMeditation 的 trackTime - startTime 覆盖音频时长。 */
    private static final long MEDITATION_WAIT_BUFFER_MS = 2000L;
    /** 参与静心室冥想的最低善念门槛：善念未满 1000 的账号无法冥想（服务端触发任务返回 31814）。 */
    private static final int MEDITATION_MIN_GOODWILL = 1000;
    /** 藏宝阁 1 号柜供位数量：藏宝阁界面共 5 个供位（slotIndex 1~5）。 */
    private static final int TREASURE_SHELF_SLOT_MAX = 5;
    

    /**
     * getTaskReward 对已领奖任务也会返回 bizStatusCode=10000（rewardStatus=HAS_RECEIVED + 旧的 receiveTime），
     * 只有 rewardList[].receiveTime 落在当前时间附近才视为本轮真正领到了奖励。
     */
    private static final long REWARD_FRESH_WINDOW_MS = 120000L;

    /** 本轮探测到的池塘 nftId（queryCottageOutside 返回的 growInfo.nftId）。 */
    private volatile String pondNftId = "";
    /** 本轮主页查询到的总善念（-1 表示未取到），用于判断是否满足静心室冥想 1000 善念门槛。 */
    private volatile int mainTotalGoodwill = -1;

    /** 已确认领过奖的 taskId 缓存（按天清理，避免每轮对同一批 COMPLETED 任务重复调 getTaskReward）。 */
    private final Set<String> claimedTaskIds = new HashSet<>();
    private volatile String claimedTaskDay = "";

    /** 支付宝好友 uid → 昵称（取自 UserIdMap.UserEntity.showName），用于好友日志显示昵称而不是 uid。 */
    private final Map<String, String> alipayNickNames = new HashMap<>();
    /** 支付宝好友 uid → 头像（取自 UserIdMap.UserEntity.headImageUrl），提交客态接口时动态带 alipayAvatar。 */
    private final Map<String, String> alipayAvatars = new HashMap<>();

    /** 好友榜里的可拜访好友：鲸探 uid、支付宝 uid、昵称、头像（好友榜不返回昵称/头像，从 UserIdMap 或客态家园 userInfo 补）。 */
    private static class VisitFriend {
        final String uid;
        final String alipayUid;
        String name;
        String avatar;

        VisitFriend(String uid, String alipayUid, String name, String avatar) {
            this.uid = uid;
            this.alipayUid = alipayUid;
            this.name = name == null ? "" : name;
            this.avatar = avatar == null ? "" : avatar;
        }

        String display() {
            return name.isEmpty() ? uid : name;
        }
    }

    private final BooleanModelField enabled;

    // 祈福任务 / 放生池 / 去拜访好友 / 静心室 / 藏宝阁(聚宝阁) / 中堂(烧香)开关
    private final BooleanModelField doBlessTask;
    private final BooleanModelField doPond;
    private final BooleanModelField doVisitFriend;
    private final BooleanModelField doMeditation;
    private final BooleanModelField doTreasure;
    private final BooleanModelField doIncense;

    public JingTanBlessing() {
        enabled = new BooleanModelField("jingTanBlessing", "鲸探祈福", false);
        doBlessTask = new BooleanModelField("jingTanBlessingTask", "鲸探祈福 | 祈福任务(签到/任务列表/收气泡/好友交互)", false);
        doPond = new BooleanModelField("jingTanBlessingPond", "鲸探祈福 | 放生池(喂鱼)", false);
        doVisitFriend = new BooleanModelField("jingTanBlessingVisitFriend", "鲸探祈福 | 去拜访好友(清扫)", false);
        doMeditation = new BooleanModelField("jingTanBlessingMeditation", "鲸探祈福 | 静心室(敲木鱼、转念珠、冥想)", false);
        doTreasure = new BooleanModelField("jingTanBlessingTreasure", "鲸探祈福 | 藏宝阁(聚宝阁收善念)", false);
        doIncense = new BooleanModelField("jingTanBlessingIncense", "鲸探祈福 | 中堂(烧香)", false);
    }

    /** 把配置项挂到会员模块配置页（由 AntMember 在「赚工分」之前调用，保证开关显示在其上方）。 */
    public void addFields(ModelFields modelFields) {
        modelFields.addField(enabled);
        modelFields.addField(doBlessTask);
        modelFields.addField(doPond);
        modelFields.addField(doVisitFriend);
        modelFields.addField(doMeditation);
        modelFields.addField(doTreasure);
        modelFields.addField(doIncense);
    }

    public BooleanModelField getEnabledField() {
        return enabled;
    }

    /** 鲸探祈福入口，由会员模块在「鲸探祈福」开关开启时调用。 */
    public void run() {
        try {
            if (Boolean.TRUE.equals(enabled.getValue())) {
                runBlessingActivities();
            }
        } catch (Throwable t) {
            Log.error(TAG, "run blessing err:");
            Log.printStackTrace(TAG, t);
        }
    }

    // ==================== 鲸探祈福活动本体编排 ====================

    private void runBlessingActivities() {
        // 先查主页：验证调用通道 + 拿 uid/状态。失败则通道未就绪，整体跳过。
        String mainResp = JingTanBlessingRpcCall.queryBlessMainPage();
        if (mainResp == null || mainResp.isEmpty()) {
            Log.record("鲸探祈福🎏主页查询无响应（antfans 调用通道未就绪或网络异常），活动本体本轮跳过");
            return;
        }
        JSONObject main;
        try {
            main = new JSONObject(mainResp);
        } catch (Throwable t) {
            Log.record("鲸探祈福🎏主页响应解析失败");
            return;
        }
        if (!isBizSuccess(main)) {
            Log.record("鲸探祈福🎏主页查询失败: " + main.optString("bizStatusMessage", mainResp));
            return;
        }
        // 未登录时主页接口同样返回 bizStatusCode=10000，但 hasLogin=false、totalGoodwill=0，必须校验 hasLogin。
        if (!main.optBoolean("hasLogin", false)) {
            Log.record("鲸探祈福🎏未登录（hasLogin=false），尝试重新授权登录");
            if (JingTanBlessingRpcCall.reloginJingTan()) {
                String retryResp = JingTanBlessingRpcCall.queryBlessMainPage();
                JSONObject retryMain = parseObj(retryResp);
                if (isBizSuccess(retryMain) && retryMain.optBoolean("hasLogin", false)) {
                    main = retryMain;
                    mainResp = retryResp;
                    Log.other("鲸探祈福🎏重新授权登录成功");
                }
            }
            if (!main.optBoolean("hasLogin", false)) {
                Log.record("鲸探祈福🎏未登录（hasLogin=false），登录授权未成功，本轮跳过");
                return;
            }
        }
        mainTotalGoodwill = main.optInt("totalGoodwill", -1);
        Log.record("鲸探祈福🎏通道就绪，总善念=" + mainTotalGoodwill);

        // 新号首次进入需先选守护兽（NPC），否则家园新用户引导与后续状态不完整。
        ensureNpcChosen();

        // 「我的家园」数据加载检测：手动点“我的家园”要 6 秒左右数据才加载完，
        // 轮询 queryCottageOutside 直到拿到池塘 nftId，再执行依赖家园数据的任务。
        pondNftId = waitHomeReadyNftId();

        // 支付宝好友列表授权：queryCottageOutsideAsync.alipayFriendAuth=false 时自动补授权，
        // 否则好友榜/去拜访拿不到完整支付宝好友。
        ensureAlipayFriendAuth();

        // 不用 Status 当天标记限流：祈福任务每轮查任务列表/签到状态，有任务就完成，没有就跳过。
        if (Boolean.TRUE.equals(doBlessTask.getValue())) {
            try {
                doBlessTask();
            } catch (Throwable t) {
                Log.error(TAG, "doBlessTask err:");
                Log.printStackTrace(TAG, t);
            }
        }
        if (Boolean.TRUE.equals(doPond.getValue())) {
            try {
                doPond();
            } catch (Throwable t) {
                Log.error(TAG, "doPond err:");
                Log.printStackTrace(TAG, t);
            }
        }
        if (Boolean.TRUE.equals(doVisitFriend.getValue())) {
            try {
                doVisitFriend();
            } catch (Throwable t) {
                Log.error(TAG, "doVisitFriend err:");
                Log.printStackTrace(TAG, t);
            }
        }
        if (Boolean.TRUE.equals(doMeditation.getValue())) {
            try {
                doMeditation();
            } catch (Throwable t) {
                Log.error(TAG, "doMeditation err:");
                Log.printStackTrace(TAG, t);
            }
        }
        if (Boolean.TRUE.equals(doTreasure.getValue())) {
            try {
                doTreasureRoom();
            } catch (Throwable t) {
                Log.error(TAG, "doTreasureRoom err:");
                Log.printStackTrace(TAG, t);
            }
        }
        if (Boolean.TRUE.equals(doIncense.getValue())) {
            try {
                doIncenseActivity();
            } catch (Throwable t) {
                Log.error(TAG, "doIncenseActivity err:");
                Log.printStackTrace(TAG, t);
            }
        }
    }

    private static boolean isBizSuccess(JSONObject jo) {
        return jo != null && jo.optInt("bizStatusCode", -1) == 10000;
    }

    private static boolean isBizSuccess(String resp) {
        if (resp == null || resp.isEmpty()) {
            return false;
        }
        try {
            return isBizSuccess(new JSONObject(resp));
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------- 祈福任务总入口 ----------

    /**
     * 祈福任务统一编排（原 7 个子开关合并）：
     * 签到 → 任务列表分类处理+领奖 → 收气泡 → 玩藏品 → 挂签。
     * 喂鱼/放生已拆到「放生池」开关（doPond），好友清扫/点水面已拆到「去拜访好友」开关（doVisitFriend）。
     * 各子步骤独立 try，互不影响。
     */
    private boolean doBlessTask() {
        boolean signOk = false;
        boolean taskOk = false;
        try {
            signOk = doSignIn();
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        try {
            taskOk = processInteractiveTasks();
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        try {
            doCollectBubble();
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        // 玩藏品(blessPlayArtifact)在 12-28 中午前 record 日志中 29 次全部失败，按未实现先停用。
        try {
            doHangStick();
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        // 以核心查询（签到状态 + 任务列表）都拿到正常响应作为本轮成功标准。
        boolean ok = signOk && taskOk;
        if (ok) {
            Log.record("鲸探祈福🎏祈福任务本轮处理完毕");
        } else {
            Log.record("鲸探祈福🎏祈福任务本轮未完整执行（签到状态=" + signOk + "，任务列表=" + taskOk + "）");
        }
        return ok;
    }

    // ---------- 签到 ----------

    /** @return 签到状态查询成功（含今日已签到/已发起签到）返回 true；查询失败返回 false。 */
    private boolean doSignIn() {
        // 先查签到状态
        String resp = JingTanBlessingRpcCall.queryCottageOutsideAsync();
        if (!isBizSuccess(resp)) {
            Log.record("鲸探祈福🎏签到状态查询失败");
            return false;
        }
        try {
            JSONObject jo = new JSONObject(resp);
            JSONObject popup = jo.optJSONObject("blessSignInPopupDTO");
            boolean signed = popup != null && popup.optBoolean("bSigned", false);
            if (signed) {
                Log.record("鲸探祈福🎏今日已签到");
                return true;
            }
        } catch (Throwable ignored) {
        }
        // blessSignIn 抓包确认 data[0] 无业务入参，直接调；写操作需 jsonUa，未就绪时会失败。
        String r = JingTanBlessingRpcCall.blessSignIn();
        if (isBizSuccess(r)) {
            Log.other("鲸探祈福🎏签到成功");
        } else {
            Log.record("鲸探祈福🎏签到失败（可能 jsonUa 未就绪）");
        }
        return true;
    }

    // ---------- 任务列表分类处理 ----------

    /**
     * 拉取 getInteractiveTasks，遍历 mainTaskList：
     * <ul>
     *   <li>可领奖状态（REWARDING/COMPLETED/FINISHED/REWARD）→ getTaskReward</li>
     *   <li>购买类（PURCHASE_NFT / trade_commodity / anchor=gift）→ 不做；但 COMMON_JUMP_URL 浏览商品页（TRIGGER）除外</li>
     *   <li>需授权 / 礼赠（SUBSCRIBE_* / GIFT_GIVING_TASK）→ 不做</li>
     *   <li>INIT 未接受 → acceptTask(taskDepId) 后下轮再处理</li>
     *   <li>TRIGGER / JUMP 非购买 → 后台直接 userTriggerTask（不开前台页面，避免弹会员/游戏中心等页面）</li>
     *   <li>METHOD_CALL → 按 actionValue 分种类（见 handleMethodCallTask）</li>
     *   <li>CLOSE（ARTIFACT_GOODWILL）→ 由基线喂鱼/玩藏品推进，此处跳过</li>
     * </ul>
     */
    private boolean processInteractiveTasks() {
        String resp = JingTanBlessingRpcCall.getInteractiveTasks();
        if (!isBizSuccess(resp)) {
            Log.record("鲸探祈福🎏任务列表查询失败");
            return false;
        }
        int rewarded = 0, triggered = 0, skipped = 0, alreadyClaimed = 0;
        boolean guideActionDone = false;
        try {
            // 按天清理已领奖 taskId 缓存（跨天时每日任务会重新变为可完成）
            String today = TimeUtil.getDateStr();
            if (!today.equals(claimedTaskDay)) {
                claimedTaskDay = today;
                claimedTaskIds.clear();
            }
            JSONObject jo = new JSONObject(resp);
            JSONArray list = jo.optJSONArray("mainTaskList");
            if (list == null || list.length() == 0) {
                Log.record("鲸探祈福🎏任务列表为空");
                return true;
            }
            for (int i = 0; i < list.length(); i++) {
                JSONObject task = list.optJSONObject(i);
                if (task == null) {
                    continue;
                }
                String title = task.optString("title", "");
                String taskType = task.optString("taskType", "");
                String actionType = task.optString("actionType", "");
                String actionValue = task.optString("actionValue", "");
                String status = task.optString("status", "");
                boolean bAccept = task.optBoolean("bAccept", false);
                String taskId = task.optString("taskId", "");
                String taskDepId = task.optString("taskDepId", "");
                Log.i("鲸探祈福🎏任务[" + title + "] type=" + taskType + " act=" + actionType
                        + " status=" + status + " accept=" + bAccept + " val=" + clipValue(actionValue));

                // 1) 可领奖 → 领奖（必须在任何跳过规则之前：已完成的大爱日历/祈福广场任务也要能领）
                // 注意：任务完成后 status 会一直是 COMPLETED（H5 领完奖也不会变），
                // 对已领奖任务再次调 getTaskReward 服务端仍返回 10000 + rewardStatus=HAS_RECEIVED + 旧 receiveTime。
                // 因此用 receiveTime 是否接近当前时间判断本轮是否真正领到奖，并把已领 taskId 记入当天缓存，
                // 后续轮次不再重复请求/打印“领取奖励”。
                if (canReward(status)) {
                    if (!taskId.isEmpty()) {
                        int res = claimTaskReward(title, taskId);
                        if (res == 1) {
                            rewarded++;
                        } else if (res == 0) {
                            alreadyClaimed++;
                        }
                        TimeUtil.sleep(600);
                    }
                    continue;
                }

                // 2) 每日引导任务：按 2026-12-29 抓包用真实查询/互动触发完成
                if ("VISIT_MY_COTTAGE_ROOM".equals(taskType)) {
                    if ("INIT".equals(status) && !bAccept && !taskDepId.isEmpty()) {
                        JingTanBlessingRpcCall.acceptTask(taskDepId);
                        Log.other("鲸探祈福🎏接受任务[" + title + "]");
                        TimeUtil.sleep(400);
                    }
                    if (doGuideCottageRoom()) {
                        guideActionDone = true;
                    }
                    continue;
                }
                if ("VISIT_BLESS_CALENDAR".equals(taskType)) {
                    if ("INIT".equals(status) && !bAccept && !taskDepId.isEmpty()) {
                        JingTanBlessingRpcCall.acceptTask(taskDepId);
                        Log.other("鲸探祈福🎏接受任务[" + title + "]");
                        TimeUtil.sleep(400);
                    }
                    if (doGuideCalendar()) {
                        guideActionDone = true;
                    }
                    continue;
                }
                // 访问祈福广场：2026-12-30 手动抓包确认，对 INIT/未接取任务直接调 queryBlessDojo
                // 即可让服务端把任务置为已接取+REWARDING（无需 acceptTask），随后刷新任务列表领奖。
                if ("VISIT_BLESS_DOJO".equals(taskType)) {
                    if (doGuideDojo()) {
                        guideActionDone = true;
                    }
                    continue;
                }
                // 进入小筑参与冥想（2027-01-01 抓包 taskType=FINISH_MEDIATION，actionValue=unity://scene/meditationScene）：
                // 归属「静心室」开关，打开后每日完成一次冥想（startMeditation → 等待时长 → completedMeditation），
                // 完成后刷新任务列表领取该任务奖励。
                if ("FINISH_MEDIATION".equals(taskType) || actionValue.startsWith("unity://scene/meditationScene")) {
                    if ("INIT".equals(status) && !bAccept && !taskDepId.isEmpty()) {
                        JingTanBlessingRpcCall.acceptTask(taskDepId);
                        Log.other("鲸探祈福🎏接受任务[" + title + "]");
                        TimeUtil.sleep(400);
                    }
                    if (Boolean.TRUE.equals(doMeditation.getValue())) {
                        // 对齐 H5 抓包：进入静心室前先触发任务（userTriggerTask），再开始冥想
                        if (!taskId.isEmpty()) {
                            String tr = JingTanBlessingRpcCall.userTriggerTask(taskId, System.currentTimeMillis());
                            if (!isBizSuccess(tr)) {
                                Log.i("鲸探祈福🎏触发任务[" + title + "]失败: " + clipValue(tr));
                            }
                            TimeUtil.sleep(400);
                        }
                        if (doMeditationPractice()) {
                            guideActionDone = true;
                        }
                    } else {
                        Log.i("鲸探祈福🎏[" + title + "]静心室开关未开启，跳过");
                    }
                    continue;
                }
                // 走出山门拜访：2026-12-30 手动抓包确认流程
                // queryRecommendStranger 取陌生人 → queryGuestInteractScene(userId/friendUid/type=1)
                // → 按 interactScene 进陌生人小屋/池塘互动（点水面/清扫），按 metrics-completingMetrics 补次数。
                if ("VISIT_STRANGER_COTTAGE".equals(taskType) || "openStranger".equals(actionValue)) {
                    if ("INIT".equals(status) && !bAccept && !taskDepId.isEmpty()) {
                        JingTanBlessingRpcCall.acceptTask(taskDepId);
                        Log.other("鲸探祈福🎏接受任务[" + title + "]");
                        TimeUtil.sleep(400);
                    }
                    int need = task.optInt("metrics", 1) - task.optInt("completingMetrics", 0);
                    if (need <= 0) {
                        need = 1;
                    }
                    if (doVisitStranger(need)) {
                        guideActionDone = true;
                    }
                    continue;
                }
                // 3) 购买类 → 不做
                if (isPurchaseTask(taskType, actionValue)) {
                    skipped++;
                    continue;
                }
                // 3) 需授权 / 礼赠 → 不做
                if (isAuthOrGiftTask(taskType)) {
                    skipped++;
                    continue;
                }
                // 4) 未接受 → 先接受（下一轮再处理）
                if ("INIT".equals(status) && !bAccept && !taskDepId.isEmpty()) {
                    JingTanBlessingRpcCall.acceptTask(taskDepId);
                    Log.other("鲸探祈福🎏接受任务[" + title + "]");
                    TimeUtil.sleep(500);
                    continue;
                }
                // 5) 已完成但不可领 / 处理中 → 跳过
                if ("COMPLETED".equals(status) || "REWARDING".equals(status)) {
                    continue;
                }
                // 6) TRIGGER / JUMP 非购买 → 后台直接调 userTriggerTask（不打开前台页面，避免弹会员/游戏中心等页面）
                if ("TRIGGER".equals(actionType) || "JUMP".equals(actionType)) {
                    if (!taskId.isEmpty()) {
                        String tr = JingTanBlessingRpcCall.userTriggerTask(taskId, System.currentTimeMillis());
                        if (isBizSuccess(tr)) {
                            triggered++;
                            Log.other("鲸探祈福🎏触发任务[" + title + "]");
                            // 对齐 H5：userTriggerTask 成功后立即 getTaskReward 领奖（如逛一逛类任务）
                            int res = claimTaskReward(title, taskId);
                            if (res == 1) {
                                rewarded++;
                            } else if (res == 0) {
                                alreadyClaimed++;
                            }
                            TimeUtil.sleep(600);
                        } else {
                            Log.i("鲸探祈福🎏触发任务[" + title + "]失败: " + clipValue(tr));
                        }
                    }
                    TimeUtil.sleep(800);
                    continue;
                }
                // 7) METHOD_CALL → 按 actionValue 分种类
                if ("METHOD_CALL".equals(actionType)) {
                    handleMethodCallTask(task, taskType, actionValue);
                    continue;
                }
                // 8) CLOSE（ARTIFACT_GOODWILL，actionValue 空）→ 基线喂鱼/玩藏品推进
            }
            // 引导任务动作完成后服务端状态变为 REWARDING，立即再拉一次任务列表把奖励领掉
            if (guideActionDone) {
                String resp2 = JingTanBlessingRpcCall.getInteractiveTasks();
                JSONObject jo2 = parseObj(resp2);
                JSONArray list2 = jo2 != null ? jo2.optJSONArray("mainTaskList") : null;
                if (isBizSuccess(jo2) && list2 != null) {
                    for (int i = 0; i < list2.length(); i++) {
                        JSONObject task2 = list2.optJSONObject(i);
                        if (task2 == null) {
                            continue;
                        }
                        String status2 = task2.optString("status", "");
                        String taskId2 = task2.optString("taskId", "");
                        if (canReward(status2) && !taskId2.isEmpty()) {
                            String title2 = task2.optString("title", "");
                            int res = claimTaskReward(title2, taskId2);
                            if (res == 1) {
                                rewarded++;
                            } else if (res == 0) {
                                alreadyClaimed++;
                            }
                            TimeUtil.sleep(600);
                        }
                    }
                } else {
                    Log.i("鲸探祈福🎏引导任务完成后刷新任务列表失败: " + clipValue(resp2));
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        Log.record("鲸探祈福🎏任务列表处理：领奖" + rewarded + "项，此前已领" + alreadyClaimed + "项，触发" + triggered + "项，跳过(购买/授权)" + skipped + "项");
        return true;
    }

    /**
     * 调 getTaskReward 并判断是否本轮真正领到奖励：
     * 返回 1=本轮新领取，0=此前已领取（服务端幂等返回 10000 + HAS_RECEIVED + 旧 receiveTime），-1=请求失败。
     * 服务端对已领奖任务不会改变 status（一直 COMPLETED），也不会在列表里给出领奖标记，
     * 所以这里用 rewardList[].receiveTime 是否接近当前时间区分新领/已领，并把已确认领过的 taskId
     * 记入 claimedTaskIds（按天清理），后续轮次不再重复请求、不再重复打印“领取奖励”。
     */
    private int claimTaskReward(String title, String taskId) {
        if (taskId == null || taskId.isEmpty()) {
            return -1;
        }
        if (claimedTaskIds.contains(taskId)) {
            Log.i("鲸探祈福🎏任务[" + title + "]奖励今日已领取，跳过");
            return 0;
        }
        String rr = JingTanBlessingRpcCall.getTaskReward(taskId);
        JSONObject rj = parseObj(rr);
        if (rj == null || !isBizSuccess(rj)) {
            Log.i("鲸探祈福🎏领取奖励[" + title + "]失败: " + clipValue(rr));
            return -1;
        }
        long latestReceiveTime = 0;
        JSONArray rewards = rj.optJSONArray("rewardList");
        if (rewards != null) {
            for (int r = 0; r < rewards.length(); r++) {
                JSONObject rw = rewards.optJSONObject(r);
                if (rw != null) {
                    latestReceiveTime = Math.max(latestReceiveTime, rw.optLong("receiveTime", 0));
                }
            }
        }
        if (latestReceiveTime <= 0) {
            Log.i("鲸探祈福🎏领取奖励[" + title + "]未返回有效 receiveTime，下轮重试");
            return -1;
        }
        claimedTaskIds.add(taskId);
        boolean newlyClaimed = Math.abs(System.currentTimeMillis() - latestReceiveTime) <= REWARD_FRESH_WINDOW_MS;
        if (newlyClaimed) {
            Log.other("鲸探祈福🎏领取奖励[" + title + "]");
            return 1;
        }
        Log.i("鲸探祈福🎏任务[" + title + "]奖励此前已领取(receiveTime=" + latestReceiveTime + ")，跳过");
        return 0;
    }

    /** 可领奖状态：REWARDING（就绪）/ COMPLETED（已完成，可能已领）/ FINISHED / REWARD。 */
    private static boolean canReward(String status) {
        return "REWARDING".equals(status) || "COMPLETED".equals(status)
                || "FINISHED".equals(status) || "REWARD".equals(status);
    }

    /** 购买类任务：PURCHASE_NFT 或跳商品页（trade_commodity / anchor=gift）。默认不完成。 */
    private static boolean isPurchaseTask(String taskType, String actionValue) {
        if ("PURCHASE_NFT".equals(taskType)) {
            return true;
        }
        // 2027-01-01 jia 手动抓包：COMMON_JUMP_URL 跳商品页属于“浏览”类任务（如 看专属新人锦鲤迎新年财运），
        // 手动点任务时 H5 直接调 userTriggerTask(taskId, bizNo=当前时间) 即变可领奖，不属于购买任务
        if ("COMMON_JUMP_URL".equals(taskType)) {
            return false;
        }
        if (actionValue == null) {
            return false;
        }
        return actionValue.contains("trade_commodity") || actionValue.contains("anchor=gift");
    }

    /** 需授权 / 礼赠类：SUBSCRIBE_* 、GIFT_GIVING_TASK。默认不做。 */
    private static boolean isAuthOrGiftTask(String taskType) {
        if (taskType == null) {
            return false;
        }
        return taskType.startsWith("SUBSCRIBE") || "GIFT_GIVING_TASK".equals(taskType);
    }

    private static String clipValue(String v) {
        if (v == null) {
            return "";
        }
        return v.length() > 80 ? v.substring(0, 80) + "..." : v;
    }

    /**
     * METHOD_CALL 类按 actionValue / taskType 分种类完成（入参已确认的直接调，未确认的 TODO 跳过）：
     * <ul>
     *   <li>openFriendList?scene=roomClean / GUEST_CLEAN_COTTAGE → 由「去拜访好友」doVisitFriend 推进</li>
     *   <li>openFriendList?scene=pondFree / GUEST_FREE_FISH → blessFreeFish 入参未确认 TODO</li>
     *   <li>openFriendList?scene=pondFeed / GUEST_FEED_FISH → blessGuestFeedFish 入参未确认 TODO</li>
     *   <li>openStranger / VISIT_STRANGER_COTTAGE → 拜访方法未抓到 TODO</li>
     * </ul>
     */
    private void handleMethodCallTask(JSONObject task, String taskType, String actionValue) {
        String title = task.optString("title", "");
        if (actionValue == null) {
            actionValue = "";
        }
        if (actionValue.startsWith("openFriendList?scene=roomClean")
                || "GUEST_CLEAN_COTTAGE".equals(taskType)) {
            // 由「去拜访好友」doVisitFriend 推进
            Log.i("鲸探祈福🎏[" + title + "]交由去拜访好友处理(清扫小屋)");
            return;
        }
        if (actionValue.startsWith("openFriendList?scene=pondFree")
                || "GUEST_FREE_FISH".equals(taskType)) {
            // TODO blessFreeFish 入参待补抓包
            Log.i("鲸探祈福🎏[" + title + "]放生方法(blessFreeFish)入参未确认，跳过");
            return;
        }
        if (actionValue.startsWith("openFriendList?scene=pondFeed")
                || "GUEST_FEED_FISH".equals(taskType)) {
            // TODO blessGuestFeedFish 入参待补抓包
            Log.i("鲸探祈福🎏[" + title + "]喂好友鱼方法(blessGuestFeedFish)入参未确认，跳过");
            return;
        }
        if ("openStranger".equals(actionValue) || "VISIT_STRANGER_COTTAGE".equals(taskType)) {
            // 由 processInteractiveTasks 的陌生人拜访流程处理
            Log.i("鲸探祈福🎏[" + title + "]交由陌生人拜访流程处理");
            return;
        }
        Log.i("鲸探祈福🎏[" + title + "]METHOD_CALL 未匹配处理规则，跳过(type=" + taskType + ")");
    }

    /** 引导任务「去小筑室内逛一逛」：抓包进入小筑时页面调用 queryCottageRoom()。 */
    private boolean doGuideCottageRoom() {
        String r = JingTanBlessingRpcCall.queryCottageRoom();
        if (isBizSuccess(r)) {
            Log.record("鲸探祈福🏠引导任务[去小筑室内逛一逛]已进入小筑");
            return true;
        }
        Log.record("鲸探祈福🏠引导任务[去小筑室内逛一逛]失败: " + clipValue(r));
        return false;
    }

    /**
     * 引导任务「看一看大爱日历」：抓包进入日历页调用 queryBlessCalendarMainPage(querySource="courtyard")，
     * 并根据页面状态参与未祈福主题（participateBlessSubject）、打开当日许愿（openCalendarDailyWish）。
     */
    private boolean doGuideCalendar() {
        String r = JingTanBlessingRpcCall.queryBlessCalendarMainPage("courtyard");
        JSONObject jo = parseObj(r);
        if (!isBizSuccess(jo)) {
            Log.record("鲸探祈福🌙引导任务[看一看大爱日历]查询失败: " + clipValue(r));
            return false;
        }
        int joined = 0;
        try {
            JSONObject selected = jo.optJSONObject("selectedDay");
            JSONObject wish = selected != null ? selected.optJSONObject("dailyWish") : null;
            if (wish != null && !wish.optBoolean("bOpen", false)) {
                String wr = JingTanBlessingRpcCall.openCalendarDailyWish("calendar");
                if (isBizSuccess(wr)) {
                    Log.other("鲸探祈福🌙大爱日历每日许愿成功");
                } else {
                    Log.i("鲸探祈福🌙大爱日历每日许愿失败: " + clipValue(wr));
                }
                TimeUtil.sleep(500);
            }
            JSONArray subjects = jo.optJSONArray("blessSubjectList");
            if (subjects != null) {
                for (int i = 0; i < subjects.length(); i++) {
                    JSONObject sub = subjects.optJSONObject(i);
                    if (sub == null || sub.optBoolean("blessed", false)) {
                        continue;
                    }
                    String subjectId = sub.optString("subjectId", "");
                    if (subjectId.isEmpty()) {
                        continue;
                    }
                    String sr = JingTanBlessingRpcCall.participateBlessSubject(subjectId);
                    if (isBizSuccess(sr)) {
                        joined++;
                    } else {
                        Log.i("鲸探祈福🌙参与祈福主题失败[" + subjectId + "]: " + clipValue(sr));
                    }
                    TimeUtil.sleep(500);
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        Log.record("鲸探祈福🌙引导任务[看一看大爱日历]已进入日历页"
                + (joined > 0 ? "，参与祈福主题" + joined + "个" : ""));
        return true;
    }

    /**
     * 引导任务「访问祈福广场」：2026-12-30 手动抓包确认，打开祈福广场页面会调用 queryBlessDojo()，
     * 服务端随后把 VISIT_BLESS_DOJO（INIT 未接取）自动置为已接取+REWARDING，再刷新任务列表即可领奖。
     */
    private boolean doGuideDojo() {
        String r = JingTanBlessingRpcCall.queryBlessDojo();
        if (isBizSuccess(r)) {
            Log.record("鲸探祈福🏯引导任务[访问祈福广场]已完成访问");
            return true;
        }
        Log.record("鲸探祈福🏯引导任务[访问祈福广场]失败: " + clipValue(r));
        return false;
    }

    /**
     * 引导任务「走出山门拜访」：2026-12-30 手动抓包确认流程：
     * 1) queryRecommendStranger() 取一个陌生人 strangerUid（多次调用会返回不同陌生人）；
     * 2) queryStrangerInteractScene(strangerUid)（请求带 userId=自己 uid、friendUid、type="1"），
     *    响应 guestInteractScene.interactScene 为 strangerPondClick / strangerCleanRoom，
     *    并返回 canStrangerPlay / canStrangerCottageClean；
     * 3) strangerPondClick：queryGuestCottageOutside → 点水面 blessGuestPlayArtifact(playTimes=9, 头像/昵称空)
     *    → queryGuestCottageRoom → 清扫 blessGuestCottageClean；
     *    strangerCleanRoom：queryGuestCottageRoom → blessGuestCottageClean。
     * 每次成功互动一位陌生人任务进度 +1（completingMetrics），按 metrics-completingMetrics 循环补齐。
     */
    private boolean doVisitStranger(int need) {
        if (need <= 0) {
            return false;
        }
        int done = 0;
        Set<String> used = new HashSet<>();
        int maxAttempts = Math.min(need + 2, 4);
        for (int attempt = 0; attempt < maxAttempts && done < need; attempt++) {
            String recResp = JingTanBlessingRpcCall.queryRecommendStranger();
            JSONObject recObj = parseObj(recResp);
            if (!isBizSuccess(recObj)) {
                Log.i("鲸探祈福⛩️陌生人推荐查询失败: " + clipValue(recResp));
                break;
            }
            String strangerUid = recObj.optString("strangerUid", "");
            if (strangerUid.isEmpty() || !used.add(strangerUid)) {
                Log.i("鲸探祈福⛩️陌生人推荐为空或重复(" + strangerUid + ")，跳过");
                continue;
            }
            String sceneResp = JingTanBlessingRpcCall.queryStrangerInteractScene(strangerUid);
            JSONObject sceneObj = parseObj(sceneResp);
            if (!isBizSuccess(sceneObj)) {
                Log.i("鲸探祈福⛩️陌生人[" + strangerUid + "]场景查询失败: " + clipValue(sceneResp));
                continue;
            }
            JSONObject scene = sceneObj.optJSONObject("guestInteractScene");
            String interactScene = scene != null ? scene.optString("interactScene", "") : "";
            boolean canPlay = scene != null && scene.optBoolean("canStrangerPlay", false);
            boolean canClean = scene != null && scene.optBoolean("canStrangerCottageClean", false);
            boolean pondClick = interactScene.contains("PondClick");
            boolean cleanRoom = interactScene.contains("CleanRoom");
            int goodwill = 0;
            boolean acted = false;
            if (pondClick && ENABLE_GUEST_PLAY_SUBMIT) {
                String outsideResp = JingTanBlessingRpcCall.queryGuestCottageOutside(strangerUid);
                if (!isBizSuccess(outsideResp)) {
                    Log.i("鲸探祈福⛩️陌生人[" + strangerUid + "]家园查询失败: " + clipValue(outsideResp));
                    continue;
                }
                if (canPlay) {
                    int playMs = Math.max(2800, DEFAULT_VISIT_PLAY_TIMES
                            * (350 + (int) (Math.random() * 1300)));
                    int seq = new java.util.Random().nextInt();
                    String pr = JingTanBlessingRpcCall.blessGuestPlayArtifact(
                            strangerUid, DEFAULT_VISIT_PLAY_TIMES, playMs, seq, "");
                    JSONObject pj = parseObj(pr);
                    if (isBizSuccess(pj)) {
                        int incr = pj.optInt("goodwillIncr", 0);
                        goodwill += incr;
                        acted = true;
                        Log.other("鲸探祈福⛩️拜访陌生人[" + strangerUid + "]点水面成功，善念+" + incr);
                    } else {
                        int code = pj != null ? pj.optInt("bizStatusCode", 0) : 0;
                        Log.i("鲸探祈福⛩️陌生人[" + strangerUid + "]点水面失败 code=" + code
                                + " " + clipValue(pr));
                    }
                    TimeUtil.sleep(800);
                }
            } else if (pondClick && canPlay) {
                Log.i("鲸探祈福⛩️陌生人[" + strangerUid + "]点水面已取消执行，跳过");
            }
            if (canClean && (pondClick || cleanRoom || interactScene.isEmpty())) {
                String roomResp = JingTanBlessingRpcCall.queryGuestCottageRoom(strangerUid);
                if (isBizSuccess(roomResp)) {
                    String cr = JingTanBlessingRpcCall.blessGuestCottageClean(strangerUid);
                    JSONObject cj = parseObj(cr);
                    if (isBizSuccess(cj)) {
                        int incr = cj.optInt("goodwillIncr", 0);
                        goodwill += incr;
                        acted = true;
                        Log.other("鲸探祈福⛩️拜访陌生人[" + strangerUid + "]清扫成功，善念+" + incr);
                    } else {
                        Log.i("鲸探祈福⛩️陌生人[" + strangerUid + "]清扫失败: " + clipValue(cr));
                    }
                    TimeUtil.sleep(800);
                } else {
                    Log.i("鲸探祈福⛩️陌生人[" + strangerUid + "]小屋查询失败: " + clipValue(roomResp));
                }
            }
            if (acted) {
                done++;
                Log.i("鲸探祈福⛩️陌生人拜访进度 " + done + "/" + need + "，善念+" + goodwill);
            }
        }
        if (done == 0) {
            Log.record("鲸探祈福⛩️引导任务[走出山门拜访]未完成（未成功拜访陌生人）");
            return false;
        }
        return true;
    }

    // ---------- 收善意气泡 ----------

    /**
     * 收集善意气泡：抓包确认可收集气泡不在 queryTaskBubble（那是任务气泡 taskBubbleList），
     * 而在 queryCottageOutsideAsync 响应的 goodwillBubble.goodwillBubbleBlockInfo 里，
     * 五个列表 blessGiftBubbleList/charityBubbleList/nftGiftTransferBubbleList/
     * publicDonateBubbleList/socialBubbleList，元素含 bubbleId/goodwill/title。
     * collectGoodwillBubble 入参 bubbleIdList，H5 请求不带 jsonUa。
     */
    private void doCollectBubble() {
        String resp = JingTanBlessingRpcCall.queryCottageOutsideAsync();
        if (!isBizSuccess(resp)) {
            Log.record("鲸探祈福🫧气泡查询失败: " + clipValue(resp));
            return;
        }
        try {
            JSONObject jo = parseObj(resp);
            JSONObject gb = jo != null ? jo.optJSONObject("goodwillBubble") : null;
            JSONObject block = gb != null ? gb.optJSONObject("goodwillBubbleBlockInfo") : null;
            if (block == null) {
                Log.record("鲸探祈福🫧暂无可收集善意气泡");
                return;
            }
            List<String> ids = new ArrayList<>();
            int goodwillSum = 0;
            Iterator<String> keys = block.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONArray arr = block.optJSONArray(key);
                if (arr == null) {
                    continue;
                }
                for (int i = 0; i < arr.length(); i++) {
                    Object b = arr.opt(i);
                    String id = "";
                    int goodwill = 0;
                    if (b instanceof JSONObject) {
                        JSONObject bo = (JSONObject) b;
                        id = bo.optString("bubbleId", "");
                        goodwill = bo.optInt("goodwill", 0);
                    } else if (b != null) {
                        id = String.valueOf(b);
                    }
                    if (!id.isEmpty() && !ids.contains(id)) {
                        ids.add(id);
                        goodwillSum += goodwill;
                    }
                }
            }
            if (ids.isEmpty()) {
                Log.record("鲸探祈福🫧暂无可收集善意气泡");
                return;
            }
            int collected = 0;
            // H5 抓包（12-27 17:08、12-28 19:42）每次只提交 3 个 bubbleId；一次提交全部 12 个实测 10001 信息非法
            final int bubbleBatchSize = 3;
            for (int start = 0; start < ids.size(); start += bubbleBatchSize) {
                JSONArray batch = new JSONArray();
                for (int i = start; i < ids.size() && i < start + bubbleBatchSize; i++) {
                    batch.put(ids.get(i));
                }
                String r = JingTanBlessingRpcCall.collectGoodwillBubble(batch);
                if (isBizSuccess(r)) {
                    collected += batch.length();
                } else {
                    Log.record("鲸探祈福🫧收集气泡失败: " + clipValue(r));
                    break;
                }
                TimeUtil.sleep(500);
            }
            if (collected > 0) {
                Log.other("鲸探祈福🫧收集善意气泡" + collected + "个，善念+" + goodwillSum);
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    // ---------- 放生池（对自己：喂鱼 / 放生） ----------

    /**
     * 放生池：先查 queryBlessArtifactInfo 拿池塘 nftId、feedFishInfo、freeFishInfo：
     * <ul>
     *   <li>喂鱼：feedFishDetailDTOList 中 interactType=FEED_FISH 且 feedNumLeft>0 的档位逐个喂
     *       （blessFeedFish：nftId / foodType / interactType=FEED_FISH / source=""），
     *       每次用响应里的 feedFishInfo 更新剩余次数；</li>
     *   <li>放生：freeFishInfo 未 bFull 且 freeNum < freeNumLimit 时调 blessFreeFish
     *       （nftId / interactType=FREE_FISH / source=""），同样用响应更新。</li>
     * </ul>
     */
    private void doPond() {
        String nftId = pondNftId;
        if (nftId == null || nftId.isEmpty()) {
            // 前面就绪检测没拿到，再探测一次
            nftId = waitHomeReadyNftId();
            pondNftId = nftId;
        }
        if (nftId.isEmpty()) {
            Log.record("鲸探祈福🐟未获取到池塘 nftId，放生池跳过");
            return;
        }
        String infoResp = JingTanBlessingRpcCall.queryBlessArtifactInfo(nftId);
        if (!isBizSuccess(infoResp)) {
            Log.record("鲸探祈福🐟放生池信息查询失败");
            return;
        }
        JSONObject info;
        try {
            JSONObject jo = new JSONObject(infoResp);
            info = jo.optJSONObject("blessArtifactInfo");
            if (info == null) {
                info = jo;
            }
        } catch (Throwable t) {
            Log.record("鲸探祈福🐟放生池信息解析失败");
            return;
        }
        JSONObject feedInfo = info.optJSONObject("feedFishInfo");
        JSONObject freeInfo = info.optJSONObject("freeFishInfo");

        // 喂鱼：有剩余次数就喂，响应里的 feedFishInfo 更新剩余次数
        // 抓包确认喂鱼分两类：COMMON_FEED_FISH（commonFedNum/commonFeedLimit，每日 5 次，鱼食 BIG/MIDDLE/SMALL）
        // 与 FEED_FISH（farmFedNum/farmFeedLimit，每日 3 次）；请求要带对应的 interactType + foodType，
        // 每次成功响应 goodwillIncr=10（善念+10）。
        int fed = 0;
        for (int i = 0; i < 20; i++) {
            JSONObject item = nextFeedItem(feedInfo);
            if (item == null) {
                break;
            }
            String interactType = item.optString("interactType", "COMMON_FEED_FISH");
            String foodType = item.optString("feedType", "");
            if (foodType.isEmpty()) {
                break;
            }
            String r = JingTanBlessingRpcCall.blessFeedFish(nftId, interactType, foodType);
            JSONObject jo = parseObj(r);
            if (jo == null || !isBizSuccess(jo)) {
                Log.record("鲸探祈福🐟喂鱼失败[" + interactType + "/" + foodType + "]（可能 jsonUa 未就绪）");
                break;
            }
            fed++;
            int incr = jo.optInt("goodwillIncr", 0);
            JSONObject nf = jo.optJSONObject("feedFishInfo");
            if (nf != null) {
                feedInfo = nf;
            }
            Log.other("鲸探祈福🐟喂鱼成功[" + foodType + "]善念+" + incr
                    + "（common " + feedInfo.optInt("commonFedNum", 0) + "/" + feedInfo.optInt("commonFeedLimit", 0)
                    + "，farm " + feedInfo.optInt("farmFedNum", 0) + "/" + feedInfo.optInt("farmFeedLimit", 0) + "）");
            TimeUtil.sleep(800);
        }
        if (fed == 0) {
            Log.record("鲸探祈福🐟今日无可喂鱼次数或喂鱼未成功，跳过喂鱼");
        }

        // 放生锦鲤：2026-12-29 手动抓包成功（blessFreeFish 入参 nftId + propId + jsonUa，善念+20）。
        // propId 从背包 QIFU_ARTIFACT_FISH 动态取，不写死；freeFishInfo 判定今日是否还能放生。
        if (canFreeFish(freeInfo) && freeInfo.optInt("freePropNum", 0) > 0) {
            String[] fish = queryAvailableFishProp();
            String propId = fish[0];
            String fishName = fish[1];
            if (propId.isEmpty()) {
                Log.record("鲸探祈福🐟放生池可放生但背包无可放生锦鲤道具，跳过放生");
            } else {
                String fr = JingTanBlessingRpcCall.blessFreeFish(nftId, propId);
                JSONObject fj = parseObj(fr);
                if (isBizSuccess(fj)) {
                    int incr = fj.optInt("goodwillIncr", 0);
                    Log.other("鲸探祈福🐟放生" + (fishName.isEmpty() ? "" : "[" + fishName + "]")
                            + "成功善念+" + incr);
                } else {
                    Log.record("鲸探祈福🐟放生锦鲤失败: " + clipValue(fr));
                }
            }
        } else {
            Log.i("鲸探祈福🐟今日已放生或无可放生次数，跳过放生");
        }
    }

    /**
     * 从放生池背包取可用于放生的锦鲤 propId：
     * 抓包响应 backpackAssetPage.backpackAssetList[] 中 assetType=ARTIFACT_FISH、
     * backpackButton.clickStatus=true 且有库存的条目，assetId 即 blessFreeFish 的 propId。
     * 返回 {assetId, assetName}，assetName 用于放生日志展示。
     */
    private String[] queryAvailableFishProp() {
        try {
            String resp = JingTanBlessingRpcCall.pageQueryBlessBackpack();
            JSONObject jo = parseObj(resp);
            if (!isBizSuccess(jo)) {
                Log.i("鲸探祈福🐟放生背包查询失败: " + clipValue(resp));
                return new String[]{"", ""};
            }
            JSONObject page = jo.optJSONObject("backpackAssetPage");
            JSONArray list = page != null ? page.optJSONArray("backpackAssetList") : null;
            if (list == null) {
                return new String[]{"", ""};
            }
            for (int i = 0; i < list.length(); i++) {
                JSONObject it = list.optJSONObject(i);
                if (it == null || it.optInt("assetQuantity", 0) <= 0) {
                    continue;
                }
                if (!"ARTIFACT_FISH".equals(it.optString("assetType", ""))) {
                    continue;
                }
                JSONObject btn = it.optJSONObject("backpackButton");
                if (btn != null && !btn.optBoolean("clickStatus", true)) {
                    continue;
                }
                String assetId = it.optString("assetId", "");
                if (!assetId.isEmpty()) {
                    return new String[]{assetId, it.optString("assetName", "")};
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        return new String[]{"", ""};
    }

    /**
     * 从 feedFishInfo 找下一条可喂的喂鱼档位（feedNumLeft&gt;0 且对应当日次数未达上限），
     * 返回 feedFishDetailDTOList 里的条目（含 interactType / feedType）。
     * COMMON_FEED_FISH 受 commonFedNum/commonFeedLimit 限制，FEED_FISH 受 farmFedNum/farmFeedLimit 限制。
     */
    private static JSONObject nextFeedItem(JSONObject feedFishInfo) {
        if (feedFishInfo == null) {
            return null;
        }
        JSONArray list = feedFishInfo.optJSONArray("feedFishDetailDTOList");
        if (list == null) {
            return null;
        }
        int commonFed = feedFishInfo.optInt("commonFedNum", 0);
        int commonLimit = feedFishInfo.optInt("commonFeedLimit", 0);
        int farmFed = feedFishInfo.optInt("farmFedNum", 0);
        int farmLimit = feedFishInfo.optInt("farmFeedLimit", 0);
        for (int i = 0; i < list.length(); i++) {
            JSONObject it = list.optJSONObject(i);
            if (it == null || it.optInt("feedNumLeft", 0) <= 0) {
                continue;
            }
            String interactType = it.optString("interactType", "");
            if ("COMMON_FEED_FISH".equals(interactType)) {
                if (commonLimit <= 0 || commonFed < commonLimit) {
                    return it;
                }
            } else if ("FEED_FISH".equals(interactType)) {
                if (farmLimit <= 0 || farmFed < farmLimit) {
                    return it;
                }
            }
        }
        return null;
    }

    /** freeFishInfo：未满(bFull=false) 且 freeNum < freeNumLimit、且有放生鱼道具(freePropNum>0) 才可放生。 */
    private static boolean canFreeFish(JSONObject freeFishInfo) {
        if (freeFishInfo == null || freeFishInfo.optBoolean("bFull", false)) {
            return false;
        }
        if (freeFishInfo.optInt("freePropNum", 0) <= 0) {
            return false;
        }
        return freeFishInfo.optInt("freeNum", 0) < freeFishInfo.optInt("freeNumLimit", 0);
    }

    private static JSONObject parseObj(String resp) {
        if (resp == null || resp.isEmpty()) {
            return null;
        }
        try {
            return new JSONObject(resp);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 等待「我的家园」数据就绪：手动点“我的家园”约需 6 秒才加载完数据，
     * 这里轮询 queryCottageOutside，直到响应成功且带 growInfo.nftId（池塘 nftId）。
     * 每秒检测一次，最多等 {@value #HOME_READY_TIMEOUT_MS} 毫秒；超时返回空串。
     */
    private String waitHomeReadyNftId() {
        long deadline = System.currentTimeMillis() + HOME_READY_TIMEOUT_MS;
        int attempt = 0;
        while (true) {
            attempt++;
            String resp = JingTanBlessingRpcCall.queryCottageOutside();
            String nftId = parsePondNftId(resp);
            if (!nftId.isEmpty()) {
                Log.i("鲸探祈福🏠我的家园数据就绪(第" + attempt + "次检测)，池塘nftId=" + nftId);
                return nftId;
            }
            if (System.currentTimeMillis() >= deadline) {
                Log.record("鲸探祈福🏠我的家园数据等待超时（" + attempt + "次检测），家园相关任务跳过");
                return "";
            }
            TimeUtil.sleep(HOME_READY_INTERVAL_MS);
        }
    }

    /**
     * 从 queryCottageOutside / queryBlessArtifactInfo 响应中取池塘 nftId：
     * queryCottageOutside 的池塘信息在 pondInfo.growInfo.nftId；
     * queryBlessArtifactInfo 在 blessArtifactInfo.growInfo.nftId（也兼容顶层 growInfo）。
     */
    private static String parsePondNftId(String resp) {
        if (!isBizSuccess(resp)) {
            return "";
        }
        try {
            JSONObject jo = new JSONObject(resp);
            JSONObject grow = jo.optJSONObject("growInfo");
            if (grow != null) {
                String id = grow.optString("nftId", "");
                if (!id.isEmpty()) {
                    return id;
                }
            }
            JSONObject pond = jo.optJSONObject("pondInfo");
            if (pond != null) {
                grow = pond.optJSONObject("growInfo");
                if (grow != null) {
                    String id = grow.optString("nftId", "");
                    if (!id.isEmpty()) {
                        return id;
                    }
                }
            }
            JSONObject info = jo.optJSONObject("blessArtifactInfo");
            if (info != null) {
                grow = info.optJSONObject("growInfo");
                if (grow != null) {
                    return grow.optString("nftId", "");
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** 取池塘 nftId：优先用本轮就绪检测缓存，没有则探测一次。 */
    private String queryPondNftId() {
        if (pondNftId != null && !pondNftId.isEmpty()) {
            return pondNftId;
        }
        pondNftId = waitHomeReadyNftId();
        return pondNftId;
    }

    // ---------- 玩藏品 ----------

    private void doPlayArtifact() {
        if (!ENABLE_SELF_PLAY_ARTIFACT) {
            Log.i("鲸探祈福🎏自己家园点水面(玩藏品)已取消执行，跳过");
            return;
        }
        List<String> nftIds = queryArtifactNftIds();
        if (nftIds.isEmpty()) {
            Log.record("鲸探祈福🎏未获取到藏品列表，跳过玩藏品");
            return;
        }
        int ok = 0;
        for (String nftId : nftIds) {
            // 模拟一次玩法：type=END_UP，随机 sequence，耗时随机
            int seq = (int) (Math.random() * Integer.MAX_VALUE);
            int playMs = 5000 + (int) (Math.random() * 10000);
            String r = JingTanBlessingRpcCall.blessPlayArtifact(nftId, 0, 0, playMs, "END_UP", seq);
            if (isBizSuccess(r)) {
                ok++;
                Log.other("鲸探祈福🎏玩藏品成功[" + nftId + "]");
            }
            TimeUtil.sleep(1000);
        }
        if (ok > 0) {
            Log.other("鲸探祈福🎏玩藏品完成，成功" + ok + "/" + nftIds.size());
        } else {
            Log.record("鲸探祈福🎏玩藏品全部失败（可能 jsonUa 未就绪）");
        }
    }

    /** 取藏品 nftId 列表：优先 queryBlessArtifactInfo(池塘 nftId)，兜底用池塘 nftId。 */
    private List<String> queryArtifactNftIds() {
        List<String> ids = new ArrayList<>();
        String pond = queryPondNftId();
        try {
            String resp = pond.isEmpty() ? null : JingTanBlessingRpcCall.queryBlessArtifactInfo(pond);
            if (isBizSuccess(resp)) {
                JSONObject jo = new JSONObject(resp);
                // 藏品列表字段名待运行时确认，尝试常见字段
                JSONArray arr = firstArray(jo, "artifactList", "list", "nftList", "items");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject it = arr.optJSONObject(i);
                        if (it != null) {
                            String id = it.optString("nftId", "");
                            if (!id.isEmpty() && !ids.contains(id)) {
                                ids.add(id);
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        if (ids.isEmpty() && pond != null && !pond.isEmpty()) {
            ids.add(pond);
        }
        return ids;
    }

    private static JSONArray firstArray(JSONObject jo, String... keys) {
        for (String k : keys) {
            JSONArray a = jo.optJSONArray(k);
            if (a != null && a.length() > 0) {
                return a;
            }
        }
        return null;
    }

    /**
     * 新号首次进入祈福需先选择守护兽（NPC）：
     * queryCottageOutside 的 newUserBlock.hasChooseNpc=false 时，
     * 使用服务端下发的 newUserBlock.npcConfig 第一项（npcType/npcName 均不写死）调 chooseNpcActor，
     * 成功后该标记变 true。
     */
    private void ensureNpcChosen() {
        try {
            String resp = JingTanBlessingRpcCall.queryCottageOutside();
            JSONObject jo = parseObj(resp);
            if (!isBizSuccess(jo)) {
                Log.i("鲸探祈福🧭选角状态查询失败: " + clipValue(resp));
                return;
            }
            JSONObject block = jo.optJSONObject("newUserBlock");
            if (block == null) {
                Log.i("鲸探祈福🧭无新号引导信息，跳过选角检测");
                return;
            }
            if (block.optBoolean("hasChooseNpc", true)) {
                Log.i("鲸探祈福🧭已选择守护兽");
                return;
            }
            JSONArray configs = block.optJSONArray("npcConfig");
            if (configs == null || configs.length() == 0) {
                Log.record("鲸探祈福🧭新号未选择守护兽，但服务端未返回可选守护兽(npcConfig为空)，跳过");
                return;
            }
            // 按支付宝账号性别选择候选：女选第二个（与抓包默认第一个不同的那个），
            // 男/未知/未公开选第一个（lian_debug 抓包选的就是 npcConfig 第一项）。
            String gender = querySelfGender();
            int index = ("f".equals(gender) && configs.length() > 1) ? 1 : 0;
            JSONObject chosen = configs.optJSONObject(index);
            String npcType = chosen != null ? chosen.optString("npcType", "") : "";
            if (npcType.isEmpty()) {
                Log.record("鲸探祈福🧭新号未选择守护兽，服务端npcConfig第" + (index + 1) + "项缺少npcType，跳过");
                return;
            }
            String npcName = chosen.optString("npcName", npcType);
            String genderLabel = "f".equals(gender) ? "女" : ("m".equals(gender) ? "男" : "未知/未公开");
            Log.record("鲸探祈福🧭新号未选择守护兽，账号性别=" + genderLabel
                    + "，自动选择候选[" + npcName + "](" + npcType + ")");
            String r = JingTanBlessingRpcCall.chooseNpcActor(npcType);
            if (isBizSuccess(r)) {
                Log.other("鲸探祈福🧭选择守护兽[" + npcName + "]成功");
            } else {
                Log.record("鲸探祈福🧭选择守护兽[" + npcName + "]失败: " + clipValue(r));
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 读取当前支付宝登录账号登记的性别：返回 "m"=男、"f"=女、空=未知/未公开。
     * 优先读 ApplicationHook.getUserObject() 返回的 MyAccountInfoModel.gender
     * （已反编译确认：com.alipay.mobile.personalbase.model.MyAccountInfoModel 存在 public String gender；
     * SocialSdkContactService.getMyAccountInfoModelByLocal 返回该类型）；
     * 取不到时再尝试 AuthService UserInfo 的 gender/sex，最后用 alipay.mobile.relation.getProfileV2 查自己资料。
     */
    private static String querySelfGender() {
        try {
            String g = readGenderFromObject(ApplicationHook.getUserObject());
            if (!g.isEmpty()) {
                return g;
            }
        } catch (Throwable ignored) {
        }
        try {
            Object ui = getSelfAuthUserInfo();
            String g = readGenderFromObject(ui);
            if (!g.isEmpty()) {
                return g;
            }
        } catch (Throwable ignored) {
        }
        try {
            String selfUid = ApplicationHook.getUserId();
            if (selfUid != null && !selfUid.isEmpty()) {
                ClassLoader cl = ApplicationHook.getClassLoader();
                Object rpcService = ApplicationHook.getServiceObject(
                        "com.alipay.mobile.framework.service.common.RpcService");
                Class<?> socialClass = XposedHelpers.findClassIfExists(
                        "com.alipay.mobilerelation.rpc.ScocialInfoQueryRpc", cl);
                if (rpcService != null && socialClass != null) {
                    Object social = XposedHelpers.callMethod(rpcService, "getRpcProxy", socialClass);
                    Class<?> reqClass = XposedHelpers.findClass(
                            "com.alipay.mobilerelation.rpc.protobuf.profilemessage.Request", cl);
                    Object req = XposedHelpers.newInstance(reqClass);
                    XposedHelpers.setObjectField(req, "targetUserId", selfUid);
                    String loginId = readStringField(getSelfAuthUserInfo(), "getLogonId");
                    if (!loginId.isEmpty()) {
                        XposedHelpers.setObjectField(req, "alipayAccount", loginId);
                    }
                    Object result = XposedHelpers.callMethod(social, "getProfileV2", req);
                    Object baseInfo = result == null ? null : XposedHelpers.getObjectField(result, "baseInfo");
                    if (baseInfo != null) {
                        String g = readGenderFromObject(baseInfo);
                        if (!g.isEmpty()) {
                            return g;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static Object getSelfAuthUserInfo() {
        try {
            Object auth = ApplicationHook.getServiceObject(
                    "com.alipay.mobile.framework.service.ext.security.AuthService");
            return auth == null ? null : XposedHelpers.callMethod(auth, "getUserInfo");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readGenderFromObject(Object obj) {
        if (obj == null) {
            return "";
        }
        // MyAccountInfoModel.gender 为 public 字段（反编译确认），优先直接读取
        try {
            Object v = XposedHelpers.getObjectField(obj, "gender");
            String g = normalizeGender(v == null ? null : String.valueOf(v));
            if (!g.isEmpty()) {
                return g;
            }
        } catch (Throwable ignored) {
        }
        for (String method : new String[]{"getGender", "getSex", "gender", "sex"}) {
            String g = normalizeGender(readStringField(obj, method));
            if (!g.isEmpty()) {
                return g;
            }
        }
        try {
            for (Class<?> c = obj.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    String name = f.getName().toLowerCase(Locale.ROOT);
                    if ("gender".equals(name) || "sex".equals(name) || name.endsWith("gender")) {
                        f.setAccessible(true);
                        String g = normalizeGender(String.valueOf(f.get(obj)));
                        if (!g.isEmpty()) {
                            return g;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String readStringField(Object obj, String method) {
        if (obj == null) {
            return "";
        }
        try {
            Object v = XposedHelpers.callMethod(obj, method);
            return v == null ? "" : String.valueOf(v);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String normalizeGender(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if ("f".equals(s) || "female".equals(s) || s.contains("女")) {
            return "f";
        }
        if ("m".equals(s) || "male".equals(s) || s.contains("男")) {
            return "m";
        }
        return "";
    }

    /**
     * 检查并补齐「允许读取支付宝好友列表」授权：
     * queryCottageOutsideAsync 返回 alipayFriendAuth=false 时（新号首次未授权），
     * 调 updateUserInfoAuth 提交 authScope=ALIPAY_FRIENDS / bizScene=ALL_SCENE / switchAction=TURN_ON，
     * 成功后服务端把 alipayFriendAuth 置为 true，pageQueryBlessFriendRank 才能按支付宝好友查全。
     */
    private void ensureAlipayFriendAuth() {
        try {
            String resp = JingTanBlessingRpcCall.queryCottageOutsideAsync();
            JSONObject jo = parseObj(resp);
            if (!isBizSuccess(jo)) {
                Log.i("鲸探祈福🔐好友列表授权状态查询失败: " + clipValue(resp));
                return;
            }
            boolean auth = jo.optBoolean("alipayFriendAuth", true);
            if (auth) {
                Log.i("鲸探祈福🔐支付宝好友列表已授权");
                return;
            }
            Log.record("鲸探祈福🔐未授权读取支付宝好友列表(alipayFriendAuth=false)，尝试自动授权");
            String r = JingTanBlessingRpcCall.updateUserInfoAuth();
            if (isBizSuccess(r)) {
                Log.other("鲸探祈福🔐支付宝好友列表授权成功");
            } else {
                Log.record("鲸探祈福🔐支付宝好友列表授权失败: " + clipValue(r));
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    // ---------- 去拜访好友（清扫提交1次 / 点水面按 finishPlayTime，抓包为9） ----------

    /**
     * 去拜访好友（对齐 H5 好友列表逻辑，2026-12-29 抓包确认）：
     * <ul>
     *   <li>好友榜 friendList 字段区分：
     *       去拜访 = friendType="BLESS_FRIEND" &amp;&amp; bBlessUser=true &amp;&amp; bBlessV2User=true &amp;&amp; hasInteract=false；
     *       已祈福 = 同上但 hasInteract=true；
     *       送祝福/邀请开通 = friendType="NORMAL_FRIEND" &amp;&amp; bBlessUser=false &amp;&amp; bBlessV2User=false，
     *       不发起任何互动。</li>
     *   <li>每个“去拜访”好友先查 queryGuestInteractScene 拿 interactScene：
     *       friendCleanRoom → queryGuestCottageRoom + 清扫（blessGuestCottageClean，5 次）；
     *       不回传 blessGuestInteractInform（该接口无免打扰开关，会向好友发“福气悄悄给你”提醒，善念奖励在清扫时已到账）；
     *       池塘场景（friendPondFree/friendPondFeed 等）→ queryGuestCottageOutside + 点水面
     *       blessGuestPlayArtifact(playTimes=interactionRule.finishPlayTime, type=GUEST_FINISH_PLAY,
     *       bSendMessage=false, alipayAvatar 取好友头像)，并保留好友家喂鱼。</li>
     *   <li>遍历全部符合条件的好友，不因某一位成功就提前结束。</li>
     * </ul>
     */
    private void doVisitFriend() {
        List<VisitFriend> friends = queryVisitFriendUids();
        if (friends.isEmpty()) {
            Log.record("鲸探祈福👣好友列表无可拜访好友（均为已祈福/送祝福未开通），跳过拜访");
            return;
        }
        Log.record("鲸探祈福👣好友列表待拜访" + friends.size() + "位");
        int visited = 0, cleaned = 0, played = 0, playGoodwill = 0, fed = 0, feedGoodwill = 0;
        boolean playRiskBlocked = false;
        boolean playPauseLogged = false;
        for (VisitFriend friend : friends) {
            visited++;
            String friendUid = friend.uid;
            Log.i("鲸探祈福👣去拜访好友(" + visited + "/" + friends.size() + ") " + friend.display());
            // 交互场景：guestInteractScene 含 interactScene + canClean/canPlay/canFeedFish/canFreeFish
            JSONObject scene = null;
            String interactScene = "";
            String sceneResp = JingTanBlessingRpcCall.queryGuestInteractScene(friendUid);
            if (isBizSuccess(sceneResp)) {
                JSONObject jo = parseObj(sceneResp);
                scene = jo != null ? jo.optJSONObject("guestInteractScene") : null;
                if (scene != null) {
                    interactScene = scene.optString("interactScene", "");
                }
            }
            boolean cleanScene = interactScene.contains("CleanRoom");
            // H5 按 interactScene 进不同场景：CleanRoom 进小屋房间（queryGuestCottageRoom），
            // 池塘场景进小屋外部（queryGuestCottageOutside，同时带好友头像 alipayAvatar）。
            JSONObject root = null;
            JSONObject pondInfo = null;
            JSONObject rule;
            JSONObject userInfo;
            if (cleanScene) {
                String roomResp = JingTanBlessingRpcCall.queryGuestCottageRoom(friendUid);
                if (!isBizSuccess(roomResp)) {
                    Log.record("鲸探祈福👣进入好友小屋失败[" + friend.display() + "]");
                    TimeUtil.sleep(500);
                    continue;
                }
                root = parseObj(roomResp);
                rule = root != null ? root.optJSONObject("interactionRule") : null;
                userInfo = root != null ? root.optJSONObject("userInfo") : null;
            } else {
                String outsideResp = JingTanBlessingRpcCall.queryGuestCottageOutside(friendUid, friend.avatar);
                if (!isBizSuccess(outsideResp)) {
                    Log.record("鲸探祈福👣进入好友家园失败[" + friend.display() + "]");
                    TimeUtil.sleep(500);
                    continue;
                }
                root = parseObj(outsideResp);
                pondInfo = root != null ? root.optJSONObject("pondInfo") : null;
                rule = pondInfo != null ? pondInfo.optJSONObject("interactionRule") : null;
                if (rule == null && root != null) {
                    rule = root.optJSONObject("interactionRule");
                }
                userInfo = root != null ? root.optJSONObject("userInfo") : null;
            }
            // 日志显示优先用支付宝好友昵称（UserIdMap.showName，好友列表里看到的名字），
            // 不被客态家园/小屋返回的鲸探昵称（“藏家_xxx”）覆盖；仅当支付宝昵称缺失时才用鲸探昵称兜底。
            if (userInfo != null) {
                String nick = userInfo.optString("nickname", "");
                if (!nick.isEmpty() && friend.name.isEmpty()) {
                    friend.name = nick;
                }
                String av = userInfo.optString("avatar", "");
                if (!av.isEmpty()) {
                    friend.avatar = av;
                }
            }
            String disp = friend.display();
            boolean canClean = rule != null && rule.has("canClean")
                    ? rule.optBoolean("canClean", false)
                    : (scene != null && scene.optBoolean("canClean", false));
            boolean canPlay = rule != null && rule.has("canPlay")
                    ? rule.optBoolean("canPlay", false)
                    : (scene != null && scene.optBoolean("canPlay", false));
            int playLeft = rule != null && rule.has("playLeftNum")
                    ? rule.optInt("playLeftNum", 0)
                    : (canPlay ? 1 : 0);
            // 界面/服务端下发的单好友点水面次数（抓包 finishPlayTime=9）；优先取服务端返回，缺失才用默认 9
            int playTimes = DEFAULT_VISIT_PLAY_TIMES;
            if (rule != null && rule.has("finishPlayTime")) {
                playTimes = rule.optInt("finishPlayTime", DEFAULT_VISIT_PLAY_TIMES);
            } else if (scene != null && scene.has("finishPlayTime")) {
                playTimes = scene.optInt("finishPlayTime", DEFAULT_VISIT_PLAY_TIMES);
            }
            if (playTimes <= 0) {
                playTimes = DEFAULT_VISIT_PLAY_TIMES;
            }
            // 好友家喂鱼：nftId 取 pondInfo.friendGrowInfo.nftId，canFeedFish/feedFishLeftNum 控制次数，
            // foodType 按 small/middle/bigFeedNumCount 选（抓包手动喂鱼用 SMALL，响应 goodwillIncr=3）
            String friendPondNftId = "";
            JSONObject friendGrow = pondInfo != null ? pondInfo.optJSONObject("friendGrowInfo") : null;
            if (friendGrow == null && pondInfo != null) {
                friendGrow = pondInfo.optJSONObject("growInfo");
            }
            if (friendGrow != null) {
                friendPondNftId = friendGrow.optString("nftId", "");
            }
            boolean canFeedFish = rule != null && rule.has("canFeedFish")
                    ? rule.optBoolean("canFeedFish", false)
                    : (scene != null && scene.optBoolean("canFeedFish", false));
            int feedLeft = rule != null ? rule.optInt("feedFishLeftNum", 0) : 0;
            String feedFoodType = pickGuestFeedFoodType(rule);

            // 清扫：CleanRoom 场景（无 interactScene 时按 canClean 兜底）；H5 点 5 次本地累计后只提交 1 次，
            // 善念奖励随清扫成功直接到账；不调用 blessGuestInteractInform（无免打扰开关，会触发好友提醒）。
            int cleanIncr = 0;
            int cleanTimes = 0;
            boolean shouldClean = cleanScene || (interactScene.isEmpty() && canClean);
            if (shouldClean && canClean) {
                for (int attempt = 0; attempt < VISIT_CLEAN_TIMES; attempt++) {
                    String r = JingTanBlessingRpcCall.blessGuestCottageClean(friendUid);
                    JSONObject jo = parseObj(r);
                    if (!isBizSuccess(jo)) {
                        int code = jo != null ? jo.optInt("bizStatusCode", 0) : 0;
                        Log.i("鲸探祈福🧹好友[" + disp + "]清扫失败 code=" + code + " " + clipValue(r));
                        TimeUtil.sleep(800);
                        continue;
                    }
                    int incr = jo.optInt("goodwillIncr", 0);
                    cleanTimes++;
                    cleanIncr += incr;
                    cleaned++;
                    Log.i("鲸探祈福🧹好友[" + disp + "]清扫成功，善念+" + incr);
                    TimeUtil.sleep(800);
                }
            }

            // 点水面：2026-12-29 抓包 blessGuestPlayArtifact 成功（playTimes=finishPlayTime=9，善念+3）。
            // 按 interactScene 分流：池塘场景点水面；CleanRoom 场景不点水面。无 interactScene 时按 canPlay 兜底。
            int playIncr = 0;
            boolean playSuccess = false;
            boolean shouldPlay = interactScene.isEmpty() ? canPlay : !cleanScene;
            if (shouldPlay && canPlay && !ENABLE_GUEST_PLAY_SUBMIT) {
                if (!playPauseLogged) {
                    playPauseLogged = true;
                    Log.i("鲸探祈福👣点水面自动提交已暂停（避免758304触发账号风控）");
                }
            } else if (shouldPlay && canPlay && playRiskBlocked) {
                Log.i("鲸探祈福👣好友[" + disp + "]本轮点水面已停止，跳过剩余好友点水面");
            } else if (shouldPlay && canPlay) {
                // 22:26/22:27 手动成功 playMillisecond 分别为 10198/3291/14760ms，
                // 覆盖 3~15 秒；按 9 次点击折算每次都有一段随机停顿，避免固定过快/过慢。
                int playMs = Math.max(2800, playTimes * (350 + (int) (Math.random() * 1300)));
                int seq = new java.util.Random().nextInt();
                String pr = JingTanBlessingRpcCall.blessGuestPlayArtifact(
                        friendUid, playTimes, playMs, seq, normalizePlayAvatar(friend.avatar));
                if (pr == null || pr.isEmpty()) {
                    playRiskBlocked = true;
                    Log.i("鲸探祈福👣未检测到已打开的鲸探H5页面，本轮跳过点水面（不拉起页面、不发请求）");
                } else {
                    JSONObject pj = parseObj(pr);
                    if (isBizSuccess(pj)) {
                        playIncr = pj.optInt("goodwillIncr", 0);
                        playSuccess = true;
                        played++;
                        playGoodwill += playIncr;
                        Log.i("鲸探祈福👣好友[" + disp + "]点水面成功(playTimes=" + playTimes
                                + ",playMs=" + playMs + ")，善念+" + playIncr);
                    } else {
                        int code = pj != null ? pj.optInt("bizStatusCode", 0) : 0;
                        Log.i("鲸探祈福👣好友[" + disp + "]点水面失败 code=" + code + " " + clipValue(pr));
                        if (code == 758304) {
                            playRiskBlocked = true;
                            Log.record("鲸探祈福👣点水面返回758304，本轮停止继续点水面（避免连续触发风控）");
                        }
                    }
                }
                TimeUtil.sleep(800);
            } else if (cleanScene && interactScene.contains("CleanRoom")) {
                Log.i("鲸探祈福👣好友[" + disp + "]场景=" + interactScene + "，仅清扫不点水面");
            }

            // 好友家喂鱼（blessGuestFeedFish，canFeedFish && feedFishLeftNum>0 才操作）
            int feedIncr = 0;
            if (!cleanScene && canFeedFish && feedLeft > 0
                    && !friendPondNftId.isEmpty() && !feedFoodType.isEmpty()) {
                String fr = JingTanBlessingRpcCall.blessGuestFeedFish(
                        friendUid, friendPondNftId, "COMMON_FEED_FISH", feedFoodType);
                if (isBizSuccess(fr)) {
                    JSONObject fj = parseObj(fr);
                    feedIncr = fj != null ? fj.optInt("goodwillIncr", 0) : 0;
                    if (feedIncr > 0) {
                        fed++;
                        feedGoodwill += feedIncr;
                    }
                } else {
                    Log.i("鲸探祈福👣好友[" + disp + "]喂鱼失败: " + clipValue(fr));
                }
                TimeUtil.sleep(800);
            }

            StringBuilder acts = new StringBuilder();
            if (cleanTimes > 0) {
                acts.append("清扫成功善念+").append(cleanIncr);
            }
            if (playSuccess) {
                if (acts.length() > 0) {
                    acts.append("，");
                }
                acts.append("点水面").append(playTimes).append("次善念+").append(playIncr);
            }
            if (feedIncr > 0) {
                if (acts.length() > 0) {
                    acts.append("，");
                }
                acts.append("喂鱼[").append(feedFoodType).append("]善念+").append(feedIncr);
            }
            if (acts.length() > 0 && (cleanIncr > 0 || playIncr > 0 || feedIncr > 0)) {
                Log.other("鲸探祈福👣拜访好友[" + disp + "]" + acts);
            } else if (acts.length() > 0) {
                Log.record("鲸探祈福👣拜访好友[" + disp + "]" + acts
                        + "（今日善念次数已用完，已标记已祈福）");
            } else {
                Log.i("鲸探祈福👣好友[" + disp + "]未完成(canClean=" + canClean
                        + ",canPlay=" + canPlay + ",playLeftNum=" + playLeft
                        + ",canFeedFish=" + canFeedFish + ",feedFishLeftNum=" + feedLeft
                        + ",foodType=" + feedFoodType + ",nftId=" + friendPondNftId + ")");
            }
            TimeUtil.sleep(500);
        }
        Log.record("鲸探祈福👣好友列表处理完毕：拜访" + visited + "位，清扫" + cleaned + "位，点水面"
                + played + "位(善念+" + playGoodwill + ")，喂鱼" + fed + "次(善念+" + feedGoodwill + ")");
    }

    /**
     * 点水面提交的 alipayAvatar 对齐 H5 抓包格式：好友头像取 160x160 缩略图、http 协议
     * （手动成功请求为 http://tfs.alipayobjects.com/images/partner/xxx_160X160）。
     * 不改写非支付宝域名头像，避免拼出无效地址。
     */
    private static String normalizePlayAvatar(String url) {
        if (url == null || url.isEmpty()) {
            return "";
        }
        String s = url;
        if (s.startsWith("https://tfs.alipayobjects.com/")) {
            s = "http://" + s.substring("https://".length());
        } else if (s.startsWith("https://tfs.alipay.com/")) {
            s = "http://" + s.substring("https://".length());
        }
        if ((s.startsWith("http://tfs.alipayobjects.com/") || s.startsWith("http://tfs.alipay.com/"))
                && !s.contains("_160X160")) {
            s = s + "_160X160";
        }
        return s;
    }

    /**
     * 好友家喂鱼选鱼食档位：interactionRule 的 small/middle/bigFeedNumCount（及限时档位）>0 即可用，
     * 优先普通 SMALL/MIDDLE/BIG（抓包手动喂鱼用 SMALL）。
     */
    private static String pickGuestFeedFoodType(JSONObject rule) {
        if (rule == null) {
            return "";
        }
        if (rule.optInt("smallFeedNumCount", 0) > 0) {
            return "SMALL";
        }
        if (rule.optInt("middleFeedNumCount", 0) > 0) {
            return "MIDDLE";
        }
        if (rule.optInt("bigFeedNumCount", 0) > 0) {
            return "BIG";
        }
        if (rule.optInt("smallTimeLimitedFeedNumCount", 0) > 0) {
            return "SMALL_TIME_LIMIT";
        }
        if (rule.optInt("middleTimeLimitedFeedNumCount", 0) > 0) {
            return "MIDDLE_TIME_LIMIT";
        }
        if (rule.optInt("bigTimeLimitedFeedNumCount", 0) > 0) {
            return "BIG_TIME_LIMIT";
        }
        return "";
    }

    /**
     * 取可拜访的鲸探好友列表（对齐 H5 好友列表，2026-12-29 抓包确认字段）：
     * 支付宝好友 uid（UserIdMap 全量，森林好友榜兜底）→ pageQueryBlessFriendRank 按 pageSize=10 翻页到 hasNext=false；
     * 区分规则：
     *   去拜访 = friendType="BLESS_FRIEND" &amp;&amp; bBlessUser=true &amp;&amp; bBlessV2User=true &amp;&amp; hasInteract=false；
     *   已祈福 = 同上且 hasInteract=true；
     *   送祝福/邀请开通 = friendType="NORMAL_FRIEND" &amp;&amp; bBlessUser=false &amp;&amp; bBlessV2User=false（不操作）。
     * 昵称/头像优先从 UserIdMap 取，访问时再用客态家园/小屋 userInfo 补全。
     */
    private List<VisitFriend> queryVisitFriendUids() {
        List<VisitFriend> friends = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        JSONArray alipayUids = queryAlipayFriendUids();
        if (alipayUids.length() == 0) {
            return friends;
        }
        int total = 0, alreadyInteracted = 0, sendWish = 0, otherSkipped = 0;
        try {
            for (int page = 1; page <= FRIEND_RANK_MAX_PAGES; page++) {
                String resp = JingTanBlessingRpcCall.pageQueryBlessFriendRank(
                        alipayUids, page, FRIEND_RANK_PAGE_SIZE);
                if (!isBizSuccess(resp)) {
                    Log.i("鲸探祈福👣好友榜第" + page + "页查询失败: " + clipValue(resp));
                    break;
                }
                JSONObject jo = parseObj(resp);
                JSONArray arr = jo != null ? jo.optJSONArray("friendList") : null;
                if (arr == null || arr.length() == 0) {
                    break;
                }
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject it = arr.optJSONObject(i);
                    if (it == null) {
                        continue;
                    }
                    String id = it.optString("userId", "");
                    if (id.isEmpty() || !seen.add(id)) {
                        continue;
                    }
                    total++;
                    String alipayUid = it.optString("alipayUserId", "");
                    String name = alipayNickNames.get(alipayUid);
                    String avatar = alipayAvatars.get(alipayUid);
                    String disp = (name == null || name.isEmpty()) ? id : name;
                    String friendType = it.optString("friendType", "");
                    boolean bBlessUser = it.optBoolean("bBlessUser", false);
                    boolean bBlessV2User = it.optBoolean("bBlessV2User", false);
                    boolean hasInteract = it.optBoolean("hasInteract", false);
                    boolean blessFriend = "BLESS_FRIEND".equals(friendType) || (bBlessUser && bBlessV2User);
                    if (!blessFriend) {
                        // NORMAL_FRIEND / bBlessUser=false 是邀请开通祈福（H5 显示“送祝福”），不互动
                        sendWish++;
                        Log.i("鲸探祈福👣跳过送祝福/未开通好友[" + disp + "](friendType=" + friendType
                                + ",bBlessUser=" + bBlessUser + ",bBlessV2User=" + bBlessV2User + ")");
                        continue;
                    }
                    if (hasInteract) {
                        // 今日已拜访/已祈福
                        alreadyInteracted++;
                        continue;
                    }
                    if (!bBlessUser || !bBlessV2User) {
                        otherSkipped++;
                        Log.i("鲸探祈福👣跳过好友[" + disp + "](friendType=" + friendType
                                + ",bBlessUser=" + bBlessUser + ",bBlessV2User=" + bBlessV2User
                                + ",hasInteract=" + hasInteract + ")");
                        continue;
                    }
                    friends.add(new VisitFriend(id, alipayUid, name, avatar));
                }
                if (!jo.optBoolean("hasNext", false)) {
                    break;
                }
                TimeUtil.sleep(300);
            }
            Log.record("鲸探祈福👣好友榜识别：共" + total + "位，去拜访" + friends.size()
                    + "位，已祈福" + alreadyInteracted + "位，送祝福/未开通" + sendWish
                    + "位" + (otherSkipped > 0 ? "，其他跳过" + otherSkipped + "位" : ""));
            if (friends.isEmpty()) {
                String resp2 = JingTanBlessingRpcCall.queryGuideInteractFriend("cottage", alipayUids);
                if (isBizSuccess(resp2)) {
                    JSONObject root = parseObj(resp2);
                    JSONObject bf = root != null ? root.optJSONObject("blessFriend") : null;
                    String id = bf != null ? bf.optString("userId", "") : "";
                    String alipayUid = bf != null ? bf.optString("alipayUserId", "") : "";
                    if (!id.isEmpty()) {
                        friends.add(new VisitFriend(id, alipayUid,
                                alipayNickNames.get(alipayUid), alipayAvatars.get(alipayUid)));
                    }
                } else {
                    Log.i("鲸探祈福👣引导好友查询失败: " + clipValue(resp2));
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        return friends;
    }

    /**
     * 支付宝好友 uid 列表：H5 侧通过 AlipayJSBridge "APSocialNebulaPlugin.queryMyFriends" 获取全部支付宝好友。
     * 后台优先读项目已有的支付宝好友本地缓存 UserIdMap（由 AliAccountDaoOp.getAllFriends 加载，含全部支付宝好友），
     * 这样 pageQueryBlessFriendRank 才能返回完整好友列表里的所有“去拜访”好友；
     * 缓存为空时兜底用森林能量排行榜好友列表（queryEnergyRanking）。
     */
    private JSONArray queryAlipayFriendUids() {
        JSONArray arr = new JSONArray();
        alipayNickNames.clear();
        alipayAvatars.clear();
        try {
            String selfUid = ApplicationHook.getUserId();
            try {
                for (UserEntity user : UserIdMap.getUserEntityCollection()) {
                    if (user == null) {
                        continue;
                    }
                    String uid = user.getUserId();
                    if (uid == null || uid.isEmpty() || uid.equals(selfUid)) {
                        continue;
                    }
                    String name = user.getShowName();
                    if (name == null || name.isEmpty()) {
                        name = user.getNickName();
                    }
                    if (name != null && !name.isEmpty()) {
                        alipayNickNames.put(uid, name);
                    }
                    String avatar = user.getHeadImageUrl();
                    if (avatar != null && !avatar.isEmpty()) {
                        alipayAvatars.put(uid, avatar);
                    }
                    if (arr.length() >= 1000) {
                        break;
                    }
                    boolean dup = false;
                    for (int j = 0; j < arr.length(); j++) {
                        if (uid.equals(arr.optString(j))) {
                            dup = true;
                            break;
                        }
                    }
                    if (!dup) {
                        arr.put(uid);
                    }
                }
            } catch (Throwable t) {
                Log.printStackTrace(TAG, t);
            }
            if (arr.length() > 0) {
                Log.i("鲸探祈福👣支付宝好友uid数=" + arr.length());
                return arr;
            }
            String resp = AntForestRpcCall.queryEnergyRanking();
            if (resp == null || resp.isEmpty()) {
                return arr;
            }
            JSONObject jo = new JSONObject(resp);
            JSONArray list = jo.optJSONArray("totalDatas");
            if (list == null) {
                list = jo.optJSONArray("friendRanking");
            }
            if (list != null) {
                for (int i = 0; i < list.length() && arr.length() < 500; i++) {
                    JSONObject it = list.optJSONObject(i);
                    if (it == null) {
                        continue;
                    }
                    String uid = it.optString("userId", "");
                    if (uid.isEmpty() || uid.equals(selfUid)) {
                        continue;
                    }
                    boolean dup = false;
                    for (int j = 0; j < arr.length(); j++) {
                        if (uid.equals(arr.optString(j))) {
                            dup = true;
                            break;
                        }
                    }
                    if (!dup) {
                        arr.put(uid);
                    }
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        return arr;
    }

    // ---------- 挂签 ----------

    private void doHangStick() {
        // 挂签 hangBlessStick 入参未实现（12-28 中午前 record 全部失败），先停用不发请求。
        Log.i("鲸探祈福🎏挂签功能未实现，跳过");
    }

    // ==================== 静心室（敲一敲、盘一盘、烧香） ====================

    /**
     * 静心室任务编排：从 queryCottageRoom 的 cottageMediationRoom.artifactList 取法器
     * （MUYU 敲一敲、ROSARY 盘一盘，含各自 nftId），逐个 queryBlessArtifactInfo 取
     * blessArtifactInfo.interactionRule（curGoodwill/goodwillLimit/curTimes/goodWillTimes），
     * 已到上限或无下一奖励档则跳过；否则按 goodWillTimes 下一档差值一次 playTimes 完成：
     * 按 H5 抓包先调 blessPlayArtifact(type=HEARTBEAT, playTimes=差值, goodwillScore=1)（跨过奖励档时
     * H5 传 goodwillScore=1，响应 goodwillIncr=1），成功后再调 blessPlayArtifact(type=END_UP, playTimes=0)
     * 收尾。
     * 冥想（startMeditation/completedMeditation）：2027-01-01 手动抓包补齐，由 {@link #doMeditationPractice()}
     * 每日每账号完成一次，并推进任务「进入小筑参与冥想」（FINISH_MEDIATION）。
     * 注：烧香已拆到「中堂」开关（{@link #doIncenseActivity()}），聚宝阁收善念已拆到「藏宝阁」开关（{@link #doTreasureRoom()}）。
     */
    private boolean doMeditation() {
        // 冥想不依赖 queryCottageRoom，静心室信息查询失败也尝试完成每日冥想
        boolean practiced = false;
        try {
            practiced = doMeditationPractice();
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        String roomResp = JingTanBlessingRpcCall.queryCottageRoom();
        if (!isBizSuccess(roomResp)) {
            Log.record("鲸探祈福🎐静心室信息查询失败: " + clipValue(roomResp));
            return practiced;
        }
        JSONObject jo = parseObj(roomResp);
        JSONObject room = jo != null ? jo.optJSONObject("cottageMediationRoom") : null;
        JSONArray artifacts = room != null ? room.optJSONArray("artifactList") : null;
        if (artifacts == null || artifacts.length() == 0) {
            Log.record("鲸探祈福🎐静心室无可用法器，跳过");
            return practiced;
        }
        int ok = 0;
        // 敲木鱼/转念珠 blessPlayArtifact 在 12-28 中午前 record 中全部失败/未完成，按未实现先停用。
        boolean enableArtifactInteract = false;
        for (int i = 0; enableArtifactInteract && i < artifacts.length(); i++) {
            JSONObject it = artifacts.optJSONObject(i);
            if (it == null) {
                continue;
            }
            String type = it.optString("artifactType", "");
            String nftId = it.optString("nftId", "");
            String name = "MUYU".equals(type) ? "敲一敲" : ("ROSARY".equals(type) ? "盘一盘" : type);
            if (type.isEmpty() || nftId.isEmpty()) {
                Log.i("鲸探祈福🎐" + name + "缺少 nftId 跳过");
                continue;
            }
            String infoResp = JingTanBlessingRpcCall.queryBlessArtifactInfo(type, nftId);
            if (!isBizSuccess(infoResp)) {
                Log.i("鲸探祈福🎐" + name + "信息查询失败: " + clipValue(infoResp));
                continue;
            }
            // 抓包：queryBlessArtifactInfo 的 curGoodwill/goodwillLimit/curTimes/goodWillTimes
            // 都在 blessArtifactInfo.interactionRule 里（不在顶层）；到上限后 blessPlayArtifact
            // 仍返回 10000 但 goodwillIncr=0，需提前判断跳过。
            JSONObject info = parseObj(infoResp);
            JSONObject infoObj = info != null ? info.optJSONObject("blessArtifactInfo") : null;
            JSONObject rule = infoObj != null ? infoObj.optJSONObject("interactionRule") : null;
            if (rule == null && info != null) {
                rule = info.optJSONObject("interactionRule");
            }
            int curGoodwill = rule != null ? rule.optInt("curGoodwill", -1) : -1;
            int goodwillLimit = rule != null ? rule.optInt("goodwillLimit", -1) : -1;
            int curTimes = rule != null ? rule.optInt("curTimes", 0) : 0;
            if (curGoodwill >= 0 && goodwillLimit > 0 && curGoodwill >= goodwillLimit) {
                Log.record("鲸探祈福🎐" + name + "今日善念已达上限(" + curGoodwill + "/" + goodwillLimit
                        + "，已互动" + curTimes + "次)，跳过");
                continue;
            }
            // 按 goodWillTimes 奖励档算到下一档还差几次（如念珠 curTimes=21、下一档 28 → 再转 7 次）
            int playTimes = nextMilestoneDelta(rule, type);
            if (playTimes <= 0) {
                Log.record("鲸探祈福🎐" + name + "已过全部奖励档(curTimes=" + curTimes
                        + ")，无下一善念奖励，跳过");
                continue;
            }
            // 对齐 H5 抓包（gyr 22:46 念珠）：先 HEARTBEAT 上报本次转动次数（跨档时 goodwillScore=1，
            // 响应即带 goodwillIncr/curTimes/curGoodwill），再用 END_UP playTimes=0 收尾。
            int seq = (int) (Math.random() * Integer.MAX_VALUE);
            // 稳定 APK 逻辑：playMillisecond = playTimes * 635
            int playMs = playTimes * 635;
            String r = JingTanBlessingRpcCall.blessPlayArtifact(
                    nftId, playTimes, 1, playMs, "HEARTBEAT", seq);
            if (isBizSuccess(r)) {
                JSONObject rj = parseObj(r);
                int incr = rj != null ? rj.optInt("goodwillIncr", 0) : 0;
                int cur = rj != null ? rj.optInt("curGoodwill", -1) : -1;
                int lim = rj != null ? rj.optInt("goodwillLimit", -1) : -1;
                int times = rj != null ? rj.optInt("curTimes", -1) : -1;
                if (incr > 0) {
                    ok++;
                    Log.other("鲸探祈福🎐" + name + "完成(" + playTimes + "次)，善念+" + incr
                            + "（" + cur + "/" + lim + "，累计" + times + "次）");
                } else {
                    Log.record("鲸探祈福🎐" + name + "无善念增量（" + cur + "/" + lim
                            + "，累计" + times + "次，已达今日上限或未到奖励档）");
                }
                TimeUtil.sleep(500);
                int endMs = 800 + (int) (Math.random() * 1200);
                String endResp = JingTanBlessingRpcCall.blessPlayArtifact(
                        nftId, 0, 0, endMs, "END_UP", (int) (Math.random() * Integer.MAX_VALUE));
                if (!isBizSuccess(endResp)) {
                    Log.i("鲸探祈福🎐" + name + "END_UP收尾失败: " + clipValue(endResp));
                }
            } else {
                Log.i("鲸探祈福🎐" + name + "互动失败: " + clipValue(r));
            }
            TimeUtil.sleep(1500);
        }
        if (ok == 0) {
            Log.i("鲸探祈福🎐静心室法器互动(敲木鱼/转念珠)未启用，跳过（仅冥想）");
        }
        return ok > 0 || practiced;
    }

    /**
     * 藏宝阁(聚宝阁)收善念（独立开关 jingTanBlessingTreasure）：
     * queryCottageRoom.cottageTreasureRoom.treasureShelves 中 unclaimedGoodwill>0 的供位调 batchClaimSlotsGoodWill。
     */
    private void doTreasureRoom() {
        String roomResp = JingTanBlessingRpcCall.queryCottageRoom();
        if (!isBizSuccess(roomResp)) {
            Log.record("鲸探祈福🏺藏宝阁信息查询失败: " + clipValue(roomResp));
            return;
        }
        JSONObject jo = parseObj(roomResp);
        doTreasureRoomClaim(jo);
        // 前 5 个空置供位自动摆放背包里可摆放的藏品（2027-01-01 手动抓包补齐）
        int placed = doTreasureRoomAutoPlace(jo);
        // 摆放完成后重新查询一次藏宝阁，输出摆放后的藏品情况记录
        if (placed > 0) {
            String afterResp = JingTanBlessingRpcCall.queryCottageRoom();
            if (isBizSuccess(afterResp)) {
                logTreasureSlotsRecord(parseObj(afterResp));
                return;
            }
        }
        logTreasureSlotsRecord(jo);
    }

    /**
     * 藏宝阁前 5 个空置供位自动摆放可摆放藏品（2027-01-01 手动抓包）：
     * 1) queryCottageRoom.cottageTreasureRoom.treasureShelves 中 1 号柜已占用的 slotIndex；
     * 2) 在 slotIndex 1~5 中取未占用的空位（升序，即前五个空置位置）；
     * 3) pageQueryBlessBackpack(subCategory=QIFU_TREASURE_BLESSING_GIFT) 取背包藏品，
     *    backpackButton.clickStatus=true 且 statusLabel!=SHOW_ING 视为可摆放；
     * 4) 按空位顺序调 operateTreasureRoomShelfSlotAsset(operateType=PLACE，需 jsonUa) 摆放，
     *    响应 bizStatusCode=10000 即成功（goodwillIncr=0）。
     *
     * @return 本次成功摆放数量
     */
    private int doTreasureRoomAutoPlace(JSONObject roomResp) {
        JSONObject treasure = roomResp != null ? roomResp.optJSONObject("cottageTreasureRoom") : null;
        JSONArray shelves = treasure != null ? treasure.optJSONArray("treasureShelves") : null;
        int shelfId = 1;
        Set<Integer> occupied = new HashSet<>();
        if (shelves != null) {
            for (int i = 0; i < shelves.length(); i++) {
                JSONObject shelf = shelves.optJSONObject(i);
                if (shelf == null) {
                    continue;
                }
                String sid = shelf.optString("shelfId", "");
                if (!sid.isEmpty()) {
                    try {
                        shelfId = Integer.parseInt(sid);
                    } catch (Throwable ignored) {
                    }
                }
                JSONArray slots = shelf.optJSONArray("shelfSlots");
                if (slots == null) {
                    continue;
                }
                for (int j = 0; j < slots.length(); j++) {
                    JSONObject slot = slots.optJSONObject(j);
                    if (slot != null && !slot.optString("assetId", "").isEmpty()) {
                        occupied.add(slot.optInt("slotIndex", j + 1));
                    }
                }
                break;
            }
        }
        List<Integer> emptySlots = new ArrayList<>();
        for (int i = 1; i <= TREASURE_SHELF_SLOT_MAX; i++) {
            if (!occupied.contains(i)) {
                emptySlots.add(i);
            }
        }
        if (emptySlots.isEmpty()) {
            Log.i("鲸探祈福🏺藏宝阁前" + TREASURE_SHELF_SLOT_MAX + "个供位已放满，跳过自动摆放");
            return 0;
        }
        String packResp = JingTanBlessingRpcCall.pageQueryBlessTreasureBackpack();
        JSONObject pack = parseObj(packResp);
        if (!isBizSuccess(pack)) {
            Log.i("鲸探祈福🏺藏宝阁背包查询失败: " + clipValue(packResp));
            return 0;
        }
        JSONObject page = pack != null ? pack.optJSONObject("backpackAssetPage") : null;
        JSONArray assetList = page != null ? page.optJSONArray("backpackAssetList") : null;
        List<JSONObject> placeable = new ArrayList<>();
        if (assetList != null) {
            for (int i = 0; i < assetList.length(); i++) {
                JSONObject asset = assetList.optJSONObject(i);
                if (asset == null || asset.optString("assetId", "").isEmpty()) {
                    continue;
                }
                JSONObject btn = asset.optJSONObject("backpackButton");
                boolean clickable = btn != null && btn.optBoolean("clickStatus", false);
                String statusLabel = asset.optString("statusLabel", "");
                if (clickable && !"SHOW_ING".equals(statusLabel)) {
                    placeable.add(asset);
                }
            }
        }
        if (placeable.isEmpty()) {
            Log.i("鲸探祈福🏺藏宝阁暂无可摆放藏品，跳过自动摆放");
            return 0;
        }
        int ok = 0;
        for (int k = 0; k < emptySlots.size() && k < placeable.size(); k++) {
            int slotIndex = emptySlots.get(k);
            JSONObject asset = placeable.get(k);
            String assetId = asset.optString("assetId", "");
            String assetType = asset.optString("assetType", "NFT");
            String assetName = asset.optString("assetName", "");
            String resp = JingTanBlessingRpcCall.operateTreasureRoomShelfSlotAsset(
                    shelfId, slotIndex, assetId, assetType, "BLESSING_SLOT", "PLACE", null);
            if (isBizSuccess(resp)) {
                ok++;
                Log.other("鲸探祈福🏺藏宝阁自动摆放成功：供位" + slotIndex + "「" + assetName + "」");
            } else {
                Log.i("鲸探祈福🏺藏宝阁自动摆放失败(供位" + slotIndex + "「" + assetName + "」): " + clipValue(resp));
            }
            TimeUtil.sleep(700);
        }
        if (ok > 0) {
            Log.record("鲸探祈福🏺藏宝阁自动摆放完成，共摆放" + ok + "个藏品");
        }
        return ok;
    }

    /**
     * 藏宝阁供位藏品的善念累积周期（毫秒）。
     * 抓包样本（12-27~01-01，GRAY「“吉寿康宁”马」）：assetPlacedBeginTime 起每满 24 小时可收 1 善念
     * （12-27 13:01:50 放置 → 12-28 17:57 unclaimed=1；12-29 13:01:50 → 01-01 14:14 unclaimed=3）。
     * 其它评级尚未抓到样本，暂按 24 小时处理，后续按实际抓包调整。
     */
    private static long treasureGoodwillCycleMs(String acLevel) {
        return 24L * 60 * 60 * 1000;
    }

    /** 输出藏宝阁供位藏品情况记录：藏品名称/评级/已放置时长/当前可收善念/距下次可收善念等待时间。 */
    private void logTreasureSlotsRecord(JSONObject roomResp) {
        JSONObject treasure = roomResp != null ? roomResp.optJSONObject("cottageTreasureRoom") : null;
        JSONArray shelves = treasure != null ? treasure.optJSONArray("treasureShelves") : null;
        if (shelves == null || shelves.length() == 0) {
            Log.record("鲸探祈福🏺藏宝阁暂无已放置藏品");
            return;
        }
        long now = System.currentTimeMillis();
        // 按供位顺序收集藏品名称，并取所有藏品中最近一次可收善念的等待时间
        Map<Integer, String> namesBySlot = new java.util.TreeMap<>();
        long minWait = Long.MAX_VALUE;
        for (int i = 0; i < shelves.length(); i++) {
            JSONObject shelf = shelves.optJSONObject(i);
            if (shelf == null) {
                continue;
            }
            JSONArray slots = shelf.optJSONArray("shelfSlots");
            if (slots == null) {
                continue;
            }
            for (int j = 0; j < slots.length(); j++) {
                JSONObject slot = slots.optJSONObject(j);
                if (slot == null) {
                    continue;
                }
                String name = slot.optString("assetName", "");
                if (name.isEmpty()) {
                    continue;
                }
                int slotIndex = slot.optInt("slotIndex", j + 1);
                namesBySlot.put(slotIndex, name);
                long placed = slot.optLong("assetPlacedBeginTime", 0L);
                if (placed > 0) {
                    int unclaimed = slot.optInt("unclaimedGoodwill", 0);
                    long cycle = treasureGoodwillCycleMs(slot.optString("acLevel", ""));
                    long nextTime = placed + cycle * (unclaimed + 1);
                    long wait = Math.max(0, nextTime - now);
                    if (wait < minWait) {
                        minWait = wait;
                    }
                }
            }
        }
        if (namesBySlot.isEmpty()) {
            Log.record("鲸探祈福🏺藏宝阁暂无已放置藏品");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (String name : namesBySlot.values()) {
            if (sb.length() > 0) {
                sb.append("、");
            }
            sb.append("[").append(name).append("]");
        }
        if (minWait == Long.MAX_VALUE) {
            Log.record("鲸探祈福🏺藏宝阁放置" + sb + " 最近可收善念时间未知");
        } else if (minWait == 0) {
            Log.record("鲸探祈福🏺藏宝阁放置" + sb + " 现在可收善念");
        } else {
            Log.record("鲸探祈福🏺藏宝阁放置" + sb + " 最近可收善念还需" + formatWaitDuration(minWait));
        }
    }

    /** 将毫秒时长格式化为「X天X小时X分」（不足 1 分显示 0分）。 */
    private static String formatWaitDuration(long ms) {
        long totalMinutes = Math.max(0, ms) / 60000L;
        long days = totalMinutes / (24 * 60);
        long hours = (totalMinutes % (24 * 60)) / 60;
        long minutes = totalMinutes % 60;
        StringBuilder sb = new StringBuilder();
        if (days > 0) {
            sb.append(days).append("天");
        }
        if (hours > 0 || days > 0) {
            sb.append(hours).append("小时");
        }
        sb.append(minutes).append("分");
        return sb.toString();
    }

    /**
     * 中堂烧香（独立开关 jingTanBlessingIncense）：
     * queryCottageRoom.cottageCenter.hasBurnIncense / burnIncenseStartTime~EndTime 判断后调 blessBurnIncense（善念+3）。
     */
    private void doIncenseActivity() {
        String roomResp = JingTanBlessingRpcCall.queryCottageRoom();
        if (!isBizSuccess(roomResp)) {
            Log.record("鲸探祈福🏠中堂信息查询失败: " + clipValue(roomResp));
            return;
        }
        doBurnIncense(parseObj(roomResp));
    }

    /**
     * 静心室冥想（2027-01-01 手动抓包，每日每账号完成一次）：
     * 1) fetchMeditationConfigList 取服务端返回的第一个冥想项（meditationConfigList[0].optionList[0]）；
     * 2) startMeditation(meditationId) 拿 meditationRecord{initHash,recordId,startTime}；
     * 3) 等待音频时长（+2 秒余量）后 completedMeditation(recordId, trackTime, finalHash)，
     *    finalHash = sha256(initHash + recordId + trackTime)，成功响应 goodwillIncr=10；
     * 4) 成功后写入当天标记（按支付宝账号 uid 区分，避免切号串用），当天后续轮次直接跳过。
     *
     * @return 今日冥想已完成（含本轮刚完成或此前已完成）返回 true，失败返回 false
     */
    private boolean doMeditationPractice() {
        String account = ApplicationHook.getUserId();
        String key = MEDITATION_DONE_PREFIX + (account == null ? "" : account);
        String today = TimeUtil.getDateStr();
        if (today.equals(loadMeditationDoneDay(key))) {
            Log.i("鲸探祈福🎐今日已完成冥想，跳过");
            return true;
        }
        // 善念未满 1000 的账号无法参与冥想（服务端会返回 31814 系统繁忙），提前判断跳过
        if (mainTotalGoodwill >= 0 && mainTotalGoodwill < MEDITATION_MIN_GOODWILL) {
            Log.i("鲸探祈福🎐善念不足" + MEDITATION_MIN_GOODWILL + "(当前" + mainTotalGoodwill + ")，无法冥想，跳过");
            return false;
        }
        String cfgResp = JingTanBlessingRpcCall.fetchMeditationConfigList();
        JSONObject cfg = parseObj(cfgResp);
        if (!isBizSuccess(cfg)) {
            Log.i("鲸探祈福🎐冥想配置查询失败: " + clipValue(cfgResp));
            return false;
        }
        // 默认使用服务端返回的第一个冥想（meditationConfigList[0].optionList 的第一个有效项）
        String meditationId = "";
        String meditationType = "";
        int durationSec = 0;
        JSONArray configs = cfg.optJSONArray("meditationConfigList");
        if (configs != null) {
            for (int i = 0; i < configs.length() && meditationId.isEmpty(); i++) {
                JSONObject c = configs.optJSONObject(i);
                if (c == null) {
                    continue;
                }
                String type = c.optString("meditationType", "");
                JSONArray options = c.optJSONArray("optionList");
                if (options == null) {
                    continue;
                }
                for (int j = 0; j < options.length(); j++) {
                    JSONObject opt = options.optJSONObject(j);
                    if (opt == null) {
                        continue;
                    }
                    String id = opt.optString("meditationId", "");
                    int dur = opt.optInt("durationTime", 0);
                    if (id.isEmpty() || dur <= 0) {
                        continue;
                    }
                    meditationId = id;
                    meditationType = type;
                    durationSec = dur;
                    break;
                }
            }
        }
        if (meditationId.isEmpty() || durationSec <= 0) {
            Log.i("鲸探祈福🎐冥想配置为空，跳过");
            return false;
        }
        String startResp = JingTanBlessingRpcCall.startMeditation(meditationId);
        JSONObject start = parseObj(startResp);
        JSONObject record = start != null ? start.optJSONObject("meditationRecord") : null;
        String initHash = record != null ? record.optString("initHash", "") : "";
        String recordId = record != null ? record.optString("recordId", "") : "";
        if (!isBizSuccess(start) || initHash.isEmpty() || recordId.isEmpty()) {
            Log.i("鲸探祈福🎐开始冥想失败: " + clipValue(startResp));
            return false;
        }
        // 服务端校验冥想时长：2027-01-01 实测 5 秒后提交 completedMeditation 返回 758713「系统繁忙，请稍后重试」，
        // 需等待完整时长（durationTime 秒 + 2 秒余量）后再提交完成。
        Log.record("鲸探祈福🎐开始冥想[" + meditationType + "]时长" + durationSec + "秒，等待结束后提交完成");
        TimeUtil.sleep(durationSec * 1000L + MEDITATION_WAIT_BUFFER_MS);
        long trackTime = System.currentTimeMillis();
        String finalHash = JingTanBlessingRpcCall.meditationFinalHash(initHash, recordId, trackTime);
        if (finalHash.isEmpty()) {
            Log.i("鲸探祈福🎐冥想finalHash生成失败，放弃提交完成");
            return false;
        }
        String doneResp = JingTanBlessingRpcCall.completedMeditation(recordId, trackTime, finalHash);
        if (!isBizSuccess(doneResp)) {
            Log.i("鲸探祈福🎐冥想完成提交失败: " + clipValue(doneResp));
            return false;
        }
        JSONObject done = parseObj(doneResp);
        int incr = done != null ? done.optInt("goodwillIncr", 0) : 0;
        saveMeditationDoneDay(key, today);
        Log.other("鲸探祈福🎐冥想完成[" + meditationType + "]" + (durationSec / 60) + "分钟，善念+" + incr);
        return true;
    }

    private static String loadMeditationDoneDay(String key) {
        try {
            android.content.Context ctx = ApplicationHook.getContext();
            if (ctx != null) {
                return ctx.getSharedPreferences("jingtan_blessing", android.content.Context.MODE_PRIVATE)
                        .getString(key, "");
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static void saveMeditationDoneDay(String key, String day) {
        try {
            android.content.Context ctx = ApplicationHook.getContext();
            if (ctx != null) {
                ctx.getSharedPreferences("jingtan_blessing", android.content.Context.MODE_PRIVATE)
                        .edit().putString(key, day).apply();
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 聚宝阁供位领取善念（12-28 19:41 手动抓包）：
     * queryCottageRoom.cottageTreasureRoom.treasureShelves[].shelfSlots[] 中 unclaimedGoodwill>0 的
     * {shelfId,slotIndex} 组成 claimSlotList 调 batchClaimSlotsGoodWill，无需 jsonUa，成功响应 goodwillIncr=1。
     */
    private int doTreasureRoomClaim(JSONObject roomResp) {
        if (roomResp == null) {
            return 0;
        }
        JSONObject treasure = roomResp.optJSONObject("cottageTreasureRoom");
        JSONArray shelves = treasure != null ? treasure.optJSONArray("treasureShelves") : null;
        if (shelves == null || shelves.length() == 0) {
            return 0;
        }
        JSONArray claimList = new JSONArray();
        try {
            for (int i = 0; i < shelves.length(); i++) {
                JSONObject shelf = shelves.optJSONObject(i);
                if (shelf == null) {
                    continue;
                }
                String shelfId = shelf.optString("shelfId", "");
                JSONArray slots = shelf.optJSONArray("shelfSlots");
                if (slots == null || shelfId.isEmpty()) {
                    continue;
                }
                for (int j = 0; j < slots.length(); j++) {
                    JSONObject slot = slots.optJSONObject(j);
                    if (slot == null || slot.optInt("unclaimedGoodwill", 0) <= 0) {
                        continue;
                    }
                    claimList.put(new JSONObject()
                            .put("shelfId", shelfId)
                            .put("slotIndex", slot.optInt("slotIndex", 0)));
                }
            }
        } catch (Throwable ignored) {
        }
        if (claimList.length() == 0) {
            return 0;
        }
        String resp = JingTanBlessingRpcCall.batchClaimSlotsGoodWill(claimList);
        if (!isBizSuccess(resp)) {
            Log.i("鲸探祈福🏺聚宝阁供位领取失败: " + clipValue(resp));
            return 0;
        }
        int incr = parseObj(resp) != null ? parseObj(resp).optInt("goodwillIncr", 0) : 0;
        Log.other("鲸探祈福🏺聚宝阁供位领取" + claimList.length() + "个，善念+" + incr);
        return incr > 0 ? incr : 1;
    }

    /**
     * 烧香：queryCottageRoom.cottageCenter.hasBurnIncense 表示今日是否已烧香，
     * burnIncenseStartTime~burnIncenseEndTime 为可烧香时段（抓包 7~24 点）。
     * blessBurnIncense 入参仅通用字段，成功响应 goodwillIncr=3。
     */
    private boolean doBurnIncense(JSONObject roomResp) {
        if (roomResp == null) {
            return false;
        }
        JSONObject center = roomResp.optJSONObject("cottageCenter");
        if (center == null) {
            return false;
        }
        if (center.optBoolean("hasBurnIncense", false)) {
            Log.record("鲸探祈福🏠今日已烧香，跳过");
            return false;
        }
        int start = center.optInt("burnIncenseStartTime", 0);
        int end = center.optInt("burnIncenseEndTime", 24);
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        if (hour < start || hour >= end) {
            Log.record("鲸探祈福🏠当前不在烧香时段(" + start + "-" + end + "点)，跳过");
            return false;
        }
        String r = JingTanBlessingRpcCall.blessBurnIncense();
        if (isBizSuccess(r)) {
            JSONObject rj = parseObj(r);
            int incr = rj != null ? rj.optInt("goodwillIncr", 0) : 0;
            Log.other("鲸探祈福🏠烧香成功，善念+" + incr);
            return true;
        }
        Log.i("鲸探祈福🏠烧香失败: " + clipValue(r));
        return false;
    }

    /**
     * 按 interactionRule.goodWillTimes（奖励档次数数组）与 curTimes 算到下一档还差几次；
     * 缺少 goodWillTimes 时按法器类型用兜底次数（木鱼 45 次、念珠 1 次）；已过全部档位返回 0。
     */
    private static int nextMilestoneDelta(JSONObject rule, String type) {
        if (rule != null) {
            int curTimes = rule.optInt("curTimes", 0);
            JSONArray times = rule.optJSONArray("goodWillTimes");
            if (times != null && times.length() > 0) {
                for (int i = 0; i < times.length(); i++) {
                    int t = times.optInt(i, 0);
                    if (t > curTimes) {
                        return t - curTimes;
                    }
                }
                return 0;
            }
        }
        return "ROSARY".equals(type) ? DEFAULT_MEDITATION_ROSARY_PLAY_TIMES : DEFAULT_MEDITATION_MUYU_PLAY_TIMES;
    }
}
