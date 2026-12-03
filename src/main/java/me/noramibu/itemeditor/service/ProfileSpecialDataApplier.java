package me.noramibu.itemeditor.service;

import com.google.common.collect.LinkedListMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import java.util.Objects;
import java.util.UUID;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.HeadTextureUtil;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.util.Util;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.component.ResolvableProfile;

final class ProfileSpecialDataApplier extends AbstractPreviewApplierSupport implements SpecialDataApplier {

    @Override
    public void apply(SpecialDataApplyContext context) {
        if (Objects.equals(context.special().profileName, context.baselineSpecial().profileName)
                && Objects.equals(context.special().profileUuid, context.baselineSpecial().profileUuid)
                && Objects.equals(context.special().profileTextureValue, context.baselineSpecial().profileTextureValue)
                && Objects.equals(context.special().profileTextureSignature, context.baselineSpecial().profileTextureSignature)) {
            this.restoreOriginalComponent(context.originalStack(), context.previewStack(), DataComponents.PROFILE);
            return;
        }

        String profileName = context.special().profileName.trim();
        String profileUuidRaw = context.special().profileUuid.trim();
        String textureInputRaw = context.special().profileTextureValue.trim();
        String textureSignature = context.special().profileTextureSignature.trim();

        if (profileName.isBlank() && profileUuidRaw.isBlank() && textureInputRaw.isBlank() && textureSignature.isBlank()) {
            ResolvableProfile original = context.originalStack().get(DataComponents.PROFILE);
            if (original != null && !original.skinPatch().equals(PlayerSkin.Patch.EMPTY)) {
                this.setProfile(context, ResolvableProfile.Static.EMPTY);
            } else {
                this.clearToPrototype(context.previewStack(), DataComponents.PROFILE);
            }
            return;
        }

        if (!profileName.isBlank() && !context.validate(ResolvableProfile.CODEC.encodeStart(NbtOps.INSTANCE, ResolvableProfile.createUnresolved(profileName)),
                ItemEditorText.str("special.misc.profile.name")))
            return;

        UUID profileUuid = null;
        if (!profileUuidRaw.isBlank()) {
            profileUuid = tryParseUuid(profileUuidRaw);
            if (profileUuid == null) {
                context.messages().add(ValidationMessage.error(ItemEditorText.str("validation.uuid", ItemEditorText.str("special.misc.profile.uuid"))));
                return;
            }
        }

        String textureValue = "";
        if (!textureInputRaw.isBlank()) {
            textureValue = HeadTextureUtil.normalizeTextureInput(textureInputRaw);
            if (!HeadTextureUtil.isBase64(textureValue)) {
                context.messages().add(ValidationMessage.error(ItemEditorText.str("preview.validation.profile_texture")));
                textureValue = "";
            }
        }

        var mutableProperties = LinkedListMultimap.<String, Property>create();
        ResolvableProfile original = context.originalStack().get(DataComponents.PROFILE);
        if (original != null) mutableProperties.putAll(original.partialProfile().properties());
        if (!Objects.equals(context.special().profileTextureValue, context.baselineSpecial().profileTextureValue)
                || !Objects.equals(context.special().profileTextureSignature, context.baselineSpecial().profileTextureSignature)) {
            mutableProperties.removeAll("textures");
            if (!textureValue.isBlank())
                mutableProperties.put("textures",
                        textureSignature.isBlank() ? new Property("textures", textureValue) : new Property("textures", textureValue, textureSignature));
        }
        if (!mutableProperties.isEmpty() || profileUuid != null && !profileName.isBlank()) {
            this.setProfile(context, ResolvableProfile
                    .createResolved(new GameProfile(profileUuid == null ? Util.NIL_UUID : profileUuid, profileName, new PropertyMap(mutableProperties))));
            return;
        }

        if (!textureSignature.isBlank()) {
            context.messages().add(ValidationMessage.warning(ItemEditorText.str("preview.validation.profile_signature_without_texture")));
        }

        if (!profileName.isBlank()) {
            this.setProfile(context, ResolvableProfile.createUnresolved(profileName));
            return;
        }

        if (profileUuid != null) {
            this.setProfile(context, ResolvableProfile.createUnresolved(profileUuid));
        }
    }

    private void setProfile(SpecialDataApplyContext context, ResolvableProfile profile) {
        ResolvableProfile original = context.originalStack().get(DataComponents.PROFILE);
        if (original == null || original.skinPatch().equals(PlayerSkin.Patch.EMPTY)) {
            context.previewStack().set(DataComponents.PROFILE, profile);
            return;
        }
        var result = ResolvableProfile.CODEC.encodeStart(NbtOps.INSTANCE, profile)
                .flatMap(encoded -> PlayerSkin.Patch.MAP_CODEC.codec().encodeStart(NbtOps.INSTANCE, original.skinPatch())
                        .flatMap(patch -> ResolvableProfile.CODEC.parse(NbtOps.INSTANCE, ((CompoundTag) encoded).merge((CompoundTag) patch))));
        if (context.validate(result, "")) context.previewStack().set(DataComponents.PROFILE, result.getOrThrow());
    }

    private static UUID tryParseUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
