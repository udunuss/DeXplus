# DeX+

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Release](https://img.shields.io/github/v/release/udunuss/dexplus?label=Release)](https://github.com/udunuss/dexplus/releases/latest)
[![Platform](https://img.shields.io/badge/One%20UI-8.5%20%2F%20Android%2016-1f6feb.svg)](https://github.com/udunuss/dexplus)

> [!NOTE]
> Supports both **Internal DeX** (built-in display) and **External DeX** (connected monitors & simulated secondary displays) with independent taskbar, desktop, and DPI controls.

**DeX+** is an LSPosed module for Samsung One UI desktop mode. It brings classic DeX features to the built-in display while also offering independent External DeX customization—providing desktop taskbars with classic notification and quick settings panels, independent Windows-style / file-backed desktop workspaces for internal and external displays, per-display runtime DPI multipliers, and enhanced window controls.

Developed against MinsOS 1.2.3 (One UI 8.5) on a Galaxy Tab S7+. Other One UI versions or devices may differ.




https://github.com/user-attachments/assets/542410d8-5528-46a6-bed8-1bd0786d6f27


https://github.com/user-attachments/assets/0bc6eea5-ff93-4106-8765-adbae5f20b9d


https://github.com/user-attachments/assets/e2592c10-9f5e-465f-a000-b518c6d268b6


https://github.com/user-attachments/assets/6394d223-4b6f-4649-8b46-9fc2653cbc2d



https://github.com/user-attachments/assets/af07b760-d09a-4b91-8765-b06dca87f027



https://github.com/user-attachments/assets/a4313a31-2bb7-4126-aabb-d0ad80c24a40



## Options

The DeX+ app organizes settings into four scope-badged groups: **Overview**, **Shared**, **Internal DeX**, and **External DeX**.

### Overview

- **Enable DeX+.** Master switch for the desktop taskbar, workspace, status bar, keyboard hook, display DPI multipliers, and window controls. Disabling it restores window alphas, corner radii, DPI, and caption controls cleanly.
- **Keep Desktop Mode Always Active.** Keeps the desktop taskbar and window features on the built-in display even when DeX mode is turned off.
- **Hide Physical Keyboard Toolbar.** Hides the floating keyboard toolbar when a hardware keyboard is connected.
- **Advanced Power Menu.** Adds Reboot, Soft Reboot, Recovery, and Bootloader actions to the power menu.
- **Connected Displays Status.** Live summary of built-in and active external displays.
- **Restart Home Screen / Restart System UI / Restore Defaults.** Quick maintenance actions (restarts do not require root).

### Shared · Window Controls

Applies across all displays:

- **Hide Top Status Bar.** Hides the top status bar in desktop mode so windows can use that space.
- **Drag Window to Top Edge to Maximize.** Drag to the center of the top edge to maximize. Pull down from any draggable part of the title bar to restore the window. Maximized windows automatically get square corners (`0` radius).
- **Window tiling.** Drag to a corner for a quarter, to the left, right, or bottom edge for a half, or just off-center along the top edge for the top half. Drag a shared edge to resize a row or column, or the intersection to resize both.
- **Fullscreen inside the window.** A video fills the window it is already in without resizing it. When turned off, system fullscreen stays inside DeX and cleanly restores desktop windows, icons, and wallpaper on exit.
- **Allow All Apps in Resizable Windows.** Lets every installed app run in a freeform window and be resized.
- **Always-on-Top Pin Button.** Adds a pin button that keeps a window above others, including while dragging unpinned windows. Unpinning an unfocused window tucks it cleanly right behind the active window.
- **Hide Fullscreen Button on Windowed Apps.** Hides the extra fullscreen button on normal and maximized windows.
- **Long-Press Maximize for Fullscreen.** Hold Maximize or Restore to enter or leave immersive fullscreen for that window.
- **Hide App Icon Dropdown Arrow.** Hides the arrow next to the app icon. The icon still opens its menu.
- **Window corner radius.** Rounds floating window corners, including the thin outline. 0 is square. Range 0 to 48 dp (with **Reset**).
- **Enable Enhanced Window Menu.** Adds extra tools to the menu opened from the app icon:
  - **Window Opacity Slider** (20%–100%)
  - **Center & Keep Awake Buttons**
  - **Tiling picker** for four halves and four corners
  - **Show App Info Shortcut**
- **Default Window Opacity.** Starting opacity for windows you have not adjusted individually. Default 100%. Range 30% to 100% (with **Reset**).

### Internal DeX

- **Taskbar & Panels:**
  - **Enable Desktop Taskbar.** Shows the desktop taskbar with running apps, live notification count badge, quick settings, calendar, and audio controls on the built-in display.
  - **Use Standard Notification & Quick Settings Shade.** Opens the full pull-down system shade instead of compact popups.
  - **Enable Custom Taskbar Layout.** Off by default. Replaces Samsung's fixed navigation bar with modular 4-zone customization (**Left Edge**, **Main Bar**, **Right (Before Status)**, **Far Right (After Status)**), Center or Left Edge alignment, per-item visibility toggles, drag-and-drop ordering across zones, and an optional iconless **Show Desktop** strip with adjustable thickness (`6–36 dp`). Turning it off restores Samsung's real navigation bar and stock taskbar placement immediately while preserving your saved layout.
  - **Enable Custom App Drawer (Start Menu).** Off by default. Replaces Samsung's app drawer (taskbar button and `Super`/Windows key) with a desktop-style **Start Menu Popup** or **Desktop Full Panel** featuring live search, Pinned/All Apps tabs, A–Z / Recent sorting, configurable columns and icon size, right-click actions (**Pin to Start**, **Add to Desktop**, **App Info**, **Uninstall**), quick utility shortcuts, and a footer **Power** menu (**Lock Screen**, **Power Menu**, **Restart**, **Power Off**, plus enabled **Advanced Power Menu** actions).
  - **Taskbar Icon & Text Scale.** 70%–140% (Default 100%, with **Reset**).
  - **Taskbar Height.** 75%–135% (Default 100%, with **Reset**).
- **Desktop:**
  - **Copy Settings from External Desktop.** Copies workspace toggles, folder path, `"New"` menu file types, and icon size from External Desktop.
  - **Open Shortcuts in Resizable Windows / Free Grid Placement / Double-Click to Open Shortcuts.** Independent workspace behavior toggles.
  - **File-Based Desktop & Desktop Folder Path.** Uses a real storage folder (default `/storage/emulated/0/Desktop`) with `.dexsc` shortcuts, folders, APKs, media, and documents.
  - **Extract ZIP.** Right-click a ZIP file to unpack it into a new folder beside the archive. If the name is taken, DeX+ adds a number, such as `Photos (2)`.
  - **Custom `"New"` Menu File Types.** Add, remove, or reset custom file templates shown under Desktop right-click → **New**.
  - **Desktop Icon Size.** 70%–140% square-cell grid scaling (Default 100%, with **Reset**).
  - **Create Classic Icons in Desktop Folder / Reset Internal Desktop Shortcuts.**
- **Display & DPI:**
  - **Internal DeX DPI Multiplier.** Runtime density multiplier (`0.50x` to `1.50x`, default `1.00x`) applied dynamically on top of the built-in display's original system density while Internal DeX is active, without mutating Android's stored system DPI.

### External DeX

Applies strictly to connected monitors and simulated secondary displays without leaking onto the built-in display:

- **External Taskbar:**
  - **Enable Custom Taskbar Layout.** Independent per-display 4-zone taskbar customization, drag-and-drop item placement, Main Bar alignment, and Show Desktop strip (off by default).
  - **Enable Custom App Drawer (Start Menu).** Independent Start Menu / Desktop Full Panel toggle for external displays (off by default).
  - **External Taskbar Icon & Text Scale.** Icons and text follow the external display’s DPI. Adjust from 70% to 140% or use **Reset** to return to 100%.
  - **External Taskbar Height.** Adjust from 75% to 135% of the height at the external display’s DPI. **Reset** restores 100%.
- **External Desktop:**
  - **Enable Custom Desktop on External Displays.** Runs an independent instance of the DeX+ desktop workspace on external monitors, launching apps directly onto the external display.
  - **Copy Settings from Internal Desktop.** One-tap profile copy from Internal Desktop.
  - **Full Independent Settings.** Independent resizable-window launch, free grid placement, double-click, file-based desktop, custom folder path, `"New"` menu file types, icon size, and shortcut management.
  - **Shared desktop folders.** When both desktops use the same folder, they share rows and columns so shortcuts occupy the same slots on both screens. The display that fits more columns controls icon sizing. The other slider stays locked and keeps its saved value for when the grids separate. Taskbar sizes and display DPI remain independent.
- **External Display & DPI:**
  - **External DeX DPI Multiplier.** Runtime density multiplier (`0.50x` to `2.00x`, default `1.00x`) applied dynamically on top of the external display's original system density, affecting apps, windows, and UI independently of the built-in display without mutating stored system DPI.

Changes apply as soon as you toggle them.

## AI disclaimer

Most of this project was written with help from AI coding tools, then tried on a Samsung tablet running One UI desktop mode.

- The hooks follow Samsung and Android internal code that is not a public API. A system update can break them.
- Some behavior was tuned from what showed up on one device, not from a full test matrix.
- Comments and names in the code can lag behind what the settings screen actually does.
- Nothing here is reviewed or supported by Samsung, Google, or the LSPosed project.

Read the code before you install it. It runs inside One UI Home, System UI, the Samsung keyboard, and the Android framework. Use a device you can recover.

## What it does

**Taskbar.** Shows the desktop taskbar on the built-in display, with a live notification count badge, quick settings, battery/charging indicator, calendar, and audio controls. Taskbar icon scale and height are adjustable. Notification and quick settings buttons can open the compact DeX panels or the normal system shade. Panel sizing uses the tablet density rather than an external-monitor density.

**Desktop.** Full-screen desktop icon grid that automatically computes columns and rows to fill the screen based on **Desktop Icon Size**. Supports marquee drag-box selection, **Shift** / **Ctrl** click multi-selection, dragging single or multiple icons across the grid, drag-and-drop from the One UI App Drawer, right-click context menus (including **Free Grid Placement** toggle and **Open Desktop folder in My Files**), automatic "Add to Home" shortcut redirection, Chrome/Edge deep shortcuts, and **File-Based Desktop** (`.dexsc` shortcuts plus real folders opened directly in My Files, `.apk` files with an Android badge that launch the package installer, and media/documents).

**Windows.** Title-bar back button for that window only. Pin to keep a window above others. Drag a maximized window by its title bar to restore it and keep moving it. Drag to the top edge to maximize with square corners instead of leaving DeX. Long-press maximize for immersive fullscreen. App fullscreen requests either stay inside the window or keep DeX active and cleanly restore the desktop on exit. App-icon menu can include opacity, center, keep-awake, and app info. Window corner radius applies to floating windows and the thin outline. Default opacity applies to windows you have not adjusted individually.

**Status bar.** The top status bar can be hidden in desktop mode so windows use that space.

The clock and date popup on the taskbar is not given the same density treatment as the notification and quick settings panels. It can still look small.

## Install

1. Open the [latest release](https://github.com/udunuss/dexplus/releases/latest) and download the `DexPlus-*.apk` file.
2. Install the APK.
3. In LSPosed, enable DeX+ for:
   - System framework (`android`)
   - System UI (`com.android.systemui`)
   - One UI Home (`com.sec.android.app.launcher`)
   - Samsung Keyboard (`com.samsung.android.honeyboard`), if you use it
4. Reboot.

Do not enable this module together with the external DeX module. If that module is already loaded, DeX+ skips its hooks.

After the first reboot, the in-app restart buttons reload One UI Home and System UI when you change settings. They do not need root.

## Build on your own machine

You need Java 17, Android SDK platform 34, build-tools that provide `aapt2`, `d8`, `zipalign`, and `apksigner`, and your own keystore.

```bash
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$ANDROID_HOME/build-tools/35.0.0:$PATH"
export ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
export KEYSTORE=/path/to/your-keystore.jks
export KEY_ALIAS=your_alias
export KEYSTORE_PASSWORD=your_store_password
export KEY_PASSWORD=your_key_password
chmod +x build.sh
./build.sh
```

The APK is written to `DexPlus-<version>.apk` when `FINAL_APK` is set, and to `DexPlus.apk` otherwise.

On Termux, if `d8` is not installed, set `R8_JAR` to an `r8.jar` path; `build.sh` also checks `$PREFIX/share/java/r8.jar` and uses `$PREFIX/tmp` automatically when available. If `/system/framework/framework-res.apk` exists, the script uses it when linking resources.

## Version

`1.5.0-dex` (`versionCode` 10500)

### Highlights in `1.5.0-dex`

- **Eight-Way Window Tiling.** Drag a window to an edge or corner, or click the app icon and choose a tile above **App info**. All four corners share one horizontal and one vertical divider. Newly snapped windows use the space left after resizing.
- **Window Drag Fixes.** Restore a maximized window from anywhere you can drag its title bar. On external displays, snap and maximize previews now wait until the pointer reaches the edge.
- **External DeX.** The desktop switcher opens full screen and closes after you select a desktop. Taskbar and desktop icons now follow the external display’s DPI.
- **File-Based Desktop.** Desktops sharing a folder now use the same rows and columns, keeping shortcuts in matching positions. Right-click dragging opens only one context menu.

### Highlights in `1.4.1-dex`

- **Redesigned Custom App Drawer / Start Menu.** Both popup and full-panel layouts now use a more opaque background, underlined tabs, matching icons, and a grid sized for complete rows. Search shows live result counts, and the empty **Pinned** tab includes **Browse all apps**.
- **Extract ZIP on the File-Based Desktop.** Right-click a ZIP archive to extract it into a new folder beside the original. DeX+ checks file integrity and numbers the folder when its name is already taken. Supports up to 10,000 entries and 4 GiB of uncompressed data.
- **Desktop Dialog Fix.** Delete and removal confirmations, **Properties**, the quick text viewer, and the fallback folder browser now appear above open DeX app windows on the same display.

### Highlights in `1.4.0-dex`

- **Modular 4-Zone Drag-and-Drop Taskbar Customization (Internal & External DeX):** Added a per-display **Enable Custom Taskbar Layout** toggle (off by default) that replaces Samsung's rigid navigation bar with customizable Back, Home/Show Desktop, Recents, App Drawer, Finder, and Pinned & Running Apps placement across 4 zones (**Left Edge**, **Main Bar**, **Right (Before Status)**, **Far Right (After Status)**), Center or Left Edge alignment, and an optional iconless Windows-style **Show Desktop** strip (`6–36 dp`). Drag items across zones or up/down to reorder live in Settings, or toggle the feature off at any time to restore Samsung's real navigation bar and stock taskbar placement without losing your saved layout.
- **Native-Crisp Custom Navigation Icons:** Clones Samsung's 2-layer `LayerDrawable` with native light/dark alpha crossfade (`NavigationBarButtonsLayout.d(float)`) and native `ScaleType.CENTER` sizing so custom Back, Home, and Recents buttons match Samsung's stock appearance cleanly across light and dark wallpapers.
- **Custom Desktop App Drawer / Start Menu with Power Options:** Added a per-display **Enable Custom App Drawer** toggle (off by default) that replaces Samsung's app drawer (via taskbar button or `Super`/Windows key) with either a **Start Menu Popup** seated directly above the taskbar or a **Desktop Full Panel**, complete with instant search, Pinned/All Apps tabs, A–Z / Recent sorting, configurable columns and icon scaling, right-click actions (**Open**, **Pin to Start**, **Add to Desktop**, **App Info**, **Uninstall**), quick footer shortcuts (**Files**, **Settings**, **DeX+**), and a **Power** menu (**Lock Screen**, **Power Menu**, **Restart**, **Power Off** with inline 2-tap confirmation, plus enabled **Advanced Power Menu** actions).

### Highlights in `1.3.4-dex`

- **On-Screen Keyboard Window Slide-Down Regression Fix (`v1.3.2` regression):** Fixed a regression introduced in `v1.3.2` where opening the docked on-screen keyboard pushed fullscreen and maximized windows downward by the hidden status-bar height. Removed the `DROP_STATUS_INSET` gate from `CLEAR_TYPING_TOP` on built-in `DisplayLayout.getStableBounds(Rect)` so `DesktopImeHandler.onImeStartPositioning` (along with tiling and drag-area bounds) sees `top = 0` while the status bar is collapsed, while keeping external displays untouched. Also hooked `DesktopImeHandler.onImeStartPositioning` with a nested-safe `ThreadLocal` depth stack scoped to Display `0`.

### Highlights in `1.3.3-dex`

- **External Display Standard Shade Regression Fix (`v1.3.2` regression):** Fixed a regression introduced in `v1.3.2` where enabling **Use standard notification & Quick Settings shade** also intercepted clicks on external displays and opened the standard Android shade on the built-in screen instead of the external display's DeX panel. Display ownership is now resolved per `DexPanelManager` from display-scoped views/ViewModels rather than `ApplicationContext`.
- **Built-In Taskbar Notification Parity & Live Listener Binding Fix:** Fixed missing/reduced notifications on the built-in Internal DeX taskbar compared to the standard shade (a regression/filtering issue affecting `v1.3.2`) by fixing the inverted `NotificationListener.d()` filter polarity, binding Samsung's unexported DeX `NotificationListener` via `semBindNotificationListener` (and guarding `semUnBindNotificationListener` on external display disconnect), and lifting stock external-DeX `INSIGNIFICANT` and `android.ongoingActivityNoti.style` suppression on the built-in Internal DeX display only.

### Highlights in `1.3.2-dex`

- **Built-in Notification Pill & DeX Panel DPI Fix:** Heads-up notification pills and DeX popups now scale to native built-in display density instead of falling back to 160dpi external-DeX sizing.
- **Maximized Window Square Corners Fix:** Keeps maximized and fullscreen windows cleanly square (`0 px`) across built-in and external displays.
- **JSON Settings Backup/Restore, Power Menu Options & IPC Hardening:** Added JSON export/import backup tools, live hook/display diagnostics, customizable lockscreen-aware power menu actions, extracted `DesktopFileOps` with clipboard/drag-and-drop, signature-protected IPC, and SHA-256 release checksums.

### Highlights in `1.3.1-dex`

- **Non-Compounding Runtime DPI Multipliers:** Replaced the persisted signed DPI offsets with independent runtime DPI multipliers (**Internal DeX** `0.50x`–`1.50x`, **External DeX** `0.50x`–`2.00x`, default `1.00x`) hijacked dynamically in `DisplayContent.updateDisplayAndOrientation` without modifying Android's stored system DPI, preventing DPI compounding across reboots.
- **Working Per-Window Keep Awake:** Replaced the ineffective `SurfaceControlViewHost` `setKeepScreenOn` call with a lifecycle-managed SystemUI `PowerManager` `SCREEN_BRIGHT_WAKE_LOCK` that stays active while a Keep-Awake window is visible and automatically releases when toggled off, minimized, closed, or disabled.
- **App Info Menu Icon Aspect Fix:** Replaced the raw bitmap assignment in the window app-icon menu with a `SquareBitmapDrawable` matching sibling icon intrinsic dimensions and clamping draw bounds to a centered 1:1 square so the App info icon no longer stretches vertically.

### Highlights in `1.3.0-dex`

- **Redesigned DeX+ Settings UI:** Rebuilt with a grouped sidebar navigation rail (**Overview**, **Shared**, **Internal DeX**, **External DeX**), custom vector icons, scope badges, live connected-display status, and dedicated **Display & DPI** sections.
- **Full External DeX Support & Isolation:** Scoped taskbar, display-context, app-launch, right-click, and Finder/panel hooks so connected monitors and simulated secondary displays work natively without leaking into the built-in display, plus automatic live-wallpaper recovery when disconnecting a secondary display.
- **Independent Internal & External Desktop Instances:** Both displays now run full independent instances of the DeX+ desktop workspace with their own settings, shortcut stores, `"New"` menu file types, and one-tap **Copy Settings** buttons. When both use File-Based Desktop with the same folder, horizontal grid counts and icon moves sync live across displays and the narrower desktop's icon slider is gracefully locked while preserving its saved preference.
- **Per-Display Signed DPI Offsets:** Replaced the old DPI override toggle with independent signed DPI offset sliders (`-120..+120` Internal, `-160..+160` External) applied via `WindowManagerService` so apps, windows, and UI scale cleanly on each display.
- **Square Desktop Grid, Top-Edge Maximize & Pin Polish:** Switched desktop grids to proportional square cells at all icon sizes, eliminated the center-top maximize dead zone, kept pinned windows above elevated dragged windows, and refined unpinning unfocused windows to tuck cleanly behind the active window.

### Highlights in `1.2.47-dex` – `1.2.51-dex`

- **Desktop Inline Rename & Creation Flow:** Replaced the rename dialog with direct inline text editing under desktop icons, fixed the white focus highlight overlay on Enter, and started inline rename with only the filename stem selected when creating new folders or files.
- **Desktop "New" Submenu & Custom File Types:** Grouped item creation under a **"New"** submenu with a right-aligned chevron arrow and tighter `8dp` menu corners, plus a **"New" Menu File Types** editor in **DeX+ Settings → Desktop** to add, remove, or reset custom file templates.
- **Drag & Drop with Folders and Samsung My Files:** Added dropping desktop files into desktop folders and two-way moving of files/folders between Desktop and Samsung My Files.
- **Bluetooth Mouse Software Keyboard Fix:** Kept the software keyboard available when only a Bluetooth/wireless mouse with a keyboard HID descriptor is connected without a real physical keyboard.

### Highlights in `1.2.45-dex` – `1.2.46-dex`

- **Browser Video Fullscreen & Square Maximized Corners:** Maximized windows now get square corners (`0` radius on decor and outline). With **Fullscreen inside the window** turned off, entering browser video fullscreen no longer exits DeX, and exiting fullscreen now immediately restores visibility of underlying desktop windows, icons, and wallpaper instead of showing a black desktop.
- **Windows-Style Desktop & File-Based Desktop:** Removed the old Home Screen customization mode and manual column/row settings so the unified **Desktop** automatically fills available space from icon size, with **Free Grid Placement** and **Double-Click to Open Shortcuts** enabled by default and fresh installs starting with only the **Settings** icon. Added drag-box selection, **Shift**/**Ctrl** multi-select and multi-icon drag, right-click **Free Grid Placement** toggle, optional **File-Based Desktop** (`.dexsc` shortcuts plus real files, folders opening directly inside My Files, and `.apk` files with an Android badge that open the package installer), and **Reset** buttons on every slider.
- **Taskbar & Context Menu Fixes:** Fixed notification count badge not updating until first click, prevented battery icon shrinking on dark-mode toggle or charging animation, and removed redundant context menu actions.

## License

DeX+ is released under the [MIT License](LICENSE).
