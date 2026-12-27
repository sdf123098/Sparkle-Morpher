package com.micaftic.morpher.core.compat.swem;

import com.micaftic.morpher.client.core.HostMolangSink;
import com.micaftic.morpher.core.architectury.platform.Platform;
import dev.spm.core.scene.MolangValue;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Pure-reflection compatibility for Star Worm Equestrian Mod (SWEMHorseEntityBase).
 */
public final class SWEMCompat {
    private static final String MOD_ID = "swem";
    private static final String HORSE_CLASS = "com.alaharranhonor.swem.forge.entities.horse.SWEMHorseEntityBase";

    private static final boolean LOADED = detectLoaded();
    private static final Class<?> HORSE_TYPE;
    private static final Method GET_GAIT;

    static {
        Class<?> type = null;
        Method getGait = null;
        if (LOADED) {
            try {
                type = Class.forName(HORSE_CLASS, false, SWEMCompat.class.getClassLoader());
                getGait = type.getMethod("getGait");
            } catch (Throwable ignored) {
                type = null;
                getGait = null;
            }
        }
        HORSE_TYPE = type;
        GET_GAIT = getGait;
    }

    private SWEMCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && HORSE_TYPE != null && GET_GAIT != null;
    }

    public static String getHorseGaitName(LivingEntity livingEntity) {
        if (!isLoaded() || livingEntity == null) {
            return "";
        }
        Entity target = livingEntity.getVehicle();
        if (target == null) {
            target = livingEntity;
        }
        if (!HORSE_TYPE.isInstance(target)) {
            return "";
        }
        try {
            Object gait = GET_GAIT.invoke(target);
            if (gait instanceof Enum<?> e) {
                return e.name().toLowerCase(Locale.ROOT);
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    public static void registerControllerFunctions(HostMolangSink sink) {
        sink.var("swem_is_ride", event -> {
            if (!isLoaded() || !(event.getAnimatable().getEntity() instanceof LivingEntity living)) {
                return MolangValue.bool(false);
            }
            Entity vehicle = living.getVehicle();
            return MolangValue.bool(vehicle != null && HORSE_TYPE.isInstance(vehicle));
        });
        sink.var("swem_state", event -> {
            if (!isLoaded() || !(event.getAnimatable().getEntity() instanceof LivingEntity living)) {
                return MolangValue.text("");
            }
            return MolangValue.text(getHorseGaitName(living));
        });
    }
}
