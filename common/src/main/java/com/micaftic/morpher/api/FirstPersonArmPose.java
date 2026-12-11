package com.micaftic.morpher.api;

/**
 * Mutable view of the first-person arm pose SPM is about to submit.
 *
 * <p>Offsets are applied on top of the pose SPM's own animation system produced for this frame, so a
 * provider only has to publish the delta its own animation wants. Bone names are the model's own bone
 * names (as they appear in the pack's {@code arm.json}); unknown names are ignored.</p>
 *
 * <p>Units match the pack format: rotations in degrees, positions in model pixels (1 block = 16 px,
 * before the model's {@code height_scale}).</p>
 */
public interface FirstPersonArmPose {

    /** Whether the current model has a bone with this name. */
    boolean hasBone(String boneName);

    /** Rotates the bone by a delta, in degrees, in the pack's XYZ order. */
    void addBoneRotation(String boneName, float xDegrees, float yDegrees, float zDegrees);

    /** Overwrites the bone's rotation, in degrees. */
    void setBoneRotation(String boneName, float xDegrees, float yDegrees, float zDegrees);

    /** Translates the bone by a delta, in model pixels. */
    void addBonePosition(String boneName, float x, float y, float z);

    /** Overwrites the bone's offset, in model pixels. */
    void setBonePosition(String boneName, float x, float y, float z);

    /** Overwrites the bone's scale. */
    void setBoneScale(String boneName, float x, float y, float z);
}
