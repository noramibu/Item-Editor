package me.noramibu.itemeditor.editor;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import me.noramibu.itemeditor.editor.ItemEditorFieldReset.Binding;
import me.noramibu.itemeditor.util.RegistryUtil;
import me.noramibu.itemeditor.util.ValidationUtil;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.animal.cow.MushroomCow;
import net.minecraft.world.entity.animal.equine.Llama;
import net.minecraft.world.entity.animal.equine.Variant;
import net.minecraft.world.entity.animal.fox.Fox;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.entity.animal.rabbit.Rabbit;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;

public final class EntityVariantFields {

    public static final Field<?> CAT_COLLAR = enumField("cat_collar", () -> DataComponents.CAT_COLLAR, DyeColor::values,
            new Binding<>(state -> state.special.entityCatCollar, (state, value) -> state.special.entityCatCollar = value));
    public static final Field<?> CAT_VARIANT = holder("cat_variant", () -> DataComponents.CAT_VARIANT, Registries.CAT_VARIANT,
            new Binding<>(state -> state.special.entityCatVariant, (state, value) -> state.special.entityCatVariant = value));
    public static final Field<?> CAT_SOUND_VARIANT = holder("cat_sound_variant", () -> DataComponents.CAT_SOUND_VARIANT, Registries.CAT_SOUND_VARIANT,
            new Binding<>(state -> state.special.entityCatSoundVariant, (state, value) -> state.special.entityCatSoundVariant = value));
    public static final Field<?> CHICKEN_VARIANT = holder("chicken_variant", () -> DataComponents.CHICKEN_VARIANT, Registries.CHICKEN_VARIANT,
            new Binding<>(state -> state.special.entityChickenVariant, (state, value) -> state.special.entityChickenVariant = value));
    public static final Field<?> CHICKEN_SOUND_VARIANT = holder("chicken_sound_variant", () -> DataComponents.CHICKEN_SOUND_VARIANT,
            Registries.CHICKEN_SOUND_VARIANT,
            new Binding<>(state -> state.special.entityChickenSoundVariant, (state, value) -> state.special.entityChickenSoundVariant = value));
    public static final Field<?> COW_VARIANT = holder("cow_variant", () -> DataComponents.COW_VARIANT, Registries.COW_VARIANT,
            new Binding<>(state -> state.special.entityCowVariant, (state, value) -> state.special.entityCowVariant = value));
    public static final Field<?> COW_SOUND_VARIANT = holder("cow_sound_variant", () -> DataComponents.COW_SOUND_VARIANT, Registries.COW_SOUND_VARIANT,
            new Binding<>(state -> state.special.entityCowSoundVariant, (state, value) -> state.special.entityCowSoundVariant = value));
    public static final Field<?> FOX_VARIANT = enumField("fox_variant", () -> DataComponents.FOX_VARIANT, Fox.Variant::values,
            new Binding<>(state -> state.special.entityFoxVariant, (state, value) -> state.special.entityFoxVariant = value));
    public static final Field<?> FROG_VARIANT = holder("frog_variant", () -> DataComponents.FROG_VARIANT, Registries.FROG_VARIANT,
            new Binding<>(state -> state.special.entityFrogVariant, (state, value) -> state.special.entityFrogVariant = value));
    public static final Field<?> HORSE_VARIANT = enumField("horse_variant", () -> DataComponents.HORSE_VARIANT, Variant::values,
            new Binding<>(state -> state.special.entityHorseVariant, (state, value) -> state.special.entityHorseVariant = value));
    public static final Field<?> LLAMA_VARIANT = enumField("llama_variant", () -> DataComponents.LLAMA_VARIANT, Llama.Variant::values,
            new Binding<>(state -> state.special.entityLlamaVariant, (state, value) -> state.special.entityLlamaVariant = value));
    public static final Field<?> MOOSHROOM_VARIANT = enumField("mooshroom_variant", () -> DataComponents.MOOSHROOM_VARIANT, MushroomCow.Variant::values,
            new Binding<>(state -> state.special.entityMooshroomVariant, (state, value) -> state.special.entityMooshroomVariant = value));
    public static final Field<?> PARROT_VARIANT = enumField("parrot_variant", () -> DataComponents.PARROT_VARIANT, Parrot.Variant::values,
            new Binding<>(state -> state.special.entityParrotVariant, (state, value) -> state.special.entityParrotVariant = value));
    public static final Field<?> PIG_VARIANT = holder("pig_variant", () -> DataComponents.PIG_VARIANT, Registries.PIG_VARIANT,
            new Binding<>(state -> state.special.entityPigVariant, (state, value) -> state.special.entityPigVariant = value));
    public static final Field<?> PIG_SOUND_VARIANT = holder("pig_sound_variant", () -> DataComponents.PIG_SOUND_VARIANT, Registries.PIG_SOUND_VARIANT,
            new Binding<>(state -> state.special.entityPigSoundVariant, (state, value) -> state.special.entityPigSoundVariant = value));
    public static final Field<?> RABBIT_VARIANT = enumField("rabbit_variant", () -> DataComponents.RABBIT_VARIANT, Rabbit.Variant::values,
            new Binding<>(state -> state.special.entityRabbitVariant, (state, value) -> state.special.entityRabbitVariant = value));
    public static final Field<?> SHEEP_COLOR = enumField("sheep_color", () -> DataComponents.SHEEP_COLOR, DyeColor::values,
            new Binding<>(state -> state.special.entitySheepColor, (state, value) -> state.special.entitySheepColor = value));
    public static final Field<?> SHULKER_COLOR = enumField("shulker_color", () -> DataComponents.SHULKER_COLOR, DyeColor::values,
            new Binding<>(state -> state.special.entityShulkerColor, (state, value) -> state.special.entityShulkerColor = value));
    public static final Field<?> VILLAGER_VARIANT = holder("villager_variant", () -> DataComponents.VILLAGER_VARIANT, Registries.VILLAGER_TYPE,
            new Binding<>(state -> state.special.entityVillagerVariant, (state, value) -> state.special.entityVillagerVariant = value));
    public static final Field<?> WOLF_COLLAR = enumField("wolf_collar", () -> DataComponents.WOLF_COLLAR, DyeColor::values,
            new Binding<>(state -> state.special.entityWolfCollar, (state, value) -> state.special.entityWolfCollar = value));
    public static final Field<?> WOLF_SOUND_VARIANT = holder("wolf_sound_variant", () -> DataComponents.WOLF_SOUND_VARIANT, Registries.WOLF_SOUND_VARIANT,
            new Binding<>(state -> state.special.entityWolfSoundVariant, (state, value) -> state.special.entityWolfSoundVariant = value));
    public static final Field<?> WOLF_VARIANT = holder("wolf_variant", () -> DataComponents.WOLF_VARIANT, Registries.WOLF_VARIANT,
            new Binding<>(state -> state.special.entityWolfVariant, (state, value) -> state.special.entityWolfVariant = value));
    public static final Field<?> ZOMBIE_NAUTILUS_VARIANT = holder("zombie_nautilus_variant", () -> DataComponents.ZOMBIE_NAUTILUS_VARIANT,
            Registries.ZOMBIE_NAUTILUS_VARIANT,
            new Binding<>(state -> state.special.entityZombieNautilusVariant, (state, value) -> state.special.entityZombieNautilusVariant = value));

    public static final List<Field<?>> ALL = List.of(CAT_COLLAR, CAT_VARIANT, CAT_SOUND_VARIANT, CHICKEN_VARIANT, CHICKEN_SOUND_VARIANT, COW_VARIANT,
            COW_SOUND_VARIANT, FOX_VARIANT, FROG_VARIANT, HORSE_VARIANT, LLAMA_VARIANT, MOOSHROOM_VARIANT, PARROT_VARIANT, PIG_VARIANT, PIG_SOUND_VARIANT,
            RABBIT_VARIANT, SHEEP_COLOR, SHULKER_COLOR, VILLAGER_VARIANT, WOLF_COLLAR, WOLF_SOUND_VARIANT, WOLF_VARIANT, ZOMBIE_NAUTILUS_VARIANT);

    private EntityVariantFields() {}

    public record Field<T>(String name, Supplier<DataComponentType<T>> componentType, Binding<String> binding, Function<RegistryAccess, List<String>> entries,
            Function<T, Optional<String>> encode, BiFunction<RegistryAccess, String, T> decode) {

        public String key() {
            return "special.entity_variant." + name;
        }

        public DataComponentType<T> component() {
            return componentType.get();
        }

        public void read(ItemStack stack, ItemEditorState state) {
            T value = stack.get(component());
            if (value != null) {
                encode.apply(value).ifPresent(id -> binding.write().accept(state, id));
            }
        }
    }

    private static <T> Field<Holder<T>> holder(String name, Supplier<DataComponentType<Holder<T>>> component, ResourceKey<Registry<T>> registry,
            Binding<String> binding) {
        return new Field<>(name, component, binding, access -> RegistryUtil.ids(access.lookupOrThrow(registry)),
                value -> value.unwrapKey().map(key -> key.identifier().toString()),
                (access, id) -> RegistryUtil.resolveHolder(access.lookupOrThrow(registry), id));
    }

    private static <T extends Enum<T> & StringRepresentable> Field<T> enumField(String name, Supplier<DataComponentType<T>> component, Supplier<T[]> values,
            Binding<String> binding) {
        return new Field<>(name, component, binding, access -> Arrays.stream(values.get()).map(StringRepresentable::getSerializedName).toList(),
                value -> Optional.of(value.getSerializedName()),
                (access, id) -> ValidationUtil.parseSerializedEnum(id, values.get(), StringRepresentable::getSerializedName));
    }
}
