package com.micaftic.morpher.client.model.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.spm.core.api.BonePose;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.ModelAsset;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.api.ResourceBudget;
import dev.spm.core.api.Skeleton;
import dev.spm.core.runtime.ModernSession;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

final class CpmModernRuntimeTest {
    private static final class Fixture {
        final ResourceBudget budget = new ResourceBudget(1L << 20);
        final ModernSession session;
        final CpmModernRuntime runtime;

        Fixture(Runnable onInvalidate) {
            var skeleton = new Skeleton(List.of("root", "cube/0"), new int[]{-1, 0},
                    new float[]{0, 0, 0, 0, 0, 0});
            var metadata = new ModelDocument.JsonObject(Map.of());
            var document = new ModelDocument("test:modern-runtime", "cpm-modern", skeleton, List.of(),
                    BonePose.identity(2), List.of(), List.of(), metadata);
            var asset = new ModelAsset(document, List.of());
            session = new ModernSession(asset, budget);
            runtime = new CpmModernRuntime(session, onInvalidate);
        }
    }

    private static void assertSamePose(BonePose expected, BonePose actual) {
        assertArrayEquals(expected.rotations(), actual.rotations());
        assertArrayEquals(expected.translations(), actual.translations());
        assertArrayEquals(expected.scales(), actual.scales());
        assertArrayEquals(expected.ownHidden(), actual.ownHidden());
        assertArrayEquals(expected.childrenHidden(), actual.childrenHidden());
        assertArrayEquals(expected.glow(), actual.glow());
        assertArrayEquals(expected.colorsRgba(), actual.colorsRgba());
    }

    @Test void sampleDelegatesToPreviewStableCoreApiAndRetainsNoShadowBuffer() {
        var fixture = new Fixture(null);
        var inputs = CpmModernInputs.defaults();
        var token = new CancellationToken();
        try (var runtime = fixture.runtime) {
            var first = runtime.sample(0, 0.0, inputs, token);
            assertEquals(2, runtime.boneCount());
            assertEquals(2, first.pose().boneCount());
            assertTrue(fixture.budget.used() > 0);
            assertFalse(runtime.isClosed());
            // Every call returns Core's freshly published complete frame with identical values.
            assertSamePose(first.pose(), runtime.sample(0, 0.25, inputs, token).pose());
            assertSamePose(first.pose(), runtime.samplePose(2, 0.0, inputs, token));
            // Bridge targets understand the actual Core pose returned by this runtime.
            var scene = CpmModernPoseBridge.toScenePoseVectors(first.pose());
            assertEquals(first.pose().rotations()[0], scene.rotations()[0]);
        }
        assertTrue(fixture.runtime.isClosed());
        assertEquals(0L, fixture.budget.used(), "session credits and lease must return on close");
    }

    @Test void closeIsIdempotentInvokesInvalidateOnceAfterReleaseAndBlocksSampling() {
        AtomicInteger callbacks = new AtomicInteger();
        AtomicBoolean creditsReturned = new AtomicBoolean();
        final Fixture[] holder = new Fixture[1];
        holder[0] = new Fixture(() -> {
            callbacks.incrementAndGet();
            creditsReturned.set(holder[0].budget.used() == 0L);
        });
        var fixture = holder[0];
        try (var runtime = fixture.runtime) {
            assertTrue(runtime.sample(0, 0.0, CpmModernInputs.defaults(), new CancellationToken()) != null);
        }
        fixture.runtime.close();
        fixture.runtime.close();
        assertEquals(1, callbacks.get(), "onInvalidate must run exactly once");
        assertTrue(creditsReturned.get(), "Core session must release before invalidation callback");
        assertEquals(0L, fixture.budget.used());
        var token = new CancellationToken();
        assertThrows(IllegalStateException.class,
                () -> fixture.runtime.sample(0, 0.0, CpmModernInputs.defaults(), token));
        assertThrows(IllegalStateException.class, () -> fixture.runtime.allowRecolor(10, true));
        assertThrows(IllegalStateException.class, fixture.runtime::boneCount);
        assertThrows(IllegalStateException.class, fixture.runtime::profile);
    }

    @Test void failedOrCancelledSamplesLeavePreviousCompleteFrameComplete() {
        var fixture = new Fixture(null);
        try (var runtime = fixture.runtime) {
            var inputs = CpmModernInputs.builder().sneaking(true).layer(0, 128).build();
            var token = new CancellationToken();
            var good = runtime.sample(0, 0.0, inputs, token);
            assertThrows(IllegalArgumentException.class,
                    () -> runtime.sample(5, Double.NaN, inputs, token));
            assertThrows(IllegalArgumentException.class,
                    () -> runtime.sample(5, 1.5, inputs, token));
            // Neither failed call committed tick 5, so an earlier next tick still succeeds.
            assertSamePose(good.pose(), runtime.sample(0, 0.5, inputs, token).pose());

            var cancelled = new CancellationToken();
            cancelled.cancel();
            assertThrows(CancellationException.class,
                    () -> runtime.sample(2, 0.0, inputs, cancelled));
            assertFalse(runtime.isClosed());
            assertSamePose(good.pose(), runtime.sample(1, 0.0, inputs, token).pose());
            assertThrows(NullPointerException.class, () -> runtime.sample(3, 0.0, null, token));
            assertThrows(NullPointerException.class, () -> runtime.sample(3, 0.0, inputs, null));
        }
        assertEquals(0L, fixture.budget.used());
    }
}
