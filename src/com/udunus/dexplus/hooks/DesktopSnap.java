package com.udunus.dexplus.hooks;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import com.udunus.dexplus.util.ModConfig;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

import static com.udunus.dexplus.hooks.SnapPicker.Pane;
import static com.udunus.dexplus.hooks.SystemUIWindowDecorHook.*;
import static de.robv.android.xposed.XposedHelpers.callMethod;

/** Extra freeform targets. Samsung still handles maximize and the left/right tiling session. */
final class DesktopSnap {
    private static final String SHELL = "com.android.wm.shell.";
    private static final ThreadLocal<Drag> DRAG = new ThreadLocal<>();
    private static final ThreadLocal<Preview> PREVIEW = new ThreadLocal<>();
    private static boolean loggedFailure;

    private static void failed(Throwable error) {
        if (!loggedFailure) {
            loggedFailure = true;
            XposedBridge.log(ModConfig.TAG + ": desktop snap failed " + error);
        }
    }

    static void install(ClassLoader loader) {
        try {
            Class<?> utility = Class.forName(SHELL + "windowdecor.DragPositioningCallbackUtility", false, loader);
            Class<?> listener = Class.forName(SHELL + "windowdecor.DesktopModeTouchEventListener", false, loader);
            Class<?> indicator = Class.forName(SHELL + "desktopmode.DesktopModeVisualIndicator", false, loader);
            XposedBridge.hookMethod(utility.getDeclaredMethod("snapTaskBoundsIfNecessary", Rect.class, Rect.class), DROP);
            XposedBridge.hookMethod(indicator.getDeclaredMethod("calculateIndicatorType", int.class,
                    android.graphics.PointF.class, boolean.class, boolean.class, boolean.class), INDICATOR);
            XposedBridge.hookMethod(listener.getDeclaredMethod("handleMotionEvent", View.class, MotionEvent.class), MOTION);
            Class<?> positioner = Class.forName(SHELL + "windowdecor.MultiDisplayVeiledResizeTaskPositioner", false, loader);
            XposedBridge.hookMethod(positioner.getDeclaredMethod("onDragPositioningEnd",
                    float.class, float.class, int.class), RESIZE);
            XposedBridge.hookMethod(positioner.getDeclaredMethod("onDragPositioningMove",
                    float.class, float.class, int.class), SHOW_DIVIDERS);
            for (java.lang.reflect.Method method : utility.getDeclaredMethods()) {
                if ("changeBounds".equals(method.getName()) && method.getParameterCount() == 8) {
                    XposedBridge.hookMethod(method, LIMIT_FINAL_BOUNDS);
                }
            }
            XposedBridge.log(ModConfig.TAG + ": desktop snap hooks installed");
        } catch (Throwable error) {
            failed(error);
        }
    }

    private static Rect workArea(TaskChrome chrome) {
        return workArea(chrome, null);
    }

    private static Rect workArea(TaskChrome chrome, Rect screen) {
        Object controller = field(chrome.host, "mDisplayController");
        if (controller == null) return null;
        Object layout = callMethod(controller, "getDisplayLayout", chrome.displayId);
        if (layout == null) return null;
        if (screen != null) {
            // Some One UI builds inline DisplayLayout.width()/height().
            Object width = field(layout, "mWidth");
            Object height = field(layout, "mHeight");
            if (width instanceof Integer && height instanceof Integer) {
                screen.set(0, 0, (int) width, (int) height);
            } else {
                Object display = callMethod(controller, "getDisplay", chrome.displayId);
                if (!(display instanceof android.view.Display)) return null;
                android.graphics.Point size = new android.graphics.Point();
                ((android.view.Display) display).getRealSize(size);
                screen.set(0, 0, size.x, size.y);
            }
        }
        Rect area = new Rect();
        if (chrome.displayId != android.view.Display.DEFAULT_DISPLAY) {
            // Match Samsung's getSnapBounds. Its desktop-mode estimate can
            // reserve a density-scaled height even for a fixed-size taskbar.
            try { callMethod(layout, "getStableBoundsByInsetsVisibility", area); }
            catch (Throwable ignored) {}
        }
        if (area.isEmpty()) {
            try { callMethod(layout, "getStableBoundsForDesktopMode", area); }
            catch (Throwable ignored) {}
        }
        if (area.isEmpty()) callMethod(layout, "getStableBounds", area);
        return area.isEmpty() ? null : area;
    }

    static void removePicker(ViewGroup menu) {
        View old = SysUiHelpers.findChildByTag(menu, SnapPicker.TAG);
        if (old instanceof SnapPicker) {
            ((SnapPicker) old).restoreRows();
            menu.removeView(old);
        }
    }

    static void addPicker(ViewGroup menu, Object info, View left, View right, View appInfo, int color) {
        removePicker(menu);
        Integer id = taskId(info);
        if (id == null || left == null || right == null || left.getParent() != menu
                || right.getParent() != menu || left.getVisibility() != View.VISIBLE
                || right.getVisibility() != View.VISIBLE) return;
        TaskChrome chrome = TASK_CHROME.get(id);
        if (chrome == null) return;
        try {
            Rect area = workArea(chrome);
            if (area == null) return;
            SnapPicker picker = new SnapPicker(menu.getContext(), color, left, right,
                    taskBounds(info), area, pane -> snap(chrome, pane, left, right));
            int index = appInfo == null ? -1 : menu.indexOfChild(appInfo);
            if (index < 0) index = Math.min(menu.indexOfChild(left), menu.indexOfChild(right));
            menu.addView(picker, index);
            picker.hideRows();
        } catch (Throwable error) {
            failed(error);
        }
    }

    private static boolean sameDesktop(TaskChrome source, TaskChrome other) {
        return other != source && other.displayId == source.displayId && isTaskInfoVisible(other.info)
                && cachedWindowingMode(other.info) == 5
                && Objects.equals(field(source.info, "parentTaskId"), field(other.info, "parentTaskId"));
    }

    private static boolean overlaps(Pane a, Pane b) {
        return a.column * b.column >= 0 && a.row * b.row >= 0;
    }

    /** A snapshot for a single gesture, scoped to one desk and display. */
    private static final class Grid {
        final TaskChrome source;
        final Pane pane;
        final Rect area;
        final SnapLayout layout;
        final EnumMap<Pane, TaskChrome> peers = new EnumMap<>(Pane.class);

        Grid(TaskChrome source, Pane pane, Rect area, Rect start) {
            this.source = source;
            this.pane = pane;
            this.area = area;
            layout = new SnapLayout(area);
            if (start != null) layout.include(pane, start);
            constrain(pane, source);
            for (TaskChrome other : TASK_CHROME.values()) {
                if (!sameDesktop(source, other)) continue;
                Pane slot = SnapLayout.paneAt(area, taskBounds(other.info));
                if (slot == null || overlaps(slot, pane)) continue;
                TaskChrome previous = peers.get(slot);
                if (previous == null || other.front > previous.front) peers.put(slot, other);
            }
            // A covered half and two visible quarters can occupy the same side.
            // Only the quarters participate in that case.
            for (Pane quarter : new Pane[]{Pane.TL, Pane.TR, Pane.BL, Pane.BR}) {
                if (!peers.containsKey(quarter)) continue;
                peers.remove(quarter.column < 0 ? Pane.LEFT : Pane.RIGHT);
                peers.remove(quarter.row < 0 ? Pane.TOP : Pane.BOTTOM);
            }
            peers.forEach((slot, chrome) -> {
                layout.include(slot, taskBounds(chrome.info));
                constrain(slot, chrome);
            });
        }

        private void constrain(Pane slot, TaskChrome chrome) {
            layout.constrain(slot, minimum(chrome.info, "minWidth"), minimum(chrome.info, "minHeight"));
        }

        boolean nativePair() {
            if (pane.row != 0) return false;
            if (peers.isEmpty()) return true;
            TaskChrome opposite = peers.get(pane == Pane.LEFT ? Pane.RIGHT : Pane.LEFT);
            return opposite != null && stockHalf(taskBounds(opposite.info), area, dividerWidth(source));
        }

        // Shell commits the dragged window itself. A menu action includes it here.
        void apply(Rect shellBounds) {
            Object organizer = field(source.host, "mTaskOrganizer");
            if (organizer == null) return;
            Map<TaskChrome, Rect> changes = new HashMap<>();
            Rect target = layout.bounds(pane);
            if (!target.equals(shellBounds)) changes.put(source, target);
            else source.snappedBounds = target;
            peers.forEach((slot, chrome) -> {
                Rect next = layout.bounds(slot);
                Rect current = taskBounds(chrome.info);
                if (!next.equals(current) && sameDesktop(source, chrome)
                        && SnapLayout.paneAt(area, current) == slot) changes.put(chrome, next);
            });
            if (changes.isEmpty()) return;
            Object wct = SysUiHelpers.newWct(source.host.getClass().getClassLoader());
            for (Map.Entry<TaskChrome, Rect> change : changes.entrySet()) {
                Object token = field(change.getKey().info, "token");
                if (token == null) return;
                setBounds(wct, token, change.getValue());
            }
            callMethod(organizer, "applyTransaction", wct);
            changes.forEach(DesktopSnap::place);
        }
    }

    private static void snap(TaskChrome chrome, Pane pane, View left, View right) {
        try {
            Rect area = workArea(chrome);
            if (area == null) return;
            Grid grid = new Grid(chrome, pane, area, null);
            if (grid.nativePair()) {
                chrome.snappedBounds = null;
                (pane == Pane.LEFT ? left : right).performClick();
                return;
            }
            closeAppMenu(chrome.id);
            if (!grid.layout.fits()) return;
            leaveTilingPair(chrome);
            grid.apply(null);
        } catch (Throwable error) {
            failed(error);
        }
    }

    // The icon menu bypasses the drag listener that dismisses Samsung's divider.
    private static void leaveTilingPair(TaskChrome chrome) {
        Object model = field(chrome.host, "mDesktopTilingDecorViewModel");
        Object sessions = field(model, "tilingHandlerByUserAndDeskId");
        Object user = field(model, "currentUserId");
        if (!(sessions instanceof SparseArray) || !(user instanceof Integer)) return;
        try {
            Object desks = ((SparseArray<?>) sessions).get((int) user);
            Object desk = callMethod(model, "getCurrentActiveDeskForDisplay", chrome.displayId);
            if (!(desks instanceof SparseArray) || !(desk instanceof Integer)) return;
            Object session = ((SparseArray<?>) desks).get((int) desk);
            if (session != null) callMethod(session, "onDragMove", chrome.id);
        } catch (Throwable error) {
            failed(error);
        }
    }

    private static void setBounds(Object wct, Object token, Rect bounds) {
        callMethod(wct, "setBounds", token, bounds);
        // Clear the app-bounds override left by the previous caption drag, as Shell
        // does on edge resize. WM recalculates the inset for the new task size.
        try { callMethod(wct, "setAppBounds", token, null); } catch (Throwable ignored) {}
    }

    // Shell normally moves the leash with the cursor and expects a drag to preserve
    // its crop. Updating just the task bounds can leave its pixels at the last drag
    // position, particularly when the snapped size is the same as before the drag.
    private static void place(TaskChrome chrome, Rect bounds) {
        chrome.snappedBounds = bounds;
        Object surface = chrome.task;
        if (!surfaceValid(surface)) return;
        Object transaction = newTransaction(surface);
        if (transaction == null) return;
        try {
            callMethod(transaction, "setPosition", surface, (float) bounds.left, (float) bounds.top);
            callMethod(transaction, "setWindowCrop", surface, bounds.width(), bounds.height());
            callMethod(transaction, "apply");
        } catch (Throwable error) {
            failed(error);
        } finally {
            SysUiHelpers.closeTransaction(transaction);
        }
    }

    private static final class Drag {
        final View view;
        final MotionEvent event;
        final TaskChrome chrome;
        Grid grid;
        Rect target;
        boolean dropped;

        Drag(View view, MotionEvent event, TaskChrome chrome) {
            this.view = view;
            this.event = event;
            this.chrome = chrome;
        }
    }

    // Scope custom handling to actual freeform caption drags. In particular, Shell also uses
    // this indicator for launcher drags and positions windows in different display spaces.
    private static final XC_MethodHook MOTION = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam param) {
            View view = (View) param.args[0];
            MotionEvent event = (MotionEvent) param.args[1];
            if (view == null || event == null) return;
            int action = event.getActionMasked();
            if (action != MotionEvent.ACTION_MOVE && action != MotionEvent.ACTION_UP) return;
            Object id = field(param.thisObject, "mTaskId");
            TaskChrome chrome = id == null ? null : TASK_CHROME.get(id);
            if (chrome == null || !modificationsOnForDisplay(view, chrome.displayId)) return;
            try {
                if (Integer.valueOf(chrome.displayId).equals(callMethod(event, "getDisplayId"))) {
                    DRAG.set(new Drag(view, event, chrome));
                }
            } catch (Throwable error) {
                failed(error);
            }
        }

        @Override protected void afterHookedMethod(MethodHookParam param) {
            Drag drag = DRAG.get();
            DRAG.remove();
            if (drag != null && drag.dropped) {
                place(drag.chrome, drag.target);
                try { drag.grid.apply(drag.target); } catch (Throwable error) { failed(error); }
            }
            if (drag == null || drag.target == null || drag.event.getActionMasked() != MotionEvent.ACTION_MOVE) {
                Preview preview = PREVIEW.get();
                if (preview != null) preview.close();
            }
        }
    };

    private static final XC_MethodHook INDICATOR = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam param) {
            Drag drag = DRAG.get();
            Object result = param.getResult();
            if (drag == null || !(result instanceof Enum)
                    || (int) param.args[0] != drag.chrome.displayId
                    || !"FROM_FREEFORM".equals(String.valueOf(field(param.thisObject, "mDragStartState")))) return;
            try {
                boolean external = drag.chrome.displayId != android.view.Display.DEFAULT_DISPLAY;
                Rect screen = external ? new Rect() : null;
                Rect area = workArea(drag.chrome, screen);
                if (area == null) return;
                // Use the cursor and the display edge for the trigger. Keep taskbar
                // insets in the destination only, and preserve the corner reach.
                Context ctx = drag.view.getContext();
                int normalEdge = SysUiHelpers.px(ctx, 22);
                int edge = external ? Math.min(12, SysUiHelpers.px(ctx, 8)) : normalEdge;
                float x = drag.event.getRawX(), y = drag.event.getRawY();
                Pane pane = SnapLayout.dragTarget(external ? screen : area, x, y, edge, normalEdge * 5);
                @SuppressWarnings({"unchecked", "rawtypes"})
                Object none = Enum.valueOf((Class) result.getClass(), "NO_INDICATOR");
                if (pane == null) {
                    String type = ((Enum<?>) result).name();
                    if (external && !SnapLayout.allowNativeTarget(type, screen, x, y, edge)) {
                        param.setResult(none);
                    } else if ("TO_SPLIT_LEFT_INDICATOR".equals(type)) {
                        pane = Pane.LEFT;
                    } else if ("TO_SPLIT_RIGHT_INDICATOR".equals(type)) {
                        pane = Pane.RIGHT;
                    }
                }
                Grid grid = pane == null ? null : new Grid(drag.chrome, pane, area, null);
                if (grid == null || grid.nativePair() || !grid.layout.fits()) {
                    if (drag.event.getActionMasked() == MotionEvent.ACTION_UP) drag.chrome.snappedBounds = null;
                    return;
                }
                drag.grid = grid;
                drag.target = grid.layout.bounds(pane);
                param.setResult(none);
                if (drag.event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    Preview preview = PREVIEW.get();
                    if (preview == null) {
                        preview = new Preview(drag.view.getContext(), drag.view.getDisplay(), false);
                        PREVIEW.set(preview);
                    }
                    preview.show(drag.target);
                }
            } catch (Throwable error) {
                failed(error);
            }
        }
    };

    // The freeform branch copies its final bounds, constrains them and then sends both
    // task and app bounds in one transaction. Substitute the target after constraining.
    private static final XC_MethodHook DROP = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam param) {
            Drag drag = DRAG.get();
            if (drag == null || drag.target == null || drag.event.getActionMasked() != MotionEvent.ACTION_UP) return;
            ((Rect) param.args[0]).set(drag.target);
            drag.dropped = true;
            param.setResult(true);
        }
    };

    private static final class Preview implements Runnable {
        final WindowManager manager;
        final View view;
        final WindowManager.LayoutParams params;
        final Rect shown = new Rect();
        Grid resizeGrid;

        Preview(Context base, android.view.Display display, boolean guides) {
            int type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
            Context context = base.createWindowContext(display, type, null);
            manager = context.getSystemService(WindowManager.class);
            if (guides) {
                view = new GridLines(context);
            } else {
                view = new View(context);
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(SysUiHelpers.px(context, 16));
                bg.setStroke(SysUiHelpers.px(context, 2), 0xb891caff);
                bg.setColor(0x445198ff);
                view.setBackground(bg);
            }
            params = new WindowManager.LayoutParams(type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.LEFT;
            params.setFitInsetsTypes(0);
            params.setTitle("DeXPlusSnapPreview");
        }

        void show(Rect bounds) {
            if (shown.equals(bounds)) {
                view.removeCallbacks(this);
                view.postDelayed(this, 15000);
                return;
            }
            params.x = bounds.left;
            params.y = bounds.top;
            params.width = bounds.width();
            params.height = bounds.height();
            if (shown.isEmpty()) manager.addView(view, params);
            else manager.updateViewLayout(view, params);
            shown.set(bounds);
            view.removeCallbacks(this);
            view.postDelayed(this, 15000);
        }

        @Override public void run() {
            close();
        }

        void close() {
            if (view instanceof GridLines) GUIDES.remove();
            else PREVIEW.remove();
            view.removeCallbacks(this);
            if (!shown.isEmpty()) {
                try { manager.removeViewImmediate(view); } catch (Throwable ignored) {}
                shown.setEmpty();
            }
        }
    }

    private static final class GridLines extends View {
        final Paint paint = new Paint();
        final Rect vertical = new Rect();
        final Rect horizontal = new Rect();

        GridLines(Context context) {
            super(context);
            paint.setColor(0xdf63b2ff);
            paint.setStrokeWidth(SysUiHelpers.px(context, 2));
        }

        void update(Grid grid, Rect start, Rect end) {
            Rect tl = grid.layout.bounds(Pane.TL);
            int x = tl.width(), y = tl.height();
            vertical.setEmpty();
            horizontal.setEmpty();
            if (start.left != end.left || start.right != end.right) {
                vertical.set(x, grid.peers.containsKey(Pane.TOP) ? y : 0,
                        x, grid.peers.containsKey(Pane.BOTTOM) ? y : grid.area.height());
            }
            if (start.top != end.top || start.bottom != end.bottom) {
                horizontal.set(grid.peers.containsKey(Pane.LEFT) ? x : 0, y,
                        grid.peers.containsKey(Pane.RIGHT) ? x : grid.area.width(), y);
            }
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            if (vertical.height() > 0) canvas.drawLine(vertical.left, vertical.top,
                    vertical.right, vertical.bottom, paint);
            if (horizontal.width() > 0) canvas.drawLine(horizontal.left, horizontal.top,
                    horizontal.right, horizontal.bottom, paint);
        }
    }

    private static final ThreadLocal<Preview> GUIDES = new ThreadLocal<>();
    private static final ThreadLocal<Grid> RESIZING = new ThreadLocal<>();

    private static Grid resizeGrid(Object wrapper, Rect start) {
        Integer id = taskId(callMethod(wrapper, "getTaskInfo"));
        TaskChrome chrome = id == null ? null : TASK_CHROME.get(id);
        if (chrome == null || !modificationsOnForDisplay(null, chrome.displayId)) return null;
        Rect area = workArea(chrome);
        Pane pane = area == null ? null : SnapLayout.paneAt(area, start);
        if (pane == null) return null;
        Grid grid = new Grid(chrome, pane, area, start);
        if (grid.peers.isEmpty() || !grid.layout.fits()) return null;
        if (pane.row == 0 && !start.equals(chrome.snappedBounds)
                && grid.peers.containsKey(pane == Pane.LEFT ? Pane.RIGHT : Pane.LEFT)) return null;
        return grid;
    }

    // Samsung's freeform resize guide bypasses changeBounds while moving.
    // Read its proposed rectangle without committing any app size until release.
    private static final XC_MethodHook SHOW_DIVIDERS = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam param) {
            Object ctrl = field(param.thisObject, "ctrlType");
            if (!(ctrl instanceof Integer) || (int) ctrl == 0) return;
            try {
                Rect start = (Rect) field(param.thisObject, "taskBoundsAtDragStart");
                Rect end = (Rect) field(param.thisObject, "repositionTaskBounds");
                if (start == null || end == null || end.isEmpty()) return;
                Preview preview = GUIDES.get();
                Grid grid = preview != null ? preview.resizeGrid
                        : resizeGrid(field(param.thisObject, "windowDecoration"), start);
                if (grid == null || !grid.pane.matches(end, grid.area) || start.equals(end)) {
                    if (preview != null) preview.close();
                    return;
                }
                if (preview == null) {
                    Object controller = field(grid.source.host, "mDisplayController");
                    Context ctx = (Context) callMethod(controller, "getDisplayContext", grid.source.displayId);
                    android.view.Display display = ctx.getSystemService(android.hardware.display.DisplayManager.class)
                            .getDisplay(grid.source.displayId);
                    preview = new Preview(ctx, display, true);
                    preview.resizeGrid = grid;
                    GUIDES.set(preview);
                }
                grid.layout.resize(grid.pane, start, end);
                ((GridLines) preview.view).update(grid, start, grid.layout.bounds(grid.pane));
                preview.show(grid.area);
            } catch (Throwable error) {
                failed(error);
            }
        }
    };

    // Clamp the source task before Shell builds its transaction. This keeps its
    // edge aligned if a different window is the first to hit a minimum size.
    private static final XC_MethodHook LIMIT_FINAL_BOUNDS = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam param) {
            Grid grid = RESIZING.get();
            if (grid == null || !(param.args[1] instanceof Rect) || !(param.args[2] instanceof Rect)) return;
            Rect end = (Rect) param.args[1];
            Rect start = (Rect) param.args[2];
            if (end.isEmpty() || start.equals(end) || !grid.pane.matches(end, grid.area)) return;
            grid.layout.resize(grid.pane, start, end);
            end.set(grid.layout.bounds(grid.pane));
        }
    };

    private static final XC_MethodHook RESIZE = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam param) {
            Object ctrl = field(param.thisObject, "ctrlType");
            if (!(ctrl instanceof Integer) || (int) ctrl == 0) return;
            try {
                Rect start = (Rect) field(param.thisObject, "taskBoundsAtDragStart");
                Grid grid = resizeGrid(field(param.thisObject, "windowDecoration"), start);
                if (grid != null) RESIZING.set(grid);
            } catch (Throwable error) {
                failed(error);
            }
        }

        @Override protected void afterHookedMethod(MethodHookParam param) {
            Grid grid = RESIZING.get();
            RESIZING.remove();
            Preview preview = GUIDES.get();
            if (preview != null) preview.close();
            if (grid == null || !(param.getResult() instanceof Rect)) return;
            try {
                Rect start = taskBounds(grid.source.info);
                Rect end = (Rect) param.getResult();
                if (start == null || start.equals(end) || end.isEmpty() || !grid.area.contains(end)
                        || !grid.pane.matches(end, grid.area)) return;
                grid.layout.resize(grid.pane, start, end);
                grid.apply(end);
            } catch (Throwable error) {
                failed(error);
            }
        }
    };

    private static int minimum(Object info, String fieldName) {
        Object value = field(info, fieldName);
        if (value instanceof Integer && (int) value > 0) return (int) value;
        Object dp = field(info, "defaultMinSize");
        Object configuration = field(info, "configuration");
        if (dp instanceof Integer && configuration instanceof android.content.res.Configuration) {
            int dpi = ((android.content.res.Configuration) configuration).densityDpi;
            return Math.max(1, Math.round((int) dp * dpi / 160f));
        }
        return 1;
    }

    // The divider gap can be split between both windows or charged to one side.
    private static int dividerWidth(TaskChrome chrome) {
        try {
            Object controller = field(chrome.host, "mDisplayController");
            Context ctx = (Context) callMethod(controller, "getDisplayContext", chrome.displayId);
            int id = ctx.getResources().getIdentifier("split_divider_bar_width", "dimen", "com.android.systemui");
            if (id != 0) return ctx.getResources().getDimensionPixelSize(id) + 1;
            return SysUiHelpers.px(ctx, 8);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    // A stock half may border two custom quarters. Leave stock half pairs to Samsung.
    private static boolean stockHalf(Rect bounds, Rect area, int divider) {
        return bounds.top == area.top && bounds.bottom == area.bottom
                && ((bounds.left == area.left && Math.abs(bounds.right - area.centerX()) <= divider)
                || (bounds.right == area.right && Math.abs(bounds.left - area.centerX()) <= divider));
    }
}
