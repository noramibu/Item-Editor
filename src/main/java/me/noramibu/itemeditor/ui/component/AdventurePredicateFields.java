package me.noramibu.itemeditor.ui.component;

import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Sizing;
import java.util.ArrayList;
import java.util.List;
import me.noramibu.itemeditor.ui.panel.PanelBindings;
import me.noramibu.itemeditor.ui.screen.ItemEditorScreen;
import me.noramibu.itemeditor.util.AdventurePredicateUtil;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;

public final class AdventurePredicateFields {
    private AdventurePredicateFields() {}

    public static void appendTo(FlowLayout row, ItemEditorScreen screen, CompoundTag entry) {
        AdventurePredicateUtil.properties(entry, screen.session().registryAccess()).forEach((name, allowed) -> {
            CompoundTag state = entry.getCompoundOrEmpty("state");
            Tag stored = state.get(name);
            String current = stored instanceof StringTag string ? string.value() : stored == null ? "" : stored.toString();
            List<String> choices = new ArrayList<>();
            choices.add("");
            choices.addAll(allowed);
            if (!current.isEmpty() && !choices.contains(current)) choices.add(current);
            Component valueLabel = current.isEmpty() ? ItemEditorText.tr("common.unset") : Component.literal(current);
            var button = UiFactory.fixedWidthButton(valueLabel, UiFactory.ButtonTextPreset.STANDARD,
                    Math.clamp(Minecraft.getInstance().font.width(valueLabel) + UiFactory.scaledPixels(18), UiFactory.scaledPixels(24),
                            UiFactory.scaledPixels(120)),
                    ignored -> screen.openSearchablePickerDialog(name, choices, value -> value.isEmpty() ? ItemEditorText.str("common.unset") : value,
                            value -> {
                                if (!value.equals(current)) PanelBindings.mutateRefresh(screen, () -> AdventurePredicateUtil.setProperty(entry, name, value));
                            }));
            int preferredWidth = Minecraft.getInstance().font.width(name) + button.horizontalSizing().get().value
                    + Math.max(1, UiFactory.scaleProfile().tightSpacing());
            FlowLayout field = new FieldActionLayout(UiFactory.muted(Component.literal(name)), button, 32, button.horizontalSizing().get().value);
            field.horizontalSizing(Sizing.fixed(preferredWidth));
            row.child(field);
        });
    }
}
