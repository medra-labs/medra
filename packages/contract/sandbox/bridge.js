// window.medra: the only way a free-form part talks to Medra (docs/SANDBOX.md). The host puts this script before the
// part's own HTML. On Android the host object is MedraHost (a WebView bridge); on the web the part is in an iframe
// and talks to its parent with postMessage. Every call is a message with an id; the host answers with the same id.
(function () {
  "use strict";
  var pending = {};
  var next = 1;
  var listeners = [];
  var context = null;
  var resolveReady;
  var ready = new Promise(function (r) { resolveReady = r; });
  // What the part answers to the system's back (medra.onBack), the words of a button that goes back or cancels, and what
  // the person has typed in the part's fields, kept by the host with the app (see "Back and drafts" below).
  var backs = [];
  var backWords = [];
  var drafts = {};
  // The fields whose words are kept as a draft: what a person types, never a password, a file or a tick.
  var KEPT = /^(input|textarea|select)$/i;
  var SKIPPED = /^(hidden|password|file|submit|button|reset|image|checkbox|radio)$/i;

  function send(op, args) {
    var id = next++;
    var msg = JSON.stringify({ id: id, op: op, args: args === undefined ? null : args });
    return new Promise(function (resolve, reject) {
      pending[id] = { resolve: resolve, reject: reject };
      if (window.MedraHost && typeof window.MedraHost.post === "function") window.MedraHost.post(msg);
      else if (window.parent && window.parent !== window) window.parent.postMessage(msg, "*");
      else reject(new Error("no host"));
    });
  }

  function apply(next) {
    context = next;
    document.documentElement.setAttribute("data-theme", next.theme === "dark" ? "dark" : "light");
    document.documentElement.setAttribute("data-motion", next.reducedMotion ? "reduced" : "full");
    if (next.lang) document.documentElement.lang = next.lang;
    // What of the screen the page's frame covers (the status bar, the three buttons, the floating face and "…"), in CSS
    // pixels, so a part that is the whole screen draws its background under them and keeps its content clear.
    var style = document.documentElement.style;
    if (style && typeof style.setProperty === "function") {
      var inset = next.insets || {};
      [["top", "--medra-inset-top"], ["bottom", "--medra-inset-bottom"], ["controlsStart", "--medra-controls-start"], ["controlsEnd", "--medra-controls-end"], ["controlsHeight", "--medra-controls-height"]].forEach(function (pair) {
        var v = Number(inset[pair[0]]);
        style.setProperty(pair[1], (isFinite(v) && v > 0 ? v : 0) + "px");
      });
    }
    if (Array.isArray(next.backWords)) backWords = next.backWords.map(function (w) { return String(w).trim().toLowerCase(); });
  }

  function receive(raw) {
    var msg;
    try { msg = typeof raw === "string" ? JSON.parse(raw) : raw; } catch (e) { return; }
    if (!msg || typeof msg !== "object") return;
    if (msg.event === "drafts") {
      drafts = msg.drafts && typeof msg.drafts === "object" ? msg.drafts : {};
      restore(document);
      return;
    }
    if (msg.event === "context") {
      var first = context === null;
      apply(msg.context);
      if (first) resolveReady(context);
      else listeners.forEach(function (cb) { try { cb(context); } catch (e) { console.error(e); } });
      return;
    }
    var waiting = pending[msg.id];
    if (!waiting) return;
    delete pending[msg.id];
    if (msg.ok) {
      if (msg.context) apply(msg.context);
      waiting.resolve(msg.context || msg.value);
    } else {
      // A capability's refusal says why in error.code (denied, unavailable, cancelled, invalid, failed).
      var error = new Error(msg.error || "refused");
      if (msg.code) error.code = msg.code;
      waiting.reject(error);
    }
  }

  window.__medraReceive = receive;
  window.addEventListener("message", function (e) { if (e.source === window.parent) receive(e.data); });

  // Everything a part can do outside its frame is a tool from the one registry agents use too (docs/SANDBOX.md). The
  // app's own data (app_data) is granted to it; the network (net_fetch, granted per host) and anything else it declared
  // in its Sandbox's tools is asked of the person the first time. A tool's answer resolves the call; a refusal rejects it.
  var tools = Object.freeze({
    /** The tools this part may use, each { name, title, effect, permission }. */
    list: function () { return send("tools"); },
    /** Runs a tool. Resolves with its answer (text, or the new context for the app's own data). */
    call: function (name, args) { return send("tool", { name: name, args: args || {} }); },
  });

  // What the phone does with a small model of its own, each declared as cap:<id> and allowed by the person per app
  // (services/skills/app-maker/references/bridge.md). Every one is a "cap" call; a refusal rejects with error.code.
  function capability(id, args) { return send("cap", { id: id, args: args || {} }); }

  // The person's routines, each declared as routine:<agent>/<id> and allowed by the person per app (docs/PLATFORM.md,
  // "Apps"). The server answers with JSON text; anything else is why the call did not go, and rejects as failed.
  function parsed(value) {
    if (value && typeof value === "object") return value;
    var found;
    try { found = JSON.parse(String(value)); } catch (e) { found = null; }
    if (found && typeof found === "object") return found;
    var error = new Error(String(value || "failed"));
    error.code = "failed";
    throw error;
  }
  var routines = Object.freeze({
    /** Runs the routine now, as a tap would: { run, outcome, reason?, summary?, did?, failed? }. outcome is running while it goes on. */
    run: function (id) { return tools.call("routine_run", { routine: String(id) }).then(parsed); },
    /** How it went lately: { routine: { name, paused }, next: { at, epoch } | null, runs: [{ run, by, outcome, ... }] }. */
    runs: function (id) { return tools.call("routine_runs", { routine: String(id) }).then(parsed); },
  });

  // ready works as a promise (medra.ready.then(...)) and as a call (medra.ready().then(...), await medra.ready()).
  function readyBoth() { return ready; }
  readyBoth.then = function (a, b) { return ready.then(a, b); };
  readyBoth.catch = function (b) { return ready.catch(b); };

  var medra = {
    /** Resolves with the context: { app, params, data: { summary, entries }, words, vars, reminder, grants, theme, reducedMotion, sound, locale, lang }. */
    ready: readyBoth,
    get context() { return context; },
    /** Called with the new context whenever the data, the screen's variables or the theme change. */
    on: function (event, cb) { if (event === "change") listeners.push(cb); },
    tools: tools,
    /** Shorthands for the app's own tools. */
    // A save ends the draft: what was typed is in the app now.
    add: function (values) { return tools.call("app_data", { action: "add", values: values || {} }).then(function (v) { forget(); return v; }); },
    undo: function () { return tools.call("app_data", { action: "undo" }); },
    setParams: function (params) { return tools.call("app_data", { action: "params", params: params || {} }); },
    setReminder: function (reminder) { return tools.call("app_data", { action: "reminder", reminder: reminder || {} }); },
    /** A GET through the server's network tool, for a source that needs its key or does not let a page read it. Granted per host. */
    fetch: function (url) { return tools.call("net_fetch", { url: String(url) }); },
    /** Sends a JSON body to an address through the server's network tool, under the host's write grant (network:<host>:write). opts: { method } (POST, PUT, PATCH or DELETE; POST when left out). */
    send: function (url, body, opts) {
      var args = { url: String(url), method: String((opts && opts.method) || "POST").toUpperCase() };
      if (body !== undefined) args.body = body;
      return tools.call("net_send", args);
    },
    routines: routines,
    /** A $variable of the screen the part sits in. set() changes the native pieces that read it. */
    get: function (name) { return context && context.vars ? context.vars[name] : undefined; },
    set: function (name, value) { return send("set", { name: name, value: value }); },
    /** A short vibration: "tick", "success" or "heavy". The system's settings apply. */
    haptic: function (kind) { return send("haptic", kind || "tick"); },
    /** The bell at the end of a session, as the ringer allows. */
    bell: function () { return send("bell"); },
    /**
     * Opens one of Medra's places from the part: { kind: "chat", text? } the chat over the screen (with text, said at once),
     * { kind: "conversation", id }, { kind: "agent", id } a new conversation with that agent, or { kind: "app", id }. A chat
     * opened from an app's part or widget has its app in context. Refused where the host has nowhere to open it.
     */
    open: function (what) { return send("open", what || {}); },
    /** Keeps the screen on while a session runs. */
    keepAwake: function (on) { return send("awake", !!on); },
    /**
     * The picture of a thing, found by what it shows ("Kakashi Hatake anime", "Dune Frank Herbert cover"): resolves with
     * an address an <img> can show (a data: address, so no host has to be allowed), or null when nothing was found.
     * ratio is "wide", "square" or "cover". An element with data-find="..." gets its picture by itself.
     */
    image: function (find, ratio) { return send("image", { find: String(find || ""), ratio: ratio || null }).then(function (v) { return v || null; }, function () { return null; }); },
    /** The text in a picture: { text, blocks: [{ text, box }] }. image is a data: URL; left out, the phone opens its photo picker. */
    ocr: function (image) { return capability("ocr", image === undefined || image === null ? {} : { image: image }); },
    /** What the person says, as text: { text, alternatives, language }. opts: { language, prompt }. */
    listen: function (opts) { return capability("listen", opts || {}); },
    /** Reads text aloud; resolves { spoken: true } once it finished. opts: { language, rate, pitch }. */
    speak: function (text, opts) { var o = opts || {}; return capability("speak", { text: text, language: o.language, rate: o.rate, pitch: o.pitch }); },
    /** A text in another language: { text, from, to }. opts: { to, from }. */
    translate: function (text, opts) { var o = opts || {}; return capability("translate", { text: text, to: o.to, from: o.from }); },
    /** The system's back while the part is on screen: cb closes what the part has open and returns true, or returns false to let back go on. */
    onBack: function (cb) { if (typeof cb === "function") backs.push(cb); },
  };
  Object.freeze(medra);
  Object.defineProperty(window, "medra", { value: medra, writable: false, configurable: false });

  // data-find: an <img> takes the picture as its source, any other element as its background. Elements added later
  // (a part that builds its cards from data) are filled too. One that finds nothing gets data-find-missing.
  function fill(el) {
    if (!el || el.nodeType !== 1 || !el.hasAttribute("data-find") || el.__medraFind) return;
    el.__medraFind = true;
    medra.image(el.getAttribute("data-find"), el.getAttribute("data-ratio")).then(function (url) {
      if (!url) { el.setAttribute("data-find-missing", ""); return; }
      if (el.tagName === "IMG") el.src = url;
      else { el.style.backgroundImage = 'url("' + url + '")'; if (!el.style.backgroundSize) el.style.backgroundSize = "cover"; if (!el.style.backgroundPosition) el.style.backgroundPosition = "center"; }
      el.setAttribute("data-find-done", "");
    });
  }
  function scan(root) {
    if (!root || !root.querySelectorAll) return;
    restore(root);
    if (root.hasAttribute && root.hasAttribute("data-find")) fill(root);
    Array.prototype.forEach.call(root.querySelectorAll("[data-find]"), fill);
  }
  function watch() {
    scan(document.documentElement);
    if (window.MutationObserver) new MutationObserver(function (records) {
      records.forEach(function (r) {
        if (r.type === "attributes" && r.attributeName === "data-find") { r.target.__medraFind = false; fill(r.target); }
        // A form shown again (a class, a style or open changed) gets back what was typed in it and not saved.
        else if (r.type === "attributes") restore(r.target);
        else Array.prototype.forEach.call(r.addedNodes, scan);
      });
    }).observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ["data-find", "class", "style", "hidden", "open"] });
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", watch);
  else watch();

  // Back and drafts. The system's back first closes what the part has open, as it would in any app: the part's own
  // answer (medra.onBack), then an open <dialog>, then a shown element marked data-back, then a shown button whose words
  // are a way back (context.backWords, in the person's language). Only when none is there does back leave the app.
  // What the person types in a field is kept by the host with the app until a save (medra.add), and put back in the same
  // field when the part is opened again, so leaving a form half done loses nothing.
  function shown(el) { return !!el && typeof el.getClientRects === "function" && el.getClientRects().length > 0; }
  function first(selector, test) {
    var all = document.querySelectorAll(selector);
    for (var i = 0; i < all.length; i++) if (test(all[i])) return all[i];
    return null;
  }
  function back() {
    for (var i = backs.length - 1; i >= 0; i--) {
      try { if (backs[i]() === true) return true; } catch (e) { console.error(e); }
    }
    var dialog = document.querySelector("dialog[open]");
    if (dialog && typeof dialog.close === "function") { dialog.close(); return true; }
    var marked = first("[data-back]", shown);
    if (marked) { marked.click(); return true; }
    var named = first("button, [role=button], a", function (el) {
      var words = (el.getAttribute("aria-label") || el.textContent || "").trim().toLowerCase();
      return words && backWords.indexOf(words) >= 0 && shown(el);
    });
    if (named) { named.click(); return true; }
    return false;
  }
  window.__medraBack = back;

  function kept(el) { return !!el && KEPT.test(el.tagName || "") && !SKIPPED.test(el.type || ""); }
  function keyOf(el) {
    var label = el.id && document.querySelector('label[for="' + el.id + '"]');
    return el.name || el.id || el.getAttribute("aria-label") || el.placeholder || (label && label.textContent.trim()) || "";
  }
  var sending = null;
  function keep() {
    if (sending) clearTimeout(sending);
    sending = setTimeout(function () { sending = null; send("draft", drafts).catch(function () {}); }, 400);
  }
  function forget() {
    drafts = {};
    if (sending) { clearTimeout(sending); sending = null; }
    send("draft", {}).catch(function () {});
  }
  function restore(root) {
    if (!root || !root.querySelectorAll) return;
    var fields = Array.prototype.slice.call(root.querySelectorAll("input, textarea, select"));
    if (kept(root)) fields.unshift(root);
    fields.forEach(function (el) {
      if (!kept(el) || el.value) return;
      var key = keyOf(el);
      if (key && drafts[key]) {
        el.value = drafts[key];
        el.dispatchEvent(new Event("input", { bubbles: true }));
      }
    });
  }
  // A field that is focused while empty takes its draft too, whatever showed it.
  document.addEventListener("focusin", function (e) { if (kept(e.target)) restore(e.target); }, true);
  document.addEventListener("input", function (e) {
    var el = e.target;
    if (!kept(el)) return;
    var key = keyOf(el);
    if (!key || drafts[key] === el.value) return;
    drafts[key] = el.value;
    keep();
  }, true);

  send("hello").then(function (c) { if (c) { apply(c); resolveReady(c); } }, function () {});
})();
