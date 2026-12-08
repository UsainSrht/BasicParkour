package me.usainsrht.basicparkour.core.hologram;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ColumnLayoutTest {

    @Test
    void measuresDefaultFontAdvances() {
        assertEquals(18, ColumnLayout.measure("abc"));              // 3 x (5 + 1)
        assertEquals(2, ColumnLayout.measure("i"));                 // 1 + 1
        assertEquals(4, ColumnLayout.measure(" "));
        assertEquals(14, ColumnLayout.measure("<bold>ab</bold>"));  // bold adds 1px per glyph: 2 x 7
        assertEquals(3, ColumnLayout.measure("<bold>‌‌‌</bold>")); // bold ZWNJ = 1px
        assertEquals(0, ColumnLayout.measure("‌‌"));      // plain ZWNJ = 0px
        assertEquals(8, ColumnLayout.measure("<head:Notch>"));      // object component
    }

    @Test
    void measuresCalibratedUnicodeGlyphs() {
        assertEquals(5, ColumnLayout.measure("━"));   // box drawing = half-width unifont: 4 + 1 (in-game)
        assertEquals(4, ColumnLayout.measure("İ"));   // İ is narrow like I: 3 + 1
        assertEquals(9, ColumnLayout.measure("中"));   // full-width unifont: 8 + 1
    }

    @Test
    void measuresCustomTagsThroughResolver() {
        var head = net.kyori.adventure.text.Component.object(
            net.kyori.adventure.text.object.ObjectContents.playerHead()
                .id(java.util.UUID.randomUUID())
                .profileProperty(net.kyori.adventure.text.object.PlayerHeadObjectContents.property("textures", "abc"))
                .build());
        var name = net.kyori.adventure.text.Component.text("Notch");
        var resolver = net.kyori.adventure.text.minimessage.tag.resolver.TagResolver.resolver("test_name",
            (args, ctx) -> net.kyori.adventure.text.minimessage.tag.Tag.selfClosingInserting(
                net.kyori.adventure.text.Component.empty().children(List.of(head, head, name))));
        // two textured heads (8px each) + "Notch" (N6 o6 t4 c6 h6 = 28)
        assertEquals(8 + 8 + 28, ColumnLayout.measure("<test_name>", resolver));
    }

    @Test
    void paddingIsPixelExact() {
        for (int px = 0; px <= 80; px++) {
            assertEquals(px, ColumnLayout.measure(ColumnLayout.pad(px)), "pad(" + px + ")");
        }
    }

    @Test
    void paddingIsExactInsideBoldContext() {
        for (int px = 1; px <= 40; px++) {
            assertEquals(px, ColumnLayout.measure("<bold>" + ColumnLayout.pad(px) + "</bold>") ,
                "bold context pad(" + px + ")");
        }
    }

    @Test
    void rowsShareTheSameWidthAndTitleIsCentred() {
        List<String> lines = List.of(
            "TITLE",
            "#1 Notch{align}01:23.456",
            "#2 jeb_{align}02:00.000",
            "#10 Dinnerbone{align}1:02:03.000");
        List<String> out = ColumnLayout.apply(lines, 12);

        int width = ColumnLayout.measure(out.get(3));
        assertEquals(width, ColumnLayout.measure(out.get(1)));
        assertEquals(width, ColumnLayout.measure(out.get(2)));

        int titleLeft = ColumnLayout.measure(out.get(0)) - ColumnLayout.measure("TITLE");
        assertEquals((width - ColumnLayout.measure("TITLE")) / 2, titleLeft);
    }

    @Test
    void minimumGapIsKept() {
        List<String> out = ColumnLayout.apply(List.of("ab{align}cd"), 12);
        assertEquals(ColumnLayout.measure("ab") + 12 + ColumnLayout.measure("cd"), ColumnLayout.measure(out.get(0)));
    }

    @Test
    void stripMarkersFallsBackToSpace() {
        assertEquals(List.of("a b"), ColumnLayout.stripMarkers(List.of("a{align}b")));
    }
}
