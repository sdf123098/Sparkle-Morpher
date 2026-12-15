package com.micaftic.morpher.client.gui;

/**
 * 通用的「拖动即滚动」手势，供本模组所有可滚动面板复用（触屏 / 鼠标模拟触摸走同一条路径）。
 *
 * <p>本 GUI 的按钮是在按下时（{@code mouseClicked} 里遍历 {@code hits}）立刻执行的，若拖动
 * 也走那条路径，玩家想滚动列表就会顺带触发沿途按钮。所以这里的约定是：<b>按下只记录，动作延后到抬手</b>。</p>
 *
 * <ul>
 *   <li>{@link #press(int, Runnable)}：按下时登记，并把「这一下点了什么」作为延后动作挂起来。</li>
 *   <li>{@link #drag(double, double)} / {@link #steps(double, double, double)}：位移累计超过
 *       {@link #THRESHOLD} 才判定为拖动；越过阈值的那一次会把阈值内已经走过的位移一起还回去，
 *       所以滚动是 1:1 跟手的，不会先丢掉几像素。</li>
 *   <li>{@link #release()}：抬手时返回延后动作——拖动过就返回 {@code null}（这一下不算点击）。</li>
 * </ul>
 *
 * <p>方向约定：返回值为「指针移动量」，正数表示指针向下/向右。调用方自行取反交给滚动容器
 * （内容跟着手指走 = offset 减去位移）。</p>
 */
public final class DragScrollGesture {
    /** 超过这个位移就判定为拖动而不是点击。 */
    public static final double THRESHOLD = 5.0;

    private boolean pressed, dragging;
    private double travelX, travelY, residual;
    private int button = -1;
    private Runnable deferred;

    /** 一次按下；{@code deferredClick} 允许为 null（按在空白处）。返回 this 便于链式使用。 */
    public DragScrollGesture press(int button, Runnable deferredClick) {
        this.pressed = true;
        this.dragging = false;
        this.travelX = 0.0;
        this.travelY = 0.0;
        this.residual = 0.0;
        this.button = button;
        this.deferred = deferredClick;
        return this;
    }

    /** 是否有一次按下的手势正在进行。 */
    public boolean active() {
        return pressed;
    }

    /** 是否已经越过阈值（真正的拖动）。 */
    public boolean dragging() {
        return dragging;
    }

    public int button() {
        return button;
    }

    /** 1:1 像素位移：返回本次应当交给容器的像素量，未越过阈值时返回 0。 */
    public double drag(double dx, double dy) {
        return consume(dx, dy);
    }

    /** 横向容器的 1:1 像素位移（标签条、横向滚动栏），语义同 {@link #drag(double, double)}。 */
    public double dragHorizontal(double dx, double dy) {
        if (!pressed) return 0.0;
        boolean wasDragging = dragging;
        consume(dx, dy);
        if (!wasDragging) return dragging ? travelX : 0.0;
        return dx;
    }

    /**
     * 行/页位移：把像素按 {@code pxPerStep} 折算成整数步（带余量累计），未越过阈值时返回 0。
     * 只用于行索引型滚动容器（一次滚动挪一行/一页），返回正数同样表示指针向下。
     */
    public int steps(double dx, double dy, double pxPerStep) {
        double pixels = consume(dx, dy);
        if (pixels == 0.0) return 0;
        double step = Math.max(1.0, pxPerStep);
        residual += pixels;
        int count = (int) (residual / step);
        residual -= count * step;
        return count;
    }

    /** 抬手：拖动过返回 null（吞掉这次点击），否则返回按下时登记的延后动作。两种情况都会清空状态。 */
    public Runnable release() {
        Runnable click = dragging ? null : deferred;
        cancel();
        return click;
    }

    /** 丢弃当前手势（换页、关闭面板、状态大变时调用）。 */
    public void cancel() {
        pressed = false;
        dragging = false;
        travelX = 0.0;
        travelY = 0.0;
        residual = 0.0;
        button = -1;
        deferred = null;
    }

    private double consume(double dx, double dy) {
        if (pressed && dragging) {
            travelX += dx;
            travelY += dy;
            return dy;
        }
        if (!pressed) return 0.0;
        travelX += dx;
        travelY += dy;
        if (Math.max(Math.abs(travelX), Math.abs(travelY)) < THRESHOLD) return 0.0;
        dragging = true;
        // 越过阈值时补上阈值内已走的位移，保证 1:1 跟手。
        return travelY;
    }
}
