package me.noramibu.itemeditor.editor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import me.noramibu.itemeditor.util.TextComponentUtil;
import me.noramibu.itemeditor.util.ValidationUtil;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.dispenser.DispenseBehavior;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.DropChances;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.block.entity.BannerPattern;
import net.minecraft.world.level.block.entity.BannerPatternLayers;

public final class ItemEditorState {

    public final Set<DataComponentType<?>> removedComponents = new LinkedHashSet<>();

    public String customName = "";
    public String count = "1";
    public String currentDamage = "";
    public String maxDamage = "";
    public String repairCost = "";
    public boolean unbreakable;
    public String glintOverride = "";
    public String rarity = "";
    public String itemModelId = "";
    public String customModelFloat = "";
    public String customModelFlags = "";
    public String customModelString = "";
    public String customModelColor = "";
    public final List<CompoundTag> canBreakPredicates = new ArrayList<>();
    public boolean canBreakAnyBlock;
    public boolean canBreakShowInTooltip = true;
    public boolean canBreakCollapsed = true;
    public final List<CompoundTag> canPlaceOnPredicates = new ArrayList<>();
    public boolean canPlaceOnAnyBlock;
    public boolean canPlaceOnShowInTooltip = true;
    public boolean canPlaceOnCollapsed = true;
    public String splitTooltipLines = "";
    public boolean hideTooltip;
    public final Set<String> hiddenTooltipComponents = new LinkedHashSet<>();
    public final List<LoreLineDraft> loreLines = new ArrayList<>();
    public final List<AttributeModifierDraft> attributeModifiers = new ArrayList<>();
    public final List<EnchantmentDraft> enchantments = new ArrayList<>();
    public final List<EnchantmentDraft> storedEnchantments = new ArrayList<>();
    public boolean unsafeEnchantments;
    public boolean rawEditorEdited;
    public String rawEditorText = "";
    public boolean rawEditorShowDefaults;
    public boolean rawEditorAutocompleteDisabled;
    public boolean rawEditorWordWrap = true;
    public int rawEditorFontSizePercent = 100;
    public int uiRawEditorCursor;
    public int uiRawEditorSelectionCursor;
    public double uiRawEditorScrollAmount;
    public boolean uiRawEditorOptionsExpanded;
    public boolean uiRenderObjectsInCustomName = true;
    public boolean uiRenderObjectsInLore = true;
    public boolean uiRenderObjectsInBook = true;
    public boolean uiRenderObjectsInSign = true;
    public boolean uiCategoriesRailCollapsed;
    public boolean uiPreviewRailCollapsed;
    public boolean uiPreviewTooltipCollapsed;
    public boolean uiPreviewValidationCollapsed;
    public boolean uiGeneralIdentityCollapsed;
    public boolean uiGeneralDurabilityCollapsed;
    public boolean uiGeneralVisualOverridesCollapsed;
    public boolean uiGeneralItemModelCollapsed;
    public boolean uiGeneralAdventureCollapsed = true;
    public final List<RawEditorHistoryEntry> uiRawEditorUndoHistory = new ArrayList<>();
    public final List<RawEditorHistoryEntry> uiRawEditorRedoHistory = new ArrayList<>();
    public final BookData book = new BookData();
    public final SpecialData special = new SpecialData();

    public static final class LoreLineDraft {
        public String rawText = "";
        public final TextStyleDraft style = new TextStyleDraft();
        public Component originalComponent;

        public static LoreLineDraft fromComponent(Component component) {
            LoreLineDraft draft = new LoreLineDraft();
            draft.rawText = TextComponentUtil.toMarkup(component);
            draft.style.readFrom(component.getStyle());
            draft.originalComponent = component.copy();
            return draft;
        }
    }

    public static final class TextStyleDraft {
        public String colorHex = "";
        public String shadowColorHex = "";
        public boolean bold;
        public boolean italic;
        public boolean underlined;
        public boolean strikethrough;
        public boolean obfuscated;

        public void readFrom(Style style) {
            if (style.getColor() != null) {
                this.colorHex = ValidationUtil.toHex(style.getColor().getValue());
            }
            if (style.getShadowColor() != null) {
                this.shadowColorHex = ValidationUtil.toHex(style.getShadowColor());
            }
            this.bold = style.isBold();
            this.italic = style.isItalic();
            this.underlined = style.isUnderlined();
            this.strikethrough = style.isStrikethrough();
            this.obfuscated = style.isObfuscated();
        }
    }

    public static final class AttributeModifierDraft {
        public String attributeId = "";
        public String modifierId = "";
        public String amount = "0";
        public String operation = AttributeModifier.Operation.ADD_VALUE.name();
        public String slotGroup = EquipmentSlotGroup.ANY.name();
        public ItemAttributeModifiers.Display display = ItemAttributeModifiers.Display.attributeModifiers();
        public Component displayText = Component.empty();
        public boolean uiCollapsed = true;

        public static AttributeModifierDraft fromEntry(ItemAttributeModifiers.Entry entry) {
            AttributeModifierDraft draft = new AttributeModifierDraft();
            draft.attributeId = entry.attribute().unwrapKey().map(key -> key.identifier().toString()).orElse("");
            draft.modifierId = entry.modifier().id().toString();
            draft.amount = String.valueOf(entry.modifier().amount());
            draft.operation = entry.modifier().operation().name();
            draft.slotGroup = entry.slot().name();
            draft.display = entry.display();
            if (entry.display() instanceof ItemAttributeModifiers.Display.OverrideText(var component)) draft.displayText = component.copy();
            return draft;
        }
    }

    public static final class EnchantmentDraft {
        public String enchantmentId = "";
        public String level = "1";
        public boolean uiCollapsed = true;

        public static EnchantmentDraft fromEntry(Holder<Enchantment> enchantment, int level) {
            EnchantmentDraft draft = new EnchantmentDraft();
            draft.enchantmentId = enchantment.unwrapKey().map(key -> key.identifier().toString()).orElse("");
            draft.level = Integer.toString(level);
            return draft;
        }
    }

    public static final class BookData {
        public boolean writtenBook;
        public String title = "";
        public String filteredTitle;
        public boolean uiFiltered;
        public String author = "";
        public String generation = "0";
        public final List<String> pages = new ArrayList<>();
        public final List<String> filteredPages = new ArrayList<>();
        public final List<Integer> pageOrigins = new ArrayList<>();

        public void addPage(int index, String raw, String filtered, int origin) {
            pages.add(index, raw);
            filteredPages.add(index, filtered);
            pageOrigins.add(index, origin);
        }

        public void removePage(int index) {
            pages.remove(index);
            filteredPages.remove(index);
            pageOrigins.remove(index);
        }

        public void swapPages(int from, int to) {
            Collections.swap(pages, from, to);
            Collections.swap(filteredPages, from, to);
            Collections.swap(pageOrigins, from, to);
        }

        public String pageText(int index) {
            String filtered = filteredPages.get(index);
            return uiFiltered && filtered != null ? filtered : pages.get(index);
        }

        public void pageText(int index, String text) {
            (uiFiltered ? filteredPages : pages).set(index, text);
        }

        public int selectedPage;
        public double miniMapScrollOffset;
    }

    public static final class RawEditorHistoryEntry {
        public String text = "";
        public int cursor;
        public int selection;
        public double scroll;

        public static RawEditorHistoryEntry of(String text, int cursor, int selection, double scroll) {
            RawEditorHistoryEntry entry = new RawEditorHistoryEntry();
            entry.text = text == null ? "" : text;
            entry.cursor = cursor;
            entry.selection = selection;
            entry.scroll = scroll;
            return entry;
        }
    }

    public static final class SpecialData {
        public String sulfurCubeContentTemplateSnbt = "";
        public boolean uiSulfurCubeContentCollapsed = true;
        public final Map<String, String> machineValues = new LinkedHashMap<>();
        public String cookingBurnTime = "";
        public String cookingSpeedMultiplier = "";
        public String brewingUses = "";
        public String brewingSpeedMultiplier = "";
        public String compostLayers = "";
        public String villagerFoodNutrition = "";
        public String mobVisibilityEntityTypes = "";
        public String mobVisibilityFactor = "";
        public String blockTransformerId = "";
        public String dispenseBehaviorPreset = "";
        public Holder<List<DispenseBehavior>> dispenseBehaviorOverride;
        public TypedEntityData<EntityType<?>> vehicleEntityDataOverride;
        public String potteryPatternId = "";
        public String cushionColor = "";
        public String interactAnimationType = "";
        public String interactAnimationDuration = "";
        public String instrumentDurabilityDamage = "";
        public boolean uiFuelCollapsed = true;
        public boolean uiItemBehaviorCollapsed = true;
        public boolean uiMobVisibilityCollapsed = true;
        public final List<ContainerEntryDraft> containerEntries = new ArrayList<>();
        public final List<ContainerEntryDraft> bundleEntries = new ArrayList<>();
        public int selectedBundleIndex = -1;
        public int bundleEditorPage;
        public String lockItemId = "";
        public String lockPredicateSnbt = "";
        public String lockKeyTemplateSnbt = "";
        public boolean lockMatchCount;
        public boolean lockMatchName;
        public boolean lockMatchLore;
        public boolean lockMatchEnchantments;
        public boolean lockMatchCustomData;
        public boolean lockMatchAllComponents;
        public String containerLootTableId = "";
        public String containerLootSeed = "";
        public final List<BeeOccupantDraft> beesOccupants = new ArrayList<>();
        public String potBackItemId = "";
        public String potBackTemplateSnbt = "";
        public String potLeftItemId = "";
        public String potLeftTemplateSnbt = "";
        public String potRightItemId = "";
        public String potRightTemplateSnbt = "";
        public String potFrontItemId = "";
        public String potFrontTemplateSnbt = "";

        public String foodNutrition = "";
        public String foodSaturation = "";
        public String foodCanAlwaysEat = "";
        public boolean uiFoodConsumableCollapsed = true;
        public String consumableConsumeSeconds = "";
        public String consumableAnimation = "";
        public String consumableSoundId = "";
        public String consumableHasParticles = "";
        public final List<ConsumableEffectDraft> consumableOnConsumeEffects = new ArrayList<>();
        public boolean useEffectsCanSprint;
        public boolean useEffectsInteractVibrations;
        public String useEffectsSpeedMultiplier = "";
        public String useRemainderItemId = "";
        public String useRemainderCount = "";
        public String useRemainderTemplateSnbt = "";
        public String useCooldownSeconds = "";
        public String useCooldownGroup = "";
        public boolean uiContainerMetadataCollapsed = true;
        public boolean uiCrossbowCollapsed = true;
        public boolean uiMapBasicCollapsed = true;
        public boolean uiMapAdvancedCollapsed = true;
        public boolean uiEquippableCollapsed = true;
        public boolean uiCombatEquipmentCollapsed = true;
        public boolean uiCustomDataCollapsed = true;
        public boolean uiBlockStateCollapsed = true;
        public boolean uiComponentTweaksNamingCollapsed = true;
        public boolean uiComponentTweaksRegistryCollapsed = true;
        public boolean uiCombatDamageResistantCollapsed = true;
        public boolean uiCombatBlocksAttacksCollapsed = true;
        public boolean uiCombatBehaviorCollapsed = true;
        public boolean uiDamageResistantTypesCollapsed;
        public boolean uiBlocksAttacksBypassedByTypesCollapsed;
        public final List<ChargedProjectileDraft> chargedProjectiles = new ArrayList<>();
        public String itemName = "";
        public String maxStackSize = "";
        public String minimumAttackCharge = "";
        public String enchantableValue = "";
        public String ominousBottleAmplifier = "";
        public String tooltipStyleId = "";
        public String damageTypeId = "";
        public String damageResistantTypeIds = "";
        public boolean allowDamageResistantTagExpansion;
        public String noteBlockSoundId = "";
        public String providesTrimMaterialId = "";
        public String providesBannerPatternsTagId = "";
        public String breakSoundId = "";
        public String paintingVariantId = "";
        public String blockStateProperties = "";
        public String blocksAttacksBlockDelaySeconds = "";
        public String blocksAttacksDisableCooldownScale = "";
        public String blocksAttacksBypassedByTypeIds = "";
        public boolean allowBlocksAttacksBypassedByTagExpansion;
        public String blocksAttacksItemDamageThreshold = "";
        public String blocksAttacksItemDamageBase = "";
        public String blocksAttacksItemDamageFactor = "";
        public String blocksAttacksBlockSoundId = "";
        public String blocksAttacksDisableSoundId = "";
        public final List<BlocksAttacksDamageReductionDraft> blocksAttacksDamageReductions = new ArrayList<>();
        public boolean deathProtection;
        public final List<ConsumableEffectDraft> deathProtectionEffects = new ArrayList<>();
        public boolean glider;
        public boolean intangibleProjectile;
        public String piercingDealsKnockback = "";
        public boolean piercingDismounts;
        public String piercingSoundId = "";
        public String piercingHitSoundId = "";
        public String kineticContactCooldownTicks = "";
        public String kineticDelayTicks = "";
        public String kineticForwardMovement = "";
        public String kineticDamageMultiplier = "";
        public String kineticSoundId = "";
        public String kineticHitSoundId = "";
        public String swingAnimationType = "";
        public String swingAnimationDuration = "";
        public String customDataSnbt = "";
        public final List<DebugStickStateDraft> debugStickStates = new ArrayList<>();
        public boolean uiDyeCollapsed = true;

        public final SignData sign = new SignData();

        public String spawnerDelay = "";
        public String spawnerMinSpawnDelay = "";
        public String spawnerMaxSpawnDelay = "";
        public String spawnerSpawnCount = "";
        public String spawnerMaxNearbyEntities = "";
        public String spawnerRequiredPlayerRange = "";
        public String spawnerSpawnRange = "";
        public final SpawnerSpawnDataDraft spawnerSpawnData = new SpawnerSpawnDataDraft();
        public boolean spawnerUsePotentials;
        public final List<SpawnerPotentialDraft> spawnerPotentials = new ArrayList<>();

        public String commandBlockItemId = "";
        public String commandBlockCommand = "";
        public String commandBlockCustomName = "";
        public boolean commandBlockAuto;
        public boolean commandBlockPowered;
        public boolean commandBlockConditionMet;
        public boolean commandBlockTrackOutput = true;
        public boolean commandBlockUpdateLastExecution = true;
        public String commandBlockSuccessCount = "";
        public String commandBlockLastExecution = "";
        public String commandBlockLastOutput = "";
        public CompoundTag commandBlockOriginalTag = new CompoundTag();
        public boolean uiCommandBlockRuntimeCollapsed = true;

        public boolean armorStandSmall;
        public boolean armorStandShowArms;
        public boolean armorStandNoBasePlate;
        public boolean armorStandInvisible;
        public boolean armorStandNoGravity;
        public boolean armorStandInvulnerable;
        public boolean armorStandCustomNameVisible;
        public boolean armorStandMarker;
        public String armorStandCustomName = "";
        public String armorStandExplosionImpact = "";
        public String armorStandExplosionGraceTime = "";
        public String armorStandInvulnerableTime = "";
        public String armorStandDisabledSlots = "";
        public String armorStandScale = "";
        public String armorStandHealth = "";
        public int armorStandSelectedPreset = -1;
        public final EntityEquipmentDraft armorStandEquipment = new EntityEquipmentDraft();
        public final List<EntityAttributeDraft> armorStandAttributes = new ArrayList<>();
        public boolean uiArmorStandAttributesCollapsed = true;
        public final ArmorStandPoseDraft armorStandPose = new ArmorStandPoseDraft();

        public boolean itemFrameInvisible;
        public boolean itemFrameFixed;
        public boolean itemFrameNoGravity;
        public boolean itemFrameInvulnerable;
        public String itemFrameInvulnerableTime = "";
        public boolean itemFrameCustomNameVisible;
        public String itemFrameCustomName = "";
        public String itemFrameRotation = "";
        public String itemFrameDropChance = "";
        public String itemFrameFacing = "";
        public ItemStack itemFrameItem = ItemStack.EMPTY;

        public final EntitySpawnDraft spawnEggEntity = new EntitySpawnDraft();
        public String spawnEggVillagerTypeId = "";
        public String spawnEggVillagerProfessionId = "";
        public String spawnEggVillagerLevel = "";
        public final List<VillagerTradeDraft> spawnEggVillagerTrades = new ArrayList<>();

        public String potionId = "";
        public String potionDurationScale = "";
        public String potionCustomColor = "";
        public String potionCustomName = "";
        public final List<PotionEffectDraft> potionEffects = new ArrayList<>();

        public final List<SuspiciousStewEffectDraft> stewEffects = new ArrayList<>();

        public String dyedColor = "";

        public String trimMaterialId = "";
        public String trimMaterialPaletteId = "";
        public String trimMaterialDescription = "";
        public String trimPatternId = "";

        public String profileName = "";
        public String profileUuid = "";
        public String profileTextureValue = "";
        public String profileTextureSignature = "";

        public String bucketAxolotlVariant = "";
        public String bucketSalmonSize = "";
        public String bucketTropicalPattern = "";
        public String bucketTropicalBaseColor = "";
        public String bucketTropicalPatternColor = "";
        public String bucketPuffState = "";
        public boolean bucketNoAi;
        public boolean bucketSilent;
        public boolean bucketNoGravity;
        public boolean bucketGlowing;
        public boolean bucketInvulnerable;
        public String bucketInvulnerableTime = "";
        public String bucketHealth = "";
        public final List<EntityAttributeDraft> bucketAttributes = new ArrayList<>();
        public boolean uiBucketAttributesCollapsed = true;
        public String bucketAge = "";
        public boolean bucketAgeLocked;
        public String bucketHuntingCooldown = "";

        public String entityCatCollar = "";
        public String entityCatVariant = "";
        public String entityCatSoundVariant = "";
        public String entityChickenVariant = "";
        public String entityChickenSoundVariant = "";
        public String entityCowVariant = "";
        public String entityCowSoundVariant = "";
        public String entityFoxVariant = "";
        public String entityFrogVariant = "";
        public String entityHorseVariant = "";
        public String entityLlamaVariant = "";
        public String entityMooshroomVariant = "";
        public String entityParrotVariant = "";
        public String entityPigVariant = "";
        public String entityPigSoundVariant = "";
        public String entityRabbitVariant = "";
        public String entitySheepColor = "";
        public String entityShulkerColor = "";
        public String entityVillagerVariant = "";
        public String entityWolfCollar = "";
        public String entityWolfSoundVariant = "";
        public String entityWolfVariant = "";
        public String entityZombieNautilusVariant = "";

        public String instrumentId = "";
        public String instrumentDescription = "";
        public String instrumentSoundEventId = "";
        public String instrumentSoundRange = "";
        public String instrumentUseDuration = "";
        public String instrumentRange = "";
        public String jukeboxSongId = "";

        public String mapPostProcessing = "";
        public String mapId = "";
        public final List<MapDecorationDraft> mapDecorations = new ArrayList<>();
        public boolean lodestoneEnabled;
        public boolean lodestoneTracked;
        public String lodestoneDimensionId = "";
        public String lodestoneX = "";
        public String lodestoneY = "";
        public String lodestoneZ = "";
        public String dyeColor = "";

        public String equippableSlot = "";
        public String equippableEquipSoundId = "";
        public String equippableShearingSoundId = "";
        public String equippableAssetId = "";
        public String equippableCameraOverlayId = "";
        public String equippableDispensable = "";
        public String equippableSwappable = "";
        public String equippableDamageOnHurt = "";
        public boolean equippableEquipOnInteract;
        public boolean equippableCanBeSheared;

        public String weaponItemDamagePerAttack = "";
        public String weaponDisableBlockingForSeconds = "";
        public String toolDefaultMiningSpeed = "";
        public String toolDamagePerBlock = "";
        public boolean toolCanDestroyBlocksInCreative;
        public final List<ToolRuleDraft> toolRules = new ArrayList<>();
        public final List<String> repairableItemIds = new ArrayList<>();
        public String attackRangeMinReach = "";
        public String attackRangeMaxReach = "";
        public String attackRangeMinCreativeReach = "";
        public String attackRangeMaxCreativeReach = "";
        public String attackRangeHitboxMargin = "";
        public String attackRangeMobFactor = "";

        public String bannerBaseColor = "";
        public final List<BannerLayerDraft> bannerLayers = new ArrayList<>();

        public String fireworkFlightDuration = "1";
        public final List<FireworkExplosionDraft> rocketExplosions = new ArrayList<>();
        public final FireworkExplosionDraft starExplosion = new FireworkExplosionDraft();

        public void loadContainerContents(ItemContainerContents contents) {
            this.containerEntries.clear();
            if (contents == null) {
                return;
            }

            var stacks = contents.itemCopies().iterator();
            for (int slot = 0; stacks.hasNext(); slot++) {
                ItemStack stack = stacks.next();
                if (stack.isEmpty()) {
                    continue;
                }
                this.containerEntries.add(ContainerEntryDraft.fromSnapshot(slot, stack));
            }
        }
    }

    public static final class SpawnerPotentialDraft {
        public final SpawnerSpawnDataDraft spawnData = new SpawnerSpawnDataDraft();
        public CompoundTag originalPotentialTag = new CompoundTag();
        public String weight = "1";
        public boolean uiCollapsed = true;

        public SpawnerPotentialDraft copy() {
            SpawnerPotentialDraft copy = new SpawnerPotentialDraft();
            copy.originalPotentialTag = this.originalPotentialTag.copy();
            copy.weight = this.weight;
            copy.uiCollapsed = this.uiCollapsed;
            copy.spawnData.copyFrom(this.spawnData);
            return copy;
        }
    }

    public static final class SpawnerSpawnDataDraft {
        public final EntitySpawnDraft entity = new EntitySpawnDraft();
        public String blockLightMin = "";
        public String blockLightMax = "";
        public String skyLightMin = "";
        public String skyLightMax = "";
        public CompoundTag originalDataTag = new CompoundTag();

        public void copyFrom(SpawnerSpawnDataDraft source) {
            if (source == this) {
                return;
            }
            this.entity.copyFrom(source.entity);
            this.blockLightMin = source.blockLightMin;
            this.blockLightMax = source.blockLightMax;
            this.skyLightMin = source.skyLightMin;
            this.skyLightMax = source.skyLightMax;
            this.originalDataTag = source.originalDataTag.copy();
        }
    }

    public static final class EntitySpawnDraft {
        public String entityId = "";
        public boolean noAi;
        public boolean silent;
        public boolean noGravity;
        public boolean glowing;
        public boolean invulnerable;
        public boolean persistenceRequired;
        public boolean customNameVisible;
        public String customName = "";
        public String health = "";
        public ItemStack itemEntityStack = ItemStack.EMPTY;
        public String itemEntityCount = "1";
        public String itemEntityAge = "";
        public String itemEntityPickupDelay = "";
        public String itemEntityOwner = "";
        public String itemEntityThrower = "";
        public final Map<String, String> displayValues = new LinkedHashMap<>();
        public ItemStack displayItemStack = ItemStack.EMPTY;
        public final List<EntityAttributeDraft> attributes = new ArrayList<>();
        public final List<PotionEffectDraft> effects = new ArrayList<>();
        public final EntityEquipmentDraft equipment = new EntityEquipmentDraft();
        public CompoundTag originalEntityTag = new CompoundTag();
        public final Map<String, String> entityTagEdits = new LinkedHashMap<>();
        public final EntitySpawnUiState ui = new EntitySpawnUiState();

        public void copyFrom(EntitySpawnDraft source) {
            if (source == this) {
                return;
            }
            this.copyDataFrom(source);
            this.ui.copyFrom(source.ui);
            this.equipment.uiCollapsed = source.equipment.uiCollapsed;
        }

        public void copyDataFrom(EntitySpawnDraft source) {
            if (source == this) {
                return;
            }
            this.entityId = source.entityId;
            this.entityTagEdits.clear();
            this.entityTagEdits.putAll(source.entityTagEdits);
            this.noAi = source.noAi;
            this.silent = source.silent;
            this.noGravity = source.noGravity;
            this.glowing = source.glowing;
            this.invulnerable = source.invulnerable;
            this.persistenceRequired = source.persistenceRequired;
            this.customNameVisible = source.customNameVisible;
            this.customName = source.customName;
            this.health = source.health;
            this.itemEntityStack = source.itemEntityStack == null ? ItemStack.EMPTY : source.itemEntityStack.copy();
            this.itemEntityCount = source.itemEntityCount;
            this.itemEntityAge = source.itemEntityAge;
            this.itemEntityPickupDelay = source.itemEntityPickupDelay;
            this.itemEntityOwner = source.itemEntityOwner;
            this.itemEntityThrower = source.itemEntityThrower;
            this.displayValues.clear();
            this.displayValues.putAll(source.displayValues);
            this.displayItemStack = source.displayItemStack == null ? ItemStack.EMPTY : source.displayItemStack.copy();
            this.attributes.clear();
            source.attributes.forEach(attribute -> this.attributes.add(attribute.copy()));
            this.effects.clear();
            source.effects.forEach(effect -> this.effects.add(effect.copy()));
            this.equipment.copyDataFrom(source.equipment);
            this.originalEntityTag = source.originalEntityTag.copy();
        }
    }

    public static final class EntitySpawnUiState {
        public final Set<String> expandedTagGroups = new HashSet<>();
        public boolean displayTransformCollapsed = true;
        public boolean displayRenderingCollapsed = true;
        public boolean attributesCollapsed = true;
        public boolean effectsCollapsed = true;

        private void copyFrom(EntitySpawnUiState source) {
            this.expandedTagGroups.clear();
            this.expandedTagGroups.addAll(source.expandedTagGroups);
            this.displayTransformCollapsed = source.displayTransformCollapsed;
            this.displayRenderingCollapsed = source.displayRenderingCollapsed;
            this.attributesCollapsed = source.attributesCollapsed;
            this.effectsCollapsed = source.effectsCollapsed;
        }
    }

    public static final class EntityAttributeDraft {
        public String attributeId = "";
        public String baseValue = "";
        public CompoundTag originalTag = new CompoundTag();

        public EntityAttributeDraft copy() {
            EntityAttributeDraft copy = new EntityAttributeDraft();
            copy.attributeId = this.attributeId;
            copy.baseValue = this.baseValue;
            copy.originalTag = this.originalTag.copy();
            return copy;
        }
    }

    public static final class EntityEquipmentDraft {
        private static final String DEFAULT_DROP_CHANCE = Float.toString(DropChances.DEFAULT_EQUIPMENT_DROP_CHANCE);

        private final EnumMap<EquipmentSlot, ItemStack> stacks = new EnumMap<>(EquipmentSlot.class);
        private final EnumMap<EquipmentSlot, String> dropChances = new EnumMap<>(EquipmentSlot.class);
        private final EnumSet<EquipmentSlot> editedSlots = EnumSet.noneOf(EquipmentSlot.class);
        public boolean uiCollapsed = true;

        public ItemStack stack(EquipmentSlot slot) {
            return this.stacks.getOrDefault(slot, ItemStack.EMPTY);
        }

        public void load(EquipmentSlot slot, ItemStack stack) {
            if (stack != null && !stack.isEmpty()) {
                this.stacks.put(slot, stack.copy());
            }
        }

        public void set(EquipmentSlot slot, ItemStack stack) {
            if (stack == null || stack.isEmpty()) {
                this.stacks.remove(slot);
            } else {
                this.stacks.put(slot, stack.copyWithCount(1));
            }
            this.editedSlots.add(slot);
        }

        public boolean edited(EquipmentSlot slot) {
            return this.editedSlots.contains(slot);
        }

        public String dropChance(EquipmentSlot slot) {
            return this.dropChances.getOrDefault(slot, DEFAULT_DROP_CHANCE);
        }

        public void setDropChance(EquipmentSlot slot, String chance) {
            String value = chance == null ? "" : chance.trim();
            if (value.isBlank() || DEFAULT_DROP_CHANCE.equals(value)) {
                this.dropChances.remove(slot);
            } else {
                this.dropChances.put(slot, value);
            }
        }

        public boolean isEmpty() {
            return this.stacks.isEmpty() && this.dropChances.isEmpty();
        }

        public void reset() {
            this.stacks.clear();
            this.dropChances.clear();
            this.editedSlots.clear();
        }

        private void copyDataFrom(EntityEquipmentDraft source) {
            this.reset();
            source.stacks.forEach((slot, stack) -> this.stacks.put(slot, stack.copy()));
            this.dropChances.putAll(source.dropChances);
            this.editedSlots.addAll(source.editedSlots);
        }
    }

    public static final class ArmorStandPoseDraft {
        public final RotationDraft head = new RotationDraft("0", "0");
        public final RotationDraft body = new RotationDraft("0", "0");
        public final RotationDraft leftArm = new RotationDraft("-10", "-10");
        public final RotationDraft rightArm = new RotationDraft("-15", "10");
        public final RotationDraft leftLeg = new RotationDraft("-1", "-1");
        public final RotationDraft rightLeg = new RotationDraft("1", "1");
    }

    public static final class RotationDraft {
        public String x;
        public String y = "0";
        public String z;

        private RotationDraft(String x, String z) {
            this.x = x;
            this.z = z;
        }
    }

    public static final class ContainerEntryDraft {
        public String slot = "0";
        public String itemId = "";
        public String count = "1";
        public ItemStack templateStack = ItemStack.EMPTY;

        public ItemStack createStack(Item item) {
            return this.templateStack != null && !this.templateStack.isEmpty() && this.templateStack.is(item) ? this.templateStack.copy() : new ItemStack(item);
        }

        public static ContainerEntryDraft fromSlot(int slotIndex, ItemStack stack) {
            return fromSnapshot(slotIndex, stack.copy());
        }

        private static ContainerEntryDraft fromSnapshot(int slotIndex, ItemStack snapshot) {
            ContainerEntryDraft draft = new ContainerEntryDraft();
            draft.slot = Integer.toString(slotIndex);
            draft.itemId = BuiltInRegistries.ITEM.getKey(snapshot.getItem()).toString();
            draft.count = Integer.toString(snapshot.getCount());
            draft.templateStack = snapshot;
            return draft;
        }
    }

    public static final class SignData {
        public final SignSideDraft front = new SignSideDraft();
        public final SignSideDraft back = new SignSideDraft();
        public boolean waxed;
        public boolean allowOpFeatures;
    }

    public static final class SignSideDraft {
        public final List<String> lines = new ArrayList<>();
        public final List<String> filteredLines = new ArrayList<>();
        public boolean uiFiltered;

        public List<String> editingLines() {
            return uiFiltered && !filteredLines.isEmpty() ? filteredLines : lines;
        }

        public List<String> writableLines() {
            if (uiFiltered && filteredLines.isEmpty()) filteredLines.addAll(lines);
            return uiFiltered ? filteredLines : lines;
        }

        public String color = DyeColor.BLACK.name();
        public boolean glowing;

        public SignSideDraft() {
            for (int index = 0; index < 4; index++) {
                this.lines.add("");
            }
        }
    }

    public static final class PotionEffectDraft {
        public PotionEffectDraft original;
        public String originalVisible = "";
        public String originalShowIcon = "";
        public String effectId = "";
        public String duration = "200";
        public String amplifier = "0";
        public boolean ambient;
        public String visible = "";
        public String showIcon = "";
        public CompoundTag originalTag = new CompoundTag();
        public boolean uiCollapsed = true;

        public PotionEffectDraft copy() {
            PotionEffectDraft copy = this.copyValues();
            copy.original = this.original == null ? null : this.original.copyValues();
            return copy;
        }

        private PotionEffectDraft copyValues() {
            PotionEffectDraft copy = new PotionEffectDraft();
            copy.originalVisible = this.originalVisible;
            copy.originalShowIcon = this.originalShowIcon;
            copy.effectId = this.effectId;
            copy.duration = this.duration;
            copy.amplifier = this.amplifier;
            copy.ambient = this.ambient;
            copy.visible = this.visible;
            copy.showIcon = this.showIcon;
            copy.originalTag = this.originalTag.copy();
            copy.uiCollapsed = this.uiCollapsed;
            return copy;
        }

        public boolean hasSameValues(PotionEffectDraft other) {
            return other != null && Objects.equals(this.effectId, other.effectId) && Objects.equals(this.duration, other.duration)
                    && Objects.equals(this.amplifier, other.amplifier) && this.ambient == other.ambient && Objects.equals(this.visible, other.visible)
                    && Objects.equals(this.showIcon, other.showIcon);
        }
    }

    public static final class SuspiciousStewEffectDraft {
        public String effectId = "";
        public String duration = "160";
    }

    public static final class FireworkExplosionDraft {
        public FireworkExplosion originalExplosion;
        public String shape = FireworkExplosion.Shape.SMALL_BALL.name();
        public String colors = "#FF0000";
        public String fadeColors = "";
        public boolean trail;
        public boolean twinkle;

        public static FireworkExplosionDraft fromExplosion(FireworkExplosion explosion) {
            FireworkExplosionDraft draft = new FireworkExplosionDraft();
            draft.originalExplosion = explosion;
            draft.shape = explosion.shape().name();
            draft.colors = ValidationUtil.joinHexColors(explosion.colors());
            draft.fadeColors = ValidationUtil.joinHexColors(explosion.fadeColors());
            draft.trail = explosion.hasTrail();
            draft.twinkle = explosion.hasTwinkle();
            return draft;
        }
    }

    public static final class BannerLayerDraft {
        public Holder<BannerPattern> originalPattern;
        public String patternId = "";
        public String color = "";
        public boolean uiCollapsed;

        public Holder<BannerPattern> resolvePattern(Function<String, Holder<BannerPattern>> lookup) {
            return this.patternId.isBlank() ? this.originalPattern : lookup.apply(this.patternId);
        }

        public BannerLayerDraft copy() {
            BannerLayerDraft copy = new BannerLayerDraft();
            copy.originalPattern = this.originalPattern;
            copy.patternId = this.patternId;
            copy.color = this.color;
            copy.uiCollapsed = this.uiCollapsed;
            return copy;
        }

        public static BannerLayerDraft fromLayer(BannerPatternLayers.Layer layer) {
            BannerLayerDraft draft = new BannerLayerDraft();
            draft.originalPattern = layer.pattern();
            draft.patternId = layer.pattern().unwrapKey().map(key -> key.identifier().toString()).orElse("");
            draft.color = layer.color().name();
            return draft;
        }
    }

    public static final class BeeOccupantDraft {
        public TypedEntityData<EntityType<?>> originalData;
        public String entityId = "minecraft:bee";
        public String ticksInHive = "0";
        public String minTicksInHive = "0";
        public boolean uiCollapsed = true;
    }

    public static final class ChargedProjectileDraft {
        public String itemId = "";
        public String count = "1";
        public String templateSnbt = "";
        public boolean uiCollapsed = true;

        public static ChargedProjectileDraft fromStack(ItemStack stack) {
            ChargedProjectileDraft draft = new ChargedProjectileDraft();
            draft.itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            draft.count = Integer.toString(stack.getCount());
            return draft;
        }
    }

    public static final class VillagerTradeDraft {
        public final TradeStackDraft buy = new TradeStackDraft();
        public final TradeStackDraft buyB = new TradeStackDraft();
        public final TradeStackDraft sell = new TradeStackDraft();
        public String maxUses = "16";
        public String uses = "0";
        public String villagerXp = "1";
        public String priceMultiplier = "0.05";
        public String demand = "";
        public String specialPrice = "";
        public boolean rewardExp = true;
        public boolean uiCollapsed;

        public VillagerTradeDraft copy() {
            VillagerTradeDraft copy = new VillagerTradeDraft();
            copy.buy.copyFrom(this.buy);
            copy.buyB.copyFrom(this.buyB);
            copy.sell.copyFrom(this.sell);
            copy.maxUses = this.maxUses;
            copy.uses = this.uses;
            copy.villagerXp = this.villagerXp;
            copy.priceMultiplier = this.priceMultiplier;
            copy.demand = this.demand;
            copy.specialPrice = this.specialPrice;
            copy.rewardExp = this.rewardExp;
            copy.uiCollapsed = this.uiCollapsed;
            return copy;
        }
    }

    public static final class TradeStackDraft {
        public String itemId = "";
        public String count = "1";
        public ItemStack templateStack = ItemStack.EMPTY;

        public void copyFrom(TradeStackDraft source) {
            this.itemId = source.itemId;
            this.count = source.count;
            this.templateStack = source.templateStack == null ? ItemStack.EMPTY : source.templateStack.copy();
        }
    }

    public static final class ConsumableEffectDraft {
        public static final String TYPE_APPLY_EFFECTS = "minecraft:apply_effects";
        public static final String TYPE_CLEAR_ALL_EFFECTS = "minecraft:clear_all_effects";
        public static final String TYPE_PLAY_SOUND = "minecraft:play_sound";
        public static final String TYPE_TELEPORT_RANDOMLY = "minecraft:teleport_randomly";
        public static final String TYPE_REMOVE_EFFECTS = "minecraft:remove_effects";
        public static final List<String> ALL_TYPES = List.of(TYPE_APPLY_EFFECTS, TYPE_REMOVE_EFFECTS, TYPE_CLEAR_ALL_EFFECTS, TYPE_TELEPORT_RANDOMLY,
                TYPE_PLAY_SOUND);
        public static final List<String> EDITABLE_TYPES = ALL_TYPES;

        public String type = TYPE_APPLY_EFFECTS;
        public String probability = "1.0";
        public String removedEffects = "";
        public String diameter = "16";
        public boolean directionalParticles = true;
        public String soundId = "";
        public Holder<SoundEvent> originalSound;
        public boolean uiCollapsed = true;
        public final List<PotionEffectDraft> effects = new ArrayList<>();
    }

    public static final class BlocksAttacksDamageReductionDraft {
        public String typeIds = "";
        public boolean allowTagExpansion;
        public String horizontalBlockingAngle = "90";
        public String base = "0";
        public String factor = "1";
        public boolean uiCollapsed = true;
    }

    public static final class ToolRuleDraft {
        public String blockIds = "";
        public boolean allowTagExpansion;
        public String speed = "";
        public String correctForDrops = "";
        public boolean uiCollapsed = true;

        public static ToolRuleDraft copy(ToolRuleDraft source) {
            ToolRuleDraft draft = new ToolRuleDraft();
            draft.blockIds = source.blockIds;
            draft.allowTagExpansion = source.allowTagExpansion;
            draft.speed = source.speed;
            draft.correctForDrops = source.correctForDrops;
            draft.uiCollapsed = source.uiCollapsed;
            return draft;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof ToolRuleDraft draft)) {
                return false;
            }
            return this.allowTagExpansion == draft.allowTagExpansion && Objects.equals(this.blockIds, draft.blockIds) && Objects.equals(this.speed, draft.speed)
                    && Objects.equals(this.correctForDrops, draft.correctForDrops);
        }

        @Override
        public int hashCode() {
            return Objects.hash(this.blockIds, this.allowTagExpansion, this.speed, this.correctForDrops);
        }
    }

    public static final class DebugStickStateDraft {
        public String blockId = "";
        public String propertyName = "";

        public static DebugStickStateDraft copy(DebugStickStateDraft source) {
            DebugStickStateDraft draft = new DebugStickStateDraft();
            draft.blockId = source.blockId;
            draft.propertyName = source.propertyName;
            return draft;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof DebugStickStateDraft draft)) {
                return false;
            }
            return Objects.equals(this.blockId, draft.blockId) && Objects.equals(this.propertyName, draft.propertyName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(this.blockId, this.propertyName);
        }
    }

    public static final class MapDecorationDraft {
        public String key = "";
        public String typeId = "";
        public String x = "0";
        public String z = "0";
        public String rotation = "0";
        public boolean uiCollapsed = true;
    }
}
