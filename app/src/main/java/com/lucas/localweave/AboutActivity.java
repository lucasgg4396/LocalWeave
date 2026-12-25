package com.lucas.localweave;

import android.app.ActivityManager;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.os.Process;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/** 关于页：只读展示应用 / 设备 / 性能信息，不依赖第三方库。 */
public class AboutActivity extends BaseActivity {
    private LinearLayout container;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.about);
        setContentView(R.layout.activity_about);
        container = findViewById(R.id.about_container);
        addSection(R.string.about_section_app);
        addAppRows();
        addSection(R.string.about_section_device);
        addDeviceRows();
        addSection(R.string.about_section_perf);
        addPerfRows();
    }

    private void addAppRows() {
        addRow(R.string.about_label_app_name, getString(R.string.app_name));
        PackageInfo info = packageInfo();
        if (info != null) {
            long code = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            addRow(R.string.about_label_version,
                    getString(R.string.about_format_version_code, info.versionName, code));
            addRow(R.string.about_label_install, formatTime(info.firstInstallTime));
            addRow(R.string.about_label_update, formatTime(info.lastUpdateTime));
        }
        addRow(R.string.about_label_package, getPackageName());
        ApplicationInfo app = getApplicationInfo();
        addRow(R.string.about_label_sdk,
                getString(R.string.about_format_sdk, app.targetSdkVersion, app.minSdkVersion));
        addStorageRows(app);
        String signature = signatureDigest();
        if (signature != null) {
            String shown = signature.substring(0, Math.min(16, signature.length())) + "…";
            addRowWithAction(R.string.about_label_signature, shown, R.string.about_action_copy,
                    () -> ClipboardHelper.copySensitive(this, "SHA-256", signature,
                            LocalWeaveApp.get().settings().getClipboardSeconds()));
        }
    }

    /** 应用 / 用户数据 / 缓存三档，取系统统计口径，与系统设置显示一致。 */
    private void addStorageRows(ApplicationInfo app) {
        if (Build.VERSION.SDK_INT >= 26) {
            StorageStats stats = queryStorageStats();
            if (stats != null) {
                long appBytes = stats.getAppBytes();
                long dataBytes = stats.getDataBytes();
                long cacheBytes = stats.getCacheBytes();
                addRow(R.string.about_label_app_size, formatSize(appBytes));
                addRow(R.string.about_label_data_size, formatSize(dataBytes));
                addRow(R.string.about_label_cache_size, formatSize(cacheBytes));
                // dataBytes 已包含设备加密存储里的 cache 目录，再加 cacheBytes 会重复计入，
                // 因此总计只取应用 + 用户数据，与系统设置的总计口径一致。
                addRow(R.string.about_label_total_size, formatSize(appBytes + dataBytes));
                return;
            }
        }
        // API 26 以下没有系统统计接口，退回显示 APK 文件体积。
        addRow(R.string.about_label_apk_size, formatSize(new File(app.sourceDir).length()));
    }

    @android.annotation.TargetApi(26)
    private StorageStats queryStorageStats() {
        StorageStatsManager stats = getSystemService(StorageStatsManager.class);
        StorageManager storage = getSystemService(StorageManager.class);
        if (stats == null || storage == null) {
            return null;
        }
        try {
            UUID uuid = storage.getUuidForPath(Environment.getDataDirectory());
            return stats.queryStatsForPackage(uuid, getPackageName(), Process.myUserHandle());
        } catch (IOException | PackageManager.NameNotFoundException | SecurityException e) {
            return null;
        }
    }

    private void addDeviceRows() {
        String deviceName = Settings.Global.getString(getContentResolver(), "device_name");
        if (deviceName != null && !deviceName.isEmpty()) {
            addRow(R.string.about_label_device_name, deviceName);
        }
        addRow(R.string.about_label_brand_model,
                getString(R.string.about_format_pair, Build.BRAND, Build.MODEL));
        String soc = socInfo();
        if (soc != null && !soc.isEmpty()) {
            addRow(R.string.about_label_soc, soc);
        }
        addRow(R.string.about_label_android,
                getString(R.string.about_format_android, Build.VERSION.RELEASE,
                        Build.VERSION.SDK_INT));
        addRow(R.string.about_label_security_patch, Build.VERSION.SECURITY_PATCH);
        addRow(R.string.about_label_kernel, System.getProperty("os.version", "—"));
        addRow(R.string.about_label_device_code, Build.DEVICE);
        addRow(R.string.about_label_timezone, TimeZone.getDefault().getID());
        addRow(R.string.about_label_time_format,
                getString(DateFormat.is24HourFormat(this) ? R.string.about_yes : R.string.about_no));
    }

    private void addPerfRows() {
        DisplayMetrics metrics = new DisplayMetrics();
        Display display = getWindowManager().getDefaultDisplay();
        display.getRealMetrics(metrics);
        addRow(R.string.about_label_screen, getString(R.string.about_format_screen,
                metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
                formatHz(display.getRefreshRate())));
        addRow(R.string.about_label_cpu, getString(R.string.about_format_cpu,
                Runtime.getRuntime().availableProcessors(), Build.SUPPORTED_ABIS[0]));
        ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        if (manager != null) {
            manager.getMemoryInfo(memory);
            addRow(R.string.about_label_memory, getString(R.string.about_format_memory,
                    formatGb(memory.totalMem - memory.availMem), formatGb(memory.totalMem)));
        }
        StatFs storage = new StatFs(Environment.getDataDirectory().getPath());
        addRow(R.string.about_label_storage, getString(R.string.about_format_storage,
                formatGb(storage.getAvailableBytes()), formatGb(storage.getTotalBytes())));
        Intent battery = registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery != null) {
            int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            int percent = scale > 0 ? Math.round(level * 100f / scale) : 0;
            float temperature = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
            addRow(R.string.about_label_battery, getString(R.string.about_format_battery,
                    percent, String.format(Locale.getDefault(), "%.1f", temperature)));
        }
        if (Build.VERSION.SDK_INT >= 29) {
            addRow(R.string.about_label_thermal, thermalText());
        }
    }

    private void addSection(int titleRes) {
        TextView title = new TextView(this);
        title.setText(titleRes);
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(getColor(R.color.text_primary));
        title.setLetterSpacing(0.05f);
        title.setPadding(0, dp(18), 0, dp(6));
        container.addView(title);
    }

    /** 紧凑键值行：左侧固定宽度标签，右侧值自动换行。 */
    private void addRow(int labelRes, CharSequence value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, dp(5), 0, dp(5));

        TextView label = new TextView(this);
        label.setText(labelRes);
        label.setTextSize(13);
        label.setTextColor(getColor(R.color.text_secondary));
        row.addView(label, new LinearLayout.LayoutParams(dp(92), -2));

        TextView content = new TextView(this);
        content.setText(value);
        content.setTextSize(13);
        content.setTextColor(getColor(R.color.text_primary));
        content.setPadding(dp(8), 0, 0, 0);
        row.addView(content, new LinearLayout.LayoutParams(0, -2, 1f));

        container.addView(row);
    }

    /** 带右侧操作按钮的键值行，用于复制等轻量操作。 */
    private void addRowWithAction(int labelRes, CharSequence value, int actionRes, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, dp(5), 0, dp(5));

        TextView label = new TextView(this);
        label.setText(labelRes);
        label.setTextSize(13);
        label.setTextColor(getColor(R.color.text_secondary));
        row.addView(label, new LinearLayout.LayoutParams(dp(92), -2));

        TextView content = new TextView(this);
        content.setText(value);
        content.setTextSize(13);
        content.setTextColor(getColor(R.color.text_primary));
        content.setPadding(dp(8), 0, 0, 0);
        row.addView(content, new LinearLayout.LayoutParams(-2, -2));

        TextView button = new TextView(this);
        button.setText(actionRes);
        button.setTextSize(13);
        button.setTextColor(getColor(R.color.accent));
        button.setPadding(dp(10), 0, 0, 0);
        button.setOnClickListener(v -> action.run());
        row.addView(button, new LinearLayout.LayoutParams(-2, -2));

        container.addView(row);
    }

    private PackageInfo packageInfo() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    /** 签名证书摘要：取 SHA-256 前 8 字节，避免过长的十六进制串占满一行。 */
    @SuppressWarnings("deprecation")
    private String signatureDigest() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(),
                    PackageManager.GET_SIGNATURES);
            if (info.signatures == null || info.signatures.length == 0) {
                return null;
            }
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(info.signatures[0].toByteArray());
            StringBuilder builder = new StringBuilder();
            for (byte b : digest) {
                builder.append(String.format(Locale.US, "%02X", b));
            }
            return builder.toString();
        } catch (PackageManager.NameNotFoundException | NoSuchAlgorithmException e) {
            return null;
        }
    }

    @android.annotation.TargetApi(31)
    private String socModern() {
        String model = Build.SOC_MODEL;
        if (model == null || model.isEmpty()) {
            return null;
        }
        String vendor = Build.SOC_MANUFACTURER;
        return vendor == null || vendor.isEmpty() ? model
                : getString(R.string.about_format_pair, vendor, model);
    }

    private String socInfo() {
        if (Build.VERSION.SDK_INT >= 31) {
            String soc = socModern();
            if (soc != null) {
                return soc;
            }
        }
        return Build.HARDWARE;
    }

    private String thermalText() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        if (power == null || Build.VERSION.SDK_INT < 29) {
            return "—";
        }
        return getString(thermalLabel(power.getCurrentThermalStatus()));
    }

    private static int thermalLabel(int status) {
        switch (status) {
            case PowerManager.THERMAL_STATUS_LIGHT:
                return R.string.about_thermal_light;
            case PowerManager.THERMAL_STATUS_MODERATE:
                return R.string.about_thermal_moderate;
            case PowerManager.THERMAL_STATUS_SEVERE:
                return R.string.about_thermal_severe;
            case PowerManager.THERMAL_STATUS_CRITICAL:
                return R.string.about_thermal_critical;
            case PowerManager.THERMAL_STATUS_EMERGENCY:
                return R.string.about_thermal_emergency;
            case PowerManager.THERMAL_STATUS_SHUTDOWN:
                return R.string.about_thermal_shutdown;
            default:
                return R.string.about_thermal_none;
        }
    }

    private String formatTime(long millis) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                .format(new Date(millis));
    }

    /** APK 体积：1 MB 以上按 MB 展示，不足 1 MB 按 KB 展示。 */
    private String formatSize(long bytes) {
        long kb = Math.max(1, Math.round(bytes / 1024d));
        Locale locale = Locale.getDefault();
        return kb < 1024 ? String.format(locale, "%d KB", kb)
                : String.format(locale, "%.1f MB", kb / 1024d);
    }

    private String formatGb(long bytes) {
        return String.format(Locale.getDefault(), "%.1f", bytes / 1024d / 1024d / 1024d);
    }

    private String formatHz(float hz) {
        int rounded = Math.round(hz);
        return Math.abs(hz - rounded) < 0.05f ? String.valueOf(rounded)
                : String.format(Locale.getDefault(), "%.1f", hz);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
