package com.micaftic.morpher.core.render;

import com.micaftic.morpher.architecture.RepoSourceLookup;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * macOS 原生 SIMD 守卫契约。
 *
 * <p>背景：macOS 的 OpenGL 上限 4.1（没有 SSBO，GL GPU 路径本来就用不了），
 * 原生 dylib 又不在 Windows/Linux 验证矩阵内。实测 6965 骨骼的包在 macOS + OpenGL 上会间歇
 * 把整个模型画成一团白色（错误的骨骼矩阵进了顶点阶段），参考实现的 Java writer 正常。
 * 因此 {@code RenderBackendDecision} 在 macOS 上必须强制 JAVA，且不受 AGGRESSIVE 策略影响。</p>
 */
class MacNativeSimdGuardTest {

    @Test
    void macOsIsExcludedFromNativeSimd() throws IOException {
        String source = RepoSourceLookup.readSource(
                "com/micaftic/morpher/core/render/RenderBackendDecision.java");
        assertTrue(source.contains("static boolean nativeSimdAllowedOnThisPlatform()"),
                "the decision layer must expose an OS-level native-SIMD guard");
        assertTrue(source.contains("osName.contains(\"mac\")"), "macOS must be detected by os.name");
        int guard = source.indexOf("if (!nativeSimdAllowedOnThisPlatform())");
        int aggressive = source.indexOf("if (nativePolicy == NativeSimdPolicy.AGGRESSIVE)");
        assertTrue(guard > 0, "the guard must be applied inside nativeOrJava");
        assertTrue(aggressive > guard,
                "the guard must run before the AGGRESSIVE branch, otherwise macOS still selects native SIMD");
    }

    @Test
    void currentPlatformIsNotTreatedAsMac() {
        // 测试机是 Windows/Linux；这条断言保证守卫没有把正常平台一起关掉。
        boolean mac = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("mac");
        if (mac) {
            assertFalse(RenderBackendDecision.nativeSimdAllowedOnThisPlatform(),
                    "macOS must not use native SIMD");
        } else {
            assertTrue(RenderBackendDecision.nativeSimdAllowedOnThisPlatform(),
                    "non-macOS platforms must keep native SIMD available");
        }
    }
}
