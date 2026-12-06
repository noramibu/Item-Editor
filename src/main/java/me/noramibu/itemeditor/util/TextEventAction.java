package me.noramibu.itemeditor.util;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

public enum TextEventAction {
    OPEN_URL("open_url"), OPEN_FILE("open_file"), RUN_COMMAND("run_command"), SUGGEST_COMMAND("suggest_command"), CHANGE_PAGE("change_page"), COPY_TO_CLIPBOARD(
            "copy_to_clipboard"), CUSTOM("custom"), SHOW_TEXT("show_text"), SHOW_ITEM("show_item"), SHOW_ENTITY("show_entity");

    private static final Map<String, TextEventAction> BY_ID = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(TextEventAction::id, Function.identity()));

    private final String id;

    TextEventAction(String id) {
        this.id = id;
    }

    public String id() {
        return this.id;
    }

    public static @Nullable TextEventAction byId(String id) {
        return BY_ID.get(id);
    }
}
