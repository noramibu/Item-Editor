package me.noramibu.itemeditor.service;

import java.util.ArrayList;
import java.util.List;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.CommandBlockVariant;
import me.noramibu.itemeditor.util.ItemEditorCapabilities;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.RawItemDataUtil;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class ItemPreviewService {
    private static final List<ItemPreviewApplier> APPLIERS = List.of(new GeneralPreviewApplier(), new DisplayPreviewApplier(), new AttributesPreviewApplier(),
            new EnchantmentsPreviewApplier(), new FlagsPreviewApplier(), new BookPreviewApplier());

    private final SpecialDataPreviewService specialDataPreviewService = new SpecialDataPreviewService();

    public PreviewBuildResult buildPreview(ItemStack originalStack, ItemEditorState state, ItemEditorState baselineState, RegistryAccess registryAccess) {
        if (state.rawEditorEdited) {
            RawItemDataUtil.ParseResult parsed = RawItemDataUtil.parse(state.rawEditorText, registryAccess);
            return this.buildRawPreviewFromParsed(originalStack, parsed);
        }

        ItemStack preview = originalStack;
        if (originalStack.is(Items.WRITABLE_BOOK) && state.book.writtenBook) {
            preview = originalStack.transmuteCopy(Items.WRITTEN_BOOK);
        } else
            if (originalStack.is(Items.ARROW) && (hasText(state.special.potionId) || hasText(state.special.potionCustomColor)
                    || hasText(state.special.potionCustomName) || state.special.potionEffects.stream().anyMatch(effect -> hasText(effect.effectId)))) {
                        preview = originalStack.transmuteCopy(Items.TIPPED_ARROW);
                    }
        CommandBlockVariant commandBlock = CommandBlockVariant.fromItemId(state.special.commandBlockItemId);
        if (commandBlock != null && ItemEditorCapabilities.supportsCommandBlockData(originalStack)) {
            preview = preview.transmuteCopy(commandBlock.item());
        }
        if (preview == originalStack) {
            preview = originalStack.copy();
        }
        List<ValidationMessage> messages = new ArrayList<>();

        ItemPreviewApplyContext context = new ItemPreviewApplyContext(originalStack, preview, state, baselineState, registryAccess, messages);

        for (ItemPreviewApplier applier : APPLIERS) {
            applier.apply(context);
        }

        this.specialDataPreviewService.applySpecialData(originalStack, preview, state, baselineState, registryAccess, messages);
        ComponentRemovalService.apply(preview, state, baselineState);
        if (!ItemStack.matches(preview, originalStack)) {
            messages.addAll(RawItemDataUtil.validatePreviewStack(preview));
        }

        return new PreviewBuildResult(preview, messages);
    }

    public PreviewBuildResult buildRawPreviewFromParsed(ItemStack originalStack, RawItemDataUtil.ParseResult parsed) {
        if (!parsed.success()) {
            String message = parsed.hasPosition()
                    ? ItemEditorText.str("dialog.apply.parse.error_position", parsed.error(), parsed.line(), parsed.column())
                    : ItemEditorText.str("preview.validation.component_failed", parsed.error());
            return new PreviewBuildResult(originalStack.copy(), List.of(ValidationMessage.error(message)));
        }

        ItemStack parsedStack = parsed.stack();
        List<ValidationMessage> messages = RawItemDataUtil.validatePreviewStack(parsedStack.isEmpty() ? ItemStack.EMPTY : parsedStack);
        if (messages.stream().anyMatch(message -> message.severity() == ValidationMessage.Severity.ERROR)) {
            return new PreviewBuildResult(originalStack.copy(), messages);
        }
        return new PreviewBuildResult(parsedStack.copy(), messages);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public record PreviewBuildResult(ItemStack previewStack, List<ValidationMessage> messages) {}
}
