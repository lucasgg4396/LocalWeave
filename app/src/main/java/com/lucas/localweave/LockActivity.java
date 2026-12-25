package com.lucas.localweave;

import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

public class LockActivity extends BaseActivity {
    private BiometricAuthenticator authenticator;
    private AppSettings settings;
    private Button fingerprintButton;
    private View passwordSection;
    private EditText passwordInput;
    private Button passwordButton;
    private ProgressBar passwordProgress;
    private TextView passwordError;
    private TextView passwordHint;
    private boolean authenticateOnResume = true;
    private boolean verifying;
    /** 无密码模式：只验证指纹，指纹不可用时直接放行。 */
    private boolean passwordless;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.unlock);
        setContentView(R.layout.activity_lock);
        settings = LocalWeaveApp.get().settings();
        authenticator = new BiometricAuthenticator(this);
        fingerprintButton = findViewById(R.id.unlock_fingerprint);
        passwordSection = findViewById(R.id.password_section);
        passwordInput = findViewById(R.id.unlock_password);
        passwordButton = findViewById(R.id.unlock_password_button);
        passwordProgress = findViewById(R.id.unlock_password_progress);
        passwordError = findViewById(R.id.unlock_password_error);
        passwordHint = findViewById(R.id.unlock_password_hint);
        fingerprintButton.setOnClickListener(v -> authenticate());
        passwordButton.setOnClickListener(v -> submitPassword());
        // 输入完成后键盘回车/确认键直接解锁，无需再点“用密码解锁”。
        passwordInput.setOnEditorActionListener((v, actionId, event) -> {
            boolean triggered = actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getAction() == KeyEvent.ACTION_DOWN
                        && event.getKeyCode() == KeyEvent.KEYCODE_ENTER);
            if (triggered) {
                submitPassword();
                return true;
            }
            return false;
        });
        passwordless = settings.isBiometricEnabled() && !settings.hasAppPassword();
        if (passwordless) {
            passwordSection.setVisibility(View.GONE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!LocalWeaveApp.get().isLockRequired()) {
            finish();
            return;
        }
        if (authenticateOnResume) {
            authenticateOnResume = false;
            authenticate();
        }
    }

    private void authenticate() {
        if (!authenticator.isAvailable()) {
            if (passwordless) {
                // 无密码模式下指纹不可用时按设计直接放行，避免用户被挡在应用外。
                unlock();
                return;
            }
            Toast.makeText(this, R.string.biometric_unavailable, Toast.LENGTH_SHORT).show();
            showPasswordSection();
            return;
        }
        authenticator.authenticate(getString(R.string.biometric_unlock),
                getString(R.string.fingerprint_unlock_hint), new BiometricAuthenticator.Callback() {
                    @Override
                    public void onSuccess() {
                        unlock();
                    }

                    /** 取消指纹后进入应用密码验证；无密码模式下只保留指纹按钮。 */
                    @Override
                    public void onCancel() {
                        if (!passwordless) {
                            showPasswordSection();
                        }
                    }

                    @Override
                    public void onFailed() {
                        Toast.makeText(LockActivity.this, R.string.biometric_failed,
                                Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void showPasswordSection() {
        if (passwordSection.getVisibility() == View.VISIBLE) {
            return;
        }
        passwordSection.setVisibility(View.VISIBLE);
        passwordInput.requestFocus();
    }

    private void submitPassword() {
        if (verifying) {
            return;
        }
        final String password = passwordInput.getText().toString();
        if (password.isEmpty()) {
            showError(R.string.app_password_required);
            return;
        }
        if (!settings.hasAppPassword()) {
            showError(R.string.app_password_missing);
            return;
        }
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean accepted = AppPassword.verify(settings, password);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        setBusy(false);
                        if (accepted) {
                            unlock();
                        } else {
                            onWrongPassword();
                        }
                    }
                });
            }
        }).start();
    }

    /** 校验期间禁用输入与按钮，避免重复提交或中途取消造成状态冲突。 */
    private void setBusy(boolean busy) {
        verifying = busy;
        passwordProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        passwordButton.setEnabled(!busy);
        passwordInput.setEnabled(!busy);
        fingerprintButton.setEnabled(!busy);
    }

    private void onWrongPassword() {
        passwordInput.setText("");
        showError(R.string.app_password_wrong);
        String hint = settings.getAppPasswordHint();
        if (hint != null && !hint.isEmpty()) {
            passwordHint.setText(getString(R.string.password_hint_format, hint));
            passwordHint.setVisibility(View.VISIBLE);
        }
    }

    private void showError(int message) {
        passwordError.setText(message);
        passwordError.setVisibility(View.VISIBLE);
    }

    private void unlock() {
        LocalWeaveApp.get().unlock();
        finish();
    }

    @Override
    protected void onPause() {
        authenticator.cancel();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        moveTaskToBack(true);
    }
}
