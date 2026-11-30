package com.micaftic.morpher.core.compat.playeranimator;

import net.minecraft.client.player.AbstractClientPlayer;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;

public final class PlayerAnimatorCompat {

    private static final String LEGACY_ACCESS = "dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess";
    private static final String CORE_ACCESS = "com.zigythebird.playeranim.api.PlayerAnimationAccess";
    private static final String BETTER_COMBAT_ATTACK_STACK = "net.bettercombat.client.animation.AttackAnimationStack";

    private static final Class<?> LEGACY_ACCESS_CLASS = tryLoadClass(LEGACY_ACCESS);
    private static final Class<?> CORE_ACCESS_CLASS = tryLoadClass(CORE_ACCESS);
    private static final boolean LOADED = LEGACY_ACCESS_CLASS != null || CORE_ACCESS_CLASS != null;

    private static final Method LEGACY_GET_LAYER = resolveLegacyGetLayer(LEGACY_ACCESS_CLASS);
    private static final Object CORE_ATTACK_LAYER_ID = resolveCoreAttackLayerId();
    private static final Method CORE_GET_LAYER = resolveCoreGetLayer(CORE_ACCESS_CLASS, CORE_ATTACK_LAYER_ID);

    private static final ClassValue<Optional<Method>> FIRST_PERSON_PASS = new ClassValue<>() {
        @Override
        protected Optional<Method> computeValue(Class<?> type) {
            try {
                Method getter = type.getMethod("playerAnimLib$isFirstPersonPass");
                return getter.getReturnType() == boolean.class ? Optional.of(getter) : Optional.empty();
            } catch (NoSuchMethodException | LinkageError | RuntimeException ignored) {
                return Optional.empty();
            }
        }
    };

    private static final ClassValue<Optional<LayerMethods>> LAYER_METHODS = new ClassValue<>() {
        @Override
        protected Optional<LayerMethods> computeValue(Class<?> type) {
            try {
                Method isActive = type.getMethod("isActive");
                Method getFirstPersonMode = null;
                boolean takesFloat = false;
                try {
                    getFirstPersonMode = type.getMethod("getFirstPersonMode");
                } catch (NoSuchMethodException legacy) {
                    getFirstPersonMode = type.getMethod("getFirstPersonMode", float.class);
                    takesFloat = true;
                }
                return Optional.of(new LayerMethods(isActive, getFirstPersonMode, takesFloat));
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
                return Optional.empty();
            }
        }
    };

    private static final ClassValue<Optional<Method>> MODE_ENABLED_METHOD = new ClassValue<>() {
        @Override
        protected Optional<Method> computeValue(Class<?> type) {
            try {
                return Optional.of(type.getMethod("isEnabled"));
            } catch (NoSuchMethodException legacy) {
                try {
                    return Optional.of(type.getMethod("getEnabled"));
                } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
                    return Optional.empty();
                }
            } catch (LinkageError | RuntimeException ignored) {
                return Optional.empty();
            }
        }
    };

    private record LayerMethods(Method isActive, Method getFirstPersonMode, boolean takesFloat) {
    }

    private PlayerAnimatorCompat() {
    }

    public static boolean isLoaded() {
        return LOADED;
    }

    public static boolean isPlayerAnimated(AbstractClientPlayer player) {
        if (!LOADED || player == null) {
            return false;
        }
        return hasLegacyFirstPersonAnimation(player) || hasCoreFirstPersonAnimation(player);
    }

    /** PAL marks the actual render state, including attack fade-in/out frames. No camera guess is needed. */
    public static boolean isFirstPersonPass(Object renderState) {
        if (renderState == null) return false;
        Optional<Method> getter = FIRST_PERSON_PASS.get(renderState.getClass());
        if (getter.isEmpty()) return false;
        try {
            return Boolean.TRUE.equals(getter.get().invoke(renderState));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return false;
        }
    }

    private static boolean hasLegacyFirstPersonAnimation(AbstractClientPlayer player) {
        if (LEGACY_GET_LAYER == null) {
            return false;
        }
        try {
            Object layer = LEGACY_GET_LAYER.invoke(null, player);
            return hasEnabledFirstPersonMode(layer);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return false;
        }
    }

    private static boolean hasCoreFirstPersonAnimation(AbstractClientPlayer player) {
        if (CORE_GET_LAYER == null || CORE_ATTACK_LAYER_ID == null) {
            return false;
        }
        try {
            return hasEnabledFirstPersonMode(CORE_GET_LAYER.invoke(null, player, CORE_ATTACK_LAYER_ID));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return false;
        }
    }

    static boolean hasEnabledFirstPersonMode(Object layer) {
        if (layer == null) {
            return false;
        }
        Optional<LayerMethods> methods = LAYER_METHODS.get(layer.getClass());
        if (methods.isEmpty()) {
            return false;
        }
        try {
            LayerMethods lm = methods.get();
            if (!Boolean.TRUE.equals(lm.isActive().invoke(layer))) return false;
            Object mode = lm.takesFloat()
                    ? lm.getFirstPersonMode().invoke(layer, 0.0f)
                    : lm.getFirstPersonMode().invoke(layer);
            if (mode == null) return false;
            Optional<Method> enabled = MODE_ENABLED_METHOD.get(mode.getClass());
            if (enabled.isEmpty()) return false;
            return Boolean.TRUE.equals(enabled.get().invoke(mode));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return false;
        }
    }

    private static Class<?> tryLoadClass(String className) {
        try {
            return Class.forName(className, false, PlayerAnimatorCompat.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError ignored) {
            return null;
        }
    }

    private static Method resolveLegacyGetLayer(Class<?> access) {
        if (access == null) {
            return null;
        }
        try {
            return access.getMethod("getPlayerAnimLayer", AbstractClientPlayer.class);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return null;
        }
    }

    private static Object resolveCoreAttackLayerId() {
        if (CORE_ACCESS_CLASS == null) {
            return null;
        }
        try {
            Class<?> attackStackType = Class.forName(BETTER_COMBAT_ATTACK_STACK, false, PlayerAnimatorCompat.class.getClassLoader());
            Field idField = attackStackType.getField("ID");
            return idField.get(null);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return null;
        }
    }

    private static Method resolveCoreGetLayer(Class<?> access, Object layerId) {
        if (access == null || layerId == null) {
            return null;
        }
        try {
            for (Method method : access.getMethods()) {
                Class<?>[] parameters = method.getParameterTypes();
                if (method.getName().equals("getPlayerAnimationLayer")
                        && parameters.length == 2
                        && parameters[0].isAssignableFrom(AbstractClientPlayer.class)
                        && parameters[1].isInstance(layerId)) {
                    return method;
                }
            }
        } catch (LinkageError | RuntimeException ignored) {
        }
        return null;
    }
}
