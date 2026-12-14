package com.micaftic.morpher.core.gui;

import net.minecraft.network.chat.Component;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class Option<T> {
    private final String translationKey;
    private final Supplier<T> getter;
    private final Consumer<T> setter;
    private final Runnable saver;
    private T pending;
    private boolean dirty;

    public Option(String translationKey, Supplier<T> getter, Consumer<T> setter) {
        this(translationKey, getter, setter, null);
    }

    public Option(String translationKey, Supplier<T> getter, Consumer<T> setter, Runnable saver) {
        this.translationKey = translationKey;
        this.getter = getter;
        this.setter = setter;
        this.saver = saver;
        this.pending = getter.get();
    }

    public static Option<Boolean> ofBoolean(String key, net.neoforged.neoforge.common.ModConfigSpec.BooleanValue cfg) {
        return new Option<>(key, cfg::get, cfg::set, cfg::save);
    }

    public static Option<Double> ofDouble(String key, net.neoforged.neoforge.common.ModConfigSpec.DoubleValue cfg) {
        return new Option<>(key, cfg::get, cfg::set, cfg::save);
    }

    public static Option<Double> ofInt(String key, net.neoforged.neoforge.common.ModConfigSpec.IntValue cfg) {
        return new Option<>(key, () -> cfg.get().doubleValue(), value -> cfg.set(value.intValue()), cfg::save);
    }

    public static <E extends Enum<E>> Option<E> ofEnum(String key, net.neoforged.neoforge.common.ModConfigSpec.EnumValue<E> cfg) {
        return new Option<>(key, cfg::get, cfg::set, cfg::save);
    }

    public Component getLabel() {
        return Component.translatable("gui.sparkle_morpher.config." + translationKey);
    }

    public Component getDescription() {
        String descKey = "gui.sparkle_morpher.config." + translationKey + ".desc";
        return Component.translatable(descKey);
    }

    public T get() {
        return pending;
    }

    public void setPending(T value) {
        this.pending = value;
        this.dirty = !Objects.equals(value, getter.get());
    }

    public boolean isDirty() {
        return dirty;
    }

    public void apply() {
        if (dirty) {
            setter.accept(pending);
            if (saver != null) {
                saver.run();
            }
            dirty = false;
        }
    }

    /**
     * Commits {@link #pending} unconditionally, ignoring the {@code dirty} flag.
     *
     * <p>{@link #setPending} derives {@code dirty} from {@code getter.get()}, which is only a cache for
     * live model options: while the game is paused the cache still holds the value from the last read,
     * so a click that picks the value the cache already shows (while the model actually sits on a
     * different one) computes {@code dirty == false} and the click is swallowed — the classic
     * "在模型设置里点了没反应". A user interaction is never a no-op, and every setter here is
     * idempotent, so GUI-driven options must write regardless of the cache.</p>
     */
    public void applyNow() {
        setter.accept(pending);
        if (saver != null) {
            saver.run();
        }
        dirty = false;
    }

    public void undo() {
        this.pending = getter.get();
        this.dirty = false;
    }
}
