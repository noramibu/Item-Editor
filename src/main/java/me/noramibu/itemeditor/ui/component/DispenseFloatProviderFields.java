package me.noramibu.itemeditor.ui.component;

import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.valueproviders.FloatProviders;

final class DispenseFloatProviderFields {
    private static final String LABEL_PREFIX = "special.behavior.dispense_provider.";

    private DispenseFloatProviderFields() {}

    static FlowLayout create(Component label, Tag value, Consumer<Tag> onChange) {
        FlowLayout section = UiFactory.column();
        section.child(UiFactory.title(label));
        FlowLayout fields = UiFactory.column();
        var drafts = new EnumMap<Mode, Map<String, String>>(Mode.class);
        Mode initialMode = Mode.from(value);
        if (initialMode != null) {
            drafts.put(initialMode, initialMode.draft(value));
        }

        var buttons = new EnumMap<Mode, ButtonComponent>(Mode.class);
        for (Mode mode : Mode.values()) {
            buttons.put(mode, UiFactory.button(ItemEditorText.tr(LABEL_PREFIX + mode.id), UiFactory.ButtonTextPreset.COMPACT, ignored -> {
                buttons.forEach((choice, button) -> button.active(choice != mode));
                var draft = drafts.computeIfAbsent(mode, choice -> choice.draft(null));
                renderFields(fields, mode, draft, onChange);
                onChange.accept(mode.encode(draft));
            }));
        }
        section.child(UiFactory.actionButtonRow(true, buttons.values().toArray(ButtonComponent[]::new)));
        section.child(fields);
        if (initialMode == null && value != null) {
            String type = value instanceof CompoundTag tag ? tag.getStringOr("type", "") : "";
            fields.child(UiFactory.muted(type.isBlank() ? value.getType().getPrettyName() : type));
        } else {
            Mode mode = initialMode == null ? Mode.CONSTANT : initialMode;
            buttons.get(mode).active(false);
            renderFields(fields, mode, drafts.computeIfAbsent(mode, choice -> choice.draft(null)), onChange);
        }
        return section;
    }

    private static void renderFields(FlowLayout fields, Mode mode, Map<String, String> draft, Consumer<Tag> onChange) {
        fields.clearChildren();
        var inputs = new ArrayList<FlowLayout>(mode.parameters.size());
        for (Parameter parameter : mode.parameters) {
            Component label = ItemEditorText.tr(parameter.key().equals("value") ? "changes.value" : LABEL_PREFIX + parameter.key());
            var input = UiFactory.textBox(draft.get(parameter.key()), text -> {
                draft.put(parameter.key(), text);
                onChange.accept(mode.encode(draft));
            });
            inputs.add(CompactFieldLayout.compactField(label, input, UiFactory.scaledPixels(145)));
        }
        fields.child(new CompactFieldLayout(inputs, UiFactory.scaledPixels(125)));
    }

    private record Parameter(String key, float defaultValue) {}

    private enum Mode {
        CONSTANT("constant", new Parameter("value", 1)), UNIFORM("uniform", new Parameter("min_inclusive", 0.8F),
                new Parameter("max_exclusive", 1.2F)), CLAMPED_NORMAL("clamped_normal", new Parameter("mean", 1), new Parameter("deviation", 0.1F),
                        new Parameter("min", 0.8F), new Parameter("max", 1.2F)), TRAPEZOID("trapezoid", new Parameter("min", 0.8F), new Parameter("max", 1.2F),
                                new Parameter("plateau", 0.1F));

        private final String id;
        private final List<Parameter> parameters;

        Mode(String id, Parameter... parameters) {
            this.id = id;
            this.parameters = List.of(parameters);
        }

        static Mode from(Tag value) {
            if (value instanceof NumericTag) return CONSTANT;
            if (!(value instanceof CompoundTag tag)) return null;
            Identifier id = Identifier.tryParse(tag.getStringOr("type", ""));
            for (Mode mode : values()) {
                if (Identifier.withDefaultNamespace(mode.id).equals(id)) return mode;
            }
            return null;
        }

        Map<String, String> draft(Tag value) {
            var draft = new HashMap<String, String>();
            for (Parameter parameter : this.parameters) {
                float current = parameter.defaultValue();
                if (value instanceof CompoundTag tag) {
                    current = tag.getFloatOr(parameter.key(), current);
                } else if (value instanceof NumericTag number) {
                    current = number.floatValue();
                }
                draft.put(parameter.key(), Float.toString(current));
            }
            return draft;
        }

        Tag encode(Map<String, String> draft) {
            var tag = new CompoundTag();
            tag.putString("type", Identifier.withDefaultNamespace(this.id).toString());
            for (Parameter parameter : this.parameters) {
                float value;
                try {
                    value = Float.parseFloat(draft.get(parameter.key()).trim());
                } catch (NumberFormatException exception) {
                    return null;
                }
                if (!Float.isFinite(value)) return null;
                tag.putFloat(parameter.key(), value);
            }
            Tag encoded = this == CONSTANT ? FloatTag.valueOf(tag.getFloatOr("value", 1)) : tag;
            return FloatProviders.CODEC.parse(NbtOps.INSTANCE, encoded).isSuccess() ? encoded : null;
        }
    }
}
