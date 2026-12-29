package com.lucas.localweave;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/** 持有全局设置，并在应用进入后台后执行自动锁定。 */
public class LocalWeaveApp extends Application implements Application.ActivityLifecycleCallbacks {
    private static LocalWeaveApp instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private AppSettings settings;
    private int startedActivities;
    private boolean locked;

    private final Runnable autoLockRunnable = new Runnable() {
        @Override
        public void run() {
            if (startedActivities == 0 && settings.isBiometricEnabled()) {
                locked = true;
            }
        }
    };

    public static LocalWeaveApp get() {
        return instance;
    }

    public AppSettings settings() {
        return settings;
    }

    public boolean isLockRequired() {
        return settings.isBiometricEnabled() && locked;
    }

    public void unlock() {
        locked = false;
        handler.removeCallbacks(autoLockRunnable);
    }

    /** 是否有界面处于启动状态：共享服务用它判断应用是否退到了后台。 */
    public boolean isInForeground() {
        return startedActivities > 0;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        settings = new AppSettings(this);
        settings.clearLegacyPassword();
        // 早期版本只记录了指纹开关、没有应用密码，无法在指纹不可用时解锁，
        // 因此关闭该开关并要求重新启用；用户主动选择“无密码开启”时不干预。
        if (settings.isBiometricEnabled() && !settings.hasAppPassword()
                && !settings.isBiometricWithoutPassword()) {
            settings.setBiometricEnabled(false);
        }
        locked = settings.isBiometricEnabled();
        registerActivityLifecycleCallbacks(this);
    }

    private void scheduleAutoLock() {
        handler.removeCallbacks(autoLockRunnable);
        if (!settings.isBiometricEnabled() || locked) {
            return;
        }
        int seconds = settings.getAutoLockSeconds();
        if (seconds == AppSettings.AUTO_LOCK_NEVER) {
            return;
        }
        if (seconds == AppSettings.AUTO_LOCK_IMMEDIATE) {
            handler.post(autoLockRunnable);
        } else {
            handler.postDelayed(autoLockRunnable, seconds * 1000L);
        }
    }

    @Override
    public void onActivityStarted(Activity activity) {
        startedActivities++;
        handler.removeCallbacks(autoLockRunnable);
    }

    @Override
    public void onActivityStopped(Activity activity) {
        startedActivities--;
        if (startedActivities == 0) {
            scheduleAutoLock();
        }
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityResumed(Activity activity) { }
    @Override public void onActivityPaused(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    @Override public void onActivityDestroyed(Activity activity) { }
}
