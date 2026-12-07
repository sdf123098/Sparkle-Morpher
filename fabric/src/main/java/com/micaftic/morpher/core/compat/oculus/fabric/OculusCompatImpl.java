package com.micaftic.morpher.core.compat.oculus.fabric;

import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Method;

/**
 * Iris / Oculus 光影状态探测（Fabric）。
 *
 * <p><b>只允许反射访问 {@code net.irisshaders.iris.api.v0.IrisApi}，本模组不得携带该类的任何副本。</b>
 * 不少模组用「类路径上有没有 IrisApi」来判断 Iris 是否安装（ModernUI 的文本着色集成就是如此）。
 * 我们以前在 {@code fabric/src/main/java/net/irisshaders/...} 放了一个自带接口桩，编译进 jar 后
 * 让这些模组误判 Iris 已安装，在 Iris 实际未启用（类不存在、实例为 null）时每帧调用
 * {@code IrisApi.getInstance().isShaderPackInUse()} 抛 NPE。改为反射后，判断权回到真正的
 * 光影模组身上。</p>
 */
public final class OculusCompatImpl {

    private static final boolean SHADER_MOD_LOADED = isModLoaded("iris") || isModLoaded("oculus");
    private static final IrisApiBridge IRIS_API = new IrisApiBridge();

    private OculusCompatImpl() {
    }

    public static boolean isLoaded() {
        return SHADER_MOD_LOADED;
    }

    public static boolean isPBRActive() {
        return isRenderingShadowPass();
    }

    public static void updatePBRState() {
    }

    public static boolean isShaderPackInUse() {
        return SHADER_MOD_LOADED && IRIS_API.isShaderPackInUse();
    }

    public static boolean isRenderingShadowPass() {
        return SHADER_MOD_LOADED && IRIS_API.isRenderingShadowPass();
    }

    private static boolean isModLoaded(String modId) {
        try {
            return FabricLoader.getInstance().isModLoaded(modId);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 反射句柄：解析一次，实例 / 方法缺失（光影模组被 .disabled、版本没有 API）时恒返回 false，
     * 绝不向调用方抛异常，也绝不亲手构造 {@code IrisApi}。
     */
    private static final class IrisApiBridge {
        private final Object instance;
        private final Method isShaderPackInUse;
        private final Method isRenderingShadowPass;

        private IrisApiBridge() {
            Object api = null;
            Method shaderPackMethod = null;
            Method shadowPassMethod = null;
            try {
                Class<?> apiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                api = apiClass.getMethod("getInstance").invoke(null);
                shaderPackMethod = apiClass.getMethod("isShaderPackInUse");
                shadowPassMethod = apiClass.getMethod("isRenderingShadowPass");
            } catch (Throwable ignored) {
            }
            this.instance = api;
            this.isShaderPackInUse = shaderPackMethod;
            this.isRenderingShadowPass = shadowPassMethod;
        }

        private boolean isShaderPackInUse() {
            return invokeBoolean(this.isShaderPackInUse);
        }

        private boolean isRenderingShadowPass() {
            return invokeBoolean(this.isRenderingShadowPass);
        }

        private boolean invokeBoolean(Method method) {
            if (this.instance == null || method == null) {
                return false;
            }
            try {
                Object result = method.invoke(this.instance);
                return result instanceof Boolean value && value;
            } catch (Throwable t) {
                return false;
            }
        }
    }
}
