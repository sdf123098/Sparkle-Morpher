#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:sample_lightmap.glsl>
#include <minecraft:oit.glsl>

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

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

void main() {
    // No backface culling on this program: vanilla skips the cull test for alphaMode == 2, which is
    // what makes single-sided eye and elytra-membrane quads visible from behind. Culling here made
    // those parts vanish and left only the opaque skeleton underneath.

    vec4 color = texture(Sampler0, texCoord0);
    // Blended half of the vanilla two-pass split: opaque texels belong to the cutout program.
    if (color.a >= 0.99) {
        discard;
    }
    if (color.a < 0.004) {
        discard;
    }

    color *= vertexColor;

    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, color.a);
    #else
    int packedOverlay = int(round(ModelOffset.x));
    int overlayU = packedOverlay & 0xFFFF;
    int overlayV = (packedOverlay >> 16) & 0xFFFF;
    vec4 overlayColor = texelFetch(Sampler1, ivec2(overlayU, overlayV), 0);
    color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);

    ivec2 lightUv = ivec2(packedLight & 0xFFFF, (packedLight >> 16) & 0xFFFF);
    // Glowing bone (meta.w = 1): full-bright lightmap texel, identical to packedLight 0x00F000F0.
    if (boneGlow > 0.5) {
        lightUv = ivec2(240, 240);
    }
    color *= sample_lightmap(Sampler2, lightUv);

    #ifdef OIT_ACCUMULATE
    color = sampleColorForAccumulation(color);
    vec4 fogColor = vec4(FogColor.rgb * color.a, FogColor.a);
    #else
    vec4 fogColor = FogColor;
    #endif
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, fogColor);
    #endif
}
