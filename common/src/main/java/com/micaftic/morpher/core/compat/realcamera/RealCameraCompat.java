package com.micaftic.morpher.core.compat.realcamera;

import com.micaftic.morpher.core.architectury.platform.Platform;

import java.lang.reflect.Method;

/**
 * Pure-reflection compatibility for Real Camera (com.xtracr.realcamera.RealCameraCore).
 */
public final class RealCameraCompat {
    private static final String MOD_ID = "realcamera";
    private static final String CORE_CLASS = "com.xtracr.realcamera.RealCameraCore";

    private static final boolean LOADED = detectLoaded();
    private static final Method IS_ACTIVE = resolveIsActive();

    private RealCameraCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Method resolveIsActive() {
        if (!LOADED) {
            return null;
        }
        try {
            Class<?> core = Class.forName(CORE_CLASS, false, RealCameraCompat.class.getClassLoader());
            return core.getMethod("isActive");
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean isLoaded() {
        return LOADED;
    }

    public static boolean isActive() {
        if (!LOADED || IS_ACTIVE == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(IS_ACTIVE.invoke(null));
        } catch (Throwable ignored) {
            return false;
        }
    }
}
