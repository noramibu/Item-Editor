package me.noramibu.itemeditor.service;

import java.util.Objects;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.TagParser;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.component.SulfurCubeContent;

final class SulfurCubeContentSpecialDataApplier extends AbstractPreviewApplierSupport implements SpecialDataApplier {
    static void read(ItemStack stack, ItemEditorState.SpecialData state, RegistryAccess registries) {
        var content = stack.get(DataComponents.SULFUR_CUBE_CONTENT);
        if (content != null)
            state.sulfurCubeContentTemplateSnbt = ItemStackTemplate.CODEC
                    .encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), content.absorbedBlockItemStack()).result().map(Object::toString)
                    .orElse("");
    }

    @Override
    public void apply(SpecialDataApplyContext context) {
        String current = context.special().sulfurCubeContentTemplateSnbt;
        if (handleUnchangedOrCleared(context, DataComponents.SULFUR_CUBE_CONTENT,
                Objects.equals(current, context.baselineSpecial().sulfurCubeContentTemplateSnbt), current.isBlank()))
            return;
        String label = ItemEditorText.str("special.sulfur_cube.content");
        try {
            var ops = context.registryAccess().createSerializationContext(NbtOps.INSTANCE);
            var parsed = ItemStackTemplate.CODEC.parse(ops, TagParser.create(ops).parseFully(current));
            if (context.validate(parsed, label)) context.setValidated(DataComponents.SULFUR_CUBE_CONTENT, new SulfurCubeContent(parsed.getOrThrow()), label);
        } catch (Exception exception) {
            context.messages().add(ValidationMessage.error(ItemEditorText.str("preview.validation.component_failed", label)));
        }
    }
}
