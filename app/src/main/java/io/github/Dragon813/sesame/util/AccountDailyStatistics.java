package io.github.Dragon813.sesame.util;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONException;
import org.json.JSONObject;

/* JADX INFO: loaded from: classes.dex */
public enum AccountDailyStatistics {
    ORCHARD("orchard_daily_statistics.json"),
    MEMBER_POINTS("member_point_daily_statistics.json");

    public static final String SYNC_METHOD = "syncCurrentAccount";
    public static final String SYNC_TYPE = "accountDailyStatistics";
    public static final TimeZone TIME_ZONE = TimeZone.getTimeZone("Asia/Shanghai");
    private final String fileName;

    AccountDailyStatistics(String str) {
        this.fileName = str;
    }

    public static String date(long j) {
        SimpleDateFormat simpleDateFormat = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        simpleDateFormat.setTimeZone(TIME_ZONE);
        return simpleDateFormat.format(new Date(j));
    }

    public JSONObject load(String str) {
        File file = file(str);
        if (file.isFile()) {
            try {
                return new JSONObject(FileUtil.readFromFile(file));
            } catch (JSONException unused) {
                Log.i("AccountDailyStatistics", "读取账号日统计失败");
            }
        }
        return new JSONObject();
    }

    public boolean save(String str, JSONObject jSONObject) {
        return FileUtil.write2File(jSONObject.toString(), file(str));
    }

    private File file(String str) {
        return new File(new File(FileUtil.CONFIG_DIRECTORY_FILE, str), this.fileName);
    }
}
