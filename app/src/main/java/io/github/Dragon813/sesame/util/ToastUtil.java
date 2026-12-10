package io.github.Dragon813.sesame.util;

import android.content.Context;
import android.widget.Toast;

import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.model.normal.base.BaseModel;

public class ToastUtil {

    public static void show(Context context, int resId) {
        show(context, context.getText(resId));
    }

    public static void show(Context context, CharSequence text) {
        try {
            Toast toast = Toast.makeText(context, text, Toast.LENGTH_SHORT);
            show(toast);
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
    }

    private static void show(Toast toast) {
        // 模块主进程没有初始化支付宝侧 BaseModel 时 toastOffsetY 为 null, 不能直接取值
        IntegerModelField offsetField = BaseModel.getToastOffsetY();
        Integer offset = offsetField == null ? null : offsetField.getValue();
        toast.setGravity(toast.getGravity(), toast.getXOffset(), offset == null ? 0 : offset);
        toast.show();
    }
}
