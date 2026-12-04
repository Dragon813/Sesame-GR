package io.github.Dragon813.sesame.ui.home;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/* JADX INFO: loaded from: classes.dex */
public final class HomeShortcutView extends FrameLayout {
    private final TextView subtitle;
    private final TextView title;

    public HomeShortcutView(Context context, AttributeSet attributeSet) {
        super(context, attributeSet);
        setClickable(true);
        setFocusable(true);
        TextView textViewLabel = label(context, -15719101);
        this.title = textViewLabel;
        textViewLabel.setTypeface(Typeface.create("sans-serif", 1));
        this.subtitle = label(context, -12427908);
    }

    private TextView label(Context context, int i) {
        TextView textView = new TextView(context);
        textView.setTextColor(i);
        textView.setSingleLine(true);
        textView.setEllipsize(TextUtils.TruncateAt.END);
        textView.setIncludeFontPadding(false);
        textView.setGravity(16);
        textView.setImportantForAccessibility(2);
        addView(textView);
        return textView;
    }

    void bind(int i, int i2) {
        this.title.setText(i);
        this.subtitle.setText(i2);
        setContentDescription(((Object) this.title.getText()) + ", " + ((Object) this.subtitle.getText()));
    }

    @Override // android.widget.FrameLayout, android.view.View
    protected void onMeasure(int i, int i2) {
        super.onMeasure(i, i2);
        float measuredWidth = getMeasuredWidth() / 255.0f;
        float fFontScale = HomeDashboardLayout.fontScale(getContext());
        this.title.setTextSize(0, 22.0f * measuredWidth * fFontScale);
        this.subtitle.setTextSize(0, 17.0f * measuredWidth * fFontScale);
        int iRound = Math.round(205.0f * measuredWidth);
        measureLabel(this.title, iRound, Math.round(31.0f * measuredWidth));
        float f = measuredWidth * 24.0f;
        measureLabel(this.subtitle, iRound, Math.round(f));
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setColor(-1);
        gradientDrawable.setCornerRadius(f);
        setBackground(new RippleDrawable(ColorStateList.valueOf(807497454), null, gradientDrawable));
    }

    private void measureLabel(View view, int i, int i2) {
        view.measure(View.MeasureSpec.makeMeasureSpec(i, 1073741824), View.MeasureSpec.makeMeasureSpec(i2, 1073741824));
    }

    @Override // android.widget.FrameLayout, android.view.ViewGroup, android.view.View
    protected void onLayout(boolean z, int i, int i2, int i3, int i4) {
        float width = getWidth() / 255.0f;
        float f = 36.0f * width;
        place(this.title, Math.round(f), Math.round(72.0f * width));
        place(this.subtitle, Math.round(f), Math.round(width * 100.0f));
    }

    private void place(View view, int i, int i2) {
        view.layout(i, i2, view.getMeasuredWidth() + i, view.getMeasuredHeight() + i2);
    }
}
