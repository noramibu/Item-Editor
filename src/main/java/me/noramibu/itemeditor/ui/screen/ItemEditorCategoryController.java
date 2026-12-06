package me.noramibu.itemeditor.ui.screen;

import com.mojang.blaze3d.platform.InputConstants;
import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.component.TextBoxComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.container.ScrollContainer;
import io.wispforest.owo.ui.core.Color;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.ParentUIComponent;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.UIComponent;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import me.noramibu.itemeditor.editor.EditorCategory;
import me.noramibu.itemeditor.editor.EditorModule;
import me.noramibu.itemeditor.editor.ItemEditorChangeSet;
import me.noramibu.itemeditor.editor.ItemEditorFieldReset;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog.Target;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.ui.panel.EditorPanel;
import me.noramibu.itemeditor.ui.util.ScrollStateUtil;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.sounds.SoundEvents;

final class ItemEditorCategoryController {
    private static final int PANEL_SCROLL_STEP_BASE = 14;
    private static final int CATEGORY_HEADER_HORIZONTAL_RESERVE_BASE = 16;
    private static final int CATEGORY_HEADER_ACTIONS_WIDTH = 136;
    private static final int CATEGORY_HEADER_FALLBACK_MIN = 120;
    private static final int CATEGORY_BUTTON_VERTICAL_GAP_BASE = 5;
    private static final int TABS_MIN_WIDTH = 54;
    private static final int TABS_MAX_WIDTH = 140;
    private static final double CATEGORY_INSET_RATIO = 0.03d;
    private static final double TAB_WIDTH_RATIO = 0.058d;
    private static final int CATEGORY_TEXT_WIDTH_MIN = 18;
    private static final int ESTIMATED_BODY_GAP_BASE = 8;
    private static final float BUTTON_TEXT_SCALE_DEFAULT = 0.96F;

    private final ItemEditorScreen screen;
    private final List<EditorModule> modules;
    private final Map<PanelView, Double> panelScrollOffsets = new HashMap<>();

    private PanelView displayedPanel;
    private FlowLayout tabs;
    private FlowLayout panelHost;
    private ScrollContainer<FlowLayout> panelScroll;
    private LabelComponent selectedCategoryLabel;
    private List<Target> currentPanelTargets = List.of();
    private EditorSearchDialog.Location searchLocation;
    private int searchTicks;
    private int highlightTicks;
    private UIComponent highlighted;
    private Component highlightMessage;
    private Color highlightColor;
    private final Map<UIComponent, Component> restoreLabels = new IdentityHashMap<>();
    private final Map<UIComponent, String> boundFields = new IdentityHashMap<>();
    private final Map<UIComponent, UiFactory.EntryField> entryFields = new IdentityHashMap<>();
    private final Map<UIComponent, ParentUIComponent> fieldParents = new IdentityHashMap<>();
    private final Map<LabelComponent, Component> changedLabels = new IdentityHashMap<>();
    private final Map<AbstractWidget, Component> changedWidgets = new IdentityHashMap<>();

    ItemEditorCategoryController(ItemEditorScreen screen, List<EditorModule> modules) {
        this.screen = screen;
        this.modules = modules;
    }

    void bind(FlowLayout tabs, FlowLayout panelHost, ScrollContainer<FlowLayout> panelScroll, LabelComponent selectedCategoryLabel) {
        this.tabs = tabs;
        this.panelHost = panelHost;
        this.panelScroll = panelScroll;
        this.selectedCategoryLabel = selectedCategoryLabel;
    }

    void refreshCurrentPanel() {
        this.refreshCurrentPanel(ScrollStateUtil.offset(this.panelScroll));
    }

    void refreshCurrentPanel(double scrollAmount) {
        if (this.panelHost == null || this.panelScroll == null || this.selectedCategoryLabel == null) {
            return;
        }

        EditorModule selectedModule = this.screen.selectedModule();
        this.panelScroll.scrollStep(UiFactory.scaledScrollStep(PANEL_SCROLL_STEP_BASE));
        this.displayedPanel = new PanelView(selectedModule.category(), this.screen.changedOnly());
        Component fullCategoryTitle = this.screen.categoryTitle(selectedModule);
        this.selectedCategoryLabel.text(UiFactory.fitToWidth(fullCategoryTitle, this.categoryHeaderTextWidthHint()));
        this.selectedCategoryLabel.tooltip(List.of(fullCategoryTitle));
        this.clearChangedMarkers();
        this.screen.suspendRawSearch();
        this.panelHost.clearChildren();

        UIComponent panelComponent;
        if (this.screen.changedOnly()) {
            this.currentPanelTargets = List.of();
            panelComponent = ItemEditorChangesPanel.build(this.screen, selectedModule.category());
        } else {
            EditorPanel panel = selectedModule.panelFactory().apply(this.screen);
            panelComponent = panel.build();
            this.currentPanelTargets = panel.searchTargets();
        }
        UiFactory.appendFillChild(this.panelHost, panelComponent);
        this.boundFields.clear();
        this.entryFields.clear();
        this.restoreLabels.clear();
        this.fieldParents.clear();
        if (!this.screen.changedOnly()) this.bindFieldResets(panelComponent);
        ItemEditorChangeSet changes = this.screen.session().changes();
        this.refreshChangedMarkers(changes);
        this.screen.restorePanelScroll(scrollAmount);
        this.refreshTabs(changes);
    }

    void refreshTabs() {
        this.refreshTabs(this.screen.session().changes());
    }

    void refreshTabs(ItemEditorChangeSet changes) {
        if (this.tabs == null) return;

        EditorModule selected = this.screen.selectedModule();
        List<UIComponent> children = this.tabs.children();
        if (children.size() == this.modules.size() && children.stream().allMatch(ButtonComponent.class::isInstance)) {
            for (int index = 0; index < children.size(); index++) {
                EditorModule module = this.modules.get(index);
                ButtonComponent button = (ButtonComponent) children.get(index);
                button.active(module != selected);
                button.setMessage(this.categoryButtonTitle(module, changes));
            }
            return;
        }

        this.tabs.clearChildren();
        this.tabs.gap(UiFactory.scaledPixels(CATEGORY_BUTTON_VERTICAL_GAP_BASE));
        int tabsWidth = this.currentTabsWidth();
        int horizontalInset = Math.max(1, (int) Math.round(tabsWidth * CATEGORY_INSET_RATIO));
        int buttonHeight = UiFactory.scaleProfile().controlHeight();
        for (EditorModule module : this.modules) {
            Component fullTitle = this.screen.categoryTitle(module);
            ButtonComponent button = UiFactory.scaledTextButton(this.categoryButtonTitle(module, changes), BUTTON_TEXT_SCALE_DEFAULT,
                    UiFactory.ButtonTextPreset.STANDARD, component -> this.switchModule(module));
            button.active(module != selected);
            int shortcut = this.modules.indexOf(module) + 1;
            button.tooltip(shortcut <= 9 ? List.of(fullTitle, Component.literal("Ctrl+" + shortcut).withStyle(ChatFormatting.GRAY)) : List.of(fullTitle));
            button.horizontalSizing(Sizing.fill(100));
            button.verticalSizing(Sizing.fixed(buttonHeight));
            button.margins(Insets.of(0, 0, horizontalInset, horizontalInset));
            this.tabs.child(button);
        }
    }

    private Component categoryButtonTitle(EditorModule module, ItemEditorChangeSet changes) {
        Component title = this.screen.categoryTitle(module);
        int count = changes.count(module.category());
        if (count == 0) {
            return title;
        }
        return title.copy().append(Component.literal(" (" + count + ")").withStyle(ChatFormatting.GRAY));
    }

    void selectCategory(int index) {
        if (index < 0 || index >= this.modules.size()) return;
        EditorModule module = this.modules.get(index);
        if (module == this.screen.selectedModule() || !this.switchModule(module)) return;
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F, .25f));
    }

    void selectAdjacentCategory(int direction) {
        if (this.modules.isEmpty()) return;
        int currentIndex = Math.max(0, this.modules.indexOf(this.screen.selectedModule()));
        this.selectCategory(Math.floorMod(currentIndex + direction, this.modules.size()));
    }

    List<Target> searchTargets() {
        var results = new LinkedHashMap<List<String>, Target>();
        for (EditorModule module : this.modules) {
            Target category = new Target(this.screen.categoryTitle(module).getString(), module.category().name() + switch (module.category()) {
                case ATTRIBUTES -> " minecraft:attribute_modifiers";
                case ENCHANTMENTS -> " minecraft:enchantments minecraft:stored_enchantments";
                case BOOK -> " minecraft:written_book_content minecraft:writable_book_content";
                default -> "";
            }, () -> this.screen.revealSearchTarget(module.category(), ""));
            results.put(category.path(), category);
            module.panelFactory().apply(this.screen).searchTargets().forEach(target -> results.putIfAbsent(target.path(), guardSearchTarget(target,
                    () -> this.prepareTransition(module), () -> module.panelFactory().apply(this.screen).searchTargets(), () -> this.switchModule(module))));
        }
        return List.copyOf(results.values());
    }

    static Target guardSearchTarget(Target target, BooleanSupplier guard, Supplier<List<Target>> currentTargets, Runnable missingTarget) {
        return new Target(target.path(), target.terms(), target.location(), () -> {
            if (!guard.getAsBoolean()) return;
            currentTargets.get().stream().filter(current -> current.path().equals(target.path())).findFirst().ifPresentOrElse(current -> current.open().run(),
                    missingTarget);
        });
    }

    private boolean prepareTransition(EditorModule module) {
        return module.category() == EditorCategory.RAW_EDITOR || this.screen.session().prepareStructuredTransition();
    }

    void revealSearchTarget(EditorCategory category, EditorSearchDialog.Location location) {
        this.modules.stream().filter(module -> module.category() == category).findFirst().ifPresent(module -> {
            boolean currentPage = this.screen.selectedModule() == module;
            boolean changesVisible = this.screen.changedOnly();
            if (changesVisible) {
                this.screen.showAllFields();
            }
            if (!currentPage && !this.switchModule(module)) return;
            if (currentPage) {
                this.clearHighlight();
                if (changesVisible) {
                    this.refreshCurrentPanel();
                }
            }
            this.searchLocation = location;
            if (currentPage && !location.field().isEmpty()) {
                UIComponent control = this.panelHost == null ? null : this.findLabel(this.panelHost);
                if (control == null || control.height() <= 0) {
                    this.refreshCurrentPanel();
                    this.screen.requestResponsiveRelayout();
                }
            }
            this.searchTicks = location.field().isEmpty() ? 0 : 20;
        });
    }

    void tickSearch() {
        if (this.highlightTicks > 0 && --this.highlightTicks == 0) this.clearHighlight();
        if (this.searchTicks > 0 && this.panelHost != null && this.screen.searchLayoutReady()) {
            this.searchTicks--;
            UIComponent control = this.findLabel(this.panelHost);
            if (control != null && control.height() > 0) {
                if (control.y() < this.panelScroll.y() || control.y() + control.height() > this.panelScroll.y() + this.panelScroll.height()) {
                    this.screen.restorePanelScroll(Math.max(0, ScrollStateUtil.offset(this.panelScroll) + control.y() - this.panelScroll.y() - 8));
                }
                this.highlighted = control;
                if (control instanceof LabelComponent label) {
                    this.highlightColor = label.color().get();
                    label.color(Color.ofRgb(0xFFFF55));
                } else if (control instanceof AbstractWidget widget) {
                    this.highlightMessage = widget.getMessage();
                    widget.setMessage(this.highlightMessage.copy().withStyle(ChatFormatting.YELLOW));
                }
                this.highlightTicks = 40;
                this.searchTicks = 0;
                this.searchLocation = null;
            }
        }
    }

    void refreshChangedMarkers(ItemEditorChangeSet changes) {
        this.clearChangedMarkers();
        this.entryFields.forEach((control, field) -> {
            control.tooltip(field.changed() ? List.of(field.label(), ItemEditorText.tr("screen.field.reset.tooltip")) : List.of(field.label()));
            if (field.changed()) this.markChanged(control);
        });
        if (!this.screen.changedOnly()) this.boundFields.forEach((control, key) -> {
            boolean changed = this.screen.session().fieldChanged(key);
            Component label = this.restoreLabels.get(control);
            if (label != null) control.tooltip(changed ? List.of(label, ItemEditorText.tr("screen.field.reset.tooltip")) : List.of(label));
            if (changed) this.markChanged(control);
        });
        if (this.currentPanelTargets.isEmpty() || this.panelHost == null || this.screen.changedOnly()) {
            return;
        }

        Set<String> changedTerms = new HashSet<>();
        for (ItemEditorChangeSet.Change change : changes.forCategory(this.screen.selectedModule().category())) {
            changedTerms.add(change.id().equals("itemeditor:count") ? "count" : change.id());
        }
        if (changedTerms.isEmpty()) {
            return;
        }

        for (Target target : this.currentPanelTargets) {
            if (target.location() == null || !matchesChangedTerm(target.terms(), changedTerms)) {
                continue;
            }
            UIComponent control = this.findLabel(this.panelHost, target.location());
            if (control == null || this.boundFields.containsKey(control) || this.entryFields.containsKey(control)) {
                continue;
            }
            this.markChanged(control);
            ParentUIComponent parent = this.fieldParents.get(control);
            if (parent != null) for (UIComponent sibling : parent.children()) {
                if (sibling instanceof AbstractWidget && !this.boundFields.containsKey(sibling) && !this.entryFields.containsKey(sibling))
                    this.markChanged(sibling);
            }
        }
    }

    private void bindFieldResets(UIComponent component) {
        this.bindFieldResets(component, null, null);
    }

    private void bindFieldResets(UIComponent component, String inheritedKey, UiFactory.EntryField inheritedEntry) {
        var entry = UiFactory.entryField(component);
        if (entry == null) entry = inheritedEntry;
        if (entry != null && (component instanceof LabelComponent || component instanceof AbstractWidget)) {
            var field = entry;
            this.entryFields.put(component, field);
            component.mouseDown().subscribe((click, doubled) -> {
                if (click.button() != InputConstants.MOUSE_BUTTON_RIGHT || !this.screen.isDialogClosed()) return false;
                this.screen.confirmRestore(field.label(), Objects.toString(field.current().get(), ""), Objects.toString(field.original(), ""), field.restore());
                return true;
            });
        }
        String explicitKey = UiFactory.fieldKey(component);
        String childKey = explicitKey != null ? explicitKey : inheritedKey;
        String key = resetKey(component);
        if (key == null) key = childKey;
        if (key != null && entry == null) {
            this.boundFields.put(component, key);
            if (component instanceof LabelComponent || component instanceof AbstractWidget) {
                this.bindFieldReset(component, Component.translatable(ItemEditorFieldReset.labelKey(key)), key);
            }
        }
        if (component instanceof ParentUIComponent parent) {
            for (UIComponent child : parent.children()) {
                this.fieldParents.put(child, parent);
                this.bindFieldResets(child, childKey, entry);
            }
        }
    }

    private void bindFieldReset(UIComponent component, Component label, String key) {
        this.restoreLabels.put(component, label);
        component.tooltip(this.screen.session().fieldChanged(key) ? List.of(label, ItemEditorText.tr("screen.field.reset.tooltip")) : List.of(label));
        component.mouseDown().subscribe((click, doubled) -> {
            if (click.button() != InputConstants.MOUSE_BUTTON_RIGHT || !this.screen.isDialogClosed()) return false;
            this.screen.confirmRestore(label, this.screen.session().fieldValue(key, false), this.screen.session().fieldValue(key, true),
                    () -> this.screen.session().resetField(key));
            return true;
        });
    }

    private static String resetKey(UIComponent component) {
        String explicitKey = UiFactory.fieldKey(component);
        if (explicitKey != null) return explicitKey;
        if (component.id() != null && ItemEditorFieldReset.supports(component.id())) return component.id();
        Component text = component instanceof LabelComponent label ? label.text() : component instanceof AbstractWidget widget ? widget.getMessage() : null;
        return text != null && text.getContents() instanceof TranslatableContents translated && ItemEditorFieldReset.supports(translated.getKey())
                ? translated.getKey()
                : null;
    }

    private static boolean matchesChangedTerm(String terms, Set<String> changedTerms) {
        for (String term : terms.split("\\s+")) {
            if (changedTerms.contains(term)) {
                return true;
            }
        }
        return false;
    }

    private void markChanged(UIComponent component) {
        if (component instanceof TextBoxComponent) {
            return;
        }
        if (component instanceof LabelComponent label) {
            Component original = this.changedLabels.computeIfAbsent(label, ignored -> label.text());
            label.text(UiFactory.withChangedMarker(original));
        } else if (component instanceof AbstractWidget widget) {
            Component original = this.changedWidgets.computeIfAbsent(widget, ignored -> widget.getMessage());
            widget.setMessage(UiFactory.withChangedMarker(original));
        }
    }

    private void clearChangedMarkers() {
        this.changedLabels.forEach(LabelComponent::text);
        this.changedWidgets.forEach(AbstractWidget::setMessage);
        this.changedLabels.clear();
        this.changedWidgets.clear();
    }

    private UIComponent findLabel(UIComponent component) {
        return this.findLabel(component, this.searchLocation);
    }

    private UIComponent findLabel(UIComponent component, EditorSearchDialog.Location location) {
        if (!location.scope().isEmpty()) {
            component = findScope(component, location.scope());
            if (component == null) return null;
        }
        return this.findLabel(component, false, location.field());
    }

    private static UIComponent findScope(UIComponent component, String id) {
        if (id.equals(component.id())) return component;
        if (component instanceof ParentUIComponent parent) {
            for (UIComponent child : parent.children()) {
                UIComponent found = findScope(child, id);
                if (found != null) return found;
            }
        }
        return null;
    }

    private UIComponent findLabel(UIComponent component, boolean anchor, String key) {
        boolean matchesAnchor = anchor || key.equals(component.id()) || key.equals(UiFactory.fieldKey(component));
        switch (component) {
            case LabelComponent label when matchesAnchor || label.text().getContents() instanceof TranslatableContents text && text.getKey().equals(key) -> {
                return label;
            }
            case AbstractWidget widget when matchesAnchor
                    || widget.getMessage().getContents() instanceof TranslatableContents text && text.getKey().equals(key) -> {
                return component;
            }
            default -> {
            }
        }
        if (component instanceof ParentUIComponent parent) {
            for (UIComponent child : parent.children()) {
                UIComponent found = this.findLabel(child, matchesAnchor, key);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void clearHighlight() {
        if (this.highlighted instanceof LabelComponent label) label.color(this.highlightColor);
        else if (this.highlighted instanceof AbstractWidget widget) widget.setMessage(this.highlightMessage);
        this.highlighted = null;
    }

    private boolean switchModule(EditorModule module) {
        if (!this.prepareTransition(module)) return false;
        if (this.displayedPanel != null) {
            this.panelScrollOffsets.put(this.displayedPanel, this.screen.panelScrollOffsetToRemember());
        }
        double scrollAmount = this.panelScrollOffsets.getOrDefault(new PanelView(module.category(), this.screen.changedOnly()), 0d);
        this.clearHighlight();
        this.searchTicks = 0;
        this.screen.setSelectedModule(module);
        if (module.category() != EditorCategory.RAW_EDITOR && this.screen.leaveRawFocusMode(scrollAmount)) return true;
        this.screen.deferPanelScrollRestore(scrollAmount);
        this.refreshCurrentPanel(scrollAmount);
        this.screen.requestResponsiveRelayout();
        return true;
    }

    private record PanelView(EditorCategory category, boolean changedOnly) {}

    boolean hasMeasuredResponsiveWidths() {
        if (this.panelScroll == null || this.panelScroll.width() <= 0) {
            return false;
        }
        if (this.screen.categoriesRailCollapsed()) {
            return true;
        }
        return this.tabs != null && this.tabs.width() > 0;
    }

    int measuredTabsWidth() {
        if (this.tabs != null && this.tabs.width() > 0) {
            return this.tabs.width();
        }
        return this.currentTabsWidth();
    }

    int measuredPanelWidth() {
        return this.panelScroll == null ? 0 : this.panelScroll.width();
    }

    private int categoryHeaderTextWidthHint() {
        int headerReserve = Math.max(8, UiFactory.scaledPixels(CATEGORY_HEADER_HORIZONTAL_RESERVE_BASE + CATEGORY_HEADER_ACTIONS_WIDTH));
        int panelWidth = this.panelScroll == null ? 0 : this.panelScroll.width();
        if (panelWidth > 0) {
            return Math.max(CATEGORY_TEXT_WIDTH_MIN, panelWidth - headerReserve);
        }

        int panelHint = this.screen.editorContentWidthHint();
        if (panelHint > 0) {
            return Math.max(CATEGORY_TEXT_WIDTH_MIN, panelHint - headerReserve);
        }

        return Math.max(CATEGORY_HEADER_FALLBACK_MIN, this.screen.screenWidth() / 3);
    }

    private int currentTabsWidth() {
        if (this.tabs != null) {
            int tabsWidth = this.tabs.width();
            if (tabsWidth > 0) {
                return tabsWidth;
            }
        }
        int shellWidth = this.screen.estimatedShellWidth();
        int estimatedBodyGap = UiFactory.scaledPixels(ESTIMATED_BODY_GAP_BASE);
        int available = Math.max(1, shellWidth - (estimatedBodyGap * 2));
        int base = (int) Math.round(available * TAB_WIDTH_RATIO);
        int preferred = Math.clamp(base, TABS_MIN_WIDTH, TABS_MAX_WIDTH);
        return Math.min(available, preferred);
    }
}
