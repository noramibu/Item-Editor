package me.noramibu.itemeditor.service;

import com.mojang.serialization.DataResult;
import java.util.List;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.ValidationUtil;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityType;

record SpecialDataApplyContext(ItemStack originalStack, ItemStack previewStack, ItemEditorState state, ItemEditorState baselineState,
        RegistryAccess registryAccess, List<ValidationMessage> messages) {
    BlockEntityType<?> resolveBlockEntityType(BlockEntityType<?> expected, boolean matchingItem) {
        if (matchingItem) {
            return expected;
        }
        var preview = previewStack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (preview != null && preview.type() == expected) {
            return expected;
        }
        var original = originalStack.get(DataComponents.BLOCK_ENTITY_DATA);
        return original != null && original.type() == expected ? expected : null;
    }

    ItemEditorState.SpecialData special() {
        return this.state.special;
    }

    ItemEditorState.SpecialData baselineSpecial() {
        return this.baselineState.special;
    }

    Float floatValue(String raw, float fallback, String labelKey) {
        if (raw == null || raw.isBlank()) return fallback;
        return ValidationUtil.parseFloat(raw, ItemEditorText.str(labelKey), this.messages);
    }

    Float nonNegativeFloatValue(String raw, float fallback, String labelKey) {
        if (raw == null || raw.isBlank()) return fallback;
        return ValidationUtil.parseNonNegativeFloat(raw, ItemEditorText.str(labelKey), this.messages);
    }

    Integer intValue(String raw, int fallback, String labelKey, int min, int max) {
        if (raw == null || raw.isBlank()) return fallback;
        return ValidationUtil.parseInt(raw, ItemEditorText.str(labelKey), min, max, this.messages);
    }

    boolean validate(DataResult<?> result, String label) {
        var error = result.error();
        if (error.isEmpty()) return true;
        this.messages.add(ValidationMessage
                .error(ItemEditorText.str("preview.validation.component_failed", (label.isEmpty() ? "" : label + ": ") + error.get().message())));
        return false;
    }

    <T> void setValidated(DataComponentType<T> component, T value, String label) {
        if (this.validate(component.codec().encodeStart(this.registryAccess.createSerializationContext(NbtOps.INSTANCE), value), label))
            this.previewStack.set(component, value);
    }
}
