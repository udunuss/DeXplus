package com.udunus.dexplus.hooks;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Display;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;

import com.udunus.dexplus.util.ModConfig;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import de.robv.android.xposed.XposedBridge;

/**
 * Modular 4-zone DeX taskbar layout controller.
 *
 * Always hides Samsung's rigid NavigationBarButtonsLayout while DeX taskbar customization
 * is active, replacing it with lightweight custom Back, Home/Show Desktop (standard icon or
 * iconless Windows-style edge sliver), Recents, and optionally relocated App Drawer / Finder
 * buttons across 4 zones:
 *   [ Left Edge ]  [ Main Bar (Center or Left) ]  [ Right (Before Status) ] [ Status ] [ Far Right ]
 */
final class LauncherTaskbarLayoutController {
    private static final String TAG = ModConfig.TAG;
    private static final String TAG_CUSTOM_ITEM = "dexplus_tb_item";
    private static final int NAV_TYPE_BACK = 1;
    private static final int NAV_TYPE_HOME = 2;
    private static final int NAV_TYPE_RECENTS = 4;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final WeakHashMap<RelativeLayout, TaskbarLayoutState> STATES =
            new WeakHashMap<RelativeLayout, TaskbarLayoutState>();

    private LauncherTaskbarLayoutController() {}

    private static final class TaskbarLayoutState {
        final WeakReference<RelativeLayout> rootRef;
        WeakReference<Object> bindingRef;
        WeakReference<LinearLayout> taskbarViewRef;
        WeakReference<View> finderSlotRef;
        WeakReference<View> allAppsSlotRef;
        WeakReference<View> allAppsImageRef;
        WeakReference<View> appsSlotRef;
        WeakReference<View> navButtonsRef;
        WeakReference<View> statusPanelRef;
        WeakReference<View> rightContextualRef;
        int taskbarHeightViewId;

        LinearLayout leftZone;
        LinearLayout rightBeforeStatusZone;
        LinearLayout farRightZone;

        // Reusable custom button views
        FrameLayout customBackBtn;
        FrameLayout customHomeIconBtn;
        ShowDesktopSliverView customHomeSliverBtn;
        FrameLayout customRecentsBtn;
        FrameLayout customAllAppsBtn;
        FrameLayout customFinderBtn;

        boolean capturedTaskbarOrig;
        int origTaskbarGravity = Gravity.CENTER_VERTICAL;
        int origTaskbarMarginStart;
        int origTaskbarMarginEnd;

        boolean origFinderVisible = true;
        boolean origAllAppsVisible = true;
        boolean origNavVisible = true;
        boolean weHidFinder;
        boolean weHidAllApps;
        boolean weHidNav;

        float darkIntensity = -1f; // 0f = light icons on dark bar, 1f = dark icons on light bar
        String lastLoggedSig;
        boolean applying;
        boolean listenerAttached;

        TaskbarLayoutState(RelativeLayout root) {
            this.rootRef = new WeakReference<RelativeLayout>(root);
        }
    }

    static void captureFromTaskbarBinding(Object binding) {
        if (binding == null) {
            return;
        }
        final RelativeLayout root = findTaskbarRootFromBinding(binding);
        if (root == null) {
            return;
        }
        TaskbarLayoutState state;
        synchronized (STATES) {
            state = STATES.get(root);
            if (state == null) {
                state = new TaskbarLayoutState(root);
                STATES.put(root, state);
            }
        }
        state.bindingRef = new WeakReference<Object>(binding);

        Object heightViewObj = LauncherDexTaskbarHook.field(binding, "o");
        if (heightViewObj instanceof View && ((View) heightViewObj).getId() != View.NO_ID) {
            state.taskbarHeightViewId = ((View) heightViewObj).getId();
        }

        // Resolve TaskbarView (LinearLayout inside TaskbarRoot)
        LinearLayout tbView = null;
        Object nField = LauncherDexTaskbarHook.field(binding, "n");
        if (nField instanceof LinearLayout && ((View) nField).getParent() == root) {
            tbView = (LinearLayout) nField;
        }
        if (tbView == null) {
            for (int i = 0; i < root.getChildCount(); i++) {
                View child = root.getChildAt(i);
                if (child instanceof LinearLayout) {
                    String cls = child.getClass().getName();
                    if (cls.endsWith("TaskbarView") || "task_bar".equals(LauncherDexTaskbarHook.entryName(child))) {
                        tbView = (LinearLayout) child;
                        break;
                    }
                }
            }
        }
        if (tbView != null) {
            state.taskbarViewRef = new WeakReference<LinearLayout>(tbView);
            View fv = LauncherDexTaskbarHook.findBindingViewByEntry(binding, "f", "finder");
            View finderDirect = climbToDirectChild(tbView, fv);
            if (finderDirect != null) {
                state.finderSlotRef = new WeakReference<View>(finderDirect);
            }
            View allAppsImg = LauncherDexTaskbarHook.findBindingViewByEntry(binding, "c", "all_apps");
            if (allAppsImg != null) {
                state.allAppsImageRef = new WeakReference<View>(allAppsImg);
            }
            View allAppsRaw = LauncherDexTaskbarHook.findBindingViewByEntry(binding, "e", "all_apps");
            if (allAppsRaw == null) {
                allAppsRaw = allAppsImg;
            }
            View allAppsDirect = climbToDirectChild(tbView, allAppsRaw);
            if (allAppsDirect != null) {
                state.allAppsSlotRef = new WeakReference<View>(allAppsDirect);
            }
            View appsRaw = null;
            Object qField = LauncherDexTaskbarHook.field(binding, "q");
            if (qField instanceof View) {
                appsRaw = (View) qField;
            }
            if (appsRaw == null || climbToDirectChild(tbView, appsRaw) == null) {
                appsRaw = LauncherDexTaskbarHook.findBindingViewByEntry(binding, "p", "task_bar_content");
            }
            View appsDirect = climbToDirectChild(tbView, appsRaw);
            if (appsDirect != null) {
                state.appsSlotRef = new WeakReference<View>(appsDirect);
            }
        }

        // Resolve Samsung's NavigationBarButtonsLayout
        View nav = LauncherDexTaskbarHook.findBindingViewByEntry(binding, "j", "navbar_button");
        if (nav == null || nav.getParent() != root) {
            for (int i = 0; i < root.getChildCount(); i++) {
                View child = root.getChildAt(i);
                if (child != null && child.getClass().getName().endsWith("NavigationBarButtonsLayout")) {
                    nav = child;
                    break;
                }
            }
        }
        if (nav != null && nav.getParent() == root) {
            state.navButtonsRef = new WeakReference<View>(nav);
            float intensity = readDarkIntensity(nav);
            if (intensity >= 0f) {
                state.darkIntensity = intensity;
            }
        }

        refreshRootSiblings(root, state);

        if (!state.listenerAttached) {
            state.listenerAttached = true;
            final TaskbarLayoutState captured = state;
            root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(
                        View v, int left, int top, int right, int bottom,
                        int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    if (captured.applying) {
                        return;
                    }
                    root.post(new Runnable() {
                        @Override
                        public void run() {
                            applyLayout(captured);
                        }
                    });
                }
            });
        }

        applyLayout(state);
    }

    static void refreshFromStatusBinding(Object statusBinding) {
        if (statusBinding == null) {
            return;
        }
        try {
            Object rootObj = statusBinding.getClass().getMethod("getRoot").invoke(statusBinding);
            if (!(rootObj instanceof View)) {
                return;
            }
            View statusRoot = (View) rootObj;
            ViewParent vp = statusRoot.getParent();
            if (!(vp instanceof RelativeLayout)) {
                return;
            }
            final RelativeLayout tbRoot = (RelativeLayout) vp;
            final TaskbarLayoutState state;
            synchronized (STATES) {
                state = STATES.get(tbRoot);
            }
            if (state != null) {
                state.statusPanelRef = new WeakReference<View>(statusRoot);
                tbRoot.post(new Runnable() {
                    @Override
                    public void run() {
                        applyLayout(state);
                    }
                });
            }
        } catch (Throwable ignored) {}
    }

    static void onDarkIntensityChanged(View navLayout, float intensity) {
        if (navLayout == null) return;
        ViewParent vp = navLayout.getParent();
        if (!(vp instanceof RelativeLayout)) return;
        final TaskbarLayoutState state;
        synchronized (STATES) {
            state = STATES.get(vp);
        }
        if (state == null) return;
        state.darkIntensity = intensity;
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                refreshCustomButtonVisuals(state);
            }
        });
    }

    static void applyAll() {
        final ArrayList<TaskbarLayoutState> states = new ArrayList<TaskbarLayoutState>();
        synchronized (STATES) {
            for (TaskbarLayoutState st : STATES.values()) {
                if (st != null && st.rootRef.get() != null) {
                    states.add(st);
                }
            }
        }
        if (states.isEmpty()) {
            return;
        }
        Runnable task = new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < states.size(); i++) {
                    applyLayout(states.get(i));
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            MAIN.post(task);
        }
    }

    static View getTrackedAllAppsAnchor(int displayId) {
        synchronized (STATES) {
            for (Map.Entry<RelativeLayout, TaskbarLayoutState> entry : STATES.entrySet()) {
                RelativeLayout root = entry.getKey();
                TaskbarLayoutState state = entry.getValue();
                if (root == null || state == null || !root.isAttachedToWindow()) {
                    continue;
                }
                if (viewDisplayId(root) != displayId) {
                    continue;
                }
                if (state.customAllAppsBtn != null
                        && state.customAllAppsBtn.getParent() != null
                        && state.customAllAppsBtn.getVisibility() == View.VISIBLE
                        && state.customAllAppsBtn.getWidth() > 0) {
                    return state.customAllAppsBtn;
                }
                View allApps = state.allAppsSlotRef != null ? state.allAppsSlotRef.get() : null;
                if (allApps != null && allApps.getVisibility() == View.VISIBLE && allApps.getWidth() > 0) {
                    return allApps;
                }
                View tb = state.taskbarViewRef != null ? state.taskbarViewRef.get() : null;
                if (tb != null && tb.getVisibility() == View.VISIBLE) {
                    return tb;
                }
                return root;
            }
        }
        return null;
    }

    private static void applyLayout(final TaskbarLayoutState state) {
        if (state == null || state.applying) {
            return;
        }
        final RelativeLayout root = state.rootRef.get();
        if (root == null) {
            return;
        }
        state.applying = true;
        try {
            Context ctx = root.getContext();
            boolean builtIn = LauncherDexTaskbarHook.isBuiltInViewPublic(root);
            boolean active = LauncherDexTaskbarHook.isTaskbarLayoutActiveForDisplay(builtIn);

            refreshRootSiblings(root, state);

            View finderSlot = state.finderSlotRef != null ? state.finderSlotRef.get() : null;
            View allAppsSlot = state.allAppsSlotRef != null ? state.allAppsSlotRef.get() : null;
            View appsSlot = state.appsSlotRef != null ? state.appsSlotRef.get() : null;
            LinearLayout taskbarView = state.taskbarViewRef != null ? state.taskbarViewRef.get() : null;
            View navButtons = state.navButtonsRef != null ? state.navButtonsRef.get() : null;
            View statusPanel = state.statusPanelRef != null ? state.statusPanelRef.get() : null;
            View rightContextual = state.rightContextualRef != null ? state.rightContextualRef.get() : null;

            if (!active) {
                restoreStockLayout(ctx, root, state, builtIn, finderSlot, allAppsSlot, appsSlot,
                        taskbarView, navButtons, statusPanel, rightContextual);
                return;
            }

            // Sample Samsung's original visibility states before we hide them.
            if (navButtons != null) {
                int curVis = navButtons.getVisibility();
                if (curVis == View.VISIBLE) {
                    state.origNavVisible = true;
                } else if (!state.weHidNav) {
                    state.origNavVisible = false;
                }
                state.weHidNav = true;
                if (curVis != View.GONE) {
                    navButtons.setVisibility(View.GONE);
                }
            }
            if (finderSlot != null) {
                int curVis = finderSlot.getVisibility();
                if (curVis == View.VISIBLE) {
                    state.origFinderVisible = true;
                } else if (!state.weHidFinder) {
                    state.origFinderVisible = false;
                }
            }
            if (allAppsSlot != null) {
                int curVis = allAppsSlot.getVisibility();
                if (curVis == View.VISIBLE) {
                    state.origAllAppsVisible = true;
                } else if (!state.weHidAllApps) {
                    state.origAllAppsVisible = false;
                }
            }

            int wantAlign = LauncherDexTaskbarHook.getTaskbarAlignmentSetting(builtIn);
            int homeStyle = LauncherDexTaskbarHook.getTaskbarHomeStyleSetting(builtIn);
            int homeSliverDp = LauncherDexTaskbarHook.getTaskbarHomeSliverDpSetting(builtIn);
            String rawSpec = LauncherDexTaskbarHook.getTaskbarLayoutSpecSetting(builtIn);
            boolean legacyFinder = LauncherDexTaskbarHook.getLegacyShowFinderSetting(builtIn);
            List<ModConfig.TaskbarItemSpec> items = ModConfig.parseTaskbarLayout(rawSpec, legacyFinder);

            // Ensure our 3 custom zone containers exist inside TaskbarRoot.
            ensureZoneContainers(ctx, root, state);

            // Partition items into the 4 zones preserving exact user order.
            List<View> leftViews = new ArrayList<View>();
            List<View> mainDesired = new ArrayList<View>();
            List<View> rightViews = new ArrayList<View>();
            List<View> farRightViews = new ArrayList<View>();

            boolean stockFinderWantedInMain = false;
            boolean stockAllAppsWantedInMain = false;

            for (int i = 0; i < items.size(); i++) {
                ModConfig.TaskbarItemSpec item = items.get(i);
                if (item == null || !item.visible) {
                    continue;
                }
                String zone = item.zone;
                if (ModConfig.TB_ITEM_APPS.equals(item.id)) {
                    if (appsSlot != null && taskbarView != null && appsSlot.getParent() == taskbarView) {
                        mainDesired.add(appsSlot);
                    }
                    continue;
                }
                if (ModConfig.TB_ITEM_FINDER.equals(item.id)) {
                    if (ModConfig.TB_ZONE_MAIN.equals(zone)) {
                        stockFinderWantedInMain = true;
                        if (finderSlot != null && taskbarView != null && finderSlot.getParent() == taskbarView) {
                            mainDesired.add(finderSlot);
                        }
                    } else {
                        View v = getOrCreateFinderButton(ctx, state);
                        addToZoneList(zone, v, leftViews, mainDesired, rightViews, farRightViews);
                    }
                    continue;
                }
                if (ModConfig.TB_ITEM_ALL_APPS.equals(item.id)) {
                    if (ModConfig.TB_ZONE_MAIN.equals(zone)) {
                        stockAllAppsWantedInMain = true;
                        if (allAppsSlot != null && taskbarView != null && allAppsSlot.getParent() == taskbarView) {
                            mainDesired.add(allAppsSlot);
                        }
                    } else {
                        View v = getOrCreateAllAppsButton(ctx, state);
                        addToZoneList(zone, v, leftViews, mainDesired, rightViews, farRightViews);
                    }
                    continue;
                }
                if (ModConfig.TB_ITEM_BACK.equals(item.id)) {
                    View v = getOrCreateNavButton(ctx, state, NAV_TYPE_BACK, KeyEvent.KEYCODE_BACK, "Back");
                    addToZoneList(zone, v, leftViews, mainDesired, rightViews, farRightViews);
                    continue;
                }
                if (ModConfig.TB_ITEM_HOME.equals(item.id)) {
                    View v = (homeStyle == 1)
                            ? getOrCreateHomeSliver(ctx, state, homeSliverDp)
                            : getOrCreateNavButton(ctx, state, NAV_TYPE_HOME, KeyEvent.KEYCODE_HOME, "Home / Show desktop");
                    addToZoneList(zone, v, leftViews, mainDesired, rightViews, farRightViews);
                    continue;
                }
                if (ModConfig.TB_ITEM_RECENTS.equals(item.id)) {
                    View v = getOrCreateNavButton(ctx, state, NAV_TYPE_RECENTS, KeyEvent.KEYCODE_APP_SWITCH, "Recents");
                    addToZoneList(zone, v, leftViews, mainDesired, rightViews, farRightViews);
                }
            }

            // Toggle stock Finder & App Drawer visibility inside TaskbarView.
            if (finderSlot != null) {
                if (!stockFinderWantedInMain) {
                    state.weHidFinder = true;
                    if (finderSlot.getVisibility() != View.GONE) {
                        finderSlot.setVisibility(View.GONE);
                    }
                } else if (state.weHidFinder) {
                    state.weHidFinder = false;
                    int wantVis = state.origFinderVisible ? View.VISIBLE : View.GONE;
                    if (finderSlot.getVisibility() != wantVis) {
                        finderSlot.setVisibility(wantVis);
                    }
                }
            }
            if (allAppsSlot != null) {
                if (!stockAllAppsWantedInMain) {
                    state.weHidAllApps = true;
                    if (allAppsSlot.getVisibility() != View.GONE) {
                        allAppsSlot.setVisibility(View.GONE);
                    }
                } else if (state.weHidAllApps) {
                    state.weHidAllApps = false;
                    int wantVis = state.origAllAppsVisible ? View.VISIBLE : View.GONE;
                    if (allAppsSlot.getVisibility() != wantVis) {
                        allAppsSlot.setVisibility(wantVis);
                    }
                }
            }

            // Refresh icons/tints/sizes on all custom buttons before placing them.
            refreshCustomButtonVisuals(state);

            // Sync children of our 3 custom LinearLayout zones (Left, Right before Status, Far Right).
            syncCustomZoneChildren(state.leftZone, leftViews);
            syncCustomZoneChildren(state.rightBeforeStatusZone, rightViews);
            syncCustomZoneChildren(state.farRightZone, farRightViews);

            // Sync custom buttons inside TaskbarView (Main Bar) + reorder via bringChildToFront (never detaching stock slots!).
            if (taskbarView != null && taskbarView.getParent() == root) {
                syncMainBarCustomAndOrder(taskbarView, mainDesired);
            }

            // Update zone visibilities.
            boolean leftVisible = !leftViews.isEmpty();
            boolean rightVisible = !rightViews.isEmpty();
            boolean farRightVisible = !farRightViews.isEmpty();
            setVisibilityIfChanged(state.leftZone, leftVisible ? View.VISIBLE : View.GONE);
            setVisibilityIfChanged(state.rightBeforeStatusZone, rightVisible ? View.VISIBLE : View.GONE);
            setVisibilityIfChanged(state.farRightZone, farRightVisible ? View.VISIBLE : View.GONE);

            // ---- Apply deterministic LTR RelativeLayout rules across all 4 zones + Status Panel ----
            // 1. Far Right Zone: flush against absolute right edge of TaskbarRoot.
            applyHorizontalRules(
                    state.farRightZone,
                    RelativeLayout.TRUE, // alignParentRight
                    0, 0, 0, 0,
                    0, 0);
            if (farRightVisible) {
                // Keep Far Right (e.g. Windows Show Desktop sliver) on top of empty right_contextual_button
                // so clicks on the very bottom-right corner pixel always hit it.
                if (root.indexOfChild(state.farRightZone) != root.getChildCount() - 1) {
                    state.farRightZone.bringToFront();
                }
            }

            // 2. Status Panel Container: WRAP_CONTENT, immediately LEFT_OF(farRightZone) or rightContextual.
            if (statusPanel != null && statusPanel.getParent() == root) {
                if (statusPanel.getId() == View.NO_ID) {
                    statusPanel.setId(View.generateViewId());
                }
                int spLeftOf = 0;
                int spAlignRight = 0;
                if (farRightVisible) {
                    spLeftOf = state.farRightZone.getId();
                } else if (rightContextual != null && rightContextual.getParent() == root
                        && rightContextual.getVisibility() != View.GONE
                        && rightContextual.getId() != View.NO_ID) {
                    spLeftOf = rightContextual.getId();
                } else {
                    spAlignRight = RelativeLayout.TRUE;
                }
                ensureWrapWidthAndRules(statusPanel, spAlignRight, 0, spLeftOf, 0, 0, 0, 0);
            }

            // 3. Right (Before Status) Zone: immediately LEFT_OF(statusPanel).
            {
                int rzLeftOf = 0;
                int rzAlignRight = 0;
                if (statusPanel != null && statusPanel.getParent() == root
                        && statusPanel.getVisibility() != View.GONE) {
                    rzLeftOf = statusPanel.getId();
                } else if (farRightVisible) {
                    rzLeftOf = state.farRightZone.getId();
                } else if (rightContextual != null && rightContextual.getParent() == root
                        && rightContextual.getVisibility() != View.GONE
                        && rightContextual.getId() != View.NO_ID) {
                    rzLeftOf = rightContextual.getId();
                } else {
                    rzAlignRight = RelativeLayout.TRUE;
                }
                applyHorizontalRules(
                        state.rightBeforeStatusZone,
                        rzAlignRight, 0, rzLeftOf, 0, 0,
                        dp(ctx, 2), dp(ctx, 2));
            }

            // 4. Left Edge Zone: flush on left edge.
            applyHorizontalRules(
                    state.leftZone,
                    0, RelativeLayout.TRUE, 0, 0, 0,
                    dp(ctx, 4), dp(ctx, 2));

            // 5. TaskbarView (Main Bar): Center or Left (bounded safely between Left Zone and Right/Status).
            if (taskbarView != null && taskbarView.getParent() == root) {
                ViewGroup.LayoutParams rawTbLp = taskbarView.getLayoutParams();
                if (rawTbLp instanceof RelativeLayout.LayoutParams) {
                    RelativeLayout.LayoutParams tbLp = (RelativeLayout.LayoutParams) rawTbLp;
                    if (!state.capturedTaskbarOrig) {
                        state.capturedTaskbarOrig = true;
                        state.origTaskbarGravity = taskbarView.getGravity();
                        state.origTaskbarMarginStart = tbLp.leftMargin;
                        state.origTaskbarMarginEnd = tbLp.rightMargin;
                    }
                    int tbAlignLeft = 0;
                    int tbRightOf = 0;
                    int tbLeftOf = 0;
                    int tbCenterH = 0;
                    int tbMarginLeft;
                    int tbMarginRight;
                    int tbGravity;

                    if (wantAlign == 1) {
                        if (leftVisible) {
                            tbRightOf = state.leftZone.getId();
                            tbMarginLeft = dp(ctx, 4);
                        } else {
                            tbAlignLeft = RelativeLayout.TRUE;
                            tbMarginLeft = dp(ctx, 8);
                        }
                        if (rightVisible) {
                            tbLeftOf = state.rightBeforeStatusZone.getId();
                        } else if (statusPanel != null && statusPanel.getParent() == root
                                && statusPanel.getVisibility() != View.GONE) {
                            tbLeftOf = statusPanel.getId();
                        } else if (farRightVisible) {
                            tbLeftOf = state.farRightZone.getId();
                        } else if (rightContextual != null && rightContextual.getParent() == root
                                && rightContextual.getVisibility() != View.GONE
                                && rightContextual.getId() != View.NO_ID) {
                            tbLeftOf = rightContextual.getId();
                        }
                        tbMarginRight = dp(ctx, 6);
                        tbGravity = Gravity.LEFT | Gravity.CENTER_VERTICAL;
                    } else {
                        tbCenterH = RelativeLayout.TRUE;
                        tbMarginLeft = state.origTaskbarMarginStart;
                        tbMarginRight = state.origTaskbarMarginEnd;
                        tbGravity = state.origTaskbarGravity;
                    }

                    applyHorizontalRules(
                            taskbarView,
                            0, tbAlignLeft, tbLeftOf, tbRightOf, tbCenterH,
                            tbMarginLeft, tbMarginRight);
                    if (taskbarView.getGravity() != tbGravity) {
                        taskbarView.setGravity(tbGravity);
                    }
                }
            }

            final String sig = (builtIn ? "int" : "ext") + "|align=" + wantAlign
                    + "|home=" + homeStyle + ":" + homeSliverDp
                    + "|L=" + leftViews.size() + "|M=" + mainDesired.size()
                    + "|R=" + rightViews.size() + "|FR=" + farRightViews.size()
                    + "|" + rawSpec;
            if (!sig.equals(state.lastLoggedSig)) {
                state.lastLoggedSig = sig;
                root.post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            View sp = state.statusPanelRef != null ? state.statusPanelRef.get() : null;
                            View tb = state.taskbarViewRef != null ? state.taskbarViewRef.get() : null;
                            XposedBridge.log(TAG + ": taskbar zones applied ("
                                    + (builtIn ? "internal" : "external")
                                    + ") rootW=" + root.getWidth()
                                    + " L=" + boundsStr(state.leftZone)
                                    + " M=" + boundsStr(tb)
                                    + " R=" + boundsStr(state.rightBeforeStatusZone)
                                    + " S=" + boundsStr(sp)
                                    + " FR=" + boundsStr(state.farRightZone));
                        } catch (Throwable ignored) {}
                    }
                });
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": taskbar layout apply failed: " + error);
        } finally {
            state.applying = false;
        }
    }

    private static String boundsStr(View v) {
        if (v == null || v.getVisibility() == View.GONE) return "GONE";
        return "[" + v.getLeft() + ".." + v.getRight() + "]";
    }

    private static void restoreStockLayout(
            Context ctx,
            RelativeLayout root,
            TaskbarLayoutState state,
            boolean builtIn,
            View finderSlot,
            View allAppsSlot,
            View appsSlot,
            LinearLayout taskbarView,
            View navButtons,
            View statusPanel,
            View rightContextual) {
        state.lastLoggedSig = null;
        if (state.leftZone != null) {
            state.leftZone.removeAllViews();
            setVisibilityIfChanged(state.leftZone, View.GONE);
        }
        if (state.rightBeforeStatusZone != null) {
            state.rightBeforeStatusZone.removeAllViews();
            setVisibilityIfChanged(state.rightBeforeStatusZone, View.GONE);
        }
        if (state.farRightZone != null) {
            state.farRightZone.removeAllViews();
            setVisibilityIfChanged(state.farRightZone, View.GONE);
        }
        if (taskbarView != null) {
            removeCustomViewsFrom(taskbarView);
            List<View> stockOrder = new ArrayList<View>();
            if (finderSlot != null && finderSlot.getParent() == taskbarView) stockOrder.add(finderSlot);
            if (allAppsSlot != null && allAppsSlot.getParent() == taskbarView) stockOrder.add(allAppsSlot);
            if (appsSlot != null && appsSlot.getParent() == taskbarView) stockOrder.add(appsSlot);
            reorderWithoutDetach(taskbarView, stockOrder);
            if (state.capturedTaskbarOrig) {
                applyHorizontalRules(
                        taskbarView, 0, 0, 0, 0, RelativeLayout.TRUE,
                        state.origTaskbarMarginStart, state.origTaskbarMarginEnd);
                if (taskbarView.getGravity() != state.origTaskbarGravity) {
                    taskbarView.setGravity(state.origTaskbarGravity);
                }
            }
        }
        if (statusPanel != null && statusPanel.getParent() == root) {
            if (rightContextual != null && rightContextual.getParent() == root
                    && rightContextual.getId() != View.NO_ID) {
                ensureWrapWidthAndRules(statusPanel, 0, 0, rightContextual.getId(), 0, 0, 0, 0);
            } else {
                ensureWrapWidthAndRules(statusPanel, RelativeLayout.TRUE, 0, 0, 0, 0, 0, 0);
            }
        }
        if (finderSlot != null && state.weHidFinder) {
            state.weHidFinder = false;
            setVisibilityIfChanged(finderSlot, state.origFinderVisible ? View.VISIBLE : View.GONE);
        }
        if (allAppsSlot != null && state.weHidAllApps) {
            state.weHidAllApps = false;
            setVisibilityIfChanged(allAppsSlot, state.origAllAppsVisible ? View.VISIBLE : View.GONE);
        }
        if (navButtons != null && state.weHidNav) {
            state.weHidNav = false;
            int wantVis = (!isGestureNavigation(ctx) && state.origNavVisible) ? View.VISIBLE : View.GONE;
            setVisibilityIfChanged(navButtons, wantVis);
        }
    }

    private static void addToZoneList(
            String zone,
            View v,
            List<View> left,
            List<View> main,
            List<View> right,
            List<View> farRight) {
        if (v == null) return;
        if (ModConfig.TB_ZONE_LEFT.equals(zone)) {
            left.add(v);
        } else if (ModConfig.TB_ZONE_RIGHT.equals(zone)) {
            right.add(v);
        } else if (ModConfig.TB_ZONE_FAR_RIGHT.equals(zone)) {
            farRight.add(v);
        } else {
            main.add(v);
        }
    }

    private static void ensureZoneContainers(Context ctx, RelativeLayout root, TaskbarLayoutState state) {
        if (state.leftZone == null || state.leftZone.getParent() != root) {
            state.leftZone = createZoneContainer(ctx, root, state.taskbarHeightViewId);
        }
        if (state.rightBeforeStatusZone == null || state.rightBeforeStatusZone.getParent() != root) {
            state.rightBeforeStatusZone = createZoneContainer(ctx, root, state.taskbarHeightViewId);
        }
        if (state.farRightZone == null || state.farRightZone.getParent() != root) {
            state.farRightZone = createZoneContainer(ctx, root, state.taskbarHeightViewId);
        }
    }

    private static LinearLayout createZoneContainer(Context ctx, RelativeLayout root, int heightViewId) {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setId(View.generateViewId());
        ll.setOrientation(LinearLayout.HORIZONTAL);
        ll.setGravity(Gravity.CENTER_VERTICAL);
        ll.setClipChildren(false);
        ll.setClipToPadding(false);
        ll.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
        if (heightViewId != 0 && heightViewId != View.NO_ID) {
            lp.addRule(RelativeLayout.ALIGN_TOP, heightViewId);
        }
        lp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        root.addView(ll, lp);
        return ll;
    }

    private static void syncCustomZoneChildren(LinearLayout zone, List<View> desired) {
        if (zone == null) return;
        boolean matches = (zone.getChildCount() == desired.size());
        if (matches) {
            for (int i = 0; i < desired.size(); i++) {
                if (zone.getChildAt(i) != desired.get(i)) {
                    matches = false;
                    break;
                }
            }
        }
        if (matches) {
            return;
        }
        // Detach custom views from any previous parent (only our own custom views live in desired for zones).
        zone.removeAllViews();
        for (int i = 0; i < desired.size(); i++) {
            View v = desired.get(i);
            detachFromParent(v);
            zone.addView(v);
        }
    }

    private static void syncMainBarCustomAndOrder(LinearLayout taskbarView, List<View> desiredInMain) {
        // 1. Remove any of OUR custom buttons that are no longer assigned to main bar.
        for (int i = taskbarView.getChildCount() - 1; i >= 0; i--) {
            View child = taskbarView.getChildAt(i);
            if (isCustomItemView(child) && !desiredInMain.contains(child)) {
                taskbarView.removeViewAt(i);
            }
        }
        // 2. Attach any of OUR custom buttons newly assigned to main bar.
        for (int i = 0; i < desiredInMain.size(); i++) {
            View v = desiredInMain.get(i);
            if (isCustomItemView(v) && v.getParent() != taskbarView) {
                detachFromParent(v);
                taskbarView.addView(v);
            }
        }
        // 3. Reorder ALL children inside TaskbarView in-place via bringChildToFront() (zero detach!).
        reorderWithoutDetach(taskbarView, desiredInMain);
    }

    private static void removeCustomViewsFrom(ViewGroup group) {
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            if (isCustomItemView(group.getChildAt(i))) {
                group.removeViewAt(i);
            }
        }
    }

    private static boolean isCustomItemView(View v) {
        return v != null && TAG_CUSTOM_ITEM.equals(v.getTag());
    }

    private static void detachFromParent(View v) {
        if (v == null) return;
        ViewParent vp = v.getParent();
        if (vp instanceof ViewGroup) {
            ((ViewGroup) vp).removeView(v);
        }
    }

    private static void reorderWithoutDetach(LinearLayout group, List<View> primaryOrder) {
        int childCount = group.getChildCount();
        List<View> target = new ArrayList<View>(childCount);
        for (int i = 0; i < primaryOrder.size(); i++) {
            View v = primaryOrder.get(i);
            if (v != null && v.getParent() == group && !target.contains(v)) {
                target.add(v);
            }
        }
        for (int i = 0; i < childCount; i++) {
            View existing = group.getChildAt(i);
            if (existing != null && !target.contains(existing)) {
                target.add(existing);
            }
        }
        if (target.size() != childCount) {
            return;
        }
        boolean already = true;
        for (int i = 0; i < childCount; i++) {
            if (group.getChildAt(i) != target.get(i)) {
                already = false;
                break;
            }
        }
        if (already) {
            return;
        }
        for (int i = 0; i < target.size(); i++) {
            group.bringChildToFront(target.get(i));
        }
        group.requestLayout();
        group.invalidate();
    }

    private static void ensureWrapWidthAndRules(
            View view,
            int alignRight,
            int alignLeft,
            int leftOf,
            int rightOf,
            int centerH,
            int marginLeft,
            int marginRight) {
        ViewGroup.LayoutParams raw = view.getLayoutParams();
        if (!(raw instanceof RelativeLayout.LayoutParams)) {
            return;
        }
        RelativeLayout.LayoutParams lp = (RelativeLayout.LayoutParams) raw;
        boolean widthNeedsFix = (lp.width != ViewGroup.LayoutParams.WRAP_CONTENT);
        if (widthNeedsFix) {
            lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
        }
        boolean rulesChanged = applyHorizontalRulesInternal(
                lp, alignRight, alignLeft, leftOf, rightOf, centerH, marginLeft, marginRight);
        if (widthNeedsFix || rulesChanged) {
            view.setLayoutParams(lp);
        }
    }

    private static void applyHorizontalRules(
            View view,
            int alignRight,
            int alignLeft,
            int leftOf,
            int rightOf,
            int centerH,
            int marginLeft,
            int marginRight) {
        if (view == null) return;
        ViewGroup.LayoutParams raw = view.getLayoutParams();
        if (!(raw instanceof RelativeLayout.LayoutParams)) {
            return;
        }
        RelativeLayout.LayoutParams lp = (RelativeLayout.LayoutParams) raw;
        if (applyHorizontalRulesInternal(lp, alignRight, alignLeft, leftOf, rightOf, centerH, marginLeft, marginRight)) {
            view.setLayoutParams(lp);
        }
    }

    /**
     * Compares and updates ONLY resolved LTR horizontal rules (TaskbarRoot is hardcoded LTR)
     * so repeated layout passes never thrash or leave stale START/END rules behind.
     */
    private static boolean applyHorizontalRulesInternal(
            RelativeLayout.LayoutParams lp,
            int alignRight,
            int alignLeft,
            int leftOf,
            int rightOf,
            int centerH,
            int marginLeft,
            int marginRight) {
        int[] rules = lp.getRules();
        boolean changed = rules[RelativeLayout.ALIGN_PARENT_RIGHT] != alignRight
                || rules[RelativeLayout.ALIGN_PARENT_LEFT] != alignLeft
                || rules[RelativeLayout.LEFT_OF] != leftOf
                || rules[RelativeLayout.RIGHT_OF] != rightOf
                || rules[RelativeLayout.CENTER_HORIZONTAL] != centerH
                || lp.leftMargin != marginLeft
                || lp.rightMargin != marginRight;
        if (!changed) {
            return false;
        }
        lp.removeRule(RelativeLayout.ALIGN_PARENT_START);
        lp.removeRule(RelativeLayout.ALIGN_PARENT_END);
        lp.removeRule(RelativeLayout.ALIGN_PARENT_LEFT);
        lp.removeRule(RelativeLayout.ALIGN_PARENT_RIGHT);
        lp.removeRule(RelativeLayout.START_OF);
        lp.removeRule(RelativeLayout.END_OF);
        lp.removeRule(RelativeLayout.LEFT_OF);
        lp.removeRule(RelativeLayout.RIGHT_OF);
        lp.removeRule(RelativeLayout.CENTER_HORIZONTAL);
        if (alignRight != 0) lp.addRule(RelativeLayout.ALIGN_PARENT_RIGHT);
        if (alignLeft != 0) lp.addRule(RelativeLayout.ALIGN_PARENT_LEFT);
        if (leftOf != 0) lp.addRule(RelativeLayout.LEFT_OF, leftOf);
        if (rightOf != 0) lp.addRule(RelativeLayout.RIGHT_OF, rightOf);
        if (centerH != 0) lp.addRule(RelativeLayout.CENTER_HORIZONTAL);
        lp.leftMargin = marginLeft;
        lp.rightMargin = marginRight;
        return true;
    }

    private static void setVisibilityIfChanged(View v, int vis) {
        if (v != null && v.getVisibility() != vis) {
            v.setVisibility(vis);
        }
    }

    // ---- Custom Taskbar Button Factories ----

    private static FrameLayout getOrCreateNavButton(
            Context ctx,
            final TaskbarLayoutState state,
            final int buttonType,
            final int keyCode,
            String tooltip) {
        FrameLayout existing;
        if (buttonType == NAV_TYPE_BACK) {
            existing = state.customBackBtn;
        } else if (buttonType == NAV_TYPE_HOME) {
            existing = state.customHomeIconBtn;
        } else {
            existing = state.customRecentsBtn;
        }
        if (existing != null) {
            return existing;
        }

        FrameLayout btn = buildIconButtonShell(ctx, tooltip);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                LauncherStartMenuOverlay.dismissAll();
                triggerNavKeyAction(state, v, buttonType, keyCode);
            }
        });

        if (buttonType == NAV_TYPE_BACK) {
            state.customBackBtn = btn;
        } else if (buttonType == NAV_TYPE_HOME) {
            state.customHomeIconBtn = btn;
        } else {
            state.customRecentsBtn = btn;
        }
        return btn;
    }

    private static ShowDesktopSliverView getOrCreateHomeSliver(
            Context ctx,
            final TaskbarLayoutState state,
            int thicknessDp) {
        if (state.customHomeSliverBtn == null) {
            ShowDesktopSliverView sliver = new ShowDesktopSliverView(ctx);
            sliver.setTag(TAG_CUSTOM_ITEM);
            sliver.setClickable(true);
            sliver.setFocusable(false);
            sliver.setContentDescription("Show desktop");
            sliver.setTooltipText("Show desktop");
            sliver.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    LauncherStartMenuOverlay.dismissAll();
                    triggerNavKeyAction(state, v, NAV_TYPE_HOME, KeyEvent.KEYCODE_HOME);
                }
            });
            state.customHomeSliverBtn = sliver;
        }
        int widthPx = Math.max(dp(ctx, 6), dp(ctx, thicknessDp));
        ViewGroup.LayoutParams rawLp = state.customHomeSliverBtn.getLayoutParams();
        if (!(rawLp instanceof LinearLayout.LayoutParams) || rawLp.width != widthPx
                || rawLp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
            state.customHomeSliverBtn.setLayoutParams(
                    new LinearLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        return state.customHomeSliverBtn;
    }

    private static FrameLayout getOrCreateAllAppsButton(Context ctx, final TaskbarLayoutState state) {
        if (state.customAllAppsBtn != null) {
            return state.customAllAppsBtn;
        }
        FrameLayout btn = buildIconButtonShell(ctx, "Apps");
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                int displayId = viewDisplayId(v);
                if (LauncherDexTaskbarHook.isCustomAppDrawerEnabledForDisplay(displayId)) {
                    LauncherDexTaskbarHook.dismissSystemDialogsAndPanelsPublic(v.getContext());
                    LauncherStartMenuOverlay.toggle(v.getContext(), displayId, v);
                    return;
                }
                // Trigger Samsung's native TaskbarViewModel.f(v) so stock app drawer opens anchored here.
                Object binding = state.bindingRef != null ? state.bindingRef.get() : null;
                if (binding != null) {
                    Object vm = LauncherDexTaskbarHook.field(binding, "u");
                    if (vm != null) {
                        try {
                            Method f = vm.getClass().getDeclaredMethod("f", View.class);
                            f.setAccessible(true);
                            f.invoke(vm, v);
                            return;
                        } catch (Throwable ignored) {}
                    }
                }
                View stockImg = state.allAppsImageRef != null ? state.allAppsImageRef.get() : null;
                if (stockImg != null) {
                    stockImg.performClick();
                }
            }
        });
        state.customAllAppsBtn = btn;
        return btn;
    }

    private static FrameLayout getOrCreateFinderButton(Context ctx, final TaskbarLayoutState state) {
        if (state.customFinderBtn != null) {
            return state.customFinderBtn;
        }
        FrameLayout btn = buildIconButtonShell(ctx, "Search");
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                LauncherStartMenuOverlay.dismissAll();
                // Invoke LJ6/b._internalCallbackOnClick(1, v) so Samsung Finder reads THIS button's screen X/Y!
                Object binding = state.bindingRef != null ? state.bindingRef.get() : null;
                if (binding != null) {
                    try {
                        Method m = binding.getClass().getMethod("_internalCallbackOnClick", int.class, View.class);
                        m.invoke(binding, Integer.valueOf(1), v);
                        return;
                    } catch (Throwable ignored) {}
                }
                View stockFinder = state.finderSlotRef != null ? state.finderSlotRef.get() : null;
                if (stockFinder != null) {
                    stockFinder.performClick();
                }
            }
        });
        state.customFinderBtn = btn;
        return btn;
    }

    private static FrameLayout buildIconButtonShell(Context ctx, String tooltip) {
        final FrameLayout box = new FrameLayout(ctx);
        box.setTag(TAG_CUSTOM_ITEM);
        box.setClickable(true);
        box.setFocusable(false);
        box.setContentDescription(tooltip);
        box.setTooltipText(tooltip);

        final GradientDrawable hoverBg = new GradientDrawable();
        hoverBg.setCornerRadius(dp(ctx, 10));
        hoverBg.setColor(Color.TRANSPARENT);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(ctx, 10));
        box.setBackground(new RippleDrawable(ColorStateList.valueOf(0x38FFFFFF), hoverBg, mask));

        box.setOnHoverListener(new View.OnHoverListener() {
            @Override
            public boolean onHover(View v, MotionEvent event) {
                int act = event.getActionMasked();
                if (act == MotionEvent.ACTION_HOVER_ENTER) {
                    Object darkTag = v.getTag(0x7f0a0001);
                    boolean darkIcons = Boolean.TRUE.equals(darkTag);
                    hoverBg.setColor(darkIcons ? 0x1A000000 : 0x24FFFFFF);
                } else if (act == MotionEvent.ACTION_HOVER_EXIT) {
                    hoverBg.setColor(Color.TRANSPARENT);
                }
                return false;
            }
        });

        ImageView iv = new ImageView(ctx);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams ivLp = new FrameLayout.LayoutParams(
                dp(ctx, 20), dp(ctx, 20), Gravity.CENTER);
        box.addView(iv, ivLp);
        return box;
    }

    private static void refreshCustomButtonVisuals(TaskbarLayoutState state) {
        RelativeLayout root = state.rootRef.get();
        if (root == null) return;
        Context ctx = root.getContext();
        boolean builtIn = LauncherDexTaskbarHook.isBuiltInViewPublic(root);
        float iconScale = LauncherDexTaskbarHook.getTaskbarIconScaleFactor(builtIn);
        float clampedScale = Math.max(0.70f, Math.min(1.40f, iconScale));

        float intensity = effectiveDarkIntensity(ctx, state);
        boolean darkIcons = intensity > 0.5f;
        int glyphColor = darkIcons ? 0xEB000000 : 0xFFFFFFFF;
        int defaultBtnW = Math.max(dp(ctx, 34), Math.round(dp(ctx, 44) * clampedScale));
        int iconPx = Math.max(dp(ctx, 18), Math.round(dp(ctx, 22) * clampedScale));

        updateNavButtonVisual(state.customBackBtn, state, NAV_TYPE_BACK, intensity, glyphColor, darkIcons, defaultBtnW, iconPx, clampedScale);
        updateNavButtonVisual(state.customHomeIconBtn, state, NAV_TYPE_HOME, intensity, glyphColor, darkIcons, defaultBtnW, iconPx, clampedScale);
        updateNavButtonVisual(state.customRecentsBtn, state, NAV_TYPE_RECENTS, intensity, glyphColor, darkIcons, defaultBtnW, iconPx, clampedScale);

        if (state.customHomeSliverBtn != null) {
            state.customHomeSliverBtn.setDarkIcons(darkIcons);
        }

        if (state.customAllAppsBtn != null) {
            View stockAllApps = state.allAppsImageRef != null ? state.allAppsImageRef.get() : null;
            Drawable d = extractClonedDrawable(stockAllApps);
            boolean nativeDrawable = (d != null);
            if (d == null) {
                d = new NavGlyphDrawable(NavGlyphDrawable.KIND_ALL_APPS, glyphColor);
            }
            applyIconButtonMetrics(state.customAllAppsBtn, d, darkIcons, defaultBtnW,
                    Math.round(iconPx * 1.15f), nativeDrawable && Math.abs(clampedScale - 1.0f) < 0.05f);
        }

        if (state.customFinderBtn != null) {
            View stockFinder = state.finderSlotRef != null ? state.finderSlotRef.get() : null;
            Drawable d = extractClonedDrawable(stockFinder);
            boolean nativeDrawable = (d != null);
            if (d == null) {
                d = new NavGlyphDrawable(NavGlyphDrawable.KIND_FINDER, glyphColor);
            }
            applyIconButtonMetrics(state.customFinderBtn, d, darkIcons, defaultBtnW,
                    iconPx, nativeDrawable && Math.abs(clampedScale - 1.0f) < 0.05f);
        }
    }

    private static void updateNavButtonVisual(
            FrameLayout btn,
            TaskbarLayoutState state,
            int navType,
            float intensity,
            int glyphColor,
            boolean darkIcons,
            int defaultBtnW,
            int iconPx,
            float iconScale) {
        if (btn == null) return;
        View nativeBtn = findNativeNavButton(state, navType);
        int btnW = defaultBtnW;
        if (nativeBtn != null) {
            ViewGroup.LayoutParams nlp = nativeBtn.getLayoutParams();
            if (nlp != null && nlp.width > 0) {
                btnW = nlp.width;
            }
        }
        Drawable d = extractClonedDrawable(nativeBtn);
        boolean useNativeCenter = false;
        if (d != null) {
            if (d instanceof LayerDrawable && ((LayerDrawable) d).getNumberOfLayers() >= 2) {
                // Mirror Samsung's exact 2-layer light/dark alpha crossfade without SRC_IN washout!
                LayerDrawable ld = (LayerDrawable) d;
                Drawable lightLayer = ld.getDrawable(0);
                Drawable darkLayer = ld.getDrawable(1);
                if (lightLayer != null) {
                    lightLayer.mutate().setAlpha(Math.round((1f - intensity) * 255f));
                }
                if (darkLayer != null) {
                    darkLayer.mutate().setAlpha(Math.round(intensity * 255f));
                }
                ld.invalidateSelf();
            } else {
                d.setColorFilter(new PorterDuffColorFilter(glyphColor, PorterDuff.Mode.SRC_IN));
            }
            int iw = d.getIntrinsicWidth();
            int ih = d.getIntrinsicHeight();
            useNativeCenter = (iw > 0 && ih > 0 && iw <= btnW && Math.abs(iconScale - 1.0f) < 0.05f);
        } else {
            int kind = (navType == NAV_TYPE_BACK)
                    ? NavGlyphDrawable.KIND_BACK
                    : (navType == NAV_TYPE_HOME ? NavGlyphDrawable.KIND_HOME : NavGlyphDrawable.KIND_RECENTS);
            d = new NavGlyphDrawable(kind, glyphColor);
        }
        applyIconButtonMetrics(btn, d, darkIcons, btnW, iconPx, useNativeCenter);
    }

    private static void applyIconButtonMetrics(
            FrameLayout btn,
            Drawable drawable,
            boolean darkIcons,
            int btnW,
            int iconPx,
            boolean useNativeCenter) {
        btn.setTag(0x7f0a0001, Boolean.valueOf(darkIcons));
        ViewGroup.LayoutParams raw = btn.getLayoutParams();
        if (!(raw instanceof LinearLayout.LayoutParams) || raw.width != btnW
                || raw.height != ViewGroup.LayoutParams.MATCH_PARENT) {
            btn.setLayoutParams(new LinearLayout.LayoutParams(btnW, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        if (btn.getChildCount() > 0 && btn.getChildAt(0) instanceof ImageView) {
            ImageView iv = (ImageView) btn.getChildAt(0);
            int targetW = useNativeCenter ? ViewGroup.LayoutParams.MATCH_PARENT : iconPx;
            int targetH = useNativeCenter ? ViewGroup.LayoutParams.MATCH_PARENT : iconPx;
            ImageView.ScaleType targetScale = useNativeCenter
                    ? ImageView.ScaleType.CENTER : ImageView.ScaleType.FIT_CENTER;
            if (iv.getScaleType() != targetScale) {
                iv.setScaleType(targetScale);
            }
            ViewGroup.LayoutParams ivLp = iv.getLayoutParams();
            if (ivLp != null && (ivLp.width != targetW || ivLp.height != targetH)) {
                ivLp.width = targetW;
                ivLp.height = targetH;
                iv.setLayoutParams(ivLp);
            }
            iv.setImageDrawable(drawable);
        }
    }

    private static Drawable extractClonedDrawable(View view) {
        if (!(view instanceof ImageView)) return null;
        try {
            Drawable orig = ((ImageView) view).getDrawable();
            if (orig == null) return null;
            Drawable.ConstantState cs = orig.getConstantState();
            if (cs != null) {
                return cs.newDrawable().mutate();
            }
            return orig;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static float effectiveDarkIntensity(Context ctx, TaskbarLayoutState state) {
        View nav = state.navButtonsRef != null ? state.navButtonsRef.get() : null;
        float intensity = readDarkIntensity(nav);
        if (intensity >= 0f) {
            state.darkIntensity = intensity;
        }
        if (state.darkIntensity >= 0f) {
            return Math.max(0f, Math.min(1f, state.darkIntensity));
        }
        int night = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_NO ? 1f : 0f;
    }

    private static float readDarkIntensity(View navLayout) {
        if (navLayout == null) return -1f;
        try {
            Object val = navLayout.getClass().getMethod("getLastDarkIntensity").invoke(navLayout);
            if (val instanceof Float) {
                return ((Float) val).floatValue();
            }
        } catch (Throwable ignored) {}
        return -1f;
    }

    // ---- Native Samsung Nav Action Dispatch ----

    private static View findNativeNavButton(TaskbarLayoutState state, int buttonType) {
        View nav = state.navButtonsRef != null ? state.navButtonsRef.get() : null;
        if (nav == null) return null;
        try {
            Object mapObj = LauncherDexTaskbarHook.field(nav, "e");
            if (mapObj instanceof Map) {
                Object btn = ((Map<?, ?>) mapObj).get(Integer.valueOf(buttonType));
                if (btn instanceof View) {
                    return (View) btn;
                }
            }
        } catch (Throwable ignored) {}
        if (nav instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) nav;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View c = vg.getChildAt(i);
                if (c == null) continue;
                try {
                    Object t = c.getClass().getMethod("getButtonType").invoke(c);
                    if (t instanceof Integer && ((Integer) t).intValue() == buttonType) {
                        return c;
                    }
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private static void triggerNavKeyAction(
            TaskbarLayoutState state,
            View clickedView,
            int buttonType,
            int keyCode) {
        // 1. Primary path: invoke Samsung's exact hidden NavigationBarKeyButtonView key pipeline.
        View nativeBtn = findNativeNavButton(state, buttonType);
        if (nativeBtn != null) {
            try {
                long now = SystemClock.uptimeMillis();
                try {
                    Field downField = nativeBtn.getClass().getDeclaredField("h");
                    downField.setAccessible(true);
                    downField.setLong(nativeBtn, now);
                } catch (Throwable ignored) {}
                Method sendKey = nativeBtn.getClass().getDeclaredMethod("a", int.class, int.class, int.class);
                sendKey.setAccessible(true);
                sendKey.invoke(nativeBtn, Integer.valueOf(KeyEvent.ACTION_DOWN), Integer.valueOf(0), Integer.valueOf(keyCode));
                sendKey.invoke(nativeBtn, Integer.valueOf(KeyEvent.ACTION_UP), Integer.valueOf(0), Integer.valueOf(keyCode));
                return;
            } catch (Throwable error) {
                XposedBridge.log(TAG + ": native nav dispatch fallback (" + keyCode + "): " + error);
            }
        }

        // 2. Fallback path (works even in Gesture Navigation mode when no native buttons are inflated):
        //    inject KeyEvent directly via Samsung launcher's KeyEventCompat + InputManagerCompat.
        int displayId = viewDisplayId(clickedView);
        ClassLoader cl = clickedView.getClass().getClassLoader();
        RelativeLayout root = state.rootRef.get();
        if (root != null) {
            cl = root.getClass().getClassLoader();
        }
        injectDisplayKeyEvent(cl, displayId, keyCode);
    }

    private static void injectDisplayKeyEvent(ClassLoader loader, int displayId, int keyCode) {
        try {
            long now = SystemClock.uptimeMillis();
            int flags = KeyEvent.FLAG_FROM_SYSTEM;
            KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
                    -1, 0, flags, InputDevice.SOURCE_KEYBOARD);
            KeyEvent up = new KeyEvent(now, now + 10L, KeyEvent.ACTION_UP, keyCode, 0, 0,
                    -1, 0, flags, InputDevice.SOURCE_KEYBOARD);

            try {
                Class<?> keCompat = Class.forName("com.android.systemui.shared.launcher.KeyEventCompat", false, loader);
                Method setDisp = keCompat.getMethod("setDisplayId", KeyEvent.class, int.class);
                setDisp.invoke(null, down, Integer.valueOf(displayId));
                setDisp.invoke(null, up, Integer.valueOf(displayId));
            } catch (Throwable ignored) {}

            Class<?> imCompat = Class.forName("com.android.systemui.shared.launcher.InputManagerCompat", false, loader);
            Method inject = imCompat.getMethod("injectInputEvent", InputEvent.class, int.class);
            inject.invoke(null, down, Integer.valueOf(0));
            inject.invoke(null, up, Integer.valueOf(0));
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": fallback key inject failed (" + keyCode + "): " + error);
        }
    }

    // ---- Custom Views & Vector Fallback Icons ----

    /** Windows 10/11-style iconless clickable edge strip for Show Desktop. */
    private static final class ShowDesktopSliverView extends View {
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean darkIcons;
        private boolean hovered;
        private boolean pressedNow;

        ShowDesktopSliverView(Context context) {
            super(context);
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeCap(Paint.Cap.ROUND);
            fillPaint.setStyle(Paint.Style.FILL);
        }

        void setDarkIcons(boolean dark) {
            if (this.darkIcons != dark) {
                this.darkIcons = dark;
                invalidate();
            }
        }

        @Override
        public boolean onHoverEvent(MotionEvent event) {
            int act = event.getActionMasked();
            if (act == MotionEvent.ACTION_HOVER_ENTER) {
                hovered = true;
                invalidate();
            } else if (act == MotionEvent.ACTION_HOVER_EXIT) {
                hovered = false;
                invalidate();
            }
            return super.onHoverEvent(event);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int act = event.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                pressedNow = true;
                invalidate();
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                pressedNow = false;
                invalidate();
            }
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float d = getResources().getDisplayMetrics().density;
            if (d < 1f) d = 1f;

            if (pressedNow || hovered) {
                int alpha = pressedNow ? (darkIcons ? 0x36 : 0x42) : (darkIcons ? 0x1D : 0x26);
                fillPaint.setColor(darkIcons
                        ? Color.argb(alpha, 15, 23, 42)
                        : Color.argb(alpha, 255, 255, 255));
                canvas.drawRect(d, d * 2f, w, h - d * 2f, fillPaint);
            }

            // Crisp vertical edge separator line on the start side (exact Windows Show Desktop look).
            int lineAlpha = (hovered || pressedNow) ? (darkIcons ? 0x80 : 0x99) : (darkIcons ? 0x45 : 0x52);
            linePaint.setColor(darkIcons
                    ? Color.argb(lineAlpha, 15, 23, 42)
                    : Color.argb(lineAlpha, 255, 255, 255));
            linePaint.setStrokeWidth(Math.max(1f, d * 1.1f));
            float insetY = Math.max(d * 6f, h * 0.22f);
            float x = Math.max(1f, d * 1.0f);
            canvas.drawLine(x, insetY, x, h - insetY, linePaint);
        }
    }

    /** Crisp geometric fallback drawable for Back / Home / Recents / Apps / Finder when native icons aren't present. */
    private static final class NavGlyphDrawable extends Drawable {
        static final int KIND_BACK = 1;
        static final int KIND_HOME = 2;
        static final int KIND_RECENTS = 3;
        static final int KIND_ALL_APPS = 4;
        static final int KIND_FINDER = 5;

        private final int kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        NavGlyphDrawable(int kind, int color) {
            this.kind = kind;
            paint.setColor(color);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float w = b.width();
            float h = b.height();
            float s = Math.min(w, h);
            if (s <= 0f) return;
            float cx = b.exactCenterX();
            float cy = b.exactCenterY();
            float stroke = Math.max(2f, s * 0.11f);
            paint.setStrokeWidth(stroke);

            if (kind == KIND_BACK) {
                paint.setStyle(Paint.Style.STROKE);
                float dx = s * 0.16f;
                float dy = s * 0.30f;
                path.reset();
                path.moveTo(cx + dx, cy - dy);
                path.lineTo(cx - dx, cy);
                path.lineTo(cx + dx, cy + dy);
                canvas.drawPath(path, paint);
            } else if (kind == KIND_HOME) {
                paint.setStyle(Paint.Style.STROKE);
                float r = s * 0.31f;
                rect.set(cx - r, cy - r, cx + r, cy + r);
                canvas.drawRoundRect(rect, r * 0.55f, r * 0.55f, paint);
            } else if (kind == KIND_RECENTS) {
                paint.setStyle(Paint.Style.STROKE);
                float halfH = s * 0.28f;
                float gap = s * 0.22f;
                canvas.drawLine(cx - gap, cy - halfH, cx - gap, cy + halfH, paint);
                canvas.drawLine(cx, cy - halfH, cx, cy + halfH, paint);
                canvas.drawLine(cx + gap, cy - halfH, cx + gap, cy + halfH, paint);
            } else if (kind == KIND_ALL_APPS) {
                paint.setStyle(Paint.Style.FILL);
                float step = s * 0.27f;
                float dotR = s * 0.085f;
                for (int r = -1; r <= 1; r++) {
                    for (int c = -1; c <= 1; c++) {
                        canvas.drawCircle(cx + c * step, cy + r * step, dotR, paint);
                    }
                }
            } else if (kind == KIND_FINDER) {
                paint.setStyle(Paint.Style.STROKE);
                float rad = s * 0.24f;
                float gcx = cx - s * 0.06f;
                float gcy = cy - s * 0.06f;
                canvas.drawCircle(gcx, gcy, rad, paint);
                canvas.drawLine(gcx + rad * 0.72f, gcy + rad * 0.72f, cx + s * 0.32f, cy + s * 0.32f, paint);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    // ---- Shared View Helpers ----

    private static RelativeLayout findTaskbarRootFromBinding(Object binding) {
        if (binding == null) return null;
        Object fast = LauncherDexTaskbarHook.field(binding, "s");
        if (fast instanceof RelativeLayout) {
            return (RelativeLayout) fast;
        }
        try {
            Object rootObj = binding.getClass().getMethod("getRoot").invoke(binding);
            if (rootObj instanceof RelativeLayout) {
                return (RelativeLayout) rootObj;
            }
            if (rootObj instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) rootObj;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    View c = vg.getChildAt(i);
                    if (c instanceof RelativeLayout) {
                        String cls = c.getClass().getName();
                        String en = LauncherDexTaskbarHook.entryName(c);
                        if (cls.endsWith("TaskbarRoot") || "taskbar_root".equals(en)) {
                            return (RelativeLayout) c;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static void refreshRootSiblings(RelativeLayout root, TaskbarLayoutState state) {
        View status = state.statusPanelRef != null ? state.statusPanelRef.get() : null;
        View rightCtx = state.rightContextualRef != null ? state.rightContextualRef.get() : null;
        if (status != null && status.getParent() != root) status = null;
        if (rightCtx != null && rightCtx.getParent() != root) rightCtx = null;

        if (status == null || rightCtx == null || state.taskbarHeightViewId == 0) {
            for (int i = 0; i < root.getChildCount(); i++) {
                View child = root.getChildAt(i);
                if (child == null) continue;
                String en = LauncherDexTaskbarHook.entryName(child);
                if (en == null) continue;
                if (status == null && en.contains("status_panel")) {
                    status = child;
                } else if (rightCtx == null && "right_contextual_button".equals(en)) {
                    rightCtx = child;
                } else if (state.taskbarHeightViewId == 0 && "taskbar_height_view".equals(en)) {
                    state.taskbarHeightViewId = child.getId();
                }
            }
            if (status != null) {
                state.statusPanelRef = new WeakReference<View>(status);
            }
            if (rightCtx != null) {
                state.rightContextualRef = new WeakReference<View>(rightCtx);
            }
        }
    }

    private static View climbToDirectChild(ViewGroup parent, View descendant) {
        if (parent == null || descendant == null) return null;
        View cur = descendant;
        for (int depth = 0; depth < 8 && cur != null; depth++) {
            ViewParent vp = cur.getParent();
            if (vp == parent) return cur;
            if (!(vp instanceof View)) break;
            cur = (View) vp;
        }
        return null;
    }

    private static int viewDisplayId(View view) {
        if (view == null) return Display.DEFAULT_DISPLAY;
        try {
            Display d = view.getDisplay();
            if (d != null) return d.getDisplayId();
        } catch (Throwable ignored) {}
        return LauncherDexTaskbarHook.getContextDisplayId(view.getContext());
    }

    private static boolean isGestureNavigation(Context ctx) {
        if (ctx == null) return false;
        try {
            return Settings.Secure.getInt(ctx.getContentResolver(), "navigation_mode", 0) == 2;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int dp(Context ctx, int value) {
        float d = ctx.getResources().getDisplayMetrics().density;
        if (d < 0.75f) d = 1f;
        return Math.round(value * d);
    }
}
