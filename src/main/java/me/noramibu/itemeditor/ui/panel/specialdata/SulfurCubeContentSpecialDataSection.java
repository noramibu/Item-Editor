package me.noramibu.itemeditor.ui.panel.specialdata;

import io.wispforest.owo.ui.container.FlowLayout;
import java.util.ArrayList;
import java.util.List;
import me.noramibu.itemeditor.editor.EditorCategory;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.network.chat.Component;

public final class SulfurCubeContentSpecialDataSection {
    private SulfurCubeContentSpecialDataSection() {}

    public static List<EditorSearchDialog.Target> searchTargets(SpecialDataPanelContext context) {
        Runnable expand = () -> context.special().uiSulfurCubeContentCollapsed = false;
        var targets = new ArrayList<>(SpecialDataSearch.targets(context, EditorCategory.COMPONENTS, "special.sulfur_cube.title", "component-sulfur", expand,
                () -> "special.sulfur_cube.content"));
        var stack = AdvancedItemSpecialDataSection.decodeItemStackTemplate(context, context.special().sulfurCubeContentTemplateSnbt);
        targets.addAll(context.itemActionSearchTargets(EditorCategory.COMPONENTS, List.of(ItemEditorText.str("special.sulfur_cube.title")), "component-sulfur",
                expand, stack));
        return targets;
    }

    public static FlowLayout build(SpecialDataPanelContext context) {
        var state = context.special();
        FlowLayout section = AdvancedItemSpecialDataSection.collapsibleCard(context, ItemEditorText.tr("special.sulfur_cube.title"),
                state.uiSulfurCubeContentCollapsed, value -> state.uiSulfurCubeContentCollapsed = value,
                () -> state.sulfurCubeContentTemplateSnbt.isBlank() ? Component.empty() : ItemEditorText.tr("special.sulfur_cube.configured"), () -> {
                    var row = context.itemRow(() -> AdvancedItemSpecialDataSection.decodeItemStackTemplate(context, state.sulfurCubeContentTemplateSnbt),
                            stack -> state.sulfurCubeContentTemplateSnbt = AdvancedItemSpecialDataSection.encodeItemStackTemplate(context, stack),
                            () -> state.sulfurCubeContentTemplateSnbt = "", ItemEditorText.tr("special.sulfur_cube.content"));
                    return UiFactory.field(ItemEditorText.tr("special.sulfur_cube.content"), Component.empty(), row);
                });
        section.id("component-sulfur");
        return section;
    }
}
