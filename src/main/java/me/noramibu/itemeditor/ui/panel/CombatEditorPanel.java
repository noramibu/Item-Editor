package me.noramibu.itemeditor.ui.panel;

import io.wispforest.owo.ui.core.UIComponent;
import java.util.List;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.ui.panel.specialdata.CombatSpecialDataSection;
import me.noramibu.itemeditor.ui.panel.specialdata.SpecialDataPanelContext;
import me.noramibu.itemeditor.ui.screen.ItemEditorScreen;

public final class CombatEditorPanel implements EditorPanel {
    private final SpecialDataPanelContext context;

    public CombatEditorPanel(ItemEditorScreen screen) {
        this.context = new SpecialDataPanelContext(screen);
    }

    @Override
    public List<EditorSearchDialog.Target> searchTargets() {
        return CombatSpecialDataSection.searchTargets(this.context);
    }

    @Override
    public UIComponent build() {
        return CombatSpecialDataSection.build(this.context);
    }
}
