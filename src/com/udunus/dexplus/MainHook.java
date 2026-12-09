package com.udunus.dexplus;

import com.udunus.dexplus.hooks.FrameworkDexHook;
import com.udunus.dexplus.hooks.HoneyboardHook;
import com.udunus.dexplus.hooks.LauncherCustomDesktopHook;
import com.udunus.dexplus.hooks.LauncherDexTaskbarHook;
import com.udunus.dexplus.hooks.SystemUIPowerMenuHook;
import com.udunus.dexplus.hooks.SystemUIWindowDecorHook;
import com.udunus.dexplus.util.ModConfig;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class MainHook implements IXposedHookLoadPackage {

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (lpparam == null || lpparam.packageName == null) return;

        if (ModConfig.MODULE_PACKAGE.equals(lpparam.packageName)) {
            try {
                XposedHelpers.findAndHookMethod(
                        "com.udunus.dexplus.ui.SettingsActivity",
                        lpparam.classLoader,
                        "isModuleActive",
                        XC_MethodReplacement.returnConstant(true)
                );
            } catch (Throwable ignored) {}
            return;
        }

        // Skip auxiliary :subprocesses (e.g., :edgelighting, :wallpaper, :remote) to avoid
        // duplicate BroadcastReceiver registrations and unnecessary hooks outside main host processes.
        if (!"android".equals(lpparam.packageName)
                && lpparam.processName != null
                && lpparam.processName.contains(":")) {
            return;
        }

        switch (lpparam.packageName) {
            case "com.sec.android.app.launcher": {
                XposedBridge.log(ModConfig.TAG + ": Hooking One UI Home (com.sec.android.app.launcher)");
                try {
                    LauncherDexTaskbarHook.install(lpparam);
                } catch (Throwable t) {
                    XposedBridge.log(ModConfig.TAG + ": LauncherDexTaskbarHook.install failed: " + t);
                }
                try {
                    LauncherCustomDesktopHook.init(lpparam);
                } catch (Throwable t) {
                    XposedBridge.log(ModConfig.TAG + ": LauncherCustomDesktopHook.init failed: " + t);
                }
                break;
            }
            case "com.android.systemui": {
                try {
                    SystemUIWindowDecorHook.install(lpparam);
                } catch (Throwable t) {
                    XposedBridge.log(ModConfig.TAG + ": SystemUIWindowDecorHook.install failed: " + t);
                }
                try {
                    SystemUIPowerMenuHook.install(lpparam);
                } catch (Throwable t) {
                    XposedBridge.log(ModConfig.TAG + ": SystemUIPowerMenuHook.install failed: " + t);
                }
                break;
            }
            case "com.samsung.android.honeyboard": {
                XposedBridge.log(ModConfig.TAG + ": Hooking Samsung Honeyboard (com.samsung.android.honeyboard)");
                try {
                    HoneyboardHook.install(lpparam);
                } catch (Throwable t) {
                    XposedBridge.log(ModConfig.TAG + ": HoneyboardHook.install failed: " + t);
                }
                break;
            }
            case "android": {
                XposedBridge.log(ModConfig.TAG + ": Hooking System Framework (android)");
                try {
                    FrameworkDexHook.init(lpparam);
                } catch (Throwable t) {
                    XposedBridge.log(ModConfig.TAG + ": FrameworkDexHook.init failed: " + t);
                }
                break;
            }
        }
    }
}
