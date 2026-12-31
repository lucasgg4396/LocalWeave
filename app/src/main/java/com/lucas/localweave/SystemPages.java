package com.lucas.localweave;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 系统页面入口表：「系统页面」列表与主页快捷项共用同一份定义，
 * 避免两处各写一套跳转，也保证快捷项与列表项的落点永远一致。
 */
public final class SystemPages {
    /** 系统设置内部参数：交给目标页一个 key，让它自己滚动并高亮该项（AOSP Settings 通用）。 */
    private static final String EXTRA_SHOW_FRAGMENT_ARGS = ":settings:show_fragment_args";
    private static final String EXTRA_HIGHLIGHT_KEY = ":settings:fragment_args_key";
    /** 开发者选项里「无线调试」的 preference key，取自 Settings.apk 的 development_settings.xml。 */
    private static final String KEY_WIRELESS_DEBUGGING = "toggle_adb_wireless";

    /** 单条入口：key 用于持久化主页快捷项，标题与副标题随当前界面语言。 */
    public static final class Entry {
        public final String key;
        public final int title;
        public final CharSequence summary;
        private final Runnable action;

        Entry(String key, int title, CharSequence summary, Runnable action) {
            this.key = key;
            this.title = title;
            this.summary = summary;
            this.action = action;
        }

        public void open() {
            action.run();
        }
    }

    private SystemPages() {
    }

    /** 全部入口，顺序即「系统页面」列表的展示顺序。 */
    public static List<Entry> all(Activity activity) {
        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry("settings", R.string.system_entry_settings, null,
                () -> openAction(activity, Settings.ACTION_SETTINGS)));
        entries.add(new Entry("device_info", R.string.system_entry_device_info,
                activity.getString(R.string.about_format_android, Build.VERSION.RELEASE,
                        Build.VERSION.SDK_INT),
                () -> openAction(activity, Settings.ACTION_DEVICE_INFO_SETTINGS)));
        entries.add(new Entry("debugging", hasWirelessDebugging()
                ? R.string.system_entry_wireless_debugging : R.string.system_entry_usb_debugging,
                null, () -> openDebuggingSettings(activity)));
        entries.add(new Entry("developer", R.string.system_entry_developer, null,
                () -> openAction(activity, Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)));
        entries.add(new Entry("display", R.string.system_entry_display, null,
                () -> openAction(activity, Settings.ACTION_DISPLAY_SETTINGS)));
        entries.add(new Entry("sound", R.string.system_entry_sound, null,
                () -> openAction(activity, Settings.ACTION_SOUND_SETTINGS)));
        entries.add(new Entry("battery", R.string.system_entry_battery, null,
                () -> openAction(activity, Settings.ACTION_BATTERY_SAVER_SETTINGS)));
        entries.add(new Entry("storage", R.string.system_entry_storage, null,
                () -> openAction(activity, Settings.ACTION_INTERNAL_STORAGE_SETTINGS)));
        entries.add(new Entry("locale", R.string.system_entry_locale, null,
                () -> openLanguageSettings(activity)));
        entries.add(new Entry("security", R.string.system_entry_security, null,
                () -> openAction(activity, Settings.ACTION_SECURITY_SETTINGS)));
        entries.add(new Entry("location", R.string.system_entry_location, null,
                () -> openAction(activity, Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
        entries.add(new Entry("accessibility", R.string.system_entry_accessibility, null,
                () -> openAction(activity, Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        return entries;
    }

    /** 按 key 找回入口；配置里残留已下线的 key 时返回 null，调用方直接跳过。 */
    public static Entry find(Activity activity, String key) {
        for (Entry entry : all(activity)) {
            if (entry.key.equals(key)) {
                return entry;
            }
        }
        return null;
    }

    private static boolean hasWirelessDebugging() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R;
    }

    private static void openAction(Activity activity, String action) {
        open(activity, new Intent(action));
    }

    /** 部分机型裁掉了目标页面，跳转失败时回退到系统设置主页，避免点击无反应。 */
    private static void open(Activity activity, Intent intent) {
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            openMainSettings(activity);
        }
    }

    private static void openMainSettings(Activity activity) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(activity, R.string.system_settings_unavailable, Toast.LENGTH_SHORT)
                    .show();
        }
    }

    /**
     * 定位参数不是系统 API，是 AOSP Settings 内部的 Intent 约定，厂商可忽略，没有任何版本保证：
     * 实测 HyperOS 只认顶层 key 字符串，AOSP 新版走 fragment args，两者都传。
     * Android 11 起开发者选项里有「无线调试」，直接定位到它；更低版本的 Settings 没有这套参数，先提示再打开首屏。
     */
    private static void openDebuggingSettings(Activity activity) {
        if (!hasWirelessDebugging()) {
            showLocateUnavailableDialog(activity);
            return;
        }
        String key = KEY_WIRELESS_DEBUGGING;
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
        Bundle args = new Bundle();
        args.putString(EXTRA_HIGHLIGHT_KEY, key);
        intent.putExtra(EXTRA_SHOW_FRAGMENT_ARGS, args);
        intent.putExtra(EXTRA_HIGHLIGHT_KEY, key);
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            openAction(activity, Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
        }
    }

    /** Android 10 及以下的 Settings 没有定位参数，只能打开开发者选项首屏，先说清楚再跳。 */
    private static void showLocateUnavailableDialog(Activity activity) {
        new AlertDialog.Builder(activity)
                .setTitle(R.string.debug_locate_unavailable_title)
                .setMessage(R.string.debug_locate_unavailable_message)
                .setPositiveButton(R.string.debug_locate_open_developer,
                        (dialog, which) -> openAction(activity,
                                Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * 语言与输入法：ACTION_LOCALE_SETTINGS 在部分 ROM（如 MIUI）上只落到语言选择列表，
     * 没有输入法入口；改走 ACTION_INPUT_METHOD_SETTINGS，才能拿到语言 + 输入法 + 键盘设置的完整页面。
     */
    private static void openLanguageSettings(Activity activity) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException e) {
            openAction(activity, Settings.ACTION_LOCALE_SETTINGS);
        }
    }
}
