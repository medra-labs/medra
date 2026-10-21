import type { Decorator } from "@storybook/vue3-vite";
import type { Piece } from "@medra/contract";
import PieceView from "../components/PieceView.vue";

// What every piece's stories share: one piece drawn from the story's args, a frame as wide as a phone (or as wide as the
// page, from the toolbar), and the grid of every combination of a few axes for the "Todas las variantes" story.

type Args = Record<string, unknown>;

/** A control for a variant axis, a row of radio buttons as elastic-ui's stories use. undefined is the piece's default. */
export const radio = (options: readonly string[]) => ({ control: "inline-radio" as const, options });

/** A piece drawn from the story's args. */
export const draw = (type: Piece["type"]) => (args: Args) => ({
  components: { PieceView },
  setup: () => ({ piece: { type, ...args } as Piece }),
  template: `<PieceView :piece="piece" />`,
});

// The props a story's controls may set on every piece of a list: the variants, never the content.
const AXES = new Set(["emphasis", "size", "tone", "variant", "lead"]);
const axesOf = (args: Args) => Object.fromEntries(Object.entries(args).filter(([k, v]) => AXES.has(k) && v !== undefined));

/** Several pieces one under another, with the variants from the controls applied to each, for stories that read as a list. */
export const drawEach = (pieces: Piece[]) => (args: Args) => ({
  components: { PieceView },
  setup: () => ({ pieces: pieces.map((p) => ({ ...p, ...axesOf(args) }) as Piece) }),
  template: `<div class="sb-stack"><PieceView v-for="(p, i) in pieces" :key="i" :piece="p" /></div>`,
});

/** The story's frame: a phone's width by default, the page's width when the toolbar says so or the story is a grid. */
export const frame: Decorator = (story, context) => {
  const wide = context.globals.frame === "wide" || context.parameters.grid === true;
  return { components: { story }, template: `<div class="sb-frame ${wide ? "wide" : "phone"}"><story /></div>` };
};

// A section is the combinations of a few axes over the same pieces, or, for a piece whose options are not axes (a table's
// column kinds), a list of named cells.
type Cell = { label: string; pieces: Piece[] };
type Section = { title: string; axes: Record<string, readonly (string | undefined)[]>; pieces?: Piece[] } | { title: string; cells: Cell[] };

function combos(axes: Record<string, readonly (string | undefined)[]>): Record<string, string | undefined>[] {
  return Object.entries(axes).reduce<Record<string, string | undefined>[]>(
    (acc, [axis, values]) => acc.flatMap((c) => values.map((v) => ({ ...c, [axis]: v }))),
    [{}],
  );
}

/**
 * Every combination of each section's axes, one phone-wide cell per combination, labelled with the values it uses.
 * A section shows its own pieces when it has them, or the story's pieces.
 */
export function allVariants(pieces: Piece[], sections: Section[]) {
  const grid = sections.map((s) => ({
    title: s.title,
    cells: "cells" in s ? s.cells : combos(s.axes).map((c) => ({
      label: Object.entries(c).map(([k, v]) => `${k}: ${v ?? "default"}`).join(" · "),
      pieces: (s.pieces ?? pieces).map((p) => ({ ...p, ...Object.fromEntries(Object.entries(c).filter(([, v]) => v !== undefined)) }) as Piece),
    })),
  }));
  return {
    parameters: { grid: true, controls: { disable: true } },
    render: () => ({
      components: { PieceView },
      setup: () => ({ grid }),
      template: `
        <div class="sb-grid">
          <section v-for="s in grid" :key="s.title">
            <h3 class="sb-title">{{ s.title }}</h3>
            <div class="sb-cells">
              <div v-for="c in s.cells" :key="c.label" class="sb-cell">
                <p class="sb-label">{{ c.label }}</p>
                <div class="sb-frame phone"><PieceView v-for="(p, i) in c.pieces" :key="i" :piece="p" /></div>
              </div>
            </div>
          </section>
        </div>`,
    }),
  };
}
