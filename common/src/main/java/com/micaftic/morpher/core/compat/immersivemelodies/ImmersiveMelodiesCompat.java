package com.micaftic.morpher.core.compat.immersivemelodies;

import com.micaftic.morpher.client.core.HostMolangSink;
import com.micaftic.morpher.core.architectury.platform.Platform;
import dev.spm.core.scene.MolangValue;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Pure-reflection compatibility for Immersive Melodies (MelodyProgressManager / MelodyProgress).
 */
public final class ImmersiveMelodiesCompat {
    private static final String MOD_ID = "immersive_melodies";
    private static final String MANAGER_CLASS = "immersive_melodies.client.MelodyProgressManager";
    private static final String PROGRESS_CLASS = "immersive_melodies.client.MelodyProgress";

    public static final class ImmersiveMelodiesData {
        public float pitch = 0f;
        public float volume = 0f;
        public float current = 0f;
        public long delta = 0L;
        public long time = 0L;
    }

    private static final boolean LOADED = detectLoaded();
    private static final Object MANAGER_INSTANCE;
    private static final Method GET_PROGRESS;
    private static final Method GET_PITCH;
    private static final Method GET_VOLUME;
    private static final Method GET_CURRENT;
    private static final Method GET_DELTA;
    private static final Method GET_TIME;
    private static final Method IS_PLAYING;
    private static final Map<LivingEntity, ImmersiveMelodiesData> CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    static {
        Object mgr = null;
        Method getProg = null, pitch = null, vol = null, cur = null, delta = null, time = null, playing = null;
        if (LOADED) {
            try {
                ClassLoader cl = ImmersiveMelodiesCompat.class.getClassLoader();
                Class<?> mgrCls = Class.forName(MANAGER_CLASS, false, cl);
                Field inst = mgrCls.getField("INSTANCE");
                mgr = inst.get(null);
                getProg = mgrCls.getMethod("getProgress", Entity.class);
                Class<?> progCls = Class.forName(PROGRESS_CLASS, false, cl);
                pitch = progCls.getMethod("getCurrentPitch");
                vol = progCls.getMethod("getCurrentVolume");
                cur = progCls.getMethod("getCurrent");
                delta = progCls.getMethod("delta");
                time = progCls.getMethod("getTime");
                playing = progCls.getMethod("isPlaying");
            } catch (Throwable ignored) {
                mgr = null;
                getProg = null;
            }
        }
        MANAGER_INSTANCE = mgr;
        GET_PROGRESS = getProg;
        GET_PITCH = pitch;
        GET_VOLUME = vol;
        GET_CURRENT = cur;
        GET_DELTA = delta;
        GET_TIME = time;
        IS_PLAYING = playing;
    }

    private ImmersiveMelodiesCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && MANAGER_INSTANCE != null && GET_PROGRESS != null;
    }

    public static void updateMelodyProgress(LivingEntity livingEntity, ImmersiveMelodiesData imData) {
        if (livingEntity == null || imData == null) {
            return;
        }
        imData.pitch = 0f;
        imData.volume = 0f;
        imData.current = 0f;
        imData.delta = 0L;
        imData.time = 0L;
        if (!isLoaded()) {
            return;
        }
        try {
            Object progress = GET_PROGRESS.invoke(MANAGER_INSTANCE, livingEntity);
            if (progress == null) {
                CACHE.remove(livingEntity);
                return;
            }
            if (IS_PLAYING != null && !Boolean.TRUE.equals(IS_PLAYING.invoke(progress))) {
                CACHE.remove(livingEntity);
                return;
            }
            if (GET_PITCH != null && GET_PITCH.invoke(progress) instanceof Number n) imData.pitch = n.floatValue();
            if (GET_VOLUME != null && GET_VOLUME.invoke(progress) instanceof Number n) imData.volume = n.floatValue();
            if (GET_CURRENT != null && GET_CURRENT.invoke(progress) instanceof Number n) imData.current = n.floatValue();
            if (GET_DELTA != null && GET_DELTA.invoke(progress) instanceof Number n) imData.delta = n.longValue();
            if (GET_TIME != null && GET_TIME.invoke(progress) instanceof Number n) imData.time = n.longValue();
            CACHE.put(livingEntity, imData);
        } catch (Throwable ignored) {
        }
    }

    private static ImmersiveMelodiesData cached(Object entity) {
        if (entity instanceof LivingEntity living) {
            return CACHE.get(living);
        }
        return null;
    }

    public static void registerBindings(HostMolangSink binding) {
        binding.var("im_pitch", event -> {
            ImmersiveMelodiesData d = cached(event.getAnimatable().getEntity());
            return MolangValue.number(d == null ? 0.0 : d.pitch);
        });
        binding.var("im_volume", event -> {
            ImmersiveMelodiesData d = cached(event.getAnimatable().getEntity());
            return MolangValue.number(d == null ? 0.0 : d.volume);
        });
        binding.var("im_current", event -> {
            ImmersiveMelodiesData d = cached(event.getAnimatable().getEntity());
            return MolangValue.number(d == null ? 0.0 : d.current);
        });
        binding.var("im_delta", event -> {
            ImmersiveMelodiesData d = cached(event.getAnimatable().getEntity());
            return MolangValue.number(d == null ? 0.0 : d.delta);
        });
        binding.var("im_time", event -> {
            ImmersiveMelodiesData d = cached(event.getAnimatable().getEntity());
            return MolangValue.number(d == null ? 0.0 : d.time);
        });
    }
}
