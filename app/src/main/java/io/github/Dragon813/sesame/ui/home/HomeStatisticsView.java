package io.github.Dragon813.sesame.ui.home;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import androidx.appcompat.widget.AppCompatTextView;
import io.github.Dragon813.sesame.R;
import io.github.Dragon813.sesame.util.Statistics;

/* JADX INFO: loaded from: classes.dex */
public final class HomeStatisticsView extends AppCompatTextView {
    private static final Statistics.DataType[] AMOUNTS = {Statistics.DataType.COLLECTED, Statistics.DataType.HELPED, Statistics.DataType.WATERED};
    private static final int[] AMOUNT_NAMES = {R.string.home_collected, R.string.home_helped, R.string.home_watered};
    private static final int[] COLORS = {-16738768, -959739, -16745232};
    private static final Statistics.TimeType[] PERIODS = {Statistics.TimeType.DAY, Statistics.TimeType.MONTH, Statistics.TimeType.YEAR};
    private static final int[] PERIOD_NAMES = {R.string.home_day_short, R.string.home_month_short, R.string.home_year_short};
    private final HomeLabels labels;

    public HomeStatisticsView(Context context, AttributeSet attributeSet) {
        super(context, attributeSet);
        this.labels = new HomeLabels(context);
        setIncludeFontPadding(false);
    }

    @Override // androidx.appcompat.widget.AppCompatTextView, android.widget.TextView
    protected void onTextChanged(CharSequence charSequence, int i, int i2, int i3) {
        super.onTextChanged(charSequence, i, i2, i3);
        if (getParent() instanceof HomeDashboardLayout) {
            ((HomeDashboardLayout) getParent()).refreshAccountPanel();
        }
    }

    @Override // android.widget.TextView, android.view.View
    protected void onDraw(Canvas canvas) {
        float width = getWidth() / 863.0f;
        canvas.save();
        canvas.scale(width, width);
        canvas.translate(0.0f, -177.0f);
        this.labels.left(canvas, name(R.string.home_year_data), 110.0f, 214.0f, 22.0f, -15719092, true, 250.0f);
        int[] iArr = {130, 407, 658};
        int i = 0;
        while (true) {
            Statistics.DataType[] dataTypeArr = AMOUNTS;
            if (i < dataTypeArr.length) {
                int i2 = iArr[i];
                this.labels.left(canvas, name(AMOUNT_NAMES[i]), i2 + 3, 259.0f, 20.0f, -15719092, false, 150.0f);
                this.labels.left(canvas, value(Statistics.TimeType.YEAR, dataTypeArr[i]), i2, 299.0f, 35.0f, COLORS[i], true, 167.0f);
                i++;
            } else {
                period(canvas, false);
                period(canvas, true);
                counters(canvas, false);
                counters(canvas, true);
                canvas.restore();
                return;
            }
        }
    }

    private void period(Canvas canvas, boolean z) {
        int i = z ? 405 : 0;
        Statistics.TimeType timeType = z ? Statistics.TimeType.DAY : Statistics.TimeType.MONTH;
        this.labels.left(canvas, name(z ? R.string.home_day_data : R.string.home_month_data), i + 110, 372.0f, 22.0f, -15719092, true, 214.0f);
        int[] iArr = {99, 240, 359};
        int i2 = 0;
        while (true) {
            Statistics.DataType[] dataTypeArr = AMOUNTS;
            if (i2 >= dataTypeArr.length) {
                return;
            }
            int i3 = iArr[i2] + i;
            this.labels.left(canvas, name(AMOUNT_NAMES[i2]), i3, 415.0f, 17.0f, -15719092, false, 56.0f);
            this.labels.left(canvas, value(timeType, dataTypeArr[i2]), i3 - (i2 < 2 ? 6 : 0), 445.0f, 24.0f, COLORS[i2], true, i2 == 2 ? 54.0f : 80.0f);
            i2++;
        }
    }

    private void counters(Canvas canvas, boolean z) {
        int i = 0;
        int i2 = z ? 405 : 0;
        this.labels.left(canvas, name(z ? R.string.home_watering_count : R.string.home_watered_count), i2 + 110, 510.0f, 22.0f, -15719092, true, 230.0f);
        int[] iArr = {117, 226, 345};
        Statistics.DataType dataType = z ? Statistics.DataType.WATERINGCOUNT : Statistics.DataType.WATEREDCOUNT;
        while (true) {
            Statistics.TimeType[] timeTypeArr = PERIODS;
            if (i >= timeTypeArr.length) {
                return;
            }
            float f = iArr[i] + i2;
            this.labels.center(canvas, name(PERIOD_NAMES[i]), f, 551.0f, 18.0f, -15719092, false, 82.0f);
            this.labels.center(canvas, value(timeTypeArr[i], dataType), f, 577.0f, 24.0f, -16745232, true, 100.0f);
            i++;
        }
    }

    private String name(int i) {
        return getContext().getString(i);
    }

    private static String value(Statistics.TimeType timeType, Statistics.DataType dataType) {
        return String.valueOf(Statistics.getData(timeType, dataType));
    }
}
