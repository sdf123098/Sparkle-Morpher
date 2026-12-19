#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:light.glsl>
#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;
layout(location = 3) in vec4 Normal;
layout(location = 4) in vec4 Joints0;
layout(location = 5) in vec4 Weights0;

uniform samplerBuffer SpmBoneStorage;

layout(location = 0) out float sphericalVertexDistance;
layout(location = 1) out float cylindricalVertexDistance;
layout(location = 2) out vec4 vertexColor;
layout(location = 3) out vec2 texCoord0;
layout(location = 4) flat out int packedLight;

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

void accumulateInfluence(int bone, float weight, vec4 pos4, vec4 norm4, inout vec3 skinnedPos, inout vec3 skinnedNorm) {
    if (weight == 0.0 || bone < 0) {
        return;
    }
    mat4 boneTransform = readBoneMatrix(bone, 0);
    mat4 normalTransform = readBoneMatrix(bone, 4);
    skinnedPos += weight * (boneTransform * pos4).xyz;
    skinnedNorm += weight * (normalTransform * norm4).xyz;
}

void main() {
    vec4 pos4 = vec4(Position, 1.0);
    vec4 norm4 = vec4(Normal.xyz, 0.0);
    int b0 = int(Joints0.x + 0.5);
    int b1 = int(Joints0.y + 0.5);
    int b2 = int(Joints0.z + 0.5);
    int b3 = int(Joints0.w + 0.5);

    vec3 skinnedPos = vec3(0.0);
    vec3 skinnedNorm = vec3(0.0);
    float weightSum = Weights0.x + Weights0.y + Weights0.z + Weights0.w;
    if (weightSum > 1e-6) {
        accumulateInfluence(b0, Weights0.x, pos4, norm4, skinnedPos, skinnedNorm);
        accumulateInfluence(b1, Weights0.y, pos4, norm4, skinnedPos, skinnedNorm);
        accumulateInfluence(b2, Weights0.z, pos4, norm4, skinnedPos, skinnedNorm);
        accumulateInfluence(b3, Weights0.w, pos4, norm4, skinnedPos, skinnedNorm);
    } else if (b0 >= 0) {
        accumulateInfluence(b0, 1.0, pos4, norm4, skinnedPos, skinnedNorm);
    } else {
        skinnedPos = Position;
        skinnedNorm = Normal.xyz;
    }

    int leadBone = max(0, b0);
    vec4 meta = boneTexel(leadBone * 9 + 8);

    vec3 localNormal = dot(skinnedNorm, skinnedNorm) > 1e-12 ? normalize(skinnedNorm) : Normal.xyz;
    vec4 eyePos = ModelViewMat * vec4(skinnedPos, 1.0);
    vec3 eyeNormal = normalize(mat3(ModelViewMat) * localNormal);

    gl_Position = ProjMat * eyePos;
    sphericalVertexDistance = fog_spherical_distance(eyePos.xyz);
    cylindricalVertexDistance = fog_cylindrical_distance(eyePos.xyz);
    packedLight = int(round(meta.x));
    vertexColor = Color * minecraft_mix_light(Light0_Direction, Light1_Direction, eyeNormal, ColorModulator);
    texCoord0 = UV0;
}
