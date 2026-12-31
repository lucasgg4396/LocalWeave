package com.lucas.localweave;

import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MenuItem;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 指纹解锁二级页：在同一页面内按步骤切换说明、表单与按钮，
 * 不再叠加多层弹窗；中间步骤用左上角返回或系统返回键回到上一步。
 */
public class BiometricSetupActivity extends BaseActivity {
    private static final int STEP_CHOOSE = 0;
    private static final int STEP_NO_PASSWORD = 1;
    private static final int STEP_PASSWORD = 2;
    private static final int STEP_ENROLL = 3;
    private static final int STEP_DISABLE = 4;
    private static final int STEP_DISABLE_PASSWORD = 5;

    private AppSettings settings;
    private BiometricAuthenticator authenticator;

    private TextView message;
    private LinearLayout options;
    private LinearLayout passwordForm;
    private EditText passwordInput;
    private EditText passwordConfirm;
    private EditText passwordHint;
    private TextView formError;
    private ProgressBar progress;
    private Button primary;
    private TextView hint;

    private boolean enabling;
    private boolean fingerprintUnavailable;
    private int step = STEP_CHOOSE;
    private AppPassword.Stored pendingPassword;
    private String pendingHint;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        settings = LocalWeaveApp.get().settings();
        authenticator = new BiometricAuthenticator(this);
        fingerprintUnavailable = !authenticator.isAvailable();
        if (settings.isBiometricEnabled() && fingerprintUnavailable) {
            // 系统指纹被关闭或移除后，残留的开启状态无法再验证，直接置为关闭
            applyDisabledState();
        }
        enabling = !settings.isBiometricEnabled();
        setTitle(enabling ? R.string.biometric_enable_title : R.string.biometric_disable_title);
        setContentView(R.layout.activity_biometric_setup);
        message = findViewById(R.id.biometric_message);
        hint = findViewById(R.id.biometric_hint);
        options = findViewById(R.id.biometric_options);
        passwordForm = findViewById(R.id.biometric_password_form);
        passwordInput = findViewById(R.id.biometric_password_input);
        passwordConfirm = findViewById(R.id.biometric_password_confirm);
        passwordHint = findViewById(R.id.biometric_password_hint);
        formError = findViewById(R.id.biometric_password_error);
        progress = findViewById(R.id.biometric_progress);
        primary = findViewById(R.id.biometric_primary);
        if (enabling) {
            showChooseStep();
        } else {
            showDisableStep();
        }
    }

    /** singleTop 复用栈顶实例时重置流程，避免保留上一次的中间步骤与待写密码。 */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        authenticator.cancel();
        pendingPassword = null;
        pendingHint = null;
        fingerprintUnavailable = !authenticator.isAvailable();
        if (settings.isBiometricEnabled() && fingerprintUnavailable) {
            applyDisabledState();
        }
        enabling = !settings.isBiometricEnabled();
        setTitle(enabling ? R.string.biometric_enable_title : R.string.biometric_disable_title);
        if (enabling) {
            showChooseStep();
        } else {
            showDisableStep();
        }
    }

    private void resetStepViews() {
        options.setVisibility(View.GONE);
        options.removeAllViews();
        passwordForm.setVisibility(View.GONE);
        progress.setVisibility(View.GONE);
        formError.setVisibility(View.GONE);
        primary.setVisibility(View.GONE);
        primary.setEnabled(true);
        hint.setVisibility(fingerprintUnavailable ? View.VISIBLE : View.GONE);
    }

    /** 第一步：选择开启方式。 */
    private void showChooseStep() {
        step = STEP_CHOOSE;
        resetStepViews();
        message.setText(R.string.biometric_choose_prompt);
        options.setVisibility(View.VISIBLE);
        addOptionRow(R.string.biometric_setup_password_option,
                R.string.biometric_setup_password_option_meta, this::showPasswordStep);
        addOptionRow(R.string.biometric_no_password,
                R.string.biometric_setup_no_password_option_meta, this::showNoPasswordStep);
    }

    private void addOptionRow(int title, int summary, Runnable action) {
        View row = getLayoutInflater().inflate(R.layout.item_setting, options, false);
        ((TextView) row.findViewById(R.id.setting_title)).setText(title);
        ((TextView) row.findViewById(R.id.setting_summary)).setText(summary);
        row.findViewById(R.id.setting_chevron).setVisibility(View.VISIBLE);
        if (fingerprintUnavailable) {
            row.setAlpha(0.4f);
        } else {
            row.setOnClickListener(v -> action.run());
        }
        // 行之间补一条左缩进的发丝线，最后一行下面不留多余分隔。
        if (options.getChildCount() > 0) {
            View divider = new View(this);
            divider.setBackgroundResource(R.color.divider);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1,
                    Math.max(1, Math.round(getResources().getDisplayMetrics().density * 0.5f)));
            params.setMarginStart(Math.round(16 * getResources().getDisplayMetrics().density));
            options.addView(divider, params);
        }
        options.addView(row);
    }

    /** 第二步（无密码）：先说明风险，再继续开启。 */
    private void showNoPasswordStep() {
        step = STEP_NO_PASSWORD;
        resetStepViews();
        message.setText(R.string.biometric_no_password_warning);
        primary.setText(R.string.biometric_no_password_continue);
        primary.setVisibility(View.VISIBLE);
        primary.setOnClickListener(v -> startEnrollment(null, null));
    }

    /** 第二步（设置应用密码）：表单与“下一步”按钮合并在同一页。 */
    private void showPasswordStep() {
        step = STEP_PASSWORD;
        resetStepViews();
        message.setText(R.string.biometric_setup_password_title);
        passwordForm.setVisibility(View.VISIBLE);
        passwordConfirm.setVisibility(View.VISIBLE);
        passwordHint.setVisibility(View.VISIBLE);
        passwordInput.setText("");
        passwordConfirm.setText("");
        passwordHint.setText("");
        primary.setText(R.string.next_step);
        primary.setVisibility(View.VISIBLE);
        primary.setOnClickListener(v -> submitPassword());
        // 开启流程：回车依次在 密码 → 确认 → 提示 间推进，最后一项回车直接提交。
        bindEnterAction(passwordInput, EditorInfo.IME_ACTION_NEXT,
                () -> passwordConfirm.requestFocus());
        bindEnterAction(passwordConfirm, EditorInfo.IME_ACTION_NEXT,
                () -> passwordHint.requestFocus());
        bindEnterAction(passwordHint, EditorInfo.IME_ACTION_DONE, this::submitPassword);
        passwordInput.requestFocus();
    }

    private void submitPassword() {
        if (!primary.isEnabled()) {
            return;
        }
        final String value = passwordInput.getText().toString();
        int formatError = AppPassword.formatError(value);
        if (formatError != 0) {
            showFormError(formatError);
            return;
        }
        if (!value.equals(passwordConfirm.getText().toString())) {
            showFormError(R.string.app_password_mismatch);
            return;
        }
        final String hintValue = passwordHint.getText().toString().trim();
        formError.setVisibility(View.GONE);
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final AppPassword.Stored stored = AppPassword.create(value);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        setBusy(false);
                        if (stored == null) {
                            showFormError(R.string.app_password_set_failed);
                            return;
                        }
                        startEnrollment(stored, hintValue);
                    }
                });
            }
        }).start();
    }

    /** 第三步：按压指纹完成开启。 */
    private void startEnrollment(AppPassword.Stored stored, String hintValue) {
        pendingPassword = stored;
        pendingHint = hintValue;
        if (!authenticator.isAvailable()) {
            fingerprintUnavailable = true;
            hint.setVisibility(View.VISIBLE);
            return;
        }
        step = STEP_ENROLL;
        resetStepViews();
        message.setText(R.string.fingerprint_enroll_hint);
        primary.setText(R.string.verify_fingerprint);
        primary.setVisibility(View.VISIBLE);
        primary.setOnClickListener(v -> startEnrollment(pendingPassword, pendingHint));
        authenticator.authenticate(getString(R.string.biometric_enable_title),
                getString(R.string.fingerprint_enroll_hint), new BiometricAuthenticator.Callback() {
                    @Override
                    public void onSuccess() {
                        completeEnable();
                    }

                    @Override
                    public void onCancel() { }

                    @Override
                    public void onFailed() {
                        Toast.makeText(BiometricSetupActivity.this, R.string.biometric_failed,
                                Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void completeEnable() {
        if (pendingPassword != null) {
            AppPassword.persist(settings, pendingPassword, pendingHint);
        }
        settings.setBiometricWithoutPassword(pendingPassword == null);
        settings.setBiometricEnabled(true);
        finish();
    }

    /** 已开启状态下：说明后果后验证身份并关闭。 */
    private void showDisableStep() {
        step = STEP_DISABLE;
        resetStepViews();
        message.setText(R.string.biometric_disable_prompt);
        primary.setText(R.string.biometric_disable_confirm);
        primary.setVisibility(View.VISIBLE);
        primary.setOnClickListener(v -> startDisableVerification());
    }

    private void startDisableVerification() {
        if (authenticator.isAvailable()) {
            authenticator.authenticate(getString(R.string.biometric_disable_title),
                    getString(R.string.disable_biometric_fingerprint_hint),
                    new BiometricAuthenticator.Callback() {
                        @Override
                        public void onSuccess() {
                            completeDisable();
                        }

                        /** 与进入应用一致：取消指纹后若设置了应用密码，可改用密码关闭。 */
                        @Override
                        public void onCancel() {
                            if (settings.hasAppPassword()) {
                                showDisablePasswordStep();
                            }
                        }

                        @Override
                        public void onFailed() {
                            Toast.makeText(BiometricSetupActivity.this, R.string.biometric_failed,
                                    Toast.LENGTH_SHORT).show();
                        }
                    });
            return;
        }
        if (settings.hasAppPassword()) {
            showDisablePasswordStep();
            return;
        }
        completeDisable();
    }

    private void showDisablePasswordStep() {
        step = STEP_DISABLE_PASSWORD;
        resetStepViews();
        message.setText(R.string.disable_biometric_password_hint);
        passwordForm.setVisibility(View.VISIBLE);
        passwordConfirm.setVisibility(View.GONE);
        passwordHint.setVisibility(View.GONE);
        passwordInput.setText("");
        primary.setText(R.string.biometric_disable_confirm);
        primary.setVisibility(View.VISIBLE);
        primary.setOnClickListener(v -> submitDisablePassword());
        // 关闭流程只有一个输入框，回车直接提交验证。
        bindEnterAction(passwordInput, EditorInfo.IME_ACTION_DONE, this::submitDisablePassword);
        passwordInput.requestFocus();
    }

    private void submitDisablePassword() {
        if (!primary.isEnabled()) {
            return;
        }
        final String value = passwordInput.getText().toString();
        if (value.isEmpty()) {
            showFormError(R.string.app_password_required);
            return;
        }
        formError.setVisibility(View.GONE);
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean accepted = AppPassword.verify(settings, value);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        setBusy(false);
                        if (accepted) {
                            completeDisable();
                        } else {
                            showDisablePasswordError();
                        }
                    }
                });
            }
        }).start();
    }

    private void completeDisable() {
        applyDisabledState();
        finish();
    }

    /** 将指纹解锁状态置为关闭，并清除已保存的应用密码。 */
    private void applyDisabledState() {
        settings.clearAppPassword();
        settings.setBiometricWithoutPassword(false);
        settings.setBiometricEnabled(false);
    }

    private void setBusy(boolean busy) {
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        primary.setEnabled(!busy);
        passwordInput.setEnabled(!busy);
        passwordConfirm.setEnabled(!busy);
        passwordHint.setEnabled(!busy);
    }

    private void showFormError(int messageRes) {
        formError.setText(messageRes);
        formError.setVisibility(View.VISIBLE);
    }

    /** 密码错误时同步展示密码提示，帮助用户回忆（与解锁页行为一致）。 */
    private void showDisablePasswordError() {
        passwordInput.setText("");
        StringBuilder error = new StringBuilder(getString(R.string.app_password_wrong));
        String hint = settings.getAppPasswordHint();
        if (hint != null && !hint.isEmpty()) {
            error.append('\n').append(getString(R.string.password_hint_format, hint));
        }
        formError.setText(error);
        formError.setVisibility(View.VISIBLE);
    }

    /** 输入完成后键盘上的回车/确认键直接执行对应动作，无需再点按钮。 */
    private void bindEnterAction(EditText field, int imeOptions, Runnable action) {
        field.setImeOptions(imeOptions);
        field.setOnEditorActionListener((v, actionId, event) -> {
            boolean triggered = actionId == EditorInfo.IME_ACTION_DONE
                    || actionId == EditorInfo.IME_ACTION_GO
                    || actionId == EditorInfo.IME_ACTION_NEXT
                    || (event != null && event.getAction() == KeyEvent.ACTION_DOWN
                        && event.getKeyCode() == KeyEvent.KEYCODE_ENTER);
            if (triggered) {
                action.run();
                return true;
            }
            return false;
        });
    }

    @Override
    protected void onPause() {
        authenticator.cancel();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            handleBack();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /** 中间步骤的系统返回与“返回上一步”按钮一致；初始步骤才退出页面。 */
    private void handleBack() {
        switch (step) {
            case STEP_PASSWORD:
            case STEP_NO_PASSWORD:
                showChooseStep();
                break;
            case STEP_ENROLL:
                if (pendingPassword == null) {
                    showNoPasswordStep();
                } else {
                    showPasswordStep();
                }
                break;
            case STEP_DISABLE_PASSWORD:
                showDisableStep();
                break;
            default:
                finish();
                break;
        }
    }

    /** 供设置页判断是否需要刷新。 */
    public static Intent intent(android.content.Context context) {
        return new Intent(context, BiometricSetupActivity.class);
    }
}
