package com.whale.studyhelper;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * 图标轨用的描边图标（线性风格，接近 SF Symbols，不用 emoji）。
 * 纯 Java 自绘、零第三方依赖；图标种类与配色由外部设置，便于选中态切换。
 */
final class RailIconView extends View {
    static final int KIND_HOME = 0, KIND_FISH = 1, KIND_DASH = 2, KIND_SETTINGS = 3;

    private final int kind;
    private final String label;
    private final Paint stroke;
    private final Paint dot;
    private final Paint text;
    private int tint = Color.GRAY;

    RailIconView(Context c, int kind, String label) {
        super(c);
        this.kind = kind;
        this.label = label;
        stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(2));
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setStyle(Paint.Style.FILL);
        text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(dp(11));
        setContentDescription(label);
    }

    void setAppearance(boolean selected, int color) {
        tint = color;
        stroke.setColor(color);
        dot.setColor(color);
        text.setColor(color);
        invalidate();
        setSelected(selected);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int h = MeasureSpec.getSize(heightMeasureSpec);
        int hMode = MeasureSpec.getMode(heightMeasureSpec);
        // WRAP_CONTENT/UNSPECIFIED 时自绘 View 会塌成 0，强制给可绘制高度
        int want = Math.round(dp(64));
        if (hMode == MeasureSpec.AT_MOST) h = Math.min(h, want);
        else if (hMode == MeasureSpec.UNSPECIFIED || h < want) h = want;
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int wMode = MeasureSpec.getMode(widthMeasureSpec);
        if (wMode == MeasureSpec.UNSPECIFIED) w = Math.round(dp(56));
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas cv) {
        super.onDraw(cv);
        int w = getWidth(), h = getHeight();
        float cx = w / 2f;
        boolean hasLabel = label != null && !label.isEmpty();
        float cy = hasLabel ? h * 0.36f : h / 2f;
        float s = dp(22);
        switch (kind) {
            case KIND_HOME:
                drawHome(cv, cx, cy, s);
                break;
            case KIND_FISH:
                drawCalendar(cv, cx, cy, s);
                break;
            case KIND_DASH:
                drawGauge(cv, cx, cy, s);
                break;
            case KIND_SETTINGS:
                drawGear(cv, cx, cy, s);
                break;
            default:
                break;
        }
        if (hasLabel) cv.drawText(label, cx, h - dp(6), text);
    }

    private void drawHome(Canvas cv, float cx, float cy, float s) {
        Path p = new Path();
        p.moveTo(cx - s / 2, cy);
        p.lineTo(cx, cy - s * 0.45f);
        p.lineTo(cx + s / 2, cy);
        p.lineTo(cx + s / 2, cy + s * 0.5f);
        p.lineTo(cx - s / 2, cy + s * 0.5f);
        p.close();
        cv.drawPath(p, stroke);
        cv.drawRect(cx - dp(3), cy + s * 0.12f, cx + dp(3), cy + s * 0.5f, stroke);
    }

    private void drawCalendar(Canvas cv, float cx, float cy, float s) {
        RectF r = new RectF(cx - s / 2, cy - s * 0.38f, cx + s / 2, cy + s * 0.5f);
        cv.drawRoundRect(r, dp(3), dp(3), stroke);
        cv.drawLine(cx - s / 2, cy - s * 0.12f, cx + s / 2, cy - s * 0.12f, stroke);
        cv.drawLine(cx - s * 0.25f, cy - s * 0.38f, cx - s * 0.25f, cy - s * 0.6f, stroke);
        cv.drawLine(cx + s * 0.25f, cy - s * 0.38f, cx + s * 0.25f, cy - s * 0.6f, stroke);
        cv.drawCircle(cx - s * 0.2f, cy + s * 0.15f, dp(1.6f), dot);
        cv.drawCircle(cx + s * 0.2f, cy + s * 0.15f, dp(1.6f), dot);
    }

    private void drawGauge(Canvas cv, float cx, float cy, float s) {
        RectF r = new RectF(cx - s / 2, cy - s / 2, cx + s / 2, cy + s / 2);
        cv.drawArc(r, 150, 240, false, stroke);
        cv.drawLine(cx, cy, cx + s * 0.28f, cy - s * 0.2f, stroke);
        cv.drawCircle(cx, cy, dp(2), dot);
    }

    private void drawGear(Canvas cv, float cx, float cy, float s) {
        cv.drawCircle(cx, cy, s * 0.26f, stroke);
        cv.drawCircle(cx, cy, s * 0.09f, stroke);
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            float x1 = cx + (float) (Math.cos(a) * s * 0.3f);
            float y1 = cy + (float) (Math.sin(a) * s * 0.3f);
            float x2 = cx + (float) (Math.cos(a) * s * 0.46f);
            float y2 = cy + (float) (Math.sin(a) * s * 0.46f);
            cv.drawLine(x1, y1, x2, y2, stroke);
        }
    }
}
