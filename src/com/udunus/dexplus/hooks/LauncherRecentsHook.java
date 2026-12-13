package com.udunus.dexplus.hooks;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import com.udunus.dexplus.util.ModConfig;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** Keep One UI Home's desk switcher out of the external display's freeform app stack. */
final class LauncherRecentsHook {
    private static final String DISPLAY_ID = "android.activity.launchDisplayId";
    private static final String WINDOWING_MODE = "android.activity.windowingMode";
    private static final int FULLSCREEN = 1;

    private LauncherRecentsHook() {}

    static void install(ClassLoader cl) {
        LauncherClassResolver.ResolvedClasses resolved = LauncherClassResolver.getCached();
        if (resolved == null || resolved.recentsProxyClass == null) return;
        try {
            Class<?> proxy = XposedHelpers.findClass(resolved.recentsProxyClass, cl);
            for (Method method : proxy.getDeclaredMethods()) {
                Class<?>[] args = method.getParameterTypes();
                if (args.length < 3 || args[0] != PendingIntent.class
                        || args[1] != Intent.class || args[2] != Bundle.class) continue;
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        Bundle options = (Bundle) param.args[2];
                        if (options == null || !ModConfig.isModuleEnabled(null)) return;
                        int displayId = options.getInt(DISPLAY_ID, -1);
                        if (displayId <= 0 || LauncherDexTaskbarHook.isBuiltInDisplayId(displayId)) return;
                        // Without an explicit mode, desktop-first displays force Recents into
                        // a phone-sized window and register it as an app on the active desk.
                        Bundle fullscreen = new Bundle(options);
                        fullscreen.putInt(WINDOWING_MODE, FULLSCREEN);
                        param.args[2] = fullscreen;
                    }
                });
            }
            hookDeskSelection(cl);
        } catch (Throwable error) {
            XposedBridge.log(ModConfig.TAG + ": external Recents unavailable: " + error);
        }
    }

    private static WeakReference<Activity> resumed = new WeakReference<>(null);

    private static void hookDeskSelection(ClassLoader cl) {
        Class<?> activity = XposedHelpers.findClassIfExists("com.android.quickstep.RecentsActivity", cl);
        Class<?> runner = XposedHelpers.findClassIfExists(
                "com.honeyspace.transition.DeskTaskLaunchTransitionRunner", cl);
        if (activity == null || runner == null) return;

        XposedBridge.hookAllMethods(activity, "onResume", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                resumed = new WeakReference<>((Activity) param.thisObject);
            }
        });
        XposedBridge.hookAllMethods(runner, "composeRecentsDesktopLaunchAnimator", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args.length != 3 || !(param.args[2] instanceof Runnable)) return;
                Activity owner = resumed.get();
                if (owner == null || !ModConfig.isModuleEnabled(owner)
                        || LauncherDexTaskbarHook.isBuiltInDisplay(owner)) return;
                int displayId = LauncherDexTaskbarHook.getContextDisplayId(owner);
                if (displayId <= 0 || !targetsDisplay(param.args[0], displayId)) return;
                // On external displays Shell may raise only the desk, leaving Recents
                // above Home even behind floating apps. Wait for Samsung's animation
                // and only finish the same Recents session on the selected display.
                Runnable finish = (Runnable) param.args[2];
                View decor = owner.getWindow().getDecorView();
                WeakReference<Activity> session = resumed;
                param.args[2] = (Runnable) () -> {
                    finish.run();
                    decor.post(() -> {
                        if (resumed == session && decor.getWindowVisibility() == View.VISIBLE && !owner.isFinishing()
                                && !owner.isDestroyed() && LauncherDexTaskbarHook.getContextDisplayId(owner) == displayId) {
                            try {
                                owner.finish();
                            } catch (RuntimeException error) {
                                XposedBridge.log(ModConfig.TAG + ": dismiss external Recents: " + error);
                            }
                        }
                    });
                };
            }
        });
    }

    private static boolean targetsDisplay(Object info, int displayId) {
        try {
            List<?> changes = (List<?>) XposedHelpers.callMethod(info, "getChanges");
            for (Object change : changes) {
                Object task = XposedHelpers.callMethod(change, "getTaskInfo");
                if (task != null && XposedHelpers.getIntField(task, "displayId") == displayId) return true;
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
