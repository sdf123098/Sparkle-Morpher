#version 430 core

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;

uniform int   u_packedOverlay;
uniform float u_fogStart;
uniform float u_fogEnd;
uniform vec4  u_fogColor;
uniform int   u_alphaMode;
in float v_cullable;
flat in float v_facingSign;

in vec2  v_uv;
in vec3  v_normal;
in vec4  v_color;
in float v_vertexDistance;
flat in int v_packedLight;
flat in float v_boneGlow;

out vec4 fragColor;

// @spm-include spm_culling.glsl
// @spm-include spm_material.glsl

vec4 linearFog(vec4 inColor, float vd, float fs, float fe, vec4 fc) {
    if (vd <= fs) return inColor;
    float t = vd < fe ? smoothstep(fs, fe, vd) : 1.0;
    return vec4(mix(inColor.rgb, fc.rgb, t * fc.a), inColor.a);
}

void main() {
    // 镜像(如物品栏预览把 -Z 翻转放进 pose，或骨骼带负缩放)时, gl_FrontFacing 与模型正面相反；
    // 配合 u_viewSign (含投影 XY 符号与 MV 行列式符号) 翻转正面判定而不是关闭剔除，
    // 保证世界与 HUD/预览的背面剔除语义（含封闭负尺寸外壳）完全一致。
    if (u_alphaMode != 2 && spm_should_discard_backface(v_cullable > 0.5, gl_FrontFacing, v_facingSign)) {
        discard;
    }

    vec4 texColor = texture(Sampler0, v_uv);
    if (u_alphaMode == 1) {
        // 发光件（光晕/描边）是柔边：贴图 alpha 远低于 0.99。给发光骨同一条豁免，只丢真正全透明的像素。
        if (spm_should_discard_cutout(texColor.a, v_boneGlow)) discard;
    } else if (u_alphaMode == 2) {
        if (spm_should_discard_translucent(texColor.a)) discard;
    } else {
        if (texColor.a < 0.1) discard;
    }

    vec4 color = texColor * v_color;

    int oU = u_packedOverlay & 0xFFFF;
    int oV = (u_packedOverlay >> 16) & 0xFFFF;
    vec4 overlayColor = texelFetch(Sampler1, ivec2(oU, oV), 0);
    color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);

    int blockUV = (v_packedLight & 0xFFFF) / 16;
    int skyUV   = ((v_packedLight >> 16) & 0xFFFF) / 16;
    ivec2 glowUv = spm_glow_light_uv(ivec2(blockUV * 16, skyUV * 16), v_boneGlow);
    // 全亮 texel：lightmap 是 16x16，与 blaze3d 的 sample_lightmap(240, 240) 指向同一格。
    blockUV = glowUv.x / 16;
    skyUV = glowUv.y / 16;
    vec4 lightColor = texelFetch(Sampler2, ivec2(blockUV, skyUV), 0);
    color.rgb *= lightColor.rgb;

    fragColor = linearFog(color, v_vertexDistance, u_fogStart, u_fogEnd, u_fogColor);
}
