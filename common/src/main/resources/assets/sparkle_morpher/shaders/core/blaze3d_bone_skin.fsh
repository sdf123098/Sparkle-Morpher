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

    // Glowing bone: clamp to the full-bright lightmap texel that packedLight 0x00F000F0 samples.
    ivec2 lightUv = spm_glow_light_uv(ivec2(packedLight & 0xFFFF, (packedLight >> 16) & 0xFFFF), boneGlow);
    color *= sample_lightmap(Sampler2, lightUv);

    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
