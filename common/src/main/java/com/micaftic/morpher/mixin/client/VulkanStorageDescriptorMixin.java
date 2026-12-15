package com.micaftic.morpher.mixin.client;

import com.micaftic.morpher.core.gpu.VulkanBoneStorage;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.backend.vulkan.VulkanRenderPass;
import com.mojang.renderpearl.backend.vulkan.VulkanRenderPipeline;
import org.lwjgl.vulkan.KHRPushDescriptor;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkWriteDescriptorSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

@Mixin(value = VulkanRenderPass.class, remap = false)
public abstract class VulkanStorageDescriptorMixin {
    @Unique
    private static final Map<VulkanRenderPipeline, List<String>> SPARKLE_MORPHER$UNIFORM_NAMES_CACHE =
            Collections.synchronizedMap(new IdentityHashMap<>());

    @Shadow protected VulkanRenderPipeline pipeline;

    @Redirect(method = "pushDescriptors", at = @At(value = "INVOKE", target =
            "Lorg/lwjgl/vulkan/KHRPushDescriptor;vkCmdPushDescriptorSetKHR(Lorg/lwjgl/vulkan/VkCommandBuffer;IJILorg/lwjgl/vulkan/VkWriteDescriptorSet$Buffer;)V"))
    private void sparkleMorpher$storageDescriptor(VkCommandBuffer commandBuffer, int bindPoint,
            long layout, int set, VkWriteDescriptorSet.Buffer writes) {
        VulkanRenderPipeline current = this.pipeline;
        if (current != null) {
            List<String> names = SPARKLE_MORPHER$UNIFORM_NAMES_CACHE.get(current);
            if (names == null) {
                names = sparkleMorpher$computeBoneUniformNames(current);
                SPARKLE_MORPHER$UNIFORM_NAMES_CACHE.put(current, names);
            }
            if (!names.isEmpty()) {
                VulkanBoneStorage.patchWrites(writes, names);
            }
        }
        KHRPushDescriptor.vkCmdPushDescriptorSetKHR(commandBuffer, bindPoint, layout, set, writes);
    }

    @Unique
    private static List<String> sparkleMorpher$computeBoneUniformNames(VulkanRenderPipeline pipeline) {
        boolean hasBoneStorage = false;
        var uniforms = pipeline.uniforms();
        for (int i = 0, n = uniforms.size(); i < n; i++) {
            if (VulkanBoneStorage.NAME.equals(uniforms.get(i).name())) {
                hasBoneStorage = true;
                break;
            }
        }
        if (!hasBoneStorage) {
            return List.of();
        }
        return uniforms.stream()
                .map(com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline.CreateInfo.Uniform::name)
                .toList();
    }
}
