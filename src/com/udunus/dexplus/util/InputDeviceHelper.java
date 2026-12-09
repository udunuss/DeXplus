package com.udunus.dexplus.util;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;
import android.view.MotionEvent;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Distinguishes mice that expose an alphabetic HID keyboard descriptor (including composite
 * HID gaming mice exposing separate mouse and macro-keyboard nodes under the same VID:PID)
 * from genuine physical keyboards so Samsung IME does not hide the on-screen keyboard when
 * only a mouse is connected.
 */
public final class InputDeviceHelper {
    private static final Object LOCK = new Object();
    private static volatile boolean listenerRegistered = false;
    private static volatile boolean cacheValid = false;
    private static volatile boolean cachedResult = false;
    private static volatile int cachedAllowListHash = 0;

    private InputDeviceHelper() {}

    /** Returns true when a non-virtual InputDevice has mouse pointer axes (and is not a touchpad). */
    private static boolean isPointerMouseDevice(InputDevice dev) {
        if (dev == null || dev.isVirtual()) {
            return false;
        }
        int sources = dev.getSources();
        boolean hasMouse = (sources & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE;
        boolean hasTouchpad = (sources & InputDevice.SOURCE_TOUCHPAD) == InputDevice.SOURCE_TOUCHPAD;
        if (!hasMouse || hasTouchpad) {
            return false;
        }
        return dev.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_MOUSE) != null
                && dev.getMotionRange(MotionEvent.AXIS_Y, InputDevice.SOURCE_MOUSE) != null;
    }

    /** Returns true when an external alphabetic InputDevice is actually a mouse with pointer axes. */
    public static boolean isMouseWithKeyboardAttribute(InputDevice dev) {
        if (dev == null || dev.isVirtual()) {
            return false;
        }
        return dev.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC
                && isPointerMouseDevice(dev);
    }

    private static void ensureInputListener(InputManager im) {
        if (listenerRegistered || im == null) return;
        synchronized (LOCK) {
            if (listenerRegistered) return;
            try {
                im.registerInputDeviceListener(new InputManager.InputDeviceListener() {
                    @Override
                    public void onInputDeviceAdded(int deviceId) {
                        cacheValid = false;
                    }

                    @Override
                    public void onInputDeviceRemoved(int deviceId) {
                        cacheValid = false;
                    }

                    @Override
                    public void onInputDeviceChanged(int deviceId) {
                        cacheValid = false;
                    }
                }, new Handler(Looper.getMainLooper()));
                listenerRegistered = true;
            } catch (Throwable ignored) {}
        }
    }

    /**
     * Returns true when every non-virtual alphabetic keyboard currently attached is a mouse
     * (either directly via mouse pointer capability, as a sibling interface sharing VID:PID
     * with a non-touchpad pointer mouse, or via Samsung's mouse VID:PID allowlist), meaning
     * no genuine physical keyboard is connected.
     */
    public static boolean hasOnlyMouseAlphabeticKeyboards(
            Context context, List<?> samsungMouseAllowList) {
        if (context == null) {
            return false;
        }
        Object svc = context.getSystemService(Context.INPUT_SERVICE);
        if (!(svc instanceof InputManager)) {
            return false;
        }
        InputManager im = (InputManager) svc;
        ensureInputListener(im);

        int allowHash = samsungMouseAllowList != null ? samsungMouseAllowList.size() : 0;
        if (listenerRegistered && cacheValid && allowHash == cachedAllowListHash) {
            return cachedResult;
        }

        boolean result = evaluate(im, samsungMouseAllowList);
        if (listenerRegistered) {
            cachedAllowListHash = allowHash;
            cachedResult = result;
            cacheValid = true;
        }
        return result;
    }

    private static boolean evaluate(InputManager im, List<?> samsungMouseAllowList) {
        int[] ids = im.getInputDeviceIds();
        if (ids == null || ids.length == 0) {
            return false;
        }
        // Pass 1: collect VID:PIDs of all non-touchpad pointer mice so composite HID gaming mice
        // exposing a separate alphabetic macro-keyboard interface are recognized automatically.
        Set<String> mouseVidPids = null;
        InputDevice[] devices = new InputDevice[ids.length];
        for (int i = 0; i < ids.length; i++) {
            InputDevice dev = im.getInputDevice(ids[i]);
            devices[i] = dev;
            if (isPointerMouseDevice(dev)) {
                int vid = dev.getVendorId();
                int pid = dev.getProductId();
                if (vid != 0 || pid != 0) {
                    if (mouseVidPids == null) {
                        mouseVidPids = new HashSet<String>(4);
                    }
                    mouseVidPids.add(vid + ":" + pid);
                }
            }
        }

        boolean sawMouseKeyboard = false;
        for (InputDevice dev : devices) {
            if (dev == null || dev.isVirtual()) {
                continue;
            }
            if (dev.getKeyboardType() != InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
                continue;
            }
            if (isMouseWithKeyboardAttribute(dev)) {
                sawMouseKeyboard = true;
                continue;
            }
            String vidPid = dev.getVendorId() + ":" + dev.getProductId();
            if (mouseVidPids != null && mouseVidPids.contains(vidPid)) {
                sawMouseKeyboard = true;
                continue;
            }
            if (samsungMouseAllowList != null && samsungMouseAllowList.contains(vidPid)) {
                sawMouseKeyboard = true;
                continue;
            }
            return false;
        }
        return sawMouseKeyboard;
    }
}
