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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 控制器 + 能力摘要 + 判型路由的行为测试。
 *
 * <p>三件事各自对应一条验收要求：bbmodel {@code animation_controllers} 装回宿主槽
 * （内核声明不生效的字段必须显式记录）、{@code AnimationCapabilities} 成为「有没有 timeline」
 * 的唯一真相来源、{@code PackageClassifier} 决定宿主分支。</p>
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

    /** 一条带控制器、带 sound/particle cue、带 timeline 的 bbmodel 工程。 */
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
                          "blend_transition": 0.2,
                          "on_entry": [ "variable.on = 1;" ]
                        },
                        "walk": {
                          "animations": [ "walk" ],
                          "transitions": [ { "idle": "!query.moving" } ]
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
     * 内核声明不执行的部分必须**显式**记录，而不是静默：{@code blend_transition} 与
     * {@code on_entry} 被适配层识别为「作者写过、本轮不生效」，并且宿主 spec 里确实没有它们。
     */
    @Test
    void declaredUnsupportedControllerFieldsAreRecordedAndNotSilentlyApplied() throws Exception {
        byte[] bytes = controllerFixture().getBytes(StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.open(bytes, "fixture.bbmodel")) {
            CoreControllerAdapter.Adapted adapted =
                    CoreControllerAdapter.adapt(source.document(), source.controllerLibrary());
            Set<String> unsupported = adapted.declaredUnsupported();
            assertTrue(unsupported.contains("blend_transition"),
                    "作者的 blend_transition 必须被显式记录为不生效：" + unsupported);
            assertTrue(unsupported.contains("on_entry"),
                    "作者的 on_entry 必须被显式记录为不生效：" + unsupported);
            assertNotNull(adapted.unsupportedSummary(), "必须有可见的降级摘要");

            var spec = com.micaftic.morpher.resource.bundle.AnimationMapper
                    .buildControllers(adapted.file().controllers, false).get("locomotion");
            var idle = spec.states().get("idle");
            assertTrue(idle.onEntry().isEmpty(), "on_entry 不能悄悄生效");
            assertTrue(idle.onExit().isEmpty(), "on_exit 不能悄悄生效");
            assertEquals(0.0f, idle.blendTransitionValue(), 1e-6f, "blend_transition 不能悄悄生效");
            assertTrue(idle.blendTransitions().isEmpty(), "blend_transitions 不能悄悄生效");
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
