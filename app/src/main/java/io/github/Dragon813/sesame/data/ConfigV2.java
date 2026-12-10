package io.github.Dragon813.sesame.data;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import io.github.Dragon813.sesame.data.task.ModelTask;
import io.github.Dragon813.sesame.entity.KVNode;
import io.github.Dragon813.sesame.entity.UserEntity;
import io.github.Dragon813.sesame.util.*;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Data
public class ConfigV2 {

    private static final String TAG = ConfigV2.class.getSimpleName();

    public static final ConfigV2 INSTANCE = new ConfigV2();

    @JsonIgnore
    private boolean init;

    private final Map<String, ModelFields> modelFieldsMap = new ConcurrentHashMap<>();

    /**
     * 最近一次与磁盘同步（load 或 save）后的配置文本。
     * 模块 App 与注入进程各持一份 ConfigV2 快照、都会整份落盘，靠它识别"文件被别的进程改过"，
     * 防止任务运行中注入进程的整份保存把模块App刚改的配置（如关闭保护罩）覆盖回去。
     */
    @JsonIgnore
    private static String lastSyncedText;

    /** 上次同步时各字段的值快照（key = modelCode|fieldCode），用于挑出本进程真正改过的字段 */
    @JsonIgnore
    private static final Map<String, String> valueBaseline = new ConcurrentHashMap<>();

    /** 当前内存配置所属账号（load 时记录）。save 的目标账号与其不一致时拒绝写入，防止切换竞态把上一账号配置写进新账号文件 */
    @JsonIgnore
    private static String loadedUserId;

    public void setModelFieldsMap(Map<String, ModelFields> newModels) {
        modelFieldsMap.clear();
        Map<String, ModelConfig> modelConfigMap = ModelTask.getModelConfigMap();
        if (newModels == null) {
            newModels = new HashMap<>();
        }
        for (ModelConfig modelConfig : modelConfigMap.values()) {
            String modelCode = modelConfig.getCode();
            ModelFields newModelFields = new ModelFields();
            ModelFields configModelFields = modelConfig.getFields();
            ModelFields modelFields = newModels.get(modelCode);
            if (modelFields != null) {
                for (ModelField<?> configModelField : configModelFields.values()) {
                    ModelField<?> modelField = modelFields.get(configModelField.getCode());
                    try {
                        if (modelField != null) {
                            Object value = modelField.getValue();
                            if (value != null) {
                                configModelField.setObjectValue(value);
                            } else {
                                // 磁盘该键值为null：重置为代码默认值，不保留上一账号/上一轮的内存残留
                                configModelField.reset();
                            }
                        } else {
                            // 磁盘缺该键（如旧版本生成的配置文件）：重置为代码默认值。
                            // 不重置的话静态字段单例会保留上一个load账号的值，造成配置串号（如大号保护罩串到小号）
                            configModelField.reset();
                        }
                    } catch (Exception e) {
                        Log.printStackTrace(e);
                    }
                    newModelFields.addField(configModelField);
                }
            } else {
                for (ModelField<?> configModelField : configModelFields.values()) {
                    // 磁盘缺整个模型（新模型或旧版本配置）：全部重置为代码默认值
                    configModelField.reset();
                    newModelFields.addField(configModelField);
                }
            }
            modelFieldsMap.put(modelCode, newModelFields);
        }
    }

    public Boolean hasModelFields(String modelCode) {
        return modelFieldsMap.containsKey(modelCode);
    }




    public Boolean hasModelField(String modelCode, String fieldCode) {
        ModelFields modelFields = modelFieldsMap.get(modelCode);
        if (modelFields == null) {
            return false;
        }
        return modelFields.containsKey(fieldCode);
    }





    public static Boolean isModify(String userId) {
        // 有字段级基线时，以基线为准：自上次同步以来有任何字段改动才算修改。
        // 这样磁盘上旧版本残留的多余字段不会被误判为「内存与磁盘不一致」。
        if (!valueBaseline.isEmpty()) {
            return !collectChangedFields().isEmpty();
        }
        // 无基线（load 未执行等场景）时，退回到磁盘包含关系判断：
        // 内存中的配置全部被磁盘包含 → 用户没改过配置，不走保存/重载流程
        String json = null;
        File configV2File;
        if (StringUtil.isEmpty(userId)) {
            configV2File = FileUtil.getDefaultConfigV2File();
        } else {
            configV2File = FileUtil.getConfigV2File(userId);
        }
        if (configV2File.exists()) {
            json = FileUtil.readFromFile(configV2File);
        }
        if (json != null) {
            String formatted = INSTANCE.toSaveStr();
            if (formatted == null) {
                return true;
            }
            if (JsonUtil.isRewriteLossless(formatted, json)) {
                return false;
            }
            return true;
        }
        return true;
    }

    /**
     * 安全导入配置：
     * 1. 先把导入内容读入内存；
     * 2. 解析为 ConfigV2 校验合法性（坏文件直接拒绝，不碰原配置）；
     * 3. 用 write2File 原子写入（已有备份机制兜底）。
     *
     * @return true=导入成功
     */
    public static synchronized boolean importConfig(String userId, java.io.InputStream inputStream) {
        try {
            // 1. 读入内存
            byte[] bytes = FileUtil.readAllBytes(inputStream);
            if (bytes == null || bytes.length == 0) {
                Log.error(TAG, "导入失败：文件内容为空");
                return false;
            }
            String json = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            // 2. 校验解析
            try {
                JsonUtil.copyMapper().readValue(json, ConfigV2.class);
            } catch (Throwable parseError) {
                Log.printStackTrace(TAG, parseError);
                Log.error(TAG, "导入失败：文件不是有效的配置 JSON");
                return false;
            }
            // 3. 原子写入
            File configV2File = StringUtil.isEmpty(userId) ? FileUtil.getDefaultConfigV2File() : FileUtil.getConfigV2File(userId);
            boolean success = FileUtil.write2File(json, configV2File);
            if (success) {
                Log.record("导入配置成功: " + (StringUtil.isEmpty(userId) ? "默认" : userId));
            } else {
                Log.error(TAG, "导入失败：写入磁盘失败");
            }
            return success;
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    public static synchronized Boolean save(String userId, Boolean force) {
        String targetUserId = StringUtil.isEmpty(userId) ? "" : userId;
        // 跨账号写守卫：内存配置属于另一账号时（initUser 与 load 之间的残留任务线程 save），拒绝写入，防止把上一账号配置整份写进新账号文件
        if (loadedUserId != null && !Objects.equals(targetUserId, loadedUserId)) {
            Log.record("配置保存跳过#内存配置属于[" + (loadedUserId.isEmpty() ? "默认" : loadedUserId) + "]#拒绝写入[" + (targetUserId.isEmpty() ? "默认" : targetUserId) + "]");
            return false;
        }
        // 全局开关（滑动验证、解除账号限制、自动切号）统一存放在 config_common.json，
        // 不随账号配置保存，这里只处理账号级字段。
        if (!valueBaseline.isEmpty() && collectChangedFields().isEmpty()) {
            return true;
        }
        // 磁盘在本进程上次同步之后被别的进程（如模块App）改过时，先把磁盘内容合并进来再落盘
        if (mergeDiskChanges(targetUserId)) {
            // 本进程没有可写内容、磁盘上的是更新版本：跳过写入，别把别人的改动覆盖掉
            return true;
        }
        String json = INSTANCE.toSaveStr();
        // 落盘时保留磁盘上旧版本遗留/已删除字段的键，避免升级后保存把旧数据删掉
        File diskFile = StringUtil.isEmpty(userId) ? FileUtil.getDefaultConfigV2File() : FileUtil.getConfigV2File(userId);
        if (diskFile.exists()) {
            String merged = JsonUtil.mergeKeepingSourceKeys(FileUtil.readFromFile(diskFile), json);
            if (merged != null) {
                json = merged;
            }
        }
        boolean success;
        if (StringUtil.isEmpty(userId)) {
            userId = "默认";
            success = FileUtil.setDefaultConfigV2File(json);
        } else {
            success = FileUtil.setConfigV2File(userId, json);
        }

        // ========== 保存成功后触发滚动备份 ==========
        // 默认配置不备份（userId="默认" 时 backupConfigV2WithRolling 找不到对应账号文件，天然跳过）。
        // 账号配置备份前额外检查：全默认配置不备份，避免配置被重置为默认值后又把好的备份覆盖成默认值。
        if (success) {
            if (!StringUtil.isEmpty(userId) && !"默认".equals(userId) && !isAllDefaults()) {
                FileUtil.backupConfigV2WithRolling(userId);
            }
            lastSyncedText = json;
            captureBaseline();
        }

        Log.record("保存配置: " + userId);
        return success;
    }
    
    public static synchronized ConfigV2 load(String userId) {
        Log.i(TAG, "开始加载配置");
        String userName = "";
        File configV2File = null;
        boolean diskValid = false; // 磁盘文件是否成功加载（用于决定是否补充新增字段落盘）
        try {
            if (StringUtil.isEmpty(userId)) {
                configV2File = FileUtil.getDefaultConfigV2File();
                userName = "默认";
            } else {
                configV2File = FileUtil.getConfigV2File(userId);
                UserEntity userEntity = UserIdMap.get(userId);
                if (userEntity == null) {
                    userName = userId;
                } else {
                    userName = userEntity.getShowName();
                }
            }
            Log.record("加载配置: " + userName);

            boolean loaded = false;
            if (configV2File.exists()) {
                String json = FileUtil.readFromFile(configV2File);
                if (!StringUtil.isEmpty(json)) {
                    try {
                        // 先解析到独立对象，解析成功后再通过 setModelFieldsMap 应用到 INSTANCE。
                        // 1) 避免 readerForUpdating 解析中途异常把 INSTANCE 改坏；
                        // 2) setModelFieldsMap 会把磁盘值桥接到 ModelConfig 字段，并把缺失字段重置为默认值，
                        //    杜绝上一账号/上一轮的内存残留串号；
                        // 3) 解析失败时磁盘文件保持原样，不会被默认值覆盖。
                        ConfigV2 parsed = JsonUtil.copyMapper().readValue(json, ConfigV2.class);
                        INSTANCE.setModelFieldsMap(parsed.getModelFieldsMap());
                        loaded = true;
                        diskValid = true;
                    } catch (Throwable parseError) {
                        Log.printStackTrace(TAG, parseError);
                        Log.error(TAG, "配置解析失败: " + userName);
                    }
                } else {
                    Log.error(TAG, "配置文件内容为空: " + userName);
                }
            }

            if (!loaded) {
                // 写入崩溃恢复：如果同目录残留 .tmp 临时文件（写入未完成被中断），
                // 它保存的是用户上一次正要写入的最新配置，优先用它恢复，避免默认配置覆盖。
                // 这不是备份恢复，而是写入事务的善后。
                if (recoverFromTmp(configV2File, userName)) {
                    Log.record("配置恢复已从临时文件恢复: " + userName);
                    loaded = true;
                    diskValid = true;
                } else if (!configV2File.exists()) {
                    // 仅在文件确实不存在时才从默认配置复制/初始化（全新账号），
                    // 避免已有账号的损坏文件被默认配置直接覆盖
                    File defaultConfigV2File = FileUtil.getDefaultConfigV2File();
                    if (defaultConfigV2File.exists()) {
                        String json = FileUtil.readFromFile(defaultConfigV2File);
                        if (!StringUtil.isEmpty(json)) {
                            try {
                                ConfigV2 parsed = JsonUtil.copyMapper().readValue(json, ConfigV2.class);
                                INSTANCE.setModelFieldsMap(parsed.getModelFieldsMap());
                                FileUtil.write2File(json, configV2File);
                                Log.i(TAG, "复制新配置: " + userName);
                                Log.system(TAG, "复制新配置: " + userName);
                                loaded = true;
                                diskValid = true;
                            } catch (Throwable parseError) {
                                Log.printStackTrace(TAG, parseError);
                            }
                        }
                    }
                    if (!loaded) {
                        INSTANCE.setModelFieldsMap(null);
                        unload();
                        Log.i(TAG, "初始新配置: " + userName);
                        Log.system(TAG, "初始新配置: " + userName);
                        FileUtil.write2File(INSTANCE.toSaveStr(), configV2File);
                        loaded = true;
                        diskValid = true;
                    }
                } else {
                    // 文件存在但无法解析、且无 .tmp 可恢复：数据已丢失，
                    // 留着损坏文件毫无意义，直接用默认配置覆盖，让应用回到干净可用状态。
                    INSTANCE.setModelFieldsMap(null);
                    unload();
                    FileUtil.write2File(INSTANCE.toSaveStr(), configV2File);
                    loaded = true;
                    diskValid = true;
                    Log.error(TAG, "配置已损坏，重置为默认配置: " + userName);
                    Log.system(TAG, "配置已损坏，重置为默认配置: " + userName);
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            // 兜底：内存回退默认，不动磁盘
            try {
                INSTANCE.setModelFieldsMap(null);
                unload();
            } catch (Throwable ignored) {
            }
            Log.error(TAG, "配置加载异常，内存使用默认值（未覆盖磁盘）");
        }
        // 全局开关统一存放在 config_common.json，不参与账号配置的加载与基线
        INSTANCE.setInit(true);
        // 确保磁盘包含当前版本全部字段：新增字段落盘；已删除/旧版本不认识的键原样保留。
        // 仅在磁盘文件有效加载成功时才补充，避免对损坏文件做无意义写入。
        if (diskValid && configV2File != null && configV2File.exists()) {
            try {
                String diskJson = FileUtil.readFromFile(configV2File);
                String merged = JsonUtil.mergeKeepingSourceKeys(diskJson, INSTANCE.toSaveStr());
                if (merged != null && !JsonUtil.isSameData(diskJson, merged)) {
                    Log.i(TAG, "补充新增字段并格式化配置: " + userName);
                    FileUtil.write2File(merged, configV2File);
                }
            } catch (Throwable t) {
                Log.printStackTrace(TAG, t);
            }
        }
        // 记录内存配置归属账号与同步文本基线，供 save() 的跨账号守卫与磁盘冲突合并使用
        loadedUserId = StringUtil.isEmpty(userId) ? "" : userId;
        lastSyncedText = configV2File != null && configV2File.exists() ? FileUtil.readFromFile(configV2File) : null;
        captureBaseline();
        Log.i(TAG, "加载配置结束");
        return INSTANCE;
    }

    public static synchronized void unload() {
        for (ModelFields modelFields : INSTANCE.modelFieldsMap.values()) {
            for (ModelField<?> modelField : modelFields.values()) {
                if (modelField != null) {
                    modelField.reset();
                }
            }
        }
    }

    /**
     * 写入崩溃恢复：从同目录残留的 .tmp.* 临时文件恢复配置。
     * write2File 先写 .tmp.<pid>_<ts>_<rand> 再原子替换正式文件；若进程在替换前被杀，
     * .tmp 文件保留了用户上一次正要写入的最新完整配置。本方法扫描所有匹配的临时文件，
     * 取最新一份能完整解析的应用到内存并写回正式文件。
     * 这不是备份恢复，而是写入事务的善后，不会触碰备份目录。
     *
     * @return true=已从临时文件恢复并写回磁盘
     */
    private static boolean recoverFromTmp(File configV2File, String userName) {
        if (configV2File == null || configV2File.getParentFile() == null) {
            return false;
        }
        String tmpPrefix = configV2File.getName() + ".tmp.";
        File[] candidates = configV2File.getParentFile().listFiles((dir, name) -> name.startsWith(tmpPrefix));
        if (candidates == null || candidates.length == 0) {
            return false;
        }
        // 按修改时间从新到旧排序，优先尝试最新的临时文件
        java.util.Arrays.sort(candidates, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (File tmpFile : candidates) {
            try {
                String tmpJson = FileUtil.readFromFile(tmpFile);
                if (StringUtil.isEmpty(tmpJson)) {
                    continue;
                }
                ConfigV2 parsed = JsonUtil.copyMapper().readValue(tmpJson, ConfigV2.class);
                INSTANCE.setModelFieldsMap(parsed.getModelFieldsMap());
                boolean success = FileUtil.write2File(tmpJson, configV2File);
                if (success) {
                    Log.i(TAG, "临时文件恢复成功: " + userName + "#临时文件: " + tmpFile.getName());
                    // 恢复成功后清理已用的临时文件
                    try { tmpFile.delete(); } catch (Throwable ignored) {}
                }
                return success;
            } catch (Throwable t) {
                // 该临时文件损坏：跳过，尝试下一份
                Log.printStackTrace(TAG, t);
                try { tmpFile.delete(); } catch (Throwable ignored) {}
            }
        }
        return false;
    }

    public String toSaveStr() {
        return JsonUtil.toFormatJsonString(this);
    }

    /**
     * 判断当前内存配置是否全部为默认值。
     * 用于备份前的保护：如果配置已被重置为全默认，不备份，避免覆盖掉之前的好备份。
     */
    private static boolean isAllDefaults() {
        for (ModelFields modelFields : INSTANCE.modelFieldsMap.values()) {
            for (ModelField<?> field : modelFields.values()) {
                if (field != null && !field.isDefault()) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 值的稳定文本形式：集合/映射先排序再拼接，避免顺序抖动把「没改」误判成「本进程改过」
     */
    private static String stableValueText(Object value) {
        if (value instanceof List) {
            // List 的顺序就是值本身，不能排序
            return String.valueOf(value);
        }
        if (value instanceof java.util.Collection) {
            java.util.List<String> parts = new ArrayList<>();
            for (Object item : (java.util.Collection<?>) value) {
                parts.add(String.valueOf(item));
            }
            java.util.Collections.sort(parts);
            return parts.toString();
        }
        if (value instanceof Map) {
            java.util.List<String> parts = new ArrayList<>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                parts.add(entry.getKey() + "=" + entry.getValue());
            }
            java.util.Collections.sort(parts);
            return parts.toString();
        }
        return String.valueOf(value);
    }

    /** 记录当前各字段的值快照，用于之后判断"本进程改过哪些字段" */
    private static void captureBaseline() {
        Map<String, String> baseline = new HashMap<>();
        for (Map.Entry<String, ModelFields> modelEntry : INSTANCE.modelFieldsMap.entrySet()) {
            for (ModelField<?> field : modelEntry.getValue().values()) {
                if (field != null && field.getCode() != null) {
                    baseline.put(fieldKey(modelEntry.getKey(), field.getCode()), stableValueText(field.getValue()));
                }
            }
        }
        valueBaseline.clear();
        valueBaseline.putAll(baseline);
    }

    /**
     * 收集本进程相对上次同步改过的字段（key = {@code modelCode|fieldCode}）。
     * 没有基线的字段一律不算本进程改动——宁可少合并，也不拿旧值覆盖新值。
     */
    private static Map<String, Object> collectChangedFields() {
        Map<String, Object> changed = new LinkedHashMap<>();
        for (Map.Entry<String, ModelFields> modelEntry : INSTANCE.modelFieldsMap.entrySet()) {
            for (ModelField<?> field : modelEntry.getValue().values()) {
                if (field == null || field.getCode() == null) {
                    continue;
                }
                String key = fieldKey(modelEntry.getKey(), field.getCode());
                String baseline = valueBaseline.get(key);
                if (baseline == null || baseline.equals(stableValueText(field.getValue()))) {
                    continue;
                }
                changed.put(key, copyFieldValue(field.getValue()));
            }
        }
        return changed;
    }

    /**
     * 落盘前把「磁盘上更新的内容」和「本进程自己的改动」合到一起：
     * 磁盘被别的进程改过时先重载，再把本进程改过的字段压回去，两边都不会丢。
     *
     * @return true 表示本进程没有可写内容（已采纳磁盘上的更新），调用方应跳过本次写入
     */
    private static boolean mergeDiskChanges(String userId) {
        try {
            File configV2File = StringUtil.isEmpty(userId) ? FileUtil.getDefaultConfigV2File() : FileUtil.getConfigV2File(userId);
            if (!configV2File.exists() || lastSyncedText == null) {
                return false;
            }
            String disk = FileUtil.readFromFile(configV2File);
            if (disk == null || disk.equals(lastSyncedText)) {
                return false;
            }
            Map<String, Object> changed = collectChangedFields();
            // 先重载，让本进程也看到别的进程刚写入的内容
            JsonUtil.copyMapper().readerForUpdating(INSTANCE).readValue(disk);
            if (changed.isEmpty()) {
                // 本进程没有改动：直接采纳磁盘更新。
                lastSyncedText = disk;
                captureBaseline();
                Log.record("配置已被其他进程更新，本进程无改动，已重载并跳过写入");
                return true;
            }
            for (Map.Entry<String, Object> entry : changed.entrySet()) {
                int separator = entry.getKey().indexOf('|');
                ModelFields modelFields = INSTANCE.modelFieldsMap.get(entry.getKey().substring(0, separator));
                ModelField<?> field = modelFields == null ? null : modelFields.get(entry.getKey().substring(separator + 1));
                if (field != null) {
                    field.setObjectValue(entry.getValue());
                }
            }
            Log.record("配置已被其他进程更新，已合并本进程改动后再保存");
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        return false;
    }

    private static String fieldKey(String modelCode, String fieldCode) {
        return modelCode + "|" + fieldCode;
    }

    /** 字段值的浅拷贝：集合/Map/KVNode 复制一份，避免重载时被就地改掉；其余按不可变类型处理 */
    private static Object copyFieldValue(Object value) {
        if (value instanceof Set) {
            return new LinkedHashSet<>((Set<?>) value);
        }
        if (value instanceof Map) {
            return new LinkedHashMap<>((Map<?, ?>) value);
        }
        if (value instanceof List) {
            return new ArrayList<>((List<?>) value);
        }
        if (value instanceof KVNode) {
            KVNode<?, ?> node = (KVNode<?, ?>) value;
            return new KVNode<>(node.getKey(), node.getValue());
        }
        return value;
    }

}
