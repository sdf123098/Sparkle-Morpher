package com.micaftic.morpher.core.compat.gun.swarfare;

import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostPlayState;
import com.micaftic.morpher.client.entity.LivingAnimatable;
import com.micaftic.morpher.client.render.ModelScenePose;
import com.micaftic.morpher.core.api.PlatformAPI;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.spm.core.scene.CodedLoopMode;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Pure-reflection compatibility for Superb Warfare (1.20.1 / 1.21.1 Forge/NeoForge/ReFabricated).
 */
public final class SWarfareCompat {
    private static final String MOD_ID = "superbwarfare";
    private static final String GUN_ITEM_CLASS = "com.atsuishio.superbwarfare.item.gun.GunItem";
    private static final String GUN_DATA_CLASS = "com.atsuishio.superbwarfare.data.gun.GunData";
    private static final String CLIENT_EVENT_CLASS = "com.atsuishio.superbwarfare.event.ClientEventHandler";

    private static final boolean LOADED = detectLoaded();
    private static final Class<?> GUN_ITEM_TYPE;
    private static final Method GUN_DATA_FROM;
    private static final Method GUN_DATA_RELOADING;
    private static final Method GUN_DATA_CHARGING;
    private static final Field GUN_DATA_ZOOMING;
    private static final Method BOOLEAN_VALUE_GET;
    private static final Field CLIENT_ZOOM;
    private static final Field CLIENT_HOLDING_FIRE;
    private static final Method GET_GUN_ICON;

    static {
        Class<?> gunItemType = null;
        Method from = null, reloading = null, charging = null, boolGet = null, gunIcon = null;
        Field zooming = null, cZoom = null, cFire = null;
        if (LOADED) {
            try {
                ClassLoader cl = SWarfareCompat.class.getClassLoader();
                gunItemType = Class.forName(GUN_ITEM_CLASS, false, cl);
                try {
                    gunIcon = gunItemType.getMethod("getGunIcon", ItemStack.class);
                } catch (NoSuchMethodException ignored) {
                }
                Class<?> dataType = Class.forName(GUN_DATA_CLASS, false, cl);
                from = dataType.getMethod("from", ItemStack.class);
                reloading = dataType.getMethod("reloading");
                charging = dataType.getMethod("charging");
                try {
                    zooming = dataType.getField("zooming");
                    boolGet = zooming.getType().getMethod("get");
                } catch (Throwable ignored) {
                }
                try {
                    Class<?> ceh = Class.forName(CLIENT_EVENT_CLASS, false, cl);
                    cZoom = ceh.getField("zoom");
                    cFire = ceh.getField("holdingFireKey");
                } catch (Throwable ignored) {
                }
            } catch (Throwable ignored) {
                gunItemType = null;
            }
        }
        GUN_ITEM_TYPE = gunItemType;
        GUN_DATA_FROM = from;
        GUN_DATA_RELOADING = reloading;
        GUN_DATA_CHARGING = charging;
        GUN_DATA_ZOOMING = zooming;
        BOOLEAN_VALUE_GET = boolGet;
        CLIENT_ZOOM = cZoom;
        CLIENT_HOLDING_FIRE = cFire;
        GET_GUN_ICON = gunIcon;
    }

    private SWarfareCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return PlatformAPI.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && GUN_ITEM_TYPE != null;
    }

    public static boolean isGunItem(ItemStack itemStack) {
        return isLoaded() && itemStack != null && !itemStack.isEmpty() && GUN_ITEM_TYPE.isInstance(itemStack.getItem());
    }

    private static Object gunData(ItemStack stack) {
        if (!isGunItem(stack) || GUN_DATA_FROM == null) {
            return null;
        }
        try {
            return GUN_DATA_FROM.invoke(null, stack);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isLocalPlayer(LivingEntity entity) {
        Minecraft mc = Minecraft.getInstance();
        return mc != null && entity != null && entity == mc.player;
    }

    public static boolean isPlayerAiming(Player player) {
        if (!isLoaded() || player == null || !isGunItem(player.getMainHandItem())) {
            return false;
        }
        if (isLocalPlayer(player) && CLIENT_ZOOM != null) {
            try {
                if (CLIENT_ZOOM.getBoolean(null)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        Object data = gunData(player.getMainHandItem());
        if (data != null && GUN_DATA_ZOOMING != null && BOOLEAN_VALUE_GET != null) {
            try {
                Object bv = GUN_DATA_ZOOMING.get(data);
                if (bv != null && Boolean.TRUE.equals(BOOLEAN_VALUE_GET.invoke(bv))) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static boolean isReloading(Object data) {
        if (data == null) {
            return false;
        }
        try {
            if (GUN_DATA_RELOADING != null && Boolean.TRUE.equals(GUN_DATA_RELOADING.invoke(data))) {
                return true;
            }
            if (GUN_DATA_CHARGING != null && Boolean.TRUE.equals(GUN_DATA_CHARGING.invoke(data))) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static void applyGunTransform(ItemStack stack, ModelScenePose model, LivingEntity entity, PoseStack poseStack, int packedLightIn, float partialTicks) {
    }

    public static @Nullable HostPlayState.Decision handleTaczAnim(
            LivingEntity entity,
            HostActionEvent<? extends LivingAnimatable<? extends LivingEntity>> event,
            String animation,
            CodedLoopMode loopType) {
        if (!isLoaded() || entity == null || event == null || event.getController() == null || !isGunItem(entity.getMainHandItem())) {
            return null;
        }
        String prefixed = "tac:" + animation;
        if (event.getAnimatable().getAnimation(prefixed) != null) {
            event.getController().setAnimation(prefixed, loopType);
            return HostPlayState.Decision.CONTINUE;
        }
        if (event.getAnimatable().getAnimation(animation) != null) {
            event.getController().setAnimation(animation, loopType);
            return HostPlayState.Decision.CONTINUE;
        }
        return null;
    }

    private static @Nullable HostPlayState.Decision playFirstMatch(
            HostActionEvent<? extends LivingAnimatable<? extends LivingEntity>> event,
            CodedLoopMode loopMode,
            String... candidates) {
        for (String name : candidates) {
            if (event.getAnimatable().getAnimation(name) != null) {
                event.getController().setAnimation(name, loopMode);
                return HostPlayState.Decision.CONTINUE;
            }
        }
        return null;
    }

    public static @Nullable HostPlayState.Decision handleGunHoldAnim(
            ItemStack stack,
            HostActionEvent<? extends LivingAnimatable<? extends LivingEntity>> event) {
        if (!isLoaded() || event == null || event.getController() == null || !isGunItem(stack)) {
            return null;
        }
        LivingEntity entity = event.getAnimatable().getEntity();
        if (entity == null) {
            return HostPlayState.Decision.STOP;
        }
        boolean aiming = entity instanceof Player player && isPlayerAiming(player);
        boolean moving = Math.abs(event.getLimbSwingAmount()) > 0.05D;
        boolean prone = !entity.isSwimming() && entity.getPose() == Pose.SWIMMING;
        if (prone) {
            return playFirstMatch(event, CodedLoopMode.LOOP,
                    aiming ? "tac:aim_prone" : (moving ? "tac:walk_prone" : "tac:hold_prone"),
                    "tac:hold_rifle");
        }
        if (aiming) {
            return playFirstMatch(event, CodedLoopMode.LOOP, "tac:aim_rifle", "tac:aim", "tac:hold_rifle");
        }
        if (entity.onGround() && entity.isSprinting()) {
            return playFirstMatch(event, CodedLoopMode.LOOP, "tac:run_rifle", "tac:run", "tac:hold_rifle");
        }
        return playFirstMatch(event, CodedLoopMode.LOOP, moving ? "tac:walk_rifle" : "tac:hold_rifle", "tac:hold");
    }

    public static @Nullable HostPlayState.Decision handleGunActionAnim(
            ItemStack stack,
            HostActionEvent<? extends LivingAnimatable<? extends LivingEntity>> event) {
        if (!isLoaded() || event == null || event.getController() == null || !isGunItem(stack)) {
            return null;
        }
        LivingEntity entity = event.getAnimatable().getEntity();
        if (entity == null) {
            return HostPlayState.Decision.STOP;
        }
        Object data = gunData(stack);
        if (isReloading(data)) {
            return playFirstMatch(event, CodedLoopMode.PLAY_ONCE, "tac:reload_rifle", "tac:reload");
        }
        boolean firing = false;
        if (isLocalPlayer(entity) && CLIENT_HOLDING_FIRE != null) {
            try {
                firing = CLIENT_HOLDING_FIRE.getBoolean(null);
            } catch (Throwable ignored) {
            }
        }
        if (firing) {
            return playFirstMatch(event, CodedLoopMode.PLAY_ONCE, "tac:shoot_rifle", "tac:shoot");
        }
        return HostPlayState.Decision.CONTINUE;
    }

    public static ResourceLocation getGunTexture(ItemStack stack) {
        if (!isGunItem(stack) || GET_GUN_ICON == null) {
            return null;
        }
        try {
            if (GET_GUN_ICON.invoke(stack.getItem(), stack) instanceof ResourceLocation id) {
                return id;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
