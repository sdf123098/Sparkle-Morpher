package com.micaftic.morpher.core.compat.slashblade;

import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostMolangSink;
import com.micaftic.morpher.client.core.HostPlayState;
import com.micaftic.morpher.client.entity.LivingAnimatable;
import com.micaftic.morpher.core.architectury.platform.Platform;
import dev.spm.core.scene.CodedLoopMode;
import dev.spm.core.scene.MolangValue;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;

/**
 * Pure-reflection compatibility for SlashBlade: Resharped / Refabricated / Reneoforged.
 */
public final class SlashBladeCompat {
    private static final String MOD_ID = "slashblade";
    private static final String ITEM_CLASS = "mods.flammpfeil.slashblade.item.ItemSlashBlade";
    private static final String STATE_CLASS = "mods.flammpfeil.slashblade.capability.slashblade.ISlashBladeState";

    private static final boolean LOADED = detectLoaded();
    private static final Class<?> ITEM_TYPE;
    private static final Object BLADESTATE_CAP;
    private static final Method GET_COMBO_SEQ;
    private static final Method GET_CAPABILITY;
    private static final Method RESOLVE_OPTIONAL;

    static {
        Class<?> itemType = null;
        Object cap = null;
        Method getCombo = null, getCap = null, resolve = null;
        if (LOADED) {
            try {
                ClassLoader cl = SlashBladeCompat.class.getClassLoader();
                itemType = Class.forName(ITEM_CLASS, false, cl);
                Class<?> stateType = Class.forName(STATE_CLASS, false, cl);
                getCombo = stateType.getMethod("getComboSeq");
                try {
                    Field capField = itemType.getField("BLADESTATE");
                    cap = capField.get(null);
                    if (cap != null) {
                        for (Method m : ItemStack.class.getMethods()) {
                            if ("getCapability".equals(m.getName()) && m.getParameterCount() == 1) {
                                getCap = m;
                                break;
                            }
                        }
                    }
                } catch (Throwable ignored) {
                    cap = null;
                }
            } catch (Throwable ignored) {
                itemType = null;
            }
        }
        ITEM_TYPE = itemType;
        BLADESTATE_CAP = cap;
        GET_COMBO_SEQ = getCombo;
        GET_CAPABILITY = getCap;
        RESOLVE_OPTIONAL = resolve;
    }

    private SlashBladeCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && ITEM_TYPE != null;
    }

    public static boolean hasNewApi() {
        return isLoaded() && GET_COMBO_SEQ != null;
    }

    public static boolean isSlashBladeItem(ItemStack itemStack) {
        return isLoaded() && itemStack != null && !itemStack.isEmpty() && ITEM_TYPE.isInstance(itemStack.getItem());
    }

    private static Object getBladeState(ItemStack stack) {
        if (!isSlashBladeItem(stack) || BLADESTATE_CAP == null || GET_CAPABILITY == null) {
            return null;
        }
        try {
            Object raw = GET_CAPABILITY.invoke(stack, BLADESTATE_CAP);
            if (raw instanceof Optional<?> opt) {
                return opt.orElse(null);
            }
            if (raw != null) {
                Method res = raw.getClass().getMethod("resolve");
                if (res.invoke(raw) instanceof Optional<?> opt) {
                    return opt.orElse(null);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static String getComboAnimName(ItemStack stack) {
        if (!isLoaded() || GET_COMBO_SEQ == null) {
            return "";
        }
        Object state = getBladeState(stack);
        if (state == null) {
            return "";
        }
        try {
            Object seq = GET_COMBO_SEQ.invoke(state);
            if (seq != null) {
                Method getPath = seq.getClass().getMethod("getPath");
                if (getPath.invoke(seq) instanceof String p && !"none".equals(p)) {
                    return p;
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    public static String getComboAnimName(HostActionEvent<? extends LivingAnimatable<?>> event) {
        if (!isLoaded() || event == null || event.getAnimatable() == null) {
            return "";
        }
        if (event.getAnimatable().getEntity() instanceof LivingEntity living) {
            return getComboAnimName(living.getMainHandItem());
        }
        return "";
    }

    public static @Nullable HostPlayState.Decision handleSlashBladeAnim(
            LivingEntity livingEntity,
            HostActionEvent<? extends LivingAnimatable<?>> event,
            String animation,
            CodedLoopMode loopType) {
        if (!isLoaded() || livingEntity == null || event == null || event.getController() == null) {
            return null;
        }
        if (!isSlashBladeItem(livingEntity.getMainHandItem())) {
            return null;
        }
        String prefixed = "slashblade:" + animation;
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

    public static void registerControllerFunctions(HostMolangSink sink) {
        sink.var("slashblade_animation", event -> {
            if (!isLoaded() || !(event.getAnimatable().getEntity() instanceof LivingEntity living)) {
                return MolangValue.text("");
            }
            return MolangValue.text(getComboAnimName(living.getMainHandItem()));
        });
    }
}
