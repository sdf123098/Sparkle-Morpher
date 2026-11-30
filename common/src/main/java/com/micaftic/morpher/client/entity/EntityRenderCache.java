package com.micaftic.morpher.client.entity;

import com.micaftic.morpher.client.animation.debug.AnimationFrameProfiler;
import com.micaftic.morpher.client.model.ModelAssembly;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import net.minecraft.client.Minecraft;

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
        AnimationFrameProfiler.beginRenderFrame(partialTick);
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
        }
        if (write < size) {
            weakRefs.removeElements(write, size);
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
