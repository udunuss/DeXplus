package com.udunus.dexplus.hooks;

import android.content.BroadcastReceiver;
import android.content.ClipDescription;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.hardware.input.InputManager;
import android.os.Binder;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.Display;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.udunus.dexplus.util.ModConfig;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Customizes SystemUI freeform/DeX window decorations and status bar behavior:
 *  - Collapses status bar height & desktop/IME top inset in Internal DeX
 *  - Remaps top-edge window drag indicator from Exit DeX / Fullscreen to Maximize Window
 *  - Keeps maximize click inside DeX and makes long-press Maximize toggle Fullscreen/Immersive
 *  - Hides redundant Enter Fullscreen button in freeform/maximized mode while keeping Restore in fullscreen
 *  - Hides caption app chevron while keeping the app icon menu clickable
 *  - Adds Pin (Always on Top) button using SurfaceControl.Transaction.setLayer(1000000+) instead of
 *    WindowContainerTransaction.setAlwaysOnTop (which caused DeX to minimize other windows!)
 *  - Customizes DexFreeformPopupButtonPolicy App Menu: replaces "Remove from workspace" with "App info",
 *    adds a live "Transparency" slider, and optional "Center" / "Keep Awake" tools.
 */
public final class SystemUIWindowDecorHook {
    private static final String TAG = ModConfig.TAG;
    private static final String INSET_KEY = "externaldex_status_inset";
    private static final String EFFECTS_KEY = ModConfig.EFFECTS_KEY;
    private static volatile boolean installed;

    private static final int IDX_MAXIMIZE_BUTTON = 0;
    private static final int IDX_TOGGLE_FREEFORM = 1;
    private static final int IDX_TOGGLE_IMMERSIVE = 2;
    private static final int IDX_FULLSCREEN_BUTTON = 3;
    private static final int IDX_EXPAND_MENU_BUTTON = 4;
    private static final int IDX_REMOVE_FROM_WORKSPACE = 5;
    private static final int IDX_MINIMIZE_WINDOW = 6;
    private static final int IDX_APP_ICON = 7;
    private static final int IDX_OPEN_MENU_BUTTON = 8;
    private static final int IDX_CLOSE_WINDOW = 9;
    private static final int IDX_SNAP_LEFT = 10;
    private static final int IDX_SNAP_RIGHT = 11;

    private static final String[] SYSUI_ID_NAMES = {
            "maximize_window",
            "toggle_freeform_window",
            "toggle_immersive_window",
            "fullscreen_button",
            "expand_menu_button",
            "remove_from_workspace",
            "minimize_window",
            "application_icon",
            "open_menu_button",
            "close_window", "snap_left", "snap_right"
    };
    private static final int[] SYSUI_ID_FALLBACKS = {
            0x7e0a075d, 0x7e0a0e72, 0x7e0a0e73, 0x7e0a0505, 0x7e0a0491,
            0x7e0a0a8e, 0x7e0a07bb, 0x7e0a0131, 0x7e0a093e, 0x7e0a02e9, 0x7e0a0cb4, 0x7e0a0cb5
    };
    private static volatile int[] cachedSysUiIds;
    private static final String PIN_TAG = "internaldex.pin";
    private static final String BACK_TAG = "internaldex.back";
    private static final String SLIDER_TAG = "internaldex.opacity";
    private static final String SLIDER_LABEL_TAG = "internaldex.opacity_label";
    private static final String SLIDER_BAR_TAG = "internaldex.opacity_bar";
    private static final String TOOLS_TAG = "internaldex.tools";
    private static final String CENTER_BTN_TAG = "internaldex.center_btn";
    private static final String KEEP_AWAKE_BTN_TAG = "internaldex.keep_awake_btn";
    private static final String KEEP_AWAKE_DOT_TAG = "internaldex.keep_awake_dot";
    private static final float MIN_WINDOW_ALPHA = 0.2f;
    private static final long KEEP_AWAKE_WAKELOCK_TIMEOUT_MS = 4L * 3600_000L;

    private static final Map<View, Boolean> HIDDEN_MAXIMIZE =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());
    private static final Map<View, Boolean> HIDDEN_FULLSCREEN =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());
    private static final Map<View, Boolean> HIDDEN_CHEVRON =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());
    private static final Set<Integer> PINNED_IDS = ConcurrentHashMap.newKeySet();
    private static final Set<Integer> KEEP_AWAKE_IDS = ConcurrentHashMap.newKeySet();
    private static final Object WAKE_LOCK_GUARD = new Object();
    private static PowerManager.WakeLock keepAwakeWakeLock;
    private static volatile boolean screenOffReceiverRegistered;
    static final ConcurrentHashMap<Integer, TaskChrome> TASK_CHROME =
            new ConcurrentHashMap<Integer, TaskChrome>();
    private static final ConcurrentHashMap<Object, TaskChrome> SURFACE_TO_TASK =
            new ConcurrentHashMap<Object, TaskChrome>();
    private static final ConcurrentHashMap<Integer, Float> WINDOW_ALPHA =
            new ConcurrentHashMap<Integer, Float>();
    private static final ConcurrentHashMap<Integer, Integer> PINNED_TASK_LAYERS =
            new ConcurrentHashMap<Integer, Integer>();

    private static final Set<Integer> ALPHA_MANUAL = ConcurrentHashMap.newKeySet();
    private static final Set<Integer> CLEARED_ALWAYS_ON_TOP = ConcurrentHashMap.newKeySet();
    private static final Map<View, WeakReference<Object>> PIN_DECORS =
            Collections.synchronizedMap(new WeakHashMap<View, WeakReference<Object>>());
    private static final Map<View, WeakReference<Object>> BACK_DECORS =
            Collections.synchronizedMap(new WeakHashMap<View, WeakReference<Object>>());
    private static final Map<View, Boolean> MENU_SHRUNK =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());
    private static final Map<View, OriginalAppInfoButton> ORIGINAL_APP_INFO =
            Collections.synchronizedMap(new WeakHashMap<View, OriginalAppInfoButton>());

    private static final ThreadLocal<Boolean> PIN_STAMPING = new ThreadLocal<Boolean>();
    private static final ThreadLocal<int[]> DROP_STATUS_INSET_DEPTH = new ThreadLocal<int[]>() {
        @Override
        protected int[] initialValue() {
            return new int[1];
        }
    };
    private static final ThreadLocal<long[]> DROP_STATUS_INSET_STACK = new ThreadLocal<long[]>() {
        @Override
        protected long[] initialValue() {
            return new long[2];
        }
    };
    private static final ThreadLocal<Boolean> SKIP_PIN_STAMP_THREAD = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            String n = Thread.currentThread().getName();
            boolean skip = "RenderThread".equals(n) || n.startsWith("hwui");
            return Boolean.valueOf(skip);
        }
    };
    private static final class PinnedSnapshot {
        final Object[] surfaces;
        final int[] layers;
        PinnedSnapshot(Object[] surfaces, int[] layers) {
            this.surfaces = surfaces;
            this.layers = layers;
        }
    }
    private static volatile PinnedSnapshot pinnedSnapshot =
            new PinnedSnapshot(new Object[0], new int[0]);
    private static volatile boolean hasPinnedTasks;
    private static volatile boolean hasWindowAlphas;
    private static final Integer[] PIN_LEVELS = new Integer[16];
    static {
        for (int i = 0; i < PIN_LEVELS.length; i++) {
            PIN_LEVELS[i] = Integer.valueOf(1000000 + i);
        }
    }

    private static final Field MISSING_FIELD;
    private static final Method MISSING_METHOD;
    static {
        Field mf = null;
        Method mm = null;
        try {
            mf = SystemUIWindowDecorHook.class.getDeclaredField("PINNED_IDS");
            mm = SystemUIWindowDecorHook.class.getDeclaredMethod("taskId", Object.class);
        } catch (Throwable ignored) {}
        MISSING_FIELD = mf;
        MISSING_METHOD = mm;
    }
    private static final ConcurrentHashMap<Class<?>, ConcurrentHashMap<String, Field>> FIELD_CACHE =
            new ConcurrentHashMap<Class<?>, ConcurrentHashMap<String, Field>>();
    private static final ConcurrentHashMap<Class<?>, Method> SEM_HOVER_METHOD_CACHE =
            new ConcurrentHashMap<Class<?>, Method>();
    private static final ConcurrentHashMap<Class<?>, Method> DECOR_MAXIMIZED_METHOD_CACHE =
            new ConcurrentHashMap<Class<?>, Method>();

    private static volatile boolean pinOrderPosted;
    private static final AtomicInteger NEXT_FRONT_RANK = new AtomicInteger();
    private static volatile Class<?> runningTaskInfoClass;
    private static volatile Class<?> transactionClass;
    private static volatile Constructor<?> transactionCtor;
    private static volatile Method applyMethod;
    private static volatile Method relativeLayerMethod;
    private static volatile Method layerMethod;
    private static volatile Method alphaMethod;
    private static volatile Method cornerRadiusMethod;
    private static volatile Method surfaceIsValidMethod;
    private static volatile Method desktopUtilsIsMaximizedMethod;
    private static volatile Method taskWindowingModeMethod;
    private static volatile Method wcBoundsMethod;
    private static volatile Method dcGetDisplayLayoutMethod;
    private static volatile Method layoutStableDesktopBoundsMethod;
    private static volatile Method layoutStableInsetsVisibilityMethod;
    private static volatile Method layoutWidthMethod;
    private static volatile Method layoutHeightMethod;
    private static volatile Constructor<?> windowDecorInsetsCtor;
    private static volatile Bitmap infoIcon;
    private static volatile Bitmap pinIcon;
    private static volatile Bitmap unpinIcon;
    private static volatile Bitmap backIcon;
    private static volatile boolean loggedBack;
    private static volatile boolean loggedBackFocus;
    private static volatile boolean collapseStatus;
    private static volatile boolean effectsActive;
    private static volatile boolean effectsWatching;
    private static volatile boolean insetWatching;
    private static final Object INSET_WATCH_GUARD = new Object();
    private static volatile Object statusBarController;
    private static volatile ClassLoader shellLoader;
    private static volatile Field forceHideStatusField;
    private static volatile boolean forcedStatusHide;
    private static volatile Context systemUiContext;

    private static final Map<Integer, Rect> LAST_FREEFORM_BOUNDS = new ConcurrentHashMap<Integer, Rect>();
    private static final Set<Integer> CLIENT_FULLSCREEN_TASKS = ConcurrentHashMap.newKeySet();

    private static volatile boolean loggedDesktopInset;
    private static volatile boolean loggedDesktopFlag;
    private static volatile boolean loggedTypingInset;
    private static volatile boolean loggedTypingTop;
    private static volatile boolean loggedFreeRegion;
    private static volatile boolean loggedIndicator;
    private static volatile boolean loggedIndicatorMiss;
    private static volatile boolean loggedCaption;
    private static volatile boolean loggedDragRestore;
    private static volatile boolean loggedCaptionMiss;
    private static volatile boolean loggedImmersive;
    private static volatile boolean loggedPin;
    private static volatile boolean loggedPinMiss;
    private static volatile boolean loggedPinRaise;
    private static volatile boolean loggedFullscreenGuard;
    private static volatile boolean loggedSystemFullscreenKept;
    private static volatile boolean loggedMaximizeHide;
    private static volatile boolean loggedFullscreenHide;
    private static volatile boolean loggedMenu;
    private static volatile boolean loggedAppInfo;
    private static volatile boolean loggedStatusHold;

    private SystemUIWindowDecorHook() {}

    public static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        if (installed) {
            return;
        }
        // Skip secondary SystemUI processes like :edgelighting or dynamically loaded plugin APKs
        // that do not contain SystemUI's wm.shell classes, so shellLoader is never overwritten.
        if (lpparam.processName != null && lpparam.processName.contains(":")) {
            return;
        }
        try {
            Class.forName("com.android.wm.shell.windowdecor.DesktopModeWindowDecoration", false, lpparam.classLoader);
        } catch (Throwable ignored) {
            return;
        }
        installed = true;
        XposedBridge.log(TAG + ": Hooking SystemUI (com.android.systemui)");
        shellLoader = lpparam.classLoader;
        ModConfig.addChangeListener(new Runnable() {
            @Override
            public void run() {
                Runnable refresh = new Runnable() {
                    @Override
                    public void run() {
                        applyDefaultOpacityToKnown();
                        applyCornerRadiusToKnown();
                        refreshKnownCaptions();
                        syncKeepAwakeWakeLock(systemUiContext);
                    }
                };
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    refresh.run();
                } else {
                    SysUiHelpers.MAIN_HANDLER.post(refresh);
                }
            }
        });
        XposedHelpers.findAndHookMethod("android.app.Application", lpparam.classLoader,
                "attach", Context.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (param.args.length > 0 && param.args[0] instanceof Context) {
                            Context appCtx = (Context) param.args[0];
                            Context stable = appCtx.getApplicationContext();
                            if (systemUiContext == null) {
                                systemUiContext = stable != null ? stable : appCtx;
                            }
                            ModConfig.ensureInitialized(systemUiContext);
                            ModConfig.registerRestartReceiver(systemUiContext, "systemui");
                            watchStatusInset(systemUiContext);
                            registerScreenOffReceiver(systemUiContext);
                        }
                    }
                });
        hookStatusBarInset(lpparam.classLoader);
        hookDesktopStableBounds(lpparam.classLoader);
        hookTypingStatusInset(lpparam.classLoader);
        hookDesktopDrop(lpparam.classLoader);
        DesktopSnap.install(lpparam.classLoader);
        hookDesktopDragOverlaySuppression(lpparam.classLoader);
        hookCaptionButtons(lpparam.classLoader);
        hookWindowPin(lpparam.classLoader);
        hookAppMenu(lpparam.classLoader);
        hookClientFullscreen(lpparam.classLoader);
        hookCornerRadius(lpparam.classLoader);
    }

    /** Applies the corner-radius setting to the window, transitions, and the thin outline around it. */
    private static void hookCornerRadius(ClassLoader loader) {
        try {
            Class<?> decor = Class.forName(
                    "com.android.wm.shell.windowdecor.DesktopModeWindowDecoration", false, loader);
            int hooked = 0;
            for (Method method : decor.getDeclaredMethods()) {
                String mName = method.getName();
                if ("getFreeformCornerRadius".equals(mName)) {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!ModConfig.isModuleEnabled(systemUiContext)) {
                                return;
                            }
                            Object res = param.getResult();
                            if (!(res instanceof Integer)) {
                                return;
                            }
                            int current = ((Integer) res).intValue();
                            boolean argMaximized = param.args != null
                                    && ((param.args.length > 2 && Boolean.TRUE.equals(param.args[2]))
                                    || (param.args.length > 4 && Boolean.TRUE.equals(param.args[4])));
                            if (argMaximized || isTaskMaximizedDecor(null, param.args)) {
                                if (current != 0) {
                                    param.setResult(Integer.valueOf(0));
                                }
                                return;
                            }
                            if (current < 0) {
                                return;
                            }
                            Context ctx = contextFrom(param.args);
                            int next = floatingRadiusPx(ctx, current);
                            if (next != current) {
                                param.setResult(Integer.valueOf(next));
                            }
                        }
                    });
                    hooked++;
                    continue;
                }
                if (!"updateRelayoutParams".equals(mName)) {
                    continue;
                }
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args != null && param.args.length > 8
                                && param.args[2] != null && param.args[8] instanceof Boolean) {
                            int taskId = taskIdFromTask(param.args[2]);
                            if (isPendingImmersiveEnter(taskId)) {
                                param.args[8] = Boolean.TRUE;
                            }
                        }
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Object decorObj = param.thisObject != null
                                ? param.thisObject
                                : findDecorForTask(runningTaskFromArgs(param.args));
                        recordFreeformBounds(decorObj, param.args);
                        if (param.args == null || param.args.length == 0 || param.args[0] == null) {
                            return;
                        }
                        Object params = param.args[0];
                        if (param.args.length > 2 && param.args[2] != null
                                && isPendingImmersiveEnter(taskIdFromTask(param.args[2]))) {
                            try {
                                XposedHelpers.setBooleanField(params, "mIsInsetSource", false);
                            } catch (Throwable ignored) {}
                        }
                        if (!ModConfig.isModuleEnabled(systemUiContext)) {
                            return;
                        }
                        int current;
                        try {
                            current = XposedHelpers.getIntField(params, "mCornerRadius");
                        } catch (Throwable error) {
                            return;
                        }
                        boolean maximized = isTaskMaximizedDecor(decorObj, param.args);
                        if (maximized) {
                            if (current != 0) {
                                try {
                                    XposedHelpers.setIntField(params, "mCornerRadius", 0);
                                } catch (Throwable ignored) {}
                            }
                            try {
                                XposedHelpers.setIntField(params, "mCornerRadiusId", 0);
                            } catch (Throwable ignored) {}
                            applyOutlineRadius(decorObj, 0);
                            return;
                        }
                        Context ctx = contextFrom(param.args);
                        int customDp = ModConfig.getInt(ctx != null ? ctx : systemUiContext,
                                ModConfig.KEY_WINDOW_CORNER_RADIUS, -1);
                        if (current < 0 && customDp < 0) {
                            return;
                        }
                        int basePx = current >= 0 ? current : resolveSystemCornerPx(ctx);
                        int next = floatingRadiusPx(ctx, basePx);
                        if (next < 0) {
                            return;
                        }
                        if (next != current) {
                            try {
                                XposedHelpers.setIntField(params, "mCornerRadius", next);
                            } catch (Throwable ignored) {}
                        }
                        if (customDp >= 0) {
                            try {
                                XposedHelpers.setIntField(params, "mCornerRadiusId", 0);
                            } catch (Throwable ignored) {}
                        }
                        applyOutlineRadius(decorObj, next);
                    }
                });
                hooked++;
            }
            Class<?> winDecor = Class.forName(
                    "com.android.wm.shell.windowdecor.WindowDecoration", false, loader);
            for (Method method : winDecor.getDeclaredMethods()) {
                if (!"updateTaskSurfaceOutline".equals(method.getName())
                        || method.getParameterTypes().length < 4) {
                    continue;
                }
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    private int resolveTarget(Object decorObj, Object params, Object result) {
                        if (!ModConfig.isModuleEnabled(systemUiContext)) {
                            return -1;
                        }
                        boolean maximized = isTaskMaximizedDecor(decorObj);
                        if (maximized) {
                            return 0;
                        }
                        Context ctx = decorContext(decorObj);
                        int customDp = ModConfig.getInt(ctx != null ? ctx : systemUiContext,
                                ModConfig.KEY_WINDOW_CORNER_RADIUS, -1);
                        if (customDp < 0) {
                            return -1;
                        }
                        int cur = -1;
                        if (result != null) {
                            Object r = field(result, "mCornerRadius");
                            if (r instanceof Integer) cur = ((Integer) r).intValue();
                        }
                        if (cur < 0 && params != null) {
                            Object p = field(params, "mCornerRadius");
                            if (p instanceof Integer) cur = ((Integer) p).intValue();
                        }
                        if (cur < 0) {
                            cur = resolveSystemCornerPx(ctx);
                        }
                        return floatingRadiusPx(ctx, cur);
                    }

                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args == null || param.args.length < 4) {
                            return;
                        }
                        int target = resolveTarget(param.thisObject, param.args[0], param.args[3]);
                        if (target < 0) {
                            return;
                        }
                        try {
                            if (param.args[0] != null) {
                                XposedHelpers.setIntField(param.args[0], "mCornerRadius", target);
                            }
                        } catch (Throwable ignored) {}
                        try {
                            if (param.args[3] != null) {
                                XposedHelpers.setIntField(param.args[3], "mCornerRadius", target);
                            }
                        } catch (Throwable ignored) {}
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (param.args == null || param.args.length < 4) {
                            return;
                        }
                        int target = resolveTarget(param.thisObject, param.args[0], param.args[3]);
                        if (target < 0) {
                            return;
                        }
                        Object taskSurface = field(param.thisObject, "mTaskSurface");
                        applySurfaceCornerToTx(param.args[1], param.args[2], taskSurface, target);
                        try {
                            XposedHelpers.setIntField(param.thisObject, "mCornerRadius", target);
                        } catch (Throwable ignored) {}
                        applyOutlineRadius(param.thisObject, target);
                    }
                });
                hooked++;
            }
            Class<?> outline = Class.forName(
                    "com.android.wm.shell.windowdecor.FreeformOutline", false, loader);
            for (Method method : outline.getDeclaredMethods()) {
                if (!"relayout".equals(method.getName())) {
                    continue;
                }
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!ModConfig.isModuleEnabled(systemUiContext)
                                || param.args == null || param.args.length <= 2) {
                            return;
                        }
                        Object decorObj = field(param.thisObject, "mDecoration");
                        if (isTaskMaximizedDecor(decorObj, param.args)) {
                            param.args[2] = Integer.valueOf(0);
                            return;
                        }
                        Object contextObj = field(param.thisObject, "mContext");
                        Context ctx = contextObj instanceof Context ? (Context) contextObj : contextFrom(param.args);
                        int passed = param.args[2] instanceof Integer ? ((Integer) param.args[2]).intValue() : -1;
                        int px = floatingRadiusPx(ctx, passed);
                        if (px >= 0) {
                            param.args[2] = Integer.valueOf(px);
                        }
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!ModConfig.isModuleEnabled(systemUiContext)) {
                            return;
                        }
                        Object decorObj = field(param.thisObject, "mDecoration");
                        if (isTaskMaximizedDecor(decorObj, param.args)) {
                            applyOutlineRadius(decorObj, 0);
                            return;
                        }
                        Object context = field(param.thisObject, "mContext");
                        int passed = -1;
                        if (param.args != null && param.args.length > 2 && param.args[2] instanceof Integer) {
                            passed = ((Integer) param.args[2]).intValue();
                        }
                        Context ctx = context instanceof Context ? (Context) context : null;
                        int px = floatingRadiusPx(ctx, passed);
                        if (px >= 0) {
                            applyOutlineRadius(decorObj, px);
                        }
                    }
                });
                hooked++;
            }
            try {
                Class<?> animLoader = Class.forName(
                        "com.android.wm.shell.transition.FreeformAnimationLoader", false, loader);
                for (Method method : animLoader.getDeclaredMethods()) {
                    if ("getCornerRadius".equals(method.getName())
                            && method.getReturnType() == float.class) {
                        XposedBridge.hookMethod(method, new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                if (!ModConfig.isModuleEnabled(systemUiContext)) {
                                    return;
                                }
                                Context ctx = contextFrom(param.args);
                                int customDp = ModConfig.getInt(ctx != null ? ctx : systemUiContext,
                                        ModConfig.KEY_WINDOW_CORNER_RADIUS, -1);
                                if (customDp < 0) {
                                    return;
                                }
                                Object res = param.getResult();
                                int cur = res instanceof Float ? Math.round(((Float) res).floatValue()) : 0;
                                int next = floatingRadiusPx(ctx, cur);
                                if (next >= 0) {
                                    param.setResult(Float.valueOf((float) next));
                                }
                            }
                        });
                        hooked++;
                    }
                }
            } catch (Throwable ignored) {}
            XposedBridge.log(TAG + ": corner radius hooks " + hooked);
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook corner radius: " + error);
        }
    }

    private static int sysUiId(Context ctx, int idx) {
        int[] ids = cachedSysUiIds;
        if (ids == null) {
            Context source = ctx != null ? ctx : systemUiContext;
            if (source != null) {
                try {
                    android.content.res.Resources res = source.getResources();
                    String pkg = source.getPackageName();
                    int[] resolved = new int[SYSUI_ID_NAMES.length];
                    boolean anyResolved = false;
                    for (int i = 0; i < SYSUI_ID_NAMES.length; i++) {
                        int id = res.getIdentifier(SYSUI_ID_NAMES[i], "id", pkg);
                        if (id == 0) {
                            id = res.getIdentifier(SYSUI_ID_NAMES[i], "id", "com.android.systemui");
                        }
                        if (id != 0) {
                            anyResolved = true;
                            resolved[i] = id;
                        }
                    }
                    if (anyResolved) {
                        for (int i = 0; i < resolved.length; i++) {
                            if (resolved[i] == 0) {
                                resolved[i] = SYSUI_ID_FALLBACKS[i];
                            }
                        }
                        cachedSysUiIds = resolved;
                        ids = resolved;
                    }
                } catch (Throwable ignored) {}
            }
        }
        return ids != null ? ids[idx] : SYSUI_ID_FALLBACKS[idx];
    }

    private static View findSysUiView(View root, int idx) {
        return root == null ? null : root.findViewById(sysUiId(root.getContext(), idx));
    }

    private static int resolveSystemCornerPx(Context ctx) {
        Context source = ctx != null ? ctx : systemUiContext;
        if (source == null) {
            return -1;
        }
        String[] names = {"mw_desktop_external_display_corner_radius", "freeform_rounded_corner_radius"};
        for (int i = 0; i < names.length; i++) {
            try {
                int id = source.getResources().getIdentifier(names[i], "dimen", "android");
                if (id != 0) {
                    int px = source.getResources().getDimensionPixelSize(id);
                    if (px >= 0) {
                        return px;
                    }
                }
            } catch (Throwable ignored) {}
        }
        return -1;
    }

    private static int floatingRadiusPx(Context ctx, int systemPx) {
        Context source = ctx != null ? ctx : systemUiContext;
        if (source != null && !ModConfig.isModuleEnabled(source)) {
            return systemPx;
        }
        int dp = ModConfig.getInt(source, ModConfig.KEY_WINDOW_CORNER_RADIUS, -1);
        if (dp < 0) {
            return systemPx;
        }
        if (dp == 0) {
            return 0;
        }
        float density = 1f;
        if (source != null) {
            density = source.getResources().getDisplayMetrics().density;
        }
        return Math.max(0, Math.round(dp * density));
    }

    /** The thin window stroke is a separate view. Its radius has to match the surface clip. */
    private static void applyOutlineRadius(Object decor, int radiusPx) {
        if (decor == null) {
            return;
        }
        Object outline = field(decor, "mFreeformOutline");
        if (outline == null) {
            return;
        }
        Object view;
        try {
            view = XposedHelpers.callMethod(outline, "getOutlineView");
        } catch (Throwable error) {
            return;
        }
        if (!(view instanceof View)) {
            return;
        }
        try {
            XposedHelpers.setIntField(view, "mRadius", radiusPx);
        } catch (Throwable ignored) {}
        ((View) view).postInvalidate();
    }

    private static Context contextFrom(Object[] args) {
        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof Context) {
                    return (Context) args[i];
                }
            }
        }
        return systemUiContext;
    }

    private static Context decorContext(Object decor) {
        if (decor != null) {
            Object ctx = field(decor, "mDecorWindowContext");
            if (ctx instanceof Context) {
                return (Context) ctx;
            }
            ctx = field(decor, "mContext");
            if (ctx instanceof Context) {
                return (Context) ctx;
            }
        }
        return systemUiContext;
    }

    private static Object findDecorForTask(Object task) {
        if (task == null) {
            return null;
        }
        int id = taskIdFromTask(task);
        if (id <= 0) {
            return null;
        }
        TaskChrome chrome = TASK_CHROME.get(Integer.valueOf(id));
        return chrome != null ? chrome.host : null;
    }

    private static void applySurfaceCornerToTx(Object startT, Object finishT, Object surface, int radiusPx) {
        if (surface == null || !surfaceValid(surface)) {
            return;
        }
        Float val = Float.valueOf((float) radiusPx);
        if (startT != null && ensureCornerRadius(startT)) {
            try {
                cornerRadiusMethod.invoke(startT, surface, val);
            } catch (Throwable ignored) {}
        }
        if (finishT != null && finishT != startT && ensureCornerRadius(finishT)) {
            try {
                cornerRadiusMethod.invoke(finishT, surface, val);
            } catch (Throwable ignored) {}
        }
    }

    private static void applyCornerRadiusToKnown() {
        ArrayList<TaskChrome> windows = new ArrayList<TaskChrome>(TASK_CHROME.values());
        for (int i = 0; i < windows.size(); i++) {
            TaskChrome chrome = windows.get(i);
            if (chrome == null || !surfaceValid(chrome.task)) {
                continue;
            }
            Context ctx = decorContext(chrome.host);
            int fallback = resolveSystemCornerPx(ctx);
            int px = floatingRadiusPx(ctx, fallback);
            if (px < 0) {
                continue;
            }
            int target = isTaskMaximizedDecor(chrome.host) ? 0 : px;
            setSurfaceCorner(chrome.task, target);
            if (chrome.host != null) {
                try {
                    XposedHelpers.setIntField(chrome.host, "mCornerRadius", target);
                } catch (Throwable ignored) {}
                Object rp = field(chrome.host, "mRelayoutParams");
                if (rp != null) {
                    try {
                        XposedHelpers.setIntField(rp, "mCornerRadius", target);
                    } catch (Throwable ignored) {}
                }
            }
            applyOutlineRadius(chrome.host, target);
        }
    }

    private static Object runningTaskFromArgs(Object[] args) {
        if (args == null) {
            return null;
        }
        Class<?> rti = runningTaskInfoClass;
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            if (arg == null) {
                continue;
            }
            if (rti != null) {
                if (rti.isInstance(arg)) {
                    return arg;
                }
            } else if ("android.app.ActivityManager$RunningTaskInfo".equals(arg.getClass().getName())) {
                runningTaskInfoClass = arg.getClass();
                return arg;
            }
        }
        return null;
    }

    static Rect taskBounds(Object task) {
        if (task == null) {
            return null;
        }
        try {
            Object config = field(task, "configuration");
            Object wc = field(config, "windowConfiguration");
            if (wc == null) {
                return null;
            }
            Method m = wcBoundsMethod;
            if (m == null) {
                m = wc.getClass().getMethod("getBounds");
                wcBoundsMethod = m;
            }
            Object bounds = m.invoke(wc);
            return bounds instanceof Rect ? (Rect) bounds : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static int cachedWindowingMode(Object task) {
        if (task == null) {
            return -1;
        }
        try {
            Method m = taskWindowingModeMethod;
            if (m == null) {
                m = task.getClass().getMethod("getWindowingMode");
                taskWindowingModeMethod = m;
            }
            Object mode = m.invoke(task);
            return mode instanceof Integer ? ((Integer) mode).intValue() : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static boolean isTaskMaximizedDecor(Object decor, Object... args) {
        if (!ModConfig.isModuleEnabled(systemUiContext)) {
            return false;
        }
        Object argTask = runningTaskFromArgs(args);
        if (decor == null && argTask != null) {
            decor = findDecorForTask(argTask);
        }
        Object task = argTask != null ? argTask : field(decor, "mTaskInfo");
        boolean checkedLayoutBounds = false;
        if (task != null) {
            if (cachedWindowingMode(task) == 1) {
                return true;
            }
            int tid = taskIdFromTask(task);
            if (tid > 0 && CLIENT_FULLSCREEN_TASKS.contains(Integer.valueOf(tid))) {
                return true;
            }
            if (decor != null) {
                try {
                    Object dc = field(decor, "mDisplayController");
                    if (dc != null) {
                        Object displayIdObj = field(task, "displayId");
                        int displayId = displayIdObj instanceof Integer ? ((Integer) displayIdObj).intValue() : 0;
                        Method getLayout = dcGetDisplayLayoutMethod;
                        if (getLayout == null) {
                            getLayout = dc.getClass().getMethod("getDisplayLayout", int.class);
                            dcGetDisplayLayoutMethod = getLayout;
                        }
                        Object layout = getLayout.invoke(dc, Integer.valueOf(displayId));
                        if (layout != null) {
                            Method utilsMethod = desktopUtilsIsMaximizedMethod;
                            if (utilsMethod == null) {
                                try {
                                    Class<?> utils = Class.forName(
                                            "com.android.wm.shell.desktopmode.DesktopModeUtils",
                                            false, decor.getClass().getClassLoader());
                                    utilsMethod = utils.getMethod("isTaskMaximized", task.getClass(), layout.getClass());
                                    utilsMethod.setAccessible(true);
                                    desktopUtilsIsMaximizedMethod = utilsMethod;
                                } catch (Throwable ignored) {
                                    desktopUtilsIsMaximizedMethod = MISSING_METHOD;
                                    utilsMethod = MISSING_METHOD;
                                }
                            }
                            if (utilsMethod != MISSING_METHOD) {
                                try {
                                    if (Boolean.TRUE.equals(utilsMethod.invoke(null, task, layout))) {
                                        return true;
                                    }
                                    checkedLayoutBounds = true;
                                } catch (Throwable ignored) {}
                            }
                            Rect bounds = taskBounds(task);
                            if (bounds != null && !bounds.isEmpty()) {
                                Rect stable = new Rect();
                                Method stableVisMethod = layoutStableInsetsVisibilityMethod;
                                if (stableVisMethod == null) {
                                    try {
                                        stableVisMethod = layout.getClass().getMethod("getStableBoundsByInsetsVisibility", Rect.class);
                                        layoutStableInsetsVisibilityMethod = stableVisMethod;
                                    } catch (Throwable ignored) {
                                        layoutStableInsetsVisibilityMethod = MISSING_METHOD;
                                        stableVisMethod = MISSING_METHOD;
                                    }
                                }
                                if (stableVisMethod != MISSING_METHOD) {
                                    try {
                                        stableVisMethod.invoke(layout, stable);
                                        if (!stable.isEmpty()) {
                                            checkedLayoutBounds = true;
                                            if (bounds.width() >= stable.width() - 2
                                                    && bounds.height() >= stable.height() - 2) {
                                                return true;
                                            }
                                        }
                                    } catch (Throwable ignored) {}
                                }
                                stable.setEmpty();
                                Method stableMethod = layoutStableDesktopBoundsMethod;
                                if (stableMethod == null) {
                                    try {
                                        stableMethod = layout.getClass().getMethod("getStableBoundsForDesktopMode", Rect.class);
                                        layoutStableDesktopBoundsMethod = stableMethod;
                                    } catch (Throwable ignored) {
                                        layoutStableDesktopBoundsMethod = MISSING_METHOD;
                                        stableMethod = MISSING_METHOD;
                                    }
                                }
                                if (stableMethod != MISSING_METHOD) {
                                    try {
                                        stableMethod.invoke(layout, stable);
                                        if (!stable.isEmpty()) {
                                            checkedLayoutBounds = true;
                                            if (bounds.width() >= stable.width() - 2
                                                    && bounds.height() >= stable.height() - 2) {
                                                return true;
                                            }
                                        }
                                    } catch (Throwable ignored) {}
                                }
                                try {
                                    Method wMethod = layoutWidthMethod;
                                    Method hMethod = layoutHeightMethod;
                                    if (wMethod == null || hMethod == null) {
                                        wMethod = layout.getClass().getMethod("width");
                                        hMethod = layout.getClass().getMethod("height");
                                        layoutWidthMethod = wMethod;
                                        layoutHeightMethod = hMethod;
                                    }
                                    int dw = ((Integer) wMethod.invoke(layout)).intValue();
                                    int dh = ((Integer) hMethod.invoke(layout)).intValue();
                                    if (dw > 0 && dh > 0) {
                                        checkedLayoutBounds = true;
                                        if (bounds.width() >= dw - 2
                                                && bounds.height() >= dh - 2) {
                                            return true;
                                        }
                                    }
                                } catch (Throwable ignored) {}
                            }
                        }
                    }
                } catch (Throwable ignored) {}
            }
        }
        if (decor != null && (!checkedLayoutBounds || argTask == null)) {
            if (Boolean.TRUE.equals(field(decor, "mLastInFullImmersiveState"))) {
                return true;
            }
            if (Boolean.TRUE.equals(field(decor, "mIsTaskMaximized"))) {
                return true;
            }
            if (argTask == null) {
                Class<?> decorCls = decor.getClass();
                Method decorMaxMethod = DECOR_MAXIMIZED_METHOD_CACHE.get(decorCls);
                if (decorMaxMethod == null) {
                    try {
                        decorMaxMethod = decorCls.getMethod("isTaskMaximized");
                        decorMaxMethod.setAccessible(true);
                    } catch (Throwable ignored) {
                        decorMaxMethod = MISSING_METHOD;
                    }
                    DECOR_MAXIMIZED_METHOD_CACHE.put(decorCls, decorMaxMethod);
                }
                if (decorMaxMethod != MISSING_METHOD) {
                    try {
                        if (Boolean.TRUE.equals(decorMaxMethod.invoke(decor))) {
                            return true;
                        }
                    } catch (Throwable ignored) {}
                }
            }
        }
        return false;
    }

    private static void recordFreeformBounds(Object decor, Object[] args) {
        Object task = runningTaskFromArgs(args);
        if (task == null) {
            task = field(decor, "mTaskInfo");
        }
        if (task == null) {
            return;
        }
        try {
            Object mode = XposedHelpers.callMethod(task, "getWindowingMode");
            if (!(mode instanceof Integer) || ((Integer) mode).intValue() != 5) {
                return;
            }
            int taskId = XposedHelpers.getIntField(task, "taskId");
            if (CLIENT_FULLSCREEN_TASKS.contains(Integer.valueOf(taskId))) {
                return;
            }
            Rect bounds = taskBounds(task);
            if (bounds == null || bounds.isEmpty()) {
                return;
            }
            Rect full = displayBounds(decor, task);
            if (full != null && bounds.width() >= full.width() && bounds.height() >= full.height()) {
                return;
            }
            LAST_FREEFORM_BOUNDS.put(Integer.valueOf(taskId), new Rect(bounds));
        } catch (Throwable ignored) {}
    }

    private static void refreshKnownCaptions() {
        ArrayList<TaskChrome> windows = new ArrayList<TaskChrome>(TASK_CHROME.values());
        for (int i = 0; i < windows.size(); i++) {
            TaskChrome chrome = windows.get(i);
            if (chrome == null || chrome.host == null) {
                continue;
            }
            final Object decor = chrome.host;
            try {
                Object handlerObj = field(decor, "mHandler");
                if (handlerObj instanceof Handler
                        && ((Handler) handlerObj).getLooper() != Looper.myLooper()) {
                    ((Handler) handlerObj).post(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                prepareCaption(decor);
                            } catch (Throwable ignored) {}
                        }
                    });
                } else {
                    prepareCaption(decor);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void setSurfaceCorner(Object surface, int radiusPx) {
        Object txn = null;
        try {
            txn = newTransaction(surface);
            if (txn == null || !ensureCornerRadius(txn) || !ensureApply(txn)) {
                return;
            }
            cornerRadiusMethod.invoke(txn, surface, Float.valueOf(radiusPx));
            PIN_STAMPING.set(Boolean.TRUE);
            try {
                applyMethod.invoke(txn);
            } finally {
                PIN_STAMPING.remove();
            }
        } catch (Throwable ignored) {
            PIN_STAMPING.remove();
        } finally {
            SysUiHelpers.closeTransaction(txn);
        }
    }

    /**
     * A client fullscreen request that still reaches the shell would leave the desk
     * and close DeX. Refuse that enter request. Exit requests and immersive mode
     * are unchanged.
     */
    private static void hookClientFullscreen(ClassLoader loader) {
        try {
            Class<?> type = Class.forName(
                    "com.android.wm.shell.desktopmode.clientfullscreenrequest.ClientFullscreenRequestTransitionHandler",
                    false, loader);
            int hooked = 0;
            for (Method method : type.getDeclaredMethods()) {
                if ("shouldHandleRequest".equals(method.getName())
                        && method.getReturnType() == boolean.class) {
                    XposedBridge.hookMethod(method, KEEP_DESK_ON_ENTER_FULLSCREEN);
                    hooked++;
                }
            }
            Class<?> tasksController = Class.forName(
                    "com.android.wm.shell.desktopmode.DesktopTasksController",
                    false, loader);
            for (Method method : tasksController.getDeclaredMethods()) {
                if ("handleRequest".equals(method.getName())) {
                    XposedBridge.hookMethod(method, KEEP_DESK_ON_SYSTEM_FULLSCREEN);
                    hooked++;
                }
            }
            hooked += hookTaskChangeFullscreenGuards(loader);
            XposedBridge.log(TAG + ": fullscreen desk guard " + hooked);
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not guard desktop fullscreen: " + error);
        }
    }

    private static int hookTaskChangeFullscreenGuards(ClassLoader loader) {
        int hooked = 0;
        String baseName = "com.android.wm.shell.freeform.FreeformTaskTransitionObserver$$ExternalSyntheticLambda";
        for (int i = 0; i < 32; i++) {
            try {
                Class<?> cls = Class.forName(baseName + i, false, loader);
                boolean hasTransitionChangeField = false;
                for (Field f : cls.getDeclaredFields()) {
                    if ("android.window.TransitionInfo$Change".equals(f.getType().getName())) {
                        hasTransitionChangeField = true;
                        break;
                    }
                }
                if (!hasTransitionChangeField) {
                    continue;
                }
                for (Method method : cls.getDeclaredMethods()) {
                    if ("accept".equals(method.getName())) {
                        XposedBridge.hookMethod(method, MARK_CLIENT_FULLSCREEN_TASK);
                        hooked++;
                    }
                }
            } catch (Throwable ignored) {}
        }
        try {
            Class<?> listenerCls = Class.forName(
                    "com.android.wm.shell.desktopmode.DesktopTaskChangeListener", false, loader);
            for (Method method : listenerCls.getDeclaredMethods()) {
                if ("onTaskChanging".equals(method.getName())) {
                    XposedBridge.hookMethod(method, MARK_CLIENT_FULLSCREEN_TASK);
                    hooked++;
                } else if ("onTaskClosing".equals(method.getName())) {
                    XposedBridge.hookMethod(method, CLEAR_CLIENT_FULLSCREEN_TASK);
                    hooked++;
                } else if ("removeTask".equals(method.getName())) {
                    XposedBridge.hookMethod(method, BLOCK_CLIENT_FULLSCREEN_TASK_REMOVE);
                    hooked++;
                }
            }
        } catch (Throwable ignored) {}
        try {
            Class<?> exitRunCls = Class.forName(
                    "com.android.wm.shell.desktopmode.DesktopTaskChangeListener$onTaskChanging$1",
                    false, loader);
            for (Method method : exitRunCls.getDeclaredMethods()) {
                if ("run".equals(method.getName())) {
                    XposedBridge.hookMethod(method, BLOCK_CLIENT_FULLSCREEN_DESK_EXIT);
                    hooked++;
                }
            }
        } catch (Throwable ignored) {}
        return hooked;
    }

    private static boolean isTrackedClientFullscreen(Object taskInfo) {
        if (taskInfo == null || !ModConfig.isModuleEnabled(systemUiContext) || insideWindowFullscreen()) {
            return false;
        }
        try {
            int taskId = XposedHelpers.getIntField(taskInfo, "taskId");
            if (!CLIENT_FULLSCREEN_TASKS.contains(Integer.valueOf(taskId))) {
                return false;
            }
            Object modeObj = XposedHelpers.callMethod(taskInfo, "getWindowingMode");
            return (modeObj instanceof Integer) && ((Integer) modeObj).intValue() == 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final XC_MethodHook MARK_CLIENT_FULLSCREEN_TASK = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ModConfig.isModuleEnabled(systemUiContext) || insideWindowFullscreen()) {
                return;
            }
            try {
                Object taskInfo = null;
                boolean isOnTaskChanging = true;
                if (param.args != null && param.args.length > 0 && param.args[0] != null) {
                    String argType = param.args[0].getClass().getName();
                    if (argType.endsWith("RunningTaskInfo")) {
                        taskInfo = param.args[0];
                    } else if (argType.endsWith("DesktopTaskChangeListener")) {
                        Object opId = field(param.thisObject, "$r8$classId");
                        isOnTaskChanging = (opId instanceof Integer) && ((Integer) opId).intValue() == 2;
                        Object change = field(param.thisObject, "f$0");
                        if (change != null) {
                            taskInfo = XposedHelpers.callMethod(change, "getTaskInfo");
                        }
                    }
                }
                if (isOnTaskChanging && isTrackedClientFullscreen(taskInfo)) {
                    try {
                        XposedHelpers.setBooleanField(taskInfo, "requestFullscreenMode", true);
                    } catch (Throwable ignored) {}
                    param.setResult(null);
                }
            } catch (Throwable error) {
                XposedBridge.log(TAG + ": mark client fullscreen error: " + error);
            }
        }
    };

    private static final XC_MethodHook BLOCK_CLIENT_FULLSCREEN_TASK_REMOVE = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ModConfig.isModuleEnabled(systemUiContext) || insideWindowFullscreen()) {
                return;
            }
            if (param.args == null || param.args.length < 3) {
                return;
            }
            Object taskIdObj = param.args[1];
            Object isClosingObj = param.args[2];
            if ((taskIdObj instanceof Integer)
                    && !Boolean.TRUE.equals(isClosingObj)
                    && CLIENT_FULLSCREEN_TASKS.contains((Integer) taskIdObj)) {
                param.setResult(null);
            }
        }
    };

    private static final XC_MethodHook CLEAR_CLIENT_FULLSCREEN_TASK = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (param.args == null || param.args.length == 0 || param.args[0] == null) {
                return;
            }
            try {
                int taskId = XposedHelpers.getIntField(param.args[0], "taskId");
                CLIENT_FULLSCREEN_TASKS.remove(Integer.valueOf(taskId));
            } catch (Throwable ignored) {}
        }
    };

    private static final XC_MethodHook BLOCK_CLIENT_FULLSCREEN_DESK_EXIT = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            try {
                Object taskInfo = field(param.thisObject, "$taskInfo");
                if (isTrackedClientFullscreen(taskInfo)) {
                    param.setResult(null);
                }
            } catch (Throwable ignored) {}
        }
    };

    private static final XC_MethodHook KEEP_DESK_ON_SYSTEM_FULLSCREEN = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ModConfig.isModuleEnabled(systemUiContext) || insideWindowFullscreen()) {
                return;
            }
            if (param.args == null || param.args.length < 2 || param.args[1] == null) {
                return;
            }
            Object request = param.args[1];
            try {
                Object typeObj = XposedHelpers.callMethod(request, "getType");
                if (!(typeObj instanceof Integer) || ((Integer) typeObj).intValue() != 6) {
                    return;
                }
                Object task = XposedHelpers.callMethod(request, "getTriggerTask");
                if (task == null) {
                    return;
                }
                int taskId = XposedHelpers.getIntField(task, "taskId");
                Object modeObj = XposedHelpers.callMethod(task, "getWindowingMode");
                if (!(modeObj instanceof Integer)) {
                    return;
                }
                int mode = ((Integer) modeObj).intValue();
                Object handler = field(param.thisObject, "clientFullscreenRequestTransitionHandler");
                if (mode == 1 && handler != null) {
                    if (!Boolean.TRUE.equals(XposedHelpers.callMethod(handler, "shouldHandleRequest", request))) {
                        return;
                    }
                    CLIENT_FULLSCREEN_TASKS.add(Integer.valueOf(taskId));
                    Object wct = SysUiHelpers.newWct(param.thisObject.getClass().getClassLoader());
                    if (wct == null) {
                        return;
                    }
                    Object token = field(task, "token");
                    Rect full = displayBoundsFromController(param.thisObject, task);
                    if (token != null) {
                        if (full != null) {
                            XposedHelpers.callMethod(wct, "setBounds", token, full);
                        }
                        try {
                            XposedHelpers.callMethod(wct, "setForceImmersiveChange", token);
                        } catch (Throwable ignored) {}
                        XposedHelpers.callMethod(wct, "reorder", token, Boolean.TRUE);
                    }
                    param.setResult(wct);
                    if (!loggedSystemFullscreenKept) {
                        loggedSystemFullscreenKept = true;
                        XposedBridge.log(TAG + ": kept system video fullscreen inside DeX");
                    }
                    return;
                }
                if (mode == 5 && CLIENT_FULLSCREEN_TASKS.remove(Integer.valueOf(taskId))) {
                    Object token = field(task, "token");
                    if (token != null) {
                        Object wct = SysUiHelpers.newWct(param.thisObject.getClass().getClassLoader());
                        if (wct == null) {
                            return;
                        }
                        Rect saved = LAST_FREEFORM_BOUNDS.get(Integer.valueOf(taskId));
                        if (saved != null && !saved.isEmpty()) {
                            Rect current = taskBounds(task);
                            Rect full = displayBoundsFromController(param.thisObject, task);
                            if (current == null || current.isEmpty() || (full != null && current.equals(full))) {
                                XposedHelpers.callMethod(wct, "setBounds", token, new Rect(saved));
                            }
                        }
                        // Force a hierarchy lifecycle pass on exit so underlying desktop
                        // windows, Home, and wallpaper hidden during fullscreen become visible again.
                        XposedHelpers.callMethod(wct, "reorder", token, Boolean.TRUE);
                        param.setResult(wct);
                    }
                }
            } catch (Throwable error) {
                XposedBridge.log(TAG + ": system fullscreen guard failed: " + error);
            }
        }
    };

    private static Rect displayBoundsFromController(Object controller, Object task) {
        if (controller == null || task == null) {
            return null;
        }
        try {
            Object dc = field(controller, "displayController");
            if (dc == null) {
                return displayBoundsFromContext(controller);
            }
            int displayId = XposedHelpers.getIntField(task, "displayId");
            Object layout = XposedHelpers.callMethod(dc, "getDisplayLayout", displayId);
            if (layout == null) {
                return displayBoundsFromContext(controller);
            }
            int w = ((Integer) XposedHelpers.callMethod(layout, "width")).intValue();
            int h = ((Integer) XposedHelpers.callMethod(layout, "height")).intValue();
            return w > 0 && h > 0 ? new Rect(0, 0, w, h) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static final XC_MethodHook KEEP_DESK_ON_ENTER_FULLSCREEN = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!Boolean.TRUE.equals(param.getResult()) || !insideWindowFullscreen()) {
                return;
            }
            if (param.args == null || param.args.length == 0 || param.args[0] == null) {
                return;
            }
            try {
                Object task = param.args[0].getClass().getMethod("getTriggerTask").invoke(param.args[0]);
                if (task == null) {
                    return;
                }
                Object mode = task.getClass().getMethod("getWindowingMode").invoke(task);
                if (!(mode instanceof Integer) || ((Integer) mode).intValue() != 1) {
                    return;
                }
                param.setResult(Boolean.FALSE);
                if (!loggedFullscreenGuard) {
                    loggedFullscreenGuard = true;
                    XposedBridge.log(TAG + ": blocked a video fullscreen from leaving DeX");
                }
            } catch (Throwable ignored) {}
        }
    };

    private static boolean insideWindowFullscreen() {
        ModConfig.ensureInitialized(systemUiContext);
        return ModConfig.isModuleEnabled(systemUiContext)
                && ModConfig.getBoolean(systemUiContext, ModConfig.KEY_FULLSCREEN_INSIDE, true);
    }

    private static void hookStatusBarInset(ClassLoader loader) {
        try {
            Class<?> utils = Class.forName("com.android.internal.policy.SystemBarUtils", false, loader);
            int hooked = 0;
            for (Method method : utils.getDeclaredMethods()) {
                String name = method.getName();
                if ("getStatusBarHeight".equals(name) || "getStatusBarHeightForRotation".equals(name)) {
                    XposedBridge.hookMethod(method, COLLAPSE_STATUS_HEIGHT);
                    hooked++;
                }
            }
            XposedBridge.log(TAG + ": status height hooks " + hooked);
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook status height: " + error);
        }
        try {
            Class<?> type = Class.forName(
                    "com.android.systemui.statusbar.window.StatusBarWindowControllerImpl", false, loader);
            for (Method method : type.getDeclaredMethods()) {
                String name = method.getName();
                if ("refreshStatusBarHeight".equals(name)) {
                    XposedBridge.hookMethod(method, REMEMBER_STATUS_BAR);
                } else if ("apply".equals(name) && method.getParameterTypes().length == 1) {
                    XposedBridge.hookMethod(method, KEEP_STATUS_COLLAPSED);
                }
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not watch status bar controller: " + error);
        }
    }

    private static void hookDesktopStableBounds(ClassLoader loader) {
        try {
            Class<?> layout = Class.forName(
                    "com.android.wm.shell.common.DisplayLayout", false, loader);
            int hooked = 0;
            for (Method method : layout.getDeclaredMethods()) {
                String name = method.getName();
                int count = method.getParameterTypes().length;
                if ("stableInsets".equals(name)) {
                    XposedBridge.hookMethod(method, SYNC_DESKTOP_STATUS);
                    hooked++;
                } else if ("getStableBoundsForDesktopMode".equals(name)
                        || "getStableBoundsByInsetsVisibility".equals(name)) {
                    XposedBridge.hookMethod(method, SYNC_DESKTOP_STATUS);
                    XposedBridge.hookMethod(method, CLEAR_DESKTOP_TOP);
                    hooked++;
                } else if ("getStableBounds".equals(name) && count == 2) {
                    XposedBridge.hookMethod(method, SYNC_DESKTOP_STATUS);
                    XposedBridge.hookMethod(method, CLEAR_DESKTOP_TYPED_TOP);
                    hooked++;
                }
            }
            XposedBridge.log(TAG + ": desktop bounds hooks " + hooked);
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook desktop bounds: " + error);
        }
    }

    private static void hookTypingStatusInset(ClassLoader loader) {
        int hooked = 0;
        try {
            Class<?> positioner = Class.forName(
                    "com.android.wm.shell.windowdecor.MultiDisplayVeiledResizeTaskPositioner",
                    false, loader);
            for (Method method : positioner.getDeclaredMethods()) {
                if ("setStableBoundsWithIme".equals(method.getName())) {
                    XposedBridge.hookMethod(method, MARK_TYPING_INSET);
                    hooked++;
                }
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook typing bounds: " + error);
        }
        try {
            Class<?> desktopIme = Class.forName(
                    "com.android.wm.shell.desktopmode.DesktopImeHandler", false, loader);
            for (Method method : desktopIme.getDeclaredMethods()) {
                if ("onImeStartPositioning".equals(method.getName())) {
                    XposedBridge.hookMethod(method, MARK_TYPING_INSET);
                    hooked++;
                }
            }
        } catch (Throwable ignored) {}
        try {
            Class<?> ime = Class.forName(
                    "com.android.wm.shell.freeform.ime.FreeformImeController", false, loader);
            for (Method method : ime.getDeclaredMethods()) {
                if ("getTargetOffsetY".equals(method.getName())) {
                    XposedBridge.hookMethod(method, MARK_TYPING_INSET);
                    hooked++;
                }
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook typing offset: " + error);
        }
        try {
            Class<?> layout = Class.forName(
                    "com.android.wm.shell.common.DisplayLayout", false, loader);
            for (Method method : layout.getDeclaredMethods()) {
                if ("getStableBounds".equals(method.getName())
                        && method.getParameterTypes().length == 1) {
                    XposedBridge.hookMethod(method, CLEAR_TYPING_TOP);
                    hooked++;
                }
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook display stable bounds: " + error);
        }
        try {
            Class<?> insets = Class.forName("android.view.InsetsState", false, loader);
            for (Method method : insets.getDeclaredMethods()) {
                if ("calculateInsets".equals(method.getName())) {
                    XposedBridge.hookMethod(method, STRIP_STATUS_FROM_IME);
                    hooked++;
                }
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook inset math: " + error);
        }
        XposedBridge.log(TAG + ": typing inset hooks " + hooked);
    }

    private static final XC_MethodHook SYNC_DESKTOP_STATUS = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            syncDesktopStatusHide();
        }
    };

    private static boolean isBuiltInDisplayLayout(Object displayLayout) {
        if (displayLayout == null) {
            return true;
        }
        Object idObj = field(displayLayout, "mDisplayId");
        if (idObj == null) {
            idObj = field(displayLayout, "displayId");
        }
        if (idObj instanceof Integer) {
            int id = ((Integer) idObj).intValue();
            // Treat DEFAULT_DISPLAY (0) and uninitialized (-1) as built-in; only skip external (> 0).
            return id <= Display.DEFAULT_DISPLAY;
        }
        return true;
    }

    private static final XC_MethodHook CLEAR_DESKTOP_TOP = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!statusCollapsedNow() || param.args == null || param.args.length == 0
                    || !isBuiltInDisplayLayout(param.thisObject)) {
                return;
            }
            clearRectTop(param.args[0], false);
        }
    };

    private static final XC_MethodHook CLEAR_DESKTOP_TYPED_TOP = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!statusCollapsedNow() || param.args == null || param.args.length < 2
                    || !isBuiltInDisplayLayout(param.thisObject)) {
                return;
            }
            if (!(param.args[1] instanceof Enum)
                    || !"FOR_DESKTOP".equals(((Enum<?>) param.args[1]).name())) {
                return;
            }
            clearRectTop(param.args[0], false);
        }
    };

    private static final XC_MethodHook MARK_TYPING_INSET = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            boolean push = statusCollapsedNow();
            if (push && param.args != null && param.args.length > 0 && param.args[0] instanceof Integer) {
                if (((Integer) param.args[0]).intValue() > Display.DEFAULT_DISPLAY) {
                    push = false;
                }
            }
            long[] stack = DROP_STATUS_INSET_STACK.get();
            stack[1] = (stack[1] << 1) | (push ? 1L : 0L);
            stack[0]++;
            if (push) {
                DROP_STATUS_INSET_DEPTH.get()[0]++;
            }
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            long[] stack = DROP_STATUS_INSET_STACK.get();
            if (stack[0] <= 0L) {
                return;
            }
            boolean pushed = (stack[1] & 1L) != 0L;
            stack[1] >>>= 1;
            stack[0]--;
            if (pushed) {
                int[] depth = DROP_STATUS_INSET_DEPTH.get();
                if (depth[0] > 0) {
                    depth[0]--;
                }
            }
        }
    };

    private static final XC_MethodHook CLEAR_TYPING_TOP = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            // Clear the hidden status-bar top inset for ALL built-in DisplayLayout.getStableBounds(Rect)
            // callers (including DesktopImeHandler.onImeStartPositioning, FreeformImeController,
            // DesktopModeUtils, tiling, and drag bounds) while leaving external displays untouched.
            if (!statusCollapsedNow()
                    || param.args == null || param.args.length == 0
                    || !isBuiltInDisplayLayout(param.thisObject)) {
                return;
            }
            clearRectTop(param.args[0], true);
        }
    };

    private static final XC_MethodHook CLEAR_FULLSCREEN_REGION = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!topEdgeMaximizeOn()) {
                return;
            }
            Object region = param.getResult();
            if (region == null) {
                return;
            }
            try {
                // Samsung's calculateFullscreenRegion(DisplayLayout, Region maximizeRegion, int)
                // subtracts the center-top fullscreen strip from maximizeRegion. Re-union it into
                // maximizeRegion before clearing fullscreenRegion so the center top has no dead zone.
                if (param.args != null && param.args.length >= 2
                        && param.args[1] instanceof android.graphics.Region
                        && region instanceof android.graphics.Region) {
                    ((android.graphics.Region) param.args[1]).op(
                            (android.graphics.Region) region,
                            android.graphics.Region.Op.UNION);
                }
                if (region instanceof android.graphics.Region) {
                    ((android.graphics.Region) region).setEmpty();
                } else {
                    region.getClass().getMethod("setEmpty").invoke(region);
                }
                if (!loggedFreeRegion) {
                    loggedFreeRegion = true;
                    XposedBridge.log(TAG + ": top edge maximizes across full width");
                }
            } catch (Throwable ignored) {}
        }
    };

    private static final XC_MethodHook STRIP_STATUS_FROM_IME = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (DROP_STATUS_INSET_DEPTH.get()[0] <= 0 || param.args == null) {
                return;
            }
            int statusMask = WindowInsets.Type.statusBars();
            int imeMask = WindowInsets.Type.ime();
            for (int i = 0; i < param.args.length; i++) {
                if (!(param.args[i] instanceof Integer)) {
                    continue;
                }
                int mask = ((Integer) param.args[i]).intValue();
                if (mask == statusMask || (mask & imeMask) == 0 || (mask & statusMask) == 0) {
                    continue;
                }
                param.args[i] = Integer.valueOf(mask & ~statusMask);
                if (!loggedTypingInset) {
                    loggedTypingInset = true;
                    XposedBridge.log(TAG + ": typing status inset dropped");
                }
            }
        }
    };

    private static void syncDesktopStatusHide() {
        if (Boolean.TRUE.equals(CLEARED_STATUS_HIDE.get())) {
            return;
        }
        ClassLoader loader = shellLoader;
        if (loader == null && forceHideStatusField == null) {
            return;
        }
        boolean collapse = statusCollapsedNow();
        try {
            if (forceHideStatusField == null) {
                Class<?> type = Class.forName(
                        "com.android.wm.shell.windowdecor.CaptionGlobalState", false, loader);
                forceHideStatusField = type.getDeclaredField("FORCE_HIDE_STATUS_BAR_ON_DEFAULT_DISPLAY");
                forceHideStatusField.setAccessible(true);
            }
            boolean current = forceHideStatusField.getBoolean(null);
            if (collapse) {
                if (!current) {
                    forceHideStatusField.setBoolean(null, true);
                    forcedStatusHide = true;
                    if (!loggedDesktopFlag) {
                        loggedDesktopFlag = true;
                        XposedBridge.log(TAG + ": desktop status flag on");
                    }
                }
            } else if (forcedStatusHide) {
                forceHideStatusField.setBoolean(null, false);
                forcedStatusHide = false;
                XposedBridge.log(TAG + ": desktop status flag off");
            }
        } catch (Throwable error) {
            if (!loggedDesktopFlag) {
                loggedDesktopFlag = true;
                XposedBridge.log(TAG + ": desktop status flag failed: " + error);
            }
        }
    }

    private static void clearRectTop(Object rect, boolean typing) {
        int value = SysUiHelpers.clearRectTop(rect);
        if (value <= 0) {
            return;
        }
        if (typing) {
            if (!loggedTypingTop) {
                loggedTypingTop = true;
                XposedBridge.log(TAG + ": typing status inset dropped " + value + "px");
            }
        } else if (!loggedDesktopInset) {
            loggedDesktopInset = true;
            XposedBridge.log(TAG + ": desktop status inset dropped " + value + "px");
        }
    }

    private static boolean statusCollapsedNow() {
        if (insetWatching) {
            return collapseStatus;
        }
        Context context = anyContext();
        if (context != null) {
            collapseStatus = readStatusInset(context);
        }
        return collapseStatus;
    }

    private static Context anyContext() {
        if (systemUiContext != null) {
            return systemUiContext;
        }
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object app = thread.getMethod("currentApplication").invoke(null);
            if (app instanceof Context) {
                return (Context) app;
            }
            Object current = thread.getMethod("currentActivityThread").invoke(null);
            if (current != null) {
                Object system = current.getClass().getMethod("getSystemContext").invoke(current);
                if (system instanceof Context) {
                    return (Context) system;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static void hookDesktopDrop(ClassLoader loader) {
        try {
            Class<?> type = Class.forName(
                    "com.android.wm.shell.desktopmode.DesktopModeVisualIndicator", false, loader);
            int hooked = 0;
            for (Method method : type.getDeclaredMethods()) {
                if ("calculateIndicatorType".equals(method.getName())) {
                    XposedBridge.hookMethod(method, MAXIMIZE_INSTEAD_OF_EXIT);
                    hooked++;
                } else if ("calculateFullscreenRegion".equals(method.getName())) {
                    XposedBridge.hookMethod(method, CLEAR_FULLSCREEN_REGION);
                    hooked++;
                }
            }
            XposedBridge.log(TAG + ": desktop drop hooks " + hooked);
        } catch (Throwable error) {
            if (!loggedIndicatorMiss) {
                loggedIndicatorMiss = true;
                XposedBridge.log(TAG + ": could not hook desktop drop: " + error);
            }
        }
    }

    /**
     * Suppresses WM Shell DragAndDropController (DropTargetLayout / DropResolverActivity)
     * during DeX+ Desktop external drags while preserving global View.DRAG_FLAG_GLOBAL
     * delivery to external target application windows.
     */
    private static void hookDesktopDragOverlaySuppression(ClassLoader loader) {
        try {
            Class<?> controllerClass = XposedHelpers.findClassIfExists(
                    "com.android.wm.shell.draganddrop.DragAndDropController", loader);
            if (controllerClass == null) {
                return;
            }
            XposedBridge.hookAllMethods(controllerClass, "onDrag", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 2
                            || !(param.args[1] instanceof DragEvent)) {
                        return;
                    }
                    DragEvent event = (DragEvent) param.args[1];
                    ClipDescription desc = event.getClipDescription();
                    if (desc == null) {
                        return;
                    }
                    PersistableBundle extras = desc.getExtras();
                    if (extras == null || !extras.getBoolean("dexplus_desktop_drag", false)) {
                        return;
                    }
                    ModConfig.ensureInitialized(systemUiContext);
                    if (!ModConfig.isModuleEnabled(systemUiContext)) {
                        return;
                    }
                    param.setResult(Boolean.FALSE);
                }
            });
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook DragAndDropController.onDrag: " + error);
        }
    }

    private static void hookCaptionButtons(ClassLoader loader) {
        try {
            Class<?> listener = Class.forName(
                    "com.android.wm.shell.windowdecor.DesktopModeTouchEventListener", false, loader);
            int hooked = 0;
            for (Method method : listener.getDeclaredMethods()) {
                if (method.getParameterTypes().length != 1) {
                    continue;
                }
                if ("onClick".equals(method.getName())) {
                    XposedBridge.hookMethod(method, MAXIMIZE_ON_CLICK);
                    hooked++;
                } else if ("onLongClick".equals(method.getName())) {
                    XposedBridge.hookMethod(method, LONG_PRESS_FULLSCREEN);
                    hooked++;
                }
            }
            for (Method method : listener.getDeclaredMethods()) {
                if ("handleMotionEvent".equals(method.getName())
                        && method.getParameterTypes().length == 2) {
                    XposedBridge.hookMethod(method, MAXIMIZED_DRAG_RESTORE);
                    hooked++;
                }
            }
            XposedBridge.log(TAG + ": caption hooks " + hooked);
            Class<?> immersive = Class.forName(
                    "com.android.wm.shell.desktopmode.DesktopImmersiveController", false, loader);
            for (Method method : immersive.getDeclaredMethods()) {
                String name = method.getName();
                int paramCount = method.getParameterTypes().length;
                if ("moveTaskToImmersive".equals(name) && paramCount == 1) {
                    XposedBridge.hookMethod(method, MARK_IMMERSIVE_ENTER);
                } else if (("moveTaskToNonImmersive".equals(name)
                        || "exitImmersiveIfApplicable".equals(name))
                        && paramCount >= 1) {
                    XposedBridge.hookMethod(method, CLEAR_PENDING_IMMERSIVE);
                } else if ("onTransitionReady".equals(name) && paramCount == 4) {
                    XposedBridge.hookMethod(method, CLEAR_TRANSITION_IMMERSIVE);
                }
            }
            hookImmersiveRepoAndResizeSync(loader);
            Class<?> transaction = Class.forName(
                    "android.window.WindowContainerTransaction", false, loader);
            for (Method method : transaction.getDeclaredMethods()) {
                if ("setBounds".equals(method.getName()) && method.getParameterTypes().length == 2) {
                    XposedBridge.hookMethod(method, FORCE_IMMERSIVE_BOUNDS);
                }
            }
        } catch (Throwable error) {
            if (!loggedCaptionMiss) {
                loggedCaptionMiss = true;
                XposedBridge.log(TAG + ": could not hook caption buttons: " + error);
            }
        }
    }

    private static final ThreadLocal<Boolean> CLEARED_STATUS_HIDE = new ThreadLocal<Boolean>();

    /**
     * Hiding the status bar makes a full-size window fail the shell's maximized
     * check, and it also refuses caption drags on windows it does consider
     * maximized. Clear that flag for the duration of the gesture so a drag past
     * the touch slop restores the window and keeps moving it.
     */
    private static final XC_MethodHook MAXIMIZED_DRAG_RESTORE = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            MotionEvent event = motionEvent(param.args);
            View view = param.args != null && param.args.length > 0 && param.args[0] instanceof View
                    ? (View) param.args[0] : null;
            if (event == null || view == null
                    || !modificationsOnForDisplay(view, SysUiHelpers.getViewDisplayId(view))
                    || captionControl(view)
                    || touchOnCaptionButton(view, event)
                    || blockDragForImmersive(param.thisObject)) {
                return;
            }
            if (clearStatusHideForDrag()) {
                CLEARED_STATUS_HIDE.set(Boolean.TRUE);
            }
            if (event.getActionMasked() != MotionEvent.ACTION_MOVE) {
                return;
            }
            try {
                if (!XposedHelpers.getBooleanField(param.thisObject, "mDragMaximizeTaskAllowed")
                        || XposedHelpers.getBooleanField(param.thisObject, "mIsRestoreAnimRunning")) {
                    return;
                }
                Point down = (Point) XposedHelpers.getObjectField(param.thisObject, "mInputDownPoint");
                if (down == null) {
                    return;
                }
                int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
                float dx = event.getRawX() - down.x;
                float dy = event.getRawY() - down.y;
                if (Math.hypot(dx, dy) <= slop) {
                    return;
                }
                // Samsung compares rawY - down.y against down.y itself. Using
                // rawY - slop as the origin only works near the screen edge.
                // Once the real drag passes slop, put the comparison origin
                // above the display. The restore animation uses the real event.
                down.y = -slop - 2;
            } catch (Throwable ignored) {}
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (Boolean.TRUE.equals(CLEARED_STATUS_HIDE.get())) {
                CLEARED_STATUS_HIDE.remove();
                restoreStatusHide();
            }
            MotionEvent event = motionEvent(param.args);
            if (event == null || event.getActionMasked() != MotionEvent.ACTION_DOWN) {
                return;
            }
            View view = param.args != null && param.args.length > 0 && param.args[0] instanceof View
                    ? (View) param.args[0] : null;
            if (view == null
                    || !modificationsOnForDisplay(view, SysUiHelpers.getViewDisplayId(view))
                    || captionControl(view)
                    || touchOnCaptionButton(view, event)
                    || blockDragForImmersive(param.thisObject)) {
                return;
            }
            try {
                if (!listenerTaskMaximized(param.thisObject)) {
                    return;
                }
                Point down = (Point) XposedHelpers.getObjectField(param.thisObject, "mInputDownPoint");
                if (down != null) {
                    down.set((int) event.getRawX(), (int) event.getRawY());
                }
                XposedHelpers.setBooleanField(param.thisObject, "mIsRestoreAnimRunning", false);
                XposedHelpers.setBooleanField(param.thisObject, "mDragMaximizeTaskAllowed", true);
                Object positioner = XposedHelpers.getObjectField(param.thisObject, "mTaskPositioner");
                if (positioner != null) {
                    XposedHelpers.callMethod(positioner, "updateRestoreAnimationMotionEvent", event);
                }
                if (!loggedDragRestore) {
                    loggedDragRestore = true;
                    XposedBridge.log(TAG + ": maximized windows restore when the title bar is dragged");
                }
            } catch (Throwable ignored) {}
        }
    };

    private static final long PENDING_IMMERSIVE_WINDOW_MS = 2000L;
    private static final ThreadLocal<Object> ENTERING_DECOR = new ThreadLocal<Object>();
    private static final ThreadLocal<Integer> ENTERING_TASK_ID = new ThreadLocal<Integer>();
    private static final ThreadLocal<Boolean> IMMERSIVE_WCT_BUILT = new ThreadLocal<Boolean>();
    private static final ThreadLocal<Object[]> TOGGLE_RESIZE_CTX = new ThreadLocal<Object[]>();
    private static final ConcurrentHashMap<Integer, Long> PENDING_IMMERSIVE_ENTER_UNTIL =
            new ConcurrentHashMap<Integer, Long>();
    private static final ConcurrentHashMap<Integer, Long> IMMERSIVE_GUARD_UNTIL =
            new ConcurrentHashMap<Integer, Long>();
    private static final ConcurrentHashMap<Integer, WeakReference<Object>> DECOR_BY_TASK_ID =
            new ConcurrentHashMap<Integer, WeakReference<Object>>();

    private static final XC_MethodHook MARK_IMMERSIVE_ENTER = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ModConfig.isModuleEnabled(systemUiContext)) {
                return;
            }
            Object task = (param.args != null && param.args.length > 0) ? param.args[0] : null;
            int taskId = taskIdFromTask(task);
            markPendingImmersiveEnter(taskId);
            ENTERING_IMMERSIVE.set(Boolean.TRUE);
            ENTERING_TASK_ID.set(taskId > 0 ? Integer.valueOf(taskId) : null);
            IMMERSIVE_BOUNDS.set(displayBounds(param.thisObject, task));
            setTaskFullImmersive(param.thisObject, task, true);
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            ENTERING_IMMERSIVE.remove();
            ENTERING_TASK_ID.remove();
            IMMERSIVE_BOUNDS.remove();
        }
    };

    private static final XC_MethodHook CLEAR_PENDING_IMMERSIVE = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (param.args == null) {
                return;
            }
            for (Object arg : param.args) {
                int taskId = taskIdFromTask(arg);
                if (taskId > 0) {
                    clearPendingImmersiveEnter(taskId);
                }
            }
        }
    };

    private static final XC_MethodHook CLEAR_TRANSITION_IMMERSIVE = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (param.args == null || param.args.length < 2 || param.args[1] == null) {
                return;
            }
            try {
                Object changesObj = XposedHelpers.callMethod(param.args[1], "getChanges");
                if (!(changesObj instanceof List<?>)) {
                    return;
                }
                for (Object change : (List<?>) changesObj) {
                    if (change == null) {
                        continue;
                    }
                    Object info = XposedHelpers.callMethod(change, "getTaskInfo");
                    int taskId = taskIdFromTask(info);
                    if (taskId > 0) {
                        clearPendingImmersiveEnter(taskId);
                    }
                }
            } catch (Throwable ignored) {}
        }
    };

    /**
     * An empty bounds change is resolved as a maximized window. Immersive needs the
     * full display rectangle and the force-immersive flag, or it settles maximized.
     */
    private static final XC_MethodHook FORCE_IMMERSIVE_BOUNDS = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            Rect full = IMMERSIVE_BOUNDS.get();
            if (full == null || param.args == null || param.args.length < 2 || !(param.args[1] instanceof Rect)) {
                return;
            }
            Rect requested = (Rect) param.args[1];
            if (requested.isEmpty()) {
                requested.set(full);
            }
            IMMERSIVE_WCT_BUILT.set(Boolean.TRUE);
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!Boolean.TRUE.equals(ENTERING_IMMERSIVE.get()) || param.args == null || param.args.length == 0) {
                return;
            }
            try {
                XposedHelpers.callMethod(param.thisObject, "setForceImmersiveChange", param.args[0]);
            } catch (Throwable ignored) {}
            Object decor = ENTERING_DECOR.get();
            if (decor == null) {
                Integer tid = ENTERING_TASK_ID.get();
                if (tid != null) {
                    decor = cachedDecorForTask(tid.intValue());
                }
            }
            removeCaptionInsets(decor, param.thisObject);
        }
    };

    private static void hookImmersiveRepoAndResizeSync(ClassLoader loader) {
        try {
            Class<?> repo = Class.forName(
                    "com.android.wm.shell.desktopmode.data.DesktopRepository", false, loader);
            XC_MethodHook guardImmersiveReset = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 3) {
                        return;
                    }
                    if (!(param.args[1] instanceof Integer) || !(param.args[2] instanceof Boolean)) {
                        return;
                    }
                    int taskId = ((Integer) param.args[1]).intValue();
                    boolean immersive = ((Boolean) param.args[2]).booleanValue();
                    if (!immersive && isPendingImmersiveEnter(taskId)) {
                        param.setResult(null);
                    }
                }
            };
            for (Method method : repo.getDeclaredMethods()) {
                String name = method.getName();
                if (("setTaskInFullImmersiveState".equals(name)
                        || "setTaskInFullImmersiveStateInDesk".equals(name))
                        && method.getParameterTypes().length == 3) {
                    XposedBridge.hookMethod(method, guardImmersiveReset);
                }
            }
        } catch (Throwable ignored) {}

        try {
            Class<?> windowDecor = Class.forName(
                    "com.android.wm.shell.windowdecor.WindowDecoration", false, loader);
            for (Method method : windowDecor.getDeclaredMethods()) {
                if ("updateCaptionInsets".equals(method.getName())
                        && method.getParameterTypes().length >= 1) {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            Object taskInfo = field(param.thisObject, "mTaskInfo");
                            int taskId = taskIdFromTask(taskInfo);
                            if (taskId > 0) {
                                cacheDecorForTask(taskId, param.thisObject);
                                if (isPendingImmersiveEnter(taskId)
                                        && param.args != null && param.args.length > 0 && param.args[0] != null) {
                                    try {
                                        XposedHelpers.setBooleanField(param.args[0], "mIsInsetSource", false);
                                    } catch (Throwable ignored) {}
                                }
                            }
                        }
                    });
                }
            }
        } catch (Throwable ignored) {}

        try {
            Class<?> tasksController = Class.forName(
                    "com.android.wm.shell.desktopmode.DesktopTasksController", false, loader);
            for (Method method : tasksController.getDeclaredMethods()) {
                if ("toggleDesktopTaskSize".equals(method.getName())
                        && method.getParameterTypes().length == 2) {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!ModConfig.isModuleEnabled(systemUiContext)) {
                                return;
                            }
                            Object task = (param.args != null && param.args.length > 0) ? param.args[0] : null;
                            TOGGLE_RESIZE_CTX.set(new Object[]{param.thisObject, task});
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            TOGGLE_RESIZE_CTX.remove();
                        }
                    });
                }
            }
            Class<?> toggleHandler = Class.forName(
                    "com.android.wm.shell.desktopmode.ToggleResizeDesktopTaskTransitionHandler", false, loader);
            for (Method method : toggleHandler.getDeclaredMethods()) {
                if ("startTransition".equals(method.getName())
                        && method.getParameterTypes().length >= 1) {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            Object[] ctx = TOGGLE_RESIZE_CTX.get();
                            if (ctx == null || param.args == null || param.args.length == 0 || param.args[0] == null) {
                                return;
                            }
                            syncCaptionInsetsForResize(ctx[0], ctx[1], param.args[0]);
                        }
                    });
                }
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Attaches updated captionBar bounding rects to the resize transition WCT so
     * window bounds and caption insets arrive together and Chromium browsers do not
     * bounce AppHeader misalignment and exit HTML5 fullscreen.
     */
    private static void syncCaptionInsetsForResize(Object tasksController, Object task, Object wct) {
        if (tasksController == null || task == null || wct == null) {
            return;
        }
        try {
            int taskId = taskIdFromTask(task);
            if (taskId <= 0 || isPendingImmersiveEnter(taskId)) {
                return;
            }
            Object token = field(task, "token");
            if (token == null) {
                return;
            }
            Object binder = XposedHelpers.callMethod(token, "asBinder");
            Object changesObj = XposedHelpers.callMethod(wct, "getChanges");
            if (!(changesObj instanceof Map<?, ?>)) {
                return;
            }
            Object change = ((Map<?, ?>) changesObj).get(binder);
            if (change == null) {
                return;
            }
            Object cfg = XposedHelpers.callMethod(change, "getConfiguration");
            Object winCfg = cfg == null ? null : field(cfg, "windowConfiguration");
            Rect targetBounds = winCfg == null ? null : (Rect) XposedHelpers.callMethod(winCfg, "getBounds");
            if (targetBounds == null || targetBounds.isEmpty()) {
                return;
            }
            Object decor = resolveDecorForResize(tasksController, taskId);
            if (decor == null) {
                return;
            }
            Object oldInsets = XposedHelpers.getObjectField(decor, "mWindowDecorationInsets");
            if (oldInsets == null || !XposedHelpers.getBooleanField(oldInsets, "shouldAddCaptionInset")) {
                return;
            }
            Object oldFrame = XposedHelpers.getObjectField(oldInsets, "frame");
            if (oldFrame == null || !oldFrame.getClass().getName().endsWith("$Relative")) {
                return;
            }
            int captionH = ((Integer) XposedHelpers.callMethod(oldFrame, "getHeight")).intValue();
            if (captionH <= 0) {
                return;
            }
            List<Rect> newRects = shiftCaptionBoundingRects(oldInsets, task, targetBounds.width());
            if (newRects == null) {
                return;
            }
            Object owner = XposedHelpers.getObjectField(oldInsets, "owner");
            int flags = XposedHelpers.getIntField(oldInsets, "flags");
            boolean shouldSetAppBounds = XposedHelpers.getObjectField(oldInsets, "appBoundsExclusion") != null;
            Rect captionRect = new Rect(0, 0, targetBounds.width(), captionH);
            Rect exclusionRect = shouldSetAppBounds ? new Rect(targetBounds) : null;
            Constructor<?> ctor = windowDecorInsetsCtor;
            if (ctor == null) {
                ctor = oldInsets.getClass().getConstructor(
                        token.getClass(),
                        Binder.class,
                        Rect.class,
                        Rect.class,
                        List.class,
                        int.class,
                        boolean.class,
                        boolean.class);
                windowDecorInsetsCtor = ctor;
            }
            Object newInsets = ctor.newInstance(
                    token, owner, captionRect, exclusionRect, newRects,
                    Integer.valueOf(flags), Boolean.TRUE, Boolean.valueOf(shouldSetAppBounds));
            XposedHelpers.setObjectField(decor, "mWindowDecorationInsets", newInsets);
            XposedHelpers.callMethod(newInsets, "update", wct);
        } catch (Throwable ignored) {}
    }

    private static Object resolveDecorForResize(Object tasksController, int taskId) {
        Object snapHandler = field(tasksController, "snapEventHandler");
        Object decors = snapHandler == null ? null : field(snapHandler, "mWindowDecorByTaskId");
        if (decors instanceof SparseArray<?>) {
            Object raw = ((SparseArray<?>) decors).get(taskId);
            if (raw != null) {
                return unwrapWindowDecor(raw);
            }
        }
        return cachedDecorForTask(taskId);
    }

    private static List<Rect> shiftCaptionBoundingRects(Object oldInsets, Object task, int newWidth) {
        Object rawList = XposedHelpers.getObjectField(oldInsets, "boundingRects");
        if (!(rawList instanceof List<?>)) {
            return null;
        }
        List<?> oldList = (List<?>) rawList;
        int oldWidth = 0;
        for (Object item : oldList) {
            if (item instanceof Rect && ((Rect) item).right > oldWidth) {
                oldWidth = ((Rect) item).right;
            }
        }
        if (oldWidth <= 0) {
            try {
                Object cfg = field(task, "configuration");
                Object winCfg = cfg == null ? null : field(cfg, "windowConfiguration");
                Rect b = winCfg == null ? null : (Rect) XposedHelpers.callMethod(winCfg, "getBounds");
                if (b != null) {
                    oldWidth = b.width();
                }
            } catch (Throwable ignored) {}
        }
        if (oldWidth <= 0 || oldWidth == newWidth) {
            return null;
        }
        int deltaW = newWidth - oldWidth;
        ArrayList<Rect> shifted = new ArrayList<Rect>(oldList.size());
        for (Object item : oldList) {
            if (!(item instanceof Rect)) {
                continue;
            }
            Rect r = (Rect) item;
            if (r.left > 0 && r.left >= oldWidth / 3) {
                shifted.add(new Rect(r.left + deltaW, r.top, r.right + deltaW, r.bottom));
            } else {
                shifted.add(new Rect(r));
            }
        }
        return shifted;
    }

    private static void markPendingImmersiveEnter(int taskId) {
        if (taskId > 0) {
            PENDING_IMMERSIVE_ENTER_UNTIL.put(
                    Integer.valueOf(taskId),
                    Long.valueOf(SystemClock.elapsedRealtime() + PENDING_IMMERSIVE_WINDOW_MS));
        }
    }

    private static void clearPendingImmersiveEnter(int taskId) {
        if (taskId > 0) {
            PENDING_IMMERSIVE_ENTER_UNTIL.remove(Integer.valueOf(taskId));
        }
    }

    private static boolean isPendingImmersiveEnter(int taskId) {
        if (taskId <= 0) {
            return false;
        }
        Integer key = Integer.valueOf(taskId);
        Long until = PENDING_IMMERSIVE_ENTER_UNTIL.get(key);
        if (until == null) {
            return false;
        }
        if (SystemClock.elapsedRealtime() <= until.longValue()) {
            return true;
        }
        PENDING_IMMERSIVE_ENTER_UNTIL.remove(key, until);
        return false;
    }

    private static int taskIdFromTask(Object task) {
        if (task == null) {
            return -1;
        }
        try {
            return task.getClass().getField("taskId").getInt(task);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static void cacheDecorForTask(int taskId, Object decor) {
        if (taskId > 0 && decor != null) {
            DECOR_BY_TASK_ID.put(Integer.valueOf(taskId), new WeakReference<Object>(decor));
        }
    }

    private static Object cachedDecorForTask(int taskId) {
        if (taskId <= 0) {
            return null;
        }
        WeakReference<Object> ref = DECOR_BY_TASK_ID.get(Integer.valueOf(taskId));
        return ref == null ? null : unwrapWindowDecor(ref.get());
    }

    private static Rect displayBounds(Object controller, Object task) {
        try {
            Object host = unwrapWindowDecor(controller);
            int displayId = task == null ? 0 : task.getClass().getField("displayId").getInt(task);
            Object displayController = field(host, "displayController");
            if (displayController == null) {
                displayController = field(host, "mDisplayController");
            }
            if (displayController == null) {
                return null;
            }
            Object layout = XposedHelpers.callMethod(displayController, "getDisplayLayout", displayId);
            if (layout == null) {
                return null;
            }
            int width = readLayoutDim(layout, "mWidth", "width");
            int height = readLayoutDim(layout, "mHeight", "height");
            if (width <= 0 || height <= 0) {
                return null;
            }
            return new Rect(0, 0, width, height);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int readLayoutDim(Object layout, String fieldName, String methodName) {
        try {
            Field f = XposedHelpers.findFieldIfExists(layout.getClass(), fieldName);
            if (f != null) {
                return f.getInt(layout);
            }
        } catch (Throwable ignored) {}
        try {
            Object val = XposedHelpers.callMethod(layout, methodName);
            if (val instanceof Integer) {
                return ((Integer) val).intValue();
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private static void setTaskFullImmersive(Object owner, Object task, boolean immersive) {
        if (owner == null || task == null) {
            return;
        }
        try {
            Object host = unwrapWindowDecor(owner);
            Object repos = field(host, "desktopUserRepositories");
            if (repos == null) {
                repos = field(host, "mDesktopUserRepositories");
            }
            if (repos == null) {
                return;
            }
            int displayId = task.getClass().getField("displayId").getInt(task);
            int taskId = task.getClass().getField("taskId").getInt(task);
            Object repo = null;
            try {
                int userId = task.getClass().getField("userId").getInt(task);
                repo = XposedHelpers.callMethod(repos, "getProfile", Integer.valueOf(userId));
            } catch (Throwable ignored) {}
            if (repo == null) {
                repo = XposedHelpers.callMethod(repos, "getCurrent");
            }
            if (repo != null) {
                XposedHelpers.callMethod(repo, "setTaskInFullImmersiveState",
                        Integer.valueOf(displayId), Integer.valueOf(taskId), Boolean.valueOf(immersive));
            }
        } catch (Throwable ignored) {}
    }

    private static void removeCaptionInsets(Object decor, Object wct) {
        if (decor == null || wct == null) {
            return;
        }
        Object target = unwrapWindowDecor(decor);
        try {
            Object insets = XposedHelpers.getObjectField(target, "mWindowDecorationInsets");
            if (insets != null) {
                XposedHelpers.callMethod(insets, "remove", wct);
                XposedHelpers.setObjectField(target, "mWindowDecorationInsets", null);
            }
        } catch (Throwable ignored) {}
    }

    private static Object unwrapWindowDecor(Object decor) {
        if (decor == null) {
            return null;
        }
        Object inner = field(decor, "desktopWindowDecor");
        if (inner != null) {
            return inner;
        }
        inner = field(decor, "defaultWindowDecor");
        if (inner != null) {
            return inner;
        }
        return decor;
    }

    private static boolean clearStatusHideForDrag() {
        try {
            if (forceHideStatusField == null) {
                syncDesktopStatusHide();
            }
            if (forceHideStatusField != null && forceHideStatusField.getBoolean(null)) {
                forceHideStatusField.setBoolean(null, false);
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static void restoreStatusHide() {
        try {
            if (forceHideStatusField != null && statusCollapsedNow()) {
                forceHideStatusField.setBoolean(null, true);
            }
        } catch (Throwable ignored) {}
    }

    private static MotionEvent motionEvent(Object[] args) {
        if (args == null) {
            return null;
        }
        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof MotionEvent) {
                return (MotionEvent) args[i];
            }
        }
        return null;
    }

    private static boolean listenerTaskMaximized(Object listener) {
        Object finder = XposedHelpers.getObjectField(listener, "mWindowDecorationFinder");
        int taskId = XposedHelpers.getIntField(listener, "mTaskId");
        if (!(finder instanceof java.util.function.Function)) {
            return false;
        }
        Object decor = ((java.util.function.Function) finder).apply(Integer.valueOf(taskId));
        if (decor == null) {
            return false;
        }
        Object maximized = XposedHelpers.callMethod(decor, "isTaskMaximized");
        return Boolean.TRUE.equals(maximized);
    }

    private static final XC_MethodHook MAXIMIZE_ON_CLICK = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            View view = captionView(param.args);
            if (view == null
                    || view.getId() != sysUiId(view.getContext(), IDX_MAXIMIZE_BUTTON)
                    || !modificationsOnForDisplay(view, SysUiHelpers.getViewDisplayId(view))) {
                return;
            }
            try {
                if (!enterDesktopMaximize(param.thisObject)) {
                    return;
                }
                param.setResult(null);
                if (!loggedCaption) {
                    loggedCaption = true;
                    XposedBridge.log(TAG + ": maximize click stays inside DeX");
                }
            } catch (Throwable ignored) {}
        }
    };

    private static final XC_MethodHook LONG_PRESS_FULLSCREEN = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            View view = captionView(param.args);
            if (view == null || !modificationsOnForDisplay(view, SysUiHelpers.getViewDisplayId(view))) {
                return;
            }
            Context ctx = view.getContext();
            if (!ModConfig.getBoolean(ctx, ModConfig.KEY_HOLD_MAXIMIZE_FULLSCREEN, true)) {
                return;
            }
            int id = view.getId();
            if (id != sysUiId(ctx, IDX_MAXIMIZE_BUTTON)
                    && id != sysUiId(ctx, IDX_TOGGLE_FREEFORM)) {
                return;
            }
            try {
                if (!enterImmersive(param.thisObject)) {
                    return;
                }
                param.setResult(Boolean.TRUE);
                if (!loggedImmersive) {
                    loggedImmersive = true;
                    XposedBridge.log(TAG + ": long press toggles fullscreen inside DeX");
                }
            } catch (Throwable ignored) {}
        }
    };

    private static View captionView(Object[] args) {
        if (args == null || args.length == 0 || !(args[0] instanceof View)) {
            return null;
        }
        return (View) args[0];
    }

    private static boolean enterDesktopMaximize(Object listener) throws Exception {
        Object taskId = field(listener, "mTaskId");
        Object actions = field(listener, "mWindowDecorationActions");
        if (!(taskId instanceof Integer) || actions == null) {
            return false;
        }
        ClassLoader loader = listener.getClass().getClassLoader();
        Object source = enumValue(loader,
                "com.android.wm.shell.desktopmode.common.ToggleTaskSizeInteraction$AmbiguousSource",
                "HEADER_BUTTON");
        Object input = enumValue(loader,
                "com.android.wm.shell.desktopmode.DesktopModeEventLogger$Companion$InputMethod",
                "UNKNOWN", "TOUCH", "MOUSE");
        Method maximize = null;
        Class<?> type = actions.getClass();
        while (type != null && maximize == null) {
            for (Method method : type.getDeclaredMethods()) {
                Class<?>[] params = method.getParameterTypes();
                if ("onMaximizeOrRestore".equals(method.getName())
                        && params.length == 3
                        && params[0] == int.class) {
                    maximize = method;
                    break;
                }
            }
            type = type.getSuperclass();
        }
        if (maximize == null || source == null) {
            return false;
        }
        maximize.setAccessible(true);
        maximize.invoke(actions, taskId, source, input);
        return true;
    }

    private static boolean enterImmersive(Object listener) throws Exception {
        Object taskId = field(listener, "mTaskId");
        Object finder = field(listener, "mWindowDecorationFinder");
        Object actions = field(listener, "mWindowDecorationActions");
        if (!(taskId instanceof Integer) || finder == null || actions == null) {
            return false;
        }
        Object decor = finder.getClass().getMethod("apply", Object.class).invoke(finder, taskId);
        if (decor == null) {
            return false;
        }
        Object task = decor.getClass().getMethod("getTaskInfo").invoke(decor);
        if (task == null) {
            return false;
        }
        Method immersive = null;
        Class<?> type = actions.getClass();
        while (type != null && immersive == null) {
            for (Method method : type.getDeclaredMethods()) {
                if ("onImmersiveOrRestore".equals(method.getName())
                        && method.getParameterTypes().length == 1) {
                    immersive = method;
                    break;
                }
            }
            type = type.getSuperclass();
        }
        if (immersive == null) {
            return false;
        }
        immersive.setAccessible(true);
        int tid = ((Integer) taskId).intValue();
        boolean alreadyImmersive = isTaskInFullImmersiveState(decor, (Integer) taskId);
        if (alreadyImmersive) {
            clearPendingImmersiveEnter(tid);
            IMMERSIVE_GUARD_UNTIL.remove((Integer) taskId);
            immersive.invoke(actions, task);
            return true;
        }
        IMMERSIVE_GUARD_UNTIL.put((Integer) taskId,
                Long.valueOf(SystemClock.elapsedRealtime() + 1600L));
        markPendingImmersiveEnter(taskIdFromTask(task));
        ENTERING_DECOR.set(decor);
        IMMERSIVE_WCT_BUILT.remove();
        try {
            immersive.invoke(actions, task);
            if (!Boolean.TRUE.equals(IMMERSIVE_WCT_BUILT.get())) {
                commitImmersive(decor, task);
            } else {
                setTaskFullImmersive(decor, task, true);
            }
        } finally {
            ENTERING_DECOR.remove();
            IMMERSIVE_WCT_BUILT.remove();
        }
        return true;
    }

    private static boolean isTaskInFullImmersiveState(Object decor, Integer taskId) {
        if (decor == null || taskId == null) {
            return false;
        }
        try {
            Object host = unwrapWindowDecor(decor);
            Object repos = field(host, "desktopUserRepositories");
            if (repos == null) {
                repos = field(host, "mDesktopUserRepositories");
            }
            if (repos == null) {
                return false;
            }
            Object repo = XposedHelpers.callMethod(repos, "getCurrent");
            if (repo == null) {
                return false;
            }
            Object immersive = XposedHelpers.callMethod(repo, "isTaskInFullImmersiveState", taskId);
            return Boolean.TRUE.equals(immersive);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Drag-to-restore must not pull an immersive window back down to the maximized size. */
    private static boolean blockDragForImmersive(Object listener) {
        try {
            Object taskIdObj = field(listener, "mTaskId");
            if (!(taskIdObj instanceof Integer)) {
                return false;
            }
            Integer taskId = (Integer) taskIdObj;
            Long guardUntil = IMMERSIVE_GUARD_UNTIL.get(taskId);
            if (guardUntil != null) {
                if (SystemClock.elapsedRealtime() < guardUntil.longValue()) {
                    return true;
                }
                IMMERSIVE_GUARD_UNTIL.remove(taskId, guardUntil);
            }
            Object finder = field(listener, "mWindowDecorationFinder");
            if (finder == null) {
                return false;
            }
            Object decor = finder.getClass().getMethod("apply", Object.class).invoke(finder, taskId);
            return isTaskInFullImmersiveState(decor, taskId);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean touchOnCaptionButton(View view, MotionEvent event) {
        if (view == null || event == null) {
            return false;
        }
        View root = view.getRootView();
        if (root == null) {
            return false;
        }
        Context ctx = root.getContext();
        int x = Math.round(event.getRawX());
        int y = Math.round(event.getRawY());
        int[] indices = new int[] {
                IDX_MAXIMIZE_BUTTON, IDX_TOGGLE_FREEFORM, IDX_TOGGLE_IMMERSIVE, IDX_FULLSCREEN_BUTTON,
                IDX_EXPAND_MENU_BUTTON, IDX_MINIMIZE_WINDOW, IDX_OPEN_MENU_BUTTON, IDX_CLOSE_WINDOW, IDX_APP_ICON
        };
        int[] location = new int[2];
        for (int i = 0; i < indices.length; i++) {
            if (hitVisibleView(root.findViewById(sysUiId(ctx, indices[i])), x, y, location)) {
                return true;
            }
        }
        return hitVisibleView(root.findViewWithTag(PIN_TAG), x, y, location)
                || hitVisibleView(root.findViewWithTag(BACK_TAG), x, y, location);
    }

    private static boolean hitVisibleView(View button, int x, int y, int[] location) {
        if (button == null || button.getVisibility() != View.VISIBLE) {
            return false;
        }
        button.getLocationOnScreen(location);
        return x >= location[0] && x < location[0] + button.getWidth()
                && y >= location[1] && y < location[1] + button.getHeight();
    }

    private static void commitImmersive(Object decor, Object task) {
        try {
            Object target = unwrapWindowDecor(decor);
            setTaskFullImmersive(target, task, true);
            Rect full = displayBounds(target, task);
            if (full == null) {
                full = displayBoundsFromContext(target);
            }
            Object token = field(task, "token");
            Object organizer = field(target, "mTaskOrganizer");
            if (full != null && token != null && organizer != null) {
                Object wct = SysUiHelpers.newWct(decor.getClass().getClassLoader());
                if (wct == null) {
                    return;
                }
                XposedHelpers.callMethod(wct, "setBounds", token, full);
                try {
                    XposedHelpers.callMethod(wct, "setForceImmersiveChange", token);
                } catch (Throwable ignored) {}
                removeCaptionInsets(decor, wct);
                XposedHelpers.callMethod(organizer, "applyTransaction", wct);
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": immersive commit failed: " + error);
        }
    }

    private static Rect displayBoundsFromContext(Object decor) {
        try {
            Context context = (Context) field(decor, "mContext");
            if (context == null) {
                context = systemUiContext;
            }
            if (context == null) {
                return null;
            }
            DisplayMetrics metrics = new DisplayMetrics();
            android.view.WindowManager windowManager =
                    (android.view.WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            windowManager.getDefaultDisplay().getRealMetrics(metrics);
            if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0) {
                return null;
            }
            return new Rect(0, 0, metrics.widthPixels, metrics.heightPixels);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object enumValue(ClassLoader loader, String className, String... names) {
        try {
            Class<?> type = Class.forName(className, false, loader);
            if (!type.isEnum()) {
                return null;
            }
            for (int i = 0; i < names.length; i++) {
                try {
                    @SuppressWarnings({"unchecked", "rawtypes"})
                    Object value = Enum.valueOf((Class) type, names[i]);
                    return value;
                } catch (IllegalArgumentException ignored) {}
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static void hookWindowPin(ClassLoader loader) {
        try {
            Class<?> type = Class.forName(
                    "com.android.wm.shell.windowdecor.DesktopModeWindowDecoration", false, loader);
            int hooked = 0;
            for (Method method : type.getDeclaredMethods()) {
                if ("relayout".equals(method.getName())) {
                    XposedBridge.hookMethod(method, ADD_PIN_BUTTON);
                    hooked++;
                } else if ("close".equals(method.getName()) && method.getParameterTypes().length == 0) {
                    XposedBridge.hookMethod(method, DROP_KEEP_AWAKE_ON_CLOSE);
                    hooked++;
                }
            }
            Class<?> model = Class.forName(
                    "com.android.wm.shell.windowdecor.DesktopModeWindowDecorViewModel", false, loader);
            for (Method method : model.getDeclaredMethods()) {
                if ("onFocusedTaskChanged".equals(method.getName())
                        && method.getParameterTypes().length >= 1) {
                    XposedBridge.hookMethod(method, RAISE_PINS_ON_FOCUS);
                    hooked++;
                } else if ("onTaskToFront".equals(method.getName())
                        && method.getParameterTypes().length >= 1) {
                    XposedBridge.hookMethod(method, RAISE_PINS_ON_FOCUS);
                    hooked++;
                } else if ("onTaskInfoChanged".equals(method.getName())
                        && method.getParameterTypes().length >= 1) {
                    XposedBridge.hookMethod(method, NOTE_TASK_INFO);
                    hooked++;
                } else if ("onTransitionFinished".equals(method.getName())) {
                    XposedBridge.hookMethod(method, RAISE_PINS_AFTER_TRANSITION);
                    hooked++;
                } else if ("onTaskVanished".equals(method.getName())
                        && method.getParameterTypes().length >= 1) {
                    XposedBridge.hookMethod(method, DROP_PIN_ON_VANISH);
                    hooked++;
                }
            }
            Class<?> txnClass = Class.forName(
                    "android.view.SurfaceControl$Transaction", false, loader);
            transactionClass = txnClass;
            Class<?> surfaceClass = Class.forName("android.view.SurfaceControl", false, loader);
            for (Method method : txnClass.getDeclaredMethods()) {
                String name = method.getName();
                Class<?>[] params = method.getParameterTypes();
                if ("apply".equals(name) && params.length == 0) {
                    XposedBridge.hookMethod(method, STAMP_PIN_ON_APPLY);
                    hooked++;
                } else if ("setAlpha".equals(name) && params.length == 2
                        && params[0] == surfaceClass && params[1] == float.class) {
                    XposedBridge.hookMethod(method, GUARD_TASK_ALPHA);
                    hooked++;
                } else if ("setLayer".equals(name) && params.length == 2
                        && params[0] == surfaceClass && params[1] == int.class) {
                    XposedBridge.hookMethod(method, GUARD_PIN_LAYER);
                    hooked++;
                }
            }
            Class<?> captionButton = Class.forName(
                    "com.android.wm.shell.windowdecor.widget.CaptionButton", false, loader);
            for (Method method : captionButton.getDeclaredMethods()) {
                if ("setTaskFocusState".equals(method.getName())) {
                    XposedBridge.hookMethod(method, MATCH_PIN_COLOR);
                    hooked++;
                }
            }
            XposedBridge.log(TAG + ": pin hooks " + hooked);
        } catch (Throwable error) {
            if (!loggedPinMiss) {
                loggedPinMiss = true;
                XposedBridge.log(TAG + ": could not hook window pin: " + error);
            }
        }
    }

    private static final XC_MethodHook MATCH_PIN_COLOR = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            try {
                if (!(param.thisObject instanceof View)) {
                    return;
                }
                View button = (View) param.thisObject;
                if (button.getId() != sysUiId(button.getContext(), IDX_MINIMIZE_WINDOW)
                        || !(button.getParent() instanceof ViewGroup)) {
                    return;
                }
                View pin = findPin((ViewGroup) button.getParent());
                if (pin instanceof ImageView) {
                    matchPinColor(button, (ImageView) pin);
                }
                View back = findTaggedInAncestors(button, BACK_TAG);
                if (back instanceof ImageView) {
                    matchPinColor(button, (ImageView) back);
                }
            } catch (Throwable ignored) {}
        }
    };

    private static final XC_MethodHook ADD_PIN_BUTTON = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            try {
                prepareCaption(param.thisObject);
            } catch (Throwable error) {
                if (!loggedPinMiss) {
                    loggedPinMiss = true;
                    XposedBridge.log(TAG + ": pin button failed: " + error);
                }
            }
        }
    };

    private static final XC_MethodHook RAISE_PINS_ON_FOCUS = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (param.args == null || param.args.length == 0) {
                return;
            }
            try {
                boolean pinnedFocused = noteFront(param.args[0]);
                if (hasWindowAlphas) {
                    restampWindowAlphas();
                }
                if (!hasPinnedTasks) {
                    return;
                }
                if (pinnedFocused) {
                    refreshPinnedSurfaces();
                }
                raisePinned();
            } catch (Throwable ignored) {}
        }
    };

    private static final XC_MethodHook NOTE_TASK_INFO = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (param.args == null || param.args.length == 0) {
                return;
            }
            Integer id = taskId(param.args[0]);
            if (id == null) {
                return;
            }
            TaskChrome chrome = TASK_CHROME.get(id);
            if (chrome != null) {
                chrome.info = param.args[0];
            }
            if (!KEEP_AWAKE_IDS.isEmpty() && KEEP_AWAKE_IDS.contains(id)) {
                syncKeepAwakeWakeLock(systemUiContext);
            }
        }
    };

    private static final XC_MethodHook DROP_KEEP_AWAKE_ON_CLOSE = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (param.thisObject == null) {
                return;
            }
            Integer id = taskId(field(param.thisObject, "mTaskInfo"));
            if (id == null) {
                return;
            }
            TaskChrome existing = TASK_CHROME.get(id);
            if (existing != null && existing.host == param.thisObject) {
                cleanupTaskState(id, existing);
            } else if (KEEP_AWAKE_IDS.remove(id)) {
                syncKeepAwakeWakeLock(systemUiContext);
            }
        }
    };

    private static void cleanupTaskState(Integer id, TaskChrome removedHint) {
        if (id == null) {
            return;
        }
        boolean wasPinned = PINNED_IDS.remove(id);
        boolean wasKeepAwake = KEEP_AWAKE_IDS.remove(id);
        TaskChrome removed = removedHint != null
                ? (TASK_CHROME.remove(id, removedHint) ? removedHint : null)
                : TASK_CHROME.remove(id);
        if (removed != null && removed.task != null) {
            SURFACE_TO_TASK.remove(removed.task, removed);
        }
        WINDOW_ALPHA.remove(id);
        hasWindowAlphas = !WINDOW_ALPHA.isEmpty();
        ALPHA_MANUAL.remove(id);
        LAST_FREEFORM_BOUNDS.remove(id);
        DECOR_BY_TASK_ID.remove(id);
        CLEARED_ALWAYS_ON_TOP.remove(id);
        CLIENT_FULLSCREEN_TASKS.remove(id);
        IMMERSIVE_GUARD_UNTIL.remove(id);
        PENDING_IMMERSIVE_ENTER_UNTIL.remove(id);
        if (wasPinned) {
            refreshPinnedSurfaces();
        }
        if (wasKeepAwake) {
            syncKeepAwakeWakeLock(systemUiContext);
        }
        if (hasPinnedTasks) {
            applyPinOrder();
        }
    }

    private static final XC_MethodHook RAISE_PINS_AFTER_TRANSITION = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (hasWindowAlphas) {
                restampWindowAlphas();
            }
            if (!hasPinnedTasks) {
                return;
            }
            raisePinned();
        }
    };

    private static final XC_MethodHook GUARD_TASK_ALPHA = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!hasWindowAlphas
                    || Boolean.TRUE.equals(PIN_STAMPING.get())
                    || param.args == null || param.args.length < 2
                    || param.args[0] == null) {
                return;
            }
            TaskChrome chrome = SURFACE_TO_TASK.get(param.args[0]);
            if (chrome == null) {
                return;
            }
            Float target = WINDOW_ALPHA.get(Integer.valueOf(chrome.id));
            if (target != null) {
                param.args[1] = target;
            }
        }
    };

    private static final XC_MethodHook GUARD_PIN_LAYER = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!hasPinnedTasks
                    || Boolean.TRUE.equals(PIN_STAMPING.get())
                    || param.args == null || param.args.length < 2
                    || param.args[0] == null) {
                return;
            }
            TaskChrome chrome = SURFACE_TO_TASK.get(param.args[0]);
            if (chrome == null) {
                return;
            }
            Integer id = Integer.valueOf(chrome.id);
            Integer pinnedLayer = PINNED_TASK_LAYERS.get(id);
            if (pinnedLayer != null) {
                param.args[1] = pinnedLayer;
            } else if (PINNED_IDS.contains(id)) {
                param.args[1] = PIN_LEVELS[0];
            } else if (param.args[1] instanceof Integer && ((Integer) param.args[1]).intValue() >= 1000000) {
                // Keep dragged/elevated unpinned tasks strictly below pinned windows (1000000+)
                // while still staying above all other unpinned tasks.
                param.args[1] = Integer.valueOf(999999);
            }
        }
    };

    private static final XC_MethodHook STAMP_PIN_ON_APPLY = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!hasPinnedTasks) {
                return;
            }
            PinnedSnapshot snap = pinnedSnapshot;
            if (snap.surfaces.length == 0
                    || Boolean.TRUE.equals(PIN_STAMPING.get())
                    || Boolean.TRUE.equals(SKIP_PIN_STAMP_THREAD.get())) {
                return;
            }
            if (!ensureRelativeLayer(param.thisObject) || layerMethod == null) {
                return;
            }
            PIN_STAMPING.set(Boolean.TRUE);
            try {
                for (int i = 0; i < snap.surfaces.length; i++) {
                    Object surf = snap.surfaces[i];
                    if (!surfaceValid(surf)) {
                        continue;
                    }
                    int lvlVal = snap.layers[i];
                    int offset = lvlVal - 1000000;
                    Integer lvl = (offset >= 0 && offset < PIN_LEVELS.length)
                            ? PIN_LEVELS[offset] : Integer.valueOf(lvlVal);
                    try {
                        layerMethod.invoke(param.thisObject, surf, lvl);
                    } catch (Throwable ignored) {}
                }
                if (!loggedPinRaise) {
                    loggedPinRaise = true;
                    XposedBridge.log(TAG + ": pinned windows kept above");
                }
            } finally {
                PIN_STAMPING.remove();
            }
        }
    };

    private static final XC_MethodHook DROP_PIN_ON_VANISH = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (param.args == null || param.args.length == 0) {
                return;
            }
            Integer id = taskId(param.args[0]);
            if (id != null) {
                cleanupTaskState(id, null);
            }
        }
    };

    private static final View.OnClickListener PIN_CLICK_LISTENER = new View.OnClickListener() {
        @Override
        public void onClick(View view) {
            WeakReference<Object> ref = PIN_DECORS.get(view);
            Object target = ref == null ? null : ref.get();
            if (target != null) {
                togglePin(target, view);
            }
        }
    };

    private static final View.OnClickListener BACK_CLICK_LISTENER = new View.OnClickListener() {
        @Override
        public void onClick(View view) {
            WeakReference<Object> ref = BACK_DECORS.get(view);
            Object target = ref == null ? null : ref.get();
            if (target != null) {
                sendBackToWindow(target, view);
            }
        }
    };

    private static void prepareCaption(Object decor) {
        Object result = field(decor, "mResult");
        Object rootObject = result == null ? null : field(result, "mRootView");
        if (!(rootObject instanceof View)) {
            return;
        }
        View root = (View) rootObject;
        Context ctx = root.getContext();
        Object taskInfo = field(decor, "mTaskInfo");
        int dispId = displayId(taskInfo, root);
        boolean on = modificationsOnForDisplay(root, dispId);
        releaseStuckAlwaysOnTop(decor, on);
        addBackButton(decor, root, on && ModConfig.getBoolean(ctx, ModConfig.KEY_BACK_BUTTON_ENABLED, true));
        settleMaximizeButton(decor, root, on);
        hideFullscreenButton(root, on && ModConfig.getBoolean(ctx, ModConfig.KEY_HIDE_FULLSCREEN_BTN, true));
        boolean hideChevron = on && ModConfig.getBoolean(ctx, ModConfig.KEY_HIDE_APP_CHEVRON, true);
        hideAppChevron(root, hideChevron);
        fitOpenMenu(root, hideChevron);
        rememberChrome(decor);
        Integer id = taskId(taskInfo);
        updateKeepAwakeDot(root, id, on);
        applyDefaultOpacity(decor, ctx, on);
        if (!KEEP_AWAKE_IDS.isEmpty()) {
            syncKeepAwakeWakeLock(ctx);
        }
        View minimize = findSysUiView(root, IDX_MINIMIZE_WINDOW);
        if (minimize == null || !(minimize.getParent() instanceof ViewGroup)) {
            if (on) {
                raisePinned();
            } else if (!hasAnyModifiedDisplay()) {
                resetWindowAlphas();
            }
            return;
        }
        ViewGroup group = (ViewGroup) minimize.getParent();
        View pin = findPin(group);
        boolean wantPin = on && ModConfig.getBoolean(ctx, ModConfig.KEY_PIN_BUTTON_ENABLED, true);
        if (!wantPin) {
            if (!PINNED_IDS.isEmpty() && (!ModConfig.isModuleEnabled(ctx)
                    || !ModConfig.getBoolean(ctx, ModConfig.KEY_PIN_BUTTON_ENABLED, true)
                    || !hasAnyModifiedDisplay())) {
                releaseAllPinnedLayers();
            }
            if (!on && !hasAnyModifiedDisplay()) {
                resetWindowAlphas();
            }
            if (pin != null) {
                pin.setVisibility(View.GONE);
            }
            return;
        }
        if (pin == null) {
            ImageView created = new ImageView(minimize.getContext());
            created.setTag(PIN_TAG);
            created.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            created.setMinimumWidth(0);
            created.setMinimumHeight(0);
            int index = group.indexOfChild(minimize);
            if (index < 0) {
                group.addView(created);
            } else {
                group.addView(created, index);
            }
            copyPinSize(minimize, created);
            SysUiHelpers.copyBackground(minimize, created);
            created.setOnClickListener(PIN_CLICK_LISTENER);
            pin = created;
            if (!loggedPin) {
                loggedPin = true;
                XposedBridge.log(TAG + ": pin button added");
            }
        }
        PIN_DECORS.put(pin, new WeakReference<Object>(decor));
        pin.setVisibility(View.VISIBLE);
        boolean pinned = id != null && PINNED_IDS.contains(id);
        paintPin(pin, pinned);
        if (pin instanceof ImageView) {
            matchPinColor(minimize, (ImageView) pin);
        }
        raisePinned();
    }

    private static final String MAXIMIZE_FULLSCREEN_TOOLTIP = "Maximize/Fullscreen";
    private static final Map<View, CharSequence> ORIGINAL_MAXIMIZE_TOOLTIPS =
            Collections.synchronizedMap(new WeakHashMap<View, CharSequence>());

    private static void settleMaximizeButton(Object decor, View root, boolean on) {
        View maximize = findSysUiView(root, IDX_MAXIMIZE_BUTTON);
        View freeform = findSysUiView(root, IDX_TOGGLE_FREEFORM);
        boolean freeformShown = on && freeform != null && freeform.getVisibility() == View.VISIBLE;
        if (maximize != null && Boolean.TRUE.equals(HIDDEN_MAXIMIZE.get(maximize)) && !freeformShown) {
            maximize.setVisibility(View.VISIBLE);
            HIDDEN_MAXIMIZE.remove(maximize);
        }
        if (freeformShown && maximize != null && maximize.getVisibility() != View.GONE) {
            maximize.setVisibility(View.GONE);
            HIDDEN_MAXIMIZE.put(maximize, Boolean.TRUE);
            if (!loggedMaximizeHide) {
                loggedMaximizeHide = true;
                XposedBridge.log(TAG + ": hid the extra maximize button");
            }
        }
        View holdTarget = freeformShown ? freeform : maximize;
        boolean holdFullscreen = on && holdTarget != null
                && ModConfig.getBoolean(root.getContext(), ModConfig.KEY_HOLD_MAXIMIZE_FULLSCREEN, true);
        updateMaximizeTooltip(decor, holdTarget, holdFullscreen);
        if (!holdFullscreen) {
            return;
        }
        Object listener = field(decor, "mOnCaptionLongClickListener");
        if (listener instanceof View.OnLongClickListener) {
            holdTarget.setOnLongClickListener((View.OnLongClickListener) listener);
        }
    }

    private static void updateMaximizeTooltip(Object decor, View button, boolean holdFullscreen) {
        if (button == null) {
            return;
        }
        try {
            CharSequence current = button.getTooltipText();
            if (current != null && !MAXIMIZE_FULLSCREEN_TOOLTIP.equals(current.toString())) {
                ORIGINAL_MAXIMIZE_TOOLTIPS.put(button, current);
            }
            if (holdFullscreen && !isTaskMaximizedDecor(decor)) {
                if (current == null || !MAXIMIZE_FULLSCREEN_TOOLTIP.equals(current.toString())) {
                    button.setTooltipText(MAXIMIZE_FULLSCREEN_TOOLTIP);
                }
            } else if (current != null && MAXIMIZE_FULLSCREEN_TOOLTIP.equals(current.toString())) {
                CharSequence original = ORIGINAL_MAXIMIZE_TOOLTIPS.get(button);
                button.setTooltipText(original != null ? original : "Maximize");
            }
        } catch (Throwable ignored) {}
    }

    private static void hideFullscreenButton(View root, boolean on) {
        View immersive = findSysUiView(root, IDX_TOGGLE_IMMERSIVE);
        View fullscreen = findSysUiView(root, IDX_FULLSCREEN_BUTTON);
        if (!on) {
            // Leave Samsung's own fullscreen and exit buttons alone. Forcing both
            // visible puts an extra control on the title bar and breaks fullscreen.
            releaseFullscreenHide(immersive);
            releaseFullscreenHide(fullscreen);
            return;
        }
        View freeform = findSysUiView(root, IDX_TOGGLE_FREEFORM);
        boolean freeformShown = freeform != null && freeform.getVisibility() == View.VISIBLE;
        if (!freeformShown) {
            showFullscreenRestore(immersive);
        } else {
            hideOneFullscreen(immersive, true, true);
        }
        hideOneFullscreen(fullscreen, true, false);
    }

    private static void hideAppChevron(View root, boolean on) {
        View chevron = findSysUiView(root, IDX_EXPAND_MENU_BUTTON);
        if (chevron == null) {
            return;
        }
        if (!on) {
            if (Boolean.TRUE.equals(HIDDEN_CHEVRON.get(chevron))) {
                chevron.setVisibility(View.VISIBLE);
                HIDDEN_CHEVRON.remove(chevron);
            }
            return;
        }
        if (chevron.getVisibility() == View.GONE) {
            return;
        }
        chevron.setVisibility(View.GONE);
        HIDDEN_CHEVRON.put(chevron, Boolean.TRUE);
    }

    private static void hookAppMenu(ClassLoader loader) {
        try {
            Class<?> policy = Class.forName(
                    "com.android.wm.shell.windowdecor.policy.DexFreeformPopupButtonPolicy",
                    false, loader);
            int hooked = 0;
            for (Method method : policy.getDeclaredMethods()) {
                if ("setupCaptionButtonState".equals(method.getName())) {
                    XposedBridge.hookMethod(method, REWRITE_APP_MENU);
                    hooked++;
                } else if ("calculatePopupHeight".equals(method.getName())) {
                    XposedBridge.hookMethod(method, GROW_MENU_FOR_SLIDER);
                    hooked++;
                }
            }
            XposedBridge.log(TAG + ": app menu hooks " + hooked);
        } catch (Throwable error) {
            if (!loggedMenu) {
                loggedMenu = true;
                XposedBridge.log(TAG + ": could not hook app menu: " + error);
            }
        }
    }

    private static final class OriginalAppInfoButton {
        final CharSequence text;
        final CharSequence contentDesc;
        final Drawable drawable;
        final ImageView.ScaleType scaleType;
        OriginalAppInfoButton(CharSequence text, CharSequence contentDesc,
                              Drawable drawable, ImageView.ScaleType scaleType) {
            this.text = text;
            this.contentDesc = contentDesc;
            this.drawable = drawable;
            this.scaleType = scaleType;
        }
    }

    private static final XC_MethodHook REWRITE_APP_MENU = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            try {
                ViewGroup menu = menuRoot(param);
                if (menu == null) {
                    return;
                }
                int dispId = displayId(field(param.thisObject, "mTaskInfo"), menu);
                View removeBtn = findSysUiView(menu, IDX_REMOVE_FROM_WORKSPACE);
                if (!modificationsOnForDisplay(menu, dispId)) {
                    restoreAppInfo(removeBtn);
                    DesktopSnap.removePicker(menu);
                    removeChildByTag(menu, SLIDER_TAG);
                    removeChildByTag(menu, TOOLS_TAG);
                    return;
                }
                Context ctx = menu.getContext();
                if (!ModConfig.getBoolean(ctx, ModConfig.KEY_HEADER_MENU_CUSTOM_ENABLED, true)) {
                    restoreAppInfo(removeBtn);
                    DesktopSnap.removePicker(menu);
                    removeChildByTag(menu, SLIDER_TAG);
                    removeChildByTag(menu, TOOLS_TAG);
                    return;
                }
                boolean showAppInfo = ModConfig.getBoolean(ctx, ModConfig.KEY_ADD_APP_INFO_BTN, true);
                if (showAppInfo) {
                    rewriteAppInfo(removeBtn, param.thisObject);
                } else {
                    restoreAppInfo(removeBtn);
                }
                if (ModConfig.getBoolean(ctx, ModConfig.KEY_ADD_TRANSPARENCY_SLIDER, true)) {
                    ensureOpacitySlider(menu, param.thisObject);
                } else {
                    removeChildByTag(menu, SLIDER_TAG);
                }
                if (ModConfig.getBoolean(ctx, ModConfig.KEY_ADD_EXTRA_WINDOW_TOOLS, true)) {
                    ensureExtraTools(menu, param.thisObject);
                } else {
                    removeChildByTag(menu, TOOLS_TAG);
                }
                DesktopSnap.addPicker(menu, field(param.thisObject, "mTaskInfo"),
                        findSysUiView(menu, IDX_SNAP_LEFT), findSysUiView(menu, IDX_SNAP_RIGHT),
                        showAppInfo ? removeBtn : null, menuTextColor(removeBtn));
            } catch (Throwable error) {
                if (!loggedMenu) {
                    loggedMenu = true;
                    XposedBridge.log(TAG + ": app menu rewrite failed: " + error);
                }
            }
        }
    };

    private static void removeChildByTag(ViewGroup parent, String tag) {
        View existing = SysUiHelpers.findChildByTag(parent, tag);
        if (existing != null) {
            parent.removeView(existing);
        }
    }

    private static final XC_MethodHook GROW_MENU_FOR_SLIDER = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            try {
                Object root = field(param.thisObject, "mRootView");
                if (!(root instanceof ViewGroup)) {
                    return;
                }
                ViewGroup vg = (ViewGroup) root;
                int extra = 0;
                View slider = SysUiHelpers.findChildByTag(vg, SLIDER_TAG);
                if (slider != null) {
                    extra += sliderBlockHeight(slider, param.thisObject);
                }
                View tools = SysUiHelpers.findChildByTag(vg, TOOLS_TAG);
                if (tools != null) {
                    extra += sliderBlockHeight(tools, param.thisObject);
                }
                View picker = SysUiHelpers.findChildByTag(vg, SnapPicker.TAG);
                if (picker != null) {
                    extra += sliderBlockHeight(picker, param.thisObject);
                }
                if (extra <= 0) {
                    return;
                }
                Object result = param.getResult();
                int base = result instanceof Integer ? ((Integer) result).intValue() : 0;
                param.setResult(Integer.valueOf(base + extra));
            } catch (Throwable ignored) {}
        }
    };

    private static ViewGroup menuRoot(XC_MethodHook.MethodHookParam param) {
        if (param.args != null) {
            for (int i = 0; i < param.args.length; i++) {
                Object arg = param.args[i];
                if (arg instanceof ViewGroup
                        && findSysUiView((View) arg, IDX_REMOVE_FROM_WORKSPACE) != null) {
                    return (ViewGroup) arg;
                }
            }
        }
        Object root = field(param.thisObject, "mRootView");
        return root instanceof ViewGroup ? (ViewGroup) root : null;
    }

    private static void rewriteAppInfo(View button, final Object policy) {
        if (button == null) {
            return;
        }
        Object text = field(button, "mTextView");
        Object icon = field(button, "mIconView");
        if (!ORIGINAL_APP_INFO.containsKey(button)) {
            CharSequence origText = text instanceof TextView ? ((TextView) text).getText() : null;
            Drawable origDrawable = icon instanceof ImageView ? ((ImageView) icon).getDrawable() : null;
            ImageView.ScaleType origScale = icon instanceof ImageView ? ((ImageView) icon).getScaleType() : null;
            ORIGINAL_APP_INFO.put(button, new OriginalAppInfoButton(
                    origText, button.getContentDescription(), origDrawable, origScale));
        }
        if (text instanceof TextView) {
            ((TextView) text).setText("App info");
        }
        button.setContentDescription("App info");
        if (icon instanceof ImageView) {
            ImageView iv = (ImageView) icon;
            Drawable existing = iv.getDrawable();
            int origW = existing != null ? existing.getIntrinsicWidth() : 0;
            int origH = existing != null ? existing.getIntrinsicHeight() : 0;
            int targetSize;
            if (origW > 0 && origH > 0) {
                targetSize = Math.min(origW, origH);
            } else if (origW > 0) {
                targetSize = origW;
            } else if (origH > 0) {
                targetSize = origH;
            } else {
                targetSize = SysUiHelpers.px(iv.getContext(), 20);
            }
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setImageDrawable(new SquareBitmapDrawable(iv.getResources(), infoBitmap(), targetSize));
        }
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openAppInfo(policy, view);
            }
        });
    }

    private static void restoreAppInfo(View button) {
        if (button == null) {
            return;
        }
        OriginalAppInfoButton orig = ORIGINAL_APP_INFO.remove(button);
        if (orig == null) {
            return;
        }
        Object text = field(button, "mTextView");
        if (text instanceof TextView && orig.text != null) {
            ((TextView) text).setText(orig.text);
        }
        if (orig.contentDesc != null) {
            button.setContentDescription(orig.contentDesc);
        }
        Object icon = field(button, "mIconView");
        if (icon instanceof ImageView) {
            ImageView iv = (ImageView) icon;
            if (orig.scaleType != null) {
                iv.setScaleType(orig.scaleType);
            }
            if (orig.drawable != null) {
                iv.setImageDrawable(orig.drawable);
            }
        }
    }

    private static String opacityLabelText(int pct) {
        return "Opacity: " + pct + "%";
    }

    private static void bindOpacitySlider(
            final TextView label, final SeekBar bar, final Object policy) {
        Integer id = taskId(field(policy, "mTaskInfo"));
        Float stored = id == null ? null : WINDOW_ALPHA.get(id);
        float alpha = stored == null ? 1f : stored.floatValue();
        int pct = Math.round(alpha * 100f);
        label.setText(opacityLabelText(pct));
        bar.setOnSeekBarChangeListener(null);
        bar.setProgress(progressForAlpha(alpha));
        label.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Integer task = taskId(field(policy, "mTaskInfo"));
                if (task == null) {
                    return;
                }
                ALPHA_MANUAL.add(task);
                setWindowAlpha(task.intValue(), 1f);
                bar.setProgress(100);
                label.setText(opacityLabelText(100));
            }
        });
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float nextAlpha = alphaForProgress(progress);
                label.setText(opacityLabelText(Math.round(nextAlpha * 100f)));
                if (!fromUser) {
                    return;
                }
                Integer task = taskId(field(policy, "mTaskInfo"));
                if (task == null) {
                    return;
                }
                ALPHA_MANUAL.add(task);
                setWindowAlpha(task.intValue(), nextAlpha);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });
    }

    private static void ensureOpacitySlider(ViewGroup menu, final Object policy) {
        View existing = SysUiHelpers.findChildByTag(menu, SLIDER_TAG);
        if (existing instanceof ViewGroup) {
            View lbl = SysUiHelpers.findChildByTag((ViewGroup) existing, SLIDER_LABEL_TAG);
            View sb = SysUiHelpers.findChildByTag((ViewGroup) existing, SLIDER_BAR_TAG);
            if (lbl instanceof TextView && sb instanceof SeekBar) {
                ((TextView) lbl).setTextColor(menuTextColor(findSysUiView(menu, IDX_REMOVE_FROM_WORKSPACE)));
                bindOpacitySlider((TextView) lbl, (SeekBar) sb, policy);
                return;
            }
            menu.removeView(existing);
        }
        Context context = menu.getContext();
        if (context == null) {
            return;
        }
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setTag(SLIDER_TAG);
        int pad = SysUiHelpers.px(context, 12);
        row.setPadding(pad, SysUiHelpers.px(context, 8), pad, SysUiHelpers.px(context, 4));
        TextView label = new TextView(context);
        label.setTag(SLIDER_LABEL_TAG);
        label.setTextColor(menuTextColor(findSysUiView(menu, IDX_REMOVE_FROM_WORKSPACE)));
        label.setTooltipText("Tap to reset to 100%");
        row.addView(label);
        SeekBar bar = new SeekBar(context);
        bar.setTag(SLIDER_BAR_TAG);
        bar.setMax(100);
        bar.setContentDescription("Window opacity");
        bindOpacitySlider(label, bar, policy);
        row.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = SysUiHelpers.px(context, 4);
        row.setLayoutParams(params);
        menu.addView(row, 0);
        if (!loggedMenu) {
            loggedMenu = true;
            XposedBridge.log(TAG + ": app menu shows opacity and app info");
        }
    }

    private static void ensureExtraTools(final ViewGroup menu, final Object policy) {
        final Context context = menu.getContext();
        if (context == null) {
            return;
        }
        final Integer tid = taskId(field(policy, "mTaskInfo"));
        View existingRow = SysUiHelpers.findChildByTag(menu, TOOLS_TAG);
        if (existingRow instanceof ViewGroup) {
            View existingCenter = SysUiHelpers.findChildByTag((ViewGroup) existingRow, CENTER_BTN_TAG);
            if (existingCenter instanceof Button) {
                existingCenter.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        centerTaskWindow(policy, context);
                    }
                });
            }
            View existingKeep = SysUiHelpers.findChildByTag((ViewGroup) existingRow, KEEP_AWAKE_BTN_TAG);
            if (existingKeep instanceof Button) {
                bindKeepAwakeButton((Button) existingKeep, context, tid, policy);
            }
            return;
        }
        int textColor = menuTextColor(findSysUiView(menu, IDX_REMOVE_FROM_WORKSPACE));
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setTag(TOOLS_TAG);
        int pad = SysUiHelpers.px(context, 12);
        row.setPadding(pad, SysUiHelpers.px(context, 2), pad, SysUiHelpers.px(context, 6));

        Button centerBtn = createPillToolButton(context, "Center", textColor);
        centerBtn.setTag(CENTER_BTN_TAG);
        centerBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                centerTaskWindow(policy, context);
            }
        });

        boolean initKeep = tid != null && KEEP_AWAKE_IDS.contains(tid);
        final Button keepAwakeBtn = createPillToolButton(
                context, initKeep ? "Keep Awake: ON" : "Keep Awake", textColor);
        keepAwakeBtn.setTag(KEEP_AWAKE_BTN_TAG);
        bindKeepAwakeButton(keepAwakeBtn, context, tid, policy);

        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp1.rightMargin = SysUiHelpers.px(context, 6);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(centerBtn, lp1);
        row.addView(keepAwakeBtn, lp2);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = SysUiHelpers.px(context, 4);
        row.setLayoutParams(rowLp);
        int idx = SysUiHelpers.findChildByTag(menu, SLIDER_TAG) != null ? 1 : 0;
        menu.addView(row, idx);
    }

    private static void bindKeepAwakeButton(
            final Button keepAwakeBtn, final Context context, final Integer tid, final Object policy) {
        boolean initKeep = tid != null && KEEP_AWAKE_IDS.contains(tid);
        keepAwakeBtn.setText(initKeep ? "Keep Awake: ON" : "Keep Awake");
        keepAwakeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (tid == null) {
                    return;
                }
                Object latestInfo = field(policy, "mTaskInfo");
                TaskChrome chrome = TASK_CHROME.get(tid);
                if (latestInfo != null && chrome != null) {
                    chrome.info = latestInfo;
                }
                boolean next;
                if (KEEP_AWAKE_IDS.remove(tid)) {
                    next = false;
                } else {
                    KEEP_AWAKE_IDS.add(tid);
                    next = true;
                }
                syncKeepAwakeWakeLock(context);
                if (chrome != null && chrome.host != null) {
                    Object res = field(chrome.host, "mResult");
                    Object rootObj = res == null ? null : field(res, "mRootView");
                    if (rootObj instanceof View) {
                        updateKeepAwakeDot((View) rootObj, tid, true);
                    }
                }
                keepAwakeBtn.setText(next ? "Keep Awake: ON" : "Keep Awake");
                Toast.makeText(context,
                        next ? "Keep Screen Awake enabled" : "Keep Screen Awake disabled",
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static void updateKeepAwakeDot(View root, Integer taskId, boolean on) {
        if (root == null) {
            return;
        }
        View anchor = findSysUiView(root, IDX_OPEN_MENU_BUTTON);
        if (anchor == null) {
            anchor = findSysUiView(root, IDX_APP_ICON);
        }
        if (anchor == null || !(anchor.getParent() instanceof ViewGroup)) {
            return;
        }
        ViewGroup parent = (ViewGroup) anchor.getParent();
        View dot = SysUiHelpers.findChildByTag(parent, KEEP_AWAKE_DOT_TAG);
        boolean active = on && taskId != null && KEEP_AWAKE_IDS.contains(taskId);
        if (!active) {
            if (dot != null) {
                dot.setVisibility(View.GONE);
            }
            return;
        }
        if (dot == null) {
            Context ctx = anchor.getContext();
            View created = new View(ctx);
            created.setTag(KEEP_AWAKE_DOT_TAG);
            int size = SysUiHelpers.px(ctx, 6);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(0xFF4ADE80);
            created.setBackground(circle);
            created.setContentDescription("Keep Awake active");
            created.setTooltipText("Keep Awake active");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.gravity = Gravity.CENTER_VERTICAL;
            lp.setMarginStart(SysUiHelpers.px(ctx, 4));
            lp.setMarginEnd(SysUiHelpers.px(ctx, 2));
            int anchorIdx = parent.indexOfChild(anchor);
            parent.addView(created, anchorIdx >= 0 ? anchorIdx + 1 : parent.getChildCount(), lp);
            dot = created;
        }
        dot.setVisibility(View.VISIBLE);
    }

    private static void registerScreenOffReceiver(Context ctx) {
        if (screenOffReceiverRegistered || ctx == null) {
            return;
        }
        synchronized (WAKE_LOCK_GUARD) {
            if (screenOffReceiverRegistered) {
                return;
            }
            try {
                IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
                ctx.registerReceiver(new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        releaseKeepAwakeWakeLockNow("screen off");
                    }
                }, filter);
                screenOffReceiverRegistered = true;
            } catch (Throwable ignored) {}
        }
    }

    private static void releaseKeepAwakeWakeLockNow(String reason) {
        synchronized (WAKE_LOCK_GUARD) {
            try {
                if (keepAwakeWakeLock != null && keepAwakeWakeLock.isHeld()) {
                    keepAwakeWakeLock.release();
                    XposedBridge.log(TAG + ": Keep Awake wake lock released (" + reason + ")");
                }
            } catch (Throwable ignored) {}
        }
    }

    static boolean isTaskInfoVisible(Object taskInfo) {
        if (taskInfo == null) {
            return true;
        }
        Object vis = field(taskInfo, "isVisible");
        if (vis instanceof Boolean) {
            return ((Boolean) vis).booleanValue();
        }
        Object visReq = field(taskInfo, "isVisibleRequested");
        if (visReq instanceof Boolean) {
            return ((Boolean) visReq).booleanValue();
        }
        return true;
    }

    /**
     * Holds a SCREEN_BRIGHT_WAKE_LOCK (with a renewable 4-hour safety timeout) in SystemUI
     * whenever at least one visible window has Keep Awake enabled. View.setKeepScreenOn() on a
     * SurfaceControlViewHost caption view is ignored by WindowlessWindowManager, so a real
     * PowerManager wake lock is required.
     */
    @SuppressWarnings("deprecation")
    private static void syncKeepAwakeWakeLock(Context ctx) {
        Context src = ctx != null ? ctx : systemUiContext;
        boolean allowed = src != null
                && ModConfig.isModuleEnabled(src)
                && ModConfig.getBoolean(src, ModConfig.KEY_HEADER_MENU_CUSTOM_ENABLED, true)
                && ModConfig.getBoolean(src, ModConfig.KEY_ADD_EXTRA_WINDOW_TOOLS, true);
        if (!allowed) {
            KEEP_AWAKE_IDS.clear();
        }
        boolean shouldHold = false;
        if (allowed && !KEEP_AWAKE_IDS.isEmpty()) {
            ArrayList<Integer> ids = new ArrayList<Integer>(KEEP_AWAKE_IDS);
            for (int i = 0; i < ids.size(); i++) {
                Integer id = ids.get(i);
                TaskChrome chrome = TASK_CHROME.get(id);
                if (chrome == null) {
                    KEEP_AWAKE_IDS.remove(id);
                    continue;
                }
                int dispId = displayId(chrome.info, null);
                if (modificationsOnForDisplay(null, dispId) && isTaskInfoVisible(chrome.info)) {
                    shouldHold = true;
                    break;
                }
            }
        }
        synchronized (WAKE_LOCK_GUARD) {
            try {
                if (shouldHold) {
                    if (keepAwakeWakeLock == null && src != null) {
                        PowerManager pm = (PowerManager) src.getSystemService(Context.POWER_SERVICE);
                        if (pm != null) {
                            keepAwakeWakeLock = pm.newWakeLock(
                                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE,
                                    "dexplus:keep_awake");
                            keepAwakeWakeLock.setReferenceCounted(false);
                        }
                    }
                    if (keepAwakeWakeLock != null) {
                        boolean wasHeld = keepAwakeWakeLock.isHeld();
                        keepAwakeWakeLock.acquire(KEEP_AWAKE_WAKELOCK_TIMEOUT_MS);
                        if (!wasHeld) {
                            XposedBridge.log(TAG + ": Keep Awake wake lock acquired");
                        }
                    }
                } else {
                    if (keepAwakeWakeLock != null && keepAwakeWakeLock.isHeld()) {
                        keepAwakeWakeLock.release();
                        XposedBridge.log(TAG + ": Keep Awake wake lock released");
                    }
                }
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": syncKeepAwakeWakeLock failed: " + t);
            }
        }
    }

    private static Button createPillToolButton(Context ctx, String title, int textColor) {
        Button b = new Button(ctx);
        b.setAllCaps(false);
        b.setText(title);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        int padH = SysUiHelpers.px(ctx, 8);
        int padV = SysUiHelpers.px(ctx, 5);
        b.setPadding(padH, padV, padH, padV);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(SysUiHelpers.px(ctx, 8));
        bg.setColor((textColor & 0x00FFFFFF) | 0x22000000);
        b.setBackground(bg);
        return b;
    }

    private static void centerTaskWindow(Object policy, Context ctx) {
        try {
            Object taskInfo = field(policy, "mTaskInfo");
            Integer id = taskId(taskInfo);
            closeAppMenu(id);
            if (taskInfo == null || id == null) return;
            TaskChrome chrome = TASK_CHROME.get(id);
            if (chrome == null || chrome.host == null) return;
            Object organizer = field(chrome.host, "mTaskOrganizer");
            Object token = field(taskInfo, "token");
            if (organizer == null || token == null) return;
            Rect bounds = taskBounds(taskInfo);
            if (bounds == null || bounds.isEmpty()) return;

            int screenW = 0;
            int screenH = 0;
            int stableTop = 0;
            int stableBottom = 0;
            try {
                Object displayController = field(chrome.host, "mDisplayController");
                int dispId = displayId(taskInfo, null);
                if (displayController != null) {
                    Object displayLayout = XposedHelpers.callMethod(displayController, "getDisplayLayout", dispId);
                    if (displayLayout != null) {
                        screenW = ((Integer) XposedHelpers.callMethod(displayLayout, "width")).intValue();
                        screenH = ((Integer) XposedHelpers.callMethod(displayLayout, "height")).intValue();
                        try {
                            Rect stableBounds = new Rect();
                            XposedHelpers.callMethod(displayLayout, "getStableBounds", stableBounds);
                            if (!stableBounds.isEmpty()) {
                                stableTop = stableBounds.top;
                                stableBottom = Math.max(0, screenH - stableBounds.bottom);
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            } catch (Throwable ignored) {}

            if (screenW <= 0 || screenH <= 0) {
                try {
                    Context hostCtx = (Context) field(chrome.host, "mContext");
                    if (hostCtx == null) hostCtx = systemUiContext;
                    if (hostCtx == null) hostCtx = ctx;
                    android.view.WindowManager wm = (android.view.WindowManager) hostCtx.getSystemService(Context.WINDOW_SERVICE);
                    DisplayMetrics realDm = new DisplayMetrics();
                    wm.getDefaultDisplay().getRealMetrics(realDm);
                    screenW = realDm.widthPixels;
                    screenH = realDm.heightPixels;
                } catch (Throwable ignored) {}
            }
            if (screenW <= 0 || screenH <= 0) return;

            int usableH = Math.max(1, screenH - stableTop - stableBottom);
            int w = bounds.width();
            int h = bounds.height();
            if (isTaskMaximizedDecor(chrome.host, taskInfo)
                    || (w >= screenW && h >= usableH)) {
                Rect saved = LAST_FREEFORM_BOUNDS.get(id);
                if (saved != null && !saved.isEmpty()
                        && (saved.width() < screenW || saved.height() < usableH)) {
                    w = saved.width();
                    h = saved.height();
                } else {
                    w = Math.round(screenW * 0.72f);
                    h = Math.round(usableH * 0.78f);
                }
            }
            w = Math.max(1, Math.min(w, screenW));
            h = Math.max(1, Math.min(h, usableH));
            int left = Math.max(0, (screenW - w) / 2);
            int top = Math.max(stableTop, stableTop + (usableH - h) / 2);
            Rect centered = new Rect(left, top, left + w, top + h);

            if (surfaceValid(chrome.task)) {
                Object txn = null;
                try {
                    txn = newTransaction(chrome.task);
                    if (txn != null && ensureApply(txn)) {
                        Class<?> surfaceClass = Class.forName(
                                "android.view.SurfaceControl", false, chrome.task.getClass().getClassLoader());
                        PIN_STAMPING.set(Boolean.TRUE);
                        try {
                            txn.getClass().getMethod("setPosition", surfaceClass, float.class, float.class)
                                    .invoke(txn, chrome.task, Float.valueOf((float) left), Float.valueOf((float) top));
                            applyMethod.invoke(txn);
                        } finally {
                            PIN_STAMPING.remove();
                        }
                    }
                } catch (Throwable ignored) {
                    PIN_STAMPING.remove();
                } finally {
                    SysUiHelpers.closeTransaction(txn);
                }
            }

            Object wct = SysUiHelpers.newWct(chrome.host.getClass().getClassLoader());
            if (wct == null) return;
            XposedHelpers.callMethod(wct, "setBounds", token, centered);
            try {
                XposedHelpers.callMethod(wct, "reorder", token, true);
            } catch (Throwable ignored) {}
            XposedHelpers.callMethod(organizer, "applyTransaction", wct);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": centerTaskWindow failed: " + t);
        }
    }

    private static int menuTextColor(View button) {
        Object text = button == null ? null : field(button, "mTextView");
        if (text instanceof TextView) {
            return ((TextView) text).getCurrentTextColor();
        }
        return 0xFFFFFFFF;
    }

    private static int sliderBlockHeight(View slider, Object policy) {
        Object width = field(policy, "mPopupWidth");
        int popupWidth = width instanceof Integer ? ((Integer) width).intValue() : 0;
        int measured = SysUiHelpers.measuredHeight(slider, popupWidth);
        if (measured <= 0) {
            Context context = slider.getContext();
            measured = context == null ? 96 : SysUiHelpers.px(context, 72);
        }
        int margin = 0;
        ViewGroup.LayoutParams params = slider.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            margin = ((ViewGroup.MarginLayoutParams) params).bottomMargin;
        }
        return measured + Math.max(margin, 0);
    }

    private static void openAppInfo(Object policy, View view) {
        try {
            Object info = field(policy, "mTaskInfo");
            Integer id = taskId(info);
            closeAppMenu(id);
            String pkg = taskPackage(info);
            if (pkg == null) {
                return;
            }
            int dispId = displayId(info, view);
            Context context = view == null ? null : view.getContext();
            if (!SysUiHelpers.startAppDetails(context, pkg, dispId)) {
                Object fallback = field(policy, "mContext");
                Context second = fallback instanceof Context ? (Context) fallback : systemUiContext;
                if (second != context) {
                    SysUiHelpers.startAppDetails(second, pkg, dispId);
                }
            }
            if (!loggedAppInfo) {
                loggedAppInfo = true;
                XposedBridge.log(TAG + ": app info opened");
            }
        } catch (Throwable ignored) {}
    }

    static void closeAppMenu(Integer id) {
        if (id == null) {
            return;
        }
        TaskChrome chrome = TASK_CHROME.get(id);
        Object host = chrome == null ? null : chrome.host;
        if (host == null) {
            return;
        }
        Class<?> type = host.getClass();
        while (type != null) {
            try {
                Method close = type.getDeclaredMethod("closeHandleMenu");
                close.setAccessible(true);
                close.invoke(host);
                return;
            } catch (NoSuchMethodException missing) {
                type = type.getSuperclass();
            } catch (Throwable error) {
                return;
            }
        }
    }

    private static String taskPackage(Object taskInfo) {
        if (taskInfo == null) {
            return null;
        }
        String[] names = new String[] {"topActivity", "baseActivity", "realActivity", "origActivity"};
        for (int i = 0; i < names.length; i++) {
            String pkg = SysUiHelpers.packageName(field(taskInfo, names[i]));
            if (pkg != null) {
                return pkg;
            }
        }
        Object intent = field(taskInfo, "baseIntent");
        if (intent instanceof Intent) {
            String pkg = SysUiHelpers.packageName(((Intent) intent).getComponent());
            if (pkg != null) {
                return pkg;
            }
        }
        return null;
    }

    private static float alphaForProgress(int progress) {
        if (progress < 0) progress = 0;
        else if (progress > 100) progress = 100;
        return MIN_WINDOW_ALPHA + (1f - MIN_WINDOW_ALPHA) * (progress / 100f);
    }

    private static int progressForAlpha(float alpha) {
        float span = 1f - MIN_WINDOW_ALPHA;
        float t = span <= 0f ? 1f : (alpha - MIN_WINDOW_ALPHA) / span;
        if (t < 0f) t = 0f;
        else if (t > 1f) t = 1f;
        return Math.round(t * 100f);
    }

    /** Uses Default Window Opacity for windows the user has not adjusted from the menu. */
    private static void applyDefaultOpacity(Object decor, Context ctx, boolean on) {
        Integer id = taskId(field(decor, "mTaskInfo"));
        if (!on || id == null || ALPHA_MANUAL.contains(id)) {
            return;
        }
        int percent = ModConfig.getInt(ctx, ModConfig.KEY_DEFAULT_WINDOW_OPACITY, 100);
        if (percent > 100) {
            percent = 100;
        } else if (percent < 30) {
            percent = 30;
        }
        float alpha = percent / 100f;
        Float current = WINDOW_ALPHA.get(id);
        if (percent >= 100) {
            if (current != null) {
                setWindowAlpha(id.intValue(), 1f);
            }
            return;
        }
        if (current != null && Math.abs(current.floatValue() - alpha) < 0.01f) {
            return;
        }
        setWindowAlpha(id.intValue(), alpha);
    }

    private static void applyDefaultOpacityToKnown() {
        if (systemUiContext == null) {
            return;
        }
        if (!hasAnyModifiedDisplay()) {
            resetWindowAlphas();
            return;
        }
        ArrayList<TaskChrome> windows = new ArrayList<TaskChrome>(TASK_CHROME.values());
        for (int i = 0; i < windows.size(); i++) {
            TaskChrome chrome = windows.get(i);
            if (chrome == null || chrome.host == null) {
                continue;
            }
            int dispId = displayId(chrome.info, null);
            boolean on = modificationsOnForDisplay(null, dispId);
            if (on) {
                applyDefaultOpacity(chrome.host, systemUiContext, true);
            }
        }
    }

    private static void setWindowAlpha(int taskId, float alpha) {
        Integer key = Integer.valueOf(taskId);
        if (alpha >= 0.999f) {
            WINDOW_ALPHA.remove(key);
            alpha = 1f;
        } else {
            if (alpha < MIN_WINDOW_ALPHA) {
                alpha = MIN_WINDOW_ALPHA;
            }
            WINDOW_ALPHA.put(key, Float.valueOf(alpha));
        }
        hasWindowAlphas = !WINDOW_ALPHA.isEmpty();
        TaskChrome chrome = TASK_CHROME.get(key);
        if (chrome == null || !surfaceValid(chrome.task)) {
            return;
        }
        Object txn = null;
        try {
            txn = newTransaction(chrome.task);
            if (txn == null || !ensureAlpha(txn) || !ensureApply(txn)) {
                return;
            }
            PIN_STAMPING.set(Boolean.TRUE);
            try {
                alphaMethod.invoke(txn, chrome.task, Float.valueOf(alpha));
                applyMethod.invoke(txn);
            } finally {
                PIN_STAMPING.remove();
            }
        } catch (Throwable error) {
            PIN_STAMPING.remove();
        } finally {
            SysUiHelpers.closeTransaction(txn);
        }
    }

    private static void restampWindowAlphas() {
        if (!hasWindowAlphas) {
            return;
        }
        ArrayList<Integer> ids = new ArrayList<Integer>();
        ArrayList<Float> values = new ArrayList<Float>();
        for (Map.Entry<Integer, Float> entry : WINDOW_ALPHA.entrySet()) {
            ids.add(entry.getKey());
            values.add(entry.getValue());
        }
        if (ids.isEmpty()) {
            hasWindowAlphas = false;
            return;
        }
        Object txn = null;
        try {
            boolean stamped = false;
            PIN_STAMPING.set(Boolean.TRUE);
            try {
                for (int i = 0; i < ids.size(); i++) {
                    TaskChrome chrome = TASK_CHROME.get(ids.get(i));
                    if (chrome == null || !surfaceValid(chrome.task)) {
                        continue;
                    }
                    if (txn == null) {
                        txn = newTransaction(chrome.task);
                        if (txn == null || !ensureAlpha(txn) || !ensureApply(txn)) {
                            return;
                        }
                    }
                    alphaMethod.invoke(txn, chrome.task, values.get(i));
                    stamped = true;
                }
                if (stamped && txn != null) {
                    applyMethod.invoke(txn);
                }
            } finally {
                PIN_STAMPING.remove();
            }
        } catch (Throwable ignored) {
            PIN_STAMPING.remove();
        } finally {
            SysUiHelpers.closeTransaction(txn);
        }
    }

    private static void resetWindowAlphas() {
        if (!hasWindowAlphas && WINDOW_ALPHA.isEmpty()) {
            return;
        }
        ArrayList<Integer> ids = new ArrayList<Integer>(WINDOW_ALPHA.keySet());
        WINDOW_ALPHA.clear();
        hasWindowAlphas = false;
        ALPHA_MANUAL.clear();
        Object txn = null;
        try {
            boolean stamped = false;
            PIN_STAMPING.set(Boolean.TRUE);
            try {
                for (int i = 0; i < ids.size(); i++) {
                    TaskChrome chrome = TASK_CHROME.get(ids.get(i));
                    if (chrome == null || !surfaceValid(chrome.task)) {
                        continue;
                    }
                    if (txn == null) {
                        txn = newTransaction(chrome.task);
                        if (txn == null || !ensureAlpha(txn) || !ensureApply(txn)) {
                            return;
                        }
                    }
                    alphaMethod.invoke(txn, chrome.task, Float.valueOf(1f));
                    stamped = true;
                }
                if (stamped && txn != null) {
                    applyMethod.invoke(txn);
                }
            } finally {
                PIN_STAMPING.remove();
            }
        } catch (Throwable ignored) {
            PIN_STAMPING.remove();
        } finally {
            SysUiHelpers.closeTransaction(txn);
        }
    }

    private static boolean ensureAlpha(Object txn) {
        if (alphaMethod != null) {
            return true;
        }
        try {
            ClassLoader loader = txn.getClass().getClassLoader();
            Class<?> surface = Class.forName("android.view.SurfaceControl", false, loader);
            alphaMethod = txn.getClass().getMethod("setAlpha", surface, float.class);
            return true;
        } catch (Throwable error) {
            return false;
        }
    }

    /**
     * BitmapDrawable that reports a fixed square intrinsic size (matching sibling menu icons)
     * and clamps non-square draw bounds to a centered 1:1 square so the icon can never stretch
     * vertically or horizontally while preserving native ImageView tinting and alpha.
     */
    private static final class SquareBitmapDrawable extends BitmapDrawable {
        private final int intrinsicSize;

        SquareBitmapDrawable(Resources res, Bitmap bitmap, int intrinsicSize) {
            super(res, bitmap);
            this.intrinsicSize = Math.max(1, intrinsicSize);
        }

        @Override
        public int getIntrinsicWidth() {
            return intrinsicSize;
        }

        @Override
        public int getIntrinsicHeight() {
            return intrinsicSize;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w > 0 && h > 0 && w != h) {
                int side = Math.min(w, h);
                int left = b.left + (w - side) / 2;
                int top = b.top + (h - side) / 2;
                int savedL = b.left;
                int savedT = b.top;
                int savedR = b.right;
                int savedB = b.bottom;
                b.set(left, top, left + side, top + side);
                try {
                    super.draw(canvas);
                } finally {
                    b.set(savedL, savedT, savedR, savedB);
                }
                return;
            }
            super.draw(canvas);
        }
    }

    private static Bitmap infoBitmap() {
        if (infoIcon != null) {
            return infoIcon;
        }
        int size = 96;
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint();
        paint.setAntiAlias(true);
        paint.setColor(0xFFFFFFFF);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(size * 0.075f);
        canvas.drawCircle(size / 2f, size / 2f, size * 0.38f, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(size / 2f, size * 0.33f, size * 0.052f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(size * 0.08f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawLine(size / 2f, size * 0.47f, size / 2f, size * 0.68f, paint);
        infoIcon = bitmap;
        return bitmap;
    }

    private static void showFullscreenRestore(View button) {
        if (button == null) {
            return;
        }
        HIDDEN_FULLSCREEN.remove(button);
        if (button.getVisibility() != View.VISIBLE) {
            button.setVisibility(View.VISIBLE);
        }
    }

    private static void releaseFullscreenHide(View button) {
        if (button == null || !Boolean.TRUE.equals(HIDDEN_FULLSCREEN.get(button))) {
            return;
        }
        button.setVisibility(View.VISIBLE);
        HIDDEN_FULLSCREEN.remove(button);
    }

    private static void hideOneFullscreen(View button, boolean on, boolean log) {
        if (button == null || !on) {
            return;
        }
        if (button.getVisibility() == View.GONE) {
            return;
        }
        button.setVisibility(View.GONE);
        HIDDEN_FULLSCREEN.put(button, Boolean.TRUE);
        if (log && !loggedFullscreenHide) {
            loggedFullscreenHide = true;
            XposedBridge.log(TAG + ": hid the fullscreen button");
        }
    }

    /** Caption buttons must keep their own clicks. A drag-to-restore on them turns a long-press into the maximize animation. */
    private static boolean captionControl(View view) {
        if (PIN_TAG.equals(view.getTag()) || BACK_TAG.equals(view.getTag())) {
            return true;
        }
        int id = view.getId();
        Context ctx = view.getContext();
        if (id == sysUiId(ctx, IDX_MAXIMIZE_BUTTON) || id == sysUiId(ctx, IDX_TOGGLE_FREEFORM)
                || id == sysUiId(ctx, IDX_TOGGLE_IMMERSIVE) || id == sysUiId(ctx, IDX_FULLSCREEN_BUTTON)
                || id == sysUiId(ctx, IDX_EXPAND_MENU_BUTTON) || id == sysUiId(ctx, IDX_MINIMIZE_WINDOW)
                || id == sysUiId(ctx, IDX_OPEN_MENU_BUTTON) || id == sysUiId(ctx, IDX_CLOSE_WINDOW)
                || id == sysUiId(ctx, IDX_APP_ICON)) {
            return true;
        }
        String name = view.getClass().getName();
        return name.indexOf("CaptionButton") >= 0;
    }

    private static void addBackButton(Object decor, View root, boolean on) {
        View icon = findSysUiView(root, IDX_APP_ICON);
        View menu = findSysUiView(root, IDX_OPEN_MENU_BUTTON);
        View anchor = menu != null ? menu : icon;
        if (!(anchor != null && anchor.getParent() instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) anchor.getParent();
        View back = findTagged(group, BACK_TAG);
        if (!on) {
            if (back != null) {
                back.setVisibility(View.GONE);
            }
            return;
        }
        if (back == null) {
            ImageView created = new ImageView(anchor.getContext());
            created.setTag(BACK_TAG);
            created.setScaleType(ImageView.ScaleType.CENTER);
            created.setMinimumWidth(0);
            created.setMinimumHeight(0);
            created.setClickable(true);
            created.setFocusable(false);
            int index = group.indexOfChild(anchor);
            group.addView(created, index < 0 ? 0 : index);
            placeBackButton(icon != null ? icon : anchor, created);
            View minimize = findSysUiView(root, IDX_MINIMIZE_WINDOW);
            if (minimize != null) {
                SysUiHelpers.copyBackground(minimize, created);
                matchPinColor(minimize, created);
            }
            created.setImageBitmap(backBitmap());
            created.setContentDescription("Back");
            setPinHover(created, "Back");
            created.setOnClickListener(BACK_CLICK_LISTENER);
            back = created;
            if (!loggedBack) {
                loggedBack = true;
                XposedBridge.log(TAG + ": back button added");
            }
        } else {
            placeBackButton(icon != null ? icon : anchor, back);
            if (back instanceof ImageView) {
                View minimize = findSysUiView(root, IDX_MINIMIZE_WINDOW);
                if (minimize != null) {
                    matchPinColor(minimize, (ImageView) back);
                }
            }
        }
        BACK_DECORS.put(back, new WeakReference<Object>(decor));
        back.setVisibility(View.VISIBLE);
        if (back instanceof ImageView) {
            back.setAlpha(1f);
            ((ImageView) back).setImageAlpha(255);
        }
    }

    /**
     * The menu chip keeps its click listener. Its black plate was wider than the round
     * icon and covered the first tab, so the plate is removed and the control is squared
     * to the icon height when chevron hiding is active.
     */
    private static void fitOpenMenu(View root, boolean hideChevron) {
        if (!hideChevron) {
            return;
        }
        View menu = findSysUiView(root, IDX_OPEN_MENU_BUTTON);
        final View icon = findSysUiView(root, IDX_APP_ICON);
        if (!(menu instanceof ViewGroup) || icon == null) {
            return;
        }
        final ViewGroup group = (ViewGroup) menu;
        stripChip(group, icon);
        if (MENU_SHRUNK.containsKey(group)) {
            return;
        }
        MENU_SHRUNK.put(group, Boolean.TRUE);
        group.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                    int oldLeft, int oldTop, int oldRight, int oldBottom) {
                int dispId = SysUiHelpers.getViewDisplayId(group);
                if (modificationsOnForDisplay(group, dispId)
                        && ModConfig.getBoolean(group.getContext(), ModConfig.KEY_HIDE_APP_CHEVRON, true)) {
                    stripChip(group, icon);
                }
            }
        });
    }

    private static void stripChip(ViewGroup group, View icon) {
        group.setMinimumWidth(0);
        group.setPadding(0, 0, 0, 0);
        group.setTouchDelegate(null);
        group.setBackground(null);
        icon.setBackground(null);
        icon.setPadding(0, 0, 0, 0);
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == icon || containsView(child, icon)) {
                continue;
            }
            if (child.getVisibility() != View.GONE) {
                child.setVisibility(View.GONE);
            }
        }
        clearHorizontalMargins(icon);
        int side = icon.getHeight();
        if (side <= 0 && icon.getLayoutParams() != null && icon.getLayoutParams().height > 0) {
            side = icon.getLayoutParams().height;
        }
        if (side <= 0) {
            return;
        }
        ViewGroup.LayoutParams iconParams = icon.getLayoutParams();
        if (iconParams != null && iconParams.width != side) {
            iconParams.width = side;
            icon.setLayoutParams(iconParams);
        }
        applyMenuWidth(group, side);
    }

    private static boolean containsView(View parent, View child) {
        android.view.ViewParent current = child.getParent();
        while (current instanceof View) {
            if (current == parent) {
                return true;
            }
            current = current.getParent();
        }
        return false;
    }

    private static void applyMenuWidth(View menu, int width) {
        if (width <= 0) {
            return;
        }
        ViewGroup.LayoutParams params = menu.getLayoutParams();
        if (params == null || params.width == width) {
            return;
        }
        params.width = width;
        menu.setLayoutParams(params);
    }

    private static void clearHorizontalMargins(View view) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) {
            return;
        }
        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
        if (margins.leftMargin == 0 && margins.rightMargin == 0
                && margins.getMarginStart() == 0 && margins.getMarginEnd() == 0) {
            return;
        }
        margins.leftMargin = 0;
        margins.rightMargin = 0;
        margins.setMarginStart(0);
        margins.setMarginEnd(0);
        view.setLayoutParams(margins);
    }

    private static void placeBackButton(View icon, View back) {
        ViewGroup.LayoutParams dst = back.getLayoutParams();
        if (dst == null) {
            return;
        }
        int side = 0;
        if (icon != null) {
            side = icon.getHeight();
            if (side <= 0 && icon.getLayoutParams() != null) {
                side = icon.getLayoutParams().height;
            }
        }
        if (side <= 0) {
            side = dst.height > 0 ? dst.height : 48;
        }
        dst.width = side;
        dst.height = ViewGroup.LayoutParams.MATCH_PARENT;
        try {
            Field gravity = dst.getClass().getField("gravity");
            gravity.setInt(dst, Gravity.CENTER_VERTICAL);
        } catch (Throwable ignored) {}
        back.setLayoutParams(dst);
    }

    private static Bitmap backBitmap() {
        if (backIcon != null) {
            return backIcon;
        }
        int size = 64;
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint();
        paint.setAntiAlias(true);
        paint.setColor(0xFFFFFFFF);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(size * 0.07f);
        float mid = size / 2f;
        canvas.drawLine(size * 0.58f, size * 0.34f, size * 0.40f, mid, paint);
        canvas.drawLine(size * 0.40f, mid, size * 0.58f, size * 0.66f, paint);
        backIcon = bitmap;
        return bitmap;
    }

    private static final ThreadLocal<Boolean> ENTERING_IMMERSIVE = new ThreadLocal<Boolean>();
    private static final ThreadLocal<Rect> IMMERSIVE_BOUNDS = new ThreadLocal<Rect>();

    /** Back goes to this window's task only, after that task is the focused one. */
    private static void sendBackToWindow(Object decor, final View button) {
        Object task = field(decor, "mTaskInfo");
        Integer id = taskId(task);
        if (id == null || button == null) {
            return;
        }
        final int dispId = displayId(task, button);
        try {
            Class<?> manager = Class.forName("android.app.ActivityTaskManager");
            Object service = manager.getMethod("getService").invoke(null);
            service.getClass().getMethod("setFocusedTask", int.class).invoke(service, id);
        } catch (Throwable error) {
            if (!loggedBackFocus) {
                loggedBackFocus = true;
                XposedBridge.log(TAG + ": window back could not focus its task: " + error);
            }
            return;
        }
        final Context ctx = button.getContext();
        SysUiHelpers.MAIN_HANDLER.postDelayed(new Runnable() {
            @Override
            public void run() {
                long when = SystemClock.uptimeMillis();
                injectBack(ctx, dispId, KeyEvent.ACTION_DOWN, when);
                injectBack(ctx, dispId, KeyEvent.ACTION_UP, when);
            }
        }, 35L);
    }

    private static int displayId(Object task, View button) {
        if (button != null) {
            try {
                if (button.getDisplay() != null) {
                    return button.getDisplay().getDisplayId();
                }
            } catch (Throwable ignored) {}
        }
        Object dispObj = field(task, "displayId");
        if (dispObj instanceof Integer) {
            return ((Integer) dispObj).intValue();
        }
        return Display.DEFAULT_DISPLAY;
    }

    private static boolean injectBack(Context context, int displayId, int action, long when) {
        if (context == null) {
            return false;
        }
        try {
            KeyEvent event = new KeyEvent(
                    when, when, action, KeyEvent.KEYCODE_BACK, 0, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM,
                    InputDevice.SOURCE_KEYBOARD);
            try {
                event.getClass().getMethod("setDisplayId", int.class).invoke(event, Integer.valueOf(displayId));
            } catch (Throwable ignored) {}
            InputManager input = (InputManager) context.getSystemService(Context.INPUT_SERVICE);
            if (input == null) {
                return false;
            }
            Class<?> inputEvent = Class.forName("android.view.InputEvent");
            Object injected = input.getClass()
                    .getMethod("injectInputEvent", inputEvent, int.class)
                    .invoke(input, event, Integer.valueOf(0));
            return Boolean.TRUE.equals(injected);
        } catch (Throwable error) {
            return false;
        }
    }

    private static View findTaggedInAncestors(View start, String tag) {
        View current = start;
        for (int depth = 0; current != null && depth < 8; depth++) {
            if (current instanceof ViewGroup) {
                View found = findTagged((ViewGroup) current, tag);
                if (found != null) {
                    return found;
                }
            }
            current = current.getParent() instanceof View ? (View) current.getParent() : null;
        }
        return null;
    }

    private static View findTagged(ViewGroup group, String tag) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (tag.equals(child.getTag())) {
                return child;
            }
        }
        return null;
    }

    private static View findPin(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (PIN_TAG.equals(child.getTag())) {
                return child;
            }
        }
        return null;
    }

    private static void togglePin(Object decor, View button) {
        try {
            Integer id = taskId(field(decor, "mTaskInfo"));
            if (id == null) {
                return;
            }
            rememberChrome(decor);
            boolean pinned = PINNED_IDS.contains(id);
            if (pinned) {
                PINNED_IDS.remove(id);
                refreshPinnedSurfaces();
                releasePinLayer(decor);
            } else {
                TaskChrome chrome = TASK_CHROME.get(id);
                if (chrome != null) {
                    chrome.front = NEXT_FRONT_RANK.incrementAndGet();
                }
                PINNED_IDS.add(id);
                refreshPinnedSurfaces();
                raisePinned();
            }
            paintPin(button, !pinned);
            XposedBridge.log(TAG + ": window pin " + (!pinned ? "on" : "off"));
        } catch (Throwable ignored) {}
    }

    private static void releaseAllPinnedLayers() {
        ArrayList<Integer> ids = new ArrayList<Integer>(PINNED_IDS);
        PINNED_IDS.clear();
        refreshPinnedSurfaces();
        for (int i = 0; i < ids.size(); i++) {
            TaskChrome chrome = TASK_CHROME.get(ids.get(i));
            if (chrome != null && chrome.host != null) {
                releasePinLayer(chrome.host);
            }
        }
    }

    private static void releaseStuckAlwaysOnTop(Object decor, boolean on) {
        if (!on) {
            return;
        }
        Object task = field(decor, "mTaskInfo");
        Integer id = taskId(task);
        if (id == null || CLEARED_ALWAYS_ON_TOP.contains(id) || !taskIsAlwaysOnTop(task)) {
            return;
        }
        if (setAlwaysOnTop(decor, false)) {
            CLEARED_ALWAYS_ON_TOP.add(id);
            XposedBridge.log(TAG + ": cleared always-on-top");
        }
    }

    private static boolean setAlwaysOnTop(Object decor, boolean alwaysOnTop) {
        try {
            Object task = field(decor, "mTaskInfo");
            Object organizer = field(decor, "mTaskOrganizer");
            Object token = task == null ? null : field(task, "token");
            if (task == null || organizer == null || token == null) {
                return false;
            }
            Object wct = SysUiHelpers.newWct(decor.getClass().getClassLoader());
            if (wct == null) {
                return false;
            }
            Method setAlways = null;
            Method[] methods = wct.getClass().getMethods();
            for (int i = 0; i < methods.length; i++) {
                Class<?>[] params = methods[i].getParameterTypes();
                if ("setAlwaysOnTop".equals(methods[i].getName())
                        && params.length == 2
                        && params[1] == boolean.class) {
                    setAlways = methods[i];
                    break;
                }
            }
            Method apply = null;
            Class<?> orgType = organizer.getClass();
            while (orgType != null && apply == null) {
                Method[] orgMethods = orgType.getDeclaredMethods();
                for (int i = 0; i < orgMethods.length; i++) {
                    if ("applyTransaction".equals(orgMethods[i].getName())
                            && orgMethods[i].getParameterTypes().length == 1) {
                        apply = orgMethods[i];
                        break;
                    }
                }
                orgType = orgType.getSuperclass();
            }
            if (setAlways == null || apply == null) {
                return false;
            }
            setAlways.invoke(wct, token, Boolean.valueOf(alwaysOnTop));
            apply.setAccessible(true);
            apply.invoke(organizer, wct);
            return true;
        } catch (Throwable error) {
            return false;
        }
    }

    private static boolean taskIsAlwaysOnTop(Object task) {
        if (task == null) {
            return false;
        }
        try {
            Object config = task.getClass().getMethod("getConfiguration").invoke(task);
            Object window = config == null ? null : field(config, "windowConfiguration");
            if (window == null) {
                return false;
            }
            Object value = window.getClass().getMethod("isAlwaysOnTop").invoke(window);
            return Boolean.TRUE.equals(value);
        } catch (Throwable error) {
            return false;
        }
    }

    static Integer taskId(Object task) {
        Object value = field(task, "taskId");
        return value instanceof Integer ? (Integer) value : null;
    }

    private static void rememberChrome(Object decor) {
        Object info = field(decor, "mTaskInfo");
        Integer id = taskId(info);
        if (id == null) {
            return;
        }
        TaskChrome chrome = TASK_CHROME.get(id);
        if (chrome == null) {
            TaskChrome created = new TaskChrome(id.intValue());
            TaskChrome prev = TASK_CHROME.putIfAbsent(id, created);
            chrome = prev != null ? prev : created;
        }
        chrome.host = decor;
        if (info != null) {
            chrome.info = info;
            chrome.displayId = displayId(info, null);
        }
        Object task = field(decor, "mTaskSurface");
        if (surfaceValid(task)) {
            boolean changed = chrome.task != task;
            if (chrome.task != null && changed) {
                SURFACE_TO_TASK.remove(chrome.task, chrome);
            }
            chrome.task = task;
            SURFACE_TO_TASK.put(task, chrome);
            if (changed && PINNED_IDS.contains(id)) {
                refreshPinnedSurfaces();
            }
        }
    }

    static boolean surfaceValid(Object surface) {
        if (surface == null) {
            return false;
        }
        try {
            Method validMethod = surfaceIsValidMethod;
            if (validMethod == null) {
                validMethod = surface.getClass().getMethod("isValid");
                surfaceIsValidMethod = validMethod;
            }
            Object value = validMethod.invoke(surface);
            return !Boolean.FALSE.equals(value);
        } catch (Throwable error) {
            return true;
        }
    }

    private static void raisePinned() {
        if (!hasPinnedTasks) {
            return;
        }
        applyPinOrder();
        if (pinOrderPosted) {
            return;
        }
        pinOrderPosted = true;
        try {
            SysUiHelpers.MAIN_HANDLER.post(new Runnable() {
                @Override
                public void run() {
                    applyPinOrder();
                    SysUiHelpers.MAIN_HANDLER.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            pinOrderPosted = false;
                            if (hasPinnedTasks) {
                                applyPinOrder();
                            }
                        }
                    }, 400L);
                }
            });
        } catch (Throwable error) {
            pinOrderPosted = false;
        }
    }

    private static void applyPinOrder() {
        if (!hasPinnedTasks) {
            return;
        }
        PinnedSnapshot snap = pinnedSnapshot;
        if (snap.surfaces.length == 0) {
            return;
        }
        Object sample = null;
        for (int i = 0; i < snap.surfaces.length; i++) {
            if (surfaceValid(snap.surfaces[i])) {
                sample = snap.surfaces[i];
                break;
            }
        }
        if (sample == null) {
            return;
        }
        Object txn = null;
        try {
            txn = newTransaction(sample);
            if (txn == null || !ensureApply(txn) || layerMethod == null) {
                return;
            }
            boolean stamped = false;
            PIN_STAMPING.set(Boolean.TRUE);
            try {
                for (int i = 0; i < snap.surfaces.length; i++) {
                    Object surf = snap.surfaces[i];
                    if (!surfaceValid(surf)) {
                        continue;
                    }
                    layerMethod.invoke(txn, surf, Integer.valueOf(snap.layers[i]));
                    stamped = true;
                }
                if (stamped) {
                    applyMethod.invoke(txn);
                    if (!loggedPinRaise) {
                        loggedPinRaise = true;
                        XposedBridge.log(TAG + ": pinned windows kept above");
                    }
                }
            } finally {
                PIN_STAMPING.remove();
            }
        } catch (Throwable ignored) {
            PIN_STAMPING.remove();
        } finally {
            SysUiHelpers.closeTransaction(txn);
        }
    }

    private static void refreshPinnedSurfaces() {
        if (PINNED_IDS.isEmpty()) {
            PINNED_TASK_LAYERS.clear();
            pinnedSnapshot = new PinnedSnapshot(new Object[0], new int[0]);
            hasPinnedTasks = false;
            return;
        }
        ArrayList<TaskChrome> pins = collectPinnedChrome();
        if (pins.isEmpty()) {
            PINNED_TASK_LAYERS.clear();
            pinnedSnapshot = new PinnedSnapshot(new Object[0], new int[0]);
            hasPinnedTasks = !PINNED_IDS.isEmpty();
            return;
        }
        Object[] surfaces = new Object[pins.size()];
        int[] layers = new int[pins.size()];
        PINNED_TASK_LAYERS.clear();
        int currentDisp = Integer.MIN_VALUE;
        int rankOnDisplay = 0;
        for (int i = 0; i < pins.size(); i++) {
            TaskChrome chrome = pins.get(i);
            if (chrome.displayId != currentDisp) {
                currentDisp = chrome.displayId;
                rankOnDisplay = 0;
            }
            int layer = 1000000 + rankOnDisplay;
            rankOnDisplay++;
            surfaces[i] = chrome.task;
            layers[i] = layer;
            PINNED_TASK_LAYERS.put(Integer.valueOf(chrome.id), Integer.valueOf(layer));
        }
        pinnedSnapshot = new PinnedSnapshot(surfaces, layers);
        hasPinnedTasks = true;
    }

    private static ArrayList<TaskChrome> collectPinnedChrome() {
        ArrayList<Integer> ids = new ArrayList<Integer>(PINNED_IDS);
        ArrayList<TaskChrome> pins = new ArrayList<TaskChrome>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            TaskChrome chrome = TASK_CHROME.get(ids.get(i));
            if (chrome != null && surfaceValid(chrome.task)) {
                pins.add(chrome);
            }
        }
        if (pins.size() > 1) {
            Collections.sort(pins, new Comparator<TaskChrome>() {
                @Override
                public int compare(TaskChrome a, TaskChrome b) {
                    int d = Integer.compare(a.displayId, b.displayId);
                    if (d != 0) {
                        return d;
                    }
                    int f = Integer.compare(a.front, b.front);
                    return f != 0 ? f : Integer.compare(a.id, b.id);
                }
            });
        }
        return pins;
    }

    /** Updates MRU front rank for both pinned and unpinned tasks. Returns true if the task is pinned. */
    private static boolean noteFront(Object taskInfo) {
        Integer id = taskId(taskInfo);
        if (id == null) {
            return false;
        }
        TaskChrome chrome = TASK_CHROME.get(id);
        if (chrome != null) {
            chrome.info = taskInfo;
            chrome.displayId = displayId(taskInfo, null);
            chrome.front = NEXT_FRONT_RANK.incrementAndGet();
        }
        return PINNED_IDS.contains(id);
    }

    private static TaskChrome findFrontActiveChrome(int excludeTaskId, int displayId) {
        TaskChrome best = null;
        for (TaskChrome c : TASK_CHROME.values()) {
            if (c == null || c.id == excludeTaskId || c.info == null) continue;
            if (PINNED_IDS.contains(Integer.valueOf(c.id))) continue;
            if (c.displayId != displayId) continue;
            Object cToken = field(c.info, "token");
            if (cToken == null) continue;
            boolean cFocused = Boolean.TRUE.equals(field(c.info, "isFocused"));
            if (cFocused) {
                return c;
            }
            if (best == null || c.front > best.front) {
                best = c;
            }
        }
        return best;
    }

    private static void releasePinLayer(Object decor) {
        try {
            Object task = field(decor, "mTaskSurface");
            Object taskInfo = field(decor, "mTaskInfo");
            Object organizer = field(decor, "mTaskOrganizer");
            Object token = taskInfo != null ? field(taskInfo, "token") : null;
            Integer unpinnedId = taskId(taskInfo);
            int dispId = displayId(taskInfo, null);
            boolean isFocused = taskInfo != null && Boolean.TRUE.equals(field(taskInfo, "isFocused"));
            TaskChrome activeChrome = (!isFocused && unpinnedId != null)
                    ? findFrontActiveChrome(unpinnedId.intValue(), dispId)
                    : null;
            Object activeToken = (activeChrome != null && activeChrome.info != null)
                    ? field(activeChrome.info, "token")
                    : null;

            if (surfaceValid(task)) {
                ensureRelativeLayer(task);
                Object txn = null;
                try {
                    txn = newTransaction(task);
                    if (txn != null && layerMethod != null && ensureApply(txn)) {
                        PIN_STAMPING.set(Boolean.TRUE);
                        try {
                            if (activeChrome != null && surfaceValid(activeChrome.task) && relativeLayerMethod != null) {
                                // Visually tuck the unpinned window right behind the active window immediately.
                                relativeLayerMethod.invoke(txn, task, activeChrome.task, Integer.valueOf(-1));
                            } else {
                                // Place just above normal task layers before WM natively reassigns child layers.
                                layerMethod.invoke(txn, task, Integer.valueOf(20000));
                            }
                            applyMethod.invoke(txn);
                        } finally {
                            PIN_STAMPING.remove();
                        }
                    }
                } finally {
                    SysUiHelpers.closeTransaction(txn);
                }
            }

            if (organizer != null && token != null) {
                // Two separate transactions ensure WindowManagerService commits a real z-order
                // change and natively runs assignChildLayers() for all tasks on the display.
                Object wctDown = SysUiHelpers.newWct(decor.getClass().getClassLoader());
                Object wctUp = SysUiHelpers.newWct(decor.getClass().getClassLoader());
                if (wctDown != null && wctUp != null) {
                    XposedHelpers.callMethod(wctDown, "reorder", token, false);
                    XposedHelpers.callMethod(organizer, "applyTransaction", wctDown);

                    XposedHelpers.callMethod(wctUp, "reorder", token, true);
                    if (activeToken != null) {
                        // Keep the active window on top, placing the unpinned window right behind it.
                        XposedHelpers.callMethod(wctUp, "reorder", activeToken, true);
                    }
                    XposedHelpers.callMethod(organizer, "applyTransaction", wctUp);
                }
            }

            if (hasPinnedTasks) {
                raisePinned();
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": releasePinLayer failed: " + t);
        }
    }

    private static boolean ensureRelativeLayer(Object sample) {
        if (relativeLayerMethod != null && layerMethod != null) {
            return true;
        }
        try {
            ClassLoader loader = sample.getClass().getClassLoader();
            Class<?> surfaceClass = Class.forName("android.view.SurfaceControl", false, loader);
            Class<?> txnClass = transactionClass != null
                    ? transactionClass
                    : Class.forName("android.view.SurfaceControl$Transaction", false, loader);
            transactionClass = txnClass;
            relativeLayerMethod = txnClass.getMethod(
                    "setRelativeLayer", surfaceClass, surfaceClass, int.class);
            layerMethod = txnClass.getMethod("setLayer", surfaceClass, int.class);
            if (transactionCtor == null) {
                transactionCtor = txnClass.getDeclaredConstructor();
            }
            return true;
        } catch (Throwable error) {
            return false;
        }
    }

    private static boolean ensureApply(Object txn) {
        if (applyMethod != null) {
            return true;
        }
        try {
            Class<?> txnClass = transactionClass != null ? transactionClass : txn.getClass();
            transactionClass = txnClass;
            applyMethod = txnClass.getMethod("apply");
            return true;
        } catch (Throwable error) {
            return false;
        }
    }

    private static boolean ensureCornerRadius(Object txn) {
        if (cornerRadiusMethod != null) {
            return true;
        }
        try {
            ClassLoader loader = txn.getClass().getClassLoader();
            Class<?> surfaceClass = Class.forName("android.view.SurfaceControl", false, loader);
            Class<?> txnClass = transactionClass != null ? transactionClass : txn.getClass();
            transactionClass = txnClass;
            cornerRadiusMethod = txnClass.getMethod("setCornerRadius", surfaceClass, float.class);
            return true;
        } catch (Throwable error) {
            return false;
        }
    }

    static Object newTransaction(Object sample) {
        try {
            if (!ensureRelativeLayer(sample) || transactionCtor == null) {
                return null;
            }
            return transactionCtor.newInstance();
        } catch (Throwable error) {
            return null;
        }
    }

    static final class TaskChrome {
        final int id;
        volatile Object task;
        volatile Object host;
        volatile Object info;
        volatile int displayId;
        volatile int front;

        volatile Rect snappedBounds;

        TaskChrome(int id) {
            this.id = id;
        }
    }

    private static void paintPin(View button, boolean pinned) {
        if (button instanceof ImageView) {
            ((ImageView) button).setImageBitmap(pinBitmap(pinned));
        }
        String label = pinned ? "Unpin" : "Pin";
        button.setContentDescription(label);
        setPinHover(button, label);
    }

    private static void matchPinColor(View source, ImageView pin) {
        if (source == null || pin == null) {
            return;
        }
        if (source instanceof ImageView) {
            ColorStateList tint = ((ImageView) source).getImageTintList();
            if (tint == null) {
                return;
            }
            int[] state = source.getDrawableState();
            int color = tint.getColorForState(state, 0xFFFFFFFF);
            pin.setImageTintList(ColorStateList.valueOf(color));
            return;
        }
        try {
            Object tint = source.getClass().getMethod("getImageTintList").invoke(source);
            if (tint == null) {
                return;
            }
            int[] state = source.getDrawableState();
            int color = ((ColorStateList) tint).getColorForState(state, 0xFFFFFFFF);
            pin.setImageTintList(ColorStateList.valueOf(color));
        } catch (Throwable ignored) {}
    }

    private static void setPinHover(View button, String label) {
        button.setTooltipText(label);
        Class<?> cls = button.getClass();
        Method hover = SEM_HOVER_METHOD_CACHE.get(cls);
        if (hover == null) {
            Class<?> type = cls;
            while (type != null) {
                try {
                    hover = type.getDeclaredMethod("semSetHoverPopupType", int.class);
                    hover.setAccessible(true);
                    break;
                } catch (NoSuchMethodException missing) {
                    type = type.getSuperclass();
                } catch (Throwable ignored) {
                    break;
                }
            }
            SEM_HOVER_METHOD_CACHE.put(cls, hover != null ? hover : MISSING_METHOD);
        }
        if (hover != null && hover != MISSING_METHOD) {
            try {
                hover.invoke(button, Integer.valueOf(0));
            } catch (Throwable ignored) {}
        }
    }

    private static Bitmap pinBitmap(boolean pinned) {
        Bitmap cached = pinned ? unpinIcon : pinIcon;
        if (cached != null) {
            return cached;
        }
        int size = 64;
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint();
        paint.setAntiAlias(true);
        paint.setColor(0xFFFFFFFF);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);

        canvas.save();
        canvas.rotate(45f, size / 2f, size / 2f);
        // Pushpin head + body + needle
        Path head = new Path();
        head.moveTo(size * 0.34f, size * 0.20f);
        head.lineTo(size * 0.66f, size * 0.20f);
        head.lineTo(size * 0.60f, size * 0.42f);
        head.lineTo(size * 0.72f, size * 0.54f);
        head.lineTo(size * 0.28f, size * 0.54f);
        head.lineTo(size * 0.40f, size * 0.42f);
        head.close();

        if (pinned) {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawPath(head, paint);
        } else {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(size * 0.065f);
            canvas.drawPath(head, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(size * 0.075f);
        canvas.drawLine(size * 0.50f, size * 0.54f, size * 0.50f, size * 0.84f, paint);
        canvas.restore();

        if (pinned) {
            unpinIcon = bitmap;
        } else {
            pinIcon = bitmap;
        }
        return bitmap;
    }

    private static void copyPinSize(View from, View to) {
        ViewGroup.LayoutParams src = from.getLayoutParams();
        ViewGroup.LayoutParams dst = to.getLayoutParams();
        if (src == null || dst == null) {
            return;
        }
        dst.width = src.width;
        dst.height = src.height;
        int padW = src.width > 0 ? Math.max(2, Math.round(src.width * 0.22f)) : SysUiHelpers.px(to.getContext(), 6);
        int padH = src.height > 0 ? Math.max(2, Math.round(src.height * 0.22f)) : SysUiHelpers.px(to.getContext(), 6);
        to.setPadding(padW, padH, padW, padH);
        if (src instanceof ViewGroup.MarginLayoutParams && dst instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams sm = (ViewGroup.MarginLayoutParams) src;
            ViewGroup.MarginLayoutParams dm = (ViewGroup.MarginLayoutParams) dst;
            dm.leftMargin = sm.leftMargin;
            dm.topMargin = sm.topMargin;
            dm.rightMargin = sm.rightMargin;
            dm.bottomMargin = sm.bottomMargin;
        }
        try {
            Field gravity = dst.getClass().getField("gravity");
            int value = gravity.getInt(dst);
            if (value < 0) {
                value = 0;
            }
            gravity.setInt(dst, (value & ~0x70) | Gravity.CENTER_VERTICAL);
        } catch (Throwable ignored) {}
        to.setLayoutParams(dst);
    }

    private static boolean effectsOn(Context ctx) {
        if (effectsWatching) {
            return effectsActive;
        }
        Context src = ctx != null ? ctx : systemUiContext;
        if (src == null) {
            return false;
        }
        try {
            return Settings.Global.getInt(src.getContentResolver(), EFFECTS_KEY, 0) == 1;
        } catch (Throwable error) {
            return false;
        }
    }

    private static boolean modificationsOn(View view) {
        return modificationsOnForDisplay(view,
                view != null ? SysUiHelpers.getViewDisplayId(view) : Display.DEFAULT_DISPLAY);
    }

    static boolean modificationsOnForDisplay(View view, int displayId) {
        Context context = null;
        try {
            if (view != null) {
                context = view.getContext();
            }
        } catch (Throwable ignored) {}
        if (context == null) {
            context = systemUiContext;
        }
        if (context == null) {
            return false;
        }
        try {
            if (!ModConfig.isModuleEnabled(context)) {
                return false;
            }
            if (displayId > Display.DEFAULT_DISPLAY) {
                return true;
            }
            return effectsOn(context);
        } catch (Throwable error) {
            return false;
        }
    }

    private static boolean hasAnyModifiedDisplay() {
        Context ctx = systemUiContext;
        if (ctx == null || !ModConfig.isModuleEnabled(ctx)) {
            return false;
        }
        if (effectsOn(ctx)) {
            return true;
        }
        for (TaskChrome chrome : TASK_CHROME.values()) {
            if (chrome != null && chrome.displayId > Display.DEFAULT_DISPLAY) {
                return true;
            }
        }
        return false;
    }

    private static boolean topEdgeMaximizeOn() {
        Context ctx = systemUiContext;
        return ctx != null
                && ModConfig.isModuleEnabled(ctx)
                && hasAnyModifiedDisplay()
                && ModConfig.getBoolean(ctx, ModConfig.KEY_TOP_EDGE_MAXIMIZE, true);
    }

    private static final XC_MethodHook MAXIMIZE_INSTEAD_OF_EXIT = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!topEdgeMaximizeOn()) {
                return;
            }
            Object result = param.getResult();
            if (!(result instanceof Enum)) {
                return;
            }
            if (!"TO_FULLSCREEN_INDICATOR".equals(((Enum<?>) result).name())) {
                return;
            }
            try {
                @SuppressWarnings({"unchecked", "rawtypes"})
                Object maximized = Enum.valueOf((Class) result.getClass(), "TO_DESKTOP_MAXIMIZED_WINDOW");
                param.setResult(maximized);
                if (!loggedIndicator) {
                    loggedIndicator = true;
                    XposedBridge.log(TAG + ": top drop maximizes inside DeX");
                }
            } catch (Throwable ignored) {}
        }
    };

    private static final XC_MethodHook COLLAPSE_STATUS_HEIGHT = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (param.args.length == 0 || !(param.args[0] instanceof Context)) {
                return;
            }
            Context argCtx = (Context) param.args[0];
            if (systemUiContext == null) {
                Context appCtx = argCtx.getApplicationContext();
                systemUiContext = appCtx != null ? appCtx : argCtx;
            }
            watchStatusInset(systemUiContext);
            if (collapseStatus && SysUiHelpers.isDefaultDisplayContext(argCtx)) {
                param.setResult(Integer.valueOf(0));
            }
        }
    };

    private static final XC_MethodHook REMEMBER_STATUS_BAR = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            statusBarController = param.thisObject;
        }
    };

    private static final XC_MethodHook KEEP_STATUS_COLLAPSED = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!collapseStatus) {
                return;
            }
            try {
                Object controller = param.thisObject;
                Field height = cachedField(controller.getClass(), "mBarHeight");
                if (height != null) {
                    height.setInt(controller, 0);
                }
                Object state = field(controller, "mCurrentState");
                clearFlag(state, "mForceStatusBarVisible");
                clearFlag(state, "mOngoingProcessRequiresStatusBarVisible");
            } catch (Throwable ignored) {}
        }
    };

    private static void clearFlag(Object target, String name) {
        if (target == null) {
            return;
        }
        Field found = cachedField(target.getClass(), name);
        if (found == null) {
            return;
        }
        try {
            if (!found.getBoolean(target)) {
                return;
            }
            found.setBoolean(target, false);
            if (!loggedStatusHold) {
                loggedStatusHold = true;
                XposedBridge.log(TAG + ": kept the status bar collapsed");
            }
        } catch (Throwable ignored) {}
    }

    private static void watchStatusInset(final Context context) {
        if (insetWatching || context == null) {
            return;
        }
        synchronized (INSET_WATCH_GUARD) {
            if (insetWatching) {
                return;
            }
            insetWatching = true;
        }
        final Context appCtx = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        collapseStatus = readStatusInset(appCtx);
        try {
            effectsActive = Settings.Global.getInt(appCtx.getContentResolver(), EFFECTS_KEY, 0) == 1;
            Uri effectsUri = Settings.Global.getUriFor(EFFECTS_KEY);
            appCtx.getContentResolver().registerContentObserver(
                    effectsUri, false, new ContentObserver(SysUiHelpers.MAIN_HANDLER) {
                        @Override
                        public void onChange(boolean selfChange) {
                            boolean next = false;
                            try {
                                next = Settings.Global.getInt(appCtx.getContentResolver(), EFFECTS_KEY, 0) == 1;
                            } catch (Throwable ignored) {}
                            if (next == effectsActive) {
                                return;
                            }
                            effectsActive = next;
                            applyDefaultOpacityToKnown();
                            refreshKnownCaptions();
                            syncKeepAwakeWakeLock(appCtx);
                        }
                    });
            effectsWatching = true;
        } catch (Throwable ignored) {}
        try {
            Uri uri = Settings.Global.getUriFor(INSET_KEY);
            appCtx.getContentResolver().registerContentObserver(
                    uri, false, new ContentObserver(SysUiHelpers.MAIN_HANDLER) {
                        @Override
                        public void onChange(boolean selfChange) {
                            boolean next = readStatusInset(appCtx);
                            if (next == collapseStatus) {
                                return;
                            }
                            collapseStatus = next;
                            syncDesktopStatusHide();
                            XposedBridge.log(TAG + ": status inset " + (next ? "collapsed" : "restored"));
                            Object controller = statusBarController;
                            if (controller == null) {
                                return;
                            }
                            try {
                                controller.getClass().getMethod("refreshStatusBarHeight").invoke(controller);
                            } catch (Throwable ignored) {}
                        }
                    });
            syncDesktopStatusHide();
            XposedBridge.log(TAG + ": status inset " + (collapseStatus ? "collapsed" : "watching"));
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": status inset watch failed: " + error);
        }
        try {
            try {
                String existing = Settings.Global.getString(appCtx.getContentResolver(), "internaldex_shade_cmd");
                if (existing != null) {
                    lastHandledShadeCmd = existing;
                }
            } catch (Throwable ignored) {}
            Uri shadeUri = Settings.Global.getUriFor("internaldex_shade_cmd");
            appCtx.getContentResolver().registerContentObserver(
                    shadeUri, false, new ContentObserver(SysUiHelpers.MAIN_HANDLER) {
                        @Override
                        public void onChange(boolean selfChange) {
                            handleShadeCommand(appCtx);
                        }
                    });
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": shade command watch failed: " + error);
        }
    }

    private static volatile String lastHandledShadeCmd = "";
    private static volatile int lastExpandedShadeKind = 0; // 0 = closed, 1 = notifications, 2 = quick settings

    private static void handleShadeCommand(Context context) {
        if (context == null || !ModConfig.isModuleEnabled(context)) return;
        try {
            String cmd = Settings.Global.getString(context.getContentResolver(), "internaldex_shade_cmd");
            if (cmd == null || cmd.isEmpty() || cmd.equals(lastHandledShadeCmd)) {
                return;
            }
            lastHandledShadeCmd = cmd;
            boolean wantQs = cmd.startsWith("qs:");
            int targetKind = wantQs ? 2 : 1;
            Object sbManager = context.getSystemService("statusbar");
            if (sbManager == null) return;
            Method getService = sbManager.getClass().getDeclaredMethod("getService");
            getService.setAccessible(true);
            Object service = getService.invoke(sbManager);
            if (service == null) return;

            boolean panelExpanded = Boolean.TRUE.equals(
                    service.getClass().getMethod("getPanelExpandStateToType", int.class)
                            .invoke(service, Integer.valueOf(0)));

            if (panelExpanded && lastExpandedShadeKind == targetKind) {
                service.getClass().getMethod("collapsePanelsToType", int.class)
                        .invoke(service, Integer.valueOf(0));
                lastExpandedShadeKind = 0;
                XposedBridge.log(TAG + ": collapsed SystemUI shade");
            } else if (wantQs) {
                service.getClass().getMethod("expandSettingsPanelToType", String.class, int.class)
                        .invoke(service, null, Integer.valueOf(0));
                lastExpandedShadeKind = 2;
                XposedBridge.log(TAG + ": expanded SystemUI Quick Settings shade");
            } else {
                service.getClass().getMethod("expandNotificationsPanelToType", int.class)
                        .invoke(service, Integer.valueOf(0));
                lastExpandedShadeKind = 1;
                XposedBridge.log(TAG + ": expanded SystemUI Notifications shade");
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": handleShadeCommand failed: " + error);
        }
    }

    private static boolean readStatusInset(Context context) {
        try {
            return Settings.Global.getInt(context.getContentResolver(), INSET_KEY, 0) == 1;
        } catch (Throwable error) {
            return false;
        }
    }

    private static Field cachedField(Class<?> cls, String name) {
        if (cls == null || name == null) {
            return null;
        }
        ConcurrentHashMap<String, Field> classFields = FIELD_CACHE.get(cls);
        if (classFields == null) {
            classFields = new ConcurrentHashMap<String, Field>();
            ConcurrentHashMap<String, Field> prev = FIELD_CACHE.putIfAbsent(cls, classFields);
            if (prev != null) {
                classFields = prev;
            }
        }
        Field cached = classFields.get(name);
        if (cached == MISSING_FIELD) {
            return null;
        }
        if (cached == null) {
            Class<?> type = cls;
            while (type != null) {
                try {
                    cached = type.getDeclaredField(name);
                    cached.setAccessible(true);
                    break;
                } catch (NoSuchFieldException missing) {
                    type = type.getSuperclass();
                } catch (Throwable error) {
                    cached = null;
                    break;
                }
            }
            classFields.putIfAbsent(name, cached != null ? cached : MISSING_FIELD);
        }
        return cached;
    }

    static Object field(Object target, String name) {
        if (target == null || name == null) {
            return null;
        }
        Field cached = cachedField(target.getClass(), name);
        if (cached == null) {
            return null;
        }
        try {
            return cached.get(target);
        } catch (Throwable error) {
            return null;
        }
    }
}
