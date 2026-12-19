package io.github.PhantomDaze.flexibook.layout;

import io.github.PhantomDaze.flexibook.client.theme.BookTheme;
import io.github.PhantomDaze.flexibook.client.theme.BookThemes;
import io.github.PhantomDaze.flexibook.content.AdaptiveBookContent;
import io.github.PhantomDaze.flexibook.content.BookElement;
import io.github.PhantomDaze.flexibook.content.InlineSpan;
import io.github.PhantomDaze.flexibook.content.LinkAction;
import io.github.PhantomDaze.flexibook.content.StyleFlags;
import io.github.PhantomDaze.flexibook.content.TranslatableText;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Paragraph/Bullet 连续行内流的确定性布局测试：每字符宽 6、固定主题参数，不依赖 MC 字体。
 */
class InlineSpanFlowLayoutTest {

    /** 固定每字符 6 单位；不区分样式。 */
    private static final TextMeasurer MEASURER = (text, style, fontId) -> text == null ? 0 : text.length() * 6;

    private static final TranslationProvider TRANSLATOR = (key, args) -> {
        if ("k.a".equals(key)) {
            return "Alpha";
        }
        if ("k.b".equals(key)) {
            return "Beta";
        }
        if ("e.empty".equals(key)) {
            return "";
        }
        return key;
    };

    private static BookTheme theme(int width, int height, int lineHeight, int paragraphGap, int bulletIndent, int gutter) {
        return BookTheme.Builder.from(BookThemes.DEFAULT)
                .pageContentWidth(width)
                .pageContentHeight(height)
                .lineHeight(lineHeight)
                .paragraphGap(paragraphGap)
                .bulletIndent(bulletIndent)
                .gutter(gutter)
                .build();
    }

    private static List<RenderedPage> layout(BookTheme theme, List<BookElement> elements) {
        return layout(theme, elements, "");
    }

    private static List<RenderedPage> layout(BookTheme theme, List<BookElement> elements, String search) {
        return layout(theme, elements, search, MEASURER);
    }

    private static List<RenderedPage> layout(BookTheme theme, List<BookElement> elements, String search,
                                             TextMeasurer measurer) {
        BookLayoutEngine.clearCache();
        AdaptiveBookContent content = AdaptiveBookContent.ofElements(TranslatableText.of("title"), elements);
        return BookLayoutEngine.layout(content, measurer, TRANSLATOR, theme, "en_us", 2, search);
    }

    private static List<RenderedPage> layoutMarkup(BookTheme theme, String markup) {
        BookLayoutEngine.clearCache();
        AdaptiveBookContent content = AdaptiveBookContent.ofMarkup(TranslatableText.of("title"), markup);
        return BookLayoutEngine.layout(content, MEASURER, TRANSLATOR, theme, "en_us", 2, "");
    }

    private static List<RenderedElement.TextLine> textLines(List<RenderedPage> pages) {
        List<RenderedElement.TextLine> out = new ArrayList<>();
        for (RenderedPage page : pages) {
            for (RenderedElement element : page.elements()) {
                if (element instanceof RenderedElement.TextLine line) {
                    out.add(line);
                }
            }
        }
        return out;
    }

    private static List<RenderedElement.TextLine> textLines(RenderedPage page) {
        List<RenderedElement.TextLine> out = new ArrayList<>();
        for (RenderedElement element : page.elements()) {
            if (element instanceof RenderedElement.TextLine line) {
                out.add(line);
            }
        }
        return out;
    }

    private static List<RenderedElement.TextLine> nonMarkerLines(List<RenderedPage> pages) {
        return textLines(pages).stream()
                .filter(line -> !"•".equals(line.text()))
                .toList();
    }

    private static BookElement paragraph(InlineSpan... spans) {
        return new BookElement.Paragraph(List.of(spans));
    }

    private static BookElement bullet(InlineSpan... spans) {
        return new BookElement.Bullet(List.of(spans));
    }

    private static void assertNoUnpairedSurrogates(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c)) {
                assertTrue(i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1)),
                        "unpaired high surrogate at " + i + " in " + text);
                i++;
            } else {
                assertFalse(Character.isLowSurrogate(c), "unpaired low surrogate at " + i + " in " + text);
            }
        }
    }

    @Test
    void multiSpanInlineFlowSharesLineWithCumulativeX() {
        BookTheme theme = theme(120, 100, 9, 4, 10, 8);
        List<RenderedPage> pages = layout(theme, List.of(paragraph(
                InlineSpan.literal("ab", StyleFlags.EMPTY.withBold(true)),
                InlineSpan.literal("cd", StyleFlags.EMPTY.withItalic(true)),
                InlineSpan.literal("ef", StyleFlags.EMPTY.withUnderline(true))
        )));
        List<RenderedElement.TextLine> lines = textLines(pages);
        assertEquals(3, lines.size());

        assertEquals("ab", lines.get(0).text());
        assertEquals(0f, lines.get(0).x(), 0.001f);
        assertEquals(0f, lines.get(0).y(), 0.001f);
        assertEquals(12f, lines.get(0).width(), 0.001f);
        assertEquals(9f, lines.get(0).height(), 0.001f);
        assertEquals(1f, lines.get(0).scale(), 0.001f);
        assertTrue(lines.get(0).style().bold());

        assertEquals("cd", lines.get(1).text());
        assertEquals(12f, lines.get(1).x(), 0.001f);
        assertEquals(0f, lines.get(1).y(), 0.001f);
        assertEquals(12f, lines.get(1).width(), 0.001f);
        assertTrue(lines.get(1).style().italic());

        assertEquals("ef", lines.get(2).text());
        assertEquals(24f, lines.get(2).x(), 0.001f);
        assertEquals(0f, lines.get(2).y(), 0.001f);
        assertEquals(12f, lines.get(2).width(), 0.001f);
        assertTrue(lines.get(2).style().underline());
    }

    @Test
    void adjacentRunsWithSameAttributesMergeAcrossSpans() {
        BookTheme theme = theme(120, 100, 9, 4, 10, 8);
        List<RenderedElement.TextLine> lines = textLines(layout(theme, List.of(paragraph(
                InlineSpan.literal("ab", StyleFlags.EMPTY.withBold(true)),
                InlineSpan.literal("cd", StyleFlags.EMPTY.withBold(true))
        ))));
        assertEquals(1, lines.size());
        assertEquals("abcd", lines.get(0).text());
        assertEquals(24f, lines.get(0).width(), 0.001f);
        assertEquals(0f, lines.get(0).x(), 0.001f);
    }

    @Test
    void translationKeysAndLiteralSeparatorFlowInline() {
        BookTheme theme = theme(120, 100, 9, 4, 10, 8);
        List<RenderedElement.TextLine> lines = textLines(layout(theme, List.of(paragraph(
                InlineSpan.key("k.a"),
                InlineSpan.literal(" - "),
                InlineSpan.key("k.b")
        ))));
        assertEquals(1, lines.size());
        assertEquals("Alpha - Beta", lines.get(0).text());
        assertEquals(72f, lines.get(0).width(), 0.001f);
        assertEquals(0f, lines.get(0).x(), 0.001f);
        assertEquals(0f, lines.get(0).y(), 0.001f);
    }

    @Test
    void styleBoundaryDoesNotBreakWordAndSegmentsMeasureSeparately() {
        BookTheme theme = theme(48, 100, 9, 4, 10, 8);
        // 粗体 7 宽、其它 6 宽：验证各 style 段分别测宽，而不是整词套用单一 style。
        TextMeasurer styledMeasurer = (text, style, fontId) -> {
            if (text == null) {
                return 0;
            }
            int perChar = style != null && style.bold() ? 7 : 6;
            return text.length() * perChar;
        };
        List<RenderedPage> pages = layout(theme, List.of(paragraph(
                InlineSpan.literal("abcd "),
                InlineSpan.literal("hel", StyleFlags.EMPTY.withBold(true)),
                InlineSpan.literal("lo", StyleFlags.EMPTY.withItalic(true))
        )), "", styledMeasurer);
        List<RenderedElement.TextLine> lines = textLines(pages);
        assertEquals(3, lines.size());

        assertEquals("abcd", lines.get(0).text());
        assertEquals(0f, lines.get(0).x(), 0.001f);
        assertEquals(0f, lines.get(0).y(), 0.001f);
        assertEquals(24f, lines.get(0).width(), 0.001f);

        // "hello" 整体移到下一行，且 "hel"(21) + "lo"(12) 同 y，x 累加。
        assertEquals("hel", lines.get(1).text());
        assertEquals(0f, lines.get(1).x(), 0.001f);
        assertEquals(9f, lines.get(1).y(), 0.001f);
        assertEquals(21f, lines.get(1).width(), 0.001f);
        assertTrue(lines.get(1).style().bold());

        assertEquals("lo", lines.get(2).text());
        assertEquals(21f, lines.get(2).x(), 0.001f);
        assertEquals(9f, lines.get(2).y(), 0.001f);
        assertEquals(12f, lines.get(2).width(), 0.001f);
        assertTrue(lines.get(2).style().italic());
    }

    @Test
    void longWordMovesThenSplitsByWidthWithoutHyphen() {
        BookTheme theme = theme(48, 100, 9, 4, 10, 8);
        List<RenderedElement.TextLine> lines = textLines(layout(theme, List.of(paragraph(
                InlineSpan.literal("xx 12345678 abcdefghijklm")
        ))));
        assertEquals(4, lines.size());

        assertEquals("xx", lines.get(0).text());
        assertEquals(0f, lines.get(0).y(), 0.001f);
        assertEquals(12f, lines.get(0).width(), 0.001f);

        assertEquals("12345678", lines.get(1).text());
        assertEquals(9f, lines.get(1).y(), 0.001f);
        assertEquals(48f, lines.get(1).width(), 0.001f);

        assertEquals("abcdefgh", lines.get(2).text());
        assertEquals(18f, lines.get(2).y(), 0.001f);
        assertEquals(48f, lines.get(2).width(), 0.001f);

        assertEquals("ijklm", lines.get(3).text());
        assertEquals(27f, lines.get(3).y(), 0.001f);
        assertEquals(30f, lines.get(3).width(), 0.001f);

        for (RenderedElement.TextLine line : lines) {
            assertFalse(line.text().contains("-"), "no automatic hyphenation");
        }
    }

    @Test
    void astralCodePointsAreNeverSplitDuringWordBreak() {
        BookTheme theme = theme(18, 100, 9, 4, 10, 8);
        // A=6, 😀=12, B=6, 😀=12, C=6；列宽 18 应在完整码点边界切分。
        List<RenderedElement.TextLine> lines = textLines(layout(theme, List.of(paragraph(
                InlineSpan.literal("A😀B😀C")
        ))));
        assertEquals(3, lines.size());
        assertEquals("A😀", lines.get(0).text());
        assertEquals(18f, lines.get(0).width(), 0.001f);
        assertEquals("B😀", lines.get(1).text());
        assertEquals(18f, lines.get(1).width(), 0.001f);
        assertEquals("C", lines.get(2).text());
        assertEquals(6f, lines.get(2).width(), 0.001f);
        for (RenderedElement.TextLine line : lines) {
            assertNoUnpairedSurrogates(line.text());
        }
    }

    @Test
    void singleCodePointWiderThanColumnOverflowsWithoutLoop() {
        BookTheme theme = theme(8, 100, 9, 4, 10, 8);
        // 列宽 8，单个 astral 码点宽 12 > 8：每个码点至少占一行。
        List<RenderedElement.TextLine> lines = textLines(layout(theme, List.of(paragraph(
                InlineSpan.literal("😀😀")
        ))));
        assertEquals(2, lines.size());
        assertEquals("😀", lines.get(0).text());
        assertEquals(12f, lines.get(0).width(), 0.001f);
        assertEquals(0f, lines.get(0).y(), 0.001f);
        assertEquals("😀", lines.get(1).text());
        assertEquals(12f, lines.get(1).width(), 0.001f);
        assertEquals(9f, lines.get(1).y(), 0.001f);
    }

    @Test
    void softWrapDropsSeparatorSpacesAndKeepsInternalSpaces() {
        BookTheme theme = theme(48, 100, 9, 4, 10, 8);
        List<RenderedElement.TextLine> lines = textLines(layout(theme, List.of(paragraph(
                InlineSpan.literal("aa   bb   cdefghij")
        ))));
        assertEquals(2, lines.size());
        assertEquals("aa   bb", lines.get(0).text());
        assertEquals(42f, lines.get(0).width(), 0.001f);
        assertEquals("cdefghij", lines.get(1).text());
        assertEquals(48f, lines.get(1).width(), 0.001f);
        assertEquals(9f, lines.get(1).y(), 0.001f);
        assertFalse(lines.get(0).text().startsWith(" "));
        assertFalse(lines.get(0).text().endsWith(" "));
        assertFalse(lines.get(1).text().startsWith(" "));
        assertFalse(lines.get(1).text().endsWith(" "));

        // 硬行首尾 ASCII 空格裁剪。
        List<RenderedElement.TextLine> trimmed = textLines(layout(theme, List.of(paragraph(
                InlineSpan.literal("  ab  ")
        ))));
        assertEquals(1, trimmed.size());
        assertEquals("ab", trimmed.get(0).text());
        assertEquals(12f, trimmed.get(0).width(), 0.001f);
    }

    @Test
    void newlinesPreserveBlankLinesAndNormalizeCrLf() {
        BookTheme theme = theme(120, 200, 9, 3, 10, 8);
        // 跨 span 的 \r\n 也只算一个换行；\r 统一为 \n。
        List<BookElement> elements = List.of(
                paragraph(
                        InlineSpan.literal("A\r"),
                        InlineSpan.literal("\n\r\nB\nC\rD")
                ),
                paragraph(InlineSpan.literal("Z"))
        );
        List<RenderedElement.TextLine> lines = textLines(layout(theme, elements));
        assertEquals(5, lines.size());
        assertEquals("A", lines.get(0).text());
        assertEquals(0f, lines.get(0).y(), 0.001f);
        assertEquals("B", lines.get(1).text());
        assertEquals(18f, lines.get(1).y(), 0.001f);
        assertEquals("C", lines.get(2).text());
        assertEquals(27f, lines.get(2).y(), 0.001f);
        assertEquals("D", lines.get(3).text());
        assertEquals(36f, lines.get(3).y(), 0.001f);
        // 5 条可视行（含 1 空行）→ 45 高 + 段落间距 3。
        assertEquals("Z", lines.get(4).text());
        assertEquals(48f, lines.get(4).y(), 0.001f);
    }

    @Test
    void inlineBrProducesHardLinesIncludingBlankLine() {
        BookTheme theme = theme(120, 200, 9, 3, 10, 8);
        List<RenderedElement.TextLine> lines = textLines(layoutMarkup(theme, "[p]A[br][br]B[/p]"));
        assertEquals(2, lines.size());
        assertEquals("A", lines.get(0).text());
        assertEquals(0f, lines.get(0).y(), 0.001f);
        assertEquals("B", lines.get(1).text());
        assertEquals(18f, lines.get(1).y(), 0.001f);
    }

    @Test
    void emptySpansTranslationsAndSpaceOnlyParagraphs() {
        BookTheme theme = theme(120, 100, 9, 5, 10, 8);

        List<RenderedElement.TextLine> inline = textLines(layout(theme, List.of(paragraph(
                InlineSpan.literal("A"),
                InlineSpan.literal(""),
                InlineSpan.key("e.empty"),
                InlineSpan.literal("B")
        ))));
        assertEquals(1, inline.size());
        assertEquals("AB", inline.get(0).text());
        assertEquals(12f, inline.get(0).width(), 0.001f);

        // 全空段落只应用一次段落间距。
        List<RenderedElement.TextLine> allEmpty = textLines(layout(theme, List.of(
                paragraph(InlineSpan.literal(""), InlineSpan.key("e.empty")),
                paragraph(InlineSpan.literal("X"))
        )));
        assertEquals(1, allEmpty.size());
        assertEquals("X", allEmpty.get(0).text());
        assertEquals(5f, allEmpty.get(0).y(), 0.001f);

        // 空 span 列表同样只应用间距。
        List<RenderedElement.TextLine> emptyList = textLines(layout(theme, List.of(
                new BookElement.Paragraph(List.of()),
                paragraph(InlineSpan.literal("X"))
        )));
        assertEquals(1, emptyList.size());
        assertEquals(5f, emptyList.get(0).y(), 0.001f);

        // 纯空格段落 → 裁剪后为空硬行，占一行高度但不产出 TextLine。
        List<RenderedElement.TextLine> spaceOnly = textLines(layout(theme, List.of(
                paragraph(InlineSpan.literal(" "), InlineSpan.literal("   ")),
                paragraph(InlineSpan.literal("X"))
        )));
        assertEquals(1, spaceOnly.size());
        assertEquals("X", spaceOnly.get(0).text());
        assertEquals(14f, spaceOnly.get(0).y(), 0.001f);
    }

    @Test
    void emptyBulletStillPlacesMarkerAndAdvancesLineHeight() {
        BookTheme theme = theme(120, 100, 9, 4, 10, 8);
        List<RenderedPage> pages = layout(theme, List.of(
                bullet(),
                paragraph(InlineSpan.literal("X"))
        ));
        List<RenderedElement.TextLine> lines = textLines(pages);
        assertEquals(2, lines.size());
        assertEquals("•", lines.get(0).text());
        assertEquals(0f, lines.get(0).x(), 0.001f);
        assertEquals(0f, lines.get(0).y(), 0.001f);
        assertEquals(6f, lines.get(0).width(), 0.001f);
        assertEquals(9f, lines.get(0).height(), 0.001f);
        assertEquals("X", lines.get(1).text());
        // 空 bullet 的合成空行占 9 + gap 4。
        assertEquals(13f, lines.get(1).y(), 0.001f);
    }

    @Test
    void bulletHangingIndentAndGap() {
        BookTheme theme = theme(48, 100, 9, 4, 10, 8);
        List<BookElement> elements = List.of(
                bullet(InlineSpan.literal("ab cd ef gh")),
                paragraph(InlineSpan.literal("X"))
        );
        List<RenderedPage> pages = layout(theme, elements);
        List<RenderedElement.TextLine> all = textLines(pages);
        assertEquals(4, all.size());

        RenderedElement.TextLine marker = all.get(0);
        assertEquals("•", marker.text());
        assertEquals(0f, marker.x(), 0.001f);
        assertEquals(0f, marker.y(), 0.001f);
        assertEquals(6f, marker.width(), 0.001f);

        RenderedElement.TextLine first = all.get(1);
        assertEquals("ab cd", first.text());
        assertEquals(10f, first.x(), 0.001f);
        assertEquals(0f, first.y(), 0.001f);
        assertEquals(30f, first.width(), 0.001f);

        RenderedElement.TextLine second = all.get(2);
        assertEquals("ef gh", second.text());
        assertEquals(10f, second.x(), 0.001f);
        assertEquals(9f, second.y(), 0.001f);
        assertEquals(30f, second.width(), 0.001f);

        long markers = all.stream().filter(line -> "•".equals(line.text())).count();
        assertEquals(1, markers);
        assertEquals("X", all.get(3).text());
        // 两行文本 18 + gap 4。
        assertEquals(22f, all.get(3).y(), 0.001f);
    }

    @Test
    void bulletMarkerAndFirstLinePaginateAtomically() {
        BookTheme theme = theme(48, 27, 9, 0, 10, 8);
        List<BookElement> elements = List.of(
                paragraph(InlineSpan.literal("a\nb\nc")),
                bullet(InlineSpan.literal("xxxx yyyy"))
        );
        List<RenderedPage> pages = layout(theme, elements);
        assertEquals(2, pages.size());

        List<RenderedElement.TextLine> page0 = textLines(pages.get(0));
        assertEquals(3, page0.size());
        assertTrue(page0.stream().noneMatch(line -> "•".equals(line.text())), "no orphan marker on page 0");
        assertEquals("a", page0.get(0).text());
        assertEquals("b", page0.get(1).text());
        assertEquals("c", page0.get(2).text());

        List<RenderedElement.TextLine> page1 = textLines(pages.get(1));
        assertEquals(3, page1.size());
        assertEquals("•", page1.get(0).text());
        assertEquals(0f, page1.get(0).x(), 0.001f);
        assertEquals(0f, page1.get(0).y(), 0.001f);
        assertEquals("xxxx", page1.get(1).text());
        assertEquals(10f, page1.get(1).x(), 0.001f);
        assertEquals(0f, page1.get(1).y(), 0.001f);
        assertEquals("yyyy", page1.get(2).text());
        assertEquals(10f, page1.get(2).x(), 0.001f);
        assertEquals(9f, page1.get(2).y(), 0.001f);
    }

    @Test
    void pageBreakDoesNotSplitVisualLineRuns() {
        BookTheme theme = theme(48, 27, 9, 0, 10, 8);
        List<BookElement> elements = List.of(paragraph(
                InlineSpan.literal("1\n2\n3\n"),
                InlineSpan.literal("a", StyleFlags.EMPTY.withBold(true)),
                InlineSpan.literal("b", StyleFlags.EMPTY.withItalic(true))
        ));
        List<RenderedPage> pages = layout(theme, elements);
        assertEquals(2, pages.size());

        List<RenderedElement.TextLine> page0 = textLines(pages.get(0));
        assertEquals(3, page0.size());
        assertEquals("1", page0.get(0).text());
        assertEquals("2", page0.get(1).text());
        assertEquals("3", page0.get(2).text());

        List<RenderedElement.TextLine> page1 = textLines(pages.get(1));
        assertEquals(2, page1.size());
        assertEquals("a", page1.get(0).text());
        assertEquals(0f, page1.get(0).x(), 0.001f);
        assertEquals(0f, page1.get(0).y(), 0.001f);
        assertTrue(page1.get(0).style().bold());
        assertEquals("b", page1.get(1).text());
        assertEquals(6f, page1.get(1).x(), 0.001f);
        assertEquals(0f, page1.get(1).y(), 0.001f);
        assertTrue(page1.get(1).style().italic());
    }

    @Test
    void twoColumnLayoutUsesColumnXAndScaledPrefix() {
        BookTheme theme = theme(48, 9, 9, 0, 10, 8);
        List<BookElement> elements = new ArrayList<>();
        for (int i = 0; i < 45; i++) {
            elements.add(paragraph(
                    InlineSpan.literal("a", StyleFlags.EMPTY.withBold(true)),
                    InlineSpan.literal("b", StyleFlags.EMPTY.withItalic(true))
            ));
        }
        List<RenderedPage> pages = layout(theme, elements);
        // 45 条单行段落先触发缩放到 0.6，再切双栏（列宽 20，gutter 8），每页 2 行 → 23 页。
        assertEquals(23, pages.size());

        List<RenderedElement.TextLine> page0 = textLines(pages.get(0));
        assertEquals(4, page0.size());
        float scale = page0.get(0).scale();
        assertEquals(0.95f, scale, 0.001f);

        assertEquals("a", page0.get(0).text());
        assertEquals(0f, page0.get(0).x(), 0.001f);
        assertEquals(0f, page0.get(0).y(), 0.001f);
        assertEquals("b", page0.get(1).text());
        assertEquals(6f * scale, page0.get(1).x(), 0.001f);
        assertEquals(0f, page0.get(1).y(), 0.001f);

        // 第二栏 x = columnWidth(20) + gutter(8) = 28。
        assertEquals("a", page0.get(2).text());
        assertEquals(28f, page0.get(2).x(), 0.001f);
        assertEquals(0f, page0.get(2).y(), 0.001f);
        assertEquals("b", page0.get(3).text());
        assertEquals(28f + 6f * scale, page0.get(3).x(), 0.001f);
        assertEquals(0f, page0.get(3).y(), 0.001f);
        for (RenderedElement.TextLine line : page0) {
            assertEquals(6f, line.width(), 0.001f);
            assertEquals(9f, line.height(), 0.001f);
            assertEquals(scale, line.scale(), 0.001f);
        }
    }

    @Test
    void cjkScaleAppliesToXWidthAndLineHeight() {
        BookTheme theme = theme(120, 100, 9, 4, 10, 8);
        List<BookElement> elements = List.of(
                paragraph(
                        InlineSpan.literal("汉", StyleFlags.EMPTY.withBold(true)),
                        InlineSpan.literal("a", StyleFlags.EMPTY.withItalic(true)),
                        InlineSpan.literal("\n"),
                        InlineSpan.literal("b")
                ),
                paragraph(InlineSpan.literal("汉"))
        );
        List<RenderedElement.TextLine> lines = textLines(layout(theme, elements));
        assertEquals(4, lines.size());
        float scale = lines.get(0).scale();
        assertEquals(0.92f, scale, 0.001f);

        assertEquals("汉", lines.get(0).text());
        assertEquals(0f, lines.get(0).x(), 0.001f);
        assertEquals(0f, lines.get(0).y(), 0.001f);
        assertEquals("a", lines.get(1).text());
        assertEquals(6f * scale, lines.get(1).x(), 0.001f);
        assertEquals(0f, lines.get(1).y(), 0.001f);
        assertEquals("b", lines.get(2).text());
        assertEquals(9f * scale, lines.get(2).y(), 0.001f);
        // 两行高度 + 段落间距均按 0.92 缩放。
        assertEquals("汉", lines.get(3).text());
        assertEquals(2f * 9f * scale + 4f * scale, lines.get(3).y(), 0.001f);
    }

    @Test
    void linkedRunsCreateClickAreasAndMeasureWithUnderline() {
        BookTheme theme = theme(120, 100, 9, 4, 10, 8);
        TextMeasurer underlineMeasurer = (text, style, fontId) -> {
            if (text == null) {
                return 0;
            }
            int perChar = style != null && style.underline() ? 7 : 6;
            return text.length() * perChar;
        };
        LinkAction cmd = LinkAction.commandId("flexibook:say_hi");
        LinkAction url = LinkAction.url("https://example.com/x");
        List<RenderedPage> pages = layout(theme, List.of(paragraph(
                InlineSpan.literal("click", StyleFlags.EMPTY, cmd),
                InlineSpan.literal(" "),
                InlineSpan.literal("here", StyleFlags.EMPTY, url)
        )), "", underlineMeasurer);

        List<RenderedElement.TextLine> lines = textLines(pages);
        assertEquals(3, lines.size());
        assertEquals("click", lines.get(0).text());
        assertEquals(0f, lines.get(0).x(), 0.001f);
        assertEquals(35f, lines.get(0).width(), 0.001f);
        assertEquals(" ", lines.get(1).text());
        assertEquals(35f, lines.get(1).x(), 0.001f);
        assertEquals(6f, lines.get(1).width(), 0.001f);
        assertEquals("here", lines.get(2).text());
        assertEquals(41f, lines.get(2).x(), 0.001f);
        assertEquals(28f, lines.get(2).width(), 0.001f);

        assertEquals(2, pages.get(0).clickAreas().size());
        RenderedPage.ClickArea first = pages.get(0).clickAreas().get(0);
        assertEquals(0f, first.x(), 0.001f);
        assertEquals(0f, first.y(), 0.001f);
        assertEquals(35f, first.w(), 0.001f);
        assertEquals(9f, first.h(), 0.001f);
        assertEquals(cmd, first.action());
        assertEquals("click", first.label());

        RenderedPage.ClickArea second = pages.get(0).clickAreas().get(1);
        assertEquals(41f, second.x(), 0.001f);
        assertEquals(0f, second.y(), 0.001f);
        assertEquals(28f, second.w(), 0.001f);
        assertEquals(9f, second.h(), 0.001f);
        assertEquals(url, second.action());
        assertEquals("here", second.label());
    }

    @Test
    void searchHighlightDoesNotAlterWrapping() {
        BookTheme theme = theme(48, 100, 9, 4, 10, 8);
        List<BookElement> elements = List.of(paragraph(
                InlineSpan.literal("aaaa"),
                InlineSpan.literal(" bbbb", StyleFlags.EMPTY.withBold(true)),
                InlineSpan.literal(" cc")
        ));
        List<RenderedElement.TextLine> base = textLines(layout(theme, elements, ""));
        List<RenderedElement.TextLine> highlighted = textLines(layout(theme, elements, "bbbb"));

        assertEquals(base.size(), highlighted.size());
        for (int i = 0; i < base.size(); i++) {
            RenderedElement.TextLine a = base.get(i);
            RenderedElement.TextLine b = highlighted.get(i);
            assertEquals(a.text(), b.text());
            assertEquals(a.x(), b.x(), 0.001f);
            assertEquals(a.y(), b.y(), 0.001f);
            assertEquals(a.width(), b.width(), 0.001f);
            assertEquals(a.height(), b.height(), 0.001f);
            assertEquals(a.scale(), b.scale(), 0.001f);
            assertEquals(a.style(), b.style());
            assertEquals(a.link(), b.link());
            assertFalse(a.highlight());
        }
        assertTrue(highlighted.stream().anyMatch(line -> line.highlight() && line.text().contains("bbbb")));
    }

    @Test
    void searchDoesNotMatchAcrossSourceSpans() {
        BookTheme theme = theme(120, 100, 9, 4, 10, 8);
        List<BookElement> elements = List.of(paragraph(
                InlineSpan.literal("aa"),
                InlineSpan.literal("bb")
        ));
        List<RenderedElement.TextLine> lines = textLines(layout(theme, elements, "aabb"));
        assertEquals(1, lines.size());
        assertEquals("aabb", lines.get(0).text());
        assertFalse(lines.get(0).highlight());
    }

    @Test
    void nestedBoxUsesSameInlineFlowLayoutAsTopLevel() {
        BookTheme theme = theme(48, 100, 9, 4, 10, 8);
        List<BookElement> children = List.of(
                paragraph(
                        InlineSpan.literal("aa", StyleFlags.EMPTY.withBold(true)),
                        InlineSpan.literal(" bb cc")
                ),
                bullet(InlineSpan.literal("dd ee ff gg"))
        );
        List<RenderedElement> top = layout(theme, children).stream()
                .flatMap(page -> page.elements().stream())
                .toList();
        List<RenderedElement> nested = layout(theme, List.of(new BookElement.Box(Optional.of("inner"), children)))
                .stream()
                .flatMap(page -> page.elements().stream())
                .toList();
        assertEquals(top, nested);
    }

    private static List<String> texts(List<RenderedElement.TextLine> lines) {
        return lines.stream().map(RenderedElement.TextLine::text).toList();
    }

    private static List<Boolean> highlights(List<RenderedElement.TextLine> lines) {
        return lines.stream().map(RenderedElement.TextLine::highlight).toList();
    }

    private static String joinAtY(List<RenderedElement.TextLine> lines, float y) {
        StringBuilder sb = new StringBuilder();
        for (RenderedElement.TextLine line : lines) {
            if (Math.abs(line.y() - y) < 0.001f) {
                sb.append(line.text());
            }
        }
        return sb.toString();
    }

    private static float widthAtY(List<RenderedElement.TextLine> lines, float y) {
        float total = 0f;
        for (RenderedElement.TextLine line : lines) {
            if (Math.abs(line.y() - y) < 0.001f) {
                total += line.width();
            }
        }
        return total;
    }

    @Test
    void searchHighlightIsPerHardLineSegmentWithinSpan() {
        BookTheme theme = theme(120, 200, 9, 3, 10, 8);
        List<BookElement> elements = List.of(paragraph(InlineSpan.literal("foo\nbar")));

        List<RenderedElement.TextLine> foo = textLines(layout(theme, elements, "foo"));
        assertEquals(2, foo.size());
        assertEquals(List.of("foo", "bar"), texts(foo));
        assertEquals(List.of(true, false), highlights(foo));

        List<RenderedElement.TextLine> bar = textLines(layout(theme, elements, "bar"));
        assertEquals(2, bar.size());
        assertEquals(List.of("foo", "bar"), texts(bar));
        assertEquals(List.of(false, true), highlights(bar));
    }

    @Test
    void searchHighlightHandlesCrLfAndCrPerHardLineSegment() {
        BookTheme theme = theme(120, 200, 9, 3, 10, 8);
        List<BookElement> elements = List.of(paragraph(InlineSpan.literal("foo\r\nbar\rbaz")));

        List<RenderedElement.TextLine> foo = textLines(layout(theme, elements, "foo"));
        assertEquals(List.of("foo", "bar", "baz"), texts(foo));
        assertEquals(List.of(true, false, false), highlights(foo));

        List<RenderedElement.TextLine> bar = textLines(layout(theme, elements, "bar"));
        assertEquals(List.of("foo", "bar", "baz"), texts(bar));
        assertEquals(List.of(false, true, false), highlights(bar));

        List<RenderedElement.TextLine> baz = textLines(layout(theme, elements, "baz"));
        assertEquals(List.of("foo", "bar", "baz"), texts(baz));
        assertEquals(List.of(false, false, true), highlights(baz));

        // 跨 span 边界的 CRLF 只算一次换行，且高亮仍按源 span 内硬行片段匹配。
        List<BookElement> splitCrLf = List.of(paragraph(
                InlineSpan.literal("left\r"),
                InlineSpan.literal("\nright")
        ));
        List<RenderedElement.TextLine> left = textLines(layout(theme, splitCrLf, "left"));
        assertEquals(List.of("left", "right"), texts(left));
        assertEquals(List.of(true, false), highlights(left));

        List<RenderedElement.TextLine> right = textLines(layout(theme, splitCrLf, "right"));
        assertEquals(List.of("left", "right"), texts(right));
        assertEquals(List.of(false, true), highlights(right));
    }

    @Test
    void searchHighlightWithNonAdditiveMeasurerDoesNotChangeGeometry() {
        BookTheme theme = theme(14, 100, 9, 4, 10, 8);
        // ceil(len * num / 4)：非可加，整段测宽与分段测宽之和不同。
        TextMeasurer nonAdditive = (text, style, fontId) -> {
            if (text == null) {
                return 0;
            }
            int num = style != null && style.bold() ? 9 : 6;
            return (text.length() * num + 3) / 4;
        };
        List<BookElement> elements = List.of(paragraph(
                InlineSpan.literal("aa", StyleFlags.EMPTY.withBold(true)),
                InlineSpan.literal("bb", StyleFlags.EMPTY.withBold(true)),
                InlineSpan.literal(" "),
                InlineSpan.literal("cc", StyleFlags.EMPTY.withItalic(true)),
                InlineSpan.literal(" dd")
        ));

        List<RenderedElement.TextLine> base = textLines(layout(theme, elements, "", nonAdditive));
        List<RenderedElement.TextLine> highlighted = textLines(layout(theme, elements, "bb", nonAdditive));

        assertEquals(4, base.size());
        assertEquals("aabb", base.get(0).text());
        assertEquals(0f, base.get(0).x(), 0.001f);
        assertEquals(9f, base.get(0).width(), 0.001f);
        assertEquals(" ", base.get(1).text());
        assertEquals(9f, base.get(1).x(), 0.001f);
        assertEquals(2f, base.get(1).width(), 0.001f);
        assertEquals("cc", base.get(2).text());
        assertEquals(11f, base.get(2).x(), 0.001f);
        assertEquals(3f, base.get(2).width(), 0.001f);
        assertEquals("dd", base.get(3).text());
        assertEquals(0f, base.get(3).x(), 0.001f);
        assertEquals(9f, base.get(3).y(), 0.001f);

        assertEquals(5, highlighted.size());
        assertEquals("aa", highlighted.get(0).text());
        assertEquals(0f, highlighted.get(0).x(), 0.001f);
        assertEquals(5f, highlighted.get(0).width(), 0.001f);
        assertFalse(highlighted.get(0).highlight());
        assertEquals("bb", highlighted.get(1).text());
        assertEquals(5f, highlighted.get(1).x(), 0.001f);
        assertEquals(4f, highlighted.get(1).width(), 0.001f);
        assertTrue(highlighted.get(1).highlight());
        assertEquals(" ", highlighted.get(2).text());
        assertEquals(9f, highlighted.get(2).x(), 0.001f);
        assertEquals(2f, highlighted.get(2).width(), 0.001f);
        assertFalse(highlighted.get(2).highlight());
        assertEquals("cc", highlighted.get(3).text());
        assertEquals(11f, highlighted.get(3).x(), 0.001f);
        assertEquals(3f, highlighted.get(3).width(), 0.001f);
        assertFalse(highlighted.get(3).highlight());
        assertEquals("dd", highlighted.get(4).text());
        assertEquals(0f, highlighted.get(4).x(), 0.001f);
        assertEquals(9f, highlighted.get(4).y(), 0.001f);
        assertFalse(highlighted.get(4).highlight());

        // 后续 style 段 x、可视行折行和整行总宽均不受高亮影响；高亮只落在匹配 run。
        assertEquals(List.of(0f, 9f), highlighted.stream()
                .map(RenderedElement.TextLine::y).distinct().toList());
        assertEquals(joinAtY(base, 0f), joinAtY(highlighted, 0f));
        assertEquals("dd", joinAtY(highlighted, 9f));
        assertEquals(14f, widthAtY(base, 0f), 0.001f);
        assertEquals(14f, widthAtY(highlighted, 0f), 0.001f);
        assertEquals(1, highlighted.stream().filter(RenderedElement.TextLine::highlight).count());
    }

    @Test
    void nonAdditiveWholeRangeMeasurementControlsWrapping() {
        BookTheme theme = theme(20, 100, 9, 4, 10, 8);
        // ceil(len * 6.5)：token 求和 7+7+7=21 > 20，但整段 "A B" 测宽为 20。
        TextMeasurer halfUnit = (text, style, fontId) -> {
            if (text == null) {
                return 0;
            }
            return (text.length() * 13 + 1) / 2;
        };

        List<RenderedElement.TextLine> single = textLines(layout(theme, List.of(paragraph(
                InlineSpan.literal("A B"))), "", halfUnit));
        assertEquals(1, single.size());
        assertEquals("A B", single.get(0).text());
        assertEquals(20f, single.get(0).width(), 0.001f);

        List<RenderedElement.TextLine> wrapped = textLines(layout(theme, List.of(paragraph(
                InlineSpan.literal("A B C"))), "", halfUnit));
        assertEquals(2, wrapped.size());
        assertEquals("A B", wrapped.get(0).text());
        assertEquals(0f, wrapped.get(0).y(), 0.001f);
        assertEquals(20f, wrapped.get(0).width(), 0.001f);
        assertEquals("C", wrapped.get(1).text());
        assertEquals(9f, wrapped.get(1).y(), 0.001f);
        assertEquals(7f, wrapped.get(1).width(), 0.001f);
    }

    @Test
    void surrogatePairSplitAcrossSpanBoundariesStaysWholeAndUsesStartSpanAttrs() {
        BookTheme theme = theme(120, 100, 9, 4, 10, 8);
        List<BookElement> elements = List.of(paragraph(
                InlineSpan.literal("A\uD83D", StyleFlags.EMPTY.withBold(true)),
                InlineSpan.literal("\uDE00B", StyleFlags.EMPTY.withItalic(true))
        ));
        List<RenderedElement.TextLine> lines = textLines(layout(theme, elements, "A"));
        assertEquals(2, lines.size());
        assertEquals("A😀", lines.get(0).text());
        assertEquals(0f, lines.get(0).x(), 0.001f);
        assertEquals(18f, lines.get(0).width(), 0.001f);
        assertTrue(lines.get(0).style().bold());
        assertFalse(lines.get(0).style().italic());
        // 码点属性取自其起始 UTF-16 单元（高代理项）所属 span。
        assertTrue(lines.get(0).highlight());
        assertEquals("B", lines.get(1).text());
        assertEquals(18f, lines.get(1).x(), 0.001f);
        assertEquals(6f, lines.get(1).width(), 0.001f);
        assertFalse(lines.get(1).style().bold());
        assertTrue(lines.get(1).style().italic());
        assertFalse(lines.get(1).highlight());
        assertNoUnpairedSurrogates(lines.get(0).text());
        assertNoUnpairedSurrogates(lines.get(1).text());
    }
}
