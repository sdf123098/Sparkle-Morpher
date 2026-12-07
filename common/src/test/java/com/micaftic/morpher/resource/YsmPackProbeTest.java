package com.micaftic.morpher.resource;

import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 模型包取证探针（默认跳过）：打印运行时真实加载到的内容 —— 骨骼/方块、每个动画文件的 clip 数、
 * 每个控制器状态的 clip 数、on_entry/on_exit、blend 曲线点数、blend_via_shortest_path，
 * 以及解密/解析耗时。
 *
 * <p>用法：{@code SM_PROBE_PACK=<绝对路径>.ysm} 后运行
 * {@code ./gradlew :fabric:test --tests '*YsmPackProbeTest*'}，
 * 输出在 {@code fabric/build/test-results/test/TEST-*YsmPackProbeTest.xml} 的 system-out 里。
 * 用于回答「这个包里到底有什么、模组实际读到了什么」，不参与 CI。</p>
 */
class YsmPackProbeTest {

    @Test
    void probe() throws Exception {
        String path = System.getenv("SM_PROBE_PACK");
        if (path == null) {
            return;
        }
        byte[] data = Files.readAllBytes(Path.of(path));
        long t0 = System.nanoTime();
        byte[] decrypted = com.micaftic.morpher.core.security.YsmCrypt.decryptYsmFile(data);
        long t1 = System.nanoTime();
        RawYsmModel m;
        try (YSMBinaryDeserializer d = new YSMBinaryDeserializer(decrypted)) {
            m = d.deserializeKeepOpen();
        }
        long t2 = System.nanoTime();
        System.out.println("[PROBE] file=" + Path.of(path).getFileName());
        System.out.println("[PROBE] packed=" + data.length + " decrypted=" + decrypted.length
                + " decryptMs=" + (t1 - t0) / 1_000_000 + " parseMs=" + (t2 - t1) / 1_000_000);
        System.out.println("[PROBE] format=" + m.formatVersion + " modelId=" + m.modelId);
        RawYsmModel.RawGeometry g = m.mainEntity.mainModel;
        RawYsmModel.RawGeometry a = m.mainEntity.armModel;
        System.out.println("[PROBE] main bones=" + (g == null ? -1 : g.bones.size())
                + " cubes=" + (g == null ? -1 : g.bones.stream().mapToInt(b -> b.cubes.size()).sum())
                + " tex=" + (g == null ? "-" : g.textureWidth + "x" + g.textureHeight));
        System.out.println("[PROBE] arm bones=" + (a == null ? -1 : a.bones.size())
                + " cubes=" + (a == null ? -1 : a.bones.stream().mapToInt(b -> b.cubes.size()).sum()));
        var props = m.properties;
        System.out.println("[PROBE] extraAnimations=" + (props.extraAnimations == null ? -1 : props.extraAnimations.size())
                + " buttons=" + (props.extraAnimationButtons == null ? -1 : props.extraAnimationButtons.size())
                + " classifies=" + (props.extraAnimationClassifies == null ? -1 : props.extraAnimationClassifies.size())
                + " defaultTexture=" + props.defaultTexture + " preview=" + props.previewAnimation
                + " hScale=" + props.heightScale + " wScale=" + props.widthScale);
        if (props.extraAnimationButtons != null) {
            for (RawYsmModel.ExtraAnimationButton b : props.extraAnimationButtons) {
                System.out.println("[PROBE]   button id=" + b.id + " name=" + b.name + " forms=" + b.forms.size());
                for (RawYsmModel.ConfigForm f : b.forms) {
                    System.out.println("[PROBE]     form type=" + f.type + " title=" + f.title
                            + " value=" + f.defaultValue + " step=" + f.step + " min=" + f.min + " max=" + f.max
                            + " labels=" + f.labels);
                }
            }
        }
        for (Map.Entry<String, RawYsmModel.RawAnimationFile> e : m.mainEntity.animationFiles.entrySet()) {
            RawYsmModel.RawAnimationFile f = e.getValue();
            System.out.println("[PROBE] animFile " + e.getKey() + " type=" + f.animType + " clips=" + f.animations.size());
        }
        printPhysicsChannels(m);
        for (RawYsmModel.RawAnimationControllerFile cf : m.mainEntity.animationControllerFiles) {
            System.out.println("[PROBE] ctrlFile " + cf.name + " controllers=" + cf.controllers.size());
            for (Map.Entry<String, RawYsmModel.RawAnimationController> ce : cf.controllers.entrySet()) {
                RawYsmModel.RawAnimationController c = ce.getValue();
                System.out.println("[PROBE]   ctrl " + ce.getKey() + " initial=" + c.initialState + " states=" + c.states.size());
                for (RawYsmModel.RawControllerState s : c.states) {
                    System.out.println("[PROBE]     state " + s.name
                            + " anims=" + s.animations.size()
                            + " trans=" + s.transitions.size()
                            + " onEntry=" + s.onEntry.size()
                            + " onExit=" + s.onExit.size()
                            + " blendVal=" + s.blendTransitionValue
                            + " blendCurve=" + (s.blendTransitions == null ? -1 : s.blendTransitions.size())
                            + " shortest=" + s.blendViaShortestPath);
                    if (!s.onEntry.isEmpty()) {
                        System.out.println("[PROBE]       onEntry=" + s.onEntry);
                    }
                    if (!s.onExit.isEmpty()) {
                        System.out.println("[PROBE]       onExit=" + s.onExit);
                    }
                    if (s.blendTransitions != null && !s.blendTransitions.isEmpty()) {
                        System.out.println("[PROBE]       blendCurve=" + s.blendTransitions);
                    }
                }
            }
        }
    }

    /** YSM 原生物理通道口径：与 {@code tools/pack_audit.py} 的 physics_channels 同义。 */
    private static final java.util.regex.Pattern PHYSICS_VAR =
            java.util.regex.Pattern.compile("\\bv\\.(?:ribbonphy_|L\\d|LH\\d|LL\\d)");

    private static void printPhysicsChannels(RawYsmModel model) {
        java.util.List<RawYsmModel.RawAnimation> clips = new java.util.ArrayList<>();
        int boneChannels = 0;
        int timelineClips = 0;
        int rotationChannels = 0;
        int positionChannels = 0;
        int scaleChannels = 0;
        java.util.Set<String> ribbonBones = new java.util.LinkedHashSet<>();
        for (RawYsmModel.RawAnimationFile file : model.mainEntity.animationFiles.values()) {
            for (RawYsmModel.RawAnimation clip : file.animations.values()) {
                if (clip == null) {
                    continue;
                }
                clips.add(clip);
                for (RawYsmModel.RawBoneAnimation bone : clip.boneAnimations) {
                    if (bone == null) {
                        continue;
                    }
                    int rotation = countChannel(bone.rotation);
                    rotationChannels += rotation;
                    positionChannels += countChannel(bone.position);
                    scaleChannels += countChannel(bone.scale);
                    boneChannels += rotation + countChannel(bone.position) + countChannel(bone.scale);
                    if (rotation > 0) {
                        ribbonBones.add(bone.boneName);
                    }
                }
                for (RawYsmModel.RawTimelineEvent event : clip.timelineEvents) {
                    if (event == null || event.events == null) {
                        continue;
                    }
                    boolean hit = event.events.stream().anyMatch(line -> line != null && PHYSICS_VAR.matcher(line).find());
                    if (hit) {
                        timelineClips++;
                        break;
                    }
                }
            }
        }
        final int distinctRibbonBones = ribbonBones.size();
        System.out.println("[PROBE] physicsBoneChannels(pack_audit口径)=" + boneChannels
                + " timelineClips=" + timelineClips + " clips=" + clips.size()
                + " distinctRibbonBones=" + distinctRibbonBones
                + " rotationChannels=" + rotationChannels
                + " positionChannels=" + positionChannels
                + " scaleChannels=" + scaleChannels);
        long parseStart = System.nanoTime();
        System.out.println("[PROBE] ribbon=" + com.micaftic.morpher.client.animation.ribbon.RibbonPhysicsRuntime
                .probeSummary(model.modelId, clips));
        System.out.println("[PROBE] ribbonParseMs=" + (System.nanoTime() - parseStart) / 1_000_000);
        java.util.List<String> parsed = com.micaftic.morpher.client.animation.ribbon.RibbonPhysicsRuntime
                .probeChannelBones(clips);
        java.util.List<String> extra = parsed.stream().filter(b -> !ribbonBones.contains(b)).limit(8).toList();
        long parsedNotAudited = parsed.stream().filter(b -> !ribbonBones.contains(b)).count();
        long auditedNotParsed = ribbonBones.stream().filter(b -> !parsed.contains(b)).count();
        System.out.println("[PROBE] ribbonChannels=" + parsed.size()
                + " auditBones=" + ribbonBones.size()
                + " parsedNotAudited=" + parsedNotAudited
                + " auditedNotParsed=" + auditedNotParsed
                + " extraSample=" + extra);
    }

    private static int countChannel(java.util.List<RawYsmModel.RawKeyframe> frames) {
        if (frames == null) {
            return 0;
        }
        for (RawYsmModel.RawKeyframe frame : frames) {
            if (frame == null) {
                continue;
            }
            if (matches(frame.postData) || matches(frame.preData)) {
                return 1;
            }
        }
        return 0;
    }

    private static boolean matches(Object[] data) {
        if (data == null) {
            return false;
        }
        for (Object element : data) {
            if (element instanceof String text && PHYSICS_VAR.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }
}
