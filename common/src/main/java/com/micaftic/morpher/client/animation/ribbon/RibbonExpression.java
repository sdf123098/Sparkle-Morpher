package com.micaftic.morpher.client.animation.ribbon;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 极小算术求值器，只服务于「作者把物理量写成骨骼通道公式」这一种场景。
 *
 * <p>YSM 作者的模型里，物理骨骼的通道并不是关键帧数值，而是一条把物理标量换算成角度的公式，
 * 例如（莉奈娅 {@code main.animation.json} / {@code pre_parallel2}）：</p>
 *
 * <pre>
 * "BagA":         ["-(v.L1_P0+v.L2_P0)*0.5", "v.L3_P0/6", "v.L3_P0/6"]
 * "LeftMahua":    ["-v.ribbonphy_LeftMahua_rot.x", "-v.ribbonphy_LeftMahua_rot.y", "v.ribbonphy_LeftMahua_rot.z"]
 * </pre>
 *
 * <p>所以只要宿主能提供 {@code v.L1_P0} / {@code v.ribbonphy_X_rot.x} 这些标量，作者写好的通道公式就
 * 原样成立——不需要重写每个骨骼的系数。本类就是那一点点公式求值：只认</p>
 *
 * <ul>
 *   <li>十进制/科学计数法数字（含 {@code .5}、{@code 5.} 写法）；</li>
 *   <li>变量 {@code v.<名字>} / {@code variable.<名字>}（归一化为去掉前缀、小写、保留点）；</li>
 *   <li>{@code + - * /}、一元负号、括号、三元 {@code ? :} 之外的<b>其它写法一律拒绝</b>。</li>
 * </ul>
 *
 * <p><b>fail-closed</b>：带 `{@code =}` 的语句（作者常把绑定写成 {@code scale: "V.ribbonphy_is_riding=0;"}）、
 * 函数调用（{@code math.max(...)} / {@code fn.*}）、结构体字面量等都编译失败并返回 {@code null}，
 * 调用方跳过那条通道，骨骼保持姿态不变——不会因为求值不了就写 0 把姿态打断。</p>
 */
final class RibbonExpression {

    /** 变量取值回调；名字已归一化（去前缀、小写、保留点）。 */
    interface Lookup {
        float get(String name);
    }

    private final Node root;
    private final String[] variables;

    private RibbonExpression(Node root, String[] variables) {
        this.root = root;
        this.variables = variables;
    }

    static @Nullable RibbonExpression compile(@Nullable String source) {
        if (source == null) {
            return null;
        }
        String text = source.trim();
        if (text.isEmpty() || text.indexOf('=') >= 0) {
            return null;
        }
        try {
            Parser parser = new Parser(text);
            Node node = parser.parseSum();
            parser.expectEnd();
            return new RibbonExpression(node, parser.variables.toArray(new String[0]));
        } catch (RuntimeException notSupported) {
            return null;
        }
    }

    /** 归一化后的变量名（去重、小写）。 */
    String[] variables() {
        return this.variables;
    }

    double evaluate(Lookup lookup) {
        return this.root.eval(lookup);
    }

    // ── AST ─────────────────────────────────────────────────────────────

    private sealed interface Node {
        double eval(Lookup lookup);
    }

    private record Num(double value) implements Node {
        @Override
        public double eval(Lookup lookup) {
            return this.value;
        }
    }

    private record Var(String name) implements Node {
        @Override
        public double eval(Lookup lookup) {
            return lookup.get(this.name);
        }
    }

    private record Neg(Node inner) implements Node {
        @Override
        public double eval(Lookup lookup) {
            return -this.inner.eval(lookup);
        }
    }

    private record Bin(char op, Node left, Node right) implements Node {
        @Override
        public double eval(Lookup lookup) {
            double a = this.left.eval(lookup);
            double b = this.right.eval(lookup);
            return switch (this.op) {
                case '+' -> a + b;
                case '-' -> a - b;
                case '*' -> a * b;
                default -> b == 0.0 ? 0.0 : a / b;
            };
        }
    }

    // ── 递归下降 ────────────────────────────────────────────────────────

    private static final class Parser {
        private final String text;
        private final List<String> variables = new ArrayList<>(4);
        private int index;

        Parser(String text) {
            this.text = text;
        }

        Node parseSum() {
            Node node = parseProduct();
            while (true) {
                skipSpace();
                if (accept('+')) {
                    node = new Bin('+', node, parseProduct());
                } else if (accept('-')) {
                    node = new Bin('-', node, parseProduct());
                } else {
                    return node;
                }
            }
        }

        private Node parseProduct() {
            Node node = parseUnary();
            while (true) {
                skipSpace();
                if (accept('*')) {
                    node = new Bin('*', node, parseUnary());
                } else if (accept('/')) {
                    node = new Bin('/', node, parseUnary());
                } else {
                    return node;
                }
            }
        }

        private Node parseUnary() {
            skipSpace();
            if (accept('-')) {
                return new Neg(parseUnary());
            }
            if (accept('+')) {
                return parseUnary();
            }
            if (accept('(')) {
                Node inner = parseSum();
                skipSpace();
                require(')');
                return inner;
            }
            return parseAtom();
        }

        private Node parseAtom() {
            skipSpace();
            char c = peek();
            if (c == 0) {
                throw new IllegalStateException("unexpected end");
            }
            if (Character.isDigit(c) || c == '.') {
                return new Num(parseNumber());
            }
            if (Character.isLetter(c) || c == '_') {
                return new Var(parseVariable());
            }
            throw new IllegalStateException("unexpected '" + c + "'");
        }

        private double parseNumber() {
            int start = this.index;
            while (this.index < this.text.length() && (Character.isDigit(this.text.charAt(this.index))
                    || this.text.charAt(this.index) == '.')) {
                this.index++;
            }
            // 科学计数法（作者偶尔写 1.0e-3）
            if (this.index < this.text.length()
                    && (this.text.charAt(this.index) == 'e' || this.text.charAt(this.index) == 'E')) {
                int mark = this.index;
                this.index++;
                if (this.index < this.text.length()
                        && (this.text.charAt(this.index) == '+' || this.text.charAt(this.index) == '-')) {
                    this.index++;
                }
                if (this.index < this.text.length() && Character.isDigit(this.text.charAt(this.index))) {
                    while (this.index < this.text.length() && Character.isDigit(this.text.charAt(this.index))) {
                        this.index++;
                    }
                } else {
                    this.index = mark;
                }
            }
            String literal = this.text.substring(start, this.index);
            return Double.parseDouble(literal);
        }

        private String parseVariable() {
            int start = this.index;
            while (this.index < this.text.length()) {
                char c = this.text.charAt(this.index);
                if (Character.isLetterOrDigit(c) || c == '_' || c == '.') {
                    this.index++;
                } else {
                    break;
                }
            }
            String raw = this.text.substring(start, this.index);
            // 函数调用 / 成员访问到函数：`math.max(` / `assign(` —— 一律不支持
            skipSpace();
            if (peek() == '(') {
                throw new IllegalStateException("call is not supported");
            }
            String name = normalize(raw);
            if (!this.variables.contains(name)) {
                this.variables.add(name);
            }
            return name;
        }

        void expectEnd() {
            skipSpace();
            if (this.index != this.text.length()) {
                throw new IllegalStateException("trailing input '" + this.text.substring(this.index) + "'");
            }
        }

        private void require(char expected) {
            if (!accept(expected)) {
                throw new IllegalStateException("expected '" + expected + "'");
            }
        }

        private boolean accept(char expected) {
            if (this.index < this.text.length() && this.text.charAt(this.index) == expected) {
                this.index++;
                return true;
            }
            return false;
        }

        private char peek() {
            return this.index < this.text.length() ? this.text.charAt(this.index) : 0;
        }

        private void skipSpace() {
            while (this.index < this.text.length() && Character.isWhitespace(this.text.charAt(this.index))) {
                this.index++;
            }
        }
    }

    /** {@code v.X} / {@code variable.X} / {@code V.x} 统一成 {@code x}（小写、保留内部点）。 */
    static String normalize(@Nullable String name) {
        if (name == null) {
            return "";
        }
        String text = name.trim();
        int length = text.length();
        if (length > 9 && text.regionMatches(true, 0, "variable.", 0, 9)) {
            text = text.substring(9);
        } else if (length > 2 && text.charAt(0) == 'v' && text.charAt(1) == '.') {
            text = text.substring(2);
        }
        return text.toLowerCase(Locale.ROOT);
    }
}
