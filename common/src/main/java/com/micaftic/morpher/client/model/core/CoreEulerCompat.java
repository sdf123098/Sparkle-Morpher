package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.scene.EulerConventions;

/**
 * Blockbench 欧拉角（THREE {@code 'XYZ'} 序，度）与宿主渲染端存储角之间的等价换算。
 *
 * <p>2.4.0 起数学全部薄壳转调 {@code spm-core} 1.3.8 {@link EulerConventions}，
 * 保留全部既有公共方法签名以维持兼容性。</p>
 */
public final class CoreEulerCompat {

    private CoreEulerCompat() {
    }

    /**
     * XYZ(度) → 宿主存储角(度)：薄壳转调 {@link EulerConventions#toHostStorageDegrees(float, float, float)}。
     *
     * <p><b>不要在这里改 X 的符号</b>：{@code CoreAnimationEquivalenceTest} 要求
     * 「宿主 clip 采样结果 == 内核采样结果」逐分量相等。</p>
     */
    public static float[] xyzToHostStorage(float xDeg, float yDeg, float zDeg) {
        return EulerConventions.toHostStorageDegrees(xDeg, yDeg, zDeg);
    }

    /** XYZ 弧度 → 宿主存储角弧度：薄壳转调 {@link EulerConventions#toHostStorageRadians(double, double, double)}。 */
    public static double[] xyzRadiansToHostStorageRadians(double xRad, double yRad, double zRad) {
        return EulerConventions.toHostStorageRadians(xRad, yRad, zRad);
    }

    /** 三个分量是否都是数值：薄壳转调 {@link EulerConventions#isNumericTriplet(Object[])}。 */
    public static boolean isNumeric(Object[] values) {
        return EulerConventions.isNumericTriplet(values);
    }

    /** 把单条 rotation 关键帧的数值角度换成宿主存储角（pre/post 都换）。 */
    public static void convertRotationKeyframeValues(RawYsmModel.RawKeyframe keyframe) {
        if (keyframe == null) {
            return;
        }
        if (isNumeric(keyframe.postData)) {
            float[] converted = xyzToHostStorage(
                    ((Number) keyframe.postData[0]).floatValue(),
                    ((Number) keyframe.postData[1]).floatValue(),
                    ((Number) keyframe.postData[2]).floatValue());
            keyframe.postData = new Object[]{converted[0], converted[1], converted[2]};
        }
        if (keyframe.hasPreData && isNumeric(keyframe.preData)) {
            float[] converted = xyzToHostStorage(
                    ((Number) keyframe.preData[0]).floatValue(),
                    ((Number) keyframe.preData[1]).floatValue(),
                    ((Number) keyframe.preData[2]).floatValue());
            keyframe.preData = new Object[]{converted[0], converted[1], converted[2]};
        }
    }

    /** 整份动画文件：只换 rotation 通道（position/scale 与渲染端同语义，不动）。 */
    public static void convertRawAnimationFile(RawYsmModel.RawAnimationFile file) {
        if (file == null || file.animations == null) {
            return;
        }
        for (RawYsmModel.RawAnimation animation : file.animations.values()) {
            if (animation == null || animation.boneAnimations == null) {
                continue;
            }
            for (RawYsmModel.RawBoneAnimation boneAnimation : animation.boneAnimations) {
                if (boneAnimation == null || boneAnimation.rotation == null) {
                    continue;
                }
                for (RawYsmModel.RawKeyframe keyframe : boneAnimation.rotation) {
                    convertRotationKeyframeValues(keyframe);
                }
            }
        }
    }
}
