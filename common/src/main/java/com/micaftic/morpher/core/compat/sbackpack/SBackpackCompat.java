package com.micaftic.morpher.core.compat.sbackpack;

import com.micaftic.morpher.client.core.HostMolangSink;
import com.micaftic.morpher.core.architectury.platform.Platform;
import dev.spm.core.scene.MolangValue;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.apache.commons.lang3.tuple.Pair;

import java.lang.reflect.Method;
import java.util.Optional;

/**
 * Pure-reflection compatibility for Sophisticated Backpacks (PlayerInventoryProvider.getBackpackFromRendered).
 */
public final class SBackpackCompat {
    private static final String MOD_ID = "sophisticatedbackpacks";
    private static final String PROVIDER_CLASS = "net.p3pp3rf1y.sophisticatedbackpacks.util.PlayerInventoryProvider";
    private static final String RENDER_INFO_CLASS = "net.p3pp3rf1y.sophisticatedbackpacks.util.PlayerInventoryProvider$RenderInfo";

    private static final boolean LOADED = detectLoaded();
    private static final Method PROVIDER_GET;
    private static final Method GET_RENDERED;
    private static final Method GET_BACKPACK;

    static {
        Method pGet = null, getRend = null, getBp = null;
        if (LOADED) {
            try {
                ClassLoader cl = SBackpackCompat.class.getClassLoader();
                Class<?> prov = Class.forName(PROVIDER_CLASS, false, cl);
                pGet = prov.getMethod("get");
                getRend = prov.getMethod("getBackpackFromRendered", Player.class);
                Class<?> ri = Class.forName(RENDER_INFO_CLASS, false, cl);
                getBp = ri.getMethod("getBackpack");
            } catch (Throwable ignored) {
                pGet = null;
                getRend = null;
                getBp = null;
            }
        }
        PROVIDER_GET = pGet;
        GET_RENDERED = getRend;
        GET_BACKPACK = getBp;
    }

    private SBackpackCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && PROVIDER_GET != null && GET_RENDERED != null && GET_BACKPACK != null;
    }

    public static void setupRenderLayers() {
    }

    public static Optional<Pair<String, String>> getInCompatibleInfo() {
        return Optional.empty();
    }

    public static void registerControllerFunctions(HostMolangSink binding) {
        binding.var("has_sophisticated_backpack", event -> {
            if (event.getAnimatable().getEntity() instanceof LivingEntity living) {
                return MolangValue.bool(!getBackpackItem(living).isEmpty());
            }
            return MolangValue.bool(false);
        });
    }

    public static ItemStack getBackpackItem(LivingEntity livingEntity) {
        if (!isLoaded() || !(livingEntity instanceof Player player)) {
            return ItemStack.EMPTY;
        }
        try {
            Object provider = PROVIDER_GET.invoke(null);
            if (provider != null && GET_RENDERED.invoke(provider, player) instanceof Optional<?> opt && opt.isPresent()) {
                if (GET_BACKPACK.invoke(opt.get()) instanceof ItemStack stack && !stack.isEmpty()) {
                    return stack;
                }
            }
        } catch (Throwable ignored) {
        }
        return ItemStack.EMPTY;
    }
}
