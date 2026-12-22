package com.micaftic.morpher.client.model.core;

import dev.spm.core.api.BonePose;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.runtime.ModernSession;
import java.util.Objects;

/**
 * Per-entity pure-Java holder for a Core {@code ModernSession}. One runtime instance belongs to
 * one entity (or one preview lease); it never shares session timing/staged state across entities
 * and never touches Minecraft entities, renderers or resource reloads.
 *
 * <p>The wrapper does not retain its own pose buffer: {@link #sample} delegates directly to the
 * Core session, which evaluates into its local buffers and only publishes a frame when the whole
 * frame succeeds. A failed sample (bad time, cancellation, malformed keyframe) is propagated and
 * leaves the Core session's previous complete frame visible; the wrapper never writes half a
 * frame. All session access is synchronized on this runtime for one entity's render/tick callers.
 * {@link #close()} is idempotent and runs {@code onInvalidate} once after returning the Core
 * session lease/credits. After close, sampling, allowance changes and accessors that touch the
 * session fail with {@link IllegalStateException}. The optional callback is the host's place to
 * drop cached references for this entity/model generation; no epoch is stored in this class.</p>
 */
public final class CpmModernRuntime implements AutoCloseable {
    private final ModernSession session;
    private final Runnable onInvalidate;
    private boolean closed;

    public CpmModernRuntime(ModernSession session) {
        this(session, null);
    }

    /**
     * @param session Core-owned session for exactly one entity
     * @param onInvalidate optional callback run once when this runtime closes, after the Core
     *                     session has been closed; may be null
     */
    public CpmModernRuntime(ModernSession session, Runnable onInvalidate) {
        this.session = Objects.requireNonNull(session, "session");
        this.onInvalidate = onInvalidate;
    }

    /**
     * Samples this entity's Core session using the neutral snapshot projected to Core's input map.
     * Returns Core's published immutable-by-snapshot frame; callers may pass it directly to
     * {@link CpmModernPoseBridge#toScenePoseVectors(BonePose)} or
     * {@link CpmModernPoseBridge#toHostAuthorVectors(BonePose)}.
     */
    public synchronized ModernSession.Frame sample(long tick, double partial, CpmModernInputs inputs,
                                                  CancellationToken token) {
        ensureOpen();
        Objects.requireNonNull(inputs, "inputs");
        Objects.requireNonNull(token, "token");
        // Projection/validation happens before Core is invoked; the Core call itself is atomic.
        return session.sample(tick, partial, inputs.toInputMap(), token);
    }

    /** Convenience returning the sampled pose without changing session/lifetime semantics. */
    public synchronized BonePose samplePose(long tick, double partial, CpmModernInputs inputs,
                                            CancellationToken token) {
        return sample(tick, partial, inputs, token).pose();
    }

    /** Forwards a host recoloring eligibility change; fails after close. */
    public synchronized void allowRecolor(int cubeId, boolean allowed) {
        ensureOpen();
        session.allowRecolor(cubeId, allowed);
    }

    /** Core rig bone count; fails after close to avoid reporting a released session as live. */
    public synchronized int boneCount() {
        ensureOpen();
        return session.boneCount();
    }

    /** Core animation profile name; fails after close. */
    public synchronized String profile() {
        ensureOpen();
        return session.profile();
    }

    public synchronized boolean isClosed() {
        return closed;
    }

    /**
     * Releases this entity's Core session and invokes {@code onInvalidate} exactly once. Repeated
     * calls are no-ops even if the first call's release or callback threw. Resources are released
     * before the callback so a boundary/epoch invalidation can never observe a still-leased session.
     */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        RuntimeException failure = null;
        try {
            session.close();
        } catch (RuntimeException e) {
            failure = e;
        }
        if (onInvalidate != null) {
            try {
                onInvalidate.run();
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Modern runtime closed");
        }
    }
}
