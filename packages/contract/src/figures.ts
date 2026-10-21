import type { Better, ColumnKind } from "./pieces.ts";

// How a table and a comparison read the figures in their cells. The model writes cells as text ("4.879 km", "57,9 M km",
// "800 €"), and the piece finds the number in them to align, draw and colour it. The Android app mirrors these rules in
// Figures.kt, and both are tested over the same table of cases in fixtures/figures.json.

const NUMBER = /[-−+]?\d(?:[\d.,]|[   ](?=\d{3}(?!\d)))*/;

/** The number a cell holds, read the way people write it in Spanish or English, or null when it holds none. */
export function readFigure(text: string): number | null {
  const m = text.match(NUMBER);
  if (!m) return null;
  let run = m[0].replace(/[   ]/g, "").replace("−", "-").replace(/[.,]+$/, "");
  const dots = (run.match(/\./g) ?? []).length;
  const commas = (run.match(/,/g) ?? []).length;
  if (dots && commas) {
    // Both: the one that comes last marks the decimals.
    const decimal = run.lastIndexOf(".") > run.lastIndexOf(",") ? "." : ",";
    run = run.split(decimal === "." ? "," : ".").join("").replace(",", ".");
  } else if (dots + commas > 1) {
    run = run.replace(/[.,]/g, "");
  } else if (dots + commas === 1) {
    const [whole, part] = run.split(/[.,]/) as [string, string];
    // One mark before exactly three digits groups the thousands ("4.879", "1,234"), unless the whole part is a zero.
    const grouping = part.length === 3 && /^[-+]?[1-9]\d{0,2}$/.test(whole);
    run = grouping ? whole + part : `${whole}.${part}`;
  }
  const n = Number(run);
  return Number.isFinite(n) ? n : null;
}

// A unit after a figure: up to two short words of letters or symbols ("km", "M km", "mAh", "%", "€", "h/día").
const UNIT = /^(?:[\p{L}%°€$£¥/.²³·]+(?: [\p{L}%°€$£¥/.²³·]+)?)?$/u;
const UNIT_MAX = 8;

/** True when a cell reads as a figure: a number, maybe a range, with at most a short unit around it. */
export function isFigure(text: string): boolean {
  const t = text.trim();
  const m = t.match(/^[~≈<>±]?\s*[€$£]?\s*/);
  const rest = t.slice(m?.[0].length ?? 0);
  const n = rest.match(NUMBER);
  if (!n || n.index !== 0) return false;
  let tail = rest.slice(n[0].length).trim();
  const range = tail.match(/^[–-]\s*\d[\d.,]*/);
  if (range) tail = tail.slice(range[0].length).trim();
  return tail.length <= UNIT_MAX && UNIT.test(tail);
}

/**
 * What each column draws. A kind the model gave wins, except that a bar or a scale needs a figure in every filled cell and
 * becomes text without one. A column with no kind is a number when every filled cell reads as one; the first column is the
 * row's name and stays text.
 */
export function columnKinds(columns: number, rows: string[][], kinds?: ColumnKind[]): ColumnKind[] {
  return Array.from({ length: columns }, (_, j) => {
    const cells = rows.map((r) => r[j] ?? "").filter((c) => c.trim() !== "");
    const given = kinds?.[j];
    if (given === "bar" || given === "more" || given === "less") return cells.length && cells.every((c) => readFigure(c) !== null) ? given : "text";
    if (given) return given;
    return j > 0 && cells.length > 0 && cells.every(isFigure) ? "number" : "text";
  });
}

/** How long each bar of a column is, from 0 to 1 of the largest. Null where a cell has no figure. */
export function barShares(cells: string[]): (number | null)[] {
  const values = cells.map(readFigure);
  const max = Math.max(0, ...values.map((v) => (v === null ? 0 : Math.abs(v))));
  return values.map((v) => (v === null ? null : max > 0 ? Math.abs(v) / max : 0));
}

/** Where each cell of a scale column sits from worse (0) to better (1). Null where a cell has no figure, and everywhere when all are equal. */
export function scaleShares(cells: string[], better: Better): (number | null)[] {
  const values = cells.map(readFigure);
  const known = values.filter((v): v is number => v !== null);
  const lo = Math.min(...known);
  const hi = Math.max(...known);
  return values.map((v) => {
    if (v === null || !(hi > lo)) return null;
    const t = (v - lo) / (hi - lo);
    return better === "more" ? t : 1 - t;
  });
}

/**
 * A row of a comparison as bars: each bar's length (its amount over the largest) and where it sits from worse (0) to
 * better (1). The best is 1, and the others step down by how far they fall behind it: at [floor] of the best or less they
 * are at 0. Null when a value has no figure, so the row stays words.
 */
export function compareBars(values: string[], better: Better, floor: number): { width: number; score: number }[] | null {
  const figures = values.map(readFigure);
  if (figures.length < 2 || figures.some((v) => v === null || v < 0)) return null;
  const vs = figures as number[];
  const max = Math.max(...vs);
  const min = Math.min(...vs);
  if (max <= 0) return null;
  return vs.map((v) => {
    const ratio = better === "more" ? v / max : v === 0 ? 1 : min / v;
    const score = floor >= 1 ? (ratio >= 1 ? 1 : 0) : Math.min(1, Math.max(0, (ratio - floor) / (1 - floor)));
    return { width: v / max, score };
  });
}

// What may come between a value's figure and the words that go with it: ", ", "; ", " (", " · ", " — ", " - ".
const NOTE = /,\s|;\s?|\s\(|\s[·—–-]\s/;

/** A value that starts with a figure, split into the figure and the words after it, or null when it does not start with one. */
export function leadFigure(text: string): { figure: string; note: string } | null {
  const t = text.trim();
  if (isFigure(t)) return { figure: t, note: "" };
  const m = t.match(NOTE);
  if (!m || m.index === undefined) return null;
  const figure = t.slice(0, m.index).trim();
  if (!isFigure(figure)) return null;
  const note = t.slice(m.index + m[0].length).trim();
  return { figure, note: m[0].includes("(") ? note.replace(/\)$/, "") : note };
}

/** The unit around a figure ("mAh", "€", "M km"), lower-cased and without spaces; empty when it has none. */
export function unitOf(figure: string): string {
  return figure
    .replace(new RegExp(NUMBER.source, "g"), "")
    .replace(/[~≈<>±–\-\s]/g, "")
    .toLowerCase();
}

/**
 * Whether a row of a comparison draws bars, and which way is better. Every value has to start with a figure, all in one
 * unit; words after it ("3.349 mAh, carga lenta") stay beside the bar as its note. The direction is `better` when the
 * model gave it, or else read from `best`: a winner holding the most means more is better, the least means less. Null
 * when the row is words.
 */
export function compareRow(row: { values: string[]; best?: number; better?: Better }): { better: Better; figures: string[]; notes: string[] } | null {
  const lead = row.values.map(leadFigure);
  if (lead.length < 2 || lead.some((l) => l === null)) return null;
  const split = lead as { figure: string; note: string }[];
  if (new Set(split.map((l) => unitOf(l.figure)).filter((u) => u !== "")).size > 1) return null;
  let better = row.better;
  if (!better) {
    const vs = split.map((l) => readFigure(l.figure)!);
    const best = row.best === undefined ? undefined : vs[row.best];
    if (best === undefined) return null;
    const others = vs.filter((_, i) => i !== row.best);
    if (others.every((v) => best > v)) better = "more";
    else if (others.every((v) => best < v)) better = "less";
    else return null;
  }
  return { better, figures: split.map((l) => l.figure), notes: split.map((l) => l.note) };
}
