package com.micaftic.morpher.client.action;

import dev.spm.core.api.action.ActionChannel;
import dev.spm.core.api.action.ActionDescriptor;
import dev.spm.core.api.action.ActionId;
import dev.spm.core.api.action.ActionResolutionSource;
import dev.spm.core.api.action.InterruptPolicy;
import dev.spm.core.api.action.PlayMode;
import dev.spm.core.api.action.ResolvedClipName;
import dev.spm.core.scene.CodedLoopMode;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Single semantic action selected on a specific {@link ActionChannel} for one frame.
 */
public record ActionSelection(
        ActionId actionId,
        ActionChannel channel,
        int priority,
        InterruptPolicy interruptPolicy,
        PlayMode playMode,
        int blendInTicks,
        int blendOutTicks,
        boolean additive,
        float weight,
        boolean lockedUntilFinished,
        ResolvedClipName resolvedClip,
        @Nullable ActionContext.Hand hand) {

    public ActionSelection {
        Objects.requireNonNull(actionId, "actionId");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(interruptPolicy, "interruptPolicy");
        Objects.requireNonNull(playMode, "playMode");
        Objects.requireNonNull(resolvedClip, "resolvedClip");
        if (!Float.isFinite(weight)) {
            weight = 1.0f;
        }
        weight = Math.max(0.0f, Math.min(1.0f, weight));
    }

    public static ActionSelection fromDescriptor(
            ActionDescriptor descriptor,
            ResolvedClipName resolvedClip,
            float weight,
            boolean lockedUntilFinished,
            @Nullable ActionContext.Hand hand) {
        Objects.requireNonNull(descriptor, "descriptor");
        return new ActionSelection(
                descriptor.id(),
                descriptor.channel(),
                descriptor.priority(),
                descriptor.interrupt(),
                descriptor.playMode(),
                descriptor.blendInTicks(),
                descriptor.blendOutTicks(),
                descriptor.additive(),
                weight,
                lockedUntilFinished,
                resolvedClip,
                hand);
    }

    public @Nullable String clipName() {
        return this.resolvedClip.clipName();
    }

    public ActionResolutionSource source() {
        return this.resolvedClip.source();
    }

    public boolean hasClip() {
        return this.resolvedClip.hasClip();
    }

    public boolean isAvailable() {
        return this.resolvedClip.isAvailable();
    }

    public CodedLoopMode toCodedLoopMode() {
        return switch (this.playMode) {
            case ONCE -> CodedLoopMode.PLAY_ONCE;
            case LOOP -> CodedLoopMode.LOOP;
            case HOLD_LAST -> CodedLoopMode.HOLD_ON_LAST_FRAME;
            case CLIP_DEFAULT -> CodedLoopMode.CLIP_DEFAULT;
        };
    }
}
