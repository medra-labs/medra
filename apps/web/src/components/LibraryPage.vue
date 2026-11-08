<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from "vue";
import { Check, Copy, Search, X } from "@lucide/vue";
import index from "@medra/contract/library/index.json";
import { icons } from "../icons";
import { lang } from "../i18n";
import LibraryPhone from "./LibraryPhone.vue";
import LibraryResult from "./LibraryResult.vue";

// The library of what Medra can add (docs/plans/library.md), read from the same index the agent reads. It is not linked from
// the landing: it is reached at #biblioteca while the web is not published.
onMounted(() => {
  document.body.style.overflow = "auto";
  document.body.style.overflowX = "clip"; // the header band is as wide as the window
  document.documentElement.style.scrollbarGutter = "stable"; // a short list must not lose the scrollbar and widen the tiles
  scrollTo({ top: 0, behavior: "instant" });
});
onUnmounted(() => {
  document.body.style.overflow = "";
  document.documentElement.style.scrollbarGutter = "";
});

type Entry = (typeof index)["entries"][number];

const copy = {
  es: {
    title: "Biblioteca",
    lead: "Lo que Medra puede añadir a tu móvil. Cada cosa se hace con lo que tú nombras y se queda en tu servidor.",
    search: "Buscar",
    unlocks: "Qué te da",
    slots: "Eliges",
    needs: "Necesita",
    empty: "Nada con esa palabra.",
    showAll: "Ver todo",
    close: "Cerrar",
    reads: "Lee",
    copied: "Copiado",
    copy: "Copiar",
    copyRequest: "Copiar petición",
    copyPrompt: "Copiar prompt",
    kinds: { all: "Todo", app: "Apps", widget: "Widgets", prompt: "Prompts" },
    count: (n: number) => (n === 1 ? "1 cosa" : `${n} cosas`),
  },
  en: {
    title: "Library",
    lead: "What Medra can add to your phone. Each one is made from what you name and stays on your server.",
    search: "Search",
    unlocks: "What you get",
    slots: "You choose",
    needs: "Needs",
    empty: "Nothing with that word.",
    showAll: "Show all",
    close: "Close",
    reads: "Reads",
    copied: "Copied",
    copy: "Copy",
    copyRequest: "Copy request",
    copyPrompt: "Copy prompt",
    kinds: { all: "All", app: "Apps", widget: "Widgets", prompt: "Prompts" },
    count: (n: number) => (n === 1 ? "1 thing" : `${n} things`),
  },
};
const c = computed(() => copy[lang.value]);

const query = ref("");
const openId = ref("");
const current = computed(() => index.entries.find((e) => e.id === openId.value));
const askFor = (e: Entry) => ((e as { prompt?: Record<string, string> }).prompt?.[lang.value]) || (lang.value === "es" ? `Hazme: ${nameOf(e).toLowerCase()}` : `Make me: ${nameOf(e).toLowerCase()}`);
const copied = ref(false);
const copyText = async (text: string) => {
  await navigator.clipboard?.writeText(text).catch(() => {});
  copied.value = true;
  setTimeout(() => (copied.value = false), 1600);
};

// The sheet opens in the centre with a short fade and a small rise; closing is the same, shorter.
type Box = { left: number; top: number; width: number; height: number; radius: number };
const box = ref<Box>({ left: 0, top: 0, width: 0, height: 0, radius: 32 });
const live = ref(false);
const final = (): Box => {
  const narrow = innerWidth <= 720;
  const width = Math.min(900, innerWidth - 40);
  const height = narrow ? Math.min(innerHeight - 40, 760) : 520;
  return { left: (innerWidth - width) / 2, top: (innerHeight - height) / 2, width, height, radius: 32 };
};
let opener: HTMLElement | null = null;
const openSheet = async (id: string) => {
  opener = document.activeElement as HTMLElement | null;
  box.value = final();
  live.value = false;
  openId.value = id;
  document.body.style.overflow = "hidden";
  await nextTick();
  requestAnimationFrame(() => {
    live.value = true;
    (document.querySelector(".sheet") as HTMLElement | null)?.focus({ preventScroll: true });
  });
};
const closeSheet = () => {
  if (!openId.value || !live.value) return;
  live.value = false;
  setTimeout(() => {
    openId.value = "";
    document.body.style.overflow = "auto";
    document.body.style.overflowX = "clip"; // setting overflow resets it, and the header band is as wide as the window
    opener?.focus({ preventScroll: true });
  }, 200);
};
const onKey = (ev: KeyboardEvent) => ev.key === "Escape" && closeSheet();
onMounted(() => addEventListener("keydown", onKey));
onUnmounted(() => removeEventListener("keydown", onKey));
const hues = [265, 200, 150, 25, 330, 80, 230, 10];
// A tile keeps its colour whichever filter is on, so changing the filter moves tiles and never repaints them.
const hueOf = (e: Entry) => hues[index.entries.indexOf(e) % hues.length];
const nameOf = (e: Entry) => (e.name as Record<string, string>)[lang.value] ?? e.name.en;
type Kind = "all" | "app" | "widget" | "prompt";
const kind = ref<Kind>("all"); // what the selector says
const listKind = ref<Kind>("all"); // what the grid shows: it follows after the old tiles have faded
const out = ref(false);
const wave = ref(false);
const still = () => matchMedia("(prefers-reduced-motion: reduce)").matches;
let fading = 0;
// elastic-ui: what leaves fades where it stands, all at once; what arrives comes into focus where it lands, one after another.
const setKind = (k: Kind) => {
  if (k === kind.value) return;
  kind.value = k;
  clearTimeout(fading);
  if (still()) { listKind.value = k; return; }
  wave.value = false;
  out.value = true;
  fading = window.setTimeout(() => {
    listKind.value = k;
    out.value = false;
    wave.value = true;
    fading = window.setTimeout(() => (wave.value = false), 900);
  }, 150);
};
const kindList: Kind[] = ["all", "app", "widget", "prompt"];
const matches = (e: Entry, words: string[]) => {
  const text = [...Object.values(e.name), e.summary, ...e.unlocks, ...e.fits].join(" ").toLowerCase();
  return words.every((w) => text.includes(w));
};
const words = computed(() => query.value.toLowerCase().split(/\s+/).filter(Boolean));
const counts = computed(() => {
  const found = index.entries.filter((e) => matches(e, words.value));
  return { all: found.length, app: found.filter((e) => e.kind === "app").length, widget: found.filter((e) => e.kind === "widget").length, prompt: found.filter((e) => e.kind === "prompt").length } as Record<Kind, number>;
});
const onKinds = (ev: KeyboardEvent) => {
  const step = ev.key === "ArrowRight" ? 1 : ev.key === "ArrowLeft" ? -1 : 0;
  if (!step) return;
  ev.preventDefault();
  setKind(kindList[(kindList.indexOf(kind.value) + step + kindList.length) % kindList.length]);
  (ev.currentTarget as HTMLElement).querySelector<HTMLElement>("[aria-checked=true]")?.focus();
};
const shown = computed(() => {
  const pool = listKind.value === "all" ? index.entries : index.entries.filter((e) => e.kind === listKind.value);
  return words.value.length ? pool.filter((e) => matches(e, words.value)) : pool;
});
</script>

<template>
  <div class="library">
    <section class="intro">
      <h1>{{ c.title }}</h1>
      <p>{{ c.lead }}</p>
      <div class="bar">
      <label class="find">
        <Search :size="18" />
        <input v-model="query" type="search" :placeholder="c.search" :aria-label="c.search" />
        <span class="n">{{ c.count(shown.length) }}</span>
      </label>
      <div class="kinds" role="radiogroup" :aria-label="c.title" :style="{ '--i': kindList.indexOf(kind) }" @keydown="onKinds">
        <i class="thumb" aria-hidden="true" />
        <button v-for="k in kindList" :key="k" type="button" role="radio" :aria-checked="kind === k" :tabindex="kind === k ? 0 : -1" :class="{ on: kind === k }" @click="setKind(k)">
          {{ c.kinds[k] }}<span class="cnt">{{ counts[k] }}</span>
        </button>
      </div>
      </div>
    </section>

    <p v-if="!shown.length" class="empty">{{ c.empty }} <button v-if="kind !== 'all'" type="button" class="again" @click="setKind('all')">{{ c.showAll }}</button></p>
    <ul v-else class="grid" :class="{ out, wave }">
      <li v-for="(e, i) in shown" :key="e.id" class="piece" :class="{ wide: e.kind === 'prompt' }" :style="{ '--pv': `oklch(0.7 0.14 ${hueOf(e)})`, '--n': Math.min(i, 7) }">
        <button class="stage" type="button" @click="openSheet(e.id)">
          <LibraryResult v-if="e.kind === 'prompt'" :id="e.id" class="flowart" />
          <LibraryPhone v-else :id="e.id" class="shot" />
        </button>
        <div class="meta">
          <span class="ic"><component :is="icons[e.icon]" :size="16" /></span>
          <h2>{{ nameOf(e) }}</h2>
        </div>
        <p class="sum">{{ e.summary }}</p>
      </li>
    </ul>

    <div v-if="current" class="veil" :class="{ on: live }" @click.self="closeSheet">
      <section
        class="sheet" tabindex="-1" :class="{ live }" role="dialog" aria-modal="true" :aria-label="nameOf(current)"
        :style="{ left: box.left + 'px', top: box.top + 'px', width: box.width + 'px', height: box.height + 'px', borderRadius: box.radius + 'px' }"
      >
        <div class="inner" :style="{ width: box.width + 'px', height: box.height + 'px' }">
          <div class="art" :style="{ '--pv': `oklch(0.7 0.14 ${hues[index.entries.indexOf(current) % hues.length]})` }"><LibraryResult v-if="current.kind === 'prompt'" :id="current.id" /><LibraryPhone v-else :id="current.id" /></div>
          <div class="info">
            <div class="head"><span class="mark"><component :is="icons[current.icon]" :size="24" /></span><h2>{{ nameOf(current) }}</h2></div>
            <p class="lede">{{ current.summary }}</p>
            <p v-if="current.kind === 'prompt'" class="prompt">{{ askFor(current) }}</p>
            <ul class="facts">
              <li v-if="current.slots.length">{{ c.slots }}: {{ current.slots.map((s) => s.label.toLowerCase()).join(", ") }}</li>
              <li v-if="current.reads.length && current.reads.join() !== 'Its own data'">{{ c.reads }}: {{ current.reads.join(", ").toLowerCase() }}</li>
              <li v-if="current.keeps.length">{{ current.keeps.join(", ") }}</li>
              <li v-if="current.needs.length && current.kind !== 'prompt'">{{ c.needs }}: {{ current.needs.join(", ") }}</li>
            </ul>
            <div class="foot">
              <button class="ask" type="button" @click="copyText(askFor(current))">
                <Transition name="swap" mode="out-in">
                  <span v-if="copied" key="ok" class="lab"><Check :size="18" />{{ c.copied }}</span>
                  <span v-else key="copy" class="lab"><Copy :size="18" />{{ current.kind === "prompt" ? c.copyPrompt : c.copyRequest }}</span>
                </Transition>
              </button>
            </div>
          </div>
        </div>
        <button class="x" type="button" :aria-label="c.close" @click="closeSheet"><X :size="20" /></button>
      </section>
    </div>
  </div>
</template>

<style scoped>
.library { max-width: 1120px; margin: 0 auto; padding: 0 16px 96px; }
.intro { padding: 40px 0 32px; }
.intro h1 { font-size: clamp(36px, 6vw, 60px); line-height: 1.04; letter-spacing: -0.03em; margin: 0 0 16px; }
.intro p { font-size: 19px; line-height: 1.5; color: var(--fg2); margin: 0 0 28px; max-width: 620px; }
.find { display: flex; align-items: center; gap: 10px; flex: 1 1 280px; max-width: 460px; padding: 12px 16px; border-radius: 999px; background: var(--surface); color: var(--fg2); }
.find input { flex: 1; min-width: 0; border: 0; outline: 0; background: transparent; font: inherit; font-size: 16px; color: var(--fg); }
.find input::placeholder { color: var(--muted); }
.n { font-size: 13px; color: var(--muted); white-space: nowrap; }
.empty { color: var(--fg2); padding: 40px 0; }
.grid { position: relative; list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: repeat(auto-fill, minmax(260px, 1fr)); gap: 32px 20px; align-items: start; }
.grid { transition: opacity 0.15s ease; }
.grid.out { opacity: 0; pointer-events: none; }
.grid.wave .piece { animation: arrive 0.45s ease both; animation-delay: calc(var(--n) * 40ms); }
@keyframes arrive { from { opacity: 0; filter: blur(2px); } to { opacity: 1; filter: blur(0); } }
@media (pointer: coarse) { @keyframes arrive { from { opacity: 0; } to { opacity: 1; } } }
@media (prefers-reduced-motion: reduce) { .grid, .grid.wave .piece { transition: none; animation: none; } }
.piece { min-width: 0; display: flex; flex-direction: column; gap: 10px; }
.stage { display: block; width: 100%; height: 440px; overflow: hidden; padding: 28px 0 0; border: 0; border-radius: 28px; cursor: pointer; background: color-mix(in srgb, var(--pv) 13%, var(--surface)); transition: transform 0.18s ease; }
.flowart { margin-top: 0; }
.stage:hover { transform: translateY(-3px); }
.stage:focus-visible { outline: 2px solid var(--pv); outline-offset: 3px; }
.shot { transform: scale(0.82); }
.meta { display: flex; align-items: center; gap: 8px; padding: 0 6px; }
.ic { display: grid; place-items: center; color: var(--pv); }
.meta h2 { font-size: 17px; line-height: 1.2; letter-spacing: -0.01em; margin: 0; }
.sum { font-size: 14px; line-height: 1.45; color: var(--fg2); margin: 0; padding: 0 6px; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
@media (max-width: 520px) { .grid { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 22px 12px; } .piece.wide { grid-column: 1 / -1; } .stage { border-radius: 22px; height: 330px; } .shot { transform: scale(0.66); } }
.veil { position: fixed; inset: 0; z-index: 50; background: transparent; transition: background-color 0.2s ease; }
.veil.on { background: color-mix(in srgb, #000 40%, transparent); }
.sheet { outline: none; position: fixed; overflow: hidden; background: var(--ground); opacity: 0; transform: translateY(10px) scale(0.985); transition: opacity 0.2s ease, transform 0.2s var(--ease); }
.sheet.live { opacity: 1; transform: none; transition-duration: 0.28s; }
.inner { position: absolute; left: 0; top: 0; display: grid; grid-template-columns: minmax(0, 380px) minmax(0, 1fr); }
.x { position: absolute; top: 14px; right: 14px; z-index: 1; display: grid; place-items: center; width: 38px; height: 38px; border: 0; border-radius: 50%; background: transparent; color: var(--fg2); cursor: pointer; transition: background-color 0.15s ease; }
.x:hover { background: var(--surface); }
.art { display: flex; align-items: flex-end; justify-content: center; padding: 36px 0 0; background: color-mix(in srgb, var(--pv) 16%, var(--surface)); overflow: hidden; }
.info { padding: 44px 36px 32px; display: flex; flex-direction: column; gap: 22px; min-width: 0; }
.head { display: flex; align-items: center; gap: 14px; padding-right: 44px; }
.mark { display: grid; place-items: center; flex: none; width: 52px; height: 52px; border-radius: 16px; background: color-mix(in srgb, var(--pv) 22%, var(--surface)); color: var(--pv); }
.head h2 { font-size: 28px; letter-spacing: -0.03em; line-height: 1.1; margin: 0; }
.lede { font-size: 16px; line-height: 1.55; color: var(--fg2); margin: 0; }
.prompt { margin: 0; padding: 16px 18px; border-radius: 18px; background: color-mix(in srgb, var(--fg) 6%, transparent); font-size: 14px; line-height: 1.55; color: var(--fg); max-height: 190px; overflow: auto; scrollbar-width: thin; scrollbar-color: color-mix(in srgb, var(--fg) 25%, transparent) transparent; }
.bar { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }
.kinds { position: relative; display: grid; grid-template-columns: repeat(4, 1fr); flex: 0 1 440px; min-width: 300px; padding: 4px; border-radius: 999px; background: color-mix(in srgb, var(--fg) 6%, transparent); }
.thumb { position: absolute; top: 4px; bottom: 4px; left: 4px; width: calc((100% - 8px) / 4); border-radius: 999px; background: var(--surface); box-shadow: 0 1px 3px #0002; transform: translateX(calc(var(--i) * 100%)); transition: transform 0.22s cubic-bezier(0.3, 0.7, 0.2, 1); }
.kinds button { position: relative; border: 0; background: none; cursor: pointer; padding: 0 4px; min-height: 42px; border-radius: 999px; font: inherit; font-size: 14px; color: var(--fg2); display: flex; justify-content: center; align-items: center; gap: 6px; transition: color 0.15s ease; }
.kinds button.on { color: var(--fg); font-weight: 600; }
.kinds button:focus-visible { outline: 2px solid var(--logo-a); outline-offset: -2px; }
.cnt { font-size: 12px; font-weight: 400; opacity: 0.55; font-variant-numeric: tabular-nums; }
.again { border: 0; background: none; padding: 0; margin-left: 6px; font: inherit; color: var(--logo-a); cursor: pointer; text-decoration: underline; }
@media (max-width: 520px) { .kinds { flex-basis: 100%; min-width: 0; } .kinds button { padding: 0 2px; gap: 4px; font-size: 13px; } .cnt { font-size: 11px; } }
@media (prefers-reduced-motion: reduce) { .thumb { transition: none; } }
.facts { list-style: none; margin: 0; padding: 0; display: grid; gap: 8px; }
.facts li { font-size: 14px; line-height: 1.45; color: var(--fg2); }
.foot { margin-top: auto; display: grid; gap: 12px; }
.ask { display: grid; place-items: center; padding: 17px 24px; border: 0; border-radius: 999px; background: var(--logo-a); color: #fff; font: inherit; font-size: 16px; font-weight: 600; cursor: pointer; transition: filter 0.15s ease; }
.ask:hover { filter: brightness(1.07); }
.ask:focus-visible, .x:focus-visible { outline: 2px solid var(--logo-a); outline-offset: 3px; }
.lab { display: inline-flex; align-items: center; gap: 9px; }
.swap-enter-active, .swap-leave-active { transition: opacity 0.16s ease, filter 0.16s ease, transform 0.16s ease; }
.swap-enter-from { opacity: 0; filter: blur(3px); transform: translateY(6px); }
.swap-leave-to { opacity: 0; filter: blur(3px); transform: translateY(-6px); }
@media (max-width: 720px) { .inner { grid-template-columns: 1fr; grid-template-rows: 300px 1fr; } .art { padding-top: 24px; } .info { padding: 24px; } }
@media (prefers-reduced-motion: reduce) { .sheet, .veil { transition-duration: 0.01s; } }
</style>
