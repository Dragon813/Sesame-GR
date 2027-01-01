package io.github.Dragon813.sesame.model.task.antGame;

import android.content.Context;
import android.os.Build;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import io.github.Dragon813.sesame.hook.AlipayMiniMarkHelper;
import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.hook.AuthCodeHelper;
import io.github.Dragon813.sesame.hook.SimplePageManager;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.MessageUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

/**
 * 小程序游戏的「厂商侧登录 + 行为上报」适配器。
 *
 * <p>游戏中心的 {@code submitUserAction(enterGame)} / {@code submitEvent(GAME_FIRST_FRAME)}
 * 只能向支付宝上报「已进入游戏、已出首帧」，不会产生游戏内进度；服务端校验的
 * {@code action_code}（通关/消除/升级/道具…）必须由厂商服务器接收。
 * 本类按已验证协议的适配器表，对相应 SDK 族补上「登录 → 行为上报」。
 *
 * <p>各厂商协议实现：
 * <ul>
 *     <li>haligame：{@code get_openid.php} 换 {@code open_id} → {@code user_action_submit.php}</li>
 *     <li>dianwanshidai（你是真厉害等 12 款）：{@code user/login} 换 {@code openid} → {@code ZfbSop/behavior}</li>
 *     <li>yyxxgame：无需登录，直接带支付宝 UID 上报，{@code sign=md5(参数串+"undefined")}</li>
 *     <li>nebula737（一步两步）：{@code account/user/detail} 登录 → {@code behavior/report}，
 *         两者都要求 {@code md5(按 key 排序的 urlencode 参数串 + "&" + appKey)}</li>
 *     <li>cpchxapi（全民打螺丝等 4 款）：{@code auth/login-ali} 换 JWT → {@code analytics/ali-report}，
 *         上报头 {@code authorization: Bearer <token>}</li>
 *     <li>hnycgames（我的花园世界）：{@code Channel/login/yxtGame/...} 换 {@code yxtChannelUserId}
 *         → {@code channel/index/yxtMethod/reportaction/...}</li>
 *     <li>dianli100（农场对对碰等 3 款）：{@code farm/openid} 登录 → {@code farm/action/report}，
 *         每次动作都重新取 {@code authCode}</li>
 *     <li>d3games（森林环游记）：{@code api/login} 换 {@code uid+token} →
 *         {@code ali/incrementgameaction/submit}，签名 {@code md5(按 key 排序拼接 k=v（无分隔符，
 *         排除 ver/sign/空值/0 值）+ appKey)}</li>
 *     <li>tomato（时尚百货城）：{@code initDevices} → {@code merge/v3/login/inland/zfbMiniGame}
 *         换 {@code channelUserId} → {@code init/platform/event/push}，签名
 *         {@code md5(全部字段按 key 排序 k=v 用 & 连接 + secret)}</li>
 *     <li>aslk2018/gamesapi2（农场上车车等 33 款）：{@code /v2/game/login} 换 token →
 *         {@code /v2/zfb/taskReport}，与森林乐园每日鸡蛋任务同源，gid 取自静态适配表</li>
 *     <li>raiyantway（占城大师，MiniGameServer 框架）：{@code minigame/login.do} 换 openId →
 *         {@code alipay/reportGameAction}，上报体 ENCODE_DATA 为 XOR+base64 加密</li>
 * </ul>
 *
 * <p>已实现协议的 SDK 族：haligame、dianwanshidai、cpchxapi、yyxxgame、nebula737、hnycgames、
 * dianli100、d3games、flysheeep、tomato、aslk2018、raiyantway、flourish、devourad、microfun、qufang、
 * qmhd87、lumosfun、mmhygame、trueplay、igame58、soulgame、qxygame、yigomob、moyangmoyang、
 * landintheair、maoyumeng、modyoo（动物叠高高）；
 * 族内差异参数（{@code bgid / gcid / oid / appKey}）从 {@link MiniGameTaskTable} 取；
 * d3games 其余游戏的密钥虽有静态表但算法只验证过森林环游记/泡泡龙王国，暂不启用；
 * qmhd87 请求体按 GameTask.js 使用 eData 整包加密，请求头按 {@code Sa/W} 补 accept/lang/plat。
 */
public final class MiniGameVendorReporter {

    /** 游戏任务频道（“玩游戏得/去玩”类任务的回传频道）。 */
    private static final String GAME_TASK_CHANNEL = "zmxyzms_game_task";

    /** 森林乐园频道（青云南/一步两步）。 */
    private static final String FOREST_CHANNEL = "lianyun_senlin_leyuan";

    /** 庄园频道（农场对对碰等 dianli100 游戏）。 */
    private static final String ZHUANGYUAN_CHANNEL = "zhuangyuan";

    /** 农场乐园频道（占城大师等 raiyantway 游戏，actionFinishChannel=nongchangleyuan）。 */
    private static final String FARM_CHANNEL = "nongchangleyuan";

    /** xwz 族频道（守护世界等 Xwz_Sdk 游戏，任务卡 jumpLink 里的 channel）。 */
    private static final String XWZ_CHANNEL = "P2E_GAME_TRAN_CHANNEL";

    /** xwz 族签名密钥（按 keycpruse 版本，取自守护世界包体内置 Init 配置）。 */
    private static final Map<String, String> XWZ_KEYS = new HashMap<>();

    private static final Random RANDOM = new Random();

    private enum Vendor {
        HALIGAME, DIANWANSHIDAI, YYXX, NEBULA, CPCHX, HNYC, DIANLI100, D3GAMES, TOMATO, GAMESAPI2,
        RAYIANTWAY, FLOURISH, DEVOURAD, MICROFUN, QUFANG, QMHD87, LUMOSFUN, MMHYGAME,
        TRUEPLAY, IGAME58, SOULGAME, QXYGAME, BKGAME, TUYOO, YXMNYS, MIHUANGAME, SHRYOU, FLYSHEEP,
        XWZ, MOXIGAME, SHEEP, VIGAME, YIGOMOB, MOYANGMOYANG, LANDINTHEAIR, MAOYUMENG,
        ASKB48, ZUIQIANG, ZYSDK, TGPAX, MANYOU, JYSDK, MSQYJ, AIDALAN, MG, CKPPX, EWAN,
        NEBULAMY, TANWAN, AWSDK, HUANYOU7, ZHANGWAN, MODYOO
    }

    /** d3games 仅在同时具备 appKey 与 gameId 的游戏上启用。 */
    private static boolean d3gamesEnabled(String appId) {
        return !MiniGameTaskTable.param(appId, "appKey").isEmpty()
                && !MiniGameTaskTable.param(appId, "gameId").isEmpty();
    }

    /** 单个游戏的厂商适配信息。 */
    private static final class Meta {
        final String name;
        /** 版本号统一取自静态适配表 */
        final String version;
        final Vendor vendor;
        /** 非 final：以 RPC 任务列表下发的 channel 为准，metaOf 只给族级默认 */
        String channel;
        /** {关键词, actionCode}；关键词为空表示默认项。 */
        final List<String[]> actions;
        final String oid;
        final String gcid;
        final String appKey;
        final String nebulaAppId;
        final String companyId;
        final String channelId;

        Meta(String name, String version, Vendor vendor, String channel, List<String[]> actions,
             String oid, String gcid, String appKey, String nebulaAppId, String companyId, String channelId) {
            this.name = name;
            this.version = version;
            this.vendor = vendor;
            this.channel = channel;
            this.actions = actions;
            this.oid = oid;
            this.gcid = gcid;
            this.appKey = appKey;
            this.nebulaAppId = nebulaAppId;
            this.companyId = companyId;
            this.channelId = channelId;
        }
    }

    /**
     * SDK 族 → 已实现协议的厂商。只有验证过协议的族才会补上报；
     * 其余 SDK 族虽然也在 {@link MiniGameTaskTable} 里，但 {@link #supports} 返回 false。
     */
    private static final Map<String, Vendor> SDK_VENDORS = new HashMap<>();

    /** 标题关键词覆盖表由静态表 {@code alias} 参数提供，见 {@link MiniGameTaskTable#aliases}。 */

    static {
        // dianwanshidai 族：12 款共用 platformv2 协议，仅 bgid 不同
        SDK_VENDORS.put("haligame", Vendor.HALIGAME);
        SDK_VENDORS.put("dianwanshidai", Vendor.DIANWANSHIDAI);
        // yyxxgame 族：2 款共用 fumodasapi 协议，gcid/oid 不同
        SDK_VENDORS.put("yyxxgame", Vendor.YYXX);
        // nebula737 族：gate-nebula 登录 + feiyu 上报
        SDK_VENDORS.put("nebula737", Vendor.NEBULA);
        // cpchxapi 族：4 款共用 auth/login-ali + analytics/ali-report
        SDK_VENDORS.put("cpchxapi", Vendor.CPCHX);
        // hnycgames 族：Channel/login/yxtGame 登录 + reportaction
        SDK_VENDORS.put("hnycgames", Vendor.HNYC);
        // dianli100 族：farm/openid 登录 + farm/action/report，每次动作重新取 authCode
        SDK_VENDORS.put("dianli100", Vendor.DIANLI100);
        // d3games 族：api/login + 行为提交（需同时具备 appKey 与 gameId）
        SDK_VENDORS.put("d3games", Vendor.D3GAMES);
        // flysheeep 族：get_ali_token 换 token/openid → ali_submit_v3
        SDK_VENDORS.put("flysheeep", Vendor.FLYSHEEP);
        // tomato 族：initDevices + zfbMiniGame 登录 + event/push
        SDK_VENDORS.put("tomato", Vendor.TOMATO);
        // aslk2018（gamesapi2 联运平台）：/v2/game/login 换 token → /v2/zfb/taskReport，
        // 与森林乐园每日鸡蛋任务同源，仅启用表里带 gid 的游戏
        SDK_VENDORS.put("aslk2018", Vendor.GAMESAPI2);
        // raiyantway 族（MiniGameServer 框架）：login.do 换 openId → reportGameAction（ENCODE_DATA 加密）
        SDK_VENDORS.put("raiyantway", Vendor.RAYIANTWAY);
        // xwz 族（守护世界 wanzhushipin，Xwz_Sdk 框架）：AlipayAccount 换 openid →
        // Login 换 uid → AliCall/AlipayIncrementSubmit 直报；密钥取自包体内置 Init 配置
        SDK_VENDORS.put("xwz", Vendor.XWZ);
        // flourish（斗破苍穹）：QuickGame/login 换 token → callMethod(incrementGameAction)
        SDK_VENDORS.put("flourish", Vendor.FLOURISH);
        // devourad：alipay/gameLogin → gameReport（MD5 直拼签名）
        SDK_VENDORS.put("devourad", Vendor.DEVOURAD);
        // microfun（浪漫餐厅）：getDeviceInfo → uploadActionNew（无签名）
        SDK_VENDORS.put("microfun", Vendor.MICROFUN);
        // qufang（农场纸牌塔等）：account/login → increment/basic（v3_ + SHA1）
        SDK_VENDORS.put("qufang", Vendor.QUFANG);
        // qmhd87（四季物语）：openid → login → report（eData 整包加密）
        SDK_VENDORS.put("qmhd87", Vendor.QMHD87);
        // mmhygame（这关我很行等）：login 换 openid → api/reqZfbGameEvent
        SDK_VENDORS.put("mmhygame", Vendor.MMHYGAME);
        // trueplay（无尽探险队）：biu-ccb → mGame/login → userAction
        SDK_VENDORS.put("trueplay", Vendor.TRUEPLAY);
        // igame58（货柜消消消等 7 款）：getOpenId → ali/action/submit
        SDK_VENDORS.put("igame58", Vendor.IGAME58);
        SDK_VENDORS.put("aaIgame58", Vendor.IGAME58);
        // soulgame（超元火柴人）：ThreeLogin → alipay_qg_report_game_action
        SDK_VENDORS.put("soulgame", Vendor.SOULGAME);
        // qxygame（疯狂旋转模拟器/萌萌闯关达人）：/<gameId>GetUserId.php → /<gameId>UpTask.php
        SDK_VENDORS.put("qxygame", Vendor.QXYGAME);
        // lumosfun/gusspro（弓箭手对决）：MiniGameServer 登录 → event/submit
        SDK_VENDORS.put("lumosfun", Vendor.LUMOSFUN);
        // bkxgame（拳皇98）：厂商 SDK 自带 alipay/login + data_report，但不对接平台阶梯；
        // 仅为 supports() 放行，不实现协议，completeByLink 走完组件链路后平台靠前端自动完成
        SDK_VENDORS.put("bkxgame", Vendor.BKGAME);
        // tuyoo（三国冰河时代/次神：光之觉醒）：只有游戏自身 biLog，无平台行为上报接口，
        // 仅做厂商登录（LoginBySnsIdNoVerify），不提交任何行为
        SDK_VENDORS.put("tuyoo", Vendor.TUYOO);
        // yxmys（英雄没有闪）：gzyxnetwork SDK，仅做 quickAppEnter 登录，无通关上报接口
        SDK_VENDORS.put("yxmys", Vendor.YXMNYS);
        // mihuangame（赵云与阿斗）：user/login 取 authentication → alipay/submit 上报 action_code
        SDK_VENDORS.put("mihuangame", Vendor.MIHUANGAME);
        // shryou（城主别慌）：登录链为 SDK 私有加密无法构造，uid 从游戏自身流量学习，
        // 再用明文接口 docking/lewan/aliReport 补报 action_code
        SDK_VENDORS.put("shryou", Vendor.SHRYOU);
        // beautifulgarden / moxigame（农场萌小院）：pay.moxigame.cn/auth/login →
        // partition-*/api/role/login 换 token + ZONE_SERVER.url → /api/api/redirectAlipay 明文上报
        SDK_VENDORS.put("beautifulgarden", Vendor.MOXIGAME);
        // sheep / easygame2021（羊了个羊农场版）：login_ali_farm 换 JWT token →
        // ali_farm/upload_count?b=1215&t=<token> 提交 protobuf Base64(field1=count, field2=channel)
        SDK_VENDORS.put("sheep", Vendor.SHEEP);
        // vigame / dnsdk v6.0.5（工匠小能手）：POST p.vigame.cn/ali/code/v1/one（value=Base64(MD5加盐签名JSON)）换 openid →
        // POST x.vigame.cn/v2/postLittleGameData（GZIP(JSON引号包裹Base64(AES-128-CBC(事件JSON)))）上报 type="zfb" 动作码
        SDK_VENDORS.put("vigame", Vendor.VIGAME);
        // yigomob（消消小能手）：aliLogin 表单换 open_id → event 表单上报 incrementgameaction
        SDK_VENDORS.put("yigomob", Vendor.YIGOMOB);
        // moyangmoyang（森林改造计划）：无登录接口，直接以支付宝 UID 作为 open_id 表单上报
        SDK_VENDORS.put("moyangmoyang", Vendor.MOYANGMOYANG);
        // landintheair（疯狂爱消除）：openid/zfb 换 openId → alipay/gameaction 上报
        SDK_VENDORS.put("landintheair", Vendor.LANDINTHEAIR);
        // maoyumeng（密室出逃）：getIdKey 换 open_id → incrementGameAction，请求头 timestamp+sign
        SDK_VENDORS.put("maoyumeng", Vendor.MAOYUMENG);
        // 以下族按 Lovesky 适配补充
        SDK_VENDORS.put("zhangwan", Vendor.ZHANGWAN);
        SDK_VENDORS.put("tanwan", Vendor.TANWAN);
        SDK_VENDORS.put("awsdk", Vendor.AWSDK);
        SDK_VENDORS.put("huanyou7", Vendor.HUANYOU7);
        // modyoo（动物叠高高）：game/user/login 换 openId → game/user/report 上报 actionCode
        SDK_VENDORS.put("modyoo", Vendor.MODYOO);
        SDK_VENDORS.put("askb48", Vendor.ASKB48);
        SDK_VENDORS.put("nebulamy", Vendor.NEBULAMY);
        SDK_VENDORS.put("ewan", Vendor.EWAN);
        SDK_VENDORS.put("ckppx", Vendor.CKPPX);
        SDK_VENDORS.put("msqyj", Vendor.MSQYJ);
        SDK_VENDORS.put("aidalan", Vendor.AIDALAN);
        SDK_VENDORS.put("mg", Vendor.MG);
        SDK_VENDORS.put("manyou", Vendor.MANYOU);
        SDK_VENDORS.put("manyoukeji2024", Vendor.MANYOU);
        SDK_VENDORS.put("zysdk", Vendor.ZYSDK);
        SDK_VENDORS.put("vip888888", Vendor.ZYSDK);
        SDK_VENDORS.put("tgpax", Vendor.TGPAX);
        SDK_VENDORS.put("zuiqiang", Vendor.ZUIQIANG);
        SDK_VENDORS.put("zuiqiangyingyu", Vendor.ZUIQIANG);
        SDK_VENDORS.put("jysdk", Vendor.JYSDK);
        SDK_VENDORS.put("moxigame", Vendor.MOXIGAME);
        SDK_VENDORS.put("oneMoxigame", Vendor.MOXIGAME);

        XWZ_KEYS.put("1.0.2", "5h3DAKBgNVBAoMA3huMREwDwYDVQQIDAhaf");
        XWZ_KEYS.put("1.0.7", "hh44aZm5vRC8gcbF78qcHxdQbzxSW/CFj0e");
    }

    private MiniGameVendorReporter() {
    }

    /** 是否为已知可补厂商上报的游戏（所属 SDK 族有协议实现）。 */
    public static boolean supports(String appId) {
        Vendor vendor = SDK_VENDORS.get(MiniGameTaskTable.sdk(appId));
        if (vendor == null) {
            return false;
        }
        if (vendor == Vendor.D3GAMES) {
            return d3gamesEnabled(appId);
        }
        // gamesapi2 的 gid 无法从 action 前缀推导，仅启用表里带 gid 的游戏
        if (vendor == Vendor.GAMESAPI2) {
            return !MiniGameTaskTable.param(appId, "gid").isEmpty();
        }
        // mmhygame 每款游戏独立域名，缺 URL 时不启用
        if (vendor == Vendor.MMHYGAME) {
            return !MiniGameTaskTable.param(appId, "loginUrl").isEmpty()
                    && !MiniGameTaskTable.param(appId, "submitUrl").isEmpty();
        }
        // trueplay 需要 siteKey 才能生成 sign，缺参数时保持关闭
        if (vendor == Vendor.TRUEPLAY) {
            return !MiniGameTaskTable.param(appId, "siteKey").isEmpty()
                    && !MiniGameTaskTable.param(appId, "site").isEmpty();
        }
        if (vendor == Vendor.IGAME58 || vendor == Vendor.SOULGAME) {
            return !MiniGameTaskTable.param(appId, "loginUrl").isEmpty()
                    && !MiniGameTaskTable.param(appId, "submitUrl").isEmpty();
        }
        if (vendor == Vendor.QXYGAME) {
            return !MiniGameTaskTable.param(appId, "gameId").isEmpty()
                    && !MiniGameTaskTable.param(appId, "loginUrl").isEmpty()
                    && !MiniGameTaskTable.param(appId, "submitUrl").isEmpty();
        }
        // mihuangame 各游戏上报路径不同，仅启用表里带 channelAppId 的游戏
        if (vendor == Vendor.MIHUANGAME) {
            return !MiniGameTaskTable.param(appId, "channelAppId").isEmpty()
                    && !MiniGameTaskTable.param(appId, "loginUrl").isEmpty()
                    && !MiniGameTaskTable.param(appId, "submitUrl").isEmpty();
        }
        if (vendor == Vendor.MOXIGAME) {
            if (!MiniGameTaskTable.param(appId, "loginUrl").isEmpty()
                    && !MiniGameTaskTable.param(appId, "submitUrl").isEmpty()) {
                return true;
            }
            return !MiniGameTaskTable.param(appId, "roleBase").isEmpty()
                    || !MiniGameTaskTable.param(appId, "actionBase").isEmpty()
                    || !MiniGameTaskTable.param(appId, "directAuth").isEmpty();
        }
        if (vendor == Vendor.SHEEP) {
            return !MiniGameTaskTable.param(appId, "loginUrl").isEmpty()
                    && !MiniGameTaskTable.param(appId, "submitUrl").isEmpty();
        }
        // Lovesky 补充族：各自必需参数缺失时不启用
        if (vendor == Vendor.MSQYJ) {
            return !MiniGameTaskTable.param(appId, "gameid").isEmpty()
                    && !MiniGameTaskTable.param(appId, "appkey").isEmpty();
        }
        if (vendor == Vendor.ASKB48) {
            return !MiniGameTaskTable.param(appId, "gameId").isEmpty();
        }
        if (vendor == Vendor.NEBULAMY) {
            return !MiniGameTaskTable.param(appId, "nbAppKey").isEmpty()
                    && !MiniGameTaskTable.param(appId, "nebulaAppId").isEmpty();
        }
        if (vendor == Vendor.MANYOU) {
            return !MiniGameTaskTable.param(appId, "secretKey").isEmpty();
        }
        // yigomob 各游戏 appKey 不同，缺参数时不启用
        if (vendor == Vendor.YIGOMOB) {
            return !MiniGameTaskTable.param(appId, "appKey").isEmpty();
        }
        // maoyumeng 签名密钥来自表 param，缺参数时不启用
        if (vendor == Vendor.MAOYUMENG) {
            return !MiniGameTaskTable.param(appId, "signPrefix").isEmpty()
                    && !MiniGameTaskTable.param(appId, "signKey").isEmpty();
        }
        return true;
    }

    /** 该游戏登记的 SDK 族名（日志用：说明无适配原因）。 */
    public static String sdkName(String appId) {
        return MiniGameTaskTable.sdk(appId);
    }

    /** 该游戏适配的厂商枚举名（日志用，未适配返回空串）。 */
    public static String vendorName(String appId) {
        Vendor vendor = SDK_VENDORS.get(MiniGameTaskTable.sdk(appId));
        return vendor == null ? "" : vendor.name();
    }

    /** 从静态适配表 + 手工补充构建游戏适配信息；未支持返回 null。 */
    private static Meta metaOf(String appId) {
        MiniGameTaskTable.Game game = MiniGameTaskTable.get(appId);
        if (game == null) {
            return null;
        }
        Vendor vendor = SDK_VENDORS.get(game.sdk);
        if (vendor == null) {
            return null;
        }
        if (vendor == Vendor.D3GAMES && !d3gamesEnabled(appId)) {
            return null;
        }
        if (vendor == Vendor.GAMESAPI2 && MiniGameTaskTable.param(appId, "gid").isEmpty()) {
            return null;
        }
        if (vendor == Vendor.MIHUANGAME && MiniGameTaskTable.param(appId, "channelAppId").isEmpty()) {
            return null;
        }
        String channel;
        switch (vendor) {
            case YYXX:
            case NEBULA:
            case CPCHX:
            case HNYC:
            case D3GAMES:
            case TOMATO:
            case FLOURISH:
            case QUFANG:
            case LUMOSFUN:
                channel = FOREST_CHANNEL;
                break;
            case DIANLI100:
            case DEVOURAD:
            case QMHD87:
                channel = ZHUANGYUAN_CHANNEL;
                break;
            case RAYIANTWAY:
            case MICROFUN:
                channel = FARM_CHANNEL;
                break;
            case XWZ:
                channel = XWZ_CHANNEL;
                break;
            case ZHANGWAN:
            case AWSDK:
            case HUANYOU7:
            case MG:
            case AIDALAN:
            case TANWAN:
            case MODYOO:
                channel = FOREST_CHANNEL;
                break;
            case NEBULAMY:
                channel = ZHUANGYUAN_CHANNEL;
                break;
            case EWAN:
            case CKPPX:
                channel = FARM_CHANNEL;
                break;
            case ASKB48:
                channel = "xlyy_WJCNJT";
                break;
            default:
                channel = GAME_TASK_CHANNEL;
                break;
        }
        // dianwanshidai 用 bgid 标识游戏组，nebula 用 company_id，两者语义同一位
        String groupId = MiniGameTaskTable.param(appId, "bgid");
        if (groupId.isEmpty()) {
            groupId = MiniGameTaskTable.param(appId, "companyId");
        }
        return new Meta(game.name, game.version, vendor, channel, MiniGameTaskTable.aliases(appId),
                MiniGameTaskTable.param(appId, "oid"),
                MiniGameTaskTable.param(appId, "gcid"),
                firstParam(appId, "nbAppKey", "appKey", "secret"),
                MiniGameTaskTable.param(appId, "nebulaAppId"),
                groupId,
                MiniGameTaskTable.param(appId, "channelId"));
    }

    /** 按顺序取第一个非空的厂商参数（不同厂商的密钥字段名不同）。 */
    private static String firstParam(String appId, String... keys) {
        for (String key : keys) {
            String value = MiniGameTaskTable.param(appId, key);
            if (!value.isEmpty()) {
                return value;
            }
        }
        return "";
    }

    /**
     * 该游戏的版本号（用作 referer / alipayMiniMark / 事件里的 GAME_VERSION）。
     * 统一取静态适配表。
     */
    public static String appVersion(String appId) {
        return MiniGameTaskTable.version(appId);
    }

    /** 静态表登录/提交 URL（多步以分号分隔）；缺失时回退适配器默认值。 */
    private static String tableUrl(String appId, String phase, int step, String fallback) {
        String raw = MiniGameTaskTable.param(appId, phase + "Url");
        if (raw.isEmpty()) {
            return fallback;
        }
        String[] parts = raw.split(";");
        return step < parts.length && !parts[step].isEmpty() ? parts[step] : fallback;
    }

    private static final String[][] LEARN_ENDPOINTS = {
            // {族名, 登录URL模板, 上报URL模板}；{appId} 会被替换
            {"haligame", "https://{appId}.hybrid.alipay-eco.com/get_openid.php", ""},
            {"dianwanshidai", "https://platformv2.dianwanshidai.com/user/login", "https://platformv2.dianwanshidai.com/ZfbSop/behavior"},
            {"yyxxgame", "", "https://fumodasapi.yyxxgame.com/alipay/alipay_game_report"},
            {"nebula737", "https://gate-nebula737.com/account/user/detail", "https://feiyu.nebula737.com/behavior/report"},
            {"cpchxapi", "https://api.cpchxapi.com/auth/login-ali", "https://api.cpchxapi.com/analytics/ali-report"},
            {"hnycgames", "https://h5sdk.hnycgames.cn/Channel/login/yxtGame/{name}/yxtChannel/myxyx/yxtSubChannel/myxyx", ""},
            {"dianli100", "https://farm.dianli100.com/farm/openid", "https://farm.dianli100.com/farm/action/report"},
            {"d3games", "https://api.d3games.com/api/login", "https://api.d3games.com/ali/incrementgameaction/submit"},
            {"tomato", "https://merge-game.37.com.cn/init/v2/sdk/initDevices", "https://merge-game.37.com.cn/merge/v3/login/inland/zfbMiniGame"},
            {"gamesapi2", "https://gamesapi2.aslk2018.com/v2/game/login", "https://gamesapi2.aslk2018.com/v2/zfb/taskReport"},
            {"raiyantway", "https://cbqta.rayiantway.com:8525/MiniGameServer/minigame/login.do", "https://cbqta.rayiantway.com:8525/MiniGameServer/alipay/reportGameAction"},
    };

    private static void learnMode(String appId, String title, String channel, String action) {
        try {
            String authCode = AuthCodeHelper.getAuthCode(appId);
            if (authCode == null || authCode.isEmpty()) {
                Log.i("游戏任务🔍学习模式[" + title + "]#取不到授权码，跳过探测");
                return;
            }
            // 版本号统一取静态适配表
            String version = MiniGameTaskTable.version(appId);
            // 学习模式没有 Meta，直接拼 headers（与 baseHeaders 同结构）
            Map<String, String> headers = new LinkedHashMap<>();
            String minimark = AlipayMiniMarkHelper.getAlipayMiniMark(appId, version);
            headers.put("alipayminimark", minimark);
            headers.put("x-release-type", "ONLINE");
            headers.put("referer", "https://" + appId + ".hybrid.alipay-eco.com/" + appId + "/"
                    + version + "/index.html");
            headers.put("user-agent", dynamicUa());
            Log.i("游戏任务🔍学习模式[" + title + "]#appId=" + appId + "，version=" + version
                    + "，channel=" + channel + "，action=" + action + "，开始探测已知族端点");
            for (String[] endpoint : LEARN_ENDPOINTS) {
                String vendor = endpoint[0];
                String loginUrl = endpoint[1].replace("{appId}", appId).replace("{name}", title);
                String reportUrl = endpoint[2].replace("{appId}", appId).replace("{name}", title);
                if (!loginUrl.isEmpty()) {
                    probe(vendor, loginUrl, authCode, headers);
                }
                if (!reportUrl.isEmpty()) {
                    probe(vendor, reportUrl, authCode, headers);
                }
            }
            // GameTask.js 静态表已知的登录/提交 URL，覆盖未收录的厂商
            for (String phase : new String[]{"login", "submit"}) {
                String urls = MiniGameTaskTable.param(appId, phase + "Url");
                if (urls.isEmpty()) {
                    continue;
                }
                int step = 0;
                for (String url : urls.split(";")) {
                    if (!url.isEmpty()) {
                        probe("table-" + phase + step, url, authCode, headers);
                    }
                    step++;
                }
            }
        } catch (Throwable t) {
            Log.i("游戏任务🔍学习模式异常[" + title + "]: " + t);
        }
    }

    /** 单端点探测：GET 带 authCode 参数，把 URL/响应码/响应体截断打到 debug。 */
    private static void probe(String vendor, String url, String authCode, Map<String, String> headers) {
        try {
            String sep = url.contains("?") ? "&" : "?";
            String probeUrl = url + sep + "authCode=" + authCode;
            Log.i("游戏任务🔍探测[" + vendor + "] GET " + probeUrl);
            HttpURLConnection conn = (HttpURLConnection) new URL(probeUrl).openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestMethod("GET");
            for (Map.Entry<String, String> e : headers.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
            int code = conn.getResponseCode();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    code >= 400 ? conn.getErrorStream() : conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null && sb.length() < 500) {
                    sb.append(line);
                }
            }
            conn.disconnect();
            String body = sb.length() > 500 ? sb.substring(0, 500) + "..." : sb.toString();
            Log.i("游戏任务🔍探测[" + vendor + "] HTTP " + code + "，响应=" + body);
        } catch (Throwable t) {
            Log.i("游戏任务🔍探测[" + vendor + "]失败: " + t.getMessage());
        }
    }

    /**
     * 按任务标题+描述解析所有匹配的动作码（去重保序）。
     * 显式关键词与静态表标签可同时命中多个动作，全部返回，避免只报一项导致遗漏；
     * 只有都没有命中时才走默认项 → 动作语义兜底 → 单一动作兜底。
     */
    public static List<String> resolveActions(String appId, String text) {
        List<String> codes = matchActions(appId, text);
        Meta meta = metaOf(appId);
        if (meta == null) {
            return codes;
        }
        if (!codes.isEmpty()) {
            return codes;
        }
        String content = text == null ? "" : text;
        String extraDefault = "";
        if (meta.actions != null) {
            for (String[] action : meta.actions) {
                if (action[0].isEmpty() && extraDefault.isEmpty()) {
                    extraDefault = action[1];
                }
            }
        }
        if (!extraDefault.isEmpty()) {
            addAction(codes, extraDefault);
            return codes;
        }
        String byBehavior = matchByBehavior(appId, content);
        if (!byBehavior.isEmpty()) {
            addAction(codes, byBehavior);
            return codes;
        }
        // 只有唯一动作可以安全兜底；多动作无法确认时宁可跳过，也不能错报首项。
        List<MiniGameTaskTable.Action> tableActions = MiniGameTaskTable.actions(appId);
        if (tableActions.size() == 1) {
            addAction(codes, tableActions.get(0).code);
        }
        return codes;
    }

    /**
     * 兼容旧调用方（返回单个动作码）：取 resolveActions 的首个元素，无匹配返回空串。
     * 供 gr_shouhu 移植代码（GoldenBean/SesameAlchemy）直接复用，避免逐处改签名。
     */
    public static String resolveAction(String appId, String text) {
        List<String> actions = resolveActions(appId, text);
        return actions.isEmpty() ? "" : actions.get(0);
    }

    /**
     * 仅按关键词解析动作码（显式关键词 + 静态表中文动作名），命中不了就返回空列表，
     * 不做默认项/动作语义兜底。用于区分「描述里明确写了游戏内行为」与「只能拿标题猜」。
     */
    public static List<String> matchActions(String appId, String text) {
        List<String> codes = new ArrayList<>();
        Meta meta = metaOf(appId);
        if (meta == null) {
            return codes;
        }
        String content = text == null ? "" : text;
        if (meta.actions != null) {
            for (String[] action : meta.actions) {
                if (!action[0].isEmpty() && content.contains(action[0])) {
                    addAction(codes, action[1]);
                }
            }
        }
        for (MiniGameTaskTable.Action action : MiniGameTaskTable.actions(appId)) {
            if (action.matches(content)) {
                addAction(codes, action.code);
            }
        }
        return codes;
    }

    private static void addAction(List<String> codes, String code) {
        if (code != null && !code.isEmpty() && !codes.contains(code)) {
            codes.add(code);
        }
    }

    /**
     * 登录厂商服务器并上报行为；action 优先用阶梯任务下发的动作码，times 为还需上报次数
     * （阶梯进度差，一次上报推进 1 个进度）。
     */
    public static boolean report(String appId, String title, String channel, String action, int times,
                                 String listTitle) {
        Meta meta = metaOf(appId);
        if (meta == null) {
            // 未适配游戏进入学习模式：探活已知族端点，日志用于补充适配
            learnMode(appId, title, channel, action);
            return false;
        }
        if (channel != null && !channel.isEmpty()) {
            meta.channel = channel;
        }
        // 版本号统一取静态适配表（baseHeaders 里的 referer / alipayMiniMark 都用它）
        if (action == null || action.isEmpty()) {
            action = pickAction(meta, appId, title);
        }
        if (action.isEmpty()) {
            Log.i("游戏任务💥厂商上报[" + meta.name + "] 跳过：任务标题无法确定动作码，title=" + title);
            return false;
        }
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#vendor=" + meta.vendor
                + "，channel=" + meta.channel + "，action=" + action + "，times=" + times
                + "（登录与上报的完整链接/请求体/响应见下方 厂商请求/厂商响应）");
        try {
            // 先取授权码（可能顺带初始化 appId 上下文），再在 baseHeaders 里现取 minimark
            String authCode = AuthCodeHelper.getAuthCode(appId);
            // shryou 的登录链是 SDK 私有加密，拿不到 authCode 也能按学习到的 uid 上报
            if ((authCode == null || authCode.isEmpty()) && meta.vendor != Vendor.SHRYOU) {
                Log.i("游戏任务⏭️[" + meta.name + "]#取不到授权码，跳过厂商上报");
                return false;
            }
            Map<String, String> headers = baseHeaders(meta, appId);
            // 厂商一次上报就推进 1 个阶梯进度；动作码里的 every_N 表示这 1 个进度等价于 N 次游戏行为
            // （如 qyj_game_pass_level_every_3：1 次上报=3 关），因此提交次数就是进度差，不能再乘 N。
            int every = MiniGameTaskTable.everyOf(appId, action);
            int n = Math.max(1, times);
            // 仅有登录、没有行为上报接口的 SDK 族：只登录一次，不进入 times 循环
            if (meta.vendor == Vendor.TUYOO || meta.vendor == Vendor.YXMNYS) {
                return meta.vendor == Vendor.TUYOO
                        ? loginTuyoo(meta, appId, authCode, headers)
                        : loginYxmys(meta, appId, authCode, headers);
            }
            // moxigame/beautifulgarden：authCode 在 auth/login 一次性消费，需一次登录换取 roleToken 后循环递增 reqIdx 上报
            if (meta.vendor == Vendor.MOXIGAME) {
                Log.i("游戏任务💥厂商上报[" + meta.name + "]任务列表["
                        + MessageUtil.getTaskListName(listTitle) + "]，厂商=" + meta.vendor + "，次数=" + n
                        + (every > 1 ? "（每次上报=" + every + "次游戏行为）" : "") + "，开始登录并提交");
                return reportMoxigameBatch(meta, appId, action, authCode, headers, n, listTitle);
            }
            // mmhygame（合不过我吧/简直是天才）：authCode 在 /login 一次性消费，需一次登录换 JWT token，
            // 随后携带 Authorization: Bearer + mmhyLink(nonce/timestamp/x-signature) 循环上报 n 次
            if (meta.vendor == Vendor.MMHYGAME) {
                Log.i("游戏任务💥厂商上报[" + meta.name + "]任务列表["
                        + MessageUtil.getTaskListName(listTitle) + "]，厂商=" + meta.vendor + "，次数=" + n
                        + (every > 1 ? "（每次上报=" + every + "次游戏行为）" : "") + "，开始登录并提交");
                return reportMmhygameBatch(meta, appId, action, authCode, headers, n, listTitle);
            }
            // sheep/easygame2021（羊了个羊农场版）：login_ali_farm 一次性消费 authCode 换 JWT token，
            // 再循环 n 次向 ali_farm/upload_count 提交 protobuf Base64(count, channel)
            if (meta.vendor == Vendor.SHEEP) {
                Log.i("游戏任务💥厂商上报[" + meta.name + "]任务列表["
                        + MessageUtil.getTaskListName(listTitle) + "]，厂商=" + meta.vendor + "，次数=" + n
                        + (every > 1 ? "（每次上报=" + every + "次游戏行为）" : "") + "，开始登录并提交");
                return reportSheepBatch(meta, appId, action, authCode, headers, n, Math.max(1, every), listTitle);
            }
            // igame58 / aaIgame58（闯关挪挪车/货柜消消消/点点消不停/消消来解压等）：
            // GET getOpenId 一次性消费 authCode 换 open_id → GET /mini/login/login 换服务端 uuid →
            // 循环 n 次 POST /mini/three/ali/action/submit
            if (meta.vendor == Vendor.IGAME58) {
                Log.i("游戏任务💥厂商上报[" + meta.name + "]任务列表["
                        + MessageUtil.getTaskListName(listTitle) + "]，厂商=" + meta.vendor + "，次数=" + n
                        + (every > 1 ? "（每次上报=" + every + "次游戏行为）" : "") + "，开始登录并提交");
                return reportIgame58Batch(meta, appId, action, authCode, headers, n, listTitle);
            }
            // hnycgames（我的花园世界）：Channel/login 一次性消费 authCode 换 yxtChannelUserId，
            // 随后复用同一 yxtChannelUserId 循环 n 次上报 reportaction，避免多步任务重复消费 authCode 失败
            if (meta.vendor == Vendor.HNYC) {
                Log.i("游戏任务💥厂商上报[" + meta.name + "]任务列表["
                        + MessageUtil.getTaskListName(listTitle) + "]，厂商=" + meta.vendor + "，次数=" + n
                        + (every > 1 ? "（每次上报=" + every + "次游戏行为）" : "") + "，开始登录并提交");
                return reportHnycBatch(meta, appId, action, authCode, headers, n, listTitle);
            }
            // d3games（泡泡龙王国/森林环游记等）：login 一次性换 uid/token/openid，
            // 随后复用 token 循环 n 次提交 ali/incrementgameaction/submit
            if (meta.vendor == Vendor.D3GAMES) {
                Log.i("游戏任务💥厂商上报[" + meta.name + "]任务列表["
                        + MessageUtil.getTaskListName(listTitle) + "]，厂商=" + meta.vendor + "，次数=" + n
                        + (every > 1 ? "（每次上报=" + every + "次游戏行为）" : "") + "，开始登录并提交");
                return reportD3gamesBatch(meta, appId, action, authCode, headers, n, listTitle);
            }
            // vigame / dnsdk v6.0.5（工匠小能手）：
            // POST p.vigame.cn/ali/code/v1/one 一次性消费 authCode 换 openid →
            // 循环 n 次 POST x.vigame.cn/v2/postLittleGameData 上报 type="zfb" 动作码
            if (meta.vendor == Vendor.VIGAME) {
                Log.i("游戏任务💥厂商上报[" + meta.name + "]任务列表["
                        + MessageUtil.getTaskListName(listTitle) + "]，厂商=" + meta.vendor + "，次数=" + n
                        + (every > 1 ? "（每次上报=" + every + "次游戏行为）" : "") + "，开始登录并提交");
                return reportVigameBatch(meta, appId, action, authCode, headers, n, listTitle);
            }
            // zhangwan（奇幻果园）：登录 → 农场流水线（种花/浇水/收获/居民订单循环），一次调用完成一轮
            if (meta.vendor == Vendor.ZHANGWAN) {
                Log.i("游戏任务💥厂商上报[" + meta.name + "]任务列表["
                        + MessageUtil.getTaskListName(listTitle) + "]，厂商=" + meta.vendor + "，次数=" + n
                        + "，开始登录并提交");
                return reportZhw(meta, appId, action, authCode, headers);
            }
            // modyoo（动物叠高高）：game/user/login 一次性消费 authCode 换 openId，
            // 随后复用 openId 循环 n 次调用 game/user/report（成功返回空响应体）
            if (meta.vendor == Vendor.MODYOO) {
                Log.i("游戏任务💥厂商上报[" + meta.name + "]任务列表["
                        + MessageUtil.getTaskListName(listTitle) + "]，厂商=" + meta.vendor + "，次数=" + n
                        + (every > 1 ? "（每次上报=" + every + "次游戏行为）" : "") + "，开始登录并提交");
                return reportModyooBatch(meta, appId, action, authCode, headers, n, listTitle);
            }
            Log.i("游戏任务💥厂商上报[" + meta.name + "]任务列表["
                    + MessageUtil.getTaskListName(listTitle) + "]，厂商=" + meta.vendor + "，次数=" + n
                    + (every > 1 ? "（每次上报=" + every + "次游戏行为）" : "") + "，开始登录并提交");
            boolean ok = false;
            for (int i = 0; i < n; i++) {
                if (n > 1) {
                }
                boolean once;
                switch (meta.vendor) {
                    case HALIGAME:
                        once = reportHaligame(meta, appId, action, authCode, headers);
                        break;
                    case DIANWANSHIDAI:
                        once = reportDianwanshidai(meta, appId, action, authCode, headers);
                        break;
                    case YYXX:
                        once = reportYyxx(meta, appId, action, headers);
                        break;
                    case NEBULA:
                        once = reportNebula(meta, appId, action, authCode, headers);
                        break;
                    case CPCHX:
                        once = reportCpchx(meta, appId, action, authCode, headers);
                        break;
                    case HNYC:
                        once = reportHnyc(meta, appId, action, authCode, headers);
                        break;
                    case DIANLI100:
                        once = reportDianli100(meta, appId, action, authCode, headers);
                        break;
                    case D3GAMES:
                        once = reportD3games(meta, appId, action, authCode, headers);
                        break;
                    case FLYSHEEP:
                        once = reportFlysheep(meta, appId, action, authCode, headers);
                        break;
                    case GAMESAPI2:
                        once = reportGamesapi2(meta, appId, action, authCode, headers);
                        break;
                    case TOMATO:
                        once = reportTomato(meta, appId, action, authCode, headers);
                        break;
                    case RAYIANTWAY:
                        once = reportRaiyantway(meta, appId, action, authCode, headers);
                        break;
                    case FLOURISH:
                        once = reportFlourish(meta, appId, action, authCode, headers);
                        break;
                    case DEVOURAD:
                        once = reportDevourad(meta, appId, action, authCode, headers);
                        break;
                    case MICROFUN:
                        once = reportMicrofun(meta, appId, action, authCode, headers);
                        break;
                    case QUFANG:
                        once = reportQufang(meta, appId, action, authCode, headers);
                        break;
                    case QMHD87:
                        once = reportQmhd87(meta, appId, action, authCode, headers);
                        break;
                    case LUMOSFUN:
                        once = reportLumosfun(meta, appId, action, authCode, headers);
                        break;
                    case MMHYGAME:
                        once = reportMmhygame(meta, appId, action, authCode, headers);
                        break;
                    case TRUEPLAY:
                        once = reportTrueplay(meta, appId, action, authCode, headers);
                        break;
                    case IGAME58:
                        once = reportIgame58(meta, appId, action, authCode, headers);
                        break;
                    case SOULGAME:
                        once = reportSoulgame(meta, appId, action, authCode, headers);
                        break;
                    case QXYGAME:
                        once = reportQxygame(meta, appId, action, authCode, headers);
                        break;
                    case MIHUANGAME:
                        once = reportMihuangame(meta, appId, action, authCode, headers);
                        break;
                    case SHRYOU:
                        once = reportShryou(meta, appId, action, headers);
                        break;
                    case XWZ:
                        once = reportXwz(meta, appId, action, authCode);
                        break;
                    case YIGOMOB:
                        once = reportYigomob(meta, appId, action, authCode, headers);
                        break;
                    case MOYANGMOYANG:
                        once = reportMoyangmoyang(meta, appId, action, authCode, headers);
                        break;
                    case LANDINTHEAIR:
                        once = reportLandintheair(meta, appId, action, authCode, headers);
                        break;
                    case MAOYUMENG:
                        once = reportMaoyumeng(meta, appId, action, authCode, headers);
                        break;
                    case ASKB48:
                        once = reportAskb48(meta, appId, action, authCode);
                        break;
                    case ZUIQIANG:
                        once = reportZuiqiang(meta, appId, action, authCode, headers);
                        break;
                    case ZYSDK:
                        once = reportZysdk(meta, appId, action, authCode, headers);
                        break;
                    case TGPAX:
                        once = reportTgpax(meta, appId, action, authCode, headers);
                        break;
                    case MANYOU:
                        once = reportManyou(meta, appId, action, authCode);
                        break;
                    case JYSDK:
                        once = reportJysdk(meta, appId, action, authCode, headers);
                        break;
                    case MSQYJ:
                        once = reportMsqyj(meta, appId, action, authCode);
                        break;
                    case AIDALAN:
                        once = reportAidalan(meta, appId, action, authCode);
                        break;
                    case MG:
                        once = reportMg(meta, appId, action, authCode);
                        break;
                    case CKPPX:
                        once = reportCkppx(meta, action, authCode);
                        break;
                    case EWAN:
                        once = reportEwan(meta, appId, action, authCode);
                        break;
                    case NEBULAMY:
                        once = reportNebulaMy(meta, appId, action, authCode);
                        break;
                    case TANWAN:
                        once = reportTanwan(meta, appId, action, authCode, headers);
                        break;
                    case AWSDK:
                        once = reportAwSdk(meta, appId, action, authCode, headers);
                        break;
                    case HUANYOU7:
                        once = reportHuanyou7(meta, appId, action, authCode, headers);
                        break;
                    default:
                        return ok;
                }
                ok |= once;
                String progressMessage = "游戏任务💥厂商上报[" + meta.name + "]"
                        + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                        + (once ? " 成功" : " 失败");
                if (once) {
                    MessageUtil.logByTaskList(listTitle, progressMessage);
                } else {
                    Log.i(progressMessage);
                }
                if (!once) {
                    break;
                }
                if (i + 1 < n) {
                    Thread.sleep(500);
                }
            }
            return ok;
        } catch (Throwable t) {
            Log.i("游戏任务💥厂商上报异常[" + meta.name + "]: " + t);
            Log.i("游戏任务💥厂商上报[" + meta.name + "] 异常: " + t);
            return false;
        }
    }

    /** 成功结果保留在记录日志，失败结果仅写运行日志。 */
    private static void logReportResult(Meta meta, boolean ok) {
        String message = "游戏任务💥厂商上报[" + meta.name + "]#" + (ok ? "成功" : "失败");
        if (ok) {
            Log.record(message);
        } else {
            Log.i(message);
        }
    }

    /** 按标题选 actionCode：显式关键词 → 静态表中文动作名 → 显式默认项
     *  → 动作码语义兜底 → 单一动作唯一兜底；多动作未匹配返回空串。 */
    private static String pickAction(Meta meta, String appId, String title) {
        String text = title == null ? "" : title;
        // 显式关键词优先于表内标签：表里的泛化标签（如「任务/挑战」）会抢走更具体的
        // 「首领/BOSS」等动作；空关键词项只作为默认值，稍后再用。
        String extraDefault = "";
        if (meta.actions != null) {
            for (String[] action : meta.actions) {
                if (action[0].isEmpty()) {
                    if (extraDefault.isEmpty()) {
                        extraDefault = action[1];
                    }
                } else if (text.contains(action[0])) {
                    return action[1];
                }
            }
        }
        List<MiniGameTaskTable.Action> tableActions = MiniGameTaskTable.actions(appId);
        for (MiniGameTaskTable.Action action : tableActions) {
            if (action.matches(text)) {
                return action.code;
            }
        }
        if (!extraDefault.isEmpty()) {
            return extraDefault;
        }
        String byBehavior = matchByBehavior(appId, text);
        if (!byBehavior.isEmpty()) {
            return byBehavior;
        }
        // 无阶梯、无关键词的通用「玩一玩」类任务：按表内默认动作兜底
        // （表里 alias 的空关键词项已在上面的 extraDefault 使用），
        // 仍取不到时用表内首个动作，至少提交一次行为，避免直接跳过。
        if (isGenericPlayTask(text) && !tableActions.isEmpty()) {
            String fallback = tableActions.get(0).code;
            Log.i("游戏任务 无动作关键词，按表内默认动作兜底: " + appId + " → " + fallback);
            return fallback;
        }
        // 只有唯一动作可以安全兜底；多动作无法确认时宁可跳过，也不能错报首项。
        return tableActions.size() == 1 ? tableActions.get(0).code : "";
    }

    /** 通用「玩一玩」类任务：只要求进入游戏玩一段时间，标题/描述里没有具体动作关键词。 */
    private static boolean isGenericPlayTask(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        return text.contains("玩一玩") || text.contains("任意一款游戏") || text.contains("任意游戏")
                || text.contains("玩30s") || text.contains("玩30秒")
                || text.contains("玩60s") || text.contains("玩60秒")
                || text.contains("体验游戏") || text.contains("试玩");
    }

    /** 标题 → 动作语义兜底：任务内容里的行为词映射到 actionCode 的行为段。 */
    private static String matchByBehavior(String appId, String text) {
        String[][] rules = {
                {"闯关|通关|通过|过关|胜利|获胜|击败|挑战", "_pass|_level|_win|_mission|_boss|_tianguan"},
                {"消除|消消", "_xiaochu"},
                {"合成|合并", "_hecheng|_synthetise|_merge"},
                {"订单|居民|顾客", "_dingdan|_order|_gukedan"},
                {"开车|车辆|辆车", "_kaiche"},
                {"对局|对战|比赛", "_duiju|_match"},
                {"宝箱|开箱", "_baoxiang"},
                {"道具", "_daoju"},
                {"技能", "_jineng"},
                {"建造|建筑", "_jianzhu|_jianzao"},
                {"升级|升到", "_shengji"},
                {"体力", "_tili"},
                {"箭头", "_jiantou"},
                {"配对|匹配", "_pipei"},
                {"家具", "_jiaju"},
                {"主线", "_zhuxian"},
                {"日常", "_richang"},
                {"招募", "_zhaomu"},
                {"游历", "_take"},
                {"研发", "_gcyf"},
                {"伙伴", "_hbts"},
                {"任务", "_rw|_renwu"},
        };
        for (String[] rule : rules) {
            if (!containsAny(text, rule[0])) {
                continue;
            }
            // 先按规则里的片段顺序（_pass 在 _mission 前）再按动作匹配，
            // 避免表内 mission 排在 pass 前面时把「胜利/闯关」误判成任务码。
            for (String segment : rule[1].split("\\|")) {
                for (MiniGameTaskTable.Action action : MiniGameTaskTable.actions(appId)) {
                    if (action.code.contains(segment)) {
                        return action.code;
                    }
                }
            }
        }
        return "";
    }

    private static boolean containsAny(String text, String keywords) {
        for (String keyword : keywords.split("\\|")) {
            if (!keyword.isEmpty() && text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    /**
     * gamesapi2（aslk2018 联运平台）：{@code /v2/game/login}（authCode 换 token）
     * → {@code /v2/zfb/taskReport}（authorization 头带 token）。
     * 与森林乐园每日鸡蛋任务同源（见 {@code GameTask} 枚举），全族 33 款的 gid
     * 均取自静态适配表（6 款另有独立协议版本 v），每次上报都重新登录。
     */
    // ==================== xwz 族（守护世界 wanzhushipin / Xwz_Sdk） ====================
    // 协议来源：包体 game.js 内嵌 Xwz_Sdk 反混淆 + 2026-11-22 真机抓包对照。
    // 流程：AlipayAccount(1.0.2, authCode→openid) → Login(1.0.7, 客户端生成 login_key→uid)
    //       → AliCall(1.0.7, callname=AlipayIncrementSubmit, action_code+channel)。
    // 签名：参数键全小写按字典序拼 k=v&，body 尾追加 key=md5(串+"key="+密钥+f_c)；
    //       f_c 为 8 位随机串且必须同时出现在 body 参数里（缺了服务端回「非法调用a6」）。
    // 服务端不校验 alipayminimark / referer / UA；Login 响应可能带 _val_ 包装（11字符块前后半交换
    // 再 base64 解码）。

    /** xwz 会话缓存：appId+当前账号UID → 登录态（10 分钟内复用，免每次上报都登录）。
     *  key 必须带账号：同进程切账号时绝不能复用上一账号的 uid/openid（串号会把进度记到别人头上）。 */
    private static final Map<String, XwzSession> XWZ_SESSIONS = new HashMap<>();
    private static final long XWZ_SESSION_TTL = 10 * 60 * 1000L;

    private static final class XwzSession {
        final String openid;
        final String uid;
        final String loginKey;
        final long createdAt;
        int callId = 2;
        int saveCallId = 2;

        XwzSession(String openid, String uid, String loginKey) {
            this.openid = openid;
            this.uid = uid;
            this.loginKey = loginKey;
            this.createdAt = System.currentTimeMillis();
        }
    }

    private static String xwzBase(String appId) {
        String host = MiniGameTaskTable.param(appId, "loginHost");
        if (!host.isEmpty()) {
            return host;
        }
        return "https://shsj.wanzhushipin.cn/xiaoddd_zfb/";
    }

    private static String xwzVer(String appId) {
        String ver = MiniGameTaskTable.param(appId, "ver");
        return ver.isEmpty() ? "1232" : ver;
    }

    private static String xwzRandStr(int n) {
        String chars = "JKLPOVCXZASDFxcIopasdfghjklz7890MNBvbnm12UYqwertyui3456GHTREWQ";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(chars.charAt(RANDOM.nextInt(chars.length())));
        }
        return sb.toString();
    }

    /** xwz 签名：params 里必须已含 f_c；返回 "k=v&...&key=<md5>"。 */
    private static String xwzSign(Map<String, String> params, String keyVer, String fC) throws Exception {
        List<String> keys = new ArrayList<>(params.keySet());
        Collections.sort(keys);
        StringBuilder body = new StringBuilder();
        for (String k : keys) {
            body.append(k).append('=').append(params.get(k)).append('&');
        }
        String sign = md5(body + "key=" + XWZ_KEYS.get(keyVer) + fC);
        return body.append("key=").append(sign).toString();
    }

    /** xwz 登录（带 10 分钟会话缓存，按 appId+账号隔离）：authCode → openid → uid。 */
    private static XwzSession xwzSession(String appId, String authCode, Meta meta) {
        String sessKey = appId + "|" + UserIdMap.getCurrentUid();
        XwzSession sess = XWZ_SESSIONS.get(sessKey);
        if (sess != null && System.currentTimeMillis() - sess.createdAt < XWZ_SESSION_TTL) {
            return sess;
        }
        try {
            String base = xwzBase(appId);
            String ver = xwzVer(appId);
            String launch = Base64.encodeToString(
                    "{\"query\":{},\"referrerInfo\":{}}".getBytes(StandardCharsets.UTF_8),
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Content-Type", "application/x-www-form-urlencoded");

            // 1) AlipayAccount：authCode 换 openid
            String fC1 = xwzRandStr(8);
            Map<String, String> p1 = new LinkedHashMap<>();
            p1.put("selser", "0");
            p1.put("launch", launch);
            p1.put("code", authCode);
            p1.put("ver", ver);
            p1.put("login_key", "");
            p1.put("platform", "301");
            p1.put("from_mobile", "1");
            p1.put("from_pfm", "Android");
            p1.put("ios", "0");
            p1.put("save_call_id", "1");
            p1.put("sdkver", "129");
            p1.put("keycpruse", "1.0.2");
            p1.put("call_id_num", "1");
            p1.put("tick", String.valueOf(System.currentTimeMillis() / 1000));
            p1.put("tick_one_key", System.currentTimeMillis() + "__" + (1 + RANDOM.nextInt(10000000)));
            p1.put("f_c", fC1);
            String resp1 = post(base + "1.0.2/alipay/AlipayAccount", xwzSign(p1, "1.0.2", fC1), headers);
            JSONObject j1 = new JSONObject(resp1);
            String openid = j1.optString("openid");
            if (j1.optInt("code") != 0 || openid.isEmpty()) {
                Log.i("游戏任务⏭️[" + meta.name + "]#xwz 登录失败(AlipayAccount) 响应=" + resp1);
                return null;
            }

            // 2) Login：客户端生成 login_key（毫秒时间戳+16位随机）换 uid
            String loginKey = System.currentTimeMillis() + xwzRandStr(16);
            String fC2 = xwzRandStr(8);
            Map<String, String> p2 = new LinkedHashMap<>();
            p2.put("openid", openid);
            p2.put("version", ver);
            p2.put("sid", "-1");
            p2.put("login_key", loginKey);
            p2.put("scene", "0");
            p2.put("launch", launch);
            p2.put("from_pfm", "Android");
            p2.put("ver", ver);
            p2.put("platform", "301");
            p2.put("from_mobile", "1");
            p2.put("ios", "0");
            p2.put("save_call_id", "2");
            p2.put("sdkver", "129");
            p2.put("keycpruse", "1.0.7");
            p2.put("call_id_num", "2");
            p2.put("tick", String.valueOf(System.currentTimeMillis() / 1000));
            p2.put("tick_one_key", System.currentTimeMillis() + "__" + (1 + RANDOM.nextInt(10000000)));
            p2.put("f_c", fC2);
            String resp2 = post(base + "1.0.7/xiaoddd/Login", xwzSign(p2, "1.0.7", fC2), headers);
            JSONObject j2 = xwzUnwrap(resp2);
            long uid = j2.optLong("uid", 0);
            if (j2.optInt("code") != 0 || uid == 0) {
                Log.i("游戏任务⏭️[" + meta.name + "]#xwz 登录失败(Login) 响应=" + resp2);
                return null;
            }
            sess = new XwzSession(openid, String.valueOf(uid), loginKey);
            XWZ_SESSIONS.put(sessKey, sess);
            Log.record("游戏任务🎮厂商登录[" + meta.name + "]#xwz 成功 uid=" + uid
                    + " openid=" + openid.substring(0, Math.min(10, openid.length())) + "…"
                    + " 账号=" + UserIdMap.getCurrentUid());
            return sess;
        } catch (Throwable t) {
            Log.i("游戏任务⏭️[" + meta.name + "]#xwz 登录异常: " + t);
            return null;
        }
    }

    /** xwz 响应解包：响应可能带 _val_（11字符块前后半交换→base64→JSON）。 */
    private static JSONObject xwzUnwrap(String resp) throws Exception {
        JSONObject json = new JSONObject(resp);
        if (!json.has("_val_")) {
            return json;
        }
        String x = json.getString("_val_");
        StringBuilder m = new StringBuilder();
        StringBuilder iBuf = new StringBuilder("aa");
        int i = 0;
        while (i < x.length() - 11) {
            String a6 = x.substring(i, i + 6);
            if (a6.length() == x.length()) {
                a6 += "wxxswllk334ffe";
            }
            if (iBuf.length() == x.length()) {
                m.setLength(0);
            }
            String f5 = x.substring(i + 6, i + 11);
            if (f5.length() == x.length()) {
                f5 += "w334ffxxswllke";
            }
            iBuf.append(a6).append(f5);
            m.append(f5).append(a6);
            i += 11;
        }
        if (i < x.length()) {
            m.append(x.substring(i));
        }
        // 服务端可能发 URL-SAFE base64（含 - 和 _，新用户大响应实测出现），真机客户端的
        // Base64.decode 原文也有同样的归一化：replace(/[-_]/g) 后再解码
        String b64 = m.toString().replace('-', '+').replace('_', '/').replaceAll("\\s", "");
        String inner = new String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8);
        return new JSONObject(inner);
    }

    /** xwz 上报：AlipayIncrementSubmit 一次推进 1 个进度。 */
    private static boolean reportXwz(Meta meta, String appId, String action, String authCode) {
        try {
            XwzSession sess = xwzSession(appId, authCode, meta);
            if (sess == null) {
                return false;
            }
            sess.callId++;
            sess.saveCallId++;
            String fC = xwzRandStr(8);
            Map<String, String> p = new LinkedHashMap<>();
            p.put("uid", sess.uid);
            p.put("callname", "AlipayIncrementSubmit");
            p.put("user_id", sess.openid);
            p.put("action_code", action);
            p.put("channel", meta.channel);
            p.put("from_pfm", "Android");
            p.put("ver", xwzVer(appId));
            p.put("platform", "301");
            p.put("from_mobile", "1");
            p.put("ios", "0");
            p.put("save_call_id", String.valueOf(sess.saveCallId));
            p.put("login_key", sess.loginKey);
            p.put("sdkver", "129");
            p.put("keycpruse", "1.0.7");
            p.put("call_id_num", String.valueOf(sess.callId));
            p.put("tick", String.valueOf(System.currentTimeMillis() / 1000));
            p.put("tick_one_key", System.currentTimeMillis() + "__" + (1 + RANDOM.nextInt(10000000)));
            p.put("f_c", fC);
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Content-Type", "application/x-www-form-urlencoded");
            String resp = post(xwzBase(appId) + "1.0.7/alipay/AliCall", xwzSign(p, "1.0.7", fC), headers);
            JSONObject json = new JSONObject(resp);
            if (json.optInt("code") == 0) {
                Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action
                        + " channel=" + meta.channel + " 结果=成功");
                return true;
            }
            Log.i("游戏任务💥厂商上报[" + meta.name + "] xwz 拒绝: " + resp);
        } catch (Throwable t) {
            Log.i("游戏任务💥厂商上报 xwz 异常: " + t);
        }
        return false;
    }

    // ==================== xwz 族结束 ====================

    private static boolean reportGamesapi2(Meta meta, String appId, String action, String authCode,
                                           Map<String, String> headers) {
        try {
            String gid = MiniGameTaskTable.param(appId, "gid");
            if (gid.isEmpty()) {
                Log.i("游戏任务💥厂商上报 缺 gid[" + meta.name + "]，无法走 gamesapi2");
                return false;
            }
            // v 为 SDK 协议版本：静态适配表里 6 款游戏带独立 v（1.0.x），其余用游戏 version
            String v = MiniGameTaskTable.param(appId, "v");
            if (v.isEmpty()) {
                v = meta.version;
            }
            Map<String, String> loginHeaders = new LinkedHashMap<>(headers);
            loginHeaders.put("content-type", "application/json");
            String loginResp = post(tableUrl(appId, "login", 0,
                            "https://gamesapi2.aslk2018.com/v2/game/login"),
                    gamesapi2LoginBody(authCode, gid, v, meta.version,
                            System.currentTimeMillis() + "_" + (RANDOM.nextInt(350) + 1)), loginHeaders);
            JSONObject loginJson = new JSONObject(loginResp);
            JSONObject data = loginJson.optJSONObject("data");
            String token = data == null ? "" : data.optString("token");
            if (loginJson.optInt("code") != 1 || token.isEmpty()) {
                Log.i("游戏任务 gamesapi2 登录失败[" + meta.name + "] " + loginResp);
                return false;
            }
            Map<String, String> reportHeaders = new LinkedHashMap<>(headers);
            reportHeaders.put("content-type", "application/json");
            reportHeaders.put("authorization", token);
            String resp = post(tableUrl(appId, "submit", 0,
                        "https://gamesapi2.aslk2018.com/v2/zfb/taskReport"),
                    gamesapi2SubmitBody(action, meta.channel, gid, v, meta.version,
                            System.currentTimeMillis() + "_" + (RANDOM.nextInt(90) + 10)), reportHeaders);
            JSONObject json = new JSONObject(resp);
            if (json.optInt("code") == 1) {
                Log.record("游戏任务💥厂商上报[" + meta.name + "]成功");
                return true;
            }
            Log.i("游戏任务💥厂商上报[" + meta.name + "] gamesapi2 拒绝: " + resp);
        } catch (Throwable t) {
            Log.i("游戏任务💥厂商上报 gamesapi2 异常: " + t);
        }
        return false;
    }

    private static Map<String, String> baseHeaders(Meta meta, String appId) {
        Map<String, String> headers = new LinkedHashMap<>();
        String minimark = AlipayMiniMarkHelper.getAlipayMiniMark(appId, meta.version);
        headers.put("alipayminimark", minimark);
        Log.i("游戏任务💥厂商上报 alipayminimark appId=" + appId
                + " version=" + meta.version + " len=" + minimark.length()
                + " mark=" + minimark);
        headers.put("x-release-type", "ONLINE");
        headers.put("referer", "https://" + appId + ".hybrid.alipay-eco.com/" + appId + "/"
                + meta.version + "/index.html");
        headers.put("user-agent", dynamicUa());
        return headers;
    }

    private static String dynamicUa() {
        String systemUa = System.getProperty("http.agent");
        if (systemUa == null || systemUa.isEmpty()) {
            systemUa = "Mozilla/5.0 (Linux; Android " + Build.VERSION.RELEASE + ")";
        }
        String alipayVer;
        try {
            alipayVer = ApplicationHook.getAlipayVersion().getVersionString();
        } catch (Throwable t) {
            alipayVer = "";
        }
        return systemUa + " NebulaSDK/1.8.100112 Nebula AliApp(AP/" + alipayVer
                + ") AlipayClient/" + alipayVer;
    }

    /** haligame：get_openid → user_action_submit，URL 以静态表为准。 */
    private static boolean reportHaligame(Meta meta, String appId, String action, String authCode,
                                          Map<String, String> headers) throws Exception {
        String loginUrl = tableUrl(appId, "login", 0, "https://zf.haligame.com/ajax/get_openid.php");
        String submitUrl = tableUrl(appId, "submit", 0, "https://zf.haligame.com/ajax/user_action_submit.php");
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        String openIdResp = post(loginUrl, haligameLoginBody(authCode), jsonHeaders);
        String openId = findString(openIdResp, "open_id", "openid", "openId");
        if (openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#haligame 未取到 open_id，响应=" + openIdResp);
            return false;
        }
        Map<String, String> formHeaders = new LinkedHashMap<>(headers);
        formHeaders.put("content-type", "application/x-www-form-urlencoded");
        String resp = post(submitUrl, haligameSubmitBody(action, meta.channel, openId, false), formHeaders);
        // 成功格式 {"code":"10000","msg":"Success"}（code 是字符串）
        boolean ok = resp.contains("\"code\":\"10000\"");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败"));
        return ok;
    }

    /** dianwanshidai：user/login → ZfbSop/behavior。 */
    private static boolean reportDianwanshidai(Meta meta, String appId, String action, String authCode,
                                               Map<String, String> headers) throws Exception {
        JSONObject login = new JSONObject();
        login.put("openid", "");
        login.put("code", authCode);
        JSONObject query = new JSONObject();
        query.put("channel", "");
        login.put("query", query);
        Map<String, String> loginHeaders = new LinkedHashMap<>(headers);
        loginHeaders.put("content-type", "application/json; charset=utf-8");
        loginHeaders.put("appid", appId);
        loginHeaders.put("app-id", appId);
        loginHeaders.put("bgid", meta.companyId);
        String loginResp = post(tableUrl(appId, "login", 0,
                        "https://platformv2.dianwanshidai.com/api_v2/v1/user/login"),
                login.toString(), loginHeaders);
        String openId = findString(loginResp, "openid", "open_id", "openId");
        if (openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#dianwanshidai 未取到 openid，响应=" + loginResp);
            return false;
        }
        String resp = post(tableUrl(appId, "submit", 0,
                        "https://platformv2.dianwanshidai.com/api_v2/v1/ZfbSop/behavior"),
                dianwanshidaiSubmitBody(openId, action, meta.channel), loginHeaders);
        // 成功格式 {"code":200,"msg":"上报成功"}
        boolean ok = resp.contains("\"code\":200");
        logReportResult(meta, ok);
        return ok;
    }

    /** yyxxgame：无登录，直接带支付宝 UID + md5 签名上报。域名按表 param[reportHost] 取
     *  （源星战域实测走 yxdasapi.yxzygame.com，与 yyxxgame 同模板仅换域名），缺省回落 fumodasapi。 */
    private static boolean reportYyxx(Meta meta, String appId, String action,
                                      Map<String, String> headers) throws Exception {
        // JSONObject.put(key, null) 会移除该键，服务端随即报 field "user_id" is not set，
        // 故先取 hook 的 UID，取不到再回落到模块缓存的当前 UID。
        String userId = ApplicationHook.getUserId();
        if (userId == null || userId.isEmpty()) {
            userId = UserIdMap.getCurrentUid();
        }
        if (userId == null || userId.isEmpty()) {
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + "，跳过：未取到支付宝 UID");
            return false;
        }
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#user_id=" + userId
                + "（len=" + userId.length() + "），oid=" + meta.oid + "，gcid=" + meta.gcid
                + "，channel=" + meta.channel);
        long time = System.currentTimeMillis();
        String signSrc = "action_code=" + action
                + "&action_finish_channel=" + meta.channel
                + "&gcid=" + meta.gcid
                + "&oid=" + meta.oid
                + "&user_id=" + userId
                + "&time=" + time
                + "undefined";
        // 服务端只按表单字段解析：发 JSON 会 400 field "user_id" is not set
        // （见 11-12 19:37 实测，JSON 提交两条全部失败，form 表单全部成功）
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("user_id", userId);
        fields.put("action_code", action);
        fields.put("action_finish_channel", meta.channel);
        fields.put("oid", meta.oid);
        fields.put("gcid", meta.gcid);
        fields.put("sign", md5(signSrc));
        fields.put("time", String.valueOf(time));
        // 同族换域名（yxzygame 与 yyxxgame 同模板），差异走表 param，不硬编码
        String host = MiniGameTaskTable.param(appId, "reportHost");
        if (host.isEmpty()) {
            host = "fumodasapi.yyxxgame.com";
        }
        String reportUrl = "https://" + host + "/alipay/alipay_game_report";
        String resp = postForm(reportUrl, fields, headers);
        // 成功格式 {"msg":"success","code":1}
        boolean ok = resp.contains("\"code\":1");
        if (ok) {
            Log.record("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=成功");
        } else {
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=失败"
                    + "\n请求: POST " + reportUrl
                    + "\n参数: " + fields
                    + "\n响应: " + resp);
        }
        return ok;
    }

    /** nebula737（一步两步）：account/user/detail 登录 → behavior/report。 */
    private static boolean reportNebula(Meta meta, String appId, String action, String authCode,
                                        Map<String, String> headers) throws Exception {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("app_id", meta.nebulaAppId);
        params.put("channel_id", meta.channelId);
        params.put("code", authCode);
        params.put("company_id", meta.companyId);
        params.put("data_version", "1");
        params.put("device_id", randomHex(32));
        params.put("device_type", Build.MODEL);
        params.put("extend", "");
        params.put("game_version", "1.6.13");
        params.put("is_debug", "0");
        params.put("network_mode", "0");
        params.put("open_id", "");
        params.put("os", "1");
        params.put("os_version", Build.VERSION.RELEASE);
        params.put("passport_code", "alipayminigame");
        params.put("payment_code", "alipayminigame");
        params.put("sdk_version", "3.4.35");
        params.put("sign_nonce", randomHexUpper(8));
        params.put("sign_type", "md5");
        params.put("sign_version", "1.0");
        params.put("startup_id", randomHex(32));
        params.put("timestamp", String.valueOf(System.currentTimeMillis() / 1000));
        params.put("union_id", "");
        params.put("user_id", "0");
        JSONObject login = new JSONObject();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            login.put(entry.getKey(), entry.getValue());
        }
        login.put("sign", nebulaSign(params, meta.appKey));
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        String loginUrl = tableUrl(appId, "login", 0, "https://gate-nebula.737.com/account/user/detail");
        String submitUrl = tableUrl(appId, "submit", 0,
                "https://api-combine.feiyu.com/v1/alipayMiniGame/behavior/report");
        String loginResp = post(loginUrl, login.toString(), jsonHeaders);
        String openId = findString(loginResp, "open_id", "openId");
        String userId = findString(loginResp, "user_id", "userId");
        if (openId.isEmpty() || userId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#nebula 登录未取到 open_id/user_id，响应=" + loginResp);
            return false;
        }
        Map<String, String> report = new LinkedHashMap<>();
        report.put("action_code", action);
        report.put("action_finish_channel", meta.channel);
        report.put("action_finish_date", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                .format(new Date()));
        report.put("app_id", meta.nebulaAppId);
        report.put("channel_id", meta.channelId);
        report.put("open_id", openId);
        report.put("out_biz_no", randomHex(32));
        report.put("user_id", userId);
        JSONObject body = new JSONObject();
        for (Map.Entry<String, String> entry : report.entrySet()) {
            body.put(entry.getKey(), entry.getValue());
            if ("channel_id".equals(entry.getKey())) {
                body.put(entry.getKey(), Integer.parseInt(entry.getValue()));
            }
        }
        body.put("sign", nebulaSign(report, meta.appKey));
        String resp = post(submitUrl, body.toString(), jsonHeaders);
        // 成功格式 {"status":0,"message":"OK","data":null}（兼容旧格式 {"msg":"success","code":2000,"data":[]}）
        boolean ok = resp.contains("\"status\":0") || resp.contains("\"code\":2000");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败"));
        logReportResult(meta, ok);
        return ok;
    }

    /** cpchxapi：auth/login-ali 换 JWT → analytics/ali-report（Bearer 鉴权）。 */
    private static boolean reportCpchx(Meta meta, String appId, String action, String authCode,
                                       Map<String, String> headers) throws Exception {
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        String loginResp = post(tableUrl(appId, "login", 0,
                        "https://cpchxapi.dianwanshidai.com/app-api/game/auth/login-ali"),
                cpchxLoginBody(appId, authCode), jsonHeaders);
        String token = findString(loginResp, "token");
        if (token.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#cpchx 未取到 token，响应=" + loginResp);
            return false;
        }
        Map<String, String> reportHeaders = new LinkedHashMap<>(jsonHeaders);
        reportHeaders.put("authorization", "Bearer " + token);
        String resp = post(tableUrl(appId, "submit", 0,
                        "https://cpchxapi.dianwanshidai.com/app-api/game/analytics/ali-report"),
                cpchxSubmitBody(action, meta.channel), reportHeaders);
        // 成功格式 {"code":0,"msg":"","data":null}
        boolean ok = resp.contains("\"code\":0");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败"));
        logReportResult(meta, ok);
        return ok;
    }

    /**
     * hnycgames（我的花园世界）：Channel/login 一次性消费 authCode 换 yxtChannelUserId，
     * 随后复用该 yxtChannelUserId 循环 n 次上报 reportaction。
     * 本协议全程无 sign、无时间戳、无设备指纹；登录只换 authCode，上报只换 yxtChannelUserId。
     */
    private static boolean reportHnycBatch(Meta meta, String appId, String action, String authCode,
                                           Map<String, String> headers, int n, String listTitle) throws Exception {
        // action 形如 wdhysj_game_dingdan_every_2，前缀即 yxtGame 目录名
        int index = action.indexOf("_game_");
        String game = index > 0 ? action.substring(0, index) : "wdhysj";
        String segments = "yxtGame/" + game + "/yxtChannel/myxyx/yxtSubChannel/myxyx";
        String hnycBase = "https://h5sdk.hnycgames.cn";
        Map<String, String> formHeaders = new LinkedHashMap<>(headers);
        formHeaders.put("content-type", "application/x-www-form-urlencoded");

        // 1. 渠道登录：只调一次，body 只有 scene + authCode 两个字段
        String loginBody = "authCode=" + URLEncoder.encode(authCode, "UTF-8")
                + "&scene=" + URLEncoder.encode(meta.channel, "UTF-8");
        String loginUrl = tableUrl(appId, "login", 0, hnycBase + "/Channel/login/" + segments);
        String loginResp = post(loginUrl, loginBody, formHeaders);
        // 上报唯一要用的字段是 yxtChannelUserId（即支付宝 openId）
        String yxtChannelUserId = findString(loginResp, "yxtChannelUserId");
        if (yxtChannelUserId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#hnyc 未取到 yxtChannelUserId，响应=" + loginResp);
            return false;
        }

        // 2. 行为上报：复用 yxtChannelUserId 循环提交 n 次
        String reportBody = "action_code=" + URLEncoder.encode(action, "UTF-8")
                + "&channel=" + URLEncoder.encode(meta.channel, "UTF-8")
                + "&yxtChannelUserId=" + URLEncoder.encode(yxtChannelUserId, "UTF-8");
        String submitUrl = tableUrl(appId, "submit", 0,
                hnycBase + "/channel/index/yxtMethod/reportaction/" + segments);
        int okCount = 0;
        for (int i = 0; i < n; i++) {
            String resp = post(submitUrl, reportBody, formHeaders);
            // 成功格式 {"errorCode":0,"errorMessage":"成功"}
            boolean once = resp.contains("\"errorCode\":0");
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + " 结果=" + (once ? "成功" : "失败，响应=" + resp));
            if (once) {
                okCount++;
                String progressMessage = "游戏任务💥厂商上报[" + meta.name + "]"
                        + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "") + " 成功";
                MessageUtil.logByTaskList(listTitle, progressMessage);
            } else {
                logReportResult(meta, false);
                break;
            }
            if (i + 1 < n) {
                Thread.sleep(400);
            }
        }
        if (okCount > 0) {
            Log.record("游戏任务💥厂商上报[" + meta.name + "]#成功" + (n > 1 ? "(" + okCount + "/" + n + ")" : ""));
        }
        return okCount > 0;
    }

    /** 兼容 switch 默认入口：转发至 {@link #reportHnycBatch}（单次）。 */
    private static boolean reportHnyc(Meta meta, String appId, String action, String authCode,
                                      Map<String, String> headers) throws Exception {
        return reportHnycBatch(meta, appId, action, authCode, headers, 1, "");
    }

    /**
     * mmhygame（合不过我吧/简直是天才，hbgwb SDK）：
     * 1. POST /<gameName>/login（带 mmhyLink 签名）一次性消费 authCode 换取根级 JWT token；
     * 2. 带 Authorization: Bearer <token> + mmhyLink(nonce/timestamp/x-signature) 循环 n 次上报
     *    /<gameName>/api/reqZfbGameEvent {eventId, eventChannel}；
     * 3. 补发启动会话三连（reqUpdateData / reqActivity2Info / reqZfbGamingCommunityAward）触发服务端落账。
     */
    private static boolean reportMmhygameBatch(Meta meta, String appId, String action, String authCode,
                                               Map<String, String> headers, int n, String listTitle) throws Exception {
        String gameName = MiniGameTaskTable.param(appId, "gameName");
        String loginUrl = gameName.isEmpty() ? tableUrl(appId, "login", 0, "")
                : "https://" + gameName + ".xyx.mmhygame.com/" + gameName + "/login";
        String submitUrl = gameName.isEmpty() ? tableUrl(appId, "submit", 0, "")
                : "https://" + gameName + ".xyx.mmhygame.com/" + gameName + "/api/reqZfbGameEvent";
        if (loginUrl.isEmpty() || submitUrl.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#mmhygame 静态表缺少登录/提交 URL");
            return false;
        }
        String baseUrl = loginUrl.endsWith("/login")
                ? loginUrl.substring(0, loginUrl.length() - "/login".length())
                : (gameName.isEmpty() ? "" : "https://" + gameName + ".xyx.mmhygame.com/" + gameName);

        Map<String, String> loginHeaders = new LinkedHashMap<>(headers);
        loginHeaders.put("content-type", "application/json");
        int pkgType = 2;
        try {
            String pkgParam = MiniGameTaskTable.param(appId, "packageType");
            if (!pkgParam.isEmpty()) {
                pkgType = Integer.parseInt(pkgParam);
            }
        } catch (Throwable ignored) {
        }
        String loginBody = mmhygameLoginBody(authCode, "1.0.0", pkgType);
        String signedLoginUrl = mmhyLink(loginUrl, loginBody, loginHeaders);
        String loginResp = post(signedLoginUrl, loginBody, loginHeaders);
        String token = findString(loginResp, "token");
        if (token.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#mmhygame 未取到 token，响应=" + loginResp);
            return false;
        }

        boolean ok = false;
        for (int i = 0; i < n; i++) {
            Map<String, String> reqHeaders = new LinkedHashMap<>(headers);
            reqHeaders.put("content-type", "application/json");
            reqHeaders.put("authorization", "Bearer " + token);
            String payload = mmhygameSubmitBody(action, meta.channel);
            String signedSubmitUrl = mmhyLink(submitUrl, payload, reqHeaders);
            String resp = post(signedSubmitUrl, payload, reqHeaders);
            boolean once = isMmhySuccess(resp);
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#mmhygame action=" + action
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + " 结果=" + (once ? "成功" : "失败，响应=" + resp));
            logReportResult(meta, once);
            ok |= once;
            String progressMessage = "游戏任务💥厂商上报[" + meta.name + "]"
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + (once ? " 成功" : " 失败");
            if (once) {
                MessageUtil.logByTaskList(listTitle, progressMessage);
            } else {
                Log.i(progressMessage);
                break;
            }
            if (i + 1 < n) {
                Thread.sleep(800);
            }
        }
        if (ok && !baseUrl.isEmpty()) {
            String[] enterPaths = {
                    "/api/reqUpdateData",
                    "/api/reqActivity2Info",
                    "/api/reqZfbGamingCommunityAward"
            };
            for (String path : enterPaths) {
                try {
                    Map<String, String> enterHeaders = new LinkedHashMap<>(headers);
                    enterHeaders.put("content-type", "application/json");
                    enterHeaders.put("authorization", "Bearer " + token);
                    String enterUrl = mmhyLink(baseUrl + path, "{}", enterHeaders);
                    post(enterUrl, "{}", enterHeaders);
                    Thread.sleep(300);
                } catch (Throwable ignored) {
                }
            }
        }
        return ok;
    }

    /** 兼容 switch 默认入口：转发至 {@link #reportMmhygameBatch}（单次）。 */
    private static boolean reportMmhygame(Meta meta, String appId, String action, String authCode,
                                          Map<String, String> headers) throws Exception {
        return reportMmhygameBatch(meta, appId, action, authCode, headers, 1, "");
    }

    /** mmhygame 请求签名：?nonce=<8位base36>&timestamp=<ms> + header x-signature=Base64(MD5(...))。 */
    private static String mmhyLink(String base, String body, Map<String, String> headers) {
        try {
            String nonce = Long.toString(Math.abs(RANDOM.nextLong()), 36);
            if (nonce.length() > 8) {
                nonce = nonce.substring(0, 8);
            }
            String ts = String.valueOf(System.currentTimeMillis());
            String plain = "nonce=" + nonce + "&timestamp=" + ts + body + "35301dd88a274e269";
            byte[] digest = MessageDigest.getInstance("MD5").digest(plain.getBytes(StandardCharsets.UTF_8));
            headers.put("x-signature", Base64.encodeToString(digest, Base64.NO_WRAP));
            return base + "?nonce=" + nonce + "&timestamp=" + ts;
        } catch (Throwable t) {
            return base;
        }
    }

    private static boolean isMmhySuccess(String resp) {
        if (resp == null) {
            return false;
        }
        String text = resp.trim();
        if (text.isEmpty() || text.startsWith("HTTP_ERROR")) {
            return false;
        }
        if (text.startsWith("{")) {
            try {
                JSONObject jo = new JSONObject(text);
                if (jo.length() == 0) {
                    return true;
                }
                if (jo.has("code")) {
                    int code = jo.optInt("code", -1);
                    return code == 0 || code == 200;
                }
                if (jo.has("errno")) {
                    return jo.optInt("errno", -1) == 0;
                }
                return jo.optBoolean("success", false);
            } catch (Throwable ignored) {
                return false;
            }
        }
        return false;
    }

    /**
     * trueplay（无尽探险队）：biu-ccb 换 token → mGame/login 换 uid → userAction(GET)。
     * 签名 na[24]：去 sign、排序 k=v&amp;，{@code md5(site + 串 + siteKey)} 小写。
     */
    private static boolean reportTrueplay(Meta meta, String appId, String action, String authCode,
                                          Map<String, String> headers) throws Exception {
        String site = MiniGameTaskTable.param(appId, "site");
        String siteKey = MiniGameTaskTable.param(appId, "siteKey");
        String aid = MiniGameTaskTable.param(appId, "aid");
        String sdkAppId = MiniGameTaskTable.param(appId, "sdkAppId");
        if (site.isEmpty() || siteKey.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#trueplay 静态表缺少 site/siteKey");
            return false;
        }
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("accept-charset", "UTF-8");
        jsonHeaders.put("content-type", "application/json");

        String channelId = MiniGameTaskTable.param(appId, "channelId");
        String biuTarget = sdkAppId.isEmpty()
                ? tableUrl(appId, "login", 0, "https://minigame-cli.youwongames.com/biu-ccb/")
                + "alipay/login?biuopen=%7C%7C%7C%7C%7C"
                : "https://minigame-cli.youwongames.com/biu-ccb/" + sdkAppId
                + "/alipay/login?biuopen=%7C%7C%7C%7C%7C";
        JSONObject biu = new JSONObject();
        biu.put("auth_code", authCode);
        String biuResp = post(biuTarget, biu.toString(), jsonHeaders);
        String token = findString(biuResp, "token", "biuToken");
        if (token.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#trueplay biu-ccb 未取到 token，响应=" + biuResp);
            return false;
        }

        Map<String, String> login = new LinkedHashMap<>();
        login.put("site", site);
        login.put("appid", sdkAppId);
        login.put("js_code", token);
        login.put("aid", aid);
        login.put("code", "");
        login.put("channel", meta.channel);
        login.put("channel_parame", "{\"channel\":\"other\"}");
        long seconds = System.currentTimeMillis() / 1000;
        login.put("time", String.valueOf(seconds));
        login.put("sign", trueplaySign(login, site, siteKey));
        String loginUrl2 = channelId.isEmpty()
                ? tableUrl(appId, "login", 1, "https://center.trueplay.cn/mGame/login/")
                : "https://center.trueplay.cn/mGame/login/" + channelId;
        String loginResp = post(loginUrl2, new JSONObject(login).toString(), jsonHeaders);
        String uid = findString(loginResp, "uid", "userId", "user_id");
        if (uid.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#trueplay 未取到 uid，响应=" + loginResp);
            return false;
        }

        Map<String, String> query = new LinkedHashMap<>();
        query.put("site", site);
        query.put("aid", aid);
        query.put("uid", uid);
        query.put("device", java.util.UUID.randomUUID().toString().replace("-", ""));
        query.put("action_code", action);
        query.put("action_finish_channel", meta.channel);
        query.put("time", String.valueOf(System.currentTimeMillis() / 1000));
        query.put("sign", trueplaySign(query, site, siteKey));
        StringBuilder qs = new StringBuilder();
        for (Map.Entry<String, String> entry : query.entrySet()) {
            if (qs.length() > 0) {
                qs.append('&');
            }
            qs.append(URLEncoder.encode(entry.getKey(), "UTF-8")).append('=')
                    .append(URLEncoder.encode(entry.getValue(), "UTF-8"));
        }
        String submitUrl = channelId.isEmpty()
                ? tableUrl(appId, "submit", 0, "https://center.trueplay.cn/mGame/userAction/")
                : "https://center.trueplay.cn/mGame/userAction/" + channelId;
        String resp = post(submitUrl + "?" + qs, "", headers);
        boolean ok = resp.contains("\"code\":0") || resp.contains("\"success\":true");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /** trueplay 签名：排序 k=v&amp; 拼接，md5(site + 串 + siteKey) 小写。 */
    private static String trueplaySign(Map<String, String> body, String site, String siteKey) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (String key : new java.util.TreeSet<>(body.keySet())) {
            if ("sign".equals(key)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('&');
            }
            String value = body.get(key);
            sb.append(key).append('=').append(value == null ? "" : value);
        }
        return md5(site + sb + siteKey).toLowerCase();
    }

    /**
     * igame58 / aaIgame58（闯关挪挪车、货柜消消消、点点消不停、消消来解压等）：
     * 1. GET getOpenId?code=...（带 channel=zhifubao / platform=1 / umid / uuid 头）换 open_id；
     * 2. GET /mini/login/login 换服务端颁发的 uuid（以及 serverVersion）；
     * 3. 循环 n 次 POST /mini/three/ali/action/submit {"actionCode","actionFinishChannel"}。
     */
    private static boolean reportIgame58Batch(Meta meta, String appId, String action, String authCode,
                                              Map<String, String> headers, int n, String listTitle) throws Exception {
        String loginUrl = tableUrl(appId, "login", 0, "");
        String submitUrl = tableUrl(appId, "submit", 0, "");
        if (loginUrl.isEmpty() || submitUrl.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#igame58 静态表缺少登录/提交 URL");
            return false;
        }
        String umid = MiniGameTaskTable.param(appId, "umid");
        String versionCode = MiniGameTaskTable.param(appId, "gameVersion");
        if (versionCode.isEmpty()) {
            versionCode = "26";
        }
        String uuid = randomAlnum(32);

        Map<String, String> openIdHeaders = new LinkedHashMap<>(headers);
        openIdHeaders.put("content-type", "application/json");
        openIdHeaders.put("channel", "zhifubao");
        openIdHeaders.put("platform", "1");
        openIdHeaders.put("uuid", uuid);
        if (!umid.isEmpty()) {
            openIdHeaders.put("umid", umid);
        }
        String sep = loginUrl.contains("?") ? "&" : "?";
        String openIdResp = request("GET",
                loginUrl + sep + "code=" + URLEncoder.encode(authCode, "UTF-8"),
                "", openIdHeaders);
        String openId = findString(openIdResp, "open_id", "openId", "openid");
        if (openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#igame58 未取到 openid，响应=" + openIdResp);
            return false;
        }

        // 第 2 步：调用 /mini/login/login 获取服务端分配的 uuid 与 serverVersion
        try {
            URL parsed = new URL(loginUrl);
            String origin = parsed.getProtocol() + "://" + parsed.getAuthority();
            String sessionUrl = origin + "/mini/login/login?dataVersion=0&gameVersion=" + versionCode
                    + "&newArchiveVersion=1&time=" + System.currentTimeMillis();
            Map<String, String> sessionHeaders = new LinkedHashMap<>(headers);
            sessionHeaders.put("cache-control", "no-cache");
            sessionHeaders.put("content-type", "application/json; charset=utf-8");
            sessionHeaders.put("channel", "zhifubao");
            sessionHeaders.put("platform", "1");
            if (!umid.isEmpty()) {
                sessionHeaders.put("umid", umid);
            }
            sessionHeaders.put("uuid", uuid);
            sessionHeaders.put("openid", openId);
            sessionHeaders.put("device",
                    "{\"sdkVersion\":1,\"platformVersion\":0,\"androidVersion\":\"\",\"model\":\"\",\"networkType\":\"none\"}");
            sessionHeaders.put("versionCode", versionCode);
            sessionHeaders.put("appid", appId);
            sessionHeaders.put("language", "zh");
            sessionHeaders.put("h5Support", "1");
            String sessionResp = request("GET", sessionUrl, "", sessionHeaders);
            String serverUuid = findString(sessionResp, "uuid");
            if (!serverUuid.isEmpty()) {
                uuid = serverUuid;
            }
            String serverVer = findString(sessionResp, "serverVersion");
            if (!serverVer.isEmpty() && serverVer.matches("\\d+")) {
                versionCode = serverVer;
            }
        } catch (Throwable t) {
            Log.i("游戏任务⚠️[" + meta.name + "]#igame58 session login 异常（继续用本地 uuid 尝试上报）: " + t.getMessage());
        }

        Map<String, String> submitHeaders = new LinkedHashMap<>(headers);
        submitHeaders.put("cache-control", "no-cache");
        submitHeaders.put("content-type", "application/json; charset=utf-8");
        submitHeaders.put("channel", "zhifubao");
        submitHeaders.put("platform", "1");
        if (!umid.isEmpty()) {
            submitHeaders.put("umid", umid);
        }
        submitHeaders.put("uuid", uuid);
        submitHeaders.put("openid", openId);
        submitHeaders.put("device", "{}");
        submitHeaders.put("versionCode", versionCode);
        submitHeaders.put("appid", appId);
        submitHeaders.put("language", "zh");
        submitHeaders.put("h5Support", "1");

        String body = igame58SubmitBody(action, meta.channel, false, "");
        boolean ok = false;
        for (int i = 0; i < n; i++) {
            String resp = post(submitUrl, body, submitHeaders);
            boolean once = isIgame58Success(resp);
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#igame58 action=" + action
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + " 结果=" + (once ? "成功" : "失败，响应=" + resp));
            logReportResult(meta, once);
            ok |= once;
            String progressMessage = "游戏任务💥厂商上报[" + meta.name + "]"
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + (once ? " 成功" : " 失败");
            if (once) {
                MessageUtil.logByTaskList(listTitle, progressMessage);
            } else {
                Log.i(progressMessage);
                break;
            }
            if (i + 1 < n) {
                Thread.sleep(800);
            }
        }
        return ok;
    }

    /** 兼容 switch 默认入口：转发至 {@link #reportIgame58Batch}（单次）。 */
    private static boolean reportIgame58(Meta meta, String appId, String action, String authCode,
                                         Map<String, String> headers) throws Exception {
        return reportIgame58Batch(meta, appId, action, authCode, headers, 1, "");
    }

    /** 校验 igame58 行为上报响应：外层 code=200 且内层 data.code="10000"/msg="Success"（兼容 code=0/success=true）。 */
    private static boolean isIgame58Success(String resp) {
        if (resp == null || resp.isEmpty()) {
            return false;
        }
        try {
            JSONObject jo = new JSONObject(resp);
            int code = jo.optInt("code", -1);
            if (code == 200) {
                JSONObject data = jo.optJSONObject("data");
                if (data != null) {
                    return "10000".equals(data.optString("code", ""))
                            || "Success".equalsIgnoreCase(data.optString("msg", ""))
                            || data.optInt("code", -1) == 0;
                }
                return resp.contains("\"10000\"");
            }
            if (code == 0 || jo.optBoolean("success", false)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return resp.contains("\"10000\"") || resp.contains("\"code\":0") || resp.contains("\"success\":true");
    }

    private static String randomAlnum(int length) {
        final String chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(chars.charAt(RANDOM.nextInt(chars.length())));
        }
        return sb.toString();
    }

    /**
     * soulgame（超元火柴人）：ThreeLogin 换 userId → alipay_qg_report_game_action。
     * 签名 oa[26]：{@code md5("S1G20A4I" + 排序后各值拼接).toUpperCase()}，排除 sig/ext。
     */
    private static boolean reportSoulgame(Meta meta, String appId, String action, String authCode,
                                          Map<String, String> headers) throws Exception {
        String loginUrl = tableUrl(appId, "login", 0, "");
        String submitUrl = tableUrl(appId, "submit", 0, "");
        if (loginUrl.isEmpty() || submitUrl.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#soulgame 静态表缺少登录/提交 URL");
            return false;
        }
        Map<String, String> formHeaders = new LinkedHashMap<>(headers);
        formHeaders.put("content-type", "application/x-www-form-urlencoded");
        String deviceId = md5(java.util.UUID.randomUUID().toString().replace("-", ""));
        Map<String, String> login = new LinkedHashMap<>();
        login.put("appkey", meta.appKey);
        login.put("channel", "zhifubao");
        login.put("device_id", deviceId);
        login.put("distinct_id", deviceId);
        login.put("logintype", "qg_alipay");
        login.put("openid", "");
        login.put("token", authCode);
        login.put("ext", "");
        login.put("client_ver", "1.0.0");
        login.put("client_type", "4");
        login.put("sdkLogin", "1");
        login.put("sig", soulgameSig(login));
        String loginResp = postForm(loginUrl, login, formHeaders);
        String userId = findString(loginResp, "userId", "user_id", "uid");
        if (userId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#soulgame 未取到 userId，响应=" + loginResp);
            return false;
        }
        Map<String, String> report = new LinkedHashMap<>();
        report.put("userId", userId);
        report.put("openId", "");
        report.put("action_code", action);
        report.put("action_finish_channel", meta.channel);
        report.put("action_finish_date", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                java.util.Locale.CHINA).format(new java.util.Date()));
        report.put("out_biz_no", "");
        report.put("sig", soulgameSig(report));
        String resp = postForm(submitUrl, report, formHeaders);
        boolean ok = resp.contains("\"code\":0") || resp.contains("\"success\":true");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /** soulgame 签名：常量前缀 + 排序后各值（排除 sig/ext），md5 后转大写。 */
    private static String soulgameSig(Map<String, String> body) throws Exception {
        StringBuilder sb = new StringBuilder("S1G20A4I");
        for (String key : new java.util.TreeSet<>(body.keySet())) {
            if ("sig".equals(key) || "ext".equals(key)) {
                continue;
            }
            String value = body.get(key);
            sb.append(value == null ? "" : value);
        }
        return md5(sb.toString()).toUpperCase();
    }

    /**
     * qxygame（疯狂旋转模拟器/萌萌闯关达人）：URL 由 GameTask.js 的拼接公式复现，
     * {@code <base><gameId>GetUserId.php} 换 userId → {@code <base><gameId>UpTask.php}。
     * 基础域名（loginUrl/submitUrl）与 gameId 均取自静态表（表值兜底）。
     */
    private static boolean reportQxygame(Meta meta, String appId, String action, String authCode,
                                         Map<String, String> headers) throws Exception {
        String gameId = MiniGameTaskTable.param(appId, "gameId");
        String base = tableUrl(appId, "login", 0, "https://qxygame.zhangle.fun/");
        String submitBase = tableUrl(appId, "submit", 0, "https://qxygame.zhangle.fun/");
        if (gameId.isEmpty() || base.isEmpty() || submitBase.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#qxygame 静态表缺少 gameId/登录域名");
            return false;
        }
        if (!base.endsWith("/")) {
            base += "/";
        }
        if (!submitBase.endsWith("/")) {
            submitBase += "/";
        }
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        JSONObject login = new JSONObject();
        login.put("code", authCode);
        String loginResp = post(base + gameId + "GetUserId.php", login.toString(), jsonHeaders);
        String userId = findString(loginResp, "userId", "uid", "user_id", "uuid", "openid", "open_id", "data");
        if (userId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#qxygame 未取到 userId，响应=" + loginResp);
            return false;
        }
        String alipayUserId = ApplicationHook.getUserId();
        if (alipayUserId == null || alipayUserId.isEmpty()) {
            alipayUserId = UserIdMap.getCurrentUid();
        }
        JSONObject report = new JSONObject();
        report.put("action_finish_date", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                Locale.CHINA).format(new Date()));
        report.put("uuid", userId);
        report.put("alipay_user_id", alipayUserId == null ? "" : alipayUserId);
        report.put("action_code", action);
        report.put("channel", meta.channel);
        String resp = post(submitBase + gameId + "UpTask.php", report.toString(), jsonHeaders);
        boolean ok = resp.contains("\"code\":0") || resp.contains("\"success\":true");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /**
     * mihuangame（赵云与阿斗）：user/login 取 authentication →
     * alipay/submit 上报 action_code（token 放请求头 authentication）。
     */
    private static boolean reportMihuangame(Meta meta, String appId, String action, String authCode,
                                            Map<String, String> headers) throws Exception {
        String loginUrl = MiniGameTaskTable.param(appId, "loginUrl");
        String submitUrl = MiniGameTaskTable.param(appId, "submitUrl");
        String channelAppId = MiniGameTaskTable.param(appId, "channelAppId");
        if (loginUrl.isEmpty() || submitUrl.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#mihuangame 静态表缺少 loginUrl/submitUrl");
            return false;
        }
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        String loginResp = post(loginUrl, mihuangameLoginBody(authCode, channelAppId), jsonHeaders);
        String token = findString(loginResp, "authentication");
        if (token.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#mihuangame 未取到 authentication，响应=" + loginResp);
            return false;
        }
        Map<String, String> submitHeaders = new LinkedHashMap<>(jsonHeaders);
        submitHeaders.put("authentication", token);
        String resp = post(submitUrl, mihuangameSubmitBody(action, meta.channel,
                System.currentTimeMillis()), submitHeaders);
        String trimmed = resp == null ? "" : resp.trim();
        boolean ok = trimmed.isEmpty() || trimmed.equals("{}") || trimmed.contains("\"code\":0");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /**
     * tuyoo（三国冰河时代/次神：光之觉醒）：只做厂商登录，不做行为上报。
     * 该 SDK 无「厂商→平台」的行为上报接口，进度只在游戏自身 biLog/WebSocket 内。
     */
    private static boolean loginTuyoo(Meta meta, String appId, String authCode,
                                      Map<String, String> headers) throws Exception {
        String loginUrl = MiniGameTaskTable.param(appId, "loginUrl");
        String sdkAppId = MiniGameTaskTable.param(appId, "sdkAppId");
        if (loginUrl.isEmpty() || sdkAppId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#tuyoo 静态表缺少 loginUrl/sdkAppId");
            return false;
        }
        String clientId = MiniGameTaskTable.param(appId, "clientId");
        if (clientId.isEmpty()) {
            clientId = "H5_5.0_tyGuest,tyAccount.alipay.0-hall" + sdkAppId + ".aliminigame";
        }
        String deviceId = randomHex(32).toUpperCase(Locale.ROOT);
        JSONObject sceneParam = new JSONObject();
        sceneParam.put("channel", meta.channel);
        Map<String, String> params = new LinkedHashMap<>();
        params.put("ali_appId", appId);
        params.put("ali_authcode", authCode);
        params.put("appId", sdkAppId);
        params.put("gameId", sdkAppId);
        params.put("clientId", clientId);
        params.put("snsId", "ali.cn.minigame:" + authCode);
        params.put("uuid", deviceId);
        params.put("original_deviceid", deviceId);
        params.put("osName", "Android");
        params.put("os_version", Build.VERSION.RELEASE);
        params.put("phone_model", Build.MODEL);
        params.put("k1", "v1");
        params.put("sdk_device_brand", Build.BRAND);
        params.put("sdk_origin_device_level_info", "high");
        params.put("sdk_session_id", randomHex(32).toUpperCase(Locale.ROOT));
        params.put("sdk_login_track_id", randomHex(32).toUpperCase(Locale.ROOT));
        params.put("scene_param", Base64.encodeToString(
                sceneParam.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        String resp = postForm(loginUrl, params, headers);
        boolean ok = resp.contains("\"code\":0") || resp.contains("authorCode");
        Log.i("游戏任务🎮厂商登录[" + meta.name + "]#tuyoo 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        if (ok) {
            Log.record("游戏任务🎮厂商登录[" + meta.name + "]#tuyoo 成功");
        } else {
            Log.i("游戏任务🎮厂商登录[" + meta.name + "]#tuyoo 失败");
        }
        return ok;
    }

    /**
     * yxmys（英雄没有闪）：gzyxnetwork SDK 的 quickAppEnter 登录（js_code 为支付宝授权码）。
     * 进游/登录上报走 ca=game_login_report，无通关类上报接口。
     */
    private static boolean loginYxmys(Meta meta, String appId, String authCode,
                                      Map<String, String> headers) throws Exception {
        String loginUrl = MiniGameTaskTable.param(appId, "loginUrl");
        String cgameId = MiniGameTaskTable.param(appId, "cgame_id");
        if (loginUrl.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#yxmys 静态表缺少 loginUrl");
            return false;
        }
        JSONObject wxParam = new JSONObject();
        wxParam.put("channel", meta.channel);
        Map<String, String> params = new LinkedHashMap<>();
        if (!cgameId.isEmpty()) {
            params.put("c_game_id", cgameId);
        }
        params.put("guid", UUID.randomUUID().toString());
        params.put("js_code", authCode);
        params.put("wx_param", wxParam.toString());
        String resp = postForm(loginUrl, params, headers);
        boolean ok = resp.contains("\"code\":1") || resp.contains("app_ext");
        Log.i("游戏任务🎮厂商登录[" + meta.name + "]#yxmys 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        if (ok) {
            Log.record("游戏任务🎮厂商登录[" + meta.name + "]#yxmys 成功");
        } else {
            Log.i("游戏任务🎮厂商登录[" + meta.name + "]#yxmys 失败");
        }
        return ok;
    }

    /** dianli100（农场对对碰）：farm/openid 登录 → farm/action/report，上报重新取 authCode。 */
    private static boolean reportDianli100(Meta meta, String appId, String action, String authCode,
                                           Map<String, String> headers) throws Exception {
        String gameId = MiniGameTaskTable.param(appId, "gameId");
        String base = tableUrl(appId, "login", 0, "https://alifunc.dianli100.com/majiang/alipay/")
                + (gameId.isEmpty() ? "farm" : gameId);
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        JSONObject login = new JSONObject();
        login.put("authCode", authCode);
        String loginResp = post(base + "/openid", login.toString(), jsonHeaders);
        String openId = findString(loginResp, "data");
        if (openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#dianli100 未取到 openid，响应=" + loginResp);
            return false;
        }
        // 每个动作上报都带一个刚生成的新 authCode，与登录时不同
        String reportCode = AuthCodeHelper.getAuthCode(appId);
        if (reportCode == null || reportCode.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#dianli100 上报取不到授权码");
            return false;
        }
        JSONObject report = new JSONObject();
        report.put("authCode", reportCode);
        report.put("channel", meta.channel);
        report.put("actionCode", action);
        String submitBase = tableUrl(appId, "submit", 0, "https://alifunc.dianli100.com/majiang/alipay/")
                + (gameId.isEmpty() ? "farm" : gameId);
        String resp = post(submitBase + "/action/report", report.toString(), jsonHeaders);
        // 成功格式 {"code":200,"msg":"success","data":...}
        boolean ok = resp.contains("\"code\":200");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + " openid=" + openId);
        logReportResult(meta, ok);
        return ok;
    }

    /**
     * d3games（泡泡龙王国/森林环游记等）：api/login 一次性换 uid+token+openid，
     * 随后复用 token 循环 n 次提交 ali/incrementgameaction/submit。
     * 签名 md5(按 key 排序拼接 k=v（无分隔符，排除 ver/sign/空值/"0" 值）+ appKey)，
     * 密钥即静态表 appKey；ver 取静态表 param（缺省沿用 2.0.1）。
     */
    private static boolean reportD3gamesBatch(Meta meta, String appId, String action, String authCode,
                                              Map<String, String> headers, int n, String listTitle) throws Exception {
        String host = MiniGameTaskTable.param(appId, "reportHost");
        if (host.isEmpty()) {
            host = "api-slhyj.d3games.com";
        }
        String base = "https://" + host + "/api";
        String loginUrl = tableUrl(appId, "login", 0, base + "/login");
        String submitUrl = tableUrl(appId, "submit", 0, base + "/ali/incrementgameaction/submit");
        String gameId = MiniGameTaskTable.param(appId, "gameId");
        String ver = MiniGameTaskTable.param(appId, "ver");
        if (ver.isEmpty()) {
            ver = "2.0.1";
        }
        Map<String, String> formHeaders = new LinkedHashMap<>(headers);
        formHeaders.put("content-type", "application/x-www-form-urlencoded");
        // 登录：body 是 JSON 字符串，但 content-type 为 form-urlencoded
        Map<String, String> loginParams = new LinkedHashMap<>();
        loginParams.put("ver", ver);
        loginParams.put("gameid", gameId);
        loginParams.put("appid", appId);
        loginParams.put("sign_type", "md5");
        loginParams.put("time_stamp", String.valueOf(System.currentTimeMillis() / 1000));
        loginParams.put("channel", meta.channel);
        loginParams.put("model", Build.MODEL);
        loginParams.put("version", alipayVersion());
        loginParams.put("system", Build.VERSION.RELEASE);
        loginParams.put("platform", "Android");
        loginParams.put("shareuid", "0");
        loginParams.put("scene", "0");
        loginParams.put("sharekey", "");
        loginParams.put("shareid", "0");
        loginParams.put("clue_token", "");
        loginParams.put("creative_id", "");
        loginParams.put("advertister_id", "");
        loginParams.put("request_id", "");
        loginParams.put("code", authCode);
        JSONObject login = new JSONObject();
        for (Map.Entry<String, String> entry : loginParams.entrySet()) {
            if ("shareuid".equals(entry.getKey())) {
                login.put(entry.getKey(), 0);
            } else {
                login.put(entry.getKey(), entry.getValue());
            }
        }
        login.put("sign", d3Sign(loginParams, meta.appKey));
        String loginResp = post(loginUrl, login.toString(), formHeaders);
        String uid = findString(loginResp, "uid");
        String openId = findString(loginResp, "openid");
        String token = findString(loginResp, "token");
        if (uid.isEmpty() || token.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#d3games 登录未取到 uid/token，响应=" + loginResp);
            return false;
        }
        // 上报：uid 是数字，openid 是支付宝 UID，time_stamp 单位秒
        int okCount = 0;
        for (int i = 0; i < n; i++) {
            Map<String, String> reportParams = new LinkedHashMap<>();
            reportParams.put("ver", ver);
            reportParams.put("gameid", gameId);
            reportParams.put("appid", appId);
            reportParams.put("sign_type", "md5");
            reportParams.put("time_stamp", String.valueOf(System.currentTimeMillis() / 1000));
            reportParams.put("action_code", action);
            reportParams.put("action_finish_channel", meta.channel);
            reportParams.put("uid", uid);
            reportParams.put("openid", openId);
            reportParams.put("token", token);
            JSONObject report = new JSONObject();
            for (Map.Entry<String, String> entry : reportParams.entrySet()) {
                if ("uid".equals(entry.getKey())) {
                    report.put(entry.getKey(), Long.parseLong(entry.getValue()));
                } else {
                    report.put(entry.getKey(), entry.getValue());
                }
            }
            report.put("sign", d3Sign(reportParams, meta.appKey));
            String resp = post(submitUrl, report.toString(), formHeaders);
            // 成功格式 {"code":"0","msg":"成功","servertime":...}（code 是字符串）
            boolean once = resp.contains("\"code\":\"0\"");
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + " 结果=" + (once ? "成功" : "失败，响应=" + resp));
            if (!once) {
                logReportResult(meta, false);
                break;
            }
            okCount++;
            if (!listTitle.isEmpty()) {
                MessageUtil.logByTaskList(listTitle, "游戏任务💥厂商上报[" + meta.name + "]"
                        + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "") + " 成功");
            }
            if (i + 1 < n) {
                Thread.sleep(400);
            }
        }
        if (okCount > 0) {
            logReportResult(meta, true);
        }
        return okCount == n;
    }

    /** 兼容 switch 默认入口：转发至 {@link #reportD3gamesBatch}（单次）。 */
    private static boolean reportD3games(Meta meta, String appId, String action, String authCode,
                                         Map<String, String> headers) throws Exception {
        return reportD3gamesBatch(meta, appId, action, authCode, headers, 1, "");
    }

    /** flysheeep：get_ali_token 换 token/openid → ali_submit_v3。 */
    private static boolean reportFlysheep(Meta meta, String appId, String action, String authCode,
                                          Map<String, String> headers) throws Exception {
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json");
        JSONObject login = new JSONObject();
        login.put("appid", appId);
        login.put("token_type", 1);
        login.put("code", authCode);
        String loginResp = post(tableUrl(appId, "login", 0,
                "https://api.flysheeep.com/api/tapaway/get_ali_token"), login.toString(), jsonHeaders);
        String token = findString(loginResp, "access_token", "token");
        String openId = findString(loginResp, "open_id", "openId");
        String userId = findString(loginResp, "user_id", "userId");
        if (token.isEmpty() || openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#flysheeep 登录未取到 token/openid，响应=" + loginResp);
            return false;
        }
        JSONObject report = new JSONObject();
        report.put("appid", appId);
        report.put("openid", openId);
        report.put("action_code", action);
        report.put("action_finish_channel", meta.channel);
        if (!userId.isEmpty()) {
            report.put("user_id", userId);
        }
        report.put("token", token);
        report.put("biz_no", openId + "_" + action + "_" + System.currentTimeMillis());
        String resp = post(tableUrl(appId, "submit", 0,
                "https://api.flysheeep.com/api/ali/ali_submit_v3"), report.toString(), jsonHeaders);
        boolean ok = new JSONObject(resp).optInt("code", -1) == 200;
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /**
     * tomato（时尚百货城）：initDevices → merge/v3/login/inland/zfbMiniGame 换 channelUserId
     * → init/platform/event/push。
     * 签名 md5(全部字段（除 sign）按 key 排序 k=v 用 & 连接（含空值，值不编码）+ secret)。
     */
    private static boolean reportTomato(Meta meta, String appId, String action, String authCode,
                                        Map<String, String> headers) throws Exception {
        String base = "https://ssbhc-minigame-sdk.tomatogames.com";
        String initUrl = tableUrl(appId, "login", 0, base + "/init/v2/sdk/initDevices");
        String pushUrl = tableUrl(appId, "submit", 0, base + "/init/platform/event/push");
        String secret = MiniGameTaskTable.param(appId, "secret");
        String gameId = MiniGameTaskTable.param(appId, "gameId");
        String platformKey = MiniGameTaskTable.param(appId, "platformKey");
        String sdkChannel = MiniGameTaskTable.param(appId, "sdkChannel");
        String cid = MiniGameTaskTable.param(appId, "cid");
        String uuid = deviceUuid();
        String gid = String.format(Locale.ROOT, "%010d-%d",
                (RANDOM.nextLong() & Long.MAX_VALUE) % 10000000000L, System.currentTimeMillis());
        // 设备/渠道基础字段（initDevices / login / push 共用）
        Map<String, String> base2 = new LinkedHashMap<>();
        base2.put("advertisingId", uuid);
        base2.put("androidId", uuid);
        base2.put("channel", sdkChannel);
        base2.put("cid", cid);
        base2.put("device_no", uuid);
        base2.put("gameId", gameId);
        base2.put("gid", gid);
        base2.put("idfa", uuid);
        base2.put("idfv", uuid);
        base2.put("imei", uuid);
        base2.put("ip", "");
        base2.put("mac", "");
        base2.put("model", Build.MODEL);
        base2.put("network_type", "4g");
        base2.put("oaid", uuid);
        base2.put("sdk_version", "1.0.0");
        base2.put("type", "0");
        base2.put("udid", alipayVersion());
        base2.put("version", "1.0.171");
        // 1) initDevices
        Map<String, String> initParams = new LinkedHashMap<>(base2);
        initParams.put("afContent", "");
        initParams.put("channelType", "1");
        initParams.put("extension", new JSONObject()
                .put("miniprogram", new JSONObject().put("zfb_uid", uuid)).toString());
        initParams.put("sign", tomatoSign(initParams, secret));
        String initResp = postForm(initUrl, initParams, headers);
        if (!initResp.contains("\"code\":\"1\"")) {
            Log.i("游戏任务⏭️[" + meta.name + "]#tomato initDevices 失败，响应=" + initResp);
            return false;
        }
        // 2) zfbMiniGame 登录（extension 里塞 authCode）
        Map<String, String> loginParams = new LinkedHashMap<>(base2);
        loginParams.put("channelType", "1");
        loginParams.put("extSdkData", new JSONObject().put("source", new JSONObject()
                .put("platform", "my").put("ext", new JSONObject())).toString());
        loginParams.put("extension", new JSONObject().put("loginMode", "99")
                .put("extension", new JSONObject()
                        .put("miniprogram", new JSONObject().put("zfb_uid", uuid)))
                .put("code", authCode).toString());
        loginParams.put("method", "");
        loginParams.put("sign", tomatoSign(loginParams, secret));
        String loginResp = postForm(base + "/merge/v3/login/inland/zfbMiniGame", loginParams, headers);
        String channelUserId = findString(loginResp, "channelUserId");
        if (channelUserId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#tomato 登录未取到 channelUserId，响应=" + loginResp);
            return false;
        }
        // 3) event/push（JSON 请求体；pushParams 是 JSON 字符串，openId=channelUserId）
        String pushParams = new JSONObject()
                .put("eventId", action)
                .put("eventFinishChannel", meta.channel)
                .put("isCustom", true)
                .put("eventFinishDate", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                        .format(new Date()))
                .put("openId", channelUserId)
                .toString();
        Map<String, String> pushSign = new LinkedHashMap<>(base2);
        pushSign.put("platformKey", platformKey);
        pushSign.put("platformType", "ali");
        pushSign.put("pushParams", pushParams);
        JSONObject push = new JSONObject();
        for (Map.Entry<String, String> entry : pushSign.entrySet()) {
            push.put(entry.getKey(), entry.getValue());
        }
        push.put("sign", tomatoSign(pushSign, secret));
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        String resp = post(pushUrl, push.toString(), jsonHeaders);
        // 成功格式 {"code":"1","msg":"成功","data":null}（code 是字符串）
        boolean ok = resp.contains("\"code\":\"1\"");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败"));
        logReportResult(meta, ok);
        return ok;
    }

    /**
     * flourish（斗破苍穹）：QuickGame/login 换 openid/token → callMethod(incrementGameAction)。
     * 签名为变体 A：排除嵌套字段后按 key 排序，k=v 用 & 连接，末尾直拼 appKey 再 MD5。
     */
    private static boolean reportFlourish(Meta meta, String appId, String action, String authCode,
                                          Map<String, String> headers) throws Exception {
        String loginUrl = tableUrl(appId, "login", 0, "https://sdk.flourish-fs.com/QuickGame/login");
        String submitUrl = tableUrl(appId, "submit", 0, "https://sdk.flourish-fs.com/QuickGame/callMethod");
        String appKey = MiniGameTaskTable.param(appId, "appKey");
        if (appKey.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#flourish 缺 appKey（表 param），跳过");
            return false;
        }
        String userId = ApplicationHook.getUserId();
        if (userId == null || userId.isEmpty()) {
            userId = UserIdMap.getCurrentUid();
        }
        if (userId == null || userId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#flourish 未取到支付宝 UID，跳过");
            return false;
        }
        String launchOptions = new JSONObject().put("channel", meta.channel).toString();
        Map<String, String> loginParams = new LinkedHashMap<>();
        loginParams.put("c_id", "1");
        loginParams.put("game_id", "192");
        loginParams.put("game_version", "1.0.0");
        loginParams.put("sdk_version", "1.1.2");
        loginParams.put("agent_id", "1001");
        loginParams.put("site_id", "10001");
        loginParams.put("sdk_channel", "qg_alipay");
        loginParams.put("brand", "");
        loginParams.put("model", Build.MANUFACTURER + " " + Build.MODEL);
        loginParams.put("os_type", "android");
        loginParams.put("is_quick_game", "1");
        loginParams.put("device", "qg_" + md5(userId));
        loginParams.put("timestamp", String.valueOf(System.currentTimeMillis() / 1000));
        loginParams.put("timezone", "Asia/Shanghai");
        loginParams.put("utctime", "UTC+8");
        loginParams.put("launch_options", launchOptions);
        loginParams.put("channel_params", new JSONObject().put("code", authCode).toString());
        loginParams.put("sign", flourishSign(loginParams, appKey));
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        String loginResp = post(loginUrl, flourishJson(loginParams).toString(), jsonHeaders);
        String openId = findString(loginResp, "openid");
        String accessToken = findString(loginResp, "access_token");
        String refreshToken = findString(loginResp, "refresh_token");
        String uid = findString(loginResp, "uid");
        String uname = findString(loginResp, "uname");
        if (!loginResp.contains("\"code\":0") || openId.isEmpty() || accessToken.isEmpty() || uid.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#flourish 登录未取到 openid/token，响应=" + loginResp);
            return false;
        }

        JSONObject event = new JSONObject();
        event.put("launch_options", new JSONObject().put("channel", meta.channel));
        event.put("event", "alipay_game_action");
        event.put("role_id", "21045803606873136");
        event.put("role_name", "铁匠铺霜归墟");
        event.put("power", "1669");
        event.put("action_code", action);
        event.put("level", 1);
        event.put("server_id", "4900108");
        event.put("server_name", "冰爽一区70服");
        event.put("role_level", 1);
        event.put("combat_power", "1669");

        Map<String, String> reportParams = new LinkedHashMap<>(loginParams);
        reportParams.remove("sign");
        reportParams.remove("launch_options");
        reportParams.put("timestamp", String.valueOf(System.currentTimeMillis() / 1000));
        reportParams.put("access_token", accessToken);
        reportParams.put("refresh_token", refreshToken);
        reportParams.put("openid", openId);
        reportParams.put("uid", uid);
        reportParams.put("uname", uname);
        reportParams.put("method", "incrementGameAction");
        reportParams.put("channel_params", event.toString());
        reportParams.put("sign", flourishSign(reportParams, appKey));
        Map<String, String> reportHeaders = baseHeaders(meta, appId);
        reportHeaders.put("content-type", "application/json; charset=utf-8");
        String resp = post(submitUrl, flourishJson(reportParams).toString(), reportHeaders);
        boolean ok = resp.contains("\"code\":0");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /**
     * devourad 协议登录（任务列表与游戏中心共用）：MD5(appid + secret + code) 换 open_id。
     * secretField=true 时登录体额外携带 secret（游戏中心口径），否则不带（任务列表口径）。
     * 返回登录响应原文，由调用方判定成功与取字段。
     */
    public static String devouradLogin(String appId, String secret, String authCode,
                                       Map<String, String> headers, boolean secretField) throws Exception {
        String loginUrl = tableUrl(appId, "login", 0, "https://api.devourad.com/alipay/gameLogin");
        JSONObject login = new JSONObject();
        login.put("appid", appId);
        if (secretField) {
            login.put("secret", secret);
        }
        login.put("code", authCode);
        login.put("sign", md5(appId + secret + authCode));
        return post(loginUrl, login.toString(), headers);
    }

    /**
     * devourad 协议单次行为上报（任务列表与游戏中心共用）：
     * 签名 MD5(appid + secret + action + channel + outBizNo + openId)。
     * 返回上报响应原文，由调用方判定成功。
     */
    public static String devouradSubmit(String appId, String secret, String channel, String action,
                                        String openId, Map<String, String> headers) throws Exception {
        String submitUrl = tableUrl(appId, "submit", 0, "https://api.devourad.com/alipay/gameReport");
        String outBizNo = md5(UUID.randomUUID().toString());
        JSONObject report = new JSONObject();
        report.put("appid", appId);
        report.put("action_code", action);
        report.put("action_finish_channel", channel);
        report.put("open_id", openId);
        report.put("out_biz_no", outBizNo);
        report.put("sign", md5(appId + secret + action + channel + outBizNo + openId));
        return post(submitUrl, report.toString(), headers);
    }

    /** devourad：alipay/gameLogin → gameReport，MD5(appid + appSecret + 参数直拼)。 */
    private static boolean reportDevourad(Meta meta, String appId, String action, String authCode,
                                          Map<String, String> headers) throws Exception {
        String secret = MiniGameTaskTable.param(appId, "appKey");
        if (secret.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#devourad 缺 appKey（表 param），跳过");
            return false;
        }
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        String loginResp = devouradLogin(appId, secret, authCode, jsonHeaders, false);
        String openId = findString(loginResp, "open_id", "openid");
        if (openId.isEmpty() || !loginResp.contains("\"code\":1")) {
            Log.i("游戏任务⏭️[" + meta.name + "]#devourad 登录失败，响应=" + loginResp);
            return false;
        }
        String resp = devouradSubmit(appId, secret, meta.channel, action, openId, jsonHeaders);
        boolean ok = resp.contains("\"code\":1");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /** microfun（浪漫餐厅）：getDeviceInfo 换 openid → uploadActionNew，无签名。
     *  静态表标注 loginMethod=GET（code 走 query），实测服务端对 POST JSON 体不敏感，
     *  故按表优先 GET ?code=，未取到 openid 再回退 POST JSON（同一 code，失败的兑换不消耗它）。 */
    private static boolean reportMicrofun(Meta meta, String appId, String action, String authCode,
                                          Map<String, String> headers) throws Exception {
        String path = MiniGameTaskTable.param(appId, "path");
        if (path.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#microfun 缺 path（表 param），跳过");
            return false;
        }
        String loginUrl = tableUrl(appId, "login", 0,
                "https://xyx-txeo.cliapi.microfun.cn/zhifubao/getDeviceInfo/" + path);
        String submitUrl = tableUrl(appId, "submit", 0,
                "https://xyx-txeo.cliapi.microfun.cn/zhifubao/uploadActionNew/" + path);
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        String loginResp = "";
        String openId = "";
        if ("GET".equalsIgnoreCase(MiniGameTaskTable.param(appId, "loginMethod"))) {
            String sep = loginUrl.contains("?") ? "&" : "?";
            try {
                loginResp = request("GET", loginUrl + sep + "code="
                        + URLEncoder.encode(authCode, "UTF-8"), null, headers);
                openId = findString(loginResp, "openid", "open_id");
            } catch (Throwable t) {
                Log.i("游戏任务⏭️[" + meta.name + "]#microfun GET 登录异常: " + t);
            }
        }
        if (openId.isEmpty()) {
            JSONObject login = new JSONObject();
            login.put("code", authCode);
            loginResp = post(loginUrl, login.toString(), jsonHeaders);
            openId = findString(loginResp, "openid", "open_id");
        }
        if (openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#microfun 登录未取到 openid，响应=" + loginResp);
            return false;
        }
        Map<String, String> report = new LinkedHashMap<>();
        report.put("action_finish_date", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                .format(new Date()));
        report.put("open_id", openId);
        report.put("action_code", action);
        report.put("action_finish_channel", meta.channel);
        String resp = postForm(submitUrl, report, headers);
        boolean ok = resp.contains("\"code\":\"10000\"");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /**
     * yigomob（消消小能手）：aliLogin 表单换 open_id → event 表单上报 incrementgameaction。
     * appkey 取自静态表 param；事件时间/安装时间按现行时间格式化，uuid 每次随机。
     */
    private static boolean reportYigomob(Meta meta, String appId, String action, String authCode,
                                         Map<String, String> headers) throws Exception {
        String appKey = MiniGameTaskTable.param(appId, "appKey");
        if (appKey.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#yigomob 缺 appKey（表 param），跳过");
            return false;
        }
        String loginUrl = tableUrl(appId, "login", 0,
                "https://bi-api.yigomob.com/api/v1/dygame/aliLogin");
        String submitUrl = tableUrl(appId, "submit", 0,
                "https://bi-api.yigomob.com/api/v1/dygame/event");
        Map<String, String> login = new LinkedHashMap<>();
        login.put("appid", appId);
        login.put("code", authCode);
        login.put("appkey", appKey);
        String loginResp = postForm(loginUrl, login, headers);
        String openId = findString(loginResp, "open_id", "openid");
        if (openId.isEmpty() || !loginResp.contains("\"code\":200")) {
            Log.i("游戏任务⏭️[" + meta.name + "]#yigomob 登录失败，响应=" + loginResp);
            return false;
        }
        String alipayVersion = "";
        try {
            alipayVersion = ApplicationHook.getAlipayVersion().getVersionString();
        } catch (Throwable ignored) {
        }
        String now = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
        JSONObject eventParam = new JSONObject();
        eventParam.put("appid", appId);
        eventParam.put("action_code", action);
        eventParam.put("action_finish_channel", meta.channel);
        Map<String, String> report = new LinkedHashMap<>();
        report.put("app_channel", "alipay");
        report.put("app_init_channel", "alipay");
        report.put("app_version", alipayVersion);
        report.put("appkey", appKey);
        report.put("clickid", "");
        report.put("device_model", Build.MODEL);
        report.put("uuid", UUID.randomUUID().toString());
        report.put("event_id", "incrementgameaction");
        report.put("network_type", "5G");
        report.put("openid", openId);
        report.put("projectid", "");
        report.put("event_param", eventParam.toString());
        report.put("event_time", now);
        report.put("install_time", now);
        report.put("os_type", "Android");
        report.put("os_version", Build.VERSION.RELEASE);
        report.put("promotionid", "");
        report.put("sdk_version", alipayVersion);
        String resp = postForm(submitUrl, report, headers);
        boolean ok = resp.contains("\"code\":200");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /**
     * moyangmoyang（森林改造计划）：无登录接口，直接以当前支付宝 UID 作为 open_id 表单上报。
     * 服务端成功返回空 JSON（Content-Length=2），按非错误响应判定成功。
     */
    private static boolean reportMoyangmoyang(Meta meta, String appId, String action, String authCode,
                                              Map<String, String> headers) throws Exception {
        String uid = UserIdMap.getCurrentUid();
        if (uid == null || uid.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#moyangmoyang 缺当前支付宝 UID，跳过");
            return false;
        }
        String submitUrl = tableUrl(appId, "submit", 0,
                "https://slgz-ali.moyangmoyang.com/alipay/reportData.php");
        Map<String, String> report = new LinkedHashMap<>();
        report.put("open_id", uid);
        report.put("action_code", action);
        report.put("action_finish_channel", meta.channel);
        String resp = postForm(submitUrl, report, headers);
        String lower = resp == null ? "" : resp.toLowerCase(Locale.ROOT);
        boolean ok = !lower.contains("error") && !lower.contains("exception")
                && !lower.contains("fail") && !lower.contains("失败");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /**
     * landintheair（疯狂爱消除）：openid/zfb 换 openId → alipay/gameaction 上报。
     * 静态表标注登录 GET（原包把 JSON 体放在 GET 请求里），此实现优先 POST JSON，
     * 未取到 openId 再回退 GET ?appId=&code=（同一 code，失败兑换不消耗）。
     */
    private static boolean reportLandintheair(Meta meta, String appId, String action, String authCode,
                                              Map<String, String> headers) throws Exception {
        String loginUrl = tableUrl(appId, "login", 0,
                "https://service.landintheair.com/game/api/openid/zfb");
        String submitUrl = tableUrl(appId, "submit", 0,
                "https://service.landintheair.com/game/api/alipay/gameaction");
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        String loginResp = "";
        String openId = "";
        JSONObject login = new JSONObject();
        login.put("appId", appId);
        login.put("code", authCode);
        try {
            loginResp = post(loginUrl, login.toString(), jsonHeaders);
            openId = findString(loginResp, "openId", "open_id", "openid");
        } catch (Throwable t) {
            Log.i("游戏任务⏭️[" + meta.name + "]#landintheair POST 登录异常: " + t);
        }
        if (openId.isEmpty()) {
            String sep = loginUrl.contains("?") ? "&" : "?";
            try {
                loginResp = request("GET", loginUrl + sep
                        + "appId=" + URLEncoder.encode(appId, "UTF-8")
                        + "&code=" + URLEncoder.encode(authCode, "UTF-8"), null, jsonHeaders);
                openId = findString(loginResp, "openId", "open_id", "openid");
            } catch (Throwable t) {
                Log.i("游戏任务⏭️[" + meta.name + "]#landintheair GET 登录异常: " + t);
            }
        }
        if (openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#landintheair 登录未取到 openId，响应=" + loginResp);
            return false;
        }
        JSONObject report = new JSONObject();
        report.put("actionCode", action);
        report.put("actionChannel", meta.channel);
        report.put("appId", appId);
        report.put("openId", openId);
        String resp = post(submitUrl, report.toString(), jsonHeaders);
        boolean ok = resp.contains("\"errCode\":0") && resp.contains("\"code\":\"10000\"");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /**
     * maoyumeng（密室出逃）：getIdKey 换 open_id → incrementGameAction。
     * 请求头 timestamp（毫秒）+ sign：
     * sign = SHA1(signPrefix + 参数值按 buildData 顺序直拼 + signKey + timestamp)。
     * 登录参数顺序 type,code；上报参数顺序 actionCode,actionFinishChannel,openId。
     */
    private static boolean reportMaoyumeng(Meta meta, String appId, String action, String authCode,
                                           Map<String, String> headers) throws Exception {
        String prefix = MiniGameTaskTable.param(appId, "signPrefix");
        String key = MiniGameTaskTable.param(appId, "signKey");
        if (prefix.isEmpty() || key.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#maoyumeng 缺 signPrefix/signKey（表 param），跳过");
            return false;
        }
        String loginUrl = tableUrl(appId, "login", 0,
                "https://www.maoyumeng.club/api/interface/open/getIdKey");
        String submitUrl = tableUrl(appId, "submit", 0,
                "https://www.maoyumeng.club/api/interface/alipay/incrementGameAction");
        String ts = String.valueOf(System.currentTimeMillis());
        Map<String, String> loginHeaders = new LinkedHashMap<>(headers);
        loginHeaders.put("content-type", "application/json; charset=utf-8");
        loginHeaders.put("timestamp", ts);
        loginHeaders.put("sign", sha1(prefix + appId + authCode + key + ts));
        JSONObject login = new JSONObject();
        login.put("type", appId);
        login.put("code", authCode);
        String loginResp = "";
        String openId = "";
        try {
            loginResp = post(loginUrl, login.toString(), loginHeaders);
            openId = maoyumengOpenId(loginResp);
        } catch (Throwable t) {
            Log.i("游戏任务⏭️[" + meta.name + "]#maoyumeng POST 登录异常: " + t);
        }
        if (openId.isEmpty()) {
            String sep = loginUrl.contains("?") ? "&" : "?";
            try {
                loginResp = request("GET", loginUrl + sep
                        + "type=" + URLEncoder.encode(appId, "UTF-8")
                        + "&code=" + URLEncoder.encode(authCode, "UTF-8"), null, loginHeaders);
                openId = maoyumengOpenId(loginResp);
            } catch (Throwable t) {
                Log.i("游戏任务⏭️[" + meta.name + "]#maoyumeng GET 登录异常: " + t);
            }
        }
        if (openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#maoyumeng 登录未取到 open_id，响应=" + loginResp);
            return false;
        }
        String submitTs = String.valueOf(System.currentTimeMillis());
        Map<String, String> submitHeaders = new LinkedHashMap<>(headers);
        submitHeaders.put("content-type", "application/json; charset=utf-8");
        submitHeaders.put("timestamp", submitTs);
        submitHeaders.put("sign", sha1(prefix + action + meta.channel + openId + key + submitTs));
        JSONObject report = new JSONObject();
        report.put("actionCode", action);
        report.put("actionFinishChannel", meta.channel);
        report.put("openId", openId);
        String resp = post(submitUrl, report.toString(), submitHeaders);
        boolean ok = resp.contains("\"code\":\"10000\"");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /** maoyumeng 登录响应的 open_id 在 data 字符串内的支付宝 oauth 结构中。 */
    private static String maoyumengOpenId(String resp) {
        try {
            JSONObject root = new JSONObject(resp);
            String data = root.optString("data");
            if (!data.isEmpty()) {
                JSONObject token = new JSONObject(data)
                        .optJSONObject("alipay_system_oauth_token_response");
                if (token != null) {
                    String openId = token.optString("open_id");
                    if (!openId.isEmpty()) {
                        return openId;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return findString(resp, "open_id");
    }

    /**
     * qufang（农场纸牌塔等）：account/login 换 uid/token → increment/basic。
     * signature = "v3_" + SHA1("qyqf-cocos" + "3" + appid + versionApp + uid + token + t + message)。
     */
    private static boolean reportQufang(Meta meta, String appId, String action, String authCode,
                                        Map<String, String> headers) throws Exception {
        String loginHost = MiniGameTaskTable.param(appId, "loginHost");
        if (loginHost.isEmpty()) {
            loginHost = "login-01.qufang.top";
        }
        String reportHost = MiniGameTaskTable.param(appId, "reportHost");
        if (reportHost.isEmpty()) {
            reportHost = "game-factory-jail-001.qufang.top";
        }
        String versionApp = MiniGameTaskTable.param(appId, "versionApp");
        if (versionApp.isEmpty()) {
            versionApp = "4.4.5";
        }
        Map<String, String> loginHeaders = new LinkedHashMap<>(headers);
        loginHeaders.put("content-type", "application/json; charset=utf-8");
        loginHeaders.put("qy-appid", appId);
        loginHeaders.put("qy-rid", UUID.randomUUID().toString());
        JSONObject systemInfo = new JSONObject();
        systemInfo.put("screenWidth", 1080);
        systemInfo.put("screenHeight", 2400);
        systemInfo.put("windowWidth", 411);
        systemInfo.put("windowHeight", 914);
        systemInfo.put("pixelRatio", 2.625);
        systemInfo.put("model", Build.MODEL);
        systemInfo.put("system", Build.VERSION.RELEASE);
        systemInfo.put("version", alipayVersion());
        systemInfo.put("language", "zh-Hans");
        systemInfo.put("isIphoneXSeries", false);
        JSONObject launchOptions = new JSONObject();
        launchOptions.put("path", "");
        launchOptions.put("query", new JSONObject().put("channel", meta.channel));
        launchOptions.put("referrerInfo", new JSONObject());
        JSONObject hostName = new JSONObject();
        hostName.put("login", loginHost);
        hostName.put("game_factory", reportHost);
        hostName.put("event", "event-jail-001.qufang.top");
        hostName.put("more_game", "moregame.qufang.top");
        hostName.put("static_resources_public", "static-resources-public.qufang.top");
        JSONObject message = new JSONObject();
        message.put("version", 3);
        message.put("versionApp", versionApp);
        message.put("type", "alipay");
        message.put("code", authCode);
        message.put("idx", 0);
        message.put("launchOptions", launchOptions);
        message.put("systemInfo", systemInfo);
        message.put("stored_part", new JSONObject().put("part", new JSONObject().put("syncVersion", 0)));
        message.put("hostName", hostName);
        message.put("res", new JSONObject().put("code", authCode));
        JSONObject login = new JSONObject();
        login.put("version", 3);
        login.put("versionApp", versionApp);
        login.put("platformType", "alipay");
        login.put("appid", appId);
        login.put("t", System.currentTimeMillis());
        login.put("message", message);
        String loginUrl = tableUrl(appId, "login", 0, "https://" + loginHost + "/account/login");
        String submitUrl = tableUrl(appId, "submit", 0,
                "https://" + reportHost + "/platform_service/increment/basic");
        String loginResp = post(loginUrl, login.toString(), loginHeaders);
        String uid = findString(loginResp, "uid");
        String token = findString(loginResp, "token");
        if (!loginResp.contains("\"ok\":1") || uid.isEmpty() || token.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#qufang 登录未取到 uid/token，响应=" + loginResp);
            return false;
        }
        long reportTs = System.currentTimeMillis();
        JSONObject actionMessage = new JSONObject();
        actionMessage.put("action_code", action);
        actionMessage.put("action_finish_channel", meta.channel);
        actionMessage.put("action_finish_time", reportTs);
        String signature = "v3_" + sha1("qyqf-cocos" + "3" + appId + versionApp
                + uid + token + reportTs + qufangMessage(actionMessage));
        JSONObject report = new JSONObject();
        report.put("version", 3);
        report.put("versionApp", versionApp);
        report.put("platformType", "alipay");
        report.put("appid", appId);
        report.put("uid", uid);
        report.put("token", token);
        report.put("t", reportTs);
        report.put("message", actionMessage);
        report.put("signature", signature);
        Map<String, String> reportHeaders = new LinkedHashMap<>(headers);
        reportHeaders.put("content-type", "application/json; charset=utf-8");
        reportHeaders.put("qy-appid", appId);
        reportHeaders.put("qy-rid", UUID.randomUUID().toString());
        reportHeaders.put("qy-uid", uid);
        String resp = post(submitUrl, report.toString(), reportHeaders);
        boolean ok = resp.contains("\"ok\":1");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /** qufang 的 message 签名串：key 字典序、过滤空值、值 URL 编码后用 & 连接。 */
    private static String qufangMessage(JSONObject message) throws Exception {
        JSONArray names = message.names();
        List<String> keys = new ArrayList<>();
        if (names != null) {
            for (int i = 0; i < names.length(); i++) {
                keys.add(names.optString(i));
            }
        }
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            String value = message.optString(key);
            if (value.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(key).append('=')
                    .append(URLEncoder.encode(value, "UTF-8").replace("+", "%20"));
        }
        return sb.toString();
    }

    /**
     * qmhd87（四季物语）：openid → login → report，body 只有 eData。
     * eData = Base64(DES-ECB("cTawb7/c", PKCS#7(Base64(gzip(JSON)))))。
     */
    private static boolean reportQmhd87(Meta meta, String appId, String action, String authCode,
                                        Map<String, String> headers) throws Exception {
        String host = MiniGameTaskTable.param(appId, "reportHost");
        if (host.isEmpty()) {
            host = "game2-sjwy.qmhd87.com";
        }
        String channelCode = MiniGameTaskTable.param(appId, "channelCode");
        if (channelCode.isEmpty()) {
            channelCode = "PA0306";
        }
        String packageName = MiniGameTaskTable.param(appId, "packageName");
        if (packageName.isEmpty()) {
            packageName = "projectA";
        }
        String sdkVersion = MiniGameTaskTable.param(appId, "sdkVersion");
        if (sdkVersion.isEmpty()) {
            sdkVersion = "6.9.7";
        }
        String base = "https://" + host;
        long installId = System.currentTimeMillis();
        String did = "rc" + installId;
        String noise = String.valueOf(100000000 + RANDOM.nextInt(900000000));
        Map<String, String> openidHeaders = qmhdHeaders(headers, did, installId, noise,
                channelCode, packageName, sdkVersion);
        JSONObject openidBody = new JSONObject();
        openidBody.put("eData", qmhdEncrypt(new JSONObject().put("code", authCode).toString()));
        String openidResp = post(tableUrl(appId, "login", 0, base + "/api/v1/ap/openid/"),
                openidBody.toString(), openidHeaders);
        JSONObject openidJson = qmhdJson(openidResp);
        String openId = openidJson == null ? "" : findString(openidJson, "openid", "open_id");
        String token = openidJson == null ? ""
                : findString(openidJson, "token", "authorization", "accessToken", "access_token");
        if (openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#qmhd87 未取到 openid，响应=" + openidResp);
            return false;
        }
        Map<String, String> loginHeaders = qmhdHeaders(headers, openId, installId, noise,
                channelCode, packageName, sdkVersion);
        if (!token.isEmpty()) {
            loginHeaders.put("authorization", "Bearer " + token);
        }
        JSONObject loginPlain = new JSONObject();
        loginPlain.put("type", 6);
        loginPlain.put("account", openId);
        loginPlain.put("extData", new JSONObject());
        JSONObject loginBody = new JSONObject();
        loginBody.put("eData", qmhdEncrypt(loginPlain.toString()));
        String loginResp = post(tableUrl(appId, "login", 1, base + "/api/v1/login/"),
                loginBody.toString(), loginHeaders);
        JSONObject loginJson = qmhdJson(loginResp);
        String loginToken = loginJson == null ? ""
                : findString(loginJson, "token", "authorization", "accessToken", "access_token");
        Map<String, String> reportHeaders = qmhdHeaders(headers, openId, installId, noise,
                channelCode, packageName, sdkVersion);
        String bearer = loginToken.isEmpty() ? token : loginToken;
        if (!bearer.isEmpty()) {
            reportHeaders.put("authorization", "Bearer " + bearer);
        }
        JSONObject reportPlain = new JSONObject();
        reportPlain.put("actionCode", action);
        reportPlain.put("actionFinishAt", System.currentTimeMillis() / 1000);
        reportPlain.put("actionFinishChannel", meta.channel);
        JSONObject reportBody = new JSONObject();
        reportBody.put("eData", qmhdEncrypt(reportPlain.toString()));
        String resp = post(tableUrl(appId, "submit", 0, base + "/api/v1/ap/report/"),
                reportBody.toString(), reportHeaders);
        JSONObject json = qmhdJson(resp);
        boolean ok = json != null && json.optInt("code", -1) == 0;
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    private static Map<String, String> qmhdHeaders(Map<String, String> base, String did, long installId,
                                                   String noise, String channelCode, String packageName,
                                                   String sdkVersion) throws Exception {
        long timestamp = System.currentTimeMillis() / 1000;
        Map<String, String> headers = new LinkedHashMap<>(base);
        headers.put("accept-charset", "UTF-8");
        headers.put("accept", "*/*");
        headers.put("content-type", "application/json; charset=utf-8");
        headers.put("channel", channelCode);
        headers.put("did", did);
        headers.put("install-id", String.valueOf(installId));
        headers.put("lang", "");
        headers.put("noise", noise);
        headers.put("package-name", packageName);
        headers.put("plat", "android");
        headers.put("run-id", String.valueOf(installId));
        headers.put("timestamp", String.valueOf(timestamp));
        headers.put("version", sdkVersion);
        headers.put("sign", md5(channelCode + did + installId + noise + packageName
                + installId + timestamp + sdkVersion + "6KscZatA"));
        return headers;
    }

    /** qmhd87 响应解析：可能是明文 JSON，也可能是 {@code eData} 密文。 */
    private static JSONObject qmhdJson(String response) {
        if (response == null || response.isEmpty()) {
            return null;
        }
        try {
            JSONObject jo = new JSONObject(response);
            String encrypted = jo.optString("eData");
            return encrypted.isEmpty() ? jo : new JSONObject(qmhdDecrypt(encrypted));
        } catch (Throwable ignored) {
        }
        try {
            return new JSONObject(qmhdDecrypt(response));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static final byte[] QMHD_DES_KEY = "cTawb7/c".getBytes(StandardCharsets.UTF_8);

    private static String qmhdEncrypt(String plain) throws Exception {
        String gzipBase64 = Base64.encodeToString(gzip(plain.getBytes(StandardCharsets.UTF_8)),
                Base64.NO_WRAP);
        Cipher cipher = Cipher.getInstance("DES/ECB/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(QMHD_DES_KEY, "DES"));
        return Base64.encodeToString(cipher.doFinal(gzipBase64.getBytes(StandardCharsets.UTF_8)),
                Base64.NO_WRAP);
    }

    private static String qmhdDecrypt(String data) throws Exception {
        Cipher cipher = Cipher.getInstance("DES/ECB/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(QMHD_DES_KEY, "DES"));
        byte[] inner = cipher.doFinal(Base64.decode(data, Base64.DEFAULT));
        String gzipBase64 = new String(inner, StandardCharsets.UTF_8).trim();
        return gunzip(Base64.decode(gzipBase64, Base64.DEFAULT));
    }

    /** lumosfun/gusspro（弓箭手对决）：MiniGameServer 登录 → mini-alipay event/submit。 */
    private static boolean reportLumosfun(Meta meta, String appId, String action, String authCode,
                                          Map<String, String> headers) throws Exception {
        String loginHost = MiniGameTaskTable.param(appId, "loginHost");
        if (loginHost.isEmpty()) {
            loginHost = "azory.lumosfun.com:8525";
        }
        String reportHost = MiniGameTaskTable.param(appId, "reportHost");
        if (reportHost.isEmpty()) {
            reportHost = "gjdz-zfb-def.gusspro.com:15087";
        }
        String loginBase = tableUrl(appId, "login", 0,
                "https://" + loginHost + "/MiniGameServer/minigame/login.do");
        String loginUrl = loginBase + (loginBase.contains("?") ? "&" : "?")
                + "userType=31&appId=" + URLEncoder.encode(appId, "UTF-8")
                + "&code=" + URLEncoder.encode(authCode, "UTF-8");
        String loginResp = request("GET", loginUrl, "", headers);
        String openId = findString(loginResp, "openId", "openid", "open_id");
        if (!loginResp.contains("\"code\":\"0\"") || openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#lumosfun 登录未取到 openId，响应=" + loginResp);
            return false;
        }
        JSONObject report = new JSONObject();
        report.put("openId", openId);
        report.put("eventId", action);
        report.put("EventFinishChannel", meta.channel);
        report.put("AlipayUserId", "");
        report.put("EventFinishDate", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                .format(new Date()));
        report.put("OutBizNo", "SB_" + (System.currentTimeMillis() / 1000));
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        String submitUrl = tableUrl(appId, "submit", 0,
                "https://" + reportHost + "/mini-alipay/event/submit");
        String resp = post(submitUrl, report.toString(), jsonHeaders);
        boolean ok = resp.contains("\"code\":\"0\"");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    private static byte[] gzip(byte[] data) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(data);
        }
        return out.toByteArray();
    }

    private static String gunzip(byte[] data) throws Exception {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(data))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int len;
            while ((len = in.read(buffer)) > 0) {
                out.write(buffer, 0, len);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String sha1(String text) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        return hex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    /** flourish 请求体：数字字段保持 JSON number，其余保持字符串。 */
    private static JSONObject flourishJson(Map<String, String> params) throws Exception {
        JSONObject json = new JSONObject();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if ("c_id".equals(key) || "game_id".equals(key) || "agent_id".equals(key)
                    || "site_id".equals(key) || "is_quick_game".equals(key)) {
                json.put(key, Integer.parseInt(value));
            } else if ("timestamp".equals(key) || "uid".equals(key)) {
                json.put(key, Long.parseLong(value));
            } else {
                json.put(key, value);
            }
        }
        return json;
    }

    /** flourish 变体 A：嵌套 JSON 字符串整体不参与签名，空值字段仍保留。 */
    private static String flourishSign(Map<String, String> params, String appKey) throws Exception {
        List<String> keys = new ArrayList<>(params.keySet());
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            if ("sign".equals(key) || "channel_params".equals(key) || "launch_options".equals(key)
                    || "role_name".equals(key) || "server_name".equals(key) || "goods_name".equals(key)
                    || "extension".equals(key) || "event_params".equals(key)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(key).append('=').append(params.get(key));
        }
        sb.append(appKey);
        return md5(sb.toString());
    }

    /**
     * raiyantway（占城大师，MiniGameServer 框架）：login.do 换 openId → reportGameAction。
     * 上报体为 ENCODE_DATA 加密：明文 {appId,openId,actionCode,actionFinishChannel,outBizNo,
     * actionFinishDate}（算法来自 GameTask.js 的 Ya 函数）。
     * 域名/端口与 userType 走 {@link MiniGameTaskTable} param（loginHost/userType），不硬编码。
     */
    private static boolean reportRaiyantway(Meta meta, String appId, String action, String authCode,
                                            Map<String, String> headers) throws Exception {
        String host = MiniGameTaskTable.param(appId, "loginHost");
        if (host.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#raiyantway 缺 loginHost（表 param），跳过");
            return false;
        }
        String userType = MiniGameTaskTable.param(appId, "userType");
        if (userType.isEmpty()) {
            userType = "31";
        }
        String base = "https://" + host + "/MiniGameServer";
        // 实际为 GET + JSON body（HttpURLConnection 不支持 GET 带 body），按同 content-type 的 POST 发送
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        String loginUrl = tableUrl(appId, "login", 0, base + "/minigame/login.do");
        String submitUrl = tableUrl(appId, "submit", 0, base + "/alipay/reportGameAction");
        String loginResp = post(loginUrl, raiyantwayLoginBody(appId, userType, authCode), jsonHeaders);
        String openId = findString(loginResp, "openId");
        if (!loginResp.contains("\"code\":\"0\"") || openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#raiyantway 登录未取到 openId，响应=" + loginResp);
            return false;
        }
        String plain = raiyantwayPlainBody(appId, openId, action, meta.channel,
                UUID.randomUUID().toString());
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("ENCODE_DATA", raiyantwayEncode(plain));
        String resp = postForm(submitUrl, fields, headers);
        // 成功格式 {"code":"0","msg":"success","data":null}（code 是字符串）
        boolean ok = resp.contains("\"code\":\"0\"");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "\n明文: " + plain + "\n响应: " + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /**
     * raiyantway ENCODE_DATA 加密（GameTask.js Ya 函数）：
     * UTF-8 字节 → 补零至 4 的倍数 → 逐字节 XOR 随机 4 字节 key → 密文拼接 key → base64。
     */
    public static String raiyantwayEncode(String plainJson) {
        byte[] data = plainJson.getBytes(StandardCharsets.UTF_8);
        int pad = (4 - data.length % 4) % 4;
        byte[] key = new byte[4];
        RANDOM.nextBytes(key);
        byte[] out = new byte[data.length + pad + 4];
        for (int i = 0; i < data.length + pad; i++) {
            // 补零段 0 ^ key = key，与显式补零后统一 XOR 等价
            byte b = i < data.length ? data[i] : 0;
            out[i] = (byte) (b ^ key[i % 4]);
        }
        System.arraycopy(key, 0, out, data.length + pad, 4);
        return Base64.encodeToString(out, Base64.NO_WRAP);
    }

    /** tomato 设备标识：androidId/idfa/oaid 等字段同值，进程内生成一次复用。 */
    private static String deviceUuid() {
        if (DEVICE_UUID == null) {
            DEVICE_UUID = java.util.UUID.randomUUID().toString();
        }
        return DEVICE_UUID;
    }

    private static volatile String DEVICE_UUID;

    private static String alipayVersion() {
        try {
            return ApplicationHook.getAlipayVersion().getVersionString();
        } catch (Throwable t) {
            return "";
        }
    }

    /** d3games 签名：按 key 排序拼接 k=v（无分隔符，排除 ver/sign/空值/"0" 值），末尾追加密钥。 */
    private static String d3Sign(Map<String, String> params, String secret) throws Exception {
        List<String> keys = new ArrayList<>(params.keySet());
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            if ("ver".equals(key) || "sign".equals(key)) {
                continue;
            }
            String value = params.get(key);
            if (value == null || value.isEmpty() || "0".equals(value)) {
                continue;
            }
            sb.append(key).append('=').append(value);
        }
        sb.append(secret);
        return md5(sb.toString());
    }

    /** tomato 签名：全部字段（除 sign）按 key 排序 k=v 用 & 连接（含空值），末尾追加密钥。 */
    private static String tomatoSign(Map<String, String> params, String secret) throws Exception {
        List<String> keys = new ArrayList<>(params.keySet());
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            if ("sign".equals(key)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(key).append('=').append(params.get(key));
        }
        sb.append(secret);
        return md5(sb.toString());
    }

    /** 流量学习到的 shryou 账号 uid（key=游戏 code，如 chengzhubiehuangzhang-zfb）。 */
    private static final Map<String, String> SHRYOU_UIDS = new HashMap<>();
    private static final String SHRYOU_UID_PREF = "sesame_shryou_uid";

    /**
     * 从游戏流量里学习 shryou 账号 uid。
     *
     * <p>shryou 的登录链（{@code graph.llewan.com/v5/AliGame/UserReg} →
     * {@code exc.llewan.com/v5/GameUser/Auth}）请求体是 SDK 私有加密（{@code St_EgxMV_} 前缀），
     * 无法自行构造；但游戏自己上报 {@code docking/lewan/aliReport} 时带的是明文 uid，
     * 这里把 game→uid 记下来，同一账号之后即可自动补报。
     */
    public static void observeTraffic(String url, String body) {
        try {
            if (url == null || body == null || !url.contains("shryou.com") || !url.contains("lewan")) {
                return;
            }
            String uid = findString(body, "uid");
            String game = findString(body, "game");
            if (uid.isEmpty() || game.isEmpty() || uid.equals(SHRYOU_UIDS.get(game))) {
                return;
            }
            SHRYOU_UIDS.put(game, uid);
            Context context = SimplePageManager.getContext();
            if (context != null) {
                context.getSharedPreferences(SHRYOU_UID_PREF, Context.MODE_PRIVATE)
                        .edit().putString(game, uid).apply();
            }
            Log.i("游戏任务 学习shryou uid[" + game + "]=" + uid);
        } catch (Throwable ignored) {
        }
    }

    private static String shryouUid(String game) {
        if (game == null || game.isEmpty()) {
            return "";
        }
        String uid = SHRYOU_UIDS.get(game);
        if (uid != null && !uid.isEmpty()) {
            return uid;
        }
        Context context = SimplePageManager.getContext();
        if (context == null) {
            return "";
        }
        uid = context.getSharedPreferences(SHRYOU_UID_PREF, Context.MODE_PRIVATE)
                .getString(game, "");
        if (uid != null && !uid.isEmpty()) {
            SHRYOU_UIDS.put(game, uid);
            return uid;
        }
        return "";
    }

    /**
     * sheep / easygame2021（羊了个羊农场版）批量上报：
     * 1. POST /sheep/v1/user/login_ali_farm?b=1215&amp;query_scene=&amp;t=（表单 auth_code/osType=1/rwd_ver=1.0.0）→ 取 JWT token；
     * 2. 循环 n 次 POST /sheep/v1/game/ali_farm/upload_count?b=1215&amp;t=&lt;token&gt;（表单 info=Base64(protobuf{1:count, 2:channel})）。
     */
    private static boolean reportSheepBatch(Meta meta, String appId, String action, String authCode,
                                            Map<String, String> headers, int n, int countPerReport,
                                            String listTitle) throws Exception {
        String build = MiniGameTaskTable.param(appId, "build");
        if (build.isEmpty()) {
            build = "1215";
        }
        String loginBase = tableUrl(appId, "login", 0,
                "https://cat-match.easygame2021.com/sheep/v1/user/login_ali_farm");
        String submitBase = tableUrl(appId, "submit", 0,
                "https://cat-match.easygame2021.com/sheep/v1/game/ali_farm/upload_count");

        String loginUrl = loginBase + (loginBase.contains("?") ? "&" : "?")
                + "b=" + URLEncoder.encode(build, "UTF-8")
                + (loginBase.contains("query_scene") ? "" : "&query_scene=")
                + "&t=";
        Map<String, String> loginForm = new LinkedHashMap<>();
        loginForm.put("auth_code", authCode);
        loginForm.put("osType", "1");
        loginForm.put("rwd_ver", "1.0.0");
        String loginResp = postForm(loginUrl, loginForm, headers);
        JSONObject loginJson = new JSONObject(loginResp);
        JSONObject loginData = loginJson.optJSONObject("data");
        String token = loginData == null ? "" : loginData.optString("token", "");
        if (loginJson.optInt("err_code", -1) != 0 || token.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#sheep login_ali_farm 失败，响应=" + loginResp);
            return false;
        }

        String submitUrl = submitBase + (submitBase.contains("?") ? "&" : "?")
                + "b=" + URLEncoder.encode(build, "UTF-8")
                + "&t=" + URLEncoder.encode(token, "UTF-8");
        String infoBase64 = encodeSheepUploadInfo(countPerReport, meta.channel);

        boolean ok = false;
        for (int i = 0; i < n; i++) {
            Map<String, String> submitForm = new LinkedHashMap<>();
            submitForm.put("info", infoBase64);
            String resp = postForm(submitUrl, submitForm, headers);
            boolean once = false;
            try {
                JSONObject respJson = new JSONObject(resp);
                if (respJson.optInt("err_code", -1) == 0) {
                    JSONObject dataObj = respJson.optJSONObject("data");
                    JSONObject aliResp = dataObj == null ? null
                            : dataObj.optJSONObject("alipay_user_gamecenter_incrementgameaction_submit_response");
                    once = aliResp == null
                            || "10000".equals(aliResp.optString("code", ""))
                            || "Success".equalsIgnoreCase(aliResp.optString("msg", ""));
                }
            } catch (Throwable ignored) {
            }
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#sheep action=" + action
                    + " count=" + countPerReport + " channel=" + meta.channel
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + " 结果=" + (once ? "成功" : "失败，响应=" + resp));
            logReportResult(meta, once);
            ok |= once;
            String progressMessage = "游戏任务💥厂商上报[" + meta.name + "]"
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + (once ? " 成功" : " 失败");
            if (once) {
                MessageUtil.logByTaskList(listTitle, progressMessage);
            } else {
                Log.i(progressMessage);
                break;
            }
            if (i + 1 < n) {
                Thread.sleep(600);
            }
        }
        return ok;
    }

    /** 构造羊了个羊农场版 upload_count 的 info 参数：Base64(protobuf{1: varint count, 2: string channel})。 */
    private static String encodeSheepUploadInfo(int count, String channel) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x08); // field 1, varint
        writeProtoVarint(out, Math.max(1, count));
        byte[] chBytes = (channel == null ? "" : channel).getBytes(StandardCharsets.UTF_8);
        if (chBytes.length > 0) {
            out.write(0x12); // field 2, length-delimited
            writeProtoVarint(out, chBytes.length);
            out.write(chBytes, 0, chBytes.length);
        }
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    private static void writeProtoVarint(ByteArrayOutputStream out, int value) {
        int v = value;
        while ((v & ~0x7F) != 0) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v);
    }

    /**
     * vigame / dnsdk v6.0.5（工匠小能手）批量上报：
     * <ol>
     *     <li>POST {@code https://p.vigame.cn/ali/code/v1/one}（表单 {@code value=Base64(签名JSON)}，
     *         {@code sign=UPPER(MD5(排序k=v&...&key=appKey))}）一次性消费 authCode 换 openid；</li>
     *     <li>循环 n 次 POST {@code https://x.vigame.cn/v2/postLittleGameData}，请求体为
     *         {@code GZIP('"' + Base64(AES-128-CBC(事件JSON, key=iv=aesKey)) + '"')}，
     *         上报 {@code type="zfb"} 与 {@code data.action_code}，解密响应确认 {@code res==1}。</li>
     * </ol>
     */
    private static boolean reportVigameBatch(Meta meta, String appId, String action, String authCode,
                                             Map<String, String> headers, int n, String listTitle) throws Exception {
        String gameId = MiniGameTaskTable.param(appId, "gameId");
        if (gameId.isEmpty()) {
            gameId = "44693";
        }
        String gameVersion = MiniGameTaskTable.param(appId, "gameVersion");
        if (gameVersion.isEmpty()) {
            gameVersion = "0.1.0";
        }
        String appKey = MiniGameTaskTable.param(appId, "appKey");
        if (appKey.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#vigame 缺少 appKey 配置，跳过");
            return false;
        }
        String aesKey = MiniGameTaskTable.param(appId, "aesKey");
        if (aesKey.isEmpty()) {
            aesKey = "guessthekey66666";
        }
        String loginUrl = tableUrl(appId, "login", 0, "https://p.vigame.cn/ali/code/v1/one");
        String submitUrl = tableUrl(appId, "submit", 0, "https://x.vigame.cn/v2/postLittleGameData");

        // 1. POST p.vigame.cn/ali/code/v1/one 换 openid
        long loginTs = System.currentTimeMillis();
        Map<String, String> signMap = new LinkedHashMap<>();
        signMap.put("js_code", authCode);
        signMap.put("appid", gameId);
        signMap.put("pid", gameId);
        signMap.put("channel", "zfb");
        signMap.put("platform", "Android");
        signMap.put("timestamp", String.valueOf(loginTs));
        String sign = vigameGenSign(signMap, appKey);

        JSONObject loginPayload = new JSONObject();
        loginPayload.put("js_code", authCode);
        loginPayload.put("appid", gameId);
        loginPayload.put("pid", gameId);
        loginPayload.put("channel", "zfb");
        loginPayload.put("platform", "Android");
        loginPayload.put("timestamp", loginTs);
        loginPayload.put("sign", sign);

        String loginValue = Base64.encodeToString(
                loginPayload.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        Map<String, String> loginForm = new LinkedHashMap<>();
        loginForm.put("value", loginValue);
        String loginResp = postForm(loginUrl, loginForm, headers);
        String openId = findString(loginResp, "openid", "openId");
        if (openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#vigame 登录未取到 openid，响应=" + loginResp);
            return false;
        }

        // 2. 构造稳定设备标识与事件头
        String uid = UserIdMap.getCurrentUid();
        String lsn = md5("vigame|" + (uid == null || uid.isEmpty() ? openId : uid));
        String openCode = String.valueOf(10000000 + Math.abs(lsn.hashCode() % 89999999));

        Map<String, String> streamHeaders = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && !"content-type".equalsIgnoreCase(entry.getKey())) {
                streamHeaders.put(entry.getKey(), entry.getValue());
            }
        }
        streamHeaders.put("content-type", "application/octet-stream");
        streamHeaders.put("appid", gameId);
        streamHeaders.put("channel", "zfb");
        streamHeaders.put("openid", openId);
        streamHeaders.put("game_version", gameVersion);

        String queryStr = new JSONObject()
                .put("channel", meta.channel)
                .put("oriChInfo", "ch_appcenter__chsub_9patch")
                .toString();

        // 3. 循环 n 次向 x.vigame.cn/v2/postLittleGameData 上报 type="zfb" 动作码
        boolean ok = false;
        for (int i = 0; i < n; i++) {
            JSONObject dataObj = new JSONObject();
            dataObj.put("action_code", action);
            dataObj.put("extraData", new JSONObject());
            dataObj.put("lsn", lsn);
            dataObj.put("source_type", "yinli");

            JSONObject eventObj = new JSONObject();
            eventObj.put("type", "zfb");
            eventObj.put("eventid", action);
            eventObj.put("openid", openId);
            eventObj.put("appid", gameId);
            eventObj.put("pid", gameId);
            eventObj.put("channel", meta.channel);
            eventObj.put("data", dataObj);
            eventObj.put("unionid", "");
            eventObj.put("version", gameVersion);
            eventObj.put("platform", "Android");
            eventObj.put("provider", "zfb");
            eventObj.put("openCode", openCode);
            eventObj.put("usercode", "0");
            eventObj.put("loginid", "");
            eventObj.put("ts_ms", System.currentTimeMillis());
            eventObj.put("dnsdkVersion", "v6.0.5");
            eventObj.put("ip", "");
            eventObj.put("source_type", "yinli");
            eventObj.put("query", queryStr);

            String plainJson = eventObj.toString();
            byte[] encryptedBody = vigameEncryptStream(plainJson, aesKey);
            VigameHttpResult result = postBinary(submitUrl, encryptedBody, streamHeaders, plainJson);
            String decResp = "";
            if (result.body != null && result.body.length > 0) {
                decResp = vigameDecryptStream(result.body, aesKey);
            }
            boolean once = false;
            if (result.code >= 200 && result.code <= 207) {
                if (decResp.isEmpty()) {
                    once = true;
                } else {
                    try {
                        JSONObject rj = new JSONObject(decResp);
                        int res = rj.optInt("res", Integer.MIN_VALUE);
                        int code = rj.optInt("code", Integer.MIN_VALUE);
                        once = (res == 1) || (code == 200) || (code == 0)
                                || (res == Integer.MIN_VALUE && code == Integer.MIN_VALUE);
                    } catch (Throwable ignored) {
                        once = true;
                    }
                }
            }
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#vigame action=" + action
                    + " channel=" + meta.channel
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + " HTTP=" + result.code + " 解密响应=" + decResp
                    + " 结果=" + (once ? "成功" : "失败"));
            logReportResult(meta, once);
            ok |= once;
            String progressMessage = "游戏任务💥厂商上报[" + meta.name + "]"
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + (once ? " 成功" : " 失败");
            if (once) {
                MessageUtil.logByTaskList(listTitle, progressMessage);
            } else {
                Log.i(progressMessage);
                break;
            }
            if (i + 1 < n) {
                Thread.sleep(700);
            }
        }
        return ok;
    }

    /** vigame dnsdk.tools.genSign：按 key 升序过滤空值拼接 k=v&...&key=<appKey>，MD5 转大写。 */
    private static String vigameGenSign(Map<String, String> params, String appKey) throws Exception {
        List<String> keys = new ArrayList<>(params.keySet());
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        for (String k : keys) {
            String v = params.get(k);
            if (v != null && !v.isEmpty()) {
                sb.append(k).append('=').append(v).append('&');
            }
        }
        sb.append("key=").append(appKey);
        return md5(sb.toString()).toUpperCase(Locale.ROOT);
    }

    /** vigame httpStreamRequest 编码：UTF8 → AES-CBC(key=iv) → Base64 → JSON 引号包裹 → GZIP。 */
    private static byte[] vigameEncryptStream(String plainJson, String aesKey) throws Exception {
        byte[] keyBytes = aesKey.getBytes(StandardCharsets.UTF_8);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(keyBytes));
        byte[] encrypted = cipher.doFinal(plainJson.getBytes(StandardCharsets.UTF_8));
        String b64 = Base64.encodeToString(encrypted, Base64.NO_WRAP);
        byte[] quoted = ("\"" + b64 + "\"").getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gzos = new GZIPOutputStream(baos)) {
            gzos.write(quoted);
        }
        return baos.toByteArray();
    }

    /** vigame httpStreamRequest 解码：GZIP 解压 → 去首尾引号 → Base64 解码 → AES-CBC(key=iv) 解密。 */
    private static String vigameDecryptStream(byte[] respBytes, String aesKey) {
        if (respBytes == null || respBytes.length == 0) {
            return "";
        }
        try {
            byte[] unzipped = respBytes;
            if (respBytes.length >= 2 && (respBytes[0] & 0xFF) == 0x1F && (respBytes[1] & 0xFF) == 0x8B) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                try (GZIPInputStream gzis = new GZIPInputStream(new ByteArrayInputStream(respBytes))) {
                    byte[] buf = new byte[1024];
                    int len;
                    while ((len = gzis.read(buf)) != -1) {
                        out.write(buf, 0, len);
                    }
                }
                unzipped = out.toByteArray();
            }
            String text = new String(unzipped, StandardCharsets.UTF_8).trim();
            if (text.startsWith("{") && text.endsWith("}")) {
                return text;
            }
            if (text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
                text = text.substring(1, text.length() - 1);
            }
            byte[] cipherBytes = Base64.decode(text, Base64.DEFAULT);
            byte[] keyBytes = aesKey.getBytes(StandardCharsets.UTF_8);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(keyBytes));
            return new String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "DECRYPT_ERR:" + t.getMessage();
        }
    }

    private static final class VigameHttpResult {
        final int code;
        final byte[] body;

        VigameHttpResult(int code, byte[] body) {
            this.code = code;
            this.body = body;
        }
    }

    private static VigameHttpResult postBinary(String url, byte[] body, Map<String, String> headers,
                                               String plainForLog) throws Exception {
        Log.i("厂商请求 POST " + url
                + "\n请求头: " + headers
                + "\n明文参数: " + plainForLog
                + "\n密文字节数: " + (body == null ? 0 : body.length));
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().isEmpty()) {
                conn.setRequestProperty(entry.getKey(), entry.getValue());
            }
        }
        if (body != null && body.length > 0) {
            conn.setFixedLengthStreamingMode(body.length);
            try (java.io.OutputStream out = conn.getOutputStream()) {
                out.write(body);
                out.flush();
            }
        }
        int code = conn.getResponseCode();
        java.io.InputStream in = (code >= 200 && code <= 299) ? conn.getInputStream() : conn.getErrorStream();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        if (in != null) {
            try (java.io.InputStream is = in) {
                byte[] buf = new byte[2048];
                int len;
                while ((len = is.read(buf)) != -1) {
                    baos.write(buf, 0, len);
                }
            }
        }
        conn.disconnect();
        return new VigameHttpResult(code, baos.toByteArray());
    }

    /**
     * moxigame / beautifulgarden（农场萌小院）批量上报：
     * 1. POST pay.moxigame.cn/auth/login {"code":authCode,"appid":appId} → 取 data 作为 middleLoginData 与 uid；
     * 2. POST partition-ncxy.moxigame.cn/api/role/login → 取 gameId、token 与 ZONE_SERVER.url；
     * 3. 循环 n 次 POST <ZONE_SERVER.url>/api/api/redirectAlipay（reqIdx 递增），向支付宝回报 actionCode。
     */
    private static Map<String, String> jsonHeadersOf(Map<String, String> headers) {
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json");
        return jsonHeaders;
    }

    /** moxigame 新版流程（会员小庭院/小鸡料理王）：直连或 pay 中台换角色 token → actionBase+actionPath 循环上报。 */
    private static boolean reportMoxigameDirectBatch(Meta meta, String appId, String action,
                                                     String authCode, Map<String, String> headers,
                                                     int n, String listTitle) throws Exception {
        Map<String, String> jsonHeaders = new LinkedHashMap<>();
        jsonHeaders.put("Content-Type", "application/json; charset=utf-8");
        String channel = meta.channel == null || meta.channel.isEmpty() ? "other" : meta.channel;
        String roleBase = paramOr(appId, "roleBase", "https://one-zfb-hy.moxigame.cn/hy-banhao-gameproxy");
        String actionBase = paramOr(appId, "actionBase", "https://one-zfb-hy.moxigame.cn/xmty-hy-banhao-a");
        String actionPath = paramOr(appId, "actionPath", "/api/api/redirectAlipay");
        String clientVersion = paramOr(appId, "clientVersion", "v2.47.0");
        String targetServer = paramOr(appId, "targetServer", "onlineA");
        boolean directAuth = "1".equals(MiniGameTaskTable.param(appId, "directAuth"));
        JSONObject role = new JSONObject();
        if (directAuth) {
            role.put("authCode", authCode);
            role.put("entranceTags", channel);
            role.put("isMiniApp", true);
        } else {
            JSONObject pay = new JSONObject();
            pay.put("code", authCode);
            pay.put("appid", appId);
            String payResp = post("https://pay.moxigame.cn/auth/login", pay.toString(), jsonHeaders);
            JSONObject pr = new JSONObject(payResp);
            JSONObject middle = pr.optJSONObject("data");
            if (pr.optInt("code", -1) != 0 || middle == null) {
                Log.i("游戏任务⏭️[" + meta.name + "]#moxigame 中台登录失败，响应=" + shorten(payResp));
                return false;
            }
            String openId = "";
            try {
                Object inner = middle.opt("data");
                JSONObject innerObj;
                if (inner instanceof String) {
                    innerObj = new JSONObject((String) inner);
                } else if (inner instanceof JSONObject) {
                    innerObj = (JSONObject) inner;
                } else {
                    innerObj = null;
                }
                if (innerObj != null) {
                    JSONObject detail = innerObj.optJSONObject("detail");
                    if (detail != null && !detail.optString("unionid", "").isEmpty()) {
                        openId = detail.optString("unionid");
                    } else {
                        openId = innerObj.optString("uid", "");
                    }
                }
            } catch (Throwable ignored) {
            }
            if (openId.isEmpty()) {
                return false;
            }
            role.put("middleLoginData", middle);
            role.put("channel", channel);
            role.put("gameId", openId);
            role.put("entranceTags", new JSONObject());
        }
        role.put("reqIdx", 1);
        role.put("targetServer", targetServer);
        role.put("clientVersion", clientVersion);
        String roleResp = post(roleBase + "/api/role/login", role.toString(), jsonHeaders);
        JSONObject rr = new JSONObject(roleResp);
        JSONObject wrap = rr;
        if (rr.optInt("code", -1) != 200) {
            JSONObject outer = rr.optJSONObject("data");
            if (outer != null && outer.optInt("code", -1) == 200) {
                wrap = outer;
            }
        }
        JSONObject roleData = wrap.optJSONObject("data");
        String gameId = roleData == null ? "" : roleData.optString("gameId", "");
        String token = roleData == null ? "" : roleData.optString("token", "");
        if (wrap.optInt("code", -1) != 200 || gameId.isEmpty() || token.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#moxigame 角色登录失败，响应=" + shorten(roleResp));
            return false;
        }
        boolean ok = false;
        for (int i = 0; i < n; i++) {
            JSONObject report = new JSONObject();
            report.put("reqIdx", 2 + i);
            report.put("gameId", gameId);
            report.put("token", token);
            report.put("targetServer", targetServer);
            report.put("clientVersion", clientVersion);
            report.put("actionCode", action);
            report.put("finishChannel", channel);
            String resp = post(actionBase + actionPath, report.toString(), jsonHeaders);
            JSONObject json = new JSONObject(resp);
            JSONObject data = json.optJSONObject("data");
            boolean once = json.optInt("code", -1) == 200 && data != null
                    && (data.optString("code", "").equals("10000") || data.optInt("code", -1) == 200);
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#moxigame action=" + action
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + " 结果=" + (once ? "成功" : "失败，响应=" + resp));
            logReportResult(meta, once);
            ok |= once;
            String progressMessage = "游戏任务💥厂商上报[" + meta.name + "]"
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + (once ? " 成功" : " 失败");
            if (once) {
                MessageUtil.logByTaskList(listTitle, progressMessage);
            } else {
                Log.i(progressMessage);
                break;
            }
            if (i + 1 < n) {
                Thread.sleep(500);
            }
        }
        return ok;
    }

    private static boolean reportMoxigameBatch(Meta meta, String appId, String action, String authCode,
                                               Map<String, String> headers, int n, String listTitle) throws Exception {
        boolean newMoxiFlow = "1".equals(MiniGameTaskTable.param(appId, "directAuth"))
                || !MiniGameTaskTable.param(appId, "roleBase").isEmpty()
                || !MiniGameTaskTable.param(appId, "actionBase").isEmpty();
        if (newMoxiFlow) {
            return reportMoxigameDirectBatch(meta, appId, action, authCode, jsonHeadersOf(headers), n, listTitle);
        }
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json");

        String authUrl = MiniGameTaskTable.param(appId, "authUrl");
        if (authUrl.isEmpty()) {
            authUrl = "https://pay.moxigame.cn/auth/login";
        }
        String loginUrl = tableUrl(appId, "login", 0, "https://partition-ncxy.moxigame.cn/api/role/login");
        String defaultSubmitUrl = tableUrl(appId, "submit", 0,
                "https://two-zfb.moxigame.cn/beautifulgarden-zfb-ncxy-ng-a/api/api/redirectAlipay");
        String clientVersion = MiniGameTaskTable.param(appId, "clientVersion");
        if (clientVersion.isEmpty()) {
            clientVersion = "v2.1.0";
        }
        String targetServer = MiniGameTaskTable.param(appId, "targetServer");
        if (targetServer.isEmpty()) {
            targetServer = "onlineA";
        }

        // 第 1 步：auth/login
        JSONObject authReq = new JSONObject();
        authReq.put("code", authCode);
        authReq.put("appid", appId);
        String authResp = post(authUrl, authReq.toString(), jsonHeaders);
        JSONObject authJson = new JSONObject(authResp);
        JSONObject middleLoginData = authJson.optJSONObject("data");
        if (authJson.optInt("code", -1) != 0 || middleLoginData == null) {
            Log.i("游戏任务⏭️[" + meta.name + "]#moxigame auth/login 失败，响应=" + authResp);
            return false;
        }
        String uid = "";
        JSONObject innerData = middleLoginData.optJSONObject("data");
        if (innerData != null) {
            uid = innerData.optString("uid", innerData.optString("userid", ""));
            if (uid.isEmpty()) {
                JSONObject detail = innerData.optJSONObject("detail");
                if (detail != null) {
                    uid = detail.optString("unionid", "");
                }
            }
        }
        if (uid.isEmpty()) {
            uid = UserIdMap.getCurrentUid();
        }
        if (uid == null || uid.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#moxigame 未取到 uid，响应=" + authResp);
            return false;
        }

        // 第 2 步：role/login 换取 gameId、roleToken 与 ZONE_SERVER.url
        JSONObject roleReq = new JSONObject();
        roleReq.put("middleLoginData", middleLoginData);
        roleReq.put("channel", "other");
        roleReq.put("gameId", uid);
        roleReq.put("entranceTags", new JSONObject());
        roleReq.put("reqIdx", 1);
        roleReq.put("targetServer", targetServer);
        roleReq.put("clientVersion", clientVersion);
        String roleResp = post(loginUrl, roleReq.toString(), jsonHeaders);
        JSONObject roleJson = new JSONObject(roleResp);
        JSONObject roleData = roleJson.optJSONObject("data");
        String gameId = roleData == null ? "" : roleData.optString("gameId", uid);
        String roleToken = roleData == null ? "" : roleData.optString("token", "");
        if (roleJson.optInt("code", -1) != 200 || roleToken.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#moxigame role/login 未取到 token，响应=" + roleResp);
            return false;
        }
        String submitUrl = defaultSubmitUrl;
        JSONObject zoneServer = roleData.optJSONObject("ZONE_SERVER");
        if (zoneServer != null) {
            String zoneUrl = zoneServer.optString("url", "");
            if (!zoneUrl.isEmpty()) {
                while (zoneUrl.endsWith("/")) {
                    zoneUrl = zoneUrl.substring(0, zoneUrl.length() - 1);
                }
                submitUrl = zoneUrl + "/api/api/redirectAlipay";
            }
        }

        // 第 3 步：循环 n 次调用 redirectAlipay 上报 actionCode
        boolean ok = false;
        for (int i = 0; i < n; i++) {
            JSONObject submitReq = new JSONObject();
            submitReq.put("actionCode", action);
            submitReq.put("finishChannel", meta.channel);
            submitReq.put("reqIdx", 2 + i);
            submitReq.put("gameId", gameId);
            submitReq.put("token", roleToken);
            submitReq.put("targetServer", targetServer);
            submitReq.put("clientVersion", clientVersion);
            String resp = post(submitUrl, submitReq.toString(), jsonHeaders);
            boolean once = false;
            try {
                JSONObject respJson = new JSONObject(resp);
                JSONObject dataObj = respJson.optJSONObject("data");
                once = respJson.optInt("code", -1) == 200
                        && (dataObj == null || "10000".equals(dataObj.optString("code", ""))
                        || "Success".equalsIgnoreCase(dataObj.optString("msg", "")));
            } catch (Throwable ignored) {
            }
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#moxigame action=" + action
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + " 结果=" + (once ? "成功" : "失败，响应=" + resp));
            logReportResult(meta, once);
            ok |= once;
            String progressMessage = "游戏任务💥厂商上报[" + meta.name + "]"
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + (once ? " 成功" : " 失败");
            if (once) {
                MessageUtil.logByTaskList(listTitle, progressMessage);
            } else {
                Log.i(progressMessage);
                break;
            }
            if (i + 1 < n) {
                Thread.sleep(500);
            }
        }
        return ok;
    }

    /**
     * shryou（城主别慌）：登录链加密无法自行构造，改用流量学习到的 uid 直接调用明文
     * 上报接口 {@code docking/lewan/aliReport}（字段与游戏自身上报一致）。
     */
    private static boolean reportShryou(Meta meta, String appId, String action,
                                        Map<String, String> headers) throws Exception {
        String game = MiniGameTaskTable.param(appId, "game");
        String uid = shryouUid(game);
        if (uid.isEmpty()) {
            Log.i("游戏任务💥厂商上报[" + meta.name + "] 跳过：还没有学到shryou uid，"
                    + "先手动打开一次游戏即可自动学习，game=" + game);
            return false;
        }
        String submitUrl = tableUrl(appId, "submit", 0,
                "https://tf-api.shryou.com/docking/lewan/aliReport");
        String now = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date());
        JSONObject body = new JSONObject();
        body.put("game", game);
        body.put("uid", uid);
        body.put("action_code", action);
        body.put("action_finish_date", now);
        body.put("action_finish_channel", meta.channel);
        // 同一次补报会连发多次（times 次），加 nanoTime 保证 out_biz_no 唯一，避免被服务端幂等去重
        body.put("out_biz_no", uid + "_" + action + "_" + now + "_" + System.nanoTime());
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        String resp = post(submitUrl, body.toString(), jsonHeaders);
        boolean ok = resp.contains("\"code\":0");
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#shryou action=" + action
                + " uid=" + uid + " 结果=" + (ok ? "成功" : "失败，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    // ---------------------------------------------------------------- Lovesky 补齐厂商协议

    /** askb48（遮天）：get_ali_openid_1.php 换 open_id → ali_submit_1.php 上报动作码。 */
    private static boolean reportAskb48(Meta meta, String appId, String action, String authCode) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String gameId = paramOr(appId, "gameId", "");
        if (gameId.isEmpty()) {
            return false;
        }
        String api = paramOr(appId, "api", "https://sdk.askb48.com/game/");
        if (!api.endsWith("/")) {
            api = api + "/";
        }
        String appIdNum = paramOr(appId, "appId", appId);
        Map<String, String> empty = new LinkedHashMap<>();
        String openResp = request("GET", api + "pc/get_ali_openid_1.php?code="
                + URLEncoder.encode(authCode, "UTF-8") + "&pf=zfb&gameid="
                + URLEncoder.encode(gameId, "UTF-8"), "", empty);
        String openId = findString(openResp, "open_id");
        if (openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#askb48 未取到 open_id，响应=" + shorten(openResp));
            return false;
        }
        String channel = meta.channel == null || meta.channel.isEmpty() ? "other" : meta.channel;

        String resp = request("GET", api + "pc/ali_submit_1.php?app_id="
                + URLEncoder.encode(appIdNum, "UTF-8") + "&open_id="
                + URLEncoder.encode(openId, "UTF-8") + "&action_code="
                + URLEncoder.encode(action, "UTF-8") + "&action_finish_date="
                + System.currentTimeMillis() + "&action_finish_channel="
                + URLEncoder.encode(channel, "UTF-8") + "&gameid="
                + URLEncoder.encode(gameId, "UTF-8"), "", empty);
        JSONObject json = new JSONObject(resp);
        JSONObject result = json.optJSONObject("alipay_user_gamecenter_incrementgameaction_submit_response");
        boolean ok = result != null && "10000".equals(result.optString("code"));
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + shorten(resp)));
        logReportResult(meta, ok);
        return ok;
    }

    /** zuiqiang（最强/农场火柴人）：alipay/login 换 user_id → gameActionSubmit 上报动作。 */
    private static boolean reportZuiqiang(Meta meta, String appId, String action, String authCode,
                                          Map<String, String> headers) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String base = paramOr(appId, "base", "https://game.zuiqiangyingyu.net");
        String appName = paramOr(appId, "app_name", "nchcrzfb");
        String loginUrl = base + "/common/alipay/login?app_name=" + URLEncoder.encode(appName, "UTF-8")
                + "&authorization_code=" + URLEncoder.encode(authCode, "UTF-8") + "&scope=auth_base";
        String loginResp = request("GET", loginUrl, "", headers);
        JSONObject loginJson = new JSONObject(loginResp);
        JSONObject data = loginJson.optJSONObject("data");
        JSONObject token = data == null ? null : data.optJSONObject("alipay_system_oauth_token_response");
        String userId = token == null ? "" : token.optString("user_id", "");
        if (userId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#zuiqiang 登录未取到 user_id，响应=" + shorten(loginResp));
            return false;
        }
        String channel = meta.channel == null || meta.channel.isEmpty() ? "other" : meta.channel;
        String timestamp = String.format(Locale.US, "%.3f", System.currentTimeMillis() / 1000.0);
        String submitUrl = base + "/common/alipay/gameActionSubmit?app_name="
                + URLEncoder.encode(appName, "UTF-8")
                + "&alipay_user_id=" + URLEncoder.encode(userId, "UTF-8")
                + "&action_code=" + URLEncoder.encode(action, "UTF-8")
                + "&channel=" + URLEncoder.encode(channel, "UTF-8")
                + "&timestamp=" + timestamp;

        String resp = request("GET", submitUrl, "", headers);
        JSONObject json = new JSONObject(resp);
        boolean ok = "success".equals(json.optString("data"));
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + shorten(resp)));
        logReportResult(meta, ok);
        return ok;
    }

    /** zysdk（农场叠叠叠）：Base64 JSON 登录 → alipayIncReport 上报动作，sign=md5(body+token)。 */
    private static boolean reportZysdk(Meta meta, String appId, String action, String authCode,
                                       Map<String, String> headers) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String base = paramOr(appId, "base", "https://api.vip888888.top/");
        if (!base.endsWith("/")) {
            base = base + "/";
        }
        String zyAppId = paramOr(appId, "app_id", "7428");
        String platformId = paramOr(appId, "platform_id", "13");
        String version = paramOr(appId, "version", "20250331V1.0.0");
        String sdkVersion = paramOr(appId, "sdkVersion", "v1.0.1");
        String loginToken = paramOr(appId, "loginToken", "KsrPfSdfQsld56WaPnYj8nfIVEaa7LDk");
        String channel = meta.channel == null || meta.channel.isEmpty() ? "other" : meta.channel;
        JSONObject login = new JSONObject();
        login.put("platform_id", platformId);
        login.put("app_id", zyAppId);
        login.put("param1", authCode);
        login.put("param2", JSONObject.NULL);
        login.put("param3", JSONObject.NULL);
        login.put("channel_id", "");
        login.put("jump_id", -1);
        login.put("scene_id", 0);
        login.put("share_id", 0);
        login.put("version", version);
        login.put("wx_version", "12.12.68.8000");
        login.put("language", "zh-Hans");
        login.put("sdk_version", sdkVersion);
        login.put("wx_query", new JSONObject().put("channel", channel));
        login.put("time", System.currentTimeMillis());
        String loginBody = Base64.encodeToString(login.toString().getBytes(StandardCharsets.UTF_8),
                Base64.NO_WRAP);
        Map<String, String> loginHeaders = new LinkedHashMap<>(headers);
        loginHeaders.put("Content-Type", "application/json");
        loginHeaders.put("sign", md5(loginBody + loginToken));
        String loginResp = post(base + "v1/login", loginBody, loginHeaders);
        JSONObject lj = new JSONObject(loginResp);
        JSONObject ld = lj.optJSONObject("data");
        if (ld == null || ld.optString("token", "").isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#zysdk 登录失败，响应=" + loginResp);
            return false;
        }
        String id = ld.optString("id", "");
        String token = ld.optString("token", "");
        JSONObject report = new JSONObject();
        report.put("action_code", action);
        report.put("action_finish_channel", channel);
        report.put("time", System.currentTimeMillis());
        String reportBody = Base64.encodeToString(report.toString().getBytes(StandardCharsets.UTF_8),
                Base64.NO_WRAP);
        Map<String, String> reportHeaders = new LinkedHashMap<>(headers);
        reportHeaders.put("Content-Type", "application/json");
        reportHeaders.put("sign", md5(reportBody + token));
        reportHeaders.put("id", id);
        reportHeaders.put("appid", zyAppId);

        String resp = post(base + "v1/alipayIncReport", reportBody, reportHeaders);
        JSONObject json = new JSONObject(resp);
        boolean ok = json.optInt("status", -1) == 200;
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + shorten(resp)));
        logReportResult(meta, ok);
        return ok;
    }

    /** tgpax（农场水排序）：token/alipay 换 JWT → login → alipay_api/increment_game_action。 */
    private static boolean reportTgpax(Meta meta, String appId, String action, String authCode,
                                       Map<String, String> headers) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String base = paramOr(appId, "base", "https://zfbvip.tgpax.cn/game/v3");
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String version = paramOr(appId, "version", "1.2.0");
        String scene = paramOr(appId, "scene", "zfb_nc");
        String channel = meta.channel == null || meta.channel.isEmpty() ? "other" : meta.channel;
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json");
        JSONObject tokenBody = new JSONObject();
        tokenBody.put("appid", appId);
        tokenBody.put("code", authCode);
        tokenBody.put("version", version);
        String tokenResp = post(base + "/token_api/token/alipay", tokenBody.toString(), jsonHeaders);
        JSONObject tj = new JSONObject(tokenResp);
        String token = tj.optString("token", "");
        if (!"ok".equals(tj.optString("status", "")) || token.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#tgpax 取 token 失败，响应=" + shorten(tokenResp));
            return false;
        }
        Map<String, String> authHeaders = new LinkedHashMap<>(jsonHeaders);
        authHeaders.put("Authorization", token);
        String loginResp = post(base + "/login_api/login",
                new JSONObject().put("scene", scene).toString(), authHeaders);
        JSONObject lj = new JSONObject(loginResp);
        if (!"ok".equals(lj.optString("status", ""))) {
            Log.i("游戏任务⏭️[" + meta.name + "]#tgpax 登录失败，响应=" + shorten(loginResp));
            return false;
        }
        JSONObject report = new JSONObject();
        report.put("action_code", action);
        report.put("action_finish_channel", channel);

        String resp = post(base + "/alipay_api/increment_game_action", report.toString(), authHeaders);
        JSONObject json = new JSONObject(resp);
        JSONObject data = json.optJSONObject("data");
        boolean ok = "ok".equals(json.optString("status", "")) && data != null
                && "10000".equals(data.optString("code", ""));
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + shorten(resp)));
        logReportResult(meta, ok);
        return ok;
    }

    /** manyou（营救小鸡）：platformLogin → center/query → center/update → auth/login → alipay-report/report。 */
    private static boolean reportManyou(Meta meta, String appId, String action, String authCode) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String mainBase = paramOr(appId, "mainBase", "https://jump.manyoukeji2024.com");
        String gameBase = paramOr(appId, "gameBase", "https://s1jump.manyoukeji2024.com");
        String secretKey = paramOr(appId, "secretKey", "wR98pbzVzdgF3p5AHMpZwaNU3WTuFVCn");
        String thirdType = paramOr(appId, "thirdPlatformType", "2");
        Map<String, String> p1 = new LinkedHashMap<>();
        p1.put("thirdCode", authCode);
        p1.put("thirdPlatformType", thirdType);
        String p1Resp = manyouPost(mainBase, "/auth/platformLogin", p1, secretKey, "");
        JSONObject j1 = new JSONObject(p1Resp);
        JSONObject d1 = j1.optJSONObject("data");
        String account = d1 == null ? "" : d1.optString("thirdAccount", "");
        if (account.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#manyou 平台登录失败，响应=" + shorten(p1Resp));
            return false;
        }
        Map<String, String> p2 = new LinkedHashMap<>();
        p2.put("accountName", account);
        manyouPost(mainBase, "/center/query", p2, secretKey, "");
        Map<String, String> p3 = new LinkedHashMap<>();
        p3.put("accountName", account);
        p3.put("sid", "1");
        manyouPost(gameBase, "/center/update", p3, secretKey, "");
        Map<String, String> p4 = new LinkedHashMap<>();
        p4.put("accountName", account);
        p4.put("password", "");
        p4.put("thirdCode", "");
        p4.put("thirdPlatformType", thirdType);
        String p4Resp = manyouPost(gameBase, "/auth/login", p4, secretKey, "");
        JSONObject j4 = new JSONObject(p4Resp);
        JSONObject d4 = j4.optJSONObject("data");
        String token = d4 == null ? "" : d4.optString("accessToken", "");
        String accountId = d4 == null ? "" : d4.optString("accountId", "");
        if (token.isEmpty() || accountId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#manyou 登录失败，响应=" + shorten(p4Resp));
            return false;
        }
        String channel = meta.channel == null || meta.channel.isEmpty() ? "other" : meta.channel;
        Map<String, String> report = new LinkedHashMap<>();
        report.put("account_id", accountId);
        report.put("actionCode", action);
        report.put("actionFinishChannel", channel);

        String resp = manyouPost(gameBase, "/alipay-report/report", report, secretKey, token);
        JSONObject json = new JSONObject(resp);
        boolean ok = json.optInt("code", -1) == 0 && "success".equals(json.optString("data", ""));
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + shorten(resp)));
        logReportResult(meta, ok);
        return ok;
    }

    private static String manyouPost(String base, String path, Map<String, String> params,
                                     String secretKey, String token) throws Exception {
        Map<String, String> all = new LinkedHashMap<>(params);
        all.put("time", String.valueOf(System.currentTimeMillis()));
        List<String> keys = new ArrayList<>(all.keySet());
        java.util.Collections.sort(keys);
        StringBuilder raw = new StringBuilder();
        for (String k : keys) {
            if ("sign".equals(k)) {
                continue;
            }
            raw.append(k).append('=').append(all.get(k)).append('&');
        }
        raw.append("url=").append(path).append("&key=").append(secretKey);
        all.put("sign", md5(raw.toString()));
        StringBuilder form = new StringBuilder();
        for (Map.Entry<String, String> e : all.entrySet()) {
            if (form.length() > 0) {
                form.append('&');
            }
            form.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                    .append(URLEncoder.encode(e.getValue(), "UTF-8"));
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        if (token != null && !token.isEmpty()) {
            headers.put("Authorization", "Bearer " + token);
        }
        return post(base + path, form.toString(), headers);
    }

    /** jysdk（解压俄罗斯方块）：app/init → platform/login → platform/action_report。 */
    private static boolean reportJysdk(Meta meta, String appId, String action, String authCode,
                                       Map<String, String> headers) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String base = paramOr(appId, "base", "https://pt-sdk-api.jingyougz.com");
        String appKey = paramOr(appId, "app_key", "ofHCFJVjdl7Wr169G5uSOmXjKaMEIniT");
        String jyAppId = paramOr(appId, "app_id", "1750390480");
        String channelId = paramOr(appId, "channel_id", "1036");
        String clientVer = paramOr(appId, "client_ver", "7.2.5");
        String sdkVer = paramOr(appId, "sdk_ver", "1.4.16");
        String channel = meta.channel == null || meta.channel.isEmpty() ? "other" : meta.channel;
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json");
        String traceId = System.currentTimeMillis() / 1000L + randomAlnum(32);
        String deviceId = System.currentTimeMillis() / 1000L + randomAlnum(22);
        JSONObject deviceInfo = new JSONObject();
        deviceInfo.put("screenWidth", 1080);
        deviceInfo.put("screenHeight", 2400);
        deviceInfo.put("windowWidth", 392);
        deviceInfo.put("windowHeight", 872);
        deviceInfo.put("pixelRatio", 2.75);
        deviceInfo.put("model", Build.MODEL == null ? "" : Build.MODEL);
        deviceInfo.put("system", Build.VERSION.RELEASE == null ? "17" : Build.VERSION.RELEASE);
        deviceInfo.put("platform", "Android");
        deviceInfo.put("version", alipayVersion());
        deviceInfo.put("language", "zh-Hans");
        deviceInfo.put("isIphoneXSeries", false);

        JSONObject init = jysdkBase(jyAppId, channelId, clientVer, sdkVer, channel, traceId, deviceId,
                deviceInfo, appKey);
        init.remove("pf_session");
        init.remove("action_code");
        try {
            jysdkPost(base + "/api/v1/app/init", init.toString(), jsonHeaders);
        } catch (java.util.concurrent.CancellationException e) {
            throw e;
        } catch (Throwable ignored) {
        }

        JSONObject login = jysdkBase(jyAppId, channelId, clientVer, sdkVer, channel, traceId, deviceId,
                deviceInfo, appKey);
        login.put("pf_session", authCode);
        String loginResp = jysdkPost(base + "/api/v1/platform/login", login.toString(), jsonHeaders);
        JSONObject lj = new JSONObject(loginResp);
        JSONObject ld = lj.optJSONObject("data");
        JSONObject user = ld == null ? null : ld.optJSONObject("user");
        String token = ld == null ? "" : ld.optString("token", "");
        if (lj.optInt("code", -1) != 0 || user == null || token.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#jysdk 登录失败，响应=" + shorten(loginResp));
            return false;
        }
        JSONObject report = jysdkBase(jyAppId, channelId, clientVer, sdkVer, channel, traceId, deviceId,
                deviceInfo, appKey);
        report.put("open_id", user.optString("open_id", ""));
        report.put("pf_openid", user.optString("pf_openid", ""));
        report.put("user_id", user.optString("user_id", ""));
        report.put("action_code", action);
        Map<String, String> authHeaders = new LinkedHashMap<>(jsonHeaders);
        authHeaders.put("Authorization", "Bearer " + token);

        String resp = jysdkPost(base + "/api/v1/platform/action_report", report.toString(), authHeaders);
        JSONObject json = new JSONObject(resp);
        boolean ok = json.optInt("code", -1) == 0;
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + shorten(resp)));
        logReportResult(meta, ok);
        return ok;
    }

    private static JSONObject jysdkBase(String jyAppId, String channelId, String clientVer, String sdkVer,
                                        String channel, String traceId, String deviceId, JSONObject deviceInfo,
                                        String appKey) throws Exception {
        long t = System.currentTimeMillis() / 1000L;
        JSONObject body = new JSONObject();
        body.put("action_finish_channel", channel);
        body.put("ad_group", 0);
        body.put("aid", 0);
        body.put("app_id", jyAppId);
        body.put("brand", "");
        body.put("channel_id", channelId);
        body.put("client_ver", clientVer);
        body.put("device_id", deviceId);
        body.put("device_info", deviceInfo);
        body.put("device_uuid", deviceId);
        body.put("from_share_ad_group", 0);
        body.put("from_share_aid", 0);
        body.put("from_share_id", "");
        body.put("from_share_image_id", 0);
        body.put("from_share_user", "");
        body.put("model", Build.MODEL == null ? "" : Build.MODEL);
        body.put("open_id", "");
        body.put("os", "android");
        body.put("os_ver", Build.VERSION.RELEASE == null ? "17" : Build.VERSION.RELEASE);
        body.put("pf_openid", "");
        body.put("query", new JSONObject().put("channel", channel));
        body.put("referrer", new JSONObject());
        body.put("scene", "unknown");
        body.put("sdk_type", "minigame");
        body.put("sdk_ver", sdkVer);
        body.put("t", t);
        body.put("trace_id", traceId);
        body.put("user_id", "");
        String sign = md5("ad_group=0&aid=0&app_id=" + jyAppId + "&channel_id=" + channelId
                + "&client_ver=" + clientVer + "&device_id=" + deviceId
                + "&os=android&os_ver=" + body.optString("os_ver")
                + "&sdk_type=minigame&sdk_ver=" + sdkVer + "&t=" + t
                + "&trace_id=" + traceId + appKey);
        body.put("sign", sign);
        return body;
    }

    private static final okhttp3.OkHttpClient JYSDK_HTTP = new okhttp3.OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build();

    /** JYSDK 服务端只接受 HTTP/2，普通 HttpURLConnection 会返回 500。 */
    private static String jysdkPost(String url, String body, Map<String, String> headers) throws Exception {
        okhttp3.Request.Builder builder = new okhttp3.Request.Builder()
                .url(url)
                .post(okhttp3.RequestBody.create(body,
                        okhttp3.MediaType.parse("application/json; charset=utf-8")));
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                builder.header(entry.getKey(), entry.getValue());
            }
        }
        try (okhttp3.Response response = JYSDK_HTTP.newCall(builder.build()).execute()) {
            String text = response.body() == null ? "" : response.body().string();
            if (response.code() < 200 || response.code() >= 300) {
                throw new java.io.IOException("厂商请求失败：HTTP=" + response.code() + " url=" + url);
            }
            return text;
        }
    }

    /**
     * modyoo（动物叠高高）：game/user/login 一次性消费 authCode 换 openId 与 token，
     * 随后复用 openId 循环 n 次调用 game/user/report 提交 actionCode。
     * 登录体 {code,state,type,platform,game}；上报体 {openId,actionCode,channel}；上报成功返回空响应体。
     */
    private static boolean reportModyooBatch(Meta meta, String appId, String action, String authCode,
                                             Map<String, String> headers, int n, String listTitle) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String loginUrl = tableUrl(appId, "login", 0, "https://ddl.topnod.modyoo.com/game/user/login");
        String submitUrl = tableUrl(appId, "submit", 0, "https://ddl.topnod.modyoo.com/game/user/report");
        String game = paramOr(appId, "game", "k1042");
        String channel = meta.channel == null || meta.channel.isEmpty() ? GAME_TASK_CHANNEL : meta.channel;
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json; charset=utf-8");

        JSONObject login = new JSONObject();
        login.put("code", authCode);
        login.put("state", "0." + String.format(Locale.US, "%.16f", RANDOM.nextDouble()).substring(2));
        login.put("type", "zfb");
        login.put("platform", "Android");
        login.put("game", game);
        String loginResp = post(loginUrl, login.toString(), jsonHeaders);
        JSONObject loginJson = new JSONObject(loginResp);
        JSONObject loginData = loginJson.optJSONObject("data");
        JSONObject gameUser = loginData == null ? null : loginData.optJSONObject("gameUser");
        String openId = gameUser == null ? "" : gameUser.optString("openId", "");
        if (loginJson.optInt("code", -1) != 0 || openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#modyoo 登录失败，响应=" + shorten(loginResp));
            return false;
        }
        int okCount = 0;
        for (int i = 0; i < n; i++) {
            JSONObject report = new JSONObject();
            report.put("openId", openId);
            report.put("actionCode", action);
            report.put("channel", channel);
            String resp = post(submitUrl, report.toString(), jsonHeaders);
            String trimmed = resp == null ? "" : resp.trim();
            boolean once;
            if (trimmed.isEmpty()) {
                // 抓包确认成功响应为空体（HTTP-JS-RESP len=0）
                once = true;
            } else {
                boolean codeOk = false;
                try {
                    codeOk = new JSONObject(trimmed).optInt("code", -1) == 0;
                } catch (Throwable ignored) {
                }
                once = codeOk;
            }
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action
                    + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "")
                    + " 结果=" + (once ? "成功" : "失败，响应=" + shorten(trimmed)));
            if (!once) {
                logReportResult(meta, false);
                break;
            }
            okCount++;
            if (!listTitle.isEmpty()) {
                MessageUtil.logByTaskList(listTitle, "游戏任务💥厂商上报[" + meta.name + "]"
                        + (n > 1 ? " 第" + (i + 1) + "/" + n + "次" : "") + " 成功");
            }
            if (i + 1 < n) {
                Thread.sleep(500);
            }
        }
        if (okCount > 0) {
            logReportResult(meta, true);
        }
        return okCount == n;
    }

    /** d3games 家族（msqyj/农场泡泡龙）：login 换 uid/openid/token → 动作提交；域名与接口由表 param 指定。 */
    private static boolean reportMsqyj(Meta meta, String appId, String action, String authCode) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String appKey = paramOr(appId, "appkey", "192398bf853974a546a8e6c522d04b8a");
        String ver = paramOr(appId, "ver", "3.53.0");
        String gameId = paramOr(appId, "gameid", "10161");
        String base = paramOr(appId, "base", "https://msqyj.d3games.com");
        String loginPath = paramOr(appId, "loginPath", "/api/login");
        String submitPath = paramOr(appId, "submitPath", "/api/ali/incrementgameaction/submit");
        String channel = meta.channel == null || meta.channel.isEmpty() ? "other" : meta.channel;
        long now = System.currentTimeMillis() / 1000L;
        JSONObject login = new JSONObject();
        Map<String, String> props = new LinkedHashMap<>();
        putLoginProp(login, props, "channel", channel);
        putLoginProp(login, props, "model", Build.MODEL == null ? "" : Build.MODEL);
        putLoginProp(login, props, "version", "12.12.66.8000");
        putLoginProp(login, props, "system", Build.VERSION.RELEASE == null ? "" : Build.VERSION.RELEASE);
        // 不发送 platform 字段：部分设备环境会把出站 JSON 的 platform 改写为 ios，
        // 造成请求体与签名不一致被厂商判 1003 签名错误；服务端不要求该字段
        login.put("shareuid", 0);
        putLoginProp(login, props, "scene", "0");
        putLoginProp(login, props, "sharekey", "");
        putLoginProp(login, props, "shareid", "0");
        putLoginProp(login, props, "clue_token", "");
        putLoginProp(login, props, "creative_id", "");
        putLoginProp(login, props, "advertister_id", "");
        putLoginProp(login, props, "request_id", "");
        putLoginProp(login, props, "ip", "");
        putLoginProp(login, props, "code", authCode);
        putLoginProp(login, props, "ver", ver);
        putLoginProp(login, props, "gameid", gameId);
        putLoginProp(login, props, "appid", appId);
        putLoginProp(login, props, "sign_type", "md5");
        putLoginProp(login, props, "time_stamp", String.valueOf(now));
        // 签名直接基于最终请求体计算：避免体征字段（platform 等）在组装链路被改动后与签名不一致
        login.put("sign", d3Sign(login, appKey));
        Map<String, String> jsonHeaders = new LinkedHashMap<>();
        jsonHeaders.put("Content-Type", "application/json; charset=utf-8");
        String loginResp = post(base + loginPath, login.toString(), jsonHeaders);
        JSONObject lj = new JSONObject(loginResp);
        JSONObject ldata = lj.optJSONObject("data");
        if (!"0".equals(lj.optString("code")) || ldata == null) {
            Log.i("游戏任务⏭️[" + meta.name + "]#msqyj 登录失败，响应=" + shorten(loginResp));
            return false;
        }
        long uid = ldata.optLong("uid", 0L);
        String openId = ldata.optString("openid", "");
        String token = ldata.optString("token", "");
        if (uid <= 0L || openId.isEmpty() || token.isEmpty()) {
            return false;
        }
        long ts = System.currentTimeMillis() / 1000L;
        JSONObject report = new JSONObject();
        Map<String, String> rp = new LinkedHashMap<>();
        report.put("uid", uid);
        rp.put("uid", String.valueOf(uid));
        report.put("token", token);
        rp.put("token", token);
        report.put("openid", openId);
        rp.put("openid", openId);
        report.put("action_code", action);
        rp.put("action_code", action);
        report.put("action_finish_channel", channel);
        rp.put("action_finish_channel", channel);
        report.put("ver", ver);
        rp.put("ver", ver);
        report.put("gameid", gameId);
        rp.put("gameid", gameId);
        // 农场泡泡龙等 d3games 子游戏要求提交体不带 appid（带上会与签名不一致报 1003）；
        // 仅表里显式 submitAppid=1 的游戏（如森林环游记）才提交 appid
        if ("1".equals(MiniGameTaskTable.param(appId, "submitAppid"))) {
            report.put("appid", appId);
            rp.put("appid", appId);
        }
        report.put("sign_type", "md5");
        rp.put("sign_type", "md5");
        report.put("time_stamp", String.valueOf(ts));
        rp.put("time_stamp", String.valueOf(ts));
        report.put("sign", d3Sign(report, appKey));

        String resp = post(base + submitPath, report.toString(), jsonHeaders);
        JSONObject rj = new JSONObject(resp);
        boolean ok = "0".equals(rj.optString("code"));
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + shorten(resp)));
        logReportResult(meta, ok);
        return ok;
    }

    /** aidalan（天命行者）：thirdOpenAuthorize 换 open_id → miniGame/gameAction。 */
    private static boolean reportAidalan(Meta meta, String appId, String action, String authCode) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String gameId = paramOr(appId, "gameId", "200007250");
        String gameName = paramOr(appId, "gameName", meta.name == null ? "" : meta.name);
        String gameVer = paramOr(appId, "gameVer", meta.version == null || meta.version.isEmpty() ? "1.2.124" : meta.version);
        String sdkVer = paramOr(appId, "sdkVer", "1.9.9");
        String appKey = paramOr(appId, "appKey", "abcc5ca15e4a138a39cf65c59ab09c71");
        String channel = meta.channel == null || meta.channel.isEmpty() ? "other" : meta.channel;
        String virtualCode = new SimpleDateFormat("yyyyMMddHHmmss", Locale.CHINA).format(new Date())
                + "-" + (1000000000 + RANDOM.nextInt(900000000)) + "--" + (10000000 + RANDOM.nextInt(90000000));

        JSONObject game = new JSONObject();
        game.put("game_id", gameId);
        game.put("game_name", gameName);
        game.put("game_ver", gameVer);

        JSONObject device = new JSONObject();
        device.put("screen_height", 2400);
        device.put("screen_width", 1080);
        device.put("device_id", "h5");
        device.put("ios_idfa", "");
        device.put("android_imei", "");
        device.put("android_adv_id", "");
        device.put("android_id", "");
        device.put("device_name", "Android");
        device.put("os_ver", "undefined");
        device.put("sdk_ver", sdkVer);
        device.put("package_name", gameName);
        device.put("os_type", Build.VERSION.RELEASE == null ? "17" : Build.VERSION.RELEASE);
        device.put("net_type", "0");
        device.put("user_agent", "");
        device.put("imsi", "");
        device.put("wifi_name", "");
        device.put("mac", "");
        device.put("brand", "undefined");
        device.put("model", Build.MODEL == null ? "" : Build.MODEL);
        device.put("battery_level", "");
        device.put("screen_brightness", 0);
        device.put("virtual_code", virtualCode);
        JSONObject mini = new JSONObject();
        mini.put("channel", channel);
        JSONObject extra = new JSONObject();
        extra.put("minigame", mini);
        extra.put("minigame_scene", "");
        device.put("extra", extra.toString());

        JSONObject channelPlatform = new JSONObject();
        channelPlatform.put("ad_id", "minigames");
        channelPlatform.put("ios_channel_ad_id", "");
        channelPlatform.put("clue_token", "");

        JSONObject login = new JSONObject();
        login.put("game", game);
        login.put("device", device);
        JSONObject other = new JSONObject();
        other.put("client_time_zone", "+ 08:00");
        other.put("client_ts", System.currentTimeMillis() / 1000L);
        login.put("other", other);
        login.put("channel_platform", channelPlatform);
        JSONObject verify = new JSONObject();
        verify.put("third_open_id", "");
        verify.put("flag", 41);
        verify.put("code", authCode);
        login.put("verify", verify);
        login.put("sign", aidalanSign(login, appKey));
        Map<String, String> jsonHeaders = new LinkedHashMap<>();
        jsonHeaders.put("Content-Type", "application/json; charset=utf-8");
        String loginResp = post("https://member.aidalan.com/v2/oauth/thirdOpenAuthorize",
                login.toString(), jsonHeaders);
        JSONObject lj = new JSONObject(loginResp);
        JSONObject lc = lj.optJSONObject("content");
        String openId = lc == null ? "" : lc.optString("open_id");
        if (lj.optInt("ret") != 1 || openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#aidalan 登录失败，响应=" + shorten(loginResp));
            return false;
        }

        JSONObject report = new JSONObject();
        report.put("game", game);
        report.put("device", device);
        JSONObject other2 = new JSONObject();
        other2.put("client_time_zone", "+ 08:00");
        other2.put("client_ts", System.currentTimeMillis() / 1000L);
        report.put("other", other2);
        report.put("channel_platform", channelPlatform);
        JSONObject verify2 = new JSONObject();
        verify2.put("action_code", action);
        verify2.put("action_finish_channel", channel);
        verify2.put("open_id", openId);
        verify2.put("type", 41);
        report.put("verify", verify2);
        report.put("sign", aidalanSign(report, appKey));

        String resp = post("https://game.aidalan.com/v1/miniGame/gameAction",
                report.toString(), jsonHeaders);
        boolean ok = new JSONObject(resp).optInt("ret") == 1;
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + shorten(resp)));
        logReportResult(meta, ok);
        return ok;
    }

    /** aidalan 签名：统计整段 JSON 中各字母数字字符出现次数，按 A-Za-z0-9 顺序拼接后加 appKey 取 md5。 */
    private static String aidalanSign(JSONObject body, String appKey) throws Exception {
        String raw = body.toString();
        StringBuilder sb = new StringBuilder();
        for (char c = 'A'; c <= 'Z'; c++) {
            sb.append(countChar(raw, c));
        }
        for (char c = 'a'; c <= 'z'; c++) {
            sb.append(countChar(raw, c));
        }
        for (char c = '0'; c <= '9'; c++) {
            sb.append(countChar(raw, c));
        }
        return md5(sb.toString() + appKey);
    }

    private static int countChar(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == c) {
                n++;
            }
        }
        return n;
    }

    private static void putLoginProp(JSONObject body, Map<String, String> props, String k, String v)
            throws Exception {
        body.put(k, v);
        props.put(k, v);
    }

    /**
     * d3games 签名：按最终请求体字段计算，key 排序后拼接 k=v（无分隔符），
     * 排除 sign / ver / pkv、空值、null 与 "0" 值，末尾拼 appKey 取 md5。
     */
    private static String d3Sign(JSONObject body, String appKey) throws Exception {
        List<String> keys = new ArrayList<>();
        for (java.util.Iterator<String> it = body.keys(); it.hasNext(); ) {
            keys.add(it.next());
        }
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            if ("sign".equals(key) || "ver".equals(key) || "pkv".equals(key)) {
                continue;
            }
            Object raw = body.opt(key);
            if (raw == null || JSONObject.NULL.equals(raw)) {
                continue;
            }
            String val = String.valueOf(raw);
            if (val.isEmpty() || "0".equals(val)) {
                continue;
            }
            sb.append(key).append('=').append(val);
        }
        sb.append(appKey);
        return md5(sb.toString());
    }

    /** mg（我叫MT：崛起，masdk）：users/mgLogin/zfb 换 uid/token → miniGame/zfbGameAction。 */
    private static boolean reportMg(Meta meta, String appId, String action, String authCode) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String channel = meta.channel == null || meta.channel.isEmpty() ? "lianyun_senlin_leyuan" : meta.channel;
        String gameId = paramOr(appId, "gameid", "60");
        String pkgId = paramOr(appId, "pkgid", "1600");
        String pkgBnd = paramOr(appId, "pkgbnd", "com.wjmtjq.aliminigame");
        String mgId = paramOr(appId, "mgid", "104");
        String devId = paramOr(appId, "devid", "f75f436ce62577e5c44325c0a0d7f472");
        String sdkHost = paramOr(appId, "host", "https://inland-sdk.lzgame.top");
        String logHost = paramOr(appId, "logHost", "https://inland-log.lzgame.top");
        String appVer = alipayVersion();
        String model = Build.MODEL == null ? "" : Build.MODEL;
        Map<String, String> formHeaders = new LinkedHashMap<>();
        formHeaders.put("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
        String launch = "{\"query\":{\"channel\":" + JSONObject.quote(channel) + "},\"referrerInfo\":{}}";
        JSONObject sys = new JSONObject();
        sys.put("screenWidth", 1080);
        sys.put("screenHeight", 2400);
        sys.put("windowWidth", 392);
        sys.put("windowHeight", 872);
        sys.put("pixelRatio", 2.75);
        sys.put("model", model);
        sys.put("system", Build.VERSION.RELEASE == null ? "" : Build.VERSION.RELEASE);
        sys.put("platform", "Android");
        sys.put("version", appVer);
        sys.put("language", "zh-Hans");
        sys.put("isIphoneXSeries", false);
        sys.put("_os", 0);
        sys.put("appName", "Alipay");
        StringBuilder login = new StringBuilder();
        mgAppend(login, "devid", "");
        mgAppend(login, "gameid", gameId);
        mgAppend(login, "pkgid", pkgId);
        mgAppend(login, "pkgbnd", pkgBnd);
        mgAppend(login, "adid", "");
        mgAppend(login, "promotion_id", "");
        mgAppend(login, "oaid", "");
        mgAppend(login, "imei", "");
        mgAppend(login, "androidid", "");
        mgAppend(login, "osver", "17");
        mgAppend(login, "exmodel", model);
        mgAppend(login, "versioncode", "1");
        mgAppend(login, "os", "0");
        mgAppend(login, "lang", "zh");
        mgAppend(login, "sdkver", "1.4.6");
        mgAppend(login, "appver", appVer);
        mgAppend(login, "apiver", "1");
        mgAppend(login, "reqid", System.currentTimeMillis() + Long.toString(RANDOM.nextInt(0x100000), 36));
        mgAppend(login, "mgquery[channel]", channel);
        mgAppend(login, "channel", channel);
        mgAppend(login, "mg_param[auth_code]", authCode);
        mgAppend(login, "mg_param[isadu]", "0");
        mgAppend(login, "type", "zfb");
        mgAppend(login, "mgid", mgId);
        mgAppend(login, "actived", "0");
        mgAppend(login, "scene", "");
        mgAppend(login, "launch_option", launch);
        mgAppend(login, "system_info", sys.toString());
        String loginResp = post(sdkHost + "/users/mgLogin/zfb", login.toString(), formHeaders);
        JSONObject lj = new JSONObject(loginResp);
        JSONObject ldata = lj.optJSONObject("result");
        if (lj.optInt("code", -1) != 200 || ldata == null) {
            Log.i("游戏任务⏭️[" + meta.name + "]#mg 登录失败，响应=" + shorten(loginResp));
            return false;
        }
        String uid = ldata.optString("uid", "");
        String token = ldata.optString("token", "");
        if (uid.isEmpty() || token.isEmpty()) {
            return false;
        }
        StringBuilder report = new StringBuilder();
        mgAppend(report, "devid", devId);
        mgAppend(report, "gameid", gameId);
        mgAppend(report, "pkgid", pkgId);
        mgAppend(report, "pkgbnd", pkgBnd);
        mgAppend(report, "adid", "");
        mgAppend(report, "promotion_id", "");
        mgAppend(report, "oaid", "");
        mgAppend(report, "imei", "");
        mgAppend(report, "androidid", "");
        mgAppend(report, "osver", "17");
        mgAppend(report, "exmodel", model);
        mgAppend(report, "versioncode", "1");
        mgAppend(report, "os", "0");
        mgAppend(report, "lang", "zh");
        mgAppend(report, "sdkver", "1.4.6");
        mgAppend(report, "appver", appVer);
        mgAppend(report, "apiver", "1");
        mgAppend(report, "reqid", System.currentTimeMillis() + Long.toString(RANDOM.nextInt(0x100000), 36));
        mgAppend(report, "uid", uid);
        mgAppend(report, "mgid", mgId);
        mgAppend(report, "action_code", action);
        mgAppend(report, "action_finish_channel", channel);
        Map<String, String> reportHeaders = new LinkedHashMap<>(formHeaders);
        reportHeaders.put("Token", token);

        String resp = post(logHost + "/miniGame/zfbGameAction", report.toString(), reportHeaders);
        JSONObject rj = new JSONObject(resp);
        boolean ok = rj.optInt("code", -1) == 200;
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + shorten(resp)));
        logReportResult(meta, ok);
        return ok;
    }

    private static void mgAppend(StringBuilder sb, String key, String value) throws Exception {
        if (sb.length() > 0) {
            sb.append('&');
        }
        sb.append(URLEncoder.encode(key, "UTF-8")).append('=')
                .append(URLEncoder.encode(value == null ? "" : value, "UTF-8"));
    }

    /** ckppx（彩块砰砰消）：WebSocket 二进制帧（4字节大端 msgType + protobuf），1001 登录 → 30012 行为上报。 */
    private static boolean reportCkppx(Meta meta, String action, String authCode) {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        WsConn conn = null;
        try {
            conn = WsConn.connect("gz.alipaygames.com", 8090);
            if (conn == null) {
                return false;
            }
            ByteArrayOutputStream login = new ByteArrayOutputStream();
            pbString(login, 3, authCode);
            pbVarintField(login, 2, 3);
            pbVarintField(login, 4, 1);
            conn.send(ckppxMsg(1001, login.toByteArray()));
            long deadline = System.currentTimeMillis() + 8000L;
            byte[] ticket = null;
            while (System.currentTimeMillis() < deadline) {
                byte[] msg = conn.readMessage();
                if (msg == null || msg.length < 4) {
                    return false;
                }
                int type = ((msg[0] & 0xFF) << 24) | ((msg[1] & 0xFF) << 16)
                        | ((msg[2] & 0xFF) << 8) | (msg[3] & 0xFF);
                if (type == 1002) {
                    Map<Integer, Object> fields = pbParse(msg, 4);
                    Object code = fields.get(1);
                    long codeVal = code instanceof Number ? ((Number) code).longValue() : -1;
                    Object t = fields.get(4);
                    ticket = t instanceof byte[] ? (byte[]) t : null;
                    if (codeVal != 0 || ticket == null) {
                        Log.i("游戏任务⏭️[" + meta.name + "]#ckppx 登录失败 code=" + codeVal);
                        return false;
                    }
                    break;
                }
            }
            if (ticket == null) {
                return false;
            }
            String channel = meta.channel == null || meta.channel.isEmpty() ? "other" : meta.channel;
            String date = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
            String outBizNo = "ckppx-" + System.currentTimeMillis() + "-" + randomHex(8);
            ByteArrayOutputStream report = new ByteArrayOutputStream();
            pbString(report, 1, action);
            pbString(report, 2, channel);
            pbString(report, 3, date);
            pbString(report, 4, outBizNo);

            conn.send(ckppxMsg(30012, report.toByteArray()));
            boolean ok = false;
            deadline = System.currentTimeMillis() + 8000L;
            while (System.currentTimeMillis() < deadline) {
                byte[] msg = conn.readMessage();
                if (msg == null || msg.length < 4) {
                    break;
                }
                int type = ((msg[0] & 0xFF) << 24) | ((msg[1] & 0xFF) << 16)
                        | ((msg[2] & 0xFF) << 8) | (msg[3] & 0xFF);
                if (type == 30013) {
                    Map<Integer, Object> fields = pbParse(msg, 4);
                    Object status = fields.get(1);
                    ok = status instanceof Number && ((Number) status).longValue() == 0L;
                    break;
                }
            }
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败"));
            logReportResult(meta, ok);
            return ok;
        } catch (Throwable t) {
            Log.i("游戏任务⏭️[" + meta.name + "]#ckppx 异常:" + t.getMessage());
            return false;
        } finally {
            if (conn != null) {
                conn.close();
            }
        }
    }

    private static byte[] ckppxMsg(int type, byte[] pb) {
        byte[] out = new byte[pb.length + 4];
        out[0] = (byte) (type >>> 24);
        out[1] = (byte) (type >>> 16);
        out[2] = (byte) (type >>> 8);
        out[3] = (byte) type;
        System.arraycopy(pb, 0, out, 4, pb.length);
        return out;
    }

    private static void pbVarint(ByteArrayOutputStream out, long v) {
        while ((v & ~0x7FL) != 0) {
            out.write((int) ((v & 0x7F) | 0x80));
            v >>>= 7;
        }
        out.write((int) v);
    }

    private static void pbVarintField(ByteArrayOutputStream out, int field, long v) {
        pbVarint(out, field << 3);
        pbVarint(out, v);
    }

    private static void pbString(ByteArrayOutputStream out, int field, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        pbVarint(out, (field << 3) | 2);
        pbVarint(out, b.length);
        out.write(b, 0, b.length);
    }

    private static Map<Integer, Object> pbParse(byte[] buf, int off) {
        Map<Integer, Object> map = new HashMap<>();
        int pos = off;
        while (pos < buf.length) {
            long tag = 0;
            int shift = 0;
            while (pos < buf.length) {
                int b = buf[pos++] & 0xFF;
                tag |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) {
                    break;
                }
                shift += 7;
            }
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (wire == 0) {
                long val = 0;
                shift = 0;
                while (pos < buf.length) {
                    int b = buf[pos++] & 0xFF;
                    val |= (long) (b & 0x7F) << shift;
                    if ((b & 0x80) == 0) {
                        break;
                    }
                    shift += 7;
                }
                map.put(field, val);
            } else if (wire == 2) {
                long len = 0;
                shift = 0;
                while (pos < buf.length) {
                    int b = buf[pos++] & 0xFF;
                    len |= (long) (b & 0x7F) << shift;
                    if ((b & 0x80) == 0) {
                        break;
                    }
                    shift += 7;
                }
                int l = (int) len;
                if (l < 0 || pos + l > buf.length) {
                    break;
                }
                byte[] data = new byte[l];
                System.arraycopy(buf, pos, data, 0, l);
                pos += l;
                map.put(field, data);
            } else if (wire == 1) {
                pos += 8;
            } else if (wire == 5) {
                pos += 4;
            } else {
                break;
            }
        }
        return map;
    }

    private static final class WsConn {
        final javax.net.ssl.SSLSocket socket;
        final java.io.InputStream in;
        final java.io.OutputStream out;

        WsConn(javax.net.ssl.SSLSocket socket) throws java.io.IOException {
            this.socket = socket;
            this.in = new java.io.BufferedInputStream(socket.getInputStream());
            this.out = socket.getOutputStream();
        }

        static WsConn connect(String host, int port) throws Exception {
            javax.net.ssl.SSLSocket sock = (javax.net.ssl.SSLSocket)
                    javax.net.ssl.SSLSocketFactory.getDefault().createSocket(host, port);
            sock.setSoTimeout(8000);
            sock.startHandshake();
            String key = Base64.encodeToString(randomHex(16).getBytes(StandardCharsets.UTF_8),
                    Base64.NO_WRAP);
            String req = "GET / HTTP/1.1\r\nHost: " + host + ":" + port
                    + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: " + key
                    + "\r\nSec-WebSocket-Version: 13\r\n\r\n";
            java.io.OutputStream os = sock.getOutputStream();
            os.write(req.getBytes(StandardCharsets.UTF_8));
            os.flush();
            java.io.InputStream is = new java.io.BufferedInputStream(sock.getInputStream());
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int b;
            while ((b = is.read()) >= 0) {
                head.write(b);
                byte[] arr = head.toByteArray();
                if (arr.length >= 4 && arr[arr.length - 4] == '\r' && arr[arr.length - 3] == '\n'
                        && arr[arr.length - 2] == '\r' && arr[arr.length - 1] == '\n') {
                    break;
                }
                if (arr.length > 4096) {
                    break;
                }
            }
            String resp = new String(head.toByteArray(), StandardCharsets.UTF_8);
            if (!resp.contains(" 101")) {
                sock.close();
                return null;
            }
            return new WsConn(sock);
        }

        void send(byte[] payload) throws java.io.IOException {
            out.write(0x82);
            int len = payload.length;
            if (len < 126) {
                out.write(0x80 | len);
            } else if (len < 65536) {
                out.write(0x80 | 126);
                out.write((len >>> 8) & 0xFF);
                out.write(len & 0xFF);
            } else {
                out.write(0x80 | 127);
                for (int i = 7; i >= 0; i--) {
                    out.write((int) ((long) len >>> (8 * i)) & 0xFF);
                }
            }
            byte[] mask = new byte[4];
            RANDOM.nextBytes(mask);
            out.write(mask);
            byte[] masked = new byte[len];
            for (int i = 0; i < len; i++) {
                masked[i] = (byte) (payload[i] ^ mask[i & 3]);
            }
            out.write(masked);
            out.flush();
        }

        private void readFully(byte[] buf) throws java.io.IOException {
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) {
                    throw new java.io.IOException("ws closed");
                }
                off += n;
            }
        }

        byte[] readMessage() throws java.io.IOException {
            ByteArrayOutputStream full = null;
            while (true) {
                int b0 = in.read();
                if (b0 < 0) {
                    return null;
                }
                int b1 = in.read();
                if (b1 < 0) {
                    return null;
                }
                boolean fin = (b0 & 0x80) != 0;
                int op = b0 & 0x0F;
                long len = b1 & 0x7F;
                if (len == 126) {
                    int hi = in.read() & 0xFF;
                    int lo = in.read() & 0xFF;
                    len = (hi << 8) | lo;
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) {
                        len = (len << 8) | (in.read() & 0xFF);
                    }
                }
                byte[] mask = null;
                if ((b1 & 0x80) != 0) {
                    mask = new byte[4];
                    readFully(mask);
                }
                byte[] data = new byte[(int) len];
                readFully(data);
                if (mask != null) {
                    for (int i = 0; i < data.length; i++) {
                        data[i] ^= mask[i & 3];
                    }
                }
                if (op == 0x9) {
                    sendControl(0x8A, data);
                    continue;
                }
                if (op == 0x8) {
                    return null;
                }
                if (op == 0xA) {
                    continue;
                }
                if (full == null) {
                    full = new ByteArrayOutputStream();
                }
                full.write(data);
                if (fin) {
                    return full.toByteArray();
                }
            }
        }

        private void sendControl(int firstByte, byte[] payload) throws java.io.IOException {
            out.write(firstByte);
            out.write(0x80 | payload.length);
            byte[] mask = new byte[4];
            RANDOM.nextBytes(mask);
            out.write(mask);
            for (int i = 0; i < payload.length; i++) {
                out.write(payload[i] ^ mask[i & 3]);
            }
            out.flush();
        }

        void close() {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** ewan（疯狂水世界）：协议 300003 登录换 mopenid → 300026 动作上报，body 为 base64(URL编码 JSON)。 */
    private static boolean reportEwan(Meta meta, String appId, String action, String authCode) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String ewanAppId = paramOr(appId, "appid", "26028759");
        String aid = paramOr(appId, "aid", "14021588");
        String packetId = paramOr(appId, "packetid", "70000410");
        String cid = paramOr(appId, "cid", "1711");
        String gameVersion = paramOr(appId, "gameversion", "1.0.0");
        String channel = meta.channel == null || meta.channel.isEmpty() ? "other" : meta.channel;
        String deviceCode;
        synchronized (MiniGameVendorReporter.class) {
            if (EWAN_DEVICE_CODE == null || EWAN_DEVICE_CODE.isEmpty()) {
                EWAN_DEVICE_CODE = randomHexUpper(32);
            }
            deviceCode = EWAN_DEVICE_CODE;
        }
        String adInfo = Base64.encodeToString(nebulaEncodeUriComponent(
                new JSONObject().put("channel", channel).toString())
                .getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        JSONObject safeArea = new JSONObject();
        safeArea.put("bottom", 872);
        safeArea.put("height", 828);
        safeArea.put("left", 0);
        safeArea.put("right", 392);
        safeArea.put("top", 44);
        safeArea.put("width", 392);
        JSONObject login = new JSONObject();
        login.put("pixelRatio", 2.75);
        login.put("screenWidth", 1080);
        login.put("screenHeight", 2400);
        login.put("windowWidth", 392);
        login.put("windowHeight", 872);
        login.put("language", "zh_CN");
        login.put("version", "12.12.66.8000");
        login.put("platform", "Android");
        login.put("phoneModel", Build.MODEL == null ? "" : Build.MODEL);
        login.put("safeArea", safeArea);
        login.put("screenTop", 0);
        login.put("screenType", "COMPACT");
        login.put("statusBarHeight", 44);
        login.put("SDKVersion", "2.2.19");
        login.put("model", Build.MODEL == null ? "" : Build.MODEL);
        login.put("system", Build.VERSION.RELEASE == null ? "" : Build.VERSION.RELEASE);
        login.put("isIphoneXSeries", false);
        login.put("isPC", false);
        login.put("ttvisitback", 0);
        login.put("shareposition", 0);
        login.put("shareserverid", "");
        login.put("shareroleid", "");
        login.put("traceId", adInfo);
        login.put("startupArgs", adInfo);
        login.put("appid", ewanAppId);
        login.put("aid", aid);
        login.put("packetid", packetId);
        login.put("linkid", packetId);
        login.put("cid", cid);
        login.put("channelid", cid);
        login.put("gameversion", gameVersion);
        login.put("devicecode", deviceCode);
        login.put("placingpopup", "1");
        login.put("userActiveFlagSwitch", 0);
        login.put("enableCouponPay", 0);
        login.put("isauthoriza", 0);
        login.put("openid", "");
        login.put("protocol", "300003");
        login.put("code", authCode);
        login.put("adinfo", adInfo);
        login.put("channelType", "1");
        JSONObject lr = ewanPost(login);
        if (lr == null || lr.optInt("status", -1) != 200) {
            Log.i("游戏任务⏭️[" + meta.name + "]#ewan 登录失败，响应="
                    + (lr == null ? "null" : shorten(lr.toString())));
            return false;
        }
        String mOpenId = lr.optString("mopenid", "");
        if (mOpenId.isEmpty()) {
            return false;
        }
        JSONObject report = new JSONObject();
        report.put("protocol", "300026");
        report.put("appid", ewanAppId);
        report.put("openid", mOpenId);
        report.put("actioncode", action);
        report.put("actionfinishchannel", channel);
        report.put("giftnum", aid + "|" + mOpenId + "|" + System.currentTimeMillis());
        report.put("platform", "android");

        JSONObject rr = ewanPost(report);
        boolean ok = rr != null && rr.optInt("status", -1) == 200;
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + (rr == null ? "null" : shorten(rr.toString()))));
        logReportResult(meta, ok);
        return ok;
    }

    private static JSONObject ewanPost(JSONObject payload) {
        try {
            String encoded = nebulaEncodeUriComponent(payload.toString());
            String body = Base64.encodeToString(encoded.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Content-Type", "text/plain");
            String resp = post("https://minigame.ewan.cn/minigame", body, headers);
            if (resp == null) {
                return null;
            }
            String trimmed = resp.replaceAll("\\s+", "");
            if (trimmed.startsWith("{")) {
                return new JSONObject(trimmed);
            }
            String decoded = new String(Base64.decode(trimmed, Base64.DEFAULT), StandardCharsets.UTF_8);
            decoded = java.net.URLDecoder.decode(decoded, "UTF-8");
            return new JSONObject(decoded);
        } catch (Throwable t) {
            Log.i("游戏任务⏭️ewan 请求异常:" + t.getMessage());
            return null;
        }
    }

    private static volatile String EWAN_DEVICE_CODE;

    /** nebulamy（下方了等新版星云 SDK）：/account/user/detail 换 open_id → behavior/report。 */
    private static boolean reportNebulaMy(Meta meta, String appId, String action, String authCode) throws Exception {
        if (authCode == null || authCode.isEmpty() || meta.appKey.isEmpty() || meta.nebulaAppId.isEmpty()) {
            return false;
        }
        String passport = paramOr(appId, "passportCode", "alipayminigame");
        String payment = paramOr(appId, "paymentCode", "alipayminigame");
        String sdkVer = paramOr(appId, "sdkVersion", "3.4.55");
        String deviceId;
        synchronized (MiniGameVendorReporter.class) {
            if (NEBULA_DEVICE_ID == null || NEBULA_DEVICE_ID.isEmpty()) {
                NEBULA_DEVICE_ID = randomHex(32);
            }
            deviceId = NEBULA_DEVICE_ID;
        }
        long ts = System.currentTimeMillis() / 1000L;
        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("company_id", meta.companyId);
        scope.put("app_id", meta.nebulaAppId);
        scope.put("channel_id", parseNebulaChannelId(meta.channelId));
        scope.put("union_id", "");
        scope.put("open_id", "");
        scope.put("device_id", deviceId);
        scope.put("startup_id", deviceId);
        scope.put("payment_code", payment);
        scope.put("passport_code", passport);
        scope.put("os", 1);
        scope.put("network_mode", 1);
        scope.put("device_type", Build.MODEL == null ? "" : Build.MODEL);
        scope.put("os_version", Build.VERSION.RELEASE == null ? "" : Build.VERSION.RELEASE);
        scope.put("sdk_version", sdkVer);
        scope.put("timestamp", ts);
        scope.put("is_debug", 0);

        Map<String, Object> loginArgs = new LinkedHashMap<>(scope);
        loginArgs.put("game_version", meta.version == null || meta.version.isEmpty() ? "1.0.0" : meta.version);
        loginArgs.put("user_id", "0");
        loginArgs.put("code", authCode);
        loginArgs.put("passport_code", passport);
        JSONObject loginBody = nebulaMySign(loginArgs, meta.appKey);
        Map<String, String> jsonHeaders = new LinkedHashMap<>();
        jsonHeaders.put("content-type", "application/json; charset=utf-8");
        String loginResp = post("https://gate-nebula.737.com/account/user/detail",
                loginBody.toString(), jsonHeaders);
        JSONObject lr = new JSONObject(loginResp);
        JSONObject data = lr.optJSONObject("data");
        JSONObject user = data == null ? null : data.optJSONObject("user");
        String userId = user == null ? "" : user.optString("user_id", "");
        String openId = data == null ? "" : data.optString("open_id", "");
        String unionId = data == null ? "" : data.optString("union_id", "");
        if (lr.optInt("status", -1) != 0 || userId.isEmpty() || openId.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#nebulamy 登录失败，响应=" + shorten(loginResp));
            return false;
        }
        String channel = meta.channel == null || meta.channel.isEmpty() ? "other" : meta.channel;
        String date = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
        String baseJson = "{\"action_code\":" + JSONObject.quote(action)
                + ",\"action_finish_date\":" + JSONObject.quote(date)
                + ",\"action_finish_channel\":" + JSONObject.quote(channel)
                + ",\"open_id\":" + JSONObject.quote(openId)
                + ",\"user_id\":" + JSONObject.quote(userId) + "}";
        Map<String, Object> reportArgs = new LinkedHashMap<>(scope);
        reportArgs.put("union_id", unionId);
        reportArgs.put("open_id", openId);
        reportArgs.put("action_code", action);
        reportArgs.put("action_finish_date", date);
        reportArgs.put("action_finish_channel", channel);
        reportArgs.put("user_id", userId);
        reportArgs.put("out_biz_no", md5(baseJson));
        reportArgs.put("timestamp", System.currentTimeMillis() / 1000L);
        JSONObject reportBody = nebulaMySign(reportArgs, meta.appKey);

        String resp = post("https://api-combine.feiyu.com/v1/alipayMiniGame/behavior/report",
                reportBody.toString(), jsonHeaders);
        JSONObject rr = new JSONObject(resp);
        boolean ok = rr.optInt("status", -1) == 0;
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + " 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + shorten(resp)));
        logReportResult(meta, ok);
        return ok;
    }

    private static Object parseNebulaChannelId(String channelId) {
        try {
            return Long.parseLong(channelId);
        } catch (Throwable ignored) {
            return channelId == null ? "" : channelId;
        }
    }

    private static JSONObject nebulaMySign(Map<String, Object> args, String key) throws Exception {
        Map<String, Object> t = new LinkedHashMap<>(args);
        t.put("sign_type", "md5");
        t.put("sign_nonce", randomNebulaNonce());
        t.put("sign_version", "1.0");
        java.util.List<String> keys = new java.util.ArrayList<>(t.keySet());
        Collections.sort(keys);
        StringBuilder raw = new StringBuilder();
        for (String k : keys) {
            Object v = t.get(k);
            if (v == null) {
                continue;
            }
            if (raw.length() > 0) {
                raw.append('&');
            }
            raw.append(k).append('=');
            if (v instanceof JSONObject || v instanceof JSONArray) {
                raw.append(v);
            } else {
                raw.append(String.valueOf(v));
            }
        }
        String sign = md5(nebulaEncodeUriComponent(raw.toString()) + "&" + key);
        JSONObject jo = new JSONObject();
        for (String k : keys) {
            Object v = t.get(k);
            if (v != null) {
                jo.put(k, v);
            }
        }
        jo.put("sign", sign);
        return jo;
    }

    private static String nebulaEncodeUriComponent(String s) {
        StringBuilder sb = new StringBuilder();
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            char ch = (char) c;
            boolean keep = (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')
                    || (ch >= '0' && ch <= '9') || ch == '-' || ch == '_' || ch == '.' || ch == '~';
            if (keep) {
                sb.append(ch);
            } else {
                sb.append('%').append(String.format("%02X", c));
            }
        }
        return sb.toString();
    }

    private static String randomNebulaNonce() {
        String chars = "ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678";
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            sb.append(chars.charAt(RANDOM.nextInt(chars.length())));
        }
        return sb.toString();
    }

    private static volatile String NEBULA_DEVICE_ID;

    /** tanwan（龙迹）：ali/authorized 登录换 token/openId，sign = md5("Basic_" + APPID + AUTH_KEY + time秒) */
    private static boolean reportTanwan(Meta meta, String appId, String action, String authCode,
                                        Map<String, String> headers) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String base = "https://xyxapi.tanwan.com";
        String tanwanAppId = "18426";
        String authKey = "87cff45a979e4bece3d8cf55961cf696";
        long time = System.currentTimeMillis() / 1000L;
        String sign = md5("Basic_" + tanwanAppId + authKey + time);
        String traceId = UUID.randomUUID().toString().replace("-", "");
        String requestId = UUID.randomUUID().toString().replace("-", "");
        String form = "agent_id=605386&appid=" + tanwanAppId + "&site_id=40852549"
                + "&time=" + time + "&sign=" + sign
                + "&mini_type=ali&mtype=52302&sdk_version_code=3"
                + "&trace_id=" + traceId + "&request_id=" + requestId
                + "&query_data=" + URLEncoder.encode("{}", "UTF-8")
                + "&code=" + URLEncoder.encode(authCode, "UTF-8");
        Map<String, String> formHeaders = new LinkedHashMap<>(headers);
        formHeaders.put("content-type", "application/x-www-form-urlencoded");
        String resp = post(base + "/ali/authorized", form, formHeaders);
        JSONObject jo = new JSONObject(resp);
        JSONObject data = jo.optJSONObject("data");
        JSONObject authInfo = data == null ? null : data.optJSONObject("authInfo");
        String token = authInfo == null ? "" : authInfo.optString("access_token");
        if (token.isEmpty()) {
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#tanwan 登录未取到 token，响应="
                    + (resp.length() > 200 ? resp.substring(0, 200) : resp));
            return false;
        }
        String openId = authInfo.optString("openId");
        String uid = authInfo.optString("uid", data == null ? "" : data.optString("uid"));
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#tanwan 登录成功 openId=" + openId);
        // 行为日志（v2022/user_game_log）：服务端不校验签名，只认参数
        long now = System.currentTimeMillis() / 1000L;
        String logBody = "additional_parameters=&agent_id=605386&app_version=12.12.66.8000"
                + "&app_version_code=0&appid=" + tanwanAppId
                + "&data_type=1&event_type=&is_internal=0&mtype=52302&os=android"
                + "&placeid=40852549&role_id=0&role_level=0&sdk_version=2.0.0"
                + "&sdk_version_code=0&server_id=0&site_id=40852549&system_version=17"
                + "&time=" + now + "&user_id=" + URLEncoder.encode(uid, "UTF-8")
                + "&user_name=" + URLEncoder.encode(uid, "UTF-8") + "&vip_level=0";
        String logResp = post("https://sdklogapi.tanwan.com/v2022/user_game_log",
                logBody, formHeaders);
        boolean ok = false;
        try {
            ok = new JSONObject(logResp).optInt("error_code", -1) == 0;
        } catch (Throwable ignored) {
        }
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#tanwan 上报 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + logResp));
        logReportResult(meta, ok);
        return ok;
    }

    /** awsdk / 3zonegame（欢乐战三国）：power-sdk 登录换 token → data/access 上报，sign = md5(awAppId + time秒 + uuid) */
    private static boolean reportAwSdk(Meta meta, String appId, String action, String authCode,
                                       Map<String, String> headers) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String awAppId = paramOr(appId, "awAppId", "hiis7zq603r8f60x");
        String channelId = paramOr(appId, "channelId", "sdk3000092000");
        String pkg = paramOr(appId, "packageName", "com.awsdk.hlzsg.zfb");
        String base = "https://power-sdk.jjmkj.cn/power-sdk/h5";
        String uuid = "awsdk-" + UUID.randomUUID().toString();
        long time = System.currentTimeMillis() / 1000L;
        String common = "client=h5&app_id=" + awAppId + "&channel_id=" + channelId
                + "&app_version=2.4.8&sdk_version=2.4.24&package_name=" + pkg
                + "&os=android&system=" + URLEncoder.encode(Build.VERSION.RELEASE, "UTF-8")
                + "&manufacturer=" + URLEncoder.encode(Build.MANUFACTURER, "UTF-8")
                + "&model=" + URLEncoder.encode(Build.MODEL, "UTF-8")
                + "&network_type=wifi&carrier=&uuid=" + uuid + "&time=" + time + "&scene=none";
        String launch = new JSONObject()
                .put("query", new JSONObject().put("channel", meta.channel))
                .put("path", "").put("referrerInfo", new JSONObject()).toString();
        String loginUrl = base + "/user/login?" + common
                + "&login_type=LOGIN_ALIPAY&session_id=" + URLEncoder.encode(authCode, "UTF-8")
                + "&ext=" + URLEncoder.encode(launch, "UTF-8");
        String loginResp = request("GET", loginUrl, "", headers);
        JSONObject loginJson = new JSONObject(loginResp);
        String token = findString(loginJson, "token");
        if (loginJson.optInt("code", -1) != 200 || token.isEmpty()) {
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#awsdk 登录失败，响应=" + loginResp);
            return false;
        }
        String sign = md5(awAppId + time + uuid);
        String reportUrl = base + "/data/access?" + common + "&token=" + URLEncoder.encode(token, "UTF-8")
                + "&sign=" + sign;
        Map<String, String> jsonHeaders = new LinkedHashMap<>(headers);
        jsonHeaders.put("content-type", "application/json");

        // 对齐官方真实游玩序列：先上报 alipay_biz_game_play 会话事件，业务动作的 properties 官方为空对象
        JSONObject playBody = new JSONObject();
        playBody.put("event_id", "alipay_biz_game_play");
        playBody.put("properties", new JSONObject());
        post(reportUrl, playBody.toString(), jsonHeaders);
        Thread.sleep(300L);
        JSONObject body = new JSONObject();
        body.put("event_id", action);
        body.put("properties", new JSONObject());
        String resp = post(reportUrl, body.toString(), jsonHeaders);
        boolean ok = new JSONObject(resp).optInt("code", -1) == 200;
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#awsdk[" + action + "]厂商响应=" + resp);
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#awsdk 上报[" + action + "] 结果=" + (ok ? "成功" : "失败")
                + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /** huanyou7（不良人破局）：预登录拿 uniDeviceId → 换 openId → stat/event 上报 role_data；sign=md5(排序非空值#拼接+AppKey) */
    private static boolean reportHuanyou7(Meta meta, String appId, String action, String authCode,
                                          Map<String, String> headers) throws Exception {
        if (authCode == null || authCode.isEmpty()) {
            return false;
        }
        String gameId = paramOr(appId, "appId", "23");
        String channelId = paramOr(appId, "channelId", "23031");
        String appKey = paramOr(appId, "appKey", "WVJoPlne1LFJDKVIIPC2YLoPWr");
        String base = "https://gw.huanyou7.com";
        Map<String, String> formHeaders = new LinkedHashMap<>(headers);
        formHeaders.put("content-type", "application/x-www-form-urlencoded");
        formHeaders.put("X-Client-Game-Id", gameId);

        String deviceUuid = UUID.randomUUID().toString();
        JSONObject device = new JSONObject();
        device.put("deviceId", deviceUuid);
        JSONObject deviceJson = huanyou7Post(base + "/ufo/api/" + gameId + "/user/device",
                device, gameId, channelId, meta, appKey, formHeaders);
        if (deviceJson.optInt("code", -1) != 1) {
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#huanyou7 设备注册失败，" + deviceJson);
        }

        // 预登录：拿服务端下发的 uniDeviceId（统计接口的 distinctId/extraProperties 要用）
        JSONObject advert = new JSONObject();
        advert.put("preType", 1);
        advert.put("deviceId", deviceUuid);
        advert.put("preData", new JSONObject().put("code", authCode).toString());
        JSONObject advertJson = huanyou7Post(base + "/ufo/api/" + gameId + "/user/advert",
                advert, gameId, channelId, meta, appKey, formHeaders);
        JSONObject advertData = advertJson.optJSONObject("data");
        String uniDeviceId = advertData == null ? "" : advertData.optString("uniDeviceId", "");
        String advertOpenId = advertData == null ? "" : advertData.optString("openId", "");
        if (uniDeviceId.isEmpty()) {
            // 预登录无数据时回退到渠道授权码登录
            uniDeviceId = deviceUuid;
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#huanyou7 预登录无数据，回退授权码登录，" + advertJson);
        }

        JSONObject loginParams = new JSONObject();
        loginParams.put("data", new JSONObject().put("code", authCode).toString());
        JSONObject loginJson = huanyou7Post(base + "/ufo/api/" + gameId + "/user/token",
                loginParams, gameId, channelId, meta, appKey, formHeaders);
        String userId = findString(loginJson, "userId");
        if (loginJson.optInt("code", -1) != 1 || userId.isEmpty()) {
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#huanyou7 登录失败，" + loginJson);
            return false;
        }
        String openId = findString(loginJson, "channelUserId");
        if (openId.isEmpty()) {
            openId = advertOpenId;
        }
        if (openId.isEmpty()) {
            openId = userId;
        }
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#huanyou7 userId=" + userId
                + "#uniDeviceId=" + uniDeviceId);

        long now = System.currentTimeMillis();
        JSONObject extra = new JSONObject();
        extra.put("sdkType", 3);
        extra.put("model", Build.MODEL);
        extra.put("timeZone", "-" + (java.util.TimeZone.getDefault().getOffset(now) / 3600000));
        extra.put("osType", 2);
        extra.put("osVersion", Build.VERSION.RELEASE);
        extra.put("uniDeviceId", uniDeviceId);
        extra.put("networkType", "wifi");
        extra.put("resolution", "1080x2400");
        extra.put("appVersion", "1.0.0");
        extra.put("openId", openId);
        extra.put("language", "zh-CN");
        extra.put("adExtra", new JSONObject().put("channel", meta.channel).toString());

        JSONObject eventData = new JSONObject();
        eventData.put("action_code", action);
        eventData.put("action_finish_date",
                new java.text.SimpleDateFormat("yyyy/MM/dd HH:mm:ss", java.util.Locale.CHINA).format(new Date(now)));
        eventData.put("action_finish_channel", meta.channel);
        eventData.put("out_biz_no", UUID.randomUUID().toString());
        eventData.put("open_id", openId);
        JSONObject eventProps = new JSONObject();
        eventProps.put("serverId", "1");
        eventProps.put("serverName", "");
        eventProps.put("roleId", userId);
        eventProps.put("roleName", "");
        eventProps.put("roleLevel", "1");
        eventProps.put("roleEventType", 1);
        eventProps.put("roleEventKey", action);
        eventProps.put("roleEventData", eventData);

        JSONObject stat = new JSONObject();
        stat.put("appId", gameId);
        stat.put("channelId", channelId);
        stat.put("ts", now);
        stat.put("distinctId", uniDeviceId);
        stat.put("eventName", "role_data");
        stat.put("eventTime", now);
        stat.put("extraProperties", extra.toString());
        stat.put("eventProperties", eventProps.toString());
        stat.put("sign", huanyou7Sign(stat, appKey));
        stat.put("userId", userId);
        JSONObject resp = new JSONObject(post(base + "/gdr/api/" + gameId + "/stat/event",
                huanyou7Form(stat), formHeaders));
        boolean ok = resp.optInt("code", -1) == 1;
        Log.i("游戏任务💥厂商上报[" + meta.name + "]#huanyou7 上报[" + action + "] 结果="
                + (ok ? "成功" : "失败") + (ok ? "" : "，响应=" + resp));
        logReportResult(meta, ok);
        return ok;
    }

    /** 补公共参数 + 签名后 POST，返回解析后的 JSON。 */
    private static JSONObject huanyou7Post(String url, JSONObject params, String gameId,
                                           String channelId, Meta meta, String appKey,
                                           Map<String, String> headers) throws Exception {
        putHuanyou7Common(params, gameId, channelId, meta);
        params.put("sign", huanyou7Sign(params, appKey));
        return new JSONObject(post(url, huanyou7Form(params), headers));
    }

    private static void putHuanyou7Common(JSONObject params, String gameId, String channelId,
                                         Meta meta) throws Exception {
        params.put("appId", gameId);
        params.put("channelId", channelId);
        params.put("ts", System.currentTimeMillis() / 1000L);
        params.put("version", "1.0");
        params.put("apiVersion", "1.0");
        params.put("model", Build.MODEL);
        params.put("resolution", "1080x2400");
        params.put("net", "wifi");
        params.put("os", "android");
        params.put("osv", Build.VERSION.RELEASE);
        params.put("adExtra", new JSONObject().put("channel", meta.channel).toString());
    }

    private static String huanyou7Sign(JSONObject params, String appKey) throws Exception {
        List<String> keys = new ArrayList<>();
        for (java.util.Iterator<String> it = params.keys(); it.hasNext(); ) {
            keys.add(it.next());
        }
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        for (String k : keys) {
            String v = params.optString(k, "");
            if (!v.isEmpty() && !"0".equals(v)) {
                if (sb.length() > 0) {
                    sb.append('#');
                }
                sb.append(v);
            }
        }
        if (sb.length() > 0) {
            sb.append('#');
        }
        sb.append(appKey);
        return md5(sb.toString());
    }

    private static String huanyou7Form(JSONObject params) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (java.util.Iterator<String> it = params.keys(); it.hasNext(); ) {
            String k = it.next();
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(k).append('=').append(URLEncoder.encode(params.getString(k), "UTF-8"));
        }
        return sb.toString();
    }


    /** 奇幻果园（掌玩）会话与农场状态：地块、库存、居民订单都来自登录/命令响应的增量。 */
    private static final Map<String, ZhwFarm> ZHANGWAN_FARMS = new HashMap<>();

    /** completeResident 居民位轮换：真人按 1/2 两个位交替下单，这里同样交替。 */
    private static int zhangwanResidentSlot = 1;

    /** 每个居民位最近一次下单成功的时刻（毫秒）；同一位在冷却内再下单必然返回
     * {@code Fun_4Model_complete_time_error}（实测 20s 内必失败、22s 后可用）。 */
    private static final long[] ZHANGWAN_SLOT_DONE_AT = new long[3];

    /** 居民订单冷却等待：同一居民位两单之间的最小间隔。 */
    private static final long ZHANGWAN_RESIDENT_COOLDOWN_MS = 22000L;

    /** 单次上报里农场循环的时间上限：超时如实失败，交给下一轮任务，避免长期占用线程。 */
    private static final long ZHANGWAN_FARM_BUDGET_MS = 240000L;

    /** 奇幻果园（掌玩）单账号状态。 */
    private static final class ZhwFarm {
        String uid;
        String token;
        /** 服务器时间 - 本地时间（秒）。 */
        long offset;
        /** landId -> {flowerId, water, gather, next, lv}；flowerId=0 表示空地。 */
        final Map<Integer, int[]> plots = new LinkedHashMap<>();
        /** iid -> 绝对数量。 */
        final Map<Integer, Integer> items = new HashMap<>();
        /** 居民位(1/2) -> 所需物品 {iid, num}。 */
        final Map<Integer, List<int[]>> orders = new LinkedHashMap<>();
        /** 已解锁的花（flower.info.flowerList 的 id）。 */
        final List<Integer> flowers = new ArrayList<>();
        boolean loaded;
    }

    /**
     * 奇幻果园（appId 2021006190692125，掌玩渠道 fruitzhangwanzfb）：联调实测于 2026-12-21。
     *
     * <p>三级链路 + 农场循环，全部按真机抓包复现并逐段验证：
     * <ol>
     *     <li>掌玩 {@code ali_mini_sdk/auth/login}：{@code code}=authCode 换
     *         {@code player_id}（= 游戏 opId）、{@code user_token}、{@code open_id}；</li>
     *     <li>游戏 {@code cmd/japi.php} 的 {@code system_login}：把 {@code player_id/user_token/open_id}
     *         换成游戏自己的会话 {@code uid + token}，响应里带
     *         {@code flower.produce}（地块）、{@code flower.resident.orderList}（居民订单）、
     *         {@code item.list}（库存）；</li>
     *     <li>材料不够时先跑 {@code flower/sown}（空地播种）→ {@code flower/gather}（成熟收获）：
     *         播种后立即可收（实测不浇水也能收），收完 52s 再收一次后地块变空，需要重新播种；</li>
     *     <li>材料够了发 {@code flower/completeResident}：{@code {"id":1|2,"num":1}} 完成一单居民订单。</li>
     * </ol>
     *
     * <p>签名：{@code sn = md5(base64Body + uid + token + time + serverKey)}，
     * 登录前 {@code uid} 参数按 URL 里的字面量 {@code "0"} 参与拼接（实测只认这个写法）。
     * {@code base64Body} 必须与真正发出去的 body 完全一致（明文 JSON 会返回 {@code PARAMS_ERROR sn}）。
     * 注意 japi 的错误响应也可能带 {@code s:1} 且把原因放在 {@code a.window.system.err.msg}，
     * 所以成功判定要同时看 {@code s} 和 {@code err}。
     */
    private static boolean reportZhw(Meta meta, String appId, String action, String authCode,
                                     Map<String, String> headers) throws Exception {
        String pf = MiniGameTaskTable.param(appId, "pf");
        String serverKey = firstParam(appId, "serverKey", "appKey", "secret");
        String sid = MiniGameTaskTable.param(appId, "sid");
        if (pf.isEmpty() || serverKey.isEmpty() || sid.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#zhangwan 静态表缺少 pf/serverKey/sid");
            return false;
        }
        ZhwFarm farm = ZHANGWAN_FARMS.get(appId);
        if (farm == null || !farm.loaded) {
            farm = new ZhwFarm();
            if (!zhangwanLogin(meta, appId, farm, sid, pf, serverKey, authCode)) {
                return false;
            }
            ZHANGWAN_FARMS.put(appId, farm);
        }
        long deadline = System.currentTimeMillis() + ZHANGWAN_FARM_BUDGET_MS;
        int slot = zhangwanPickSlot(farm);
        if (!zhangwanReady(farm, slot)) {
            zhangwanFarm(meta, appId, farm, sid, pf, serverKey, slot, deadline);
        }
        boolean ok = false;
        String resp = "";
        for (int attempt = 0; attempt < 3; attempt++) {
            if (!zhangwanReady(farm, slot) && zhangwanOrdersKnown(farm, slot)) {
                Log.i("游戏任务⏭️[" + meta.name + "]#居民位" + slot + " 材料不足（"
                        + zhangwanStockText(farm, slot) + "），本轮停止");
                break;
            }
            zhangwanWaitCooldown(meta, slot);
            JSONObject p = new JSONObject();
            p.put("id", slot);
            p.put("num", 1);
            resp = zhangwanCall(farm, appId, sid, pf, serverKey, "flower", "completeResident", p);
            String err = japiError(resp);
            ok = japiSuccess(resp) && err.isEmpty();
            if (ok) {
                ZHANGWAN_SLOT_DONE_AT[slot] = System.currentTimeMillis();
                break;
            }
            Log.i("游戏任务⏭️[" + meta.name + "]#居民位" + slot + " 下单失败（第" + (attempt + 1)
                    + "次）：" + clipText(err.isEmpty() ? resp : err, 120));
            if (err.contains("time_error")) {
                // 服务端冷却比本地记录晚结束：按当前时间重算，下一轮再等 22s
                ZHANGWAN_SLOT_DONE_AT[slot] = System.currentTimeMillis();
                continue;
            }
            if (err.contains("不足")) {
                zhangwanFarm(meta, appId, farm, sid, pf, serverKey, slot, deadline);
                continue;
            }
            if (zhangwanNeedRelogin(err)) {
                if (!zhangwanRelogin(meta, appId, farm, sid, pf, serverKey)) {
                    break;
                }
                continue;
            }
            break;
        }
        if (ok) {
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + "（居民位" + slot + "） 结果=成功");
        } else {
            Log.i("游戏任务💥厂商上报[" + meta.name + "]#" + action + "（居民位" + slot + "） 结果=失败，响应="
                    + clipText(resp, 300));
        }
        logReportResult(meta, ok);
        return ok;
    }

    /** 掌玩 auth/login + 游戏 system_login，拿游戏会话并灌入地块/订单/库存状态。 */
    private static boolean zhangwanLogin(Meta meta, String appId, ZhwFarm farm, String sid,
                                         String pf, String serverKey, String authCode) throws Exception {
        String loginUrl = tableUrl(appId, "login", 0,
                "https://zyouapi.wozhangwan.com/ali_mini_sdk/auth/login");
        String gameId = MiniGameTaskTable.param(appId, "gameId");
        String channel = MiniGameTaskTable.param(appId, "loginChannel");
        if (channel.isEmpty()) {
            channel = meta.channel;
        }
        JSONObject query = new JSONObject();
        query.put("channel", channel);
        JSONObject login = new JSONObject();
        login.put("state", "");
        login.put("query", query);
        login.put("app_id", appId);
        if (!gameId.isEmpty()) {
            login.put("game_id", gameId);
        }
        login.put("os", "android");
        login.put("device_number", Build.MODEL);
        login.put("device_brand", Build.MODEL);
        login.put("showLoading", false);
        login.put("loadingParams", new JSONObject());
        login.put("showToast", false);
        login.put("toastParams", new JSONObject());
        login.put("code", authCode);
        Map<String, String> wzHeaders = new LinkedHashMap<>();
        wzHeaders.put("content-type", "application/json");
        wzHeaders.put("Sdk-Version", "1.0.0");
        wzHeaders.put("User-Token", "");
        wzHeaders.put("user-agent", dynamicUa());
        String resp = post(loginUrl, login.toString(), wzHeaders);
        String playerId = findString(resp, "player_id");
        String userToken = findString(resp, "user_token");
        String openId = findString(resp, "open_id");
        if (playerId.isEmpty() || userToken.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#掌玩登录失败，响应=" + clipText(resp, 300));
            return false;
        }
        JSONObject params = new JSONObject();
        params.put("zfb_openid", openId);
        JSONObject p = new JSONObject();
        p.put("pf", pf);
        p.put("opId", playerId);
        p.put("token", userToken);
        p.put("time", 0);
        p.put("time2", "0");
        p.put("sType", 0);
        p.put("params", params);
        String loginResp = zhangwanCommand(appId, sid, "0", "", "system", "login", p, pf, serverKey);
        farm.plots.clear();
        farm.items.clear();
        farm.orders.clear();
        farm.flowers.clear();
        farm.loaded = false;
        zhangwanApply(farm, loginResp);
        try {
            JSONObject root = new JSONObject(loginResp);
            JSONObject a = root.optJSONObject("a");
            JSONObject system = a == null ? null : a.optJSONObject("system");
            JSONObject info = system == null ? null : system.optJSONObject("login");
            if (info != null) {
                String uid = info.optString("uid", "");
                String token = info.optString("token", "");
                if (!uid.isEmpty() && !token.isEmpty()) {
                    farm.uid = uid;
                    farm.token = token;
                    farm.loaded = true;
                    Log.i("游戏任务⏭️[" + meta.name + "]#system_login 成功 uid=" + uid
                            + "，地块" + farm.plots.size() + "块，居民订单" + farm.orders.size() + "个");
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        Log.i("游戏任务⏭️[" + meta.name + "]#system_login 失败，响应=" + clipText(loginResp, 300));
        return false;
    }

    /** 换一张新的 authCode 重新登录：会话被游戏自己顶掉时用。 */
    private static boolean zhangwanRelogin(Meta meta, String appId, ZhwFarm farm, String sid,
                                           String pf, String serverKey) throws Exception {
        String code = AuthCodeHelper.getAuthCode(appId);
        if (code == null || code.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#重新登录取不到授权码");
            return false;
        }
        return zhangwanLogin(meta, appId, farm, sid, pf, serverKey, code);
    }

    /** 发一条 japi.php 命令，并把响应里的地块/库存/订单增量并入状态。 */
    private static String zhangwanCall(ZhwFarm farm, String appId, String sid, String pf,
                                       String serverKey, String module, String command, JSONObject p)
            throws Exception {
        String resp = zhangwanCommand(appId, sid, farm.uid == null ? "0" : farm.uid,
                farm.token == null ? "" : farm.token, module, command, p, pf, serverKey);
        zhangwanApply(farm, resp);
        return resp;
    }

    /** 居民位选择：优先选材料已够的位，否则按 1/2 交替。 */
    private static int zhangwanPickSlot(ZhwFarm farm) {
        int first = zhangwanResidentSlot;
        int other = first == 1 ? 2 : 1;
        int slot = zhangwanReady(farm, first) || !zhangwanReady(farm, other) ? first : other;
        zhangwanResidentSlot = slot == 1 ? 2 : 1;
        return slot;
    }

    /** 居民位当前订单所需的材料是否都已备齐；没有订单信息时按「未知」处理。 */
    private static boolean zhangwanReady(ZhwFarm farm, int slot) {
        List<int[]> need = farm.orders.get(slot);
        if (need == null) {
            return false;
        }
        for (int[] item : need) {
            int stock = farm.items.containsKey(item[0]) ? farm.items.get(item[0]) : 0;
            if (stock < item[1]) {
                return false;
            }
        }
        return true;
    }

    private static boolean zhangwanOrdersKnown(ZhwFarm farm, int slot) {
        return farm.orders.containsKey(slot);
    }

    private static String zhangwanStockText(ZhwFarm farm, int slot) {
        List<int[]> need = farm.orders.get(slot);
        if (need == null) {
            return "未知";
        }
        StringBuilder sb = new StringBuilder();
        for (int[] item : need) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            int stock = farm.items.containsKey(item[0]) ? farm.items.get(item[0]) : 0;
            sb.append(item[0]).append(':').append(stock).append('/').append(item[1]);
        }
        return sb.toString();
    }

    /** 按居民位冷却等待；同一居民位两单之间至少 22s。 */
    private static void zhangwanWaitCooldown(Meta meta, int slot) throws InterruptedException {
        long waitMs = ZHANGWAN_SLOT_DONE_AT[slot] + ZHANGWAN_RESIDENT_COOLDOWN_MS
                - System.currentTimeMillis();
        if (waitMs > 0) {
            Log.i("游戏任务⏭️[" + meta.name + "]#居民位" + slot + " 冷却中，等待 " + waitMs + "ms");
            Thread.sleep(waitMs);
        }
    }

    /**
     * 补产物循环：空地播种、成熟收获，直到目标居民位的材料备齐、超时或没有可做的动作。
     * 实测播种后立即可收（不浇水也行），收完约 52s 再收一次后地块变空，需要重新播种。
     */
    private static void zhangwanFarm(Meta meta, String appId, ZhwFarm farm, String sid, String pf,
                                     String serverKey, int slot, long deadline) throws Exception {
        if (farm.plots.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#没有地块状态，跳过补产物");
            return;
        }
        if (farm.orders.isEmpty()) {
            Log.i("游戏任务⏭️[" + meta.name + "]#没有居民订单信息，跳过补产物");
            return;
        }
        for (int round = 0; round < 12; round++) {
            if (zhangwanReady(farm, slot) || System.currentTimeMillis() > deadline) {
                break;
            }
            Map<Integer, Integer> remaining = zhangwanDeficit(farm);
            if (remaining.isEmpty()) {
                break;
            }
            int missingTotal = 0;
            for (Integer value : remaining.values()) {
                missingTotal += value;
            }
            // 每株首收 2 个，多留 1 株冗余
            int plantLimit = Math.max(1, (missingTotal + 1) / 2);
            long now = zhangwanNow(farm);
            List<Integer> gather = new ArrayList<>();
            Map<Integer, Integer> sow = new LinkedHashMap<>();
            for (Map.Entry<Integer, int[]> entry : farm.plots.entrySet()) {
                int[] plot = entry.getValue();
                if (plot[0] == 0) {
                    if (sow.size() < plantLimit) {
                        int flower = zhangwanPickFlower(farm, remaining);
                        if (flower > 0) {
                            sow.put(entry.getKey(), flower);
                            remaining.put(flower,
                                    (remaining.containsKey(flower) ? remaining.get(flower) : 0) - 2);
                        }
                    }
                } else if (plot[3] <= now) {
                    gather.add(entry.getKey());
                }
            }
            boolean acted = false;
            if (!gather.isEmpty()) {
                StringBuilder str = new StringBuilder();
                for (Integer land : gather) {
                    if (str.length() > 0) {
                        str.append('|');
                    }
                    str.append(land);
                }
                JSONObject p = new JSONObject();
                p.put("str", str.toString());
                String resp = zhangwanCall(farm, appId, sid, pf, serverKey, "flower", "gather", p);
                acted = true;
                Log.i("游戏任务⏭️[" + meta.name + "]#收获" + str + " 结果="
                        + (japiSuccess(resp) && japiError(resp).isEmpty()
                        ? "成功" : "失败：" + clipText(japiError(resp), 80)));
            }
            if (!sow.isEmpty()) {
                StringBuilder str = new StringBuilder();
                for (Map.Entry<Integer, Integer> entry : sow.entrySet()) {
                    if (str.length() > 0) {
                        str.append('|');
                    }
                    str.append(entry.getKey()).append('=').append(entry.getValue());
                }
                JSONObject p = new JSONObject();
                p.put("str", str.toString());
                p.put("num", 1);
                String resp = zhangwanCall(farm, appId, sid, pf, serverKey, "flower", "sown", p);
                acted = true;
                Log.i("游戏任务⏭️[" + meta.name + "]#播种" + str + " 结果="
                        + (japiSuccess(resp) && japiError(resp).isEmpty()
                        ? "成功" : "失败：" + clipText(japiError(resp), 80)));
            }
            if (!acted) {
                long wait = zhangwanNextWaitMs(farm, now);
                if (wait <= 0) {
                    break;
                }
                Thread.sleep(Math.min(wait + 2000, 60000));
            }
        }
    }

    /** 居民位 1/2 当前订单还缺什么：flowerId -> 缺少数量。 */
    private static Map<Integer, Integer> zhangwanDeficit(ZhwFarm farm) {
        Map<Integer, Integer> need = new LinkedHashMap<>();
        for (int slot = 1; slot <= 2; slot++) {
            List<int[]> list = farm.orders.get(slot);
            if (list == null) {
                continue;
            }
            for (int[] item : list) {
                int stock = farm.items.containsKey(item[0]) ? farm.items.get(item[0]) : 0;
                int missing = item[1] - stock;
                if (missing > 0) {
                    int old = need.containsKey(item[0]) ? need.get(item[0]) : 0;
                    if (missing > old) {
                        need.put(item[0], missing);
                    }
                }
            }
        }
        return need;
    }

    /** 选还缺得最多的花来播；都不缺时退回第一个已解锁的花。 */
    private static int zhangwanPickFlower(ZhwFarm farm, Map<Integer, Integer> remaining) {
        int best = 0;
        int bestMissing = 0;
        for (Integer flower : farm.flowers) {
            int missing = remaining.containsKey(flower) ? remaining.get(flower) : 0;
            if (missing > bestMissing) {
                bestMissing = missing;
                best = flower;
            }
        }
        if (best > 0) {
            return best;
        }
        return farm.flowers.isEmpty() ? 50001 : farm.flowers.get(0);
    }

    private static long zhangwanNow(ZhwFarm farm) {
        return System.currentTimeMillis() / 1000L + farm.offset;
    }

    /** 还有多久有地可收（毫秒）；没有在长的地块返回 0。 */
    private static long zhangwanNextWaitMs(ZhwFarm farm, long now) {
        long min = Long.MAX_VALUE;
        for (int[] plot : farm.plots.values()) {
            if (plot[0] != 0 && plot[3] > now) {
                min = Math.min(min, plot[3]);
            }
        }
        return min == Long.MAX_VALUE ? 0 : (min - now) * 1000L;
    }

    /** 把登录/命令响应里的地块、库存、居民订单、服务器时间并入状态。 */
    private static void zhangwanApply(ZhwFarm farm, String resp) {
        if (resp == null || resp.isEmpty()) {
            return;
        }
        JSONObject root;
        try {
            root = new JSONObject(resp.trim());
        } catch (Throwable ignored) {
            return;
        }
        JSONObject a = root.optJSONObject("a");
        JSONObject u = root.optJSONObject("u");
        JSONObject system = a == null ? null : a.optJSONObject("system");
        if (system != null && system.has("t")) {
            farm.offset = system.optLong("t", 0) - System.currentTimeMillis() / 1000L;
        }
        zhangwanApplyItems(farm, a == null ? null : a.optJSONObject("item"));
        zhangwanApplyItems(farm, u == null ? null : u.optJSONObject("item"));
        zhangwanApplyFlower(farm, a == null ? null : a.optJSONObject("flower"));
        zhangwanApplyFlower(farm, u == null ? null : u.optJSONObject("flower"));
    }

    private static void zhangwanApplyItems(ZhwFarm farm, JSONObject item) {
        JSONArray list = item == null ? null : item.optJSONArray("list");
        if (list == null) {
            return;
        }
        for (int i = 0; i < list.length(); i++) {
            JSONObject entry = list.optJSONObject(i);
            if (entry == null) {
                continue;
            }
            int iid = entry.optInt("iid", 0);
            if (iid > 0) {
                farm.items.put(iid, entry.optInt("num", 0));
            }
        }
    }

    private static void zhangwanApplyFlower(ZhwFarm farm, JSONObject flower) {
        if (flower == null) {
            return;
        }
        JSONObject info = flower.optJSONObject("info");
        JSONArray flowers = info == null ? null : info.optJSONArray("flowerList");
        if (flowers != null && farm.flowers.isEmpty()) {
            for (int i = 0; i < flowers.length(); i++) {
                JSONObject entry = flowers.optJSONObject(i);
                int id = entry == null ? 0 : entry.optInt("id", 0);
                if (id > 0 && !farm.flowers.contains(id)) {
                    farm.flowers.add(id);
                }
            }
        }
        JSONArray produce = flower.optJSONArray("produce");
        if (produce != null) {
            for (int i = 0; i < produce.length(); i++) {
                JSONObject plot = produce.optJSONObject(i);
                if (plot == null) {
                    continue;
                }
                int land = plot.optInt("id", 0);
                if (land <= 0) {
                    continue;
                }
                farm.plots.put(land, new int[]{plot.optInt("flowerId", 0), plot.optInt("water", 0),
                        plot.optInt("gather", 0), plot.optInt("next", 0), plot.optInt("lv", 0)});
            }
        }
        JSONObject resident = flower.optJSONObject("resident");
        JSONArray orders = resident == null ? null : resident.optJSONArray("orderList");
        if (orders != null) {
            for (int i = 0; i < orders.length(); i++) {
                JSONObject order = orders.optJSONObject(i);
                if (order == null) {
                    continue;
                }
                int slot = order.optInt("id", 0);
                // 只关心 1/2 两个可完成的居民位；3~8 是固定展示位
                if (slot < 1 || slot > 2) {
                    continue;
                }
                List<int[]> need = new ArrayList<>();
                try {
                    JSONArray items = new JSONArray(order.optString("list", "[]"));
                    for (int j = 0; j < items.length(); j++) {
                        JSONObject entry = items.optJSONObject(j);
                        if (entry == null) {
                            continue;
                        }
                        need.add(new int[]{entry.optInt("id", 0), entry.optInt("num", 0)});
                    }
                } catch (Throwable ignored) {
                }
                farm.orders.put(slot, need);
            }
        }
    }

    /** 会话失效类错误：需要换新 authCode 重新登录。 */
    private static boolean zhangwanNeedRelogin(String err) {
        return err.contains("登录") || err.contains("token") || err.contains("TOKEN")
                || err.contains("失效") || err.contains("session") || err.contains("SESSION");
    }

    /** 发一条 japi.php 命令：body=base64(JSON)，node 值同样取 base64 串签名。 */
    private static String zhangwanCommand(String appId, String sid, String uid, String token,
                                          String module, String command, JSONObject p, String pf,
                                          String serverKey) throws Exception {
        JSONObject body = new JSONObject();
        body.put("m", module);
        body.put("c", command);
        body.put("p", p);
        String b64 = Base64.encodeToString(body.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        String time = String.valueOf(System.currentTimeMillis() / 1000);
        String safeUid = uid == null ? "" : uid;
        String safeToken = token == null ? "" : token;
        String sn = md5(b64 + safeUid + safeToken + time + serverKey);
        String base = tableUrl(appId, "submit", 0,
                "https://fruitzfb.jinzewenhua.com/cmd/japi.php");
        String url = base + "?sid=" + sid + "&uid=" + safeUid + "&token=" + safeToken
                + "&pf=" + pf + "&lang=zh_cn&time=" + time + "&sn=" + sn;
        Map<String, String> cmdHeaders = new LinkedHashMap<>();
        cmdHeaders.put("content-type", "application/x-www-form-urlencoded");
        cmdHeaders.put("user-agent", dynamicUa());
        return post(url, b64, cmdHeaders);
    }

    /** japi.php 顶层 {@code s:1} 视为成功。 */
    private static boolean japiSuccess(String resp) {
        if (resp == null || resp.isEmpty()) {
            return false;
        }
        try {
            return new JSONObject(resp.trim()).optInt("s", 0) == 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 取 japi.php 的业务错误：成功响应不带 err，但「成熟时间还没到」这类失败
     * 仍会返回 {@code s:1}，原因在 {@code a.window.system.err.msg}。
     */
    private static String japiError(String resp) {
        if (resp == null || resp.isEmpty()) {
            return "空响应";
        }
        try {
            JSONObject root = new JSONObject(resp.trim());
            JSONObject a = root.optJSONObject("a");
            JSONObject window = a == null ? null : a.optJSONObject("window");
            JSONObject system = window == null ? null : window.optJSONObject("system");
            JSONObject err = system == null ? null : system.optJSONObject("err");
            if (err != null) {
                return err.optString("msg", "错误");
            }
            return root.optString("msg", "");
        } catch (Throwable ignored) {
            return "响应不是 JSON";
        }
    }

    private static String clipText(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }


    private static String paramOr(String appId, String key, String fallback) {
        String value = MiniGameTaskTable.param(appId, key);
        return value == null || value.isEmpty() ? fallback : value;
    }

    private static String shorten(String text) {
        if (text == null) {
            return "null";
        }
        return text.length() > 120 ? text.substring(0, 120) : text;
    }


    // ---------------------------------------------------------------- 跨模块共用协议原语
    // 游戏中心（antMember/GameCenterMiniGameReporter）与游戏任务（本类）对同一 SDK 族的
    // 请求体 / wire format 完全一致，统一在此定义；传输、重试循环与日志仍由两侧各自保留。

    /** dianwanshidai 行为上报体：{openid, action_code, channel}。 */
    public static String dianwanshidaiSubmitBody(String openId, String action, String channel) {
        JSONObject body = new JSONObject();
        try {
            body.put("openid", openId);
            body.put("action_code", action);
            body.put("channel", channel);
        } catch (Throwable ignored) {
        }
        return body.toString();
    }

    /** cpchxapi 登录体：{appId, code, anonymousCode:null, channel:3, inviteId:""}。 */
    public static String cpchxLoginBody(String appId, String authCode) {
        JSONObject body = new JSONObject();
        try {
            body.put("appId", appId);
            body.put("code", authCode);
            body.put("anonymousCode", JSONObject.NULL);
            body.put("channel", 3);
            body.put("inviteId", "");
        } catch (Throwable ignored) {
        }
        return body.toString();
    }

    /** cpchxapi 行为上报体：{eventName, channel}。 */
    public static String cpchxSubmitBody(String action, String channel) {
        JSONObject body = new JSONObject();
        try {
            body.put("eventName", action);
            body.put("channel", channel);
        } catch (Throwable ignored) {
        }
        return body.toString();
    }

    /** haligame 登录体：{auth_code}。 */
    public static String haligameLoginBody(String authCode) {
        JSONObject body = new JSONObject();
        try {
            body.put("auth_code", authCode);
        } catch (Throwable ignored) {
        }
        return body.toString();
    }

    /**
     * haligame 行为上报体。form=true 为游戏中心的表单口径（与线上一致，不做 urlencode），
     * 否则为任务列表的 JSON 口径。
     */
    public static String haligameSubmitBody(String action, String channel, String openId, boolean form) {
        if (form) {
            return "action_code=" + action + "&action_finish_channel=" + channel + "&open_id=" + openId;
        }
        JSONObject body = new JSONObject();
        try {
            body.put("action_code", action);
            body.put("action_finish_channel", channel);
            body.put("open_id", openId);
        } catch (Throwable ignored) {
        }
        return body.toString();
    }

    /** gamesapi2 登录体；reqId 由调用方按各自口径生成。 */
    public static String gamesapi2LoginBody(String authCode, String gid, String v, String version,
                                            String reqId) {
        JSONObject body = new JSONObject();
        try {
            body.put("v", v);
            body.put("code", authCode);
            body.put("pf", "zfb");
            body.put("reqId", reqId);
            body.put("gid", gid);
            body.put("version", version);
        } catch (Throwable ignored) {
        }
        return body.toString();
    }

    /** gamesapi2 行为上报体；reqId 由调用方按各自口径生成。 */
    public static String gamesapi2SubmitBody(String action, String channel, String gid, String v,
                                             String version, String reqId) {
        JSONObject body = new JSONObject();
        try {
            body.put("v", v);
            body.put("version", version);
            body.put("reqId", reqId);
            body.put("gid", gid);
            body.put("action_code", action);
            body.put("action_finish_channel", channel);
        } catch (Throwable ignored) {
        }
        return body.toString();
    }

    /** mmhygame 登录体（包体 zfb.login 分支）：{packageType, code, version, type:7}。 */
    public static String mmhygameLoginBody(String authCode, String version, int packageType) {
        JSONObject body = new JSONObject();
        try {
            body.put("packageType", packageType);
            body.put("code", authCode);
            body.put("version", version);
            body.put("type", 7);
        } catch (Throwable ignored) {
        }
        return body.toString();
    }

    /** mmhygame 事件上报体：{eventId, eventChannel}。 */
    public static String mmhygameSubmitBody(String action, String channel) {
        JSONObject body = new JSONObject();
        try {
            body.put("eventId", action);
            body.put("eventChannel", channel);
        } catch (Throwable ignored) {
        }
        return body.toString();
    }

    /** mihuangame 登录体；channelAppId 为空时不发送该字段，非数字时按字符串发送。 */
    public static String mihuangameLoginBody(String authCode, String channelAppId) {
        JSONObject body = new JSONObject();
        try {
            if (channelAppId != null && !channelAppId.isEmpty()) {
                try {
                    body.put("channelAppId", Integer.parseInt(channelAppId));
                } catch (NumberFormatException e) {
                    body.put("channelAppId", channelAppId);
                }
            }
            body.put("code", authCode);
        } catch (Throwable ignored) {
        }
        return body.toString();
    }

    /** mihuangame 行为上报体（action_code 口径，赵云与阿斗等自定义 submitPath 变体）。 */
    public static String mihuangameSubmitBody(String action, String channel, long finishDate) {
        JSONObject body = new JSONObject();
        try {
            body.put("action_code", action);
            body.put("action_finish_date", finishDate);
            body.put("action_finish_channel", channel);
        } catch (Throwable ignored) {
        }
        return body.toString();
    }

    /**
     * igame58 行为上报体。withChannelFields=true 为任务列表口径（附带 channel/platform/umid），
     * 否则为游戏中心口径（只有 actionCode/actionFinishChannel）。
     */
    public static String igame58SubmitBody(String action, String channel, boolean withChannelFields,
                                           String umid) {
        JSONObject body = new JSONObject();
        try {
            body.put("actionCode", action);
            body.put("actionFinishChannel", channel);
            if (withChannelFields) {
                body.put("channel", "zhifubao");
                body.put("platform", 0);
                if (umid != null && !umid.isEmpty()) {
                    body.put("umid", umid);
                }
            }
        } catch (Throwable ignored) {
        }
        return body.toString();
    }

    /** raiyantway 登录体（任务列表的 POST JSON 口径）：{userType, appId, code}。 */
    public static String raiyantwayLoginBody(String appId, String userType, String authCode) {
        JSONObject body = new JSONObject();
        try {
            body.put("userType", userType);
            body.put("appId", appId);
            body.put("code", authCode);
        } catch (Throwable ignored) {
        }
        return body.toString();
    }

    /** raiyantway 登录 query（游戏中心的 GET 口径，只有 code 做 urlencode）。 */
    public static String raiyantwayLoginQuery(String appId, String userType, String authCode) {
        String code;
        try {
            code = URLEncoder.encode(authCode, "UTF-8");
        } catch (Throwable t) {
            code = authCode;
        }
        return "appId=" + appId + "&userType=" + userType + "&code=" + code;
    }

    /**
     * raiyantway 上报明文：{appId, openId, actionCode, actionFinishChannel, outBizNo, actionFinishDate}。
     * outBizNo 由调用方生成（任务列表带连字符、游戏中心去连字符），加密统一走 {@link #raiyantwayEncode}。
     */
    public static String raiyantwayPlainBody(String appId, String openId, String action, String channel,
                                             String outBizNo) {
        JSONObject plain = new JSONObject();
        try {
            plain.put("appId", appId);
            plain.put("openId", openId);
            plain.put("actionCode", action);
            plain.put("actionFinishChannel", channel);
            plain.put("outBizNo", outBizNo);
            plain.put("actionFinishDate", System.currentTimeMillis());
        } catch (Throwable ignored) {
        }
        return plain.toString();
    }

    /** 以 application/x-www-form-urlencoded 提交表单字段（值逐个 urlencode）。 */
    private static String postForm(String url, Map<String, String> params,
                                   Map<String, String> headers) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(URLEncoder.encode(entry.getKey(), "UTF-8")).append('=')
                    .append(URLEncoder.encode(entry.getValue() == null ? "" : entry.getValue(), "UTF-8"));
        }
        Map<String, String> formHeaders = new LinkedHashMap<>(headers);
        formHeaders.put("content-type", "application/x-www-form-urlencoded");
        return post(url, sb.toString(), formHeaders);
    }

    /**
     * nebula737（一步两步）签名，对齐原版 QuickJS 闭包 Ea[58]：
     * <pre>
     *   c = {...a}; delete c.sign
     *   s = Object.keys(c).sort().map(k => k + "=" + String(c[k])).join("&amp;")
     *   s = encodeURIComponent(s).replace(/[!'()*]/g, d => "%" + d.charCodeAt(0).toString(16).toUpperCase())
     *   return md5(s + "&amp;" + appKey).toLowerCase()
     * </pre>
     * 核心：先拼原始 k=v&amp; 整串，再对整串做 URL 编码（=、&amp; 也会被编码为 %3D、%26）。
     */
    private static String nebulaSign(Map<String, String> params, String appKey) throws Exception {
        // 1. 复制并移除 sign
        Map<String, String> c = new LinkedHashMap<>(params);
        c.remove("sign");
        // 2. 按 key 排序，拼接原始 k=v&k=v
        List<String> keys = new ArrayList<>(c.keySet());
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        for (String k : keys) {
            if (sb.length() > 0) sb.append('&');
            sb.append(k).append('=').append(c.get(k));
        }
        // 3. 对整串做 encodeURIComponent 等价编码
        //    URLEncoder 会把空格变 +、* 不编码，需修正；= & 会被编码为 %3D %26（正是目标）
        String s = URLEncoder.encode(sb.toString(), "UTF-8")
                .replace("+", "%20")
                .replace("*", "%2A")
                .replace("%7E", "~");
        // 4. ! ' ( )  URLEncoder 已编码为大写 %21 %27 %28 %29，与原版 replace 结果一致
        // 5. 拼接 appKey，md5（Java md5 已小写，对应原版 .toLowerCase()）
        return md5(s + "&" + appKey);
    }

    private static String md5(String text) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("MD5");
        return hex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static String randomHex(int length) {
        String hex = "0123456789abcdef";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length; i++) {
            sb.append(hex.charAt(RANDOM.nextInt(hex.length())));
        }
        return sb.toString();
    }

    private static String randomHexUpper(int length) {
        return randomHex(length).toUpperCase(Locale.ROOT);
    }

    /** 在 JSON 里递归找第一个命中 key 的非空字符串（兼容 data/result 包装）。 */
    private static String findString(String json, String... keys) {
        if (json == null || json.isEmpty()) {
            return "";
        }
        try {
            return findString(new JSONObject(json), keys);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String findString(Object node, String... keys) {
        if (node instanceof JSONObject) {
            JSONObject jo = (JSONObject) node;
            for (String key : keys) {
                String value = jo.optString(key);
                if (!value.isEmpty()) {
                    return value;
                }
            }
            JSONArray names = jo.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findString(jo.opt(names.optString(i)), keys);
                    if (!found.isEmpty()) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                String found = findString(array.opt(i), keys);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return "";
    }

    private static String post(String url, String body, Map<String, String> headers) throws Exception {
        return request("POST", url, body, headers);
    }

    private static String request(String method, String url, String body,
                                  Map<String, String> headers) throws Exception {
        // 完整提交数据（链接 + 请求头 + 请求体）与完整响应（状态码 + 响应体）写入 debug，
        // 便于逐条核对
        Log.i("厂商请求 " + method + " " + url
                + "\n请求头: " + headers
                + "\n参数: " + body);
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        if (body != null && !body.isEmpty()) {
            conn.setDoOutput(true);
        }
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                conn.setRequestProperty(entry.getKey(), entry.getValue());
            }
        }
        if (body != null && !body.isEmpty()) {
            try (OutputStreamWriter writer = new OutputStreamWriter(conn.getOutputStream(), StandardCharsets.UTF_8)) {
                writer.write(body);
            }
        }
        int code = conn.getResponseCode();
        BufferedReader reader = new BufferedReader(new InputStreamReader(
                code >= 200 && code <= 299 ? conn.getInputStream() : conn.getErrorStream(),
                StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            sb.append(line);
        }
        reader.close();
        conn.disconnect();
        Log.i("厂商响应 " + method + " " + url + " HTTP " + code + "\n数据: " + sb);
        return sb.toString();
    }
}
