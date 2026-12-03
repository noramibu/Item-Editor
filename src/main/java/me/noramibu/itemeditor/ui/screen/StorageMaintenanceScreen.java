package me.noramibu.itemeditor.ui.screen;

import io.wispforest.owo.ui.base.BaseOwoScreen;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.container.ScrollContainer;
import io.wispforest.owo.ui.container.StackLayout;
import io.wispforest.owo.ui.container.UIContainers;
import io.wispforest.owo.ui.core.Color;
import io.wispforest.owo.ui.core.OwoUIAdapter;
import io.wispforest.owo.ui.core.Sizing;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;
import me.noramibu.itemeditor.storage.SavedItemStorageService;
import me.noramibu.itemeditor.storage.StorageServices;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.ui.util.MenuBackgroundSurface;
import me.noramibu.itemeditor.ui.util.UiColors;
import me.noramibu.itemeditor.util.AsyncDispatchUtil;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;

public final class StorageMaintenanceScreen extends BaseOwoScreen<StackLayout> {
    private static final int BACKUPS_PER_PAGE = 10;
    private int backupPage;
    private final Screen owner;
    private final SavedItemStorageService storage = StorageServices.savedItems();
    private StackLayout root;
    private LabelComponent statusLabel;
    private Component status = Component.empty();
    private int statusColor = UiColors.MUTED;
    private AtomicBoolean cancellation;
    private String confirmation = "";
    private Runnable confirmedAction;
    private long lastProgressUpdate;
    private List<SavedItemStorageService.RecoveryBackup> backups;
    private final DateTimeFormatter dateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    public StorageMaintenanceScreen(Screen owner) {
        super(ItemEditorText.tr("storage.maintenance.title"));
        this.owner = owner;
    }

    @Override
    protected OwoUIAdapter<StackLayout> createAdapter() {
        return OwoUIAdapter.create(this, UIContainers::stack);
    }

    @Override
    protected void build(StackLayout root) {
        this.root = root;
        root.clearChildren();
        root.surface(MenuBackgroundSurface.standard());
        FlowLayout card = UiFactory.centeredCard(420);
        card.child(UiFactory.title(this.title));
        FlowLayout content = UiFactory.scrollContentColumn(8);
        int textWidth = Math.max(60, Math.min(360, this.width - 60));
        if (!this.confirmation.isEmpty()) {
            content.child(UiFactory.muted(ItemEditorText.tr(this.confirmation), textWidth));
            this.option(content, "storage.maintenance.confirm", () -> {
                Runnable action = this.confirmedAction;
                this.confirmation = "";
                this.confirmedAction = null;
                action.run();
            });
            this.option(content, "common.cancel", () -> {
                this.confirmation = "";
                this.confirmedAction = null;
                this.refresh();
            });
        } else if (this.backups != null) {
            content.child(UiFactory.muted(ItemEditorText.tr("storage.maintenance.restore_help"), textWidth));
            if (this.backups.isEmpty()) content.child(UiFactory.muted(ItemEditorText.tr("storage.maintenance.no_backups"), textWidth));
            int maxPage = Math.max(1, (this.backups.size() + BACKUPS_PER_PAGE - 1) / BACKUPS_PER_PAGE);
            this.backupPage = Math.clamp(this.backupPage, 0, maxPage - 1);
            content.child(UiFactory.muted(ItemEditorText.tr("storage.maintenance.backup_page", this.backupPage + 1, maxPage, this.backups.size()), textWidth));
            int from = this.backupPage * BACKUPS_PER_PAGE;
            for (var backup : this.backups.subList(from, Math.min(this.backups.size(), from + BACKUPS_PER_PAGE))) {
                Component label = Component.literal(this.dateFormat.format(Instant.ofEpochMilli(backup.createdAt())) + " | " + backup.label());
                content.child(UiFactory.muted(label, textWidth));
                var restore = UiFactory.button(ItemEditorText.tr("storage.maintenance.restore_items", backup.items()), UiFactory.ButtonTextPreset.STANDARD,
                        ignored -> this.ask("storage.maintenance.restore_confirm", () -> this.restore(backup.id())));
                restore.horizontalSizing(Sizing.fill(100));
                restore.active(this.cancellation == null);
                content.child(restore);
                this.option(content, "storage.maintenance.delete_backup",
                        () -> this.ask("storage.maintenance.delete_backup_confirm", () -> this.deleteBackup(backup.id())));
            }
            if (this.backupPage > 0) this.option(content, "storage.maintenance.previous_backups", () -> {
                this.backupPage--;
                this.refresh();
            });
            if (this.backupPage + 1 < maxPage) this.option(content, "common.next", () -> {
                this.backupPage++;
                this.refresh();
            });
            this.option(content, "entry.back", () -> {
                this.backups = null;
                this.refresh();
            });
        } else {
            content.child(UiFactory.muted(ItemEditorText.tr("storage.maintenance.help"), textWidth));
            this.option(content, "storage.maintenance.restore", this::loadBackups);
            this.option(content, "storage.maintenance.upgrade", () -> this.ask("storage.maintenance.upgrade_confirm", this::upgrade));
            this.option(content, "storage.maintenance.rebuild", () -> this.ask("storage.maintenance.rebuild_confirm", this::rebuild));
        }
        ScrollContainer<FlowLayout> scroll = UIContainers.verticalScroll(Sizing.fill(100), Sizing.fixed(Math.max(40, Math.min(220, this.height - 200))),
                content);
        scroll.scrollbar(ScrollContainer.Scrollbar.vanillaFlat());
        scroll.scrollbarThiccness(UiFactory.scaledScrollbarThickness(8));
        scroll.scrollStep(UiFactory.scaledScrollStep(12));
        card.child(scroll);
        this.statusLabel = UiFactory.message(this.status, this.statusColor).maxWidth(textWidth);
        card.child(this.statusLabel);
        var back = UiFactory.button(ItemEditorText.tr(this.cancellation == null ? "entry.back" : "common.cancel"), UiFactory.ButtonTextPreset.STANDARD,
                ignored -> this.onClose());
        back.horizontalSizing(Sizing.fill(100));
        card.child(back);
        UiFactory.centerInRoot(root, card, 6);
    }

    private void option(FlowLayout content, String key, Runnable action) {
        var button = UiFactory.button(ItemEditorText.tr(key), UiFactory.ButtonTextPreset.STANDARD, ignored -> {
            if (this.cancellation == null) action.run();
        });
        button.horizontalSizing(Sizing.fill(100));
        button.active(this.cancellation == null);
        content.child(button);
    }

    private void refresh() {
        if (this.root != null) this.build(this.root);
    }

    private void ask(String key, Runnable action) {
        if (this.cancellation != null) return;
        this.confirmation = key;
        this.confirmedAction = action;
        this.refresh();
    }

    private <T> void run(Supplier<CompletableFuture<T>> task, Consumer<T> success) {
        if (this.cancellation != null) return;
        this.cancellation = new AtomicBoolean();
        this.lastProgressUpdate = 0L;
        this.setStatus(ItemEditorText.tr("storage.maintenance.working"), UiColors.MUTED);
        this.refresh();
        CompletableFuture<T> future;
        try {
            future = task.get();
        } catch (RuntimeException failure) {
            future = CompletableFuture.failedFuture(failure);
        }
        future.whenComplete((result, failure) -> this.minecraft.execute(() -> {
            this.cancellation = null;
            if (failure != null) {
                Throwable cause = AsyncDispatchUtil.unwrapCompletion(failure);
                this.setStatus(
                        ItemEditorText.tr("storage.load_failed", cause.getMessage() == null ? ItemEditorText.str("raw.unknown_error") : cause.getMessage()),
                        UiColors.DANGER);
            } else success.accept(result);
            this.refresh();
        }));
    }

    private RegistryAccess registryAccess() {
        return this.minecraft.level == null ? RegistryAccess.EMPTY : this.minecraft.level.registryAccess();
    }

    private void loadBackups() {
        this.run(this.storage::listRecoveryBackupsAsync, entries -> {
            this.backups = entries;
            this.setStatus(Component.empty(), UiColors.MUTED);
        });
    }

    private void deleteBackup(String id) {
        this.run(() -> this.storage.deleteRecoveryBackupAsync(id).thenCompose(ignored -> this.storage.listRecoveryBackupsAsync()), entries -> {
            this.backups = entries;
            this.setStatus(ItemEditorText.tr("storage.maintenance.backup_deleted"), UiColors.SUCCESS);
        });
    }

    private void restore(String id) {
        this.run(() -> this.storage.enqueueRestoreBackup(id, this.registryAccess()), result -> {
            this.backups = null;
            this.setStatus(ItemEditorText.tr("storage.maintenance.restored", result.pages(), result.items()), UiColors.SUCCESS);
        });
    }

    private void upgrade() {
        this.run(() -> this.storage.enqueueUpgradeStorage(this.registryAccess(), this::progress, this.cancellation::get), this::finished);
    }

    private void rebuild() {
        this.run(() -> this.storage.enqueueRebuildIndex(this::progress, this.cancellation::get), result -> this.finished(result, true));
    }

    private void progress(SavedItemStorageService.MaintenanceProgress progress) {
        long now = System.currentTimeMillis();
        if (progress.current() < progress.total() && now - this.lastProgressUpdate < 100L) return;
        this.lastProgressUpdate = now;
        AtomicBoolean active = this.cancellation;
        this.minecraft.execute(() -> {
            if (active != null && this.cancellation == active)
                this.setStatus(ItemEditorText.tr("storage.maintenance.progress", progress.current(), progress.total(), progress.items()), UiColors.MUTED);
        });
    }

    private void finished(SavedItemStorageService.MaintenanceResult result) {
        this.finished(result, false);
    }

    private void finished(SavedItemStorageService.MaintenanceResult result, boolean rebuilt) {
        this.setStatus(
                ItemEditorText.tr(result.cancelled() ? "storage.maintenance.cancelled" : "storage.maintenance.finished", result.changed(), result.skipped()),
                UiColors.SUCCESS);
        Component message = rebuilt && !result.cancelled() ? Component.literal("Recovered " + result.changed() + " items.") : this.status;
        if (result.skipped() > 0) message = message.copy().append("\nOriginal items kept. They may need their world or a newer game version.");
        if (result.backupDirectory() != null)
            message = message.copy().append("\n").append(ItemEditorText.tr("storage.maintenance.backup", result.backupDirectory().toString()));
        this.setStatus(message, UiColors.SUCCESS);
    }

    private void setStatus(Component status, int color) {
        this.status = status;
        this.statusColor = color;
        if (this.statusLabel != null) {
            this.statusLabel.text(status);
            this.statusLabel.color(Color.ofRgb(color));
        }
    }

    @Override
    public void onClose() {
        if (this.cancellation != null) {
            this.cancellation.set(true);
            this.setStatus(ItemEditorText.tr("storage.maintenance.cancelling"), UiColors.MUTED);
            return;
        }
        this.minecraft.setScreenAndShow(this.owner);
    }
}
