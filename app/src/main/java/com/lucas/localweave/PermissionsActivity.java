package com.lucas.localweave;

import android.Manifest;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.Toast;

/** 授权入口：集中管理「所有文件访问」与「后台运行」两项系统授权，允许随时开或关。 */
public class PermissionsActivity extends BaseActivity {
    private static final int REQUEST_STORAGE = 1;

    private UiKit kit;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.permissions_entry);
        setContentView(R.layout.activity_settings);
        kit = new UiKit(this, findViewById(R.id.settings_container));
    }

    @Override
    protected void onResume() {
        super.onResume();
        rebuild();
    }

    private void rebuild() {
        kit.clear();
        LinearLayout card = kit.card();
        row(card, R.string.permission_storage, getString(storageGranted()
                ? R.string.permission_storage_on : R.string.permission_storage_off),
                this::openStorageAccess);
        row(card, R.string.battery_optimization, getString(batteryUnrestricted()
                ? R.string.battery_optimization_on : R.string.battery_optimization_off),
                this::openBatterySettings);
        row(card, R.string.permission_install,
                getString(Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                        ? R.string.permission_install_legacy
                        : installAllowed() ? R.string.permission_install_on
                                : R.string.permission_install_off),
                this::openInstallAccess);
        row(card, R.string.permission_notifications, getString(notificationsEnabled()
                ? R.string.permission_notifications_on : R.string.permission_notifications_off),
                this::openNotificationSettings);
        kit.footer(R.string.permissions_hint);
    }

    private boolean storageGranted() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean batteryUnrestricted() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        return power != null && power.isIgnoringBatteryOptimizations(getPackageName());
    }

    /** Android 8 起按应用授予「安装未知应用」，更新安装包时需要它。 */
    private boolean installAllowed() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                || getPackageManager().canRequestPackageInstalls();
    }

    private boolean notificationsEnabled() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        return manager != null && manager.areNotificationsEnabled();
    }

    /** 本应用通知页：Android 8 起可直达本应用通知开关，更低版本或机型裁剪时退到应用信息页。 */
    private void openNotificationSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
                return;
            } catch (RuntimeException ignored) {
                // 少数机型没有该页面，退到应用信息
            }
        }
        openAppDetails();
    }

    private void openInstallAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
                return;
            } catch (RuntimeException ignored) {
                // 部分机型没有该页面，退到应用详情
            }
            openAppDetails();
            return;
        }
        // Android 8 以下没有按应用开关，全局「未知来源」在安全设置里
        try {
            startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
        } catch (RuntimeException e) {
            openAppDetails();
        }
    }

    /** 已授权时同样进入系统页，用户可在那里关闭开关。 */
    private void openStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (RuntimeException e) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (RuntimeException ignored) {
                    Toast.makeText(this, R.string.system_settings_unavailable,
                            Toast.LENGTH_LONG).show();
                }
            }
            return;
        }
        if (storageGranted()) {
            openAppDetails();
            return;
        }
        requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_STORAGE);
    }

    private void openAppDetails() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException e) {
            Toast.makeText(this, R.string.system_settings_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    /** 进入本应用的省电策略页：已设置时也能在这里改回受限，不做拦截。 */
    private void openBatterySettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || !batteryUnrestricted()) {
            // Android 11+ 是厂商的省电策略页；旧系统未设置时是系统确认框，都是一次点击
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));
                return;
            } catch (RuntimeException ignored) {
                // 少数机型没有该页面，退到电池优化列表
            }
        }
        // 旧系统已无限制时无法用 API 撤销，只能说明清楚再进电池优化列表
        new AlertDialog.Builder(this)
                .setTitle(R.string.battery_optimization)
                .setMessage(R.string.battery_restore_message)
                .setPositiveButton(R.string.battery_restore_open,
                        (dialog, which) -> openBatteryOptimizationList())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openBatteryOptimizationList() {
        try {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (RuntimeException e) {
            Toast.makeText(this, R.string.system_settings_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    private void row(LinearLayout card, int title, CharSequence summary, Runnable action) {
        kit.linkRow(card, title, summary, action);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
            int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_STORAGE) {
            rebuild();
        }
    }
}
