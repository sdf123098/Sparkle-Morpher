package com.micaftic.morpher.core.compat.gun.tacz;

import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostMolangSink;
import com.micaftic.morpher.client.core.HostPlayState;
import com.micaftic.morpher.client.entity.LivingAnimatable;
import com.micaftic.morpher.client.render.ModelScenePose;
import com.micaftic.morpher.core.architectury.platform.Platform;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.spm.core.scene.CodedLoopMode;
import dev.spm.core.scene.MolangValue;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.Optional;

/**
 * Pure-reflection NeoForge compatibility for TaCZ 26.x (e.g., [UNOFFICIAL]TaCZ Renovated 1.2.0-R1).
 * Keeps NeoForge offline-buildable without pinning an external CurseForge JAR.
 */
public final class TacCompat {
    private static final String MOD_ID = "tacz";
    private static final boolean LOADED = detectLoaded();

    private static final Class<?> IGUN_TYPE;
    private static final Method GET_IGUN_OR_NULL;
    private static final Method GET_GUN_ID;
    private static final Method GET_MAIN_HAND_FIRE_MODE;
    private static final Class<?> IGUN_OP_TYPE;
    private static final Method OP_SHOOT_COOLDOWN;
    private static final Method OP_AIMING_PROGRESS;
    private static final Method OP_RELOAD_STATE;
    private static final Method OP_MELEE_COOLDOWN;
    private static final Method OP_DRAW_COOLDOWN;
    private static final Class<?> ICLIENT_OP_TYPE;
    private static final Method CLIENT_SHOOT_COOLDOWN;
    private static final Method GET_COMMON_GUN_INDEX;
    private static final Method INDEX_GET_TYPE;
    private static final Method VIEWMODEL_ACTIVE;

    static {
        Class<?> igun = null, igunOp = null, iclientOp = null;
        Method getOrNull = null, getGunId = null, getFireMode = null;
        Method shootCd = null, aimProg = null, reloadState = null, meleeCd = null, drawCd = null;
        Method clientShootCd = null, getIndex = null, idxType = null, vmActive = null;
        if (LOADED) {
            ClassLoader cl = TacCompat.class.getClassLoader();
            try {
                igun = Class.forName("com.tacz.guns.api.item.IGun", false, cl);
                getOrNull = igun.getMethod("getIGunOrNull", ItemStack.class);
                getGunId = igun.getMethod("getGunId", ItemStack.class);
                getFireMode = igun.getMethod("getMainHandFireMode", LivingEntity.class);

                igunOp = Class.forName("com.tacz.guns.api.entity.IGunOperator", false, cl);
                shootCd = igunOp.getMethod("getSynShootCoolDown");
                aimProg = igunOp.getMethod("getSynAimingProgress");
                reloadState = igunOp.getMethod("getSynReloadState");
                meleeCd = igunOp.getMethod("getSynMeleeCoolDown");
                drawCd = igunOp.getMethod("getSynDrawCoolDown");

                try {
                    iclientOp = Class.forName("com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator", false, cl);
                    clientShootCd = iclientOp.getMethod("getClientShootCoolDown");
                } catch (Throwable ignored) {
                }
                try {
                    Class<?> api = Class.forName("com.tacz.guns.api.TimelessAPI", false, cl);
                    getIndex = api.getMethod("getCommonGunIndex", Identifier.class);
                    Class<?> indexCls = Class.forName("com.tacz.guns.resource.index.CommonGunIndex", false, cl);
                    idxType = indexCls.getMethod("getType");
                } catch (Throwable ignored) {
                }
                try {
                    vmActive = Class.forName("com.tacz.guns.compat.firstperson.FirstPersonAnimationCompat", false, cl)
                            .getMethod("shouldUseTaczRenderer", LocalPlayer.class);
                } catch (Throwable ignored) {
                }
            } catch (Throwable ignored) {
                igun = null;
            }
        }
        IGUN_TYPE = igun;
        GET_IGUN_OR_NULL = getOrNull;
        GET_GUN_ID = getGunId;
        GET_MAIN_HAND_FIRE_MODE = getFireMode;
        IGUN_OP_TYPE = igunOp;
        OP_SHOOT_COOLDOWN = shootCd;
        OP_AIMING_PROGRESS = aimProg;
        OP_RELOAD_STATE = reloadState;
        OP_MELEE_COOLDOWN = meleeCd;
        OP_DRAW_COOLDOWN = drawCd;
        ICLIENT_OP_TYPE = iclientOp;
        CLIENT_SHOOT_COOLDOWN = clientShootCd;
        GET_COMMON_GUN_INDEX = getIndex;
        INDEX_GET_TYPE = idxType;
        VIEWMODEL_ACTIVE = vmActive;
    }

    private TacCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && IGUN_TYPE != null && GET_IGUN_OR_NULL != null && IGUN_OP_TYPE != null;
    }

    private static Object getGunOrNull(ItemStack stack) {
        if (!isLoaded() || stack == null || stack.isEmpty()) {
            return null;
        }
        try {
            return GET_IGUN_OR_NULL.invoke(null, stack);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static @Nullable Object operatorLiving(HostActionEvent<?> event) {
        if (!isLoaded() || event == null || event.getAnimatable() == null) {
            return null;
        }
        if (event.getAnimatable().getEntity() instanceof LivingEntity living && IGUN_OP_TYPE.isInstance(living)) {
            return living;
        }
        return null;
    }

    private static long longMethod(Object target, Method m) {
        if (target == null || m == null) return 0L;
        try {
            return m.invoke(target) instanceof Number n ? n.longValue() : 0L;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static float floatMethod(Object target, Method m) {
        if (target == null || m == null) return 0.0F;
        try {
            return m.invoke(target) instanceof Number n ? n.floatValue() : 0.0F;
        } catch (Throwable ignored) {
            return 0.0F;
        }
    }

    private static boolean isReloading(Object operator) {
        if (operator == null || OP_RELOAD_STATE == null) return false;
        try {
            Object state = OP_RELOAD_STATE.invoke(operator);
            if (state != null) {
                Method cd = state.getClass().getMethod("getCountDown");
                return cd.invoke(state) instanceof Number n && n.longValue() > 0;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static Identifier gunIdentifier(ItemStack stack) {
        Object gun = getGunOrNull(stack);
        if (gun == null || GET_GUN_ID == null) return null;
        try {
            return GET_GUN_ID.invoke(gun, stack) instanceof Identifier id ? id : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String getGunId(ItemStack stack) {
        Identifier id = gunIdentifier(stack);
        return id == null ? "" : id.toString();
    }

    private static String getGunType(ItemStack stack) {
        Identifier id = gunIdentifier(stack);
        if (id == null || GET_COMMON_GUN_INDEX == null || INDEX_GET_TYPE == null) return "";
        try {
            if (GET_COMMON_GUN_INDEX.invoke(null, id) instanceof Optional<?> opt && opt.isPresent()) {
                return INDEX_GET_TYPE.invoke(opt.get()) instanceof String t ? t : "";
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    public static boolean ownsFirstPersonViewmodel(LivingEntity entity) {
        if (!isLoaded() || !(entity instanceof LocalPlayer player)) return false;
        if (VIEWMODEL_ACTIVE != null) {
            try {
                return Boolean.TRUE.equals(VIEWMODEL_ACTIVE.invoke(null, player));
            } catch (Throwable ignored) {
            }
        }
        return getGunOrNull(player.getMainHandItem()) != null;
    }

    public static void registerControllerFunctions(HostMolangSink binding) {
        if (!isLoaded()) {
            binding.var("tac_hold_gun", event -> MolangValue.bool(false));
            binding.var("tac_gun_type", event -> MolangValue.text(""));
            binding.var("tac_gun_id", event -> MolangValue.text(""));
            binding.var("tac_is_fire", event -> MolangValue.bool(false));
            binding.var("tac_is_aim", event -> MolangValue.bool(false));
            binding.var("tac_is_reload", event -> MolangValue.bool(false));
            binding.var("tac_is_melee", event -> MolangValue.bool(false));
            binding.var("tac_is_draw", event -> MolangValue.bool(false));
            binding.var("tac_fire_mode", event -> MolangValue.text(""));
            return;
        }
        binding.var("tac_hold_gun", event -> MolangValue.bool(
                event.getAnimatable().getEntity() instanceof LivingEntity living && IGUN_TYPE.isInstance(living.getMainHandItem().getItem())));
        binding.var("tac_gun_type", event -> MolangValue.text(
                event.getAnimatable().getEntity() instanceof LivingEntity living ? getGunType(living.getMainHandItem()) : ""));
        binding.var("tac_gun_id", event -> MolangValue.text(
                event.getAnimatable().getEntity() instanceof LivingEntity living ? getGunId(living.getMainHandItem()) : ""));
        binding.var("tac_is_fire", event -> MolangValue.bool(longMethod(operatorLiving(event), OP_SHOOT_COOLDOWN) > 0));
        binding.var("tac_is_aim", event -> MolangValue.bool(floatMethod(operatorLiving(event), OP_AIMING_PROGRESS) > 0.0F));
        binding.var("tac_is_reload", event -> MolangValue.bool(isReloading(operatorLiving(event))));
        binding.var("tac_is_melee", event -> MolangValue.bool(longMethod(operatorLiving(event), OP_MELEE_COOLDOWN) > 0));
        binding.var("tac_is_draw", event -> MolangValue.bool(longMethod(operatorLiving(event), OP_DRAW_COOLDOWN) > 0));
        binding.var("tac_fire_mode", event -> {
            if (!(event.getAnimatable().getEntity() instanceof LivingEntity living) || GET_MAIN_HAND_FIRE_MODE == null) {
                return MolangValue.text("");
            }
            try {
                if (GET_MAIN_HAND_FIRE_MODE.invoke(null, living) instanceof Enum<?> e && !"UNKNOWN".equals(e.name())) {
                    return MolangValue.text(e.name());
                }
            } catch (Throwable ignored) {
            }
            return MolangValue.text("");
        });
    }

    public static void applyItemTransform(ItemStack stack, ModelScenePose model, LivingEntity entity, PoseStack poseStack, int packedLightIn, float partialTicks) {
    }

    public static @Nullable HostPlayState.Decision handleTaczAnimState(
            LivingEntity entity,
            HostActionEvent<? extends LivingAnimatable<?>> event,
            String animation,
            CodedLoopMode loopType) {
        if (!isLoaded() || getGunOrNull(entity.getMainHandItem()) == null) return null;
        String taczAnimation = "tac:" + animation;
        if (event.getAnimatable().getAnimation(taczAnimation) != null) return setAnimation(event, taczAnimation, loopType);
        return event.getAnimatable().getAnimation(animation) == null ? null : setAnimation(event, animation, loopType);
    }

    public static @Nullable HostPlayState.Decision handleGunHoldAnimState(
            ItemStack stack,
            HostActionEvent<? extends LivingAnimatable<?>> event) {
        if (!isLoaded()) return null;
        String type = getGunType(stack);
        LivingEntity entity = event.getAnimatable().getEntity();
        if (type.isEmpty() || entity == null) {
            return type.isEmpty() ? null : HostPlayState.Decision.STOP;
        }
        if (!IGUN_OP_TYPE.isInstance(entity)) return null;
        String prefix = TacAnimationResolver.holdPrefix(!entity.isSwimming() && entity.getPose() == Pose.SWIMMING,
                Math.abs(event.getLimbSwingAmount()) > 0.05D, floatMethod(entity, OP_AIMING_PROGRESS) > 0.0F,
                entity.onGround() && entity.isSprinting());
        return playGunAnimation(event, type, prefix, CodedLoopMode.LOOP);
    }

    public static @Nullable HostPlayState.Decision handleGunActionAnimState(
            ItemStack stack,
            HostActionEvent<? extends LivingAnimatable<?>> event) {
        if (!isLoaded()) return null;
        String type = getGunType(stack);
        LivingEntity entity = event.getAnimatable().getEntity();
        if (type.isEmpty() || entity == null) {
            return type.isEmpty() ? null : HostPlayState.Decision.STOP;
        }
        if (!IGUN_OP_TYPE.isInstance(entity)) return null;
        long shootCooldown = longMethod(entity, OP_SHOOT_COOLDOWN);
        if (ICLIENT_OP_TYPE != null && ICLIENT_OP_TYPE.isInstance(entity)) {
            shootCooldown = Math.max(shootCooldown, longMethod(entity, CLIENT_SHOOT_COOLDOWN));
        }
        String prefix = TacAnimationResolver.actionPrefix(!entity.isSwimming() && entity.getPose() == Pose.SWIMMING,
                Math.abs(event.getLimbSwingAmount()) > 0.05D, floatMethod(entity, OP_AIMING_PROGRESS) > 0.0F,
                isReloading(entity), longMethod(entity, OP_MELEE_COOLDOWN) > 0, shootCooldown);
        return prefix == null ? HostPlayState.Decision.CONTINUE : playGunAnimation(event, type, prefix, CodedLoopMode.PLAY_ONCE);
    }

    public static void handleGunSound(LivingEntity entity, ItemStack stack) {
    }

    public static void handleItemSound(ItemStack stack) {
    }

    public static Identifier getGunTexture(ItemStack stack) {
        return gunIdentifier(stack);
    }

    private static @Nullable HostPlayState.Decision playGunAnimation(
            HostActionEvent<? extends LivingAnimatable<?>> event, String type, String prefix, CodedLoopMode loopType) {
        ConditionTAC condition = event.getAnimatable().getModelConfig().getTAC();
        String custom = condition == null ? "" : condition.doTest(event.getAnimatable().getEntity().getMainHandItem(), prefix);
        String animation = TacAnimationResolver.select(prefix, type, custom,
                name -> event.getAnimatable().getAnimation(name) != null);
        return animation == null ? null : setAnimation(event, animation, loopType);
    }

    private static HostPlayState.Decision setAnimation(HostActionEvent<?> event, String animation, CodedLoopMode loopType) {
        event.getController().setAnimation(animation, loopType);
        return HostPlayState.Decision.CONTINUE;
    }
}
