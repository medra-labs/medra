import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { LOOKS, pieceLook, statGroup, statMeasure, type StatShared } from "./looks.ts";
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


// The same cases run in the Android app (LooksTest.kt), so both draw a stat and a group of stats alike.
type Fixture = {
  looks: { name: string; piece: Piece; expect: Record<string, string> }[];
  stats: { name: string; stat: Parameters<typeof statMeasure>[0]; expect: Record<string, unknown> }[];
  groups: { name: string; children: Piece[]; expect: StatShared | null }[];
};
const fixture: Fixture = JSON.parse(readFileSync(new URL("../fixtures/looks.json", import.meta.url), "utf8"));

describe("the shared table of looks", () => {
  it.each(fixture.looks.map((c) => [c.name, c] as const))("%s", (_, c) => expect(pieceLook(c.piece)).toEqual(c.expect));
});

describe("a stat against its goal or its history", () => {
  const close = (got: unknown, want: unknown, at: string): void => {
    if (typeof want === "number") expect(got as number, at).toBeCloseTo(want, 5);
    else if (Array.isArray(want)) want.forEach((w, i) => close((got as unknown[])?.[i], w, `${at}[${i}]`));
    else if (want && typeof want === "object") for (const [k, v] of Object.entries(want)) close((got as Record<string, unknown>)?.[k], v, `${at}.${k}`);
    else expect(got, at).toEqual(want);
  };
  it.each(fixture.stats.map((c) => [c.name, c] as const))("%s", (_, c) => close(statMeasure(c.stat), c.expect, "stat"));

  it("draws the bar's bands end to end, in order, ending at the bar's end", () => {
    for (const { stat } of fixture.stats) {
      const { bands } = statMeasure(stat);
      if (!bands) continue;
      expect(bands.at(-1)!.to).toBe(1);
      bands.forEach((b, i) => expect(b.to).toBeGreaterThan(bands[i - 1]?.to ?? 0));
    }
  });
});

describe("stats drawn together take one look", () => {
  it.each(fixture.groups.map((c) => [c.name, c] as const))("%s", (_, c) => expect(statGroup(c.children)).toEqual(c.expect));

  it("draws every stat of the group in the look it shares", () => {
    for (const { children, expect: want } of fixture.groups) {
      if (!want) continue;
      for (const c of children) if (c.type === "stat") expect(statMeasure(c, want).variant).toBe(want.variant);
    }
  });
});
