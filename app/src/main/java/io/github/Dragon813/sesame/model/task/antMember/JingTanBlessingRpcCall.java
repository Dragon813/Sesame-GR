package io.github.Dragon813.sesame.model.task.antMember;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.ValueCallback;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.hook.AuthCodeHelper;
import io.github.Dragon813.sesame.util.Log;

/**
 * 鲸探祈福调用清单与统一请求入口。
 *
 * <p>所有请求走 {@code https://mgs-normal.antfans.com/mgw.htm?fans_operation_type=<方法全名>} 网关，
 * 属于鲸探小程序/H5 内部网关，<b>不是</b>支付宝 RPC 网关，{@link ApplicationHook#requestString} 无法直达，
 * 这里用 {@link HttpURLConnection} 在支付宝进程内带登录态 cookie 直接 POST。
 *
 * <p><b>2026-12-27 第三次重抓已确认的请求结构（reqJson）：</b>
 * <ul>
 *   <li>{@code data[0]}：业务参数 + 通用字段 {@code jtMixUnique}(=sign) / {@code jtMixAuthCode}("") /
 *       {@code jtMixTs}(时间戳) / {@code jsonUa}（仅写操作有，动态行为指纹）；</li>
 *   <li>{@code headers}：请求头数组，关键头 {@code sign} / {@code uid} / {@code Operation-Type} /
 *       {@code x-device-utdid} / {@code x-device-ap-token}(仅写操作) / {@code x-universe-source} /
 *       {@code AppId} / {@code workspaceId} / {@code Version} / {@code X-Ignore-Login} / {@code x-user-agent}；</li>
 *   <li>{@code url}：{@code https://mgs-normal.antfans.com/mgw.htm?fans_operation_type=<方法全名>}。</li>
 * </ul>
 *
 * <p><b>当前已知限制（待诊断结果补齐）：</b>
 * <ol>
 *   <li>{@code jsonUa}：写操作的动态行为指纹，由 H5 的 UA SDK 混淆脚本
 *       （rds.alipay.com/ua_myuser_service_tinyapp_requestSmsCodeWithoutLogin.js → gw.alipayobjects.com/os/netflowsecmng/...js）
 *       在 WebView 中生成，纯 Java 无法离线生成。现由 {@code MiniProgramCaptureHook} 捕获 H5 写请求里的 jsonUa 后
 *       调用 {@link #cacheCapturedJsonUa(String)} 缓存复用（24 小时内有效）；未捕获到时写操作会被服务端 758304 拒绝。
 *       查询类和 {@code collectGoodwillBubble} 不需要 jsonUa。</li>
 *   <li>{@code sign}/{@code jtMixUnique}：疑似前端随机生成的 trace id（非字段 SHA1），
 *       本类用随机 40 位 hex 填充，待运行时验证服务端是否校验。</li>
 *   <li>{@code x-device-ap-token}：写操作需要的设备临时凭证，已通过反射 DeviceTokenClient.initToken 获取。</li>
 *   <li>部分写操作入参未抓到（{@code hangBlessStick}），需更多操作补抓后填充。</li>
 * </ol>
 *
 * <p>抓包分析详见：{@code D:\code\XrCaptureTest\jingtang\鲸探祈福抓包分析_2026-12-27.md} 第 14 节。
 */
public final class JingTanBlessingRpcCall {

    private static final String TAG = "JingTanRpc";

    private static final String GATEWAY = "https://mgs-normal.antfans.com/mgw.htm";
    private static final String APP_ID = "ALIPUB059F038311550";
    private static final String UNIVERSE_SOURCE = "alipay-bless";
    private static final String UNIVERSE_VERSION = "26.12.6.0";
    /** 鲸探主 H5 页面地址：手动抓包 blessPlayArtifact 等成功请求来自首页，也用作隐藏 WebView baseUrl 和直连 Referer。 */
    private static final String YUYAN_COTTAGE_URL =
            "https://render.alipay.com/p/yuyan/180020010001285961/index.html";
    /**
     * 鲸探在支付宝开放平台的 appId（抓包 oauth.prepare 响应 appName="鲸探"）。
     * 用于 {@link AuthCodeHelper#getAuthCode} 走静默授权（等价页面的 oauth.prepare/confirm），
     * 建立授权上下文后才能调 newVerifyOauthAndLogin 拿到小程序 userId。
     */
    private static final String JT_ALIPAY_APPID = "2021002139687739";
    /** 登录成功后等待会话/数据就绪的时间：手动登录实测要过几秒页面数据才加载出来。 */
    private static final long LOGIN_SETTLE_DELAY_MS = 6000L;

    private JingTanBlessingRpcCall() {
    }

    // ==================== 写操作（用户主动触发） ====================

    /** 祈福签到（入参待补抓包） */
    public static final String BLESS_SIGN_IN =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.interact.blessSignIn";
    /** 喂鱼 */
    public static final String BLESS_FEED_FISH =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newinteract.blessFeedFish";
    /** 烧香（data[0] 仅通用字段，无业务入参；写操作需 jsonUa） */
    public static final String BLESS_BURN_INCENSE =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newinteract.blessBurnIncense";
    /** 静心室冥想配置列表（读，无业务入参，无需 jsonUa） */
    public static final String FETCH_MEDITATION_CONFIG_LIST =
            "com.antgroup.antchain.myqube.common.mpaas.scope.newinteract.fetchMeditationConfigList";
    /** 开始冥想（入参 meditationId；写操作需 jsonUa，响应 meditationRecord.initHash/recordId/startTime） */
    public static final String START_MEDITATION =
            "com.antgroup.antchain.myqube.common.mpaas.scope.newinteract.startMeditation";
    /** 完成冥想（入参 recordId/trackTime/finalHash；写操作需 jsonUa，响应 goodwillIncr） */
    public static final String COMPLETED_MEDITATION =
            "com.antgroup.antchain.myqube.common.mpaas.scope.newinteract.completedMeditation";
    /** 放生鱼（入参待补抓包） */
    public static final String BLESS_FREE_FISH =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newinteract.blessFreeFish";
    /** 玩藏品（核心循环，入参 nftId/playTimes/type/sequence 等） */
    public static final String BLESS_PLAY_ARTIFACT =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newinteract.blessPlayArtifact";
    /** 给客人清洁小屋（入参 friendUid） */
    public static final String BLESS_GUEST_COTTAGE_CLEAN =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newinteract.blessGuestCottageClean";
    /** 给客人喂鱼（入参待补抓包） */
    public static final String BLESS_GUEST_FEED_FISH =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newinteract.blessGuestFeedFish";
    /** 给客人玩藏品（入参 friendUid 等） */
    public static final String BLESS_GUEST_PLAY_ARTIFACT =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newinteract.blessGuestPlayArtifact";
    /** 挂祈福签（入参待补抓包） */
    public static final String HANG_BLESS_STICK =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newblessstick.hangBlessStick";
    /** 接受任务（入参 taskDepId） */
    public static final String ACCEPT_TASK =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.qube.acceptTask";
    /** 触发任务（入参 taskId/bizNo） */
    public static final String USER_TRIGGER_TASK =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.qube.userTriggerTask";
    /** 领取任务奖励（入参 taskId） */
    public static final String GET_TASK_REWARD =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.qube.getTaskReward";
    /** 收集善意气泡（入参 bubbleIdList） */
    public static final String COLLECT_GOODWILL_BUBBLE =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newbubble.collectGoodwillBubble";
    /** 选择 NPC（新号初始化，入参 npcType，抓包值为 DRAGON 小青龙） */
    public static final String CHOOSE_NPC_ACTOR =
            "com.antgroup.antchain.myqube.common.mpaas.scope.newnpc.chooseNpcActor";
    /**
     * 登录授权（鲸探登录态）。先经 AuthCodeHelper 静默授权拿授权码，
     * 祈福页登录 data[0] 传 {loginType:"alipay", oauthCode, loginMode:"silent"} + 请求头 X-LOGIN-MODE: silent；
     * 2026-12-29 新号主站首次授权登录抓包为 {isLogout:"alipay", oauthCode, loginMode:"silent"}，
     * 请求头 x-universe-source=alipay-main / x-universe-version=26.12.7.0。详见 ensureJTUid()。
     */
    public static final String VERIFY_OAUTH_AND_LOGIN =
            "com.antgroup.antchain.myuserprod.service.user.newVerifyOauthAndLogin";
    /**
     * 标记「允许读取支付宝好友列表」已授权。H5 在用户同意好友授权后调用，
     * 成功后 queryCottageOutsideAsync 的 alipayFriendAuth 由 false 变为 true。
     */
    public static final String UPDATE_USER_INFO_AUTH =
            "com.antgroup.antchain.myuserprod.service.user.updateUserInfoAuth";

    // ==================== 查询操作（读，无 jsonUa，可直接调） ====================

    /** 祈福主页（含 userInfo.userId / totalGoodwill / hasLogin） */
    public static final String QUERY_BLESS_MAIN_PAGE =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newbless.queryBlessMainPage";
    /** 交互任务列表（mainTaskList，含 taskId/taskDepId/status/bAccept） */
    public static final String GET_INTERACTIVE_TASKS =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.qube.getInteractiveTasks";
    /** 任务气泡（可领取的善意气泡 bubbleId） */
    public static final String QUERY_TASK_BUBBLE =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.qube.queryTaskBubble";
    /** 主页善意值 */
    public static final String QUERY_BLESS_USER_MAIN_GOODWILL =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.qube.queryBlessUserMainGoodwill";
    /** 我的善意值 */
    public static final String QUERY_MY_GOODWILL =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.qube.queryMyGoodwill";
    /** 祈福藏品信息（藏品列表，含 nftId） */
    public static final String QUERY_BLESS_ARTIFACT_INFO =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newartifact.queryBlessArtifactInfo";
    /** 大爱日历主页（引导任务「看一看大爱日历」，入参 querySource="courtyard"） */
    public static final String QUERY_BLESS_CALENDAR_MAIN_PAGE =
            "com.antgroup.antchain.myqube.common.mpaas.scope.newcalendar.queryBlessCalendarMainPage";
    /** 参与大爱日历祈福主题（入参 subjectId，写操作需 jsonUa） */
    public static final String PARTICIPATE_BLESS_SUBJECT =
            "com.antgroup.antchain.myqube.common.mpaas.scope.newcalendar.participateBlessSubject";
    /** 打开大爱日历每日许愿（入参 openSource="calendar"，写操作需 jsonUa） */
    public static final String OPEN_CALENDAR_DAILY_WISH =
            "com.antgroup.antchain.myqube.common.mpaas.scope.newcalendar.openCalendarDailyWish";
    /** 放生池背包（SUBORDINATE / QIFU_ARTIFACT_FISH），用于动态取可放生锦鲤 propId */
    public static final String PAGE_QUERY_BLESS_BACKPACK =
            "com.antgroup.antchain.myqube.common.mpaas.scope.newbackpack.pageQueryBlessBackpack";
    /** 给客人互动提醒（入参 recordId，清洁成功后 H5 回传） */
    public static final String BLESS_GUEST_INTERACT_INFORM =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newinteract.blessGuestInteractInform";
    /** 祈福藏品进度（含 growInfo.nftId / artifactType） */
    public static final String QUERY_BLESS_ARTIFACT_PROGRESS =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newartifact.queryBlessArtifactProgress";
    /** 小屋外部信息（含 bSigned / alreadySignDays 签到状态） */
    public static final String QUERY_COTTAGE_OUTSIDE_ASYNC =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newcottage.queryCottageOutsideAsync";
    /** 小屋外部信息 */
    public static final String QUERY_COTTAGE_OUTSIDE =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newcottage.queryCottageOutside";
    /** 小屋房间信息（含 cottageMediationRoom.artifactList：静心室法器 MUYU/ROSARY 的 nftId） */
    public static final String QUERY_COTTAGE_ROOM =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newcottage.queryCottageRoom";
    /** 聚宝阁供位领取善念（12-28 19:41 手动抓包成功：claimSlotList=[{shelfId,slotIndex}]，无需 jsonUa/ap-token） */
    public static final String BATCH_CLAIM_SLOTS_GOODWILL =
            "com.antgroup.antchain.myqube.common.mpaas.scope.newtreasureroom.MpaasTreasureRoomService.batchClaimSlotsGoodWill";
    /** 藏宝阁供位摆放/取下藏品（2027-01-01 手动抓包：operateType=PLACE/REMOVE，写操作需 jsonUa） */
    public static final String OPERATE_TREASURE_ROOM_SHELF_SLOT_ASSET =
            "com.antgroup.antchain.myqube.common.mpaas.scope.newtreasureroom.MpaasTreasureRoomService.operateTreasureRoomShelfSlotAsset";
    /** 祈福道场（好友列表，含 friendUid） */
    public static final String QUERY_BLESS_DOJO =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newfriend.queryBlessDojo";
    /** 引导交互好友 */
    public static final String QUERY_GUIDE_INTERACT_FRIEND =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newfriend.queryGuideInteractFriend";
    /** 推荐陌生人（走出山门拜访任务，响应 strangerUid） */
    public static final String QUERY_RECOMMEND_STRANGER =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newfriend.queryRecommendStranger";
    /** 祈福好友榜（好友列表，含 userId=鲸探 uid / alipayUserId / bBlessV2User） */
    public static final String PAGE_QUERY_BLESS_FRIEND_RANK =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newfriend.pageQueryBlessFriendRank";
    /** 客态交互场景（好友家园场景） */
    public static final String QUERY_GUEST_INTERACT_SCENE =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newartifact.queryGuestInteractScene";
    /** 客态小屋外部信息（拜访好友家园） */
    public static final String QUERY_GUEST_COTTAGE_OUTSIDE =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newcottage.queryGuestCottageOutside";
    /** 客态小屋房间信息（拜访好友家园） */
    public static final String QUERY_GUEST_COTTAGE_ROOM =
            "com.antgroup.antchain.mymobileprod.common.service.facade.scope.newcottage.queryGuestCottageRoom";
    /** 我的 NPC */
    public static final String QUERY_MY_NPC =
            "com.antgroup.antchain.myqube.common.mpaas.scope.newnpc.queryMyNpc";

    // ==================== 运行时凭证缓存 ====================

    /** 进程内缓存鲸探 userId（首次从 queryBlessMainPage 响应解析） */
    private static volatile String cachedJTUid = "";
    /** 缓存鲸探登录态所属的支付宝账号 uid，仅用于切号检测（不会作为请求头 uid 发送） */
    private static volatile String cachedAlipayUid = "";
    /** 进程内缓存设备 ap-token（写操作与登录需要，经 DeviceTokenClient 反射获取） */
    private static volatile String cachedApToken = "";
    /**
     * 进程内会话 sessionId（登录等响应头下发，后续请求以请求头 sessionId 回带）。
     * H5 fishhook-sdk 源码：从响应头 sessionId/sessionid 读取并作为请求头 sessionId 发送，
     * 不是 cookie；20:27 实测把 Set-Cookie 里的 sessionId 当 cookie 回带会被 Tengine 405 惩罚。
     */
    private static volatile String cachedSessionId = "";
    private static final SecureRandom RANDOM = new SecureRandom();
    /** 防重入：ensureJTUid 正在执行时不再嵌套触发。 */
    private static volatile boolean ensuringUid;

    public static void setCachedApToken(String token) {
        if (token != null && !token.isEmpty()) {
            cachedApToken = token;
        }
    }

    /**
     * 取设备 ap-token（请求头 x-device-ap-token）。H5 侧通过 my.call("getAppToken",
     * {appName:"mini_program_default", appKey:"Thv6VzUSX8Si6RVO"}) 获取，原生实现是
     * com.alipay.apmobilesecuritysdk.face.DeviceTokenClient.initToken，这里用反射直接调。
     * 写操作与鲸探登录都需要该头（对齐 H5 fishhook-sdk 的 addParamKeys: apdidtoken）。
     */
    private static String ensureApToken() {
        if (!cachedApToken.isEmpty()) {
            return cachedApToken;
        }
        try {
            android.content.Context ctx = ApplicationHook.getContext();
            ClassLoader cl = ctx.getClassLoader();
            Class<?> dtcCls = Class.forName(
                    "com.alipay.apmobilesecuritysdk.face.DeviceTokenClient", true, cl);
            Object client = dtcCls.getMethod("getInstance", android.content.Context.class)
                    .invoke(null, ctx);
            Class<?> listenerCls = Class.forName(
                    "com.alipay.apmobilesecuritysdk.face.DeviceTokenClient$InitResultListener", true, cl);
            final String[] token = new String[1];
            final CountDownLatch latch = new CountDownLatch(1);
            Object listener = Proxy.newProxyInstance(cl, new Class<?>[]{listenerCls},
                    (proxy, method, args) -> {
                        if ("onResult".equals(method.getName()) && args != null && args.length >= 2) {
                            int code = args[1] instanceof Integer ? (Integer) args[1] : -1;
                            if (code == 0 && args[0] instanceof String) {
                                token[0] = (String) args[0];
                            }
                            latch.countDown();
                        }
                        return null;
                    });
            dtcCls.getMethod("initToken", String.class, String.class, listenerCls)
                    .invoke(client, "mini_program_default", "Thv6VzUSX8Si6RVO", listener);
            latch.await(5, TimeUnit.SECONDS);
            if (token[0] != null && !token[0].isEmpty()) {
                cachedApToken = token[0];
            }
        } catch (Throwable t) {
            Log.i(TAG + " 获取 ap-token 失败: " + t);
        }
        if (cachedApToken.isEmpty()) {
            // 兜底：H5 抓包的 x-device-ap-token 与 Cookie devKeySet 里的 apdidToken 完全一致
            String fromCookie = readApdidTokenFromCookie();
            if (!fromCookie.isEmpty()) {
                cachedApToken = fromCookie;
            }
        }
        return cachedApToken;
    }

    /** 从 www.alipay.com 的 WebView Cookie devKeySet={"apdidToken":"..."} 解析 ap-token。 */
    private static String readApdidTokenFromCookie() {
        try {
            String c = android.webkit.CookieManager.getInstance().getCookie("https://www.alipay.com");
            if (c == null) {
                return "";
            }
            int i = c.indexOf("devKeySet=");
            if (i < 0) {
                return "";
            }
            String part = c.substring(i + "devKeySet=".length());
            int end = part.indexOf(';');
            if (end > 0) {
                part = part.substring(0, end);
            }
            part = java.net.URLDecoder.decode(part, "UTF-8");
            org.json.JSONObject jo = new org.json.JSONObject(part);
            return jo.optString("apdidToken", "");
        } catch (Throwable t) {
            return "";
        }
    }

    public static String getCachedJTUid() {
        return cachedJTUid;
    }

    /**
     * 当前用于请求头 {@code uid} 的值：只使用已缓存的鲸探小程序 userId。
     * 未登录时留空（不能用支付宝原生 uid 兜底，服务端不认，带上去必然失败）。
     */
    private static String getCurrentUid() {
        return cachedJTUid;
    }

    /**
     * 确保拿到鲸探小程序 uid（手动进入时 uid 的来源链路）：
     * <ol>
     *   <li>调 {@link AuthCodeHelper#getAuthCode}({@link #JT_ALIPAY_APPID}) —— 内部触发支付宝
     *       oauth.prepare/confirm 静默授权，建立该 appId 的授权上下文（抓包确认 state 一致）；</li>
     *   <li>调 {@code newVerifyOauthAndLogin} —— 授权建立后服务端返回 userInfo.userId（抓包：
     *       首次返回 10350 未授权 → oauth.prepare/confirm → 重试成功返回 userId）；</li>
     *   <li>用 {@link #updateCachedUidFromResp} 把 userId 缓存进 {@link #cachedJTUid}。</li>
     * </ol>
     * 仅在缓存为空时执行，进程内只跑一次。
     */
    private static void ensureJTUid() {
        syncAlipayAccount();
        if (!cachedJTUid.isEmpty() || ensuringUid) {
            return;
        }
        ensuringUid = true;
        try {
            Log.record("鲸探祈福🎏自动授权登录开始");
            // 先用 auth_base 静默登录（老号/已授权账号可用）；新号首次需要 auth_user 授权，
            // 抓包（12-27 新号）显示 auth_base 登录返回 10350 未授权，改走 auth_user 后才返回 userInfo.userId。
            String[] scopes = new String[]{"auth_base", "auth_user"};
            String resp = null;
            for (String scope : scopes) {
                String authCode = null;
                try {
                    // 对齐鲸探 H5 登录：my.getAuthCode({scopes, appId:"2021002139687739"})
                    authCode = AuthCodeHelper.getAuthCodeWithScope(JT_ALIPAY_APPID, scope);
                    Log.i(TAG + " 鲸探取授权码 appId=" + JT_ALIPAY_APPID + " scope=" + scope
                            + " authCode=" + (authCode == null ? "null"
                            : authCode.substring(0, Math.min(8, authCode.length())) + "…"));
                } catch (Throwable t) {
                    Log.i(TAG + " 鲸探取授权码失败 scope=" + scope + ": " + t);
                }
                if (authCode == null || authCode.isEmpty()) {
                    continue;
                }
                resp = requestOauthLogin(authCode, false);
                updateCachedUidFromResp(resp);
                if (!cachedJTUid.isEmpty()) {
                    break;
                }
                Log.i(TAG + " 鲸探登录未拿到 userId(scope=" + scope + ") resp=" + clip(resp));
            }
            // 2026-12-29 新号进入鲸探主站抓包：主站首次授权登录 body 为
            // {isLogout:"alipay", oauthCode, loginMode:"silent"}，请求头 x-universe-source=alipay-main /
            // x-universe-version=26.12.7.0；主站登录成功后再按祈福页样式登录一次建立祈福会话。
            if (cachedJTUid.isEmpty()) {
                Log.record("鲸探祈福🎏祈福页登录未成功，改走鲸探主站首次授权样式");
                Log.i(TAG + " 鲸探祈福页登录未成功，尝试按鲸探主站首次授权样式登录");
                String authCode = AuthCodeHelper.getAuthCodeWithScope(JT_ALIPAY_APPID, "auth_base");
                if (authCode != null && !authCode.isEmpty()) {
                    resp = requestOauthLogin(authCode, true);
                    updateCachedUidFromResp(resp);
                }
                if (!cachedJTUid.isEmpty()) {
                    Log.i(TAG + " 鲸探主站授权登录成功 uid=" + cachedJTUid);
                    String retryCode = AuthCodeHelper.getAuthCodeWithScope(JT_ALIPAY_APPID, "auth_base");
                    if (retryCode != null && !retryCode.isEmpty()) {
                        requestOauthLogin(retryCode, false);
                    }
                }
            }
            if (!cachedJTUid.isEmpty()) {
                Log.i(TAG + " 鲸探登录成功 uid=" + cachedJTUid);
                Log.record("鲸探祈福🎏自动授权登录成功 uid=" + cachedJTUid);
                // 登录成功不代表数据马上可读：手动登录实测要过几秒页面才加载出数据，
                // 立即查主页会出现 hasLogin=false，这里等会话/数据就绪后再继续。
                try {
                    Thread.sleep(LOGIN_SETTLE_DELAY_MS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            } else {
                Log.i(TAG + " 鲸探登录失败：auth_base/auth_user 均未拿到 userId（新号可能需在鲸探授权页手动同意）resp="
                        + clip(resp));
                Log.record("鲸探祈福🎏自动授权登录失败：未拿到鲸探uid，本轮跳过");
            }
        } finally {
            ensuringUid = false;
        }
    }

    /**
     * 调 newVerifyOauthAndLogin 提交授权码登录。
     * 抓包（2026-12-29 新号）：祈福页登录 data[0] 为 {oauthCode, loginMode:"silent"}（无 loginType），
     * 主站首次授权登录额外带 isLogout:"alipay" 且请求头 x-universe-source=alipay-main /
     * x-universe-version=26.12.7.0；两者均带 X-LOGIN-MODE: silent。
     */
    private static String requestOauthLogin(String authCode, boolean mainSiteStyle) {
        JSONObject biz = new JSONObject();
        try {
            if (mainSiteStyle) {
                biz.put("isLogout", "alipay");
            } else {
                biz.put("loginType", "alipay");
            }
            biz.put("oauthCode", authCode);
            biz.put("loginMode", "silent");
        } catch (JSONException ignored) {
        }
        Map<String, String> headers = new HashMap<>();
        headers.put("X-LOGIN-MODE", "silent");
        if (mainSiteStyle) {
            headers.put("x-universe-source", "alipay-main");
            headers.put("x-universe-version", "26.12.7.0");
        }
        String apToken = ensureApToken();
        if (!apToken.isEmpty()) {
            headers.put("x-device-ap-token", apToken);
        }
        return request(VERIFY_OAUTH_AND_LOGIN, biz, false, headers);
    }

    /**
     * 强制重新走一次鲸探授权登录：清空进程内缓存的 uid/session 后重新 ensureJTUid。
     * 用于 queryBlessMainPage 返回 hasLogin=false（新号未完成授权或旧会话失效）时自动补登录。
     */
    public static boolean reloginJingTan() {
        cachedJTUid = "";
        cachedSessionId = "";
        ensureJTUid();
        return !cachedJTUid.isEmpty();
    }

    /**
     * 检测支付宝账号是否切换（自动切号/新号）：变化时清理上一账号的鲸探 uid/session 缓存，
     * 避免沿用旧账号登录态导致 hasLogin=false 或串号。这里读取的支付宝 uid 仅作本地比对，
     * 不会作为请求头 uid 使用（鲸探请求头 uid 只允许缓存的小程序 userId）。
     */
    private static void syncAlipayAccount() {
        String current = ApplicationHook.getUserId();
        if (current == null || current.isEmpty()) {
            return;
        }
        if (!cachedAlipayUid.isEmpty() && !cachedAlipayUid.equals(current)) {
            Log.i(TAG + " 检测到支付宝账号变化，清理鲸探登录缓存");
            Log.record("鲸探祈福🎏检测到支付宝账号变化，清理鲸探登录缓存");
            cachedJTUid = "";
            cachedSessionId = "";
        }
        cachedAlipayUid = current;
    }

    // ==================== 统一请求入口 ====================

    /**
     * 鲸探祈福请求统一入口。
     *
     * @param method      方法全名常量
     * @param bizData     data[0] 里除通用字段外的业务参数，可为 null
     * @param needJsonUa  是否需要 jsonUa（写操作 true）。生成器定位前传空，写操作预计失败。
     * @return 响应体字符串，失败返回 null
     */
    public static String request(String method, JSONObject bizData, boolean needJsonUa) {
        return request(method, bizData, needJsonUa, null);
    }

    public static String request(String method, JSONObject bizData, boolean needJsonUa,
                                 Map<String, String> extraHeaders) {
        // 默认不走真实 H5 页面代理：统一用隐藏 WebView 生成 jsonUa 后直连（早上已验证打扫/喂鱼/签到/任务可用），
        // 不拉起前台鲸探页面；强校验接口若隐藏 token 仍失败则失败，不再依赖前台页面。
        return request(method, bizData, needJsonUa, extraHeaders, false);
    }

    /**
     * allowRealH5=false 时不做真实 H5 页面代理（不拉起页面），直接用隐藏 WebView 生成 jsonUa 后直连。
     * 用于历史实测不带强 jsonUa 校验的接口：好友清扫、喂鱼、签到、烧香等（12-28 00:46 清扫/喂鱼在
     * 隐藏 WebView token 下均 10000 成功，同轮 blessPlayArtifact 才 758304）。
     */
    /**
     * 提交请求（与 12-28 早上稳定版 APK 的 submission 实现一致）：
     * 隐藏 WebView 生成 jsonUa 后直连，不做真实H5代理、不做额外风控冷却/限速。
     */
    public static String request(String method, JSONObject bizData, boolean needJsonUa,
                                 Map<String, String> extraHeaders, boolean allowRealH5) {
        try {
            syncAlipayAccount();
            // 首次请求前确保拿到鲸探小程序 uid（newVerifyOauthAndLogin 自身不再触发，避免递归）
            if (cachedJTUid.isEmpty() && !VERIFY_OAUTH_AND_LOGIN.equals(method)) {
                ensureJTUid();
            }
            // 未拿到鲸探 uid 时不发业务请求（uid 不能用支付宝 uid 兜底，带了也不会成功）
            if (cachedJTUid.isEmpty() && !VERIFY_OAUTH_AND_LOGIN.equals(method)) {
                Log.i(TAG + " 鲸探 uid 未就绪，跳过请求 " + method);
                return null;
            }
            long ts = System.currentTimeMillis();
            String sign = genSign();

            // data[0]：通用字段 + 业务字段（jsonUa 稍后补；真实 H5 路径在页面 JS 里现取 jsonUa）
            JSONObject d0 = new JSONObject();
            d0.put("jtMixUnique", sign);
            d0.put("jtMixAuthCode", "");
            d0.put("jtMixTs", ts);
            if (bizData != null) {
                Iterator<String> keys = bizData.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    d0.put(k, bizData.get(k));
                }
            }
            String url = GATEWAY + "?fans_operation_type=" + method;
            if (needJsonUa) {
                String jsonUa = generateJsonUa(d0);
                if (jsonUa != null && !jsonUa.isEmpty()) {
                    d0.put("jsonUa", jsonUa);
                } else {
                    Log.i(TAG + " jsonUa 未生成，写操作[" + method + "]预计失败");
                }
            }
            // 点水面（强 jsonUa 校验）：只用已打开的真实鲸探 H5 页面经 my.request 提交（与手动完全一致），
            // 不拉起前台页面，也不回落隐藏 WebView 直连，避免生成无效 token 反复 758304 触发账号风控。
            if (needJsonUa && BLESS_GUEST_PLAY_ARTIFACT.equals(method)) {
                String h5Resp = requestViaRealH5(method, d0, url, sign);
                if (h5Resp != null && !h5Resp.isEmpty()) {
                    return h5Resp;
                }
                Log.i(TAG + " 点水面跳过：未检测到已打开的真实鲸探H5页面（不拉起页面、不发直连请求）");
                return null;
            }

            JSONArray data = new JSONArray();
            data.put(d0);

            // headers 数组
            JSONArray headers = buildHeaders(method, sign, needJsonUa);

            // 实际 HTTP body：data 数组内容（CRVRequestProxy 内部会把 reqJson 展开，body 即 data）
            String body = data.toString();

            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            try {
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(15000);
                conn.setRequestProperty("content-type", "application/json");
                conn.setRequestProperty("sign", sign);
                conn.setRequestProperty("Operation-Type", method);
                if (!cachedSessionId.isEmpty()) {
                    conn.setRequestProperty("sessionId", cachedSessionId);
                }
                String uid = getCurrentUid();
                conn.setRequestProperty("uid", uid);
                String utdid = getDeviceUtdid();
                if (!utdid.isEmpty()) {
                    conn.setRequestProperty("x-device-utdid", utdid);
                    conn.setRequestProperty("Did", utdid);
                }
                if (needJsonUa) {
                    String apToken = ensureApToken();
                    if (!apToken.isEmpty()) {
                        conn.setRequestProperty("x-device-ap-token", apToken);
                    }
                }
                conn.setRequestProperty("x-universe-version", UNIVERSE_VERSION);
                conn.setRequestProperty("x-universe-source", UNIVERSE_SOURCE);
                conn.setRequestProperty("X-SubSource", UNIVERSE_SOURCE);
                conn.setRequestProperty("AppId", APP_ID);
                conn.setRequestProperty("workspaceId", "prod");
                conn.setRequestProperty("Version", "2");
                conn.setRequestProperty("X-H5-Version", "5.4");
                conn.setRequestProperty("X-Ignore-Login", "true");
                conn.setRequestProperty("mtraceid", java.util.UUID.randomUUID().toString());
                // 补齐页面请求带、但我们之前缺的客户端识别头。直连 antfans 网关返回 405，
                // 根因疑似 CDN/网关按这些头识别合法客户端，缺了就把 .htm 当静态资源拒绝 POST。
                conn.setRequestProperty("x-platform", "Android");
                conn.setRequestProperty("x-source", "alipay");
                conn.setRequestProperty("platform", "Android");
                conn.setRequestProperty("X-Iteration-Group", "");
                String ua = getAlipayUa();
                if (!ua.isEmpty()) {
                    conn.setRequestProperty("x-user-agent", ua);
                    conn.setRequestProperty("User-Agent", ua);
                }
                String ver = getAlipayVersionStr();
                if (!ver.isEmpty()) {
                    conn.setRequestProperty("X-Alipay-Version", ver);
                }
                // H5 页面发出会自动带 Referer / Origin，直连时手动补，降低网关/CDN 拒绝概率。
                conn.setRequestProperty("Referer", YUYAN_COTTAGE_URL);
                conn.setRequestProperty("Origin", "https://render.alipay.com");
                String cookie = getAlipayCookie();
                if (cookie != null && !cookie.isEmpty()) {
                    conn.setRequestProperty("Cookie", cookie);
                }
                if (extraHeaders != null) {
                    for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                        if (e.getKey() != null && e.getValue() != null && !e.getValue().isEmpty()) {
                            conn.setRequestProperty(e.getKey(), e.getValue());
                        }
                    }
                }
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(body.getBytes("UTF-8"));
                    out.flush();
                }
                int code = conn.getResponseCode();
                InputStream in = (code >= 200 && code <= 299) ? conn.getInputStream() : conn.getErrorStream();
                String resp = readAll(in);
                boolean gotSessionId = captureSessionId(conn);
                String setCookieNames = collectSetCookieNames(conn);
                // 诊断：直接打印关键鉴权字段（uid/cookie/utdid/ua）+ 响应，便于排查未登录/通道问题。
                // 注意：HttpURLConnection 连接建立后 getRequestProperties() 会返回空，不能靠它看请求头。
                String respHd = "";
                try {
                    respHd = String.valueOf(conn.getHeaderFields());
                } catch (Throwable ignored) {
                }
                Log.i(TAG + " POST " + method + " code=" + code
                        + " needJsonUa=" + needJsonUa
                        + " apToken=" + (cachedApToken.isEmpty() ? 0 : cachedApToken.length())
                        + "(" + clip(cachedApToken) + ")"
                        + " uid=" + uid
                        + " cookieLen=" + (cookie == null ? 0 : cookie.length())
                        + " cookieNames=" + cookieNames(cookie)
                        + " sessionIdLen=" + cachedSessionId.length()
                        + (gotSessionId ? "(new)" : "")
                        + " setCookie=[" + setCookieNames + "]"
                        + " utdid=" + utdid
                        + " ua=" + clip(ua)
                        + " body=" + clip(body)
                        + " respHd=[" + clip(respHd) + "]"
                        + " resp=" + clip(resp));
                return resp;
            } finally {
                conn.disconnect();
            }
        } catch (Throwable t) {
            Log.error(TAG, "request err: " + method);
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    /** 构造与抓包一致的 headers 数组（reqJson 内部用，调试参考；实际 HTTP 头在 request() 里直接 set）。 */
    private static JSONArray buildHeaders(String method, String sign, boolean needApToken) throws JSONException {
        JSONArray arr = new JSONArray();
        arr.put(new JSONObject().put("sign", sign));
        arr.put(new JSONObject().put("x-universe-version", UNIVERSE_VERSION));
        arr.put(new JSONObject().put("x-universe-source", UNIVERSE_SOURCE));
        arr.put(new JSONObject().put("x-platform", "Android"));
        arr.put(new JSONObject().put("x-source", "alipay"));
        arr.put(new JSONObject().put("mtraceid", java.util.UUID.randomUUID().toString()));
        arr.put(new JSONObject().put("uid", getCurrentUid()));
        arr.put(new JSONObject().put("X-H5-Version", "5.4"));
        arr.put(new JSONObject().put("content-type", "application/json"));
        arr.put(new JSONObject().put("Version", "2"));
        arr.put(new JSONObject().put("AppId", APP_ID));
        arr.put(new JSONObject().put("workspaceId", "prod"));
        String utdid = getDeviceUtdid();
        if (!utdid.isEmpty()) {
            arr.put(new JSONObject().put("x-device-utdid", utdid));
            arr.put(new JSONObject().put("Did", utdid));
        }
        if (needApToken && !cachedApToken.isEmpty()) {
            arr.put(new JSONObject().put("x-device-ap-token", cachedApToken));
        }
        arr.put(new JSONObject().put("X-SubSource", UNIVERSE_SOURCE));
        arr.put(new JSONObject().put("X-Ignore-Login", "true"));
        arr.put(new JSONObject().put("Operation-Type", method));
        return arr;
    }

    // ==================== 凭证 / 签名辅助 ====================

    /** 随机 40 位 hex 作为 sign/jtMixUnique（疑似 trace id，待验证服务端是否校验）。 */
    private static String genSign() {
        byte[] b = new byte[20];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder(40);
        for (byte x : b) {
            sb.append(String.format("%02x", x));
        }
        return sb.toString();
    }

    /** 最近一次从 H5 antfans 写请求中捕获到的 jsonUa（UA 行为指纹），供直连写操作复用。 */
    private static volatile String capturedJsonUa = "";
    private static volatile long capturedJsonUaTime = 0L;

    /**
     * 供 MiniProgramCaptureHook 在捕获到 H5 antfans 写请求（data[0] 含 jsonUa）时调用。
     * jsonUa 由 H5 的 UA SDK 脚本（rds.alipay.com/ua_myuser_...js，混淆脚本）在 WebView 里生成，
     * 纯 Java 无法离线生成；先复用最近一次 H5 请求的 jsonUa，若服务端拒绝再考虑 WebView 方案。
     */
    public static void cacheCapturedJsonUa(String jsonUa) {
        if (jsonUa != null && !jsonUa.isEmpty()) {
            capturedJsonUa = jsonUa;
            capturedJsonUaTime = System.currentTimeMillis();
            Log.i(TAG + " 已缓存H5请求的jsonUa len=" + jsonUa.length());
        }
    }

    /** 最近一次从 H5 antfans 请求头捕获到的真实 x-user-agent（U4/UCBS 容器 UA），优先用于直连请求和 WebView。 */
    private static volatile String capturedH5Ua = "";
    /** 支付宝自带 MyWebView 的默认 UA（U4/UCBS 内核，Chrome/151 等），用于替代系统 WebView 的旧 Chrome/74 UA。 */
    private static volatile String myWebViewUa = "";
    /**
     * 最近一次从 H5 antfans 请求头捕获到的 Did/x-device-utdid（32 位 hex）。
     * 抓包发现 H5 的 fishhook-sdk 用 my.getDeviceInfo() 或 localStorage 随机 UUID 生成该值，
     * 并非支付宝原生 UTDevice.getUtdid（24 位）；直连写操作带 24 位 utdid 会被 758304 拒绝，
     * 因此优先复用 H5 捕获值，没有时按 fishhook fallback 规则生成并持久化一个 32 位 hex。
     */
    private static volatile String capturedH5Did = "";

    public static void cacheCapturedUa(String ua) {
        if (ua != null && !ua.isEmpty() && ua.contains("Mozilla")) {
            if (!ua.equals(capturedH5Ua)) {
                capturedH5Ua = ua;
                Log.i(TAG + " 已缓存H5请求UA: " + ua);
            }
        }
    }

    public static void cacheCapturedDid(String did) {
        if (did == null) {
            return;
        }
        String v = did.trim();
        if (v.length() < 16) {
            return;
        }
        if (!v.equals(capturedH5Did)) {
            capturedH5Did = v;
            saveStringToPrefs("jingtan_h5_did", v);
            Log.i(TAG + " 已缓存H5请求Did: " + v);
        }
    }

    /** 与 12-28 早上稳定 APK 一致：提交请求头 x-device-utdid/Did 使用 UTDevice.getUtdid。 */
    private static String getDeviceUtdid() {
        try {
            Object obj = Class.forName("com.ta.utdid2.device.UTDevice", true,
                    ApplicationHook.getContext().getClassLoader())
                    .getMethod("getUtdid", Context.class)
                    .invoke(null, ApplicationHook.getContext());
            return obj == null ? "" : String.valueOf(obj);
        } catch (Throwable t) {
            return "";
        }
    }

    /** 支付宝请求头 x-device-utdid / Did 使用的设备号：优先 H5 捕获值，其次持久化 32 位 hex。 */
    private static String getDeviceDid() {
        String did = capturedH5Did;
        if (did != null && did.length() >= 16) {
            return did;
        }
        String saved = loadStringFromPrefs("jingtan_h5_did");
        if (saved != null && saved.length() >= 16) {
            capturedH5Did = saved;
            return saved;
        }
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder(32);
        for (byte x : b) {
            sb.append(Character.forDigit((x >> 4) & 0xF, 16));
            sb.append(Character.forDigit(x & 0xF, 16));
        }
        did = sb.toString();
        capturedH5Did = did;
        saveStringToPrefs("jingtan_h5_did", did);
        Log.i(TAG + " 生成并持久化32位Did: " + did);
        return did;
    }

    private static void saveStringToPrefs(String key, String value) {
        try {
            android.content.Context ctx = ApplicationHook.getContext();
            if (ctx != null) {
                ctx.getSharedPreferences("jingtan_blessing", android.content.Context.MODE_PRIVATE)
                        .edit().putString(key, value).apply();
            }
        } catch (Throwable ignored) {
        }
    }

    private static String loadStringFromPrefs(String key) {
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

    /**
     * 隐藏 WebView 使用系统 android.webkit.WebView（12-28/12-29 已验证清扫/喂鱼稳定成功）。
     * 不再在支付宝进程内反射创建 MyWebView、不修改 CookieManager、不派发原生手势，
     * 避免触发账号风控或需要清理支付宝账号/缓存才能恢复的情况。
     */
    private static Object createUaWebViewInstance(Context ctx) {
        return new WebView(ctx);
    }
    private static final Object UA_WEBVIEW_LOCK = new Object();
    /** 隐藏 WebView：可能是系统 android.webkit.WebView，也可能是支付宝 MyWebView（U4内核，非 WebView 子类）。 */
    private static Object uaWebView;
    private static boolean uaWebViewReady;
    private static String lastGeneratedJsonUa = "";
    private static volatile long uaWebViewFailTime = 0L;
    private static volatile long uaWebViewLastUse = 0L;
    /** MyWebView 取不到 jsonUa 时回退系统 WebView 的标记。 */
    private static volatile boolean forceSystemWebView = false;
    private static final long UA_WEBVIEW_FAIL_COOLDOWN_MS = 20 * 1000L;
    private static final long UA_WEBVIEW_IDLE_DESTROY_MS = 5 * 60 * 1000L;
    /** 向隐藏 WebView 派发原生触摸手势的 Handler/代数（用于生成 isTrusted=true 的真实交互事件供 UA SDK 采样）。 */
    private static android.os.Handler uaGestureHandler;
    private static int uaGestureGen = 0;
    /** 真实鲸探 H5 页面 WebView 池：由 MiniProgramCaptureHook 在 MyWebView 构造/loadUrl 时登记，用于借页面自身 my.request+jsonUa 发写请求。 */
    private static final java.util.List<java.lang.ref.WeakReference<Object>> MY_WEBVIEW_POOL =
            new java.util.ArrayList<>();
    private static volatile Object realH5WebView = null;
    private static volatile long lastRealH5OpenTime = 0L;
    /** 写接口熔断：一旦服务端返回 758304（系统繁忙/风控），30 分钟内不再发送写请求，避免继续触发风控。 */
    private static volatile long riskBlockUntil = 0L;
    private static final long RISK_BLOCK_MS = 30L * 60L * 1000L;
    /** 提交类请求最小间隔（毫秒），实际等待为 800~1000ms 随机抖动。 */
    private static final long MIN_SUBMIT_INTERVAL_MS = 800L;
    private static volatile long lastSubmitFinishTime = 0L;
    private static volatile long lastRealH5LogTime = 0L;

    /**
     * 生成 jsonUa 动态行为指纹：
     * 1) 用隐藏 WebView 加载 rds.alipay.com/ua_myuser_service_tinyapp_requestSmsCodeWithoutLogin.js
     *    （会再加载 gw.alipayobjects.com/os/netflowsecmng/rgbDOlJlKviwjkJKOnjJ.js，
     *    gyr/jia 两天 H5 抓包日志确认鲸探页面实际加载的就是这一组脚本），
     *    每个写请求调用一次 window.json_ua.toString() 取新值（H5 抓包每次请求 jsonUa 都不同）；
     * 2) WebView 失败时兜底用 1 分钟内刚捕获到的 H5 jsonUa；
     * 3) 都失败返回空串（写操作会被服务端 758304 拒绝）。
     * 实测 blessPlayArtifact / blessGuestPlayArtifact 等写接口服务端校验 jsonUa；
     * H5 的 getTaskReward / acceptTask / userTriggerTask / collectGoodwillBubble 不带 jsonUa。
     */
    private static String generateJsonUa(JSONObject data0) {
        String fresh = requestFreshJsonUa();
        if (fresh != null && !fresh.isEmpty()) {
            return fresh;
        }
        long now = System.currentTimeMillis();
        String cached = capturedJsonUa;
        if (cached != null && !cached.isEmpty() && now - capturedJsonUaTime <= 60 * 1000L) {
            Log.i(TAG + " 使用刚捕获的H5 jsonUa兜底 len=" + cached.length());
            return cached;
        }
        return "";
    }

    private static Context getAppContext() {
        try {
            Object app = Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication").invoke(null);
            if (app instanceof Context) {
                return (Context) app;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 由 MiniProgramCaptureHook 在支付宝 MyWebView 构造/loadUrl 时登记实例，供查找真实鲸探 H5 页面。 */
    public static void trackMyWebViewInstance(Object wv) {
        if (wv == null) {
            return;
        }
        try {
            synchronized (MY_WEBVIEW_POOL) {
                java.util.Iterator<java.lang.ref.WeakReference<Object>> it = MY_WEBVIEW_POOL.iterator();
                while (it.hasNext()) {
                    Object o = it.next().get();
                    if (o == null) {
                        it.remove();
                    } else if (o == wv) {
                        return;
                    }
                }
                if (MY_WEBVIEW_POOL.size() >= 20) {
                    MY_WEBVIEW_POOL.remove(0);
                }
                MY_WEBVIEW_POOL.add(new java.lang.ref.WeakReference<>(wv));
            }
        } catch (Throwable ignored) {
        }
    }

    private static String evalWebViewJsSync(final Object wv, final String js, long timeoutMs) {
        if (wv == null) {
            return "";
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return "";
        }
        final Object[] result = new Object[1];
        final CountDownLatch latch = new CountDownLatch(1);
        try {
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (wv instanceof WebView) {
                            ((WebView) wv).evaluateJavascript(js, new ValueCallback<String>() {
                                @Override
                                public void onReceiveValue(String value) {
                                    result[0] = decodeJsString(value);
                                    latch.countDown();
                                }
                            });
                            return;
                        }
                        Class<?> cbCls = Class.forName("com.alipay.mywebview.sdk.ValueCallback", true,
                                wv.getClass().getClassLoader());
                        Object proxy = Proxy.newProxyInstance(cbCls.getClassLoader(), new Class[]{cbCls},
                                new java.lang.reflect.InvocationHandler() {
                                    @Override
                                    public Object invoke(Object proxyObj, Method method, Object[] args) {
                                        if ("onReceiveValue".equals(method.getName())
                                                && args != null && args.length > 0) {
                                            result[0] = args[0] == null ? ""
                                                    : decodeJsString(String.valueOf(args[0]));
                                            latch.countDown();
                                        }
                                        return null;
                                    }
                                });
                        Method m = wv.getClass().getMethod("evaluateJavascript", String.class, cbCls);
                        m.setAccessible(true);
                        m.invoke(wv, js, proxy);
                    } catch (Throwable ignored) {
                        latch.countDown();
                    }
                }
            });
            latch.await(Math.max(100L, timeoutMs), TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
        }
        return result[0] instanceof String ? (String) result[0] : "";
    }

    private static boolean isUsableRealH5(Object wv) {
        if (!(wv instanceof android.view.View)) {
            return false;
        }
        try {
            if (!((android.view.View) wv).isAttachedToWindow()) {
                return false;
            }
        } catch (Throwable ignored) {
        }
        String js = "(function(){try{return (location.href.indexOf('180020010001285961')>=0"
                + " && !window.__uaDiag && window.json_ua && typeof window.json_ua.toString==='function'"
                + " && ((typeof my!=='undefined' && my && typeof my.request==='function')"
                + " || (window.AlipayJSBridge && typeof AlipayJSBridge.call==='function')))?'1':'0';}"
                + "catch(e){return '0';}})()";
        String r = evalWebViewJsSync(wv, js, 1200L);
        return "1".equals(r == null ? "" : r.trim());
    }

    private static Object findUsableRealH5FromPool() {
        java.util.List<Object> candidates = new java.util.ArrayList<>();
        synchronized (MY_WEBVIEW_POOL) {
            for (int i = MY_WEBVIEW_POOL.size() - 1; i >= 0; i--) {
                Object o = MY_WEBVIEW_POOL.get(i).get();
                if (o != null) {
                    candidates.add(o);
                }
            }
        }
        int tried = 0;
        for (Object o : candidates) {
            if (tried >= 8) {
                break;
            }
            if (o instanceof android.view.View) {
                try {
                    if (!((android.view.View) o).isAttachedToWindow()) {
                        continue;
                    }
                } catch (Throwable ignored) {
                }
            }
            tried++;
            if (isUsableRealH5(o)) {
                realH5WebView = o;
                Log.i(TAG + " 发现可用真实鲸探H5页面WebView 实例#" + candidates.size() + " 尝试" + tried);
                return o;
            }
        }
        return null;
    }

    private static boolean openJingTanH5Page() {
        // 已禁用自动拉起前台鲸探 H5 页面：前台弹页面影响使用，且不再把真实 H5 页面作为依赖。
        return false;
    }

    private static Object resolveRealH5WebView() {
        Object cur = realH5WebView;
        if (cur != null && isUsableRealH5(cur)) {
            return cur;
        }
        realH5WebView = null;
        Object found = findUsableRealH5FromPool();
        if (found != null) {
            return found;
        }
        boolean opened = openJingTanH5Page();
        long deadline = System.currentTimeMillis() + (opened ? 12000L : 1200L);
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(400);
            } catch (InterruptedException ignored) {
            }
            found = findUsableRealH5FromPool();
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static JSONObject buildJsHeaders(String method, String sign, boolean needApToken) {
        JSONObject h = new JSONObject();
        try {
            h.put("sign", sign);
            h.put("Operation-Type", method);
            h.put("uid", getCurrentUid());
            String did = getDeviceDid();
            if (!did.isEmpty()) {
                h.put("x-device-utdid", did);
                h.put("Did", did);
            }
            if (needApToken) {
                String ap = ensureApToken();
                if (!ap.isEmpty()) {
                    h.put("x-device-ap-token", ap);
                }
            }
            h.put("x-universe-version", UNIVERSE_VERSION);
            h.put("x-universe-source", UNIVERSE_SOURCE);
            h.put("X-SubSource", UNIVERSE_SOURCE);
            h.put("AppId", APP_ID);
            h.put("workspaceId", "prod");
            h.put("Version", "2");
            h.put("X-H5-Version", "5.4");
            h.put("X-Ignore-Login", "true");
            h.put("mtraceid", java.util.UUID.randomUUID().toString());
            h.put("x-platform", "Android");
            h.put("x-source", "alipay");
            h.put("platform", "Android");
            h.put("Accept-Encoding", "gzip");
            h.put("X-Iteration-Group", "");
            h.put("content-type", "application/json");
            // 真实 H5 页面的 x-user-agent 为 MyWebView/U4 UA（Chrome/151 MYWeb/1.13.151 UCBS），与手动抓包一致。
            String ua = buildH5UserAgent();
            if (!ua.isEmpty()) {
                h.put("x-user-agent", ua);
            }
            String ver = getAlipayVersionStr();
            if (!ver.isEmpty()) {
                h.put("X-Alipay-Version", ver);
            }
        } catch (Throwable ignored) {
        }
        return h;
    }

    /**
     * 借真实鲸探 H5 页面的 my.request/AlipayJSBridge + 页面自身 window.json_ua 发写请求。
     * 返回 null 表示真实页面不可用/JS 失败，调用方可回退隐藏 WebView 方案。
     */
    private static String requestViaRealH5(String method, JSONObject d0, String url, String sign) {
        try {
            Object wv = resolveRealH5WebView();
            if (wv == null) {
                return null;
            }
            JSONObject headers = buildJsHeaders(method, sign, true);
            String js = "(function(){try{"
                    + "var params={url:" + JSONObject.quote(url)
                    + ",method:'POST',data:[" + d0.toString() + "],headers:" + headers.toString()
                    + ",dataType:'json'};"
                    + "window.__sesameJtRes='';"
                    + "var onOk=function(res){try{var b='';var d=null;"
                    + "if(res&&res.data!==undefined){d=res.data;}"
                    + "if(typeof d==='string'){try{var parsed=JSON.parse(d);b=JSON.stringify(parsed);}catch(e){b=d;}}"
                    + "else if(d!==null&&d!==undefined){b=JSON.stringify(d);}"
                    + "else{b=JSON.stringify(res||{});}"
                    + "var tok='';try{tok=params.data[0].jsonUa||window.json_ua.toString();}catch(e){}"
                    + "window.__sesameJtRes=JSON.stringify({ok:true,status:(res&&(res.status||res.statusCode))||200,tokLen:tok.length,body:b});"
                    + "}catch(e){window.__sesameJtRes=JSON.stringify({ok:false,err:String(e)});}};"
                    + "var onFail=function(err){try{window.__sesameJtRes=JSON.stringify({ok:false,err:JSON.stringify(err)});}"
                    + "catch(e){window.__sesameJtRes=JSON.stringify({ok:false,err:String(err)});}};"
                    + "try{params.data[0].jsonUa=window.json_ua.toString();}catch(e){}"
                    + "if(typeof my!=='undefined'&&my&&typeof my.request==='function'){"
                    + "var p=Object.assign({},params,{success:onOk,fail:onFail});my.request(p);return;}"
                    + "if(window.AlipayJSBridge&&typeof AlipayJSBridge.call==='function'){"
                    + "var hdrs=[];for(var k in params.headers){var ho={};ho[k]=params.headers[k];hdrs.push(ho);}"
                    + "var bp={url:params.url,method:'POST',requestTaskId:(Math.floor(Date.now()%1000000000)+Math.floor(Math.random()*1000)),"
                    + "headers:hdrs,data:params.data,dataType:'json',responseType:'text',enableSubErrorCode:true};"
                    + "AlipayJSBridge.call('request',bp,function(res){"
                    + "if(res&&(res.error||res.errorCode))onFail(res);else onOk(res);});return;}"
                    + "window.__sesameJtRes=JSON.stringify({ok:false,err:'no_request_api'});"
                    + "}catch(e){try{window.__sesameJtRes=JSON.stringify({ok:false,err:String(e)});}catch(er){}}})()";
            evalWebViewJsSync(wv, js, 3000L);
            long deadline = System.currentTimeMillis() + 12000L;
            while (System.currentTimeMillis() < deadline) {
                String raw = evalWebViewJsSync(wv, "(window.__sesameJtRes||'')", 1200L);
                if (raw != null && !raw.isEmpty() && !"null".equals(raw)) {
                    JSONObject r;
                    try {
                        r = new JSONObject(raw);
                    } catch (Throwable ignored) {
                        return null;
                    }
                    if (r.optBoolean("ok", false)) {
                        String body = r.optString("body", "");
                        Log.i(TAG + " 真实H5请求 " + method + " tokLen=" + r.optInt("tokLen", 0)
                                + " status=" + r.optInt("status", 200) + " resp=" + clip(body));
                        return body;
                    }
                    String err = r.optString("err", "");
                    Log.i(TAG + " 真实H5请求失败 " + method + " err=" + clip(err));
                    return null;
                }
                try {
                    Thread.sleep(120);
                } catch (InterruptedException ignored) {
                }
            }
            Log.i(TAG + " 真实H5请求超时 " + method);
            return null;
        } catch (Throwable t) {
            Log.i(TAG + " 真实H5请求异常 " + method + ": " + t);
            return null;
        }
    }

    /** 向隐藏 WebView 取一个新的 jsonUa（同一 token 不会复用；相同则重建 WebView 重取）。 */
    private static String requestFreshJsonUa() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Log.i(TAG + " 当前在主线程，跳过WebView生成jsonUa");
            return "";
        }
        synchronized (UA_WEBVIEW_LOCK) {
            long now = System.currentTimeMillis();
            if (uaWebViewFailTime > 0 && now - uaWebViewFailTime < UA_WEBVIEW_FAIL_COOLDOWN_MS) {
                return "";
            }
            for (int attempt = 0; attempt < 2; attempt++) {
                String token = fetchTokenFromUaWebView(attempt > 0);
                if (token != null && !token.isEmpty()) {
                    boolean same = token.equals(lastGeneratedJsonUa);
                    if (same && attempt == 0) {
                        Log.i(TAG + " WebView jsonUa 与上次相同，重建WebView重取");
                        continue;
                    }
                    if (same) {
                        Log.i(TAG + " WebView jsonUa 重建后仍相同，继续使用 len=" + token.length());
                    }
                    lastGeneratedJsonUa = token;
                    uaWebViewFailTime = 0L;
                    scheduleUaWebViewDestroy();
                    Log.i(TAG + " WebView生成jsonUa len=" + token.length());
                    return token;
                }
                if (!forceSystemWebView && uaWebView != null && !(uaWebView instanceof WebView)) {
                    // 支付宝 MyWebView 创建成功但脚本没产出 jsonUa：回退系统 WebView 再试一次
                    forceSystemWebView = true;
                    try {
                        new Handler(Looper.getMainLooper()).post(new Runnable() {
                            @Override
                            public void run() {
                                destroyUaWebViewOnMain();
                            }
                        });
                    } catch (Throwable ignored) {
                    }
                    Log.i(TAG + " MyWebView未取到jsonUa，回退系统WebView重试");
                    continue;
                }
                break;
            }
            uaWebViewFailTime = System.currentTimeMillis();
            Log.i(TAG + " WebView生成jsonUa失败");
            return "";
        }
    }

    private static String fetchTokenFromUaWebView(final boolean forceRecreate) {
        final Object[] result = new Object[1];
        final CountDownLatch latch = new CountDownLatch(1);
        try {
            Handler main = new Handler(Looper.getMainLooper());
            main.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (forceRecreate || uaWebView == null) {
                            createUaWebViewOnMain();
                        }
                        if (uaWebView == null) {
                            latch.countDown();
                            return;
                        }
                        uaWebViewLastUse = System.currentTimeMillis();
                        if (uaWebViewReady) {
                            evaluateJsonUa(uaWebView, result, latch);
                        } else {
                            waitUaWebViewReady(uaWebView, System.currentTimeMillis() + 12000L,
                                    false, result, latch);
                        }
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG, t);
                        latch.countDown();
                    }
                }
            });
            latch.await(20, TimeUnit.SECONDS);
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        Object r = result[0];
        return r instanceof String ? (String) r : "";
    }

    /**
     * 与 12-28 早上稳定 APK 一致：UA WebView 使用系统 android.webkit.WebView（旧版逻辑里
     * MyWebView 非 WebView 子类会回退到系统 WebView），配合原 UA SDK 脚本生成 jsonUa。
     */
    

    /** 反射调用无参/带参方法（兼容 MyWebView 及其 WebSettings 内部实现类）。 */
    private static Object invokeMethod(Object target, String name, Class<?>[] types, Object[] args) throws Exception {
        Method m = target.getClass().getMethod(name, types);
        m.setAccessible(true);
        return m.invoke(target, args);
    }

    /** 统一设置系统 WebView / MyWebView 的常用开关与 UA。 */
    private static void applyUaWebViewSettings(Object wv) {
        try {
            Object settings = invokeMethod(wv, "getSettings", new Class[]{}, new Object[]{});
            if (settings == null) {
                return;
            }
            try {
                invokeMethod(settings, "setJavaScriptEnabled", new Class[]{boolean.class}, new Object[]{true});
            } catch (Throwable ignored) {
            }
            try {
                invokeMethod(settings, "setDomStorageEnabled", new Class[]{boolean.class}, new Object[]{true});
            } catch (Throwable ignored) {
            }
            try {
                invokeMethod(settings, "setUseWideViewPort", new Class[]{boolean.class}, new Object[]{true});
            } catch (Throwable ignored) {
            }
            try {
                invokeMethod(settings, "setLoadWithOverviewMode", new Class[]{boolean.class}, new Object[]{true});
            } catch (Throwable ignored) {
            }
            try {
                Object defUaObj = invokeMethod(settings, "getUserAgentString", new Class[]{}, new Object[]{});
                String defUa = defUaObj == null ? "" : String.valueOf(defUaObj);
                if (!defUa.isEmpty() && (myWebViewUa.isEmpty() || defUa.contains("MYWeb/"))) {
                    myWebViewUa = defUa;
                    Log.i(TAG + " WebView默认UA: " + defUa);
                }
            } catch (Throwable ignored) {
            }
            try {
                String ua = getAlipayUa();
                if (ua != null && !ua.isEmpty()) {
                    invokeMethod(settings, "setUserAgentString", new Class[]{String.class}, new Object[]{ua});
                }
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            Log.i(TAG + " 设置WebView参数失败: " + t);
        }
    }

    /** 统一执行 JS，返回字符串结果（兼容系统 WebView 与 MyWebView 的 ValueCallback）。 */
    private interface UaJsCallback {
        void onResult(String value);
    }

    private static void evalUaJs(final Object wv, String js, final UaJsCallback cb) {
        try {
            if (wv instanceof WebView) {
                ((WebView) wv).evaluateJavascript(js, new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        cb.onResult(decodeJsString(value));
                    }
                });
                return;
            }
            Class<?> cbCls = Class.forName("com.alipay.mywebview.sdk.ValueCallback", true,
                    wv.getClass().getClassLoader());
            Object proxy = Proxy.newProxyInstance(cbCls.getClassLoader(), new Class[]{cbCls},
                    new java.lang.reflect.InvocationHandler() {
                        @Override
                        public Object invoke(Object proxyObj, Method method, Object[] args) {
                            if ("onReceiveValue".equals(method.getName()) && args != null && args.length > 0) {
                                cb.onResult(args[0] == null ? "" : decodeJsString(String.valueOf(args[0])));
                            }
                            return null;
                        }
                    });
            Method m = wv.getClass().getMethod("evaluateJavascript", String.class, cbCls);
            m.setAccessible(true);
            m.invoke(wv, js, proxy);
        } catch (Throwable t) {
            Log.i(TAG + " WebView执行JS失败: " + t);
            cb.onResult("");
        }
    }

    private static void loadUaHtml(Object wv, String html) {
        try {
            if (wv instanceof WebView) {
                ((WebView) wv).loadDataWithBaseURL(YUYAN_COTTAGE_URL, html, "text/html", "utf-8", null);
            } else {
                Method m = wv.getClass().getMethod("loadDataWithBaseURL", String.class, String.class,
                        String.class, String.class, String.class);
                m.setAccessible(true);
                m.invoke(wv, YUYAN_COTTAGE_URL, html, "text/html", "utf-8", null);
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    /** 必须在主线程调用：创建隐藏 WebView 并加载 UA SDK 脚本。 */
    private static void createUaWebViewOnMain() {
        destroyUaWebViewOnMain();
        Context ctx = getAppContext();
        if (ctx == null) {
            return;
        }
        try {
            Object wv = createUaWebViewInstance(ctx);
            applyUaWebViewSettings(wv);
            try {
                int w = ctx.getResources().getDisplayMetrics().widthPixels;
                int h = ctx.getResources().getDisplayMetrics().heightPixels;
                if (w <= 0) {
                    w = 1080;
                }
                if (h <= 0) {
                    h = 1920;
                }
                android.view.View view = (android.view.View) wv;
                view.measure(android.view.View.MeasureSpec.makeMeasureSpec(
                                w, android.view.View.MeasureSpec.EXACTLY),
                        android.view.View.MeasureSpec.makeMeasureSpec(
                                h, android.view.View.MeasureSpec.EXACTLY));
                view.layout(0, 0, w, h);
            } catch (Throwable ignored) {
            }
            if (wv instanceof WebView) {
                try {
                    ((WebView) wv).setWebViewClient(new android.webkit.WebViewClient() {
                        @Override
                        public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                            Log.i(TAG + " WebView加载失败(" + errorCode + ") " + failingUrl + " " + description);
                        }

                        @Override
                        public void onReceivedSslError(WebView view,
                                                       android.webkit.SslErrorHandler handler, android.net.http.SslError error) {
                            Log.i(TAG + " WebView SSL错误: " + (error == null ? "" : error.getUrl()));
                            handler.cancel();
                        }
                    });
                } catch (Throwable ignored) {
                }
            }
            uaWebView = wv;
            uaWebViewReady = false;
            long hour = System.currentTimeMillis() / 1000L / 3600L;
            // 与 12-28 早上稳定 APK 完全一致：旧 UA SDK（requestSmsCode.js）+ 页面内每 250ms 派发
            // touchstart/touchmove/touchend + scroll 合成事件，隐藏系统 WebView 生成 jsonUa；
            // 不注入 Cookie、不派发原生手势、不覆盖 isTrusted、不走真实H5页面。
            String html = "<html><head><meta charset='utf-8'>"
                    + "<meta name='viewport' content='width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no'>"
                    + "<style>html,body{margin:0;padding:0;width:100%;height:100%;overflow:auto;background:#fff}</style>"
                    + "</head><body><div id='app' style='height:2000px'>bless</div>"
                    + "<script>window.json_ua=null;(function(){var n=0;setInterval(function(){n++;try{var x=100+(n%80),y=200+(n%120);"
                    + "['touchstart','touchmove','touchend'].forEach(function(tp){try{var e=new Event(tp,{bubbles:true,cancelable:true});"
                    + "var touch={identifier:n,target:document.body,clientX:x,clientY:y,pageX:x,pageY:y,screenX:x,screenY:y};"
                    + "e.touches=tp==='touchend'?[]:[touch];e.targetTouches=e.touches;e.changedTouches=[touch];document.body.dispatchEvent(e);}catch(er){}});"
                    + "try{window.scrollTo(0,(n%6)*20);window.dispatchEvent(new Event('scroll'));}catch(er){}}catch(er){}},250);})();</script>"
                    + "<script src='https://rds.alipay.com/ua_myuser_service_tinyapp_requestSmsCode.js?t="
                    + hour + "'></script></body></html>";
            loadUaHtml(wv, html);
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            destroyUaWebViewOnMain();
        }
    }

    /**
     * 向隐藏 WebView 派发原生 MotionEvent（点击/轻扫），让 UA SDK 采集到 isTrusted=true 的触摸事件序列。
     * 20:43 实测：不注入事件时 jsonUa 长度恒定为 534 且写接口 758304；
     * 19:53 用 JS new Event() 伪造事件（isTrusted=false、250ms 机械循环）token 1024→1216 也 758304；
     * 真实 H5 手动操作时 token 长度随触摸事件变化 768→1451，故改为原生输入事件 + 随机手势/间隔。
     */
    private static void startUaGestureInjection(final Object wv) {
        if (!(wv instanceof android.view.View)) {
            return;
        }
        final android.view.View view = (android.view.View) wv;
        try {
            Context ctx = getAppContext();
            if (ctx != null) {
                int pw = ctx.getResources().getDisplayMetrics().widthPixels;
                int ph = ctx.getResources().getDisplayMetrics().heightPixels;
                if (pw <= 0) {
                    pw = 1080;
                }
                if (ph <= 0) {
                    ph = 1920;
                }
                view.measure(android.view.View.MeasureSpec.makeMeasureSpec(
                                pw, android.view.View.MeasureSpec.EXACTLY),
                        android.view.View.MeasureSpec.makeMeasureSpec(
                                ph, android.view.View.MeasureSpec.EXACTLY));
                view.layout(0, 0, pw, ph);
            }
        } catch (Throwable ignored) {
        }
        final int w = Math.max(1, view.getWidth());
        final int h = Math.max(1, view.getHeight());
        int child = 0;
        try {
            if (view instanceof android.view.ViewGroup) {
                child = ((android.view.ViewGroup) view).getChildCount();
            }
        } catch (Throwable ignored) {
        }
        final Handler hd = new Handler(Looper.getMainLooper());
        uaGestureHandler = hd;
        final int gen = ++uaGestureGen;
        final java.util.Random rnd = new java.util.Random();
        Log.i(TAG + " 启动原生手势注入 gen=" + gen + " size=" + w + "x" + h + " children=" + child);
        hd.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (gen != uaGestureGen || uaWebView != wv) {
                    return;
                }
                try {
                    performNativeGesture(view, hd, gen, wv, rnd, w, h);
                } catch (Throwable ignored) {
                }
                hd.postDelayed(this, 500 + rnd.nextInt(1200));
            }
        }, 350);
    }

    private static void performNativeGesture(final android.view.View view, final Handler hd, final int gen,
                                             final Object wv, final java.util.Random rnd,
                                             final int w, final int h) {
        final long downTime = android.os.SystemClock.uptimeMillis();
        final float x0 = w * (0.12f + rnd.nextFloat() * 0.76f);
        final float y0 = h * (0.15f + rnd.nextFloat() * 0.65f);
        final float pressure = 0.55f + rnd.nextFloat() * 0.4f;
        final float size = 0.5f + rnd.nextFloat() * 0.5f;
        dispatchTouchEventCompat(view, downTime, android.view.MotionEvent.ACTION_DOWN, x0, y0, pressure, size);
        final boolean swipe = rnd.nextFloat() < 0.35f;
        if (!swipe) {
            final int moves = 1 + rnd.nextInt(2);
            final int stepMs = 22 + rnd.nextInt(38);
            final float jx = (rnd.nextFloat() - 0.5f) * 14f;
            final float jy = (rnd.nextFloat() - 0.5f) * 14f;
            for (int i = 1; i <= moves; i++) {
                final int idx = i;
                hd.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != uaGestureGen || uaWebView != wv) {
                            return;
                        }
                        float x = x0 + jx * idx / moves;
                        float y = y0 + jy * idx / moves;
                        dispatchTouchEventCompat(view, downTime, android.view.MotionEvent.ACTION_MOVE, x, y, pressure, size);
                    }
                }, stepMs * i);
            }
            hd.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (gen != uaGestureGen || uaWebView != wv) {
                        return;
                    }
                    dispatchTouchEventCompat(view, downTime, android.view.MotionEvent.ACTION_UP,
                            x0 + jx, y0 + jy, pressure, size);
                }
            }, stepMs * moves + 35 + rnd.nextInt(70));
        } else {
            final int steps = 5 + rnd.nextInt(4);
            final int totalMs = 130 + rnd.nextInt(190);
            final float dx = (rnd.nextFloat() - 0.5f) * w * 0.6f;
            final float dy = (rnd.nextFloat() - 0.5f) * h * 0.4f;
            final float curve = (rnd.nextFloat() - 0.5f) * 60f;
            for (int i = 1; i <= steps; i++) {
                final int idx = i;
                hd.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != uaGestureGen || uaWebView != wv) {
                            return;
                        }
                        float t = (float) idx / steps;
                        float x = x0 + dx * t + curve * t * (1 - t);
                        float y = y0 + dy * t + curve * 0.5f * t * (1 - t);
                        int action = idx == steps ? android.view.MotionEvent.ACTION_UP
                                : android.view.MotionEvent.ACTION_MOVE;
                        dispatchTouchEventCompat(view, downTime, action, x, y, pressure, size);
                    }
                }, totalMs * i / steps);
            }
        }
    }

    private static void dispatchTouchEventCompat(final android.view.View view, long downTime, int action,
                                                float x, float y, float pressure, float size) {
        try {
            long now = android.os.SystemClock.uptimeMillis();
            android.view.MotionEvent ev = android.view.MotionEvent.obtain(downTime, now, action, x, y, 0);
            ev.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            view.dispatchTouchEvent(ev);
            ev.recycle();
        } catch (Throwable ignored) {
        }
    }

    /** 打印一次隐藏 WebView 的环境信息，便于定位 jsonUa 被服务端拒绝的原因。 */
    private static void logUaWebViewEnv(Object wv) {
        try {
            evalUaJs(wv,
                    "(function(){try{var u=(window.json_ua&&window.json_ua.toString)?window.json_ua.toString():'';"
                            + "return JSON.stringify({ua:(navigator.userAgent||'').slice(0,140),"
                            + "uaFullLen:(navigator.userAgent||'').length,"
                            + "href:String(location.href),ref:String(document.referrer),"
                            + "plugins:(navigator.plugins&&navigator.plugins.length)||0,"
                            + "bridge:typeof window.AlipayJSBridge,"
                            + "sw:screen.width,sh:screen.height,dpr:devicePixelRatio,"
                            + "iw:innerWidth,ih:innerHeight,vis:document.visibilityState,"
                            + "evt:(window.__uaDiag&&window.__uaDiag.t)||0,"
                            + "evtTrusted:(window.__uaDiag&&window.__uaDiag.tr)||0,"
                            + "uaLen:u.length,uaHead:u.slice(0,48),uaDots:(u.match(/\\./g)||[]).length});"
                            + "}catch(e){return 'err:'+e;}})()",
                    new UaJsCallback() {
                        @Override
                        public void onResult(String value) {
                            Log.i(TAG + " WebView环境: " + value);
                        }
                    });
        } catch (Throwable ignored) {
        }
    }

    /** 主线程轮询直到 window.json_ua 有值且再等 3 秒让异步指纹收集稳定，然后取一次 token。 */
    private static void waitUaWebViewReady(final Object wv, final long deadline,
                                           final boolean gotValue, final Object[] result,
                                           final CountDownLatch latch) {
        if (uaWebView != wv) {
            latch.countDown();
            return;
        }
        Handler h = new Handler(Looper.getMainLooper());
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (uaWebView != wv) {
                    latch.countDown();
                    return;
                }
                try {
                    evalUaJs(wv,
                            "(function(){try{return (window.json_ua&&window.json_ua.toString)?window.json_ua.toString():'';}catch(e){return '';}})()",
                            new UaJsCallback() {
                                @Override
                                public void onResult(String v) {
                                    long now = System.currentTimeMillis();
                                    if (v != null && !v.isEmpty()) {
                                        if (!gotValue) {
                                            // 等 1500ms 让原生触摸手势/兜底事件先被 UA SDK 采样进初始 token
                                            waitUaWebViewReady(wv, now + 1500L, true, result, latch);
                                        } else if (now >= deadline) {
                                            uaWebViewReady = true;
                                            logUaWebViewEnv(wv);
                                            result[0] = v;
                                            latch.countDown();
                                        } else {
                                            waitUaWebViewReady(wv, deadline, true, result, latch);
                                        }
                                    } else if (now < deadline) {
                                        waitUaWebViewReady(wv, deadline, gotValue, result, latch);
                                    } else {
                                        latch.countDown();
                                    }
                                }
                            });
                } catch (Throwable t) {
                    latch.countDown();
                }
            }
        }, 500);
    }

    /** 主线程调用：取一次 window.json_ua.toString()。 */
    private static void evaluateJsonUa(final Object wv, final Object[] result,
                                       final CountDownLatch latch) {
        try {
            evalUaJs(wv,
                    "(function(){try{return (window.json_ua&&window.json_ua.toString)?window.json_ua.toString():'';}catch(e){return '';}})()",
                    new UaJsCallback() {
                        @Override
                        public void onResult(String value) {
                            result[0] = value;
                            latch.countDown();
                        }
                    });
        } catch (Throwable t) {
            latch.countDown();
        }
    }

    private static String decodeJsString(String value) {
        String v = value == null ? "" : value;
        if (v.startsWith("\"") && v.endsWith("\"") && v.length() >= 2) {
            try {
                v = new JSONArray("[" + v + "]").optString(0, "");
            } catch (Throwable ignored) {
            }
        }
        return "null".equals(v) ? "" : v;
    }

    private static void destroyUaWebViewOnMain() {
        uaGestureGen++;
        if (uaGestureHandler != null) {
            try {
                uaGestureHandler.removeCallbacksAndMessages(null);
            } catch (Throwable ignored) {
            }
        }
        if (uaWebView != null) {
            try {
                if (uaWebView instanceof WebView) {
                    ((WebView) uaWebView).destroy();
                } else {
                    invokeMethod(uaWebView, "destroy", new Class[]{}, new Object[]{});
                }
            } catch (Throwable ignored) {
            }
            uaWebView = null;
        }
        uaWebViewReady = false;
    }

    private static void scheduleUaWebViewDestroy() {
        Handler main = new Handler(Looper.getMainLooper());
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (uaWebView != null
                        && System.currentTimeMillis() - uaWebViewLastUse >= UA_WEBVIEW_IDLE_DESTROY_MS) {
                    destroyUaWebViewOnMain();
                    Log.i(TAG + " WebView jsonUa 空闲已销毁");
                }
            }
        }, UA_WEBVIEW_IDLE_DESTROY_MS + 1000L);
    }

    /**
     * 取 antfans 网关鉴权 cookie：只取 www.alipay.com 的 WebView cookie（19:53/20:27 验证可用）。
     * 不能把 render.alipay.com / mgs-normal.antfans.com 域 cookie 或响应 Set-Cookie（acw_tc/sessionId）
     * 拼进 Cookie 头：20:00/20:27 实测带额外 cookie 会被 Tengine 405（Punish-Loc=keepper）。
     * 登录会话用请求头 sessionId 回带（见 captureSessionId）。
     */
    private static String getAlipayCookie() {
        Map<String, String> cookies = new java.util.LinkedHashMap<>();
        collectWebViewCookies(cookies, "https://www.alipay.com");
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : cookies.entrySet()) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    /** 仅输出 cookie 名（不打值），用于排查直连回带的 cookie 组成。 */
    private static String cookieNames(String cookie) {
        if (cookie == null || cookie.isEmpty()) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder("[");
        for (String part : cookie.split(";")) {
            String kv = part.trim();
            int eq = kv.indexOf('=');
            if (eq > 0) {
                if (sb.length() > 1) {
                    sb.append(',');
                }
                sb.append(kv.substring(0, eq).trim());
            }
        }
        return sb.append(']').toString();
    }

    private static void collectWebViewCookies(Map<String, String> out, String url) {
        try {
            String c = android.webkit.CookieManager.getInstance().getCookie(url);
            if (c == null || c.isEmpty()) {
                return;
            }
            for (String part : c.split(";")) {
                String kv = part.trim();
                int eq = kv.indexOf('=');
                if (eq > 0) {
                    out.put(kv.substring(0, eq).trim(), kv.substring(eq + 1).trim());
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 捕获会话 sessionId：优先读响应头 sessionId/sessionid（H5 fishhook-sdk web 路径），
     * 响应头没有时从 Set-Cookie 的 sessionId 项取值（mgs-normal 网关实测只通过 Set-Cookie 下发）。
     * 无论来源如何，都只作为请求头 sessionId 回带，绝不能塞进 Cookie 头（20:27 实测会 405）。
     */
    private static boolean captureSessionId(HttpURLConnection conn) {
        try {
            Map<String, java.util.List<String>> hdr = conn.getHeaderFields();
            if (hdr == null) {
                return false;
            }
            String fromSetCookie = "";
            for (Map.Entry<String, java.util.List<String>> e : hdr.entrySet()) {
                String k = e.getKey();
                if (k == null || e.getValue() == null) {
                    continue;
                }
                if ("sessionId".equalsIgnoreCase(k) || "sessionid".equalsIgnoreCase(k)) {
                    for (String v : e.getValue()) {
                        if (v != null && !v.trim().isEmpty()) {
                            cachedSessionId = v.trim();
                            return true;
                        }
                    }
                } else if ("Set-Cookie".equalsIgnoreCase(k)) {
                    for (String sc : e.getValue()) {
                        if (sc == null) {
                            continue;
                        }
                        int semi = sc.indexOf(';');
                        String kv = semi > 0 ? sc.substring(0, semi) : sc;
                        int eq = kv.indexOf('=');
                        if (eq <= 0) {
                            continue;
                        }
                        String name = kv.substring(0, eq).trim();
                        String val = kv.substring(eq + 1).trim();
                        if (("sessionId".equalsIgnoreCase(name) || "sessionid".equalsIgnoreCase(name))
                                && !val.isEmpty()) {
                            fromSetCookie = val;
                        }
                    }
                }
            }
            if (!fromSetCookie.isEmpty()) {
                cachedSessionId = fromSetCookie;
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 仅输出响应 Set-Cookie 的 cookie 名（不打值），用于排查网关下发了什么。 */
    private static String collectSetCookieNames(HttpURLConnection conn) {
        StringBuilder captured = new StringBuilder();
        try {
            Map<String, java.util.List<String>> hdr = conn.getHeaderFields();
            if (hdr == null) {
                return "";
            }
            for (Map.Entry<String, java.util.List<String>> e : hdr.entrySet()) {
                if (e.getKey() == null || !"Set-Cookie".equalsIgnoreCase(e.getKey())
                        || e.getValue() == null) {
                    continue;
                }
                for (String sc : e.getValue()) {
                    if (sc == null) {
                        continue;
                    }
                    int semi = sc.indexOf(';');
                    String kv = semi > 0 ? sc.substring(0, semi) : sc;
                    int eq = kv.indexOf('=');
                    if (eq <= 0) {
                        continue;
                    }
                    String name = kv.substring(0, eq).trim();
                    if (!name.isEmpty()) {
                        if (captured.length() > 0) {
                            captured.append(',');
                        }
                        captured.append(name);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return captured.toString();
    }

    /** 取支付宝客户端版本号（用于 X-Alipay-Version 头 / UA 拼接），兜底用 PackageManager。 */
    private static String getAlipayVersionStr() {
        try {
            // AlipayVersion 类在 io.github.Dragon813.sesame.entity 包，这里用链式调用避免显式 import，
            // getAlipayVersion()/getVersionString() 已被 MiniGameVendorReporter 验证可用。
            String s = ApplicationHook.getAlipayVersion().getVersionString();
            if (s != null && !s.isEmpty()) {
                return s;
            }
        } catch (Throwable ignored) {
        }
        try {
            return ApplicationHook.getContext().getPackageManager()
                    .getPackageInfo(ApplicationHook.getContext().getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * 构造支付宝 H5/小程序风格完整 User-Agent（对齐页面 x-user-agent 头）。
     * 仿 MiniGameVendorReporter.dynamicUa：系统 http.agent + Nebula / AlipayClient 段。
     */
    private static String getAlipayUa() {
        try {
            String captured = capturedH5Ua;
            if (captured != null && !captured.isEmpty()) {
                return captured;
            }
            // 保持 22:08 已验证清扫/喂鱼成功的 UA 策略；不主动试探强校验点水面接口，避免风控。
            String ver = getAlipayVersionStr();
            String myUa = myWebViewUa;
            if (myUa != null && !myUa.isEmpty()) {
                if (myUa.contains("AlipayClient/")) {
                    return myUa;
                }
                return myUa + " NebulaSDK/1.8.100112 Nebula AlipayDefined(nt:WIFI,ws:360|0|2.0,ac:sp)"
                        + " AliApp(AP/" + ver + ") AlipayClient/" + ver
                        + " Language/zh-Hans useStatusBar/true isConcaveScreen/false Region/CNAriver/" + ver;
            }
            String systemUa;
            try {
                systemUa = android.webkit.WebSettings.getDefaultUserAgent(ApplicationHook.getContext());
            } catch (Throwable t) {
                systemUa = System.getProperty("http.agent");
            }
            if (systemUa == null || systemUa.isEmpty()) {
                systemUa = "Mozilla/5.0 (Linux; Android " + android.os.Build.VERSION.SDK_INT + ")";
            }
            return systemUa + " NebulaSDK/1.8.100112 Nebula AliApp(AP/" + ver
                    + ") AlipayClient/" + ver;
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 拼装 2026-12-29 22:26/22:27 手动成功请求头里的真实 x-user-agent：
     * Chrome/151.0.7922.6 MYWeb/1.13.151.261204145518 UWS/3.22.2.9999
     * UCBS/3.22.2.9999_220000000000 ChannelId(3)。
     * 之前写成 Chrome/126 与手动成功请求头不一致；隐藏 WebView 和请求头统一使用该 UA。
     */
    private static String buildH5UserAgent() {
        try {
            String ver = getAlipayVersionStr();
            String rel = android.os.Build.VERSION.RELEASE;
            if (rel == null || rel.isEmpty()) {
                rel = "10";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("Mozilla/5.0 (Linux; Android ").append(rel).append("; ")
                    .append(android.os.Build.MODEL).append(" Build/").append(android.os.Build.DISPLAY)
                    .append("; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/151.0.7922.6")
                    .append(" MYWeb/1.13.151.261204145518 UWS/3.22.2.9999 UCBS/3.22.2.9999_220000000000")
                    .append(" Mobile Safari/537.36 ChannelId(3) NebulaSDK/1.8.100112 Nebula")
                    .append(" AlipayDefined(nt:WIFI,ws:360|0|2.0,ac:sp) AliApp(AP/").append(ver)
                    .append(") AlipayClient/").append(ver)
                    .append(" Language/zh-Hans useStatusBar/true isConcaveScreen/false Region/CNAriver/")
                    .append(ver);
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 把支付宝登录态 Cookie 注入隐藏 WebView 的 CookieManager：
     * 真实 H5 页面加载 UA SDK 脚本、脚本向 rds.alipay.com/collect.alipay.com 上报指纹时都会带这些 Cookie
     * （日志里脚本请求带 devKeySet / ALIPAYJSESSIONID 等），隐藏 WebView 没有 Cookie 时 UA SDK 生成的行为指纹不完整。
     */
    private static void injectAlipayCookiesToWebView() {
        try {
            String cookie = getAlipayCookie();
            if (cookie == null || cookie.isEmpty()) {
                return;
            }
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            try {
                cm.setAcceptCookie(true);
            } catch (Throwable ignored) {
            }
            if (uaWebView instanceof WebView) {
                try {
                    cm.setAcceptThirdPartyCookies((WebView) uaWebView, true);
                } catch (Throwable ignored) {
                }
            }
            String[] urls = new String[]{
                    "https://rds.alipay.com",
                    "https://render.alipay.com",
                    "https://collect.alipay.com",
                    "https://gw.alipayobjects.com",
                    GATEWAY
            };
            int count = 0;
            Object myCookieManager = null;
            Method mySetCookie = null;
            Method myFlush = null;
            if (uaWebView != null && !(uaWebView instanceof WebView)) {
                try {
                    Class<?> cmCls = Class.forName("com.alipay.mywebview.sdk.CookieManager", true,
                            uaWebView.getClass().getClassLoader());
                    myCookieManager = cmCls.getMethod("getInstance").invoke(null);
                    if (myCookieManager != null) {
                        mySetCookie = myCookieManager.getClass().getMethod("setCookie", String.class, String.class);
                        mySetCookie.setAccessible(true);
                        myFlush = myCookieManager.getClass().getMethod("flush");
                        myFlush.setAccessible(true);
                    }
                } catch (Throwable ignored) {
                }
            }
            for (String url : urls) {
                for (String part : cookie.split(";")) {
                    String kv = part.trim();
                    if (kv.isEmpty() || kv.indexOf('=') <= 0) {
                        continue;
                    }
                    String full = kv + "; Path=/";
                    cm.setCookie(url, full);
                    if (mySetCookie != null) {
                        try {
                            mySetCookie.invoke(myCookieManager, url, full);
                        } catch (Throwable ignored) {
                        }
                    }
                    count++;
                }
            }
            cm.flush();
            if (myFlush != null) {
                try {
                    myFlush.invoke(myCookieManager);
                } catch (Throwable ignored) {
                }
            }
            Log.i(TAG + " 已注入支付宝Cookie到隐藏WebView(" + count + ")");
        } catch (Throwable t) {
            Log.i(TAG + " 注入WebView Cookie失败: " + t);
        }
    }

    

    private static String readAll(InputStream in) throws Exception {
        if (in == null) {
            return "";
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int len;
        while ((len = in.read(buf)) != -1) {
            baos.write(buf, 0, len);
        }
        return new String(baos.toByteArray(), "UTF-8");
    }

    private static String clip(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 500 ? s.substring(0, 500) + "...(cut)" : s;
    }

    /** 把响应里的鲸探 userId 缓存下来（供后续请求头 uid 使用）。字段名兼容 userId/uid。 */
    public static void updateCachedUidFromResp(String resp) {
        if (resp == null || resp.isEmpty() || !cachedJTUid.isEmpty()) {
            return;
        }
        try {
            JSONObject jo = new JSONObject(resp);
            JSONObject ui = jo.optJSONObject("userInfo");
            if (ui != null) {
                // 抓包确认：fetchUserInfo/queryBlessMainPage 响应里 userInfo 的键名是 userId（不是 uid）
                String uid = ui.optString("userId", "");
                if (uid.isEmpty()) {
                    uid = ui.optString("uid", "");
                }
                if (!uid.isEmpty()) {
                    cachedJTUid = uid;
                    Log.i(TAG + " 缓存鲸探 uid=" + uid);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    // ==================== 业务方法（入参已确认） ====================

    /** 祈福主页：返回原始响应（含 userInfo.uid / totalGoodwill / hasLogin）。 */
    public static String queryBlessMainPage() {
        String resp = request(QUERY_BLESS_MAIN_PAGE, null, false);
        updateCachedUidFromResp(resp);
        return resp;
    }

    /**
     * 交互任务列表：mainTaskList（taskId/taskDepId/status/bAccept/actionType/rewardConfigList）。
     * 入参（抓包确认）：channelType=ARTIFACT_V2 / channelId=POND / queryTaskType=TOP_REWARDING；
     * 不传会返回 bizStatusCode=10001 信息非法。
     */
    public static String getInteractiveTasks() {
        JSONObject biz = new JSONObject();
        try {
            biz.put("channelType", "ARTIFACT_V2");
            biz.put("channelId", "POND");
            biz.put("queryTaskType", "TOP_REWARDING");
        } catch (Throwable ignored) {
        }
        return request(GET_INTERACTIVE_TASKS, biz, false);
    }

    /** 任务气泡：可领取的善意气泡列表。入参（抓包确认）：channelId=POND / channelType=ARTIFACT_V2。 */
    public static String queryTaskBubble() {
        JSONObject biz = new JSONObject();
        try {
            biz.put("channelId", "POND");
            biz.put("channelType", "ARTIFACT_V2");
        } catch (Throwable ignored) {
        }
        return request(QUERY_TASK_BUBBLE, biz, false);
    }

    /** 主页善意值。 */
    public static String queryBlessUserMainGoodwill() {
        return request(QUERY_BLESS_USER_MAIN_GOODWILL, null, false);
    }

    /** 小屋外部信息（异步）：含签到状态 bSigned / alreadySignDays。 */
    public static String queryCottageOutsideAsync() {
        return request(QUERY_COTTAGE_OUTSIDE_ASYNC, null, false);
    }

    /**
     * 小屋外部信息（含 growInfo.nftId = 池塘 nftId）。入参（抓包确认）：showNpcGoodwillEcho="true"。
     * 也用于探测「我的家园」数据是否已加载完成。
     */
    public static String queryCottageOutside() {
        JSONObject biz = new JSONObject();
        try {
            biz.put("showNpcGoodwillEcho", "true");
        } catch (Throwable ignored) {
        }
        return request(QUERY_COTTAGE_OUTSIDE, biz, false);
    }

    /** 小屋房间信息（无业务入参）：含 cottageMediationRoom.artifactList（MUYU/ROSARY 法器 nftId）。 */
    public static String queryCottageRoom() {
        return request(QUERY_COTTAGE_ROOM, null, false);
    }

    /** 聚宝阁供位领取善念：claimSlotList 每项 {"shelfId":"1","slotIndex":1}，响应 goodwillIncr。 */
    public static String batchClaimSlotsGoodWill(JSONArray claimSlotList) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("claimSlotList", claimSlotList == null ? new JSONArray() : claimSlotList);
        } catch (Throwable ignored) {
        }
        return request(BATCH_CLAIM_SLOTS_GOODWILL, biz, false);
    }

    /**
     * 藏宝阁背包（可摆放藏品，2027-01-01 手动抓包）：scene=SUBORDINATE /
     * subCategory=QIFU_TREASURE_BLESSING_GIFT / needShowSubCategoryList=0 /
     * needSubCategoryAssetQuantity=1 / pageNum=1 / pageSize=18，无需 jsonUa。
     * 响应 backpackAssetPage.backpackAssetList[]（assetId/assetName/assetLevel/assetType/
     * backpackButton.clickStatus/statusLabel，clickStatus=true 且 statusLabel 非 SHOW_ING 即可摆放）。
     */
    public static String pageQueryBlessTreasureBackpack() {
        JSONObject biz = new JSONObject();
        try {
            biz.put("scene", "SUBORDINATE");
            biz.put("subCategory", "QIFU_TREASURE_BLESSING_GIFT");
            biz.put("needShowSubCategoryList", 0);
            biz.put("needSubCategoryAssetQuantity", 1);
            biz.put("pageNum", 1);
            biz.put("pageSize", 18);
        } catch (Throwable ignored) {
        }
        return request(PAGE_QUERY_BLESS_BACKPACK, biz, false);
    }

    /**
     * 藏宝阁供位摆放/取下藏品（2027-01-01 手动抓包）：
     * PLACE 入参 {treasureShelfId,slotIndex,assetId,assetType,slotType,operateType=PLACE,jsonUa}；
     * REMOVE 入参额外带 slotAssetId（slotAssetId 传 null 时不带该字段）；
     * 响应 {"bizStatusCode":10000,"bizStatusMessage":"","goodwillIncr":0}，写操作需 jsonUa。
     */
    public static String operateTreasureRoomShelfSlotAsset(int treasureShelfId, int slotIndex, String assetId,
                                                           String assetType, String slotType, String operateType,
                                                           String slotAssetId) {
        if (slotIndex <= 0 || assetId == null || assetId.isEmpty() || operateType == null || operateType.isEmpty()) {
            return null;
        }
        JSONObject biz = new JSONObject();
        try {
            biz.put("treasureShelfId", treasureShelfId);
            biz.put("slotIndex", slotIndex);
            biz.put("assetId", assetId);
            biz.put("assetType", assetType == null || assetType.isEmpty() ? "NFT" : assetType);
            if (slotAssetId != null && !slotAssetId.isEmpty()) {
                biz.put("slotAssetId", slotAssetId);
            }
            biz.put("slotType", slotType == null || slotType.isEmpty() ? "BLESSING_SLOT" : slotType);
            biz.put("operateType", operateType);
        } catch (Throwable ignored) {
        }
        return request(OPERATE_TREASURE_ROOM_SHELF_SLOT_ASSET, biz, true);
    }

    /**
     * 祈福藏品/池塘信息（含 growInfo.nftId、feedFishInfo、freeFishInfo、interactionRule）。
     * 入参（抓包确认）：artifactType=POND / nftId=池塘 nftId；不传会返回 bizStatusCode=10001 信息非法。
     */
    public static String queryBlessArtifactInfo(String nftId) {
        return queryBlessArtifactInfo("POND", nftId);
    }

    public static String queryBlessArtifactInfo(String artifactType, String nftId) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("artifactType", artifactType == null || artifactType.isEmpty() ? "POND" : artifactType);
            biz.put("nftId", nftId == null ? "" : nftId);
        } catch (Throwable ignored) {
        }
        return request(QUERY_BLESS_ARTIFACT_INFO, biz, false);
    }

    /** 祈福藏品进度（growInfo.nftId / artifactType / freeFishNum）。 */
    public static String queryBlessArtifactProgress() {
        return request(QUERY_BLESS_ARTIFACT_PROGRESS, null, false);
    }

    /** 祈福藏品进度（抓包入参：nftId，池塘/藏品的 nftId）。 */
    public static String queryBlessArtifactProgress(String nftId) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("nftId", nftId);
        } catch (Throwable ignored) {
        }
        return request(QUERY_BLESS_ARTIFACT_PROGRESS, biz, false);
    }

    /** 祈福道场（道场列表 recommendStrangerList 等）。 */
    public static String queryBlessDojo() {
        return request(QUERY_BLESS_DOJO, null, false);
    }

    /**
     * 引导交互好友（H5 源码：queryGuideInteractFriend({scene, alipayUidList})）。
     * 入参缺失会返回 10001 信息非法；响应 blessFriend{userId=鲸探 uid, alipayUserId}。
     *
     * @param scene       场景（"cottage"/"pond" 等，去拜访用 "cottage"）
     * @param alipayUids  支付宝好友 uid 列表
     */
    public static String queryGuideInteractFriend(String scene, JSONArray alipayUids) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("scene", scene == null || scene.isEmpty() ? "cottage" : scene);
            biz.put("alipayUidList", alipayUids == null ? new JSONArray() : alipayUids);
        } catch (Throwable ignored) {
        }
        return request(QUERY_GUIDE_INTERACT_FRIEND, biz, false);
    }

    /**
     * 祈福好友榜（好友列表）。入参（抓包确认）：
     * queryType=ALL_FRIEND / pageNum / pageSize / alipayUidList；响应 friendList[] 含 userId=鲸探 uid。
     */
    public static String pageQueryBlessFriendRank(JSONArray alipayUids, int pageNum, int pageSize) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("queryType", "ALL_FRIEND");
            biz.put("pageNum", pageNum);
            biz.put("pageSize", pageSize);
            biz.put("alipayUidList", alipayUids == null ? new JSONArray() : alipayUids);
        } catch (Throwable ignored) {
        }
        return request(PAGE_QUERY_BLESS_FRIEND_RANK, biz, false);
    }

    /** 客态交互场景（好友家园）。入参（抓包确认）：friendUid。 */
    public static String queryGuestInteractScene(String friendUid) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("friendUid", friendUid);
        } catch (Throwable ignored) {
        }
        return request(QUERY_GUEST_INTERACT_SCENE, biz, false);
    }

    /**
     * 陌生人客态交互场景（走出山门拜访任务）。2026-12-30 手动抓包入参：
     * userId=自己鲸探 uid、friendUid=陌生人 uid、type="1"；
     * 响应 guestInteractScene 含 interactScene=strangerPondClick/strangerCleanRoom、
     * canStrangerPlay、canStrangerCottageClean 等。
     */
    public static String queryStrangerInteractScene(String strangerUid) {
        if (cachedJTUid.isEmpty()) {
            ensureJTUid();
        }
        JSONObject biz = new JSONObject();
        try {
            biz.put("userId", getCurrentUid());
            biz.put("friendUid", strangerUid == null ? "" : strangerUid);
            biz.put("type", "1");
        } catch (Throwable ignored) {
        }
        return request(QUERY_GUEST_INTERACT_SCENE, biz, false);
    }

    /** 推荐一个陌生人（无业务入参；响应 strangerUid，每次调用返回一个推荐陌生人）。 */
    public static String queryRecommendStranger() {
        return request(QUERY_RECOMMEND_STRANGER, null, false);
    }

    /** 客态小屋外部信息（拜访好友家园）。入参（抓包确认）：targetUid=好友鲸探 uid（可带 alipayAvatar）。 */
    public static String queryGuestCottageOutside(String targetUid) {
        return queryGuestCottageOutside(targetUid, "");
    }

    public static String queryGuestCottageOutside(String targetUid, String alipayAvatar) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("targetUid", targetUid);
            if (alipayAvatar != null && !alipayAvatar.isEmpty()) {
                biz.put("alipayAvatar", alipayAvatar);
            }
        } catch (Throwable ignored) {
        }
        return request(QUERY_GUEST_COTTAGE_OUTSIDE, biz, false);
    }

    /** 大爱日历主页（入参 querySource，抓包值 "courtyard"）。 */
    public static String queryBlessCalendarMainPage(String querySource) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("querySource", querySource == null || querySource.isEmpty() ? "courtyard" : querySource);
        } catch (Throwable ignored) {
        }
        return request(QUERY_BLESS_CALENDAR_MAIN_PAGE, biz, false);
    }

    /** 参与大爱日历祈福主题（入参 subjectId；写操作需 jsonUa）。 */
    public static String participateBlessSubject(String subjectId) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("subjectId", subjectId == null ? "" : subjectId);
        } catch (Throwable ignored) {
        }
        return request(PARTICIPATE_BLESS_SUBJECT, biz, true, null, false);
    }

    /** 打开大爱日历每日许愿（入参 openSource="calendar"；写操作需 jsonUa）。 */
    public static String openCalendarDailyWish(String openSource) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("openSource", openSource == null || openSource.isEmpty() ? "calendar" : openSource);
        } catch (Throwable ignored) {
        }
        return request(OPEN_CALENDAR_DAILY_WISH, biz, true, null, false);
    }

    /**
     * 查询放生池背包（抓包入参：scene=SUBORDINATE / subCategory=QIFU_ARTIFACT_FISH /
     * needShowSubCategoryList=0 / needSubCategoryAssetQuantity=1 / pageNum=1 / pageSize=18）。
     * 返回 backpackAssetPage.backpackAssetList[]（assetType=ARTIFACT_FISH 的 assetId 即放生 propId）。
     */
    public static String pageQueryBlessBackpack() {
        JSONObject biz = new JSONObject();
        try {
            biz.put("scene", "SUBORDINATE");
            biz.put("subCategory", "QIFU_ARTIFACT_FISH");
            biz.put("needShowSubCategoryList", 0);
            biz.put("needSubCategoryAssetQuantity", 1);
            biz.put("pageNum", 1);
            biz.put("pageSize", 18);
        } catch (Throwable ignored) {
        }
        return request(PAGE_QUERY_BLESS_BACKPACK, biz, false);
    }

    /** 客态小屋房间信息（拜访好友家园）。入参（抓包确认）：targetUid=好友鲸探 uid。 */
    public static String queryGuestCottageRoom(String targetUid) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("targetUid", targetUid);
        } catch (Throwable ignored) {
        }
        return request(QUERY_GUEST_COTTAGE_ROOM, biz, false);
    }

    /**
     * 玩藏品（核心循环）。入参来自抓包：
     * nftId / playTimes / goodwillScore(0) / playMillisecond / type(END_UP) / sequence(随机)。
     */
    public static String blessPlayArtifact(String nftId, int playTimes, int goodwillScore,
                                           int playMillisecond, String type, int sequence) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("nftId", nftId);
            biz.put("playTimes", playTimes);
            biz.put("goodwillScore", goodwillScore);
            biz.put("playMillisecond", playMillisecond);
            biz.put("type", type == null ? "END_UP" : type);
            biz.put("sequence", sequence);
        } catch (Throwable ignored) {
        }
        return request(BLESS_PLAY_ARTIFACT, biz, true);
    }

    /**
     * 喂鱼。入参（抓包确认）：nftId / interactType / foodType / source=""。
     * interactType 取 feedFishDetailDTOList 里的 interactType（COMMON_FEED_FISH / FEED_FISH），
     * foodType 取同条目的 feedType（BIG/MIDDLE/SMALL 等）。
     */
    public static String blessFeedFish(String nftId, String interactType, String foodType) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("nftId", nftId);
            biz.put("interactType", interactType == null || interactType.isEmpty()
                    ? "COMMON_FEED_FISH" : interactType);
            biz.put("foodType", foodType == null || foodType.isEmpty() ? "SMALL" : foodType);
            biz.put("source", "");
        } catch (Throwable ignored) {
        }
        return request(BLESS_FEED_FISH, biz, true, null, false);
    }

    /** 给客人清洁小屋。入参：friendUid。 */
    public static String blessGuestCottageClean(String friendUid) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("friendUid", friendUid);
        } catch (Throwable ignored) {
        }
        return request(BLESS_GUEST_COTTAGE_CLEAN, biz, true, null, false);
    }

    /**
     * 给客人玩藏品（好友家点水面祈福）。2026-12-29 抓包确认：
     * 入参 friendUid / playTimes(=interactionRule.finishPlayTime=9) / playMillisecond(随机毫秒) /
     * sequence / type="GUEST_FINISH_PLAY" / bSendMessage=false / alipayNickName="" / alipayAvatar，
     * 成功响应 {"bizStatusCode":10000,"goodwillIncr":3,"recordId":...}。
     */
    public static String blessGuestPlayArtifact(String friendUid, int playTimes, int playMillisecond,
                                                int sequence, String alipayAvatar) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("friendUid", friendUid);
            biz.put("playTimes", playTimes);
            biz.put("playMillisecond", playMillisecond);
            biz.put("sequence", sequence);
            biz.put("type", "GUEST_FINISH_PLAY");
            biz.put("bSendMessage", false);
            biz.put("alipayNickName", "");
            biz.put("alipayAvatar", alipayAvatar == null ? "" : alipayAvatar);
        } catch (Throwable ignored) {
        }
        return request(BLESS_GUEST_PLAY_ARTIFACT, biz, true);
    }

    /** 给客人互动提醒（清洁成功后 H5 回传 recordId；抓包无 jsonUa）。 */
    public static String blessGuestInteractInform(String recordId) {
        if (recordId == null || recordId.isEmpty()) {
            return null;
        }
        JSONObject biz = new JSONObject();
        try {
            biz.put("recordId", recordId);
        } catch (Throwable ignored) {
        }
        return request(BLESS_GUEST_INTERACT_INFORM, biz, false);
    }

    /** 领取任务奖励。入参：taskId。 */
    public static String getTaskReward(String taskId) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("taskId", taskId);
        } catch (Throwable ignored) {
        }
        return request(GET_TASK_REWARD, biz, false);
    }

    /** 接受任务。入参：taskDepId。 */
    public static String acceptTask(String taskDepId) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("taskDepId", taskDepId);
        } catch (Throwable ignored) {
        }
        return request(ACCEPT_TASK, biz, false);
    }

    /** 触发任务。入参：taskId / bizNo(时间戳)。 */
    public static String userTriggerTask(String taskId, long bizNo) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("taskId", taskId);
            biz.put("bizNo", bizNo);
        } catch (Throwable ignored) {
        }
        return request(USER_TRIGGER_TASK, biz, false);
    }

    /** 收集善意气泡。入参：bubbleIdList 数组。抓包确认 H5 请求不带 jsonUa，needJsonUa=false。 */
    public static String collectGoodwillBubble(JSONArray bubbleIdList) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("bubbleIdList", bubbleIdList == null ? new JSONArray() : bubbleIdList);
        } catch (Throwable ignored) {
        }
        return request(COLLECT_GOODWILL_BUBBLE, biz, false);
    }

    // ==================== 业务方法（入参待补抓包，暂返回 null） ====================

    /** 祈福签到。抓包确认 data[0] 仅含通用字段(jtMixUnique/jtMixAuthCode/jtMixTs)，无业务入参。写操作需 jsonUa。 */
    public static String blessSignIn() {
        return request(BLESS_SIGN_IN, null, true, null, false);
    }

    /** 烧香。抓包确认 data[0] 仅含通用字段，无业务入参。写操作需 jsonUa。 */
    public static String blessBurnIncense() {
        return request(BLESS_BURN_INCENSE, null, true, null, false);
    }

    /**
     * 静心室冥想配置列表（2027-01-01 手动抓包）：data[0] 仅通用字段，无需 jsonUa；
     * 响应 meditationConfigList[].meditationType/optionList[].{meditationId,durationTime}。
     */
    public static String fetchMeditationConfigList() {
        return request(FETCH_MEDITATION_CONFIG_LIST, null, false);
    }

    /**
     * 开始冥想（2027-01-01 手动抓包）：入参 {meditationId}，需 jsonUa；
     * 响应 meditationRecord{initHash,recordId,startTime}。
     */
    public static String startMeditation(String meditationId) {
        if (meditationId == null || meditationId.isEmpty()) {
            return null;
        }
        JSONObject biz = new JSONObject();
        try {
            biz.put("meditationId", meditationId);
        } catch (Throwable ignored) {
        }
        return request(START_MEDITATION, biz, true);
    }

    /**
     * 完成冥想（2027-01-01 手动抓包）：入参 {recordId,trackTime,finalHash}，需 jsonUa；
     * 响应 {"goodwillIncr":10}。finalHash 见 {@link #meditationFinalHash}。
     */
    public static String completedMeditation(String recordId, long trackTime, String finalHash) {
        if (recordId == null || recordId.isEmpty() || finalHash == null || finalHash.isEmpty()) {
            return null;
        }
        JSONObject biz = new JSONObject();
        try {
            biz.put("recordId", recordId);
            biz.put("trackTime", trackTime);
            biz.put("finalHash", finalHash);
        } catch (Throwable ignored) {
        }
        return request(COMPLETED_MEDITATION, biz, true);
    }

    /**
     * 冥想完成校验串 finalHash = sha256(initHash + recordId + trackTime) 小写 hex。
     * 2027-01-01 抓包实测：initHash=f1787c49...，recordId=2701010620613640448，
     * trackTime=1798784288635，拼接后 SHA-256 与抓包 finalHash 242b11e1... 完全一致。
     */
    public static String meditationFinalHash(String initHash, String recordId, long trackTime) {
        String raw = (initHash == null ? "" : initHash) + (recordId == null ? "" : recordId) + trackTime;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable t) {
            Log.i(TAG + " 计算冥想finalHash失败: " + t);
            return "";
        }
    }

    /**
     * 在自己家放生锦鲤。2026-12-29 抓包确认入参：
     * {nftId: 自己池塘 nftId, propId: 背包 ARTIFACT_FISH 道具 assetId, jsonUa}，
     * 不带 interactType/source；成功响应 {"freeFishInfo":{...},"goodwillIncr":20}。
     * propId 必须由 {@link #pageQueryBlessBackpack()} 动态返回，不写死。
     */
    public static String blessFreeFish(String nftId, String propId) {
        if (nftId == null || nftId.isEmpty() || propId == null || propId.isEmpty()) {
            Log.i(TAG + " blessFreeFish 缺少 nftId/propId，跳过请求");
            return null;
        }
        JSONObject biz = new JSONObject();
        try {
            biz.put("nftId", nftId);
            biz.put("propId", propId);
        } catch (Throwable ignored) {
        }
        return request(BLESS_FREE_FISH, biz, true);
    }

    /** 挂祈福签。入参待补抓。 */
    public static String hangBlessStick() {
        // TODO 补抓包 hangBlessStick 入参
        Log.i(TAG + " hangBlessStick 入参未确认，跳过");
        return null;
    }

    /**
     * 给好友家池塘喂鱼。抓包确认入参：
     * {friendUid, nftId(好友池塘 nftId=pondInfo.friendGrowInfo.nftId),
     *  interactType:"COMMON_FEED_FISH", foodType:"SMALL"}，
     * 成功响应 {"bizStatusCode":10000,"goodwillIncr":3,"recordId":...}。
     */
    public static String blessGuestFeedFish(String friendUid, String nftId,
                                            String interactType, String foodType) {
        JSONObject biz = new JSONObject();
        try {
            biz.put("friendUid", friendUid);
            biz.put("nftId", nftId == null ? "" : nftId);
            biz.put("interactType", interactType == null || interactType.isEmpty()
                    ? "COMMON_FEED_FISH" : interactType);
            biz.put("foodType", foodType == null || foodType.isEmpty() ? "SMALL" : foodType);
        } catch (Throwable ignored) {
        }
        return request(BLESS_GUEST_FEED_FISH, biz, true, null, false);
    }

    /**
     * 登录授权：data[0] 无业务入参。需先经 ensureJTUid 静默授权建立上下文，
     * 成功响应返回 userInfo.userId（首次可能 10350 未授权）。
     */
    public static String verifyOauthAndLogin() {
        return request(VERIFY_OAUTH_AND_LOGIN, null, false);
    }

    /**
     * 标记已允许读取支付宝好友列表。2026-12-29 新号抓包确认 data[0] 业务入参：
     * {authScope:"ALIPAY_FRIENDS", bizScene:"ALL_SCENE", switchAction:"TURN_ON"}，
     * 不带 jsonUa/ap-token；成功后 queryCottageOutsideAsync.alipayFriendAuth 由 false 变 true。
     */
    public static String updateUserInfoAuth() {
        JSONObject biz = new JSONObject();
        try {
            biz.put("authScope", "ALIPAY_FRIENDS");
            biz.put("bizScene", "ALL_SCENE");
            biz.put("switchAction", "TURN_ON");
        } catch (Throwable ignored) {
        }
        return request(UPDATE_USER_INFO_AUTH, biz, false);
    }

    /**
     * 新号初始化选 NPC（守护兽）。2026-12-29 新号抓包确认 data[0] 业务入参仅 {npcType}（取值来自
     * queryCottageOutside.newUserBlock.npcConfig），不带 jsonUa/ap-token；
     * 成功后 queryCottageOutside.newUserBlock.hasChooseNpc 由 false 变 true。
     */
    public static String chooseNpcActor(String npcType) {
        if (npcType == null || npcType.isEmpty()) {
            Log.i(TAG + " chooseNpcActor 缺少 npcType，跳过请求");
            return null;
        }
        JSONObject biz = new JSONObject();
        try {
            biz.put("npcType", npcType);
        } catch (Throwable ignored) {
        }
        return request(CHOOSE_NPC_ACTOR, biz, false);
    }
}
