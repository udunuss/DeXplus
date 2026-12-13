package com.udunus.dexplus.hooks;

import android.graphics.Rect;

import static com.udunus.dexplus.hooks.SnapPicker.Pane;

/** One pair of divider coordinates for a desktop. Halves span the other axis. */
final class SnapLayout {
    private final Rect area;
    private int splitX, splitY;
    private int minX, maxX, minY, maxY;
    private int xPriority = Integer.MAX_VALUE, yPriority = Integer.MAX_VALUE;

    SnapLayout(Rect area) {
        this.area = area;
        splitX = area.centerX();
        splitY = area.centerY();
        minX = area.left + 1;
        maxX = area.right - 1;
        minY = area.top + 1;
        maxY = area.bottom - 1;
    }

    // Samsung tests the window top for maximize, and uses a broad band for
    // side tiling. Gate both preview and drop using the actual pointer instead.
    static boolean allowNativeTarget(String type, Rect screen, float x, float y, int edge) {
        switch (type) {
            case "TO_FULLSCREEN_INDICATOR":
            case "TO_DESKTOP_MAXIMIZED_WINDOW":
                return y <= screen.top + edge;
            case "TO_SPLIT_LEFT_INDICATOR":
                return x <= screen.left + edge;
            case "TO_SPLIT_RIGHT_INDICATOR":
                return x >= screen.right - edge;
            default:
                return true;
        }
    }

    static Pane dragTarget(Rect area, float x, float y, int edge, int cornerReach) {
        int corner = Math.min(Math.min(area.width(), area.height()) / 5, cornerReach);
        boolean left = x <= area.left + corner;
        boolean right = x >= area.right - corner;
        boolean side = x <= area.left + edge || x >= area.right - edge;
        boolean top = y <= area.top + edge;
        boolean bottom = y >= area.bottom - edge;
        if (top || (side && y <= area.top + corner)) {
            if (left) return Pane.TL;
            if (right) return Pane.TR;
            // Leave the center of the top edge for the original maximize action.
            if (Math.abs(x - area.centerX()) > area.width() / 6f) return Pane.TOP;
        }
        if (bottom || (side && y >= area.bottom - corner)) {
            if (left) return Pane.BL;
            if (right) return Pane.BR;
            return Pane.BOTTOM;
        }
        return null;
    }

    static Pane paneAt(Rect area, Rect bounds) {
        if (bounds == null || bounds.isEmpty() || !area.contains(bounds)) return null;
        for (Pane pane : Pane.values()) {
            if (pane.matches(bounds, area)) return pane;
        }
        return null;
    }

    // Recover the grid from live bounds, including after a Shell restart. Resolve
    // inconsistent older layouts from the top row, then the left column, in a
    // fixed order independent of the order in which Shell delivered the tasks.
    void include(Pane pane, Rect bounds) {
        int priority = (pane.row > 0 ? 2 : 0) + (pane.column > 0 ? 1 : 0);
        if (pane.column != 0 && priority < xPriority) {
            splitX = pane.column < 0 ? bounds.right : bounds.left;
            xPriority = priority;
        }
        if (pane.row != 0 && priority < yPriority) {
            splitY = pane.row < 0 ? bounds.bottom : bounds.top;
            yPriority = priority;
        }
    }

    void constrain(Pane pane, int minWidth, int minHeight) {
        if (pane.column < 0) minX = Math.max(minX, area.left + minWidth);
        if (pane.column > 0) maxX = Math.min(maxX, area.right - minWidth);
        if (pane.row < 0) minY = Math.max(minY, area.top + minHeight);
        if (pane.row > 0) maxY = Math.min(maxY, area.bottom - minHeight);
    }

    boolean fits() {
        return minX <= maxX && minY <= maxY;
    }

    void resize(Pane pane, Rect start, Rect end) {
        if (pane.column < 0 && start.right != end.right) splitX = end.right;
        if (pane.column > 0 && start.left != end.left) splitX = end.left;
        if (pane.row < 0 && start.bottom != end.bottom) splitY = end.bottom;
        if (pane.row > 0 && start.top != end.top) splitY = end.top;
    }

    Rect bounds(Pane pane) {
        int x = Math.max(minX, Math.min(maxX, splitX));
        int y = Math.max(minY, Math.min(maxY, splitY));
        return new Rect(pane.column > 0 ? x : area.left, pane.row > 0 ? y : area.top,
                pane.column < 0 ? x : area.right, pane.row < 0 ? y : area.bottom);
    }
}
