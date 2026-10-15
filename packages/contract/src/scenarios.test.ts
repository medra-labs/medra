import { readdirSync, readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { Scenario, checkScenario } from "./index.ts";

const dir = new URL("../scenarios/", import.meta.url);
const files = readdirSync(dir).filter((f) => f.endsWith(".json"));

describe("scenarios", () => {
  it("has at least one scenario", () => {
    expect(files.length).toBeGreaterThan(0);
  });

  for (const file of files) {
    describe(file, () => {
      const raw = JSON.parse(readFileSync(new URL(file, dir), "utf8"));

      it("matches the schema", () => {
        const result = Scenario.safeParse(raw);
        expect(result.success ? [] : result.error.issues).toEqual([]);
      });

      it("has no broken jumps or repeated ids", () => {
        expect(checkScenario(Scenario.parse(raw))).toEqual([]);
      });
    });
  }
});
