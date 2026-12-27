package com.micaftic.morpher.core.compat.simpleplanes;

import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.entity.SpmVehicleEntity;
import com.micaftic.morpher.core.architectury.platform.Platform;
import net.minecraft.world.entity.Entity;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.lang.reflect.Method;
import java.util.Optional;

/**
 * Pure-reflection compatibility for Simple Planes (xyz.przemyk.simpleplanes.entities.PlaneEntity).
 */
public final class SimplePlanesCompat {
    private static final String MOD_ID = "simpleplanes";
    private static final String PLANE_CLASS = "xyz.przemyk.simpleplanes.entities.PlaneEntity";

    private static final boolean LOADED = detectLoaded();
    private static final Class<?> PLANE_TYPE;
    private static final Method GET_Q_CLIENT;
    private static final Method GET_Q;

    static {
        Class<?> type = null;
        Method getQc = null;
        Method getQ = null;
        if (LOADED) {
            try {
                type = Class.forName(PLANE_CLASS, false, SimplePlanesCompat.class.getClassLoader());
                try {
                    getQc = type.getMethod("getQ_Client");
                } catch (NoSuchMethodException ignored) {
                }
                try {
                    getQ = type.getMethod("getQ");
                } catch (NoSuchMethodException ignored) {
                }
            } catch (Throwable ignored) {
                type = null;
            }
        }
        PLANE_TYPE = type;
        GET_Q_CLIENT = getQc;
        GET_Q = getQ;
    }

    private SimplePlanesCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && PLANE_TYPE != null;
    }

    public static Optional<Vector3f> getSimplePlanesRotation(HostActionEvent<SpmVehicleEntity> event) {
        if (!isLoaded() || event == null || event.getAnimatable() == null) {
            return Optional.empty();
        }
        Entity entity = event.getAnimatable().getEntity();
        if (entity == null || !PLANE_TYPE.isInstance(entity)) {
            return Optional.empty();
        }
        try {
            Object qObj = GET_Q_CLIENT != null ? GET_Q_CLIENT.invoke(entity) : null;
            if (!(qObj instanceof Quaternionf q) && GET_Q != null) {
                qObj = GET_Q.invoke(entity);
            }
            if (qObj instanceof Quaternionf q) {
                Vector3f euler = q.getEulerAnglesXYZ(new Vector3f());
                return Optional.of(new Vector3f(
                        (float) Math.toDegrees(euler.x),
                        (float) Math.toDegrees(euler.y),
                        (float) Math.toDegrees(euler.z)));
            }
        } catch (Throwable ignored) {
        }
        return Optional.empty();
    }
}
