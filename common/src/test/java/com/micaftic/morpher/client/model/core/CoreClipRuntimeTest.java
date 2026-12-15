package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.client.core.HostAnimationAssets;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.format.bbmodel.BbmodelAnimationLibrary;
import dev.spm.core.scene.AnimationDecodeLimits;
import dev.spm.core.scene.MolangContext;
import dev.spm.core.scene.PoseAnimationLibrary;
import dev.spm.core.scene.ScriptBudget;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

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

            assertTrue(runtime.handles(CLIP), "写了 anim_time_update 的 clip 必须被运行时通道接管");
            assertFalse(runtime.handles("plain"), "没写 anim_time_update 的 clip 不接管");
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
     * 记录 ClipSpec 路径的已知边界：{@code PoseAnimationLibrary} 的解码器不接受
     * {@code anim_time_update}，所以固定步路径的等价物是「delta=0」的那次内核采样。
     * 这条断言不是为了锁住缺陷，而是让「运行时通道 vs 固定步通道」的差异在测试里可见：
     * 一旦内核把 {@code anim_time_update} 加进解码器，这条测试会失败并提示可以删掉运行时通道。
     */
    @Test
    void clipSpecLaneMatchesTheStatelessSampleNotTheDeltaSample() throws Exception {
        byte[] bytes = fixture(false).getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "fixture.bbmodel")) {
            ModelDocument document = source.document();
            BbmodelAnimationLibrary library = source.animationLibrary();
            ClipSpec clip = CoreAnimationAdapter.adapt(document, library).getAnimations().get(CLIP);
            assertNotNull(clip);

            ScriptBudget budget = new ScriptBudget(4_000_000L, 64, new CancellationToken());
            PoseAnimationLibrary hostLibrary = HostAnimationAssets.compileLibrary("test:animtime",
                    new LinkedHashMap<>(Map.of(CLIP, clip)), document.skeleton(),
                    BonePose.identity(document.skeleton().boneCount()),
                    AnimationDecodeLimits.localYsm());
            MolangContext context = new MolangContext(Map.of("anim_time", 1.0), Map.of(), Map.of(), budget);
            BonePose hostPose = hostLibrary.sample(CLIP, 1.0, context,
                    BonePose.identity(document.skeleton().boneCount()));

            // 关键帧值在导入期按「作者时间为准」烘好，因此固定步通道给出的是不含 anim_time_update 的结果：
            // 与 delta=0 的内核采样一致（容差留给 Molang 烘值）。
            int components = document.skeleton().boneCount() * 3;
            float[] rotations = new float[components];
            float[] translations = new float[components];
            float[] scales = new float[components];
            java.util.Arrays.fill(scales, 1f);
            library.sample(CLIP, 1.0, 0.0, rotations, translations, scales);
            for (int index = 0; index < components; index++) {
                assertEquals(rotations[index], hostPose.rotations()[index], 2e-3,
                        "固定步通道 = delta=0 的内核采样（index " + index + "）");
            }
        }
    }
}
