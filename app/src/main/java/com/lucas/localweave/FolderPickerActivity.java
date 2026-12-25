package com.lucas.localweave;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 目录选择页：只在内部存储范围内逐层下钻，选定后返回绝对路径。 */
public class FolderPickerActivity extends BaseActivity {
    public static final String EXTRA_START = "extra_start";
    public static final String EXTRA_PATH = "extra_path";

    private static final int MENU_CHOOSE = 1;

    private String current;
    private String limitRoot;
    private TextView pathView;
    private LinearLayout container;

    public static Intent intent(Context context, String start) {
        Intent intent = new Intent(context, FolderPickerActivity.class);
        intent.putExtra(EXTRA_START, start);
        return intent;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.folder_picker_title);
        setContentView(R.layout.activity_folder_picker);
        limitRoot = Environment.getExternalStorageDirectory().getAbsolutePath();
        pathView = findViewById(R.id.folder_path);
        container = findViewById(R.id.folder_container);
        String start = getIntent().getStringExtra(EXTRA_START);
        current = clamp(start);
        render();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, MENU_CHOOSE, 0, R.string.folder_choose)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_CHOOSE) {
            Intent result = new Intent();
            result.putExtra(EXTRA_PATH, current);
            setResult(RESULT_OK, result);
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private String clamp(String path) {
        if (path == null || path.isEmpty()) {
            return limitRoot;
        }
        File file = new File(path);
        String absolute = file.getAbsolutePath();
        if (absolute.equals(limitRoot) || absolute.startsWith(limitRoot + "/")) {
            return absolute;
        }
        return limitRoot;
    }

    private void render() {
        pathView.setText(current);
        container.removeAllViews();
        File dir = new File(current);
        File[] children = dir.listFiles();
        if (children == null) {
            addHint(R.string.folder_unreadable);
            return;
        }
        List<File> directories = new ArrayList<>();
        for (File child : children) {
            if (child.isDirectory()) {
                directories.add(child);
            }
        }
        Collections.sort(directories, (left, right) ->
                left.getName().compareToIgnoreCase(right.getName()));
        if (!current.equals(limitRoot)) {
            addRow(getString(R.string.folder_parent), "", () -> {
                current = new File(current).getParent();
                if (current == null) {
                    current = limitRoot;
                }
                render();
            });
        }
        for (File directory : directories) {
            final String path = directory.getAbsolutePath();
            addRow(directory.getName(), null, () -> {
                current = path;
                render();
            });
        }
        if (directories.isEmpty()) {
            addHint(R.string.folder_empty);
        }
    }

    private void addRow(CharSequence title, CharSequence summary, Runnable action) {
        View row = getLayoutInflater().inflate(R.layout.item_setting, container, false);
        ((TextView) row.findViewById(R.id.setting_title)).setText(title);
        TextView summaryView = row.findViewById(R.id.setting_summary);
        if (summary == null || summary.length() == 0) {
            summaryView.setVisibility(View.GONE);
        } else {
            summaryView.setText(summary);
        }
        row.findViewById(R.id.setting_chevron).setVisibility(View.VISIBLE);
        row.setOnClickListener(v -> action.run());
        container.addView(row);
        addDivider();
    }

    private void addHint(int text) {
        TextView view = new TextView(this);
        int padding = Math.round(16 * getResources().getDisplayMetrics().density);
        view.setPadding(padding, padding, padding, padding);
        view.setText(text);
        view.setTextColor(getColor(R.color.text_secondary));
        view.setTextSize(12);
        container.addView(view);
    }

    private void addDivider() {
        View divider = new View(this);
        divider.setBackgroundResource(R.color.divider);
        int height = Math.max(1, Math.round(getResources().getDisplayMetrics().density * 0.5f));
        container.addView(divider, new LinearLayout.LayoutParams(-1, height));
    }
}
