package com.micaftic.morpher.core.gpu;

import java.util.Locale;

/**
 * Rollback/troubleshooting switch for the unified texel-bone path.
 *
 * <p>The shipping default is {@code texel}. {@code legacy} is an explicit
 * operator switch that routes submissions to the CPU path; it is independent
 * of model size and is never selected because a model exceeds one page.</p>
 */
public enum Blaze3DBoneStorageMode {
    TEXEL,
    LEGACY;

    public static final String PROPERTY = "sm.blaze3d.boneStorage";
    public static final String DEFAULT_VALUE = "texel";

    public static Mode current() {
        return parse(System.getProperty(PROPERTY, DEFAULT_VALUE));
    }

    public static Mode parse(String raw) {
        if (raw != null && "legacy".equals(raw.trim().toLowerCase(Locale.ROOT))) {
            return Mode.LEGACY;
        }
        return Mode.TEXEL;
    }

    public static boolean isTexelEnabled() {
        return current() == Mode.TEXEL;
    }

    public static String configuredValue() {
        String raw = System.getProperty(PROPERTY, DEFAULT_VALUE);
        return raw == null ? DEFAULT_VALUE : raw.trim().toLowerCase(Locale.ROOT);
    }

    public enum Mode {
        TEXEL,
        LEGACY
    }
}
