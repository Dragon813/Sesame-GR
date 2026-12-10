package io.github.Dragon813.sesame.data.modelFieldExt;


import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Switch;

import com.fasterxml.jackson.annotation.JsonIgnore;

import io.github.Dragon813.sesame.data.ModelField;

public class BooleanModelField extends ModelField<Boolean> {

    @JsonIgnore
    private Runnable onValueChanged;

    public BooleanModelField(String code, String name, Boolean value) {
        super(code, name, value);
    }

    public BooleanModelField(String code, String name, Boolean value, String parentCode) {
        super(code, name, value);
        setParentCode(parentCode);
    }

    public void setOnValueChanged(Runnable onValueChanged) {
        this.onValueChanged = onValueChanged;
    }

    @Override
    public String getType() {
        return "BOOLEAN";
    }

    @Override
    public View getView(Context context) {
        Switch sw = new Switch(context);
        sw.setText(getName());
        sw.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sw.setMinHeight(150);
        sw.setMaxHeight(180);
        int startPadding = getParentCode() != null ? 80 : 40;
        sw.setPaddingRelative(startPadding, 0, 40, 0);
        sw.setChecked(Boolean.TRUE.equals(getValue()));
        sw.setOnClickListener(v -> {
            setObjectValue(((Switch) v).isChecked());
            notifyValueChanged();
        });
        return sw;
    }

    /**
     * 通知父级刷新子项显示状态（子类自定义开关控件需要显式调用）。
     */
    protected void notifyValueChanged() {
        if (onValueChanged != null) {
            onValueChanged.run();
        }
    }

}
