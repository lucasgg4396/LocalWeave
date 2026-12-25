package com.lucas.localweave;

import android.content.Context;
import android.content.SharedPreferences;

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

    private static final String PREFS = "app_settings";
    private static final String KEY_APPEARANCE = "appearance";
    private static final String KEY_LANGUAGE = "language";
    private static final String KEY_AUTO_LOCK_SECONDS = "auto_lock_seconds";
    private static final String KEY_CLIPBOARD_SECONDS = "clipboard_seconds";
    private static final String KEY_SCREENSHOT_PROTECTION = "screenshot_protection";
    private static final String KEY_BIOMETRIC_ENABLED = "biometric_enabled";
    private static final String KEY_BIOMETRIC_WITHOUT_PASSWORD = "biometric_without_password";
    private static final String KEY_APP_PASSWORD_HASH = "app_password_hash";
    private static final String KEY_APP_PASSWORD_SALT = "app_password_salt";
    private static final String KEY_APP_PASSWORD_ITERATIONS = "app_password_iterations";
    private static final String KEY_APP_PASSWORD_HINT = "app_password_hint";

    private final SharedPreferences preferences;

    public AppSettings(Context context) {
        preferences = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public String getAppearance() {
        return preferences.getString(KEY_APPEARANCE, APPEARANCE_SYSTEM);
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

    public boolean isScreenshotProtectionEnabled() {
        return preferences.getBoolean(KEY_SCREENSHOT_PROTECTION, false);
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
}
