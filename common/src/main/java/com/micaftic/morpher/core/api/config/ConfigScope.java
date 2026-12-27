package com.micaftic.morpher.core.api.config;

/**
 * Loader-independent configuration scopes owned by Sparkle's Morpher.
 *
 * <p>{@code LOCAL} and {@code SYNCED} are the stable host vocabulary. Older
 * config-port releases spell these values {@code COMMON} and {@code SERVER};
 * each loader adapter owns that translation so callers and common code never
 * depend on a loader's {@code ModConfig.Type} constants.</p>
 */
public enum ConfigScope {
    CLIENT,
    LOCAL,
    SYNCED
}
