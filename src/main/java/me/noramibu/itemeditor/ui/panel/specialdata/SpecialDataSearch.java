package me.noramibu.itemeditor.ui.panel.specialdata;

import io.wispforest.owo.ui.core.ParentUIComponent;
import io.wispforest.owo.ui.core.UIComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import me.noramibu.itemeditor.editor.EditorCategory;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.util.ItemEditorCapabilities;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

public final class SpecialDataSearch {
    public interface Field {
        String key();

        default Component text() {
            return ItemEditorText.tr(key());
        }
    }

    private SpecialDataSearch() {}

    public static List<EditorSearchDialog.Target> targets(SpecialDataPanelContext context, EditorCategory category, String title, String scope, Runnable expand,
            Field... fields) {
        return targets(context, category, List.of(ItemEditorText.str(title)), scope, expand, fields);
    }

    public static List<EditorSearchDialog.Target> targets(SpecialDataPanelContext context, EditorCategory category, List<String> path, String scope,
            Runnable expand, Field... fields) {
        return targets(categoryTitle(context, category), path, scope, expand, location -> context.screen().revealSearchTarget(category, location), fields);
    }

    static List<EditorSearchDialog.Target> targets(String category, List<String> path, String scope, Runnable expand,
            Consumer<EditorSearchDialog.Location> reveal, Field... fields) {
        var result = new ArrayList<EditorSearchDialog.Target>();
        for (Field field : fields) {
            String label = field.text().getString();
            String terms = field.key() + " " + label + " " + EditorSearchDialog.english(field.key());
            result.add(target(category, path, label, terms, new EditorSearchDialog.Location(scope, ItemEditorText.key(field.key())), expand, reveal));
        }
        return result;
    }

    static EditorSearchDialog.Target target(SpecialDataPanelContext context, List<String> path, String label, String terms, String scope, String id,
            Runnable expand) {
        EditorCategory category = EditorCategory.SPECIAL_DATA;
        return target(categoryTitle(context, category), path, label, terms, new EditorSearchDialog.Location(scope, id), expand,
                location -> context.screen().revealSearchTarget(category, location));
    }

    static EditorSearchDialog.Target target(String category, List<String> parents, String label, String terms, EditorSearchDialog.Location location,
            Runnable expand, Consumer<EditorSearchDialog.Location> reveal) {
        var path = new ArrayList<String>(parents.size() + 2);
        path.add(category);
        path.addAll(parents);
        path.add(label);
        return new EditorSearchDialog.Target(path, terms, () -> {
            expand.run();
            reveal.accept(location);
        });
    }

    record Control(String id, Component label, String terms) {
        EditorSearchDialog.Target target(String category, List<String> parents, String scope, Runnable expand, Consumer<EditorSearchDialog.Location> reveal) {
            String text = label.getString();
            return SpecialDataSearch.target(category, parents, text, terms + " " + text, new EditorSearchDialog.Location(scope, id), expand, reveal);
        }

        EditorSearchDialog.Target target(SpecialDataPanelContext context, List<String> parents, String scope, Runnable expand) {
            return target(categoryTitle(context, EditorCategory.SPECIAL_DATA), parents, scope, expand,
                    location -> context.screen().revealSearchTarget(EditorCategory.SPECIAL_DATA, location));
        }
    }

    static void bindControls(UIComponent component, List<Control> controls) {
        if (component instanceof AbstractWidget widget) {
            Component message = widget.getMessage();
            for (Control control : controls) {
                if ((message.getContents() instanceof TranslatableContents text && text.getKey().equals(control.id()))
                        || message.getString().equals(control.label().getString())) {
                    component.id(control.id());
                    break;
                }
            }
        }
        if (component instanceof ParentUIComponent parent) {
            for (UIComponent child : parent.children())
                bindControls(child, controls);
        }
    }

    static String scope(String prefix, Object entry) {
        return prefix + "-" + Integer.toUnsignedString(System.identityHashCode(entry));
    }

    static String categoryTitle(SpecialDataPanelContext context, EditorCategory category) {
        return (category == EditorCategory.SPECIAL_DATA ? ItemEditorCapabilities.specialDataTitle(context.originalStack()) : category.title()).getString();
    }
}
