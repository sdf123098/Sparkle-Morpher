package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.core.config.ConfigPolicies;
import com.micaftic.morpher.core.gpu.blaze3d.Blaze3DOpenGlRenderBackend;
import com.micaftic.morpher.core.render.RenderBackend;
import com.mojang.blaze3d.vertex.PoseStack;

/**
 * R10.1 RenderBackend 实现：OpenGL GPU 路径（1.21.1 分支版）。
 *
 * <p>默认保留 Raw GL（{@link GpuRenderPath}）；当用户显式开启实验性 Blaze3D OpenGL 开关
 * （{@link ConfigPolicies#isExperimentalBlaze3DRenderer()}）时，先尝试
 * {@link Blaze3DOpenGlRenderBackend}，否则保持原 Raw GL。</p>
 */
public final class OpenGlGpuRenderBackend implements RenderBackend {

    public static final OpenGlGpuRenderBackend INSTANCE = new OpenGlGpuRenderBackend();

    private OpenGlGpuRenderBackend() {
    }

    public static String activeMode() {
        return ConfigPolicies.isExperimentalBlaze3DRenderer() ? "blaze3d-opengl" : "rawgl";
    }

    @Override
    public boolean tryRender(RenderRequest request) {
        if (ConfigPolicies.isExperimentalBlaze3DRenderer()) {
            return Blaze3DOpenGlRenderBackend.INSTANCE.tryRender(request);
        }
        BuiltModel model = request.model();
        PoseStack.Pose pose = request.pose();
        return GpuRenderPath.tryRender(
                model, pose, request.boneParams(), request.stateBuffer(), request.renderPartMask(),
                request.packedLight(), request.packedOverlay(),
                request.red(), request.green(), request.blue(), request.alpha(),
                request.textureLocation(), request.translucentTexture());
    }

    @Override
    public void release(BuiltModel model) {
        // R10.2：GPU mesh 租约 revoke——mesh ownership 与 model runtime 绑定。
        GpuRenderPath.disposeOwner(model);
        Blaze3DOpenGlRenderBackend.INSTANCE.release(model);
    }
}
