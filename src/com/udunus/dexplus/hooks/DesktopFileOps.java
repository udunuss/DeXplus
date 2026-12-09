package com.udunus.dexplus.hooks;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Environment;
import android.os.Process;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.webkit.MimeTypeMap;

import com.udunus.dexplus.util.ModConfig;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import de.robv.android.xposed.XposedBridge;

/**
 * Symlink-safe, canonically confined, atomic file and MediaStore utilities for the
 * DeX+ File-Based Desktop.
 */
final class DesktopFileOps {
    static final Object FILE_DESKTOP_IO_LOCK = new Object();

    private DesktopFileOps() {}

    static boolean isSymbolicLink(File file) {
        if (file == null) return false;
        try {
            return Files.isSymbolicLink(file.toPath());
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean deleteRecursive(File target) {
        if (target == null) return false;
        if (isSymbolicLink(target)) {
            return target.delete();
        }
        if (!target.exists()) return false;
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        return target.delete();
    }

    static boolean moveFileOrDirectory(File src, File dest) {
        if (src == null || dest == null || !src.exists()) return false;
        if (src.equals(dest)) return true;
        File destParent = dest.getParentFile();
        if (destParent != null && !destParent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            destParent.mkdirs();
        }
        // Two-step rename for case-only changes on case-insensitive / FUSE filesystems (e.g. a.txt -> A.txt)
        File srcParent = src.getParentFile();
        if (srcParent != null && destParent != null && srcParent.equals(destParent)
                && src.getName().equalsIgnoreCase(dest.getName())
                && !src.getName().equals(dest.getName())) {
            File temp = new File(srcParent, ".dexplus_ren_" + System.nanoTime());
            if (src.renameTo(temp)) {
                if (temp.renameTo(dest)) {
                    return true;
                }
                // Roll back if second step fails
                //noinspection ResultOfMethodCallIgnored
                temp.renameTo(src);
                return false;
            }
        }
        if (src.renameTo(dest)) {
            return true;
        }
        if (copyFileOrDirectory(src, dest)) {
            deleteRecursive(src);
            return true;
        }
        // Clean up any partial copy left behind on failure
        deleteRecursive(dest);
        return false;
    }

    static boolean copyFileOrDirectory(File src, File dest) {
        if (src == null || dest == null || !src.exists()) return false;
        if (isSymbolicLink(src)) {
            return false;
        }
        if (src.isDirectory()) {
            if (isSameOrSubDirectory(src, dest)) {
                return false;
            }
            if (!dest.exists() && !dest.mkdirs()) return false;
            File[] children = src.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (child == null || isSymbolicLink(child)) continue;
                    if (!copyFileOrDirectory(child, new File(dest, child.getName()))) {
                        return false;
                    }
                }
            }
            return true;
        }
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return true;
        } catch (Throwable t) {
            XposedBridge.log(ModConfig.TAG + ": copyFileOrDirectory error: " + t);
            //noinspection ResultOfMethodCallIgnored
            if (dest.exists()) dest.delete();
            return false;
        }
    }

    static int countRegularFiles(File dir, int limit) {
        if (dir == null || !dir.isDirectory() || isSymbolicLink(dir)) return 0;
        int count = 0;
        ArrayList<File> stack = new ArrayList<File>();
        stack.add(dir);
        while (!stack.isEmpty() && count < limit) {
            File cur = stack.remove(stack.size() - 1);
            File[] children = cur.listFiles();
            if (children == null) continue;
            for (File ch : children) {
                if (ch == null || isSymbolicLink(ch)) continue;
                if (ch.isDirectory()) {
                    stack.add(ch);
                } else {
                    count++;
                    if (count >= limit) break;
                }
            }
        }
        return count;
    }

    static boolean isSameOrSubDirectory(File ancestor, File target) {
        if (ancestor == null || target == null) return false;
        try {
            String ancPath = ancestor.getCanonicalPath();
            String tgtPath = target.getCanonicalPath();
            if (ancPath.equals(tgtPath)) return true;
            String prefix = ancPath.endsWith("/") ? ancPath : (ancPath + "/");
            return tgtPath.startsWith(prefix);
        } catch (Throwable ignored) {
            String ancPath = ancestor.getAbsolutePath();
            String tgtPath = target.getAbsolutePath();
            if (ancPath.equals(tgtPath)) return true;
            String prefix = ancPath.endsWith("/") ? ancPath : (ancPath + "/");
            return tgtPath.startsWith(prefix);
        }
    }

    static boolean isStrictChildOf(File candidate, File directory) {
        if (candidate == null || directory == null) return false;
        try {
            String dirCanon = directory.getCanonicalPath();
            String candCanon = candidate.getCanonicalPath();
            if (dirCanon.equals(candCanon)) return false;
            String prefix = dirCanon.endsWith("/") ? dirCanon : (dirCanon + "/");
            return candCanon.startsWith(prefix);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Ensures externally supplied local paths stay within shared external storage (/storage or primary ext). */
    static boolean isWithinSharedExternalStorage(File candidate) {
        if (candidate == null) return false;
        try {
            String canon = candidate.getCanonicalPath();
            File ext = Environment.getExternalStorageDirectory();
            if (ext != null) {
                String extCanon = ext.getCanonicalPath();
                String extPrefix = extCanon.endsWith("/") ? extCanon : (extCanon + "/");
                if (canon.equals(extCanon) || canon.startsWith(extPrefix)) {
                    return true;
                }
            }
            if (canon.startsWith("/storage/")) {
                return !canon.equals("/storage") && !canon.equals("/storage/");
            }
        } catch (Throwable ignored) {}
        return false;
    }

    static List<String> readLinesFile(File file) {
        synchronized (FILE_DESKTOP_IO_LOCK) {
            List<String> lines = new ArrayList<String>();
            if (file == null || !file.exists()) return lines;
            Set<String> seen = new LinkedHashSet<String>();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String trimmed = line.trim();
                    if (!trimmed.isEmpty() && seen.add(trimmed)) {
                        lines.add(trimmed);
                    }
                }
            } catch (Throwable ignored) {}
            return lines;
        }
    }

    static void writeLinesFile(File file, Iterable<String> lines) {
        if (file == null) return;
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            if (!TextUtils.isEmpty(line)) {
                sb.append(line).append('\n');
            }
        }
        atomicWriteUtf8(file, sb.toString());
    }

    static String readUtf8File(File file) {
        synchronized (FILE_DESKTOP_IO_LOCK) {
            if (file == null || !file.exists()) return "";
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(line);
                }
            } catch (Throwable ignored) {}
            return sb.toString();
        }
    }

    static boolean atomicWriteUtf8(File file, String content) {
        if (file == null) return false;
        synchronized (FILE_DESKTOP_IO_LOCK) {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            File tmp = new File(parent, "." + file.getName() + "." + Process.myPid() + ".tmp");
            try (BufferedWriter bw = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8))) {
                bw.write(content != null ? content : "");
                bw.flush();
            } catch (Throwable t) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return false;
            }
            if (tmp.renameTo(file)) {
                return true;
            }
            // Fallback for FUSE filesystems that reject rename-over-existing
            try (BufferedWriter bw = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8))) {
                bw.write(content != null ? content : "");
                bw.flush();
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return true;
            } catch (Throwable t) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return false;
            }
        }
    }

    static String sanitizeFileName(String name) {
        if (TextUtils.isEmpty(name)) return "Shortcut";
        String cleaned = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (cleaned.startsWith(".")) {
            cleaned = cleaned.substring(1).trim();
        }
        while (cleaned.endsWith(".")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        return cleaned.isEmpty() ? "Shortcut" : cleaned;
    }

    static boolean isValidUserFileName(String name) {
        if (TextUtils.isEmpty(name)) return false;
        if (".".equals(name) || "..".equals(name) || name.startsWith(".")) return false;
        if (name.endsWith(".")) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == '/' || c == '\\' || c == ':' || c == '*'
                    || c == '?' || c == '"' || c == '<' || c == '>' || c == '|') {
                return false;
            }
        }
        return true;
    }

    static File uniqueChildFile(File dir, String desiredName) {
        File candidate = new File(dir, desiredName);
        if (!candidate.exists()) return candidate;
        int dot = desiredName.lastIndexOf('.');
        String base = dot > 0 ? desiredName.substring(0, dot) : desiredName;
        String ext = dot > 0 ? desiredName.substring(dot) : "";
        for (int i = 2; i < 1000; i++) {
            candidate = new File(dir, base + " (" + i + ")" + ext);
            if (!candidate.exists()) return candidate;
        }
        return new File(dir, base + "_" + System.currentTimeMillis() + ext);
    }

    static String getFileExtension(String filename) {
        if (TextUtils.isEmpty(filename)) return "";
        int dot = filename.lastIndexOf('.');
        if (dot <= 0 || dot >= filename.length() - 1) return "";
        return filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    static String guessMimeType(String ext) {
        if (TextUtils.isEmpty(ext)) return "application/octet-stream";
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if (!TextUtils.isEmpty(mime)) return mime;
        if ("mkv".equals(ext) || "webm".equals(ext) || "avi".equals(ext) || "mov".equals(ext) || "mp4".equals(ext)) return "video/*";
        if ("jpg".equals(ext) || "jpeg".equals(ext) || "png".equals(ext) || "webp".equals(ext) || "gif".equals(ext)) return "image/*";
        if ("mp3".equals(ext) || "flac".equals(ext) || "wav".equals(ext) || "m4a".equals(ext) || "ogg".equals(ext)) return "audio/*";
        if ("md".equals(ext) || "log".equals(ext) || "json".equals(ext) || "ini".equals(ext) || "sh".equals(ext)
                || "py".equals(ext) || "java".equals(ext) || "kt".equals(ext) || "js".equals(ext) || "csv".equals(ext)) return "text/plain";
        if ("apk".equals(ext)) return "application/vnd.android.package-archive";
        if ("pdf".equals(ext)) return "application/pdf";
        if ("zip".equals(ext) || "rar".equals(ext) || "7z".equals(ext)) return "application/zip";
        return "application/octet-stream";
    }

    static String guessMimeTypeForDragFile(File file) {
        if (file == null || file.isDirectory()) return "application/octet-stream";
        String ext = getFileExtension(file.getName());
        if (!TextUtils.isEmpty(ext)) {
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (!TextUtils.isEmpty(mime) && !"text/vnd.android.intent".equalsIgnoreCase(mime)) {
                return mime;
            }
        }
        return "application/octet-stream";
    }

    static boolean isTextLikeFile(File f, String mime) {
        if (mime != null && mime.startsWith("text/")) return true;
        if (f == null) return false;
        String ext = getFileExtension(f.getName());
        return "txt".equals(ext) || "md".equals(ext) || "log".equals(ext) || "json".equals(ext)
                || "xml".equals(ext) || "ini".equals(ext) || "cfg".equals(ext) || "csv".equals(ext)
                || "sh".equals(ext) || "py".equals(ext) || "java".equals(ext) || "kt".equals(ext)
                || "js".equals(ext) || "yml".equals(ext) || "yaml".equals(ext);
    }

    static String formatByteSize(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    static void notifyMediaScannerPaths(Context context, List<String> paths) {
        if (context == null || paths == null || paths.isEmpty()) return;
        try {
            MediaScannerConnection.scanFile(
                    context.getApplicationContext(),
                    paths.toArray(new String[0]),
                    null,
                    null);
        } catch (Throwable ignored) {}
    }

    static Uri queryMediaStoreFileUri(Context ctx, File file) {
        if (ctx == null || file == null) return null;
        Uri table = MediaStore.Files.getContentUri("external");
        try (Cursor c = ctx.getContentResolver().query(
                table,
                new String[]{MediaStore.MediaColumns._ID},
                MediaStore.MediaColumns.DATA + "=?",
                new String[]{file.getAbsolutePath()},
                null)) {
            if (c != null && c.moveToFirst()) {
                long id = c.getLong(0);
                if (id >= 0L) {
                    return ContentUris.withAppendedId(table, id);
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    static Uri resolveContentUriForFile(Context ctx, File file, long scanTimeoutMs) {
        if (ctx == null || file == null || !file.exists()) return null;
        Uri existing = queryMediaStoreFileUri(ctx, file);
        if (existing != null) return existing;

        final Uri[] scannedHolder = new Uri[1];
        final CountDownLatch latch = new CountDownLatch(1);
        try {
            MediaScannerConnection.scanFile(
                    ctx.getApplicationContext(),
                    new String[]{file.getAbsolutePath()},
                    null,
                    new MediaScannerConnection.OnScanCompletedListener() {
                        @Override
                        public void onScanCompleted(String path, Uri uri) {
                            scannedHolder[0] = uri;
                            latch.countDown();
                        }
                    });
            latch.await(scanTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {}

        Uri scanned = scannedHolder[0];
        if (scanned != null && "media".equals(scanned.getAuthority())) {
            try {
                long id = ContentUris.parseId(scanned);
                if (id >= 0L) {
                    return ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), id);
                }
            } catch (Throwable ignored) {}
            return scanned;
        }
        if (scanned != null) return scanned;
        return queryMediaStoreFileUri(ctx, file);
    }
}
