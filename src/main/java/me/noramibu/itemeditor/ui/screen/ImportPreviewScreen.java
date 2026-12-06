package me.noramibu.itemeditor.ui.screen;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import me.noramibu.itemeditor.service.FileImportService;
import me.noramibu.itemeditor.service.ItemImportService;
import me.noramibu.itemeditor.storage.SavedItemStorageService.ExternalItemImport;
import me.noramibu.itemeditor.storage.SavedItemStorageService.ExternalPageImport;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.TextComponentUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.inventory.SlotWidget;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

final class ImportPreviewScreen extends ContainerScreen {
    private final ImportScreen owner;
    private final FileImportService.Preview source;
    private final SimpleContainer container;
    private final List<ItemStack> items;
    private final List<Button> controls = new ArrayList<>();
    private int page;
    private int occupiedSlots;
    private Button previous;
    private Button next;
    private Button confirm;
    private final boolean rawPreview;
    private final BackupItems backupItems;

    ImportPreviewScreen(ImportScreen owner, FileImportService.Preview preview) {
        this(owner, preview, new SimpleContainer(54));
    }

    private ImportPreviewScreen(ImportScreen owner, FileImportService.Preview preview, SimpleContainer container) {
        super(new ChestMenu(UiFactory.chestMenuType(6), 0, Minecraft.getInstance().player.getInventory(), container, 6),
                Minecraft.getInstance().player.getInventory(),
                preview.page() == null || preview.page().name().isBlank()
                        ? ItemEditorText.tr("imported_items.title")
                        : Component.literal(TextComponentUtil.parseMarkup(preview.page().name()).getString()));
        this.owner = owner;
        this.source = preview;
        this.rawPreview = preview.page() != null && preview.page().items().stream().anyMatch(item -> item.stack().isEmpty() && item.itemTag() != null);
        SimpleContainer excluded = new SimpleContainer(36);
        for (int i = 54; i < this.menu.slots.size(); i++) {
            Slot original = this.menu.slots.get(i);
            Slot replacement = new Slot(excluded, i - 54, original.x, original.y, original.getSection());
            replacement.index = i;
            this.menu.slots.set(i, replacement);
        }
        this.container = container;
        this.items = new ArrayList<>(slots(preview));
        this.occupiedSlots = (int) this.items.stream().filter(item -> !item.isEmpty()).count();
        this.backupItems = preview.page() == null || this.rawPreview ? null : new BackupItems(preview.page().items(), this.items);
        while (this.items.size() < 54 || this.items.size() % 54 != 0)
            this.items.add(ItemStack.EMPTY);
        this.fillPage();
    }

    static List<ItemStack> slots(FileImportService.Preview preview) {
        if (preview.page() == null) return preview.items().stacks().stream().map(ItemStack::copy).toList();
        List<ItemStack> slots = new ArrayList<>(Collections.nCopies(54, ItemStack.EMPTY));
        for (var item : preview.page().items())
            slots.set(item.slotInPage(), item.stack().isEmpty() && item.itemTag() != null ? rawPreviewItem() : item.stack().copy());
        return slots;
    }

    private static ItemStack rawPreviewItem() {
        ItemStack preview = new ItemStack(Items.BARRIER);
        preview.set(DataComponents.CUSTOM_NAME, ItemEditorText.tr("storage.import_raw_preview"));
        return preview;
    }

    @Override
    protected void init() {
        super.init();
        this.controls.clear();
        int width = Math.clamp((this.width - this.imageWidth) / 2 - 8, 20, 100);
        int left = Math.max(2, this.leftPos - width - 4);
        int right = Math.min(this.width - width - 2, this.leftPos + this.imageWidth + 4);
        int y = this.topPos + 35;
        this.previous = this.button("common.prev", "<", left, y, width, () -> this.changePage(-1));
        this.next = this.button("common.next", ">", right, y, width, () -> this.changePage(1));
        this.button("common.cancel", "X", left, y + 24, width, this::onClose);
        this.confirm = this.button(this.source.page() == null ? "import.confirm_items" : "import.confirm_page", "OK", right, y + 24, width,
                this::confirmImport);
        this.updateControls();
    }

    private Button button(String key, String compact, int x, int y, int width, Runnable action) {
        Component label = ItemEditorText.tr(key);
        Button button = Button.builder(this.font.width(label) <= width - 8 ? label : Component.literal(compact), ignored -> action.run())
                .bounds(x, y, width, 20).build();
        button.setTooltip(Tooltip.create(label));
        this.controls.add(button);
        return this.addRenderableWidget(button);
    }

    @Override
    public void containerTick() {
        super.containerTick();
        this.updateControls();
    }

    private void updateControls() {
        for (Button button : this.controls)
            button.active = !this.owner.importBusy();
        this.previous.active &= this.page > 0;
        this.next.active &= (this.page + 1) * 54 < this.items.size();
        this.confirm.active &= this.menu.getCarried().isEmpty();
        this.tooltip(this.confirm, this.source.page() == null ? "import.confirm_items" : "import.confirm_page",
                this.rawPreview ? ItemEditorText.tr("storage.import_raw_preview") : this.owner.importStatus());
        Component count = ItemEditorText.tr("imported_items.page", this.page + 1, this.items.size() / 54, this.occupiedSlots);
        this.tooltip(this.previous, "common.prev", count);
        this.tooltip(this.next, "common.next", count);
    }

    private void tooltip(Button button, String key, Component details) {
        button.setTooltip(Tooltip.create(ItemEditorText.tr(key).copy().append("\n").append(details)));
    }

    private void changePage(int delta) {
        int targetPage = Math.clamp(this.page + delta, 0, this.items.size() / 54 - 1);
        if (targetPage == this.page) return;
        this.savePage();
        this.page = targetPage;
        this.fillPage();
        this.updateControls();
    }

    private void fillPage() {
        for (int slot = 0; slot < 54; slot++) {
            int index = this.page * 54 + slot;
            this.container.setItem(slot, this.items.get(index).copy());
        }
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics) {
        graphics.text(this.font, this.font.plainSubstrByWidth(this.title.getString(), 160), 8, 6, 0xFF404040, false);
        graphics.text(this.font, this.font.plainSubstrByWidth(ItemEditorText.str("import.excluded_items"), 160), 8, this.inventoryLabelY, 0xFF404040, false);
        if (!this.owner.importStatus().getString().isBlank()) {
            int wrapWidth = Math.min(360, this.width - 16);
            int x = Math.clamp(this.leftPos + (this.imageWidth - wrapWidth) / 2, 8, this.width - wrapWidth - 8);
            var lines = this.font.split(this.owner.importStatus(), wrapWidth);
            int lineHeight = this.font.lineHeight + 2;
            int y = this.topPos - lines.size() * lineHeight - 6;
            int availableHeight = this.topPos - 12;
            if (y < 6) {
                x = this.leftPos + this.imageWidth + 8;
                wrapWidth = this.width - x - 8;
                if (wrapWidth < 60) {
                    x = 8;
                    wrapWidth = this.leftPos - 16;
                }
                if (wrapWidth < 60) return;
                lines = this.font.split(this.owner.importStatus(), wrapWidth);
                y = this.topPos + 90;
                availableHeight = this.height - y - 8;
            }
            int visibleLines = Math.clamp(availableHeight / lineHeight, 0, lines.size());
            for (int i = 0; i < visibleLines; i++) {
                if (i == visibleLines - 1 && visibleLines < lines.size()) {
                    graphics.text(this.font, "...", x - this.leftPos, y - this.topPos, 0xFFFFFFFF, true);
                } else {
                    graphics.text(this.font, lines.get(i), x - this.leftPos, y - this.topPos, 0xFFFFFFFF, true);
                }
                y += lineHeight;
            }
        }
    }

    @Override
    protected void slotClicked(SlotWidget widget, int slotId, int button, ContainerInput type) {
        Slot slot = widget == null ? null : widget.slot();
        if (this.rawPreview || this.owner.importBusy() || this.minecraft.player == null || type == ContainerInput.SWAP) return;
        if (slot != null) slotId = slot.index;
        if (type == ContainerInput.THROW) {
            if (slot != null && slot.hasItem()) slot.remove(button == 0 ? 1 : slot.getItem().getCount());
        } else if (slotId >= 0 || type == ContainerInput.QUICK_CRAFT) {
            this.menu.clicked(slotId, button, type, this.minecraft.player);
        }
        this.savePage();
        this.menu.broadcastChanges();
    }

    private void savePage() {
        for (int slot = 0; slot < 54; slot++) {
            int index = this.page * 54 + slot;
            ItemStack previous = this.items.get(index);
            ItemStack current = this.container.getItem(slot);
            if (ItemStack.matches(previous, current) && previous.getComponentsPatch().equals(current.getComponentsPatch())) continue;
            if (previous.isEmpty() != current.isEmpty()) {
                this.occupiedSlots += current.isEmpty() ? -1 : 1;
            }
            this.items.set(index, current.copy());
        }
    }

    private void confirmImport() {
        if (!this.menu.getCarried().isEmpty()) return;
        if (this.rawPreview) {
            this.owner.confirmPreview(this.source);
            return;
        }
        this.savePage();
        FileImportService.Preview edited;
        if (this.source.page() != null) {
            List<ExternalItemImport> entries = new ArrayList<>();
            for (int i = 0; i < this.items.size(); i++) {
                ItemStack stack = this.items.get(i);
                if (stack.isEmpty()) continue;
                entries.add(this.backupItems.export(i, stack));
            }
            edited = new FileImportService.Preview(new ExternalPageImport(this.source.page().name(), entries), null);
        } else {
            List<ItemStack> remaining = this.items.stream().filter(item -> !item.isEmpty()).toList();
            if (remaining.isEmpty()) return;
            edited = new FileImportService.Preview(null, ItemImportService.ImportResult.successMany(remaining));
        }
        this.owner.confirmPreview(edited);
    }

    static final class BackupItems {
        private final String originKey = "itemeditor:preview/" + UUID.randomUUID();
        private final List<ExternalItemImport> origins = new ArrayList<>();

        BackupItems(List<ExternalItemImport> source, List<ItemStack> slots) {
            Map<RawItem, Integer> originByNbt = new HashMap<>();
            for (ExternalItemImport item : source) {
                ItemStack stack = slots.get(item.slotInPage());
                if (stack.isEmpty()) continue;
                CompoundTag raw = item.itemTag();
                int origin = raw == null
                        ? this.addOrigin(item)
                        : originByNbt.computeIfAbsent(new RawItem(comparableNbt(raw), item.dataVersion()), ignored -> this.addOrigin(item));
                CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
                CompoundTag tagged = customData == null ? new CompoundTag() : customData.copyTag();
                tagged.putInt(this.originKey, origin);
                stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tagged));
            }
        }

        private static CompoundTag comparableNbt(CompoundTag raw) {
            if (!(raw.get("count") instanceof IntTag)) {
                return raw;
            }
            CompoundTag comparable = new CompoundTag();
            raw.entrySet().forEach(entry -> comparable.put(entry.getKey(), entry.getValue()));
            comparable.putInt("count", 1);
            return comparable;
        }

        private int addOrigin(ExternalItemImport item) {
            int index = this.origins.size();
            this.origins.add(item);
            return index;
        }

        ExternalItemImport export(int slot, ItemStack previewStack) {
            ItemStack stack = previewStack.copy();
            CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
            int origin = customData == null ? -1 : customData.copyTag().getIntOr(this.originKey, -1);
            if (origin < 0 || origin >= this.origins.size()) {
                return new ExternalItemImport(slot, stack, null, 0);
            }
            ExternalItemImport original = this.origins.get(origin);
            stack.set(DataComponents.CUSTOM_DATA, original.stack().get(DataComponents.CUSTOM_DATA));
            CompoundTag raw = original.itemTag() == null ? null : original.itemTag().copy();
            if (raw != null && stack.getCount() != original.stack().getCount()) {
                raw.putInt("count", stack.getCount());
            }
            return new ExternalItemImport(slot, stack, raw, original.dataVersion());
        }

        private record RawItem(CompoundTag tag, int dataVersion) {}
    }

    @Override
    public void onClose() {
        if (!this.owner.importBusy()) this.owner.cancelPreview();
    }
}
