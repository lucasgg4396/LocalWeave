package com.lucas.localweave;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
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
    private TextView cloneWarningView;
    private Button toggleButton;
    private LinearLayout container;

    private final FtpServerManager.Listener serverListener = this::refresh;
    private ConnectivityManager.NetworkCallback networkCallback;
    /** 断网倒计时期间每秒刷新一次状态文本，让剩余秒数真的在走。 */
    private final Handler countdownHandler = new Handler(Looper.getMainLooper());
    private final Runnable countdownRefresh = this::tickStatus;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.home);
        setContentView(R.layout.activity_home);
        statusView = findViewById(R.id.home_status);
        statusDot = findViewById(R.id.home_status_dot);
        addressView = findViewById(R.id.home_address);
        hintView = findViewById(R.id.home_hint);
        cloneWarningView = findViewById(R.id.home_clone_warning);
        toggleButton = findViewById(R.id.home_toggle);
        container = findViewById(R.id.home_container);
        toggleButton.setOnClickListener(v -> toggleSharing());
        applyCloneWarning();
    }

    /** 应用分身、工作资料等非主用户下的外部存储是独立的空目录，这里常驻一条警告。 */
    private void applyCloneWarning() {
        if (!isSecondaryUser()) {
            cloneWarningView.setVisibility(View.GONE);
            return;
        }
        cloneWarningView.setText(R.string.home_clone_warning);
        cloneWarningView.setVisibility(View.VISIBLE);
    }

    private boolean isSecondaryUser() {
        // uid 前段是用户号：主用户为 0，应用分身（user 999）、工作资料等非 0
        return Process.myUid() / 100000 != 0;
    }

    @Override
    protected void onResume() {
        super.onResume();
        FtpServerManager.get().addListener(serverListener);
        watchNetwork();
        countdownHandler.removeCallbacks(countdownRefresh);
        countdownHandler.postDelayed(countdownRefresh, 1000L);
        refresh();
    }

    @Override
    protected void onPause() {
        countdownHandler.removeCallbacks(countdownRefresh);
        unwatchNetwork();
        FtpServerManager.get().removeListener(serverListener);
        super.onPause();
    }

    /** 兜底：onPause 正常已清理完，这里再确认一次，避免将来改动漏掉导致页面被长时间持有。 */
    @Override
    protected void onDestroy() {
        countdownHandler.removeCallbacks(countdownRefresh);
        unwatchNetwork();
        FtpServerManager.get().removeListener(serverListener);
        super.onDestroy();
    }

    /** 断网时页面不重启也要立刻反应过来，所以监听默认网络的变化重绘首页。 */
    private void watchNetwork() {
        if (networkCallback != null) {
            return;
        }
        ConnectivityManager manager =
                (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (manager == null) {
            return;
        }
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                runOnUiThread(HomeActivity.this::refresh);
            }

            @Override
            public void onLost(Network network) {
                runOnUiThread(HomeActivity.this::refresh);
            }
        };
        manager.registerDefaultNetworkCallback(networkCallback);
    }

    private void unwatchNetwork() {
        if (networkCallback == null) {
            return;
        }
        ConnectivityManager manager =
                (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (manager != null) {
            manager.unregisterNetworkCallback(networkCallback);
        }
        networkCallback = null;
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
        updateStatusText();

        List<String> addresses = NetUtils.ipv4Addresses();
        // 没有局域网 IPv4 地址就谈不上共享与发现，相关入口一并禁用。
        boolean online = !addresses.isEmpty();
        applyToggleButton(running, online);
        if (!online) {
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
        rebuildRows(online);
    }

    /** 只刷状态行与指示灯：断网倒计时每秒都在变，重建整套入口反而会闪。 */
    private void updateStatusText() {
        boolean running = FtpServerManager.get().isRunning();
        int countdown = ShareService.pendingStopSeconds();
        if (countdown > 0) {
            statusView.setText(getString(R.string.home_stop_countdown, countdown));
            statusView.setTextColor(getColor(R.color.state_off));
        } else {
            statusView.setText(running ? R.string.home_status_running : R.string.home_status_stopped);
            statusView.setTextColor(getColor(running ? R.color.state_on : R.color.text_secondary));
        }
        statusDot.setBackground(circle(getColor(running ? R.color.state_on : R.color.state_off)));
    }

    /** 页面可见期间每秒刷新状态行，断网倒计时因此能逐秒递减。 */
    private void tickStatus() {
        updateStatusText();
        countdownHandler.postDelayed(countdownRefresh, 1000L);
    }

    /** 主按钮用纯色圆角块：未共享为蓝色“开始”，共享中为红色“停止”，状态一眼可辨。 */
    private void applyToggleButton(boolean running, boolean online) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(12));
        shape.setColor(getColor(running ? R.color.action_stop : R.color.action_start));
        // 主题里的 backgroundTint 会把自绘背景重新染色，这里显式清掉才能用上状态色。
        toggleButton.setBackgroundTintList(null);
        toggleButton.setBackground(shape);
        toggleButton.setTextColor(Color.WHITE);
        toggleButton.setText(running ? R.string.home_stop : R.string.home_start);
        // 没有局域网地址时不能开始共享，但已运行的服务仍要能停掉。
        boolean enabled = running || online;
        toggleButton.setEnabled(enabled);
        toggleButton.setAlpha(enabled ? 1f : 0.5f);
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

    private void rebuildRows(boolean online) {
        container.removeAllViews();
        addRow(R.string.share_settings, LocalWeaveApp.get().settings().getShareRoot(), online,
                new Intent(this, ShareSettingsActivity.class));
        addRow(R.string.lan_title, getString(R.string.lan_summary), online,
                new Intent(this, LanBrowseActivity.class));
        // 系统页面里长按加进来的快捷项：按添加顺序排在固定入口之后。
        for (String key : LocalWeaveApp.get().settings().getHomeShortcuts()) {
            SystemPages.Entry entry = SystemPages.find(this, key);
            if (entry != null) {
                addShortcutRow(entry);
            }
        }
    }

    /** 快捷项与「系统页面」里同一项共用跳转；长按可确认后从主页移除。 */
    private void addShortcutRow(SystemPages.Entry entry) {
        View row = getLayoutInflater().inflate(R.layout.item_setting, container, false);
        ((TextView) row.findViewById(R.id.setting_title)).setText(entry.title);
        TextView summaryView = row.findViewById(R.id.setting_summary);
        if (entry.summary == null) {
            summaryView.setVisibility(View.GONE);
        } else {
            summaryView.setText(entry.summary);
        }
        row.findViewById(R.id.setting_chevron).setVisibility(View.VISIBLE);
        row.setOnClickListener(v -> entry.open());
        row.setOnLongClickListener(v -> {
            promptRemoveShortcut(entry);
            return true;
        });
        insertDivider();
        container.addView(row);
    }

    private void promptRemoveShortcut(SystemPages.Entry entry) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.shortcut_remove_title)
                .setMessage(getString(R.string.shortcut_remove_message, getString(entry.title)))
                .setPositiveButton(R.string.shortcut_remove_confirm, (dialog, which) -> {
                    LocalWeaveApp.get().settings().removeHomeShortcut(entry.key);
                    Toast.makeText(this, R.string.shortcut_remove_done, Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** 先补分隔再加行：最后一行下面不会留下多余的发丝线，卡片底部保持干净。 */
    private void insertDivider() {
        if (container.getChildCount() == 0) {
            return;
        }
        View divider = new View(this);
        divider.setBackgroundResource(R.color.divider);
        int height = Math.max(1, Math.round(getResources().getDisplayMetrics().density * 0.5f));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, height);
        params.setMarginStart(dp(16));
        container.addView(divider, params);
    }

    /** enabled=false 的行变灰且不响应点击，用于断网时屏蔽依赖局域网的入口。 */
    private void addRow(int title, CharSequence summary, boolean enabled, Intent target) {
        View row = getLayoutInflater().inflate(R.layout.item_setting, container, false);
        ((TextView) row.findViewById(R.id.setting_title)).setText(title);
        TextView summaryView = row.findViewById(R.id.setting_summary);
        if (summary == null) {
            summaryView.setVisibility(View.GONE);
        } else {
            summaryView.setText(summary);
        }
        row.findViewById(R.id.setting_chevron)
                .setVisibility(enabled ? View.VISIBLE : View.INVISIBLE);
        if (enabled) {
            row.setOnClickListener(v -> startActivity(target));
        } else {
            row.setEnabled(false);
            row.setAlpha(0.4f);
        }
        insertDivider();
        container.addView(row);
    }

    private void toggleSharing() {
        FtpServerManager manager = FtpServerManager.get();
        if (manager.isRunning()) {
            manager.stop(this);
            refresh();
            return;
        }
        if (isSecondaryUser()) {
            showCloneDialog();
            return;
        }
        startSharing();
    }

    /** 分身里共享出去的一定是空目录，只做提醒，不拦死用户的操作。 */
    private void showCloneDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.share_clone_title)
                .setMessage(R.string.share_clone_message)
                .setPositiveButton(R.string.share_clone_continue, (dialog, which) -> startSharing())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void startSharing() {
        FtpServerManager manager = FtpServerManager.get();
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
