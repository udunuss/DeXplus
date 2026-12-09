package com.udunus.dexplus.util;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.SystemClock;
import android.text.TextUtils;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PrefsProvider extends ContentProvider {
    private static final String[] COLUMNS = new String[]{"key", "type", "value"};
    private static final long APK_TOKEN_TTL_MS = 120_000L;
    private static final ConcurrentHashMap<String, StagedApkToken> APK_TOKENS =
            new ConcurrentHashMap<String, StagedApkToken>();

    private static final class StagedApkToken {
        final String fileName;
        final long expiresAtMs;

        StagedApkToken(String fileName, long expiresAtMs) {
            this.fileName = fileName;
            this.expiresAtMs = expiresAtMs;
        }
    }

    /** Verifies and consumes a single-use APK install token issued to One UI Home. */
    public static String consumeApkInstallToken(String token) {
        if (TextUtils.isEmpty(token)) return null;
        pruneExpiredTokens();
        StagedApkToken entry = APK_TOKENS.remove(token);
        if (entry == null || SystemClock.uptimeMillis() > entry.expiresAtMs) {
            return null;
        }
        return entry.fileName;
    }

    private static void pruneExpiredTokens() {
        long now = SystemClock.uptimeMillis();
        Iterator<Map.Entry<String, StagedApkToken>> it = APK_TOKENS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, StagedApkToken> e = it.next();
            if (e.getValue() == null || now > e.getValue().expiresAtMs) {
                it.remove();
            }
        }
    }

    private static void enforceSameUid() {
        if (Binder.getCallingUid() != Process.myUid()) {
            throw new SecurityException("Write access to DeX+ preferences is restricted to module UID");
        }
    }

    private boolean isSystemPackage(Context ctx, String pkg) {
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            return (ai.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void enforceTrustedReader() {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid() || uid == Process.SYSTEM_UID) return;
        Context ctx = getContext();
        if (ctx != null) {
            String[] pkgs = ctx.getPackageManager().getPackagesForUid(uid);
            if (pkgs != null) {
                for (String pkg : pkgs) {
                    if (("com.android.systemui".equals(pkg)
                            || "com.sec.android.app.launcher".equals(pkg)
                            || "com.samsung.android.honeyboard".equals(pkg))
                            && isSystemPackage(ctx, pkg)) {
                        return;
                    }
                }
            }
        }
        throw new SecurityException("Read access to DeX+ preferences is restricted to trusted host processes");
    }

    private void enforceLauncherOrSelf() {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid()) return;
        Context ctx = getContext();
        if (ctx != null) {
            String[] pkgs = ctx.getPackageManager().getPackagesForUid(uid);
            if (pkgs != null) {
                for (String pkg : pkgs) {
                    if ("com.sec.android.app.launcher".equals(pkg) && isSystemPackage(ctx, pkg)) {
                        return;
                    }
                }
            }
        }
        throw new SecurityException("Staging access restricted to One UI Home");
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        Context ctx = getContext();
        String path = uri != null ? uri.getPath() : null;
        if (ctx != null && path != null && path.startsWith("/apk/")) {
            enforceLauncherOrSelf();
            if (mode == null || (!"w".equals(mode) && !"wt".equals(mode))) {
                throw new SecurityException("Staging endpoint is write-only");
            }
            String tail = path.substring("/apk/".length());
            if (TextUtils.isEmpty(tail) || tail.contains("/")) {
                throw new FileNotFoundException("Invalid staged APK name");
            }
            String safeName = DesktopFileProvider.sanitizeName(tail);
            DesktopFileProvider.pruneOldStagedFiles(ctx, 1800_000L);
            File target = new File(DesktopFileProvider.getStageDir(ctx), safeName);
            return ParcelFileDescriptor.open(target,
                    ParcelFileDescriptor.MODE_CREATE
                            | ParcelFileDescriptor.MODE_WRITE_ONLY
                            | ParcelFileDescriptor.MODE_TRUNCATE);
        }
        return super.openFile(uri, mode);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        enforceTrustedReader();
        MatrixCursor cursor = new MatrixCursor(COLUMNS);
        if (getContext() == null) return cursor;
        SharedPreferences prefs = ModConfig.getLocalPrefs(getContext());
        Map<String, ?> all = prefs.getAll();
        if (all != null) {
            for (Map.Entry<String, ?> entry : all.entrySet()) {
                String k = entry.getKey();
                Object v = entry.getValue();
                if (k == null || v == null) continue;
                String type;
                if (v instanceof Boolean) {
                    type = "boolean";
                } else if (v instanceof Integer) {
                    type = "int";
                } else if (v instanceof Float) {
                    type = "float";
                } else {
                    type = "string";
                }
                cursor.addRow(new Object[]{k, type, String.valueOf(v)});
            }
        }
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        return "vnd.android.cursor.dir/vnd.udunus.dexplus.prefs";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        enforceSameUid();
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        enforceSameUid();
        if (getContext() == null) return 0;
        ModConfig.getLocalPrefs(getContext()).edit().clear().commit();
        try {
            getContext().getContentResolver().notifyChange(ModConfig.PREFS_URI, null);
        } catch (Throwable ignored) {}
        return 1;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        enforceSameUid();
        if (getContext() == null || values == null) return 0;
        SharedPreferences prefs = ModConfig.getLocalPrefs(getContext());
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : values.keySet()) {
            Object val = values.get(key);
            if (val instanceof Boolean) {
                editor.putBoolean(key, (Boolean) val);
            } else if (val instanceof Integer) {
                editor.putInt(key, (Integer) val);
            } else if (val instanceof Float) {
                editor.putFloat(key, (Float) val);
            } else if (val instanceof String) {
                editor.putString(key, (String) val);
            }
        }
        editor.commit();
        try {
            getContext().getContentResolver().notifyChange(ModConfig.PREFS_URI, null);
        } catch (Throwable ignored) {}
        return 1;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if ("set_desktop_free_placement".equals(method)) {
            enforceLauncherOrSelf();
            Context ctx = getContext();
            if (ctx != null && extras != null && extras.containsKey("enabled")) {
                boolean enabled = extras.getBoolean("enabled", true);
                boolean external = extras.getBoolean("external", false);
                String key = external
                        ? ModConfig.KEY_EXTERNAL_DESKTOP_FREE_PLACEMENT
                        : ModConfig.KEY_DESKTOP_FREE_PLACEMENT;
                final long token = Binder.clearCallingIdentity();
                try {
                    SharedPreferences prefs = ModConfig.getLocalPrefs(ctx);
                    prefs.edit().putBoolean(key, enabled).commit();
                    ModConfig.broadcastChanges(ctx, prefs);
                } finally {
                    Binder.restoreCallingIdentity(token);
                }
                Bundle res = new Bundle();
                res.putBoolean("enabled", enabled);
                return res;
            }
        } else if ("issue_apk_install_token".equals(method)) {
            enforceLauncherOrSelf();
            String rawName = extras != null ? extras.getString("staged_name") : arg;
            if (!TextUtils.isEmpty(rawName)) {
                pruneExpiredTokens();
                String safeName = DesktopFileProvider.sanitizeName(rawName);
                String installToken = UUID.randomUUID().toString();
                APK_TOKENS.put(installToken, new StagedApkToken(
                        safeName, SystemClock.uptimeMillis() + APK_TOKEN_TTL_MS));
                Bundle res = new Bundle();
                res.putString("token", installToken);
                res.putString("staged_name", safeName);
                return res;
            }
        }
        return super.call(method, arg, extras);
    }
}
