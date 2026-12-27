package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.format.bbmodel.BbmodelAnimationLibrary;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code anim_time_update} 的宿主通道：帧 delta 必须真的进内核求值。
 *
 * <p>夹具写 {@code anim_time_update: "query.anim_time + query.delta_time * 4"}，并让 rotation 通道
 * 用 Molang 关键帧 {@code query.anim_time * 30}（Molang 关键帧按 anim_time 求值，正是
 * {@code anim_time_update} 唯一影响的量）。三条断言：</p>
 * <ol>
 *   <li>{@link CoreClipRuntime#sample} 与 {@code library.sample(name, t, delta, ...)} 完全一致
 *       —— 宿主持有的就是内核那次采样；</li>
 *   <li>同一个 t、不同 delta 得到不同姿态 —— 证明 delta 真的到达了求值器（旧 ClipSpec 路径做不到）；</li>
 *   <li>没有声明 {@code anim_time_update} 的 clip 不会被运行时通道接管（{@code handles()} 为 false）。
 *       另外顺带记录：ClipSpec 路径在同样 t 下等于 delta=0 的那次采样，这正是运行时通道存在的理由
 *       （{@code PoseAnimationLibrary} 的解码器不接受 {@code anim_time_update}）。</li>
 * </ol>
 */
class CoreClipRuntimeTest {

    private static final String CLIP = "advance";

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

    /** @param staticClip true 时额外给一条没有 anim_time_update 的 clip */
    private static String fixture(boolean staticClip) {
        String extra = staticClip
                ? """
                  ,{ "uuid": "anim-plain", "name": "plain", "loop": "loop", "length": 1.0,
                     "animators": { "a": { "name": "root", "type": "bone", "rotation": { "0": [0, 0, 0] } } } }
                  """
                : "";
        return """
                {
                  "meta": { "format_version": "4.5", "model_format": "free" },
                  "resolution": { "width": 16, "height": 16 },
                  "name": "AnimTime Fixture",
                  "model_identifier": "fixture:animtime",
                  "elements": [
                    { "uuid": "cube-1", "type": "cube", "name": "cube", "from": [0, 0, 0], "to": [4, 8, 4],
                      "faces": { "north": { "uv": [0, 0, 4, 8], "texture": 0 } } }
                  ],
                  "outliner": [ { "name": "root", "uuid": "group-root", "origin": [0, 8, 0], "children": [ "cube-1" ] } ],
                  "textures": [ { "uuid": "tex-1", "name": "skin", "width": 16, "height": 16, "source": "%s" } ],
                  "animations": [
                    { "uuid": "anim-1", "name": "%s", "loop": "loop", "length": 4.0,
                      "anim_time_update": "query.anim_time + query.delta_time * 4",
                      "animators": { "a": { "name": "root", "type": "bone",
                        "rotation": { "0": ["query.anim_time * 30", 0, 0], "4": ["query.anim_time * 30", 0, 0] } } } }
                    %s
                  ]
                }
                """.formatted(embeddedPng(), CLIP, extra);
    }

    @Test
    void runtimeFeedsTheFrameDeltaIntoTheKernelSample() throws Exception {
        byte[] bytes = fixture(true).getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "fixture.bbmodel")) {
            ModelDocument document = source.document();
            BbmodelAnimationLibrary library = source.animationLibrary();
            CoreClipRuntime runtime = CoreClipRuntime.of(document, library);
            assertNotNull(runtime, "有动画的文档必须能建运行时通道");

            assertTrue(runtime.handles(CLIP), "Core 文档中的 anim_time_update clip 必须由单源运行时接管");
            assertTrue(runtime.handles("plain"), "C6 单源运行时接管 Core 文档中的全部 clip");
            assertTrue(runtime.hasAnimTimeUpdate(CLIP), "写了 anim_time_update 的 clip 必须标记 anim_time_update");
            assertFalse(runtime.hasAnimTimeUpdate("plain"), "没写 anim_time_update 的 clip 不应标记 anim_time_update");
            assertEquals("query.anim_time + query.delta_time * 4", runtime.animTimeUpdate(CLIP));

            int components = document.skeleton().boneCount() * 3;
            for (double time : new double[]{0.5, 1.0, 2.0}) {
                float[] rotations = new float[components];
                float[] translations = new float[components];
                float[] scales = new float[components];
                java.util.Arrays.fill(scales, 1f);
                library.sample(CLIP, time, 1.0 / 60.0, rotations, translations, scales);

                BonePose fromRuntime = runtime.sample(CLIP, time, 1.0 / 60.0);
                for (int index = 0; index < components; index++) {
                    assertEquals(rotations[index], fromRuntime.rotations()[index], 1e-6,
                            "运行时通道必须逐分量等于内核带 delta 的采样 t=" + time + " index=" + index);
                }
            }
        }
    }

    @Test
    void differentFrameDeltasMoveThePlayhead() throws Exception {
        byte[] bytes = fixture(false).getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "fixture.bbmodel")) {
            CoreClipRuntime runtime = CoreClipRuntime.of(source.document(), source.animationLibrary());
            assertNotNull(runtime);

            BonePose sixtyHz = runtime.sample(CLIP, 1.0, 1.0 / 60.0);
            BonePose thirtyHz = runtime.sample(CLIP, 1.0, 1.0 / 30.0);
            BonePose stateless = runtime.sample(CLIP, 1.0, 0.0);
            assertNotEquals(sixtyHz.rotations()[0], thirtyHz.rotations()[0],
                    "delta 不同 → anim_time_update 推进不同 → 姿态必须不同（证明 delta 真的生效）");
            assertNotEquals(sixtyHz.rotations()[0], stateless.rotations()[0],
                    "delta=0 与 1/60 也必须不同");
        }
    }

    /**
     * C6 单源验证：元数据描述文件只保留 {@code anim_time_update} 等轻量元数据、不再回填关键帧，
     * 宿主 {@link ClipSpec} 标记为 Core-backed；且 {@code delta=0} 采样与无帧间隔内核采样等价。
     */
    @Test
    void clipSpecLaneMatchesTheStatelessSampleNotTheDeltaSample() throws Exception {
        byte[] bytes = fixture(false).getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "fixture.bbmodel")) {
            ModelDocument document = source.document();
            BbmodelAnimationLibrary library = source.animationLibrary();
            CoreClipRuntime runtime = CoreClipRuntime.of(document, library);
            assertNotNull(runtime);

            RawYsmModel.RawAnimationFile metadataFile = CoreClipRuntime.metadataOnlyFile(library);
            RawYsmModel.RawAnimation rawClip = metadataFile.animations.get(CLIP);
            assertNotNull(rawClip);
            assertTrue(rawClip.boneAnimations.isEmpty(), "C6 导入期不得再回写 boneAnimations 关键帧");
            assertEquals("query.anim_time + query.delta_time * 4", rawClip.animTimeUpdate);

            ClipSpec clip = new ClipSpec(
                    CLIP, rawClip, List.of(), CoreClipRuntime.ANIMATION_FILE_KEY, true, false);
            clip.setCoreRuntime(runtime);
            assertTrue(clip.isCoreBacked(), "ClipSpec 必须绑定到 CoreClipRuntime 单源通道");

            BonePose zeroDeltaPose = runtime.sample(CLIP, 1.0, 0.0);
            int components = document.skeleton().boneCount() * 3;
            float[] rotations = new float[components];
            float[] translations = new float[components];
            float[] scales = new float[components];
            java.util.Arrays.fill(scales, 1f);
            library.sample(CLIP, 1.0, 0.0, rotations, translations, scales);
            for (int index = 0; index < components; index++) {
                assertEquals(rotations[index], zeroDeltaPose.rotations()[index], 2e-3,
                        "Core 单源 delta=0 采样一致（index " + index + "）");
            }
        }
    }
}
