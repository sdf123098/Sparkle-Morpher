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

    private static CoreClipRuntime coreRuntime(CoreModelSource source) {
        CoreClipRuntime runtime = CoreClipRuntime.of(source.document(), source.animationLibrary());
        assertNotNull(runtime);
        return runtime;
    }

    @Test
    void animTimeUpdateChangesTheHostPoseWithTheFrameDelta() throws Exception {
        byte[] bytes = fixture("query.anim_time + query.delta_time * 4").getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "seam.bbmodel")) {
            CoreClipRuntime runtime = coreRuntime(source);

            BonePose sixtyHz = runtime.sample(CLIP, 1.0, 1.0 / 60.0);
            BonePose thirtyHz = runtime.sample(CLIP, 1.0, 1.0 / 30.0);
            assertNotEquals(sixtyHz.rotations()[0], thirtyHz.rotations()[0],
                    "写了 anim_time_update 的 clip：C6 BbmodelAnimationSource 换 delta 姿态必须变");
            assertTrue(Math.abs(sixtyHz.rotations()[0]) < Math.abs(thirtyHz.rotations()[0]),
                    "delta 越大推进越多：60Hz=" + sixtyHz.rotations()[0] + " 30Hz=" + thirtyHz.rotations()[0]);
        }
    }

    @Test
    void clipWithoutAnimTimeUpdateIsBitIdenticalAcrossDeltas() throws Exception {
        byte[] bytes = fixture(null).getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "seam.bbmodel")) {
            CoreClipRuntime runtime = coreRuntime(source);

            BonePose sixtyHz = runtime.sample(CLIP, 1.0, 1.0 / 60.0);
            BonePose thirtyHz = runtime.sample(CLIP, 1.0, 1.0 / 30.0);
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

    /** C6：粒子 cue 的 locator / pre_effect_script 通过 CoreClipRuntime (BbmodelAnimationSource) 原样直达宿主，不再经过 lowered 文本往返。 */
    @Test
    void particleCueCarriesLocatorAndPreEffectScriptVerbatim() throws Exception {
        byte[] bytes = particleFixture().getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "particle.bbmodel")) {
            var file = CoreClipRuntime.metadataOnlyFile(source.animationLibrary());
            assertTrue(file.animations.get(CLIP).timelineEvents.isEmpty(),
                    "C6: metadataOnlyFile must not lower particles into timeline text");
            CoreClipRuntime runtime = coreRuntime(source);
            var cues = runtime.cues(CLIP, 0.0, 2.0);
            assertEquals(2, cues.size(), "两条粒子 cue 直接由 BbmodelAnimationSource 给出");
            assertEquals("minecraft:happy_villager", cues.get(0).name());
            assertEquals("head", cues.get(0).locatorName().orElse(""));
            assertTrue(cues.get(0).preEffectScriptText().orElse("").contains("variable.x = 1;"));
        }
    }

    @Test
    void particleCueWithoutMetadataLeavesTheFieldsEmpty() throws Exception {
        byte[] bytes = particleFixture().getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "particle.bbmodel")) {
            CoreClipRuntime runtime = coreRuntime(source);
            var cues = runtime.cues(CLIP, 0.0, 2.0);
            assertEquals(2, cues.size());
            assertEquals("minecraft:flame", cues.get(1).name());
            assertTrue(cues.get(1).locatorName().isEmpty(), "缺失 locator 时为空");
            assertTrue(cues.get(1).preEffectScriptText().isEmpty(), "缺失 pre_effect_script 时为空");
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
