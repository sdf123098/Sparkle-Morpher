package com.micaftic.morpher.core.compat.create;

import com.micaftic.morpher.client.core.HostMolangSink;
import com.micaftic.morpher.core.architectury.platform.Platform;
import dev.spm.core.scene.MolangValue;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/**
 * Pure-reflection compatibility for Create (AbstractContraptionEntity).
 */
public final class CreateCompat {
    private static final String MOD_ID = "create";
    private static final String CONTRAPTION_CLASS = "com.simibubi.create.content.contraptions.AbstractContraptionEntity";

    private static final boolean LOADED = detectLoaded();
    private static final Class<?> CONTRAPTION_TYPE;

    static {
        Class<?> type = null;
        if (LOADED) {
            try {
                type = Class.forName(CONTRAPTION_CLASS, false, CreateCompat.class.getClassLoader());
            } catch (Throwable ignored) {
                type = null;
            }
        }
        CONTRAPTION_TYPE = type;
    }

    private CreateCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && CONTRAPTION_TYPE != null;
    }

    public static boolean isPlayerOnCreateContraption(Player player) {
        if (!isLoaded() || player == null) {
            return false;
        }
        Entity vehicle = player.getVehicle();
        return vehicle != null && CONTRAPTION_TYPE.isInstance(vehicle);
    }

    public static void registerCreateFunctions(HostMolangSink binding) {
        // PlayerSkyhookRenderer does not expose a public query API in Create 6.x.
        binding.var("create_hanging_skyhook", event -> MolangValue.bool(false));
    }
}
