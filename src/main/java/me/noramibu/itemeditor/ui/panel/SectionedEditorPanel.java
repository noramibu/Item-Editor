package me.noramibu.itemeditor.ui.panel;

import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.UIComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.ui.panel.specialdata.SpecialDataPanelContext;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

final class SectionedEditorPanel {

    private SectionedEditorPanel() {}

    static UIComponent build(List<Section> sections, SpecialDataPanelContext context, Component emptyMessage) {
        FlowLayout root = UiFactory.column();
        append(root, sections, context);
        if (root.children().isEmpty()) {
            UiFactory.appendFillChild(root, UiFactory.muted(emptyMessage, context.panelWidthHint()));
        }
        return root;
    }

    static void append(FlowLayout root, List<Section> sections, SpecialDataPanelContext context) {
        for (var section : visibleSections(sections, context.originalStack())) {
            UiFactory.appendFillChild(root, section.build().apply(context));
        }
    }

    static List<EditorSearchDialog.Target> searchTargets(List<Section> sections, SpecialDataPanelContext context) {
        var targets = new ArrayList<EditorSearchDialog.Target>();
        for (var section : visibleSections(sections, context.originalStack())) {
            targets.addAll(section.search().apply(context));
        }
        return List.copyOf(targets);
    }

    static List<Section> visibleSections(List<Section> sections, ItemStack stack) {
        return sections.stream().filter(section -> section.supports().test(stack)).toList();
    }

    record Section(Predicate<ItemStack> supports, Function<SpecialDataPanelContext, UIComponent> build,
            Function<SpecialDataPanelContext, List<EditorSearchDialog.Target>> search) {
        static Section always(Function<SpecialDataPanelContext, UIComponent> build, Function<SpecialDataPanelContext, List<EditorSearchDialog.Target>> search) {
            return new Section(stack -> true, build, search);
        }
    }
}
