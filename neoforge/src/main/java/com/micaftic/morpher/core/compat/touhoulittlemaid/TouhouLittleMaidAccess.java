package com.micaftic.morpher.core.compat.touhoulittlemaid;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Soft-link access to the official Touhou Little Maid build. */
public final class TouhouLittleMaidAccess {
    static final String MOD_ID = "touhou_little_maid";
    private static final boolean LOADED = detectLoaded();

    private static final ConcurrentMap<MemberKey, Optional<Method>> METHODS = new ConcurrentHashMap<>();
    private static final ConcurrentMap<MemberKey, Optional<Field>> FIELDS = new ConcurrentHashMap<>();
    private static volatile Optional<Method> gomokuRankMethod;

    private TouhouLittleMaidAccess() {
    }

    private static boolean detectLoaded() {
        try {
            return ModList.get().isLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED;
    }

    public static boolean isMaid(Entity entity) {
        return hasEntityId(entity, "maid");
    }

    public static boolean isYsmModel(Entity entity) {
        return isMaid(entity) && bool(invoke(entity, "isYsmModel"), false);
    }

    public static String getYsmModelId(Entity entity) {
        return isYsmModel(entity) ? string(invoke(entity, "getYsmModelId"), "") : "";
    }

    public static String getYsmModelTexture(Entity entity) {
        return isYsmModel(entity) ? string(invoke(entity, "getYsmModelTexture"), "") : "";
    }

    public static boolean isChair(Entity entity) {
        return hasEntityId(entity, "chair");
    }

    public static boolean isSit(Entity entity) {
        return hasEntityId(entity, "sit");
    }

    public static boolean isBroom(Entity entity) {
        return hasEntityId(entity, "broom");
    }

    public static boolean isGohei(Item item) {
        if (!isLoaded() || item == null) {
            return false;
        }
        Identifier id = BuiltInRegistries.ITEM.getKey(item);
        return id != null && MOD_ID.equals(id.getNamespace())
                && ("hakurei_gohei".equals(id.getPath()) || "sanae_gohei".equals(id.getPath()));
    }

    public static String getChairModelId(Entity entity) {
        return isChair(entity) ? string(invoke(entity, "getModelId"), "") : "";
    }

    public static String getJoyType(Entity entity) {
        return isSit(entity) ? string(invoke(entity, "getJoyType"), "") : "";
    }

    public static boolean isBegging(Entity entity) {
        return bool(maidInvoke(entity, "isBegging"), false);
    }

    public static boolean isSitting(Entity entity) {
        return bool(maidInvoke(entity, "isMaidInSittingPose"), false);
    }

    public static boolean hasBackpack(Entity entity) {
        return bool(maidInvoke(entity, "hasBackpack"), false);
    }

    public static int getFavorability(Entity entity) {
        return integer(maidInvoke(entity, "getFavorability"), 0);
    }

    public static int getFavorabilityLevel(Entity entity) {
        return integer(invoke(maidInvoke(entity, "getFavorabilityManager"), "getLevel"), 0);
    }

    public static String getTaskId(Entity entity) {
        return string(invoke(maidInvoke(entity, "getTask"), "getUid"), "");
    }

    public static String getSchedule(Entity entity) {
        Object schedule = maidInvoke(entity, "getSchedule");
        return schedule == null ? "" : schedule.toString().toLowerCase(Locale.ENGLISH);
    }

    public static String getActivity(Entity entity) {
        return string(invoke(maidInvoke(entity, "getScheduleDetail"), "getName"), "");
    }

    public static int getGomokuWinCount(Entity entity) {
        return integer(invoke(gameManager(entity), "getGomokuWinCount"), 0);
    }

    public static int getGomokuRank(Entity entity) {
        if (!isMaid(entity)) {
            return 1;
        }
        Method method = rankMethod(entity);
        if (method == null) {
            return 1;
        }
        try {
            return integer(method.invoke(null, entity), 1);
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return 1;
        }
    }

    public static String getGameState(Entity entity) {
        if (!isMaid(entity) || !isSit(entity.getVehicle())) {
            return "";
        }
        Object manager = gameManager(entity);
        if (bool(invoke(manager, "isWin"), false)) {
            return "win";
        }
        return bool(invoke(manager, "isLost"), false) ? "lost" : "";
    }

    public static String getBackpackType(Entity entity) {
        return string(invoke(maidInvoke(entity, "getMaidBackpackType"), "getId"), "");
    }

    public static boolean isRenderState(Entity entity, String expected) {
        if (!isMaid(entity)) {
            return false;
        }
        Object state = field(entity, "renderState");
        if (state == null) {
            state = invoke(entity, "getRenderState");
        }
        return state == null ? "ENTITY".equals(expected) : expected.equalsIgnoreCase(state.toString());
    }

    public static String getBackpackShowItem(Entity entity) {
        Object value = maidInvoke(entity, "getBackpackShowItem");
        if (!(value instanceof ItemStack stack) || stack.isEmpty()) {
            return "";
        }
        Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id == null ? "" : id.toString();
    }

    public static boolean hasFishingHook(Entity entity) {
        return bool(maidInvoke(entity, "hasFishingHook"), false);
    }

    public static boolean isOwnedBy(Entity entity, net.minecraft.world.entity.player.Player player) {
        if (!isMaid(entity) || player == null) return false;
        return player.getAbilities().instabuild || player.getUUID().equals(resolveOwnerUuid(entity));
    }

    /**
     * TLM 1.21.1 and earlier exposes {@code getOwnerUUID()}; Orihime 26.1.2+ replaced it with the
     * vanilla {@code getOwnerReference()} (an {@code EntityReference<LivingEntity>}) whose UUID is
     * read via {@code getUUID()}. Supporting both keeps the soft-link working across TLM versions.
     */
    private static UUID resolveOwnerUuid(Entity entity) {
        if (maidInvoke(entity, "getOwnerUUID") instanceof UUID uuid) {
            return uuid;
        }
        Object reference = maidInvoke(entity, "getOwnerReference");
        return invoke(reference, "getUUID") instanceof UUID uuid ? uuid : null;
    }

    public static String getGameAnimation(Entity entity) {
        if (isBegging(entity)) return "beg";
        return switch (getGameState(entity)) {
            case "win" -> "game_win";
            case "lost" -> "game_lost";
            default -> "";
        };
    }

    public static String getRenderAnimation(Entity entity) {
        if (isRenderState(entity, "STATUE")) return "statue";
        return isRenderState(entity, "GARAGE_KIT") ? "garage_kit" : "";
    }

    private static Object gameManager(Entity entity) {
        return maidInvoke(entity, "getGameManager", "getGameRecordManager");
    }

    private static Object maidInvoke(Entity entity, String... names) {
        return isMaid(entity) ? invoke(entity, names) : null;
    }

    private static boolean hasEntityId(Entity entity, String path) {
        if (!isLoaded() || entity == null) {
            return false;
        }
        Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return id != null && MOD_ID.equals(id.getNamespace()) && path.equals(id.getPath());
    }

    private static Object invoke(Object target, String... names) {
        if (target == null) {
            return null;
        }
        Class<?> type = target.getClass();
        for (String name : names) {
            MemberKey key = new MemberKey(type, name);
            Method method = METHODS.computeIfAbsent(key, TouhouLittleMaidAccess::findMethod).orElse(null);
            if (method != null) {
                try {
                    return method.invoke(target);
                } catch (ReflectiveOperationException | LinkageError ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    private static Optional<Method> findMethod(MemberKey key) {
        for (Method method : key.owner().getMethods()) {
            if (method.getName().equals(key.name()) && method.getParameterCount() == 0) {
                return Optional.of(method);
            }
        }
        return Optional.empty();
    }

    private static Object field(Object target, String name) {
        MemberKey key = new MemberKey(target.getClass(), name);
        Field field = FIELDS.computeIfAbsent(key, TouhouLittleMaidAccess::findField).orElse(null);
        if (field == null) {
            return null;
        }
        try {
            return field.get(target);
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return null;
        }
    }

    private static Optional<Field> findField(MemberKey key) {
        try {
            return Optional.of(key.owner().getField(key.name()));
        } catch (NoSuchFieldException | LinkageError ignored) {
            return Optional.empty();
        }
    }

    private static Method rankMethod(Entity maid) {
        Optional<Method> cached = gomokuRankMethod;
        if (cached == null) {
            synchronized (TouhouLittleMaidAccess.class) {
                cached = gomokuRankMethod;
                if (cached == null) {
                    cached = findRankMethod(maid);
                    gomokuRankMethod = cached;
                }
            }
        }
        return cached.orElse(null);
    }

    private static Optional<Method> findRankMethod(Entity maid) {
        try {
            Class<?> type = Class.forName(
                    "com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidGomokuAI",
                    false,
                    maid.getClass().getClassLoader()
            );
            for (Method method : type.getMethods()) {
                if (method.getName().equals("getRank") && Modifier.isStatic(method.getModifiers())
                        && method.getParameterCount() == 1 && method.getParameterTypes()[0].isInstance(maid)) {
                    return Optional.of(method);
                }
            }
        } catch (ClassNotFoundException | LinkageError ignored) {
        }
        return Optional.empty();
    }

    private static boolean bool(Object value, boolean fallback) {
        return value instanceof Boolean result ? result : fallback;
    }

    private static int integer(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static String string(Object value, String fallback) {
        return value == null ? fallback : value.toString();
    }

    private record MemberKey(Class<?> owner, String name) {
    }
}
