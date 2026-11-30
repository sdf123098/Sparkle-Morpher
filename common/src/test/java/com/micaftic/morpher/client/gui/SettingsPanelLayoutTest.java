package com.micaftic.morpher.client.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsPanelLayoutTest {

    @Test
    void windowShowsRowsWithinAvailableHeightAndClampsScroll() {
        SettingsPanelLayout.Window window = SettingsPanelLayout.window(10, 150, 30, 20, 12, 99);

        assertEquals(5, window.visibleRows());
        assertEquals(7, window.maxScroll());
        assertEquals(7, window.firstRow());
        assertEquals(12, window.endRowExclusive());
    }

    @Test
    void shortViewportStillShowsOneRowAndEmptyListHasNoScroll() {
        SettingsPanelLayout.Window window = SettingsPanelLayout.window(40, 42, 20, 22, 0, 5);

        assertEquals(1, window.visibleRows());
        assertEquals(0, window.maxScroll());
        assertEquals(0, window.firstRow());
        assertEquals(0, window.endRowExclusive());
    }

    @Test
    void shortListsStartAtTopAndFullyFit() {
        SettingsPanelLayout.Window window = SettingsPanelLayout.window(0, 200, 20, 22, 3, -4);

        assertEquals(0, window.firstRow());
        assertEquals(3, window.endRowExclusive());
        assertEquals(0, window.maxScroll());
    }

    @Test
    void nestedSettingsKeepTheSameTopAndBottomAsPrimaryNavigation() {
        for (int width : new int[]{320, 600, 900}) {
            var columns = SettingsPanelLayout.columns(10, 30, width, 310);
            var sections = SettingsPanelLayout.sections(columns);
            assertEquals(columns.top(), sections.top());
            assertEquals(columns.height(), sections.height());
        }
    }

    @Test
    void cloudListsNeverOccupyCategoryNavigationOrOverlapDetails() {
        for (int width : new int[]{320, 600, 900}) {
            var sections = SettingsPanelLayout.sections(SettingsPanelLayout.columns(10, 30, width, 310));
            var panels = SettingsPanelLayout.cloudContent(sections, false);
            assertTrue(panels.listX() >= sections.detailsX());
            assertTrue(panels.detailX() >= sections.detailsX());
            assertTrue(panels.listX() + panels.listWidth() <= panels.detailX()
                    || panels.listY() + panels.listHeight() <= panels.detailY());
            assertTrue(panels.detailX() + panels.detailWidth() <= sections.detailsX() + sections.detailsWidth());
            assertTrue(panels.detailY() + panels.detailHeight() <= sections.top() + sections.height());
            var performance = SettingsPanelLayout.cloudContent(sections, true);
            assertEquals(0, performance.listWidth());
            assertEquals(sections.detailsX(), performance.detailX());
            assertEquals(sections.detailsWidth(), performance.detailWidth());
        }
    }

    @Test
    void narrowPanelsFoldTheNavigationIntoACompactRow() {
        assertTrue(SettingsPanelLayout.usesCompactNavigation(320));
        assertTrue(SettingsPanelLayout.usesCompactNavigation(480),
                "854x480 at GUI scale lands near 480 logical px and must not keep a 94 px navigation column");
        assertFalse(SettingsPanelLayout.usesCompactNavigation(600));

        assertEquals(0, SettingsPanelLayout.columns(0, 0, 480, 320).navigationWidth(),
                "a compact panel has no navigation column");
        assertEquals(480, SettingsPanelLayout.columns(0, 0, 480, 320).detailWidth(),
                "the detail column takes the full width once the navigation folds");
        assertTrue(SettingsPanelLayout.columns(0, 0, 600, 320).navigationWidth() > 0,
                "a wide panel keeps the category column");
    }

    @Test
    void everySupportedViewportKeepsTheDetailColumnAndRowSplitUsable() {
        int[] widths = {320, 480, 600, 800};
        int[] heights = {270, 360, 540};
        for (int width : widths) {
            for (int height : heights) {
                var columns = SettingsPanelLayout.columns(0, 0, width, height);
                assertTrue(columns.detailWidth() >= SettingsPanelLayout.minimumDetailWidth(),
                        "detail column must fit a label plus control at " + width + "x" + height
                                + " (was " + columns.detailWidth() + ")");
                assertTrue(columns.detailX() + columns.detailWidth() <= width,
                        "detail column must stay inside the panel at " + width + "x" + height);
                assertEquals(height, columns.height(), "columns must not shrink the panel at " + width + "x" + height);

                int control = SettingsPanelLayout.controlWidth(width, columns.detailWidth());
                int label = SettingsPanelLayout.labelWidth(columns.detailWidth(), control);
                assertTrue(label >= SettingsPanelLayout.MINIMUM_LABEL_WIDTH,
                        "label column must keep its minimum at " + width + "x" + height + " (was " + label + ")");
                assertEquals(columns.detailWidth(), label + control + 16,
                        "label + control + gap must fill the row exactly at " + width + "x" + height);
                assertTrue(control >= 88, "control must stay clickable at " + width + "x" + height);

                int rowHeight = SettingsViewport.rowHeight(width);
                var window = SettingsPanelLayout.window(0, height, 0, rowHeight, 40, 0);
                assertTrue(window.visibleRows() >= 1);
                if (window.visibleRows() > 1) {
                    assertTrue(window.visibleRows() * rowHeight + SettingsPanelLayout.BOTTOM_PADDING <= height,
                            "the last visible row must keep a bottom gap at " + width + "x" + height);
                }
                var scrolled = SettingsPanelLayout.window(0, height, 0, rowHeight, 40, 999);
                assertEquals(scrolled.maxScroll(), scrolled.firstRow(),
                        "scroll must clamp to the last window at " + width + "x" + height);
                assertEquals(40, scrolled.endRowExclusive());
            }
        }
    }
}
