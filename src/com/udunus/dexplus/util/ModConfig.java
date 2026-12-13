package com.udunus.dexplus.util;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.database.Cursor;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import de.robv.android.xposed.XSharedPreferences;

public final class ModConfig {
    public static final String TAG = "DexPlus";
    public static final String MODULE_PACKAGE = "com.udunus.dexplus";
    public static final String PREFS_NAME = "internal_dex_prefs";
    public static final String AUTHORITY = "com.udunus.dexplus.provider";
    public static final Uri PREFS_URI = Uri.parse("content://" + AUTHORITY + "/prefs");
    public static final String ACTION_PREFS_CHANGED = "com.udunus.dexplus.ACTION_PREFS_CHANGED";
    public static final String ACTION_DESKTOP_COMMAND = "com.udunus.dexplus.ACTION_DESKTOP_COMMAND";
    public static final String ACTION_RESTART_HOST = "com.udunus.dexplus.ACTION_RESTART_HOST";
    public static final String ACTION_POWER_ACTION = "com.udunus.dexplus.ACTION_POWER_ACTION";
    public static final String EXTRA_POWER_ACTION = "power_action";
    public static final String PERMISSION_RESTART_HOST = "com.udunus.dexplus.permission.RESTART_HOST";
    public static final String PERMISSION_INTERNAL_IPC = "com.udunus.dexplus.permission.INTERNAL_IPC";
    public static final String EXTRA_RESTART_TARGET = "target";
    public static final String EXTRA_RESET = "__dexplus_reset__";
    public static final String EFFECTS_KEY = "externaldex_effects";
    public static final String DEXSC_EXT = ".dexsc";
    public static final int FLAG_RECEIVER_EXPORTED = 2;

    // General
    public static final String KEY_MODULE_ENABLED = "module_enabled";
    public static final String KEY_FORCE_INTERNAL_DEX = "force_internal_dex";
    public static final String KEY_HIDE_PHYSICAL_KB_TOOLBAR = "hide_physical_kb_toolbar";
    public static final String KEY_ADVANCED_POWER_MENU = "advanced_power_menu";
    public static final String KEY_POWER_MENU_HIDE_LOCKSCREEN = "power_menu_hide_lockscreen";
    public static final String KEY_POWER_MENU_ACTIONS = "power_menu_actions";
    public static final String DEFAULT_POWER_MENU_ACTIONS =
            "soft_reboot,restart_systemui,recovery,download,bootloader,safemode";

    // Taskbar & Status Panel (Launcher)
    public static final String KEY_DEX_TASKBAR_ENABLED = "dex_taskbar_enabled";
    public static final String KEY_INTERNAL_DEX_DPI_SCALE = "internal_dex_dpi_scale";
    public static final int DPI_SCALE_DEFAULT = 100;
    public static final int INTERNAL_DPI_SCALE_MIN = 50;
    public static final int INTERNAL_DPI_SCALE_MAX = 150;
    public static final String KEY_TASKBAR_ICON_SCALE = "taskbar_icon_scale";
    public static final String KEY_TASKBAR_HEIGHT_SCALE = "taskbar_height_scale";
    public static final String KEY_STATUS_PANEL_MODE = "status_panel_mode"; // 0 = DeX Panels + Fallback, 1 = System Shade
    public static final String KEY_SHOW_DEX_FINDER_BTN = "show_dex_finder_btn";
    public static final String KEY_TASKBAR_CUSTOM_LAYOUT_ENABLED = "taskbar_custom_layout_enabled";
    public static final String KEY_TASKBAR_ALIGNMENT = "taskbar_alignment"; // 0 = Center, 1 = Left
    public static final String KEY_TASKBAR_LAYOUT_SPEC = "taskbar_layout_spec";
    public static final String KEY_TASKBAR_HOME_STYLE = "taskbar_home_style"; // 0 = Standard Icon, 1 = Iconless Strip (Show Desktop)
    public static final String KEY_TASKBAR_HOME_SLIVER_DP = "taskbar_home_sliver_dp"; // 6..36 dp
    public static final String KEY_CUSTOM_APP_DRAWER = "custom_app_drawer";
    public static final String KEY_APP_DRAWER_STYLE = "app_drawer_style"; // 0 = Start Menu Popup, 1 = Desktop Full Panel
    public static final String KEY_APP_DRAWER_COLUMNS = "app_drawer_columns"; // 4..8
    public static final String KEY_APP_DRAWER_ICON_SCALE = "app_drawer_icon_scale"; // 70..130

    // Modular Taskbar Item IDs & Zones
    public static final String TB_ITEM_BACK = "back";
    public static final String TB_ITEM_HOME = "home";
    public static final String TB_ITEM_RECENTS = "recents";
    public static final String TB_ITEM_FINDER = "finder";
    public static final String TB_ITEM_ALL_APPS = "all_apps";
    public static final String TB_ITEM_APPS = "apps";

    public static final String TB_ZONE_LEFT = "left";
    public static final String TB_ZONE_MAIN = "main";
    public static final String TB_ZONE_RIGHT = "right";
    public static final String TB_ZONE_FAR_RIGHT = "far_right";

    public static final int DEFAULT_TASKBAR_ALIGNMENT = 1; // Left Edge
    public static final int DEFAULT_TASKBAR_HOME_STYLE = 1; // Iconless Strip (Show Desktop)
    public static final int DEFAULT_TASKBAR_HOME_SLIVER_DP = 15;

    public static final String DEFAULT_TASKBAR_LAYOUT_SPEC =
            "[{\"id\":\"all_apps\",\"zone\":\"main\",\"visible\":true},"
            + "{\"id\":\"finder\",\"zone\":\"main\",\"visible\":true},"
            + "{\"id\":\"recents\",\"zone\":\"main\",\"visible\":true},"
            + "{\"id\":\"apps\",\"zone\":\"main\",\"visible\":true},"
            + "{\"id\":\"back\",\"zone\":\"main\",\"visible\":false},"
            + "{\"id\":\"home\",\"zone\":\"far_right\",\"visible\":true}]";

    // External DeX (Connected Monitors)
    public static final String KEY_EXTERNAL_DEX_DPI_SCALE = "external_dex_dpi_scale";
    public static final int EXTERNAL_DPI_SCALE_MIN = 50;
    public static final int EXTERNAL_DPI_SCALE_MAX = 200;
    public static final String KEY_EXTERNAL_TASKBAR_ICON_SCALE = "external_taskbar_icon_scale";
    public static final String KEY_EXTERNAL_TASKBAR_HEIGHT_SCALE = "external_taskbar_height_scale";
    public static final String KEY_EXTERNAL_SHOW_FINDER_BTN = "external_show_finder_btn";
    public static final String KEY_EXTERNAL_TASKBAR_CUSTOM_LAYOUT_ENABLED = "external_taskbar_custom_layout_enabled";
    public static final String KEY_EXTERNAL_TASKBAR_ALIGNMENT = "external_taskbar_alignment";
    public static final String KEY_EXTERNAL_TASKBAR_LAYOUT_SPEC = "external_taskbar_layout_spec";
    public static final String KEY_EXTERNAL_TASKBAR_HOME_STYLE = "external_taskbar_home_style";
    public static final String KEY_EXTERNAL_TASKBAR_HOME_SLIVER_DP = "external_taskbar_home_sliver_dp";
    public static final String KEY_EXTERNAL_CUSTOM_APP_DRAWER = "external_custom_app_drawer";
    public static final String KEY_EXTERNAL_DESKTOP_ENABLED = "external_desktop_enabled";
    public static final String KEY_EXTERNAL_DESKTOP_ICON_SCALE = "external_desktop_icon_scale";
    public static final String KEY_EXTERNAL_DESKTOP_DOUBLE_CLICK = "external_desktop_double_click";
    public static final String KEY_EXTERNAL_DESKTOP_FREEFORM_LAUNCH = "external_desktop_freeform_launch";
    public static final String KEY_EXTERNAL_DESKTOP_FREE_PLACEMENT = "external_desktop_free_placement";
    public static final String KEY_EXTERNAL_DESKTOP_FILE_BASED = "external_desktop_file_based";
    public static final String KEY_EXTERNAL_DESKTOP_FOLDER_PATH = "external_desktop_folder_path";
    public static final String KEY_EXTERNAL_DESKTOP_NEW_FILE_TYPES = "external_desktop_new_file_types";

    // Desktop (Launcher)
    public static final String KEY_DESKTOP_ICON_SCALE = "desktop_icon_scale";
    public static final String KEY_DESKTOP_DOUBLE_CLICK = "desktop_double_click";
    public static final String KEY_DESKTOP_FREEFORM_LAUNCH = "desktop_freeform_launch";
    public static final String KEY_DESKTOP_FREE_PLACEMENT = "desktop_free_placement";
    public static final String KEY_DESKTOP_FILE_BASED = "desktop_file_based";
    public static final String KEY_DESKTOP_FOLDER_PATH = "desktop_folder_path";
    public static final String DEFAULT_DESKTOP_FOLDER_PATH = "/storage/emulated/0/Desktop";

    public static String getDefaultDesktopFolderPath() {
        try {
            File ext = Environment.getExternalStorageDirectory();
            if (ext != null) {
                return new File(ext, "Desktop").getAbsolutePath();
            }
        } catch (Throwable ignored) {}
        return DEFAULT_DESKTOP_FOLDER_PATH;
    }

    public static final String KEY_DESKTOP_NEW_FILE_TYPES = "desktop_new_file_types";
    public static final String DEFAULT_DESKTOP_NEW_FILE_TYPES =
            "[{\"ext\":\"txt\",\"label\":\"Text Document\"}]";

    // Window Decorations & Status Bar (SystemUI)
    public static final String KEY_HIDE_STATUS_BAR = "hide_status_bar";
    public static final String KEY_TOP_EDGE_MAXIMIZE = "top_edge_maximize";
    public static final String KEY_HIDE_FULLSCREEN_BTN = "hide_fullscreen_btn";
    public static final String KEY_HOLD_MAXIMIZE_FULLSCREEN = "hold_maximize_fullscreen";
    public static final String KEY_BACK_BUTTON_ENABLED = "back_button_enabled";
    public static final String KEY_PIN_BUTTON_ENABLED = "pin_button_enabled";
    public static final String KEY_HIDE_APP_CHEVRON = "hide_app_chevron";
    public static final String KEY_HEADER_MENU_CUSTOM_ENABLED = "header_menu_custom_enabled";
    public static final String KEY_ADD_TRANSPARENCY_SLIDER = "add_transparency_slider";
    public static final String KEY_ADD_APP_INFO_BTN = "add_app_info_btn";
    public static final String KEY_ADD_EXTRA_WINDOW_TOOLS = "add_extra_window_tools";
    public static final String KEY_DEFAULT_WINDOW_OPACITY = "default_window_opacity";
    public static final String KEY_WINDOW_CORNER_RADIUS = "window_corner_radius";

    // Framework / Multi-Window
    public static final String KEY_FORCE_RESIZABLE_WINDOWS = "force_resizable_windows";
    public static final String KEY_FULLSCREEN_INSIDE = "fullscreen_inside_window";

    private static final Map<String, Object> DEFAULTS = createDefaults();
    private static volatile Map<String, Object> cache = DEFAULTS;
    private static final Object CACHE_LOCK = new Object();
    private static final Object XPREFS_LOCK = new Object();
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile boolean receiverRegistered = false;
    private static volatile long lastRegisterAttemptMs = 0L;
    private static volatile boolean providerLoadedOnce = false;
    private static volatile long lastReloadTime = 0L;
    private static volatile boolean xPrefsLoadedOnce = false;
    private static XSharedPreferences xPrefs;
    private static volatile Handler bgHandler;
    private static volatile boolean restartRegistered = false;

    private ModConfig() {}

    private static Map<String, Object> createDefaults() {
        Map<String, Object> defaults = new HashMap<>();
        defaults.put(KEY_MODULE_ENABLED, true);
        defaults.put(KEY_FORCE_INTERNAL_DEX, false);
        defaults.put(KEY_HIDE_PHYSICAL_KB_TOOLBAR, true);
        defaults.put(KEY_ADVANCED_POWER_MENU, false);
        defaults.put(KEY_POWER_MENU_HIDE_LOCKSCREEN, false);
        defaults.put(KEY_POWER_MENU_ACTIONS, DEFAULT_POWER_MENU_ACTIONS);

        defaults.put(KEY_DEX_TASKBAR_ENABLED, true);
        defaults.put(KEY_INTERNAL_DEX_DPI_SCALE, DPI_SCALE_DEFAULT);
        defaults.put(KEY_TASKBAR_ICON_SCALE, 100);
        defaults.put(KEY_TASKBAR_HEIGHT_SCALE, 100);
        defaults.put(KEY_STATUS_PANEL_MODE, 0);
        defaults.put(KEY_SHOW_DEX_FINDER_BTN, true);
        defaults.put(KEY_TASKBAR_CUSTOM_LAYOUT_ENABLED, false);
        defaults.put(KEY_TASKBAR_ALIGNMENT, DEFAULT_TASKBAR_ALIGNMENT);
        defaults.put(KEY_TASKBAR_LAYOUT_SPEC, DEFAULT_TASKBAR_LAYOUT_SPEC);
        defaults.put(KEY_TASKBAR_HOME_STYLE, DEFAULT_TASKBAR_HOME_STYLE);
        defaults.put(KEY_TASKBAR_HOME_SLIVER_DP, DEFAULT_TASKBAR_HOME_SLIVER_DP);
        defaults.put(KEY_CUSTOM_APP_DRAWER, false);
        defaults.put(KEY_APP_DRAWER_STYLE, 0);
        defaults.put(KEY_APP_DRAWER_COLUMNS, 5);
        defaults.put(KEY_APP_DRAWER_ICON_SCALE, 100);

        defaults.put(KEY_EXTERNAL_DEX_DPI_SCALE, DPI_SCALE_DEFAULT);
        defaults.put(KEY_EXTERNAL_TASKBAR_ICON_SCALE, 100);
        defaults.put(KEY_EXTERNAL_TASKBAR_HEIGHT_SCALE, 100);
        defaults.put(KEY_EXTERNAL_SHOW_FINDER_BTN, true);
        defaults.put(KEY_EXTERNAL_TASKBAR_CUSTOM_LAYOUT_ENABLED, false);
        defaults.put(KEY_EXTERNAL_TASKBAR_ALIGNMENT, DEFAULT_TASKBAR_ALIGNMENT);
        defaults.put(KEY_EXTERNAL_TASKBAR_LAYOUT_SPEC, DEFAULT_TASKBAR_LAYOUT_SPEC);
        defaults.put(KEY_EXTERNAL_TASKBAR_HOME_STYLE, DEFAULT_TASKBAR_HOME_STYLE);
        defaults.put(KEY_EXTERNAL_TASKBAR_HOME_SLIVER_DP, DEFAULT_TASKBAR_HOME_SLIVER_DP);
        defaults.put(KEY_EXTERNAL_CUSTOM_APP_DRAWER, false);
        defaults.put(KEY_EXTERNAL_DESKTOP_ENABLED, false);
        defaults.put(KEY_EXTERNAL_DESKTOP_ICON_SCALE, 100);
        defaults.put(KEY_EXTERNAL_DESKTOP_DOUBLE_CLICK, true);
        defaults.put(KEY_EXTERNAL_DESKTOP_FREEFORM_LAUNCH, true);
        defaults.put(KEY_EXTERNAL_DESKTOP_FREE_PLACEMENT, true);
        defaults.put(KEY_EXTERNAL_DESKTOP_FILE_BASED, false);
        defaults.put(KEY_EXTERNAL_DESKTOP_FOLDER_PATH, getDefaultDesktopFolderPath());
        defaults.put(KEY_EXTERNAL_DESKTOP_NEW_FILE_TYPES, DEFAULT_DESKTOP_NEW_FILE_TYPES);

        defaults.put(KEY_DESKTOP_ICON_SCALE, 100);
        defaults.put(KEY_DESKTOP_DOUBLE_CLICK, true);
        defaults.put(KEY_DESKTOP_FREEFORM_LAUNCH, true);
        defaults.put(KEY_DESKTOP_FREE_PLACEMENT, true);
        defaults.put(KEY_DESKTOP_FILE_BASED, false);
        defaults.put(KEY_DESKTOP_FOLDER_PATH, getDefaultDesktopFolderPath());
        defaults.put(KEY_DESKTOP_NEW_FILE_TYPES, DEFAULT_DESKTOP_NEW_FILE_TYPES);

        defaults.put(KEY_HIDE_STATUS_BAR, true);
        defaults.put(KEY_TOP_EDGE_MAXIMIZE, true);
        defaults.put(KEY_HIDE_FULLSCREEN_BTN, true);
        defaults.put(KEY_HOLD_MAXIMIZE_FULLSCREEN, true);
        defaults.put(KEY_BACK_BUTTON_ENABLED, true);
        defaults.put(KEY_PIN_BUTTON_ENABLED, true);
        defaults.put(KEY_HIDE_APP_CHEVRON, true);
        defaults.put(KEY_HEADER_MENU_CUSTOM_ENABLED, true);
        defaults.put(KEY_ADD_TRANSPARENCY_SLIDER, true);
        defaults.put(KEY_ADD_APP_INFO_BTN, true);
        defaults.put(KEY_ADD_EXTRA_WINDOW_TOOLS, true);
        defaults.put(KEY_DEFAULT_WINDOW_OPACITY, 100);
        defaults.put(KEY_WINDOW_CORNER_RADIUS, -1);

        defaults.put(KEY_FORCE_RESIZABLE_WINDOWS, true);
        defaults.put(KEY_FULLSCREEN_INSIDE, true);
        return Collections.unmodifiableMap(defaults);
    }

    public static Map<String, Object> getDefaults() {
        return DEFAULTS;
    }

    private static Handler getBgHandler() {
        Handler h = bgHandler;
        if (h != null) return h;
        synchronized (ModConfig.class) {
            if (bgHandler == null) {
                HandlerThread ht = new HandlerThread("dexplus-cfg");
                ht.start();
                bgHandler = new Handler(ht.getLooper());
            }
            return bgHandler;
        }
    }

    public static SharedPreferences getLocalPrefs(Context context) {
        Context storageCtx = context;
        try {
            Context dpCtx = context.createDeviceProtectedStorageContext();
            if (dpCtx != null) {
                storageCtx = dpCtx;
            }
        } catch (Throwable ignored) {}
        try {
            @SuppressWarnings("deprecation")
            SharedPreferences sp = storageCtx.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE);
            return sp;
        } catch (Throwable t) {
            return storageCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        }
    }

    public static void addChangeListener(Runnable listener) {
        if (listener != null && !LISTENERS.contains(listener)) {
            LISTENERS.add(listener);
        }
    }

    public static boolean isLiveSyncActive() {
        return receiverRegistered && providerLoadedOnce;
    }

    public static void ensureInitialized(Context context) {
        if (context == null) return;
        if (!receiverRegistered) {
            long now = SystemClock.uptimeMillis();
            if (now - lastRegisterAttemptMs < 10_000L && lastRegisterAttemptMs != 0L) {
                return;
            }
            boolean justRegistered = false;
            synchronized (ModConfig.class) {
                if (!receiverRegistered) {
                    lastRegisterAttemptMs = SystemClock.uptimeMillis();
                    try {
                        final Context appCtx = context.getApplicationContext() != null
                                ? context.getApplicationContext() : context;
                        final Handler worker = getBgHandler();
                        IntentFilter filter = new IntentFilter(ACTION_PREFS_CHANGED);
                        BroadcastReceiver receiver = new BroadcastReceiver() {
                            @Override
                            public void onReceive(Context ctx, Intent intent) {
                                try {
                                    if (intent == null) return;
                                    boolean changed;
                                    Bundle extras = intent.getExtras();
                                    if (extras != null) {
                                        changed = applyBundleToCache(extras);
                                    } else {
                                        changed = reloadFromProviderWithDiff(appCtx);
                                    }
                                    if (changed) {
                                        notifyListeners();
                                    }
                                } catch (Throwable t) {
                                    Log.w(TAG, "ACTION_PREFS_CHANGED onReceive error: " + t);
                                }
                            }
                        };
                        if (Build.VERSION.SDK_INT >= 33) {
                            appCtx.registerReceiver(receiver, filter, PERMISSION_INTERNAL_IPC,
                                    worker, FLAG_RECEIVER_EXPORTED);
                        } else {
                            appCtx.registerReceiver(receiver, filter, PERMISSION_INTERNAL_IPC, worker);
                        }
                        try {
                            appCtx.getContentResolver().registerContentObserver(
                                    PREFS_URI,
                                    true,
                                    new ContentObserver(worker) {
                                        @Override
                                        public void onChange(boolean selfChange) {
                                            try {
                                                if (reloadFromProviderWithDiff(appCtx)) {
                                                    notifyListeners();
                                                }
                                            } catch (Throwable ignored) {}
                                        }
                                    });
                        } catch (Throwable ignored) {}
                        receiverRegistered = true;
                        justRegistered = true;
                    } catch (Throwable t) {
                        Log.w(TAG, "Failed to register prefs receiver: " + t);
                    }
                }
            }
            if (justRegistered) {
                final Context appCtx = context.getApplicationContext() != null
                        ? context.getApplicationContext() : context;
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    // Load from XSharedPreferences immediately if available, then query PrefsProvider off main thread.
                    reloadFromXSharedPrefs();
                    getBgHandler().post(new Runnable() {
                        @Override
                        public void run() {
                            if (reloadFromProviderWithDiff(appCtx)) {
                                notifyListeners();
                            }
                        }
                    });
                } else {
                    reload(appCtx);
                }
            }
        } else if (!providerLoadedOnce) {
            long now = SystemClock.uptimeMillis();
            if (now - lastReloadTime > 4000L) {
                lastReloadTime = now;
                final Context appCtx = context.getApplicationContext() != null
                        ? context.getApplicationContext() : context;
                getBgHandler().post(new Runnable() {
                    @Override
                    public void run() {
                        if (reloadFromProviderWithDiff(appCtx)) {
                            notifyListeners();
                        }
                    }
                });
            }
        }
    }

    public static void putCachedBoolean(String key, boolean value) {
        if (key == null) return;
        synchronized (CACHE_LOCK) {
            Map<String, Object> next = new HashMap<>(cache);
            next.put(key, Boolean.valueOf(value));
            cache = Collections.unmodifiableMap(next);
        }
    }

    public static void reloadIfStale(Context context, long maxAgeMs) {
        long now = SystemClock.uptimeMillis();
        if (now - lastReloadTime > maxAgeMs) {
            reload(context);
        }
    }

    public static void reload(Context context) {
        lastReloadTime = SystemClock.uptimeMillis();
        boolean loaded = false;
        if (context != null) {
            loaded = reloadFromProvider(context);
        }
        if (!loaded) {
            reloadFromXSharedPrefs();
        }
    }

    private static boolean replaceCacheWithDefaultsAnd(Map<String, Object> overrides) {
        synchronized (CACHE_LOCK) {
            Map<String, Object> next = new HashMap<>(DEFAULTS);
            if (overrides != null) {
                for (Map.Entry<String, Object> e : overrides.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        next.put(e.getKey(), e.getValue());
                    }
                }
            }
            if (cache.equals(next)) {
                return false;
            }
            cache = Collections.unmodifiableMap(next);
            return true;
        }
    }

    private static boolean reloadFromProvider(Context context) {
        return reloadFromProviderInternal(context, new boolean[1]);
    }

    private static boolean reloadFromProviderWithDiff(Context context) {
        boolean[] changed = new boolean[1];
        reloadFromProviderInternal(context, changed);
        return changed[0];
    }

    private static boolean reloadFromProviderInternal(Context context, boolean[] outChanged) {
        if (context == null) return false;
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(PREFS_URI, null, null, null, null);
            if (cursor != null) {
                Map<String, Object> loaded = new HashMap<>();
                while (cursor.moveToNext()) {
                    String key = cursor.getString(0);
                    String type = cursor.getString(1);
                    String val = cursor.getString(2);
                    if (key == null || type == null || val == null) continue;
                    switch (type) {
                        case "boolean":
                            loaded.put(key, Boolean.parseBoolean(val));
                            break;
                        case "int":
                            loaded.put(key, Integer.parseInt(val));
                            break;
                        case "float":
                            loaded.put(key, Float.parseFloat(val));
                            break;
                        default:
                            loaded.put(key, val);
                            break;
                    }
                }
                outChanged[0] = replaceCacheWithDefaultsAnd(loaded);
                providerLoadedOnce = true;
                lastReloadTime = SystemClock.uptimeMillis();
                return true;
            }
        } catch (Throwable ignored) {
        } finally {
            if (cursor != null) {
                try { cursor.close(); } catch (Throwable ignored) {}
            }
        }
        return false;
    }

    private static void reloadFromXSharedPrefs() {
        synchronized (XPREFS_LOCK) {
            try {
                boolean readable = false;
                boolean shouldApply = false;
                if (xPrefs == null) {
                    xPrefs = new XSharedPreferences(MODULE_PACKAGE, PREFS_NAME);
                    readable = xPrefs.makeWorldReadable();
                    shouldApply = true;
                } else {
                    if (xPrefs.hasFileChanged()) {
                        xPrefs.reload();
                        shouldApply = true;
                    } else if (!xPrefsLoadedOnce) {
                        shouldApply = true;
                    }
                    readable = true;
                }
                if (!shouldApply) {
                    return;
                }
                try {
                    File file = xPrefs.getFile();
                    if (file != null) {
                        readable = file.canRead();
                    }
                } catch (Throwable ignored) {}
                Map<String, ?> all = xPrefs.getAll();
                boolean hasEntries = all != null && !all.isEmpty();
                // Never clobber valid provider-loaded settings with an unreadable/empty XSharedPreferences map.
                if (hasEntries || (readable && !providerLoadedOnce)) {
                    Map<String, Object> loaded = new HashMap<>();
                    if (all != null) {
                        for (Map.Entry<String, ?> entry : all.entrySet()) {
                            if (entry.getKey() != null && entry.getValue() != null) {
                                loaded.put(entry.getKey(), entry.getValue());
                            }
                        }
                    }
                    replaceCacheWithDefaultsAnd(loaded);
                    xPrefsLoadedOnce = true;
                }
            } catch (Throwable ignored) {}
        }
    }

    private static boolean applyBundleToCache(Bundle bundle) {
        if (bundle == null) return false;
        lastReloadTime = SystemClock.uptimeMillis();
        // Ensure only safe primitive/String keys are unpacked.
        try {
            bundle.setClassLoader(ModConfig.class.getClassLoader());
        } catch (Throwable ignored) {}
        if (bundle.getBoolean(EXTRA_RESET, false)) {
            Map<String, Object> overrides = new HashMap<>();
            for (String key : bundle.keySet()) {
                if (EXTRA_RESET.equals(key)) continue;
                Object v = bundle.get(key);
                if (v instanceof Boolean || v instanceof Integer || v instanceof Float || v instanceof String) {
                    overrides.put(key, v);
                }
            }
            return replaceCacheWithDefaultsAnd(overrides);
        }
        synchronized (CACHE_LOCK) {
            Map<String, Object> next = new HashMap<>(cache);
            boolean changed = false;
            for (String key : bundle.keySet()) {
                Object v = bundle.get(key);
                if ((v instanceof Boolean || v instanceof Integer || v instanceof Float || v instanceof String)
                        && !v.equals(next.get(key))) {
                    next.put(key, v);
                    changed = true;
                }
            }
            if (changed) {
                cache = Collections.unmodifiableMap(next);
            }
            return changed;
        }
    }

    public static void resetToDefaults(Context context, SharedPreferences prefs) {
        if (context == null || prefs == null) return;
        try {
            prefs.edit().clear().commit();
            replaceCacheWithDefaultsAnd(null);
            try {
                context.getContentResolver().notifyChange(PREFS_URI, null);
            } catch (Throwable ignored) {}
            Intent intent = new Intent(ACTION_PREFS_CHANGED);
            intent.putExtra(EXTRA_RESET, true);
            intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            context.sendBroadcast(intent);
        } catch (Throwable t) {
            Log.w(TAG, "resetToDefaults error: " + t);
        }
    }

    public static void broadcastChanges(Context context, SharedPreferences prefs) {
        if (context == null || prefs == null) return;
        try {
            Intent intent = new Intent(ACTION_PREFS_CHANGED);
            Bundle extras = new Bundle();
            // Always send full snapshot with EXTRA_RESET=true so keys removed via Reset
            // buttons cleanly revert to DEFAULTS in every hooked process's CACHE.
            extras.putBoolean(EXTRA_RESET, true);
            Map<String, Object> snapshot = new HashMap<>();
            Map<String, ?> all = prefs.getAll();
            if (all != null) {
                for (Map.Entry<String, ?> e : all.entrySet()) {
                    String k = e.getKey();
                    Object v = e.getValue();
                    if (k == null || v == null) continue;
                    if (v instanceof Boolean) {
                        extras.putBoolean(k, (Boolean) v);
                        snapshot.put(k, v);
                    } else if (v instanceof Integer) {
                        extras.putInt(k, (Integer) v);
                        snapshot.put(k, v);
                    } else if (v instanceof Float) {
                        extras.putFloat(k, (Float) v);
                        snapshot.put(k, v);
                    } else if (v instanceof String) {
                        extras.putString(k, (String) v);
                        snapshot.put(k, v);
                    }
                }
            }
            replaceCacheWithDefaultsAnd(snapshot);
            try {
                context.getContentResolver().notifyChange(PREFS_URI, null);
            } catch (Throwable ignored) {}
            intent.putExtras(extras);
            intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            context.sendBroadcast(intent);
        } catch (Throwable t) {
            Log.w(TAG, "broadcastChanges error: " + t);
        }
    }

    /** Exports persisted DeX+ preferences as a formatted JSON object string. */
    public static String exportToJson(SharedPreferences prefs) {
        JSONObject root = new JSONObject();
        try {
            root.put("_dexplus_schema", 1);
            JSONObject entries = new JSONObject();
            Map<String, ?> all = prefs != null ? prefs.getAll() : null;
            if (all != null) {
                for (Map.Entry<String, ?> e : all.entrySet()) {
                    String k = e.getKey();
                    Object v = e.getValue();
                    if (k == null || v == null || !DEFAULTS.containsKey(k)) continue;
                    if (v instanceof Boolean || v instanceof Integer || v instanceof Float || v instanceof String) {
                        entries.put(k, v);
                    }
                }
            }
            root.put("prefs", entries);
            return root.toString(2);
        } catch (Throwable t) {
            return "{}";
        }
    }

    /** Imports DeX+ preferences from a JSON string exported by exportToJson(). Returns number of keys applied, or -1 on parse failure. */
    public static int importFromJson(Context context, SharedPreferences prefs, String rawJson) {
        if (context == null || prefs == null || rawJson == null) return -1;
        try {
            JSONObject root = new JSONObject(rawJson.trim());
            JSONObject entries = root.has("prefs") ? root.optJSONObject("prefs") : root;
            if (entries == null) return -1;
            SharedPreferences.Editor editor = prefs.edit().clear();
            int count = 0;
            Iterator<String> keys = entries.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                Object defVal = DEFAULTS.get(k);
                if (defVal == null || entries.isNull(k)) continue;
                if (defVal instanceof Boolean) {
                    editor.putBoolean(k, entries.optBoolean(k, ((Boolean) defVal).booleanValue()));
                    count++;
                } else if (defVal instanceof Integer) {
                    editor.putInt(k, entries.optInt(k, ((Integer) defVal).intValue()));
                    count++;
                } else if (defVal instanceof Float) {
                    editor.putFloat(k, (float) entries.optDouble(k, ((Float) defVal).floatValue()));
                    count++;
                } else if (defVal instanceof String) {
                    String s = entries.optString(k, (String) defVal);
                    if (KEY_DESKTOP_FOLDER_PATH.equals(k) || KEY_EXTERNAL_DESKTOP_FOLDER_PATH.equals(k)) {
                        s = normalizeDesktopFolderPath(s);
                    }
                    editor.putString(k, s);
                    count++;
                }
            }
            editor.commit();
            broadcastChanges(context, prefs);
            return count;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static void notifyListeners() {
        for (Runnable r : LISTENERS) {
            try {
                r.run();
            } catch (Throwable ignored) {}
        }
    }

    public static boolean getBoolean(Context context, String key, boolean defVal) {
        if (context != null) ensureInitialized(context);
        Object val = cache.get(key);
        if (val instanceof Boolean) return (Boolean) val;
        if (val instanceof String) return Boolean.parseBoolean((String) val);
        return defVal;
    }

    public static int getInt(Context context, String key, int defVal) {
        if (context != null) ensureInitialized(context);
        Object val = cache.get(key);
        if (val instanceof Number) return ((Number) val).intValue();
        if (val instanceof String) {
            try { return Integer.parseInt((String) val); } catch (Throwable ignored) {}
        }
        return defVal;
    }

    public static String getString(Context context, String key, String defVal) {
        if (context != null) ensureInitialized(context);
        Object val = cache.get(key);
        if (val != null) {
            String s = String.valueOf(val);
            if (!s.isEmpty()) return s;
        }
        return defVal;
    }

    public static boolean isModuleEnabled(Context context) {
        return getBoolean(context, KEY_MODULE_ENABLED, true);
    }

    public static boolean isAdvancedPowerMenuEnabled(Context context) {
        return getBoolean(context, KEY_ADVANCED_POWER_MENU, false);
    }

    public static boolean isPowerMenuActionEnabled(Context context, String actionId) {
        if (actionId == null || actionId.isEmpty()) return false;
        String raw = getString(context, KEY_POWER_MENU_ACTIONS, DEFAULT_POWER_MENU_ACTIONS);
        if (raw == null || raw.isEmpty()) return false;
        String[] parts = raw.split(",");
        for (String p : parts) {
            if (actionId.equals(p.trim())) {
                return true;
            }
        }
        return false;
    }

    /** Single modular item entry on the customizable DeX taskbar. */
    public static final class TaskbarItemSpec {
        public final String id;
        public String zone;
        public boolean visible;

        public TaskbarItemSpec(String id, String zone, boolean visible) {
            this.id = id;
            this.zone = sanitizeTaskbarZone(zone, id);
            this.visible = TB_ITEM_APPS.equals(id) || visible;
        }
    }

    public static String sanitizeTaskbarZone(String rawZone, String itemId) {
        if (TB_ITEM_APPS.equals(itemId)) {
            return TB_ZONE_MAIN;
        }
        if (TB_ZONE_LEFT.equals(rawZone)
                || TB_ZONE_MAIN.equals(rawZone)
                || TB_ZONE_RIGHT.equals(rawZone)
                || TB_ZONE_FAR_RIGHT.equals(rawZone)) {
            return rawZone;
        }
        if (TB_ITEM_BACK.equals(itemId) || TB_ITEM_HOME.equals(itemId) || TB_ITEM_RECENTS.equals(itemId)) {
            return TB_ZONE_LEFT;
        }
        return TB_ZONE_MAIN;
    }

    public static boolean isKnownTaskbarItem(String id) {
        return TB_ITEM_BACK.equals(id)
                || TB_ITEM_HOME.equals(id)
                || TB_ITEM_RECENTS.equals(id)
                || TB_ITEM_FINDER.equals(id)
                || TB_ITEM_ALL_APPS.equals(id)
                || TB_ITEM_APPS.equals(id);
    }

    public static String taskbarItemLabel(String id) {
        if (TB_ITEM_BACK.equals(id)) return "Back Button";
        if (TB_ITEM_HOME.equals(id)) return "Home / Show Desktop";
        if (TB_ITEM_RECENTS.equals(id)) return "Recents Button";
        if (TB_ITEM_FINDER.equals(id)) return "Finder (Search)";
        if (TB_ITEM_ALL_APPS.equals(id)) return "App Drawer";
        if (TB_ITEM_APPS.equals(id)) return "Pinned & Running Apps";
        return id != null ? id : "";
    }

    public static String taskbarZoneLabel(String zone) {
        if (TB_ZONE_LEFT.equals(zone)) return "Left Edge";
        if (TB_ZONE_MAIN.equals(zone)) return "Main Bar";
        if (TB_ZONE_RIGHT.equals(zone)) return "Right (Before Status)";
        if (TB_ZONE_FAR_RIGHT.equals(zone)) return "Far Right (After Status)";
        return "Main Bar";
    }

    /** Parses the stored JSON taskbar layout spec, ensuring every known item appears once. */
    public static List<TaskbarItemSpec> parseTaskbarLayout(String raw, boolean legacyShowFinder) {
        boolean isDefault = (raw == null || raw.trim().isEmpty());
        String source = isDefault ? DEFAULT_TASKBAR_LAYOUT_SPEC : raw.trim();
        List<TaskbarItemSpec> out = new ArrayList<TaskbarItemSpec>();
        Set<String> seen = new HashSet<String>();
        try {
            JSONArray arr = new JSONArray(source);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String id = obj.optString("id", "");
                if (!isKnownTaskbarItem(id) || !seen.add(id)) continue;
                String zone = obj.optString("zone", TB_ZONE_MAIN);
                boolean visible = obj.optBoolean("visible", true);
                if (isDefault && TB_ITEM_FINDER.equals(id) && !legacyShowFinder) {
                    visible = false;
                }
                out.add(new TaskbarItemSpec(id, zone, visible));
            }
        } catch (Throwable ignored) {}

        // Ensure all 6 items are always present in deterministic fallback order.
        String[][] fallback = new String[][]{
                {TB_ITEM_ALL_APPS, TB_ZONE_MAIN, "1"},
                {TB_ITEM_FINDER, TB_ZONE_MAIN, "1"},
                {TB_ITEM_RECENTS, TB_ZONE_MAIN, "1"},
                {TB_ITEM_APPS, TB_ZONE_MAIN, "1"},
                {TB_ITEM_BACK, TB_ZONE_MAIN, "0"},
                {TB_ITEM_HOME, TB_ZONE_FAR_RIGHT, "1"}
        };
        for (int i = 0; i < fallback.length; i++) {
            String id = fallback[i][0];
            if (seen.add(id)) {
                boolean vis = "1".equals(fallback[i][2]) && (!TB_ITEM_FINDER.equals(id) || legacyShowFinder);
                out.add(new TaskbarItemSpec(id, fallback[i][1], vis));
            }
        }
        return out;
    }

    /** Serializes a modular taskbar layout list into JSON for ModConfig storage. */
    public static String serializeTaskbarLayout(List<TaskbarItemSpec> items) {
        JSONArray arr = new JSONArray();
        Set<String> seen = new HashSet<String>();
        if (items != null) {
            for (int i = 0; i < items.size(); i++) {
                TaskbarItemSpec item = items.get(i);
                if (item == null || !isKnownTaskbarItem(item.id) || !seen.add(item.id)) continue;
                try {
                    JSONObject obj = new JSONObject();
                    obj.put("id", item.id);
                    obj.put("zone", sanitizeTaskbarZone(item.zone, item.id));
                    obj.put("visible", TB_ITEM_APPS.equals(item.id) || item.visible);
                    arr.put(obj);
                } catch (Throwable ignored) {}
            }
        }
        return arr.toString();
    }

    /** Custom file template entry shown inside the Desktop "New" submenu. */
    public static final class NewFileType {
        public final String ext;
        public final String label;

        public NewFileType(String ext, String label) {
            this.ext = ext;
            this.label = label;
        }

        public String displayTitle() {
            String suffix = "(." + ext + ")";
            if (label.toLowerCase(Locale.ROOT).contains(suffix.toLowerCase(Locale.ROOT))) {
                return label;
            }
            return label + " " + suffix;
        }

        public String defaultFileName() {
            String cleanLabel = label.trim();
            String extSuffix = "." + ext;
            if (cleanLabel.toLowerCase(Locale.ROOT).endsWith(extSuffix.toLowerCase(Locale.ROOT))) {
                cleanLabel = cleanLabel.substring(0, cleanLabel.length() - extSuffix.length()).trim();
            }
            if (cleanLabel.isEmpty()) {
                cleanLabel = ext.toUpperCase(Locale.ROOT) + " File";
            }
            String stem = cleanLabel.toLowerCase(Locale.ROOT).startsWith("new ")
                    ? cleanLabel
                    : "New " + cleanLabel;
            return stem + extSuffix;
        }
    }

    /** Strips leading/trailing dots, path separators, FAT-illegal chars, and control characters from a file extension. */
    public static String sanitizeExtension(String rawExt) {
        if (rawExt == null) return "";
        String cleaned = rawExt.trim().replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "");
        while (cleaned.startsWith(".")) {
            cleaned = cleaned.substring(1).trim();
        }
        while (cleaned.endsWith(".")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        return cleaned;
    }

    /** Sanitizes a file type label, falling back to an uppercased extension label when blank. */
    public static String sanitizeFileTypeLabel(String rawLabel, String cleanExt) {
        String label = rawLabel != null
                ? rawLabel.trim().replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", " ").replaceAll("\\s+", " ").trim()
                : "";
        if (label.isEmpty() && cleanExt != null && !cleanExt.isEmpty()) {
            return cleanExt.toUpperCase(Locale.ROOT) + " File";
        }
        return label;
    }

    /** Parses the stored JSON list of custom "New" menu file types. */
    public static List<NewFileType> parseNewFileTypes(String raw) {
        String source = (raw == null || raw.trim().isEmpty()) ? DEFAULT_DESKTOP_NEW_FILE_TYPES : raw.trim();
        List<NewFileType> out = new ArrayList<NewFileType>();
        Set<String> seenExts = new HashSet<String>();
        try {
            JSONArray arr = new JSONArray(source);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String ext = sanitizeExtension(obj.optString("ext", ""));
                if (ext.isEmpty()) continue;
                String key = ext.toLowerCase(Locale.ROOT);
                if (!seenExts.add(key)) continue;
                String label = sanitizeFileTypeLabel(obj.optString("label", ""), ext);
                out.add(new NewFileType(ext, label));
            }
            return out;
        } catch (Throwable ignored) {
            if (!DEFAULT_DESKTOP_NEW_FILE_TYPES.equals(source)) {
                return parseNewFileTypes(DEFAULT_DESKTOP_NEW_FILE_TYPES);
            }
            return out;
        }
    }

    /** Serializes custom "New" menu file types to JSON for ModConfig storage. */
    public static String serializeNewFileTypes(List<NewFileType> types) {
        JSONArray arr = new JSONArray();
        if (types != null) {
            Set<String> seenExts = new HashSet<String>();
            for (int i = 0; i < types.size(); i++) {
                NewFileType t = types.get(i);
                if (t == null) continue;
                String ext = sanitizeExtension(t.ext);
                if (ext.isEmpty()) continue;
                if (!seenExts.add(ext.toLowerCase(Locale.ROOT))) continue;
                String label = sanitizeFileTypeLabel(t.label, ext);
                try {
                    JSONObject obj = new JSONObject();
                    obj.put("ext", ext);
                    obj.put("label", label);
                    arr.put(obj);
                } catch (Throwable ignored) {}
            }
        }
        return arr.toString();
    }

    /** Returns the active custom file types configured for the Desktop "New" submenu. */
    public static List<NewFileType> getNewFileTypes(Context context) {
        return getNewFileTypes(context, false);
    }

    /** Returns the active custom file types configured for the Internal or External Desktop "New" submenu. */
    public static List<NewFileType> getNewFileTypes(Context context, boolean external) {
        String key = external ? KEY_EXTERNAL_DESKTOP_NEW_FILE_TYPES : KEY_DESKTOP_NEW_FILE_TYPES;
        return parseNewFileTypes(getString(context, key, DEFAULT_DESKTOP_NEW_FILE_TYPES));
    }

    /** Normalizes a desktop folder path for reliable equality checks between Internal and External Desktop. */
    public static String normalizeDesktopFolderPath(String path) {
        String fallback = getDefaultDesktopFolderPath();
        String p = (path == null || path.trim().isEmpty()) ? fallback : path.trim();
        try {
            p = new File(p).getCanonicalPath();
        } catch (Throwable ignored) {
            while (p.length() > 1 && p.endsWith("/")) {
                p = p.substring(0, p.length() - 1);
            }
        }
        return p;
    }

    /** Validates that a user-chosen desktop folder path is a safe subfolder of shared storage. */
    public static String validateDesktopFolderPath(String rawPath) {
        if (rawPath == null || rawPath.trim().isEmpty()) {
            return "Folder path cannot be empty";
        }
        String trimmed = rawPath.trim();
        if (trimmed.contains("\0") || trimmed.contains("..")) {
            return "Path must not contain '..' or control characters";
        }
        String norm = normalizeDesktopFolderPath(trimmed);
        if ("/".equals(norm)
                || norm.startsWith("/system")
                || norm.startsWith("/data")
                || norm.startsWith("/vendor")
                || norm.startsWith("/proc")
                || norm.startsWith("/sys")) {
            return "System directories cannot be used as the Desktop folder";
        }
        String extRoot = "/storage/emulated/0";
        try {
            File ext = Environment.getExternalStorageDirectory();
            if (ext != null) {
                extRoot = ext.getCanonicalPath();
            }
        } catch (Throwable ignored) {}
        if (norm.equals(extRoot) || "/sdcard".equals(norm) || "/storage".equals(norm) || "/storage/emulated".equals(norm)) {
            return "Choose a dedicated subfolder (e.g. " + extRoot + "/Desktop), not the storage root";
        }
        File target = new File(norm);
        if (target.exists() && !target.isDirectory()) {
            return "Path points to an existing file, not a folder";
        }
        return null;
    }

    public static final class SharedDesktopGrid {
        public final boolean externalControlsGrid;
        public final int columns, rows, iconScale;

        private SharedDesktopGrid(boolean external, int columns, int rows, int scale) {
            this.externalControlsGrid = external;
            this.columns = columns;
            this.rows = rows;
            this.iconScale = scale;
        }
    }

    private static int gridScale(Map<String, ?> prefs, String key) {
        Object value = prefs.get(key);
        return value instanceof Number ? ((Number) value).intValue() : 100;
    }

    // Settings and One UI Home must agree on both the grid and which slider controls it.
    // Use real display dimensions even when the settings activity is in a small window.
    public static SharedDesktopGrid sharedDesktopGrid(Context context, SharedPreferences local) {
        Map<String, ?> prefs = local != null ? local.getAll() : cache;
        if (!Boolean.TRUE.equals(prefs.get(KEY_EXTERNAL_DESKTOP_ENABLED))
                || !Boolean.TRUE.equals(prefs.get(KEY_DESKTOP_FILE_BASED))
                || !Boolean.TRUE.equals(prefs.get(KEY_EXTERNAL_DESKTOP_FILE_BASED))) return null;
        String internal = normalizeDesktopFolderPath((String) prefs.get(KEY_DESKTOP_FOLDER_PATH));
        String external = normalizeDesktopFolderPath((String) prefs.get(KEY_EXTERNAL_DESKTOP_FOLDER_PATH));
        if (!internal.equals(external)) return null;

        DisplayManager dm = context.getSystemService(DisplayManager.class);
        if (dm == null) return null;
        SharedDesktopGrid leader = null;
        boolean hasInternal = false, hasExternal = false;
        for (Display display : dm.getDisplays()) {
            if (!display.isValid()) continue;
            boolean ext = display.getDisplayId() != Display.DEFAULT_DISPLAY;
            if (ext && (display.getFlags() & Display.FLAG_PRIVATE) != 0) continue;
            DisplayMetrics metrics = new DisplayMetrics();
            display.getRealMetrics(metrics);
            if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0 || metrics.density <= 0) continue;
            if (ext) hasExternal = true;
            else hasInternal = true;

            int scale = gridScale(prefs, ext ? KEY_EXTERNAL_DESKTOP_ICON_SCALE : KEY_DESKTOP_ICON_SCALE);
            int cols = computeDesktopNaturalCols(metrics.widthPixels, metrics.density, scale);
            // Prefer the built-in display for ties, regardless of display enumeration order.
            if (leader != null && (leader.columns > cols || (leader.columns == cols && ext))) continue;
            float d = metrics.density;
            int cell = Math.max(1, (metrics.widthPixels - 2 * Math.round(14f * d)) / cols);
            int heightScale = gridScale(prefs, ext ? KEY_EXTERNAL_TASKBAR_HEIGHT_SCALE : KEY_TASKBAR_HEIGHT_SCALE);
            int taskbar = Math.round(Math.round(56f * d) * heightScale / 100f);
            int usable = metrics.heightPixels - Math.round(14f * d) - Math.round(10f * d) - taskbar;
            leader = new SharedDesktopGrid(ext, cols, Math.max(2, usable / cell), scale);
        }
        return hasInternal && hasExternal ? leader : null;
    }

    /** Computes the natural horizontal column count for a desktop display given its width, density, and icon scale percent. */
    public static int computeDesktopNaturalCols(int totalW, float density, int scalePercent) {
        float d = density > 0f ? density : 1.0f;
        int padLeft = Math.round(14f * d);
        int padRight = Math.round(14f * d);
        int availW = Math.max(Math.round(200f * d), totalW - padLeft - padRight);
        int clampedScale = Math.max(50, Math.min(150, scalePercent));
        float scaleFactor = clampedScale / 100.0f;
        int targetCellSize = Math.max(Math.round(36f * d), Math.round(94f * d * scaleFactor));
        return Math.max(2, availW / Math.max(1, targetCellSize));
    }

    /** Settings cannot use root. The hooked host process exits itself when asked. */
    public static void registerRestartReceiver(Context context, final String host) {
        if (context == null || host == null || restartRegistered) {
            return;
        }
        synchronized (ModConfig.class) {
            if (restartRegistered) return;
            try {
                final Context app = context.getApplicationContext() != null
                        ? context.getApplicationContext() : context;
                IntentFilter filter = new IntentFilter(ACTION_RESTART_HOST);
                BroadcastReceiver receiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context ctx, Intent intent) {
                        try {
                            if (intent == null || !host.equals(intent.getStringExtra(EXTRA_RESTART_TARGET))) {
                                return;
                            }
                            Process.killProcess(Process.myPid());
                        } catch (Throwable ignored) {}
                    }
                };
                Handler h = new Handler(Looper.getMainLooper());
                if (Build.VERSION.SDK_INT >= 33) {
                    app.registerReceiver(receiver, filter, PERMISSION_RESTART_HOST,
                            h, FLAG_RECEIVER_EXPORTED);
                } else {
                    app.registerReceiver(receiver, filter, PERMISSION_RESTART_HOST, h);
                }
                restartRegistered = true;
            } catch (Throwable error) {
                Log.w(TAG, "restart receiver: " + error);
            }
        }
    }
}
