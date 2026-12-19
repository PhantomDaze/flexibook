package io.github.PhantomDaze.flexibook.layout;

import io.github.PhantomDaze.flexibook.content.InlineSpan;
import io.github.PhantomDaze.flexibook.content.LinkAction;
import io.github.PhantomDaze.flexibook.content.StyleFlags;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Paragraph/Bullet 的连续行内 span 流排版（包内实现，不暴露公开 API）。
 *
 * <p>顺序：解析 span 文本 → 拼接并全局规范化 CRLF/CR → 按 {@code \n} 切硬行 →
 * 每硬行仅在 ASCII 空格处软换行 → 合并为按样式/链接/高亮分段的输出 run。
 * 所有宽度均为未缩放字体单位。
 *
 * <p>搜索高亮按源 span、按规范化后的硬行片段分别匹配，且不参与测宽与换行判断。
 */
final class InlineSpanFlow {
    private InlineSpanFlow() {}

    /** 最终输出 run：text 非空，width 为未缩放宽度。 */
    record Run(String text, StyleFlags style, Optional<LinkAction> link, boolean highlight, int width) {}

    /** 一条可视行；runs 为空表示空行（占一行高度但不产出 TextLine）。 */
    static final class Line {
        private final List<Run> runs;

        private Line(List<Run> runs) {
            this.runs = List.copyOf(runs);
        }

        List<Run> runs() {
            return runs;
        }
    }

    /** 单个 Unicode 码点（surrogate pair 保持完整）及其来源属性。 */
    private record Cell(String text, StyleFlags style, Optional<LinkAction> link, boolean highlight) {
        boolean isAsciiSpace() {
            return text.length() == 1 && text.charAt(0) == ' ';
        }
    }

    /** 解析后的源 span：先保留原始文本，后续在合并文本上统一处理换行与高亮。 */
    private record RawSpan(String text, StyleFlags style, Optional<LinkAction> link) {}

    private static Line blankLine() {
        return new Line(List.of());
    }

    /**
     * 将 spans 排版为可视行列表。
     *
     * @param blankWhenLogicalEmpty 逻辑文本为空时是否产出一条合成空行（Bullet 需要保留标记）
     */
    static List<Line> flow(List<InlineSpan> spans,
                           TranslationProvider translator,
                           Optional<Identifier> bookFont,
                           TextMeasurer measurer,
                           int maxUnscaled,
                           String searchLower,
                           boolean blankWhenLogicalEmpty) {
        List<RawSpan> raw = new ArrayList<>();
        if (spans != null) {
            for (InlineSpan span : spans) {
                if (span == null) {
                    continue;
                }
                String resolved = span.resolvePlain(translator);
                if (resolved == null || resolved.isEmpty()) {
                    continue;
                }
                StyleFlags style = BookLayoutEngine.applyBookFont(span.style(), bookFont);
                Optional<LinkAction> link = span.link() == null ? Optional.empty() : span.link();
                raw.add(new RawSpan(resolved, style, link));
            }
        }
        if (raw.isEmpty()) {
            return blankWhenLogicalEmpty ? List.of(blankLine()) : List.of();
        }

        // 先拼接全部源文本并记录每个 UTF-16 单元所属 span，再统一规范化换行。
        int totalRaw = 0;
        for (RawSpan rs : raw) {
            totalRaw += rs.text().length();
        }
        StringBuilder combined = new StringBuilder(totalRaw);
        int[] rawSpanAt = new int[totalRaw];
        int rawPos = 0;
        for (int si = 0; si < raw.size(); si++) {
            String t = raw.get(si).text();
            combined.append(t);
            for (int k = 0; k < t.length(); k++) {
                rawSpanAt[rawPos++] = si;
            }
        }

        // \r\n 或单独的 \r 统一为 \n；换行符归属 \r 所在的 span（与 TS 实现一致）。
        StringBuilder normalized = new StringBuilder(totalRaw);
        int[] normalizedSpanAt = new int[totalRaw];
        int outLen = 0;
        for (int i = 0; i < totalRaw; ) {
            char c = combined.charAt(i);
            if (c == '\r') {
                boolean crlf = i + 1 < totalRaw && combined.charAt(i + 1) == '\n';
                normalized.append('\n');
                normalizedSpanAt[outLen++] = rawSpanAt[i];
                i += crlf ? 2 : 1;
            } else {
                normalized.append(c);
                normalizedSpanAt[outLen++] = rawSpanAt[i];
                i++;
            }
        }
        String text = normalized.toString();
        int[] spanAt = Arrays.copyOf(normalizedSpanAt, outLen);
        boolean[] highlight = new boolean[outLen];

        // 高亮按“源 span 内、规范化后的每个硬行片段”分别匹配（不做跨 span 匹配）。
        if (searchLower != null && !searchLower.isEmpty() && outLen > 0) {
            int[] spanStart = new int[raw.size()];
            Arrays.fill(spanStart, -1);
            int[] spanEnd = new int[raw.size()];
            for (int idx = 0; idx < outLen; idx++) {
                int si = spanAt[idx];
                if (spanStart[si] < 0) {
                    spanStart[si] = idx;
                }
                spanEnd[si] = idx + 1;
            }
            for (int si = 0; si < raw.size(); si++) {
                int start = spanStart[si];
                int end = spanEnd[si];
                if (start < 0 || end <= start) {
                    continue;
                }
                int partStart = start;
                for (int idx = start; idx <= end; idx++) {
                    boolean boundary = idx == end || text.charAt(idx) == '\n';
                    if (!boundary) {
                        continue;
                    }
                    if (partStart < idx
                            && matchesSearch(text.substring(partStart, idx), searchLower)) {
                        for (int k = partStart; k < idx; k++) {
                            highlight[k] = true;
                        }
                    }
                    partStart = idx + 1;
                }
            }
        }

        // 在完整逻辑文本上按 Unicode 码点迭代，避免拆开跨 span 边界的代理对；
        // 码点的样式/链接/高亮取自其起始 UTF-16 单元（高代理项）所属的源 span。
        List<List<Cell>> hardLines = new ArrayList<>();
        List<Cell> currentLine = new ArrayList<>();
        for (int i = 0; i < outLen; ) {
            int cp = text.codePointAt(i);
            int charCount = Character.charCount(cp);
            if (cp == '\n') {
                hardLines.add(currentLine);
                currentLine = new ArrayList<>();
                i += charCount;
                continue;
            }
            int si = spanAt[i];
            RawSpan rs = raw.get(si);
            String glyph = text.substring(i, i + charCount);
            currentLine.add(new Cell(glyph, rs.style(), rs.link(), highlight[i]));
            i += charCount;
        }
        // 末尾一定再产出一条（可能为空的）硬行。
        hardLines.add(currentLine);

        List<Line> out = new ArrayList<>();
        for (List<Cell> hardLine : hardLines) {
            layoutHardLine(hardLine, measurer, maxUnscaled, out);
        }
        return out;
    }

    private static void layoutHardLine(List<Cell> cells, TextMeasurer measurer, int maxUnscaled, List<Line> out) {
        int start = 0;
        int end = cells.size();
        while (start < end && cells.get(start).isAsciiSpace()) {
            start++;
        }
        while (end > start && cells.get(end - 1).isAsciiSpace()) {
            end--;
        }
        if (start == end) {
            out.add(blankLine());
            return;
        }

        int lineStart = -1;
        int lineEnd = -1;
        int i = start;
        while (i < end) {
            int wordStart = i;
            while (i < end && !cells.get(i).isAsciiSpace()) {
                i++;
            }
            int wordEnd = i;
            int wordWidth = measureCells(measurer, cells, wordStart, wordEnd);

            if (lineStart >= 0) {
                // 用整个候选范围 [lineStart, wordEnd) 测宽（跨连续 style/link 段），
                // 与最终输出宽度的测法一致，不按 token 宽度求和。
                int candidateWidth = measureCells(measurer, cells, lineStart, wordEnd);
                if (candidateWidth <= maxUnscaled) {
                    lineEnd = wordEnd;
                } else {
                    // 换行点吞掉分隔空格：上一行不留尾空格，下一行不以空格开头。
                    out.add(toLine(measurer, cells, lineStart, lineEnd));
                    lineStart = -1;
                    lineEnd = -1;
                }
            }
            if (lineStart < 0) {
                if (wordWidth <= maxUnscaled) {
                    lineStart = wordStart;
                    lineEnd = wordEnd;
                } else {
                    int[] lastPiece = splitWord(measurer, cells, wordStart, wordEnd, maxUnscaled, out);
                    lineStart = lastPiece[0];
                    lineEnd = lastPiece[1];
                }
            }

            while (i < end && cells.get(i).isAsciiSpace()) {
                i++;
            }
        }
        if (lineStart >= 0) {
            out.add(toLine(measurer, cells, lineStart, lineEnd));
        }
    }

    /**
     * 拆分超宽单词：按 Unicode 码点取最大可容纳前缀（前缀宽度用整个范围 [wordStart, cut) 测），
     * 每个码点至少占一行（即使单码点超宽），最后一段作为当前行起点返回。
     */
    private static int[] splitWord(TextMeasurer measurer, List<Cell> cells, int from, int to,
                                   int maxWidth, List<Line> out) {
        int start = from;
        int lastStart = from;
        int lastEnd = to;
        while (start < to) {
            int end = start;
            while (end < to) {
                int candidateEnd = end + 1;
                int candidateWidth = measureCells(measurer, cells, start, candidateEnd);
                if (candidateWidth <= maxWidth || end == start) {
                    end = candidateEnd;
                    if (candidateWidth > maxWidth) {
                        // 单个码点就超宽：强制吃下一个码点并停止，保证循环推进。
                        break;
                    }
                } else {
                    break;
                }
            }
            if (end == to) {
                lastStart = start;
                lastEnd = end;
            } else {
                out.add(toLine(measurer, cells, start, end));
            }
            start = end;
        }
        return new int[]{lastStart, lastEnd};
    }

    /**
     * 将可视行区间按连续 (style, link) 段测宽并按 (style, link, highlight) 产出 run。
     *
     * <p>测宽完全忽略 highlight；同一 (style, link) 段内需要按 highlight 拆分时，
     * 片段宽度由未高亮前缀测宽之差得出，最后一段取整段剩余宽度，因此各 run 宽度
     * 之和严格等于整段测宽，高亮不会改变后续 run 的 x 或换行结果。
     */
    private static Line toLine(TextMeasurer measurer, List<Cell> cells, int from, int to) {
        if (from >= to) {
            return blankLine();
        }
        List<Run> runs = new ArrayList<>();
        int segStart = from;
        while (segStart < to) {
            Cell segFirst = cells.get(segStart);
            int segEnd = segStart + 1;
            while (segEnd < to && sameStyleLink(segFirst, cells.get(segEnd))) {
                segEnd++;
            }
            int segWidth = measureCells(measurer, cells, segStart, segEnd);

            int pieceStart = segStart;
            int prefixWidth = 0;
            while (pieceStart < segEnd) {
                boolean hl = cells.get(pieceStart).highlight();
                int pieceEnd = pieceStart + 1;
                while (pieceEnd < segEnd && cells.get(pieceEnd).highlight() == hl) {
                    pieceEnd++;
                }
                int width;
                if (pieceEnd == segEnd) {
                    // 最后一段强制取剩余宽度，保证片段宽度之和等于整段测宽。
                    width = segWidth - prefixWidth;
                } else {
                    int boundaryWidth = measureCells(measurer, cells, segStart, pieceEnd);
                    width = boundaryWidth - prefixWidth;
                    prefixWidth = boundaryWidth;
                }
                StringBuilder sb = new StringBuilder();
                for (int k = pieceStart; k < pieceEnd; k++) {
                    sb.append(cells.get(k).text());
                }
                runs.add(new Run(sb.toString(), segFirst.style(), segFirst.link(), hl, width));
                pieceStart = pieceEnd;
            }
            segStart = segEnd;
        }
        return new Line(runs);
    }

    private static boolean sameStyleLink(Cell a, Cell b) {
        return Objects.equals(a.style(), b.style())
                && Objects.equals(a.link(), b.link());
    }

    /** 区间宽度：按连续 (style, link) 分段整段测宽后求和；highlight 不参与。 */
    private static int measureCells(TextMeasurer measurer, List<Cell> cells, int from, int to) {
        if (from >= to) {
            return 0;
        }
        int total = 0;
        int i = from;
        while (i < to) {
            Cell first = cells.get(i);
            int j = i + 1;
            while (j < to && sameStyleLink(first, cells.get(j))) {
                j++;
            }
            StringBuilder sb = new StringBuilder();
            for (int k = i; k < j; k++) {
                sb.append(cells.get(k).text());
            }
            total += measureSegment(measurer, sb.toString(), first.style(), first.link());
            i = j;
        }
        return total;
    }

    private static int measureSegment(TextMeasurer measurer, String text, StyleFlags style, Optional<LinkAction> link) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        // 与既有 placeWrappedText 的测宽约定一致：链接存在时测宽按下划线样式。
        StyleFlags measureStyle = link != null && link.isPresent() && style != null
                ? style.withUnderline(true)
                : style;
        return measurer.width(text, measureStyle, Optional.empty());
    }

    private static boolean matchesSearch(String text, String searchLower) {
        if (searchLower == null || searchLower.isEmpty() || text == null) {
            return false;
        }
        return text.toLowerCase(Locale.ROOT).contains(searchLower);
    }
}
