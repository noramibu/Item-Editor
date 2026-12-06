package me.noramibu.itemeditor.ui.component.raw;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.ui.component.RawTextAreaComponent;
import me.noramibu.itemeditor.util.AsyncDispatchUtil;
import me.noramibu.itemeditor.util.DimensionIds;
import me.noramibu.itemeditor.util.RawAutocompleteAsyncService;
import me.noramibu.itemeditor.util.RawAutocompleteUtil;
import me.noramibu.itemeditor.util.RawCursorContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.RegistryAccess;

public final class RawAutocompleteController {
    private static final int VERY_LARGE_TEXT_THRESHOLD = 350000;
    private static final long THROTTLE_HEAVY_MS = 260L;

    private final ItemEditorState state;
    private final RawTextAreaComponent editor;
    private final Supplier<RegistryAccess> registryAccess;
    private final Supplier<String> fallbackItemId;
    private final Supplier<CompletableFuture<List<String>>> lootTableIds;
    private final Runnable saveOptions;
    private final RawAutocompleteAsyncService service = new RawAutocompleteAsyncService();
    private final AtomicLong requestVersion = new AtomicLong();
    private RawAutocompleteUtil.AutocompleteResult result;
    private long resultGeneration = -1;
    private RegistryAccess resultRegistry;
    private String resultText = "";
    private List<String> resultLootTableIds;
    private List<String> resultDimensionIds = List.of();
    private RawAutocompleteAsyncService.EditDelta pendingDelta;
    private int selectedSuggestion;
    private int caret;
    private int suppressedCaret = -1;
    private boolean virtualCaret;
    private boolean forced;
    private long lastRequestAt;

    public RawAutocompleteController(ItemEditorState state, RawTextAreaComponent editor, Supplier<RegistryAccess> registryAccess,
            Supplier<String> fallbackItemId, Supplier<CompletableFuture<List<String>>> lootTableIds, Runnable saveOptions) {
        this.state = state;
        this.editor = editor;
        this.registryAccess = registryAccess;
        this.fallbackItemId = fallbackItemId;
        this.lootTableIds = lootTableIds;
        this.saveOptions = saveOptions;
        this.result = RawAutocompleteUtil.AutocompleteResult.empty(editor.caretIndex());
        this.caret = editor.caretIndex();
        this.virtualCaret = editor.hasVirtualCaret();
    }

    public void setDisabled(boolean disabled) {
        this.state.rawEditorAutocompleteDisabled = disabled;
        this.suppressedCaret = disabled ? this.editor.caretIndex() : -1;
        this.clear();
        this.saveOptions.run();
        if (!disabled) {
            this.request();
        }
    }

    public void onChanged(RawTextAreaComponent.ChangeDelta delta) {
        this.pendingDelta = delta == null
                ? null
                : new RawAutocompleteAsyncService.EditDelta(delta.start(), delta.end(), delta.replacement(), delta.structural());
        this.resetAutoState();
        this.request();
    }

    public void onViewportChanged() {
        if (this.editor.hasSelection()) {
            this.forced = false;
            this.clear();
            return;
        }
        if (this.editor.caretIndex() == this.caret && this.editor.hasVirtualCaret() == this.virtualCaret) {
            return;
        }
        this.resetAutoState();
        this.request();
    }

    public boolean applySelected() {
        if (this.result.suggestions().isEmpty()) return false;
        if (!this.isCurrentResult()) {
            this.clear();
            this.request();
            return true;
        }
        return RawAutocompleteUi.applySelected(this.editor, this.result, this.selectedSuggestion, this.resultRegistry, this.fallbackItemId.get(),
                this.resultLootTableIds, this.resultDimensionIds);
    }

    public boolean force() {
        if (this.state.rawEditorAutocompleteDisabled) {
            this.clear();
            return false;
        }
        this.forced = true;
        this.suppressedCaret = -1;
        this.selectedSuggestion = 0;
        this.request();
        return true;
    }

    public void dismiss() {
        this.suppressedCaret = this.editor.caretIndex();
        this.forced = false;
        this.clear();
    }

    public boolean moveSelection(int delta) {
        if (this.result.suggestions().isEmpty()) {
            return false;
        }
        if (!this.isCurrentResult()) {
            this.clear();
            this.request();
            return true;
        }
        this.selectedSuggestion = Math.floorMod(this.selectedSuggestion + delta, this.result.suggestions().size());
        this.refreshPresentation();
        return true;
    }

    public void request() {
        String rawText = this.editor.getValue();
        if (this.state.rawEditorAutocompleteDisabled) {
            this.pendingDelta = null;
            this.clear();
            return;
        }
        if (!this.forced && this.shouldThrottle(rawText.length())) {
            return;
        }
        if (this.editor.hasVirtualCaret() && !this.editor.hasSelection()) {
            this.clear();
            return;
        }
        RawAutocompleteAsyncService.EditDelta editDelta = this.pendingDelta;
        this.pendingDelta = null;
        Minecraft minecraft = Minecraft.getInstance();
        var screen = minecraft.gui.screen();
        var connection = minecraft.getConnection();
        var level = minecraft.level;
        RegistryAccess access = this.registryAccess.get();
        long generation = RawAutocompleteUtil.sourceGeneration();
        long requestId = this.requestVersion.incrementAndGet();
        int requestedCaret = this.editor.caretIndex();
        String itemId = this.fallbackItemId.get();
        List<String> dimensions = DimensionIds.active(minecraft);
        CompletableFuture<List<String>> future = RawCursorContext.needsLootTableIds(rawText, requestedCaret)
                ? this.lootTableIds.get().exceptionally(error -> null)
                : CompletableFuture.completedFuture(null);
        BooleanSupplier current = () -> minecraft.gui.screen() == screen && minecraft.getConnection() == connection && minecraft.level == level
                && this.registryAccess.get() == access && RawAutocompleteUtil.sourceGeneration() == generation && this.requestVersion.get() == requestId
                && this.editor.caretIndex() == requestedCaret && this.editor.getValue().equals(rawText);
        AsyncDispatchUtil.deliverIfLatest(future, this.requestVersion, requestId, lootTables -> {
            if (!current.getAsBoolean()) return;
            this.service.request(rawText, requestedCaret, access, itemId, lootTables, dimensions, editDelta, autocompleteResult -> {
                if (!current.getAsBoolean()) return;
                this.result = autocompleteResult;
                this.resultGeneration = generation;
                this.resultRegistry = access;
                this.resultText = rawText;
                this.resultLootTableIds = lootTables;
                this.resultDimensionIds = dimensions;
                if (autocompleteResult.suggestions().isEmpty()) {
                    this.forced = false;
                } else if (this.selectedSuggestion >= autocompleteResult.suggestions().size()) {
                    this.selectedSuggestion = 0;
                }
                this.refreshPresentation();
            });
        });
    }

    private boolean isCurrentResult() {
        return this.resultGeneration == RawAutocompleteUtil.sourceGeneration() && this.resultRegistry == this.registryAccess.get()
                && this.result.requestedCaret() == this.editor.caretIndex() && this.resultText.equals(this.editor.getValue());
    }

    private boolean shouldThrottle(int textLength) {
        if (textLength < VERY_LARGE_TEXT_THRESHOLD) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now - this.lastRequestAt < THROTTLE_HEAVY_MS) {
            return true;
        }
        this.lastRequestAt = now;
        return false;
    }

    private void refreshPresentation() {
        boolean suppressed = this.state.rawEditorAutocompleteDisabled || (!this.forced && this.suppressedCaret == this.editor.caretIndex());
        this.selectedSuggestion = RawAutocompleteUi.refresh(this.editor, this.result, this.selectedSuggestion, this.forced, suppressed);
    }

    private void resetAutoState() {
        this.caret = this.editor.caretIndex();
        this.virtualCaret = this.editor.hasVirtualCaret();
        this.forced = false;
        this.suppressedCaret = -1;
        this.selectedSuggestion = 0;
    }

    private void clear() {
        this.requestVersion.incrementAndGet();
        this.selectedSuggestion = 0;
        this.result = RawAutocompleteUtil.AutocompleteResult.empty(this.editor.caretIndex());
        this.editor.clearAutocompleteOverlay();
    }
}
