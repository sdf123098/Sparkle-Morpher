package com.micaftic.morpher.core.compat.bettercombat;

import com.micaftic.morpher.client.core.HostMolangSink;
import com.micaftic.morpher.core.architectury.platform.Platform;
import dev.spm.core.scene.MolangValue;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Pure-reflection compatibility for Better Combat (1.20.1 - 26.3).
 * Subscribes to BetterCombatClientEvents.ATTACK_START via dynamic Proxy to capture active attack animation names.
 */
public final class BetterCombatCompat {
    private static final String MOD_ID = "bettercombat";
    private static final String EVENTS_CLASS = "net.bettercombat.api.client.BetterCombatClientEvents";
    private static final String LISTENER_CLASS = "net.bettercombat.api.client.BetterCombatClientEvents$PlayerAttackStart";
    private static final long ANIMATION_TTL_NANOS = 1_200_000_000L;

    private record AttackRecord(String animation, long expireAtNanos) {
    }

    private static final boolean LOADED = detectLoaded();
    private static final boolean HOOKED;
    private static final ConcurrentMap<UUID, AttackRecord> ACTIVE_ATTACKS = new ConcurrentHashMap<>();

    static {
        boolean hooked = false;
        if (LOADED) {
            try {
                ClassLoader cl = BetterCombatCompat.class.getClassLoader();
                Class<?> events = Class.forName(EVENTS_CLASS, false, cl);
                Class<?> listenerType = Class.forName(LISTENER_CLASS, false, cl);
                Field startField = events.getField("ATTACK_START");
                Object publisher = startField.get(null);
                if (publisher != null) {
                    Method register = publisher.getClass().getMethod("register", Object.class);
                    Object proxy = Proxy.newProxyInstance(
                            cl,
                            new Class<?>[]{listenerType},
                            (p, method, args) -> {
                                if ("onPlayerAttackStart".equals(method.getName()) && args != null && args.length >= 2) {
                                    recordAttack(args[0], args[1]);
                                }
                                return null;
                            });
                    register.invoke(publisher, proxy);
                    hooked = true;
                }
            } catch (Throwable ignored) {
                hooked = false;
            }
        }
        HOOKED = hooked;
    }

    private BetterCombatCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void recordAttack(Object playerObj, Object handObj) {
        if (!(playerObj instanceof LivingEntity living) || handObj == null) {
            return;
        }
        try {
            Method attackMethod = handObj.getClass().getMethod("attack");
            Object attackObj = attackMethod.invoke(handObj);
            if (attackObj == null) {
                return;
            }
            Method animMethod = attackObj.getClass().getMethod("animation");
            if (animMethod.invoke(attackObj) instanceof String anim && !anim.isEmpty()) {
                ACTIVE_ATTACKS.put(living.getUUID(), new AttackRecord(anim, System.nanoTime() + ANIMATION_TTL_NANOS));
            }
        } catch (Throwable ignored) {
        }
    }

    public static boolean isLoaded() {
        return LOADED && HOOKED;
    }

    public static String getCurrentAnimation(LivingEntity entity) {
        if (!isLoaded() || entity == null) {
            return "";
        }
        UUID id = entity.getUUID();
        AttackRecord rec = ACTIVE_ATTACKS.get(id);
        if (rec == null) {
            return "";
        }
        if (System.nanoTime() > rec.expireAtNanos() && !entity.swinging) {
            ACTIVE_ATTACKS.remove(id, rec);
            return "";
        }
        return rec.animation();
    }

    public static void registerBindings(HostMolangSink binding) {
        binding.var("bcombat_attack_animation", event -> {
            if (event.getAnimatable().getEntity() instanceof LivingEntity living) {
                return MolangValue.text(getCurrentAnimation(living));
            }
            return MolangValue.text("");
        });
    }
}
