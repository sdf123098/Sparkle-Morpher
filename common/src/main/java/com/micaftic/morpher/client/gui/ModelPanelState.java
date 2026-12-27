package com.micaftic.morpher.client.gui;

import com.micaftic.morpher.cloud.client.CloudAssetSummary;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

final class ModelPanelState {
    enum Tab {
        MODEL,
        RESOURCE,
        ACCOUNT,
        INSTANCE,
        SETTINGS
    }

    enum ModelFilter {
        ALL,
        AUTH,
        STAR,
        NOT_STAR,
        SERVER_AVAILABLE,
        LOCAL_ONLY;

        boolean matchesAvailability(boolean localOnly) {
            return switch (this) {
                case SERVER_AVAILABLE -> !localOnly;
                case LOCAL_ONLY -> localOnly;
                default -> true;
            };
        }
    }

    enum ModelSource {
        LOCAL,
        SPM_CLOUD,
        COMMUNITY_CLOUD
    }

    enum CloudView {
        RECENT,
        FAVORITES,
        MINE,
        PUBLIC,
        ALL
    }

    enum SecondaryPanel {
        NONE,
        SITES,
        CATEGORIES,
        IMPORT,
        LOCAL_FOLDERS,
        CLOUD_LOGIN,
        CLOUD_INSTANCE,
        CONFIRM
    }

    enum SettingGroup {
        GENERAL,
        RENDERING,
        PERFORMANCE,
        FORMATS,
        CACHE,
        DEVELOPER,
        MISC
    }

    Tab activeTab = Tab.MODEL;
    ModelSource modelSource = ModelSource.LOCAL;
    /** Empty string = default Local tab (built+custom+auth); non-empty = custom local folder id. */
    String selectedLocalFolderId = "";
    String selectedCloudInstanceId = "";
    int cloudTabOffset;
    final java.util.Set<String> closedCloudTabs = new java.util.LinkedHashSet<>();
    final List<String> cloudTabOrder = new ArrayList<>();
    CloudView cloudView = CloudView.ALL;
    ModelFilter modelFilter = ModelFilter.ALL;
    SettingGroup settingGroup = SettingGroup.GENERAL;
    String settingsPageId;
    int settingsNavigationScroll;
    final Map<String, Integer> settingsPageScrolls = new HashMap<>();
    SecondaryPanel secondaryPanel = SecondaryPanel.NONE;
    String modelSearchText = "";
    String cloudSearchText = "";
    String cloudCursor = "";
    String cloudLoadedKey = "";
    final List<CloudAssetSummary> cloudEntries = new ArrayList<>();
    final Map<String, CloudTabState> cloudTabs = new HashMap<>();
    boolean cloudLoaded;
    boolean cloudLoading;
    boolean cloudHasMore;
    int cloudScroll;
    com.micaftic.morpher.cloud.client.CloudCatalogCursorHistory cloudPages = new com.micaftic.morpher.cloud.client.CloudCatalogCursorHistory();
    int cloudBatchSize;

    record CloudTabState(CloudView view, String search, String cursor, String loadedKey,
                         List<CloudAssetSummary> entries, boolean loaded, boolean hasMore,
                         int scroll, ModelPickerLayout.Style style,
                         com.micaftic.morpher.cloud.client.CloudCatalogCursorHistory pages, int batchSize) { }

    List<CloudView> cloudViews() {
        return List.of(CloudView.ALL, CloudView.RECENT, CloudView.FAVORITES, CloudView.MINE, CloudView.PUBLIC);
    }

    String cloudCatalogScope() {
        return switch (cloudView) {
            case MINE -> "mine";
            case ALL -> "public";
            default -> "public";
        };
    }

    boolean cloudSearchRequired() {
        return false;
    }

    boolean canChangeCloudVisibility(boolean owned) {
        return modelSource != ModelSource.LOCAL && (cloudView == CloudView.MINE && owned);
    }

    void saveCloudTab() {
        if (selectedCloudInstanceId.isBlank()) return;
        cloudTabs.put(selectedCloudInstanceId, new CloudTabState(cloudView, cloudSearchText,
                cloudCursor, cloudLoadedKey, List.copyOf(cloudEntries), cloudLoaded, cloudHasMore, cloudScroll, pickerStyle, cloudPages, cloudBatchSize));
    }

    void restoreCloudTab(String instanceId) {
        CloudTabState saved = cloudTabs.get(instanceId);
        cloudView = saved == null
                ? CloudView.ALL
                : saved.view();
        cloudSearchText = saved == null ? "" : saved.search();
        cloudCursor = saved == null ? "" : saved.cursor();
        cloudLoadedKey = saved == null ? "" : saved.loadedKey();
        cloudEntries.clear();
        if (saved != null) cloudEntries.addAll(saved.entries());
        cloudLoaded = saved != null && saved.loaded();
        cloudHasMore = saved != null && saved.hasMore();
        cloudLoading = false;
        cloudPages = saved == null ? new com.micaftic.morpher.cloud.client.CloudCatalogCursorHistory() : saved.pages();
        cloudBatchSize = saved == null ? 0 : saved.batchSize();
        cloudScroll = saved == null || saved.style() != pickerStyle ? 0 : Math.max(0, saved.scroll());
    }
    String resourceSearchText = "";
    String siteEditText = "";
    String categoryEditText = "";
    String selectedModelId = "";
    String selectedTextureId = "";
    String currentPath = "";
    String selectedResourceUrl = "";
    String selectedTaskId = "";
    boolean multiSelectMode;
    boolean resourceMultiSelectMode;
    int modelScroll;
    int resourceScroll;
    int settingsScroll;
    int sitesScroll;
    int categoryScroll;
    boolean compactPreviewExpanded;
    /**
     * 模型选择页的展示偏好：AUTO 面积自适应 / CARDS 强制卡片 / LIST 强制文字网格。
     * {@code pickerStylePinned} 表示用户已显式切换过，之后不再被配置默认值覆盖。
     */
    ModelPickerLayout.Style pickerStyle = ModelPickerLayout.Style.AUTO;
    boolean pickerStylePinned;
    boolean resourceLoaded;
    boolean resourceLoading;
    int resourceRequestId;
    String status = "";

    /**
     * Developer-options read-only snapshot of every panel field, in a stable
     * order suitable for JSON serialisation. Never mutates anything.
     */
    java.util.Map<String, Object> devSnapshot() {
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("activeTab", activeTab.name());
        out.put("modelFilter", modelFilter.name());
        out.put("modelSource", modelSource.name());
        out.put("cloudView", cloudView.name());
        out.put("settingGroup", settingGroup.name());
        out.put("secondaryPanel", secondaryPanel.name());
        out.put("modelSearchText", modelSearchText);
        out.put("cloudSearchText", cloudSearchText);
        out.put("resourceSearchText", resourceSearchText);
        out.put("siteEditText", siteEditText);
        out.put("categoryEditText", categoryEditText);
        out.put("selectedModelId", selectedModelId);
        out.put("selectedTextureId", selectedTextureId);
        out.put("currentPath", currentPath);
        out.put("selectedResourceUrl", selectedResourceUrl);
        out.put("selectedTaskId", selectedTaskId);
        out.put("multiSelectMode", multiSelectMode);
        out.put("resourceMultiSelectMode", resourceMultiSelectMode);
        out.put("modelScroll", modelScroll);
        out.put("resourceScroll", resourceScroll);
        out.put("settingsScroll", settingsScroll);
        out.put("sitesScroll", sitesScroll);
        out.put("categoryScroll", categoryScroll);
        out.put("compactPreviewExpanded", compactPreviewExpanded);
        out.put("pickerStyle", pickerStyle.name());
        out.put("pickerStylePinned", pickerStylePinned);
        out.put("resourceLoaded", resourceLoaded);
        out.put("resourceLoading", resourceLoading);
        out.put("resourceRequestId", resourceRequestId);
        out.put("cloudLoaded", cloudLoaded);
        out.put("cloudLoading", cloudLoading);
        out.put("cloudHasMore", cloudHasMore);
        out.put("cloudScroll", cloudScroll);
        return out;
    }

    /**
     * Developer-options writeback. Validates every entry first and only then
     * applies the whole batch: a half-applied panel state would be worse than
     * none, so unknown keys and malformed values reject everything.
     *
     * secondaryPanel excludes CONFIRM: that panel needs a host callback and
     * would leave an empty modal behind.
     */
    boolean applyDevState(java.util.Map<String, String> in, java.util.List<String> errors) {
        for (java.util.Map.Entry<String, String> e : in.entrySet()) {
            String k = e.getKey();
            String v = e.getValue();
            switch (k) {
                case "activeTab" -> requireEnum(Tab.class, v, k, errors);
                case "modelFilter" -> requireEnum(ModelFilter.class, v, k, errors);
                case "modelSource" -> requireEnum(ModelSource.class, v, k, errors);
                case "cloudView" -> requireEnum(CloudView.class, v, k, errors);
                case "pickerStyle" -> requireEnum(ModelPickerLayout.Style.class, v, k, errors);
                case "settingGroup" -> requireEnum(SettingGroup.class, v, k, errors);
                case "secondaryPanel" -> {
                    requireEnum(SecondaryPanel.class, v, k, errors);
                    if ("CONFIRM".equalsIgnoreCase(v)) {
                        errors.add(k + "=CONFIRM (requires host context)");
                    }
                }
                case "multiSelectMode", "resourceMultiSelectMode", "compactPreviewExpanded",
                     "pickerStylePinned", "resourceLoaded", "resourceLoading" -> requireBool(v, k, errors);
                case "modelScroll", "resourceScroll", "settingsScroll", "sitesScroll",
                     "categoryScroll", "resourceRequestId" -> requireNonNegativeInt(v, k, errors);
                case "modelSearchText", "cloudSearchText", "resourceSearchText", "siteEditText", "categoryEditText",
                     "selectedModelId", "selectedTextureId", "currentPath", "selectedResourceUrl",
                     "selectedTaskId" -> {
                    // 自由文本：无需校验（应用时截断）
                }
                default -> errors.add(k + " (unknown field)");
            }
        }
        if (!errors.isEmpty()) {
            return false;
        }
        in.forEach((k, v) -> {
            switch (k) {
                case "activeTab" -> activeTab = Tab.valueOf(v.toUpperCase(java.util.Locale.ROOT));
                case "modelFilter" -> modelFilter = ModelFilter.valueOf(v.toUpperCase(java.util.Locale.ROOT));
                case "modelSource" -> modelSource = ModelSource.valueOf(v.toUpperCase(java.util.Locale.ROOT));
                case "cloudView" -> cloudView = CloudView.valueOf(v.toUpperCase(java.util.Locale.ROOT));
                case "settingGroup" -> {
                    settingGroup = SettingGroup.valueOf(v.toUpperCase(java.util.Locale.ROOT));
                    settingsPageId = null;
                }
                case "secondaryPanel" -> secondaryPanel = SecondaryPanel.valueOf(v.toUpperCase(java.util.Locale.ROOT));
                case "modelSearchText" -> modelSearchText = clampDev(v);
                case "cloudSearchText" -> cloudSearchText = clampDev(v);
                case "resourceSearchText" -> resourceSearchText = clampDev(v);
                case "siteEditText" -> siteEditText = clampDev(v);
                case "categoryEditText" -> categoryEditText = clampDev(v);
                case "selectedModelId" -> selectedModelId = clampDev(v);
                case "selectedTextureId" -> selectedTextureId = clampDev(v);
                case "currentPath" -> currentPath = clampDev(v);
                case "selectedResourceUrl" -> selectedResourceUrl = clampDev(v);
                case "selectedTaskId" -> selectedTaskId = clampDev(v);
                case "multiSelectMode" -> multiSelectMode = Boolean.parseBoolean(v);
                case "resourceMultiSelectMode" -> resourceMultiSelectMode = Boolean.parseBoolean(v);
                case "compactPreviewExpanded" -> compactPreviewExpanded = Boolean.parseBoolean(v);
                case "pickerStyle" -> pickerStyle = ModelPickerLayout.Style.valueOf(v.toUpperCase(java.util.Locale.ROOT));
                case "pickerStylePinned" -> pickerStylePinned = Boolean.parseBoolean(v);
                case "resourceLoaded" -> resourceLoaded = Boolean.parseBoolean(v);
                case "resourceLoading" -> resourceLoading = Boolean.parseBoolean(v);
                case "modelScroll" -> modelScroll = Integer.parseInt(v);
                case "resourceScroll" -> resourceScroll = Integer.parseInt(v);
                case "settingsScroll" -> settingsScroll = Integer.parseInt(v);
                case "sitesScroll" -> sitesScroll = Integer.parseInt(v);
                case "categoryScroll" -> categoryScroll = Integer.parseInt(v);
                case "resourceRequestId" -> resourceRequestId = Integer.parseInt(v);
                default -> {
                    // 前面已拒绝未知键，这里不可达
                }
            }
        });
        return true;
    }

    private static String clampDev(String v) {
        return v.length() > 256 ? v.substring(0, 256) : v;
    }

    private static boolean requireBool(String v, String key, java.util.List<String> errors) {
        if (!"true".equals(v) && !"false".equals(v)) {
            errors.add(key + "=" + v + " (expected true/false)");
            return false;
        }
        return true;
    }

    private static boolean requireNonNegativeInt(String v, String key, java.util.List<String> errors) {
        try {
            if (Integer.parseInt(v) < 0) {
                errors.add(key + "=" + v + " (expected >= 0)");
                return false;
            }
        } catch (NumberFormatException ex) {
            errors.add(key + "=" + v + " (expected integer)");
            return false;
        }
        return true;
    }

    private static <E extends Enum<E>> boolean requireEnum(Class<E> type, String v, String key,
                                                          java.util.List<String> errors) {
        try {
            Enum.valueOf(type, v.toUpperCase(java.util.Locale.ROOT));
            return true;
        } catch (IllegalArgumentException ex) {
            errors.add(key + "=" + v + " (not a valid value)");
            return false;
        }
    }
}
