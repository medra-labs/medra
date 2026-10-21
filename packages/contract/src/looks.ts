import type { Better, Emphasis, Piece, Size, Tone } from "./pieces.ts";
import { readFigure } from "./figures.ts";

// The variants a piece takes and what it falls back to when the model names none. Every client reads a piece's look through
// pieceLook, so the defaults live here once. Each default is the look the piece had before it had variants, so an old call
// draws as it did. A piece that is not in the table takes no shared axis.

type Look = { emphasis?: Emphasis; size?: Size; tone?: Tone; variant?: string; lead?: "picture" | "icon" | "figure" };

export const LOOKS = {
  row: { emphasis: "ghost", size: "md", tone: "neutral", lead: "picture" },
  callout: { emphasis: "soft", size: "md", tone: "neutral", variant: "title" },
  stat: { emphasis: "ghost", size: "md", variant: "plain" },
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

// How a stat reads against its goal. The figure is read from value with the table's rules ("6.9 h" is 6.9).
// offTrack is the point on the worse-to-better scale that a change the wrong way takes.
export const STAT_LOOK = { offTrack: 0, onTrack: 1 };

export type StatMeasure = {
  /** What the stat draws: a bar or a ring needs a figure and a goal, and falls back to plain without them. */
  variant: "plain" | "bar" | "ring";
  /** How much of the goal the value covers, from 0 to 1. */
  share: number | null;
  /** Where the value sits on the scale from worse (0) to better (1). */
  score: number | null;
  /** Where the change sits on that scale, when the stat says which way is better. */
  deltaScore: number | null;
};

export function statMeasure(stat: { value: string; delta?: string; goal?: number; better?: Better; variant?: "plain" | "bar" | "ring" }): StatMeasure {
  const value = readFigure(stat.value);
  const better = stat.better ?? "more";
  const measured = value !== null && stat.goal !== undefined;
  const share = measured ? Math.max(0, Math.min(1, value / stat.goal!)) : null;
  const score = !measured ? null : better === "more" ? share : value! <= 0 ? 1 : Math.max(0, Math.min(1, stat.goal! / value!));
  const delta = stat.delta ? readFigure(stat.delta) : null;
  const deltaScore = stat.better && delta !== null && delta !== 0 ? (delta > 0 === (stat.better === "more") ? STAT_LOOK.onTrack : STAT_LOOK.offTrack) : null;
  const variant = stat.variant && stat.variant !== "plain" && measured ? stat.variant : "plain";
  return { variant, share, score, deltaScore };
}
