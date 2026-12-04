package io.github.Dragon813.sesame.ui.home;

import android.app.DatePickerDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.widget.DatePicker;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import io.github.Dragon813.sesame.R;
import io.github.Dragon813.sesame.util.AccountDailyStatistics;
import io.github.Dragon813.sesame.util.ClassUtil;
import io.github.Dragon813.sesame.util.FileUtil;
import java.io.File;
import java.io.FileFilter;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONObject;

/* JADX INFO: loaded from: classes.dex */
public final class HomeAccountPanel extends FrameLayout {
    private final Map<String, HomeAccountFiles> accounts;
    private HomeAccountChart chart;
    private boolean followLatest;
    private long from;
    private final HomeLabels labels;
    private final NumberFormat numbers;
    private long pageStart;
    private final Paint paint;
    private int period;
    private final Runnable reload;
    private float scale;
    private String selectedAccount;
    private long selectedDate;
    private final String syncType;
    private final Paint textMetrics;
    private long through;
    private boolean unknownDeduction;
    private static final int[] FILTERS = {R.id.home_range_week, R.id.home_range_month, R.id.home_range_custom};
    private static final int[] VALUES = {R.id.home_fertilizer_earned, R.id.home_fertilizer_used, R.id.home_points_earned, R.id.home_points_balance};
    private static final int[] VALUE_LABELS = {R.string.home_fertilizer_earned, R.string.home_fertilizer_used, R.string.home_points_earned};
    private static final int[] VALUE_COLORS = {-16738768, -959739, -16745232};

    public HomeAccountPanel(Context context, AttributeSet attributeSet) {
        super(context, attributeSet);
        this.accounts = new LinkedHashMap();
        this.reload = new Runnable() { // from class: io.github.Dragon813.sesame.ui.home.HomeAccountPanel$$ExternalSyntheticLambda6
            @Override // java.lang.Runnable
            public final void run() {
                loadAccounts();
            }
        };
        this.paint = new Paint(1);
        this.textMetrics = new Paint();
        this.numbers = NumberFormat.getIntegerInstance();
        this.followLatest = true;
        this.labels = new HomeLabels(context);
        this.syncType = HomeAccountFiles.syncType(getClass().getClassLoader());
        setWillNotDraw(false);
    }

    @Override // android.view.View
    protected void onFinishInflate() {
        super.onFinishInflate();
        HomeAccountChart homeAccountChart = (HomeAccountChart) findViewById(R.id.home_account_chart);
        this.chart = homeAccountChart;
        homeAccountChart.setDayClick(this::selectDate);
        findViewById(R.id.home_orchard_account).setOnClickListener(new View.OnClickListener() { // from class: io.github.Dragon813.sesame.ui.home.HomeAccountPanel$$ExternalSyntheticLambda9
            @Override // android.view.View.OnClickListener
            public final void onClick(View view) {
                m147x115b011d(view);
            }
        });
        findViewById(R.id.home_orchard_date).setOnClickListener(new View.OnClickListener() { // from class: io.github.Dragon813.sesame.ui.home.HomeAccountPanel$$ExternalSyntheticLambda10
            @Override // android.view.View.OnClickListener
            public final void onClick(View view) {
                m148x129153fc(view);
            }
        });
        findViewById(R.id.home_chart_next).setOnClickListener(new View.OnClickListener() { // from class: io.github.Dragon813.sesame.ui.home.HomeAccountPanel$$ExternalSyntheticLambda11
            @Override // android.view.View.OnClickListener
            public final void onClick(View view) {
                m149x13c7a6db(view);
            }
        });
        findViewById(R.id.home_range_week).setOnClickListener(new View.OnClickListener() { // from class: io.github.Dragon813.sesame.ui.home.HomeAccountPanel$$ExternalSyntheticLambda12
            @Override // android.view.View.OnClickListener
            public final void onClick(View view) {
                m150x14fdf9ba(view);
            }
        });
        findViewById(R.id.home_range_month).setOnClickListener(new View.OnClickListener() { // from class: io.github.Dragon813.sesame.ui.home.HomeAccountPanel$$ExternalSyntheticLambda13
            @Override // android.view.View.OnClickListener
            public final void onClick(View view) {
                m151x16344c99(view);
            }
        });
        findViewById(R.id.home_range_custom).setOnClickListener(new View.OnClickListener() { // from class: io.github.Dragon813.sesame.ui.home.HomeAccountPanel$$ExternalSyntheticLambda1
            @Override // android.view.View.OnClickListener
            public final void onClick(View view) {
                m152x176a9f78(view);
            }
        });
        findViewById(R.id.home_fertilizer_used).setOnClickListener(new View.OnClickListener() { // from class: io.github.Dragon813.sesame.ui.home.HomeAccountPanel$$ExternalSyntheticLambda2
            @Override // android.view.View.OnClickListener
            public final void onClick(View view) {
                m153x18a0f257(view);
            }
        });
        setPreset(0);
    }

    /* JADX INFO: renamed from: lambda$onFinishInflate$0$io-github-lazyimmortal-sesame-ui-home-HomeAccountPanel, reason: not valid java name */
    /* synthetic */ void m147x115b011d(View view) {
        selectAccount();
    }

    /* JADX INFO: renamed from: lambda$onFinishInflate$1$io-github-lazyimmortal-sesame-ui-home-HomeAccountPanel, reason: not valid java name */
    /* synthetic */ void m148x129153fc(View view) {
        chooseDay();
    }

    /* JADX INFO: renamed from: lambda$onFinishInflate$2$io-github-lazyimmortal-sesame-ui-home-HomeAccountPanel, reason: not valid java name */
    /* synthetic */ void m149x13c7a6db(View view) {
        nextPage();
    }

    /* JADX INFO: renamed from: lambda$onFinishInflate$3$io-github-lazyimmortal-sesame-ui-home-HomeAccountPanel, reason: not valid java name */
    /* synthetic */ void m150x14fdf9ba(View view) {
        setPreset(0);
    }

    /* JADX INFO: renamed from: lambda$onFinishInflate$4$io-github-lazyimmortal-sesame-ui-home-HomeAccountPanel, reason: not valid java name */
    /* synthetic */ void m151x16344c99(View view) {
        setPreset(1);
    }

    /* JADX INFO: renamed from: lambda$onFinishInflate$5$io-github-lazyimmortal-sesame-ui-home-HomeAccountPanel, reason: not valid java name */
    /* synthetic */ void m152x176a9f78(View view) {
        chooseRange();
    }

    /* JADX INFO: renamed from: lambda$onFinishInflate$6$io-github-lazyimmortal-sesame-ui-home-HomeAccountPanel, reason: not valid java name */
    /* synthetic */ void m153x18a0f257(View view) {
        if (this.unknownDeduction) {
            toast(R.string.home_orchard_unknown_deduction);
        }
    }

    @Override // android.view.ViewGroup, android.view.View
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        refresh();
    }

    @Override // android.view.ViewGroup, android.view.View
    protected void onDetachedFromWindow() {
        removeCallbacks(this.reload);
        super.onDetachedFromWindow();
    }

    void refresh() {
        removeCallbacks(this.reload);
        post(this.reload);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void loadAccounts() {
        String str;
        this.accounts.clear();
        File[] fileArrListFiles = FileUtil.CONFIG_DIRECTORY_FILE.listFiles(new FileFilter() { // from class: io.github.Dragon813.sesame.ui.home.HomeAccountPanel$$ExternalSyntheticLambda5
            @Override // java.io.FileFilter
            public final boolean accept(File file) {
                return file.isDirectory();
            }
        });
        String str2 = null;
        if (fileArrListFiles != null) {
            long j = -1;
            for (File file : fileArrListFiles) {
                String name = file.getName();
                HomeAccountFiles homeAccountFiles = new HomeAccountFiles(file);
                if (homeAccountFiles.orchard.has("days") || homeAccountFiles.member.has("days") || homeAccountFiles.member.has("pointBalance") || homeAccountFiles.accountLabel != null) {
                    this.accounts.put(name, homeAccountFiles);
                    long jMax = Math.max(homeAccountFiles.orchard.optLong("updatedAt"), Math.max(homeAccountFiles.member.optLong("updatedAt"), homeAccountFiles.member.optLong("pointBalanceUpdatedAt")));
                    if (jMax > j) {
                        str2 = name;
                        j = jMax;
                    }
                }
            }
        }
        if (this.followLatest || (str = this.selectedAccount) == null || !this.accounts.containsKey(str)) {
            this.selectedAccount = str2;
        }
        if (this.period != 2 && this.through != HomeAccountFiles.today()) {
            setPreset(this.period);
        } else {
            show();
        }
    }

    private void selectAccount() {
        final ArrayList arrayList = new ArrayList();
        ArrayList arrayList2 = new ArrayList();
        for (Map.Entry<String, HomeAccountFiles> entry : this.accounts.entrySet()) {
            String key = entry.getKey();
            String str = entry.getValue().accountLabel;
            arrayList.add(key);
            if (str != null) {
                key = str;
            }
            arrayList2.add(key);
        }
        if (this.syncType != null) {
            arrayList2.add(getContext().getString(R.string.home_orchard_sync));
        }
        if (arrayList2.isEmpty()) {
            toast(R.string.home_orchard_no_account);
        } else {
            new AlertDialog.Builder(getContext()).setTitle(R.string.home_orchard_account_placeholder).setItems((CharSequence[]) arrayList2.toArray(new String[0]), new DialogInterface.OnClickListener() { // from class: io.github.Dragon813.sesame.ui.home.HomeAccountPanel$$ExternalSyntheticLambda4
                @Override // android.content.DialogInterface.OnClickListener
                public final void onClick(DialogInterface dialogInterface, int i) {
                    m154x2eaee8ba(arrayList, dialogInterface, i);
                }
            }).show();
        }
    }

    /* JADX INFO: renamed from: lambda$selectAccount$7$io-github-lazyimmortal-sesame-ui-home-HomeAccountPanel, reason: not valid java name */
    /* synthetic */ void m154x2eaee8ba(List list, DialogInterface dialogInterface, int i) {
        if (i == list.size()) {
            sync();
            return;
        }
        this.followLatest = false;
        this.selectedAccount = (String) list.get(i);
        show();
    }

    private void sync() {
        this.followLatest = true;
        int i = this.period;
        if (i != 2) {
            setPreset(i);
        }
        getContext().sendBroadcast(new Intent("com.eg.android.AlipayGphone.sesame.rpctest").setPackage(ClassUtil.PACKAGE_NAME).putExtra("type", this.syncType).putExtra("method", AccountDailyStatistics.SYNC_METHOD));
        toast(R.string.home_orchard_sync_requested);
    }

    private void toast(int i) {
        Toast.makeText(getContext(), i, 0).show();
    }

    private void setPreset(int i) {
        this.period = i;
        long j = HomeAccountFiles.today();
        this.through = j;
        this.from = HomeAccountFiles.shift(j, i == 1 ? -29 : -6);
        showLatest();
    }

    private void showLatest() {
        this.pageStart = Math.max(this.from, HomeAccountFiles.shift(this.through, -6));
        this.selectedDate = this.through;
        show();
    }

    private void chooseRange() {
        final long j = HomeAccountFiles.today();
        pick(this.from, 0L, j, R.string.home_range_start, new HomeAccountChart.OnDayClick() { // from class: io.github.Dragon813.sesame.ui.home.HomeAccountPanel$$ExternalSyntheticLambda7
            @Override // io.github.Dragon813.sesame.ui.home.HomeAccountChart.OnDayClick
            public final void select(long j2) {
                m146xbba6f783(j, j2);
            }
        });
    }

    /* JADX INFO: renamed from: lambda$chooseRange$9$io-github-lazyimmortal-sesame-ui-home-HomeAccountPanel, reason: not valid java name */
    /* synthetic */ void m146xbba6f783(long j, final long j2) {
        pick(Math.max(j2, this.through), j2, j, R.string.home_range_end, new HomeAccountChart.OnDayClick() { // from class: io.github.Dragon813.sesame.ui.home.HomeAccountPanel$$ExternalSyntheticLambda8
            @Override // io.github.Dragon813.sesame.ui.home.HomeAccountChart.OnDayClick
            public final void select(long j3) {
                m145xba70a4a4(j2, j3);
            }
        });
    }

    /* JADX INFO: renamed from: lambda$chooseRange$8$io-github-lazyimmortal-sesame-ui-home-HomeAccountPanel, reason: not valid java name */
    /* synthetic */ void m145xba70a4a4(long j, long j2) {
        this.period = 2;
        this.from = j;
        this.through = j2;
        showLatest();
    }

    private void chooseDay() {
        pick(this.selectedDate, this.from, this.through, R.string.home_orchard_date_title, this::selectDate);
    }

    private void nextPage() {
        long jShift = HomeAccountFiles.shift(this.pageStart, 7);
        long jShift2 = HomeAccountFiles.shift(this.from, 7);
        long j = this.through;
        if (jShift2 > j) {
            chooseDay();
            return;
        }
        if (jShift > j) {
            jShift = this.from;
        }
        this.pageStart = jShift;
        this.selectedDate = Math.min(j, HomeAccountFiles.shift(jShift, 6));
        show();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void selectDate(long j) {
        this.selectedDate = j;
        long j2 = this.pageStart;
        if (j < j2 || j >= HomeAccountFiles.shift(j2, 7)) {
            this.pageStart = Math.min(j, Math.max(this.from, HomeAccountFiles.shift(this.through, -6)));
        }
        show();
    }

    private void pick(final long j, long j2, long j3, int i, final HomeAccountChart.OnDayClick onDayClick) {
        Calendar calendar = HomeAccountFiles.calendar(j);
        DatePickerDialog datePickerDialog = new DatePickerDialog(getContext(), new DatePickerDialog.OnDateSetListener() { // from class: io.github.Dragon813.sesame.ui.home.HomeAccountPanel$$ExternalSyntheticLambda3
            @Override // android.app.DatePickerDialog.OnDateSetListener
            public final void onDateSet(DatePicker datePicker, int i2, int i3, int i4) {
                HomeAccountPanel.lambda$pick$10(j, onDayClick, datePicker, i2, i3, i4);
            }
        }, calendar.get(1), calendar.get(2), calendar.get(5));
        if (j2 != 0) {
            datePickerDialog.getDatePicker().setMinDate(pickerBoundary(j2));
        }
        datePickerDialog.getDatePicker().setMaxDate(pickerBoundary(j3));
        datePickerDialog.setTitle(i);
        datePickerDialog.show();
    }

    static /* synthetic */ void lambda$pick$10(long j, HomeAccountChart.OnDayClick onDayClick, DatePicker datePicker, int i, int i2, int i3) {
        Calendar calendar = HomeAccountFiles.calendar(j);
        calendar.set(i, i2, i3);
        onDayClick.select(HomeAccountFiles.midnight(calendar));
    }

    private static long pickerBoundary(long j) {
        Calendar calendar = HomeAccountFiles.calendar(j);
        Calendar calendar2 = Calendar.getInstance();
        calendar2.clear();
        calendar2.set(calendar.get(1), calendar.get(2), calendar.get(5));
        return calendar2.getTimeInMillis();
    }

    private void show() {
        String str = this.selectedAccount;
        HomeAccountFiles homeAccountFiles = str == null ? null : this.accounts.get(str);
        TextView textView = (TextView) findViewById(R.id.home_orchard_account);
        String str2 = this.selectedAccount;
        textView.setText(str2 == null ? getContext().getString(R.string.home_orchard_account_placeholder) : mask(str2));
        ((TextView) findViewById(R.id.home_orchard_date)).setText(getContext().getString(R.string.home_date_span, HomeAccountFiles.dateText(this.from), HomeAccountFiles.dateText(this.through)));
        int i = 0;
        while (true) {
            int[] iArr = FILTERS;
            if (i >= iArr.length) {
                break;
            }
            TextView textView2 = (TextView) findViewById(iArr[i]);
            textView2.setSelected(i == this.period);
            textView2.setTextColor(i == this.period ? -1 : -15719092);
            i++;
        }
        this.chart.show(homeAccountFiles == null ? null : homeAccountFiles.orchard, this.pageStart, this.through, this.selectedDate);
        JSONObject jSONObjectDay = homeAccountFiles == null ? null : HomeAccountFiles.day(homeAccountFiles.orchard, this.selectedDate);
        JSONObject jSONObjectDay2 = homeAccountFiles == null ? null : HomeAccountFiles.day(homeAccountFiles.member, this.selectedDate);
        this.unknownDeduction = jSONObjectDay != null && jSONObjectDay.optBoolean("unknownDeduction");
        setValue(0, jSONObjectDay, "received");
        setValue(1, jSONObjectDay, "spread");
        setValue(2, jSONObjectDay2, "earned");
        setBalance(homeAccountFiles != null ? homeAccountFiles.member : null);
        invalidate();
    }

    private void setValue(int i, JSONObject jSONObject, String str) {
        TextView textView = (TextView) findViewById(VALUES[i]);
        String str2 = jSONObject == null ? "—" : this.numbers.format(jSONObject.optLong(str));
        String str3 = getContext().getString(VALUE_LABELS[i]) + " " + str2 + " " + HomeAccountFiles.dateText(this.selectedDate);
        if (i == 1 && this.unknownDeduction) {
            str3 = str3 + " " + getContext().getString(R.string.home_orchard_unknown_deduction);
        }
        textView.setText(str2);
        textView.setTextColor(VALUE_COLORS[i]);
        textView.setContentDescription(str3);
    }

    private void setBalance(JSONObject jSONObject) {
        TextView textView = (TextView) findViewById(R.id.home_points_balance);
        long jOptLong = jSONObject != null ? jSONObject.optLong("pointBalance", -1L) : -1L;
        String str = jOptLong < 0 ? "—" : this.numbers.format(jOptLong);
        textView.setText(str);
        textView.setTextColor(-10208016);
        String str2 = getContext().getString(R.string.home_points_balance) + " " + str;
        long jOptLong2 = jSONObject == null ? 0L : jSONObject.optLong("pointBalanceUpdatedAt");
        if (jOptLong >= 0 && jOptLong2 > 0) {
            str2 = str2 + " " + getContext().getString(R.string.home_points_balance_as_of, HomeAccountFiles.format(jOptLong2, "yyyy-MM-dd HH:mm", Locale.ROOT));
        }
        textView.setContentDescription(str2);
    }

    private static String mask(String str) {
        return "…" + str.substring(Math.max(0, str.length() - 4));
    }

    @Override // android.widget.FrameLayout, android.view.View
    protected void onMeasure(int i, int i2) {
        super.onMeasure(i, i2);
        this.scale = getMeasuredWidth() / 806.0f;
        textMeasure(R.id.home_orchard_account, 135, 48, 24.0f);
        textMeasure(R.id.home_orchard_date, 242, 43, 20.0f);
        int i3 = 0;
        for (int i4 : FILTERS) {
            textMeasure(i4, 123, 41, 18.0f);
        }
        measure(R.id.home_account_chart, 765, 285);
        measure(R.id.home_chart_next, 32, 72);
        while (true) {
            int[] iArr = VALUES;
            if (i3 >= iArr.length) {
                return;
            }
            textMeasure(iArr[i3], i3 == 2 ? 88 : 171, 47, 33.0f);
            i3++;
        }
    }

    private void textMeasure(int i, int i2, int i3, float f) {
        TextView textView = (TextView) findViewById(i);
        float fFontScale = f * this.scale * HomeDashboardLayout.fontScale(getContext());
        this.textMetrics.set(textView.getPaint());
        this.textMetrics.setTextSize(fFontScale);
        float fMeasureText = this.textMetrics.measureText(textView.getText().toString());
        float f2 = this.scale;
        float f3 = (i2 * f2) - (f2 * 6.0f);
        if (fMeasureText > f3) {
            fFontScale = (fFontScale * f3) / fMeasureText;
        }
        textView.setTextSize(0, fFontScale);
        measure(i, i2, i3);
    }

    private void measure(int i, int i2, int i3) {
        findViewById(i).measure(View.MeasureSpec.makeMeasureSpec(Math.round(i2 * this.scale), 1073741824), View.MeasureSpec.makeMeasureSpec(Math.round(i3 * this.scale), 1073741824));
    }

    @Override // android.widget.FrameLayout, android.view.ViewGroup, android.view.View
    protected void onLayout(boolean z, int i, int i2, int i3, int i4) {
        place(R.id.home_orchard_account, 26, 83);
        int i5 = 0;
        while (true) {
            int[] iArr = FILTERS;
            if (i5 < iArr.length) {
                place(iArr[i5], (i5 * 123) + 405, 60);
                i5++;
            } else {
                place(R.id.home_orchard_date, 507, 103);
                place(R.id.home_account_chart, 20, 153);
                place(R.id.home_chart_next, 752, 260);
                int[] iArr2 = VALUES;
                place(iArr2[0], 36, 505);
                place(iArr2[1], 226, 505);
                place(iArr2[2], 500, 505);
                place(iArr2[3], 610, 505);
                return;
            }
        }
    }

    private void place(int i, int i2, int i3) {
        View viewFindViewById = findViewById(i);
        int iRound = Math.round(i2 * this.scale);
        int iRound2 = Math.round(i3 * this.scale);
        viewFindViewById.layout(iRound, iRound2, viewFindViewById.getMeasuredWidth() + iRound, viewFindViewById.getMeasuredHeight() + iRound2);
    }

    @Override // android.view.View
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.save();
        float f = this.scale;
        canvas.scale(f, f);
        this.labels.left(canvas, getContext().getString(R.string.home_account_statistics_title), 92.0f, 56.0f, 34.0f, -15719092, true, 275.0f);
        pill(canvas, 27.0f, 84.0f, 191.0f, 132.0f, 24.0f, -1662322433);
        pill(canvas, 404.0f, 59.0f, 777.0f, 102.0f, 22.0f, -1176045825);
        float f2 = (this.period * 123) + 407;
        this.paint.setColor(-1);
        this.paint.setShader(new LinearGradient(0.0f, 62.0f, 0.0f, 98.0f, -11021449, -16737210, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(new RectF(f2, 62.0f, 119.0f + f2, 98.0f), 19.0f, 19.0f, this.paint);
        this.paint.setShader(null);
        triangle(canvas, 160.0f, 108.0f);
        triangle(canvas, 763.0f, 126.0f);
        pill(canvas, 755.0f, 261.0f, 782.0f, 331.0f, 14.0f, -2048394497);
        this.paint.setColor(-12758160);
        this.paint.setStrokeWidth(2.5f);
        canvas.drawLine(766.0f, 289.0f, 772.0f, 295.0f, this.paint);
        canvas.drawLine(772.0f, 295.0f, 766.0f, 301.0f, this.paint);
        int[] iArr = {95, 285, 471, 667};
        int[] iArr2 = {R.string.home_fertilizer_earned, R.string.home_fertilizer_used, R.string.home_member_point_title, R.string.home_points_balance};
        for (int i = 0; i < 4; i++) {
            String string = getContext().getString(iArr2[i]);
            if (i == 1 && this.unknownDeduction) {
                string = string + "*";
            }
            this.labels.left(canvas, string, iArr[i], 498.0f, 20.0f, -15719092, false, 107.0f);
        }
        this.labels.left(canvas, getContext().getString(R.string.home_points_earned_short), 449.0f, 534.0f, 18.0f, -15719092, false, 50.0f);
        canvas.restore();
    }

    private void pill(Canvas canvas, float f, float f2, float f3, float f4, float f5, int i) {
        this.paint.setColor(i);
        this.paint.setStyle(Paint.Style.FILL);
        RectF rectF = new RectF(f, f2, f3, f4);
        canvas.drawRoundRect(rectF, f5, f5, this.paint);
        this.paint.setColor(-839582465);
        this.paint.setStyle(Paint.Style.STROKE);
        this.paint.setStrokeWidth(1.6f);
        canvas.drawRoundRect(rectF, f5, f5, this.paint);
        this.paint.setStyle(Paint.Style.FILL);
    }

    private void triangle(Canvas canvas, float f, float f2) {
        this.paint.setColor(-15719092);
        Path path = new Path();
        float f3 = f2 - 5.0f;
        path.moveTo(f - 6.0f, f3);
        path.lineTo(6.0f + f, f3);
        path.lineTo(f, f2 + 4.0f);
        path.close();
        canvas.drawPath(path, this.paint);
    }
}
