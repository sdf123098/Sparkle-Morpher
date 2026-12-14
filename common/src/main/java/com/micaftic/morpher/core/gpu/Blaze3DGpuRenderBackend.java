package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.core.render.RenderBackend;
import com.micaftic.morpher.core.render.RenderBackendDecision;

/**
 * R10.1/R10.2：GPU 后端实现（26.1.2 起只有 Blaze3D 一条）。
 *
 * <p>26.1.2 原本的 raw OpenGL 直绘（{@code GpuRenderPath} + {@code bone_skin.*}）已整体移除：
 * 那条路依赖直接绑 VAO/SSBO 在 submit 上下文里发命令，而 26.x 的世界渲染发生在
 * {@code SubmitNodeCollector} 之后，raw 路径永远不可达，只是维护负担。
 * 现在 OpenGL 后端统一走 Blaze3D（骨骼数据走 uniform texel buffer），
 * 与 26.2/26.3 共用同一份 {@code blaze3d_bone_skin} 着色器语义（发光、隐藏骨、半透明两遍都一致）。</p>
 */
public final class Blaze3DGpuRenderBackend implements RenderBackend {

    public static final Blaze3DGpuRenderBackend INSTANCE = new Blaze3DGpuRenderBackend();

    private Blaze3DGpuRenderBackend() {
    }

    @Override
    public RenderBackendDecision.Backend backend() {
        return RenderBackendDecision.Backend.GPU;
    }

    @Override
    public boolean tryRender(RenderRequest request) {
        return Blaze3DRenderPath.trySubmit(
                request.model(), request.pose(), request.boneParams(), request.stateBuffer(),
                request.renderPartMask(), request.packedLight(), request.packedOverlay(),
                request.red(), request.green(), request.blue(), request.alpha(),
                request.textureLocation(), request.translucentTexture(), request.outline());
    }

    @Override
    public void release(BuiltModel model) {
        // R10.2：GPU mesh 租约 revoke——mesh ownership 与 model runtime 绑定。
        Blaze3DRenderPath.disposeOwner(model);
    }
}
