package io.github.Dragon813.sesame.util;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.lang.reflect.Method;

/**
 * 好友能力探测：只枚举支付宝内部类的方法签名，不发起任何好友请求。
 * 结果写到 sesame/friend_probe.json，用于确定当前支付宝版本的加好友 API。
 */
public final class FriendProbe {
    private static final String TAG = "FriendProbe";

    private static volatile boolean probed = false;

    private static final String[] CLASSES = {
            "com.alipay.mobile.personalbase.service.SocialSdkContactService",
            "com.alipay.mobile.socialcommonsdk.bizdata.contact.ContactDataManager",
            "com.alipay.mobile.socialcommonsdk.bizdata.contact.data.ContactDataManager",
            "com.alipay.mobile.socialcommonsdk.bizdata.contact.data.FriendRequest",
            "com.alipay.mobile.socialcommonsdk.bizdata.contact.data.FriendApplyInfo",
            "com.alipay.mobile.socialcommonsdk.bizdata.contact.data.AliAccountDaoOp"
    };

    private FriendProbe() {
    }

    public static void probe(ClassLoader classLoader) {
        if (classLoader == null || probed) {
            return;
        }
        probed = true;
        try {
            JSONObject root = new JSONObject();
            root.put("at", System.currentTimeMillis());
            JSONArray array = new JSONArray();
            for (String name : CLASSES) {
                JSONObject item = new JSONObject();
                item.put("class", name);
                try {
                    Class<?> clazz = Class.forName(name, false, classLoader);
                    item.put("found", true);
                    JSONArray methods = new JSONArray();
                    for (Method method : clazz.getDeclaredMethods()) {
                        StringBuilder sb = new StringBuilder(method.getName()).append('(');
                        Class<?>[] types = method.getParameterTypes();
                        for (int i = 0; i < types.length; i++) {
                            if (i > 0) {
                                sb.append(',');
                            }
                            sb.append(types[i].getName());
                        }
                        sb.append(')');
                        methods.put(sb.toString());
                    }
                    item.put("methods", methods);
                }
                catch (Throwable th) {
                    item.put("found", false);
                    item.put("error", th.getClass().getSimpleName() + ":" + th.getMessage());
                }
                array.put(item);
            }
            root.put("classes", array);
            File file = new File(FileUtil.MAIN_DIRECTORY_FILE, "friend_probe.json");
            FileUtil.write2File(root.toString(), file);
            Log.i(TAG, "friend probe written: " + file.getAbsolutePath());
        }
        catch (Throwable th) {
            Log.printStackTrace(TAG, th);
        }
    }
}
