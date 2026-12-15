package com.micaftic.morpher.client.gui;

import com.micaftic.morpher.config.GeneralConfig;
import com.micaftic.morpher.core.gui.RoulettePanelStyle;
import com.micaftic.morpher.util.InputUtil;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Actual first-use agreement; final reference 55 keeps the native font and application rail. */
public class DisclaimerScreen extends Screen {
    private int scroll;
    /** 正文最大位移，渲染时算出来，滚轮与拖动共用同一套钳制（不会滚过头）。 */
    private int scrollMax;
    /** 触屏拖动滚动：正文是像素位移的，拖动 1:1 跟手。 */
    private final DragScrollGesture scrollDrag=new DragScrollGesture();
    private String auditString(String key) { return Component.translatable("gui.sparkle_morpher.audit." + key).getString(); }
    public DisclaimerScreen() { super(Component.translatable("gui.sparkle_morpher.audit.hardcoded_129")); }
    @Override public void extractRenderState(GuiGraphicsExtractor g) { int mx = g.mouseX(); int my = g.mouseY(); float pt = g.partialTicks();
        RoulettePanelStyle.applicationRail(g,width,height,0);var l=ModelPanelLayout.create(width,height);int x=l.contentLeft,w=l.contentWidth;
        RoulettePanelStyle.iconButton(g,mx,my,x,l.top+6,RoulettePanelStyle.Glyph.UP,true);g.text(font,title,x+32,l.top+10,RoulettePanelStyle.TEXT,false);RoulettePanelStyle.iconButton(g,mx,my,x+w-22,l.top+6,RoulettePanelStyle.Glyph.CLOSE,true);
        RoulettePanelStyle.fill(g,x,l.top+49,w,1,0x18FFFFFF);int top=l.top+62,bottom=Math.min(height-l.top-80,top+340);RoulettePanelStyle.roundedSurface(g,x,top,w,bottom-top,4,0x0AFFFFFF,0x22FFFFFF);
        g.text(font,Component.translatable("gui.sparkle_morpher.audit.hardcoded_130"),x+16,top+17,RoulettePanelStyle.TEXT,false);
        var lines=font.split(Component.translatable("gui.sparkle_morpher.disclaimer.text"),w-40);int room=bottom-top-60,max=Math.max(0,lines.size()*18-room);scrollMax=max;scroll=Math.max(0,Math.min(scroll,max));g.enableScissor(x+16,top+52,x+w-16,bottom-8);
        for(int i=0;i<lines.size();i++)g.text(font,lines.get(i),x+16,top+52+i*18-scroll,RoulettePanelStyle.MUTED,false);g.disableScissor();
        if(max>0){int h=Math.max(16,room*room/(lines.size()*18));RoulettePanelStyle.fill(g,x+w-5,top+52+(room-h)*scroll/max,2,h,0xFF9A9A9A);}
        g.text(font,Component.translatable("gui.sparkle_morpher.audit.hardcoded_131"),x,height-l.top-16,RoulettePanelStyle.MUTED,false);int bx=x+w-150,by=height-l.top-34;RoulettePanelStyle.roundedFill(g,bx,by,150,22,3,RoulettePanelStyle.RED);g.centeredText(font,Component.translatable("gui.sparkle_morpher.audit.hardcoded_132"),bx+75,by+7,RoulettePanelStyle.TEXT);
    }
    /** 正文卡片的矩形（与渲染同一个算式，点/拖判定共用）。 */
    private int[] cardRect(){var l=ModelPanelLayout.create(width,height);int top=l.top+62;return new int[]{l.contentLeft,top,l.contentWidth,Math.min(height-l.top-80,top+340)-top};}
    private boolean insideCard(double mx,double my){int[] r=cardRect();return RoulettePanelStyle.inside(mx,my,r[0],r[1],r[2],r[3]);}
    @Override public boolean mouseClicked(MouseButtonEvent e,boolean flag){
        var l=ModelPanelLayout.create(width,height);if(e.button()!=0)return super.mouseClicked(e,flag);
        if(RoulettePanelStyle.inside(e.x(),e.y(),l.contentLeft+l.contentWidth-150,height-l.top-34,150,22)){GeneralConfig.DISCLAIMER_SHOW.set(false);GeneralConfig.DISCLAIMER_SHOW.save();InputUtil.setScreen(new ModernPlayerModelScreen());return true;}
        if(e.y()<l.top+36){onClose();return true;}
        // 按在正文上：先挂起，越过阈值算拖动，抬手没拖动过就什么都不做（正文里没有可点元素）。
        if(scrollMax>0&&insideCard(e.x(),e.y())){scrollDrag.press(0,null);return true;}
        return true;
    }
    @Override public boolean mouseDragged(MouseButtonEvent event,double dragX,double dragY){
        if(scrollDrag.active()){double pixels=scrollDrag.drag(dragX,dragY);if(pixels!=0.0)scroll=Math.max(0,Math.min(scrollMax,scroll-(int)Math.round(pixels)));return true;}
        return super.mouseDragged(event,dragX,dragY);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event){
        if(scrollDrag.active()){Runnable deferred=scrollDrag.release();if(deferred!=null)deferred.run();return true;}
        return super.mouseReleased(event);
    }
    @Override public boolean mouseScrolled(double x,double y,double sx,double sy){scroll=Math.max(0,Math.min(scrollMax,scroll+(sy<0?1:-1)*36));return true;}
    @Override public void onClose(){InputUtil.setScreen(null);}
}
