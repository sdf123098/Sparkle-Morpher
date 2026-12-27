package com.micaftic.morpher.client.gui;

/**
 * Pure layout math for the settings panel: row windowing, navigation/detail columns and the label /
 * control split of a single setting row. No Minecraft types, so it is unit-testable.
 */
final class SettingsPanelLayout {

    /** Below this content width the category navigation folds into one compact row. */
    static final int COMPACT_NAVIGATION_WIDTH = 520;

    /** The label column of a setting row never gets narrower than this. */
    static final int MINIMUM_LABEL_WIDTH = 96;

    /** Breathing room kept between the last visible row and the bottom edge of the viewport. */
    static final int BOTTOM_PADDING = 8;

    private static final int ROW_GAP = 16;

    private SettingsPanelLayout() {
    }

    static Window window(int contentTop, int contentBottom, int reservedHeight, int rowHeight,
                         int rowCount, int requestedScroll) {
        int safeRowHeight = Math.max(1, rowHeight);
        int safeRowCount = Math.max(0, rowCount);
        int availableHeight = Math.max(0,
                contentBottom - contentTop - Math.max(0, reservedHeight) - BOTTOM_PADDING);
        int visibleRows = Math.max(1, availableHeight / safeRowHeight);
        int maxScroll = Math.max(0, safeRowCount - visibleRows);
        int scroll = Math.max(0, Math.min(maxScroll, requestedScroll));
        return new Window(scroll, Math.min(safeRowCount, scroll + visibleRows), visibleRows, maxScroll);
    }

    record Window(int firstRow, int endRowExclusive, int visibleRows, int maxScroll) {
        int scroll() {
            return firstRow;
        }
    }

    /** {@code true} when the panel is too narrow for a navigation column beside the detail column. */
    static boolean usesCompactNavigation(int width) {
        return Math.max(1, width) < COMPACT_NAVIGATION_WIDTH;
    }

    static Columns columns(int x, int y, int width, int height) {
        int safeWidth = Math.max(1, width), safeHeight = Math.max(1, height);
        if (usesCompactNavigation(safeWidth)) {
            return new Columns(x, y, 0, x, safeWidth, safeHeight);
        }
        int gap = Math.min(16, safeWidth / 20);
        int navigationWidth = safeWidth < 720 ? 104 : 120;
        navigationWidth = Math.min(navigationWidth, Math.max(1, safeWidth / 2 - gap));
        int detailX = x + navigationWidth + gap;
        return new Columns(x, y, navigationWidth, detailX,
                Math.max(1, safeWidth - navigationWidth - gap), safeHeight);
    }

    record Columns(int navigationX, int top, int navigationWidth, int detailX, int detailWidth, int height) {}

    /**
     * Width of the value control at the right end of a setting row.
     *
     * <p>Tiered by the space the detail column actually has instead of by the whole screen: on a narrow
     * window a 144-150 px control used to squeeze the label to nothing, and the control itself could be
     * wider than the space left after the label.
     */
    static int controlWidth(int screenWidth, int detailWidth) {
        int available = Math.max(1, detailWidth);
        int preferred;
        if (available < 200) {
            preferred = 88;
        } else if (available < 260) {
            preferred = 112;
        } else {
            preferred = screenWidth < 560 ? 126 : 150;
        }
        int maximum = Math.max(1, available - MINIMUM_LABEL_WIDTH - ROW_GAP);
        return Math.max(1, Math.min(preferred, maximum));
    }

    /** Width left for the row label after reserving the control and the row paddings. */
    static int labelWidth(int detailWidth, int controlWidth) {
        return Math.max(1, Math.max(1, detailWidth) - Math.max(0, controlWidth) - ROW_GAP);
    }

    /** Smallest detail width at which a label plus a usable control still fit. */
    static int minimumDetailWidth() {
        return MINIMUM_LABEL_WIDTH + 88 + ROW_GAP;
    }

    static Sections sections(Columns columns) {
        int gap = Math.min(8, columns.detailWidth() / 24);
        int optionsWidth = Math.min(180, Math.max(64, (columns.detailWidth() - gap) / 3));
        optionsWidth = Math.min(optionsWidth, Math.max(1, columns.detailWidth() / 2));
        int detailsX = columns.detailX() + optionsWidth + gap;
        return new Sections(columns.detailX(), optionsWidth, detailsX,
                Math.max(1, columns.detailWidth() - optionsWidth - gap), columns.top(), columns.height());
    }

    /** Account lists live inside content, separately from the category navigation. */
    static AccountPanelLayout cloudContent(Sections sections, boolean performance) {
        int x = sections.detailsX(), y = sections.top(), w = sections.detailsWidth(), h = sections.height();
        if (performance) return new AccountPanelLayout(x, y, 0, 0, x, y, w, h);
        int gap = Math.min(8, w / 24);
        if (w >= 420) {
            int listWidth = Math.min(160, w / 3);
            return new AccountPanelLayout(x, y, listWidth, h, x + listWidth + gap, y, w - listWidth - gap, h);
        }
        int listHeight = Math.min(112, Math.max(1, h / 3));
        return new AccountPanelLayout(x, y, w, listHeight, x, y + listHeight + gap, w, Math.max(1, h - listHeight - gap));
    }

    record Sections(int optionsX, int optionsWidth, int detailsX, int detailsWidth, int top, int height) {}
}
