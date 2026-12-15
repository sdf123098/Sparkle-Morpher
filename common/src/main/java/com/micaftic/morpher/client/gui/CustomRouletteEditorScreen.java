package com.micaftic.morpher.client.gui;

import com.micaftic.morpher.client.animation.custom.CustomRouletteEntry;
import com.micaftic.morpher.client.animation.custom.CustomRouletteGroup;
import com.micaftic.morpher.client.animation.custom.CustomRouletteLayout;
import com.micaftic.morpher.client.animation.custom.CustomRouletteStore;
import com.micaftic.morpher.client.model.ModelAssembly;
import com.micaftic.morpher.config.GeneralConfig;
import com.micaftic.morpher.core.gui.RoulettePanelStyle;
import com.micaftic.morpher.resource.models.ModelProperties;
import com.micaftic.morpher.util.data.OrderedStringMap;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class CustomRouletteEditorScreen extends Screen {

    private static final int ENTRY_H = 31;
    private static final int PANEL_GAP = 18;
    private static final int TOOL_GAP = 8;

    private final String modelId;
    private Screen returnScreen;
    private net.minecraft.client.gui.components.EditBox search;
    private final ModelAssembly modelAssembly;
    private final List<CustomRouletteEntry> availableAnimations;
    private final List<CustomRouletteEntry> pendingRootEntries;
    private final List<MutableGroup> pendingGroups;
    private final List<Hit> hits = new ArrayList<>();

    private int selectedGroupIndex = -1;
    private int leftScroll;
    private int rightScroll;
    private int hoveredLeftIndex = -1;
    private int hoveredRightIndex = -1;
    private int hoveredRightKind;
    private int hoveredRightExtra = -1;

    /**
     * 触屏拖动滚动。两栏各自认自己的矩形，拖动期间不触发行点击：
     * 这两栏的点击走的是渲染期缓存的 {@code hoveredXxxIndex}，所以按下时先把「这一下点了什么」
     * （按当时的 hover 快照算出来的一小段动作）挂起，越过阈值算拖动、抬手才结算。
     */
    private final DragScrollGesture scrollDrag = new DragScrollGesture();
    private DragTarget dragTarget = DragTarget.NONE;
    private enum DragTarget { NONE, LEFT_LIST, RIGHT_LIST }

    private int panelLeft;
    private int panelTop;
    private int panelRight;
    private int panelBottom;
    private int leftX;
    private int rightX;
    private int listTop;
    private int listBottom;
    private int listW;

    private static class MutableGroup {
        String name;
        final List<CustomRouletteEntry> animations = new ArrayList<>();

        MutableGroup(String name) {
            this.name = name;
        }
    }

    private record Hit(int x, int y, int w, int h, Component tooltip, Runnable action) {
    }

    public CustomRouletteEditorScreen(String modelId, ModelAssembly modelAssembly) {
        super(Component.translatable("gui.sparkle_morpher.roulette.editor.title"));
        this.modelId = modelId;
        this.modelAssembly = modelAssembly;
        this.availableAnimations = buildAvailableAnimations();

        CustomRouletteLayout existing = CustomRouletteStore.load(modelId);
        if (existing != null) {
            this.pendingRootEntries = new ArrayList<>(existing.rootEntries());
            this.pendingGroups = new ArrayList<>();
            for (CustomRouletteGroup group : existing.groups()) {
                MutableGroup mutable = new MutableGroup(group.name());
                mutable.animations.addAll(group.animations());
                this.pendingGroups.add(mutable);
            }
        } else {
            this.pendingRootEntries = new ArrayList<>();
            this.pendingGroups = new ArrayList<>();
        }
    }

    public CustomRouletteEditorScreen(String modelId,ModelAssembly modelAssembly,Screen parent){this(modelId,modelAssembly);this.returnScreen=parent;}
    @Override public void onClose(){com.micaftic.morpher.util.InputUtil.setScreen(returnScreen);}
    private List<CustomRouletteEntry> buildAvailableAnimations() {
        List<CustomRouletteEntry> list = new ArrayList<>();
        ModelProperties props = modelAssembly.getModelData().getModelProperties();

        OrderedStringMap<String, String> rootAnims = props.getExtraAnimation();
        for (int i = 0; i < rootAnims.size(); i++) {
            String key = rootAnims.getKeyAt(i);
            if (!key.startsWith("#")) {
                list.add(new CustomRouletteEntry(key, "", i, rootAnims.getValueAt(i)));
            }
        }

        Map<String, OrderedStringMap<String, String>> classify = props.getExtraAnimationClassify();
        for (Map.Entry<String, OrderedStringMap<String, String>> entry : classify.entrySet()) {
            String category = entry.getKey();
            OrderedStringMap<String, String> subAnims = entry.getValue();
            for (int i = 0; i < subAnims.size(); i++) {
                String key = subAnims.getKeyAt(i);
                if (!key.startsWith("#")) {
                    list.add(new CustomRouletteEntry(key, category, i, subAnims.getValueAt(i)));
                }
            }
        }

        return list;
    }

    @Override
    protected void init(){String query=search==null?"":search.getValue();clearWidgets();layout();search=new net.minecraft.client.gui.components.EditBox(font,leftX+6,listTop-27,listW-12,12,Component.literal(Component.translatable("gui.sparkle_morpher.roulette.editor.search").getString()));search.setBordered(false);search.setValue(query);search.setHint(Component.literal(RoulettePanelStyle.trim(font,Component.translatable("gui.sparkle_morpher.roulette.editor.search_hint").getString(),Math.max(1,listW-12))));search.setResponder(v->leftScroll=0);addRenderableWidget(search);}

    private void layout(){var c=com.micaftic.morpher.core.gui.IndependentPanelChrome.of(width,height);panelLeft=c.left();panelTop=c.top();panelRight=c.right();panelBottom=c.bottom();leftX=c.contentLeft();int gap=width<560?8:PANEL_GAP;listW=Math.max(1,(c.contentRight()-leftX-gap)/2);rightX=leftX+listW+gap;listTop=panelTop+(height<220?96:height<300?108:141);listBottom=Math.max(listTop+26,panelBottom-12);}

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) { int mx = g.mouseX(); int my = g.mouseY(); float pt = g.partialTicks();
        hits.clear();layout();RoulettePanelStyle.glassPanel(g,panelLeft,panelTop,panelRight-panelLeft,panelBottom-panelTop);com.micaftic.morpher.core.gui.IndependentPanelChrome.text(g,font,Component.literal(RoulettePanelStyle.trim(font,title.getString()+" · "+modelAssembly.getDisplayName(modelId),(int)((panelRight-leftX-10)/1.1f))),leftX,panelTop+15,1.1f,RoulettePanelStyle.TEXT);renderToolbar(g,mx,my);
        if(height>=300){g.text(font,Component.translatable("gui.sparkle_morpher.roulette.editor.available"),leftX,listTop-61,RoulettePanelStyle.TEXT,false);g.text(font,Component.translatable("gui.sparkle_morpher.roulette.editor.custom_layout"),rightX,listTop-61,RoulettePanelStyle.TEXT,false);}
        RoulettePanelStyle.roundedSurface(g,leftX,listTop-33,listW,22,3,0x0CFFFFFF,0x22FFFFFF);RoulettePanelStyle.roundedSurface(g,rightX,listTop-33,listW,22,3,0x0CFFFFFF,0x22FFFFFF);
        String group=selectedGroupIndex<0?Component.translatable("gui.sparkle_morpher.roulette.editor.root_label").getString():pendingGroups.get(selectedGroupIndex).name;g.text(font,Component.literal(RoulettePanelStyle.trim(font,Component.translatable("gui.sparkle_morpher.roulette.editor.group_prefix",group).getString()+" ▾",listW-12)),rightX+6,listTop-26,RoulettePanelStyle.TEXT,false);hits.add(new Hit(rightX,listTop-33,listW,22,Component.literal(Component.translatable("gui.sparkle_morpher.roulette.editor.switch_group").getString()),()->{selectedGroupIndex++;if(selectedGroupIndex>=pendingGroups.size())selectedGroupIndex=-1;}));
        renderListShell(g,leftX,listTop,listW,listBottom-listTop,Component.literal(Component.translatable("gui.sparkle_morpher.roulette.editor.animations").getString()));renderListShell(g,rightX,listTop,listW,listBottom-listTop,Component.literal(Component.translatable("gui.sparkle_morpher.roulette.editor.groups_and_animations").getString()));renderLeftList(g,mx,my,leftX,listTop+24,listW,listBottom-listTop-24);renderRightList(g,mx,my,rightX,listTop+24,listW,listBottom-listTop-24);
        super.extractRenderState(g);renderTooltip(g,mx,my);
    }

    private void renderListShell(GuiGraphicsExtractor g,int x,int y,int w,int h,Component title){RoulettePanelStyle.fill(g,x,y,w,24,0x0CFFFFFF);g.text(font,title,x+10,y+8,RoulettePanelStyle.MUTED,false);}

    private void renderLeftList(GuiGraphicsExtractor g,int mx,int my,int x,int y,int w,int h){
        hoveredLeftIndex=-1;Set<String> added=addedKeys();leftScroll=Math.clamp(leftScroll,0,maxLeftScroll(h));String query=search==null?"":search.getValue().strip().toLowerCase(java.util.Locale.ROOT);int logical=0;g.enableScissor(x,y,x+w,y+h);
        for(int i=0;i<availableAnimations.size();i++){var entry=availableAnimations.get(i);String label=listLabel(entry);if(!query.isBlank()&&!label.toLowerCase(java.util.Locale.ROOT).contains(query))continue;int yy=y+logical++*ENTRY_H-leftScroll;if(yy<y-ENTRY_H||yy>=y+h)continue;boolean hover=RoulettePanelStyle.inside(mx,my,x,yy,w,ENTRY_H),already=added.contains(keyOf(entry));if(hover)hoveredLeftIndex=i;if(hover||already)RoulettePanelStyle.roundedFill(g,x+2,yy,w-4,ENTRY_H-2,4,hover?0x18FFFFFF:0x08FFFFFF);RoulettePanelStyle.fill(g,x,yy+ENTRY_H-1,w,1,0x14FFFFFF);g.text(font,Component.literal(RoulettePanelStyle.trim(font,label,w-20)),x+10,yy+11,already?RoulettePanelStyle.MUTED:RoulettePanelStyle.TEXT,false);}
        g.disableScissor();renderScrollbar(g,x+w-3,y,h,leftScroll,maxLeftScroll(h),logical*ENTRY_H);
    }

    private void renderRightList(GuiGraphicsExtractor g, int mouseX, int mouseY, int x, int y, int w, int h) {
        hoveredRightIndex = -1;
        hoveredRightKind = 0;
        hoveredRightExtra = -1;
        rightScroll = Math.clamp(rightScroll, 0, maxRightScroll(h));

        g.enableScissor(x, y, x + w, y + h);
        int logical = 0;
        logical = renderRootSection(g, mouseX, mouseY, x, y, w, h, logical);
        for (int groupIndex = 0; groupIndex < pendingGroups.size(); groupIndex++) {
            logical = renderGroupSection(g, mouseX, mouseY, x, y, w, h, logical, groupIndex);
        }
        g.disableScissor();
        renderScrollbar(g, x + w - 3, y, h, rightScroll, maxRightScroll(h), rightContentHeight());
    }

    private int renderRootSection(GuiGraphicsExtractor g, int mouseX, int mouseY, int x, int y, int w, int h, int logical) {
        int rowY = y + logical * ENTRY_H - rightScroll;
        boolean hover = RoulettePanelStyle.inside(mouseX, mouseY, x, rowY, w, ENTRY_H);
        if (rowY >= y - ENTRY_H && rowY < y + h) {
            if (hover) {
                hoveredRightKind = 4;
                hoveredRightIndex = -1;
            }
            int bg = selectedGroupIndex < 0 ? RoulettePanelStyle.PANEL_ACTIVE : hover ? RoulettePanelStyle.PANEL_HOVER : 0x55303030;
            RoulettePanelStyle.roundedFill(g, x + 3, rowY + 1, w - 6, ENTRY_H - 2, 4, bg);
            g.text(this.font, Component.literal(Component.translatable("gui.sparkle_morpher.roulette.editor.root_label").getString()), x + 7, rowY + 11,
                    selectedGroupIndex < 0 ? 0xFFFFFFFF : RoulettePanelStyle.MUTED, false);
        }
        logical++;

        for (int i = 0; i < pendingRootEntries.size(); i++) {
            rowY = y + logical * ENTRY_H - rightScroll;
            if (rowY >= y - ENTRY_H && rowY < y + h) {
                hover = RoulettePanelStyle.inside(mouseX, mouseY, x, rowY, w, ENTRY_H);
                if (hover) {
                    hoveredRightKind = 1;
                    hoveredRightIndex = i;
                }
                RoulettePanelStyle.roundedFill(g, x + 9, rowY + 1, w - 12, ENTRY_H - 2, 4,
                        hover ? RoulettePanelStyle.RED_SOFT : 0x44303030);
                g.text(this.font, Component.literal(RoulettePanelStyle.trim(this.font, listLabel(pendingRootEntries.get(i)), w - 24)),
                        x + 14, rowY + 11, hover ? 0xFFFFD8D8 : RoulettePanelStyle.TEXT, false);
            }
            logical++;
        }
        return logical;
    }

    private int renderGroupSection(GuiGraphicsExtractor g, int mouseX, int mouseY, int x, int y, int w, int h, int logical, int groupIndex) {
        MutableGroup group = pendingGroups.get(groupIndex);
        int rowY = y + logical * ENTRY_H - rightScroll;
        boolean hover = RoulettePanelStyle.inside(mouseX, mouseY, x, rowY, w, ENTRY_H);
        if (rowY >= y - ENTRY_H && rowY < y + h) {
            if (hover) {
                hoveredRightKind = 2;
                hoveredRightIndex = groupIndex;
            }
            int bg = groupIndex == selectedGroupIndex ? RoulettePanelStyle.PANEL_ACTIVE : hover ? RoulettePanelStyle.PANEL_HOVER : 0x55303030;
            RoulettePanelStyle.roundedFill(g, x + 3, rowY + 1, w - 6, ENTRY_H - 2, 4, bg);
            String label = "[#" + group.name + "]";
            g.text(this.font, Component.literal(RoulettePanelStyle.trim(this.font, label, w - 14)),
                    x + 7, rowY + 11, groupIndex == selectedGroupIndex ? 0xFFFFFFFF : RoulettePanelStyle.MUTED, false);
        }
        logical++;

        for (int i = 0; i < group.animations.size(); i++) {
            rowY = y + logical * ENTRY_H - rightScroll;
            if (rowY >= y - ENTRY_H && rowY < y + h) {
                hover = RoulettePanelStyle.inside(mouseX, mouseY, x, rowY, w, ENTRY_H);
                if (hover) {
                    hoveredRightKind = 3;
                    hoveredRightIndex = i;
                    hoveredRightExtra = groupIndex;
                }
                RoulettePanelStyle.roundedFill(g, x + 9, rowY + 1, w - 12, ENTRY_H - 2, 4,
                        hover ? RoulettePanelStyle.RED_SOFT : 0x44303030);
                g.text(this.font, Component.literal(RoulettePanelStyle.trim(this.font, listLabel(group.animations.get(i)), w - 24)),
                        x + 14, rowY + 11, hover ? 0xFFFFD8D8 : RoulettePanelStyle.TEXT, false);
            }
            logical++;
        }
        return logical;
    }

    private void renderToolbar(GuiGraphicsExtractor g,int mx,int my){int x=leftX,y=panelTop+(height<220?32:42);RoulettePanelStyle.Glyph[] icons={RoulettePanelStyle.Glyph.UP,RoulettePanelStyle.Glyph.PLUS,RoulettePanelStyle.Glyph.DELETE,RoulettePanelStyle.Glyph.RELOAD,RoulettePanelStyle.Glyph.SAVE,RoulettePanelStyle.Glyph.SETTINGS};String[] labels={"gui.sparkle_morpher.roulette.editor.back","gui.sparkle_morpher.roulette.editor.new_group","gui.sparkle_morpher.roulette.editor.delete_group","gui.sparkle_morpher.roulette.editor.revert","gui.sparkle_morpher.roulette.editor.save","gui.sparkle_morpher.roulette.editor.settings"};Runnable[] actions={this::onClose,this::createNewGroup,this::deleteSelectedGroup,this::revertLayout,this::saveLayout,this::openSettings};for(int i=0;i<6;i++){int xx=x+i*26+(i>=4?8:0);com.micaftic.morpher.core.gui.IndependentPanelChrome.icon(g,mx,my,xx,y,icons[i]);if(i!=2||selectedGroupIndex>=0)hits.add(new Hit(xx,y,22,22,Component.translatable(labels[i]),actions[i]));}}

    private void renderIconButton(GuiGraphicsExtractor g, int mouseX, int mouseY, int x, int y,
                                  RoulettePanelStyle.Glyph glyph, Component tooltip, Runnable action, boolean active) {
        RoulettePanelStyle.iconButton(g, mouseX, mouseY, x, y, glyph, active);
        if (active) {
            hits.add(new Hit(x, y, RoulettePanelStyle.ICON, RoulettePanelStyle.ICON, tooltip, action));
        }
    }

    private void renderTooltip(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        for (Hit hit : hits) {
            if (!RoulettePanelStyle.inside(mouseX, mouseY, hit.x, hit.y, hit.w, hit.h)) {
                continue;
            }
            if (hit.tooltip.getString().isBlank()) {
                return;
            }
            RoulettePanelStyle.tooltip(g, this.font, java.util.List.of(hit.tooltip), mouseX, mouseY, this.width, this.height);
            return;
        }
    }

    private void renderScrollbar(GuiGraphicsExtractor g, int x, int y, int h, int scroll, int maxScroll, int contentH) {
        if (maxScroll <= 0) {
            return;
        }
        int thumbH = Math.max(16, h * h / Math.max(1, contentH));
        int thumbY = y + (h - thumbH) * scroll / Math.max(1, maxScroll);
        RoulettePanelStyle.fill(g, x, thumbY, 1, thumbH, 0xB8FFFFFF);
    }

    private Set<String> addedKeys() {
        Set<String> added = new HashSet<>();
        for (CustomRouletteEntry entry : pendingRootEntries) {
            added.add(keyOf(entry));
        }
        for (MutableGroup group : pendingGroups) {
            for (CustomRouletteEntry entry : group.animations) {
                added.add(keyOf(entry));
            }
        }
        return added;
    }

    private String keyOf(CustomRouletteEntry entry) {
        return entry.key() + "@" + entry.category();
    }

    private String listLabel(CustomRouletteEntry entry) {
        String label = localizedLabel(entry);
        if (StringUtils.isNotBlank(entry.category())) {
            return "[" + entry.category() + "] " + label;
        }
        return label;
    }

    private String localizedLabel(CustomRouletteEntry entry) {
        String path = StringUtils.isBlank(entry.category())
                ? "properties.extra_animation.%s".formatted(entry.key())
                : "properties.extra_animation_classify.%s.%s".formatted(entry.category(), entry.key());
        return ModelMetadataPresenter.getLocalizedModelString(modelAssembly, path, entry.displayLabel());
    }

    private int maxLeftScroll(int h){String q=search==null?"":search.getValue().strip().toLowerCase(java.util.Locale.ROOT);long count=availableAnimations.stream().filter(e->q.isBlank()||listLabel(e).toLowerCase(java.util.Locale.ROOT).contains(q)).count();return Math.max(0,(int)count*ENTRY_H-h);}

    private int rightContentHeight() {
        int rows = 1 + pendingRootEntries.size();
        for (MutableGroup group : pendingGroups) {
            rows += 1 + group.animations.size();
        }
        return rows * ENTRY_H;
    }

    private int maxRightScroll(int h) {
        return Math.max(0, rightContentHeight() - h);
    }

    private void openSettings(){if(returnScreen instanceof com.micaftic.morpher.core.gui.UnifiedRouletteScreen wheel){com.micaftic.morpher.util.InputUtil.setScreen(wheel.settingsScreen());return;}var player=net.minecraft.client.Minecraft.getInstance().player;if(player!=null)com.micaftic.morpher.capability.PlayerCapability.get(player).ifPresent(cap->com.micaftic.morpher.util.InputUtil.setScreen(new com.micaftic.morpher.core.gui.RouletteSettingsScreen(this,modelId,modelAssembly,cap)));}
    private void saveLayout() {
        List<CustomRouletteGroup> groups = new ArrayList<>();
        for (MutableGroup group : pendingGroups) {
            groups.add(new CustomRouletteGroup(group.name, new ArrayList<>(group.animations)));
        }
        CustomRouletteLayout layout = new CustomRouletteLayout(modelId, new ArrayList<>(pendingRootEntries), groups);
        CustomRouletteStore.save(layout);
        try {
            GeneralConfig.ROULETTE_CONTENT_MODE.set(GeneralConfig.RouletteContentMode.CUSTOM);
            GeneralConfig.ROULETTE_CONTENT_MODE.save();
        } catch (Exception ignored) {
        }
        onClose();
    }

    private void revertLayout(){pendingRootEntries.clear();pendingGroups.clear();var saved=CustomRouletteStore.load(modelId);if(saved!=null){pendingRootEntries.addAll(saved.rootEntries());for(var group:saved.groups()){var mutable=new MutableGroup(group.name());mutable.animations.addAll(group.animations());pendingGroups.add(mutable);}}selectedGroupIndex=-1;leftScroll=rightScroll=0;}

    private void createNewGroup() {
        String groupName = "Group" + (pendingGroups.size() + 1);
        pendingGroups.add(new MutableGroup(groupName));
        selectedGroupIndex = pendingGroups.size() - 1;
    }

    private void deleteSelectedGroup() {
        if (selectedGroupIndex >= 0 && selectedGroupIndex < pendingGroups.size()) {
            pendingGroups.remove(selectedGroupIndex);
            selectedGroupIndex = pendingGroups.isEmpty() ? -1 : Math.min(selectedGroupIndex, pendingGroups.size() - 1);
        }
    }

    private void addSelectedAnimation() {
        if (hoveredLeftIndex < 0 || hoveredLeftIndex >= availableAnimations.size()) {
            return;
        }
        addAnimation(availableAnimations.get(hoveredLeftIndex));
    }

    /** 把左侧某个动画加进当前分组（根分组或选中分组）；已加过的忽略。 */
    private void addAnimation(CustomRouletteEntry entry) {
        if (addedKeys().contains(keyOf(entry))) {
            return;
        }
        if (selectedGroupIndex < 0) {
            pendingRootEntries.add(entry);
        } else if (selectedGroupIndex < pendingGroups.size()) {
            pendingGroups.get(selectedGroupIndex).animations.add(entry);
        }
    }

    // ---- 触屏拖动滚动 ------------------------------------------------------
    // 行点击依赖渲染期缓存的 hover 判定（而不是 hits），所以按下时把「这一下会做什么」按当时的
    // hover 快照固化成一段动作挂起来：拖动过就只滚那一栏、抬手丢掉这段动作；没拖动过才执行它。

    private int bodyTop(){return listTop+24;}
    private int bodyHeight(){return listBottom-listTop-24;}

    /** 按在某一栏的可滚动正文上时接管本次按下。 */
    private boolean beginScrollDrag(double mx,double my){
        int y=bodyTop(),h=bodyHeight();
        if(h<=0)return false;
        if(RoulettePanelStyle.inside(mx,my,leftX,y,listW,h)&&maxLeftScroll(h)>0)dragTarget=DragTarget.LEFT_LIST;
        else if(RoulettePanelStyle.inside(mx,my,rightX,y,listW,h)&&maxRightScroll(h)>0)dragTarget=DragTarget.RIGHT_LIST;
        else return false;
        scrollDrag.press(0,bodyClickAction());
        return true;
    }

    /** 按下那一刻 hover 指向的那一下点击（与 mouseClicked 的判定顺序一致），没有就返回 null。 */
    private Runnable bodyClickAction(){
        int left=hoveredLeftIndex,kind=hoveredRightKind,right=hoveredRightIndex,extra=hoveredRightExtra;
        if(left>=0&&left<availableAnimations.size()){
            CustomRouletteEntry entry=availableAnimations.get(left);
            return()->addAnimation(entry);
        }
        if(kind==4)return()->selectedGroupIndex=-1;
        if(kind==2&&right>=0&&right<pendingGroups.size())return()->selectedGroupIndex=right;
        if(kind==1&&right>=0&&right<pendingRootEntries.size())return()->pendingRootEntries.remove(right);
        if(kind==3&&extra>=0&&extra<pendingGroups.size()&&right>=0&&right<pendingGroups.get(extra).animations.size())
            return()->pendingGroups.get(extra).animations.remove(right);
        return null;
    }

    private void applyScrollDrag(double dragX,double dragY){
        int pixels=(int)Math.round(scrollDrag.drag(dragX,dragY));
        if(pixels==0)return;
        int h=bodyHeight();
        if(dragTarget==DragTarget.LEFT_LIST)leftScroll=Math.clamp(leftScroll-pixels,0,maxLeftScroll(h));
        else if(dragTarget==DragTarget.RIGHT_LIST)rightScroll=Math.clamp(rightScroll-pixels,0,maxRightScroll(h));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean flag) {
        double mouseX = event.x();
        double mouseY = event.y();
        for (Hit hit : hits) {
            if (RoulettePanelStyle.inside(mouseX, mouseY, hit.x, hit.y, hit.w, hit.h)) {
                hit.action.run();
                return true;
            }
        }

        // 工具条之外的两栏正文：按下只挂起，抬手没拖动过才执行（拖动期间不触发行点击）。
        if (com.micaftic.morpher.core.api.client.InputCodeAdapter.legacyMouseButtonFromSdlButton(event.button()) == 0
                && beginScrollDrag(mouseX, mouseY)) return true;

        if (hoveredLeftIndex >= 0) {
            addSelectedAnimation();
            return true;
        }
        if (hoveredRightKind == 4) {
            selectedGroupIndex = -1;
            return true;
        }
        if (hoveredRightKind == 2 && hoveredRightIndex >= 0 && hoveredRightIndex < pendingGroups.size()) {
            selectedGroupIndex = hoveredRightIndex;
            return true;
        }
        if (hoveredRightKind == 1 && hoveredRightIndex >= 0 && hoveredRightIndex < pendingRootEntries.size()) {
            pendingRootEntries.remove(hoveredRightIndex);
            return true;
        }
        if (hoveredRightKind == 3 && hoveredRightExtra >= 0 && hoveredRightExtra < pendingGroups.size()
                && hoveredRightIndex >= 0 && hoveredRightIndex < pendingGroups.get(hoveredRightExtra).animations.size()) {
            pendingGroups.get(hoveredRightExtra).animations.remove(hoveredRightIndex);
            return true;
        }

        return super.mouseClicked(event, flag);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (scrollDrag.active() && com.micaftic.morpher.core.api.client.InputCodeAdapter.legacyMouseButtonFromSdlButton(event.button()) == 0) {
            applyScrollDrag(dragX, dragY);
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (scrollDrag.active()) {
            Runnable deferred = scrollDrag.release();
            dragTarget = DragTarget.NONE;
            if (deferred != null) deferred.run();
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int bodyTop = listTop + 24;
        int bodyH = listBottom - listTop - 24;
        if (RoulettePanelStyle.inside(mouseX, mouseY, leftX, bodyTop, listW, bodyH)) {
            leftScroll = Math.clamp(leftScroll - (int) (scrollY * ENTRY_H), 0, maxLeftScroll(bodyH));
            return true;
        }
        if (RoulettePanelStyle.inside(mouseX, mouseY, rightX, bodyTop, listW, bodyH)) {
            rightScroll = Math.clamp(rightScroll - (int) (scrollY * ENTRY_H), 0, maxRightScroll(bodyH));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == 256) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
