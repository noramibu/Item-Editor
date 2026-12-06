package me.noramibu.itemeditor.service;

import java.util.ArrayList;
import java.util.List;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.TextComponentUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.component.ItemLore;

final class DisplayPreviewApplier extends AbstractPreviewApplierSupport implements ItemPreviewApplier {

    @Override
    public void apply(ItemPreviewApplyContext context) {
        ItemLore originalLore = context.originalStack().get(DataComponents.LORE);
        List<Component> originalLines = originalLore == null ? List.of() : originalLore.lines();
        List<ItemEditorState.LoreLineDraft> drafts = context.state().loreLines;
        if (drafts.isEmpty()) {
            if (originalLines.isEmpty()) {
                this.restoreOriginalComponent(context.originalStack(), context.previewStack(), DataComponents.LORE);
            } else {
                this.clearToPrototype(context.previewStack(), DataComponents.LORE);
            }
            return;
        }

        List<Component> updated = drafts.size() == originalLines.size() ? null : new ArrayList<>(drafts.size());
        List<ValidationMessage> lineMessages = new ArrayList<>();
        for (int index = 0; index < drafts.size(); index++) {
            ItemEditorState.LoreLineDraft line = drafts.get(index);
            Component original = index < originalLines.size() ? originalLines.get(index) : null;
            Component retained = line.originalComponent;
            lineMessages.clear();
            Component parsed = TextComponentUtil.parseStyledLine(line.rawText, line.style, lineMessages);
            boolean sameSource = retained != null && retained.equals(original);
            boolean matchesOriginal = original != null && TextComponentUtil.sameVisibleContent(parsed, original);

            if (updated == null) {
                if (matchesOriginal && (retained == null || sameSource)) {
                    continue;
                }
                updated = new ArrayList<>(drafts.size());
                for (int previous = 0; previous < index; previous++) {
                    Component previousRetained = drafts.get(previous).originalComponent;
                    updated.add(previousRetained == null ? originalLines.get(previous) : previousRetained.copy());
                }
            }

            if (retained != null && (sameSource ? matchesOriginal : TextComponentUtil.sameVisibleContent(parsed, retained))) {
                updated.add(retained.copy());
            } else if (matchesOriginal) {
                updated.add(original);
            } else {
                updated.add(TextComponentUtil.compactItemDisplayEdit(retained, parsed, true));
                context.messages().addAll(lineMessages);
            }
        }

        if (updated == null) {
            this.restoreOriginalComponent(context.originalStack(), context.previewStack(), DataComponents.LORE);
        } else {
            context.previewStack().set(DataComponents.LORE, new ItemLore(updated));
        }
    }

}
