package me.noramibu.itemeditor.util;

import static me.noramibu.itemeditor.util.ItemEditorTypes.*;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import me.noramibu.itemeditor.editor.ValidationMessage;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.SnbtPrinterTagVisitor;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.DelegatingOps;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.level.block.entity.BlockEntityType;

public final class RawItemDataUtil {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Pattern SPECIAL_FLOATING_LITERAL = Pattern.compile("[+-]?(?:NaN|Infinity)[fd]?", Pattern.CASE_INSENSITIVE);

    private RawItemDataUtil() {}

    public static String serialize(ItemStack stack, RegistryAccess registryAccess) {
        return serialize(stack, registryAccess, false);
    }

    public static String serialize(ItemStack stack, RegistryAccess registryAccess, boolean showKnownDefaults) {
        return serialize(stack, registryAccess, showKnownDefaults, RawItemDataUtil::printTag);
    }

    public static String serializeJson(ItemStack stack, RegistryAccess registryAccess) {
        return serializeJson(stack, registryAccess, false);
    }

    public static String serializeJson(ItemStack stack, RegistryAccess registryAccess, boolean showKnownDefaults) {
        return serialize(stack, registryAccess, showKnownDefaults, tag -> {
            try {
                return GSON.toJson(NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, tag));
            } catch (RuntimeException exception) {
                return ItemEditorText.str("raw.serialize_failed", exceptionMessage(exception));
            }
        });
    }

    private static String serialize(ItemStack stack, RegistryAccess registryAccess, boolean showKnownDefaults, Function<Tag, String> format) {
        if (stack.isEmpty()) return ItemEditorText.str("raw.empty");
        DataResult<Tag> result = ItemStack.CODEC.encodeStart(registryAccess.createSerializationContext(NbtOps.INSTANCE), stack);
        return result.result().map(tag -> format.apply(withKnownDefaults(tag, showKnownDefaults))).orElseGet(() -> ItemEditorText.str("raw.serialize_failed",
                result.error().map(DataResult.Error::message).orElse(ItemEditorText.str("raw.unknown_error"))));
    }

    public static String serializeGiveCommand(ItemStack stack, RegistryAccess registryAccess) {
        return serializeCommand(stack, registryAccess, "/give @p ");
    }

    public static String serializeItemCommand(ItemStack stack, RegistryAccess registryAccess) {
        return serializeCommand(stack, registryAccess, "/item replace entity @s weapon.mainhand with ");
    }

    private static String serializeCommand(ItemStack stack, RegistryAccess registryAccess, String prefix) {
        if (stack == null || stack.isEmpty()) return "";
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        var patch = (CompoundTag) DataComponentPatch.CODEC.encodeStart(registryAccess.createSerializationContext(NbtOps.INSTANCE), stack.getComponentsPatch())
                .getOrThrow();
        String components = patch.entrySet().stream().map(entry -> entry.getKey().startsWith("!") ? entry.getKey() : entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining(","));
        return prefix + itemId + (components.isBlank() ? "" : "[" + components + "]") + " " + Math.max(1, stack.getCount());
    }

    private static String printTag(Tag tag) {
        return new SnbtPrinterTagVisitor().visit(tag);
    }

    public static ParseResult parse(String rawData, RegistryAccess registryAccess) {
        if (rawData == null || rawData.isBlank()) {
            return new ParseResult(null, ItemEditorText.str("raw.unknown_error"), -1, -1);
        }

        Tag parsedTag;
        try {
            parsedTag = parseSnbt(rawData);
        } catch (CommandSyntaxException exception) {
            int cursor = Math.clamp(exception.getCursor(), 0, rawData.length());
            int line = 1;
            int column = 1;
            for (int index = 0; index < cursor; index++) {
                if (rawData.charAt(index) == '\n') {
                    line++;
                    column = 1;
                } else {
                    column++;
                }
            }
            return new ParseResult(null, exception.getRawMessage().getString(), line, column);
        } catch (RuntimeException exception) {
            return new ParseResult(null, exceptionMessage(exception), -1, -1);
        }

        return parseItemTag(parsedTag, registryAccess);
    }

    public static ParseResult parseFlexible(String rawData, RegistryAccess registryAccess) {
        ParseResult snbt = parse(rawData, registryAccess);
        if (snbt.success()) {
            return snbt;
        }

        ParseResult json = parseJson(rawData, registryAccess);
        if (json.success()) {
            return json;
        }

        if (snbt.hasPosition()) {
            return snbt;
        }
        return new ParseResult(null, ItemEditorText.str("import.parse_failed_detail", snbt.error(), json.error()), -1, -1);
    }

    public static ParseResult parseTagFlexible(Tag tag, RegistryAccess registryAccess) {
        Tag effectiveTag = unwrapItemChild(tag);
        return parseItemTag(effectiveTag, registryAccess);
    }

    public static CompoundTag parseImportCompound(String rawData) throws CommandSyntaxException {
        Tag tag;
        try {
            tag = parseSnbt(rawData);
        } catch (CommandSyntaxException | RuntimeException syntaxFailure) {
            try {
                tag = parseJsonTag(rawData);
            } catch (RuntimeException jsonFailure) {
                syntaxFailure.addSuppressed(jsonFailure);
                throw syntaxFailure;
            }
        }
        if (tag instanceof CompoundTag compound) {
            return compound;
        }
        throw new IllegalArgumentException("Expected an NBT compound or JSON object");
    }

    private static ParseResult parseJson(String rawData, RegistryAccess registryAccess) {
        if (rawData == null || rawData.isBlank()) {
            return new ParseResult(null, ItemEditorText.str("raw.unknown_error"), -1, -1);
        }
        try {
            Tag converted = parseJsonTag(rawData);
            if (converted == null) {
                return new ParseResult(null, ItemEditorText.str("raw.unknown_error"), -1, -1);
            }
            return parseItemTag(unwrapItemChild(converted), registryAccess);
        } catch (RuntimeException exception) {
            return new ParseResult(null, exceptionMessage(exception), -1, -1);
        }
    }

    private static Tag parseJsonTag(String rawData) {
        JsonElement json = GSON.fromJson(rawData, JsonElement.class);
        return json == null ? null : JsonOps.INSTANCE.convertTo(NbtOps.INSTANCE, json);
    }

    private static Tag unwrapItemChild(Tag tag) {
        if (tag instanceof CompoundTag compound) {
            return compound.getCompound("item").map(child -> (Tag) child).orElse(tag);
        }
        return tag;
    }

    private static ParseResult parseItemTag(Tag tag, RegistryAccess registryAccess) {
        if (tag instanceof CompoundTag item && isLegacyItem(item)) {
            return new ParseResult(null, "Legacy item data requires migration before decoding", -1, -1);
        }
        DataResult<ItemStack> result = ItemStack.CODEC.parse(registryAccess.createSerializationContext(NbtOps.INSTANCE), tag);

        return result.result().map(stack -> new ParseResult(stack, null, -1, -1))
                .orElseGet(() -> new ParseResult(null, result.error().map(DataResult.Error::message).orElse(ItemEditorText.str("raw.unknown_error")), -1, -1));
    }

    public static boolean isLegacyItem(CompoundTag tag) {
        return tag.contains("tag") || tag.contains("Count");
    }

    private static String exceptionMessage(RuntimeException exception) {
        return exception.getMessage() == null ? ItemEditorText.str("raw.unknown_error") : exception.getMessage();
    }

    private static Tag parseSnbt(String rawData) throws CommandSyntaxException {
        var parser = TagParser.create(NbtOps.INSTANCE);
        if (!SPECIAL_FLOATING_LITERAL.matcher(rawData).find()) return parser.parseFully(rawData);

        String prefix = "itemeditor_literal_";
        while (rawData.contains(prefix))
            prefix += "_";
        var literals = new HashMap<String, Tag>();
        var output = new StringBuilder(rawData.length());
        try {
            for (int index = 0; index < rawData.length();) {
                int end = index + 1;
                Tag literal = null;
                char value = rawData.charAt(index);
                if (value == '"' || value == '\'') {
                    end = RawTextScan.quotedEnd(rawData, index + 1, value) + 1;
                    if (end == 0) return parser.parseFully(rawData);
                    literal = parser.parseFully(rawData.substring(index, end));
                    if (literal instanceof StringTag string && string.value().isEmpty()) literal = null;
                } else if (!isSnbtDelimiter(value)) {
                    while (end < rawData.length() && !isSnbtDelimiter(rawData.charAt(end)))
                        end++;
                    int next = end;
                    while (next < rawData.length() && Character.isWhitespace(rawData.charAt(next)))
                        next++;
                    if (next == rawData.length() || rawData.charAt(next) != ':') {
                        literal = specialFloatingLiteral(rawData.substring(index, end));
                    }
                }

                if (literal == null) {
                    output.append(rawData, index, end);
                } else {
                    String key = prefix + literals.size();
                    literals.put(key, literal);
                    output.append(key);
                }
                index = end;
            }
            var ops = new DelegatingOps<Tag>(NbtOps.INSTANCE) {
                @Override
                public Tag createString(String value) {
                    Tag literal = literals.get(value);
                    return literal == null ? super.createString(value) : literal;
                }
            };
            return TagParser.create(ops).parseFully(output.toString());
        } catch (CommandSyntaxException failure) {
            parser.parseFully(rawData);
            throw failure;
        }
    }

    private static boolean isSnbtDelimiter(char value) {
        return Character.isWhitespace(value) || "{}[],:;()\"'".indexOf(value) >= 0;
    }

    private static Tag specialFloatingLiteral(String value) {
        if (!SPECIAL_FLOATING_LITERAL.matcher(value).matches()) return null;
        String token = value.toLowerCase(Locale.ROOT);
        double number = token.contains("nan") ? Double.NaN : token.startsWith("-") ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        return token.endsWith("f") ? FloatTag.valueOf((float) number) : DoubleTag.valueOf(number);
    }

    public static List<ValidationMessage> validatePreviewStack(ItemStack preview) {
        List<ValidationMessage> messages = new ArrayList<>();
        for (var type : List.of(DataComponents.ENTITY_DATA, DataComponents.BLOCK_ENTITY_DATA)) {
            var data = preview.get(type);
            String error = data == null ? null : networkNbtError(networkNbtUsage(data.copyTagWithoutId()));
            if (error != null) {
                messages.add(ValidationMessage.error(ItemEditorText.str("preview.validation.component_failed", type + ": " + error)));
            }
        }
        boolean runtimeValid = validateSpawnerEntityReferences(preview, messages);
        if (!runtimeValid) {
            return messages;
        }

        ItemStack strictTarget = preview;
        int maxStackSize = preview.getMaxStackSize();
        if (preview.getCount() > maxStackSize) {
            messages.add(ValidationMessage.error(ItemEditorText.str("preview.validation.count_exceeds_max", preview.getCount(), maxStackSize)));
            strictTarget = preview.copyWithCount(maxStackSize);
        }

        DataResult<ItemStack> strictResult = ItemStack.validateStrict(strictTarget);
        strictResult.resultOrPartial(problem -> messages.add(ValidationMessage.error(ItemEditorText.str("preview.validation.component_failed", problem))));
        return messages;
    }

    public static long networkNbtUsage(CompoundTag tag) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeNbt(tag);
            var accounter = NbtAccounter.unlimitedHeap();
            buffer.readNbt(accounter);
            return accounter.getUsage();
        } catch (RuntimeException exception) {
            return -1;
        } finally {
            buffer.release();
        }
    }

    public static String networkNbtError(long usage) {
        if (usage < 0) return ItemEditorText.str("raw.unknown_error");
        long limit = NbtAccounter.DEFAULT_NBT_QUOTA;
        return usage <= limit ? null : ItemEditorText.str("display.lore.image_art.nbt_too_large", usage, limit, usage - limit);
    }

    public static String format(String rawData, RegistryAccess registryAccess, boolean showKnownDefaults) {
        ParseResult parsed = parse(rawData, registryAccess);
        return parsed.success() ? serialize(parsed.stack(), registryAccess, showKnownDefaults) : rawData;
    }

    public static String minify(String rawData) {
        if (rawData == null || rawData.isEmpty()) {
            return "";
        }

        StringBuilder output = new StringBuilder(rawData.length());
        for (int index = 0; index < rawData.length(); index++) {
            char value = rawData.charAt(index);
            if (value == '"' || value == '\'') {
                index = RawTextScan.appendQuoted(output, rawData, index);
                continue;
            }

            if (!Character.isWhitespace(value)) {
                output.append(value);
            }
        }

        return output.toString();
    }

    public record ParseResult(ItemStack stack, String error, int line, int column) {
        public boolean success() {
            return this.stack != null && this.error == null;
        }

        public boolean hasPosition() {
            return this.line > 0 && this.column > 0;
        }
    }

    private static Tag withKnownDefaults(Tag source, boolean showKnownDefaults) {
        if (!showKnownDefaults) {
            return source;
        }

        Tag copy = source.copy();
        if (copy instanceof CompoundTag compoundTag) {
            applyKnownDefaults(compoundTag);
        }
        return copy;
    }

    private static void applyKnownDefaults(CompoundTag itemTag) {
        var componentsOptional = itemTag.getCompound("components");
        if (componentsOptional.isEmpty()) {
            return;
        }

        CompoundTag components = componentsOptional.get();
        applyFoodDefaults(components);
        applyConsumableDefaults(components);
    }

    private static void applyFoodDefaults(CompoundTag components) {
        var foodOptional = components.getCompound("minecraft:food");
        if (foodOptional.isEmpty()) {
            return;
        }

        CompoundTag food = foodOptional.get();
        if (!food.contains("can_always_eat")) {
            food.putBoolean("can_always_eat", false);
        }
    }

    private static void applyConsumableDefaults(CompoundTag components) {
        var consumableOptional = components.getCompound("minecraft:consumable");
        if (consumableOptional.isEmpty()) {
            return;
        }

        CompoundTag consumable = consumableOptional.get();
        if (!consumable.contains("consume_seconds")) {
            consumable.putFloat("consume_seconds", 1.6f);
        }
        if (!consumable.contains("animation")) {
            consumable.putString("animation", "eat");
        }
        if (!consumable.contains("sound")) {
            consumable.putString("sound", "minecraft:entity.generic.eat");
        }
        if (!consumable.contains("has_consume_particles")) {
            consumable.putBoolean("has_consume_particles", true);
        }
        if (!consumable.contains("on_consume_effects")) {
            consumable.put("on_consume_effects", new ListTag());
        }
    }

    private static boolean validateSpawnerEntityReferences(ItemStack preview, List<ValidationMessage> messages) {
        TypedEntityData<BlockEntityType<?>> blockEntityData = preview.get(DataComponents.BLOCK_ENTITY_DATA);
        if (blockEntityData == null || blockEntityData.type() != MOB_SPAWNER) {
            return true;
        }

        boolean valid = true;
        CompoundTag blockTag = blockEntityData.copyTagWithoutId();

        CompoundTag spawnData = blockTag.getCompoundOrEmpty("SpawnData");
        CompoundTag spawnDataEntity = spawnData.getCompoundOrEmpty("entity");
        String spawnEntityId = spawnDataEntity.getStringOr("id", "");
        if (spawnEntityId.isBlank()) {
            spawnEntityId = spawnData.getStringOr("id", "");
        }
        valid &= validateEntityTypeId(spawnEntityId, messages);

        ListTag potentials = blockTag.getListOrEmpty("SpawnPotentials");
        for (int index = 0; index < potentials.size(); index++) {
            CompoundTag potential = potentials.getCompoundOrEmpty(index);
            CompoundTag dataTag = potential.getCompoundOrEmpty("data");
            CompoundTag entityTag = dataTag.getCompoundOrEmpty("entity");
            String entityId = entityTag.getStringOr("id", "");
            if (entityId.isBlank()) {
                entityId = dataTag.getStringOr("id", "");
            }
            valid &= validateEntityTypeId(entityId, messages);
        }

        return valid;
    }

    private static boolean validateEntityTypeId(String entityIdRaw, List<ValidationMessage> messages) {
        if (entityIdRaw == null || entityIdRaw.isBlank()) {
            return true;
        }
        Identifier entityId = IdFieldNormalizer.parse(entityIdRaw);
        if (entityId != null && BuiltInRegistries.ENTITY_TYPE.containsKey(entityId)) {
            return true;
        }
        messages.add(ValidationMessage.error(ItemEditorText.str("validation.registry_missing", ItemEditorText.str("common.entity_id"), entityIdRaw)));
        return false;
    }
}
