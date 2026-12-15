package com.micaftic.morpher.core.api.config;

import com.micaftic.morpher.core.api.config.fabric.ConfigAccessImpl;

/** Loader-neutral entry point for creating Sparkle's Morpher config schemas. */
public final class ConfigAccess {
    private ConfigAccess() {
    }

    public static ConfigSpecBuilder builder() {
        return ConfigAccessImpl.builder();
    }
}
