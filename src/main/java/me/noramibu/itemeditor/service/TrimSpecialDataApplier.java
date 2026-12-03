package me.noramibu.itemeditor.service;

import java.util.Objects;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.IdFieldNormalizer;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.RegistryUtil;
import me.noramibu.itemeditor.util.TextComponentUtil;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import net.minecraft.world.item.equipment.trim.TrimMaterial;
import net.minecraft.world.item.equipment.trim.TrimPattern;

final class TrimSpecialDataApplier extends AbstractPreviewApplierSupport implements SpecialDataApplier {
    @Override
    public void apply(SpecialDataApplyContext context) {
        var current = context.special();
        var before = context.baselineSpecial();
        boolean idUnchanged = Objects.equals(current.trimMaterialId, before.trimMaterialId);
        boolean paletteUnchanged = Objects.equals(current.trimMaterialPaletteId, before.trimMaterialPaletteId);
        boolean descriptionUnchanged = Objects.equals(current.trimMaterialDescription, before.trimMaterialDescription);
        boolean patternUnchanged = Objects.equals(current.trimPatternId, before.trimPatternId);
        if (idUnchanged && paletteUnchanged && descriptionUnchanged && patternUnchanged) {
            restoreOriginalComponent(context.originalStack(), context.previewStack(), DataComponents.TRIM);
            return;
        }
        ArmorTrim original = context.originalStack().get(DataComponents.TRIM);
        if (current.trimPatternId.isBlank() && (original == null || !patternUnchanged)
                || current.trimMaterialId.isBlank() && current.trimMaterialPaletteId.isBlank() && current.trimMaterialDescription.isBlank()
                || current.trimMaterialId.isBlank() && !idUnchanged && paletteUnchanged && descriptionUnchanged) {
            clearToPrototype(context.previewStack(), DataComponents.TRIM);
            return;
        }
        var materials = context.registryAccess().lookupOrThrow(Registries.TRIM_MATERIAL);
        Holder<TrimMaterial> selected = RegistryUtil.resolveHolder(materials, current.trimMaterialId);
        Holder<TrimMaterial> material;
        if (original != null && idUnchanged && paletteUnchanged && descriptionUnchanged) material = original.material();
        else
            if (paletteUnchanged && descriptionUnchanged || current.trimMaterialPaletteId.isBlank() && current.trimMaterialDescription.isBlank()
                    || selected != null && current.trimMaterialPaletteId.equals(selected.value().paletteId().toString())
                            && current.trimMaterialDescription.equals(TextComponentUtil.toMarkup(selected.value().description())))
                material = selected;
            else {
                var palette = IdFieldNormalizer.parse(current.trimMaterialPaletteId);
                if (palette == null) {
                    context.messages().add(ValidationMessage
                            .error(ItemEditorText.str("preview.validation.component_failed", ItemEditorText.str("special.misc.trim.palette"))));
                    return;
                }
                var description = original != null && descriptionUnchanged
                        ? original.material().value().description()
                        : TextComponentUtil.parseMarkup(current.trimMaterialDescription);
                material = Holder.direct(new TrimMaterial(palette, description));
            }
        var patterns = context.registryAccess().lookupOrThrow(Registries.TRIM_PATTERN);
        Holder<TrimPattern> pattern = original != null && patternUnchanged ? original.pattern() : RegistryUtil.resolveHolder(patterns, current.trimPatternId);
        if (material == null || pattern == null) {
            context.messages().add(ValidationMessage.error(ItemEditorText.str("preview.validation.trim")));
            return;
        }
        context.setValidated(DataComponents.TRIM, new ArmorTrim(material, pattern), ItemEditorText.str("special.misc.trim.title"));
    }
}
