package com.micaftic.morpher.client.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsPanelTest {
    @Test
    void selectingGroupResetsScrollAndLayoutClampsPersistedState() {
        ModelPanelState state = new ModelPanelState();
        SettingsPanel panel = new SettingsPanel(state);
        panel.scrollBy(12);

        panel.selectGroup(ModelPanelState.SettingGroup.RENDERING);

        assertEquals(ModelPanelState.SettingGroup.RENDERING, panel.selectedGroup());
        assertEquals(0, panel.scroll());
        panel.scrollBy(20);
        SettingsPanelLayout.Window window = panel.layout(10, 110, 40, 20, 8);
        // 60 px of usable height, minus the 8 px bottom gap every row window now reserves -> two rows.
        assertEquals(6, window.maxScroll());
        assertEquals(6, panel.scroll());
        assertTrue(window.visibleRows() * 20 + SettingsPanelLayout.BOTTOM_PADDING
                        <= 110 - 10 - 40,
                "the visible rows must keep a bottom gap below the last one");
    }

    @Test
    void scrollNeverBecomesNegativeAndRowsRemainBounded() {
        SettingsPanel panel = new SettingsPanel(new ModelPanelState());
        panel.scrollBy(-10);
        SettingsPanelLayout.Window window = panel.layout(0, 1, 20, 22, 0);

        assertEquals(0, panel.scroll());
        assertEquals(0, window.endRowExclusive());
    }

    @Test
    void legacyMiscSelectionOpensDeveloperOptions() {
        ModelPanelState state = new ModelPanelState();
        state.settingGroup = ModelPanelState.SettingGroup.MISC;
        SettingsPanel panel = new SettingsPanel(state);
        assertEquals("developer", panel.selectedPage().id());
        assertEquals(ModelPanelState.SettingGroup.DEVELOPER, panel.selectedGroup());
        assertEquals(false, SettingsPageRegistry.pages().stream().anyMatch(page -> page.id().equals("misc")));
    }

    @Test
    void modelFormatsPageIsRegisteredAndScopesHaveSectionKeys() {
        ModelPanelState state = new ModelPanelState();
        SettingsPanel panel = new SettingsPanel(state);
        panel.selectGroup(ModelPanelState.SettingGroup.FORMATS);
        assertEquals("formats", panel.selectedPage().id());
        assertEquals(ModelPanelState.SettingGroup.FORMATS, panel.selectedGroup());
        var ids = SettingsPageRegistry.pages().stream().map(SettingsPageRegistry.Page::id).toList();
        assertTrue(ids.indexOf("formats") > ids.indexOf("performance"),
                "formats page should appear after performance");
        for (ModelFormatSettingScope scope : ModelFormatSettingScope.values()) {
            assertTrue(scope.sectionKey().startsWith("gui.sparkle_morpher.model_panel.formats.section."),
                    "unexpected section key for " + scope);
        }
    }
}
