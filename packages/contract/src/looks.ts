import type { Better, Emphasis, Piece, Size, Tone } from "./pieces.ts";
import { readFigure, unitOf } from "./figures.ts";

// The variants a piece takes and what it falls back to when the model names none. Every client reads a piece's look through
// pieceLook, so the defaults live here once. Each default is the look the piece had before it had variants, so an old call
// draws as it did, except a stat: one with a goal is now a bullet bar (see STAT_LOOK). A piece that is not in the table
// takes no shared axis.

type Look = { emphasis?: Emphasis; size?: Size; tone?: Tone; variant?: string; lead?: "picture" | "icon" | "figure" };

export const LOOKS = {
  row: { emphasis: "ghost", size: "md", tone: "neutral", lead: "picture" },
  callout: { emphasis: "soft", size: "md", tone: "neutral", variant: "title" },
  // A stat is a bullet bar when it has a goal; statMeasure falls back from there to what the stat can draw.
  stat: { emphasis: "ghost", size: "md", variant: "bar" },
  metric: { emphasis: "soft", size: "md", variant: "bars" },
  // A carousel with no variant keeps its plain drawing, so it has no default variant.
  carousel: { size: "md" },
} as const satisfies Partial<Record<Piece["type"], Look>>;

export type LookedType = keyof typeof LOOKS;

/** The look of a piece: the variants it was given, and the table's default for each one it was not. */
export function pieceLook(piece: Piece): Look {
  const defaults = (LOOKS as Partial<Record<Piece["type"], Look>>)[piece.type];
  if (!defaults) return {};
  const given = piece as Look;
  return Object.fromEntries(Object.entries(defaults).map(([axis, value]) => [axis, given[axis as keyof Look] ?? value])) as Look;
}

// How a stat reads. It follows the KPI references recorded in docs/DECISIONS.md: a bare figure says little, so the piece draws
// it against a goal (a bullet bar: the measure, a mark at the goal, three muted bands behind) or its history (a sparkline).
// A ring is kept for a share of a whole. Colour says whether something is good, which comes from `better`, never from the
// direction alone. The figure is read from value with the table's rules ("6.9 h" is 6.9).
export const STAT_LOOK = {
  /** Where a change the wrong way and one the right way sit on the worse-to-better scale. */
  offTrack: 0,
  onTrack: 1,
  /** The bar runs this far past the larger of the value and the goal, so the goal mark never sits at the very end. */
  headroom: 1.2,
  /** The fair band: from this share of the goal up to it when more is better, from the goal up to the goal over it when less is. */
  fair: 0.75,
  /** Where the bad, fair and good bands sit on the worse-to-better scale. */
  bands: { bad: 0, fair: 0.5, good: 1 },
  /** A sparkline starts at zero unless its values would then move less than this share of its height. */
  zeroMinSpan: 0.25,
  /** A change from first to last smaller than this share of the sparkline's height reads as steady. */
  steady: 0.05,
};

/** The looks a stat can take, richest first. A stat that cannot draw the one it was given takes the next one it can. */
export const STAT_VARIANTS = ["ring", "bar", "trend", "plain"] as const;
export type StatVariant = (typeof STAT_VARIANTS)[number];

type StatPiece = { value: string; delta?: string; goal?: number; better?: Better; values?: number[]; variant?: StatVariant };

/** The span a sparkline is drawn over. zero is true when zero is on it; when it is not, the piece says where it starts. */
export type TrendScale = { lo: number; hi: number; zero: boolean };

export type StatTrend = TrendScale & {
  /** Each value's height from 0 (lo) to 1 (hi). */
  points: number[];
  direction: "up" | "down" | "steady";
  first: number;
  last: number;
  min: number;
  max: number;
  /** Where the direction sits on the worse-to-better scale, when the stat says which way is better. */
  score: number | null;
};

export type StatMeasure = {
  /** What the stat draws, after falling back from the look it was given to one it can draw. */
  variant: StatVariant;
  /** A bar: the value over the bar's whole range. A ring: the share of the whole. */
  share: number | null;
  /** Where the goal sits, on the same span as share. */
  goalAt: number | null;
  /** A bar's background bands from its start, each ending at `to` (on the span of share), with its place on the scale. */
  bands: { to: number; score: number }[] | null;
  /** Where the value sits on the scale from worse (0) to better (1) against its goal: the score of the band it ends in. */
  score: number | null;
  /** Where the change sits on that scale, when the stat says which way is better. */
  deltaScore: number | null;
  trend: StatTrend | null;
};

/** What stats drawn together share: one look, and for sparklines in one unit, one scale. */
export type StatShared = { variant: StatVariant; scale: TrendScale | null };

const clamp = (x: number) => Math.max(0, Math.min(1, x));

/** A ring is for a share of a whole: a value in % or a bare figure from 0 to 1. The share it shows and what a whole is, or null. */
function wholeShare(value: string, figure: number | null): { share: number; whole: number } | null {
  if (figure === null) return null;
  if (value.includes("%")) return { share: clamp(figure / 100), whole: 100 };
  if (unitOf(value) === "" && figure >= 0 && figure <= 1) return { share: figure, whole: 1 };
  return null;
}

/** The span sparklines are drawn over: from zero, unless the values would then barely move, and then from their lowest. */
export function trendScale(series: number[][]): TrendScale {
  const all = series.flat();
  const min = Math.min(...all);
  const max = Math.max(...all);
  if (min < 0) return { lo: min, hi: Math.max(max, 0), zero: true };
  if (max === min || (max - min) / max >= STAT_LOOK.zeroMinSpan) return { lo: 0, hi: max, zero: true };
  return { lo: min, hi: max, zero: false };
}

function trendOf(values: number[], better: Better | undefined, scale: TrendScale): StatTrend {
  const span = scale.hi - scale.lo;
  const first = values[0]!;
  const last = values.at(-1)!;
  const change = last - first;
  const direction = span === 0 || Math.abs(change) / span < STAT_LOOK.steady ? "steady" : change > 0 ? "up" : "down";
  const score = !better || direction === "steady" ? null : (direction === "up") === (better === "more") ? STAT_LOOK.onTrack : STAT_LOOK.offTrack;
  return {
    ...scale,
    points: values.map((v) => (span === 0 ? 0.5 : clamp((v - scale.lo) / span))),
    direction,
    first,
    last,
    min: Math.min(...values),
    max: Math.max(...values),
    score,
  };
}

/**
 * How a stat is drawn. The look comes from what it shares with the stats drawn beside it, then its own variant, then the
 * table's default, and falls back along STAT_VARIANTS: a ring needs a share of a whole, a bar a goal, a trend a history.
 */
export function statMeasure(stat: StatPiece, shared?: Partial<StatShared>): StatMeasure {
  const value = readFigure(stat.value);
  const better = stat.better ?? "more";
  const whole = wholeShare(stat.value, value);
  const can: Record<StatVariant, boolean> = {
    ring: whole !== null,
    bar: value !== null && stat.goal !== undefined,
    trend: (stat.values?.length ?? 0) >= 2,
    plain: true,
  };
  const asked: StatVariant = shared?.variant ?? stat.variant ?? LOOKS.stat.variant;
  const variant = STAT_VARIANTS.slice(STAT_VARIANTS.indexOf(asked)).find((v) => can[v])!;

  const delta = stat.delta ? readFigure(stat.delta) : null;
  const deltaScore = stat.better && delta !== null && delta !== 0 ? (delta > 0 === (stat.better === "more") ? STAT_LOOK.onTrack : STAT_LOOK.offTrack) : null;
  // The measure takes the colour of the band it ends in, so the bar and the bands behind it say the same thing.
  const { bad, fair, good } = STAT_LOOK.bands;
  const against = (v: number, goal: number) => {
    const r = v / goal;
    if (better === "more") return r >= 1 ? good : r >= STAT_LOOK.fair ? fair : bad;
    return r <= 1 ? good : r <= 1 / STAT_LOOK.fair ? fair : bad;
  };
  const out: StatMeasure = { variant, share: null, goalAt: null, bands: null, score: null, deltaScore, trend: null };

  if (variant === "ring") {
    out.share = whole!.share;
    if (stat.goal !== undefined) {
      out.goalAt = clamp(stat.goal / whole!.whole);
      out.score = against(value!, stat.goal);
    }
  } else if (variant === "bar") {
    const goal = stat.goal!;
    const range = Math.max(value!, goal) * STAT_LOOK.headroom;
    const edges =
      better === "more"
        ? [{ to: (goal * STAT_LOOK.fair) / range, score: bad }, { to: goal / range, score: fair }, { to: 1, score: good }]
        : [{ to: goal / range, score: good }, { to: Math.min(1, goal / STAT_LOOK.fair / range), score: fair }, { to: 1, score: bad }];
    out.share = clamp(value! / range);
    out.goalAt = goal / range;
    out.bands = edges.filter((b, i) => b.to > (edges[i - 1]?.to ?? 0));
    out.score = against(value!, goal);
  } else if (variant === "trend") {
    out.trend = trendOf(stat.values!, stat.better, shared?.scale ?? trendScale([stat.values!]));
  }
  return out;
}

/**
 * The one look stats drawn together take (in a group or a card), or null when there are fewer than two. They take the
 * plainest look any of them would draw, moved further down while one of them cannot draw it, so a group never mixes a bar
 * with a plain figure. Sparklines in one unit share a scale, so their heights compare.
 */
export function statGroup(children: Piece[]): StatShared | null {
  const stats = children.filter((c): c is Extract<Piece, { type: "stat" }> => c.type === "stat");
  if (stats.length < 2) return null;
  const start = Math.max(...stats.map((s) => STAT_VARIANTS.indexOf(statMeasure(s).variant)));
  const variant = STAT_VARIANTS.slice(start).find((v) => stats.every((s) => statMeasure(s, { variant: v }).variant === v))!;
  const oneUnit = new Set(stats.map((s) => unitOf(s.value))).size === 1;
  return { variant, scale: variant === "trend" && oneUnit ? trendScale(stats.map((s) => s.values!)) : null };
}
