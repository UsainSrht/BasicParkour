package me.usainsrht.basicparkour.core.hologram;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ObjectComponent;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Pixel-exact column layout for a single LEFT-aligned text display.
 *
 * <p>A text display has one alignment for the whole entity, so columns are built with padding instead:
 * every line is measured in pixels using the default font, then padded with
 * <ul>
 *   <li>normal spaces (4px each) and</li>
 *   <li>bold zero-width non-joiners (U+200C, 1px each: 0px normally, +1px for bold)</li>
 * </ul>
 * which gives 1px granularity. A line containing {@link #ALIGN} is split there: the left part stays on the
 * left edge and the right part is pushed to the right edge of the widest line. Every other line is centred.</p>
 *
 * <p>Widths: default-font glyph advance = glyph width + 1px, +1px when bold; object components (player heads,
 * sprites) are 8px. Unifont characters are approximated (see {@code glyphWidth}); text in other fonts is not measured.</p>
 */
public final class ColumnLayout {

    /** Marker in an entry format: text before it is the left column, text after it the right column. */
    public static final String ALIGN = "{align}";

    private static final char ZWNJ = '‌';
    private static final int SPACE_ADVANCE = 4;
    private static final int OBJECT_WIDTH = 8;
    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private ColumnLayout() {}

    /** Lays the lines out as described in the class comment. Returns a new list. */
    public static @NotNull List<String> apply(@NotNull List<String> lines, int minGapPx) {
        return apply(lines, minGapPx, TagResolver.empty());
    }

    /**
     * Same as {@link #apply(List, int)}; {@code tags} resolves any custom tags in the lines while measuring
     * (e.g. {@code <basicparkour_player_display:uuid>}, which FancyHolograms resolves later through MiniPlaceholders).
     */
    public static @NotNull List<String> apply(@NotNull List<String> lines, int minGapPx, @NotNull TagResolver tags) {
        int n = lines.size();
        int[] leftW = new int[n];
        int[] rightW = new int[n];
        int[] plainW = new int[n];
        String[] left = new String[n];
        String[] right = new String[n];
        boolean[] entry = new boolean[n];

        int width = 0;
        for (int i = 0; i < n; i++) {
            String line = lines.get(i);
            int idx = line.indexOf(ALIGN);
            if (idx >= 0) {
                entry[i] = true;
                left[i] = line.substring(0, idx);
                right[i] = line.substring(idx + ALIGN.length()).replace(ALIGN, "");
                leftW[i] = measure(left[i], tags);
                rightW[i] = measure(right[i], tags);
                java.util.logging.Logger.getLogger("BasicParkour").info("[ColumnLayout] line " + i
                    + " leftW=" + leftW[i] + " rightW=" + rightW[i] + "\n  L: " + explain(left[i], tags)
                    + "\n  R: " + explain(right[i], tags));
                width = Math.max(width, leftW[i] + Math.max(0, minGapPx) + rightW[i]);
            } else {
                plainW[i] = measure(line, tags);
                width = Math.max(width, plainW[i]);
            }
        }

        List<String> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            if (entry[i]) {
                out.add(left[i] + pad(width - leftW[i] - rightW[i]) + right[i]);
            } else if (plainW[i] > 0) {
                out.add(pad((width - plainW[i]) / 2) + lines.get(i));
            } else {
                out.add(lines.get(i));
            }
        }
        return out;
    }

    /** For providers/holograms that cannot use columns: replaces the marker with a plain space. */
    public static @NotNull List<String> stripMarkers(@NotNull List<String> lines) {
        List<String> out = new ArrayList<>(lines.size());
        for (String line : lines) out.add(line.replace(ALIGN, " "));
        return out;
    }

    /** MiniMessage for exactly {@code px} pixels of empty space (non-bold spaces + bold ZWNJs). */
    static @NotNull String pad(int px) {
        if (px <= 0) return "";
        int spaces = px / SPACE_ADVANCE;
        int fine = px % SPACE_ADVANCE;
        StringBuilder sb = new StringBuilder();
        if (fine > 0) {
            sb.append("<bold>");
            for (int i = 0; i < fine; i++) sb.append(ZWNJ);
            sb.append("</bold>");
        }
        if (spaces > 0) {
            sb.append("<bold:false>");
            for (int i = 0; i < spaces; i++) sb.append(' ');
            sb.append("</bold>");
        }
        return sb.toString();
    }

    /** Width in pixels of a MiniMessage string (tags are parsed, so colours/bold/heads are accounted for). */
    static int measure(@NotNull String miniMessage) {
        return measure(miniMessage, TagResolver.empty());
    }

    static int measure(@NotNull String miniMessage, @NotNull TagResolver tags) {
        if (miniMessage.isEmpty()) return 0;
        try {
            return width(MINI.deserialize(miniMessage, tags), false);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Debug: per-component breakdown of how a MiniMessage string is measured. */
    public static @NotNull String explain(@NotNull String miniMessage, @NotNull TagResolver tags) {
        StringBuilder sb = new StringBuilder();
        try {
            explain(MINI.deserialize(miniMessage, tags), false, sb);
        } catch (Throwable t) {
            sb.append("ERR ").append(t);
        }
        return sb.toString();
    }

    private static void explain(@NotNull Component c, boolean inheritedBold, @NotNull StringBuilder sb) {
        TextDecoration.State state = c.style().decoration(TextDecoration.BOLD);
        boolean bold = state == TextDecoration.State.NOT_SET ? inheritedBold : state == TextDecoration.State.TRUE;
        sb.append('{').append(c.getClass().getSimpleName().replace("Impl", ""));
        if (c.style().font() != null) sb.append(" font=").append(c.style().font());
        if (bold) sb.append(" bold");
        if (c instanceof TextComponent t) {
            StringBuilder cps = new StringBuilder();
            t.content().codePoints().forEach(cp -> cps.append(cp < 128 ? String.valueOf((char) cp) : String.format("U+%04X", cp)));
            sb.append(" \"").append(cps).append("\" w=").append(textWidth(t.content(), bold));
        } else if (c instanceof ObjectComponent) {
            sb.append(" w=").append(OBJECT_WIDTH);
        }
        for (Component child : c.children()) explain(child, bold, sb);
        sb.append('}');
    }

    private static int width(@NotNull Component c, boolean inheritedBold) {
        TextDecoration.State state = c.style().decoration(TextDecoration.BOLD);
        boolean bold = state == TextDecoration.State.NOT_SET ? inheritedBold : state == TextDecoration.State.TRUE;

        int w = 0;
        if (c instanceof TextComponent text) {
            w += textWidth(text.content(), bold);
        } else if (c instanceof ObjectComponent) {
            w += OBJECT_WIDTH;
        }
        for (Component child : c.children()) w += width(child, bold);
        return w;
    }

    private static int textWidth(@NotNull String s, boolean bold) {
        int w = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == ZWNJ) {
                w += bold ? 1 : 0;
            } else if (cp == ' ') {
                w += SPACE_ADVANCE + (bold ? 1 : 0);
            } else {
                w += glyphWidth(cp) + 1 + (bold ? 1 : 0);
            }
        }
        return w;
    }

    /**
     * Glyph width (without the 1px spacing) in Minecraft's default font.
     * ASCII and Latin-1/Extended-A come from the bitmap font. Anything else falls back to the Unifont
     * provider, where a half-width glyph is 4px (measured in-game for the box-drawing characters used in
     * the default header) and a full-width (CJK etc.) glyph is 8px.
     */
    private static int glyphWidth(int cp) {
        switch (cp) {
            case '!', ',', '.', ':', ';', 'i', '|', 'ı' -> { return 1; }
            case '\'', 'l', '`' -> { return 2; }
            case 'I', '[', ']', 't', '"', 'İ' -> { return 3; }
            case '(', ')', '*', '<', '>', 'f', 'k', '{', '}' -> { return 4; }
            case '@', '~' -> { return 6; }
            default -> { }
        }
        if (cp < 0x80 || (cp >= 0xA0 && cp <= 0x17F)) return 5;   // ASCII, Latin-1, Latin Extended-A
        if (isFullWidth(cp)) return 8;
        return 4;                                                  // other Unifont glyphs: half-width
    }

    private static boolean isFullWidth(int cp) {
        return (cp >= 0x1100 && cp <= 0x115F)
            || (cp >= 0x2E80 && cp <= 0xA4CF)
            || (cp >= 0xAC00 && cp <= 0xD7A3)
            || (cp >= 0xF900 && cp <= 0xFAFF)
            || (cp >= 0xFE30 && cp <= 0xFE6F)
            || (cp >= 0xFF00 && cp <= 0xFF60)
            || (cp >= 0xFFE0 && cp <= 0xFFE6);
    }
}
