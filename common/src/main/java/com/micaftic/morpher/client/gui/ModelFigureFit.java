package com.micaftic.morpher.client.gui;

import com.micaftic.morpher.client.model.ModelAssembly;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.BuiltModel.BakedBone;
import com.micaftic.morpher.client.render.BuiltModel.BakedCube;
import com.micaftic.morpher.client.render.BuiltModel.BakedQuad;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 卡片人像取景：按模型的真实包围盒把小人等比装进卡片可用区域，四周留
 * {@link ModelPickerLayout#CARD_FIGURE_MARGIN} 的安全边距。
 *
 * <p>为什么需要它（26.3 卡片被裁的根因）：卡片原来只用
 * {@code scale = coverH * CARD_FIGURE_SCALE}（0.43）这一个「每格多少像素」的常数，等价于假设
 * 模型最高 {@code 1 / 0.43 ≈ 2.33} 格。这个假设对 1.8 格的纯 Steve 体型成立，但内置 default 模型
 * 的<b>渲染</b>范围（bind pose 立方体，含头顶呆毛/角/发饰）到 <b>2.62 格</b>，缩放后
 * {@code 2.62 × 0.43 × figureH ≈ 1.13 × figureH}，也就是比封面高多出 13%——多出来的部分正是
 * 「头发/肩被卡片上沿裁掉、整体顶到边界」。这里改成按包围盒算缩放，{@code 2.62} 格的模型会拿到
 * {@code 0.92 × figureH / 2.62} 的缩放，整只落在卡面内且仍然填满 92% 的高度。</p>
 *
 * <p>为什么不是把模型渲染进 FBO 再按 GPU 取景自适应：26.x 的卡片走 vanilla PIP
 * （{@code GuiGraphics#entity} → {@code PictureInPictureRenderer} 的
 * {@code poseStack.scale(guiScale * state.scale)} + 正交 {@code setupOrtho(-1000, 1000, width, height)}），
 * FBO 本身就是整块卡面，相机是固定正交——唯一能改「取景」的量就是 {@code state.scale}。所以
 * 自适应就落在这里：FBO 覆盖整张卡，模型按包围盒等比缩放后落在 FBO 中央的安全区里，
 * 绘制端不再做第二段缩放，也不会为了塞进固定 FBO 而回退 CPU。</p>
 *
 * <p>包围盒的取法刻意保守，因为 YSM 模型的原始 AABB 不可直接用：内置 default 模型 4868 个立方体
 * 的裸 AABB 是 {@code y[-1.26, 5.89]} 格（7.15 格高）——那些是 {@code ysmGlow_arrow*} /
 * {@code hexadecagon*} 这类挂在手骨上的刀光/拖尾特效骨。这里的规则：</p>
 * <ul>
 *   <li>跳过 {@code ysmGlow} 前缀的特效骨（{@code ModelBone} 自己就用这个前缀判定发光骨）；</li>
 *   <li>只统计落在身体中柱（|x|、|z| ≤ {@link #BODY_COLUMN_BLOCKS} 格）内的立方体，
 *       拖尾/刀光都被排除，头发/披风/背包仍在柱内；</li>
 *   <li>纵向下界夹到脚平面 {@code y = 0}：挂在地面以下的佩刀（default 模型 {@code vb3} 在
 *       -1.26 格）不应该把整只人像缩小。</li>
 * </ul>
 *
 * <p>坐标为方块单位、{@code +Y} 向上、脚在 {@code y = 0}——与渲染端的皮肤矩阵
 * （{@code boneTransform * vec4(Position, 1.0)}，顶点即 bind-pose 模型空间）一致。</p>
 */
final class ModelFigureFit {

    /** 身体中柱半宽/半深（方块）：排除挂在手骨上的拖尾特效，保留头发、披风、背包。 */
    private static final float BODY_COLUMN_BLOCKS = 1.5f;

    /** 低于这一段的高度视作量不出来（退化模型/空模型），回退到旧的固定比例。 */
    private static final float MIN_HEIGHT_BLOCKS = 0.5f;

    /**
     * 可信的高度上限（方块）。超过它说明坐标单位不是方块（或量到了什么离谱的东西），
     * 此时宁可用旧的固定比例，也不要按一个错误的包围盒把整只人像缩成邮票。
     */
    private static final float MAX_HEIGHT_BLOCKS = 12.0f;

    /** 头顶必须高于脚平面这么多，否则说明原点不在地面（模型是倒挂/空壳），同样回退。 */
    private static final float MIN_TOP_ABOVE_ORIGIN = 0.25f;

    /** 装配体（= 模型）到包围盒的缓存；弱键，模型卸载后自动释放。 */
    private static final Map<ModelAssembly, Bounds> CACHE = Collections.synchronizedMap(new WeakHashMap<>());

    private ModelFigureFit() {
    }

    /** 包围盒（方块单位，{@code +Y} 向上，脚平面为 0）。 */
    record Bounds(float minX, float maxX, float minY, float maxY) {
        static final Bounds NONE = new Bounds(0.0f, 0.0f, 0.0f, 0.0f);

        float width() {
            return maxX - minX;
        }

        float height() {
            return maxY - minY;
        }

        float centerX() {
            return (minX + maxX) * 0.5f;
        }

        boolean usable() {
            return Float.isFinite(minX) && Float.isFinite(maxX) && Float.isFinite(minY)
                    && Float.isFinite(maxY) && height() >= MIN_HEIGHT_BLOCKS;
        }
    }

    /**
     * 取景结果：缩放（逻辑像素/方块）与模型原点（脚 + 中轴）在该框里的落点。
     *
     * <p>{@code GuiModelRenderer} 的预览数学把原点按 {@code (origin - 框中心) / scale} 折成模型空间
     * 偏移，所以 {@code originY - yModel * scale} 就是模型高度 {@code yModel} 的屏幕纵向位置，
     * {@code originX - xModel * scale} 是横向位置（180° Z 旋转后模型 +X 映射到屏幕左侧）。</p>
     */
    record View(float scale, float originX, float originY) {
    }

    /** 模型的绑定姿势包围盒；量不出来（GLTF、未烘焙、全被过滤掉）返回 {@link Bounds#NONE}。 */
    static Bounds bounds(ModelAssembly assembly) {
        if (assembly == null || assembly.isGltf()) {
            return Bounds.NONE;
        }
        Bounds cached = CACHE.get(assembly);
        if (cached != null) {
            return cached;
        }
        Bounds measured = measure(assembly);
        CACHE.put(assembly, measured);
        return measured;
    }

    private static Bounds measure(ModelAssembly assembly) {
        BuiltModel model;
        try {
            var bundle = assembly.getAnimationBundle();
            model = bundle == null ? null : bundle.getMainModel();
        } catch (RuntimeException unavailable) {
            return Bounds.NONE;
        }
        return model == null ? Bounds.NONE : measureBones(model.bakedBones);
    }

    /**
     * 扫描已烘焙几何的 bind-pose 包围盒（方块单位）。包内可见，便于用合成骨骼直接验证过滤规则。
     *
     * @param bones {@code BuiltModel#bakedBones}；顶点已在模型空间（方块）
     */
    static Bounds measureBones(List<BakedBone> bones) {
        if (bones == null || bones.isEmpty()) {
            return Bounds.NONE;
        }
        float minX = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        for (BakedBone bone : bones) {
            if (bone == null || isEffectBone(bone.name)) {
                continue;
            }
            List<BakedCube> cubes = bone.cubes;
            for (int c = 0, cn = cubes.size(); c < cn; c++) {
                List<BakedQuad> quads = cubes.get(c).quads;
                for (int q = 0, qn = quads.size(); q < qn; q++) {
                    float[] positions = quads.get(q).packedPositions;
                    for (int vertex = 0; vertex < 4; vertex++) {
                        int offset = vertex * 3;
                        float x = positions[offset];
                        float y = positions[offset + 1];
                        float z = positions[offset + 2];
                        if (Math.abs(x) > BODY_COLUMN_BLOCKS || Math.abs(z) > BODY_COLUMN_BLOCKS) {
                            continue;
                        }
                        if (x < minX) minX = x;
                        if (x > maxX) maxX = x;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }
        }
        if (!(maxY > Float.NEGATIVE_INFINITY) || !(minX < Float.POSITIVE_INFINITY)) {
            return Bounds.NONE;
        }
        if (maxY < MIN_TOP_ABOVE_ORIGIN) {
            return Bounds.NONE;
        }
        // 脚平面以下的部分（挂刀、拖到地面的披风）不该参与缩放：纵向下界夹到 0。
        minY = Math.max(0.0f, minY);
        Bounds bounds = new Bounds(minX, maxX, minY, maxY);
        if (!bounds.usable() || bounds.height() > MAX_HEIGHT_BLOCKS) {
            return Bounds.NONE;
        }
        return bounds;
    }

    /** YSM 的发光/特效骨前缀（与 {@code ModelBone.GLOWING_PREFIX} 同义），不参与体型测量。 */
    private static boolean isEffectBone(String name) {
        return name != null && name.startsWith("ysmGlow");
    }

    /**
     * 把包围盒等比装进 {@code [left, right] × [top, bottom]}，四周留
     * {@link ModelPickerLayout#CARD_FIGURE_MARGIN} 边距。
     *
     * @return 取景结果；框退化或包围盒不可用时返回 {@code null}，调用方回退到旧的固定比例
     */
    static View fit(int left, int top, int right, int bottom, Bounds bounds) {
        if (bounds == null || !bounds.usable()) {
            return null;
        }
        int boxWidth = right - left;
        int boxHeight = bottom - top;
        if (boxWidth <= 2 || boxHeight <= 2) {
            return null;
        }
        float margin = ModelPickerLayout.CARD_FIGURE_MARGIN;
        float usableHeight = boxHeight * (1.0f - 2.0f * margin);
        // 只按高度适配：卡片是竖幅人像，横向的手臂/披风边缘本来就被卡面裁掉（旧版更狠），
        // 而「被裁掉」的投诉全部集中在纵向（头顶）。按高度适配既让高个模型整只装下，
        // 又让短个模型填满卡面；横向溢出随缩放变小而同步减少（比旧版裁得更少）。
        float scale = usableHeight / bounds.height();
        if (!(scale > 0.0f) || !Float.isFinite(scale)) {
            return null;
        }
        float originX = left + boxWidth * 0.5f + bounds.centerX() * scale;
        // 包围盒下沿贴住底边距，模型原点（脚）随之落到它该在的位置。
        float originY = top + boxHeight - boxHeight * margin + bounds.minY() * scale;
        return new View(scale, originX, originY);
    }

}
