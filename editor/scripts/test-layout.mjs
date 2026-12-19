/**
 * Deterministic layout tests with fake measurers (aligns with Java BookLayoutEngineTest).
 * Run: npx tsx scripts/test-layout.mjs
 */
import { clearLayoutCache, layout } from '../src/shared/layout.ts';
import { BookTheme, StyleFlags, InlineSpan, AdaptiveBookContent, LinkAction } from '../src/shared/types.ts';
import { FLEXIBOOK_DEFAULT_FONT } from '../src/shared/UnihexFont.ts';

function assert(cond, msg) {
  if (!cond) throw new Error(msg || 'assertion failed');
}
function assertEq(a, b, msg) {
  if (a !== b) throw new Error(msg || `expected ${JSON.stringify(b)}, got ${JSON.stringify(a)}`);
}
function assertClose(a, b, msg, eps = 1e-9) {
  if (Math.abs(a - b) > eps) {
    throw new Error(msg || `expected ${JSON.stringify(b)}, got ${JSON.stringify(a)}`);
  }
}
function assertTexts(lines, expected, msg) {
  const actual = lines.map((l) => l.text);
  const a = JSON.stringify(actual);
  const e = JSON.stringify(expected);
  if (a !== e) throw new Error(`${msg || 'line texts mismatch'}: expected ${e}, got ${a}`);
}

const THEME = { ...BookTheme.DEFAULT };
const fakeMeas = {
  width(text) {
    return text == null ? 0 : text.length * 6;
  },
};
// 样式感知的确定性测量器：用于捕获按错误样式测量宽度的问题
function makeStyleMeasurer(opts = {}) {
  const base = opts.base ?? 6;
  const boldAdd = opts.boldAdd ?? 4;
  const italicAdd = opts.italicAdd ?? 1;
  const underlineAdd = opts.underlineAdd ?? 1;
  return {
    width(text, style) {
      if (!text) return 0;
      let per = base;
      if (style?.bold) per += boldAdd;
      if (style?.italic) per += italicAdd;
      if (style?.underline) per += underlineAdd;
      return [...text].length * per;
    },
  };
}
// 非加性测量器：整串按 Math.ceil 取整，分段/分片测宽之和会大于整段测宽。
// 用于验证高亮拆分与候选区间换行均基于连续 (style, link) 段整体测宽。
function makeNonAdditiveMeasurer() {
  return {
    width(text, style) {
      if (!text) return 0;
      let per = 6.5;
      if (style?.bold) per += 1;
      if (style?.italic) per += 0.25;
      if (style?.underline) per += 0.5;
      return Math.ceil([...text].length * per);
    },
  };
}

// 样式感知且按码点计数的测量器（不切分代理对）
function makeCodePointStyleMeasurer() {
  return {
    width(text, style) {
      if (!text) return 0;
      let per = 6;
      if (style?.bold) per += 1;
      if (style?.italic) per += 2;
      return [...text].length * per;
    },
  };
}

function assertNoUnpairedSurrogates(text, msg) {
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    if (c >= 0xd800 && c <= 0xdbff) {
      const next = text.charCodeAt(i + 1);
      assert(
        i + 1 < text.length && next >= 0xdc00 && next <= 0xdfff,
        `${msg || 'unpaired high surrogate'}: ${JSON.stringify(text)}`,
      );
      i++;
    } else {
      assert(!(c >= 0xdc00 && c <= 0xdfff), `${msg || 'unpaired low surrogate'}: ${JSON.stringify(text)}`);
    }
  }
}

const styleMeas = makeStyleMeasurer();
const tx = { get: (k) => k };
function mapTranslator(map) {
  return {
    get: (k) => (Object.prototype.hasOwnProperty.call(map, k) ? map[k] : k),
    getLoadedLang: () => 'test',
  };
}
function layoutElements(elements, opts = {}) {
  clearLayoutCache();
  const theme = { ...THEME, ...(opts.theme || {}) };
  const content =
    opts.content ??
    AdaptiveBookContent.ofElements({ key: 'title', args: [] }, elements, opts.defaultFont);
  return layout({
    content,
    measurer: opts.measurer ?? styleMeas,
    translator: opts.translator ?? tx,
    theme,
    languageCode: 'en_us',
    guiScaleRef: 2,
    searchQuery: opts.searchQuery ?? '',
    fontAtlasRev: opts.fontAtlasRev,
  });
}
function textLinesOf(pages) {
  return pages.flatMap((p) => p.elements.filter((e) => e.kind === 'text'));
}

clearLayoutCache();

// deterministic pagination with fixed widths
{
  const content = AdaptiveBookContent.ofElements(
    { key: 'title', args: [] },
    [
      {
        type: 'paragraph',
        spans: [
          InlineSpan.literal('AAAAAAAAAA'),
          InlineSpan.literal(' BBBBBBBBBB'),
        ],
      },
      { type: 'divider' },
      {
        type: 'paragraph',
        spans: [InlineSpan.literal('CCCCCCCCCC')],
      },
    ],
  );
  const narrow = { ...THEME, pageContentWidth: 48, revision: (THEME.revision || 1) + 1 };
  const pages = layout({
    content,
    measurer: fakeMeas,
    translator: tx,
    theme: narrow,
    languageCode: 'en_us',
    guiScaleRef: 2,
    searchQuery: '',
  });
  assert(pages.length >= 1, 'at least one page');
  const textLines = pages[0].elements.filter((e) => e.kind === 'text').length;
  assert(textLines >= 2, `expect multiple lines due to narrow width, got ${textLines}`);
  const hasDivider = pages.some((p) => p.elements.some((e) => e.kind === 'divider'));
  assert(hasDivider, 'divider should be rendered');
}

// empty content
{
  clearLayoutCache();
  const pages = layout({
    content: AdaptiveBookContent.EMPTY,
    measurer: { width: () => 0 },
    translator: tx,
    theme: THEME,
    languageCode: 'en_us',
    guiScaleRef: 2,
  });
  assertEq(pages.length, 1);
  // empty may have empty.body fallback or zero elements depending on engine path
  assert(Array.isArray(pages[0].elements), 'elements array');
}

// default font resolves to flexibook:default
{
  clearLayoutCache();
  const content = AdaptiveBookContent.ofElements(
    { key: 'title', args: [] },
    [{ type: 'paragraph', spans: [InlineSpan.literal('Hello')] }],
  );
  assert(!content.defaultFont, 'no defaultFont');
  const pages = layout({
    content,
    measurer: fakeMeas,
    translator: tx,
    theme: THEME,
    languageCode: 'en_us',
    guiScaleRef: 2,
  });
  assert(pages.length >= 1);
  const lines = pages[0].elements.filter((e) => e.kind === 'text');
  assert(lines.length >= 1, 'should have text lines');
  for (const tl of lines) {
    assertEq(
      tl.style?.font,
      FLEXIBOOK_DEFAULT_FONT,
      'body text without explicit defaultFont must use flexibook:default',
    );
  }
}

// explicit book default font applied
{
  clearLayoutCache();
  const custom = 'mymod:fancy';
  const content = AdaptiveBookContent.ofElements(
    { key: 'title', args: [] },
    [{ type: 'paragraph', spans: [InlineSpan.literal('Hello')] }],
    custom,
  );
  const pages = layout({
    content,
    measurer: fakeMeas,
    translator: tx,
    theme: THEME,
    languageCode: 'en_us',
    guiScaleRef: 2,
  });
  const lines = pages[0].elements.filter((e) => e.kind === 'text');
  assert(lines.length >= 1);
  for (const tl of lines) {
    assertEq(tl.style?.font, custom, 'explicit book font must apply');
  }
}

// heading + bullet get resolved font
{
  clearLayoutCache();
  const content = AdaptiveBookContent.ofElements(
    { key: 'title', args: [] },
    [
      { type: 'heading', level: 1, text: { key: 'H', args: [] } },
      { type: 'bullet', spans: [InlineSpan.literal('item')] },
    ],
  );
  const pages = layout({
    content,
    measurer: fakeMeas,
    translator: tx,
    theme: THEME,
    languageCode: 'en_us',
    guiScaleRef: 2,
  });
  const lines = pages.flatMap((p) => p.elements).filter((e) => e.kind === 'text');
  assert(lines.length >= 2, 'heading + bullet marker/text');
  for (const tl of lines) {
    assertEq(tl.style?.font, FLEXIBOOK_DEFAULT_FONT);
  }
}

// multi-span preserves styles on rendered lines
{
  clearLayoutCache();
  const content = AdaptiveBookContent.ofElements(
    { key: 'title', args: [] },
    [
      {
        type: 'paragraph',
        spans: [
          InlineSpan.literal('plain '),
          InlineSpan.literal('bold', StyleFlags.withBold(StyleFlags.EMPTY, true)),
        ],
      },
    ],
  );
  const pages = layout({
    content,
    measurer: fakeMeas,
    translator: tx,
    theme: { ...THEME, pageContentWidth: 200 },
    languageCode: 'en_us',
    guiScaleRef: 2,
  });
  const lines = pages.flatMap((p) => p.elements).filter((e) => e.kind === 'text');
  assert(
    lines.some((l) => l.style?.bold && l.text.includes('bold')),
    'bold span should appear',
  );
  assert(
    lines.some((l) => !l.style?.bold && l.text.includes('plain')),
    'plain span should appear',
  );
  assertEq(lines.length, 2, 'two styled spans should share one visual line as two fragments');
  assertEq(lines[0].y, lines[1].y, 'multi-span fragments share same y');
  assertEq(lines[1].x, lines[0].width, 'later fragment x is cumulative unscaled width');
}

// multi-span inline same line, merged identical fragments, cumulative x, link underline
{
  const boldColor = { ...StyleFlags.EMPTY, bold: true, color: 0x123456 };
  const italic = StyleFlags.withItalic(StyleFlags.EMPTY, true);
  const link = LinkAction.url('https://example.com/a');
  const pages = layoutElements(
    [
      {
        type: 'paragraph',
        spans: [
          InlineSpan.literal('AA', boldColor, link),
          InlineSpan.literal('BB', boldColor, link),
          InlineSpan.literal('CC', italic),
        ],
      },
    ],
    { theme: { pageContentWidth: 200 } },
  );
  assertEq(pages.length, 1);
  const lines = textLinesOf(pages);
  assertTexts(lines, ['AABB', 'CC'], 'identical adjacent attrs merge across spans');
  assertEq(lines[0].y, 0);
  assertEq(lines[1].y, 0, 'fragments stay on same visual line');
  assertEq(lines[0].x, 0);
  assertClose(lines[0].scale, 1);
  assertEq(lines[0].height, THEME.lineHeight);
  assertEq(lines[0].style.bold, true);
  assertEq(lines[0].style.color, 0x123456);
  assertEq(lines[0].style.font, FLEXIBOOK_DEFAULT_FONT);
  assert(lines[0].link === link, 'original link action reference preserved');
  // bold 6+4=10，再加 link 下划线 1 => 11 * 4 字符 = 44
  assertEq(lines[0].width, 44, 'link underline must be included in measurement width');
  assertEq(lines[1].x, 44, 'fragment x is cumulative unscaled width * scale');
  assertEq(lines[1].width, 14, 'italic 2 字符 * (6+1)');
  assertEq(lines[1].link, undefined);
  assertEq(lines[0].highlight, false);
  assertEq(lines[1].highlight, false);
}

// translation keys + literal " - " flow inline
{
  const tr = mapTranslator({
    'item.apple': 'Apple',
    'item.desc': 'A red fruit',
  });
  const bold = StyleFlags.withBold(StyleFlags.EMPTY, true);
  const italic = StyleFlags.withItalic(StyleFlags.EMPTY, true);
  const pages = layoutElements(
    [
      {
        type: 'paragraph',
        spans: [
          InlineSpan.key('item.apple', bold),
          InlineSpan.literal(' - '),
          InlineSpan.key('item.desc', italic),
        ],
      },
    ],
    { theme: { pageContentWidth: 200 }, translator: tr },
  );
  const lines = textLinesOf(pages);
  assertTexts(lines, ['Apple', ' - ', 'A red fruit']);
  assertEq(lines.length, 3, 'each style is a fragment on one visual line');
  for (const l of lines) assertEq(l.y, 0, 'translated spans + " - " must flow inline');
  assertEq(lines.map((l) => l.text).join(''), 'Apple - A red fruit');
  assertEq(lines[0].x, 0);
  assertEq(lines[0].width, 50); // Apple bold: 5*(6+4)
  assertEq(lines[1].x, 50);
  assertEq(lines[1].width, 18); // " - " normal: 3*6
  assertEq(lines[2].x, 68);
  assertEq(lines[2].width, 77); // "A red fruit" italic: 11*(6+1)
  assertEq(lines[1].style.font, FLEXIBOOK_DEFAULT_FONT);
}

// style boundary does not break word; style-aware split measures each style run
{
  const bold = StyleFlags.withBold(StyleFlags.EMPTY, true);
  const twoSpans = [
    InlineSpan.literal('AB', bold),
    InlineSpan.literal('CD'),
  ];

  // available 32 = 完整词宽 20 + 12，不得在样式边界换行
  let pages = layoutElements(
    [{ type: 'paragraph', spans: twoSpans }],
    { theme: { pageContentWidth: 32 } },
  );
  let lines = textLinesOf(pages);
  assertTexts(lines, ['AB', 'CD'], 'style boundary must not break a word');
  assertEq(lines[0].y, lines[1].y);
  assertEq(lines[0].x, 0);
  assertEq(lines[0].width, 20);
  assertEq(lines[1].x, 20);
  assertEq(lines[1].width, 12);

  // available 28：正确样式宽度下应切成 "ABC"(20+6=26) 与 "D"(6)
  pages = layoutElements(
    [{ type: 'paragraph', spans: twoSpans }],
    { theme: { pageContentWidth: 28 } },
  );
  lines = textLinesOf(pages);
  assertTexts(lines, ['AB', 'C', 'D'], 'max fitting prefix must use per-style widths');
  assertEq(lines[0].y, 0);
  assertEq(lines[0].x, 0);
  assertEq(lines[0].width, 20);
  assertEq(lines[1].y, 0);
  assertEq(lines[1].x, 20);
  assertEq(lines[1].width, 6);
  assertEq(lines[2].y, THEME.lineHeight);
  assertEq(lines[2].x, 0);
  assertEq(lines[2].width, 6);
}

// internal space runs preserved; soft-wrap separator spaces dropped
{
  let pages = layoutElements(
    [{ type: 'paragraph', spans: [InlineSpan.literal('AAAA  BBB')] }],
    { theme: { pageContentWidth: 60 } },
  );
  let lines = textLinesOf(pages);
  assertTexts(lines, ['AAAA  BBB'], 'internal space run preserved when it fits');
  assertEq(lines[0].width, 54);

  pages = layoutElements(
    [
      {
        type: 'paragraph',
        spans: [
          InlineSpan.literal('AAAA'),
          InlineSpan.literal('   '),
          InlineSpan.literal('BBB'),
        ],
      },
    ],
    { theme: { pageContentWidth: 40 } },
  );
  lines = textLinesOf(pages);
  assertTexts(lines, ['AAAA', 'BBB'], 'soft-wrap spaces must be dropped');
  assertEq(lines[0].y, 0);
  assertEq(lines[1].y, THEME.lineHeight);
  for (const l of lines) {
    assert(!l.text.startsWith(' '), 'line must not start with wrap-produced ASCII space');
    assert(!l.text.endsWith(' '), 'line must not end with wrap-produced ASCII space');
  }
}

// only ASCII space is breakable (tabs / NBSP / hyphen stay inside words)
{
  const raw = 'AB\tCD\u00A0EF-GH IJ';
  const pages = layoutElements(
    [{ type: 'paragraph', spans: [InlineSpan.literal(raw)] }],
    { theme: { pageContentWidth: 18 } },
  );
  const lines = textLinesOf(pages);
  assertTexts(
    lines,
    ['AB\t', 'CD ', 'EF-', 'GH', 'IJ'],
    'only ASCII spaces may be break opportunities',
  );
}

// long word split, astral surrogate pair, overflow single code point, last piece reuse
{
  // 宽度 12 => 最多 2 个码点；代理对必须完整保留
  let pages = layoutElements(
    [{ type: 'paragraph', spans: [InlineSpan.literal('A😀B')] }],
    { theme: { pageContentWidth: 12 } },
  );
  let lines = textLinesOf(pages);
  assertTexts(lines, ['A😀', 'B'], 'astral surrogate pair must never be split');
  assertEq(lines[0].width, 12);
  assertEq(lines[0].y, 0);
  assertEq(lines[1].width, 6);
  assertEq(lines[1].y, THEME.lineHeight);
  for (const l of lines) {
    assert(
      !/[\uD800-\uDFFF]/.test(l.text.replace(/[\uD800-\uDBFF][\uDC00-\uDFFF]/g, '')),
      'no lone surrogate in output',
    );
  }

  // 最后一个切分片段保留为当前行，可与后续词同行
  pages = layoutElements(
    [{ type: 'paragraph', spans: [InlineSpan.literal('ABCD E')] }],
    { theme: { pageContentWidth: 18 } },
  );
  lines = textLinesOf(pages);
  assertTexts(lines, ['ABC', 'D E'], 'last split piece remains current line for later words');
  assertEq(lines[0].y, 0);
  assertEq(lines[1].y, THEME.lineHeight);
  assertEq(lines[1].width, 18);

  // 单个码点也超宽：仍每行取一个码点，且不拆代理对 / 不死循环
  const wideMeas = makeStyleMeasurer({ base: 10 });
  pages = layoutElements(
    [{ type: 'paragraph', spans: [InlineSpan.literal('W😀A')] }],
    { theme: { pageContentWidth: 4 }, measurer: wideMeas },
  );
  lines = textLinesOf(pages);
  assertTexts(lines, ['W', '😀', 'A'], 'single overwide code point still yields one per line');
  assertEq(lines[0].width, 10);
  assertEq(lines[1].width, 10);
  assertEq(lines[2].width, 10);
  assertEq(lines[1].y, THEME.lineHeight);
  assertEq(lines[2].y, THEME.lineHeight * 2);
}

// hard newlines including blanks; CRLF / CR normalization across span boundaries
{
  const pages = layoutElements(
    [
      { type: 'paragraph', spans: [InlineSpan.literal('A\n\nB\n')] },
      { type: 'paragraph', spans: [InlineSpan.literal('C')] },
    ],
    { theme: { paragraphGap: 4 } },
  );
  const lines = textLinesOf(pages);
  assertTexts(lines, ['A', 'B', 'C'], 'blank hard lines emit no TextLines');
  assertEq(lines[0].y, 0);
  assertEq(lines[1].y, THEME.lineHeight * 2, 'blank line occupies full line height');
  assertEq(lines[2].y, THEME.lineHeight * 4 + 4, 'trailing newline blank + gap advance y');

  const normPages = layoutElements(
    [
      {
        type: 'paragraph',
        spans: [
          InlineSpan.literal('A\r'),
          InlineSpan.literal('\nB\rC'),
        ],
      },
    ],
    { theme: { paragraphGap: 0 } },
  );
  const normLines = textLinesOf(normPages);
  assertTexts(normLines, ['A', 'B', 'C'], 'CRLF/CR normalize to LF across span boundary');
  assertEq(normLines[0].y, 0);
  assertEq(normLines[1].y, THEME.lineHeight);
  assertEq(normLines[2].y, THEME.lineHeight * 2);
}

// blank lines participate in pagination
{
  const pages = layoutElements(
    [{ type: 'paragraph', spans: [InlineSpan.literal('A\n\nB')] }],
    { theme: { pageContentWidth: 200, pageContentHeight: 14, paragraphGap: 0 } },
  );
  assertEq(pages.length, 3, 'blank line causes its own page break when it does not fit');
  assertEq(pages[0].elements.filter((e) => e.kind === 'text').length, 1);
  assertEq(pages[0].elements[0].text, 'A');
  assertEq(pages[1].elements.length, 0, 'blank line page has no rendered elements');
  const p3 = pages[2].elements.filter((e) => e.kind === 'text');
  assertEq(p3.length, 1);
  assertEq(p3[0].text, 'B');
  assertEq(p3[0].y, 0);
}

// empty spans / translations / all-empty paragraph / space-only paragraph
{
  const tr = mapTranslator({ 'empty.key': '' });
  const pages = layoutElements(
    [
      {
        type: 'paragraph',
        spans: [InlineSpan.literal(''), InlineSpan.key('empty.key'), InlineSpan.literal('')],
      },
      { type: 'paragraph', spans: [] },
      { type: 'paragraph', spans: [InlineSpan.literal('   ')] },
      { type: 'paragraph', spans: [InlineSpan.literal('Z')] },
    ],
    { theme: { paragraphGap: 5 }, translator: tr },
  );
  const lines = textLinesOf(pages);
  assertTexts(lines, ['Z'], 'empty paragraphs emit zero lines; space-only emits a blank line');
  // 空段 +5，空段 +5，空格段空行 9 +5 => 24
  assertEq(lines[0].y, 24, 'empty paragraph adds only gap; space-only advances one line height');
}

// bullet hanging indent, marker/first line pagination, continuation line, empty bullet
{
  let pages = layoutElements(
    [{ type: 'bullet', spans: [InlineSpan.literal('AAAAAAA')] }],
    { theme: { pageContentWidth: 30, bulletIndent: 8, paragraphGap: 0 } },
  );
  let els = pages[0].elements.filter((e) => e.kind === 'text');
  assertEq(els.length, 4, 'marker + 3 body lines');
  assertEq(els[0].text, '•');
  assertEq(els[0].x, 0);
  assertEq(els[0].y, 0);
  assertClose(els[0].scale, 1);
  assertEq(els[0].width, 6);
  assertEq(els[0].style.font, FLEXIBOOK_DEFAULT_FONT);
  assertEq(els[0].link, undefined);
  assertEq(els[0].highlight, false);
  assert(els[0].height === THEME.lineHeight, 'marker height uses lineHeight');
  const body = els.slice(1);
  assertTexts(body, ['AAA', 'AAA', 'A']);
  assertEq(body[0].x, 8);
  assertEq(body[0].y, 0);
  assertEq(body[1].x, 8);
  assertEq(body[1].y, THEME.lineHeight);
  assertEq(body[2].x, 8);
  assertEq(body[2].y, THEME.lineHeight * 2);
  for (const e of body) assertEq(e.scale, 1);

  // 单行高于页面且 colY == 0：仅放一次，标记与首行同页同 y，不发生循环
  pages = layoutElements(
    [{ type: 'bullet', spans: [InlineSpan.literal('AB')] }],
    { theme: { pageContentWidth: 200, pageContentHeight: 5, paragraphGap: 0 } },
  );
  assertEq(pages.length, 1, 'tall line at colY 0 placed once, no page-break loop');
  els = pages[0].elements.filter((e) => e.kind === 'text');
  assertEq(els.length, 2, 'marker and first line stay together');
  assertEq(els[0].text, '•');
  assertEq(els[1].text, 'AB');
  assertEq(els[0].y, 0);
  assertEq(els[1].y, 0);

  // 已有内容且放不下时，标记与首行整体移到下一页
  pages = layoutElements(
    [
      { type: 'paragraph', spans: [InlineSpan.literal('X')] },
      { type: 'bullet', spans: [InlineSpan.literal('AB')] },
    ],
    { theme: { pageContentWidth: 200, pageContentHeight: 14, paragraphGap: 0 } },
  );
  assertEq(pages.length, 2, 'bullet marker and first line paginate as a unit');
  const p1 = pages[0].elements.filter((e) => e.kind === 'text');
  const p2 = pages[1].elements.filter((e) => e.kind === 'text');
  assertEq(p1.length, 1);
  assertEq(p1[0].text, 'X');
  assertEq(p1[0].y, 0);
  assertEq(p2.length, 2);
  assertEq(p2[0].text, '•');
  assertEq(p2[1].text, 'AB');
  assertEq(p2[0].y, 0);
  assertEq(p2[1].y, 0);

  // bullet 续行分页：续行整体移到下一页且保持 hanging indent，不产生孤立标记
  pages = layoutElements(
    [{ type: 'bullet', spans: [InlineSpan.literal('A\nB')] }],
    { theme: { pageContentWidth: 200, pageContentHeight: 14, paragraphGap: 0 } },
  );
  assertEq(pages.length, 2);
  const bp1 = pages[0].elements.filter((e) => e.kind === 'text');
  const bp2 = pages[1].elements.filter((e) => e.kind === 'text');
  assertEq(bp1.length, 2);
  assertEq(bp1[0].text, '•');
  assertEq(bp1[1].text, 'A');
  assertEq(bp1[0].y, 0);
  assertEq(bp1[1].y, 0);
  assertEq(bp2.length, 1);
  assertEq(bp2[0].text, 'B');
  assertEq(bp2[0].x, 8);
  assertEq(bp2[0].y, 0);

  // 空内容 bullet：合成空白行承载 marker 并推进行高 + gap
  const trEmpty = mapTranslator({ 'empty.bullet': '' });
  pages = layoutElements(
    [
      { type: 'bullet', spans: [InlineSpan.key('empty.bullet')] },
      { type: 'paragraph', spans: [InlineSpan.literal('Z')] },
    ],
    { theme: { pageContentWidth: 200, paragraphGap: 4 }, translator: trEmpty },
  );
  const emptyBulletLines = textLinesOf(pages);
  assertTexts(emptyBulletLines, ['•', 'Z'], 'empty bullet emits only marker then next block');
  assertEq(emptyBulletLines[0].x, 0);
  assertEq(emptyBulletLines[0].y, 0);
  assertEq(emptyBulletLines[1].y, THEME.lineHeight + 4, 'empty bullet blank line advances height');
}

// page breaks do not split a visual line (multi-fragment line stays together)
{
  const bold = StyleFlags.withBold(StyleFlags.EMPTY, true);
  const pages = layoutElements(
    [
      {
        type: 'paragraph',
        spans: [
          InlineSpan.literal('AAAA', bold),
          InlineSpan.literal('BBBB\nCCCC'),
          InlineSpan.literal('DDDD', bold),
        ],
      },
    ],
    { theme: { pageContentWidth: 200, pageContentHeight: 14, paragraphGap: 0 } },
  );
  assertEq(pages.length, 2);
  const p1 = pages[0].elements.filter((e) => e.kind === 'text');
  const p2 = pages[1].elements.filter((e) => e.kind === 'text');
  assertTexts(p1, ['AAAA', 'BBBB'], 'first visual line fragments stay on page 1');
  assertEq(p1.length, 2);
  assertEq(p1[0].y, 0);
  assertEq(p1[1].y, 0);
  assertEq(p1[1].x, p1[0].width);
  assertTexts(p2, ['CCCC', 'DDDD'], 'second visual line moves as a whole to page 2');
  assertEq(p2.length, 2);
  assertEq(p2[0].y, 0);
  assertEq(p2[1].y, 0);
  assertEq(p2[1].x, p2[0].width);
}

// multi-column x coordinate after advanceColumn (auto layout switches to 2 columns)
{
  const manyLines = Array.from({ length: 42 }, (_, i) =>
    String.fromCharCode(65 + (i % 26)),
  ).join('\n');
  const pages = layoutElements(
    [{ type: 'paragraph', spans: [InlineSpan.literal(manyLines)] }],
    {
      theme: {
        pageContentWidth: 100,
        pageContentHeight: 5,
        paragraphGap: 0,
        lineHeight: 9,
      },
    },
  );
  assert(pages.length >= 1, 'multi-column pages exist');
  const firstPage = pages[0].elements.filter((e) => e.kind === 'text');
  assertEq(firstPage.length, 2, 'first page should place one line in each column');
  assertEq(firstPage[0].y, 0);
  assertEq(firstPage[1].y, 0);
  assertEq(firstPage[0].x, 0);
  const colW = Math.floor((100 - THEME.gutter) / 2);
  assertEq(firstPage[1].x, colW + THEME.gutter, 'second column x = columnWidth + gutter');
  assertClose(firstPage[0].scale, 0.95);
  assertClose(firstPage[1].scale, 0.95);
  assertEq(firstPage[0].height, 9);
}

// search highlight: per-span semantics, split does not affect wrapping/width
{
  const bold = StyleFlags.withBold(StyleFlags.EMPTY, true);
  const spans = [
    InlineSpan.literal('foo '),
    InlineSpan.literal('bar', bold),
    InlineSpan.literal(' baz'),
  ];
  const basePage = layoutElements(
    [{ type: 'paragraph', spans }],
    { theme: { pageContentWidth: 44 }, searchQuery: '' },
  );
  const hiPage = layoutElements(
    [{ type: 'paragraph', spans }],
    { theme: { pageContentWidth: 44 }, searchQuery: 'bar' },
  );
  // 搜索不应改变换行/宽度/x 布局
  const baseLines = textLinesOf(basePage);
  const hiLines = textLinesOf(hiPage);
  assertTexts(hiLines, baseLines.map((l) => l.text), 'highlight must not affect wrapping');
  for (let i = 0; i < baseLines.length; i++) {
    assertEq(hiLines[i].x, baseLines[i].x, 'highlight must not affect x');
    assertEq(hiLines[i].width, baseLines[i].width, 'highlight must not affect width');
    assertEq(hiLines[i].y, baseLines[i].y, 'highlight must not affect y');
  }
  // 仅命中 span 的片段 highlight=true，其余 false
  assert(hiLines.some((l) => l.text.includes('bar') && l.highlight === true), 'matched span highlighted');
  assert(hiLines.some((l) => l.text.includes('foo') && l.highlight === false), 'unmatched span not highlighted');
  assert(hiLines.some((l) => l.text.includes('baz') && l.highlight === false), 'unmatched later span not highlighted');

  // 跨 span 的查询不进行跨 span 匹配（保持逐 span 语义）
  const crossBase = layoutElements(
    [{ type: 'paragraph', spans: [InlineSpan.literal('foo'), InlineSpan.literal('bar')] }],
    { theme: { pageContentWidth: 200 }, searchQuery: 'foobar' },
  );
  const crossLines = textLinesOf(crossBase);
  assert(crossLines.every((l) => l.highlight === false), 'no cross-span search matching');
}

// highlight 不得改变测量宽度/后续片段 x/换行（非加性整串测宽）
{
  const nonAdd = makeNonAdditiveMeasurer();
  const italic = StyleFlags.withItalic(StyleFlags.EMPTY, true);
  const spans = [
    InlineSpan.literal('foo'),
    InlineSpan.literal('bar'),
    InlineSpan.literal('Z', italic),
    InlineSpan.literal(' qux'),
  ];
  const theme = { pageContentWidth: 50 };
  const base = textLinesOf(
    layoutElements([{ type: 'paragraph', spans }], {
      theme,
      measurer: nonAdd,
      searchQuery: '',
    }),
  );
  const hi = textLinesOf(
    layoutElements([{ type: 'paragraph', spans }], {
      theme,
      measurer: nonAdd,
      searchQuery: 'bar',
    }),
  );

  // base: "foobar"(plain 39) + "Z"(italic 7) / "qux"(plain 20)
  assertTexts(base, ['foobar', 'Z', 'qux'], 'non-additive base wrapping');
  assertEq(base[0].width, 39);
  assertEq(base[1].width, 7);
  assertEq(base[1].x, 39);
  assertEq(base[2].y, THEME.lineHeight);
  assertEq(base[2].width, 20);

  // 高亮仅拆开合并的 plain 段；后续 italic 段 x/换行保持不变
  assertTexts(hi, ['foo', 'bar', 'Z', 'qux'], 'highlight splits merged segment only');
  assertEq(hi[0].highlight, false);
  assertEq(hi[1].highlight, true);
  assertEq(hi[2].highlight, false);
  assertEq(hi[3].highlight, false);
  assertEq(
    hi.filter((l) => l.highlight).map((l) => l.text).join('|'),
    'bar',
    'only matching source span is highlighted',
  );
  assertEq(hi[0].width, 20, 'unhighlighted prefix width');
  assertEq(hi[1].width, 19, 'last highlighted piece takes remainder to close segment width');
  assertEq(hi[0].width + hi[1].width, base[0].width, 'fragments sum to whole segment width');
  assertEq(hi[0].x, 0);
  assertEq(hi[1].x, 20);
  assertEq(hi[2].x, base[1].x, 'following style segment x unaffected by highlight');
  assertEq(hi[2].x, 39);
  assertEq(hi[2].width, base[1].width);
  assertEq(hi[0].y, base[0].y);
  assertEq(hi[1].y, base[0].y);
  assertEq(hi[2].y, base[1].y);
  assertEq(hi[3].y, base[2].y, 'line breaks unchanged by highlight');
  assertEq(hi[3].width, base[2].width);
}

// 候选区间必须按整段测宽而非 token 求和（非加性 measurer）
{
  const nonAdd = makeNonAdditiveMeasurer();

  // 同一 style 段："aaa bbb" 整段 ceil(7*6.5)=46；逐 token 和为 20+7+20=47。
  // 宽度 46 时必须保持一行，不能被 token-sum 误判为溢出。
  let lines = textLinesOf(
    layoutElements(
      [{ type: 'paragraph', spans: [InlineSpan.literal('aaa bbb')] }],
      { theme: { pageContentWidth: 46 }, measurer: nonAdd },
    ),
  );
  assertTexts(lines, ['aaa bbb'], 'whole candidate range must fit even when token-sum is wider');
  assertEq(lines[0].width, 46, 'candidate width measured on whole range');

  // 超宽单词前缀测宽：'aaa' ceil(3*6.5)=20 <= 20，逐码点求和为 3*7=21 > 20。
  lines = textLinesOf(
    layoutElements(
      [{ type: 'paragraph', spans: [InlineSpan.literal('aaaa')] }],
      { theme: { pageContentWidth: 20 }, measurer: nonAdd },
    ),
  );
  assertTexts(lines, ['aaa', 'a'], 'long-word prefix split uses whole-prefix width');
  assertEq(lines[0].width, 20);
  assertEq(lines[1].width, 7);
  assertEq(lines[1].y, THEME.lineHeight);

  // 混合 span：plain "aaa"(20) + bold "bbb"(ceil(3*7.5)=23) 整词 43；
  // 逐码点求和为 3*7 + 3*8 = 45，宽度 43 时必须作为完整词放在同一行。
  const bold = StyleFlags.withBold(StyleFlags.EMPTY, true);
  lines = textLinesOf(
    layoutElements(
      [
        {
          type: 'paragraph',
          spans: [InlineSpan.literal('aaa'), InlineSpan.literal('bbb', bold)],
        },
      ],
      { theme: { pageContentWidth: 43 }, measurer: nonAdd },
    ),
  );
  assertTexts(lines, ['aaa', 'bbb'], 'mixed style word fits by whole contiguous segments');
  assertEq(lines[0].width, 20);
  assertEq(lines[1].width, 23);
  assertEq(lines[0].y, 0);
  assertEq(lines[1].y, 0, 'mixed style fragments stay on one visual line');
  assertEq(lines[1].x, 20, 'mixed style x matches measured segment width');
}

// 超宽单词前缀跨 style 段时也按整段前缀测宽（非加性 measurer）
{
  const nonAdd = makeNonAdditiveMeasurer();
  const bold = StyleFlags.withBold(StyleFlags.EMPTY, true);
  const lines = textLinesOf(
    layoutElements(
      [
        {
          type: 'paragraph',
          spans: [InlineSpan.literal('aa'), InlineSpan.literal('bb', bold)],
        },
      ],
      { theme: { pageContentWidth: 21 }, measurer: nonAdd },
    ),
  );
  // 前缀 "aab" = plain "aa"(13) + bold "b"(8) = 21 恰好适配；逐码点求和为 22。
  assertTexts(lines, ['aa', 'b', 'b'], 'mixed-style long-word prefix uses whole-prefix width');
  assertEq(lines[0].width, 13);
  assertEq(lines[1].width, 8);
  assertEq(lines[1].x, 13);
  assertEq(lines[0].y, lines[1].y);
  assertEq(lines[2].y, THEME.lineHeight);
  assertEq(lines[2].width, 8);
}

// 多硬行 span 搜索高亮：按 span × 硬行段匹配（对齐 Java 修复）
{
  for (const sep of ['\n', '\r\n', '\r']) {
    const spans = [InlineSpan.literal(`foo${sep}bar`)];
    const opts = { theme: { pageContentWidth: 200 } };

    let lines = textLinesOf(
      layoutElements([{ type: 'paragraph', spans }], { ...opts, searchQuery: 'foo' }),
    );
    assertTexts(lines, ['foo', 'bar'], `hard-line split (${JSON.stringify(sep)})`);
    assertEq(lines[0].highlight, true, 'query foo highlights only foo hard-line segment');
    assertEq(lines[1].highlight, false, 'bar segment not highlighted for query foo');
    assertEq(lines[1].y, THEME.lineHeight);

    lines = textLinesOf(
      layoutElements([{ type: 'paragraph', spans }], { ...opts, searchQuery: 'bar' }),
    );
    assertTexts(lines, ['foo', 'bar'], `hard-line split (${JSON.stringify(sep)})`);
    assertEq(lines[0].highlight, false, 'foo segment not highlighted for query bar');
    assertEq(lines[1].highlight, true, 'query bar highlights only bar hard-line segment');
  }
}

// 跨 span 边界的代理对：保持完整码点，属性取码点起点单元，消费两个 UTF-16 单元
{
  const bold = StyleFlags.withBold(StyleFlags.EMPTY, true);
  const italic = StyleFlags.withItalic(StyleFlags.EMPTY, true);
  const pages = layoutElements(
    [
      {
        type: 'paragraph',
        spans: [
          InlineSpan.literal('\uD83D', bold), // 高代理
          InlineSpan.literal('\uDE00', italic), // 低代理
          InlineSpan.literal('A', italic),
        ],
      },
    ],
    {
      theme: { pageContentWidth: 200 },
      measurer: makeCodePointStyleMeasurer(),
    },
  );
  const lines = textLinesOf(pages);
  assertEq(lines.length, 2, 'surrogate pair and following char produce two style fragments');
  assertTexts(lines, ['😀', 'A'], 'split surrogate pair is recombined into one code point');
  assertNoUnpairedSurrogates(lines.map((l) => l.text).join(''), 'output must not contain isolated surrogates');
  assertEq(lines[0].style.bold, true, 'code point attributes come from its start code unit');
  assertEq(lines[0].style.italic, false);
  assertEq(lines[0].width, 7, 'whole astral code point measured once with start style');
  assertEq(lines[1].x, 7, 'following fragment x consumes both UTF-16 units');
  assertEq(lines[1].width, 8);
  assertEq(lines[0].y, 0);
  assertEq(lines[1].y, 0);
}

// layout cache key identity remains stable for identical options
{
  clearLayoutCache();
  const content = AdaptiveBookContent.ofElements(
    { key: 'title', args: [] },
    [{ type: 'paragraph', spans: [InlineSpan.literal('cache')] }],
  );
  const args = {
    content,
    measurer: styleMeas,
    translator: tx,
    theme: THEME,
    languageCode: 'en_us',
    guiScaleRef: 2,
    searchQuery: '',
  };
  const a = layout(args);
  const b = layout({ ...args });
  assert(a === b, 'identical layout options should hit cache');
}

console.log('test-layout: OK');
