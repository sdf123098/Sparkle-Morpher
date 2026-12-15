package com.micaftic.morpher.core.api.config;

/**
 * Loader-independent configuration schema builder.
 *
 * <p>Method names and ordering mirror the native builder used by the host so
 * comments, push/pop scopes, key registration order and range definitions stay
 * identical. This contract exposes only the operations Sparkle's Morpher uses.
 * </p>
 */
public interface ConfigSpecBuilder {
    ConfigSpecBuilder comment(String comment);

    ConfigSpecBuilder comment(String... comments);

    ConfigSpecBuilder push(String path);

    ConfigSpecBuilder pop();

    ConfigValue<Boolean> define(String path, boolean defaultValue);

    <T> ConfigValue<T> define(String path, T defaultValue);

    <V extends Enum<V>> ConfigValue<V> defineEnum(String path, V defaultValue);

    ConfigValue<Integer> defineInRange(String path, int defaultValue, int min, int max);

    ConfigValue<Double> defineInRange(String path, double defaultValue, double min, double max);

    ConfigSpec build();
}
