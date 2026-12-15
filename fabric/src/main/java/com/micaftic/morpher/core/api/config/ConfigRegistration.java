package com.micaftic.morpher.core.api.config;

public final class ConfigRegistration {

    private ConfigRegistration() {
    }

    public static void register(String modId, ConfigScope scope, Object spec) {
        com.micaftic.morpher.core.api.config.fabric.ConfigRegistrationImpl.register(modId, scope, spec);
    }
}
