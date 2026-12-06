package me.noramibu.itemeditor.service;

import static me.noramibu.itemeditor.util.ItemEditorTypes.HANGING_SIGN;
import static me.noramibu.itemeditor.util.ItemEditorTypes.SIGN;

import java.util.List;
import java.util.Objects;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.ItemEditorCapabilities;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.SignDataUtil;
import me.noramibu.itemeditor.util.TextComponentUtil;
import net.minecraft.client.renderer.blockentity.AbstractSignRenderer;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Unit;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.SignText;

final class SignSpecialDataApplier extends AbstractPreviewApplierSupport implements SpecialDataApplier {

    @Override
    public void apply(SpecialDataApplyContext context) {
        if (!ItemEditorCapabilities.supportsSignData(context.originalStack())) {
            return;
        }

        CompoundTag legacyTag = SignDataUtil.legacyTag(context.originalStack());
        if (!this.applySide(context, DataComponents.SIGN_TEXT_FRONT, "front_text", context.special().sign.front, context.baselineSpecial().sign.front,
                legacyTag)
                || !this.applySide(context, DataComponents.SIGN_TEXT_BACK, "back_text", context.special().sign.back, context.baselineSpecial().sign.back,
                        legacyTag)) {
            return;
        }
        if (context.special().sign.waxed) {
            context.previewStack().set(DataComponents.WAXED, Unit.INSTANCE);
        } else if (context.special().sign.waxed == context.baselineSpecial().sign.waxed && !legacyTag.contains("is_waxed")) {
            this.restoreOriginalComponent(context.originalStack(), context.previewStack(), DataComponents.WAXED);
        } else {
            this.clearToPrototype(context.previewStack(), DataComponents.WAXED);
        }

        boolean opFeaturesChanged = context.special().sign.allowOpFeatures != context.baselineSpecial().sign.allowOpFeatures;
        if (legacyTag.contains("front_text") || legacyTag.contains("back_text") || legacyTag.contains("is_waxed") || opFeaturesChanged) {
            legacyTag.remove("front_text");
            legacyTag.remove("back_text");
            legacyTag.remove("is_waxed");
            if (opFeaturesChanged) {
                legacyTag.putBoolean("allow_op_features", context.special().sign.allowOpFeatures);
            }
            if (legacyTag.isEmpty()) {
                this.clearToPrototype(context.previewStack(), DataComponents.BLOCK_ENTITY_DATA);
            } else {
                var data = context.originalStack().get(DataComponents.BLOCK_ENTITY_DATA);
                if (data != null && data.type() != SIGN && data.type() != HANGING_SIGN) {
                    context.messages().add(ValidationMessage
                            .error(ItemEditorText.str("preview.validation.component_failed", ItemEditorText.str("special.sign.allow_op_features"))));
                    return;
                }
                BlockEntityType<?> type = data != null
                        ? data.type()
                        : context.originalStack().getItem() instanceof BlockItem item && HANGING_SIGN.isValid(item.getBlock().defaultBlockState())
                                ? HANGING_SIGN
                                : SIGN;
                context.previewStack().set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(type, legacyTag));
            }
        }
    }

    private boolean applySide(SpecialDataApplyContext context, DataComponentType<SignText> type, String legacyKey, ItemEditorState.SignSideDraft current,
            ItemEditorState.SignSideDraft baseline, CompoundTag legacyTag) {
        var original = SignDataUtil.text(context.originalStack(), type, legacyKey, legacyTag, context.registryAccess());
        boolean unchanged = this.sameSignSide(current, baseline);
        if (original.isEmpty() && legacyTag.contains(legacyKey) && unchanged) {
            context.messages().add(ValidationMessage.error(ItemEditorText.str("preview.validation.component_failed", legacyKey)));
            return false;
        }
        if (unchanged) {
            if (context.originalStack().has(type) || legacyTag.contains(legacyKey)) {
                context.previewStack().set(type, original.orElse(SignText.EMPTY));
            } else {
                this.restoreOriginalComponent(context.originalStack(), context.previewStack(), type);
            }
            return true;
        }
        SignText text = this.buildSignText(current, baseline, original.orElse(SignText.EMPTY), context.messages());
        if (text.equals(SignText.EMPTY)) {
            this.clearToPrototype(context.previewStack(), type);
        } else {
            context.previewStack().set(type, text);
        }
        return true;
    }

    private SignText buildSignText(ItemEditorState.SignSideDraft sideDraft, ItemEditorState.SignSideDraft baseline, SignText original,
            List<ValidationMessage> messages) {
        SignText.Mutable signText = SignText.EMPTY.asMutable();
        DyeColor color = DyeColor.BLACK;

        if (!sideDraft.color.isBlank()) {
            try {
                color = DyeColor.valueOf(sideDraft.color);
            } catch (IllegalArgumentException exception) {
                messages.add(
                        ValidationMessage.error(ItemEditorText.str("validation.registry_missing", ItemEditorText.str("special.sign.color"), sideDraft.color)));
            }
        }

        signText.setColor(color).setTextGlowing(sideDraft.glowing);
        boolean sameColor = Objects.equals(sideDraft.color, baseline.color);
        int baseColor = AbstractSignRenderer.BRIGHT_TEXT_COLORS.pick(original.getColor());
        for (int index = 0; index < 4; index++) {
            String line = index < sideDraft.lines.size() ? Objects.toString(sideDraft.lines.get(index), "") : "";
            String before = index < baseline.lines.size() ? Objects.toString(baseline.lines.get(index), "") : "";
            var text = rebuildSignLine(line, before, original.getMessages(false).get(index), sameColor, baseColor);
            String filteredLine = sideDraft.filteredLines.isEmpty() ? null : sideDraft.filteredLines.get(index);
            String beforeFiltered = baseline.filteredLines.isEmpty() ? null : baseline.filteredLines.get(index);
            var filtered = filteredLine == null
                    ? text
                    : rebuildSignLine(filteredLine, beforeFiltered, original.getMessages(true).get(index), sameColor, baseColor);
            signText.setLine(index, text, filtered);
        }
        return signText.asImmutable();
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
