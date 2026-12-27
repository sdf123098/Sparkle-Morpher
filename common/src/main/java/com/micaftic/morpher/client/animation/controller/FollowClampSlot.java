package com.micaftic.morpher.client.animation.controller;

import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostActionPredicate;
import com.micaftic.morpher.client.core.HostControllerSlot;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.client.render.ModelScenePose;

import java.util.Collection;

/**
 * Slot for the pack's detached-follower integrator clip ({@code follow_animation}), with a hard safety
 * clamp on the bones it drives.
 *
 * <p>These clips compute a world placement from {@code ysm.bone_pivot_abs(...)} and their own previous
 * position, i.e. they are a feedback loop owned by the pack. The host fix (locator reports the bone
 * anchor in the parent frame, own animation excluded) makes the loop contract, but a malformed pack —
 * or a future locator regression — would put a body part hundreds of blocks away with no visible cause.</p>
 *
 * <p>The clamp is deliberately coarse and only positive-value: it never rescales, never changes a bone
 * that already sits inside the limit, and covers exactly the bones this clip animates, so a correct pack
 * behaves bit-for-bit as before.</p>
 */
final class FollowClampSlot extends HostControllerSlot<CustomPlayerEntity> {

    /** ≈3 blocks of offset: 3 × 16 px ÷ 0.7 (the model scale the follower math divides by). */
    static final float LIMIT_PX = 68.6f;

    private final String[] drivenBones;

    FollowClampSlot(CustomPlayerEntity entity, String name,
                    HostActionPredicate<CustomPlayerEntity> predicate, Collection<String> drivenBones) {
        super(entity, name, 0.0f, predicate, false);
        this.drivenBones = drivenBones == null ? new String[0] : drivenBones.toArray(new String[0]);
    }

    @Override
    public void applyProceduralPose(HostActionEvent<CustomPlayerEntity> event, ModelScenePose pose) {
        if (pose == null || this.drivenBones.length == 0) {
            return;
        }
        float[] data = pose.getMatrixData();
        for (String bone : this.drivenBones) {
            int offset = pose.boneMatrixOffset(bone);
            if (offset < 0 || offset + 5 >= data.length) {
                continue;
            }
            for (int axis = 3; axis <= 5; axis++) {
                float value = data[offset + axis];
                if (value > LIMIT_PX) {
                    data[offset + axis] = LIMIT_PX;
                } else if (value < -LIMIT_PX) {
                    data[offset + axis] = -LIMIT_PX;
                }
            }
        }
    }
}
