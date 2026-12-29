package com.lucas.localweave;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

public class SettingsActivity extends BaseActivity {
    private static final String[] APPEARANCE_VALUES = {
            AppSettings.APPEARANCE_SYSTEM, AppSettings.APPEARANCE_LIGHT, AppSettings.APPEARANCE_DARK
    };
    private static final int[] APPEARANCE_LABELS = {
            R.string.segment_system, R.string.segment_light, R.string.segment_dark
    };
    private static final String[] LANGUAGE_VALUES = {
            AppSettings.LANGUAGE_SYSTEM, AppSettings.LANGUAGE_ENGLISH, AppSettings.LANGUAGE_CHINESE
    };
    private static final int[] LANGUAGE_LABELS = {
            R.string.segment_system, R.string.segment_english, R.string.segment_chinese
    };
    private static final int[] AUTO_LOCK_VALUES = {0, 15, 30, 60, 300, 600, 1800, -1};
    private static final int[] CLIPBOARD_VALUES = {15, 30, 60, 120};
    /** 后台保活时长（分钟），0 表示不限制。 */
    private static final int[] KEEP_ALIVE_VALUES = {0, 30, 60, 120, 180};
    private static final int REQUEST_AUTO_LOCK = 1;
    private static final int REQUEST_CLIPBOARD = 2;
    private static final int REQUEST_BIOMETRIC = 3;
    private static final int REQUEST_KEEP_ALIVE = 4;

    private AppSettings settings;
    private LinearLayout container;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.settings);
        setContentView(R.layout.activity_settings);
        settings = LocalWeaveApp.get().settings();
        container = findViewById(R.id.settings_container);
        rebuild();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 回到本页时同步共享目录等可能被二级页面改动的配置。
        if (container != null) {
            rebuild();
        }
    }

    private void rebuild() {
        container.removeAllViews();
        segmentRow(R.string.appearance, labels(APPEARANCE_LABELS),
                selectedIndex(settings.getAppearance(), APPEARANCE_VALUES), which -> {
                    settings.setAppearance(APPEARANCE_VALUES[which]);
                    recreate();
                });
        segmentRow(R.string.language, labels(LANGUAGE_LABELS),
                selectedIndex(settings.getLanguage(), LANGUAGE_VALUES), which -> {
                    settings.setLanguage(LANGUAGE_VALUES[which]);
                    recreate();
                });
        linkRow(R.string.permissions_entry, permissionsSummary(),
                () -> startActivity(new Intent(this, PermissionsActivity.class)));
        linkRow(R.string.auto_lock, autoLockSummary(), this::openAutoLockPicker);
        linkRow(R.string.clipboard_timeout,
                quantity(R.plurals.seconds, settings.getClipboardSeconds()),
                this::openClipboardPicker);
        switchRow(R.string.screenshot_protection, screenshotSummary(),
                settings.isScreenshotProtectionEnabled(), (button, checked) -> {
                    settings.setScreenshotProtectionEnabled(checked);
                    applyScreenshotProtection();
                    rebuild();
                });
        linkRow(R.string.biometric_unlock, getString(settings.isBiometricEnabled()
                ? R.string.enabled : R.string.disabled), this::openBiometricSetup);
        linkRow(R.string.keep_alive, keepAliveSummary(), this::openKeepAlivePicker);
        linkRow(R.string.share_settings, settings.getShareRoot(),
                () -> startActivity(new Intent(this, ShareSettingsActivity.class)));
        linkRow(R.string.system_settings, getString(R.string.system_settings_summary),
                () -> startActivity(new Intent(this, SystemSettingsActivity.class)));
        linkRow(R.string.about, getString(R.string.app_name) + " " + versionName(),
                () -> startActivity(new Intent(this, AboutActivity.class)));
    }

    private View inflateRow(int title, CharSequence summary) {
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

    private void addRow(View row) {
        container.addView(row);
        View divider = new View(this);
        divider.setBackgroundResource(R.color.divider);
        int height = Math.max(1, Math.round(getResources().getDisplayMetrics().density * 0.5f));
        container.addView(divider, new LinearLayout.LayoutParams(-1, height));
    }

    private void row(int title, CharSequence summary, Runnable action) {
        View row = inflateRow(title, summary);
        row.setOnClickListener(v -> action.run());
        addRow(row);
    }

    /** 跳转子页面的行：右侧补上 › 指示，和二级选择页形成连续的导航关系。 */
    private void linkRow(int title, CharSequence summary, Runnable action) {
        View row = inflateRow(title, summary);
        row.findViewById(R.id.setting_chevron).setVisibility(View.VISIBLE);
        row.setOnClickListener(v -> action.run());
        addRow(row);
    }

    /** 开关行：整行不响应点击，只由右侧开关切换。 */
    private void switchRow(int title, CharSequence summary, boolean checked,
            CompoundButton.OnCheckedChangeListener listener) {
        View row = inflateRow(title, summary);
        Switch toggle = row.findViewById(R.id.setting_switch);
        toggle.setVisibility(View.VISIBLE);
        toggle.setChecked(checked);
        toggle.setOnCheckedChangeListener(listener);
        addRow(row);
    }

    /** 分段滑块行：右侧长条滑块直接切换档位。 */
    private void segmentRow(int title, String[] labels, int selected, ChoiceAction action) {
        View row = inflateRow(title, null);
        SegmentedSwitchView segment = row.findViewById(R.id.setting_segment);
        segment.setVisibility(View.VISIBLE);
        segment.setLabels(labels);
        segment.setSelectedIndex(selected);
        segment.setOnSelectedListener(action::onChoice);
        addRow(row);
    }

    private String permissionsSummary() {
        boolean storage;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            storage = Environment.isExternalStorageManager();
        } else {
            storage = checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        }
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        boolean battery = power != null && power.isIgnoringBatteryOptimizations(getPackageName());
        boolean install = Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                || getPackageManager().canRequestPackageInstalls();
        return getString(R.string.permissions_summary,
                getString(storage ? R.string.permission_storage_state_on
                        : R.string.permission_storage_state_off),
                getString(battery ? R.string.permission_battery_state_on
                        : R.string.permission_battery_state_off),
                getString(install ? R.string.permission_install_state_on
                        : R.string.permission_install_state_off));
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "—";
        }
    }

    private String autoLockSummary() {
        int seconds = settings.getAutoLockSeconds();
        String value;
        if (seconds == AppSettings.AUTO_LOCK_NEVER) {
            value = getString(R.string.never);
        } else if (seconds == AppSettings.AUTO_LOCK_IMMEDIATE) {
            value = getString(R.string.immediately);
        } else if (seconds < 60) {
            value = quantity(R.plurals.seconds, seconds);
        } else {
            value = quantity(R.plurals.minutes, seconds / 60);
        }
        if (!settings.isBiometricEnabled()) {
            value += " · " + getString(R.string.auto_lock_requires_fingerprint);
        }
        return value;
    }

    private CharSequence screenshotSummary() {
        if (settings.isScreenshotProtectionEnabled()) {
            return getString(R.string.enabled);
        }
        SpannableStringBuilder summary = new SpannableStringBuilder(getString(R.string.disabled));
        summary.append(' ');
        int start = summary.length();
        summary.append(getString(R.string.screenshot_protection_warning));
        summary.setSpan(new ForegroundColorSpan(getColor(R.color.error)), start, summary.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return summary;
    }

    private void openAutoLockPicker() {
        String[] labels = {
                getString(R.string.immediately), quantity(R.plurals.seconds, 15),
                quantity(R.plurals.seconds, 30), quantity(R.plurals.minutes, 1),
                quantity(R.plurals.minutes, 5), quantity(R.plurals.minutes, 10),
                quantity(R.plurals.minutes, 30), getString(R.string.never)
        };
        startActivityForResult(OptionPickerActivity.intent(this, getString(R.string.auto_lock),
                labels, selectedIndex(settings.getAutoLockSeconds(), AUTO_LOCK_VALUES)),
                REQUEST_AUTO_LOCK);
    }

    private void openClipboardPicker() {
        String[] labels = new String[CLIPBOARD_VALUES.length];
        for (int i = 0; i < CLIPBOARD_VALUES.length; i++) {
            labels[i] = quantity(R.plurals.seconds, CLIPBOARD_VALUES[i]);
        }
        startActivityForResult(OptionPickerActivity.intent(this, getString(R.string.clipboard_timeout),
                labels, selectedIndex(settings.getClipboardSeconds(), CLIPBOARD_VALUES)),
                REQUEST_CLIPBOARD);
    }

    private String keepAliveSummary() {
        return keepAliveLabel(settings.getKeepAliveMinutes());
    }

    /** 保活时长选项只有 0/30/60/120/180 五个档位，超出时按“不限制”展示。 */
    private String keepAliveLabel(int minutes) {
        return getString(AppSettings.keepAliveLabelRes(minutes));
    }

    private void openKeepAlivePicker() {
        String[] labels = new String[KEEP_ALIVE_VALUES.length];
        for (int i = 0; i < KEEP_ALIVE_VALUES.length; i++) {
            labels[i] = keepAliveLabel(KEEP_ALIVE_VALUES[i]);
        }
        startActivityForResult(OptionPickerActivity.intent(this, getString(R.string.keep_alive),
                labels, selectedIndex(settings.getKeepAliveMinutes(), KEEP_ALIVE_VALUES)),
                REQUEST_KEEP_ALIVE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_BIOMETRIC) {
            rebuild();
            return;
        }
        if (resultCode != RESULT_OK || data == null) {
            return;
        }
        int index = data.getIntExtra(OptionPickerActivity.EXTRA_SELECTED, -1);
        if (requestCode == REQUEST_AUTO_LOCK && index >= 0 && index < AUTO_LOCK_VALUES.length) {
            settings.setAutoLockSeconds(AUTO_LOCK_VALUES[index]);
            rebuild();
        } else if (requestCode == REQUEST_CLIPBOARD
                && index >= 0 && index < CLIPBOARD_VALUES.length) {
            settings.setClipboardSeconds(CLIPBOARD_VALUES[index]);
            rebuild();
        } else if (requestCode == REQUEST_KEEP_ALIVE
                && index >= 0 && index < KEEP_ALIVE_VALUES.length) {
            settings.setKeepAliveMinutes(KEEP_ALIVE_VALUES[index]);
            rebuild();
        }
    }

    private String[] labels(int[] resources) {
        String[] labels = new String[resources.length];
        for (int i = 0; i < resources.length; i++) {
            labels[i] = getString(resources[i]);
        }
        return labels;
    }

    private int selectedIndex(String current, String[] values) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(current)) {
                return i;
            }
        }
        return 0;
    }

    private int selectedIndex(int current, int[] values) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                return i;
            }
        }
        return 0;
    }

    private String quantity(int resource, int value) {
        return getResources().getQuantityString(resource, value, value);
    }

    private void openBiometricSetup() {
        startActivityForResult(BiometricSetupActivity.intent(this), REQUEST_BIOMETRIC);
    }

    private interface ChoiceAction {
        void onChoice(int which);
    }
}
