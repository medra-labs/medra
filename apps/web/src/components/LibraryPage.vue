<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import { Check, Copy, Eye, Lock, Plug, Search, SlidersHorizontal, X } from "@lucide/vue";
import index from "@medra/contract/library/index.json";
import { icons } from "../icons";
import { lang } from "../i18n";
import LibraryPhone from "./LibraryPhone.vue";

// The library of what Medra can add (docs/plans/library.md), read from the same index the agent reads. It is not linked from
// the landing: it is reached at #biblioteca while the web is not published.
onMounted(() => {
  document.body.style.overflow = "auto";
  document.body.style.overflowX = "clip"; // the header band is as wide as the window
  scrollTo({ top: 0, behavior: "instant" });
});
onUnmounted(() => (document.body.style.overflow = ""));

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
    close: "Cerrar",
    reads: "Lee",
    copied: "Copiado",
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
    close: "Close",
    reads: "Reads",
    copied: "Copied",
    count: (n: number) => (n === 1 ? "1 thing" : `${n} things`),
  },
};
const c = computed(() => copy[lang.value]);

const query = ref("");
const openId = ref("");
const current = computed(() => index.entries.find((e) => e.id === openId.value));
const askFor = (e: Entry) => (lang.value === "es" ? `Hazme: ${nameOf(e).toLowerCase()}` : `Make me: ${nameOf(e).toLowerCase()}`);
const copied = ref(false);
const copyText = async (text: string) => {
  await navigator.clipboard?.writeText(text).catch(() => {});
  copied.value = true;
  setTimeout(() => (copied.value = false), 1600);
};
const onKey = (ev: KeyboardEvent) => ev.key === "Escape" && (openId.value = "");
onMounted(() => addEventListener("keydown", onKey));
onUnmounted(() => removeEventListener("keydown", onKey));
const hues = [265, 200, 150, 25, 330, 80, 230, 10];
const nameOf = (e: Entry) => (e.name as Record<string, string>)[lang.value] ?? e.name.en;
const shown = computed(() => {
  const words = query.value.toLowerCase().split(/\s+/).filter(Boolean);
  if (!words.length) return index.entries;
  return index.entries.filter((e) => {
    const text = [...Object.values(e.name), e.summary, ...e.unlocks, ...e.fits].join(" ").toLowerCase();
    return words.every((w) => text.includes(w));
  });
});
</script>

<template>
  <div class="library">
    <section class="intro">
      <h1>{{ c.title }}</h1>
      <p>{{ c.lead }}</p>
      <label class="find">
        <Search :size="18" />
        <input v-model="query" type="search" :placeholder="c.search" :aria-label="c.search" />
        <span class="n">{{ c.count(shown.length) }}</span>
      </label>
    </section>

    <p v-if="!shown.length" class="empty">{{ c.empty }}</p>
    <ul v-else class="grid">
      <li v-for="(e, i) in shown" :key="e.id" class="piece" :style="{ '--pv': `oklch(0.7 0.14 ${hues[i % hues.length]})` }">
        <button class="stage" type="button" @click="openId = e.id">
          <LibraryPhone :id="e.id" class="shot" />
        </button>
        <div class="meta">
          <span class="ic"><component :is="icons[e.icon]" :size="16" /></span>
          <h2>{{ nameOf(e) }}</h2>
        </div>
        <p class="sum">{{ e.summary }}</p>
      </li>
    </ul>

    <div v-if="current" class="veil" @click.self="openId = ''">
      <section class="sheet" role="dialog" aria-modal="true" :aria-label="nameOf(current)">
        <button class="x" type="button" :aria-label="c.close" @click="openId = ''"><X :size="20" /></button>
        <div class="art" :style="{ '--pv': `oklch(0.7 0.14 ${hues[index.entries.indexOf(current) % hues.length]})` }"><LibraryPhone :id="current.id" /></div>
        <div class="info">
          <div class="head"><span class="mark"><component :is="icons[current.icon]" :size="24" /></span><h2>{{ nameOf(current) }}</h2></div>
          <p class="lede">{{ current.summary }}</p>
          <ul class="facts">
            <li v-if="current.slots.length"><SlidersHorizontal :size="18" /><span>{{ c.slots }}: {{ current.slots.map((s) => s.label.toLowerCase()).join(", ") }}</span></li>
            <li v-if="current.reads.length && current.reads.join() !== 'Its own data'"><Eye :size="18" /><span>{{ c.reads }}: {{ current.reads.join(", ").toLowerCase() }}</span></li>
            <li v-if="current.keeps.length"><Lock :size="18" /><span>{{ current.keeps.join(", ") }}</span></li>
            <li v-if="current.needs.length"><Plug :size="18" /><span>{{ c.needs }}: {{ current.needs.join(", ") }}</span></li>
          </ul>
          <button class="ask" type="button" @click="copyText(askFor(current))">
            <component :is="copied ? Check : Copy" :size="18" />{{ copied ? c.copied : askFor(current) }}
          </button>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.library { max-width: 1120px; margin: 0 auto; padding: 0 16px 96px; }
.intro { padding: 40px 0 32px; }
.intro h1 { font-size: clamp(36px, 6vw, 60px); line-height: 1.04; letter-spacing: -0.03em; margin: 0 0 16px; }
.intro p { font-size: 19px; line-height: 1.5; color: var(--fg2); margin: 0 0 28px; max-width: 620px; }
.find { display: flex; align-items: center; gap: 10px; max-width: 460px; padding: 12px 16px; border-radius: 999px; background: var(--surface); color: var(--fg2); }
.find input { flex: 1; min-width: 0; border: 0; outline: 0; background: transparent; font: inherit; font-size: 16px; color: var(--fg); }
.find input::placeholder { color: var(--muted); }
.n { font-size: 13px; color: var(--muted); white-space: nowrap; }
.empty { color: var(--fg2); padding: 40px 0; }
.grid { list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: repeat(auto-fill, minmax(260px, 1fr)); gap: 32px 20px; align-items: start; }
.piece { display: flex; flex-direction: column; gap: 10px; }
.stage { display: block; width: 100%; height: 440px; overflow: hidden; padding: 28px 0 0; border: 0; border-radius: 28px; cursor: pointer; background: color-mix(in srgb, var(--pv) 13%, var(--surface)); transition: transform 0.18s ease; }
.stage:hover { transform: translateY(-3px); }
.stage:focus-visible { outline: 2px solid var(--pv); outline-offset: 3px; }
.shot { transform: scale(0.82); }
.meta { display: flex; align-items: center; gap: 8px; padding: 0 6px; }
.ic { display: grid; place-items: center; color: var(--pv); }
.meta h2 { font-size: 17px; line-height: 1.2; letter-spacing: -0.01em; margin: 0; }
.sum { font-size: 14px; line-height: 1.45; color: var(--fg2); margin: 0; padding: 0 6px; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
@media (max-width: 520px) { .grid { grid-template-columns: 1fr 1fr; gap: 22px 12px; } .stage { border-radius: 22px; height: 330px; } .shot { transform: scale(0.66); } }
.veil { position: fixed; inset: 0; z-index: 50; display: grid; place-items: center; padding: 20px; background: color-mix(in srgb, #000 45%, transparent); backdrop-filter: blur(6px); }
.sheet { position: relative; display: grid; grid-template-columns: minmax(0, 380px) minmax(0, 1fr); width: min(900px, 100%); max-height: calc(100dvh - 40px); overflow: auto; border-radius: 32px; background: var(--ground); }
.x { position: absolute; top: 14px; right: 14px; z-index: 1; display: grid; place-items: center; width: 38px; height: 38px; border: 0; border-radius: 50%; background: var(--surface); color: var(--fg); cursor: pointer; }
.art { display: flex; align-items: flex-end; justify-content: center; padding: 36px 0 0; background: color-mix(in srgb, var(--pv) 16%, var(--surface)); border-radius: 32px 0 0 32px; overflow: hidden; }
.info { padding: 44px 36px 36px; display: flex; flex-direction: column; gap: 22px; }
.head { display: flex; align-items: center; gap: 14px; padding-right: 44px; }
.mark { display: grid; place-items: center; flex: none; width: 52px; height: 52px; border-radius: 16px; background: color-mix(in srgb, var(--pv) 22%, var(--surface)); color: var(--pv); }
.head h2 { font-size: 30px; letter-spacing: -0.03em; line-height: 1.1; margin: 0; }
.lede { font-size: 17px; line-height: 1.55; color: var(--fg2); margin: 0; }
.facts { list-style: none; margin: 0; padding: 0; display: grid; gap: 12px; }
.facts li { display: flex; align-items: flex-start; gap: 12px; font-size: 15px; line-height: 1.4; color: var(--fg); }
.facts svg { flex: none; margin-top: 1px; color: var(--muted); }
.ask { margin-top: auto; display: flex; align-items: center; justify-content: center; gap: 10px; padding: 16px 20px; border: 0; border-radius: 999px; background: var(--fg); color: var(--ground); font: inherit; font-size: 16px; font-weight: 600; cursor: pointer; }
@media (max-width: 720px) { .sheet { grid-template-columns: 1fr; } .art { border-radius: 32px 32px 0 0; padding-top: 28px; max-height: 340px; } .info { padding: 24px; } }
</style>
