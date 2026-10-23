import { createParser } from "@openuidev/lang-core";
import { compareRow, isIcon } from "@medra/contract";
import { medraLibrary } from "./library.ts";

// Reads a screen with OpenUI's own reference reader and prints what it found wrong, as JSON.
// Input on stdin: the program text. Output: { errors: [{ code, component, message, path, statement, severity? }], unresolved: [...], sandboxes: [{ html, tools }],
// tree, state }. The sandboxes are the free-form parts the screen carries, so the backend can check their HTML
// (services/src/medra/apps/sandbox.py). tree is the screen as the reader resolved it (elements with their props) and state
// the $variables with their first values, so the backend can draw an approximation of it (services/src/medra/maker/render.py).
// unbarred names the comparison rows whose values all start with a number but are drawn as words, which the visual eval flags.
// opens lists the pages the screen can open (@Open, with the literal values of its arguments), and openable counts the things
// it shows that could have one (a row, a photo or a carousel card with a picture of a thing), so the visual eval can flag a
// screen full of things to open that opens none, and the backend can prefetch the first pages.
const parser = createParser(medraLibrary().toJSONSchema());
let text = "";
for await (const chunk of process.stdin) text += chunk;
const parsed = parser.parse(text);
const sandboxes: { html: unknown; tools: unknown }[] = [];
const unbarred: string[] = [];
const opens: { title: unknown; what: unknown; context?: unknown }[] = [];
let openable = 0;
// The value of a literal argument as the reader keeps it (`{k: "Str", v}`), or null for one known only at runtime.
type Ast = { k?: string; v?: unknown; entries?: [string, Ast][]; els?: Ast[]; name?: string; args?: Ast[]; mappedProps?: Record<string, Ast> };
const literal = (a: Ast | undefined): unknown => {
  if (!a || typeof a !== "object") return null;
  if (a.k === "Str" || a.k === "Num" || a.k === "Bool") return a.v;
  if (a.k === "Obj") return Object.fromEntries((a.entries ?? []).map(([k, v]) => [k, literal(v)]));
  if (a.k === "Arr") return (a.els ?? []).map(literal);
  return null;
};
const pictured = (x: Record<string, unknown> | undefined) => !!x && (typeof x.find === "string" || typeof x.image === "string");
const action = (a: unknown): void => {
  const node = a as Ast;
  if (!node || typeof node !== "object") return;
  if (node.k === "Comp" && node.name === "Open") {
    const m = node.mappedProps ?? {};
    opens.push({ title: literal(m.title ?? node.args?.[0]), what: literal(m.what ?? node.args?.[1]), context: literal(m.context ?? node.args?.[2]) ?? undefined });
  } else if (node.k === "Comp" && node.name === "Action") (node.args ?? []).forEach((x) => (x as Ast).k === "Arr" ? ((x as Ast).els ?? []).forEach(action) : action(x));
};
const STARTS_WITH_NUMBER = /^[~≈<>±€$£\s]*[-−+]?\d/;
type Row = { label?: unknown; values?: unknown; best?: number; better?: "more" | "less" };
// An icon is any Lucide icon (packages/contract/src/lucide.ts). The JSON schema the reader is built from says only
// "string", so the names are checked here and named as the reader names a value outside a field's list (type-mismatch,
// with the field's path), so the backend mends them the same way (services/src/medra/mend.py): an icon Lucide does not have,
// or the send arrow leading a row or a card. A placeholder ({{data.x}}) is filled later and is not judged.
const iconErrors: { code: string; component: string; message: string; path: string; statement?: string }[] = [];
const LEADS = new Set(["Row", "Carousel"]);
const icons = (value: unknown, component: string, statement: string | undefined, path: string, leads: boolean): void => {
  if (Array.isArray(value)) return value.forEach((v, i) => icons(v, component, statement, `${path}/${i}`, leads));
  if (!value || typeof value !== "object" || (value as { type?: string }).type === "element") return;
  for (const [key, v] of Object.entries(value as Record<string, unknown>)) {
    if (key === "icon" && typeof v === "string" && v && !v.includes("{{")) {
      const where = `${path}/icon`;
      if (!isIcon(v)) iconErrors.push({ code: "type-mismatch", component, message: `field "${where}" expects a Lucide icon name (lucide.dev/icons, such as cloud-sun) but got "${v}"`, path: where, statement });
      else if (leads && v === "arrow-up") iconErrors.push({ code: "type-mismatch", component, message: `field "${where}" cannot be arrow-up, the send arrow; trending-up says rising`, path: where, statement });
    } else if (typeof v === "object") icons(v, component, statement, `${path}/${key}`, leads);
  }
};
const walk = (node: unknown): void => {
  if (Array.isArray(node)) return node.forEach(walk);
  if (!node || typeof node !== "object") return;
  const n = node as { type?: string; typeName?: string; props?: Record<string, unknown> };
  if (n.type === "element" && n.typeName) icons(n.props ?? {}, n.typeName, (n as { statementId?: string }).statementId, "", LEADS.has(n.typeName));
  if (n.type === "element" && n.typeName === "Sandbox") sandboxes.push({ html: n.props?.html ?? "", tools: n.props?.tools ?? [] });
  if (n.type === "element") {
    const p = n.props ?? {};
    action(p.action);
    if ((n.typeName === "Row" && pictured(p)) || n.typeName === "Photo") openable++;
    if (n.typeName === "Carousel" && Array.isArray(p.items) && p.variant !== "steps")
      for (const item of p.items as Record<string, unknown>[]) {
        if (pictured(item)) openable++;
        action(item?.action);
      }
  }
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
    errors: [...meta.errors.map((e) => ({ code: e.code, component: e.component, message: e.message, path: e.path, statement: e.statementId, ...(e.severity ? { severity: e.severity } : {}) })), ...iconErrors.map((e) => (e.statement ? e : { ...e, statement: undefined }))],
    unresolved: meta.unresolved,
    sandboxes,
    unbarred,
    opens,
    openable,
    tree: parsed.root ?? null,
    state: parsed.stateDeclarations ?? {},
  }),
);
