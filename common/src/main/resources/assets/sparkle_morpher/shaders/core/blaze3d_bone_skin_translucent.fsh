#version 330

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:sample_lightmap.glsl>

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;

in float sphericalVertexDistance;
in float cylindricalVertexDistance;
in vec4 vertexColor;
in vec2 texCoord0;
flat in int packedLight;
flat in uint cullable;
flat in float facingSign;
flat in float boneGlow;

out vec4 fragColor;

// @spm-include spm_material.glsl

void main() {
    // No backface culling on this program: vanilla skips the cull test for alphaMode == 2, which is
    // what makes single-sided eye and elytra-membrane quads visible from behind.
    vec4 color = texture(Sampler0, texCoord0);
    // Blended half of the vanilla two-pass split: opaque texels belong to the cutout program.
    if (spm_should_discard_translucent(color.a)) {
        discard;
    }

    color *= vertexColor;

    int packedOverlay = int(round(ModelOffset.x));
    int overlayU = packedOverlay & 0xFFFF;
    int overlayV = (packedOverlay >> 16) & 0xFFFF;
    vec4 overlayColor = texelFetch(Sampler1, ivec2(overlayU, overlayV), 0);
    color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);

    // Glowing bone (meta.w = 1): full-bright lightmap texel.
    ivec2 lightUv = spm_glow_light_uv(ivec2(packedLight & 0xFFFF, (packedLight >> 16) & 0xFFFF), boneGlow);
    color *= sample_lightmap(Sampler2, lightUv);

    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
