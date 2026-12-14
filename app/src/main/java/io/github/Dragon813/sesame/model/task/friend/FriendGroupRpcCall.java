package io.github.Dragon813.sesame.model.task.friend;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.entity.AlipayGroup;
import io.github.Dragon813.sesame.hook.ApplicationHook;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.StringUtil;

/**
 * 支付宝群好友数据源：读取本机的群列表与群成员，供「自动加好友 - 群好友来源」使用。
 *
 * <p>为什么走本地数据库而不是网络接口：支付宝的群列表/群成员都在
 * {@code contactsdb} 里由 {@code GroupInfoDaoOp} 维护，本地读取不需要发请求，
 * 既不会触发风控，也不受抓包加密的影响。
 *
 * <p>调用链：
 * <pre>
 *   UserIndependentCache.getCacheObj(uid, GroupInfoDaoOp.class)
 *     -> queryGroupsInContact()        // 我在通讯录里的群（GroupInfo 列表）
 *     -> queryGroupById(groupId)       // 单个群详情（含 groupMemberIds）
 * </pre>
 *
 * <p>注意：设置页运行在模块自己的进程里，读不到支付宝的数据库，
 * 所以群列表会先由支付宝进程内的任务抓取并落盘到 friendGroupList.json，
 * 设置页只读这个文件。
 */
public final class FriendGroupRpcCall {

    private static final String TAG = "FriendGroup";

    private static final String CACHE_DAO = "com.alipay.mobile.socialcommonsdk.bizdata.group.data.GroupInfoDaoOp";
    private static final String CACHE_HELPER = "com.alipay.mobile.socialcommonsdk.bizdata.UserIndependentCache";

    private FriendGroupRpcCall() {
    }

    /** 设置页用：读取上次抓取到的群列表（可能为空）。 */
    public static List<AlipayGroup> listGroups() {
        List<AlipayGroup> groups = new ArrayList<>();
        try {
            String body = FileUtil.readFromFile(FileUtil.getFriendGroupListFile());
            if (StringUtil.isEmpty(body)) {
                return groups;
            }
            JSONObject root = new JSONObject(body);
            JSONArray array = root.optJSONArray("groups");
            if (array == null) {
                return groups;
            }
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                String id = item.optString("groupId", "");
                if (StringUtil.isEmpty(id)) {
                    continue;
                }
                String name = item.optString("groupName", "");
                if (StringUtil.isEmpty(name)) {
                    name = "群" + id.substring(Math.max(0, id.length() - 4));
                }
                groups.add(new AlipayGroup(id, name, item.optInt("memberCount", 0)));
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "读取群列表失败");
            Log.printStackTrace(TAG, t);
        }
        return groups;
    }

    /**
     * 支付宝进程内执行：从本地通讯录库抓取群列表并落盘。
     *
     * @return 抓到的群数量，失败返回 -1
     */
    public static int refreshGroups(String uid) {
        try {
            List<Object[]> raw = loadRawGroups(uid);
            if (raw == null) {
                return -1;
            }
            JSONArray array = new JSONArray();
            long now = System.currentTimeMillis();
            for (Object[] item : raw) {
                JSONObject jo = new JSONObject();
                jo.put("groupId", item[0]);
                jo.put("groupName", item[1]);
                jo.put("memberCount", item[2]);
                array.put(jo);
            }
            JSONObject root = new JSONObject();
            root.put("time", now);
            root.put("count", array.length());
            root.put("groups", array);
            FileUtil.write2File(root.toString(), FileUtil.getFriendGroupListFile());
            Log.record("自动加友📚已抓取群列表 " + array.length() + " 个");
            return array.length();
        }
        catch (Throwable t) {
            Log.error(TAG, "refreshGroups 失败");
            Log.printStackTrace(TAG, t);
            return -1;
        }
    }

    /** 群成员 userId 列表；取不到返回空列表。 */
    public static List<String> memberIds(String uid, String groupId) {
        List<String> ids = new ArrayList<>();
        try {
            Object dao = dao(uid);
            if (dao == null) {
                return ids;
            }
            Object group = XposedHelpers.callMethod(dao, "queryGroupById", groupId);
            if (group == null) {
                return ids;
            }
            Object members = XposedHelpers.getObjectField(group, "groupMemberIds");
            if (members instanceof List) {
                for (Object m : (List<?>) members) {
                    if (m != null && !StringUtil.isEmpty(String.valueOf(m))) {
                        ids.add(String.valueOf(m));
                    }
                }
            }
        }
        catch (Throwable t) {
            Log.error(TAG, "读取群成员失败");
            Log.printStackTrace(TAG, t);
        }
        return ids;
    }

    /**
     * 群成员的「userId -> 支付宝账号(邮箱/手机号)」映射。
     *
     * <p>本地库里 memberAccounts 只对已经存在联系人记录的人有值，取不到的就不放进 map，
     * 加好友时对应字段保持 null。
     */
    public static Map<String, String> memberAccounts(String uid, String groupId) {
        Map<String, String> map = new LinkedHashMap<>();
        try {
            Object dao = dao(uid);
            if (dao == null) {
                return map;
            }
            Object group = XposedHelpers.callMethod(dao, "queryGroupById", groupId);
            if (group == null) {
                return map;
            }
            Object accounts = XposedHelpers.getObjectField(group, "memberAccounts");
            if (!(accounts instanceof List)) {
                return map;
            }
            for (Object acc : (List<?>) accounts) {
                if (acc == null) {
                    continue;
                }
                String userId = str(XposedHelpers.getObjectField(acc, "userId"));
                String account = str(XposedHelpers.getObjectField(acc, "account"));
                if (StringUtil.isEmpty(userId)) {
                    userId = str(XposedHelpers.getObjectField(acc, "userIdStr"));
                }
                if (!StringUtil.isEmpty(userId) && !StringUtil.isEmpty(account)) {
                    map.put(userId, account);
                }
            }
        }
        catch (Throwable ignored) {
        }
        return map;
    }

    /** 支付宝进程内执行：返回 [groupId, groupName, memberCount] 数组列表。 */
    private static List<Object[]> loadRawGroups(String uid) {
        List<Object[]> result = new ArrayList<>();
        try {
            Object dao = dao(uid);
            if (dao == null) {
                Log.record("自动加友⚠️群数据不可用（联系人库未初始化）");
                return null;
            }
            Set<String> seen = new LinkedHashSet<>();
            Object listObj = XposedHelpers.callMethod(dao, "queryGroupsInContact");
            if (listObj instanceof List) {
                for (Object group : (List<?>) listObj) {
                    addGroup(result, seen, group);
                }
            }
            // 兜底：通讯录群为空时，用本地全部群ID补一轮
            if (result.isEmpty()) {
                Object idsObj = XposedHelpers.callMethod(dao, "queryAllLocalGroups");
                if (idsObj instanceof List) {
                    for (Object idObj : (List<?>) idsObj) {
                        String gid = String.valueOf(idObj);
                        if (StringUtil.isEmpty(gid) || seen.contains(gid)) {
                            continue;
                        }
                        Object group = XposedHelpers.callMethod(dao, "queryGroupById", gid);
                        addGroup(result, seen, group);
                    }
                }
            }
            return result;
        }
        catch (Throwable t) {
            Log.error(TAG, "loadRawGroups 失败");
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    private static void addGroup(List<Object[]> result, Set<String> seen, Object group) {
        if (group == null) {
            return;
        }
        try {
            String groupId = str(XposedHelpers.getObjectField(group, "groupId"));
            if (StringUtil.isEmpty(groupId) || seen.contains(groupId)) {
                return;
            }
            String groupName = str(XposedHelpers.getObjectField(group, "groupName"));
            if (StringUtil.isEmpty(groupName)) {
                groupName = str(XposedHelpers.getObjectField(group, "aliasGroupName"));
            }
            Object memberIds = XposedHelpers.getObjectField(group, "groupMemberIds");
            int count = memberIds instanceof List ? ((List<?>) memberIds).size() : 0;
            seen.add(groupId);
            result.add(new Object[]{groupId, groupName, count});
        }
        catch (Throwable ignored) {
        }
    }

    private static Object dao(String uid) {
        ClassLoader cl = ApplicationHook.getClassLoader();
        if (cl == null) {
            return null;
        }
        Class<?> helper = XposedHelpers.findClassIfExists(CACHE_HELPER, cl);
        Class<?> daoClass = XposedHelpers.findClassIfExists(CACHE_DAO, cl);
        if (helper == null || daoClass == null) {
            return null;
        }
        try {
            return XposedHelpers.callStaticMethod(helper, "getCacheObj", uid, daoClass);
        }
        catch (Throwable ignored) {
            // 部分版本只有单参数重载
            return XposedHelpers.callStaticMethod(helper, "getCacheObj", daoClass);
        }
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }
}
