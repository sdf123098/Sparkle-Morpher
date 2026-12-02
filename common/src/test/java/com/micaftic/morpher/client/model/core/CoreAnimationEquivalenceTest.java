package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.client.core.HostAnimationAssets;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.format.bbmodel.BbmodelAnimationLibrary;
import dev.spm.core.scene.AnimationSampler;
import dev.spm.core.scene.MolangContext;
import dev.spm.core.scene.PoseAnimationLibrary;
import dev.spm.core.scene.ScriptBudget;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 动画等价性闸门：同一份 {@code .bbmodel} 分别走两条路径，在 0 / 0.25 / 0.5 / 0.75 / 1 秒上
 * 逐骨骼比较姿态，容差 1e-4。
 *
 * <ul>
 *   <li>参考侧：内核 {@link BbmodelAnimationLibrary#sample}（新链路的数值权威）；</li>
 *   <li>被测侧：{@link CoreAnimationAdapter} 产出的 {@link ClipSpec}，走宿主现有求值路径
 *       {@link HostAnimationAssets#compileLibrary} → {@link PoseAnimationLibrary#sample}。</li>
 * </ul>
 *
 * <h2>rotation 为什么按「合成矩阵」比</h2>
 * 两边的数值语义本来就不同：内核给的是 Blockbench {@code XYZ} 序的姿态
 * （{@code Rx·Ry·Rz}），宿主渲染端按 {@code Rz·Ry·Rx} 合成并且 X/Y 取负。适配层做了一次等价
 * 分解，所以「同一个姿态」在两边的**分量**不必相同，但合成出来的 3×3 必须相同。
 * 另外三条断言守住了不允许退化的部分：
 * <ul>
 *   <li>单轴关键帧：分解是恒等的，分量必须逐项一致（{@code singleAxisKeysStayComponentExact}）；</li>
 *   <li>万向锁：{@code (0, 90, 0)} 处分解不唯一，只能按矩阵等价判定（{@code gimbalLockStillComposesTheSameRotation}）；</li>
 *   <li>translation / scale：与姿态无关，始终逐分量一致。</li>
 * </ul>
 */
class CoreAnimationEquivalenceTest {

    private static final double TOLERANCE = 1e-4;
    private static final double[] TIMES = {0.0, 0.25, 0.5, 0.75, 1.0};
    private static final String CLIP = "sway";

    /** 1×1 ARGB PNG（ImageIO 写出，保证可解码）：贴图只为让材质表成立，与动画数值无关。 */
    private static byte[] png1x1() {
        try {
            var image = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0, 0, 0x00000000);
            var out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("PNG fixture", failure);
        }
    }

    /**
     * 一条循环动画：rotation 三轴（含多轴组合）、position、scale 各有自己的时间轴，
     * 首尾时刻一致（真正的 loop），因此 0s 与 1s 必须给出同一姿态。
     */
    private static String fixture() {
        String source = "data:image/png;base64," + Base64.getEncoder().encodeToString(png1x1());
        return """
                {
                  "meta": { "format_version": "4.5", "model_format": "free" },
                  "resolution": { "width": 16, "height": 16 },
                  "name": "Equivalence Fixture",
                  "model_identifier": "fixture:equivalence",
                  "elements": [
                    {
                      "uuid": "cube-1",
                      "type": "cube",
                      "name": "torso_cube",
                      "from": [0, 0, 0],
                      "to": [4, 12, 2],
                      "origin": [0, 12, 0],
                      "faces": {
                        "north": { "uv": [0, 0, 4, 12], "texture": 0 },
                        "south": { "uv": [4, 0, 8, 12], "texture": 0 },
                        "east":  { "uv": [8, 0, 10, 12], "texture": 0 },
                        "west":  { "uv": [10, 0, 12, 12], "texture": 0 },
                        "up":    { "uv": [0, 12, 4, 14], "texture": 0 },
                        "down":  { "uv": [4, 12, 8, 14], "texture": 0 }
                      }
                    }
                  ],
                  "outliner": [
                    { "name": "root", "uuid": "group-root", "origin": [0, 12, 0], "children": [ "cube-1" ] }
                  ],
                  "textures": [
                    { "uuid": "tex-1", "name": "skin", "width": 16, "height": 16, "source": "%s" }
                  ],
                  "animations": [
                    {
                      "uuid": "anim-1",
                      "name": "%s",
                      "loop": "loop",
                      "length": 1.0,
                      "animators": {
                        "animator-root": {
                          "name": "root",
                          "type": "bone",
                          "rotation": {
                            "0":   [0, 0, 0],
                            "0.5": [10, 20, 30],
                            "1":   [0, 0, 0]
                          },
                          "position": {
                            "0": [0, 0, 0],
                            "1": [0, 0, 0]
                          },
                          "scale": {
                            "0": [1, 1, 1],
                            "1": [1, 1, 1]
                          }
                        }
                      }
                    }
                  ]
                }
                """.formatted(source, CLIP);
    }

    /** 单轴关键帧夹具：每个采样时刻只有一个轴非零，分解为恒等，分量必须逐项一致。 */
    private static String singleAxisFixture() {
        String source = "data:image/png;base64," + Base64.getEncoder().encodeToString(png1x1());
        return """
                {
                  "meta": { "format_version": "4.5", "model_format": "free" },
                  "resolution": { "width": 16, "height": 16 },
                  "name": "Single Axis Fixture",
                  "model_identifier": "fixture:single-axis",
                  "elements": [
                    { "uuid": "cube-1", "type": "cube", "name": "torso_cube", "from": [0, 0, 0], "to": [4, 12, 2],
                      "faces": { "north": { "uv": [0, 0, 4, 12], "texture": 0 } } }
                  ],
                  "outliner": [ { "name": "root", "uuid": "group-root", "origin": [0, 12, 0], "children": [ "cube-1" ] } ],
                  "textures": [ { "uuid": "tex-1", "name": "skin", "width": 16, "height": 16, "source": "%s" } ],
                  "animations": [
                    { "uuid": "anim-1", "name": "%s", "loop": "loop", "length": 1.0,
                      "animators": {
                        "a": { "name": "root", "type": "bone",
                               "rotation": { "0": [0, 0, 0], "0.25": [25, 0, 0], "0.5": [0, 40, 0],
                                             "0.75": [0, 0, 55], "1": [0, 0, 0] } } } }
                  ]
                }
                """.formatted(source, CLIP);
    }

    /** 万向锁夹具：{@code (0, 90, 0)} 处 ZYX 分解不唯一。 */
    private static String gimbalFixture() {
        String source = "data:image/png;base64," + Base64.getEncoder().encodeToString(png1x1());
        return """
                {
                  "meta": { "format_version": "4.5", "model_format": "free" },
                  "resolution": { "width": 16, "height": 16 },
                  "name": "Gimbal Fixture",
                  "model_identifier": "fixture:gimbal",
                  "elements": [
                    { "uuid": "cube-1", "type": "cube", "name": "torso_cube", "from": [0, 0, 0], "to": [4, 12, 2],
                      "faces": { "north": { "uv": [0, 0, 4, 12], "texture": 0 } } }
                  ],
                  "outliner": [ { "name": "root", "uuid": "group-root", "origin": [0, 12, 0], "children": [ "cube-1" ] } ],
                  "textures": [ { "uuid": "tex-1", "name": "skin", "width": 16, "height": 16, "source": "%s" } ],
                  "animations": [
                    { "uuid": "anim-1", "name": "%s", "loop": "hold", "length": 1.0,
                      "animators": {
                        "a": { "name": "root", "type": "bone",
                               "rotation": { "0": [0, 90, 0], "1": [0, 90, 0] } } } }
                  ]
                }
                """.formatted(source, CLIP);
    }

    @Test
    void adapterClipSpecReproducesKernelSampling() throws Exception {
        assertEquivalent(fixture());
    }

    @Test
    void singleAxisKeysStayComponentExact() throws Exception {
        byte[] bytes = singleAxisFixture().getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "fixture.bbmodel")) {
            ModelDocument document = source.document();
            BbmodelAnimationLibrary library = source.animationLibrary();
            int boneCount = document.skeleton().boneCount();
            int components = boneCount * 3;
            ScriptBudget budget = new ScriptBudget(4_000_000L, 64, new CancellationToken());
            PoseAnimationLibrary hostLibrary = hostLibrary(document, library);

            for (double time : TIMES) {
                float[] kernelRotations = new float[components];
                float[] kernelTranslations = new float[components];
                float[] kernelScales = new float[components];
                java.util.Arrays.fill(kernelScales, 1f);
                library.sample(CLIP, time, kernelRotations, kernelTranslations, kernelScales);

                MolangContext context = new MolangContext(Map.of("anim_time", time), Map.of(), Map.of(), budget);
                BonePose hostPose = hostLibrary.sample(CLIP, time, context, BonePose.identity(boneCount));
                float[] hostRotations = hostPose.rotations();

                for (int index = 0; index < components; index++) {
                    assertEquals(kernelRotations[index], hostRotations[index], TOLERANCE,
                            "单轴关键帧的 rotation 分量必须逐项一致 t=" + time + "s index=" + index);
                }
            }
        }
    }

    @Test
    void gimbalLockStillComposesTheSameRotation() throws Exception {
        byte[] bytes = gimbalFixture().getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "fixture.bbmodel")) {
            ModelDocument document = source.document();
            BbmodelAnimationLibrary library = source.animationLibrary();
            int boneCount = document.skeleton().boneCount();
            int components = boneCount * 3;
            ScriptBudget budget = new ScriptBudget(4_000_000L, 64, new CancellationToken());
            PoseAnimationLibrary hostLibrary = hostLibrary(document, library);

            float[] kernelRotations = new float[components];
            float[] kernelTranslations = new float[components];
            float[] kernelScales = new float[components];
            java.util.Arrays.fill(kernelScales, 1f);
            library.sample(CLIP, 0.0, kernelRotations, kernelTranslations, kernelScales);

            MolangContext context = new MolangContext(Map.of("anim_time", 0.0), Map.of(), Map.of(), budget);
            BonePose hostPose = hostLibrary.sample(CLIP, 0.0, context, BonePose.identity(boneCount));

            // 90° 的 Y 轴：分解不唯一，但合成矩阵必须一致。
            for (int bone = 0; bone < boneCount; bone++) {
                assertMatrixEquals(kernelRotations, hostPose.rotations(), bone, "gimbal y=90");
            }
            // 并且确实转到了 90°，避免「两边都退化成单位矩阵」式假通过。
            // 行主序 Rx·Ry·Rz 下 Ry(90°) 的 m20 = -sin(90°) = -1、m02 = +1。
            double[][] kernel = compose(kernelRotations[0], kernelRotations[1], kernelRotations[2],
                    AnimationSampler.EulerOrder.ZYX);
            assertEquals(-1.0, kernel[2][0], TOLERANCE, "Ry(90°) 的 m20 应为 -1");
            assertEquals(1.0, kernel[0][2], TOLERANCE, "Ry(90°) 的 m02 应为 +1");
        }
    }

    @Test
    void midClipKeyIsActuallyDriven() throws Exception {
        byte[] bytes = fixture().getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "fixture.bbmodel")) {
            ModelDocument document = source.document();
            BbmodelAnimationLibrary library = source.animationLibrary();
            int components = document.skeleton().boneCount() * 3;
            float[] rotations = new float[components];
            float[] translations = new float[components];
            float[] scales = new float[components];
            java.util.Arrays.fill(scales, 1f);
            library.sample(CLIP, 0.5, rotations, translations, scales);
            assertEquals(Math.toRadians(10.0), rotations[0], TOLERANCE, "X 轴作者角 10°");
            assertEquals(Math.toRadians(20.0), rotations[1], TOLERANCE, "Y 轴作者角 20°");
            assertEquals(Math.toRadians(30.0), rotations[2], TOLERANCE, "Z 轴作者角 30°");

            ClipSpec clip = CoreAnimationAdapter.adapt(document, library).getAnimations().get(CLIP);
            List<Object> storedX = rotationKeyValues(clip, 0);
            assertTrue(storedX.stream().anyMatch(value -> Math.abs(((Number) value).doubleValue()) > 1.0),
                    "适配层必须把作者角度写进 rotation 关键帧（非全零）");
        }
    }

    private static void assertEquivalent(String json) throws Exception {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "fixture.bbmodel")) {
            ModelDocument document = source.document();
            BbmodelAnimationLibrary library = source.animationLibrary();
            assertTrue(library.contains(CLIP), "内核必须编译出夹具里的 '" + CLIP + "' 动画");

            int boneCount = document.skeleton().boneCount();
            int components = boneCount * 3;
            ScriptBudget budget = new ScriptBudget(4_000_000L, 64, new CancellationToken());
            PoseAnimationLibrary hostLibrary = hostLibrary(document, library);

            for (double time : TIMES) {
                float[] kernelRotations = new float[components];
                float[] kernelTranslations = new float[components];
                float[] kernelScales = new float[components];
                java.util.Arrays.fill(kernelScales, 1f);
                library.sample(CLIP, time, kernelRotations, kernelTranslations, kernelScales);

                MolangContext context = new MolangContext(
                        Map.of("anim_time", time), Map.of(), Map.of(), budget);
                BonePose hostPose = hostLibrary.sample(CLIP, time, context, BonePose.identity(boneCount));

                float[] hostTranslations = hostPose.translations();
                float[] hostScales = hostPose.scales();
                for (int index = 0; index < components; index++) {
                    assertEquals(kernelTranslations[index], hostTranslations[index], TOLERANCE,
                            "translation mismatch t=" + time + "s index=" + index);
                    assertEquals(kernelScales[index], hostScales[index], TOLERANCE,
                            "scale mismatch t=" + time + "s index=" + index);
                }
                for (int bone = 0; bone < boneCount; bone++) {
                    assertMatrixEquals(kernelRotations, hostPose.rotations(), bone, "t=" + time + "s");
                }
            }
        }
    }

    private static PoseAnimationLibrary hostLibrary(ModelDocument document, BbmodelAnimationLibrary library) {
        AnimationClipSet clips = CoreAnimationAdapter.adapt(document, library);
        ClipSpec clip = clips.getAnimations().get(CLIP);
        assertNotNull(clip, "适配层必须产出 ClipSpec");
        return HostAnimationAssets.compileLibrary("test:core-equivalence",
                new LinkedHashMap<>(Map.of(CLIP, clip)),
                document.skeleton(), BonePose.identity(document.skeleton().boneCount()));
    }

    /** 内核 XYZ 合成 vs 宿主 ZYX 合成：3×3 逐元素比较。 */
    private static void assertMatrixEquals(float[] kernelRotations, float[] hostRotations, int bone, String where) {
        int offset = bone * 3;
        // 内核给的是作者 XYZ 序的姿态（Rx·Ry·Rz）：内核的 ZYX 常量就是 Core 序（Rx·Ry·Rz）合成。
        double[][] kernel = compose(kernelRotations[offset], kernelRotations[offset + 1],
                kernelRotations[offset + 2], AnimationSampler.EulerOrder.ZYX);
        // 宿主渲染端是 Rz(z)·Ry(y)·Rx(x)，在内核的命名里是 XYZ 序（= 转置后的 Core 序）。
        double[][] host = compose(hostRotations[offset], hostRotations[offset + 1],
                hostRotations[offset + 2], AnimationSampler.EulerOrder.XYZ);
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                assertEquals(kernel[row][column], host[row][column], TOLERANCE,
                        "rotation matrix mismatch at " + where + " bone#" + bone + " [" + row + "][" + column + "]");
            }
        }
    }

    /** 测试专用的矩阵视图：直接问内核要某个欧拉序的合成矩阵（生产代码不留重复数学）。 */
    private static double[][] compose(double x, double y, double z, AnimationSampler.EulerOrder order) {
        double[] flat = AnimationSampler.toMatrix(new double[]{x, y, z}, order);
        return new double[][]{
                {flat[0], flat[1], flat[2]},
                {flat[3], flat[4], flat[5]},
                {flat[6], flat[7], flat[8]}};
    }

    private static List<Object> rotationKeyValues(ClipSpec clip, int axis) {
        List<Object> values = new java.util.ArrayList<>();
        for (var bone : clip.raw().boneAnimations) {
            for (var keyframe : bone.rotation) {
                values.add(keyframe.postData[axis]);
            }
        }
        return values;
    }
}
