package com.micaftic.morpher.core.api.config.fabric;

import com.micaftic.morpher.core.api.config.ConfigSpec;
import com.micaftic.morpher.core.api.config.ConfigSpecBuilder;
import com.micaftic.morpher.core.api.config.ConfigValue;
import net.minecraftforge.common.ForgeConfigSpec;

/** Fabric-side adapter over the Forge-format config API supplied by forge-config-api-port v4. */
public final class ConfigAccessImpl {
    private ConfigAccessImpl() {
    }

    public static ConfigSpecBuilder builder() {
        return new BuilderAdapter(new ForgeConfigSpec.Builder());
    }

    public static ForgeConfigSpec unwrap(ConfigSpec spec) {
        if (spec instanceof SpecAdapter adapter) {
            return adapter.nativeSpec;
        }
        throw new IllegalArgumentException("ConfigSpec did not come from Fabric ConfigAccess");
    }

    private static final class BuilderAdapter implements ConfigSpecBuilder {
        private final ForgeConfigSpec.Builder delegate;

        private BuilderAdapter(ForgeConfigSpec.Builder delegate) {
            this.delegate = delegate;
        }

        @Override
        public ConfigSpecBuilder comment(String comment) {
            delegate.comment(comment);
            return this;
        }

        @Override
        public ConfigSpecBuilder comment(String... comments) {
            delegate.comment(comments);
            return this;
        }

        @Override
        public ConfigSpecBuilder push(String path) {
            delegate.push(path);
            return this;
        }

        @Override
        public ConfigSpecBuilder pop() {
            delegate.pop();
            return this;
        }

        @Override
        public ConfigValue<Boolean> define(String path, boolean defaultValue) {
            return new ValueAdapter<>(delegate.define(path, defaultValue));
        }

        @Override
        public <T> ConfigValue<T> define(String path, T defaultValue) {
            return new ValueAdapter<>(delegate.define(path, defaultValue));
        }

        @Override
        public <V extends Enum<V>> ConfigValue<V> defineEnum(String path, V defaultValue) {
            return new ValueAdapter<>(delegate.defineEnum(path, defaultValue));
        }

        @Override
        public ConfigValue<Integer> defineInRange(String path, int defaultValue, int min, int max) {
            return new ValueAdapter<>(delegate.defineInRange(path, defaultValue, min, max));
        }

        @Override
        public ConfigValue<Double> defineInRange(String path, double defaultValue, double min, double max) {
            return new ValueAdapter<>(delegate.defineInRange(path, defaultValue, min, max));
        }

        @Override
        public ConfigSpec build() {
            return new SpecAdapter(delegate.build());
        }
    }

    private static final class ValueAdapter<T> implements ConfigValue<T> {
        private final ForgeConfigSpec.ConfigValue<T> delegate;

        private ValueAdapter(ForgeConfigSpec.ConfigValue<T> delegate) {
            this.delegate = delegate;
        }

        @Override
        public T get() {
            return delegate.get();
        }

        @Override
        public void set(T value) {
            delegate.set(value);
        }

        @Override
        public void save() {
            delegate.save();
        }
    }

    private static final class SpecAdapter implements ConfigSpec {
        private final ForgeConfigSpec nativeSpec;

        private SpecAdapter(ForgeConfigSpec nativeSpec) {
            this.nativeSpec = nativeSpec;
        }
    }
}
