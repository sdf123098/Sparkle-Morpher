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

void main() {
    bool isFront = (facingSign < 0.0) ? !gl_FrontFacing : gl_FrontFacing;
    if (cullable != 0u && !isFront) {
        discard;
    }

    vec4 color = texture(Sampler0, texCoord0);
    // Strict cutout half of the vanilla two-pass split (u_alphaMode == 1 on the OpenGL path).
    // A translucent model runs this program first and the translucent one second; the two alpha
    // predicates are complementary so no texel is drawn twice and none is skipped.
    if (color.a < 0.99) {
        discard;
    }

    color *= vertexColor;

    int packedOverlay = int(round(ModelOffset.x));
    int overlayU = packedOverlay & 0xFFFF;
    int overlayV = (packedOverlay >> 16) & 0xFFFF;
    vec4 overlayColor = texelFetch(Sampler1, ivec2(overlayU, overlayV), 0);
    color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);

    ivec2 lightUv = ivec2(packedLight & 0xFFFF, (packedLight >> 16) & 0xFFFF);
    // Glowing bone: clamp the lightmap coordinate to the full-bright texel (240, 240), which is
    // exactly what packedLight = 0x00F000F0 samples. Doing it here means glow survives even when a
    // producer left the ambient light in meta.x.
    if (boneGlow > 0.5) {
        lightUv = ivec2(240, 240);
    }
    color *= sample_lightmap(Sampler2, lightUv);

    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
