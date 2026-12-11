package com.example.spmexample;

import com.micaftic.morpher.api.FirstPersonArmContext;
import com.micaftic.morpher.api.FirstPersonArmPose;
import com.micaftic.morpher.api.FirstPersonArmProvider;
import com.micaftic.morpher.api.SpmApi;
import com.micaftic.morpher.api.SpmExtension;
import net.minecraft.world.entity.HumanoidArm;

/**
 * 最小可用的 SPM 扩展示例（编译目标：Sparkle's Morpher 2.4.2+）。
 *
 * <p>演示三件事：</p>
 * <ol>
 *   <li>声明扩展身份 → {@code /spm api} 里能看到自己；</li>
 *   <li>往模型包发布两个 Molang 值：{@code ext.spmexample.hand_swing} 与 {@code ext.spmexample.stride}；</li>
 *   <li>接管第一人称手臂（{@code claimsArm}），或改成 {@code applyPose} 那条路在 SPM 手臂上叠增量。</li>
 * </ol>
 *
 * <p>依赖：只需把 SPM 的 jar 作为 {@code compileOnly} / {@code modCompileOnly} 依赖，不需要打包它。
 * 运行时 SPM 是可选依赖：未安装时不要调用 {@link SpmApi}（本示例用 {@code isLoaded} 守卫）。</p>
 */
public final class SpmExampleExtension implements FirstPersonArmProvider, SpmExtension {

    /** 由你的 mod 在客户端初始化末尾调用。 */
    public static void init(boolean spmPresent) {
        if (!spmPresent) {
            return;
        }
        SpmApi.registerExtension(new SpmExampleExtension());
        SpmApi.registerArmProvider(new SpmExampleExtension());

        // 发布数值：模型包里写 ext.spmexample.hand_swing / ext.spmexample.stride 即可用
        SpmApi.registerMolangVariable("spmexample.hand_swing", () -> 0.0);
        SpmApi.registerMolangFunction("spmexample.lerp01", t -> Math.max(0.0, Math.min(1.0, t)));

        SpmApi.addModelListener(new com.micaftic.morpher.api.ModelLifecycleListener() {
            @Override
            public void onModelInstalled(net.minecraft.world.entity.player.Player player, String modelId) {
                // 在这里按模型预热你自己的资源；不要在这里做渲染
            }

            @Override
            public void onModelCleared(net.minecraft.world.entity.player.Player player) {
                // 释放
            }
        });
    }

    // ------------------------------------------------------------------ SpmExtension

    @Override
    public String id() {
        return "spmexample";
    }

    @Override
    public String name() {
        return "SPM Example Extension";
    }

    @Override
    public String version() {
        return "1.0.0";
    }

    // ------------------------------------------------------------------ FirstPersonArmProvider

    /**
     * 两种用法二选一：
     *
     * <ul>
     *   <li>返回 {@code true}：SPM 不再画自己的第一人称手，原版手臂留给你的 mod 动画；</li>
     *   <li>返回 {@code false}：走 {@link #applyPose}，在 SPM 的手臂骨架上叠你自己的增量。</li>
     * </ul>
     *
     * <p>本示例选择第二条路。</p>
     */
    @Override
    public boolean claimsArm(FirstPersonArmContext context) {
        return false;
    }

    @Override
    public void applyPose(FirstPersonArmContext context, FirstPersonArmPose pose) {
        // 以每帧的部分刻做一个很轻的呼吸式摆动，证明增量确实进了 SPM 的手臂骨架。
        String bone = context.arm() == HumanoidArm.LEFT ? "LeftArm" : "RightArm";
        if (!pose.hasBone(bone)) {
            return;
        }
        float sway = (float) Math.sin(context.partialTick() * 0.5f) * 1.5f;
        pose.addBoneRotation(bone, sway, 0.0f, sway * 0.5f);
    }
}
