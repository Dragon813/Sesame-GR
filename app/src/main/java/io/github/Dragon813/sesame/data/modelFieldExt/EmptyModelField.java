package io.github.Dragon813.sesame.data.modelFieldExt;

import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;

import androidx.core.content.ContextCompat;

import com.fasterxml.jackson.annotation.JsonIgnore;

import io.github.Dragon813.sesame.R;
import io.github.Dragon813.sesame.data.ModelField;
import io.github.Dragon813.sesame.util.ToastUtil;

public class EmptyModelField extends ModelField<Object> {

    private final Runnable clickRunner;

    /** 需要 Context 才能弹 Toast/对话框的按钮使用该回调 */
    private final java.util.function.Consumer<Context> clickRunnerWithContext;

    public EmptyModelField(String code, String name) {
        super(code, name, null);
        this.clickRunner = null;
        this.clickRunnerWithContext = null;
    }

    public EmptyModelField(String code, String name, Runnable clickRunner) {
        super(code, name, null);
        this.clickRunner = clickRunner;
        this.clickRunnerWithContext = null;
    }

    public EmptyModelField(String code, String name, java.util.function.Consumer<Context> clickRunner) {
        super(code, name, null);
        this.clickRunner = null;
        this.clickRunnerWithContext = clickRunner;
    }

    /** 供 Web UI 桥接调用：在给定 Context 下执行按钮回调 */
    public void runClick(Context context) {
        if (clickRunnerWithContext != null) {
            clickRunnerWithContext.accept(context);
        } else if (clickRunner != null) {
            clickRunner.run();
        } else {
            ToastUtil.show(context, "无配置项");
        }
    }

    @Override
    public String getType() {
        return "EMPTY";
    }

    @Override
    public void setObjectValue(Object value) {
    }

    @JsonIgnore
    public View getView(Context context) {
        Button btn = new Button(context);
        btn.setText(getName());
        btn.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btn.setTextColor(ContextCompat.getColor(context, R.color.button));
        btn.setBackground(ContextCompat.getDrawable(context, R.drawable.button));
        btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        btn.setMinHeight(150);
        btn.setMaxHeight(180);
        btn.setPaddingRelative(40, 0, 40, 0);
        btn.setAllCaps(false);
        if (clickRunner != null || clickRunnerWithContext != null) {
            btn.setOnClickListener(v -> new AlertDialog.Builder(context)
                    .setTitle("警告")
                    .setMessage("确认执行该操作？")
                    .setPositiveButton(R.string.ok, (dialog, id) -> runClick(context))
                    .setNegativeButton(R.string.cancel, (dialog, id) -> dialog.dismiss())
                    .create()
                    .show());
        } else {
            btn.setOnClickListener(v -> ToastUtil.show(context, "无配置项"));
        }
        return btn;
    }

}
