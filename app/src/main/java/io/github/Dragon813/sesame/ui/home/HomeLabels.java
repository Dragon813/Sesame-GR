package io.github.Dragon813.sesame.ui.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

/* JADX INFO: loaded from: classes.dex */
final class HomeLabels {
    static final int BLUE = -16745232;
    static final int GREEN = -16738768;
    static final int INK = -15719092;
    static final int LABEL = -12758160;
    static final int ORANGE = -959739;
    static final int VIOLET = -10208016;
    private final Context context;
    private final Paint paint = new Paint(129);
    private final Typeface regular = Typeface.create("sans-serif", 0);
    private final Typeface bold = Typeface.create("sans-serif", 1);

    HomeLabels(Context context) {
        this.context = context;
    }

    void text(Canvas canvas, String str, float f, float f2, float f3, int i, boolean z, float f4, Paint.Align align) {
        this.paint.setTypeface(z ? this.bold : this.regular);
        this.paint.setColor(i);
        this.paint.setTextAlign(align);
        this.paint.setTextSize(f3 * HomeDashboardLayout.fontScale(this.context));
        float fMeasureText = this.paint.measureText(str);
        if (fMeasureText > f4) {
            Paint paint = this.paint;
            paint.setTextSize((paint.getTextSize() * f4) / fMeasureText);
        }
        canvas.drawText(str, f, f2, this.paint);
    }

    void left(Canvas canvas, String str, float f, float f2, float f3, int i, boolean z, float f4) {
        text(canvas, str, f, f2, f3, i, z, f4, Paint.Align.LEFT);
    }

    void center(Canvas canvas, String str, float f, float f2, float f3, int i, boolean z, float f4) {
        text(canvas, str, f, f2, f3, i, z, f4, Paint.Align.CENTER);
    }
}
