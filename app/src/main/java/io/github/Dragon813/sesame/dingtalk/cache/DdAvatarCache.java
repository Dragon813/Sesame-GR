package io.github.Dragon813.sesame.dingtalk.cache;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.dingtalk.config.DdConfig;
import io.github.Dragon813.sesame.dingtalk.log.DdRuntime;
import io.github.Dragon813.sesame.util.ImageZipCache;

/**
 * 钉钉头像 zip 缓存。
 *
 * <p>在钉钉进程调用宿主 {@code MediaIdManagerWrapper.transferToHttpUrl} 把
 * mediaId 转成图片 URL, 再复用支付宝侧 {@link ImageZipCache} 下载到
 * {@code sesame/avatar.zip}。条目按 URL 的 md5 命名: 头像没变时跳过下载,
 * 变化后追加新条目, 旧条目一直保留。</p>
 */
public class DdAvatarCache {

    private static final String TAG = "头像包";

    /** 与支付宝侧一致: 最长边 160px、JPEG 质量 82 */
    private static final int AVATAR_MAX_SIDE = 160;

    private static final int AVATAR_JPEG_QUALITY = 82;

    private static final String MEDIA_ID_MANAGER = "com.alibaba.doraemon.impl.MediaIdManagerWrapper";

    private static final ScheduledExecutorService STATUS_EXECUTOR =
            Executors.newSingleThreadScheduledExecutor();

    private static ClassLoader classLoader;

    private static ImageZipCache cache;

    public static synchronized void init(ClassLoader loader) {
        classLoader = loader;
    }

    public static File getZipFile() {
        return new File(DdConfig.getConfigDirectory(), "avatar.zip");
    }

    private static synchronized ImageZipCache cache() {
        if (cache == null) {
            cache = new ImageZipCache(getZipFile(), AVATAR_MAX_SIDE, AVATAR_JPEG_QUALITY);
        }
        return cache;
    }

    /** 把一批 mediaId 对应的真实图片追加进 zip, 不删除任何旧头像。 */
    public static void archive(Collection<String> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return;
        }
        if (classLoader == null) {
            DdRuntime.log(TAG, "尚未初始化, 跳过 " + mediaIds.size() + " 个头像");
            return;
        }
        Set<String> urls = new LinkedHashSet<>();
        Map<String, String> urlUpdates = new LinkedHashMap<>();
        StringBuilder samples = new StringBuilder();
        int failed = 0;
        for (String mediaId : mediaIds) {
            if (mediaId == null || mediaId.isEmpty()) {
                continue;
            }
            String url = toHttpUrl(mediaId);
            if (url == null || !url.startsWith("http")) {
                failed++;
                continue;
            }
            urls.add(url);
            urlUpdates.put(mediaId, url);
            if (samples.length() < 500) {
                if (samples.length() > 0) {
                    samples.append("; ");
                }
                samples.append(shorten(mediaId)).append(" -> ").append(shorten(url));
            }
        }
        DdRuntime.log(TAG, "mediaId 转 URL 成功=" + urls.size() + " 失败=" + failed
                + (samples.length() > 0 ? ", 样例: " + samples : ""));
        if (urls.isEmpty()) {
            return;
        }
        // ImageZipCache 按 md5(url) 去重; 新 URL 追加条目, 旧条目不清理
        DdGroupCache.mergeAvatarUrls(urlUpdates);
        cache().predownload(new ArrayList<>(urls));
        DdRuntime.log(TAG, "已加入下载队列=" + urls.size() + ", zip=" + getZipFile().getAbsolutePath());
        scheduleZipStatus();
    }

    private static String toHttpUrl(String mediaId) {
        if (mediaId.startsWith("http")) {
            return mediaId;
        }
        try {
            Class<?> manager = XposedHelpers.findClassIfExists(MEDIA_ID_MANAGER, classLoader);
            if (manager == null) {
                return null;
            }
            String[] candidates = {"transferToHttpUrl", "convertToUrl", "getOriginUrl"};
            for (String name : candidates) {
                for (Method method : manager.getDeclaredMethods()) {
                    if (!method.getName().equals(name)
                            || !Modifier.isStatic(method.getModifiers())
                            || method.getParameterTypes().length != 1
                            || method.getParameterTypes()[0] != String.class) {
                        continue;
                    }
                    try {
                        method.setAccessible(true);
                        Object value = method.invoke(null, mediaId);
                        if (value instanceof String && ((String) value).startsWith("http")) {
                            return (String) value;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 下载是异步的, 延迟回读 zip 状态, 便于在运行日志里确认实际落包。 */
    private static void scheduleZipStatus() {
        STATUS_EXECUTOR.schedule(() -> {
            File file = getZipFile();
            int entries = -1;
            if (file.isFile()) {
                ZipFile zip = null;
                try {
                    zip = new ZipFile(file);
                    Enumeration<? extends ZipEntry> enumeration = zip.entries();
                    entries = 0;
                    while (enumeration.hasMoreElements()) {
                        enumeration.nextElement();
                        entries++;
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (zip != null) {
                        try {
                            zip.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
            DdRuntime.log(TAG, "zip 状态 存在=" + file.isFile() + " 大小=" + file.length()
                    + " 条目=" + entries + " 路径=" + file.getAbsolutePath());
        }, 8L, TimeUnit.SECONDS);
    }

    private static String shorten(String text) {
        if (text == null) {
            return "null";
        }
        return text.length() > 120 ? text.substring(0, 120) + "..." : text;
    }
}
