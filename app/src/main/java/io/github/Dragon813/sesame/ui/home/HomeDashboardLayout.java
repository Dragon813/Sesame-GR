package io.github.Dragon813.sesame.ui.home;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import io.github.Dragon813.sesame.R;

/* JADX INFO: loaded from: classes.dex */
public final class HomeDashboardLayout extends FrameLayout {
    private static final int DESIGN_BOTTOM = 1822;
    private static final int DESIGN_WIDTH = 863;
    private static final int SHORTCUT_TOP = 1521;
    private static final int STATUS_TOP = 51;
    private final Paint backgroundPaint;
    private int extraHeight;
    private float scale;

    public HomeDashboardLayout(Context context, AttributeSet attributeSet) {
        super(context, attributeSet);
        this.backgroundPaint = new Paint(3);
        setWillNotDraw(false);
    }

    @Override // android.view.View
    protected void onFinishInflate() {
        super.onFinishInflate();
        bind(R.id.btn_forest_log, R.string.forest_log, R.string.home_forest_description);
        bind(R.id.btn_farm_log, R.string.farm_log, R.string.home_farm_description);
        bind(R.id.btn_other_log, R.string.other_log, R.string.home_other_description);
        bind(R.id.btn_friend_watch, R.string.friend_watch, R.string.home_friend_description);
        bind(R.id.btn_info_log, R.string.info_log, R.string.home_info_description);
        bind(R.id.btn_settings, R.string.settings, R.string.home_settings_description);
        findViewById(R.id.home_artwork).setOnClickListener(new View.OnClickListener() { // from class: io.github.Dragon813.sesame.ui.home.HomeDashboardLayout$$ExternalSyntheticLambda0
            @Override // android.view.View.OnClickListener
            public final void onClick(View view) {
                m155xc01327d8(view);
            }
        });
        ((TextView) findViewById(R.id.home_title)).setTypeface(Typeface.create("sans-serif", 1));
    }

    /* JADX INFO: renamed from: lambda$onFinishInflate$0$io-github-lazyimmortal-sesame-ui-home-HomeDashboardLayout, reason: not valid java name */
    /* synthetic */ void m155xc01327d8(View view) {
        findViewById(R.id.btn_test).performClick();
    }

    private void bind(int i, int i2, int i3) {
        ((HomeShortcutView) findViewById(i)).bind(i2, i3);
    }

    @Override // android.view.ViewGroup, android.view.View
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        Context context = getContext();
        while ((context instanceof ContextWrapper) && !(context instanceof Activity)) {
            context = ((ContextWrapper) context).getBaseContext();
        }
        if (context instanceof Activity) {
            Activity activity = (Activity) context;
            activity.getWindow().setStatusBarColor(Color.rgb(39, 136, 244));
            View decorView = activity.getWindow().getDecorView();
            int systemUiVisibility = decorView.getSystemUiVisibility() & (-8193);
            if (Build.VERSION.SDK_INT >= 26) {
                activity.getWindow().setNavigationBarColor(Color.rgb(196, 231, 238));
                systemUiVisibility |= 16;
            } else {
                activity.getWindow().setNavigationBarColor(Color.rgb(39, 136, 244));
            }
            decorView.setSystemUiVisibility(systemUiVisibility);
        }
    }

    void refreshAccountPanel() {
        HomeAccountPanel homeAccountPanel = (HomeAccountPanel) findViewById(R.id.home_orchard_statistics);
        if (homeAccountPanel != null) {
            homeAccountPanel.refresh();
        }
    }

    @Override // android.widget.FrameLayout, android.view.View
    protected void onMeasure(int i, int i2) {
        int size = View.MeasureSpec.getSize(i);
        this.scale = size / 863.0f;
        int iPx = px(1771.0f);
        int iMax = Math.max(iPx, View.MeasureSpec.getSize(i2));
        this.extraHeight = iMax - iPx;
        setMeasuredDimension(size, iMax);
        ((TextView) findViewById(R.id.home_title)).setTextSize(0, px(51.0f) * fontScale(getContext()));
        TextView textView = (TextView) findViewById(R.id.btn_test);
        textView.setTextSize(0, px(19.0f) * Math.min(1.15f, fontScale(getContext())));
        textView.setPadding(px(53.0f), 0, px(10.0f), 0);
        measure(R.id.home_title, 670, 62);
        measure(R.id.btn_test, 132, 38);
        measure(R.id.x_toolbar, 60, 66);
        measure(R.id.tv_statistics, DESIGN_WIDTH, 420);
        measure(R.id.home_orchard_statistics, 806, 589);
        measure(R.id.home_artwork, DESIGN_WIDTH, 322);
        int[] iArr = {R.id.btn_forest_log, R.id.btn_farm_log, R.id.btn_other_log};
        for (int i3 = 0; i3 < 3; i3++) {
            measure(iArr[i3], 255, 134);
        }
        int[] iArr2 = {R.id.btn_friend_watch, R.id.btn_info_log, R.id.btn_settings};
        for (int i4 = 0; i4 < 3; i4++) {
            measure(iArr2[i4], 255, 133);
        }
    }

    private int px(float f) {
        return Math.round(f * this.scale);
    }

    private void measure(int i, int i2, int i3) {
        findViewById(i).measure(View.MeasureSpec.makeMeasureSpec(px(i2), 1073741824), View.MeasureSpec.makeMeasureSpec(px(i3), 1073741824));
    }

    @Override // android.widget.FrameLayout, android.view.ViewGroup, android.view.View
    protected void onLayout(boolean z, int i, int i2, int i3, int i4) {
        place(R.id.home_title, 50, 62, 0);
        place(R.id.btn_test, 49, 124, 0);
        place(R.id.x_toolbar, 788, 54, 0);
        place(R.id.tv_statistics, 0, 177, 0);
        place(R.id.home_orchard_statistics, 29, 610, 0);
        place(R.id.home_artwork, 0, 1199, 0);
        place(R.id.btn_forest_log, 34, SHORTCUT_TOP, this.extraHeight);
        place(R.id.btn_farm_log, 304, SHORTCUT_TOP, this.extraHeight);
        place(R.id.btn_other_log, 574, SHORTCUT_TOP, this.extraHeight);
        place(R.id.btn_friend_watch, 34, 1664, this.extraHeight);
        place(R.id.btn_info_log, 304, 1664, this.extraHeight);
        place(R.id.btn_settings, 574, 1664, this.extraHeight);
    }

    private void place(int i, int i2, int i3, int i4) {
        View viewFindViewById = findViewById(i);
        int iPx = px(i2);
        int iPx2 = px(i3 - 51) + i4;
        viewFindViewById.layout(iPx, iPx2, viewFindViewById.getMeasuredWidth() + iPx, viewFindViewById.getMeasuredHeight() + iPx2);
    }

    @Override // android.view.View
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int iPx = px(1470.0f);
        drawBand(canvas, STATUS_TOP, SHORTCUT_TOP, 0, iPx, true);
        int i = this.extraHeight;
        if (i > 0) {
            drawBand(canvas, 1515, SHORTCUT_TOP, iPx, iPx + i, false);
        }
        drawBand(canvas, SHORTCUT_TOP, DESIGN_BOTTOM, iPx + this.extraHeight, getHeight(), true);
    }

    private void drawBand(Canvas canvas, int i, int i2, int i3, int i4, boolean z) {
        Rect rect = new Rect(0, i, DESIGN_WIDTH, i2);
        RectF rectF = new RectF(0.0f, i3, getWidth(), i4);
        HomeArtwork.draw(canvas, HomeArtwork.backdrop(getResources()), rect, rectF, this.backgroundPaint);
        if (z) {
            HomeArtwork.draw(canvas, HomeArtwork.reference(getResources()), rect, rectF, this.backgroundPaint);
        }
    }

    static float fontScale(Context context) {
        Context applicationContext = context.getApplicationContext();
        if (applicationContext != null) {
            context = applicationContext;
        }
        return context.getResources().getConfiguration().fontScale;
    }
}
