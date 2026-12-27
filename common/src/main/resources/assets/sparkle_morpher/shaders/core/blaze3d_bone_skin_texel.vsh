#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:light.glsl>
#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Normal;
layout(location = 3) in uint BoneId;
layout(location = 4) in uint Cullable;

// OpenGL and Vulkan both bind one RGBA32F uniform texel buffer per bone page.
// Each page holds page-local records: 9 texels per bone = transform(4) + normal(4) + meta(1).
uniform samplerBuffer SpmBoneStorage;

// Per-page draw constant: the shader subtracts the global page base from the vertex BoneId.
layout(push_constant) uniform SpmBonePage {
    int pageBase;
} bonePage;

layout(location = 0) out float sphericalVertexDistance;
layout(location = 1) out float cylindricalVertexDistance;
layout(location = 2) out vec4 vertexColor;
layout(location = 3) out vec2 texCoord0;
layout(location = 4) flat out int packedLight;
layout(location = 5) flat out uint cullable;
layout(location = 6) flat out float facingSign;
// Per-bone glow flag from the tail's fourth component (meta.w). 1.0 = ysmGlow / ysm.bone_glow
// bone: the fragment stage forces the lightmap to full bright for it, exactly like the Java
// paths do by writing packedLight = 0xf000f0.
layout(location = 7) flat out float boneGlow;

vec4 boneTexel(int index) {
    return texelFetch(SpmBoneStorage, index);
}

mat4 readBoneMatrix(int bone, int baseTexel) {
    int offset = bone * 9 + baseTexel;
    return mat4(
        boneTexel(offset),
        boneTexel(offset + 1),
        boneTexel(offset + 2),
        boneTexel(offset + 3)
    );
}

void main() {
    int bone = int(BoneId) - bonePage.pageBase;
    vec4 meta = boneTexel(bone * 9 + 8);
    if (meta.y > 0.5) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        sphericalVertexDistance = 0.0;
        cylindricalVertexDistance = 0.0;
        vertexColor = vec4(0.0);
        texCoord0 = vec2(0.0);
        packedLight = 0;
        cullable = 0u;
        facingSign = 1.0;
        boneGlow = 0.0;
        return;
    }

    mat4 boneTransform = readBoneMatrix(bone, 0);
    mat4 normalTransform = readBoneMatrix(bone, 4);
    vec4 eyePos = ModelViewMat * boneTransform * vec4(Position, 1.0);
    vec3 normal = normalize(mat3(ModelViewMat) * (normalTransform * vec4(Normal.xyz, 0.0)).xyz);

    gl_Position = ProjMat * eyePos;
    sphericalVertexDistance = fog_spherical_distance(eyePos.xyz);
    cylindricalVertexDistance = fog_cylindrical_distance(eyePos.xyz);
    packedLight = int(round(meta.x));
    // meta.w carries the per-bone glow flag; a glowing bone is also emissive in YSM semantics
    // (no directional light term), so it is treated as such even if meta.z were left at 0.
    boneGlow = meta.w > 0.5 ? 1.0 : 0.0;
    bool emissive = meta.z > 0.5 || boneGlow > 0.5;
    vertexColor = emissive ? ColorModulator : minecraft_mix_light(Light0_Direction, Light1_Direction, normal, ColorModulator);
    texCoord0 = UV0;
    cullable = Cullable;
    float projSign = (ProjMat[0][0] * ProjMat[1][1] < 0.0) ? -1.0 : 1.0;
    float mvSign = determinant(mat3(ModelViewMat) * mat3(boneTransform)) < 0.0 ? -1.0 : 1.0;
    facingSign = projSign * mvSign;
}
