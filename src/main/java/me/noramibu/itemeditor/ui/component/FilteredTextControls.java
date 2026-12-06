package me.noramibu.itemeditor.ui.component;

import com.mojang.blaze3d.platform.InputConstants;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.container.UIContainers;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.UIComponent;
import io.wispforest.owo.ui.core.VerticalAlignment;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import me.noramibu.itemeditor.ui.panel.PanelBindings;
import me.noramibu.itemeditor.ui.screen.ItemEditorScreen;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.network.chat.Component;

public final class FilteredTextControls {
    private FilteredTextControls() {}

    public static FlowLayout mode(UIComponent renderObjects, boolean filtered, Consumer<Boolean> select) {
        var row = UIContainers.ltrTextFlow(Sizing.fill(100), Sizing.content());
        row.gap(UiFactory.scaleProfile().spacing());
        row.verticalAlignment(VerticalAlignment.CENTER);
        return row.child(renderObjects).child(UiFactory.checkbox(ItemEditorText.tr("common.filtered"), filtered, select));
    }

    public static <T> void bind(ItemEditorScreen screen, UIComponent editor, Component label, Supplier<T> current, T original, Consumer<T> set) {
        Runnable restore = () -> PanelBindings.mutate(screen, () -> set.accept(original));
        editor.mouseDown().subscribe((click, doubled) -> {
            if (click.button() != InputConstants.MOUSE_BUTTON_RIGHT || !screen.isDialogClosed()) return false;
            T currentValue = current.get();
            boolean canClear = currentValue != null;
            boolean canRestore = !Objects.equals(currentValue, original);
            if (!canClear && !canRestore) return false;
            screen.openContextMenu(editor.x() + click.x(), editor.y() + click.y(), menu -> {
                if (canClear) {
                    menu.button(ItemEditorText.tr("common.clear_filtered_override"), dropdown -> {
                        dropdown.remove();
                        PanelBindings.mutateRefresh(screen, () -> set.accept(null));
                    });
                }
                if (canRestore) {
                    if (canClear) menu.divider();
                    menu.button(ItemEditorText.tr("common.restore_original"), dropdown -> {
                        dropdown.remove();
                        screen.confirmRestore(label, current.get(), original, restore);
                    });
                }
            });
            return true;
        });
    }
}
