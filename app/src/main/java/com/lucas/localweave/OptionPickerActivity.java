package com.lucas.localweave;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;

/** 二级选项页：在当前值上打勾，点击任一项即生效并返回，避免弹出小窗带来的割裂感。 */
public class OptionPickerActivity extends BaseActivity {
    public static final String EXTRA_TITLE = "extra_title";
    public static final String EXTRA_LABELS = "extra_labels";
    public static final String EXTRA_SELECTED = "extra_selected";

    public static Intent intent(Context context, String title, String[] labels, int selected) {
        Intent intent = new Intent(context, OptionPickerActivity.class);
        intent.putExtra(EXTRA_TITLE, title);
        intent.putStringArrayListExtra(EXTRA_LABELS, new ArrayList<>(Arrays.asList(labels)));
        intent.putExtra(EXTRA_SELECTED, selected);
        return intent;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_option_picker);
        applyIntent();
    }

    /** singleTop 复用栈顶实例时按新参数重建列表，避免显示上一次的内容。 */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyIntent();
    }

    private void applyIntent() {
        setTitle(getIntent().getStringExtra(EXTRA_TITLE));
        LinearLayout container = findViewById(R.id.option_container);
        UiKit kit = new UiKit(this, container);
        kit.clear();
        ArrayList<String> labels = getIntent().getStringArrayListExtra(EXTRA_LABELS);
        if (labels == null || labels.isEmpty()) {
            return;
        }
        final int selected = getIntent().getIntExtra(EXTRA_SELECTED, 0);
        LinearLayout card = kit.card();
        for (int i = 0; i < labels.size(); i++) {
            kit.addRow(card, createOptionRow(kit, card, labels.get(i), i, selected));
        }
    }

    /** 选中项标题与勾选同为强调色，未选中项保留常规主文本色但预留勾位，避免点击时整行跳动。 */
    private View createOptionRow(UiKit kit, LinearLayout container, String label, final int index,
            int selected) {
        View row = kit.row(label, null);
        TextView title = row.findViewById(R.id.setting_title);
        TextView check = row.findViewById(R.id.setting_check);
        if (index == selected) {
            title.setTextColor(getColor(R.color.accent));
            check.setVisibility(View.VISIBLE);
        } else {
            check.setVisibility(View.INVISIBLE);
        }
        row.setOnClickListener(v -> {
            Intent result = new Intent();
            result.putExtra(EXTRA_SELECTED, index);
            setResult(RESULT_OK, result);
            finish();
        });
        return row;
    }
}
