package me.noramibu.itemeditor.ui.component;

import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Sizing;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import me.noramibu.itemeditor.ui.panel.specialdata.SpecialDataPanelContext;
import me.noramibu.itemeditor.util.IdFieldNormalizer;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.network.chat.Component;

public final class PickerFieldFactory {
    private static final int MIN_TEXT_INPUT_WIDTH = 160;

    private PickerFieldFactory() {}

    public static <E extends Enum<E>> FlowLayout enumField(SpecialDataPanelContext context, Component label, String current, E[] values,
            Consumer<String> setter) {
        ButtonComponent selector = UiFactory.button(selectedOrFallback(current, ItemEditorText.tr("special.advanced.select")),
                UiFactory.ButtonTextPreset.STANDARD,
                anchor -> context.openClearableDropdown(anchor, ItemEditorText.tr("common.none"), () -> context.mutateRefresh(() -> setter.accept("")),
                        List.of(values), Enum::name, value -> context.mutateRefresh(() -> setter.accept(value.name()))));
        return CompactFieldLayout.selectorRow(label, selector);
    }

    public static <T> FlowLayout dropdownField(SpecialDataPanelContext context, Component label, Component helpText, Component buttonText, int buttonWidth,
            List<T> values, Function<T, String> labelMapper, Consumer<T> onSelected) {
        ButtonComponent selector = UiFactory.button(buttonText, UiFactory.ButtonTextPreset.STANDARD,
                button -> context.openDropdown(button, values, labelMapper, onSelected));
        FlowLayout field = CompactFieldLayout.selectorRow(label, selector, false, buttonWidth);
        if (!helpText.getString().isBlank()) field.child(UiFactory.muted(helpText));
        return field;
    }

    public static FlowLayout searchableField(SpecialDataPanelContext context, Component label, Component helpText, Component buttonText, int buttonWidth,
            String pickerTitle, String pickerBody, List<String> values, Function<String, String> labelMapper, Consumer<String> onSelected) {
        int effectiveButtonWidth = boundedButtonWidth(context, buttonWidth);
        return UiFactory.field(label, helpText, UiFactory.pickerButton(buttonText, effectiveButtonWidth,
                button -> context.openSearchablePicker(pickerTitle, pickerBody, values, labelMapper, onSelected)));
    }

    public static FlowLayout searchableTextField(SpecialDataPanelContext context, Component label, String value, Consumer<String> setter, int pickButtonWidth,
            String pickerTitle, String pickerBody, List<String> values, Function<String, String> labelMapper, Consumer<String> onSelected,
            ButtonComponent... extraActions) {
        ButtonComponent pick = UiFactory.button(ItemEditorText.tr("common.pick"), UiFactory.ButtonTextPreset.STANDARD,
                button -> context.openSearchablePicker(pickerTitle, pickerBody, values, labelMapper, onSelected));
        List<ButtonComponent> actions = Stream.concat(Stream.of(pick), Stream.of(extraActions)).filter(Objects::nonNull).toList();
        return textFieldWithActions(context, label, value, setter, pickButtonWidth, actions.toArray(ButtonComponent[]::new));
    }

    public static FlowLayout textFieldWithActions(SpecialDataPanelContext context, Component label, String value, Consumer<String> setter, int buttonWidth,
            ButtonComponent... suppliedActions) {
        List<ButtonComponent> actions = Arrays.stream(suppliedActions).filter(Objects::nonNull).toList();
        var input = UiFactory.textBox(value, context.bindText(setter));
        if (actions.isEmpty()) return UiFactory.field(label, Component.empty(), input);
        int actionWidth = Math.max(Math.max(1, buttonWidth), actions.stream().filter(action -> action.horizontalSizing().get().method == Sizing.Method.FIXED)
                .mapToInt(action -> action.horizontalSizing().get().value).max().orElse(1));
        actions.forEach(action -> action.horizontalSizing(Sizing.fixed(actionWidth)));
        int gap = Math.max(1, UiFactory.scaleProfile().tightSpacing());
        FlowLayout row = new FieldActionLayout(input, UiFactory.actionButtonRow(actions.toArray(ButtonComponent[]::new)), MIN_TEXT_INPUT_WIDTH,
                actionWidth * actions.size() + gap * (actions.size() - 1));
        return UiFactory.field(label, Component.empty(), row);
    }

    public static ButtonComponent clearableIdButton(SpecialDataPanelContext context, String current, List<String> entries, Consumer<String> setter) {
        return clearableValueButton(context, current, entries, Function.identity(), Function.identity(), IdFieldNormalizer::normalize, setter,
                UiFactory.ButtonTextPreset.STANDARD);
    }

    public static <T> ButtonComponent clearableValueButton(SpecialDataPanelContext context, String current, List<T> entries, Function<T, String> value,
            Function<T, String> label, UnaryOperator<String> normalize, Consumer<String> setter, UiFactory.ButtonTextPreset preset) {
        Component selected = current.isBlank()
                ? ItemEditorText.tr("common.unset")
                : Component.literal(entries.stream().filter(entry -> value.apply(entry).equals(current)).map(label).findFirst().orElse(current));
        return UiFactory.button(selected.copy().withColor(current.isBlank() ? 0xAAAAAA : 0x55FFFF), preset,
                anchor -> context.openClearableDropdown(anchor, ItemEditorText.tr("common.unset"), () -> context.mutateRefresh(() -> setter.accept("")),
                        entries, label, entry -> context.mutateRefresh(() -> setter.accept(normalize.apply(value.apply(entry))))));
    }

    public static Component selectedOrFallback(String value, Component fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return Component.literal(value);
    }

    public static FlowLayout holderSetField(SpecialDataPanelContext context, Component label, Supplier<String> current, Consumer<String> setter,
            List<String> choices) {
        return searchableTextField(context, label, current.get(), setter, CompactFieldLayout.Width.FIXED_PICK.pixels(), label.getString(), "", choices,
                Function.identity(), selected -> context.mutateRefresh(() -> setter.accept(appendHolderSetValue(current.get(), selected))));
    }

    static String appendHolderSetValue(String current, String selected) {
        if (selected.startsWith("#") || current.trim().startsWith("#")) return selected;
        return Stream.concat(Arrays.stream(current.split("[,\\r\\n]+")), Stream.of(selected)).map(IdFieldNormalizer::normalize)
                .filter(value -> !value.isEmpty()).map(value -> {
                    var id = IdFieldNormalizer.parse(value);
                    return id == null ? value : id.toString();
                }).distinct().collect(java.util.stream.Collectors.joining(", "));
    }

    private static int boundedButtonWidth(SpecialDataPanelContext context, int requestedButtonWidth) {
        int panelWidth = context.panelWidthHint();
        if (panelWidth < requestedButtonWidth + UiFactory.scaleProfile().padding() * 2) {
            return -1;
        }
        return Math.min(panelWidth, requestedButtonWidth);
    }
}
