package me.noramibu.itemeditor.ui.panel.specialdata;

import io.wispforest.owo.ui.container.FlowLayout;
import java.util.List;
import me.noramibu.itemeditor.editor.EditorCategory;
import me.noramibu.itemeditor.ui.component.CompactFieldLayout;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.MachineDataFields;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

public final class MachineSpecialDataSection {
    private MachineSpecialDataSection() {}

    public static boolean supports(ItemStack stack) {
        return MachineDataFields.machine(stack) != null;
    }

    public static List<EditorSearchDialog.Target> searchTargets(SpecialDataPanelContext context) {
        var machine = MachineDataFields.machine(context.originalStack());
        if (machine == null) return List.of();
        return SpecialDataSearch.targets(context, EditorCategory.SPECIAL_DATA, machine.titleKey(), "machine-data", () -> {},
                machine.fields().stream().map(field -> (SpecialDataSearch.Field) field::labelKey).toArray(SpecialDataSearch.Field[]::new));
    }

    public static FlowLayout build(SpecialDataPanelContext context) {
        var machine = MachineDataFields.machine(context.originalStack());
        FlowLayout section = UiFactory.section(ItemEditorText.tr(machine.titleKey()), Component.empty());
        section.id("machine-data");
        section.child(new CompactFieldLayout(
                machine.fields().stream().map(field -> context.boundTextField(field.labelKey(), CompactFieldLayout.Width.NUMERIC.pixels())).toList(),
                UiFactory.scaledPixels(180)));
        return section;
    }
}
