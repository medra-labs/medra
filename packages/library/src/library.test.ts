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
    // Maps are left out on purpose: the model is not given the collection of names.
    expect(types.filter((t) => !names.includes(t) && t !== "map")).toEqual([]);
  });

  it("lets the model show a picture by find or by a link, never by a name it cannot know", () => {
    const json = JSON.stringify(spec);
    expect(spec.components.Photo).toBeDefined();
    expect(json).toContain("image");
    const photo = JSON.stringify(spec.components.Photo);
    expect(photo).not.toContain("name");
    expect(photo).not.toContain("photo");
  });

  it("lets the model name what to see with find on a row, a carousel item and a photo", () => {
    expect(JSON.stringify(spec.components.Row)).toContain("find");
    expect(JSON.stringify(spec.components.Carousel)).toContain("find");
    expect(JSON.stringify(spec.components.Photo)).toContain("find");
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
