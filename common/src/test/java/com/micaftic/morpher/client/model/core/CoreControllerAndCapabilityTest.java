package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.client.core.AnimationCapabilityProfile;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationControllerSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ControllerSpec;
import com.micaftic.morpher.client.model.MainModelData;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.api.ModelSourceKind;
import dev.spm.core.format.bbmodel.BbmodelControllerLibrary;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 控制器 + 能力摘要 + 判型路由的行为测试。
 *
 * <p>三件事各自对应一条验收要求：bbmodel {@code animation_controllers} 装回宿主槽
 * （作者的混合/脚本字段必须从源 JSON 恢复、仍拿不到的字段必须显式记录）、
 * {@code AnimationCapabilities} 成为「有没有 timeline」的唯一真相来源、
 * {@code PackageClassifier} 决定宿主分支。</p>
 */
class CoreControllerAndCapabilityTest {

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

    /**
     * 一条带控制器、带 sound/particle cue、带 timeline 的 bbmodel 工程。
     *
     * <p>三个状态各自覆盖一种作者写法：{@code idle} 只写标量混合与进/出脚本，{@code walk}
     * 什么都不写（用于断言「未写时为 0」）外加 {@code blend_via_shortest_path}，
     * {@code blend_curve} 写点曲线 {@code blend_transitions}。</p>
     */
    private static String controllerFixture() {
        return """
                {
                  "meta": { "format_version": "4.5", "model_format": "free" },
                  "resolution": { "width": 16, "height": 16 },
                  "name": "Controller Fixture",
                  "model_identifier": "fixture:controller",
                  "elements": [
                    { "uuid": "cube-1", "type": "cube", "name": "cube", "from": [0, 0, 0], "to": [4, 8, 4],
                      "faces": { "north": { "uv": [0, 0, 4, 8], "texture": 0 } } }
                  ],
                  "outliner": [ { "name": "root", "uuid": "group-root", "origin": [0, 8, 0], "children": [ "cube-1" ] } ],
                  "textures": [ { "uuid": "tex-1", "name": "skin", "width": 16, "height": 16, "source": "%s" } ],
                  "animations": [
                    { "uuid": "anim-idle", "name": "idle", "loop": "loop", "length": 1.0,
                      "animators": { "a": { "name": "root", "type": "bone", "rotation": { "0": [0, 0, 0] } } } },
                    { "uuid": "anim-walk", "name": "walk", "loop": "loop", "length": 1.0,
                      "animators": { "a": { "name": "root", "type": "bone", "rotation": { "0": [0, 10, 0] } } } }
                  ],
                  "animation_controllers": [
                    { "name": "locomotion",
                      "initial_state": "idle",
                      "states": {
                        "idle": {
                          "animations": [ "idle", { "walk": 0.5 } ],
                          "transitions": [ { "walk": "query.moving" } ],
                          "blend_transition": 0.1,
                          "on_entry": [ "variable.on = 1;" ],
                          "on_exit": [ "variable.on = 0;" ]
                        },
                        "walk": {
                          "animations": [ "walk" ],
                          "transitions": [ { "idle": "!query.moving" } ],
                          "blend_via_shortest_path": true
                        },
                        "blend_curve": {
                          "animations": [ "idle" ],
                          "blend_transitions": { "0": 1.0, "0.25": 0.0 }
                        }
                      } }
                  ]
                }
                """.formatted(embeddedPng());
    }

    @Test
    void controllersRoundTripThroughHostSpecsWithAuthoredWeights() throws Exception {
        byte[] bytes = controllerFixture().getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "fixture.bbmodel")) {
            ModelDocument document = source.document();
            BbmodelControllerLibrary library = source.controllerLibrary();
            assertEquals(1, library.controllerCount(), "内核必须编译出 'locomotion'");
            assertEquals("idle", library.controller("locomotion").initialState(), "作者 initial_state");

            CoreControllerAdapter.Adapted adapted = CoreControllerAdapter.adapt(document, library);
            var spec = com.micaftic.morpher.resource.bundle.AnimationMapper
                    .buildControllers(adapted.file().controllers, false).get("locomotion");
            assertNotNull(spec, "控制器必须进宿主 ControllerSpec 槽");
            assertEquals("idle", spec.initialState());

            var idle = spec.states().get("idle");
            assertNotNull(idle, "idle 状态必须存在");
            assertEquals(2, idle.animations().size(), "作者写了两个 clip（其中一个带权重）");
            assertEquals("idle", idle.animations().get(0).animationName());
            assertNull(idle.animations().get(0).weight(), "权重 1.0 不需要混合表达式");
            assertEquals("walk", idle.animations().get(1).animationName());
            assertNotNull(idle.animations().get(1).weight(), "作者权重 0.5 必须保留成混合项");

            var walk = spec.states().get("walk");
            assertNotNull(walk);
            assertEquals(1, walk.transitions().size(), "walk → idle 转移必须保留");
            assertEquals("idle", walk.transitions().get(0).targetState());
        }
    }

    /**
     * 作者写进 state 的混合与脚本字段必须从源 JSON 恢复，而不是丢掉：
     * {@code blend_transition} 写 0.1 就读到 0.1、没写就是 0，{@code on_entry}/{@code on_exit}
     * 脚本进宿主 spec，{@code blend_via_shortest_path} 与 {@code blend_transitions} 曲线同样保留，
     * 并且最终写回内核 JSON 时字段名与形状不变（内核执行端认的就是这五个字段）。
     */
    @Test
    void authoredControllerFieldsAreRecoveredFromSourceJson() throws Exception {
        byte[] bytes = controllerFixture().getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "fixture.bbmodel")) {
            CoreControllerAdapter.Adapted adapted =
                    CoreControllerAdapter.adapt(source.document(), source.controllerLibrary());
            assertTrue(adapted.recoveredFields().contains("blend_transition"),
                    "作者标量混合必须被恢复：" + adapted.recoveredFields());
            assertTrue(adapted.recoveredFields().contains("on_entry"),
                    "作者 on_entry 必须被恢复：" + adapted.recoveredFields());
            assertTrue(adapted.recoveredFields().contains("on_exit"),
                    "作者 on_exit 必须被恢复：" + adapted.recoveredFields());
            assertTrue(adapted.recoveredFields().contains("blend_via_shortest_path"),
                    "作者 blend_via_shortest_path 必须被恢复：" + adapted.recoveredFields());
            assertTrue(adapted.recoveredFields().contains("blend_transitions"),
                    "作者 blend_transitions 曲线必须被恢复：" + adapted.recoveredFields());
            assertNotNull(adapted.recoveredSummary(), "恢复必须有可见的摘要");
            assertNull(adapted.unsupportedSummary(),
                    "夹具没写 particle_effects，不应再报降级：" + adapted.declaredUnsupported());

            var controllers = com.micaftic.morpher.resource.bundle.AnimationMapper
                    .buildControllers(adapted.file().controllers, false);
            var spec = controllers.get("locomotion");
            var idle = spec.states().get("idle");
            assertEquals(0.1f, idle.blendTransitionValue(), 1e-6f,
                    "作者写 0.1 就必须读到 0.1（不再是「一律丢掉」）");
            assertEquals(1, idle.onEntry().size(), "on_entry 必须进宿主 spec");
            assertEquals(1, idle.onExit().size(), "on_exit 必须进宿主 spec");
            assertTrue(idle.raw().onEntry.get(0).contains("variable.on"),
                    "脚本文本必须是作者原文：" + idle.raw().onEntry);

            var walk = spec.states().get("walk");
            assertEquals(0.0f, walk.blendTransitionValue(), 1e-6f,
                    "没写 blend_transition 的状态仍然是 0，不能被顺手塞一个默认混合");
            assertTrue(walk.blendTransitions().isEmpty(), "没写曲线就没有曲线");
            assertTrue(walk.blendViaShortestPath(), "作者的最短路径标记必须保留");

            var curved = spec.states().get("blend_curve");
            assertEquals(2, curved.blendTransitions().size(), "作者点曲线必须保留两个控制点");
            assertEquals(1.0f, curved.blendTransitions().get(0.0f), 1e-6f);

            // 端到端：宿主 raw 必须能重新写成内核执行端的 JSON（字段名/形状不被适配层改写）。
            // 1e-6 容差：raw 用的是 float（与 legacy YSM 的 getAsFloat 同精度），0.1f 放宽成 double
            // 是 0.10000000149011612，这不是精度丢失而是同一份作者的十进制文本。
            var json = com.micaftic.morpher.client.core.HostAnimationAssets
                    .controllerToCoreJson(adapted.file().controllers.get("locomotion"), false, false);
            var states = (dev.spm.core.api.ModelDocument.JsonObject)
                    ((dev.spm.core.api.ModelDocument.JsonObject) json.get("animation_controllers"))
                            .get("locomotion");
            var idleJson = (dev.spm.core.api.ModelDocument.JsonObject)
                    ((dev.spm.core.api.ModelDocument.JsonObject) states.get("states")).get("idle");
            assertEquals(0.1, ((dev.spm.core.api.ModelDocument.JsonNumber) idleJson.get("blend_transition")).value(),
                    1e-6, "写回内核 JSON 的 blend_transition 必须还是作者写的 0.1（float 精度内）");
            assertNotNull(idleJson.get("on_entry"), "写回内核 JSON 必须带 on_entry");
            assertNotNull(idleJson.get("on_exit"), "写回内核 JSON 必须带 on_exit");
            // 形状即契约：内核 PoseControllerDefinition.decode 对 state 字段做严格白名单 + 严格类型
            // （on_entry 必须是数组、blend_transition 必须是数字、blend_transitions 必须是对象），
            // 形状不对会让整份控制器以 UNSUPPORTED/SYNTAX 失败，所以这里连类型一起钉住。
            assertInstanceOf(dev.spm.core.api.ModelDocument.JsonArray.class, idleJson.get("on_entry"),
                    "on_entry 必须写回成数组（内核按数组解码，字符串会整份失败）");
            assertInstanceOf(dev.spm.core.api.ModelDocument.JsonArray.class, idleJson.get("on_exit"),
                    "on_exit 必须写回成数组");
            assertInstanceOf(dev.spm.core.api.ModelDocument.JsonNumber.class, idleJson.get("blend_transition"),
                    "blend_transition 必须写回成数字（秒）");
            var curveJson = (dev.spm.core.api.ModelDocument.JsonObject)
                    ((dev.spm.core.api.ModelDocument.JsonObject) states.get("states")).get("blend_curve");
            assertInstanceOf(dev.spm.core.api.ModelDocument.JsonObject.class, curveJson.get("blend_transitions"),
                    "blend_transitions 必须写回成 {秒: 权重} 对象");
        }
    }

    /**
     * 内核执行端真拿不到的字段（{@code particle_effects}）必须**显式**记录为降级，
     * 而不是既搬运失败又一声不响。
     */
    @Test
    void stillUnsupportedControllerFieldsAreRecorded() throws Exception {
        String fixture = controllerFixture().replace(
                "\"blend_via_shortest_path\": true",
                "\"blend_via_shortest_path\": true,\n                          \"particle_effects\": [ \"flame\" ]");
        byte[] bytes = fixture.getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "fixture.bbmodel")) {
            CoreControllerAdapter.Adapted adapted =
                    CoreControllerAdapter.adapt(source.document(), source.controllerLibrary());
            assertTrue(adapted.declaredUnsupported().contains("particle_effects"),
                    "particle_effects 必须被显式记录为不生效：" + adapted.declaredUnsupported());
            assertNotNull(adapted.unsupportedSummary(), "必须有可见的降级摘要");
            assertTrue(adapted.unsupportedSummary().contains("still not executable"),
                    "降级摘要必须说明「仍然不支持」而不是「已恢复」：" + adapted.unsupportedSummary());
            assertFalse(adapted.declaredUnsupported().contains("on_entry"),
                    "已恢复的字段不能再出现在降级清单里：" + adapted.declaredUnsupported());
            assertFalse(adapted.declaredUnsupported().contains("blend_transition"),
                    "已恢复的字段不能再出现在降级清单里：" + adapted.declaredUnsupported());
        }
    }

    @Test
    void capabilitySummaryDrivesTimelineAndSoundAnswers() throws Exception {
        byte[] bytes = controllerFixture().getBytes(StandardCharsets.UTF_8);
        CoreModelImporter.Assembly assembly = CoreModelImporter.assemble(bytes, "fixture.bbmodel", "fixture_cap");
        AnimationCapabilityProfile capabilities = assembly.capabilities();
        assertTrue(capabilities.authoritative(), "bbmodel 导入必须是内核实测能力：" + capabilities.describe());
        assertTrue(capabilities.hasControllers(), "摘要必须报告 controllers 生效");
        assertTrue(capabilities.hasAny());

        MainModelData data = assembly.bundle().getMainModelData();
        ClipSpec idle = data.getAnimations().get(CoreAnimationAdapter.ANIMATION_FILE_KEY).getAnimations().get("idle");
        assertNotNull(idle);
        // 「有没有 timeline」只有一处真相来源：ClipSpec 问能力摘要，而不是自己翻 raw。
        assertFalse(idle.hasTimelineEvents(), "夹具没有 timeline，摘要也这么报告");
        assertEquals(capabilities.hasTimeline(), idle.hasTimelineEvents());
        assertEquals(capabilities.hasSoundCues(), idle.hasSoundCues());
        assertNotNull(idle.capabilities(), "内核导入的 clip 必须带能力记录");
        assertTrue(data.getAnimationControllers().stream()
                        .map(AnimationControllerSet::getAnimationControllers)
                        .anyMatch(map -> map.containsKey("locomotion")),
                "控制器必须出现在 bundle 的控制器槽里");
        Map<String, ControllerSpec> controllers = data.getAnimationControllers().get(0).getAnimationControllers();
        assertEquals("idle", controllers.get("locomotion").initialState());
    }

    @Test
    void classifierRoutesEveryContainerKindExplicitly() throws Exception {
        // 单文件按名字分类
        assertEquals(ModelSourceKind.BBMODEL_PROJECT, CoreModelSource.classify(
                controllerFixture().getBytes(StandardCharsets.UTF_8), "fixture.bbmodel"));
        assertEquals(CoreModelSource.HostRoute.BBMODEL_PROJECT, CoreModelSource.route(
                controllerFixture().getBytes(StandardCharsets.UTF_8), "fixture.bbmodel"));

        // zip：YSM 文件夹包 → YSM 原生
        byte[] ysmZip = zip(Map.of("ysm.json", "{}".getBytes(StandardCharsets.UTF_8)));
        assertEquals(ModelSourceKind.YSM_MANIFEST, CoreModelSource.classify(ysmZip, "pack.zip"));
        assertEquals(CoreModelSource.HostRoute.YSM_NATIVE, CoreModelSource.route(ysmZip, "pack.zip"));

        // zip：带 avatar.json → Figura 包
        byte[] figuraZip = zip(Map.of(
                "avatar.json", "{}".getBytes(StandardCharsets.UTF_8),
                "model.bbmodel", controllerFixture().getBytes(StandardCharsets.UTF_8)));
        assertEquals(ModelSourceKind.FIGURA_AVATAR, CoreModelSource.classify(figuraZip, "avatar.zip"));
        assertEquals(CoreModelSource.HostRoute.FIGURA_PACKAGE, CoreModelSource.route(figuraZip, "avatar.zip"));

        // zip：只有一个 bbmodel（无 avatar 标记）→ 分类器口径是 BBMODEL_PROJECT，
        // 但宿主输入仍是 zip；route 走 BBMODEL_PROJECT，open() 负责先展开再交内核。
        byte[] singleProjectZip = zip(Map.of("model.bbmodel", controllerFixture().getBytes(StandardCharsets.UTF_8)));
        assertEquals(ModelSourceKind.BBMODEL_PROJECT, CoreModelSource.classify(singleProjectZip, "pack.zip"));
        assertEquals(CoreModelSource.HostRoute.BBMODEL_PROJECT, CoreModelSource.route(singleProjectZip, "pack.zip"));
        try (CoreModelSource single = CoreModelSource.open(singleProjectZip, "pack.zip")) {
            assertNotNull(single.document().skeleton(), "单工程 zip 也必须被导入");
        }

        // zip：Bedrock 几何包 → 宿主既有直读
        byte[] bedrockZip = zip(Map.of("geometry.geo.json", "{}".getBytes(StandardCharsets.UTF_8)));
        assertEquals(ModelSourceKind.BEDROCK_PACK, CoreModelSource.classify(bedrockZip, "pack.zip"));
        assertEquals(CoreModelSource.HostRoute.BEDROCK_PACK, CoreModelSource.route(bedrockZip, "pack.zip"));
    }

    @Test
    void blockbenchPackIsImportedThroughTheKernelAfterHostUnwrapping() throws Exception {
        // 单层包裹目录 + 贴图：分类器剥离根目录，宿主按剥离后的名字建资源域，内核解析工程本身。
        String wrapped = "{\"meta\":{\"format_version\":\"4.5\",\"model_format\":\"free\"},\"name\":\"Wrapped\",\"elements\":[],\"outliner\":[]}";
        byte[] archive = zip(Map.of(
                "MyPack/model.bbmodel", wrapped.getBytes(StandardCharsets.UTF_8),
                "MyPack/skin.png", Base64.getDecoder().decode(
                        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")));
        assertEquals(ModelSourceKind.BBMODEL_PACK, CoreModelSource.classify(archive, "pack.zip"));
        try (CoreModelSource source = CoreModelSource.open(archive, "pack.zip")) {
            assertEquals(ModelSourceKind.BBMODEL_PACK, source.kind());
            assertNotNull(source.document().skeleton(), "包裹目录里的工程必须被导入");
        }
    }

    private static byte[] zip(Map<String, byte[]> entries) throws java.io.IOException {
        var out = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(out)) {
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new java.util.zip.ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
