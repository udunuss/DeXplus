package com.udunus.dexplus.hooks;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.widget.LinearLayout;

import static com.udunus.dexplus.hooks.SysUiHelpers.px;

/** Three miniature layouts, with a keyboard and mouse target for each pane. */
final class SnapPicker extends LinearLayout {
    static final String TAG = "dexplus.snap";
    private final View left, right;

    enum Pane {
        LEFT("left", -1, 0), RIGHT("right", 1, 0),
        TOP("top", 0, -1), BOTTOM("bottom", 0, 1),
        TL("top left", -1, -1), TR("top right", 1, -1),
        BL("bottom left", -1, 1), BR("bottom right", 1, 1);

        final String label;
        final int column, row;

        Pane(String label, int column, int row) {
            this.label = "Snap to " + label;
            this.column = column;
            this.row = row;
        }

        boolean matches(Rect bounds, Rect area) {
            return bounds != null && (bounds.left == area.left) == (column <= 0)
                    && (bounds.right == area.right) == (column >= 0)
                    && (bounds.top == area.top) == (row <= 0)
                    && (bounds.bottom == area.bottom) == (row >= 0);
        }

        Rect bounds(Rect area) {
            return new Rect(column > 0 ? area.centerX() : area.left,
                    row > 0 ? area.centerY() : area.top,
                    column < 0 ? area.centerX() : area.right,
                    row < 0 ? area.centerY() : area.bottom);
        }
    }

    interface Selection {
        void choose(Pane pane);
    }

    SnapPicker(Context context, int color, View left, View right, Rect current, Rect area,
               Selection selection) {
        super(context);
        this.left = left;
        this.right = right;
        setTag(TAG);
        setOrientation(HORIZONTAL);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setPadding(px(context, 10), px(context, 4), px(context, 10), px(context, 8));
        for (Pane[][] layout : new Pane[][][] {
                {{Pane.LEFT, Pane.RIGHT}},
                {{Pane.TOP}, {Pane.BOTTOM}},
                {{Pane.TL, Pane.TR}, {Pane.BL, Pane.BR}} }) {
            LinearLayout frame = new LinearLayout(context);
            frame.setOrientation(VERTICAL);
            frame.setBackground(shape(color, 0x19, 10));
            int pad = px(context, 3);
            frame.setPadding(pad, pad, pad, pad);
            LayoutParams size = new LayoutParams(0, px(context, 68), 1);
            size.leftMargin = size.rightMargin = px(context, 4);
            addView(frame, size);
            for (Pane[] panes : layout) {
                LinearLayout row = new LinearLayout(context);
                frame.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
                for (Pane pane : panes) {
                    View cell = new View(context);
                    cell.setContentDescription(pane.label);
                    cell.setTooltipText(pane.label);
                    cell.setFocusable(true);
                    cell.setSelected(pane.matches(current, area));
                    StateListDrawable states = new StateListDrawable();
                    states.addState(new int[]{android.R.attr.state_pressed}, shape(0x2875cf, 255, 6));
                    states.addState(new int[]{android.R.attr.state_hovered}, shape(0x55aaff, 255, 6));
                    states.addState(new int[]{android.R.attr.state_focused}, shape(0x55aaff, 255, 6));
                    states.addState(new int[]{android.R.attr.state_selected}, shape(0x418ff2, 220, 6));
                    states.addState(new int[0], shape(color, 0x52, 6));
                    cell.setBackground(states);
                    cell.setOnClickListener(v -> selection.choose(pane));
                    LayoutParams slot = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1);
                    int gap = px(context, 1);
                    slot.setMargins(gap, gap, gap, gap);
                    row.addView(cell, slot);
                }
            }
        }
    }

    void hideRows() {
        left.setVisibility(GONE);
        right.setVisibility(GONE);
    }

    void restoreRows() {
        left.setVisibility(VISIBLE);
        right.setVisibility(VISIBLE);
    }

    private GradientDrawable shape(int color, int alpha, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(px(getContext(), radius));
        shape.setColor((color & 0xffffff) | (alpha << 24));
        return shape;
    }
}
