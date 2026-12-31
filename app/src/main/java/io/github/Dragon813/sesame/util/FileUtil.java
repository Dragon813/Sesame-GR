package io.github.Dragon813.sesame.util;

import static io.github.Dragon813.sesame.util.idMap.UserIdMap.getShowName;
import android.os.Build;
import android.os.Environment;
import io.github.Dragon813.sesame.BuildConfig;
import io.github.Dragon813.sesame.dingtalk.entry.DdHostEntry;
import io.github.Dragon813.sesame.hook.Toast;
import io.github.Dragon813.sesame.model.normal.base.BaseModel;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

public class FileUtil {
    private static final String TAG = FileUtil.class.getSimpleName();
    //路径
    public static final String CONFIG_DIRECTORY_NAME = "sesame";
    // 存放从 GitHub Releases 下载的 sha256 校验文件
    public static final String VERIFIED_DIRECTORY_NAME = "Verified";
    public static final File MAIN_DIRECTORY_FILE = getMainDirectoryFile();
    public static final File CONFIG_DIRECTORY_FILE = getConfigDirectoryFile();
    public static final File LOG_DIRECTORY_FILE = getLogDirectoryFile();
    private static File cityCodeFile;
    private static File wuaFile;
    
    // 备份相关配置（可根据需求调整n值，比如n=3则A/B/C循环）
    private static int BACKUP_MAX_COUNT = 5; // 配置读取失败时的默认值
    private static final String BACKUP_DIR_NAME = "bak"; // 备份子目录名
    public static final String BACKUP_FILE_PREFIX = "config_v2_";
    public static final String BACKUP_FILE_EXT = ".json";
    // write2File 临时文件名的进程内自增计数器，配合 PID 确保同一进程内绝对唯一
    private static final AtomicLong TMP_FILE_COUNTER = new AtomicLong(0);
    
    /**
     * 从 BaseModel 动态读取备份保留份数（核心修改）
     *
     * @return 配置中的备份份数，失败则返回默认值5
     */
    public static int getBackupMaxCountFromConfig() {
        try {
            //获取 BaseModel 实例（注意：原代码bakupConfigDays有拼写错误，建议修正为backupConfigDays）
            Integer configCount = BaseModel.backupConfigDays.getValue();
            
            //校验配置值有效性（非正数则用默认值）
            if (configCount != null && configCount > 0) {
                // 限制最大备份数量，防止配置错误导致问题
                int maxLimit = 26; // A-Z最多26个
                return Math.min(configCount, maxLimit);
            } else {
                Log.error("BaseModel中备份份数配置无效（值：" + configCount + "），使用默认值" + 5);
                return 5;
            }
        } catch (Exception e) {
            // 捕获所有异常（BaseModel实例获取失败/方法调用失败等）
            Log.error("读取BaseModel备份配置失败，使用默认值" + 5);
            Log.printStackTrace("FileUtil.getBackupMaxCountFromConfig", e);
            return 5;
        }
    }
    
    /**
     * 获取备份根目录（sesame/bak）
     */
    public static File getBackupDirectoryFile() {
        File mainDir = getMainDirectoryFile();
        File backupDir = new File(mainDir, BACKUP_DIR_NAME);
        if (!backupDir.exists()) {
            backupDir.mkdirs(); // 不存在则创建
        }
        return backupDir;
    }
    
    /**
     * 生成备份文件的后缀（A/B/C...）
     *
     * @param index 索引（0=A,1=B,2=C...）
     */
    public static String getBackupSuffix(int index) {
        return String.valueOf((char) ('A' + index));
    }
    
    /**
     * 检查指定用户当天是否已备份过config_v2
     *
     * @param userId 用户ID（空则为默认用户）
     */
    public static boolean isConfigV2BackedUpTodayForUser(String userId) {
        String safeUserId = StringUtil.isEmpty(userId) ? "default" : userId;
        File backupDir = getBackupDirectoryFile();
        int maxCount = getBackupMaxCountFromConfig(); // 动态获取份数
        
        // 遍历所有可能的备份后缀（A/B/C...）
        for (int i = 0; i < maxCount; i++) {
            String suffix = getBackupSuffix(i);
            File backupFile = new File(backupDir, BACKUP_FILE_PREFIX + safeUserId + "_" + suffix + BACKUP_FILE_EXT);
            if (backupFile.exists() && isFileModifiedToday(backupFile)) {
                return true; // 当天已有备份
            }
        }
        return false;
    }
    
    /**
     * 判断文件是否为当天修改（复用项目日志工具的日期格式化）
     */
    private static boolean isFileModifiedToday(File file) {
        long fileLastModified = file.lastModified();
        // 防护：文件不存在/无修改时间
        if (fileLastModified == 0L) {
            return false;
        }
        // 复用 Log 类的线程安全日期格式化器
        SimpleDateFormat dateFormat = Log.DATE_FORMAT_THREAD_LOCAL.get();
        if (dateFormat == null) {
            dateFormat = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
        }
        // 格式化文件修改日期和当前日期
        String fileDate = dateFormat.format(new Date(fileLastModified));
        String todayDate = dateFormat.format(new Date());
        // 对比日期字符串
        return fileDate.equals(todayDate);
    }
    
    /**
     * 找到指定用户下「下一个要使用的备份文件」（按A→B→C顺序，循环覆盖）
     * 核心修改：不再找最早修改的文件，而是按后缀顺序分配
     *
     * @param userId 用户ID（空则为默认用户）
     */
    private static File findNextBackupFileForUser(String userId) {
        String safeUserId = StringUtil.isEmpty(userId) ? "default" : userId;
        File backupDir = getBackupDirectoryFile();
        int maxCount = getBackupMaxCountFromConfig(); // 动态获取份数
        
        // 步骤1：遍历所有后缀（A→B→C），找到第一个「不存在」的文件
        for (int i = 0; i < maxCount; i++) {
            String suffix = getBackupSuffix(i);
            File file = new File(backupDir, BACKUP_FILE_PREFIX + safeUserId + "_" + suffix + BACKUP_FILE_EXT);
            if (!file.exists()) {
                return file; // 找到未使用的后缀，返回该文件
            }
        }
        
        // 步骤2：所有后缀都已使用，找到「修改时间最早」的后缀文件（循环覆盖）
        // （注：这里保留时间排序是为了循环时覆盖最早的，保证A→B→C→A的逻辑）
        File oldestFile = null;
        long oldestTime = Long.MAX_VALUE;
        for (int i = 0; i < maxCount; i++) {
            String suffix = getBackupSuffix(i);
            File file = new File(backupDir, BACKUP_FILE_PREFIX + safeUserId + "_" + suffix + BACKUP_FILE_EXT);
            long fileTime = file.lastModified();
            if (fileTime < oldestTime) {
                oldestTime = fileTime;
                oldestFile = file;
            }
        }
        
        // 兜底：理论上不会为空，因为步骤1已确认所有文件都存在
        return oldestFile != null ? oldestFile : new File(backupDir, BACKUP_FILE_PREFIX + safeUserId + "_A" + BACKUP_FILE_EXT);
    }
    
    /**
     * 执行用户config_v2的n天滚动备份（每日一次，按A→B→C顺序循环）
     *
     * @param userId 用户ID（空则为默认用户）
     */
    public static void backupConfigV2WithRolling(String userId) {
        BACKUP_MAX_COUNT = getBackupMaxCountFromConfig();
        // 1. 校验：当天已备份则跳过
        if (isConfigV2BackedUpTodayForUser(userId)) {
            Log.record(FileUtil.class.getSimpleName()+"#用户[" + (StringUtil.isEmpty(userId) ? "default" : userId) + "]当天已备份，跳过");
            return;
        }
        
        // 2. 获取原配置文件
        File originalFile = StringUtil.isEmpty(userId) ? getDefaultConfigV2File() : getConfigV2File(userId);
        if (!originalFile.exists()) {
            Log.error("原配置文件不存在，跳过备份: " + originalFile.getPath());
            return;
        }
        
        // 3. 找到该用户下一个要使用的备份文件（按A→B→C顺序）
        File targetFile = findNextBackupFileForUser(userId); // 替换为新的方法
        
        // 5. 执行备份（覆盖目标文件）
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Files.copy(originalFile.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            Log.record("备份成功🔄配置覆盖滚动" + BACKUP_MAX_COUNT + "次循环#用户:" + (StringUtil.isEmpty(userId) ? "default" : getShowName(getShowName(userId))) + "#备份文件:" + getBackupDirectoryFile().getPath() + "/" + targetFile.getName());
        } catch (IOException e) {
            Log.printStackTrace(FileUtil.class.getSimpleName(), e);
            Log.error("备份失败|用户: " + (StringUtil.isEmpty(userId) ? "default" : userId) + "|原因: " + e.getMessage());
        }
    }
    
    /**
     * 查找最新的备份文件
     * @param userId 用户ID
     * @return 最新的备份文件
     */
    public static File findLatestBackupFile(String userId) {
        String safeUserId = StringUtil.isEmpty(userId) ? "default" : userId;
        File backupDir = getBackupDirectoryFile();
        int maxCount = getBackupMaxCountFromConfig();
        
        File latestFile = null;
        long latestTime = 0;
        
        for (int i = 0; i < maxCount; i++) {
            String suffix = getBackupSuffix(i);
            File file = new File(backupDir, BACKUP_FILE_PREFIX + safeUserId + "_" + suffix + BACKUP_FILE_EXT);
            if (file.exists()) {
                long fileTime = file.lastModified();
                if (fileTime > latestTime) {
                    latestTime = fileTime;
                    latestFile = file;
                }
            }
        }
        
        return latestFile;
    }
    
    @SuppressWarnings("deprecation")
    private static File getMainDirectoryFile() {
        String storageDirStr = Environment.getExternalStorageDirectory() + File.separator + "Android" + File.separator + "media" + File.separator + ClassUtil.PACKAGE_NAME;
        File storageDir = new File(storageDirStr);
        File mainDir = new File(storageDir, CONFIG_DIRECTORY_NAME);
        if (mainDir.exists()) {
            if (mainDir.isFile()) {
                mainDir.delete();
                mainDir.mkdirs();
            }
        }
        else {
            mainDir.mkdirs();
        }
        return mainDir;
    }
    
    /**
     * 校验文件目录（sesame/Verified），用于存放从 GitHub 下载的 sha256 文本文件
     */
    public static File getVerifiedDirectoryFile() {
        File verifiedDir = new File(MAIN_DIRECTORY_FILE, VERIFIED_DIRECTORY_NAME);
        if (verifiedDir.exists()) {
            if (verifiedDir.isFile()) {
                verifiedDir.delete();
                verifiedDir.mkdirs();
            }
        }
        else {
            verifiedDir.mkdirs();
        }
        return verifiedDir;
    }

    /**
     * 日志目录按当前进程所属应用隔离: 支付宝进程写支付宝目录, 钉钉进程写钉钉目录,
     * 避免钉钉侧通过共享 Log 把日志写进支付宝日志文件。
     */
    private static File getLogDirectoryFile() {
        File logDir = new File(getLogMainDirectoryFile(), "log");
        if (logDir.exists()) {
            if (logDir.isFile()) {
                logDir.delete();
                logDir.mkdirs();
            }
        }
        else {
            logDir.mkdirs();
        }
        return logDir;
    }

    /**
     * 支付宝侧日志目录, 与当前进程无关。
     * 钉钉进程读取支付宝能量日志时使用。
     */
    public static File getAlipayLogDirectory() {
        File logDir = new File(MAIN_DIRECTORY_FILE, "log");
        if (!logDir.exists()) {
            logDir.mkdirs();
        }
        return logDir;
    }

    private static File getLogMainDirectoryFile() {
        String packageName = getCurrentProcessPackageName();
        // 只有钉钉进程使用自己的目录; 支付宝各子进程以及模块自身 UI 进程都读取支付宝日志目录,
        // 否则主界面“森林记录/庄园记录”等会指向一个空的模块目录。
        if (DdHostEntry.PACKAGE_NAME.equals(packageName)) {
            File mainDir = new File(new File(Environment.getExternalStorageDirectory(),
                    "Android" + File.separator + "media" + File.separator + packageName), CONFIG_DIRECTORY_NAME);
            if (!mainDir.exists()) {
                mainDir.mkdirs();
            }
            return mainDir;
        }
        return MAIN_DIRECTORY_FILE;
    }

    /**
     * 当前进程所属应用包名(去掉 :xxx 子进程后缀), 取不到时回退支付宝包名。
     */
    private static String getCurrentProcessPackageName() {
        String processName = null;
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            java.lang.reflect.Method method = activityThread.getDeclaredMethod("currentProcessName");
            method.setAccessible(true);
            Object value = method.invoke(null);
            if (value instanceof String) {
                processName = (String) value;
            }
        } catch (Throwable ignored) {
        }
        if (processName == null || processName.isEmpty()) {
            try {
                Class<?> activityThread = Class.forName("android.app.ActivityThread");
                java.lang.reflect.Method method = activityThread.getDeclaredMethod("currentApplication");
                method.setAccessible(true);
                Object application = method.invoke(null);
                if (application != null) {
                    processName = (String) android.app.Application.class.getMethod("getProcessName").invoke(application);
                }
            } catch (Throwable ignored) {
            }
        }
        if (processName == null || processName.isEmpty()) {
            try (FileInputStream inputStream = new FileInputStream("/proc/self/cmdline")) {
                byte[] buffer = new byte[256];
                int length = inputStream.read(buffer);
                if (length > 0) {
                    int end = 0;
                    while (end < length && buffer[end] != 0) {
                        end++;
                    }
                    processName = new String(buffer, 0, end, "UTF-8");
                }
            } catch (Throwable ignored) {
            }
        }
        if (processName == null || processName.isEmpty()) {
            return ClassUtil.PACKAGE_NAME;
        }
        int colon = processName.indexOf(':');
        return colon > 0 ? processName.substring(0, colon) : processName;
    }
    
    private static File getConfigDirectoryFile() {
        File configDir = new File(MAIN_DIRECTORY_FILE, "config");
        if (configDir.exists()) {
            if (configDir.isFile()) {
                configDir.delete();
                configDir.mkdirs();
            }
        }
        else {
            configDir.mkdirs();
        }
        return configDir;
    }
    
    public static File getUserConfigDirectoryFile(String userId) {
        File configDir = new File(CONFIG_DIRECTORY_FILE, userId);
        if (configDir.exists()) {
            if (configDir.isFile()) {
                configDir.delete();
                configDir.mkdirs();
            }
        }
        else {
            configDir.mkdirs();
        }
        return configDir;
    }
    
    public static File getDefaultConfigV2File() {
        return new File(MAIN_DIRECTORY_FILE, "config_v2.json");
    }
    
    public static boolean setDefaultConfigV2File(String json) {
        return write2File(json, new File(MAIN_DIRECTORY_FILE, "config_v2.json"));
    }
    
    public static File getConfigV2File(String userId) {
        File file = new File(CONFIG_DIRECTORY_FILE + "/" + userId, "config_v2.json");
        if (!file.exists()) {
            File oldFile = new File(CONFIG_DIRECTORY_FILE, "config_v2-" + userId + ".json");
            if (oldFile.exists()) {
                if (write2File(readFromFile(oldFile), file)) {
                    oldFile.delete();
                }
                else {
                    file = oldFile;
                }
            }
        }
        return file;
    }
    
    public static boolean setConfigV2File(String userId, String json) {
        return write2File(json, new File(CONFIG_DIRECTORY_FILE + "/" + userId, "config_v2.json"));
    }
    
    public static File getTokenConfigFile() {
        return new File(MAIN_DIRECTORY_FILE, "token_config.json");
    }
    
    public static boolean setTokenConfigFile(String json) {
        return write2File(json, new File(MAIN_DIRECTORY_FILE, "token_config.json"));
    }
    
    public static File getSelfIdFile(String userId) {
        File file = new File(CONFIG_DIRECTORY_FILE + "/" + userId, "self.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getFriendIdMapFile(String userId) {
        File file = new File(CONFIG_DIRECTORY_FILE + "/" + userId, "friend.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File runtimeInfoFile(String userId) {
        File runtimeInfoFile = new File(CONFIG_DIRECTORY_FILE + "/" + userId, "runtimeInfo.json");
        if (!runtimeInfoFile.exists()) {
            try {
                runtimeInfoFile.createNewFile();
            }
            catch (Throwable ignored) {
            }
        }
        return runtimeInfoFile;
    }
    
    public static File getCooperationIdMapFile(String userId) {
        File file = new File(CONFIG_DIRECTORY_FILE + "/" + userId, "cooperation.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getVitalityBenefitIdMap(String userId) {
        File file = new File(CONFIG_DIRECTORY_FILE + "/" + userId, "vitalityBenefit.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getGameCenterMallItemMap(String userId) {
        File file = new File(CONFIG_DIRECTORY_FILE + "/" + userId, "gameCenterMallItem.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getFarmOrnamentsIdMapFile(String userId) {
        File file = new File(CONFIG_DIRECTORY_FILE + "/" + userId, "farmOrnaments.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getMemberBenefitIdMapFile(String userId) {
        File file = new File(CONFIG_DIRECTORY_FILE + "/" + userId, "memberBenefit.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getPromiseSimpleTemplateIdMapFile(String userId) {
        File file = new File(CONFIG_DIRECTORY_FILE + "/" + userId, "promiseSimpleTemplate.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getStatusFile(String userId) {
        File file = new File(CONFIG_DIRECTORY_FILE + "/" + userId, "status.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getStatisticsFile() {
        File statisticsFile = new File(MAIN_DIRECTORY_FILE, "statistics.json");
        if (statisticsFile.exists() && statisticsFile.isDirectory()) {
            statisticsFile.delete();
        }
        if (statisticsFile.exists()) {
            Log.i(TAG, "[statistics]读:" + statisticsFile.canRead() + ";写:" + statisticsFile.canWrite());
        }
        else {
            Log.i(TAG, "statisticsFile.json文件不存在");
        }
        return statisticsFile;
    }
    
    public static File getTreeIdMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "tree.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getReserveIdMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "reserve.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getAnimalIdMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "animal.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getMarathonIdMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "marathon.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getNewAncientTreeIdMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "newAncientTree.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getPlantSceneIdMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "PlantScene.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getrpcRequestMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "rpcRequest.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getBeachIdMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "beach.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getForestHuntIdMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "ForestHunt.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getMemberCreditSesameTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "MemberCreditSesameTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getAntForestVitalityTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "AntForestVitalityTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getAntForestHuntTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "AntForestHuntTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getAntFarmDoFarmTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "AntFarmDoFarmTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getAntFarmDrawMachineTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "AntFarmDrawMachineTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    public static File getAntFarmChickenChefTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "AntFarmChickenChefTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    public static File getAntDodoTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "AntDodoTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    public static File getAntOceanAntiepTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "AntOceanAntiepTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    public static File getAntOceanFishBlackListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "AntOceanFishBlack.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getAntOrchardTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "AntOrchardTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    public static File getAntOrchardDrawTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "AntOrchardDrawTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    public static File getGoldenBeansTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "GoldenBeansTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    public static File getMonopolyTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "MonopolyTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getAntStallTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "AntStallTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    public static File getMiniGameTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "MiniGameTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    /** 游戏任务适配表（MiniGameTaskTable），与 MiniGameTask.json 平级；缺失/损坏时由默认表重建。 */
    public static File getMiniGameTaskTableFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "MiniGameTaskTable.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    /** 游戏任务收集表的图标缓存（key=任务名[描述]，value=图标地址），与 MiniGameTask.json 平级 */
    public static File getMiniGameTaskIconMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "MiniGameTaskIcon.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    public static File getAntSportsTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "AntSportsTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    public static File getPathThemeMapListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "PathThemeMapList.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getAntMemberTaskListMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "AntMemberTask.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getWalkPathIdMapFile() {
        File file = new File(MAIN_DIRECTORY_FILE, "walkPath.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
    
    public static File getExportedStatisticsFile() {
        String storageDirStr = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) + File.separator + CONFIG_DIRECTORY_NAME;
        File storageDir = new File(storageDirStr);
        if (!storageDir.exists()) {
            storageDir.mkdirs();
        }
        File exportedStatisticsFile = new File(storageDir, "statistics.json");
        if (exportedStatisticsFile.exists() && exportedStatisticsFile.isDirectory()) {
            exportedStatisticsFile.delete();
        }
        return exportedStatisticsFile;
    }
    
    /**
     * 按账号分目录的好友统计文件, 与friend.json/self.json同目录, 多账号互不干扰
     */
    public static File getFriendWatchFile(String userId) {
        File file = new File(CONFIG_DIRECTORY_FILE + "/" + userId, "friendWatch.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    /**
     * 好友模块按账号存放的数据文件；当前账号未识别时落到配置根目录。
     */
    private static File getFriendDataFile(String fileName) {
        String userId = io.github.Dragon813.sesame.util.idMap.UserIdMap.getCurrentUid();
        File dir = userId == null || userId.isEmpty() ? CONFIG_DIRECTORY_FILE : new File(CONFIG_DIRECTORY_FILE, userId);
        File file = new File(dir, fileName);
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    /** 加好友候选池/去重记录 */
    public static File getFriendAddCandidatesFile() {
        return getFriendDataFile("friendAddCandidates.json");
    }

    /** 加好友当日状态 */
    public static File getFriendAddStateFile() {
        return getFriendDataFile("friendAddState.json");
    }

    /** 删好友扫描状态与待删名单 */
    public static File getFriendCleanupFile() {
        return getFriendDataFile("friendCleanup.json");
    }

    /** 群好友来源使用的群列表缓存 */
    public static File getFriendGroupListFile() {
        return getFriendDataFile("friendGroupList.json");
    }
    
    public static File getWuaFile() {
        if (wuaFile == null) {
            wuaFile = new File(MAIN_DIRECTORY_FILE, "wua.list");
        }
        return wuaFile;
    }
    
    public static File exportFile(File file) {
        String exportDirStr = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) + File.separator + CONFIG_DIRECTORY_NAME;
        File exportDir = new File(exportDirStr);
        if (!exportDir.exists()) {
            exportDir.mkdirs();
        }
        File exportFile = new File(exportDir, file.getName());
        if (exportFile.exists() && exportFile.isDirectory()) {
            exportFile.delete();
        }
        if (FileUtil.copyTo(file, exportFile)) {
            return exportFile;
        }
        return null;
    }
    
    public static File getCityCodeFile() {
        if (cityCodeFile == null) {
            cityCodeFile = new File(MAIN_DIRECTORY_FILE, "cityCode.json");
            if (cityCodeFile.exists() && cityCodeFile.isDirectory()) {
                cityCodeFile.delete();
            }
        }
        return cityCodeFile;
    }
    
    public static File getRuntimeLogFile() {
        File runtimeLogFile = new File(LOG_DIRECTORY_FILE, Log.getLogFileName("runtime"));
        if (runtimeLogFile.exists() && runtimeLogFile.isDirectory()) {
            runtimeLogFile.delete();
        }
        if (!runtimeLogFile.exists()) {
            try {
                runtimeLogFile.createNewFile();
            }
            catch (Throwable ignored) {
            }
        }
        return runtimeLogFile;
    }
    
    public static File getRecordLogFile() {
        File recordLogFile = new File(LOG_DIRECTORY_FILE, Log.getLogFileName("record"));
        if (recordLogFile.exists() && recordLogFile.isDirectory()) {
            recordLogFile.delete();
        }
        if (!recordLogFile.exists()) {
            try {
                recordLogFile.createNewFile();
            }
            catch (Throwable ignored) {
            }
        }
        return recordLogFile;
    }
    
    public static File getSystemLogFile() {
        File systemLogFile = new File(LOG_DIRECTORY_FILE, Log.getLogFileName("system"));
        if (systemLogFile.exists() && systemLogFile.isDirectory()) {
            systemLogFile.delete();
        }
        if (!systemLogFile.exists()) {
            try {
                systemLogFile.createNewFile();
            }
            catch (Throwable ignored) {
            }
        }
        return systemLogFile;
    }
    
    public static File getDebugLogFile() {
        File debugLogFile = new File(LOG_DIRECTORY_FILE, Log.getLogFileName("debug"));
        if (debugLogFile.exists() && debugLogFile.isDirectory()) {
            debugLogFile.delete();
        }
        if (!debugLogFile.exists()) {
            try {
                debugLogFile.createNewFile();
            }
            catch (Throwable ignored) {
            }
        }
        return debugLogFile;
    }
    
    /** 使用说明文件前缀: 与 log 目录平级, 释放后文件名固定为 使用说明.md */
    public static final String USER_GUIDE_FILE_PREFIX = "使用说明";

    /** APK 内置的使用说明文件(assets 目录), 释放到 sesame 根目录时保持同名 */
    public static final String USER_GUIDE_ASSET_NAME = "使用说明.md";

    /**
     * 查找支付宝侧与 log 目录平级的“使用说明”文件。
     * 优先返回固定文件名 使用说明.md; 兼容历史遗留的 使用说明*.md / 使用说明*.txt 时取修改时间最新的一份;
     * 找不到返回 null。
     */
    public static File findUserGuideFile() {
        File guide = new File(MAIN_DIRECTORY_FILE, USER_GUIDE_ASSET_NAME);
        if (guide.isFile()) {
            return guide;
        }
        File[] files = MAIN_DIRECTORY_FILE.listFiles();
        if (files == null) {
            return null;
        }
        File latest = null;
        for (File file : files) {
            if (file == null || !file.isFile()) {
                continue;
            }
            String name = file.getName();
            if (!name.startsWith(USER_GUIDE_FILE_PREFIX)) {
                continue;
            }
            String lower = name.toLowerCase(Locale.US);
            if (!lower.endsWith(".md") && !lower.endsWith(".txt")) {
                continue;
            }
            if (latest == null || file.lastModified() > latest.lastModified()) {
                latest = file;
            }
        }
        return latest;
    }

    /** 编译 APK 的日期(取自 BuildConfig.BUILD_TIME), 格式 yyyyMMdd, 用于使用说明页副标题显示 */
    public static String getUserGuideBuildDate() {
        String buildTime = BuildConfig.BUILD_TIME;
        if (StringUtil.isEmpty(buildTime)) {
            SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd", Locale.getDefault());
            return sdf.format(new Date());
        }
        String digits = buildTime.replaceAll("[^0-9]", "");
        return digits.length() > 8 ? digits.substring(0, 8) : digits;
    }

    /**
     * 把 APK 内置的使用说明释放到支付宝侧 sesame 根目录(与 log 平级), 文件名固定为 使用说明.md:
     * 内容与已有文件不同时覆盖写入, 保证更新 APK 后能看到最新文档;
     * 同时清理历史版本释放的 使用说明yyyyMMddHHmm.md 等文件。传入的流由本方法负责关闭。
     */
    public static File releaseUserGuide(InputStream in) {
        if (in == null) {
            return null;
        }
        File target = new File(MAIN_DIRECTORY_FILE, USER_GUIDE_ASSET_NAME);
        StringBuilder content = new StringBuilder();
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
            char[] buffer = new char[4096];
            int len;
            while ((len = reader.read(buffer)) > 0) {
                content.append(buffer, 0, len);
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            close(reader);
            return null;
        }
        close(reader);
        String newContent = content.toString();
        File result = null;
        if (target.exists() && newContent.equals(readFromFile(target))) {
            // 内容一致时不再重复写盘
            result = target;
        } else if (write2File(newContent, target)) {
            result = target;
        }
        if (result != null) {
            cleanHistoryUserGuides(target);
        }
        return result;
    }

    /** 清理历史版本释放的 使用说明yyyyMMddHHmm.md / .txt 等文件, 只保留固定的 使用说明.md */
    private static void cleanHistoryUserGuides(File keep) {
        File[] files = MAIN_DIRECTORY_FILE.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file == null || !file.isFile() || file.equals(keep)) {
                continue;
            }
            String name = file.getName();
            if (!name.startsWith(USER_GUIDE_FILE_PREFIX)) {
                continue;
            }
            String lower = name.toLowerCase(Locale.US);
            if (!lower.endsWith(".md") && !lower.endsWith(".txt")) {
                continue;
            }
            file.delete();
        }
    }

    /**
     * 读取 APK 内置使用说明。宿主进程(模块代码运行在支付宝进程)里没有模块资源上下文,
     * 因此优先用模块类加载器直接从 APK 中读取 assets/使用说明.md。
     */
    public static InputStream openUserGuideAsset() {
        try {
            InputStream in = FileUtil.class.getClassLoader().getResourceAsStream("assets/" + USER_GUIDE_ASSET_NAME);
            if (in != null) {
                return in;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static File getForestLogFile() {
        File forestLogFile = new File(LOG_DIRECTORY_FILE, Log.getLogFileName("forest"));
        if (forestLogFile.exists() && forestLogFile.isDirectory()) {
            forestLogFile.delete();
        }
        if (!forestLogFile.exists()) {
            try {
                forestLogFile.createNewFile();
            }
            catch (Throwable ignored) {
            }
        }
        return forestLogFile;
    }
    
    public static File getFarmLogFile() {
        File farmLogFile = new File(LOG_DIRECTORY_FILE, Log.getLogFileName("farm"));
        if (farmLogFile.exists() && farmLogFile.isDirectory()) {
            farmLogFile.delete();
        }
        if (!farmLogFile.exists()) {
            try {
                farmLogFile.createNewFile();
            }
            catch (Throwable ignored) {
            }
        }
        return farmLogFile;
    }
    
    public static File getOtherLogFile() {
        File otherLogFile = new File(LOG_DIRECTORY_FILE, Log.getLogFileName("other"));
        if (otherLogFile.exists() && otherLogFile.isDirectory()) {
            otherLogFile.delete();
        }
        if (!otherLogFile.exists()) {
            try {
                otherLogFile.createNewFile();
            }
            catch (Throwable ignored) {
            }
        }
        return otherLogFile;
    }

    public static File getInfoLogFile() {
        File infoLogFile = new File(LOG_DIRECTORY_FILE, Log.getLogFileName("info"));
        if (infoLogFile.exists() && infoLogFile.isDirectory()) {
            infoLogFile.delete();
        }
        if (!infoLogFile.exists()) {
            try {
                infoLogFile.createNewFile();
            }
            catch (Throwable ignored) {
            }
        }
        return infoLogFile;
    }
    
    public static File getErrorLogFile() {
        File errorLogFile = new File(LOG_DIRECTORY_FILE, Log.getLogFileName("error"));
        if (errorLogFile.exists() && errorLogFile.isDirectory()) {
            errorLogFile.delete();
        }
        if (!errorLogFile.exists()) {
            try {
                errorLogFile.createNewFile();
            }
            catch (Throwable ignored) {
            }
        }
        return errorLogFile;
    }
    
    public static void clearLog() {
        File[] files = LOG_DIRECTORY_FILE.listFiles();
        if (files == null) {
            return;
        }
        //保留之前日志天数: 0=按原逻辑删除全部非当天日志; N>0=保留前N天的日志(含runtime及其分页文件)
        int keepDays = 0;
        try {
            Integer configDays = BaseModel.backupLogDays.getValue();
            if (configDays != null && configDays > 0) {
                keepDays = configDays;
            }
        } catch (Throwable t) {
            keepDays = 0;
        }
        SimpleDateFormat sdf = Log.DATE_FORMAT_THREAD_LOCAL.get();
        if (sdf == null) {
            sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
        }
        sdf.setLenient(false);
        String today = sdf.format(new Date());
        long todayMillis;
        try {
            todayMillis = sdf.parse(today).getTime();
        } catch (Throwable t) {
            todayMillis = System.currentTimeMillis();
        }
        for (File file : files) {
            String name = file.getName();
            boolean keep = false;
            //文件名格式: {type}.yyyy-MM-dd.log 或分页文件 {type}.yyyy-MM-dd.{序号}.log
            Long fileDateMillis = parseLogDateMillis(name, sdf);
            if (fileDateMillis != null) {
                long diffDays = Math.round((todayMillis - fileDateMillis) / 86_400_000.0);
                if (diffDays == 0) {
                    //当天日志小于100MB保留, 超过100MB删除后由日志框架重建
                    keep = file.length() < 104_857_600;
                } else if (keepDays > 0) {
                    //仅保留日期距今1~keepDays天的日志, 其余(含无法解析日期的文件)按原逻辑删除
                    keep = diffDays >= 1 && diffDays <= keepDays;
                }
            }
            if (!keep) {
                try {
                    file.delete();
                }
                catch (Exception e) {
                    Log.printStackTrace(e);
                }
            }
        }
    }

    /**
     * 从日志文件名解析日期(文件名格式 {type}.yyyy-MM-dd.log 或 {type}.yyyy-MM-dd.{序号}.log), 无法解析返回null
     */
    private static Long parseLogDateMillis(String name, SimpleDateFormat sdf) {
        if (!name.endsWith(".log")) {
            return null;
        }
        String base = name.substring(0, name.length() - 4);
        int dot = base.lastIndexOf('.');
        if (dot <= 0) {
            return null;
        }
        //去掉分页序号后缀, 如 runtime.2026-11-07.1 -> runtime.2026-11-07
        String page = base.substring(dot + 1);
        if (!page.isEmpty() && page.matches("\\d+")) {
            base = base.substring(0, dot);
            dot = base.lastIndexOf('.');
            if (dot <= 0) {
                return null;
            }
        }
        String dateStr = base.substring(dot + 1);
        if (dateStr.length() != 10) {
            return null;
        }
        try {
            Date date = sdf.parse(dateStr);
            if (date == null || !sdf.format(date).equals(dateStr)) {
                return null;
            }
            return date.getTime();
        } catch (Throwable t) {
            return null;
        }
    }
    
    public static String readFromFile(File f) {
        if (!f.exists()) {
            return "";
        }
        if (!f.canRead()) {
            Toast.show(f.getName() + "没有读取权限！", true);
            return "";
        }
        StringBuilder result = new StringBuilder();
        FileInputStream fis = null;
        InputStreamReader isr = null;
        try {
            // 显式指定 UTF-8 编码，与 write2File 保持一致
            fis = new FileInputStream(f);
            isr = new InputStreamReader(fis, java.nio.charset.StandardCharsets.UTF_8);
            char[] chs = new char[1024];
            int len;
            while ((len = isr.read(chs)) >= 0) {
                result.append(chs, 0, len);
            }
        }
        catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        finally {
            close(isr);
            close(fis);
        }
        return result.toString();
    }
    
    public static boolean write2File(String s, File f) {
        if (f.exists()) {
            if (!f.canWrite()) {
                Toast.show(f.getAbsoluteFile() + "没有写入权限！", true);
                return false;
            }
            if (f.isDirectory()) {
                f.delete();
                f.getParentFile().mkdirs();
            }
        }
        else {
            f.getParentFile().mkdirs();
        }
        // 原子写入：先写同目录临时文件再替换原文件，防止写入中途进程被杀/存储抖动把原文件截断成损坏JSON。
        // 临时文件名 = 原名.tmp.<PID>_<时间戳>_<进程内自增计数>，确保：
        //   - 不同进程：PID 不同
        //   - 同进程不同时刻：时间戳 + 自增计数保证唯一
        //   - 同进程同一毫秒并发：自增计数保证唯一
        String uniqueId = android.os.Process.myPid() + "_" + System.currentTimeMillis() + "_" + TMP_FILE_COUNTER.getAndIncrement();
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp." + uniqueId);
        boolean success = false;
        FileOutputStream fos = null;
        OutputStreamWriter osw = null;
        try {
            // 显式指定 UTF-8 编码，避免系统默认编码非 UTF-8 时 JSON 解析失败
            fos = new FileOutputStream(tmp);
            osw = new OutputStreamWriter(fos, java.nio.charset.StandardCharsets.UTF_8);
            osw.write(s);
            osw.flush();
            // fsync 确保数据真正落盘，防止系统缓存中进程被杀导致文件为空/半截
            fos.getFD().sync();
            success = true;
        }
        catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        close(osw);
        close(fos);
        if (success) {
            success = replaceFileAtomic(tmp, f);
            if (!success) {
                Log.error(TAG + "#原子写入替换失败: " + f.getPath());
            }
            // 无论替换成功与否，清理临时文件（失败时保留原文件不动）
            try {
                if (tmp.exists()) {
                    tmp.delete();
                }
            } catch (Throwable ignored) {
            }
        } else {
            try {
                if (tmp.exists()) {
                    tmp.delete();
                }
            } catch (Throwable ignored) {
            }
        }
        return success;
    }

    /**
     * 用临时文件原子替换目标文件：
     * - API 26+ 优先使用 Files.move(REPLACE_EXISTING, ATOMIC_MOVE)，不删除目标文件、无空窗期；
     * - 低版本先尝试 renameTo（多数本地文件系统可原子覆盖），失败则用 FileChannel 覆盖写入，
     *   整个过程不预先删除目标文件，避免进程被杀导致目标文件永久丢失。
     */
    private static boolean replaceFileAtomic(File tmp, File target) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                Files.move(tmp.toPath(), target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
                return true;
            } catch (Throwable t) {
                // ATOMIC_MOVE 不支持时退回普通 REPLACE_EXISTING
                try {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    return true;
                } catch (Throwable t2) {
                    Log.printStackTrace(TAG, t2);
                }
            }
        }
        // 低版本 / Files.move 不可用：先尝试 renameTo（部分文件系统可覆盖）
        if (tmp.renameTo(target)) {
            return true;
        }
        // renameTo 失败：用 FileChannel 覆盖写入目标文件（不删除目标，避免空窗期）
        // 加排他文件锁，防止多进程并发覆盖同一目标产生交错写入损坏 JSON
        FileInputStream in = null;
        FileOutputStream out = null;
        FileLock lock = null;
        try {
            in = new FileInputStream(tmp);
            out = new FileOutputStream(target, false);
            FileChannel inChannel = in.getChannel();
            FileChannel outChannel = out.getChannel();
            // 对目标文件加排他锁（非阻塞，拿不到锁说明有其他进程正在写，直接放弃本次覆盖）
            lock = outChannel.tryLock();
            if (lock == null) {
                Log.error(TAG + "#FileChannel覆盖失败：目标文件被其他进程锁定: " + target.getPath());
                return false;
            }
            long position = 0;
            long count = inChannel.size();
            while (count > 0) {
                long transferred = inChannel.transferTo(position, count, outChannel);
                if (transferred <= 0) {
                    break;
                }
                position += transferred;
                count -= transferred;
            }
            out.getFD().sync();
            return position == inChannel.size();
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            return false;
        } finally {
            if (lock != null) {
                try { lock.release(); } catch (Throwable ignored) {}
            }
            close(in);
            close(out);
        }
    }
    
    public static boolean append2File(String s, File f) {
        if (f.exists() && !f.canWrite()) {
            Toast.show(f.getAbsoluteFile() + "没有写入权限！", true);
            return false;
        }
        boolean success = false;
        FileWriter fw = null;
        try {
            fw = new FileWriter(f, true);
            fw.append(s);
            fw.flush();
            success = true;
        }
        catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        close(fw);
        return success;
    }
    
    public static boolean copyTo(File source, File dest) {
        FileChannel inputChannel = null;
        FileChannel outputChannel = null;
        try {
            inputChannel = new FileInputStream(source).getChannel();
            outputChannel = new FileOutputStream(createFile(dest)).getChannel();
            outputChannel.transferFrom(inputChannel, 0, inputChannel.size());
            return true;
        }
        catch (IOException e) {
            Log.printStackTrace(e);
        }
        finally {
            try {
                if (inputChannel != null) {
                    inputChannel.close();
                }
            }
            catch (IOException e) {
                Log.printStackTrace(e);
            }
            try {
                if (outputChannel != null) {
                    outputChannel.close();
                }
            }
            catch (IOException e) {
                Log.printStackTrace(e);
            }
        }
        return false;
    }
    
    public static boolean streamTo(InputStream source, OutputStream dest) {
        try {
            byte[] b = new byte[1024];
            int length;
            while ((length = source.read(b)) > 0) {
                dest.write(b, 0, length);
                dest.flush();
            }
            return true;
        }
        catch (IOException e) {
            Log.printStackTrace(e);
        }
        finally {
            try {
                if (source != null) {
                    source.close();
                }
            }
            catch (IOException e) {
                Log.printStackTrace(e);
            }
            try {
                if (dest != null) {
                    dest.close();
                }
            }
            catch (IOException e) {
                Log.printStackTrace(e);
            }
        }
        return false;
    }
    
    public static void close(Closeable c) {
        try {
            if (c != null) {
                c.close();
            }
        }
        catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }
    
    public static File createFile(File file) {
        if (file.exists() && file.isDirectory()) {
            if (!file.delete()) {
                return null;
            }
        }
        if (!file.exists()) {
            try {
                File parentFile = file.getParentFile();
                if (parentFile != null) {
                    boolean ignore = parentFile.mkdirs();
                }
                if (!file.createNewFile()) {
                    return null;
                }
            }
            catch (Exception e) {
                Log.printStackTrace(e);
                return null;
            }
        }
        return file;
    }
    
    public static File createDirectory(File file) {
        if (file.exists() && file.isFile()) {
            if (!file.delete()) {
                return null;
            }
        }
        if (!file.exists()) {
            try {
                if (!file.mkdirs()) {
                    return null;
                }
            }
            catch (Exception e) {
                Log.printStackTrace(e);
                return null;
            }
        }
        return file;
    }
    
    public static Boolean clearFile(File file) {
        if (file.exists()) {
            FileWriter fileWriter = null;
            try {
                fileWriter = new FileWriter(file);
                fileWriter.write("");
                fileWriter.flush();
                return true;
            }
            catch (IOException e) {
                Log.printStackTrace(e);
            }
            finally {
                try {
                    if (fileWriter != null) {
                        fileWriter.close();
                    }
                }
                catch (IOException e) {
                    Log.printStackTrace(e);
                }
            }
        }
        return false;
    }
    
    public static Boolean deleteFile(File file) {
        if (!file.exists()) {
            return false;
        }
        if (file.isFile()) {
            return file.delete();
        }
        File[] files = file.listFiles();
        if (files == null) {
            return file.delete();
        }
        for (File innerFile : files) {
            deleteFile(innerFile);
        }
        return file.delete();
    }

    /**
     * 读取输入流的全部字节到内存（用于导入配置前的校验）
     */
    public static byte[] readAllBytes(InputStream in) {
        if (in == null) {
            return null;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int len;
        try {
            while ((len = in.read(buffer)) != -1) {
                out.write(buffer, 0, len);
            }
            return out.toByteArray();
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            return null;
        } finally {
            close(in);
        }
    }
}
