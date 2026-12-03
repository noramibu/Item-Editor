package me.noramibu.itemeditor.service;

import java.util.Objects;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.IdFieldNormalizer;
import me.noramibu.itemeditor.util.InstrumentDetails;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.RegistryUtil;
import me.noramibu.itemeditor.util.TextComponentUtil;
import me.noramibu.itemeditor.util.ValidationUtil;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.Instrument;
import net.minecraft.world.item.component.InstrumentComponent;

final class InstrumentSpecialDataApplier extends AbstractPreviewApplierSupport implements SpecialDataApplier {

    @Override
    public void apply(SpecialDataApplyContext context) {
        InstrumentDetails details = InstrumentDetails.fromSpecial(context.special());
        boolean unchanged = this.matchesBaseline(context, details);
        if (this.handleUnchangedOrCleared(context, DataComponents.INSTRUMENT, unchanged,
                !unchanged && context.special().instrumentId.isBlank() && details.isBlank()))
            return;

        Holder<Instrument> registryInstrument = this.resolveRegistryInstrument(context);
        if (registryInstrument == null && !context.special().instrumentId.isBlank()) return;
        if (registryInstrument != null && (details.isBlank() || details.equals(InstrumentDetails.fromSpecial(context.baselineSpecial()))
                || details.equals(InstrumentDetails.fromInstrument(registryInstrument.value())))) {
            context.previewStack().set(DataComponents.INSTRUMENT, new InstrumentComponent(registryInstrument));
            return;
        }

        Holder<SoundEvent> soundEvent = this.resolveSoundEvent(context, details);
        if (soundEvent == null) return;

        Float useDuration = ValidationUtil.parseFloat(details.useDuration(), ItemEditorText.str("special.misc.instrument.use_duration"), context.messages());
        Float range = ValidationUtil.parseFloat(details.range(), ItemEditorText.str("special.misc.instrument.range"), context.messages());
        if (useDuration == null || range == null) {
            return;
        }

        InstrumentComponent original = context.originalStack().get(DataComponents.INSTRUMENT);
        Instrument source = registryInstrument != null ? registryInstrument.value() : original != null ? original.instrument().value() : null;
        Component description = source != null && details.description().equals(TextComponentUtil.toMarkup(source.description()))
                ? source.description()
                : TextComponentUtil.parseMarkup(details.description());
        Integer durabilityDamage = context.intValue(details.durabilityDamage(), source != null ? source.durabilityDamage() : 0,
                "special.misc.instrument.durability_damage", 0, Integer.MAX_VALUE);
        if (durabilityDamage == null) {
            return;
        }
        Instrument instrument = new Instrument(soundEvent, useDuration, range, durabilityDamage, description);
        context.setValidated(DataComponents.INSTRUMENT, new InstrumentComponent(Holder.direct(instrument)), "");
    }

    private Holder<SoundEvent> resolveSoundEvent(SpecialDataApplyContext context, InstrumentDetails details) {
        InstrumentComponent original = context.originalStack().get(DataComponents.INSTRUMENT);
        if (original != null && Objects.equals(details.soundEventId(), context.baselineSpecial().instrumentSoundEventId)
                && Objects.equals(details.soundRange(), context.baselineSpecial().instrumentSoundRange)) {
            return original.instrument().value().soundEvent();
        }

        Identifier id = IdFieldNormalizer.parse(details.soundEventId());
        if (id == null) {
            context.messages().add(ValidationMessage.error(
                    ItemEditorText.str("validation.registry_missing", ItemEditorText.str("special.misc.instrument.sound_event"), details.soundEventId())));
            return null;
        }
        if (!details.soundRange().isBlank()) {
            String label = ItemEditorText.str("special.misc.instrument.sound_range");
            Float range = ValidationUtil.parseFloat(details.soundRange(), label, context.messages());
            if (range == null) return null;
            if (!Float.isFinite(range) || range < 0) {
                context.messages().add(ValidationMessage.error(ItemEditorText.str("preview.validation.component_failed", label)));
                return null;
            }
            return Holder.direct(SoundEvent.createFixedRangeEvent(id, range));
        }

        Holder<SoundEvent> registrySound = RegistryUtil.resolveHolder(context.registryAccess().lookupOrThrow(Registries.SOUND_EVENT), id.toString());
        if (registrySound != null) {
            return registrySound;
        }

        return Holder.direct(SoundEvent.createVariableRangeEvent(id));
    }

    private boolean matchesBaseline(SpecialDataApplyContext context, InstrumentDetails details) {
        return Objects.equals(context.special().instrumentId, context.baselineSpecial().instrumentId)
                && Objects.equals(details, InstrumentDetails.fromSpecial(context.baselineSpecial()));
    }

    private Holder<Instrument> resolveRegistryInstrument(SpecialDataApplyContext context) {
        if (context.special().instrumentId.isBlank()) {
            return null;
        }

        return RegistryUtil.resolveRequiredHolder(context.registryAccess().lookupOrThrow(Registries.INSTRUMENT),
                IdFieldNormalizer.normalize(context.special().instrumentId), ItemEditorText.str("special.misc.instrument.id"), context.messages());
    }
}
