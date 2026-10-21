import { describe, expect, it } from "vitest";
import { LOOKS, pieceLook, statMeasure } from "./looks.ts";
import { Emphasis, Piece, Size, Tone } from "./pieces.ts";

// The whole table of piece kinds: every piece of the contract goes through pieceLook, and the table agrees with the schema.
type Prop = { def: { type: string; innerType?: { def: { entries?: Record<string, string> } } } };
type Shape = Record<string, Prop>;
const options = (Piece as unknown as { def: { getter: () => { options: { shape: Shape }[] } } }).def.getter().options;
const shapes: Record<string, Shape> = Object.fromEntries(
  options.map((o) => [(o.shape.type as unknown as { def: { values: string[] } }).def.values[0]!, o.shape]),
);
const values = (p: Prop) => Object.keys(p.def.innerType?.def.entries ?? {});
const table = LOOKS as Record<string, Record<string, string>>;

describe("piece looks", () => {
  it("covers every piece: one with a shared axis is in the table, one without draws with no look", () => {
    expect(Object.keys(shapes).length).toBeGreaterThan(30);
    for (const [type, shape] of Object.entries(shapes)) {
      const shared = ["emphasis", "size"].filter((a) => a in shape);
      const row = table[type];
      if (shared.length) expect(row, type).toBeDefined();
      for (const a of shared) expect(Object.keys(row!), type).toContain(a);
      if (!row) expect(pieceLook({ type } as Piece), type).toEqual({});
    }
  });

  it("gives every default as a value the contract allows for that piece", () => {
    for (const [type, row] of Object.entries(table))
      for (const [axis, value] of Object.entries(row)) {
        const prop = shapes[type]![axis];
        expect(prop, `${type}.${axis}`).toBeDefined();
        expect(values(prop!), `${type}.${axis}`).toContain(value);
      }
  });

  it("draws an old call with the defaults and keeps what the model named", () => {
    for (const [type, row] of Object.entries(table)) {
      expect(pieceLook({ type } as Piece), type).toEqual(row);
      const named = Object.fromEntries(Object.keys(row).map((axis) => [axis, values(shapes[type]![axis]!).at(-1)]));
      expect(pieceLook({ type, ...named } as unknown as Piece), type).toEqual(named);
    }
  });

  it("names the shared axes as elastic-ui does and never offers violet, which means an agent", () => {
    expect(Emphasis.options).toEqual(["ghost", "soft", "solid"]);
    expect(Size.options).toEqual(["sm", "md", "lg"]);
    for (const t of Tone.options) expect(t).not.toMatch(/violet|purple|agent/);
  });
});

describe("a stat against its goal", () => {
  type Case = [string, Parameters<typeof statMeasure>[0], ReturnType<typeof statMeasure>];
  const cases: Case[] = [
    ["no goal stays plain", { value: "6.9 h", variant: "bar" }, { variant: "plain", share: null, score: null, deltaScore: null }],
    ["more is better", { value: "6.9 h", goal: 8, variant: "bar" }, { variant: "bar", share: 6.9 / 8, score: 6.9 / 8, deltaScore: null }],
    ["less is better", { value: "1.200 €", goal: 1000, better: "less", variant: "ring" }, { variant: "ring", share: 1, score: 1000 / 1200, deltaScore: null }],
    ["a change the wrong way", { value: "55 €", delta: "−45 €", better: "more" }, { variant: "plain", share: null, score: null, deltaScore: 0 }],
    ["a change the right way", { value: "6.1", delta: "-0.4", better: "less" }, { variant: "plain", share: null, score: null, deltaScore: 1 }],
    ["a change with no direction stays grey", { value: "7.0 h", delta: "+0.3" }, { variant: "plain", share: null, score: null, deltaScore: null }],
    ["a value with no figure", { value: "Mucho", goal: 8, variant: "ring" }, { variant: "plain", share: null, score: null, deltaScore: null }],
  ];
  it.each(cases)("%s", (_, stat, want) => {
    const got = statMeasure(stat);
    expect(got.variant).toBe(want.variant);
    expect(got.deltaScore).toBe(want.deltaScore);
    for (const k of ["share", "score"] as const) {
      if (want[k] === null) expect(got[k]).toBeNull();
      else expect(got[k]!).toBeCloseTo(want[k]!, 5);
    }
  });
});
