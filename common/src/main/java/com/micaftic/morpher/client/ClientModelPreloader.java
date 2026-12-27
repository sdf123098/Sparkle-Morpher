package com.micaftic.morpher.client;

import com.micaftic.morpher.core.model.CloudAssetIdentity;
import com.micaftic.morpher.core.model.ModelSourceType;
import com.micaftic.morpher.core.model.catalog.LocalModelCatalog;
import com.micaftic.morpher.resource.MemoryModelParser;

import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Two-stage local model preloader (C7):
 * <ol>
 *   <li>Stage 1: Immediately warms the active selected model + default model into runtime residency.</li>
 *   <li>Stage 2: Idle-priority background pass populates {@code LocalModelDiskCache} for remaining
 *       local non-auth archives without inflating live RAM/GPU residency or starving active loads.</li>
 * </ol>
 */
public final class ClientModelPreloader {

    @FunctionalInterface
    public interface DiskWarmupConsumer {
        void warm(String modelId, LocalModelCatalog.Entry entry);
    }

    private static final boolean DISABLED = "false".equalsIgnoreCase(System.getProperty("sm.localPreload", "true"));
    private static final AtomicLong GENERATION = new AtomicLong();
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SM-Local-Preloader");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private ClientModelPreloader() { }

    public static boolean isEnabled() {
        return !DISABLED;
    }

    public static void cancelPending() {
        GENERATION.incrementAndGet();
    }

    public static void schedule(
            String selectedModelId,
            Map<String, LocalModelCatalog.Entry> catalog,
            BooleanSupplier keepRunning,
            BooleanSupplier hasActiveRequests,
            Consumer<String> ensurePriorityResident,
            DiskWarmupConsumer warmDiskCache) {
        if (!isEnabled() || catalog == null || catalog.isEmpty()) {
            return;
        }
        long token = GENERATION.incrementAndGet();
        // Stage 1: Active avatar & default model first.
        if (ensurePriorityResident != null) {
            if (selectedModelId != null && !selectedModelId.isBlank()
                    && !selectedModelId.equals("default")
                    && catalog.containsKey(LocalModelCatalog.canonicalKey(selectedModelId))) {
                ensurePriorityResident.accept(selectedModelId);
            }
            if (catalog.containsKey("default")) {
                ensurePriorityResident.accept("default");
            }
        }
        if (warmDiskCache == null) {
            return;
        }
        Map<String, LocalModelCatalog.Entry> snapshot = new LinkedHashMap<>(catalog);
        EXECUTOR.submit(() -> {
            try {
                Thread.sleep(250L);
                for (Map.Entry<String, LocalModelCatalog.Entry> e : snapshot.entrySet()) {
                    if (GENERATION.get() != token || (keepRunning != null && !keepRunning.getAsBoolean())) {
                        return;
                    }
                    String id = e.getKey();
                    LocalModelCatalog.Entry entry = e.getValue();
                    if (!isWarmupCandidate(id, entry)) {
                        continue;
                    }
                    while (hasActiveRequests != null && hasActiveRequests.getAsBoolean()) {
                        if (GENERATION.get() != token || (keepRunning != null && !keepRunning.getAsBoolean())) {
                            return;
                        }
                        Thread.sleep(50L);
                    }
                    warmDiskCache.warm(id, entry);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (Throwable ignored) {
                // Background warmup is purely advisory; never surface errors to gameplay.
            }
        });
    }

    static boolean isWarmupCandidate(String modelId, LocalModelCatalog.Entry entry) {
        if (entry == null || entry.auth || entry.remote || entry.isMemory()
                || entry.sourceType != ModelSourceType.LOCAL
                || entry.path == null || CloudAssetIdentity.isRuntimeModelId(modelId)) {
            return false;
        }
        if (!Files.isRegularFile(entry.path)) {
            return false;
        }
        return !MemoryModelParser.isGltf(entry.path.getFileName().toString());
    }
}
