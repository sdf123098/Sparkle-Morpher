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

    /**
     * First-bind time budget per frame ({@link #tick} runs once per rendered frame).
     *
     * <p>A first refresh pays the whole model-side analysis (skeleton, ribbon physics install, molang
     * prefetch). That is model-sized work — hundreds of milliseconds for a big pack — and it runs on the
     * render thread. Servers that re-send model state made the client pay it again and again: the field
     * log of 2026-12-08 (`eu.loyisa.cn`) shows 305 "main thread froze" watchdog dumps in a row, each with
     * this refresh chain as the innermost frames, i.e. a slideshow. The budget turns that freeze into a
     * few longer frames while the remaining models are bound over the following frames.</p>
     */
    private static final long FIRST_REFRESH_BUDGET_NANOS = 4_000_000L;

    public static void register(SpmEntity<?> entity) {
        weakRefs.add(new WeakReference<>(entity));
    }

    public static void tick(float partialTick) {
        if (Minecraft.getInstance().player == null) {
            return;
        }
        long firstRefreshDeadline = System.nanoTime() + FIRST_REFRESH_BUDGET_NANOS;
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
            if (geoEntity.needsFirstModelRefresh() && System.nanoTime() - firstRefreshDeadline > 0L) {
                // Deferred to the next frame: the entity keeps its previous (empty) model for one more
                // frame, which is exactly what it showed while the pack was still parsing.
                continue;
            }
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
