package me.noramibu.itemeditor.util;

import me.noramibu.itemeditor.editor.ItemEditorState;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.Instrument;

public record InstrumentDetails(String description, String soundEventId, String soundRange, String useDuration, String range, String durabilityDamage) {
    public static InstrumentDetails fromInstrument(Instrument instrument) {
        return new InstrumentDetails(TextComponentUtil.toMarkup(instrument.description()), soundEventId(instrument.soundEvent()),
                instrument.soundEvent().value().fixedRange().map(ValidationUtil::trimTrailingZeros).orElse(""),
                ValidationUtil.trimTrailingZeros(instrument.useDuration()), ValidationUtil.trimTrailingZeros(instrument.range()),
                Integer.toString(instrument.durabilityDamage()));
    }

    public static InstrumentDetails fromSpecial(ItemEditorState.SpecialData special) {
        return new InstrumentDetails(special.instrumentDescription, special.instrumentSoundEventId, special.instrumentSoundRange, special.instrumentUseDuration,
                special.instrumentRange, special.instrumentDurabilityDamage);
    }

    public void applyTo(ItemEditorState.SpecialData special) {
        special.instrumentDescription = this.description;
        special.instrumentSoundEventId = this.soundEventId;
        special.instrumentSoundRange = this.soundRange;
        special.instrumentUseDuration = this.useDuration;
        special.instrumentRange = this.range;
        special.instrumentDurabilityDamage = this.durabilityDamage;
    }

    public boolean isBlank() {
        return this.description.isBlank() && this.soundEventId.isBlank() && this.soundRange.isBlank() && this.useDuration.isBlank() && this.range.isBlank()
                && this.durabilityDamage.isBlank();
    }

    private static String soundEventId(Holder<SoundEvent> soundEvent) {
        return soundEvent.unwrapKey().map(key -> key.identifier().toString()).orElseGet(() -> soundEvent.value().location().toString());
    }
}
