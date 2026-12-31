package io.github.Dragon813.sesame.dingtalk.account;

import org.json.JSONObject;

import java.io.File;

import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.util.FileUtil;

/**
 * 钉钉当前登录账号信息。
 *
 * <p>由钉钉进程在启动/执行前写入共享目录, 供模块主界面展示;
 * 这样“贴贴浇水”页面显示的是钉钉账号, 而不是支付宝账号。</p>
 */
public class DdAccount {

    private static JSONObject cache;

    public static File getFile() {
        return new File(DdConfig.getConfigDirectory(), "account.json");
    }

    public static void save(long uid, String nick, String userId, String corpId) {
        JSONObject json = new JSONObject();
        try {
            json.put("uid", uid);
            json.put("nick", nick == null ? "" : nick);
            json.put("userId", userId == null ? "" : userId);
            json.put("corpId", corpId == null ? "" : corpId);
            json.put("updatedAt", System.currentTimeMillis());
        } catch (Throwable ignored) {
        }
        String content = json.toString();
        for (File dir : DdConfig.getSharedDirectories()) {
            try {
                if (!dir.exists()) {
                    dir.mkdirs();
                }
                if (dir.isDirectory()) {
                    FileUtil.write2File(content, new File(dir, "account.json"));
                }
            } catch (Throwable ignored) {
            }
        }
        cache = json;
    }

    public static JSONObject load() {
        File newest = null;
        for (File dir : DdConfig.getSharedDirectories()) {
            File file = new File(dir, "account.json");
            if (file.exists() && (newest == null || file.lastModified() > newest.lastModified())) {
                newest = file;
            }
        }
        if (newest == null) {
            return cache == null ? new JSONObject() : cache;
        }
        try {
            String text = FileUtil.readFromFile(newest);
            if (text != null && !text.trim().isEmpty()) {
                cache = new JSONObject(text);
                return cache;
            }
        } catch (Throwable ignored) {
        }
        return cache == null ? new JSONObject() : cache;
    }

    /** 例如 “张三(123456789)”, 未写入过时返回空串 */
    public static String getDisplay() {
        JSONObject json = load();
        String nick = json.optString("nick", "");
        long uid = json.optLong("uid", 0L);
        if (!nick.isEmpty() && uid > 0L) {
            return nick + "(" + uid + ")";
        }
        if (!nick.isEmpty()) {
            return nick;
        }
        if (uid > 0L) {
            return String.valueOf(uid);
        }
        return "";
    }
}
