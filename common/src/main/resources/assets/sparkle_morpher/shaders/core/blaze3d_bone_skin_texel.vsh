#version 330

#moj_import <minecraft:light.glsl>
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Normal;
in uint BoneId;
in uint Cullable;

// 26.1.2 的 GL 后端只有 RGBA8/RED8/RED8I 三种纹理格式（没有 RGBA32F），
// 因此骨骼记录按字节装进 RGBA8 uniform texel buffer：一个 texel = 4 字节 = 一个 float。
// 记录布局与 26.2/26.3 的 SSBO 版**逐字节相同**（每骨 9 个 vec4 = 144 字节 = 36 个 texel），
// 只是读取端把 4 个字节重新拼回 float。上传时无需任何转换：float 的小端字节序
// 就是 texel 的 R,G,B,A 通道顺序。
uniform samplerBuffer SpmBoneStorage;

out float sphericalVertexDistance;
out float cylindricalVertexDistance;
out vec4 vertexColor;
out vec2 texCoord0;
flat out int packedLight;
flat out uint cullable;
flat out float facingSign;
// Per-bone glow flag（尾 vec4 的 z 或 w 分量；两代写入器分别落在其中一个位置）。
flat out float boneGlow;

float boneFloat(int texel) {
    uvec4 bytes = uvec4(round(clamp(texelFetch(SpmBoneStorage, texel), 0.0, 1.0) * 255.0));
    uint word = bytes.x | (bytes.y << 8) | (bytes.z << 16) | (bytes.w << 24);
    return uintBitsToFloat(word);
}

vec4 boneVec4(int index) {
    int base = index * 4;
    return vec4(boneFloat(base), boneFloat(base + 1), boneFloat(base + 2), boneFloat(base + 3));
}

mat4 readBoneMatrix(int bone, int baseVec) {
    int offset = bone * 9 + baseVec;
    return mat4(
        boneVec4(offset),
        boneVec4(offset + 1),
        boneVec4(offset + 2),
        boneVec4(offset + 3)
    );
}

void main() {
    int bone = int(BoneId);
    vec4 meta = boneVec4(bone * 9 + 8);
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
    // 26.1.2 的写入器把 glow 写在 meta.z（+8）；26.2/26.3 写在 meta.w。两者都读，跨版本不会漏。
    boneGlow = (meta.z > 0.5 || meta.w > 0.5) ? 1.0 : 0.0;
    bool emissive = meta.z > 0.5 || boneGlow > 0.5;
    vertexColor = emissive ? ColorModulator : minecraft_mix_light(Light0_Direction, Light1_Direction, normal, ColorModulator);
    texCoord0 = UV0;
    cullable = Cullable;
    float projSign = (ProjMat[0][0] * ProjMat[1][1] < 0.0) ? -1.0 : 1.0;
    float mvSign = determinant(mat3(ModelViewMat) * mat3(boneTransform)) < 0.0 ? -1.0 : 1.0;
    facingSign = projSign * mvSign;
}
