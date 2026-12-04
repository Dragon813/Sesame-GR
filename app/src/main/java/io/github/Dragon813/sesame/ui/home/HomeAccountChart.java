package io.github.Dragon813.sesame.ui.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import io.github.Dragon813.sesame.R;
import java.text.NumberFormat;
import java.util.Locale;
import org.json.JSONObject;

/* JADX INFO: loaded from: classes.dex */
public final class HomeAccountChart extends View {
    private static final float BOTTOM = 227.0f;
    static final int DAYS_PER_PAGE = 7;
    private static final float FIRST_CENTER = 145.0f;
    private static final float LEFT = 91.0f;
    private static final float RIGHT = 742.0f;
    private static final float SLOT = 90.0f;
    private static final float TOP = 54.0f;
    private final long[] dates;
    private OnDayClick dayClick;
    private final HomeLabels labels;
    private final NumberFormat numbers;
    private final Paint paint;
    private final JSONObject[] rows;
    private long selected;
    private int visibleDays;

    interface OnDayClick {
        void select(long j);
    }

    public HomeAccountChart(Context context, AttributeSet attributeSet) {
        super(context, attributeSet);
        this.paint = new Paint(1);
        this.rows = new JSONObject[7];
        this.dates = new long[7];
        this.numbers = NumberFormat.getIntegerInstance();
        this.labels = new HomeLabels(context);
        setClickable(true);
        setFocusable(true);
    }

    void show(JSONObject jSONObject, long j, long j2, long j3) {
        this.selected = j3;
        this.visibleDays = 0;
        for (int i = 0; i < 7; i++) {
            this.dates[i] = HomeAccountFiles.shift(j, i);
            long j4 = this.dates[i];
            if (j4 <= j2) {
                this.visibleDays++;
                this.rows[i] = jSONObject != null ? HomeAccountFiles.day(jSONObject, j4) : null;
            } else {
                this.rows[i] = null;
            }
        }
        setContentDescription(getContext().getString(R.string.home_chart_description, HomeAccountFiles.dateText(j), HomeAccountFiles.dateText(this.dates[Math.max(0, this.visibleDays - 1)])));
        invalidate();
    }

    void setDayClick(OnDayClick onDayClick) {
        this.dayClick = onDayClick;
    }

    @Override // android.view.View
    protected void onDraw(Canvas canvas) {
        double d;
        JSONObject jSONObject;
        float f;
        float f2;
        int i;
        float width = getWidth() / 765.0f;
        canvas.save();
        canvas.scale(width, width);
        long jMax = 0;
        boolean z = false;
        for (JSONObject jSONObject2 : this.rows) {
            if (jSONObject2 != null) {
                jMax = Math.max(jMax, Math.max(jSONObject2.optLong("received"), jSONObject2.optLong("spread")));
                z = true;
            }
        }
        double dAxisStep = axisStep(jMax);
        grid(canvas, dAxisStep);
        legend(canvas);
        Locale locale = getResources().getConfiguration().locale;
        int i2 = 0;
        float f3 = 0.0f;
        float f4 = 0.0f;
        boolean z2 = false;
        while (i2 < this.visibleDays) {
            float f5 = (i2 * SLOT) + FIRST_CENTER;
            JSONObject jSONObject3 = this.rows[i2];
            if (jSONObject3 != null) {
                long jOptLong = jSONObject3.optLong("received");
                float fCoordinate = coordinate(jOptLong, dAxisStep);
                if (fCoordinate < BOTTOM) {
                    this.paint.setShader(new LinearGradient(0.0f, fCoordinate, 0.0f, BOTTOM, -11350690, 1028836702, Shader.TileMode.CLAMP));
                    canvas.drawRoundRect(new RectF(f5 - 32.0f, fCoordinate, 32.0f + f5, BOTTOM), 7.0f, 7.0f, this.paint);
                    this.paint.setShader(null);
                }
                this.labels.center(canvas, this.numbers.format(jOptLong), f5, fCoordinate - 8.0f, 18.0f, -16738768, true, 86.0f);
                jSONObject = jSONObject3;
                d = dAxisStep;
                float fCoordinate2 = coordinate(jSONObject.optLong("spread"), d);
                this.paint.setColor(-34534);
                this.paint.setStrokeWidth(2.7f);
                if (z2) {
                    f2 = 2.7f;
                    i = -34534;
                    canvas.drawLine(f3, f4, f5, fCoordinate2, this.paint);
                } else {
                    f2 = 2.7f;
                    i = -34534;
                }
                this.paint.setColor(-1);
                f = f5;
                canvas.drawCircle(f, fCoordinate2, 6.0f, this.paint);
                this.paint.setColor(i);
                canvas.drawCircle(f, fCoordinate2, 4.2f, this.paint);
                this.paint.setColor(-1);
                canvas.drawCircle(f, fCoordinate2, f2, this.paint);
                f3 = f;
                f4 = fCoordinate2;
            } else {
                d = dAxisStep;
                jSONObject = jSONObject3;
                f = f5;
            }
            z2 = jSONObject != null;
            long j = this.selected;
            long j2 = this.dates[i2];
            Locale locale2 = locale;
            this.labels.center(canvas, HomeAccountFiles.format(j2, "MM-dd", locale2), f, 248.0f, 16.0f, -12758160, j == j2, 86.0f);
            this.labels.center(canvas, "(" + HomeAccountFiles.format(this.dates[i2], "EEE", locale2) + ")", f, 269.0f, 15.0f, -12758160, false, 86.0f);
            i2++;
            locale = locale2;
            dAxisStep = d;
        }
        if (!z) {
            this.labels.center(canvas, getContext().getString(R.string.home_chart_empty), 414.0f, 147.0f, 20.0f, -12758160, false, 430.0f);
        }
        canvas.restore();
    }

    private void grid(Canvas canvas, double d) {
        this.paint.setStrokeWidth(1.0f);
        int i = 0;
        while (true) {
            if (i <= 5) {
                float f = BOTTOM - ((i * 173.0f) / 5.0f);
                this.paint.setColor(i != 0 ? 1078554001 : 2068276612);
                if (i == 0) {
                    canvas.drawLine(LEFT, f, RIGHT, f, this.paint);
                } else {
                    for (float f2 = LEFT; f2 < RIGHT; f2 += 9.0f) {
                        canvas.drawLine(f2, f, Math.min(f2 + 5.0f, RIGHT), f, this.paint);
                    }
                }
                this.labels.text(canvas, this.numbers.format(Math.round(((double) i) * d)), 77.0f, f + 5.0f, 16.0f, -12758160, false, 72.0f, Paint.Align.RIGHT);
                i++;
            } else {
                this.paint.setColor(2068276612);
                canvas.drawLine(LEFT, TOP, LEFT, BOTTOM, this.paint);
                this.labels.left(canvas, getContext().getString(R.string.home_chart_quantity), 42.0f, 31.0f, 16.0f, -12758160, false, 56.0f);
                return;
            }
        }
    }

    private void legend(Canvas canvas) {
        this.paint.setColor(-10104988);
        canvas.drawRoundRect(new RectF(565.0f, 14.0f, 583.0f, 32.0f), 4.0f, 4.0f, this.paint);
        this.labels.left(canvas, getContext().getString(R.string.home_chart_earned), 596.0f, 29.0f, 17.0f, -15719092, false, 62.0f);
        this.paint.setColor(-34534);
        this.paint.setStrokeWidth(2.5f);
        canvas.drawLine(663.0f, 22.0f, 699.0f, 22.0f, this.paint);
        canvas.drawCircle(681.0f, 22.0f, 6.0f, this.paint);
        this.paint.setColor(-1);
        canvas.drawCircle(681.0f, 22.0f, 4.0f, this.paint);
        this.labels.left(canvas, getContext().getString(R.string.home_chart_used), 707.0f, 29.0f, 17.0f, -15719092, false, 53.0f);
    }

    private static double axisStep(long j) {
        int i;
        double dMax = Math.max(5000.0d, (j * 1.0d) / 5.0d);
        double dPow = Math.pow(10.0d, Math.floor(Math.log10(dMax)));
        double d = dMax / dPow;
        if (d <= 1.0d) {
            i = 1;
        } else if (d <= 2.0d) {
            i = 2;
        } else {
            i = d <= 5.0d ? 5 : 10;
        }
        return ((double) i) * dPow;
    }

    private static float coordinate(long j, double d) {
        return (float) (227.0d - (Math.min(1.0d, Math.max(0.0d, j / (d * 5.0d))) * 173.0d));
    }

    @Override // android.view.View
    public boolean onTouchEvent(MotionEvent motionEvent) {
        if (motionEvent.getAction() == 1 && this.dayClick != null) {
            float width = 765.0f / getWidth();
            float x = motionEvent.getX() * width;
            float y = motionEvent.getY() * width;
            int iFloor = (int) Math.floor(((x - FIRST_CENTER) + 45.0f) / SLOT);
            if (y >= 44.0f && y <= 271.0f && iFloor >= 0 && iFloor < this.visibleDays) {
                this.dayClick.select(this.dates[iFloor]);
            }
        }
        return super.onTouchEvent(motionEvent);
    }
}
