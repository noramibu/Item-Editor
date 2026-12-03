package me.noramibu.itemeditor.service;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.RegistryUtil;
import me.noramibu.itemeditor.util.ValidationUtil;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;

final class PotionSpecialDataApplier extends AbstractPreviewApplierSupport implements SpecialDataApplier {

    @Override
    public void apply(SpecialDataApplyContext context) {
        this.applyPotionContents(context);
        this.applyPotionDurationScale(context);
    }

    private void applyPotionContents(SpecialDataApplyContext context) {
        if (this.samePotionContents(context.state(), context.baselineState())) {
            this.restoreOriginalComponent(context.originalStack(), context.previewStack(), DataComponents.POTION_CONTENTS);
            return;
        }

        Registry<Potion> potionRegistry = context.registryAccess().lookupOrThrow(Registries.POTION);
        Optional<Holder<Potion>> potionHolder = RegistryUtil.resolveOptionalHolder(potionRegistry, context.special().potionId,
                ItemEditorText.str("special.potion.potion_id"), context.messages());
        PotionContents original = context.originalStack().get(DataComponents.POTION_CONTENTS);
        Optional<Integer> customColor = original != null && Objects.equals(context.special().potionCustomColor, context.baselineSpecial().potionCustomColor)
                ? original.customColor()
                : ValidationUtil.parseOptionalColor(context.special().potionCustomColor, ItemEditorText.str("special.potion.color"), context.messages());
        Optional<String> customName = original != null && Objects.equals(context.special().potionCustomName, context.baselineSpecial().potionCustomName)
                ? original.customName()
                : context.special().potionCustomName.isBlank() ? Optional.empty() : Optional.of(context.special().potionCustomName);

        Registry<MobEffect> effectRegistry = context.registryAccess().lookupOrThrow(Registries.MOB_EFFECT);
        List<MobEffectInstance> effects = this.parsePotionEffectInstances(context.special().potionEffects, effectRegistry, context.messages());

        if (potionHolder.isEmpty() && customColor.isEmpty() && effects.isEmpty() && customName.isEmpty()) {
            this.clearToPrototype(context.previewStack(), DataComponents.POTION_CONTENTS);
            return;
        }

        context.previewStack().set(DataComponents.POTION_CONTENTS, new PotionContents(potionHolder, customColor, effects, customName));
    }

    private void applyPotionDurationScale(SpecialDataApplyContext context) {
        boolean unchanged = Objects.equals(context.special().potionDurationScale, context.baselineSpecial().potionDurationScale);
        if (this.handleUnchangedOrCleared(context, DataComponents.POTION_DURATION_SCALE, unchanged,
                !unchanged && context.special().potionDurationScale.isBlank()))
            return;

        Float scale = ValidationUtil.parseNonNegativeFloat(context.special().potionDurationScale, ItemEditorText.str("special.potion.duration_scale"),
                context.messages());
        if (scale == null) {
            return;
        }
        context.previewStack().set(DataComponents.POTION_DURATION_SCALE, scale);
    }

    private boolean samePotionContents(ItemEditorState state, ItemEditorState baselineState) {
        return Objects.equals(state.special.potionId, baselineState.special.potionId)
                && Objects.equals(state.special.potionCustomColor, baselineState.special.potionCustomColor)
                && Objects.equals(state.special.potionCustomName, baselineState.special.potionCustomName)
                && sameList(state.special.potionEffects, baselineState.special.potionEffects, ItemEditorState.PotionEffectDraft::hasSameValues);
    }
}
