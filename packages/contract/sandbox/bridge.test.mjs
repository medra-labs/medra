// The bridge's back and drafts (docs/SANDBOX.md, "Back and drafts"), run against a small stand-in of a page's DOM, so the
// same rules hold on the phone's WebView and in the web demo. Run with `node --test sandbox/bridge.test.mjs`.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import vm from "node:vm";

const source = readFileSync(new URL("./bridge.js", import.meta.url), "utf8");
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// A selector of the few shapes the bridge uses: "tag", "[attr]", "tag[attr]", "tag[attr=\"value\"]", comma separated.
function matches(el, selector) {
  return selector.split(",").some((one) => {
    const m = one.trim().match(/^([a-z]*)(?:\[([a-z-]+)(?:="?([^"\]]*)"?)?\])?$/);
    if (!m) throw new Error(`the stand-in cannot read ${one}`);
    const [, tag, attr, value] = m;
    if (tag && el.tagName !== tag.toUpperCase()) return false;
    if (attr && !el.hasAttribute(attr)) return false;
    if (value !== undefined && el.getAttribute(attr) !== value) return false;
    return true;
  });
}

function page() {
  const all = [];
  const listeners = {};
  const posted = [];
  class Element {
    constructor(tag, attrs = {}, text = "") {
      this.tagName = tag.toUpperCase();
      this.attrs = { ...attrs };
      this.textContent = text;
      this.value = attrs.value ?? "";
      this.type = attrs.type ?? "";
      this.name = attrs.name ?? "";
      this.id = attrs.id ?? "";
      this.placeholder = attrs.placeholder ?? "";
      this.shown = !attrs.hidden;
      this.clicks = 0;
      this.children = [];
    }
    getAttribute(n) { return n in this.attrs ? String(this.attrs[n]) : null; }
    hasAttribute(n) { return n in this.attrs; }
    setAttribute(n, v) { this.attrs[n] = v; }
    getClientRects() { return this.shown ? [{}] : []; }
    click() { this.clicks++; }
    close() { delete this.attrs.open; }
    dispatchEvent(e) { e.target = this; (listeners[e.type] || []).forEach((f) => f(e)); return true; }
    querySelectorAll(selector) { return this.children.filter((el) => matches(el, selector)); }
  }
  const document = {
    readyState: "complete",
    documentElement: { style: { props: {}, setProperty(k, v) { this.props[k] = v; } }, setAttribute() {}, hasAttribute: () => false, querySelectorAll: (s) => all.filter((el) => matches(el, s)) },
    querySelector: (s) => all.find((el) => matches(el, s)) ?? null,
    querySelectorAll: (s) => all.filter((el) => matches(el, s)),
    addEventListener: (type, f) => { (listeners[type] ||= []).push(f); },
  };
  class Event { constructor(type) { this.type = type; } }
  const window = { document, Event, setTimeout, clearTimeout, console, Promise, JSON, Array, Object, String, RegExp };
  window.window = window;
  window.addEventListener = () => {};
  window.MedraHost = { post: (m) => posted.push(JSON.parse(m)) };
  const context = vm.createContext(window);
  vm.runInContext(source, context);
  const answer = (id, body) => context.__medraReceive(JSON.stringify({ id, ...body }));
  // The host answers hello with the context: the words of a way back, in the person's language.
  answer(posted.find((m) => m.op === "hello").id, { ok: true, context: { theme: "dark", backWords: ["Cancelar", "Cerrar"] } });
  const add = (tag, attrs, text) => { const el = new Element(tag, attrs, text); all.push(el); return el; };
  const type = (el, value) => { el.value = value; el.dispatchEvent(new Event("input")); };
  return { context, posted, add, type, answer, back: () => context.__medraBack(), medra: context.medra };
}

test("what the page covers of a full-screen part reaches it as CSS variables, 0 when nothing is covered", () => {
  const p = page();
  const props = p.context.document.documentElement.style.props;
  assert.equal(props["--medra-inset-top"], "0px");
  assert.equal(props["--medra-controls-end"], "0px");
  p.context.__medraReceive(JSON.stringify({ event: "context", context: { theme: "dark", insets: { top: 32, bottom: 72.5, controlsEnd: 104, controlsHeight: 56, controlsStart: -3 } } }));
  assert.equal(props["--medra-inset-top"], "32px");
  assert.equal(props["--medra-inset-bottom"], "72.5px");
  assert.equal(props["--medra-controls-end"], "104px");
  assert.equal(props["--medra-controls-height"], "56px");
  assert.equal(props["--medra-controls-start"], "0px");
});

test("back with nothing open lets the system go back", () => {
  const p = page();
  p.add("button", {}, "Guardar");
  assert.equal(p.back(), false);
});

test("back closes the part's form through its own way back, never a hidden one", () => {
  const p = page();
  const hidden = p.add("button", { hidden: true }, "Cancelar");
  const cancel = p.add("button", {}, "  Cancelar ");
  assert.equal(p.back(), true);
  assert.equal(cancel.clicks, 1);
  assert.equal(hidden.clicks, 0);
});

test("the part's own answer comes first, then an open dialog, then what is marked as the way back", () => {
  const p = page();
  const cancel = p.add("button", {}, "Cancelar");
  const marked = p.add("div", { "data-back": "" });
  const dialog = p.add("dialog", { open: "" });
  assert.equal(p.back(), true);
  assert.equal(dialog.hasAttribute("open"), false);
  assert.equal(p.back(), true);
  assert.equal(marked.clicks, 1);
  let asked = 0;
  p.medra.onBack(() => { asked++; return true; });
  assert.equal(p.back(), true);
  assert.equal(asked, 1);
  assert.equal(cancel.clicks, 0);
});

test("what is typed is kept, put back in the same field when the form opens again, and let go on a save", async () => {
  const p = page();
  const title = p.add("input", { name: "titulo" });
  p.add("input", { type: "password", name: "secret" });
  p.type(title, "Perfect Days");
  await sleep(500);
  const kept = p.posted.filter((m) => m.op === "draft").at(-1);
  assert.deepEqual(kept.args, { titulo: "Perfect Days" });
  // The part is opened again (the person left the app): the host hands the draft back, and the empty field takes it.
  const again = page();
  const field = again.add("input", { name: "titulo" });
  again.context.__medraReceive(JSON.stringify({ event: "drafts", drafts: kept.args }));
  assert.equal(field.value, "Perfect Days");
  // A field the person already filled is left as it is.
  const filled = page();
  const own = filled.add("input", { name: "titulo", value: "Otra" });
  filled.context.__medraReceive(JSON.stringify({ event: "drafts", drafts: kept.args }));
  assert.equal(own.value, "Otra");
  // The part's own Cancel emptied the field and its form is shown again: the field takes the draft when it is focused.
  field.value = "";
  field.dispatchEvent(new again.context.Event("focusin"));
  assert.equal(field.value, "Perfect Days");
  // Saved: the draft goes.
  const saving = again.medra.add({ titulo: "Perfect Days" });
  const call = again.posted.find((m) => m.op === "tool");
  again.answer(call.id, { ok: true, value: "ok" });
  await saving;
  assert.deepEqual(again.posted.filter((m) => m.op === "draft").at(-1).args, {});
});

test("every capability goes to the host as one cap call, and a refusal rejects with its code", async () => {
  const p = page();
  const table = [
    [() => p.medra.ocr(), { id: "ocr", args: {} }, "denied"],
    [() => p.medra.ocr("data:image/png;base64,AAAA"), { id: "ocr", args: { image: "data:image/png;base64,AAAA" } }, "invalid"],
    [() => p.medra.speak("Hola", { rate: 1.2 }), { id: "speak", args: { text: "Hola", rate: 1.2 } }, "cancelled"],
    [() => p.medra.listen({ language: "es-ES" }), { id: "listen", args: { language: "es-ES" } }, "unavailable"],
    [() => p.medra.translate("Hola", { to: "en" }), { id: "translate", args: { text: "Hola", to: "en" } }, "failed"],
  ];
  for (const [call, sent, code] of table) {
    const promise = call();
    const msg = p.posted.at(-1);
    assert.equal(msg.op, "cap");
    assert.deepEqual(msg.args, sent);
    p.answer(msg.id, { ok: false, code, error: "why" });
    await assert.rejects(promise, (e) => e.code === code && e.message === "why");
  }
  // Allowed: the call resolves with what the phone gave back.
  const reading = p.medra.ocr();
  p.answer(p.posted.at(-1).id, { ok: true, value: { text: "Pan 1,20", blocks: [] } });
  assert.deepEqual(await reading, { text: "Pan 1,20", blocks: [] });
});

test("a routine is run and read through its tools, and medra.send goes to net_send with a method", async () => {
  const p = page();
  const table = [
    [() => p.medra.routines.run("general/a1b2"), { name: "routine_run", args: { routine: "general/a1b2" } }],
    [() => p.medra.routines.runs("general/a1b2"), { name: "routine_runs", args: { routine: "general/a1b2" } }],
    [() => p.medra.send("https://ha.example/api/services/light/turn_on", { entity_id: "light.x" }), { name: "net_send", args: { url: "https://ha.example/api/services/light/turn_on", method: "POST", body: { entity_id: "light.x" } } }],
    [() => p.medra.send("https://ha.example/api/x", undefined, { method: "delete" }), { name: "net_send", args: { url: "https://ha.example/api/x", method: "DELETE" } }],
  ];
  for (const [call, sent] of table) {
    const promise = call();
    const msg = p.posted.at(-1);
    assert.equal(msg.op, "tool");
    assert.deepEqual(msg.args, sent);
    p.answer(msg.id, { ok: true, value: JSON.stringify({ run: "k1", outcome: "done" }) });
    const got = await promise;
    if (sent.name.startsWith("routine")) assert.deepEqual({ ...got }, { run: "k1", outcome: "done" });
    else assert.equal(got, '{"run":"k1","outcome":"done"}');
  }
  // A routine's answer that is not JSON is why it did not go: it rejects as failed. A refusal rejects as before.
  const missing = p.medra.routines.run("general/nope");
  p.answer(p.posted.at(-1).id, { ok: true, value: "There is no routine general/nope." });
  await assert.rejects(missing, (e) => e.code === "failed" && e.message === "There is no routine general/nope.");
  const refused = p.medra.routines.run("general/a1b2");
  p.answer(p.posted.at(-1).id, { ok: false, error: "the person did not allow it" });
  await assert.rejects(refused, (e) => e.message === "the person did not allow it");
});
