package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.scene.AnimationSampler;

/**
 * Blockbench 欧拉角（THREE {@code 'XYZ'} 序，度）与宿主渲染端存储角之间的等价换算。
 *
 * <p><b>数学全部来自内核</b>（1.3.6 起公开）：{@link AnimationSampler#toMatrix} 合成
 * {@code Rx*Ry*Rz}、{@link AnimationSampler#fromMatrix} 分解、{@link AnimationSampler#toConvention} /
 * {@link AnimationSampler#fromConvention} 往返「作者单位 ↔ Core 弧度」。这里不再自己解欧拉角，
 * 只剩两项宿主约定：</p>
 * <ul>
 *   <li>把作者角度当 {@link AnimationSampler.AxisConvention#POSITIVE_DEGREES} 读入 Core；</li>
 *   <li>把 Core 矩阵写成宿主存储角：宿主渲染端按 {@code Rz(z)·Ry(y)·Rx(x)} 合成并且 X/Y 取负，
 *       所以要解的是 {@code Rz·Ry·Rx == M}，等价于对 {@code Mᵀ} 做 Core 序分解再取反
 *       （{@code Rz(c)Ry(b)Rx(a) = M  ⇔  Rx(-a)Ry(-b)Rz(-c) = Mᵀ}）。</li>
 * </ul>
 *
 * <p>万向锁由内核 {@code fromMatrix} 定义（{@code |m02|≥1} 时 x 钉 0、全部旋转由 z 承担，
 * 结果确定且能还原同一矩阵），因此这里不再写第二套退化分支。</p>
 */
public final class CoreEulerCompat {

    private CoreEulerCompat() {
    }

    /**
     * XYZ(度) → 宿主存储角(度)：结果按 {@code (+a, -b, +c)} 表达同一姿态。
     *
     * <p>整条换算只有两次内核调用：作者度 → Core 弧度（{@link AnimationSampler#fromConvention}，
     * {@code POSITIVE_DEGREES}），再由内核 {@link AnimationSampler#reorder} 把 XYZ 表示改写成
     * ZYX 表示（姿态不变，只换欧拉序；万向锁由内核 {@code fromMatrix} 的规则处理）。</p>
     *
     * <p><b>为什么 X 不取负（2026-12-02 实测修正）</b>：宿主采样链在把关键帧送进渲染前还会对
     * X/Z 各取一次负（等价于绕 Y 转 180°）。旧实现这里也把 X 取负，于是「作者 − 内核 − 采样」
     * 三次符号叠加后，动作的俯仰整体落到了反方向——挥手、挥剑、持盾的手臂全朝身后摆。
     * 现在 X 保持作者符号，采样那一次取负正好把它翻到宿主约定（+X = 前）。
     * Y 仍取负：它与采样/镜像配合后侧向才是正确的。</p>
     */
    public static float[] xyzToHostStorage(float xDeg, float yDeg, float zDeg) {
        double[] authoredRadians = AnimationSampler.fromConvention(
                new double[]{xDeg, yDeg, zDeg}, AnimationSampler.AxisConvention.POSITIVE_DEGREES);
        // 内核命名：ZYX 常量 = Core 序 Rx*Ry*Rz（作者 XYZ 姿态用它在 toMatrix 里合成）；
        // XYZ 常量 = 转置后的表示（Rz*Ry*Rx）。因此「作者姿态 → 宿主 Rz*Ry*Rx 分解」是 (ZYX → XYZ)。
        double[] zyx = AnimationSampler.reorder(authoredRadians,
                AnimationSampler.EulerOrder.ZYX, AnimationSampler.EulerOrder.XYZ);
        // 宿主存储角 = (+deg zyxX, -deg zyxY, +deg zyxZ)。
        return new float[]{
                (float) Math.toDegrees(zyx[0]),
                (float) -Math.toDegrees(zyx[1]),
                (float) Math.toDegrees(zyx[2])};
    }

    /** XYZ 弧度 → 宿主存储角弧度（适配层内部用，省一次度/弧度往返）。 */
    public static double[] xyzRadiansToHostStorageRadians(double xRad, double yRad, double zRad) {
        float[] degrees = xyzToHostStorage((float) Math.toDegrees(xRad),
                (float) Math.toDegrees(yRad), (float) Math.toDegrees(zRad));
        return new double[]{Math.toRadians(degrees[0]), Math.toRadians(degrees[1]), Math.toRadians(degrees[2])};
    }

    /** 三个分量是否都是数值（Molang 字符串无法静态换算，保持原样）。 */
    public static boolean isNumeric(Object[] values) {
        if (values == null || values.length < 3) {
            return false;
        }
        for (int index = 0; index < 3; index++) {
            if (!(values[index] instanceof Number)) {
                return false;
            }
        }
        return true;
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
