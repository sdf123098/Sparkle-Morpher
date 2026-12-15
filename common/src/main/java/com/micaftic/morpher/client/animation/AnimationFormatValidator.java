package com.micaftic.morpher.client.animation;

import com.micaftic.morpher.client.core.AnimationCapabilityProfile;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;

/**
 * 某个动作事件在当前模型上能不能播。
 *
 * <p>{@code version >= 19} 的旧判据保留（那批 YSM 格式没有动作槽语义，直接放行），新增的一条
 * 判据走内核实测能力：如果模型的能力记录是**实测且一项都不生效**，说明这个模型根本没有可执行的
 * 动画，宿主不该再对每个动作事件重复尝试（原先靠空 clip 反复求值才发现）。
 * 能力记录不可用（{@code UNAVAILABLE}/{@code NOT_PROBED}）时不做任何否定判断，
 * 因为「未断言」不等于「没有」。</p>
 */
public class AnimationFormatValidator {

    public static boolean validate(HostActionEvent<?> event, String animationName, int version) {
        return validate(event, animationName, version, null);
    }

    /**
     * @param capabilities 内核实测能力；{@code null} 或非实测时不参与判断
     */
    public static boolean validate(HostActionEvent<?> event, String animationName, int version,
                                   AnimationCapabilityProfile capabilities) {
        if (capabilities != null && capabilities.authoritative() && !capabilities.hasAny()) {
            return false;
        }
        if (version >= 19) {
            return true;
        }
        ClipSpec animation = event.getAnimatable().getAnimation(animationName);
        if (animation == null) {
            return false;
        }
        return animation.isFromPrimaryAssembly();
    }
}
