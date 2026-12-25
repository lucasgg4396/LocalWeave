package com.lucas.localweave;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.lucas.localweave.ftp.FtpServerManager;
import com.lucas.localweave.lan.NetUtils;
import com.lucas.localweave.web.WebShareManager;

import java.util.List;
import java.util.Locale;

/** 首页：一键启停共享，展示电脑上可直接打开的访问地址。 */
public class HomeActivity extends BaseActivity {
    private static final int REQUEST_STORAGE = 10;
    private static final int REQUEST_NOTIFICATION = 11;

    private TextView statusView;
    private View statusDot;
    private TextView addressView;
    private TextView hintView;
    private Button toggleButton;
    private LinearLayout container;

    private final FtpServerManager.Listener serverListener = this::refresh;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.home);
        setContentView(R.layout.activity_home);
        statusView = findViewById(R.id.home_status);
        statusDot = findViewById(R.id.home_status_dot);
        addressView = findViewById(R.id.home_address);
        hintView = findViewById(R.id.home_hint);
        toggleButton = findViewById(R.id.home_toggle);
        container = findViewById(R.id.home_container);
        toggleButton.setOnClickListener(v -> toggleSharing());
    }

    @Override
    protected void onResume() {
        super.onResume();
        FtpServerManager.get().addListener(serverListener);
        refresh();
    }

    @Override
    protected void onPause() {
        FtpServerManager.get().removeListener(serverListener);
        super.onPause();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, R.string.settings).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == 1) {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void refresh() {
        boolean running = FtpServerManager.get().isRunning();
        statusView.setText(running ? R.string.home_status_running : R.string.home_status_stopped);
        statusView.setTextColor(getColor(running ? R.color.state_on : R.color.text_secondary));
        statusDot.setBackground(circle(getColor(running ? R.color.state_on : R.color.state_off)));
        applyToggleButton(running);

        List<String> addresses = NetUtils.ipv4Addresses();
        if (addresses.isEmpty()) {
            addressView.setText(R.string.home_no_network);
            hintView.setVisibility(View.GONE);
            addressView.setOnClickListener(null);
        } else {
            StringBuilder builder = new StringBuilder();
            for (String address : addresses) {
                if (builder.length() > 0) {
                    builder.append('\n');
                }
                builder.append(String.format(Locale.US, "http://%s:%d",
                        address, WebShareManager.get().port()));
                builder.append('\n');
                builder.append(String.format(Locale.US, "ftp://%s:%d",
                        address, FtpServerManager.get().port()));
            }
            String text = builder.toString();
            addressView.setText(text);
            hintView.setVisibility(View.VISIBLE);
            hintView.setText(R.string.home_address_hint);
            final String primary = String.format(Locale.US, "http://%s:%d",
                    addresses.get(0), WebShareManager.get().port());
            addressView.setOnClickListener(v -> ClipboardHelper.copySensitive(this,
                    getString(R.string.home), primary,
                    LocalWeaveApp.get().settings().getClipboardSeconds()));
        }
        rebuildRows();
    }

    /** 主按钮用纯色圆角块：未共享为蓝色“开始”，共享中为红色“停止”，状态一眼可辨。 */
    private void applyToggleButton(boolean running) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(14));
        shape.setColor(getColor(running ? R.color.action_stop : R.color.action_start));
        // 主题里的 backgroundTint 会把自绘背景重新染色，这里显式清掉才能用上状态色。
        toggleButton.setBackgroundTintList(null);
        toggleButton.setBackground(shape);
        toggleButton.setTextColor(Color.WHITE);
        toggleButton.setText(running ? R.string.home_stop : R.string.home_start);
    }

    private Drawable circle(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(color);
        return shape;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void rebuildRows() {
        container.removeAllViews();
        addRow(R.string.share_settings, LocalWeaveApp.get().settings().getShareRoot(),
                new Intent(this, ShareSettingsActivity.class));
        addRow(R.string.lan_title, getString(R.string.lan_summary),
                new Intent(this, LanBrowseActivity.class));
        addRowAction(R.string.battery_optimization,
                getString(isBatteryUnrestricted()
                        ? R.string.battery_optimization_on : R.string.battery_optimization_off),
                this::requestBatteryUnrestricted);
        addRow(R.string.settings, null, new Intent(this, SettingsActivity.class));
    }

    private void addRow(int title, CharSequence summary, Intent target) {
        addRowAction(title, summary, () -> startActivity(target));
    }

    private void addRowAction(int title, CharSequence summary, Runnable action) {
        View row = getLayoutInflater().inflate(R.layout.item_setting, container, false);
        ((TextView) row.findViewById(R.id.setting_title)).setText(title);
        TextView summaryView = row.findViewById(R.id.setting_summary);
        if (summary == null) {
            summaryView.setVisibility(View.GONE);
        } else {
            summaryView.setText(summary);
        }
        row.findViewById(R.id.setting_chevron).setVisibility(View.VISIBLE);
        row.setOnClickListener(v -> action.run());
        container.addView(row);

        View divider = new View(this);
        divider.setBackgroundResource(R.color.divider);
        int height = Math.max(1, Math.round(getResources().getDisplayMetrics().density * 0.5f));
        container.addView(divider, new LinearLayout.LayoutParams(-1, height));
    }

    private boolean isBatteryUnrestricted() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        return power != null && power.isIgnoringBatteryOptimizations(getPackageName());
    }

    /** 共享依赖前台服务常驻，这里直接申请「无电池限制」，失败再退到电池优化列表。 */
    private void requestBatteryUnrestricted() {
        if (isBatteryUnrestricted()) {
            Toast.makeText(this, R.string.battery_optimization_on, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (RuntimeException ignored) {
                Toast.makeText(this, R.string.system_settings_unavailable,
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void toggleSharing() {
        FtpServerManager manager = FtpServerManager.get();
        if (manager.isRunning()) {
            manager.stop(this);
            refresh();
            return;
        }
        if (!ensureStorageAccess()) {
            return;
        }
        FtpServerManager.StartResult result = manager.start(this);
        if (result.isSuccess()) {
            String webError = WebShareManager.get().start();
            if (webError != null) {
                Toast.makeText(this, getString(R.string.share_error_web_port, webError),
                        Toast.LENGTH_LONG).show();
            }
            refresh();
            return;
        }
        if (result.error == FtpServerManager.ERROR_ROOT) {
            showAllFilesDialog();
            return;
        }
        Toast.makeText(this, getString(R.string.share_error_port,
                result.detail == null ? "" : result.detail), Toast.LENGTH_LONG).show();
    }

    private boolean ensureStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                showAllFilesDialog();
                return false;
            }
        } else if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_STORAGE);
            return false;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATION);
        }
        return true;
    }

    private void showAllFilesDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.share_permission_title)
                .setMessage(R.string.share_permission_message)
                .setPositiveButton(R.string.share_permission_open,
                        (dialog, which) -> openAllFilesSettings())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openAllFilesSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (RuntimeException ignored) {
                Toast.makeText(this, R.string.share_permission_missing,
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
            int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_STORAGE && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            toggleSharing();
        }
    }
}
