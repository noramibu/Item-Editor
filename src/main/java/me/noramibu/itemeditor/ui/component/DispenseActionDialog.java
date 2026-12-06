package me.noramibu.itemeditor.ui.component;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.container.ScrollContainer;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.UIComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import me.noramibu.itemeditor.ui.util.ScrollStateUtil;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.RegistryUtil;
import me.noramibu.itemeditor.util.ValidationUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.dispenser.DispenseBehavior;
import net.minecraft.core.dispenser.ShootProjectileDispenseBehavior;
import net.minecraft.core.dispenser.TransformBlockDispenseBehavior;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;

public final class DispenseActionDialog {
    private static final String PREFIX = "special.behavior.dispense_";

    private final RegistryAccess registries;
    private final List<DispenseBehavior> original;
    private final List<DispenseBehavior> actions;
    private final boolean missing;
    private final BiConsumer<Supplier<FlowLayout>, Runnable> show;
    private final Consumer<List<DispenseBehavior>> save;
    private final Runnable close;
    private double listScroll;

    public DispenseActionDialog(RegistryAccess registries, List<DispenseBehavior> actions, boolean missing, BiConsumer<Supplier<FlowLayout>, Runnable> show,
            Consumer<List<DispenseBehavior>> save, Runnable close) {
        this.registries = registries;
        this.original = List.copyOf(actions);
        this.actions = new ArrayList<>(actions);
        this.missing = missing;
        this.show = show;
        this.save = save;
        this.close = close;
    }

    public void open() {
        var rows = UiFactory.scrollContentColumn(8, 24);
        var scroll = DialogUiUtil.scrollContentExpand(rows);
        var error = UiFactory.muted(Component.empty());
        var apply = UiFactory.positiveButton(ItemEditorText.tr("common.save"), UiFactory.ButtonTextPreset.COMPACT, ignored -> {
            DispenseBehavior.LIST_CODEC.encodeStart(this.registries.createSerializationContext(NbtOps.INSTANCE), this.actions)
                    .ifSuccess(encoded -> this.save.accept(List.copyOf(this.actions)))
                    .ifError(failure -> error.text(Component.literal(failure.message()).withStyle(ChatFormatting.RED)));
        });
        var add = button(PREFIX + "add_action", () -> {
            this.listScroll = ScrollStateUtil.offset(scroll);
            this.pick(ItemEditorText.tr(PREFIX + "add_action"), editableTypes().stream().map(Identifier::toString).toList(),
                    id -> actionName(Identifier.parse(id)), value -> this.edit(newAction(Identifier.parse(value)), this.actions.size()), this::open);
        });
        FlowLayout dialog = window(ItemEditorText.tr(PREFIX + "actions"), ItemEditorText.tr(PREFIX + "order_hint"), scroll,
                UiFactory.column().child(error).child(UiFactory.actionButtonRow(true, add, apply, button("common.cancel", this.close))));
        this.refreshList(scroll, rows, apply, error);
        this.show.accept(() -> dialog, this.close);
        ScrollStateUtil.restore(scroll, this.listScroll);
    }

    private void refreshList(ScrollContainer<FlowLayout> scroll, FlowLayout rows, ButtonComponent apply, LabelComponent error) {
        double offset = ScrollStateUtil.offset(scroll);
        var children = new ArrayList<UIComponent>();
        if (this.actions.isEmpty()) children.add(UiFactory.muted(ItemEditorText.tr(PREFIX + "empty_actions")));
        error.text(Component.empty());
        Runnable refresh = () -> this.refreshList(scroll, rows, apply, error);
        for (int index = 0; index < this.actions.size(); index++) {
            children.add(this.actionRow(index, refresh, () -> this.listScroll = ScrollStateUtil.offset(scroll),
                    message -> error.text(Component.literal(message).withStyle(ChatFormatting.RED))));
        }
        rows.clearChildren();
        rows.children(children);
        apply.active(this.missing || !this.actions.equals(this.original));
        ScrollStateUtil.restore(scroll, offset);
    }

    private FlowLayout actionRow(int index, Runnable refresh, Runnable rememberScroll, Consumer<String> error) {
        DispenseBehavior action = this.actions.get(index);
        Identifier type = BuiltInRegistries.DISPENSE_BEHAVIOR_TYPE.getKey(action.codec());
        var title = UiFactory.title((index + 1) + ". " + actionName(type));
        if (type != null) title.tooltip(List.of(Component.literal(type.toString())));
        var label = UiFactory.column().child(title);
        if (action instanceof ShootProjectileDispenseBehavior projectile) {
            label.child(UiFactory.muted(ItemEditorText.tr(PREFIX + "power").copy().append(" " + ValidationUtil.trimTrailingZeros(projectile.power()))
                    .append(" · ").append(ItemEditorText.tr(PREFIX + "uncertainty")).append(" " + ValidationUtil.trimTrailingZeros(projectile.uncertainty()))));
        } else if (action instanceof TransformBlockDispenseBehavior transform) {
            transform.transformer().unwrapKey().ifPresent(key -> label.child(UiFactory.muted(Component.literal(key.identifier().toString()))));
        }
        var up = button("common.up", () -> this.move(index, index - 1, refresh));
        up.active(index > 0);
        var down = button("common.down", () -> this.move(index, index + 1, refresh));
        down.active(index + 1 < this.actions.size());
        var remove = UiFactory.negativeButton(ItemEditorText.tr("common.remove"), UiFactory.ButtonTextPreset.COMPACT, ignored -> {
            this.actions.remove(index);
            refresh.run();
        });
        FlowLayout buttons;
        if (isConfigurable(action.codec())) {
            var edit = button("common.edit", () -> {
                rememberScroll.run();
                DispenseBehavior.DIRECT_CODEC.encodeStart(this.registries.createSerializationContext(NbtOps.INSTANCE), action)
                        .ifSuccess(tag -> this.edit((CompoundTag) tag, index)).ifError(failure -> error.accept(failure.message()));
            });
            buttons = UiFactory.actionButtonRow(true, edit, up, down, remove);
        } else {
            buttons = UiFactory.actionButtonRow(true, up, down, remove);
        }
        return UiFactory.subCard().child(new FieldActionLayout(label, buttons, UiFactory.scaledPixels(125), UiFactory.scaledPixels(240)));
    }

    private void move(int index, int to, Runnable refresh) {
        Collections.swap(this.actions, index, to);
        refresh.run();
    }

    private void edit(CompoundTag draft, int index) {
        Identifier type = Identifier.parse(draft.getStringOr("type", ""));
        var codec = BuiltInRegistries.DISPENSE_BEHAVIOR_TYPE.getValue(type);
        if (!isConfigurable(codec)) {
            decodeAction(this.registries, draft).result().ifPresent(this.actions::add);
            this.open();
            return;
        }

        var fields = UiFactory.scrollContentColumn(8, 24);
        var scroll = DialogUiUtil.scrollContentExpand(fields);
        var error = UiFactory.muted(Component.empty());
        error.horizontalSizing(Sizing.fill(100));
        var saveAction = button("common.save", () -> {
            var result = decodeAction(this.registries, draft);
            result.ifSuccess(action -> {
                if (index == this.actions.size()) this.actions.add(action);
                else this.actions.set(index, action);
                this.open();
            }).ifError(failure -> error.text(Component.literal(failure.message()).withStyle(ChatFormatting.RED)));
        });
        FlowLayout dialog = window(Component.literal(actionName(type)), Component.empty(), scroll,
                UiFactory.column().child(error).child(UiFactory.actionButtonRow(true, saveAction, button("common.cancel", this::open))));
        Runnable returnToForm = () -> this.show.accept(() -> dialog, this::open);
        if (codec == TransformBlockDispenseBehavior.MAP_CODEC) {
            fields.child(this.registryField(PREFIX + "transformer", draft.getStringOr("transformer", ""), Registries.BLOCK_TRANSFORMER,
                    value -> put(draft, "transformer", idTag(value)), returnToForm));
        } else {
            this.projectileFields(fields, draft, returnToForm);
        }
        returnToForm.run();
    }

    private void projectileFields(FlowLayout fields, CompoundTag draft, Runnable returnToForm) {
        var offset = draft.getListOrEmpty("offset");
        var coordinates = new ArrayList<Double>();
        var axes = new ArrayList<FlowLayout>();
        for (int axis = 0; axis < 3; axis++)
            coordinates.add(offset.getDoubleOr(axis, 0));
        for (int axis = 0; axis < 3; axis++) {
            int index = axis;
            String name = "XYZ".substring(axis, axis + 1);
            axes.add(UiFactory.field(Component.literal(name), Component.empty(), UiFactory.textBox(coordinates.get(index).toString(), value -> {
                coordinates.set(index, finiteNumber(value));
                if (coordinates.contains(null)) draft.remove("offset");
                else writeOffset(draft, coordinates);
            })));
        }
        fields.child(UiFactory.subCard().child(UiFactory.title(ItemEditorText.tr(PREFIX + "offset")))
                .child(new CompactFieldLayout(axes, UiFactory.scaledPixels(95))));
        fields.child(new CompactFieldLayout(List.of(numberField("scale", draft), numberField("power", draft), numberField("uncertainty", draft)),
                UiFactory.scaledPixels(140)));

        var sound = draft.getCompound("sound").orElseGet(DispenseActionDialog::defaultSound);
        var soundFields = this.soundFields(sound, returnToForm);
        var custom = UiFactory.column();
        if (draft.contains("sound")) custom.child(soundFields);
        fields.child(UiFactory.checkbox(ItemEditorText.tr(PREFIX + "custom_sound"), draft.contains("sound"), enabled -> {
            put(draft, "sound", enabled ? sound : null);
            custom.clearChildren();
            if (enabled) custom.child(soundFields);
        })).child(custom);
    }

    private FlowLayout soundFields(CompoundTag sound, Runnable returnToForm) {
        var directSound = sound.getCompound("sound").orElseGet(CompoundTag::new);
        boolean[] inline = {sound.get("sound") instanceof CompoundTag};
        String[] id = {inline[0] ? directSound.getStringOr("sound_id", "") : sound.getStringOr("sound", "")};
        String[] range = {directSound.getFloat("range").map(String::valueOf).orElse("")};
        Runnable update = () -> {
            Tag value = idTag(id[0]);
            if (inline[0] && value != null) {
                Float distance = range[0].isBlank() ? null : finiteFloat(range[0]);
                directSound.put("sound_id", value);
                put(directSound, "range", distance == null ? null : FloatTag.valueOf(distance));
                value = range[0].isBlank() || distance != null ? directSound : null;
            }
            put(sound, "sound", value);
        };
        var rangeField = UiFactory.field(ItemEditorText.tr(PREFIX + "sound_range"), Component.empty(), UiFactory.textBox(range[0], value -> {
            range[0] = value;
            update.run();
        }));
        var inlineOptions = UiFactory.column();
        if (inline[0]) inlineOptions.child(rangeField);
        return UiFactory.subCard().child(this.registryField(PREFIX + "sound_event", id[0], Registries.SOUND_EVENT, value -> {
            id[0] = value;
            update.run();
        }, returnToForm)).child(UiFactory.checkbox(ItemEditorText.tr(PREFIX + "inline_sound"), inline[0], enabled -> {
            inline[0] = enabled;
            update.run();
            inlineOptions.clearChildren();
            if (enabled) inlineOptions.child(rangeField);
        })).child(inlineOptions)
                .child(DispenseFloatProviderFields.create(ItemEditorText.tr(PREFIX + "volume"), sound.get("volume"), value -> put(sound, "volume", value)))
                .child(DispenseFloatProviderFields.create(ItemEditorText.tr(PREFIX + "pitch"), sound.get("pitch"), value -> put(sound, "pitch", value)));
    }

    private <T> FlowLayout registryField(String labelKey, String value, ResourceKey<? extends Registry<T>> registry, Consumer<String> change, Runnable back) {
        Component label = ItemEditorText.tr(labelKey);
        var input = UiFactory.textBox(value, change);
        var pick = button("common.pick", () -> this.pick(label, this.registries.lookup(registry).map(RegistryUtil::ids).orElseGet(List::of), id -> id, id -> {
            input.setValue(id);
            back.run();
        }, back));
        return UiFactory.field(label, Component.empty(),
                new FieldActionLayout(input, UiFactory.actionButtonRow(pick), UiFactory.scaledPixels(90), UiFactory.scaledPixels(58)));
    }

    private void pick(Component title, List<String> options, Function<String, String> label, Consumer<String> choose, Runnable back) {
        this.show.accept(() -> SearchablePickerDialog.create(UiFactory.title(title), "", options, label, choose, back), back);
    }

    static List<Identifier> editableTypes() {
        var registry = BuiltInRegistries.DISPENSE_BEHAVIOR_TYPE;
        return registry.keySet().stream().sorted().filter(type -> {
            var codec = registry.getValue(type);
            return isConfigurable(codec) || codec.keys(NbtOps.INSTANCE).findAny().isEmpty();
        }).toList();
    }

    static CompoundTag newAction(Identifier type) {
        var action = new CompoundTag();
        action.putString("type", type.toString());
        if (BuiltInRegistries.DISPENSE_BEHAVIOR_TYPE.getValue(type) == ShootProjectileDispenseBehavior.MAP_CODEC) {
            var defaults = ShootProjectileDispenseBehavior.DEFAULT;
            writeOffset(action, List.of(defaults.offset().x(), defaults.offset().y(), defaults.offset().z()));
            action.putDouble("scale", defaults.scale());
            action.putFloat("power", defaults.power());
            action.putFloat("uncertainty", defaults.uncertainty());
        }
        return action;
    }

    static DataResult<DispenseBehavior> decodeAction(RegistryAccess registries, CompoundTag action) {
        return DispenseBehavior.DIRECT_CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE), action);
    }

    private static boolean isConfigurable(MapCodec<?> codec) {
        return codec == ShootProjectileDispenseBehavior.MAP_CODEC || codec == TransformBlockDispenseBehavior.MAP_CODEC;
    }

    private static FlowLayout window(Component title, Component hint, UIComponent content, FlowLayout footer) {
        var dialog = DialogUiUtil.dialogCard(UiFactory.scaledPixels(540), UiFactory.scaledPixels(365), UiFactory.scaleProfile().spacing());
        dialog.child(UiFactory.title(title).horizontalSizing(Sizing.fill(100)));
        if (!hint.getString().isBlank()) dialog.child(UiFactory.muted(hint).horizontalSizing(Sizing.fill(100)));
        return DialogUiUtil.overlay().child(dialog.child(content).child(footer));
    }

    private static ButtonComponent button(String key, Runnable action) {
        return UiFactory.button(ItemEditorText.tr(key), UiFactory.ButtonTextPreset.COMPACT, ignored -> action.run());
    }

    private static String actionName(Identifier type) {
        if (type == null) return ItemEditorText.str("common.type");
        if (!type.getNamespace().equals(Identifier.DEFAULT_NAMESPACE)) return type.toString();
        String key = PREFIX + "action." + type.getPath();
        if (Language.getInstance().has(ItemEditorText.key(key))) return ItemEditorText.str(key);
        return Arrays.stream(type.getPath().split("_")).map(word -> word.isEmpty() ? word : Character.toUpperCase(word.charAt(0)) + word.substring(1))
                .collect(Collectors.joining(" "));
    }

    private static FlowLayout numberField(String key, CompoundTag action) {
        var label = ItemEditorText.tr(PREFIX + key).copy();
        if (key.equals("power") || key.equals("uncertainty")) label.append(" (0–128)");
        return UiFactory.field(label, Component.empty(), UiFactory.textBox(ValidationUtil.trimTrailingZeros(action.getDoubleOr(key, 0)), text -> {
            Double number = finiteNumber(text);
            put(action, key, number == null ? null : DoubleTag.valueOf(number));
        }));
    }

    private static Double finiteNumber(String text) {
        try {
            double value = Double.parseDouble(text);
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static Float finiteFloat(String text) {
        Double value = finiteNumber(text);
        return value != null && Float.isFinite(value.floatValue()) ? value.floatValue() : null;
    }

    private static Tag idTag(String value) {
        Identifier id = value.isBlank() ? null : Identifier.tryParse(value.trim());
        return id == null ? null : StringTag.valueOf(id.toString());
    }

    private static void writeOffset(CompoundTag action, List<Double> coordinates) {
        var tag = new ListTag();
        coordinates.forEach(value -> tag.add(DoubleTag.valueOf(value)));
        action.put("offset", tag);
    }

    private static CompoundTag defaultSound() {
        var result = new CompoundTag();
        result.putString("sound", SoundEvents.DISPENSER_LAUNCH.getRegisteredName());
        result.putFloat("volume", 1);
        result.putFloat("pitch", 1.2f);
        return result;
    }

    private static void put(CompoundTag tag, String key, Tag value) {
        if (value == null) tag.remove(key);
        else tag.put(key, value);
    }
}
