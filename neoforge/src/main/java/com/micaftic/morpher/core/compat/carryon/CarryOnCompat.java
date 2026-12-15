package com.micaftic.morpher.core.compat.carryon;

import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostControllerSlot;
import com.micaftic.morpher.client.core.HostMolangSink;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.core.architectury.platform.Platform;
import dev.spm.core.scene.MolangValue;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * Carry On bridge (NeoForge).
 *
 * <p>Carry On ships its own API per loader and its capability layout changed across versions, so the
 * state is resolved in two layers:</p>
 * <ol>
 *   <li>passengers of the carrying player — Carry On mounts the carried entity on the carrier, which is
 *       stable across every version and covers {@code carryon:entity} / {@code carryon:player};</li>
 *   <li>a guarded reflective probe of the {@code CarryOnData} capability, which is the only way to see a
 *       carried <em>block</em> (a block has no entity to ride).</li>
 * </ol>
 *
 * <p>Every reflective step is optional: when a version renames the capability the probe simply reports
 * {@code NONE} for blocks and the entity/player paths keep working.</p>
 */
public final class CarryOnCompat {

    private static final String[] MOD_IDS = {"carryon", "carry-on", "carry_on"};
    private static final String[] DATA_CLASSES = {
            "net.tschipp.carryon.common.capability.CarryOnData",
            "net.tschipp.carryon.common.capability.ICarryOnData",
            "net.tschipp.carryon.common.capability.CarryData"
    };

    private static volatile boolean resolved;
    private static volatile Method dataAccessor;
    private static volatile Method blockGetter;

    private CarryOnCompat() {
    }

    public static boolean isLoaded() {
        for (String id : MOD_IDS) {
            try {
                if (Platform.isModLoaded(id)) {
                    return true;
                }
            } catch (RuntimeException ignored) {
                // Fall through to the remaining ids.
            }
        }
        return false;
    }

    public static Optional<BiFunction<String, CustomPlayerEntity, HostControllerSlot<CustomPlayerEntity>>> getControllerFactory() {
        if (!isLoaded()) {
            return Optional.empty();
        }
        return Optional.of((animationEntryKey, entity) ->
                new HostControllerSlot<>(entity, animationEntryKey, 0.0f, new CarryOnAnimationPredicate()));
    }

    public static boolean isPlayerCarrying(Player player) {
        return getCarryType(player) != CarryOnDataHelper.CarryType.NONE;
    }

    public static CarryOnDataHelper.CarryType getCarryType(Player player) {
        if (player == null || !isLoaded()) {
            return CarryOnDataHelper.CarryType.NONE;
        }
        for (Entity passenger : player.getPassengers()) {
            return passenger instanceof Player
                    ? CarryOnDataHelper.CarryType.PLAYER
                    : CarryOnDataHelper.CarryType.ENTITY;
        }
        return carriedBlockPresent(player) ? CarryOnDataHelper.CarryType.BLOCK : CarryOnDataHelper.CarryType.NONE;
    }

    public static void registerBindings(HostMolangSink binding) {
        binding.var("carryon_type", event -> {
            Player player = playerOf(event);
            CarryOnDataHelper.CarryType type = player == null
                    ? CarryOnDataHelper.CarryType.NONE
                    : getCarryType(player);
            return MolangValue.text(type.name().toLowerCase(Locale.ROOT));
        });
        binding.var("carryon_is_princess", event -> {
            Player player = playerOf(event);
            return MolangValue.bool(player != null && player.getVehicle() instanceof Player);
        });
    }

    private static Player playerOf(HostActionEvent<?> event) {
        if (event == null || event.getAnimatable() == null) {
            return null;
        }
        return event.getAnimatable().getEntity() instanceof Player player ? player : null;
    }

    // ------------------------------------------------------------------ reflective capability probe

    private static boolean carriedBlockPresent(Player player) {
        Method accessor = dataAccessor();
        Method getter = blockGetter();
        if (accessor == null || getter == null) {
            return false;
        }
        try {
            Object data = accessor.invoke(null, player);
            if (data == null) {
                return false;
            }
            Object carried = getter.invoke(data);
            if (carried instanceof BlockState state) {
                return !state.isAir();
            }
            return carried != null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    private static Method dataAccessor() {
        resolve();
        return dataAccessor;
    }

    private static Method blockGetter() {
        resolve();
        return blockGetter;
    }

    private static void resolve() {
        if (resolved) {
            return;
        }
        synchronized (CarryOnCompat.class) {
            if (resolved) {
                return;
            }
            ClassLoader loader = CarryOnCompat.class.getClassLoader();
            for (String className : DATA_CLASSES) {
                Class<?> type;
                try {
                    type = Class.forName(className, false, loader);
                } catch (ClassNotFoundException | LinkageError ignored) {
                    continue;
                }
                dataAccessor = findStaticAccessor(type);
                if (dataAccessor == null) {
                    continue;
                }
                blockGetter = findGetter(type, "block", "state", "blockstate");
                break;
            }
            resolved = true;
        }
    }

    private static Method findStaticAccessor(Class<?> type) {
        for (Method method : type.getMethods()) {
            if (!Modifier.isStatic(method.getModifiers()) || method.getParameterCount() != 1) {
                continue;
            }
            String name = method.getName().toLowerCase(Locale.ROOT);
            if (!(name.contains("get") || name.contains("data"))) {
                continue;
            }
            Class<?> parameter = method.getParameterTypes()[0];
            if (!Entity.class.isAssignableFrom(parameter) && !Player.class.isAssignableFrom(parameter)) {
                continue;
            }
            method.setAccessible(true);
            return method;
        }
        return null;
    }

    private static Method findGetter(Class<?> type, String... needles) {
        for (Method method : type.getMethods()) {
            if (method.getParameterCount() != 0 || Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            String name = method.getName().toLowerCase(Locale.ROOT);
            for (String needle : needles) {
                if (name.contains(needle)) {
                    method.setAccessible(true);
                    return method;
                }
            }
        }
        return null;
    }
}
