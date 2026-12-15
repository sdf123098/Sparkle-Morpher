package com.micaftic.morpher.core.api.config;

import java.util.function.Supplier;

/**
 * Loader-independent handle to one configuration value.
 *
 * <p>This is a direct host-side contract: implementations delegate to the
 * native config value without caching, coercing values, or swallowing its
 * exceptions. In particular {@link #get()} keeps the native host behavior
 * while the owning config is not yet loaded (including any version-specific
 * exception or fallback), and {@link #set(Object)} / {@link #save()} keep the
 * native timing.</p>
 */
public interface ConfigValue<T> extends Supplier<T> {
    @Override
    T get();

    void set(T value);

    void save();
}
