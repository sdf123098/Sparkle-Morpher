package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.client.core.HostAnimationAssets;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.resource.bundle.AnimationMapper;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.scene.AnimationDecodeLimits;
import dev.spm.core.scene.PoseAnimationLibrary;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 四项接缝的宿主侧证据：
 * <ol>
 *   <li>{@code anim_time_update} 在**宿主求值路径**（{@code PoseAnimationLibrary} + {@code delta_time}）
 *       真的生效：写该字段的模型换 delta 姿态就变；不写的模型两种 delta 逐位一致；</li>
 *   <li>粒子 cue 的 locator / {@code pre_effect_script} 原样到达宿主文本，缺失时为空。</li>
 * </ol>
 */
class HostAnimationSeamTest {

    private static final String CLIP = "sway";

    private static String embeddedPng() {
        try {
            var image = new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            var out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image, "png", out);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("PNG fixture", failure);
        }
    }

    /** @param animTimeUpdate 为空表示不写该字段 */
    private static String fixture(String animTimeUpdate) {
        String field = animTimeUpdate == null ? ""
                : "\"anim_time_update\": \"" + animTimeUpdate + "\",";
        return """
                {
                  "meta": { "format_version": "4.5", "model_format": "free" },
                  "resolution": { "width": 16, "height": 16 },
                  "name": "Seam Fixture",
                  "model_identifier": "fixture:seam",
                  "elements": [
                    { "uuid": "cube-1", "type": "cube", "name": "cube", "from": [0, 0, 0], "to": [4, 8, 4],
                      "faces": { "north": { "uv": [0, 0, 4, 8], "texture": 0 } } }
                  ],
                  "outliner": [ { "name": "root", "uuid": "group-root", "origin": [0, 8, 0], "children": [ "cube-1" ] } ],
                  "textures": [ { "uuid": "tex-1", "name": "skin", "width": 16, "height": 16, "source": "%s" } ],
                  "animations": [
                    { "uuid": "anim-1", "name": "%s", "loop": "loop", "length": 4.0,
                      %s
                      "animators": { "a": { "name": "root", "type": "bone",
                        "rotation": { "0": ["query.anim_time * 20", 0, 0], "4": ["query.anim_time * 20", 0, 0] } } } }
                  ]
                }
                """.formatted(embeddedPng(), CLIP, field);
    }

    private static PoseAnimationLibrary hostLibrary(CoreModelSource source) {
        ModelDocument document = source.document();
        AnimationClipSet clips = CoreAnimationAdapter.adapt(document, source.animationLibrary());
        ClipSpec clip = clips.getAnimations().get(CLIP);
        assertNotNull(clip);
        return HostAnimationAssets.compileLibrary("test:seam",
                new LinkedHashMap<>(Map.of(CLIP, clip)), document.skeleton(),
                BonePose.identity(document.skeleton().boneCount()), AnimationDecodeLimits.localYsm());
    }

    @Test
    void animTimeUpdateChangesTheHostPoseWithTheFrameDelta() throws Exception {
        byte[] bytes = fixture("query.anim_time + query.delta_time * 4").getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "seam.bbmodel")) {
            ModelDocument document = source.document();
            PoseAnimationLibrary library = hostLibrary(source);
            BonePose bind = BonePose.identity(document.skeleton().boneCount());

            BonePose sixtyHz = HostAnimationAssets.sampleClipAt(library, CLIP, 1.0, 1.0 / 60.0, bind);
            BonePose thirtyHz = HostAnimationAssets.sampleClipAt(library, CLIP, 1.0, 1.0 / 30.0, bind);
            assertNotEquals(sixtyHz.rotations()[0], thirtyHz.rotations()[0],
                    "写了 anim_time_update 的 clip：宿主路径换 delta 姿态必须变（否则该字段对宿主无效）");
            // 60Hz 的帧更小 → anim_time 推进更少 → 角度更小
            assertTrue(Math.abs(sixtyHz.rotations()[0]) < Math.abs(thirtyHz.rotations()[0]),
                    "delta 越大推进越多：60Hz=" + sixtyHz.rotations()[0] + " 30Hz=" + thirtyHz.rotations()[0]);
        }
    }

    @Test
    void clipWithoutAnimTimeUpdateIsBitIdenticalAcrossDeltas() throws Exception {
        byte[] bytes = fixture(null).getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "seam.bbmodel")) {
            ModelDocument document = source.document();
            PoseAnimationLibrary library = hostLibrary(source);
            BonePose bind = BonePose.identity(document.skeleton().boneCount());

            BonePose sixtyHz = HostAnimationAssets.sampleClipAt(library, CLIP, 1.0, 1.0 / 60.0, bind);
            BonePose thirtyHz = HostAnimationAssets.sampleClipAt(library, CLIP, 1.0, 1.0 / 30.0, bind);
            assertArrayEqualsBitExact(sixtyHz.rotations(), thirtyHz.rotations(),
                    "没写 anim_time_update 的 clip 必须逐位零回归");
        }
    }

    private static void assertArrayEqualsBitExact(float[] expected, float[] actual, String message) {
        assertEquals(expected.length, actual.length, message);
        for (int index = 0; index < expected.length; index++) {
            assertEquals(Float.floatToIntBits(expected[index]), Float.floatToIntBits(actual[index]),
                    message + " (index " + index + ")");
        }
    }

    /** 粒子 cue 的 locator / pre_effect_script 必须原样进宿主文本；缺失时为空白。 */
    @Test
    void particleCueCarriesLocatorAndPreEffectScriptVerbatim() throws Exception {
        byte[] bytes = particleFixture().getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "particle.bbmodel")) {
            var file = CoreAnimationAdapter.adaptToFile(source.document(), source.animationLibrary());
            var animation = file.animations.get(CLIP);
            assertNotNull(animation, "clipped 必须被适配");
            assertEquals(2, animation.timelineEvents.size(), "两条粒子 cue 各落成一条 lowered 事件");
            String text = animation.timelineEvents.get(0).events.get(0);
            assertTrue(text.startsWith("ysm.animation_particle('"), text);
            String[] parts = text.substring("ysm.animation_particle(".length()).split("'", -1);
            // parts: '', b64effect, ',', b64locator, ',', {pre}, ')'
            String effect = new String(Base64.getDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            String locator = new String(Base64.getDecoder().decode(parts[3]), StandardCharsets.UTF_8);
            assertEquals("minecraft:happy_villager", effect, "效果名必须是作者原文");
            assertEquals("head", locator, "locator 必须原样带出");
            assertTrue(text.contains("{variable.x = 1;}"), "pre_effect_script 必须原样带出：" + text);
        }
    }

    @Test
    void particleCueWithoutMetadataLeavesTheFieldsEmpty() throws Exception {
        byte[] bytes = particleFixture().getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "particle.bbmodel")) {
            var file = CoreAnimationAdapter.adaptToFile(source.document(), source.animationLibrary());
            var animation = file.animations.get(CLIP);
            // 第二条 cue 只有效果名
            String text = animation.timelineEvents.get(1).events.get(0);
            assertTrue(text.endsWith("','',{})"), "缺失 locator / pre_effect_script 时留空，不发明命名：" + text);
        }
    }

    private static String particleFixture() {
        return """
                {
                  "meta": { "format_version": "4.5", "model_format": "free" },
                  "resolution": { "width": 16, "height": 16 },
                  "name": "Particle Fixture",
                  "model_identifier": "fixture:particle",
                  "elements": [
                    { "uuid": "cube-1", "type": "cube", "name": "cube", "from": [0, 0, 0], "to": [4, 8, 4],
                      "faces": { "north": { "uv": [0, 0, 4, 8], "texture": 0 } } }
                  ],
                  "outliner": [ { "name": "root", "uuid": "group-root", "origin": [0, 8, 0], "children": [ "cube-1" ] } ],
                  "textures": [ { "uuid": "tex-1", "name": "skin", "width": 16, "height": 16, "source": "%s" } ],
                  "animations": [
                    { "uuid": "anim-1", "name": "%s", "loop": "loop", "length": 2.0,
                      "animators": { "a": { "name": "root", "type": "bone",
                        "rotation": { "0": [0, 0, 0] },
                        "particle_effects": {
                          "0.5": { "effect": "minecraft:happy_villager", "locator": "head",
                                   "pre_effect_script": "variable.x = 1;" },
                          "1.5": { "effect": "minecraft:flame" }
                        } } } }
                  ]
                }
                """.formatted(embeddedPng(), CLIP);
    }
}
