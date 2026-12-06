package me.noramibu.itemeditor.service;

import static me.noramibu.itemeditor.util.ItemEditorTypes.*;

import java.util.Objects;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.CommandBlockVariant;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.ValidationUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.level.block.entity.BlockEntityType;

final class CommandBlockSpecialDataApplier extends AbstractPreviewApplierSupport implements SpecialDataApplier {

    @Override
    public void apply(SpecialDataApplyContext context) {
        BlockEntityType<?> commandBlockType = this.resolveCommandBlockType(context);
        if (commandBlockType == null) {
            return;
        }

        ItemEditorState.SpecialData special = context.special();
        ItemEditorState.SpecialData baseline = context.baselineSpecial();
        if (this.sameCommandBlockData(special, baseline)) {
            this.restoreOriginalComponent(context.originalStack(), context.previewStack(), DataComponents.BLOCK_ENTITY_DATA);
            return;
        }

        CompoundTag blockTag = special.commandBlockOriginalTag.copy();
        if (!Objects.equals(special.commandBlockCommand, baseline.commandBlockCommand)) {
            if (isBlank(special.commandBlockCommand)) {
                blockTag.remove("Command");
            } else {
                blockTag.putString("Command", special.commandBlockCommand);
            }
        }
        if (!Objects.equals(special.commandBlockCustomName, baseline.commandBlockCustomName)) {
            NbtTagUtil.setTextComponentKey(blockTag, "CustomName", special.commandBlockCustomName);
        }
        if (special.commandBlockAuto != baseline.commandBlockAuto) {
            NbtTagUtil.setBooleanKey(blockTag, "auto", special.commandBlockAuto);
        }
        if (special.commandBlockPowered != baseline.commandBlockPowered) {
            NbtTagUtil.setBooleanKey(blockTag, "powered", special.commandBlockPowered);
        }
        if (special.commandBlockConditionMet != baseline.commandBlockConditionMet) {
            NbtTagUtil.setBooleanKey(blockTag, "conditionMet", special.commandBlockConditionMet);
        }
        if (!this.applyRuntimeState(blockTag, context, special, baseline)) {
            return;
        }

        if (blockTag.isEmpty()) {
            this.clearToPrototype(context.previewStack(), DataComponents.BLOCK_ENTITY_DATA);
            return;
        }
        context.previewStack().set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(commandBlockType, blockTag));
    }

    private boolean applyRuntimeState(CompoundTag blockTag, SpecialDataApplyContext context, ItemEditorState.SpecialData special,
            ItemEditorState.SpecialData baseline) {
        boolean trackingChanged = special.commandBlockTrackOutput != baseline.commandBlockTrackOutput;
        boolean updateChanged = special.commandBlockUpdateLastExecution != baseline.commandBlockUpdateLastExecution;
        if (trackingChanged) {
            setDefaultTrueBoolean(blockTag, "TrackOutput", special.commandBlockTrackOutput);
        }
        if (updateChanged) {
            setDefaultTrueBoolean(blockTag, "UpdateLastExecution", special.commandBlockUpdateLastExecution);
        }

        if (!Objects.equals(special.commandBlockSuccessCount, baseline.commandBlockSuccessCount)
                && !putSuccessCount(blockTag, special.commandBlockSuccessCount, context)) {
            return false;
        }
        boolean lastExecutionChanged = !Objects.equals(special.commandBlockLastExecution, baseline.commandBlockLastExecution);
        if (lastExecutionChanged && !putLastExecution(blockTag, special.commandBlockLastExecution, context)) {
            return false;
        }

        boolean lastOutputChanged = !Objects.equals(special.commandBlockLastOutput, baseline.commandBlockLastOutput);
        if (!special.commandBlockTrackOutput && (trackingChanged || lastOutputChanged)) {
            blockTag.remove("LastOutput");
        } else if (lastOutputChanged) {
            NbtTagUtil.setTextComponentKey(blockTag, "LastOutput", special.commandBlockLastOutput);
        }
        if (!special.commandBlockUpdateLastExecution && (updateChanged || lastExecutionChanged)) {
            blockTag.remove("LastExecution");
        }
        return true;
    }

    private boolean putSuccessCount(CompoundTag blockTag, String raw, SpecialDataApplyContext context) {
        if (isBlank(raw)) {
            blockTag.remove("SuccessCount");
            return true;
        }
        Integer parsed = ValidationUtil.parseInt(raw, ItemEditorText.str("special.command_block.success_count"), 0, Integer.MAX_VALUE, context.messages());
        if (parsed == null) {
            return false;
        }
        blockTag.putInt("SuccessCount", parsed);
        return true;
    }

    private boolean putLastExecution(CompoundTag blockTag, String raw, SpecialDataApplyContext context) {
        if (isBlank(raw)) {
            blockTag.remove("LastExecution");
            return true;
        }
        String label = ItemEditorText.str("special.command_block.last_execution");
        try {
            long parsed = Long.parseLong(raw.trim());
            if (parsed < -1L) {
                context.messages().add(ValidationMessage.error(ItemEditorText.str("validation.range", label, -1L, Long.MAX_VALUE)));
                return false;
            }
            blockTag.putLong("LastExecution", parsed);
            return true;
        } catch (NumberFormatException exception) {
            context.messages().add(ValidationMessage.error(ItemEditorText.str("validation.whole_number", label)));
            return false;
        }
    }

    private BlockEntityType<?> resolveCommandBlockType(SpecialDataApplyContext context) {
        return context.resolveBlockEntityType(COMMAND_BLOCK, CommandBlockVariant.fromStack(context.previewStack()) != null);
    }

    private boolean sameCommandBlockData(ItemEditorState.SpecialData current, ItemEditorState.SpecialData baseline) {
        return Objects.equals(current.commandBlockCommand, baseline.commandBlockCommand)
                && Objects.equals(current.commandBlockCustomName, baseline.commandBlockCustomName) && current.commandBlockAuto == baseline.commandBlockAuto
                && current.commandBlockPowered == baseline.commandBlockPowered && current.commandBlockConditionMet == baseline.commandBlockConditionMet
                && current.commandBlockTrackOutput == baseline.commandBlockTrackOutput
                && current.commandBlockUpdateLastExecution == baseline.commandBlockUpdateLastExecution
                && Objects.equals(current.commandBlockSuccessCount, baseline.commandBlockSuccessCount)
                && Objects.equals(current.commandBlockLastExecution, baseline.commandBlockLastExecution)
                && Objects.equals(current.commandBlockLastOutput, baseline.commandBlockLastOutput);
    }

    private static void setDefaultTrueBoolean(CompoundTag tag, String key, boolean value) {
        if (value) {
            tag.remove(key);
        } else {
            tag.putBoolean(key, false);
        }
    }

    private static boolean isBlank(String raw) {
        return raw == null || raw.isBlank();
    }
}
