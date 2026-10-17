import { describe, expect, it } from "vitest";
import { Piece } from "@medra/contract";
import { medraLibrary } from "./library.ts";

const spec = medraLibrary().toSpec();
const types = (Piece as unknown as { def: { getter: () => { options: { shape: { type: { def: { values: string[] } } } }[] } } }).def
  .getter()
  .options.map((o) => o.shape.type.def.values[0]!);

describe("the library", () => {
  it("has a component for every piece of the contract", () => {
    const names = Object.keys(spec.components).map((n) => n.toLowerCase());
    // Photos and maps are left out on purpose: the model is not given the collection of names.
    expect(types.filter((t) => !names.includes(t) && !["photo", "map"].includes(t))).toEqual([]);
  });

  it("names no step index: scenes jump with actions instead", () => {
    expect(JSON.stringify(spec)).not.toMatch(/"to"\??: number|, to\??: number/);
  });

  it("puts required props before optional ones", () => {
    const defs = medraLibrary().toJSONSchema().$defs as Record<string, { properties?: Record<string, unknown>; required?: string[] }>;
    for (const [name, d] of Object.entries(defs)) {
      const required = new Set(d.required ?? []);
      const order = Object.keys(d.properties ?? {}).map((k) => required.has(k));
      expect(order, name).toEqual([...order].sort((a, b) => Number(b) - Number(a)));
    }
  });
});
