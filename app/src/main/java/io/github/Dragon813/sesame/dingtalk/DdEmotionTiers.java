package io.github.Dragon813.sesame.dingtalk;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.Dragon813.sesame.util.FileUtil;

/**
 * 贴贴档位缓存。
 *
 * <p>钉钉把全部贴贴档位(emotionId/名称/能量/素材)通过发送类的一次集合参数下发,
 * 这里按参数形态拦截并缓存到 emotion_tiers.json, 发送时按能量取对应档位。</p>
 */
public final class DdEmotionTiers {

    private static final String TAG = "贴贴档位";

    private static final String FILE_NAME = "emotion_tiers.json";

    private static volatile boolean installed;

    private static volatile List<Tier> cache;

    private static String lastSaved = "";

    public static final class Tier {
        public String id = "";
        public String name = "";
        public int energy;
        public String backgroundId = "";
        public String backgroundMediaId = "";
        public String backgroundMediaIdForPanel = "";
        public int benefitType = 2;

        public boolean valid() {
            return !id.isEmpty() && energy > 0;
        }
    }

    private DdEmotionTiers() {
    }

    public static synchronized void install(ClassLoader loader, String senderClass) {
        if (installed || loader == null || senderClass == null || senderClass.isEmpty()) {
            return;
        }
        Class<?> sender = XposedHelpers.findClassIfExists(senderClass, loader);
        if (sender == null) {
            // 启动时短名可能未命中, 等 DdVersionProfile 解析出真实发送类后再补挂
            DdRuntime.log(TAG, "未找到发送类 " + senderClass);
            return;
        }
        int hooked = 0;
        for (Method method : sender.getDeclaredMethods()) {
            boolean hasCollection = false;
            for (Class<?> type : method.getParameterTypes()) {
                if (Collection.class.isAssignableFrom(type)) {
                    hasCollection = true;
                    break;
                }
            }
            if (!hasCollection) {
                continue;
            }
            try {
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            capture(param.args);
                        } catch (Throwable ignored) {
                        }
                    }
                });
                hooked++;
            } catch (Throwable ignored) {
            }
        }
        installed = true;
        DdRuntime.log(TAG, "档位 hook 完成 方法数=" + hooked);
    }

    private static void capture(Object[] args) {
        if (args == null) {
            return;
        }
        for (Object arg : args) {
            if (!(arg instanceof Collection)) {
                continue;
            }
            Collection<?> items = (Collection<?>) arg;
            List<Tier> tiers = new ArrayList<>();
            Set<Integer> energies = new HashSet<>();
            for (Object item : items) {
                Tier tier = toTier(item);
                // 同一能量只保留第一个档位, 避免同数值的多个表情造成重复贴风险
                if (tier != null && tier.valid() && energies.add(tier.energy)) {
                    tiers.add(tier);
                }
            }
            if (tiers.size() >= 2) {
                save(tiers);
            }
        }
    }

    private static Tier toTier(Object item) {
        if (item == null) {
            return null;
        }
        String id = string(field(item, "emotionId"));
        if (id.isEmpty()) {
            return null;
        }
        Tier tier = new Tier();
        tier.id = id;
        tier.name = string(field(item, "emotionName"));
        tier.backgroundId = string(field(item, "backgroundId"));
        tier.backgroundMediaId = string(field(item, "backgroundMediaId"));
        tier.backgroundMediaIdForPanel = string(field(item, "backgroundMediaIdForPanel"));
        Object benefitType = field(item, "benefitType");
        tier.benefitType = benefitType instanceof Number
                ? ((Number) benefitType).intValue() : 2;
        tier.energy = energyOf(field(item, "extension"));
        if (tier.energy <= 0) {
            tier.energy = energyFromId(id);
        }
        return tier;
    }

    private static int energyOf(Object extension) {
        if (extension instanceof Map) {
            return toInt(((Map<?, ?>) extension).get("energy"));
        }
        if (extension != null) {
            String text = String.valueOf(extension);
            int index = text.indexOf("energy");
            if (index >= 0) {
                StringBuilder digits = new StringBuilder();
                for (int i = index + 6; i < text.length(); i++) {
                    char c = text.charAt(i);
                    if (c >= '0' && c <= '9') {
                        digits.append(c);
                    } else if (digits.length() > 0) {
                        break;
                    }
                }
                return toInt(digits.toString());
            }
        }
        return 0;
    }

    private static int energyFromId(String id) {
        StringBuilder digits = new StringBuilder();
        for (int i = id.length() - 1; i >= 0; i--) {
            char c = id.charAt(i);
            if (c >= '0' && c <= '9') {
                digits.insert(0, c);
            } else {
                break;
            }
        }
        return toInt(digits.toString());
    }

    private static void save(List<Tier> tiers) {
        try {
            Collections.sort(tiers, new Comparator<Tier>() {
                @Override
                public int compare(Tier left, Tier right) {
                    return Integer.compare(right.energy, left.energy);
                }
            });
            JSONArray array = new JSONArray();
            for (Tier tier : tiers) {
                JSONObject json = new JSONObject();
                json.put("id", tier.id);
                json.put("name", tier.name);
                json.put("energy", tier.energy);
                json.put("backgroundId", tier.backgroundId);
                json.put("backgroundMediaId", tier.backgroundMediaId);
                json.put("backgroundMediaIdForPanel", tier.backgroundMediaIdForPanel);
                json.put("benefitType", tier.benefitType);
                array.put(json);
            }
            String text = array.toString();
            if (text.equals(lastSaved)) {
                cache = tiers;
                return;
            }
            File file = file();
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            FileUtil.write2File(text, file);
            lastSaved = text;
            cache = tiers;
            StringBuilder names = new StringBuilder();
            for (Tier tier : tiers) {
                if (names.length() > 0) {
                    names.append(", ");
                }
                names.append(tier.energy).append("g");
            }
            DdRuntime.log(TAG, "已缓存 " + tiers.size() + " 档: " + names);
        } catch (Throwable t) {
            DdRuntime.log(TAG, "缓存档位失败 " + t);
        }
    }

    public static synchronized List<Tier> tiers() {
        if (cache != null) {
            return cache;
        }
        List<Tier> tiers = new ArrayList<>();
        try {
            File file = file();
            if (file.exists()) {
                String text = FileUtil.readFromFile(file);
                if (text != null && !text.trim().isEmpty()) {
                    JSONArray array = new JSONArray(text);
                    for (int i = 0; i < array.length(); i++) {
                        JSONObject json = array.optJSONObject(i);
                        if (json == null) {
                            continue;
                        }
                        Tier tier = new Tier();
                        tier.id = json.optString("id", "");
                        tier.name = json.optString("name", "");
                        tier.energy = json.optInt("energy", 0);
                        tier.backgroundId = json.optString("backgroundId", "");
                        tier.backgroundMediaId = json.optString("backgroundMediaId", "");
                        tier.backgroundMediaIdForPanel =
                                json.optString("backgroundMediaIdForPanel", "");
                        tier.benefitType = json.optInt("benefitType", 2);
                        if (tier.valid()) {
                            tiers.add(tier);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (tiers.isEmpty()) {
            tiers.add(fallback());
        }
        // 旧缓存可能包含同能量的多个档位, 这里再去重一次, 只保留第一个
        List<Tier> unique = new ArrayList<>();
        Set<Integer> energies = new HashSet<>();
        for (Tier tier : tiers) {
            if (energies.add(tier.energy)) {
                unique.add(tier);
            }
        }
        tiers = unique;
        Collections.sort(tiers, new Comparator<Tier>() {
            @Override
            public int compare(Tier left, Tier right) {
                return Integer.compare(right.energy, left.energy);
            }
        });
        cache = tiers;
        return tiers;
    }

    /** 未缓存时退回老板英明 99g。 */
    public static Tier fallback() {
        Tier tier = new Tier();
        tier.id = DdConfig.EMOTION_ID;
        tier.name = DdConfig.EMOTION_NAME;
        tier.energy = 99;
        tier.backgroundMediaId = "@lQLPM4mtYTZzu0k2zQEasG_kpXbOf_TKBlRv4Ao_8AA";
        tier.backgroundMediaIdForPanel = "@lQLPD4WsutH-3YlIzPCwEJ2-pNd-kWEGVGsvnRxnAA";
        tier.benefitType = 2;
        return tier;
    }

    public static Tier find(int energy) {
        for (Tier tier : tiers()) {
            if (tier.energy == energy) {
                return tier;
            }
        }
        return null;
    }

    /** 按档位 id 查能量, 未缓存的 id 从尾部数字解析(如 energy_lbym_99g → 99)。 */
    public static int energyOfId(String id) {
        if (id == null || id.isEmpty()) {
            return 0;
        }
        for (Tier tier : tiers()) {
            if (id.equals(tier.id)) {
                return tier.energy;
            }
        }
        return energyFromId(id);
    }

    /** 不超过剩余能量的最大档位。 */
    public static Tier best(int remaining) {
        for (Tier tier : tiers()) {
            if (tier.energy <= remaining) {
                return tier;
            }
        }
        return null;
    }

    public static int smallestEnergy() {
        List<Tier> tiers = tiers();
        int min = Integer.MAX_VALUE;
        for (Tier tier : tiers) {
            if (tier.energy > 0 && tier.energy < min) {
                min = tier.energy;
            }
        }
        return min == Integer.MAX_VALUE ? 1 : min;
    }

    private static File file() {
        return new File(new File(DdConfig.getConfigDirectory(), "group"), FILE_NAME);
    }

    private static Object field(Object target, String name) {
        Class<?> type = target.getClass();
        while (type != null && type != Object.class) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException e) {
                type = type.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static int toInt(Object value) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (Throwable t) {
            return 0;
        }
    }
}
