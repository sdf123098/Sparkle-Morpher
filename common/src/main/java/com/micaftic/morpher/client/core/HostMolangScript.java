package com.micaftic.morpher.client.core;

import dev.spm.core.scene.program.AnimationProgramAnalyzer.Analysis;
import dev.spm.core.scene.program.AnimationProgramAnalyzer.Binding;
import dev.spm.core.scene.MolangContext;
import dev.spm.core.scene.MolangProgram;
import dev.spm.core.scene.MolangValue;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;

/**
 * Host Molang expression wrapper backed exclusively by {@code spm-core}'s {@link MolangProgram}.
 */
public final class HostMolangScript {
    public static final HostMolangScript ZERO = constant(0.0);
    public static final HostMolangScript ONE = constant(1.0);

    private final String source;
    private final @Nullable String failure;
    private final @Nullable MolangProgram program;
    private final boolean constant;
    private final double constantValue;

    private HostMolangScript(String source, @Nullable String failure, @Nullable MolangProgram program, boolean constant, double constantValue) {
        this.source = source == null ? "" : source;
        this.failure = failure;
        this.program = program;
        this.constant = constant;
        this.constantValue = constantValue;
    }

    public static HostMolangScript constant(double value) {
        return new HostMolangScript(Double.toString(value), null, null, true, value);
    }

    /**
     * 编译结果缓存：同一个表达式在模型装配、GUI 生成、timeline 求值里会被反复请求。
     *  auteurs 的丝带物理脚本单条可以有 35 万字符（莉奈娅），一次编译约 41 ms；
     * 不缓存时同样的源串被逐语句 / 逐帧重复编译，直接把 60 fps 拖到 10 fps。
     * 只缓存结果（成功与失败都缓存），键是原文，条目上限防止恶意包无限增长。
     */
    private static final java.util.concurrent.ConcurrentHashMap<String, WeakReference<HostMolangScript>> COMPILE_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final int COMPILE_CACHE_LIMIT = 8192;

    public static HostMolangScript compile(String source) {
        if (source == null || source.isBlank()) {
            return ZERO;
        }
        // The cache must not keep an unloaded assembly's summaries alive.
        var ref = COMPILE_CACHE.get(source);
        HostMolangScript cached = ref == null ? null : ref.get();
        if (cached != null) return cached;
        HostMolangScript compiled = compileUncached(source);
        if (COMPILE_CACHE.size() >= COMPILE_CACHE_LIMIT) COMPILE_CACHE.clear();
        var replacement = new WeakReference<>(compiled);
        for (;;) {
            var previous = COMPILE_CACHE.putIfAbsent(source, replacement);
            if (previous == null) return compiled;
            HostMolangScript live = previous.get();
            if (live != null) return live;
            if (COMPILE_CACHE.replace(source, previous, replacement)) return compiled;
        }
    }

    private static HostMolangScript compileUncached(String source) {
        String trimmed = source.trim();
        try {
            double literal = Double.parseDouble(trimmed);
            if (Double.isFinite(literal)) {
                return new HostMolangScript(source, null, null, true, literal);
            }
        } catch (NumberFormatException ignored) {
        }
        try {
            return new HostMolangScript(source, null, MolangProgram.compile(source), false, 0.0);
        } catch (RuntimeException error) {
            HostMolangScript failed = new HostMolangScript(
                    source,
                    error.getMessage() != null ? error.getMessage() : error.toString(),
                    null,
                    false,
                    0.0);
            // 运行层降级必须可观测：表达式编译失败此前只在求值时静默返回 0，
            // 这里把失败旁路接到 HostMolangRegistry.logParseWarning（WARN 级），
            // 让模型导入/GUI 生成阶段就能看到哪段 Molang 编译不过。
            HostMolangRegistry.logParseWarning("molang-expression", source, failed);
            return failed;
        }
    }

    public static HostMolangScript failed(String source, Throwable error) {
        String msg = error == null ? "parse error" : error.toString();
        return new HostMolangScript(source, msg, null, false, 0.0);
    }

    private volatile Analysis analysis;

    public void register(Binding binding, String key) {
        binding.register(key, source, program, failure, constant, constantValue);
    }

    public void installAnalysis(Analysis summary) {
        this.analysis = summary;
    }

    /** Runtime-generated scripts outside model assembly are analyzed lazily once. */
    public Analysis analysis() {
        Analysis current = analysis;
        if (current != null) return current;
        synchronized (this) {
            if (analysis == null) {
                Binding binding = new Binding();
                register(binding, "runtime");
                analysis = binding.summary("runtime");
            }
            return analysis;
        }
    }

    public String source() {
        return this.source;
    }

    public @Nullable String failure() {
        return this.failure;
    }

    public boolean parsedSuccessfully() {
        return this.failure == null;
    }

    public @Nullable MolangProgram coreProgram() {
        return this.program;
    }

    public boolean isConstant() {
        return this.constant;
    }

    public double constantValue() {
        return this.constantValue;
    }

    public double evaluate(@Nullable MolangContext context) {
        if (this.constant) {
            return this.constantValue;
        }
        if (this.program == null || context == null) {
            return 0.0;
        }
        try {
            double result = this.program.evaluate(context);
            return Double.isFinite(result) ? result : 0.0;
        } catch (RuntimeException ignored) {
            return 0.0;
        }
    }

    public float evaluateAsFloat(@Nullable MolangContext context) {
        return (float) evaluate(context);
    }

    public boolean evaluateAsBoolean(@Nullable MolangContext context) {
        return evaluate(context) != 0.0;
    }

    public MolangValue evaluateValue(@Nullable MolangContext context) {
        if (this.constant) {
            return MolangValue.number(this.constantValue);
        }
        if (this.program == null || context == null) {
            return MolangValue.missing();
        }
        try {
            return this.program.evaluateValue(context);
        } catch (RuntimeException ignored) {
            return MolangValue.missing();
        }
    }
}
