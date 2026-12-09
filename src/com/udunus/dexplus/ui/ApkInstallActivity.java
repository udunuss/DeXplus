package com.udunus.dexplus.ui;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Display;
import android.widget.Toast;

import com.udunus.dexplus.util.DesktopFileProvider;
import com.udunus.dexplus.util.PrefsProvider;

import java.io.File;

/**
 * Translucent bridge activity that verifies a single-use staging token from PrefsProvider,
 * serves the staged APK via DesktopFileProvider, and launches Android's package installer
 * on the originating DeX display with temporary URI read permission.
 */
public class ApkInstallActivity extends Activity {
    public static final String EXTRA_STAGED_NAME = "staged_name";
    public static final String EXTRA_INSTALL_TOKEN = "install_token";
    public static final String EXTRA_LAUNCH_DISPLAY_ID = "launch_display_id";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent incoming = getIntent();
        String token = incoming != null ? incoming.getStringExtra(EXTRA_INSTALL_TOKEN) : null;
        String authorizedName = PrefsProvider.consumeApkInstallToken(token);
        if (TextUtils.isEmpty(authorizedName)) {
            finish();
            return;
        }

        String safeName = DesktopFileProvider.sanitizeName(authorizedName);
        File staged = new File(DesktopFileProvider.getStageDir(this), safeName);
        if (!staged.exists() || !staged.isFile()) {
            Toast.makeText(this, "APK file not found", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        int displayId = incoming.getIntExtra(EXTRA_LAUNCH_DISPLAY_ID, Display.INVALID_DISPLAY);
        if (displayId == Display.INVALID_DISPLAY) {
            try {
                Display d = getDisplay();
                if (d != null) displayId = d.getDisplayId();
            } catch (Throwable ignored) {}
        }
        Bundle launchOpts = buildDisplayOptions(displayId);

        try {
            if (!getPackageManager().canRequestPackageInstalls()) {
                Toast.makeText(this, "Allow 'Install unknown apps' for DeX+ to install APKs",
                        Toast.LENGTH_LONG).show();
                Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                perm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivitySafe(perm, launchOpts);
                finish();
                return;
            }
        } catch (Throwable ignored) {}

        Uri apkUri = DesktopFileProvider.buildUri(safeName);
        Intent viewIntent = new Intent(Intent.ACTION_VIEW);
        viewIntent.setDataAndType(apkUri, "application/vnd.android.package-archive");
        viewIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        try {
            startActivitySafe(viewIntent, launchOpts);
        } catch (ActivityNotFoundException firstErr) {
            @SuppressWarnings("deprecation")
            Intent installPkg = new Intent(Intent.ACTION_INSTALL_PACKAGE);
            installPkg.setData(apkUri);
            installPkg.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                startActivitySafe(installPkg, launchOpts);
            } catch (Throwable secondErr) {
                Toast.makeText(this, "No installer available for " + safeName, Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable err) {
            Toast.makeText(this, "Unable to open installer", Toast.LENGTH_SHORT).show();
        }
        finish();
    }

    private void startActivitySafe(Intent intent, Bundle opts) {
        if (opts != null) {
            startActivity(intent, opts);
        } else {
            startActivity(intent);
        }
    }

    private static Bundle buildDisplayOptions(int displayId) {
        if (displayId < Display.DEFAULT_DISPLAY) return null;
        try {
            ActivityOptions opts = ActivityOptions.makeBasic();
            opts.setLaunchDisplayId(displayId);
            return opts.toBundle();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
