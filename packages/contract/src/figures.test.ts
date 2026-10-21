import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { barShares, columnKinds, compareBars, compareRow, isFigure, readFigure, scaleShares } from "./figures.ts";
import type { Better, ColumnKind } from "./pieces.ts";

// The same table of cases runs in the Android app (FiguresTest.kt), so both read a cell the same way.
const cases = JSON.parse(readFileSync(new URL("../fixtures/figures.json", import.meta.url), "utf8"));
const near = (a: (number | null)[], b: (number | null)[]) => {
  expect(a.length).toBe(b.length);
  a.forEach((x, i) => (b[i] === null ? expect(x).toBeNull() : expect(x!).toBeCloseTo(b[i]!, 3)));
};

describe("figures", () => {
  it.each(cases.read as [string, number | null][])("reads %j as %j", (text, n) => expect(readFigure(text)).toBe(n));
  it.each(cases.figure as [string, boolean][])("takes %j for a figure: %j", (text, yes) => expect(isFigure(text)).toBe(yes));

  for (const c of cases.kinds as { name: string; columns: number; rows: string[][]; kinds?: ColumnKind[]; expect: ColumnKind[] }[])
    it(`kinds: ${c.name}`, () => expect(columnKinds(c.columns, c.rows, c.kinds)).toEqual(c.expect));

  it("draws bars as a share of the largest", () => {
    for (const c of cases.bars as { cells: string[]; expect: (number | null)[] }[]) near(barShares(c.cells), c.expect);
  });

  it("places a scale column from worse to better", () => {
    for (const c of cases.scale as { cells: string[]; better: Better; expect: (number | null)[] }[]) near(scaleShares(c.cells, c.better), c.expect);
  });

  for (const c of cases.compare as { name: string; values: string[]; better: Better; floor: number; expect: { width: number; score: number }[] | null }[])
    it(`compare: ${c.name}`, () => {
      const got = compareBars(c.values, c.better, c.floor);
      if (c.expect === null) return expect(got).toBeNull();
      near(got!.map((b) => b.width), c.expect.map((b) => b.width));
      near(got!.map((b) => b.score), c.expect.map((b) => b.score));
    });

  for (const c of cases.rows as { name: string; values: string[]; best?: number; better?: Better; expect: unknown }[])
    it(`row: ${c.name}`, () => expect(compareRow(c)).toEqual(c.expect));
});
