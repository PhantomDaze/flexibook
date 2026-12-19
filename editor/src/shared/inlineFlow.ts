import type { InlineSpan, LinkAction, StyleFlags } from './types';
import type { TextMeasurer, TranslationProvider } from './providers';

/**
 * 行内流式排版（Paragraph / Bullet 共用）。
 *
 * 目标契约：
 * - 按顺序解析每个 span 并直接拼接，不插入任何字符；
 * - 规范化 \r\n / \r 为 \n，按 \n 拆成硬行（保留空段）；
 * - 仅 ASCII 空格 ' ' 是可断行的空白；
 * - 按连续 (style, link) 段测宽（忽略 highlight），换行后丢弃断点处的空格；
 * - 超宽单词按 Unicode 码点边界切分，不拆代理对；
 * - 输出按连续 (style, link) 段切分，段内再按 highlight 拆分；
 *   highlight 不参与测宽/换行，段内边界宽度由无高亮前缀测宽推导，
 *   末段取余量以保证片段宽度和严格等于段宽。
 */

export interface InlineFlowFragment {
  text: string;
  style: StyleFlags;
  link?: LinkAction;
  highlight: boolean;
  /** 未缩放宽度（连续 style/link 段宽；段内高亮拆分时片段宽度和等于段宽） */
  width: number;
}

/** 一条可视行；空数组表示空白行（仍占据行高） */
export type InlineFlowLine = InlineFlowFragment[];

interface ResolvedSpanInfo {
  text: string;
  style: StyleFlags;
  link?: LinkAction;
}

interface TextModel {
  text: string;
  spans: ResolvedSpanInfo[];
  /** 每个 UTF-16 单元对应的 span 索引 */
  spanAt: number[];
  highlight: boolean[];
}

interface FlowWord {
  start: number;
  end: number;
}

/** 与现有布局一致的 key 判断 */
export function looksLikeKey(value: string | undefined | null): boolean {
  return !!value && value.indexOf('.') > 0 && value.indexOf(' ') < 0;
}

/** 与现有布局一致的 span 纯文本解析（翻译 key 仅当真包含 '.' 且无空格时解析） */
export function resolveSpanPlain(
  span: InlineSpan,
  translator: TranslationProvider | null,
): string {
  if (!span.translate) return span.text;
  if (!translator) return span.text;
  if (looksLikeKey(span.text)) {
    return translator.get(span.text);
  }
  return span.text;
}

function applyBookFont(style: StyleFlags, bookFont?: string): StyleFlags {
  const effective: StyleFlags = { ...style };
  if (bookFont && !effective.font) {
    effective.font = bookFont;
  }
  return effective;
}

export function stylesEqual(a: StyleFlags, b: StyleFlags): boolean {
  return (
    !!a.bold === !!b.bold &&
    !!a.italic === !!b.italic &&
    !!a.underline === !!b.underline &&
    a.color === b.color &&
    a.font === b.font
  );
}

export function linksEqual(a?: LinkAction, b?: LinkAction): boolean {
  if (a === b) return true;
  if (!a || !b) return false;
  if (a.type !== b.type) return false;
  if (a.type === 'command' && b.type === 'command') return a.id === b.id;
  if (a.type === 'url' && b.type === 'url') return a.url === b.url;
  return true; // 两者均为 none
}

function measureStyleFor(style: StyleFlags, link?: LinkAction): StyleFlags {
  // 与既有 placeWrappedText 一致：带 link 时测量样式加下划线
  return link ? { ...style, underline: true } : style;
}

function matchesSearch(text: string, searchLower: string): boolean {
  if (!searchLower || !text) return false;
  return text.toLowerCase().includes(searchLower);
}

function buildModel(
  spans: InlineSpan[],
  translator: TranslationProvider | null,
  bookFont: string | undefined,
  searchLower: string,
): TextModel {
  const resolved: ResolvedSpanInfo[] = spans.map((span) => ({
    text: resolveSpanPlain(span, translator),
    style: applyBookFont(span.style, bookFont),
    link: span.link,
  }));

  // 先按原样拼接并记录每个 UTF-16 单元所属 span，再统一规范化换行
  const rawSpanAt: number[] = [];
  let raw = '';
  for (let si = 0; si < resolved.length; si++) {
    const t = resolved[si].text;
    raw += t;
    for (let k = 0; k < t.length; k++) rawSpanAt.push(si);
  }

  const outChars: string[] = [];
  const outRawIndex: number[] = [];
  for (let i = 0; i < raw.length; i++) {
    const startIdx = i;
    const code = raw.charCodeAt(i);
    if (code === 0x0d) {
      // \r\n 或单独的 \r 统一为 \n；映射归属 \r 所在的 span
      if (i + 1 < raw.length && raw.charCodeAt(i + 1) === 0x0a) {
        i++;
      }
      outChars.push('\n');
      outRawIndex.push(startIdx);
    } else {
      // 逐 UTF-16 单元复制，避免拆开代理对
      outChars.push(raw.charAt(i));
      outRawIndex.push(startIdx);
    }
  }

  const text = outChars.join('');
  const spanAt = outRawIndex.map((ri) => rawSpanAt[ri]);

  // 保留既有逐 span、逐硬行的搜索高亮语义（不做跨 span 匹配）
  const highlight = new Array<boolean>(text.length).fill(false);
  if (searchLower && text.length > 0) {
    const spanStart = new Array<number>(resolved.length).fill(-1);
    const spanEnd = new Array<number>(resolved.length).fill(-1);
    for (let i = 0; i < spanAt.length; i++) {
      const si = spanAt[i];
      if (spanStart[si] < 0) spanStart[si] = i;
      spanEnd[si] = i + 1;
    }
    for (let si = 0; si < resolved.length; si++) {
      const start = spanStart[si];
      const end = spanEnd[si];
      if (start < 0 || end <= start) continue;
      const spanText = text.slice(start, end);
      const parts = spanText.split('\n');
      let offset = start;
      for (const part of parts) {
        if (matchesSearch(part, searchLower)) {
          for (let k = offset; k < offset + part.length; k++) {
            highlight[k] = true;
          }
        }
        offset += part.length + 1; // 跳过换行符
      }
    }
  }

  return { text, spans: resolved, spanAt, highlight };
}

function styleAt(model: TextModel, index: number): StyleFlags {
  return model.spans[model.spanAt[index]].style;
}

function linkAt(model: TextModel, index: number): LinkAction | undefined {
  return model.spans[model.spanAt[index]].link;
}

/**
 * 测量 [start, end) 的未缩放宽度：按连续 (style, link) 码点段分别调用
 * measurer 后求和。highlight 不参与测量，也不切分测量段。
 * 属性取自每个 Unicode 码点起点的 UTF-16 单元，代理对不会被 span 边界拆开。
 */
function measureRange(
  model: TextModel,
  measurer: TextMeasurer,
  start: number,
  end: number,
): number {
  if (end <= start) return 0;
  let total = 0;
  let segStart = start;
  let segStyle = styleAt(model, start);
  let segLink = linkAt(model, start);

  let i = start + codePointStep(model.text, start);
  while (i < end) {
    const st = styleAt(model, i);
    const lk = linkAt(model, i);
    if (!stylesEqual(st, segStyle) || !linksEqual(lk, segLink)) {
      total += measurer.width(
        model.text.slice(segStart, i),
        measureStyleFor(segStyle, segLink),
      );
      segStart = i;
      segStyle = st;
      segLink = lk;
    }
    i += codePointStep(model.text, i);
  }
  total += measurer.width(
    model.text.slice(segStart, end),
    measureStyleFor(segStyle, segLink),
  );
  return total;
}

/** 当前位置码点占用的 UTF-16 单元数（1 或 2） */
function codePointStep(text: string, index: number): number {
  return text.codePointAt(index)! > 0xffff ? 2 : 1;
}

/** 返回 [start, end) 内每个 Unicode 码点的起始偏移，末尾追加 end */
function codePointBoundaries(text: string, start: number, end: number): number[] {
  const positions: number[] = [];
  let i = start;
  while (i < end) {
    positions.push(i);
    const cp = text.codePointAt(i)!;
    i += cp > 0xffff ? 2 : 1;
  }
  positions.push(end);
  return positions;
}

/**
 * 超宽单词按 Unicode 码点边界切分为最大可容纳前缀。
 * 至少包含一个码点（即使单个码点本身超宽），循环必定前进。
 */
function splitWordIntoPieces(
  model: TextModel,
  measurer: TextMeasurer,
  start: number,
  end: number,
  maxWidth: number,
): Array<[number, number]> {
  const positions = codePointBoundaries(model.text, start, end);
  const last = positions.length - 1;
  const pieces: Array<[number, number]> = [];
  let p = 0;
  while (p < last) {
    let best = p + 1; // 至少一个码点
    for (let q = p + 1; q <= last; q++) {
      const w = measureRange(model, measurer, positions[p], positions[q]);
      if (w <= maxWidth) {
        best = q;
      } else {
        // 宽度随前缀递增；后续更长前缀不会重新适配
        break;
      }
    }
    pieces.push([positions[p], positions[best]]);
    p = best;
  }
  return pieces;
}

/** 仅按 ASCII 空格分词；其他空白（制表符、NBSP、Unicode 空白）均属于单词内容 */
function tokenizeWords(text: string, start: number, end: number): FlowWord[] {
  const words: FlowWord[] = [];
  let i = start;
  while (i < end) {
    const wordStart = i;
    while (i < end && text.charCodeAt(i) !== 0x20) i++;
    const wordEnd = i;
    words.push({ start: wordStart, end: wordEnd });
    while (i < end && text.charCodeAt(i) === 0x20) i++;
  }
  return words;
}

/**
 * 处理单个硬行区间，返回若干可视行的连续文本区间（空区间表示空白行）。
 * 每个硬行至少产生一个可视行。
 */
function layoutHardLine(
  model: TextModel,
  measurer: TextMeasurer,
  start: number,
  end: number,
  maxWidth: number,
): Array<[number, number]> {
  let s = start;
  let e = end;
  while (s < e && model.text.charCodeAt(s) === 0x20) s++;
  while (e > s && model.text.charCodeAt(e - 1) === 0x20) e--;
  if (s >= e) {
    return [[s, s]]; // 空硬行 -> 一个空白可视行
  }

  const words = tokenizeWords(model.text, s, e);
  const lines: Array<[number, number]> = [];
  let curStart = -1;
  let curEnd = -1;

  const flush = () => {
    if (curStart >= 0) {
      lines.push([curStart, curEnd]);
      curStart = -1;
      curEnd = -1;
    }
  };

  for (const word of words) {
    const wordWidth = measureRange(model, measurer, word.start, word.end);

    if (curStart >= 0) {
      // 当前行 + 保留的内部空格 + 新词构成连续区间
      const candidateWidth = measureRange(model, measurer, curStart, word.end);
      if (candidateWidth <= maxWidth) {
        curEnd = word.end;
        continue;
      }
      // 溢出：丢弃断点处的空格，先结算当前行
      flush();
    }

    // 新行以该词开始（不包含前面被丢弃的空格）
    if (wordWidth <= maxWidth) {
      curStart = word.start;
      curEnd = word.end;
    } else {
      const pieces = splitWordIntoPieces(
        model,
        measurer,
        word.start,
        word.end,
        maxWidth,
      );
      for (let pi = 0; pi < pieces.length; pi++) {
        const piece = pieces[pi];
        if (pi < pieces.length - 1) {
          lines.push(piece);
        } else {
          // 最后一段保留为当前行，允许后续词继续追加
          curStart = piece[0];
          curEnd = piece[1];
        }
      }
    }
  }
  flush();

  if (lines.length === 0) lines.push([s, s]);
  return lines;
}

/**
 * 将可视行区间按连续 (style, link) 段切分（忽略 highlight，跨源 span 合并），
 * 每个段内再按 highlight 状态切分片段。
 *
 * - 段宽用整段无高亮文本测量，决定换行/后续段 x；
 * - 段内高亮边界宽度由同一 style/link 段的“无高亮前缀”测量推导；
 * - 最后一段宽度强制取剩余量，片段宽度之和严格等于段宽，
 *   因此搜索高亮不会改变换行、总行宽或后续段的 x。
 */
function buildFragments(
  model: TextModel,
  measurer: TextMeasurer,
  start: number,
  end: number,
): InlineFlowFragment[] {
  if (end <= start) return [];
  const fragments: InlineFlowFragment[] = [];
  let segStart = start;
  let segStyle = styleAt(model, start);
  let segLink = linkAt(model, start);

  const flushSegment = (segEnd: number) => {
    const measureStyle = measureStyleFor(segStyle, segLink);
    const segWidth = measurer.width(
      model.text.slice(segStart, segEnd),
      measureStyle,
    );

    // 段内按码点起点的 highlight 状态分组；代理对不拆开
    const pieces: Array<{ start: number; end: number; highlight: boolean }> = [];
    let pieceStart = segStart;
    let pieceHighlight = model.highlight[segStart];
    let i = segStart + codePointStep(model.text, segStart);
    while (i < segEnd) {
      const hl = model.highlight[i];
      if (hl !== pieceHighlight) {
        pieces.push({ start: pieceStart, end: i, highlight: pieceHighlight });
        pieceStart = i;
        pieceHighlight = hl;
      }
      i += codePointStep(model.text, i);
    }
    pieces.push({ start: pieceStart, end: segEnd, highlight: pieceHighlight });

    let prevBoundaryWidth = 0;
    for (let pi = 0; pi < pieces.length; pi++) {
      const piece = pieces[pi];
      const isLast = pi === pieces.length - 1;
      // 中间边界用无高亮前缀测宽；末段直接取段宽余量，保证宽度和精确闭合
      const boundaryWidth = isLast
        ? segWidth
        : measurer.width(
            model.text.slice(segStart, piece.end),
            measureStyle,
          );
      fragments.push({
        text: model.text.slice(piece.start, piece.end),
        style: segStyle,
        link: segLink,
        highlight: piece.highlight,
        width: boundaryWidth - prevBoundaryWidth,
      });
      prevBoundaryWidth = boundaryWidth;
    }
  };

  let i = start + codePointStep(model.text, start);
  while (i < end) {
    const st = styleAt(model, i);
    const lk = linkAt(model, i);
    if (!stylesEqual(st, segStyle) || !linksEqual(lk, segLink)) {
      flushSegment(i);
      segStart = i;
      segStyle = st;
      segLink = lk;
    }
    i += codePointStep(model.text, i);
  }
  flushSegment(end);
  return fragments;
}

/**
 * 行内 span 流式排版的纯计算入口。
 *
 * @param emptyAsBlankLine 逻辑文本为空时：false（Paragraph）返回 0 行；
 *                         true（Bullet）返回一个合成空白行以承载项目符号。
 */
export function flowInlineLines(
  spans: InlineSpan[],
  translator: TranslationProvider | null,
  bookFont: string | undefined,
  searchLower: string,
  measurer: TextMeasurer,
  maxWidth: number,
  emptyAsBlankLine: boolean,
): InlineFlowLine[] {
  const model = buildModel(spans, translator, bookFont, searchLower);
  if (model.text.length === 0) {
    return emptyAsBlankLine ? [[]] : [];
  }

  // 按 \n 拆分并保留末尾空段（JS split 语义）
  const hardRanges: Array<[number, number]> = [];
  let hardStart = 0;
  for (let i = 0; i < model.text.length; i++) {
    if (model.text.charCodeAt(i) === 0x0a) {
      hardRanges.push([hardStart, i]);
      hardStart = i + 1;
    }
  }
  hardRanges.push([hardStart, model.text.length]);

  const result: InlineFlowLine[] = [];
  for (const [start, end] of hardRanges) {
    const visualRanges = layoutHardLine(model, measurer, start, end, maxWidth);
    for (const [vs, ve] of visualRanges) {
      result.push(buildFragments(model, measurer, vs, ve));
    }
  }
  return result;
}
