package io.github.Dragon813.sesame.model.task.wanzhuan;

import android.text.TextUtils;

import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;

/**
 * 玩赚支付宝签到 token 的跨进程缓存。
 * 小程序前端（:lite 进程）签到时会生成带签名的 doSign token；捕获后写入共享文件，
 * 主进程的模块签到时复用，避免无法伪造的验证码签名问题。
 */
public final class WanzhuanTokenStore {

    private static final String TAG = "玩赚支付宝";
    private static final String FILE_NAME = "wanzhuan_sign_token.txt";
    /** token 有效期：24 小时（超时后视为失效，需要重新捕获） */
    private static final long MAX_AGE_MS = 24 * 60 * 60 * 1000L;

    private WanzhuanTokenStore() {
    }

    private static File tokenFile() {
        return new File(FileUtil.LOG_DIRECTORY_FILE, FILE_NAME);
    }

    /** 捕获到前端 doSign 的完整 requestData（含 token）时调用 */
    public static synchronized void save(String requestDataJson) {
        if (TextUtils.isEmpty(requestDataJson)) {
            return;
        }
        File file = tokenFile();
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            // 格式：第一行时间戳，第二行 requestData JSON
            String content = System.currentTimeMillis() + "\n" + requestDataJson;
            try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
                raf.setLength(0);
                raf.write(content.getBytes(StandardCharsets.UTF_8));
            }
            Log.i(TAG, "捕获玩赚签到 token 已缓存");
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#保存token", t);
        }
    }

    /**
     * 读取缓存的 requestData；超过有效期或不存在返回 null。
     */
    public static synchronized String load() {
        File file = tokenFile();
        if (!file.exists()) {
            return null;
        }
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            String tsLine = raf.readLine();
            if (tsLine == null) {
                return null;
            }
            long ts = Long.parseLong(tsLine.trim());
            if (System.currentTimeMillis() - ts > MAX_AGE_MS) {
                return null;
            }
            byte[] rest = new byte[(int) (raf.length() - raf.getFilePointer())];
            raf.readFully(rest);
            String data = new String(rest, StandardCharsets.UTF_8).trim();
            return data.isEmpty() ? null : data;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 缓存的 token 是否包含真实验证码 token（非空的 t 字段） */
    public static boolean hasValidToken() {
        String data = load();
        return data != null && data.contains("\"token\"") && !data.contains("\\\"token\\\":\\\"\\\"");
    }

    /**
     * 从 RPC 抓包记录（方法名 + 参数原文）中提取 doSign 的 requestData（含 token）并缓存。
     * 参数原文可能是完整信封 JSON，也可能是 "[H] 头 | 体" 等混合文本，这里直接按括号配对定位
     * "requestData":[...] 数组，不要求整段是合法 JSON。
     */
    public static synchronized void captureFromRpc(String methodLine, String params) {
        try {
            if (methodLine == null || params == null) {
                return;
            }
            if (!methodLine.contains("doSign")) {
                return;
            }
            String requestData = extractRequestData(params);
            if (requestData != null) {
                save(requestData);
            }
        } catch (Throwable ignored) {
        }
    }

    private static String extractRequestData(String text) {
        String key = "\"requestData\"";
        int keyIdx = text.indexOf(key);
        if (keyIdx < 0) {
            return null;
        }
        int arrStart = text.indexOf('[', keyIdx + key.length());
        if (arrStart < 0) {
            return null;
        }
        int depth = 0;
        boolean inStr = false;
        boolean esc = false;
        int end = -1;
        for (int i = arrStart; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inStr) {
                if (esc) {
                    esc = false;
                } else if (c == '\\') {
                    esc = true;
                } else if (c == '"') {
                    inStr = false;
                }
                continue;
            }
            if (c == '"') {
                inStr = true;
            } else if (c == '[') {
                depth++;
            } else if (c == ']') {
                depth--;
                if (depth == 0) {
                    end = i;
                    break;
                }
            }
        }
        if (end < 0) {
            return null;
        }
        String arr = text.substring(arrStart, end + 1);
        try {
            org.json.JSONArray ja = new org.json.JSONArray(arr);
            if (ja.length() == 0) {
                return null;
            }
            org.json.JSONObject first = ja.optJSONObject(0);
            if (first == null || first.optString("token").isEmpty()) {
                return null;
            }
            return arr;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
