package com.lucas.localweave;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** 系统设置直达页：把常用系统页面集中在一层，方便入口被精简的设备快速跳转。 */
public class SystemSettingsActivity extends BaseActivity {
    /** 系统设置内部参数：交给目标页一个 key，让它自己滚动并高亮该项（AOSP Settings 通用）。 */
    private static final String EXTRA_SHOW_FRAGMENT_ARGS = ":settings:show_fragment_args";
    private static final String EXTRA_HIGHLIGHT_KEY = ":settings:fragment_args_key";
    /** 开发者选项里「无线调试」的 preference key，取自 Settings.apk 的 development_settings.xml。 */
    private static final String KEY_WIRELESS_DEBUGGING = "toggle_adb_wireless";

    private LinearLayout container;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.system_settings);
        setContentView(R.layout.activity_system);
        container = findViewById(R.id.system_container);
        addRow(R.string.system_entry_settings, null, () -> openAction(Settings.ACTION_SETTINGS));
        addRow(R.string.system_entry_device_info,
                getString(R.string.about_format_android, Build.VERSION.RELEASE, Build.VERSION.SDK_INT),
                () -> openAction(Settings.ACTION_DEVICE_INFO_SETTINGS));
        addRow(R.string.system_entry_app_details, null, this::openAppDetails);
        addRow(R.string.system_entry_developer, null,
                () -> openAction(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        addRow(hasWirelessDebugging() ? R.string.system_entry_wireless_debugging
                : R.string.system_entry_usb_debugging, null, this::openDebuggingSettings);
        addRow(R.string.system_entry_unknown_sources, null, this::openUnknownSources);
        addRow(R.string.system_entry_notifications, null, this::openNotificationSettings);
        addRow(R.string.system_entry_accessibility, null,
                () -> openAction(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        addRow(R.string.system_entry_display, null, () -> openAction(Settings.ACTION_DISPLAY_SETTINGS));
        addRow(R.string.system_entry_sound, null, () -> openAction(Settings.ACTION_SOUND_SETTINGS));
        addRow(R.string.system_entry_battery, null,
                () -> openAction(Settings.ACTION_BATTERY_SAVER_SETTINGS));
        addRow(R.string.system_entry_storage, null,
                () -> openAction(Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
        addRow(R.string.system_entry_locale, null, this::openLanguageSettings);
        addRow(R.string.system_entry_security, null, () -> openAction(Settings.ACTION_SECURITY_SETTINGS));
        addRow(R.string.system_entry_location, null,
                () -> openAction(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
    }

    private void addRow(int title, CharSequence summary, Runnable action) {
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

    private void openAction(String action) {
        open(new Intent(action));
    }

    /**
     * 定位参数不是系统 API，是 AOSP Settings 内部的 Intent 约定，厂商可忽略，没有任何版本保证：
     * 实测 HyperOS 只认顶层 key 字符串，AOSP 新版走 fragment args，两者都传。
     * Android 11 起开发者选项里有「无线调试」，直接定位到它；更低版本的 Settings 没有这套参数，先提示再打开首屏。
     */
    private void openDebuggingSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            showLocateUnavailableDialog();
            return;
        }
        String key = KEY_WIRELESS_DEBUGGING;
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
        Bundle args = new Bundle();
        args.putString(EXTRA_HIGHLIGHT_KEY, key);
        intent.putExtra(EXTRA_SHOW_FRAGMENT_ARGS, args);
        intent.putExtra(EXTRA_HIGHLIGHT_KEY, key);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            openAction(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
        }
    }

    /** Android 10 及以下的 Settings 没有定位参数，只能打开开发者选项首屏，先说清楚再跳。 */
    private void showLocateUnavailableDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.debug_locate_unavailable_title)
                .setMessage(R.string.debug_locate_unavailable_message)
                .setPositiveButton(R.string.debug_locate_open_developer,
                        (dialog, which) -> openAction(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private boolean hasWirelessDebugging() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R;
    }

    /** 未知来源安装：进「安装未知应用」列表（等同 adb 的 MANAGE_UNKNOWN_APP_SOURCES），Android 8 以下没有该页，退回安全设置。 */
    private void openUnknownSources() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            openAction(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
            return;
        }
        openAction(Settings.ACTION_SECURITY_SETTINGS);
    }

    /** 部分机型裁掉了目标页面，跳转失败时回退到系统设置主页，避免点击无反应。 */
    private void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            openMainSettings();
        }
    }

    private void openMainSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, R.string.system_settings_unavailable, Toast.LENGTH_SHORT).show();
        }
    }

    /** 本应用的通知页：API 26 起可直达本应用通知开关，低版本没有该页面，退回系统设置主页。 */
    private void openNotificationSettings() {
        if (Build.VERSION.SDK_INT >= 26) {
            open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        } else {
            openAction(Settings.ACTION_SETTINGS);
        }
    }

    private void openAppDetails() {
        open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
    }

    /**
     * 语言与输入法：ACTION_LOCALE_SETTINGS 在部分 ROM（如 MIUI）上只落到语言选择列表，
     * 没有输入法入口；改走 ACTION_INPUT_METHOD_SETTINGS，才能拿到语言 + 输入法 + 键盘设置的完整页面。
     */
    private void openLanguageSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException e) {
            openAction(Settings.ACTION_LOCALE_SETTINGS);
        }
    }
}
