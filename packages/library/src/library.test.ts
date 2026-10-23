import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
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

describe("state", () => {
  const sig = (name: string) => (spec.components as Record<string, { signature: string }>)[name]!.signature;

  it("marks the props a variable can drive as bindings", () => {
    for (const name of ["Carousel", "Tabs", "Chips", "Days", "Slots", "Detail"]) expect(sig(name), name).toContain("selected?: $binding<number>");
    expect(sig("Choice")).toContain("selected: $binding<number>");
    expect(sig("Checklist")).toContain("ticked?: $binding<string[]>");
  });

  it("has a detail that holds one child per option, and sits in a reply or a card", () => {
    expect(sig("Detail")).toMatch(/^Detail\(children: \(/);
    expect(sig("Reply")).toContain("Detail");
    expect(sig("Card")).toContain("Detail");
    // A detail does not nest in itself: its children are pieces and groups.
    expect(sig("Detail").replace(/^Detail\(/, "").split("selected?")[0]).not.toContain("Detail");
  });

  it("shows the model the two screens that work on their own, as the samples the apps preview", () => {
    const prompt = readFileSync(new URL("../generated/prompt.txt", import.meta.url), "utf8");
    for (const name of ["gloves", "tool"]) expect(prompt, name).toContain(readFileSync(new URL(`../samples/${name}.openui`, import.meta.url), "utf8"));
  });
});

describe("opening a page", () => {
  const sig = (name: string) => (spec.components as Record<string, { signature: string }>)[name]!.signature;

  it("has @Open as an action of its own, beside @ToAssistant", () => {
    expect((spec as unknown as { actions: Record<string, { signature: string }> }).actions.Open!.signature).toBe("Open(title: string, what: string, context?: any)");
  });

  it("lets a row, a button, a photo and a carousel card carry it", () => {
    for (const name of ["Row", "Button", "Photo"]) expect(sig(name), name).toContain("action?: ActionExpression");
    expect(sig("Carousel")).toMatch(/items: \{[^}]*action\?: ActionExpression\}\[\]/);
    // A photo was written before it took an action: the action comes last, so older screens keep their arguments' places.
    expect(sig("Photo")).toMatch(/action\?: ActionExpression\)$/);
  });

  it("takes any Lucide icon, and tells the model so without listing them", () => {
    expect(sig("Row")).toContain("icon?: string");
    expect(sig("Hero")).toContain("icon: string");
    expect(sig("Row")).not.toContain('"arrow-up"');
  });
});

describe("the reader and icons", () => {
  const read = (program: string) =>
    JSON.parse(execFileSync(process.execPath, ["--experimental-strip-types", "src/check.ts"], { input: program, encoding: "utf8", stdio: ["pipe", "pipe", "ignore"] })) as {
      errors: { code: string; message: string; path: string; statement?: string }[];
    };

  it("takes the weather's skies, which were not on the old list", () => {
    const skies = ["cloud", "cloud-sun", "cloud-moon", "cloud-fog", "cloud-drizzle", "cloud-lightning", "snowflake"];
    const program = ["root = Reply([" + skies.map((_, i) => `s${i}`).join(", ") + "])", ...skies.map((icon, i) => `s${i} = Hero("${icon}", "Hoy")`)].join("\n");
    expect(read(program).errors).toEqual([]);
  });

  it("names an icon Lucide does not have, and the send arrow leading a row", () => {
    const { errors } = read('root = Reply([a, b])\na = Hero("nube-rara", "Hoy")\nb = Row("Mañana", null, null, null, null, null, "arrow-up")');
    expect(errors.map((e) => [e.code, e.path, e.statement])).toEqual([["type-mismatch", "/icon", "a"], ["type-mismatch", "/icon", "b"]]);
    expect(errors[0]!.message).toContain("nube-rara");
  });
});
