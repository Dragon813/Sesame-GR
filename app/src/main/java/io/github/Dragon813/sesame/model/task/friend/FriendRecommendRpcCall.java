package io.github.Dragon813.sesame.model.task.friend;

import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.StringUtil;

/**
 * 支付宝「可能认识的人 / 好友推荐」接口。
 *
 * <p>相比 PK榜、1v1、AI摸鱼 抓到的用户ID，推荐列表里的是真实的、允许被加好友的普通用户，
 * 加好友成功率高得多（榜单上的热门账号服务端一律回「人气太旺」）。
 *
 * <p>返回的 RelationRecommendUserInfo 自带 headImg / realNameStatus 等资料，
 * 正好可以用来做「不加无头像 / 不加未实名」两个过滤开关。
 */
public final class FriendRecommendRpcCall {

    private static final String TAG = "FriendRecommendRpc";

    private FriendRecommendRpcCall() {
    }

    /** 推荐好友资料（字段取不到时为 null）。 */
    public static final class RecUser {
        public String userId;
        public String name;
        public String headImg;
        /** 实名状态原始值，取不到为 null。 */
        public String realNameStatus;

        /** 明确没有头像（有取值且为空）。 */
        boolean noAvatar() {
            return headImg != null && StringUtil.isEmpty(headImg);
        }

        /** 明确未实名（有取值且判定为未实名）。 */
        boolean notRealName() {
            if (realNameStatus == null) {
                return false;
            }
            String v = realNameStatus.trim().toLowerCase(java.util.Locale.ROOT);
            return "0".equals(v) || "false".equals(v) || "no".equals(v) || "n".equals(v);
        }
    }

    /** 返回推荐好友的用户ID列表（兼容旧调用）。 */
    public static List<String> getRecommendUserIds() {
        List<String> ids = new ArrayList<>();
        for (RecUser u : getRecommendUsers()) {
            if (!StringUtil.isEmpty(u.userId)) {
                ids.add(u.userId);
            }
        }
        return ids;
    }

    /** 返回推荐好友资料列表，失败返回空列表。 */
    @SuppressWarnings("unchecked")
    public static List<RecUser> getRecommendUsers() {
        List<RecUser> users = new ArrayList<>();
        try {
            ClassLoader cl = ApplicationHook.getClassLoader();
            if (cl == null) {
                return users;
            }
            Object rpcService = ApplicationHook.getServiceObject(
                    "com.alipay.mobile.framework.service.common.RpcService");
            if (rpcService == null) {
                return users;
            }
            Class<?> rpcClass = XposedHelpers.findClassIfExists(
                    "com.alipay.mobilerelation.rpc.RelationRecommendRpc", cl);
            if (rpcClass == null) {
                return users;
            }
            Object proxy = XposedHelpers.callMethod(rpcService, "getRpcProxy", rpcClass);
            if (proxy == null) {
                return users;
            }
            Class<?> reqClass = XposedHelpers.findClassIfExists(
                    "com.alipay.mobilerelation.rpc.protobuf.request.RelationRecommendRequest", cl);
            if (reqClass == null) {
                return users;
            }
            Object req = XposedHelpers.newInstance(reqClass);
            XposedHelpers.setObjectField(req, "bizId", "");
            XposedHelpers.setObjectField(req, "queryNo", "");
            XposedHelpers.setObjectField(req, "sceneId", "");
            XposedHelpers.setObjectField(req, "allowQueryContact", "");

            Object result = XposedHelpers.callMethod(proxy, "getRecommendList", req);
            if (result == null) {
                return users;
            }
            Object code = XposedHelpers.getObjectField(result, "resultCode");
            Object desc = XposedHelpers.getObjectField(result, "resultDesc");
            List<Object> list = (List<Object>) XposedHelpers.getObjectField(result, "recommendUserInfoList");
            if (list != null) {
                for (Object item : list) {
                    if (item == null) {
                        continue;
                    }
                    RecUser u = new RecUser();
                    u.userId = str(XposedHelpers.getObjectField(item, "userId"));
                    u.name = firstNonEmpty(
                            str(XposedHelpers.getObjectField(item, "viewName")),
                            str(XposedHelpers.getObjectField(item, "remark")));
                    u.headImg = strNullable(XposedHelpers.getObjectField(item, "headImg"));
                    u.realNameStatus = strNullable(XposedHelpers.getObjectField(item, "realNameStatus"));
                    if (!StringUtil.isEmpty(u.userId)) {
                        users.add(u);
                    }
                }
            }
            Log.i(TAG, "getRecommendList 返回 code=" + code + " desc=" + desc
                    + " 推荐人数=" + users.size());
        }
        catch (Throwable t) {
            Log.i(TAG, "getRecommendList 异常: " + t);
        }
        return users;
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static String strNullable(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static String firstNonEmpty(String a, String b) {
        return StringUtil.isEmpty(a) ? b : a;
    }
}
