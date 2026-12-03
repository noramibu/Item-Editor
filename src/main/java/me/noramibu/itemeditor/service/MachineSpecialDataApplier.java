package me.noramibu.itemeditor.service;

import java.util.Objects;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.MachineDataFields;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.TypedEntityData;

final class MachineSpecialDataApplier extends AbstractPreviewApplierSupport implements SpecialDataApplier {
    @Override
    public void apply(SpecialDataApplyContext context) {
        var machine = MachineDataFields.machine(context.originalStack());
        if (machine == null) return;
        if (machine.fields().stream().allMatch(field -> Objects.equals(field.read(context.special()), field.read(context.baselineSpecial())))) {
            restoreOriginalComponent(context.originalStack(), context.previewStack(), DataComponents.BLOCK_ENTITY_DATA);
            return;
        }
        var original = context.originalStack().get(DataComponents.BLOCK_ENTITY_DATA);
        CompoundTag tag = original == null ? new CompoundTag() : original.copyTagWithoutId();
        boolean valid = true;
        for (var field : machine.fields()) {
            String value = field.read(context.special());
            if (Objects.equals(value, field.read(context.baselineSpecial()))) continue;
            if (value.isBlank()) {
                tag.remove(field.tag());
                continue;
            }
            if (field.floating()) {
                Float number = context.floatValue(value, 1, field.labelKey());
                if (number == null) {
                    valid = false;
                    continue;
                }
                if (!Float.isFinite(number) || number < 0) {
                    context.messages()
                            .add(ValidationMessage.error(ItemEditorText.str("preview.validation.component_failed", ItemEditorText.str(field.labelKey()))));
                    valid = false;
                } else tag.putFloat(field.tag(), number);
            } else {
                Integer number = context.intValue(value, 0, field.labelKey(), 0, Integer.MAX_VALUE);
                if (number == null) valid = false;
                else tag.putInt(field.tag(), number);
            }
        }
        if (!valid) return;
        if (tag.isEmpty()) clearToPrototype(context.previewStack(), DataComponents.BLOCK_ENTITY_DATA);
        else context.previewStack().set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(machine.type(), tag));
    }
}
