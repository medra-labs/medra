import { createParser } from "@openuidev/lang-core";
import { compareRow } from "@medra/contract";
import { medraLibrary } from "./library.ts";

// Reads a screen with OpenUI's own reference reader and prints what it found wrong, as JSON.
// Input on stdin: the program text. Output: { errors: [{ code, component, message }], unresolved: [...], sandboxes: [{ html, tools }],
// tree, state }. The sandboxes are the free-form parts the screen carries, so the backend can check their HTML
// (services/src/medra/apps/sandbox.py). tree is the screen as the reader resolved it (elements with their props) and state
// the $variables with their first values, so the backend can draw an approximation of it (services/src/medra/maker/render.py).
// unbarred names the comparison rows whose values all start with a number but are drawn as words, which the visual eval flags.
const parser = createParser(medraLibrary().toJSONSchema());
let text = "";
for await (const chunk of process.stdin) text += chunk;
const parsed = parser.parse(text);
const sandboxes: { html: unknown; tools: unknown }[] = [];
const unbarred: string[] = [];
const STARTS_WITH_NUMBER = /^[~≈<>±€$£\s]*[-−+]?\d/;
type Row = { label?: unknown; values?: unknown; best?: number; better?: "more" | "less" };
const walk = (node: unknown): void => {
  if (Array.isArray(node)) return node.forEach(walk);
  if (!node || typeof node !== "object") return;
  const n = node as { type?: string; typeName?: string; props?: Record<string, unknown> };
  if (n.type === "element" && n.typeName === "Sandbox") sandboxes.push({ html: n.props?.html ?? "", tools: n.props?.tools ?? [] });
  if (n.type === "element" && n.typeName === "Compare" && Array.isArray(n.props?.rows))
    for (const r of n.props.rows as Row[]) {
      const values = Array.isArray(r?.values) ? r.values.map(String) : [];
      if (values.length > 1 && values.every((v) => STARTS_WITH_NUMBER.test(v)) && !compareRow({ ...r, values })) unbarred.push(String(r.label ?? ""));
    }
  Object.values(n.props ?? {}).forEach(walk);
};
walk(parsed.root);
const { meta } = parsed;
console.log(
  JSON.stringify({
    errors: meta.errors.map((e) => ({ code: e.code, component: e.component, message: e.message })),
    unresolved: meta.unresolved,
    sandboxes,
    unbarred,
    tree: parsed.root ?? null,
    state: parsed.stateDeclarations ?? {},
  }),
);
