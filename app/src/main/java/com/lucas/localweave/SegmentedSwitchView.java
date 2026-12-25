package com.lucas.localweave;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

/** 分段滑动开关：与 Switch 一致的圆角长条轨道，滑块在多个分段之间滑动。 */
public class SegmentedSwitchView extends View {
    public interface OnSelectedListener {
        void onSelected(int index);
    }

    private static final long ANIMATION_DURATION = 180L;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics fontMetrics = new Paint.FontMetrics();
    private final RectF rect = new RectF();

    private final int trackColor;
    private final int thumbColor;
    private final int textColor;
    private final float inset;
    private final float textPadding;
    private final float minSegmentWidth;
    private final float trackHeight;

    private String[] labels = new String[0];
    private int selectedIndex;
    /** 滑块当前位置，允许小数以便滑动动画。 */
    private float position;
    private int segmentWidth;
    private ValueAnimator animator;
    private OnSelectedListener listener;

    public SegmentedSwitchView(Context context) {
        this(context, null);
    }

    public SegmentedSwitchView(Context context, AttributeSet attrs) {
        super(context, attrs);
        trackColor = context.getColor(R.color.chip_bg);
        thumbColor = context.getColor(R.color.accent);
        textColor = context.getColor(R.color.text_secondary);
        inset = dp(2);
        textPadding = dp(10);
        minSegmentWidth = dp(56);
        trackHeight = dp(30);
        textPaint.setTextSize(sp(11));
        textPaint.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
    }

    public void setLabels(String[] values) {
        labels = values == null ? new String[0] : values;
        position = selectedIndex;
        requestLayout();
        invalidate();
    }

    /** 设置当前选中项，不触发回调，用于界面回填。 */
    public void setSelectedIndex(int index) {
        if (index < 0 || index >= labels.length) {
            return;
        }
        cancelAnimation();
        selectedIndex = index;
        position = index;
        invalidate();
    }

    public void setOnSelectedListener(OnSelectedListener value) {
        listener = value;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float widest = 0;
        for (String label : labels) {
            widest = Math.max(widest, textPaint.measureText(label));
        }
        segmentWidth = Math.round(Math.max(minSegmentWidth, widest + textPadding * 2));
        int width = segmentWidth * labels.length;
        int height = Math.round(trackHeight);
        setMeasuredDimension(
                resolveSize(width + getPaddingLeft() + getPaddingRight(), widthMeasureSpec),
                resolveSize(height + getPaddingTop() + getPaddingBottom(), heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (labels.length == 0) {
            return;
        }
        final float left = getPaddingLeft();
        final float width = segmentWidth * labels.length;
        final float height = Math.min(trackHeight,
                getHeight() - getPaddingTop() - getPaddingBottom());
        final float top = (getHeight() - height) / 2f;
        final float radius = height / 2f;

        trackPaint.setColor(trackColor);
        rect.set(left, top, left + width, top + height);
        canvas.drawRoundRect(rect, radius, radius, trackPaint);

        final float thumbWidth = (width - inset * 2) / labels.length;
        final float thumbLeft = left + inset + position * thumbWidth;
        thumbPaint.setColor(thumbColor);
        rect.set(thumbLeft, top + inset, thumbLeft + thumbWidth, top + height - inset);
        final float thumbRadius = (height - inset * 2) / 2f;
        canvas.drawRoundRect(rect, thumbRadius, thumbRadius, thumbPaint);

        textPaint.getFontMetrics(fontMetrics);
        final float baseline = top + height / 2f
                - (fontMetrics.ascent + fontMetrics.descent) / 2f;
        for (int i = 0; i < labels.length; i++) {
            textPaint.setColor(i == selectedIndex ? Color.WHITE : textColor);
            canvas.drawText(labels[i], left + inset + thumbWidth * (i + 0.5f), baseline, textPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (labels.length == 0 || !isEnabled()) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                return true;
            case MotionEvent.ACTION_UP:
                final float width = segmentWidth * labels.length - inset * 2;
                final float thumbWidth = width / labels.length;
                int index = (int) ((event.getX() - getPaddingLeft() - inset) / thumbWidth);
                index = Math.max(0, Math.min(labels.length - 1, index));
                if (index != selectedIndex) {
                    selectedIndex = index;
                    animateTo(index);
                    if (listener != null) {
                        listener.onSelected(index);
                    }
                }
                performClick();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    private void animateTo(int index) {
        cancelAnimation();
        animator = ValueAnimator.ofFloat(position, index);
        animator.setDuration(ANIMATION_DURATION);
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                position = (float) animation.getAnimatedValue();
                invalidate();
            }
        });
        animator.start();
    }

    private void cancelAnimation() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAnimation();
        super.onDetachedFromWindow();
    }

    private float dp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }

    private float sp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                getResources().getDisplayMetrics());
    }
}
