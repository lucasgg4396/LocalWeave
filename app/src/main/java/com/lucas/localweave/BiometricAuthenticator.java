package com.lucas.localweave;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.hardware.biometrics.BiometricPrompt;
import android.hardware.fingerprint.FingerprintManager;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;

/** API 28+ 使用系统生物识别弹窗，API 24-27 使用指纹兼容实现。 */
public final class BiometricAuthenticator {
    public interface Callback {
        void onSuccess();
        void onCancel();
        void onFailed();
    }

    private final Activity activity;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private CancellationSignal cancellationSignal;
    private AlertDialog legacyDialog;
    private Callback activeCallback;
    private boolean finished = true;

    public BiometricAuthenticator(Activity activity) {
        this.activity = activity;
    }

    public boolean isAvailable() {
        PackageManager packageManager = activity.getPackageManager();
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)) {
            return false;
        }
        KeyguardManager keyguardManager =
                (KeyguardManager) activity.getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguardManager == null || !keyguardManager.isDeviceSecure()) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= 29) {
            return isAvailableModern();
        }
        FingerprintManager manager = fingerprintManager();
        return manager != null && manager.isHardwareDetected() && manager.hasEnrolledFingerprints();
    }

    @android.annotation.TargetApi(29)
    private boolean isAvailableModern() {
        android.hardware.biometrics.BiometricManager manager = activity.getSystemService(
                android.hardware.biometrics.BiometricManager.class);
        return manager != null && manager.canAuthenticate()
                == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS;
    }

    public void authenticate(String title, String subtitle, Callback callback) {
        cancel();
        activeCallback = callback;
        finished = false;
        if (Build.VERSION.SDK_INT >= 28) {
            authenticateModern(title, subtitle);
        } else {
            authenticateLegacy(title, subtitle);
        }
    }

    @android.annotation.TargetApi(28)
    private void authenticateModern(String title, String subtitle) {
        BiometricPrompt prompt = new BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButton(activity.getString(android.R.string.cancel),
                        activity.getMainExecutor(), new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                completeCancel();
                            }
                        })
                .build();
        cancellationSignal = new CancellationSignal();
        try {
            prompt.authenticate(cancellationSignal, activity.getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationError(int errorCode, CharSequence errString) {
                            completeCancel();
                        }

                        @Override
                        public void onAuthenticationFailed() {
                            fail();
                        }

                        @Override
                        public void onAuthenticationSucceeded(
                                BiometricPrompt.AuthenticationResult result) {
                            completeSuccess();
                        }
                    });
        } catch (RuntimeException e) {
            completeCancel();
        }
    }

    @SuppressWarnings("deprecation")
    private void authenticateLegacy(String title, String subtitle) {
        final FingerprintManager manager = fingerprintManager();
        if (manager == null || activity.isFinishing()) {
            completeCancel();
            return;
        }
        legacyDialog = new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(subtitle)
                .setNegativeButton(android.R.string.cancel,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                completeCancel();
                            }
                        })
                .create();
        legacyDialog.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(DialogInterface dialog) {
                completeCancel();
            }
        });
        legacyDialog.show();
        cancellationSignal = new CancellationSignal();
        try {
            manager.authenticate(null, cancellationSignal, 0,
                    new FingerprintManager.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(
                                FingerprintManager.AuthenticationResult result) {
                            completeSuccess();
                        }

                        @Override
                        public void onAuthenticationFailed() {
                            fail();
                        }

                        @Override
                        public void onAuthenticationError(int errorCode, CharSequence errString) {
                            completeCancel();
                        }
                    }, mainHandler);
        } catch (RuntimeException e) {
            completeCancel();
        }
    }

    public void cancel() {
        if (!finished) {
            completeCancel();
        } else {
            cleanup();
        }
    }

    private void completeSuccess() {
        if (finished) {
            return;
        }
        finished = true;
        Callback callback = activeCallback;
        cleanup();
        if (callback != null) {
            callback.onSuccess();
        }
    }

    private void completeCancel() {
        if (finished) {
            return;
        }
        finished = true;
        Callback callback = activeCallback;
        cleanup();
        if (callback != null) {
            callback.onCancel();
        }
    }

    private void fail() {
        if (!finished && activeCallback != null) {
            activeCallback.onFailed();
        }
    }

    private void cleanup() {
        if (cancellationSignal != null) {
            cancellationSignal.cancel();
            cancellationSignal = null;
        }
        if (legacyDialog != null) {
            try {
                legacyDialog.dismiss();
            } catch (RuntimeException ignored) {
                // Activity 已销毁时无需继续展示兼容弹窗。
            }
            legacyDialog = null;
        }
        activeCallback = null;
    }

    @SuppressWarnings("deprecation")
    private FingerprintManager fingerprintManager() {
        return (FingerprintManager) activity.getSystemService(Context.FINGERPRINT_SERVICE);
    }
}
