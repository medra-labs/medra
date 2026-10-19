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
  }

  function receive(raw) {
    var msg;
    try { msg = typeof raw === "string" ? JSON.parse(raw) : raw; } catch (e) { return; }
    if (!msg || typeof msg !== "object") return;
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
    } else waiting.reject(new Error(msg.error || "refused"));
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
    add: function (values) { return tools.call("app_data", { action: "add", values: values || {} }); },
    undo: function () { return tools.call("app_data", { action: "undo" }); },
    setParams: function (params) { return tools.call("app_data", { action: "params", params: params || {} }); },
    setReminder: function (reminder) { return tools.call("app_data", { action: "reminder", reminder: reminder || {} }); },
    /** A GET through the server's network tool, for a source that needs its key or does not let a page read it. Granted per host. */
    fetch: function (url) { return tools.call("net_fetch", { url: String(url) }); },
    /** A $variable of the screen the part sits in. set() changes the native pieces that read it. */
    get: function (name) { return context && context.vars ? context.vars[name] : undefined; },
    set: function (name, value) { return send("set", { name: name, value: value }); },
    /** A short vibration: "tick", "success" or "heavy". The system's settings apply. */
    haptic: function (kind) { return send("haptic", kind || "tick"); },
    /** The bell at the end of a session, as the ringer allows. */
    bell: function () { return send("bell"); },
    /** Keeps the screen on while a session runs. */
    keepAwake: function (on) { return send("awake", !!on); },
    /**
     * The picture of a thing, found by what it shows ("Kakashi Hatake anime", "Dune Frank Herbert cover"): resolves with
     * an address an <img> can show (a data: address, so no host has to be allowed), or null when nothing was found.
     * ratio is "wide", "square" or "cover". An element with data-find="..." gets its picture by itself.
     */
    image: function (find, ratio) { return send("image", { find: String(find || ""), ratio: ratio || null }).then(function (v) { return v || null; }, function () { return null; }); },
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
    if (root.hasAttribute && root.hasAttribute("data-find")) fill(root);
    Array.prototype.forEach.call(root.querySelectorAll("[data-find]"), fill);
  }
  function watch() {
    scan(document.documentElement);
    if (window.MutationObserver) new MutationObserver(function (records) {
      records.forEach(function (r) {
        if (r.type === "attributes") { r.target.__medraFind = false; fill(r.target); }
        else Array.prototype.forEach.call(r.addedNodes, scan);
      });
    }).observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ["data-find"] });
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", watch);
  else watch();

  send("hello").then(function (c) { if (c) { apply(c); resolveReady(c); } }, function () {});
})();
