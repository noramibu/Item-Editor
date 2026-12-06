package me.noramibu.itemeditor.ui.component;

import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.Size;
import io.wispforest.owo.ui.core.Sizing;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.client.Minecraft;

final class PackedActionLayout extends FlowLayout {
    private static final int LABEL_PADDING = 8;

    private final List<ButtonComponent> buttons;
    private final List<Integer> preferredWidths;
    private final boolean forceSingleRow;
    private final boolean fillRows;

    PackedActionLayout(List<ButtonComponent> buttons, int gap, boolean forceSingleRow, boolean fillRows) {
        super(Sizing.fill(100), Sizing.content(), FlowLayout.Algorithm.LTR_TEXT);
        this.buttons = List.copyOf(buttons);
        this.preferredWidths = buttons.stream().map(PackedActionLayout::preferredWidth).toList();
        this.forceSingleRow = forceSingleRow;
        this.fillRows = fillRows;
        this.gap(gap);
        this.children(buttons);
    }

    @Override
    public void layout(Size space) {
        int availableWidth = Math.max(1, this.calculateChildSpace(space).width());
        List<List<Integer>> rows = actionRows(availableWidth, this.gap(), this.preferredWidths, this.forceSingleRow);

        for (List<Integer> row : rows) {
            applyRowWidths(row, availableWidth);
        }
        super.layout(space);
    }

    private void applyRowWidths(List<Integer> row, int availableWidth) {
        if (this.fillRows) {
            int count = row.size();
            int gapsWidth = this.gap() * (count - 1);
            int usableWidth = Math.max(count, availableWidth - gapsWidth);
            int baseWidth = usableWidth / count;
            int remainder = usableWidth % count;
            for (int index : row) {
                setButtonWidth(index, baseWidth + (remainder-- > 0 ? 1 : 0));
            }
            return;
        }

        for (int index : row) {
            setButtonWidth(index, Math.min(availableWidth, this.preferredWidths.get(index)));
        }
    }

    private void setButtonWidth(int index, int width) {
        ButtonComponent button = this.buttons.get(index);
        Sizing sizing = Sizing.fixed(width);
        if (!button.horizontalSizing().get().equals(sizing)) {
            button.horizontalSizing(sizing);
        }
        button.margins(Insets.bottom(this.gap()));
    }

    static List<List<Integer>> actionRows(int available, int gap, List<Integer> preferred, boolean singleRow) {
        if (preferred.isEmpty()) return List.of();
        if (!singleRow) return packedRows(available, gap, preferred);
        int minimumButtonWidth = preferred.stream().mapToInt(width -> Math.clamp(width, 1, 44)).max().orElse(1);
        long minimum = (long) minimumButtonWidth * preferred.size() + (long) gap * (preferred.size() - 1);
        return minimum <= available ? List.of(IntStream.range(0, preferred.size()).boxed().toList()) : packedRows(available, gap, preferred);
    }

    static List<List<Integer>> packedRows(int availableWidth, int gap, List<Integer> preferredWidths) {
        List<List<Integer>> rows = new ArrayList<>();
        List<Integer> row = new ArrayList<>();
        int usedWidth = 0;
        for (int index = 0; index < preferredWidths.size(); index++) {
            int width = Math.clamp(preferredWidths.get(index), 1, Math.max(1, availableWidth));
            int requiredWidth = row.isEmpty() ? width : gap + width;
            if (!row.isEmpty() && usedWidth + requiredWidth > availableWidth) {
                rows.add(row);
                row = new ArrayList<>();
                usedWidth = 0;
                requiredWidth = width;
            }
            row.add(index);
            usedWidth += requiredWidth;
        }
        if (!row.isEmpty()) {
            rows.add(row);
        }
        return rows;
    }

    private static int preferredWidth(ButtonComponent button) {
        Sizing sizing = button.horizontalSizing().get();
        int configuredWidth = sizing.method == Sizing.Method.FIXED ? sizing.value : 0;
        return configuredWidth > 0 ? configuredWidth : Minecraft.getInstance().font.width(button.getMessage()) + LABEL_PADDING;
    }
}
