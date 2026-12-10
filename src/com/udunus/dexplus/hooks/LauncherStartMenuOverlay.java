package com.udunus.dexplus.hooks;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.udunus.dexplus.util.ModConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Custom desktop-style App Drawer / Windows-style Start Menu overlay hosted in the
 * launcher process. Supports both Internal DeX and External DeX displays independently,
 * with live search, Pinned/All Apps tabs, A-Z / Recent sorting, right-click & long-press
 * desktop actions, and quick utility shortcuts.
 */
final class LauncherStartMenuOverlay {
    private static final String TAG = ModConfig.TAG;
    private static final String PREF_NAME = "dexplus_start_menu";
    private static final String KEY_PINNED_APPS = "pinned_apps";
    private static final String KEY_RECENT_PREFIX = "recent_";
    private static final String KEY_SORT_MODE = "sort_mode"; // 0 = A-Z, 1 = Recent
    private static final String KEY_LAST_TAB = "last_tab"; // 0 = All Apps, 1 = Pinned
    private static final String LAUNCHER_PKG = "com.sec.android.app.launcher";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService LOADER = Executors.newSingleThreadExecutor();
    private static final SparseArray<ActiveOverlay> ACTIVE = new SparseArray<ActiveOverlay>();

    private static volatile List<AppEntry> cachedApps;
    private static volatile boolean launcherCallbackRegistered;

    private LauncherStartMenuOverlay() {}

    private static final class AppEntry {
        final ComponentName component;
        final String flatKey;
        final String label;
        final String labelLower;
        final String pkgLower;
        final Drawable icon;
        final UserHandle user;
        final boolean isSystemApp;

        AppEntry(
                ComponentName component,
                String label,
                Drawable icon,
                UserHandle user,
                boolean isSystemApp) {
            this.component = component;
            this.flatKey = component.flattenToString();
            this.label = label;
            this.labelLower = label.toLowerCase(Locale.ROOT);
            this.pkgLower = component.getPackageName().toLowerCase(Locale.ROOT);
            this.icon = icon;
            this.user = user;
            this.isSystemApp = isSystemApp;
        }
    }

    static void toggle(final Context displayContext, final int displayId, final View anchorView) {
        Runnable action = new Runnable() {
            @Override
            public void run() {
                ActiveOverlay existing = ACTIVE.get(displayId);
                if (existing != null) {
                    existing.dismiss(true);
                    return;
                }
                // Dismiss overlays on any other displays so keyboard focus stays unambiguous.
                dismissAll();
                showOnMain(displayContext, displayId, anchorView);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
        } else {
            MAIN.post(action);
        }
    }

    static void dismissForDisplay(final int displayId) {
        Runnable action = new Runnable() {
            @Override
            public void run() {
                ActiveOverlay ov = ACTIVE.get(displayId);
                if (ov != null) {
                    ov.dismiss(false);
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
        } else {
            MAIN.post(action);
        }
    }

    static void dismissAll() {
        Runnable action = new Runnable() {
            @Override
            public void run() {
                int count = ACTIVE.size();
                if (count == 0) {
                    return;
                }
                List<ActiveOverlay> copy = new ArrayList<ActiveOverlay>(count);
                for (int i = 0; i < count; i++) {
                    ActiveOverlay ov = ACTIVE.valueAt(i);
                    if (ov != null) {
                        copy.add(ov);
                    }
                }
                for (int i = 0; i < copy.size(); i++) {
                    copy.get(i).dismiss(false);
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
        } else {
            MAIN.post(action);
        }
    }

    static void onConfigChanged() {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                int count = ACTIVE.size();
                if (count == 0) {
                    return;
                }
                List<ActiveOverlay> copy = new ArrayList<ActiveOverlay>(count);
                for (int i = 0; i < count; i++) {
                    ActiveOverlay ov = ACTIVE.valueAt(i);
                    if (ov != null) {
                        copy.add(ov);
                    }
                }
                for (int i = 0; i < copy.size(); i++) {
                    ActiveOverlay ov = copy.get(i);
                    if (!LauncherDexTaskbarHook.isCustomAppDrawerEnabledForDisplay(ov.displayId)) {
                        ov.dismiss(false);
                    } else {
                        ov.refreshGridLayout();
                    }
                }
            }
        });
    }

    private static void showOnMain(Context displayContext, int displayId, View anchorView) {
        if (displayContext == null) {
            return;
        }
        Context overlayCtx = createOverlayContext(displayContext, displayId);
        WindowManager wm = (WindowManager) overlayCtx.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            XposedBridge.log(TAG + ": StartMenu WindowManager unavailable for display " + displayId);
            return;
        }
        ensureLauncherCallback(overlayCtx);

        int[] anchorRect = null;
        if (anchorView != null && anchorView.isAttachedToWindow() && anchorView.getWidth() > 0) {
            try {
                int[] loc = new int[2];
                anchorView.getLocationOnScreen(loc);
                anchorRect = new int[] {loc[0], loc[1], anchorView.getWidth(), anchorView.getHeight()};
            } catch (Throwable ignored) {}
        }

        ActiveOverlay overlay = new ActiveOverlay(overlayCtx, displayContext, wm, displayId, anchorRect);
        if (overlay.attach()) {
            ACTIVE.put(displayId, overlay);
            overlay.loadAppsAsync();
        }
    }

    private static Context createOverlayContext(Context fallbackCtx, int displayId) {
        Context base = LauncherDexTaskbarHook.getAppContext();
        if (base == null) {
            base = fallbackCtx;
        }
        Display targetDisplay = null;
        try {
            DisplayManager dm = (DisplayManager) base.getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                targetDisplay = dm.getDisplay(displayId);
            }
        } catch (Throwable ignored) {}
        if (targetDisplay == null) {
            try {
                targetDisplay = fallbackCtx.getDisplay();
            } catch (Throwable ignored) {}
        }
        if (targetDisplay != null) {
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    Context winCtx = base.createWindowContext(
                            targetDisplay, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
                    if (winCtx != null) {
                        return winCtx;
                    }
                } catch (Throwable ignored) {}
            }
            try {
                Context dispCtx = base.createDisplayContext(targetDisplay);
                if (dispCtx != null) {
                    return dispCtx;
                }
            } catch (Throwable ignored) {}
        }
        return fallbackCtx;
    }

    private static void ensureLauncherCallback(Context ctx) {
        if (launcherCallbackRegistered || ctx == null) {
            return;
        }
        synchronized (LauncherStartMenuOverlay.class) {
            if (launcherCallbackRegistered) {
                return;
            }
            try {
                LauncherApps la = (LauncherApps) ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE);
                if (la != null) {
                    la.registerCallback(new LauncherApps.Callback() {
                        @Override
                        public void onPackageRemoved(String packageName, UserHandle user) {
                            cachedApps = null;
                        }

                        @Override
                        public void onPackageAdded(String packageName, UserHandle user) {
                            cachedApps = null;
                        }

                        @Override
                        public void onPackageChanged(String packageName, UserHandle user) {
                            cachedApps = null;
                        }

                        @Override
                        public void onPackagesAvailable(String[] packageNames, UserHandle user, boolean replacing) {
                            cachedApps = null;
                        }

                        @Override
                        public void onPackagesUnavailable(String[] packageNames, UserHandle user, boolean replacing) {
                            cachedApps = null;
                        }
                    }, MAIN);
                    launcherCallbackRegistered = true;
                }
            } catch (Throwable ignored) {}
        }
    }

    private static List<AppEntry> loadAllLaunchableApps(Context ctx) {
        List<AppEntry> snap = cachedApps;
        if (snap != null && !snap.isEmpty()) {
            return snap;
        }
        List<AppEntry> result = new ArrayList<AppEntry>();
        Set<String> seen = new LinkedHashSet<String>();
        try {
            LauncherApps la = (LauncherApps) ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE);
            UserManager um = (UserManager) ctx.getSystemService(Context.USER_SERVICE);
            if (la != null) {
                List<UserHandle> profiles = (um != null) ? um.getUserProfiles() : null;
                if (profiles == null || profiles.isEmpty()) {
                    profiles = Collections.singletonList(Process.myUserHandle());
                }
                for (int p = 0; p < profiles.size(); p++) {
                    UserHandle user = profiles.get(p);
                    if (user == null) continue;
                    List<LauncherActivityInfo> list = la.getActivityList(null, user);
                    if (list == null) continue;
                    for (int i = 0; i < list.size(); i++) {
                        LauncherActivityInfo info = list.get(i);
                        if (info == null) continue;
                        ComponentName cn = info.getComponentName();
                        if (cn == null || LAUNCHER_PKG.equals(cn.getPackageName())) continue;
                        String dedupeKey = cn.flattenToString() + "#" + user.hashCode();
                        if (!seen.add(dedupeKey)) continue;
                        CharSequence labelCs = info.getLabel();
                        String label = labelCs != null ? labelCs.toString().trim() : cn.getPackageName();
                        if (label.isEmpty()) label = cn.getPackageName();
                        Drawable icon = null;
                        try {
                            icon = info.getBadgedIcon(0);
                        } catch (Throwable ignored) {}
                        if (icon == null) {
                            try {
                                icon = info.getIcon(0);
                            } catch (Throwable ignored) {}
                        }
                        if (icon == null) continue;
                        boolean sys = false;
                        try {
                            ApplicationInfo ai = info.getApplicationInfo();
                            sys = ai != null && (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                        } catch (Throwable ignored) {}
                        result.add(new AppEntry(cn, label, icon, user, sys));
                    }
                }
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": StartMenu LauncherApps load error: " + error);
        }

        if (result.isEmpty()) {
            try {
                PackageManager pm = ctx.getPackageManager();
                Intent main = new Intent(Intent.ACTION_MAIN, null);
                main.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> resolves = pm.queryIntentActivities(main, 0);
                UserHandle myUser = Process.myUserHandle();
                for (int i = 0; i < resolves.size(); i++) {
                    ResolveInfo ri = resolves.get(i);
                    if (ri == null || ri.activityInfo == null) continue;
                    ComponentName cn = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
                    if (LAUNCHER_PKG.equals(cn.getPackageName())) continue;
                    if (!seen.add(cn.flattenToString())) continue;
                    CharSequence labelCs = ri.loadLabel(pm);
                    String label = labelCs != null ? labelCs.toString().trim() : cn.getPackageName();
                    Drawable icon = ri.loadIcon(pm);
                    if (icon == null) continue;
                    boolean sys = ri.activityInfo.applicationInfo != null
                            && (ri.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    result.add(new AppEntry(cn, label, icon, myUser, sys));
                }
            } catch (Throwable ignored) {}
        }

        Collections.sort(result, new Comparator<AppEntry>() {
            @Override
            public int compare(AppEntry a, AppEntry b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        if (!result.isEmpty()) {
            cachedApps = Collections.unmodifiableList(result);
        }
        return result;
    }

    private static SharedPreferences getMenuPrefs(Context ctx) {
        Context base = LauncherDexTaskbarHook.getAppContext();
        if (base == null) base = ctx;
        return base.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    private static Set<String> readPinnedSet(SharedPreferences sp) {
        Set<String> out = new LinkedHashSet<String>();
        try {
            Set<String> stored = sp.getStringSet(KEY_PINNED_APPS, null);
            if (stored != null) {
                out.addAll(stored);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static void savePinnedSet(SharedPreferences sp, Set<String> pinned) {
        try {
            sp.edit().putStringSet(KEY_PINNED_APPS, new LinkedHashSet<String>(pinned)).apply();
        } catch (Throwable ignored) {}
    }

    private static Map<String, Long> readRecentMap(SharedPreferences sp) {
        Map<String, Long> out = new HashMap<String, Long>();
        try {
            Map<String, ?> all = sp.getAll();
            if (all != null) {
                for (Map.Entry<String, ?> e : all.entrySet()) {
                    String k = e.getKey();
                    Object v = e.getValue();
                    if (k != null && k.startsWith(KEY_RECENT_PREFIX) && v instanceof Long) {
                        out.put(k.substring(KEY_RECENT_PREFIX.length()), (Long) v);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static void recordRecentLaunch(SharedPreferences sp, String flatKey) {
        try {
            sp.edit().putLong(KEY_RECENT_PREFIX + flatKey, System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {}
    }

    private static final class ActiveOverlay {
        final Context ctx;
        final Context displayCtx;
        final WindowManager wm;
        final int displayId;
        final boolean builtIn;
        final int[] anchorRect;
        final SharedPreferences prefs;

        final boolean isDark;
        final int colorSurface;
        final int colorBorder;
        final int colorElevated;
        final int colorTextPrimary;
        final int colorTextSecondary;
        final int colorAccent;
        final int colorHover;
        final int colorRipple;
        final int colorDivider;
        final int colorMenuSurface;

        final int style; // 0 = Start Menu Popup, 1 = Desktop Full Panel
        int columns;
        int iconScalePercent;

        int screenW;
        int screenH;
        int taskbarH;

        FrameLayout rootBackdrop;
        LinearLayout panelCard;
        EditText searchInput;
        TextView clearSearchBtn;
        TextView tabAllBtn;
        TextView tabPinnedBtn;
        TextView sortToggleBtn;
        GridView appGrid;
        TextView emptyStateTv;
        TextView footerBadgeTv;
        FrameLayout contextMenuLayer;

        AppGridAdapter adapter;
        List<AppEntry> allApps = new ArrayList<AppEntry>();
        List<AppEntry> filteredApps = new ArrayList<AppEntry>();
        Set<String> pinnedKeys;
        Map<String, Long> recentTimestamps;

        int activeTab; // 0 = All Apps, 1 = Pinned
        int sortMode; // 0 = A-Z, 1 = Recent
        String currentQuery = "";
        long lastContextMenuMs;
        boolean powerMenuOpen;
        boolean attached;
        boolean dismissing;

        ActiveOverlay(Context overlayCtx, Context displayCtx, WindowManager wm, int displayId, int[] anchorRect) {
            this.ctx = overlayCtx;
            this.displayCtx = displayCtx;
            this.wm = wm;
            this.displayId = displayId;
            this.builtIn = LauncherDexTaskbarHook.isBuiltInDisplayId(displayId);
            this.anchorRect = anchorRect;
            this.prefs = getMenuPrefs(overlayCtx);
            this.pinnedKeys = readPinnedSet(prefs);
            this.recentTimestamps = readRecentMap(prefs);
            this.sortMode = prefs.getInt(KEY_SORT_MODE, 0);
            int savedTab = prefs.getInt(KEY_LAST_TAB, 0);
            this.activeTab = (savedTab == 1 && !pinnedKeys.isEmpty()) ? 1 : 0;

            this.style = LauncherDexTaskbarHook.getAppDrawerStyle();
            this.columns = LauncherDexTaskbarHook.getAppDrawerColumns();
            this.iconScalePercent = LauncherDexTaskbarHook.getAppDrawerIconScale();

            int uiNight = overlayCtx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            this.isDark = (uiNight != Configuration.UI_MODE_NIGHT_NO);
            if (isDark) {
                colorSurface = 0xEE131824;
                colorBorder = 0x33FFFFFF;
                colorElevated = 0x1EFFFFFF;
                colorTextPrimary = 0xFFF8FAFC;
                colorTextSecondary = 0xFFA1AFC4;
                colorAccent = 0xFF3B82F6;
                colorHover = 0x26FFFFFF;
                colorRipple = 0x38FFFFFF;
                colorDivider = 0x22FFFFFF;
                colorMenuSurface = 0xF71A2132;
            } else {
                colorSurface = 0xF4F8FAFC;
                colorBorder = 0x260F172A;
                colorElevated = 0x120F172A;
                colorTextPrimary = 0xFF0F172A;
                colorTextSecondary = 0xFF475569;
                colorAccent = 0xFF2563EB;
                colorHover = 0x160F172A;
                colorRipple = 0x240F172A;
                colorDivider = 0x1E0F172A;
                colorMenuSurface = 0xFCFFFFFF;
            }

            measureDisplay();
            buildViews();
        }

        private void measureDisplay() {
            Point pt = new Point();
            try {
                Display d = ctx.getDisplay();
                if (d != null) {
                    d.getRealSize(pt);
                }
            } catch (Throwable ignored) {}
            if (pt.x <= 0 || pt.y <= 0) {
                pt.x = ctx.getResources().getDisplayMetrics().widthPixels;
                pt.y = ctx.getResources().getDisplayMetrics().heightPixels;
            }
            screenW = Math.max(480, pt.x);
            screenH = Math.max(360, pt.y);
            if (anchorRect != null && anchorRect[1] > screenH / 2 && anchorRect[1] < screenH) {
                taskbarH = screenH - anchorRect[1];
            } else {
                int tb = LauncherDexTaskbarHook.getScaledTaskbarHeightPx(displayCtx);
                taskbarH = tb > 0 ? tb : dp(56);
            }
        }

        private int dp(int value) {
            float d = ctx.getResources().getDisplayMetrics().density;
            if (d < 0.75f) d = 1f;
            return Math.round(value * d);
        }

        private int effectiveColumns() {
            int cols = Math.max(4, Math.min(8, columns));
            if (style == 1) {
                cols = Math.min(10, cols + 2);
            }
            int availW = (style == 1) ? Math.round(screenW * 0.84f) : Math.min(dp(780), screenW - dp(32));
            int minTileW = Math.max(dp(72), Math.round(dp(86) * (iconScalePercent / 100f)));
            int maxFit = Math.max(3, (availW - dp(32)) / minTileW);
            return Math.max(3, Math.min(cols, maxFit));
        }

        private void buildViews() {
            rootBackdrop = new FrameLayout(ctx) {
                @Override
                public boolean dispatchKeyEvent(KeyEvent event) {
                    if (event != null) {
                        int code = event.getKeyCode();
                        if (code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_BACK) {
                            if (event.getAction() == KeyEvent.ACTION_UP) {
                                if (contextMenuLayer != null && contextMenuLayer.getVisibility() == View.VISIBLE) {
                                    hideContextMenu();
                                } else {
                                    dismiss(true);
                                }
                            }
                            return true;
                        }
                        if (code == KeyEvent.KEYCODE_META_LEFT || code == KeyEvent.KEYCODE_META_RIGHT) {
                            if (event.getAction() == KeyEvent.ACTION_UP) {
                                dismiss(true);
                            }
                            return true;
                        }
                        if (event.getAction() == KeyEvent.ACTION_DOWN
                                && searchInput != null && !searchInput.hasFocus()
                                && event.getUnicodeChar() >= 32 && !event.isCtrlPressed() && !event.isAltPressed()) {
                            searchInput.requestFocus();
                            searchInput.dispatchKeyEvent(event);
                            return true;
                        }
                    }
                    return super.dispatchKeyEvent(event);
                }
            };
            rootBackdrop.setFocusable(true);
            rootBackdrop.setFocusableInTouchMode(true);
            rootBackdrop.setBackgroundColor(style == 1 ? 0x8A070B14 : 0x36000000);
            if (Build.VERSION.SDK_INT >= 30) {
                rootBackdrop.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                    @Override
                    public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                        try {
                            int navBottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
                            if (navBottom > 0 && navBottom != taskbarH) {
                                taskbarH = navBottom;
                                if (panelCard != null) {
                                    panelCard.setLayoutParams(computePanelLayoutParams());
                                }
                            }
                        } catch (Throwable ignored) {}
                        return insets;
                    }
                });
            }
            rootBackdrop.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (contextMenuLayer != null && contextMenuLayer.getVisibility() == View.VISIBLE) {
                        hideContextMenu();
                    } else {
                        dismiss(true);
                    }
                }
            });

            // Main glass panel card
            panelCard = new LinearLayout(ctx);
            panelCard.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(colorSurface);
            cardBg.setCornerRadius(dp(style == 1 ? 22 : 18));
            cardBg.setStroke(dp(1), colorBorder);
            panelCard.setBackground(cardBg);
            panelCard.setElevation(dp(20));
            panelCard.setClickable(true);
            panelCard.setPadding(dp(18), dp(16), dp(18), dp(12));

            // 1. Search bar
            LinearLayout searchBox = new LinearLayout(ctx);
            searchBox.setOrientation(LinearLayout.HORIZONTAL);
            searchBox.setGravity(Gravity.CENTER_VERTICAL);
            searchBox.setPadding(dp(14), dp(8), dp(10), dp(8));
            GradientDrawable searchBg = new GradientDrawable();
            searchBg.setColor(colorElevated);
            searchBg.setCornerRadius(dp(12));
            searchBg.setStroke(dp(1), colorDivider);
            searchBox.setBackground(searchBg);

            TextView searchGlyph = new TextView(ctx);
            searchGlyph.setText("\uD83D\uDD0D");
            searchGlyph.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            searchGlyph.setTextColor(colorTextSecondary);
            LinearLayout.LayoutParams glyphLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glyphLp.setMarginEnd(dp(8));
            searchBox.addView(searchGlyph, glyphLp);

            searchInput = new EditText(ctx);
            searchInput.setHint("Search apps...");
            searchInput.setHintTextColor(colorTextSecondary);
            searchInput.setTextColor(colorTextPrimary);
            searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            searchInput.setBackground(null);
            searchInput.setSingleLine(true);
            searchInput.setPadding(0, dp(2), 0, dp(2));
            searchInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            searchInput.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            searchInput.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    currentQuery = s != null ? s.toString().trim() : "";
                    if (clearSearchBtn != null) {
                        clearSearchBtn.setVisibility(currentQuery.isEmpty() ? View.GONE : View.VISIBLE);
                    }
                    rebuildFilteredList();
                }

                @Override
                public void afterTextChanged(Editable s) {}
            });
            searchInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                @Override
                public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                    if (actionId == EditorInfo.IME_ACTION_GO
                            || actionId == EditorInfo.IME_ACTION_DONE
                            || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                                && event.getAction() == KeyEvent.ACTION_DOWN)) {
                        if (!filteredApps.isEmpty()) {
                            launchApp(filteredApps.get(0));
                            return true;
                        }
                    }
                    return false;
                }
            });
            searchBox.addView(searchInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            clearSearchBtn = new TextView(ctx);
            clearSearchBtn.setText("\u2715");
            clearSearchBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            clearSearchBtn.setTextColor(colorTextSecondary);
            clearSearchBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
            clearSearchBtn.setVisibility(View.GONE);
            clearSearchBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    searchInput.setText("");
                }
            });
            searchBox.addView(clearSearchBtn);

            LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            searchLp.bottomMargin = dp(12);
            panelCard.addView(searchBox, searchLp);

            // 2. Tabs + Sort bar
            LinearLayout controlBar = new LinearLayout(ctx);
            controlBar.setOrientation(LinearLayout.HORIZONTAL);
            controlBar.setGravity(Gravity.CENTER_VERTICAL);

            tabAllBtn = createPillButton("All Apps", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (activeTab != 0) {
                        activeTab = 0;
                        prefs.edit().putInt(KEY_LAST_TAB, 0).apply();
                        updateTabStyles();
                        rebuildFilteredList();
                    }
                }
            });
            LinearLayout.LayoutParams tabAllLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tabAllLp.setMarginEnd(dp(8));
            controlBar.addView(tabAllBtn, tabAllLp);

            tabPinnedBtn = createPillButton("Pinned", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (activeTab != 1) {
                        activeTab = 1;
                        prefs.edit().putInt(KEY_LAST_TAB, 1).apply();
                        updateTabStyles();
                        rebuildFilteredList();
                    }
                }
            });
            controlBar.addView(tabPinnedBtn);

            View spacer = new View(ctx);
            controlBar.addView(spacer, new LinearLayout.LayoutParams(0, dp(1), 1f));

            sortToggleBtn = createPillButton(sortMode == 1 ? "Sort: Recent" : "Sort: A\u2013Z",
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            sortMode = (sortMode == 0) ? 1 : 0;
                            prefs.edit().putInt(KEY_SORT_MODE, sortMode).apply();
                            updateTabStyles();
                            rebuildFilteredList();
                        }
                    });
            controlBar.addView(sortToggleBtn);

            LinearLayout.LayoutParams ctrlLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ctrlLp.bottomMargin = dp(10);
            panelCard.addView(controlBar, ctrlLp);

            // 3. App Grid + Empty state
            FrameLayout gridHolder = new FrameLayout(ctx);

            appGrid = new GridView(ctx);
            appGrid.setNumColumns(effectiveColumns());
            appGrid.setHorizontalSpacing(dp(6));
            appGrid.setVerticalSpacing(dp(10));
            appGrid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
            appGrid.setClipToPadding(false);
            appGrid.setPadding(dp(2), dp(4), dp(2), dp(8));
            appGrid.setVerticalScrollBarEnabled(true);
            appGrid.setSelector(android.R.color.transparent);
            adapter = new AppGridAdapter();
            appGrid.setAdapter(adapter);
            gridHolder.addView(appGrid, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            emptyStateTv = new TextView(ctx);
            emptyStateTv.setTextColor(colorTextSecondary);
            emptyStateTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            emptyStateTv.setGravity(Gravity.CENTER);
            emptyStateTv.setPadding(dp(24), dp(24), dp(24), dp(24));
            emptyStateTv.setText("Loading apps...");
            gridHolder.addView(emptyStateTv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            panelCard.addView(gridHolder, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            // 4. Footer divider + utility bar
            View footerDiv = new View(ctx);
            footerDiv.setBackgroundColor(colorDivider);
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
            divLp.topMargin = dp(6);
            divLp.bottomMargin = dp(8);
            panelCard.addView(footerDiv, divLp);

            LinearLayout footer = new LinearLayout(ctx);
            footer.setOrientation(LinearLayout.HORIZONTAL);
            footer.setGravity(Gravity.CENTER_VERTICAL);

            footerBadgeTv = new TextView(ctx);
            footerBadgeTv.setText(builtIn ? "Internal DeX" : "External DeX");
            footerBadgeTv.setTextColor(colorTextSecondary);
            footerBadgeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            footerBadgeTv.setTypeface(Typeface.DEFAULT_BOLD);
            footer.addView(footerBadgeTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            addFooterShortcut(footer, "Files", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    launchFilesShortcut();
                }
            });
            addFooterShortcut(footer, "Settings", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    launchIntentShortcut(new Intent(Settings.ACTION_SETTINGS));
                }
            });
            addFooterShortcut(footer, "DeX+", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Intent i = ctx.getPackageManager().getLaunchIntentForPackage(ModConfig.MODULE_PACKAGE);
                    if (i == null) {
                        i = new Intent();
                        i.setClassName(ModConfig.MODULE_PACKAGE, "com.udunus.dexplus.ui.SettingsActivity");
                    }
                    launchIntentShortcut(i);
                }
            });
            addFooterPowerButton(footer);

            panelCard.addView(footer, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Position panelCard inside rootBackdrop
            rootBackdrop.addView(panelCard, computePanelLayoutParams());

            // 5. Inline floating context menu layer (rendered inside same overlay window)
            contextMenuLayer = new FrameLayout(ctx);
            contextMenuLayer.setVisibility(View.GONE);
            contextMenuLayer.setElevation(dp(30));
            contextMenuLayer.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hideContextMenu();
                }
            });
            rootBackdrop.addView(contextMenuLayer, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            updateTabStyles();
        }

        private FrameLayout.LayoutParams computePanelLayoutParams() {
            int availH = Math.max(dp(280), screenH - taskbarH - dp(24));
            int cardW;
            int cardH;
            int gravity;
            int leftMargin = 0;
            int bottomMargin;

            if (style == 1) {
                // Desktop Full Panel
                cardW = Math.min(dp(1160), Math.round(screenW * 0.86f));
                cardH = Math.min(availH - dp(16), Math.round(availH * 0.82f));
                gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                bottomMargin = taskbarH + Math.max(dp(14), (availH - cardH) / 2);
            } else {
                // Start Menu Popup (Windows style)
                int cols = effectiveColumns();
                int idealW = cols * Math.round(dp(100) * (iconScalePercent / 100f)) + dp(48);
                int maxW = Math.min(dp(780), screenW - dp(28));
                int minW = Math.min(dp(440), maxW);
                cardW = Math.max(minW, Math.min(idealW, maxW));

                int idealH = Math.round(availH * 0.72f);
                cardH = Math.max(Math.min(dp(420), availH), Math.min(idealH, dp(680)));

                int alignment = LauncherDexTaskbarHook.getTaskbarAlignmentForDisplay(displayId);
                if (anchorRect != null && anchorRect[2] > 0) {
                    int anchorLeft = anchorRect[0];
                    int anchorRight = anchorLeft + anchorRect[2];
                    int anchorCenter = anchorLeft + anchorRect[2] / 2;
                    if (anchorCenter < screenW * 0.35f || (alignment == 1 && anchorCenter < screenW * 0.65f)) {
                        leftMargin = Math.max(dp(12), anchorLeft - dp(6));
                    } else if (anchorCenter > screenW * 0.65f) {
                        leftMargin = anchorRight - cardW + dp(6);
                    } else if (Math.abs(anchorCenter - screenW / 2) < screenW * 0.16f) {
                        leftMargin = (screenW - cardW) / 2;
                    } else {
                        leftMargin = anchorCenter - cardW / 2;
                    }
                } else if (alignment == 1) {
                    leftMargin = dp(12);
                } else {
                    leftMargin = (screenW - cardW) / 2;
                }
                leftMargin = Math.max(dp(12), Math.min(leftMargin, screenW - cardW - dp(12)));
                gravity = Gravity.BOTTOM | Gravity.START;
                bottomMargin = taskbarH + dp(6);
            }

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(cardW, cardH, gravity);
            lp.leftMargin = leftMargin;
            lp.bottomMargin = bottomMargin;
            return lp;
        }

        private TextView createPillButton(String label, View.OnClickListener click) {
            TextView tv = new TextView(ctx);
            tv.setText(label);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setPadding(dp(12), dp(6), dp(12), dp(6));
            tv.setOnClickListener(click);
            return tv;
        }

        private void addFooterShortcut(LinearLayout footer, String label, View.OnClickListener onClick) {
            TextView btn = new TextView(ctx);
            btn.setText(label);
            btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            btn.setTextColor(colorTextPrimary);
            btn.setPadding(dp(11), dp(6), dp(11), dp(6));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(colorElevated);
            bg.setCornerRadius(dp(9));
            applyRipple(btn, bg, dp(9));
            btn.setOnClickListener(onClick);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(dp(8));
            footer.addView(btn, lp);
        }

        private void addFooterPowerButton(LinearLayout footer) {
            final FrameLayout btn = new FrameLayout(ctx);
            btn.setContentDescription("Power options");
            btn.setFocusable(true);
            btn.setClickable(true);
            if (Build.VERSION.SDK_INT >= 26) {
                btn.setTooltipText("Power");
            }
            final GradientDrawable bg = new GradientDrawable();
            bg.setColor(colorElevated);
            bg.setCornerRadius(dp(9));
            applyRipple(btn, bg, dp(9));

            final int defaultIconColor = colorTextPrimary;
            final int hoverIconColor = isDark ? 0xFFFCA5A5 : 0xFFDC2626;
            final int hoverBgColor = isDark ? 0x38EF4444 : 0x22DC2626;
            final PowerIconDrawable iconDrawable = new PowerIconDrawable(defaultIconColor, dp(2));

            ImageView iconIv = new ImageView(ctx);
            iconIv.setImageDrawable(iconDrawable);
            iconIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER);
            btn.addView(iconIv, iconLp);

            btn.setOnHoverListener(new View.OnHoverListener() {
                @Override
                public boolean onHover(View v, MotionEvent event) {
                    int act = event.getActionMasked();
                    if (act == MotionEvent.ACTION_HOVER_ENTER) {
                        bg.setColor(hoverBgColor);
                        iconDrawable.setIconColor(hoverIconColor);
                    } else if (act == MotionEvent.ACTION_HOVER_EXIT) {
                        bg.setColor(colorElevated);
                        iconDrawable.setIconColor(defaultIconColor);
                    }
                    return false;
                }
            });
            btn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (powerMenuOpen && contextMenuLayer != null
                            && contextMenuLayer.getVisibility() == View.VISIBLE) {
                        hideContextMenu();
                    } else {
                        showPowerMenu(v);
                    }
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(34), dp(30));
            lp.setMarginStart(dp(8));
            footer.addView(btn, lp);
        }

        private void applyRipple(View v, Drawable content, float radiusPx) {
            GradientDrawable mask = new GradientDrawable();
            mask.setColor(Color.WHITE);
            mask.setCornerRadius(radiusPx);
            v.setBackground(new RippleDrawable(ColorStateList.valueOf(colorRipple), content, mask));
        }

        private void updateTabStyles() {
            styleTabPill(tabAllBtn, activeTab == 0);
            styleTabPill(tabPinnedBtn, activeTab == 1);
            if (tabPinnedBtn != null) {
                tabPinnedBtn.setText(pinnedKeys.isEmpty()
                        ? "Pinned"
                        : ("Pinned (" + pinnedKeys.size() + ")"));
            }
            if (sortToggleBtn != null) {
                sortToggleBtn.setText(sortMode == 1 ? "Sort: Recent" : "Sort: A\u2013Z");
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(colorElevated);
                bg.setCornerRadius(dp(99));
                applyRipple(sortToggleBtn, bg, dp(99));
                sortToggleBtn.setTextColor(colorTextSecondary);
            }
        }

        private void styleTabPill(TextView btn, boolean selected) {
            if (btn == null) return;
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(99));
            if (selected) {
                bg.setColor(Color.argb(isDark ? 64 : 36,
                        Color.red(colorAccent), Color.green(colorAccent), Color.blue(colorAccent)));
                bg.setStroke(dp(1), Color.argb(120,
                        Color.red(colorAccent), Color.green(colorAccent), Color.blue(colorAccent)));
                btn.setTextColor(isDark ? 0xFF93C5FD : colorAccent);
            } else {
                bg.setColor(colorElevated);
                btn.setTextColor(colorTextSecondary);
            }
            applyRipple(btn, bg, dp(99));
        }

        boolean attach() {
            try {
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.START;
                lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                        | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
                if (Build.VERSION.SDK_INT >= 30) {
                    lp.setFitInsetsTypes(0);
                }
                if (Build.VERSION.SDK_INT >= 28) {
                    lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                }
                lp.setTitle("DeXPlusStartMenu_" + displayId);
                wm.addView(rootBackdrop, lp);
                attached = true;

                // Subtle entrance animation
                rootBackdrop.setAlpha(0f);
                panelCard.setTranslationY(dp(16));
                rootBackdrop.animate()
                        .alpha(1f)
                        .setDuration(135L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
                panelCard.animate()
                        .translationY(0f)
                        .setDuration(150L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
                rootBackdrop.requestFocus();
                return true;
            } catch (Throwable error) {
                XposedBridge.log(TAG + ": StartMenu addView failed on display " + displayId + ": " + error);
                return false;
            }
        }

        void dismiss(boolean animate) {
            if (dismissing) {
                return;
            }
            dismissing = true;
            if (ACTIVE.get(displayId) == this) {
                ACTIVE.remove(displayId);
            }
            hideIme();
            if (!attached) {
                return;
            }
            if (!animate) {
                removeViewSafe();
                return;
            }
            try {
                panelCard.animate()
                        .translationY(dp(12))
                        .setDuration(95L)
                        .setInterpolator(new AccelerateInterpolator())
                        .start();
                rootBackdrop.animate()
                        .alpha(0f)
                        .setDuration(95L)
                        .withEndAction(new Runnable() {
                            @Override
                            public void run() {
                                removeViewSafe();
                            }
                        })
                        .start();
            } catch (Throwable ignored) {
                removeViewSafe();
            }
        }

        private void removeViewSafe() {
            if (!attached) return;
            attached = false;
            try {
                wm.removeViewImmediate(rootBackdrop);
            } catch (Throwable ignored) {
                try {
                    wm.removeView(rootBackdrop);
                } catch (Throwable ignored2) {}
            }
        }

        private void hideIme() {
            try {
                if (searchInput != null) {
                    InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) {
                        imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
                    }
                }
            } catch (Throwable ignored) {}
        }

        void refreshGridLayout() {
            int nextStyle = LauncherDexTaskbarHook.getAppDrawerStyle();
            int nextCols = LauncherDexTaskbarHook.getAppDrawerColumns();
            int nextScale = LauncherDexTaskbarHook.getAppDrawerIconScale();
            if (nextStyle != style) {
                dismiss(false);
                return;
            }
            columns = nextCols;
            iconScalePercent = nextScale;
            if (panelCard != null) {
                panelCard.setLayoutParams(computePanelLayoutParams());
            }
            if (appGrid != null) {
                appGrid.setNumColumns(effectiveColumns());
                adapter.notifyDataSetChanged();
            }
        }

        void loadAppsAsync() {
            List<AppEntry> fast = cachedApps;
            if (fast != null && !fast.isEmpty()) {
                allApps = new ArrayList<AppEntry>(fast);
                rebuildFilteredList();
                return;
            }
            LOADER.execute(new Runnable() {
                @Override
                public void run() {
                    final List<AppEntry> loaded = loadAllLaunchableApps(ctx);
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (dismissing || !attached) return;
                            allApps = new ArrayList<AppEntry>(loaded);
                            rebuildFilteredList();
                        }
                    });
                }
            });
        }

        private void rebuildFilteredList() {
            String q = currentQuery.toLowerCase(Locale.ROOT);
            List<AppEntry> next = new ArrayList<AppEntry>();
            boolean searchMode = !q.isEmpty();

            for (int i = 0; i < allApps.size(); i++) {
                AppEntry e = allApps.get(i);
                if (!searchMode && activeTab == 1 && !pinnedKeys.contains(e.flatKey)) {
                    continue;
                }
                if (searchMode && !e.labelLower.contains(q) && !e.pkgLower.contains(q)) {
                    continue;
                }
                next.add(e);
            }

            if (searchMode) {
                final String queryFinal = q;
                Collections.sort(next, new Comparator<AppEntry>() {
                    @Override
                    public int compare(AppEntry a, AppEntry b) {
                        boolean aPrefix = a.labelLower.startsWith(queryFinal);
                        boolean bPrefix = b.labelLower.startsWith(queryFinal);
                        if (aPrefix != bPrefix) return aPrefix ? -1 : 1;
                        return a.label.compareToIgnoreCase(b.label);
                    }
                });
            } else if (sortMode == 1) {
                Collections.sort(next, new Comparator<AppEntry>() {
                    @Override
                    public int compare(AppEntry a, AppEntry b) {
                        Long ta = recentTimestamps.get(a.flatKey);
                        Long tb = recentTimestamps.get(b.flatKey);
                        long la = ta != null ? ta.longValue() : 0L;
                        long lb = tb != null ? tb.longValue() : 0L;
                        if (la != lb) return lb > la ? 1 : -1;
                        return a.label.compareToIgnoreCase(b.label);
                    }
                });
            } else {
                Collections.sort(next, new Comparator<AppEntry>() {
                    @Override
                    public int compare(AppEntry a, AppEntry b) {
                        return a.label.compareToIgnoreCase(b.label);
                    }
                });
            }

            filteredApps = next;
            adapter.notifyDataSetChanged();

            if (footerBadgeTv != null) {
                String scope = builtIn ? "Internal DeX" : "External DeX";
                footerBadgeTv.setText(scope + " \u00B7 " + allApps.size() + " apps");
            }
            if (emptyStateTv != null) {
                if (filteredApps.isEmpty()) {
                    if (allApps.isEmpty()) {
                        emptyStateTv.setText("Loading apps...");
                    } else if (searchMode) {
                        emptyStateTv.setText("No apps match \"" + currentQuery + "\"");
                    } else if (activeTab == 1) {
                        emptyStateTv.setText("No pinned apps yet.\nRight-click or long-press any app in All Apps to pin it here.");
                    } else {
                        emptyStateTv.setText("No apps found.");
                    }
                    emptyStateTv.setVisibility(View.VISIBLE);
                } else {
                    emptyStateTv.setVisibility(View.GONE);
                }
            }
            updateTabStyles();
        }

        private ActivityOptions buildLaunchOptions() {
            ActivityOptions opts = ActivityOptions.makeBasic();
            boolean freeform = ModConfig.getBoolean(
                    ctx,
                    builtIn ? ModConfig.KEY_DESKTOP_FREEFORM_LAUNCH : ModConfig.KEY_EXTERNAL_DESKTOP_FREEFORM_LAUNCH,
                    true);
            if (freeform) {
                try {
                    XposedHelpers.callMethod(opts, "setLaunchWindowingMode", 5);
                } catch (Throwable ignored) {}
            }
            if (displayId > Display.DEFAULT_DISPLAY) {
                try {
                    opts.setLaunchDisplayId(displayId);
                } catch (Throwable ignored) {}
            }
            return opts;
        }

        private void launchApp(AppEntry entry) {
            if (entry == null) return;
            recordRecentLaunch(prefs, entry.flatKey);
            recentTimestamps.put(entry.flatKey, Long.valueOf(System.currentTimeMillis()));
            dismiss(false);
            try {
                ActivityOptions opts = buildLaunchOptions();
                LauncherApps la = (LauncherApps) ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE);
                if (la != null && entry.user != null) {
                    la.startMainActivity(entry.component, entry.user, null, opts.toBundle());
                    return;
                }
            } catch (Throwable ignored) {}
            try {
                Intent i = new Intent(Intent.ACTION_MAIN);
                i.addCategory(Intent.CATEGORY_LAUNCHER);
                i.setComponent(entry.component);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                ctx.startActivity(i, buildLaunchOptions().toBundle());
            } catch (Throwable error) {
                Toast.makeText(displayCtx, "Unable to launch " + entry.label, Toast.LENGTH_SHORT).show();
            }
        }

        private void launchIntentShortcut(Intent intent) {
            if (intent == null) return;
            dismiss(false);
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent, buildLaunchOptions().toBundle());
            } catch (Throwable error) {
                XposedBridge.log(TAG + ": StartMenu shortcut launch failed: " + error);
            }
        }

        private void launchFilesShortcut() {
            PackageManager pm = ctx.getPackageManager();
            Intent myFiles = pm.getLaunchIntentForPackage("com.sec.android.app.myfiles");
            if (myFiles != null) {
                launchIntentShortcut(myFiles);
                return;
            }
            Intent docs = pm.getLaunchIntentForPackage("com.google.android.documentsui");
            if (docs == null) {
                docs = pm.getLaunchIntentForPackage("com.android.documentsui");
            }
            if (docs != null) {
                launchIntentShortcut(docs);
            }
        }

        private void openAppInfo(AppEntry entry) {
            if (entry == null) return;
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", entry.component.getPackageName(), null));
            launchIntentShortcut(intent);
        }

        private void uninstallApp(AppEntry entry) {
            if (entry == null) return;
            Intent intent = new Intent(Intent.ACTION_DELETE);
            intent.setData(Uri.fromParts("package", entry.component.getPackageName(), null));
            launchIntentShortcut(intent);
        }

        private void togglePin(AppEntry entry) {
            if (entry == null) return;
            if (pinnedKeys.contains(entry.flatKey)) {
                pinnedKeys.remove(entry.flatKey);
            } else {
                pinnedKeys.add(entry.flatKey);
            }
            savePinnedSet(prefs, pinnedKeys);
            rebuildFilteredList();
        }

        private void showContextMenu(final AppEntry entry, View anchorTile, float rawX, float rawY) {
            if (entry == null || contextMenuLayer == null) return;
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastContextMenuMs < 140L) {
                return;
            }
            lastContextMenuMs = now;
            contextMenuLayer.removeAllViews();

            LinearLayout menu = new LinearLayout(ctx);
            menu.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(colorMenuSurface);
            bg.setCornerRadius(dp(14));
            bg.setStroke(dp(1), colorBorder);
            menu.setBackground(bg);
            menu.setElevation(dp(24));
            menu.setPadding(dp(6), dp(8), dp(6), dp(8));
            menu.setClickable(true);

            // Header with small app icon + name
            LinearLayout header = new LinearLayout(ctx);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setPadding(dp(10), dp(4), dp(10), dp(8));

            ImageView miniIcon = new ImageView(ctx);
            miniIcon.setImageDrawable(entry.icon);
            miniIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(20), dp(20));
            iconLp.setMarginEnd(dp(8));
            header.addView(miniIcon, iconLp);

            TextView headerTitle = new TextView(ctx);
            headerTitle.setText(entry.label);
            headerTitle.setTextColor(colorTextPrimary);
            headerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
            headerTitle.setTypeface(Typeface.DEFAULT_BOLD);
            headerTitle.setSingleLine(true);
            headerTitle.setEllipsize(TextUtils.TruncateAt.END);
            header.addView(headerTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            menu.addView(header);

            View div = new View(ctx);
            div.setBackgroundColor(colorDivider);
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
            divLp.bottomMargin = dp(4);
            menu.addView(div, divLp);

            addMenuItem(menu, "Open", colorTextPrimary, new Runnable() {
                @Override
                public void run() {
                    launchApp(entry);
                }
            });

            final boolean isPinned = pinnedKeys.contains(entry.flatKey);
            addMenuItem(menu, isPinned ? "Unpin from Start" : "Pin to Start", colorTextPrimary, new Runnable() {
                @Override
                public void run() {
                    hideContextMenu();
                    togglePin(entry);
                }
            });

            addMenuItem(menu, "Add to Desktop", colorTextPrimary, new Runnable() {
                @Override
                public void run() {
                    hideContextMenu();
                    LauncherCustomDesktopHook.addAppToDesktop(
                            displayCtx, entry.component, entry.label, entry.icon);
                }
            });

            addMenuItem(menu, "App Info", colorTextPrimary, new Runnable() {
                @Override
                public void run() {
                    openAppInfo(entry);
                }
            });

            if (!entry.isSystemApp) {
                addMenuItem(menu, "Uninstall", 0xFFEF4444, new Runnable() {
                    @Override
                    public void run() {
                        uninstallApp(entry);
                    }
                });
            }

            int menuW = dp(210);
            menu.measure(
                    View.MeasureSpec.makeMeasureSpec(menuW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.AT_MOST));
            int menuH = menu.getMeasuredHeight();

            int targetX;
            int targetY;
            if (rawX > 0f && rawY > 0f) {
                targetX = Math.round(rawX);
                targetY = Math.round(rawY);
            } else if (anchorTile != null) {
                int[] loc = new int[2];
                anchorTile.getLocationInWindow(loc);
                targetX = loc[0] + anchorTile.getWidth() / 2;
                targetY = loc[1] + anchorTile.getHeight() / 2;
            } else {
                targetX = screenW / 2 - menuW / 2;
                targetY = screenH / 2 - menuH / 2;
            }

            if (targetX + menuW + dp(12) > screenW) {
                targetX = Math.max(dp(12), targetX - menuW);
            }
            int maxY = Math.max(dp(12), screenH - taskbarH - menuH - dp(12));
            targetY = Math.max(dp(12), Math.min(targetY, maxY));

            FrameLayout.LayoutParams menuLp = new FrameLayout.LayoutParams(
                    menuW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
            menuLp.leftMargin = targetX;
            menuLp.topMargin = targetY;
            contextMenuLayer.addView(menu, menuLp);
            contextMenuLayer.setVisibility(View.VISIBLE);
            powerMenuOpen = false;
        }

        private void showPowerMenu(View anchorBtn) {
            if (contextMenuLayer == null) return;
            contextMenuLayer.removeAllViews();

            LinearLayout menu = new LinearLayout(ctx);
            menu.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(colorMenuSurface);
            bg.setCornerRadius(dp(14));
            bg.setStroke(dp(1), colorBorder);
            menu.setBackground(bg);
            menu.setElevation(dp(24));
            menu.setPadding(dp(6), dp(8), dp(6), dp(8));
            menu.setClickable(true);

            LinearLayout header = new LinearLayout(ctx);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setPadding(dp(10), dp(4), dp(10), dp(8));

            ImageView pwrIcon = new ImageView(ctx);
            pwrIcon.setImageDrawable(new PowerIconDrawable(isDark ? 0xFFF87171 : 0xFFDC2626, dp(2)));
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(16), dp(16));
            iconLp.setMarginEnd(dp(8));
            header.addView(pwrIcon, iconLp);

            TextView headerTitle = new TextView(ctx);
            headerTitle.setText("Power");
            headerTitle.setTextColor(colorTextPrimary);
            headerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
            headerTitle.setTypeface(Typeface.DEFAULT_BOLD);
            header.addView(headerTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            menu.addView(header);

            View div = new View(ctx);
            div.setBackgroundColor(colorDivider);
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
            divLp.bottomMargin = dp(4);
            menu.addView(div, divLp);

            // Track currently armed 2-tap confirm reset callback so only one row stays armed at a time.
            final Runnable[] activeReset = new Runnable[1];

            addMenuItem(menu, "Lock Screen", colorTextPrimary, new Runnable() {
                @Override
                public void run() {
                    executeLockScreen();
                }
            });

            addMenuItem(menu, "Power Menu", colorTextPrimary, new Runnable() {
                @Override
                public void run() {
                    executeShowGlobalActions();
                }
            });

            addConfirmPowerItem(menu, "Restart", "Tap again to Restart",
                    colorTextPrimary, isDark ? 0xFFFBBF24 : 0xFFD97706, activeReset, new Runnable() {
                        @Override
                        public void run() {
                            executeRestart(false);
                        }
                    });

            addConfirmPowerItem(menu, "Power Off", "Tap again to Power Off",
                    isDark ? 0xFFF87171 : 0xFFDC2626, isDark ? 0xFFF87171 : 0xFFDC2626, activeReset, new Runnable() {
                        @Override
                        public void run() {
                            executeShutdown();
                        }
                    });

            // Optional Advanced Power Menu actions when user has Advanced Power Menu enabled
            if (ModConfig.isAdvancedPowerMenuEnabled(ctx)) {
                final String[][] advSpecs = new String[][]{
                        {"soft_reboot", "Soft Reboot"},
                        {"recovery", "Recovery"},
                        {"download", "Download Mode"},
                        {"bootloader", "Bootloader"},
                        {"safemode", "Safe Mode"}
                };
                List<String[]> enabledAdv = new ArrayList<String[]>();
                for (int i = 0; i < advSpecs.length; i++) {
                    if (ModConfig.isPowerMenuActionEnabled(ctx, advSpecs[i][0])) {
                        enabledAdv.add(advSpecs[i]);
                    }
                }
                if (!enabledAdv.isEmpty()) {
                    View advDiv = new View(ctx);
                    advDiv.setBackgroundColor(colorDivider);
                    LinearLayout.LayoutParams advDivLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
                    advDivLp.topMargin = dp(4);
                    advDivLp.bottomMargin = dp(4);
                    menu.addView(advDiv, advDivLp);

                    TextView advLbl = new TextView(ctx);
                    advLbl.setText("ADVANCED");
                    advLbl.setTextColor(colorTextSecondary);
                    advLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
                    advLbl.setTypeface(Typeface.DEFAULT_BOLD);
                    advLbl.setLetterSpacing(0.08f);
                    advLbl.setPadding(dp(12), dp(2), dp(12), dp(3));
                    menu.addView(advLbl);

                    int confirmTint = isDark ? 0xFFFBBF24 : 0xFFD97706;
                    for (int i = 0; i < enabledAdv.size(); i++) {
                        final String cmd = enabledAdv.get(i)[0];
                        final String label = enabledAdv.get(i)[1];
                        addConfirmPowerItem(menu, label, "Tap again to " + label,
                                colorTextPrimary, confirmTint, activeReset, new Runnable() {
                                    @Override
                                    public void run() {
                                        if ("safemode".equals(cmd)) {
                                            executeRestart(true);
                                        } else {
                                            executeAdvancedPowerBroadcast(cmd);
                                        }
                                    }
                                });
                    }
                }
            }

            int menuW = dp(224);
            menu.measure(
                    View.MeasureSpec.makeMeasureSpec(menuW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.AT_MOST));
            int menuH = menu.getMeasuredHeight();

            int targetX;
            int targetY;
            if (anchorBtn != null) {
                int[] loc = new int[2];
                anchorBtn.getLocationInWindow(loc);
                targetX = loc[0] + anchorBtn.getWidth() - menuW;
                targetY = loc[1] - menuH - dp(8);
            } else {
                targetX = screenW - menuW - dp(24);
                targetY = screenH - taskbarH - menuH - dp(24);
            }

            targetX = Math.max(dp(12), Math.min(targetX, screenW - menuW - dp(12)));
            int maxY = Math.max(dp(12), screenH - taskbarH - menuH - dp(12));
            targetY = Math.max(dp(12), Math.min(targetY, maxY));

            FrameLayout.LayoutParams menuLp = new FrameLayout.LayoutParams(
                    menuW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
            menuLp.leftMargin = targetX;
            menuLp.topMargin = targetY;
            contextMenuLayer.addView(menu, menuLp);
            contextMenuLayer.setVisibility(View.VISIBLE);
            powerMenuOpen = true;
        }

        private void addConfirmPowerItem(
                LinearLayout menu,
                final String label,
                final String confirmLabel,
                final int normalColor,
                final int armedColor,
                final Runnable[] activeReset,
                final Runnable action) {
            final TextView item = new TextView(ctx);
            item.setText(label);
            item.setTextColor(normalColor);
            item.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f);
            item.setPadding(dp(12), dp(9), dp(12), dp(9));
            final GradientDrawable hoverBg = new GradientDrawable();
            hoverBg.setCornerRadius(dp(9));
            hoverBg.setColor(Color.TRANSPARENT);
            applyRipple(item, hoverBg, dp(9));

            final boolean[] armed = new boolean[]{false};
            final int armedBgColor = Color.argb(isDark ? 48 : 28,
                    Color.red(armedColor), Color.green(armedColor), Color.blue(armedColor));
            final Runnable resetSelf = new Runnable() {
                @Override
                public void run() {
                    armed[0] = false;
                    item.setText(label);
                    item.setTextColor(normalColor);
                    item.setTypeface(Typeface.DEFAULT);
                    hoverBg.setColor(Color.TRANSPARENT);
                }
            };

            item.setOnHoverListener(new View.OnHoverListener() {
                @Override
                public boolean onHover(View v, MotionEvent event) {
                    if (armed[0]) return false;
                    if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER) {
                        hoverBg.setColor(colorHover);
                    } else if (event.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) {
                        hoverBg.setColor(Color.TRANSPARENT);
                    }
                    return false;
                }
            });
            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!armed[0]) {
                        if (activeReset[0] != null && activeReset[0] != resetSelf) {
                            activeReset[0].run();
                        }
                        armed[0] = true;
                        activeReset[0] = resetSelf;
                        item.setText(confirmLabel);
                        item.setTextColor(armedColor);
                        item.setTypeface(Typeface.DEFAULT_BOLD);
                        hoverBg.setColor(armedBgColor);
                        return;
                    }
                    activeReset[0] = null;
                    action.run();
                }
            });
            menu.addView(item, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        private void executeLockScreen() {
            dismiss(false);
            MAIN.postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                        if (pm != null) {
                            XposedHelpers.callMethod(pm, "goToSleep", SystemClock.uptimeMillis());
                            return;
                        }
                    } catch (Throwable err) {
                        XposedBridge.log(TAG + ": StartMenu goToSleep failed: " + err);
                    }
                    try {
                        Object wmSvc = getIWindowManager();
                        if (wmSvc != null) {
                            XposedHelpers.callMethod(wmSvc, "lockNow", new Class<?>[]{Bundle.class}, (Bundle) null);
                            return;
                        }
                    } catch (Throwable err) {
                        XposedBridge.log(TAG + ": StartMenu lockNow fallback failed: " + err);
                    }
                    Toast.makeText(displayCtx, "Unable to lock screen", Toast.LENGTH_SHORT).show();
                }
            }, 60L);
        }

        private void executeShowGlobalActions() {
            dismiss(false);
            MAIN.postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        Object wmSvc = getIWindowManager();
                        if (wmSvc != null) {
                            XposedHelpers.callMethod(wmSvc, "showGlobalActions");
                            return;
                        }
                    } catch (Throwable err) {
                        XposedBridge.log(TAG + ": StartMenu showGlobalActions failed: " + err);
                    }
                    Toast.makeText(displayCtx, "Unable to open Power Menu", Toast.LENGTH_SHORT).show();
                }
            }, 80L);
        }

        private void executeRestart(final boolean safeMode) {
            dismiss(false);
            MAIN.postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        Object sbs = getIStatusBarService();
                        if (sbs != null) {
                            XposedHelpers.callMethod(sbs, "reboot", safeMode);
                            return;
                        }
                    } catch (Throwable err) {
                        XposedBridge.log(TAG + ": StartMenu statusbar reboot(" + safeMode + ") failed: " + err);
                    }
                    sendPowerActionBroadcast(safeMode ? "safemode" : "reboot");
                }
            }, 90L);
        }

        private void executeShutdown() {
            dismiss(false);
            MAIN.postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        Object sbs = getIStatusBarService();
                        if (sbs != null) {
                            XposedHelpers.callMethod(sbs, "shutdown");
                            return;
                        }
                    } catch (Throwable err) {
                        XposedBridge.log(TAG + ": StartMenu statusbar shutdown failed: " + err);
                    }
                    sendPowerActionBroadcast("shutdown");
                }
            }, 90L);
        }

        private void executeAdvancedPowerBroadcast(final String cmd) {
            dismiss(false);
            MAIN.postDelayed(new Runnable() {
                @Override
                public void run() {
                    sendPowerActionBroadcast(cmd);
                }
            }, 90L);
        }

        private void sendPowerActionBroadcast(String cmd) {
            try {
                Intent intent = new Intent(ModConfig.ACTION_POWER_ACTION);
                intent.setPackage("android");
                intent.putExtra(ModConfig.EXTRA_POWER_ACTION, cmd);
                ctx.sendBroadcast(intent, "android.permission.DEVICE_POWER");
            } catch (Throwable err) {
                XposedBridge.log(TAG + ": StartMenu power broadcast(" + cmd + ") failed: " + err);
                Toast.makeText(displayCtx, "Power action unavailable", Toast.LENGTH_SHORT).show();
            }
        }

        private Object getIWindowManager() {
            try {
                Class<?> sm = Class.forName("android.os.ServiceManager");
                IBinder binder = (IBinder) XposedHelpers.callStaticMethod(sm, "getService", "window");
                if (binder == null) return null;
                Class<?> stub = Class.forName("android.view.IWindowManager$Stub");
                return XposedHelpers.callStaticMethod(stub, "asInterface", binder);
            } catch (Throwable ignored) {
                return null;
            }
        }

        private Object getIStatusBarService() {
            try {
                Class<?> sm = Class.forName("android.os.ServiceManager");
                IBinder binder = (IBinder) XposedHelpers.callStaticMethod(sm, "getService", "statusbar");
                if (binder == null) return null;
                Class<?> stub = Class.forName("com.android.internal.statusbar.IStatusBarService$Stub");
                return XposedHelpers.callStaticMethod(stub, "asInterface", binder);
            } catch (Throwable ignored) {
                return null;
            }
        }

        private void addMenuItem(LinearLayout menu, String label, int textColor, final Runnable action) {
            final TextView item = new TextView(ctx);
            item.setText(label);
            item.setTextColor(textColor);
            item.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f);
            item.setPadding(dp(12), dp(9), dp(12), dp(9));
            final GradientDrawable hoverBg = new GradientDrawable();
            hoverBg.setCornerRadius(dp(9));
            hoverBg.setColor(Color.TRANSPARENT);
            applyRipple(item, hoverBg, dp(9));
            item.setOnHoverListener(new View.OnHoverListener() {
                @Override
                public boolean onHover(View v, MotionEvent event) {
                    if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER) {
                        hoverBg.setColor(colorHover);
                    } else if (event.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) {
                        hoverBg.setColor(Color.TRANSPARENT);
                    }
                    return false;
                }
            });
            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    action.run();
                }
            });
            menu.addView(item, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        private void hideContextMenu() {
            powerMenuOpen = false;
            if (contextMenuLayer != null) {
                contextMenuLayer.removeAllViews();
                contextMenuLayer.setVisibility(View.GONE);
            }
        }

        private final class TileHolder {
            final LinearLayout root;
            final GradientDrawable bg;
            final ImageView iconView;
            final View pinDot;
            final TextView labelView;
            AppEntry boundEntry;
            float lastRawX;
            float lastRawY;

            TileHolder() {
                root = new LinearLayout(ctx);
                root.setOrientation(LinearLayout.VERTICAL);
                root.setGravity(Gravity.CENTER_HORIZONTAL);
                root.setPadding(dp(6), dp(10), dp(6), dp(8));

                bg = new GradientDrawable();
                bg.setCornerRadius(dp(13));
                bg.setColor(Color.TRANSPARENT);
                applyRipple(root, bg, dp(13));

                FrameLayout iconWrap = new FrameLayout(ctx);
                iconView = new ImageView(ctx);
                iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iconWrap.addView(iconView, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                pinDot = new View(ctx);
                GradientDrawable dotBg = new GradientDrawable();
                dotBg.setShape(GradientDrawable.OVAL);
                dotBg.setColor(colorAccent);
                dotBg.setStroke(dp(1), colorSurface);
                pinDot.setBackground(dotBg);
                FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(
                        dp(8), dp(8), Gravity.TOP | Gravity.END);
                iconWrap.addView(pinDot, dotLp);

                root.addView(iconWrap, new LinearLayout.LayoutParams(dp(48), dp(48)));

                labelView = new TextView(ctx);
                labelView.setTextColor(colorTextPrimary);
                labelView.setGravity(Gravity.CENTER_HORIZONTAL);
                labelView.setMaxLines(2);
                labelView.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lblLp.topMargin = dp(6);
                root.addView(labelView, lblLp);

                root.setOnHoverListener(new View.OnHoverListener() {
                    @Override
                    public boolean onHover(View v, MotionEvent event) {
                        int act = event.getActionMasked();
                        if (act == MotionEvent.ACTION_HOVER_ENTER) {
                            bg.setColor(colorHover);
                        } else if (act == MotionEvent.ACTION_HOVER_EXIT) {
                            bg.setColor(Color.TRANSPARENT);
                        }
                        return false;
                    }
                });
                root.setOnTouchListener(new View.OnTouchListener() {
                    @Override
                    public boolean onTouch(View v, MotionEvent event) {
                        lastRawX = event.getRawX();
                        lastRawY = event.getRawY();
                        if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                                && (event.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) {
                            showContextMenu(boundEntry, v, lastRawX, lastRawY);
                            return true;
                        }
                        return false;
                    }
                });
                root.setOnGenericMotionListener(new View.OnGenericMotionListener() {
                    @Override
                    public boolean onGenericMotion(View v, MotionEvent event) {
                        if (event.isFromSource(InputDevice.SOURCE_MOUSE)
                                && event.getActionMasked() == MotionEvent.ACTION_BUTTON_PRESS
                                && event.getActionButton() == MotionEvent.BUTTON_SECONDARY) {
                            showContextMenu(boundEntry, v, event.getRawX(), event.getRawY());
                            return true;
                        }
                        return false;
                    }
                });
                root.setOnContextClickListener(new View.OnContextClickListener() {
                    @Override
                    public boolean onContextClick(View v) {
                        showContextMenu(boundEntry, v, lastRawX, lastRawY);
                        return true;
                    }
                });
                root.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        launchApp(boundEntry);
                    }
                });
                root.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View v) {
                        showContextMenu(boundEntry, v, lastRawX, lastRawY);
                        return true;
                    }
                });
            }

            void bind(AppEntry entry) {
                boundEntry = entry;
                float sf = Math.max(0.70f, Math.min(1.30f, iconScalePercent / 100f));
                int iconPx = Math.max(dp(32), Math.round(dp(48) * sf));
                ViewGroup iconWrap = (ViewGroup) iconView.getParent();
                ViewGroup.LayoutParams wrapLp = iconWrap.getLayoutParams();
                if (wrapLp != null && (wrapLp.width != iconPx || wrapLp.height != iconPx)) {
                    wrapLp.width = iconPx;
                    wrapLp.height = iconPx;
                    iconWrap.setLayoutParams(wrapLp);
                }
                iconView.setImageDrawable(entry.icon);
                labelView.setText(entry.label);
                labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f * Math.max(0.85f, Math.min(1.18f, sf)));
                boolean showPin = (activeTab == 0) && pinnedKeys.contains(entry.flatKey);
                pinDot.setVisibility(showPin ? View.VISIBLE : View.GONE);
                bg.setColor(Color.TRANSPARENT);
            }
        }

        private final class AppGridAdapter extends BaseAdapter {
            @Override
            public int getCount() {
                return filteredApps.size();
            }

            @Override
            public Object getItem(int position) {
                return filteredApps.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TileHolder holder;
                if (convertView == null) {
                    holder = new TileHolder();
                    convertView = holder.root;
                    convertView.setTag(holder);
                } else {
                    holder = (TileHolder) convertView.getTag();
                }
                holder.bind(filteredApps.get(position));
                return convertView;
            }
        }
    }

    private static final class PowerIconDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF arcBounds = new RectF();

        PowerIconDrawable(int color, float strokeWidthPx) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(Math.max(1.5f, strokeWidthPx));
            paint.setColor(color);
        }

        void setIconColor(int color) {
            paint.setColor(color);
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            android.graphics.Rect b = getBounds();
            float w = b.width();
            float h = b.height();
            float size = Math.min(w, h);
            if (size <= 0f) return;
            float cx = b.centerX();
            float cy = b.centerY() + size * 0.04f;
            float r = size * 0.37f;
            arcBounds.set(cx - r, cy - r, cx + r, cy + r);
            canvas.drawArc(arcBounds, -52f, 284f, false, paint);
            canvas.drawLine(cx, cy - r * 1.18f, cx, cy - r * 0.12f, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
