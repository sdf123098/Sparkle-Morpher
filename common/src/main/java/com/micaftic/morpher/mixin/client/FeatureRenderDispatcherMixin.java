package com.micaftic.morpher.mixin.client;

import com.micaftic.morpher.core.gpu.Blaze3DRenderPath;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 26.1.2 的 Blaze3D 模型绘制挂点。
 *
 * <p>这一代没有 26.2/26.3 的 {@code FeatureRenderer} 扩展点，feature 渲染器是写死的类；
 * 但 {@code FeatureRenderDispatcher} 的 solid / translucent 两个阶段是固定的先后顺序，
 * 且在 RETURN 处 vanilla 自己的批次已经 flush、深度缓冲已就位。在这里补一条自己的
 * {@code RenderPass} 画模型，深度测试、遮挡、半透明叠加顺序都与 vanilla 实体一致。</p>
 *
 * <p>两个阶段各自 flush 自己队列：opaque 走 solid、blended 走 translucent，
 * 避免半透明模型被画进 solid 批次（那样会在半透明地形之前写入深度）。</p>
 */
@Mixin(FeatureRenderDispatcher.class)
public class FeatureRenderDispatcherMixin {

    @Inject(method = "renderSolidFeatures", at = @At("RETURN"))
    private void sparkleMorpher$flushSolid(CallbackInfo ci) {
        Blaze3DRenderPath.flushSolid();
    }

    @Inject(method = "renderTranslucentFeatures", at = @At("RETURN"))
    private void sparkleMorpher$flushTranslucent(CallbackInfo ci) {
        Blaze3DRenderPath.flushTranslucent();
    }
}
