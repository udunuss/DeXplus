package com.udunus.dexplus.hooks;

/**
 * Fallback concrete taskbar class list used only when {@link LauncherClassResolver}
 * cannot scan the launcher APK at runtime.
 */
public final class TaskbarClasses {
    public static final String[] NAMES = {
        "com.honeyspace.ui.common.taskbar.TaskbarControllerImpl",
        "com.honeyspace.ui.common.taskbar.TaskbarInsetController",
        "com.honeyspace.ui.common.taskbar.TaskbarVisibilityController",
        "com.honeyspace.ui.honeypots.taskbar.presentation.GestureHandle",
        "com.honeyspace.ui.honeypots.taskbar.presentation.NavigationBarButtonsLayout",
        "com.honeyspace.ui.honeypots.taskbar.presentation.NavigationBarGesturesLayout",
        "com.honeyspace.ui.honeypots.taskbar.presentation.NavigationBarKeyButtonView",
        "com.honeyspace.ui.honeypots.taskbar.presentation.StatusIconAreaView",
        "com.honeyspace.ui.honeypots.taskbar.presentation.TaskbarColorView",
        "com.honeyspace.ui.honeypots.taskbar.presentation.TaskbarRoot",
        "com.honeyspace.ui.honeypots.taskbar.presentation.TaskbarView",
        "com.honeyspace.ui.honeypots.taskbar.presentation.TaskbarWindowRoot",
        "com.honeyspace.ui.honeypots.taskbar.presentation.battery.BatteryMeterView",
        "com.honeyspace.ui.honeypots.taskbar.presentation.battery.BatteryStatusChipClearImageView",
        "com.honeyspace.ui.honeypots.taskbar.presentation.battery.BatteryStatusChipClearTextView",
        "com.honeyspace.ui.honeypots.taskbar.viewmodel.StatusPanelViewModel",
        "com.honeyspace.ui.honeypots.taskbar.viewmodel.TaskbarViewModel"
    };

    private TaskbarClasses() {}
}
