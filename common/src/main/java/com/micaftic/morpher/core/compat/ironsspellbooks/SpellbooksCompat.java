package com.micaftic.morpher.core.compat.ironsspellbooks;

import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostMolangSink;
import com.micaftic.morpher.client.core.HostPlayState;
import com.micaftic.morpher.client.entity.LivingAnimatable;
import com.micaftic.morpher.core.architectury.platform.Platform;
import dev.spm.core.scene.MolangValue;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;

/**
 * Pure-reflection compatibility for Iron's Spells 'n Spellbooks (ClientMagicData.getSyncedSpellData).
 */
public final class SpellbooksCompat {
    private static final String MOD_ID = "irons_spellbooks";
    private static final String CLIENT_MAGIC_CLASS = "io.redspace.ironsspellbooks.player.ClientMagicData";
    private static final String SYNCED_DATA_CLASS = "io.redspace.ironsspellbooks.capabilities.magic.SyncedSpellData";

    private static final boolean LOADED = detectLoaded();
    private static final Method GET_SYNCED_DATA;
    private static final Method IS_CASTING;
    private static final Method GET_CASTING_SPELL_ID;

    static {
        Method getSynced = null, isCasting = null, getSpellId = null;
        if (LOADED) {
            try {
                ClassLoader cl = SpellbooksCompat.class.getClassLoader();
                Class<?> cmd = Class.forName(CLIENT_MAGIC_CLASS, false, cl);
                getSynced = cmd.getMethod("getSyncedSpellData", LivingEntity.class);
                Class<?> sd = Class.forName(SYNCED_DATA_CLASS, false, cl);
                isCasting = sd.getMethod("isCasting");
                getSpellId = sd.getMethod("getCastingSpellId");
            } catch (Throwable ignored) {
                getSynced = null;
                isCasting = null;
                getSpellId = null;
            }
        }
        GET_SYNCED_DATA = getSynced;
        IS_CASTING = isCasting;
        GET_CASTING_SPELL_ID = getSpellId;
    }

    private SpellbooksCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && GET_SYNCED_DATA != null && IS_CASTING != null && GET_CASTING_SPELL_ID != null;
    }

    private static String getCastingSpellId(LivingEntity entity) {
        if (!isLoaded() || entity == null) {
            return "";
        }
        try {
            Object data = GET_SYNCED_DATA.invoke(null, entity);
            if (data != null && Boolean.TRUE.equals(IS_CASTING.invoke(data))) {
                Object id = GET_CASTING_SPELL_ID.invoke(data);
                return id instanceof String s ? s : "";
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    public static void registerBindings(HostMolangSink binding) {
        binding.var("iss_animation", event -> {
            if (event.getAnimatable().getEntity() instanceof LivingEntity living) {
                return MolangValue.text(getCastingSpellId(living));
            }
            return MolangValue.text("");
        });
    }

    public static @Nullable HostPlayState.Decision resolvePlayState(HostActionEvent<LivingAnimatable<?>> event, LivingEntity entity) {
        return null;
    }
}
