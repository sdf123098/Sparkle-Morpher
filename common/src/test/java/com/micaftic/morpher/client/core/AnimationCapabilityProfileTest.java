package com.micaftic.morpher.client.core;

import com.micaftic.morpher.client.animation.AnimationFormatValidator;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.AnimationCapabilities;
import dev.spm.core.api.ModelSourceKind;
import dev.spm.core.api.ModelSummary;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link AnimationCapabilityProfile} 是「有没有 timeline / 有没有 sound cue / 有没有控制器」在
 * 宿主侧的唯一真相来源：实测时以它为准，未实测/不可用时才回退到宿主自己的 {@code RawAnimation}。
 */
class AnimationCapabilityProfileTest {

    private static ClipSpec clip(boolean withTimeline, boolean withSound) {
        RawYsmModel.RawAnimation animation = new RawYsmModel.RawAnimation();
        animation.name = "test";
        animation.length = 1f;
        if (withSound) {
            RawYsmModel.RawSoundEffect sound = new RawYsmModel.RawSoundEffect();
            sound.effectName = "block.note_block.pling";
            sound.timestamp = 0.1f;
            animation.soundEffects.add(sound);
        }
        if (withTimeline) {
            RawYsmModel.RawTimelineEvent event = new RawYsmModel.RawTimelineEvent();
            event.timestamp = 0.2f;
            event.events.add("variable.x = 1;");
            animation.timelineEvents.add(event);
        }
        return new ClipSpec("test", animation, List.of(), "animation-main", false, false);
    }

    @Test
    void measuredCapabilitiesWinOverHostSideData() {
        // 实测「没有 timeline / 没有 sound」，而 raw 里其实塞了数据：证明问的是摘要而不是数据。
        AnimationCapabilityProfile measured = AnimationCapabilityProfile.fromSummary(new ModelSummary(
                ModelSourceKind.BBMODEL_PROJECT,
                new AnimationCapabilities(AnimationCapabilities.Coverage.MEASURED,
                        true, false, false, false, false, false, false, false, false, false, false, false),
                1, Set.of("idle")));
        ClipSpec spec = clip(true, true);
        spec.setCapabilities(measured);

        assertFalse(spec.hasTimelineEvents(), "实测没有 timeline 时，不得回退看 raw.timelineEvents");
        assertFalse(spec.hasSoundCues(), "实测没有 sound cue 时，不得回退看 raw.soundEffects");
        assertFalse(spec.hasEvents());
    }

    @Test
    void unavailableCapabilitiesFallBackToHostData() {
        ClipSpec spec = clip(true, true);
        spec.setCapabilities(AnimationCapabilityProfile.unavailable());
        assertTrue(spec.hasTimelineEvents(), "没有摘要时（YSM 原生/夹具）只能沿用宿主数据");
        assertTrue(spec.hasSoundCues());
        assertTrue(spec.hasEvents());
    }

    @Test
    void notProbedCapabilitiesAreNotNegativeEvidence() {
        AnimationCapabilityProfile notProbed = AnimationCapabilityProfile.of(AnimationCapabilities.unprobed());
        assertFalse(notProbed.authoritative(), "NOT_PROBED 不能当作否定证据");
        ClipSpec spec = clip(false, false);
        spec.setCapabilities(notProbed);
        assertFalse(spec.hasTimelineEvents(), "raw 为空时仍然是 false（只是不能据此断言模型没有）");
    }

    @Test
    void validatorRejectsModelsWithNoEffectiveAnimation() {
        AnimationCapabilityProfile empty = AnimationCapabilityProfile.of(AnimationCapabilities.none());
        assertTrue(empty.authoritative());
        assertFalse(empty.hasAny());
        // 模型能力实测为「一项都不生效」→ 任何动作事件都不必再尝试（与 version 无关）。
        assertFalse(AnimationFormatValidator.validate(null, "walk", 99, empty),
                "实测无可用动画的模型不该再被每个动作事件重复尝试");

        AnimationCapabilityProfile some = AnimationCapabilityProfile.of(new AnimationCapabilities(
                AnimationCapabilities.Coverage.MEASURED,
                true, false, false, false, false, false, false, false, false, false, false, false));
        assertTrue(AnimationFormatValidator.validate(null, "walk", 19, some),
                "有生效通道时 version>=19 直接放行");
        assertTrue(AnimationFormatValidator.validate(null, "walk", 19, null),
                "没有能力记录时不参与判断（保持旧行为）");
    }

    @Test
    void describeIsDiagnosticAndStable() {
        AnimationCapabilityProfile measured = AnimationCapabilityProfile.of(new AnimationCapabilities(
                AnimationCapabilities.Coverage.MEASURED,
                true, true, true, false, false, false, true, true, false, true, false, false));
        assertEquals(Map.of(
                "measured", measured.authoritative(),
                "timeline", measured.hasTimeline(),
                "controllers", measured.hasControllers()), Map.of(
                "measured", true,
                "timeline", true,
                "controllers", true));
        assertTrue(measured.describe().startsWith("capabilities measured:"), measured.describe());
    }
}
