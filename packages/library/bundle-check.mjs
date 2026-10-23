// Bundles the screen reader (src/check.ts) and the patch merger (src/merge.ts) into generated/check/, one small folder that only needs Node to run. The backend
// uses it to ask the model to correct a screen that has faults, so it ships in the container without the pnpm workspace.
// It borrows the bundler that Vite already brings, so it adds no dependency.
import { createRequire } from "node:module";

// vitest brings vite, and vite brings rolldown: follow the chain from here.
const viteRequire = createRequire(createRequire(import.meta.resolve("vitest")).resolve("vite"));
const { rolldown } = await import(viteRequire.resolve("rolldown"));
const bundle = await rolldown({ input: { check: "src/check.ts", merge: "src/merge.ts" }, platform: "node" });
await bundle.write({ dir: "generated/check", format: "esm" });
console.log("wrote generated/check/");
