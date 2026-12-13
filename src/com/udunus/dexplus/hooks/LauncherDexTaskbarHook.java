package com.udunus.dexplus.hooks;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.SparseArray;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import com.udunus.dexplus.util.ModConfig;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Enables the Samsung DeX desktop taskbar, right-side status icons, live notification badge,
 * DeX notification/quick-settings/calendar/volume/audio panels, and native desktop home screen
 * options on the built-in tablet display while Internal DeX is active.
 */
public final class LauncherDexTaskbarHook {
    private static final String TAG = ModConfig.TAG;
    private static final String LAUNCHER = "com.sec.android.app.launcher";
    private static final String DEX_LISTENER =
            "com.honeyspace.ui.honeypots.dexpanel.notification.external.NotificationListener";
    private static final String INSET_KEY = "externaldex_status_inset";
    private static final String EFFECTS_KEY = ModConfig.EFFECTS_KEY;
    private static volatile boolean installed;
    private static final String HONEY_SPACE = "com.honeyspace.common.data.HoneySpaceInfo";
    private static final String COMBINED = "com.honeyspace.ui.common.dex.CombinedDexInfoImpl";
    private static final String INTERNAL_DEX = "IsInternalDex";
    private static final int ENABLING = 3;
    private static final int ENABLED = 4;
    private static final int DISPLAY_STANDALONE = 101;
    private static final int UNSET = Integer.MIN_VALUE;
    private static final long RESTART_COOLDOWN_MS = 15000L;
    private static final long STARTUP_FALSE_GRACE_MS = 3000L;
    private static final String PREF = "internaldex_state";
    private static final String PREF_ON = "internalDex";
    private static final String PREF_RESTART = "restartAt";
    private static final int SCALE_DEFAULT = 100;
    private static final int PANEL_WINDOW_TYPE = 2009;
    private static final int OVERLAY_WINDOW_TYPE = 2038;
    private static final String STATUS_POLICY = "immersive.status=*";

    private static final ThreadLocal<int[]> DEPTH = new ThreadLocal<int[]>() {
        @Override
        protected int[] initialValue() {
            return new int[1];
        }
    };

    private static final XC_MethodHook DEPTH_HOOK = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            taskbarSeen = true;
            DEPTH.get()[0]++;
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            DEPTH.get()[0]--;
        }
    };

    private static final ThreadLocal<int[]> CREATE_VIEW_CALLS = new ThreadLocal<int[]>();
    private static final ThreadLocal<int[]> KEEP_REAL_DEX_SPACE_DEPTH = new ThreadLocal<int[]>() {
        @Override
        protected int[] initialValue() {
            return new int[1];
        }
    };
    private static final ThreadLocal<int[]> IN_RETRY_DEPTH = new ThreadLocal<int[]>() {
        @Override
        protected int[] initialValue() {
            return new int[1];
        }
    };
    private static final ThreadLocal<int[]> DEX_UI_DEPTH = new ThreadLocal<int[]>() {
        @Override
        protected int[] initialValue() {
            return new int[1];
        }
    };
    private static final ThreadLocal<int[]> DEX_UI_BUILTIN_DEPTH = new ThreadLocal<int[]>() {
        @Override
        protected int[] initialValue() {
            return new int[1];
        }
    };
    private static final ThreadLocal<int[]> EXTERNAL_STATUS_CLICK_DEPTH = new ThreadLocal<int[]>() {
        @Override
        protected int[] initialValue() {
            return new int[1];
        }
    };
    private static final ThreadLocal<int[]> ALLOW_INSIGNIFICANT_DEPTH = new ThreadLocal<int[]>() {
        @Override
        protected int[] initialValue() {
            return new int[1];
        }
    };
    private static final ThreadLocal<long[]> PANEL_TOGGLE_STACK = newFlagStack();
    private static final ThreadLocal<long[]> STATUS_CLICK_EXT_STACK = newFlagStack();
    private static final ThreadLocal<long[]> VM_INSIG_STACK = newFlagStack();
    private static final ThreadLocal<long[]> REPO_INSIG_STACK = newFlagStack();

    private static ThreadLocal<long[]> newFlagStack() {
        return new ThreadLocal<long[]>() {
            @Override
            protected long[] initialValue() {
                return new long[2]; // [0] = depth, [1] = bitmask
            }
        };
    }

    private static void pushFlag(ThreadLocal<long[]> stack, boolean value) {
        long[] s = stack.get();
        s[1] = (s[1] << 1) | (value ? 1L : 0L);
        s[0]++;
    }

    private static boolean popFlag(ThreadLocal<long[]> stack) {
        long[] s = stack.get();
        if (s[0] <= 0L) {
            return false;
        }
        boolean val = (s[1] & 1L) != 0L;
        s[1] >>>= 1;
        s[0]--;
        return val;
    }
    private static volatile boolean lastStatusClickBuiltIn = true;
    private static volatile long lastStatusClickMs;
    private static volatile Method motionEventGetDisplayIdMethod;

    private static final XC_MethodHook DEX_SPACE = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (Boolean.TRUE.equals(param.getResult())) {
                return;
            }
            if (KEEP_REAL_DEX_SPACE_DEPTH.get()[0] > 0) {
                return;
            }
            int[] createViewCalls = CREATE_VIEW_CALLS.get();
            if (createViewCalls != null && createViewCalls[0]++ == 0) {
                return;
            }
            if (!taskbarModsOn() || DEPTH.get()[0] <= 0 || !builtInDisplay(param.thisObject)) {
                return;
            }
            param.setResult(Boolean.TRUE);
        }
    };

    private static final XC_MethodHook CREATE_VIEW_HOOK = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            CREATE_VIEW_CALLS.set(new int[1]);
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            CREATE_VIEW_CALLS.remove();
            keepTaskbarVisible();
        }
    };

    private static final XC_MethodHook HIDE_FLAG_HOOK = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            KEEP_REAL_DEX_SPACE_DEPTH.get()[0]++;
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            int[] d = KEEP_REAL_DEX_SPACE_DEPTH.get();
            if (d[0] > 0) d[0]--;
            keepTaskbarVisible();
        }
    };

    private static volatile boolean internalDex;
    private static volatile boolean forceInternalDex;
    private static volatile boolean taskbarSeen;
    private static volatile boolean persistedOn;
    private static volatile Object dexFlow;
    private static volatile Context appContext;
    private static volatile int scalePercent = SCALE_DEFAULT;
    private static volatile int heightScalePercent = 100;
    private static volatile float scaleFactor = 1f;
    private static volatile float heightScaleFactor = 1f;
    private static volatile int externalHeightScalePercent = 100;
    private static volatile float externalScaleFactor = 1f;
    private static volatile float externalHeightScaleFactor = 1f;
    private static volatile Method contextGetWindowTypeMethod;
    private static volatile Field windowManagerImplContextField;
    private static volatile Method displayGetTypeMethod;
    private static final ConcurrentHashMap<Integer, Boolean> BUILT_IN_DISPLAY_CACHE =
            new ConcurrentHashMap<Integer, Boolean>();
    private static volatile boolean displayListenerRegistered;
    // 2 = DeX panel/heads-up dimen, 1 = taskbar/status dimen, -1 = non-DeX dimen, 0 = unknown
    private static final ConcurrentHashMap<Integer, Integer> DIMEN_CLASS_CACHE =
            new ConcurrentHashMap<Integer, Integer>();
    private static volatile boolean modsEnabled = true;
    private static volatile boolean taskbarEnabled = true;
    private static volatile boolean hideStatusBar = true;
    private static volatile boolean showFinderBtn = true;
    private static volatile boolean taskbarCustomLayoutEnabled = false;
    private static volatile int taskbarAlignment = ModConfig.DEFAULT_TASKBAR_ALIGNMENT;
    private static volatile String taskbarLayoutSpec = ModConfig.DEFAULT_TASKBAR_LAYOUT_SPEC;
    private static volatile int taskbarHomeStyle = ModConfig.DEFAULT_TASKBAR_HOME_STYLE;
    private static volatile int taskbarHomeSliverDp = ModConfig.DEFAULT_TASKBAR_HOME_SLIVER_DP;
    private static volatile boolean customAppDrawer = false;
    private static volatile int appDrawerStyle = 0; // 0 = Start Menu Popup, 1 = Desktop Full Panel
    private static volatile int appDrawerColumns = 5;
    private static volatile int appDrawerIconScale = 100;
    private static volatile boolean externalShowFinderBtn = true;
    private static volatile boolean externalTaskbarCustomLayoutEnabled = false;
    private static volatile int externalTaskbarAlignment = ModConfig.DEFAULT_TASKBAR_ALIGNMENT;
    private static volatile String externalTaskbarLayoutSpec = ModConfig.DEFAULT_TASKBAR_LAYOUT_SPEC;
    private static volatile int externalTaskbarHomeStyle = ModConfig.DEFAULT_TASKBAR_HOME_STYLE;
    private static volatile int externalTaskbarHomeSliverDp = ModConfig.DEFAULT_TASKBAR_HOME_SLIVER_DP;
    private static volatile boolean externalCustomAppDrawer = false;
    private static volatile int externalDpiScale = ModConfig.DPI_SCALE_DEFAULT;
    private static volatile boolean externalDpiInitialized = false;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Runnable EXTERNAL_DPI_RESTART_RUNNABLE = new Runnable() {
        @Override
        public void run() {
            XposedBridge.log(TAG + ": restarting One UI Home after external display DPI change");
            Process.killProcess(Process.myPid());
            System.exit(0);
        }
    };
    private static final Runnable SCALE_RESTART_RUNNABLE = new Runnable() {
        @Override
        public void run() {
            XposedBridge.log(TAG + ": restarting One UI Home so the taskbar scale is applied");
            Process.killProcess(Process.myPid());
            System.exit(0);
        }
    };
    private static volatile int statusPanelMode = 0;
    private static final SparseArray<WeakReference<Object>> HOME_UI_COMPONENTS =
            new SparseArray<WeakReference<Object>>();
    private static volatile WeakReference<Object> defaultHomeUiComponent;
    private static volatile int cachedTaskBarHeightResId = -1;
    private static volatile boolean loggedAppDrawerHook;
    private static String appliedInternalSig;
    private static String appliedExternalSig;
    private static volatile long startedAt;
    private static volatile boolean graceRecheckPosted;
    private static volatile int applied = UNSET;
    private static volatile boolean listening;
    private static volatile boolean restartPosted;
    private static volatile boolean loggedRedirect;
    private static volatile boolean loggedHeight;
    private static volatile boolean loggedWindowType;
    private static volatile boolean loggedDensity;
    private static volatile boolean loggedSuper;
    private static volatile boolean loggedStatus;
    private static volatile boolean loggedBadge;
    private static volatile boolean loggedQsGuard;
    private static volatile boolean loggedBattery;
    private static volatile boolean loggedShade;
    private static volatile boolean taskbarVisFailed;
    private static volatile int notificationCount;
    private static volatile boolean repoCountActive;
    private static volatile Object dexListener;
    private static final WeakHashMap<View, Integer> BATTERY_SIZE = new WeakHashMap<View, Integer>();
    private static volatile boolean loggedNotifAccess;
    private static volatile boolean loggedNotifRefresh;
    private static volatile boolean loggedListener;
    private static volatile boolean loggedListenerBind;
    private static volatile boolean loggedUnbindGuard;
    private static volatile boolean rebindRequested;
    private static volatile long lastBindAttemptMs;
    private static volatile int notifPublishTries;
    private static volatile String resolvedPanelManagerClass = "p4.f";
    private static final WeakHashMap<View, Integer> BATTERY_FIX_TRIES = new WeakHashMap<View, Integer>();
    private static final WeakHashMap<View, WeakReference<TextView>> NOTIFICATION_BADGES =
            new WeakHashMap<View, WeakReference<TextView>>();
    private static volatile boolean loggedAddFailure;
    private static volatile boolean loggedClickHook;
    private static volatile boolean loggedPanels;
    private static final Set<Object> STARTED_PANEL_MANAGERS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Object, Boolean>()));
    private static final Map<Object, WeakReference<Object>> PANEL_PROVIDER_MANAGERS =
            Collections.synchronizedMap(new WeakHashMap<Object, WeakReference<Object>>());
    private static final Map<Object, Boolean> PANEL_MANAGER_BUILTIN_CACHE =
            Collections.synchronizedMap(new WeakHashMap<Object, Boolean>());
    private static final Set<Object> OPENED_PANELS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Object, Boolean>()));
    private static volatile WeakReference<Object> lastPanelManagerRef;
    private static final Set<Class<?>> HOOKED_PROVIDER_GET =
            Collections.newSetFromMap(new WeakHashMap<Class<?>, Boolean>());
    private static volatile int cachedDexBarPx;
    private static volatile float cachedDexBarDensity;
    private static final Map<View, Boolean> WATCHED_STATUS_AREAS =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());
    private static final WeakHashMap<View, Integer> GROWN_ICONS = new WeakHashMap<View, Integer>();
    private static final WeakHashMap<View, int[]> ORIGINAL_ICON_SIZES = new WeakHashMap<View, int[]>();
    private static volatile Runnable dexStateListener;

    private LauncherDexTaskbarHook() {}

    public static void setDexStateListener(Runnable listener) {
        dexStateListener = listener;
    }

    public static boolean isInternalDexActive() {
        return dexOn();
    }

    public static boolean isInternalDexActive(Context ctx, ClassLoader cl) {
        return dexOn();
    }

    private static boolean taskbarModsOn() {
        return modsEnabled && taskbarEnabled && dexOn();
    }

    /** Returns the effective DeX taskbar height in pixels for workspace bottom padding. */
    public static int getScaledTaskbarHeightPx(Context context) {
        if (context == null) {
            return 0;
        }
        float density = contextDensity(context);
        if (density < 0.5f) {
            density = 1.75f;
        }
        int basePx = Math.round(56f * density);
        try {
            int resId = getTaskBarHeightDexId(context);
            if (resId != 0) {
                int dimenPx = context.getResources().getDimensionPixelSize(resId);
                if (dimenPx > 0) {
                    basePx = dimenPx;
                }
            }
        } catch (Throwable ignored) {}
        if (isBuiltInDisplay(context)) {
            if (taskbarModsOn()) {
                return Math.max(1, Math.round(basePx * heightScaleFactor));
            }
        } else if (modsEnabled && externalHeightScalePercent != 100) {
            return Math.max(1, Math.round(basePx * externalHeightScaleFactor));
        }
        return basePx;
    }

    public static int getContextDisplayId(Context ctx) {
        if (ctx == null) return Display.DEFAULT_DISPLAY;
        try {
            Display d = ctx.getDisplay();
            if (d != null) {
                return d.getDisplayId();
            }
        } catch (Throwable ignored) {}
        return Display.DEFAULT_DISPLAY;
    }

    private static int getTaskBarHeightDexId(Context context) {
        int cached = cachedTaskBarHeightResId;
        if (cached >= 0) {
            return cached;
        }
        if (context == null) {
            return 0;
        }
        try {
            int id = context.getResources().getIdentifier(
                    "task_bar_height_dex", "dimen", context.getPackageName());
            cachedTaskBarHeightResId = id;
            return id;
        } catch (Throwable ignored) {
            cachedTaskBarHeightResId = 0;
            return 0;
        }
    }

    public static boolean isBuiltInDisplay(Context ctx) {
        if (ctx == null) return true;
        try {
            Display d = ctx.getDisplay();
            if (d != null) {
                return isBuiltInDisplayObject(d);
            }
        } catch (Throwable ignored) {}
        return true;
    }

    private static boolean isBuiltInView(View view) {
        if (view == null) {
            return false;
        }
        Display d = view.getDisplay();
        if (d != null) {
            return isBuiltInDisplayObject(d);
        }
        return isBuiltInDisplay(view.getContext());
    }

    private static boolean isBuiltInBinding(Object binding) {
        if (binding == null) {
            return true;
        }
        try {
            Object root = binding.getClass().getMethod("getRoot").invoke(binding);
            if (root instanceof View) {
                return isBuiltInView((View) root);
            }
        } catch (Throwable ignored) {}
        return true;
    }

    private static boolean isBuiltInDisplayObject(Object display) {
        if (display == null) {
            return false;
        }
        int id = displayIdOf(display);
        if (id == Display.DEFAULT_DISPLAY) {
            return true;
        }
        if (id < 0) {
            return false;
        }
        Boolean cached = BUILT_IN_DISPLAY_CACHE.get(Integer.valueOf(id));
        if (cached != null) {
            return cached.booleanValue();
        }
        boolean builtIn = false;
        try {
            Method m = displayGetTypeMethod;
            if (m == null) {
                m = display.getClass().getMethod("getType");
                displayGetTypeMethod = m;
            }
            Object type = m.invoke(display);
            if (type instanceof Integer) {
                // Display.TYPE_INTERNAL == 1 (covers foldable cover/main internal screens)
                builtIn = ((Integer) type).intValue() == 1;
            }
        } catch (Throwable ignored) {}
        BUILT_IN_DISPLAY_CACHE.put(Integer.valueOf(id), Boolean.valueOf(builtIn));
        return builtIn;
    }

    static boolean isBuiltInDisplayId(int id) {
        if (id == Display.DEFAULT_DISPLAY) {
            return true;
        }
        if (id < 0) {
            return false;
        }
        Boolean cached = BUILT_IN_DISPLAY_CACHE.get(Integer.valueOf(id));
        if (cached != null) {
            return cached.booleanValue();
        }
        Context context = appContext;
        if (context == null) {
            return false;
        }
        try {
            DisplayManager manager = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            if (manager == null) {
                return false;
            }
            Display display = manager.getDisplay(id);
            return isBuiltInDisplayObject(display);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void refreshDesktopGrids() {
        Runnable refresh = dexStateListener;
        if (refresh != null) {
            MAIN_HANDLER.removeCallbacks(refresh);
            MAIN_HANDLER.postDelayed(refresh, 200L);
        }
    }

    private static void registerDisplayListener(Context context) {
        if (displayListenerRegistered || context == null) {
            return;
        }
        synchronized (BUILT_IN_DISPLAY_CACHE) {
            if (displayListenerRegistered) {
                return;
            }
            try {
                DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
                if (dm != null) {
                    dm.registerDisplayListener(new DisplayManager.DisplayListener() {
                        @Override
                        public void onDisplayAdded(int displayId) {
                            BUILT_IN_DISPLAY_CACHE.remove(Integer.valueOf(displayId));
                            refreshDesktopGrids();
                        }

                        @Override
                        public void onDisplayRemoved(int displayId) {
                            BUILT_IN_DISPLAY_CACHE.remove(Integer.valueOf(displayId));
                            synchronized (HOME_UI_COMPONENTS) {
                                HOME_UI_COMPONENTS.remove(displayId);
                            }
                            LauncherStartMenuOverlay.dismissForDisplay(displayId);
                            refreshDesktopGrids();
                        }

                        @Override
                        public void onDisplayChanged(int displayId) {
                            BUILT_IN_DISPLAY_CACHE.remove(Integer.valueOf(displayId));
                        }
                    }, MAIN_HANDLER);
                    displayListenerRegistered = true;
                }
            } catch (Throwable ignored) {}
        }
    }

    public static void install(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (installed) {
            return;
        }
        installed = true;
        LauncherClassResolver.resolve(lpparam.appInfo);
        ClassLoader loader = lpparam.classLoader;
        hookDexSpace(loader, HONEY_SPACE);
        hookDexSpace(loader, COMBINED);
        int wrapped = wrapTaskbar(loader);
        XposedBridge.log(TAG + ": wrapped " + wrapped + " taskbar methods");
        keepTaskbarOnDeviceDisplay(loader);
        hookDexDensity(loader);
        hookSuperKey(loader);
        hookStatusIcons(loader);
        hookBatteryDrawable(loader);
        hookHomeGestures(loader);
        hookDisplays();
        hookPanelClicks(loader);
        hookAppDrawerClick(loader);
        watchInternalDex(loader);
        XposedHelpers.findAndHookMethod(
                Application.class,
                "onConfigurationChanged",
                Configuration.class,
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Context current = appContext;
                        if (current != null) {
                            readSettings(current);
                        }
                    }
                });
        XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                publish((Context) param.args[0]);
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Context context = (Context) param.args[0];
                publish(context);
                listen(context);
                registerDisplayListener(context);
                ModConfig.registerRestartReceiver(context, "launcher");
            }
        });
        ModConfig.addChangeListener(new Runnable() {
            @Override
            public void run() {
                Context current = appContext;
                if (current != null) {
                    readSettings(current);
                }
            }
        });
    }

    private static void keepTaskbarOnDeviceDisplay(ClassLoader loader) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.honeyspace.ui.common.taskbar.TaskbarControllerImpl",
                    loader,
                    "createView",
                    CREATE_VIEW_HOOK);
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not protect taskbar creation: " + error);
        }
        try {
            XposedHelpers.findAndHookMethod(
                    "com.honeyspace.ui.common.taskbar.TaskbarVisibilityController",
                    loader,
                    "makeHideFlag",
                    HIDE_FLAG_HOOK);
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not protect taskbar visibility: " + error);
        }
    }

    private static void watchInternalDex(ClassLoader loader) {
        try {
            Class<?> shared = Class.forName("com.honeyspace.sdk.HoneySharedData", false, loader);
            XposedHelpers.findAndHookMethod(
                    "com.honeyspace.sdk.HoneySharedDataKt",
                    loader,
                    "getState",
                    shared,
                    String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!INTERNAL_DEX.equals(param.args[1]) || param.getResult() == null) {
                                return;
                            }
                            dexFlow = param.getResult();
                            Object value = readFlow(dexFlow);
                            if (value instanceof Boolean) {
                                update((Boolean) value);
                            }
                        }
                    });
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not watch IsInternalDex: " + error);
        }
        try {
            Class<?> flow = Class.forName("kotlinx.coroutines.flow.StateFlowImpl", false, loader);
            XposedHelpers.findAndHookMethod(flow, "setValue", Object.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject != dexFlow || !(param.args[0] instanceof Boolean)) {
                        return;
                    }
                    update((Boolean) param.args[0]);
                }
            });
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not watch IsInternalDex updates: " + error);
        }
        try {
            XposedHelpers.findAndHookMethod(COMBINED, loader, "isInternalDex", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.getResult() instanceof Boolean) {
                        update((Boolean) param.getResult());
                    }
                }
            });
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook isInternalDex: " + error);
        }
    }

    private static boolean dexOn() {
        if (forceInternalDex || internalDex) {
            return true;
        }
        Object flow = dexFlow;
        if (flow == null) {
            return false;
        }
        return Boolean.TRUE.equals(readFlow(flow));
    }

    private static Object readFlow(Object flow) {
        try {
            return flow.getClass().getMethod("getValue").invoke(flow);
        } catch (Throwable error) {
            return null;
        }
    }

    private static Boolean readService(Context context) {
        if (context == null) {
            return null;
        }
        try {
            Object manager = context.getSystemService("desktopmode");
            if (manager == null) {
                return null;
            }
            Method state = manager.getClass().getMethod("getDesktopModeState");
            return Boolean.valueOf(standalone(state.invoke(manager)));
        } catch (Throwable error) {
            return null;
        }
    }

    private static void publish(Context context) {
        if (context != null) {
            appContext = context;
        }
        if (startedAt == 0L) {
            startedAt = SystemClock.elapsedRealtime();
            persistedOn = readPersistedOn(context);
            if (persistedOn) {
                internalDex = true;
                applied = 1;
                XposedBridge.log(TAG + ": in-device DeX is on (remembered)");
            }
        }
        if (context != null) {
            ModConfig.ensureInitialized(context);
            readSettings(context);
        }
        Boolean service = readService(context);
        if (service != null) {
            update(service.booleanValue());
        }
    }

    private static boolean readPersistedOn(Context context) {
        if (context == null) {
            return false;
        }
        try {
            return context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(PREF_ON, false);
        } catch (Throwable error) {
            return false;
        }
    }

    private static void persist(boolean on) {
        persistedOn = on;
        Context context = appContext;
        if (context == null) {
            return;
        }
        try {
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(PREF_ON, on).apply();
        } catch (Throwable ignored) {}
    }

    private static boolean standalone(Object state) {
        if (state == null) {
            return false;
        }
        try {
            int enabled = ((Integer) state.getClass().getMethod("getEnabled").invoke(state)).intValue();
            int type = ((Integer) state.getClass().getMethod("getDisplayType").invoke(state)).intValue();
            return (enabled == ENABLING || enabled == ENABLED) && type == DISPLAY_STANDALONE;
        } catch (Throwable error) {
            return false;
        }
    }

    private static boolean builtInDisplay(Object info) {
        if (info == null) {
            return false;
        }
        try {
            String name = info.getClass().getName();
            if (HONEY_SPACE.equals(name)) {
                int id = ((Integer) info.getClass().getMethod("getDisplayId").invoke(info)).intValue();
                return isBuiltInDisplayId(id);
            }
            if (COMBINED.equals(name)) {
                try {
                    Object focused = info.getClass().getMethod("getFocusedDisplayId").invoke(info);
                    if (focused instanceof Integer) {
                        int fid = ((Integer) focused).intValue();
                        if (fid > Display.DEFAULT_DISPLAY && !isBuiltInDisplayId(fid)) {
                            return false;
                        }
                    }
                } catch (Throwable ignored) {}
                int id = ((Integer) info.getClass().getMethod("getPrimaryDisplayId").invoke(info)).intValue();
                return isBuiltInDisplayId(id);
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": display check failed: " + error);
        }
        return false;
    }

    private static void hookDexSpace(ClassLoader loader, String className) {
        try {
            Class<?> type = Class.forName(className, false, loader);
            for (Method method : type.getDeclaredMethods()) {
                if ("isDexSpace".equals(method.getName())
                        && method.getParameterTypes().length == 0
                        && method.getReturnType() == boolean.class) {
                    XposedBridge.hookMethod(method, DEX_SPACE);
                }
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": failed to hook " + className + ": " + error);
        }
    }

    private static int wrapTaskbar(ClassLoader loader) {
        LauncherClassResolver.ResolvedClasses resolved = LauncherClassResolver.getCached();
        LinkedHashSet<String> names = new LinkedHashSet<String>();
        if (resolved != null && !resolved.taskbarPackageClasses.isEmpty()) {
            names.addAll(resolved.taskbarPackageClasses);
        }
        if (resolved != null && !resolved.concreteTaskbarClasses.isEmpty()) {
            names.addAll(resolved.concreteTaskbarClasses);
        } else {
            for (String name : TaskbarClasses.NAMES) {
                names.add(name);
            }
        }
        int count = 0;
        for (String name : names) {
            Class<?> type;
            try {
                type = Class.forName(name, false, loader);
            } catch (Throwable ignored) {
                continue;
            }
            for (Method method : type.getDeclaredMethods()) {
                int flags = method.getModifiers();
                if (Modifier.isAbstract(flags) || Modifier.isNative(flags)
                        || method.isSynthetic() || method.isBridge()
                        || method.getDeclaringClass() == Object.class) {
                    continue;
                }
                String mName = method.getName();
                if ("equals".equals(mName) || "hashCode".equals(mName) || "toString".equals(mName)
                        || "describeContents".equals(mName) || "writeToParcel".equals(mName)) {
                    continue;
                }
                try {
                    XposedBridge.hookMethod(method, DEPTH_HOOK);
                    count++;
                } catch (Throwable ignored) {}
            }
            for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                try {
                    XposedBridge.hookMethod(constructor, DEPTH_HOOK);
                    count++;
                } catch (Throwable ignored) {}
            }
        }
        return count;
    }

    private static void listen(final Context context) {
        if (listening || context == null) {
            return;
        }
        Object manager;
        try {
            manager = context.getSystemService("desktopmode");
        } catch (Throwable error) {
            return;
        }
        if (manager == null) {
            return;
        }
        try {
            Class<?> listener = Class.forName("com.samsung.android.desktopmode.SemDesktopModeManager$DesktopModeListener");
            Object proxy = Proxy.newProxyInstance(
                    listener.getClassLoader(),
                    new Class<?>[] {listener},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            if ("onDesktopModeStateChanged".equals(method.getName())
                                    && args != null
                                    && args.length > 0) {
                                try {
                                    update(standalone(args[0]));
                                } catch (Throwable ignored) {}
                            }
                            return null;
                        }
                    });
            Method register = manager.getClass().getMethod("registerListener", listener);
            register.invoke(manager, proxy);
            listening = true;
            XposedBridge.log(TAG + ": listening for DeX state");
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not register DeX listener: " + error);
        }
    }

    private static void update(boolean on) {
        if (!on && persistedOn && withinStartupGrace()) {
            if (!graceRecheckPosted) {
                graceRecheckPosted = true;
                MAIN_HANDLER.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        Boolean svc = readService(appContext);
                        if (svc != null) {
                            update(svc.booleanValue());
                        } else if (dexFlow != null) {
                            Object val = readFlow(dexFlow);
                            if (val instanceof Boolean) {
                                update(((Boolean) val).booleanValue());
                            }
                        }
                    }
                }, STARTUP_FALSE_GRACE_MS + 250L);
            }
            return;
        }
        int previous;
        int next = on ? 1 : 0;
        synchronized (LauncherDexTaskbarHook.class) {
            previous = applied;
            internalDex = on;
            applied = next;
            if (previous == next) {
                return;
            }
        }
        XposedBridge.log(TAG + ": in-device DeX is " + (on ? "on" : "off"));
        persist(on);
        applyStatusBar();
        applyAllTaskbarLayouts();
        Runnable listener = dexStateListener;
        if (listener != null) {
            try {
                listener.run();
            } catch (Throwable ignored) {}
        }
        if (previous != UNSET && taskbarSeen) {
            restartLauncher();
        }
    }

    private static boolean withinStartupGrace() {
        return startedAt != 0L
                && SystemClock.elapsedRealtime() - startedAt < STARTUP_FALSE_GRACE_MS;
    }

    private static void hookDexDensity(ClassLoader loader) {
        try {
            Class<?> type = Class.forName(
                    "com.honeyspace.common.context.ContextExtensionKt", false, loader);
            int hooked = 0;
            for (Method method : type.getDeclaredMethods()) {
                Class<?>[] params = method.getParameterTypes();
                if (!"getDensityDimension".equals(method.getName())
                        || method.getReturnType() != int.class
                        || params.length != 2
                        || params[1] != int.class
                        || !Context.class.isAssignableFrom(params[0])) {
                    continue;
                }
                XposedBridge.hookMethod(method, DENSITY_DIMENSION);
                hooked++;
            }
            XposedBridge.log(TAG + ": density hooks " + hooked);
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook dex density: " + error);
        }
    }

    private static final XC_MethodHook DENSITY_DIMENSION = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!modsEnabled || !(param.getResult() instanceof Integer)) {
                return;
            }
            int dp = ((Integer) param.getResult()).intValue();
            if (dp <= 0 || param.args == null || param.args.length == 0 || !(param.args[0] instanceof Context)) {
                return;
            }
            Context ctx = (Context) param.args[0];
            boolean builtIn = isBuiltInDisplay(ctx);
            int resId = (param.args.length > 1 && param.args[1] instanceof Integer)
                    ? ((Integer) param.args[1]).intValue()
                    : 0;
            boolean isBarHeight = (resId != 0 && resId == getTaskBarHeightDexId(ctx));
            int cls = classifyDimen(ctx, resId);
            if (builtIn) {
                if (!taskbarModsOn()) {
                    return;
                }
            } else if (cls == 2) {
                return;
            }
            if (DEPTH.get()[0] <= 0 && DEX_UI_DEPTH.get()[0] <= 0) {
                if (cls < 0 || (cls == 0 && !calledFromDexUi())) {
                    return;
                }
            }
            int px;
            if (builtIn) {
                float density = contextDensity(ctx);
                if (density < 0.5f) {
                    return;
                }
                if (cls == 2) {
                    // Heads-up notification pills and DeX popups always use built-in display
                    // density (1.0x built-in dp) rather than external 160dpi or taskbar icon scale.
                    px = Math.round(dp * density);
                } else {
                    float effectiveScale = isBarHeight ? heightScaleFactor : scaleFactor;
                    px = Math.round(dp * density * effectiveScale);
                }
            } else {
                // Samsung divides the resource pixels by density and truncates.
                // Read the original pixels so apps and the taskbar follow the same
                // effective display DPI, then apply only the user's extra scale.
                int basePx;
                try {
                    basePx = ctx.getResources().getDimensionPixelSize(resId);
                } catch (Throwable ignored) {
                    return;
                }
                float effectiveScale = isBarHeight ? externalHeightScaleFactor : externalScaleFactor;
                px = Math.max(1, Math.round(basePx * effectiveScale));
            }
            if (px == dp) {
                return;
            }
            param.setResult(Integer.valueOf(px));
            if (!loggedDensity && builtIn) {
                loggedDensity = true;
                XposedBridge.log(TAG + ": dex size " + dp + "dp -> " + px
                        + "px at device density " + contextDensity(ctx) + " scale " + scalePercent + "%");
            }
        }
    };

    private static float contextDensity(Context context) {
        try {
            return context.getResources().getDisplayMetrics().density;
        } catch (Throwable error) {
            return 0f;
        }
    }

    /**
     * Returns +2 for DeX panel / heads-up notification dimens (scaled to built-in native density),
     * +1 for taskbar / status-bar dimens (scaled by density + taskbar scale),
     * -1 for known non-DeX dimens, and 0 for unknown.
     */
    private static int classifyDimen(Context ctx, int resId) {
        if (resId == 0) {
            return 0;
        }
        Integer cached = DIMEN_CLASS_CACHE.get(Integer.valueOf(resId));
        if (cached != null) {
            return cached.intValue();
        }
        int cls = 0;
        try {
            String name = ctx.getResources().getResourceEntryName(resId);
            if (name != null) {
                if (name.startsWith("notification_")
                        || name.startsWith("group_notification_")
                        || name.startsWith("grouped_notification_")
                        || name.startsWith("no_notifications_")
                        || name.startsWith("dexpanel_")
                        || name.startsWith("dex_popup_")
                        || name.startsWith("desk_panel_")
                        || name.startsWith("quick_setting_")
                        || name.startsWith("qs_")
                        || name.startsWith("volume_")
                        || name.startsWith("calendar_")
                        || name.startsWith("action_center_")
                        || name.startsWith("more_task_")
                        || "panel_corner_radius".equals(name)
                        || "panel_stroke_width".equals(name)
                        || "main_ui_top_margin_dex".equals(name)) {
                    cls = 2;
                } else if (name.startsWith("task_bar_")
                        || name.startsWith("taskbar_")
                        || name.startsWith("dex_")
                        || name.startsWith("status_panel_")
                        || name.startsWith("status_icon_")
                        || name.startsWith("battery_")) {
                    cls = 1;
                } else if (name.startsWith("workspace_")
                        || name.startsWith("applist_")
                        || name.startsWith("apps_")
                        || name.startsWith("folder_")
                        || name.startsWith("open_folder_")
                        || name.startsWith("widget_")
                        || name.startsWith("stacked_widget_")
                        || name.startsWith("page_indicator_")
                        || name.startsWith("minus_one_")
                        || name.startsWith("screen_grid_")
                        || name.startsWith("cell_layout_")
                        || name.startsWith("drag_guide_")) {
                    cls = -1;
                }
            }
        } catch (Throwable ignored) {}
        DIMEN_CLASS_CACHE.putIfAbsent(Integer.valueOf(resId), Integer.valueOf(cls));
        return cls;
    }

    private static boolean calledFromDexUi() {
        LauncherClassResolver.ResolvedClasses resolved = LauncherClassResolver.getCached();
        StackTraceElement[] stack = new Throwable().getStackTrace();
        int limit = stack.length < 24 ? stack.length : 24;
        for (int i = 2; i < limit; i++) {
            String name = stack[i].getClassName();
            if (name.indexOf("taskbar") >= 0 || name.indexOf("dexpanel") >= 0) {
                return true;
            }
            if (resolved != null && (!resolved.dexUiClassNames.isEmpty() || resolved.getDexUiPrefixArray() != null)) {
                if (resolved.isDexUiClassName(name)) {
                    return true;
                }
            } else if (name.startsWith("p4.")
                    || name.startsWith("R6.") || name.startsWith("T6.")
                    || name.startsWith("J6.") || name.startsWith("O6.")) {
                return true;
            }
        }
        return false;
    }

    private static void readSettings(Context context) {
        if (context == null) return;
        ModConfig.ensureInitialized(context);
        int scale = clampScale(ModConfig.getInt(context, ModConfig.KEY_TASKBAR_ICON_SCALE, SCALE_DEFAULT));
        int heightScale = clamp(ModConfig.getInt(context, ModConfig.KEY_TASKBAR_HEIGHT_SCALE, 100), 65, 135);
        int extScale = clampScale(ModConfig.getInt(context, ModConfig.KEY_EXTERNAL_TASKBAR_ICON_SCALE, SCALE_DEFAULT));
        int extHeightScale = clamp(ModConfig.getInt(context, ModConfig.KEY_EXTERNAL_TASKBAR_HEIGHT_SCALE, 100), 65, 135);
        boolean enabled = ModConfig.isModuleEnabled(context);
        boolean taskbar = ModConfig.getBoolean(context, ModConfig.KEY_DEX_TASKBAR_ENABLED, true);
        boolean forceDex = ModConfig.getBoolean(context, ModConfig.KEY_FORCE_INTERNAL_DEX, false);
        boolean status = ModConfig.getBoolean(context, ModConfig.KEY_HIDE_STATUS_BAR, true);
        boolean finder = ModConfig.getBoolean(context, ModConfig.KEY_SHOW_DEX_FINDER_BTN, true);
        boolean customLayout = ModConfig.getBoolean(context, ModConfig.KEY_TASKBAR_CUSTOM_LAYOUT_ENABLED, false);
        int align = clamp(ModConfig.getInt(context, ModConfig.KEY_TASKBAR_ALIGNMENT, ModConfig.DEFAULT_TASKBAR_ALIGNMENT), 0, 1);
        String layoutSpec = ModConfig.getString(context, ModConfig.KEY_TASKBAR_LAYOUT_SPEC, ModConfig.DEFAULT_TASKBAR_LAYOUT_SPEC);
        int homeStyle = clamp(ModConfig.getInt(context, ModConfig.KEY_TASKBAR_HOME_STYLE, ModConfig.DEFAULT_TASKBAR_HOME_STYLE), 0, 1);
        int homeSliverDp = clamp(ModConfig.getInt(context, ModConfig.KEY_TASKBAR_HOME_SLIVER_DP, ModConfig.DEFAULT_TASKBAR_HOME_SLIVER_DP), 6, 36);
        boolean customDrawer = ModConfig.getBoolean(context, ModConfig.KEY_CUSTOM_APP_DRAWER, false);
        int drawerStyle = clamp(ModConfig.getInt(context, ModConfig.KEY_APP_DRAWER_STYLE, 0), 0, 1);
        int drawerCols = clamp(ModConfig.getInt(context, ModConfig.KEY_APP_DRAWER_COLUMNS, 5), 4, 8);
        int drawerIconScale = clamp(ModConfig.getInt(context, ModConfig.KEY_APP_DRAWER_ICON_SCALE, 100), 70, 130);
        boolean extFinder = ModConfig.getBoolean(context, ModConfig.KEY_EXTERNAL_SHOW_FINDER_BTN, true);
        boolean extCustomLayout = ModConfig.getBoolean(context, ModConfig.KEY_EXTERNAL_TASKBAR_CUSTOM_LAYOUT_ENABLED, false);
        int extAlign = clamp(ModConfig.getInt(context, ModConfig.KEY_EXTERNAL_TASKBAR_ALIGNMENT, ModConfig.DEFAULT_TASKBAR_ALIGNMENT), 0, 1);
        String extLayoutSpec = ModConfig.getString(context, ModConfig.KEY_EXTERNAL_TASKBAR_LAYOUT_SPEC, ModConfig.DEFAULT_TASKBAR_LAYOUT_SPEC);
        int extHomeStyle = clamp(ModConfig.getInt(context, ModConfig.KEY_EXTERNAL_TASKBAR_HOME_STYLE, ModConfig.DEFAULT_TASKBAR_HOME_STYLE), 0, 1);
        int extHomeSliverDp = clamp(ModConfig.getInt(context, ModConfig.KEY_EXTERNAL_TASKBAR_HOME_SLIVER_DP, ModConfig.DEFAULT_TASKBAR_HOME_SLIVER_DP), 6, 36);
        boolean extCustomDrawer = ModConfig.getBoolean(context, ModConfig.KEY_EXTERNAL_CUSTOM_APP_DRAWER, false);
        int extDpi = ModConfig.getInt(context, ModConfig.KEY_EXTERNAL_DEX_DPI_SCALE, ModConfig.DPI_SCALE_DEFAULT);
        int panelMode = ModConfig.getInt(context, ModConfig.KEY_STATUS_PANEL_MODE, 0);

        String internalSig = scale + "/" + heightScale + "/" + (enabled ? 1 : 0)
                + "/" + (taskbar ? 1 : 0) + "/" + (forceDex ? 1 : 0);
        String externalSig = (enabled ? 1 : 0) + "/" + extScale + "x" + extHeightScale;
        boolean internalChanged;
        boolean externalChanged;
        boolean extDpiChanged;
        synchronized (LauncherDexTaskbarHook.class) {
            scalePercent = scale;
            heightScalePercent = heightScale;
            scaleFactor = scale / 100f;
            heightScaleFactor = heightScale / 100f;
            externalHeightScalePercent = extHeightScale;
            externalScaleFactor = extScale / 100f;
            externalHeightScaleFactor = extHeightScale / 100f;
            modsEnabled = enabled;
            taskbarEnabled = taskbar;
            forceInternalDex = forceDex;
            hideStatusBar = status;
            showFinderBtn = finder;
            taskbarCustomLayoutEnabled = customLayout;
            taskbarAlignment = align;
            taskbarLayoutSpec = layoutSpec;
            taskbarHomeStyle = homeStyle;
            taskbarHomeSliverDp = homeSliverDp;
            customAppDrawer = customDrawer;
            appDrawerStyle = drawerStyle;
            appDrawerColumns = drawerCols;
            appDrawerIconScale = drawerIconScale;
            externalShowFinderBtn = extFinder;
            externalTaskbarCustomLayoutEnabled = extCustomLayout;
            externalTaskbarAlignment = extAlign;
            externalTaskbarLayoutSpec = extLayoutSpec;
            externalTaskbarHomeStyle = extHomeStyle;
            externalTaskbarHomeSliverDp = extHomeSliverDp;
            externalCustomAppDrawer = extCustomDrawer;
            statusPanelMode = panelMode;
            internalChanged = appliedInternalSig != null && !appliedInternalSig.equals(internalSig);
            externalChanged = appliedExternalSig != null && !appliedExternalSig.equals(externalSig);
            appliedInternalSig = internalSig;
            appliedExternalSig = externalSig;
            extDpiChanged = externalDpiInitialized && extDpi != externalDpiScale;
            externalDpiScale = extDpi;
            externalDpiInitialized = true;
        }
        XposedBridge.log(TAG + ": settings " + internalSig + " | ext=" + externalSig);
        applyStatusBar();
        LauncherTaskbarLayoutController.applyAll();
        LauncherStartMenuOverlay.onConfigChanged();
        boolean needScaleRestart = (internalChanged && (dexOn() || taskbarSeen))
                || (externalChanged && hasActiveExternalDisplay());
        if (needScaleRestart) {
            restartForScale();
        } else if (extDpiChanged && hasActiveExternalDisplay()) {
            MAIN_HANDLER.removeCallbacks(EXTERNAL_DPI_RESTART_RUNNABLE);
            MAIN_HANDLER.postDelayed(EXTERNAL_DPI_RESTART_RUNNABLE, 550L);
        }
    }

    static boolean isBuiltInViewPublic(View view) {
        return isBuiltInView(view);
    }

    static boolean isTaskbarBaseModsActiveForDisplay(boolean builtIn) {
        return builtIn ? taskbarModsOn() : modsEnabled;
    }

    static boolean isTaskbarLayoutActiveForDisplay(boolean builtIn) {
        return builtIn
                ? (taskbarModsOn() && taskbarCustomLayoutEnabled)
                : (modsEnabled && externalTaskbarCustomLayoutEnabled);
    }

    static int getTaskbarAlignmentSetting(boolean builtIn) {
        return builtIn ? taskbarAlignment : externalTaskbarAlignment;
    }

    static int getTaskbarHomeStyleSetting(boolean builtIn) {
        return builtIn ? taskbarHomeStyle : externalTaskbarHomeStyle;
    }

    static int getTaskbarHomeSliverDpSetting(boolean builtIn) {
        return builtIn ? taskbarHomeSliverDp : externalTaskbarHomeSliverDp;
    }

    static String getTaskbarLayoutSpecSetting(boolean builtIn) {
        return builtIn ? taskbarLayoutSpec : externalTaskbarLayoutSpec;
    }

    static boolean getLegacyShowFinderSetting(boolean builtIn) {
        return builtIn ? showFinderBtn : externalShowFinderBtn;
    }

    static float getTaskbarIconScaleFactor(boolean builtIn) {
        return builtIn ? scaleFactor : externalScaleFactor;
    }

    static void dismissSystemDialogsAndPanelsPublic(Context ctx) {
        dismissSystemDialogsAndPanels(ctx);
    }

    static boolean isCustomAppDrawerEnabledForDisplay(int displayId) {
        if (isBuiltInDisplayId(displayId)) {
            return taskbarModsOn() && customAppDrawer;
        }
        return modsEnabled && externalCustomAppDrawer;
    }

    static int getTaskbarAlignmentForDisplay(int displayId) {
        if (isBuiltInDisplayId(displayId)) {
            return (taskbarModsOn() && taskbarCustomLayoutEnabled) ? taskbarAlignment : 0;
        }
        return (modsEnabled && externalTaskbarCustomLayoutEnabled) ? externalTaskbarAlignment : 0;
    }

    static int getAppDrawerStyle() {
        return appDrawerStyle;
    }

    static int getAppDrawerColumns() {
        return appDrawerColumns;
    }

    static int getAppDrawerIconScale() {
        return appDrawerIconScale;
    }

    static Context getAppContext() {
        return appContext;
    }

    static Context getDisplayContextForId(int displayId) {
        Context base = appContext;
        if (base == null) {
            return null;
        }
        if (displayId <= Display.DEFAULT_DISPLAY) {
            return base;
        }
        try {
            DisplayManager dm = (DisplayManager) base.getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                Display d = dm.getDisplay(displayId);
                if (d != null && d.isValid()) {
                    return base.createDisplayContext(d);
                }
            }
        } catch (Throwable ignored) {}
        return base;
    }

    static View getTrackedAllAppsAnchor(int displayId) {
        return LauncherTaskbarLayoutController.getTrackedAllAppsAnchor(displayId);
    }

    private static void applyAllTaskbarLayouts() {
        LauncherTaskbarLayoutController.applyAll();
    }

    private static void captureFromTaskbarBinding(Object binding) {
        LauncherTaskbarLayoutController.captureFromTaskbarBinding(binding);
    }

    private static void refreshTaskbarLayoutFromBinding(Object statusBinding) {
        LauncherTaskbarLayoutController.refreshFromStatusBinding(statusBinding);
    }

    private static void hookAppDrawerClick(ClassLoader loader) {
        try {
            Class<?> vmCls = Class.forName(
                    "com.honeyspace.ui.honeypots.taskbar.viewmodel.TaskbarViewModel", false, loader);
            Method target = null;
            try {
                target = vmCls.getDeclaredMethod("f", View.class);
            } catch (NoSuchMethodException ignored) {}
            if (target == null) {
                for (Method m : vmCls.getDeclaredMethods()) {
                    Class<?>[] params = m.getParameterTypes();
                    if (params.length == 1 && params[0] == View.class && m.getReturnType() == void.class) {
                        target = m;
                        break;
                    }
                }
            }
            if (target != null) {
                XposedBridge.hookMethod(target, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        View anchor = (param.args != null && param.args.length > 0 && param.args[0] instanceof View)
                                ? (View) param.args[0] : null;
                        int displayId = resolveTaskbarVmDisplayId(param.thisObject, anchor);
                        if (!isCustomAppDrawerEnabledForDisplay(displayId)) {
                            return;
                        }
                        Context displayCtx = (anchor != null && anchor.getContext() != null)
                                ? anchor.getContext() : getDisplayContextForId(displayId);
                        if (displayCtx == null) {
                            return;
                        }
                        dismissSystemDialogsAndPanels(displayCtx);
                        LauncherStartMenuOverlay.toggle(displayCtx, displayId, anchor);
                        param.setResult(null);
                    }
                });
                if (!loggedAppDrawerHook) {
                    loggedAppDrawerHook = true;
                    XposedBridge.log(TAG + ": custom app drawer click hooked (TaskbarViewModel." + target.getName() + ")");
                }
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook app drawer click: " + error);
        }
        // Mirror Samsung's live light/dark taskbar wallpaper intensity to custom nav buttons & Show Desktop sliver.
        try {
            Class<?> navLayoutCls = Class.forName(
                    "com.honeyspace.ui.honeypots.taskbar.presentation.NavigationBarButtonsLayout",
                    false, loader);
            Method darkMethod = null;
            try {
                darkMethod = navLayoutCls.getDeclaredMethod("d", float.class);
            } catch (NoSuchMethodException ignored) {}
            if (darkMethod == null) {
                for (Method m : navLayoutCls.getDeclaredMethods()) {
                    Class<?>[] params = m.getParameterTypes();
                    if (params.length == 1 && params[0] == float.class && m.getReturnType() == void.class
                            && !"setLastDarkIntensity".equals(m.getName())) {
                        darkMethod = m;
                        break;
                    }
                }
            }
            if (darkMethod != null) {
                XposedBridge.hookMethod(darkMethod, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (param.thisObject instanceof View && param.args != null && param.args.length > 0
                                && param.args[0] instanceof Float) {
                            LauncherTaskbarLayoutController.onDarkIntensityChanged(
                                    (View) param.thisObject, ((Float) param.args[0]).floatValue());
                        }
                    }
                });
            }
        } catch (Throwable ignored) {}
    }

    private static int resolveTaskbarVmDisplayId(Object vm, View anchor) {
        if (anchor != null) {
            Display d = anchor.getDisplay();
            if (d != null) {
                return d.getDisplayId();
            }
            if (anchor.getContext() != null) {
                return getContextDisplayId(anchor.getContext());
            }
        }
        if (vm != null) {
            try {
                Object spaceInfo = field(vm, "k");
                if (spaceInfo != null) {
                    Object id = spaceInfo.getClass().getMethod("getDisplayId").invoke(spaceInfo);
                    if (id instanceof Integer) {
                        return ((Integer) id).intValue();
                    }
                }
            } catch (Throwable ignored) {}
            Object ctx = field(vm, "c");
            if (ctx instanceof Context) {
                return getContextDisplayId((Context) ctx);
            }
        }
        return Display.DEFAULT_DISPLAY;
    }

    private static void dismissSystemDialogsAndPanels(Context ctx) {
        try {
            closeOpenDexPanels(null);
        } catch (Throwable ignored) {}
        if (ctx == null) {
            return;
        }
        try {
            Intent close = new Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
            close.putExtra("sendFrom", "taskbarAppsPressed");
            ctx.sendBroadcast(close);
        } catch (Throwable ignored) {}
        try {
            Object sb = ctx.getSystemService("sem_statusbar");
            if (sb != null) {
                sb.getClass().getMethod("collapsePanels").invoke(sb);
            }
        } catch (Throwable ignored) {}
    }

    private static boolean openCustomAppDrawerForDisplay(int displayId) {
        View anchor = getTrackedAllAppsAnchor(displayId);
        Context displayCtx = (anchor != null && anchor.getContext() != null)
                ? anchor.getContext() : getDisplayContextForId(displayId);
        if (displayCtx == null) {
            return false;
        }
        dismissSystemDialogsAndPanels(displayCtx);
        LauncherStartMenuOverlay.toggle(displayCtx, displayId, anchor);
        return true;
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) return min;
        if (value > max) return max;
        return value;
    }

    private static int clampScale(int percent) {
        if (percent < 50) return 50;
        if (percent > 150) return 150;
        return percent;
    }

    private static void applyStatusBar() {
        Context context = appContext;
        if (context == null) {
            return;
        }
        keepTaskbarVisible();
        boolean effects = modsEnabled && dexOn();
        boolean taskbarEffects = taskbarModsOn();
        writeEffects(context, effects);
        ensureNotificationAccess(context, taskbarEffects || hasActiveExternalDisplay());
        boolean want = taskbarEffects && hideStatusBar;
        writeStatusInset(context, want);
        try {
            String current = Settings.Global.getString(context.getContentResolver(), "policy_control");
            if (!want) {
                if (STATUS_POLICY.equals(current)) {
                    Settings.Global.putString(context.getContentResolver(), "policy_control", null);
                    XposedBridge.log(TAG + ": status bar restored");
                }
                return;
            }
            if (STATUS_POLICY.equals(current)) {
                return;
            }
            if (current != null && current.length() > 0) {
                return;
            }
            Settings.Global.putString(context.getContentResolver(), "policy_control", STATUS_POLICY);
            if (!loggedStatus) {
                loggedStatus = true;
                XposedBridge.log(TAG + ": status bar hidden");
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": status bar change failed: " + error);
        }
    }

    private static void writeStatusInset(Context context, boolean collapse) {
        try {
            Settings.Global.putInt(context.getContentResolver(), INSET_KEY, collapse ? 1 : 0);
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": status inset flag failed: " + error);
        }
    }

    private static void writeEffects(Context context, boolean on) {
        try {
            Settings.Global.putInt(context.getContentResolver(), EFFECTS_KEY, on ? 1 : 0);
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": effects flag failed: " + error);
        }
    }

    private static void ensureNotificationAccess(Context context, boolean on) {
        try {
            String component = LAUNCHER + "/" + DEX_LISTENER;
            String now = Settings.Secure.getString(
                    context.getContentResolver(), "enabled_notification_listeners");
            if (now == null) {
                now = "";
            }
            String next = withListener(now, component, on);
            if (!next.equals(now)) {
                boolean wrote = Settings.Secure.putString(
                        context.getContentResolver(), "enabled_notification_listeners", next);
                if (wrote) {
                    rebindRequested = false;
                    if (!loggedNotifAccess) {
                        loggedNotifAccess = true;
                        XposedBridge.log(TAG + ": notification listener " + (on ? "enabled" : "removed"));
                    }
                }
            }
            if (on && dexListener == null) {
                bindDexNotificationListener(context);
            }
        } catch (Throwable ignored) {}
    }

    private static void bindDexNotificationListener(Context context) {
        if (context == null || dexListener != null) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastBindAttemptMs < 3000L && lastBindAttemptMs != 0L) {
            return;
        }
        lastBindAttemptMs = now;
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                int userId = Process.myUid() / 100000;
                try {
                    Method getMyUser = android.os.UserHandle.class.getMethod("semGetMyUserId");
                    Object u = getMyUser.invoke(null);
                    if (u instanceof Integer) {
                        userId = ((Integer) u).intValue();
                    }
                } catch (Throwable ignored) {}
                Method bind = nm.getClass().getMethod("semBindNotificationListener", ComponentName.class, int.class);
                bind.invoke(nm, new ComponentName(LAUNCHER, DEX_LISTENER), Integer.valueOf(userId));
                if (!loggedListenerBind) {
                    loggedListenerBind = true;
                    XposedBridge.log(TAG + ": bound DeX notification listener via semBindNotificationListener");
                }
            }
        } catch (Throwable error) {
            try {
                NotificationListenerService.requestRebind(new ComponentName(LAUNCHER, DEX_LISTENER));
            } catch (Throwable ignored) {}
        }
    }

    private static String withListener(String current, String component, boolean on) {
        ArrayList<String> parts = new ArrayList<String>();
        if (current != null && current.length() > 0) {
            for (String part : current.split(":")) {
                if (part.length() > 0 && !part.equals(component)) {
                    parts.add(part);
                }
            }
        }
        if (on) {
            parts.add(component);
        }
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                joined.append(':');
            }
            joined.append(parts.get(i));
        }
        return joined.toString();
    }

    private static void keepTaskbarVisible() {
        if (taskbarVisFailed || !taskbarModsOn()) {
            return;
        }
        try {
            Class<?> type = Class.forName("com.samsung.android.multiwindow.MultiWindowManager");
            Object manager = type.getMethod("getInstance").invoke(null);
            type.getMethod("updateSystemBarVis", int.class, int.class)
                    .invoke(manager, Integer.valueOf(3), Integer.valueOf(3));
        } catch (Throwable error) {
            taskbarVisFailed = true;
        }
    }

    private static void hookHomeGestures(ClassLoader loader) {
        // Block Home Screen swipe, edit-mode, pinch, and minus-one page controllers while Desktop is active
        LauncherClassResolver.ResolvedClasses resolved = LauncherClassResolver.getCached();
        if (resolved != null && !resolved.touchControllerClasses.isEmpty()) {
            for (String clsName : resolved.touchControllerClasses) {
                hookGesture(loader, clsName);
            }
            return;
        }
        hookGesture(loader, "Z3.a");
        hookGesture(loader, "G5.n");
        hookGesture(loader, "G5.c");
        hookGesture(loader, "G5.e");
        hookGesture(loader, "G5.h");
        hookGesture(loader, "G5.l");
        hookGesture(loader, "G5.k");
    }

    private static void hookGesture(ClassLoader loader, String className) {
        try {
            Class<?> type = Class.forName(className, false, loader);
            Class<?> event = Class.forName("android.view.MotionEvent");
            for (Method method : type.getDeclaredMethods()) {
                Class<?>[] params = method.getParameterTypes();
                String name = method.getName();
                if (params.length == 1
                        && event.isAssignableFrom(params[0])
                        && ("onControllerInterceptTouchEvent".equals(name)
                        || "onControllerTouchEvent".equals(name)
                        || "onControllerDispatchTouchEvent".equals(name))) {
                    XposedBridge.hookMethod(method, BLOCK_DESKTOP_HOME_TOUCH);
                }
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook gesture " + className + ": " + error);
        }
    }

    private static final XC_MethodHook BLOCK_DESKTOP_HOME_TOUCH = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!modsEnabled || !dexOn()) {
                return;
            }
            if (param.args != null && param.args.length > 0 && param.args[0] != null) {
                int evDisplayId = motionEventDisplayId(param.args[0]);
                if (evDisplayId > 0 && !isBuiltInDisplayId(evDisplayId)) {
                    return;
                }
            }
            if (((Method) param.method).getReturnType() == boolean.class) {
                param.setResult(Boolean.FALSE);
            } else {
                param.setResult(null);
            }
            if (!loggedShade) {
                loggedShade = true;
                XposedBridge.log(TAG + ": home gestures blocked for Desktop");
            }
        }
    };

    private static int motionEventDisplayId(Object event) {
        try {
            Method m = motionEventGetDisplayIdMethod;
            if (m == null) {
                m = event.getClass().getMethod("getDisplayId");
                motionEventGetDisplayIdMethod = m;
            }
            Object id = m.invoke(event);
            return id instanceof Integer ? ((Integer) id).intValue() : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int resolveComponentDisplayId(Object component) {
        if (component == null) {
            return Display.DEFAULT_DISPLAY;
        }
        try {
            Object info = XposedHelpers.callMethod(component, "getHoneySpaceInfo");
            if (info != null) {
                Object id = XposedHelpers.callMethod(info, "getDisplayId");
                if (id instanceof Integer) {
                    return ((Integer) id).intValue();
                }
            }
        } catch (Throwable ignored) {}
        try {
            Object ctx = XposedHelpers.callMethod(component, "getContext");
            if (ctx instanceof Context) {
                return getContextDisplayId((Context) ctx);
            }
        } catch (Throwable ignored) {}
        return Display.DEFAULT_DISPLAY;
    }

    private static void hookSuperKey(ClassLoader loader) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.honeyspace.ui.common.entity.HoneySpaceUIComponent",
                    loader,
                    "onCreate",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object comp = param.thisObject;
                            int dispId = resolveComponentDisplayId(comp);
                            WeakReference<Object> ref = new WeakReference<Object>(comp);
                            synchronized (HOME_UI_COMPONENTS) {
                                HOME_UI_COMPONENTS.put(dispId, ref);
                            }
                            if (isBuiltInDisplayId(dispId)) {
                                defaultHomeUiComponent = ref;
                            }
                        }
                    });
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not watch the home UI: " + error);
        }
        try {
            LauncherClassResolver.ResolvedClasses resolved = LauncherClassResolver.getCached();
            String keyHandler = (resolved != null && resolved.keyGestureHandlerClass != null)
                    ? resolved.keyGestureHandlerClass : "j2.b";
            XposedHelpers.findAndHookMethod(
                    keyHandler,
                    loader,
                    "handleKeyGestureEvent",
                    "android.hardware.input.KeyGestureEvent",
                    android.os.IBinder.class,
                    SUPER_KEY);
            XposedBridge.log(TAG + ": super key hooked (" + keyHandler + ")");
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook the Super key: " + error);
        }
    }

    private static final XC_MethodHook SUPER_KEY = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!modsEnabled || param.args == null || param.args[0] == null) {
                return;
            }
            try {
                int type = ((Integer) XposedHelpers.callMethod(param.args[0], "getKeyGestureType")).intValue();
                // 21 is KEY_GESTURE_TYPE_ALL_APPS, which the Windows key sends.
                if (type != 21) {
                    return;
                }
                int targetDispId = Display.DEFAULT_DISPLAY;
                try {
                    Object dispObj = XposedHelpers.callMethod(param.args[0], "getDisplayId");
                    if (dispObj instanceof Integer) {
                        int d = ((Integer) dispObj).intValue();
                        if (d >= 0) {
                            targetDispId = d;
                        }
                    }
                } catch (Throwable ignored) {}
                if (!isBuiltInDisplayId(targetDispId)) {
                    if (externalCustomAppDrawer && openCustomAppDrawerForDisplay(targetDispId)) {
                        param.setResult(null);
                    }
                    return;
                }
                if (!taskbarModsOn()) {
                    return;
                }
                if (customAppDrawer) {
                    if (openCustomAppDrawerForDisplay(targetDispId)) {
                        param.setResult(null);
                    }
                    return;
                }
                if (openDexAppDrawer(targetDispId)) {
                    param.setResult(null);
                }
            } catch (Throwable ignored) {}
        }
    };

    /** Opens the DeX taskbar app drawer instead of the full-screen home app drawer. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean openDexAppDrawer(int displayId) {
        Object component = null;
        synchronized (HOME_UI_COMPONENTS) {
            WeakReference<Object> ref = HOME_UI_COMPONENTS.get(displayId);
            component = ref == null ? null : ref.get();
            if (component == null) {
                ref = HOME_UI_COMPONENTS.get(Display.DEFAULT_DISPLAY);
                component = ref == null ? null : ref.get();
            }
        }
        if (component == null && defaultHomeUiComponent != null) {
            component = defaultHomeUiComponent.get();
        }
        if (component == null) {
            return false;
        }
        try {
            Object shared = XposedHelpers.callMethod(component, "getHoneySharedData");
            if (shared == null) {
                return false;
            }
            ClassLoader loader = component.getClass().getClassLoader();
            Class honeyType = Class.forName("com.honeyspace.sdk.HoneyType", false, loader);
            Class panelState = Class.forName("com.honeyspace.common.data.PanelState", false, loader);
            Class<?> infoType = Class.forName("com.honeyspace.common.data.PanelStateInfo", false, loader);
            Object overlay = Enum.valueOf(honeyType, "OVERLAY_APPS");
            Object toggle = Enum.valueOf(panelState, "TOGGLE");
            Class<?> marker = Class.forName("kotlin.jvm.internal.DefaultConstructorMarker", false, loader);
            java.lang.reflect.Constructor<?> ctor = infoType.getDeclaredConstructor(
                    honeyType, android.view.View.class, panelState, Object.class, int.class, marker);
            ctor.setAccessible(true);
            Object info = ctor.newInstance(overlay, null, toggle, null, Integer.valueOf(8), null);
            Class<?> sharedKt = Class.forName("com.honeyspace.sdk.HoneySharedDataKt", false, loader);
            Method getEvent = null;
            for (Method method : sharedKt.getDeclaredMethods()) {
                if ("getEvent".equals(method.getName()) && method.getParameterTypes().length == 2) {
                    getEvent = method;
                    break;
                }
            }
            if (getEvent == null) {
                return false;
            }
            getEvent.setAccessible(true);
            Object flow = getEvent.invoke(null, shared, "UpdatePanelWindow");
            if (flow == null) {
                return false;
            }
            Object emitted = flow.getClass().getMethod("tryEmit", Object.class).invoke(flow, info);
            if (!loggedSuper && Boolean.TRUE.equals(emitted)) {
                loggedSuper = true;
                XposedBridge.log(TAG + ": Super key opens the DeX app drawer");
            }
            return Boolean.TRUE.equals(emitted);
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": DeX app drawer toggle failed: " + error);
            return false;
        }
    }

    private static void hookPanelClicks(ClassLoader loader) {
        LauncherClassResolver.ResolvedClasses resolved = LauncherClassResolver.getCached();
        ArrayList<String> statusBindings = new ArrayList<String>();
        if (resolved != null && !resolved.statusPanelBindingClasses.isEmpty()) {
            statusBindings.addAll(resolved.statusPanelBindingClasses);
        } else if (resolved != null && resolved.statusPanelBindingClass != null) {
            statusBindings.add(resolved.statusPanelBindingClass);
        } else {
            statusBindings.add("J6.f");
        }
        ArrayList<String> taskbarBindings = new ArrayList<String>();
        if (resolved != null && !resolved.taskbarBindingClasses.isEmpty()) {
            taskbarBindings.addAll(resolved.taskbarBindingClasses);
        } else if (resolved != null && resolved.taskbarBindingClass != null) {
            taskbarBindings.add(resolved.taskbarBindingClass);
        } else {
            taskbarBindings.add("J6.b");
        }
        String repoCls = (resolved != null && resolved.notificationRepoClass != null)
                ? resolved.notificationRepoClass : "F4.h";
        String countMethod = (resolved != null && resolved.notificationCountMethod != null)
                ? resolved.notificationCountMethod : "j";
        String publishMethod = (resolved != null && resolved.notificationPublishMethod != null)
                ? resolved.notificationPublishMethod : "f";
        String panelMgrCls = (resolved != null && resolved.dexPanelManagerClass != null)
                ? resolved.dexPanelManagerClass : "p4.f";
        resolvedPanelManagerClass = panelMgrCls;
        String panelEnumCls = (resolved != null && resolved.dexPanelEnumClass != null)
                ? resolved.dexPanelEnumClass : "p4.c";

        XC_MethodHook statusBindingHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                // Record display ownership for BOTH built-in and external DexPanelManager instances
                // so external clicks are never misclassified as built-in.
                boolean builtIn = isBuiltInBindingAndRecordPanelManager(param.thisObject, null);
                refreshTaskbarLayoutFromBinding(param.thisObject);
                if (!builtIn) {
                    return;
                }
                int attached = attachNamedClicks(
                        param.thisObject,
                        new String[] {"c", "e", "h", "i", "j", "m"},
                        new String[] {"y", "v", "u", "x", "w", "t"});
                if (!loggedClickHook) {
                    loggedClickHook = true;
                    XposedBridge.log(TAG + ": status clicks attached " + attached);
                }
                attachNotificationBadge(param.thisObject);
                fixBatteryIcon(param.thisObject);
            }
        };
        for (int i = 0; i < statusBindings.size(); i++) {
            String statusBindingCls = statusBindings.get(i);
            try {
                XposedHelpers.findAndHookMethod(statusBindingCls, loader, "executeBindings", statusBindingHook);
            } catch (Throwable error) {
                XposedBridge.log(TAG + ": could not hook status clicks (" + statusBindingCls + "): " + error);
            }
            try {
                XposedHelpers.findAndHookMethod(
                        statusBindingCls, loader, "_internalCallbackOnClick", int.class, View.class, STATUS_CLICK);
            } catch (Throwable error) {
                XposedBridge.log(TAG + ": could not watch status click (" + statusBindingCls + "): " + error);
            }
        }
        XC_MethodHook taskbarBindingHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                boolean builtIn = isBuiltInBinding(param.thisObject);
                if (builtIn) {
                    attachNamedClicks(
                            param.thisObject,
                            new String[] {"c", "f"},
                            new String[] {"v", "w"});
                }
                try {
                    captureFromTaskbarBinding(param.thisObject);
                } catch (Throwable ignored) {}
            }
        };
        XC_MethodHook taskbarButtonClickHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args != null && param.args.length > 0 && param.args[0] instanceof Integer) {
                    int key = ((Integer) param.args[0]).intValue();
                    if (key == 1) {
                        // Finder button clicked: close custom Start Menu if open
                        LauncherStartMenuOverlay.dismissAll();
                    }
                }
            }
        };
        for (int i = 0; i < taskbarBindings.size(); i++) {
            String taskbarBindingCls = taskbarBindings.get(i);
            try {
                XposedHelpers.findAndHookMethod(taskbarBindingCls, loader, "executeBindings", taskbarBindingHook);
            } catch (Throwable error) {
                XposedBridge.log(TAG + ": could not hook finder clicks (" + taskbarBindingCls + "): " + error);
            }
            try {
                XposedHelpers.findAndHookMethod(
                        taskbarBindingCls, loader, "_internalCallbackOnClick", int.class, View.class,
                        taskbarButtonClickHook);
            } catch (Throwable ignored) {}
        }
        try {
            Class<?> repo = Class.forName(repoCls, false, loader);
            int hooked = 0;
            for (Method method : repo.getDeclaredMethods()) {
                Class<?>[] params = method.getParameterTypes();
                if (params.length != 1) continue;
                String mName = method.getName();
                if (countMethod.equals(mName) && java.util.List.class.isAssignableFrom(params[0])) {
                    XposedBridge.hookMethod(method, NOTIFICATION_COUNT);
                    hooked++;
                } else if (publishMethod.equals(mName) && params[0].isEnum()) {
                    XposedBridge.hookMethod(method, PUBLISH_NOTIFICATIONS);
                    hooked++;
                } else if (Intent.class == params[0] && method.getReturnType() == void.class) {
                    XposedBridge.hookMethod(method, ALLOW_ONGOING_ACTIVITY_NOTIFICATION);
                }
            }
            if (hooked == 0) {
                for (Method method : repo.getDeclaredMethods()) {
                    Class<?>[] params = method.getParameterTypes();
                    if (params.length != 1) continue;
                    if ("j".equals(method.getName())) {
                        XposedBridge.hookMethod(method, NOTIFICATION_COUNT);
                        hooked++;
                    } else if ("f".equals(method.getName())) {
                        XposedBridge.hookMethod(method, PUBLISH_NOTIFICATIONS);
                        hooked++;
                    }
                }
            }
            hookRepoBroadcastReceiver(repo);
            XposedBridge.log(TAG + ": notification count hooks " + hooked);
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook notification count: " + error);
        }
        hookBuiltInNotificationParity(loader);
        hookNotificationUnbindGuard();
        try {
            Class<?> listener = Class.forName(
                    "com.honeyspace.ui.honeypots.dexpanel.notification.external.NotificationListener",
                    false, loader);
            for (Method method : listener.getDeclaredMethods()) {
                String name = method.getName();
                if ("onListenerConnected".equals(name) && method.getParameterTypes().length == 0) {
                    XposedBridge.hookMethod(method, REMEMBER_NOTIFICATIONS);
                } else if ("onListenerDisconnected".equals(name) && method.getParameterTypes().length == 0) {
                    XposedBridge.hookMethod(method, FORGET_NOTIFICATIONS);
                } else if ("onNotificationPosted".equals(name)
                        || "onNotificationRemoved".equals(name)
                        || "onNotificationRankingUpdate".equals(name)
                        || "f".equals(name)
                        || (method.getParameterTypes().length == 0
                            && method.getReturnType() == void.class
                            && !name.startsWith("on") && !name.startsWith("get") && !"b".equals(name))) {
                    XposedBridge.hookMethod(method, REFRESH_NOTIFICATION_COUNT);
                }
            }
            requestNotificationRebind();
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not watch notification listener: " + error);
        }
        hookQuickSettings(loader);
        try {
            Class<?> mgrType = Class.forName(panelMgrCls, false, loader);
            Class<?> enumType = Class.forName(panelEnumCls, false, loader);
            LinkedHashSet<Method> toggleMethods = new LinkedHashSet<Method>();
            if (resolved != null && !resolved.dexPanelToggleMethods.isEmpty()) {
                for (int i = 0; i < resolved.dexPanelToggleMethods.size(); i++) {
                    String mName = resolved.dexPanelToggleMethods.get(i);
                    if ("a".equals(mName)) continue;
                    try {
                        toggleMethods.add(mgrType.getDeclaredMethod(mName, enumType));
                    } catch (NoSuchMethodException ignored) {}
                }
            }
            if (toggleMethods.isEmpty()) {
                try {
                    toggleMethods.add(mgrType.getDeclaredMethod("b", enumType));
                } catch (NoSuchMethodException ignored) {
                    for (Method candidate : mgrType.getDeclaredMethods()) {
                        Class<?>[] params = candidate.getParameterTypes();
                        if (params.length == 1 && params[0] == enumType && !"a".equals(candidate.getName())) {
                            toggleMethods.add(candidate);
                        }
                    }
                }
            }
            XC_MethodHook panelToggleHook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    boolean builtInPanel = isPanelManagerBuiltIn(param.thisObject);
                    if (!builtInPanel) {
                        pushFlag(PANEL_TOGGLE_STACK, false);
                        return;
                    }
                    lastPanelManagerRef = new WeakReference<Object>(param.thisObject);
                    if (taskbarModsOn() && statusPanelMode == 1
                            && param.args != null && param.args.length > 0 && param.args[0] instanceof Enum) {
                        String panelName = ((Enum<?>) param.args[0]).name();
                        if ("NOTIFICATION".equals(panelName) || "QUICK_SETTINGS".equals(panelName)) {
                            closeOpenDexPanels(param.thisObject);
                            expandSystemShade("QUICK_SETTINGS".equals(panelName));
                            pushFlag(PANEL_TOGGLE_STACK, false);
                            param.setResult(null);
                            return;
                        }
                    }
                    DEX_UI_DEPTH.get()[0]++;
                    DEX_UI_BUILTIN_DEPTH.get()[0]++;
                    pushFlag(PANEL_TOGGLE_STACK, true);
                    fillPanelList(param.thisObject);
                    startPanelServices(param.thisObject);
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!popFlag(PANEL_TOGGLE_STACK)) {
                        return;
                    }
                    int[] d1 = DEX_UI_DEPTH.get();
                    if (d1[0] > 0) d1[0]--;
                    int[] d2 = DEX_UI_BUILTIN_DEPTH.get();
                    if (d2[0] > 0) d2[0]--;
                }
            };
            for (Method toggleMethod : toggleMethods) {
                XposedBridge.hookMethod(toggleMethod, panelToggleHook);
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook panel toggle: " + error);
        }
    }

    private static void hookNotificationUnbindGuard() {
        try {
            XposedHelpers.findAndHookMethod(
                    NotificationManager.class,
                    "semUnBindNotificationListener",
                    ComponentName.class,
                    int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args == null || param.args.length == 0
                                    || !(param.args[0] instanceof ComponentName)) {
                                return;
                            }
                            ComponentName cn = (ComponentName) param.args[0];
                            if (!DEX_LISTENER.equals(cn.getClassName())) {
                                return;
                            }
                            // Disconnecting an external monitor calls semUnBindNotificationListener on the
                            // shared DeX NotificationListener; keep it bound while Internal DeX (or another
                            // external display) still needs live notifications.
                            if (taskbarModsOn() || hasActiveExternalDisplay()) {
                                param.setResult(null);
                                if (!loggedUnbindGuard) {
                                    loggedUnbindGuard = true;
                                    XposedBridge.log(TAG + ": kept DeX notification listener bound while desktop mode is active");
                                }
                            }
                        }
                    });
        } catch (Throwable ignored) {}
    }

    private static void hookBuiltInNotificationParity(ClassLoader loader) {
        // Include minimized/silent ("INSIGNIFICANT") notifications on Internal DeX so the built-in
        // taskbar badge and notification panel match the standard Android shade.
        try {
            Class<?> vmCls = Class.forName(
                    "com.honeyspace.ui.honeypots.dexpanel.notification.viewmodel.NotificationViewModel",
                    false, loader);
            for (Method m : vmCls.getDeclaredMethods()) {
                if ("b".equals(m.getName()) && m.getParameterTypes().length == 0
                        && m.getReturnType() == void.class) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            boolean allow = taskbarModsOn() && isNotificationVmBuiltIn(param.thisObject);
                            pushFlag(VM_INSIG_STACK, allow);
                            if (allow) {
                                ALLOW_INSIGNIFICANT_DEPTH.get()[0]++;
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (popFlag(VM_INSIG_STACK)) {
                                int[] d = ALLOW_INSIGNIFICANT_DEPTH.get();
                                if (d[0] > 0) d[0]--;
                            }
                        }
                    });
                    break;
                }
            }
        } catch (Throwable ignored) {}
        try {
            XposedHelpers.findAndHookMethod(
                    "com.honeyspace.ui.honeypots.dexpanel.notification.domain.model.NotificationData",
                    loader,
                    "getGroupKey",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (ALLOW_INSIGNIFICANT_DEPTH.get()[0] <= 0) {
                                return;
                            }
                            Object res = param.getResult();
                            if (res instanceof String && ((String) res).contains("INSIGNIFICANT")) {
                                param.setResult(((String) res).replace("INSIGNIFICANT", "DEXPLUS_MINIMIZED"));
                            }
                        }
                    });
        } catch (Throwable ignored) {}
    }

    private static void hookRepoBroadcastReceiver(final Class<?> repoClass) {
        try {
            Class<?> receiverClass = null;
            for (Field f : repoClass.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers())
                        && BroadcastReceiver.class.isAssignableFrom(f.getType())) {
                    receiverClass = f.getType();
                    break;
                }
            }
            if (receiverClass == null) {
                return;
            }
            Method onReceive = receiverClass.getDeclaredMethod("onReceive", Context.class, Intent.class);
            XposedBridge.hookMethod(onReceive, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!taskbarModsOn() || param.args == null || param.args.length < 2
                            || !(param.args[1] instanceof Intent)) {
                        return;
                    }
                    Object owner = findFieldByInstance(param.thisObject, repoClass);
                    if (owner == null || !isNotificationRepoBuiltIn(owner)) {
                        return;
                    }
                    Intent patched = cloneIntentWithoutOngoingStyle((Intent) param.args[1]);
                    if (patched != null) {
                        param.args[1] = patched;
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    private static Object findFieldByInstance(Object target, Class<?> expectedType) {
        if (target == null || expectedType == null) return null;
        Object fast = field(target, "b");
        if (expectedType.isInstance(fast)) {
            return fast;
        }
        Class<?> type = target.getClass();
        while (type != null && type != Object.class) {
            for (Field f : type.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(target);
                    if (expectedType.isInstance(v)) {
                        return v;
                    }
                } catch (Throwable ignored) {}
            }
            type = type.getSuperclass();
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private static Intent cloneIntentWithoutOngoingStyle(Intent intent) {
        if (intent == null) return null;
        String action = intent.getAction();
        if ("ACTION_NOTIFICATION_LISTENER_CONNECTED".equals(action)) {
            Parcelable[] raw = intent.getParcelableArrayExtra("data");
            if (raw == null || raw.length == 0) {
                return null;
            }
            boolean changed = false;
            StatusBarNotification[] copyArr = new StatusBarNotification[raw.length];
            for (int i = 0; i < raw.length; i++) {
                if (raw[i] instanceof StatusBarNotification) {
                    StatusBarNotification sbn = (StatusBarNotification) raw[i];
                    StatusBarNotification cleared = cloneSbnWithoutOngoingStyle(sbn);
                    if (cleared != sbn) {
                        changed = true;
                    }
                    copyArr[i] = cleared;
                }
            }
            if (!changed) {
                return null;
            }
            Intent copy = new Intent(intent);
            copy.putExtra("data", copyArr);
            return copy;
        }
        if ("ACTION_NOTIFICATION_POSTED".equals(action)) {
            Parcelable p = intent.getParcelableExtra("data");
            if (p instanceof StatusBarNotification) {
                StatusBarNotification sbn = (StatusBarNotification) p;
                StatusBarNotification cleared = cloneSbnWithoutOngoingStyle(sbn);
                if (cleared != sbn) {
                    Intent copy = new Intent(intent);
                    copy.putExtra("data", cleared);
                    return copy;
                }
            }
        }
        return null;
    }

    private static StatusBarNotification cloneSbnWithoutOngoingStyle(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null || sbn.getNotification().extras == null) {
            return sbn;
        }
        if (sbn.getNotification().extras.getInt("android.ongoingActivityNoti.style", 0) <= 0) {
            return sbn;
        }
        try {
            StatusBarNotification copy = sbn.clone();
            if (copy != null && copy.getNotification() != null && copy.getNotification().extras != null) {
                copy.getNotification().extras.putInt("android.ongoingActivityNoti.style", 0);
                return copy;
            }
        } catch (Throwable ignored) {}
        return sbn;
    }

    private static final XC_MethodHook ALLOW_ONGOING_ACTIVITY_NOTIFICATION = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!taskbarModsOn() || param.args == null || param.args.length == 0
                    || !(param.args[0] instanceof Intent)) {
                return;
            }
            if (!isNotificationRepoBuiltIn(param.thisObject)) {
                return;
            }
            try {
                Intent patched = cloneIntentWithoutOngoingStyle((Intent) param.args[0]);
                if (patched != null) {
                    param.args[0] = patched;
                }
            } catch (Throwable ignored) {}
        }
    };

    private static boolean isNotificationRepoBuiltIn(Object repo) {
        if (repo == null) return true;
        try {
            // F4.h field "k" is LL4/b (headsUpComponent extends p4.e), whose windowContext is display-scoped.
            Object headsUp = field(repo, "k");
            if (headsUp != null) {
                Object winCtx = field(headsUp, "windowContext");
                if (winCtx instanceof Context) {
                    return isBuiltInDisplay((Context) winCtx);
                }
            }
            Object ctx = field(repo, "c");
            if (ctx instanceof Context && !(ctx instanceof Application)) {
                return isBuiltInDisplay((Context) ctx);
            }
        } catch (Throwable ignored) {}
        return true;
    }

    private static boolean isNotificationVmBuiltIn(Object vm) {
        if (vm == null) return true;
        try {
            Object ctx = field(vm, "c");
            if (ctx instanceof Context && !(ctx instanceof Application)) {
                return isBuiltInDisplay((Context) ctx);
            }
        } catch (Throwable ignored) {}
        return true;
    }

    private static boolean isBuiltInBindingAndRecordPanelManager(Object binding, View clickedView) {
        boolean builtIn = true;
        if (clickedView != null && !isBuiltInView(clickedView)) {
            builtIn = false;
        }
        if (builtIn && binding != null && !isBuiltInBinding(binding)) {
            builtIn = false;
        }
        Object vm = findStatusPanelViewModel(binding);
        if (vm != null) {
            Object vmCtx = field(vm, "c");
            if (vmCtx instanceof Context && !(vmCtx instanceof Application)) {
                if (!isBuiltInDisplay((Context) vmCtx)) {
                    builtIn = false;
                }
            }
            Object panelMgr = findPanelManagerFromViewModel(vm);
            if (panelMgr != null) {
                PANEL_MANAGER_BUILTIN_CACHE.put(panelMgr, Boolean.valueOf(builtIn));
                if (builtIn) {
                    lastPanelManagerRef = new WeakReference<Object>(panelMgr);
                }
            }
        }
        return builtIn;
    }

    private static Object findStatusPanelViewModel(Object binding) {
        if (binding == null) return null;
        Object fast = field(binding, "s");
        if (fast != null && fast.getClass().getName().endsWith("StatusPanelViewModel")) {
            return fast;
        }
        Class<?> type = binding.getClass();
        while (type != null && !"androidx.databinding.ViewDataBinding".equals(type.getName())) {
            for (Field f : type.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(binding);
                    if (v != null && v.getClass().getName().endsWith("StatusPanelViewModel")) {
                        return v;
                    }
                } catch (Throwable ignored) {}
            }
            type = type.getSuperclass();
        }
        return null;
    }

    private static Object findPanelManagerFromViewModel(Object vm) {
        if (vm == null) return null;
        String targetCls = resolvedPanelManagerClass;
        Object fast = field(vm, "g");
        if (fast != null && targetCls.equals(fast.getClass().getName())) {
            return fast;
        }
        return findFieldByType(vm, targetCls, "g");
    }

    private static boolean isPanelManagerBuiltIn(Object manager) {
        if (EXTERNAL_STATUS_CLICK_DEPTH.get()[0] > 0) {
            return false;
        }
        if (manager != null) {
            Boolean cached = PANEL_MANAGER_BUILTIN_CACHE.get(manager);
            if (cached != null) {
                return cached.booleanValue();
            }
            // Note: Lp4/f.c is ApplicationContext (display 0) for ALL displays, so only trust
            // a Context field if it is NOT an Application instance.
            Object ctxObj = findFieldByType(manager, "android.content.Context", "context");
            if (ctxObj instanceof Context && !(ctxObj instanceof Application)) {
                try {
                    Display d = ((Context) ctxObj).getDisplay();
                    if (d != null) {
                        return isBuiltInDisplayObject(d);
                    }
                } catch (Throwable ignored) {}
            }
        }
        if (SystemClock.uptimeMillis() - lastStatusClickMs < 1500L) {
            return lastStatusClickBuiltIn;
        }
        WeakReference<Object> builtInRef = lastPanelManagerRef;
        if (manager != null && builtInRef != null && builtInRef.get() == manager) {
            return true;
        }
        return !hasActiveExternalDisplay();
    }

    private static volatile long lastShadeTriggerMs;

    private static final XC_MethodHook STATUS_CLICK = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            LauncherStartMenuOverlay.dismissAll();
            if (param.args == null || param.args.length == 0) {
                pushFlag(STATUS_CLICK_EXT_STACK, false);
                return;
            }
            View clickedView = (param.args.length > 1 && param.args[1] instanceof View)
                    ? (View) param.args[1] : null;
            boolean clickedBuiltIn = isBuiltInBindingAndRecordPanelManager(param.thisObject, clickedView);
            lastStatusClickBuiltIn = clickedBuiltIn;
            lastStatusClickMs = SystemClock.uptimeMillis();
            if (!clickedBuiltIn) {
                EXTERNAL_STATUS_CLICK_DEPTH.get()[0]++;
                pushFlag(STATUS_CLICK_EXT_STACK, true);
                return;
            }
            pushFlag(STATUS_CLICK_EXT_STACK, false);
            if (!taskbarModsOn() || !(param.args[0] instanceof Integer)) {
                return;
            }
            // key 1 = Accessibility, key 2 = ScreenCapture, key 3 = Volume,
            // key 4 = Notification, key 5 = QuickSettings, key 6 = Calendar
            int key = ((Integer) param.args[0]).intValue();
            String entry = clickedView != null ? entryName(clickedView) : null;
            boolean isNotif = entry != null
                    ? entry.contains("noti")
                    : (key == 4);
            boolean isQs = entry != null
                    ? (entry.contains("quick") || entry.contains("qs") || entry.contains("setting"))
                    : (key == 5);
            if (!isNotif && !isQs) {
                isNotif = (key == 4);
                isQs = (key == 5);
            }
            if (statusPanelMode == 1 && (isNotif || isQs)) {
                WeakReference<Object> mgrRef = lastPanelManagerRef;
                closeOpenDexPanels(mgrRef == null ? null : mgrRef.get());
                expandSystemShade(isQs);
                param.setResult(null);
                return;
            }
            if (isNotif) {
                if (dexListener == null) {
                    bindDexNotificationListener(appContext);
                } else {
                    publishDexNotifications();
                }
            }
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (popFlag(STATUS_CLICK_EXT_STACK)) {
                int[] d = EXTERNAL_STATUS_CLICK_DEPTH.get();
                if (d[0] > 0) d[0]--;
            }
        }
    };

    private static void closeOpenDexPanels(Object manager) {
        ArrayList<Object> panels;
        synchronized (OPENED_PANELS) {
            if (OPENED_PANELS.isEmpty()) {
                return;
            }
            panels = new ArrayList<Object>(OPENED_PANELS);
        }
        for (int i = 0; i < panels.size(); i++) {
            Object panel = panels.get(i);
            if (panel == null) continue;
            try {
                Method dismiss = noArg(panel.getClass(), "d");
                if (dismiss != null) {
                    dismiss.invoke(panel);
                }
            } catch (Throwable ignored) {}
        }
    }

    @SuppressWarnings("WrongConstant")
    private static void expandSystemShade(boolean quickSettings) {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastShadeTriggerMs < 150L) {
            return;
        }
        lastShadeTriggerMs = now;
        try {
            Context c = appContext;
            if (c == null) return;
            // Send cross-process command via Settings.Global to SystemUI, which holds
            // android.permission.EXPAND_STATUS_BAR and calls IStatusBarService with barType=0
            // (bypassing StatusBarManager.getBarTypeFromContext() which returns 1 in DeX mode).
            String cmd = (quickSettings ? "qs:" : "notif:") + now;
            android.provider.Settings.Global.putString(
                    c.getContentResolver(), "internaldex_shade_cmd", cmd);
            XposedBridge.log(TAG + ": requested SystemUI shade (" + (quickSettings ? "QS" : "Notifications") + ")");
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": expandSystemShade failed: " + error);
        }
    }

    private static final XC_MethodHook PUBLISH_NOTIFICATIONS = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!taskbarModsOn()) {
                return;
            }
            String stateName = (param.args != null && param.args.length > 0 && param.args[0] instanceof Enum)
                    ? ((Enum<?>) param.args[0]).name() : null;
            if ("STOP".equals(stateName)) {
                if (isNotificationRepoBuiltIn(param.thisObject)) {
                    repoCountActive = false;
                    if (dexListener != null) {
                        refreshNotificationCountFromListener(dexListener);
                    }
                }
                return;
            }
            if (stateName != null
                    && !"START".equals(stateName)
                    && !"CREATE_PANEL".equals(stateName)
                    && !"SHOW_PANEL".equals(stateName)) {
                return;
            }
            publishDexNotifications();
        }
    };

    private static void publishDexNotifications() {
        Object listener = dexListener;
        if (listener == null) {
            if (!rebindRequested) {
                rebindRequested = true;
                bindDexNotificationListener(appContext);
                requestNotificationRebind();
            }
            return;
        }
        try {
            int[] rawOut = new int[1];
            ArrayList<Object> kept = filterDexNotifications(listener, rawOut);
            int raw = rawOut[0];
            if (raw == 0 && notifPublishTries < 4) {
                notifPublishTries++;
                MAIN_HANDLER.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        publishDexNotifications();
                    }
                }, 700L);
                return;
            }
            if (raw > 0) {
                notifPublishTries = 0;
            }
            StatusBarNotification[] array = new StatusBarNotification[kept.size()];
            for (int i = 0; i < kept.size(); i++) {
                array[i] = (StatusBarNotification) kept.get(i);
            }
            Intent intent = new Intent("ACTION_NOTIFICATION_LISTENER_CONNECTED");
            intent.putExtra("data", array);
            Object ranking = listener.getClass().getMethod("getCurrentRanking").invoke(listener);
            if (ranking instanceof Parcelable) {
                intent.putExtra("rank", (Parcelable) ranking);
            }
            Object filter = listener.getClass().getMethod("getCurrentInterruptionFilter").invoke(listener);
            if (filter instanceof Integer) {
                intent.putExtra("interruptionFilter", ((Integer) filter).intValue());
            }
            Object app = listener.getClass().getMethod("getApplicationContext").invoke(listener);
            Class<?> broadcasts = Class.forName(
                    "androidx.localbroadcastmanager.content.LocalBroadcastManager",
                    false, listener.getClass().getClassLoader());
            Object manager = broadcasts.getMethod("getInstance", Context.class).invoke(null, app);
            broadcasts.getMethod("sendBroadcast", Intent.class).invoke(manager, intent);
            if (!repoCountActive) {
                publishNotificationCount(countActiveNotifications(kept));
            }
            if (kept.size() > 0 && !loggedNotifRefresh) {
                loggedNotifRefresh = true;
                XposedBridge.log(TAG + ": notification list reloaded " + kept.size() + " of " + raw);
            }
        } catch (Throwable error) {
            if (!loggedNotifRefresh) {
                loggedNotifRefresh = true;
                XposedBridge.log(TAG + ": notification reload failed: " + error);
            }
        }
    }

    private static ArrayList<Object> filterDexNotifications(Object listener, int[] rawOut) throws Exception {
        Object active = listener.getClass().getMethod("getActiveNotifications").invoke(listener);
        Object[] items = active instanceof Object[] ? (Object[]) active : new Object[0];
        // NotificationListener.d(StatusBarNotification) returns true when the notification
        // should be IGNORED (edge_lighting foreground service or another user profile),
        // and false when it should be KEPT.
        Method shouldIgnore = null;
        for (Method method : listener.getClass().getDeclaredMethods()) {
            Class<?>[] params = method.getParameterTypes();
            if ("d".equals(method.getName()) && params.length == 1
                    && method.getReturnType() == boolean.class
                    && StatusBarNotification.class.isAssignableFrom(params[0])) {
                shouldIgnore = method;
                shouldIgnore.setAccessible(true);
                break;
            }
        }
        if (shouldIgnore == null) {
            for (Method method : listener.getClass().getDeclaredMethods()) {
                Class<?>[] params = method.getParameterTypes();
                if (params.length == 1 && method.getReturnType() == boolean.class
                        && StatusBarNotification.class.isAssignableFrom(params[0])) {
                    shouldIgnore = method;
                    shouldIgnore.setAccessible(true);
                    break;
                }
            }
        }
        ArrayList<Object> kept = new ArrayList<Object>();
        int raw = 0;
        for (Object item : items) {
            if (item == null) {
                continue;
            }
            raw++;
            if (shouldIgnore != null && Boolean.TRUE.equals(shouldIgnore.invoke(listener, item))) {
                continue;
            }
            kept.add(item);
        }
        if (rawOut != null && rawOut.length > 0) {
            rawOut[0] = raw;
        }
        return kept;
    }

    private static boolean isMediaStyleNotification(Notification notif) {
        if (notif == null || notif.extras == null) {
            return false;
        }
        String tpl = notif.extras.getString("android.template");
        if (tpl == null) {
            return false;
        }
        return Notification.MediaStyle.class.getName().equals(tpl)
                || Notification.DecoratedMediaCustomViewStyle.class.getName().equals(tpl);
    }

    private static int countActiveNotifications(ArrayList<Object> items) {
        int count = 0;
        for (Object item : items) {
            if (item == null) {
                continue;
            }
            if (item instanceof StatusBarNotification) {
                Notification notif = ((StatusBarNotification) item).getNotification();
                if (notif != null) {
                    if ((notif.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
                        continue;
                    }
                    if (isMediaStyleNotification(notif)) {
                        continue;
                    }
                }
            }
            count++;
        }
        return count;
    }

    private static void refreshNotificationCountFromListener(Object listener) {
        if (listener == null || repoCountActive || !taskbarModsOn()) {
            return;
        }
        try {
            ArrayList<Object> kept = filterDexNotifications(listener, null);
            publishNotificationCount(countActiveNotifications(kept));
        } catch (Throwable ignored) {}
    }

    private static final XC_MethodHook REFRESH_NOTIFICATION_COUNT = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!taskbarModsOn() || param.thisObject == null) {
                return;
            }
            dexListener = param.thisObject;
            refreshNotificationCountFromListener(param.thisObject);
        }
    };

    private static void requestNotificationRebind() {
        bindDexNotificationListener(appContext);
        try {
            NotificationListenerService.requestRebind(new ComponentName(LAUNCHER, DEX_LISTENER));
        } catch (Throwable ignored) {}
    }

    private static final XC_MethodHook NOTIFICATION_COUNT = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            boolean allow = taskbarModsOn() && isNotificationRepoBuiltIn(param.thisObject);
            pushFlag(REPO_INSIG_STACK, allow);
            if (allow) {
                ALLOW_INSIGNIFICANT_DEPTH.get()[0]++;
            }
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            boolean builtInRepo = popFlag(REPO_INSIG_STACK);
            if (builtInRepo) {
                int[] d = ALLOW_INSIGNIFICANT_DEPTH.get();
                if (d[0] > 0) d[0]--;
            }
            if (!taskbarModsOn() || param.args.length == 0 || !builtInRepo) {
                return;
            }
            int count = countNotifications(param.args[0]);
            if (count < 0) {
                return;
            }
            repoCountActive = true;
            publishNotificationCount(count);
        }
    };

    private static void publishNotificationCount(int count) {
        if (loggedBadge && notificationCount == count) {
            return;
        }
        notificationCount = count;
        if (!loggedBadge) {
            loggedBadge = true;
            XposedBridge.log(TAG + ": notification badge count -> " + count
                    + (repoCountActive ? " (repo)" : " (listener)"));
        }
        MAIN_HANDLER.post(new Runnable() {
            @Override
            public void run() {
                paintNotificationBadges();
            }
        });
    }

    private static int countNotifications(Object arg) {
        if (!(arg instanceof Collection)) {
            return -1;
        }
        int count = 0;
        for (Object item : (Collection<?>) arg) {
            if (item == null) {
                continue;
            }
            try {
                Object summary = item.getClass().getMethod("isGroupSummary").invoke(item);
                if (Boolean.TRUE.equals(summary)) {
                    continue;
                }
            } catch (Throwable ignored) {
                return -1;
            }
            count++;
        }
        return count;
    }

    private static void attachNotificationBadge(Object binding) {
        if (!taskbarModsOn()) {
            return;
        }
        View button = findBindingViewByEntry(binding, "e", "noti");
        if (!(button instanceof ViewGroup) || !isBuiltInView(button)) {
            return;
        }
        ViewGroup group = (ViewGroup) button;
        synchronized (NOTIFICATION_BADGES) {
            WeakReference<TextView> existing = NOTIFICATION_BADGES.get(group);
            if (existing != null && existing.get() != null) {
                paintNotificationBadges();
                return;
            }
        }
        try {
            Context context = group.getContext();
            float sf = Math.max(0.75f, Math.min(1.35f, scaleFactor));
            TextView badge = new TextView(context);
            badge.setTextSize(10f * sf);
            int padH = Math.max(1, Math.round(dp(context, 3) * sf));
            int minSide = Math.max(1, Math.round(dp(context, 14) * sf));
            badge.setPadding(padH, 0, padH, 0);
            badge.setTextColor(0xFFFFFFFF);
            badge.setGravity(Gravity.CENTER);
            badge.setMinWidth(minSide);
            badge.setMinHeight(minSide);
            badge.setClickable(false);
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(0xFFE53935);
            badge.setBackground(dot);
            ViewGroup.LayoutParams layout;
            if (group instanceof FrameLayout) {
                FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                flp.gravity = Gravity.TOP | Gravity.END;
                layout = flp;
            } else if (group instanceof LinearLayout) {
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                llp.gravity = Gravity.TOP | Gravity.END;
                layout = llp;
            } else {
                layout = new ViewGroup.MarginLayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            group.addView(badge, layout);
            synchronized (NOTIFICATION_BADGES) {
                NOTIFICATION_BADGES.put(group, new WeakReference<TextView>(badge));
            }
            if (!repoCountActive && dexListener != null) {
                final Object listenerSnap = dexListener;
                MAIN_HANDLER.post(new Runnable() {
                    @Override
                    public void run() {
                        refreshNotificationCountFromListener(listenerSnap);
                    }
                });
            } else if (dexListener == null) {
                bindDexNotificationListener(appContext);
            }
            paintNotificationBadges();
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": notification badge failed: " + error);
        }
    }

    private static void paintNotificationBadges() {
        int count = notificationCount;
        String label = count > 99 ? "99+" : Integer.toString(count);
        synchronized (NOTIFICATION_BADGES) {
            Iterator<WeakReference<TextView>> it = NOTIFICATION_BADGES.values().iterator();
            while (it.hasNext()) {
                WeakReference<TextView> ref = it.next();
                TextView badge = ref == null ? null : ref.get();
                if (badge == null) {
                    it.remove();
                    continue;
                }
                try {
                    if (count <= 0) {
                        badge.setVisibility(View.GONE);
                    } else {
                        badge.setText(label);
                        badge.setVisibility(View.VISIBLE);
                    }
                } catch (Throwable ignored) {}
            }
        }
    }

    private static int dp(Context context, int value) {
        float density = contextDensity(context);
        if (density < 1f) {
            density = 1f;
        }
        return Math.round(value * density);
    }

    private static final XC_MethodHook REMEMBER_NOTIFICATIONS = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            dexListener = param.thisObject;
            notifPublishTries = 0;
            if (!loggedListener) {
                loggedListener = true;
                XposedBridge.log(TAG + ": notification listener connected");
            }
            if (taskbarModsOn()) {
                publishDexNotifications();
            }
        }
    };

    private static final XC_MethodHook FORGET_NOTIFICATIONS = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (dexListener == param.thisObject) {
                dexListener = null;
                repoCountActive = false;
                notificationCount = 0;
                MAIN_HANDLER.post(new Runnable() {
                    @Override
                    public void run() {
                        paintNotificationBadges();
                    }
                });
            }
        }
    };

    private static void hookQuickSettings(ClassLoader loader) {
        try {
            Class<?> type = Class.forName(
                    "com.honeyspace.ui.honeypots.dexpanel.quicksettings.viewmodel.QuickSettingViewModel",
                    false, loader);
            int hooked = 0;
            for (Method method : type.getDeclaredMethods()) {
                if ("b".equals(method.getName()) && method.getParameterTypes().length == 3) {
                    XposedBridge.hookMethod(method, SAFE_TILE_UPDATE);
                    hooked++;
                }
            }
            if (hooked == 0) {
                for (Method method : type.getDeclaredMethods()) {
                    Class<?>[] params = method.getParameterTypes();
                    if (params.length == 3 && params[0] == type && params[1].getName().contains("Observable")) {
                        XposedBridge.hookMethod(method, SAFE_TILE_UPDATE);
                        hooked++;
                    }
                }
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not guard quick settings: " + error);
        }
    }

    private static final XC_MethodHook SAFE_TILE_UPDATE = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            Throwable thrown = param.getThrowable();
            if (thrown instanceof IndexOutOfBoundsException) {
                param.setThrowable(null);
                if (!loggedQsGuard) {
                    loggedQsGuard = true;
                    XposedBridge.log(TAG + ": ignored empty quick settings update");
                }
            }
        }
    };

    private static void hookBatteryDrawable(ClassLoader loader) {
        LauncherClassResolver.ResolvedClasses resolved = LauncherClassResolver.getCached();
        String drawableCls = (resolved != null && resolved.batteryDrawableClass != null)
                ? resolved.batteryDrawableClass : "R6.d";
        ArrayList<String> coroutineClasses = new ArrayList<String>();
        if (resolved != null && !resolved.batteryCoroutineClasses.isEmpty()) {
            coroutineClasses.addAll(resolved.batteryCoroutineClasses);
        } else if (resolved != null && resolved.batteryCoroutineClass != null) {
            coroutineClasses.add(resolved.batteryCoroutineClass);
        } else {
            coroutineClasses.add("R6.b");
        }
        try {
            Class<?> type = Class.forName(drawableCls, false, loader);
            int hooked = 0;
            for (Method method : type.getDeclaredMethods()) {
                if ("g".equals(method.getName()) && method.getParameterTypes().length == 0) {
                    XposedBridge.hookMethod(method, WIDEN_BATTERY);
                    hooked++;
                }
            }
            if (hooked == 0) {
                for (Method method : type.getDeclaredMethods()) {
                    if (method.getParameterTypes().length == 0 && method.getReturnType() == void.class
                            && !Modifier.isStatic(method.getModifiers())
                            && !"getTAG".equals(method.getName())) {
                        XposedBridge.hookMethod(method, WIDEN_BATTERY);
                    }
                }
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook battery drawable: " + error);
        }
        for (int i = 0; i < coroutineClasses.size(); i++) {
            String coroutineCls = coroutineClasses.get(i);
            try {
                Class<?> coroutine = Class.forName(coroutineCls, false, loader);
                for (Method method : coroutine.getDeclaredMethods()) {
                    if ("invokeSuspend".equals(method.getName())) {
                        XposedBridge.hookMethod(method, RESIZE_BATTERY_COROUTINE);
                    }
                }
            } catch (Throwable error) {
                XposedBridge.log(TAG + ": could not hook battery coroutine (" + coroutineCls + "): " + error);
            }
        }
        try {
            Class<?> meter = Class.forName(
                    "com.honeyspace.ui.honeypots.taskbar.presentation.battery.BatteryMeterView",
                    false, loader);
            for (Method method : meter.getDeclaredMethods()) {
                String name = method.getName();
                if ("onConfigurationChanged".equals(name) || "onAttachedToWindow".equals(name)) {
                    XposedBridge.hookMethod(method, RESIZE_BATTERY_VIEW);
                }
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook battery view: " + error);
        }
    }

    private static final XC_MethodHook WIDEN_BATTERY = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!taskbarModsOn()) {
                return;
            }
            if (param.thisObject instanceof Drawable) {
                Drawable.Callback cb = ((Drawable) param.thisObject).getCallback();
                if (cb instanceof View && !isBuiltInView((View) cb)) {
                    return;
                }
            }
            widenBatteryDrawable(param.thisObject);
        }
    };

    private static final XC_MethodHook RESIZE_BATTERY_COROUTINE = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!taskbarModsOn()) {
                return;
            }
            Object meter = findFieldByType(
                    param.thisObject,
                    "com.honeyspace.ui.honeypots.taskbar.presentation.battery.BatteryMeterView",
                    "f");
            if (meter instanceof View) {
                scheduleBatterySize((View) meter, true);
            }
        }
    };

    private static final XC_MethodHook RESIZE_BATTERY_VIEW = new XC_MethodHook() {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!taskbarModsOn()) {
                return;
            }
            if (param.thisObject instanceof View) {
                scheduleBatterySize((View) param.thisObject, false);
            }
        }
    };

    private static void widenBatteryDrawable(Object drawable) {
        try {
            Class<?> type = drawable.getClass();
            Field widthField = null;
            Field heightField = null;
            Field stableField = null;
            try {
                widthField = type.getDeclaredField("r");
                heightField = type.getDeclaredField("s");
                stableField = type.getDeclaredField("u");
            } catch (NoSuchFieldException ignored) {}
            if (widthField == null || widthField.getType() != int.class
                    || heightField == null || heightField.getType() != int.class) {
                int iw = (drawable instanceof Drawable)
                        ? ((Drawable) drawable).getIntrinsicWidth()
                        : ((Integer) type.getMethod("getIntrinsicWidth").invoke(drawable)).intValue();
                int ih = (drawable instanceof Drawable)
                        ? ((Drawable) drawable).getIntrinsicHeight()
                        : ((Integer) type.getMethod("getIntrinsicHeight").invoke(drawable)).intValue();
                if (iw <= 0 || ih <= 0) return;
                widthField = null;
                heightField = null;
                stableField = null;
                for (Field f : type.getDeclaredFields()) {
                    if (f.getType() != int.class || Modifier.isStatic(f.getModifiers())) continue;
                    f.setAccessible(true);
                    int val = f.getInt(drawable);
                    if (val == iw && widthField == null) {
                        widthField = f;
                    } else if (val == ih && heightField == null) {
                        heightField = f;
                    }
                }
                if (widthField == null || heightField == null) return;
            }
            widthField.setAccessible(true);
            heightField.setAccessible(true);
            if (stableField != null) {
                stableField.setAccessible(true);
            }
            int width = widthField.getInt(drawable);
            int height = heightField.getInt(drawable);
            int stable = (stableField != null && stableField.getType() == int.class)
                    ? stableField.getInt(drawable) : 0;
            if (width <= 0 || height <= 0) {
                return;
            }
            int thick = stable > 0 ? stable : Math.min(width, height);
            int wide = Math.max(Math.max(width, height), thick * 2);
            if (width == wide && height == thick) {
                return;
            }
            widthField.setInt(drawable, wide);
            heightField.setInt(drawable, thick);
            if (drawable instanceof Drawable) {
                ((Drawable) drawable).setBounds(0, 0, wide, thick);
            } else {
                type.getMethod("setBounds", int.class, int.class, int.class, int.class)
                        .invoke(drawable, Integer.valueOf(0), Integer.valueOf(0),
                                Integer.valueOf(wide), Integer.valueOf(thick));
            }
        } catch (Throwable ignored) {}
    }

    private static void fixBatteryIcon(Object binding) {
        if (!taskbarModsOn()) {
            return;
        }
        View meter = findBatteryMeterView(binding);
        if (meter != null && isBuiltInView(meter)) {
            scheduleBatterySize(meter, false);
        }
    }

    private static void scheduleBatterySize(final View view, boolean immediate) {
        if (view == null) return;
        if (immediate && Looper.myLooper() == Looper.getMainLooper()) {
            applyBatterySize(view);
        }
        try {
            view.post(new Runnable() {
                @Override
                public void run() {
                    applyBatterySize(view);
                }
            });
        } catch (Throwable ignored) {}
    }

    private static void applyBatterySize(View meter) {
        if (!taskbarModsOn() || !isBuiltInView(meter)) {
            return;
        }
        try {
            Object image = findFieldByType(meter, "android.widget.ImageView", "c");
            if (!(image instanceof ImageView)) {
                return;
            }
            ImageView icon = (ImageView) image;
            Drawable drawable = icon.getDrawable();
            if (drawable == null) {
                return;
            }
            widenBatteryDrawable(drawable);
            int intrinsicWidth = drawable.getIntrinsicWidth();
            int intrinsicHeight = drawable.getIntrinsicHeight();
            if (intrinsicWidth <= 0 || intrinsicHeight <= 0) {
                return;
            }
            int wantHeight = Math.min(intrinsicWidth, intrinsicHeight);
            int wantWidth = Math.max(intrinsicWidth, wantHeight * 2);
            int measuredWidth = icon.getWidth();
            int measuredHeight = icon.getHeight();
            boolean portrait = measuredWidth > 0 && measuredWidth <= measuredHeight;
            ViewGroup.LayoutParams currentParams = icon.getLayoutParams();
            boolean paramsMismatch = currentParams == null
                    || currentParams.width != wantWidth
                    || currentParams.height != wantHeight;
            int key = wantWidth * 10000 + wantHeight;
            synchronized (BATTERY_SIZE) {
                Integer saved = BATTERY_SIZE.get(icon);
                if (saved != null && saved.intValue() == key && !portrait && !paramsMismatch) {
                    return;
                }
                if (portrait) {
                    Integer prevTries = BATTERY_FIX_TRIES.get(icon);
                    int tries = prevTries == null ? 0 : prevTries.intValue();
                    if (tries >= 6 && !paramsMismatch) {
                        return;
                    }
                    BATTERY_FIX_TRIES.put(icon, Integer.valueOf(tries + 1));
                }
                BATTERY_SIZE.put(icon, Integer.valueOf(key));
            }
            sizeBox(icon, wantWidth, wantHeight);
            if (!loggedBattery) {
                loggedBattery = true;
                XposedBridge.log(TAG + ": battery icon sized to " + wantWidth + "x" + wantHeight
                        + " (intrinsic " + intrinsicWidth + "x" + intrinsicHeight + ")");
            }
        } catch (Throwable ignored) {}
    }

    private static void sizeBox(View view, int width, int height) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params != null && (params.width != width || params.height != height)) {
            params.width = width;
            params.height = height;
            view.setLayoutParams(params);
        }
        view.setMinimumWidth(width);
        view.setMinimumHeight(height);
    }

    private static int attachNamedClicks(Object binding, String[] views, String[] listeners) {
        int attached = 0;
        for (int i = 0; i < views.length; i++) {
            Object viewObj = field(binding, views[i]);
            Object listenerObj = field(binding, listeners[i]);
            if (!(viewObj instanceof View) || !(listenerObj instanceof View.OnClickListener)) {
                continue;
            }
            View view = (View) viewObj;
            try {
                if (view.hasOnClickListeners()) {
                    continue;
                }
                view.setOnClickListener((View.OnClickListener) listenerObj);
                attached++;
            } catch (Throwable ignored) {}
        }
        return attached;
    }

    private static void fillPanelList(Object manager) {
        try {
            Object map = findPanelMap(manager);
            if (!(map instanceof Map) || !((Map<?, ?>) map).isEmpty()) {
                return;
            }
            Object components = field(manager, "components");
            if (!(components instanceof Map) || ((Map<?, ?>) components).isEmpty()) {
                return;
            }
            @SuppressWarnings("unchecked")
            Map<Object, Object> panels = (Map<Object, Object>) map;
            int count = 0;
            for (Object provider : ((Map<?, ?>) components).values()) {
                if (provider == null) {
                    continue;
                }
                Object panel = provider.getClass().getMethod("get").invoke(provider);
                if (panel == null) {
                    continue;
                }
                Method keyMethod = findEnumGetter(panel.getClass(), "g");
                if (keyMethod == null) {
                    continue;
                }
                Object key = keyMethod.invoke(panel);
                if (key == null) {
                    continue;
                }
                panels.put(key, provider);
                count++;
            }
            XposedBridge.log(TAG + ": panel list filled " + count);
        } catch (Throwable error) {
            if (!loggedPanels) {
                loggedPanels = true;
                XposedBridge.log(TAG + ": panel list fill failed: " + error);
            }
        }
    }

    private static void startPanelServices(Object manager) {
        if (!taskbarModsOn() || manager == null || STARTED_PANEL_MANAGERS.contains(manager)) {
            return;
        }
        int bound = 0;
        try {
            Object componentServices = field(manager, "componentServices");
            Object running = findServiceMap(manager);
            if (componentServices instanceof Map && running instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<Object, Object> dest = (Map<Object, Object>) running;
                for (Object provider : ((Map<?, ?>) componentServices).values()) {
                    if (!isProvider(manager, provider)) {
                        continue;
                    }
                    Object service = provide(provider);
                    if (service == null) {
                        continue;
                    }
                    try {
                        Method keyOf = findEnumGetter(service.getClass(), "a");
                        if (keyOf == null) {
                            continue;
                        }
                        Object key = keyOf.invoke(service);
                        if (key != null) {
                            dest.put(key, provider);
                        }
                    } catch (Throwable ignored) {}
                }
            }
            Object components = field(manager, "components");
            if (components instanceof Map) {
                for (Object provider : ((Map<?, ?>) components).values()) {
                    if (!isProvider(manager, provider)) {
                        continue;
                    }
                    watchPanelProvider(manager, provider);
                    Object panel = provide(provider);
                    if (panel == null) {
                        continue;
                    }
                    try {
                        OPENED_PANELS.add(panel);
                        armPanel(manager, panel, provider);
                        Method start = noArg(panel.getClass(), "m");
                        if (start != null) {
                            start.invoke(panel);
                            bound++;
                        }
                    } catch (Throwable ignored) {}
                }
            }
            Object sysui = field(manager, "desktopSysUi");
            if (sysui != null) {
                try {
                    Method register = noArg(sysui.getClass(), "register");
                    if (register != null) {
                        register.invoke(sysui);
                    }
                } catch (Throwable ignored) {}
            }
            if (bound > 0) {
                STARTED_PANEL_MANAGERS.add(manager);
            }
        } catch (Throwable ignored) {}
    }

    private static boolean isProvider(Object manager, Object value) {
        if (value == null || manager == null) {
            return false;
        }
        try {
            Class<?> type = Class.forName("javax.inject.Provider", false, manager.getClass().getClassLoader());
            return type.isInstance(value);
        } catch (ClassNotFoundException missing) {
            return false;
        }
    }

    private static void watchPanelProvider(final Object manager, final Object provider) {
        PANEL_PROVIDER_MANAGERS.put(provider, new WeakReference<Object>(manager));
        Class<?> type = provider.getClass();
        synchronized (HOOKED_PROVIDER_GET) {
            if (!HOOKED_PROVIDER_GET.add(type)) {
                return;
            }
        }
        try {
            Method get = type.getMethod("get");
            XposedBridge.hookMethod(get, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    WeakReference<Object> ownerRef = PANEL_PROVIDER_MANAGERS.get(param.thisObject);
                    Object owner = ownerRef == null ? null : ownerRef.get();
                    Object panel = param.getResult();
                    if (owner == null || panel == null) {
                        return;
                    }
                    OPENED_PANELS.add(panel);
                    try {
                        armPanel(owner, panel, param.thisObject);
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    private static boolean armPanel(Object manager, Object panel, Object provider) throws Exception {
        ClassLoader loader = manager.getClass().getClassLoader();
        Class<?> fn1Type = null;
        try {
            fn1Type = Class.forName("kotlin.jvm.functions.Function1", false, loader);
        } catch (Throwable ignored) {}

        Field target = null;
        Class<?> callbackType = null;
        // Fast-path: check field "f" first, then scan hierarchy for Function1 field.
        Class<?> type = panel.getClass();
        while (type != null && target == null) {
            try {
                Field f = type.getDeclaredField("f");
                if (fn1Type == null || fn1Type.isAssignableFrom(f.getType())) {
                    Constructor<?> c = find3ArgIntCtor(f.getType());
                    if (c != null) {
                        target = f;
                        callbackType = f.getType();
                        break;
                    }
                }
            } catch (NoSuchFieldException ignored) {}
            for (Field f : type.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (fn1Type != null && fn1Type.isAssignableFrom(f.getType())) {
                    if (find3ArgIntCtor(f.getType()) != null) {
                        target = f;
                        callbackType = f.getType();
                        break;
                    }
                }
            }
            type = type.getSuperclass();
        }
        if (target == null || callbackType == null) {
            return false;
        }
        Constructor<?> ctor = find3ArgIntCtor(callbackType);
        if (ctor == null) {
            return false;
        }
        ctor.setAccessible(true);
        Object callback = ctor.newInstance(Integer.valueOf(5), manager, provider);
        target.setAccessible(true);
        target.set(panel, callback);
        return true;
    }

    private static Constructor<?> find3ArgIntCtor(Class<?> type) {
        if (type == null) return null;
        for (Constructor<?> candidate : type.getDeclaredConstructors()) {
            Class<?>[] params = candidate.getParameterTypes();
            if (params.length == 3 && params[0] == int.class) {
                return candidate;
            }
        }
        return null;
    }

    static View findBindingViewByEntry(Object binding, String preferredField, String entrySubstring) {
        Object preferred = field(binding, preferredField);
        boolean preferredHasNoName = false;
        if (preferred instanceof View) {
            String entry = entryName((View) preferred);
            if (entry != null && entry.contains(entrySubstring)) {
                return (View) preferred;
            }
            preferredHasNoName = (entry == null);
        }
        Class<?> type = binding.getClass();
        while (type != null && !"androidx.databinding.ViewDataBinding".equals(type.getName())) {
            for (Field f : type.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!View.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(binding);
                    if (v instanceof View) {
                        String entry = entryName((View) v);
                        if (entry != null && entry.contains(entrySubstring)) {
                            return (View) v;
                        }
                    }
                } catch (Throwable ignored) {}
            }
            type = type.getSuperclass();
        }
        return (preferredHasNoName && preferred instanceof View) ? (View) preferred : null;
    }

    private static View findBatteryMeterView(Object binding) {
        Object fast = field(field(binding, "p"), "f");
        if (fast instanceof View && fast.getClass().getName().endsWith("BatteryMeterView")) {
            return (View) fast;
        }
        Class<?> type = binding.getClass();
        while (type != null && !"androidx.databinding.ViewDataBinding".equals(type.getName())) {
            for (Field f : type.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object val = f.get(binding);
                    if (val instanceof View && val.getClass().getName().endsWith("BatteryMeterView")) {
                        return (View) val;
                    }
                    if (val != null && isInstanceOfName(val.getClass(), "androidx.databinding.ViewDataBinding")) {
                        Class<?> nested = val.getClass();
                        while (nested != null && !"androidx.databinding.ViewDataBinding".equals(nested.getName())) {
                            for (Field nf : nested.getDeclaredFields()) {
                                if (Modifier.isStatic(nf.getModifiers())) continue;
                                nf.setAccessible(true);
                                Object nv = nf.get(val);
                                if (nv instanceof View && nv.getClass().getName().endsWith("BatteryMeterView")) {
                                    return (View) nv;
                                }
                            }
                            nested = nested.getSuperclass();
                        }
                    }
                } catch (Throwable ignored) {}
            }
            type = type.getSuperclass();
        }
        return (fast instanceof View && fast.getClass().getName().endsWith("BatteryMeterView"))
                ? (View) fast : null;
    }

    private static Object findPanelMap(Object manager) {
        Object fast = field(manager, "i");
        if (fast instanceof Map) return fast;
        return findNthLinkedHashMap(manager, 0);
    }

    private static Object findServiceMap(Object manager) {
        Object fast = field(manager, "j");
        if (fast instanceof Map) return fast;
        return findNthLinkedHashMap(manager, 1);
    }

    private static Object findNthLinkedHashMap(Object target, int index) {
        int seen = 0;
        for (Field f : target.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if ("java.util.LinkedHashMap".equals(f.getType().getName())) {
                if (seen == index) {
                    try {
                        f.setAccessible(true);
                        return f.get(target);
                    } catch (Throwable ignored) {}
                }
                seen++;
            }
        }
        return null;
    }

    private static Method findEnumGetter(Class<?> type, String preferredName) {
        Method preferred = noArg(type, preferredName);
        if (preferred != null && preferred.getReturnType().isEnum()) {
            return preferred;
        }
        Class<?> current = type;
        while (current != null) {
            for (Method m : current.getDeclaredMethods()) {
                if (m.getParameterTypes().length == 0 && m.getReturnType().isEnum()
                        && !Modifier.isStatic(m.getModifiers())) {
                    m.setAccessible(true);
                    return m;
                }
            }
            current = current.getSuperclass();
        }
        return preferred;
    }

    private static Object findFieldByType(Object target, String typeName, String preferredField) {
        if (target == null) return null;
        Object fast = field(target, preferredField);
        if (fast != null && isInstanceOfName(fast.getClass(), typeName)) {
            return fast;
        }
        Class<?> type = target.getClass();
        while (type != null) {
            for (Field f : type.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(target);
                    if (v != null && isInstanceOfName(v.getClass(), typeName)) {
                        return v;
                    }
                } catch (Throwable ignored) {}
            }
            type = type.getSuperclass();
        }
        return fast;
    }

    private static boolean isInstanceOfName(Class<?> cls, String targetName) {
        while (cls != null) {
            if (targetName.equals(cls.getName())) return true;
            cls = cls.getSuperclass();
        }
        return false;
    }

    private static Object provide(Object provider) {
        if (provider == null) {
            return null;
        }
        try {
            return provider.getClass().getMethod("get").invoke(provider);
        } catch (Throwable error) {
            return null;
        }
    }

    private static Method noArg(Class<?> type, String name) {
        Class<?> current = type;
        while (current != null) {
            try {
                Method method = current.getDeclaredMethod(name);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException missing) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    static Object field(Object target, String name) {
        if (target == null) {
            return null;
        }
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                Field found = type.getDeclaredField(name);
                found.setAccessible(true);
                return found.get(target);
            } catch (NoSuchFieldException missing) {
                type = type.getSuperclass();
            } catch (Throwable error) {
                return null;
            }
        }
        return null;
    }

    private static void hookDisplays() {
        try {
            hookDisplayFactory(Class.forName("android.app.ContextImpl"));
        } catch (Throwable ignored) {}
        try {
            hookWindowType(Class.forName("android.app.ContextImpl"));
        } catch (Throwable ignored) {}
        try {
            Class<?> options = Class.forName("android.app.ActivityOptions");
            for (Method method : options.getDeclaredMethods()) {
                Class<?>[] params = method.getParameterTypes();
                if ("setLaunchDisplayId".equals(method.getName())
                        && params.length == 1
                        && params[0] == int.class) {
                    XposedBridge.hookMethod(method, LAUNCH_DISPLAY);
                }
            }
        } catch (Throwable ignored) {}
        try {
            Class<?> global = Class.forName("android.view.WindowManagerGlobal");
            for (Method method : global.getDeclaredMethods()) {
                if (!"addView".equals(method.getName()) || Modifier.isAbstract(method.getModifiers())) {
                    continue;
                }
                XposedBridge.hookMethod(method, ADD_VIEW);
            }
        } catch (Throwable ignored) {}
        try {
            Class<?> impl = Class.forName("android.view.WindowManagerImpl");
            for (Method method : impl.getDeclaredMethods()) {
                if (Modifier.isAbstract(method.getModifiers())) {
                    continue;
                }
                if ("addView".equals(method.getName())) {
                    XposedBridge.hookMethod(method, ADD_VIEW);
                } else if ("updateViewLayout".equals(method.getName())) {
                    XposedBridge.hookMethod(method, UPDATE_VIEW_LAYOUT);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static int hookWindowType(Class<?> type) {
        int count = 0;
        for (Method method : type.getDeclaredMethods()) {
            if (!"createWindowContext".equals(method.getName()) || Modifier.isAbstract(method.getModifiers())) {
                continue;
            }
            try {
                XposedBridge.hookMethod(method, WINDOW_TYPE);
                count++;
            } catch (Throwable ignored) {}
        }
        return count;
    }

    private static final XC_MethodHook WINDOW_TYPE = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!taskbarModsOn() || param.args == null) {
                return;
            }
            if (DEX_UI_BUILTIN_DEPTH.get()[0] <= 0) {
                for (int i = 0; i < param.args.length; i++) {
                    Object arg = param.args[i];
                    if (arg instanceof Display
                            && !isBuiltInDisplayObject(arg) && isActiveExternalDisplay(arg)) {
                        return;
                    }
                }
                if (param.thisObject instanceof Context && !isBuiltInDisplay((Context) param.thisObject)) {
                    return;
                }
            }
            for (int i = 0; i < param.args.length; i++) {
                if (!(param.args[i] instanceof Integer)) {
                    continue;
                }
                if (((Integer) param.args[i]).intValue() != PANEL_WINDOW_TYPE) {
                    continue;
                }
                param.args[i] = Integer.valueOf(OVERLAY_WINDOW_TYPE);
                if (!loggedWindowType) {
                    loggedWindowType = true;
                    XposedBridge.log(TAG + ": panel windows open on this screen");
                }
            }
        }
    };

    private static void hookStatusIcons(ClassLoader loader) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.honeyspace.ui.honeypots.taskbar.presentation.StatusIconAreaView",
                    loader,
                    "onFinishInflate",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.thisObject instanceof View && isBuiltInView((View) param.thisObject)) {
                                watchStatusIcons((View) param.thisObject);
                            }
                        }
                    });
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": could not hook status icons: " + error);
        }
    }

    private static void watchStatusIcons(final View area) {
        if (area == null) return;
        synchronized (WATCHED_STATUS_AREAS) {
            if (WATCHED_STATUS_AREAS.containsKey(area)) {
                return;
            }
            WATCHED_STATUS_AREAS.put(area, Boolean.TRUE);
        }
        try {
            area.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
                @Override
                public void onGlobalLayout() {
                    growStatusIcons(area, area.getHeight());
                }
            });
        } catch (Throwable ignored) {}
    }

    private static boolean growStatusIcons(View area, int windowHeight) {
        if (!taskbarModsOn() || !(area instanceof ViewGroup) || !isBuiltInView(area)) {
            return false;
        }
        int dex = dexBarPx(area);
        int bar = windowHeight;
        if (bar <= 0 || dex <= 0) {
            return false;
        }
        ViewGroup.LayoutParams areaParams = area.getLayoutParams();
        if (areaParams != null && area.getHeight() > 0 && Math.abs(area.getHeight() - bar) > 1) {
            areaParams.height = bar;
            area.setLayoutParams(areaParams);
        }
        synchronized (GROWN_ICONS) {
            Integer done = GROWN_ICONS.get(area);
            if (done != null && done.intValue() == bar) {
                return true;
            }
        }
        float factor = bar / (float) dex;
        if (Math.abs(factor - 1f) < 0.01f && !ORIGINAL_ICON_SIZES.containsKey(area)) {
            return false;
        }
        boolean changed = growIcons((ViewGroup) area, factor, bar);
        if (changed) {
            synchronized (GROWN_ICONS) {
                GROWN_ICONS.put(area, Integer.valueOf(bar));
            }
            XposedBridge.log(TAG + ": status icons scaled by " + factor);
        }
        return changed;
    }

    private static boolean growIcons(ViewGroup group, float factor, int bar) {
        boolean changed = false;
        int count = group.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = group.getChildAt(i);
            if (child == null) {
                continue;
            }
            if (isStatusIcon(child)) {
                ViewGroup.LayoutParams params = child.getLayoutParams();
                int[] orig;
                synchronized (ORIGINAL_ICON_SIZES) {
                    orig = ORIGINAL_ICON_SIZES.get(child);
                    if (orig == null) {
                        int w = child.getWidth();
                        int h = child.getHeight();
                        if (w > 0 && h > 0) {
                            orig = new int[] {w, h};
                            ORIGINAL_ICON_SIZES.put(child, orig);
                        }
                    }
                }
                if (params != null && orig != null) {
                    int targetW = Math.max(1, Math.round(orig[0] * factor));
                    int targetH = Math.max(1, Math.min(bar, Math.round(orig[1] * factor)));
                    if (params.width != targetW || params.height != targetH) {
                        params.width = targetW;
                        params.height = targetH;
                        child.setLayoutParams(params);
                        changed = true;
                    }
                }
            } else if (child instanceof ViewGroup) {
                changed |= growIcons((ViewGroup) child, factor, bar);
            }
        }
        return changed;
    }

    private static boolean isStatusIcon(View view) {
        String entry = entryName(view);
        if (entry != null) {
            if (entry.startsWith("btn_")
                    || "clock".equals(entry)
                    || "date".equals(entry)
                    || "date_and_clock".equals(entry)
                    || entry.contains("finder")
                    || entry.contains("battery")) {
                return true;
            }
        }
        String type = view.getClass().getName();
        if (type.contains("Battery") || type.endsWith("TextClock")) {
            return true;
        }
        boolean glyph = type.contains("ImageView")
                || type.contains("ImageButton")
                || type.endsWith("TextView");
        return glyph && insideStatusCluster(view);
    }

    private static boolean insideStatusCluster(View view) {
        ViewParent parent = view.getParent();
        Object current = view;
        for (int depth = 0; depth < 6 && current instanceof View; depth++) {
            String type = current.getClass().getName();
            if (type.endsWith("StatusIconAreaView") || type.contains("StatusPanel")) {
                return true;
            }
            String entry = entryName((View) current);
            if ("status_icon_area".equals(entry)
                    || "status_panel_container".equals(entry)
                    || "date_and_clock".equals(entry)) {
                return true;
            }
            parent = ((View) current).getParent();
            current = parent;
        }
        return false;
    }

    static String entryName(View view) {
        if (view == null) return null;
        try {
            int id = view.getId();
            if (id <= 0) {
                return null;
            }
            return view.getResources().getResourceEntryName(id);
        } catch (Throwable error) {
            return null;
        }
    }

    private static int dexBarPx(View view) {
        float density = contextDensity(view.getContext());
        if (cachedDexBarPx != 0 && Math.abs(density - cachedDexBarDensity) < 0.01f) {
            return cachedDexBarPx;
        }
        try {
            Context ctx = view.getContext();
            int id = getTaskBarHeightDexId(ctx);
            if (id == 0) {
                cachedDexBarPx = -1;
                cachedDexBarDensity = density;
                return cachedDexBarPx;
            }
            int px = view.getResources().getDimensionPixelSize(id);
            if (px > 0) {
                cachedDexBarPx = px;
                cachedDexBarDensity = density;
                return cachedDexBarPx;
            }
        } catch (Throwable ignored) {}
        cachedDexBarPx = -1;
        cachedDexBarDensity = density;
        return cachedDexBarPx;
    }

    private static int hookDisplayFactory(Class<?> type) {
        int count = 0;
        for (Method method : type.getDeclaredMethods()) {
            String name = method.getName();
            if (!"createDisplayContext".equals(name) && !"createWindowContext".equals(name)) {
                continue;
            }
            if (Modifier.isAbstract(method.getModifiers()) || Modifier.isNative(method.getModifiers())) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length == 0 || !"android.view.Display".equals(params[0].getName())) {
                continue;
            }
            try {
                XposedBridge.hookMethod(method, DISPLAY_CONTEXT);
                count++;
            } catch (Throwable ignored) {}
        }
        return count;
    }

    private static final XC_MethodHook DISPLAY_CONTEXT = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!taskbarModsOn() || param.args == null || param.args.length == 0 || param.args[0] == null) {
                return;
            }
            if (isBuiltInDisplayObject(param.args[0]) || displayIdOf(param.args[0]) < 0) {
                return;
            }
            if (DEX_UI_BUILTIN_DEPTH.get()[0] <= 0 && isActiveExternalDisplay(param.args[0])) {
                return;
            }
            int id = displayIdOf(param.args[0]);
            Object replacement = builtInDisplayObject();
            if (replacement == null) {
                return;
            }
            param.args[0] = replacement;
            if (!loggedRedirect) {
                loggedRedirect = true;
                XposedBridge.log(TAG + ": floating window display " + id + " redirected to built-in display");
            }
        }
    };

    private static final XC_MethodHook LAUNCH_DISPLAY = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!taskbarModsOn() || param.args == null || param.args.length == 0 || !(param.args[0] instanceof Integer)) {
                return;
            }
            int id = ((Integer) param.args[0]).intValue();
            if (id < 0 || isBuiltInDisplayId(id)) {
                return;
            }
            if (DEX_UI_BUILTIN_DEPTH.get()[0] <= 0 && isActiveExternalDisplayId(id)) {
                return;
            }
            param.args[0] = Integer.valueOf(Display.DEFAULT_DISPLAY);
        }
    };

    private static Context extractWindowManagerContext(Object wmObj) {
        if (wmObj == null) return null;
        try {
            Field f = windowManagerImplContextField;
            if (f != null && f.getDeclaringClass().isInstance(wmObj)) {
                Object val = f.get(wmObj);
                return (val instanceof Context) ? (Context) val : null;
            }
            Class<?> cls = wmObj.getClass();
            while (cls != null && cls != Object.class) {
                try {
                    f = cls.getDeclaredField("mContext");
                    f.setAccessible(true);
                    windowManagerImplContextField = f;
                    Object val = f.get(wmObj);
                    return (val instanceof Context) ? (Context) val : null;
                } catch (NoSuchFieldException ignored) {
                    cls = cls.getSuperclass();
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static int getWindowContextType(Context ctx) {
        if (ctx == null) return -1;
        try {
            Method m = contextGetWindowTypeMethod;
            if (m == null) {
                m = Context.class.getMethod("getWindowType");
                contextGetWindowTypeMethod = m;
            }
            Object res = m.invoke(ctx);
            if (res instanceof Integer) {
                return ((Integer) res).intValue();
            }
        } catch (Throwable ignored) {}
        return -1;
    }

    private static boolean isPanelWindowContext(Context ctx) {
        return getWindowContextType(ctx) == PANEL_WINDOW_TYPE;
    }

    private static void alignLayoutParamsTypeWithContext(Context wmCtx, Object params) {
        if (wmCtx == null || !(params instanceof WindowManager.LayoutParams)) return;
        int ctxType = getWindowContextType(wmCtx);
        if (ctxType != PANEL_WINDOW_TYPE && ctxType != OVERLAY_WINDOW_TYPE) {
            return;
        }
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) params;
        if ((lp.type == PANEL_WINDOW_TYPE || lp.type == OVERLAY_WINDOW_TYPE) && lp.type != ctxType) {
            lp.type = ctxType;
        }
    }

    private static final XC_MethodHook UPDATE_VIEW_LAYOUT = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (param.args == null || param.args.length < 2) {
                return;
            }
            // If the view was already added with a specific window type, never let relayout change it.
            if (param.args[0] instanceof View) {
                ViewGroup.LayoutParams existing = ((View) param.args[0]).getLayoutParams();
                if (existing instanceof WindowManager.LayoutParams
                        && param.args[1] instanceof WindowManager.LayoutParams) {
                    int existingType = ((WindowManager.LayoutParams) existing).type;
                    WindowManager.LayoutParams next = (WindowManager.LayoutParams) param.args[1];
                    if ((existingType == PANEL_WINDOW_TYPE || existingType == OVERLAY_WINDOW_TYPE)
                            && (next.type == PANEL_WINDOW_TYPE || next.type == OVERLAY_WINDOW_TYPE)
                            && next.type != existingType) {
                        next.type = existingType;
                        return;
                    }
                }
            }
            Context wmCtx = extractWindowManagerContext(param.thisObject);
            if (wmCtx != null) {
                alignLayoutParamsTypeWithContext(wmCtx, param.args[1]);
            }
        }
    };

    private static boolean hasActiveExternalDisplay() {
        Context context = appContext;
        if (context == null) return false;
        try {
            DisplayManager manager = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            if (manager == null) return false;
            Display[] displays = manager.getDisplays();
            if (displays != null) {
                for (Display d : displays) {
                    if (isActiveExternalDisplay(d)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static final XC_MethodHook ADD_VIEW = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (IN_RETRY_DEPTH.get()[0] > 0 || !taskbarModsOn() || param.args == null) {
                return;
            }
            Context wmCtx = extractWindowManagerContext(param.thisObject);
            if (wmCtx != null && !isBuiltInDisplay(wmCtx)) {
                if (param.args.length > 1) {
                    alignLayoutParamsTypeWithContext(wmCtx, param.args[1]);
                }
                return;
            }
            for (int i = 0; i < param.args.length; i++) {
                Object arg = param.args[i];
                if (arg instanceof Display
                        && !isBuiltInDisplayObject(arg) && isActiveExternalDisplay(arg)) {
                    return;
                }
            }
            if (DEX_UI_BUILTIN_DEPTH.get()[0] <= 0) {
                if (param.args.length > 0 && param.args[0] instanceof View) {
                    View v = (View) param.args[0];
                    if (!isBuiltInView(v)) {
                        return;
                    }
                }
            }
            boolean keepPanelType = isPanelWindowContext(wmCtx);
            if (!keepPanelType && param.args.length > 0 && param.args[0] instanceof View) {
                keepPanelType = isPanelWindowContext(((View) param.args[0]).getContext());
            }
            for (int i = 0; i < param.args.length; i++) {
                Object arg = param.args[i];
                if (arg == null) {
                    continue;
                }
                if (arg instanceof Display) {
                    if (!isBuiltInDisplayObject(arg)) {
                        Object replacement = builtInDisplayObject();
                        if (replacement != null) {
                            param.args[i] = replacement;
                        }
                    }
                }
                if (!keepPanelType) {
                    forceOverlayType(arg);
                }
            }
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            Throwable error = param.getThrowable();
            if (IN_RETRY_DEPTH.get()[0] <= 0 && taskbarModsOn() && error == null
                    && param.args != null && param.args.length > 1
                    && param.args[0] instanceof View
                    && param.args[1] instanceof ViewGroup.LayoutParams) {
                View added = (View) param.args[0];
                ViewGroup.LayoutParams params = (ViewGroup.LayoutParams) param.args[1];
                if (!loggedHeight && params.width == -1 && params.height >= 40 && params.height <= 500) {
                    loggedHeight = true;
                    XposedBridge.log(TAG + ": taskbar window view " + added.getClass().getName()
                            + " height " + params.height);
                }
            }
            if (IN_RETRY_DEPTH.get()[0] > 0 || !taskbarModsOn() || error == null) {
                return;
            }
            // Only retry on WindowManagerImpl (not WindowManagerGlobal) so a single failure isn't retried twice,
            // and never hijack external display windows onto the built-in display.
            if (!"android.view.WindowManagerImpl".equals(param.thisObject.getClass().getName())) {
                return;
            }
            Context wmCtx = extractWindowManagerContext(param.thisObject);
            if (wmCtx != null && !isBuiltInDisplay(wmCtx)) {
                return;
            }
            if (param.args == null || param.args.length < 2
                    || !(param.args[0] instanceof View)
                    || !(param.args[1] instanceof ViewGroup.LayoutParams)) {
                return;
            }
            if (!isBuiltInView((View) param.args[0]) && DEX_UI_BUILTIN_DEPTH.get()[0] <= 0) {
                return;
            }
            if (!loggedAddFailure) {
                loggedAddFailure = true;
                XposedBridge.log(TAG + ": panel window failed: " + error);
            }
            if (!invalidDisplay(error) && error.getClass().getName().indexOf("BadToken") < 0
                    && error.getClass().getName().indexOf("InvalidDisplay") < 0) {
                return;
            }
            Context context = appContext;
            if (context == null) {
                return;
            }
            IN_RETRY_DEPTH.get()[0]++;
            try {
                WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
                if (wm == null) {
                    return;
                }
                forceOverlayType(param.args[1]);
                wm.addView((View) param.args[0], (ViewGroup.LayoutParams) param.args[1]);
                param.setThrowable(null);
                XposedBridge.log(TAG + ": floating window attached to built-in display");
            } catch (Throwable retryError) {
                XposedBridge.log(TAG + ": floating window retry failed: " + retryError);
            } finally {
                int[] d = IN_RETRY_DEPTH.get();
                if (d[0] > 0) d[0]--;
            }
        }
    };

    private static void forceOverlayType(Object params) {
        if (params instanceof WindowManager.LayoutParams) {
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) params;
            if (lp.type == PANEL_WINDOW_TYPE) {
                lp.type = OVERLAY_WINDOW_TYPE;
            }
        }
    }

    private static boolean invalidDisplay(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            String name = current.getClass().getName();
            if (name.indexOf("InvalidDisplay") >= 0) {
                return true;
            }
            String message = current.getMessage();
            if (message != null && message.indexOf("InvalidDisplay") >= 0) {
                return true;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return false;
    }

    private static boolean isActiveExternalDisplay(Object display) {
        if (!(display instanceof Display)) {
            return false;
        }
        Display d = (Display) display;
        int id = d.getDisplayId();
        if (id <= Display.DEFAULT_DISPLAY) {
            return false;
        }
        if (!d.isValid()) {
            return false;
        }
        return isActiveExternalDisplayId(id);
    }

    private static boolean isActiveExternalDisplayId(int id) {
        if (id <= Display.DEFAULT_DISPLAY) {
            return false;
        }
        Context context = appContext;
        if (context == null) {
            return false;
        }
        try {
            DisplayManager manager = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            if (manager == null) {
                return false;
            }
            Display display = manager.getDisplay(id);
            return display != null && display.isValid() && !isBuiltInDisplayObject(display);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int displayIdOf(Object display) {
        if (display instanceof Display) {
            return ((Display) display).getDisplayId();
        }
        try {
            Object id = display.getClass().getMethod("getDisplayId").invoke(display);
            if (id instanceof Integer) {
                return ((Integer) id).intValue();
            }
        } catch (Throwable ignored) {}
        return -1;
    }

    private static Object builtInDisplayObject() {
        Context context = appContext;
        if (context == null) {
            return null;
        }
        try {
            DisplayManager manager = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            if (manager == null) {
                return null;
            }
            Display display = manager.getDisplay(Display.DEFAULT_DISPLAY);
            if (display != null) {
                return display;
            }
            Display[] displays = manager.getDisplays();
            if (displays != null) {
                for (Display d : displays) {
                    if (isBuiltInDisplayObject(d)) {
                        return d;
                    }
                }
            }
            return null;
        } catch (Throwable error) {
            return null;
        }
    }

    private static void restartForScale() {
        MAIN_HANDLER.removeCallbacks(SCALE_RESTART_RUNNABLE);
        MAIN_HANDLER.postDelayed(SCALE_RESTART_RUNNABLE, 600L);
    }

    private static void restartLauncher() {
        if (restartPosted) {
            return;
        }
        Context context = appContext;
        if (context != null) {
            try {
                SharedPreferences prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                long now = SystemClock.elapsedRealtime();
                long last = prefs.getLong(PREF_RESTART, 0L);
                if (last > 0L && now >= last && now - last < RESTART_COOLDOWN_MS) {
                    return;
                }
                prefs.edit().putLong(PREF_RESTART, now).apply();
            } catch (Throwable ignored) {}
        }
        restartPosted = true;
        XposedBridge.log(TAG + ": restarting One UI Home so the taskbar is created again");
        MAIN_HANDLER.post(new Runnable() {
            @Override
            public void run() {
                Process.killProcess(Process.myPid());
                System.exit(0);
            }
        });
    }
}
