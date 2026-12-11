package com.micaftic.morpher.api;

import com.micaftic.morpher.client.render.ModelScenePose;

/**
 * {@link FirstPersonArmPose} over the raw per-bone parameter array SPM submits for the first-person arm.
 *
 * <p>Layout per bone is the same 12-float record the renderer consumes: {@code [rotX, rotY, rotZ,
 * posX, posY, posZ, scaleX, scaleY, scaleZ, hidden, childrenHidden, locatorFlag]}. Bone lookup goes through
 * the pose so callers only deal in bone names.</p>
 */
final class MutableArmPose implements FirstPersonArmPose {

    private final ModelScenePose pose;
    private final float[] boneParams;

    MutableArmPose(ModelScenePose pose, float[] boneParams) {
        this.pose = pose;
        this.boneParams = boneParams;
    }

    @Override
    public boolean hasBone(String boneName) {
        return offsetOf(boneName) >= 0;
    }

    @Override
    public void addBoneRotation(String boneName, float xDegrees, float yDegrees, float zDegrees) {
        int offset = offsetOf(boneName);
        if (offset < 0) {
            return;
        }
        boneParams[offset] += (float) Math.toRadians(xDegrees);
        boneParams[offset + 1] += (float) Math.toRadians(yDegrees);
        boneParams[offset + 2] += (float) Math.toRadians(zDegrees);
    }

    @Override
    public void setBoneRotation(String boneName, float xDegrees, float yDegrees, float zDegrees) {
        int offset = offsetOf(boneName);
        if (offset < 0) {
            return;
        }
        boneParams[offset] = (float) Math.toRadians(xDegrees);
        boneParams[offset + 1] = (float) Math.toRadians(yDegrees);
        boneParams[offset + 2] = (float) Math.toRadians(zDegrees);
    }

    @Override
    public void addBonePosition(String boneName, float x, float y, float z) {
        int offset = offsetOf(boneName);
        if (offset < 0) {
            return;
        }
        boneParams[offset + 3] += x;
        boneParams[offset + 4] += y;
        boneParams[offset + 5] += z;
    }

    @Override
    public void setBonePosition(String boneName, float x, float y, float z) {
        int offset = offsetOf(boneName);
        if (offset < 0) {
            return;
        }
        boneParams[offset + 3] = x;
        boneParams[offset + 4] = y;
        boneParams[offset + 5] = z;
    }

    @Override
    public void setBoneScale(String boneName, float x, float y, float z) {
        int offset = offsetOf(boneName);
        if (offset < 0) {
            return;
        }
        boneParams[offset + 6] = x;
        boneParams[offset + 7] = y;
        boneParams[offset + 8] = z;
    }

    private int offsetOf(String boneName) {
        int offset = pose.boneMatrixOffset(boneName);
        return offset >= 0 && offset + 8 < boneParams.length ? offset : -1;
    }
}
