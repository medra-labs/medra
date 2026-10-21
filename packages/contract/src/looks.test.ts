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


describe("a stat against its goal or its history", () => {
  type Want = Partial<Omit<ReturnType<typeof statMeasure>, "trend">> & { trend?: Partial<NonNullable<ReturnType<typeof statMeasure>["trend"]>> | null };
  type Case = [string, Parameters<typeof statMeasure>[0], Want];
  const sleep = { value: "6.9 h", goal: 8, better: "more" as const };
  const cases: Case[] = [
    ["a bare figure stays plain", { value: "6.9 h" }, { variant: "plain", share: null, goalAt: null, bands: null, score: null, trend: null }],
    [
      "a goal makes it a bullet bar, with the goal short of the end and three bands",
      sleep,
      { variant: "bar", share: 6.9 / 9.6, goalAt: 8 / 9.6, score: 0.5, bands: [{ to: 6 / 9.6, score: 0 }, { to: 8 / 9.6, score: 0.5 }, { to: 1, score: 1 }] },
    ],
    [
      "less is better turns the bands round",
      { value: "1.200 €", goal: 1000, better: "less" },
      { variant: "bar", share: 1200 / 1440, goalAt: 1000 / 1440, score: 0.5, bands: [{ to: 1000 / 1440, score: 1 }, { to: 1000 / 0.75 / 1440, score: 0.5 }, { to: 1, score: 0 }] },
    ],
    ["a band with no room is left out", { value: "100 €", goal: 100, better: "less" }, { variant: "bar", bands: [{ to: 100 / 120, score: 1 }, { to: 1, score: 0.5 }] }],
    ["a ring on hours is not a share of a whole, so it is a bar", { ...sleep, variant: "ring" }, { variant: "bar", share: 6.9 / 9.6 }],
    ["a ring with no whole and no goal is plain", { value: "6.9 h", variant: "ring" }, { variant: "plain", share: null }],
    ["a percentage is a share of a whole", { value: "73 %", variant: "ring" }, { variant: "ring", share: 0.73, goalAt: null, score: null }],
    ["a bare figure from 0 to 1 is a share too", { value: "0.4", variant: "ring" }, { variant: "ring", share: 0.4 }],
    ["a ring with a goal marks it and scores against it", { value: "73 %", goal: 80, variant: "ring" }, { variant: "ring", share: 0.73, goalAt: 0.8, score: 0.5 }],
    ["a value with no figure", { value: "Mucho", goal: 8, variant: "ring" }, { variant: "plain", share: null, score: null }],
    [
      "a trend starts at zero",
      { value: "9.100 pasos", values: [6200, 7100, 8300, 9100], better: "more", variant: "trend" },
      { variant: "trend", trend: { zero: true, lo: 0, hi: 9100, direction: "up", score: 1, first: 6200, last: 9100 } },
    ],
    [
      "a trend that would barely move from zero starts at its lowest",
      { value: "71.5 kg", values: [72.4, 72.1, 71.8, 71.5], better: "less", variant: "trend" },
      { variant: "trend", trend: { zero: false, lo: 71.5, hi: 72.4, direction: "down", score: 1, min: 71.5, max: 72.4 } },
    ],
    ["a flat trend is steady and takes no colour", { value: "7 h", values: [7, 7, 7], better: "more", variant: "trend" }, { variant: "trend", trend: { direction: "steady", score: null, zero: true } }],
    ["a trend with no history is plain", { value: "9.100 pasos", variant: "trend" }, { variant: "plain", trend: null }],
    ["no goal but a history: the default bar falls back to the trend", { value: "9.100 pasos", values: [6200, 9100] }, { variant: "trend" }],
    ["a change the wrong way", { value: "55 €", delta: "−45 €", better: "more" }, { variant: "plain", deltaScore: 0 }],
    ["a change the right way", { value: "6.1", delta: "-0.4", better: "less" }, { variant: "plain", deltaScore: 1 }],
    ["a change with no direction stays grey", { value: "7.0 h", delta: "+0.3" }, { variant: "plain", deltaScore: null }],
  ];
  const close = (got: unknown, want: unknown, at: string): void => {
    if (typeof want === "number") expect(got as number, at).toBeCloseTo(want, 5);
    else if (want && typeof want === "object") for (const [k, v] of Object.entries(want)) close((got as Record<string, unknown>)?.[k], v, `${at}.${k}`);
    else expect(got, at).toEqual(want);
  };
  it.each(cases)("%s", (_, stat, want) => close(statMeasure(stat), want, "stat"));

  it.each([
    ["more, short of fair", { value: "5 h", goal: 8 }, 0],
    ["more, fair", { value: "6 h", goal: 8 }, 0.5],
    ["more, at the goal", { value: "8 h", goal: 8 }, 1],
    ["less, within budget", { value: "1.100 €", goal: 1100, better: "less" as const }, 1],
    ["less, a little over", { value: "1.240 €", goal: 1100, better: "less" as const }, 0.5],
    ["less, far over", { value: "1.500 €", goal: 1100, better: "less" as const }, 0],
  ])("the measure takes its band's colour: %s", (_, stat, score) => expect(statMeasure(stat).score).toBe(score));

  it("draws the bar's bands end to end, in order, ending at the bar's end", () => {
    for (const [, stat] of cases) {
      const { bands } = statMeasure(stat);
      if (!bands) continue;
      expect(bands.at(-1)!.to).toBe(1);
      bands.forEach((b, i) => expect(b.to).toBeGreaterThan(bands[i - 1]?.to ?? 0));
    }
  });
});

describe("stats drawn together take one look", () => {
  type S = Extract<Piece, { type: "stat" }>;
  const stat = (p: Omit<S, "type">): S => ({ type: "stat", ...p });
  const sleep = stat({ label: "Sueño", value: "6.9 h", goal: 8 });
  const budget = stat({ label: "Gasto", value: "1.200 €", goal: 1000, better: "less" });
  const bare = stat({ label: "Huevo", value: "70 kcal" });
  const done = stat({ label: "Hecho", value: "73 %", variant: "ring" });
  const doneToGoal = stat({ label: "Hecho", value: "73 %", goal: 80, variant: "ring" });
  const steps = stat({ label: "Pasos", value: "9.100 pasos", values: [6200, 7100, 9100], variant: "trend" });
  const steps2 = stat({ label: "Pasos", value: "4.000 pasos", values: [3000, 3500, 4000], variant: "trend" });
  const hours = stat({ label: "Sueño", value: "6.9 h", values: [6.5, 7.2, 6.9], variant: "trend" });
  type Case = [string, Piece[], { variant: string; scale: { lo: number; hi: number; zero: boolean } | null } | null];
  const cases: Case[] = [
    ["bars beside bars stay bars", [sleep, budget], { variant: "bar", scale: null }],
    ["a bar beside a bare figure: both plain", [sleep, bare], { variant: "plain", scale: null }],
    ["a figure asked plain keeps the group plain", [sleep, { ...sleep, variant: "plain" }], { variant: "plain", scale: null }],
    ["a ring beside a bar: both bars when the ring has a goal", [doneToGoal, sleep], { variant: "bar", scale: null }],
    ["a ring beside a bar: both plain when it has none", [done, sleep], { variant: "plain", scale: null }],
    ["rings beside rings stay rings", [done, doneToGoal], { variant: "ring", scale: null }],
    ["a trend beside a bar: both plain", [steps, sleep], { variant: "plain", scale: null }],
    ["sparklines in one unit share one scale", [steps, steps2], { variant: "trend", scale: { lo: 0, hi: 9100, zero: true } }],
    ["sparklines in different units keep their own", [steps, hours], { variant: "trend", scale: null }],
    ["other pieces in the group are left alone", [sleep, { type: "text", text: "x" }, budget], { variant: "bar", scale: null }],
    ["one stat alone has nothing to share", [sleep, { type: "text", text: "x" }], null],
  ];
  it.each(cases)("%s", (_, children, want) => expect(statGroup(children)).toEqual(want));

  it("draws every stat of the group in the look it shares", () => {
    for (const [, children, want] of cases) {
      if (!want) continue;
      for (const c of children) if (c.type === "stat") expect(statMeasure(c, want as StatShared).variant).toBe(want.variant);
    }
  });
});
