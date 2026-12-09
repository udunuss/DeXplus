package com.udunus.dexplus.ui;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.TextUtils;
import android.view.Display;
import android.widget.Toast;

import com.udunus.dexplus.util.ModConfig;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Resolves .dexsc DeX+ shortcut files from content:// or file:// URIs and launches
 * the target component, sanitized serialized intent, or deep shortcut on the active display.
 */
public class DexscLauncherActivity extends Activity {

    private static final String ACTION_VIEW_DEEP_SHORTCUT_CMD = "launch_deep_shortcut";
    private static final int WINDOWING_MODE_FREEFORM = 5;
    private static final int MAX_DEXSC_CHARS = 131_072; // 128 KB cap against hostile streams
    private static final int MAX_DEXSC_LINES = 256;
    private static final int URI_GRANT_FLAGS_MASK =
            Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        handleIntent(getIntent());
        finish();
    }

    private void handleIntent(Intent incoming) {
        if (incoming == null || incoming.getData() == null) {
            return;
        }
        Uri uri = incoming.getData();
        boolean[] permissionDenied = new boolean[1];
        ParsedDexsc sc = readDexscFromUri(uri, permissionDenied);
        if (permissionDenied[0]) {
            Toast.makeText(this, "Allow 'All files access' for DeX+ to open .dexsc files",
                    Toast.LENGTH_LONG).show();
            try {
                Intent permIntent = new Intent(
                        "android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION",
                        Uri.parse("package:" + getPackageName()));
                permIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(permIntent);
            } catch (Throwable ignored) {}
            return;
        }
        if (sc == null || (sc.component == null && sc.customIntent == null)) {
            Toast.makeText(this, "Invalid or empty DeX+ shortcut (.dexsc)", Toast.LENGTH_SHORT).show();
            return;
        }

        int displayId = Display.DEFAULT_DISPLAY;
        try {
            Display d = getDisplay();
            if (d != null && d.getDisplayId() >= Display.DEFAULT_DISPLAY) {
                displayId = d.getDisplayId();
            }
        } catch (Throwable ignored) {}
        boolean externalDisplay = displayId != Display.DEFAULT_DISPLAY;

        boolean freeform = true;
        try {
            SharedPreferences sp = ModConfig.getLocalPrefs(this);
            if (sp != null) {
                String key = externalDisplay
                        ? ModConfig.KEY_EXTERNAL_DESKTOP_FREEFORM_LAUNCH
                        : ModConfig.KEY_DESKTOP_FREEFORM_LAUNCH;
                freeform = sp.getBoolean(key, true);
            }
        } catch (Throwable ignored) {}

        launchParsedShortcut(sc, freeform, displayId, externalDisplay);
    }

    private ParsedDexsc readDexscFromUri(Uri uri, boolean[] permissionDenied) {
        if (uri == null) return null;
        InputStream is = null;
        SecurityException securityErr = null;
        try {
            is = getContentResolver().openInputStream(uri);
        } catch (SecurityException se) {
            securityErr = se;
        } catch (Throwable ignored) {}

        if (is == null && "file".equalsIgnoreCase(uri.getScheme()) && !TextUtils.isEmpty(uri.getPath())) {
            try {
                File f = new File(uri.getPath());
                if (f.exists() && f.isFile()) {
                    is = new FileInputStream(f);
                }
            } catch (SecurityException se) {
                securityErr = se;
            } catch (Throwable ignored) {}
        }
        if (is == null) {
            if (securityErr != null && !Environment.isExternalStorageManager()) {
                permissionDenied[0] = true;
            }
            return null;
        }

        try (InputStream stream = is;
             BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String name = null;
            String compStr = null;
            String pkg = null;
            String intentStr = null;

            StringBuilder curLine = new StringBuilder();
            int totalChars = 0;
            int lineCount = 0;
            int ch;
            while ((ch = br.read()) != -1 && totalChars < MAX_DEXSC_CHARS && lineCount < MAX_DEXSC_LINES) {
                totalChars++;
                if (ch == '\n' || ch == '\r') {
                    if (curLine.length() > 0) {
                        lineCount++;
                        String line = curLine.toString();
                        curLine.setLength(0);
                        int eq = line.indexOf('=');
                        if (eq > 0) {
                            String k = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                            if (!"icon".equals(k)) {
                                String v = line.substring(eq + 1).trim();
                                if ("name".equals(k)) name = v;
                                else if ("component".equals(k)) compStr = v;
                                else if ("package".equals(k)) pkg = v;
                                else if ("intent".equals(k)) intentStr = v;
                            }
                        }
                    }
                } else {
                    curLine.append((char) ch);
                }
            }
            if (curLine.length() > 0 && lineCount < MAX_DEXSC_LINES) {
                String line = curLine.toString();
                int eq = line.indexOf('=');
                if (eq > 0) {
                    String k = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                    if (!"icon".equals(k)) {
                        String v = line.substring(eq + 1).trim();
                        if ("name".equals(k)) name = v;
                        else if ("component".equals(k)) compStr = v;
                        else if ("package".equals(k)) pkg = v;
                        else if ("intent".equals(k)) intentStr = v;
                    }
                }
            }

            ComponentName cn = !TextUtils.isEmpty(compStr) ? ComponentName.unflattenFromString(compStr) : null;
            Intent parsedIntent = null;
            if (!TextUtils.isEmpty(intentStr)) {
                parsedIntent = Intent.parseUri(intentStr, Intent.URI_INTENT_SCHEME);
            }
            if (cn != null) {
                if (getPackageName().equals(cn.getPackageName())) {
                    return null;
                }
                return new ParsedDexsc(name, cn, null, cn.getPackageName());
            }
            if (parsedIntent != null) {
                Intent safe = sanitizeParsedIntent(parsedIntent);
                if (safe == null) return null;
                return new ParsedDexsc(name, null, safe, pkg);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** Strips dangerous URI grant flags, selectors, ClipData, and self-package targets from parsed .dexsc intents. */
    private Intent sanitizeParsedIntent(Intent raw) {
        if (raw == null) return null;
        Intent clean = new Intent(raw);
        clean.setFlags(clean.getFlags() & ~URI_GRANT_FLAGS_MASK);
        clean.setSelector(null);
        clean.setClipData(null);
        String selfPkg = getPackageName();
        ComponentName comp = clean.getComponent();
        if (comp != null && selfPkg.equals(comp.getPackageName())) {
            return null;
        }
        if (selfPkg.equals(clean.getPackage())) {
            return null;
        }
        Uri data = clean.getData();
        if (data != null && "content".equalsIgnoreCase(data.getScheme())) {
            String auth = data.getAuthority();
            if (auth != null && auth.startsWith(selfPkg)) {
                return null;
            }
        }
        return clean;
    }

    private void launchParsedShortcut(ParsedDexsc sc, boolean freeform, int displayId, boolean externalDisplay) {
        if (sc.customIntent != null && sc.customIntent.hasCategory("com.android.launcher3.DEEP_SHORTCUT")) {
            String shortcutId = sc.customIntent.getStringExtra("shortcut_id");
            if (TextUtils.isEmpty(shortcutId)) {
                shortcutId = sc.customIntent.getStringExtra("android.intent.extra.shortcut.ID");
            }
            String scPkg = sc.customIntent.getPackage();
            if (TextUtils.isEmpty(scPkg) && sc.customIntent.getComponent() != null) {
                scPkg = sc.customIntent.getComponent().getPackageName();
            }
            if (TextUtils.isEmpty(scPkg)) {
                scPkg = sc.pkg;
            }
            if (!TextUtils.isEmpty(scPkg) && !TextUtils.isEmpty(shortcutId) && !getPackageName().equals(scPkg)) {
                Intent cmd = new Intent(ModConfig.ACTION_DESKTOP_COMMAND);
                cmd.setPackage("com.sec.android.app.launcher");
                cmd.putExtra("command", ACTION_VIEW_DEEP_SHORTCUT_CMD);
                cmd.putExtra("scope", externalDisplay ? "external" : "internal");
                cmd.putExtra("display_id", displayId);
                cmd.putExtra("pkg", scPkg);
                cmd.putExtra("shortcut_id", shortcutId);
                if (sc.customIntent.hasExtra("userid")) {
                    cmd.putExtra("userid", sc.customIntent.getIntExtra("userid", 0));
                }
                cmd.putExtra("freeform", freeform);
                sendBroadcast(cmd);
                return;
            }
        }

        ActivityOptions opts = makeLaunchOptions(freeform, displayId);
        Intent launchIntent = null;
        if (sc.component != null) {
            launchIntent = new Intent(Intent.ACTION_MAIN);
            launchIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            launchIntent.setComponent(sc.component);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        } else if (sc.customIntent != null) {
            launchIntent = new Intent(sc.customIntent);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }

        if (launchIntent == null) {
            Toast.makeText(this, "Unable to launch shortcut", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            startActivity(launchIntent, opts.toBundle());
            return;
        } catch (Throwable ignored) {}

        try {
            startActivity(launchIntent);
            return;
        } catch (Throwable ignored) {}

        if (!TextUtils.isEmpty(sc.pkg) && !getPackageName().equals(sc.pkg)) {
            try {
                Intent fallback = getPackageManager().getLaunchIntentForPackage(sc.pkg);
                if (fallback != null) {
                    fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(fallback, opts.toBundle());
                    return;
                }
            } catch (Throwable ignored) {}
        }

        String label = !TextUtils.isEmpty(sc.name) ? sc.name : "shortcut";
        Toast.makeText(this, "Unable to launch " + label, Toast.LENGTH_SHORT).show();
    }

    private static ActivityOptions makeLaunchOptions(boolean freeform, int displayId) {
        ActivityOptions opts = ActivityOptions.makeBasic();
        if (displayId >= Display.DEFAULT_DISPLAY) {
            try {
                opts.setLaunchDisplayId(displayId);
            } catch (Throwable ignored) {}
        }
        if (freeform) {
            try {
                opts.getClass().getMethod("setLaunchWindowingMode", int.class)
                        .invoke(opts, Integer.valueOf(WINDOWING_MODE_FREEFORM));
            } catch (Throwable ignored) {}
        }
        return opts;
    }

    private static final class ParsedDexsc {
        final String name;
        final ComponentName component;
        final Intent customIntent;
        final String pkg;

        ParsedDexsc(String name, ComponentName component, Intent customIntent, String pkg) {
            this.name = name;
            this.component = component;
            this.customIntent = customIntent;
            this.pkg = pkg;
        }
    }
}
