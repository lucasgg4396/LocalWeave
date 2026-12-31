package com.lucas.localweave;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

/** 系统页面直达页：把常用系统页面集中在一层，长按任一项可把它加到主页入口区。 */
public class SystemSettingsActivity extends BaseActivity {
    private UiKit kit;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.system_pages);
        setContentView(R.layout.activity_system);
        kit = new UiKit(this, findViewById(R.id.system_container));
        kit.clear();

        LinearLayout card = kit.card();
        for (SystemPages.Entry entry : SystemPages.all(this)) {
            View row = kit.linkRow(card, entry.title, entry.summary, entry::open);
            row.setOnLongClickListener(v -> {
                promptAddShortcut(entry);
                return true;
            });
        }
        kit.footer(R.string.system_pages_hint);
    }

    /** 长按某一项时询问是否加到主页；已在主页的入口只提示一次，不重复添加。 */
    private void promptAddShortcut(SystemPages.Entry entry) {
        AppSettings settings = LocalWeaveApp.get().settings();
        if (settings.getHomeShortcuts().contains(entry.key)) {
            Toast.makeText(this, R.string.shortcut_already_on_home, Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.shortcut_add_title)
                .setMessage(getString(R.string.shortcut_add_message, getString(entry.title)))
                .setPositiveButton(R.string.shortcut_add_confirm, (dialog, which) -> {
                    settings.addHomeShortcut(entry.key);
                    Toast.makeText(this, R.string.shortcut_add_done, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
