package io.github.Dragon813.sesame.ui.home;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.TextView;
import androidx.appcompat.widget.Toolbar;
import io.github.Dragon813.sesame.R;

/* JADX INFO: loaded from: classes.dex */
public final class HomeToolbar extends Toolbar {
    private CharSequence legacyTitle;

    public HomeToolbar(Context context, AttributeSet attributeSet) {
        super(context, attributeSet);
        setContentInsetsRelative(0, 0);
        setContentInsetEndWithActions(0);
        setMinimumHeight(0);
        setMinimumWidth(0);
    }

    @Override // androidx.appcompat.widget.Toolbar
    public void setTitle(CharSequence charSequence) {
        this.legacyTitle = charSequence;
        super.setTitle((CharSequence) null);
        if (charSequence == null) {
            return;
        }
        String string = charSequence.toString();
        int iLastIndexOf = string.lastIndexOf(12304);
        int iLastIndexOf2 = string.lastIndexOf(12305);
        TextView textView = (TextView) getRootView().findViewById(R.id.btn_test);
        if (textView == null || iLastIndexOf < 0 || iLastIndexOf2 <= iLastIndexOf) {
            return;
        }
        textView.setText(string.substring(iLastIndexOf + 1, iLastIndexOf2));
        textView.setContentDescription(getContext().getString(R.string.home_check_status) + ": " + ((Object) textView.getText()));
    }

    @Override // androidx.appcompat.widget.Toolbar
    public CharSequence getTitle() {
        return this.legacyTitle;
    }
}
