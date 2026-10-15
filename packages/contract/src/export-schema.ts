import { writeFileSync } from "node:fs";
import { z } from "zod";
import { Scenario } from "./scenario.ts";

// The neutral form of the contract. Kotlin and Python clients generate their types from this file.
const out = new URL("../schema/scenario.schema.json", import.meta.url);
writeFileSync(out, JSON.stringify(z.toJSONSchema(Scenario), null, 2) + "\n");
console.log("wrote", out.pathname);
