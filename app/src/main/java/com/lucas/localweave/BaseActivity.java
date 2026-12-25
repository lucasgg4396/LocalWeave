package com.lucas.localweave;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.util.Locale;

public abstract class BaseActivity extends Activity {
    private static final String TAG_ACTION_BAR_DIVIDER = "action_bar_divider";
    private String appliedAppearance;
    private String appliedLanguage;

    @Override
    protected void attachBaseContext(Context base) {
        AppSettings settings = new AppSettings(base);
        Configuration config = new Configuration(base.getResources().getConfiguration());
        String appearance = settings.getAppearance();
        appliedAppearance = appearance;
        if (!AppSettings.APPEARANCE_SYSTEM.equals(appearance)) {
            config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                    | (AppSettings.APPEARANCE_DARK.equals(appearance)
                    ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        }
        String language = settings.getLanguage();
        appliedLanguage = language;
        if (AppSettings.LANGUAGE_SYSTEM.equals(language)) {
            Locale system = systemLocale();
            if (system != null) {
                Locale.setDefault(system);
            }
        } else {
            Locale locale = Locale.forLanguageTag(language);
            config.setLocale(locale);
            Locale.setDefault(locale);
        }
        super.attachBaseContext(base.createConfigurationContext(config));
    }

    private static Locale systemLocale() {
        android.os.LocaleList locales = Resources.getSystem().getConfiguration().getLocales();
        return locales.isEmpty() ? null : locales.get(0);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        applyScreenshotProtection();
        if (getActionBar() != null) {
            boolean showBack = !(this instanceof HomeActivity) && !(this instanceof LockActivity);
            getActionBar().setDisplayHomeAsUpEnabled(showBack);
            addActionBarDivider();
        }
    }

    /** ActionBar 底部画 1dp 分隔线：标题栏与页面同色，靠这条线区分层次。 */
    private void addActionBarDivider() {
        ViewGroup container = findActionBarContainer(getWindow().getDecorView());
        if (container == null || container.findViewWithTag(TAG_ACTION_BAR_DIVIDER) != null) {
            return;
        }
        View divider = new View(this);
        divider.setTag(TAG_ACTION_BAR_DIVIDER);
        divider.setBackgroundColor(getColor(R.color.divider_strong));
        int height = Math.max(1, Math.round(getResources().getDisplayMetrics().density * 0.5f));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, height);
        params.gravity = Gravity.BOTTOM;
        container.addView(divider, params);
    }

    private static ViewGroup findActionBarContainer(View view) {
        if (!(view instanceof ViewGroup)) {
            return null;
        }
        ViewGroup group = (ViewGroup) view;
        if (group.getClass().getName().endsWith("ActionBarContainer")) {
            return group;
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            ViewGroup result = findActionBarContainer(group.getChildAt(i));
            if (result != null) {
                return result;
            }
        }
        return null;
    }

    protected void applyScreenshotProtection() {
        if (LocalWeaveApp.get().settings().isScreenshotProtectionEnabled()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyScreenshotProtection();
        AppSettings settings = LocalWeaveApp.get().settings();
        if (!settings.getAppearance().equals(appliedAppearance)
                || !settings.getLanguage().equals(appliedLanguage)) {
            recreate();
            return;
        }
        if (!(this instanceof LockActivity) && LocalWeaveApp.get().isLockRequired()) {
            Intent intent = new Intent(this, LockActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
