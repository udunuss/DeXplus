package com.udunus.dexplus.hooks;

import android.graphics.Rect;

import static com.udunus.dexplus.hooks.SnapPicker.Pane;
import static com.udunus.dexplus.hooks.SnapPicker.Pane.*;

public final class SnapLayoutTest {
    private static void check(Rect area, Pane target, Rect expected, Rect... windows) {
        SnapLayout layout = new SnapLayout(area);
        for (Rect window : windows) {
            Pane other = SnapLayout.paneAt(area, window);
            if (other != null && other != target) layout.include(other, window);
        }
        Rect actual = layout.bounds(target);
        if (!expected.equals(actual)) {
            throw new AssertionError(target + " expected " + expected + " got " + actual);
        }
    }

    private static void checkGrid(SnapLayout grid, Rect area, int x, int y) {
        Rect[] expected = {
            new Rect(area.left, area.top, x, y), new Rect(x, area.top, area.right, y),
            new Rect(area.left, y, x, area.bottom), new Rect(x, y, area.right, area.bottom),
            new Rect(area.left, area.top, x, area.bottom), new Rect(x, area.top, area.right, area.bottom),
            new Rect(area.left, area.top, area.right, y), new Rect(area.left, y, area.right, area.bottom)
        };
        int index = 0;
        for (Pane pane : new Pane[]{TL, TR, BL, BR, LEFT, RIGHT, TOP, BOTTOM}) {
            Rect actual = grid.bounds(pane);
            if (!expected[index].equals(actual)) throw new AssertionError(pane + " got " + actual);
            index++;
        }
    }

    private static void sharedDividers() {
        Rect area = new Rect(0, 0, 2800, 1659);
        SnapLayout grid = new SnapLayout(area);
        grid.include(BR, new Rect(1400, 783, 2800, 1659));
        grid.include(TL, new Rect(0, 0, 1567, 895));
        grid.include(TR, new Rect(1567, 0, 2800, 783));
        grid.include(BL, new Rect(0, 895, 1400, 1659));
        checkGrid(grid, area, 1567, 895);
        grid.resize(BR, grid.bounds(BR), new Rect(1220, 895, 2800, 1659));
        checkGrid(grid, area, 1220, 895);
        grid.resize(TR, grid.bounds(TR), new Rect(1220, 0, 2800, 670));
        checkGrid(grid, area, 1220, 670);
        grid.resize(BL, grid.bounds(BL), new Rect(0, 730, 1300, 1659));
        checkGrid(grid, area, 1300, 730);
        grid.constrain(BR, 650, 550);
        grid.resize(TL, grid.bounds(TL), new Rect(0, 0, 2500, 1550));
        checkGrid(grid, area, 2150, 1109);
        grid.constrain(TL, 2300, 400);
        if (grid.fits()) throw new AssertionError("Conflicting minimum widths");
    }

    private static void externalEdges() {
        Rect screen = new Rect(0, 0, 1920, 1080);
        int edge = 11;
        if (SnapLayout.allowNativeTarget("TO_DESKTOP_MAXIMIZED_WINDOW", screen, 990, 55, edge)
                || SnapLayout.allowNativeTarget("TO_FULLSCREEN_INDICATOR", screen, 960, 17, edge)
                || SnapLayout.allowNativeTarget("TO_SPLIT_LEFT_INDICATOR", screen, 50, 405, edge)
                || SnapLayout.allowNativeTarget("TO_SPLIT_RIGHT_INDICATOR", screen, 1905, 500, edge)
                || !SnapLayout.allowNativeTarget("TO_DESKTOP_MAXIMIZED_WINDOW", screen, 960, 5, edge)
                || !SnapLayout.allowNativeTarget("TO_SPLIT_RIGHT_INDICATOR", screen, 1918, 500, edge)
                || !SnapLayout.allowNativeTarget("TO_SPLIT_LEFT_INDICATOR", screen, 3, 500, edge)) {
            throw new AssertionError("Incorrect native snap threshold");
        }
        if (SnapLayout.dragTarget(screen, 960, 1013, edge, 155) != null
                || SnapLayout.dragTarget(screen, 30, 30, edge, 155) != null
                || SnapLayout.dragTarget(screen, 960, 1075, edge, 155) != BOTTOM
                || SnapLayout.dragTarget(screen, 130, 3, edge, 155) != TL
                || SnapLayout.dragTarget(screen, 1917, 975, edge, 155) != BR
                || SnapLayout.dragTarget(screen, 500, 5, edge, 155) != TOP) {
            throw new AssertionError("Incorrect custom snap threshold");
        }
    }

    public static void main(String[] args) {
        externalEdges();
        sharedDividers();
        Rect area = new Rect(0, 0, 2800, 1659);
        Rect tl = new Rect(0, 0, 1400, 1014);
        Rect tr = new Rect(1400, 0, 2800, 1014);
        Rect br = new Rect(1400, 1014, 2800, 1659);
        check(area, BR, br, tl, tr);
        check(area, BR, br, tr, tl, BR.bounds(area));
        check(area, BOTTOM, new Rect(0, 1014, 2800, 1659), tl, tr);
        check(area, BR, BR.bounds(area), area, new Rect(400, 200, 2600, 1100));

        // Unequal columns and a nonzero origin, with each possible missing tile.
        area = new Rect(20, 15, 1201, 940);
        tl = new Rect(20, 15, 490, 621);
        tr = new Rect(490, 15, 1201, 621);
        br = new Rect(490, 621, 1201, 940);
        Rect bl = new Rect(20, 621, 490, 940);
        check(area, BR, br, tr);
        check(area, BR, br, tl);
        check(area, BR, br, bl);
        check(area, TL, tl, tr, bl, br);
        check(area, TR, tr, tl, br, bl);
        check(area, BL, bl, tl, tr, br);
        check(area, BR, br, tl, tr, bl);
        check(area, RIGHT, new Rect(490, 15, 1201, 940), tl, bl);
        check(area, LEFT, new Rect(20, 15, 490, 940), tr, br);
        check(area, TOP, new Rect(20, 15, 1201, 621), bl, br);
        check(area, BOTTOM, new Rect(20, 621, 1201, 940), tl, new Rect(490, 15, 1201, 450));
        check(area, BR, br, new Rect(20, 15, 490, 940), tr);
        check(area, BR, new Rect(610, 621, 1201, 940), new Rect(20, 15, 1201, 621));
        System.out.println("Snap layout tests passed");
    }
}
