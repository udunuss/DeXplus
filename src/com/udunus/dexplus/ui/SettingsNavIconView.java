package com.udunus.dexplus.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** Minimalist vector-style geometric icons drawn on Canvas for the Settings navigation rail. */
final class SettingsNavIconView extends View {
    static final int ICON_OVERVIEW = 0;
    static final int ICON_WINDOWS = 1;
    static final int ICON_INT_TASKBAR = 2;
    static final int ICON_INT_DESKTOP = 3;
    static final int ICON_INT_DPI = 4;
    static final int ICON_EXT_TASKBAR = 5;
    static final int ICON_EXT_DESKTOP = 6;
    static final int ICON_EXT_DPI = 7;

    private final int mKind;
    private final Paint mStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();

    SettingsNavIconView(Context context, int kind) {
        super(context);
        mKind = kind;
        mStroke.setStyle(Paint.Style.STROKE);
        mStroke.setStrokeCap(Paint.Cap.ROUND);
        mStroke.setStrokeJoin(Paint.Join.ROUND);
        mFill.setStyle(Paint.Style.FILL);
        setIconColor(Color.GRAY);
    }

    void setIconColor(int color) {
        mStroke.setColor(color);
        mFill.setColor(color);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float s = Math.min(w, h);
        float sw = Math.max(1.6f, s * 0.1f);
        mStroke.setStrokeWidth(sw);
        float p = sw * 1.1f;
        float r = s * 0.14f;

        switch (mKind) {
            case ICON_OVERVIEW: {
                float mid = s * 0.5f;
                float gap = s * 0.08f;
                mRect.set(p, p, mid - gap, mid - gap);
                c.drawRoundRect(mRect, r * 0.7f, r * 0.7f, mStroke);
                mRect.set(mid + gap, p, s - p, mid - gap);
                c.drawRoundRect(mRect, r * 0.7f, r * 0.7f, mStroke);
                mRect.set(p, mid + gap, mid - gap, s - p);
                c.drawRoundRect(mRect, r * 0.7f, r * 0.7f, mStroke);
                mRect.set(mid + gap, mid + gap, s - p, s - p);
                c.drawRoundRect(mRect, r * 0.7f, r * 0.7f, mFill);
                break;
            }
            case ICON_WINDOWS: {
                mRect.set(p, p + s * 0.06f, s - p, s - p - s * 0.06f);
                c.drawRoundRect(mRect, r, r, mStroke);
                float barY = p + s * 0.28f;
                c.drawLine(p, barY, s - p, barY, mStroke);
                break;
            }
            case ICON_INT_TASKBAR: {
                mRect.set(p, p + s * 0.06f, s - p, s - p - s * 0.06f);
                c.drawRoundRect(mRect, r, r, mStroke);
                float tbTop = s - p - s * 0.26f;
                mRect.set(p + sw, tbTop, s - p - sw, s - p - s * 0.06f - sw * 0.5f);
                c.drawRoundRect(mRect, r * 0.4f, r * 0.4f, mFill);
                break;
            }
            case ICON_INT_DESKTOP: {
                mRect.set(p, p + s * 0.06f, s - p, s - p - s * 0.06f);
                c.drawRoundRect(mRect, r, r, mStroke);
                float dot = s * 0.075f;
                c.drawCircle(s * 0.32f, s * 0.36f, dot, mFill);
                c.drawCircle(s * 0.32f, s * 0.62f, dot, mFill);
                c.drawCircle(s * 0.58f, s * 0.36f, dot, mFill);
                break;
            }
            case ICON_INT_DPI: {
                mRect.set(p, p + s * 0.06f, s - p, s - p - s * 0.06f);
                c.drawRoundRect(mRect, r, r, mStroke);
                c.drawLine(s * 0.32f, s * 0.66f, s * 0.68f, s * 0.34f, mStroke);
                c.drawLine(s * 0.52f, s * 0.34f, s * 0.68f, s * 0.34f, mStroke);
                c.drawLine(s * 0.68f, s * 0.34f, s * 0.68f, s * 0.50f, mStroke);
                break;
            }
            case ICON_EXT_TASKBAR: {
                mRect.set(p, p, s - p, s * 0.74f);
                c.drawRoundRect(mRect, r, r, mStroke);
                c.drawLine(s * 0.34f, s - p, s * 0.66f, s - p, mStroke);
                c.drawLine(s * 0.5f, s * 0.74f, s * 0.5f, s - p, mStroke);
                mRect.set(p + sw, s * 0.56f, s - p - sw, s * 0.70f);
                c.drawRoundRect(mRect, r * 0.3f, r * 0.3f, mFill);
                break;
            }
            case ICON_EXT_DESKTOP: {
                mRect.set(p, p, s - p, s * 0.74f);
                c.drawRoundRect(mRect, r, r, mStroke);
                c.drawLine(s * 0.34f, s - p, s * 0.66f, s - p, mStroke);
                c.drawLine(s * 0.5f, s * 0.74f, s * 0.5f, s - p, mStroke);
                float dot = s * 0.07f;
                c.drawCircle(s * 0.34f, s * 0.30f, dot, mFill);
                c.drawCircle(s * 0.34f, s * 0.52f, dot, mFill);
                c.drawCircle(s * 0.58f, s * 0.30f, dot, mFill);
                break;
            }
            case ICON_EXT_DPI: {
                mRect.set(p, p, s - p, s * 0.74f);
                c.drawRoundRect(mRect, r, r, mStroke);
                c.drawLine(s * 0.34f, s - p, s * 0.66f, s - p, mStroke);
                c.drawLine(s * 0.5f, s * 0.74f, s * 0.5f, s - p, mStroke);
                c.drawLine(s * 0.34f, s * 0.54f, s * 0.66f, s * 0.24f, mStroke);
                c.drawLine(s * 0.50f, s * 0.24f, s * 0.66f, s * 0.24f, mStroke);
                c.drawLine(s * 0.66f, s * 0.24f, s * 0.66f, s * 0.40f, mStroke);
                break;
            }
        }
    }
}
