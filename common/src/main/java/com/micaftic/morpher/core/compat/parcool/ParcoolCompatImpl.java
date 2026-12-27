package com.micaftic.morpher.core.compat.parcool;

import com.micaftic.morpher.client.core.HostControllerSlot;
import com.micaftic.morpher.client.core.HostMolangSink;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import dev.spm.core.scene.MolangValue;
import net.minecraft.world.entity.player.Player;
import com.micaftic.morpher.core.architectury.platform.Platform;
import org.apache.commons.lang3.tuple.Pair;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.BiFunction;

/**
 * NeoForge-only ParCool (alRex-U, mod id {@code parcool}) compat bridge.
 *
 * <p>ParCool exposes parkour state through the {@code Parkourability} player
 * attachment ({@code com.alrex.parcool.common.attachment.common.Parkourability}):
 * {@code Parkourability.get(player)} → {@code getList()} → per-{@code Action}
 * {@code isDoing()}. The mod is optional and not on a Maven coordinate used by
 * this project, so access is fully reflective and hard-fails to "not doing" —
 * exactly the previous stub behaviour — whenever ParCool is absent or its
 * internals change. See docs/2026-09-09/FIX_PARCOOL_COMPAT_NEO_2026-09-09.md.</p>
 */
public final class ParcoolCompatImpl {

    private static final String MOD_ID = "parcool";
    private static final String[] PARKOURABILITY_CLASSES = {
            "com.alrex.parcool.common.attachment.common.Parkourability",
            "com.alrex.parcool.common.capability.Parkourability"
    };

    private static final boolean LOADED = detectLoaded();
    private static final Optional<Class<?>> PARKOURABILITY_TYPE = loadFirstClass(PARKOURABILITY_CLASSES);
    private static final Optional<Method> PARKOURABILITY_GET = PARKOURABILITY_TYPE
            .flatMap(type -> findMethod(type, "get", Player.class));
    private static final Optional<Method> PARKOURABILITY_GET_LIST = PARKOURABILITY_TYPE
            .flatMap(type -> findMethod(type, "getList"));
    private static final Optional<Method> PARKOURABILITY_IS_DOING_NOTHING = PARKOURABILITY_TYPE
            .flatMap(type -> findMethod(type, "isDoingNothing"));
    private static final ConcurrentMap<MethodKey, Optional<Method>> ZERO_ARG_METHODS = new ConcurrentHashMap<>();
    private static final ConcurrentMap<Object, Direction> ACTION_DIRECTION_MEMORY = new ConcurrentHashMap<>();

    private record MethodKey(Class<?> owner, String name) {
    }

    public static void clear() {
        ACTION_DIRECTION_MEMORY.clear();
    }

    private ParcoolCompatImpl() {
    }

    /* ---------------------------------------------------------------- */
    /* Detection                                                         */
    /* ---------------------------------------------------------------- */

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && PARKOURABILITY_TYPE.isPresent();
    }

    private static Optional<Class<?>> loadFirstClass(String[] names) {
        for (String name : names) {
            try {
                return Optional.of(Class.forName(name, false, ParcoolCompatImpl.class.getClassLoader()));
            } catch (Throwable ignored) {
            }
        }
        return Optional.empty();
    }

    /* ---------------------------------------------------------------- */
    /* Reflective helpers (cached, exception-safe)                       */
    /* ---------------------------------------------------------------- */

    @Nullable
    private static Object parkourability(Player player) {
        if (player == null || !isLoaded() || PARKOURABILITY_GET.isEmpty()) {
            return null;
        }
        try {
            return PARKOURABILITY_GET.get().invoke(null, player);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Optional<Method> findMethod(Class<?> owner, String name, Class<?>... parameterTypes) {
        try {
            return Optional.of(owner.getMethod(name, parameterTypes));
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    private static boolean booleanMethod(Object target, String className, String method) {
        if (target == null) {
            return false;
        }
        Class<?> owner = target.getClass();
        Optional<Method> m = ZERO_ARG_METHODS.computeIfAbsent(
                new MethodKey(owner, method), key -> findMethod(key.owner(), key.name()));
        if (m.isEmpty()) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(m.get().invoke(target));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isDoingNothing(Object parkourability) {
        if (PARKOURABILITY_IS_DOING_NOTHING.isEmpty()) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(PARKOURABILITY_IS_DOING_NOTHING.get().invoke(parkourability));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean anyDoing(Player player) {
        Object parkourability = parkourability(player);
        if (parkourability == null) {
            return false;
        }
        return !isDoingNothing(parkourability);
    }

    /* ---------------------------------------------------------------- */
    /* Public facade contract                                            */
    /* ---------------------------------------------------------------- */

    public static Optional<Pair<String, String>> getInCompatibleInfo() {
        return isLoaded() ? Optional.of(Pair.of("parcool", "ParCool")) : Optional.empty();
    }

    public static boolean isPlayerParcooling(Player player) {
        return anyDoing(player);
    }

    /**
     * 返回当前正在执行的 ParCool 动作对应的内置动画名（{@code parcool:*}），
     * 未加载 / 无动作 / 未知动作时返回 {@code null}。
     */
    @Nullable
    public static String getActionName(Player player) {
        Object parkourability = parkourability(player);
        if (parkourability == null) {
            return null;
        }
        if (isDoingNothing(parkourability) && !player.isShiftKeyDown()) {
            return null;
        }
        Optional<Method> listMethod = PARKOURABILITY_GET_LIST;
        if (listMethod.isEmpty()) {
            return null;
        }
        List<?> actions;
        try {
            actions = (List<?>) listMethod.get().invoke(parkourability);
        } catch (Throwable ignored) {
            return null;
        }
        if (actions == null || actions.isEmpty()) {
            return null;
        }
        String doing = null;
        for (Object action : actions) {
            if (action == null) {
                continue;
            }
            boolean isDoing = booleanMethod(action, action.getClass().getName(), "isDoing");
            String simple = action.getClass().getSimpleName();
            // ChargeJump reports "charging" while not doing; treat it as active so
            // the crouch-charge animation can play before the jump is released.
            boolean charging = "ChargeJump".equals(simple)
                    && booleanMethod(action, action.getClass().getName(), "isCharging");
            if (!isDoing && !charging) {
                // Forget a previously remembered dodge/roll direction once the
                // action instance finishes, so the next one samples fresh inputs.
                ACTION_DIRECTION_MEMORY.remove(action);
                continue;
            }
            String mapped = mapAction(player, simple, action);
            if (mapped != null) {
                doing = mapped;
                break;
            }
        }
        return doing;
    }

    public static Optional<BiFunction<String, CustomPlayerEntity, HostControllerSlot<CustomPlayerEntity>>> getControllerFactory() {
        if (!isLoaded()) {
            return Optional.empty();
        }
        return Optional.of((animationEntryKey, entity) ->
                new HostControllerSlot<>(
                        entity, animationEntryKey, 0.0f,
                        new com.micaftic.morpher.client.animation.predicate.PlayerSpecialAnimationPredicate()));
    }

    public static void registerBindings(HostMolangSink binding) {
        if (!isLoaded()) {
            binding.var("parcool_loaded", event -> MolangValue.bool(false));
            binding.var("parcool_doing", event -> MolangValue.bool(false));
            binding.var("parcool_state", event -> MolangValue.text(""));
            return;
        }
        binding.var("parcool_loaded", event -> MolangValue.bool(true));
        binding.var("parcool_doing", event -> MolangValue.bool(
                event.getAnimatable().getEntity() instanceof Player player && isPlayerParcooling(player)));
        binding.var("parcool_state", event -> {
            if (event.getAnimatable().getEntity() instanceof Player player) {
                String action = getActionName(player);
                return MolangValue.text(action == null ? "" : action);
            }
            return MolangValue.text("");
        });
    }

    /* ---------------------------------------------------------------- */
    /* Action → built-in animation mapping                               */
    /* ---------------------------------------------------------------- */

    @Nullable
    private static String mapAction(Player player, String simpleName, Object action) {
        switch (simpleName) {
            case "Dodge":
                return directionSuffixed(player, action, "dodge");
            case "Roll":
                return directionSuffixed(player, action, "roll");
            case "WallJump":
                return wallJump(player);
            case "ClingToCliff":
                return clingToCliff(action);
            case "WallSlide":
                return wallSlide(player, action);
            case "HorizontalWallRun":
                return horizontalWallRun(player, action);
            case "Vault":
                return vault(action);
            case "Flipping":
                return flipping(player);
            case "FastRun":
                return "parcool:fast_running";
            case "ClimbUp":
                return "parcool:climb_up";
            case "VerticalWallRun":
                return "parcool:vertical_wall_run";
            case "Dive":
                return "parcool:dive_animation_host";
            case "FastSwim":
                return "parcool:fast_swim";
            case "Slide":
                return "parcool:sliding";
            case "JumpFromBar":
                return "parcool:jump_from_bar";
            case "RideZipline":
                return "parcool:ride_zipline";
            case "Tap":
                return "parcool:tap";
            case "CatLeap":
                return "parcool:cat_leap";
            case "HangDown":
                return "parcool:hang";
            case "ChargeJump":
                return chargeJump(action);
            default:
                return null;
        }
    }

    /* --- direction helpers (mirror ParCool animator naming) --- */

    @Nullable
    private static String directionSuffixed(Player player, Object action, String base) {
        // ParCool samples the movement keys when the action starts and keeps that
        // direction for its whole duration; once the keys are released the inputs
        // go back to ~0, so the direction must be remembered per action instance
        // (instances are long-lived session objects) rather than re-inferred per frame.
        Direction dir = ACTION_DIRECTION_MEMORY.computeIfAbsent(action, key -> {
            Direction inferred = movementDirection(player);
            return inferred != null ? inferred : Direction.FRONT;
        });
        switch (dir) {
            case FRONT:
                return "parcool:" + base + "_front";
            case BACK:
                return "parcool:" + base + "_back";
            case LEFT:
                return "parcool:" + base + "_left";
            case RIGHT:
                return "parcool:" + base + "_right";
        }
        return "parcool:" + base + "_front";
    }

    @Nullable
    private static String clingToCliff(Object action) {
        String facing = enumName(action, "getFacingDirection");
        if (facing == null) {
            return "parcool:cling_to_cliff";
        }
        switch (facing) {
            case "RightAgainstWall":
                return "parcool:cling_to_cliff_right";
            case "LeftAgainstWall":
                return "parcool:cling_to_cliff_left";
            default:
                return "parcool:cling_to_cliff";
        }
    }

    @Nullable
    private static String wallSlide(Player player, Object action) {
        // WallSlide leans toward a wall; left/right from the wall-side vector.
        String side = wallSide(action, "getLeanedWallDirection");
        if (side == null) {
            Direction dir = movementDirection(player);
            side = dir == Direction.LEFT ? "left" : dir == Direction.RIGHT ? "right" : "right";
        }
        return "parcool:wall_slide_" + side;
    }

    @Nullable
    private static String horizontalWallRun(Player player, Object action) {
        // Runs along a wall; pick by wall-side vector when available.
        String side = wallSide(action, "getRunningWallDirection");
        if (side == null) {
            side = wallSide(action, "getLeanedWallDirection");
        }
        if (side == null) {
            Direction dir = movementDirection(player);
            side = dir == Direction.LEFT ? "left" : dir == Direction.RIGHT ? "right" : "right";
        }
        return "parcool:horizontal_wall_run_" + side;
    }

    @Nullable
    private static String vault(Object action) {
        String current = enumName(action, "getCurrentAnimation");
        if (current == null) {
            return null;
        }
        switch (current) {
            case "SPEED_VAULT_RIGHT":
                return "parcool:speed_vault_right";
            case "SPEED_VAULT_LEFT":
                return "parcool:speed_vault_left";
            case "KONG_VAULT":
                return "parcool:kong_vault";
            default:
                return null;
        }
    }

    @Nullable
    private static String flipping(Player player) {
        // Flipping (front/back somersault) direction follows player movement input.
        Direction dir = movementDirection(player);
        return dir == Direction.BACK ? "parcool:flipping_back" : "parcool:flipping_front";
    }

    @Nullable
    private static String chargeJump(Object action) {
        // ChargeJump: charging (chargeTick>0 && !doing) plays the crouch charge,
        // a triggered jump plays the launched animation.
        if (booleanMethod(action, action.getClass().getName(), "isDoing")) {
            return "parcool:charge_jump";
        }
        return booleanMethod(action, action.getClass().getName(), "isCharging")
                ? "parcool:jump_charging" : null;
    }

    @Nullable
    private static String wallJump(Player player) {
        // Left/right relative to the wall is decided internally by ParCool; mirror
        // the strafe input when it points sideways, otherwise use the backward jump.
        Direction dir = movementDirection(player);
        if (dir == Direction.LEFT) {
            return "parcool:wall_jump_left";
        }
        if (dir == Direction.RIGHT) {
            return "parcool:wall_jump_right";
        }
        return "parcool:backward_wall_jump";
    }

    /* --- low-level direction extraction --- */

    @Nullable
    private static String enumName(Object action, String getter) {
        Class<?> owner = action.getClass();
        Optional<Method> m = ZERO_ARG_METHODS.computeIfAbsent(
                new MethodKey(owner, getter), key -> findMethod(key.owner(), key.name()));
        if (m.isEmpty()) {
            return null;
        }
        try {
            Object value = m.get().invoke(action);
            if (value instanceof Enum<?> e) {
                return e.name();
            }
            return value == null ? null : value.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static String wallSide(Object action, String getter) {
        Class<?> owner = action.getClass();
        Optional<Method> m = ZERO_ARG_METHODS.computeIfAbsent(
                new MethodKey(owner, getter), key -> findMethod(key.owner(), key.name()));
        if (m.isEmpty()) {
            return null;
        }
        try {
            Object vec = m.get().invoke(action);
            if (vec == null) {
                return null;
            }
            double dx;
            double dz;
            if (vec instanceof net.minecraft.world.phys.Vec3 v) {
                dx = v.x;
                dz = v.z;
            } else {
                Class<?> vecClass = vec.getClass();
                Optional<Method> mx = ZERO_ARG_METHODS.computeIfAbsent(
                        new MethodKey(vecClass, "x"), key -> findMethod(key.owner(), key.name()));
                Optional<Method> mz = ZERO_ARG_METHODS.computeIfAbsent(
                        new MethodKey(vecClass, "z"), key -> findMethod(key.owner(), key.name()));
                if (mx.isEmpty() || mz.isEmpty()) {
                    return null;
                }
                dx = (double) mx.get().invoke(vec);
                dz = (double) mz.get().invoke(vec);
            }
            if (dx == 0 && dz == 0) {
                return null;
            }
            // Wall-side vector in world space: map dominant axis sign to left/right.
            return Math.abs(dx) >= Math.abs(dz) ? (dx >= 0 ? "right" : "left") : (dz >= 0 ? "right" : "left");
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 玩家水平移动输入 → 方向。ParCool 的 dodge/roll 起始方向同样来自移动按键
     * （前后左右），此处用相同的输入信号；若输入不可用则回退 null（由调用方给默认）。
     */
    @Nullable
    private static Direction movementDirection(Player player) {
        try {
            if (player == null) {
                return null;
            }
            float forward = player.zza; // -1 back .. 1 front
            float strafe = player.xxa;  // -1 left .. 1 right
            if (Math.abs(forward) >= Math.abs(strafe)) {
                if (forward > 0.01f) {
                    return Direction.FRONT;
                }
                if (forward < -0.01f) {
                    return Direction.BACK;
                }
            }
            if (strafe > 0.01f) {
                return Direction.RIGHT;
            }
            if (strafe < -0.01f) {
                return Direction.LEFT;
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private enum Direction {
        FRONT, BACK, LEFT, RIGHT
    }
}
