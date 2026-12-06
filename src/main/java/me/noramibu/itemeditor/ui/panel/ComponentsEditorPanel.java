package me.noramibu.itemeditor.ui.panel;

import io.wispforest.owo.ui.core.UIComponent;
import java.util.List;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.ui.panel.SectionedEditorPanel.Section;
import me.noramibu.itemeditor.ui.panel.specialdata.AdvancedItemSpecialDataSection;
import me.noramibu.itemeditor.ui.panel.specialdata.EquippableSpecialDataSection;
import me.noramibu.itemeditor.ui.panel.specialdata.ItemBehaviorSpecialDataSection;
import me.noramibu.itemeditor.ui.panel.specialdata.MiscSpecialDataSections;
import me.noramibu.itemeditor.ui.panel.specialdata.RegistrySpecialDataSection;
import me.noramibu.itemeditor.ui.panel.specialdata.SpecialDataPanelContext;
import me.noramibu.itemeditor.ui.panel.specialdata.SulfurCubeContentSpecialDataSection;
import me.noramibu.itemeditor.ui.screen.ItemEditorScreen;
import me.noramibu.itemeditor.util.ItemEditorText;

public final class ComponentsEditorPanel implements EditorPanel {
    private static final Section NAMING = Section.always(AdvancedItemSpecialDataSection::buildComponentTweakNamingSection,
            AdvancedItemSpecialDataSection::searchNamingTargets);
    private static final Section REGISTRY = Section.always(RegistrySpecialDataSection::build, RegistrySpecialDataSection::searchTargets);
    private static final Section EQUIPPABLE = Section.always(EquippableSpecialDataSection::build, EquippableSpecialDataSection::searchTargets);
    private static final Section FOOD = Section.always(AdvancedItemSpecialDataSection::buildFoodConsumable, AdvancedItemSpecialDataSection::searchFoodTargets);
    private static final Section FUELS = Section.always(ItemBehaviorSpecialDataSection::buildFuels, ItemBehaviorSpecialDataSection::searchFuelTargets);
    private static final Section ITEM_BEHAVIOR = Section.always(ItemBehaviorSpecialDataSection::buildItemBehavior,
            ItemBehaviorSpecialDataSection::searchItemTargets);
    private static final Section MOB_VISIBILITY = Section.always(ItemBehaviorSpecialDataSection::buildMobVisibility,
            ItemBehaviorSpecialDataSection::searchMobTargets);
    private static final Section BLOCK_STATE = new Section(AdvancedItemSpecialDataSection::supportsBlockState, AdvancedItemSpecialDataSection::buildBlockState,
            AdvancedItemSpecialDataSection::searchBlockStateTargets);
    private static final Section DYE = new Section(MiscSpecialDataSections::supportsDye, MiscSpecialDataSections::buildDye,
            MiscSpecialDataSections::searchDyeTargets);
    private static final Section CROSSBOW = new Section(AdvancedItemSpecialDataSection::supportsCrossbow, AdvancedItemSpecialDataSection::buildCrossbow,
            AdvancedItemSpecialDataSection::searchCrossbowTargets);
    private static final Section MAP = new Section(MiscSpecialDataSections::supportsMap, MiscSpecialDataSections::buildMap,
            MiscSpecialDataSections::searchMapTargets);
    private static final Section MAP_ADVANCED = new Section(AdvancedItemSpecialDataSection::supportsMapAdvanced,
            AdvancedItemSpecialDataSection::buildMapAdvanced, AdvancedItemSpecialDataSection::searchMapAdvancedTargets);
    private static final Section CONTAINER_METADATA = new Section(AdvancedItemSpecialDataSection::supportsContainerMetadata,
            AdvancedItemSpecialDataSection::buildContainerMetadata, AdvancedItemSpecialDataSection::searchContainerMetadataTargets);
    private static final Section SULFUR = Section.always(SulfurCubeContentSpecialDataSection::build, SulfurCubeContentSpecialDataSection::searchTargets);
    private static final Section CUSTOM_DATA = Section.always(AdvancedItemSpecialDataSection::buildCustomData,
            AdvancedItemSpecialDataSection::searchCustomDataTargets);

    private static final List<Section> PANEL_ORDER = List.of(NAMING, REGISTRY, EQUIPPABLE, FOOD, FUELS, ITEM_BEHAVIOR, MOB_VISIBILITY, BLOCK_STATE, DYE,
            CROSSBOW, MAP, MAP_ADVANCED, CONTAINER_METADATA, SULFUR, CUSTOM_DATA);
    private static final List<Section> SEARCH_ORDER = List.of(NAMING, FOOD, CUSTOM_DATA, BLOCK_STATE, CONTAINER_METADATA, CROSSBOW, MAP_ADVANCED, FUELS,
            ITEM_BEHAVIOR, MOB_VISIBILITY, REGISTRY, SULFUR, EQUIPPABLE, DYE, MAP);

    private final SpecialDataPanelContext context;

    public ComponentsEditorPanel(ItemEditorScreen screen) {
        this.context = new SpecialDataPanelContext(screen);
    }

    @Override
    public List<EditorSearchDialog.Target> searchTargets() {
        return SectionedEditorPanel.searchTargets(SEARCH_ORDER, context);
    }

    @Override
    public UIComponent build() {
        return SectionedEditorPanel.build(PANEL_ORDER, context, ItemEditorText.tr("category.components.empty"));
    }
}
