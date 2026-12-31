package com.lucas.localweave;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;

/** 仅保存非敏感的应用配置。 */
public final class AppSettings {
    public static final String APPEARANCE_SYSTEM = "system";
    public static final String APPEARANCE_LIGHT = "light";
    public static final String APPEARANCE_DARK = "dark";

    public static final String LANGUAGE_SYSTEM = "system";
    public static final String LANGUAGE_ENGLISH = "en";
    public static final String LANGUAGE_CHINESE = "zh-CN";

    public static final int AUTO_LOCK_IMMEDIATE = 0;
    public static final int AUTO_LOCK_NEVER = -1;

    /** 共享退到后台后继续保活的时长（分钟），0 表示不限制。 */
    public static final int KEEP_ALIVE_UNLIMITED = 0;

    /** FTP 默认端口：21 需要 root，普通应用改用 2121。 */
    public static final int DEFAULT_FTP_PORT = 2121;
    /** 网页共享默认端口，供浏览器与 Windows「网络」里的入口使用。 */
    public static final int DEFAULT_WEB_PORT = 8080;

    private static final String PREFS = "app_settings";
    private static final String KEY_FTP_PORT = "ftp_port";
    private static final String KEY_WEB_PORT = "web_port";
    private static final String KEY_DEVICE_UUID = "device_uuid";
    private static final String KEY_SHARE_ROOT = "share_root";
    private static final String KEY_WRITABLE_TOPS = "writable_tops";
    private static final String KEY_WRITE_ALL_ROOTS = "write_all_roots";
    /** 旧版本的全局写入开关，仅用于升级迁移。 */
    private static final String KEY_WRITE_ALL = "write_all_enabled";
    /** 旧版本给“共享目录本身”用的占位名。 */
    private static final String LEGACY_ROOT_KEY = "@root";
    private static final String KEY_APPEARANCE = "appearance";
    private static final String KEY_LANGUAGE = "language";
    private static final String KEY_AUTO_LOCK_SECONDS = "auto_lock_seconds";
    private static final String KEY_CLIPBOARD_SECONDS = "clipboard_seconds";
    private static final String KEY_KEEP_ALIVE_MINUTES = "keep_alive_minutes";
    private static final String KEY_SCREENSHOT_PROTECTION = "screenshot_protection";
    private static final String KEY_SHOW_HIDDEN_FILES = "show_hidden_files";
    private static final String KEY_BIOMETRIC_ENABLED = "biometric_enabled";
    private static final String KEY_BIOMETRIC_WITHOUT_PASSWORD = "biometric_without_password";
    private static final String KEY_APP_PASSWORD_HASH = "app_password_hash";
    private static final String KEY_APP_PASSWORD_SALT = "app_password_salt";
    private static final String KEY_APP_PASSWORD_ITERATIONS = "app_password_iterations";
    private static final String KEY_APP_PASSWORD_HINT = "app_password_hint";
    private static final String KEY_HOME_SHORTCUTS = "home_shortcuts";

    private final SharedPreferences preferences;

    public AppSettings(Context context) {
        preferences = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public String getAppearance() {
        return preferences.getString(KEY_APPEARANCE, APPEARANCE_SYSTEM);
    }

    public int getFtpPort() {
        return preferences.getInt(KEY_FTP_PORT, DEFAULT_FTP_PORT);
    }

    public void setFtpPort(int port) {
        preferences.edit().putInt(KEY_FTP_PORT, port).apply();
    }

    public int getWebPort() {
        return preferences.getInt(KEY_WEB_PORT, DEFAULT_WEB_PORT);
    }

    public void setWebPort(int port) {
        preferences.edit().putInt(KEY_WEB_PORT, port).apply();
    }

    /** 局域网发现用的设备标识：首次生成后保持稳定，不使用系统硬件标识。 */
    public String getDeviceUuid() {
        String value = preferences.getString(KEY_DEVICE_UUID, null);
        if (value == null || value.isEmpty()) {
            value = java.util.UUID.randomUUID().toString();
            preferences.edit().putString(KEY_DEVICE_UUID, value).apply();
        }
        return value;
    }

    /** 共享根目录，默认整块内部存储；读取不到时退回应用外部目录。 */
    public String getShareRoot() {
        String fallback = android.os.Environment.getExternalStorageDirectory().getAbsolutePath();
        String value = preferences.getString(KEY_SHARE_ROOT, fallback);
        return value == null || value.isEmpty() ? fallback : value;
    }

    public void setShareRoot(String path) {
        preferences.edit().putString(KEY_SHARE_ROOT, path).apply();
    }

    /**
     * 允许从电脑写入的 key 集合（共享根绝对路径 + 一级文件夹名，根自身以结尾斜杠区分）。
     * 早期版本只存纯名字，这里检测到旧格式时按当前共享根一次性迁移。
     */
    public java.util.Set<String> getWritableTops() {
        java.util.Set<String> stored = readWritableTops();
        boolean legacy = false;
        for (String value : stored) {
            if (!value.startsWith("/")) {
                legacy = true;
                break;
            }
        }
        if (!legacy) {
            return stored;
        }
        String root = trimSlash(getShareRoot());
        java.util.Set<String> migrated = new java.util.LinkedHashSet<>();
        for (String value : stored) {
            migrated.add(LEGACY_ROOT_KEY.equals(value) ? root + "/" : root + "/" + value);
        }
        setWritableTops(migrated);
        return migrated;
    }

    private java.util.Set<String> readWritableTops() {
        java.util.Set<String> stored =
                preferences.getStringSet(KEY_WRITABLE_TOPS, java.util.Collections.emptySet());
        return stored == null ? new java.util.LinkedHashSet<>() : new java.util.LinkedHashSet<>(stored);
    }

    private static String trimSlash(String path) {
        String value = path;
        while (value.length() > 1 && value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    public void setWritableTops(java.util.Set<String> tops) {
        preferences.edit()
                .putStringSet(KEY_WRITABLE_TOPS, new java.util.LinkedHashSet<>(tops))
                .apply();
    }

    /** 写入总开关：按共享根分别保存，切换共享目录时各自独立、不会互相穿透。 */
    public boolean isWriteAllEnabled() {
        return isWriteAllEnabled(new File(getShareRoot()));
    }

    public boolean isWriteAllEnabled(File root) {
        return readWriteAllRoots().contains(rootKeyOf(root.getAbsolutePath()));
    }

    public void setWriteAllEnabled(boolean enabled) {
        String key = rootKeyOf(getShareRoot());
        java.util.Set<String> roots = readWriteAllRoots();
        boolean changed = enabled ? roots.add(key) : roots.remove(key);
        if (changed) {
            preferences.edit()
                    .putStringSet(KEY_WRITE_ALL_ROOTS, new java.util.LinkedHashSet<>(roots))
                    .apply();
        }
    }

    private java.util.Set<String> readWriteAllRoots() {
        java.util.Set<String> stored =
                preferences.getStringSet(KEY_WRITE_ALL_ROOTS, java.util.Collections.emptySet());
        java.util.Set<String> result = stored == null
                ? new java.util.LinkedHashSet<>() : new java.util.LinkedHashSet<>(stored);
        // 旧版本只存一个全局布尔，升级时并入当前共享根。
        if (preferences.contains(KEY_WRITE_ALL)) {
            if (preferences.getBoolean(KEY_WRITE_ALL, false)) {
                result.add(rootKeyOf(getShareRoot()));
                preferences.edit()
                        .putStringSet(KEY_WRITE_ALL_ROOTS, new java.util.LinkedHashSet<>(result))
                        .apply();
            }
            preferences.edit().remove(KEY_WRITE_ALL).apply();
        }
        return result;
    }

    private static String rootKeyOf(String path) {
        return trimSlash(path) + "/";
    }

    public void setAppearance(String value) {
        preferences.edit().putString(KEY_APPEARANCE, value).apply();
    }

    public String getLanguage() {
        return preferences.getString(KEY_LANGUAGE, LANGUAGE_SYSTEM);
    }

    public void setLanguage(String value) {
        preferences.edit().putString(KEY_LANGUAGE, value).apply();
    }

    public int getAutoLockSeconds() {
        return preferences.getInt(KEY_AUTO_LOCK_SECONDS, 60);
    }

    public void setAutoLockSeconds(int seconds) {
        preferences.edit().putInt(KEY_AUTO_LOCK_SECONDS, seconds).apply();
    }

    public int getClipboardSeconds() {
        return preferences.getInt(KEY_CLIPBOARD_SECONDS, 30);
    }

    public void setClipboardSeconds(int seconds) {
        preferences.edit().putInt(KEY_CLIPBOARD_SECONDS, seconds).apply();
    }

    public int getKeepAliveMinutes() {
        return preferences.getInt(KEY_KEEP_ALIVE_MINUTES, KEEP_ALIVE_UNLIMITED);
    }

    public void setKeepAliveMinutes(int minutes) {
        preferences.edit().putInt(KEY_KEEP_ALIVE_MINUTES, minutes).apply();
    }

    /** 保活时长对应的文案资源，未知值按“不限制”处理。 */
    public static int keepAliveLabelRes(int minutes) {
        switch (minutes) {
            case 30:
                return R.string.keep_alive_30_minutes;
            case 60:
                return R.string.keep_alive_1_hour;
            case 120:
                return R.string.keep_alive_2_hours;
            case 180:
                return R.string.keep_alive_3_hours;
            default:
                return R.string.keep_alive_unlimited;
        }
    }

    public boolean isScreenshotProtectionEnabled() {
        return preferences.getBoolean(KEY_SCREENSHOT_PROTECTION, false);
    }

    /** 浏览远端 FTP 时是否显示以点开头的隐藏文件，与安卓文件管理器一致默认关闭。 */
    public boolean isShowHiddenFiles() {
        return preferences.getBoolean(KEY_SHOW_HIDDEN_FILES, false);
    }

    public void setShowHiddenFiles(boolean enabled) {
        preferences.edit().putBoolean(KEY_SHOW_HIDDEN_FILES, enabled).apply();
    }

    public void setScreenshotProtectionEnabled(boolean enabled) {
        preferences.edit().putBoolean(KEY_SCREENSHOT_PROTECTION, enabled).apply();
    }

    public boolean isBiometricEnabled() {
        return preferences.getBoolean(KEY_BIOMETRIC_ENABLED, false);
    }

    public void setBiometricEnabled(boolean enabled) {
        preferences.edit().putBoolean(KEY_BIOMETRIC_ENABLED, enabled).apply();
    }

    /** 用户选择“无密码开启”时指纹解锁不依赖应用密码。 */
    public boolean isBiometricWithoutPassword() {
        return preferences.getBoolean(KEY_BIOMETRIC_WITHOUT_PASSWORD, false);
    }

    public void setBiometricWithoutPassword(boolean value) {
        preferences.edit().putBoolean(KEY_BIOMETRIC_WITHOUT_PASSWORD, value).apply();
    }

    public boolean hasAppPassword() {
        return preferences.contains(KEY_APP_PASSWORD_HASH)
                && preferences.contains(KEY_APP_PASSWORD_SALT)
                && preferences.getInt(KEY_APP_PASSWORD_ITERATIONS, 0) > 0;
    }

    public String getAppPasswordHash() {
        return preferences.getString(KEY_APP_PASSWORD_HASH, null);
    }

    public String getAppPasswordSalt() {
        return preferences.getString(KEY_APP_PASSWORD_SALT, null);
    }

    public int getAppPasswordIterations() {
        return preferences.getInt(KEY_APP_PASSWORD_ITERATIONS, 0);
    }

    /** 密码提示仅用于帮助用户回忆，非敏感信息。 */
    public String getAppPasswordHint() {
        return preferences.getString(KEY_APP_PASSWORD_HINT, null);
    }

    public void setAppPassword(String hash, String salt, int iterations, String hint) {
        android.content.SharedPreferences.Editor editor = preferences.edit()
                .putString(KEY_APP_PASSWORD_HASH, hash)
                .putString(KEY_APP_PASSWORD_SALT, salt)
                .putInt(KEY_APP_PASSWORD_ITERATIONS, iterations);
        if (hint == null || hint.isEmpty()) {
            editor.remove(KEY_APP_PASSWORD_HINT);
        } else {
            editor.putString(KEY_APP_PASSWORD_HINT, hint);
        }
        editor.apply();
    }

    public void clearAppPassword() {
        preferences.edit()
                .remove(KEY_APP_PASSWORD_HASH)
                .remove(KEY_APP_PASSWORD_SALT)
                .remove(KEY_APP_PASSWORD_ITERATIONS)
                .remove(KEY_APP_PASSWORD_HINT)
                .apply();
    }

    /** 清理旧版本遗留的备用密码字段（已更名为应用密码）。 */
    public void clearLegacyPassword() {
        if (!preferences.contains("fallback_password_hash")
                && !preferences.contains("fallback_password_salt")
                && !preferences.contains("fallback_password_iterations")) {
            return;
        }
        preferences.edit()
                .remove("fallback_password_hash")
                .remove("fallback_password_salt")
                .remove("fallback_password_iterations")
                .apply();
    }

    /** 清空全部配置，用于“忘记密码”后的重置。 */
    public void clearAll() {
        preferences.edit().clear().apply();
    }

    /** 主页快捷项：按添加顺序保存系统页面入口的稳定 key。 */
    public java.util.List<String> getHomeShortcuts() {
        String raw = preferences.getString(KEY_HOME_SHORTCUTS, "");
        java.util.List<String> keys = new java.util.ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return keys;
        }
        for (String key : raw.split(",")) {
            if (!key.isEmpty() && !keys.contains(key)) {
                keys.add(key);
            }
        }
        return keys;
    }

    /** 返回 false 表示该入口已经在主页，调用方据此提示而不重复添加。 */
    public boolean addHomeShortcut(String key) {
        java.util.List<String> keys = getHomeShortcuts();
        if (keys.contains(key)) {
            return false;
        }
        keys.add(key);
        saveHomeShortcuts(keys);
        return true;
    }

    public void removeHomeShortcut(String key) {
        java.util.List<String> keys = getHomeShortcuts();
        if (keys.remove(key)) {
            saveHomeShortcuts(keys);
        }
    }

    private void saveHomeShortcuts(java.util.List<String> keys) {
        preferences.edit()
                .putString(KEY_HOME_SHORTCUTS, android.text.TextUtils.join(",", keys))
                .apply();
    }
}
