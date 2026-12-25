package com.lucas.localweave;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import com.lucas.localweave.ftp.FtpServerManager;
import com.lucas.localweave.ftp.FtpWritePolicy;
import com.lucas.localweave.web.WebShareManager;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 共享设置：切换共享目录、端口，并按顶层文件夹开关写权限（默认只读）。 */
public class ShareSettingsActivity extends BaseActivity {
    private static final int REQUEST_FOLDER = 1;
    private static final int REQUEST_PORT = 2;
    private static final int REQUEST_WEB_PORT = 3;
    private static final int[] PORTS = {2121, 2021, 2221, 5050, 8021};
    private static final int[] WEB_PORTS = {8080, 8088, 8888, 9090, 8008};

    private AppSettings settings;
    private LinearLayout container;
    private final List<WriteRow> writeRows = new ArrayList<>();
    private TextView masterSummaryView;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.share_settings);
        setContentView(R.layout.activity_settings);
        settings = LocalWeaveApp.get().settings();
        container = findViewById(R.id.settings_container);
        rebuild();
    }

    private void rebuild() {
        container.removeAllViews();
        writeRows.clear();
        linkRow(R.string.share_root, settings.getShareRoot(), () -> openFolderPicker());
        linkRow(R.string.share_port, String.valueOf(settings.getFtpPort()), this::openPortPicker);
        linkRow(R.string.share_web_port, String.valueOf(settings.getWebPort()),
                this::openWebPortPicker);
        File root = new File(settings.getShareRoot());
        Set<String> writable = settings.getWritableTops();
        boolean writeAll = settings.isWriteAllEnabled();
        masterRow(writeAll, writable);
        writeRow(root, getString(R.string.share_root_itself),
                getString(R.string.share_root_itself_summary),
                FtpWritePolicy.rootKey(root), writable, writeAll);
        for (String name : topLevelFolders()) {
            writeRow(root, name, null, FtpWritePolicy.folderKey(root, name), writable, writeAll);
        }
        footer(R.string.share_write_hint);
    }

    /**
     * 总开关：与逐项开关是「或」关系，开启时只把下方开关置为禁用并刷新可写标记，
     * 不改动、也不清空用户之前逐项设置的内容。
     */
    private void masterRow(boolean writeAll, Set<String> writable) {
        View row = inflateRow(R.string.share_write_section, masterSummary(writeAll, writable));
        Switch toggle = row.findViewById(R.id.setting_switch);
        masterSummaryView = row.findViewById(R.id.setting_summary);
        toggle.setVisibility(View.VISIBLE);
        styleSwitch(toggle);
        toggle.setChecked(writeAll);
        toggle.setOnCheckedChangeListener((button, checked) -> {
            settings.setWriteAllEnabled(checked);
            // 只刷新已有行的可用状态，不重建列表，避免开关状态抖动。
            applyWriteStates();
        });
        addRow(row);
    }

    private CharSequence masterSummary(boolean writeAll, Set<String> writable) {
        if (writeAll) {
            return getString(R.string.share_write_all);
        }
        return writable.isEmpty()
                ? getString(R.string.share_write_none) : getString(R.string.share_write_partial);
    }

    private List<String> topLevelFolders() {
        List<String> names = new ArrayList<>();
        File root = new File(settings.getShareRoot());
        File[] children = root.listFiles();
        if (children == null) {
            return names;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                names.add(child.getName());
            }
        }
        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    private void writeRow(File root, String title, CharSequence summary, String key,
            Set<String> writable, boolean writeAll) {
        View row = inflateRow(title, summary);
        Switch toggle = row.findViewById(R.id.setting_switch);
        View badge = row.findViewById(R.id.setting_badge);
        toggle.setVisibility(View.VISIBLE);
        badge.setVisibility(View.VISIBLE);
        styleSwitch(toggle);
        toggle.setEnabled(!writeAll);
        toggle.setChecked(writable.contains(key));
        WriteRow state = new WriteRow(key, toggle, badge);
        writeRows.add(state);
        applyBadge(state, writeAll || writable.contains(key));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            Set<String> next = new HashSet<>(settings.getWritableTops());
            if (checked) {
                next.add(key);
            } else {
                next.remove(key);
            }
            settings.setWritableTops(next);
            applyBadge(state, checked);
            updateMasterSummary();
        });
        addRow(row);
    }

    /**
     * 开关颜色只按选中状态着色，不区分 enabled：
     * 禁用只是不再响应点击，外观与启用时完全一致，切换总开关时页面不会整片跳色。
     */
    private void styleSwitch(Switch toggle) {
        int accent = getColor(R.color.accent);
        int trackOn = Color.argb(0x59, Color.red(accent), Color.green(accent), Color.blue(accent));
        int[][] states = {new int[]{android.R.attr.state_checked}, new int[]{}};
        toggle.setThumbTintList(new ColorStateList(states,
                new int[]{accent, getColor(R.color.switch_thumb_off)}));
        toggle.setTrackTintList(new ColorStateList(states,
                new int[]{trackOn, getColor(R.color.switch_track_off)}));
        toggle.setAlpha(1f);
    }

    /** 总开关变化时刷新每一行的禁用状态与右侧标记，不重建视图。 */
    private void applyWriteStates() {
        boolean writeAll = settings.isWriteAllEnabled();
        Set<String> writable = settings.getWritableTops();
        for (WriteRow row : writeRows) {
            row.toggle.setEnabled(!writeAll);
            row.toggle.setAlpha(1f);
            applyBadge(row, writeAll || writable.contains(row.key));
        }
        updateMasterSummary();
    }

    private void updateMasterSummary() {
        if (masterSummaryView != null) {
            masterSummaryView.setText(
                    masterSummary(settings.isWriteAllEnabled(), settings.getWritableTops()));
        }
    }

    /** 右侧实心圆点：绿色表示这一项当前允许写，灰色表示不允许，与开关可用性分开表达。 */
    private void applyBadge(WriteRow row, boolean writable) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(getColor(writable ? R.color.state_on : R.color.state_off));
        row.badge.setBackground(shape);
        row.badge.setContentDescription(
                getString(writable ? R.string.share_write_badge_on : R.string.share_write_badge_off));
    }

    private static final class WriteRow {
        final String key;
        final Switch toggle;
        final View badge;

        WriteRow(String key, Switch toggle, View badge) {
            this.key = key;
            this.toggle = toggle;
            this.badge = badge;
        }
    }

    private View inflateRow(int title, CharSequence summary) {
        return inflateRow(getString(title), summary);
    }

    private View inflateRow(String title, CharSequence summary) {
        View row = getLayoutInflater().inflate(R.layout.item_setting, container, false);
        ((TextView) row.findViewById(R.id.setting_title)).setText(title);
        TextView summaryView = row.findViewById(R.id.setting_summary);
        if (summary == null) {
            summaryView.setVisibility(View.GONE);
        } else {
            summaryView.setText(summary);
        }
        return row;
    }

    private void linkRow(int title, CharSequence summary, Runnable action) {
        View row = inflateRow(title, summary);
        row.findViewById(R.id.setting_chevron).setVisibility(View.VISIBLE);
        row.setOnClickListener(v -> action.run());
        addRow(row);
    }

    private void footer(int text) {
        TextView view = new TextView(this);
        int padding = Math.round(16 * getResources().getDisplayMetrics().density);
        view.setPadding(padding, Math.round(8 * getResources().getDisplayMetrics().density),
                padding, Math.round(24 * getResources().getDisplayMetrics().density));
        view.setText(text);
        view.setTextColor(getColor(R.color.text_secondary));
        view.setTextSize(12);
        container.addView(view);
    }

    private void addRow(View row) {
        container.addView(row);
        View divider = new View(this);
        divider.setBackgroundResource(R.color.divider);
        int height = Math.max(1, Math.round(getResources().getDisplayMetrics().density * 0.5f));
        container.addView(divider, new LinearLayout.LayoutParams(-1, height));
    }

    private void openFolderPicker() {
        startActivityForResult(
                FolderPickerActivity.intent(this, settings.getShareRoot()), REQUEST_FOLDER);
    }

    private void openPortPicker() {
        String[] labels = new String[PORTS.length];
        int selected = 0;
        for (int i = 0; i < PORTS.length; i++) {
            labels[i] = String.valueOf(PORTS[i]);
            if (PORTS[i] == settings.getFtpPort()) {
                selected = i;
            }
        }
        startActivityForResult(OptionPickerActivity.intent(this, getString(R.string.share_port),
                labels, selected), REQUEST_PORT);
    }

    private void openWebPortPicker() {
        String[] labels = new String[WEB_PORTS.length];
        int selected = 0;
        for (int i = 0; i < WEB_PORTS.length; i++) {
            labels[i] = String.valueOf(WEB_PORTS[i]);
            if (WEB_PORTS[i] == settings.getWebPort()) {
                selected = i;
            }
        }
        startActivityForResult(OptionPickerActivity.intent(this,
                getString(R.string.share_web_port), labels, selected), REQUEST_WEB_PORT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) {
            return;
        }
        if (requestCode == REQUEST_FOLDER) {
            String path = data.getStringExtra(FolderPickerActivity.EXTRA_PATH);
            if (path != null && !path.equals(settings.getShareRoot())) {
                settings.setShareRoot(path);
                FtpServerManager.get().restartIfRunning(this);
                rebuild();
            }
        } else if (requestCode == REQUEST_PORT) {
            int index = data.getIntExtra(OptionPickerActivity.EXTRA_SELECTED, -1);
            if (index >= 0 && index < PORTS.length && PORTS[index] != settings.getFtpPort()) {
                settings.setFtpPort(PORTS[index]);
                FtpServerManager.get().restartIfRunning(this);
                rebuild();
            }
        } else if (requestCode == REQUEST_WEB_PORT) {
            int index = data.getIntExtra(OptionPickerActivity.EXTRA_SELECTED, -1);
            if (index >= 0 && index < WEB_PORTS.length && WEB_PORTS[index] != settings.getWebPort()) {
                settings.setWebPort(WEB_PORTS[index]);
                if (FtpServerManager.get().isRunning()) {
                    WebShareManager.get().start();
                }
                rebuild();
            }
        }
    }
}
