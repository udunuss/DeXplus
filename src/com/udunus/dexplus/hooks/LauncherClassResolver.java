package com.udunus.dexplus.hooks;

import android.content.pm.ApplicationInfo;
import android.os.Process;

import com.udunus.dexplus.util.ModConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import de.robv.android.xposed.XposedBridge;

/**
 * Discovers obfuscated One UI Home class and method names at runtime by streaming the APK's
 * DEX files one at a time and matching stable unobfuscated superclasses, interfaces, and field types.
 *
 * <p>Prevents R8/ProGuard renaming across different One UI 8.5 devices or builds from breaking
 * hooks in {@link LauncherDexTaskbarHook} and {@link LauncherCustomDesktopHook}.
 */
public final class LauncherClassResolver {
    private static final String TAG = ModConfig.TAG;

    private static final int ACC_INTERFACE = 0x0200;

    private static final String T_HOME_VIEW =
            "Lcom/honeyspace/ui/honeypots/homescreen/presentation/HomeView;";
    private static final String T_ON_CONTEXT_CLICK =
            "Landroid/view/View$OnContextClickListener;";
    private static final String T_KEY_GESTURE_HANDLER =
            "Lcom/android/systemui/shared/launcher/InputManagerCompat$KeyGestureEventHandler;";
    private static final String T_TOUCH_CONTROLLER =
            "Lcom/honeyspace/common/interfaces/TouchController;";
    private static final String T_BASE_RESIZABLE_FRAME =
            "Lcom/honeyspace/common/resize/BaseResizableFrame;";
    private static final String T_HONEY_POT =
            "Lcom/honeyspace/common/entity/HoneyPot;";
    private static final String T_TASKBAR_CONFIG_HANDLER =
            "Lcom/honeyspace/ui/common/taskbar/TaskbarConfigurationHandler;";
    private static final String T_SUSPEND_LAMBDA =
            "Lkotlin/coroutines/jvm/internal/SuspendLambda;";
    private static final String T_VIEW_DATA_BINDING =
            "Landroidx/databinding/ViewDataBinding;";
    private static final String T_STATUS_PANEL_VM =
            "Lcom/honeyspace/ui/honeypots/taskbar/viewmodel/StatusPanelViewModel;";
    private static final String T_TASKBAR_VM =
            "Lcom/honeyspace/ui/honeypots/taskbar/viewmodel/TaskbarViewModel;";
    private static final String T_LOG_TAG =
            "Lcom/honeyspace/common/log/LogTag;";
    private static final String T_NOTIFICATION_DATA =
            "Lcom/honeyspace/ui/honeypots/dexpanel/notification/domain/model/NotificationData;";
    private static final String T_COPY_ON_WRITE_LIST =
            "Ljava/util/concurrent/CopyOnWriteArrayList;";
    private static final String T_HONEY_SHARED_DATA =
            "Lcom/honeyspace/sdk/HoneySharedData;";
    private static final String T_DESKTOP_SYSUI =
            "Lcom/honeyspace/common/dex/DesktopSysUi;";
    private static final String T_BATTERY_METER =
            "Lcom/honeyspace/ui/honeypots/taskbar/presentation/battery/BatteryMeterView;";
    private static final String T_DRAWABLE =
            "Landroid/graphics/drawable/Drawable;";
    private static final String T_WINDOW_MANAGER_LP =
            "Landroid/view/WindowManager$LayoutParams;";

    public static final class ResolvedClasses {
        public String homeContextClickClass;
        public String recentsProxyClass;
        public String keyGestureHandlerClass;
        public final Set<String> touchControllerClasses = new LinkedHashSet<String>();
        public String taskbarHoneyPotClass;
        public String taskbarPackagePrefix;
        public final List<String> taskbarPackageClasses = new ArrayList<String>();
        public final List<String> concreteTaskbarClasses = new ArrayList<String>();
        public final List<String> taskbarCoroutineClasses = new ArrayList<String>();
        public String statusPanelBindingClass;
        public final List<String> statusPanelBindingClasses = new ArrayList<String>();
        public String taskbarBindingClass;
        public final List<String> taskbarBindingClasses = new ArrayList<String>();
        public String notificationRepoClass;
        public String notificationCountMethod;
        public String notificationPublishMethod;
        public String dexPanelManagerClass;
        public String dexPanelEnumClass;
        public final List<String> dexPanelToggleMethods = new ArrayList<String>();
        public String batteryDrawableClass;
        public String batteryCoroutineClass;
        public final List<String> batteryCoroutineClasses = new ArrayList<String>();
        /** Specific discovered DeX UI class names (plus dedicated taskbar package prefix). */
        public final Set<String> dexUiClassNames = new LinkedHashSet<String>();
        public final Set<String> dexUiPackagePrefixes = new HashSet<String>();
        public volatile String[] dexUiPrefixArray;

        public String[] getDexUiPrefixArray() {
            String[] cached = dexUiPrefixArray;
            if (cached == null && !dexUiPackagePrefixes.isEmpty()) {
                cached = dexUiPackagePrefixes.toArray(new String[dexUiPackagePrefixes.size()]);
                dexUiPrefixArray = cached;
            }
            return cached;
        }

        public boolean isDexUiClassName(String className) {
            if (className == null) {
                return false;
            }
            if (dexUiClassNames.contains(className)) {
                return true;
            }
            int dollar = className.indexOf('$');
            if (dollar > 0 && dexUiClassNames.contains(className.substring(0, dollar))) {
                return true;
            }
            String[] prefixes = getDexUiPrefixArray();
            if (prefixes != null) {
                for (int i = 0; i < prefixes.length; i++) {
                    if (className.startsWith(prefixes[i])) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    private static final int CACHE_VERSION = 3;
    private static final String MODULE_STAMP = "1.3.3-r1";
    private static final String CACHE_FILE_NAME = "dexplus_class_cache_v2.json";

    private static volatile ResolvedClasses sCached;
    private static volatile String sCachedFingerprint;

    private LauncherClassResolver() {}

    public static ResolvedClasses resolve(ApplicationInfo appInfo) {
        List<String> apkPaths = collectApkPaths(appInfo);
        String fingerprint = buildApkFingerprint(apkPaths);
        ResolvedClasses existing = sCached;
        if (existing != null && (fingerprint.isEmpty() || fingerprint.equals(sCachedFingerprint))) {
            return existing;
        }
        synchronized (LauncherClassResolver.class) {
            if (sCached != null && (fingerprint.isEmpty() || fingerprint.equals(sCachedFingerprint))) {
                return sCached;
            }
            File cacheFile = resolveCacheFile(appInfo);
            if (!fingerprint.isEmpty() && cacheFile != null) {
                long cacheStartNs = System.nanoTime();
                ResolvedClasses disk = loadFromDiskCache(cacheFile, fingerprint);
                if (disk != null) {
                    long elapsedMs = (System.nanoTime() - cacheStartNs) / 1_000_000L;
                    XposedBridge.log(TAG + ": launcher class cache hit in " + elapsedMs + "ms"
                            + " (taskbarPkg=" + disk.taskbarPackagePrefix
                            + ", panelMgr=" + disk.dexPanelManagerClass + ")");
                    sCachedFingerprint = fingerprint;
                    sCached = disk;
                    return disk;
                }
            }
            ResolvedClasses result = new ResolvedClasses();
            if (!apkPaths.isEmpty()) {
                long startNs = System.nanoTime();
                try {
                    scanApks(apkPaths, result);
                    result.getDexUiPrefixArray();
                    if (cacheFile != null && isCacheable(result)) {
                        saveToDiskCache(cacheFile, fingerprint, result);
                    }
                } catch (Throwable error) {
                    XposedBridge.log(TAG + ": launcher DEX scan failed: " + error);
                }
                long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
                XposedBridge.log(TAG + ": launcher DEX resolver finished in " + elapsedMs + "ms"
                        + " (taskbarPkg=" + result.taskbarPackagePrefix
                        + ", concrete=" + result.concreteTaskbarClasses.size()
                        + ", statusBinding=" + result.statusPanelBindingClass
                        + ", panelMgr=" + result.dexPanelManagerClass + ")");
            }
            sCachedFingerprint = fingerprint;
            sCached = result;
            return result;
        }
    }

    private static List<String> collectApkPaths(ApplicationInfo appInfo) {
        LinkedHashSet<String> set = new LinkedHashSet<String>();
        if (appInfo != null) {
            if (appInfo.sourceDir != null && !appInfo.sourceDir.isEmpty()) {
                set.add(appInfo.sourceDir);
            }
            if (appInfo.splitSourceDirs != null) {
                for (int i = 0; i < appInfo.splitSourceDirs.length; i++) {
                    String split = appInfo.splitSourceDirs[i];
                    if (split != null && !split.isEmpty()) {
                        set.add(split);
                    }
                }
            }
        }
        return new ArrayList<String>(set);
    }

    private static String buildApkFingerprint(List<String> apkPaths) {
        if (apkPaths == null || apkPaths.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < apkPaths.size(); i++) {
            String path = apkPaths.get(i);
            File f = new File(path);
            long mtime = f.lastModified();
            long len = f.length();
            if (mtime <= 0L || len <= 0L) {
                continue;
            }
            if (sb.length() > 0) sb.append('|');
            sb.append(path).append(':').append(mtime).append(':').append(len);
        }
        return sb.toString();
    }

    private static boolean isCacheable(ResolvedClasses res) {
        return res != null
                && !res.taskbarPackageClasses.isEmpty()
                && res.taskbarHoneyPotClass != null
                && res.dexPanelManagerClass != null;
    }

    private static File resolveCacheFile(ApplicationInfo appInfo) {
        if (appInfo == null) return null;
        String[] candidates = new String[] { appInfo.dataDir, appInfo.deviceProtectedDataDir };
        for (int i = 0; i < candidates.length; i++) {
            String base = candidates[i];
            if (base == null || base.isEmpty()) continue;
            File baseDir = new File(base);
            if (!baseDir.exists() || !baseDir.canWrite()) continue;
            File cacheDir = new File(baseDir, "cache");
            if (!cacheDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                cacheDir.mkdirs();
            }
            if (cacheDir.isDirectory() && cacheDir.canWrite()) {
                return new File(cacheDir, CACHE_FILE_NAME);
            }
        }
        return null;
    }

    private static ResolvedClasses loadFromDiskCache(File cacheFile, String fingerprint) {
        if (cacheFile == null || !cacheFile.isFile()) return null;
        try {
            long size = cacheFile.length();
            if (size <= 0L || size > 2_097_152L) return null;
            byte[] buf = new byte[(int) size];
            int pos = 0;
            FileInputStream in = new FileInputStream(cacheFile);
            try {
                while (pos < buf.length) {
                    int n = in.read(buf, pos, buf.length - pos);
                    if (n < 0) break;
                    pos += n;
                }
            } finally {
                in.close();
            }
            JSONObject json = new JSONObject(new String(buf, 0, pos, StandardCharsets.UTF_8));
            if (json.optInt("version", -1) != CACHE_VERSION) return null;
            if (!MODULE_STAMP.equals(json.optString("moduleStamp", ""))) return null;
            if (!fingerprint.equals(json.optString("fingerprint", ""))) return null;

            ResolvedClasses out = new ResolvedClasses();
            out.recentsProxyClass = emptyToNull(json.optString("recentsProxyClass", null));
            out.homeContextClickClass = emptyToNull(json.optString("homeContextClickClass", null));
            out.keyGestureHandlerClass = emptyToNull(json.optString("keyGestureHandlerClass", null));
            readStringCollection(json.optJSONArray("touchControllerClasses"), out.touchControllerClasses);
            out.taskbarHoneyPotClass = emptyToNull(json.optString("taskbarHoneyPotClass", null));
            out.taskbarPackagePrefix = emptyToNull(json.optString("taskbarPackagePrefix", null));
            readStringCollection(json.optJSONArray("taskbarPackageClasses"), out.taskbarPackageClasses);
            readStringCollection(json.optJSONArray("concreteTaskbarClasses"), out.concreteTaskbarClasses);
            readStringCollection(json.optJSONArray("taskbarCoroutineClasses"), out.taskbarCoroutineClasses);
            out.statusPanelBindingClass = emptyToNull(json.optString("statusPanelBindingClass", null));
            readStringCollection(json.optJSONArray("statusPanelBindingClasses"), out.statusPanelBindingClasses);
            out.taskbarBindingClass = emptyToNull(json.optString("taskbarBindingClass", null));
            readStringCollection(json.optJSONArray("taskbarBindingClasses"), out.taskbarBindingClasses);
            out.notificationRepoClass = emptyToNull(json.optString("notificationRepoClass", null));
            out.notificationCountMethod = emptyToNull(json.optString("notificationCountMethod", null));
            out.notificationPublishMethod = emptyToNull(json.optString("notificationPublishMethod", null));
            out.dexPanelManagerClass = emptyToNull(json.optString("dexPanelManagerClass", null));
            out.dexPanelEnumClass = emptyToNull(json.optString("dexPanelEnumClass", null));
            readStringCollection(json.optJSONArray("dexPanelToggleMethods"), out.dexPanelToggleMethods);
            out.batteryDrawableClass = emptyToNull(json.optString("batteryDrawableClass", null));
            out.batteryCoroutineClass = emptyToNull(json.optString("batteryCoroutineClass", null));
            readStringCollection(json.optJSONArray("batteryCoroutineClasses"), out.batteryCoroutineClasses);
            readStringCollection(json.optJSONArray("dexUiClassNames"), out.dexUiClassNames);
            readStringCollection(json.optJSONArray("dexUiPackagePrefixes"), out.dexUiPackagePrefixes);
            out.getDexUiPrefixArray();
            if (!isCacheable(out)) return null;
            return out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void saveToDiskCache(File cacheFile, String fingerprint, ResolvedClasses res) {
        try {
            JSONObject json = new JSONObject();
            json.put("version", CACHE_VERSION);
            json.put("moduleStamp", MODULE_STAMP);
            json.put("fingerprint", fingerprint);
            json.put("recentsProxyClass", res.recentsProxyClass);
            json.put("homeContextClickClass", res.homeContextClickClass);
            json.put("keyGestureHandlerClass", res.keyGestureHandlerClass);
            json.put("touchControllerClasses", new JSONArray(res.touchControllerClasses));
            json.put("taskbarHoneyPotClass", res.taskbarHoneyPotClass);
            json.put("taskbarPackagePrefix", res.taskbarPackagePrefix);
            json.put("taskbarPackageClasses", new JSONArray(res.taskbarPackageClasses));
            json.put("concreteTaskbarClasses", new JSONArray(res.concreteTaskbarClasses));
            json.put("taskbarCoroutineClasses", new JSONArray(res.taskbarCoroutineClasses));
            json.put("statusPanelBindingClass", res.statusPanelBindingClass);
            json.put("statusPanelBindingClasses", new JSONArray(res.statusPanelBindingClasses));
            json.put("taskbarBindingClass", res.taskbarBindingClass);
            json.put("taskbarBindingClasses", new JSONArray(res.taskbarBindingClasses));
            json.put("notificationRepoClass", res.notificationRepoClass);
            json.put("notificationCountMethod", res.notificationCountMethod);
            json.put("notificationPublishMethod", res.notificationPublishMethod);
            json.put("dexPanelManagerClass", res.dexPanelManagerClass);
            json.put("dexPanelEnumClass", res.dexPanelEnumClass);
            json.put("dexPanelToggleMethods", new JSONArray(res.dexPanelToggleMethods));
            json.put("batteryDrawableClass", res.batteryDrawableClass);
            json.put("batteryCoroutineClass", res.batteryCoroutineClass);
            json.put("batteryCoroutineClasses", new JSONArray(res.batteryCoroutineClasses));
            json.put("dexUiClassNames", new JSONArray(res.dexUiClassNames));
            json.put("dexUiPackagePrefixes", new JSONArray(res.dexUiPackagePrefixes));

            File tmp = new File(cacheFile.getParentFile(),
                    CACHE_FILE_NAME + "." + Process.myPid() + ".tmp");
            byte[] payload = json.toString().getBytes(StandardCharsets.UTF_8);
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(payload);
            } finally {
                out.close();
            }
            if (!tmp.renameTo(cacheFile)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Throwable ignored) {}
    }

    private static String emptyToNull(String s) {
        return (s == null || s.isEmpty() || "null".equals(s)) ? null : s;
    }

    private static void readStringCollection(JSONArray arr, java.util.Collection<String> dest) {
        if (arr == null || dest == null) return;
        for (int i = 0; i < arr.length(); i++) {
            String s = arr.optString(i, null);
            if (s != null && !s.isEmpty()) {
                dest.add(s);
            }
        }
    }

    public static ResolvedClasses getCached() {
        return sCached;
    }

    /**
     * Streams each DEX entry from all APK paths one at a time so peak memory stays bounded
     * to a single DEX buffer rather than retaining all classes*.dex simultaneously.
     */
    private static void scanApks(List<String> apkPaths, ResolvedClasses out) throws Exception {
        Set<String> touchBases = new LinkedHashSet<String>();
        Set<String> enumDescs = new HashSet<String>();
        Set<String> statusBindingBases = new LinkedHashSet<String>();
        Set<String> taskbarBindingBases = new LinkedHashSet<String>();
        Set<String> batteryFieldCandidates = new LinkedHashSet<String>();
        Set<String> dexPanelBaseDescs = new LinkedHashSet<String>();
        List<DexClassCandidate> dexPanelCandidates = new ArrayList<DexClassCandidate>();
        List<DexClassCandidate> notifRepoCandidates = new ArrayList<DexClassCandidate>();
        Map<String, String> superMap = new HashMap<String, String>(8192);
        List<SuspendLambdaSummary> suspendLambdas = new ArrayList<SuspendLambdaSummary>(256);
        String taskbarHoneyPotDesc = null;
        String taskbarPkgDescPrefix = null;

        // Pass 1: stream each DEX file and extract lightweight class metadata.
        for (int a = 0; a < apkPaths.size(); a++) {
            ZipFile zip = new ZipFile(apkPaths.get(a));
            try {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (!name.startsWith("classes") || !name.endsWith(".dex") || name.indexOf('/') >= 0) {
                        continue;
                    }
                    DexImage dex = DexImage.parse(readEntry(zip, entry));
                    if (dex == null) {
                        continue;
                    }
                    for (int i = 0; i < dex.classDefsSize; i++) {
                        int base = dex.classDefsOff + i * 32;
                        if (base + 32 > dex.data.length) break;
                        int classIdx = dex.buf.getInt(base);
                        int accessFlags = dex.buf.getInt(base + 4);
                        int superIdx = dex.buf.getInt(base + 8);
                        int ifacesOff = dex.buf.getInt(base + 12);
                        int classDataOff = dex.buf.getInt(base + 24);

                        String clsDesc = dex.getType(classIdx);
                        if (clsDesc == null) continue;
                        String superDesc = superIdx == -1 ? null : dex.getType(superIdx);
                        if (superDesc != null) {
                            superMap.put(clsDesc, superDesc);
                        }
                        if ("Ljava/lang/Enum;".equals(superDesc)) {
                            enumDescs.add(clsDesc);
                        }

                        if (isConcreteUnobfuscatedTaskbarClass(clsDesc, accessFlags)) {
                            out.concreteTaskbarClasses.add(descriptorToClassName(clsDesc));
                        }

                        boolean implContextClick = false;
                        boolean implKeyGesture = false;
                        boolean implTouchCtrl = false;
                        boolean implTaskbarCfg = false;
                        boolean implLogTag = false;
                        if (ifacesOff > 0 && ifacesOff + 4 <= dex.data.length) {
                            int cnt = dex.buf.getInt(ifacesOff);
                            if (cnt > 0 && ifacesOff + 4 + cnt * 2 <= dex.data.length) {
                                for (int k = 0; k < cnt; k++) {
                                    int tid = dex.buf.getShort(ifacesOff + 4 + k * 2) & 0xFFFF;
                                    String iface = dex.getType(tid);
                                    if (T_ON_CONTEXT_CLICK.equals(iface)) {
                                        implContextClick = true;
                                    } else if (T_KEY_GESTURE_HANDLER.equals(iface)) {
                                        implKeyGesture = true;
                                    } else if (T_TOUCH_CONTROLLER.equals(iface)) {
                                        implTouchCtrl = true;
                                    } else if (T_TASKBAR_CONFIG_HANDLER.equals(iface)) {
                                        implTaskbarCfg = true;
                                    } else if (T_LOG_TAG.equals(iface)) {
                                        implLogTag = true;
                                    }
                                }
                            }
                        }

                        if (implKeyGesture && out.keyGestureHandlerClass == null) {
                            out.keyGestureHandlerClass = descriptorToClassName(clsDesc);
                        }
                        if (implTouchCtrl && !T_BASE_RESIZABLE_FRAME.equals(clsDesc)) {
                            touchBases.add(clsDesc);
                            out.touchControllerClasses.add(descriptorToClassName(clsDesc));
                        }
                        if (implTaskbarCfg && T_HONEY_POT.equals(superDesc) && out.taskbarHoneyPotClass == null) {
                            taskbarHoneyPotDesc = clsDesc;
                            out.taskbarHoneyPotClass = descriptorToClassName(clsDesc);
                            int slash = clsDesc.lastIndexOf('/');
                            if (slash > 1) {
                                taskbarPkgDescPrefix = clsDesc.substring(0, slash + 1);
                                out.taskbarPackagePrefix = packagePrefixFromDescriptor(clsDesc);
                                if (out.taskbarPackagePrefix != null) {
                                    out.dexUiPackagePrefixes.add(out.taskbarPackagePrefix);
                                }
                            }
                        }

                        if (classDataOff <= 0 || classDataOff >= dex.data.length) {
                            continue;
                        }

                        if (clsDesc.startsWith("Lcom/android/wm/shell/recents/")
                                && (accessFlags & ACC_INTERFACE) == 0) {
                            ClassMembers candidate = dex.readMembers(classDataOff);
                            if (candidate.hasFieldType("Landroid/os/IBinder;")) {
                                for (MethodSig method : candidate.methods) {
                                    if (method.params.length >= 3
                                            && "Landroid/app/PendingIntent;".equals(method.params[0])
                                            && "Landroid/content/Intent;".equals(method.params[1])
                                            && "Landroid/os/Bundle;".equals(method.params[2])) {
                                        out.recentsProxyClass = descriptorToClassName(clsDesc);
                                        break;
                                    }
                                }
                            }
                        }

                        boolean isViewBindingBase = T_VIEW_DATA_BINDING.equals(superDesc);
                        boolean isBatteryMeter = T_BATTERY_METER.equals(clsDesc);
                        boolean isSuspendLambda = T_SUSPEND_LAMBDA.equals(superDesc);
                        boolean isHoneyPotSub = T_HONEY_POT.equals(superDesc);

                        if (!(implContextClick || (implLogTag && !clsDesc.startsWith("Lcom/honeyspace/"))
                                || isViewBindingBase || isBatteryMeter || isSuspendLambda || isHoneyPotSub)) {
                            continue;
                        }

                        ClassMembers members = dex.readMembers(classDataOff);
                        if (isHoneyPotSub && members.hasFieldType(T_WINDOW_MANAGER_LP)) {
                            dexPanelBaseDescs.add(clsDesc);
                            out.dexUiClassNames.add(descriptorToClassName(clsDesc));
                        }
                        if (implContextClick && out.homeContextClickClass == null
                                && members.hasFieldType(T_HOME_VIEW)) {
                            out.homeContextClickClass = descriptorToClassName(clsDesc);
                        }

                        if (isViewBindingBase) {
                            if (members.hasFieldType(T_STATUS_PANEL_VM)) {
                                statusBindingBases.add(clsDesc);
                                if (members.hasMethod("_internalCallbackOnClick")) {
                                    addUnique(out.statusPanelBindingClasses, descriptorToClassName(clsDesc));
                                    out.dexUiClassNames.add(descriptorToClassName(clsDesc));
                                }
                            }
                            if (members.hasFieldType(T_TASKBAR_VM)) {
                                taskbarBindingBases.add(clsDesc);
                                if (members.hasMethod("_internalCallbackOnClick")) {
                                    addUnique(out.taskbarBindingClasses, descriptorToClassName(clsDesc));
                                    out.dexUiClassNames.add(descriptorToClassName(clsDesc));
                                }
                            }
                        }

                        if (implLogTag && !clsDesc.startsWith("Lcom/honeyspace/")) {
                            if (members.hasFieldType(T_NOTIFICATION_DATA)
                                    && members.hasFieldType(T_COPY_ON_WRITE_LIST)
                                    && members.hasFieldType(T_HONEY_SHARED_DATA)) {
                                notifRepoCandidates.add(new DexClassCandidate(clsDesc, members));
                            }
                            if (members.hasFieldType(T_DESKTOP_SYSUI)
                                    && members.hasFieldType("Ljava/util/Map;")
                                    && members.hasFieldType("Ljava/util/LinkedHashMap;")) {
                                dexPanelCandidates.add(new DexClassCandidate(clsDesc, members));
                            }
                        }

                        if (isBatteryMeter) {
                            for (String fType : members.fieldTypes) {
                                if (fType.startsWith("L") && !fType.startsWith("Landroid/")
                                        && !fType.startsWith("Ljava/")) {
                                    batteryFieldCandidates.add(fType);
                                }
                            }
                        }

                        if (isSuspendLambda) {
                            String clsName = descriptorToClassName(clsDesc);
                            if (members.hasFieldType(T_BATTERY_METER)) {
                                addUnique(out.batteryCoroutineClasses, clsName);
                                out.dexUiClassNames.add(clsName);
                            }
                            if (members.hasFieldType(T_STATUS_PANEL_VM) || members.hasFieldType(T_TASKBAR_VM)) {
                                out.dexUiClassNames.add(clsName);
                            }
                            if (!members.fieldTypes.isEmpty()) {
                                suspendLambdas.add(new SuspendLambdaSummary(clsDesc, members.fieldTypes));
                            }
                        }
                    }
                    // dex goes out of scope here so its byte[] can be GC'd before the next DEX.
                }
            } finally {
                zip.close();
            }
        }

        // In-memory resolution using superMap + suspendLambdas (no extra DEX reads required).
        if (taskbarPkgDescPrefix != null) {
            for (String clsDesc : superMap.keySet()) {
                if (clsDesc.startsWith(taskbarPkgDescPrefix)) {
                    String clsName = descriptorToClassName(clsDesc);
                    out.taskbarPackageClasses.add(clsName);
                    out.dexUiClassNames.add(clsName);
                }
            }
            if (taskbarHoneyPotDesc != null) {
                for (int i = 0; i < suspendLambdas.size(); i++) {
                    SuspendLambdaSummary sl = suspendLambdas.get(i);
                    if (sl.clsDesc.startsWith(taskbarPkgDescPrefix)
                            && sl.fieldTypes.contains(taskbarHoneyPotDesc)) {
                        addUnique(out.taskbarCoroutineClasses, descriptorToClassName(sl.clsDesc));
                    }
                }
            }
        }

        // Resolve batteryDrawableClass across arbitrary Drawable inheritance depth.
        for (String fType : batteryFieldCandidates) {
            if (isSubclassOf(fType, T_DRAWABLE, superMap)) {
                out.batteryDrawableClass = descriptorToClassName(fType);
                out.dexUiClassNames.add(out.batteryDrawableClass);
                break;
            }
        }

        // Resolve all DeX panel HoneyPot subclasses (heads-up notifications, notification shade,
        // quick settings, volume, calendar, action center) and their coroutines.
        if (!dexPanelBaseDescs.isEmpty()) {
            Set<String> panelClasses = new LinkedHashSet<String>(dexPanelBaseDescs);
            for (String clsDesc : superMap.keySet()) {
                for (String baseDesc : dexPanelBaseDescs) {
                    if (isSubclassOf(clsDesc, baseDesc, superMap)) {
                        panelClasses.add(clsDesc);
                        out.dexUiClassNames.add(descriptorToClassName(clsDesc));
                        break;
                    }
                }
            }
            for (int i = 0; i < suspendLambdas.size(); i++) {
                SuspendLambdaSummary sl = suspendLambdas.get(i);
                for (String ft : sl.fieldTypes) {
                    if (panelClasses.contains(ft)) {
                        out.dexUiClassNames.add(descriptorToClassName(sl.clsDesc));
                        break;
                    }
                }
            }
        }

        // Resolve 2-hop and 3-hop TouchController subclasses in memory.
        if (!touchBases.isEmpty()) {
            Set<String> level1 = new HashSet<String>(touchBases);
            Set<String> level2 = new HashSet<String>();
            for (Map.Entry<String, String> entry : superMap.entrySet()) {
                if (level1.contains(entry.getValue())) {
                    level2.add(entry.getKey());
                    out.touchControllerClasses.add(descriptorToClassName(entry.getKey()));
                }
            }
            if (!level2.isEmpty()) {
                for (Map.Entry<String, String> entry : superMap.entrySet()) {
                    if (level2.contains(entry.getValue())) {
                        out.touchControllerClasses.add(descriptorToClassName(entry.getKey()));
                    }
                }
            }
        }

        // Resolve BindingImpl subclasses if base ViewDataBinding didn't directly carry _internalCallbackOnClick.
        Set<String> bindingSubclassesToInspect = new HashSet<String>();
        for (Map.Entry<String, String> entry : superMap.entrySet()) {
            String sup = entry.getValue();
            if (statusBindingBases.contains(sup) || taskbarBindingBases.contains(sup)) {
                bindingSubclassesToInspect.add(entry.getKey());
            }
        }
        if (!bindingSubclassesToInspect.isEmpty()) {
            for (int a = 0; a < apkPaths.size(); a++) {
                ZipFile zip = new ZipFile(apkPaths.get(a));
                try {
                    Enumeration<? extends ZipEntry> entries = zip.entries();
                    while (entries.hasMoreElements()) {
                        ZipEntry entry = entries.nextElement();
                        String name = entry.getName();
                        if (!name.startsWith("classes") || !name.endsWith(".dex") || name.indexOf('/') >= 0) {
                            continue;
                        }
                        DexImage dex = DexImage.parse(readEntry(zip, entry));
                        if (dex == null) continue;
                        for (int i = 0; i < dex.classDefsSize; i++) {
                            int base = dex.classDefsOff + i * 32;
                            if (base + 32 > dex.data.length) break;
                            int classIdx = dex.buf.getInt(base);
                            String clsDesc = dex.getType(classIdx);
                            if (!bindingSubclassesToInspect.contains(clsDesc)) continue;
                            int classDataOff = dex.buf.getInt(base + 24);
                            if (classDataOff <= 0 || classDataOff >= dex.data.length) continue;
                            ClassMembers members = dex.readMembers(classDataOff);
                            if (!members.hasMethod("_internalCallbackOnClick")) continue;
                            String sup = superMap.get(clsDesc);
                            String clsName = descriptorToClassName(clsDesc);
                            if (statusBindingBases.contains(sup)) {
                                addUnique(out.statusPanelBindingClasses, clsName);
                                out.dexUiClassNames.add(clsName);
                            }
                            if (taskbarBindingBases.contains(sup)) {
                                addUnique(out.taskbarBindingClasses, clsName);
                                out.dexUiClassNames.add(clsName);
                            }
                        }
                    }
                } finally {
                    zip.close();
                }
            }
        }

        if (!out.statusPanelBindingClasses.isEmpty()) {
            out.statusPanelBindingClass = out.statusPanelBindingClasses.get(0);
        }
        if (!out.taskbarBindingClasses.isEmpty()) {
            out.taskbarBindingClass = out.taskbarBindingClasses.get(0);
        }
        if (!out.batteryCoroutineClasses.isEmpty()) {
            out.batteryCoroutineClass = out.batteryCoroutineClasses.get(0);
        }

        // Resolve notificationRepoClass & notificationPublishMethod AFTER Pass 1 using enumDescs.
        for (int i = 0; i < notifRepoCandidates.size(); i++) {
            DexClassCandidate cand = notifRepoCandidates.get(i);
            String countMethod = null;
            String publishMethod = null;
            for (MethodSig m : cand.members.methods) {
                if (m.params.length == 1 && "V".equals(m.ret)) {
                    if ("Ljava/util/List;".equals(m.params[0]) && countMethod == null) {
                        countMethod = m.name;
                    } else if (enumDescs.contains(m.params[0]) && publishMethod == null) {
                        publishMethod = m.name;
                    }
                }
            }
            if (out.notificationRepoClass == null || (countMethod != null && publishMethod != null)) {
                out.notificationRepoClass = descriptorToClassName(cand.clsDesc);
                out.notificationCountMethod = countMethod;
                out.notificationPublishMethod = publishMethod;
                out.dexUiClassNames.add(out.notificationRepoClass);
                if (countMethod != null && publishMethod != null) {
                    break;
                }
            }
        }

        // Resolve dexPanelManagerClass and its Enum parameter type after enumDescs is complete.
        for (DexClassCandidate cand : dexPanelCandidates) {
            String foundEnumDesc = null;
            for (MethodSig m : cand.members.methods) {
                if (m.params.length == 1 && "V".equals(m.ret) && enumDescs.contains(m.params[0])) {
                    foundEnumDesc = m.params[0];
                    break;
                }
            }
            if (foundEnumDesc != null || out.dexPanelManagerClass == null) {
                out.dexPanelManagerClass = descriptorToClassName(cand.clsDesc);
                out.dexUiClassNames.add(out.dexPanelManagerClass);
                if (foundEnumDesc != null) {
                    out.dexPanelEnumClass = descriptorToClassName(foundEnumDesc);
                    out.dexPanelToggleMethods.clear();
                    for (MethodSig m : cand.members.methods) {
                        if (m.params.length == 1 && "V".equals(m.ret) && foundEnumDesc.equals(m.params[0])) {
                            addUnique(out.dexPanelToggleMethods, m.name);
                        }
                    }
                    break;
                }
            }
        }
    }

    private static boolean isConcreteUnobfuscatedTaskbarClass(String clsDesc, int accessFlags) {
        if ((accessFlags & ACC_INTERFACE) != 0) {
            return false;
        }
        boolean inScope = clsDesc.startsWith("Lcom/honeyspace/ui/common/taskbar/")
                || clsDesc.startsWith("Lcom/honeyspace/ui/honeypots/taskbar/")
                || clsDesc.startsWith("Lcom/honeyspace/common/dex/");
        if (!inScope) {
            return false;
        }
        if (clsDesc.endsWith("_Factory;")
                || clsDesc.endsWith("_MembersInjector;")
                || clsDesc.endsWith("Module;")
                || clsDesc.endsWith("$WhenMappings;")
                || clsDesc.endsWith("/DataBinderMapperImpl;")
                || clsDesc.contains("SALoggingHelper")) {
            return false;
        }
        return true;
    }

    private static boolean isSubclassOf(String clsDesc, String targetSuper, Map<String, String> superMap) {
        String cur = clsDesc;
        for (int depth = 0; cur != null && depth < 12; depth++) {
            String sup = superMap.get(cur);
            if (targetSuper.equals(sup)) {
                return true;
            }
            cur = sup;
        }
        return false;
    }

    private static void addUnique(List<String> list, String value) {
        if (value != null && !list.contains(value)) {
            list.add(value);
        }
    }

    private static String packagePrefixFromDescriptor(String descriptor) {
        if (descriptor == null || !descriptor.startsWith("L")) return null;
        int slash = descriptor.lastIndexOf('/');
        if (slash <= 1) return null;
        return descriptor.substring(1, slash).replace('/', '.') + ".";
    }

    private static String descriptorToClassName(String descriptor) {
        if (descriptor == null) return null;
        if (descriptor.startsWith("L") && descriptor.endsWith(";")) {
            return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
        }
        return descriptor;
    }

    private static byte[] readEntry(ZipFile zip, ZipEntry entry) throws Exception {
        long size = entry.getSize();
        InputStream in = zip.getInputStream(entry);
        try {
            if (size > 0 && size < 32_000_000) {
                int len = (int) size;
                byte[] exact = new byte[len];
                int pos = 0;
                while (pos < len) {
                    int n = in.read(exact, pos, len - pos);
                    if (n < 0) break;
                    pos += n;
                }
                if (pos == len) {
                    return exact;
                }
                byte[] trimmed = new byte[pos];
                System.arraycopy(exact, 0, trimmed, 0, pos);
                return trimmed;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private static final class SuspendLambdaSummary {
        final String clsDesc;
        final Set<String> fieldTypes;

        SuspendLambdaSummary(String clsDesc, Set<String> fieldTypes) {
            this.clsDesc = clsDesc;
            this.fieldTypes = fieldTypes;
        }
    }

    private static final class DexClassCandidate {
        final String clsDesc;
        final ClassMembers members;

        DexClassCandidate(String clsDesc, ClassMembers members) {
            this.clsDesc = clsDesc;
            this.members = members;
        }
    }

    private static final class MethodSig {
        final String name;
        final String[] params;
        final String ret;

        MethodSig(String name, String[] params, String ret) {
            this.name = name;
            this.params = params;
            this.ret = ret;
        }
    }

    private static final class ClassMembers {
        final Set<String> fieldTypes = new LinkedHashSet<String>();
        final List<MethodSig> methods = new ArrayList<MethodSig>();

        boolean hasFieldType(String typeDesc) {
            return fieldTypes.contains(typeDesc);
        }

        boolean hasMethod(String name) {
            for (MethodSig m : methods) {
                if (name.equals(m.name)) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final class DexImage {
        final byte[] data;
        final ByteBuffer buf;
        final int stringIdsSize;
        final int stringIdsOff;
        final int typeIdsSize;
        final int typeIdsOff;
        final int protoIdsOff;
        final int fieldIdsOff;
        final int methodIdsOff;
        final int classDefsSize;
        final int classDefsOff;
        final String[] typeCache;

        private DexImage(byte[] data, ByteBuffer buf,
                         int stringIdsSize, int stringIdsOff,
                         int typeIdsSize, int typeIdsOff,
                         int protoIdsOff, int fieldIdsOff, int methodIdsOff,
                         int classDefsSize, int classDefsOff) {
            this.data = data;
            this.buf = buf;
            this.stringIdsSize = stringIdsSize;
            this.stringIdsOff = stringIdsOff;
            this.typeIdsSize = typeIdsSize;
            this.typeIdsOff = typeIdsOff;
            this.protoIdsOff = protoIdsOff;
            this.fieldIdsOff = fieldIdsOff;
            this.methodIdsOff = methodIdsOff;
            this.classDefsSize = classDefsSize;
            this.classDefsOff = classDefsOff;
            this.typeCache = new String[Math.max(0, typeIdsSize)];
        }

        static DexImage parse(byte[] bytes) {
            if (bytes == null || bytes.length < 0x70) return null;
            if (bytes[0] != 'd' || bytes[1] != 'e' || bytes[2] != 'x' || bytes[3] != '\n') {
                return null;
            }
            ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            int stringIdsSize = buf.getInt(0x38);
            int stringIdsOff = buf.getInt(0x3C);
            int typeIdsSize = buf.getInt(0x40);
            int typeIdsOff = buf.getInt(0x44);
            int protoIdsOff = buf.getInt(0x4C);
            int fieldIdsOff = buf.getInt(0x54);
            int methodIdsOff = buf.getInt(0x5C);
            int classDefsSize = buf.getInt(0x60);
            int classDefsOff = buf.getInt(0x64);
            if (stringIdsSize < 0 || typeIdsSize < 0 || classDefsSize < 0) return null;
            if (stringIdsOff < 0 || typeIdsOff < 0 || classDefsOff < 0) return null;
            return new DexImage(bytes, buf, stringIdsSize, stringIdsOff, typeIdsSize, typeIdsOff,
                    protoIdsOff, fieldIdsOff, methodIdsOff, classDefsSize, classDefsOff);
        }

        String getString(int sid) {
            if (sid < 0 || sid >= stringIdsSize) return null;
            int idPos = stringIdsOff + sid * 4;
            if (idPos < 0 || idPos + 4 > data.length) return null;
            int off = buf.getInt(idPos);
            if (off < 0 || off >= data.length) return null;
            int p = off;
            // Skip MUTF-8 char length ULEB128 (bounded to prevent OOB on malformed DEX)
            int steps = 0;
            while (p < data.length && (data[p] & 0x80) != 0 && steps < 5) {
                p++;
                steps++;
            }
            p++;
            if (p > data.length) return null;
            int end = p;
            while (end < data.length && data[end] != 0) {
                end++;
            }
            return new String(data, p, end - p, StandardCharsets.UTF_8);
        }

        String getType(int tid) {
            if (tid < 0 || tid >= typeIdsSize) return null;
            String cached = typeCache[tid];
            if (cached != null) return cached;
            int idPos = typeIdsOff + tid * 4;
            if (idPos < 0 || idPos + 4 > data.length) return null;
            int sid = buf.getInt(idPos);
            String s = getString(sid);
            if (s != null) {
                typeCache[tid] = s;
            }
            return s;
        }

        ClassMembers readMembers(int classDataOff) {
            ClassMembers out = new ClassMembers();
            int[] pos = new int[] { classDataOff };
            int staticFields = readUleb(pos);
            int instanceFields = readUleb(pos);
            int directMethods = readUleb(pos);
            int virtualMethods = readUleb(pos);

            int fIdx = 0;
            for (int i = 0; i < staticFields && pos[0] < data.length; i++) {
                fIdx += readUleb(pos);
                readUleb(pos);
                int fBase = fieldIdsOff + fIdx * 8 + 2;
                if (fBase >= 0 && fBase + 2 <= data.length) {
                    int fTypeIdx = buf.getShort(fBase) & 0xFFFF;
                    String ft = getType(fTypeIdx);
                    if (ft != null) out.fieldTypes.add(ft);
                }
            }
            fIdx = 0;
            for (int i = 0; i < instanceFields && pos[0] < data.length; i++) {
                fIdx += readUleb(pos);
                readUleb(pos);
                int fBase = fieldIdsOff + fIdx * 8 + 2;
                if (fBase >= 0 && fBase + 2 <= data.length) {
                    int fTypeIdx = buf.getShort(fBase) & 0xFFFF;
                    String ft = getType(fTypeIdx);
                    if (ft != null) out.fieldTypes.add(ft);
                }
            }
            int mIdx = 0;
            for (int i = 0; i < directMethods && pos[0] < data.length; i++) {
                mIdx += readUleb(pos);
                readUleb(pos);
                readUleb(pos);
                addMethod(out, mIdx);
            }
            mIdx = 0;
            for (int i = 0; i < virtualMethods && pos[0] < data.length; i++) {
                mIdx += readUleb(pos);
                readUleb(pos);
                readUleb(pos);
                addMethod(out, mIdx);
            }
            return out;
        }

        private void addMethod(ClassMembers out, int mIdx) {
            int base = methodIdsOff + mIdx * 8;
            if (base < 0 || base + 8 > data.length) return;
            int protoIdx = buf.getShort(base + 2) & 0xFFFF;
            int nameSid = buf.getInt(base + 4);
            String name = getString(nameSid);
            if (name == null) return;
            int pBase = protoIdsOff + protoIdx * 12;
            if (pBase < 0 || pBase + 12 > data.length) return;
            int retTid = buf.getInt(pBase + 4);
            int paramsOff = buf.getInt(pBase + 8);
            String[] params;
            if (paramsOff <= 0 || paramsOff + 4 > data.length) {
                params = new String[0];
            } else {
                int cnt = buf.getInt(paramsOff);
                if (cnt < 0 || paramsOff + 4 + cnt * 2 > data.length) {
                    params = new String[0];
                } else {
                    params = new String[cnt];
                    for (int k = 0; k < cnt; k++) {
                        String pt = getType(buf.getShort(paramsOff + 4 + k * 2) & 0xFFFF);
                        params[k] = pt != null ? pt : "";
                    }
                }
            }
            String ret = getType(retTid);
            out.methods.add(new MethodSig(name, params, ret != null ? ret : ""));
        }

        private int readUleb(int[] pos) {
            int result = 0;
            int shift = 0;
            int p = pos[0];
            for (int i = 0; i < 5 && p < data.length; i++) {
                int b = data[p++] & 0xFF;
                result |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) break;
                shift += 7;
            }
            pos[0] = p;
            return result;
        }
    }
}
