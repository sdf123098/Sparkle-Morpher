package com.micaftic.morpher.client.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模型选择页网格形态判定与卡片排版的纯数学契约（MC-free）。
 *
 * <p>重点是两件容易做错的事：</p>
 * <ol>
 *   <li>高 GUI 缩放导致列表区逻辑尺寸偏小时，{@link ModelPickerLayout.Style#CARDS}
 *       仍必须给出卡片（这是「响应式合并 + 强制开关」方案的承诺）；</li>
 *   <li>排版结果必须自洽——容量等于列×行、整块不溢出列表区、卡宽落在上下限内。</li>
 * </ol>
 */
class ModelPickerLayoutTest {

    // ---- 形态判定 ----

    @Test
    void maidWindowUsesCompleteRowsAndKeepsPreviewVisible() {
        int[] columns={8,5,4}, rows={3,2,1};
        for (int scale=2;scale<=4;scale++) {
            int height=1080/scale;
            var layout=ModelPanelLayout.maid(1920/scale,height);
            int button=com.micaftic.morpher.core.gui.ResponsiveUiLayout.controlHeight(layout.contentWidth,height);
            int h=layout.contentHeight-38-button-ModelPanelLayout.MAID_BOTTOM_GAP;
            int w=layout.maidListWidth(h);
            var grid=ModelPickerLayout.cards(w,h);
            assertEquals(columns[scale-2],grid.cols());
            assertEquals(rows[scale-2],grid.rows());
            assertTrue(grid.blockW()<=w && grid.blockH()<=h);
            assertTrue(layout.contentWidth-w-4>=154);
        }
    }

    @Test
    void maidPickerScalesInsideViewport() {
        for (int width : new int[]{320, 360, 480, 560, 640, 800, 960, 1280}) {
            for (int height : new int[]{180, 240, 270, 360, 540, 720}) {
                var panel = ModelPanelLayout.maid(width, height);
                assertTrue(panel.top >= panel.tabHeight);
                assertTrue(panel.contentLeft >= panel.left);
                assertTrue(panel.contentLeft + panel.contentWidth <= width - panel.left);
                assertTrue(panel.footerTop + panel.footerHeight <= height);
                assertTrue(panel.footerTop > panel.top + 86);
                assertTrue(Math.abs(panel.top - panel.tabHeight - (height - panel.footerTop - panel.footerHeight)) <= 1);
            }
        }
        int[] cols = {8,5,4}, widths = {132,213,264}, heights = {228,369,456};
        for (int scale = 2; scale <= 4; scale++) {
            var cards = ModelPickerLayout.cards(1116 / scale, 580 / scale);
            assertEquals(cols[scale-2], cards.cols());
            assertEquals(widths[scale-2], cards.cellW()*scale);
            assertEquals(heights[scale-2], cards.cellH()*scale);
        }
    }
    @Test
    void listStyleAlwaysUsesTextRowsEvenWhenHuge() {
        assertEquals(ModelPickerLayout.GridMode.TEXT_ROWS,
                ModelPickerLayout.resolve(ModelPickerLayout.Style.LIST, 4000, 3000));
        assertEquals(ModelPickerLayout.GridMode.TEXT_ROWS,
                ModelPickerLayout.resolve(ModelPickerLayout.Style.LIST, 10, 10));
    }

    @Test
    void autoStyleUsesCardsWhenAreaIsSufficient() {
        assertEquals(ModelPickerLayout.GridMode.CARDS,
                ModelPickerLayout.resolve(ModelPickerLayout.Style.AUTO,
                        ModelPickerLayout.CARDS_MIN_W, ModelPickerLayout.CARDS_MIN_H));
        assertEquals(ModelPickerLayout.GridMode.CARDS,
                ModelPickerLayout.resolve(ModelPickerLayout.Style.AUTO, 600, 400));
    }

    @Test
    void autoStyleFallsBackToTextRowsWhenAreaIsTooSmall() {
        // 宽度不足
        assertEquals(ModelPickerLayout.GridMode.TEXT_ROWS,
                ModelPickerLayout.resolve(ModelPickerLayout.Style.AUTO,
                        ModelPickerLayout.CARDS_MIN_W - 1, 400));
        // 高度不足
        assertEquals(ModelPickerLayout.GridMode.TEXT_ROWS,
                ModelPickerLayout.resolve(ModelPickerLayout.Style.AUTO,
                        400, ModelPickerLayout.CARDS_MIN_H - 1));
    }

    @Test
    void forcedCardsOverridesAutoAreaDecision() {
        // 取一个 AUTO 会判为文字网格的尺寸，强制卡片仍应给出卡片。
        int w = ModelPickerLayout.CARDS_MIN_W - 40;
        int h = ModelPickerLayout.CARDS_MIN_H - 30;
        assertEquals(ModelPickerLayout.GridMode.TEXT_ROWS,
                ModelPickerLayout.resolve(ModelPickerLayout.Style.AUTO, w, h));
        assertEquals(ModelPickerLayout.GridMode.CARDS,
                ModelPickerLayout.resolve(ModelPickerLayout.Style.CARDS, w, h));
    }

    @Test
    void forcedCardsStillFallsBackWhenAbsolutelyNoRoom() {
        assertEquals(ModelPickerLayout.GridMode.TEXT_ROWS,
                ModelPickerLayout.resolve(ModelPickerLayout.Style.CARDS, 12, 12));
        assertEquals(ModelPickerLayout.GridMode.TEXT_ROWS,
                ModelPickerLayout.resolve(ModelPickerLayout.Style.CARDS, 0, 0));
    }

    @Test
    void forcedCardFitsRejectsUnreadablyTinyArea() {
        assertFalse(ModelPickerLayout.forcedCardFits(10, 10));
        assertTrue(ModelPickerLayout.forcedCardFits(
                ModelPickerLayout.CARDS_MIN_W, ModelPickerLayout.CARDS_MIN_H));
    }

    // ---- 卡片排版 ----

    @Test
    void cardsNeverReportFewerThanOneCellOrCapacity() {
        for (int w : new int[]{0, 1, 8, 40, 80, 200, 1000}) {
            for (int h : new int[]{0, 1, 8, 40, 80, 200, 1000}) {
                ModelPickerLayout.Cards m = ModelPickerLayout.cards(w, h);
                assertTrue(m.cols() >= 1, "cols>=1 for " + w + "x" + h);
                assertTrue(m.rows() >= 1, "rows>=1 for " + w + "x" + h);
                assertTrue(m.capacity() >= 1, "capacity>=1 for " + w + "x" + h);
                assertEquals(m.cols() * m.rows(), m.capacity(), "capacity==cols*rows for " + w + "x" + h);
            }
        }
    }

    @Test
    void cardWidthStaysWithinBounds() {
        for (int w : new int[]{60, 120, 200, 400, 800, 1600, 4000}) {
            ModelPickerLayout.Cards m = ModelPickerLayout.cards(w, 400);
            assertTrue(m.cellW() <= ModelPickerLayout.CARD_MAX_W, "cellW<=max for " + w);
            assertTrue(m.cellW() >= 1, "cellW>=1 for " + w);
            assertTrue(Math.abs(ModelPickerLayout.cardH(m.cellW())-m.cellH())<=2, "cellH respects subpixel card width for " + w);
        }
    }

    @Test
    void cardBlockFitsInsideListAreaWhenThereIsRoom() {
        int w = 400;
        int h = 300;
        ModelPickerLayout.Cards m = ModelPickerLayout.cards(w, h);
        assertTrue(m.blockW() <= w, "block width must fit: " + m.blockW() + " <= " + w);
        assertTrue(m.blockH() <= h, "block height must fit: " + m.blockH() + " <= " + h);
    }

    @Test
    void cardBlockKeepsItsTopLeftOriginAcrossResultCounts() {
        for(int[] size:new int[][]{{400,300},{600,380}})for(int count:new int[]{0,1,2,17,100}) {
            ModelPickerLayout.Cards layout=ModelPickerLayout.cards(size[0],size[1],count);
            assertEquals(ModelPickerLayout.CARD_MARGIN,layout.originX(size[0]));
            assertEquals(ModelPickerLayout.CARD_MARGIN,layout.originY(size[1]));
            assertTrue(layout.originX(size[0])+layout.blockW()<=size[0]-ModelPickerLayout.CARD_MARGIN);
            assertTrue(layout.originY(size[1])+layout.blockH()<=size[1]-ModelPickerLayout.CARD_MARGIN);
        }
    }

    @Test
    void largerAreaNeverYieldsFewerCells() {
        ModelPickerLayout.Cards small = ModelPickerLayout.cards(300, 250);
        ModelPickerLayout.Cards large = ModelPickerLayout.cards(700, 500);
        assertTrue(large.capacity() >= small.capacity(), "more area must not reduce capacity");
    }

    @Test
    void perPageCapacityIsBounded() {
        // 每张可见卡都渲染实时 3D，故每页容量必须有硬顶（= 每帧预览数上限）。
        int cap = ModelPickerLayout.MAX_COLS * ModelPickerLayout.MAX_ROWS;
        for (int w : new int[]{300, 600, 1200, 4000}) {
            for (int h : new int[]{200, 400, 800, 2000}) {
                ModelPickerLayout.Cards m = ModelPickerLayout.cards(w, h);
                assertTrue(m.capacity() <= cap,
                        "capacity " + m.capacity() + " must not exceed " + cap + " at " + w + "x" + h);
            }
        }
    }

    @Test
    void totalPagesRoundsUpAndHandlesEmpty() {
        ModelPickerLayout.Cards m = ModelPickerLayout.cards(400, 300);
        assertEquals(1, m.totalPages(0), "empty list still has one page");
        assertEquals(1, m.totalPages(m.capacity()), "exactly one page of entries");
        assertEquals(2, m.totalPages(m.capacity() + 1), "one entry over spills to page 2");
        assertEquals(3, m.totalPages(m.capacity() * 2 + 1));
    }

    // ---- 名字条 / 封面 ----

    @Test
    void nameBandStaysWithinClamps() {
        // 卡高足够时命中最大值与比例值；卡高不足时让位给封面（下限不反超卡高）。
        assertEquals(ModelPickerLayout.CARD_NAME_MAX, ModelPickerLayout.nameBandH(100_000));
        assertEquals(ModelPickerLayout.CARD_NAME_MAX, ModelPickerLayout.nameBandH(500));
        assertEquals(16, ModelPickerLayout.nameBandH(80));
        assertEquals(17, ModelPickerLayout.nameBandH(120));
        assertEquals(20, ModelPickerLayout.nameBandH(160));
        for (int cellH : new int[]{20, 48, 100, 120, 160, 220, 400}) {
            int band = ModelPickerLayout.nameBandH(cellH);
            assertTrue(band >= 1, "band>=1 for cellH=" + cellH);
            assertTrue(band <= ModelPickerLayout.CARD_NAME_MAX, "band<=max for cellH=" + cellH);
            assertTrue(band < cellH, "band must leave room for cover at cellH=" + cellH);
        }
    }

    @Test
    void coverHeightLeavesRoomForTheNameBand() {
        for (int cellH : new int[]{0, 1, 2, 5, 17, 20, 48, 100, 120, 400}) {
            int cover = ModelPickerLayout.coverH(cellH);
            assertTrue(cover >= 1, "cover>=1 for cellH=" + cellH);
        }
    }

    @Test
    void nameBandNeverConsumesTheWholeCard() {
        // 回归：卡极矮时名字条曾因固定下限反超卡高，导致封面高度为负。
        for (int cellH = 0; cellH <= 260; cellH++) {
            int band = ModelPickerLayout.nameBandH(cellH);
            int cover = ModelPickerLayout.coverH(cellH);
            assertTrue(band >= 1, "band>=1 for cellH=" + cellH);
            assertTrue(cover >= 1, "cover>=1 for cellH=" + cellH);
            if (cellH >= 2) {
                assertEquals(cellH, band + cover, "band+cover==cellH for cellH=" + cellH);
            }
        }
    }

    @Test
    void cardAspectMatchesTheStandardCardArt() {
        // 回归：YSM 卡面素材标准尺寸是 52x90（gui_background/gui_foreground，内置 default 亦然）。
        // 卡比例必须与素材一致，否则卡图两侧会出现留白（空间利用率不足）。
        assertEquals(280.0f / 162.0f, ModelPickerLayout.CARD_ASPECT, 1.0e-6f);
        for (int w : new int[]{64, 80, 116, 168}) {
            int h = ModelPickerLayout.cardH(w);
            double aspect = (double) h / w;
            assertTrue(Math.abs(aspect - 280.0 / 162.0) < 0.02, "card aspect must match 52:90 at w=" + w);
        }
    }

    @Test
    void figureScaleFitsInsideTheCover() {
        // 回归：小人缩放偏大会让模型超出卡片上沿被裁（头部被遮挡）。
        // 与右侧详情栏同比例（coverH * 0.43），且恒 <= 封面高。
        assertTrue(ModelPickerLayout.CARD_FIGURE_SCALE > 0f && ModelPickerLayout.CARD_FIGURE_SCALE <= 0.5f,
                "figure scale must be conservative enough to fit");
        for (int ch = 1; ch <= 400; ch++) {
            int cover = ModelPickerLayout.coverH(ch);
            int fig = ModelPickerLayout.figureScale(cover);
            assertTrue(fig >= 1, "fig>=1 for ch=" + ch);
            assertTrue(fig <= cover, "fig " + fig + " must fit cover " + cover + " at ch=" + ch);
        }
    }

    @Test
    void layoutFillsTheAvailableArea() {
        for(int width:new int[]{323,681,900}){
            var cards=ModelPickerLayout.cards(width,428);
            assertTrue(cards.cellW()<=81,"final reference caps regular cards at 81 logical pixels");
            assertEquals(0,cards.columnX(width,0));
            assertTrue(cards.columnX(width,cards.cols()-1)+cards.cellW()<=width,"dense grid remains inside the list");
        }
    }

    @Test
    void layoutInvariantsHoldAcrossSizeSweep() {
        for (int w = 1; w <= 900; w += 7) {
            for (int h = 1; h <= 520; h += 11) {
                ModelPickerLayout.Cards m = ModelPickerLayout.cards(w, h);
                assertTrue(m.cols() >= 1 && m.rows() >= 1, "cells>=1 for " + w + "x" + h);
                assertEquals(m.cols() * m.rows(), m.capacity(), "capacity for " + w + "x" + h);
                assertTrue(ModelPickerLayout.coverH(m.cellH()) >= 1, "cover>=1 for " + w + "x" + h);
                // 有足够空间时，整块不得溢出列表区。
                if (m.cellW() >= ModelPickerLayout.CARD_MIN_W) {
                    assertTrue(m.blockW() <= w, "blockW " + m.blockW() + " <= " + w);
                    assertTrue(m.blockH() <= h, "blockH " + m.blockH() + " <= " + h);
                }
            }
        }
    }
    @Test
    void neighboringCardsKeepTheSpecifiedGapEvenWhenThePanelIsWide() {
        for(int width:new int[]{323,681,900}) {
            var cards=ModelPickerLayout.cards(width,428);
            for(int col=1;col<cards.cols();col++)
                assertEquals(ModelPickerLayout.CARD_GAP,cards.columnX(width,col)-cards.columnX(width,col-1)-cards.cellW());
        }
    }
}
