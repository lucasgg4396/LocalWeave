package com.lucas.localweave;

import android.app.Activity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/**
 * 设置类页面的公共构建工具：统一 iOS 圆润风格的圆角卡片、分组小标题、发丝线与行样式，
 * 避免各页面各写一套布局参数导致观感不一致。
 */
public final class UiKit {
    /** 分段条选择回调。 */
    public interface ChoiceAction {
        void onChoice(int index);
    }

    private final Activity activity;
    private final LinearLayout container;

    public UiKit(Activity activity, LinearLayout container) {
        this.activity = activity;
        this.container = container;
    }

    public void clear() {
        container.removeAllViews();
    }

    /** 分组标题：卡片上方一行弱化说明，替代整页的分隔线。 */
    public void section(int title) {
        TextView view = new TextView(activity, null, 0, R.style.SectionTitle);
        view.setText(title);
        container.addView(view, new LinearLayout.LayoutParams(-1, -2));
    }

    /** 新建一张圆角卡片并挂到页面容器；圆角裁剪让行的按下高亮不会溢出到卡片外。 */
    public LinearLayout card() {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        // 扁平卡片：背景已是纯色 + 极细描边，不需要也不叠加任何阴影。
        card.setBackgroundResource(R.drawable.bg_card);
        card.setClipToOutline(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(18);
        container.addView(card, params);
        return card;
    }

    public View row(int title, CharSequence summary) {
        return row(activity.getString(title), summary);
    }

    public View row(CharSequence title, CharSequence summary) {
        View row = activity.getLayoutInflater().inflate(R.layout.item_setting, container, false);
        ((TextView) row.findViewById(R.id.setting_title)).setText(title);
        TextView summaryView = row.findViewById(R.id.setting_summary);
        if (summary == null) {
            summaryView.setVisibility(View.GONE);
        } else {
            summaryView.setText(summary);
        }
        return row;
    }

    /** 追加一行：非首行先插一条左缩进的发丝线，形成卡片内连续列表的分隔。 */
    public void addRow(LinearLayout card, View row) {
        if (card.getChildCount() > 0) {
            View divider = new View(activity);
            divider.setBackgroundResource(R.color.divider);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, hairline());
            params.setMarginStart(dp(16));
            card.addView(divider, params);
        }
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    public void row(LinearLayout card, int title, CharSequence summary, Runnable action) {
        View row = row(title, summary);
        row.setOnClickListener(v -> action.run());
        addRow(card, row);
    }

    /** 跳转子页面的行：右侧补上 › 指示，和二级页面形成连续的导航关系。 */
    public View linkRow(LinearLayout card, int title, CharSequence summary, Runnable action) {
        return linkRow(card, activity.getString(title), summary, action);
    }

    public View linkRow(LinearLayout card, CharSequence title, CharSequence summary,
            Runnable action) {
        View row = row(title, summary);
        row.findViewById(R.id.setting_chevron).setVisibility(View.VISIBLE);
        row.setOnClickListener(v -> action.run());
        addRow(card, row);
        return row;
    }

    /** 开关行：整行不响应点击，只由右侧开关切换。 */
    public View switchRow(LinearLayout card, int title, CharSequence summary, boolean checked,
            CompoundButton.OnCheckedChangeListener listener) {
        View row = row(title, summary);
        Switch toggle = row.findViewById(R.id.setting_switch);
        toggle.setVisibility(View.VISIBLE);
        toggle.setChecked(checked);
        toggle.setOnCheckedChangeListener(listener);
        addRow(card, row);
        return row;
    }

    /** 分段滑块行：右侧长条滑块直接切换档位。 */
    public void segmentRow(LinearLayout card, int title, String[] labels, int selected,
            ChoiceAction action) {
        View row = row(title, null);
        SegmentedSwitchView segment = row.findViewById(R.id.setting_segment);
        segment.setVisibility(View.VISIBLE);
        segment.setLabels(labels);
        segment.setSelectedIndex(selected);
        segment.setOnSelectedListener(action::onChoice);
        addRow(card, row);
    }

    /** 卡片下方的灰色说明文字，用于补充规则而非强调操作。 */
    public void footer(int text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(activity.getColor(R.color.text_secondary));
        view.setTextSize(12);
        view.setPadding(dp(4), 0, dp(4), dp(20));
        container.addView(view, new LinearLayout.LayoutParams(-1, -2));
    }

    /** 只读键值行：左侧弱化标签，右侧主文本自动换行，右侧可再挂一个强调色操作（如「复制」）。 */
    public void valueRow(LinearLayout card, CharSequence label, CharSequence value) {
        valueRow(card, label, value, null, null);
    }

    public void valueRow(LinearLayout card, CharSequence label, CharSequence value,
            CharSequence action, Runnable run) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(46));
        row.setPadding(dp(16), dp(9), dp(14), dp(9));

        TextView labelView = new TextView(activity);
        labelView.setText(label);
        labelView.setTextSize(15);
        labelView.setTextColor(activity.getColor(R.color.text_secondary));
        row.addView(labelView, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView valueView = new TextView(activity);
        valueView.setText(value);
        valueView.setTextSize(15);
        valueView.setTextColor(activity.getColor(R.color.text_primary));
        valueView.setGravity(android.view.Gravity.END);
        valueView.setPadding(dp(12), 0, 0, 0);
        row.addView(valueView, new LinearLayout.LayoutParams(-2, -2));

        if (action != null) {
            TextView actionView = new TextView(activity);
            actionView.setText(action);
            actionView.setTextSize(15);
            actionView.setTextColor(activity.getColor(R.color.accent));
            actionView.setPadding(dp(12), 0, 0, 0);
            row.addView(actionView, new LinearLayout.LayoutParams(-2, -2));
            row.setOnClickListener(v -> run.run());
            row.setBackgroundResource(R.drawable.bg_row);
        }
        addRow(card, row);
    }

    /**
     * 长文本键值行：仍与其它项一样左标签、右值两列，但值固定占满右侧一栏并左对齐换行，
     * 避免过长的文本把左侧标签挤没；值支持长按选择复制。
     */
    public void longValueRow(LinearLayout card, CharSequence label, CharSequence value) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.TOP);
        row.setMinimumHeight(dp(46));
        row.setPadding(dp(16), dp(9), dp(14), dp(9));

        TextView labelView = new TextView(activity);
        labelView.setText(label);
        labelView.setTextSize(15);
        labelView.setTextColor(activity.getColor(R.color.text_secondary));
        row.addView(labelView, new LinearLayout.LayoutParams(-2, -2));

        TextView valueView = new TextView(activity);
        valueView.setText(value);
        valueView.setTextSize(15);
        valueView.setTextColor(activity.getColor(R.color.text_primary));
        valueView.setTextIsSelectable(true);
        valueView.setPadding(dp(12), 0, 0, 0);
        row.addView(valueView, new LinearLayout.LayoutParams(0, -2, 1f));

        addRow(card, row);
    }

    public int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    public int hairline() {
        return Math.max(1, Math.round(activity.getResources().getDisplayMetrics().density * 0.5f));
    }
}
