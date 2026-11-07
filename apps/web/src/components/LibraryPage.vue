<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import { Search } from "@lucide/vue";
import index from "@medra/contract/library/index.json";
import { icons } from "../icons";
import { lang } from "../i18n";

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
    slots: "Lo que eliges",
    needs: "Pide",
    empty: "Nada con esa palabra.",
    count: (n: number) => (n === 1 ? "1 cosa" : `${n} cosas`),
  },
  en: {
    title: "Library",
    lead: "What Medra can add to your phone. Each one is made from what you name and stays on your server.",
    search: "Search",
    unlocks: "What you get",
    slots: "What you choose",
    needs: "Asks for",
    empty: "Nothing with that word.",
    count: (n: number) => (n === 1 ? "1 thing" : `${n} things`),
  },
};
const c = computed(() => copy[lang.value]);

const query = ref("");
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
      <li v-for="e in shown" :key="e.id" class="card">
        <div class="top">
          <span class="tile"><component :is="icons[e.icon]" :size="22" /></span>
          <h2>{{ nameOf(e) }}</h2>
        </div>
        <p class="sum">{{ e.summary }}</p>
        <div v-if="e.unlocks.length" class="block">
          <h3>{{ c.unlocks }}</h3>
          <ul class="chips"><li v-for="u in e.unlocks" :key="u">{{ u }}</li></ul>
        </div>
        <div v-if="e.slots.length" class="block">
          <h3>{{ c.slots }}</h3>
          <ul class="chips plain"><li v-for="s in e.slots" :key="s.name">{{ s.label }}</li></ul>
        </div>
        <div v-if="e.needs.length" class="block">
          <h3>{{ c.needs }}</h3>
          <ul class="chips need"><li v-for="n in e.needs" :key="n">{{ n }}</li></ul>
        </div>
      </li>
    </ul>
  </div>
</template>

<style scoped>
.library { max-width: 1040px; margin: 0 auto; padding: 0 16px 96px; }
.intro { padding: 40px 0 32px; }
.intro h1 { font-size: clamp(36px, 6vw, 60px); line-height: 1.04; letter-spacing: -0.03em; margin: 0 0 16px; }
.intro p { font-size: 19px; line-height: 1.5; color: var(--fg2); margin: 0 0 28px; max-width: 620px; }
.find { display: flex; align-items: center; gap: 10px; max-width: 460px; padding: 12px 16px; border-radius: 999px; background: var(--surface); color: var(--fg2); }
.find input { flex: 1; min-width: 0; border: 0; outline: 0; background: transparent; font: inherit; font-size: 16px; color: var(--fg); }
.find input::placeholder { color: var(--muted); }
.n { font-size: 13px; color: var(--muted); white-space: nowrap; }
.empty { color: var(--fg2); padding: 40px 0; }
.grid { list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 16px; }
.card { display: flex; flex-direction: column; gap: 14px; padding: 22px; border-radius: 24px; background: var(--surface); }
.top { display: flex; align-items: center; gap: 12px; }
.tile { display: grid; place-items: center; width: 44px; height: 44px; border-radius: 14px; background: color-mix(in srgb, var(--logo-a) 16%, transparent); color: var(--logo-a); flex: none; }
.top h2 { font-size: 20px; line-height: 1.2; letter-spacing: -0.01em; margin: 0; }
.sum { font-size: 15px; line-height: 1.5; color: var(--fg2); margin: 0; }
.block h3 { font-size: 12px; font-weight: 600; letter-spacing: 0.04em; text-transform: uppercase; color: var(--muted); margin: 0 0 8px; }
.chips { list-style: none; margin: 0; padding: 0; display: flex; flex-wrap: wrap; gap: 6px; }
.chips li { font-size: 13px; padding: 5px 10px; border-radius: 999px; background: color-mix(in srgb, var(--fg) 7%, transparent); color: var(--fg); }
.chips.plain li { background: transparent; padding-left: 0; padding-right: 8px; color: var(--fg2); }
.chips.need li { background: color-mix(in srgb, var(--warn) 18%, transparent); }
@media (max-width: 520px) { .grid { grid-template-columns: 1fr; } }
</style>
