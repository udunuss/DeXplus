package com.udunus.dexplus.hooks;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/** Drawn in the launcher process, where module drawable resources aren't available. */
final class DrawerIcon extends Drawable {
    enum Symbol { SEARCH, CLEAR, APPS, PIN, SORT, FILES, SETTINGS, DEX, OPEN, INFO, REMOVE, POWER }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int size;

    DrawerIcon(Symbol symbol, int color, int size) {
        this.size = size;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(1.85f);
        paint.setColor(color);
        switch (symbol) {
            case SEARCH:
                path.addCircle(10.5f, 10.5f, 7.25f, Path.Direction.CW);
                line(16, 16, 21, 21);
                break;
            case CLEAR:
                line(6, 6, 18, 18);
                line(6, 18, 18, 6);
                break;
            case APPS:
                for (int x : new int[]{3, 14}) {
                    for (int y : new int[]{3, 14}) {
                        path.addRoundRect(x, y, x + 7, y + 7, 1.8f, 1.8f, Path.Direction.CW);
                    }
                }
                break;
            case PIN:
                line(4, 20, 10, 14);
                path.moveTo(5, 9);
                path.lineTo(10, 8);
                path.lineTo(15, 3);
                path.lineTo(21, 9);
                path.lineTo(16, 14);
                path.lineTo(15, 19);
                path.close();
                break;
            case SORT:
                line(3, 6, 21, 6);
                line(3, 12, 16, 12);
                line(3, 18, 11, 18);
                break;
            case FILES:
                path.moveTo(2, 7);
                path.quadTo(2, 5, 4, 5);
                path.lineTo(9, 5);
                path.lineTo(12, 8);
                path.lineTo(20, 8);
                path.quadTo(22, 8, 22, 10);
                path.lineTo(22, 18);
                path.quadTo(22, 20, 20, 20);
                path.lineTo(4, 20);
                path.quadTo(2, 20, 2, 18);
                path.close();
                break;
            case SETTINGS:
                path.addCircle(12, 12, 3.25f, Path.Direction.CW);
                for (int i = 0; i < 32; i++) {
                    double angle = (i - 0.5) * Math.PI / 16;
                    float radius = i % 4 < 2 ? 10 : 8;
                    float x = 12 + radius * (float) Math.cos(angle);
                    float y = 12 + radius * (float) Math.sin(angle);
                    if (i == 0) path.moveTo(x, y);
                    else path.lineTo(x, y);
                }
                path.close();
                break;
            case DEX:
                path.addRoundRect(2, 4, 22, 17, 2.5f, 2.5f, Path.Direction.CW);
                line(12, 17, 12, 21);
                line(8, 21, 16, 21);
                line(9, 10.5f, 15, 10.5f);
                line(12, 7.5f, 12, 13.5f);
                break;
            case OPEN:
                line(5, 19, 19, 5);
                path.moveTo(7, 5);
                path.lineTo(19, 5);
                path.lineTo(19, 17);
                break;
            case INFO:
                path.addCircle(12, 12, 9.5f, Path.Direction.CW);
                line(12, 7, 12, 7.3f);
                line(12, 11, 12, 17);
                break;
            case REMOVE:
                path.addCircle(12, 12, 9.5f, Path.Direction.CW);
                line(8, 12, 16, 12);
                break;
            case POWER:
                path.addArc(3, 3.5f, 21, 21.5f, -52, 284);
                line(12, 2, 12, 11);
                break;
        }
    }

    private void line(float x1, float y1, float x2, float y2) {
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
    }

    @Override public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
        canvas.drawPath(path, paint);
        canvas.restore();
    }

    void setIconColor(int color) { paint.setColor(color); invalidateSelf(); }
    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
