#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:sample_lightmap.glsl>

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;

layout(location = 0) in float sphericalVertexDistance;
layout(location = 1) in float cylindricalVertexDistance;
layout(location = 2) in vec4 vertexColor;
layout(location = 3) in vec2 texCoord0;
layout(location = 4) flat in int packedLight;
layout(location = 5) flat in uint cullable;
layout(location = 6) flat in float facingSign;
layout(location = 7) flat in float boneGlow;

layout(location = 0) out vec4 fragColor;

// @spm-include spm_culling.glsl
// @spm-include spm_material.glsl

void main() {
    if (spm_should_discard_backface(cullable != 0u, gl_FrontFacing, facingSign)) {
        discard;
    }

    vec4 color = texture(Sampler0, texCoord0);
    // Strict cutout half of the vanilla two-pass split (0.99 threshold); soft-alpha glow texels
    // are rendered in the companion translucent pass so no texel is drawn twice.
    if (spm_should_discard_cutout(color.a, 0.0)) {
        discard;
    }

    color *= vertexColor;

    int packedOverlay = int(round(ModelOffset.x));
    int overlayU = packedOverlay & 0xFFFF;
    int overlayV = (packedOverlay >> 16) & 0xFFFF;
    vec4 overlayColor = texelFetch(Sampler1, ivec2(overlayU, overlayV), 0);
    color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);

    // Glowing bone: clamp the lightmap coordinate to the full-bright texel (240, 240).
    ivec2 lightUv = spm_glow_light_uv(ivec2(packedLight & 0xFFFF, (packedLight >> 16) & 0xFFFF), boneGlow);
    color *= sample_lightmap(Sampler2, lightUv);

    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
