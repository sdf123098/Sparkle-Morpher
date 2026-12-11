package com.micaftic.morpher.api;

/**
 * Identity of a third-party extension. Purely informational: it is what {@code /spm api} prints and what
 * support logs quote, so keep {@link #id()} stable across releases.
 */
public interface SpmExtension {

    /** Stable id, conventionally the mod id: {@code "firstpersonmodel"}, {@code "punchy"}. */
    String id();

    /** Display name shown to players. */
    default String name() {
        return id();
    }

    /** The extension's own version string. */
    default String version() {
        return "?";
    }

    /** Lowest {@link SpmApi#API_VERSION} this extension was built against. */
    default int requiredApiVersion() {
        return 1;
    }
}
