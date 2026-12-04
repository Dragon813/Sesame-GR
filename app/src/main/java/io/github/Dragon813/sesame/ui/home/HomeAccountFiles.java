package io.github.Dragon813.sesame.ui.home;

import io.github.Dragon813.sesame.entity.UserEntity;
import io.github.Dragon813.sesame.util.AccountDailyStatistics;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.JsonUtil;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONException;
import org.json.JSONObject;

/* JADX INFO: loaded from: classes.dex */
final class HomeAccountFiles {
    private static final String CURRENT_PROVIDER = "io.github.Dragon813.sesame.util.AccountDailyStatistics";
    private static final String MEMBER_FILE = "member_point_daily_statistics.json";
    private static final String ORCHARD_FILE = "orchard_daily_statistics.json";
    private static final String ORCHARD_PROVIDER = "io.github.Dragon813.sesame.util.OrchardDailyStatistics";
    private static final TimeZone ZONE = TimeZone.getTimeZone("Asia/Shanghai");
    final String accountLabel;
    final JSONObject member;
    final JSONObject orchard;

    HomeAccountFiles(File file) {
        this.orchard = read(new File(file, ORCHARD_FILE));
        this.member = read(new File(file, MEMBER_FILE));
        this.accountLabel = readAccountLabel(file);
    }

    private static String readAccountLabel(File file) {
        File file2 = new File(file, "self.json");
        if (!file2.isFile()) {
            return null;
        }
        try {
            UserEntity.UserDto userDto = (UserEntity.UserDto) JsonUtil.parseObject(FileUtil.readFromFile(file2), UserEntity.UserDto.class);
            if (userDto != null && file.getName().equals(userDto.getUserId())) {
                UserEntity entity = userDto.toEntity();
                return entity.getShowName() + ": " + entity.getAccount();
            }
        } catch (RuntimeException unused) {
        }
        return null;
    }

    private static JSONObject read(File file) {
        if (file.isFile()) {
            try {
                return new JSONObject(FileUtil.readFromFile(file));
            } catch (JSONException unused) {
            }
        }
        return new JSONObject();
    }

    static JSONObject day(JSONObject jSONObject, long j) {
        JSONObject jSONObjectOptJSONObject = jSONObject.optJSONObject("days");
        if (jSONObjectOptJSONObject == null) {
            return null;
        }
        return jSONObjectOptJSONObject.optJSONObject(dateText(j));
    }

    static String syncType(ClassLoader classLoader) {
        if (hasProvider(classLoader, CURRENT_PROVIDER)) {
            return AccountDailyStatistics.SYNC_TYPE;
        }
        if (hasProvider(classLoader, ORCHARD_PROVIDER)) {
            return "orchardStatistics";
        }
        return null;
    }

    private static boolean hasProvider(ClassLoader classLoader, String str) {
        try {
            Class.forName(str, false, classLoader);
            return true;
        } catch (ClassNotFoundException | LinkageError unused) {
            return false;
        }
    }

    static Calendar calendar(long j) {
        Calendar calendar = Calendar.getInstance(ZONE);
        calendar.setTimeInMillis(j);
        return calendar;
    }

    static long midnight(Calendar calendar) {
        calendar.set(11, 0);
        calendar.set(12, 0);
        calendar.set(13, 0);
        calendar.set(14, 0);
        return calendar.getTimeInMillis();
    }

    static long today() {
        return midnight(calendar(System.currentTimeMillis()));
    }

    static long shift(long j, int i) {
        Calendar calendar = calendar(j);
        calendar.add(5, i);
        return calendar.getTimeInMillis();
    }

    static String dateText(long j) {
        return format(j, "yyyy-MM-dd", Locale.ROOT);
    }

    static String format(long j, String str, Locale locale) {
        SimpleDateFormat simpleDateFormat = new SimpleDateFormat(str, locale);
        simpleDateFormat.setTimeZone(ZONE);
        return simpleDateFormat.format(new Date(j));
    }
}
