package io.github.Dragon813.sesame.data.modelFieldExt;


import android.content.Context;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;

import io.github.Dragon813.sesame.R;
import io.github.Dragon813.sesame.data.ModelField;

/**
 * 多行文本字段: 编辑时弹出多行输入框, 一行一条, 最多保留 10 行。
 *
 * <p>保存时去掉空行与首尾空白, 再用换行符拼接, 便于执行端按行发送。</p>
 */
public class MultilineStringModelField extends ModelField<String> {

    /** 最多保留的行数 */
    private static final int MAX_LINES = 10;

    public MultilineStringModelField(String code, String name, String value) {
        super(code, name, value);
    }

    @Override
    public String getType() {
        return "STRING";
    }

    @Override
    public String getConfigValue() {
        return value == null ? "" : value;
    }

    @Override
    public void setConfigValue(String configValue) {
        value = configValue == null ? "" : configValue;
    }

    @Override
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
        btn.setOnClickListener(v -> showEditDialog(v.getContext(), ((Button) v).getText()));
        return btn;
    }

    private void showEditDialog(Context context, CharSequence title) {
        EditText editText = new EditText(context);
        editText.setSingleLine(false);
        editText.setMinLines(5);
        editText.setMaxLines(MAX_LINES);
        editText.setGravity(Gravity.TOP | Gravity.START);
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        editText.setText(getConfigValue());
        new AlertDialog.Builder(context)
                .setTitle(title)
                .setView(editText)
                .setPositiveButton(context.getString(R.string.ok), (dialog, which) -> {
                    String text = editText.getText() == null ? "" : editText.getText().toString();
                    setConfigValue(normalize(text));
                })
                .setNegativeButton(context.getString(R.string.cancel), null)
                .show();
    }

    /** 去空行、去首尾空白, 最多保留 10 行, 用换行符拼接。 */
    public static String normalize(String text) {
        List<String> lines = new ArrayList<>();
        if (text != null) {
            for (String raw : text.split("\\r?\\n")) {
                String line = raw == null ? "" : raw.trim();
                if (line.isEmpty()) {
                    continue;
                }
                lines.add(line);
                if (lines.size() >= MAX_LINES) {
                    break;
                }
            }
        }
        StringBuilder builder = new StringBuilder();
        for (String line : lines) {
            if (builder.length() > 0) {
                builder.append('\n');
            }
            builder.append(line);
        }
        return builder.toString();
    }
}
