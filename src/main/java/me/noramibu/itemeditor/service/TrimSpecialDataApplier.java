package me.noramibu.itemeditor.service;

import java.util.Objects;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.RegistryUtil;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import net.minecraft.world.item.equipment.trim.TrimMaterial;
import net.minecraft.world.item.equipment.trim.TrimPattern;

final class TrimSpecialDataApplier extends AbstractPreviewApplierSupport implements SpecialDataApplier {

    @Override
    public void apply(SpecialDataApplyContext context) {
        boolean materialUnchanged = Objects.equals(context.special().trimMaterialId, context.baselineSpecial().trimMaterialId);
        boolean patternUnchanged = Objects.equals(context.special().trimPatternId, context.baselineSpecial().trimPatternId);
        if (materialUnchanged && patternUnchanged) {
            this.restoreOriginalComponent(context.originalStack(), context.previewStack(), DataComponents.TRIM);
            return;
        }

        ArmorTrim original = context.originalStack().get(DataComponents.TRIM);
        if (context.special().trimMaterialId.isBlank() && (original == null || !materialUnchanged)
                || context.special().trimPatternId.isBlank() && (original == null || !patternUnchanged)) {
            this.clearToPrototype(context.previewStack(), DataComponents.TRIM);
            return;
        }

        var materialRegistry = context.registryAccess().lookupOrThrow(Registries.TRIM_MATERIAL);
        var patternRegistry = context.registryAccess().lookupOrThrow(Registries.TRIM_PATTERN);
        Holder<TrimMaterial> material = original != null && materialUnchanged
                ? original.material()
                : RegistryUtil.resolveHolder(materialRegistry, context.special().trimMaterialId);
        Holder<TrimPattern> pattern = original != null && patternUnchanged
                ? original.pattern()
                : RegistryUtil.resolveHolder(patternRegistry, context.special().trimPatternId);
        if (material == null || pattern == null) {
            context.messages().add(ValidationMessage.error(ItemEditorText.str("preview.validation.trim")));
            return;
        }

        context.previewStack().set(DataComponents.TRIM, new ArmorTrim(material, pattern));
    }
}
