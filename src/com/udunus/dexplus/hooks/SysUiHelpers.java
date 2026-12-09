package com.udunus.dexplus.hooks;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Shared SystemUI hook utilities: public-SDK fast paths, cached WCT construction,
 * safe SurfaceControl.Transaction closing, and display/view inspection helpers.
 */
final class SysUiHelpers {
    static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static volatile Constructor<?> cachedWctCtor;
    private static volatile Method cachedTxnCloseMethod;

    private SysUiHelpers() {}

    static int px(Context context, int dp) {
        float density = 2f;
        if (context != null) {
            try {
                density = context.getResources().getDisplayMetrics().density;
            } catch (Throwable ignored) {}
        }
        if (density < 1f) {
            density = 1f;
        }
        return Math.round(dp * density);
    }

    static void copyBackground(View from, View to) {
        if (from == null || to == null) {
            return;
        }
        try {
            Drawable background = from.getBackground();
            if (background == null) {
                return;
            }
            Drawable.ConstantState state = background.getConstantState();
            Drawable copy = state != null ? state.newDrawable(to.getResources()) : background;
            to.setBackground(copy);
        } catch (Throwable ignored) {}
    }

    static int measuredHeight(View view, int width) {
        if (view == null) {
            return 0;
        }
        try {
            int widthSpec = width > 0
                    ? View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
                    : View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            int heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            view.measure(widthSpec, heightSpec);
            return view.getMeasuredHeight();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    static View findChildByTag(ViewGroup group, String tag) {
        if (group == null || tag == null) {
            return null;
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child != null && tag.equals(child.getTag())) {
                return child;
            }
        }
        return null;
    }

    /** Clears {@code top} of a Rect and returns the previous positive value, or 0 if unchanged. */
    static int clearRectTop(Object rect) {
        if (rect == null) {
            return 0;
        }
        if (rect instanceof Rect) {
            Rect r = (Rect) rect;
            int prev = r.top;
            if (prev <= 0) {
                return 0;
            }
            r.top = 0;
            return prev;
        }
        try {
            Field top = rect.getClass().getField("top");
            int prev = top.getInt(rect);
            if (prev <= 0) {
                return 0;
            }
            top.setInt(rect, 0);
            return prev;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    static boolean startAppDetails(Context context, String pkg, int displayId) {
        if (context == null || pkg == null || pkg.isEmpty()) {
            return false;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", pkg, null));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (displayId > Display.DEFAULT_DISPLAY) {
                try {
                    ActivityOptions opts = ActivityOptions.makeBasic();
                    opts.setLaunchDisplayId(displayId);
                    context.startActivity(intent, opts.toBundle());
                    return true;
                } catch (Throwable ignored) {}
            }
            context.startActivity(intent);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static String packageName(Object component) {
        if (component == null) {
            return null;
        }
        if (component instanceof ComponentName) {
            String pkg = ((ComponentName) component).getPackageName();
            return (pkg != null && !pkg.isEmpty()) ? pkg : null;
        }
        try {
            Object pkg = component.getClass().getMethod("getPackageName").invoke(component);
            if (pkg instanceof String && !((String) pkg).isEmpty()) {
                return (String) pkg;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    static Object newWct(ClassLoader loader) {
        try {
            Constructor<?> ctor = cachedWctCtor;
            if (ctor == null) {
                ClassLoader cl = loader != null ? loader : SysUiHelpers.class.getClassLoader();
                Class<?> wctClass = Class.forName("android.window.WindowContainerTransaction", false, cl);
                ctor = wctClass.getDeclaredConstructor();
                ctor.setAccessible(true);
                cachedWctCtor = ctor;
            }
            return ctor.newInstance();
        } catch (Throwable ignored) {
            return null;
        }
    }

    static void closeTransaction(Object txn) {
        if (txn == null) {
            return;
        }
        if (txn instanceof AutoCloseable) {
            try {
                ((AutoCloseable) txn).close();
                return;
            } catch (Throwable ignored) {}
        }
        try {
            Method close = cachedTxnCloseMethod;
            if (close == null) {
                close = txn.getClass().getMethod("close");
                cachedTxnCloseMethod = close;
            }
            close.invoke(txn);
        } catch (Throwable ignored) {}
    }

    static int getViewDisplayId(View view) {
        if (view != null) {
            try {
                Display d = view.getDisplay();
                if (d != null) {
                    return d.getDisplayId();
                }
            } catch (Throwable ignored) {}
            try {
                Context ctx = view.getContext();
                if (ctx != null) {
                    Display d = ctx.getDisplay();
                    if (d != null) {
                        return d.getDisplayId();
                    }
                }
            } catch (Throwable ignored) {}
        }
        return Display.DEFAULT_DISPLAY;
    }

    static boolean isDefaultDisplayContext(Context ctx) {
        if (ctx == null) {
            return true;
        }
        try {
            Display d = ctx.getDisplay();
            return d == null || d.getDisplayId() == Display.DEFAULT_DISPLAY;
        } catch (Throwable ignored) {
            return true;
        }
    }
}
