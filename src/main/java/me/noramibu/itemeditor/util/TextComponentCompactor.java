package me.noramibu.itemeditor.util;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;

public final class TextComponentCompactor {
    private static final List<String> STYLES = List.of("color", "shadow_color", "font", "bold", "italic", "underlined", "strikethrough", "obfuscated");

    private TextComponentCompactor() {}

    static Component smaller(Component source, Component alternative) {
        var before = ComponentSerialization.CODEC.encodeStart(NbtOps.INSTANCE, source).result();
        var after = ComponentSerialization.CODEC.encodeStart(NbtOps.INSTANCE, alternative).result();
        return before.isPresent() && after.isPresent() && bytes(after.get()) < bytes(before.get()) ? alternative : source;
    }

    private static int bytes(Tag tag) {
        var output = new DataOutputStream(OutputStream.nullOutputStream());
        try {
            tag.write(output);
            return output.size();
        } catch (IOException exception) {
            return Integer.MAX_VALUE;
        }
    }

    static Component compactGeneratedArt(Component source) {
        MutableComponent candidate = source.plainCopy().setStyle(source.getStyle());
        boolean changed = false;
        for (Component child : source.getSiblings()) {
            Component next = child;
            var style = child.getStyle().applyTo(source.getStyle());
            if (child.getSiblings().isEmpty() && !style.isUnderlined() && !style.isStrikethrough() && !style.isObfuscated()
                    && child.getString().codePoints().allMatch(c -> c == ' ' || c == 0x200c) && child.getStyle().getColor() != null) {
                next = child.copy().setStyle(child.getStyle().withColor((TextColor) null));
                changed = true;
            }
            candidate.append(next);
        }
        if (!changed) return source;
        Component original = compact(source);
        return smaller(original, compact(candidate)) == original ? source : candidate;
    }

    public static Component compact(Component source) {
        var encoded = ComponentSerialization.CODEC.encodeStart(NbtOps.INSTANCE, source).result();
        if (encoded.isEmpty() || !(encoded.get() instanceof CompoundTag original)) return source;
        var runs = new ArrayList<Run>();
        CompoundTag inherited = new CompoundTag();
        if (!collect(original, inherited, runs)) return source;
        Tag candidate = runs.isEmpty() ? StringTag.valueOf("") : build(runs, bestRoot(runs, inherited), inherited, true);
        if (bytes(candidate) >= bytes(original)) return source;
        return ComponentSerialization.CODEC.parse(NbtOps.INSTANCE, candidate).result().orElse(source);
    }

    private record Run(StringBuilder text, CompoundTag style) {}

    private static boolean collect(Tag tag, CompoundTag inherited, List<Run> runs) {
        String text;
        CompoundTag style = inherited;
        ListTag extra = null;
        if (tag instanceof StringTag string) {
            text = string.value();
        } else if (tag instanceof CompoundTag node && node.get("text") instanceof StringTag literal) {
            for (String key : node.keySet()) {
                if (key.equals("text") || key.equals("extra")) continue;
                if (!STYLES.contains(key)) return false;
                if (style == inherited) style = inherited.copy();
                style.put(key, node.get(key));
            }
            text = literal.value();
            extra = node.get("extra") instanceof ListTag children ? children : null;
        } else {
            return false;
        }
        if (text.indexOf('\u00a7') >= 0) return false;
        if (!text.isEmpty()) {
            Run last = runs.isEmpty() ? null : runs.getLast();
            if (last != null && last.style.equals(style) && last.text.length() + (long) text.length() <= 16000
                    && !(Character.isHighSurrogate(last.text.charAt(last.text.length() - 1)) && Character.isLowSurrogate(text.charAt(0)))) {
                last.text.append(text);
            } else {
                runs.add(new Run(new StringBuilder(text), style));
            }
        }
        if (extra != null) {
            for (Tag child : extra) {
                if (!collect(child, style, runs)) return false;
            }
        }
        return true;
    }

    private static CompoundTag bestRoot(List<Run> runs, CompoundTag inherited) {
        if (runs.size() == 1) return runs.getFirst().style;
        Map<CompoundTag, Integer> styles = new LinkedHashMap<>();
        for (Run run : runs)
            styles.merge(run.style, 1, Integer::sum);

        Map<String, Map<Tag, Long>> costs = new LinkedHashMap<>();
        CompoundTag cheapestFields = new CompoundTag();
        for (String key : STYLES) {
            Map<Tag, Integer> counts = new LinkedHashMap<>();
            styles.forEach((style, count) -> counts.merge(style.get(key), count, Integer::sum));
            Map<Tag, Long> fieldCosts = new HashMap<>();
            Tag parent = inherited.get(key);
            Tag best = parent;
            if (counts.containsKey(null) || (key.equals("font") && counts.size() > 1)) {
                fieldCosts.put(parent, 0L);
            } else {
                counts.putIfAbsent(parent, 0);
                long min = Long.MAX_VALUE;
                for (var entry : counts.entrySet()) {
                    Tag value = entry.getKey();
                    long fieldSize = value == null ? 0 : 3L + key.length() + bytes(value);
                    long cost = ((Objects.equals(value, parent) ? 0L : 1L) - entry.getValue()) * fieldSize;
                    fieldCosts.put(value, cost);
                    if (cost < min) {
                        min = cost;
                        best = value;
                    }
                }
            }
            if (best != null) cheapestFields.put(key, best);
            costs.put(key, fieldCosts);
        }

        CompoundTag best = cheapestFields;
        long min = rootCost(best, costs, styles, runs);
        for (CompoundTag observed : styles.keySet()) {
            long cost = rootCost(observed, costs, styles, runs);
            if (cost < min) {
                best = observed;
                min = cost;
            }
        }
        return best;
    }

    private static long rootCost(CompoundTag root, Map<String, Map<Tag, Long>> costs, Map<CompoundTag, Integer> styles, List<Run> runs) {
        long cost = 0;
        for (var field : costs.entrySet()) {
            Long value = field.getValue().get(root.get(field.getKey()));
            if (value == null) return Long.MAX_VALUE;
            cost += value;
        }
        int plain = styles.getOrDefault(root, 0);
        if (plain == 0) return cost;
        boolean first = root.equals(runs.getFirst().style);
        return cost - (first ? 10 : 0) - (long) (plain - (first ? 1 : 0)) * (plain == runs.size() ? 8 : 4);
    }

    private static Tag build(List<Run> runs, CompoundTag root, CompoundTag inherited, boolean groupFonts) {
        CompoundTag node = differences(root, inherited);
        int start = 0;
        String own = "";
        if (root.equals(runs.getFirst().style)) {
            own = runs.getFirst().text.toString();
            start++;
        }
        if (start == runs.size() && node.isEmpty()) return StringTag.valueOf(own);
        node.putString("text", own);
        var extra = new ListTag();
        while (start < runs.size()) {
            Tag font = groupFonts ? runs.get(start).style.get("font") : null;
            int end = start + 1;
            if (font != null && !font.equals(root.get("font"))) {
                while (end < runs.size() && font.equals(runs.get(end).style.get("font")))
                    end++;
            }
            int offset = extra.size();
            long flatSize = 0;
            for (int i = start; i < end; i++) {
                Run run = runs.get(i);
                CompoundTag style = differences(run.style, root);
                Tag leaf;
                if (style.isEmpty()) {
                    leaf = StringTag.valueOf(run.text.toString());
                } else {
                    style.putString("text", run.text.toString());
                    leaf = style;
                }
                extra.add(leaf);
                if (end > start + 1) flatSize += bytes(leaf);
            }
            if (end > start + 1) {
                var members = runs.subList(start, end);
                Tag group = build(members, bestRoot(members, root), root, false);
                if (bytes(group) < flatSize) {
                    extra.subList(offset, extra.size()).clear();
                    extra.add(group);
                }
            }
            start = end;
        }
        if (!extra.isEmpty()) node.put("extra", extra);
        return node;
    }

    private static CompoundTag differences(CompoundTag style, CompoundTag parent) {
        var delta = new CompoundTag();
        for (String key : style.keySet()) {
            Tag value = style.get(key);
            if (!value.equals(parent.get(key))) delta.put(key, value);
        }
        return delta;
    }
}
