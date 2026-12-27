package com.micaftic.morpher.core.compat.immersiveaircraft;

import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.entity.SpmVehicleEntity;
import com.micaftic.morpher.core.architectury.platform.Platform;
import net.minecraft.world.entity.Entity;
import org.joml.Vector3f;

import java.lang.reflect.Method;
import java.util.Optional;

/**
 * Pure-reflection compatibility for Immersive Aircraft (immersive_aircraft.entity.VehicleEntity).
 */
public final class ImmersiveAirCraftCompat {
    private static final String MOD_ID = "immersive_aircraft";
    private static final String VEHICLE_CLASS = "immersive_aircraft.entity.VehicleEntity";

    private static final boolean LOADED = detectLoaded();
    private static final Class<?> VEHICLE_TYPE;
    private static final Method GET_ROLL_PARTIAL;
    private static final Method GET_ROLL;

    static {
        Class<?> type = null;
        Method getRollPt = null;
        Method getRoll = null;
        if (LOADED) {
            try {
                type = Class.forName(VEHICLE_CLASS, false, ImmersiveAirCraftCompat.class.getClassLoader());
                try {
                    getRollPt = type.getMethod("getRoll", float.class);
                } catch (NoSuchMethodException ignored) {
                }
                try {
                    getRoll = type.getMethod("getRoll");
                } catch (NoSuchMethodException ignored) {
                }
            } catch (Throwable ignored) {
                type = null;
            }
        }
        VEHICLE_TYPE = type;
        GET_ROLL_PARTIAL = getRollPt;
        GET_ROLL = getRoll;
    }

    private ImmersiveAirCraftCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && VEHICLE_TYPE != null;
    }

    public static Optional<Vector3f> getAircraftRotation(HostActionEvent<SpmVehicleEntity> event) {
        if (!isLoaded() || event == null || event.getAnimatable() == null) {
            return Optional.empty();
        }
        Entity entity = event.getAnimatable().getEntity();
        if (entity == null || !VEHICLE_TYPE.isInstance(entity)) {
            return Optional.empty();
        }
        try {
            float roll = 0f;
            if (GET_ROLL_PARTIAL != null && GET_ROLL_PARTIAL.invoke(entity, event.getPartialTick()) instanceof Number n) {
                roll = n.floatValue();
            } else if (GET_ROLL != null && GET_ROLL.invoke(entity) instanceof Number n) {
                roll = n.floatValue();
            }
            return Optional.of(new Vector3f(entity.getXRot(), entity.getYRot(), roll));
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }
}
