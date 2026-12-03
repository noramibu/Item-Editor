package me.noramibu.itemeditor.service;

import java.util.List;
import java.util.Objects;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.TextComponentUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.HangingSignItem;
import net.minecraft.world.item.SignItem;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.SignText;

final class SignSpecialDataApplier extends AbstractPreviewApplierSupport implements SpecialDataApplier {

    @Override
    public void apply(SpecialDataApplyContext context) {
        if (this.sameSignData(context.special().sign, context.baselineSpecial().sign)) {
            this.restoreOriginalComponent(context.originalStack(), context.previewStack(), DataComponents.BLOCK_ENTITY_DATA);
            return;
        }

        BlockEntityType<?> signType = this.resolveSignBlockEntityType(context);
        if (signType == null) {
            return;
        }

        CompoundTag blockEntityTag = new CompoundTag();
        TypedEntityData<BlockEntityType<?>> blockEntityData = context.originalStack().get(DataComponents.BLOCK_ENTITY_DATA);
        if (blockEntityData != null && blockEntityData.type() == signType) {
            blockEntityTag = blockEntityData.copyTagWithoutId();
        }

        this.applySide(blockEntityTag, "front_text", context.special().sign.front, context.baselineSpecial().sign.front, context.messages());
        this.applySide(blockEntityTag, "back_text", context.special().sign.back, context.baselineSpecial().sign.back, context.messages());
        if (context.special().sign.waxed != context.baselineSpecial().sign.waxed) {
            NbtTagUtil.setBooleanKey(blockEntityTag, "is_waxed", context.special().sign.waxed);
        }

        if (blockEntityTag.isEmpty()) {
            this.clearToPrototype(context.previewStack(), DataComponents.BLOCK_ENTITY_DATA);
        } else {
            context.previewStack().set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(signType, blockEntityTag));
        }
    }

    private BlockEntityType<?> resolveSignBlockEntityType(SpecialDataApplyContext context) {
        if (context.previewStack().getItem() instanceof HangingSignItem) {
            return BlockEntityType.HANGING_SIGN;
        }
        if (context.previewStack().getItem() instanceof SignItem) {
            return BlockEntityType.SIGN;
        }

        TypedEntityData<BlockEntityType<?>> previewData = context.previewStack().get(DataComponents.BLOCK_ENTITY_DATA);
        if (previewData != null && this.isSignBlockEntityType(previewData.type())) {
            return previewData.type();
        }

        TypedEntityData<BlockEntityType<?>> originalData = context.originalStack().get(DataComponents.BLOCK_ENTITY_DATA);
        if (originalData != null && this.isSignBlockEntityType(originalData.type())) {
            return originalData.type();
        }

        return null;
    }

    private boolean isSignBlockEntityType(BlockEntityType<?> blockEntityType) {
        return blockEntityType == BlockEntityType.SIGN || blockEntityType == BlockEntityType.HANGING_SIGN;
    }

    private void applySide(CompoundTag tag, String key, ItemEditorState.SignSideDraft current, ItemEditorState.SignSideDraft baseline,
            List<ValidationMessage> messages) {
        if (this.sameSignSide(current, baseline)) return;
        SignText original = tag.read(key, SignText.DIRECT_CODEC).orElseGet(SignText::new);
        tag.store(key, SignText.DIRECT_CODEC, this.buildSignText(current, baseline, original, messages));
    }

    private SignText buildSignText(ItemEditorState.SignSideDraft sideDraft, ItemEditorState.SignSideDraft baseline, SignText original,
            List<ValidationMessage> messages) {
        SignText signText = new SignText();
        DyeColor color = DyeColor.BLACK;

        if (!sideDraft.color.isBlank()) {
            try {
                color = DyeColor.valueOf(sideDraft.color);
            } catch (IllegalArgumentException exception) {
                messages.add(
                        ValidationMessage.error(ItemEditorText.str("validation.registry_missing", ItemEditorText.str("special.sign.color"), sideDraft.color)));
            }
        }

        signText = signText.setColor(color).setHasGlowingText(sideDraft.glowing);
        for (int index = 0; index < 4; index++) {
            String line = index < sideDraft.lines.size() ? Objects.toString(sideDraft.lines.get(index), "") : "";
            String before = index < baseline.lines.size() ? Objects.toString(baseline.lines.get(index), "") : "";
            boolean sameColor = Objects.equals(sideDraft.color, baseline.color);
            var text = rebuildSignLine(line, before, original.getMessage(index, false), sameColor, original.getColor().getTextColor());
            String filteredLine = sideDraft.filteredLines.isEmpty() ? null : sideDraft.filteredLines.get(index);
            String beforeFiltered = baseline.filteredLines.isEmpty() ? null : baseline.filteredLines.get(index);
            var filtered = filteredLine == null
                    ? text
                    : rebuildSignLine(filteredLine, beforeFiltered, original.getMessage(index, true), sameColor, original.getColor().getTextColor());
            signText = signText.setMessage(index, text, filtered);
        }
        return signText;
    }

    private boolean sameSignData(ItemEditorState.SignData current, ItemEditorState.SignData baseline) {
        return current.waxed == baseline.waxed && this.sameSignSide(current.front, baseline.front) && this.sameSignSide(current.back, baseline.back);
    }

    private static Component rebuildSignLine(String current, String baseline, Component original, boolean sameColor, int baseColor) {
        if (!Objects.equals(current, baseline)) return TextComponentUtil.parseMarkup(current);
        return sameColor ? original : TextComponentUtil.stripBaseSignColor(original, baseColor);
    }

    private boolean sameSignSide(ItemEditorState.SignSideDraft current, ItemEditorState.SignSideDraft baseline) {
        if (!Objects.equals(current.color, baseline.color) || current.glowing != baseline.glowing || !current.filteredLines.equals(baseline.filteredLines)) {
            return false;
        }

        for (int index = 0; index < 4; index++) {
            String left = index < current.lines.size() ? Objects.toString(current.lines.get(index), "") : "";
            String right = index < baseline.lines.size() ? Objects.toString(baseline.lines.get(index), "") : "";
            if (!Objects.equals(left, right)) {
                return false;
            }
        }

        return true;
    }
}
