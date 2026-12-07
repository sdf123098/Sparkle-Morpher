package com.micaftic.morpher.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第三方命名空间契约：不得把「别人用来判断模组是否安装」的类打进自己的 jar。
 *
 * <p>背景：本模组曾在 {@code fabric/src/main/java/net/irisshaders/iris/api/v0/IrisApi.java}
 * 放了一个自带接口桩，编译进发行 jar。ModernUI 用「类路径上是否存在 IrisApi」判断 Iris 是否安装，
 * 于是误判 Iris 已启用，并每帧调用 {@code IrisApi.getInstance().isShaderPackInUse()}；Iris 实际被
 * .disabled 时没有实现实例，返回 null → 每帧 NPE（5 分钟 216 次），文本渲染缓存 tick 全部抛异常。</p>
 *
 * <p>修复方向固定为「反射访问 + 绝不携带该类」：一旦有人把桩加回来，这里立刻失败。</p>
 */
class ThirdPartyNamespaceNotBundledContractTest {

    @Test
    void irisApiIsNotShippedFromOurSourceTree() {
        assertFalse(RepoSourceLookup.sourceExists("net/irisshaders/iris/api/v0/IrisApi.java"),
                "shipping net.irisshaders.iris.api.v0.IrisApi makes other mods (e.g. ModernUI) detect a "
                        + "shader mod that is not installed and NPE on IrisApi.getInstance()");
    }

    @Test
    void shaderProbeUsesReflectionOnly() throws IOException {
        String impl = RepoSourceLookup.readSource("com/micaftic/morpher/core/compat/oculus/fabric/OculusCompatImpl.java");
        assertTrue(impl.contains("Class.forName(\"net.irisshaders.iris.api.v0.IrisApi\")"),
                "the Iris probe must resolve the API reflectively");
        assertFalse(impl.contains("import net.irisshaders"),
                "the Iris probe must not compile against the Iris API, otherwise the class ships again");
        assertTrue(impl.contains("this.instance == null"),
                "a missing IrisApi instance must degrade to false instead of throwing");
    }
}
