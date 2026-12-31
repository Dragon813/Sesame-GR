package io.github.Dragon813.sesame.dingtalk.cache;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.widget.ImageView;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.util.ImageZipCache;

/** 设置页独立头像加载器, 不复用支付宝列表控件。 */
public class DdAvatarLoader {

    private static final int SIZE = 96;

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2);

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final Map<String, Bitmap> MEMORY = new ConcurrentHashMap<>();

    private static volatile Map<String, String> urls = new LinkedHashMap<>();

    private static volatile Map<String, String> customIcons = new LinkedHashMap<>();

    private static ImageZipCache zip;

    public static void refreshUrls() {
        urls = DdGroupCache.loadAvatarUrls();
        customIcons = DdGroupCache.loadGroupCustomIcons();
    }

    /** 钉钉进程写入的头像包, 设置页只读, 避免跨进程同时写同一个 zip。 */
    private static synchronized ImageZipCache zip() {
        if (zip == null) {
            zip = new ImageZipCache(new File(DdConfig.getConfigDirectory(), "avatar.zip"));
        }
        return zip;
    }

    public static void loadMember(ImageView view, String mediaId, String name) {
        String key = mediaId == null ? "" : mediaId;
        view.setTag(key);
        view.setImageBitmap(placeholder(name));
        if (key.isEmpty()) {
            return;
        }
        Bitmap cached = MEMORY.get(key);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        EXECUTOR.execute(() -> {
            Bitmap bitmap = loadByValue(key);
            if (bitmap == null) {
                return;
            }
            MEMORY.put(key, bitmap);
            MAIN.post(() -> {
                if (key.equals(view.getTag())) {
                    view.setImageBitmap(bitmap);
                }
            });
        });
    }

    /** 群头像只用群自己的 groupIcon, 不再用成员头像拼图。 */
    public static void loadGroup(ImageView view, String cid, String name) {
        String icon = customIcons.get(cid);
        String key = "group:" + cid + ":" + (icon == null ? "" : icon);
        view.setTag(key);
        view.setImageBitmap(placeholder(name));
        if (icon == null || icon.isEmpty()) {
            return;
        }
        Bitmap cached = MEMORY.get(key);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        EXECUTOR.execute(() -> {
            Bitmap bitmap = loadByValue(icon);
            if (bitmap == null) {
                return;
            }
            MEMORY.put(key, bitmap);
            MAIN.post(() -> {
                if (key.equals(view.getTag())) {
                    view.setImageBitmap(bitmap);
                }
            });
        });
    }

    /** 值可能是 mediaId, 也可能是 mediaId 对应的 http 地址。 */
    private static Bitmap loadByValue(String value) {
        String url = urls.get(value);
        if (url == null || url.isEmpty()) {
            url = value.startsWith("http") ? value : null;
        }
        if (url == null || url.isEmpty()) {
            return null;
        }
        try {
            Bitmap bitmap = zip().load(url);
            if (bitmap != null) {
                return bitmap;
            }
        } catch (Throwable ignored) {
        }
        try {
            // 头像包未命中时临时下载, 仅内存缓存, 不再单独落盘
            return ImageZipCache.downloadBitmap(url, 160, 82);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap placeholder(String name) {
        Bitmap bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.rgb(220, 229, 234));
        String text = "";
        if (name != null) {
            String trimmed = name.trim();
            if (!trimmed.isEmpty()) {
                text = trimmed.substring(0, 1);
            }
        }
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.rgb(84, 110, 122));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(42f);
        paint.setFakeBoldText(true);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float baseline = SIZE / 2f - (metrics.ascent + metrics.descent) / 2f;
        canvas.drawText(text, SIZE / 2f, baseline, paint);
        return bitmap;
    }
}
