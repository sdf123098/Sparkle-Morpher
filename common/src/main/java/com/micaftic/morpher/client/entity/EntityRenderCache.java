package com.micaftic.morpher.client.entity;

import com.micaftic.morpher.capability.PlayerCapability;
import com.micaftic.morpher.client.model.ModelAssembly;
import com.micaftic.morpher.core.config.ConfigPolicies;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;

import java.lang.ref.WeakReference;

public class EntityRenderCache {

    private static final ReferenceArrayList<WeakReference<SpmEntity<?>>> weakRefs = new ReferenceArrayList<>(64);

    public static void register(SpmEntity<?> entity) {
        weakRefs.add(new WeakReference<>(entity));
    }

    public static void tick(float partialTick) {
        if (Minecraft.getInstance().player == null) {
            return;
        }
        int size = weakRefs.size();
        int write = 0;
        for (int read = 0; read < size; read++) {
            WeakReference<SpmEntity<?>> ref = weakRefs.get(read);
            SpmEntity<?> geoEntity = ref.get();
            if (geoEntity == null || !geoEntity.isDebugMode()) {
                continue;
            }
            if (write != read) {
                weakRefs.set(write, ref);
            }
            write++;
            geoEntity.tickModel();
            Entity entity = geoEntity.getEntity();
            if (entity instanceof AbstractClientPlayer) {
                if (entity instanceof LocalPlayer) {
                    if (!ConfigPolicies.render().disableSelfModel()) {
                        capturePlayerState(geoEntity, (AbstractClientPlayer) entity, partialTick);
                    }
                } else if (!ConfigPolicies.render().disableOtherModel()) {
                    capturePlayerState(geoEntity, (AbstractClientPlayer) entity, partialTick);
                }
            }
        }
        if (write < size) {
            weakRefs.removeElements(write, size);
        }
    }

    private static void capturePlayerState(SpmEntity<?> geoEntity, AbstractClientPlayer player, float partialTick) {
        if (geoEntity instanceof PlayerCapability capability) {
            capability.captureFrameRenderState(Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot), partialTick);
        }
    }

    public static void clear() {
        // R1.5：strongRefs 从未被 register 填充（恒空），其 awaitAsyncResult 等待从未执行，
        // 删除 dead path。异步动画任务等待的实际语义见 R10（生命周期收敛）。
        weakRefs.clear();
    }

    public static boolean isModelAssemblyInUse(ModelAssembly assembly) {
        if (assembly == null) return false;
        int size = weakRefs.size();
        int write = 0;
        boolean inUse = false;
        for (int read = 0; read < size; read++) {
            WeakReference<SpmEntity<?>> ref = weakRefs.get(read);
            SpmEntity<?> geoEntity = ref.get();
            if (geoEntity == null) {
                continue;
            }
            if (write != read) {
                weakRefs.set(write, ref);
            }
            write++;
            if (!inUse && geoEntity.referencesModelAssembly(assembly)) {
                inUse = true;
            }
        }
        if (write < size) {
            weakRefs.removeElements(write, size);
        }
        return inUse;
    }
}
