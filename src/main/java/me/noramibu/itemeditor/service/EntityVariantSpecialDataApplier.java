package me.noramibu.itemeditor.service;

import java.util.Objects;
import me.noramibu.itemeditor.editor.EntityVariantFields;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.ItemEditorText;

final class EntityVariantSpecialDataApplier extends AbstractPreviewApplierSupport implements SpecialDataApplier {

    @Override
    public void apply(SpecialDataApplyContext context) {
        for (EntityVariantFields.Field<?> field : EntityVariantFields.ALL) {
            applyVariant(context, field);
        }
    }

    private <T> void applyVariant(SpecialDataApplyContext context, EntityVariantFields.Field<T> field) {
        String current = field.binding().read().apply(context.state());
        String baseline = field.binding().read().apply(context.baselineState());
        if (handleUnchangedOrCleared(context, field.component(), Objects.equals(current, baseline), current == null || current.isBlank())) {
            return;
        }

        T value = field.decode().apply(context.registryAccess(), current);
        if (value == null) {
            context.messages().add(ValidationMessage.error(ItemEditorText.str("validation.registry_missing", ItemEditorText.str(field.key()), current)));
            return;
        }
        context.previewStack().set(field.component(), value);
    }
}
