package me.noramibu.itemeditor.service;

import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.component.TooltipDisplay;

final class FlagsPreviewApplier extends AbstractPreviewApplierSupport implements ItemPreviewApplier {

    @Override
    public void apply(ItemPreviewApplyContext context) {
        var state = context.state();
        var baseline = context.baselineState();
        if (state.splitTooltipLines.equals(baseline.splitTooltipLines) && state.hideTooltip == baseline.hideTooltip
                && state.hiddenTooltipComponents.equals(baseline.hiddenTooltipComponents)) {
            this.restoreOriginalComponent(context.originalStack(), context.previewStack(), DataComponents.TOOLTIP_DISPLAY);
            return;
        }

        var hiddenComponents = new ReferenceLinkedOpenHashSet<DataComponentType<?>>();
        for (String hiddenId : state.hiddenTooltipComponents) {
            Identifier identifier = Identifier.tryParse(hiddenId);
            if (identifier == null) {
                context.messages().add(ValidationMessage.error(ItemEditorText.str("preview.validation.hidden_component_id", hiddenId)));
                continue;
            }

            var componentType = BuiltInRegistries.DATA_COMPONENT_TYPE.getOptional(identifier).orElse(null);
            if (componentType == null) {
                context.messages().add(ValidationMessage.error(ItemEditorText.str("preview.validation.hidden_component_unknown", hiddenId)));
                continue;
            }
            hiddenComponents.add(componentType);
        }
        var prototype = context.previewStack().getPrototype().getOrDefault(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.DEFAULT);
        boolean unset = state.splitTooltipLines.isBlank();
        boolean splitLines = unset ? prototype.splitLines() : Boolean.parseBoolean(state.splitTooltipLines);
        TooltipDisplay tooltipDisplay = new TooltipDisplay(splitLines, state.hideTooltip, hiddenComponents);
        this.setOrClearComponent(context.previewStack(), DataComponents.TOOLTIP_DISPLAY, tooltipDisplay, unset && tooltipDisplay.equals(prototype));
    }
}
