package com.udunus.dexplus.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Display;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.udunus.dexplus.util.ModConfig;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class SettingsActivity extends Activity {
    private static final String STATE_SELECTED_TAB = "selected_tab_index";
    private static final int REQ_EXPORT_JSON = 1001;
    private static final int REQ_IMPORT_JSON = 1002;
    private static final int REQ_PICK_FOLDER_INT = 1003;
    private static final int REQ_PICK_FOLDER_EXT = 1004;
    private static final long SEEKBAR_DEBOUNCE_MS = 300L;
    private static final int MAX_IMPORT_JSON_BYTES = 256 * 1024;
    private static final String POWER_ACTIONS_NONE_SENTINEL = "none";
    private static final String TAG_ALWAYS_DISABLED = "dexplus_always_disabled";

    private static final int COLOR_OVERVIEW = Color.rgb(59, 130, 246);   // Blue
    private static final int COLOR_SHARED = Color.rgb(139, 92, 246);     // Violet
    private static final int COLOR_INTERNAL = Color.rgb(16, 185, 129);   // Emerald
    private static final int COLOR_EXTERNAL = Color.rgb(245, 158, 11);   // Amber

    private static final String[] POWER_ACTION_IDS = new String[]{
            "soft_reboot",
            "restart_systemui",
            "recovery",
            "download",
            "bootloader",
            "safemode"
    };
    private static final String[] POWER_ACTION_LABELS = new String[]{
            "Soft Reboot",
            "Restart System UI",
            "Recovery",
            "Download Mode",
            "Bootloader",
            "Safe Mode"
    };

    private static final String[][] DESKTOP_COPY_BOOL_KEYS = new String[][]{
            {ModConfig.KEY_DESKTOP_FREEFORM_LAUNCH, ModConfig.KEY_EXTERNAL_DESKTOP_FREEFORM_LAUNCH, "1"},
            {ModConfig.KEY_DESKTOP_FREE_PLACEMENT, ModConfig.KEY_EXTERNAL_DESKTOP_FREE_PLACEMENT, "1"},
            {ModConfig.KEY_DESKTOP_DOUBLE_CLICK, ModConfig.KEY_EXTERNAL_DESKTOP_DOUBLE_CLICK, "1"},
            {ModConfig.KEY_DESKTOP_FILE_BASED, ModConfig.KEY_EXTERNAL_DESKTOP_FILE_BASED, "0"}
    };

    private static final class NavEntry {
        final String group;
        final String title;
        final String subtitle;
        final String scopeBadge;
        final int accentColor;
        final int iconKind;

        NavEntry(String group, String title, String subtitle, String scopeBadge, int accentColor, int iconKind) {
            this.group = group;
            this.title = title;
            this.subtitle = subtitle;
            this.scopeBadge = scopeBadge;
            this.accentColor = accentColor;
            this.iconKind = iconKind;
        }
    }

    private static final NavEntry[] NAV_ENTRIES = new NavEntry[]{
            new NavEntry(
                    "OVERVIEW",
                    "Overview",
                    "Status, displays, keyboard, power menu & quick actions",
                    "SYSTEM",
                    COLOR_OVERVIEW,
                    SettingsNavIconView.ICON_OVERVIEW),
            new NavEntry(
                    "SHARED",
                    "Window Controls",
                    "Title bar buttons, pinning, fullscreen, corners & window menu",
                    "SHARED · ALL DISPLAYS",
                    COLOR_SHARED,
                    SettingsNavIconView.ICON_WINDOWS),
            new NavEntry(
                    "INTERNAL DEX",
                    "Taskbar & Panels",
                    "Taskbar layout, nav buttons, custom Start Menu, panels & scaling",
                    "BUILT-IN DISPLAY",
                    COLOR_INTERNAL,
                    SettingsNavIconView.ICON_INT_TASKBAR),
            new NavEntry(
                    "INTERNAL DEX",
                    "Desktop",
                    "Built-in icons, grid placement, file-based folder & shortcuts",
                    "BUILT-IN DISPLAY",
                    COLOR_INTERNAL,
                    SettingsNavIconView.ICON_INT_DESKTOP),
            new NavEntry(
                    "INTERNAL DEX",
                    "Display & DPI",
                    "Built-in display density multiplier for apps, windows & UI",
                    "BUILT-IN DISPLAY",
                    COLOR_INTERNAL,
                    SettingsNavIconView.ICON_INT_DPI),
            new NavEntry(
                    "EXTERNAL DEX",
                    "External Taskbar",
                    "Monitor taskbar layout, nav buttons, Start Menu & scaling",
                    "EXTERNAL DISPLAYS",
                    COLOR_EXTERNAL,
                    SettingsNavIconView.ICON_EXT_TASKBAR),
            new NavEntry(
                    "EXTERNAL DEX",
                    "External Desktop",
                    "Independent DeX+ desktop workspace & icon sizing for monitors",
                    "EXTERNAL DISPLAYS",
                    COLOR_EXTERNAL,
                    SettingsNavIconView.ICON_EXT_DESKTOP),
            new NavEntry(
                    "EXTERNAL DEX",
                    "External Display & DPI",
                    "Connected monitor density multiplier for apps, windows & UI",
                    "EXTERNAL DISPLAYS",
                    COLOR_EXTERNAL,
                    SettingsNavIconView.ICON_EXT_DPI)
    };

    private SharedPreferences mPrefs;
    private DisplayManager mDisplayManager;
    private final Handler mUiHandler = new Handler(Looper.getMainLooper());
    private final Map<String, Runnable> mPendingSeekSaves = new HashMap<>();

    private Typeface mTypefaceBold;
    private Typeface mTypefaceMedium;

    private boolean mIsDark;
    private boolean mIsCompact;
    private int mLastDensityDpi;

    private int mBgColor;
    private int mSidebarColor;
    private int mCardColor;
    private int mCardStrokeColor;
    private int mSurfaceElevated;
    private int mTextPrimary;
    private int mTextSecondary;
    private int mDividerColor;
    private int mRippleColor;

    private int mSelectedTab = 0;
    private boolean mSuppressPrefCallbacks = false;

    private final List<LinearLayout> mTabButtons = new ArrayList<>();
    private final List<TextView> mTabTitles = new ArrayList<>();
    private final List<SettingsNavIconView> mTabIcons = new ArrayList<>();
    private final List<View> mTabIndicators = new ArrayList<>();
    private final List<View> mTabPages = new ArrayList<>();
    private ScrollView mContentScroll;
    private TextView mPageHeaderTitle;
    private TextView mPageHeaderSubtitle;
    private TextView mPageScopeBadge;

    // Dynamic Overview & Diagnostics views
    private TextView mHeroDisplaySummaryTv;
    private TextView mDiagHookStatusTv;
    private TextView mDiagDexStatusTv;
    private LinearLayout mDiagDisplayList;
    private TextView mPowerActionsSummaryTv;

    // Dependent row groups for parent-toggle dimming
    private final List<View> mPowerMenuDependents = new ArrayList<>();
    private final List<View> mHeaderMenuDependents = new ArrayList<>();
    private final List<View> mInternalTaskbarDependents = new ArrayList<>();
    private final List<View> mInternalCustomLayoutDependents = new ArrayList<>();
    private final List<View> mExternalCustomLayoutDependents = new ArrayList<>();
    private final List<View> mInternalHomeSliverDependents = new ArrayList<>();
    private final List<View> mExternalHomeSliverDependents = new ArrayList<>();
    private final List<View> mInternalCustomDrawerDependents = new ArrayList<>();
    private final List<View> mExternalCustomDrawerDependents = new ArrayList<>();
    private final List<View> mInternalFileBasedDependents = new ArrayList<>();
    private final List<View> mExternalDesktopDependents = new ArrayList<>();
    private final List<View> mExternalFileBasedDependents = new ArrayList<>();
    private final List<Runnable> mPrefSyncUpdaters = new ArrayList<>();

    private static final class SeekBarRowHandle {
        final LinearLayout container;
        final SeekBar seekBar;
        final TextView resetChip;
        final TextView summaryTv;
        final String defaultSummary;

        SeekBarRowHandle(
                LinearLayout container,
                SeekBar seekBar,
                TextView resetChip,
                TextView summaryTv,
                String defaultSummary) {
            this.container = container;
            this.seekBar = seekBar;
            this.resetChip = resetChip;
            this.summaryTv = summaryTv;
            this.defaultSummary = defaultSummary;
        }

        void setSyncedDisabled(boolean disabled, String note) {
            seekBar.setEnabled(!disabled);
            if (resetChip != null) {
                resetChip.setEnabled(!disabled);
                resetChip.setAlpha(disabled ? 0.35f : 1.0f);
            }
            container.setAlpha(disabled ? 0.48f : 1.0f);
            summaryTv.setText(disabled && note != null ? note : defaultSummary);
        }
    }

    private static final class FolderPathHandle {
        final String key;
        final String defaultPath;
        final TextView pathTv;
        final TextView statusTv;
        final Button grantBtn;

        FolderPathHandle(String key, String defaultPath, TextView pathTv, TextView statusTv, Button grantBtn) {
            this.key = key;
            this.defaultPath = defaultPath;
            this.pathTv = pathTv;
            this.statusTv = statusTv;
            this.grantBtn = grantBtn;
        }
    }

    private SeekBarRowHandle mInternalIconScaleRow;
    private SeekBarRowHandle mExternalIconScaleRow;
    private FolderPathHandle mInternalFolderHandle;
    private FolderPathHandle mExternalFolderHandle;

    private final Runnable mCoalescedDisplayRefresh = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            refreshHeroAndDiagnostics();
            refreshSharedDesktopIconSyncState();
        }
    };

    private final Runnable mCoalescedPrefsRefresh = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            syncControlsFromPrefs();
            refreshAllDynamicStates();
        }
    };

    private final DisplayManager.DisplayListener mDisplayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {
            scheduleDisplayRefresh();
        }

        @Override
        public void onDisplayRemoved(int displayId) {
            scheduleDisplayRefresh();
        }

        @Override
        public void onDisplayChanged(int displayId) {
            scheduleDisplayRefresh();
        }
    };

    private final SharedPreferences.OnSharedPreferenceChangeListener mPrefsListener =
            new SharedPreferences.OnSharedPreferenceChangeListener() {
                @Override
                public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
                    mUiHandler.removeCallbacks(mCoalescedPrefsRefresh);
                    mUiHandler.post(mCoalescedPrefsRefresh);
                }
            };

    // Hooked by MainHook to return true when active in LSPosed
    public static boolean isModuleActive() {
        return false;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(savedInstanceState);

        if (savedInstanceState != null) {
            mSelectedTab = savedInstanceState.getInt(STATE_SELECTED_TAB, 0);
        }

        mTypefaceBold = Typeface.create("sans-serif-medium", Typeface.BOLD);
        mTypefaceMedium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        mPrefs = ModConfig.getLocalPrefs(this);
        mDisplayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);

        rebuildUi();

        if (mDisplayManager != null) {
            try {
                mDisplayManager.registerDisplayListener(mDisplayListener, mUiHandler);
            } catch (Throwable ignored) {}
        }
        try {
            mPrefs.registerOnSharedPreferenceChangeListener(mPrefsListener);
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAllDynamicStates();
    }

    @Override
    protected void onPause() {
        flushPendingSeekSaves();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        flushPendingSeekSaves();
        mUiHandler.removeCallbacksAndMessages(null);
        if (mDisplayManager != null) {
            try {
                mDisplayManager.unregisterDisplayListener(mDisplayListener);
            } catch (Throwable ignored) {}
        }
        if (mPrefs != null) {
            try {
                mPrefs.unregisterOnSharedPreferenceChangeListener(mPrefsListener);
            } catch (Throwable ignored) {}
        }
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean nextDark = (newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        boolean nextCompact = newConfig.screenWidthDp < 620;
        int nextDensityDpi = newConfig.densityDpi;
        if (nextDark != mIsDark || nextCompact != mIsCompact || nextDensityDpi != mLastDensityDpi) {
            flushPendingSeekSaves();
            rebuildUi();
        } else {
            scheduleDisplayRefresh();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_SELECTED_TAB, mSelectedTab);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;

        if (requestCode == REQ_EXPORT_JSON) {
            handleExportJsonToUri(uri);
        } else if (requestCode == REQ_IMPORT_JSON) {
            handleImportJsonFromUri(uri);
        } else if (requestCode == REQ_PICK_FOLDER_INT || requestCode == REQ_PICK_FOLDER_EXT) {
            boolean external = (requestCode == REQ_PICK_FOLDER_EXT);
            handlePickedFolderTreeUri(uri, external);
        }
    }

    private void scheduleDisplayRefresh() {
        mUiHandler.removeCallbacks(mCoalescedDisplayRefresh);
        mUiHandler.postDelayed(mCoalescedDisplayRefresh, 80L);
    }

    private void flushPendingSeekSaves() {
        if (mPendingSeekSaves.isEmpty()) return;
        List<Runnable> pending = new ArrayList<>(mPendingSeekSaves.values());
        mPendingSeekSaves.clear();
        for (Runnable r : pending) {
            mUiHandler.removeCallbacks(r);
            try {
                r.run();
            } catch (Throwable ignored) {}
        }
    }

    private void rebuildUi() {
        Configuration cfg = getResources().getConfiguration();
        mIsDark = (cfg.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        mIsCompact = cfg.screenWidthDp < 620;
        mLastDensityDpi = cfg.densityDpi;

        mBgColor = mIsDark ? Color.rgb(11, 16, 26) : Color.rgb(243, 246, 250);
        mSidebarColor = mIsDark ? Color.rgb(15, 22, 35) : Color.rgb(235, 240, 247);
        mCardColor = mIsDark ? Color.rgb(22, 31, 48) : Color.WHITE;
        mCardStrokeColor = mIsDark ? Color.argb(26, 255, 255, 255) : Color.argb(18, 15, 23, 42);
        mSurfaceElevated = mIsDark ? Color.rgb(31, 43, 64) : Color.rgb(226, 232, 240);
        mTextPrimary = mIsDark ? Color.rgb(244, 247, 252) : Color.rgb(15, 23, 42);
        mTextSecondary = mIsDark ? Color.rgb(148, 163, 184) : Color.rgb(100, 116, 139);
        mDividerColor = mIsDark ? Color.argb(24, 255, 255, 255) : Color.argb(20, 15, 23, 42);
        mRippleColor = mIsDark ? Color.argb(38, 255, 255, 255) : Color.argb(26, 15, 23, 42);

        mTabButtons.clear();
        mTabTitles.clear();
        mTabIcons.clear();
        mTabIndicators.clear();
        mTabPages.clear();
        mPowerMenuDependents.clear();
        mHeaderMenuDependents.clear();
        mInternalTaskbarDependents.clear();
        mInternalCustomLayoutDependents.clear();
        mExternalCustomLayoutDependents.clear();
        mInternalHomeSliverDependents.clear();
        mExternalHomeSliverDependents.clear();
        mInternalCustomDrawerDependents.clear();
        mExternalCustomDrawerDependents.clear();
        mInternalFileBasedDependents.clear();
        mExternalDesktopDependents.clear();
        mExternalFileBasedDependents.clear();
        mPrefSyncUpdaters.clear();
        mInternalIconScaleRow = null;
        mExternalIconScaleRow = null;
        mInternalFolderHandle = null;
        mExternalFolderHandle = null;
        mHeroDisplaySummaryTv = null;
        mDiagHookStatusTv = null;
        mDiagDexStatusTv = null;
        mDiagDisplayList = null;
        mPowerActionsSummaryTv = null;

        boolean compact = mIsCompact;

        LinearLayout rootSplit = new LinearLayout(this);
        rootSplit.setOrientation(compact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        rootSplit.setBackgroundColor(mBgColor);

        if (compact) {
            rootSplit.addView(buildCompactTopBar(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            View topDivider = new View(this);
            topDivider.setBackgroundColor(mDividerColor);
            rootSplit.addView(topDivider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        } else {
            LinearLayout sidebar = buildSidebar();
            rootSplit.addView(sidebar, new LinearLayout.LayoutParams(
                    dp(268), ViewGroup.LayoutParams.MATCH_PARENT));

            View railDivider = new View(this);
            railDivider.setBackgroundColor(mDividerColor);
            rootSplit.addView(railDivider, new LinearLayout.LayoutParams(
                    dp(1), ViewGroup.LayoutParams.MATCH_PARENT));
        }

        LinearLayout rightPane = new LinearLayout(this);
        rightPane.setOrientation(LinearLayout.VERTICAL);
        rightPane.setBackgroundColor(mBgColor);

        LinearLayout pageHeader = new LinearLayout(this);
        pageHeader.setOrientation(LinearLayout.VERTICAL);
        int hPad = dp(compact ? 18 : 30);
        pageHeader.setPadding(hPad, dp(compact ? 14 : 24), hPad, dp(compact ? 12 : 16));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        mPageHeaderTitle = new TextView(this);
        mPageHeaderTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 19f : 23f);
        mPageHeaderTitle.setTypeface(mTypefaceBold);
        mPageHeaderTitle.setTextColor(mTextPrimary);
        titleRow.addView(mPageHeaderTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mPageScopeBadge = new TextView(this);
        mPageScopeBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        mPageScopeBadge.setTypeface(mTypefaceBold);
        mPageScopeBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        mPageScopeBadge.setSingleLine(true);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.setMarginStart(dp(10));
        titleRow.addView(mPageScopeBadge, badgeLp);

        pageHeader.addView(titleRow);

        mPageHeaderSubtitle = new TextView(this);
        mPageHeaderSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 12f : 13f);
        mPageHeaderSubtitle.setTextColor(mTextSecondary);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(4);
        pageHeader.addView(mPageHeaderSubtitle, subLp);

        rightPane.addView(pageHeader, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View headerDivider = new View(this);
        headerDivider.setBackgroundColor(mDividerColor);
        rightPane.addView(headerDivider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        mContentScroll = new ScrollView(this);
        mContentScroll.setFillViewport(true);

        FrameLayout pageContainer = new FrameLayout(this);
        pageContainer.setPadding(hPad, dp(compact ? 14 : 20), hPad, dp(32));

        mTabPages.add(buildOverviewPage());
        mTabPages.add(buildWindowControlsPage());
        mTabPages.add(buildTaskbarPage(false));
        mTabPages.add(buildDesktopInstancePage(false));
        mTabPages.add(buildDpiPage(false));
        mTabPages.add(buildTaskbarPage(true));
        mTabPages.add(buildDesktopInstancePage(true));
        mTabPages.add(buildDpiPage(true));

        for (int i = 0; i < mTabPages.size(); i++) {
            View page = mTabPages.get(i);
            pageContainer.addView(page, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        mContentScroll.addView(pageContainer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        rightPane.addView(mContentScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        rootSplit.addView(rightPane, compact
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        selectTab(mSelectedTab);
        refreshAllDynamicStates();
        setContentView(rootSplit);
    }

    private void syncControlsFromPrefs() {
        mSuppressPrefCallbacks = true;
        try {
            for (Runnable updater : mPrefSyncUpdaters) {
                try {
                    updater.run();
                } catch (Throwable ignored) {}
            }
        } finally {
            mSuppressPrefCallbacks = false;
        }
    }

    private void refreshAllDynamicStates() {
        refreshHeroAndDiagnostics();
        refreshPowerMenuSummary();
        refreshFolderStatus(mInternalFolderHandle);
        refreshFolderStatus(mExternalFolderHandle);
        refreshDependentControls();
    }

    private void refreshDependentControls() {
        boolean powerMenuOn = mPrefs.getBoolean(ModConfig.KEY_ADVANCED_POWER_MENU, false);
        setGroupEnabled(mPowerMenuDependents, powerMenuOn);

        boolean headerMenuOn = mPrefs.getBoolean(ModConfig.KEY_HEADER_MENU_CUSTOM_ENABLED, true);
        setGroupEnabled(mHeaderMenuDependents, headerMenuOn);

        boolean intTaskbarOn = mPrefs.getBoolean(ModConfig.KEY_DEX_TASKBAR_ENABLED, true);
        setGroupEnabled(mInternalTaskbarDependents, intTaskbarOn);

        boolean intCustomLayoutOn = intTaskbarOn
                && mPrefs.getBoolean(ModConfig.KEY_TASKBAR_CUSTOM_LAYOUT_ENABLED, false);
        for (int i = 0; i < mInternalCustomLayoutDependents.size(); i++) {
            View v = mInternalCustomLayoutDependents.get(i);
            if (v == null) continue;
            boolean insideDisabledParent = !intTaskbarOn && v.getParent() != null
                    && mInternalTaskbarDependents.contains(v.getParent());
            v.setAlpha((intCustomLayoutOn || insideDisabledParent) ? 1.0f : 0.44f);
            setViewTreeEnabled(v, intCustomLayoutOn);
        }

        boolean intSliverOn = intCustomLayoutOn
                && mPrefs.getInt(ModConfig.KEY_TASKBAR_HOME_STYLE, ModConfig.DEFAULT_TASKBAR_HOME_STYLE) == 1;
        for (int i = 0; i < mInternalHomeSliverDependents.size(); i++) {
            View v = mInternalHomeSliverDependents.get(i);
            if (v == null) continue;
            boolean insideDisabledParent = !intTaskbarOn && v.getParent() != null
                    && mInternalTaskbarDependents.contains(v.getParent());
            v.setAlpha((intSliverOn || insideDisabledParent) ? 1.0f : 0.44f);
            setViewTreeEnabled(v, intSliverOn);
        }

        boolean extCustomLayoutOn = mPrefs.getBoolean(ModConfig.KEY_EXTERNAL_TASKBAR_CUSTOM_LAYOUT_ENABLED, false);
        setGroupEnabled(mExternalCustomLayoutDependents, extCustomLayoutOn);

        boolean extSliverOn = extCustomLayoutOn
                && mPrefs.getInt(ModConfig.KEY_EXTERNAL_TASKBAR_HOME_STYLE, ModConfig.DEFAULT_TASKBAR_HOME_STYLE) == 1;
        setGroupEnabled(mExternalHomeSliverDependents, extSliverOn);

        boolean intDrawerOn = intTaskbarOn && mPrefs.getBoolean(ModConfig.KEY_CUSTOM_APP_DRAWER, false);
        for (int i = 0; i < mInternalCustomDrawerDependents.size(); i++) {
            View v = mInternalCustomDrawerDependents.get(i);
            if (v == null) continue;
            boolean insideDisabledParent = !intTaskbarOn && v.getParent() != null
                    && mInternalTaskbarDependents.contains(v.getParent());
            v.setAlpha((intDrawerOn || insideDisabledParent) ? 1.0f : 0.44f);
            setViewTreeEnabled(v, intDrawerOn);
        }

        boolean extDrawerOn = mPrefs.getBoolean(ModConfig.KEY_EXTERNAL_CUSTOM_APP_DRAWER, false);
        setGroupEnabled(mExternalCustomDrawerDependents, extDrawerOn);

        boolean intFileBased = mPrefs.getBoolean(ModConfig.KEY_DESKTOP_FILE_BASED, false);
        setGroupEnabled(mInternalFileBasedDependents, intFileBased);

        boolean extEnabled = mPrefs.getBoolean(ModConfig.KEY_EXTERNAL_DESKTOP_ENABLED, false);
        setGroupEnabled(mExternalDesktopDependents, extEnabled);

        boolean extFileBased = extEnabled && mPrefs.getBoolean(ModConfig.KEY_EXTERNAL_DESKTOP_FILE_BASED, false);
        for (int i = 0; i < mExternalFileBasedDependents.size(); i++) {
            View v = mExternalFileBasedDependents.get(i);
            if (v == null) continue;
            // Avoid double-dimming views nested inside an already-dimmed wsCard.
            boolean insideDisabledParent = !extEnabled && v.getParent() != null
                    && mExternalDesktopDependents.contains(v.getParent());
            v.setAlpha((extFileBased || insideDisabledParent) ? 1.0f : 0.44f);
            setViewTreeEnabled(v, extFileBased);
        }

        // Apply icon scale sync override after parent-group states are settled.
        refreshSharedDesktopIconSyncState();
    }

    private static void setGroupEnabled(List<View> views, boolean enabled) {
        float alpha = enabled ? 1.0f : 0.44f;
        for (int i = 0; i < views.size(); i++) {
            View v = views.get(i);
            if (v == null) continue;
            v.setAlpha(alpha);
            setViewTreeEnabled(v, enabled);
        }
    }

    private static void setViewTreeEnabled(View v, boolean enabled) {
        if (TAG_ALWAYS_DISABLED.equals(v.getTag())) {
            v.setEnabled(false);
        } else {
            v.setEnabled(enabled);
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                setViewTreeEnabled(vg.getChildAt(i), enabled);
            }
        }
    }

    private int countExternalDisplays() {
        try {
            if (mDisplayManager == null) return 0;
            Display[] displays = mDisplayManager.getDisplays();
            int ext = 0;
            if (displays != null) {
                for (Display d : displays) {
                    if (d != null && d.getDisplayId() != Display.DEFAULT_DISPLAY && d.isValid()) {
                        ext++;
                    }
                }
            }
            return ext;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private String getAppVersionLabel() {
        try {
            String vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            if (vn != null && !vn.isEmpty()) {
                return "v" + vn;
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static int readSystemBaseDensityDpi() {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method getInt = sp.getMethod("getInt", String.class, int.class);
            Object res = getInt.invoke(null, "ro.sf.lcd_density", 0);
            if (res instanceof Integer && ((Integer) res) > 0) {
                return (Integer) res;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private LinearLayout buildCompactTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(mSidebarColor);
        bar.setPadding(dp(14), dp(12), dp(14), dp(10));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), 0, dp(4), dp(10));

        TextView appTitle = new TextView(this);
        appTitle.setText("DeX+");
        appTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        appTitle.setTypeface(mTypefaceBold);
        appTitle.setTextColor(mTextPrimary);
        header.addView(appTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        header.addView(createStatusPill(isModuleActive()));
        bar.addView(header);

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);

        for (int i = 0; i < NAV_ENTRIES.length; i++) {
            final int index = i;
            NavEntry entry = NAV_ENTRIES[i];

            LinearLayout pill = new LinearLayout(this);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setPadding(dp(11), dp(8), dp(12), dp(8));

            SettingsNavIconView icon = new SettingsNavIconView(this, entry.iconKind);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(16), dp(16));
            iconLp.setMarginEnd(dp(6));
            pill.addView(icon, iconLp);

            TextView titleTv = new TextView(this);
            titleTv.setText(entry.title);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            titleTv.setSingleLine(true);
            pill.addView(titleTv);

            View dummyInd = new View(this);
            dummyInd.setVisibility(View.GONE);

            pill.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(index);
                }
            });

            LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            itemLp.setMarginEnd(dp(6));
            tabRow.addView(pill, itemLp);

            mTabButtons.add(pill);
            mTabTitles.add(titleTv);
            mTabIcons.add(icon);
            mTabIndicators.add(dummyInd);
        }

        tabScroll.addView(tabRow);
        bar.addView(tabScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return bar;
    }

    private LinearLayout buildSidebar() {
        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setBackgroundColor(mSidebarColor);
        sidebar.setPadding(dp(14), dp(20), dp(14), dp(16));

        LinearLayout brandRow = new LinearLayout(this);
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER_VERTICAL);
        brandRow.setPadding(dp(8), dp(2), dp(8), dp(16));

        FrameLayout logoBox = new FrameLayout(this);
        GradientDrawable logoBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(59, 130, 246), Color.rgb(124, 58, 237)});
        logoBg.setCornerRadius(dp(12));
        logoBox.setBackground(logoBg);
        TextView logoText = new TextView(this);
        logoText.setText("D+");
        logoText.setTextColor(Color.WHITE);
        logoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        logoText.setTypeface(mTypefaceBold);
        logoText.setGravity(Gravity.CENTER);
        logoBox.addView(logoText, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        logoLp.setMarginEnd(dp(11));
        brandRow.addView(logoBox, logoLp);

        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);

        LinearLayout nameLine = new LinearLayout(this);
        nameLine.setOrientation(LinearLayout.HORIZONTAL);
        nameLine.setGravity(Gravity.CENTER_VERTICAL);

        TextView appTitle = new TextView(this);
        appTitle.setText("DeX+");
        appTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        appTitle.setTypeface(mTypefaceBold);
        appTitle.setTextColor(mTextPrimary);
        nameLine.addView(appTitle);

        String ver = getAppVersionLabel();
        if (!ver.isEmpty()) {
            TextView verTv = new TextView(this);
            verTv.setText(ver);
            verTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            verTv.setTextColor(mTextSecondary);
            LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vLp.setMarginStart(dp(6));
            nameLine.addView(verTv, vLp);
        }
        brandText.addView(nameLine);

        TextView appSubtitle = new TextView(this);
        appSubtitle.setText("One UI Desktop Suite");
        appSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        appSubtitle.setTextColor(mTextSecondary);
        brandText.addView(appSubtitle);

        brandRow.addView(brandText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sidebar.addView(brandRow);

        ScrollView tabScroll = new ScrollView(this);
        tabScroll.setVerticalScrollBarEnabled(false);
        LinearLayout tabList = new LinearLayout(this);
        tabList.setOrientation(LinearLayout.VERTICAL);

        String lastGroup = null;
        for (int i = 0; i < NAV_ENTRIES.length; i++) {
            final int index = i;
            NavEntry entry = NAV_ENTRIES[i];

            if (!entry.group.equals(lastGroup)) {
                lastGroup = entry.group;
                TextView groupTv = new TextView(this);
                groupTv.setText(entry.group);
                groupTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                groupTv.setTypeface(mTypefaceBold);
                groupTv.setTextColor(mTextSecondary);
                groupTv.setLetterSpacing(0.08f);
                LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                gLp.topMargin = (i == 0) ? dp(2) : dp(14);
                gLp.bottomMargin = dp(5);
                gLp.leftMargin = dp(10);
                tabList.addView(groupTv, gLp);
            }

            LinearLayout tabItem = new LinearLayout(this);
            tabItem.setOrientation(LinearLayout.HORIZONTAL);
            tabItem.setGravity(Gravity.CENTER_VERTICAL);
            tabItem.setPadding(dp(8), dp(10), dp(10), dp(10));

            View indicator = new View(this);
            GradientDrawable indBg = new GradientDrawable();
            indBg.setCornerRadius(dp(4));
            indBg.setColor(entry.accentColor);
            indicator.setBackground(indBg);
            LinearLayout.LayoutParams indLp = new LinearLayout.LayoutParams(dp(3.5f), dp(20));
            indLp.setMarginEnd(dp(9));
            tabItem.addView(indicator, indLp);

            SettingsNavIconView icon = new SettingsNavIconView(this, entry.iconKind);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(18), dp(18));
            iconLp.setMarginEnd(dp(10));
            tabItem.addView(icon, iconLp);

            TextView titleTv = new TextView(this);
            titleTv.setText(entry.title);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            titleTv.setSingleLine(true);
            tabItem.addView(titleTv, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            tabItem.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(index);
                }
            });

            LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            itemLp.bottomMargin = dp(3);
            tabList.addView(tabItem, itemLp);

            mTabButtons.add(tabItem);
            mTabTitles.add(titleTv);
            mTabIcons.add(icon);
            mTabIndicators.add(indicator);
        }

        tabScroll.addView(tabList);
        sidebar.addView(tabScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(8), dp(10), dp(8), dp(2));
        footer.addView(createStatusPill(isModuleActive()));
        sidebar.addView(footer);

        return sidebar;
    }

    private TextView createStatusPill(boolean active) {
        TextView badge = new TextView(this);
        badge.setText(active ? "●  LSPosed Active" : "●  LSPosed Inactive");
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        badge.setTypeface(mTypefaceBold);
        int fg = active ? Color.rgb(16, 185, 129) : Color.rgb(245, 158, 11);
        int bg = active
                ? (mIsDark ? Color.argb(38, 16, 185, 129) : Color.argb(26, 16, 185, 129))
                : (mIsDark ? Color.argb(38, 245, 158, 11) : Color.argb(26, 245, 158, 11));
        badge.setTextColor(fg);
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(dp(99));
        badge.setBackground(d);
        badge.setPadding(dp(10), dp(5), dp(10), dp(5));
        return badge;
    }

    private void selectTab(int index) {
        if (index < 0 || index >= mTabPages.size()) index = 0;
        mSelectedTab = index;
        NavEntry activeEntry = NAV_ENTRIES[index];

        if (mPageHeaderTitle != null) {
            mPageHeaderTitle.setText(activeEntry.title);
        }
        if (mPageHeaderSubtitle != null) {
            mPageHeaderSubtitle.setText(activeEntry.subtitle);
        }
        if (mPageScopeBadge != null) {
            mPageScopeBadge.setText(activeEntry.scopeBadge);
            mPageScopeBadge.setTextColor(activeEntry.accentColor);
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setCornerRadius(dp(99));
            badgeBg.setColor(Color.argb(mIsDark ? 42 : 26,
                    Color.red(activeEntry.accentColor),
                    Color.green(activeEntry.accentColor),
                    Color.blue(activeEntry.accentColor)));
            mPageScopeBadge.setBackground(badgeBg);
        }

        for (int i = 0; i < mTabPages.size(); i++) {
            boolean selected = (i == index);
            NavEntry item = NAV_ENTRIES[i];
            mTabPages.get(i).setVisibility(selected ? View.VISIBLE : View.GONE);

            LinearLayout btn = mTabButtons.get(i);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(11));
            if (selected) {
                bg.setColor(Color.argb(mIsDark ? 44 : 26,
                        Color.red(item.accentColor),
                        Color.green(item.accentColor),
                        Color.blue(item.accentColor)));
            } else {
                bg.setColor(Color.TRANSPARENT);
            }
            applyRippleBackground(btn, bg, mRippleColor, dp(11));

            TextView titleTv = mTabTitles.get(i);
            titleTv.setTypeface(selected ? mTypefaceBold : mTypefaceMedium);
            titleTv.setTextColor(selected ? item.accentColor : mTextPrimary);

            if (i < mTabIcons.size()) {
                mTabIcons.get(i).setIconColor(selected ? item.accentColor : mTextSecondary);
            }

            if (i < mTabIndicators.size() && !mIsCompact) {
                mTabIndicators.get(i).setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
            }
        }

        if (mContentScroll != null) {
            mContentScroll.scrollTo(0, 0);
        }
    }

    private View buildOverviewPage() {
        LinearLayout page = createPageContainer();

        // Hero status & master toggle card
        LinearLayout heroCard = createCard();
        int pad = dp(18);

        LinearLayout heroTop = new LinearLayout(this);
        heroTop.setOrientation(LinearLayout.HORIZONTAL);
        heroTop.setGravity(Gravity.CENTER_VERTICAL);
        heroTop.setPadding(pad, pad, pad, dp(14));
        applyRowRipple(heroTop);

        LinearLayout heroInfo = new LinearLayout(this);
        heroInfo.setOrientation(LinearLayout.VERTICAL);

        TextView heroTitle = new TextView(this);
        heroTitle.setText("DeX+ Engine");
        heroTitle.setTextColor(mTextPrimary);
        heroTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        heroTitle.setTypeface(mTypefaceBold);
        heroInfo.addView(heroTitle);

        mHeroDisplaySummaryTv = new TextView(this);
        mHeroDisplaySummaryTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        LinearLayout.LayoutParams hsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hsLp.topMargin = dp(3);
        heroInfo.addView(mHeroDisplaySummaryTv, hsLp);

        heroTop.addView(heroInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch masterSw = new Switch(this);
        masterSw.setChecked(mPrefs.getBoolean(ModConfig.KEY_MODULE_ENABLED, true));
        masterSw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (mSuppressPrefCallbacks) return;
                mPrefs.edit().putBoolean(ModConfig.KEY_MODULE_ENABLED, isChecked).commit();
                ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
            }
        });
        mPrefSyncUpdaters.add(new Runnable() {
            @Override
            public void run() {
                boolean want = mPrefs.getBoolean(ModConfig.KEY_MODULE_ENABLED, true);
                if (masterSw.isChecked() != want) masterSw.setChecked(want);
            }
        });
        heroTop.addView(masterSw);
        heroTop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                masterSw.setChecked(!masterSw.isChecked());
            }
        });
        heroCard.addView(heroTop);

        addDivider(heroCard);

        // Quick-jump scope summary tiles inside Hero Card
        LinearLayout scopeRow = new LinearLayout(this);
        scopeRow.setOrientation(mIsCompact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        scopeRow.setPadding(pad, dp(12), pad, dp(14));

        addQuickScopeTile(scopeRow, "Shared", "Window controls", COLOR_SHARED, 1, !mIsCompact);
        addQuickScopeTile(scopeRow, "Internal DeX", "Built-in taskbar & desktop", COLOR_INTERNAL, 2, !mIsCompact);
        addQuickScopeTile(scopeRow, "External DeX", "Monitor taskbar & desktop", COLOR_EXTERNAL, 5, false);

        heroCard.addView(scopeRow);
        page.addView(heroCard);

        addSectionLabel(page, "SYSTEM & INPUT", COLOR_OVERVIEW);
        LinearLayout sysCard = createCard();
        addSwitchRow(sysCard,
                "Keep Desktop Mode Always Active",
                "Keep the desktop taskbar and window features active on the built-in display even when DeX mode is turned off.",
                ModConfig.KEY_FORCE_INTERNAL_DEX, false, true);
        addSwitchRow(sysCard,
                "Hide Physical Keyboard Toolbar",
                "Hides the floating on-screen keyboard toolbar when a hardware keyboard is connected.",
                ModConfig.KEY_HIDE_PHYSICAL_KB_TOOLBAR, true, true);
        addSwitchRow(sysCard,
                "Advanced Power Menu",
                "Adds Soft Reboot, Recovery, Download Mode, Bootloader, Safe Mode, and Restart System UI to the power menu.",
                ModConfig.KEY_ADVANCED_POWER_MENU, false, true);

        LinearLayout lockHideRow = addSwitchRow(sysCard,
                "Hide Power Menu Actions on Lockscreen",
                "Hides DeX+ power menu actions while the device is locked.",
                ModConfig.KEY_POWER_MENU_HIDE_LOCKSCREEN, false, true);
        mPowerMenuDependents.add(lockHideRow);

        ActionRowViews powerActionsRow = addActionRow(sysCard,
                "Power Menu Actions",
                buildPowerMenuActionsSummary(),
                "Choose",
                mSurfaceElevated,
                mTextPrimary,
                false,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showPowerMenuActionsDialog();
                    }
                });
        mPowerActionsSummaryTv = powerActionsRow.summaryTv;
        mPowerMenuDependents.add(powerActionsRow.row);
        page.addView(sysCard);

        addSectionLabel(page, "HOOK & DISPLAY DIAGNOSTICS", COLOR_OVERVIEW);
        LinearLayout diagCard = createCard();
        diagCard.setPadding(pad, dp(14), pad, dp(14));

        mDiagHookStatusTv = new TextView(this);
        mDiagHookStatusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        mDiagHookStatusTv.setTypeface(mTypefaceBold);
        diagCard.addView(mDiagHookStatusTv);

        mDiagDexStatusTv = new TextView(this);
        mDiagDexStatusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        mDiagDexStatusTv.setTextColor(mTextSecondary);
        LinearLayout.LayoutParams dexLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dexLp.topMargin = dp(3);
        diagCard.addView(mDiagDexStatusTv, dexLp);

        View diagDiv = new View(this);
        diagDiv.setBackgroundColor(mDividerColor);
        LinearLayout.LayoutParams dDivLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        dDivLp.topMargin = dp(10);
        dDivLp.bottomMargin = dp(10);
        diagCard.addView(diagDiv, dDivLp);

        mDiagDisplayList = new LinearLayout(this);
        mDiagDisplayList.setOrientation(LinearLayout.VERTICAL);
        diagCard.addView(mDiagDisplayList);
        page.addView(diagCard);

        addSectionLabel(page, "QUICK ACTIONS", COLOR_OVERVIEW);
        LinearLayout actionsCard = createCard();
        actionsCard.setPadding(pad, pad, pad, pad);

        TextView actionsDesc = new TextView(this);
        actionsDesc.setText("Most changes apply immediately. Use Restart Desktop or Restart System UI when a layout or title bar needs a clean reload, or back up your settings to JSON.");
        actionsDesc.setTextColor(mTextSecondary);
        actionsDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.3f);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descLp.bottomMargin = dp(14);
        actionsCard.addView(actionsDesc, descLp);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(mIsCompact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);

        Button restartHomeBtn = createStyledButton("Restart Desktop", mSurfaceElevated, mTextPrimary);
        restartHomeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                flushPendingSeekSaves();
                ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
                requestHostRestart("launcher", "com.sec.android.app.launcher");
                Toast.makeText(SettingsActivity.this, "Restarting One UI Home...", Toast.LENGTH_SHORT).show();
            }
        });
        addActionGridButton(row1, restartHomeBtn);
        addActionGridSpacer(row1);

        Button restartSysUiBtn = createStyledButton("Restart System UI", mSurfaceElevated, mTextPrimary);
        restartSysUiBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                flushPendingSeekSaves();
                ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
                requestHostRestart("systemui", "com.android.systemui");
                Toast.makeText(SettingsActivity.this, "Restarting System UI...", Toast.LENGTH_SHORT).show();
            }
        });
        addActionGridButton(row1, restartSysUiBtn);
        addActionGridSpacer(row1);

        Button resetBtn = createStyledButton("Restore Defaults",
                mIsDark ? Color.rgb(68, 34, 44) : Color.rgb(254, 226, 226),
                mIsDark ? Color.rgb(252, 165, 165) : Color.rgb(185, 28, 28));
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(SettingsActivity.this)
                        .setTitle("Restore Default Settings")
                        .setMessage("Reset all DeX+ preferences (Shared, Internal, and External) to their default values?")
                        .setPositiveButton("Restore", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                mPendingSeekSaves.clear();
                                ModConfig.resetToDefaults(SettingsActivity.this, mPrefs);
                                Toast.makeText(SettingsActivity.this,
                                        "Default settings restored", Toast.LENGTH_SHORT).show();
                                rebuildUi();
                            }
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
            }
        });
        addActionGridButton(row1, resetBtn);
        actionsCard.addView(row1);

        // Second row: Backup & Restore (JSON)
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(mIsCompact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams row2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row2Lp.topMargin = dp(10);

        Button exportBtn = createStyledButton("Export Settings (JSON)", mSurfaceElevated, mTextPrimary);
        exportBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchExportSettings();
            }
        });
        addActionGridButton(row2, exportBtn);
        addActionGridSpacer(row2);

        Button importBtn = createStyledButton("Import Settings (JSON)", mSurfaceElevated, mTextPrimary);
        importBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchImportSettings();
            }
        });
        addActionGridButton(row2, importBtn);
        actionsCard.addView(row2, row2Lp);

        page.addView(actionsCard);
        return page;
    }

    private void addActionGridButton(LinearLayout row, Button btn) {
        row.addView(btn, mIsCompact
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    private void addActionGridSpacer(LinearLayout row) {
        row.addView(new View(this), new LinearLayout.LayoutParams(
                mIsCompact ? dp(1) : dp(10),
                mIsCompact ? dp(8) : dp(1)));
    }

    private void refreshHeroAndDiagnostics() {
        int extCount = countExternalDisplays();
        if (mHeroDisplaySummaryTv != null) {
            String displaySummary = extCount > 0
                    ? ("Built-in Display + " + extCount + " External Display" + (extCount > 1 ? "s" : "") + " detected")
                    : "Built-in Display active · No external monitor connected";
            mHeroDisplaySummaryTv.setText(displaySummary);
            mHeroDisplaySummaryTv.setTextColor(extCount > 0 ? COLOR_EXTERNAL : mTextSecondary);
        }

        if (mDiagHookStatusTv != null) {
            boolean active = isModuleActive();
            mDiagHookStatusTv.setText(active
                    ? "LSPosed Hook Status: Active"
                    : "LSPosed Hook Status: Inactive — enable DeX+ in LSPosed and reboot");
            mDiagHookStatusTv.setTextColor(active ? COLOR_INTERNAL : COLOR_EXTERNAL);
        }

        if (mDiagDexStatusTv != null) {
            boolean moduleOn = mPrefs.getBoolean(ModConfig.KEY_MODULE_ENABLED, true);
            boolean forceDex = mPrefs.getBoolean(ModConfig.KEY_FORCE_INTERNAL_DEX, false);
            boolean sysDexOn = false;
            try {
                sysDexOn = Settings.Global.getInt(getContentResolver(), ModConfig.EFFECTS_KEY, 0) == 1;
            } catch (Throwable ignored) {}
            String dexState;
            if (!moduleOn) {
                dexState = "Module Paused";
            } else if (sysDexOn) {
                dexState = "Active (One UI DeX)";
            } else if (forceDex) {
                dexState = "Active (Always-Active override)";
            } else {
                dexState = "Standby (turn on DeX or enable Always Active)";
            }
            mDiagDexStatusTv.setText("Internal DeX: " + dexState + " · Connected external displays: " + extCount);
        }

        if (mDiagDisplayList != null) {
            mDiagDisplayList.removeAllViews();
            int intScale = clampInt(
                    mPrefs.getInt(ModConfig.KEY_INTERNAL_DEX_DPI_SCALE, ModConfig.DPI_SCALE_DEFAULT),
                    ModConfig.INTERNAL_DPI_SCALE_MIN,
                    ModConfig.INTERNAL_DPI_SCALE_MAX);
            int extScale = clampInt(
                    mPrefs.getInt(ModConfig.KEY_EXTERNAL_DEX_DPI_SCALE, ModConfig.DPI_SCALE_DEFAULT),
                    ModConfig.EXTERNAL_DPI_SCALE_MIN,
                    ModConfig.EXTERNAL_DPI_SCALE_MAX);
            int sysBaseDpi = readSystemBaseDensityDpi();

            Display[] displays = null;
            try {
                if (mDisplayManager != null) {
                    displays = mDisplayManager.getDisplays();
                }
            } catch (Throwable ignored) {}

            int shown = 0;
            if (displays != null) {
                for (Display d : displays) {
                    if (d == null || !d.isValid()) continue;
                    int id = d.getDisplayId();
                    boolean isBuiltIn = (id == Display.DEFAULT_DISPLAY);
                    DisplayMetrics dm = new DisplayMetrics();
                    try {
                        d.getRealMetrics(dm);
                    } catch (Throwable ignored) {}

                    StringBuilder line = new StringBuilder();
                    line.append("Display ").append(id).append(isBuiltIn ? " (Built-in)" : " (External)");
                    String name = null;
                    try {
                        name = d.getName();
                    } catch (Throwable ignored) {}
                    if (!isBuiltIn && name != null && !name.trim().isEmpty()) {
                        line.append(" · ").append(name.trim());
                    }
                    line.append(": ");
                    if (dm.widthPixels > 0 && dm.heightPixels > 0) {
                        line.append(dm.widthPixels).append("×").append(dm.heightPixels);
                    } else {
                        line.append("Unknown size");
                    }
                    if (dm.densityDpi > 0) {
                        line.append(" · ").append(dm.densityDpi).append(" dpi");
                    }
                    if (isBuiltIn && sysBaseDpi > 0) {
                        line.append(" (base ").append(sysBaseDpi).append(")");
                    }
                    int scale = isBuiltIn ? intScale : extScale;
                    line.append(String.format(Locale.US, " · %.2fx", scale / 100.0f));

                    TextView rowTv = new TextView(this);
                    rowTv.setText(line.toString());
                    rowTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
                    rowTv.setTextColor(isBuiltIn ? mTextPrimary : COLOR_EXTERNAL);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    if (shown > 0) lp.topMargin = dp(4);
                    mDiagDisplayList.addView(rowTv, lp);
                    shown++;
                }
            }
            if (shown == 0) {
                TextView emptyTv = new TextView(this);
                emptyTv.setText("Unable to enumerate displays.");
                emptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
                emptyTv.setTextColor(mTextSecondary);
                mDiagDisplayList.addView(emptyTv);
            }
        }
    }

    private Set<String> getEnabledPowerMenuActionSet() {
        String raw = mPrefs.getString(ModConfig.KEY_POWER_MENU_ACTIONS, ModConfig.DEFAULT_POWER_MENU_ACTIONS);
        Set<String> enabled = new HashSet<>();
        if (raw == null) raw = ModConfig.DEFAULT_POWER_MENU_ACTIONS;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || POWER_ACTIONS_NONE_SENTINEL.equalsIgnoreCase(trimmed)) {
            return enabled;
        }
        String[] parts = trimmed.split(",");
        for (String p : parts) {
            String id = p.trim();
            if (!id.isEmpty()) enabled.add(id);
        }
        return enabled;
    }

    private String buildPowerMenuActionsSummary() {
        Set<String> enabled = getEnabledPowerMenuActionSet();
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < POWER_ACTION_IDS.length; i++) {
            if (enabled.contains(POWER_ACTION_IDS[i])) {
                labels.add(POWER_ACTION_LABELS[i]);
            }
        }
        if (labels.isEmpty()) {
            return "No power menu actions selected";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(labels.size()).append(" of ").append(POWER_ACTION_IDS.length).append(" enabled: ");
        for (int i = 0; i < labels.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(labels.get(i));
        }
        return sb.toString();
    }

    private void refreshPowerMenuSummary() {
        if (mPowerActionsSummaryTv != null) {
            mPowerActionsSummaryTv.setText(buildPowerMenuActionsSummary());
        }
    }

    private void showPowerMenuActionsDialog() {
        Set<String> enabled = getEnabledPowerMenuActionSet();
        final boolean[] checked = new boolean[POWER_ACTION_IDS.length];
        for (int i = 0; i < POWER_ACTION_IDS.length; i++) {
            checked[i] = enabled.contains(POWER_ACTION_IDS[i]);
        }

        new AlertDialog.Builder(this)
                .setTitle("Power Menu Actions")
                .setMultiChoiceItems(POWER_ACTION_LABELS, checked, new DialogInterface.OnMultiChoiceClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which, boolean isChecked) {
                        checked[which] = isChecked;
                    }
                })
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < POWER_ACTION_IDS.length; i++) {
                            if (checked[i]) {
                                if (sb.length() > 0) sb.append(',');
                                sb.append(POWER_ACTION_IDS[i]);
                            }
                        }
                        String stored = sb.length() > 0 ? sb.toString() : POWER_ACTIONS_NONE_SENTINEL;
                        mPrefs.edit().putString(ModConfig.KEY_POWER_MENU_ACTIONS, stored).commit();
                        ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
                        refreshPowerMenuSummary();
                    }
                })
                .setNeutralButton("Select All", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        mPrefs.edit().putString(ModConfig.KEY_POWER_MENU_ACTIONS,
                                ModConfig.DEFAULT_POWER_MENU_ACTIONS).commit();
                        ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
                        refreshPowerMenuSummary();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void launchExportSettings() {
        flushPendingSeekSaves();
        try {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, "dexplus-settings.json");
            startActivityForResult(intent, REQ_EXPORT_JSON);
        } catch (Throwable t) {
            showFallbackExportDialog();
        }
    }

    private void showFallbackExportDialog() {
        final String json = ModConfig.exportToJson(mPrefs);
        final EditText box = new EditText(this);
        box.setText(json);
        box.setKeyListener(null);
        box.setTextIsSelectable(true);
        box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(18), dp(8), dp(18), dp(4));
        wrap.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("Export Settings (JSON)")
                .setView(wrap)
                .setPositiveButton("Copy JSON", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("DeX+ Settings", json));
                            Toast.makeText(SettingsActivity.this, "Settings JSON copied", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void handleExportJsonToUri(Uri uri) {
        String json = ModConfig.exportToJson(mPrefs);
        OutputStream out = null;
        try {
            out = getContentResolver().openOutputStream(uri, "wt");
            if (out == null) {
                out = getContentResolver().openOutputStream(uri);
            }
            if (out == null) throw new IllegalStateException("Cannot open output stream");
            out.write(json.getBytes(StandardCharsets.UTF_8));
            out.flush();
            Toast.makeText(this, "Settings exported", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Export failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
        } finally {
            if (out != null) {
                try { out.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private void launchImportSettings() {
        flushPendingSeekSaves();
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"application/json", "text/plain", "application/octet-stream"});
            startActivityForResult(intent, REQ_IMPORT_JSON);
        } catch (Throwable t) {
            showFallbackImportDialog();
        }
    }

    private void showFallbackImportDialog() {
        final EditText input = new EditText(this);
        input.setHint("Paste DeX+ JSON backup here");
        input.setMinLines(4);
        input.setMaxLines(10);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(18), dp(8), dp(18), dp(4));
        wrap.addView(input);

        new AlertDialog.Builder(this)
                .setTitle("Import Settings (JSON)")
                .setView(wrap)
                .setPositiveButton("Import", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        applyImportedJson(input.getText().toString());
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void handleImportJsonFromUri(Uri uri) {
        InputStream in = null;
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) throw new IllegalStateException("Cannot open input stream");
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(buf)) != -1) {
                total += read;
                if (total > MAX_IMPORT_JSON_BYTES) {
                    Toast.makeText(this, "Import file is too large (max 256 KB)", Toast.LENGTH_LONG).show();
                    return;
                }
                baos.write(buf, 0, read);
            }
            String text = new String(baos.toByteArray(), StandardCharsets.UTF_8);
            applyImportedJson(text);
        } catch (Throwable t) {
            Toast.makeText(this, "Import failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private void applyImportedJson(String rawJson) {
        mPendingSeekSaves.clear();
        int count = ModConfig.importFromJson(this, mPrefs, rawJson);
        if (count < 0) {
            Toast.makeText(this, "Invalid DeX+ settings JSON file", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "Imported " + count + " setting" + (count == 1 ? "" : "s"), Toast.LENGTH_SHORT).show();
        rebuildUi();
    }

    private void addQuickScopeTile(
            LinearLayout parent,
            String title,
            String subtitle,
            int color,
            final int targetTab,
            boolean addEndMargin) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(Color.argb(mIsDark ? 30 : 20, Color.red(color), Color.green(color), Color.blue(color)));
        bg.setStroke(dp(1), Color.argb(mIsDark ? 60 : 40, Color.red(color), Color.green(color), Color.blue(color)));
        applyRippleBackground(tile, bg, Color.argb(44, Color.red(color), Color.green(color), Color.blue(color)), dp(12));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        t.setTypeface(mTypefaceBold);
        tile.addView(t);

        TextView s = new TextView(this);
        s.setText(subtitle);
        s.setTextColor(mTextSecondary);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(2);
        tile.addView(s, sLp);

        tile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectTab(targetTab);
            }
        });

        LinearLayout.LayoutParams lp = mIsCompact
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (mIsCompact) {
            lp.bottomMargin = dp(8);
        } else if (addEndMargin) {
            lp.setMarginEnd(dp(10));
        }
        parent.addView(tile, lp);
    }

    private View buildWindowControlsPage() {
        LinearLayout page = createPageContainer();

        addSectionLabel(page, "STATUS BAR & WINDOW BEHAVIOR", COLOR_SHARED);
        LinearLayout barCard = createCard();
        addSwitchRow(barCard,
                "Hide Top Status Bar",
                "Collapses the top Android status bar on the built-in display in desktop mode so windows can use full vertical space.",
                ModConfig.KEY_HIDE_STATUS_BAR, true, true);
        addSwitchRow(barCard,
                "Drag Window to Top Edge to Maximize",
                "Dragging a window to the top edge maximizes it instead of switching to full-screen tablet mode.",
                ModConfig.KEY_TOP_EDGE_MAXIMIZE, true, true);
        addSwitchRow(barCard,
                "Fullscreen Inside Window",
                "Videos fill the current window without resizing it or leaving DeX. Turn off to let the system handle fullscreen.",
                ModConfig.KEY_FULLSCREEN_INSIDE, true, true);
        addSwitchRow(barCard,
                "Allow All Apps in Resizable Windows",
                "Lets all installed apps run in freeform multi-window mode and be freely resized on any display.",
                ModConfig.KEY_FORCE_RESIZABLE_WINDOWS, true, false);
        page.addView(barCard);

        addSectionLabel(page, "SHARED TITLE BAR BUTTONS", COLOR_SHARED);
        LinearLayout titleBarCard = createCard();
        addSwitchRow(titleBarCard,
                "Window Back Button",
                "Adds a Back button to freeform window title bars across Internal and External DeX for easy mouse navigation.",
                ModConfig.KEY_BACK_BUTTON_ENABLED, true, true);
        addSwitchRow(titleBarCard,
                "Always-on-Top Pin Button",
                "Adds a pin button to window title bars across Internal and External DeX to keep selected windows above others.",
                ModConfig.KEY_PIN_BUTTON_ENABLED, true, true);
        addSwitchRow(titleBarCard,
                "Hide Fullscreen Button on Windowed Apps",
                "Hides the separate fullscreen button on normal and maximized windows to keep title bars compact.",
                ModConfig.KEY_HIDE_FULLSCREEN_BTN, true, true);
        addSwitchRow(titleBarCard,
                "Long-Press Maximize for Fullscreen",
                "Hold Maximize/Restore to toggle immersive fullscreen. Updates hover tooltip to \"Maximize/Fullscreen\".",
                ModConfig.KEY_HOLD_MAXIMIZE_FULLSCREEN, true, true);
        addSwitchRow(titleBarCard,
                "Hide App Icon Dropdown Arrow",
                "Hides the small arrow next to the app icon while keeping the app menu clickable.",
                ModConfig.KEY_HIDE_APP_CHEVRON, true, true);
        addSeekBarRow(titleBarCard,
                "Window Corner Radius",
                "Rounds floating window corners and outlines across displays. 0 is square. Maximized windows always use square corners.",
                ModConfig.KEY_WINDOW_CORNER_RADIUS, 0, 48, systemCornerDp(), " dp", false, true, COLOR_SHARED);
        page.addView(titleBarCard);

        addSectionLabel(page, "SHARED APP ICON WINDOW MENU", COLOR_SHARED);
        LinearLayout menuCard = createCard();
        addSwitchRow(menuCard,
                "Enable Enhanced Window Menu",
                "Adds extra tools when clicking the app icon in a window's title bar.",
                ModConfig.KEY_HEADER_MENU_CUSTOM_ENABLED, true, true);
        mHeaderMenuDependents.add(addSwitchRow(menuCard,
                "Window Opacity Slider",
                "Adds a live transparency slider (20%–100%) to the app icon menu. Tap the percentage label to reset to 100%.",
                ModConfig.KEY_ADD_TRANSPARENCY_SLIDER, true, true));
        mHeaderMenuDependents.add(addSwitchRow(menuCard,
                "Center & Keep Awake Buttons",
                "Adds quick buttons to center the window on screen and keep the screen awake while visible.",
                ModConfig.KEY_ADD_EXTRA_WINDOW_TOOLS, true, true));
        mHeaderMenuDependents.add(addSwitchRow(menuCard,
                "Show App Info Shortcut",
                "Replaces Remove from workspace with a shortcut that opens the app's system App Info page.",
                ModConfig.KEY_ADD_APP_INFO_BTN, true, true));
        addSeekBarRow(menuCard,
                "Default Window Opacity",
                "Starting opacity level for newly opened windows (Default: 100%).",
                ModConfig.KEY_DEFAULT_WINDOW_OPACITY, 30, 100, 100, "%", false, true, COLOR_SHARED);
        page.addView(menuCard);

        return page;
    }

    private View buildTaskbarPage(final boolean external) {
        LinearLayout page = createPageContainer();
        final int accent = external ? COLOR_EXTERNAL : COLOR_INTERNAL;

        if (external) {
            addInfoBanner(page,
                    "External DeX settings apply strictly to connected monitors and simulated secondary displays, leaving your built-in display untouched.",
                    COLOR_EXTERNAL);
        }

        if (!external) {
            addSectionLabel(page, "BUILT-IN TASKBAR & STATUS AREA", accent);
            LinearLayout tbCard = createCard();
            addSwitchRow(tbCard,
                    "Enable Desktop Taskbar",
                    "Shows the desktop taskbar with running apps, notification badge, quick settings, calendar, and audio controls on the built-in display.",
                    ModConfig.KEY_DEX_TASKBAR_ENABLED, true, true);
            mInternalTaskbarDependents.add(addSwitchRow(tbCard,
                    "Use Standard Notification & Quick Settings Shade",
                    "Clicking notification or quick settings buttons on the built-in taskbar opens the full pull-down system shade instead of compact popups.",
                    ModConfig.KEY_STATUS_PANEL_MODE, false, false, true));
            page.addView(tbCard);
        }

        addSectionLabel(page,
                external ? "EXTERNAL TASKBAR LAYOUT & ITEMS" : "TASKBAR LAYOUT & ITEMS",
                accent);
        LinearLayout layoutCard = createCard();
        addSwitchRow(layoutCard,
                "Enable Custom Taskbar Layout",
                "Customize taskbar zones, item order, Show Desktop strip, and navigation buttons. Turn off to restore Samsung's stock navigation bar and taskbar placement while keeping your saved arrangement.",
                external ? ModConfig.KEY_EXTERNAL_TASKBAR_CUSTOM_LAYOUT_ENABLED : ModConfig.KEY_TASKBAR_CUSTOM_LAYOUT_ENABLED,
                false, true);
        LinearLayout alignRow = addChoiceRow(layoutCard,
                "Main Bar Alignment",
                "Aligns the main taskbar group (Pinned & Running Apps and any items placed in Main Bar) to the center or left edge.",
                external ? ModConfig.KEY_EXTERNAL_TASKBAR_ALIGNMENT : ModConfig.KEY_TASKBAR_ALIGNMENT,
                new String[]{
                        "Center",
                        "Left Edge (Default)"
                },
                ModConfig.DEFAULT_TASKBAR_ALIGNMENT, accent, true);
        LinearLayout homeStyleRow = addChoiceRow(layoutCard,
                "Home / Show Desktop Style",
                "Show a standard Home icon, or remove the icon and keep a clickable Show Desktop strip (great in Far Right like Windows).",
                external ? ModConfig.KEY_EXTERNAL_TASKBAR_HOME_STYLE : ModConfig.KEY_TASKBAR_HOME_STYLE,
                new String[]{
                        "Standard Icon",
                        "Iconless Strip (Show Desktop)"
                },
                ModConfig.DEFAULT_TASKBAR_HOME_STYLE, accent, true);
        SeekBarRowHandle sliverHandle = addSeekBarRow(layoutCard,
                "Home Strip Thickness",
                "Clickable width of the iconless Show Desktop strip (Default: 15 dp).",
                external ? ModConfig.KEY_EXTERNAL_TASKBAR_HOME_SLIVER_DP : ModConfig.KEY_TASKBAR_HOME_SLIVER_DP,
                6, 36, ModConfig.DEFAULT_TASKBAR_HOME_SLIVER_DP, " dp", true, true, accent);
        LinearLayout editorSection = addTaskbarItemsEditorSection(layoutCard, external, accent);
        if (!external) {
            mInternalTaskbarDependents.add(layoutCard);
            mInternalCustomLayoutDependents.add(alignRow);
            mInternalCustomLayoutDependents.add(homeStyleRow);
            mInternalCustomLayoutDependents.add(editorSection);
            mInternalHomeSliverDependents.add(sliverHandle.container);
        } else {
            mExternalCustomLayoutDependents.add(alignRow);
            mExternalCustomLayoutDependents.add(homeStyleRow);
            mExternalCustomLayoutDependents.add(editorSection);
            mExternalHomeSliverDependents.add(sliverHandle.container);
        }
        page.addView(layoutCard);

        addSectionLabel(page,
                external ? "EXTERNAL CUSTOM APP DRAWER (START MENU)" : "CUSTOM APP DRAWER (START MENU)",
                accent);
        LinearLayout drawerCard = createCard();
        addSwitchRow(drawerCard,
                "Enable Custom App Drawer",
                "Replaces Samsung's app drawer with a desktop-style Start Menu featuring search, Pinned apps, Recent sort, and right-click actions (works with the App Drawer button and Super/Windows key).",
                external ? ModConfig.KEY_EXTERNAL_CUSTOM_APP_DRAWER : ModConfig.KEY_CUSTOM_APP_DRAWER,
                false, true);
        LinearLayout styleRow = addChoiceRow(drawerCard,
                "App Drawer Style",
                "Start Menu popup anchored above the taskbar button, or a wide desktop full panel (shared across displays).",
                ModConfig.KEY_APP_DRAWER_STYLE,
                new String[]{
                        "Start Menu Popup (Windows Style)",
                        "Desktop Full Panel"
                },
                0, accent, true);
        SeekBarRowHandle colsHandle = addSeekBarRow(drawerCard,
                "App Drawer Columns",
                "Grid column count for the Start Menu popup; Full Panel adds 2 extra columns automatically (Default: 5).",
                ModConfig.KEY_APP_DRAWER_COLUMNS,
                4, 8, 5, " cols", true, true, accent);
        SeekBarRowHandle drawerScaleHandle = addSeekBarRow(drawerCard,
                "App Drawer Icon Size",
                "Scales app icons and labels inside the custom App Drawer (Default: 100%).",
                ModConfig.KEY_APP_DRAWER_ICON_SCALE,
                70, 130, 100, "%", false, true, accent);
        if (!external) {
            mInternalTaskbarDependents.add(drawerCard);
            mInternalCustomDrawerDependents.add(styleRow);
            mInternalCustomDrawerDependents.add(colsHandle.container);
            mInternalCustomDrawerDependents.add(drawerScaleHandle.container);
        } else {
            mExternalCustomDrawerDependents.add(styleRow);
            mExternalCustomDrawerDependents.add(colsHandle.container);
            mExternalCustomDrawerDependents.add(drawerScaleHandle.container);
        }
        page.addView(drawerCard);

        addSectionLabel(page,
                external ? "EXTERNAL TASKBAR SIZING" : "BUILT-IN TASKBAR SIZING",
                accent);
        LinearLayout scaleCard = createCard();
        addSeekBarRow(scaleCard,
                external ? "External Taskbar Icon & Text Scale" : "Taskbar Icon & Text Scale",
                external
                        ? "Independent icon and indicator scale for external monitors (Default: 100%)."
                        : "Adjusts app icons and status indicators on the built-in display taskbar (Default: 100%).",
                external ? ModConfig.KEY_EXTERNAL_TASKBAR_ICON_SCALE : ModConfig.KEY_TASKBAR_ICON_SCALE,
                70, 140, 100, "%", true, true, accent);
        addSeekBarRow(scaleCard,
                external ? "External Taskbar Height" : "Taskbar Height",
                external
                        ? "Independent taskbar height multiplier for external monitors (Default: 100%)."
                        : "Adjusts the overall height of the built-in display taskbar (Default: 100%).",
                external ? ModConfig.KEY_EXTERNAL_TASKBAR_HEIGHT_SCALE : ModConfig.KEY_TASKBAR_HEIGHT_SCALE,
                75, 135, 100, "%", false, true, accent);
        if (!external) {
            mInternalTaskbarDependents.add(scaleCard);
        }
        page.addView(scaleCard);

        return page;
    }

    private LinearLayout addTaskbarItemsEditorSection(LinearLayout card, final boolean external, final int accentColor) {
        final String specKey = external
                ? ModConfig.KEY_EXTERNAL_TASKBAR_LAYOUT_SPEC : ModConfig.KEY_TASKBAR_LAYOUT_SPEC;
        final String legacyFinderKey = external
                ? ModConfig.KEY_EXTERNAL_SHOW_FINDER_BTN : ModConfig.KEY_SHOW_DEX_FINDER_BTN;
        final String alignKey = external
                ? ModConfig.KEY_EXTERNAL_TASKBAR_ALIGNMENT : ModConfig.KEY_TASKBAR_ALIGNMENT;
        final String homeStyleKey = external
                ? ModConfig.KEY_EXTERNAL_TASKBAR_HOME_STYLE : ModConfig.KEY_TASKBAR_HOME_STYLE;
        final String homeSliverKey = external
                ? ModConfig.KEY_EXTERNAL_TASKBAR_HOME_SLIVER_DP : ModConfig.KEY_TASKBAR_HOME_SLIVER_DP;

        final LinearLayout sectionContainer = new LinearLayout(this);
        sectionContainer.setOrientation(LinearLayout.VERTICAL);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(mIsCompact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        headerRow.setGravity(mIsCompact ? Gravity.START : Gravity.CENTER_VERTICAL);
        headerRow.setPadding(dp(18), dp(14), dp(18), dp(10));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(this);
        titleTv.setText("Taskbar Items, Placement & Order");
        titleTv.setTextColor(mTextPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        titleTv.setTypeface(mTypefaceMedium);
        textCol.addView(titleTv);

        TextView sumTv = new TextView(this);
        sumTv.setText("Drag items across zones or up/down to reorder live. Toggle switches to show or hide buttons.");
        sumTv.setTextColor(mTextSecondary);
        sumTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(2);
        textCol.addView(sumTv, sumLp);

        headerRow.addView(textCol, mIsCompact
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final LinearLayout previewContainer = new LinearLayout(this);
        previewContainer.setOrientation(LinearLayout.HORIZONTAL);
        previewContainer.setGravity(Gravity.CENTER_VERTICAL);

        final LinearLayout itemsList = new LinearLayout(this);
        itemsList.setOrientation(LinearLayout.VERTICAL);
        itemsList.setPadding(dp(16), dp(2), dp(16), dp(16));

        final Runnable[] refreshHolder = new Runnable[1];
        refreshHolder[0] = new Runnable() {
            @Override
            public void run() {
                populateTaskbarItemsEditor(previewContainer, itemsList, external, accentColor, refreshHolder[0]);
            }
        };

        Button resetBtn = createStyledButton("Reset Layout", mSurfaceElevated, mTextPrimary);
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!v.isEnabled()) return;
                mPrefs.edit()
                        .putString(specKey, ModConfig.DEFAULT_TASKBAR_LAYOUT_SPEC)
                        .putInt(alignKey, ModConfig.DEFAULT_TASKBAR_ALIGNMENT)
                        .putInt(homeStyleKey, ModConfig.DEFAULT_TASKBAR_HOME_STYLE)
                        .putInt(homeSliverKey, ModConfig.DEFAULT_TASKBAR_HOME_SLIVER_DP)
                        .putBoolean(legacyFinderKey, true)
                        .commit();
                ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
                syncControlsFromPrefs();
                refreshDependentControls();
            }
        });
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (mIsCompact) {
            rLp.topMargin = dp(8);
        } else {
            rLp.setMarginStart(dp(12));
        }
        headerRow.addView(resetBtn, rLp);
        sectionContainer.addView(headerRow);

        // Live miniature taskbar preview strip
        LinearLayout previewWrap = new LinearLayout(this);
        previewWrap.setOrientation(LinearLayout.VERTICAL);
        previewWrap.setPadding(dp(16), dp(2), dp(16), dp(12));

        GradientDrawable pvBg = new GradientDrawable();
        pvBg.setColor(mIsDark ? Color.rgb(13, 18, 30) : Color.rgb(226, 232, 240));
        pvBg.setCornerRadius(dp(12));
        pvBg.setStroke(dp(1), mCardStrokeColor);
        previewContainer.setBackground(pvBg);
        previewContainer.setPadding(dp(8), dp(8), dp(8), dp(8));
        previewContainer.setMinimumHeight(dp(40));
        previewWrap.addView(previewContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sectionContainer.addView(previewWrap);

        sectionContainer.addView(itemsList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        card.addView(sectionContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        refreshHolder[0].run();
        mPrefSyncUpdaters.add(refreshHolder[0]);
        return sectionContainer;
    }

    private void populateTaskbarItemsEditor(
            LinearLayout previewBar,
            LinearLayout listContainer,
            final boolean external,
            final int accentColor,
            final Runnable refreshSelf) {
        final String specKey = external
                ? ModConfig.KEY_EXTERNAL_TASKBAR_LAYOUT_SPEC : ModConfig.KEY_TASKBAR_LAYOUT_SPEC;
        final String legacyFinderKey = external
                ? ModConfig.KEY_EXTERNAL_SHOW_FINDER_BTN : ModConfig.KEY_SHOW_DEX_FINDER_BTN;
        final String alignKey = external
                ? ModConfig.KEY_EXTERNAL_TASKBAR_ALIGNMENT : ModConfig.KEY_TASKBAR_ALIGNMENT;
        final String homeStyleKey = external
                ? ModConfig.KEY_EXTERNAL_TASKBAR_HOME_STYLE : ModConfig.KEY_TASKBAR_HOME_STYLE;
        final String homeSliverKey = external
                ? ModConfig.KEY_EXTERNAL_TASKBAR_HOME_SLIVER_DP : ModConfig.KEY_TASKBAR_HOME_SLIVER_DP;
        final String customEnabledKey = external
                ? ModConfig.KEY_EXTERNAL_TASKBAR_CUSTOM_LAYOUT_ENABLED : ModConfig.KEY_TASKBAR_CUSTOM_LAYOUT_ENABLED;

        final boolean editorInteractive = mPrefs.getBoolean(customEnabledKey, false)
                && (external || mPrefs.getBoolean(ModConfig.KEY_DEX_TASKBAR_ENABLED, true));

        final List<ModConfig.TaskbarItemSpec> items = ModConfig.parseTaskbarLayout(
                mPrefs.getString(specKey, null),
                mPrefs.getBoolean(legacyFinderKey, true));
        final int align = mPrefs.getInt(alignKey, ModConfig.DEFAULT_TASKBAR_ALIGNMENT);
        final int homeStyle = mPrefs.getInt(homeStyleKey, ModConfig.DEFAULT_TASKBAR_HOME_STYLE);
        final int homeSliverDp = mPrefs.getInt(homeSliverKey, ModConfig.DEFAULT_TASKBAR_HOME_SLIVER_DP);

        // ---- 1. Rebuild miniature taskbar preview ----
        previewBar.removeAllViews();
        LinearLayout leftGrp = new LinearLayout(this);
        leftGrp.setOrientation(LinearLayout.HORIZONTAL);
        leftGrp.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout mainGrp = new LinearLayout(this);
        mainGrp.setOrientation(LinearLayout.HORIZONTAL);
        mainGrp.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout rightGrp = new LinearLayout(this);
        rightGrp.setOrientation(LinearLayout.HORIZONTAL);
        rightGrp.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout farRightGrp = new LinearLayout(this);
        farRightGrp.setOrientation(LinearLayout.HORIZONTAL);
        farRightGrp.setGravity(Gravity.CENTER_VERTICAL);

        for (int i = 0; i < items.size(); i++) {
            ModConfig.TaskbarItemSpec it = items.get(i);
            if (!it.visible) continue;
            View chip = createPreviewChip(it.id, homeStyle == 1, accentColor);
            if (ModConfig.TB_ZONE_LEFT.equals(it.zone)) {
                leftGrp.addView(chip);
            } else if (ModConfig.TB_ZONE_RIGHT.equals(it.zone)) {
                rightGrp.addView(chip);
            } else if (ModConfig.TB_ZONE_FAR_RIGHT.equals(it.zone)) {
                farRightGrp.addView(chip);
            } else {
                mainGrp.addView(chip);
            }
        }

        if (leftGrp.getChildCount() > 0) {
            previewBar.addView(leftGrp);
        }
        if (align == 0) {
            previewBar.addView(new View(this), new LinearLayout.LayoutParams(0, dp(1), 1f));
        } else {
            LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mLp.setMarginStart(leftGrp.getChildCount() > 0 ? dp(6) : 0);
            mainGrp.setLayoutParams(mLp);
        }
        previewBar.addView(mainGrp);
        previewBar.addView(new View(this), new LinearLayout.LayoutParams(0, dp(1), 1f));
        if (rightGrp.getChildCount() > 0) {
            previewBar.addView(rightGrp);
        }
        previewBar.addView(createPreviewStatusChip());
        if (farRightGrp.getChildCount() > 0) {
            previewBar.addView(farRightGrp);
        }

        // ---- 2. Rebuild 4 interactive drag-and-drop Zone Containers ----
        listContainer.removeAllViews();
        final String[] zoneKeys = new String[]{
                ModConfig.TB_ZONE_LEFT,
                ModConfig.TB_ZONE_MAIN,
                ModConfig.TB_ZONE_RIGHT,
                ModConfig.TB_ZONE_FAR_RIGHT
        };
        final String[] zoneTitles = new String[]{
                "LEFT EDGE",
                "MAIN BAR",
                "RIGHT (BEFORE STATUS)",
                "FAR RIGHT (AFTER STATUS)"
        };

        final int zoneBgNormal = mIsDark ? Color.rgb(15, 22, 36) : Color.rgb(241, 245, 249);
        final int zoneBgHighlight = Color.argb(mIsDark ? 42 : 24,
                Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor));
        final int itemBgNormal = mCardColor;

        for (int z = 0; z < zoneKeys.length; z++) {
            final String zoneKey = zoneKeys[z];
            final List<ModConfig.TaskbarItemSpec> zoneItems = new ArrayList<>();
            for (int i = 0; i < items.size(); i++) {
                if (zoneKey.equals(items.get(i).zone)) {
                    zoneItems.add(items.get(i));
                }
            }

            final LinearLayout zoneBox = new LinearLayout(this);
            zoneBox.setOrientation(LinearLayout.VERTICAL);
            zoneBox.setPadding(dp(10), dp(10), dp(10), dp(10));
            final GradientDrawable zoneBg = new GradientDrawable();
            zoneBg.setColor(zoneBgNormal);
            zoneBg.setCornerRadius(dp(12));
            zoneBg.setStroke(dp(1), mCardStrokeColor);
            zoneBox.setBackground(zoneBg);

            // Zone header line
            LinearLayout zHeader = new LinearLayout(this);
            zHeader.setOrientation(LinearLayout.HORIZONTAL);
            zHeader.setGravity(Gravity.CENTER_VERTICAL);
            zHeader.setPadding(dp(4), 0, dp(4), dp(6));

            TextView zTitle = new TextView(this);
            zTitle.setText(zoneTitles[z]);
            zTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            zTitle.setTypeface(mTypefaceBold);
            zTitle.setLetterSpacing(0.08f);
            zTitle.setTextColor(accentColor);
            zHeader.addView(zTitle, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView zCount = new TextView(this);
            zCount.setText(zoneItems.isEmpty() ? "Empty" : (zoneItems.size() + (zoneItems.size() == 1 ? " item" : " items")));
            zCount.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            zCount.setTextColor(mTextSecondary);
            zHeader.addView(zCount);
            zoneBox.addView(zHeader);

            // Zone-level drop target (catches drops into empty zones or below existing items)
            zoneBox.setOnDragListener(new View.OnDragListener() {
                @Override
                public boolean onDrag(View v, DragEvent event) {
                    if (!v.isEnabled()) return false;
                    String draggedId = extractDraggedItemId(event);
                    if (draggedId == null) return false;
                    if (ModConfig.TB_ITEM_APPS.equals(draggedId) && !ModConfig.TB_ZONE_MAIN.equals(zoneKey)) {
                        return false;
                    }
                    switch (event.getAction()) {
                        case DragEvent.ACTION_DRAG_STARTED:
                            return true;
                        case DragEvent.ACTION_DRAG_ENTERED:
                            zoneBg.setColor(zoneBgHighlight);
                            zoneBg.setStroke(dp(2), accentColor);
                            return true;
                        case DragEvent.ACTION_DRAG_LOCATION:
                            maybeAutoScrollDuringDrag(v, event.getY());
                            return true;
                        case DragEvent.ACTION_DRAG_EXITED:
                        case DragEvent.ACTION_DRAG_ENDED:
                            zoneBg.setColor(zoneBgNormal);
                            zoneBg.setStroke(dp(1), mCardStrokeColor);
                            return true;
                        case DragEvent.ACTION_DROP:
                            zoneBg.setColor(zoneBgNormal);
                            zoneBg.setStroke(dp(1), mCardStrokeColor);
                            if (moveTaskbarItem(items, draggedId, zoneKey, null, true)) {
                                saveTaskbarItems(specKey, legacyFinderKey, items);
                                mUiHandler.post(refreshSelf);
                            }
                            return true;
                        default:
                            return false;
                    }
                }
            });

            if (zoneItems.isEmpty()) {
                TextView emptyTv = new TextView(this);
                emptyTv.setText("Drop items here");
                emptyTv.setTextColor(mTextSecondary);
                emptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                emptyTv.setGravity(Gravity.CENTER);
                emptyTv.setPadding(dp(8), dp(12), dp(8), dp(12));
                GradientDrawable emptyBg = new GradientDrawable();
                emptyBg.setColor(Color.TRANSPARENT);
                emptyBg.setCornerRadius(dp(8));
                emptyBg.setStroke(dp(1), mDividerColor, dp(4), dp(4));
                emptyTv.setBackground(emptyBg);
                zoneBox.addView(emptyTv, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                for (int r = 0; r < zoneItems.size(); r++) {
                    final ModConfig.TaskbarItemSpec item = zoneItems.get(r);
                    final boolean isApps = ModConfig.TB_ITEM_APPS.equals(item.id);
                    final boolean isHome = ModConfig.TB_ITEM_HOME.equals(item.id);

                    final LinearLayout slotWrap = new LinearLayout(this);
                    slotWrap.setOrientation(LinearLayout.VERTICAL);

                    final View topIndicator = new View(this);
                    GradientDrawable topIndBg = new GradientDrawable();
                    topIndBg.setColor(accentColor);
                    topIndBg.setCornerRadius(dp(2));
                    topIndicator.setBackground(topIndBg);
                    topIndicator.setVisibility(View.INVISIBLE);
                    LinearLayout.LayoutParams topIndLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
                    topIndLp.bottomMargin = dp(2);
                    slotWrap.addView(topIndicator, topIndLp);

                    final LinearLayout itemCard = new LinearLayout(this);
                    itemCard.setOrientation(LinearLayout.HORIZONTAL);
                    itemCard.setGravity(Gravity.CENTER_VERTICAL);
                    itemCard.setPadding(dp(8), dp(9), dp(12), dp(9));
                    final GradientDrawable itemBg = new GradientDrawable();
                    itemBg.setColor(itemBgNormal);
                    itemBg.setCornerRadius(dp(10));
                    itemBg.setStroke(dp(1), mCardStrokeColor);
                    itemCard.setBackground(itemBg);

                    // Left 6-dot drag grip handle (instant drag on mouse OR touch)
                    FrameLayout gripBox = new FrameLayout(this);
                    gripBox.setContentDescription("Drag to reorder " + ModConfig.taskbarItemLabel(item.id));
                    ImageView gripIv = new ImageView(this);
                    gripIv.setImageDrawable(new DragGripDrawable(mTextSecondary));
                    gripBox.addView(gripIv, new FrameLayout.LayoutParams(dp(14), dp(18), Gravity.CENTER));
                    gripBox.setOnTouchListener(new View.OnTouchListener() {
                        private float downX;
                        private float downY;
                        private boolean started;

                        @Override
                        public boolean onTouch(View v, MotionEvent event) {
                            if (!v.isEnabled()) return false;
                            switch (event.getActionMasked()) {
                                case MotionEvent.ACTION_DOWN:
                                    downX = event.getX();
                                    downY = event.getY();
                                    started = false;
                                    if (v.getParent() != null) {
                                        v.getParent().requestDisallowInterceptTouchEvent(true);
                                    }
                                    return true;
                                case MotionEvent.ACTION_MOVE:
                                    if (!started) {
                                        float dx = event.getX() - downX;
                                        float dy = event.getY() - downY;
                                        if (Math.hypot(dx, dy) >= dp(4)) {
                                            started = true;
                                            beginTaskbarItemDrag(itemCard, item.id);
                                        }
                                    }
                                    return true;
                                case MotionEvent.ACTION_UP:
                                case MotionEvent.ACTION_CANCEL:
                                    if (v.getParent() != null) {
                                        v.getParent().requestDisallowInterceptTouchEvent(false);
                                    }
                                    return true;
                                default:
                                    return false;
                            }
                        }
                    });
                    LinearLayout.LayoutParams gripLp = new LinearLayout.LayoutParams(dp(30), dp(34));
                    gripLp.setMarginEnd(dp(4));
                    itemCard.addView(gripBox, gripLp);

                    // Item title & subtitle (also draggable via mouse drag or touch long-press)
                    LinearLayout infoCol = new LinearLayout(this);
                    infoCol.setOrientation(LinearLayout.VERTICAL);

                    TextView nameTv = new TextView(this);
                    nameTv.setText(ModConfig.taskbarItemLabel(item.id));
                    nameTv.setTextColor(item.visible ? mTextPrimary : mTextSecondary);
                    nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f);
                    nameTv.setTypeface(mTypefaceMedium);
                    infoCol.addView(nameTv);

                    String sub;
                    if (isApps) {
                        sub = "Always shown · Stays in Main Bar";
                    } else if (!item.visible) {
                        sub = "Hidden";
                    } else if (isHome && homeStyle == 1) {
                        sub = "Iconless strip (" + homeSliverDp + " dp)";
                    } else {
                        sub = "Drag to move or reorder";
                    }
                    TextView subTv = new TextView(this);
                    subTv.setText(sub);
                    subTv.setTextColor(mTextSecondary);
                    subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
                    infoCol.addView(subTv);

                    infoCol.setOnLongClickListener(new View.OnLongClickListener() {
                        @Override
                        public boolean onLongClick(View v) {
                            if (!v.isEnabled()) return false;
                            return beginTaskbarItemDrag(itemCard, item.id);
                        }
                    });
                    infoCol.setOnTouchListener(new View.OnTouchListener() {
                        private float downX;
                        private float downY;
                        private boolean started;
                        private boolean mouseDrag;

                        @Override
                        public boolean onTouch(View v, MotionEvent event) {
                            if (!v.isEnabled()) return false;
                            switch (event.getActionMasked()) {
                                case MotionEvent.ACTION_DOWN:
                                    downX = event.getX();
                                    downY = event.getY();
                                    started = false;
                                    mouseDrag = event.isFromSource(InputDevice.SOURCE_MOUSE)
                                            && (event.getButtonState() & MotionEvent.BUTTON_PRIMARY) != 0;
                                    if (mouseDrag && v.getParent() != null) {
                                        v.getParent().requestDisallowInterceptTouchEvent(true);
                                    }
                                    return false;
                                case MotionEvent.ACTION_MOVE:
                                    if (mouseDrag && !started) {
                                        float dx = event.getX() - downX;
                                        float dy = event.getY() - downY;
                                        if (Math.hypot(dx, dy) >= dp(6)) {
                                            started = true;
                                            beginTaskbarItemDrag(itemCard, item.id);
                                            return true;
                                        }
                                    }
                                    return false;
                                case MotionEvent.ACTION_UP:
                                case MotionEvent.ACTION_CANCEL:
                                    if (mouseDrag && v.getParent() != null) {
                                        v.getParent().requestDisallowInterceptTouchEvent(false);
                                    }
                                    mouseDrag = false;
                                    return false;
                                default:
                                    return false;
                            }
                        }
                    });
                    itemCard.addView(infoCol, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    // Right Show / Hide toggle (locked ON for Pinned & Running Apps)
                    Switch visSw = new Switch(this);
                    visSw.setChecked(item.visible);
                    if (isApps) {
                        visSw.setTag(TAG_ALWAYS_DISABLED);
                        visSw.setEnabled(false);
                        visSw.setAlpha(0.45f);
                    } else {
                        visSw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                            @Override
                            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                                if (mSuppressPrefCallbacks) return;
                                item.visible = isChecked;
                                saveTaskbarItems(specKey, legacyFinderKey, items);
                                mUiHandler.post(refreshSelf);
                            }
                        });
                    }
                    LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    swLp.setMarginStart(dp(8));
                    itemCard.addView(visSw, swLp);

                    slotWrap.addView(itemCard, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                    final View bottomIndicator = new View(this);
                    GradientDrawable botIndBg = new GradientDrawable();
                    botIndBg.setColor(accentColor);
                    botIndBg.setCornerRadius(dp(2));
                    bottomIndicator.setBackground(botIndBg);
                    bottomIndicator.setVisibility(View.INVISIBLE);
                    LinearLayout.LayoutParams botIndLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
                    botIndLp.topMargin = dp(2);
                    slotWrap.addView(bottomIndicator, botIndLp);

                    // Item-level drop target for precise before/after reordering
                    slotWrap.setOnDragListener(new View.OnDragListener() {
                        @Override
                        public boolean onDrag(View v, DragEvent event) {
                            if (!v.isEnabled()) return false;
                            String draggedId = extractDraggedItemId(event);
                            if (draggedId == null) return false;
                            if (ModConfig.TB_ITEM_APPS.equals(draggedId) && !ModConfig.TB_ZONE_MAIN.equals(zoneKey)) {
                                return false;
                            }
                            switch (event.getAction()) {
                                case DragEvent.ACTION_DRAG_STARTED:
                                    if (item.id.equals(draggedId)) {
                                        itemCard.setAlpha(0.35f);
                                    }
                                    return true;
                                case DragEvent.ACTION_DRAG_ENTERED:
                                case DragEvent.ACTION_DRAG_LOCATION:
                                    maybeAutoScrollDuringDrag(v, event.getY());
                                    if (!item.id.equals(draggedId)) {
                                        boolean after = event.getY() >= v.getHeight() * 0.5f;
                                        topIndicator.setVisibility(after ? View.INVISIBLE : View.VISIBLE);
                                        bottomIndicator.setVisibility(after ? View.VISIBLE : View.INVISIBLE);
                                    }
                                    return true;
                                case DragEvent.ACTION_DRAG_EXITED:
                                    topIndicator.setVisibility(View.INVISIBLE);
                                    bottomIndicator.setVisibility(View.INVISIBLE);
                                    return true;
                                case DragEvent.ACTION_DRAG_ENDED:
                                    topIndicator.setVisibility(View.INVISIBLE);
                                    bottomIndicator.setVisibility(View.INVISIBLE);
                                    itemCard.setAlpha(1.0f);
                                    return true;
                                case DragEvent.ACTION_DROP:
                                    topIndicator.setVisibility(View.INVISIBLE);
                                    bottomIndicator.setVisibility(View.INVISIBLE);
                                    itemCard.setAlpha(1.0f);
                                    boolean after = event.getY() >= v.getHeight() * 0.5f;
                                    if (moveTaskbarItem(items, draggedId, zoneKey, item.id, after)) {
                                        saveTaskbarItems(specKey, legacyFinderKey, items);
                                        mUiHandler.post(refreshSelf);
                                    }
                                    return true;
                                default:
                                    return false;
                            }
                        }
                    });

                    zoneBox.addView(slotWrap, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                }
            }

            LinearLayout.LayoutParams zLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (z < zoneKeys.length - 1) {
                zLp.bottomMargin = dp(10);
            }
            listContainer.addView(zoneBox, zLp);
        }

        if (!editorInteractive) {
            setViewTreeEnabled(listContainer, false);
        }
    }

    private boolean beginTaskbarItemDrag(View itemCard, String itemId) {
        if (itemCard == null || itemId == null) return false;
        try {
            ClipData clip = ClipData.newPlainText("dexplus_tb_item", itemId);
            View.DragShadowBuilder shadow = new View.DragShadowBuilder(itemCard);
            if (Build.VERSION.SDK_INT >= 24) {
                return itemCard.startDragAndDrop(clip, shadow, itemId, 0);
            }
            @SuppressWarnings("deprecation")
            boolean ok = itemCard.startDrag(clip, shadow, itemId, 0);
            return ok;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String extractDraggedItemId(DragEvent event) {
        if (event == null) return null;
        Object local = event.getLocalState();
        if (local instanceof String) {
            return (String) local;
        }
        return null;
    }

    private void maybeAutoScrollDuringDrag(View targetView, float localY) {
        if (mContentScroll == null || targetView == null) return;
        try {
            int[] scrollLoc = new int[2];
            int[] viewLoc = new int[2];
            mContentScroll.getLocationOnScreen(scrollLoc);
            targetView.getLocationOnScreen(viewLoc);
            float relY = (viewLoc[1] + localY) - scrollLoc[1];
            int scrollH = mContentScroll.getHeight();
            int edge = dp(52);
            if (relY < edge) {
                mContentScroll.smoothScrollBy(0, -dp(14));
            } else if (relY > scrollH - edge) {
                mContentScroll.smoothScrollBy(0, dp(14));
            }
        } catch (Throwable ignored) {}
    }

    private boolean moveTaskbarItem(
            List<ModConfig.TaskbarItemSpec> items,
            String draggedId,
            String targetZone,
            String targetItemId,
            boolean insertAfter) {
        if (items == null || draggedId == null || targetZone == null) return false;
        if (ModConfig.TB_ITEM_APPS.equals(draggedId) && !ModConfig.TB_ZONE_MAIN.equals(targetZone)) {
            return false;
        }
        if (targetItemId != null && targetItemId.equals(draggedId)) {
            return false;
        }

        ModConfig.TaskbarItemSpec dragged = null;
        int oldIndex = -1;
        for (int i = 0; i < items.size(); i++) {
            if (draggedId.equals(items.get(i).id)) {
                dragged = items.get(i);
                oldIndex = i;
                break;
            }
        }
        if (dragged == null) return false;

        items.remove(oldIndex);
        dragged.zone = targetZone;

        int insertIndex = -1;
        if (targetItemId != null) {
            for (int i = 0; i < items.size(); i++) {
                if (targetItemId.equals(items.get(i).id)) {
                    insertIndex = insertAfter ? (i + 1) : i;
                    break;
                }
            }
        }
        if (insertIndex < 0) {
            // Append right after the last existing item in targetZone (or at end of list).
            int lastInZone = -1;
            for (int i = 0; i < items.size(); i++) {
                if (targetZone.equals(items.get(i).zone)) {
                    lastInZone = i;
                }
            }
            insertIndex = (lastInZone >= 0) ? (lastInZone + 1) : items.size();
        }
        insertIndex = Math.max(0, Math.min(insertIndex, items.size()));
        items.add(insertIndex, dragged);
        return true;
    }

    private void saveTaskbarItems(String specKey, String legacyFinderKey, List<ModConfig.TaskbarItemSpec> items) {
        boolean finderVis = true;
        for (int i = 0; i < items.size(); i++) {
            if (ModConfig.TB_ITEM_FINDER.equals(items.get(i).id)) {
                finderVis = items.get(i).visible;
                break;
            }
        }
        mPrefs.edit()
                .putString(specKey, ModConfig.serializeTaskbarLayout(items))
                .putBoolean(legacyFinderKey, finderVis)
                .commit();
        ModConfig.broadcastChanges(this, mPrefs);
    }

    private static final class DragGripDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        DragGripDrawable(int color) {
            paint.setColor(color);
            paint.setStyle(Paint.Style.FILL);
        }

        @Override
        public void draw(Canvas canvas) {
            android.graphics.Rect b = getBounds();
            float w = b.width();
            float h = b.height();
            if (w <= 0f || h <= 0f) return;
            float r = Math.max(1.4f, Math.min(w, h) * 0.11f);
            float cx1 = b.left + w * 0.32f;
            float cx2 = b.left + w * 0.68f;
            float cy1 = b.top + h * 0.22f;
            float cy2 = b.top + h * 0.50f;
            float cy3 = b.top + h * 0.78f;
            canvas.drawCircle(cx1, cy1, r, paint);
            canvas.drawCircle(cx2, cy1, r, paint);
            canvas.drawCircle(cx1, cy2, r, paint);
            canvas.drawCircle(cx2, cy2, r, paint);
            canvas.drawCircle(cx1, cy3, r, paint);
            canvas.drawCircle(cx2, cy3, r, paint);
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

    private View createPreviewChip(String itemId, boolean homeSliver, int accentColor) {
        if (ModConfig.TB_ITEM_HOME.equals(itemId) && homeSliver) {
            View strip = new View(this);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.argb(90, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)));
            bg.setStroke(dp(1), accentColor);
            bg.setCornerRadius(dp(3));
            strip.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(10), dp(22));
            lp.setMarginStart(dp(3));
            lp.setMarginEnd(dp(1));
            strip.setLayoutParams(lp);
            return strip;
        }
        TextView tv = new TextView(this);
        String label;
        if (ModConfig.TB_ITEM_BACK.equals(itemId)) label = "\u25C1";
        else if (ModConfig.TB_ITEM_HOME.equals(itemId)) label = "\u25CB";
        else if (ModConfig.TB_ITEM_RECENTS.equals(itemId)) label = "\u2261";
        else if (ModConfig.TB_ITEM_FINDER.equals(itemId)) label = "\uD83D\uDD0D";
        else if (ModConfig.TB_ITEM_ALL_APPS.equals(itemId)) label = "\u229E";
        else label = "Apps";

        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, ModConfig.TB_ITEM_APPS.equals(itemId) ? 10.5f : 11f);
        tv.setTypeface(mTypefaceBold);
        tv.setTextColor(ModConfig.TB_ITEM_APPS.equals(itemId) ? Color.WHITE : mTextPrimary);
        tv.setPadding(dp(ModConfig.TB_ITEM_APPS.equals(itemId) ? 10 : 6), dp(3),
                dp(ModConfig.TB_ITEM_APPS.equals(itemId) ? 10 : 6), dp(3));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(6));
        bg.setColor(ModConfig.TB_ITEM_APPS.equals(itemId)
                ? accentColor
                : (mIsDark ? Color.argb(38, 255, 255, 255) : Color.argb(24, 15, 23, 42)));
        tv.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(3));
        tv.setLayoutParams(lp);
        return tv;
    }

    private View createPreviewStatusChip() {
        TextView tv = new TextView(this);
        tv.setText("Status \u00B7 12:00");
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        tv.setTextColor(mTextSecondary);
        tv.setPadding(dp(7), dp(3), dp(7), dp(3));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(6));
        bg.setColor(mIsDark ? Color.argb(26, 255, 255, 255) : Color.argb(16, 15, 23, 42));
        tv.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(4));
        lp.setMarginEnd(dp(3));
        tv.setLayoutParams(lp);
        return tv;
    }

    private View buildDpiPage(boolean external) {
        LinearLayout page = createPageContainer();
        int accent = external ? COLOR_EXTERNAL : COLOR_INTERNAL;

        addInfoBanner(page,
                external
                        ? "Multiplies density strictly on connected external monitors and simulated secondary displays at runtime without changing Android's stored system DPI or affecting the built-in display. One UI Home automatically refreshes the external workspace after a DPI change."
                        : "Multiplies the built-in display's original system density at runtime while Internal DeX is active. Android's stored system DPI stays untouched and never compounds across reboots.",
                accent);

        addSectionLabel(page,
                external ? "EXTERNAL DISPLAY DPI" : "INTERNAL DISPLAY DPI",
                accent);
        LinearLayout dpiCard = createCard();
        addSeekBarRow(dpiCard,
                external ? "External DeX DPI Multiplier" : "Internal DeX DPI Multiplier",
                external
                        ? "Runtime multiplier applied on top of the external display's original system DPI. Affects apps, windows, and taskbar independently of the built-in display without modifying system settings (1.00x = unchanged)."
                        : "Runtime multiplier applied on top of the built-in display's original system DPI while Internal DeX is active. Affects apps, windows, and UI without modifying system settings (1.00x = unchanged).",
                external ? ModConfig.KEY_EXTERNAL_DEX_DPI_SCALE : ModConfig.KEY_INTERNAL_DEX_DPI_SCALE,
                external ? ModConfig.EXTERNAL_DPI_SCALE_MIN : ModConfig.INTERNAL_DPI_SCALE_MIN,
                external ? ModConfig.EXTERNAL_DPI_SCALE_MAX : ModConfig.INTERNAL_DPI_SCALE_MAX,
                ModConfig.DPI_SCALE_DEFAULT,
                "x", false, true, accent);
        page.addView(dpiCard);

        return page;
    }

    private View buildDesktopInstancePage(final boolean external) {
        LinearLayout page = createPageContainer();
        final int accent = external ? COLOR_EXTERNAL : COLOR_INTERNAL;
        final String scope = external ? "external" : "internal";
        final String label = external ? "External Desktop" : "Internal Desktop";
        final String otherLabel = external ? "Internal Desktop" : "External Desktop";

        final String keyFreeform = external
                ? ModConfig.KEY_EXTERNAL_DESKTOP_FREEFORM_LAUNCH : ModConfig.KEY_DESKTOP_FREEFORM_LAUNCH;
        final String keyFreePlacement = external
                ? ModConfig.KEY_EXTERNAL_DESKTOP_FREE_PLACEMENT : ModConfig.KEY_DESKTOP_FREE_PLACEMENT;
        final String keyDoubleClick = external
                ? ModConfig.KEY_EXTERNAL_DESKTOP_DOUBLE_CLICK : ModConfig.KEY_DESKTOP_DOUBLE_CLICK;
        final String keyFileBased = external
                ? ModConfig.KEY_EXTERNAL_DESKTOP_FILE_BASED : ModConfig.KEY_DESKTOP_FILE_BASED;
        final String keyFolderPath = external
                ? ModConfig.KEY_EXTERNAL_DESKTOP_FOLDER_PATH : ModConfig.KEY_DESKTOP_FOLDER_PATH;
        final String keyIconScale = external
                ? ModConfig.KEY_EXTERNAL_DESKTOP_ICON_SCALE : ModConfig.KEY_DESKTOP_ICON_SCALE;

        if (external) {
            addInfoBanner(page,
                    "External Desktop runs as an independent instance with its own settings and shortcuts. If both desktops use File-Based mode with the same folder while a monitor is connected, their horizontal grid automatically syncs to the wider column count.",
                    COLOR_EXTERNAL);

            addSectionLabel(page, "EXTERNAL MONITOR DESKTOP", accent);
            LinearLayout enableCard = createCard();
            addSwitchRow(enableCard,
                    "Enable Custom Desktop on External Displays",
                    "Replaces the external monitor's stock One UI desktop with an independent DeX+ Windows-style / file-based desktop workspace.",
                    ModConfig.KEY_EXTERNAL_DESKTOP_ENABLED, false, false);
            page.addView(enableCard);
        }

        addSectionLabel(page, "PROFILE SYNC", accent);
        LinearLayout copyCard = createCard();
        addActionRow(copyCard,
                "Copy Settings from " + otherLabel,
                "Copies workspace toggles, folder path, \"New\" menu file types, and icon size from " + otherLabel + " into " + label + ".",
                "Copy",
                accent,
                Color.WHITE,
                false,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        new AlertDialog.Builder(SettingsActivity.this)
                                .setTitle("Copy from " + otherLabel)
                                .setMessage("Overwrite all " + label + " settings with " + otherLabel + "'s current settings?")
                                .setPositiveButton("Copy", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        flushPendingSeekSaves();
                                        copyDesktopSettings(!external);
                                        Toast.makeText(SettingsActivity.this,
                                                "Copied settings from " + otherLabel, Toast.LENGTH_SHORT).show();
                                        rebuildUi();
                                    }
                                })
                                .setNegativeButton("Cancel", null)
                                .show();
                    }
                });
        if (external) mExternalDesktopDependents.add(copyCard);
        page.addView(copyCard);

        addSectionLabel(page, external ? "EXTERNAL DESKTOP WORKSPACE" : "DESKTOP WORKSPACE", accent);
        LinearLayout wsCard = createCard();
        addSwitchRow(wsCard,
                "Open Shortcuts in Resizable Windows",
                "Launches apps from this desktop directly in freeform windows.",
                keyFreeform, true, true);
        addSwitchRow(wsCard,
                "Free Grid Placement",
                "Place and keep shortcuts anywhere on this desktop's grid instead of packing them top-left.",
                keyFreePlacement, true, true);
        addSwitchRow(wsCard,
                "Double-Click to Open Shortcuts",
                "First tap or click selects the shortcut; double-click opens the app.",
                keyDoubleClick, true, true);
        addSwitchRow(wsCard,
                "File-Based Desktop",
                "Uses a real folder on internal storage where each shortcut is a .dexsc file and folders, videos, images, or files appear directly on the desktop.",
                keyFileBased, false, true);
        LinearLayout folderRow = addFolderPathRow(wsCard,
                "Desktop Folder Path",
                keyFolderPath,
                ModConfig.getDefaultDesktopFolderPath(),
                external,
                accent);
        if (external) {
            mExternalDesktopDependents.add(wsCard);
            mExternalFileBasedDependents.add(folderRow);
        } else {
            mInternalFileBasedDependents.add(folderRow);
        }
        page.addView(wsCard);

        addSectionLabel(page, "\"NEW\" MENU FILE TYPES", accent);
        LinearLayout newTypesCard = createCard();
        addNewFileTypesSection(newTypesCard, external, accent);
        if (external) {
            mExternalFileBasedDependents.add(newTypesCard);
        } else {
            mInternalFileBasedDependents.add(newTypesCard);
        }
        page.addView(newTypesCard);

        addSectionLabel(page, external ? "EXTERNAL ICON SIZE" : "BUILT-IN ICON SIZE", accent);
        LinearLayout gridCard = createCard();
        SeekBarRowHandle iconScaleHandle = addSeekBarRow(gridCard,
                external ? "External Desktop Icon Size" : "Desktop Icon Size",
                external
                        ? "Scales external desktop icons and labels and computes grid columns/rows automatically (Default: 100%)."
                        : "Scales built-in desktop icons and labels and computes grid columns/rows automatically (Default: 100%).",
                keyIconScale, 70, 140, 100, "%", false, true, accent);
        if (external) {
            mExternalIconScaleRow = iconScaleHandle;
            mExternalDesktopDependents.add(gridCard);
        } else {
            mInternalIconScaleRow = iconScaleHandle;
        }
        page.addView(gridCard);

        addSectionLabel(page, "SHORTCUT MANAGEMENT", accent);
        LinearLayout resetCard = createCard();
        addActionRow(resetCard,
                "Create Classic Icons in Desktop Folder",
                "Creates .dexsc shortcut files in this desktop's folder from its classic desktop icons.",
                "Create Files",
                mSurfaceElevated,
                mTextPrimary,
                true,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        handleImportLegacyShortcuts(external, scope);
                    }
                });

        addActionRow(resetCard,
                "Reset " + label + " Shortcuts",
                "Resets this desktop's shortcuts back to only the System Settings icon.",
                "Reset Shortcuts",
                mSurfaceElevated,
                mTextPrimary,
                false,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        new AlertDialog.Builder(SettingsActivity.this)
                                .setTitle("Reset " + label + " Shortcuts")
                                .setMessage("Reset " + label + " shortcuts back to only the System Settings icon?")
                                .setPositiveButton("Reset", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        handleResetDesktopShortcuts(external, scope, label, keyFolderPath);
                                    }
                                })
                                .setNegativeButton("Cancel", null)
                                .show();
                    }
                });
        if (external) mExternalDesktopDependents.add(resetCard);
        page.addView(resetCard);

        return page;
    }

    private void handleImportLegacyShortcuts(boolean external, String scope) {
        if (external && (!mPrefs.getBoolean(ModConfig.KEY_EXTERNAL_DESKTOP_ENABLED, false)
                || countExternalDisplays() == 0)) {
            Toast.makeText(this,
                    "Connect an external display with External Desktop enabled to create its shortcut files",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Intent cmd = new Intent(ModConfig.ACTION_DESKTOP_COMMAND);
        cmd.setPackage("com.sec.android.app.launcher");
        cmd.putExtra("command", "import_legacy_shortcuts");
        cmd.putExtra("scope", scope);
        sendBroadcast(cmd);
        Toast.makeText(this, "Exporting classic shortcuts to desktop folder...", Toast.LENGTH_SHORT).show();
    }

    private void handleResetDesktopShortcuts(boolean external, String scope, String label, String keyFolderPath) {
        boolean externalDisconnected = external && countExternalDisplays() == 0;
        if (externalDisconnected) {
            boolean extFileBased = mPrefs.getBoolean(ModConfig.KEY_EXTERNAL_DESKTOP_FILE_BASED, false);
            if (extFileBased && Environment.isExternalStorageManager()) {
                String path = mPrefs.getString(keyFolderPath, ModConfig.getDefaultDesktopFolderPath());
                int removed = resetFolderShortcutFilesDirectly(path);
                refreshFolderStatus(mExternalFolderHandle);
                Toast.makeText(this,
                        "Cleared " + removed + " shortcut file(s) from External Desktop folder",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(this,
                    "Connect an external display to reset External Desktop shortcuts",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Intent cmd = new Intent(ModConfig.ACTION_DESKTOP_COMMAND);
        cmd.setPackage("com.sec.android.app.launcher");
        cmd.putExtra("command", "reset_shortcuts");
        cmd.putExtra("scope", scope);
        sendBroadcast(cmd);
        Toast.makeText(this, label + " shortcuts reset", Toast.LENGTH_SHORT).show();
    }

    private static int resetFolderShortcutFilesDirectly(String folderPath) {
        if (folderPath == null || folderPath.trim().isEmpty()) return 0;
        if (ModConfig.validateDesktopFolderPath(folderPath) != null) return 0;
        File dir = new File(ModConfig.normalizeDesktopFolderPath(folderPath));
        if (!dir.exists() || !dir.isDirectory()) return 0;
        int removed = 0;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f == null || f.isDirectory()) continue;
                String lower = f.getName().toLowerCase(Locale.ROOT);
                if (lower.endsWith(ModConfig.DEXSC_EXT)) {
                    if (f.delete()) removed++;
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        new File(dir, ".dexplus_layout").delete();
        //noinspection ResultOfMethodCallIgnored
        new File(dir, ".dexplus_order").delete();
        //noinspection ResultOfMethodCallIgnored
        new File(dir, ".dexplus_initialized").delete();
        return removed;
    }

    private void copyDesktopSettings(boolean fromExternalToInternal) {
        int srcIdx = fromExternalToInternal ? 1 : 0;
        int dstIdx = fromExternalToInternal ? 0 : 1;

        SharedPreferences.Editor ed = mPrefs.edit();
        for (String[] entry : DESKTOP_COPY_BOOL_KEYS) {
            boolean def = "1".equals(entry[2]);
            ed.putBoolean(entry[dstIdx], mPrefs.getBoolean(entry[srcIdx], def));
        }

        String defaultFolder = ModConfig.getDefaultDesktopFolderPath();
        String srcFolder = fromExternalToInternal ? ModConfig.KEY_EXTERNAL_DESKTOP_FOLDER_PATH : ModConfig.KEY_DESKTOP_FOLDER_PATH;
        String dstFolder = fromExternalToInternal ? ModConfig.KEY_DESKTOP_FOLDER_PATH : ModConfig.KEY_EXTERNAL_DESKTOP_FOLDER_PATH;
        ed.putString(dstFolder, mPrefs.getString(srcFolder, defaultFolder));

        String srcNewTypes = fromExternalToInternal ? ModConfig.KEY_EXTERNAL_DESKTOP_NEW_FILE_TYPES : ModConfig.KEY_DESKTOP_NEW_FILE_TYPES;
        String dstNewTypes = fromExternalToInternal ? ModConfig.KEY_DESKTOP_NEW_FILE_TYPES : ModConfig.KEY_EXTERNAL_DESKTOP_NEW_FILE_TYPES;
        ed.putString(dstNewTypes, mPrefs.getString(srcNewTypes, ModConfig.DEFAULT_DESKTOP_NEW_FILE_TYPES));

        String srcIconScale = fromExternalToInternal ? ModConfig.KEY_EXTERNAL_DESKTOP_ICON_SCALE : ModConfig.KEY_DESKTOP_ICON_SCALE;
        String dstIconScale = fromExternalToInternal ? ModConfig.KEY_DESKTOP_ICON_SCALE : ModConfig.KEY_EXTERNAL_DESKTOP_ICON_SCALE;
        if (mPrefs.contains(srcIconScale)) {
            ed.putInt(dstIconScale, mPrefs.getInt(srcIconScale, 100));
        } else {
            ed.remove(dstIconScale);
        }
        ed.commit();
        ModConfig.broadcastChanges(this, mPrefs);
    }

    private void refreshSharedDesktopIconSyncState() {
        if (mInternalIconScaleRow == null && mExternalIconScaleRow == null) return;
        boolean extEnabled = mPrefs.getBoolean(ModConfig.KEY_EXTERNAL_DESKTOP_ENABLED, false);
        boolean intFileBased = mPrefs.getBoolean(ModConfig.KEY_DESKTOP_FILE_BASED, false);
        boolean extFileBased = mPrefs.getBoolean(ModConfig.KEY_EXTERNAL_DESKTOP_FILE_BASED, false);
        String defPath = ModConfig.getDefaultDesktopFolderPath();
        String intPath = ModConfig.normalizeDesktopFolderPath(mPrefs.getString(ModConfig.KEY_DESKTOP_FOLDER_PATH, defPath));
        String extPath = ModConfig.normalizeDesktopFolderPath(mPrefs.getString(ModConfig.KEY_EXTERNAL_DESKTOP_FOLDER_PATH, defPath));
        boolean sharedFolder = extEnabled && intFileBased && extFileBased && intPath.equals(extPath);

        if (!sharedFolder) {
            if (mInternalIconScaleRow != null) mInternalIconScaleRow.setSyncedDisabled(false, null);
            if (mExternalIconScaleRow != null && extEnabled) mExternalIconScaleRow.setSyncedDisabled(false, null);
            return;
        }

        DisplayMetrics builtInDm = getResources().getDisplayMetrics();
        int intW = builtInDm.widthPixels;
        float intDensity = builtInDm.density;
        int extW = 0;
        float extDensity = 1.0f;
        boolean foundExternal = false;
        try {
            if (mDisplayManager != null) {
                Display defDisp = mDisplayManager.getDisplay(Display.DEFAULT_DISPLAY);
                if (defDisp != null && defDisp.isValid()) {
                    DisplayMetrics dm0 = new DisplayMetrics();
                    defDisp.getRealMetrics(dm0);
                    if (dm0.widthPixels > 0) {
                        intW = dm0.widthPixels;
                        intDensity = dm0.density;
                    }
                }
                Display[] displays = mDisplayManager.getDisplays();
                if (displays != null) {
                    for (Display d : displays) {
                        if (d != null && d.getDisplayId() != Display.DEFAULT_DISPLAY && d.isValid()) {
                            DisplayMetrics dme = new DisplayMetrics();
                            d.getRealMetrics(dme);
                            if (dme.widthPixels > 0) {
                                extW = dme.widthPixels;
                                extDensity = dme.density;
                                foundExternal = true;
                                break;
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}

        // Do not fake an external monitor width or disable controls when no monitor is connected.
        if (!foundExternal) {
            if (mInternalIconScaleRow != null) mInternalIconScaleRow.setSyncedDisabled(false, null);
            if (mExternalIconScaleRow != null) mExternalIconScaleRow.setSyncedDisabled(false, null);
            return;
        }

        int intScale = clampInt(mPrefs.getInt(ModConfig.KEY_DESKTOP_ICON_SCALE, 100), 70, 140);
        int extScale = clampInt(mPrefs.getInt(ModConfig.KEY_EXTERNAL_DESKTOP_ICON_SCALE, 100), 70, 140);
        int intCols = ModConfig.computeDesktopNaturalCols(intW, intDensity, intScale);
        int extCols = ModConfig.computeDesktopNaturalCols(extW, extDensity, extScale);

        if (intCols < extCols) {
            if (mInternalIconScaleRow != null) {
                mInternalIconScaleRow.setSyncedDisabled(true,
                        "Synced to External Desktop's horizontal grid (" + extCols
                                + " cols) while both desktops share this folder. Your saved size ("
                                + intScale + "%) will apply automatically if you choose a different folder.");
            }
            if (mExternalIconScaleRow != null) {
                mExternalIconScaleRow.setSyncedDisabled(false, null);
            }
        } else if (extCols < intCols) {
            if (mExternalIconScaleRow != null) {
                mExternalIconScaleRow.setSyncedDisabled(true,
                        "Synced to Internal Desktop's horizontal grid (" + intCols
                                + " cols) while both desktops share this folder. Your saved size ("
                                + extScale + "%) will apply automatically if you choose a different folder.");
            }
            if (mInternalIconScaleRow != null) {
                mInternalIconScaleRow.setSyncedDisabled(false, null);
            }
        } else {
            if (mInternalIconScaleRow != null) mInternalIconScaleRow.setSyncedDisabled(false, null);
            if (mExternalIconScaleRow != null) mExternalIconScaleRow.setSyncedDisabled(false, null);
        }
    }

    private void addInfoBanner(LinearLayout parent, String text, int accent) {
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(Color.argb(mIsDark ? 28 : 20, Color.red(accent), Color.green(accent), Color.blue(accent)));
        bg.setStroke(dp(1), Color.argb(mIsDark ? 65 : 45, Color.red(accent), Color.green(accent), Color.blue(accent)));
        banner.setBackground(bg);

        View dot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(accent);
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.setMarginEnd(dp(10));
        banner.addView(dot, dotLp);

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(mTextPrimary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        banner.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        parent.addView(banner, lp);
    }

    private LinearLayout createPageContainer() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        return page;
    }

    private void requestHostRestart(String target, String packageName) {
        Intent intent = new Intent(ModConfig.ACTION_RESTART_HOST);
        intent.setPackage(packageName);
        intent.putExtra(ModConfig.EXTRA_RESTART_TARGET, target);
        sendBroadcast(intent);
    }

    private Button createStyledButton(String text, int bgColor, int fgColor) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextColor(fgColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btn.setTypeface(mTypefaceBold);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(11));
        int ripple = Color.argb(56, Color.red(fgColor), Color.green(fgColor), Color.blue(fgColor));
        applyRippleBackground(btn, bg, ripple, dp(11));
        btn.setPadding(dp(14), dp(10), dp(14), dp(10));
        btn.setMinimumHeight(0);
        btn.setMinHeight(0);
        btn.setMinimumWidth(0);
        btn.setMinWidth(0);
        btn.setStateListAnimator(null);
        return btn;
    }

    private void applyRowRipple(View row) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(mRippleColor), null, mask));
    }

    private static void applyRippleBackground(View v, Drawable content, int rippleColor, float cornerRadiusPx) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(cornerRadiusPx);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask));
    }

    private void addSectionLabel(LinearLayout parent, String title, int color) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
        tv.setTypeface(mTypefaceBold);
        tv.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = parent.getChildCount() == 0 ? dp(2) : dp(18);
        lp.bottomMargin = dp(8);
        lp.leftMargin = dp(6);
        parent.addView(tv, lp);
    }

    private LinearLayout createCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(mCardColor);
        bg.setCornerRadius(dp(18));
        bg.setStroke(dp(1), mCardStrokeColor);
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        card.setLayoutParams(lp);
        return card;
    }

    private static final class ActionRowViews {
        final LinearLayout row;
        final TextView summaryTv;

        ActionRowViews(LinearLayout row, TextView summaryTv) {
            this.row = row;
            this.summaryTv = summaryTv;
        }
    }

    private ActionRowViews addActionRow(
            LinearLayout card,
            String title,
            String summary,
            String buttonText,
            int buttonBg,
            int buttonFg,
            boolean showDivider,
            final View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int padH = dp(18);
        int padV = dp(14);
        row.setPadding(padH, padV, padH, padV);
        applyRowRipple(row);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(this);
        titleTv.setText(title);
        titleTv.setTextColor(mTextPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        titleTv.setTypeface(mTypefaceMedium);
        textCol.addView(titleTv);

        TextView sumTv = new TextView(this);
        sumTv.setText(summary);
        sumTv.setTextColor(mTextSecondary);
        sumTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(3);
        textCol.addView(sumTv, sumLp);

        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btn = createStyledButton(buttonText, buttonBg, buttonFg);
        btn.setOnClickListener(onClick);
        row.setOnClickListener(onClick);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.setMarginStart(dp(12));
        row.addView(btn, btnLp);

        card.addView(row);
        if (showDivider) {
            addDivider(card);
        }
        return new ActionRowViews(row, sumTv);
    }

    private LinearLayout addSwitchRow(
            LinearLayout card,
            String title,
            String summary,
            final String key,
            boolean defaultValue,
            boolean showDivider) {
        return addSwitchRow(card, title, summary, key, defaultValue, showDivider, false);
    }

    private LinearLayout addSwitchRow(
            LinearLayout card,
            String title,
            String summary,
            final String key,
            final boolean defaultValue,
            boolean showDivider,
            final boolean storeAsInt01) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int padH = dp(18);
        int padV = dp(14);
        row.setPadding(padH, padV, padH, padV);
        applyRowRipple(row);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(this);
        titleTv.setText(title);
        titleTv.setTextColor(mTextPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        titleTv.setTypeface(mTypefaceMedium);
        textCol.addView(titleTv);

        TextView sumTv = new TextView(this);
        sumTv.setText(summary);
        sumTv.setTextColor(mTextSecondary);
        sumTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(3);
        textCol.addView(sumTv, sumLp);

        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.setMarginEnd(dp(14));
        row.addView(textCol, colLp);

        final Switch sw = new Switch(this);
        boolean currentChecked = readSwitchPref(key, defaultValue, storeAsInt01);
        sw.setChecked(currentChecked);
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (mSuppressPrefCallbacks) return;
                if (storeAsInt01) {
                    mPrefs.edit().putInt(key, isChecked ? 1 : 0).commit();
                } else {
                    mPrefs.edit().putBoolean(key, isChecked).commit();
                }
                ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
                refreshDependentControls();
            }
        });
        mPrefSyncUpdaters.add(new Runnable() {
            @Override
            public void run() {
                boolean want = readSwitchPref(key, defaultValue, storeAsInt01);
                if (sw.isChecked() != want) sw.setChecked(want);
            }
        });
        row.addView(sw);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!sw.isEnabled()) return;
                sw.setChecked(!sw.isChecked());
            }
        });

        card.addView(row);
        if (showDivider) {
            addDivider(card);
        }
        return row;
    }

    private LinearLayout addChoiceRow(
            LinearLayout card,
            final String title,
            String summary,
            final String key,
            final String[] options,
            final int defaultValue,
            final int accentColor,
            boolean showDivider) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(mIsCompact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        row.setGravity(mIsCompact ? Gravity.START : Gravity.CENTER_VERTICAL);
        int padH = dp(18);
        int padV = dp(14);
        row.setPadding(padH, padV, padH, padV);
        applyRowRipple(row);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(this);
        titleTv.setText(title);
        titleTv.setTextColor(mTextPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        titleTv.setTypeface(mTypefaceMedium);
        textCol.addView(titleTv);

        TextView sumTv = new TextView(this);
        sumTv.setText(summary);
        sumTv.setTextColor(mTextSecondary);
        sumTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(3);
        textCol.addView(sumTv, sumLp);

        LinearLayout.LayoutParams colLp = mIsCompact
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (!mIsCompact) {
            colLp.setMarginEnd(dp(12));
        }
        row.addView(textCol, colLp);

        final TextView valuePill = new TextView(this);
        valuePill.setTextColor(accentColor);
        valuePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        valuePill.setTypeface(mTypefaceBold);
        valuePill.setPadding(dp(11), dp(6), dp(11), dp(6));
        valuePill.setSingleLine(true);
        valuePill.setEllipsize(TextUtils.TruncateAt.END);
        valuePill.setMaxWidth(dp(mIsCompact ? 280 : 210));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(Color.argb(mIsDark ? 36 : 22,
                Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)));
        pillBg.setStroke(dp(1), Color.argb(mIsDark ? 72 : 48,
                Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)));
        pillBg.setCornerRadius(dp(99));
        valuePill.setBackground(pillBg);

        final Runnable updatePill = new Runnable() {
            @Override
            public void run() {
                int idx = clampInt(mPrefs.getInt(key, defaultValue), 0, Math.max(0, options.length - 1));
                String text = options.length > 0 ? options[idx] : "";
                valuePill.setText(text + " \u25BE");
            }
        };
        updatePill.run();
        mPrefSyncUpdaters.add(updatePill);

        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (mIsCompact) {
            pillLp.topMargin = dp(8);
        }
        row.addView(valuePill, pillLp);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!row.isEnabled()) return;
                int currentIdx = clampInt(mPrefs.getInt(key, defaultValue), 0, Math.max(0, options.length - 1));
                new AlertDialog.Builder(SettingsActivity.this)
                        .setTitle(title)
                        .setSingleChoiceItems(options, currentIdx, new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                mPrefs.edit().putInt(key, which).commit();
                                ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
                                syncControlsFromPrefs();
                                refreshDependentControls();
                                dialog.dismiss();
                            }
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
            }
        });

        card.addView(row);
        if (showDivider) {
            addDivider(card);
        }
        return row;
    }

    private boolean readSwitchPref(String key, boolean defaultValue, boolean storeAsInt01) {
        if (storeAsInt01) {
            return mPrefs.getInt(key, defaultValue ? 1 : 0) == 1;
        }
        return mPrefs.getBoolean(key, defaultValue);
    }

    private SeekBarRowHandle addSeekBarRow(
            LinearLayout card,
            String title,
            String summary,
            final String key,
            final int minVal,
            final int maxVal,
            final int defaultVal,
            final String unitSuffix,
            boolean showDivider,
            final boolean allowReset,
            final int accentColor) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int padH = dp(18);
        int padV = dp(14);
        container.setPadding(padH, padV, padH, padV);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView titleTv = new TextView(this);
        titleTv.setText(title);
        titleTv.setTextColor(mTextPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        titleTv.setTypeface(mTypefaceMedium);
        headerRow.addView(titleTv, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final int clampedDefault = clampInt(defaultVal, minVal, maxVal);
        int curVal = clampInt(mPrefs.getInt(key, clampedDefault), minVal, maxVal);
        final boolean usingSystemDefault = allowReset && !mPrefs.contains(key);

        final boolean signed = minVal < 0;
        final TextView valTv = new TextView(this);
        valTv.setText(usingSystemDefault
                ? ("Default (" + formatSeekBarValue(clampedDefault, signed, unitSuffix) + ")")
                : formatSeekBarValue(curVal, signed, unitSuffix));
        valTv.setTextColor(accentColor);
        valTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        valTv.setTypeface(mTypefaceBold);
        valTv.setPadding(dp(9), dp(3), dp(9), dp(3));
        GradientDrawable valBg = new GradientDrawable();
        valBg.setColor(Color.argb(mIsDark ? 36 : 22,
                Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)));
        valBg.setCornerRadius(dp(99));
        valTv.setBackground(valBg);
        headerRow.addView(valTv);

        final SeekBar sb = new SeekBar(this);
        sb.setMax(maxVal - minVal);
        sb.setProgress(curVal - minVal);

        final Runnable commitSeekValue = new Runnable() {
            @Override
            public void run() {
                mPendingSeekSaves.remove(key);
                int v = minVal + sb.getProgress();
                mPrefs.edit().putInt(key, v).commit();
                valTv.setText(formatSeekBarValue(v, signed, unitSuffix));
                ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
                if (ModConfig.KEY_DESKTOP_ICON_SCALE.equals(key)
                        || ModConfig.KEY_EXTERNAL_DESKTOP_ICON_SCALE.equals(key)) {
                    refreshSharedDesktopIconSyncState();
                } else if (ModConfig.KEY_INTERNAL_DEX_DPI_SCALE.equals(key)
                        || ModConfig.KEY_EXTERNAL_DEX_DPI_SCALE.equals(key)) {
                    refreshHeroAndDiagnostics();
                } else if (ModConfig.KEY_APP_DRAWER_COLUMNS.equals(key)
                        || ModConfig.KEY_APP_DRAWER_ICON_SCALE.equals(key)
                        || ModConfig.KEY_TASKBAR_HOME_SLIVER_DP.equals(key)
                        || ModConfig.KEY_EXTERNAL_TASKBAR_HOME_SLIVER_DP.equals(key)) {
                    syncControlsFromPrefs();
                }
            }
        };
        mPrefSyncUpdaters.add(new Runnable() {
            @Override
            public void run() {
                boolean useDef = allowReset && !mPrefs.contains(key);
                int want = clampInt(mPrefs.getInt(key, clampedDefault), minVal, maxVal);
                if (sb.getProgress() != want - minVal) {
                    sb.setProgress(want - minVal);
                }
                valTv.setText(useDef
                        ? ("Default (" + formatSeekBarValue(clampedDefault, signed, unitSuffix) + ")")
                        : formatSeekBarValue(want, signed, unitSuffix));
            }
        });

        TextView resetChipRef = null;
        if (allowReset) {
            TextView resetChip = new TextView(this);
            resetChipRef = resetChip;
            resetChip.setText("Reset");
            resetChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            resetChip.setTextColor(mTextSecondary);
            resetChip.setPadding(dp(9), dp(3), dp(9), dp(3));
            GradientDrawable chipBg = new GradientDrawable();
            chipBg.setColor(mIsDark ? Color.argb(34, 255, 255, 255) : Color.argb(18, 0, 0, 0));
            chipBg.setCornerRadius(dp(99));
            applyRippleBackground(resetChip, chipBg, mRippleColor, dp(99));
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chipLp.setMarginStart(dp(8));
            resetChip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Runnable pending = mPendingSeekSaves.remove(key);
                    if (pending != null) mUiHandler.removeCallbacks(pending);
                    mPrefs.edit().remove(key).commit();
                    mSuppressPrefCallbacks = true;
                    try {
                        sb.setProgress(clampedDefault - minVal);
                        valTv.setText("Default (" + formatSeekBarValue(clampedDefault, signed, unitSuffix) + ")");
                    } finally {
                        mSuppressPrefCallbacks = false;
                    }
                    ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
                    if (ModConfig.KEY_DESKTOP_ICON_SCALE.equals(key)
                            || ModConfig.KEY_EXTERNAL_DESKTOP_ICON_SCALE.equals(key)) {
                        refreshSharedDesktopIconSyncState();
                    } else if (ModConfig.KEY_INTERNAL_DEX_DPI_SCALE.equals(key)
                            || ModConfig.KEY_EXTERNAL_DEX_DPI_SCALE.equals(key)) {
                        refreshHeroAndDiagnostics();
                    } else if (ModConfig.KEY_APP_DRAWER_COLUMNS.equals(key)
                            || ModConfig.KEY_APP_DRAWER_ICON_SCALE.equals(key)
                            || ModConfig.KEY_TASKBAR_HOME_SLIVER_DP.equals(key)
                            || ModConfig.KEY_EXTERNAL_TASKBAR_HOME_SLIVER_DP.equals(key)) {
                        syncControlsFromPrefs();
                    }
                }
            });
            headerRow.addView(resetChip, chipLp);
        }

        container.addView(headerRow);

        TextView sumTv = new TextView(this);
        sumTv.setText(summary);
        sumTv.setTextColor(mTextSecondary);
        sumTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(4);
        sumLp.bottomMargin = dp(8);
        container.addView(sumTv, sumLp);

        ColorStateList accentTint = ColorStateList.valueOf(accentColor);
        sb.setThumbTintList(accentTint);
        sb.setProgressTintList(accentTint);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private boolean mTouchTracking = false;

            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (mSuppressPrefCallbacks) return;
                if (!fromUser && allowReset && !mPrefs.contains(key)) return;
                int v = minVal + progress;
                valTv.setText(formatSeekBarValue(v, signed, unitSuffix));
                // Keyboard arrows & accessibility actions never invoke onStopTrackingTouch,
                // so schedule a debounced save when the user changes progress without touch drag.
                if (fromUser && !mTouchTracking) {
                    mUiHandler.removeCallbacks(commitSeekValue);
                    mPendingSeekSaves.put(key, commitSeekValue);
                    mUiHandler.postDelayed(commitSeekValue, SEEKBAR_DEBOUNCE_MS);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                mTouchTracking = true;
                Runnable pending = mPendingSeekSaves.remove(key);
                if (pending != null) mUiHandler.removeCallbacks(pending);
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                mTouchTracking = false;
                mUiHandler.removeCallbacks(commitSeekValue);
                commitSeekValue.run();
            }
        });
        container.addView(sb);

        card.addView(container);
        if (showDivider) {
            addDivider(card);
        }
        return new SeekBarRowHandle(container, sb, resetChipRef, sumTv, summary);
    }

    private static String formatSeekBarValue(int value, boolean signed, String unitSuffix) {
        if ("x".equals(unitSuffix)) {
            return String.format(Locale.US, "%.2fx", value / 100.0f);
        }
        if (signed && value > 0) {
            return "+" + value + unitSuffix;
        }
        return value + unitSuffix;
    }

    private LinearLayout addFolderPathRow(
            LinearLayout card,
            final String title,
            final String key,
            final String defaultPath,
            final boolean external,
            final int accentColor) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(18), dp(14), dp(18), dp(14));
        applyRowRipple(row);

        LinearLayout topLine = new LinearLayout(this);
        topLine.setOrientation(mIsCompact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        topLine.setGravity(mIsCompact ? Gravity.START : Gravity.CENTER_VERTICAL);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(this);
        titleTv.setText(title);
        titleTv.setTextColor(mTextPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        titleTv.setTypeface(mTypefaceMedium);
        textCol.addView(titleTv);

        final TextView pathTv = new TextView(this);
        String current = mPrefs.getString(key, defaultPath);
        if (current == null || current.trim().isEmpty()) {
            current = defaultPath;
        }
        pathTv.setText(current);
        pathTv.setTextColor(accentColor);
        pathTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        LinearLayout.LayoutParams pathLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pathLp.topMargin = dp(2);
        textCol.addView(pathTv, pathLp);

        final TextView statusTv = new TextView(this);
        statusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        statusTv.setTextColor(mTextSecondary);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(3);
        textCol.addView(statusTv, statusLp);

        topLine.addView(textCol, mIsCompact
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout btnBar = new LinearLayout(this);
        btnBar.setOrientation(LinearLayout.HORIZONTAL);
        btnBar.setGravity(Gravity.CENTER_VERTICAL);

        final Button grantBtn = createStyledButton("Grant Access",
                mIsDark ? Color.rgb(66, 48, 22) : Color.rgb(254, 243, 199),
                COLOR_EXTERNAL);
        grantBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestAllFilesAccess();
            }
        });
        LinearLayout.LayoutParams grantLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        grantLp.setMarginEnd(dp(8));
        btnBar.addView(grantBtn, grantLp);

        Button browseBtn = createStyledButton("Browse", accentColor, Color.WHITE);
        browseBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchFolderTreePicker(external);
            }
        });
        LinearLayout.LayoutParams browseLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        browseLp.setMarginEnd(dp(8));
        btnBar.addView(browseBtn, browseLp);

        Button editBtn = createStyledButton("Edit", mSurfaceElevated, mTextPrimary);
        View.OnClickListener openManualDialog = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showEditFolderPathDialog(title, key, defaultPath, external);
            }
        };
        editBtn.setOnClickListener(openManualDialog);
        row.setOnClickListener(openManualDialog);
        btnBar.addView(editBtn);

        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (mIsCompact) {
            barLp.topMargin = dp(10);
        } else {
            barLp.setMarginStart(dp(12));
        }
        topLine.addView(btnBar, barLp);
        row.addView(topLine);
        card.addView(row);

        FolderPathHandle handle = new FolderPathHandle(key, defaultPath, pathTv, statusTv, grantBtn);
        if (external) {
            mExternalFolderHandle = handle;
        } else {
            mInternalFolderHandle = handle;
        }
        return row;
    }

    private void refreshFolderStatus(FolderPathHandle handle) {
        if (handle == null) return;
        String current = mPrefs.getString(handle.key, handle.defaultPath);
        if (current == null || current.trim().isEmpty()) {
            current = handle.defaultPath;
        }
        handle.pathTv.setText(current);

        boolean hasAllFiles = false;
        try {
            hasAllFiles = Environment.isExternalStorageManager();
        } catch (Throwable ignored) {}

        handle.grantBtn.setVisibility(hasAllFiles ? View.GONE : View.VISIBLE);
        if (!hasAllFiles) {
            handle.statusTv.setText("All Files Access not granted — File-Based Desktop needs storage permission");
            handle.statusTv.setTextColor(COLOR_EXTERNAL);
            return;
        }

        String err = ModConfig.validateDesktopFolderPath(current);
        if (err != null) {
            handle.statusTv.setText(err);
            handle.statusTv.setTextColor(mIsDark ? Color.rgb(252, 165, 165) : Color.rgb(185, 28, 28));
            return;
        }

        File dir = new File(ModConfig.normalizeDesktopFolderPath(current));
        if (!dir.exists()) {
            handle.statusTv.setText("Will be created automatically when File-Based Desktop runs");
            handle.statusTv.setTextColor(mTextSecondary);
        } else if (dir.isDirectory()) {
            String[] names = dir.list();
            int count = 0;
            if (names != null) {
                for (String n : names) {
                    if (n != null && !n.startsWith(".dexplus_")) count++;
                }
            }
            handle.statusTv.setText("Folder ready · " + count + " item" + (count == 1 ? "" : "s"));
            handle.statusTv.setTextColor(COLOR_INTERNAL);
        } else {
            handle.statusTv.setText("Invalid: path points to an existing file");
            handle.statusTv.setTextColor(mIsDark ? Color.rgb(252, 165, 165) : Color.rgb(185, 28, 28));
        }
    }

    private void requestAllFilesAccess() {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Throwable ignored) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Throwable t) {
                Toast.makeText(this, "Open Android Settings → Apps → DeX+ to grant All Files Access",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void launchFolderTreePicker(boolean external) {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(intent, external ? REQ_PICK_FOLDER_EXT : REQ_PICK_FOLDER_INT);
        } catch (Throwable t) {
            Toast.makeText(this, "No folder picker available — use Edit to enter a path",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void handlePickedFolderTreeUri(Uri treeUri, boolean external) {
        String resolved = resolveTreeUriToPath(treeUri);
        if (resolved == null) {
            Toast.makeText(this,
                    "Please choose a subfolder on Internal Storage or enter the path manually",
                    Toast.LENGTH_LONG).show();
            return;
        }
        String err = ModConfig.validateDesktopFolderPath(resolved);
        if (err != null) {
            Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            return;
        }
        String normalized = ModConfig.normalizeDesktopFolderPath(resolved);
        String key = external
                ? ModConfig.KEY_EXTERNAL_DESKTOP_FOLDER_PATH
                : ModConfig.KEY_DESKTOP_FOLDER_PATH;
        mPrefs.edit().putString(key, normalized).commit();
        ModConfig.broadcastChanges(this, mPrefs);
        refreshFolderStatus(external ? mExternalFolderHandle : mInternalFolderHandle);
        refreshSharedDesktopIconSyncState();
        Toast.makeText(this, "Desktop folder set to " + normalized, Toast.LENGTH_SHORT).show();
    }

    private static String resolveTreeUriToPath(Uri treeUri) {
        if (treeUri == null) return null;
        try {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            if (docId == null || docId.isEmpty()) return null;
            int colon = docId.indexOf(':');
            if (colon < 0) return null;
            String volume = docId.substring(0, colon);
            String rel = docId.substring(colon + 1);
            while (rel.startsWith("/")) rel = rel.substring(1);

            File extRoot = Environment.getExternalStorageDirectory();
            String rootPath = extRoot != null ? extRoot.getAbsolutePath() : "/storage/emulated/0";
            if ("primary".equalsIgnoreCase(volume)) {
                return rel.isEmpty() ? rootPath : (rootPath + "/" + rel);
            }
            if ("home".equalsIgnoreCase(volume)) {
                return rel.isEmpty() ? (rootPath + "/Documents") : (rootPath + "/Documents/" + rel);
            }
            File storageDir = new File("/storage/" + volume);
            if (storageDir.exists() && storageDir.isDirectory()) {
                return rel.isEmpty() ? storageDir.getAbsolutePath() : (storageDir.getAbsolutePath() + "/" + rel);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private void showEditFolderPathDialog(
            final String title,
            final String key,
            final String defaultPath,
            final boolean external) {
        final EditText input = new EditText(this);
        String cur = mPrefs.getString(key, defaultPath);
        input.setText(cur != null ? cur : defaultPath);
        input.setSingleLine(true);
        input.setSelection(input.getText().length());

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(10), dp(20), dp(4));
        wrap.addView(input);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage("Enter the folder path used when File-Based Desktop is enabled (e.g. " + defaultPath + ").")
                .setView(wrap)
                .setPositiveButton("Save", null)
                .setNeutralButton("Reset Default", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        mPrefs.edit().remove(key).commit();
                        ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
                        refreshFolderStatus(external ? mExternalFolderHandle : mInternalFolderHandle);
                        refreshSharedDesktopIconSyncState();
                    }
                })
                .setNegativeButton("Cancel", null)
                .create();

        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Button saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                if (saveBtn == null) return;
                saveBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String raw = input.getText().toString().trim();
                        if (raw.isEmpty()) {
                            raw = defaultPath;
                        }
                        String err = ModConfig.validateDesktopFolderPath(raw);
                        if (err != null) {
                            Toast.makeText(SettingsActivity.this, err, Toast.LENGTH_LONG).show();
                            return;
                        }
                        String normalized = ModConfig.normalizeDesktopFolderPath(raw);
                        mPrefs.edit().putString(key, normalized).commit();
                        ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
                        refreshFolderStatus(external ? mExternalFolderHandle : mInternalFolderHandle);
                        refreshSharedDesktopIconSyncState();
                        dialog.dismiss();
                    }
                });
            }
        });
        dialog.show();
    }

    private void addNewFileTypesSection(LinearLayout card, final boolean external, final int accentColor) {
        final String key = external
                ? ModConfig.KEY_EXTERNAL_DESKTOP_NEW_FILE_TYPES
                : ModConfig.KEY_DESKTOP_NEW_FILE_TYPES;
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(mIsCompact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        headerRow.setGravity(mIsCompact ? Gravity.START : Gravity.CENTER_VERTICAL);
        headerRow.setPadding(dp(18), dp(14), dp(18), dp(14));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(this);
        titleTv.setText("Custom \"New\" File Types");
        titleTv.setTextColor(mTextPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        titleTv.setTypeface(mTypefaceMedium);
        textCol.addView(titleTv);

        TextView sumTv = new TextView(this);
        sumTv.setText("Templates shown under Desktop right-click → New (Folder is always included).");
        sumTv.setTextColor(mTextSecondary);
        sumTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(2);
        textCol.addView(sumTv, sumLp);

        headerRow.addView(textCol, mIsCompact
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final LinearLayout listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);

        final Runnable[] refreshHolder = new Runnable[1];
        refreshHolder[0] = new Runnable() {
            @Override
            public void run() {
                populateNewFileTypeRows(listContainer, external, refreshHolder[0]);
            }
        };

        LinearLayout btnBar = new LinearLayout(this);
        btnBar.setOrientation(LinearLayout.HORIZONTAL);
        btnBar.setGravity(Gravity.CENTER_VERTICAL);

        Button resetBtn = createStyledButton("Reset", mSurfaceElevated, mTextPrimary);
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mPrefs.edit().remove(key).commit();
                ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
                refreshHolder[0].run();
            }
        });
        btnBar.addView(resetBtn);

        Button addBtn = createStyledButton("Add Type", accentColor, Color.WHITE);
        addBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAddNewFileTypeDialog(external, refreshHolder[0]);
            }
        });
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addLp.setMarginStart(dp(8));
        btnBar.addView(addBtn, addLp);

        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (mIsCompact) {
            barLp.topMargin = dp(10);
        } else {
            barLp.setMarginStart(dp(10));
        }
        headerRow.addView(btnBar, barLp);

        card.addView(headerRow);
        card.addView(listContainer);
        refreshHolder[0].run();
    }

    private List<ModConfig.NewFileType> loadConfiguredNewFileTypes(boolean external) {
        String key = external
                ? ModConfig.KEY_EXTERNAL_DESKTOP_NEW_FILE_TYPES
                : ModConfig.KEY_DESKTOP_NEW_FILE_TYPES;
        String raw = mPrefs.getString(key, ModConfig.DEFAULT_DESKTOP_NEW_FILE_TYPES);
        return ModConfig.parseNewFileTypes(raw);
    }

    private void saveConfiguredNewFileTypes(boolean external, List<ModConfig.NewFileType> types) {
        String key = external
                ? ModConfig.KEY_EXTERNAL_DESKTOP_NEW_FILE_TYPES
                : ModConfig.KEY_DESKTOP_NEW_FILE_TYPES;
        mPrefs.edit()
                .putString(key, ModConfig.serializeNewFileTypes(types))
                .commit();
        ModConfig.broadcastChanges(SettingsActivity.this, mPrefs);
    }

    private void populateNewFileTypeRows(LinearLayout container, final boolean external, final Runnable refresh) {
        container.removeAllViews();
        final List<ModConfig.NewFileType> types = loadConfiguredNewFileTypes(external);
        if (types.isEmpty()) {
            addDivider(container);
            TextView emptyTv = new TextView(this);
            emptyTv.setText("No file types configured — only Folder will appear under New.");
            emptyTv.setTextColor(mTextSecondary);
            emptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            emptyTv.setPadding(dp(18), dp(12), dp(18), dp(14));
            container.addView(emptyTv);
            return;
        }
        int removeBg = mIsDark ? Color.rgb(66, 36, 42) : Color.rgb(254, 226, 226);
        int removeFg = mIsDark ? Color.rgb(252, 165, 165) : Color.rgb(185, 28, 28);
        for (int i = 0; i < types.size(); i++) {
            final int index = i;
            final ModConfig.NewFileType entry = types.get(i);
            addDivider(container);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(18), dp(12), dp(18), dp(12));

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);

            TextView titleTv = new TextView(this);
            titleTv.setText(entry.displayTitle());
            titleTv.setTextColor(mTextPrimary);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            titleTv.setTypeface(mTypefaceMedium);
            textCol.addView(titleTv);

            TextView subTv = new TextView(this);
            subTv.setText("Creates \"" + entry.defaultFileName() + "\"");
            subTv.setTextColor(mTextSecondary);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(2);
            textCol.addView(subTv, subLp);

            row.addView(textCol, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button removeBtn = createStyledButton("Remove", removeBg, removeFg);
            removeBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    List<ModConfig.NewFileType> updated = loadConfiguredNewFileTypes(external);
                    if (index >= 0 && index < updated.size()) {
                        updated.remove(index);
                        saveConfiguredNewFileTypes(external, updated);
                        refresh.run();
                    }
                }
            });
            LinearLayout.LayoutParams remLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            remLp.setMarginStart(dp(10));
            row.addView(removeBtn, remLp);
            container.addView(row);
        }
    }

    private void showAddNewFileTypeDialog(final boolean external, final Runnable refresh) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(10), dp(20), dp(4));

        TextView labelPrompt = new TextView(this);
        labelPrompt.setText("Display name");
        labelPrompt.setTextColor(mTextSecondary);
        labelPrompt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        form.addView(labelPrompt);

        final EditText labelInput = new EditText(this);
        labelInput.setHint("e.g. Markdown Document");
        labelInput.setSingleLine(true);
        form.addView(labelInput);

        TextView extPrompt = new TextView(this);
        extPrompt.setText("File extension");
        extPrompt.setTextColor(mTextSecondary);
        extPrompt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        LinearLayout.LayoutParams extPromptLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        extPromptLp.topMargin = dp(10);
        form.addView(extPrompt, extPromptLp);

        final EditText extInput = new EditText(this);
        extInput.setHint("e.g. md or .md");
        extInput.setSingleLine(true);
        form.addView(extInput);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Add New File Type")
                .setView(form)
                .setPositiveButton("Add", null)
                .setNegativeButton("Cancel", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Button pos = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                if (pos == null) return;
                pos.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String cleanExt = ModConfig.sanitizeExtension(extInput.getText().toString());
                        if (cleanExt.isEmpty()) {
                            Toast.makeText(SettingsActivity.this,
                                    "Enter a file extension (e.g. md)", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        String cleanLabel = ModConfig.sanitizeFileTypeLabel(
                                labelInput.getText().toString(), cleanExt);
                        List<ModConfig.NewFileType> types = loadConfiguredNewFileTypes(external);
                        for (int i = 0; i < types.size(); i++) {
                            if (types.get(i).ext.equalsIgnoreCase(cleanExt)) {
                                Toast.makeText(SettingsActivity.this,
                                        "." + cleanExt + " is already in the list",
                                        Toast.LENGTH_SHORT).show();
                                return;
                            }
                        }
                        types.add(new ModConfig.NewFileType(cleanExt, cleanLabel));
                        saveConfiguredNewFileTypes(external, types);
                        refresh.run();
                        dialog.dismiss();
                    }
                });
            }
        });
        dialog.show();
    }

    private void addDivider(LinearLayout card) {
        View div = new View(this);
        div.setBackgroundColor(mDividerColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.leftMargin = dp(18);
        lp.rightMargin = dp(18);
        card.addView(div, lp);
    }

    /** Samsung's freeform corner size, in dp, so the slider starts on the current look. */
    private int systemCornerDp() {
        int px = 0;
        String[] names = new String[]{
                "mw_desktop_external_display_corner_radius",
                "freeform_rounded_corner_radius"
        };
        for (String name : names) {
            try {
                int id = getResources().getIdentifier(name, "dimen", "android");
                if (id != 0) {
                    px = getResources().getDimensionPixelSize(id);
                    if (px > 0) break;
                }
            } catch (Throwable ignored) {}
        }
        float density = getResources().getDisplayMetrics().density;
        if (px <= 0 || density <= 0f) {
            return 16;
        }
        return clampInt(Math.round(px / density), 0, 48);
    }

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private int dp(float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics()));
    }
}
