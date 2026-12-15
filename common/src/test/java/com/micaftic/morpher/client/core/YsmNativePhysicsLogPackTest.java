package com.micaftic.morpher.client.core;

import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ControllerSpec;
import com.micaftic.morpher.resource.YSMBinaryDeserializer;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 真实模型包的降级日志取证（默认跳过）。
 *
 * <p>用与 {@code PlayerModelBundle} 装配期相同的输入（所有动画文件的片段 + 所有控制器）跑一次
 * {@link YsmNativePhysicsLog#reportAssembly}，打印实际打出的那行 {@code [SM-ANIM]} 日志。</p>
 *
 * <p>用法：{@code SM_PROBE_PACK=<绝对路径>.ysm} 后运行
 * {@code ./gradlew :fabric:test --tests '*YsmNativePhysicsLogPackTest*'}，
 * 输出在 {@code fabric/build/test-results/test/TEST-*YsmNativePhysicsLogPackTest.xml} 的 system-out 里。
 * 不参与 CI。</p>
 */
class YsmNativePhysicsLogPackTest {

    @Test
    void reportRealPack() throws Exception {
        String path = System.getenv("SM_PROBE_PACK");
        if (path == null) {
            return;
        }
        byte[] decrypted = com.micaftic.morpher.core.security.YsmCrypt.decryptYsmFile(Files.readAllBytes(Path.of(path)));
        RawYsmModel model;
        try (YSMBinaryDeserializer deserializer = new YSMBinaryDeserializer(decrypted)) {
            model = deserializer.deserializeKeepOpen();
        }

        // 与 PlayerModelBundle.mergeYsmMainAnimationFiles 同序：main 文件优先，其余按插入顺序补充。
        Map<String, ClipSpec> clips = new LinkedHashMap<>();
        Map<String, RawYsmModel.RawAnimation> pending = new LinkedHashMap<>();
        Map<String, String> sourceOf = new LinkedHashMap<>();
        for (Map.Entry<String, RawYsmModel.RawAnimationFile> file : model.mainEntity.animationFiles.entrySet()) {
            for (Map.Entry<String, RawYsmModel.RawAnimation> clip : file.getValue().animations.entrySet()) {
                pending.putIfAbsent(clip.getKey(), clip.getValue());
                sourceOf.putIfAbsent(clip.getKey(), file.getKey());
            }
        }
        for (Map.Entry<String, RawYsmModel.RawAnimation> clip : pending.entrySet()) {
            clips.put(clip.getKey(), new ClipSpec(clip.getKey(), clip.getValue(), List.of(),
                    sourceOf.get(clip.getKey()), true, false));
        }
        Map<String, ControllerSpec> controllers = new LinkedHashMap<>();
        for (RawYsmModel.RawAnimationControllerFile controllerFile : model.mainEntity.animationControllerFiles) {
            for (Map.Entry<String, RawYsmModel.RawAnimationController> controller : controllerFile.controllers.entrySet()) {
                controllers.putIfAbsent(controller.getKey(), new ControllerSpec(
                        controller.getKey(), controller.getValue().initialState, Map.of(), controller.getValue()));
            }
        }

        String modelName = (model.modelId == null || model.modelId.isBlank())
                ? Path.of(path).getFileName().toString()
                : model.modelId;
        System.out.println("[PROBE] model=" + modelName + " clips=" + clips.size()
                + " controllers=" + controllers.size());
        YsmNativePhysicsLog.clearDedupe();
        YsmNativePhysicsLog.reportAssembly(modelName, clips, null, controllers);
        YsmNativePhysicsLog.clearDedupe();
    }
}
