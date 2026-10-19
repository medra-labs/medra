import { createParser } from "@openuidev/lang-core";
import { medraLibrary } from "./library.ts";

// Reads a screen with OpenUI's own reference reader and prints what it found wrong, as JSON.
// Input on stdin: the program text. Output: { errors: [{ code, component, message }], unresolved: [...], sandboxes: [{ html, tools }],
// tree, state }. The sandboxes are the free-form parts the screen carries, so the backend can check their HTML
// (services/src/medra/apps/sandbox.py). tree is the screen as the reader resolved it (elements with their props) and state
// the $variables with their first values, so the backend can draw an approximation of it (services/src/medra/maker/render.py).
const parser = createParser(medraLibrary().toJSONSchema());
let text = "";
for await (const chunk of process.stdin) text += chunk;
const parsed = parser.parse(text);
const sandboxes: { html: unknown; tools: unknown }[] = [];
const walk = (node: unknown): void => {
  if (Array.isArray(node)) return node.forEach(walk);
  if (!node || typeof node !== "object") return;
  const n = node as { type?: string; typeName?: string; props?: Record<string, unknown> };
  if (n.type === "element" && n.typeName === "Sandbox") sandboxes.push({ html: n.props?.html ?? "", tools: n.props?.tools ?? [] });
  Object.values(n.props ?? {}).forEach(walk);
};
walk(parsed.root);
const { meta } = parsed;
console.log(
  JSON.stringify({
    errors: meta.errors.map((e) => ({ code: e.code, component: e.component, message: e.message })),
    unresolved: meta.unresolved,
    sandboxes,
    tree: parsed.root ?? null,
    state: parsed.stateDeclarations ?? {},
  }),
);
