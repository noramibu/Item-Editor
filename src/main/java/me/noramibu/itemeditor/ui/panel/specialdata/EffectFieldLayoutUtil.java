package me.noramibu.itemeditor.ui.panel.specialdata;

import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.ParentUIComponent;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.UIComponent;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import me.noramibu.itemeditor.editor.ItemEditorState.PotionEffectDraft;
import me.noramibu.itemeditor.ui.component.PickerFieldFactory;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

final class EffectFieldLayoutUtil {

    private EffectFieldLayoutUtil() {}

    static void bindRestores(SpecialDataPanelContext context, UIComponent component, PotionEffectDraft draft) {
        if (component instanceof ParentUIComponent parent) {
            for (UIComponent child : parent.children()) {
                if (child instanceof LabelComponent label && bindRestore(context, component, label.text(), draft)) return;
            }
            parent.children().forEach(child -> bindRestores(context, child, draft));
        } else if (component instanceof AbstractWidget widget) {
            bindRestore(context, component, widget.getMessage(), draft);
        }
    }

    private static boolean bindRestore(SpecialDataPanelContext context, UIComponent component, Component label, PotionEffectDraft draft) {
        if (!(label.getContents() instanceof TranslatableContents text)) return false;
        RestoreField<?> field = RESTORE_FIELDS.get(text.getKey());
        return field != null && field.bind(context, component, label, draft);
    }

    private static final Map<String, RestoreField<?>> RESTORE_FIELDS = Map.ofEntries(
            restoreField("effect_id", value -> value.effectId, (value, original) -> value.effectId = original),
            restoreField("duration", value -> value.duration, (value, original) -> value.duration = original),
            restoreField("amplifier", value -> value.amplifier, (value, original) -> value.amplifier = original),
            restoreField("ambient", value -> value.ambient, (value, original) -> value.ambient = original),
            restoreField("visible", value -> value.visible, (value, original) -> value.visible = original),
            restoreField("show_icon", value -> value.showIcon, (value, original) -> value.showIcon = original));

    private static <T> Map.Entry<String, RestoreField<?>> restoreField(String key, Function<PotionEffectDraft, T> read,
            BiConsumer<PotionEffectDraft, T> write) {
        return Map.entry("itemeditor.special.potion." + key, new RestoreField<>(read, write));
    }

    private record RestoreField<T>(Function<PotionEffectDraft, T> read, BiConsumer<PotionEffectDraft, T> write) {
        boolean bind(SpecialDataPanelContext context, UIComponent component, Component label, PotionEffectDraft draft) {
            T original = read.apply(draft.original == null ? new PotionEffectDraft() : draft.original);
            UiFactory.bindEntryField(component,
                    new UiFactory.EntryField(label, () -> read.apply(draft), original, () -> context.mutateRefresh(() -> write.accept(draft, original))));
            return true;
        }
    }

    static FlowLayout buildEffectFields(SpecialDataPanelContext context, List<String> effectIds, String effectId, Consumer<String> setEffectId, String duration,
            Consumer<String> setDuration, String amplifier, Consumer<String> setAmplifier) {
        FlowLayout fields = UiFactory.column();
        fields.child(PickerFieldFactory.searchableField(context, Field.EFFECT_ID.text(), Component.empty(),
                PickerFieldFactory.selectedOrFallback(effectId, ItemEditorText.tr("special.potion.select_effect")), -1, Field.EFFECT_ID.text().getString(), "",
                effectIds, Function.identity(), setEffectId));
        fields.child(numberField(Field.DURATION.text(), duration, setDuration));
        if (amplifier != null && setAmplifier != null) {
            fields.child(numberField(Field.AMPLIFIER.text(), amplifier, setAmplifier));
        }
        return fields;
    }

    static FlowLayout numberField(Component label, String value, Consumer<String> setter) {
        return UiFactory.field(label, Component.empty(), UiFactory.textBox(value, setter).horizontalSizing(Sizing.fill(100)));
    }

    enum Field implements SpecialDataSearch.Field {
        EFFECT_ID("special.potion.effect_id"), DURATION("special.potion.duration"), AMPLIFIER("special.potion.amplifier");

        private final String key;

        Field(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }
}
