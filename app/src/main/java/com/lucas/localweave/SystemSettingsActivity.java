package com.lucas.localweave;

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
