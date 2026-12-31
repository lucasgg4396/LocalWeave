package com.lucas.localweave;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.view.Menu;
import android.view.MenuItem;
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
    private UiKit kit;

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
        kit = new UiKit(this, findViewById(R.id.folder_container));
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
        kit.clear();
        File dir = new File(current);
        File[] children = dir.listFiles();
        if (children == null) {
            kit.footer(R.string.folder_unreadable);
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
        LinearLayout card = kit.card();
        if (!current.equals(limitRoot)) {
            kit.linkRow(card, getString(R.string.folder_parent), null, () -> {
                current = new File(current).getParent();
                if (current == null) {
                    current = limitRoot;
                }
                render();
            });
        }
        for (File directory : directories) {
            final String path = directory.getAbsolutePath();
            kit.linkRow(card, directory.getName(), null, () -> {
                current = path;
                render();
            });
        }
        if (directories.isEmpty()) {
            kit.footer(R.string.folder_empty);
        }
    }
}
