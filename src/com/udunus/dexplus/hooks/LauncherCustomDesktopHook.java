package com.udunus.dexplus.hooks;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.app.AndroidAppHelper;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.display.DisplayManager;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Display;
import android.view.DragAndDropPermissions;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.udunus.dexplus.ui.ApkInstallActivity;
import com.udunus.dexplus.util.ModConfig;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class LauncherCustomDesktopHook {
    private static final String TAG_DEX_DESKTOP_VIEW = "dexplus_custom_dex_desktop";
    private static final String DESKTOP_PREFS = "dexplus_desktop_shortcuts";
    private static final String EXTERNAL_DESKTOP_PREFS = "dexplus_external_desktop_shortcuts";
    private static final String LEGACY_DESKTOP_PREFS = "minsos_dex_desktop_shortcuts";
    private static final String KEY_LEGACY_DESKTOP_PREFS_MIGRATED = "_migrated_legacy_desktop_prefs_v1";
    private static volatile boolean legacyDesktopPrefsMigrated;
    private static final String KEY_SHORTCUT_LIST = "shortcut_components_v1";
    private static final String KEY_SHORTCUT_POSITIONS = "shortcut_positions_v1";
    private static final String CUSTOM_SHORTCUT_PREFIX = "sc:";
    private static final String FILE_ENTRY_PREFIX = "file:";
    private static final String CUSTOM_SHORTCUT_DIR = "dexplus_shortcuts";
    private static final String EXTERNAL_CUSTOM_SHORTCUT_DIR = "dexplus_external_shortcuts";
    private static final String DEXSC_EXT = ModConfig.DEXSC_EXT;
    private static final String URL_EXT = ".url";
    private static final String DOTFILE_INIT = ".dexplus_initialized";
    private static final String DOTFILE_LAYOUT = ".dexplus_layout";
    private static final String DOTFILE_ORDER = ".dexplus_order";
    private static final int SORT_NAME = 0;
    private static final int SORT_DATE = 1;
    private static final int SORT_SIZE = 2;
    private static final int SORT_TYPE = 3;
    private static final ExecutorService sThumbExecutor = Executors.newFixedThreadPool(2);
    private static final ExecutorService sExternalMoveExecutor = Executors.newSingleThreadExecutor();
    private static final ExecutorService sDesktopLoadExecutor = Executors.newSingleThreadExecutor();
    private static final ExecutorService sFileOpExecutor = Executors.newSingleThreadExecutor();
    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static final Object FILE_DESKTOP_IO_LOCK = DesktopFileOps.FILE_DESKTOP_IO_LOCK;
    private static final LruCache<String, Bitmap> sThumbCache = new LruCache<>(64);
    private static final LruCache<String, Bitmap> sFileTypeIconCache = new LruCache<>(64);
    private static final LruCache<String, CachedDexscData> sDexscCache = new LruCache<>(256);
    private static final LruCache<String, CachedAppEntry> sPrefsAppCache = new LruCache<>(128);
    private static volatile Bitmap sFolderIconBitmap;
    private static volatile Bitmap sShortcutBadgeBitmap;
    private static volatile boolean sInstalled;

    private static final List<File> sClipboardFiles = new ArrayList<File>();
    private static final List<String> sClipboardSourceKeys = new ArrayList<String>();
    private static volatile boolean sClipboardCut = false;

    private static final Map<View, Integer> ORIGINAL_WS_CHILD_VIS =
            Collections.synchronizedMap(new WeakHashMap<View, Integer>());
    private static volatile FrameLayout sActiveDesktopContainer;
    private static volatile ViewGroup sActiveWorkspaceContainer;
    private static final Map<Integer, ViewGroup> sWorkspaceByDisplay =
            Collections.synchronizedMap(new HashMap<Integer, ViewGroup>());
    private static final Map<Integer, FrameLayout> sDesktopByDisplay =
            Collections.synchronizedMap(new HashMap<Integer, FrameLayout>());
    private static volatile String sLastRedirectedKey;
    private static volatile long sLastRedirectedTime;
    private static volatile Object sLastHoneyDragInfo;
    private static volatile long sLastHoneyDragTime;
    private static volatile int sLastViewWidth;
    private static volatile int sLastViewHeight;
    private static volatile int sLastExternalViewWidth;
    private static volatile int sLastExternalViewHeight;

    public static void init(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (sInstalled) return;
        sInstalled = true;
        final ClassLoader cl = lpparam.classLoader;
        LauncherClassResolver.resolve(lpparam.appInfo);

        hookWorkspaceContainer(cl);
        hookInternalDexTransition(cl);
        hookAddToHomeRedirection(cl);
        hookHomeAndDragSupport(cl);

        LauncherDexTaskbarHook.setDexStateListener(new Runnable() {
            @Override
            public void run() {
                syncDesktopVisibilityOnMainThread(true);
            }
        });

        ModConfig.addChangeListener(new Runnable() {
            @Override
            public void run() {
                syncDesktopVisibilityOnMainThread(true);
            }
        });
    }

    private static int getViewDisplayId(View v) {
        if (v != null) {
            try {
                Display d = v.getDisplay();
                if (d != null) return d.getDisplayId();
            } catch (Throwable ignored) {}
            Context ctx = v.getContext();
            if (ctx != null) return LauncherDexTaskbarHook.getContextDisplayId(ctx);
        }
        return Display.DEFAULT_DISPLAY;
    }

    private static void hookWorkspaceContainer(final ClassLoader cl) {
        try {
            final Class<?> wsContainerClass = XposedHelpers.findClassIfExists(
                    "com.honeyspace.ui.honeypots.workspace.presentation.WorkspaceContainer", cl);
            if (wsContainerClass == null) return;

            XposedBridge.hookAllMethods(wsContainerClass, "onFinishInflate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        ViewGroup wsContainer = (ViewGroup) param.thisObject;
                        Context ctx = wsContainer.getContext();
                        if (ctx == null) return;
                        int displayId = getViewDisplayId(wsContainer);
                        sWorkspaceByDisplay.put(Integer.valueOf(displayId), wsContainer);
                        if (displayId == Display.DEFAULT_DISPLAY) {
                            sActiveWorkspaceContainer = wsContainer;
                        }
                        if (isDedicatedWorkspaceActive(ctx)) {
                            ensureDesktopOverlayAttached(wsContainer);
                        }
                        updateWorkspaceAndDesktopVisibility(wsContainer);
                    } catch (Throwable t) {
                        XposedBridge.log(ModConfig.TAG + ": WorkspaceContainer.onFinishInflate error: " + t);
                    }
                }
            });

            XposedBridge.hookAllMethods(wsContainerClass, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        ViewGroup wsContainer = (ViewGroup) param.thisObject;
                        Context ctx = wsContainer.getContext();
                        if (ctx == null) return;
                        int displayId = getViewDisplayId(wsContainer);
                        sWorkspaceByDisplay.put(Integer.valueOf(displayId), wsContainer);
                        if (displayId == Display.DEFAULT_DISPLAY) {
                            sActiveWorkspaceContainer = wsContainer;
                        }
                        if (isDedicatedWorkspaceActive(ctx)) {
                            ensureDesktopOverlayAttached(wsContainer);
                        }
                        updateWorkspaceAndDesktopVisibility(wsContainer);
                    } catch (Throwable ignored) {}
                }
            });

            XposedBridge.hookAllMethods(wsContainerClass, "onDetachedFromWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        ViewGroup wsContainer = (ViewGroup) param.thisObject;
                        synchronized (sWorkspaceByDisplay) {
                            Iterator<Map.Entry<Integer, ViewGroup>> it = sWorkspaceByDisplay.entrySet().iterator();
                            while (it.hasNext()) {
                                if (it.next().getValue() == wsContainer) {
                                    it.remove();
                                }
                            }
                        }
                        if (sActiveWorkspaceContainer == wsContainer) {
                            sActiveWorkspaceContainer = null;
                        }
                    } catch (Throwable ignored) {}
                }
            });

            XposedBridge.hookAllMethods(wsContainerClass, "onWindowFocusChanged", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        ViewGroup wsContainer = (ViewGroup) param.thisObject;
                        Context ctx = wsContainer.getContext();
                        if (ctx == null) return;
                        updateWorkspaceAndDesktopVisibility(wsContainer);
                    } catch (Throwable ignored) {}
                }
            });

            XposedBridge.hookAllMethods(wsContainerClass, "onInterceptTouchEvent", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        ViewGroup wsContainer = (ViewGroup) param.thisObject;
                        Context ctx = wsContainer.getContext();
                        if (isDedicatedWorkspaceActive(ctx)) {
                            param.setResult(Boolean.FALSE);
                        }
                    } catch (Throwable ignored) {}
                }
            });

            // Intercept stock WorkspaceContainer.onDrag so drops from App Drawer route to Dedicated Workspace
            // instead of the hidden stock WorkspaceFastRecyclerView behind it.
            XposedBridge.hookAllMethods(wsContainerClass, "onDrag", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length < 2 || !(param.args[1] instanceof DragEvent)) return;
                        ViewGroup wsContainer = (ViewGroup) param.thisObject;
                        Context ctx = wsContainer.getContext();
                        if (!isDedicatedWorkspaceActive(ctx)) return;
                        FrameLayout desk = getDesktopForContext(ctx);
                        if (desk instanceof ClassicDexDesktopView && desk.isShown()) {
                            DragEvent ev = (DragEvent) param.args[1];
                            boolean handled = ((ClassicDexDesktopView) desk).handleHostDragEvent(wsContainer, ev);
                            param.setResult(handled);
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": hookWorkspaceContainer error: " + t);
        }
    }

    /**
     * Captures HoneySpace DragInfo payloads (App Drawer / OverlayApps drags) and routes HomeView
     * secondary/right-clicks onto Dedicated Workspace when it is active and visible.
     */
    private static void hookHomeAndDragSupport(final ClassLoader cl) {
        try {
            Class<?> dragInfoClass = XposedHelpers.findClassIfExists("com.honeyspace.sdk.DragInfo", cl);
            if (dragInfoClass != null) {
                XposedBridge.hookAllConstructors(dragInfoClass, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        sLastHoneyDragInfo = param.thisObject;
                        sLastHoneyDragTime = SystemClock.uptimeMillis();
                    }
                });
            }
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": hook DragInfo error: " + t);
        }

        try {
            Class<?> homeViewClass = XposedHelpers.findClassIfExists(
                    "com.honeyspace.ui.honeypots.homescreen.presentation.HomeView", cl);
            if (homeViewClass != null) {
                XposedBridge.hookAllMethods(homeViewClass, "dispatchTouchEvent", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof MotionEvent)) return;
                            View homeView = (View) param.thisObject;
                            Context ctx = homeView.getContext();
                            if (!isDedicatedWorkspaceActive(ctx)) return;
                            FrameLayout desk = getDesktopForContext(ctx);
                            if (!(desk instanceof ClassicDexDesktopView) || !desk.isShown()) {
                                return;
                            }

                            MotionEvent ev = (MotionEvent) param.args[0];
                            ClassicDexDesktopView desktop = (ClassicDexDesktopView) desk;
                            float[] local = mapViewCoordinates(homeView, desktop, ev.getX(), ev.getY());
                            if (local != null) {
                                desktop.recordPointerLocation(local[0], local[1]);
                            }
                            if (ClassicDexDesktopView.isSecondaryButtonEvent(ev)
                                    || (desktop.isConsumingSecondaryClick() && (ev.getButtonState() & MotionEvent.BUTTON_SECONDARY) == 0
                                    && (ev.getActionMasked() == MotionEvent.ACTION_UP || ev.getActionMasked() == MotionEvent.ACTION_CANCEL))) {
                                if (ClassicDexDesktopView.isSecondaryButtonEvent(ev) && local != null) {
                                    desktop.markConsumingSecondaryClick(ev.getActionMasked() == MotionEvent.ACTION_DOWN);
                                    desktop.handleSecondaryMenuAt(local[0], local[1]);
                                } else {
                                    desktop.markConsumingSecondaryClick(false);
                                }
                                param.setResult(Boolean.TRUE);
                            }
                        } catch (Throwable ignored) {}
                    }
                });
            }
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": hook HomeView secondary click error: " + t);
        }

        // Prevent One UI Home's HomeView context-click listener (Customize/Widgets popup)
        // from firing over Dedicated Workspace, and show our empty desktop menu instead.
        try {
            LauncherClassResolver.ResolvedClasses resolved = LauncherClassResolver.getCached();
            String contextClickClassName = (resolved != null && resolved.homeContextClickClass != null)
                    ? resolved.homeContextClickClass : "E5.e";
            Class<?> homeContextClickClass = XposedHelpers.findClassIfExists(contextClickClassName, cl);
            if (homeContextClickClass == null && !"E5.e".equals(contextClickClassName)) {
                homeContextClickClass = XposedHelpers.findClassIfExists("E5.e", cl);
            }
            if (homeContextClickClass != null) {
                XposedBridge.hookAllMethods(homeContextClickClass, "onContextClick", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            View clickedView = (param.args != null && param.args.length > 0 && param.args[0] instanceof View)
                                    ? (View) param.args[0] : null;
                            Context ctx = clickedView != null ? clickedView.getContext() : resolveWorkspaceContext(null);
                            if (!isDedicatedWorkspaceActive(ctx)) return;
                            FrameLayout desk = getDesktopForContext(ctx);
                            if (desk instanceof ClassicDexDesktopView && desk.isShown()) {
                                ((ClassicDexDesktopView) desk).handleSecondaryMenuAtLastTouch();
                                param.setResult(Boolean.TRUE);
                            }
                        } catch (Throwable ignored) {}
                    }
                });
            }
        } catch (Throwable ignored) {}
    }

    private static float[] mapViewCoordinates(View from, View to, float x, float y) {
        if (from == null || to == null) return null;
        int[] fromLoc = new int[2];
        int[] toLoc = new int[2];
        from.getLocationInWindow(fromLoc);
        to.getLocationInWindow(toLoc);
        float lx = fromLoc[0] + x - toLoc[0];
        float ly = fromLoc[1] + y - toLoc[1];
        if (lx < 0f || ly < 0f || (to.getWidth() > 0 && lx > to.getWidth()) || (to.getHeight() > 0 && ly > to.getHeight())) {
            return null;
        }
        return new float[]{lx, ly};
    }

    private static void hookInternalDexTransition(final ClassLoader cl) {
        try {
            LauncherClassResolver.ResolvedClasses resolved = LauncherClassResolver.getCached();
            java.util.List<String> targets = new java.util.ArrayList<String>();
            if (resolved != null && !resolved.taskbarCoroutineClasses.isEmpty()) {
                targets.addAll(resolved.taskbarCoroutineClasses);
            } else {
                targets.add("O6.C");
            }
            for (String className : targets) {
                final Class<?> cls = XposedHelpers.findClassIfExists(className, cl);
                if (cls == null) continue;
                XposedBridge.hookAllMethods(
                        cls,
                        "invokeSuspend",
                        new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                syncDesktopVisibilityOnMainThread(false);
                            }
                        }
                );
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Redirects One UI Home "Add to Home" QuickOption actions and external pinned shortcut
     * requests (ShortcutManager.requestPinShortcut / AddItemActivity) directly into the
     * Dedicated Workspace when Dedicated Workspace mode is active.
     */
    private static void hookAddToHomeRedirection(final ClassLoader cl) {
        // 1. App Drawer / Finder QuickOption "Add to Home"
        try {
            final Class<?> addToHomeClass = XposedHelpers.findClassIfExists(
                    "com.honeyspace.ui.common.quickoption.AddToHome", cl);
            if (addToHomeClass != null) {
                XposedBridge.hookAllMethods(addToHomeClass, "onClick", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            View clicked = param.args != null && param.args.length > 0 && param.args[0] instanceof View
                                    ? (View) param.args[0] : null;
                            Context ctx = resolveWorkspaceContext(clicked != null ? clicked.getContext() : null);
                            if (!isDedicatedWorkspaceActive(ctx)) return;

                            Object anchorInfo = XposedHelpers.callMethod(param.thisObject, "getItemInfo");
                            Object baseItem = anchorInfo != null
                                    ? XposedHelpers.callMethod(anchorInfo, "getItemInfo") : null;
                            if (baseItem != null && redirectBaseItemToWorkspace(ctx, baseItem, true)) {
                                try {
                                    Object closeFn = XposedHelpers.callMethod(param.thisObject, "getClose");
                                    if (closeFn != null) XposedHelpers.callMethod(closeFn, "invoke");
                                } catch (Throwable ignored) {}
                                param.setResult(null);
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(ModConfig.TAG + ": AddToHome.onClick hook error: " + t);
                        }
                    }
                });
            }
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": hookAddToHomeRedirection(AddToHome) error: " + t);
        }

        // 2. External apps pinning shortcuts when Home is paused (AddItemActivity -> PendingAddItemOperator)
        try {
            final Class<?> pendingOpClass = XposedHelpers.findClassIfExists(
                    "com.honeyspace.ui.common.model.PendingAddItemOperator", cl);
            if (pendingOpClass != null) {
                XposedBridge.hookAllMethods(pendingOpClass, "addPendingShortcutToHome", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (param.args == null || param.args.length == 0 || param.args[0] == null) return;
                            Context ctx = resolveOperatorContext(param.thisObject);
                            if (!isDedicatedWorkspaceActive(ctx)) return;

                            if (redirectSharedEventData(ctx, param.args[0], true)) {
                                param.setResult(null);
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(ModConfig.TAG + ": PendingAddItemOperator hook error: " + t);
                        }
                    }
                });
            }
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": hookAddToHomeRedirection(PendingAddItemOperator) error: " + t);
        }

        // 3. Fallback: AddToHomeSharedEventData emitted directly when AddItemActivity runs while Home is resumed
        try {
            final Class<?> eventDataClass = XposedHelpers.findClassIfExists(
                    "com.honeyspace.sdk.source.entity.AddToHomeSharedEventData", cl);
            if (eventDataClass != null) {
                XposedBridge.hookAllConstructors(eventDataClass, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            Context ctx = resolveWorkspaceContext(null);
                            if (!isDedicatedWorkspaceActive(ctx)) return;
                            redirectSharedEventData(ctx, param.thisObject, true);
                        } catch (Throwable t) {
                            XposedBridge.log(ModConfig.TAG + ": AddToHomeSharedEventData hook error: " + t);
                        }
                    }
                });
            }
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": hookAddToHomeRedirection(EventData) error: " + t);
        }
    }

    private static Context resolveOperatorContext(Object operator) {
        if (operator != null) {
            try {
                Object c = XposedHelpers.getObjectField(operator, "context");
                if (c instanceof Context) return resolveWorkspaceContext((Context) c);
            } catch (Throwable ignored) {}
        }
        return resolveWorkspaceContext(null);
    }

    private static Context resolveWorkspaceContext(Context candidate) {
        if (candidate != null) {
            int dispId = LauncherDexTaskbarHook.getContextDisplayId(candidate);
            ViewGroup mapped = sWorkspaceByDisplay.get(Integer.valueOf(dispId));
            if (mapped != null && mapped.getContext() != null) {
                return mapped.getContext();
            }
            if (!LauncherDexTaskbarHook.isBuiltInDisplay(candidate)) {
                return candidate;
            }
        }
        ViewGroup ws = sActiveWorkspaceContainer;
        if (ws != null && ws.getContext() != null) {
            return ws.getContext();
        }
        if (candidate != null) return candidate;
        return AndroidAppHelper.currentApplication();
    }

    private static FrameLayout getDesktopForContext(Context ctx) {
        if (ctx != null) {
            int displayId = LauncherDexTaskbarHook.getContextDisplayId(ctx);
            FrameLayout mapped = sDesktopByDisplay.get(Integer.valueOf(displayId));
            if (mapped != null) return mapped;
            if (!LauncherDexTaskbarHook.isBuiltInDisplay(ctx)) {
                return null;
            }
        }
        return sActiveDesktopContainer;
    }

    private static boolean isDedicatedWorkspaceActive(Context ctx) {
        if (ctx == null || !ModConfig.isModuleEnabled(ctx)) return false;
        if (LauncherDexTaskbarHook.isBuiltInDisplay(ctx)) {
            return LauncherDexTaskbarHook.isInternalDexActive(ctx, null);
        }
        return ModConfig.getBoolean(ctx, ModConfig.KEY_EXTERNAL_DESKTOP_ENABLED, false);
    }

    private static final class DesktopGridMetrics {
        final int cols;
        final int rows;
        final int padLeft;
        final int padTop;
        final int padRight;
        final int padBottom;
        final int cellW;
        final int cellH;
        final int iconSizePx;

        DesktopGridMetrics(
                int cols,
                int rows,
                int padLeft,
                int padTop,
                int padRight,
                int padBottom,
                int cellW,
                int cellH,
                int iconSizePx) {
            this.cols = cols;
            this.rows = rows;
            this.padLeft = padLeft;
            this.padTop = padTop;
            this.padRight = padRight;
            this.padBottom = padBottom;
            this.cellW = cellW;
            this.cellH = cellH;
            this.iconSizePx = iconSizePx;
        }
    }

    private static int computePeerDesktopNaturalCols(Context ctx, boolean peerIsBuiltIn) {
        try {
            DisplayManager dmgr = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            if (dmgr == null) return -1;
            Display target = null;
            if (peerIsBuiltIn) {
                target = dmgr.getDisplay(Display.DEFAULT_DISPLAY);
            } else {
                Display[] displays = dmgr.getDisplays();
                if (displays != null) {
                    for (Display d : displays) {
                        if (d != null && d.getDisplayId() != Display.DEFAULT_DISPLAY) {
                            target = d;
                            break;
                        }
                    }
                }
            }
            if (target == null) return -1;
            DisplayMetrics peerDm = new DisplayMetrics();
            target.getRealMetrics(peerDm);
            int cachedW = peerIsBuiltIn ? sLastViewWidth : sLastExternalViewWidth;
            int peerW = cachedW > 0 ? cachedW : peerDm.widthPixels;
            if (peerW <= 0) return -1;
            String peerScaleKey = peerIsBuiltIn
                    ? ModConfig.KEY_DESKTOP_ICON_SCALE
                    : ModConfig.KEY_EXTERNAL_DESKTOP_ICON_SCALE;
            int peerScale = Math.max(65, Math.min(150, ModConfig.getInt(ctx, peerScaleKey, 100)));
            return ModConfig.computeDesktopNaturalCols(peerW, peerDm.density, peerScale);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static DesktopGridMetrics computeDesktopGridMetrics(Context ctx, int widthHint, int heightHint) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        boolean builtIn = LauncherDexTaskbarHook.isBuiltInDisplay(ctx);
        int cachedW = builtIn ? sLastViewWidth : sLastExternalViewWidth;
        int cachedH = builtIn ? sLastViewHeight : sLastExternalViewHeight;
        int totalW = widthHint > 0 ? widthHint : (cachedW > 0 ? cachedW : dm.widthPixels);
        int totalH = heightHint > 0 ? heightHint : (cachedH > 0 ? cachedH : dm.heightPixels);
        int padLeft = dpToPx(ctx, 14);
        int padTop = dpToPx(ctx, 14);
        int padRight = dpToPx(ctx, 14);
        int taskbarPx = LauncherDexTaskbarHook.getScaledTaskbarHeightPx(ctx);
        int padBottom = taskbarPx > 0 ? taskbarPx + dpToPx(ctx, 10) : dpToPx(ctx, 68);

        int availW = Math.max(dpToPx(ctx, 200), totalW - padLeft - padRight);
        int availH = Math.max(dpToPx(ctx, 180), totalH - padTop - padBottom);
        String scaleKey = builtIn ? ModConfig.KEY_DESKTOP_ICON_SCALE : ModConfig.KEY_EXTERNAL_DESKTOP_ICON_SCALE;
        int iconScale = Math.max(50, Math.min(150, ModConfig.getInt(ctx, scaleKey, 100)));

        int cols = ModConfig.computeDesktopNaturalCols(totalW, dm.density, iconScale);
        if (ModConfig.isSharedFileBasedDesktopFolder(ctx)) {
            int peerCols = computePeerDesktopNaturalCols(ctx, !builtIn);
            if (peerCols > cols) {
                cols = peerCols;
            }
        }
        int cellSize = Math.max(dpToPx(ctx, 32), availW / cols);
        int rows = Math.max(2, availH / Math.max(1, cellSize));
        int cellW = cellSize;
        int cellH = cellSize;
        int iconSizePx = Math.max(dpToPx(ctx, 16), Math.round(cellSize * 0.52f));
        return new DesktopGridMetrics(cols, rows, padLeft, padTop, padRight, padBottom, cellW, cellH, iconSizePx);
    }

    private static boolean redirectSharedEventData(Context ctx, Object eventData, boolean showToast) {
        if (eventData == null) return false;
        Object itemsObj;
        try {
            itemsObj = XposedHelpers.callMethod(eventData, "getItems");
        } catch (Throwable t) {
            return false;
        }
        if (!(itemsObj instanceof List<?>)) return false;

        List<?> wrappers = (List<?>) itemsObj;
        boolean anyHandled = false;
        for (Object wrapper : wrappers) {
            if (wrapper == null) continue;
            Object baseItem = wrapper;
            try {
                Object inner = XposedHelpers.callMethod(wrapper, "getItem");
                if (inner != null) baseItem = inner;
            } catch (Throwable ignored) {}
            if (redirectBaseItemToWorkspace(ctx, baseItem, showToast)) {
                anyHandled = true;
            }
        }
        return anyHandled;
    }

    private static boolean redirectBaseItemToWorkspace(Context ctx, Object baseItem, boolean showToast) {
        return addOrUpdateBaseItem(ctx, baseItem, null, null, showToast, true) != null;
    }

    /**
     * Converts a HoneySpace BaseItem (AppItem or ShortcutItem) into a Dedicated Workspace entry,
     * optionally placing it at a specific free-grid slot or compact position.
     *
     * @return the desktop storageKey if handled, or {@code null} if unsupported.
     */
    private static String addOrUpdateBaseItem(
            Context ctx,
            Object baseItem,
            Integer targetCol,
            Integer targetRow,
            boolean showToast,
            boolean dedupeRecent) {
        if (ctx == null || baseItem == null) return null;
        String clsName = baseItem.getClass().getName();

        // AppItem -> launchable ComponentName
        if (clsName.endsWith(".AppItem")) {
            try {
                Object compKey = XposedHelpers.callMethod(baseItem, "getComponent");
                ComponentName cn = compKey != null
                        ? (ComponentName) XposedHelpers.callMethod(compKey, "getComponentName") : null;
                if (cn != null) {
                    String flat = cn.flattenToString();
                    if (dedupeRecent && isRecentlyRedirected(flat)) return flat;
                    String label = resolveLiveDataText(baseItem, "getLabel");
                    if (TextUtils.isEmpty(label)) {
                        try {
                            PackageManager pm = ctx.getPackageManager();
                            label = pm.getActivityInfo(cn, 0).loadLabel(pm).toString();
                        } catch (Throwable ignored) {
                            label = cn.getClassName();
                        }
                    }
                    boolean[] addedOut = new boolean[1];
                    String resolvedKey = addShortcutToDesktopWithKey(ctx, flat, label, null, addedOut);
                    boolean added = addedOut[0];
                    String effectiveKey = resolvedKey != null ? resolvedKey : flat;
                    if (targetCol != null && targetRow != null) {
                        assignOrSwapSlot(ctx, effectiveKey, targetCol, targetRow);
                    }
                    syncDesktopVisibilityOnMainThread();
                    if (showToast) {
                        showToastOnMain(ctx, added
                                ? "Added \"" + label + "\" to workspace"
                                : (targetCol != null ? "Moved \"" + label + "\"" : "\"" + label + "\" is already on workspace"));
                    }
                    return effectiveKey;
                }
            } catch (Throwable t) {
                XposedBridge.log(ModConfig.TAG + ": addOrUpdate AppItem error: " + t);
            }
            return null;
        }

        // ShortcutItem -> custom pinned shortcut / web bookmark / deep shortcut
        if (clsName.endsWith(".ShortcutItem") || hasMethod(baseItem, "getIntent")) {
            try {
                Intent intent = null;
                try {
                    Object intentObj = XposedHelpers.callMethod(baseItem, "getIntent");
                    if (intentObj instanceof Intent) intent = (Intent) intentObj;
                } catch (Throwable ignored) {}
                if (intent == null) {
                    try {
                        Object rawUri = XposedHelpers.callMethod(baseItem, "get_intent");
                        if (rawUri instanceof String && !((String) rawUri).isEmpty()) {
                            intent = Intent.parseUri((String) rawUri, Intent.URI_INTENT_SCHEME);
                        }
                    } catch (Throwable ignored) {}
                }
                if (intent == null) return null;

                String label = resolveLiveDataText(baseItem, "getLabel");
                if (TextUtils.isEmpty(label)) {
                    label = intent.getPackage() != null ? intent.getPackage() : "Shortcut";
                }

                Drawable icon = null;
                try {
                    Object iconLive = XposedHelpers.callMethod(baseItem, "getIcon");
                    if (iconLive != null) {
                        Object val = XposedHelpers.callMethod(iconLive, "getValue");
                        if (val instanceof Drawable) icon = (Drawable) val;
                    }
                } catch (Throwable ignored) {}
                if (icon == null) {
                    try {
                        Object bmp = XposedHelpers.callMethod(baseItem, "getIconBySoftwareConfig");
                        if (bmp instanceof Bitmap) {
                            icon = new BitmapDrawable(ctx.getResources(), (Bitmap) bmp);
                        }
                    } catch (Throwable ignored) {}
                }

                String pkg = intent.getPackage();
                if (TextUtils.isEmpty(pkg) && intent.getComponent() != null) {
                    pkg = intent.getComponent().getPackageName();
                }

                String key = buildCustomShortcutStorageKey(label, intent);
                if (dedupeRecent && isRecentlyRedirected(key)) return key;

                String effectiveKey = saveAndAddCustomShortcutWithKey(ctx, key, label, intent, icon, pkg);
                boolean added = effectiveKey != null;
                if (effectiveKey == null) effectiveKey = key;
                if (targetCol != null && targetRow != null) {
                    assignOrSwapSlot(ctx, effectiveKey, targetCol, targetRow);
                }
                syncDesktopVisibilityOnMainThread();
                if (showToast) {
                    showToastOnMain(ctx, added
                            ? "Added \"" + label + "\" to workspace"
                            : "Updated \"" + label + "\" on workspace");
                }
                return effectiveKey;
            } catch (Throwable t) {
                XposedBridge.log(ModConfig.TAG + ": addOrUpdate ShortcutItem error: " + t);
            }
        }
        return null;
    }

    private static boolean hasMethod(Object obj, String name) {
        try {
            obj.getClass().getMethod(name);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String resolveLiveDataText(Object target, String getter) {
        try {
            Object live = XposedHelpers.callMethod(target, getter);
            if (live != null) {
                Object val = XposedHelpers.callMethod(live, "getValue");
                if (val != null) return val.toString();
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static boolean isRecentlyRedirected(String key) {
        long now = SystemClock.uptimeMillis();
        if (key != null && key.equals(sLastRedirectedKey) && (now - sLastRedirectedTime) < 2000L) {
            return true;
        }
        sLastRedirectedKey = key;
        sLastRedirectedTime = now;
        return false;
    }

    private static void showToastOnMain(final Context ctx, final String msg) {
        if (ctx == null || TextUtils.isEmpty(msg)) return;
        sMainHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Toast.makeText(ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx,
                            msg, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {}
            }
        });
    }

    private static void syncDesktopVisibilityOnMainThread() {
        syncDesktopVisibilityOnMainThread(true);
    }

    private static void syncDesktopVisibilityOnMainThread(final boolean forceRebuild) {
        List<ViewGroup> containers = new ArrayList<>();
        synchronized (sWorkspaceByDisplay) {
            containers.addAll(sWorkspaceByDisplay.values());
        }
        if (containers.isEmpty() && sActiveWorkspaceContainer != null) {
            containers.add(sActiveWorkspaceContainer);
        }
        final Set<ClassicDexDesktopView> rebuilt = new HashSet<ClassicDexDesktopView>();
        for (int i = 0; i < containers.size(); i++) {
            final ViewGroup wsContainer = containers.get(i);
            if (wsContainer == null) continue;
            wsContainer.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        Context ctx = wsContainer.getContext();
                        if (ctx != null && isDedicatedWorkspaceActive(ctx)) {
                            ensureDesktopOverlayAttached(wsContainer);
                        }
                        boolean changed = updateWorkspaceAndDesktopVisibility(wsContainer);
                        View existing = wsContainer.findViewWithTag(TAG_DEX_DESKTOP_VIEW);
                        if (existing instanceof ClassicDexDesktopView
                                && existing.getVisibility() == View.VISIBLE
                                && (forceRebuild || changed)) {
                            ClassicDexDesktopView dv = (ClassicDexDesktopView) existing;
                            rebuilt.add(dv);
                            dv.rebuildGridAsync();
                        }
                    } catch (Throwable ignored) {}
                }
            });
        }
        if (!forceRebuild) return;
        List<FrameLayout> desktopViews = new ArrayList<>();
        synchronized (sDesktopByDisplay) {
            desktopViews.addAll(sDesktopByDisplay.values());
        }
        for (int i = 0; i < desktopViews.size(); i++) {
            final FrameLayout fl = desktopViews.get(i);
            if (!(fl instanceof ClassicDexDesktopView)) continue;
            fl.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        ClassicDexDesktopView dv = (ClassicDexDesktopView) fl;
                        if (dv.isAttachedToWindow() && dv.getVisibility() == View.VISIBLE && !rebuilt.contains(dv)) {
                            dv.rebuildGridAsync();
                        }
                    } catch (Throwable ignored) {}
                }
            });
        }
    }

    private static void ensureDesktopOverlayAttached(ViewGroup wsContainer) {
        if (wsContainer == null) return;
        Context ctx = wsContainer.getContext();
        int displayId = getViewDisplayId(wsContainer);
        View existing = wsContainer.findViewWithTag(TAG_DEX_DESKTOP_VIEW);
        if (existing instanceof ClassicDexDesktopView) {
            sDesktopByDisplay.put(Integer.valueOf(displayId), (FrameLayout) existing);
            if (displayId == Display.DEFAULT_DISPLAY) {
                sActiveDesktopContainer = (FrameLayout) existing;
            }
            return;
        }
        ClassicDexDesktopView desktopView = new ClassicDexDesktopView(ctx);
        desktopView.setTag(TAG_DEX_DESKTOP_VIEW);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        );
        wsContainer.addView(desktopView, lp);
        sDesktopByDisplay.put(Integer.valueOf(displayId), desktopView);
        if (displayId == Display.DEFAULT_DISPLAY) {
            sActiveDesktopContainer = desktopView;
        }
    }

    private static boolean updateWorkspaceAndDesktopVisibility(ViewGroup wsContainer) {
        if (wsContainer == null) return false;
        Context ctx = wsContainer.getContext();
        boolean showCustomDesktop = isDedicatedWorkspaceActive(ctx);
        boolean changed = false;

        for (int i = 0; i < wsContainer.getChildCount(); i++) {
            View child = wsContainer.getChildAt(i);
            if (TAG_DEX_DESKTOP_VIEW.equals(child.getTag())) {
                if (showCustomDesktop) {
                    if (child.getVisibility() != View.VISIBLE) {
                        child.setVisibility(View.VISIBLE);
                        changed = true;
                        if (child instanceof ClassicDexDesktopView) {
                            ((ClassicDexDesktopView) child).rebuildGridAsync();
                        }
                    }
                    child.bringToFront();
                } else {
                    if (child.getVisibility() != View.GONE) {
                        child.setVisibility(View.GONE);
                        changed = true;
                    }
                }
            } else {
                // Hide original launcher home workspace shortcuts & page indicator when DeX desktop is active,
                // preserving each child's original visibility so hidden views are not forced visible on exit.
                if (showCustomDesktop) {
                    synchronized (ORIGINAL_WS_CHILD_VIS) {
                        if (!ORIGINAL_WS_CHILD_VIS.containsKey(child)) {
                            ORIGINAL_WS_CHILD_VIS.put(child, Integer.valueOf(child.getVisibility()));
                        }
                    }
                    if (child.getVisibility() != View.INVISIBLE) {
                        child.setVisibility(View.INVISIBLE);
                    }
                } else {
                    Integer orig;
                    synchronized (ORIGINAL_WS_CHILD_VIS) {
                        orig = ORIGINAL_WS_CHILD_VIS.remove(child);
                    }
                    if (orig != null && child.getVisibility() != orig.intValue()) {
                        child.setVisibility(orig.intValue());
                    }
                }
            }
        }
        return changed;
    }

    /**
     * Dedicated Workspace Grid View that replaces One UI Home's normal workspace shortcuts
     * when enabled. Supports reliable right-click anywhere, direct mouse/touch drag-and-drop,
     * optional free grid placement, App Drawer drop targets, keyboard navigation, and hover states.
     */
    private static final class ClassicDexDesktopView extends FrameLayout {
        private final ScrollView mScrollView;
        private final GridLayout mGridLayout;
        private final MarqueeOverlayView mMarqueeOverlay;
        private final View mPopupAnchor;
        private final List<View> mCellViews = new ArrayList<>();
        private final Map<View, int[]> mSlotMap = new HashMap<>();
        private final LinkedHashSet<String> mSelectedKeys = new LinkedHashSet<>();
        private final LinkedHashSet<String> mPreMarqueeSelection = new LinkedHashSet<>();
        private String mSelectionAnchorKey = null;
        private View mHighlightedDropCell;
        private BroadcastReceiver mCommandReceiver;
        private FileObserver mDesktopFileObserver;
        private String mObservedDesktopPath = null;
        private final Handler mUiHandler = new Handler(Looper.getMainLooper());
        private final Runnable mDebouncedFileRefresh = new Runnable() {
            @Override
            public void run() {
                if (!isAttachedToWindow()) return;
                if (mInlineRenameEditor != null) {
                    mUiHandler.removeCallbacks(this);
                    mUiHandler.postDelayed(this, 300L);
                    return;
                }
                rebuildGridAsync();
            }
        };
        private long mLastClickTime = 0L;
        private String mLastClickedKey = null;
        private float mLastTouchX = 200f;
        private float mLastTouchY = 200f;
        private boolean mConsumingSecondaryClick = false;
        private long mLastSecondaryMenuTime = 0L;
        private int mCurrentCols = 12;
        private int mCurrentRows = 7;
        private int mCurrentCellW = 0;
        private int mCurrentCellH = 0;
        private int mLoadGeneration = 0;
        private int mRenderedCols = -1;
        private int mRenderedRows = -1;
        private int mRenderedCellW = -1;
        private int mRenderedCellH = -1;
        private int mRenderedIconSizePx = -1;
        private boolean mRenderedFreePlacement = true;
        private String[] mRenderedSlotSigs;
        private int mPendingAddCol = -1;
        private int mPendingAddRow = -1;
        private boolean mCtrlDown = false;
        private boolean mShiftDown = false;
        private boolean mLastPointerCtrl = false;
        private boolean mLastPointerShift = false;
        private boolean mMarqueeCandidate = false;
        private boolean mMarqueeActive = false;
        private int mMarqueeToolType = MotionEvent.TOOL_TYPE_UNKNOWN;
        private float mMarqueeDownX = 0f;
        private float mMarqueeDownY = 0f;
        private final RectF mMarqueeBoxRect = new RectF();
        private final RectF mMarqueeCellRect = new RectF();
        private EditText mInlineRenameEditor = null;
        private DesktopShortcutItem mInlineRenameItem = null;
        private TextView mInlineRenameTargetLabel = null;
        private String mInlineRenameInitialName = null;
        private boolean mFinishingInlineRename = false;
        private int mSavedDescendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS;

        private static final class DragSession {
            final DesktopShortcutItem item;
            final View sourceCell;
            final int sourceDisplayId;
            final String sourceFolderPath;
            final List<String> draggedKeys;
            final List<DesktopShortcutItem> draggedItems;
            final Map<String, int[]> startSlots;
            final float startGridX;
            final float startGridY;
            final boolean openMenuIfStationary;
            final boolean externalFileDrag;
            final long dragStartEpochSec;
            float maxDistSq = 0f;
            boolean handledDrop = false;
            boolean dragEndedHandled = false;

            DragSession(
                    DesktopShortcutItem item,
                    View sourceCell,
                    int sourceDisplayId,
                    String sourceFolderPath,
                    List<String> draggedKeys,
                    List<DesktopShortcutItem> draggedItems,
                    Map<String, int[]> startSlots,
                    float startGridX,
                    float startGridY,
                    boolean openMenuIfStationary,
                    boolean externalFileDrag) {
                this.item = item;
                this.sourceCell = sourceCell;
                this.sourceDisplayId = sourceDisplayId;
                this.sourceFolderPath = sourceFolderPath != null ? sourceFolderPath : "";
                this.draggedKeys = draggedKeys;
                this.draggedItems = draggedItems;
                this.startSlots = startSlots;
                this.startGridX = startGridX;
                this.startGridY = startGridY;
                this.openMenuIfStationary = openMenuIfStationary;
                this.externalFileDrag = externalFileDrag;
                this.dragStartEpochSec = Math.max(0L, (System.currentTimeMillis() / 1000L) - 2L);
            }

            void recordGridPoint(float gx, float gy) {
                float dx = gx - startGridX;
                float dy = gy - startGridY;
                float d2 = dx * dx + dy * dy;
                if (d2 > maxDistSq) {
                    maxDistSq = d2;
                }
            }
        }

        private static final class MultiDragShadowBuilder extends View.DragShadowBuilder {
            private final int mCount;
            private final float mDensity;

            MultiDragShadowBuilder(View view, int count) {
                super(view);
                mCount = count;
                mDensity = view.getResources().getDisplayMetrics().density;
            }

            @Override
            public void onProvideShadowMetrics(Point outShadowSize, Point outShadowTouchPoint) {
                super.onProvideShadowMetrics(outShadowSize, outShadowTouchPoint);
            }

            @Override
            public void onDrawShadow(Canvas canvas) {
                super.onDrawShadow(canvas);
                if (mCount <= 1 || canvas == null) return;
                String badgeText = String.valueOf(mCount);
                Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                textPaint.setColor(Color.WHITE);
                textPaint.setTextSize(12f * mDensity);
                textPaint.setFakeBoldText(true);
                textPaint.setTextAlign(Paint.Align.CENTER);

                float radius = Math.max(11f * mDensity, (textPaint.measureText(badgeText) * 0.5f) + 6f * mDensity);
                float cx = getView().getWidth() - radius - 2f * mDensity;
                float cy = radius + 2f * mDensity;

                Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                bgPaint.setColor(Color.rgb(37, 99, 235));
                canvas.drawCircle(cx, cy, radius, bgPaint);

                Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                borderPaint.setStyle(Paint.Style.STROKE);
                borderPaint.setStrokeWidth(1.5f * mDensity);
                borderPaint.setColor(Color.WHITE);
                canvas.drawCircle(cx, cy, radius - 0.75f * mDensity, borderPaint);

                Paint.FontMetrics fm = textPaint.getFontMetrics();
                float textY = cy - (fm.ascent + fm.descent) * 0.5f;
                canvas.drawText(badgeText, cx, textY, textPaint);
            }
        }

        private static final class MarqueeOverlayView extends View {
            private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint mStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF mRect = new RectF();
            private boolean mVisible = false;

            MarqueeOverlayView(Context context) {
                super(context);
                float d = context.getResources().getDisplayMetrics().density;
                mFillPaint.setStyle(Paint.Style.FILL);
                mFillPaint.setColor(Color.argb(66, 59, 130, 246));
                mStrokePaint.setStyle(Paint.Style.STROKE);
                mStrokePaint.setStrokeWidth(Math.max(1.5f, 1.5f * d));
                mStrokePaint.setColor(Color.argb(215, 96, 165, 250));
            }

            void setMarqueeRect(RectF r) {
                mRect.set(r);
                mVisible = true;
                invalidate();
            }

            void clear() {
                if (mVisible) {
                    mVisible = false;
                    invalidate();
                }
            }

            @Override
            protected void onDraw(Canvas canvas) {
                if (mVisible && mRect.width() > 1f && mRect.height() > 1f) {
                    canvas.drawRect(mRect, mFillPaint);
                    canvas.drawRect(mRect, mStrokePaint);
                }
            }
        }

        ClassicDexDesktopView(final Context context) {
            super(context);
            setClipToPadding(false);
            setClickable(true);
            setLongClickable(true);
            setFocusable(true);
            setFocusableInTouchMode(true);
            setDefaultFocusHighlightEnabled(false);
            setContextClickable(true);

            mScrollView = new ScrollView(context);
            mScrollView.setFillViewport(true);
            mScrollView.setVerticalScrollBarEnabled(false);
            mScrollView.setClickable(true);
            mScrollView.setLongClickable(true);
            mScrollView.setDefaultFocusHighlightEnabled(false);
            mScrollView.setContextClickable(true);
            mScrollView.setOnScrollChangeListener(new OnScrollChangeListener() {
                @Override
                public void onScrollChange(View v, int scrollX, int scrollY, int oldScrollX, int oldScrollY) {
                    if (mInlineRenameEditor != null && !mFinishingInlineRename && scrollY != oldScrollY) {
                        finishInlineRename(true);
                    }
                }
            });

            mGridLayout = new GridLayout(context);
            mGridLayout.setOrientation(GridLayout.VERTICAL);
            mGridLayout.setClickable(true);
            mGridLayout.setLongClickable(true);
            mGridLayout.setDefaultFocusHighlightEnabled(false);
            mGridLayout.setContextClickable(true);
            mScrollView.addView(mGridLayout, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));
            addView(mScrollView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));

            mMarqueeOverlay = new MarqueeOverlayView(context);
            mMarqueeOverlay.setClickable(false);
            mMarqueeOverlay.setFocusable(false);
            addView(mMarqueeOverlay, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));

            // Invisible (alpha=0) yet View.VISIBLE anchor on top so PopupMenu always has valid layout bounds
            mPopupAnchor = new View(context);
            mPopupAnchor.setAlpha(0f);
            mPopupAnchor.setClickable(false);
            mPopupAnchor.setFocusable(false);
            int anchorPx = Math.max(2, dpToPx(context, 2));
            FrameLayout.LayoutParams anchorLp = new FrameLayout.LayoutParams(anchorPx, anchorPx);
            anchorLp.gravity = Gravity.TOP | Gravity.START;
            mPopupAnchor.setVisibility(View.VISIBLE);
            addView(mPopupAnchor, anchorLp);

            OnClickListener clearClick = new OnClickListener() {
                @Override
                public void onClick(View v) {
                    clearSelection();
                    requestFocus();
                }
            };
            OnLongClickListener emptyLongClick = new OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    showEmptyDesktopMenu(mLastTouchX, mLastTouchY);
                    return true;
                }
            };

            setOnClickListener(clearClick);
            setOnLongClickListener(emptyLongClick);
            mScrollView.setOnClickListener(clearClick);
            mScrollView.setOnLongClickListener(emptyLongClick);
            mGridLayout.setOnClickListener(clearClick);
            mGridLayout.setOnLongClickListener(emptyLongClick);

            OnContextClickListener emptyContextClick = new OnContextClickListener() {
                @Override
                public boolean onContextClick(View v) {
                    handleSecondaryMenuAt(mLastTouchX, mLastTouchY);
                    return true;
                }
            };
            setOnContextClickListener(emptyContextClick);
            mScrollView.setOnContextClickListener(emptyContextClick);
            mGridLayout.setOnContextClickListener(emptyContextClick);

            OnGenericMotionListener secondaryGenericListener = new OnGenericMotionListener() {
                @Override
                public boolean onGenericMotion(View v, MotionEvent event) {
                    if (event == null) return false;
                    float[] desk = mapViewCoordinates(v, ClassicDexDesktopView.this, event.getX(), event.getY());
                    if (desk != null) {
                        mLastTouchX = desk[0];
                        mLastTouchY = desk[1];
                    }
                    int action = event.getActionMasked();
                    if ((action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_DOWN)
                            && isSecondaryButtonEvent(event)) {
                        handleSecondaryMenuAt(mLastTouchX, mLastTouchY);
                        return true;
                    }
                    if (action == MotionEvent.ACTION_BUTTON_RELEASE
                            && event.getActionButton() == MotionEvent.BUTTON_SECONDARY) {
                        return true;
                    }
                    return false;
                }
            };
            mScrollView.setOnGenericMotionListener(secondaryGenericListener);
            mGridLayout.setOnGenericMotionListener(secondaryGenericListener);

            // Accept both internal drags and App Drawer / OverlayApps drags on empty grid areas
            mGridLayout.setOnDragListener(new OnDragListener() {
                @Override
                public boolean onDrag(View v, DragEvent event) {
                    if (!isSupportedDragEvent(event)) return false;
                    int action = event.getAction();
                    if (action == DragEvent.ACTION_DRAG_STARTED) {
                        return true;
                    } else if (action == DragEvent.ACTION_DRAG_LOCATION) {
                        updateDragSessionLocation(event.getLocalState(), event.getX(), event.getY());
                        if (isFreePlacementDesktop(context)) {
                            int[] slot = gridCoordsToSlot(event.getX(), event.getY());
                            View slotView = findViewAtSlot(slot[0], slot[1]);
                            if (slotView != null && slotView.getTag() == null) {
                                setDropHighlight(slotView);
                            } else {
                                clearDropHighlight();
                            }
                        }
                        return true;
                    } else if (action == DragEvent.ACTION_DRAG_EXITED) {
                        clearDropHighlight();
                        return true;
                    } else if (action == DragEvent.ACTION_DROP) {
                        clearDropHighlight();
                        return handleDropOnGrid(event.getX(), event.getY(), null, event);
                    } else if (action == DragEvent.ACTION_DRAG_ENDED) {
                        clearDropHighlight();
                        finishDragSession(event);
                        return true;
                    }
                    return true;
                }
            });

            rebuildGridAsync();
        }

        void recordPointerLocation(float localX, float localY) {
            mLastTouchX = localX;
            mLastTouchY = localY;
        }

        boolean isConsumingSecondaryClick() {
            return mConsumingSecondaryClick;
        }

        void markConsumingSecondaryClick(boolean consuming) {
            mConsumingSecondaryClick = consuming;
        }

        void handleSecondaryMenuAtLastTouch() {
            handleSecondaryMenuAt(mLastTouchX, mLastTouchY);
        }

        boolean handleHostDragEvent(View host, DragEvent event) {
            if (event == null || !isSupportedDragEvent(event)) return false;
            int action = event.getAction();
            if (action == DragEvent.ACTION_DRAG_STARTED) {
                return true;
            }
            if (action == DragEvent.ACTION_DRAG_LOCATION) {
                float[] gridPos = mapHostEventToGrid(host, event.getX(), event.getY());
                updateDragSessionLocation(event.getLocalState(), gridPos[0], gridPos[1]);
                return true;
            }
            if (action == DragEvent.ACTION_DROP) {
                clearDropHighlight();
                float[] gridPos = mapHostEventToGrid(host, event.getX(), event.getY());
                return handleDropOnGrid(gridPos[0], gridPos[1], null, event);
            }
            if (action == DragEvent.ACTION_DRAG_ENDED) {
                clearDropHighlight();
                finishDragSession(event);
                return true;
            }
            return true;
        }

        private float[] mapHostEventToGrid(View host, float hostX, float hostY) {
            int[] hostLoc = new int[2];
            int[] gridLoc = new int[2];
            host.getLocationInWindow(hostLoc);
            mGridLayout.getLocationInWindow(gridLoc);
            return new float[]{hostLoc[0] + hostX - gridLoc[0], hostLoc[1] + hostY - gridLoc[1]};
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            registerDesktopCommandReceiver(getContext());
            syncFileObserver(getContext());
        }

        @Override
        protected void onDetachedFromWindow() {
            finishInlineRename(false);
            unregisterDesktopCommandReceiver(getContext());
            stopFileObserver();
            mUiHandler.removeCallbacks(mDebouncedFileRefresh);
            synchronized (sDesktopByDisplay) {
                Iterator<Map.Entry<Integer, FrameLayout>> it = sDesktopByDisplay.entrySet().iterator();
                while (it.hasNext()) {
                    if (it.next().getValue() == this) {
                        it.remove();
                    }
                }
            }
            if (sActiveDesktopContainer == this) {
                sActiveDesktopContainer = null;
            }
            super.onDetachedFromWindow();
        }

        @Override
        public void onWindowFocusChanged(boolean hasWindowFocus) {
            super.onWindowFocusChanged(hasWindowFocus);
            if (!hasWindowFocus) {
                mCtrlDown = false;
                mShiftDown = false;
                mLastPointerCtrl = false;
                mLastPointerShift = false;
            }
        }

        private void syncFileObserver(Context context) {
            if (context == null || !isAttachedToWindow() || !isFileBasedDesktop(context)) {
                stopFileObserver();
                return;
            }
            File dir = getDesktopDirectory(context);
            if (dir == null) {
                stopFileObserver();
                return;
            }
            String path = dir.getAbsolutePath();
            if (mDesktopFileObserver != null && path.equals(mObservedDesktopPath)) {
                return;
            }
            stopFileObserver();
            mObservedDesktopPath = path;
            final int mask = FileObserver.CREATE | FileObserver.DELETE
                    | FileObserver.MOVED_FROM | FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE
                    | FileObserver.DELETE_SELF | FileObserver.MOVE_SELF;
            try {
                mDesktopFileObserver = new FileObserver(dir, mask) {
                    @Override
                    public void onEvent(int event, String filePath) {
                        int ev = event & FileObserver.ALL_EVENTS;
                        if ((ev & (FileObserver.DELETE_SELF | FileObserver.MOVE_SELF)) != 0) {
                            mUiHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    stopFileObserver();
                                    if (isAttachedToWindow()) {
                                        rebuildGridAsync();
                                    }
                                }
                            });
                            return;
                        }
                        if (filePath != null && filePath.startsWith(".")) return;
                        mUiHandler.removeCallbacks(mDebouncedFileRefresh);
                        mUiHandler.postDelayed(mDebouncedFileRefresh, 250L);
                    }
                };
                mDesktopFileObserver.startWatching();
            } catch (Throwable ignored) {
                mDesktopFileObserver = null;
                mObservedDesktopPath = null;
            }
        }

        private void stopFileObserver() {
            if (mDesktopFileObserver != null) {
                try {
                    mDesktopFileObserver.stopWatching();
                } catch (Throwable ignored) {}
                mDesktopFileObserver = null;
            }
            mObservedDesktopPath = null;
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0 && h > 0 && (w != oldw || h != oldh)) {
                if (LauncherDexTaskbarHook.isBuiltInDisplay(getContext())) {
                    sLastViewWidth = w;
                    sLastViewHeight = h;
                } else {
                    sLastExternalViewWidth = w;
                    sLastExternalViewHeight = h;
                }
                rebuildGridAsync();
            }
        }

        private static boolean isSecondaryButtonEvent(MotionEvent ev) {
            if (ev == null) return false;
            if ((ev.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) return true;
            if (ev.getActionMasked() == MotionEvent.ACTION_BUTTON_PRESS) {
                return ev.getActionButton() == MotionEvent.BUTTON_SECONDARY;
            }
            return false;
        }

        private boolean isCtrlHeld(MotionEvent ev) {
            return mCtrlDown || (ev != null && (ev.getMetaState() & KeyEvent.META_CTRL_ON) != 0);
        }

        private boolean isShiftHeld(MotionEvent ev) {
            return mShiftDown || (ev != null && (ev.getMetaState() & KeyEvent.META_SHIFT_ON) != 0);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            if (ev != null && mInlineRenameEditor != null && mInlineRenameEditor.getParent() == this) {
                Rect editorRect = new Rect();
                mInlineRenameEditor.getHitRect(editorRect);
                if (editorRect.contains((int) ev.getX(), (int) ev.getY())) {
                    mLastTouchX = ev.getX();
                    mLastTouchY = ev.getY();
                    return super.dispatchTouchEvent(ev);
                }
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    finishInlineRename(true);
                }
            }
            if (ev != null) {
                mLastTouchX = ev.getX();
                mLastTouchY = ev.getY();
                int action = ev.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP) {
                    mLastPointerCtrl = isCtrlHeld(ev);
                    mLastPointerShift = isShiftHeld(ev);
                }
                if (action == MotionEvent.ACTION_DOWN) {
                    android.view.ViewParent p = getParent();
                    while (p != null) {
                        p.requestDisallowInterceptTouchEvent(true);
                        p = p.getParent();
                    }
                    if (isSecondaryButtonEvent(ev)) {
                        mConsumingSecondaryClick = true;
                        mMarqueeCandidate = false;
                        mMarqueeActive = false;
                        mMarqueeOverlay.clear();
                        handleSecondaryMenuAt(ev.getX(), ev.getY());
                        return true;
                    }
                    mConsumingSecondaryClick = false;
                    mMarqueeActive = false;
                    View hit = findCellAt(ev.getX(), ev.getY());
                    if (hit == null) {
                        mMarqueeCandidate = true;
                        mMarqueeDownX = ev.getX();
                        mMarqueeDownY = ev.getY();
                        mMarqueeToolType = ev.getToolType(0);
                    } else {
                        mMarqueeCandidate = false;
                    }
                } else if (mConsumingSecondaryClick) {
                    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        mConsumingSecondaryClick = false;
                    }
                    return true;
                } else if (action == MotionEvent.ACTION_MOVE) {
                    if (mMarqueeCandidate && !mMarqueeActive) {
                        float dx = ev.getX() - mMarqueeDownX;
                        float dy = ev.getY() - mMarqueeDownY;
                        int slop = Math.max(ViewConfiguration.get(getContext()).getScaledTouchSlop(), dpToPx(getContext(), 6));
                        if ((dx * dx + dy * dy) > (slop * slop)) {
                            boolean pointerMouseOrStylus = (mMarqueeToolType == MotionEvent.TOOL_TYPE_MOUSE
                                    || mMarqueeToolType == MotionEvent.TOOL_TYPE_STYLUS);
                            boolean canScroll = mScrollView.canScrollVertically(-1) || mScrollView.canScrollVertically(1);
                            if (pointerMouseOrStylus || !canScroll || Math.abs(dx) > Math.abs(dy) * 1.15f) {
                                mMarqueeActive = true;
                                mPreMarqueeSelection.clear();
                                mPreMarqueeSelection.addAll(mSelectedKeys);
                                requestFocus();
                                MotionEvent cancelEv = MotionEvent.obtain(ev);
                                cancelEv.setAction(MotionEvent.ACTION_CANCEL);
                                super.dispatchTouchEvent(cancelEv);
                                cancelEv.recycle();
                            } else {
                                mMarqueeCandidate = false;
                            }
                        }
                    }
                    if (mMarqueeActive) {
                        mMarqueeBoxRect.set(
                                Math.min(mMarqueeDownX, ev.getX()),
                                Math.min(mMarqueeDownY, ev.getY()),
                                Math.max(mMarqueeDownX, ev.getX()),
                                Math.max(mMarqueeDownY, ev.getY()));
                        mMarqueeOverlay.setMarqueeRect(mMarqueeBoxRect);
                        updateSelectionFromMarquee(mMarqueeBoxRect, isCtrlHeld(ev), isShiftHeld(ev));
                        return true;
                    }
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    mMarqueeCandidate = false;
                    if (mMarqueeActive) {
                        mMarqueeActive = false;
                        mMarqueeOverlay.clear();
                        if (!mSelectedKeys.isEmpty() && (mSelectionAnchorKey == null || !mSelectedKeys.contains(mSelectionAnchorKey))) {
                            mSelectionAnchorKey = mSelectedKeys.iterator().next();
                        }
                        return true;
                    }
                }
            }
            return super.dispatchTouchEvent(ev);
        }

        private void updateSelectionFromMarquee(RectF viewBox, boolean ctrlHeld, boolean shiftHeld) {
            Set<String> hitKeys = new LinkedHashSet<>();
            float offsetX = mScrollView.getLeft() - mScrollView.getScrollX() + mGridLayout.getLeft();
            float offsetY = mScrollView.getTop() - mScrollView.getScrollY() + mGridLayout.getTop();
            for (View cell : mCellViews) {
                if (cell.getVisibility() != View.VISIBLE || !(cell.getTag() instanceof DesktopShortcutItem)) continue;
                float left = cell.getLeft() + offsetX;
                float top = cell.getTop() + offsetY;
                float right = cell.getRight() + offsetX;
                float bottom = cell.getBottom() + offsetY;
                mMarqueeCellRect.set(left, top, right, bottom);
                if (RectF.intersects(viewBox, mMarqueeCellRect)) {
                    hitKeys.add(((DesktopShortcutItem) cell.getTag()).storageKey);
                }
            }
            mSelectedKeys.clear();
            if (shiftHeld) {
                mSelectedKeys.addAll(mPreMarqueeSelection);
                mSelectedKeys.addAll(hitKeys);
            } else if (ctrlHeld) {
                mSelectedKeys.addAll(mPreMarqueeSelection);
                for (String k : hitKeys) {
                    if (mSelectedKeys.contains(k)) {
                        mSelectedKeys.remove(k);
                    } else {
                        mSelectedKeys.add(k);
                    }
                }
            } else {
                mSelectedKeys.addAll(hitKeys);
            }
            refreshSelectionVisuals();
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            if (event != null) {
                int code = event.getKeyCode();
                boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
                if (code == KeyEvent.KEYCODE_CTRL_LEFT || code == KeyEvent.KEYCODE_CTRL_RIGHT) {
                    mCtrlDown = down;
                } else {
                    mCtrlDown = event.isCtrlPressed();
                }
                if (code == KeyEvent.KEYCODE_SHIFT_LEFT || code == KeyEvent.KEYCODE_SHIFT_RIGHT) {
                    mShiftDown = down;
                } else {
                    mShiftDown = event.isShiftPressed();
                }
            }
            return super.dispatchKeyEvent(event);
        }

        @Override
        public boolean dispatchGenericMotionEvent(MotionEvent ev) {
            if (ev != null) {
                mLastTouchX = ev.getX();
                mLastTouchY = ev.getY();
                int action = ev.getActionMasked();
                if ((action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_DOWN)
                        && isSecondaryButtonEvent(ev)) {
                    handleSecondaryMenuAt(ev.getX(), ev.getY());
                    return true;
                }
                if (action == MotionEvent.ACTION_BUTTON_RELEASE
                        && ev.getActionButton() == MotionEvent.BUTTON_SECONDARY) {
                    return true;
                }
            }
            return super.dispatchGenericMotionEvent(ev);
        }

        private void navigateGridByKey(int keyCode, boolean extendSelection) {
            List<View> ordered = getVisuallyOrderedCells();
            if (ordered.isEmpty()) return;
            String curKey = mSelectionAnchorKey;
            if (curKey == null && !mSelectedKeys.isEmpty()) {
                curKey = mSelectedKeys.iterator().next();
            }
            if (curKey == null) {
                DesktopShortcutItem first = (DesktopShortcutItem) ordered.get(0).getTag();
                selectSingle(first.storageKey);
                ensureCellVisible(ordered.get(0));
                return;
            }
            View curCell = findCellByKey(curKey);
            int[] curSlot = curCell != null ? mSlotMap.get(curCell) : null;
            if (curSlot == null) {
                DesktopShortcutItem first = (DesktopShortcutItem) ordered.get(0).getTag();
                selectSingle(first.storageKey);
                return;
            }
            int dx = 0;
            int dy = 0;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) dx = -1;
            else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) dx = 1;
            else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) dy = -1;
            else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) dy = 1;
            if (dx == 0 && dy == 0) return;

            View best = null;
            int bestScore = Integer.MAX_VALUE;
            for (View cell : ordered) {
                if (cell == curCell) continue;
                int[] pos = mSlotMap.get(cell);
                if (pos == null) continue;
                int dCol = pos[0] - curSlot[0];
                int dRow = pos[1] - curSlot[1];
                int primary = (dx != 0) ? (dCol * dx) : (dRow * dy);
                if (primary <= 0) continue;
                int secondary = (dx != 0) ? Math.abs(dRow) : Math.abs(dCol);
                int score = secondary * 1000 + primary;
                if (score < bestScore) {
                    bestScore = score;
                    best = cell;
                }
            }
            if (best == null) return;
            DesktopShortcutItem target = (DesktopShortcutItem) best.getTag();
            if (extendSelection) {
                selectRangeTo(target.storageKey, false);
                mSelectionAnchorKey = target.storageKey;
            } else {
                selectSingle(target.storageKey);
            }
            ensureCellVisible(best);
        }

        private void ensureCellVisible(View cell) {
            if (cell == null) return;
            int top = cell.getTop() + mGridLayout.getTop();
            int bottom = cell.getBottom() + mGridLayout.getTop();
            int scrollY = mScrollView.getScrollY();
            int viewH = mScrollView.getHeight();
            if (viewH <= 0) return;
            if (top < scrollY) {
                mScrollView.smoothScrollTo(0, top);
            } else if (bottom > scrollY + viewH) {
                mScrollView.smoothScrollTo(0, bottom - viewH);
            }
        }

        @Override
        public boolean onKeyDown(int keyCode, KeyEvent event) {
            if (mInlineRenameEditor != null) {
                return super.onKeyDown(keyCode, event);
            }
            Context ctx = getContext();
            boolean ctrl = mCtrlDown || (event != null && event.isCtrlPressed());
            boolean shift = mShiftDown || (event != null && event.isShiftPressed());
            if (ctrl && keyCode == KeyEvent.KEYCODE_A) {
                selectAllItems();
                return true;
            }
            if (ctrl && (keyCode == KeyEvent.KEYCODE_C || keyCode == KeyEvent.KEYCODE_X)) {
                List<DesktopShortcutItem> selected = getSelectedItems();
                if (!selected.isEmpty() && isFileBasedDesktop(ctx)) {
                    copyOrCutItemsToClipboard(ctx, selected, keyCode == KeyEvent.KEYCODE_X);
                    return true;
                }
            }
            if (ctrl && keyCode == KeyEvent.KEYCODE_V) {
                if (isFileBasedDesktop(ctx) && hasDesktopClipboardFiles()) {
                    pasteClipboardToDesktop(ctx, -1, -1);
                    return true;
                }
            }
            if (keyCode == KeyEvent.KEYCODE_F5) {
                sDexscCache.evictAll();
                sPrefsAppCache.evictAll();
                sThumbCache.evictAll();
                rebuildGridAsync();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                    || keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                navigateGridByKey(keyCode, shift);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
                clearSelection();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_MENU) {
                List<DesktopShortcutItem> selected = getSelectedItems();
                View anchor = getFirstSelectedCell();
                if (!selected.isEmpty() && anchor != null) {
                    showSelectionContextMenu(ctx, anchor, selected);
                } else {
                    showEmptyDesktopMenu(mLastTouchX, mLastTouchY);
                }
                return true;
            }
            if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER)) {
                List<DesktopShortcutItem> selected = getSelectedItems();
                if (!selected.isEmpty()) {
                    launchItems(ctx, selected, isFreeformLaunchDesktop(ctx));
                    return true;
                }
            }
            if ((keyCode == KeyEvent.KEYCODE_DEL || keyCode == KeyEvent.KEYCODE_FORWARD_DEL)) {
                List<DesktopShortcutItem> selected = getSelectedItems();
                if (!selected.isEmpty()) {
                    confirmAndDeleteOrRemoveSelection(ctx, selected, true);
                    return true;
                }
            }
            if (keyCode == KeyEvent.KEYCODE_F2 && mInlineRenameEditor == null) {
                List<DesktopShortcutItem> selected = getSelectedItems();
                if (selected.size() == 1 && selected.get(0).backingFile != null) {
                    startInlineRename(ctx, selected.get(0), 0);
                    return true;
                }
            }
            return super.onKeyDown(keyCode, event);
        }

        private void handleSecondaryMenuAt(float viewX, float viewY) {
            long now = SystemClock.uptimeMillis();
            if (now - mLastSecondaryMenuTime < 180L) return;
            mLastSecondaryMenuTime = now;
            mLastTouchX = viewX;
            mLastTouchY = viewY;

            View hitCell = findCellAt(viewX, viewY);
            if (hitCell != null && hitCell.getTag() instanceof DesktopShortcutItem) {
                DesktopShortcutItem item = (DesktopShortcutItem) hitCell.getTag();
                if (!mSelectedKeys.contains(item.storageKey)) {
                    selectSingle(item.storageKey);
                }
                List<DesktopShortcutItem> selected = getSelectedItems();
                if (selected.isEmpty()) {
                    selected = Collections.singletonList(item);
                }
                showSelectionContextMenu(getContext(), hitCell, selected);
            } else {
                clearSelection();
                showEmptyDesktopMenu(viewX, viewY);
            }
        }

        private View findCellAt(float viewX, float viewY) {
            float gx = viewX - mScrollView.getLeft() + mScrollView.getScrollX() - mGridLayout.getLeft();
            float gy = viewY - mScrollView.getTop() + mScrollView.getScrollY() - mGridLayout.getTop();
            for (int i = 0; i < mGridLayout.getChildCount(); i++) {
                View child = mGridLayout.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE) continue;
                if (!(child.getTag() instanceof DesktopShortcutItem)) continue;
                if (gx >= child.getLeft() && gx < child.getRight()
                        && gy >= child.getTop() && gy < child.getBottom()) {
                    return child;
                }
            }
            return null;
        }

        private int[] viewCoordsToGridSlot(float viewX, float viewY) {
            float gx = viewX - mScrollView.getLeft() + mScrollView.getScrollX() - mGridLayout.getLeft();
            float gy = viewY - mScrollView.getTop() + mScrollView.getScrollY() - mGridLayout.getTop();
            return gridCoordsToSlot(gx, gy);
        }

        private int[] gridCoordsToSlot(float gx, float gy) {
            int cols = Math.max(1, mCurrentCols);
            int padL = mGridLayout.getPaddingLeft();
            int padT = mGridLayout.getPaddingTop();
            int availW = Math.max(1, mGridLayout.getWidth() - padL - mGridLayout.getPaddingRight());
            int availH = Math.max(1, getHeight() - padT - mGridLayout.getPaddingBottom());
            float cellW = mCurrentCellW > 0 ? mCurrentCellW : (availW / (float) cols);
            float cellH = mCurrentCellH > 0 ? mCurrentCellH : (availH / (float) Math.max(1, mCurrentRows));
            int col = Math.max(0, Math.min(cols - 1, (int) ((gx - padL) / Math.max(1f, cellW))));
            int row = Math.max(0, (int) ((gy - padT) / Math.max(1f, cellH)));
            return new int[]{col, row};
        }

        private View findViewAtSlot(int col, int row) {
            for (Map.Entry<View, int[]> entry : mSlotMap.entrySet()) {
                int[] pos = entry.getValue();
                if (pos != null && pos[0] == col && pos[1] == row) {
                    return entry.getKey();
                }
            }
            return null;
        }

        private View prepareAnchorAt(float x, float y) {
            Context ctx = getContext();
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int w = getWidth() > 0 ? getWidth() : dm.widthPixels;
            int h = getHeight() > 0 ? getHeight() : dm.heightPixels;
            int anchorW = Math.max(2, mPopupAnchor.getWidth() > 0 ? mPopupAnchor.getWidth() : dpToPx(ctx, 2));
            int anchorH = Math.max(2, mPopupAnchor.getHeight() > 0 ? mPopupAnchor.getHeight() : dpToPx(ctx, 2));
            float px = Math.max(0f, Math.min(x, Math.max(0, w - anchorW - dpToPx(ctx, 4))));
            float py = Math.max(0f, Math.min(y, Math.max(0, h - anchorH - dpToPx(ctx, 4))));
            mPopupAnchor.setVisibility(View.VISIBLE);
            mPopupAnchor.setTranslationX(px);
            mPopupAnchor.setTranslationY(py);
            mPopupAnchor.bringToFront();
            return mPopupAnchor;
        }

        private void registerDesktopCommandReceiver(Context context) {
            if (mCommandReceiver != null || context == null) return;
            try {
                Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
                IntentFilter filter = new IntentFilter();
                filter.addAction(ModConfig.ACTION_DESKTOP_COMMAND);
                mCommandReceiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context ctx, Intent intent) {
                        if (intent == null) return;
                        try {
                            if (ModConfig.ACTION_DESKTOP_COMMAND.equals(intent.getAction())) {
                                Context viewCtx = getContext();
                                if (viewCtx == null) viewCtx = ctx;
                                int myDisplayId = getViewDisplayId(ClassicDexDesktopView.this);
                                int targetDisplayId = intent.getIntExtra("display_id", -1);
                                if (targetDisplayId >= 0 && targetDisplayId != myDisplayId) {
                                    return;
                                }
                                boolean isExternalView = !LauncherDexTaskbarHook.isBuiltInDisplay(viewCtx);
                                String scope = intent.getStringExtra("scope");
                                if ("internal".equals(scope) && isExternalView) {
                                    return;
                                }
                                if ("external".equals(scope) && !isExternalView) {
                                    return;
                                }
                                String cmd = intent.getStringExtra("command");
                                if ("launch_deep_shortcut".equals(cmd)) {
                                    if (targetDisplayId < 0 && isExternalView && !"external".equals(scope)) {
                                        return;
                                    }
                                    String pkg = intent.getStringExtra("pkg");
                                    String shortcutId = intent.getStringExtra("shortcut_id");
                                    int userId = intent.getIntExtra("userid", -1);
                                    boolean freeform = intent.getBooleanExtra("freeform", true);
                                    ActivityOptions opts = makeLaunchOptions(viewCtx, freeform);
                                    startDeepShortcut(viewCtx, pkg, shortcutId, userId, opts);
                                    return;
                                }
                                if ("reset_shortcuts".equals(cmd)) {
                                    resetDesktopShortcuts(viewCtx);
                                    sDexscCache.evictAll();
                                    sPrefsAppCache.evictAll();
                                } else if ("import_legacy_shortcuts".equals(cmd)) {
                                    importNonFileShortcutsToFileDesktop(viewCtx);
                                }
                                rebuildGridAsync();
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(ModConfig.TAG + ": desktop command error: " + t);
                        }
                    }
                };
                appCtx.registerReceiver(
                        mCommandReceiver,
                        filter,
                        ModConfig.PERMISSION_INTERNAL_IPC,
                        mUiHandler,
                        ModConfig.FLAG_RECEIVER_EXPORTED);
            } catch (Throwable ignored) {
                mCommandReceiver = null;
            }
        }

        private void unregisterDesktopCommandReceiver(Context context) {
            if (mCommandReceiver == null || context == null) return;
            try {
                Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
                appCtx.unregisterReceiver(mCommandReceiver);
            } catch (Throwable ignored) {}
            mCommandReceiver = null;
        }

        private static final class GridSnapshot {
            final DesktopGridMetrics gm;
            final boolean freePlacement;
            final int effectiveRows;
            final List<DesktopShortcutItem> items;
            final DesktopShortcutItem[][] matrix;
            final String[] slotSigs;

            GridSnapshot(
                    DesktopGridMetrics gm,
                    boolean freePlacement,
                    int effectiveRows,
                    List<DesktopShortcutItem> items,
                    DesktopShortcutItem[][] matrix,
                    String[] slotSigs) {
                this.gm = gm;
                this.freePlacement = freePlacement;
                this.effectiveRows = effectiveRows;
                this.items = items;
                this.matrix = matrix;
                this.slotSigs = slotSigs;
            }
        }

        private GridSnapshot buildGridSnapshot(Context ctx, int width, int height) {
            DesktopGridMetrics gm = computeDesktopGridMetrics(ctx, width, height);
            int cols = gm.cols;
            int rows = gm.rows;
            boolean freePlacement = isFreePlacementDesktop(ctx);
            List<DesktopShortcutItem> items = loadDesktopShortcuts(ctx);
            if (freePlacement) {
                Map<String, int[]> placements = resolveGridPlacements(ctx, items, cols, rows);
                int maxRow = rows - 1;
                for (int[] pos : placements.values()) {
                    if (pos[1] > maxRow) maxRow = pos[1];
                }
                int effectiveRows = maxRow + 1;
                DesktopShortcutItem[][] matrix = new DesktopShortcutItem[cols][effectiveRows];
                for (DesktopShortcutItem item : items) {
                    int[] pos = placements.get(item.storageKey);
                    if (pos != null && pos[0] >= 0 && pos[0] < cols && pos[1] >= 0 && pos[1] < effectiveRows) {
                        matrix[pos[0]][pos[1]] = item;
                    }
                }
                String[] slotSigs = new String[cols * effectiveRows];
                for (int r = 0; r < effectiveRows; r++) {
                    for (int c = 0; c < cols; c++) {
                        slotSigs[r * cols + c] = itemSignature(matrix[c][r]);
                    }
                }
                return new GridSnapshot(gm, true, effectiveRows, items, matrix, slotSigs);
            } else {
                int effectiveRows = Math.max(rows, (items.size() + cols - 1) / cols);
                String[] slotSigs = new String[items.size()];
                for (int i = 0; i < items.size(); i++) {
                    slotSigs[i] = itemSignature(items.get(i));
                }
                return new GridSnapshot(gm, false, effectiveRows, items, null, slotSigs);
            }
        }

        void rebuildGridAsync() {
            final Context ctx = getContext();
            if (ctx == null) return;
            if (mInlineRenameEditor != null && !mFinishingInlineRename) {
                finishInlineRename(false);
            }
            if (getWidth() > 0 && getHeight() > 0) {
                if (LauncherDexTaskbarHook.isBuiltInDisplay(ctx)) {
                    sLastViewWidth = getWidth();
                    sLastViewHeight = getHeight();
                } else {
                    sLastExternalViewWidth = getWidth();
                    sLastExternalViewHeight = getHeight();
                }
            }
            final int viewW = getWidth();
            final int viewH = getHeight();
            final int gen = ++mLoadGeneration;
            sDesktopLoadExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    final GridSnapshot snapshot = buildGridSnapshot(ctx, viewW, viewH);
                    mUiHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (gen != mLoadGeneration || !isAttachedToWindow() || getContext() == null) {
                                return;
                            }
                            syncFileObserver(getContext());
                            applyGridSnapshot(getContext(), snapshot);
                        }
                    });
                }
            });
        }

        void rebuildGrid() {
            Context ctx = getContext();
            if (ctx == null) return;
            if (mInlineRenameEditor != null && !mFinishingInlineRename) {
                finishInlineRename(false);
            }
            ++mLoadGeneration;
            syncFileObserver(ctx);
            if (getWidth() > 0 && getHeight() > 0) {
                if (LauncherDexTaskbarHook.isBuiltInDisplay(ctx)) {
                    sLastViewWidth = getWidth();
                    sLastViewHeight = getHeight();
                } else {
                    sLastExternalViewWidth = getWidth();
                    sLastExternalViewHeight = getHeight();
                }
            }
            GridSnapshot snapshot = buildGridSnapshot(ctx, getWidth(), getHeight());
            applyGridSnapshot(ctx, snapshot);
        }

        private void applyGridSnapshot(Context ctx, GridSnapshot snapshot) {
            DesktopGridMetrics gm = snapshot.gm;
            int cols = gm.cols;
            int effectiveRows = snapshot.effectiveRows;
            int cellW = gm.cellW;
            int cellH = gm.cellH;
            int iconSizePx = gm.iconSizePx;
            boolean freePlacement = snapshot.freePlacement;

            mCurrentCols = cols;
            mCurrentRows = gm.rows;
            mCurrentCellW = cellW;
            mCurrentCellH = cellH;

            Set<String> previousSelection = new LinkedHashSet<>(mSelectedKeys);
            String previousAnchor = mSelectionAnchorKey;
            mSelectedKeys.clear();
            mSelectionAnchorKey = null;
            mHighlightedDropCell = null;
            mCellViews.clear();
            mSlotMap.clear();

            if (mGridLayout.getPaddingLeft() != gm.padLeft
                    || mGridLayout.getPaddingTop() != gm.padTop
                    || mGridLayout.getPaddingRight() != gm.padRight
                    || mGridLayout.getPaddingBottom() != gm.padBottom) {
                mGridLayout.setPadding(gm.padLeft, gm.padTop, gm.padRight, gm.padBottom);
            }

            String[] newSigs = snapshot.slotSigs;
            if (freePlacement) {
                int totalSlots = cols * effectiveRows;
                boolean canDiff = mRenderedFreePlacement
                        && mRenderedCols == cols
                        && mRenderedRows == effectiveRows
                        && mRenderedCellW == cellW
                        && mRenderedCellH == cellH
                        && mRenderedIconSizePx == iconSizePx
                        && mRenderedSlotSigs != null
                        && mRenderedSlotSigs.length == totalSlots
                        && mGridLayout.getChildCount() == totalSlots;
                DesktopShortcutItem[][] matrix = snapshot.matrix;
                if (canDiff) {
                    for (int r = 0; r < effectiveRows; r++) {
                        for (int c = 0; c < cols; c++) {
                            int idx = r * cols + c;
                            DesktopShortcutItem item = matrix[c][r];
                            if (newSigs[idx].equals(mRenderedSlotSigs[idx])) {
                                View existing = mGridLayout.getChildAt(idx);
                                existing.setAlpha(1.0f);
                                mSlotMap.put(existing, new int[]{c, r});
                                if (item != null) {
                                    mCellViews.add(existing);
                                    if (previousSelection.contains(item.storageKey)) {
                                        mSelectedKeys.add(item.storageKey);
                                    }
                                }
                            } else {
                                GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                                        GridLayout.spec(r), GridLayout.spec(c));
                                lp.width = cellW;
                                lp.height = cellH;
                                mGridLayout.removeViewAt(idx);
                                if (item != null) {
                                    View cell = createDesktopShortcutCell(ctx, item, c, r, lp, iconSizePx);
                                    mGridLayout.addView(cell, idx);
                                    mCellViews.add(cell);
                                    mSlotMap.put(cell, new int[]{c, r});
                                    if (previousSelection.contains(item.storageKey)) {
                                        mSelectedKeys.add(item.storageKey);
                                    }
                                } else {
                                    View emptySlot = createEmptySlotCell(ctx, c, r, lp);
                                    mGridLayout.addView(emptySlot, idx);
                                    mSlotMap.put(emptySlot, new int[]{c, r});
                                }
                            }
                        }
                    }
                } else {
                    mGridLayout.removeAllViews();
                    mGridLayout.setOrientation(GridLayout.HORIZONTAL);
                    mGridLayout.setColumnCount(cols);
                    mGridLayout.setRowCount(effectiveRows);
                    for (int r = 0; r < effectiveRows; r++) {
                        for (int c = 0; c < cols; c++) {
                            DesktopShortcutItem item = matrix[c][r];
                            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                                    GridLayout.spec(r), GridLayout.spec(c));
                            lp.width = cellW;
                            lp.height = cellH;
                            if (item != null) {
                                View cell = createDesktopShortcutCell(ctx, item, c, r, lp, iconSizePx);
                                mGridLayout.addView(cell);
                                mCellViews.add(cell);
                                mSlotMap.put(cell, new int[]{c, r});
                                if (previousSelection.contains(item.storageKey)) {
                                    mSelectedKeys.add(item.storageKey);
                                }
                            } else {
                                View emptySlot = createEmptySlotCell(ctx, c, r, lp);
                                mGridLayout.addView(emptySlot);
                                mSlotMap.put(emptySlot, new int[]{c, r});
                            }
                        }
                    }
                }
            } else {
                List<DesktopShortcutItem> items = snapshot.items;
                boolean canDiff = !mRenderedFreePlacement
                        && mRenderedCols == cols
                        && mRenderedRows == effectiveRows
                        && mRenderedCellW == cellW
                        && mRenderedCellH == cellH
                        && mRenderedIconSizePx == iconSizePx
                        && mRenderedSlotSigs != null
                        && mRenderedSlotSigs.length == items.size()
                        && mGridLayout.getChildCount() == items.size();
                if (canDiff) {
                    for (int i = 0; i < items.size(); i++) {
                        DesktopShortcutItem item = items.get(i);
                        int c = i / effectiveRows;
                        int r = i % effectiveRows;
                        if (newSigs[i].equals(mRenderedSlotSigs[i])) {
                            View existing = mGridLayout.getChildAt(i);
                            existing.setAlpha(1.0f);
                            mCellViews.add(existing);
                            mSlotMap.put(existing, new int[]{c, r});
                        } else {
                            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
                            lp.width = cellW;
                            lp.height = cellH;
                            mGridLayout.removeViewAt(i);
                            View cell = createDesktopShortcutCell(ctx, item, c, r, lp, iconSizePx);
                            mGridLayout.addView(cell, i);
                            mCellViews.add(cell);
                            mSlotMap.put(cell, new int[]{c, r});
                        }
                        if (previousSelection.contains(item.storageKey)) {
                            mSelectedKeys.add(item.storageKey);
                        }
                    }
                } else {
                    mGridLayout.removeAllViews();
                    mGridLayout.setOrientation(GridLayout.VERTICAL);
                    mGridLayout.setColumnCount(cols);
                    mGridLayout.setRowCount(effectiveRows);
                    for (int i = 0; i < items.size(); i++) {
                        final DesktopShortcutItem item = items.get(i);
                        int c = i / effectiveRows;
                        int r = i % effectiveRows;
                        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
                        lp.width = cellW;
                        lp.height = cellH;
                        View cell = createDesktopShortcutCell(ctx, item, c, r, lp, iconSizePx);
                        mGridLayout.addView(cell);
                        mCellViews.add(cell);
                        mSlotMap.put(cell, new int[]{c, r});
                        if (previousSelection.contains(item.storageKey)) {
                            mSelectedKeys.add(item.storageKey);
                        }
                    }
                }
            }

            mRenderedCols = cols;
            mRenderedRows = effectiveRows;
            mRenderedCellW = cellW;
            mRenderedCellH = cellH;
            mRenderedIconSizePx = iconSizePx;
            mRenderedFreePlacement = freePlacement;
            mRenderedSlotSigs = newSigs;

            if (previousAnchor != null && mSelectedKeys.contains(previousAnchor)) {
                mSelectionAnchorKey = previousAnchor;
            } else if (!mSelectedKeys.isEmpty()) {
                mSelectionAnchorKey = mSelectedKeys.iterator().next();
            }
            refreshSelectionVisuals();
        }

        private View createEmptySlotCell(final Context context, final int col, final int row, GridLayout.LayoutParams lp) {
            final FrameLayout slot = new FrameLayout(context);
            slot.setLayoutParams(lp);
            slot.setClickable(true);
            slot.setLongClickable(true);
            slot.setDefaultFocusHighlightEnabled(false);
            slot.setContextClickable(true);

            slot.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    clearSelection();
                    ClassicDexDesktopView.this.requestFocus();
                }
            });
            slot.setOnLongClickListener(new OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    showEmptyDesktopMenu(mLastTouchX, mLastTouchY);
                    return true;
                }
            });
            slot.setOnContextClickListener(new OnContextClickListener() {
                @Override
                public boolean onContextClick(View v) {
                    handleSecondaryMenuAt(mLastTouchX, mLastTouchY);
                    return true;
                }
            });
            slot.setOnDragListener(new OnDragListener() {
                @Override
                public boolean onDrag(View v, DragEvent event) {
                    if (!isSupportedDragEvent(event)) return false;
                    switch (event.getAction()) {
                        case DragEvent.ACTION_DRAG_STARTED:
                            return true;
                        case DragEvent.ACTION_DRAG_ENTERED:
                            setDropHighlight(slot);
                            return true;
                        case DragEvent.ACTION_DRAG_LOCATION:
                            updateDragSessionLocation(event.getLocalState(),
                                    slot.getLeft() + event.getX(), slot.getTop() + event.getY());
                            setDropHighlight(slot);
                            return true;
                        case DragEvent.ACTION_DRAG_EXITED:
                            if (mHighlightedDropCell == slot) {
                                clearDropHighlight();
                            }
                            return true;
                        case DragEvent.ACTION_DROP:
                            clearDropHighlight();
                            return handleDropOnSlot(col, row, null,
                                    slot.getLeft() + event.getX(), slot.getTop() + event.getY(), event);
                        case DragEvent.ACTION_DRAG_ENDED:
                            clearDropHighlight();
                            return true;
                    }
                    return false;
                }
            });
            return slot;
        }

        private static boolean textFitsInLines(TextPaint paint, CharSequence text, int maxWidthPx, int maxLines) {
            if (text == null || text.length() == 0 || maxWidthPx <= 0) return true;
            try {
                StaticLayout layout = StaticLayout.Builder
                        .obtain(text, 0, text.length(), paint, maxWidthPx)
                        .setAlignment(Layout.Alignment.ALIGN_CENTER)
                        .setLineSpacing(0f, 0.92f)
                        .setIncludePad(false)
                        .build();
                return layout.getLineCount() <= maxLines;
            } catch (Throwable ignored) {
                return true;
            }
        }

        private static String formatDesktopLabel(
                TextPaint paint,
                DesktopShortcutItem item,
                int maxWidthPx,
                int maxLines) {
            String label = (item != null && item.label != null) ? item.label : "";
            if (label.isEmpty() || maxWidthPx <= 0 || textFitsInLines(paint, label, maxWidthPx, maxLines)) {
                return label;
            }
            if (item != null && item.isFileEntry && !item.isDirectory && !item.isCustomShortcut) {
                int dot = label.lastIndexOf('.');
                if (dot > 0 && dot < label.length() - 1 && (label.length() - dot) <= 9) {
                    String stem = label.substring(0, dot);
                    String suffix = "\u2026" + label.substring(dot);
                    if (textFitsInLines(paint, suffix, maxWidthPx, maxLines)) {
                        int lo = 1;
                        int hi = stem.length();
                        int best = 0;
                        while (lo <= hi) {
                            int mid = (lo + hi) >>> 1;
                            String candidate = stem.substring(0, mid).trim() + suffix;
                            if (textFitsInLines(paint, candidate, maxWidthPx, maxLines)) {
                                best = mid;
                                lo = mid + 1;
                            } else {
                                hi = mid - 1;
                            }
                        }
                        if (best > 0) {
                            return stem.substring(0, best).trim() + suffix;
                        }
                        return suffix;
                    }
                }
            }
            return label;
        }

        private View createDesktopShortcutCell(
                final Context context,
                final DesktopShortcutItem item,
                final int slotCol,
                final int slotRow,
                GridLayout.LayoutParams lp,
                int iconSizePx) {
            final LinearLayout cell = new LinearLayout(context);
            cell.setTag(item);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            int cellDim = Math.max(1, lp.width > 0 ? lp.width : iconSizePx * 2);
            int padH = Math.max(dpToPx(context, 2), Math.round(cellDim * 0.04f));
            int padTop = Math.max(dpToPx(context, 1), Math.round(cellDim * 0.03f));
            int padBottom = Math.max(dpToPx(context, 1), Math.round(cellDim * 0.02f));
            cell.setPadding(padH, padTop, padH, padBottom);
            cell.setContextClickable(true);
            cell.setDefaultFocusHighlightEnabled(false);
            cell.setLayoutParams(lp);
            cell.setTooltipText(buildItemTooltip(item));

            int iconGap = Math.max(dpToPx(context, 1), Math.round(cellDim * 0.02f));
            boolean showShortcutBadge = item.backingFile != null && !item.isFileEntry;
            ImageView iconView = new ImageView(context);
            iconView.setImageDrawable(item.icon);
            iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);

            if (showShortcutBadge) {
                FrameLayout iconWrap = new FrameLayout(context);
                iconWrap.addView(iconView, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                ImageView badgeView = new ImageView(context);
                badgeView.setImageBitmap(getShortcutBadgeBitmap());
                badgeView.setScaleType(ImageView.ScaleType.FIT_CENTER);
                int badgePx = Math.max(dpToPx(context, 12), Math.round(iconSizePx * 0.32f));
                FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(badgePx, badgePx);
                bLp.gravity = Gravity.BOTTOM | Gravity.START;
                iconWrap.addView(badgeView, bLp);
                LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(iconSizePx, iconSizePx);
                wrapLp.bottomMargin = iconGap;
                cell.addView(iconWrap, wrapLp);
            } else {
                LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSizePx, iconSizePx);
                iconLp.bottomMargin = iconGap;
                cell.addView(iconView, iconLp);
            }

            if (item.isFileEntry && !item.isDirectory && item.backingFile != null) {
                scheduleAsyncThumbnailIfNeeded(context, item, iconView, iconSizePx);
            }

            TextView labelView = new TextView(context);
            labelView.setId(android.R.id.text1);
            labelView.setTextColor(Color.rgb(249, 250, 251));
            float baseIconPx = Math.max(1f, dpToPx(context, 50));
            float desiredSp = Math.max(8.5f, Math.min(13.5f, 11.8f * (iconSizePx / baseIconPx)));
            float desiredPx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, desiredSp, context.getResources().getDisplayMetrics());
            int availLabelH = Math.max(dpToPx(context, 12), cellDim - padTop - iconSizePx - iconGap - padBottom);
            float maxTextPx = availLabelH / 2.35f;
            float finalTextPx = Math.max(dpToPx(context, 7), Math.min(desiredPx, maxTextPx));
            labelView.setTextSize(TypedValue.COMPLEX_UNIT_PX, finalTextPx);
            labelView.setIncludeFontPadding(false);
            labelView.setLineSpacing(0f, 0.92f);
            labelView.setGravity(Gravity.CENTER_HORIZONTAL);
            labelView.setMaxLines(2);
            labelView.setEllipsize(TextUtils.TruncateAt.END);
            int availLabelW = Math.max(dpToPx(context, 18), cellDim - (padH * 2));
            labelView.setText(formatDesktopLabel(labelView.getPaint(), item, availLabelW, 2));
            labelView.setShadowLayer(4.0f, 0f, 1.5f, Color.argb(225, 0, 0, 0));
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            cell.addView(labelView, labelLp);

            cell.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    ClassicDexDesktopView.this.requestFocus();
                    boolean ctrl = mCtrlDown || mLastPointerCtrl;
                    boolean shift = mShiftDown || mLastPointerShift;
                    if (shift) {
                        selectRangeTo(item.storageKey, ctrl);
                        return;
                    }
                    if (ctrl) {
                        toggleSelection(item.storageKey);
                        return;
                    }

                    boolean requireDoubleClick = isDoubleClickDesktop(context);
                    long now = SystemClock.uptimeMillis();
                    if (requireDoubleClick) {
                        selectSingle(item.storageKey);
                        if (item.storageKey.equals(mLastClickedKey) && (now - mLastClickTime) < 420L) {
                            mLastClickTime = 0L;
                            launchShortcut(context, item, isFreeformLaunchDesktop(context));
                        } else {
                            mLastClickedKey = item.storageKey;
                            mLastClickTime = now;
                        }
                    } else {
                        selectSingle(item.storageKey);
                        launchShortcut(context, item, isFreeformLaunchDesktop(context));
                    }
                }
            });

            final float[] lastTouchLocal = new float[]{lp.width * 0.5f, lp.height * 0.5f};

            cell.setOnLongClickListener(new OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    if (!mSelectedKeys.contains(item.storageKey)) {
                        selectSingle(item.storageKey);
                    }
                    // Start drag immediately so finger drag works seamlessly; stationary release opens menu
                    startCellDrag(cell, item, cell.getLeft() + lastTouchLocal[0], cell.getTop() + lastTouchLocal[1], true);
                    return true;
                }
            });

            cell.setOnContextClickListener(new OnContextClickListener() {
                @Override
                public boolean onContextClick(View v) {
                    long now = SystemClock.uptimeMillis();
                    if (now - mLastSecondaryMenuTime < 180L) return true;
                    mLastSecondaryMenuTime = now;
                    if (!mSelectedKeys.contains(item.storageKey)) {
                        selectSingle(item.storageKey);
                    }
                    List<DesktopShortcutItem> selected = getSelectedItems();
                    if (selected.isEmpty()) selected = Collections.singletonList(item);
                    showSelectionContextMenu(context, cell, selected);
                    return true;
                }
            });

            cell.setOnHoverListener(new OnHoverListener() {
                @Override
                public boolean onHover(View v, MotionEvent event) {
                    if (mSelectedKeys.contains(item.storageKey) || cell == mHighlightedDropCell) return false;
                    int action = event.getActionMasked();
                    if (action == MotionEvent.ACTION_HOVER_ENTER) {
                        GradientDrawable hoverBg = new GradientDrawable();
                        hoverBg.setColor(Color.argb(38, 255, 255, 255));
                        hoverBg.setCornerRadius(dpToPx(context, 10));
                        cell.setBackground(hoverBg);
                    } else if (action == MotionEvent.ACTION_HOVER_EXIT) {
                        restoreCellBackground(cell);
                    }
                    return false;
                }
            });

            // Immediate left-button drag for mouse and stylus
            final int dragSlop = Math.max(ViewConfiguration.get(context).getScaledTouchSlop(), dpToPx(context, 8));
            cell.setOnTouchListener(new OnTouchListener() {
                private float downX, downY;
                private boolean dragStarted = false;
                private boolean allowImmediateDrag = false;

                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    int action = event.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN) {
                        downX = event.getRawX();
                        downY = event.getRawY();
                        lastTouchLocal[0] = event.getX();
                        lastTouchLocal[1] = event.getY();
                        dragStarted = false;
                        int tool = event.getToolType(0);
                        boolean primaryOnly = (event.getButtonState() & MotionEvent.BUTTON_SECONDARY) == 0;
                        allowImmediateDrag = primaryOnly
                                && (tool == MotionEvent.TOOL_TYPE_MOUSE || tool == MotionEvent.TOOL_TYPE_STYLUS);
                    } else if (action == MotionEvent.ACTION_MOVE) {
                        lastTouchLocal[0] = event.getX();
                        lastTouchLocal[1] = event.getY();
                        if (allowImmediateDrag && !dragStarted) {
                            float dx = event.getRawX() - downX;
                            float dy = event.getRawY() - downY;
                            if ((dx * dx + dy * dy) > (dragSlop * dragSlop)) {
                                dragStarted = true;
                                startCellDrag(cell, item, cell.getLeft() + event.getX(), cell.getTop() + event.getY(), false);
                            }
                        }
                    } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        allowImmediateDrag = false;
                        dragStarted = false;
                    }
                    return false;
                }
            });

            cell.setOnDragListener(new OnDragListener() {
                @Override
                public boolean onDrag(View v, DragEvent event) {
                    if (!isSupportedDragEvent(event)) return false;
                    Object local = event.getLocalState();
                    String draggedKey = (local instanceof DragSession) ? ((DragSession) local).item.storageKey : null;
                    switch (event.getAction()) {
                        case DragEvent.ACTION_DRAG_STARTED:
                            return true;
                        case DragEvent.ACTION_DRAG_ENTERED:
                            if (local instanceof DragSession) {
                                if (!((DragSession) local).draggedKeys.contains(item.storageKey)) {
                                    setDropHighlight(cell);
                                }
                            } else if (!item.storageKey.equals(draggedKey)) {
                                setDropHighlight(cell);
                            }
                            return true;
                        case DragEvent.ACTION_DRAG_LOCATION:
                            updateDragSessionLocation(local, cell.getLeft() + event.getX(), cell.getTop() + event.getY());
                            return true;
                        case DragEvent.ACTION_DRAG_EXITED:
                            if (mHighlightedDropCell == cell) {
                                clearDropHighlight();
                            }
                            return true;
                        case DragEvent.ACTION_DROP:
                            clearDropHighlight();
                            return handleDropOnSlot(slotCol, slotRow, item,
                                    cell.getLeft() + event.getX(), cell.getTop() + event.getY(), event);
                        case DragEvent.ACTION_DRAG_ENDED:
                            clearDropHighlight();
                            cell.setAlpha(1.0f);
                            restoreCellBackground(cell);
                            if (!(local instanceof DragSession)) {
                                sLastHoneyDragInfo = null;
                            }
                            return true;
                    }
                    return false;
                }
            });

            return cell;
        }

        private void startCellDrag(
                View cell,
                DesktopShortcutItem item,
                float startGridX,
                float startGridY,
                boolean openMenuIfStationary) {
            try {
                if (!mSelectedKeys.contains(item.storageKey)) {
                    selectSingle(item.storageKey);
                }
                List<String> draggedKeys = new ArrayList<>();
                List<DesktopShortcutItem> draggedItems = new ArrayList<>();
                Map<String, int[]> startSlots = new HashMap<>();
                for (View cv : getVisuallyOrderedCells()) {
                    if (!(cv.getTag() instanceof DesktopShortcutItem)) continue;
                    DesktopShortcutItem di = (DesktopShortcutItem) cv.getTag();
                    if (mSelectedKeys.contains(di.storageKey)) {
                        draggedKeys.add(di.storageKey);
                        draggedItems.add(di);
                        int[] pos = mSlotMap.get(cv);
                        if (pos != null) {
                            startSlots.put(di.storageKey, new int[]{pos[0], pos[1]});
                        }
                    }
                }
                if (draggedKeys.isEmpty()) {
                    draggedKeys.add(item.storageKey);
                    draggedItems.add(item);
                    int[] pos = mSlotMap.get(cell);
                    if (pos != null) {
                        startSlots.put(item.storageKey, new int[]{pos[0], pos[1]});
                    }
                }

                ClipData clip = buildExternalDragClipData(getContext(), draggedItems);
                int dragFlags;
                boolean externalFileDrag = (clip != null);
                if (externalFileDrag) {
                    dragFlags = View.DRAG_FLAG_GLOBAL
                            | View.DRAG_FLAG_GLOBAL_URI_READ
                            | View.DRAG_FLAG_GLOBAL_URI_WRITE;
                } else {
                    clip = ClipData.newPlainText("dexplus_shortcut", item.storageKey);
                    dragFlags = 0;
                }
                View.DragShadowBuilder shadow = new MultiDragShadowBuilder(cell, draggedKeys.size());
                File srcDir = isFileBasedDesktop(getContext()) ? getDesktopDirectory(getContext()) : null;
                String srcFolderPath = srcDir != null
                        ? ModConfig.normalizeDesktopFolderPath(srcDir.getAbsolutePath()) : "";
                DragSession session = new DragSession(
                        item, cell, getViewDisplayId(this), srcFolderPath,
                        draggedKeys, draggedItems, startSlots,
                        startGridX, startGridY, openMenuIfStationary, externalFileDrag);
                cell.startDragAndDrop(clip, shadow, session, dragFlags);
                for (View cv : mCellViews) {
                    if (cv.getTag() instanceof DesktopShortcutItem
                            && draggedKeys.contains(((DesktopShortcutItem) cv.getTag()).storageKey)) {
                        cv.setAlpha(0.35f);
                    }
                }
            } catch (Throwable t) {
                XposedBridge.log(ModConfig.TAG + ": startCellDrag error: " + t);
            }
        }

        private void updateDragSessionLocation(Object localState, float gx, float gy) {
            if (localState instanceof DragSession) {
                ((DragSession) localState).recordGridPoint(gx, gy);
            }
        }

        private boolean handleDropOnGrid(float gx, float gy, DesktopShortcutItem targetItem, DragEvent event) {
            int[] slot = gridCoordsToSlot(gx, gy);
            View slotView = findViewAtSlot(slot[0], slot[1]);
            DesktopShortcutItem resolvedTarget = targetItem;
            if (resolvedTarget == null && slotView != null && slotView.getTag() instanceof DesktopShortcutItem) {
                resolvedTarget = (DesktopShortcutItem) slotView.getTag();
            }
            return handleDropOnSlot(slot[0], slot[1], resolvedTarget, gx, gy, event);
        }

        private boolean handleDropOnSlot(
                int col,
                int row,
                DesktopShortcutItem targetItem,
                float gx,
                float gy,
                DragEvent event) {
            final Context ctx = getContext();
            Object local = event.getLocalState();

            if (local instanceof DragSession) {
                final DragSession session = (DragSession) local;
                session.recordGridPoint(gx, gy);
                session.handledDrop = true;
                float stationaryLimit = Math.max(ViewConfiguration.get(ctx).getScaledTouchSlop(), dpToPx(ctx, 10)) * 2.0f;
                if (session.openMenuIfStationary
                        && session.maxDistSq <= (stationaryLimit * stationaryLimit)
                        && (targetItem == null || session.item.storageKey.equals(targetItem.storageKey))) {
                    post(new Runnable() {
                        @Override
                        public void run() {
                            if (session.sourceCell != null && session.sourceCell.isAttachedToWindow()) {
                                if (!mSelectedKeys.contains(session.item.storageKey)) {
                                    selectSingle(session.item.storageKey);
                                }
                                List<DesktopShortcutItem> selected = getSelectedItems();
                                if (selected.isEmpty()) selected = Collections.singletonList(session.item);
                                showSelectionContextMenu(ctx, session.sourceCell, selected);
                            }
                        }
                    });
                    return true;
                }

                int myDisplayId = getViewDisplayId(this);
                File myDir = isFileBasedDesktop(ctx) ? getDesktopDirectory(ctx) : null;
                String myFolderPath = myDir != null
                        ? ModConfig.normalizeDesktopFolderPath(myDir.getAbsolutePath()) : "";
                boolean crossDisplayDifferentFolder = (session.sourceDisplayId != myDisplayId)
                        && (!isFileBasedDesktop(ctx) || !myFolderPath.equals(session.sourceFolderPath));
                if (crossDisplayDifferentFolder) {
                    handleCrossDisplayDragDrop(ctx, session, col, row, targetItem);
                    return true;
                }

                if (targetItem != null && targetItem.isDirectory && targetItem.backingFile != null
                        && !session.draggedKeys.contains(targetItem.storageKey)) {
                    final List<DesktopShortcutItem> movable = collectMovableFileItemsForFolder(
                            session.draggedKeys, targetItem.backingFile);
                    if (!movable.isEmpty()) {
                        final File destDir = targetItem.backingFile;
                        moveDesktopItemsIntoFolderAsync(ctx, movable, destDir);
                        return true;
                    }
                }

                boolean freePlacement = isFreePlacementDesktop(ctx);
                if (session.draggedKeys.size() > 1) {
                    if (freePlacement) {
                        int[] anchorOld = session.startSlots.get(session.item.storageKey);
                        if (anchorOld == null) anchorOld = mSlotMap.get(session.sourceCell);
                        if (anchorOld != null) {
                            int dCol = col - anchorOld[0];
                            int dRow = row - anchorOld[1];
                            if (dCol != 0 || dRow != 0) {
                                moveMultipleSlots(ctx, session.draggedKeys, dCol, dRow);
                                rebuildGrid();
                            }
                        }
                    } else {
                        String targetKey = (targetItem != null && !session.draggedKeys.contains(targetItem.storageKey))
                                ? targetItem.storageKey : null;
                        moveMultipleShortcuts(ctx, session.draggedKeys, targetKey);
                        rebuildGrid();
                    }
                    return true;
                }

                if (freePlacement) {
                    assignOrSwapSlot(ctx, session.item.storageKey, col, row);
                    rebuildGrid();
                    return true;
                }
                if (targetItem != null && !session.item.storageKey.equals(targetItem.storageKey)) {
                    moveShortcut(ctx, session.item.storageKey, targetItem.storageKey);
                    rebuildGrid();
                } else if (targetItem == null) {
                    moveShortcut(ctx, session.item.storageKey, null);
                    rebuildGrid();
                }
                return true;
            }

            // External drop from One UI Home App Drawer / OverlayApps / Finder / OpenFolder
            boolean freePlacement = isFreePlacementDesktop(ctx);
            return handleExternalDragDrop(ctx, event, col, row, targetItem, freePlacement);
        }

        private void finishDragSession(DragEvent event) {
            for (View cv : mCellViews) {
                cv.setAlpha(1.0f);
                restoreCellBackground(cv);
            }
            Object local = event.getLocalState();
            if (local instanceof DragSession) {
                final DragSession session = (DragSession) local;
                if (session.dragEndedHandled) return;
                session.dragEndedHandled = true;
                if (session.externalFileDrag && !session.handledDrop && event.getResult()) {
                    scheduleExternalMoveCleanupIfCopiedByMyFiles(getContext(), session);
                }
                if (session.openMenuIfStationary && !session.handledDrop && !event.getResult()) {
                    Context ctx = getContext();
                    float stationaryLimit = Math.max(ViewConfiguration.get(ctx).getScaledTouchSlop(), dpToPx(ctx, 10)) * 2.0f;
                    if (session.maxDistSq <= (stationaryLimit * stationaryLimit)) {
                        post(new Runnable() {
                            @Override
                            public void run() {
                                if (session.sourceCell != null && session.sourceCell.isAttachedToWindow()) {
                                    if (!mSelectedKeys.contains(session.item.storageKey)) {
                                        selectSingle(session.item.storageKey);
                                    }
                                    List<DesktopShortcutItem> selected = getSelectedItems();
                                    if (selected.isEmpty()) selected = Collections.singletonList(session.item);
                                    showSelectionContextMenu(getContext(), session.sourceCell, selected);
                                }
                            }
                        });
                    }
                }
            } else {
                sLastHoneyDragInfo = null;
            }
        }

        /**
         * Samsung My Files handles external drops as Copy (menu_type=10). When Desktop items
         * are accepted externally while My Files is active and verified new copies appear outside
         * the Desktop directory, convert the operation into a Move by removing the source items.
         */
        private void handleCrossDisplayDragDrop(
                final Context ctx,
                final DragSession session,
                final int targetCol,
                final int targetRow,
                final DesktopShortcutItem targetItem) {
            if (!isFileBasedDesktop(ctx)) {
                Toast.makeText(ctx, "Enable File-Based Desktop to drag between screens", Toast.LENGTH_SHORT).show();
                return;
            }
            final boolean intoFolder = targetItem != null && targetItem.isDirectory && targetItem.backingFile != null;
            final File destDir = intoFolder ? targetItem.backingFile : getDesktopDirectory(ctx);
            if (destDir == null || !destDir.isDirectory()) return;
            final List<DesktopShortcutItem> items = new ArrayList<DesktopShortcutItem>();
            for (DesktopShortcutItem di : session.draggedItems) {
                if (di != null && di.backingFile != null && di.backingFile.exists()) {
                    if (!di.isDirectory || !DesktopFileOps.isSameOrSubDirectory(di.backingFile, destDir)) {
                        items.add(di);
                    }
                }
            }
            if (items.isEmpty()) return;
            final boolean freePlacement = isFreePlacementDesktop(ctx);
            sFileOpExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    final List<String> newKeys = new ArrayList<String>();
                    final List<String> scanPaths = new ArrayList<String>();
                    for (DesktopShortcutItem di : items) {
                        File src = di.backingFile;
                        File dest = DesktopFileOps.uniqueChildFile(destDir, src.getName());
                        if (DesktopFileOps.moveFileOrDirectory(src, dest)) {
                            scanPaths.add(src.getAbsolutePath());
                            scanPaths.add(dest.getAbsolutePath());
                            if (!intoFolder) {
                                newKeys.add(FILE_ENTRY_PREFIX + dest.getName());
                            }
                        }
                    }
                    if (!scanPaths.isEmpty()) {
                        DesktopFileOps.notifyMediaScannerPaths(ctx, scanPaths);
                    }
                    mUiHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!intoFolder && !newKeys.isEmpty()) {
                                placeNewKeysOnDesktop(ctx, newKeys, targetCol, targetRow, targetItem, freePlacement);
                            }
                            syncDesktopVisibilityOnMainThread(true);
                        }
                    });
                }
            });
        }

        private void scheduleExternalMoveCleanupIfCopiedByMyFiles(final Context ctx, final DragSession session) {
            if (ctx == null || session == null || session.draggedItems == null || session.draggedItems.isEmpty()) {
                return;
            }
            if (!isMyFilesTopTask(ctx)) return;
            final File desktopDir = getDesktopDirectory(ctx);
            if (desktopDir == null) return;
            final String desktopPath = desktopDir.getAbsolutePath();

            // External drags only include regular files (buildExternalDragClipData skips directories);
            // never include directories in cleanup candidates.
            final List<DesktopShortcutItem> candidates = new ArrayList<>();
            final Map<String, Long> expectedSizes = new HashMap<>();
            for (DesktopShortcutItem di : session.draggedItems) {
                if (di == null || di.isDirectory || di.backingFile == null || !di.backingFile.isFile()) continue;
                candidates.add(di);
                expectedSizes.put(di.storageKey, di.backingFile.length());
            }
            if (candidates.isEmpty()) return;

            final long minEpochSec = session.dragStartEpochSec;
            sExternalMoveExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    final List<DesktopShortcutItem> pending = new ArrayList<>(candidates);
                    final List<DesktopShortcutItem> verified = new ArrayList<>();
                    final long[] pollDelaysMs = new long[]{150L, 250L, 400L, 600L, 800L, 1200L, 1600L, 2000L, 2500L};

                    final long startMs = SystemClock.uptimeMillis();
                    final long maxWaitNoProgressMs = 25000L;
                    final long deadlineMs = startMs + 60000L;
                    int step = 0;
                    while (!pending.isEmpty()) {
                        long waitMs = (step < pollDelaysMs.length) ? pollDelaysMs[step++] : 1500L;
                        try {
                            Thread.sleep(waitMs);
                        } catch (InterruptedException ignored) {
                            break;
                        }

                        boolean[] inProgressOut = new boolean[1];
                        Iterator<DesktopShortcutItem> it = pending.iterator();
                        while (it.hasNext()) {
                            DesktopShortcutItem item = it.next();
                            if (!item.backingFile.exists()) {
                                it.remove();
                                continue;
                            }
                            long expectedSize = expectedSizes.containsKey(item.storageKey)
                                    ? expectedSizes.get(item.storageKey) : -1L;
                            if (findVerifiedExternalCopy(
                                    ctx, item.backingFile, false, expectedSize, 0,
                                    minEpochSec, desktopPath, inProgressOut)) {
                                verified.add(item);
                                it.remove();
                            }
                        }

                        if (!verified.isEmpty()) {
                            final List<String> keysToRemove = new ArrayList<>();
                            final List<String> scanPaths = new ArrayList<>();
                            for (DesktopShortcutItem di : verified) {
                                if (di.backingFile != null && di.backingFile.exists()
                                        && DesktopFileOps.isStrictChildOf(di.backingFile, desktopDir)) {
                                    if (DesktopFileOps.deleteRecursive(di.backingFile)) {
                                        keysToRemove.add(di.storageKey);
                                        scanPaths.add(di.backingFile.getAbsolutePath());
                                    }
                                }
                            }
                            verified.clear();
                            if (!keysToRemove.isEmpty()) {
                                removeDesktopKeysWithoutDeletingFiles(ctx, keysToRemove);
                            }
                            if (!scanPaths.isEmpty()) {
                                DesktopFileOps.notifyMediaScannerPaths(ctx, scanPaths);
                            }
                            if (!keysToRemove.isEmpty()) {
                                mUiHandler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (isAttachedToWindow()) {
                                            rebuildGridAsync();
                                        }
                                    }
                                });
                            }
                        }

                        if (pending.isEmpty()) break;
                        long nowMs = SystemClock.uptimeMillis();
                        if (nowMs >= deadlineMs) {
                            break;
                        }
                        if (step >= pollDelaysMs.length && !inProgressOut[0]) {
                            if (!isMyFilesTopTask(ctx) || (nowMs - startMs) >= maxWaitNoProgressMs) {
                                break;
                            }
                        }
                    }
                }
            });
        }

        private boolean handleExternalDragDrop(
                Context ctx,
                DragEvent event,
                int targetCol,
                int targetRow,
                DesktopShortcutItem targetItem,
                boolean freePlacement) {
            Object dragInfo = extractHoneyDragInfo(event);
            boolean anyAdded = false;
            int colCursor = targetCol;
            int rowCursor = targetRow;
            int maxCols = Math.max(1, mCurrentCols);

            if (dragInfo != null) {
                try {
                    Object dragItemsObj = XposedHelpers.callMethod(dragInfo, "getDragItems");
                    if (dragItemsObj instanceof List<?>) {
                        List<?> dragItems = (List<?>) dragItemsObj;
                        for (Object dragItem : dragItems) {
                            if (dragItem == null) continue;
                            try {
                                Object viewObj = XposedHelpers.callMethod(dragItem, "getView");
                                if (viewObj instanceof View) {
                                    final View srcView = (View) viewObj;
                                    srcView.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            srcView.setVisibility(View.VISIBLE);
                                            srcView.setAlpha(1.0f);
                                        }
                                    });
                                }
                            } catch (Throwable ignored) {}

                            Object baseItem = null;
                            try {
                                baseItem = XposedHelpers.callMethod(dragItem, "getItem");
                            } catch (Throwable ignored) {}
                            if (baseItem != null) {
                                String addedKey = addOrUpdateBaseItem(
                                        ctx,
                                        baseItem,
                                        freePlacement ? colCursor : null,
                                        freePlacement ? rowCursor : null,
                                        dragItems.size() == 1,
                                        false);
                                if (addedKey != null) {
                                    anyAdded = true;
                                    if (!freePlacement && targetItem != null && !addedKey.equals(targetItem.storageKey)) {
                                        moveShortcut(ctx, addedKey, targetItem.storageKey);
                                    }
                                    colCursor++;
                                    if (colCursor >= maxCols) {
                                        colCursor = 0;
                                        rowCursor++;
                                    }
                                }
                            }
                        }
                    }
                    if (anyAdded) {
                        try {
                            Object cb = XposedHelpers.callMethod(dragInfo, "getSuccessCallback");
                            if (cb != null) XposedHelpers.callMethod(cb, "invoke");
                        } catch (Throwable ignored) {}
                    }
                } catch (Throwable t) {
                    XposedBridge.log(ModConfig.TAG + ": handleExternalDragDrop(DragInfo) error: " + t);
                }
                sLastHoneyDragInfo = null;
                if (anyAdded) {
                    rebuildGrid();
                    return true;
                }
            }

            // Fallback: inspect ClipData intents (OverlayApps / add_icon_other_window) and file/folder URIs (My Files, etc.)
            // External file/folder drop (e.g. Samsung My Files, Gallery, Chrome, file managers) FIRST
            // so file URIs aren't hijacked by helper shortcut intents bundled in the same ClipData.
            ClipData clip = event.getClipData();
            if (clip != null) {
                if (handleExternalFileDrop(ctx, event, targetCol, targetRow, targetItem, freePlacement)) {
                    return true;
                }

                for (int i = 0; i < clip.getItemCount(); i++) {
                    ClipData.Item ci = clip.getItemAt(i);
                    if (ci == null) continue;
                    Intent clipIntent = ci.getIntent();
                    if (clipIntent != null) {
                        String addedKey = addClipIntentToWorkspace(
                                ctx,
                                clipIntent,
                                freePlacement ? colCursor : null,
                                freePlacement ? rowCursor : null);
                        if (addedKey != null) {
                            anyAdded = true;
                            if (!freePlacement && targetItem != null && !addedKey.equals(targetItem.storageKey)) {
                                moveShortcut(ctx, addedKey, targetItem.storageKey);
                            }
                            colCursor++;
                            if (colCursor >= maxCols) {
                                colCursor = 0;
                                rowCursor++;
                            }
                        }
                    }
                }
                if (anyAdded) {
                    rebuildGrid();
                    return true;
                }
            }
            return false;
        }

        private List<DesktopShortcutItem> collectMovableFileItemsForFolder(List<String> keys, File destDir) {
            List<DesktopShortcutItem> out = new ArrayList<>();
            if (keys == null || destDir == null || !destDir.isDirectory()) return out;
            for (String k : keys) {
                View cell = findCellByKey(k);
                if (cell == null || !(cell.getTag() instanceof DesktopShortcutItem)) continue;
                DesktopShortcutItem di = (DesktopShortcutItem) cell.getTag();
                if (di.backingFile == null || !di.backingFile.exists()) continue;
                if (di.backingFile.equals(destDir)) continue;
                if (di.isDirectory && DesktopFileOps.isSameOrSubDirectory(di.backingFile, destDir)) continue;
                out.add(di);
            }
            return out;
        }

        private void moveDesktopItemsIntoFolderAsync(
                final Context ctx, final List<DesktopShortcutItem> items, final File destDir) {
            if (ctx == null || items == null || items.isEmpty() || destDir == null || !destDir.isDirectory()) {
                return;
            }
            sFileOpExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    int moved = 0;
                    List<String> movedKeys = new ArrayList<>();
                    List<String> scanPaths = new ArrayList<>();
                    for (DesktopShortcutItem item : items) {
                        File src = item.backingFile;
                        if (src == null || !src.exists()) continue;
                        File dest = DesktopFileOps.uniqueChildFile(destDir, src.getName());
                        if (DesktopFileOps.moveFileOrDirectory(src, dest)) {
                            moved++;
                            movedKeys.add(item.storageKey);
                            scanPaths.add(src.getAbsolutePath());
                            scanPaths.add(dest.getAbsolutePath());
                        }
                    }
                    if (!movedKeys.isEmpty()) {
                        removeDesktopKeysWithoutDeletingFiles(ctx, movedKeys);
                        DesktopFileOps.notifyMediaScannerPaths(ctx, scanPaths);
                    }
                    final int finalMoved = moved;
                    mUiHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (finalMoved > 0) {
                                clearSelection();
                                rebuildGridAsync();
                                mUiHandler.removeCallbacks(mDebouncedFileRefresh);
                            } else {
                                Toast.makeText(ctx, "Could not move into folder", Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                }
            });
        }

        private static boolean isSupportedDropUriScheme(Uri uri) {
            if (uri == null) return false;
            String scheme = uri.getScheme();
            return "content".equalsIgnoreCase(scheme) || "file".equalsIgnoreCase(scheme);
        }

        private boolean handleExternalFileDrop(
                final Context ctx,
                DragEvent event,
                final int targetCol,
                final int targetRow,
                final DesktopShortcutItem targetItem,
                final boolean freePlacement) {
            ClipData clip = event != null ? event.getClipData() : null;
            if (clip == null) return false;

            boolean hasFilePayload = false;
            final List<Uri> uris = new ArrayList<>();
            final List<File> textFiles = new ArrayList<>();

            for (int i = 0; i < clip.getItemCount(); i++) {
                ClipData.Item ci = clip.getItemAt(i);
                if (ci == null) continue;
                Uri u = ci.getUri();
                if (isSupportedDropUriScheme(u)) {
                    uris.add(u);
                    hasFilePayload = true;
                    continue;
                }
                Intent intent = ci.getIntent();
                if (intent != null) {
                    Uri intentData = intent.getData();
                    if (isSupportedDropUriScheme(intentData)) {
                        uris.add(intentData);
                        hasFilePayload = true;
                    }
                    try {
                        Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                        if (isSupportedDropUriScheme(stream)) {
                            uris.add(stream);
                            hasFilePayload = true;
                        }
                    } catch (Throwable ignored) {}
                    try {
                        ArrayList<Uri> streams = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                        if (streams != null) {
                            for (Uri s : streams) {
                                if (isSupportedDropUriScheme(s)) {
                                    uris.add(s);
                                    hasFilePayload = true;
                                }
                            }
                        }
                    } catch (Throwable ignored) {}
                    continue;
                }
                File tf = resolveLocalFileFromText(ci.getText());
                if (tf != null) {
                    textFiles.add(tf);
                    hasFilePayload = true;
                }
            }

            // Fallback: check ClipDescription PersistableBundle extras for Samsung My Files paths
            if (uris.isEmpty() && textFiles.isEmpty() && clip.getDescription() != null) {
                PersistableBundle extras = clip.getDescription().getExtras();
                if (extras != null) {
                    for (String k : new String[]{"path", "src_file_path", "FILE_PATH", "file_path", "secdndfilepath"}) {
                        try {
                            String p = extras.getString(k);
                            File f = resolveLocalFileFromText(p);
                            if (f != null) {
                                textFiles.add(f);
                                hasFilePayload = true;
                            }
                            String[] arr = extras.getStringArray(k);
                            if (arr != null) {
                                for (String ap : arr) {
                                    File af = resolveLocalFileFromText(ap);
                                    if (af != null) {
                                        textFiles.add(af);
                                        hasFilePayload = true;
                                    }
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            }

            if (!hasFilePayload) return false;

            final boolean droppingIntoFolder = (targetItem != null && targetItem.isDirectory && targetItem.backingFile != null);
            if (!droppingIntoFolder && !isFileBasedDesktop(ctx)) {
                Toast.makeText(ctx, "Enable File-Based Desktop in DeX+ Settings to drop files", Toast.LENGTH_SHORT).show();
                return false;
            }

            final File destDir = droppingIntoFolder ? targetItem.backingFile : getDesktopDirectory(ctx);
            if (destDir == null || !destDir.isDirectory()) return false;

            DragAndDropPermissions acquiredPerms = null;
            try {
                Activity act = unwrapActivity(ctx);
                if (act != null) {
                    acquiredPerms = act.requestDragAndDropPermissions(event);
                }
            } catch (Throwable ignored) {}
            final DragAndDropPermissions dndPerms = acquiredPerms;

            sFileOpExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    int handledCount = 0;
                    final List<String> newKeys = new ArrayList<>();
                    final List<String> scanPaths = new ArrayList<>();
                    try {
                        for (Uri uri : uris) {
                            File srcFile = resolveLocalFileFromUri(ctx, uri);
                            if (srcFile != null && srcFile.exists()) {
                                if (srcFile.getParentFile() != null && srcFile.getParentFile().equals(destDir)) {
                                    continue;
                                }
                                if (srcFile.isDirectory() && DesktopFileOps.isSameOrSubDirectory(srcFile, destDir)) {
                                    continue;
                                }
                                File destFile = DesktopFileOps.uniqueChildFile(destDir, srcFile.getName());
                                if (DesktopFileOps.moveFileOrDirectory(srcFile, destFile)) {
                                    handledCount++;
                                    scanPaths.add(srcFile.getAbsolutePath());
                                    scanPaths.add(destFile.getAbsolutePath());
                                    if (!droppingIntoFolder) {
                                        newKeys.add(FILE_ENTRY_PREFIX + destFile.getName());
                                    }
                                }
                            } else {
                                File copied = copyUriToDestination(ctx, uri, destDir);
                                if (copied != null) {
                                    handledCount++;
                                    scanPaths.add(copied.getAbsolutePath());
                                    if (!droppingIntoFolder) {
                                        newKeys.add(FILE_ENTRY_PREFIX + copied.getName());
                                    }
                                }
                            }
                        }

                        for (File srcFile : textFiles) {
                            if (srcFile == null || !srcFile.exists()) continue;
                            if (srcFile.getParentFile() != null && srcFile.getParentFile().equals(destDir)) continue;
                            if (srcFile.isDirectory() && DesktopFileOps.isSameOrSubDirectory(srcFile, destDir)) continue;
                            File destFile = DesktopFileOps.uniqueChildFile(destDir, srcFile.getName());
                            if (DesktopFileOps.moveFileOrDirectory(srcFile, destFile)) {
                                handledCount++;
                                scanPaths.add(srcFile.getAbsolutePath());
                                scanPaths.add(destFile.getAbsolutePath());
                                if (!droppingIntoFolder) {
                                    newKeys.add(FILE_ENTRY_PREFIX + destFile.getName());
                                }
                            }
                        }
                    } finally {
                        if (dndPerms != null) {
                            try {
                                dndPerms.release();
                            } catch (Throwable ignored) {}
                        }
                    }

                    if (handledCount <= 0) return;

                    if (!scanPaths.isEmpty()) {
                        DesktopFileOps.notifyMediaScannerPaths(ctx, scanPaths);
                    }

                    mUiHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!droppingIntoFolder && !newKeys.isEmpty()) {
                                placeNewKeysOnDesktop(ctx, newKeys, targetCol, targetRow, targetItem, freePlacement);
                            }
                            if (isAttachedToWindow()) {
                                rebuildGridAsync();
                                if (!droppingIntoFolder && !newKeys.isEmpty()) {
                                    mSelectedKeys.clear();
                                    mSelectedKeys.addAll(newKeys);
                                    mSelectionAnchorKey = newKeys.get(0);
                                    refreshSelectionVisuals();
                                }
                                mUiHandler.removeCallbacks(mDebouncedFileRefresh);
                            }
                        }
                    });
                }
            });
            return true;
        }

        private void placeNewKeysOnDesktop(
                Context ctx,
                List<String> newKeys,
                int targetCol,
                int targetRow,
                DesktopShortcutItem targetItem,
                boolean freePlacement) {
            if (newKeys == null || newKeys.isEmpty()) return;
            List<String> order = readSavedKeyOrder(ctx);
            for (String k : newKeys) {
                if (!order.contains(k)) {
                    order.add(k);
                }
            }
            saveShortcutList(ctx, new LinkedHashSet<>(order));

            if (freePlacement) {
                Map<String, int[]> positions = loadShortcutPositions(ctx);
                Set<Long> occupied = new HashSet<>();
                for (View cv : mCellViews) {
                    int[] pos = mSlotMap.get(cv);
                    if (pos != null) {
                        occupied.add((((long) pos[1]) << 32) | (pos[0] & 0xFFFFFFFFL));
                    }
                }
                int cols = Math.max(1, mCurrentCols);
                int colCursor = targetCol >= 0 ? Math.max(0, Math.min(cols - 1, targetCol)) : 0;
                int rowCursor = Math.max(0, targetRow);
                for (String k : newKeys) {
                    while (occupied.contains((((long) rowCursor) << 32) | (colCursor & 0xFFFFFFFFL))) {
                        colCursor++;
                        if (colCursor >= cols) {
                            colCursor = 0;
                            rowCursor++;
                        }
                    }
                    positions.put(k, new int[]{colCursor, rowCursor});
                    occupied.add((((long) rowCursor) << 32) | (colCursor & 0xFFFFFFFFL));
                }
                saveShortcutPositions(ctx, positions);
            } else if (targetItem != null) {
                moveMultipleShortcuts(ctx, newKeys, targetItem.storageKey);
            }
        }

        private void setDropHighlight(View target) {
            if (mHighlightedDropCell == target) return;
            clearDropHighlight();
            mHighlightedDropCell = target;
            if (target != null) {
                GradientDrawable dropBg = new GradientDrawable();
                dropBg.setColor(Color.argb(72, 56, 189, 248));
                dropBg.setCornerRadius(dpToPx(getContext(), 10));
                dropBg.setStroke(dpToPx(getContext(), 2), Color.argb(220, 125, 211, 252));
                target.setBackground(dropBg);
            }
        }

        private void clearDropHighlight() {
            View prev = mHighlightedDropCell;
            mHighlightedDropCell = null;
            if (prev != null) {
                restoreCellBackground(prev);
            }
        }

        private void restoreCellBackground(View cell) {
            if (cell == null) return;
            if (cell.getTag() instanceof DesktopShortcutItem
                    && mSelectedKeys.contains(((DesktopShortcutItem) cell.getTag()).storageKey)) {
                applySelectedBackground(cell);
            } else {
                cell.setBackground(null);
            }
        }

        private void applySelectedBackground(View cell) {
            GradientDrawable selBg = new GradientDrawable();
            selBg.setColor(Color.argb(68, 59, 130, 246));
            selBg.setCornerRadius(dpToPx(getContext(), 10));
            selBg.setStroke(dpToPx(getContext(), 1), Color.argb(175, 147, 197, 253));
            cell.setBackground(selBg);
        }

        private void refreshSelectionVisuals() {
            for (View cell : mCellViews) {
                if (cell == mHighlightedDropCell) continue;
                restoreCellBackground(cell);
            }
        }

        private void selectSingle(String storageKey) {
            mSelectedKeys.clear();
            if (storageKey != null) {
                mSelectedKeys.add(storageKey);
                mSelectionAnchorKey = storageKey;
            } else {
                mSelectionAnchorKey = null;
            }
            refreshSelectionVisuals();
        }

        private void toggleSelection(String storageKey) {
            if (storageKey == null) return;
            if (mSelectedKeys.contains(storageKey)) {
                mSelectedKeys.remove(storageKey);
            } else {
                mSelectedKeys.add(storageKey);
            }
            mSelectionAnchorKey = storageKey;
            refreshSelectionVisuals();
        }

        private void selectRangeTo(String targetKey, boolean additive) {
            if (targetKey == null) return;
            List<View> ordered = getVisuallyOrderedCells();
            int targetIdx = -1;
            int anchorIdx = -1;
            for (int i = 0; i < ordered.size(); i++) {
                DesktopShortcutItem item = (DesktopShortcutItem) ordered.get(i).getTag();
                if (item.storageKey.equals(targetKey)) targetIdx = i;
                if (mSelectionAnchorKey != null && item.storageKey.equals(mSelectionAnchorKey)) anchorIdx = i;
            }
            if (targetIdx < 0) return;
            if (anchorIdx < 0) {
                anchorIdx = targetIdx;
                mSelectionAnchorKey = targetKey;
            }
            if (!additive) {
                mSelectedKeys.clear();
            }
            int from = Math.min(anchorIdx, targetIdx);
            int to = Math.max(anchorIdx, targetIdx);
            for (int i = from; i <= to; i++) {
                DesktopShortcutItem item = (DesktopShortcutItem) ordered.get(i).getTag();
                mSelectedKeys.add(item.storageKey);
            }
            refreshSelectionVisuals();
        }

        private void selectAllItems() {
            mSelectedKeys.clear();
            for (View cell : getVisuallyOrderedCells()) {
                DesktopShortcutItem item = (DesktopShortcutItem) cell.getTag();
                mSelectedKeys.add(item.storageKey);
                if (mSelectionAnchorKey == null) {
                    mSelectionAnchorKey = item.storageKey;
                }
            }
            refreshSelectionVisuals();
        }

        private void clearSelection() {
            if (mSelectedKeys.isEmpty() && mSelectionAnchorKey == null) return;
            mSelectedKeys.clear();
            mSelectionAnchorKey = null;
            refreshSelectionVisuals();
        }

        private List<View> getVisuallyOrderedCells() {
            List<View> ordered = new ArrayList<>();
            for (View cell : mCellViews) {
                if (cell.getTag() instanceof DesktopShortcutItem) {
                    ordered.add(cell);
                }
            }
            Collections.sort(ordered, new Comparator<View>() {
                @Override
                public int compare(View a, View b) {
                    int[] pa = mSlotMap.get(a);
                    int[] pb = mSlotMap.get(b);
                    int ca = pa != null ? pa[0] : 0;
                    int cb = pb != null ? pb[0] : 0;
                    if (ca != cb) return Integer.compare(ca, cb);
                    int ra = pa != null ? pa[1] : 0;
                    int rb = pb != null ? pb[1] : 0;
                    return Integer.compare(ra, rb);
                }
            });
            return ordered;
        }

        private List<DesktopShortcutItem> getSelectedItems() {
            List<DesktopShortcutItem> list = new ArrayList<>();
            for (View cell : getVisuallyOrderedCells()) {
                DesktopShortcutItem item = (DesktopShortcutItem) cell.getTag();
                if (mSelectedKeys.contains(item.storageKey)) {
                    list.add(item);
                }
            }
            return list;
        }

        private View getFirstSelectedCell() {
            for (View cell : getVisuallyOrderedCells()) {
                DesktopShortcutItem item = (DesktopShortcutItem) cell.getTag();
                if (mSelectedKeys.contains(item.storageKey)) {
                    return cell;
                }
            }
            return null;
        }

        private void launchItems(Context context, List<DesktopShortcutItem> items, boolean freeform) {
            if (items == null || items.isEmpty()) return;
            int count = Math.min(items.size(), 6);
            for (int i = 0; i < count; i++) {
                launchShortcut(context, items.get(i), freeform);
            }
        }

        private void confirmAndDeleteOrRemoveSelection(
                final Context context,
                final List<DesktopShortcutItem> items,
                boolean confirmShortcutRemoval) {
            if (items == null || items.isEmpty()) return;
            boolean hasRealFiles = false;
            int folderCount = 0;
            int fileCount = 0;
            for (DesktopShortcutItem item : items) {
                if (item.isFileEntry && item.backingFile != null) {
                    hasRealFiles = true;
                    if (item.isDirectory) folderCount++;
                    else fileCount++;
                }
            }
            if (!hasRealFiles && !confirmShortcutRemoval) {
                performRemoveItemsAsync(context, items);
                return;
            }

            String title = hasRealFiles ? "Confirm Delete" : "Remove from Desktop";
            String positive = hasRealFiles ? "Delete" : "Remove";
            String msg;
            if (!hasRealFiles) {
                if (items.size() == 1) {
                    msg = "Remove \"" + items.get(0).label + "\" from desktop?";
                } else {
                    msg = "Remove " + items.size() + " selected shortcuts from desktop?";
                }
            } else if (items.size() == 1) {
                DesktopShortcutItem single = items.get(0);
                msg = (single.isDirectory ? "Permanently delete folder \"" : "Permanently delete \"")
                        + single.label + "\" and "
                        + (single.isDirectory ? "all of its contents" : "this file")
                        + " from storage?";
            } else {
                msg = "Permanently delete " + items.size() + " selected items"
                        + (folderCount > 0 ? " (" + folderCount + " folder(s), " + fileCount + " file(s))" : "")
                        + " from disk?";
            }

            AlertDialog.Builder builder = new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(title)
                    .setMessage(msg)
                    .setPositiveButton(positive, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            performRemoveItemsAsync(context, items);
                        }
                    })
                    .setNegativeButton("Cancel", null);
            showDesktopDialog(context, builder);
        }

        private void performRemoveItemsAsync(final Context context, final List<DesktopShortcutItem> items) {
            final List<DesktopShortcutItem> copy = new ArrayList<DesktopShortcutItem>(items);
            clearSelection();
            sFileOpExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    for (DesktopShortcutItem item : copy) {
                        removeShortcutFromDesktop(context, item.storageKey);
                    }
                    mUiHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isAttachedToWindow()) {
                                rebuildGridAsync();
                            }
                        }
                    });
                }
            });
        }

        private boolean hasDesktopClipboardFiles() {
            synchronized (sClipboardFiles) {
                for (File f : sClipboardFiles) {
                    if (f != null && f.exists()) return true;
                }
            }
            return false;
        }

        private void copyOrCutItemsToClipboard(
                Context context, List<DesktopShortcutItem> items, boolean cut) {
            List<File> files = new ArrayList<File>();
            List<String> keys = new ArrayList<String>();
            for (DesktopShortcutItem it : items) {
                if (it != null && it.backingFile != null && it.backingFile.exists()) {
                    files.add(it.backingFile);
                    keys.add(it.storageKey);
                }
            }
            if (files.isEmpty()) return;
            synchronized (sClipboardFiles) {
                sClipboardFiles.clear();
                sClipboardSourceKeys.clear();
                sClipboardFiles.addAll(files);
                sClipboardSourceKeys.addAll(keys);
                sClipboardCut = cut;
            }
            Toast.makeText(context,
                    (cut ? "Cut " : "Copied ") + files.size()
                            + (files.size() == 1 ? " item" : " items"),
                    Toast.LENGTH_SHORT).show();
        }

        private void pasteClipboardToDesktop(
                final Context context, final int targetCol, final int targetRow) {
            if (!isFileBasedDesktop(context)) return;
            final File destDir = getDesktopDirectory(context);
            if (destDir == null || !destDir.isDirectory()) return;
            final List<File> files;
            final List<String> srcKeys;
            final boolean cut;
            synchronized (sClipboardFiles) {
                files = new ArrayList<File>(sClipboardFiles);
                srcKeys = new ArrayList<String>(sClipboardSourceKeys);
                cut = sClipboardCut;
                if (cut) {
                    sClipboardFiles.clear();
                    sClipboardSourceKeys.clear();
                    sClipboardCut = false;
                }
            }
            if (files.isEmpty()) return;
            final boolean freePlacement = isFreePlacementDesktop(context);
            sFileOpExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    final List<String> newKeys = new ArrayList<String>();
                    final List<String> scanPaths = new ArrayList<String>();
                    final List<String> removedKeys = new ArrayList<String>();
                    for (int i = 0; i < files.size(); i++) {
                        File src = files.get(i);
                        if (src == null || !src.exists()) continue;
                        if (src.isDirectory() && DesktopFileOps.isSameOrSubDirectory(src, destDir)) continue;
                        File dest = DesktopFileOps.uniqueChildFile(destDir, src.getName());
                        boolean ok;
                        if (cut) {
                            if (src.getParentFile() != null && src.getParentFile().equals(destDir)) {
                                continue;
                            }
                            ok = DesktopFileOps.moveFileOrDirectory(src, dest);
                            if (ok && i < srcKeys.size()) {
                                removedKeys.add(srcKeys.get(i));
                                scanPaths.add(src.getAbsolutePath());
                            }
                        } else {
                            ok = DesktopFileOps.copyFileOrDirectory(src, dest);
                        }
                        if (ok) {
                            scanPaths.add(dest.getAbsolutePath());
                            newKeys.add(FILE_ENTRY_PREFIX + dest.getName());
                        }
                    }
                    if (!removedKeys.isEmpty()) {
                        removeDesktopKeysWithoutDeletingFiles(context, removedKeys);
                    }
                    if (!scanPaths.isEmpty()) {
                        DesktopFileOps.notifyMediaScannerPaths(context, scanPaths);
                    }
                    mUiHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!newKeys.isEmpty()) {
                                placeNewKeysOnDesktop(context, newKeys, targetCol, targetRow, null, freePlacement);
                                rebuildGridAsync();
                                mSelectedKeys.clear();
                                mSelectedKeys.addAll(newKeys);
                                mSelectionAnchorKey = newKeys.get(0);
                                refreshSelectionVisuals();
                                mUiHandler.removeCallbacks(mDebouncedFileRefresh);
                            }
                        }
                    });
                }
            });
        }

        private void extractDesktopZip(final Context context, final File archive) {
            final File desktop = getDesktopDirectory(context);
            final boolean freePlacement = isFreePlacementDesktop(context);
            Toast.makeText(context, "Extracting " + archive.getName(), Toast.LENGTH_SHORT).show();
            sFileOpExecutor.execute(() -> {
                final File folder;
                try {
                    folder = DesktopZip.extract(archive, desktop);
                } catch (Exception e) {
                    XposedBridge.log(ModConfig.TAG + ": ZIP extraction failed: " + e);
                    mUiHandler.post(() -> Toast.makeText(context,
                            "Could not extract " + archive.getName(), Toast.LENGTH_LONG).show());
                    return;
                }
                DesktopFileOps.notifyMediaScannerPaths(context, Collections.singletonList(folder.getAbsolutePath()));
                mUiHandler.post(() -> {
                    if (isFileBasedDesktop(context) && desktop.equals(getDesktopDirectory(context))) {
                        placeNewKeysOnDesktop(context, Collections.singletonList(FILE_ENTRY_PREFIX + folder.getName()),
                                -1, -1, null, freePlacement);
                        rebuildGridAsync();
                        mUiHandler.removeCallbacks(mDebouncedFileRefresh);
                    }
                    Toast.makeText(context, "Extracted to " + folder.getName(), Toast.LENGTH_SHORT).show();
                });
            });
        }

        private void duplicateDesktopItems(final Context context, final List<DesktopShortcutItem> items) {
            if (!isFileBasedDesktop(context) || items == null || items.isEmpty()) return;
            final File destDir = getDesktopDirectory(context);
            if (destDir == null || !destDir.isDirectory()) return;
            final boolean freePlacement = isFreePlacementDesktop(context);
            final List<DesktopShortcutItem> snap = new ArrayList<DesktopShortcutItem>(items);
            sFileOpExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    final List<String> newKeys = new ArrayList<String>();
                    final List<String> scanPaths = new ArrayList<String>();
                    for (DesktopShortcutItem it : snap) {
                        if (it == null || it.backingFile == null || !it.backingFile.exists()) continue;
                        File dest = DesktopFileOps.uniqueChildFile(destDir, it.backingFile.getName());
                        if (DesktopFileOps.copyFileOrDirectory(it.backingFile, dest)) {
                            scanPaths.add(dest.getAbsolutePath());
                            newKeys.add(FILE_ENTRY_PREFIX + dest.getName());
                        }
                    }
                    if (!scanPaths.isEmpty()) {
                        DesktopFileOps.notifyMediaScannerPaths(context, scanPaths);
                    }
                    mUiHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!newKeys.isEmpty()) {
                                placeNewKeysOnDesktop(context, newKeys, -1, -1, null, freePlacement);
                                rebuildGridAsync();
                                mUiHandler.removeCallbacks(mDebouncedFileRefresh);
                            }
                        }
                    });
                }
            });
        }

        private void copyPathToSystemClipboard(Context context, File file) {
            if (context == null || file == null) return;
            try {
                ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("File path", file.getAbsolutePath()));
                    Toast.makeText(context, "Path copied", Toast.LENGTH_SHORT).show();
                }
            } catch (Throwable ignored) {}
        }

        private void showSelectionContextMenu(final Context context, View anchor, final List<DesktopShortcutItem> selected) {
            if (selected == null || selected.isEmpty()) return;
            if (selected.size() > 1) {
                boolean anyReal = false;
                boolean anyFileBacked = false;
                for (DesktopShortcutItem it : selected) {
                    if (it.isFileEntry) anyReal = true;
                    if (it.backingFile != null) anyFileBacked = true;
                }
                List<DesktopMenuItem> items = new ArrayList<DesktopMenuItem>();
                items.add(new DesktopMenuItem("Open selected (" + selected.size() + ")", new Runnable() {
                    @Override
                    public void run() {
                        launchItems(context, selected, isFreeformLaunchDesktop(context));
                    }
                }));
                if (anyFileBacked && isFileBasedDesktop(context)) {
                    items.add(new DesktopMenuItem("Copy (" + selected.size() + ")", new Runnable() {
                        @Override
                        public void run() {
                            copyOrCutItemsToClipboard(context, selected, false);
                        }
                    }));
                    items.add(new DesktopMenuItem("Cut (" + selected.size() + ")", new Runnable() {
                        @Override
                        public void run() {
                            copyOrCutItemsToClipboard(context, selected, true);
                        }
                    }));
                    items.add(new DesktopMenuItem("Duplicate (" + selected.size() + ")", new Runnable() {
                        @Override
                        public void run() {
                            duplicateDesktopItems(context, selected);
                        }
                    }));
                }
                items.add(new DesktopMenuItem(
                        (anyReal ? "Delete selected (" : "Remove selected (") + selected.size() + ")",
                        new Runnable() {
                            @Override
                            public void run() {
                                confirmAndDeleteOrRemoveSelection(context, selected, false);
                            }
                        }));
                items.add(new DesktopMenuItem("Select all", new Runnable() {
                    @Override
                    public void run() {
                        selectAllItems();
                    }
                }));
                showDesktopContextMenuAtAnchor(context, anchor, items);
                return;
            }

            final DesktopShortcutItem item = selected.get(0);
            List<DesktopMenuItem> items = new ArrayList<DesktopMenuItem>();
            items.add(new DesktopMenuItem("Open in window", new Runnable() {
                @Override
                public void run() {
                    launchShortcut(context, item, true);
                }
            }));
            items.add(new DesktopMenuItem("Open fullscreen", new Runnable() {
                @Override
                public void run() {
                    launchShortcut(context, item, false);
                }
            }));
            if (item.isFileEntry && !item.isDirectory && item.backingFile != null) {
                items.add(new DesktopMenuItem("Open with\u2026", new Runnable() {
                    @Override
                    public void run() {
                        openFileEntryWithChooser(context, item.backingFile, item.mimeType, isFreeformLaunchDesktop(context));
                    }
                }));
            }
            if (item.isFileEntry && !item.isDirectory && DesktopFileOps.isTextLikeFile(item.backingFile, item.mimeType)) {
                items.add(new DesktopMenuItem("Quick view / edit text", new Runnable() {
                    @Override
                    public void run() {
                        showQuickTextViewerDialog(context, item.backingFile);
                    }
                }));
            }
            if (!TextUtils.isEmpty(item.getPackageName())) {
                items.add(new DesktopMenuItem("App info", new Runnable() {
                    @Override
                    public void run() {
                        openAppInfo(context, item.getPackageName());
                    }
                }));
            }
            if (item.backingFile != null) {
                if (isFileBasedDesktop(context)) {
                    if (item.isFileEntry && !item.isDirectory
                            && "zip".equals(DesktopFileOps.getFileExtension(item.backingFile.getName()))) {
                        items.add(new DesktopMenuItem("Extract ZIP", () -> extractDesktopZip(context, item.backingFile)));
                    }
                    items.add(new DesktopMenuItem("Copy", new Runnable() {
                        @Override
                        public void run() {
                            copyOrCutItemsToClipboard(context, Collections.singletonList(item), false);
                        }
                    }));
                    items.add(new DesktopMenuItem("Cut", new Runnable() {
                        @Override
                        public void run() {
                            copyOrCutItemsToClipboard(context, Collections.singletonList(item), true);
                        }
                    }));
                    items.add(new DesktopMenuItem("Duplicate", new Runnable() {
                        @Override
                        public void run() {
                            duplicateDesktopItems(context, Collections.singletonList(item));
                        }
                    }));
                    items.add(new DesktopMenuItem("Copy path", new Runnable() {
                        @Override
                        public void run() {
                            copyPathToSystemClipboard(context, item.backingFile);
                        }
                    }));
                }
                items.add(new DesktopMenuItem("Rename", new Runnable() {
                    @Override
                    public void run() {
                        postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                startInlineRename(context, item, 0);
                            }
                        }, 40L);
                    }
                }));
            }
            items.add(new DesktopMenuItem(
                    item.backingFile != null ? (item.isFileEntry ? "Delete" : "Delete shortcut") : "Remove from desktop",
                    new Runnable() {
                        @Override
                        public void run() {
                            confirmAndDeleteOrRemoveSelection(context, Collections.singletonList(item), false);
                        }
                    }));
            if (!item.isCustomShortcut && !item.isFileEntry && item.component != null) {
                items.add(new DesktopMenuItem("Uninstall", new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Intent uninstall = new Intent(Intent.ACTION_DELETE,
                                    Uri.fromParts("package", item.component.getPackageName(), null));
                            uninstall.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            context.startActivity(uninstall, makeLaunchOptions(context, true).toBundle());
                        } catch (Throwable ignored) {}
                    }
                }));
            }
            if (item.backingFile != null) {
                items.add(new DesktopMenuItem("Properties", new Runnable() {
                    @Override
                    public void run() {
                        showFilePropertiesDialog(context, item);
                    }
                }));
            }
            showDesktopContextMenuAtAnchor(context, anchor, items);
        }

        private void toggleDesktopFreePlacement(Context context, boolean enabled) {
            try {
                boolean isExternal = !LauncherDexTaskbarHook.isBuiltInDisplay(context);
                Bundle extras = new Bundle();
                extras.putBoolean("enabled", enabled);
                extras.putBoolean("external", isExternal);
                context.getContentResolver().call(
                        ModConfig.PREFS_URI, "set_desktop_free_placement", null, extras);
                ModConfig.putCachedBoolean(
                        isExternal ? ModConfig.KEY_EXTERNAL_DESKTOP_FREE_PLACEMENT : ModConfig.KEY_DESKTOP_FREE_PLACEMENT,
                        enabled);
            } catch (Throwable t) {
                XposedBridge.log(ModConfig.TAG + ": toggle free placement failed: " + t);
            }
            rebuildGridAsync();
        }

        private void showEmptyDesktopMenu(float x, float y) {
            final Context context = getContext();
            final int[] slot = viewCoordsToGridSlot(x, y);
            mPendingAddCol = slot[0];
            mPendingAddRow = slot[1];
            View anchor = prepareAnchorAt(x, y);
            boolean fileBased = isFileBasedDesktop(context);
            final boolean isExternal = !LauncherDexTaskbarHook.isBuiltInDisplay(context);
            final boolean freePlacement = isFreePlacementDesktop(context);
            List<DesktopMenuItem> items = new ArrayList<DesktopMenuItem>();
            if (fileBased) {
                List<DesktopMenuItem> newSubItems = new ArrayList<DesktopMenuItem>();
                newSubItems.add(new DesktopMenuItem("Folder", new Runnable() {
                    @Override
                    public void run() {
                        createDesktopFileAndRenameInline(context, true, null);
                    }
                }));
                List<ModConfig.NewFileType> newFileTypes = ModConfig.getNewFileTypes(context, isExternal);
                for (int i = 0; i < newFileTypes.size(); i++) {
                    final ModConfig.NewFileType ft = newFileTypes.get(i);
                    newSubItems.add(new DesktopMenuItem(ft.displayTitle(), new Runnable() {
                        @Override
                        public void run() {
                            createDesktopFileAndRenameInline(context, false, ft.defaultFileName());
                        }
                    }));
                }
                items.add(new DesktopMenuItem("New", newSubItems));
                if (hasDesktopClipboardFiles()) {
                    items.add(new DesktopMenuItem(sClipboardCut ? "Paste (Move)" : "Paste", new Runnable() {
                        @Override
                        public void run() {
                            pasteClipboardToDesktop(context, slot[0], slot[1]);
                        }
                    }));
                }
                items.add(new DesktopMenuItem("Open Desktop folder in My Files", new Runnable() {
                    @Override
                    public void run() {
                        File dir = getDesktopDirectory(context);
                        if (dir != null) {
                            openFolderEntry(context, dir, isFreeformLaunchDesktop(context));
                        }
                    }
                }));
            }
            items.add(new DesktopMenuItem(freePlacement ? "✓ Free grid placement" : "Free grid placement",
                    new Runnable() {
                        @Override
                        public void run() {
                            toggleDesktopFreePlacement(context, !freePlacement);
                        }
                    }));
            List<DesktopMenuItem> sortSubItems = new ArrayList<DesktopMenuItem>();
            sortSubItems.add(new DesktopMenuItem("Name (A–Z)", new Runnable() {
                @Override
                public void run() {
                    sortShortcutsBy(context, SORT_NAME);
                    rebuildGridAsync();
                }
            }));
            if (fileBased) {
                sortSubItems.add(new DesktopMenuItem("Date modified (Newest)", new Runnable() {
                    @Override
                    public void run() {
                        sortShortcutsBy(context, SORT_DATE);
                        rebuildGridAsync();
                    }
                }));
                sortSubItems.add(new DesktopMenuItem("Size (Largest)", new Runnable() {
                    @Override
                    public void run() {
                        sortShortcutsBy(context, SORT_SIZE);
                        rebuildGridAsync();
                    }
                }));
                sortSubItems.add(new DesktopMenuItem("Type", new Runnable() {
                    @Override
                    public void run() {
                        sortShortcutsBy(context, SORT_TYPE);
                        rebuildGridAsync();
                    }
                }));
            }
            items.add(new DesktopMenuItem("Sort by", sortSubItems));
            items.add(new DesktopMenuItem("Select all", new Runnable() {
                @Override
                public void run() {
                    selectAllItems();
                }
            }));
            items.add(new DesktopMenuItem("Refresh desktop", new Runnable() {
                @Override
                public void run() {
                    sDexscCache.evictAll();
                    sPrefsAppCache.evictAll();
                    sThumbCache.evictAll();
                    rebuildGridAsync();
                }
            }));
            items.add(new DesktopMenuItem("Wallpaper & style", new Runnable() {
                @Override
                public void run() {
                    openWallpaperAndStyle(context);
                }
            }));
            items.add(new DesktopMenuItem("DeX+ Settings", new Runnable() {
                @Override
                public void run() {
                    openModuleSettings(context);
                }
            }));
            showDesktopContextMenuAtAnchor(context, anchor, items);
        }

        private static final class DesktopMenuItem {
            final String title;
            final Runnable action;
            final List<DesktopMenuItem> subItems;

            DesktopMenuItem(String title, Runnable action) {
                this.title = title;
                this.action = action;
                this.subItems = null;
            }

            DesktopMenuItem(String title, List<DesktopMenuItem> subItems) {
                this.title = title;
                this.action = null;
                this.subItems = subItems;
            }
        }

        /** Shows a desktop right-click PopupWindow with crisp reduced corners and right-aligned submenu arrows. */
        private void showDesktopContextMenuAtAnchor(
                final Context context,
                final View anchor,
                final List<DesktopMenuItem> items) {
            if (context == null || anchor == null || items == null || items.isEmpty()) return;
            int[] anchorLoc = new int[2];
            anchor.getLocationInWindow(anchorLoc);
            final PopupWindow[] subHolder = new PopupWindow[1];
            final PopupWindow mainPopup = buildDesktopMenuPopup(
                    context, anchor, items, true, null, subHolder);
            if (mainPopup == null) return;
            mainPopup.setOnDismissListener(new PopupWindow.OnDismissListener() {
                @Override
                public void onDismiss() {
                    if (subHolder[0] != null) {
                        try {
                            subHolder[0].dismiss();
                        } catch (Throwable ignored) {}
                        subHolder[0] = null;
                    }
                }
            });
            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            int hostW = getWidth() > 0 ? getWidth() : dm.widthPixels;
            int hostH = getHeight() > 0 ? getHeight() : dm.heightPixels;
            int margin = dpToPx(context, 8);
            int maxX = Math.max(margin, hostW - mainPopup.getWidth() - margin);
            int maxY = Math.max(margin, hostH - mainPopup.getHeight() - margin);
            int posX = Math.max(margin, Math.min(anchorLoc[0], maxX));
            int posY = Math.max(margin, Math.min(anchorLoc[1], maxY));
            try {
                mainPopup.showAtLocation(anchor, Gravity.NO_GRAVITY, posX, posY);
            } catch (Throwable t) {
                XposedBridge.log(ModConfig.TAG + ": showDesktopContextMenu error: " + t);
            }
        }

        private PopupWindow buildDesktopMenuPopup(
                final Context context,
                final View windowTokenAnchor,
                final List<DesktopMenuItem> items,
                final boolean focusable,
                final PopupWindow rootPopup,
                final PopupWindow[] subHolder) {
            final boolean isDark = (context.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            final int bgColor = isDark ? Color.rgb(36, 37, 42) : Color.rgb(252, 252, 254);
            final int borderColor = isDark ? Color.argb(42, 255, 255, 255) : Color.argb(28, 0, 0, 0);
            final int textColor = isDark ? Color.rgb(241, 243, 247) : Color.rgb(24, 26, 32);
            final int arrowColor = isDark ? Color.argb(210, 226, 232, 240) : Color.argb(190, 51, 65, 85);
            final int rippleColor = isDark ? Color.argb(38, 255, 255, 255) : Color.argb(26, 0, 0, 0);
            final int hoverColor = isDark ? Color.argb(24, 255, 255, 255) : Color.argb(14, 0, 0, 0);
            final float radiusPx = dpToPx(context, 8);

            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(bgColor);
            cardBg.setCornerRadius(radiusPx);
            cardBg.setStroke(Math.max(1, dpToPx(context, 1)), borderColor);

            final LinearLayout card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(cardBg);
            card.setClipToOutline(true);

            ScrollView scroll = new ScrollView(context);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout listCol = new LinearLayout(context);
            listCol.setOrientation(LinearLayout.VERTICAL);
            int padV = dpToPx(context, 5);
            listCol.setPadding(0, padV, 0, padV);

            final PopupWindow popup = new PopupWindow(context);
            final PopupWindow dismissRoot = rootPopup != null ? rootPopup : popup;

            for (int i = 0; i < items.size(); i++) {
                final DesktopMenuItem entry = items.get(i);
                final boolean hasSub = entry.subItems != null && !entry.subItems.isEmpty();

                final LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dpToPx(context, 15), dpToPx(context, 10),
                        dpToPx(context, 14), dpToPx(context, 10));
                row.setClickable(true);
                row.setFocusable(true);
                final ColorDrawable rowBase = new ColorDrawable(Color.TRANSPARENT);
                row.setBackground(new RippleDrawable(
                        ColorStateList.valueOf(rippleColor), rowBase, new ColorDrawable(Color.WHITE)));

                TextView label = new TextView(context);
                label.setText(entry.title);
                label.setTextColor(textColor);
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                label.setSingleLine(true);
                label.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(label, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                if (hasSub) {
                    ImageView arrow = new ImageView(context);
                    arrow.setContentDescription("Submenu");
                    arrow.setImageDrawable(createRightChevronDrawable(context, arrowColor));
                    int iconSize = dpToPx(context, 14);
                    LinearLayout.LayoutParams arrowLp = new LinearLayout.LayoutParams(iconSize, iconSize);
                    arrowLp.setMarginStart(dpToPx(context, 18));
                    row.addView(arrow, arrowLp);
                }

                final Runnable openSubmenu = new Runnable() {
                    @Override
                    public void run() {
                        if (!hasSub || subHolder == null) return;
                        if (subHolder[0] != null) {
                            try {
                                subHolder[0].dismiss();
                            } catch (Throwable ignored) {}
                            subHolder[0] = null;
                        }
                        PopupWindow subPopup = buildDesktopMenuPopup(
                                context, windowTokenAnchor, entry.subItems, false, dismissRoot, null);
                        if (subPopup == null) return;
                        subHolder[0] = subPopup;
                        int[] rowLoc = new int[2];
                        int[] cardLoc = new int[2];
                        int[] hostLoc = new int[2];
                        row.getLocationOnScreen(rowLoc);
                        card.getLocationOnScreen(cardLoc);
                        ClassicDexDesktopView.this.getLocationOnScreen(hostLoc);
                        int relCardX = cardLoc[0] - hostLoc[0];
                        int relRowY = rowLoc[1] - hostLoc[1];
                        DisplayMetrics dm = context.getResources().getDisplayMetrics();
                        int hostW = getWidth() > 0 ? getWidth() : dm.widthPixels;
                        int hostH = getHeight() > 0 ? getHeight() : dm.heightPixels;
                        int margin = dpToPx(context, 8);
                        int overlap = dpToPx(context, 2);
                        int rightX = relCardX + card.getWidth() - overlap;
                        int leftX = relCardX - subPopup.getWidth() + overlap;
                        int subX = (rightX + subPopup.getWidth() <= hostW - margin)
                                ? rightX
                                : Math.max(margin, leftX);
                        int maxSubY = Math.max(margin, hostH - subPopup.getHeight() - margin);
                        int subY = Math.max(margin, Math.min(relRowY - padV, maxSubY));
                        try {
                            subPopup.showAtLocation(windowTokenAnchor, Gravity.NO_GRAVITY, subX, subY);
                        } catch (Throwable t) {
                            XposedBridge.log(ModConfig.TAG + ": showDesktopSubmenu error: " + t);
                        }
                    }
                };

                row.setOnHoverListener(new View.OnHoverListener() {
                    @Override
                    public boolean onHover(View v, MotionEvent event) {
                        int act = event.getActionMasked();
                        if (act == MotionEvent.ACTION_HOVER_ENTER) {
                            rowBase.setColor(hoverColor);
                            if (subHolder != null) {
                                if (hasSub) {
                                    openSubmenu.run();
                                } else if (subHolder[0] != null) {
                                    try {
                                        subHolder[0].dismiss();
                                    } catch (Throwable ignored) {}
                                    subHolder[0] = null;
                                }
                            }
                        } else if (act == MotionEvent.ACTION_HOVER_EXIT) {
                            rowBase.setColor(Color.TRANSPARENT);
                        }
                        return false;
                    }
                });

                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (hasSub) {
                            openSubmenu.run();
                            return;
                        }
                        if (subHolder != null && subHolder[0] != null) {
                            try {
                                subHolder[0].dismiss();
                            } catch (Throwable ignored) {}
                            subHolder[0] = null;
                        }
                        try {
                            dismissRoot.dismiss();
                        } catch (Throwable ignored) {}
                        if (entry.action != null) {
                            entry.action.run();
                        }
                    }
                });

                listCol.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            scroll.addView(listCol, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            card.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            int maxW = Math.max(dpToPx(context, 220), dm.widthPixels - dpToPx(context, 24));
            int maxH = Math.max(dpToPx(context, 160), dm.heightPixels - dpToPx(context, 32));
            card.measure(
                    View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST));
            int panelW = Math.max(dpToPx(context, 196), Math.min(maxW, card.getMeasuredWidth()));
            int panelH = Math.min(maxH, card.getMeasuredHeight());

            popup.setContentView(card);
            popup.setWidth(panelW);
            popup.setHeight(panelH);
            popup.setFocusable(focusable);
            popup.setOutsideTouchable(focusable);
            popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            popup.setElevation(dpToPx(context, 10));
            return popup;
        }

        private static Drawable createRightChevronDrawable(final Context context, final int color) {
            return new Drawable() {
                private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                {
                    paint.setColor(color);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(Math.max(2f, dpToPx(context, 1.7f)));
                    paint.setStrokeCap(Paint.Cap.ROUND);
                    paint.setStrokeJoin(Paint.Join.ROUND);
                }

                @Override
                public void draw(Canvas canvas) {
                    Rect b = getBounds();
                    float w = b.width();
                    float h = b.height();
                    Path p = new Path();
                    p.moveTo(b.left + w * 0.34f, b.top + h * 0.22f);
                    p.lineTo(b.left + w * 0.68f, b.top + h * 0.50f);
                    p.lineTo(b.left + w * 0.34f, b.top + h * 0.78f);
                    canvas.drawPath(p, paint);
                }

                @Override
                public void setAlpha(int alpha) {
                    paint.setAlpha(alpha);
                }

                @Override
                public void setColorFilter(android.graphics.ColorFilter cf) {
                    paint.setColorFilter(cf);
                }

                @Override
                public int getOpacity() {
                    return android.graphics.PixelFormat.TRANSLUCENT;
                }
            };
        }

        private void createDesktopFileAndRenameInline(
                final Context context, final boolean folder, final String customFileName) {
            File dir = getDesktopDirectory(context);
            if (dir == null) return;
            String baseName = folder
                    ? "New Folder"
                    : (customFileName != null && !customFileName.trim().isEmpty()
                            ? customFileName.trim()
                            : "New Text Document.txt");
            File target = DesktopFileOps.uniqueChildFile(dir, baseName);
            boolean ok = false;
            try {
                ok = folder ? target.mkdirs() : target.createNewFile();
            } catch (Throwable t) {
                XposedBridge.log(ModConfig.TAG + ": create desktop file error: " + t);
            }
            if (!ok) {
                Toast.makeText(context, "Could not create item", Toast.LENGTH_SHORT).show();
                return;
            }

            String key = FILE_ENTRY_PREFIX + target.getName();
            List<String> order = readSavedKeyOrder(context);
            if (!order.contains(key)) {
                order.add(key);
                saveShortcutList(context, new LinkedHashSet<>(order));
            }
            if (isFreePlacementDesktop(context)
                    && mPendingAddCol >= 0 && mPendingAddRow >= 0) {
                assignOrSwapSlot(context, key, mPendingAddCol, mPendingAddRow);
                mPendingAddCol = -1;
                mPendingAddRow = -1;
            }
            rebuildGrid();
            selectSingle(key);
            mUiHandler.removeCallbacks(mDebouncedFileRefresh);

            View createdCell = findCellByKey(key);
            if (createdCell != null && createdCell.getTag() instanceof DesktopShortcutItem) {
                final DesktopShortcutItem createdItem = (DesktopShortcutItem) createdCell.getTag();
                postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (isAttachedToWindow()) {
                            startInlineRename(context, createdItem, 0);
                        }
                    }
                }, 60L);
            }
        }

        private View findCellByKey(String storageKey) {
            if (storageKey == null) return null;
            for (View cell : mCellViews) {
                if (cell.getTag() instanceof DesktopShortcutItem
                        && storageKey.equals(((DesktopShortcutItem) cell.getTag()).storageKey)) {
                    return cell;
                }
            }
            return null;
        }

        private void adjustInlineEditorForIme(Context context, EditText editor) {
            if (editor == null || !editor.isAttachedToWindow()) return;
            try {
                WindowInsets wi = getRootWindowInsets();
                if (wi != null) {
                    int imeBottom = wi.getInsets(WindowInsets.Type.ime()).bottom;
                    if (imeBottom > 0) {
                        int[] winLoc = new int[2];
                        getLocationInWindow(winLoc);
                        View root = getRootView();
                        int rootH = (root != null && root.getHeight() > 0) ? root.getHeight() : getHeight();
                        int visibleBottomInDesktop = (rootH - imeBottom) - winLoc[1] - dpToPx(context, 8);
                        int editorBottom = editor.getTop() + editor.getHeight();
                        if (visibleBottomInDesktop > 0 && editorBottom > visibleBottomInDesktop) {
                            editor.setTranslationY(visibleBottomInDesktop - editorBottom);
                            return;
                        }
                    }
                }
            } catch (Throwable ignored) {}
            editor.setTranslationY(0f);
        }

        private void startInlineRename(final Context context, final DesktopShortcutItem item, final int attempt) {
            if (context == null || item == null || item.backingFile == null) return;
            if (!isAttachedToWindow() || !isShown() || getWidth() == 0) return;
            if (mInlineRenameEditor != null) {
                finishInlineRename(true);
            }
            final View cell = findCellByKey(item.storageKey);
            if (cell == null) return;
            TextView labelView = cell.findViewById(android.R.id.text1);
            if (labelView == null) return;
            if (cell.getWidth() == 0 || labelView.getHeight() == 0) {
                if (attempt < 3) {
                    cell.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isAttachedToWindow() && cell.isAttachedToWindow()) {
                                startInlineRename(context, item, attempt + 1);
                            }
                        }
                    });
                }
                return;
            }

            final boolean isDexsc = item.backingFile.getName().toLowerCase(Locale.ROOT).endsWith(DEXSC_EXT);
            final String initialName = isDexsc ? item.label : item.backingFile.getName();
            int selEnd = initialName.length();
            if (!isDexsc && !item.isDirectory) {
                int dot = initialName.lastIndexOf('.');
                if (dot > 0) {
                    selEnd = dot;
                }
            }

            Rect cellRect = new Rect(0, 0, cell.getWidth(), cell.getHeight());
            Rect labelRect = new Rect(0, 0, labelView.getWidth(), labelView.getHeight());
            try {
                offsetDescendantRectToMyCoords(cell, cellRect);
                offsetDescendantRectToMyCoords(labelView, labelRect);
            } catch (Throwable ignored) {
                return;
            }

            final int marginSide = dpToPx(context, 6);
            int maxAllowedW = Math.max(dpToPx(context, 80), getWidth() - (marginSide * 2));
            int editorW = Math.min(maxAllowedW, Math.max(cellRect.width() + dpToPx(context, 48), dpToPx(context, 168)));
            int left = cellRect.centerX() - (editorW / 2);
            left = Math.max(marginSide, Math.min(left, Math.max(marginSide, getWidth() - editorW - marginSide)));
            int top = Math.max(dpToPx(context, 4), labelRect.top - dpToPx(context, 4));

            final EditText editor = new EditText(context) {
                @Override
                public boolean onKeyPreIme(int keyCode, KeyEvent event) {
                    if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
                        if (event != null && event.getAction() == KeyEvent.ACTION_UP) {
                            finishInlineRename(false);
                        }
                        return true;
                    }
                    return super.onKeyPreIme(keyCode, event);
                }
            };

            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.argb(238, 22, 26, 35));
            bg.setCornerRadius(dpToPx(context, 6));
            bg.setStroke(Math.max(2, dpToPx(context, 1.5f)), Color.rgb(96, 165, 250));
            editor.setBackground(bg);
            editor.setTextColor(Color.WHITE);
            editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
            editor.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
            editor.setPadding(dpToPx(context, 6), dpToPx(context, 4), dpToPx(context, 6), dpToPx(context, 4));
            editor.setMinHeight(Math.max(labelView.getHeight() + dpToPx(context, 8), dpToPx(context, 26)));
            editor.setMaxLines(3);
            editor.setHorizontallyScrolling(false);
            editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            editor.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            editor.setHighlightColor(Color.argb(120, 59, 130, 246));
            editor.setFocusable(true);
            editor.setFocusableInTouchMode(true);
            editor.setText(initialName);
            if (selEnd > 0) {
                editor.setSelection(0, Math.min(selEnd, editor.length()));
            }

            final boolean[] gainedFocus = new boolean[]{false};
            final long startedAt = SystemClock.uptimeMillis();
            editor.setOnFocusChangeListener(new OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus) {
                        gainedFocus[0] = true;
                    } else if (gainedFocus[0] && (SystemClock.uptimeMillis() - startedAt) > 120L) {
                        post(new Runnable() {
                            @Override
                            public void run() {
                                if (mInlineRenameEditor == editor) {
                                    finishInlineRename(true);
                                }
                            }
                        });
                    }
                }
            });

            editor.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                @Override
                public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                    if (actionId == EditorInfo.IME_ACTION_DONE
                            || actionId == EditorInfo.IME_ACTION_NEXT
                            || actionId == EditorInfo.IME_NULL) {
                        if (event != null && event.getAction() == KeyEvent.ACTION_DOWN) {
                            return true;
                        }
                        finishInlineRename(true);
                        return true;
                    }
                    return false;
                }
            });

            editor.setOnKeyListener(new OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                        if (event != null && event.getAction() == KeyEvent.ACTION_UP) {
                            finishInlineRename(true);
                        }
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
                        if (event != null && event.getAction() == KeyEvent.ACTION_UP) {
                            finishInlineRename(false);
                        }
                        return true;
                    }
                    return false;
                }
            });

            editor.addTextChangedListener(new TextWatcher() {
                private boolean updating = false;
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override
                public void afterTextChanged(Editable s) {
                    if (updating || s == null) return;
                    String str = s.toString();
                    if (str.indexOf('\n') >= 0 || str.indexOf('\r') >= 0) {
                        updating = true;
                        String cleaned = str.replace("\r", "").replace("\n", "");
                        s.replace(0, s.length(), cleaned);
                        updating = false;
                        post(new Runnable() {
                            @Override
                            public void run() {
                                if (mInlineRenameEditor == editor) {
                                    finishInlineRename(true);
                                }
                            }
                        });
                    }
                }
            });

            editor.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    post(new Runnable() {
                        @Override
                        public void run() {
                            if (mInlineRenameEditor == editor) {
                                adjustInlineEditorForIme(context, editor);
                            }
                        }
                    });
                    return v.onApplyWindowInsets(insets);
                }
            });
            editor.addOnLayoutChangeListener(new OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                    if (mInlineRenameEditor == editor) {
                        adjustInlineEditorForIme(context, editor);
                    }
                }
            });

            mSavedDescendantFocusability = getDescendantFocusability();
            setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);

            mInlineRenameEditor = editor;
            mInlineRenameItem = item;
            mInlineRenameTargetLabel = labelView;
            mInlineRenameInitialName = initialName;
            labelView.setVisibility(View.INVISIBLE);

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(editorW, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.leftMargin = left;
            lp.topMargin = top;
            addView(editor, lp);
            editor.bringToFront();

            editor.requestFocus();
            post(new Runnable() {
                @Override
                public void run() {
                    if (mInlineRenameEditor != editor || !editor.isAttachedToWindow()) return;
                    editor.requestFocus();
                    try {
                        InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (imm != null) {
                            imm.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT);
                        }
                    } catch (Throwable ignored) {}
                }
            });
        }

        private void finishInlineRename(boolean commit) {
            if (mFinishingInlineRename || mInlineRenameEditor == null) return;
            mFinishingInlineRename = true;
            final Context context = getContext();
            final EditText editor = mInlineRenameEditor;
            final DesktopShortcutItem item = mInlineRenameItem;
            final TextView targetLabel = mInlineRenameTargetLabel;
            final String initialName = mInlineRenameInitialName;
            String rawText = editor.getText() != null ? editor.getText().toString() : "";

            mInlineRenameEditor = null;
            mInlineRenameItem = null;
            mInlineRenameTargetLabel = null;
            mInlineRenameInitialName = null;

            try {
                InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null && editor.getWindowToken() != null) {
                    imm.hideSoftInputFromWindow(editor.getWindowToken(), 0);
                }
            } catch (Throwable ignored) {}

            if (targetLabel != null) {
                targetLabel.setVisibility(View.VISIBLE);
            }
            if (editor.getParent() == this) {
                removeView(editor);
            }
            setDescendantFocusability(mSavedDescendantFocusability);
            requestFocus();

            try {
                if (commit && item != null && item.backingFile != null) {
                    String newName = rawText.replace("\r", "").replace("\n", " ").trim();
                    if (!TextUtils.isEmpty(newName) && !newName.equals(initialName)) {
                        if (!DesktopFileOps.isValidUserFileName(newName)) {
                            Toast.makeText(context, "Invalid name (avoid \\ / : * ? \" < > | or leading/trailing dots)", Toast.LENGTH_SHORT).show();
                        } else {
                            String newKey = renameFileBasedItem(context, item, newName);
                            if (newKey != null) {
                                mSelectedKeys.remove(item.storageKey);
                                mSelectedKeys.add(newKey);
                                mSelectionAnchorKey = newKey;
                                mUiHandler.removeCallbacks(mDebouncedFileRefresh);
                                rebuildGrid();
                            } else {
                                Toast.makeText(context, "Rename failed (name may already exist)", Toast.LENGTH_SHORT).show();
                            }
                        }
                    }
                }
            } finally {
                mFinishingInlineRename = false;
            }
        }

        private void showFilePropertiesDialog(Context context, DesktopShortcutItem item) {
            File f = item.backingFile;
            if (f == null) return;
            StringBuilder sb = new StringBuilder();
            sb.append("Name: ").append(item.label).append('\n');
            sb.append("File: ").append(f.getName()).append('\n');
            sb.append("Type: ").append(item.isDirectory ? "Folder" : (item.isFileEntry ? item.mimeType : "DeX+ Shortcut (.dexsc)")).append('\n');
            sb.append("Path: ").append(f.getAbsolutePath()).append('\n');
            if (!item.isDirectory) {
                sb.append("Size: ").append(DesktopFileOps.formatByteSize(f.length())).append('\n');
            } else {
                File[] children = f.listFiles();
                sb.append("Items: ").append(children != null ? children.length : 0).append('\n');
            }
            sb.append("Modified: ").append(DateFormat.getDateTimeInstance().format(new Date(f.lastModified())));
            if (item.component != null) {
                sb.append("\nTarget: ").append(item.component.flattenToShortString());
            } else if (!TextUtils.isEmpty(item.customPackage)) {
                sb.append("\nPackage: ").append(item.customPackage);
            }
            AlertDialog.Builder builder = new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Properties")
                    .setMessage(sb.toString())
                    .setPositiveButton("OK", null);
            showDesktopDialog(context, builder);
        }
    }

    private static final class DesktopShortcutItem {
        final String storageKey;
        final ComponentName component;
        final Intent customIntent;
        final String customPackage;
        final String label;
        final Drawable icon;
        final boolean isCustomShortcut;
        final boolean isFileEntry;
        final File backingFile;
        final boolean isDirectory;
        final String mimeType;

        DesktopShortcutItem(ComponentName component, String label, Drawable icon) {
            this(component.flattenToString(), component, null, component.getPackageName(),
                    label, icon, false, false, null, false, "");
        }

        DesktopShortcutItem(String storageKey, Intent customIntent, String customPackage, String label, Drawable icon) {
            this(storageKey, null, customIntent, customPackage, label, icon, true, false, null, false, "");
        }

        DesktopShortcutItem(
                String storageKey,
                ComponentName component,
                Intent customIntent,
                String customPackage,
                String label,
                Drawable icon,
                boolean isCustomShortcut,
                boolean isFileEntry,
                File backingFile,
                boolean isDirectory,
                String mimeType) {
            this.storageKey = storageKey;
            this.component = component;
            this.customIntent = customIntent;
            this.customPackage = customPackage != null ? customPackage : "";
            this.label = label != null ? label : "";
            this.icon = icon;
            this.isCustomShortcut = isCustomShortcut;
            this.isFileEntry = isFileEntry;
            this.backingFile = backingFile;
            this.isDirectory = isDirectory;
            this.mimeType = mimeType != null ? mimeType : "*/*";
        }

        String getPackageName() {
            if (component != null) return component.getPackageName();
            return customPackage != null ? customPackage : "";
        }
    }

    private static String itemSignature(DesktopShortcutItem item) {
        if (item == null) return "";
        long mtime = 0L;
        long len = 0L;
        if (item.backingFile != null) {
            mtime = item.backingFile.lastModified();
            len = item.backingFile.length();
        }
        return item.storageKey + '\0' + item.label + '\0'
                + (item.isDirectory ? '1' : '0') + '\0' + mtime + ':' + len;
    }

    private static final class CachedDexscData {
        final long lastModified;
        final long fileLength;
        final String label;
        final ComponentName component;
        final Intent customIntent;
        final String customPackage;
        final boolean isCustomShortcut;
        final Bitmap bitmap;
        final Drawable.ConstantState iconState;

        CachedDexscData(
                long lastModified,
                long fileLength,
                String label,
                ComponentName component,
                Intent customIntent,
                String customPackage,
                boolean isCustomShortcut,
                Bitmap bitmap,
                Drawable.ConstantState iconState) {
            this.lastModified = lastModified;
            this.fileLength = fileLength;
            this.label = label;
            this.component = component;
            this.customIntent = customIntent;
            this.customPackage = customPackage;
            this.isCustomShortcut = isCustomShortcut;
            this.bitmap = bitmap;
            this.iconState = iconState;
        }

        Drawable createDrawable(Context context) {
            if (bitmap != null && !bitmap.isRecycled()) {
                return new BitmapDrawable(context.getResources(), bitmap);
            }
            if (iconState != null) {
                return iconState.newDrawable(context.getResources());
            }
            return context.getPackageManager().getDefaultActivityIcon();
        }
    }

    private static final class CachedAppEntry {
        final String label;
        final Drawable.ConstantState iconState;
        final long cachedAtMs;

        CachedAppEntry(String label, Drawable.ConstantState iconState, long cachedAtMs) {
            this.label = label;
            this.iconState = iconState;
            this.cachedAtMs = cachedAtMs;
        }
    }

    private static SharedPreferences getDesktopPrefs(Context context) {
        boolean builtIn = LauncherDexTaskbarHook.isBuiltInDisplay(context);
        String prefsName = builtIn ? DESKTOP_PREFS : EXTERNAL_DESKTOP_PREFS;
        SharedPreferences prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE);
        if (builtIn && !legacyDesktopPrefsMigrated) {
            synchronized (LauncherCustomDesktopHook.class) {
                if (!legacyDesktopPrefsMigrated) {
                    migrateLegacyDesktopPrefs(context, prefs);
                    legacyDesktopPrefsMigrated = true;
                }
            }
        }
        return prefs;
    }

    /**
     * One-time migration from the legacy minsos_dex_desktop_shortcuts preferences file
     * so existing desktop shortcuts and icon positions are preserved across updates.
     */
    @SuppressWarnings("unchecked")
    private static void migrateLegacyDesktopPrefs(Context context, SharedPreferences target) {
        if (target.getBoolean(KEY_LEGACY_DESKTOP_PREFS_MIGRATED, false)) {
            return;
        }
        SharedPreferences legacy = context.getSharedPreferences(LEGACY_DESKTOP_PREFS, Context.MODE_PRIVATE);
        Map<String, ?> all = legacy.getAll();
        SharedPreferences.Editor editor = target.edit();
        if (all != null && !all.isEmpty()) {
            for (Map.Entry<String, ?> entry : all.entrySet()) {
                String key = entry.getKey();
                Object val = entry.getValue();
                if (key == null || val == null || target.contains(key)) {
                    continue;
                }
                if (val instanceof String) {
                    editor.putString(key, (String) val);
                } else if (val instanceof Boolean) {
                    editor.putBoolean(key, ((Boolean) val).booleanValue());
                } else if (val instanceof Integer) {
                    editor.putInt(key, ((Integer) val).intValue());
                } else if (val instanceof Long) {
                    editor.putLong(key, ((Long) val).longValue());
                } else if (val instanceof Float) {
                    editor.putFloat(key, ((Float) val).floatValue());
                } else if (val instanceof Set<?>) {
                    editor.putStringSet(key, new LinkedHashSet<>((Set<String>) val));
                }
            }
        }
        editor.putBoolean(KEY_LEGACY_DESKTOP_PREFS_MIGRATED, true).commit();
    }

    private static boolean isFreePlacementDesktop(Context context) {
        if (context == null) return true;
        String key = LauncherDexTaskbarHook.isBuiltInDisplay(context)
                ? ModConfig.KEY_DESKTOP_FREE_PLACEMENT
                : ModConfig.KEY_EXTERNAL_DESKTOP_FREE_PLACEMENT;
        return ModConfig.getBoolean(context, key, true);
    }

    private static boolean isFreeformLaunchDesktop(Context context) {
        if (context == null) return true;
        String key = LauncherDexTaskbarHook.isBuiltInDisplay(context)
                ? ModConfig.KEY_DESKTOP_FREEFORM_LAUNCH
                : ModConfig.KEY_EXTERNAL_DESKTOP_FREEFORM_LAUNCH;
        return ModConfig.getBoolean(context, key, true);
    }

    private static boolean isDoubleClickDesktop(Context context) {
        if (context == null) return true;
        String key = LauncherDexTaskbarHook.isBuiltInDisplay(context)
                ? ModConfig.KEY_DESKTOP_DOUBLE_CLICK
                : ModConfig.KEY_EXTERNAL_DESKTOP_DOUBLE_CLICK;
        return ModConfig.getBoolean(context, key, true);
    }

    private static boolean isFileBasedDesktop(Context context) {
        if (context == null) return false;
        String key = LauncherDexTaskbarHook.isBuiltInDisplay(context)
                ? ModConfig.KEY_DESKTOP_FILE_BASED
                : ModConfig.KEY_EXTERNAL_DESKTOP_FILE_BASED;
        return ModConfig.getBoolean(context, key, false);
    }

    private static File getDesktopDirectory(Context context) {
        String defaultPath = ModConfig.getDefaultDesktopFolderPath();
        String key = LauncherDexTaskbarHook.isBuiltInDisplay(context)
                ? ModConfig.KEY_DESKTOP_FOLDER_PATH
                : ModConfig.KEY_EXTERNAL_DESKTOP_FOLDER_PATH;
        String path = ModConfig.getString(context, key, defaultPath);
        if (TextUtils.isEmpty(path)) {
            path = defaultPath;
        }
        File dir = new File(path);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        if (dir.isFile()) {
            dir = new File(defaultPath);
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    private static String buildItemTooltip(DesktopShortcutItem item) {
        if (item == null) return null;
        if (item.backingFile == null) {
            return item.label;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(item.label);
        if (item.isFileEntry && !item.isDirectory) {
            sb.append('\n').append(DesktopFileOps.formatByteSize(item.backingFile.length()));
            long mod = item.backingFile.lastModified();
            if (mod > 0L) {
                sb.append(" \u00B7 ").append(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(mod)));
            }
        } else if (item.isDirectory) {
            sb.append("\nFolder");
        }
        return sb.toString();
    }

    private static Bitmap getShortcutBadgeBitmap() {
        Bitmap bmp = sShortcutBadgeBitmap;
        if (bmp != null && !bmp.isRecycled()) {
            return bmp;
        }
        int s = 48;
        bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(Color.argb(230, 248, 250, 252));
        RectF r = new RectF(4, 4, s - 4, s - 4);
        c.drawRoundRect(r, 10, 10, bg);

        Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(2.5f);
        border.setColor(Color.argb(180, 15, 23, 42));
        c.drawRoundRect(r, 10, 10, border);

        Paint arrow = new Paint(Paint.ANTI_ALIAS_FLAG);
        arrow.setColor(Color.rgb(37, 99, 235));
        arrow.setStyle(Paint.Style.STROKE);
        arrow.setStrokeWidth(4.5f);
        arrow.setStrokeCap(Paint.Cap.ROUND);
        arrow.setStrokeJoin(Paint.Join.ROUND);
        Path p = new Path();
        p.moveTo(s * 0.30f, s * 0.70f);
        p.lineTo(s * 0.68f, s * 0.32f);
        p.moveTo(s * 0.44f, s * 0.32f);
        p.lineTo(s * 0.68f, s * 0.32f);
        p.lineTo(s * 0.68f, s * 0.56f);
        c.drawPath(p, arrow);
        sShortcutBadgeBitmap = bmp;
        return bmp;
    }

    private static List<String> readSavedKeyOrder(Context context) {
        if (isFileBasedDesktop(context)) {
            return DesktopFileOps.readLinesFile(new File(getDesktopDirectory(context), DOTFILE_ORDER));
        }
        SharedPreferences prefs = getDesktopPrefs(context);
        String raw = prefs.getString(KEY_SHORTCUT_LIST, "");
        List<String> keys = new ArrayList<>();
        if (raw != null && !raw.trim().isEmpty()) {
            Set<String> seen = new LinkedHashSet<>();
            for (String s : raw.split(";")) {
                if (s != null && !s.isEmpty() && seen.add(s)) {
                    keys.add(s);
                }
            }
        }
        return keys;
    }

    private static List<DesktopShortcutItem> loadDesktopShortcuts(Context context) {
        if (isFileBasedDesktop(context)) {
            return loadFileBasedDesktopItems(context);
        }
        return loadPrefsDesktopShortcuts(context);
    }

    private static List<DesktopShortcutItem> loadPrefsDesktopShortcuts(Context context) {
        SharedPreferences prefs = getDesktopPrefs(context);
        String savedRaw = prefs.getString(KEY_SHORTCUT_LIST, null);
        PackageManager pm = context.getPackageManager();
        List<DesktopShortcutItem> result = new ArrayList<>();

        if (savedRaw != null) {
            if (!savedRaw.trim().isEmpty()) {
                String[] parts = savedRaw.split(";");
                for (String key : parts) {
                    if (key == null || key.isEmpty()) continue;
                    if (key.startsWith(CUSTOM_SHORTCUT_PREFIX)) {
                        DesktopShortcutItem custom = loadCustomShortcut(context, key);
                        if (custom != null) {
                            result.add(custom);
                        }
                        continue;
                    }
                    ComponentName cn = ComponentName.unflattenFromString(key);
                    if (cn == null) continue;
                    String cnFlat = cn.flattenToString();
                    long nowMs = SystemClock.elapsedRealtime();
                    CachedAppEntry cachedApp = sPrefsAppCache.get(cnFlat);
                    if (cachedApp != null && cachedApp.iconState != null
                            && (nowMs - cachedApp.cachedAtMs) < 30_000L) {
                        Drawable cachedIcon = cachedApp.iconState.newDrawable(context.getResources());
                        if (cachedIcon != null) {
                            result.add(new DesktopShortcutItem(cn, cachedApp.label, cachedIcon));
                            continue;
                        }
                    }
                    try {
                        android.content.pm.ActivityInfo ai = pm.getActivityInfo(cn, 0);
                        CharSequence labelCs = ai.loadLabel(pm);
                        String label = labelCs != null ? labelCs.toString() : cn.getClassName();
                        Drawable icon = ai.loadIcon(pm);
                        if (icon != null) {
                            Drawable.ConstantState cs = icon.getConstantState();
                            if (cs != null) {
                                sPrefsAppCache.put(cnFlat, new CachedAppEntry(label, cs, nowMs));
                            }
                            result.add(new DesktopShortcutItem(cn, label, icon));
                        }
                    } catch (Throwable ignored) {}
                }
            }
            return result;
        }

        // Initialize default Desktop with only the System Settings icon
        List<DesktopShortcutItem> allApps = queryAllLaunchableApps(context);
        Set<String> addedKeys = new LinkedHashSet<>();
        for (DesktopShortcutItem item : allApps) {
            if ("com.android.settings".equals(item.getPackageName())) {
                result.add(item);
                addedKeys.add(item.storageKey);
                break;
            }
        }

        savePrefsShortcutList(context, addedKeys);
        return result;
    }

    private static List<DesktopShortcutItem> loadFileBasedDesktopItems(Context context) {
        synchronized (FILE_DESKTOP_IO_LOCK) {
            File dir = getDesktopDirectory(context);
            File initMarker = new File(dir, DOTFILE_INIT);
            if (!initMarker.exists()) {
                seedFileDesktopDefaults(context, dir);
            }

            File[] rawFiles = dir.listFiles();
            if (rawFiles == null) {
                // Storage unreadable or permission revoked — do NOT wipe saved order/layout!
                return new ArrayList<DesktopShortcutItem>();
            }
            Map<String, DesktopShortcutItem> byKey = new HashMap<>();
            List<DesktopShortcutItem> discovered = new ArrayList<>();
            Arrays.sort(rawFiles, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
            for (File f : rawFiles) {
                if (f == null || f.getName().startsWith(".")) continue;
                DesktopShortcutItem item = buildFileDesktopItem(context, f);
                if (item != null) {
                    byKey.put(item.storageKey, item);
                    discovered.add(item);
                }
            }

            List<String> savedOrder = DesktopFileOps.readLinesFile(new File(dir, DOTFILE_ORDER));
            List<DesktopShortcutItem> result = new ArrayList<>();
            Set<String> finalOrder = new LinkedHashSet<>();
            for (String k : savedOrder) {
                DesktopShortcutItem match = byKey.get(k);
                if (match != null && finalOrder.add(k)) {
                    result.add(match);
                }
            }
            boolean orderChanged = (finalOrder.size() != savedOrder.size());
            for (DesktopShortcutItem item : discovered) {
                if (finalOrder.add(item.storageKey)) {
                    result.add(item);
                    orderChanged = true;
                }
            }
            if (orderChanged) {
                DesktopFileOps.writeLinesFile(new File(dir, DOTFILE_ORDER), finalOrder);
            }
            return result;
        }
    }

    private static void seedFileDesktopDefaults(Context context, File dir) {
        try {
            boolean hasAnyDexsc = false;
            File[] existingFiles = dir.listFiles();
            if (existingFiles != null) {
                for (File f : existingFiles) {
                    if (f != null && f.getName().toLowerCase(Locale.ROOT).endsWith(DEXSC_EXT)) {
                        hasAnyDexsc = true;
                        break;
                    }
                }
            }

            if (!hasAnyDexsc) {
                List<DesktopShortcutItem> allApps = queryAllLaunchableApps(context);
                List<String> initialOrder = new ArrayList<>();
                for (DesktopShortcutItem item : allApps) {
                    if ("com.android.settings".equals(item.getPackageName())) {
                        File created = writeDexscShortcutFile(
                                context,
                                dir,
                                null,
                                item.label,
                                item.component,
                                item.customIntent,
                                item.customPackage,
                                item.icon);
                        if (created != null) {
                            initialOrder.add(FILE_ENTRY_PREFIX + created.getName());
                        }
                        break;
                    }
                }
                if (!initialOrder.isEmpty()) {
                    DesktopFileOps.writeLinesFile(new File(dir, DOTFILE_ORDER), initialOrder);
                }
            }
            //noinspection ResultOfMethodCallIgnored
            new File(dir, DOTFILE_INIT).createNewFile();
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": seedFileDesktopDefaults error: " + t);
        }
    }

    private static void importNonFileShortcutsToFileDesktop(Context context) {
        if (context == null) return;
        File dir = getDesktopDirectory(context);
        List<DesktopShortcutItem> legacyItems = loadPrefsDesktopShortcuts(context);
        List<DesktopShortcutItem> existingItems = loadFileBasedDesktopItems(context);

        Set<String> existingComponents = new HashSet<>();
        Set<String> existingIntents = new HashSet<>();
        for (DesktopShortcutItem ex : existingItems) {
            if (ex.component != null) {
                existingComponents.add(ex.component.flattenToString());
            } else if (ex.isCustomShortcut && ex.customIntent != null) {
                existingIntents.add(ex.customIntent.toUri(Intent.URI_INTENT_SCHEME));
            }
        }

        List<String> order = DesktopFileOps.readLinesFile(new File(dir, DOTFILE_ORDER));
        int imported = 0;
        for (DesktopShortcutItem item : legacyItems) {
            if (item.component != null && existingComponents.contains(item.component.flattenToString())) {
                continue;
            }
            if (item.isCustomShortcut && item.customIntent != null
                    && existingIntents.contains(item.customIntent.toUri(Intent.URI_INTENT_SCHEME))) {
                continue;
            }
            File created = writeDexscShortcutFile(
                    context, dir, null, item.label, item.component, item.customIntent, item.customPackage, item.icon);
            if (created != null) {
                String key = FILE_ENTRY_PREFIX + created.getName();
                if (!order.contains(key)) order.add(key);
                if (item.component != null) existingComponents.add(item.component.flattenToString());
                if (item.customIntent != null) existingIntents.add(item.customIntent.toUri(Intent.URI_INTENT_SCHEME));
                imported++;
            }
        }
        if (imported > 0) {
            DesktopFileOps.writeLinesFile(new File(dir, DOTFILE_ORDER), order);
            try {
                //noinspection ResultOfMethodCallIgnored
                new File(dir, DOTFILE_INIT).createNewFile();
            } catch (Throwable ignored) {}
            showToastOnMain(context, "Created " + imported + " shortcut file(s) in " + dir.getName());
        } else {
            showToastOnMain(context, "All classic workspace icons are already in " + dir.getName());
        }
    }

    private static DesktopShortcutItem buildFileDesktopItem(Context context, File f) {
        String name = f.getName();
        String lower = name.toLowerCase(Locale.ROOT);
        String key = FILE_ENTRY_PREFIX + name;
        if (!f.isDirectory() && lower.endsWith(DEXSC_EXT)) {
            DesktopShortcutItem sc = parseDexscFile(context, f, key);
            if (sc != null) return sc;
        }
        if (!f.isDirectory() && lower.endsWith(URL_EXT)) {
            DesktopShortcutItem urlSc = parseUrlShortcutFile(context, f, key);
            if (urlSc != null) return urlSc;
        }
        if (f.isDirectory()) {
            return new DesktopShortcutItem(
                    key, null, null, "", name, createFolderIcon(context),
                    false, true, f, true, "vnd.android.document/directory");
        }
        String ext = DesktopFileOps.getFileExtension(name);
        String mime = DesktopFileOps.guessMimeType(ext);
        Drawable icon = createFileTypeIcon(context, ext, mime);
        return new DesktopShortcutItem(
                key, null, null, "", name, icon,
                false, true, f, false, mime);
    }

    private static File writeDexscShortcutFile(
            Context context,
            File dir,
            File existingTargetFile,
            String label,
            ComponentName component,
            Intent customIntent,
            String pkg,
            Drawable icon) {
        try {
            String safeLabel = !TextUtils.isEmpty(label) ? label.replace('\n', ' ').trim() : "Shortcut";
            File outFile = existingTargetFile;
            if (outFile == null) {
                String base = DesktopFileOps.sanitizeFileName(safeLabel);
                outFile = DesktopFileOps.uniqueChildFile(dir, base + DEXSC_EXT);
            }
            StringBuilder sb = new StringBuilder();
            sb.append("[DexShortcut]\n");
            sb.append("name=").append(safeLabel).append('\n');
            if (component != null) {
                sb.append("type=app\n");
                sb.append("component=").append(component.flattenToString()).append('\n');
                sb.append("package=").append(component.getPackageName()).append('\n');
            } else if (customIntent != null) {
                sb.append("type=intent\n");
                sb.append("intent=").append(customIntent.toUri(Intent.URI_INTENT_SCHEME)).append('\n');
                if (!TextUtils.isEmpty(pkg)) {
                    sb.append("package=").append(pkg).append('\n');
                }
            }
            if (icon != null) {
                Bitmap bmp = drawableToBitmap(icon, 192);
                if (bmp != null) {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    bmp.compress(Bitmap.CompressFormat.PNG, 95, baos);
                    String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                    sb.append("icon=").append(b64).append('\n');
                }
            }
            if (!DesktopFileOps.atomicWriteUtf8(outFile, sb.toString())) {
                return null;
            }
            sDexscCache.remove(outFile.getAbsolutePath());
            return outFile;
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": writeDexscShortcutFile error: " + t);
            return null;
        }
    }

    private static DesktopShortcutItem parseDexscFile(Context context, File file, String storageKey) {
        try {
            String path = file.getAbsolutePath();
            long mtime = file.lastModified();
            long flen = file.length();
            CachedDexscData cached = sDexscCache.get(path);
            if (cached != null && cached.lastModified == mtime && cached.fileLength == flen) {
                return new DesktopShortcutItem(
                        storageKey, cached.component, cached.customIntent, cached.customPackage,
                        cached.label, cached.createDrawable(context),
                        cached.isCustomShortcut, false, file, false, "application/x-dexplus-shortcut");
            }

            String name = null;
            String type = null;
            String compStr = null;
            String pkg = null;
            String intentStr = null;
            String iconB64 = null;

            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    int eq = line.indexOf('=');
                    if (eq <= 0) continue;
                    String k = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                    String v = line.substring(eq + 1).trim();
                    if ("name".equals(k)) name = v;
                    else if ("type".equals(k)) type = v;
                    else if ("component".equals(k)) compStr = v;
                    else if ("package".equals(k)) pkg = v;
                    else if ("intent".equals(k)) intentStr = v;
                    else if ("icon".equals(k)) iconB64 = v;
                }
            }

            Bitmap decodedBmp = null;
            Drawable icon = null;
            if (!TextUtils.isEmpty(iconB64)) {
                try {
                    byte[] raw = Base64.decode(iconB64, Base64.DEFAULT);
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
                    int sample = 1;
                    while ((opts.outWidth / sample) > 256 || (opts.outHeight / sample) > 256) {
                        sample *= 2;
                    }
                    opts.inJustDecodeBounds = false;
                    opts.inSampleSize = sample;
                    decodedBmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
                    if (decodedBmp != null) {
                        icon = new BitmapDrawable(context.getResources(), decodedBmp);
                    }
                } catch (Throwable ignored) {}
            }

            PackageManager pm = context.getPackageManager();
            ComponentName cn = !TextUtils.isEmpty(compStr) ? ComponentName.unflattenFromString(compStr) : null;
            if (("app".equals(type) || cn != null) && cn != null) {
                try {
                    android.content.pm.ActivityInfo ai = pm.getActivityInfo(cn, 0);
                    if (TextUtils.isEmpty(name)) {
                        CharSequence cs = ai.loadLabel(pm);
                        name = cs != null ? cs.toString() : cn.getPackageName();
                    }
                    if (icon == null) {
                        icon = ai.loadIcon(pm);
                    }
                } catch (Throwable ignored) {}
                if (icon == null && !TextUtils.isEmpty(cn.getPackageName())) {
                    try {
                        icon = pm.getApplicationIcon(cn.getPackageName());
                    } catch (Throwable ignored) {}
                }
                if (icon == null) icon = pm.getDefaultActivityIcon();
                if (TextUtils.isEmpty(name)) {
                    name = stripKnownExtension(file.getName(), DEXSC_EXT);
                }
                sDexscCache.put(path, new CachedDexscData(
                        mtime, flen, name, cn, null, cn.getPackageName(), false,
                        decodedBmp, icon.getConstantState()));
                return new DesktopShortcutItem(
                        storageKey, cn, null, cn.getPackageName(), name, icon,
                        false, false, file, false, "application/x-dexplus-shortcut");
            }

            if (!TextUtils.isEmpty(intentStr)) {
                Intent parsedIntent = Intent.parseUri(intentStr, Intent.URI_INTENT_SCHEME);
                if (icon == null && !TextUtils.isEmpty(pkg)) {
                    try {
                        icon = pm.getApplicationIcon(pkg);
                    } catch (Throwable ignored) {}
                }
                if (icon == null) icon = pm.getDefaultActivityIcon();
                if (TextUtils.isEmpty(name)) {
                    name = stripKnownExtension(file.getName(), DEXSC_EXT);
                }
                sDexscCache.put(path, new CachedDexscData(
                        mtime, flen, name, null, parsedIntent, pkg, true,
                        decodedBmp, icon.getConstantState()));
                return new DesktopShortcutItem(
                        storageKey, null, parsedIntent, pkg, name, icon,
                        true, false, file, false, "application/x-dexplus-shortcut");
            }
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": parseDexscFile error for " + file.getName() + ": " + t);
        }
        return null;
    }

    private static DesktopShortcutItem parseUrlShortcutFile(Context context, File file, String storageKey) {
        try {
            String url = null;
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.toLowerCase(Locale.ROOT).startsWith("url=")) {
                        url = trimmed.substring(4).trim();
                        break;
                    }
                }
            }
            if (TextUtils.isEmpty(url)) return null;
            Intent viewUrl = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            viewUrl.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            String label = stripKnownExtension(file.getName(), URL_EXT);
            Drawable icon = createFileTypeIcon(context, "URL", "text/uri-list");
            return new DesktopShortcutItem(
                    storageKey, null, viewUrl, "", label, icon,
                    true, false, file, false, "text/uri-list");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String stripKnownExtension(String name, String ext) {
        if (name != null && name.toLowerCase(Locale.ROOT).endsWith(ext.toLowerCase(Locale.ROOT))) {
            return name.substring(0, name.length() - ext.length());
        }
        return name;
    }

    private static String renameFileBasedItem(Context context, DesktopShortcutItem item, String newName) {
        if (context == null || item == null || item.backingFile == null) return null;
        File oldFile = item.backingFile;
        File dir = oldFile.getParentFile();
        if (dir == null) return null;

        boolean isDexsc = oldFile.getName().toLowerCase(Locale.ROOT).endsWith(DEXSC_EXT);
        String targetFileName;
        if (isDexsc) {
            String cleanBase = DesktopFileOps.sanitizeFileName(stripKnownExtension(newName, DEXSC_EXT));
            targetFileName = cleanBase + DEXSC_EXT;
        } else {
            targetFileName = newName;
        }

        File newFile = new File(dir, targetFileName);
        boolean caseOnlyRename = oldFile.getName().equalsIgnoreCase(targetFileName)
                && !oldFile.getName().equals(targetFileName);
        if (!newFile.equals(oldFile) && !caseOnlyRename && newFile.exists()) {
            return null;
        }
        if (!newFile.equals(oldFile) && !DesktopFileOps.moveFileOrDirectory(oldFile, newFile)) {
            return null;
        }
        sDexscCache.remove(oldFile.getAbsolutePath());
        sDexscCache.remove(newFile.getAbsolutePath());
        if (isDexsc) {
            String displayName = stripKnownExtension(newName, DEXSC_EXT);
            writeDexscShortcutFile(context, dir, newFile, displayName, item.component, item.customIntent, item.getPackageName(), item.icon);
        }
        DesktopFileOps.notifyMediaScannerPaths(context, Arrays.asList(
                oldFile.getAbsolutePath(), newFile.getAbsolutePath()));

        String oldKey = item.storageKey;
        String newKey = FILE_ENTRY_PREFIX + newFile.getName();
        if (!oldKey.equals(newKey)) {
            List<String> order = readSavedKeyOrder(context);
            List<String> updatedOrder = new ArrayList<>();
            boolean replaced = false;
            for (String k : order) {
                if (k.equals(oldKey)) {
                    updatedOrder.add(newKey);
                    replaced = true;
                } else {
                    updatedOrder.add(k);
                }
            }
            if (!replaced) updatedOrder.add(newKey);
            saveShortcutList(context, new LinkedHashSet<>(updatedOrder));

            Map<String, int[]> positions = loadShortcutPositions(context);
            int[] oldPos = positions.remove(oldKey);
            if (oldPos != null) {
                positions.put(newKey, oldPos);
                saveShortcutPositions(context, positions);
            }
        }
        return newKey;
    }

    private static Drawable createFolderIcon(Context context) {
        Bitmap bmp = sFolderIconBitmap;
        if (bmp == null || bmp.isRecycled()) {
            int s = 144;
            bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);

            Paint backPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            backPaint.setColor(Color.rgb(217, 119, 6));
            Path tabPath = new Path();
            RectF tabRect = new RectF(14, 24, 68, 52);
            tabPath.addRoundRect(tabRect, 10, 10, Path.Direction.CW);
            canvas.drawPath(tabPath, backPaint);

            RectF backBody = new RectF(14, 36, 130, 114);
            canvas.drawRoundRect(backBody, 14, 14, backPaint);

            Paint frontPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            frontPaint.setColor(Color.rgb(251, 191, 36));
            RectF frontRect = new RectF(14, 46, 130, 118);
            canvas.drawRoundRect(frontRect, 14, 14, frontPaint);

            Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            highlightPaint.setColor(Color.argb(95, 255, 255, 255));
            canvas.drawRect(22, 50, 122, 54, highlightPaint);
            sFolderIconBitmap = bmp;
        }
        return new BitmapDrawable(context.getResources(), bmp);
    }

    private static Drawable createFileTypeIcon(Context context, String ext, String mime) {
        int accentColor = Color.rgb(100, 116, 139);
        int kind = 0;
        if (mime.startsWith("video/")) { accentColor = Color.rgb(139, 92, 246); kind = 1; }
        else if (mime.startsWith("image/")) { accentColor = Color.rgb(16, 185, 129); kind = 2; }
        else if (mime.startsWith("audio/")) { accentColor = Color.rgb(236, 72, 153); kind = 3; }
        else if ("application/pdf".equals(mime)) { accentColor = Color.rgb(239, 68, 68); kind = 4; }
        else if ("application/vnd.android.package-archive".equals(mime)) { accentColor = Color.rgb(34, 197, 94); kind = 5; }
        else if ("application/zip".equals(mime)) { accentColor = Color.rgb(245, 158, 11); kind = 6; }
        else if (mime.startsWith("text/") || "text/uri-list".equals(mime)) { accentColor = Color.rgb(59, 130, 246); kind = 7; }

        String badge = !TextUtils.isEmpty(ext) ? ext.toUpperCase(Locale.ROOT) : "FILE";
        if (badge.length() > 4) badge = badge.substring(0, 4);
        String cacheKey = kind + ":" + badge;
        Bitmap cached = sFileTypeIconCache.get(cacheKey);
        if (cached != null && !cached.isRecycled()) {
            return new BitmapDrawable(context.getResources(), cached);
        }

        int s = 144;
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        Paint pagePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        pagePaint.setColor(Color.rgb(248, 250, 252));
        RectF pageRect = new RectF(24, 14, 120, 130);
        canvas.drawRoundRect(pageRect, 14, 14, pagePaint);

        Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(2.5f);
        strokePaint.setColor(Color.rgb(203, 213, 225));
        canvas.drawRoundRect(pageRect, 14, 14, strokePaint);

        Paint bannerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        bannerPaint.setColor(accentColor);
        RectF bannerRect = new RectF(32, 74, 112, 112);
        canvas.drawRoundRect(bannerRect, 8, 8, bannerPaint);

        if (kind == 1) {
            Paint triPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            triPaint.setColor(accentColor);
            Path play = new Path();
            play.moveTo(62, 30);
            play.lineTo(62, 60);
            play.lineTo(88, 45);
            play.close();
            canvas.drawPath(play, triPaint);
        } else if (kind == 5) {
            drawAndroidRobotHead(canvas, 72f, 52f, 22f, Color.rgb(34, 197, 94), Color.WHITE);
        } else {
            Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            linePaint.setColor(Color.rgb(203, 213, 225));
            canvas.drawRoundRect(new RectF(36, 30, 108, 36), 3, 3, linePaint);
            canvas.drawRoundRect(new RectF(36, 44, 96, 50), 3, 3, linePaint);
            canvas.drawRoundRect(new RectF(36, 58, 84, 64), 3, 3, linePaint);
        }

        Paint txtPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        txtPaint.setColor(Color.WHITE);
        txtPaint.setFakeBoldText(true);
        txtPaint.setTextSize(badge.length() <= 3 ? 24f : 19f);
        txtPaint.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = txtPaint.getFontMetrics();
        float ty = bannerRect.centerY() - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(badge, bannerRect.centerX(), ty, txtPaint);

        sFileTypeIconCache.put(cacheKey, bmp);
        return new BitmapDrawable(context.getResources(), bmp);
    }

    private static void drawAndroidRobotHead(
            Canvas canvas,
            float cx,
            float cy,
            float radius,
            int robotColor,
            int eyeColor) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(robotColor);
        p.setStyle(Paint.Style.FILL);
        RectF head = new RectF(cx - radius, cy - radius, cx + radius, cy + radius);
        canvas.drawArc(head, 180f, 180f, true, p);

        Paint antPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        antPaint.setColor(robotColor);
        antPaint.setStrokeWidth(Math.max(2f, radius * 0.14f));
        antPaint.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawLine(cx - radius * 0.42f, cy - radius * 0.72f, cx - radius * 0.74f, cy - radius * 1.18f, antPaint);
        canvas.drawLine(cx + radius * 0.42f, cy - radius * 0.72f, cx + radius * 0.74f, cy - radius * 1.18f, antPaint);

        Paint eyePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        eyePaint.setColor(eyeColor);
        float eyeR = Math.max(1.5f, radius * 0.13f);
        canvas.drawCircle(cx - radius * 0.40f, cy - radius * 0.36f, eyeR, eyePaint);
        canvas.drawCircle(cx + radius * 0.40f, cy - radius * 0.36f, eyeR, eyePaint);
    }

    private static Bitmap makeApkBadgedBitmap(Bitmap appIconBmp, int sizePx) {
        if (appIconBmp == null || sizePx <= 0) return null;
        Bitmap out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);

        float margin = sizePx * 0.04f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(appIconBmp, null, new RectF(margin, margin, sizePx - margin, sizePx - margin), p);

        // Distinct green Android mascot badge in the bottom-right corner
        float badgeR = sizePx * 0.21f;
        float bx = sizePx - badgeR - sizePx * 0.03f;
        float by = sizePx - badgeR - sizePx * 0.03f;

        Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        bgPaint.setColor(Color.rgb(22, 163, 74));
        canvas.drawCircle(bx, by, badgeR, bgPaint);

        Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(Math.max(2f, sizePx * 0.025f));
        ringPaint.setColor(Color.WHITE);
        canvas.drawCircle(bx, by, badgeR - ringPaint.getStrokeWidth() * 0.5f, ringPaint);

        drawAndroidRobotHead(canvas, bx, by + badgeR * 0.26f, badgeR * 0.58f, Color.WHITE, Color.rgb(22, 163, 74));
        return out;
    }

    private static void scheduleAsyncThumbnailIfNeeded(
            final Context context,
            final DesktopShortcutItem item,
            final ImageView iconView,
            final int iconSizePx) {
        if (item == null || item.backingFile == null || iconView == null) return;
        final String mime = item.mimeType != null ? item.mimeType : "";
        final String ext = DesktopFileOps.getFileExtension(item.backingFile.getName());
        final boolean isImage = mime.startsWith("image/");
        final boolean isVideo = mime.startsWith("video/");
        final boolean isApk = "apk".equals(ext) || "application/vnd.android.package-archive".equals(mime);
        if (!isImage && !isVideo && !isApk) return;

        final File f = item.backingFile;
        final String cacheKey = f.getAbsolutePath() + ":" + f.lastModified() + ":" + f.length();
        iconView.setTag(item.storageKey);

        Bitmap cached = sThumbCache.get(cacheKey);
        if (cached != null && !cached.isRecycled()) {
            iconView.setImageDrawable(new BitmapDrawable(context.getResources(), cached));
            return;
        }

        final int targetPx = Math.max(96, Math.min(220, iconSizePx * 2));
        sThumbExecutor.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap generated = null;
                try {
                    if (isImage) {
                        BitmapFactory.Options opts = new BitmapFactory.Options();
                        opts.inJustDecodeBounds = true;
                        BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
                        int sample = 1;
                        while ((opts.outWidth / sample) > targetPx * 2 || (opts.outHeight / sample) > targetPx * 2) {
                            sample *= 2;
                        }
                        opts.inJustDecodeBounds = false;
                        opts.inSampleSize = sample;
                        Bitmap decoded = BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
                        if (decoded != null) {
                            generated = makeRoundedSquareThumb(decoded, targetPx, false);
                            if (decoded != generated) decoded.recycle();
                        }
                    } else if (isVideo) {
                        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                        try {
                            mmr.setDataSource(f.getAbsolutePath());
                            Bitmap frame = mmr.getFrameAtTime(1000000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                            if (frame == null) frame = mmr.getFrameAtTime(0L);
                            if (frame != null) {
                                generated = makeRoundedSquareThumb(frame, targetPx, true);
                                if (frame != generated) frame.recycle();
                            }
                        } finally {
                            try {
                                mmr.release();
                            } catch (Throwable ignored) {}
                        }
                    } else if (isApk) {
                        PackageManager pm = context.getPackageManager();
                        PackageInfo pi = pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
                        if (pi != null && pi.applicationInfo != null) {
                            ApplicationInfo ai = pi.applicationInfo;
                            ai.sourceDir = f.getAbsolutePath();
                            ai.publicSourceDir = f.getAbsolutePath();
                            Drawable apkIcon = ai.loadIcon(pm);
                            if (apkIcon != null) {
                                Bitmap rawBmp = drawableToBitmap(apkIcon, targetPx);
                                if (rawBmp != null) {
                                    generated = makeApkBadgedBitmap(rawBmp, targetPx);
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {}

                if (generated != null && !generated.isRecycled()) {
                    sThumbCache.put(cacheKey, generated);
                    final Bitmap ready = generated;
                    sMainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (iconView.isAttachedToWindow() && item.storageKey.equals(iconView.getTag())) {
                                iconView.setImageDrawable(new BitmapDrawable(context.getResources(), ready));
                            }
                        }
                    });
                }
            }
        });
    }

    private static Bitmap makeRoundedSquareThumb(Bitmap src, int sizePx, boolean drawPlayBadge) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        if (sw <= 0 || sh <= 0) return null;
        Bitmap out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);

        Path clipPath = new Path();
        RectF bounds = new RectF(2, 2, sizePx - 2, sizePx - 2);
        clipPath.addRoundRect(bounds, sizePx * 0.14f, sizePx * 0.14f, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clipPath);

        float scale = Math.max(bounds.width() / sw, bounds.height() / sh);
        float dw = sw * scale;
        float dh = sh * scale;
        float dx = bounds.left + (bounds.width() - dw) * 0.5f;
        float dy = bounds.top + (bounds.height() - dh) * 0.5f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(src, null, new RectF(dx, dy, dx + dw, dy + dh), p);
        canvas.restore();

        Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(Math.max(2f, sizePx * 0.02f));
        border.setColor(Color.argb(140, 255, 255, 255));
        canvas.drawRoundRect(bounds, sizePx * 0.14f, sizePx * 0.14f, border);

        if (drawPlayBadge) {
            float cx = sizePx * 0.5f;
            float cy = sizePx * 0.5f;
            float r = sizePx * 0.22f;
            Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            circlePaint.setColor(Color.argb(165, 15, 23, 42));
            canvas.drawCircle(cx, cy, r, circlePaint);

            Paint triPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            triPaint.setColor(Color.WHITE);
            Path tri = new Path();
            tri.moveTo(cx - r * 0.32f, cy - r * 0.48f);
            tri.lineTo(cx - r * 0.32f, cy + r * 0.48f);
            tri.lineTo(cx + r * 0.56f, cy);
            tri.close();
            canvas.drawPath(tri, triPaint);
        }
        return out;
    }

    private static String buildCustomShortcutStorageKey(String label, Intent intent) {
        String uri = intent.toUri(Intent.URI_INTENT_SCHEME);
        long hash = 1125899906842597L;
        String seed = (label != null ? label : "") + "|" + uri;
        for (int i = 0; i < seed.length(); i++) {
            hash = 31L * hash + seed.charAt(i);
        }
        return CUSTOM_SHORTCUT_PREFIX + Long.toHexString(hash);
    }

    private static File getCustomShortcutDir(Context context) {
        String dirName = LauncherDexTaskbarHook.isBuiltInDisplay(context)
                ? CUSTOM_SHORTCUT_DIR
                : EXTERNAL_CUSTOM_SHORTCUT_DIR;
        File dir = new File(context.getFilesDir(), dirName);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    private static String sanitizeFileId(String key) {
        return key.replaceAll("[^a-zA-Z0-9_-]", "_");
    }

    private static String saveAndAddCustomShortcutWithKey(
            Context context,
            String key,
            String label,
            Intent intent,
            Drawable icon,
            String pkg) {
        if (isFileBasedDesktop(context)) {
            File dir = getDesktopDirectory(context);
            List<DesktopShortcutItem> current = loadDesktopShortcuts(context);
            String targetUri = intent != null ? intent.toUri(Intent.URI_INTENT_SCHEME) : "";
            for (DesktopShortcutItem existing : current) {
                if (existing.isCustomShortcut && existing.customIntent != null && existing.backingFile != null
                        && targetUri.equals(existing.customIntent.toUri(Intent.URI_INTENT_SCHEME))) {
                    writeDexscShortcutFile(context, dir, existing.backingFile, label, null, intent, pkg, icon);
                    return existing.storageKey;
                }
            }
            File created = writeDexscShortcutFile(context, dir, null, label, null, intent, pkg, icon);
            if (created != null) {
                String fileKey = FILE_ENTRY_PREFIX + created.getName();
                List<String> keys = readSavedKeyOrder(context);
                if (!keys.contains(fileKey)) {
                    keys.add(fileKey);
                    saveShortcutList(context, new LinkedHashSet<>(keys));
                }
                return fileKey;
            }
            return null;
        }
        try {
            File dir = getCustomShortcutDir(context);
            String fileId = sanitizeFileId(key);
            File metaFile = new File(dir, fileId + ".meta");
            String meta = (label != null ? label.replace('\n', ' ') : "Shortcut") + "\n"
                    + intent.toUri(Intent.URI_INTENT_SCHEME) + "\n"
                    + (pkg != null ? pkg : "") + "\n";
            DesktopFileOps.atomicWriteUtf8(metaFile, meta);

            if (icon != null) {
                Bitmap bmp = drawableToBitmap(icon, 192);
                if (bmp != null) {
                    File iconFile = new File(dir, fileId + ".png");
                    try (FileOutputStream fos = new FileOutputStream(iconFile)) {
                        bmp.compress(Bitmap.CompressFormat.PNG, 95, fos);
                    }
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": saveAndAddCustomShortcut error: " + t);
        }
        return addShortcutToDesktop(context, key) ? key : null;
    }

    private static DesktopShortcutItem loadCustomShortcut(Context context, String key) {
        try {
            File dir = getCustomShortcutDir(context);
            String fileId = sanitizeFileId(key);
            File metaFile = new File(dir, fileId + ".meta");
            if (!metaFile.exists()) return null;

            String label;
            String intentUri;
            String pkg;
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(new FileInputStream(metaFile), StandardCharsets.UTF_8))) {
                label = br.readLine();
                intentUri = br.readLine();
                pkg = br.readLine();
            }
            if (TextUtils.isEmpty(intentUri)) return null;
            Intent intent = Intent.parseUri(intentUri, Intent.URI_INTENT_SCHEME);

            Drawable icon = null;
            File iconFile = new File(dir, fileId + ".png");
            if (iconFile.exists()) {
                Bitmap bmp = BitmapFactory.decodeFile(iconFile.getAbsolutePath());
                if (bmp != null) {
                    icon = new BitmapDrawable(context.getResources(), bmp);
                }
            }
            if (icon == null && !TextUtils.isEmpty(pkg)) {
                try {
                    icon = context.getPackageManager().getApplicationIcon(pkg);
                } catch (Throwable ignored) {}
            }
            if (icon == null) {
                icon = context.getPackageManager().getDefaultActivityIcon();
            }
            return new DesktopShortcutItem(
                    key,
                    intent,
                    pkg,
                    !TextUtils.isEmpty(label) ? label : "Shortcut",
                    icon
            );
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": loadCustomShortcut error: " + t);
            return null;
        }
    }

    private static void deleteCustomShortcutFiles(Context context, String key) {
        if (context == null || key == null || !key.startsWith(CUSTOM_SHORTCUT_PREFIX)) return;
        try {
            File dir = getCustomShortcutDir(context);
            String fileId = sanitizeFileId(key);
            //noinspection ResultOfMethodCallIgnored
            new File(dir, fileId + ".meta").delete();
            //noinspection ResultOfMethodCallIgnored
            new File(dir, fileId + ".png").delete();
        } catch (Throwable ignored) {}
    }

    private static boolean isSupportedDragEvent(DragEvent event) {
        if (event == null) return false;
        Object local = event.getLocalState();
        if (local instanceof ClassicDexDesktopView.DragSession) return true;
        if (extractHoneyDragInfo(event) != null) return true;
        int action = event.getAction();
        if (action == DragEvent.ACTION_DRAG_STARTED) {
            try {
                if (event.getClipDescription() != null) return true;
                if (event.getClipData() != null && event.getClipData().getItemCount() > 0) return true;
            } catch (Throwable ignored) {}
            return false;
        }
        if (action == DragEvent.ACTION_DROP) {
            try {
                if (event.getClipData() != null && event.getClipData().getItemCount() > 0) return true;
                if (event.getClipDescription() != null) return true;
            } catch (Throwable ignored) {}
            return false;
        }
        return true;
    }

    private static Activity unwrapActivity(Context ctx) {
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof Activity) return (Activity) ctx;
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return ctx instanceof Activity ? (Activity) ctx : null;
    }

    private static File resolveLocalFileFromText(CharSequence text) {
        if (text == null) return null;
        String s = text.toString().trim();
        if (s.isEmpty()) return null;
        if (s.startsWith("file://")) {
            try {
                String p = Uri.parse(s).getPath();
                if (!TextUtils.isEmpty(p)) {
                    File f = new File(p);
                    if (f.exists() && DesktopFileOps.isWithinSharedExternalStorage(f)) return f;
                }
            } catch (Throwable ignored) {}
        }
        if (s.startsWith("/storage/") || s.startsWith("/sdcard/")) {
            File f = new File(s);
            if (f.exists() && DesktopFileOps.isWithinSharedExternalStorage(f)) return f;
        }
        return null;
    }

    private static File resolveLocalFileFromUri(Context ctx, Uri uri) {
        if (uri == null) return null;
        String scheme = uri.getScheme();
        if ("file".equalsIgnoreCase(scheme)) {
            String p = uri.getPath();
            if (!TextUtils.isEmpty(p)) {
                File f = new File(p);
                if (f.exists() && DesktopFileOps.isWithinSharedExternalStorage(f)) return f;
            }
            return null;
        }
        if (!"content".equalsIgnoreCase(scheme)) {
            return null;
        }
        String authority = uri.getAuthority();
        String path = uri.getPath();

        // Samsung My Files FileProvider (res/8K.xml: "external" -> "/", "device_storage" -> "../externalStorage")
        if ("com.sec.android.app.myfiles.FileProvider".equals(authority) && !TextUtils.isEmpty(path)) {
            if (path.startsWith("/external/")) {
                File f = new File("/" + path.substring("/external/".length()));
                if (f.exists() && DesktopFileOps.isWithinSharedExternalStorage(f)) return f;
            } else if (path.startsWith("/device_storage/")) {
                File extParent = Environment.getExternalStorageDirectory().getParentFile();
                if (extParent != null) {
                    File f = new File(extParent, path.substring("/device_storage/".length()));
                    if (f.exists() && DesktopFileOps.isWithinSharedExternalStorage(f)) return f;
                }
            }
        }

        // Android ExternalStorageDocumentsProvider ("primary:rel/path" or "<vol>:rel/path")
        if ("com.android.externalstorage.documents".equals(authority) && !TextUtils.isEmpty(path)) {
            String docId = null;
            int docIdx = path.indexOf("/document/");
            if (docIdx >= 0) {
                docId = path.substring(docIdx + "/document/".length());
            } else {
                int treeIdx = path.indexOf("/tree/");
                if (treeIdx >= 0) {
                    docId = path.substring(treeIdx + "/tree/".length());
                }
            }
            if (!TextUtils.isEmpty(docId)) {
                int colon = docId.indexOf(':');
                if (colon > 0) {
                    String vol = docId.substring(0, colon);
                    String rel = docId.substring(colon + 1);
                    File base = "primary".equalsIgnoreCase(vol)
                            ? Environment.getExternalStorageDirectory()
                            : new File("/storage/" + vol);
                    File f = TextUtils.isEmpty(rel) ? base : new File(base, rel);
                    if (f.exists() && DesktopFileOps.isWithinSharedExternalStorage(f)) return f;
                }
            }
        }

        // Fallback: query _data column from MediaStore / content providers
        if (ctx != null) {
            try (Cursor c = ctx.getContentResolver().query(uri, new String[]{"_data"}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    String dataPath = c.getString(0);
                    if (!TextUtils.isEmpty(dataPath)) {
                        File f = new File(dataPath);
                        if (f.exists() && DesktopFileOps.isWithinSharedExternalStorage(f)) return f;
                    }
                }
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static File copyUriToDestination(Context ctx, Uri uri, File destDir) {
        if (ctx == null || uri == null || destDir == null || !destDir.isDirectory()) return null;
        String displayName = null;
        try (Cursor c = ctx.getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                displayName = c.getString(0);
            }
        } catch (Throwable ignored) {}
        if (TextUtils.isEmpty(displayName)) {
            displayName = uri.getLastPathSegment();
        }
        if (TextUtils.isEmpty(displayName)) {
            displayName = "Dropped File";
        }
        String cleanName = DesktopFileOps.sanitizeFileName(displayName);
        if (TextUtils.isEmpty(cleanName)) cleanName = "Dropped File";

        File dest = DesktopFileOps.uniqueChildFile(destDir, cleanName);
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            try (OutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                }
            }
            return dest;
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": copyUriToDestination error for " + uri + ": " + t);
            //noinspection ResultOfMethodCallIgnored
            if (dest.exists()) dest.delete();
            return null;
        }
    }

    private static void removeDesktopKeysWithoutDeletingFiles(Context context, List<String> storageKeys) {
        if (context == null || storageKeys == null || storageKeys.isEmpty()) return;
        List<String> keys = readSavedKeyOrder(context);
        boolean orderChanged = keys.removeAll(storageKeys);
        if (orderChanged) {
            saveShortcutList(context, new LinkedHashSet<>(keys));
        }
        Map<String, int[]> positions = loadShortcutPositions(context);
        boolean posChanged = false;
        for (String k : storageKeys) {
            if (positions.remove(k) != null) {
                posChanged = true;
            }
        }
        if (posChanged) {
            saveShortcutPositions(context, positions);
        }
    }

    /** Builds a cross-app ClipData payload with MediaStore URIs for dragged Desktop files. */
    private static ClipData buildExternalDragClipData(Context ctx, List<DesktopShortcutItem> items) {
        if (ctx == null || items == null || items.isEmpty()) return null;
        List<Uri> uris = new ArrayList<>();
        List<File> files = new ArrayList<>();
        LinkedHashSet<String> mimeSet = new LinkedHashSet<>();
        List<String> unindexedPaths = new ArrayList<>();

        for (DesktopShortcutItem di : items) {
            if (di == null || di.isDirectory || di.backingFile == null || !di.backingFile.isFile()) {
                continue;
            }
            Uri mediaUri = DesktopFileOps.queryMediaStoreFileUri(ctx, di.backingFile);
            if (mediaUri == null) {
                if (items.size() == 1) {
                    mediaUri = DesktopFileOps.resolveContentUriForFile(ctx, di.backingFile, 90L);
                } else {
                    unindexedPaths.add(di.backingFile.getAbsolutePath());
                }
            }
            if (mediaUri == null) continue;
            uris.add(mediaUri);
            files.add(di.backingFile);
            mimeSet.add(DesktopFileOps.guessMimeTypeForDragFile(di.backingFile));
        }
        if (!unindexedPaths.isEmpty()) {
            DesktopFileOps.notifyMediaScannerPaths(ctx, unindexedPaths);
        }
        if (uris.isEmpty()) return null;

        if (mimeSet.isEmpty()) {
            mimeSet.add("application/octet-stream");
        }
        ClipDescription desc = new ClipDescription("selectedUri", mimeSet.toArray(new String[0]));
        try {
            PersistableBundle extras = new PersistableBundle();
            extras.putString("path", files.get(0).getAbsolutePath());
            extras.putBoolean("dexplus_desktop_drag", true);
            desc.setExtras(extras);
        } catch (Throwable ignored) {}
        ClipData clip = new ClipData(desc, new ClipData.Item(uris.get(0)));
        for (int i = 1; i < uris.size(); i++) {
            clip.addItem(new ClipData.Item(uris.get(i)));
        }
        return clip;
    }

    /** Returns true only when Samsung My Files is the top/foreground task (avoids false positives). */
    private static boolean isMyFilesTopTask(Context ctx) {
        if (ctx == null) return false;
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return false;
            @SuppressWarnings("deprecation")
            List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(2);
            if (tasks != null && !tasks.isEmpty()) {
                ActivityManager.RunningTaskInfo top = tasks.get(0);
                if (top != null) {
                    String topPkg = top.topActivity != null ? top.topActivity.getPackageName() : null;
                    String basePkg = top.baseActivity != null ? top.baseActivity.getPackageName() : null;
                    if ("com.sec.android.app.myfiles".equals(topPkg)
                            || "com.sec.android.app.myfiles".equals(basePkg)) {
                        return true;
                    }
                    // In desktop freeform mode the launcher may still be at index 0 for a few ms while My Files is at index 1
                    if ("com.sec.android.app.launcher".equals(topPkg) && tasks.size() > 1) {
                        ActivityManager.RunningTaskInfo second = tasks.get(1);
                        if (second != null) {
                            String sTop = second.topActivity != null ? second.topActivity.getPackageName() : null;
                            String sBase = second.baseActivity != null ? second.baseActivity.getPackageName() : null;
                            return "com.sec.android.app.myfiles".equals(sTop)
                                    || "com.sec.android.app.myfiles".equals(sBase);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean isExcludedExternalCopyPath(
            String path,
            String srcPath,
            String srcPrefix,
            String desktopPath) {
        if (TextUtils.isEmpty(path)) return true;
        if (path.equals(srcPath) || path.startsWith(srcPrefix)) return true;
        if (path.equals(desktopPath)) return true;
        if (path.contains("/.Trash/") || path.contains("/.!%#@$/")) return true;
        int lastSlash = path.lastIndexOf('/');
        return lastSlash > 0 && desktopPath.equals(path.substring(0, lastSlash));
    }

    private static boolean findVerifiedExternalCopy(
            Context ctx,
            File srcFile,
            boolean isDir,
            long expectedSize,
            int expectedDirCount,
            long minEpochSec,
            String desktopPath,
            boolean[] inProgressOut) {
        if (ctx == null || srcFile == null || TextUtils.isEmpty(desktopPath)) return false;
        if (isDir && expectedDirCount <= 0) return false;
        String srcName = srcFile.getName();
        String srcPath = srcFile.getAbsolutePath();
        String srcPrefix = srcPath.endsWith("/") ? srcPath : (srcPath + "/");
        Uri table = MediaStore.Files.getContentUri("external");
        String minStr = String.valueOf(minEpochSec);
        String selection = "(" + MediaStore.MediaColumns.DATE_ADDED + ">=?"
                + " OR " + MediaStore.MediaColumns.DATE_MODIFIED + ">=?)";
        String[] selectionArgs = new String[]{minStr, minStr};

        try (Cursor c = ctx.getContentResolver().query(
                table,
                new String[]{MediaStore.MediaColumns.DATA},
                selection,
                selectionArgs,
                MediaStore.MediaColumns._ID + " DESC")) {
            if (c == null) return false;
            while (c.moveToNext()) {
                String dataPath = c.getString(0);
                if (isExcludedExternalCopyPath(dataPath, srcPath, srcPrefix, desktopPath)) {
                    continue;
                }
                File dest = new File(dataPath);
                if (!dest.exists()) continue;
                if (!isDir) {
                    if (dest.isFile() && matchesCopiedEntryName(srcName, dest.getName(), false)) {
                        long destLen = dest.length();
                        if (destLen == expectedSize) {
                            return true;
                        }
                        if (destLen < expectedSize && inProgressOut != null && inProgressOut.length > 0) {
                            inProgressOut[0] = true;
                        }
                    }
                } else {
                    File cur = dest;
                    for (int depth = 0; cur != null && depth < 6; depth++, cur = cur.getParentFile()) {
                        String curPath = cur.getAbsolutePath();
                        if (isExcludedExternalCopyPath(curPath, srcPath, srcPrefix, desktopPath)) break;
                        if (cur.isDirectory() && matchesCopiedEntryName(srcName, cur.getName(), true)) {
                            if (DesktopFileOps.countRegularFiles(cur, expectedDirCount + 1) >= expectedDirCount) {
                                return true;
                            }
                            if (inProgressOut != null && inProgressOut.length > 0) {
                                inProgressOut[0] = true;
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean matchesCopiedEntryName(String srcName, String destName, boolean isDir) {
        if (TextUtils.isEmpty(srcName) || TextUtils.isEmpty(destName)) return false;
        if (srcName.equals(destName)) return true;

        String base = srcName;
        String ext = "";
        if (!isDir) {
            int dot = srcName.lastIndexOf('.');
            if (dot > 0) {
                base = srcName.substring(0, dot);
                ext = srcName.substring(dot);
            }
        }
        if (!destName.startsWith(base) || (!ext.isEmpty() && !destName.endsWith(ext))) {
            return false;
        }
        String middle = destName.substring(base.length(), destName.length() - ext.length()).trim();
        if (!middle.startsWith("(") || !middle.endsWith(")") || middle.length() < 3) {
            return false;
        }
        for (int i = 1; i < middle.length() - 1; i++) {
            if (!Character.isDigit(middle.charAt(i))) return false;
        }
        return true;
    }

    private static boolean isHoneyDragInfo(Object obj) {
        return obj != null && "com.honeyspace.sdk.DragInfo".equals(obj.getClass().getName());
    }

    private static Object extractHoneyDragInfo(DragEvent event) {
        if (event != null && isHoneyDragInfo(event.getLocalState())) {
            return event.getLocalState();
        }
        Object cached = sLastHoneyDragInfo;
        if (isHoneyDragInfo(cached) && (SystemClock.uptimeMillis() - sLastHoneyDragTime) < 60000L) {
            return cached;
        }
        return null;
    }

    private static String addClipIntentToWorkspace(Context ctx, Intent clipIntent, Integer targetCol, Integer targetRow) {
        if (ctx == null || clipIntent == null) return null;
        try {
            // 1. Direct ComponentName inside ClipData intent
            ComponentName cn = clipIntent.getComponent();
            if (cn == null) {
                Object compExtra = clipIntent.getParcelableExtra("android.intent.extra.COMPONENT_NAME");
                if (compExtra instanceof ComponentName) cn = (ComponentName) compExtra;
            }

            // 2. Unwrap PendingIntent if Samsung DeX / OverlayApps packed EXTRA_PENDING_INTENT
            if (cn == null && clipIntent.hasExtra("android.intent.extra.PENDING_INTENT")) {
                Object piObj = clipIntent.getParcelableExtra("android.intent.extra.PENDING_INTENT");
                if (piObj instanceof PendingIntent) {
                    PendingIntent pi = (PendingIntent) piObj;
                    try {
                        Object inner = XposedHelpers.callMethod(pi, "getIntent");
                        if (inner instanceof Intent && ((Intent) inner).getComponent() != null) {
                            cn = ((Intent) inner).getComponent();
                        }
                    } catch (Throwable ignored) {}
                    if (cn == null) {
                        String creatorPkg = pi.getCreatorPackage();
                        if (!TextUtils.isEmpty(creatorPkg)) {
                            Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(creatorPkg);
                            if (launch != null) cn = launch.getComponent();
                        }
                    }
                }
            }

            if (cn != null) {
                String flat = cn.flattenToString();
                String resolvedKey = addShortcutToDesktopWithKey(ctx, flat, null, null);
                String effectiveKey = resolvedKey != null ? resolvedKey : flat;
                if (targetCol != null && targetRow != null) {
                    assignOrSwapSlot(ctx, effectiveKey, targetCol, targetRow);
                }
                return effectiveKey;
            }

            // 3. Pinned / deep shortcut extras packed in ClipData intent
            String scId = clipIntent.getStringExtra("shortcut_id");
            if (TextUtils.isEmpty(scId)) scId = clipIntent.getStringExtra("android.intent.extra.shortcut.ID");
            String pkg = clipIntent.getStringExtra(Intent.EXTRA_PACKAGE_NAME);
            if (TextUtils.isEmpty(pkg)) pkg = clipIntent.getPackage();
            if (!TextUtils.isEmpty(scId) && !TextUtils.isEmpty(pkg)) {
                Intent deep = new Intent(Intent.ACTION_MAIN);
                deep.addCategory("com.android.launcher3.DEEP_SHORTCUT");
                deep.setPackage(pkg);
                deep.putExtra("shortcut_id", scId);
                String label = clipIntent.getStringExtra(Intent.EXTRA_SHORTCUT_NAME);
                if (TextUtils.isEmpty(label)) label = pkg;
                String key = buildCustomShortcutStorageKey(label, deep);
                String resolvedKey = saveAndAddCustomShortcutWithKey(ctx, key, label, deep, null, pkg);
                String effectiveKey = resolvedKey != null ? resolvedKey : key;
                if (targetCol != null && targetRow != null) {
                    assignOrSwapSlot(ctx, effectiveKey, targetCol, targetRow);
                }
                return effectiveKey;
            }
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": addClipIntentToWorkspace error: " + t);
        }
        return null;
    }

    private static Map<String, int[]> parsePositionsText(String raw) {
        Map<String, int[]> map = new HashMap<>();
        if (TextUtils.isEmpty(raw)) return map;
        for (String line : raw.split("\n")) {
            int tab = line.lastIndexOf('\t');
            if (tab <= 0 || tab >= line.length() - 1) continue;
            String key = line.substring(0, tab);
            String[] coords = line.substring(tab + 1).split(",");
            if (coords.length != 2) continue;
            try {
                int c = Integer.parseInt(coords[0].trim());
                int r = Integer.parseInt(coords[1].trim());
                if (c >= 0 && r >= 0) {
                    map.put(key, new int[]{c, r});
                }
            } catch (NumberFormatException ignored) {}
        }
        return map;
    }

    private static String serializePositionsText(Map<String, int[]> positions) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, int[]> e : positions.entrySet()) {
            String key = e.getKey();
            int[] pos = e.getValue();
            if (TextUtils.isEmpty(key) || pos == null || pos.length != 2) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(key).append('\t').append(pos[0]).append(',').append(pos[1]);
        }
        return sb.toString();
    }

    private static Map<String, int[]> loadPrefsShortcutPositions(Context context) {
        String raw = getDesktopPrefs(context).getString(KEY_SHORTCUT_POSITIONS, "");
        return parsePositionsText(raw);
    }

    private static void saveFileShortcutPositions(File dir, Map<String, int[]> positions) {
        File layoutFile = new File(dir, DOTFILE_LAYOUT);
        DesktopFileOps.atomicWriteUtf8(layoutFile, serializePositionsText(positions));
    }

    private static Map<String, int[]> loadShortcutPositions(Context context) {
        if (isFileBasedDesktop(context)) {
            File layoutFile = new File(getDesktopDirectory(context), DOTFILE_LAYOUT);
            if (!layoutFile.exists()) return new HashMap<>();
            return parsePositionsText(DesktopFileOps.readUtf8File(layoutFile));
        }
        return loadPrefsShortcutPositions(context);
    }

    private static void notifyPeerDesktopsForSharedFolder(Context sourceCtx, File dir) {
        if (sourceCtx == null || dir == null) return;
        final int sourceDisplayId = LauncherDexTaskbarHook.getContextDisplayId(sourceCtx);
        final String targetPath = ModConfig.normalizeDesktopFolderPath(dir.getAbsolutePath());
        final List<ClassicDexDesktopView> peers = new ArrayList<ClassicDexDesktopView>();
        synchronized (sDesktopByDisplay) {
            for (Map.Entry<Integer, FrameLayout> entry : sDesktopByDisplay.entrySet()) {
                Integer dispId = entry.getKey();
                FrameLayout container = entry.getValue();
                if (dispId == null || dispId.intValue() == sourceDisplayId || container == null) {
                    continue;
                }
                View existing = container.findViewWithTag(TAG_DEX_DESKTOP_VIEW);
                if (!(existing instanceof ClassicDexDesktopView)) continue;
                ClassicDexDesktopView peer = (ClassicDexDesktopView) existing;
                Context peerCtx = peer.getContext();
                if (peerCtx == null || !isFileBasedDesktop(peerCtx)) continue;
                File peerDir = getDesktopDirectory(peerCtx);
                if (peerDir != null && targetPath.equals(
                        ModConfig.normalizeDesktopFolderPath(peerDir.getAbsolutePath()))) {
                    peers.add(peer);
                }
            }
        }
        if (peers.isEmpty()) return;
        sMainHandler.post(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < peers.size(); i++) {
                    ClassicDexDesktopView peer = peers.get(i);
                    if (peer != null && peer.isAttachedToWindow()) {
                        peer.rebuildGridAsync();
                    }
                }
            }
        });
    }

    private static void saveShortcutPositions(Context context, Map<String, int[]> positions) {
        saveShortcutPositions(context, positions, true);
    }

    private static void saveShortcutPositions(Context context, Map<String, int[]> positions, boolean notifyPeers) {
        if (isFileBasedDesktop(context)) {
            File dir = getDesktopDirectory(context);
            saveFileShortcutPositions(dir, positions);
            if (notifyPeers) {
                notifyPeerDesktopsForSharedFolder(context, dir);
            }
            return;
        }
        getDesktopPrefs(context).edit().putString(KEY_SHORTCUT_POSITIONS, serializePositionsText(positions)).commit();
    }

    /**
     * Resolves display placements non-destructively: icons saved in wider columns (>= cols)
     * are temporarily reflowed into free visible slots in-memory without overwriting their
     * saved wide-screen coordinates in .dexplus_layout.
     */
    private static Map<String, int[]> resolveGridPlacements(
            Context context,
            List<DesktopShortcutItem> items,
            int cols,
            int minRows) {
        Map<String, int[]> saved = loadShortcutPositions(context);
        Map<String, int[]> resolved = new HashMap<>();
        Map<String, int[]> persisted = new HashMap<>();
        Set<String> occupied = new HashSet<>();
        boolean persistedChanged = false;

        // Pass 1: place valid in-bounds non-colliding saved positions
        for (DesktopShortcutItem item : items) {
            int[] pos = saved.get(item.storageKey);
            if (pos != null && pos[0] >= 0 && pos[1] >= 0) {
                if (pos[0] < cols) {
                    String slotId = pos[0] + "," + pos[1];
                    if (occupied.add(slotId)) {
                        int[] copy = new int[]{pos[0], pos[1]};
                        resolved.put(item.storageKey, copy);
                        persisted.put(item.storageKey, copy);
                    } else {
                        persistedChanged = true;
                    }
                } else {
                    // Out-of-bounds on current narrower viewport: preserve original wide coordinates in persisted!
                    persisted.put(item.storageKey, new int[]{pos[0], pos[1]});
                }
            }
        }

        // Pass 2: assign free slots for new, colliding, or temporarily reflowed items
        for (DesktopShortcutItem item : items) {
            if (resolved.containsKey(item.storageKey)) continue;
            int[] free = findFirstFreeSlot(occupied, cols, minRows);
            occupied.add(free[0] + "," + free[1]);
            resolved.put(item.storageKey, free);
            if (!persisted.containsKey(item.storageKey)) {
                persisted.put(item.storageKey, free);
                persistedChanged = true;
            }
        }

        if (!items.isEmpty() && (persistedChanged || saved.size() != persisted.size())) {
            saveShortcutPositions(context, persisted, false);
        }
        return resolved;
    }

    private static int[] findFirstFreeSlot(Set<String> occupied, int cols, int minRows) {
        for (int c = 0; c < cols; c++) {
            for (int r = 0; r < minRows; r++) {
                if (!occupied.contains(c + "," + r)) {
                    return new int[]{c, r};
                }
            }
        }
        for (int r = minRows; ; r++) {
            for (int c = 0; c < cols; c++) {
                if (!occupied.contains(c + "," + r)) {
                    return new int[]{c, r};
                }
            }
        }
    }

    private static void assignOrSwapSlot(Context context, String draggedKey, int targetCol, int targetRow) {
        if (context == null || TextUtils.isEmpty(draggedKey) || targetCol < 0 || targetRow < 0) return;
        DesktopGridMetrics gm = computeDesktopGridMetrics(context, 0, 0);
        int cols = gm.cols;
        int rows = gm.rows;
        int clampedCol = Math.min(cols - 1, targetCol);

        List<DesktopShortcutItem> items = loadDesktopShortcuts(context);
        Map<String, int[]> placements = resolveGridPlacements(context, items, cols, rows);

        int[] draggedOldPos = placements.get(draggedKey);
        String occupantKey = null;
        for (Map.Entry<String, int[]> e : placements.entrySet()) {
            int[] pos = e.getValue();
            if (pos != null && pos[0] == clampedCol && pos[1] == targetRow) {
                occupantKey = e.getKey();
                break;
            }
        }

        if (draggedKey.equals(occupantKey)) return;

        if (occupantKey != null) {
            if (draggedOldPos != null) {
                placements.put(occupantKey, new int[]{draggedOldPos[0], draggedOldPos[1]});
            } else {
                Set<String> occupied = new HashSet<>();
                for (Map.Entry<String, int[]> e : placements.entrySet()) {
                    if (!occupantKey.equals(e.getKey())) {
                        occupied.add(e.getValue()[0] + "," + e.getValue()[1]);
                    }
                }
                occupied.add(clampedCol + "," + targetRow);
                placements.put(occupantKey, findFirstFreeSlot(occupied, cols, rows));
            }
        }
        placements.put(draggedKey, new int[]{clampedCol, targetRow});
        saveShortcutPositions(context, placements);
    }

    private static void moveMultipleSlots(Context context, List<String> draggedKeys, int rawDCol, int rawDRow) {
        if (context == null || draggedKeys == null || draggedKeys.isEmpty()) return;
        DesktopGridMetrics gm = computeDesktopGridMetrics(context, 0, 0);
        int cols = gm.cols;
        int rows = gm.rows;

        List<DesktopShortcutItem> items = loadDesktopShortcuts(context);
        Map<String, int[]> placements = resolveGridPlacements(context, items, cols, rows);

        int minCol = Integer.MAX_VALUE, maxCol = Integer.MIN_VALUE, minRow = Integer.MAX_VALUE;
        List<String> validDragged = new ArrayList<>();
        for (String k : draggedKeys) {
            int[] p = placements.get(k);
            if (p != null) {
                validDragged.add(k);
                if (p[0] < minCol) minCol = p[0];
                if (p[0] > maxCol) maxCol = p[0];
                if (p[1] < minRow) minRow = p[1];
            }
        }
        if (validDragged.isEmpty()) return;

        int dCol = Math.max(-minCol, Math.min((cols - 1) - maxCol, rawDCol));
        int dRow = Math.max(-minRow, rawDRow);
        if (dCol == 0 && dRow == 0) return;

        Set<String> draggedSet = new HashSet<>(validDragged);
        List<int[]> vacatedSlots = new ArrayList<>();
        Map<String, int[]> newDraggedPositions = new HashMap<>();
        Set<String> targetSlotIds = new HashSet<>();

        for (String k : validDragged) {
            int[] oldP = placements.get(k);
            vacatedSlots.add(new int[]{oldP[0], oldP[1]});
            int[] nextP = new int[]{oldP[0] + dCol, oldP[1] + dRow};
            newDraggedPositions.put(k, nextP);
            targetSlotIds.add(nextP[0] + "," + nextP[1]);
        }

        // Collect stationary occupants sitting on destination slots so they can be relocated into vacated slots
        List<String> displacedKeys = new ArrayList<>();
        Set<String> occupied = new HashSet<>(targetSlotIds);
        for (Map.Entry<String, int[]> e : placements.entrySet()) {
            String k = e.getKey();
            if (draggedSet.contains(k)) continue;
            int[] p = e.getValue();
            if (p == null) continue;
            String id = p[0] + "," + p[1];
            if (targetSlotIds.contains(id)) {
                displacedKeys.add(k);
            } else {
                occupied.add(id);
            }
        }

        for (Map.Entry<String, int[]> e : newDraggedPositions.entrySet()) {
            placements.put(e.getKey(), e.getValue());
        }

        int vacIdx = 0;
        for (String dk : displacedKeys) {
            int[] relocated = null;
            while (vacIdx < vacatedSlots.size()) {
                int[] cand = vacatedSlots.get(vacIdx++);
                String cid = cand[0] + "," + cand[1];
                if (occupied.add(cid)) {
                    relocated = cand;
                    break;
                }
            }
            if (relocated == null) {
                relocated = findFirstFreeSlot(occupied, cols, rows);
                occupied.add(relocated[0] + "," + relocated[1]);
            }
            placements.put(dk, relocated);
        }

        saveShortcutPositions(context, placements);
    }

    private static void resetDesktopShortcuts(Context context) {
        if (isFileBasedDesktop(context)) {
            File dir = getDesktopDirectory(context);
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f == null) continue;
                    String n = f.getName().toLowerCase(Locale.ROOT);
                    if (!f.isDirectory() && n.endsWith(DEXSC_EXT)) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
            }
            //noinspection ResultOfMethodCallIgnored
            new File(dir, DOTFILE_LAYOUT).delete();
            //noinspection ResultOfMethodCallIgnored
            new File(dir, DOTFILE_ORDER).delete();
            //noinspection ResultOfMethodCallIgnored
            new File(dir, DOTFILE_INIT).delete();
        }
        getDesktopPrefs(context).edit()
                .remove(KEY_SHORTCUT_LIST)
                .remove(KEY_SHORTCUT_POSITIONS)
                .commit();
        try {
            File dir = getCustomShortcutDir(context);
            if (dir.exists()) {
                File[] files = dir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private static Bitmap drawableToBitmap(Drawable drawable, int maxSizePx) {
        if (drawable == null || maxSizePx <= 0) return null;
        if (drawable instanceof BitmapDrawable) {
            Bitmap b = ((BitmapDrawable) drawable).getBitmap();
            if (b != null && !b.isRecycled()) {
                if (b.getWidth() <= maxSizePx && b.getHeight() <= maxSizePx) {
                    return b;
                }
                float scale = Math.min(maxSizePx / (float) b.getWidth(), maxSizePx / (float) b.getHeight());
                int sw = Math.max(1, Math.round(b.getWidth() * scale));
                int sh = Math.max(1, Math.round(b.getHeight() * scale));
                return Bitmap.createScaledBitmap(b, sw, sh, true);
            }
        }
        int iw = drawable.getIntrinsicWidth();
        int ih = drawable.getIntrinsicHeight();
        int w = iw > 0 ? Math.min(maxSizePx, iw) : maxSizePx;
        int h = ih > 0 ? Math.min(maxSizePx, ih) : maxSizePx;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        Rect savedBounds = new Rect(drawable.getBounds());
        try {
            drawable.setBounds(0, 0, w, h);
            drawable.draw(canvas);
        } finally {
            drawable.setBounds(savedBounds);
        }
        return bmp;
    }

    private static List<DesktopShortcutItem> queryAllLaunchableApps(Context context) {
        List<DesktopShortcutItem> list = new ArrayList<>();
        try {
            LauncherApps launcherApps = (LauncherApps) context.getSystemService(Context.LAUNCHER_APPS_SERVICE);
            UserHandle user = Process.myUserHandle();
            if (launcherApps != null) {
                List<LauncherActivityInfo> activities = launcherApps.getActivityList(null, user);
                if (activities != null) {
                    for (LauncherActivityInfo info : activities) {
                        ComponentName cn = info.getComponentName();
                        if (cn == null || "com.sec.android.app.launcher".equals(cn.getPackageName())) continue;
                        CharSequence labelCs = info.getLabel();
                        String label = labelCs != null ? labelCs.toString() : cn.getPackageName();
                        Drawable icon = info.getBadgedIcon(0);
                        if (icon != null) {
                            list.add(new DesktopShortcutItem(cn, label, icon));
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}

        if (list.isEmpty()) {
            try {
                PackageManager pm = context.getPackageManager();
                Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
                mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> resolves = pm.queryIntentActivities(mainIntent, 0);
                for (ResolveInfo ri : resolves) {
                    if (ri.activityInfo == null) continue;
                    ComponentName cn = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
                    if ("com.sec.android.app.launcher".equals(cn.getPackageName())) continue;
                    CharSequence labelCs = ri.loadLabel(pm);
                    String label = labelCs != null ? labelCs.toString() : cn.getPackageName();
                    Drawable icon = ri.loadIcon(pm);
                    if (icon != null) {
                        list.add(new DesktopShortcutItem(cn, label, icon));
                    }
                }
            } catch (Throwable ignored) {}
        }

        Collections.sort(list, new Comparator<DesktopShortcutItem>() {
            @Override
            public int compare(DesktopShortcutItem a, DesktopShortcutItem b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        return list;
    }

    private static String addShortcutToDesktopWithKey(
            Context context,
            String componentKey,
            String optionalLabel,
            Drawable optionalIcon,
            boolean[] outAdded) {
        if (outAdded != null && outAdded.length > 0) outAdded[0] = false;
        if (isFileBasedDesktop(context)) {
            if (TextUtils.isEmpty(componentKey)) return null;
            List<DesktopShortcutItem> current = loadDesktopShortcuts(context);
            for (DesktopShortcutItem existing : current) {
                if (existing.component != null && componentKey.equals(existing.component.flattenToString())) {
                    return existing.storageKey;
                }
            }
            ComponentName cn = ComponentName.unflattenFromString(componentKey);
            if (cn == null) return null;
            String label = optionalLabel;
            Drawable icon = optionalIcon;
            try {
                PackageManager pm = context.getPackageManager();
                android.content.pm.ActivityInfo ai = pm.getActivityInfo(cn, 0);
                if (TextUtils.isEmpty(label)) {
                    CharSequence cs = ai.loadLabel(pm);
                    if (cs != null) label = cs.toString();
                }
                if (icon == null) {
                    icon = ai.loadIcon(pm);
                }
            } catch (Throwable ignored) {}
            if (TextUtils.isEmpty(label)) label = cn.getPackageName();

            File dir = getDesktopDirectory(context);
            File created = writeDexscShortcutFile(context, dir, null, label, cn, null, cn.getPackageName(), icon);
            if (created == null) return null;
            String fileKey = FILE_ENTRY_PREFIX + created.getName();
            List<String> keys = readSavedKeyOrder(context);
            if (!keys.contains(fileKey)) {
                keys.add(fileKey);
                saveShortcutList(context, new LinkedHashSet<>(keys));
            }
            if (outAdded != null && outAdded.length > 0) outAdded[0] = true;
            return fileKey;
        }
        boolean added = addShortcutToDesktop(context, componentKey);
        if (outAdded != null && outAdded.length > 0) outAdded[0] = added;
        return componentKey;
    }

    private static String addShortcutToDesktopWithKey(
            Context context,
            String componentKey,
            String optionalLabel,
            Drawable optionalIcon) {
        return addShortcutToDesktopWithKey(context, componentKey, optionalLabel, optionalIcon, null);
    }

    static boolean addAppToDesktop(
            Context displayContext,
            ComponentName cn,
            String label,
            Drawable icon) {
        if (displayContext == null || cn == null) {
            return false;
        }
        try {
            String flat = cn.flattenToString();
            String safeLabel = !TextUtils.isEmpty(label) ? label : cn.getPackageName();
            boolean[] addedOut = new boolean[1];
            addShortcutToDesktopWithKey(displayContext, flat, safeLabel, icon, addedOut);
            boolean added = addedOut[0];
            syncDesktopVisibilityOnMainThread(true);
            showToastOnMain(displayContext, added
                    ? "Added \"" + safeLabel + "\" to desktop"
                    : "\"" + safeLabel + "\" is already on desktop");
            return added;
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": addAppToDesktop error: " + t);
            return false;
        }
    }

    private static boolean addShortcutToDesktop(Context context, String storageKey) {
        if (isFileBasedDesktop(context)) {
            boolean[] added = new boolean[1];
            addShortcutToDesktopWithKey(context, storageKey, null, null, added);
            return added[0];
        }
        List<String> keys = readSavedKeyOrder(context);
        if (keys.isEmpty()) {
            loadDesktopShortcuts(context);
            keys = readSavedKeyOrder(context);
        }
        if (keys.contains(storageKey)) {
            return false;
        }
        keys.add(storageKey);
        saveShortcutList(context, new LinkedHashSet<>(keys));
        return true;
    }

    private static void removeShortcutFromDesktop(Context context, String storageKey) {
        if (isFileBasedDesktop(context) && storageKey != null && storageKey.startsWith(FILE_ENTRY_PREFIX)) {
            String fileName = storageKey.substring(FILE_ENTRY_PREFIX.length());
            File desktopDir = getDesktopDirectory(context);
            File target = new File(desktopDir, fileName);
            if (DesktopFileOps.isStrictChildOf(target, desktopDir)) {
                DesktopFileOps.deleteRecursive(target);
                DesktopFileOps.notifyMediaScannerPaths(context, Collections.singletonList(target.getAbsolutePath()));
            }
        }
        List<String> keys = readSavedKeyOrder(context);
        keys.remove(storageKey);
        saveShortcutList(context, new LinkedHashSet<>(keys));
        Map<String, int[]> positions = loadShortcutPositions(context);
        if (positions.remove(storageKey) != null) {
            saveShortcutPositions(context, positions);
        }
        deleteCustomShortcutFiles(context, storageKey);
    }

    private static void moveShortcut(Context context, String draggedKey, String targetKey) {
        if (draggedKey == null) return;
        moveMultipleShortcuts(context, Collections.singletonList(draggedKey), targetKey);
    }

    private static void moveMultipleShortcuts(Context context, List<String> draggedKeys, String targetKey) {
        if (draggedKeys == null || draggedKeys.isEmpty()) return;
        List<DesktopShortcutItem> current = loadDesktopShortcuts(context);
        List<String> order = new ArrayList<>();
        for (DesktopShortcutItem item : current) {
            order.add(item.storageKey);
        }
        List<String> moving = new ArrayList<>();
        for (String dk : draggedKeys) {
            if (order.contains(dk) && !moving.contains(dk)) {
                moving.add(dk);
            }
        }
        if (moving.isEmpty()) return;

        int firstFromIdx = order.indexOf(moving.get(0));
        int origTargetIdx = targetKey != null ? order.indexOf(targetKey) : -1;
        order.removeAll(moving);
        if (targetKey == null) {
            order.addAll(moving);
        } else {
            int toIdx = order.indexOf(targetKey);
            if (toIdx < 0) {
                order.addAll(moving);
            } else if (origTargetIdx >= 0 && firstFromIdx <= origTargetIdx) {
                order.addAll(Math.min(order.size(), toIdx + 1), moving);
            } else {
                order.addAll(toIdx, moving);
            }
        }
        saveShortcutList(context, new LinkedHashSet<>(order));
    }

    private static void sortShortcutsBy(Context context, final int mode) {
        List<DesktopShortcutItem> current = loadDesktopShortcuts(context);
        Collections.sort(current, new Comparator<DesktopShortcutItem>() {
            @Override
            public int compare(DesktopShortcutItem a, DesktopShortcutItem b) {
                if (a.isDirectory != b.isDirectory) return a.isDirectory ? -1 : 1;
                if (mode == SORT_DATE) {
                    long ma = a.backingFile != null ? a.backingFile.lastModified() : 0L;
                    long mb = b.backingFile != null ? b.backingFile.lastModified() : 0L;
                    int cmp = Long.compare(mb, ma);
                    if (cmp != 0) return cmp;
                } else if (mode == SORT_SIZE) {
                    long sa = (a.backingFile != null && !a.isDirectory) ? a.backingFile.length() : 0L;
                    long sb = (b.backingFile != null && !b.isDirectory) ? b.backingFile.length() : 0L;
                    int cmp = Long.compare(sb, sa);
                    if (cmp != 0) return cmp;
                } else if (mode == SORT_TYPE) {
                    String ea = a.backingFile != null ? DesktopFileOps.getFileExtension(a.backingFile.getName()) : "";
                    String eb = b.backingFile != null ? DesktopFileOps.getFileExtension(b.backingFile.getName()) : "";
                    int cmp = ea.compareToIgnoreCase(eb);
                    if (cmp != 0) return cmp;
                }
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        Set<String> set = new LinkedHashSet<>();
        for (DesktopShortcutItem item : current) {
            set.add(item.storageKey);
        }
        saveShortcutList(context, set);
        if (isFreePlacementDesktop(context)) {
            DesktopGridMetrics gm = computeDesktopGridMetrics(context, 0, 0);
            int cols = Math.max(1, gm.cols);
            int rows = Math.max(1, gm.rows);
            int effectiveRows = Math.max(rows, (current.size() + cols - 1) / cols);
            Map<String, int[]> sortedPos = new HashMap<>();
            for (int i = 0; i < current.size(); i++) {
                int c = i / effectiveRows;
                int r = i % effectiveRows;
                if (c >= cols) {
                    c = i % cols;
                    r = effectiveRows + (i / cols);
                }
                sortedPos.put(current.get(i).storageKey, new int[]{c, r});
            }
            saveShortcutPositions(context, sortedPos);
        }
    }

    private static void savePrefsShortcutList(Context context, Set<String> keys) {
        StringBuilder sb = new StringBuilder();
        for (String f : keys) {
            if (f == null || f.isEmpty()) continue;
            if (sb.length() > 0) sb.append(';');
            sb.append(f);
        }
        getDesktopPrefs(context).edit().putString(KEY_SHORTCUT_LIST, sb.toString()).commit();
    }

    private static void saveShortcutList(Context context, Set<String> keys) {
        if (isFileBasedDesktop(context)) {
            File dir = getDesktopDirectory(context);
            DesktopFileOps.writeLinesFile(new File(dir, DOTFILE_ORDER), keys);
            notifyPeerDesktopsForSharedFolder(context, dir);
            return;
        }
        savePrefsShortcutList(context, keys);
    }

    private static void launchShortcut(Context context, DesktopShortcutItem item, boolean freeform) {
        if (item == null) return;
        if (item.isFileEntry && item.backingFile != null) {
            if (item.isDirectory) {
                openFolderEntry(context, item.backingFile, freeform);
            } else {
                openFileEntry(context, item.backingFile, item.mimeType, freeform);
            }
            return;
        }
        try {
            ActivityOptions opts = makeLaunchOptions(context, freeform);

            if (item.isCustomShortcut && item.customIntent != null) {
                Intent scIntent = item.customIntent;
                if (scIntent.hasCategory("com.android.launcher3.DEEP_SHORTCUT")) {
                    String shortcutId = scIntent.getStringExtra("shortcut_id");
                    if (TextUtils.isEmpty(shortcutId)) {
                        shortcutId = scIntent.getStringExtra("android.intent.extra.shortcut.ID");
                    }
                    String scPkg = scIntent.getPackage();
                    if (TextUtils.isEmpty(scPkg) && scIntent.getComponent() != null) {
                        scPkg = scIntent.getComponent().getPackageName();
                    }
                    if (TextUtils.isEmpty(scPkg)) {
                        scPkg = item.customPackage;
                    }
                    int uid = scIntent.hasExtra("userid") ? scIntent.getIntExtra("userid", -1) : -1;
                    if (startDeepShortcut(context, scPkg, shortcutId, uid, opts)) {
                        return;
                    }
                }
            }

            Intent intent;
            if (item.isCustomShortcut && item.customIntent != null) {
                intent = new Intent(item.customIntent);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            } else {
                intent = new Intent(Intent.ACTION_MAIN);
                intent.addCategory(Intent.CATEGORY_LAUNCHER);
                intent.setComponent(item.component);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            }
            context.startActivity(intent, opts.toBundle());
        } catch (Throwable t) {
            Toast.makeText(context, "Unable to launch " + item.label, Toast.LENGTH_SHORT).show();
        }
    }

    private static boolean startDeepShortcut(
            Context context,
            String scPkg,
            String shortcutId,
            int userId,
            ActivityOptions opts) {
        if (context == null || TextUtils.isEmpty(scPkg) || TextUtils.isEmpty(shortcutId)) return false;
        LauncherApps la = (LauncherApps) context.getSystemService(Context.LAUNCHER_APPS_SERVICE);
        if (la == null) return false;
        UserHandle user = Process.myUserHandle();
        if (userId >= 0) {
            try {
                user = (UserHandle) XposedHelpers.callStaticMethod(UserHandle.class, "of", userId);
            } catch (Throwable ignored) {}
        }
        try {
            Bundle optsBundle = opts != null ? opts.toBundle() : null;
            la.startShortcut(scPkg, shortcutId, null, optsBundle, user);
            return true;
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": startShortcut failed for " + scPkg + "/" + shortcutId + ": " + t);
            return false;
        }
    }

    private static ActivityOptions makeLaunchOptions(Context ctx, boolean freeform) {
        ActivityOptions opts = ActivityOptions.makeBasic();
        if (freeform) {
            try {
                XposedHelpers.callMethod(opts, "setLaunchWindowingMode", 5);
            } catch (Throwable ignored) {}
        }
        if (ctx != null) {
            int displayId = LauncherDexTaskbarHook.getContextDisplayId(ctx);
            if (displayId > Display.DEFAULT_DISPLAY) {
                try {
                    opts.setLaunchDisplayId(displayId);
                } catch (Throwable ignored) {}
            }
        }
        return opts;
    }

    private static void openFolderEntry(Context context, File folder, boolean freeform) {
        if (context == null || folder == null) return;
        String absPath = folder.getAbsolutePath();
        if ("/sdcard".equals(absPath)) {
            absPath = "/storage/emulated/0";
        } else if (absPath.startsWith("/sdcard/")) {
            absPath = "/storage/emulated/0/" + absPath.substring("/sdcard/".length());
        }
        ActivityOptions opts = makeLaunchOptions(context, freeform);

        try {
            Intent myFiles = new Intent("samsung.myfiles.intent.action.LAUNCH_MY_FILES");
            myFiles.putExtra("samsung.myfiles.intent.extra.START_PATH", absPath);
            myFiles.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(myFiles, opts.toBundle());
            return;
        } catch (Throwable ignored) {}

        try {
            String rel = absPath;
            if (rel.startsWith("/storage/emulated/0/")) {
                rel = rel.substring("/storage/emulated/0/".length());
            } else if ("/storage/emulated/0".equals(rel)) {
                rel = "";
            }
            Uri docUri = Uri.parse("content://com.android.externalstorage.documents/document/primary%3A"
                    + Uri.encode(rel));
            Intent docsIntent = new Intent(Intent.ACTION_VIEW);
            docsIntent.setDataAndType(docUri, "vnd.android.document/directory");
            docsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            context.startActivity(docsIntent, opts.toBundle());
            return;
        } catch (Throwable ignored) {}

        showFolderFallbackDialog(context, folder, freeform);
    }

    private static void showDesktopDialog(Context context, AlertDialog.Builder builder) {
        Activity owner = unwrapActivity(context);
        if (owner != null && (owner.isFinishing() || owner.isDestroyed())) return;

        // Keep the desktop's display and theme, but place the dialog above freeform tasks.
        AlertDialog dialog = builder.create();
        Window window = dialog.getWindow();
        int originalType = window.getAttributes().type;
        try {
            window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            dialog.show();
        } catch (WindowManager.BadTokenException | SecurityException denied) {
            // Some launcher builds do not have permission to draw overlays.
            XposedBridge.log(ModConfig.TAG + ": desktop dialog overlay unavailable: " + denied);
            window.setType(originalType);
            try {
                dialog.show();
            } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException gone) {
                XposedBridge.log(ModConfig.TAG + ": desktop dialog host unavailable: " + gone);
            }
        } catch (WindowManager.InvalidDisplayException gone) {
            return;
        }

        // An overlay can outlive its activity, particularly when a display disconnects.
        if (owner != null && dialog.isShowing()) {
            View decor = owner.getWindow().getDecorView();
            View.OnAttachStateChangeListener listener = new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {}
                @Override public void onViewDetachedFromWindow(View v) {
                    dialog.dismiss();
                }
            };
            decor.addOnAttachStateChangeListener(listener);
            dialog.setOnDismissListener(ignored -> decor.removeOnAttachStateChangeListener(listener));
        }
    }

    private static void showFolderFallbackDialog(final Context context, final File folder, final boolean freeform) {
        File[] children = folder.listFiles();
        final List<File> entries = new ArrayList<>();
        if (children != null) {
            Arrays.sort(children, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
            for (File c : children) {
                if (c != null && !c.getName().startsWith(".")) {
                    entries.add(c);
                }
            }
        }
        String[] labels = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            File c = entries.get(i);
            labels[i] = (c.isDirectory() ? "[Folder] " : "") + c.getName();
        }
        AlertDialog.Builder b = new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(folder.getName())
                .setNegativeButton("Close", null);
        if (labels.length == 0) {
            b.setMessage("This folder is empty.");
        } else {
            b.setItems(labels, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    if (which >= 0 && which < entries.size()) {
                        File picked = entries.get(which);
                        if (picked.isDirectory()) {
                            openFolderEntry(context, picked, freeform);
                        } else {
                            String mime = DesktopFileOps.guessMimeType(DesktopFileOps.getFileExtension(picked.getName()));
                            openFileEntry(context, picked, mime, freeform);
                        }
                    }
                }
            });
        }
        showDesktopDialog(context, b);
    }

    private static void openFileEntryWithChooser(
            final Context context,
            final File file,
            final String mimeType,
            final boolean freeform) {
        if (context == null || file == null || !file.exists()) return;
        sFileOpExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final Uri contentUri = DesktopFileOps.resolveContentUriForFile(context, file, 600L);
                sMainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (contentUri == null) {
                            Toast.makeText(context, "Unable to open " + file.getName(), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        try {
                            Intent view = new Intent(Intent.ACTION_VIEW);
                            view.setDataAndType(contentUri, mimeType);
                            view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            Intent chooser = Intent.createChooser(view, "Open " + file.getName() + " with");
                            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            context.startActivity(chooser, makeLaunchOptions(context, freeform).toBundle());
                        } catch (Throwable t) {
                            Toast.makeText(context, "No app available to open " + file.getName(), Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        });
    }

    private static void openFileEntry(
            final Context context,
            final File file,
            final String mimeType,
            final boolean freeform) {
        if (context == null || file == null || !file.exists()) return;
        String lower = file.getName().toLowerCase(Locale.ROOT);
        if (lower.endsWith(DEXSC_EXT)) {
            DesktopShortcutItem sc = parseDexscFile(context, file, FILE_ENTRY_PREFIX + file.getName());
            if (sc != null && !sc.isFileEntry) {
                launchShortcut(context, sc, freeform);
                return;
            }
        }
        if (lower.endsWith(URL_EXT)) {
            DesktopShortcutItem url = parseUrlShortcutFile(context, file, FILE_ENTRY_PREFIX + file.getName());
            if (url != null) {
                launchShortcut(context, url, freeform);
                return;
            }
        }
        if (lower.endsWith(".apk")) {
            launchApkInstaller(context, file, freeform);
            return;
        }

        sFileOpExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final Uri contentUri = DesktopFileOps.resolveContentUriForFile(context, file, 600L);
                sMainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            if (contentUri != null) {
                                Intent view = new Intent(Intent.ACTION_VIEW);
                                view.setDataAndType(contentUri, mimeType);
                                view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                context.startActivity(view, makeLaunchOptions(context, freeform).toBundle());
                                return;
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(ModConfig.TAG + ": openFileEntry intent failed: " + t);
                        }
                        if (DesktopFileOps.isTextLikeFile(file, mimeType)) {
                            showQuickTextViewerDialog(context, file);
                        } else {
                            Toast.makeText(context, "No app available to open " + file.getName(), Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        });
    }

    private static void launchApkInstaller(final Context context, final File apkFile, final boolean freeform) {
        final int launchDisplayId = LauncherDexTaskbarHook.getContextDisplayId(context);
        sFileOpExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final String stagedName = System.currentTimeMillis() + "_"
                        + DesktopFileOps.sanitizeFileName(apkFile.getName());
                String token = null;
                boolean stagedOk = false;
                try {
                    Uri stageUri = Uri.parse("content://com.udunus.dexplus.provider/apk/" + Uri.encode(stagedName));
                    try (FileInputStream fis = new FileInputStream(apkFile);
                         OutputStream os = context.getContentResolver().openOutputStream(stageUri, "w")) {
                        if (os != null) {
                            byte[] buf = new byte[65536];
                            int n;
                            while ((n = fis.read(buf)) > 0) {
                                os.write(buf, 0, n);
                            }
                            os.flush();
                            stagedOk = true;
                        }
                    }
                    if (stagedOk) {
                        Bundle res = context.getContentResolver().call(
                                ModConfig.PREFS_URI, "issue_apk_install_token", stagedName, null);
                        if (res != null) {
                            token = res.getString("token");
                        }
                    }
                } catch (Throwable t) {
                    XposedBridge.log(ModConfig.TAG + ": launchApkInstaller stage error: " + t);
                }

                final boolean ok = stagedOk && !TextUtils.isEmpty(token);
                final String finalToken = token;
                sMainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            try {
                                Intent bridge = new Intent();
                                bridge.setComponent(new ComponentName(
                                        ModConfig.MODULE_PACKAGE, "com.udunus.dexplus.ui.ApkInstallActivity"));
                                bridge.putExtra(ApkInstallActivity.EXTRA_STAGED_NAME, stagedName);
                                bridge.putExtra(ApkInstallActivity.EXTRA_INSTALL_TOKEN, finalToken);
                                bridge.putExtra(ApkInstallActivity.EXTRA_LAUNCH_DISPLAY_ID, launchDisplayId);
                                bridge.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                context.startActivity(bridge, makeLaunchOptions(context, freeform).toBundle());
                                return;
                            } catch (Throwable t) {
                                XposedBridge.log(ModConfig.TAG + ": ApkInstallActivity launch error: " + t);
                            }
                        }
                        Toast.makeText(context, "Unable to open installer for " + apkFile.getName(), Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private static void showQuickTextViewerDialog(final Context context, final File file) {
        if (context == null || file == null) return;
        sFileOpExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final int maxChars = 65536;
                StringBuilder content = new StringBuilder();
                boolean truncated = false;
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                    char[] buf = new char[4096];
                    int total = 0;
                    int read;
                    while ((read = br.read(buf)) > 0) {
                        if (total + read > maxChars) {
                            content.append(buf, 0, Math.max(0, maxChars - total));
                            truncated = true;
                            break;
                        }
                        content.append(buf, 0, read);
                        total += read;
                    }
                } catch (Throwable t) {
                    showToastOnMain(context, "Unable to read " + file.getName());
                    return;
                }
                final String text = content.toString();
                final boolean isTruncated = truncated;
                sMainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        LinearLayout wrap = new LinearLayout(context);
                        wrap.setOrientation(LinearLayout.VERTICAL);
                        wrap.setPadding(dpToPx(context, 16), dpToPx(context, 10), dpToPx(context, 16), dpToPx(context, 6));

                        if (isTruncated) {
                            TextView notice = new TextView(context);
                            notice.setText("Preview truncated at 64 KB — read-only. Use \"Open with\u2026\" to edit the full file.");
                            notice.setTextColor(Color.rgb(251, 191, 36));
                            notice.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                            notice.setPadding(0, 0, 0, dpToPx(context, 8));
                            wrap.addView(notice);
                        }

                        final EditText editor = new EditText(context);
                        editor.setText(text);
                        editor.setGravity(Gravity.TOP | Gravity.START);
                        editor.setMinLines(8);
                        editor.setMaxLines(18);
                        editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                        if (isTruncated) {
                            editor.setKeyListener(null);
                            editor.setTextIsSelectable(true);
                        }
                        wrap.addView(editor);

                        AlertDialog.Builder b = new AlertDialog.Builder(
                                context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                                .setTitle(file.getName())
                                .setView(wrap)
                                .setNegativeButton("Close", null);
                        if (!isTruncated) {
                            b.setPositiveButton("Save", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialog, int which) {
                                    final String toSave = editor.getText().toString();
                                    sFileOpExecutor.execute(new Runnable() {
                                        @Override
                                        public void run() {
                                            boolean ok = DesktopFileOps.atomicWriteUtf8(file, toSave);
                                            showToastOnMain(context, ok ? ("Saved " + file.getName()) : "Save failed");
                                        }
                                    });
                                }
                            });
                        }
                        showDesktopDialog(context, b);
                    }
                });
            }
        });
    }

    private static void openAppInfo(Context context, String pkg) {
        if (TextUtils.isEmpty(pkg)) return;
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", pkg, null));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent, makeLaunchOptions(context, true).toBundle());
        } catch (Throwable ignored) {}
    }

    private static void openWallpaperAndStyle(Context context) {
        Bundle opts = makeLaunchOptions(context, true).toBundle();
        Intent[] candidates = new Intent[]{
                new Intent("com.samsung.intent.action.WALLPAPER_SETTING")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                new Intent()
                        .setComponent(new ComponentName(
                                "com.samsung.android.app.dressroom",
                                "com.samsung.android.app.dressroom.presentation.settings.WallpaperSettingActivity"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                Intent.createChooser(new Intent(Intent.ACTION_SET_WALLPAPER), "Wallpaper & style")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        };
        for (Intent candidate : candidates) {
            try {
                context.startActivity(candidate, opts);
                return;
            } catch (Throwable ignored) {}
        }
        Toast.makeText(context, "Unable to open Wallpaper & style", Toast.LENGTH_SHORT).show();
    }

    private static void openModuleSettings(Context context) {
        try {
            Intent intent = new Intent();
            intent.setComponent(new ComponentName(ModConfig.MODULE_PACKAGE, "com.udunus.dexplus.ui.SettingsActivity"));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent, makeLaunchOptions(context, true).toBundle());
        } catch (Throwable t) {
            Toast.makeText(context, "DeX+ Settings not found", Toast.LENGTH_SHORT).show();
        }
    }

    private static int dpToPx(Context context, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, context.getResources().getDisplayMetrics()));
    }
}
