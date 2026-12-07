package com.micaftic.morpher.client.core;

import com.micaftic.morpher.YesSteveModel;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Stateless compiler/cache helper for {@link HostMolangScript} expressions parsed during
 * model import, GUI expression generation, and extra {@code functions/*.molang} loading.
 */
public final class HostMolangRegistry {

    private static final Pattern LINE_COMMENT = Pattern.compile("//.*$", Pattern.MULTILINE);
    private static final Pattern BLOCK_COMMENT = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
    /**
     * 单条语句形态：一条 {@code v.roaming.*} / {@code variable.roaming.*} 赋值（必须有值）。
     *
     * <p>对齐原版 YSM {@code CustomMolangParser.ROAMING_ASSIGNMENT_PATTERN}
     * （{@code .sources/OhMyYesSteveModel-reference/src/main/java/com/elfmcys/ysm/client/animation/molang/CustomMolangParser.java:19}），
     * 同样大小写不敏感，并要求 {@code =} 之后确实有内容。</p>
     */
    private static final Pattern ROAMING_ASSIGNMENT =
            Pattern.compile("^\\s*(?:v|variable)\\.roaming\\.[A-Za-z0-9_]+\\s*=\\s*\\S", Pattern.CASE_INSENSITIVE);

    private HostMolangRegistry() {
    }

    public static HostMolangScript parseExpression(String source) {
        return HostMolangScript.compile(source == null ? "" : source);
    }

    public static HostMolangScript parseExpression(String source, boolean stripComments) {
        if (source == null || source.isBlank()) {
            return HostMolangScript.constant(0.0);
        }
        String prepared = stripComments ? stripComments(source) : source;
        return HostMolangScript.compile(prepared);
    }

    public static List<HostMolangScript> parseList(List<String> lines, boolean mergeMultilineExpr) {
        List<HostMolangScript> out = new ArrayList<>();
        if (lines == null || lines.isEmpty()) {
            return out;
        }
        if (mergeMultilineExpr) {
            out.add(parseExpression(String.join("\n", lines), true));
        } else {
            for (String line : lines) {
                out.add(parseExpression(line, false));
            }
        }
        return out;
    }

    public static String stripComments(String source) {
        if (source == null || source.isEmpty()) {
            return "";
        }
        String noBlock = BLOCK_COMMENT.matcher(source).replaceAll(" ");
        return LINE_COMMENT.matcher(noBlock).replaceAll("").trim();
    }

    public static void logParseWarning(String owner, String source, HostMolangScript script) {
        if (!script.parsedSuccessfully()) {
            YesSteveModel.LOGGER.warn("[SM-MOLANG] Failed to compile Molang expression for {}: '{}' -> {}",
                    owner,
                    source.length() > 96 ? source.substring(0, 96) + "..." : source,
                    script.failure() != null ? script.failure() : "unknown");
        }
    }

    /**
     * 判断整段表达式是否「全部语句都是 roaming 赋值」。
     *
     * <p>语义对齐原版 YSM {@code CustomMolangParser.hasOnlyRoamingAssignment}（同文件 :75-77）：
     * 按 {@code ;} 拆分后，只有每一条非空语句都是 roaming 赋值时才返回 true。
     * 混合语句（例如 {@code v.roaming.a = 1; v.other = 2;} 或 {@code v.roaming.a = 1; /cmd}）
     * 必须返回 false，让非 roaming 部分照旧发布到 peer，避免整段被当成纯 roaming 而丢掉同步。</p>
     */
    public static boolean isRoamingVariableAssignment(String source) {
        if (source == null || source.isBlank()) {
            return false;
        }
        boolean sawAssignment = false;
        for (String statement : source.split(";")) {
            String trimmed = statement.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (!ROAMING_ASSIGNMENT.matcher(trimmed).find()) {
                return false;
            }
            sawAssignment = true;
        }
        return sawAssignment;
    }

    public static String normalizeKey(String key) {
        return key == null ? "" : key.toLowerCase(Locale.ROOT);
    }
}
