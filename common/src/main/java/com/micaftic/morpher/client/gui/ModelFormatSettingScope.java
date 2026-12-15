package com.micaftic.morpher.client.gui;

/**
 * Extensible format scope for model-format-specific settings in the Model Formats settings page.
 *
 * <p>Covers every model format supported by SparkleMorpher ({@code .ysm}/{@code .mxc},
 * {@code .bbmodel}, {@code .figura}, {@code .gltf}/{@code .glb}, {@code .v3d}) as well as shared
 * fallbacks for non-YSM imported formats. When a newly added format introduces format-exclusive
 * options, declaring a constant here and tagging rows with it automatically exposes a dedicated
 * section without changing settings-page navigation; scopes with no active rows are omitted.</p>
 */
enum ModelFormatSettingScope {
    YSM_MXC("gui.sparkle_morpher.model_panel.formats.section.ysm_mxc"),
    BBMODEL("gui.sparkle_morpher.model_panel.formats.section.bbmodel"),
    FIGURA("gui.sparkle_morpher.model_panel.formats.section.figura"),
    GLTF_V3D("gui.sparkle_morpher.model_panel.formats.section.gltf_v3d"),
    IMPORTED_COMMON("gui.sparkle_morpher.model_panel.formats.section.imported_common");

    private final String sectionKey;

    ModelFormatSettingScope(String sectionKey) {
        this.sectionKey = sectionKey;
    }

    String sectionKey() {
        return sectionKey;
    }
}
